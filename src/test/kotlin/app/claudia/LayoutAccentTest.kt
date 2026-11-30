package app.claudia

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.Palette
import app.claudia.ui.BauhausDark
import app.claudia.ui.CHAT_BANNER
import app.claudia.ui.CHAT_SUBLINE
import app.claudia.agent.HistoryEvent
import app.claudia.ui.BauhausLight
import app.claudia.ui.COPYLEFT
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.LocalBauhaus
import app.claudia.ui.SIDE_PANE_WIDTH
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

/** Schmale rechte Spalte mit Fußbereich (Design, Akzentfarbe, Copyleft) und Cremeweiß im Hellmodus. */
class LayoutAccentTest {
    @get:Rule val rule = createComposeRule()
    @get:Rule val tmp = TemporaryFolder()
    private var app: Claudia? = null
    @After fun tearDown() { app?.shutdown() }

    private fun claudia() = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(),
        object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList()) },
        mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { app = it; it.setWorkspace(tmp.newFolder("ws")) }

    @Test fun creamInsteadOfPureWhite() {
        assertEquals(Color(0xFFF5F1E8), BauhausLight.paper)
        assertEquals(Color(0xFFFAF7F0), BauhausLight.panel)
        assertEquals(Color(0xFFD8D2C5), BauhausLight.line)
        var bg = Color.Unspecified; var surface = Color.Unspecified
        rule.setContent { ClaudiaTheme(false) { bg = MaterialTheme.colorScheme.background; surface = MaterialTheme.colorScheme.surface } }
        rule.waitForIdle()
        assertEquals(Color(0xFFF5F1E8), bg)
        assertEquals(Color(0xFFFAF7F0), surface)
        assertTrue(surface != Color.White)
    }

    @Test fun paletteRecolorsAndIsStored() {
        var primary = Color.Unspecified; var red = Color.Unspecified
        rule.setContent { ClaudiaTheme(false, Palette.TACTICAL) { primary = MaterialTheme.colorScheme.primary; red = LocalBauhaus.current.red } }
        rule.waitForIdle()
        assertEquals(Palette.TACTICAL.secondary, primary)       // Akzent = Sekundärfarbe der Palette
        assertEquals(Palette.TACTICAL.primary, red)
        assertEquals(3, Palette.NORDIC.stripes.size)
        // Bauhaus = abgestimmte Grundfarben des Modus; dunkle Töne werden im Dunkelmodus aufgehellt
        assertEquals(BauhausDark.blue, Palette.BAUHAUS.applyTo(BauhausDark, true).accent)
        assertTrue(Palette.NORDIC.applyTo(BauhausDark, true).blue != Palette.NORDIC.secondary)
        val c = Config(tmp.newFolder("pal"))
        assertEquals(Palette.BAUHAUS, Palette.of(c.palette))
        c.palette = Palette.STEALTH.name
        assertEquals(Palette.STEALTH, Palette.of(Config(c.dir).palette))
        assertEquals(Palette.BAUHAUS, Palette.of("Unsinn"))
    }

    /** Echtes 1360 × 860-Fenster (das Standard-Testfenster 1024 × 768 verfälscht die Positionen). */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun narrowSidePaneWithCenteredFooter() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        var theme by mutableStateOf("LIGHT"); var palette by mutableStateOf(Palette.BAUHAUS)
        setContent { ClaudiaTheme(false, palette) { ClaudiaApp(c, theme, { theme = it }, { null }, palette = palette, onPalette = { palette = it }) } }
        waitForIdle()
        // Design-Umschalter nur noch einmal vorhanden (nicht mehr in der Kopfzeile)
        assertEquals(1, onAllNodesWithText("Hell").fetchSemanticsNodes().size)
        val hell = onNodeWithText("Hell").assertIsDisplayed().getBoundsInRoot()
        val copy = onNodeWithText(COPYLEFT).assertIsDisplayed().getBoundsInRoot()
        val bars = Palette.values().map { onNodeWithContentDescription("Palette ${it.label}").assertIsDisplayed().getBoundsInRoot() }
        // Rechte Spalte: 1360 − 14 Rand − 248 Breite
        val colLeft = 1360.dp - 14.dp - SIDE_PANE_WIDTH
        val mid = colLeft + SIDE_PANE_WIDTH / 2
        fun center(l: Dp, r: Dp) = (l + r) / 2
        fun near(a: Dp, b: Dp) = abs((a - b).value) < 3f
        assertTrue("Umschalter mittig", near(center(onNodeWithText("System").getBoundsInRoot().left, onNodeWithText("Dunkel").getBoundsInRoot().right), mid))
        assertTrue("Copyleft mittig", near(center(copy.left, copy.right), mid))
        assertTrue("Balken mittig", near(center(bars.first().left, bars.last().right), mid))
        // Von oben nach unten: Umschalter → Balken → Copyleft, ganz unten in der Spalte, kompakt (Abstände ≤ 8 dp)
        assertTrue(hell.bottom <= bars.first().top && bars.first().bottom <= copy.top)
        assertTrue("kompakt: ${bars.first().top - hell.bottom} / ${copy.top - bars.first().bottom}",
            bars.first().top - hell.bottom <= 10.dp && copy.top - bars.first().bottom <= 8.dp)
        assertTrue("Copyleft unten: ${copy.bottom}", copy.bottom > 800.dp)
        assertTrue(hell.left >= colLeft)
        // Gesprächsbereich deutlich breiter als die Spalte
        val talk = onNodeWithText("GESPRÄCH").getBoundsInRoot()
        assertTrue("Gespräch ${talk.left}..$colLeft", talk.left < 40.dp && colLeft - talk.left > 900.dp)
        // Klick auf Balken → onPalette, Klick auf „Dunkel“ → Design
        onNodeWithContentDescription("Palette Nordic").performClick()
        onNodeWithText("Dunkel").performClick()
        waitForIdle()
        assertEquals(Palette.NORDIC, palette)
        assertEquals("DARK", theme)
    }

    /** Alle Karten der rechten Spalte lassen sich einzeln ein- und ausklappen (nur die Kopfzeile bleibt). */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun sideCardsCollapse() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        c.addReview("Bitte Tests ergänzen.", "warning", "src/A.kt", 3)
        kotlinx.coroutines.runBlocking { c.discoverModels() }           // MODELL-ERKENNUNG erscheint erst nach einer Suche
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val cards = listOf("HINWEISE VON CLAUDE CODE", "ARBEITSORDNER & GIT", "MCP-SERVER (EXTERN)", "CLAUDE CODE ↔ CLAUDiA", "MODELL-ERKENNUNG")
        cards.forEach { onNodeWithContentDescription("Einklappen: $it").assertExists() }
        onNodeWithText("Keine bekannten MCP-Server.").assertExists()
        onNodeWithContentDescription("Einklappen: MCP-SERVER (EXTERN)").performClick()
        waitForIdle()
        onNodeWithText("Keine bekannten MCP-Server.").assertDoesNotExist()
        onNodeWithText("MCP-SERVER (EXTERN)").assertExists()                 // Kopfzeile bleibt
        onNodeWithContentDescription("Ausklappen: MCP-SERVER (EXTERN)").assertExists()
        onNodeWithText("Bitte Tests ergänzen.").assertExists()               // andere Karten unberührt
        onNodeWithContentDescription("Ausklappen: MCP-SERVER (EXTERN)").performClick()
        waitForIdle()
        onNodeWithText("Keine bekannten MCP-Server.").assertExists()
    }

    /** Leeres Gespräch: Banner mittig in GESPRÄCH; verschwindet mit der ersten Nachricht, kommt nach „Neu“ wieder. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun bannerInEmptyConversation() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, { null }) } }
        waitForIdle()
        val banner = onNodeWithContentDescription(CHAT_BANNER).assertIsDisplayed().getBoundsInRoot()
        onNodeWithText(CHAT_SUBLINE).assertIsDisplayed()
        onNodeWithText("Arbeitsordner:", substring = true).assertExists()      // Systemmeldung bleibt sichtbar
        val talk = onNodeWithText("GESPRÄCH").getBoundsInRoot()
        val chatRight = 1360.dp - 14.dp - SIDE_PANE_WIDTH - 14.dp
        assertTrue("Banner mittig", abs((((banner.left + banner.right) / 2) - ((14.dp + chatRight) / 2)).value) < 20f)
        assertTrue(banner.top > talk.bottom)
        c.history.add(HistoryEvent.Kind.PROMPT, "Erste Frage")
        waitForIdle()
        onNodeWithContentDescription(CHAT_BANNER).assertDoesNotExist()
        onNodeWithText("Erste Frage").assertExists()
        onNodeWithText("Neu").performClick()
        waitForIdle()
        onNodeWithContentDescription(CHAT_BANNER).assertExists()
        onNodeWithText("Erste Frage").assertDoesNotExist()
        assertTrue(c.history.events.value.any { it.text == "Erste Frage" })   // Verlauf (MCP) bleibt erhalten
    }
}
