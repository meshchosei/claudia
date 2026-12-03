package app.claudia.tools

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext

import app.claudia.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Führt Prozesse im Arbeitsordner aus (Zeitlimit, Ausgabe gekürzt). */
class ProcessRunner(private val workspace: () -> File) {
    data class Result(val exit: Int, val output: String, val timedOut: Boolean = false)

    suspend fun run(cmd: List<String>, dir: File = workspace(), timeoutSec: Long = 60): Result = withContext(Dispatchers.IO) {
        val p = ProcessBuilder(cmd).directory(dir).redirectErrorStream(true).apply { environment()["GIT_PAGER"] = "cat"; environment()["PAGER"] = "cat" }.start()
        p.outputStream.close()
        val out = StringBuilder()
        val reader = Thread { runCatching { p.inputStream.bufferedReader().use { r -> val buf = CharArray(8192); while (true) { val n = r.read(buf); if (n < 0) break; if (out.length < 200_000) out.append(buf, 0, n) } } } }
        reader.start()
        // in 20-ms-Schritten warten: Abbrechen/Esc beendet den Prozess samt Kindprozessen sofort (destroyForcibly)
        val end = System.currentTimeMillis() + timeoutSec * 1000
        var done = false
        try {
            while (!done && System.currentTimeMillis() < end) { currentCoroutineContext().ensureActive(); done = p.waitFor(20, TimeUnit.MILLISECONDS) }
        } finally { if (!done) killTree(p) }
        reader.join(2000)
        Result(if (done) p.exitValue() else -1, out.toString(), !done)
    }
}

/** Prozess und alle Nachfahren hart beenden (`destroyForcibly`). */
fun killTree(p: Process) {
    runCatching { p.descendants().forEach { it.destroyForcibly() } }
    p.destroyForcibly()
}

class RunShellTool(private val runner: ProcessRunner,
                   /** „Im Nutzerverzeichnis automatisch erlauben“ ([AutoAllow]). */
                   private val autoAllow: () -> Boolean = { false },
                   private val workspace: () -> File = { File(".") },
                   private val home: File = File(System.getProperty("user.home"))) : Tool {
    override val name = "run_shell"
    override val description = "Führt einen Shell-Befehl (bash -c) im Arbeitsordner aus. Lesende Befehle laufen direkt; Bauen, Testen und Arbeiten im Arbeitsordner meist auch " +
        "(je nach Einstellung). sudo/Root, Systempfade, destruktive Befehle (rm -r, dd, mkfs …) und Fernzugriff nur nach Bestätigung des Nutzers. Zeitlimit $TIMEOUT_SEC s (reicht für Gradle-/Firmware-Builds)."
    override val parameters = params("command" to str("Befehl, z. B. „ls -la“ oder „./gradlew test“"), required = listOf("command"))
    override fun confirmation(args: JSONObject): ConfirmRequest? {
        val c = args.getString("command")
        // Schlüssel-/Token-Dateien: immer kritische Rückfrage – auch bei rein lesenden Befehlen wie cat/grep/head
        if (CommandSafety.classify(c) != CommandSafety.Level.FORBIDDEN && AutoAllow.sensitiveReference(c, workspace(), home) != null)
            return ConfirmRequest(name, tr("Befehl ausführen – {0}", tr("Schlüssel-/Token-Datei")), c, critical = true)
        return when (CommandSafety.classify(c)) {
            CommandSafety.Level.READ -> null
            CommandSafety.Level.WRITE -> {
                val reason = if (autoAllow()) AutoAllow.shellReason(c, workspace(), home) ?: return null else null
                when {
                    reason?.critical == true -> ConfirmRequest(name, tr("Befehl ausführen – {0}", tr(reason.text)), c, critical = true)
                    else -> ConfirmRequest(name, reason?.let { tr("Befehl ausführen – {0}", tr(it.text)) } ?: tr("Befehl ausführen"), c,
                        grants = CommandSafety.grantKeys(c)?.map { "run_shell:$it" }?.toSet() ?: emptySet())
                }
            }
            CommandSafety.Level.FORBIDDEN -> throw Forbidden("Gesperrter Befehl (zerstörerisch): $c")
        }
    }

    companion object {
        /** Zeitlimit je `run_shell`-Aufruf: 5 Minuten – lange Gradle-, Firmware- und Test-Läufe brechen nicht mittendrin ab. */
        const val TIMEOUT_SEC = 300L
    }
    override suspend fun run(args: JSONObject): ToolOutput {
        val r = runner.run(listOf("bash", "-c", args.getString("command")), timeoutSec = TIMEOUT_SEC)
        val head = if (r.timedOut) "Abgebrochen nach $TIMEOUT_SEC s" else "Exit-Code ${r.exit}"
        // Keys/Tokens in der Ausgabe (z. B. aus env/printenv) gehen nie im Klartext ans Modell
        return ToolOutput(clip("$head\n${app.claudia.core.Redact.text(r.output)}"), isError = r.exit != 0)
    }
}

/** Lesende git-Werkzeuge (ohne Rückfrage). */
class GitTool(private val runner: ProcessRunner, private val workspace: () -> File, override val name: String, private val sub: List<String>, override val description: String) : Tool {
    override val parameters = params("repo" to str("Repository-Ordner, Standard Arbeitsordner"), "args" to str("Zusätzliche Argumente, z. B. Pfad oder „-n 20“"))
    override fun confirmation(args: JSONObject): ConfirmRequest? {
        val extra = args.optString("args", "")
        if (Regex("""[;&|`$><]""").containsMatchIn(extra)) throw Forbidden("Ungültige Zeichen in args")
        return null
    }
    override suspend fun run(args: JSONObject): ToolOutput {
        val repo = args.optString("repo", "").takeIf { it.isNotBlank() }?.let { File(it).let { f -> if (f.isAbsolute) f else File(workspace(), it) } } ?: workspace()
        val extra = args.optString("args", "").split(Regex("\\s+")).filter { it.isNotEmpty() }
        val r = runner.run(listOf("git", "-C", repo.path) + sub + extra)
        return ToolOutput(clip(r.output.ifBlank { "(keine Ausgabe)" }), isError = r.exit != 0)
    }

    companion object {
        fun all(runner: ProcessRunner, ws: () -> File) = listOf(
            GitTool(runner, ws, "git_status", listOf("status", "--short", "--branch"), "git status (kurz, mit Branch) eines Repositories."),
            GitTool(runner, ws, "git_diff", listOf("diff", "--stat", "-p", "--no-color"), "git diff (nicht committete Änderungen); args z. B. „--cached“ oder Pfad."),
            GitTool(runner, ws, "git_log", listOf("log", "--oneline", "--decorate", "-n", "20"), "Letzte Commits (Standard 20)."),
        )
    }
}
