package app.claudia

import app.claudia.core.HttpResult
import app.claudia.llm.ChatClient
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.TokenCount
import app.claudia.llm.TokenTracker
import app.claudia.llm.TokenUsage
import app.claudia.ui.tokenBreakdown
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Cache-Read getrennt von Neu-Input; Anfrage ohne `tools`, wenn keine Werkzeuge mitgehen (v1.5.0). */
class CacheTokenTest {
    @get:Rule val tmp = TemporaryFolder()

    private val answer = """{"choices":[{"message":{"role":"assistant","content":"hi"}}],
        "usage":{"input_tokens":10,"cache_creation_input_tokens":500,"cache_read_input_tokens":2000,"output_tokens":77}}"""

    @Test fun cacheTokensAreStoredSeparatelyPerModel() {
        val file = File(tmp.newFolder(), TokenTracker.FILE)
        val model = LlmModel(Provider.OLLAMA, "llama3")
        val usage = ChatClient.parseReply(answer).usage!!
        assertEquals(TokenUsage(10, 77, cacheRead = 2000, cacheWrite = 500), usage)
        TokenTracker(file).record(model, usage)

        val stored = TokenTracker(file).of(model.key).count
        assertEquals(TokenCount(10, 77, 1, 0, cacheRead = 2000, cacheWrite = 500), stored)
        assertEquals(510L, stored.newInput)
        assertEquals(2587L, stored.total)
        assertTrue(file.readText().contains("cache_read_input_tokens"))
        val text = tokenBreakdown(stored)
        assertTrue(text, text.contains("510 Neu-Input") && text.contains("2.000 Cache-Read") && text.contains("77 Output"))
    }

    @Test fun requestJsonCarriesNoToolsKeyWithoutTools() {
        val http = FakeHttp()
        val bodies = mutableListOf<JSONObject>()
        val recording = object : app.claudia.core.Http by http {
            override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult {
                bodies += JSONObject(body)
                return HttpResult(200, answer)
            }
            override suspend fun postAbortable(url: String, body: String, headers: Map<String, String>, timeoutMs: Long) =
                post(url, body, headers, timeoutMs)
        }
        val model = LlmModel(Provider.OLLAMA, "llama3")
        val message = listOf(JSONObject().put("role", "user").put("content", "x"))
        val schema = JSONArray().put(JSONObject().put("type", "function"))
        runBlocking {
            ChatClient(recording, { null }).complete(model, message, JSONArray())
            ChatClient(recording, { null }).complete(model, message, schema)
        }
        assertFalse(bodies[0].has("tools"))
        assertFalse(bodies[0].has("tool_choice"))
        assertTrue(bodies[1].has("tools"))
    }
}
