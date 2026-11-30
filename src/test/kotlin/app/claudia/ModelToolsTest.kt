package app.claudia

import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatClient
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.tools.ModelTools
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** `list_available_models` und `query_model`: eigene Modelle auflisten und direkt befragen. */
class ModelToolsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun p(n: String, label: String = n) = Provider(n, label, "https://$n.example/v1")
    private val local = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")
    private val groq = LlmModel(p("groq", "Groq"), "openai/gpt-oss-120b", contextLength = 131072, reasoning = true)
    private val ovh = LlmModel(p("ovhcloud-ai-endpoints", "OVHcloud AI Endpoints"), "Qwen3.8-27B", anonymous = true, contextLength = 262144)
    private val llm7Same = LlmModel(p("llm7-io", "LLM7.io"), "Qwen3.8-27B", anonymous = true)
    private val noTools = LlmModel(p("cohere", "Cohere"), "command-r7b", tools = false)
    private val vision = LlmModel(p("google-gemini", "Google Gemini"), "gemini-3.8-flash", vision = true, contextLength = 1_048_576)
    private val paid = LlmModel(Provider.OPENROUTER, "openai/gpt-4o-mini", free = false)
    private val all = listOf(paid, noTools, ovh, llm7Same, groq, vision, local)

    /** Attrappe: merkt sich Aufrufe; einzelne Modelle liefern 429 oder hängen. */
    private class Fake(val limited: Set<String> = emptySet(), val slow: Set<String> = emptySet()) : ChatBackend {
        val asks = mutableListOf<Triple<String, List<JSONObject>, Long>>()
        var completes = 0
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply { completes++; return ChatReply("x", emptyList()) }
        override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply {
            asks += Triple(model.key, messages, timeoutMs)
            if (model.id in slow) delay(60_000)
            if (model.key in limited) throw LlmException("${model.provider.label}: HTTP 429 Too many requests", 429)
            return ChatReply("Antwort von ${model.key}", emptyList())
        }
    }

    private fun tools(fake: ChatBackend, timeoutMs: Long = ModelTools.TIMEOUT_MS) =
        ModelTools.all({ all }, { groq }, { fake }, timeoutMs).associateBy { it.name }

    @Test fun listAvailableModels() = runBlocking {
        val t = tools(Fake()).getValue("list_available_models")
        assertNull("nur lesend, keine Rückfrage", t.confirmation(JSONObject()))
        val out = t.run(JSONObject())
        assertFalse(out.isError)
        val text = out.text
        assertTrue(text, text.startsWith("6 verfügbare Modelle (lokal und kostenlos), aktiv: groq:openai/gpt-oss-120b"))
        assertFalse("kostenpflichtig nicht dabei", text.contains("gpt-4o-mini"))
        assertTrue(text.contains("- qwen2.5-coder:7b | Ollama (lokal) (OLLAMA) | lokal | Coding"))
        assertTrue(text.contains("- openai/gpt-oss-120b  [aktiv] | Groq (groq) | mit Key | Tools, Reasoning, 128K"))
        assertTrue(text.contains("- Qwen3.8-27B | OVHcloud AI Endpoints (ovhcloud-ai-endpoints) | anonym (ohne Key) | Tools, 256K"))
        assertTrue(text.contains("- gemini-3.8-flash | Google Gemini (google-gemini) | mit Key | Tools, Vision, 1M"))
        assertTrue(text.contains("- command-r7b | Cohere (cohere) | mit Key | 128K".substringBefore(" | 128K")) && text.contains("ohne Tool-Calling"))
        // Gruppen in Dropdown-Reihenfolge
        val groups = listOf("LOKAL", "KOSTENLOS MIT KEY · TOOLS & CODING", "ANONYM · OHNE ANMELDUNG", "WEITERE KOSTENLOSE")
        assertEquals(groups, groups.sortedBy { text.indexOf("\n$it\n") }); assertTrue(groups.all { text.contains("\n$it\n") })
        // Filter nach Fähigkeit
        val vis = t.run(JSONObject().put("capability", "vision")).text
        assertTrue(vis.startsWith("1 verfügbare Modelle")); assertTrue(vis.contains("gemini-3.8-flash"))
        assertTrue(t.run(JSONObject().put("capability", "Flügel")).text.contains("Kein verfügbares Modell"))
        assertTrue(ModelTools.all({ listOf(paid) }, { null }, { Fake() }).first().run(JSONObject()).text.startsWith("Keine lokalen oder kostenlosen"))
    }

    @Test fun queryModelAsksExactlyThatModel() = runBlocking {
        val fake = Fake(limited = setOf(ovh.key))
        val t = tools(fake).getValue("query_model")
        assertNull(t.confirmation(JSONObject().put("model_id", "x").put("prompt", "y")))
        val r = t.run(JSONObject().put("model_id", "openai/gpt-oss-120b").put("prompt", "Was ist 2+2?"))
        assertFalse(r.text, r.isError)
        assertTrue(r.text, r.text.startsWith("Antwort von openai/gpt-oss-120b (Groq, mit Key) nach "))
        assertTrue(r.text.endsWith("Antwort von groq:openai/gpt-oss-120b"))
        val (key, msgs, timeout) = fake.asks.single()
        assertEquals("groq:openai/gpt-oss-120b", key)
        assertEquals(15_000L, timeout)
        assertEquals(listOf("user"), msgs.map { it.getString("role") }); assertEquals("Was ist 2+2?", msgs[0].getString("content"))
        assertEquals("keine Tool-Schleife", 0, fake.completes)
        // gleiche ID bei zwei Anbietern: erster in Dropdown-Reihenfolge, gezielt über ANBIETER:id oder provider
        assertTrue(t.run(JSONObject().put("model_id", "llm7-io:Qwen3.8-27B").put("prompt", "hi")).text.endsWith("Antwort von llm7-io:Qwen3.8-27B"))
        assertTrue(t.run(JSONObject().put("model_id", "Qwen3.8-27B").put("provider", "LLM7.io").put("prompt", "hi")).text.endsWith("Antwort von llm7-io:Qwen3.8-27B"))
        // 429 kommt als Status zurück – kein Ausweichen auf ein anderes Modell
        val limited = t.run(JSONObject().put("model_id", "Qwen3.8-27B").put("prompt", "hi"))
        assertTrue(limited.isError); assertTrue(limited.text, limited.text.startsWith("Qwen3.8-27B (OVHcloud AI Endpoints, anonym (ohne Key)): HTTP 429 (Rate-Limit)"))
        assertEquals(ovh.key, fake.asks.last().first)
        // nicht verfügbar / kostenpflichtig / leer / zu lang
        assertTrue(t.run(JSONObject().put("model_id", "gibt-es-nicht").put("prompt", "hi")).text.contains("nicht verfügbar"))
        assertTrue(t.run(JSONObject().put("model_id", paid.id).put("prompt", "hi")).isError)
        assertTrue(t.run(JSONObject().put("model_id", groq.id).put("prompt", " ")).isError)
        assertTrue(t.run(JSONObject().put("model_id", groq.id).put("prompt", "x".repeat(ModelTools.MAX_PROMPT + 1))).isError)
        // Geheimnisse im Prompt werden geschwärzt
        t.run(JSONObject().put("model_id", groq.id).put("prompt", "Key sk-or-v1-abcdefghijklmnopqrstuvwxyz123456 prüfen"))
        assertFalse(fake.asks.last().second[0].getString("content").contains("abcdefghijklmnop"))
    }

    @Test fun queryModelTimesOut() = runBlocking {
        val t = tools(Fake(slow = setOf(local.id)), timeoutMs = 200).getValue("query_model")
        val start = System.currentTimeMillis()
        val r = t.run(JSONObject().put("model_id", local.id).put("prompt", "hi"))
        assertTrue(r.isError); assertTrue(r.text, r.text.contains("Zeitüberschreitung"))
        assertTrue("kurz, nicht 60 s", System.currentTimeMillis() - start < 5_000)
    }

    /** Echter ChatClient: eine Anfrage ohne `tools`, mit kurzem Timeout, Key nur an den Anbieter; „nicht erreichbar“ als Status. */
    @Test fun chatClientAskUsesShortTimeoutAndNoTools() = runBlocking {
        val calls = mutableListOf<Triple<String, JSONObject, Long>>()
        val http = object : Http {
            override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? = null
            override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? {
                calls += Triple(url + " " + headers["Authorization"], JSONObject(body), timeoutMs)
                return if (url.contains("groq")) HttpResult(200, """{"choices":[{"message":{"content":"Vier."}}]}""") else null
            }
        }
        val client = ChatClient(http, { p -> if (p.name == "groq") "gsk_x" else null })
        val t = ModelTools.all({ all }, { null }, { client }).associateBy { it.name }.getValue("query_model")
        val r = t.run(JSONObject().put("model_id", groq.id).put("prompt", "2+2?"))
        assertTrue(r.text, r.text.endsWith("Vier."))
        val (target, body, timeout) = calls.single()
        assertEquals("https://groq.example/v1/chat/completions Bearer gsk_x", target)
        assertFalse(body.has("tools")); assertEquals(15_000L, timeout)
        val down = t.run(JSONObject().put("model_id", ovh.id).put("prompt", "hi"))
        assertTrue(down.isError); assertTrue(down.text, down.text.contains("nicht erreichbar"))
        assertEquals("https://ovhcloud-ai-endpoints.example/v1/chat/completions null", calls.last().first)
    }

    /** In CLAUDiA verdrahtet: beide Werkzeuge im Agenten; query_model umgeht das 429-Ausweichen. */
    @Test fun wiredIntoClaudia() = runBlocking {
        val fake = Fake(limited = setOf(ovh.key))
        val c = Claudia(Config(tmp.newFolder()), FakeHttp(), fake, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) },
            scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder())
        try {
            val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(ovh, groq)
            assertTrue(c.tools["list_available_models"] != null && c.tools["query_model"] != null)
            assertTrue(c.tools.schemas().toString().contains("\"query_model\""))
            assertTrue(c.systemPrompt().contains("query_model"))
            val r = c.tools["query_model"]!!.run(JSONObject().put("model_id", ovh.id).put("prompt", "hi"))
            assertTrue(r.text, r.isError && r.text.contains("HTTP 429"))
            assertEquals("kein Ausweichen auf groq", listOf(ovh.key), fake.asks.map { it.first })
        } finally { c.shutdown() }
    }
}
