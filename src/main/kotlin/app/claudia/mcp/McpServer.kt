package app.claudia.mcp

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

/**
 * Streamable-HTTP-MCP-Server für Claude Code: `POST /mcp` mit JSON-RPC 2.0 (initialize, tools/list, tools/call, ping).
 * Nur 127.0.0.1, Bearer-Token Pflicht (Vergleich in konstanter Zeit), fremde `Origin`-Header werden abgewiesen
 * (Schutz vor DNS-Rebinding aus dem Browser). Antwort immer als `application/json` (kein Streaming nötig).
 */
class McpServer(private val token: () -> String, private val tools: () -> List<ServedTool>, val port: Int = DEFAULT_PORT,
                /** Ausweich-Ports, falls [port] belegt ist (weitere CLAUDiA-Instanz). Standard: 47920..47929; Port 0 = beliebig (Tests). */
                val candidates: List<Int> = if (port == 0) listOf(0) else (port until port + RANGE_SIZE).toList()) {
    private var server: HttpServer? = null
    val actualPort: Int get() = server?.address?.port ?: port
    val running: Boolean get() = server != null
    val url: String get() = "http://127.0.0.1:$actualPort/mcp"

    /** Ersten freien Port aus [candidates] belegen; alle belegt → java.net.BindException. */
    fun start() {
        if (server != null) return
        var last: Exception? = null
        val s = candidates.firstNotNullOfOrNull { p ->
            try { HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), p), 16) } catch (e: java.io.IOException) { last = e; null }
        } ?: throw java.net.BindException("Alle Ports ${candidates.first()}..${candidates.last()} belegt" + (last?.message?.let { " ($it)" } ?: ""))
        s.createContext("/mcp") { ex -> runCatching { handle(ex) }.onFailure { runCatching { send(ex, 500, JSONObject().put("error", "intern").toString()) } } }
        s.executor = Executors.newFixedThreadPool(4) { r -> Thread(r, "claudia-mcp").apply { isDaemon = true } }
        s.start()
        server = s
    }

    fun stop() { server?.stop(0); server = null }

    private fun send(ex: HttpExchange, status: Int, body: String) {
        val b = body.toByteArray()
        ex.responseHeaders.add("Content-Type", "application/json")
        if (b.isEmpty()) ex.sendResponseHeaders(status, -1) else { ex.sendResponseHeaders(status, b.size.toLong()); ex.responseBody.use { it.write(b) } }
        ex.close()
    }

    private fun handle(ex: HttpExchange) {
        val origin = ex.requestHeaders.getFirst("Origin")
        if (origin != null && !Regex("""^https?://(127\.0\.0\.1|localhost|\[::1])(:\d+)?$""").matches(origin)) return send(ex, 403, """{"error":"origin"}""")
        if (!authorized(ex.requestHeaders.getFirst("Authorization"), token())) {
            ex.responseHeaders.add("WWW-Authenticate", "Bearer realm=\"claudia\"")
            return send(ex, 401, """{"error":"unauthorized"}""")
        }
        when (ex.requestMethod) {
            "POST" -> {}
            "DELETE" -> return send(ex, 200, "")
            else -> { ex.responseHeaders.add("Allow", "POST"); return send(ex, 405, "") }
        }
        val req = runCatching { JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8)) }.getOrNull()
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
                    .put("serverInfo", JSONObject().put("name", "claudia").put("version", app.claudia.AppVersion.NAME))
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
        val SUPPORTED = listOf("2025-06-18", "2025-03-26", "2024-11-05")
        const val INSTRUCTIONS = "CLAUDiA ist ein lokaler KI-Coding- & System-Agent. get_claudia_status zeigt Modell, Arbeitsordner, Git-Stand und " +
            "verbundene MCP-Server; get_claudia_history die letzten Prompts, Werkzeugaufrufe, Dateiänderungen und Antworten. Mit " +
            "post_claudia_review kannst du einen Prüfhinweis oder Verbesserungsvorschlag direkt in CLAUDiAs Oberfläche schreiben. " +
            "claudia_hello ist der Handshake zwischen CLAUDiA-Instanzen; delegate_task/delegate_result übergeben einen Teilauftrag und holen das Ergebnis ab."

        fun authorized(header: String?, expected: String): Boolean {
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
