"""Offline tests. Only the inference replies are simulated; no installation or API access."""
import json
import os
import re
import select
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


COMMON = Path(__file__).resolve().parents[2] / 'shared/src/commonMain'
CORE = COMMON / 'composeResources/files/freehand'
ENGINE = COMMON / 'kotlin/com/zhousl/aether/runtime/FreeHandEngine.kt'


class FreeHandToolsTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        root = Path(tmp.name)
        self.cwd = root / 'workspace'
        self.cwd.mkdir()
        # Exercise the actual stdin bundle with exactly the files shipped by loadCore.
        modules = {name: (CORE / name).read_text() for name in
                   re.findall(r'"([\w/]+\.py)"', ENGINE.read_text())}
        path = str(Path(sys.executable).parent) + ':/bin:/usr/bin'
        self.proc = subprocess.Popen(['/bin/sh', '-c', (CORE / 'launch.sh').read_text()],
                                     cwd=self.cwd, env=dict(PATH=path, HOME=tmp.name, TMPDIR=tmp.name),
                                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, bufsize=0)
        self.addCleanup(self.stop)
        self.assertEqual(self.frame()['type'], 'ready')
        self.send(modules)
        self.send(dict(model='test', prompt=(CORE / 'prompt.md').read_text(), max_turns=8,
                       bash_timeout_s=30, tool_output_max_chars=4000, progress_updates=False,
                       messages=[dict(role='user', content=[dict(type='text', text='test')])]))
        self.context = self.frame()['context']

    def stop(self):
        self.proc.stdin.close()
        try:
            self.proc.wait(timeout=3)
        except subprocess.TimeoutExpired:
            self.proc.kill()
            self.proc.wait()
        self.proc.stdout.close()

    def send(self, payload):
        data = memoryview(json.dumps(payload).encode() + b'\n')
        while data:
            data = data[self.proc.stdin.write(data):]

    def frame(self):
        self.assertTrue(select.select([self.proc.stdout], [], [], 10)[0], 'missing bridge response')
        return json.loads(self.proc.stdout.readline())

    def call(self, *tools):
        calls = [dict(id=f'call-{i}', name=name, arguments=args) for i, (name, args) in enumerate(tools)]
        self.send(dict(text='', calls=calls))
        events = []
        for call in calls:
            start, end = self.frame(), self.frame()
            self.assertEqual(start['type'], 'tool')
            self.assertEqual(start['name'], call['name'])
            self.assertEqual(start['args'], call['arguments'])
            self.assertEqual(start, {k: end[k] for k in start})
            events.append(end)
        frame = self.frame()
        self.assertEqual(frame['type'], 'model')
        messages = frame['context']['messages']
        results = [m for m in messages if m['role'] == 'toolResult'][-len(calls):]
        self.assertEqual(len(results), len(calls))
        for call, result, event in zip(calls, results, events):
            self.assertEqual((result['toolCallId'], result['toolName']), (call['id'], call['name']))
            self.assertEqual(result['isError'], not event['ok'])
            self.assertEqual(result['content'][0]['text'], event['output'])
        return events

    def test_stable_prompt_preserves_private_transcript_access(self):
        prompt = self.context['systemPrompt']
        self.assertIn('$FREEHAND_SESSION/transcript.json', prompt)
        self.assertNotIn('az-freehand-', prompt)
        self.assertNotIn(str(self.cwd.parent), prompt)
        check, = self.call(('bash', dict(command='test -s "$FREEHAND_SESSION/transcript.json" && printf ready',
                                          description='Verify isolated transcript')))
        self.assertTrue(check['ok'])
        self.assertIn('ready', check['output'])

    def test_bundled_loop_mixed_calls(self):
        tools = self.context['tools']
        self.assertEqual({t['name'] for t in tools}, {'bash', 'read', 'write', 'edit', 'ls', 'find', 'grep'})
        self.assertLess(len(json.dumps(tools)), 65536)
        self.assertIn('/workspace/report.pdf', self.context['systemPrompt'])
        self.assertIn('agent_display', self.context['systemPrompt'])
        path = 'files/notes.txt'
        (self.cwd / 'files').mkdir()
        events = self.call(('write', dict(path=path, content='one\r\n中文\r\n')),
                           ('bash', dict(command='printf shell', description='test')),
                           ('edit', dict(path=path, oldText='中文', newText='改动')),
                           ('read', dict(path=str(self.cwd / path), offset=2, limit=1)),
                           ('ls', {}), ('find', dict(pattern='*.txt')), ('grep', dict(pattern='ONE', ignoreCase=True)))
        self.assertTrue(all(e['ok'] for e in events), events)
        for event, expected in zip(events[1:], ['shell', 'Wrote', '改动', 'files/', path, path + ':1:one']):
            self.assertIn(expected, event['output'])
        self.assertEqual((self.cwd / path).read_bytes(), 'one\r\n改动\r\n'.encode())
        self.send(dict(text='done'))
        self.assertEqual(self.frame()['type'], 'done')

    def test_paths_and_unsupported_calls_fail_closed(self):
        outside = self.cwd.parent / 'outside'
        outside.mkdir()
        target = outside / 'data'
        target.write_text('not workspace text')
        (self.cwd / 'alias').symlink_to(target)
        (self.cwd / 'link').symlink_to(outside)
        os.link(target, self.cwd / 'hard')
        os.mkfifo(self.cwd / 'pipe')
        bad = self.call(('read', dict(path='../outside/data')),
                        ('write', dict(path=str(target), content='bad')),
                        ('read', dict(path='alias')), ('read', dict(path='hard')),
                        ('read', dict(path='pipe')), ('ls', dict(path='link')),
                        ('write', dict(path='link/data', content='bad')),
                        ('edit', dict(path='alias', oldText='not', newText='bad')),
                        ('browser', dict(action='start')), ('agent_display', dict(action='observe')))
        self.assertTrue(all(not e['ok'] for e in bad))
        self.assertEqual(target.read_text(), 'not workspace text')
        for event in self.call(('grep', dict(pattern='workspace')), ('find', dict(pattern='*'))):
            self.assertTrue(event['ok'])
            self.assertNotIn('workspace text', event['output'])
            self.assertNotIn('alias', event['output'])

    def test_argument_validation_output_budget_and_no_shell_interpolation(self):
        path = self.cwd / 'file'
        path.write_text('aaa\n' + 'z' * 5000)
        bad = self.call(('edit', dict(path='file', oldText='aa', newText='no')),
                        ('edit', dict(path='file', oldText='missing', newText='no')),
                        ('write', dict(path='file')), ('read', dict(path='file', offset=False)),
                        ('grep', dict(pattern='z', command='touch unwanted')))
        self.assertTrue(all(not e['ok'] for e in bad))
        self.assertTrue(path.read_text().startswith('aaa'))
        good = self.call(('read', dict(path='file')), ('grep', dict(pattern='z')),
                         ('write', dict(path='$(touch unwanted)', content='$(touch unwanted)')),
                         ('read', dict(path='$(touch unwanted)')))
        self.assertTrue(all(e['ok'] for e in good))
        for event in good[:2]:
            self.assertLessEqual(len(event['output']), 4000)
            self.assertIn('truncated', event['output'])
        self.assertIn('$(touch unwanted)', good[-1]['output'])
        self.assertFalse((self.cwd / 'unwanted').exists())

    def test_non_text_and_large_files_fail_without_overwrite(self):
        (self.cwd / 'binary').write_bytes(b'\xff\x00')
        (self.cwd / 'big').write_bytes(b'x' * (1024 * 1024 + 1))
        (self.cwd / 'locked').write_text('original')
        (self.cwd / 'locked').chmod(0o444)
        bad = self.call(('read', dict(path='binary')), ('read', dict(path='big')),
                        ('edit', dict(path='binary', oldText='a', newText='b')),
                        ('write', dict(path='binary', content='new')), ('write', dict(path='big', content='new')),
                        ('write', dict(path='locked', content='new')))
        self.assertTrue(all(not e['ok'] for e in bad))
        self.assertEqual((self.cwd / 'locked').read_text(), 'original')
        self.assertEqual((self.cwd / 'binary').read_bytes(), b'\xff\x00')


if __name__ == '__main__':
    unittest.main()
