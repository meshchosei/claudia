package app.claudia.peer

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

import app.claudia.core.Http
import app.claudia.i18n.tr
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

/** Wie eine Schwester-Instanz erreicht wird. */
/** SECURE = gebauter abgesicherter Headless-Klon (kein `claudia_hello`, Verbindung direkt per Bearer-MCP-Aufruf). */
enum class PeerKind { LOCAL, LAN, REMOTE, SECURE }

/** Ein Ziel für den Handshake: MCP-URL, Bearer-Token, Art; [expectedId] = bekannte Instanz-ID (lokal/LAN), sonst egal. */
data class PeerTarget(val url: String, val token: String, val kind: PeerKind, val expectedId: String? = null, val label: String? = null)

/** Eine per `claudia_hello` erkannte Schwester-Instanz. */
data class Peer(val id: String, val port: Int, val model: String?, val workspace: String?, val status: String, val version: String?, val lastSeenMs: Long,
                val url: String = "http://127.0.0.1:$port/mcp", val kind: PeerKind = PeerKind.LOCAL, val label: String? = null,
                /** Ablauf des Klon-Schlüssels (Epoch-ms, 0 = unbegrenzt/unbekannt) – aus clone_status. */
                val expiresAt: Long = 0, val hostname: String? = null,
                /** mother / sister / clone (aus claudia_hello); null = ältere Version oder abgesicherter Klon. */
                val role: String? = null,
                /** Modell-IDs aus dem Katalog des Klons (aus claudia_hello bzw. clone_status; leer = unbekannt). */
                val models: List<String> = emptyList()) {
    val ready: Boolean get() = status == STATUS_READY
    /** Host aus der URL (für Anzeige). */
    val host: String get() = runCatching { java.net.URI(url).host?.removeSurrounding("[", "]") }.getOrNull() ?: "?"
    /**
     * Anzeigename für Meldungen: eingetragener Name (z. B. `bunker`, `vserver`), sonst der Hostname (ohne Domain); nur
     * Schwestern auf demselben Rechner (gleicher Hostname) behalten ihre Instanz-ID.
     */
    fun displayName(): String = label?.takeIf { it.isNotBlank() && !(it == host && hostname != null) }     // Name = nur die IP → lieber Hostname
        ?: hostname?.substringBefore('.')?.takeIf { it.isNotBlank() && kind != PeerKind.LOCAL } ?: label?.takeIf { it.isNotBlank() } ?: id

    /** Typ für Meldungen: per Adresse eingetragene Klone im privaten Netz zählen als LAN (ohne DNS-Abfrage). */
    fun typeLabel(): String = if (kind == PeerKind.REMOTE && lanAddress(host)) tr("LAN") else kindLabel()

    /** Einheitliche Verbindungsmeldung: `Klon <Name> verbunden (<Typ> · <Adresse:Port> · <aktives Modell>)`. */
    fun connectedText(): String = app.claudia.i18n.tr("Klon {0} verbunden ({1})", displayName(),
        listOfNotNull(typeLabel(), "${if (':' in host) "[$host]" else host}:$port", model).joinToString(" · "))

    fun kindLabel(): String = when (kind) { PeerKind.LOCAL -> tr("lokal"); PeerKind.LAN -> tr("LAN"); PeerKind.REMOTE -> tr("Remote"); PeerKind.SECURE -> tr("Abgesichert") }
}

const val STATUS_READY = "ready"
const val STATUS_BUSY = "busy"

/**
 * Schwester-Instanzen per MCP-Handshake: für jeden Eintrag in [registry] (lokal) und jedes Ziel aus [extra] (LAN mit
 * Team-Token, Remote-Klonen mit Token) `claudia_hello` aufrufen – mit den eigenen Daten, damit auch die Gegenseite uns
 * sofort kennt. Nicht antwortende Instanzen fallen aus der Liste.
 */
