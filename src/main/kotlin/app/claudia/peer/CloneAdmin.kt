package app.claudia.peer

import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Tool
import app.claudia.tools.ToolOutput
import app.claudia.tools.clip
import app.claudia.tools.int
import app.claudia.tools.params
import app.claudia.tools.str
import org.json.JSONObject
import java.io.File
import java.lang.management.ManagementFactory
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Fern-Administration eines Klons (MCP-Werkzeuge `clone_status`, `clone_exec`, `clone_shutdown` auf dem Klon; nur mit
 * gültigem Bearer-Token bzw. eincompiliertem Schlüssel erreichbar). Hier die Rechner-Auskunft und die Befehlsausführung.
 */
object CloneAdmin {
    const val STATUS = "clone_status"
    const val EXEC = "clone_exec"
    const val SHUTDOWN = "clone_shutdown"
    const val SERVICES = "clone_services"
    const val LOGS = "clone_logs"
    const val READ_FILE = "clone_read_file"
    const val WRITE_FILE = "clone_write_file"
    const val CONTROL = "clone_control"
    const val GET_MODELS = "clone_get_models"
    const val SET_MODEL = "clone_set_model"
    /** Antwort-Check des aktiven Modells: winziger Prompt, ohne Ausweichen (seit 0.9.23). */
    const val PING_MODEL = "clone_ping_model"
    const val SET_PROVIDER_KEY = "clone_set_provider_key"
    const val DELETE_PROVIDER_KEY = "clone_delete_provider_key"
    const val PROVIDER_STATUS = "clone_get_provider_status"
    const val REFRESH_MODELS = "clone_refresh_models"
    /** Anbieter, deren Key Mutter direkt im Admin-Overlay an einen Klon senden kann (Slug → Anzeigename); `custom` = eigener Endpunkt. */
    /** Aus `providers.json` (`featured`) – keine fest verdrahteten Anbieter im Code. */
    val KEY_PROVIDERS: Map<String, String> get() = app.claudia.llm.ProviderData.PACKAGED.let { d ->
        LinkedHashMap<String, String>().apply { d.featured.forEach { s -> put(s, d.provider(s)?.name ?: s) }; put("custom", "Eigener Endpunkt") } }
    val TOOLS = listOf(STATUS, EXEC, SHUTDOWN, SERVICES, LOGS, READ_FILE, WRITE_FILE, CONTROL, GET_MODELS, SET_MODEL)
    /** Höchstens so viele Zeichen je stdout/stderr. */
    const val MAX_OUTPUT = 100_000
    const val DEFAULT_TIMEOUT_S = 60L
    const val MAX_TIMEOUT_S = 600L

    /** Hostname, OS, Uptime, Last, RAM, Platz – aus /proc (Linux), sonst aus der JVM. */
    fun systemInfo(workdir: File, procDir: File = File("/proc"), osRelease: File = File("/etc/os-release")): JSONObject {
        val o = JSONObject()
        o.put("hostname", runCatching { File("/etc/hostname").readText().trim().ifEmpty { null } }.getOrNull()
            ?: runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("?"))
        val pretty = runCatching { osRelease.readLines().firstOrNull { it.startsWith("PRETTY_NAME=") }?.substringAfter('=')?.trim('"') }.getOrNull()
        o.put("os", pretty ?: "${System.getProperty("os.name")} ${System.getProperty("os.version")}")
        o.put("kernel", System.getProperty("os.version")).put("arch", System.getProperty("os.arch"))
        runCatching { File(procDir, "uptime").readText().trim().split(' ')[0].toDouble().toLong() }.getOrNull()?.let { o.put("uptime_s", it).put("uptime", duration(it * 1000)) }
        val load = runCatching { File(procDir, "loadavg").readText().trim().split(' ').take(3).map { it.toDouble() } }.getOrNull()
            ?: ManagementFactory.getOperatingSystemMXBean().systemLoadAverage.takeIf { it >= 0 }?.let { listOf(it) }
        load?.let { o.put("cpu_load", org.json.JSONArray(it)) }
        o.put("cpus", Runtime.getRuntime().availableProcessors())
        // Echte CPU-Auslastung des Containers/Prozesses (Proxmox-LXC zeigt sonst oft die Last des Hosts)
        containerCpu()?.let { (pct, src) -> o.put("cpu_percent", Math.round(pct * 10) / 10.0).put("cpu_source", src) }
        runCatching {
            val mem = File(procDir, "meminfo").readLines().associate { l -> l.substringBefore(':') to (l.substringAfter(':').trim().split(' ')[0].toLongOrNull() ?: 0L) * 1024 }
            mem["MemTotal"]?.let { o.put("mem_total_bytes", it) }
            (mem["MemAvailable"] ?: mem["MemFree"])?.let { o.put("mem_free_bytes", it) }
        }
        val disk = workdir.takeIf { it.exists() } ?: File("/")
        o.put("disk_path", disk.path).put("disk_free_bytes", disk.usableSpace).put("disk_total_bytes", disk.totalSpace)
        return o
    }

