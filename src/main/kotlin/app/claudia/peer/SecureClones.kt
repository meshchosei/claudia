package app.claudia.peer

import app.claudia.core.Config
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * Ein gebauter abgesicherter Headless-Klon: eincompilierter Schlüssel, Ablauf, Ziel-Architektur und der lokale Port,
 * über den diese CLAUDiA ihn per SSH-Tunnel erreicht (`ssh -f -o ServerAliveInterval=30 -N -L <localPort>:127.0.0.1:<remotePort> …`).
 */
data class SecureClone(val name: String, val secret: String, val expiresAt: Long, val arch: String, val localPort: Int,
                       val remotePort: Int = 47920, val packages: List<String> = emptyList(), val createdMs: Long = System.currentTimeMillis(),
                       /** Wo diese CLAUDiA den Klon erreicht: 127.0.0.1 (SSH-Tunnel) oder direkt eingetragene IP/Host. */
                       val host: String = "127.0.0.1",
                       /** Lokaler Test-Klon: läuft auf diesem Rechner direkt auf [localPort] (kein SSH-Tunnel). */
                       val local: Boolean = false) {
    val pkg: String get() = "claudia-clone-$name"
    val url: String get() = RemoteInstance(host, localPort, secret).url
    fun expired(now: Long = System.currentTimeMillis()) = expiresAt > 0 && now > expiresAt
    /** Vorschlag für den Tunnel (Nutzer und Server trägt der Mensch ein). */
    val sshCommand: String get() = "ssh -f -o ServerAliveInterval=30 -N -L $localPort:127.0.0.1:$remotePort <nutzer>@<server>"
    /** Ordner mit dem Paket (Anzeige mit ~), Standard ~/claudia-clones. */
    val packageDir: String get() = packagePaths().first().substringBeforeLast('/', "~/claudia-clones")
    /** Startbefehl auf dem Server: entpacken, `start.sh` (Hintergrund, `--daemon`; belegter Port → nächster freier). */
    val serverCommand: String get() = "tar xzf $pkg.tar.gz && ./$pkg/start.sh"
    /** Lokaler Test-Klon: neben dem Paket entpacken (einmal). */
    val unpackCommand: String get() = "cd $packageDir && tar xzf $pkg.tar.gz"
    /** Lokaler Test-Klon: im Hintergrund starten – Mutter findet ihn auch auf einem Ausweich-Port und verbindet sofort. */
    val localCommand: String get() = "$packageDir/$pkg/start.sh"
    /** Startbefehl je Ziel: lokal direkt, Server mit Entpacken. */
    val startCommand: String get() = if (local) localCommand else serverCommand
    /** Klon beenden (`stop.sh` im Paket; als systemd-Dienst: `systemctl stop`). */
    val stopCommand: String get() = if (local) "$packageDir/$pkg/stop.sh" else "./$pkg/stop.sh"
    /** systemd-Dienst (Port nur, wenn er vom Standard 47920 abweicht). */
    val serviceCommand: String get() = "sudo ./$pkg/install-service.sh" + (if (remotePort != 47920) " --port $remotePort" else "") + " && sudo systemctl enable --now $pkg"

    /** Paketpfade zum Anzeigen (~ statt Home); ältere Einträge ohne Liste → Standardablage. */
    fun packagePaths(home: String = System.getProperty("user.home")): List<String> =
        packages.ifEmpty { listOf("$home/claudia-clones/$pkg.tar.gz") }.map { if (it.startsWith("$home/")) "~" + it.removePrefix(home) else it }

    fun toJson(): JSONObject = JSONObject().put("name", name).put("secret", secret).put("expires_at", expiresAt).put("arch", arch)
        .put("local_port", localPort).put("remote_port", remotePort).put("packages", JSONArray(packages)).put("created_ms", createdMs).put("host", host).put("local", local)

    companion object {
        fun parse(o: JSONObject): SecureClone? = runCatching {
            SecureClone(o.getString("name"), o.getString("secret"), o.optLong("expires_at"), o.optString("arch", "amd64"), o.getInt("local_port"),
                o.optInt("remote_port", 47920), o.optJSONArray("packages")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                o.optLong("created_ms"), o.optString("host").ifBlank { "127.0.0.1" }, o.optBoolean("local"))
        }.getOrNull()
    }
}

/** Dauerhafte Liste der gebauten Klone in `~/.config/claudia/secure_clones.json` (enthält Schlüssel → Rechte 0600). */
class SecureCloneStore(val file: File) {
    private val _list = MutableStateFlow(load())
    val list: StateFlow<List<SecureClone>> = _list

    private fun load(): List<SecureClone> = runCatching {
        val a = JSONObject(file.readText()).getJSONArray("clones")
        (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(SecureClone::parse) }
    }.getOrDefault(emptyList())

    @Synchronized private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        tmp.writeText("")
        runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        tmp.writeText(JSONObject().put("clones", JSONArray(_list.value.map { it.toJson() })).toString(2))
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        runCatching { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------")) }
    }

