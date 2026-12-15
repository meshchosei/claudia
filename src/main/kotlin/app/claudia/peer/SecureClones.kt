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
 * über den diese CLAUDiA ihn per SSH-Tunnel erreicht (`ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes
 * -N -L <localPort>:127.0.0.1:<remotePort> …`).
 */
data class SecureClone(val name: String, val secret: String, val expiresAt: Long, val arch: String, val localPort: Int,
                       val remotePort: Int = 47920, val packages: List<String> = emptyList(), val createdMs: Long = System.currentTimeMillis(),
                       /** Wo diese CLAUDiA den Klon erreicht: 127.0.0.1 (SSH-Tunnel) oder direkt eingetragene IP/Host. */
                       val host: String = "127.0.0.1",
                       /** Lokaler Test-Klon: läuft auf diesem Rechner direkt auf [localPort] (kein SSH-Tunnel). */
                       val local: Boolean = false,
                       /** SSH-Ziel (`nutzer@host`) aus dem Direkt-Upload – leer = unbekannt (Platzhalter im Tunnel-Befehl). */
                       val tunnelTarget: String = "",
                       /** SSH-Port des Ziels (0 = Standard bzw. ~/.ssh/config). */
                       val sshPort: Int = 0,
                       /**
                        * Paket mit selbststartendem install-service.sh (ab v0.9.18: `enable --now`, Health-Check, `--local-port`/
                        * `--tunnel-target`). Ältere Einträge (Feld fehlt in der JSON) bekommen weiter den alten Dienst-Befehl.
                        */
                       val selfStart: Boolean = true,
                       /** Wie der Klon gebaut wurde (Zeitlimit, .deb, Kanäle, Wipe-Regeln) – zum späteren Bearbeiten und Neu-Exportieren. */
                       val spec: CloneSpec? = null) {
    val pkg: String get() = "claudia-clone-$name"
    val url: String get() = RemoteInstance(host, localPort, secret).url
    fun expired(now: Long = System.currentTimeMillis()) = expiresAt > 0 && now > expiresAt
    /**
     * Vorschlag für den Tunnel (Nutzer und Server trägt der Mensch ein). Keepalive alle 30 s (nach 3 Fehlversuchen sauber
     * beenden statt still hängen), ExitOnForwardFailure: belegter lokaler Port → Fehler statt Tunnel ohne Weiterleitung.
     */
    val sshCommand: String get() = if (tunnelTarget.isNotEmpty()) CloneBuild.tunnelCommand(localPort, remotePort, tunnelTarget, sshPort)
        else CloneBuild.tunnelCommand(localPort, remotePort)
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
    /**
     * systemd-Dienst installieren, alte Klon-Dienste ablösen und starten – ein Befehl (Port nur, wenn er vom Standard 47920
     * abweicht). Mit `--local-port` (und bekanntem `--tunnel-target`) gibt install-service.sh am Ende den sofort
     * ausführbaren Tunnel-Befehl aus. Pakete vor v0.9.18 starten nicht selbst → alter Befehl mit `systemctl enable --now`.
     */
    val serviceCommand: String get() {
        val port = if (remotePort != 47920) " --port $remotePort" else ""
        if (!selfStart) return "sudo ./$pkg/install-service.sh$port && sudo systemctl enable --now $pkg"
        // lokaler Test-Klon: kein Tunnel → keine Tunnel-Argumente
        return "sudo ./$pkg/install-service.sh$port" + if (local) "" else CloneBuild.installArgs(localPort, tunnelTarget, sshPort)
    }

    /** Paketpfade zum Anzeigen (~ statt Home); ältere Einträge ohne Liste → Standardablage. */
    fun packagePaths(home: String = System.getProperty("user.home")): List<String> =
        packages.ifEmpty { listOf("$home/claudia-clones/$pkg.tar.gz") }.map { if (it.startsWith("$home/")) "~" + it.removePrefix(home) else it }

    fun toJson(): JSONObject = JSONObject().put("name", name).put("secret", secret).put("expires_at", expiresAt).put("arch", arch)
        .put("local_port", localPort).put("remote_port", remotePort).put("packages", JSONArray(packages)).put("created_ms", createdMs).put("host", host).put("local", local)
        .put("tunnel_target", tunnelTarget).put("ssh_port", sshPort).put("self_start", selfStart)
        .apply { spec?.let { put("spec", it.toJson()) } }

    companion object {
        fun parse(o: JSONObject): SecureClone? = runCatching {
            SecureClone(o.getString("name"), o.getString("secret"), o.optLong("expires_at"), o.optString("arch", "amd64"), o.getInt("local_port"),
                o.optInt("remote_port", 47920), o.optJSONArray("packages")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                o.optLong("created_ms"), o.optString("host").ifBlank { "127.0.0.1" }, o.optBoolean("local"),
                o.optString("tunnel_target").let { CloneBuild.sshTarget(it) ?: "" }, o.optInt("ssh_port").takeIf { it in 1..65535 } ?: 0,
                o.optBoolean("self_start", false), o.optJSONObject("spec")?.let(CloneSpec::fromJson))
        }.getOrNull()
    }
}

