package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.RouterSlot
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MODEL_ITEM
import app.claudia.ui.MODEL_SLOT
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v0.9.21: Die Kopfzeile zeigt bei aktivem Lokal-Router das Router-Ziel statt eines alten Einzelmodells des Tabs. */
class Release0921Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val groq = Provider("groq", "Groq", "https://g.example/v1")
    private val old = LlmModel(groq, "auto")
    private val a = LlmModel(groq, "alpha-70b")
    private val bModel = LlmModel(groq, "beta-8b")
    private val c = LlmModel(groq, "gamma-32b")
    /** Modelle, an die tatsächlich Anfragen gingen. */
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun claudia(): Claudia = Claudia(Config(tmp.newFolder()), FakeHttp(),
        object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                asked += model.id; return ChatReply("ok", emptyList())
            }
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) },
        scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder()).also { app ->
        apps += app; app.setWorkspace(tmp.newFolder())
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(app) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(old, a, bModel, c)
        app.selectModel(old)
    }

    private fun ask(app: Claudia) {
        assertTrue(app.send("Hallo"))
        val end = System.currentTimeMillis() + 10_000
        while (app.busy.value) { assertTrue("Zeitüberschreitung", System.currentTimeMillis() < end); Thread.sleep(20) }
    }

    @Test fun versionIs0921() {
        assertEquals("0.9.26", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.26\""))
        assertEquals("# CLAUDiA v0.9.26", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.26"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.26\""))
    }

    @Test fun headerFollowsStageOneElseFirstFilledStage() {
        val app = claudia()
        app.toggleRouterSlot(RouterSlot.GENERAL, a.key)
        assertEquals("Router aus: Modell des Tabs", old, app.headerModel())
        app.setRouterEnabled(true)                                             // ohne selectModel: das Tab-Modell bleibt „auto“
        assertEquals(a, app.headerModel())
        app.toggleRouterSlot(RouterSlot.GENERAL, bModel.key)
        assertEquals(bModel, app.headerModel())
        app.toggleRouterSlot(RouterSlot.ESCALATION, c.key); app.toggleRouterSlot(RouterSlot.CODING, a.key)
        app.toggleRouterSlot(RouterSlot.GENERAL, bModel.key)                   // Stufe 1 leer → Stufe 2
        assertEquals(a, app.headerModel())
        app.toggleRouterSlot(RouterSlot.CODING, a.key)                         // Stufe 2 leer → Stufe 3
        assertEquals(c, app.headerModel())
        app.setRouterEnabled(false)
        assertEquals(old, app.headerModel())
    }

    @Test fun requestUsesShownTargetWhenStageOneIsEmpty() {
        val app = claudia()
        app.toggleRouterSlot(RouterSlot.CODING, bModel.key)
        app.setRouterEnabled(true)
        assertEquals(bModel, app.headerModel())
        ask(app)
        assertEquals(listOf(bModel.id), asked.toList())
        assertEquals(bModel, app.routedModel.value)
        app.toggleRouterSlot(RouterSlot.GENERAL, c.key)                        // Änderung der Stufen verwirft den alten Schritt
        assertEquals(null, app.routedModel.value)
        assertEquals(c, app.headerModel())
        app.setRouterEnabled(false)
        ask(app)
        assertEquals(old.id, asked.last())
        assertEquals(null, app.routedModel.value)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun headerTextUpdatesLiveWhenAStageIsClicked() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val app = claudia()
        app.toggleRouterSlot(RouterSlot.GENERAL, a.key)
        app.setRouterEnabled(true)
        setContent { ClaudiaTheme(false) { ClaudiaApp(app, "LIGHT", {}, { null }) } }
        waitForIdle()
        fun header(id: String) = onNodeWithText("Lokal-Router → $id  ·", substring = true).assertExists()
        header(a.id)
        app.setModelMenu(true); waitForIdle()
        fun stage(n: Int, m: LlmModel) {
            // die Schalter bleiben nach dem Klick offen; erst die nächste Zeile braucht wieder einen Rechtsklick
            onNodeWithContentDescription(MODEL_ITEM + m.key, useUnmergedTree = true).performMouseInput { rightClick() }; waitForIdle()
            onNodeWithContentDescription(MODEL_SLOT + "$n " + m.key).performClick(); waitForIdle()
        }
        stage(1, bModel); header(bModel.id)
        stage(3, c); header(bModel.id)                                         // Stufe 1 bleibt maßgeblich
        stage(2, a); header(bModel.id)
        app.toggleRouterSlot(RouterSlot.GENERAL, bModel.key); waitForIdle()    // Stufe 1 leer → Stufe 2
        header(a.id)
        app.toggleRouterSlot(RouterSlot.CODING, a.key); waitForIdle()          // → Stufe 3
        header(c.id)
    }
}
