package app.claudia.mcp

import app.claudia.core.SecureLock
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Ein Werkzeug, das CLAUDiA über MCP anbietet. */
class ServedTool(val name: String, val description: String, val inputSchema: JSONObject, val readOnly: Boolean, val handler: (JSONObject) -> JSONObject)

/** Private bzw. lokale Absender für den LAN-Betrieb ohne Token (`--no-auth`). */
object LanGuard {
    /** 127.0.0.0/8, ::1, 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16 und IPv6 Unique-Local (fc00::/7); sonst false. */
    fun isPrivate(a: java.net.InetAddress?): Boolean {
        if (a == null) return false
        if (a.isLoopbackAddress || a.isSiteLocalAddress) return true
        val b = a.address
        if (a is java.net.Inet6Address) {
            if ((b[0].toInt() and 0xfe) == 0xfc) return true
            if (b.take(10).all { it.toInt() == 0 } && (b[10].toInt() and 0xff) == 0xff && (b[11].toInt() and 0xff) == 0xff)
                return isPrivate(java.net.InetAddress.getByAddress(b.copyOfRange(12, 16)))
        }
        return false
    }
    fun isPrivate(host: String): Boolean = runCatching { isPrivate(java.net.InetAddress.getByName(host)) }.getOrDefault(false)
}

/**
 * Streamable-HTTP-MCP-Server für Claude Code: `POST /mcp` mit JSON-RPC 2.0 (initialize, tools/list, tools/call, ping).
 * Nur 127.0.0.1, Bearer-Token Pflicht (Vergleich in konstanter Zeit), fremde `Origin`-Header werden abgewiesen
 * (Schutz vor DNS-Rebinding aus dem Browser). Antwort immer als `application/json` (kein Streaming nötig).
 */
