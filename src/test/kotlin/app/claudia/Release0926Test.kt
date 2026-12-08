package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.i18n.tr
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MODEL_FIELD
import app.claudia.ui.MODEL_FIELD_TIP
import app.claudia.ui.MODEL_ITEM
import app.claudia.ui.MODEL_MARKED
import app.claudia.ui.MODEL_SEARCH
import app.claudia.ui.ModelGroups
import app.claudia.ui.Shortcut
import app.claudia.ui.filterModels
import app.claudia.ui.handleShortcut
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import app.claudia.ui.BauhausDark
import app.claudia.ui.BauhausLight
import app.claudia.ui.FILTER_OFF_ALPHA
import app.claudia.ui.filterTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v0.9.26: schlichtes Augen-Symbol als Filter, Modell-Auswahl mit Alt+M und vollständiger Tastaturnavigation. */
@OptIn(ExperimentalTestApi::class)
class Release0926Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldLang = I18n.lang
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } }; I18n.lang = oldLang }

    private val groq = Provider("groq", "Groq", "https://g.example/v1")
    private val many = (10 until 50).map { LlmModel(groq, "model-$it") }

    private fun claudia(models: List<LlmModel> = many): Claudia {
        val c = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it }
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = models
        return c
    }

    private fun ComposeUiTest.start(c: Claudia) {
        I18n.lang = Lang.DE
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
    }

    private fun ComposeUiTest.open(c: Claudia) {
        c.setModelMenu(true); waitForIdle()
        // das Suchfeld holt sich den Fokus kurz nach dem Öffnen
        waitUntil(5000) { runCatching { onNodeWithContentDescription(MODEL_SEARCH).assertIsFocused() }.isSuccess }
    }

    private fun ComposeUiTest.press(key: Key) {
        onNodeWithContentDescription(MODEL_SEARCH).performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun ComposeUiTest.marked(): String? = onAllNodes(SemanticsMatcher("markiert") { n ->
        n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(MODEL_MARKED) }
    }, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
        ?.config?.get(SemanticsProperties.ContentDescription)?.first { it.startsWith(MODEL_MARKED) }?.removePrefix(MODEL_MARKED)

    /** Reihenfolge der Einträge, wie das Menü sie zeigt. */
    private fun order(c: Claudia) = ModelGroups(c.models.value, first = c.model.value?.key).flatMap { it.second }.map { it.key }

    @Test fun altMTogglesTheModelPicker() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        start(c)
        assertTrue(handleShortcut(c, Key.M, alt = true)); waitForIdle()
        assertTrue(c.modelMenu.value)
        onNodeWithContentDescription(MODEL_SEARCH).assertExists()
        // im offenen Menü (eigenes Popup) schließt dieselbe Taste wieder
        waitUntil(5000) { runCatching { onNodeWithContentDescription(MODEL_SEARCH).assertIsFocused() }.isSuccess }
        onNodeWithContentDescription(MODEL_SEARCH).performKeyInput { keyDown(Key.AltLeft); pressKey(Key.M); keyUp(Key.AltLeft) }
        waitForIdle()
        assertFalse(c.modelMenu.value)
        assertTrue(handleShortcut(c, Key.M, alt = true)); assertTrue(handleShortcut(c, Key.M, alt = true))
        assertFalse(c.modelMenu.value)
    }

    @Test fun tooltipAndHelpNameAltM() = runDesktopComposeUiTest(width = 1360, height = 860) {
        start(claudia())
        onNodeWithContentDescription(MODEL_FIELD).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(600)
        waitUntil(5000) { onAllNodes(hasText("Modell-Auswahl (Alt+M)"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(Help.SHORTCUTS.any { it.key == "Alt+M" })
        assertTrue("`Alt+M`" in File("HANDBUCH.md").readText())
        I18n.lang = Lang.EN
        assertEquals("Model picker (Alt+M)", tr(MODEL_FIELD_TIP))
        Shortcut.entries.filter { it.name.startsWith("MODEL_") }.forEach { assertNotEquals(it.action, tr(it.action)) }
    }

    @Test fun arrowsPageHomeEndAndEnterNavigate() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        start(c); c.selectModel(many[0]); open(c)
        val keys = order(c)
        assertNull(marked())
        press(Key.DirectionDown); assertEquals(keys[1], marked())
        press(Key.DirectionDown); assertEquals(keys[2], marked())
        press(Key.DirectionUp); assertEquals(keys[1], marked())
        press(Key.PageDown)
        val page = keys.indexOf(marked()) - 1
        assertTrue("Seitensprung: $page", page > 1)
        onNodeWithContentDescription(MODEL_ITEM + marked()).assertIsDisplayed()
        press(Key.PageUp); assertTrue(keys.indexOf(marked()) < 1 + page)
        press(Key.MoveEnd); assertEquals(keys.last(), marked())
        onNodeWithContentDescription(MODEL_ITEM + keys.last()).assertIsDisplayed()
        press(Key.DirectionDown); assertEquals(keys.last(), marked())
        press(Key.MoveHome); assertEquals(keys.first(), marked())
        onNodeWithContentDescription(MODEL_ITEM + keys.first()).assertIsDisplayed()
        press(Key.DirectionUp); assertEquals(keys.first(), marked())
        repeat(15) { press(Key.DirectionDown) }
        assertEquals(keys[15], marked())
        onNodeWithContentDescription(MODEL_ITEM + keys[15]).assertIsDisplayed()
        press(Key.Enter)
        assertFalse(c.modelMenu.value)
        assertEquals(keys[15], c.model.value?.key)
    }

    @Test fun enterTakesFirstSearchHitAndEscapeCloses() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        start(c); c.selectModel(many[0]); open(c)
        press(Key.DirectionDown); press(Key.Escape)
        assertFalse(c.modelMenu.value)
        assertEquals(many[0].key, c.model.value?.key)
        open(c)
        assertNull(marked())
        onNodeWithContentDescription(MODEL_SEARCH).performTextInput("model-3")
        waitForIdle()
        val hits = ModelGroups(filterModels(c.models.value, "model-3"), first = many[0].key).flatMap { it.second }.map { it.key }
        assertEquals(hits.first(), marked())
        // Pos1/Ende gehören hier noch dem Suchtext, nach den Pfeilen der Liste
        press(Key.MoveEnd); assertEquals(hits.first(), marked())
        press(Key.DirectionDown); press(Key.MoveEnd); assertEquals(hits.last(), marked())
        press(Key.MoveHome); press(Key.Enter)
        assertEquals(hits.first(), c.model.value?.key)
    }

    @Test fun escapeClosesThePickerBeforeAnyOverlay() {
        val c = claudia()
        c.openSettings(); c.setModelMenu(true)
        assertTrue(handleShortcut(c, Key.Escape))
        assertFalse(c.modelMenu.value)
        assertTrue(c.settings.value != null)
    }

    @Test fun versionIs0926() {
        assertEquals("0.9.26", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.26\""))
        assertEquals("# CLAUDiA v0.9.26", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.26"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.26\""))
    }

    @Test fun activeUsesForegroundAndInactiveIsDimmed() {
        listOf(BauhausLight, BauhausDark).forEach { b ->
            assertEquals(b.ink, filterTint(b, true))
            assertEquals(b.muted.copy(alpha = FILTER_OFF_ALPHA), filterTint(b, false))
        }
    }
}
