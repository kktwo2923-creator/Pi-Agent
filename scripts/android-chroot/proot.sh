#!/system/bin/sh
# Aether chroot runtime shim: drops PRoot for a real chroot.
# argv: [--elevated] --link2symlink -0 -r ROOT [-b SRC[:DST]]... [-w CWD] CMD [ARGS...]

SELF="$0"

if [ "$1" != "--elevated" ] && [ "$1" != "--private" ]; then
  if [ "$(id -u)" != "0" ]; then
    Q=""
    for a in "$SELF" --elevated "$@"; do
      e=$(printf '%s' "$a" | sed "s/'/'\\\\''/g")
      Q="$Q '$e'"
    done
    for s in /system/bin/su /system/xbin/su /debug_ramdisk/su /sbin/su; do
      if [ -x "$s" ]; then exec "$s" -c "$Q"; fi
    done
    exec /system/bin/sh -c "su -c $Q"
    echo "aether-chroot: cannot escalate to root (su unavailable); grant root in KernelSU" >&2
    exit 126
  fi
  set -- --elevated "$@"
fi
# unshare must exec the launcher: running it as a child leaves this shell in the
# caller's namespace. Never bind anything into Minis or the system namespace.
if [ "$1" = "--elevated" ]; then
  shift
  exec /system/bin/unshare -m /system/bin/sh "$SELF" --private "$(readlink /proc/self/ns/mnt)" "$@"
fi
parent_ns="$2"
shift 2
if [ -z "$parent_ns" ] || [ "$(readlink /proc/self/ns/mnt)" = "$parent_ns" ] || ! mount -o rprivate none /; then
  echo "2Agent: cannot isolate runtime mounts" >&2
  exit 125
fi

ROOT=""; CWD="/"; BINDS=""
while [ $# -gt 0 ]; do
  case "$1" in
    --link2symlink|-0|--kill-on-exit|-v|-q) shift ;;
    -r) ROOT="$2"; shift 2 ;;
    -b) BINDS="${BINDS}${2}
"; shift 2 ;;
    -w) CWD="$2"; shift 2 ;;
    --) shift; break ;;
    -*) shift ;;
    *) break ;;
  esac
done

ROOT="${ROOT%/}"
if [ -z "$ROOT" ] || [ ! -d "$ROOT" ]; then
  echo "aether-chroot: invalid rootfs '${ROOT}'" >&2
  exit 125
fi
# First run: the App extracts the rootfs in the background; wait briefly for /bin/sh.
i=0
while { [ ! -e "$ROOT/bin/sh" ] && [ ! -L "$ROOT/bin/sh" ]; } && [ "$i" -lt 20 ]; do
  sleep 1; i=$((i+1))
done
if [ ! -e "$ROOT/bin/sh" ] && [ ! -L "$ROOT/bin/sh" ]; then
  echo "aether-chroot: rootfs '${ROOT}' is not ready (extraction incomplete)" >&2
  exit 125
fi

# Level-3 sharing: run inside one shared Debian root when it is ready.
APP_ROOT="$ROOT"
has_shell() { [ -e "$1/bin/sh" ] || [ -L "$1/bin/sh" ]; }
SHARED_ROOT=/data/data/com.openminis.app/files/alpine-rootfs
{ has_shell "$SHARED_ROOT" && { [ -x "$SHARED_ROOT/usr/bin/node" ] || [ -x "$SHARED_ROOT/usr/local/bin/node" ]; }; } || SHARED_ROOT=/data/local/shared/rootfs
if has_shell "$SHARED_ROOT" && { [ -x "$SHARED_ROOT/usr/bin/node" ] || [ -x "$SHARED_ROOT/usr/local/bin/node" ]; }; then
  ROOT="$SHARED_ROOT"
fi

