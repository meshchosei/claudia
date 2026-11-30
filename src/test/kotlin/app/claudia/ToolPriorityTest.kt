package app.claudia

import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.FallbackChat
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tool-fähige `:free`-Modelle werden beim Start und beim 429-Fallback priorisiert; System-Prompt verlangt aktive Werkzeugnutzung. */
class ToolPriorityTest {
    private fun free(id: String, tools: Boolean) = LlmModel(Provider.OPENROUTER, id, free = true, tools = tools)
    private val llama = free("meta-llama/llama-3.3-70b-instruct:free", tools = true)
    private val routerFreeNoTools = free("openrouter/free", tools = false)
    private val gemmaNoTools = free("google/gemma-3-27b-it:free", tools = false)
    private val mistral = free("mistralai/mistral-small-3.2:free", tools = true)
    private val deepseek = free("deepseek/deepseek-chat-v3:free", tools = true)
    private val msgs = listOf(JSONObject().put("role", "user").put("content", "hi"))

    private class Limited(vararg val limited: String) : ChatBackend {
        val calls = mutableListOf<String>()
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            calls += model.id
            if (model.id in limited) throw LlmException("HTTP 429 Rate limit exceeded", 429)
            return ChatReply("Antwort von ${model.id}", emptyList())
        }
    }

    @Test fun toolCapableFreeModelsComeBeforePreferredModelsWithoutTools() {
        // openrouter/free und gemma stehen in der Bevorzugungsliste, können aber kein Tool-Calling → ans Ende
        val alt = FallbackChat.alternatives(listOf(routerFreeNoTools, gemmaNoTools, mistral, deepseek, llama), setOf(llama.key))
        assertEquals(listOf(mistral, deepseek, routerFreeNoTools, gemmaNoTools), alt)
    }

    @Test fun fallbackTriesToolModelsFirstAndModelsWithoutToolsOnlyAsLastResort() = runBlocking {
        val all = listOf(llama, routerFreeNoTools, gemmaNoTools, mistral, deepseek)
        val inner = Limited(llama.id)
        val f = FallbackChat(inner, { all })
        assertEquals("Antwort von ${mistral.id}", f.complete(llama, msgs, JSONArray()).content)
        assertEquals(listOf(llama.id, mistral.id), inner.calls)

        // alle Tool-fähigen erschöpft → erst dann ein Modell ohne Tools
        val inner2 = Limited(llama.id, deepseek.id, mistral.id)
        assertEquals("Antwort von ${routerFreeNoTools.id}", FallbackChat(inner2, { all }).complete(llama, msgs, JSONArray()).content)
        assertEquals(listOf(llama.id, mistral.id, deepseek.id, routerFreeNoTools.id), inner2.calls)
    }

    @Test fun startupPrefersToolCapableFreeModelAndMissingSupportedParametersMeansNoTools() {
        val body = """{"data":[
            {"id":"openrouter/free","pricing":{"prompt":"0","completion":"0"}},
            {"id":"google/gemma-3-27b-it:free","pricing":{"prompt":"0","completion":"0"},"supported_parameters":["temperature"]},
            {"id":"mistralai/mistral-small-3.2:free","pricing":{"prompt":"0","completion":"0"},"supported_parameters":["tools","tool_choice"]}
        ]}"""
        val models = LlmDiscovery.parseOpenRouter(body)
        assertEquals("mistralai/mistral-small-3.2:free", models.first().id)
        assertFalse(models.first { it.id == "openrouter/free" }.tools)
        assertEquals("mistralai/mistral-small-3.2:free", LlmDiscovery.pickDefault(models, null)!!.id)
    }

    @Test fun systemPromptDemandsActiveToolUse() {
        val c = Claudia(Config(kotlin.io.path.createTempDirectory().toFile()), FakeHttp(), Limited(), mcpPort = 0,
            discovery = { LlmDiscovery(FakeHttp(), kotlin.io.path.createTempDirectory().toFile(), env = emptyMap()) })
        try {
            val p = c.systemPrompt()
            for (s in listOf("Linux-Desktop", "run_shell", "curl", "KEIN reiner Web-Chatbot", "Behaupte nie")) assertTrue(s, p.contains(s))
            // direkte Ausführung lesender Werkzeuge, nie im Chat um Erlaubnis fragen – Freigaben macht die App
            val flat = p.replace(Regex("\\s+"), " ")
            for (s in listOf("DIREKT AUSFÜHREN", "rufst du sofort selbst auf", "Harmlose Arbeitsschritte im eigenen Nutzerverzeichnis ohne root-Rechte",
                "Frage im Chattext NIE um Erlaubnis", "Sicherheitsfreigaben übernimmt die App selbst", "Behaupte NIE, du hättest keinen Echtzeit"))
                assertTrue(s, flat.contains(s))
            for (t in listOf("curl", "read_file", "git_status", "git_diff", "git_log", "mcp_call", "query_model", "list_available_models"))
                assertTrue(t, p.substringAfter("DIREKT AUSFÜHREN").substringBefore("Arbeitsordner:").contains(t))
        } finally { c.shutdown() }
    }
}
