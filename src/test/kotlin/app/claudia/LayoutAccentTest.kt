package app.claudia

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import app.claudia.ui.CLONES_MANAGE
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
import app.claudia.llm.Provider
import app.claudia.llm.CliSpec
import app.claudia.ui.Palette
import app.claudia.ui.BauhausDark
import app.claudia.ui.CHAT_BANNER
import app.claudia.ui.CHAT_SUBLINE
import app.claudia.agent.HistoryEvent
import app.claudia.ui.BauhausLight
import app.claudia.ui.COPYLEFT
import app.claudia.ui.SIDE_CARDS
import app.claudia.ui.SETTINGS_BUTTON
import app.claudia.ui.FREELLMAPI_SWITCH
import app.claudia.ui.AUTO_ALLOW_SWITCH
import app.claudia.ui.HEALTH_CHECK_NOW
import app.claudia.ui.MODEL_MENU
import app.claudia.ui.MODEL_FIELD
import app.claudia.ui.groupAccent
import app.claudia.ui.MODEL_GROUP_HEADER
import androidx.compose.ui.graphics.toAwtImage
import app.claudia.ui.MODEL_MENU_SCROLLBAR
import app.claudia.ui.MODEL_MENU_MAX_HEIGHT
import androidx.compose.ui.test.assertIsNotDisplayed
import app.claudia.ui.SIDE_SCROLLBAR
import app.claudia.ui.ACTIVE_ALPHA
import app.claudia.ui.INACTIVE_ALPHA
import app.claudia.ui.CLEAR_CHAT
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
        assertEquals(Color(0xFFF4F1EA), BauhausLight.paper)
        assertEquals(Color(0xFFECE8DE), BauhausLight.panel)
        assertEquals(Color(0xFFCFC9BA), BauhausLight.line)
        assertEquals(Color(0xFF1E1E1C), BauhausLight.ink)
        var scheme: androidx.compose.material3.ColorScheme? = null
        rule.setContent { ClaudiaTheme(false) { scheme = MaterialTheme.colorScheme } }
        rule.waitForIdle()
        val s = scheme!!
        assertEquals(Color(0xFFF4F1EA), s.background)
        assertEquals(Color(0xFFECE8DE), s.surface)
        assertEquals(Color(0xFFE4DFD3), s.surfaceVariant)
        assertEquals(Color(0xFF1E1E1C), s.onSurface)
        assertEquals(Color(0xFFCFC9BA), s.outline)
        // keine Fläche in (fast) Reinweiß – auch nicht die Material-Container für Menüs, Popups und Dialoge
        listOf(s.background, s.surface, s.surfaceVariant, s.surfaceContainerLowest, s.surfaceContainerLow, s.surfaceContainer,
            s.surfaceContainerHigh, s.surfaceContainerHighest, s.surfaceBright, s.surfaceDim, s.inverseOnSurface)
            .forEach { assertTrue("zu weiß: $it", it.luminance() < 0.92f) }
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
        // Design-Umschalter nur als drei Icons (ohne Textlabel), nur einmal vorhanden
        assertEquals(0, onAllNodesWithText("Hell").fetchSemanticsNodes().size)
        assertEquals(1, onAllNodes(androidx.compose.ui.test.hasContentDescription("Design: Hell")).fetchSemanticsNodes().size)
        val hell = onNodeWithContentDescription("Design: Hell").assertIsDisplayed().getBoundsInRoot()
        // aktive Wahl markiert (volle Deckkraft), übrige abgeblasst
        onNodeWithContentDescription("Design: Hell").assertIsSelected()
        onNodeWithContentDescription("Design: System").assertIsNotSelected()
        onNodeWithContentDescription("Palette Bauhaus").assertIsSelected()
        onNodeWithContentDescription("Palette Nordic").assertIsNotSelected()
        assertEquals(1f, ACTIVE_ALPHA); assertEquals(0.35f, INACTIVE_ALPHA)
        val copy = onNodeWithText(COPYLEFT).assertIsDisplayed().getBoundsInRoot()
        val bars = Palette.values().map { onNodeWithContentDescription("Palette ${it.label}").assertIsDisplayed().getBoundsInRoot() }
        // Rechte Spalte: 1360 − 14 Rand − 248 Breite
        val colLeft = 1360.dp - 14.dp - SIDE_PANE_WIDTH
        val mid = colLeft + SIDE_PANE_WIDTH / 2
        fun center(l: Dp, r: Dp) = (l + r) / 2
        fun near(a: Dp, b: Dp) = abs((a - b).value) < 3f
        assertTrue("Umschalter + Flaggen mittig", near(center(onNodeWithContentDescription("Design: System").getBoundsInRoot().left, onNodeWithContentDescription("Sprache: English").getBoundsInRoot().right), mid))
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
        onAllNodes(androidx.compose.ui.test.isRoot())[0].performMouseInput { moveTo(androidx.compose.ui.geometry.Offset(5f, 5f)) }; waitForIdle()   // Zeiger weg → Tooltip der Palette verschwindet
        onNodeWithContentDescription("Design: Dunkel").performClick()
        waitForIdle()
        assertEquals(Palette.NORDIC, palette)
        assertEquals("DARK", theme)
    }

    /**
     * Rechte Spalte = ruhiges Live-Cockpit: offene Status-Karten (Arbeitsordner, MCP-Server, Klone), externe Hinweise bei
     * Bedarf, oben der Knopf „Einstellungen“ – keine Formulare mehr (die liegen im Einstellungs-Overlay).
     */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun cockpitShowsCompactStatusCardsWithoutForms() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        assertTrue(c.startServer())
        c.addReview("Bitte Tests ergänzen.", "warning", "src/A.kt", 3)
        kotlinx.coroutines.runBlocking { c.discoverModels() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(SETTINGS_BUTTON).assertIsDisplayed()
        listOf("ARBEITSORDNER", "MCP-SERVER", "CLAUDiA-KLONE", "EXTERNE HINWEISE").forEach { onNodeWithContentDescription("Einklappen: $it").assertExists() }
        onNodeWithText("Bitte Tests ergänzen.").assertExists()
        onNodeWithText("Eingehend").assertExists()                                    // Status-Punkt des eingehenden Servers
        onNodeWithText("Mutter").assertExists(); onNodeWithText("diese Instanz · Port ${c.server.actualPort}").assertExists()
        // keine Mini-Formulare mehr im Cockpit
        listOf("+ MCP-Server (URL & Token)", "Remote-Klon (IP : Port) hinzufügen", "ANBIETER", "JSON-Konfiguration kopieren").forEach { onNodeWithText(it, substring = true).assertDoesNotExist() }
        listOf(FREELLMAPI_SWITCH, AUTO_ALLOW_SWITCH, HEALTH_CHECK_NOW).forEach { onNodeWithContentDescription(it).assertDoesNotExist() }
        // Hinweis-Karte zuklappen → neuer Hinweis klappt sie wieder auf; zusätzlich ruhige Systemzeile im Gespräch
        onNodeWithContentDescription("Einklappen: EXTERNE HINWEISE").performClick(); waitForIdle()
        onNodeWithText("Bitte Tests ergänzen.").assertDoesNotExist()
        c.addReview("Zweiter Hinweis.", "info", null, null); waitForIdle()
        onNodeWithText("Zweiter Hinweis.").assertExists()
        onNodeWithText("Kein LLM gefunden", substring = true).assertExists()
        onNodeWithText("Externer Hinweis: Zweiter Hinweis.", substring = true).assertExists()
        // „Verwalten“-Links führen direkt in die passende Kategorie
        onNodeWithContentDescription(CLONES_MANAGE).performScrollTo().performClick(); waitForIdle()
        assertEquals(Claudia.SettingsPage.CLONES, c.settings.value)
    }

    /** Kartenbereich scrollt mit eigener Leiste; Einstellungen-Knopf oben und Fuß (Design, Flaggen, Paletten, Copyleft) bleiben fest. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun sideCardsScrollWithScrollbarFooterStaysFixed() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 600) {
        val c = claudia()
        assertTrue(c.startServer())
        repeat(4) { c.addReview("Hinweis $it mit etwas längerem Text, damit die Spalte überläuft und gescrollt werden muss.", "info", "src/F$it.kt", it) }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        val cards = onNodeWithContentDescription(SIDE_CARDS).getBoundsInRoot()
        val bar = onNodeWithContentDescription(SIDE_SCROLLBAR).assertIsDisplayed().getBoundsInRoot()
        assertTrue("Leiste rechts neben den Karten: $bar / $cards", bar.left >= cards.right - 1.dp && bar.right <= 1360.dp - 14.dp + 1.dp)
        val copy0 = onNodeWithText(COPYLEFT).getBoundsInRoot()
        val flag0 = onNodeWithContentDescription("Sprache: English").getBoundsInRoot()
        val gear0 = onNodeWithContentDescription(SETTINGS_BUTTON).getBoundsInRoot()
        assertTrue("Einstellungen über den Karten", gear0.bottom <= cards.top + 1.dp)
        onNodeWithContentDescription(CLONES_MANAGE).performScrollTo(); waitForIdle()
        val head = onNodeWithContentDescription("Einklappen: EXTERNE HINWEISE").getBoundsInRoot()
        assertTrue("Karten weggescrollt: ${head.top}", head.top < cards.top)
        assertEquals("Fuß bleibt fest", copy0, onNodeWithText(COPYLEFT).getBoundsInRoot())
        assertEquals(flag0, onNodeWithContentDescription("Sprache: English").getBoundsInRoot())
        assertEquals("Knopf bleibt fest", gear0, onNodeWithContentDescription(SETTINGS_BUTTON).getBoundsInRoot())
        assertTrue("Fuß unter dem Kartenbereich", copy0.top >= cards.bottom)
    }

    /** Modell-Dropdown: höchstens 420 dp hoch, sichtbare Leiste, alle 40 Modelle erreichbar. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun modelMenuScrollsWithScrollbar() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        val many = (1..40).map { LlmModel(Provider("groq", "Groq", "https://g.example/v1"), "modell-%02d".format(it)) }
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = many
        c.selectModel(many.first())
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithText("modell-01  ·", substring = true).performClick()
        waitForIdle()
        val menu = onNodeWithContentDescription(MODEL_MENU).getBoundsInRoot()
        assertTrue("Höhe ${menu.bottom - menu.top}", menu.bottom - menu.top <= MODEL_MENU_MAX_HEIGHT + 1.dp)
        val bar = onNodeWithContentDescription(MODEL_MENU_SCROLLBAR).assertIsDisplayed().getBoundsInRoot()
        assertTrue("Leiste rechts", bar.left >= menu.right - 1.dp && bar.bottom - bar.top > 300.dp)
        onNodeWithText("modell-40").assertDoesNotExist()
        onNodeWithContentDescription(MODEL_MENU).performScrollToNode(androidx.compose.ui.test.hasText("modell-40"))
        onNodeWithText("modell-40").assertIsDisplayed()
        onNodeWithText("modell-01").assertDoesNotExist()
        onNodeWithText("modell-40").performClick()
        waitForIdle()
        assertEquals("modell-40", c.model.value!!.id)
    }

    /** Gruppen-Überschriften im Modell-Dropdown: farbiger Bauhaus-Balken je Gruppe (zyklisch aus der Palette), volle Breite. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun modelGroupHeadersHaveBauhausBars() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val b = BauhausLight
        // zyklisch aus der aktiven Palette, unabhängig vom Gruppennamen
        assertEquals(listOf(b.red, b.blue, b.yellow, b.red, b.blue, b.yellow), (0..5).map { groupAccent(it, b) })
        val nordic = Palette.NORDIC.applyTo(b, dark = false)
        assertEquals(listOf(Palette.NORDIC.primary, Palette.NORDIC.secondary, Palette.NORDIC.tertiary, Palette.NORDIC.primary), (0..3).map { groupAccent(it, nordic) })
        val c = claudia()
        val ms = listOf(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"), LlmModel(Provider("CLAUDE_CLI", "Claude CLI (Abo)", "/usr/bin/claude", cli = CliSpec(listOf("/usr/bin/claude"))), "claude-sonnet", free = false),
            LlmModel(Provider("groq", "Groq", "https://g.example/v1"), "llama-3.3-70b"),
            LlmModel(Provider("ovh", "OVH", "https://o.example/v1"), "Qwen3-32B", anonymous = true),
            LlmModel(Provider("cohere", "Cohere", "https://c.example/v1"), "command-r7b", tools = false))
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = ms
        c.selectModel(ms.first())
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        // zweistufig: je Anbieter eine Gruppe (Anbieter-Dropdown → Modell-Menü zeigt nur dessen Modelle)
        val headers = listOf("LOKAL" to "OLLAMA", "CLAUDE CLI (ABO)" to "CLAUDE_CLI", "KOSTENLOS MIT KEY · TOOLS & CODING" to "groq",
            "ANONYM · OHNE ANMELDUNG" to "ovh", "WEITERE KOSTENLOSE" to "cohere")
        var lastTop = 0.dp
        headers.forEach { (h, prov) ->
            c.setModelMenu(false); c.pickProvider(prov); waitForIdle()
            onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
            val menu = onNodeWithContentDescription(MODEL_MENU).getBoundsInRoot()
            onNodeWithContentDescription(MODEL_MENU).performScrollToNode(androidx.compose.ui.test.hasContentDescription("${MODEL_GROUP_HEADER} $h"))
            val r = onNodeWithContentDescription("${MODEL_GROUP_HEADER} $h").assertIsDisplayed().getBoundsInRoot()
            assertTrue("$h über die volle Breite: $r / $menu", r.right - r.left > menu.right - menu.left - 20.dp)
            assertTrue("$h im Menü", r.top >= menu.top); lastTop = r.top
        }
        // Bild zur Sichtprüfung (build/ wird nie ausgeliefert)
        java.io.File("build/test-shots").mkdirs()
        val roots = onAllNodes(androidx.compose.ui.test.isRoot())
        javax.imageio.ImageIO.write(roots[1].captureToImage().toAwtImage(), "png", java.io.File("build/test-shots/model-menu-groups.png"))
    }

    /** „Kein LLM gefunden“ steht einmal im Gespräch – nicht bei jeder Suche erneut. */
    @Test fun noLlmNoteOnlyOnce() {
        val c = claudia()
        kotlinx.coroutines.runBlocking { c.discoverModels(); c.discoverModels() }
        assertEquals(1, c.history.events.value.count { it.kind == HistoryEvent.Kind.SYSTEM && it.text.startsWith("Kein LLM gefunden") })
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
        onNodeWithContentDescription(CLEAR_CHAT).performClick()
        waitForIdle()
        onNodeWithContentDescription(CHAT_BANNER).assertExists()
        onNodeWithText("Erste Frage").assertDoesNotExist()
        assertTrue(c.history.events.value.any { it.text == "Erste Frage" })   // Verlauf (MCP) bleibt erhalten
    }
}
