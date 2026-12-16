package app.claudia.channel

import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.core.JdkHttp
import app.claudia.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/**
 * Telegram über die Bot-API (HTTPS + JSON): `getMe` (Test), `sendMessage`, `getUpdates` (Long-Polling).
 * Beim Start werden aufgelaufene Nachrichten verworfen. Der Token steht in der Adresse und darf deshalb nie in
 * Fehlermeldungen geraten.
 */
class TelegramMessageChannel(
    private val config: TelegramConfig,
    scope: CoroutineScope,
    private val http: Http = JdkHttp(followRedirects = false),
    private val pollTimeoutSeconds: Int = 30,
    private val idleDelayMs: Long = 500,
    backoffStartMs: Long = 1_000,
    backoffMaxMs: Long = 60_000,
) : BaseChannel(ChannelType.TELEGRAM, scope, backoffStartMs, backoffMaxMs) {
    override val maxLength = MAX_LENGTH
    private val token = config.botToken.trim()
    private val base = config.apiUrl.trim().trimEnd('/')
    @Volatile private var lastChat: String? = null
    private var offset: Long? = null

    override fun problem(): String? = when {
        token.isEmpty() -> tr("Bot-Token fehlt")
        !TOKEN.matches(token) -> tr("Bot-Token hat ein ungültiges Format")
        Config.checkServerUrl(base) != null -> tr(Config.checkServerUrl(base)!!)
        else -> null
    }

    /** Methode der Bot-API aufrufen → `result`. */
    private suspend fun call(method: String, params: JSONObject, timeoutMs: Long = REQUEST_MS): Any {
        val r: HttpResult = http.postAbortable("$base/bot$token/$method", params.toString(), emptyMap(), timeoutMs)
            ?: error(tr("Server nicht erreichbar"))
        val json = runCatching { JSONObject(r.body) }.getOrNull()
        if (r.status in 200..299 && json?.optBoolean("ok") == true) return json.opt("result") ?: JSONObject()
        val detail = json?.optString("description").orEmpty().replace(token, "•••").take(200)
        if (r.status == 401 || r.status == 404) throw Fatal(tr("Bot-Token ungültig") + " (HTTP ${r.status})")
        if (r.status == 429) throw RetryAfter("HTTP 429 $detail", (json?.optJSONObject("parameters")?.optLong("retry_after") ?: 1L) * 1000)
        error("HTTP ${r.status} $detail".trim())
    }

    override suspend fun testConnection(): Result<String> = attempt {
        problem()?.let { error(it) }
        val me = call("getMe", JSONObject()) as? JSONObject ?: error(tr("Ungültige Antwort vom Server"))
        "@" + me.optString("username").ifEmpty { me.optString("first_name") }
    }

    override fun noticeTarget(): String? = config.allowedSenders.firstOrNull { it.trim().toLongOrNull() != null }?.trim()
        ?: error(tr("Weiterleitung braucht eine feste Adresse bzw. Chat-ID unter den erlaubten Absendern."))

    override suspend fun send(message: OutgoingMessage): Result<Unit> = attempt {
        problem()?.let { error(it) }
        val chat = message.conversationId?.takeIf { it.isNotBlank() } ?: lastChat
            ?: config.allowedSenders.firstOrNull { it.trim().toLongOrNull() != null }?.trim()
            ?: error(tr("Kein Ziel-Chat – erst dem Bot schreiben oder eine Chat-ID eintragen."))
        val params = JSONObject().put("chat_id", chat.toLongOrNull() ?: chat).put("text", message.text)
        message.replyToId?.toLongOrNull()?.let {
            params.put("reply_parameters", JSONObject().put("message_id", it).put("allow_sending_without_reply", true))
        }
        try { call("sendMessage", params) }
        catch (e: RetryAfter) { delay(e.ms.coerceAtMost(30_000)); call("sendMessage", params) }
        Unit
    }

    override suspend fun CoroutineScope.receive() {
        pollLoop(0) {
            val known = offset
            if (known == null) {
                // Erststart: nur die Marke hinter der jüngsten wartenden Nachricht merken, alles Ältere verfällt
                val last = updates(JSONObject().put("offset", -1).put("timeout", 0).put("limit", 1), REQUEST_MS)
                offset = last.lastOrNull()?.let { it.getLong("update_id") + 1 } ?: 0
            } else {
                val params = JSONObject().put("offset", known).put("timeout", pollTimeoutSeconds)
                    .put("allowed_updates", JSONArray().put("message"))
                val list = updates(params, pollTimeoutSeconds * 1000L + REQUEST_MS)
                for (u in list) {
                    offset = u.getLong("update_id") + 1
                    u.optJSONObject("message")?.let { handle(it) }
                }
                if (list.isEmpty()) delay(idleDelayMs)
            }
        }
    }

    private suspend fun updates(params: JSONObject, timeoutMs: Long): List<JSONObject> {
        val a = call("getUpdates", params, timeoutMs) as? JSONArray ?: error(tr("Ungültige Antwort vom Server"))
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    private suspend fun handle(m: JSONObject) {
        val from = m.optJSONObject("from") ?: return
        if (from.optBoolean("is_bot")) return
        val chat = m.optJSONObject("chat")?.optLong("id")?.toString() ?: return
        val text = m.optString("text").ifEmpty { m.optString("caption") }.trim()
        if (text.isEmpty()) return
        val incoming = IncomingMessage(m.optLong("message_id").toString(), ChannelType.TELEGRAM, from.optLong("id").toString(), chat, text,
            m.optLong("date") * 1000, mapOf("alias" to chat))
        // Antwortziel nur von Freigegebenen übernehmen – sonst könnte ein Fremder spätere Nachrichten auf sich ziehen
        if (config.route.permits(incoming)) lastChat = chat
        emit(incoming)
    }

    companion object {
        const val MAX_LENGTH = 4_096
        private const val REQUEST_MS = 15_000L
        private val TOKEN = Regex("""\d+:[A-Za-z0-9_-]+""")
    }
}
