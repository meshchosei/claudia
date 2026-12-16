import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.PosixFilePermissions
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

/*
 * CLAUDiA – persönliche KI-Coding- & System-Schwester für den Linux-Desktop (Compose for Desktop).
 * Bewusst schlank: LLM-Anbindung über java.net.http, MCP-Server über jdk.httpserver, JSON über org.json.
 */
plugins {
    kotlin("jvm") version "1.9.24"
    id("org.jetbrains.compose") version "1.6.11"
}

val appVersion = "1.5.1"

/**
 * Laufzeit, die jlink/jpackage ins Paket packen. Standard: das JDK, mit dem Gradle läuft. Für ältere Distributionen
 * (Linux Mint 20 / Ubuntu 20.04 / Debian 11, glibc 2.31) ein portables JDK angeben, das gegen eine alte glibc gebaut ist
 * (z. B. Eclipse Temurin 21, glibc 2.17): `claudia.jdk=/pfad/zum/jdk` in ~/.gradle/gradle.properties oder `-Pclaudia.jdk=…`
 * bzw. Umgebungsvariable CLAUDIA_JDK. build-release.sh und build-secure-clone.sh setzen ohne eigene Angabe selbst ein
 * portables JDK ein (gradle/portable-jdk.sh).
 */
val packagingJdk: String? = (findProperty("claudia.jdk") as String? ?: System.getenv("CLAUDIA_JDK"))?.takeIf { it.isNotBlank() }

/**
 * Depends: im .deb. jpackage leitet die Liste per `dpkg -S` vom Build-Rechner ab (auf Debian sid z. B. libasound2t64,
 * libglib2.0-0t64, libjpeg62-turbo) – die gibt es auf älteren Mint/Ubuntu nicht. Die Java-Laufzeit ist gebündelt, daher nur
 * klassische Desktop-Bibliotheken, die es ab Mint 20 / Ubuntu 20.04 / Debian 11 unter diesem Namen gibt
 * (libgl1: braucht die Grafikbibliothek Skiko).
 */
val debDepends = "libc6 (>= 2.31), libx11-6, libxext6, libxrender1, libxtst6, libxi6, libfreetype6, libfontconfig1, libgl1, xdg-utils"
/** Abgesicherter Headless-Klon: ohne Oberfläche, nur die C-Bibliothek (AWT läuft headless). */
val cloneDepends = "libc6 (>= 2.31)"
/** Höchste glibc-Version, die die gebündelten Bibliotheken verlangen dürfen (Mint 20 / Ubuntu 20.04: 2.31). */
val maxGlibc = "2.31"
/** `-Pclaudia.glibcStrict=true` (build-release.sh, build-secure-clone.sh): zu hoher glibc-Bedarf ist ein Fehler statt einer Warnung. */
val glibcStrict: Boolean = (findProperty("claudia.glibcStrict") as String?) == "true"

/** glibc-Bedarf der gebündelten Programme und Bibliotheken unter [root] gegen [maxGlibc] prüfen. */
fun checkGlibc(root: File) {
    // Symlinks auslassen: usr/bin/claudia zeigt absolut nach /opt und träfe die auf dem Build-Rechner installierte Version
    val need = root.walkTopDown().filter { it.isFile && !Files.isSymbolicLink(it.toPath()) && (it.name.endsWith(".so") || it.parentFile.name == "bin" || it.name == "jspawnhelper") }.flatMap { f ->
        runCatching { ProcessBuilder("objdump", "-T", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText() }
            .getOrDefault("").let { Regex("""GLIBC_(\d+)\.(\d+)""").findAll(it).map { m -> m.groupValues[1].toInt() to m.groupValues[2].toInt() to f } }
    }.maxByOrNull { (v, _) -> v.first * 1000 + v.second }
    val (mj, mn) = maxGlibc.split('.').map(String::toInt)
    val problem = when {
        need == null -> "glibc-Bedarf nicht prüfbar (objdump aus binutils fehlt?)"
        need.first.first * 1000 + need.first.second > mj * 1000 + mn ->
            "${need.second.relativeTo(root)} verlangt glibc ${need.first.first}.${need.first.second} – auf Linux Mint 20/21 " +
                "(glibc 2.31/2.35) startet CLAUDiA damit nicht. Portables JDK über claudia.jdk angeben (siehe build.gradle.kts)."
        else -> null
    }
    if (problem == null) println("glibc-Bedarf von ${root.name}: höchstens ${need?.first?.first}.${need?.first?.second} (Ziel ≤ $maxGlibc)")
    else if (glibcStrict) throw GradleException(problem)
    else logger.warn("WARNUNG: $problem")
}

group = "app.claudia"
version = appVersion

val generateVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version/kotlin")
    inputs.property("version", appVersion)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/claudia/AppVersion.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package app.claudia\n\nobject AppVersion {\n    const val NAME = \"$appVersion\"\n}\n\n/** Projektversion (aus build.gradle.kts). */\nconst val CLAUDIA_VERSION = \"$appVersion\"\n")
    }
}
/**
 * Abgesicherter Headless-Klon (Mietserver / SSH-Tunnel): `-PcloneSecret=<hex>` (256 Bit = 64 Hex-Zeichen, alternativ über
 * Umgebungsvariable ORG_GRADLE_PROJECT_cloneSecret, damit der Schlüssel nicht in der Prozessliste steht),
 * `-PcloneExpiresAt=<epochMillis>` (0 = unbegrenzt), `-PcloneStealth=true` (Terminal zeigt nur die Version) und
 * `-PcloneName=<name>` (Paketname claudia-clone-<name>). Ohne diese Properties ist EmbeddedSecurity inaktiv (normale App).
 * Das Skript build-secure-clone.sh baut Klone in einer Arbeitskopie – der Schlüssel landet nie im build/ dieses Ordners.
 */
