package app.claudia.mcp

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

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
 * Externe MCP-Server – ausschließlich die Einträge der Konfiguration (`mcp.server.<name>.url`), alle gleichwertig und
 * löschbar. meshchōsei (127.0.0.1:47913) wird nur einmal als Vorlage eingetragen ([TEMPLATES], Merker
 * `mcp_defaults_initialized=true`); ein gelöschter Server kommt nie von selbst zurück. Status: verbunden, Token nötig, nicht erreichbar.
 */
class McpRegistry(private val http: Http, private val config: Config) {
    init { seedTemplates() }

    /**
     * Erststart-Vorlage: [TEMPLATES] einmalig als normale Einträge speichern (auch beim Umstieg von älteren Versionen,
     * in denen meshchōsei fest eingebaut war) und den Merker setzen – danach nie wieder.
     */
    private fun seedTemplates() {
        if (config[DEFAULTS_FLAG] == "true") return
        TEMPLATES.forEach { (n, u) -> if (config.serverUrl(n) == null) config.setServerUrl(n, u) }
        config[DEFAULTS_FLAG] = "true"
    }

    /** DISABLED = vom Nutzer pausiert, CHECKING = gerade wieder eingeschaltet, Prüfung läuft. */
    enum class Status { CONNECTED, NEEDS_TOKEN, OFFLINE, DISABLED, CHECKING }
    data class Server(val name: String, val url: String, val status: Status, val tools: List<McpClient.RemoteTool> = emptyList(), val note: String? = null)

    private val _servers = MutableStateFlow<List<Server>>(emptyList())
    val servers: StateFlow<List<Server>> = _servers
    private val clients = java.util.concurrent.ConcurrentHashMap<String, McpClient>()

    fun client(name: String): McpClient? = clients[name]

    /** Ist [tool] auf [server] ein lesendes Werkzeug? null = Server/Werkzeug unbekannt oder nicht verbunden. */
    fun readOnly(server: String, tool: String): Boolean? =
        _servers.value.firstOrNull { it.name == server && it.status == Status.CONNECTED }?.tools?.firstOrNull { it.name == tool }?.readOnly

    /** Werkzeug aufrufen → (Text, Fehler?). */
    suspend fun call(server: String, tool: String, args: JSONObject): Pair<String, Boolean> {
        if (!config.serverEnabled(server)) return disabledText(server) to true
        val c = clients[server] ?: return "Unbekannter MCP-Server „$server“" to true
        // per Interrupt abbrechbar (Abbrechen/Esc): der blockierende HTTP-Aufruf endet sofort
        return kotlinx.coroutines.runInterruptible(Dispatchers.IO) { try { c.callTool(tool, args) } catch (e: Exception) { (e.message ?: "Fehler") to true } }
            .also { currentCoroutineContext().ensureActive() }
    }

    private fun candidates(): List<Pair<String, String>> = config.externalServers().map { (n, v) -> n to v.first }

    /** Alle Kandidaten prüfen (initialize + tools/list); pausierte werden nicht angesprochen. */
    suspend fun refresh(): List<Server> = withContext(Dispatchers.IO) {
        val list = candidates().map { (name, url) -> if (config.serverEnabled(name)) connect(name, url) else paused(name, url) }
        // während der Prüfung pausiert → nicht wieder als verbunden eintragen
        val result = list.map { if (config.serverEnabled(it.name)) it else paused(it.name, it.url) }
        _servers.value = result
        result
    }

    private fun connect(name: String, url: String): Server {
        val c = McpClient(http, name, url) { config.serverToken(name) }
        clients[name] = c
        return try {
            val tools = c.listTools()
            Server(name, url, Status.CONNECTED, tools, c.serverName)
        } catch (e: McpClient.McpError) {
            Server(name, url, if (e.unauthorized) Status.NEEDS_TOKEN else Status.OFFLINE, note = e.message)
        }
    }

    private fun paused(name: String, url: String): Server { clients.remove(name); return Server(name, url, Status.DISABLED) }

    private fun replace(s: Server) { _servers.value = _servers.value.map { if (it.name == s.name) s else it } }

    /** Server pausieren bzw. wieder einschalten (URL und Token bleiben). Beim Einschalten folgt [check]. */
    fun setEnabled(name: String, on: Boolean) {
        val url = config.serverUrl(name) ?: return
        config.setServerEnabled(name, on)
        replace(if (on) Server(name, url, Status.CHECKING) else paused(name, url))
    }