class McpServer(private val token: () -> String, private val tools: () -> List<ServedTool>, val port: Int = DEFAULT_PORT,
                /** Ausweich-Ports, falls [port] belegt ist (weitere CLAUDiA-Instanz). Standard: 47920..47929; Port 0 = beliebig (Tests). */
                val candidates: List<Int> = if (port == 0) listOf(0) else (port until port + RANGE_SIZE).toList(),
                /** true = auf allen Schnittstellen (LAN-Modus, 0.0.0.0), sonst nur 127.0.0.1. */
                private val lan: () -> Boolean = { false },
                /** Weitere gültige Bearer-Tokens (z. B. Team-Token aus dem LAN-Team-Secret). */
                private val extraTokens: () -> List<String> = { emptyList() },
                private val now: () -> Long = System::currentTimeMillis,
                /** Abgesicherter Klon: nur der eincompilierte Schlüssel, nach Ablauf 403 (expired). */
                private val lock: SecureLock = SecureLock.NONE,
                /** Wird einmal aufgerufen, sobald eine Anfrage nach Ablauf eintrifft (Klon beendet sich). */
                private val onExpired: () -> Unit = {},
                /**
                 * LAN ohne Token (`--no-auth` / `lan_no_auth=true`): Anfragen aus privaten Netzen brauchen keinen Bearer-Token,
                 * alle übrigen Absender werden dann strikt abgewiesen (403) – auch mit gültigem Token. Nie bei abgesicherten Klonen.
                 */
                private val noAuth: () -> Boolean = { false }) {
    private val expiredSignalled = java.util.concurrent.atomic.AtomicBoolean(false)
    private var server: HttpServer? = null
    val actualPort: Int get() = server?.address?.port ?: port
    val running: Boolean get() = server != null
    val url: String get() = "http://127.0.0.1:$actualPort/mcp"
    /** Lauscht der Server gerade auf allen Schnittstellen? */
    @Volatile var boundLan: Boolean = false; private set

    /** Ersten freien Port aus [candidates] belegen; alle belegt → java.net.BindException. */
    @Synchronized fun start() {
        if (server != null) return
        var last: Exception? = null
        val s = candidates.firstNotNullOfOrNull { p ->
            try { HttpServer.create(if (lan()) InetSocketAddress(p) else InetSocketAddress(InetAddress.getLoopbackAddress(), p), 16) } catch (e: java.io.IOException) { last = e; null }
        } ?: throw java.net.BindException("Alle Ports ${candidates.first()}..${candidates.last()} belegt" + (last?.message?.let { " ($it)" } ?: ""))
        s.createContext("/mcp") { ex -> runCatching { handle(ex) }.onFailure { runCatching { send(ex, 500, JSONObject().put("error", "intern").toString()) } } }
        s.executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "claudia-mcp").apply { isDaemon = true } }
        s.start()
        server = s
        boundLan = lan()
    }

    /** Herunterfahren und Port freigeben. */
    @Synchronized fun stop() {
        val s = server ?: return
        s.stop(0); (s.executor as? java.util.concurrent.ExecutorService)?.shutdown()
        server = null; boundLan = false
    }

    /** Neu starten (z. B. nach Wechsel lokal ↔ LAN); bevorzugt wieder auf demselben Port. */
    @Synchronized fun restart() { stop(); start() }

    /** Fehlversuche je Absender (gegen Token-Raten, wichtig im LAN-Modus). */
    private val failures = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<Long>>()

    private fun blocked(addr: String): Boolean = failures[addr]?.let { q -> synchronized(q) { q.removeIf { now() - it > FAIL_WINDOW_MS }; q.size >= MAX_FAILURES } } ?: false
    private fun fail(addr: String) {
        // Tabelle begrenzt halten (viele Absender im LAN): abgelaufene Einträge beim Wachsen entfernen
        if (failures.size > MAX_TRACKED) failures.entries.removeIf { (_, q) -> synchronized(q) { q.removeIf { now() - it > FAIL_WINDOW_MS }; q.isEmpty() } }
        val q = failures.getOrPut(addr) { ArrayDeque() }; synchronized(q) { q.addLast(now()); while (q.size > MAX_FAILURES) q.removeFirst() }
    }

    private fun send(ex: HttpExchange, status: Int, body: String) {
        val b = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        if (b.isEmpty()) ex.sendResponseHeaders(status, -1) else { ex.sendResponseHeaders(status, b.size.toLong()); ex.responseBody.use { it.write(b) } }
        ex.close()
    }

    private fun handle(ex: HttpExchange) {
        if (lock.expired(now())) {
            send(ex, 403, """{"error":"expired"}""")
            if (expiredSignalled.compareAndSet(false, true)) onExpired()
            return
        }
        val origin = ex.requestHeaders.getFirst("Origin")
        if (origin != null && !Regex("""^https?://(127\.0\.0\.1|localhost|\[::1])(:\d+)?$""").matches(origin)) return send(ex, 403, """{"error":"origin"}""")
        val from = ex.remoteAddress?.address?.hostAddress ?: "?"
        if (blocked(from)) return send(ex, 429, """{"error":"too many failed attempts"}""")
        val header = ex.requestHeaders.getFirst("Authorization")
        val open = !lock.active && noAuth()
        if (open && !LanGuard.isPrivate(ex.remoteAddress?.address)) return send(ex, 403, """{"error":"lan only"}""")
        val ok = if (open) true else if (lock.active) lock.check(header, now()) == SecureLock.Verdict.OK
            else authorized(header, token()) || extraTokens().any { authorized(header, it) }
        if (!ok) {
            // Port-Suche der Mutter (lokal, markiert) zählt nicht als Token-Raten – sonst sperrte sie fremde Instanzen aus
            val probe = ex.remoteAddress?.address?.isLoopbackAddress == true && ex.requestHeaders.getFirst(PROBE_HEADER) == "1"
            if (!probe) fail(from)
            ex.responseHeaders.add("WWW-Authenticate", if (lock.quiet) "Bearer" else "Bearer realm=\"claudia\"")
            return send(ex, 401, """{"error":"unauthorized"}""")
        }
        when (ex.requestMethod) {
            "POST" -> {}
            "DELETE" -> return send(ex, 200, "")
            else -> { ex.responseHeaders.add("Allow", "POST"); return send(ex, 405, "") }
        }
        val declared = ex.requestHeaders.getFirst("Content-Length")?.toLongOrNull()
        if (declared != null && declared > MAX_BODY) return send(ex, 413, """{"error":"request too large"}""")
        val raw = ex.requestBody.readNBytes(MAX_BODY + 1)
        if (raw.size > MAX_BODY) return send(ex, 413, """{"error":"request too large"}""")
        val req = runCatching { JSONObject(raw.toString(Charsets.UTF_8)) }.getOrNull()
            ?: return send(ex, 400, error(null, -32700, "Parse error").toString())
        val resp = dispatch(req) ?: return send(ex, 202, "")
        send(ex, 200, resp.toString())
    }

    /** JSON-RPC verarbeiten; null bei Benachrichtigungen (ohne id). */
    fun dispatch(req: JSONObject): JSONObject? {
        val id = req.opt("id")
        val method = req.optString("method")
        if (id == null || req.isNull("id")) return null
        val params = req.optJSONObject("params") ?: JSONObject()
        return try {
            val result = when (method) {
                "initialize" -> JSONObject().put("protocolVersion", params.optString("protocolVersion").takeIf { it in SUPPORTED } ?: SUPPORTED.first())
                    .put("capabilities", JSONObject().put("tools", JSONObject()))
                    .put("serverInfo", JSONObject().put("name", "claudia").put("version", app.claudia.AppVersion.NAME)
                        .apply { if (!lock.active && noAuth()) put("no_auth", true) })
                    .put("instructions", INSTRUCTIONS)
                "ping" -> JSONObject()
                "tools/list" -> JSONObject().put("tools", JSONArray(tools().map { t ->
                    JSONObject().put("name", t.name).put("description", t.description).put("inputSchema", t.inputSchema)
                        .put("annotations", JSONObject().put("readOnlyHint", t.readOnly).put("destructiveHint", false).put("openWorldHint", false))
                }))
                "tools/call" -> {
                    val t = tools().firstOrNull { it.name == params.optString("name") } ?: return error(id, -32602, "Unbekanntes Werkzeug „${params.optString("name")}“")
                    val out = runCatching { t.handler(params.optJSONObject("arguments") ?: JSONObject()) }
                    JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text",
                        out.getOrElse { JSONObject().put("error", it.message ?: "Fehler") }.toString(2))))
                        .put("isError", out.isFailure)
                }
                else -> return error(id, -32601, "Methode nicht unterstützt: $method")
            }
            JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)
        } catch (e: Exception) { error(id, -32603, e.message ?: "Fehler") }
    }

    private fun error(id: Any?, code: Int, msg: String) =
        JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL).put("error", JSONObject().put("code", code).put("message", msg))

    companion object {
        const val DEFAULT_PORT = 47920
        /** Ports 47920..47929: bis zu zehn gleichzeitige CLAUDiA-Instanzen. */
        const val RANGE_SIZE = 10
        /** `--port <n>` belegt → bis zu so viele Folgeports probieren (lokale Klone 47930 … 47949). */
        const val FALLBACK_SPAN = 20
        /** Kennzeichen der Klon-Port-Suche (nur von 127.0.0.1 wirksam). */
        const val PROBE_HEADER = "X-Claudia-Probe"

        /**
         * Ausweich-Ports: [strict] (`--strict-port`) bzw. Port 0 → nur genau dieser; ausdrücklicher `--port` ([explicit]) →
         * [FALLBACK_SPAN] Folgeports; sonst 47920..47929 für Mutter und Schwestern.
         */
        fun candidates(port: Int, explicit: Boolean = false, strict: Boolean = false): List<Int> = when {
            strict || port == 0 -> listOf(port)
            else -> (port until minOf(port + (if (explicit) FALLBACK_SPAN else RANGE_SIZE), 65536)).toList()
        }
        /** Nach so vielen falschen Tokens in [FAIL_WINDOW_MS] wird ein Absender vorübergehend abgewiesen. */
        const val MAX_FAILURES = 20
        /** Höchstens so viele Absender in der Fehlversuch-Tabelle (darüber werden abgelaufene entfernt). */
        const val MAX_TRACKED = 4096
        /** Größte JSON-RPC-Anfrage (Bytes) – größere werden mit 413 abgewiesen, bevor sie im Speicher landen. */
        const val MAX_BODY = 16 * 1024 * 1024
        const val FAIL_WINDOW_MS = 10 * 60_000L
        val SUPPORTED = listOf("2025-06-18", "2025-03-26", "2024-11-05")
        const val INSTRUCTIONS = "CLAUDiA ist eine lokale KI-Coding- & System-Schwester. get_claudia_status zeigt Modell, Arbeitsordner, Git-Stand und " +
            "verbundene MCP-Server; get_claudia_history die letzten Prompts, Werkzeugaufrufe, Dateiänderungen und Antworten. Mit " +
            "post_claudia_review kannst du einen Prüfhinweis oder Verbesserungsvorschlag direkt in CLAUDiAs Oberfläche schreiben. " +
            "claudia_hello ist der Handshake zwischen CLAUDiA-Instanzen; delegate_task/delegate_result übergeben einen Teilauftrag und holen das Ergebnis ab."

        fun authorized(header: String?, expected: String): Boolean {
            if (expected.length < 16) return false
            val given = header?.trim()?.takeIf { it.startsWith("Bearer ", true) }?.substring(7)?.trim() ?: return false
            return MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())
        }

        /** Befehl für Claude Code (`claude mcp add`). */
        fun claudeCodeCommand(url: String, token: String) = "claude mcp add --transport http claudia $url --header \"Authorization: Bearer $token\""

        /** JSON-Eintrag für `.mcp.json` / Claude Desktop. */
        fun mcpJson(url: String, token: String): String = JSONObject().put("mcpServers", JSONObject().put("claudia",
            JSONObject().put("type", "http").put("url", url).put("headers", JSONObject().put("Authorization", "Bearer $token")))).toString(2)
    }
}
