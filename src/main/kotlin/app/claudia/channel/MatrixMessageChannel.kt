package app.claudia.channel

import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.core.JdkHttp
import app.claudia.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicLong

/**
 * Matrix über die Client-Server API v3 (nur HTTP + JSON, ohne SDK). Empfangen wird ausschließlich aus
 * [MatrixConfig.defaultRoomId]; Ende-zu-Ende-verschlüsselte Räume kann dieser Kanal nicht lesen.
 *
 * Weiterleitungen werden nicht verfolgt, damit der Token nie an einen anderen Server geht.
 */
class MatrixMessageChannel(
    private val config: MatrixConfig,
    private val scope: CoroutineScope,
    private val http: Http = JdkHttp(followRedirects = false),
    private val syncTimeoutMs: Long = 30_000,
    private val backoffStartMs: Long = 1_000,
    private val backoffMaxMs: Long = 60_000,
) : MessageChannel {
    override val type = ChannelType.MATRIX
    override val displayName = ChannelType.MATRIX.label
    override val maxLength = MAX_LENGTH

    private val _status = MutableStateFlow(ChannelStatus(ChannelStatus.State.DISCONNECTED))
    override val status: StateFlow<ChannelStatus> = _status
    private val _incoming = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 64)
    override val incoming: SharedFlow<IncomingMessage> = _incoming

    private val base = config.homeserverUrl.trim().trimEnd('/')
    private val room = normalizeMatrixRoomId(config.defaultRoomId)
    private val txn = AtomicLong()
    private var loop: Job? = null
    @Volatile private var ownUserId: String? = null
    /** Warnhinweis, der bei bestehender Verbindung sichtbar bleibt. */
    @Volatile private var warning: String? = null

    /** Fehler, bei dem weitere Versuche nichts bringen (Token ungültig). */
    private class Fatal(message: String) : Exception(message)

    private fun set(state: ChannelStatus.State, error: String? = null) {
        val cur = _status.value
        if (cur.state != state || cur.error != error) _status.value = ChannelStatus(state, error)
    }

    private fun accountProblem(): String? = when {
        base.isEmpty() -> tr("Homeserver-URL fehlt")
        Config.checkServerUrl(base) != null -> tr(Config.checkServerUrl(base)!!)
        config.accessToken.isBlank() -> tr("Access Token fehlt")
        config.accessToken.trim().any { it.isWhitespace() || it.code > 126 } -> tr("Access Token enthält ungültige Zeichen")
        else -> null
    }

    private fun roomProblem(id: String): String? = when {
        id.isEmpty() -> tr("Raum-ID fehlt")
        !id.startsWith("!") -> tr("Raum-ID muss mit „!“ beginnen (keine Raum-Adresse mit „#“)")
        else -> null
    }

    private val headers get() = mapOf("Authorization" to "Bearer ${config.accessToken.trim()}")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Antwort auswerten → JSON oder verständlicher Fehler. */
    private fun body(r: HttpResult?): JSONObject {
        if (r == null) error(tr("Homeserver nicht erreichbar"))
        val json = runCatching { JSONObject(r.body) }.getOrNull()
        if (r.status in 200..299) return json ?: error(tr("Ungültige Antwort vom Homeserver"))
        val detail = listOfNotNull(json?.optString("errcode"), json?.optString("error")).filter { it.isNotEmpty() }.joinToString(" – ").take(200)
        if (r.status == 401) throw Fatal(tr("Access Token ungültig oder abgelaufen") + " (HTTP 401 $detail)")
        error("HTTP ${r.status} $detail".trim())
    }

    private fun userId(r: HttpResult?): String = body(r).optString("user_id").ifEmpty { error(tr("Ungültige Antwort vom Homeserver")) }

    /**
     * Prüft Konto und Raum und liefert die Benutzer-ID. Die Fehlermeldungen sind bewusst kurz (sie stehen direkt am
     * Test-Knopf). Eine offene Einladung zählt als Erfolg: Der Kanal nimmt sie beim Verbinden an.
     */
    override suspend fun testConnection(): Result<String> = attempt {
        accountProblem()?.let { error(it) }
        val user = probe("account/whoami").optString("user_id").ifEmpty { error(tr("Kein Matrix-Server")) }
        roomProblem(room)?.let { error(it) }
        val joined = probe("joined_rooms").optJSONArray("joined_rooms")
        if (joined == null || (0 until joined.length()).none { joined.optString(it) == room }) {
            val filter = JSONObject().put("room", JSONObject().put("rooms", JSONArray().put(room)).put("timeline", JSONObject().put("limit", 1)))
            val invited = probe("sync?timeout=0&filter=" + enc(filter.toString())).optJSONObject("rooms")?.optJSONObject("invite")
            if (invited?.has(room) != true) error(tr("Raum nicht gefunden"))
        }
        user
    }

    private suspend fun probe(path: String): JSONObject {
        val r = runInterruptible(Dispatchers.IO) { http.get("$base/_matrix/client/v3/$path", headers, REQUEST_MS) }
            ?: error(tr("Server nicht erreichbar"))
        if (r.status == 401) error("401 " + tr("Ungültiger Token"))
        val json = runCatching { JSONObject(r.body) }.getOrNull()
        if (r.status !in 200..299) error("${r.status} " + (json?.optString("errcode")?.takeIf { it.isNotEmpty() } ?: tr("Kein Matrix-Server")))
        return json ?: error(tr("Kein Matrix-Server"))
    }

    override suspend fun send(message: OutgoingMessage): Result<Unit> = attempt {
        accountProblem()?.let { error(it) }
        val target = message.conversationId?.trim()?.takeIf { it.isNotEmpty() } ?: room
        roomProblem(target)?.let { error(it) }
        val content = JSONObject().put("msgtype", "m.text").put("body", message.text)
        message.replyToId?.let { content.put("m.relates_to", JSONObject().put("m.in_reply_to", JSONObject().put("event_id", it))) }
        val url = "$base/_matrix/client/v3/rooms/${enc(target)}/send/m.room.message/claudia-${System.currentTimeMillis()}-${txn.incrementAndGet()}"
        var r = runInterruptible(Dispatchers.IO) { http.put(url, content.toString(), headers, REQUEST_MS) }
        if (r?.status == 429) {                                // Ratenbegrenzung: einmal warten, gleiche txnId
            delay(retryAfter(r).coerceAtMost(backoffMaxMs))
            r = runInterruptible(Dispatchers.IO) { http.put(url, content.toString(), headers, REQUEST_MS) }
        }
        body(r)
        Unit
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try { Result.success(block()) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }

    private fun retryAfter(r: HttpResult): Long = runCatching { JSONObject(r.body).optLong("retry_after_ms") }.getOrDefault(0).coerceAtLeast(backoffStartMs)

    override suspend fun connect() {
        if (loop?.isActive == true) return
        val problem = accountProblem() ?: roomProblem(room)
        if (problem != null) { set(ChannelStatus.State.ERROR, problem); return }
        set(ChannelStatus.State.CONNECTING)
        warning = null
        loop = scope.launch(Dispatchers.IO) { syncLoop() }
    }

    override suspend fun disconnect() {
        loop?.cancelAndJoin(); loop = null
        set(ChannelStatus.State.DISCONNECTED)
    }

    private suspend fun CoroutineScope.syncLoop() {
        var since: String? = null
        var failures = 0
        while (isActive) {
            var wait = 0L
            try {
                if (ownUserId == null) ownUserId = userId(http.getAbortable("$base/_matrix/client/v3/account/whoami", headers, REQUEST_MS))
                // Erststart: sofort, ein Ereignis je Raum, alles verworfen – nur die Marke next_batch zählt
                val filter = JSONObject().put("room", JSONObject().put("rooms", JSONArray().put(room))
                    .put("timeline", JSONObject().put("limit", if (since == null) 1 else 50)))
                val query = "filter=" + enc(filter.toString()) +
                    (since?.let { "&since=${enc(it)}&timeout=$syncTimeoutMs" } ?: "&timeout=0")
                val r = http.getAbortable("$base/_matrix/client/v3/sync?$query", headers, syncTimeoutMs + REQUEST_MS)
                if (r?.status == 429) wait = retryAfter(r)
                val json = body(r)
                val next = json.optString("next_batch").ifEmpty { error(tr("Ungültige Antwort vom Homeserver")) }
                val rooms = json.optJSONObject("rooms")
                if (rooms?.optJSONObject("invite")?.has(room) == true) {
                    join()                                     // Einladung in den eingestellten Raum annehmen
                } else if (since == null) {
                    if (rooms?.optJSONObject("join")?.has(room) != true) warning = tr("Das Konto ist nicht Mitglied im eingestellten Raum – bitte einladen.")
                } else {
                    val joined = rooms?.optJSONObject("join")?.optJSONObject(room)
                    if (joined != null) {
                        if (warning == tr("Das Konto ist nicht Mitglied im eingestellten Raum – bitte einladen.")) warning = null
                        handle(joined.optJSONObject("timeline")?.optJSONArray("events"))
                    }
                }
                since = next
                failures = 0
                set(ChannelStatus.State.CONNECTED, warning)
            } catch (e: CancellationException) { throw e }
            catch (e: Fatal) { set(ChannelStatus.State.ERROR, e.message); return }
            catch (e: Exception) {
                set(ChannelStatus.State.ERROR, e.message ?: e.javaClass.simpleName)
                wait = maxOf(wait, (backoffStartMs shl failures.coerceAtMost(16)).coerceAtMost(backoffMaxMs))
                failures++
            }
            if (wait > 0) delay(wait)
        }
    }

    private suspend fun join() {
        body(http.postAbortable("$base/_matrix/client/v3/join/${enc(room)}", "{}", headers, REQUEST_MS))
        warning = null
    }

    private suspend fun handle(events: JSONArray?) {
        if (events == null) return
        for (i in 0 until events.length()) {
            val e = events.optJSONObject(i) ?: continue
            val sender = e.optString("sender")
            if (sender.isEmpty() || sender == ownUserId) continue          // eigene Nachrichten: sonst Endlosschleife
            if (e.optString("type") == "m.room.encrypted") {
                warning = tr("Der Raum ist verschlüsselt – CLAUDiA kann nur unverschlüsselte Räume lesen.")
                continue
            }
            if (e.optString("type") != "m.room.message") continue
            val content = e.optJSONObject("content") ?: continue
            // nur m.text: m.notice ist für Bots gedacht (keine Bot-Ping-Pongs), Bearbeitungen nicht erneut ausführen
            if (content.optString("msgtype") != "m.text") continue
            val relates = content.optJSONObject("m.relates_to")
            if (relates?.optString("rel_type") == "m.replace") continue
            var text = content.optString("body")
            if (relates?.has("m.in_reply_to") == true) text = stripReplyQuote(text)
            if (text.isBlank()) continue
            _incoming.emit(IncomingMessage(e.optString("event_id"), ChannelType.MATRIX, sender, room, text.trim(),
                e.optLong("origin_server_ts", System.currentTimeMillis())))
        }
    }

    companion object {
        /** Sicher unter der Ereignisgrenze von Matrix (64 KiB). */
        const val MAX_LENGTH = 10_000
        private const val REQUEST_MS = 15_000L

        /** Zitat-Vorspann älterer Clients bei Antworten (`> <@user> …`) entfernen. */
        fun stripReplyQuote(body: String): String =
            if (!body.startsWith("> ")) body else body.lines().dropWhile { it.startsWith(">") }.joinToString("\n").trim()
    }
}
