#!/usr/bin/env bash
# Release bauen: Tests, Desktop-Paket, Headless-Pakete (LAN, ohne Desktop) und Starter-Setup (für GitHub-Release).
# Aufruf: ./build-release.sh [--online] [--out <ordner>]   (Standard: build/release)
set -euo pipefail
OFFLINE="--offline"; OUT="build/release"
while [ $# -gt 0 ]; do
  case "$1" in
    --online) OFFLINE="" ;;
    --out) OUT="${2:-}"; shift ;;
    -h|--help) sed -n 2,3p "$0"; exit 0 ;;
    *) echo "FEHLER: unbekannte Option $1" >&2; exit 2 ;;
  esac
  shift
done
cd "$(dirname "${BASH_SOURCE[0]}")"
# JDK 17–21 wählen (auch jpackage für die .deb-Pakete) – dieselbe Erkennung wie in ./gradlew
. gradle/find-jdk.sh
claudia_select_jdk || true
echo "JDK: ${JAVA_HOME:-$(command -v java)}"
./gradlew $OFFLINE test
./gradlew $OFFLINE packageDeb headlessDeb headlessDist starterZip
VERSION="$(sed -n 's/^val appVersion = "\(.*\)"$/\1/p' build.gradle.kts)"
rm -rf "$OUT"
mkdir -p "$OUT"
cp "build/compose/binaries/main/deb/claudia_${VERSION}_amd64.deb" "$OUT/"
cp "build/headless/claudia-headless_${VERSION}_amd64.deb" "build/headless/claudia-headless_${VERSION}_amd64.tar.gz" "$OUT/"
cp claudia-starter-config.zip LICENSE THIRD-PARTY-LICENSES.md DATENSCHUTZ.md PRIVACY.md "$OUT/"
FILES="claudia_${VERSION}_amd64.deb claudia-headless_${VERSION}_amd64.deb claudia-headless_${VERSION}_amd64.tar.gz claudia-starter-config.zip LICENSE THIRD-PARTY-LICENSES.md DATENSCHUTZ.md PRIVACY.md"
(cd "$OUT" && sha256sum $FILES > SHA256SUMS)
for f in $FILES SHA256SUMS; do echo "RELEASE: $OUT/$f"; done
