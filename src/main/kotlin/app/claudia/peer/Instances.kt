package app.claudia.peer

import app.claudia.core.Http
import app.claudia.mcp.McpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom

/** Eintrag einer laufenden CLAUDiA-Instanz in `~/.config/claudia/instances/<id>.json`. */
data class InstanceEntry(val id: String, val pid: Long, val port: Int, val token: String, val startedMs: Long) {
    val url: String get() = "http://127.0.0.1:$port/mcp"
    fun toJson(): JSONObject = JSONObject().put("id", id).put("pid", pid).put("port", port).put("token", token).put("started_ms", startedMs)

    companion object {
        fun parse(o: JSONObject): InstanceEntry? = runCatching {
            InstanceEntry(o.getString("id"), o.getLong("pid"), o.getInt("port"), o.getString("token"), o.optLong("started_ms"))
        }.getOrNull()?.takeIf { it.id.matches(ID_RE) && it.port in 1..65535 && it.token.isNotBlank() }
    }
}

private val ID_RE = Regex("[a-z0-9-]{3,40}")

/**
 * Verzeichnis der laufenden Instanzen: jede Instanz schreibt nach dem Start ihres MCP-Servers Port + Token in eine
 * eigene Datei (Rechte 0600, Ordner 0700). Beim Lesen werden Einträge toter Prozesse (PID-Prüfung) und kaputte Dateien
 * entfernt.
 */
class InstanceRegistry(
    val dir: File,
    val selfId: String = newId(),
    val selfPid: Long = ProcessHandle.current().pid(),
    private val alive: (Long) -> Boolean = ::pidAlive,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val selfFile get() = File(dir, "$selfId.json")

    fun register(port: Int, token: String): InstanceEntry {
        val e = InstanceEntry(selfId, selfPid, port, token, now())
        dir.mkdirs()
        runCatching { Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwx------")) }
        val tmp = File(dir, ".$selfId.tmp")
        tmp.writeText(e.toJson().toString(2))
        runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        if (!tmp.renameTo(selfFile)) { selfFile.writeText(tmp.readText()); tmp.delete() }
        return e
    }

    fun unregister() { selfFile.delete() }

    /** Alle Einträge lebender Instanzen (ohne diese); tote und unlesbare werden dabei gelöscht. */
    fun others(): List<InstanceEntry> = all().filter { it.id != selfId }

    fun all(): List<InstanceEntry> = (dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray()).sortedBy { it.name }.mapNotNull { f ->
        val e = runCatching { InstanceEntry.parse(JSONObject(f.readText())) }.getOrNull()
        when {
            e == null || "${e.id}.json" != f.name -> { f.delete(); null }
            e.id != selfId && !alive(e.pid) -> { f.delete(); null }
            else -> e
        }
    }

    companion object {
        fun newId(): String = "c" + ByteArray(3).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        fun pidAlive(pid: Long): Boolean = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
    }
}

/** Eine per `claudia_hello` erkannte Schwester-Instanz. */
data class Peer(val id: String, val port: Int, val model: String?, val workspace: String?, val status: String, val version: String?, val lastSeenMs: Long) {
    val ready: Boolean get() = status == STATUS_READY
    val url: String get() = "http://127.0.0.1:$port/mcp"
}

const val STATUS_READY = "ready"
const val STATUS_BUSY = "busy"

/**
 * Schwester-Instanzen per MCP-Handshake: für jeden Eintrag in [registry] `claudia_hello` aufrufen (mit den eigenen Daten,
 * damit auch die Gegenseite uns sofort kennt). Nicht antwortende Instanzen fallen aus der Liste.
 */
class PeerNetwork(
    val registry: InstanceRegistry,
    private val http: Http,
    /** Eigene Hello-Daten: instance_id, port, model, workspace, status. */
    private val selfInfo: () -> JSONObject,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _peers = MutableStateFlow<List<Peer>>(emptyList())
    val peers: StateFlow<List<Peer>> = _peers
    private val clients = java.util.concurrent.ConcurrentHashMap<String, McpClient>()

    private fun client(e: InstanceEntry): McpClient =
        clients.compute(e.id) { _, c -> if (c != null && c.url == e.url) c else McpClient(http, "claudia-${e.id}", e.url) { e.token } }!!

    private fun clientFor(id: String): McpClient? = clients[id] ?: registry.others().firstOrNull { it.id == id }?.let { client(it) }

    /** Alle bekannten Instanzen begrüßen → neue Peer-Liste. */
    suspend fun refresh(): List<Peer> = withContext(Dispatchers.IO) {
        val list = registry.others().mapNotNull { e ->
            runCatching {
                val (text, err) = client(e).callTool("claudia_hello", selfInfo())
                if (err) null else parseHello(JSONObject(text), now())?.takeIf { it.id == e.id }
            }.getOrNull()
        }
        clients.keys.retainAll(list.map { it.id }.toSet())
        _peers.value = list
        list
    }

    /** Gegenseite hat uns begrüßt: sofort eintragen bzw. aktualisieren (ohne auf den nächsten Durchlauf zu warten). */
    fun noteHello(args: JSONObject) {
        val p = parseHello(args, now()) ?: return
        if (p.id == registry.selfId) return
        _peers.value = (_peers.value.filter { it.id != p.id } + p).sortedBy { it.port }
    }

    /** Ein Werkzeug einer Schwester-Instanz aufrufen → JSON-Ergebnis; Fehler als Exception mit Klartext. */
    suspend fun call(id: String, tool: String, args: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val c = clientFor(id) ?: error("Instanz „$id“ nicht (mehr) erreichbar")
        val (text, err) = c.callTool(tool, args)
        val o = runCatching { JSONObject(text) }.getOrElse { JSONObject().put("text", text) }
        if (err) error(o.optString("error", text))
        o
    }

    companion object {
        fun parseHello(o: JSONObject, nowMs: Long): Peer? {
            val id = o.optString("instance_id").takeIf { it.matches(ID_RE) } ?: return null
            val port = o.optInt("port", -1).takeIf { it in 1..65535 } ?: return null
            val status = o.optString("status").takeIf { it == STATUS_READY || it == STATUS_BUSY } ?: STATUS_BUSY
            return Peer(id, port, o.optString("model").takeIf { it.isNotBlank() }, o.optString("workspace").takeIf { it.isNotBlank() }, status,
                o.optString("version").takeIf { it.isNotBlank() }, nowMs)
        }
    }
}

/** Teilauftrag, den diese Instanz von einer Schwester-Instanz bekommen hat. */
data class DelegatedTask(val id: String, val from: String, val task: String, val state: State = State.RUNNING, val answer: String? = null,
                         val error: String? = null, val startedMs: Long = System.currentTimeMillis(), val doneMs: Long? = null) {
    enum class State { RUNNING, DONE, FAILED }
    fun toJson(self: String): JSONObject = JSONObject().put("task_id", id).put("instance_id", self).put("status", state.name.lowercase())
        .putOpt("answer", answer).putOpt("error", error)
}
