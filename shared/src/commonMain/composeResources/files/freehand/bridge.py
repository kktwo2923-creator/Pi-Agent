"""One native AZ turn. FreeHand owns the agent loop; AZ owns history and model credentials."""
import json
import os
import queue
import sys
import tempfile
import threading
import time
import uuid
from pathlib import Path

from runtime.agent import Agent, Cancelled, VERSION
from runtime.providers import Chat
from workspace_tools import TOOLS, run_tool


class WorkspaceAgent(Agent):
    @property
    def tools(self):
        return super().tools + [dict(type='function', name=name, **spec) for name, spec in TOOLS.items()]

    def tool_bash(self, args, k):
        # Dispatch by the provider's trusted call position, never by a shell argument.
        if k in self.provider.local_calls:
            name, params = self.provider.local_calls[k]
            return run_tool(name, params, self.cfg, self._check_cancel)
        return super().tool_bash(args, k)


def emit(kind, **fields):
    print(json.dumps(dict(type=kind, **fields), ensure_ascii=False, separators=(',', ':')), flush=True)


def read_replies(agent, replies):
    try:
        for line in sys.stdin.buffer:
            replies.put(json.loads(line))
    finally:
        agent.cancel()
        replies.put(None)


def parts(message):
    blocks = message['content']
    text = '\n'.join(b['text'] for b in blocks if b['type'] == 'text')
    images = [{'type': 'input_image', 'image_url': 'data:' + b['mime_type'] + ';base64,' + b['data']}
              for b in blocks if b['type'] == 'image']
    return text, images


def to_model(items, model):
    """Convert the runtime's editable transcript to the host's typed LLM messages."""
    messages = []
    names = {}
    for item in items:
        role = item.get('role')
        content = item.get('content') or ''
        stamp = int(time.time() * 1000)
        if role == 'user':
            blocks = []
            for part in content if isinstance(content, list) else [{'type': 'text', 'text': content}]:
                if part['type'] == 'text':
                    blocks.append({'type': 'text', 'text': part['text']})
                elif part['type'] == 'image_url':
                    url = part['image_url']['url']
                    if url.startswith('data:image/') and ';base64,' in url:
                        mime, data = url[5:].split(';base64,', 1)
                        blocks.append({'type': 'image', 'mimeType': mime, 'data': data})
            messages.append(dict(role='user', content=blocks, timestamp=stamp))
        elif role == 'assistant':
            blocks = [{'type': 'text', 'text': content}] if content else []
            for call in item.get('tool_calls', []):
                fn = call['function']
                names[call['id']] = fn['name']
                blocks.append(dict(type='toolCall', id=call['id'], name=fn['name'],
                                   arguments=json.loads(fn['arguments'])))
            messages.append(dict(role=role, content=blocks, timestamp=stamp, provider='freehand',
                                 api='freehand', model=model, stopReason='toolUse' if item.get('tool_calls') else 'stop',
                                 usage=dict(input=0, output=0, cacheRead=0, cacheWrite=0, totalTokens=0,
                                            cost=dict(input=0, output=0, cacheRead=0, cacheWrite=0, total=0))))
        elif role == 'tool':
            call_id = item['tool_call_id']
            messages.append(dict(role='toolResult', toolCallId=call_id, toolName=names.get(call_id, 'bash'),
                                 content=[{'type': 'text', 'text': content}], timestamp=stamp,
                                 isError=not successful(content)))
    return messages


def successful(output):
    return str(output).rstrip().split('\n')[-1].startswith('[exit 0,')


