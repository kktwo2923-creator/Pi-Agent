# Android shared-root build only

`proot.sh` is the device-specific shell launcher, **not** the binary for
regular PRoot installations. For the 2Agent shared-root release, the build
snapshot supplies this file as `assets/runtimes/alpine/arm64-v8a/proot.bin`
and sets `AlpineHostLinker` to `/bin/sh`. Do not replace the normal Android
asset in the repo. The app extracts its launcher at Alpine initialization,
not on every APK upgrade. Existing installations need the matching launcher
updated in place; never reset a workspace just to refresh it.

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
