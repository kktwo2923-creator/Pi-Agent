#!/bin/sh
# Start FreeHand in Pi Agent's existing Alpine runtime, with a separate state directory.
set -eu
umask 077
base=/root/.aether/freehand
export FREEHAND_HOME="$base/state"
mkdir -p "$FREEHAND_HOME"
cd /workspace

version=0.1.5
venv=/opt/freehand/venv/bin/python3
# Reuse a compatible preinstalled distribution, not its user's configuration.
if [ -x "$venv" ] && "$venv" -I -B -c 'import sys; from freehand import server; sys.exit(server.__version__ != sys.argv[1])' "$version" 2>/dev/null; then
    python=$venv
    site=''
else
    python=python3
    if ! "$python" -I -m pip --version >/dev/null 2>&1; then
        printf '%s\n' preparing
        apk add --no-cache --no-chown python3 py3-pip ca-certificates >&2
    fi
    abi=$("$python" -I -c 'import sysconfig; print(sysconfig.get_config_var("SOABI"))')
    case "$abi" in ''|*[!A-Za-z0-9_.-]*) exit 65;; esac
    site="$base/freehand-$version-$abi"
    if [ ! -f "$site/.ready" ]; then
        printf '%s\n' preparing
        stage=$(mktemp -d "$base/install.XXXXXX")
        trap 'rm -rf -- "$stage"' EXIT
        trap 'exit 130' INT
        trap 'exit 143' TERM HUP
        "$python" -I -m pip --isolated --disable-pip-version-check --no-input install \
            --index-url https://pypi.org/simple --no-cache-dir --only-binary=:all: \
            --target "$stage" "freehand-ai==$version" >&2
        "$python" -I -S -c 'import sys; sys.path.insert(0, sys.argv[1]); from freehand import server; sys.exit(server.__version__ != sys.argv[2])' "$stage" "$version" >&2
        touch "$stage/.ready"
        # Concurrent launches can reuse a completed install, never a half-written one.
        "$python" -I -c '
import os, sys
try:
    os.rename(sys.argv[1], sys.argv[2])
except OSError:
    if not os.path.isfile(os.path.join(sys.argv[2], ".ready")):
        raise
' "$stage" "$site"
        rm -rf -- "$stage"
        trap - EXIT INT TERM HUP
    fi
fi

exec "$python" -I -B -u -c '
import os, signal, sys, threading
if sys.argv[1]:
    sys.path.insert(0, sys.argv[1])
    # FreeHand starts its terminal and CLI helpers with the same interpreter.
    os.environ["PYTHONPATH"] = sys.argv[1]
from freehand.cli import main

# Background launchers may inherit SIG_IGN. Restore the Python KeyboardInterrupt handler.
signal.signal(signal.SIGINT, signal.default_int_handler)

# EOF asks the official server to stop its workers and close their transcripts.
def watch_owner():
    os.read(0, 1)
    os.kill(os.getpid(), signal.SIGINT)

threading.Thread(target=watch_owner, daemon=True).start()
raise SystemExit(main(["web", "--json", "--no-open"]))
' "$site"
