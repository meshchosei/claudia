package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.core.SecureLock
import app.claudia.mcp.McpServer
import app.claudia.tools.ConfirmationGate
import java.util.concurrent.CountDownLatch

/**
 * `claudia --headless [--port <n>] [--name <name>] [--local] [--bind-all]`: CLAUDiA ohne Fenster als schlanker Hintergrund-Klon –
 * mit MCP-Server, LAN-Discovery (Standard: im LAN erreichbar, `--local` = nur 127.0.0.1), LLM-Pool und `delegate_task`.
 * Ideal für Linux-Mini-Server im LAN. Ohne Mensch am Gerät werden Aktionen, die eine Freigabe bräuchten (schreiben,
 * kritische Befehle), abgelehnt; lesende Werkzeuge und LLM-Arbeit laufen normal.
 */
object Headless {
    /** [bindAll]: abgesicherter Klon auf allen Schnittstellen statt nur 127.0.0.1 (`--bind-all`). */
    data class Options(val port: Int = McpServer.DEFAULT_PORT, val name: String? = null, val lan: Boolean = true, val bindAll: Boolean = false)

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
                "--port" -> o = o.copy(port = args.getOrNull(++i)?.toIntOrNull()?.takeIf { it in 0..65535 } ?: throw IllegalArgumentException("--port braucht eine Zahl 0–65535"))
                "--name" -> o = o.copy(name = instanceId(args.getOrNull(++i) ?: throw IllegalArgumentException("--name braucht einen Namen")))
                else -> when {
                    a.startsWith("--port=") -> o = o.copy(port = a.substringAfter('=').toIntOrNull()?.takeIf { it in 0..65535 } ?: throw IllegalArgumentException("--port braucht eine Zahl 0–65535"))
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
              factory: (Options) -> Claudia = { Claudia(mcpPort = it.port, instanceId = it.name, forceLan = it.lan && !lock.active, lock = lock, bindAll = it.bindAll) }): Claudia {
        val app = factory(o)
        app.gate = denyGate(app)
        app.start()
        return app
    }

    /** Statuszeilen für das Terminal (Token nur als Fundort, nie im Klartext). */
    fun info(app: Claudia, o: Options): String = buildString {
        append("CLAUDiA ${AppVersion.NAME} – Headless-Klon „${app.instances.selfId}“\n")
        append(if (app.server.running) "MCP-Server: ${app.lanUrl() ?: app.server.url}\n" else "MCP-Server: NICHT gestartet (Port ${o.port} belegt?)\n")
        append("Bearer-Token: in ${app.config.dir.path}/config.properties (mcp_token)")
        append(if (app.team() != null) " · LAN-Team-Secret gesetzt (Team-Klone koppeln automatisch)\n" else "\n")
        append("Arbeitsordner: ${app.workspace.value.path}\n")
        append(if (o.lan) "LAN-Discovery: an\n" else "LAN-Discovery: aus (--local)\n")
        append("Beenden mit Strg+C.\n")
    }

    /**
     * Läuft bis zum Prozessende (Strg+C / SIGTERM) bzw. bis das Zeitlimit eines abgesicherten Klons abläuft.
     * Abgesicherter Klon ([SecureLock.quiet]): im Terminal nur `CLAUDiA <version>` – keine Pfade, Tokens oder Optionen.
     */
    fun run(args: Array<String>, lock: SecureLock = EmbeddedSecurity.lock, out: (String) -> Unit = Banner::print): Int {
        val o = try { parse(args, implicit = lock.active)!! } catch (e: IllegalArgumentException) {
            if (lock.quiet) out(Banner.quiet()) else System.err.println(e.message); return 2
        }
        if (lock.quiet) out(Banner.quiet()) else out(Banner.TEXT)
        if (lock.expired()) return 0                          // abgelaufen: gar nicht erst starten
        val app = start(o, lock)
        val done = CountDownLatch(1)
        app.onExpired = { done.countDown() }
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { app.shutdown() }; done.countDown() })
        if (lock.expiresAt > 0) expiryWatch(lock) { done.countDown() }
        if (!lock.quiet) {
            // Modelle sind nach kurzer Erkennung bereit – Status danach melden
            Thread.sleep(1500)
            out(info(app, o) + "Modell: ${app.model.value?.let { "${it.id} (${it.provider.label})" } ?: "noch keins erkannt"}\n")
        }
        done.await()
        if (lock.expired()) { Thread.sleep(200); runCatching { app.shutdown() } }   // 403 noch ausliefern, dann sauber beenden
        return 0
    }

    /** Beendet den Klon auch ohne Anfragen pünktlich zum Ablauf (prüft spätestens alle 30 s). */
    fun expiryWatch(lock: SecureLock, now: () -> Long = System::currentTimeMillis, onExpired: () -> Unit): Thread =
        Thread({
            while (!lock.expired(now())) runCatching { Thread.sleep((lock.expiresAt - now() + 50).coerceIn(10, 30_000)) }
            onExpired()
        }, "claudia-expiry").apply { isDaemon = true; start() }
}
