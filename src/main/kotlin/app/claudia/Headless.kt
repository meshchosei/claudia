package app.claudia

import app.claudia.channel.ChannelType
import app.claudia.agent.HistoryEvent
import app.claudia.core.CloneDisplayName
import app.claudia.core.Config
import app.claudia.core.SelfWipeService
import app.claudia.core.SecureLock
import app.claudia.mcp.McpServer
import app.claudia.tools.ConfirmationGate
import java.io.File
import java.util.concurrent.CountDownLatch

/**
 * `claudia --headless [--port <n>] [--name <name>] [--local] [--bind-all] [--daemon]`: CLAUDiA ohne Fenster als schlanker Hintergrund-Klon –
 * mit MCP-Server, LAN-Discovery (Standard: im LAN erreichbar, `--local` = nur 127.0.0.1), LLM-Pool und `delegate_task`.
 * Ideal für Linux-Mini-Server im LAN. Ohne Mensch am Gerät werden Aktionen, die eine Freigabe bräuchten (schreiben,
 * kritische Befehle), abgelehnt; lesende Werkzeuge und LLM-Arbeit laufen normal.
 */
object Headless {
    /** [bindAll]: abgesicherter Klon auf allen Schnittstellen statt nur 127.0.0.1 (`--bind-all`). */
    /**
     * [fixedPort]: `--port` angegeben → dieser Port, belegt → automatisch der nächste freie (bis zu 20 weiter).
     * [strictPort]: `--strict-port` → genau dieser Port, belegt → Exit-Code 1.
     * [daemon]: `--daemon` → in den Hintergrund (setsid/nohup) und sofort zurück zum Shell-Prompt.
     */
    data class Options(val port: Int = McpServer.DEFAULT_PORT, val name: String? = null, val lan: Boolean = true, val bindAll: Boolean = false,
                       val fixedPort: Boolean = false, val daemon: Boolean = false, val strictPort: Boolean = false,
                       /** `--no-auth`: im LAN ohne Bearer-Token (nur private Netze; öffentliche Absender strikt gesperrt). */
                       val noAuth: Boolean = false,
                       /** `--config-dir <Ordner>`: eigener Konfigurations- und Datenordner (lokale Klone neben der Hauptinstanz). */
                       val configDir: String? = null)

    /** Optionen aus der Kommandozeile; null = kein `--headless`. Ungültige Werte → [IllegalArgumentException]. */
    fun parse(args: Array<String>, implicit: Boolean = false): Options? {
        if ("--headless" !in args && !implicit) return null
        var o = Options()
        var i = 0
        while (i < args.size) {
            when (val a = args[i]) {
                "--headless" -> {}
                "--local" -> o = o.copy(lan = false)
                "--bind-all" -> o = o.copy(bindAll = true, lan = true)
                "--daemon" -> o = o.copy(daemon = true)
                "--strict-port" -> o = o.copy(strictPort = true)
                "--no-auth" -> o = o.copy(noAuth = true)
                "--port" -> o = o.copy(fixedPort = true, port = args.getOrNull(++i)?.toIntOrNull()?.takeIf { it in 0..65535 } ?: throw IllegalArgumentException("--port braucht eine Zahl 0–65535"))
                "--name" -> o = o.copy(name = instanceId(args.getOrNull(++i) ?: throw IllegalArgumentException("--name braucht einen Namen")))
                "--config-dir" -> o = o.copy(configDir = args.getOrNull(++i)?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("--config-dir braucht einen Ordner"))
                else -> when {
                    a.startsWith("--port=") -> o = o.copy(fixedPort = true, port = a.substringAfter('=').toIntOrNull()?.takeIf { it in 0..65535 } ?: throw IllegalArgumentException("--port braucht eine Zahl 0–65535"))
                    a.startsWith("--config-dir=") -> o = o.copy(configDir = a.substringAfter('=').takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("--config-dir braucht einen Ordner"))
                    a.startsWith("--name=") -> o = o.copy(name = instanceId(a.substringAfter('=')))
                    else -> throw IllegalArgumentException("Unbekannte Option „$a“ (siehe claudia --help)")
                }
            }
            i++
        }
        return o
    }

    /** Name → gültige Klon-ID (Kleinbuchstaben, Ziffern, `-`; 3–40 Zeichen). */
    fun instanceId(name: String): String {
        val id = name.trim().lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(40)
        require(id.length >= 3) { "--name: mindestens 3 Zeichen (a–z, 0–9, -)" }
        return id
    }

    /** Ohne Mensch: Freigaben werden abgelehnt und im Verlauf vermerkt. */
    fun denyGate(app: Claudia) = ConfirmationGate { req ->
        app.history.add(HistoryEvent.Kind.SYSTEM, "Headless: „${req.summary}“ abgelehnt (keine Freigabe ohne Oberfläche möglich).")
        false
    }