val cloneSecret: String = (findProperty("cloneSecret") as String?)?.trim().orEmpty()
val cloneExpiresAt: Long = (findProperty("cloneExpiresAt") as String?)?.trim()?.ifEmpty { null }?.let {
    it.toLongOrNull()?.takeIf { v -> v >= 0 } ?: throw GradleException("cloneExpiresAt: Epoch-Millisekunden ≥ 0 erwartet (0 = unbegrenzt)")
} ?: 0L
val cloneStealth: Boolean = (findProperty("cloneStealth") as String?)?.trim()?.lowercase() == "true"
val cloneName: String? = (findProperty("cloneName") as String?)?.trim()?.ifEmpty { null }?.also {
    if (!Regex("^[a-z0-9][a-z0-9-]{1,38}[a-z0-9]$").matches(it)) throw GradleException("cloneName: 3–40 Zeichen a–z, 0–9, - (z. B. hetzner-1)")
}
if (cloneSecret.isNotEmpty() && !Regex("^[A-Za-z0-9_-]{32,128}$").matches(cloneSecret))
    throw GradleException("cloneSecret: 32–128 Zeichen [A-Za-z0-9_-] (empfohlen: 64 Hex-Zeichen = 256 Bit)")
/** `-PcloneConfig=<Datei>`: config.properties (Kanäle, Selbstbereinigung), die ins Klon-Paket kommt. */
val cloneConfig: File? = (findProperty("cloneConfig") as String?)?.trim()?.ifEmpty { null }?.let { file(it) }?.also {
    if (!it.isFile) throw GradleException("cloneConfig: Datei nicht gefunden")
}
/** Paket-/Startername: claudia bzw. claudia-clone-<name>. */
val pkgName = cloneName?.let { "claudia-clone-$it" } ?: "claudia"

val generateEmbeddedSecurity by tasks.registering {
    val out = layout.buildDirectory.dir("generated/security/kotlin")
    // Schlüssel nur als Hash in den Task-Eingaben (Gradle-Cache), die Datei selbst enthält ihn natürlich
    inputs.property("secretHash", if (cloneSecret.isEmpty()) "" else MessageDigest.getInstance("SHA-256")
        .digest(cloneSecret.toByteArray()).joinToString("") { "%02x".format(it) })
    inputs.property("expiresAt", cloneExpiresAt)
    inputs.property("stealth", cloneStealth)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/claudia/EmbeddedSecurity.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("""
            |package app.claudia
            |
            |/** Generiert von build.gradle.kts (generateEmbeddedSecurity) – nicht von Hand ändern. */
            |object EmbeddedSecurity {
            |    /** Eincompilierter MCP-Schlüssel; leer = normale CLAUDiA (eigenes Zufalls-Token). */
            |    const val SECRET: String = "$cloneSecret"
            |    /** Ablauf in Epoch-Millisekunden; 0 = unbegrenzt. */
            |    const val EXPIRES_AT: Long = ${cloneExpiresAt}L
            |    /** Stiller Modus: Terminal zeigt nur die Versionsnummer. */
            |    const val STEALTH: Boolean = $cloneStealth
            |    val lock: app.claudia.core.SecureLock get() = app.claudia.core.SecureLock(SECRET.ifEmpty { null }, EXPIRES_AT, STEALTH)
            |}
            |""".trimMargin())
    }
}
sourceSets { main { kotlin.srcDir(generateVersion); kotlin.srcDir(generateEmbeddedSecurity) } }
// Handbuch in die App einbetten (Hilfe-Overlay → „Handbuch“); providers.json = Standard-Anbieter (reine Daten, offline nutzbar)
tasks.processResources { from(layout.projectDirectory.file("HANDBUCH.md"), layout.projectDirectory.file("providers.json"), layout.projectDirectory.file("LICENSE"), layout.projectDirectory.file("THIRD-PARTY-LICENSES.md"),
    layout.projectDirectory.file("DATENSCHUTZ.md"), layout.projectDirectory.file("PRIVACY.md")) }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach { kotlinOptions.jvmTarget = "17" }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    implementation("org.json:json:20240303")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.desktop.uiTestJUnit4)
}

