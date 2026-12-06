package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.MotherLock
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.ui.CLONE_CMD
import app.claudia.ui.CLONE_COMMANDS_TOGGLE
import app.claudia.ui.CLONE_COPY
import app.claudia.ui.CLONE_COPY_TOKEN
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.Clip
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Gebaute abgesicherte Klone: Paketpfad und kopierbare Befehle direkt unter der Klon-Zeile. */
class CloneCommandsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldSink = Clip.sink
    @After fun tearDown() { apps.forEach { it.shutdown() }; Clip.sink = oldSink }

    private val home = System.getProperty("user.home")
    private val secret = "9f".repeat(32)

    private fun claudia(lock: MotherLock? = MotherLock(File(tmp.newFolder(), "m.lock"))): Claudia {
        val h = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), motherLock = lock,
            discovery = { LlmDiscovery(FakeHttp(), h, env = emptyMap()) }).also { apps += it }
    }

    private fun add(c: Claudia, sc: SecureClone) {
        c.secureClones.add(sc); c.remotes.add(RemoteInstance("127.0.0.1", sc.localPort, sc.secret, sc.pkg + if (sc.local) " (lokal)" else " (SSH-Tunnel)"))
    }

    @Test fun commandTexts() {
        val srv = SecureClone("hetzner-1", secret, 0, "amd64", 47950, packages = listOf("$home/claudia-clones/claudia-clone-hetzner-1.tar.gz", "$home/claudia-clones/claudia-clone-hetzner-1.deb"))
        assertEquals(listOf("~/claudia-clones/claudia-clone-hetzner-1.tar.gz", "~/claudia-clones/claudia-clone-hetzner-1.deb"), srv.packagePaths())
        assertEquals("tar xzf claudia-clone-hetzner-1.tar.gz && ./claudia-clone-hetzner-1/start.sh", srv.startCommand)
        assertEquals("./claudia-clone-hetzner-1/stop.sh", srv.stopCommand)
        assertEquals("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:47920 <nutzer>@<server>", srv.sshCommand)
        assertEquals("sudo ./claudia-clone-hetzner-1/install-service.sh && sudo systemctl enable --now claudia-clone-hetzner-1", srv.serviceCommand)
        val loc = SecureClone("testbox", secret, 0, "amd64", 47923, remotePort = 47923, local = true)
        assertEquals(listOf("~/claudia-clones/claudia-clone-testbox.tar.gz"), loc.packagePaths())               // ältere Einträge ohne Liste
        assertEquals("~/claudia-clones/claudia-clone-testbox/start.sh", loc.startCommand)
        assertEquals("~/claudia-clones/claudia-clone-testbox/stop.sh", loc.stopCommand)
        assertEquals("cd ~/claudia-clones && tar xzf claudia-clone-testbox.tar.gz", loc.unpackCommand)
        // anderer Ausgabeordner → Befehle dort
        val other = loc.copy(packages = listOf("/srv/out/claudia-clone-testbox.tar.gz"))
        assertEquals("/srv/out/claudia-clone-testbox/start.sh", other.startCommand); assertEquals("cd /srv/out && tar xzf claudia-clone-testbox.tar.gz", other.unpackCommand)
        assertEquals("sudo ./claudia-clone-testbox/install-service.sh --port 47923 && sudo systemctl enable --now claudia-clone-testbox", loc.serviceCommand)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun serverAndLocalClonesShowPackageAndCopyableCommandsUnderTheRow() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        add(c, SecureClone("hetzner-1", secret, 0, "amd64", 47950, packages = listOf("$home/claudia-clones/claudia-clone-hetzner-1.tar.gz", "$home/claudia-clones/claudia-clone-hetzner-1.deb")))
        add(c, SecureClone("testbox", "7a".repeat(32), 0, "amd64", 47923, remotePort = 47923, local = true, packages = listOf("$home/claudia-clones/claudia-clone-testbox.tar.gz")))
        var clip: String? = null; Clip.sink = { clip = it; true }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        // Server-Klon: Paket (.tar.gz + .deb), Start, SSH-Tunnel, Dienst, Token
        onNodeWithText("~/claudia-clones/claudia-clone-hetzner-1.tar.gz").assertExists()
        onNodeWithText("~/claudia-clones/claudia-clone-hetzner-1.deb").assertExists()
        onNodeWithText("tar xzf claudia-clone-hetzner-1.tar.gz && ./claudia-clone-hetzner-1/start.sh").assertExists()
        onNodeWithText("./claudia-clone-hetzner-1/stop.sh").assertExists()
        onNodeWithText("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:47920 <nutzer>@<server>").assertExists()
        onNodeWithText("sudo ./claudia-clone-hetzner-1/install-service.sh && sudo systemctl enable --now claudia-clone-hetzner-1").assertExists()
        onNodeWithContentDescription(CLONE_COPY + "SSH-Tunnel: hetzner-1").performScrollTo().performClick(); waitForIdle()
        assertEquals("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:47920 <nutzer>@<server>", clip)
        onNodeWithContentDescription(CLONE_COPY + "Start: hetzner-1").performScrollTo().performClick(); waitForIdle()
        assertTrue(clip!!.endsWith("/start.sh"))
        onNodeWithContentDescription(CLONE_COPY + "Stopp: hetzner-1").performScrollTo().performClick(); waitForIdle()
        assertEquals("./claudia-clone-hetzner-1/stop.sh", clip)
        onNodeWithContentDescription(CLONE_COPY_TOKEN + "hetzner-1").performScrollTo().performClick(); waitForIdle()
        assertEquals(secret, clip)
        // Lokal: direkter Start, Entpacken, kein SSH-Tunnel
        onNodeWithText("~/claudia-clones/claudia-clone-testbox/start.sh").assertExists()
        onNodeWithText("~/claudia-clones/claudia-clone-testbox/stop.sh").assertExists()
        onNodeWithText("cd ~/claudia-clones && tar xzf claudia-clone-testbox.tar.gz").assertExists()
        onNodeWithContentDescription(CLONE_CMD + "SSH-Tunnel: testbox").assertDoesNotExist()
        onNodeWithContentDescription(CLONE_COPY + "Paket: testbox").performScrollTo().performClick(); waitForIdle()
        assertEquals("~/claudia-clones/claudia-clone-testbox.tar.gz", clip)
        // zuklappbar
        // ungemergter Baum: die Einstellungs-Ebene fasst ihre Kinder zusammen – nur so findet performScrollTo die Scroll-Spalte
        onNodeWithContentDescription(CLONE_COMMANDS_TOGGLE + "claudia-clone-testbox", useUnmergedTree = true).performScrollTo().performClick(); waitForIdle()
        onNodeWithText("~/claudia-clones/claudia-clone-testbox/start.sh").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun sisterSeesCommandsButCannotCopyTheToken() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val lock = File(tmp.newFolder(), "shared.lock")
        claudia(MotherLock(lock))                                                                  // Mutter
        val s = claudia(MotherLock(lock))                                                          // Schwester
        add(s, SecureClone("hetzner-1", secret, 0, "amd64", 47950))
        setContent { ClaudiaTheme(false) { ClaudiaApp(s, "LIGHT", {}, { null }) } }
        s.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithText("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:47920 <nutzer>@<server>").assertExists()
        onNodeWithContentDescription(CLONE_COPY_TOKEN + "hetzner-1").assertIsNotEnabled()
    }
}