    /** Klon erzeugen und starten (ohne Fenster). [factory] ist für Tests austauschbar. */
    fun start(o: Options, lock: SecureLock = EmbeddedSecurity.lock,
              factory: (Options) -> Claudia = { Claudia(mcpPort = it.port, instanceId = it.name, forceLan = it.lan && !lock.active, lock = lock, bindAll = it.bindAll, fixedPort = it.fixedPort, strictPort = it.strictPort, noAuth = it.noAuth, gui = false) }): Claudia {
        val app = factory(o)
        app.gate = denyGate(app)
        app.start()
        return app
    }

    /** Statuszeilen für das Terminal (Token nur als Fundort, nie im Klartext). */
    fun info(app: Claudia, o: Options): String = buildString {
        append("CLAUDiA ${AppVersion.NAME} – Headless-Klon „${app.instances.selfId}“" +
            (if (app.displayName == CloneDisplayName.MAIN) "" else " · Rufname „${app.displayName}“") + "\n")
        append(if (!app.mcpServerWanted) "MCP-Server: aus (mcp.server.enabled=false)\n" else if (app.server.running) "MCP-Server: ${app.lanUrl() ?: app.server.url}\n" else "MCP-Server: NICHT gestartet (Port ${o.port} belegt?)\n")
        append("Bearer-Token: in ${app.config.dir.path}/config.properties (mcp_token)")
        append(if (app.team() != null) " · LAN-Team-Secret gesetzt (Team-Klone koppeln automatisch)\n" else "\n")
        append("Arbeitsordner: ${app.workspace.value.path}\n")
        append(if (o.lan) "LAN-Discovery: an\n" else "LAN-Discovery: aus (--local)\n")
        if (app.lanNoAuth) append("Zugang: ohne Token aus privaten Netzen (127.0.0.1, 10/8, 172.16/12, 192.168/16) – andere Absender gesperrt\n")
        for (type in ChannelType.entries) app.channelConfig(type).takeIf { it.enabled && !app.lock.active }?.let {
            append("${type.label}-Kanal: an" + (if (it.autoReplyWithAi) " (KI-Antwort" + (if (it.tokenSaver) ", ohne Werkzeuge)" else ")") else " (nur mitlesen)") +
                (if (type == ChannelType.MATRIX && it.allowedSenders.isEmpty()) " · alle im Raum erlaubt" else "") +
                (if (it.model.isEmpty()) "" else " · Modell " + it.model.substringAfter(':')) +
                (it.profile?.let { p -> " · Profil " + p.label } ?: "") + "\n")
        }
        val wipe = SelfWipeService(app.config)
        val until = wipe.expiresAt()?.let { java.time.Instant.ofEpochMilli(it).toString() }
        if (until != null || wipe.pin() != null) append("Selbstbereinigung: " +
            listOfNotNull(until?.let { "Ablauf $it" }, wipe.pin()?.let { "Fernbefehl /wipe über die Kanäle" }).joinToString(" · ") + "\n")
        append("Beenden mit Strg+C.\n")
    }

    /**
     * Läuft bis zum Prozessende (Strg+C / SIGTERM) bzw. bis das Zeitlimit eines abgesicherten Klons abläuft.
     * Abgesicherter Klon ([SecureLock.quiet]): im Terminal nur `CLAUDiA <version>` – keine Pfade, Tokens oder Optionen.
     */
    fun run(args: Array<String>, lock: SecureLock = EmbeddedSecurity.lock, out: (String) -> Unit = Banner::print,
            configDir: () -> File = { Config().dir },
            spawner: (List<String>, File?) -> Pair<Int, Long?> = { c, log -> Daemon.spawn(c, log) }): Int {
        val o = try { parse(args, implicit = lock.active)!! } catch (e: IllegalArgumentException) {
            if (lock.quiet) out(Banner.quiet()) else System.err.println(e.message); return 2
        }
        if (lock.quiet) out(Banner.quiet()) else out(Banner.TEXT)
        o.configDir?.let { System.setProperty(Config.DIR_PROPERTY, File(it).absolutePath) }
        val data = configDir()
        if (SelfWipeService.wiped(data)) {
            if (!lock.quiet) System.err.println("Diese Instanz wurde bereinigt (${SelfWipeService.marker(data).path}) – kein Start.")
            return 0
        }
        // abgelaufen: gar nicht erst starten – außer, es steht noch eine Bereinigung an
        if (lock.expired() && !SelfWipeService(Config(data)).due()) return 0
        if (o.daemon) return spawner(Daemon.selfCommand(args), if (lock.quiet) null else Daemon.defaultLog()).let { (code, pid) ->
            if (!lock.quiet) out(if (pid != null) "Headless-Klon läuft im Hintergrund (PID $pid) · Log: ${Daemon.defaultLog().path} · Beenden: kill $pid\n"
                else "Hintergrund-Start fehlgeschlagen (Exit-Code $code) – Log: ${Daemon.defaultLog().path}\n")
            code
        }
        val app = start(o, lock)
        val explain = !lock.quiet || System.getenv("INVOCATION_ID") != null    // still im Terminal; im Journal (systemd) mit Grund
        if ((o.fixedPort || o.strictPort) && app.mcpServerWanted && !app.server.running) {   // Port (bzw. alle Ausweich-Ports) belegt → nicht still weiterlaufen
            if (explain) System.err.println(if (o.strictPort) "MCP-Port ${o.port} belegt (--strict-port) – anderen Port wählen"
                else "MCP-Ports ${app.server.candidates.first()}..${app.server.candidates.last()} alle belegt")
            runCatching { app.shutdown() }; return 1
        }
        if (o.fixedPort && app.server.running && app.server.actualPort != o.port && explain)
            System.err.println("MCP-Port ${o.port} belegt – weiche auf Port ${app.server.actualPort} aus")
        val done = CountDownLatch(1)
        app.onExpired = { done.countDown() }
        app.onRemoteShutdown = { done.countDown() }            // clone_shutdown: sauber beenden (Exit 0 → systemd startet nicht neu)
        val exit = java.util.concurrent.atomic.AtomicInteger(0)
        app.onRemoteRestart = { exit.set(Daemon.restart(args, if (lock.quiet) null else Daemon.defaultLog())); done.countDown() }
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { app.shutdown() }; done.countDown() })
        if (lock.expiresAt > 0) expiryWatch(lock) { done.countDown() }
        if (!lock.quiet) {
            // Modelle sind nach kurzer Erkennung bereit – Status danach melden
            Thread.sleep(1500)
            out(info(app, o) + "Modell: ${app.model.value?.let { "${it.id} (${it.provider.label})" } ?: "noch keins erkannt"}\n")
        }
        done.await()
        Thread.sleep(200); runCatching { app.shutdown() }       // 403 bzw. Antwort auf clone_shutdown noch ausliefern, dann sauber beenden
        return exit.get()
    }

    /** Beendet den Klon auch ohne Anfragen pünktlich zum Ablauf (prüft spätestens alle 30 s). */
    fun expiryWatch(lock: SecureLock, now: () -> Long = System::currentTimeMillis, onExpired: () -> Unit): Thread =
        Thread({
            while (!lock.expired(now())) runCatching { Thread.sleep((lock.expiresAt - now() + 50).coerceIn(10, 30_000)) }
            onExpired()
        }, "claudia-expiry").apply { isDaemon = true; start() }
}