// Tests löschen Klone mit echten Port-Nummern: nie die SSH-Tunnel des angemeldeten Nutzers beenden
tasks.test { useJUnit(); systemProperty("claudia.tunnels.childrenOnly", "true") }

compose.desktop {
    application {
        mainClass = "app.claudia.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Dsun.java2d.uiScale.enabled=true")
        if (cloneName != null) jvmArgs += listOf("-Djava.awt.headless=true", "-Dclaudia.cloneName=$cloneName")   // Klon: ohne Display; Name = Standard-Rufname
        nativeDistributions {
            packagingJdk?.let { javaHome = it }
            targetFormats(TargetFormat.Deb)
            packageName = pkgName
            packageVersion = appVersion
            description = "CLAUDiA – persönliche KI-Coding- & System-Schwester mit bidirektionalem MCP"
            vendor = "AHGH"
            // jlink: java.net.http (LLM), jdk.httpserver (MCP-Server), jdk.crypto.ec (HTTPS zu OpenRouter)
            modules("java.net.http", "jdk.httpserver", "jdk.crypto.ec", "jdk.unsupported", "java.naming", "java.sql", "java.management", "java.instrument")
            linux {
                packageName = pkgName
                debPackageVersion = appVersion
                debMaintainer = "noreply@localhost"
                appCategory = "devel"
                // Menüeintrag und PATH-Befehl legt finishDeb selbst an (/usr/share/applications, /usr/bin) – kein zweiter
                // jpackage-Eintrag über xdg-desktop-menu
                shortcut = false
                iconFile.set(project.file("packaging/claudia.png"))
            }
        }
    }
}

// Compose zählt javaHome nicht zu den Eingaben: ohne das bliebe nach einem JDK-Wechsel die alte Laufzeit im Paket
tasks.matching { it.name in setOf("checkRuntime", "createRuntimeImage", "createDistributable", "packageDeb") }.configureEach {
    inputs.property("packagingJdk", packagingJdk ?: System.getProperty("java.home"))
}

/** jpackage erzeugt claudia_<version>-1_amd64.deb → claudia_<version>_amd64.deb */
val renameDeb by tasks.registering {
    val debDir = layout.buildDirectory.dir("compose/binaries/main/deb")
    doLast {
        val dir = debDir.get().asFile
        val target = "${pkgName}_${appVersion}_amd64.deb"
        val src = dir.listFiles { f -> f.name.startsWith("${pkgName}_") && f.name.endsWith(".deb") && f.name != target }?.maxByOrNull { it.lastModified() } ?: return@doLast
        val dst = File(dir, target)
        dst.delete(); src.renameTo(dst)
        println("Debian-Paket: ${dst.absolutePath}")
    }
}
/**
 * Debian-Paket vervollständigen (nach jpackage): Startmenü-Eintrag unter „Entwicklung“, Icon im Theme, Befehl
 * `claudia` im PATH (Symlink /usr/bin/claudia, von dpkg verwaltet) und eigene Maintainer-Skripte mit
 * update-desktop-database. Neu gepackt mit dpkg-deb (Dateien gehören root).
 */
