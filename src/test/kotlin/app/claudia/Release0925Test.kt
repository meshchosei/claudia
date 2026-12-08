package app.claudia

import androidx.compose.ui.input.key.Key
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

/** v0.9.25: Filter der Modell-Auswahl als quadratischer Icon-Schalter mit Tooltip; Umschalten auch per Alt+W. */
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

    @Test fun versionIs0925() {
        assertEquals("0.9.25", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.25\""))
        assertEquals("# CLAUDiA v0.9.25", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.25"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.25\""))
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
    @Test fun altWDoesNothingOutsideCloneMode() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val ctrl = motherFor(cloneWith(listOf(active)), listOf(active) + blocked, Config(tmp.newFolder()))
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
        waitUntil(5000) { has(MODEL_ITEM + ollama.key) }
        altW()
        assertFalse(ctrl.cloneOnlyUsable.value)
    }
}
