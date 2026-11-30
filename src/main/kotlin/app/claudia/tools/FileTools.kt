package app.claudia.tools

import app.claudia.i18n.tr
import org.json.JSONObject
import java.io.File

/**
 * Datei-Werkzeuge mit Arbeitsordner-Grenze: lesen im Arbeitsordner frei, außerhalb nur nach Bestätigung;
 * sensible Pfade (SSH/GPG-Schlüssel, Keystores, .env, Token-Dateien) immer nur nach Bestätigung; Schreiben immer.
 */
class FileGuard(private val workspace: () -> File, private val home: File = File(System.getProperty("user.home")),
    /** Scratch-Ordner für Hilfsdateien und Zwischenergebnisse: lesen und schreiben ohne Rückfrage. */
    val scratch: File = Scratch.defaultDir(home)) {
    fun resolve(path: String): File {
        val p = path.trim().let { if (it.startsWith("~/")) File(home, it.drop(2)).path else it }
        val f = File(p).let { if (it.isAbsolute) it else File(workspace(), p) }
        return f.canonicalFile
    }
    fun insideWorkspace(f: File): Boolean = f.canonicalPath.let { it == workspace().canonicalPath || it.startsWith(workspace().canonicalPath + File.separator) }
    fun insideScratch(f: File): Boolean = scratch.canonicalPath.let { s -> f.canonicalPath.let { it == s || it.startsWith(s + File.separator) } }

    /** Freigabe für schreibenden Zugriff: Scratch frei, Arbeitsordner mit Rückfrage (für die Aufgabe je Ordner freigebbar), sonst kritisch. */
    fun writeConfirmation(tool: String, f: File, summary: String, detail: String): ConfirmRequest? = when {
        sensitive(f) || (!insideWorkspace(f) && !insideScratch(f)) -> ConfirmRequest(tool, summary, detail, critical = true)
        insideScratch(f) -> null
        else -> ConfirmRequest(tool, summary, detail, grants = setOf("write:" + (f.parentFile?.path ?: workspace().path)))
    }

    fun sensitive(f: File): Boolean {
        val p = f.canonicalPath
        return SENSITIVE.any { it.containsMatchIn(p) }
    }

    /** Freigabe für lesenden Zugriff (null = frei). */
    fun readConfirmation(tool: String, f: File): ConfirmRequest? = when {
        sensitive(f) -> ConfirmRequest(tool, tr("Sensible Datei lesen: {0}", f.path), tr("Der Pfad sieht nach Schlüssel, Token oder Zugangsdaten aus."), critical = true)
        insideScratch(f) -> null
        !insideWorkspace(f) -> ConfirmRequest(tool, tr("Außerhalb des Arbeitsordners lesen: {0}", f.path))
        else -> null
    }

    companion object {
        val SENSITIVE = listOf(Regex("""/\.ssh(/|$)"""), Regex("""/\.gnupg(/|$)"""), Regex("""\.(jks|keystore|p12|pem|key)$"""),
            Regex("""/\.env(\.|$)"""), Regex("""(?i)credentials|secret|token"""), Regex("""/\.config/claudia/config\.properties$"""),
            Regex("""/\.java/\.userPrefs/"""), Regex("""/\.netrc$"""), Regex("""/\.git-credentials$"""), Regex("""/(shadow|gshadow)$"""))
    }
}

class ReadFileTool(private val g: FileGuard) : Tool {
    override val name = "read_file"
    override val description = "Liest eine Textdatei (Pfad relativ zum Arbeitsordner oder absolut). Optional Zeilenbereich."
    override val parameters = params("path" to str("Dateipfad"), "start_line" to int("erste Zeile (1-basiert)"), "end_line" to int("letzte Zeile"), required = listOf("path"))
    override fun confirmation(args: JSONObject) = g.readConfirmation(name, g.resolve(args.getString("path")))
    override suspend fun run(args: JSONObject): ToolOutput {
        val f = g.resolve(args.getString("path"))
        if (!f.isFile) return ToolOutput("Datei nicht gefunden: ${f.path}", isError = true)
        if (f.length() > 2_000_000) return ToolOutput("Datei zu groß (${f.length()} B) – Zeilenbereich angeben oder search_files nutzen", isError = true)
        val lines = f.readLines()
        val a = args.optInt("start_line", 1).coerceAtLeast(1); val b = args.optInt("end_line", lines.size).coerceAtMost(lines.size)
        return ToolOutput(clip((a..b).joinToString("\n") { "$it\t${lines.getOrElse(it - 1) { "" }}" }))
    }
}

class ListDirTool(private val g: FileGuard) : Tool {
    override val name = "list_dir"
    override val description = "Listet einen Ordner (Standard: Arbeitsordner). Unterordner mit „/“ am Ende."
    override val parameters = params("path" to str("Ordner, Standard „.“"))
    override fun confirmation(args: JSONObject) = g.readConfirmation(name, g.resolve(args.optString("path", ".")))
    override suspend fun run(args: JSONObject): ToolOutput {
        val d = g.resolve(args.optString("path", "."))
        val list = d.listFiles() ?: return ToolOutput("Kein Ordner: ${d.path}", isError = true)
        return ToolOutput(list.sortedWith(compareBy({ !it.isDirectory }, { it.name })).take(500)
            .joinToString("\n") { if (it.isDirectory) it.name + "/" else "${it.name}  (${it.length()} B)" })
    }
}