val finishDeb by tasks.registering {
    dependsOn(renameDeb)
    if (cloneName != null) dependsOn("cloneService")
    val debDir = layout.buildDirectory.dir("compose/binaries/main/deb")
    val stage = layout.buildDirectory.dir("deb-staging")
    doLast {
        fun sh(vararg cmd: String) {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "${cmd.joinToString(" ")} fehlgeschlagen:\n$out" }
        }
        val deb = File(debDir.get().asFile, "${pkgName}_${appVersion}_amd64.deb")
        check(deb.isFile) { "Kein Paket: $deb" }
        val root = stage.get().asFile.apply { deleteRecursively(); mkdirs() }
        sh("dpkg-deb", "-R", deb.path, root.path)

        // jpackage schreibt hier „License: Unknown“ hinein – durch die tatsächliche Angabe ersetzen
        File(root, "opt/$pkgName/share/doc/copyright").apply { parentFile.mkdirs() }
            .writeText("CLAUDiA – Copyleft 🄯 2026 AHGH\nLicense: GPL-3.0\nLizenz: GNU GPL v3.0 (Text in LICENSE, Drittanbieter in THIRD-PARTY-LICENSES.md)\n")

        // Abgesicherter Klon: Server ohne Desktop – kein Menüeintrag, kein Icon, nur der Befehl claudia-clone-<name>
        if (cloneName == null) {
        File(root, "usr/share/applications").mkdirs()
        File(root, "usr/share/applications/claudia.desktop").writeText(
            """
            [Desktop Entry]
            Type=Application
            Name=CLAUDiA
            GenericName=KI-Coding- & System-Schwester
            Comment=Persönliche KI-Coding- & System-Schwester mit bidirektionalem MCP
            Exec=/opt/claudia/bin/claudia
            Icon=claudia
            Terminal=false
            Categories=Development;
            Keywords=KI;AI;LLM;MCP;Schwester;Coding;Ollama;OpenRouter;
            StartupWMClass=app-claudia-MainKt
            """.trimIndent() + "\n")
        val icon = project.file("packaging/claudia.png")
        listOf("usr/share/icons/hicolor/256x256/apps/claudia.png", "usr/share/pixmaps/claudia.png").forEach { icon.copyTo(File(root, it), overwrite = true) }
        // Lizenzen: CLAUDiA (GPL-3.0) und Drittanbieter (Apache 2.0, OpenJDK GPLv2+CE …) – auch unter /usr/share/doc
        listOf("LICENSE", "THIRD-PARTY-LICENSES.md", "DATENSCHUTZ.md", "PRIVACY.md").forEach { n ->
            file(n).copyTo(File(root, "opt/$pkgName/$n"), overwrite = true)
            file(n).copyTo(File(root, "usr/share/doc/$pkgName/$n"), overwrite = true)
        }
        } else {
            // systemd-Unit (installiert, nicht gestartet) und install-service.sh (anderer Port: sudo /opt/<pkg>/install-service.sh --port n)
            val extra = layout.buildDirectory.dir("clone-extra").get().asFile
            File(extra, "$pkgName.service").copyTo(File(root, "lib/systemd/system/$pkgName.service"), overwrite = true)
            File(extra, "$pkgName.service").copyTo(File(root, "opt/$pkgName/$pkgName.service"), overwrite = true)
            File(extra, "install-service.sh").copyTo(File(root, "opt/$pkgName/install-service.sh"), overwrite = true).setExecutable(true, false)
            cloneConfig?.copyTo(File(root, "opt/$pkgName/config.properties"), overwrite = true)
        }
        // Befehl `claudia` im PATH: /usr/local/bin (gewünscht) und /usr/bin (falls /usr/local/bin nicht im PATH ist).
        // Wiederholbar: auch ein schon vervollständigtes Paket (packageDeb aktuell) erneut bearbeiten.
        listOf("usr/bin/$pkgName", "usr/local/bin/$pkgName").forEach { p ->
            File(root, p).parentFile.mkdirs()
            Files.deleteIfExists(File(root, p).toPath())
            Files.createSymbolicLink(File(root, p).toPath(), Paths.get("/opt/$pkgName/bin/$pkgName"))
        }

        val refresh = """
            if command -v update-desktop-database >/dev/null 2>&1; then update-desktop-database -q /usr/share/applications || true; fi
            if command -v gtk-update-icon-cache >/dev/null 2>&1; then gtk-update-icon-cache -q -t -f /usr/share/icons/hicolor || true; fi
        """.trimIndent()
        // Klon: Systemnutzer claudia-clone, Paket nur für root/claudia-clone lesbar (enthält den Schlüssel), Unit bekannt machen – nicht starten
        val cloneSetup = if (cloneName == null) "" else """
            if ! getent passwd claudia-clone >/dev/null 2>&1; then useradd --system --user-group --home-dir /var/lib/$pkgName --create-home --shell /usr/sbin/nologin claudia-clone; else usermod -d /var/lib/$pkgName claudia-clone || true; fi
            chown -R root:claudia-clone /opt/$pkgName && chmod -R u=rwX,g=rX,o= /opt/$pkgName
            if [ -d /run/systemd/system ]; then systemctl daemon-reload || true; fi
        """.trimIndent() + "\n"
        val scripts = mapOf(
            "postinst" to "#!/bin/sh\nset -e\ncase \"$1\" in\n  configure)\n$cloneSetup$refresh\n  ;;\nesac\nexit 0\n",
            "postrm" to "#!/bin/sh\nset -e\ncase \"$1\" in\n  remove|purge)\n$refresh\n  ;;\nesac\nexit 0\n",
        )
        scripts.forEach { (n, t) -> File(root, "DEBIAN/$n").apply { writeText(t); setExecutable(true, false) } }
        // jpackage-Skripte ohne Inhalt (shortcut = false) entfernen
        listOf("prerm", "preinst").forEach { File(root, "DEBIAN/$it").delete() }

        // Installed-Size (KiB) neu berechnen, Depends: auf breit verfügbare Bibliotheken beschränken (keine System-Java-Pakete)
        val kib = root.walkTopDown().filter { it.isFile && !it.path.contains("/DEBIAN/") }.sumOf { it.length() } / 1024
        val control = File(root, "DEBIAN/control")
        control.writeText(control.readText().replace(Regex("""(?m)^Installed-Size: \d+"""), "Installed-Size: $kib")
            .replace(Regex("""(?m)^(Depends|Recommends|Pre-Depends|License): .*\n"""), "").trimEnd() + "\nLicense: GPL-3.0\nDepends: ${if (cloneName == null) debDepends else cloneDepends}\n")

        checkGlibc(root)

        // Systempaket: nichts gruppen-/weltschreibbar (Staging entsteht mit der umask des Nutzers)
        sh("chmod", "-R", "go-w", root.path)
        deb.delete()
        sh("dpkg-deb", "--root-owner-group", "-Zxz", "--build", root.path, deb.path)
        println("Debian-Paket (vervollständigt): ${deb.absolutePath}")
    }
}
afterEvaluate { tasks.findByName("packageDeb")?.finalizedBy(renameDeb, finishDeb) }

