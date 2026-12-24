package app.claudia.core

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** HTTP-Antwort (Status, Text, Header in Kleinbuchstaben). */
data class HttpResult(val status: Int, val body: String, val headers: Map<String, String> = emptyMap())

/** Austauschbare HTTP-Schicht – Tests setzen eine Attrappe ein. Fehler (keine Verbindung) → null. */
interface Http {
    fun get(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 2500): HttpResult?
    fun post(url: String, body: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 120_000): HttpResult?

    /** PUT (z. B. Matrix-Nachrichten); Standard = nicht unterstützt. */
    fun put(url: String, body: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 15_000): HttpResult? = null

    /** GET, der beim Abbruch der Coroutine sofort endet (Long-Polling); Standard wie [postAbortable]. */
    suspend fun getAbortable(url: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 60_000): HttpResult? =
        kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) { get(url, headers, timeoutMs) }
            .also { currentCoroutineContext().ensureActive() }

    /**
     * POST, der beim Abbruch der Coroutine (Abbrechen/Esc) **sofort** endet: Standard = blockierender [post] auf einem
     * IO-Thread, der per Interrupt abgebrochen wird; [JdkHttp] bricht die Verbindung selbst ab (`future.cancel(true)`).
     */
    suspend fun postAbortable(url: String, body: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 120_000): HttpResult? =
        kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) { post(url, body, headers, timeoutMs) }
            .also { currentCoroutineContext().ensureActive() }

    /**
     * Wie [postAbortable], meldet aber jede Zeile der Antwort an [onLine], sobald sie da ist (Datenstrom). Das Ergebnis
     * enthält danach den ganzen Text. Standard: alle Zeilen auf einmal am Ende.
     */
    suspend fun postLines(url: String, body: String, headers: Map<String, String> = emptyMap(), timeoutMs: Long = 120_000, onLine: (String) -> Unit): HttpResult? =
        postAbortable(url, body, headers, timeoutMs)?.also { it.body.lines().forEach(onLine) }
}

/** Zähler hart abgebrochener HTTP-Anfragen (Diagnose und Tests). */
object HttpAborts { @JvmField val count = java.util.concurrent.atomic.AtomicInteger() }

/** [followRedirects] = false: Weiterleitungen nicht selbst folgen (`fetch_url` prüft jedes Ziel einzeln gegen private Adressen). */
class JdkHttp(followRedirects: Boolean = true) : Http {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(2500))
        .followRedirects(if (followRedirects) HttpClient.Redirect.NORMAL else HttpClient.Redirect.NEVER).build()

    private fun request(b: HttpRequest.Builder, headers: Map<String, String>, timeoutMs: Long): HttpRequest {
        headers.forEach { (k, v) -> b.header(k, v) }
        return b.timeout(Duration.ofMillis(timeoutMs)).build()
    }
    private fun result(r: HttpResponse<String>) =
        HttpResult(r.statusCode(), r.body() ?: "", r.headers().map().mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull() ?: "" })

    private fun send(b: HttpRequest.Builder, headers: Map<String, String>, timeoutMs: Long): HttpResult? = try {
        result(client.send(request(b, headers, timeoutMs), HttpResponse.BodyHandlers.ofString()))
    } catch (e: InterruptedException) {
        // Abbruch per Interrupt: der JDK-Client hat den Austausch bereits verworfen – Interrupt-Status für den Aufrufer erhalten
        HttpAborts.count.incrementAndGet(); Thread.currentThread().interrupt(); null
    } catch (e: Exception) { null }

    /** Asynchron senden; Abbruch der Coroutine → `cancel(true)` auf dem Future = Verbindung sofort abbrechen. */
    override suspend fun postAbortable(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? {
        val req = request(HttpRequest.newBuilder(URI(url)).POST(HttpRequest.BodyPublishers.ofString(body)), mapOf("Content-Type" to "application/json") + headers, timeoutMs)
        return abortable(req)
    }

    override suspend fun postLines(url: String, body: String, headers: Map<String, String>, timeoutMs: Long, onLine: (String) -> Unit): HttpResult? {
        val req = request(HttpRequest.newBuilder(URI(url)).POST(HttpRequest.BodyPublishers.ofString(body)), mapOf("Content-Type" to "application/json") + headers, timeoutMs)
        return abortable(req) {
            HttpResponse.BodySubscribers.fromLineSubscriber(LineCollector(onLine), { it.text.toString() }, Charsets.UTF_8, null)
        }
    }

    private class LineCollector(private val onLine: (String) -> Unit) : java.util.concurrent.Flow.Subscriber<String> {
        val text = StringBuilder()
        override fun onSubscribe(s: java.util.concurrent.Flow.Subscription) = s.request(Long.MAX_VALUE)
        override fun onNext(line: String) { text.append(line).append('\n'); onLine(line) }
        override fun onError(e: Throwable) = Unit
        override fun onComplete() = Unit
    }

    override suspend fun getAbortable(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? =
        abortable(request(HttpRequest.newBuilder(URI(url)).GET(), headers, timeoutMs))

    private suspend fun abortable(req: HttpRequest, handler: HttpResponse.BodyHandler<String> = HttpResponse.BodyHandlers.ofString()): HttpResult? {
        val f = client.sendAsync(req, handler)
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { if (f.cancel(true)) HttpAborts.count.incrementAndGet() }
            f.whenComplete { r, e -> if (cont.isActive) cont.resumeWith(Result.success(if (e == null && r != null) runCatching { result(r) }.getOrNull() else null)) }
        }
    }

    override fun get(url: String, headers: Map<String, String>, timeoutMs: Long) = send(HttpRequest.newBuilder(URI(url)).GET(), headers, timeoutMs)

    override fun put(url: String, body: String, headers: Map<String, String>, timeoutMs: Long) =
        send(HttpRequest.newBuilder(URI(url)).PUT(HttpRequest.BodyPublishers.ofString(body)), mapOf("Content-Type" to "application/json") + headers, timeoutMs)

    override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long) =
        send(HttpRequest.newBuilder(URI(url)).POST(HttpRequest.BodyPublishers.ofString(body)), mapOf("Content-Type" to "application/json") + headers, timeoutMs)
}

