package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.i18n.tr
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Die Mutter (diese Instanz) zählt nie als Klon: 0 Klone beim Start ohne weitere Instanzen. */
class MotherCountTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldLang = I18n.lang
    @After fun tearDown() { apps.forEach { it.shutdown() }; I18n.lang = oldLang }

    private fun claudia(): Claudia {
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun motherIsNotCountedAndLabelledAsMother() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia(); c.startServer()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val mother = "Mutter (diese Instanz · Port ${c.server.actualPort})"
        onNodeWithText("CLAUDiA-KLONE (0)").assertExists()                                        // Cockpit rechts
        // Cockpit: Mutter zweizeilig wie ein Klon – grünes Kästchen + fett „Mutter“, darunter dezent Instanz und Port
        val name = onNodeWithText("Mutter", useUnmergedTree = true).assertExists().getBoundsInRoot()
        val sub = onNodeWithText("diese Instanz · Port ${c.server.actualPort}", useUnmergedTree = true).assertExists().getBoundsInRoot()
        assertTrue("zweite Zeile unter der ersten", sub.top >= name.bottom - 1.dp)
        assertTrue("eingerückt wie Klon-Einträge", sub.left >= name.left - 1.dp && sub.left <= name.left + 4.dp)
        onNodeWithText("CLAUDiA-KLONE (1)").assertDoesNotExist()
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        assertEquals(2, onAllNodesWithText("CLAUDiA-KLONE (0)").fetchSemanticsNodes().size)        // Cockpit + Einstellungs-Karte
        assertEquals(1, onAllNodesWithText(mother).fetchSemanticsNodes().size)                     // Einstellungs-Karte einzeilig
        onNodeWithText("Mutter").assertExists()                                                   // Cockpit zweizeilig
        // ein eingetragener (noch nicht verbundener) Klon → 1 in beiden Karten, Mutter weiterhin nicht mitgezählt
        c.secureClones.add(SecureClone("probe", "ab".repeat(32), 0, "amd64", 47999))
        c.remotes.add(RemoteInstance("127.0.0.1", 47999, "ab".repeat(32), "claudia-clone-probe (SSH-Tunnel)"))
        waitForIdle()
        assertEquals(2, onAllNodesWithText("CLAUDiA-KLONE (1)").fetchSemanticsNodes().size)
        // abgesicherter Klon steht im Cockpit einzeln (mit Port-Zeile) statt in der Sammelzeile
        assertTrue(onAllNodesWithText("claudia-clone-probe", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        onNodeWithText("1 eingetragen, nicht verbunden").assertDoesNotExist()
    }

    @Test fun englishLabel() {
        I18n.lang = Lang.EN
        assertEquals("Mother (this instance · Port 47920)", tr("Mutter (diese Instanz · Port {0})", 47920))
        assertEquals("Mother", tr("Mutter")); assertEquals("this instance · Port 47920", tr("diese Instanz · Port {0}", 47920))
    }
}
