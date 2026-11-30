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
import app.claudia.ui.Accent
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

    @Test fun accentDrivesPrimaryAndIsStored() {
        var primary = Color.Unspecified; var accent = Color.Unspecified
        rule.setContent { ClaudiaTheme(false, Accent.RED) { primary = MaterialTheme.colorScheme.primary; accent = LocalBauhaus.current.accent } }
        rule.waitForIdle()
        assertEquals(BauhausLight.red, primary)
        assertEquals(BauhausLight.red, accent)
        val c = Config(tmp.newFolder("acc"))
        assertEquals(Accent.BLUE, Accent.of(c.accent))          // Standard
        c.accent = Accent.GRAPHITE.name
        assertEquals(Accent.GRAPHITE, Accent.of(Config(c.dir).accent))
        assertEquals(Accent.BLUE, Accent.of("Unsinn"))
    }

    /** Echtes 1360 × 860-Fenster (das Standard-Testfenster 1024 × 768 verfälscht die Positionen). */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun narrowSidePaneWithCenteredFooter() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        var theme by mutableStateOf("LIGHT"); var accent by mutableStateOf(Accent.BLUE)
        setContent { ClaudiaTheme(false, accent) { ClaudiaApp(c, theme, { theme = it }, { null }, accent = accent, onAccent = { accent = it }) } }
        waitForIdle()
        // Design-Umschalter nur noch einmal vorhanden (nicht mehr in der Kopfzeile)
        assertEquals(1, onAllNodesWithText("Hell").fetchSemanticsNodes().size)
        val hell = onNodeWithText("Hell").assertIsDisplayed().getBoundsInRoot()
        val copy = onNodeWithText(COPYLEFT).assertIsDisplayed().getBoundsInRoot()
        val bars = Accent.values().map { onNodeWithContentDescription("Akzentfarbe ${it.label}").assertIsDisplayed().getBoundsInRoot() }
        // Rechte Spalte: 1360 − 14 Rand − 248 Breite
        val colLeft = 1360.dp - 14.dp - SIDE_PANE_WIDTH
        val mid = colLeft + SIDE_PANE_WIDTH / 2
        fun center(l: Dp, r: Dp) = (l + r) / 2
        fun near(a: Dp, b: Dp) = abs((a - b).value) < 3f
        assertTrue("Umschalter mittig", near(center(onNodeWithText("System").getBoundsInRoot().left, onNodeWithText("Dunkel").getBoundsInRoot().right), mid))
        assertTrue("Copyleft mittig", near(center(copy.left, copy.right), mid))
        assertTrue("Balken mittig", near(center(bars.first().left, bars.last().right), mid))
        // Von oben nach unten: Umschalter → Balken → Copyleft, ganz unten in der Spalte
        assertTrue(hell.bottom <= bars.first().top && bars.first().bottom <= copy.top)
        assertTrue("Copyleft unten: ${copy.bottom}", copy.bottom > 800.dp)
        assertTrue(hell.left >= colLeft)
        // Gesprächsbereich deutlich breiter als die Spalte
        val talk = onNodeWithText("GESPRÄCH").getBoundsInRoot()
        assertTrue("Gespräch ${talk.left}..$colLeft", talk.left < 40.dp && colLeft - talk.left > 900.dp)
        // Klick auf Balken → onAccent, Klick auf „Dunkel“ → Design
        onNodeWithContentDescription("Akzentfarbe Bauhaus-Gelb").performClick()
        onNodeWithText("Dunkel").performClick()
        waitForIdle()
        assertEquals(Accent.YELLOW, accent)
        assertEquals("DARK", theme)
    }
}
