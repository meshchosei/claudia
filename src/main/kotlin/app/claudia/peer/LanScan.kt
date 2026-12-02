package app.claudia.peer

import app.claudia.core.Http
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * „LAN-Klone suchen“: alle Adressen des eigenen /24-Subnetzes auf den CLAUDiA-Ports 47920..47935 prüfen – erst ein
 * kurzer TCP-Verbindungsversuch, dann ein MCP-`initialize` ohne Token. 200 = CLAUDiA ohne Token (`--no-auth`),
 * 401/403 = CLAUDiA mit Token. Keine Broadcasts, nur ausgehende Verbindungen im eigenen Netz.
 */
object LanScan {
    val PORTS = 47920..47935

    /** [open] = Anfrage ohne Token angenommen; [noAuth] = Server meldet ausdrücklich `no_auth=true` (`--no-auth`). */
    data class Found(val host: String, val port: Int, val open: Boolean, val name: String?, val noAuth: Boolean = false) {
        val url: String get() = "http://$host:$port/mcp"
    }

    /** Eigenes Subnetz als Präfix `192.168.1.` (aus der LAN-Adresse dieses Rechners); null = keins gefunden. */
    fun ownPrefix(): String? = LanDiscovery.lanAddress()?.takeIf { app.claudia.mcp.LanGuard.isPrivate(it) }?.substringBeforeLast('.')?.plus('.')

    /** Port erreichbar? (kurzer TCP-Versuch) */
    fun portOpen(host: String, port: Int, timeoutMs: Int = 250): Boolean =
        runCatching { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs); true } }.getOrDefault(false)

    /** MCP-Probe ohne Token → Found oder null (kein CLAUDiA). */
    fun probe(http: Http, host: String, port: Int): Found? {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject()
            .put("protocolVersion", "2025-03-26").put("capabilities", JSONObject()).put("clientInfo", JSONObject().put("name", "claudia-lan-scan").put("version", app.claudia.AppVersion.NAME)))
        val r = runCatching { http.post("http://$host:$port/mcp", body.toString(), mapOf("Accept" to "application/json, text/event-stream"), 1500) }.getOrNull() ?: return null
        return when (r.status) {
            200 -> runCatching { JSONObject(r.body).optJSONObject("result")?.optJSONObject("serverInfo") }.getOrNull()
                ?.takeIf { it.optString("name").contains("claudia", ignoreCase = true) }
                ?.let { Found(host, port, open = true, name = it.optString("name"), noAuth = it.optBoolean("no_auth", false)) }
            401 -> if (r.headers["www-authenticate"]?.contains("claudia") == true) Found(host, port, open = false, name = null) else null
            else -> null
        }
    }

    /**
     * Subnetz [prefix] (z. B. `192.168.1.`) absuchen; [skip] = eigene Adressen/Ports. [reachable] und [probeFn] sind für
     * Tests austauschbar. Parallel (64 Threads), kurze Timeouts – typischerweise wenige Sekunden.
     */
    fun scan(prefix: String, http: Http, ports: IntRange = PORTS, hosts: IntRange = 1..254, skip: Set<String> = emptySet(),
             reachable: (String, Int) -> Boolean = { h, p -> portOpen(h, p) },
             probeFn: (String, Int) -> Found? = { h, p -> probe(http, h, p) }, onProgress: (Int, Int) -> Unit = { _, _ -> }): List<Found> {
        val targets = hosts.flatMap { n -> ports.map { "$prefix$n" to it } }.filter { (h, p) -> "$h:$p" !in skip }
        val pool = Executors.newFixedThreadPool(64) { r -> Thread(r, "claudia-lan-scan").apply { isDaemon = true } }
        val done = java.util.concurrent.atomic.AtomicInteger()
        try {
            val jobs = targets.map { (h, p) -> pool.submit(Callable { (if (reachable(h, p)) probeFn(h, p) else null).also { onProgress(done.incrementAndGet(), targets.size) } }) }
            return jobs.mapNotNull { runCatching { it.get(10, TimeUnit.SECONDS) }.getOrNull() }.sortedWith(compareBy({ it.host.substringAfterLast('.').toIntOrNull() ?: 0 }, { it.port }))
        } finally { pool.shutdownNow() }
    }
}
