package app.claudia

import app.claudia.core.HttpResult
import app.claudia.llm.ChatClient
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LlmDiscoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ollama = HttpResult(200, """{"models":[{"name":"llama3.2:3b"},{"name":"qwen2.5-coder:7b"}]}""")
    private val lmstudio = HttpResult(200, """{"data":[{"id":"deepseek-coder-v2-lite"},{"id":"text-embedding-nomic"}]}""")
    private val openrouter = HttpResult(200, """{"data":[
        {"id":"meta-llama/llama-3.3-70b-instruct:free","name":"Llama 3.3 70B (free)","pricing":{"prompt":"0","completion":"0"},"supported_parameters":["tools","temperature"],"context_length":131072},
        {"id":"qwen/qwen-2.5-coder-32b-instruct:free","name":"Qwen Coder (free)","pricing":{"prompt":"0","completion":"0"},"supported_parameters":["tools"]},
        {"id":"some/chat-only:free","pricing":{"prompt":"0","completion":"0"},"supported_parameters":["temperature"]},
        {"id":"openai/gpt-4o-mini","pricing":{"prompt":"0.00000015","completion":"0.0000006"},"supported_parameters":["tools"]},
        {"id":"openai/gpt-4o-mini-2024-07-18","pricing":{"prompt":"0.00000015","completion":"0.0000006"}},
        {"id":"vendor/expensive-unknown","pricing":{"prompt":"0.01","completion":"0.03"}}]}""")

    private fun home(bashrc: String? = null) = tmp.newFolder().also { h -> bashrc?.let { File(h, ".bashrc").writeText(it) } }

    @Test fun findsLocalModelsAndPrefersALocalCoder() {
        val d = LlmDiscovery(FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to ollama, "http://127.0.0.1:1234/v1/models" to lmstudio)), home(), env = emptyMap())
        val r = d.discover()
        assertEquals(listOf("llama3.2:3b", "qwen2.5-coder:7b", "deepseek-coder-v2-lite"), r.models.map { it.id })   // Embedding-Modell ausgefiltert
        assertTrue(r.models.all { it.local && it.free })
        assertNull(r.openRouterKey)
        assertEquals("qwen2.5-coder:7b", LlmDiscovery.pickDefault(r.models, null)!!.id)
        // zuletzt gewähltes Modell bleibt gewählt, solange es da ist
        assertEquals("llama3.2:3b", LlmDiscovery.pickDefault(r.models, "OLLAMA:llama3.2:3b")!!.id)
        assertEquals("qwen2.5-coder:7b", LlmDiscovery.pickDefault(r.models, "OLLAMA:weg:1b")!!.id)
    }

    @Test fun nothingRunningMeansNoModelsButNoCrash() {
        val r = LlmDiscovery(FakeHttp(), home(), env = emptyMap()).discover()
        assertTrue(r.models.isEmpty())
        assertNull(LlmDiscovery.pickDefault(r.models, null))
        assertTrue(r.notes.any { it.contains("Ollama nicht erreichbar") })
    }

    @Test fun openRouterKeyFromEnvConfigOrShellRc() {
        assertEquals("sk-or-v1-env", LlmDiscovery(FakeHttp(), home("export OPENROUTER_API_KEY=sk-or-v1-rc"), env = mapOf("OPENROUTER_API_KEY" to "sk-or-v1-env")).openRouterKey())
        assertEquals("sk-or-v1-cfg", LlmDiscovery(FakeHttp(), home("export OPENROUTER_API_KEY=sk-or-v1-rc"), env = emptyMap()).openRouterKey("sk-or-v1-cfg"))
        assertEquals("sk-or-v1-rc", LlmDiscovery(FakeHttp(), home("# alt\nexport OPENROUTER_API_KEY=\"sk-or-v1-rc\"\n"), env = emptyMap()).openRouterKey())
        // letzte Zuweisung gewinnt, Kommentare und $VAR zählen nicht
        assertEquals("sk-or-v1-b", LlmDiscovery.keyFromShellRc("export OPENROUTER_API_KEY='sk-or-v1-a'\nOPENROUTER_API_KEY=sk-or-v1-b # neu\n"))
        assertNull(LlmDiscovery.keyFromShellRc("# export OPENROUTER_API_KEY=sk-or-v1-x"))
        assertNull(LlmDiscovery.keyFromShellRc("export OPENROUTER_API_KEY=\$SECRET"))
        assertNull(LlmDiscovery(FakeHttp(), home(), env = emptyMap()).openRouterKey())
    }

    @Test fun openRouterFreeModelsFirstThenStandardThenAllOtherPaidModels() {
        val http = FakeHttp(mapOf("https://openrouter.ai/api/v1/models" to openrouter))
        val r = LlmDiscovery(http, home(), env = mapOf("OPENROUTER_API_KEY" to "sk-or-v1-test")).discover()
        val or = r.models.filter { it.provider == Provider.OPENROUTER }
        // kostenlos: mit Tools zuerst, Coder vor Allgemein; ohne Tools ans Ende; dann ein Standard-Modell je Präfix (hervorgehoben),
        // danach alle übrigen kostenpflichtigen (voller Katalog, Tools zuerst)
        assertEquals(listOf("qwen/qwen-2.5-coder-32b-instruct:free", "meta-llama/llama-3.3-70b-instruct:free", "some/chat-only:free", "openai/gpt-4o-mini",
            "openai/gpt-4o-mini-2024-07-18", "vendor/expensive-unknown"), or.map { it.id })
        assertFalse(or[2].tools)
        assertEquals(131072, or[1].contextLength)
        assertTrue(or[3].preferred && !or[4].preferred)
        assertFalse(or.last().free)
        assertEquals("Bearer sk-or-v1-test", http.requests.first { it.first.contains("openrouter") }.third["Authorization"])
        // ohne lokale Modelle: freies Coder-Modell mit Tools vorwählen
        assertEquals("qwen/qwen-2.5-coder-32b-instruct:free", LlmDiscovery.pickDefault(r.models, null)!!.id)
    }

    @Test fun keyIsNeverSentToLocalServers() {
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to ollama, "https://openrouter.ai" to openrouter))
        LlmDiscovery(http, home(), env = mapOf("OPENROUTER_API_KEY" to "sk-or-v1-geheim")).discover()
        assertTrue(http.requests.filter { it.first.startsWith("http://127.0.0.1") }.none { it.third.values.any { v -> "geheim" in v } })
    }

    @Test fun parsesToolCallReplies() {
        val r = ChatClient.parseReply("""{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
            {"id":"c1","type":"function","function":{"name":"read_file","arguments":"{\"path\":\"README.md\"}"}},
            {"id":"c2","type":"function","function":{"name":"list_dir","arguments":{"path":"."}}}]}}]}""")
        assertNull(r.content)
        assertEquals(listOf("read_file", "list_dir"), r.toolCalls.map { it.name })
        assertEquals("README.md", r.toolCalls[0].arguments.getString("path"))
        assertEquals(".", r.toolCalls[1].arguments.getString("path"))
        assertEquals("Hallo", ChatClient.parseReply("""{"choices":[{"message":{"content":"Hallo"}}]}""").content)
        assertTrue(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b").coder)
        assertFalse(LlmModel(Provider.OLLAMA, "llama3.2:3b").coder)
    }
}
