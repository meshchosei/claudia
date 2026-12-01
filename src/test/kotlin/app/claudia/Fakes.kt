package app.claudia

import app.claudia.core.Http
import app.claudia.core.HttpResult

/** HTTP-Attrappe: URL-Präfix → Antwort; alles andere = nicht erreichbar. */
class FakeHttp(private val routes: Map<String, HttpResult> = emptyMap()) : Http {
    /** Synchronisiert: die Modell-Erkennung fragt parallel (sonst gelegentlich ArrayIndexOutOfBounds beim Eintragen). */
    val requests: MutableList<Triple<String, String?, Map<String, String>>> = java.util.Collections.synchronizedList(mutableListOf())
    override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? {
        requests += Triple(url, null, headers); return routes.entries.firstOrNull { url.startsWith(it.key) }?.value
    }
    override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? {
        requests += Triple(url, body, headers); return routes.entries.firstOrNull { url.startsWith(it.key) }?.value
    }
}
