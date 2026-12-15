package app.claudia

import app.claudia.core.UpdateCheck
import app.claudia.llm.CliBackend
import app.claudia.llm.CliBackends
import app.claudia.llm.CliPaths
import app.claudia.mcp.McpRegistry
import app.claudia.peer.CloneEntry
import app.claudia.peer.CloneList
import app.claudia.peer.PeerKind
import app.claudia.peer.PeerTarget
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI

/**
 * System- & Verbindungs-Check („Doctor“, v0.9.34): ssh-Client, LLM-Backends (Ollama, Lemonade, FreeLLMAPI, OpenRouter,
 * Claude CLI), CLI-Agenten/Harnesses (claude, codex, gemini … inkl. Version), externe MCP-Server, alle Klone und
 * Schreibrechte der eigenen Ordner. Nur lesende, kurze Prüfungen.
 */
object SystemDoctor {
    /** [INFO] = neutral/grau (z. B. optionales Programm nicht installiert) – zählt wie [WARN] nicht als Problem. */
    enum class Level { OK, INFO, WARN, FAIL }
    data class Check(val group: String, val name: String, val level: Level, val detail: String)

    const val TIMEOUT_MS = 1200

    fun run(app: Claudia): List<Check> = buildList {
        val path = System.getenv("PATH") ?: ""
        // Werkzeuge
        add(which("ssh", path)?.let { Check("System", "ssh-Client", Level.OK, it) }
            ?: Check("System", "ssh-Client", Level.FAIL, "ssh fehlt – nötig für Klon-Tunnel („sudo apt install openssh-client“)"))
        // LLM-Backends (alle optional: fehlt eins, ist das nur ein Hinweis)
        add(port("LLM-Backends", "Ollama", "127.0.0.1", 11434))
        add(port("LLM-Backends", "Lemonade", "127.0.0.1", 8000))
        if (app.config.freeLlmApi) add(url("LLM-Backends", "FreeLLMAPI", app.config.freeLlmApiUrl, Level.FAIL))
        else add(Check("LLM-Backends", "FreeLLMAPI", Level.WARN, "abgeschaltet"))
        add(if (app.config["openrouter_api_key"] != null) Check("LLM-Backends", "OpenRouter", Level.OK, "API-Key hinterlegt")
            else Check("LLM-Backends", "OpenRouter", Level.WARN, "kein API-Key (nur freie Modelle ohne Key)"))
        // CLI-Agenten / Harnesses: dieselbe erweiterte Suche wie die CLI-Backends (PATH, ~/.local/bin, npm/nvm/volta/fnm,
        // Login-Shell-PATH, Systemordner) – inkl. `--version`
        val backends = runCatching { CliBackends.parse(app.cliBackends.text()) }.getOrDefault(emptyList())
        addAll(harnesses(System.getenv(), File(System.getProperty("user.home")), CliPaths.machineDirs(), backends))
        // MCP
        val servers = app.mcp.servers.value
        if (servers.isEmpty()) add(Check("MCP", "Externe Server", Level.OK, "keine eingetragen"))
        servers.forEach { s ->
            add(Check("MCP", s.name, if (s.status == McpRegistry.Status.CONNECTED || s.status == McpRegistry.Status.DISABLED) Level.OK else Level.FAIL,
                when (s.status) { McpRegistry.Status.CONNECTED -> "verbunden (${s.tools.size} Werkzeuge)"; McpRegistry.Status.NEEDS_TOKEN -> "Token fehlt"; McpRegistry.Status.DISABLED -> "deaktiviert"; else -> s.note ?: "offline" }))
        }
        add(Check("MCP", "Eigener Server", if (app.server.running || !app.mcpServerWanted) Level.OK else Level.WARN,
            if (app.server.running) "Port ${app.server.actualPort}" else if (app.mcpServerWanted) "nicht gestartet" else "aus"))
        // Klone: alle aus der Klon-Verwaltung (Remote/LAN, abgesichert, verbundene Schwestern) inkl. Versionsabgleich
        addAll(clones(app))
        // Schreibrechte
        add(writable("Ordner", "Konfiguration", app.config.dir))
        add(writable("Ordner", "Sitzungsarchiv", app.archive.dir))
        add(writable("Ordner", "Arbeitsordner", app.activeTab.value.workspace.value))
    }

    const val HARNESS_GROUP = "CLI-Agenten / Harnesses"

    /** Bekannter lokaler CLI-Agent / Harness: Anzeigename + Programmname. */
    data class Harness(val name: String, val program: String)

    val HARNESSES = listOf(
        Harness("Claude Code", "claude"), Harness("OpenAI Codex CLI", "codex"), Harness("Hermes", "hermes"),
        Harness("Gemini CLI", "gemini"), Harness("Aider", "aider"), Harness("OpenCode", "opencode"), Harness("Antigravity", "antigravity"),
    )

