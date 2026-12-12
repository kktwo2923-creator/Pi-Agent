set -eu
umask 077
if ! command -v python3 >/dev/null; then
    printf '%s\n' '{"type":"preparing"}'
    apk add --no-cache --no-chown python3 >&2 || exit 70
fi
# Load the bundled sources through stdin, avoiding shell argument length limits and shared mounts.
exec python3 -I -B -S -u -c '
import json, os, runpy, sys, tempfile
from pathlib import Path
with tempfile.TemporaryDirectory(prefix="az-core-") as folder:
    root = Path(folder)
    (root / "runtime").mkdir()
    print(json.dumps({"type":"ready"}), flush=True)
    for name, source in json.loads(sys.stdin.buffer.readline()).items():
        if not name.endswith(".py") or name.startswith("/") or ".." in name:
            raise ValueError("Invalid module path")
        (root / name).write_text(source, encoding="utf-8")
    sys.path.insert(0, folder)
    runpy.run_path(str(root / "bridge.py"), run_name="__main__")
'
