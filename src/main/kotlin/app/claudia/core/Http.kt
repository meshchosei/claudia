package app.claudia.core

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
}

/** [followRedirects] = false: Weiterleitungen nicht selbst folgen (`fetch_url` prüft jedes Ziel einzeln gegen private Adressen). */
class JdkHttp(followRedirects: Boolean = true) : Http {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(2500))
        .followRedirects(if (followRedirects) HttpClient.Redirect.NORMAL else HttpClient.Redirect.NEVER).build()

    private fun send(b: HttpRequest.Builder, headers: Map<String, String>, timeoutMs: Long): HttpResult? = try {
        headers.forEach { (k, v) -> b.header(k, v) }
        val r = client.send(b.timeout(Duration.ofMillis(timeoutMs)).build(), HttpResponse.BodyHandlers.ofString())
        HttpResult(r.statusCode(), r.body() ?: "", r.headers().map().mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull() ?: "" })
    } catch (e: Exception) { null }

    override fun get(url: String, headers: Map<String, String>, timeoutMs: Long) = send(HttpRequest.newBuilder(URI(url)).GET(), headers, timeoutMs)

    override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long) =
        send(HttpRequest.newBuilder(URI(url)).POST(HttpRequest.BodyPublishers.ofString(body)), mapOf("Content-Type" to "application/json") + headers, timeoutMs)
}

/** Geheimnisse (API-Keys, Bearer-Token) aus Texten entfernen, bevor sie angezeigt oder über MCP herausgegeben werden. */
object Redact {
    private val patterns = listOf(
        Regex("""sk-or-v1-[A-Za-z0-9]{16,}"""), Regex("""sk-[A-Za-z0-9_-]{20,}"""), Regex("""(?i)(bearer\s+)[A-Za-z0-9._-]{16,}"""),
        Regex("""gh[pousr]_[A-Za-z0-9]{20,}"""), Regex("""(?i)(api[_-]?key\s*[=:]\s*["']?)[A-Za-z0-9._-]{16,}"""),
    )
    fun text(s: String): String = patterns.fold(s) { acc, r -> r.replace(acc) { m -> if (m.groupValues.size > 1 && m.groupValues[1].isNotEmpty()) m.groupValues[1] + "•••" else "•••" } }
}