    /**
     * CPU-Auslastung in Prozent der verfügbaren Kerne: cgroup v2 (`cpu.stat` usage_usec, zwei Messungen im Abstand
     * [sampleMs], Kerne aus `cpu.max`), sonst cgroup v1 (`cpuacct.usage`), sonst Summe aus `ps -eo pcpu`.
     * Liefert (Prozent, Quelle) oder null.
     */
    fun containerCpu(cgroup: File = File("/sys/fs/cgroup"), sampleMs: Long = 300, cores: Int = Runtime.getRuntime().availableProcessors(),
                     ps: () -> String? = { runCatching { ProcessBuilder("ps", "-eo", "pcpu=").redirectErrorStream(true).start().let { p ->
                         val t = p.inputStream.bufferedReader().readText(); if (p.waitFor() == 0) t else null } }.getOrNull() }): Pair<Double, String>? {
        fun usageUsec(): Long? = runCatching { File(cgroup, "cpu.stat").readLines().firstOrNull { it.startsWith("usage_usec ") }?.substringAfter(' ')?.trim()?.toLong() }.getOrNull()
            ?: runCatching { File(cgroup, "cpuacct/cpuacct.usage").readText().trim().toLong() / 1000 }.getOrNull()
        val limit = runCatching { File(cgroup, "cpu.max").readText().trim().split(' ').let { (q, p) -> if (q == "max") null else q.toDouble() / p.toDouble() } }.getOrNull()
        val n = (limit ?: cores.toDouble()).coerceAtLeast(0.01)
        val a = usageUsec()
        if (a != null) {
            val t0 = System.nanoTime()
            runCatching { Thread.sleep(sampleMs) }
            val b = usageUsec()
            val dt = (System.nanoTime() - t0) / 1000.0
            if (b != null && dt > 0) return ((b - a) / (dt * n) * 100).coerceIn(0.0, 100.0) to (if (limit != null) "cgroup (%.1f Kerne)".format(java.util.Locale.ROOT, limit) else "cgroup")
        }
        val sum = ps()?.lines()?.mapNotNull { it.trim().replace(',', '.').toDoubleOrNull() }?.sum() ?: return null
        return (sum / cores).coerceIn(0.0, 100.0) to "ps"
    }

    /** Restlaufzeit des Schlüssels: null = unbegrenzt. */
    fun remaining(expiresAt: Long, now: Long = System.currentTimeMillis()): Long? = if (expiresAt <= 0) null else (expiresAt - now).coerceAtLeast(0)

    /** „3 T 4 h“, „2 h 05 min“, „12 min“. */
    fun duration(ms: Long): String {
        val m = ms / 60_000; val h = m / 60; val d = h / 24
        return when { d > 0 -> "$d T ${h % 24} h"; h > 0 -> "$h h %02d min".format(m % 60); else -> "$m min" }
    }