class SearchFilesTool(private val g: FileGuard) : Tool {
    override val name = "search_files"
    override val description = "Sucht einen Text (Regex) in Dateien unterhalb eines Ordners. Ignoriert .git, build, node_modules."
    override val parameters = params("pattern" to str("Regulärer Ausdruck"), "path" to str("Ordner, Standard Arbeitsordner"),
        "glob" to str("Dateinamensfilter, z. B. *.kt"), required = listOf("pattern"))
    override fun confirmation(args: JSONObject) = g.readConfirmation(name, g.resolve(args.optString("path", ".")))
    override suspend fun run(args: JSONObject): ToolOutput {
        val root = g.resolve(args.optString("path", "."))
        val re = runCatching { Regex(args.getString("pattern")) }.getOrElse { return ToolOutput("Ungültiger Ausdruck: ${it.message}", isError = true) }
        val glob = args.optString("glob", "").takeIf { it.isNotBlank() }?.let { Regex("^" + Regex.escape(it).replace("\\*", "\\E.*\\Q") + "$") }
        val hits = mutableListOf<String>()
        root.walkTopDown().onEnter { it.name !in SKIP }.filter { it.isFile && it.length() < 1_000_000 && (glob == null || glob.matches(it.name)) && !g.sensitive(it) }
            .forEach { f ->
                if (hits.size >= 200) return@forEach
                runCatching { f.useLines { ls -> ls.forEachIndexed { i, l -> if (hits.size < 200 && re.containsMatchIn(l)) hits += "${f.relativeTo(root).path}:${i + 1}: ${l.trim().take(200)}" } } }
            }
        return ToolOutput(if (hits.isEmpty()) "Keine Treffer." else hits.joinToString("\n") + if (hits.size >= 200) "\n… (auf 200 Treffer begrenzt)" else "")
    }
    companion object { val SKIP = setOf(".git", "build", "node_modules", ".gradle", ".idea", "target", "__pycache__", ".venv") }
}

class WriteFileTool(private val g: FileGuard) : Tool {
    override val name = "write_file"
    override val description = "Schreibt eine Datei vollständig neu (legt sie bei Bedarf an). Im Arbeitsordner mit Bestätigung des Nutzers; im Scratch-Ordner (~/.cache/claudia/scratch) ohne Rückfrage."
    override val parameters = params("path" to str("Dateipfad"), "content" to str("Neuer vollständiger Inhalt"), required = listOf("path", "content"))
    override fun confirmation(args: JSONObject): ConfirmRequest? {
        val f = g.resolve(args.getString("path")); val content = args.getString("content")
        val old = if (f.isFile) runCatching { f.readText() }.getOrDefault("") else null
        return g.writeConfirmation(name, f, if (old == null) tr("Neue Datei anlegen: {0}", f.path) else tr("Datei überschreiben: {0}", f.path), Diffs.summary(old ?: "", content))
    }
    override suspend fun run(args: JSONObject): ToolOutput {
        val f = g.resolve(args.getString("path"))
        f.parentFile?.mkdirs(); f.writeText(args.getString("content"))
        return ToolOutput("Geschrieben: ${f.path} (${f.length()} B)", changedFile = f.path)
    }
}

class EditFileTool(private val g: FileGuard) : Tool {
    override val name = "edit_file"
    override val description = "Ersetzt in einer Datei genau eine Fundstelle von old_text durch new_text. Im Arbeitsordner mit Bestätigung, im Scratch-Ordner ohne."
    override val parameters = params("path" to str("Dateipfad"), "old_text" to str("Exakt zu ersetzender Text (muss genau einmal vorkommen)"),
        "new_text" to str("Neuer Text"), required = listOf("path", "old_text", "new_text"))
    override fun confirmation(args: JSONObject): ConfirmRequest? {
        val f = g.resolve(args.getString("path"))
        return g.writeConfirmation(name, f, tr("Datei ändern: {0}", f.path), Diffs.summary(args.getString("old_text"), args.getString("new_text")))
    }
    override suspend fun run(args: JSONObject): ToolOutput {
        val f = g.resolve(args.getString("path"))
        if (!f.isFile) return ToolOutput("Datei nicht gefunden: ${f.path}", isError = true)
        val text = f.readText(); val old = args.getString("old_text")
        val n = if (old.isEmpty()) 0 else text.windowed(old.length, 1).count { it == old }
        if (n != 1) return ToolOutput("old_text kommt ${n}× vor – muss genau einmal vorkommen (mehr Kontext angeben).", isError = true)
        f.writeText(text.replaceFirst(old, args.getString("new_text")))
        return ToolOutput("Geändert: ${f.path}", changedFile = f.path)
    }
}

/** Mini-Diff für Bestätigungsdialoge: −/+ Zeilen (gekürzt). */
object Diffs {
    fun summary(old: String, new: String, maxLines: Int = 40): String {
        val a = old.lines(); val b = new.lines()
        val removed = a.filter { it !in b }; val added = b.filter { it !in a }
        val out = removed.take(maxLines / 2).map { "− $it" } + added.take(maxLines / 2).map { "+ $it" }
        return "−${removed.size} / +${added.size} Zeilen\n" + out.joinToString("\n") + if (removed.size + added.size > out.size) "\n…" else ""
    }
}
