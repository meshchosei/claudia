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
# Laufzeit der Pakete: selbst gesetztes claudia.jdk, sonst portables Temurin 21 aus dem Cache (einmaliger Download)
. gradle/portable-jdk.sh
JDK_ARGS=()
if PACKAGING_JDK="$(claudia_jdk_configured)"; then
  echo "Paket-JDK (claudia.jdk selbst gesetzt): $PACKAGING_JDK"
else
  PACKAGING_JDK="$(claudia_portable_jdk)"
  JDK_ARGS=("-Pclaudia.jdk=$PACKAGING_JDK")
  echo "Paket-JDK (portabel): $PACKAGING_JDK"
fi
./gradlew $OFFLINE test
# glibcStrict: zu neue glibc bricht den Release-Bau ab
./gradlew $OFFLINE "${JDK_ARGS[@]}" -Pclaudia.glibcStrict=true packageDeb headlessDeb headlessDist starterZip
VERSION="$(sed -n 's/^val appVersion = "\(.*\)"$/\1/p' build.gradle.kts)"
rm -rf "$OUT"
mkdir -p "$OUT"
cp "build/compose/binaries/main/deb/claudia_${VERSION}_amd64.deb" "$OUT/"
cp "build/headless/claudia-headless_${VERSION}_amd64.deb" "build/headless/claudia-headless_${VERSION}_amd64.tar.gz" "$OUT/"
cp claudia-starter-config.zip LICENSE THIRD-PARTY-LICENSES.md DATENSCHUTZ.md PRIVACY.md "$OUT/"
FILES="claudia_${VERSION}_amd64.deb claudia-headless_${VERSION}_amd64.deb claudia-headless_${VERSION}_amd64.tar.gz claudia-starter-config.zip LICENSE THIRD-PARTY-LICENSES.md DATENSCHUTZ.md PRIVACY.md"
# Quellcode zum Release (GPL-3.0): genau der eingecheckte Stand (HEAD)
git diff --quiet HEAD -- || echo "WARNUNG: nicht eingecheckte Änderungen fehlen im Quellarchiv" >&2
git archive --format=tar.gz --prefix="claudia-${VERSION}/" -o "$OUT/claudia-${VERSION}.tar.gz" HEAD
FILES="$FILES claudia-${VERSION}.tar.gz"
(cd "$OUT" && sha256sum $FILES > SHA256SUMS)
for f in $FILES SHA256SUMS; do echo "RELEASE: $OUT/$f"; done