    /**
     * Sucht jedes [list]-Programm wie [CliBackends.find] (PATH, Home-Ordner, [extra]) und fragt `--version` ab (parallel).
     * Gefunden + Version → grün `Pfad (Claude Code 2.0.14)`; gefunden ohne Version → gelb; fehlt → grau
     * „nicht installiert (optional)“ bzw. gelb, wenn es als aktives CLI-Backend eingetragen ist.
     */
    fun harnesses(env: Map<String, String>, home: File, extra: List<File>, backends: List<CliBackend> = emptyList(),
                  list: List<Harness> = HARNESSES, version: (File, List<File>) -> String? = { f, d -> CliPaths.version(f, d) }): List<Check> {
        val dirs = CliPaths.dirs(env, home, extra)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(list.size.coerceIn(1, 8)) { r -> Thread(r, "doctor-cli").apply { isDaemon = true } }
        try {
            val jobs = list.map { h ->
                val bin = CliPaths.find(h.program, env, home, extra)
                Triple(h, bin, bin?.let { f -> pool.submit<String?> { version(f, dirs) } })
            }
            return jobs.map { (h, bin, job) ->
                val v = job?.let { runCatching { it.get(8, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull() }
                val used = backends.firstOrNull { it.enabled && File(it.program).name == h.program }
                harnessCheck(h, bin?.path, v, used?.name)
            }
        } finally { pool.shutdownNow() }
    }

    /** Prüfzeile eines Harness (ohne Prozess testbar). [backend] = Name eines aktiven CLI-Backends, das dieses Programm nutzt. */
    fun harnessCheck(h: Harness, path: String?, version: String?, backend: String? = null): Check {
        val label = "${h.name} (${h.program})"
        return when {
            path == null && backend != null -> Check(HARNESS_GROUP, label, Level.WARN, "nicht gefunden – aber als CLI-Backend „$backend“ eingetragen")
            path == null -> Check(HARNESS_GROUP, label, Level.INFO, "nicht installiert (optional)")
            version == null -> Check(HARNESS_GROUP, label, Level.WARN, "$path (Version nicht ermittelbar)")
            else -> Check(HARNESS_GROUP, label, Level.OK, "$path (${versionLabel(h.name, version)})")
        }
    }

    /** `2.0.14 (Claude Code)` → `Claude Code 2.0.14`; reine Nummer → `Name 1.2.3`; sonst die Zeile unverändert. */
    fun versionLabel(name: String, raw: String): String {
        val line = raw.trim()
        Regex("""^v?(\d[\w.+-]*)\s+\((.+)\)$""").find(line)?.let { return "${it.groupValues[2]} ${it.groupValues[1]}" }
        return if (Regex("""^v?\d[\w.+-]*$""").matches(line)) "$name ${line.removePrefix("v")}" else line
    }

    /** Höchstdauer je Klon für Handshake + Versionsabfrage (alle Klone laufen parallel). */
    const val CLONE_TIMEOUT_MS = 8000L

    /** Ergebnis einer Klon-Prüfung (ohne Netz testbar): [reachable] = Port offen, [version] aus Hello/clone_status. */
    data class CloneProbe(val name: String, val address: String, val reachable: Boolean, val answered: Boolean, val version: String?,
                          val error: String? = null, val tunnel: Boolean = false)

    /**
     * Alle Klone wie unter Einstellungen → Klone ([CloneList]): gespeicherte Remote-/LAN-Klone
     * (`remotes.json`, z. B. `bunker`), gebaute abgesicherte Klone (`secure_clones.json`) und verbundene Schwestern.
     * Je Klon: Port offen? → Handshake wie „Prüfen“ (Version) – parallel, je höchstens [CLONE_TIMEOUT_MS].
     */
    fun clones(app: Claudia): List<Check> {
        val entries = CloneList.of(app.peers.peers.value, app.remotes.list.value, app.secureClones.list.value)
        if (entries.isEmpty()) return listOf(Check("Klone", "Klone", Level.OK, "keine eingetragen"))
        val known = app.peers.targets().associateBy { it.url }
        val pool = java.util.concurrent.Executors.newFixedThreadPool(entries.size.coerceIn(1, 8)) { r -> Thread(r, "doctor-clone").apply { isDaemon = true } }
        try {
            val jobs = entries.map { e ->
                val target = known[e.url]
                    ?: e.remote?.let { PeerTarget(it.url, it.token, e.kind, label = it.name) }
                    ?: e.secure?.let { PeerTarget(it.url, it.secret, PeerKind.SECURE, label = e.name) }
                e to pool.submit<CloneProbe> { probe(app, e, target) }
            }
            return jobs.map { (e, f) ->
                val p = runCatching { f.get(CLONE_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrElse {
                    f.cancel(true)
                    CloneProbe(e.name, address(e.url), true, false, e.peer?.version, "keine Antwort innerhalb ${CLONE_TIMEOUT_MS / 1000} s")
                }
                cloneCheck(p)
            }
        } finally { pool.shutdownNow() }
    }

    private fun address(url: String): String = runCatching { java.net.URI(url).let { "${it.host}:${it.port}" } }.getOrDefault(url)

    private fun probe(app: Claudia, e: CloneEntry, t: PeerTarget?): CloneProbe {
        val u = runCatching { URI(e.url) }.getOrNull()
        val host = u?.host?.removeSurrounding("[", "]") ?: "?"
        val tunnel = e.secure != null && !e.secure.local
        if (u == null || !tcpOpen(host, u.port)) return CloneProbe(e.name, address(e.url), false, false, null, tunnel = tunnel)
        if (t == null) return CloneProbe(e.name, address(e.url), true, false, e.peer?.version, "kein Token bekannt")
        return runCatching { app.peers.hello(t) }.fold(
            { CloneProbe(e.name, address(e.url), true, true, it.version ?: e.peer?.version) },
            { CloneProbe(e.name, address(e.url), true, false, e.peer?.version, it.message?.take(80) ?: it.javaClass.simpleName) })
    }

    /** Versionsstatus gegenüber der eigenen Version: aktuell/neuer → OK, älter/unbekannt → Hinweis. */
    fun versionStatus(version: String?, current: String = AppVersion.NAME): Pair<Level, String> {
        val v = version?.trim()?.removePrefix("v")?.takeIf { it.isNotEmpty() } ?: return Level.WARN to "Version unbekannt"
        val c = current.removePrefix("v")
        return when {
            UpdateCheck.newer(c, v) -> Level.WARN to "v$v – ältere Version, Update nötig"
            UpdateCheck.newer(v, c) -> Level.OK to "v$v – neuere Version"
            else -> Level.OK to "v$v – aktuell"
        }
    }

    /** Prüfzeile eines Klons: `erreichbar (v0.9.31 – ältere Version, Update nötig)` usw. */
    fun cloneCheck(p: CloneProbe, current: String = AppVersion.NAME): Check = when {
        !p.reachable -> Check("Klone", p.name, Level.FAIL, "${p.address} nicht erreichbar" + if (p.tunnel) " – Tunnel offen?" else "")
        !p.answered -> Check("Klone", p.name, Level.WARN, "${p.address} Port offen, aber keine Klon-Antwort (${p.error ?: "unbekannt"})" +
            (p.version?.let { " · zuletzt v${it.removePrefix("v")}" } ?: ""))
        else -> versionStatus(p.version, current).let { (lvl, txt) -> Check("Klone", p.name, lvl, "${p.address} erreichbar ($txt)") }
    }

    /** Ausführbares [cmd] im [path] (wie `which`) oder null. */
    fun which(cmd: String, path: String): String? =
        path.split(File.pathSeparatorChar).filter { it.isNotBlank() }.map { File(it, cmd) }.firstOrNull { it.isFile && it.canExecute() }?.path

    fun tcpOpen(host: String, port: Int, timeoutMs: Int = TIMEOUT_MS): Boolean =
        port in 1..65535 && runCatching { Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }; true }.getOrDefault(false)

    /** Optionales lokales Backend: erreichbar → OK, sonst nur Hinweis. */
    fun port(group: String, name: String, host: String, port: Int): Check =
        if (tcpOpen(host, port)) Check(group, name, Level.OK, "$host:$port erreichbar") else Check(group, name, Level.WARN, "$host:$port nicht erreichbar (optional)")

    fun url(group: String, name: String, url: String, missing: Level): Check {
        val u = runCatching { URI(url) }.getOrNull()
        val host = u?.host ?: return Check(group, name, Level.FAIL, "ungültige Adresse: $url")
        val p = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80
        return if (tcpOpen(host, p)) Check(group, name, Level.OK, "$host:$p erreichbar") else Check(group, name, missing, "$host:$p nicht erreichbar")
    }

    /** Ordner anlegbar und beschreibbar (Probe-Datei wird sofort wieder gelöscht)? */
    fun writable(group: String, name: String, dir: File): Check {
        val ok = runCatching {
            dir.mkdirs()
            val f = File.createTempFile(".doctor-", ".tmp", dir); f.delete(); true
        }.getOrDefault(false)
        return Check(group, name, if (ok) Level.OK else Level.FAIL, dir.path + if (ok) " beschreibbar" else " nicht beschreibbar")
    }
}
