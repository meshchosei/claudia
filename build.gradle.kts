import java.nio.file.Files
import java.nio.file.Paths
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

/*
 * CLAUDiA v0.2 – persönliche KI-Coding- & System-Schwester für den Linux-Desktop (Compose for Desktop).
 * Bewusst schlank: LLM-Anbindung über java.net.http, MCP-Server über jdk.httpserver, JSON über org.json.
 */
plugins {
    kotlin("jvm") version "1.9.24"
    id("org.jetbrains.compose") version "1.6.11"
}

val appVersion = "0.2"

/**
 * Laufzeit, die jlink/jpackage ins Paket packen. Standard: das JDK, mit dem Gradle läuft. Für ältere Distributionen
 * (Linux Mint 20 / Ubuntu 20.04 / Debian 11, glibc 2.31) ein portables JDK angeben, das gegen eine alte glibc gebaut ist
 * (z. B. Eclipse Temurin 21, glibc 2.17): `claudia.jdk=/pfad/zum/jdk` in ~/.gradle/gradle.properties oder `-Pclaudia.jdk=…`
 * bzw. Umgebungsvariable CLAUDIA_JDK.
 */
val packagingJdk: String? = (findProperty("claudia.jdk") as String? ?: System.getenv("CLAUDIA_JDK"))?.takeIf { it.isNotBlank() }

/**
 * Depends: im .deb. jpackage leitet die Liste per `dpkg -S` vom Build-Rechner ab (auf Debian sid z. B. libasound2t64,
 * libglib2.0-0t64, libjpeg62-turbo) – die gibt es auf älteren Mint/Ubuntu nicht. Die Java-Laufzeit ist gebündelt, daher nur
 * klassische Desktop-Bibliotheken, die es ab Mint 20 / Ubuntu 20.04 / Debian 11 unter diesem Namen gibt
 * (libgl1: braucht die Grafikbibliothek Skiko).
 */
val debDepends = "libc6 (>= 2.31), libx11-6, libxext6, libxrender1, libxtst6, libxi6, libfreetype6, libfontconfig1, libgl1, xdg-utils"
/** Höchste glibc-Version, die die gebündelten Bibliotheken verlangen dürfen (Mint 20 / Ubuntu 20.04: 2.31). */
val maxGlibc = "2.31"
group = "app.claudia"
version = appVersion

val generateVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/version/kotlin")
    inputs.property("version", appVersion)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/claudia/AppVersion.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package app.claudia\n\nobject AppVersion {\n    const val NAME = \"$appVersion\"\n}\n")
    }
}
sourceSets { main { kotlin.srcDir(generateVersion) } }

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

tasks.test { useJUnit() }

compose.desktop {
    application {
        mainClass = "app.claudia.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Dsun.java2d.uiScale.enabled=true")
        nativeDistributions {
            packagingJdk?.let { javaHome = it }
            targetFormats(TargetFormat.Deb)
            packageName = "claudia"
            packageVersion = appVersion
            description = "CLAUDiA – persönliche KI-Coding- & System-Schwester mit bidirektionalem MCP"
            vendor = "CLAUDiA"
            // jlink: java.net.http (LLM), jdk.httpserver (MCP-Server), jdk.crypto.ec (HTTPS zu OpenRouter)
            modules("java.net.http", "jdk.httpserver", "jdk.crypto.ec", "jdk.unsupported", "java.naming", "java.sql", "java.management", "java.instrument")
            linux {
                packageName = "claudia"
                debPackageVersion = appVersion
                debMaintainer = "claudia@localhost"
                appCategory = "devel"
                // Menüeintrag und PATH-Befehl legt finishDeb selbst an (/usr/share/applications, /usr/bin) – kein zweiter
                // jpackage-Eintrag über xdg-desktop-menu
                shortcut = false
                iconFile.set(project.file("packaging/claudia.png"))
            }
        }
    }
}

