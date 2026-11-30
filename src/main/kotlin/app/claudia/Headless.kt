package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.mcp.McpServer
import app.claudia.tools.ConfirmationGate
import java.util.concurrent.CountDownLatch

/**
 * `claudia --headless [--port <n>] [--name <name>] [--local]`: CLAUDiA ohne Fenster als schlanker Hintergrund-Klon –
 * mit MCP-Server, LAN-Discovery (Standard: im LAN erreichbar, `--local` = nur 127.0.0.1), LLM-Pool und `delegate_task`.
 * Ideal für Linux-Mini-Server im LAN. Ohne Mensch am Gerät werden Aktionen, die eine Freigabe bräuchten (schreiben,
 * kritische Befehle), abgelehnt; lesende Werkzeuge und LLM-Arbeit laufen normal.
 */
object Headless {
    data class Options(val port: Int = McpServer.DEFAULT_PORT, val name: String? = null, val lan: Boolean = true)

    /** Optionen aus der Kommandozeile; null = kein `--headless`. Ungültige Werte → [IllegalArgumentException]. */
    fun parse(args: Array<String>): Options? {
        if ("--headless" !in args) return null
        var o = Options()
        var i = 0
        while (i < args.size) {
            when (val a = args[i]) {
                "--headless" -> {}
                "--local" -> o = o.copy(lan = false)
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
    fun start(o: Options, factory: (Options) -> Claudia = { Claudia(mcpPort = it.port, instanceId = it.name, forceLan = it.lan) }): Claudia {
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

    /** Läuft bis zum Prozessende (Strg+C / SIGTERM). */
    fun run(args: Array<String>): Int {
        val o = try { parse(args)!! } catch (e: IllegalArgumentException) { System.err.println(e.message); return 2 }
        Banner.print(Banner.TEXT)
        val app = start(o)
        val done = CountDownLatch(1)
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { app.shutdown() }; done.countDown() })
        // Modelle sind nach kurzer Erkennung bereit – Status danach melden
        Thread.sleep(1500)
        Banner.print(info(app, o) + "Modell: ${app.model.value?.let { "${it.id} (${it.provider.label})" } ?: "noch keins erkannt"}\n")
        done.await()
        return 0
    }
}
