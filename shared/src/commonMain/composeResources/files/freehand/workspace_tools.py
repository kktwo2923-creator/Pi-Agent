"""FreeHand's text-only subset of Pi's Alpine tools, with no host or shell dispatch."""
import fnmatch
import os
import stat
import time
import uuid
from contextlib import contextmanager
from pathlib import Path


MAX_BYTES = 1024 * 1024
DIR_FLAGS = os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW


def spec(description, required=(), **fields):
    properties = {'path': {'type': 'string', 'description': 'Workspace path; directory defaults to .'}}
    for name, kind in fields.items():
        properties[name] = {'type': kind}
        if kind == 'integer':
            properties[name]['minimum'] = 1
    return dict(description=description, parameters=dict(type='object', properties=properties,
                required=list(required), additionalProperties=False))


TOOLS = {
    'read': spec('Read UTF-8 text (up to 1 MiB). Optional 1-based line offset and line limit.',
                 ('path',), offset='integer', limit='integer'),
    'write': spec('Create or replace a UTF-8 file (up to 1 MiB) in an existing directory.',
                  ('path', 'content'), content='string'),
    'edit': spec('Replace exactly one unique, non-empty oldText in a UTF-8 file (up to 1 MiB).',
                 ('path', 'oldText', 'newText'), oldText='string', newText='string'),
    'ls': spec('List non-hidden entries in one directory. Default limit 100.', limit='integer'),
    'find': spec('Recursively match non-hidden file basenames by glob, e.g. *.py. Default limit 100.',
                 ('pattern',), pattern='string', limit='integer'),
    'grep': spec('Search a file or non-hidden tree for literal text, not regex. UTF-8 files up to 1 MiB. Default limit 100.',
                 ('pattern',), pattern='string', ignoreCase='boolean', limit='integer'),
}


def validate(name, args):
    schema = TOOLS[name]['parameters']
    if not isinstance(args, dict) or not set(schema['required']) <= args.keys() <= schema['properties'].keys():
        raise ValueError('Missing or unexpected arguments.')
    for key, value in args.items():
        expected = {'integer': int, 'string': str, 'boolean': bool}[schema['properties'][key]['type']]
        if type(value) is not expected or (expected is int and value < 1):
            raise ValueError(f'Invalid {key}.')
        if expected is str and ('\0' in value or (key not in ('content', 'newText') and not value)):
            raise ValueError(f'Invalid {key}.')


@contextmanager
def directory(parts):
    # Resolve each component relative to an already opened directory. Never follow links.
    fd = os.open('.', DIR_FLAGS)
    try:
        for part in parts:
            child = os.open(part, DIR_FLAGS, dir_fd=fd)
            os.close(fd)
            fd = child
        yield fd
    finally:
        os.close(fd)


def regular(info):
    return stat.S_ISREG(info.st_mode) and info.st_nlink == 1


def text_at(fd, leaf):
    raw = os.open(leaf, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=fd)
    with os.fdopen(raw, 'rb') as stream:
        if not regular(os.fstat(raw)):
            raise ValueError('Expected a regular workspace file without links.')
        data = stream.read(MAX_BYTES + 1)
    if len(data) > MAX_BYTES or b'\0' in data:
        raise ValueError('Expected UTF-8 text up to 1 MiB.')
    return data.decode('utf-8')


def save(fd, leaf, info, text):
    data = text.encode('utf-8')
    if len(data) > MAX_BYTES:
        raise ValueError('File would exceed 1 MiB.')
    if info is not None:
        # Do not replace a file that could not have been opened for writing.
        if not info.st_mode & 0o222:
            raise ValueError('Read-only file.')
        os.close(os.open(leaf, os.O_WRONLY | os.O_NOFOLLOW | os.O_NONBLOCK, dir_fd=fd))
    temp = '.freehand-' + uuid.uuid4().hex
    raw = os.open(temp, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600, dir_fd=fd)
    try:
        with os.fdopen(raw, 'wb') as stream:
            stream.write(data)
            if info is not None:
                os.fchmod(raw, info.st_mode & 0o777)
        os.replace(temp, leaf, src_dir_fd=fd, dst_dir_fd=fd)
    except BaseException:
        os.unlink(temp, dir_fd=fd)
        raise
    return f'Wrote {len(data)} bytes.'