    /** Befehl mit `sh -c` ausführen → exitCode, stdout, stderr (gekürzt), timed_out. */
    fun exec(command: String, workdir: File, timeoutS: Long = DEFAULT_TIMEOUT_S): JSONObject {
        require(command.isNotBlank()) { "command fehlt" }
        require(workdir.isDirectory) { "Arbeitsordner gibt es nicht: ${workdir.path}" }
        val t = timeoutS.coerceIn(1, MAX_TIMEOUT_S)
        val out = File.createTempFile("claudia-exec", ".out"); val err = File.createTempFile("claudia-exec", ".err")
        try {
            val p = ProcessBuilder("sh", "-c", command).directory(workdir).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .redirectOutput(out).redirectError(err).start()
            val done = p.waitFor(t, TimeUnit.SECONDS)
            if (!done) { p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly(); p.waitFor(5, TimeUnit.SECONDS) }
            fun read(f: File) = f.readText().let { if (it.length > MAX_OUTPUT) it.take(MAX_OUTPUT) + "\n… (gekürzt)" else it }
            return JSONObject().put("exitCode", if (done) p.exitValue() else -1).put("stdout", read(out)).put("stderr", read(err))
                .put("timed_out", !done).put("workdir", workdir.path)
        } finally { out.delete(); err.delete() }
    }
}

/** Ergebnis eines Hilfsbefehls. */
data class ShellOut(val code: Int, val out: String, val err: String = "")

/** Führt Hilfsbefehle (systemctl, journalctl, ss, ps) ohne Shell aus; Tests ersetzen ihn. */
fun interface AdminShell {
    fun run(cmd: List<String>, timeoutS: Long): ShellOut

    companion object {
        val PROCESS = AdminShell { cmd, timeoutS ->
            runCatching {
                val p = ProcessBuilder(cmd).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null"))).start()
                val out = java.util.concurrent.CompletableFuture.supplyAsync { p.inputStream.bufferedReader().readText() }
                val err = java.util.concurrent.CompletableFuture.supplyAsync { p.errorStream.bufferedReader().readText() }
                if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) { p.destroyForcibly(); return@runCatching ShellOut(-1, "", "Zeitlimit ($timeoutS s)") }
                ShellOut(p.exitValue(), out.get(5, TimeUnit.SECONDS), err.get(5, TimeUnit.SECONDS))
            }.getOrElse { ShellOut(127, "", it.message ?: it.toString()) }
        }
    }
}

/** Server-Verwaltung: Dienste, Prozesse, Ports, Logs, Dateien (für clone_services, clone_logs, clone_read_file, clone_write_file). */
object ServerAdmin {
    /** Wichtige Dienste, die in der Übersicht immer erscheinen (sofern vorhanden). */
    val IMPORTANT = listOf("ssh", "sshd", "nginx", "apache2", "httpd", "caddy", "docker", "containerd", "podman", "postgresql", "mysql", "mariadb",
        "redis-server", "redis", "mongod", "cron", "crond", "fail2ban", "ufw", "firewalld", "ollama", "systemd-journald", "systemd-timesyncd",
        "networking", "NetworkManager", "rsyslog", "unattended-upgrades", "tailscaled", "wg-quick@wg0")
    private val UNIT = Regex("^[A-Za-z0-9@._:\\-]{1,120}$")
    const val MAX_FILE = 1_000_000L
    const val MAX_LOG_LINES = 2000

    data class Service(val unit: String, val load: String, val active: String, val sub: String, val description: String) {
        fun toJson(): JSONObject = JSONObject().put("unit", unit).put("load", load).put("active", active).put("sub", sub).put("description", description)
    }
    data class Proc(val pid: Long, val user: String, val cpu: Double, val mem: Double, val rssKb: Long, val command: String) {
        fun toJson(): JSONObject = JSONObject().put("pid", pid).put("user", user).put("cpu", cpu).put("mem", mem).put("rss_kb", rssKb).put("command", command)
    }
    data class Port(val proto: String, val local: String, val port: Int, val process: String?) {
        fun toJson(): JSONObject = JSONObject().put("proto", proto).put("local", local).put("port", port).putOpt("process", process)
    }

    /** Dienstname prüfen und ggf. `.service` ergänzen. */
    fun unit(name: String): String {
        val n = name.trim()
        require(UNIT.matches(n) && !n.startsWith("-")) { "Ungültiger Dienstname: $name" }
        return if ('.' in n.substringAfterLast('@')) n else "$n.service"
    }

