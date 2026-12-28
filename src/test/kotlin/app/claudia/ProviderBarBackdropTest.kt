package app.claudia

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ProviderPicker
import app.claudia.ui.ALL_PROVIDERS_DESC
import app.claudia.ui.BACKDROP_FILE
import app.claudia.ui.BACKDROP_SLIDER
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MODEL_FIELD
import app.claudia.ui.MODEL_ITEM
import app.claudia.ui.MODEL_MENU
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollTo
import app.claudia.ui.PREFS_MODEL_SCROLLBAR
import app.claudia.ui.PREFS_SAVE
import app.claudia.ui.PREFS_SCROLLBAR
import app.claudia.ui.PROVIDER_FIELD
import app.claudia.ui.PROVIDER_ITEM
import app.claudia.ui.loadBackdrop
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Anbieter-Auswahl („ALLE“, A–Z), sichtbare Leisten in den Tab-Einstellungen und `background.png`. */
@OptIn(ExperimentalTestApi::class)
class ProviderBarBackdropTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val names = listOf("xAI", "OpenRouter Gateway", "Anthropic", "Mistral La Plateforme", "DeepSeek",
        "Google Gemini", "Hugging Face", "OVHcloud AI Endpoints", "Cerebras Inference", "SambaNova Cloud")

    private fun claudia(providers: List<String> = names, configDir: File = tmp.newFolder()): Claudia {
        val c = Claudia(Config(configDir), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
        val ms = providers.mapIndexed { i, label -> LlmModel(Provider("p$i", label, "https://p$i.example.org/v1"), "modell-$i") }
        val f = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (f.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = ms
        c.selectModel(ms[0])
        return c
    }

    @Test fun providersSortAlphabeticallyIgnoringCase() {
        assertEquals(listOf("Anthropic", "DeepSeek", "ollama", "OpenRouter", "xAI"),
            ProviderPicker.alphabetical(listOf("xAI", "ollama", "OpenRouter", "DeepSeek", "Anthropic")) { it })
    }

    @Test fun providerFieldListsAllFirstThenProvidersFromAToZ() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        fun openProviders() { onNodeWithContentDescription(PROVIDER_FIELD).performClick(); waitForIdle() }
        fun top(desc: String) = onNodeWithContentDescription(PROVIDER_ITEM + desc).fetchSemanticsNode().positionInRoot.y
        openProviders()
        val sorted = names.indices.sortedBy { names[it].lowercase() }.map { "p$it" }
        val ys = (listOf(ALL_PROVIDERS_DESC) + sorted).map(::top)
        assertEquals(ys.sorted(), ys)
        assertEquals(ys.size, ys.distinct().size)
        // Standard ist „ALLE“
        onNodeWithContentDescription(PROVIDER_ITEM + ALL_PROVIDERS_DESC).assertIsSelected()
        onNodeWithContentDescription(PROVIDER_ITEM + "p2").performClick(); waitForIdle()
        c.setModelMenu(true); waitForIdle()
        onNodeWithContentDescription(MODEL_ITEM + "p2:modell-2").assertExists()
        onNodeWithContentDescription(MODEL_ITEM + "p0:modell-0").assertDoesNotExist()
        c.setModelMenu(false); waitForIdle()
        // „ALLE“ zeigt wieder alle Modelle und lässt das aktive Modell stehen
        openProviders()
        onNodeWithContentDescription(PROVIDER_ITEM + ALL_PROVIDERS_DESC).performClick(); waitForIdle()
        assertEquals("p2:modell-2", c.activeTab.value.model.value?.key)
        c.setModelMenu(true); waitForIdle()
        onNodeWithContentDescription(MODEL_ITEM + "p2:modell-2").assertExists()
        // die Liste baut nur sichtbare Zeilen auf: erst zum Eintrag rollen
        onNodeWithContentDescription(MODEL_MENU).performScrollToNode(hasContentDescription(MODEL_ITEM + "p0:modell-0"))
        onNodeWithContentDescription(MODEL_ITEM + "p0:modell-0").assertExists()
    }

    @Test fun providerMenuShowsScrollbarInSmallWindow() = runDesktopComposeUiTest(width = 1000, height = 360) {
        val c = claudia((1..14).map { "Anbieter %02d".format(it) })
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        onNodeWithContentDescription(PROVIDER_FIELD).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.PROVIDER_MENU_SCROLLBAR).assertIsDisplayed()
        onNodeWithContentDescription(PROVIDER_ITEM + "p13").performScrollTo().assertIsDisplayed()
    }

    @Test fun shortProviderMenuHasNoScrollbar() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia(listOf("Groq", "Ollama"))
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        onNodeWithContentDescription(PROVIDER_FIELD).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.PROVIDER_MENU_SCROLLBAR).assertDoesNotExist()
    }

    @Test fun tabSettingsShowScrollbarsInSmallWindowAndKeepButtons() = runDesktopComposeUiTest(width = 900, height = 460) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        c.openTabPrefs(c.activeTab.value.id); waitForIdle()
        onNodeWithContentDescription(PREFS_SCROLLBAR).assertExists()
        onNodeWithContentDescription(PREFS_MODEL_SCROLLBAR).assertExists()
        onNodeWithContentDescription(PREFS_SAVE).assertIsDisplayed()
    }

    @Test fun shortModelListHasNoScrollbar() = runDesktopComposeUiTest(width = 1600, height = 1000) {
        val c = claudia(listOf("Groq", "Ollama"))
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        c.openTabPrefs(c.activeTab.value.id); waitForIdle()
        onNodeWithContentDescription(PREFS_MODEL_SCROLLBAR).assertDoesNotExist()
    }

    // ---------------------------------------------------------------- Hintergrundbild

    private fun redPng(dir: File, size: Int) {
        val img = java.awt.image.BufferedImage(size, size, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.RED; g.fillRect(0, 0, size, size); g.dispose()
        javax.imageio.ImageIO.write(img, "png", File(dir, BACKDROP_FILE))
    }

    @Test fun bundledImageIsUsedUnlessTheUserProvidesOne() {
        val dir = tmp.newFolder()
        fun size() = loadBackdrop(dir)!!.let { it.width to it.height }
        assertEquals(1344 to 756, size())
        File(dir, BACKDROP_FILE).writeText("kein Bild")
        assertEquals(1344 to 756, size())
        redPng(dir, 8)
        assertEquals(8 to 8, size())
    }

    /** Rot-Überhang gegenüber Grün: neutrale Flächen ≈ 0, mit durchscheinendem rotem Bild deutlich darüber. */
    private fun tint(c: androidx.compose.ui.graphics.Color) = c.red - c.green

    @Test fun opacitySliderChangesBackdropLiveAndIsSaved() {
        val dir = tmp.newFolder()
        redPng(dir, 300)
        runDesktopComposeUiTest(width = 1400, height = 900) {
            val c = claudia(listOf("Ollama"), dir)
            assertEquals(70, c.backgroundOpacity.value)
            setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, {}) } }
            waitForIdle()
            fun corner() = onRoot().captureToImage().toPixelMap().let { tint(it[2, 897]) }
            val strong = corner()
            assertTrue("70 % deutlich sichtbar: $strong", strong > 0.4f)
            c.openSettings(Claudia.SettingsPage.INTERFACE); waitForIdle()
            onNodeWithContentDescription(BACKDROP_SLIDER).performSemanticsAction(SemanticsActions.SetProgress) { it(20f) }
            waitForIdle()
            assertEquals(20, c.backgroundOpacity.value)
            assertEquals(20, Config(dir).backgroundOpacity)
            c.closeSettings(); waitForIdle()
            assertTrue("schwächer nach dem Regeln: ${corner()}", corner() < strong / 2)
        }
    }

    @Test fun sliderIsShownForBundledImage() = runDesktopComposeUiTest(width = 1400, height = 900) {
        val c = claudia(listOf("Ollama"))
        assertEquals(70, c.backgroundOpacity.value)
        setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, {}) } }
        waitForIdle()
        c.openSettings(Claudia.SettingsPage.INTERFACE); waitForIdle()
        onNodeWithContentDescription(BACKDROP_SLIDER).assertExists()
    }

    private fun backdropPixels(width: Int, height: Int) {
        val dir = tmp.newFolder()
        redPng(dir, 300)
        runDesktopComposeUiTest(width = width, height = height) {
            val c = claudia(listOf("Ollama"), dir)
            setContent { ClaudiaTheme(true) { ClaudiaApp(c, "DARK", {}, {}) } }
            waitForIdle()
            val px = onRoot().captureToImage().toPixelMap()
            fun at(x: Int, fromBottom: Int) = tint(px[x, height - 1 - fromBottom])
            // Fensterecke (Arbeitsfläche) und Gesprächs-Kachel (neben Banner und Eingabe) tragen das Bild
            val side = app.claudia.ui.backdropSize(androidx.compose.ui.unit.IntSize(300, 300), androidx.compose.ui.unit.IntSize(width, height), 100).width
            listOf(at(2, 2), at(40, 110), at(side - 4, 4)).forEachIndexed { i, t ->
                assertTrue("Bild fehlt an Messpunkt $i: $t", t > 0.4f)
            }
            // passend zum Fenster skaliert: außerhalb bleibt die Grundfarbe
            assertTrue("rechts vom Bild: ${at(side + 4, 4)}", at(side + 4, 4) < 0.02f)
            assertTrue("über dem Bild: ${at(2, side + 4)}", at(2, side + 4) < 0.02f)
        }
    }

    @Test fun backgroundPngSitsBottomLeftScaledToTheWindow() {
        backdropPixels(1400, 900)
        backdropPixels(900, 640)
    }
}
