package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.peer.SecureClone
import app.claudia.peer.SshDest
import app.claudia.ui.CLONE_CLEAN_OLD
import app.claudia.ui.CLONE_DEPLOY
import app.claudia.ui.CLONE_SSH_TARGET
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.SecureCloneBuildForm
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** v0.9.32: user.home des Klon-Dienstes, uninstall-service.sh, `--clean-old` (Installation und Direkt-Upload), Tunnel-Ende beim Löschen eines Klons. */
class Release0931Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val processes = mutableListOf<Process>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } }; processes.forEach { it.destroyForcibly() } }

    @Test fun versionIs0931() {
        assertEquals("0.9.32", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.32\""))
        assertEquals("# CLAUDiA v0.9.32", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.32"))
        val page = File("docs/index.html").readText()
        assertTrue(page.contains("\"softwareVersion\": \"0.9.32\""))
        assertTrue(page.contains("claudia_0.9.32_amd64.deb"))
    }

    // ------------------------------------------------------------------ Skripte in einer Test-Wurzel

    private class Run(val code: Int, val out: String, val calls: List<String>, val root: File) {
        fun has(path: String) = File(root, path).exists()
    }

    private val own = "claudia-clone-v03"
    private val old = "claudia-clone-v01"
    private val deb = "claudia-clone-deb"

    private fun unit(n: String) = "etc/systemd/system/$n.service"

    /**
     * Führt [script] von claudia-clone-v03 als „root“ mit Platzhalter-Befehlen aus. In der Wurzel liegen der eigene Klon,
     * ein alter (v01) und ein als .deb installierter – jeweils Unit, /opt und /var/lib – sowie fremde Dateien.
     */
    private fun run(script: String, vararg args: String, state: String = "active", passwdHome: String? = "/nonexistent",
                    usermodExit: Int = 0, prepare: (File) -> Unit = {}): Run {
        val sh = listOf("/bin/sh", "/usr/bin/sh").firstOrNull { File(it).canExecute() }
        assumeTrue(sh != null)
        val base = tmp.newFolder()
        val pkg = File(base, "upload/$own").apply { mkdirs() }
        fun render(t: String) = File("packaging/clone/$t").readText().replace("@PKG@", own).replace("@NAME@", "v03")
            .replace("@PORT@", "47920").replace("@TOKEN@", "d4".repeat(32))
        File(pkg, "$own.service").writeText(render("clone.service.in"))
        val file = File(pkg, script).apply { writeText(render("$script.in")) }
        val bin = File(base, "bin").apply { mkdirs() }
        fun fake(name: String, body: String) = File(bin, name).apply { writeText("#!/bin/sh\n$body\n"); setExecutable(true) }
        fake("systemctl", """
            echo "${'$'}*" >> "${'$'}FAKE_LOG"
            case "${'$'}1" in
              is-active) [ "${'$'}2" = "--quiet" ] && exit 0; echo "${'$'}FAKE_STATE"; [ "${'$'}FAKE_STATE" = active ]; exit ${'$'}? ;;
              show) echo 4242 ;;
            esac
            exit 0""".trimIndent())
        fake("dpkg-query", """for a; do last="${'$'}a"; done; [ "${'$'}last" = $deb ] && { echo "install ok installed"; exit 0; }; exit 1""")
        fake("ss", """echo "LISTEN 0 50 127.0.0.1:47920 *:* users:((\"java\",pid=4242,fd=9))"""")
        fake("id", """case "${'$'}1" in -u) echo 0 ;; *) echo root ;; esac""")
        fake("hostname", "echo srv01")
        listOf("journalctl", "sleep").forEach { fake(it, "exit 0") }
        // Benutzerverwaltung: nur protokollieren; passwdHome = null heißt „claudia-clone gibt es noch nicht“
        fake("getent", if (passwdHome == null) "exit 2" else "echo 'claudia-clone:x:999:999::$passwdHome:/usr/sbin/nologin'")
        fake("useradd", """echo "useradd ${'$'}*" >> "${'$'}FAKE_LOG"""")
        fake("usermod", """echo "usermod ${'$'}*" >> "${'$'}FAKE_LOG"; exit $usermodExit""")
        fake("chown", """echo "chown ${'$'}*" >> "${'$'}FAKE_LOG"""")
        fake("pgrep", "exit 1")
        val root = File(base, "root")
        for (n in listOf(own, old, deb)) {
            File(root, unit(n)).apply { parentFile.mkdirs(); writeText("[Unit]\n") }
            File(root, "opt/$n/lib").mkdirs()
            File(root, "var/lib/$n").mkdirs()
        }
        File(root, "opt/claudia-headless").mkdirs()
        File(root, unit("claudia-headless")).writeText("[Unit]\n")
        prepare(root)
        val log = File(base, "systemctl.log").apply { writeText("") }
        val pb = ProcessBuilder(listOf(sh!!, file.path) + args).redirectErrorStream(true)
        pb.environment().apply {
            put("PATH", bin.path + ":" + (get("PATH") ?: "/usr/bin:/bin")); put("CLAUDIA_CLONE_ROOT", root.path)
            put("FAKE_LOG", log.path); put("FAKE_STATE", state); remove("SUDO_USER")
        }
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue("$script hängt", p.waitFor(30, TimeUnit.SECONDS))
        return Run(p.exitValue(), out, log.readLines(), root)
    }

    // ------------------------------------------------------------------ user.home des Dienstes

    private val cloneHome = "/var/lib/$own"

    @Test fun installCreatesTheServiceUserWithTheDataDirectoryAsHome() {
        val r = run("install-service.sh", passwdHome = null)
        assertEquals(r.out, 0, r.code)
        assertTrue(r.calls.toString(), "useradd --system --user-group --home-dir $cloneHome --create-home --shell /usr/sbin/nologin claudia-clone" in r.calls)
        assertFalse(r.calls.any { it.startsWith("usermod") })
        val dirs = listOf("", "/.config", "/.config/claudia").map { File(r.root, "var/lib/$own$it") }
        assertTrue(dirs.all { it.isDirectory })
        assertTrue(r.calls.toString(), "chown -h claudia-clone:claudia-clone " + dirs.joinToString(" ") { it.path } in r.calls)
        val unit = File(r.root, unit(own)).readLines()
        assertTrue("Environment=\"HOME=$cloneHome\"" in unit)
        assertTrue("Environment=\"JAVA_TOOL_OPTIONS=-Duser.home=$cloneHome\"" in unit)
    }

    @Test fun installMovesTheHomeOfAnExistingServiceUser() {
        val r = run("install-service.sh")
        assertEquals(r.out, 0, r.code)
        val move = r.calls.indexOf("usermod -d $cloneHome claudia-clone")
        assertTrue(r.calls.toString(), move > r.calls.indexOf("disable --now $old.service"))   // erst alte Dienste stoppen
        assertTrue(r.calls.toString(), move < r.calls.indexOf("enable --now $own"))
        assertFalse(r.calls.any { it.startsWith("useradd") })
        assertFalse(run("install-service.sh", passwdHome = cloneHome).calls.any { it.startsWith("usermod") })
        // usermod scheitert (Nutzer in Benutzung): Installation läuft weiter
        val busy = run("install-service.sh", usermodExit = 8)
        assertEquals(busy.out, 0, busy.code); assertTrue(busy.out, busy.out.contains("Home von claudia-clone nicht geändert"))
    }

    @Test fun installRefusesToFollowALinkInTheDataDirectory() {
        val foreign = tmp.newFolder()
        val r = run("install-service.sh", prepare = { java.nio.file.Files.createSymbolicLink(File(it, "var/lib/$own/.config").toPath(), foreign.toPath()) })
        assertEquals(r.out, 1, r.code)
        assertTrue(foreign.list()!!.isEmpty())
        assertFalse(r.calls.any { it.startsWith("chown") })
    }

    @Test fun javaTakesUserHomeFromJavaToolOptions() {
        val home = tmp.newFolder()
        val pb = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-XshowSettings:properties", "-version").redirectErrorStream(true)
        pb.environment()["JAVA_TOOL_OPTIONS"] = "-Duser.home=${home.path}"
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS))
        assertTrue(out, out.lines().any { it.trim() == "user.home = ${home.path}" })
    }

    @Test fun debPostinstGivesTheServiceUserARealHome() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("--home-dir /var/lib/\$pkgName --create-home"))
        assertTrue(gradle.contains("usermod -d /var/lib/\$pkgName claudia-clone"))
        assertFalse(gradle.contains("/nonexistent"))
    }

    private fun assertUntouched(r: Run, name: String) {
        assertTrue(r.out, r.has(unit(name)) && r.has("opt/$name") && r.has("var/lib/$name"))
        assertFalse(r.calls.toString(), r.calls.any { (it.startsWith("disable") || it.startsWith("stop")) && name in it })
    }

    @Test fun uninstallRemovesOnlyItsOwnClone() {
        val r = run("uninstall-service.sh")
        assertEquals(r.out, 0, r.code)
        assertTrue(r.calls.toString(), "disable --now $own.service" in r.calls)
        assertEquals("daemon-reload", r.calls.last())
        assertFalse(r.has(unit(own))); assertFalse(r.has("opt/$own"))
        assertTrue("Daten bleiben ohne --purge", r.has("var/lib/$own"))
        assertUntouched(r, old); assertUntouched(r, deb)
        assertTrue(r.has("opt/claudia-headless"))
    }

    @Test fun uninstallPurgeAlsoDeletesTheData() {
        val r = run("uninstall-service.sh", "--purge")
        assertEquals(r.out, 0, r.code)
        assertFalse(r.has("var/lib/$own")); assertFalse(r.has("opt/$own"))
        assertUntouched(r, old)
    }

    @Test fun uninstallCleanOldLeavesTheOwnCloneAlone() {
        val r = run("uninstall-service.sh", "--clean-old")
        assertEquals(r.out, 0, r.code)
        assertUntouched(r, own)
        assertFalse(r.has(unit(old))); assertFalse(r.has("opt/$old")); assertTrue(r.has("var/lib/$old"))
        // .deb: Programmdateien gehören dpkg
        assertTrue(r.has("opt/$deb")); assertTrue(r.out, r.out.contains("apt purge $deb"))
        assertTrue(r.has("opt/claudia-headless")); assertTrue(r.has(unit("claudia-headless")))

        val purged = run("uninstall-service.sh", "--clean-old", "--purge")
        assertEquals(purged.out, 0, purged.code)
        assertFalse(purged.has("var/lib/$old"))
        assertUntouched(purged, own)
    }

    @Test fun uninstallRejectsUnknownOptions() {
        val r = run("uninstall-service.sh", "--purg")
        assertEquals(2, r.code); assertTrue(r.calls.isEmpty()); assertTrue(r.has("opt/$own"))
    }

    @Test fun installCleanOldRemovesOldUnitsAndProgramsButKeepsData() {
        val r = run("install-service.sh", "--clean-old")
        assertEquals(r.out, 0, r.code)
        assertFalse(r.has(unit(old))); assertFalse(r.has("opt/$old")); assertTrue(r.has("var/lib/$old"))
        assertTrue(r.has(unit(own))); assertTrue(r.has("opt/$own/install-service.sh"))
        assertTrue(r.has("opt/$deb")); assertTrue(r.has("opt/claudia-headless")); assertTrue(r.has(unit("claudia-headless")))
        assertTrue(r.out, r.out.contains("STATUS: active"))
    }

    @Test fun installKeepsOldClonesWithoutTheSwitchOrWhenTheNewOneFails() {
        val plain = run("install-service.sh")
        assertEquals(plain.out, 0, plain.code); assertTrue(plain.has("opt/$old")); assertTrue(plain.has(unit(old)))
        val failed = run("install-service.sh", "--clean-old", state = "failed")
        assertEquals(failed.out, 1, failed.code); assertTrue(failed.has("opt/$old")); assertTrue(failed.has(unit(old)))
        val noStart = run("install-service.sh", "--clean-old", "--no-start")
        assertEquals(noStart.out, 2, noStart.code); assertTrue(noStart.has("opt/$old"))
    }

    @Test fun cloneArchiveContainsTheUninstallScript() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("listOf(\"uninstall-service.sh\", \"start.sh\", \"stop.sh\")"))
        assertTrue(gradle.contains("include(\"install-service.sh\", \"uninstall-service.sh\", \"start.sh\", \"stop.sh\")"))
    }

    // ------------------------------------------------------------------ Direkt-Upload

    @Test fun directUploadPassesCleanOldOnlyWhenAsked() {
        val c = SecureClone("v03", "d4".repeat(32), 0, "amd64", 47950)
        fun remote(clean: Boolean) = CloneBuild.deployCommands(c, File("x.tar.gz"), SshDest("root@server"), File("l"), clean)[2].last()
        assertTrue(remote(true).endsWith("--tunnel-target root@server --clean-old"))
        assertFalse(remote(false).contains("--clean-old"))
    }

    private fun claudia(): Claudia {
        val src = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText(""); File(this, CloneBuild.SCRIPT).writeText("") }
        val cfg = Config(tmp.newFolder()); cfg["clone_source_dir"] = src.path
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = SecureLock.NONE).also { apps += it }
    }

    private fun build(c: Claudia, name: String, target: CloneBuild.Target = CloneBuild.Target.SERVER) {
        c.cloneRunner = CloneBuild.Runner { cmd, _, _, onLine -> onLine("PAKET: /x/claudia-clone-${cmd[cmd.indexOf("--name") + 1]}.tar.gz"); 0 }
        runBlocking { c.buildSecureClone(name, CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), target = target, portFree = { true })!!.join() }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun checkboxAppearsWithDirectUploadAndIsOffByDefault() = runDesktopComposeUiTest(width = 900, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { SecureCloneBuildForm(c) } }
        onNodeWithContentDescription(CLONE_CLEAN_OLD).assertDoesNotExist()
        onNodeWithContentDescription(CLONE_SSH_TARGET).performTextInput("root@server")
        onNodeWithContentDescription(CLONE_DEPLOY).performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_CLEAN_OLD).assertIsNotSelected()
        onNodeWithContentDescription(CLONE_CLEAN_OLD).performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_CLEAN_OLD).assertIsSelected()
    }

    // ------------------------------------------------------------------ lokaler SSH-Tunnel

    /** Prozess, der wie ein Tunnel aussieht: eine Shell namens `ssh` mit `-L <port>:127.0.0.1:47920` in den Argumenten. */
    private fun fakeTunnel(port: Int): Process {
        val shell = listOf("/bin/dash", "/usr/bin/dash", "/bin/bash", "/usr/bin/bash").map(::File).firstOrNull { it.canExecute() }
        assumeTrue(shell != null)
        val ssh = File(tmp.root, "ssh")
        if (!ssh.exists()) { shell!!.copyTo(ssh); ssh.setExecutable(true) }
        return ProcessBuilder(ssh.path, "-c", "read x", "-L", "$port:127.0.0.1:47920").start().also { processes += it }
    }

    private fun Process.ended() = waitFor(5, TimeUnit.SECONDS)

    @Test fun deletingATunnelCloneEndsItsTunnelAndNoOther() {
        assertTrue("Tests dürfen nie echte Tunnel treffen", java.lang.Boolean.getBoolean(TUNNELS_CHILDREN_ONLY))
        val c = claudia()
        build(c, "eins"); build(c, "zwei")
        val (a, b) = c.secureClones.list.value
        val tunnelA = fakeTunnel(a.localPort); val tunnelB = fakeTunnel(b.localPort)
        c.removeRemote(c.remotes.list.value.first { it.url == a.url })              // × in der Klon-Liste
        assertTrue("Tunnel des gelöschten Klons endet", tunnelA.ended())
        assertTrue("anderer Tunnel bleibt", tunnelB.isAlive)
        c.forgetSecureClone(b.name)
        assertTrue(tunnelB.ended())
    }

    @Test fun deletingALocalCloneEndsNoProcess() {
        val c = claudia()
        build(c, "lokal", CloneBuild.Target.LOCAL)
        val tunnel = fakeTunnel(c.secureClones.list.value.single().localPort)
        c.forgetSecureClone("lokal")
        assertFalse(tunnel.waitFor(500, TimeUnit.MILLISECONDS))
    }
}