    /** Nächster freier lokaler Tunnel-Port ab [FIRST_LOCAL_PORT] (außerhalb der CLAUDiA-Ports 47920..47929). */
    fun nextLocalPort(): Int = generateSequence(FIRST_LOCAL_PORT) { it + 1 }.first { p -> _list.value.none { it.localPort == p } }

    /**
     * Port für einen lokalen Test-Klon ab [FIRST_DIRECT_PORT] (47930 …): nicht von anderen Klonen, nicht von [taken]
     * (eigener Server, laufende Instanzen, Remote-Einträge) und gerade frei auf 127.0.0.1.
     */
    fun nextDirectPort(taken: Set<Int>, free: (Int) -> Boolean = ::portFree): Int =
        generateSequence(FIRST_DIRECT_PORT) { it + 1 }.take(500).first { p -> p !in taken && _list.value.none { it.localPort == p } && free(p) }

    @Synchronized fun add(c: SecureClone) { _list.value = _list.value.filter { it.name != c.name } + c; save() }
    /** Erreichbarkeit nach Bearbeiten des Remote-Eintrags übernehmen (Eintrag mit [oldUrl]). */
    @Synchronized fun moved(oldUrl: String, host: String, port: Int) {
        if (_list.value.none { it.url == oldUrl }) return
        _list.value = _list.value.map { if (it.url == oldUrl) it.copy(host = host, localPort = port) else it }; save()
    }
    @Synchronized fun remove(name: String) { _list.value = _list.value.filter { it.name != name }; save() }

    companion object {
        const val FIRST_LOCAL_PORT = 47950
        /** Lokale abgesicherte Klone: 47930 … (getrennt von Mutter/Schwestern 47920..47929). */
        const val FIRST_DIRECT_PORT = 47930
        fun portFree(p: Int): Boolean = runCatching { java.net.ServerSocket(p, 1, java.net.InetAddress.getLoopbackAddress()).close(); true }.getOrDefault(false)
    }
}

/**
 * „Abgesicherten Headless-Klon bauen“: ruft `build-secure-clone.sh` aus den CLAUDiA-Quellen auf (Schlüssel über die
 * Umgebungsvariable CLONE_SECRET, nie als Argument) und liest die `PAKET:`-Zeilen der Ausgabe.
 */
object CloneBuild {
    const val SCRIPT = "build-secure-clone.sh"
    val ARCHS = listOf("amd64", "arm64")

    /** Ziel: Server (SSH-Tunnel, lokaler Port 47950 …) oder lokal (Test-Klon direkt auf 127.0.0.1:47930 …). */
    enum class Target(val label: String) { SERVER("Server (SSH-Tunnel 47950+)"), LOCAL("Lokal (direkt 47930+)") }

    enum class Expiry(val label: String, val ms: Long) {
        NEVER("Unbegrenzt", 0), HOUR("1 Stunde", 3_600_000), DAY("24 Stunden", 86_400_000),
        WEEK("7 Tage", 7 * 86_400_000L), MONTH("30 Tage", 30 * 86_400_000L);
        fun at(now: Long): Long = if (ms == 0L) 0 else now + ms
    }

    /** Führt einen Befehl aus; jede Ausgabezeile an [onLine]; Rückgabe = Exit-Code. Tests ersetzen ihn. */
    fun interface Runner { fun run(cmd: List<String>, env: Map<String, String>, dir: File, onLine: (String) -> Unit): Int }

