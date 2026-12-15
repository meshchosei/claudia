package app.claudia.channel

import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.JdkHttp
import app.claudia.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64
import java.util.Collections

/**
 * ntfy über HTTP/JSON: `POST /{topic}` zum Senden, `GET /{topic}/json` (offener Datenstrom) zum Empfangen.
 *
 * Gegen Endlosschleifen trägt jede eigene Nachricht das Schlagwort [OWN_TAG]; solche und die selbst vergebenen
 * Nachrichten-IDs werden beim Empfang verworfen.
 */
class NtfyMessageChannel(
    private val config: NtfyConfig,
    scope: CoroutineScope,
    private val http: Http = JdkHttp(followRedirects = false),
    /** Ohne Lebenszeichen (der Server schickt regelmäßig welche) wird neu verbunden. */
    private val idleMs: Long = 120_000,
    private val reconnectMs: Long = 1_000,
    backoffStartMs: Long = 1_000,
    backoffMaxMs: Long = 60_000,
) : BaseChannel(ChannelType.NTFY, scope, backoffStartMs, backoffMaxMs) {
    override val maxLength = MAX_LENGTH
    override val showsSender = true
    private val base = config.serverUrl.trim().trimEnd('/')
    private val topic = config.topic.trim()
    private val sent: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
    private val client by lazy {
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build()
    }
    /** Letzte gesehene Nachricht: dort setzt eine neue Verbindung fort. */
    private var since: String? = null

    override fun problem(): String? = when {
        base.isEmpty() -> tr("Server-URL fehlt")
        Config.checkServerUrl(base) != null -> tr(Config.checkServerUrl(base)!!)
        topic.isEmpty() -> tr("Thema fehlt")
        !TOPIC.matches(topic) -> tr("Thema: nur Buchstaben, Ziffern, - und _ (höchstens 64 Zeichen)")
        config.token.any { it.isWhitespace() || it.code > 126 } -> tr("Access Token enthält ungültige Zeichen")
        else -> null
    }

    private val auth: Map<String, String> get() = when {
        config.token.isNotBlank() -> mapOf("Authorization" to "Bearer ${config.token.trim()}")
        config.username.isNotBlank() -> mapOf("Authorization" to "Basic " +
            Base64.getEncoder().encodeToString("${config.username}:${config.password}".toByteArray()))
        else -> emptyMap()
    }

    private fun check(status: Int) {
        if (status == 401 || status == 403) throw Fatal(tr("Zugriff verweigert (Token oder Benutzer/Passwort prüfen)") + " (HTTP $status)")
        if (status == 429) throw RetryAfter(tr("Zu viele Anfragen (HTTP 429)"), 30_000)
        if (status !in 200..299) error("HTTP $status")
    }

    override suspend fun testConnection(): Result<String> = attempt {
        problem()?.let { error(it) }
        val r = http.getAbortable("$base/$topic/auth", auth, REQUEST_MS) ?: error(tr("Server nicht erreichbar"))
        check(r.status)
        if (runCatching { JSONObject(r.body).optBoolean("success") }.getOrDefault(false) != true) error(tr("Kein ntfy-Server"))
        "$topic @ " + base.substringAfter("://")
    }

    override fun shorten(text: String): String {
        var out = ChannelManager.fit(text, MAX_LENGTH)
        while (out.toByteArray().size > MAX_BYTES) out = ChannelManager.fit(out, out.length * MAX_BYTES / out.toByteArray().size - 1)
        return out
    }

    override suspend fun send(message: OutgoingMessage): Result<Unit> = attempt {
        problem()?.let { error(it) }
        val headers = auth + mapOf("Content-Type" to "text/plain; charset=utf-8", "X-Tags" to OWN_TAG, "X-Title" to Mime.headerWord(message.sender))
        val r = http.postAbortable("$base/$topic", shorten(message.text), headers, REQUEST_MS) ?: error(tr("Server nicht erreichbar"))
        check(r.status)
        runCatching { JSONObject(r.body).optString("id") }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(::remember)
    }

    private fun remember(id: String) {
        synchronized(sent) { sent += id; while (sent.size > 200) sent.remove(sent.first()) }
    }

    override suspend fun CoroutineScope.receive() {
        pollLoop(reconnectMs) {
            if (since == null) {
                // Erststart: die jüngste gespeicherte Nachricht nur als Marke merken, nie ausführen
                val r = http.getAbortable("$base/$topic/json?poll=1&since=latest", auth, REQUEST_MS) ?: error(tr("Server nicht erreichbar"))
                check(r.status)
                since = r.body.lineSequence().mapNotNull { runCatching { JSONObject(it) }.getOrNull() }
                    .lastOrNull { it.optString("event") == "message" }?.optString("id") ?: "all"
            }
            stream()
        }
    }

    /** Ein Datenstrom bis zum Ende; Abbruch und Funkstille schließen ihn. */
    private suspend fun stream() {
        val request = HttpRequest.newBuilder(URI("$base/$topic/json?since=$since")).timeout(Duration.ofMillis(REQUEST_MS))
        auth.forEach { (k, v) -> request.header(k, v) }
        val response = runInterruptible(Dispatchers.IO) { client.send(request.GET().build(), HttpResponse.BodyHandlers.ofInputStream()) }
        response.body().use { body ->
            check(response.statusCode())
            set(ChannelStatus.State.CONNECTED, warning)
            val alive = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
            coroutineScope {
                // Lesen lässt sich nur durch Schließen sicher beenden
                val watchdog = launch {
                    try {
                        while (System.currentTimeMillis() - alive.get() < idleMs) delay((idleMs / 4).coerceAtLeast(10))
                    } finally { runCatching { body.close() } }
                }
                val reader = body.bufferedReader()
                while (true) {
                    val line = runInterruptible(Dispatchers.IO) { runCatching { reader.readLine() }.getOrNull() } ?: break
                    alive.set(System.currentTimeMillis())
                    handle(runCatching { JSONObject(line) }.getOrNull() ?: continue)
                }
                watchdog.cancel()
            }
        }
    }

    private suspend fun handle(m: JSONObject) {
        if (m.optString("event") != "message") return
        val id = m.optString("id")
        if (id.isNotEmpty()) since = id
        val tags = m.optJSONArray("tags")
        if (tags != null && (0 until tags.length()).any { tags.optString(it) == OWN_TAG }) return
        if (id in sent) return
        val text = m.optString("message").trim()
        if (text.isEmpty()) return
        val title = m.optString("title").trim()
        emit(IncomingMessage(id, ChannelType.NTFY, title.ifEmpty { "ntfy" }.take(60), topic, text, m.optLong("time") * 1000))
    }

    companion object {
        const val OWN_TAG = "claudia"
        /** ntfy macht aus längeren Nachrichten Dateianhänge (4096 Byte). */
        private const val MAX_BYTES = 4_000
        const val MAX_LENGTH = 4_000
        private const val REQUEST_MS = 15_000L
        private val TOPIC = Regex("""[A-Za-z0-9_-]{1,64}""")
    }
}
