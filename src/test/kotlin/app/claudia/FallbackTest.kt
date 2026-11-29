package app.claudia

import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatClient
import app.claudia.llm.ChatReply
import app.claudia.llm.FallbackChat
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** HTTP 429 bei `:free`-Modellen → Ausweichen; Modelle ohne Werkzeuge → Wiederholung ohne `tools`. */
class FallbackTest {
    private fun free(id: String, tools: Boolean = true) = LlmModel(Provider.OPENROUTER, id, free = true, tools = tools)
    private val llama = free("meta-llama/llama-3.3-70b-instruct:free")
    private val gemma = free("google/gemma-3-27b-it:free")
    private val nemotron = free("nvidia/nemotron-nano-9b-v2:free")
    private val qwen = free("qwen/qwen3-coder:free")
    private val routerFree = free("openrouter/free")
    private val other = free("mistralai/mistral-small:free")
    private val paid = LlmModel(Provider.OPENROUTER, "openai/gpt-4o-mini", free = false)
    private val local = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")
    private val tools = JSONArray().put(JSONObject().put("type", "function"))
    private val msgs = listOf(JSONObject().put("role", "user").put("content", "hi"))

    /** Modell-Attrappe: diese IDs liefern 429, alle anderen antworten mit ihrer ID. */
    private class Limited(vararg val limited: String) : ChatBackend {
        val calls = mutableListOf<String>()
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            calls += model.id
            if (model.id in limited) throw LlmException("OpenRouter: HTTP 429 Rate limit exceeded: free-models-per-min", 429)
            return ChatReply("Antwort von ${model.id}", emptyList())
        }
    }

    @Test fun rateLimitedFreeModelFallsBackToASecondFreeModel() = runBlocking {
        val inner = Limited(llama.id)
        val notes = mutableListOf<String>()
        val f = FallbackChat(inner, { listOf(llama, other, gemma, nemotron, qwen, paid, local) }, { notes += it })
        val r = f.complete(llama, msgs, tools)
        assertEquals("Antwort von ${gemma.id}", r.content)              // gemma vor nemotron/qwen, kostenpflichtig/lokal nie
        assertEquals(listOf(llama.id, gemma.id), inner.calls)
        assertTrue(notes.first(), notes.first().startsWith("HTTP 429 (Rate-Limit) bei ${llama.id} – versuche ${gemma.id}"))
        assertEquals(gemma, f.replacementFor(llama))
        // nächster Schritt geht direkt an das Ausweichmodell
        f.complete(llama, msgs, tools)
        assertEquals(gemma.id, inner.calls.last()); assertEquals(3, inner.calls.size)
        // Nutzer wählt neu → wieder das Original
        f.reset(); assertNull(f.replacementFor(llama))
    }

    @Test fun preferenceOrderAndAtMostThreeAlternatives() = runBlocking {
        assertEquals(listOf(routerFree, gemma, nemotron, qwen, other),
            FallbackChat.alternatives(listOf(other, qwen, nemotron, gemma, routerFree, llama, paid, local), setOf(llama.key)))
        val noTools = free("google/gemma-2-9b-it:free", tools = false)
        assertEquals(listOf(gemma, noTools), FallbackChat.alternatives(listOf(noTools, gemma), emptySet()))   // Werkzeug-fähige zuerst
        val inner = Limited(llama.id, routerFree.id, gemma.id, nemotron.id, qwen.id)
        val f = FallbackChat(inner, { listOf(llama, routerFree, gemma, nemotron, qwen) })
        try { f.complete(llama, msgs, tools); fail() } catch (e: LlmException) {
            assertEquals(429, e.status)
            assertTrue(e.message!!, e.message!!.contains("3 kostenlosen Ausweichmodellen"))
        }
        assertEquals(listOf(llama.id, routerFree.id, gemma.id, nemotron.id), inner.calls)   // Original + höchstens 3
    }

    @Test fun noFallbackForPaidOrLocalModelsOrOtherErrors() = runBlocking {
        for (m in listOf(paid, local)) {
            val inner = Limited(m.id)
            try { FallbackChat(inner, { listOf(m, gemma) }).complete(m, msgs, tools); fail() } catch (e: LlmException) { assertEquals(429, e.status) }
            assertEquals(listOf(m.id), inner.calls)
        }
        val broken = object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply = throw LlmException("HTTP 500", 500) }
        try { FallbackChat(broken, { listOf(llama, gemma) }).complete(llama, msgs, tools); fail() } catch (e: LlmException) { assertEquals(500, e.status) }
    }

    /** HTTP-Attrappe mit Antwortfolge; merkt sich die Request-Bodies. */
    private class Seq(vararg rs: HttpResult) : Http {
        val q = ArrayDeque(rs.toList()); val bodies = mutableListOf<JSONObject>()
        override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? = null
        override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? { bodies += JSONObject(body); return q.removeFirstOrNull() }
    }
    private val ok = HttpResult(200, """{"choices":[{"message":{"content":"fertig"}}]}""")

    @Test fun chatClientReports429WithStatus() = runBlocking {
        val c = ChatClient(Seq(HttpResult(429, """{"error":{"message":"Rate limit exceeded: free-models-per-day","code":429}}""")), { "sk-or-v1-x" })
        try { c.complete(llama, msgs, tools); fail() } catch (e: LlmException) { assertEquals(429, e.status); assertTrue(e.message!!.contains("Rate limit")) }
    }

    @Test fun modelWithoutToolSupportIsRetriedWithoutToolsAndRemembered() = runBlocking {
        val http = Seq(HttpResult(404, """{"error":{"message":"No endpoints found that support tool use. To learn more about provider routing, visit: https://openrouter.ai/docs","code":404}}"""), ok, ok)
        val notes = mutableListOf<String>()
        val c = ChatClient(http, { "sk-or-v1-x" }, { notes += it })
        assertEquals("fertig", c.complete(gemma, msgs, tools).content)
        assertTrue(http.bodies[0].has("tools")); assertFalse(http.bodies[1].has("tools")); assertFalse(http.bodies[1].has("tool_choice"))
        assertTrue(notes.single().contains("unterstützt keine Werkzeuge"))
        // für den Rest der Sitzung gleich ohne tools
        c.complete(gemma, msgs, tools)
        assertFalse(http.bodies[2].has("tools")); assertEquals(3, http.bodies.size)
        // andere Fehler werden nicht ohne Werkzeuge wiederholt
        val other = Seq(HttpResult(400, """{"error":{"message":"context length exceeded"}}"""))
        try { ChatClient(other, { "k" }).complete(llama, msgs, tools); fail() } catch (e: LlmException) { assertEquals(400, e.status) }
        assertEquals(1, other.bodies.size)
        // auch als Fehler im 200-Body (manche Anbieter)
        val inBody = Seq(HttpResult(200, """{"error":{"message":"This model does not support tools","code":400}}"""), ok)
        assertEquals("fertig", ChatClient(inBody, { "k" }).complete(qwen, msgs, tools).content)
        assertFalse(inBody.bodies[1].has("tools"))
    }

    @Test fun claudiaWiresFallbackAndReportsIt() = runBlocking {
        val inner = Limited(llama.id)
        val c = Claudia(app.claudia.core.Config(kotlin.io.path.createTempDirectory().toFile()), FakeHttp(), inner, mcpPort = 0,
            discovery = { app.claudia.llm.LlmDiscovery(FakeHttp(), kotlin.io.path.createTempDirectory().toFile(), env = emptyMap()) })
        try {
            val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(llama, gemma)
            c.selectModel(llama)
            assertEquals("Antwort von ${gemma.id}", c.agent.run("hi", llama))
            assertEquals(gemma.id, c.statusJson().getString("fallback_model"))
            assertTrue(c.history.events.value.any { it.text.startsWith("HTTP 429") })
            c.selectModel(llama); assertFalse(c.statusJson().has("fallback_model"))
        } finally { c.shutdown() }
    }
}
