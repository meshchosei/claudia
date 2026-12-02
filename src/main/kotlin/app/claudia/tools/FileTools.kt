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
    val scratch: File = Scratch.defaultDir(home),
    /** „Im Nutzerverzeichnis automatisch erlauben“ ([AutoAllow]); aus = jede Schreibaktion mit Dialog. */
    private val autoAllow: () -> Boolean = { false }) {
    fun resolve(path: String): File {
        val p = path.trim().let { if (it.startsWith("~/")) File(home, it.drop(2)).path else it }
        val f = File(p).let { if (it.isAbsolute) it else File(workspace(), p) }
        return f.canonicalFile
    }
    fun insideWorkspace(f: File): Boolean = f.canonicalPath.let { it == workspace().canonicalPath || it.startsWith(workspace().canonicalPath + File.separator) }
    fun insideScratch(f: File): Boolean = scratch.canonicalPath.let { s -> f.canonicalPath.let { it == s || it.startsWith(s + File.separator) } }

    /** Im Nutzerbereich (Arbeitsordner oder `~`), aber nie in Systemordnern. */
    fun userArea(f: File): Boolean = !AutoAllow.systemPath(f.canonicalPath, workspace()) && (insideWorkspace(f) || AutoAllow.under(f, home))

    /**
     * Freigabe für schreibenden Zugriff: Scratch frei; mit Automatik ([autoAllow]) auch Arbeitsordner und `~` (außer Schlüssel-/
     * Token-Dateien und Login-Startdateien); sonst Arbeitsordner mit Rückfrage (für die Aufgabe je Ordner freigebbar), alles
     * außerhalb kritisch.
     */
    fun writeConfirmation(tool: String, f: File, summary: String, detail: String): ConfirmRequest? = when {
        sensitive(f) -> ConfirmRequest(tool, summary, detail, critical = true)
        insideScratch(f) -> null
        autoAllow() && userArea(f) && AutoAllow.startupFile(f, home) ->
            ConfirmRequest(tool, summary, tr("Login-/Autostart-Datei – Befehle darin laufen bei jeder Anmeldung.") + "\n" + detail)
        autoAllow() && userArea(f) -> null
        !insideWorkspace(f) -> ConfirmRequest(tool, summary, detail, critical = true)
        else -> ConfirmRequest(tool, summary, detail, grants = setOf("write:" + (f.parentFile?.path ?: workspace().path)))
    }

    fun sensitive(f: File): Boolean = isSensitive(f.path)

    /** Freigabe für lesenden Zugriff (null = frei). */
    fun readConfirmation(tool: String, f: File): ConfirmRequest? = when {
        sensitive(f) -> ConfirmRequest(tool, tr("Sensible Datei lesen: {0}", f.path), tr("Der Pfad sieht nach Schlüssel, Token oder Zugangsdaten aus."), critical = true)
        insideScratch(f) -> null
        autoAllow() && userArea(f) -> null
        !insideWorkspace(f) -> ConfirmRequest(tool, tr("Außerhalb des Arbeitsordners lesen: {0}", f.path))
        else -> null
    }

    companion object {
        /** Schlüssel-, Token- oder Zugangsdatei? (kanonischer Pfad – Symlinks aufgelöst) */
        fun isSensitive(path: String): Boolean = File(path).canonicalPath.let { p -> SENSITIVE.any { it.containsMatchIn(p) } }
        val SENSITIVE = listOf(Regex("""/\.ssh(/|$)"""), Regex("""/\.gnupg(/|$)"""), Regex("""\.(jks|keystore|p12|pem|key)$"""),
            Regex("""/\.env(\.|$)"""), Regex("""(?i)credentials|secret|token"""), Regex("""/\.config/claudia/(config\.properties|remotes\.json|secure_clones\.json)$"""),
            Regex("""/\.java/\.userPrefs/"""), Regex("""/\.netrc$"""), Regex("""/\.git-credentials$"""), Regex("""/(shadow|gshadow)$"""),
            Regex("""(?i)(^|/)(keys?|api[_-]?keys?)\.json$"""), Regex("""/\.(npmrc|pypirc)$"""), Regex("""/\.docker/config\.json$"""),
            Regex("""/\.kube/config$"""), Regex("""/\.aws/(credentials|config)$"""), Regex("""(?i)/id_(rsa|dsa|ecdsa|ed25519)(\.pub)?$"""))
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
    override val description = "Sucht einen Text (Regex) rekursiv in allen Dateien unterhalb eines Ordners. Ignoriert .git, build, node_modules und Binärdateien."
    override val parameters = params("pattern" to str("Regulärer Ausdruck"), "path" to str("Ordner, Standard Arbeitsordner"),
        "glob" to str("Dateinamensfilter, z. B. *.kt, *.{kt,java,sh}, test_?.py oder src/**/*.kt"), required = listOf("pattern"))
    override fun confirmation(args: JSONObject) = g.readConfirmation(name, g.resolve(args.optString("path", ".")))
    override suspend fun run(args: JSONObject): ToolOutput {
        val root = g.resolve(args.optString("path", "."))
        val re = runCatching { Regex(args.getString("pattern")) }.getOrElse { return ToolOutput("Ungültiger Ausdruck: ${it.message}", isError = true) }
        val globText = args.optString("glob", "").trim().takeIf { it.isNotBlank() }
        val glob = globText?.let { runCatching { Glob.toRegex(it) }.getOrElse { e -> return ToolOutput("Ungültiger Glob: ${e.message}", isError = true) } }
        // ohne „/“ gilt der Glob für den Dateinamen in allen Unterordnern, mit „/“ für den Pfad relativ zum Suchordner
        fun globMatches(f: File) = glob == null || glob.matches(if ('/' in globText!!) f.relativeTo(root).invariantSeparatorsPath else f.name)
        val hits = mutableListOf<String>()
        root.walkTopDown().onEnter { it == root || it.name !in SKIP }
            .filter { it.isFile && it.length() < 1_000_000 && globMatches(it) && !g.sensitive(it) && !Glob.binary(it) }
            .forEach { f ->
                if (hits.size >= 200) return@forEach
                runCatching { f.useLines { ls -> ls.forEachIndexed { i, l -> if (hits.size < 200 && re.containsMatchIn(l)) hits += "${f.relativeTo(root).path}:${i + 1}: ${l.trim().take(200)}" } } }
            }
        return ToolOutput(if (hits.isEmpty()) "Keine Treffer." else hits.joinToString("\n") + if (hits.size >= 200) "\n… (auf 200 Treffer begrenzt)" else "")
    }
    companion object { val SKIP = setOf(".git", "build", "node_modules", ".gradle", ".idea", "target", "__pycache__", ".venv") }
}

/** Datei-Globs für search_files: `*`, `?`, `[abc]`, `{kt,java,sh}` (auch verschachtelt) und `**` über Ordnergrenzen. */
object Glob {
    fun toRegex(glob: String): Regex {
        val sb = StringBuilder("^"); var depth = 0; var i = 0
        while (i < glob.length) {
            val c = glob[i]
            when {
                c == '*' && glob.startsWith("**/", i) -> { sb.append("(?:.*/)?"); i += 2 }     // **/ = beliebig viele Ordner (auch keiner)
                c == '*' && glob.startsWith("**", i) -> { sb.append(".*"); i++ }
                c == '*' -> sb.append("[^/]*")
                c == '?' -> sb.append("[^/]")
                c == '[' -> { val end = glob.indexOf(']', i + 1); require(end > i) { "„[“ ohne „]“" }
                    sb.append('[').append(glob.substring(i + 1, end).replace("\\", "\\\\").let { if (it.startsWith("!")) "^" + it.drop(1) else it }).append(']'); i = end }
                c == '{' -> { depth++; sb.append("(?:") }
                c == '}' && depth > 0 -> { depth--; sb.append(')') }
                c == ',' && depth > 0 -> sb.append('|')
                else -> sb.append(Regex.escape(c.toString()))
            }
            i++
        }
        require(depth == 0) { "„{“ ohne „}“" }
        return Regex(sb.append('$').toString())
    }

    /** Binärdatei? (NUL-Byte in den ersten 8 KB – Bilder, Archive, Klassen, PDFs …) */
    fun binary(f: File): Boolean = runCatching { f.inputStream().use { s -> val b = ByteArray(8192); val n = s.read(b); (0 until maxOf(n, 0)).any { b[it] == 0.toByte() } } }.getOrDefault(true)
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
        if (old.isEmpty()) return ToolOutput("old_text ist leer – für neue Dateien write_file nutzen.", isError = true)
        val n = EditHints.occurrences(text, old)
        if (n != 1) return ToolOutput(EditHints.explain(text, old, n, f.path), isError = true)
        f.writeText(text.replaceFirst(old, args.getString("new_text")))
        return ToolOutput("Geändert: ${f.path}", changedFile = f.path)
    }
}