    /** `systemctl list-units --type=service --all --plain --no-legend` → Dienste. */
    fun parseUnits(text: String): List<Service> = text.lines().map { it.trim().removePrefix("●").trim() }.filter { it.isNotEmpty() }.mapNotNull { l ->
        val f = l.split(Regex("\\s+"), limit = 5)
        if (f.size < 4 || !f[0].contains(".service")) null else Service(f[0], f[1], f[2], f[3], f.getOrElse(4) { "" })
    }

    /** Wichtige (oder alle) Dienste; Claudia-Klone immer. */
    fun services(sh: AdminShell, all: Boolean): List<Service> {
        val r = sh.run(listOf("systemctl", "list-units", "--type=service", "--all", "--plain", "--no-legend", "--no-pager"), 20)
        val units = parseUnits(r.out)
        if (all) return units
        val names = IMPORTANT.map { if ('.' in it.substringAfterLast('@')) it else "$it.service" }.toSet()
        return units.filter { it.unit in names || it.unit.startsWith("claudia-clone-") }
    }

    /** start/stop/restart; ohne Rechte (polkit) zweiter Versuch mit `sudo -n`. */
    fun serviceAction(sh: AdminShell, action: String, name: String): JSONObject {
        require(action in setOf("start", "stop", "restart")) { "action: start, stop oder restart" }
        val u = unit(name)
        var r = sh.run(listOf("systemctl", action, u), 60)
        var via = "systemctl"
        if (r.code != 0 && sh.run(listOf("sudo", "-n", "true"), 5).code == 0) { r = sh.run(listOf("sudo", "-n", "systemctl", action, u), 60); via = "sudo -n systemctl" }
        val active = sh.run(listOf("systemctl", "is-active", u), 10).out.trim()
        return JSONObject().put("ok", r.code == 0).put("unit", u).put("action", action).put("exitCode", r.code).put("via", via)
            .put("output", (r.out + r.err).trim().take(4000)).put("active", active)
            .apply { if (r.code != 0) put("hint", "Keine Rechte? Der Klon-Nutzer braucht eine sudoers-Regel (NOPASSWD) für systemctl $action $u.") }
    }

    /** `ps -eo pid,user,pcpu,pmem,rss,comm --sort=-pcpu` → Prozesse. */
    fun parsePs(text: String): List<Proc> = text.lines().drop(1).map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { l ->
        val f = l.split(Regex("\\s+"), limit = 6)
        if (f.size < 6) null else runCatching { Proc(f[0].toLong(), f[1], f[2].toDouble(), f[3].toDouble(), f[4].toLong(), f[5]) }.getOrNull()
    }

    fun processes(sh: AdminShell, sortBy: String, limit: Int = 10): List<Proc> =
        parsePs(sh.run(listOf("ps", "-eo", "pid,user,pcpu,pmem,rss,comm", "--sort=-$sortBy"), 10).out).take(limit)

    /** `ss -tlnpH` → lauschende TCP-Ports. */
    fun parseSs(text: String): List<Port> = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { l ->
        val f = l.split(Regex("\\s+"))
        if (f.size < 4) return@mapNotNull null
        val local = f[3]
        val port = local.substringAfterLast(':').toIntOrNull() ?: return@mapNotNull null
        val proc = Regex("\"([^\"]+)\"").find(l)?.groupValues?.get(1)
        Port("tcp", local.substringBeforeLast(':'), port, proc)
    }.distinctBy { it.local + ":" + it.port }.sortedBy { it.port }

    fun ports(sh: AdminShell): List<Port> = parseSs(sh.run(listOf("ss", "-tlnpH"), 10).out)