/**
 * `cloneDist`: abgesicherter Headless-Klon als build/clone/claudia-clone-<name>.tar.gz – Programm-Jars (ohne Skia-Grafik),
 * Startskript bin/claudia-clone-<name> und bei amd64 eine gebündelte Java-Laufzeit mit bin/java (cloneRuntime) (passt sie nicht zur glibc des Servers,
 * nimmt das Skript das System-Java ≥ 17). arm64: nur System-Java (`apt install openjdk-17-jre-headless`).
 * Aufruf über build-secure-clone.sh (Arbeitskopie, Schlüssel aus der Umgebung).
 */
val cloneArch: String = ((findProperty("cloneArch") as String?)?.trim()?.ifEmpty { null } ?: "amd64").also {
    if (it !in listOf("amd64", "arm64")) throw GradleException("cloneArch: amd64 oder arm64")
}
/** MCP-Port des Klons auf dem Server (systemd-Unit, Startvorschlag); `-PclonePort`. */
val clonePort: Int = ((findProperty("clonePort") as String?)?.trim()?.ifEmpty { null } ?: "47920").toIntOrNull()?.takeIf { it in 1..65535 }
    ?: throw GradleException("clonePort: 1–65535")
/**
 * systemd-Unit `<pkg>.service`, `install-service.sh`, `uninstall-service.sh`, `start.sh` und `stop.sh` aus den Vorlagen packaging/clone/<datei>.in
 * (@PKG@, @NAME@, @PORT@; nur install-service.sh zusätzlich @TOKEN@ – es gibt am Ende Port, Token und Tunnel-Befehl aus.
 * Der Schlüssel steckt ohnehin im Paket; gebaut wird nur in der temporären Arbeitskopie von build-secure-clone.sh).
 */
