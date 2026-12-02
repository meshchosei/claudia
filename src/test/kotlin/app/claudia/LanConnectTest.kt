package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.LanAnnounce
import app.claudia.peer.LanPacket
import app.claudia.ui.ADMIN_LAYER
import app.claudia.ui.CLONE_ADMIN
import app.claudia.ui.CLONE_BLOCK_CLONES
import app.claudia.ui.CLONE_BLOCK_LAN
import app.claudia.ui.CLONE_BLOCK_SELF
import app.claudia.ui.CLONE_CHECK
import app.claudia.ui.CLONE_DELETE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.LAN_CONNECT
import app.claudia.ui.LAN_PAIR_TOKEN
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress

/** Schlüssellose LAN-Klone (`--no-auth`): „Verbinden“ ohne Token-Feld → Klon-Karte mit Prüfen/Admin/Entfernen → Admin-Overlay. */
class LanConnectTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    @Test fun announceCarriesNoAuthFlag() {
        val a = LanAnnounce("cnoauth1", "bunker", 47920, null, "ready", System.currentTimeMillis(), noAuth = true)
        val bytes = LanPacket.encode(a, null)
        assertTrue(LanPacket.decode(bytes, bytes.size)!!.noAuth)
        val b = LanPacket.encode(a.copy(noAuth = false), null)
        assertTrue(!LanPacket.decode(b, b.size)!!.noAuth)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun foundNoAuthCloneConnectsWithoutTokenAndOpensAdmin() = runDesktopComposeUiTest(width = 1360, height = 1000) {
        // echter Headless-Klon mit --no-auth
        val clone = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), gui = false, noAuth = true)
            .also { apps += it; assertTrue(it.startServer()) }
        val port = clone.server.actualPort
        val home = tmp.newFolder()
        val mother = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
        // „Im LAN gefunden“: Ankündigung des Klons mit no_auth
        val pkt = LanPacket.encode(LanAnnounce("cbunker1", "bunker", port, "qwen", "ready", System.currentTimeMillis(), role = "clone", noAuth = true), null)
        assertTrue(mother.lan.receive(pkt, pkt.size, InetAddress.getLoopbackAddress()))

        setContent { ClaudiaTheme(false) { ClaudiaApp(mother, "LIGHT", {}, { null }) } }
        mother.openSettings(SettingsPage.CLONES); waitForIdle()
        // drei Blöcke in der Reihenfolge Mutter → LAN → Klone
        val tops = listOf(CLONE_BLOCK_SELF, CLONE_BLOCK_LAN, CLONE_BLOCK_CLONES).map { onNodeWithContentDescription(it, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y }
        assertTrue("$tops", tops[0] < tops[1] && tops[1] < tops[2])
        // kein Token-Feld, direkt „Verbinden“
        onNodeWithText("bunker · 127.0.0.1:$port", useUnmergedTree = true).assertExists()
        onNodeWithText("ohne Token", substring = true, useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(LAN_PAIR_TOKEN + "cbunker1").assertDoesNotExist()
        onNodeWithContentDescription(LAN_CONNECT + "cbunker1").performScrollTo().performClick()
        waitUntil(10_000) { mother.remotes.list.value.isNotEmpty() }
        val r = mother.remotes.list.value.single()
        assertEquals("127.0.0.1" to port, r.host to r.port); assertEquals("", r.token)
        waitForIdle()
        // dauerhaft gekoppelt: Klon-Karte mit Prüfen, Admin, Entfernen; gefundene Zeile verschwindet
        onNodeWithContentDescription(LAN_CONNECT + "cbunker1").assertDoesNotExist()
        onNodeWithContentDescription(CLONE_CHECK + "bunker").performScrollTo().assertExists()
        onNodeWithContentDescription(CLONE_DELETE + "bunker").performScrollTo()
        onNodeWithText("Entfernen", useUnmergedTree = true).assertExists()
        onNodeWithContentDescription(CLONE_ADMIN + "bunker").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(ADMIN_LAYER).assertExists()
        assertEquals("bunker", mother.admin.value?.name)
        // nach Neustart noch da (dauerhaft gespeichert)
        val again = Claudia(mother.config, JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it }
        assertEquals(listOf(port), again.remotes.list.value.map { it.port })
    }
}