    /** journalctl (optional Dienst, Priorität) bzw. Ende einer Log-Datei. */
    fun logs(sh: AdminShell, unit: String?, lines: Int, priority: String?, file: String?, grep: String?): JSONObject {
        val n = lines.coerceIn(1, MAX_LOG_LINES)
        val (source, text) = if (!file.isNullOrBlank()) {
            val f = File(file)
            require(f.isFile) { "Log-Datei nicht gefunden: $file" }
            require(f.canRead()) { "Keine Leserechte: $file" }
            "file:${f.path}" to tail(f, n)
        } else {
            val cmd = mutableListOf("journalctl", "--no-pager", "-o", "short-iso", "-n", n.toString())
            unit?.takeIf { it.isNotBlank() }?.let { cmd += listOf("-u", unit(it)) }
            priority?.takeIf { it.isNotBlank() }?.let { require(it in setOf("emerg", "alert", "crit", "err", "warning", "notice", "info", "debug")) { "priority ungültig" }; cmd += listOf("-p", it) }
            val r = sh.run(cmd, 30)
            if (r.code != 0 && r.out.isBlank()) error("journalctl: ${r.err.trim().ifEmpty { "Exit ${r.code}" }}")
            ("journal" + (unit?.takeIf { it.isNotBlank() }?.let { ":" + unit(it) } ?: "")) to r.out
        }
        var l = text.lines().dropLastWhile { it.isEmpty() }
        grep?.takeIf { it.isNotBlank() }?.let { g -> l = l.filter { it.contains(g, ignoreCase = true) } }
        return JSONObject().put("source", source).put("count", l.size).put("text", l.joinToString("\n"))
    }

    private fun tail(f: File, n: Int): String {
        java.io.RandomAccessFile(f, "r").use { raf ->
            val len = raf.length(); val start = (len - 512_000).coerceAtLeast(0)
            raf.seek(start)
            val bytes = ByteArray((len - start).toInt()); raf.readFully(bytes)
            return String(bytes, Charsets.UTF_8).lines().let { if (start > 0) it.drop(1) else it }.takeLast(n + 1).joinToString("\n")
        }
    }

    /** Textdatei lesen (≤ 1 MB, keine Binärdateien). */
    fun readFile(path: String): JSONObject {
        val f = File(expand(path))
        require(f.isFile) { "Datei nicht gefunden: ${f.path}" }
        require(f.canRead()) { "Keine Leserechte: ${f.path}" }
        require(f.length() <= MAX_FILE) { "Datei zu groß (${f.length()} B, höchstens $MAX_FILE B)" }
        val bytes = f.readBytes()
        require(bytes.none { it == 0.toByte() }) { "Binärdatei – nur Textdateien" }
        return JSONObject().put("path", f.path).put("text", String(bytes, Charsets.UTF_8)).put("size", bytes.size)
            .put("modified_ms", f.lastModified()).put("writable", f.canWrite())
    }

    /**
     * Textdatei schreiben: atomar (temporäre Datei im selben Ordner, dann umbenennen), Rechte bleiben. Mit
     * [expectedModified] (aus clone_read_file) wird abgelehnt, wenn die Datei inzwischen geändert wurde.
     */
    fun writeFile(path: String, text: String, expectedModified: Long?, backup: Boolean): JSONObject {
        val f = File(expand(path)).absoluteFile
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_FILE) { "Text zu groß (höchstens $MAX_FILE B)" }
        val dir = f.parentFile ?: error("Ungültiger Pfad")
        require(dir.isDirectory) { "Ordner gibt es nicht: ${dir.path}" }
        if (f.exists()) {
            require(f.isFile) { "Kein reguläre Datei: ${f.path}" }
            require(f.canWrite()) { "Keine Schreibrechte: ${f.path}" }
            if (expectedModified != null && expectedModified > 0 && f.lastModified() != expectedModified)
                error("Datei wurde inzwischen auf dem Server geändert – neu öffnen")
        } else require(dir.canWrite()) { "Keine Schreibrechte im Ordner: ${dir.path}" }
        val perms = runCatching { java.nio.file.Files.getPosixFilePermissions(f.toPath()) }.getOrNull()
        if (backup && f.exists()) f.copyTo(File(dir, f.name + ".bak"), overwrite = true)
        val tmp = File.createTempFile(".${f.name}.", ".claudia", dir)
        try {
            tmp.writeBytes(bytes)
            perms?.let { runCatching { java.nio.file.Files.setPosixFilePermissions(tmp.toPath(), it) } }
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally { tmp.delete() }
        return JSONObject().put("ok", true).put("path", f.path).put("size", bytes.size).put("modified_ms", f.lastModified())
    }

