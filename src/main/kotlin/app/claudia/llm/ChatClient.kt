package app.claudia.llm

import app.claudia.core.Http
import org.json.JSONArray
import org.json.JSONObject

/** Ein vom Modell angeforderter Werkzeugaufruf. */
data class ToolCall(val id: String, val name: String, val arguments: JSONObject)

/** Antwort des Modells: Text und/oder Werkzeugaufrufe. */
data class ChatReply(val content: String?, val toolCalls: List<ToolCall>, val raw: JSONObject? = null)

/** Austauschbar für Tests: ein Schritt „Nachrichten + Werkzeuge → Antwort“. */
interface ChatBackend {
    suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply
}

class LlmException(msg: String) : Exception(msg)

/**
 * OpenAI-kompatibles `/chat/completions` mit Tool-Calling (Ollama `/v1`, LM Studio `/v1`, OpenRouter).
 * [openRouterKey] wird nur an openrouter.ai geschickt.
 */
class ChatClient(private val http: Http, private val openRouterKey: () -> String?) : ChatBackend {

    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
        val body = JSONObject().put("model", model.id).put("messages", JSONArray(messages)).put("stream", false)
        if (model.tools && tools.length() > 0) body.put("tools", tools).put("tool_choice", "auto")
        val headers = buildMap {
            if (model.provider == Provider.OPENROUTER) {
                put("Authorization", "Bearer ${openRouterKey() ?: throw LlmException("Kein OpenRouter-Key")}")
                put("X-Title", "CLAUDiA")
            }
        }
        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            http.post("${model.provider.baseUrl}/chat/completions", body.toString(), headers, timeoutMs = 300_000)
        } ?: throw LlmException("${model.provider.label} nicht erreichbar")
        if (r.status !in 200..299) throw LlmException("${model.provider.label}: HTTP ${r.status} ${errorText(r.body)}")
        return parseReply(r.body)
    }

    companion object {
        fun errorText(body: String): String = runCatching {
            val o = JSONObject(body); o.optJSONObject("error")?.optString("message") ?: o.optString("error", body.take(200))
        }.getOrDefault(body.take(200))

        /** `choices[0].message` → Text + tool_calls (arguments als JSON-String oder Objekt). */
        fun parseReply(body: String): ChatReply {
            val o = JSONObject(body)
            o.optJSONObject("error")?.let { throw LlmException(it.optString("message", "Fehler vom Modell")) }
            val msg = o.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            val calls = msg.optJSONArray("tool_calls")?.let { a ->
                (0 until a.length()).map { i ->
                    val c = a.getJSONObject(i); val f = c.getJSONObject("function")
                    val args = when (val x = f.opt("arguments")) {
                        is JSONObject -> x
                        is String -> runCatching { JSONObject(x.ifBlank { "{}" }) }.getOrElse { JSONObject().put("_raw", x) }
                        else -> JSONObject()
                    }
                    ToolCall(c.optString("id").ifEmpty { "call_$i" }, f.getString("name"), args)
                }
            }.orEmpty()
            return ChatReply(msg.optString("content").takeIf { !msg.isNull("content") && it.isNotBlank() }, calls, msg)
        }
    }
}
