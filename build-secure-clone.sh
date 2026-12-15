#!/usr/bin/env bash
# Abgesicherten CLAUDiA-Headless-Klon bauen (Mietserver / SSH-Tunnel).
#
# Der Klon bekommt einen eincompilierten 256-Bit-Schlüssel (MCP nur damit), optional ein Zeitlimit, keine LAN-Discovery,
# bindet nur an 127.0.0.1 und zeigt im Terminal nur die Versionsnummer. Gebaut wird in einer temporären Arbeitskopie –
# der Schlüssel landet nie im build/-Ordner dieser Quellen. Den Schlüssel übernimmt das Skript aus CLONE_SECRET
# (so ruft CLAUDiA es auf); fehlt er, wird einer erzeugt und einmal ausgegeben.
set -euo pipefail

usage() {
  cat <<'EOF'
Aufruf: ./build-secure-clone.sh --name <name> [--expires never|<n>|<n>m|<n>h|<n>d|<n>w|<datum>|<epochMillis>]
                                [--arch amd64|arm64] [--deb] [--out <ordner>] [--port <n>] [--online] [--dry-run]

  --name      Klon-Name (3–40 Zeichen a–z, 0–9, -) → claudia-clone-<name>.tar.gz
  --expires   Zeitlimit (Standard: never = unbegrenzt; 72 = 72 Stunden, 30m, 3d, 1w, 2030-01-31 18:30, ISO-8601)
  --arch      amd64 (mit gebündelter Java-Laufzeit, Rückfall System-Java) oder arm64 (System-Java ≥ 17)
  --deb       zusätzlich claudia-clone-<name>.deb (nur amd64)
  --out       Zielordner (Standard: ~/claudia-clones)
  --port      MCP-Port des Klons (Standard 47920 Server, lokal 47930+; start.sh, systemd-Unit, Tunnel-Vorschlag)
  --online    Gradle darf Abhängigkeiten laden (Standard: --offline)
  --dry-run   nur prüfen und den Plan zeigen, nichts bauen

Java-Laufzeit (amd64): selbst gesetztes claudia.jdk (CLAUDIA_JDK oder gradle.properties), sonst portables Temurin 21 aus
~/.cache/claudia-build/ (einmaliger Download, auch ohne --online). Verlangt sie mehr als glibc 2.31, bricht der Bau ab.

Kanäle/Selbstbereinigung/Rufname (clone.displayName): Umgebungsvariable CLONE_CONFIG = Pfad einer config.properties,
die ins Paket kommt. Ohne Eintrag ist der Rufname der Klon-Name.
Schlüssel: Umgebungsvariable CLONE_SECRET (32–128 Zeichen A–Z a–z 0–9 _ -), sonst neu erzeugt (64 Hex = 256 Bit).
EOF
}

NAME="" EXPIRES="never" ARCH="amd64" DEB=0 OUT="${HOME}/claudia-clones" PORT=47920 OFFLINE="--offline" DRY=0
while [ $# -gt 0 ]; do
  case "$1" in
    --name) NAME="${2:-}"; shift ;;
    --name=*) NAME="${1#*=}" ;;
    --expires) EXPIRES="${2:-}"; shift ;;
    --expires=*) EXPIRES="${1#*=}" ;;
    --arch) ARCH="${2:-}"; shift ;;
    --arch=*) ARCH="${1#*=}" ;;
    --out) OUT="${2:-}"; shift ;;
    --out=*) OUT="${1#*=}" ;;
    --port) PORT="${2:-}"; shift ;;
    --port=*) PORT="${1#*=}" ;;
    --deb) DEB=1 ;;
    --online) OFFLINE="" ;;
    --dry-run) DRY=1 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "FEHLER: unbekannte Option $1" >&2; usage >&2; exit 2 ;;
  esac
  shift
done

fail() { echo "FEHLER: $*" >&2; exit 2; }

