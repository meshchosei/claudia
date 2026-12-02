# shellcheck shell=sh
# CLAUDiA: passendes JDK 17–21 für den Build finden (Gradle 8.7 läuft nicht auf neueren JDKs wie 25).
# Wird von ./gradlew und ./build-release.sh eingebunden (POSIX sh). Reihenfolge:
#   1. gesetztes JAVA_HOME bzw. `java` im PATH, wenn Version 17–21
#   2. bekannte Installationsorte von JDK 21, dann JDK 17 (Debian/Ubuntu, Fedora, Temurin, Homebrew, macOS, SDKMAN, IntelliJ)
# Ohne Treffer bleibt alles unverändert (Gradle meldet dann selbst den Fehler) – mit Hinweis auf JDK 17–21.

# Hauptversion eines java-Befehls (17, 21, 25 …) oder leer.
claudia_jdk_version() {
    "$1" -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java\.specification\.version = //p' | sed 's/^1\.//' | head -n 1
}

# 0 = java-Befehl $1 ist ein JDK 17–21.
claudia_jdk_ok() {
    claudia_v=$(claudia_jdk_version "$1")
    [ -n "$claudia_v" ] && [ "$claudia_v" -ge 17 ] 2>/dev/null && [ "$claudia_v" -le 21 ]
}

# Setzt und exportiert JAVA_HOME auf ein JDK 17–21; 0 = passend gefunden.
claudia_select_jdk() {
    if [ -n "${JAVA_HOME:-}" ]; then
        [ -x "$JAVA_HOME/bin/java" ] && claudia_jdk_ok "$JAVA_HOME/bin/java" && return 0
    elif command -v java >/dev/null 2>&1 && claudia_jdk_ok java; then
        return 0
    fi
    for claudia_d in \
        /usr/lib/jvm/java-21-openjdk-amd64 /usr/lib/jvm/java-21-openjdk-arm64 /usr/lib/jvm/java-21-openjdk /usr/lib/jvm/java-21 \
        /usr/lib/jvm/temurin-21-jdk* /usr/lib/jvm/jdk-21* /usr/lib/jvm/*-21-* /usr/lib/jvm/*21* \
        /opt/homebrew/opt/openjdk@21 /usr/local/opt/openjdk@21 /Library/Java/JavaVirtualMachines/*21*/Contents/Home \
        "${HOME:-/nonexistent}"/.sdkman/candidates/java/21* "${HOME:-/nonexistent}"/.jdks/*21* \
        /usr/lib/jvm/java-17-openjdk-amd64 /usr/lib/jvm/java-17-openjdk-arm64 /usr/lib/jvm/java-17-openjdk /usr/lib/jvm/java-17 \
        /usr/lib/jvm/temurin-17-jdk* /usr/lib/jvm/jdk-17* /usr/lib/jvm/*-17-* /usr/lib/jvm/*17* \
        /opt/homebrew/opt/openjdk@17 /usr/local/opt/openjdk@17 /Library/Java/JavaVirtualMachines/*17*/Contents/Home \
        "${HOME:-/nonexistent}"/.sdkman/candidates/java/17* "${HOME:-/nonexistent}"/.jdks/*17*
    do
        if [ -x "$claudia_d/bin/java" ] && claudia_jdk_ok "$claudia_d/bin/java"; then
            [ -n "${JAVA_HOME:-}" ] && echo "Hinweis: JAVA_HOME=$JAVA_HOME ist kein JDK 17–21 – Build nutzt $claudia_d" >&2
            JAVA_HOME=$claudia_d; export JAVA_HOME
            return 0
        fi
    done
    echo "Hinweis: kein JDK 17–21 gefunden – CLAUDiA braucht zum Bauen JDK 17–21 (z. B. apt install openjdk-21-jdk) oder JAVA_HOME darauf setzen." >&2
    return 1
}
