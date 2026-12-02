#!/usr/bin/env bash
# Release bauen: Tests, Debian-Paket und Starter-Setup (für GitHub-Release).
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
./gradlew $OFFLINE test
./gradlew $OFFLINE packageDeb starterZip
VERSION="$(sed -n 's/^val appVersion = "\(.*\)"$/\1/p' build.gradle.kts)"
mkdir -p "$OUT"
cp "build/compose/binaries/main/deb/claudia_${VERSION}_amd64.deb" "$OUT/"
cp claudia-starter-config.zip "$OUT/"
(cd "$OUT" && sha256sum "claudia_${VERSION}_amd64.deb" claudia-starter-config.zip > SHA256SUMS)
echo "RELEASE: $OUT/claudia_${VERSION}_amd64.deb"
echo "RELEASE: $OUT/claudia-starter-config.zip"
