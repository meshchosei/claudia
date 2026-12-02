package app.claudia

import app.claudia.llm.ChatBackend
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
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fallback bei 429/502: Anbieter ohne Key und solche, die schon mit 401/402 abgelehnt haben, werden sofort übersprungen. */
class FallbackDeadEndpointsTest {
    private val or = Provider.OPENROUTER
    private val groq = Provider("groq", "Groq", "https://api.groq.com/openai/v1")
    private val paid = Provider("paywall", "Paywall", "https://paywall.example/v1")
    private val nokey = Provider("nokey", "OhneKey", "https://nokey.example/v1")

    private fun m(p: Provider, id: String) = LlmModel(p, id, free = true, tools = true)

    @Test fun skipsKeylessAndDeadProvidersOn502() = runBlocking {
        val first = m(or, "a:free")
        val noKey = m(nokey, "x"); val pay = m(paid, "p"); val good = m(groq, "llama")
        val calls = mutableListOf<String>()
        val inner = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                calls += model.id
                return when (model.id) {
                    "a:free" -> throw LlmException("OpenRouter: HTTP 502 Bad Gateway", 502)
                    "p" -> throw LlmException("Paywall: HTTP 402 Payment Required", 402)
                    else -> ChatReply("ok von ${model.id}", emptyList())
                }
            }
        }
        val notes = mutableListOf<String>()
        val fb = FallbackChat(inner, { listOf(first, noKey, pay, good) }, { notes += it }, keyAvailable = { it.provider != nokey })
        val r = fb.complete(first, emptyList(), JSONArray())
        assertTrue(r.content!!.startsWith("ok von"))
        assertFalse("ohne Key nie probiert: $calls", "x" in calls)
        assertTrue(notes.any { it.contains("HTTP 502") })
        // Paywall hat einmal 402 geliefert (falls probiert) → beim nächsten Ausweichen sofort übersprungen
        if ("p" in calls) assertTrue(fb.dead().contains("paywall"))
        fb.reset(); calls.clear()
        fb.complete(first, emptyList(), JSONArray())
        assertFalse("tote Anbieter nicht erneut: $calls", "p" in calls)
        assertEquals("llama", calls.last())
        fb.forgetDead(); assertTrue(fb.dead().isEmpty())
    }

    @Test fun deadProviderRecordedAndSkipped() = runBlocking {
        val first = m(or, "a:free"); val pay = m(paid, "p"); val good = m(groq, "llama")
        val calls = mutableListOf<String>()
        val inner = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                calls += model.id
                if (model.id == "a:free") throw LlmException("HTTP 429 rate limit", 429)
                if (model.id == "p") throw LlmException("HTTP 401 Unauthorized", 401)
                return ChatReply("ok", emptyList())
            }
        }
        // Paywall zuerst in der Reihenfolge (alphabetisch/neutral): erst probiert, 401 → tot
        val fb = FallbackChat(inner, { listOf(first, pay, good) }, {})
        fb.complete(first, emptyList(), JSONArray())
        if ("p" in calls) {
            assertTrue(fb.dead().contains("paywall"))
            fb.reset(); calls.clear()
            fb.complete(first, emptyList(), JSONArray())
            assertFalse("tot → übersprungen: $calls", "p" in calls)
        }
        assertEquals("llama", calls.last())
    }
}
