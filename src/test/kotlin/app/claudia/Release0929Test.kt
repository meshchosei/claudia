package app.claudia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v0.9.29: abgesicherte Klone mit portablem JDK (build-secure-clone.sh → gradle/portable-jdk.sh). */
class Release0929Test {
    @get:Rule val tmp = TemporaryFolder()
    private val sum = "a".repeat(64)

    /** Quellordner mit den echten Skripten und einem Ersatz-gradlew, das nur seine Argumente festhält. */
    private fun sources(): File {
        val src = tmp.newFolder("src")
        File("build-secure-clone.sh").copyTo(File(src, "build-secure-clone.sh"))
        File("gradle/portable-jdk.sh").copyTo(File(src, "gradle/portable-jdk.sh"))
        File(src, "gradlew").apply {
            writeText("#!/bin/sh\nprintf '%s\\n' \"\$@\" > \"\$ARGS_FILE\"\nmkdir -p build/clone build/compose/binaries/main/deb\n" +
                ": > build/clone/claudia-clone-test.tar.gz\n: > build/compose/binaries/main/deb/claudia-clone-test_1_amd64.deb\n")
            setExecutable(true)
        }
        return src
    }

    /** Gefüllter Cache, wie ihn ein früherer Download hinterlässt. */
    private fun cachedJdk(): File {
        val version = Regex("CLAUDIA_PORTABLE_JDK_VERSION=\"(.+)\"").find(File("gradle/portable-jdk.sh").readText())!!.groupValues[1]
        val jdk = File(tmp.root, "cache/jdk-$version")
        File(jdk, "jmods").mkdirs()
        File(jdk, "bin").mkdirs()
        listOf("java", "jlink", "jpackage").forEach { File(jdk, "bin/$it").apply { writeText("#!/bin/sh\n"); setExecutable(true) } }
        File(jdk, ".claudia-sha256").writeText("$sum\n")
        return jdk
    }

    /** Exit-Code und Gradle-Argumente (null = Gradle nicht aufgerufen). */
    private fun build(src: File, vararg args: String, env: Map<String, String> = emptyMap()): Pair<Int, List<String>?> {
        val argsFile = File(tmp.root, "gradle-args").apply { delete() }
        val p = ProcessBuilder(listOf("bash", File(src, "build-secure-clone.sh").path, "--name", "test", "--out", File(tmp.root, "out").path) + args)
            .directory(tmp.root).redirectErrorStream(true)
        p.environment().remove("CLAUDIA_JDK")
        p.environment().putAll(mapOf("ARGS_FILE" to argsFile.path, "CLONE_SECRET" to "k".repeat(64), "TMPDIR" to tmp.root.path,
            "GRADLE_USER_HOME" to File(tmp.root, "gradle-home").path, "CLAUDIA_BUILD_CACHE" to File(tmp.root, "cache").path,
            "CLAUDIA_PORTABLE_JDK_URL" to "file://${tmp.root}/fehlt.tar.gz", "CLAUDIA_PORTABLE_JDK_SHA256" to sum))
        p.environment().putAll(env)
        val run = p.start()
        run.inputStream.bufferedReader().readText()
        return run.waitFor() to argsFile.takeIf { it.isFile }?.readLines()
    }

    private fun jdkArgs(args: List<String>) = args.filter { it.startsWith("-Pclaudia.jdk=") }

    @Test fun passesTheCachedPortableJdk() {
        val jdk = cachedJdk()
        val (code, args) = build(sources(), "--deb")
        assertEquals(0, code)
        assertEquals(listOf("-Pclaudia.jdk=${jdk.path}"), jdkArgs(args!!))
        assertTrue(args.containsAll(listOf("-Pclaudia.glibcStrict=true", "cloneDist", "packageDeb")))
        assertTrue(File(tmp.root, "out/claudia-clone-test.tar.gz").isFile)
    }

    @Test fun ownClaudiaJdkTakesPrecedence() {
        cachedJdk()
        val src = sources()
        fun check(env: Map<String, String> = emptyMap()) {
            val (code, args) = build(src, env = env)
            assertEquals(0, code)
            assertEquals(emptyList<String>(), jdkArgs(args!!))      // Gradle nimmt die eigene Angabe
            assertTrue(args.contains("-Pclaudia.glibcStrict=true"))
        }
        check(mapOf("CLAUDIA_JDK" to "/opt/env-jdk"))
        File(tmp.root, "gradle-home").mkdirs()
        val user = File(tmp.root, "gradle-home/gradle.properties").apply { writeText("claudia.jdk=/opt/user-jdk\n") }
        check()
        assertTrue(user.delete())
        File(src, "gradle.properties").writeText("claudia.jdk=/opt/project-jdk\n")   // Aufruf von außerhalb der Quellen
        check()
    }

    @Test fun failedDownloadStopsTheBuild() {
        val (code, args) = build(sources())
        assertTrue(code != 0)
        assertEquals(null, args)
    }

    @Test fun arm64AndDryRunNeedNoJdk() {
        val src = sources()
        val (code, args) = build(src, "--arch", "arm64")
        assertEquals(0, code)
        assertFalse(args!!.any { it.startsWith("-Pclaudia.") })
        assertEquals(0 to null, build(src, "--dry-run"))
        assertFalse(File(tmp.root, "cache").exists())
    }

    @Test fun cloneArchiveIsCheckedAgainstGlibc231() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("val maxGlibc = \"2.31\""))
        assertTrue(gradle.contains("if (cloneArch == \"amd64\") doFirst { checkGlibc(layout.buildDirectory.dir(\"clone-runtime\")"))
    }

    @Test fun versionIs0929() {
        assertEquals("0.9.32", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.32\""))
        assertEquals("# CLAUDiA v0.9.32", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.32"))
        val page = File("docs/index.html").readText()
        assertTrue(page.contains("\"softwareVersion\": \"0.9.32\""))
        assertTrue(page.contains("claudia_0.9.32_amd64.deb"))
    }
}
