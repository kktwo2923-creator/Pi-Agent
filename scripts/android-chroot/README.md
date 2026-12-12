# Android shared-root build only

`proot.sh` is the device-specific shell launcher, **not** the binary for
regular PRoot installations. The 2.1.7 shared-root release extracted this file
as `bin/proot`. On an in-place upgrade, both terminal and command paths use
`/system/bin/sh` only for that exact installed launcher (pinned digest in
`AlpineLauncher.kt`). New installs keep the native PRoot asset and linker.
Do not replace the normal Android asset or reset a workspace during an update.

The launcher executes inside its own mount namespace. When the selected
root belongs to another app, it binds 2Agent's own `etc/resolv.conf` instead
of inheriting that app's last network. The other root's resolver must not be
rewritten. The mounted file is a snapshot of the inode at launch: restart the
bridge if replacing the app's resolver via atomic rename. No API host or IP
is pinned.

For a smoke test on the device, run `node -e 'require("node:dns").lookup(
"example.org", (e, address) => { if (e) throw e; console.log(address) })'`
from the app terminal, and `python3 -c 'import socket; print(socket.gethostbyname("example.org"))'`.
Repeat with the configured provider host (without tokens), verify HTTPS with
certificate validation on, and check that the parent namespace's resolver
has the same hash before and after.