# The shared root may retain unreachable DNS servers from a previous network.
# Expose only this app's resolver inside this process tree; never rewrite the
# shared file. Leave the bridge and its children on the same resolver.
if [ "$ROOT" != "$APP_ROOT" ]; then
  src_dns="$APP_ROOT/etc/resolv.conf"
  dst_dns="$ROOT/etc/resolv.conf"
  if [ -f "$src_dns" ] && [ -s "$src_dns" ] && [ ! -L "$src_dns" ] &&
     [ -f "$dst_dns" ] && [ ! -L "$dst_dns" ] && [ ! -L "$ROOT/etc" ] && [ ! -L "$APP_ROOT/etc" ]; then
    mount -o bind "$src_dns" "$dst_dns" || exit 125
    # Android toybox cannot remount a file bind read-only. Use the KernelSU
    # mount applet where available, preserving the host's mount restrictions.
    if [ -x /data/adb/ksu/bin/busybox ]; then
      /data/adb/ksu/bin/busybox mount -o remount,bind,ro,nosuid,nodev,noexec "$src_dns" "$dst_dns" || exit 125
    fi
  else
    echo "2Agent: resolver missing or unsafe; cannot mount app DNS" >&2
    exit 125
  fi
fi

mkdir -p "$ROOT/proc" "$ROOT/dev" "$ROOT/sys" "$ROOT/tmp" 2>/dev/null

if ! grep -qF " $ROOT/proc " /proc/self/mounts 2>/dev/null; then
  mount -t proc proc "$ROOT/proc" 2>/dev/null
fi
if ! grep -qF " $ROOT/dev " /proc/self/mounts 2>/dev/null; then
  mount -o rbind /dev "$ROOT/dev" 2>/dev/null || mount -o bind /dev "$ROOT/dev" 2>/dev/null
fi
if ! grep -qF " $ROOT/sys " /proc/self/mounts 2>/dev/null; then
  mount -o rbind /sys "$ROOT/sys" 2>/dev/null || mount -o bind /sys "$ROOT/sys" 2>/dev/null
fi

# Aether's own bridge/extension tree lives in its APK rootfs; expose it here.
if [ "$ROOT" != "$APP_ROOT" ] && [ -d "$APP_ROOT/root/.aether" ]; then
  mkdir -p "$ROOT/root/.aether" 2>/dev/null
  grep -qF " $ROOT/root/.aether " /proc/self/mounts 2>/dev/null || mount -o bind "$APP_ROOT/root/.aether" "$ROOT/root/.aether" 2>/dev/null
fi

# Shared caches across Aether / FreeHand / Minis (best effort)
SHARED=/data/local/shared
if [ -d "$SHARED" ]; then
  mkdir -p "$ROOT/root/.npm" "$ROOT/var/cache/apk" "$ROOT/var/cache/apt" 2>/dev/null
  grep -qF " $ROOT/root/.npm " /proc/self/mounts 2>/dev/null || mount -o bind "$SHARED/npm" "$ROOT/root/.npm" 2>/dev/null
  grep -qF " $ROOT/var/cache/apk " /proc/self/mounts 2>/dev/null || mount -o bind "$SHARED/apk" "$ROOT/var/cache/apk" 2>/dev/null
  grep -qF " $ROOT/var/cache/apt " /proc/self/mounts 2>/dev/null || mount -o bind "$SHARED/apt" "$ROOT/var/cache/apt" 2>/dev/null
fi

OLDIFS=$IFS; IFS='
'
for b in $BINDS; do
  [ -z "$b" ] && continue
  src="${b%%:*}"; dst="${b#*:}"
  [ "$dst" = "$b" ] && dst="$src"
  mkdir -p "$ROOT$dst" 2>/dev/null
  if ! grep -qF " $ROOT$dst " /proc/self/mounts 2>/dev/null; then
    mount -o bind "$src" "$ROOT$dst" 2>/dev/null || mount -o rbind "$src" "$ROOT$dst" 2>/dev/null
  fi
done
IFS=$OLDIFS

if [ "$ROOT" = "$APP_ROOT" ] && [ ! -s "$ROOT/etc/resolv.conf" ]; then
  echo 'nameserver 223.5.5.5' > "$ROOT/etc/resolv.conf" 2>/dev/null
  echo 'nameserver 1.1.1.1' >> "$ROOT/etc/resolv.conf" 2>/dev/null
fi
chmod 1777 "$ROOT/tmp" 2>/dev/null

exec chroot "$ROOT" /bin/sh -c 'cd "$1" 2>/dev/null || cd /; shift; exec "$@"' sh "$CWD" "$@"