NAME="$(printf '%s' "$NAME" | tr 'A-Z_ ' 'a-z--')"
[[ "$NAME" =~ ^[a-z0-9][a-z0-9-]{1,38}[a-z0-9]$ ]] || fail "--name: 3–40 Zeichen a–z, 0–9, - (z. B. hetzner-1)"
[[ "$ARCH" == amd64 || "$ARCH" == arm64 ]] || fail "--arch: amd64 oder arm64"
[[ "$DEB" == 0 || "$ARCH" == amd64 ]] || fail "--deb gibt es nur für amd64 (arm64: .tar.gz mit System-Java)"
[[ "$PORT" =~ ^[0-9]+$ ]] && [ "$PORT" -ge 1 ] && [ "$PORT" -le 65535 ] || fail "--port: 1–65535"

NOW_MS=$(( $(date +%s) * 1000 ))
# Gleiche Regeln wie CloneExpiryParser in der App: leer/never/0 = unbegrenzt, reine Zahl = Stunden, <n>m/h/d/w,
# Datum/Uhrzeit (2030-01-31 18:30) oder ISO-8601, ab 12 Ziffern Epoch-Millisekunden
RAW_EXPIRES="$(printf '%s' "$EXPIRES" | tr -s '[:space:]' ' ' | sed 's/^ //; s/ $//')"
EXPIRES="$(printf '%s' "$RAW_EXPIRES" | tr 'A-Z' 'a-z' | tr -d ' ')"
EXPIRES_FORMATS="never, <n> (Stunden), <n>m, <n>h, <n>d, <n>w, YYYY-MM-DD HH:mm, ISO-8601 oder Epoch-Millisekunden"
DATE_RE='^[0-9]{4}-[0-9]{2}-[0-9]{2}([ Tt][0-9]{2}:[0-9]{2}(:[0-9]{2}([.][0-9]+)?)?([Zz]|[+-][0-9]{2}:?[0-9]{2})?)?$'
if [[ "$EXPIRES" =~ ^[0-9]{1,7}$ && "$EXPIRES" =~ [1-9] ]]; then EXPIRES="${EXPIRES}h"; fi   # reine Zahl = Stunden
if [[ "$EXPIRES" =~ ^(never|none|nie|unbegrenzt|unlimited|0+)?$ ]]; then
  EXPIRES_AT=0
elif [[ "$EXPIRES" =~ ^([0-9]{1,7})(m|min|h|std|d|t|w)$ ]]; then
  N=$(( 10#${BASH_REMATCH[1]} ))
  case "${BASH_REMATCH[2]}" in m|min) UNIT=60000 ;; h|std) UNIT=3600000 ;; d|t) UNIT=86400000 ;; *) UNIT=604800000 ;; esac
  [ "$N" -gt 0 ] && [ $(( N * UNIT )) -le $(( 87600 * 3600000 )) ] || fail "--expires: Dauer 1 Minute bis 10 Jahre"
  EXPIRES_AT=$(( NOW_MS + N * UNIT ))
elif [[ "$EXPIRES" =~ ^[0-9]{12,}$ ]]; then
  EXPIRES_AT="$EXPIRES"
elif [[ "$RAW_EXPIRES" =~ $DATE_RE ]]; then
  S="$(date -d "$(printf '%s' "$RAW_EXPIRES" | sed -E 's/^([0-9-]+)[Tt]/\1 /; s/z$/Z/')" +%s 2>/dev/null)" || fail "--expires: Datum nicht lesbar ($EXPIRES_FORMATS)"
  EXPIRES_AT=$(( S * 1000 ))
else
  fail "--expires: $EXPIRES_FORMATS"
fi
[ "$EXPIRES_AT" = 0 ] || [ "$EXPIRES_AT" -gt "$NOW_MS" ] || fail "--expires liegt in der Vergangenheit"

GENERATED=0
SECRET="${CLONE_SECRET:-}"
if [ -z "$SECRET" ]; then
  SECRET="$(od -An -tx1 -N32 /dev/urandom | tr -d ' \n')"
  GENERATED=1
fi
[[ "$SECRET" =~ ^[A-Za-z0-9_-]{32,128}$ ]] || fail "CLONE_SECRET: 32–128 Zeichen A–Z a–z 0–9 _ -"

# optional: config.properties (Kanäle, Selbstbereinigung), die ins Paket kommt
CONFIG="${CLONE_CONFIG:-}"
if [ -n "$CONFIG" ]; then
  [ -f "$CONFIG" ] || fail "CLONE_CONFIG: Datei nicht gefunden"
  CONFIG="$(readlink -f "$CONFIG")"
fi

SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PKG="claudia-clone-${NAME}"
TASKS="cloneDist"; [ "$DEB" = 1 ] && TASKS="cloneDist packageDeb"

if [ "$DRY" = 1 ]; then
  echo "PLAN: ${PKG} arch=${ARCH} expiresAt=${EXPIRES_AT} deb=${DEB} port=${PORT} out=${OUT} tasks=${TASKS}"
  echo "PLAN: Schlüssel gesetzt (${#SECRET} Zeichen), Quellen ${SRC}"
  [ -z "$CONFIG" ] || echo "PLAN: config.properties kommt ins Paket"
  exit 0
fi

# Laufzeit im Paket (nur amd64, arm64 nutzt System-Java): selbst gesetztes claudia.jdk, sonst portables Temurin 21 aus
# dem Cache – wie in ./build-release.sh. glibcStrict: zu neue glibc bricht den Bau ab.
JDK_ARGS=()
if [ "$ARCH" = amd64 ]; then
  . "$SRC/gradle/portable-jdk.sh"
  if PACKAGING_JDK="$(cd "$SRC" && claudia_jdk_configured)"; then
    echo "Paket-JDK (claudia.jdk selbst gesetzt): $PACKAGING_JDK"
    JDK_ARGS=(-Pclaudia.glibcStrict=true)
  else
    PACKAGING_JDK="$(claudia_portable_jdk)"
    JDK_ARGS=("-Pclaudia.jdk=$PACKAGING_JDK" -Pclaudia.glibcStrict=true)
    echo "Paket-JDK (portabel): $PACKAGING_JDK"
  fi
fi

WORK="$(mktemp -d "${TMPDIR:-/tmp}/claudia-clone.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
echo "Arbeitskopie: ${WORK}"
tar -C "$SRC" --exclude=./build --exclude=./.gradle --exclude=./.git --exclude=./.idea --exclude=./.kotlin -cf - . | tar -C "$WORK" -xf -

echo "Baue ${PKG} (${ARCH}$( [ "$EXPIRES_AT" = 0 ] && echo ", unbegrenzt" || echo ", Ablauf $(date -d "@$(( EXPIRES_AT / 1000 ))" '+%Y-%m-%d %H:%M')" )) …"
# Schlüssel über die Umgebung (nicht in der Prozessliste); Gradle liest ORG_GRADLE_PROJECT_* als Project-Property
( cd "$WORK" && ORG_GRADLE_PROJECT_cloneSecret="$SECRET" ./gradlew $OFFLINE -q --console=plain "${JDK_ARGS[@]}" \
    -PcloneName="$NAME" -PcloneExpiresAt="$EXPIRES_AT" -PcloneStealth=true -PcloneArch="$ARCH" -PclonePort="$PORT" \
    ${CONFIG:+"-PcloneConfig=$CONFIG"} $TASKS )

mkdir -p "$OUT"
umask 077
cp "$WORK/build/clone/${PKG}.tar.gz" "$OUT/${PKG}.tar.gz"; chmod 600 "$OUT/${PKG}.tar.gz"
echo "PAKET: $OUT/${PKG}.tar.gz"
if [ "$DEB" = 1 ]; then
  cp "$WORK"/build/compose/binaries/main/deb/"${PKG}"_*_amd64.deb "$OUT/${PKG}.deb"; chmod 600 "$OUT/${PKG}.deb"
  echo "PAKET: $OUT/${PKG}.deb"
fi
[ "$GENERATED" = 1 ] && echo "SCHLÜSSEL: ${SECRET}   (einmalig angezeigt – in CLAUDiA als Remote-Klon mit diesem Token eintragen)"
echo "SERVER: tar xzf ${PKG}.tar.gz && ./${PKG}/start.sh   (Port ${PORT}, belegt → nächster freier)"
echo "STOPP: ./${PKG}/stop.sh"
echo "DIENST: sudo ./${PKG}/install-service.sh --port ${PORT} --local-port 47950 --tunnel-target <nutzer>@<server>   (löst alte Klon-Dienste ab, startet und prüft den Dienst, gibt den fertigen TUNNEL-Befehl aus; nur vorbereiten: --no-start)"
echo "TUNNEL: ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:${PORT} <nutzer>@<server>   → http://127.0.0.1:47950/mcp"
