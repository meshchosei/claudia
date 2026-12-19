package app.claudia.llm

import app.claudia.i18n.tr
import app.claudia.core.Http
import org.json.JSONArray
import org.json.JSONObject

/** Ein vom Modell angeforderter Werkzeugaufruf. */
data class ToolCall(val id: String, val name: String, val arguments: JSONObject)

/** Antwort des Modells: Text und/oder Werkzeugaufrufe; [usage] = vom Anbieter gemeldete Tokens (null = keine Angabe → Schätzung). */
data class ChatReply(val content: String?, val toolCalls: List<ToolCall>, val raw: JSONObject? = null, val usage: TokenUsage? = null)

/** Austauschbar für Tests: ein Schritt „Nachrichten + Werkzeuge → Antwort“. */
interface ChatBackend {
    suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply

    /** Einzelne Anfrage ohne Werkzeuge mit kurzem Timeout (z. B. `query_model`); Standard: [complete] ohne Werkzeuge. */
    suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply = complete(model, messages, JSONArray())
}

/** Fehler vom Modell-Server; [status] = HTTP-Status (429 = Rate-Limit), null = keine Verbindung o. Ä. */
class LlmException(msg: String, val status: Int? = null, private val network: Boolean = false) : Exception(msg) {
    /** Vorübergehend (lohnt einen Neuversuch): Netz-/Zeitfehler oder HTTP 429/500/502/503/504. */
    val temporary: Boolean get() = if (status == null) network else status in TEMPORARY

    private companion object { val TEMPORARY = setOf(429, 500, 502, 503, 504) }
}

/**
 * OpenAI-kompatibles `/chat/completions` mit Tool-Calling (Ollama `/v1`, LM Studio `/v1`, OpenRouter, Free-LLM-Anbieter).
 * [keyFor] liefert den Key genau des angefragten Anbieters (nie an lokale Server); anonyme Anbieter ohne Key.
 */
class ChatClient(private val http: Http, private val keyFor: (Provider) -> String?, private val notice: (String) -> Unit = {}) : ChatBackend {

    /** Modelle, die Werkzeuge abgelehnt haben – für den Rest der Sitzung ohne `tools`. */
    private val noTools = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
        val withTools = model.tools && tools.length() > 0 && model.key !in noTools
        return try {
            send(model, messages, if (withTools) tools else null)
        } catch (e: LlmException) {
            // „Modell kann keine Werkzeuge“ → dieselbe Anfrage einmal ohne tools wiederholen
            if (!withTools || !toolsUnsupported(e)) throw e
            noTools += model.key
            notice(tr("{0} unterstützt keine Werkzeuge – Anfrage ohne Werkzeuge wiederholt.", model.id))
            send(model, messages, null)
        }
    }

    override suspend fun ask(model: LlmModel, messages: List<JSONObject>, timeoutMs: Long): ChatReply = send(model, messages, null, timeoutMs)

    private suspend fun send(model: LlmModel, messages: List<JSONObject>, tools: JSONArray?, timeoutMs: Long = 300_000): ChatReply {
        val body = JSONObject().put("model", model.id).put("messages", JSONArray(messages)).put("stream", false)
        if (tools != null) body.put("tools", tools).put("tool_choice", "auto")
        val headers = buildMap {
            // Keys gehen nur an genau ihren Anbieter; lokale Server bekommen keinen – außer dem eigenen Token des freellmapi-Gateways
            if (!model.provider.local || model.provider.name == Provider.FREELLMAPI_NAME) {
                val key = keyFor(model.provider)
                if (key == null && model.provider.name == Provider.OPENROUTER.name) throw LlmException("Kein OpenRouter-Key")
                key?.let { put("Authorization", "Bearer $it") }
            }
            if (model.provider.name == Provider.OPENROUTER.name) put("X-Title", "CLAUDiA")
        }
        // abbrechbar: Abbrechen/Esc beendet die laufende Anfrage sofort (auch bei hängendem Anbieter, 502, Timeout)
        val r = http.postAbortable("${model.provider.baseUrl}/chat/completions", body.toString(), headers, timeoutMs = timeoutMs)
            ?: throw LlmException("${model.provider.label} nicht erreichbar", network = true)
        if (r.status !in 200..299) throw LlmException("${model.provider.label}: HTTP ${r.status} ${errorText(r.body)}", r.status)
        return parseReply(r.body)
    }

    companion object {
        private val TOOLS_UNSUPPORTED = Regex("""(?i)(no endpoints? found that supports? tool|does not support tools?|tools? (are |is )?not supported|unsupported.{0,20}tool|tool.{0,30}(not supported|unsupported)|function calling.{0,20}not supported)""")

        /** Lehnt der Server Werkzeuge ab (HTTP 400/404/422 bzw. Fehler im Antworttext)? */
        fun toolsUnsupported(e: LlmException): Boolean = (e.status == null || e.status in 400..422) && TOOLS_UNSUPPORTED.containsMatchIn(e.message ?: "")

        fun errorText(body: String): String = runCatching {
            val o = JSONObject(body); o.optJSONObject("error")?.optString("message") ?: o.optString("error", body.take(200))
        }.getOrDefault(body.take(200))

        /** `choices[0].message` → Text + tool_calls (arguments als JSON-String oder Objekt). */
        fun parseReply(body: String): ChatReply {
            val o = JSONObject(body)
            o.optJSONObject("error")?.let { throw LlmException(it.optString("message", "Fehler vom Modell"), it.optInt("code", 0).takeIf { c -> c > 0 }) }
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
            // Token-Verbrauch (v0.9.36): `usage` (OpenAI-kompatibel/Anthropic) bzw. `usageMetadata` (Gemini) – siehe [Tokens.parse]
            return ChatReply(msg.optString("content").takeIf { !msg.isNull("content") && it.isNotBlank() }, calls, msg, Tokens.parse(o))
        }
    }
}
