package app.claudia

import androidx.compose.ui.test.ComposeUiTest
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

/** v0.9.24: Nicht wählbare Modelle im Klon-Modus nur gedimmt (ohne Zusatztext); Filter „Nur wählbare“ blendet sie aus. */
class Release0924Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val groq = Provider("groq", "Groq", "https://g.example/v1")
    private val active = LlmModel(groq, "blind-70b")
    private val other = LlmModel(groq, "seeing-8b", vision = true)
    private val unknown = LlmModel(groq, "unknown-8b")
    private val cli = LlmModel(Provider("CLI", "Probe CLI", "/usr/bin/probe", cli = CliSpec(listOf("/usr/bin/probe"))), "probe-cli")
    private val ollama = LlmModel(Provider.OLLAMA, "llama3:8b")
    private val blocked = listOf(unknown, cli, ollama)
    private val token = "cd".repeat(32)

    @Test fun versionIs0924() {
        assertEquals("1.6.0", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"1.6.0\""))
        assertEquals("# CLAUDiA v1.6.0", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 1.6.0"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"1.6.0\""))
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
    @Test fun blockedModelsAreOnlyDimmedWithoutAnyExtraText() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val ctrl = motherFor(cloneWith(listOf(active, other)), listOf(active, other) + blocked, Config(tmp.newFolder()))
        openCloneMenu(ctrl)
        blocked.forEach { onNodeWithContentDescription(MODEL_ITEM + it.key).assertIsNotEnabled() }
        listOf("nicht gemeldet", "nur auf diesem Rechner", "nicht verfügbar", "nur lokal").forEach {
            assertTrue(it, onAllNodes(hasText(it, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        }
        // ein Klick auf einen ausgegrauten Eintrag tut nichts: das Menü bleibt offen
        onNodeWithContentDescription(MODEL_ITEM + unknown.key).performClick(); waitForIdle()
        assertTrue(ctrl.modelMenu.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun onlySelectableHidesBlockedModelsAndShowsThemDimmedAgain() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val dir = tmp.newFolder()
        val ctrl = motherFor(cloneWith(listOf(active, other)), listOf(active, other) + blocked, Config(dir))
        openCloneMenu(ctrl)
        onNodeWithContentDescription(CLONE_ONLY_USABLE).assertIsNotSelected().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_ONLY_USABLE).assertIsSelected()
        blocked.forEach { assertFalse(it.id, has(MODEL_ITEM + it.key)) }
        onNodeWithContentDescription(MODEL_ITEM + active.key).assertIsEnabled()
        onNodeWithContentDescription(MODEL_ITEM + other.key).assertIsEnabled()
        // gemerkt: auch eine neu gelesene Konfiguration kennt den Zustand
        assertEquals("on", Config(dir)["clone_only_usable"])
        // nach dem Schließen und erneuten Öffnen weiterhin aktiv
        ctrl.setModelMenu(false); waitForIdle()
        onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
        waitUntil(5000) { has(CLONE_ONLY_USABLE) }
        onNodeWithContentDescription(CLONE_ONLY_USABLE).assertIsSelected()
        assertFalse(has(MODEL_ITEM + unknown.key))
        // abgeschaltet stehen sie wieder ausgegraut da
        onNodeWithContentDescription(CLONE_ONLY_USABLE).performClick(); waitForIdle()
        blocked.forEach { onNodeWithContentDescription(MODEL_ITEM + it.key).assertIsNotEnabled() }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun rememberedFilterDoesNotTouchTheNormalSelection() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val ctrl = motherFor(cloneWith(listOf(active)), listOf(active) + blocked, Config(tmp.newFolder()))
        ctrl.toggleCloneOnlyUsable()
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
        waitUntil(5000) { has(MODEL_ITEM + ollama.key) }
        // Normalmodus: das Menü zeigt alle Anbieter – alle Einträge wählbar, der Klon-Filter fehlt
        onNodeWithContentDescription(MODEL_ITEM + ollama.key).assertIsEnabled()
        onNodeWithContentDescription(MODEL_ITEM + unknown.key).assertIsEnabled()
        assertFalse(has(CLONE_ONLY_USABLE))
    }
}