val cloneService by tasks.registering {
    val out = layout.buildDirectory.dir("clone-extra")
    val templates = project.file("packaging/clone")
    inputs.property("pkg", pkgName); inputs.property("port", clonePort); inputs.dir(templates)
    inputs.property("tokenHash", MessageDigest.getInstance("SHA-256").digest(cloneSecret.toByteArray()).joinToString("") { "%02x".format(it) })
    outputs.dir(out)
    doLast {
        val dir = out.get().asFile.apply { deleteRecursively(); mkdirs() }
        fun render(t: String) = File(templates, t).readText().replace("@PKG@", pkgName).replace("@NAME@", cloneName ?: "claudia").replace("@PORT@", clonePort.toString())
        File(dir, "$pkgName.service").writeText(render("clone.service.in"))
        File(dir, "install-service.sh").apply { writeText(render("install-service.sh.in").replace("@TOKEN@", cloneSecret)); setExecutable(true, false) }
        // start.sh (Hintergrund mit --daemon) und stop.sh für den Start ohne systemd
        listOf("uninstall-service.sh", "start.sh", "stop.sh").forEach { n -> File(dir, n).apply { writeText(render("$n.in")); setExecutable(true, false) } }
    }
}
val cloneLauncher by tasks.registering {
    val out = layout.buildDirectory.dir("clone-bin")
    inputs.property("pkg", pkgName)
    outputs.dir(out)
    doLast {
        val f = out.get().file(pkgName).asFile
        f.parentFile.mkdirs()
        f.writeText("""
            |#!/bin/sh
            |# Abgesicherter CLAUDiA-Headless-Klon ($pkgName) – MCP nur mit eincompiliertem Schlüssel, standardmäßig nur 127.0.0.1
            |D=${'$'}(cd "${'$'}(dirname "${'$'}(readlink -f "${'$'}0")")/.." && pwd)
            |J="${'$'}D/runtime/bin/java"
            |if [ ! -x "${'$'}J" ] || ! "${'$'}J" -version >/dev/null 2>&1; then
            |  J=java
            |  command -v java >/dev/null 2>&1 || { echo "Java 17+ fehlt (z. B. apt install openjdk-17-jre-headless)" >&2; exit 1; }
            |fi
            |exec "${'$'}J" -Djava.awt.headless=true -Dclaudia.cloneName=${cloneName.orEmpty()} -Dfile.encoding=UTF-8 -cp "${'$'}D/lib/*" app.claudia.MainKt --headless "${'$'}@"
            |""".trimMargin())
        f.setExecutable(true, false)
    }
}
/**
 * Java-Laufzeit für den Klon (amd64): dieselben Module wie die App, aber mit `bin/java` (die Compose-Laufzeit hat keinen
 * java-Befehl, ihr Starter lädt die JVM direkt). Gebaut mit jlink des Paket-JDKs (claudia.jdk) bzw. des Gradle-JDKs.
 */
val cloneRuntime by tasks.registering {
    dependsOn("createRuntimeImage")
    val src = layout.buildDirectory.dir("compose/tmp/main/runtime")
    val out = layout.buildDirectory.dir("clone-runtime")
    inputs.dir(src)
    inputs.property("jdk", packagingJdk ?: System.getProperty("java.home"))
    outputs.dir(out)
    doLast {
        val modules = File(src.get().asFile, "release").readLines().firstOrNull { it.startsWith("MODULES=") }
            ?.substringAfter('=')?.trim('"')?.split(' ')?.filter { it.isNotBlank() } ?: throw GradleException("Module der Laufzeit unbekannt")
        val jdk = packagingJdk ?: System.getProperty("java.home")
        val dir = out.get().asFile.apply { deleteRecursively() }
        val p = ProcessBuilder("$jdk/bin/jlink", "--add-modules", modules.joinToString(","), "--output", dir.path,
            "--strip-debug", "--no-header-files", "--no-man-pages").redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        if (p.waitFor() != 0) throw GradleException("jlink fehlgeschlagen:\n$log")
    }
}
val cloneDist by tasks.registering(Tar::class) {
    group = "distribution"
    description = "Abgesicherter Headless-Klon als .tar.gz (braucht -PcloneName und cloneSecret)"
    doFirst { if (cloneName == null || cloneSecret.isEmpty()) throw GradleException("cloneDist braucht -PcloneName=<name> und cloneSecret") }
    inputs.property("glibcStrict", glibcStrict)
    // gebündelte Laufzeit des Klon-Archivs prüfen (arm64 hat keine)
    if (cloneArch == "amd64") doFirst { checkGlibc(layout.buildDirectory.dir("clone-runtime").get().asFile) }
    archiveFileName.set("$pkgName.tar.gz")
    destinationDirectory.set(layout.buildDirectory.dir("clone"))
    compression = Compression.GZIP
    into(pkgName) {
        into("lib") {
            from(tasks.named("jar"))
            from(configurations.runtimeClasspath.map { cp -> cp.filter { !it.name.startsWith("skiko-awt-runtime") } })
        }
        into("bin") { from(cloneLauncher); fileMode = "755".toInt(8) }
        from(cloneService) { include("*.service") }
        from(cloneService) { include("install-service.sh", "uninstall-service.sh", "start.sh", "stop.sh"); fileMode = "755".toInt(8) }
        from(layout.projectDirectory) { include("LICENSE", "THIRD-PARTY-LICENSES.md", "DATENSCHUTZ.md", "PRIVACY.md") }
        cloneConfig?.let { from(it) { rename { "config.properties" }; fileMode = "600".toInt(8) } }
        if (cloneArch == "amd64") into("runtime") { from(cloneRuntime) }
    }
}

/** `claudia-starter-config.zip` im Projektstamm (kuratierte Erststart-Konfiguration, importierbar über „Setup importieren“). */
tasks.register<JavaExec>("starterZip") {
    group = "distribution"
    description = "Starter-Setup als claudia-starter-config.zip im Projektstamm"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("app.claudia.StarterPackKt")
    args(layout.projectDirectory.file("claudia-starter-config.zip").asFile.path)
    jvmArgs("-Djava.awt.headless=true")
}