def search(fd, name, args, check, prefix='', depth=0):
    pattern = args.get('pattern', '')
    fold = args.get('ignoreCase', False)
    needle = pattern.casefold() if fold else pattern
    with os.scandir(fd) as entries:
        for entry in entries:
            check()
            if entry.name.startswith('.'):
                continue
            info = entry.stat(follow_symlinks=False)
            path = prefix + entry.name
            if stat.S_ISDIR(info.st_mode):
                if name == 'ls':
                    yield path + '/'
                elif depth >= 24:
                    raise ValueError('Directory depth limit reached; narrow the search path.')
                else:
                    child = os.open(entry.name, DIR_FLAGS, dir_fd=fd)
                    try:
                        yield from search(child, name, args, check, path + '/', depth + 1)
                    finally:
                        os.close(child)
            elif regular(info):
                if name == 'ls' or (name == 'find' and fnmatch.fnmatchcase(entry.name, pattern)):
                    yield path
                elif name == 'grep' and info.st_size <= MAX_BYTES:
                    try:
                        text = text_at(fd, entry.name)
                    except ValueError:  # binary or non-UTF-8
                        continue
                    yield from matches(path, text, needle, fold)


def matches(path, text, needle, fold):
    for i, line in enumerate(text.splitlines(), 1):
        if needle in (line.casefold() if fold else line):
            yield f'{path}:{i}:{line}'


def execute(name, args, check, budget):
    validate(name, args)
    path = Path(args.get('path', '.'))
    if path.is_absolute():
        path = path.relative_to(Path.cwd())
    if '..' in path.parts:
        raise ValueError('Paths must stay inside the workspace.')
    listing = name in ('ls', 'find', 'grep')
    with directory(path.parts[:-1]) as parent:
        try:
            info = os.stat(path.name or '.', dir_fd=parent, follow_symlinks=False)
        except FileNotFoundError:
            if name != 'write':
                raise
            info = None
        if listing and stat.S_ISDIR(info.st_mode):
            with directory(path.parts) as fd:
                return collect(search(fd, name, args, check), args.get('limit', 100), budget)
        if info is not None and not regular(info):
            raise ValueError('Not a regular workspace file; links and special files are not supported.')
        if name in ('ls', 'find'):
            raise ValueError('Expected a directory.')
        # A text write must not silently replace an unreadable, binary or oversized file.
        text = text_at(parent, path.name) if info is not None else ''
        if name == 'write':
            return save(parent, path.name, info, args['content'])
        if name == 'read':
            start = args.get('offset', 1) - 1
            return ''.join(text.splitlines(keepends=True)[start:start + args.get('limit', MAX_BYTES)])
        if name == 'grep':
            fold = args.get('ignoreCase', False)
            pattern = args['pattern']
            lines = matches(str(path), text, pattern.casefold() if fold else pattern, fold)
            return collect(lines, args.get('limit', 100), budget)
        old = args['oldText']
        start = text.find(old)
        if start < 0 or text.find(old, start + 1) >= 0:
            raise ValueError('oldText must match exactly one location; nothing changed.')
        return save(parent, path.name, info, text.replace(old, args['newText'], 1))


def collect(lines, limit, budget):
    results = []
    for line in lines:
        if len(results) >= limit:
            results.append('[result limit reached]')
            break
        results.append(line)
        budget -= len(line) + 1
        if budget <= 0:
            results.append('[truncated]')
            break
    return '\n'.join(results)


def run_tool(name, args, cfg, check_cancel):
    started = time.monotonic()
    budget = cfg['tool_output_max_chars']

    def check():
        check_cancel()
        if time.monotonic() - started > cfg['bash_timeout_s']:
            raise ValueError('Search timed out; narrow the search path.')

    try:
        check()
        output = execute(name, args, check, budget)
        status = 0
    except (OSError, UnicodeError) as error:
        output = f'{name}: {type(error).__name__}. Check the path, permissions and UTF-8 encoding.'
        status = 1
    except ValueError as error:
        output = f'{name}: {error}'
        status = 1
    suffix = f'\n[exit {status}, {time.monotonic() - started:.1f}s]'
    if len(output) + len(suffix) > budget:
        suffix = '\n[truncated]' + suffix
        output = output[:max(0, budget - len(suffix))]
    return output + suffix
