package app.claudia.mcp

import app.claudia.core.Http
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/**
 * MCP-Client (Streamable HTTP, JSON-RPC 2.0): `initialize` → `tools/list` / `tools/call`. Antworten als JSON oder
 * als SSE (`data: {...}`); eine vom Server vergebene `Mcp-Session-Id` wird weitergereicht.
 */
class McpClient(private val http: Http, val name: String, val url: String, private val token: () -> String?) {
    data class RemoteTool(val name: String, val description: String, val readOnly: Boolean, val schema: JSONObject)

    class McpError(msg: String, val unauthorized: Boolean = false) : Exception(msg)

    private val ids = AtomicInteger(1)
    @Volatile private var sessionId: String? = null
    @Volatile var initialized = false; private set
    @Volatile var serverName: String? = null; private set

    private fun headers(): Map<String, String> = buildMap {
        put("Accept", "application/json, text/event-stream")
        token()?.takeIf { it.isNotBlank() }?.let { put("Authorization", "Bearer $it") }      // leer = LAN-Klon ohne Token (--no-auth)
        sessionId?.let { put("Mcp-Session-Id", it) }
        put("MCP-Protocol-Version", PROTOCOL)
    }

    private fun rpc(method: String, params: JSONObject? = null, notify: Boolean = false, timeoutMs: Long = 60_000): JSONObject? {
        val req = JSONObject().put("jsonrpc", "2.0").put("method", method)
        if (!notify) req.put("id", ids.getAndIncrement())
        params?.let { req.put("params", it) }
        val r = http.post(url, req.toString(), headers(), timeoutMs = timeoutMs) ?: throw McpError("$name nicht erreichbar")
        r.headers["mcp-session-id"]?.let { sessionId = it }
        if (r.status == 403 && r.body.contains("expired")) throw McpError("$name: Zeitlimit abgelaufen (403 expired)", unauthorized = true)
        if (r.status == 401 || r.status == 403) throw McpError("$name: Zugriff verweigert (Token fehlt oder falsch)", unauthorized = true)
        if (notify) return null
        if (r.status !in 200..299) throw McpError("$name: HTTP ${r.status}")
        val body = if (r.headers["content-type"]?.contains("event-stream") == true) sseJson(r.body) else r.body
        val o = runCatching { JSONObject(body) }.getOrElse { throw McpError("$name: ungültige Antwort") }
        o.optJSONObject("error")?.let { throw McpError("$name: ${it.optString("message")}") }
        return o.optJSONObject("result") ?: JSONObject()
    }

    fun initialize(): JSONObject {
        val res = rpc("initialize", JSONObject().put("protocolVersion", PROTOCOL).put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "claudia").put("version", app.claudia.AppVersion.NAME)))!!
        serverName = res.optJSONObject("serverInfo")?.optString("name")
        runCatching { rpc("notifications/initialized", notify = true) }
        initialized = true
        return res
    }

    fun listTools(): List<RemoteTool> {
        if (!initialized) initialize()
        val a = rpc("tools/list")!!.optJSONArray("tools") ?: JSONArray()
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            RemoteTool(it.getString("name"), it.optString("description"), it.optJSONObject("annotations")?.optBoolean("readOnlyHint", false) == true,
                it.optJSONObject("inputSchema") ?: JSONObject())
        }
    }

    /** `tools/call` → zusammengefügter Text aller `content`-Teile; isError markiert Fehler. */
    fun callTool(tool: String, args: JSONObject, timeoutMs: Long = 60_000): Pair<String, Boolean> {
        if (!initialized) initialize()
        val res = rpc("tools/call", JSONObject().put("name", tool).put("arguments", args), timeoutMs = timeoutMs)!!
        val parts = res.optJSONArray("content") ?: JSONArray()
        val text = (0 until parts.length()).map { parts.getJSONObject(it) }.joinToString("\n") { p -> p.optString("text", p.toString()) }
        return text to res.optBoolean("isError", false)
    }

    companion object {
        const val PROTOCOL = "2025-03-26"
        /** Letztes `data:`-Ereignis mit JSON-RPC-Antwort aus einem SSE-Strom. */
        fun sseJson(body: String): String = body.lines().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }
            .lastOrNull { it.startsWith("{") && (it.contains("\"result\"") || it.contains("\"error\"")) } ?: "{}"
    }
}
