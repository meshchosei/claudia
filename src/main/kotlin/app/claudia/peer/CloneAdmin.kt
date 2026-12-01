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
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Fern-Administration eines Klons (MCP-Werkzeuge `clone_status`, `clone_exec`, `clone_shutdown` auf dem Klon; nur mit
 * gültigem Bearer-Token bzw. eincompiliertem Schlüssel erreichbar). Hier die Rechner-Auskunft und die Befehlsausführung.
 */
object CloneAdmin {
    const val STATUS = "clone_status"
    const val EXEC = "clone_exec"
    const val SHUTDOWN = "clone_shutdown"
    val TOOLS = listOf(STATUS, EXEC, SHUTDOWN)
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
        runCatching {
            val mem = File(procDir, "meminfo").readLines().associate { l -> l.substringBefore(':') to (l.substringAfter(':').trim().split(' ')[0].toLongOrNull() ?: 0L) * 1024 }
            mem["MemTotal"]?.let { o.put("mem_total_bytes", it) }
            (mem["MemAvailable"] ?: mem["MemFree"])?.let { o.put("mem_free_bytes", it) }
        }
        val disk = workdir.takeIf { it.exists() } ?: File("/")
        o.put("disk_path", disk.path).put("disk_free_bytes", disk.usableSpace).put("disk_total_bytes", disk.totalSpace)
        return o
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

/**
 * Werkzeug für das LLM: verbundene Klone verwalten (Status, Befehl, Beenden). Befehle und Beenden fragen hier den
 * Menschen; der Klon selbst führt sie mit dem gültigen Schlüssel direkt aus.
 */
class CloneAdminTool(private val net: PeerNetwork) : Tool {
    override val name = "clone_admin"
    override val description = "Fern-Administration eines verbundenen Klons (Server): action=status (Hostname, OS, Uptime, CPU-Last, RAM, Platz, " +
        "Restlaufzeit des Schlüssels), action=exec (Administrationsbefehl auf dem Klon-Rechner, liefert exitCode/stdout/stderr), " +
        "action=shutdown (Klon-Prozess sofort beenden)."
    override val parameters = params("instance" to str("Klon-ID (siehe verbundene Klone)"), "action" to str("status, exec oder shutdown"),
        "command" to str("Befehl für exec"), "workdir" to str("Arbeitsordner für exec (optional)"), "timeout_seconds" to int("Zeitlimit für exec, Standard 60, höchstens 600"),
        required = listOf("instance", "action"))

    override fun confirmation(args: JSONObject): ConfirmRequest? = when (args.optString("action")) {
        "exec" -> ConfirmRequest(name, "Befehl auf Klon ${args.optString("instance")}: ${args.optString("command")}", args.optString("workdir"), critical = true)
        "shutdown" -> ConfirmRequest(name, "Klon ${args.optString("instance")} beenden", critical = true)
        else -> null
    }

    override suspend fun run(args: JSONObject): ToolOutput {
        val id = args.optString("instance").ifBlank { return ToolOutput("instance fehlt", isError = true) }
        val (tool, a, timeout) = when (args.optString("action")) {
            "status" -> Triple(CloneAdmin.STATUS, JSONObject(), 60_000L)
            "exec" -> {
                val t = args.optLong("timeout_seconds", CloneAdmin.DEFAULT_TIMEOUT_S).coerceIn(1, CloneAdmin.MAX_TIMEOUT_S)
                Triple(CloneAdmin.EXEC, JSONObject().put("command", args.optString("command")).put("timeout_seconds", t)
                    .apply { args.optString("workdir").takeIf { it.isNotBlank() }?.let { put("workdir", it) } }, (t + 15) * 1000)
            }
            "shutdown" -> Triple(CloneAdmin.SHUTDOWN, JSONObject(), 60_000L)
            else -> return ToolOutput("action: status, exec oder shutdown", isError = true)
        }
        return runCatching { net.call(id, tool, a, timeout) }.fold(
            { ToolOutput(clip(it.toString(2)), isError = tool == CloneAdmin.EXEC && it.optInt("exitCode") != 0) },
            { ToolOutput("Klon $id: ${it.message}", isError = true) })
    }
}

/** ISO-Zeit oder null. */
internal fun isoOrNull(ms: Long): String? = if (ms <= 0) null else Instant.ofEpochMilli(ms).toString()