    /** Nur diesen Server prüfen. */
    suspend fun check(name: String) = withContext(Dispatchers.IO) {
        val url = config.serverUrl(name) ?: return@withContext
        if (!config.serverEnabled(name)) return@withContext
        val s = connect(name, url)
        replace(if (config.serverEnabled(name)) s else paused(name, url))
    }

    private fun disabledText(name: String) = "MCP-Server „$name“ ist deaktiviert (Einstellungen → MCP & Vernetzung)."

    fun setToken(name: String, token: String) { config.setServerToken(name, token.trim()) }

    /** Hat der Nutzer diesen Server selbst eingetragen (bzw. die eingebaute Adresse geändert)? */
    fun isConfigured(name: String): Boolean = config.serverUrl(name) != null

    /** Eingaben prüfen; null = gültig, sonst Fehlertext. */
    fun validate(name: String, url: String): String? = when {
        !Config.isValidServerName(name) -> tr("Name: nur Kleinbuchstaben, Ziffern, - und _ (höchstens 32 Zeichen)")
        else -> Config.checkServerUrl(url)?.let { tr(it) }
    }

    /** Verbindung testen, ohne etwas zu speichern (initialize + tools/list). */
    suspend fun probe(name: String, url: String, token: String?): Server = withContext(Dispatchers.IO) {
        validate(name, url)?.let { return@withContext Server(name, url.trim(), Status.OFFLINE, note = it) }
        val t = token?.trim()?.takeIf { it.isNotEmpty() }
        val c = McpClient(http, name, url.trim()) { t }
        try {
            Server(name, url.trim(), Status.CONNECTED, c.listTools(), c.serverName)
        } catch (e: McpClient.McpError) {
            Server(name, url.trim(), if (e.unauthorized) Status.NEEDS_TOKEN else Status.OFFLINE, note = e.message)
        } catch (e: Exception) {
            Server(name, url.trim(), Status.OFFLINE, note = e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Server dauerhaft eintragen (`mcp.server.<name>.url/.token`) und sofort einbinden. [requireConnection] = nur speichern,
     * wenn der Test klappt (Agenten-Werkzeug); die Oberfläche speichert auch einen gerade nicht erreichbaren Server.
     */
    suspend fun addServer(name: String, url: String, token: String?, requireConnection: Boolean = false): Server {
        validate(name, url)?.let { return Server(name, url.trim(), Status.OFFLINE, note = it) }
        val probe = probe(name, url, token)
        if (requireConnection && probe.status != Status.CONNECTED) return probe
        config.setServer(name, url.trim(), token)
        // Einbinden durch das Modell-Werkzeug (nach Bestätigung) schaltet einen pausierten Eintrag wieder ein
        if (requireConnection) config.setServerEnabled(name, true)
        return refresh().firstOrNull { it.name == name } ?: probe
    }

    /** Eintrag dauerhaft entfernen (URL und Token) – auch meshchōsei bleibt danach gelöscht. */
    suspend fun removeServer(name: String): List<Server> {
        config.removeServer(name)
        config[DEFAULTS_FLAG] = "true"
        clients.remove(name)
        _servers.value = _servers.value.filter { it.name != name }
        return refresh()
    }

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
    fun agentTools(): List<Tool> = listOf(ListTools(), CallTool(), AddServerTool())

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
            return if (t?.readOnly == true || !config.serverEnabled(args.optString("server"))) null
            // schreibende Hardware-/Geräte-Werkzeuge (set_…, send_…, flash_firmware …): immer einzeln bestätigen
            else if (app.claudia.tools.AutoAllow.hardwareTool(args.optString("tool"))) ConfirmRequest(name,
                tr("MCP-Werkzeug aufrufen: {0} → {1}", args.optString("server"), args.optString("tool")),
                tr("Schreibt auf ein Gerät – jede Ausführung einzeln bestätigen.") + "\n" + (args.optJSONObject("arguments") ?: JSONObject()).toString(2), critical = true)
            else ConfirmRequest(name, tr("MCP-Werkzeug aufrufen: {0} → {1}", args.optString("server"), args.optString("tool")),
                (args.optJSONObject("arguments") ?: JSONObject()).toString(2), grants = setOf("mcp_call:${args.optString("server")}/${args.optString("tool")}"))
        }
        override suspend fun run(args: JSONObject): ToolOutput = withContext(Dispatchers.IO) {
            if (!config.serverEnabled(args.getString("server"))) return@withContext ToolOutput(disabledText(args.getString("server")), isError = true)
            val c = clients[args.getString("server")] ?: return@withContext ToolOutput("Unbekannter MCP-Server „${args.getString("server")}“", isError = true)
            try {
                val (text, err) = c.callTool(args.getString("tool"), args.optJSONObject("arguments") ?: JSONObject())
                ToolOutput(clip(text), isError = err)
            } catch (e: Exception) { ToolOutput(e.message ?: "Fehler", isError = true) }
        }
    }

    /**
     * `mcp_add_server`: externen MCP-Server (z. B. meshchōsei Android im WLAN) per URL + Token dauerhaft einbinden –
     * immer nach Bestätigung durch den Nutzer. Gespeichert wird nur, wenn die Verbindung klappt; das Token erscheint
     * weder in der Rückfrage noch im Ergebnis.
     */
    private inner class AddServerTool : Tool {
        override val name = "mcp_add_server"
        override val description = "Bindet einen externen MCP-Server dauerhaft ein (z. B. meshchōsei Android im WLAN: http://192.168.178.163:47913/mcp) " +
            "mit Bearer-Token und listet danach seine Werkzeuge; diese sind anschließend über mcp_call nutzbar. Gleicher Name ersetzt den " +
            "bisherigen Eintrag. Der Nutzer bestätigt."
        override val parameters = params(
            "name" to str("Kurzer Servername: Kleinbuchstaben, Ziffern, - und _, z. B. meshchosei-android"),
            "url" to str("MCP-Endpunkt, z. B. http://192.168.178.163:47913/mcp"),
            "token" to str("Bearer-Token des Servers (leer, falls keins nötig)"),
            required = listOf("name", "url"))

        override fun confirmation(args: JSONObject): ConfirmRequest {
            val n = args.optString("name").trim(); val u = args.optString("url").trim()
            validate(n, u)?.let { throw IllegalArgumentException(it) }
            val t = args.optString("token", "").trim()
            val replaces = config.serverUrl(n)
            return ConfirmRequest(name, tr("MCP-Server einbinden: {0} → {1}", n, u),
                listOfNotNull(
                    tr("Token: {0}", if (t.isEmpty()) tr("keins") else maskToken(t)),
                    replaces?.takeIf { it != u }?.let { tr("Ersetzt bisherige Adresse: {0}", it) },
                    tr("Wird in ~/.config/claudia/config.properties gespeichert.")
                ).joinToString("\n"))
        }

        override suspend fun run(args: JSONObject): ToolOutput {
            val n = args.getString("name").trim(); val u = args.getString("url").trim()
            val s = addServer(n, u, args.optString("token", ""), requireConnection = true)
            return when (s.status) {
                Status.CONNECTED -> ToolOutput(clip("MCP-Server „$n“ ($u) eingebunden und gespeichert – ${s.tools.size} Werkzeuge" +
                    (s.note?.let { " (Server: $it)" } ?: "") + ". Aufruf mit mcp_call(server=\"$n\", tool=…):" +
                    s.tools.joinToString("") { "\n- ${it.name}${if (it.readOnly) " [lesend]" else " [schreibend]"}: ${it.description.take(160)}" }))
                Status.DISABLED, Status.CHECKING -> ToolOutput(disabledText(n), isError = true)
                Status.NEEDS_TOKEN -> ToolOutput("Nicht gespeichert: „$n“ verlangt ein (anderes) Token – ${s.note ?: "Zugriff verweigert"}.", isError = true)
                Status.OFFLINE -> ToolOutput("Nicht gespeichert: „$n“ ist unter $u nicht erreichbar – ${s.note ?: "keine Antwort"}.", isError = true)
            }
        }
    }

    companion object {
        /** Token für Anzeigen kürzen: erste 4 und letzte 4 Zeichen. */
        fun maskToken(t: String): String = if (t.length <= 10) "•".repeat(t.length) else t.take(4) + "…" + t.takeLast(4)

        /** Erststart-Vorlage (einmalig eingetragen, danach ein ganz normaler, löschbarer Eintrag). */
        val TEMPLATES = listOf("meshchosei" to "http://127.0.0.1:47913/mcp")
        /** Merker in config.properties: Vorlagen sind angelegt – gelöschte Server werden nie wieder ergänzt. */
        const val DEFAULTS_FLAG = "mcp_defaults_initialized"
    }
}
