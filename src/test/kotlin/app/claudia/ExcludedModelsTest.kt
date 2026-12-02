package app.claudia

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.ExcludedModels
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MODEL_EXCLUDE
import app.claudia.ui.MODEL_ROW
import app.claudia.ui.ModelGroups
import app.claudia.ui.PROVIDER_EXPAND
import app.claudia.ui.SETTINGS_BUTTON
import app.claudia.ui.modelCountText
import app.claudia.ui.modelStatusBadges
import app.claudia.ui.providerModels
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

/** Einzelne LLMs ausschließen / wieder aktivieren: Datei, Dropdown, Ausweichmodell, aufklappbare Anbieter-Liste. */
class ExcludedModelsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    /** LLM7.io (anonym) liefert drei Modelle; ein Modell davon antwortet mit 429. */
    private val llm7 = JSONObject().put("data", JSONArray()
        .put(JSONObject().put("id", "alpha-coder").put("context_length", 131072).put("capabilities", JSONObject().put("tools", true).put("vision", false)))
        .put(JSONObject().put("id", "beta-chat").put("context_length", 32000).put("capabilities", JSONObject().put("tools", true).put("vision", true)))
        .put(JSONObject().put("id", "gamma-chat").put("capabilities", JSONObject().put("tools", true)))).toString()

    private val calls = mutableListOf<String>()

    private fun claudia(cfg: File = tmp.newFolder()): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("https://api.llm7.io/v1/models" to HttpResult(200, llm7)))
        return Claudia(Config(cfg), http, object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                calls += model.id
                if (model.id == "alpha-coder") throw LlmException("HTTP 429 rate limit", 429)
                return ChatReply("ok von ${model.id}", emptyList())
            }
        }, mcpPort = 0, discovery = { LlmDiscovery(http, home, env = emptyMap()) }, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder())
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun Claudia.m(id: String) = models.value.single { it.id == id }

    @Test fun storePersistsAndIgnoresComments() {
        val f = File(tmp.newFolder(), ExcludedModels.FILE_NAME)
        val s = ExcludedModels(f)
        assertTrue(s.set("groq:llama-3", true)); assertFalse("doppelt", s.set("groq:llama-3", true))
        s.set("OLLAMA:qwen2.5-coder:7b", true)
        assertTrue(f.readText().startsWith("#"))
        assertEquals(setOf("groq:llama-3", "OLLAMA:qwen2.5-coder:7b"), ExcludedModels(f).all())
        assertTrue(s.set("groq:llama-3", false))
        assertEquals(setOf("OLLAMA:qwen2.5-coder:7b"), ExcludedModels(f).all())
    }

    @Test fun excludedModelsLeaveTheDropdownAndComeBack() {
        val cfg = tmp.newFolder()
        val c = claudia(cfg)
        assertEquals(3, c.models.value.size)
        fun dropdown() = ModelGroups(c.models.value, c.down.value, c.excluded.value).flatMap { it.second }.map { it.id }
        assertTrue("beta-chat" in dropdown())
        c.setModelExcluded(c.m("beta-chat"), true)
        assertFalse("beta-chat" in dropdown())
        assertEquals(listOf("alpha-coder", "gamma-chat").sorted(), dropdown().sorted())
        assertTrue(File(cfg, "excluded_models.txt").readText().contains("llm7-io:beta-chat"))
        // auch nach einem Neustart ausgeschlossen – und nie Standardmodell
        c.shutdown()
        val again = claudia(cfg)
        assertEquals(setOf("llm7-io:beta-chat"), again.excluded.value)
        assertFalse(ModelGroups(again.models.value, again.down.value, again.excluded.value).flatMap { it.second }.any { it.id == "beta-chat" })
        // Bei der Erkennung bleibt das Modell in der Liste (für die Anbieter-Ansicht)
        assertTrue(again.models.value.any { it.id == "beta-chat" })
        again.setModelExcluded(again.m("beta-chat"), false)
        assertTrue(again.excluded.value.isEmpty())
        assertTrue("wieder da", ModelGroups(again.models.value, again.down.value, again.excluded.value).flatMap { it.second }.any { it.id == "beta-chat" })
        // ausgeschlossen & nicht erreichbar → gar nicht im Dropdown (auch nicht unter ★)
        assertTrue(ModelGroups(again.models.value, setOf("llm7-io:gamma-chat"), setOf("llm7-io:gamma-chat")).flatMap { it.second }.none { it.id == "gamma-chat" })
    }

    @Test fun excludedModelIsNeverAFallback() = runBlocking {
        val c = claudia()
        c.setModelExcluded(c.m("beta-chat"), true)
        calls.clear()
        val r = c.fallback.complete(c.m("alpha-coder"), listOf(JSONObject().put("role", "user").put("content", "hi")), JSONArray())
        assertEquals("ok von gamma-chat", r.content)
        assertFalse("ausgeschlossen, trotzdem versucht: $calls", "beta-chat" in calls)
        // wieder aktiviert → Ausweichmodell-Kandidat (erste Wahl nach Kontext-Reihenfolge bleibt frei)
        c.setModelExcluded(c.m("beta-chat"), false)
        c.setModelExcluded(c.m("gamma-chat"), true)
        calls.clear()
        assertEquals("ok von beta-chat", c.fallback.complete(c.m("alpha-coder"), listOf(JSONObject().put("role", "user").put("content", "hi")), JSONArray()).content)
        assertFalse("gamma-chat" in calls)
    }

    @Test fun groupingCountsAndBadges() {
        val c = claudia()
        val g = providerModels(c.models.value, listOf("llm7-io", "groq"))
        assertEquals(3, g.catalog["llm7-io"]!!.size)
        assertTrue(g.other.isEmpty())
        assertEquals("3 Modelle", modelCountText(3, 0))
        assertEquals("14 Modelle · 2 ausgeschlossen", modelCountText(14, 2))
        assertEquals("1 Modell", modelCountText(1, 0))
        assertEquals(listOf("Tools", "128K", "Anonym"), modelStatusBadges(c.m("alpha-coder"), down = false))
        assertEquals(listOf("Tools", "Vision", "32K", "★ Nicht erreichbar"), modelStatusBadges(c.m("beta-chat"), down = true))
    }

    private val selected = { v: Boolean -> SemanticsMatcher.expectValue(SemanticsProperties.Selected, v) }

    @OptIn(ExperimentalTestApi::class)
    @Test fun providerNameExpandsModelListWithToggle() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(SETTINGS_BUTTON).performClick(); waitForIdle()
        val header = onNodeWithContentDescription(PROVIDER_EXPAND + "llm7-io")
        header.performScrollTo().assert(selected(false)).assert(hasText("3 Modelle", substring = true)).assert(hasText("▸ ", substring = true))
        onNodeWithContentDescription(MODEL_ROW + "llm7-io:beta-chat").assertDoesNotExist()
        header.performClick(); waitForIdle()
        header.assert(selected(true)).assert(hasText("▾ ", substring = true))
        onNodeWithContentDescription(MODEL_ROW + "llm7-io:beta-chat").performScrollTo()
            .assert(hasText("Vision")).assert(hasText("32K")).assert(hasText("Anonym"))
        onNodeWithContentDescription(app.claudia.ui.MODEL_PICK_ROW + "llm7-io:beta-chat").assert(hasText("beta-chat"))
        // Aktiv → Ausgeschlossen (gespeichert), Zähler im Kopf
        onNodeWithContentDescription(MODEL_EXCLUDE + "llm7-io:beta-chat").assert(selected(true)).assert(hasText("Aktiv")).performClick(); waitForIdle()
        assertEquals(setOf("llm7-io:beta-chat"), c.excluded.value)
        onNodeWithContentDescription(MODEL_EXCLUDE + "llm7-io:beta-chat").assert(selected(false)).assert(hasText("Ausgeschlossen"))
        header.assert(hasText("3 Modelle · 1 ausgeschlossen", substring = true))
        // bleibt in der Anbieter-Liste, wieder einschalten
        onNodeWithContentDescription(MODEL_EXCLUDE + "llm7-io:beta-chat").performClick(); waitForIdle()
        assertTrue(c.excluded.value.isEmpty())
        header.assert(hasText("3 Modelle", substring = true))
        // zuklappen
        header.performClick(); waitForIdle()
        onNodeWithContentDescription(MODEL_ROW + "llm7-io:beta-chat").assertDoesNotExist()
    }
}
