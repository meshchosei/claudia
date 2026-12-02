package app.claudia.peer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * Eine von Hand hinzugefügte CLAUDiA-Instanz (LAN oder Internet): exakte IP-Adresse/Domain + Port + Bearer-Token.
 * [host] darf auch eine vollständige `https://…`-Adresse sein (z. B. hinter einem TLS-Proxy); dann gilt sie unverändert.
 */
data class RemoteInstance(val host: String, val port: Int, val token: String, val name: String = host, val addedMs: Long = System.currentTimeMillis()) {
    val url: String get() = when {
        host.startsWith("https://") || host.startsWith("http://") -> host.trimEnd('/').let { if (it.endsWith("/mcp")) it else "$it/mcp" }
        ':' in host -> "http://[${host.removeSurrounding("[", "]")}]:$port/mcp"
        else -> "http://$host:$port/mcp"
    }
    val encrypted: Boolean get() = url.startsWith("https://")

    fun toJson(): JSONObject = JSONObject().put("name", name).put("host", host).put("port", port).put("token", token).put("added_ms", addedMs)

    companion object {
        private val HOSTNAME = Regex("""^(?=.{1,253}$)[A-Za-z0-9]([A-Za-z0-9-]{0,62}[A-Za-z0-9])?(\.[A-Za-z0-9]([A-Za-z0-9-]{0,62}[A-Za-z0-9])?)*$""")
        private val IPV6 = Regex("""^\[?[0-9A-Fa-f:.]{2,45}]?$""")
        private val URL = Regex("""^https?://[^\s/?#@]+(/[^\s?#]*)?$""")

        /** Eingaben prüfen; Fehler mit Klartext. */
        fun of(host: String, port: Int, token: String, name: String? = null): RemoteInstance {
            val h = host.trim()
            require(h.isNotEmpty()) { "IP-Adresse oder Domain fehlt" }
            require(URL.matches(h) || HOSTNAME.matches(h) || (':' in h && IPV6.matches(h))) { "Ungültige Adresse: $h" }
            require(port in 1..65535) { "Ungültiger Port: $port" }
            val t = token.trim()
            // Ohne Token nur für LAN-Klone mit --no-auth (private Adresse: 127.0.0.1, 10/8, 172.16/12, 192.168/16)
            if (t.isEmpty()) require(app.claudia.mcp.LanGuard.isPrivate(h)) { "Ohne Token nur für private LAN-Adressen (192.168.x.x, 10.x.x.x, 172.16–31.x.x, 127.0.0.1)" }
            else require(t.length >= 16 && t.none { it.isWhitespace() }) { "Token zu kurz (mindestens 16 Zeichen)" }
            return RemoteInstance(h, port, t, name?.trim()?.takeIf { it.isNotEmpty() }?.take(64) ?: h)
        }

        fun parse(o: JSONObject): RemoteInstance? = runCatching {
            of(o.getString("host"), o.getInt("port"), o.getString("token"), o.optString("name")).copy(addedMs = o.optLong("added_ms"))
        }.getOrNull()
    }
}

/** Dauerhafte Liste der Remote-Klonen in `~/.config/claudia/remotes.json` (enthält Tokens → Rechte 0600). */
class RemoteStore(val file: File) {
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<RemoteInstance>> = _list

    private fun load(): List<RemoteInstance> = runCatching {
        val a = JSONObject(file.readText()).getJSONArray("remotes")
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(RemoteInstance::parse) }
    }.getOrDefault(emptyList())

    @Synchronized private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText(JSONObject().put("remotes", JSONArray(_list.value.map { it.toJson() })).toString(2))
        runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        runCatching { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------")) }
    }

    /** Hinzufügen bzw. (gleiche URL) ersetzen. */
    fun add(r: RemoteInstance) { _list.value = _list.value.filter { it.url != r.url } + r; save() }
    fun remove(url: String) { _list.value = _list.value.filter { it.url != url }; save() }
    /** Eintrag mit [oldUrl] an derselben Stelle durch [r] ersetzen (Host/Port bearbeitet); andere mit derselben neuen URL fallen weg. */
    fun replace(oldUrl: String, r: RemoteInstance) {
        _list.value = _list.value.filter { it.url == oldUrl || it.url != r.url }.map { if (it.url == oldUrl) r else it }
            .let { l -> if (l.any { it === r }) l else l + r }
        save()
    }
}
