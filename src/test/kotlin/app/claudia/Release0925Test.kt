package app.claudia

import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.ui.ICON_BUTTON_SIZE
import app.claudia.ui.MODEL_SEARCH
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import app.claudia.ui.MODEL_MARKED
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.CliSpec
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.peer.CloneList
import app.claudia.peer.MotherLock
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.ui.CLONE_ONLY_USABLE
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MODEL_FIELD
import app.claudia.ui.MODEL_ITEM
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Filter der Modell-Auswahl (seit v0.9.25): Icon-Schalter mit Tooltip, Umschalten auch per Alt+W; seit v0.9.26 ohne Farbfläche. */
class Release0925Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldLang = I18n.lang
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } }; I18n.lang = oldLang }

    private val groq = Provider("groq", "Groq", "https://g.example/v1")
    private val active = LlmModel(groq, "blind-70b")
    private val other = LlmModel(groq, "seeing-8b", vision = true)
    private val unknown = LlmModel(groq, "unknown-8b")
    private val cli = LlmModel(Provider("CLI", "Probe CLI", "/usr/bin/probe", cli = CliSpec(listOf("/usr/bin/probe"))), "probe-cli")
    private val ollama = LlmModel(Provider.OLLAMA, "llama3:8b")
    private val blocked = listOf(unknown, cli, ollama)
    private val token = "cd".repeat(32)

    /** Kein Kasten: Ecken und Rand des Schalters zeigen an wie aus nur den Hintergrund, das Symbol ändert nur die Farbe. */
    @OptIn(ExperimentalTestApi::class)
    @Test fun toggleHasNoColouredBoxOrFrame() = runDesktopComposeUiTest(width = 1360, height = 860) {
        I18n.lang = Lang.DE
        openCloneMenu(mother())
        fun pixels() = onNodeWithContentDescription(CLONE_ONLY_USABLE).captureToImage().toPixelMap()
        // Klick per Semantik, damit kein Mauszeiger über dem Schalter die Aufnahme verfälscht
        fun toggle() { onNodeWithContentDescription(CLONE_ONLY_USABLE).performSemanticsAction(SemanticsActions.OnClick); waitForIdle() }
        val off = pixels()
        toggle(); onNodeWithContentDescription(CLONE_ONLY_USABLE).assertIsSelected()
        val on = pixels()
        val background = off[0, 0]
        listOf(off, on).forEach { p ->
            // äußerer Ring (Rahmen-Position) und die Fläche um das 20-dp-Symbol
            listOf(0, 4).forEach { inset ->
                for (i in inset until p.width - inset) {
                    assertEquals(background, p[i, inset]); assertEquals(background, p[i, p.height - 1 - inset])
                    assertEquals(background, p[inset, i]); assertEquals(background, p[p.width - 1 - inset, i])
                }
            }
        }
        fun contrast(p: PixelMap) = (0 until p.width).maxOf { x -> (0 until p.height).maxOf { y -> kotlin.math.abs(p[x, y].luminance() - background.luminance()) } }
        assertTrue("aus ist blasser als an", contrast(off) > 0f && contrast(off) < contrast(on))
    }

    private fun cloneWith(models: List<LlmModel>): Claudia {
        val c = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock(token),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) },
            llmOverride = object : ChatBackend {
                override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("OK", emptyList())
            }).also { apps += it }
        assertTrue(c.startServer())
        setModels(c, models); c.selectModel(active)
        return c
    }

    private fun motherFor(clone: Claudia, models: List<LlmModel>, config: Config): Claudia {
        val ctrl = Claudia(config, JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            motherLock = MotherLock(File(tmp.newFolder(), "m.lock")),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }).also { apps += it }
        setModels(ctrl, models)
        ctrl.secureClones.add(SecureClone("x", token, 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, token, "claudia-clone-x (SSH-Tunnel)"))
        runBlocking { ctrl.peers.refresh() }
        return ctrl
    }

    private fun setModels(app: Claudia, models: List<LlmModel>) {
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(app) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = models
    }

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.has(desc: String) = runCatching { onNodeWithContentDescription(desc).assertExists() }.isSuccess

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.openCloneMenu(ctrl: Claudia) {
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        waitUntil(10_000) { runCatching { onNodeWithText("→  " + active.id, substring = true, useUnmergedTree = true).assertExists() }.isSuccess }
        onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
        waitUntil(5000) { has(MODEL_ITEM + other.key) }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.shows(text: String) = onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.altW() {
        onNodeWithContentDescription(MODEL_SEARCH).performKeyInput { keyDown(Key.AltLeft); pressKey(Key.W); keyUp(Key.AltLeft) }
        waitForIdle()
    }

    private fun mother() = motherFor(cloneWith(listOf(active, other)), listOf(active, other) + blocked, Config(tmp.newFolder()))

    @OptIn(ExperimentalTestApi::class)
    @Test fun filterIsACompactSquareIconButtonWithoutLongText() = runDesktopComposeUiTest(width = 1360, height = 860) {
        I18n.lang = Lang.DE
        openCloneMenu(mother())
        onNodeWithContentDescription(CLONE_ONLY_USABLE).assertWidthIsEqualTo(ICON_BUTTON_SIZE).assertHeightIsEqualTo(ICON_BUTTON_SIZE)
        assertEquals(38.dp, ICON_BUTTON_SIZE)
        assertFalse(shows("Nur wählbare"))
    }

    @OptIn(ExperimentalTestApi::class)
    private fun tooltip(lang: Lang, text: String) = runDesktopComposeUiTest(width = 1360, height = 860) {
        I18n.lang = lang
        openCloneMenu(mother())
        assertFalse(shows(text))
        onNodeWithContentDescription(CLONE_ONLY_USABLE).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(600)
        waitUntil(5000) { shows(text) }
    }

    @Test fun tooltipNamesFilterAndShortcutInGerman() { tooltip(Lang.DE, "Nur wählbare Modelle anzeigen (Alt+W)") }

    @Test fun tooltipNamesFilterAndShortcutInEnglish() { tooltip(Lang.EN, "Show usable models only (Alt+W)") }

    @OptIn(ExperimentalTestApi::class)
    @Test fun filterTogglesByClickAndByAltW() = runDesktopComposeUiTest(width = 1360, height = 860) {
        I18n.lang = Lang.DE
        val ctrl = mother()
        openCloneMenu(ctrl)
        onNodeWithContentDescription(CLONE_ONLY_USABLE).assertIsNotSelected().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_ONLY_USABLE).assertIsSelected()
        blocked.forEach { assertFalse(it.id, has(MODEL_ITEM + it.key)) }
        // auch nach dem Klick auf den Schalter greift die Taste
        altW()
        onNodeWithContentDescription(CLONE_ONLY_USABLE).assertIsNotSelected()
        blocked.forEach { onNodeWithContentDescription(MODEL_ITEM + it.key).assertIsNotEnabled() }
        altW()
        onNodeWithContentDescription(CLONE_ONLY_USABLE).assertIsSelected()
        blocked.forEach { assertFalse(it.id, has(MODEL_ITEM + it.key)) }
        // das Kürzel landet nicht im Suchfeld, das Menü bleibt offen
        assertTrue(shows("Modell oder Anbieter suchen …"))
        assertTrue(ctrl.modelMenu.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun keyboardNavigationSkipsBlockedModelsInCloneMode() = runDesktopComposeUiTest(width = 1360, height = 860) {
        I18n.lang = Lang.DE
        val ctrl = mother()
        openCloneMenu(ctrl)
        waitUntil(5000) { runCatching { onNodeWithContentDescription(MODEL_SEARCH).assertIsFocused() }.isSuccess }
        val seen = mutableSetOf<String>()
        fun press(key: Key) {
            onNodeWithContentDescription(MODEL_SEARCH).performKeyInput { pressKey(key) }
            waitForIdle()
            listOf(active, other, unknown, cli, ollama).filter { has(MODEL_MARKED + it.key) }.forEach { seen += it.key }
        }
        press(Key.MoveHome); press(Key.DirectionDown); press(Key.DirectionDown); press(Key.PageDown); press(Key.MoveEnd); press(Key.DirectionUp)
        assertEquals(setOf(active.key, other.key), seen)
        assertTrue(ctrl.modelMenu.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun altWDoesNothingOutsideCloneMode() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val ctrl = motherFor(cloneWith(listOf(active)), listOf(active) + blocked, Config(tmp.newFolder()))
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
        waitUntil(5000) { has(MODEL_ITEM + ollama.key) }
        altW()
        assertFalse(ctrl.cloneOnlyUsable.value)
    }
}
