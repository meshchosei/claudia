package app.claudia.mcp

import app.claudia.i18n.tr
import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Tool
import app.claudia.tools.ToolOutput
import app.claudia.tools.clip
import app.claudia.tools.params
import app.claudia.tools.str
import app.claudia.tools.obj
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Externe MCP-Server: bekannte lokale Adressen (z. B. meshchōsei auf 127.0.0.1:47913) werden automatisch geprüft,
 * weitere stehen in der Konfiguration (`mcp.<name>.url`). Status: verbunden, Token nötig, nicht erreichbar.
 */
class McpRegistry(private val http: Http, private val config: Config) {
    enum class Status { CONNECTED, NEEDS_TOKEN, OFFLINE }
    data class Server(val name: String, val url: String, val status: Status, val tools: List<McpClient.RemoteTool> = emptyList(), val note: String? = null)

    private val _servers = MutableStateFlow<List<Server>>(emptyList())
    val servers: StateFlow<List<Server>> = _servers
    private val clients = mutableMapOf<String, McpClient>()

    fun client(name: String): McpClient? = clients[name]

    /** Ist [tool] auf [server] ein lesendes Werkzeug? null = Server/Werkzeug unbekannt oder nicht verbunden. */
    fun readOnly(server: String, tool: String): Boolean? =
        _servers.value.firstOrNull { it.name == server && it.status == Status.CONNECTED }?.tools?.firstOrNull { it.name == tool }?.readOnly

    /** Werkzeug aufrufen → (Text, Fehler?). */
    suspend fun call(server: String, tool: String, args: JSONObject): Pair<String, Boolean> = withContext(Dispatchers.IO) {
        val c = clients[server] ?: return@withContext "Unbekannter MCP-Server „$server“" to true
        try { c.callTool(tool, args) } catch (e: Exception) { (e.message ?: "Fehler") to true }
    }

    private fun candidates(): List<Pair<String, String>> {
        val known = KNOWN.toMutableList()
        config.externalServers().forEach { (n, v) -> known.removeAll { it.first == n }; known += n to v.first }
        return known
    }

    /** Alle Kandidaten prüfen (initialize + tools/list). */
    suspend fun refresh(): List<Server> = withContext(Dispatchers.IO) {
        val list = candidates().map { (name, url) ->
            val c = McpClient(http, name, url) { config["mcp.$name.token"] }
            clients[name] = c
            try {
                val tools = c.listTools()
                Server(name, url, Status.CONNECTED, tools, c.serverName)
            } catch (e: McpClient.McpError) {
                Server(name, url, if (e.unauthorized) Status.NEEDS_TOKEN else Status.OFFLINE, note = e.message)
            }
        }
        _servers.value = list
        list
    }

    fun setToken(name: String, token: String) { config.setServerToken(name, token.trim()) }

    /**
     * Token aus meshchōsei übernehmen – nur auf ausdrücklichen Klick des Nutzers: liest `bridge_token` aus den
     * Java-Preferences von meshchōsei (`~/.java/.userPrefs/com/meshcore/desktop/prefs.xml`).
     */
    fun importMeshchoseiToken(home: File = File(System.getProperty("user.home"))): Boolean {
        val f = File(home, ".java/.userPrefs/com/meshcore/desktop/prefs.xml")
        val t = runCatching { Regex("""key="bridge_token" value="([0-9a-f]{32,})"""").find(f.readText())?.groupValues?.get(1) }.getOrNull() ?: return false
        setToken("meshchosei", t); return true
    }

    /** Werkzeuge für den Agenten: Liste und Aufruf entfernter MCP-Werkzeuge. */
    fun agentTools(): List<Tool> = listOf(ListTools(), CallTool())

    private inner class ListTools : Tool {
        override val name = "mcp_list_tools"
        override val description = "Listet verbundene MCP-Server und ihre Werkzeuge (Name, Beschreibung, nur lesend?)."
        override val parameters = params("server" to str("Servername, leer = alle"))
        override fun confirmation(args: JSONObject): ConfirmRequest? = null
        override suspend fun run(args: JSONObject): ToolOutput {
            val want = args.optString("server", "")
            val s = _servers.value.filter { want.isBlank() || it.name == want }
            if (s.isEmpty()) return ToolOutput("Kein solcher MCP-Server. Bekannt: ${_servers.value.joinToString { it.name }}", isError = true)
            return ToolOutput(clip(s.joinToString("\n\n") { sv ->
                "${sv.name} (${sv.url}) – ${sv.status}" + sv.tools.joinToString("") { "\n- ${it.name}${if (it.readOnly) " [lesend]" else " [schreibend]"}: ${it.description.take(200)}" }
            }))
        }
    }

    private inner class CallTool : Tool {
        override val name = "mcp_call"
        override val description = "Ruft ein Werkzeug eines verbundenen MCP-Servers auf. Nicht-lesende Werkzeuge brauchen die Bestätigung des Nutzers."
        override val parameters = params("server" to str("Servername"), "tool" to str("Werkzeugname"), "arguments" to obj("Argumente als Objekt"), required = listOf("server", "tool"))
        override fun confirmation(args: JSONObject): ConfirmRequest? {
            val sv = _servers.value.firstOrNull { it.name == args.optString("server") }
            val t = sv?.tools?.firstOrNull { it.name == args.optString("tool") }
            return if (t?.readOnly == true) null
            else ConfirmRequest(name, tr("MCP-Werkzeug aufrufen: {0} → {1}", args.optString("server"), args.optString("tool")),
                (args.optJSONObject("arguments") ?: JSONObject()).toString(2), grants = setOf("mcp_call:${args.optString("server")}/${args.optString("tool")}"))
        }
        override suspend fun run(args: JSONObject): ToolOutput = withContext(Dispatchers.IO) {
            val c = clients[args.getString("server")] ?: return@withContext ToolOutput("Unbekannter MCP-Server „${args.getString("server")}“", isError = true)
            try {
                val (text, err) = c.callTool(args.getString("tool"), args.optJSONObject("arguments") ?: JSONObject())
                ToolOutput(clip(text), isError = err)
            } catch (e: Exception) { ToolOutput(e.message ?: "Fehler", isError = true) }
        }
    }

    companion object {
        /** Automatisch geprüfte lokale MCP-Server. */
        val KNOWN = listOf("meshchosei" to "http://127.0.0.1:47913/mcp")
    }
}
