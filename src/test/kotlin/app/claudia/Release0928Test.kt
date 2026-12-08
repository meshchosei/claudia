package app.claudia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/** v0.9.28: Pakete mit portablem JDK (claudia.jdk) aus dem Build-Cache. */
class Release0928Test {
    @get:Rule val tmp = TemporaryFolder()
    private val helper = File("gradle/portable-jdk.sh").absolutePath

    private fun sh(env: Map<String, String>, command: String): Pair<Int, String> {
        val p = ProcessBuilder("sh", "-c", ". \"\$1\"; $command", "sh", helper).directory(tmp.root)
        p.environment().remove("CLAUDIA_JDK")
        p.environment().putAll(env)
        p.redirectError(ProcessBuilder.Redirect.DISCARD)
        val run = p.start()
        val out = run.inputStream.bufferedReader().readText().trim()
        return run.waitFor() to out
    }

    /** Kleines Ersatz-Archiv mit dem Aufbau eines JDK. */
    private fun fakeJdk(): File {
        val root = tmp.newFolder("src")
        val bin = File(root, "jdk-x/bin").apply { mkdirs() }
        File(root, "jdk-x/jmods").mkdirs()
        listOf("java", "jlink", "jpackage").forEach { File(bin, it).apply { writeText("#!/bin/sh\nexit 0\n"); setExecutable(true) } }
        val tar = File(tmp.root, "jdk.tar.gz")
        assertEquals(0, ProcessBuilder("tar", "-czf", tar.path, "-C", root.path, "jdk-x").start().waitFor())
        return tar
    }

    private fun sha256(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    private fun env(tar: File, sum: String) = mapOf("CLAUDIA_BUILD_CACHE" to File(tmp.root, "cache").path,
        "CLAUDIA_PORTABLE_JDK_URL" to "file://${tar.absolutePath}", "CLAUDIA_PORTABLE_JDK_SHA256" to sum,
        "GRADLE_USER_HOME" to File(tmp.root, "gradle-home").path)

    @Test fun downloadsOnceThenUsesTheCache() {
        val tar = fakeJdk()
        val env = env(tar, sha256(tar))
        val (code, dir) = sh(env, "claudia_portable_jdk")
        assertEquals(0, code)
        assertTrue(dir, dir.startsWith(File(tmp.root, "cache/jdk-21").path))
        assertTrue(File(dir, "bin/jlink").canExecute())
        assertTrue(tar.delete())                       // zweiter Lauf ohne Quelle: nur der Cache
        assertEquals(0 to dir, sh(env, "claudia_portable_jdk"))
        assertEquals(listOf(File(dir).name), File(tmp.root, "cache").list()!!.toList())
    }

    @Test fun wrongChecksumIsRejected() {
        val (code, out) = sh(env(fakeJdk(), "0".repeat(64)), "claudia_portable_jdk")
        assertTrue(code != 0)
        assertEquals("", out)
        assertEquals(emptyList<String>(), File(tmp.root, "cache").list()!!.toList())
    }

    @Test fun ownClaudiaJdkTakesPrecedence() {
        val env = env(File("unused"), "0".repeat(64))
        assertTrue(sh(env, "claudia_jdk_configured").first != 0)
        assertEquals(0 to "/opt/env-jdk", sh(env + ("CLAUDIA_JDK" to "/opt/env-jdk"), "claudia_jdk_configured"))
        File(tmp.root, "gradle-home").mkdirs()
        File(tmp.root, "gradle-home/gradle.properties").writeText("claudia.jdk = /opt/prop-jdk\n")
        assertEquals(0 to "/opt/prop-jdk", sh(env, "claudia_jdk_configured"))
    }

    @Test fun releaseScriptPassesTheJdkAndChecksGlibcStrictly() {
        val script = File("build-release.sh").readText()
        assertTrue(script.contains(". gradle/portable-jdk.sh"))
        assertTrue(script.contains("JDK_ARGS=(\"-Pclaudia.jdk=\$PACKAGING_JDK\")"))
        assertTrue(script.contains("\"\${JDK_ARGS[@]}\" -Pclaudia.glibcStrict=true packageDeb headlessDeb headlessDist"))
        val pinned = File(helper).readText()
        assertTrue(pinned.contains("https://github.com/adoptium/temurin21-binaries/releases/download/"))
        assertTrue(Regex("CLAUDIA_PORTABLE_JDK_SHA256:-[0-9a-f]{64}\\}").containsMatchIn(pinned))
        val gradle = File("build.gradle.kts").readText()
        assertEquals("Desktop- und Headless-.deb", 2, Regex("(?m)^ +checkGlibc\\(root\\)").findAll(gradle).count())
    }

    @Test fun versionIs0928() {
        assertEquals("0.9.29", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.29\""))
        assertEquals("# CLAUDiA v0.9.29", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.29"))
        val page = File("docs/index.html").readText()
        assertTrue(page.contains("\"softwareVersion\": \"0.9.29\""))
        assertTrue(page.contains("claudia_0.9.29_amd64.deb"))
    }
}