/** Bau-Einstellungen eines Klons, damit er später wieder geöffnet, geändert und neu exportiert werden kann. */
data class CloneSpec(val expiry: CloneBuild.Expiry = CloneBuild.Expiry.NEVER, val deb: Boolean = false,
                     val handover: app.claudia.core.CloneHandover = app.claudia.core.CloneHandover(),
                     /** Kanäle des Klons pausiert: Klon läuft, aber alle Nachrichtenkanäle sind abgeschaltet. */
                     val paused: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("expiry", expiry.name).put("deb", deb).put("handover", handover.toJson()).put("paused", paused)

    companion object {
        fun fromJson(o: JSONObject) = CloneSpec(CloneBuild.Expiry.entries.firstOrNull { it.name == o.optString("expiry") } ?: CloneBuild.Expiry.NEVER,
            o.optBoolean("deb"), app.claudia.core.CloneHandover.fromJson(o.optJSONObject("handover")), o.optBoolean("paused"))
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

    /** Aus der Datei neu laden (z. B. nach einem Backup-Import). */
    @Synchronized fun reload() { _list.value = load() }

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
    fun sshTarget(s: String): String? = s.trim().takeIf { it.matches(Regex("""[A-Za-z0-9._][A-Za-z0-9._-]*(@[A-Za-z0-9._][A-Za-z0-9._-]*)?""")) && it.length <= 200 }

    /**
     * Vollständiges SSH-Ziel: `nutzer@host` (optional `nutzer@host:port`), Port aus eigenem Feld (hat Vorrang) und optionaler
     * Schlüssel (`~/…` wird aufgelöst). null = ungültig (Optionen-Injektion, Leerzeichen, Port außerhalb 1–65535 …).
     */
    fun sshDest(target: String, port: String = "", key: String = "", home: String = System.getProperty("user.home")): SshDest? {
        val t = target.trim().removePrefix("ssh://")
        val m = Regex("""^(.+?)(?::(\d{1,5}))?$""").matchEntire(t) ?: return null
        val host = sshTarget(m.groupValues[1]) ?: return null
        val p = port.trim().ifEmpty { m.groupValues[2] }.ifEmpty { null }?.let { it.toIntOrNull()?.takeIf { n -> n in 1..65535 } ?: return null }
        val k = key.trim().ifEmpty { null }?.let { if (it == "~" || it.startsWith("~/")) home + it.removePrefix("~") else it }
        if (k != null && (k.startsWith("-") || k.any { it == '\n' || it == '\r' || it == '\u0000' } || k.length > 1024)) return null
        return SshDest(host, p, k)
    }

    /** Gemeinsame SSH-Optionen: nie nach Passwörtern fragen (keine Konsole), neue Server-Schlüssel annehmen (geänderte nie), kurzer Timeout. */
    val SSH_OPTS = listOf("-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=accept-new", "-o", "ConnectTimeout=10")
    /** Tunnel-Optionen: Keepalive (stille Tunnel bleiben offen, tote werden erkannt) und Abbruch, wenn die Weiterleitung scheitert. */
    val TUNNEL_OPTS = listOf("-o", "ServerAliveInterval=30", "-o", "ServerAliveCountMax=3", "-o", "ExitOnForwardFailure=yes")
    /** Ordner im Home des Ziels, in den das Paket hochgeladen wird (wird vor `scp` angelegt, nach der Installation geleert). */
    const val REMOTE_DIR = "claudia-clones"

    /** Kopierbarer Tunnel-Befehl (eine Zeile; ohne bekanntes Ziel Platzhalter für Nutzer und Server, SSH-Port mit `-p`). */
    fun tunnelCommand(localPort: Int, remotePort: Int, target: String = "<nutzer>@<server>", sshPort: Int = 0): String =
        (listOf("ssh", "-f") + TUNNEL_OPTS + (if (sshPort in 1..65535 && sshPort != 22) listOf("-p", sshPort.toString()) else emptyList()) +
            listOf("-N", "-L", "$localPort:127.0.0.1:$remotePort", target)).joinToString(" ")

    /**
     * Zusatzargumente für install-service.sh: lokaler Tunnel-Port der Mutter und (falls bekannt und gültig) SSH-Ziel samt Port –
     * damit das Skript am Ende einen fertigen `TUNNEL:`-Befehl ohne `<nutzer>`-Platzhalter ausgibt.
     */
    fun installArgs(localPort: Int, tunnelTarget: String = "", sshPort: Int = 0): String =
        " --local-port $localPort" + (sshTarget(tunnelTarget)?.let { " --tunnel-target $it" } ?: "") +
            (if (sshTarget(tunnelTarget) != null && sshPort in 1..65535 && sshPort != 22) " --ssh-port $sshPort" else "")

    /** `PORT: <n>` aus der Ausgabe von install-service.sh (tatsächlicher Port nach dem Health-Check; Ausweich-Port möglich). */
    fun installedPort(lines: List<String>): Int? =
        lines.lastOrNull { it.trim().startsWith("PORT: ") }?.trim()?.removePrefix("PORT: ")?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }

    /** `STATUS: <zustand>` aus der Ausgabe von install-service.sh (active, installed, failed …). */
    fun installedStatus(lines: List<String>): String? = lines.lastOrNull { it.trim().startsWith("STATUS: ") }?.trim()?.removePrefix("STATUS: ")?.trim()

    /** Ist 127.0.0.1:[port] erreichbar (TCP-Verbindung, kurzer Timeout)? Prüft den lokalen Tunnel-Port der Mutter. */
    fun portOpen(port: Int, host: String = "127.0.0.1", timeoutMs: Int = 1000): Boolean = runCatching {
        java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, port), timeoutMs) }; true
    }.getOrDefault(false)

    /** Beschriftung der Direkt-Upload-Schritte (Index = Schritt − 1). */
    val DEPLOY_STEPS = listOf("Verbindung & Zielordner", "Hochladen", "Installieren & Dienst starten", "Tunnel")

    /**
     * Direkt-Upload eines Server-Klons in vier Schritten:
     * 1. `ssh … mkdir -p ~/claudia-clones` (prüft gleich Erreichbarkeit, Host-Schlüssel und Anmeldung),
     * 2. `scp` des `.tar.gz` dorthin,
     * 3. dort entpacken, `install-service.sh --local-port <lokal> --tunnel-target <ziel>` (als root direkt, sonst `sudo -n`):
     *    löst alle anderen `claudia-clone-*`-Dienste ab, startet den eigenen mit `enable --now`, wartet per Health-Check
     *    (is-active + lauschender Port) und meldet `STATUS:`/`PORT:` (Exit ≠ 0, wenn der Dienst nicht hochkommt);
     *    Kopie mit Schlüssel immer wieder löschen (trap),
     * 4. Hintergrund-Tunnel `ssh -f … -N -L <lokal>:127.0.0.1:<remote>`. Der Tunnel läuft über `sh`, damit die
     *    Ausgabe-Pipe nach dem Abkoppeln geschlossen ist (sonst wartet der Runner ewig).
     * [cleanOld] gibt `--clean-old` an install-service.sh weiter (alte Klon-Überreste auf dem Server löschen).
     * Port (`-p` bei ssh, `-P` bei scp) und Schlüssel (`-i`, mit IdentitiesOnly) kommen aus [dest].
     */
    fun deployCommands(c: SecureClone, tarGz: File, dest: SshDest, log: File, cleanOld: Boolean = false): List<List<String>> {
        val pkg = c.pkg
        val portArg = if (c.remotePort != 47920) " --port ${c.remotePort}" else ""
        val dir = "\"\$HOME/$REMOTE_DIR\""
        val prepare = "set -e; mkdir -p $dir; chmod 700 $dir; cd $dir; test -w ."
        val remote = "set -e; cd $dir; trap 'rm -rf ./$pkg ./${tarGz.name}' EXIT; rm -rf ./$pkg; tar xzf ./${tarGz.name}; " +
            "if [ \"\$(id -u)\" = 0 ]; then S=; else S='sudo -n'; fi; " +
            // install-service.sh startet den Dienst selbst und prüft ihn; das Paket liegt danach geschützt in /opt/<pkg> –
            // die Kopie mit eingebautem Schlüssel löscht der trap
            "\$S ./$pkg/install-service.sh$portArg" + installArgs(c.localPort, dest.target, dest.port ?: 0) + (if (cleanOld) " --clean-old" else "")
        val tunnel = listOf("ssh", "-f") + SSH_OPTS + dest.sshArgs + TUNNEL_OPTS + listOf("-N", "-L", "${c.localPort}:127.0.0.1:${c.remotePort}", dest.target)
        return listOf(
            listOf("ssh") + SSH_OPTS + dest.sshArgs + listOf(dest.target, prepare),
            listOf("scp") + SSH_OPTS + dest.scpArgs + listOf(tarGz.path, "${dest.target}:$REMOTE_DIR/"),
            listOf("ssh") + SSH_OPTS + dest.sshArgs + listOf(dest.target, remote),
            listOf("sh", "-c", "\"\$@\" >\"\$0\" 2>&1; c=\$?; cat \"\$0\"; exit \$c", log.path) + tunnel)
    }

    /** Wie oben, nur mit einfachem Ziel (`nutzer@host`, Standard-Port, Standard-Schlüssel). */
    fun deployCommands(c: SecureClone, tarGz: File, target: String, log: File): List<List<String>> =
        deployCommands(c, tarGz, SshDest(target), log)

    /**
     * Klartext-Hinweis zur Ausgabe eines gescheiterten Schritts: erkennt die typischen ssh/scp/sudo-Fehler;
     * null = nichts Bekanntes (dann zählt die Originalzeile).
     */
    fun diagnose(lines: List<String>): String? {
        val t = lines.joinToString("\n").lowercase()
        return when {
            "remote host identification has changed" in t || "host key verification failed" in t ->
                "Server-Schlüssel stimmt nicht mit ~/.ssh/known_hosts überein – prüfen und ggf. ssh-keygen -R <host>"
            "permission denied (publickey" in t || "permission denied, please try again" in t || "too many authentication failures" in t ->
                "Anmeldung abgelehnt – SSH-Schlüssel für dieses Ziel einrichten (ssh-copy-id) oder Schlüsseldatei angeben"
            "could not resolve hostname" in t || "name or service not known" in t -> "Server-Name nicht auflösbar – Schreibweise prüfen"
            "connection refused" in t -> "Verbindung abgelehnt – läuft sshd, stimmt der SSH-Port?"
            "connection timed out" in t || "operation timed out" in t || "no route to host" in t -> "Server nicht erreichbar (Zeitüberschreitung) – Adresse, Port und Firewall prüfen"
            ("identity file" in t && "not accessible" in t) || "no such identity" in t -> "Schlüsseldatei nicht gefunden oder nicht lesbar"
            "a password is required" in t || "passwort ist notwendig" in t || "no tty present" in t || "terminal is required" in t ->
                "sudo verlangt ein Passwort – als root anmelden oder sudo ohne Passwort (NOPASSWD) einrichten"
            "systemd (systemctl) nicht gefunden" in t -> "Auf dem Ziel fehlt systemd"
            "no space left on device" in t -> "Kein Speicherplatz mehr auf dem Ziel"
            "address already in use" in t || "cannot listen to port" in t || "port forwarding failed" in t ->
                "Lokaler Tunnel-Port belegt – alter Tunnel läuft noch?"
            "java 17+ fehlt" in t -> "Auf dem Ziel fehlt Java 17+ (openjdk-17-jre-headless)"
            "status: failed" in t || "lauscht nach" in t ->
                "Klon-Dienst startet nicht – auf dem Ziel: journalctl -u claudia-clone-<name> -n 50"
            else -> null
        }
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

/** SSH-Ziel des Direkt-Uploads: `nutzer@host`, optional eigener Port und Schlüsseldatei. */
data class SshDest(val target: String, val port: Int? = null, val key: String? = null) {
    private val keyArgs: List<String> get() = key?.let { listOf("-i", it, "-o", "IdentitiesOnly=yes") } ?: emptyList()
    /** Zusatzoptionen für `ssh` (Port mit `-p`). */
    val sshArgs: List<String> get() = (port?.let { listOf("-p", it.toString()) } ?: emptyList()) + keyArgs
    /** Zusatzoptionen für `scp` (Port mit großem `-P`). */
    val scpArgs: List<String> get() = (port?.let { listOf("-P", it.toString()) } ?: emptyList()) + keyArgs
    /** Anzeige: `root@server` bzw. `root@server:2222`. */
    val label: String get() = target + (port?.let { ":$it" } ?: "")
}
