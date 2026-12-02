#!/bin/sh
# Installiert CLAUDiA Headless aus dem entpackten .tar.gz als systemd-Dienst (startet ihn nicht).
# Aufruf: sudo ./install-service.sh [--with-token] [--port <n>]   (Standard: --no-auth, im privaten LAN ohne Token)
set -eu
ARGS="--no-auth --port 47920"
while [ $# -gt 0 ]; do
  case "$1" in
    --no-auth) ;;
    --with-token) ARGS="$(echo "$ARGS" | sed "s/--no-auth //")" ;;
    --port) ARGS="$(echo "$ARGS" | sed "s/--port [0-9]*/--port ${2:-47920}/")"; shift ;;
    -h|--help) sed -n 2,3p "$0"; exit 0 ;;
    *) echo "Unbekannte Option: $1" >&2; exit 2 ;;
  esac
  shift
done
[ "$(id -u)" = 0 ] || { echo "Bitte als root ausführen (sudo)" >&2; exit 1; }
command -v systemctl >/dev/null 2>&1 || { echo "systemd (systemctl) nicht gefunden" >&2; exit 1; }
HERE="$(cd "$(dirname "$0")" && pwd)"
DEST=/opt/claudia-headless
getent passwd claudia-headless >/dev/null 2>&1 || useradd --system --user-group --home-dir /var/lib/claudia-headless --shell /usr/sbin/nologin claudia-headless
if [ "$HERE" != "$DEST" ]; then rm -rf "$DEST"; mkdir -p "$DEST"; cp -a "$HERE/." "$DEST/"; fi
chown -R root:root "$DEST"; chmod -R u=rwX,go=rX "$DEST"
install -m 644 "$DEST/claudia-headless.service" /etc/systemd/system/claudia-headless.service
[ -f /etc/default/claudia-headless ] || install -m 644 "$DEST/claudia-headless.default" /etc/default/claudia-headless
sed -i "s|^CLAUDIA_ARGS=.*|CLAUDIA_ARGS=\"$ARGS\"|" /etc/default/claudia-headless
ln -sf "$DEST/bin/claudia-headless" /usr/local/bin/claudia-headless
systemctl daemon-reload
echo "Dienst claudia-headless installiert ($ARGS). Starten: systemctl enable --now claudia-headless"