// ------------------------------------------------------------------ Headless-Paket für das LAN (ohne Desktop/X11)

/** Starter `bin/claudia-headless`: gebündelte Laufzeit (Rückfall System-Java ≥ 17), immer `--headless`. */
val headlessLauncher by tasks.registering {
    val out = layout.buildDirectory.dir("headless-bin")
    outputs.dir(out)
    doLast {
        val f = out.get().file("claudia-headless").asFile
        f.parentFile.mkdirs()
        f.writeText("""
            |#!/bin/sh
            |# CLAUDiA Headless (LAN-Klon ohne Fenster) – Optionen siehe: claudia-headless --help
            |D=${'$'}(cd "${'$'}(dirname "${'$'}(readlink -f "${'$'}0")")/.." && pwd)
            |J="${'$'}D/runtime/bin/java"
            |if [ ! -x "${'$'}J" ] || ! "${'$'}J" -version >/dev/null 2>&1; then
            |  J=java
            |  command -v java >/dev/null 2>&1 || { echo "Java 17+ fehlt (z. B. apt install openjdk-17-jre-headless)" >&2; exit 1; }
            |fi
            |case " ${'$'}* " in *" --help "*|*" -h "*|*" --version "*) exec "${'$'}J" -Djava.awt.headless=true -Dfile.encoding=UTF-8 -cp "${'$'}D/lib/*" app.claudia.MainKt "${'$'}@" ;; esac
            |exec "${'$'}J" -Djava.awt.headless=true -Dfile.encoding=UTF-8 -cp "${'$'}D/lib/*" app.claudia.MainKt --headless "${'$'}@"
            |""".trimMargin())
        f.setExecutable(true, false)
    }
}

/** `claudia-headless_<version>_amd64.tar.gz`: bin/, lib/ (ohne Skia-Grafik), runtime/, systemd-Dienst, install-service.sh. */
val headlessDist by tasks.registering(Tar::class) {
    group = "distribution"
    description = "CLAUDiA Headless für das LAN als .tar.gz (ohne Desktop-Abhängigkeiten)"
    archiveFileName.set("claudia-headless_${appVersion}_amd64.tar.gz")
    destinationDirectory.set(layout.buildDirectory.dir("headless"))
    compression = Compression.GZIP
    into("claudia-headless") {
        into("lib") {
            from(tasks.named("jar"))
            from(configurations.runtimeClasspath.map { cp -> cp.filter { !it.name.startsWith("skiko-awt-runtime") } })
        }
        into("bin") { from(headlessLauncher); fileMode = "755".toInt(8) }
        into("runtime") { from(cloneRuntime) }
        from("packaging/headless") { include("claudia-headless.service", "claudia-headless.default") }
        from("packaging/headless") { include("install-service.sh"); fileMode = "755".toInt(8) }
        from(layout.projectDirectory) { include("LICENSE", "THIRD-PARTY-LICENSES.md", "DATENSCHUTZ.md", "PRIVACY.md") }
    }
}

/**
 * `claudia-headless_<version>_amd64.deb`: /opt/claudia-headless, Dienst unter /lib/systemd/system (installiert, nicht
 * gestartet), Optionen in /etc/default/claudia-headless, Befehl `claudia-headless`. Depends nur libc6.
 */