/** jpackage erzeugt claudia_0.2-1_amd64.deb → claudia_0.2_amd64.deb */
val renameDeb by tasks.registering {
    val debDir = layout.buildDirectory.dir("compose/binaries/main/deb")
    doLast {
        val dir = debDir.get().asFile
        val src = dir.listFiles { f -> f.name.endsWith(".deb") && f.name != "claudia_${appVersion}_amd64.deb" }?.maxByOrNull { it.lastModified() } ?: return@doLast
        val dst = File(dir, "claudia_${appVersion}_amd64.deb")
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
    val debDir = layout.buildDirectory.dir("compose/binaries/main/deb")
    val stage = layout.buildDirectory.dir("deb-staging")
    doLast {
        fun sh(vararg cmd: String) {
            val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "${cmd.joinToString(" ")} fehlgeschlagen:\n$out" }
        }
        val deb = File(debDir.get().asFile, "claudia_${appVersion}_amd64.deb")
        check(deb.isFile) { "Kein Paket: $deb" }
        val root = stage.get().asFile.apply { deleteRecursively(); mkdirs() }
        sh("dpkg-deb", "-R", deb.path, root.path)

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
        // Befehl `claudia` im PATH: /usr/local/bin (gewünscht) und /usr/bin (falls /usr/local/bin nicht im PATH ist).
        // Wiederholbar: auch ein schon vervollständigtes Paket (packageDeb aktuell) erneut bearbeiten.
        listOf("usr/bin/claudia", "usr/local/bin/claudia").forEach { p ->
            File(root, p).parentFile.mkdirs()
            Files.deleteIfExists(File(root, p).toPath())
            Files.createSymbolicLink(File(root, p).toPath(), Paths.get("/opt/claudia/bin/claudia"))
        }

        val refresh = """
            if command -v update-desktop-database >/dev/null 2>&1; then update-desktop-database -q /usr/share/applications || true; fi
            if command -v gtk-update-icon-cache >/dev/null 2>&1; then gtk-update-icon-cache -q -t -f /usr/share/icons/hicolor || true; fi
        """.trimIndent()
        val scripts = mapOf(
            "postinst" to "#!/bin/sh\nset -e\ncase \"$1\" in\n  configure)\n$refresh\n  ;;\nesac\nexit 0\n",
            "postrm" to "#!/bin/sh\nset -e\ncase \"$1\" in\n  remove|purge)\n$refresh\n  ;;\nesac\nexit 0\n",
        )
        scripts.forEach { (n, t) -> File(root, "DEBIAN/$n").apply { writeText(t); setExecutable(true, false) } }
        // jpackage-Skripte ohne Inhalt (shortcut = false) entfernen
        listOf("prerm", "preinst").forEach { File(root, "DEBIAN/$it").delete() }

        // Installed-Size (KiB) neu berechnen, Depends: auf breit verfügbare Bibliotheken beschränken (keine System-Java-Pakete)
        val kib = root.walkTopDown().filter { it.isFile && !it.path.contains("/DEBIAN/") }.sumOf { it.length() } / 1024
        val control = File(root, "DEBIAN/control")
        control.writeText(control.readText().replace(Regex("""(?m)^Installed-Size: \d+"""), "Installed-Size: $kib")
            .replace(Regex("""(?m)^(Depends|Recommends|Pre-Depends): .*\n"""), "").trimEnd() + "\nDepends: $debDepends\n")

        // glibc-Bedarf der gebündelten Bibliotheken prüfen: höher als [maxGlibc] → startet auf älteren Distributionen nicht
        val need = root.walkTopDown().filter { it.isFile && (it.name.endsWith(".so") || it.parentFile.name == "bin") }.flatMap { f ->
            runCatching { ProcessBuilder("objdump", "-T", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText() }
                .getOrDefault("").let { Regex("""GLIBC_(\d+)\.(\d+)""").findAll(it).map { m -> m.groupValues[1].toInt() to m.groupValues[2].toInt() to f } }
        }.maxByOrNull { (v, _) -> v.first * 1000 + v.second }
        val (mj, mn) = maxGlibc.split('.').map(String::toInt)
        if (need != null && need.first.first * 1000 + need.first.second > mj * 1000 + mn)
            logger.warn("WARNUNG: ${need.second.relativeTo(root)} verlangt glibc ${need.first.first}.${need.first.second} – auf Linux Mint 20/21 " +
                "(glibc 2.31/2.35) startet CLAUDiA damit nicht. Portables JDK über claudia.jdk angeben (siehe build.gradle.kts).")
        else println("glibc-Bedarf: höchstens ${need?.first?.let { "${it.first}.${it.second}" } ?: "–"} (Ziel ≤ $maxGlibc)")

        // Systempaket: nichts gruppen-/weltschreibbar (Staging entsteht mit der umask des Nutzers)
        sh("chmod", "-R", "go-w", root.path)
        deb.delete()
        sh("dpkg-deb", "--root-owner-group", "-Zxz", "--build", root.path, deb.path)
        println("Debian-Paket (vervollständigt): ${deb.absolutePath}")
    }
}
afterEvaluate { tasks.findByName("packageDeb")?.finalizedBy(renameDeb, finishDeb) }