    internal fun expand(p: String): String = p.trim().let { if (it == "~" || it.startsWith("~/")) System.getProperty("user.home") + it.drop(1) else it }
        .also { require(it.isNotEmpty()) { "path fehlt" } }
}

/**
 * Werkzeug für das LLM: verbundene Klone verwalten (Status, Befehl, Beenden). Befehle und Beenden fragen hier den
 * Menschen; der Klon selbst führt sie mit dem gültigen Schlüssel direkt aus.
 */
class CloneAdminTool(private val net: PeerNetwork, private val isMother: () -> Boolean = { true }) : Tool {
    override val name = "clone_admin"
    override val description = "Fern-Administration eines verbundenen Klons (Server): action=status (Hostname, OS, Uptime, CPU-Last, RAM, Platz, " +
        "Restlaufzeit des Schlüssels), action=exec (Administrationsbefehl auf dem Klon-Rechner, liefert exitCode/stdout/stderr), " +
        "action=shutdown (Klon-Prozess sofort beenden), action=models (Modelle des Klons), action=set_model (Standard-Modell des Klons dauerhaft wechseln, model). " +
        "instance: Instanz-ID, Anzeigename (z. B. bunker, vserver) oder Hostname."
    override val parameters = params("instance" to str("Klon: ID, Anzeigename oder Hostname"), "action" to str("status, exec, shutdown, models oder set_model"),
        "model" to str("Modell für set_model (ID oder provider:id)"),
        "command" to str("Befehl für exec"), "workdir" to str("Arbeitsordner für exec (optional)"), "timeout_seconds" to int("Zeitlimit für exec, Standard 60, höchstens 600"),
        required = listOf("instance", "action"))

    override fun confirmation(args: JSONObject): ConfirmRequest? = when (args.optString("action")) {
        "exec" -> ConfirmRequest(name, "Befehl auf Klon ${args.optString("instance")}: ${args.optString("command")}", args.optString("workdir"), critical = true)
        "shutdown" -> ConfirmRequest(name, "Klon ${args.optString("instance")} beenden", critical = true)
        "set_model" -> ConfirmRequest(name, "Standard-Modell von Klon ${args.optString("instance")} wechseln: ${args.optString("model")}")
        else -> null
    }

    override suspend fun run(args: JSONObject): ToolOutput {
        if (!isMother()) return ToolOutput(app.claudia.i18n.tr(app.claudia.MOTHER_ONLY), isError = true)
        val id = args.optString("instance").ifBlank { return ToolOutput("instance fehlt", isError = true) }
        val (tool, a, timeout) = when (args.optString("action")) {
            "status" -> Triple(CloneAdmin.STATUS, JSONObject(), 60_000L)
            "exec" -> {
                val t = args.optLong("timeout_seconds", CloneAdmin.DEFAULT_TIMEOUT_S).coerceIn(1, CloneAdmin.MAX_TIMEOUT_S)
                Triple(CloneAdmin.EXEC, JSONObject().put("command", args.optString("command")).put("timeout_seconds", t)
                    .apply { args.optString("workdir").takeIf { it.isNotBlank() }?.let { put("workdir", it) } }, (t + 15) * 1000)
            }
            "shutdown" -> Triple(CloneAdmin.SHUTDOWN, JSONObject(), 60_000L)
            "models" -> Triple(CloneAdmin.GET_MODELS, JSONObject(), 60_000L)
            "set_model" -> Triple(CloneAdmin.SET_MODEL, JSONObject().put("model", args.optString("model").ifBlank { return ToolOutput("model fehlt", isError = true) }), 60_000L)
            else -> return ToolOutput("action: status, exec, shutdown, models oder set_model", isError = true)
        }
        return runCatching { net.call(id, tool, a, timeout) }.fold(
            { ToolOutput(clip(it.toString(2)), isError = tool == CloneAdmin.EXEC && it.optInt("exitCode") != 0) },
            { ToolOutput("Klon $id: ${it.message}", isError = true) })
    }
}
