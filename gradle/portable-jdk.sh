# shellcheck shell=sh
# CLAUDiA: portables JDK für die Pakete (claudia.jdk). Eclipse Temurin ist gegen eine alte glibc gebaut, die gebündelte
# Laufzeit startet damit auch auf Linux Mint 20/21, Ubuntu 20.04/22.04 und Debian 11+. Wird von ./build-release.sh
# und ./build-secure-clone.sh eingebunden (POSIX sh). Version, Adresse und Prüfsumme gehören zusammen und werden gemeinsam geändert.
CLAUDIA_PORTABLE_JDK_VERSION="21.0.13.1+2"
CLAUDIA_PORTABLE_JDK_URL="${CLAUDIA_PORTABLE_JDK_URL:-https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_x64_linux_hotspot_21.0.13.1_2.tar.gz}"
CLAUDIA_PORTABLE_JDK_SHA256="${CLAUDIA_PORTABLE_JDK_SHA256:-bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e}"

# Selbst gesetztes claudia.jdk (CLAUDIA_JDK oder gradle.properties) ausgeben; 1 = keines gesetzt.
claudia_jdk_configured() {
    if [ -n "${CLAUDIA_JDK:-}" ]; then echo "$CLAUDIA_JDK"; return 0; fi
    for claudia_f in "${GRADLE_USER_HOME:-${HOME:-/nonexistent}/.gradle}/gradle.properties" gradle.properties; do
        [ -f "$claudia_f" ] || continue
        claudia_p=$(sed -n 's/^[[:space:]]*claudia\.jdk[[:space:]]*[=:][[:space:]]*//p' "$claudia_f" | tail -n 1)
        if [ -n "$claudia_p" ]; then echo "$claudia_p"; return 0; fi
    done
    return 1
}

# Ablageort im Cache (je Version ein Ordner).
claudia_portable_jdk_dir() {
    echo "${CLAUDIA_BUILD_CACHE:-${XDG_CACHE_HOME:-$HOME/.cache}/claudia-build}/jdk-$CLAUDIA_PORTABLE_JDK_VERSION"
}

# 0 = unter $1 liegt das vollständige, zur Prüfsumme passende JDK.
claudia_portable_jdk_ok() {
    [ -x "$1/bin/java" ] && [ -x "$1/bin/jlink" ] && [ -x "$1/bin/jpackage" ] && [ -d "$1/jmods" ] &&
        [ "$(cat "$1/.claudia-sha256" 2>/dev/null)" = "$CLAUDIA_PORTABLE_JDK_SHA256" ]
}

# JDK-Ordner ausgeben (Meldungen auf stderr). Lädt nur, wenn der Cache fehlt; Prüfsumme vor dem Entpacken.
claudia_portable_jdk() (
    set -e
    dir=$(claudia_portable_jdk_dir)
    if claudia_portable_jdk_ok "$dir"; then echo "$dir"; exit 0; fi
    if [ "$(uname -m)" != x86_64 ]; then
        echo "FEHLER: die amd64-Pakete brauchen einen x86_64-Rechner (oder claudia.jdk selbst setzen)" >&2; exit 1
    fi
    mkdir -p "$(dirname "$dir")"
    tmp=$(mktemp -d "$(dirname "$dir")/download.XXXXXX")
    trap 'rm -rf "$tmp"' EXIT
    echo "Lade portables JDK $CLAUDIA_PORTABLE_JDK_VERSION (einmalig, ca. 200 MB) …" >&2
    curl -fL --retry 3 --silent --show-error -o "$tmp/jdk.tar.gz" "$CLAUDIA_PORTABLE_JDK_URL" >&2
    if ! echo "$CLAUDIA_PORTABLE_JDK_SHA256  $tmp/jdk.tar.gz" | sha256sum -c --status; then
        echo "FEHLER: Prüfsumme des JDK stimmt nicht – Download verworfen" >&2; exit 1
    fi
    mkdir "$tmp/jdk"
    tar -xzf "$tmp/jdk.tar.gz" -C "$tmp/jdk" --strip-components=1 --no-same-owner
    echo "$CLAUDIA_PORTABLE_JDK_SHA256" > "$tmp/jdk/.claudia-sha256"
    if ! claudia_portable_jdk_ok "$tmp/jdk" || ! "$tmp/jdk/bin/java" -version >/dev/null 2>&1; then
        echo "FEHLER: das geladene JDK ist unvollständig oder startet nicht" >&2; exit 1
    fi
    rm -rf "$dir"
    mv "$tmp/jdk" "$dir"
    echo "$dir"
)
