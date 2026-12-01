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
import app.claudia.ui.NEW_CHAT
import app.claudia.ui.Palette
import app.claudia.ui.REFRESH_MODELS
import app.claudia.ui.TOP_BAR
import app.claudia.ui.onColor
import app.claudia.ui.topBarColor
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

    @Test fun topBarUsesPalettePrimaryWithWhiteText() {
        assertEquals(BauhausLight.red, topBarColor(BauhausLight))                         // Bauhaus-Rot trägt weiße Schrift unverändert
        assertEquals(Color.White, onColor(topBarColor(BauhausLight)))
        assertEquals(Color.White, onColor(topBarColor(BauhausDark)))                       // aufgehelltes Dunkel-Rot wird abgedunkelt
        val nordic = Palette.NORDIC.applyTo(BauhausLight, dark = false)
        assertTrue(topBarColor(nordic).luminance() <= nordic.red.luminance())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun headerFieldMenuAndCards() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        // Kopfleiste vollflächig in Bauhaus-Rot
        val px = onNodeWithContentDescription(TOP_BAR).captureToImage().toPixelMap()
        assertEquals(BauhausLight.red.copy(alpha = 1f).value, px[px.width / 2 + 200, 4].copy(alpha = 1f).value)
        // kompakte Modell-Auswahl, daneben Neuer Chat und Hilfe
        val field = onNodeWithContentDescription(MODEL_FIELD).getBoundsInRoot()
        val w = field.right - field.left
        assertTrue("Breite $w", w >= MODEL_FIELD_MIN - 1.dp && w <= MODEL_FIELD_MAX + 1.dp)
        listOf(REFRESH_MODELS, NEW_CHAT, HELP_BUTTON).forEach { onNodeWithContentDescription(it).assertIsDisplayed() }
        assertTrue(onNodeWithContentDescription(NEW_CHAT).getBoundsInRoot().left > field.right)
        onNodeWithText("? Hilfe / Handbuch").assertExists()
        // Neuer Chat beginnt ein neues Gespräch
        val before = c.chatFrom.value
        onNodeWithContentDescription(NEW_CHAT).performClick(); waitForIdle()
        assertTrue(c.chatFrom.value > before)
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
}
