package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.peer.SecureClone
import app.claudia.ui.BUILD_CLONE_TOGGLE
import app.claudia.ui.CLONE_DEPLOY
import app.claudia.ui.CLONE_SSH_TARGET
import app.claudia.ui.CLONE_TARGET
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** „Abgesicherten Headless-Klon bauen“ mit optionalem Direkt-Upload per SSH: scp → install-service + systemctl → Tunnel. */
class CloneDeployTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private fun mother(runner: CloneBuild.Runner): Claudia {
        val src = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText(""); File(this, CloneBuild.SCRIPT).writeText("") }
        val cfg = Config(tmp.newFolder()); cfg["clone_source_dir"] = src.path
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = SecureLock.NONE).also { apps += it; it.cloneRunner = runner; it.deployWaitTries = 1; it.tunnelProbe = { true } }
    }

    /** Bau liefert .tar.gz (+ .deb); Upload-Schritte werden aufgezeichnet und liefern [codes] (Index 0 = scp). */
    private fun recorder(codes: List<Int> = listOf(0, 0, 0, 0), lines: List<String> = emptyList()): Pair<CloneBuild.Runner, MutableList<List<String>>> {
        val calls = CopyOnWriteArrayList<List<String>>()
        val out = tmp.newFolder()
        val runner = CloneBuild.Runner { cmd, _, _, onLine ->
            if (cmd.first() == "bash") { val n = cmd[cmd.indexOf("--name") + 1]
                val tar = File(out, "claudia-clone-$n.tar.gz").apply { writeText("x") }
                onLine("PAKET: ${tar.path}"); onLine("PAKET: ${out.path}/claudia-clone-${n}_amd64.deb"); 0 }
            else { calls += cmd; codes[calls.size - 1].also { if (it != 0) lines.forEach(onLine) } }
        }
        return runner to calls
    }

    @Test fun deployCommandsUploadInstallStartAndOpenTunnel() {
        val c = SecureClone("hetzner-1", "ab".repeat(32), 0, "amd64", localPort = 47951)
        val (mkdir, scp, ssh, tunnel) = CloneBuild.deployCommands(c, File("/out/claudia-clone-hetzner-1.tar.gz"), "root@server", File("/tmp/t.log"))
        val opts = listOf("-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=accept-new", "-o", "ConnectTimeout=10")
        assertEquals(listOf("ssh") + opts + "root@server", mkdir.dropLast(1)); assertTrue(mkdir.last().contains("mkdir -p \"\$HOME/claudia-clones\""))
        assertEquals(listOf("scp") + opts + listOf("/out/claudia-clone-hetzner-1.tar.gz", "root@server:claudia-clones/"), scp)
        assertEquals("root@server", ssh[ssh.size - 2])
        val remote = ssh.last()
        listOf("tar xzf ./claudia-clone-hetzner-1.tar.gz", "./claudia-clone-hetzner-1/install-service.sh", "install-service.sh --local-port 47951 --tunnel-target root@server", "sudo -n", "set -e",
            "trap 'rm -rf ./claudia-clone-hetzner-1 ./claudia-clone-hetzner-1.tar.gz' EXIT")
            .forEach { assertTrue("$it fehlt in $remote", remote.contains(it)) }
        assertTrue("BatchMode – nie nach Passwort fragen", ssh.contains("BatchMode=yes"))
        listOf(mkdir.last(), remote).forEach { assertEquals("Fernskript ist gültiges sh", 0, ProcessBuilder("sh", "-n", "-c", it).start().waitFor()) }
        // Tunnel über sh, damit die Pipe nach dem Abkoppeln zu ist
        assertEquals(listOf("sh", "-c"), tunnel.take(2))
        val t = tunnel.drop(4)
        assertEquals(listOf("ssh", "-f") + opts + listOf("-o", "ServerAliveInterval=30", "-o", "ServerAliveCountMax=3", "-o", "ExitOnForwardFailure=yes", "-N",
            "-L", "47951:127.0.0.1:47920", "root@server"), t)
        // eigener Remote-Port wird an install-service.sh weitergegeben
        assertTrue(CloneBuild.deployCommands(c.copy(remotePort = 47925), File("x.tar.gz"), "srv", File("l"))[2].last().contains("install-service.sh --port 47925"))
    }

    @Test fun sshTargetIsValidatedAgainstOptionInjection() {
        listOf("root@server", "server", "andreas@192.168.178.100", "hetzner-1", "u@[::1]".takeIf { false } ?: "u@host.example.org")
            .forEach { assertEquals(it, CloneBuild.sshTarget(it)) }
        listOf("-oProxyCommand=touch /tmp/x", "root@server; rm -rf /", "a b", "", "root@-x", "\$(id)@h", "@host").forEach { assertNull(it, CloneBuild.sshTarget(it)) }
    }

    /** Die echte Hülle kehrt sofort zurück, auch wenn ein Hintergrundprozess weiterläuft (wie bei `ssh -f`). */
    @Test fun tunnelWrapperReturnsWhileBackgroundProcessKeepsRunning() {
        val c = SecureClone("probe", "ab".repeat(32), 0, "amd64", localPort = 47951)
        val wrapper = CloneBuild.deployCommands(c, File("x.tar.gz"), "srv", tmp.newFile("t.log"))[3].take(4)
        val fakeSsh = listOf("sh", "-c", "sleep 20 & echo abgekoppelt")
        val lines = mutableListOf<String>()
        val t0 = System.currentTimeMillis()
        val code = CloneBuild.PROCESS.run(wrapper + fakeSsh, emptyMap(), tmp.root) { lines += it }
        assertEquals(0, code); assertTrue(lines.toString(), lines.contains("abgekoppelt"))
        assertTrue("hängt nicht (${System.currentTimeMillis() - t0} ms)", System.currentTimeMillis() - t0 < 5000)
    }

    @Test fun buildWithDeployRunsAllStepsInOrder() {
        val (runner, calls) = recorder()
        val m = mother(runner)
        runBlocking { m.buildSecureClone("hetzner-1", CloneBuild.Expiry.NEVER, "amd64", true, tmp.newFolder(), deployTo = "root@server")!!.join() }
        val s = m.cloneBuild.value
        assertEquals(4, calls.size)
        assertEquals("ssh", calls[0].first()); assertTrue(calls[0].last().contains("mkdir -p"))
        assertEquals("scp", calls[1].first()); assertTrue(calls[1].any { it.endsWith("/claudia-clone-hetzner-1.tar.gz") })   // .tar.gz, nicht .deb
        assertEquals("ssh", calls[2].first()); assertTrue(calls[3].contains("-L") && calls[3].contains("root@server"))
        assertNull(s.error); assertTrue(s.deployed!!.contains("Prüfen"))                                             // Tunnel antwortet im Test nicht
        assertTrue(s.log.any { it.startsWith("Verbinde mit root@server") })
        assertTrue(s.log.any { it.startsWith("Lade claudia-clone-hetzner-1.tar.gz nach root@server") })
        assertEquals("hetzner-1", s.done!!.name)
        assertTrue(m.remotes.list.value.any { it.port == s.done!!.localPort })
    }

    @Test fun deployFailureStopsAndExplains() {
        val (runner, calls) = recorder(listOf(255), lines = listOf("root@server: Permission denied (publickey)."))
        val m = mother(runner)
        runBlocking { m.buildSecureClone("hetzner-2", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), deployTo = "root@server")!!.join() }
        assertEquals(1, calls.size)
        val s = m.cloneBuild.value
        assertTrue(s.error!!, s.error!!.contains("Schritt 1/4") && s.error!!.contains("SSH-Schlüssel") && s.error!!.contains("Permission denied (publickey)"))
        assertTrue("Klon trotzdem gebaut und eingetragen", s.done != null && m.secureClones.list.value.isNotEmpty())
        // ohne SSH-Ziel kein Upload, ungültiges Ziel → gar nicht erst bauen
        val (r2, c2) = recorder(); val m2 = mother(r2)
        runBlocking { m2.buildSecureClone("ohne-upload", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder())!!.join() }
        assertTrue(c2.isEmpty()); assertNull(m2.cloneBuild.value.deployed)
        assertNull(m2.buildSecureClone("boese", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), deployTo = "-oProxyCommand=x"))
        assertTrue(m2.cloneBuild.value.error!!.contains("SSH-Ziel ungültig"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun formShowsSshTargetAndCheckboxOnlyForServer() = runDesktopComposeUiTest(width = 1360, height = 1000) {
        val (runner, _) = recorder(); val m = mother(runner)
        setContent { ClaudiaTheme(false) { ClaudiaApp(m, "LIGHT", {}, { null }) } }
        m.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(BUILD_CLONE_TOGGLE).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_SSH_TARGET).performScrollTo().assertExists()
        // ohne Ziel lässt sich das Häkchen nicht setzen
        onNodeWithContentDescription(CLONE_DEPLOY).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_DEPLOY).assertIsNotSelected()
        onNodeWithContentDescription(CLONE_SSH_TARGET).performScrollTo().performTextInput("root@server"); waitForIdle()
        onNodeWithContentDescription(CLONE_DEPLOY).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_DEPLOY).assertIsSelected()
        // Lokal-Ziel: kein Upload-Feld
        onNodeWithContentDescription(CLONE_TARGET + CloneBuild.Target.LOCAL.label).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_SSH_TARGET).assertDoesNotExist()
        onNodeWithContentDescription(CLONE_DEPLOY).assertDoesNotExist()
    }
}
