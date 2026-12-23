package com.astracode.app

import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val DESKTOP_LOCAL_URL="http://127.0.0.1:6089/vnc.html?autoconnect=true&resize=scale"
internal const val DESKTOP_SETUP_COMMAND="apt-get update && apt-get install xfce4 tigervnc-standalone-server novnc websockify dbus-x11 xauth util-linux python3"
internal val desktopStartScript="""
set -eu
umask 077
# ASTRACODE_DESKTOP_SESSION_V2
for tool in Xtigervnc tigervncpasswd websockify startxfce4 dbus-launch xauth mcookie flock python3; do command -v "${'$'}tool" >/dev/null; done
test -f /usr/share/novnc/vnc.html
config="${'$'}HOME/.config/astracode-desktop"
state="${'$'}config/owner"
# Linux start time prevents a stale PID from identifying a different process.
stamp() {
  pid="${'$'}1"
  case "${'$'}pid" in ''|*[!0-9]*) return 1;; esac
  test "${'$'}pid" -gt 1 && test -r "/proc/${'$'}pid/stat" || return 1
  data=${'$'}(cat "/proc/${'$'}pid/stat") || return 1
  tail="${'$'}{data##*) }"
  set -- ${'$'}tail
  test "${'$'}#" -ge 20 && test "${'$'}1" != Z || return 1
  printf '%s\n' "${'$'}{20}"
}
owned() {
  test -d "${'$'}config" && test ! -L "${'$'}config" && test -f "${'$'}state" && test ! -L "${'$'}state" || return 1
  IFS=' ' read -r owner ownerstamp vnc vncstamp proxy proxystamp desktop desktopstamp extra < "${'$'}state" || return 1
  test -z "${'$'}extra" && test -n "${'$'}ownerstamp" && test -n "${'$'}vncstamp" && test -n "${'$'}proxystamp" && test -n "${'$'}desktopstamp" &&
    test "${'$'}ownerstamp" = "${'$'}(stamp "${'$'}owner")" && test "${'$'}vncstamp" = "${'$'}(stamp "${'$'}vnc")" &&
    test "${'$'}proxystamp" = "${'$'}(stamp "${'$'}proxy")" && test "${'$'}desktopstamp" = "${'$'}(stamp "${'$'}desktop")" || return 1
  tr '\000' '\n' < "/proc/${'$'}owner/cmdline" | grep -Fq ASTRACODE_DESKTOP_SESSION_V2
}
test ! -L "${'$'}config"
mkdir -p "${'$'}config"
chmod 700 "${'$'}config"
test ! -L "${'$'}config/lock"
exec 8>"${'$'}config/lock"
flock -n 8 || { echo 'An AstraCode desktop is already starting or running.'; exit 1; }
if owned; then echo 'An owned desktop already exists.'; exit 1; fi
test ! -L "${'$'}state"
rm -f -- "${'$'}state"
test ! -e /tmp/.X11-unix/X9 && test ! -e /tmp/.X9-lock || { echo 'Display :9 is in use.'; exit 1; }
python3 - <<'PY'
import socket
for port in (5909,6089):
    with socket.socket() as s:
        s.bind(('127.0.0.1',port))
PY
password="${'$'}config/passwd"
test ! -L "${'$'}password"
if [ ! -s "${'$'}password" ]; then
  echo 'Choose a unique local VNC password. It is not stored in AstraCode.'
  tigervncpasswd "${'$'}password" 8>&-
fi
chmod 600 "${'$'}password"
work=${'$'}(mktemp -d)
vnc="" vncstamp="" proxy="" proxystamp="" desktop="" desktopstamp=""
stateTmp=""
cleanup() {
  trap - EXIT INT TERM
  for row in "${'$'}proxy:${'$'}proxystamp" "${'$'}desktop:${'$'}desktopstamp" "${'$'}vnc:${'$'}vncstamp"; do
    p="${'$'}{row%%:*}"; s="${'$'}{row#*:}"
    if [ -n "${'$'}s" ] && [ "${'$'}s" = "${'$'}(stamp "${'$'}p" || true)" ]; then kill -TERM "${'$'}p" 2>/dev/null || true; fi
  done
  for n in 1 2 3 4 5; do
    live=0
    for row in "${'$'}proxy:${'$'}proxystamp" "${'$'}desktop:${'$'}desktopstamp" "${'$'}vnc:${'$'}vncstamp"; do
      p="${'$'}{row%%:*}"; s="${'$'}{row#*:}"
      if [ -n "${'$'}s" ] && [ "${'$'}s" = "${'$'}(stamp "${'$'}p" || true)" ]; then live=1; fi
    done
    [ "${'$'}live" = 1 ] || break
    sleep 1
  done
  for row in "${'$'}proxy:${'$'}proxystamp" "${'$'}desktop:${'$'}desktopstamp" "${'$'}vnc:${'$'}vncstamp"; do
    p="${'$'}{row%%:*}"; s="${'$'}{row#*:}"
    if [ -n "${'$'}s" ] && [ "${'$'}s" = "${'$'}(stamp "${'$'}p" || true)" ]; then kill -KILL "${'$'}p" 2>/dev/null || true; fi
  done
  wait 2>/dev/null || true
  rm -f -- "${'$'}state"
  if [ -n "${'$'}stateTmp" ]; then rm -f -- "${'$'}stateTmp"; fi
  rm -rf -- "${'$'}work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
touch "${'$'}work/Xauthority"
xauth -f "${'$'}work/Xauthority" add :9 . "${'$'}(mcookie)"
Xtigervnc :9 -localhost yes -rfbport 5909 -SecurityTypes VncAuth -PasswordFile "${'$'}password" -geometry 1280x720 -depth 24 -nolisten tcp -auth "${'$'}work/Xauthority" 8>&- &
vnc=${'$'}!; vncstamp=${'$'}(stamp "${'$'}vnc")
python3 - <<'PY'
import socket,time
for _ in range(40):
    try:
        with socket.create_connection(('127.0.0.1',5909),timeout=1) as s:
            if s.recv(12).startswith(b'RFB '): break
    except OSError: pass
    time.sleep(.25)
else: raise SystemExit('VNC protocol was not ready')
PY
unset SESSION_MANAGER DBUS_SESSION_BUS_ADDRESS
DISPLAY=:9 XAUTHORITY="${'$'}work/Xauthority" dbus-launch --exit-with-session startxfce4 8>&- &
desktop=${'$'}!; desktopstamp=${'$'}(stamp "${'$'}desktop")
websockify --web /usr/share/novnc --file-only 127.0.0.1:6089 127.0.0.1:5909 8>&- &
proxy=${'$'}!; proxystamp=${'$'}(stamp "${'$'}proxy")
owner=${'$'}BASHPID
ownerstamp=${'$'}(stamp "${'$'}owner")
stateTmp=${'$'}(mktemp "${'$'}config/owner.XXXXXX")
printf '%s %s %s %s %s %s %s %s\n' "${'$'}owner" "${'$'}ownerstamp" "${'$'}vnc" "${'$'}vncstamp" "${'$'}proxy" "${'$'}proxystamp" "${'$'}desktop" "${'$'}desktopstamp" > "${'$'}stateTmp"
mv -- "${'$'}stateTmp" "${'$'}state"
echo 'AstraCode desktop processes started. Open the browser after status verifies. Stop from AstraCode or Ctrl+C here.'
wait -n "${'$'}vnc" "${'$'}proxy" "${'$'}desktop"
""".trimIndent()
internal val desktopStatusScript="""
set -u
config="${'$'}HOME/.config/astracode-desktop"
state="${'$'}config/owner"
# Linux start time prevents a stale PID from identifying a different process.
stamp() {
  pid="${'$'}1"
  case "${'$'}pid" in ''|*[!0-9]*) return 1;; esac
  test "${'$'}pid" -gt 1 && test -r "/proc/${'$'}pid/stat" || return 1
  data=${'$'}(cat "/proc/${'$'}pid/stat") || return 1
  tail="${'$'}{data##*) }"
  set -- ${'$'}tail
  test "${'$'}#" -ge 20 && test "${'$'}1" != Z || return 1
  printf '%s\n' "${'$'}{20}"
}
owned() {
  test -d "${'$'}config" && test ! -L "${'$'}config" && test -f "${'$'}state" && test ! -L "${'$'}state" || return 1
  IFS=' ' read -r owner ownerstamp vnc vncstamp proxy proxystamp desktop desktopstamp extra < "${'$'}state" || return 1
  test -z "${'$'}extra" && test -n "${'$'}ownerstamp" && test -n "${'$'}vncstamp" && test -n "${'$'}proxystamp" && test -n "${'$'}desktopstamp" &&
    test "${'$'}ownerstamp" = "${'$'}(stamp "${'$'}owner")" && test "${'$'}vncstamp" = "${'$'}(stamp "${'$'}vnc")" &&
    test "${'$'}proxystamp" = "${'$'}(stamp "${'$'}proxy")" && test "${'$'}desktopstamp" = "${'$'}(stamp "${'$'}desktop")" || return 1
  tr '\000' '\n' < "/proc/${'$'}owner/cmdline" | grep -Fq ASTRACODE_DESKTOP_SESSION_V2
}
if owned; then printf 'ASTRA_DESKTOP_OWNED\n'; else printf 'ASTRA_DESKTOP_UNVERIFIED\n'; fi
""".trimIndent()
internal val desktopStopScript="""
set -eu
config="${'$'}HOME/.config/astracode-desktop"
state="${'$'}config/owner"
# Linux start time prevents a stale PID from identifying a different process.
stamp() {
  pid="${'$'}1"
  case "${'$'}pid" in ''|*[!0-9]*) return 1;; esac
  test "${'$'}pid" -gt 1 && test -r "/proc/${'$'}pid/stat" || return 1
  data=${'$'}(cat "/proc/${'$'}pid/stat") || return 1
  tail="${'$'}{data##*) }"
  set -- ${'$'}tail
  test "${'$'}#" -ge 20 && test "${'$'}1" != Z || return 1
  printf '%s\n' "${'$'}{20}"
}
owned() {
  test -d "${'$'}config" && test ! -L "${'$'}config" && test -f "${'$'}state" && test ! -L "${'$'}state" || return 1
  IFS=' ' read -r owner ownerstamp vnc vncstamp proxy proxystamp desktop desktopstamp extra < "${'$'}state" || return 1
  test -z "${'$'}extra" && test -n "${'$'}ownerstamp" && test -n "${'$'}vncstamp" && test -n "${'$'}proxystamp" && test -n "${'$'}desktopstamp" &&
    test "${'$'}ownerstamp" = "${'$'}(stamp "${'$'}owner")" && test "${'$'}vncstamp" = "${'$'}(stamp "${'$'}vnc")" &&
    test "${'$'}proxystamp" = "${'$'}(stamp "${'$'}proxy")" && test "${'$'}desktopstamp" = "${'$'}(stamp "${'$'}desktop")" || return 1
  tr '\000' '\n' < "/proc/${'$'}owner/cmdline" | grep -Fq ASTRACODE_DESKTOP_SESSION_V2
}
owned || { echo 'No fully verified owned desktop session; inspect the interactive terminal.'; exit 1; }
kill -TERM "${'$'}owner"
for n in 1 2 3 4 5 6 7 8 9 10; do
  if [ ! -e "${'$'}state" ] && [ "${'$'}ownerstamp" != "${'$'}(stamp "${'$'}owner" || true)" ]; then echo ASTRA_DESKTOP_STOPPED; exit 0; fi
  sleep 1
done
echo 'Stop not confirmed; inspect the interactive terminal.'
exit 1
""".trimIndent()
internal fun trustedDesktopUrl(raw:String):String {
    require(raw.length in 10..1200 && raw==cleaned(raw) && raw.none(Char::isISOControl))
    val url=raw.toHttpUrl()
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query==null && url.fragment==null) {
        "Use the authorized HTTPS remote desktop page without embedded credentials or query parameters."
    }
    return url.toString()
}