    val PROCESS = Runner { cmd, env, dir, onLine ->
        val p = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).apply { environment().putAll(env) }.start()
        p.outputStream.close()
        p.inputStream.bufferedReader().useLines { it.forEach(onLine) }
        p.waitFor()
    }

    /** Quellordner: `clone_source_dir` in config.properties, sonst ~/claudia – gültig nur mit Skript und build.gradle.kts. */
    fun sourceDir(config: Config, home: File = File(System.getProperty("user.home"))): File? =
        (config["clone_source_dir"]?.trim()?.takeIf { it.isNotEmpty() }?.let(::File) ?: File(home, "claudia"))
            .takeIf { File(it, SCRIPT).isFile && File(it, "build.gradle.kts").isFile }

    /** SSH-Ziel prüfen (`nutzer@host`, `host` oder Alias aus ~/.ssh/config); null = ungültig (Leerzeichen, führendes „-“ …). */
    fun sshTarget(s: String): String? = s.trim().takeIf { it.matches(Regex("""[A-Za-z0-9._][A-Za-z0-9._-]*(@[A-Za-z0-9._][A-Za-z0-9._:-]*)?""")) && it.length <= 200 }

    /** Gemeinsame SSH-Optionen: nie nach Passwörtern fragen (keine Konsole), kurzer Verbindungs-Timeout. */
    private val SSH_OPTS = listOf("-o", "BatchMode=yes", "-o", "ConnectTimeout=15")

    /**
     * Direkt-Upload eines Server-Klons: `scp` des `.tar.gz` ins Home des Ziels, dort entpacken, `install-service.sh`
     * (als root direkt, sonst `sudo -n`), `systemctl enable --now claudia-clone-<name>`, dann Hintergrund-Tunnel
     * `ssh -f -o ServerAliveInterval=30 -N -L <lokal>:127.0.0.1:<remote>`. Der Tunnel läuft über `sh`, damit die
     * Ausgabe-Pipe nach dem Abkoppeln geschlossen ist (sonst wartet der Runner ewig).
     */
    fun deployCommands(c: SecureClone, tarGz: File, target: String, log: File): List<List<String>> {
        val pkg = c.pkg
        val portArg = if (c.remotePort != 47920) " --port ${c.remotePort}" else ""
        val remote = "set -e; cd \"\$HOME\"; tar xzf $pkg.tar.gz; if [ \"\$(id -u)\" = 0 ]; then S=; else S='sudo -n'; fi; " +
            "\$S ./$pkg/install-service.sh$portArg; \$S systemctl enable --now $pkg; " +
            // Paket liegt jetzt geschützt in /opt/<pkg> – Kopie mit eingebautem Schlüssel aus dem Home entfernen
            "rm -rf ./$pkg $pkg.tar.gz; echo \"Dienst $pkg: \$(\$S systemctl is-active $pkg)\""
        val tunnel = listOf("ssh", "-f") + SSH_OPTS + listOf("-o", "ServerAliveInterval=30", "-o", "ExitOnForwardFailure=yes", "-N",
            "-L", "${c.localPort}:127.0.0.1:${c.remotePort}", target)
        return listOf(
            listOf("scp") + SSH_OPTS + listOf(tarGz.path, "$target:"),
            listOf("ssh") + SSH_OPTS + listOf(target, remote),
            listOf("sh", "-c", "\"\$@\" >\"$0\" 2>&1; c=\$?; cat \"$0\"; exit \$c", log.path) + tunnel)
    }

    fun command(src: File, name: String, expiresAt: Long, arch: String, deb: Boolean, out: File, port: Int = 47920): List<String> =
        listOf("bash", File(src, SCRIPT).path, "--name", name, "--expires", if (expiresAt == 0L) "never" else expiresAt.toString(),
            "--arch", arch, "--out", out.path) + (if (port != 47920) listOf("--port", port.toString()) else emptyList()) + (if (deb) listOf("--deb") else emptyList())
}

/**
 * Ein Eintrag der einheitlichen Klon-Liste: verbundene Schwester (lokal/LAN/Remote/abgesichert), gespeicherter
 * Remote-Klon und gebauter abgesicherter Klon – zusammengeführt über die MCP-URL.
 */
data class CloneEntry(val name: String, val kind: PeerKind, val url: String, val peer: Peer? = null, val remote: RemoteInstance? = null,
                      val secure: SecureClone? = null) {
    val connected: Boolean get() = peer != null
    /** Nur gespeicherte Klone lassen sich löschen (lokale/LAN-Schwestern verschwinden von selbst). */
    val deletable: Boolean get() = remote != null || secure != null
    val expiresAt: Long get() = secure?.expiresAt?.takeIf { it > 0 } ?: peer?.expiresAt ?: 0

    /** Kennzeichnung: „Abgesichert · Restzeit 6 T 23 h“, „LAN“, „Remote“, „lokal“. */
    fun badge(now: Long = System.currentTimeMillis()): String = when (kind) {
        PeerKind.SECURE -> app.claudia.i18n.tr("Abgesichert") + " · " + when {
            expiresAt <= 0 -> app.claudia.i18n.tr("unbegrenzt")
            now >= expiresAt -> app.claudia.i18n.tr("abgelaufen")
            else -> app.claudia.i18n.tr("Restzeit {0}", CloneAdmin.duration(expiresAt - now))
        }
        PeerKind.LAN -> app.claudia.i18n.tr("LAN"); PeerKind.REMOTE -> app.claudia.i18n.tr("Remote"); PeerKind.LOCAL -> app.claudia.i18n.tr("lokal")
    }
}

object CloneList {
    /** Alle Klone einmal: gespeicherte (Remote + gebaut), zuletzt hinzugefügte zuerst, dann verbundene lokale/LAN-Schwestern. */
    fun of(peers: List<Peer>, remotes: List<RemoteInstance>, secure: List<SecureClone>): List<CloneEntry> {
        // (lokale Test-Klone stehen wie Tunnel-Klone als „Abgesichert“ in der Liste)
        val byUrl = secure.associateBy { it.url }
        val saved = remotes.asReversed().map { r ->
            val s = byUrl[r.url]
            CloneEntry(s?.pkg ?: r.name, if (s != null) PeerKind.SECURE else PeerKind.REMOTE, r.url, peers.firstOrNull { it.url == r.url }, r, s)
        }
        val orphans = secure.filter { s -> remotes.none { it.url == s.url } }.map { s -> CloneEntry(s.pkg, PeerKind.SECURE, s.url, peers.firstOrNull { it.url == s.url }, null, s) }
        val known = (saved + orphans).map { it.url }.toSet()
        val live = peers.filter { it.url !in known }.map { p -> CloneEntry(p.label ?: p.id, p.kind, p.url, p) }
        return saved + orphans + live
    }
}
