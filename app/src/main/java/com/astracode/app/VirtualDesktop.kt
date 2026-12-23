package com.astracode.app

import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val DESKTOP_LOCAL_URL="http://127.0.0.1:6089/vnc.html?autoconnect=true&resize=scale"
internal const val DESKTOP_SETUP_COMMAND="apt-get update && apt-get install xfce4 tigervnc-standalone-server novnc websockify dbus-x11"
internal val desktopStartScript="""
set -eu
umask 077
command -v tigervncserver >/dev/null
command -v tigervncpasswd >/dev/null
command -v websockify >/dev/null
command -v startxfce4 >/dev/null
command -v dbus-launch >/dev/null
test -f /usr/share/novnc/vnc.html
if tigervncserver -list | grep -Eq '^[[:space:]]*:?9[[:space:]]'; then
  echo 'Display :9 already exists. Stop your previous desktop session manually.'
  exit 1
fi
config="${'$'}HOME/.config/astracode-desktop"
test ! -L "${'$'}config"
mkdir -p "${'$'}config"
chmod 700 "${'$'}config"
password="${'$'}config/passwd"
test ! -L "${'$'}password"
if [ ! -s "${'$'}password" ]; then
  echo 'Choose a unique local VNC password. It is not stored in AstraCode.'
  tigervncpasswd "${'$'}password"
fi
chmod 600 "${'$'}password"
work=$(mktemp -d)
started=0
cleanup() {
  if [ "${'$'}started" = 1 ]; then tigervncserver -kill :9 >/dev/null 2>&1 || true; fi
  rm -rf -- "${'$'}work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
cat > "${'$'}work/xstartup" <<'ASTRA_DESKTOP'
#!/bin/sh
unset SESSION_MANAGER
unset DBUS_SESSION_BUS_ADDRESS
exec dbus-launch --exit-with-session startxfce4
ASTRA_DESKTOP
chmod 700 "${'$'}work/xstartup"
tigervncserver :9 -localhost yes -SecurityTypes VncAuth -PasswordFile "${'$'}password" -geometry 1280x720 -depth 24 -xstartup "${'$'}work/xstartup"
started=1
echo 'Open AstraCode virtual desktop browser. Ctrl+C here stops this session.'
websockify --web /usr/share/novnc --file-only 127.0.0.1:6089 127.0.0.1:5909
""".trimIndent()
internal fun trustedDesktopUrl(raw:String):String {
    require(raw.length in 10..1200 && raw==cleaned(raw) && raw.none(Char::isISOControl))
    val url=raw.toHttpUrl()
    require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query==null && url.fragment==null) {
        "Use the authorized HTTPS remote desktop page without embedded credentials or query parameters."
    }
    return url.toString()
}