class HostProvider(Chat):
    """A single inference call, not Pi's run_turn. Do not pass model secrets to the guest."""
    def __init__(self, replies):
        self.replies = replies

    def digest(self, resp, keep_reasoning=True):
        items, calls, text = super().digest(resp, keep_reasoning)
        # Upstream dispatches only bash. Adapt its private execution list, leaving
        # the assistant transcript and tool IDs intact. No user text becomes shell code.
        self.local_calls = {}
        self.index = 0
        for k, call in enumerate(calls, 1):
            if call['name'] in TOOLS:
                self.local_calls[k] = (call['name'], json.loads(call['arguments']))
                call.update(name='bash', arguments='{"command":""}')
        return items, calls, text

    def send(self, agent, token, kind):
        context = dict(systemPrompt=agent.prompt, messages=to_model(agent.items, agent.cfg['model']),
                       tools=[{key: spec[key] for key in ('name', 'description', 'parameters')} for spec in agent.tools])
        emit('model', context=context, summary=not agent.tools)
        reply = self.replies.get()
        if reply is None:
            raise Cancelled()
        output = {'role': 'assistant', 'content': reply['text']}
        if reply.get('calls'):
            output['tool_calls'] = [dict(id=call['id'], type='function',
                                         function=dict(name=call['name'], arguments=json.dumps(call['arguments'])))
                                    for call in reply['calls']]
        u = reply.get('usage', {})
        cached = u.get('cached_input_tokens', 0)
        written = u.get('cache_write_tokens', 0)
        usage = dict(input_tokens=u.get('input_tokens', 0) + cached + written,
                     input_tokens_details=dict(cached_tokens=cached, cache_write_tokens=written),
                     output_tokens=u.get('output_tokens', 0),
                     output_tokens_details=dict(reasoning_tokens=u.get('reasoning_tokens', 0)))
        return dict(status='completed', output=output, usage=usage, model=agent.cfg['model'])


def run(request, root):
    os.environ['FREEHAND_HOME'] = str(root / 'state')
    session = root / 'turn'
    session.mkdir()
    (session / 'prompt.md').write_text(request['prompt'], encoding='utf-8')
    config = dict(model=request['model'], provider='openai-chat', api_base='', auth='none',
                  workdir=str(Path.cwd()), status_line=True, shell_environment_policy={'inherit': 'core'},
                  max_turns=request.get('max_turns', 128), bash_timeout_s=request.get('bash_timeout_s', 120),
                  tool_output_max_chars=request.get('tool_output_max_chars', 40000),
                  progress_updates=request.get('progress_updates', True))
    (session / 'config.json').write_text(json.dumps(config))
    agent = WorkspaceAgent(session)
    agent.log_to_stderr = False
    agent.start()
    replies = queue.Queue()
    agent.provider = HostProvider(replies)
    current = {}

    def observer(kind, event):
        if kind == 'tool_start':
            agent.provider.index += 1
            name, args = agent.provider.local_calls.get(agent.provider.index, (event['name'], event['args']))
            current.update(id=uuid.uuid4().hex, name=name, args=args)
            emit('tool', **current)
        elif kind == 'tool_end':
            output = str(event['result'])
            emit('tool', **current, output=output, ok=successful(output))

    agent.observer = observer
    messages = request['messages']
    for m in messages[:-1]:
        text, images = parts(m)
        if m['role'] == 'user':
            agent.items.append(agent.provider.user([dict(type='input_text', text=text), *images]))
        elif m['role'] == 'assistant' and text:
            agent.items.append(dict(role='assistant', content=text))
    agent.save_transcript()
    threading.Thread(target=read_replies, args=(agent, replies), daemon=True).start()
    status, response = agent.submit(*parts(messages[-1]), clear_cancel=False)
    if status not in ('replied', 'done'):
        emit('error', reason=status)
    else:
        emit('done', text=response, version=VERSION)


def main():
    os.umask(0o077)
    with tempfile.TemporaryDirectory(prefix='az-freehand-') as tmp:
        root = Path(tmp)
        run(json.loads(sys.stdin.buffer.readline()), root)


if __name__ == '__main__':
    try:
        main()
    except Cancelled:
        pass
    except Exception as exc:
        emit('error', reason=type(exc).__name__)