/**
 * Verständliche Fehlermeldungen für edit_file, damit das Modell sofort nachbessern kann: Fundstellen mit Zeilennummern,
 * abweichende Einrückung (Text passt nur ohne führende Leerzeichen/Tabs) samt tatsächlichem Dateiinhalt.
 */
object EditHints {
    fun occurrences(text: String, old: String): Int {
        if (old.isEmpty()) return 0
        var n = 0; var i = text.indexOf(old)
        while (i >= 0) { n++; i = text.indexOf(old, i + 1) }
        return n
    }

    /** 1-basierte Startzeilen aller exakten Fundstellen. */
    fun lineNumbers(text: String, old: String): List<Int> {
        val out = mutableListOf<Int>(); var i = text.indexOf(old)
        while (i >= 0) { out += text.substring(0, i).count { it == '\n' } + 1; i = text.indexOf(old, i + 1) }
        return out
    }

    /** Zeilenbereiche (1-basiert), deren Inhalt ohne Einrückung/Zeilenend-Leerraum mit [old] übereinstimmt. */
    fun indentationMatches(text: String, old: String): List<IntRange> {
        val want = old.trim('\n', '\r').lines().map { it.trim() }
        if (want.all { it.isEmpty() }) return emptyList()
        val lines = text.lines().map { it.trim() }
        return (0..lines.size - want.size).filter { s -> want.indices.all { lines[s + it] == want[it] } }.map { (it + 1)..(it + want.size) }
    }