val headlessDeb by tasks.registering {
    group = "distribution"
    description = "CLAUDiA Headless für das LAN als .deb (ohne Desktop-Abhängigkeiten)"
    dependsOn("jar", cloneRuntime, headlessLauncher)
    val outFile = layout.buildDirectory.file("headless/claudia-headless_${appVersion}_amd64.deb")
    // Eingaben deklarieren – sonst gilt das Paket nach Änderungen an Jar, Dienst oder /etc/default als „aktuell“
    inputs.files(tasks.named("jar"), cloneRuntime, headlessLauncher)
    inputs.dir("packaging/headless")
    inputs.files("LICENSE", "THIRD-PARTY-LICENSES.md", "DATENSCHUTZ.md", "PRIVACY.md")
    inputs.property("glibcStrict", glibcStrict)
    outputs.file(outFile)
    doLast {
        val root = layout.buildDirectory.dir("headless-deb/root").get().asFile.apply { deleteRecursively(); mkdirs() }
        val opt = File(root, "opt/claudia-headless")
        val lib = File(opt, "lib").apply { mkdirs() }
        (tasks.named("jar").get().outputs.files.files + configurations.runtimeClasspath.get().files.filter { !it.name.startsWith("skiko-awt-runtime") })
            .filter { it.isFile }.forEach { it.copyTo(File(lib, it.name), overwrite = true) }
        layout.buildDirectory.dir("headless-bin").get().asFile.copyRecursively(File(opt, "bin"), overwrite = true)
        File(opt, "bin/claudia-headless").setExecutable(true, false)
        layout.buildDirectory.dir("clone-runtime").get().asFile.copyRecursively(File(opt, "runtime"), overwrite = true)
        File(opt, "runtime").walkTopDown().filter { it.isFile && it.parentFile.name == "bin" }.forEach { it.setExecutable(true, false) }
        File(opt, "runtime/lib/jspawnhelper").takeIf { it.isFile }?.setExecutable(true, false)
        listOf("LICENSE", "THIRD-PARTY-LICENSES.md", "DATENSCHUTZ.md", "PRIVACY.md").forEach { n ->
            file(n).copyTo(File(opt, n), overwrite = true)
            file(n).copyTo(File(root, "usr/share/doc/claudia-headless/$n").apply { parentFile.mkdirs() }, overwrite = true)
        }
        File(root, "usr/share/doc/claudia-headless/copyright")
            .writeText("CLAUDiA – Copyleft 🄯 2026 AHGH\nLicense: GPL-3.0\nLizenz: GNU GPL v3.0 (Text in LICENSE, Drittanbieter in THIRD-PARTY-LICENSES.md)\n")
        val sysd = File(root, "lib/systemd/system").apply { mkdirs() }
        file("packaging/headless/claudia-headless.service").copyTo(File(sysd, "claudia-headless.service"), overwrite = true)
        val etc = File(root, "etc/default").apply { mkdirs() }
        file("packaging/headless/claudia-headless.default").copyTo(File(etc, "claudia-headless"), overwrite = true)
        File(root, "usr/bin").mkdirs()
        Files.createSymbolicLink(File(root, "usr/bin/claudia-headless").toPath(), Paths.get("/opt/claudia-headless/bin/claudia-headless"))
        val deb = File(root, "DEBIAN").apply { mkdirs() }
        val sizeKb = root.walkTopDown().filter { it.isFile }.sumOf { it.length() } / 1024
        File(deb, "control").writeText("""
            |Package: claudia-headless
            |Version: $appVersion
            |Section: utils
            |Priority: optional
            |Architecture: amd64
            |Depends: libc6 (>= 2.31)
            |Installed-Size: $sizeKb
            |Maintainer: AHGH <noreply@localhost>
            |License: GPL-3.0
            |Description: CLAUDiA Headless – KI-Schwester ohne Fenster für Mini-Server im LAN
            | MCP-Server, LLM-Pool und delegate_task ohne Desktop-Oberfläche. Optional --no-auth
            | (nur private Netze, ohne Token). Dienst claudia-headless wird installiert, aber nicht gestartet.
            |""".trimMargin())
        File(deb, "conffiles").writeText("/etc/default/claudia-headless\n")
        File(deb, "postinst").apply {
            writeText("""
                |#!/bin/sh
                |set -e
                |if [ "${'$'}1" = configure ]; then
                |  getent passwd claudia-headless >/dev/null 2>&1 || useradd --system --user-group --home-dir /var/lib/claudia-headless --shell /usr/sbin/nologin claudia-headless
                |  command -v systemctl >/dev/null 2>&1 && systemctl daemon-reload || true
                |fi
                |exit 0
                |""".trimMargin()); setExecutable(true, false)
        }
        File(deb, "prerm").apply {
            writeText("""
                |#!/bin/sh
                |set -e
                |if [ "${'$'}1" = remove ] && command -v systemctl >/dev/null 2>&1; then systemctl stop claudia-headless 2>/dev/null || true; fi
                |exit 0
                |""".trimMargin()); setExecutable(true, false)
        }
        // saubere Rechte unabhängig von der umask: Ordner und Programme 755, Dateien 644
        val rwx = PosixFilePermissions.fromString("rwxr-xr-x")
        val rw = PosixFilePermissions.fromString("rw-r--r--")
        root.walkTopDown().filter { !Files.isSymbolicLink(it.toPath()) }.forEach { f ->
            Files.setPosixFilePermissions(f.toPath(), if (f.isDirectory || f.canExecute()) rwx else rw)
        }
        checkGlibc(root)                                       // dieselbe Laufzeit wie im .tar.gz
        val target = outFile.get().asFile.apply { parentFile.mkdirs(); delete() }
        val p = ProcessBuilder("dpkg-deb", "--root-owner-group", "-Zxz", "--build", root.path, target.path).redirectErrorStream(true).start()
        val log = p.inputStream.bufferedReader().readText()
        if (p.waitFor() != 0) throw GradleException("dpkg-deb fehlgeschlagen:\n$log")
        println("Headless-Paket: ${target.path}")
    }
}
