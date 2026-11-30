package app.claudia.tools

import app.claudia.i18n.tr
import org.json.JSONObject
import java.io.File

/**
 * `analyze`: führt ein Python-Snippet zur Auswertung aus – statt Skripte in den Arbeitsordner zu schreiben und einzeln
 * freigeben zu lassen. Mit bubblewrap (`bwrap`) läuft es abgeschottet und ohne Rückfrage:
 *  - kein Netz, eigene Prozess-/IPC-Namensräume, endet mit CLAUDiA
 *  - System nur lesend; Home, `/run` (Sitzungs-Sockets) und `/tmp` ausgeblendet
 *  - beschreibbar nur der Scratch-Ordner (Arbeitsverzeichnis), der Arbeitsordner nur lesend
 *    (nicht, wenn er das Home selbst oder ein Elternordner davon ist – dann wäre alles sichtbar)
 * Ohne bwrap: gleiche Ausführung ohne Abschottung, aber nur nach Bestätigung (für die Aufgabe freigebbar).
 */
class AnalyzeTool(
    private val runner: ProcessRunner,
    private val scratch: () -> File,
    private val workspace: () -> File,
    private val home: File = File(System.getProperty("user.home")),
    private val bwrap: String? = findBwrap(),
) : Tool {
    override val name = "analyze"
    override val description = "Wertet Daten mit einem Python-3-Snippet aus (json, re, statistics, collections … stehen bereit) und liefert die Ausgabe (print). " +
        "Läuft abgeschottet ohne Netz und ohne Rückfrage im Scratch-Ordner; der Arbeitsordner ist lesbar. Ergebnisdateien von mcp_watch per " +
        "Pfad öffnen oder als input angeben (dann in der Variablen INPUT als Pfad). Für Auswertungen statt eigener Skripte verwenden."
    override val parameters = params("code" to str("Python-3-Code; Ergebnis mit print ausgeben"), "input" to str("Optional: Datei mit Eingabedaten (z. B. Ergebnis von mcp_watch)"),
        "timeout_sec" to int("Zeitlimit (5–300, Standard 60)"), required = listOf("code"))

    val sandboxed: Boolean get() = bwrap != null

    override fun confirmation(args: JSONObject): ConfirmRequest? =
        if (sandboxed) null
        else ConfirmRequest(name, tr("Python-Auswertung ohne Sandbox ausführen (bubblewrap fehlt – „sudo apt install bubblewrap“)"), args.getString("code"), grants = setOf("analyze:ohne Sandbox"))

    override suspend fun run(args: JSONObject): ToolOutput {
        val dir = Scratch.ensure(scratch()).canonicalFile
        val input = args.optString("input", "").trim().takeIf { it.isNotEmpty() }?.let { p ->
            val f = File(if (p.startsWith("~/")) File(home, p.drop(2)).path else p).let { if (it.isAbsolute) it else File(dir, p) }.canonicalFile
            if (!f.isFile) return ToolOutput("input nicht gefunden: ${f.path}", isError = true)
            if (sandboxed && !visible(f, dir)) return ToolOutput("input muss im Scratch- oder Arbeitsordner liegen: ${f.path}", isError = true)
            f
        }
        val script = File(dir, "analyze-${System.currentTimeMillis()}.py")
        script.writeText((input?.let { "INPUT = ${pyString(it.path)}\n" } ?: "INPUT = None\n") + args.getString("code"))
        val timeout = args.optInt("timeout_sec", 60).coerceIn(5, 300).toLong()
        val cmd = command(dir, script)
        val r = try { runner.run(cmd, dir, timeout) } finally { script.delete() }
        val head = when { r.timedOut -> "Abgebrochen nach $timeout s"; r.exit != 0 -> "Exit-Code ${r.exit}"; else -> "" }
        return ToolOutput(clip(listOf(head, r.output.ifBlank { "(keine Ausgabe – Ergebnis mit print ausgeben)" }).filter { it.isNotEmpty() }.joinToString("\n")), isError = r.exit != 0)
    }

    /** Arbeitsordner einbinden? Nicht, wenn er das Home oder ein Elternordner davon ist. */
    private fun workspaceBindable(): File? = workspace().canonicalFile.takeIf { w ->
        val h = home.canonicalPath
        w.isDirectory && w.path != "/" && !(h == w.path || h.startsWith(w.path + File.separator))
    }

    private fun visible(f: File, dir: File): Boolean {
        fun inside(root: File) = f.path == root.path || f.path.startsWith(root.path + File.separator)
        return inside(dir) || workspaceBindable()?.let(::inside) == true
    }

    fun command(dir: File, script: File): List<String> {
        val py = listOf("python3", "-I", script.path)
        val b = bwrap ?: return py
        val ws = workspaceBindable()
        return listOf(b, "--ro-bind", "/", "/", "--dev", "/dev", "--proc", "/proc", "--tmpfs", "/tmp", "--tmpfs", "/run", "--tmpfs", home.canonicalPath) +
            (ws?.let { listOf("--ro-bind", it.path, it.path) } ?: emptyList()) +
            listOf("--bind", dir.path, dir.path, "--unshare-all", "--die-with-parent", "--new-session", "--chdir", dir.path,
                "--setenv", "HOME", dir.path, "--setenv", "MPLCONFIGDIR", dir.path) + py
    }

    companion object {
        fun findBwrap(): String? = listOf("/usr/bin/bwrap", "/bin/bwrap", "/usr/local/bin/bwrap").firstOrNull { File(it).canExecute() }
        private fun pyString(s: String) = "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"
    }
}