    fun explain(text: String, old: String, n: Int, path: String): String {
        val lines = text.lines()
        fun show(r: IntRange) = r.joinToString("\n") { "%5d│%s".format(it, lines[it - 1].replace("\t", "→")) }
        if (n > 1) {
            val at = lineNumbers(text, old)
            return "edit_file fehlgeschlagen: old_text kommt ${n}× in $path vor (Zeilen ${at.joinToString()}) – muss genau einmal " +
                "vorkommen. Mehr umgebenden Kontext in old_text aufnehmen."
        }
        val ind = indentationMatches(text, old)
        if (ind.isNotEmpty()) {
            val r = ind.first()
            return "edit_file fehlgeschlagen: old_text nicht exakt gefunden – abweichende Einrückung bzw. Leerraum. " +
                "Ohne Einrückung passt der Text in $path ${if (ind.size == 1) "in Zeile" else "u. a. in Zeile"} ${r.first}–${r.last}" +
                (if (ind.size > 1) " (insgesamt ${ind.size} Stellen: ${ind.joinToString { "${it.first}–${it.last}" }})" else "") +
                ". Tatsächlicher Inhalt dort (Zeilennummer│Text, → = Tab):\n${show(r)}\n" +
                "old_text mit genau dieser Einrückung erneut senden (ohne die Zeilennummern)."
        }
        // Hinweis: Zeilen, die die erste nicht-leere Zeile von old_text enthalten
        val first = old.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val near = if (first.isEmpty()) emptyList() else lines.indices.filter { lines[it].contains(first) }.map { it + 1 }.take(5)
        return "edit_file fehlgeschlagen: old_text kommt in $path nicht vor." +
            (if (near.isNotEmpty()) " Die erste Zeile von old_text steht in Zeile ${near.joinToString()}; die Folgezeilen weichen ab:\n" +
                show(near.first()..minOf(lines.size, near.first() + old.lines().size - 1 + 2)) else " Datei mit read_file neu lesen.") +
            "\nold_text exakt aus der aktuellen Datei übernehmen."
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