/**
 * `--daemon`: startet denselben Befehl ohne `--daemon` in einer neuen Sitzung (`setsid`, sonst `nohup`), Ein-/Ausgabe
 * von bzw. nach /dev/null (stiller Klon) oder ins Log, und kehrt zurück. Stirbt der Hintergrundprozess in den ersten
 * [WAIT_MS] (z. B. Port belegt), wird dessen Exit-Code gemeldet.
 */
object Daemon {
    const val WAIT_MS = 1500L

    /** Programmaufruf dieses Prozesses (jpackage-Starter bzw. `java … MainKt …`) ohne `--daemon`. */
    fun selfCommand(args: Array<String>, info: ProcessHandle.Info = ProcessHandle.current().info()): List<String> {
        val cmd = info.command().orElse(null); val a = info.arguments().orElse(null)
        val full = if (cmd != null && a != null) listOf(cmd) + a
            else listOf(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), "app.claudia.MainKt") + args
        return full.filter { it != "--daemon" }
    }

    /** `setsid` (neue Sitzung, kein SIGHUP beim Schließen des Terminals), sonst `nohup`, sonst direkt. */
    fun detached(cmd: List<String>, which: (String) -> String? = ::onPath): List<String> =
        (which("setsid") ?: which("nohup"))?.let { listOf(it) + cmd } ?: cmd

    fun onPath(tool: String): String? = listOf("/usr/bin/$tool", "/bin/$tool").firstOrNull { File(it).canExecute() }

    /** systemd startet Dienste mit dieser Variable; dann übernimmt systemd den Neustart (Restart=on-failure). */
    const val RESTART_EXIT = 75

    /**
     * Neustart: unter systemd Exit-Code [RESTART_EXIT] (systemd startet neu), sonst denselben Aufruf verzögert (2 s, Port
     * frei) im Hintergrund starten und mit 0 enden.
     */
    fun restart(args: Array<String>, log: File?, env: Map<String, String> = System.getenv(),
                spawner: (List<String>, File?) -> Pair<Int, Long?> = { c, l -> spawn(c, l, waitMs = 300) }): Int {
        if (env["INVOCATION_ID"] != null) return RESTART_EXIT
        spawner(listOf("sh", "-c", "sleep 2; exec \"\$@\"", "claudia-restart") + selfCommand(args), log)
        return 0
    }

    fun defaultLog(): File = File(System.getProperty("user.home"), ".local/state/claudia/headless.log")

    /** Startet im Hintergrund → (Exit-Code, PID); PID null = sofort beendet. [log] null = /dev/null (stiller Klon). */
    fun spawn(cmd: List<String>, log: File?, waitMs: Long = WAIT_MS, start: (ProcessBuilder) -> Process = { it.start() }): Pair<Int, Long?> {
        val pb = ProcessBuilder(detached(cmd)).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
        if (log == null) pb.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD)
        else { log.parentFile?.mkdirs(); pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log)) }
        val p = runCatching { start(pb) }.getOrElse { return 1 to null }
        return if (p.waitFor(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS)) p.exitValue().let { if (it == 0) 1 else it } to null else 0 to p.pid()
    }
}
