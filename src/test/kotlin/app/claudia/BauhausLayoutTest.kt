package app.claudia

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.BauhausLight
import app.claudia.ui.BauhausDark
import app.claudia.ui.CARD_BAR
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.HELP_BUTTON
import app.claudia.ui.MODEL_FIELD
import app.claudia.ui.MODEL_FIELD_MAX
import app.claudia.ui.MODEL_FIELD_MIN
import app.claudia.ui.MODEL_ITEM
import app.claudia.ui.MODEL_MENU
import app.claudia.ui.MODEL_MENU_MIN_WIDTH
import app.claudia.ui.TOP_BAR_ACCENT
import app.claudia.ui.Palette
import app.claudia.ui.REFRESH_MODELS
import app.claudia.ui.TOP_BAR
import app.claudia.ui.onColor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Einheitliche Bauhaus-Karten mit voller Titelleiste, farbige Kopfleiste, kompakte Modell-Auswahl und zweizeiliges Modell-Menü. */
class BauhausLayoutTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val longId = "Qwen/Qwen3-Coder-480B-A35B-Instruct-FP8-sehr-langer-modellname-mit-varianten-und-quantisierung"

    private fun claudia(): Claudia {
        val c = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
        val ms = listOf(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"),
            LlmModel(Provider("hugging-face", "Hugging Face", "https://router.huggingface.co/v1"), longId, contextLength = 262144),
            LlmModel(Provider("ovh", "OVHcloud AI Endpoints", "https://o.example/v1"), "Qwen3-32B", anonymous = true, vision = true, contextLength = 32000))
        val f = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (f.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = ms
        c.selectModel(ms[0])
        return c
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun headerFieldMenuAndCards() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        // Kopfleiste ruhig: neutrale Theme-Fläche (kein Rot), darunter feine Akzentlinie in Akzentfarbe
        val px = onNodeWithContentDescription(TOP_BAR).captureToImage().toPixelMap()
        val bg = px[px.width / 2 + 200, 4]
        assertTrue("neutral statt Rot: $bg", kotlin.math.abs(bg.red - bg.green) < 0.08f && kotlin.math.abs(bg.green - bg.blue) < 0.08f)
        val line = onNodeWithContentDescription(TOP_BAR_ACCENT).getBoundsInRoot()
        assertEquals(2.dp, line.bottom - line.top)
        val lp = onNodeWithContentDescription(TOP_BAR_ACCENT).captureToImage().toPixelMap()
        assertEquals(BauhausLight.blue.value, lp[lp.width / 2, 0].copy(alpha = 1f).value)
        // kompakte Modell-Auswahl, rechts nur ↻ Modelle und ? Hilfe (kein doppelter „Neuer Chat“)
        val field = onNodeWithContentDescription(MODEL_FIELD).getBoundsInRoot()
        val w = field.right - field.left
        assertTrue("Breite $w", w >= MODEL_FIELD_MIN - 1.dp && w <= MODEL_FIELD_MAX + 1.dp)
        listOf(REFRESH_MODELS, HELP_BUTTON).forEach { onNodeWithContentDescription(it).assertIsDisplayed() }
        assertTrue(onNodeWithContentDescription(HELP_BUTTON).getBoundsInRoot().left > field.right)
        onNodeWithText("? Hilfe").assertExists()
        onNodeWithText("Neuer Chat").assertDoesNotExist()
        // Menü breit, Einträge zweizeilig, langer Name vollständig (umbrochen, nicht abgeschnitten)
        onNodeWithText("qwen2.5-coder:7b  ·", substring = true).performClick(); waitForIdle()
        val menu = onNodeWithContentDescription(MODEL_MENU).getBoundsInRoot()
        assertTrue("Menübreite ${menu.right - menu.left}", menu.right - menu.left >= MODEL_MENU_MIN_WIDTH - 12.dp)
        val long = onNodeWithText(longId).assertExists().fetchSemanticsNode()
        assertTrue("umbrochen statt abgeschnitten", long.layoutInfo.height > 30)
        assertTrue(!long.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }.toString().contains("…"))
        onNodeWithText("OVHcloud AI Endpoints · anonym", substring = true).assertExists()
        onNodeWithContentDescription(MODEL_ITEM + "ovh:Qwen3-32B").assertExists()
        onNodeWithText("Qwen3-32B").performClick(); waitForIdle()
        // Einstellungen: jede Karte mit voller farbiger Titelleiste
        c.openSettings(Claudia.SettingsPage.MCP); waitForIdle()
        fun bar(t: String) = assertTrue("Titelleiste $t", onAllNodes(androidx.compose.ui.test.hasContentDescription(CARD_BAR + t, substring = true)).fetchSemanticsNodes().isNotEmpty())
        listOf("EINSTELLUNGEN", "MCP-SERVER (EINGEHEND)", "MCP-SERVER (EXTERN)").forEach(::bar)
        c.openSettings(Claudia.SettingsPage.CLONES); waitForIdle()
        listOf("CLAUDiA-KLONE", "GEDÄCHTNIS", "SETUP UMZIEHEN").forEach(::bar)
        c.openSettings(Claudia.SettingsPage.SECURITY); waitForIdle()
        bar("FREIGABEN")
        c.closeSettings(); waitForIdle()
        // Cockpit nutzt dieselbe Leiste
        listOf("ARBEITSORDNER & GIT", "MCP-SERVER", "CLAUDiA-KLONE").forEach { onNodeWithContentDescription(CARD_BAR + it).assertExists() }
    }
    /** meshchōsei-Kartenkopf: neutrale Fläche, links 4-dp-Farbbalken; „Fertig“ bei kleinstem Fenster nie abgeschnitten; Icons; ruhiger Einstellungen-Knopf. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun stripeHeadersFittingOverlayIconsAndCalmSettingsButton() = runDesktopComposeUiTest(width = 1000, height = 640) {
        val c = claudia()
        setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, { null }) } }
        waitForIdle()
        // Kartenkopf: Balken 4 dp breit in Bauhaus-Farbe, Kopf daneben neutral (keine Vollfläche)
        val bar = onNodeWithContentDescription(CARD_BAR + "ARBEITSORDNER & GIT").captureToImage().toPixelMap()
        val stripe = bar[1, bar.height / 2]
        val head = bar[bar.width / 2, 2]
        assertTrue("Balken farbig: $stripe", stripe.luminance() > 0.15f && kotlin.math.abs(stripe.red - stripe.blue) > 0.15f)
        assertTrue("Kopf neutral dunkel: $head", head.luminance() < 0.1f)
        val widths = onAllNodes(androidx.compose.ui.test.hasContentDescription(app.claudia.ui.CARD_STRIPE_ID), useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.boundsInRoot.width / density.density }
        assertTrue("Balken 4 dp: $widths", widths.isNotEmpty() && widths.all { kotlin.math.abs(it - 4f) < 0.6f })
        val chatPx = onNodeWithContentDescription(CARD_BAR + "GESPRÄCH").captureToImage().toPixelMap()
        assertTrue("GESPRÄCH ohne Vollfläche", chatPx[chatPx.width / 2, 2].luminance() < 0.1f)
        // Einstellungen-Knopf: kein heller Block im Dunkelmodus
        val btn = onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).captureToImage().toPixelMap()
        assertTrue("ruhig dunkel", btn[btn.width / 2, 3].luminance() < 0.1f)
        onNodeWithText("Strg+,", useUnmergedTree = true).assertDoesNotExist()
        // Einstellungen bei 1000 × 640: Overlay links der Cockpit-Spalte, „Fertig“ vollständig sichtbar
        c.openSettings(); waitForIdle()
        val layer = onNodeWithContentDescription(app.claudia.ui.SETTINGS_LAYER).getBoundsInRoot()
        val done = onNodeWithContentDescription(app.claudia.ui.SETTINGS_DONE).assertIsDisplayed().getBoundsInRoot()
        val side = onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).getBoundsInRoot()
        assertTrue("Fertig im Overlay: $done / $layer", done.left >= layer.left && done.right <= layer.right && done.right - done.left > 40.dp)
        assertTrue("keine Überlappung mit dem Cockpit: $layer / $side", layer.right <= side.left)
        // farbige Icons vor den vier Kategorien
        Claudia.SettingsPage.entries.forEach { onNodeWithContentDescription(app.claudia.ui.SETTINGS_NAV_ICON + it.name).assertExists() }
        assertEquals(listOf(BauhausDark.blue, BauhausDark.yellow, BauhausDark.red, BauhausDark.green),
            Claudia.SettingsPage.entries.map { app.claudia.ui.settingsNavIcon(it, BauhausDark).second })
    }
    /** meshchōsei-Menü: zweizeilige Einträge mit Icon, dreifarbige Linie unten, Kachel-Fuß, ruhige Kontur-Knöpfe in Dialogen. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun meshchoseiMenuFooterTilesAndCalmDialogButtons() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, { null }) } }
        waitForIdle()
        // Fuß: quadratische Kacheln (26 dp), aktive markiert, darunter die dreifarbige Linie
        val tile = onNodeWithContentDescription("Design: Dunkel").getBoundsInRoot()
        assertEquals(26.dp, tile.right - tile.left); assertEquals(26.dp, tile.bottom - tile.top)
        onNodeWithContentDescription("Sprache: Deutsch").assertExists()
        val lines = { onAllNodes(androidx.compose.ui.test.hasContentDescription(app.claudia.ui.TRI_LINE)).fetchSemanticsNodes() }
        assertEquals(1, lines().size)
        val tri = lines().single().boundsInRoot
        assertTrue("Linie unter den Kacheln", tri.top / density.density >= tile.bottom.value)
        val px = onAllNodes(androidx.compose.ui.test.hasContentDescription(app.claudia.ui.TRI_LINE))[0].captureToImage().toPixelMap()
        assertEquals(listOf(BauhausDark.red, BauhausDark.yellow, BauhausDark.blue).map { it.value },
            listOf(px.width / 6, px.width / 2, px.width * 5 / 6).map { px[it, 1].copy(alpha = 1f).value })
        // Einstellungs-Menü: zweizeilig (Untertitel), aktiv hinterlegt; Linie unten in der Navigation
        c.openSettings(Claudia.SettingsPage.MCP); waitForIdle()
        onNodeWithText("Eingehender Server & externe Server").assertExists()
        onNodeWithText("Anbieter, Keys, Katalog, Erreichbarkeit").assertExists()
        assertEquals(2, lines().size)
        val nav = onNodeWithContentDescription(app.claudia.ui.SETTINGS_NAV_PREFIX + "MCP & Vernetzung").captureToImage().toPixelMap()
        val off = onNodeWithContentDescription(app.claudia.ui.SETTINGS_NAV_PREFIX + "Sicherheit").captureToImage().toPixelMap()
        assertTrue("aktiv hinterlegt", nav[nav.width - 4, 4].luminance() > off[off.width - 4, 4].luminance())
        assertEquals(0.15f, app.claudia.ui.NAV_ACTIVE_ALPHA)
        c.closeSettings(); waitForIdle()
        // Hilfe ebenso
        c.openHelp(); waitForIdle()
        onNodeWithText("Komplette Anleitung").assertExists(); onNodeWithText("Was die Schwester kann").assertExists()
        c.closeHelp(); waitForIdle()
        // Dialoge: Hauptaktion als Kontur-Knopf, keine Vollfläche (Mitte des Knopfes dunkel wie der Dialog)
        c.remotes.add(app.claudia.peer.RemoteInstance("127.0.0.1", 47950, "ab".repeat(32), "probe"))
        c.openSettings(Claudia.SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.CLONE_DELETE + "probe").performClick(); waitForIdle()
        val del = onNodeWithContentDescription(app.claudia.ui.CLONE_DELETE_CONFIRM).captureToImage().toPixelMap()
        assertTrue("keine rote Vollfläche", del[del.width / 2, 3].luminance() < 0.12f)
    }
}