/** Geheimnisse (API-Keys, Bearer-Token) aus Texten entfernen, bevor sie angezeigt oder über MCP herausgegeben werden. */
object Redact {
    private val patterns = listOf(
        Regex("""sk-or-v1-[A-Za-z0-9]{16,}"""), Regex("""sk-[A-Za-z0-9_-]{20,}"""), Regex("""(?i)(bearer\s+)[A-Za-z0-9._-]{16,}"""),
        Regex("""gh[pousr]_[A-Za-z0-9]{20,}"""), Regex("""(?i)(api[_-]?key\s*[=:]\s*["']?)[A-Za-z0-9._-]{16,}"""),
        // Groq, Hugging Face, Google, xAI, GitHub fine-grained, Anthropic-artige Präfixe
        Regex("""gsk_[A-Za-z0-9]{20,}"""), Regex("""hf_[A-Za-z0-9]{20,}"""), Regex("""AIza[0-9A-Za-z_-]{30,}"""),
        Regex("""xai-[A-Za-z0-9]{20,}"""), Regex("""github_pat_[A-Za-z0-9_]{20,}"""),
        // Zuweisungen: token=…, password: …, "secret": "…", client_secret=…, access_key=…
        Regex("""(?i)((?:token|secret|passw(?:or)?d|pwd|access[_-]?key|client[_-]?secret|auth[_-]?key)["']?\s*[=:]\s*["']?)[^\s"'&,;]{8,}"""),
        Regex("""(?i)(basic\s+)[A-Za-z0-9+/=]{12,}"""),
        // Keys in URL-Parametern (?key=…, &access_token=…)
        Regex("""(?i)([?&](?:key|token|api_key|apikey|access_token|auth)=)[^&\s"']{8,}"""),
        // Telegram-Bot-Token (`123456789:AA…`)
        Regex("""\b(?:bot)?\d{6,}:[A-Za-z0-9_-]{30,}"""),
        // GitLab-Token
        Regex("""\bgl[a-z]{2,6}-[A-Za-z0-9_.-]{16,}"""),
        // ntfy-Access-Token
        Regex("""\btk_[A-Za-z0-9]{20,}"""),
        // Matrix-Access-Token (Synapse/Tuwunel: syt_…, Matrix Authentication Service: mct_/mat_…)
        Regex("""\b(?:syt|mct|mat)_[A-Za-z0-9_=-]{20,}"""),
        // private Schlüssel (PEM)
        Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----"""),
    )
    fun text(s: String): String = patterns.fold(s) { acc, r -> r.replace(acc) { m -> if (m.groupValues.size > 1 && m.groupValues[1].isNotEmpty()) m.groupValues[1] + "•••" else "•••" } }
}