class PeerNetwork(
    val registry: InstanceRegistry,
    private val http: Http,
    /** Eigene Hello-Daten: instance_id, port, model, workspace, status. */
    private val selfInfo: () -> JSONObject,
    private val now: () -> Long = System::currentTimeMillis,
    /** Weitere Ziele (LAN, Remote). */
    private val extra: () -> List<PeerTarget> = { emptyList() },
) {
    private val _peers = MutableStateFlow<List<Peer>>(emptyList())
    val peers: StateFlow<List<Peer>> = _peers
    /** URL → Client (Token je Ziel). */
    private val clients = java.util.concurrent.ConcurrentHashMap<String, McpClient>()

    private fun client(t: PeerTarget): McpClient = clients.getOrPut(t.url) { McpClient(http, "claudia", t.url) { t.token } }

    fun targets(): List<PeerTarget> = (registry.others().map { PeerTarget(it.url, it.token, PeerKind.LOCAL, it.id) } + extra()).distinctBy { it.url }

    /**
     * Ein Ziel begrüßen → Peer (oder Fehler mit Klartext). Für „Testen“ in der Oberfläche. Abgesicherte Klone (Tarnkappe,
     * kein `claudia_hello`) und manuelle Remote-Klone, die nicht grüßen, werden direkt per Bearer-MCP-Aufruf verbunden.
     */
    fun hello(t: PeerTarget): Peer {
        if (t.kind == PeerKind.SECURE) return direct(t)
        return try { greet(t) } catch (e: McpClient.McpError) {
            if (t.kind == PeerKind.REMOTE && !e.unauthorized) direct(t) else throw e
        } catch (e: IllegalStateException) { if (t.kind == PeerKind.REMOTE) direct(t) else throw e }
    }

    /**
     * Direkt verbinden: `initialize` + `tools/list` mit `Authorization: Bearer <token>` – HTTP 200 = verbunden. Details
     * (ID, Modell, Arbeitsordner, Restlaufzeit) aus `clone_status`, falls der Klon es anbietet.
     */
    fun direct(t: PeerTarget): Peer {
        val c = McpClient(http, "claudia", t.url) { t.token }
        val tools = c.listTools().map { it.name }
        val s = if (CloneAdmin.STATUS in tools) runCatching { JSONObject(c.callTool(CloneAdmin.STATUS, JSONObject()).first) }.getOrNull() else null
        val port = s?.optInt("port", -1)?.takeIf { it in 1..65535 } ?: runCatching { java.net.URI(t.url).port }.getOrDefault(-1).takeIf { it in 1..65535 } ?: 0
        val id = s?.optString("instance_id")?.takeIf { it.matches(ID_RE) }
            ?: ("remote-" + (runCatching { java.net.URI(t.url).host }.getOrNull() ?: "x").replace(Regex("[^a-z0-9]+"), "-") + "-$port").take(40)
        clients[t.url] = c
        return Peer(id, port, s?.optString("model")?.ifBlank { null }, s?.optString("workspace")?.ifBlank { null },
            s?.optString("status")?.takeIf { it == STATUS_READY || it == STATUS_BUSY } ?: STATUS_READY, s?.optString("version")?.ifBlank { null }, now(),
            url = t.url, kind = t.kind, label = t.label, expiresAt = s?.optLong("expires_at_ms") ?: 0, hostname = s?.optString("hostname")?.ifBlank { null },
            models = modelList(s))
    }

    /** Ein Ziel sofort prüfen („Prüfen“): erreichbar → in der Liste eintragen/aktualisieren, sonst daraus entfernen. */
    suspend fun check(t: PeerTarget): Result<Peer> = withContext(Dispatchers.IO) {
        val r = runCatching { hello(t) }
        r.onSuccess { p -> _peers.value = (_peers.value.filter { it.url != t.url && it.id != p.id } + p).sortedBy { it.kind.ordinal } }
            .onFailure { drop(t.url) }
        r
    }

    /** Klon sofort aus der Liste nehmen (gelöscht). */
    fun drop(url: String) { _peers.value = _peers.value.filter { it.url != url }; clients.remove(url) }

    private fun greet(t: PeerTarget): Peer {
        val c = McpClient(http, "claudia", t.url) { t.token }
        val (text, err) = c.callTool("claudia_hello", selfInfo())
        if (err) error(runCatching { JSONObject(text).optString("error") }.getOrNull()?.ifBlank { null } ?: text)
        val p = parseHello(JSONObject(text), now()) ?: error("keine gültige claudia_hello-Antwort")
        if (t.expectedId != null && p.id != t.expectedId) error("andere Instanz (${p.id} statt ${t.expectedId})")
        clients[t.url] = c
        return p.copy(url = t.url, kind = t.kind, label = t.label)
    }

    /** Klon über ID, Anzeigename oder Hostname (siehe [Companion.resolve]). */
    fun resolve(name: String): Peer? = PeerNetwork.resolve(_peers.value, name)

    /** Alle bekannten Instanzen begrüßen → neue Peer-Liste (je Instanz-ID ein Eintrag; lokal vor LAN vor Remote). */
    suspend fun refresh(): List<Peer> = withContext(Dispatchers.IO) {
        val list = targets().mapNotNull { t -> runCatching { hello(t) }.getOrNull() }
            .filter { it.id != registry.selfId }
            .sortedBy { it.kind.ordinal }.distinctBy { it.id }
        clients.keys.retainAll(list.map { it.url }.toSet())
        _peers.value = list
        list
    }

    /** Gegenseite hat uns begrüßt: bekannte Instanz sofort eintragen bzw. aktualisieren (ohne auf den nächsten Durchlauf zu warten). */
    fun noteHello(args: JSONObject) {
        val p = parseHello(args, now()) ?: return
        if (p.id == registry.selfId) return
        val known = _peers.value.firstOrNull { it.id == p.id }
        val updated = when {
            known != null -> p.copy(url = known.url, kind = known.kind, label = known.label)
            registry.others().any { it.id == p.id } -> p
            else -> return            // unbekannter Absender (LAN/Remote): erst nach eigenem Handshake mit Token
        }
        _peers.value = (_peers.value.filter { it.id != p.id } + updated).sortedBy { it.kind.ordinal }
    }

    /** Ein Werkzeug einer Schwester-Instanz aufrufen → JSON-Ergebnis; Fehler als Exception mit Klartext. */
    suspend fun call(name: String, tool: String, args: JSONObject, timeoutMs: Long = 60_000): JSONObject = withContext(Dispatchers.IO) {
        // ID, Anzeigename oder Hostname; unbekannt/offline → einmal live neu begrüßen (Reconnect), dann erneut auflösen
        fun find(): McpClient? {
            val p = resolve(name)
            val many = PeerNetwork.candidates(_peers.value, name)
            if (p == null && many.size > 1) error("„$name“ ist mehrdeutig – passt auf ${many.joinToString { it.displayName() + " (" + it.id + ")" }}. Bitte genauer angeben.")
            val id = p?.id ?: name
            return p?.url?.let { clients[it] } ?: targets().firstOrNull { it.expectedId == id || (it.label != null && it.label.equals(name, true)) }?.let { client(it) }
        }
        val c = find() ?: run { runCatching { refresh() }; find() }
            ?: error("Instanz „$name“ nicht (mehr) erreichbar – Live-Ping/Reconnect erfolglos. Bekannt: " +
                _peers.value.joinToString { listOfNotNull(it.id, it.label, it.hostname).distinct().joinToString("/") }.ifEmpty { "keine" })
        // per Interrupt abbrechbar (Abbrechen/Esc während delegate_task & Co.)
        val (text, err) = kotlinx.coroutines.runInterruptible { c.callTool(tool, args, timeoutMs) }
        currentCoroutineContext().ensureActive()
        val o = runCatching { JSONObject(text) }.getOrElse { JSONObject().put("text", text) }
        if (err) error(o.optString("error", text))
        o
    }

    companion object {
        fun parseHello(o: JSONObject, nowMs: Long): Peer? {
            val id = o.optString("instance_id").takeIf { it.matches(ID_RE) } ?: return null
            val port = o.optInt("port", -1).takeIf { it in 1..65535 } ?: return null
            val status = o.optString("status").takeIf { it == STATUS_READY || it == STATUS_BUSY } ?: STATUS_BUSY
            return Peer(id, port, o.optString("model").takeIf { it.isNotBlank() && it != "null" }, o.optString("workspace").takeIf { it.isNotBlank() }, status,
                o.optString("version").takeIf { it.isNotBlank() }, nowMs, role = o.optString("role").takeIf { it in setOf(ROLE_MOTHER, ROLE_SISTER, ROLE_CLONE) },
                hostname = o.optString("hostname").takeIf { it.isNotBlank() && it != "null" }, models = modelList(o))
        }

        /** `models` aus Hello/Status: Liste von IDs (höchstens 200). */
        fun modelList(o: JSONObject?): List<String> = o?.optJSONArray("models")?.let { a ->
            (0 until a.length()).mapNotNull { i -> (a.opt(i) as? JSONObject)?.optString("id") ?: a.optString(i) }.filter { it.isNotBlank() }.take(200)
        } ?: emptyList()

        /**
         * Klon über Instanz-ID, Anzeigename (z. B. `bunker`, `vserver`) oder Hostname finden – ohne Groß-/Kleinschreibung,
         * Hostname auch ohne Domain (`vserver` passt auf `vserver.example.org`). Exakte ID hat Vorrang.
         */
        fun resolve(peers: List<Peer>, name: String): Peer? = candidates(peers, name).singleOrNull()

        /** Name ohne Klammerzusatz: „claudia-clone-vserver (SSH-Tunnel)“ → „claudia-clone-vserver“. */
        fun baseName(s: String?): String? = s?.replace(Regex("""\s*\([^)]*\)\s*$"""), "")?.trim()?.takeIf { it.isNotEmpty() }

        /**
         * Auflösung von `instance` in fester Rangfolge – die erste Stufe mit Treffern gewinnt:
         * 1. exakte ID, 2. ID/Anzeigename/Hostname (ohne Groß-/Kleinschreibung), 3. Kurz-Hostname bzw. Name ohne
         * Klammerzusatz wie „ (SSH-Tunnel)“ / „ (LAN)“, 4. eindeutiger Teilstring (ab 3 Zeichen, z. B. „vserver“, „bunker“).
         * Mehrere Treffer in einer Stufe = mehrdeutig (Liste mit mehr als einem Eintrag).
         */
        fun candidates(peers: List<Peer>, name: String): List<Peer> {
            val n = name.trim().takeIf { it.isNotEmpty() } ?: return emptyList()
            val nb = baseName(n) ?: n
            fun names(p: Peer) = listOfNotNull(p.id, p.label, p.hostname, p.displayName())
            fun shorts(p: Peer) = listOfNotNull(baseName(p.label), p.hostname?.substringBefore('.'), p.label?.substringBefore('.'), baseName(p.displayName()))
            val stages: List<(Peer) -> Boolean> = listOf(
                { p -> p.id == n },
                { p -> names(p).any { it.equals(n, true) } },
                { p -> shorts(p).any { it.equals(n, true) || it.equals(nb, true) } },
                { p -> nb.length >= 3 && (names(p) + shorts(p)).any { it.contains(nb, ignoreCase = true) } },
            )
            for (st in stages) peers.filter(st).distinctBy { it.id }.takeIf { it.isNotEmpty() }?.let { return it }
            return emptyList()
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

/** Adresse sieht nach privatem Heimnetz aus (10/8, 172.16/12, 192.168/16, fe80::, *.local, *.lan, *.fritz.box, *.home) – rein textuell. */
fun lanAddress(host: String): Boolean {
    val h = host.lowercase().removeSurrounding("[", "]")
    val v4 = h.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 && h.count { c -> c == '.' } == 3 }
    if (v4 != null) return v4[0] == 10 || (v4[0] == 192 && v4[1] == 168) || (v4[0] == 172 && v4[1] in 16..31)
    return h.startsWith("fe80:") || listOf(".local", ".lan", ".fritz.box", ".home", ".internal").any { h.endsWith(it) }
}
