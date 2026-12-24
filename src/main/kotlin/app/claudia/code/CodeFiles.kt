package app.claudia.code

import app.claudia.tools.Glob
import app.claudia.tools.SearchFilesTool
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Eine sichtbare Zeile des Dateibaums. */
data class CodeNode(val file: File, val depth: Int, val dir: Boolean, val modified: Long, val expanded: Boolean,
                    /** Abweichende Beschriftung: Unterpfad einer Datei, deren Ordner es noch nicht gibt. */ val label: String? = null) {
    val name: String get() = label ?: file.name
}

/** Dateibaum eines Arbeitsordners: gelesen werden nur aufgeklappte Ordner, daher auch in großen Projekten schnell. */
object CodeTree {
    /** Build-, Cache- und Verwaltungsordner: ausgeblendet, bis der Umschalter sie zeigt. */
    val BUILD_DIRS: Set<String> = SearchFilesTool.SKIP + setOf("out", "dist", ".kotlin", ".cache", ".next", ".pytest_cache", ".mypy_cache", ".ruff_cache", ".tox", "venv", ".svn", ".hg")
    /** So viele Zeilen zeigt der Baum höchstens. */
    const val MAX_NODES = 5_000

    fun list(root: File, expanded: Set<String>, showBuild: Boolean = false, limit: Int = MAX_NODES): List<CodeNode> {
        val out = ArrayList<CodeNode>()
        fun walk(dir: File, depth: Int) {
            val children = dir.listFiles().orEmpty().map { it to it.isDirectory }
                .filter { (f, d) -> showBuild || !d || f.name !in BUILD_DIRS }
                .sortedWith(compareBy<Pair<File, Boolean>> { !it.second }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.first.name })
            for ((f, d) in children) {
                if (out.size >= limit) return
                // Verknüpfte Ordner nicht aufklappen: sie führen aus dem Arbeitsordner heraus oder im Kreis
                val open = d && f.path in expanded && !Files.isSymbolicLink(f.toPath())
                out += CodeNode(f, depth, d, f.lastModified(), open)
                if (open) walk(f, depth + 1)
            }
        }
        walk(root, 0)
        return out
    }

    /** Liegt [f] (Verknüpfungen aufgelöst) im Ordner [root]? */
    fun inside(root: File, f: File): Boolean = f.canonicalPath.startsWith(root.canonicalPath.trimEnd(File.separatorChar) + File.separator)

    private val TODAY = DateTimeFormatter.ofPattern("HH:mm")
    private val YEAR = DateTimeFormatter.ofPattern("dd.MM. HH:mm")
    private val OLDER = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    /** Kompakte Änderungszeit: heute `14:05`, dieses Jahr `03.12. 14:05`, sonst `03.12.2024`. */
    fun stamp(ms: Long, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        if (ms <= 0) return ""
        val t = Instant.ofEpochMilli(ms).atZone(zone); val n = Instant.ofEpochMilli(now).atZone(zone)
        return (when { t.toLocalDate() == n.toLocalDate() -> TODAY; t.year == n.year -> YEAR; else -> OLDER }).format(t)
    }
}

/** Inhalt einer Datei für den Editor. */
sealed interface CodeContent {
    /** [text] mit `\n`; [crlf] = die Datei nutzt durchgehend `\r\n` und wird auch so gespeichert. */
    data class Text(val text: String, val crlf: Boolean) : CodeContent
    data object Missing : CodeContent
    /** Binärdatei oder nicht als UTF-8 lesbar – Bearbeiten würde sie beschädigen. */
    data object Binary : CodeContent
    data object TooLarge : CodeContent
    data class Failed(val reason: String) : CodeContent
}

object CodeFiles {
    const val MAX_BYTES = 1_000_000L
    const val MAX_LINES = 10_000

    fun read(f: File): CodeContent = try {
        when {
            !f.isFile -> CodeContent.Missing
            f.length() > MAX_BYTES -> CodeContent.TooLarge
            Glob.binary(f) -> CodeContent.Binary
            else -> {
                val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                val raw = decoder.decode(ByteBuffer.wrap(f.readBytes())).toString()
                val crlf = CRLF in raw && raw.replace(CRLF, "").none { it == '\n' || it == '\r' }
                val text = if (crlf) raw.replace(CRLF, "\n") else raw
                if (text.count { it == '\n' } >= MAX_LINES) CodeContent.TooLarge else CodeContent.Text(text, crlf)
            }
        }
    } catch (e: java.nio.charset.CharacterCodingException) { CodeContent.Binary }
    catch (e: java.io.IOException) { CodeContent.Failed(e.message ?: e.javaClass.simpleName) }

    fun write(f: File, text: String, crlf: Boolean) = f.writeText(if (crlf) text.replace("\n", CRLF) else text)

    private const val CRLF = "\r\n"
}

/**
 * Stand aller Dateien eines Ordners vor und nach einem Shell-Befehl oder CLI-Lauf: nur so ist erkennbar, welche Dateien ein
 * Modell ohne die Datei-Werkzeuge geändert hat. Sehr große Ordner (z. B. das Home) werden nicht erfasst (null).
 */
object FileSnapshot {
    fun take(root: File, maxFiles: Int = 20_000, budgetMs: Long = 400): Map<String, Pair<Long, Long>>? {
        val out = HashMap<String, Pair<Long, Long>>()
        val end = System.nanoTime() + budgetMs * 1_000_000
        var complete = true
        runCatching {
            Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                    if (dir != root.toPath() && dir.fileName.toString() in CodeTree.BUILD_DIRS) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (out.size >= maxFiles || System.nanoTime() > end) { complete = false; return FileVisitResult.TERMINATE }
                    if (attrs.isRegularFile) out[file.toString()] = attrs.lastModifiedTime().toMillis() to attrs.size()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: java.io.IOException) = FileVisitResult.CONTINUE
            })
        }.onFailure { complete = false }
        return if (complete) out else null
    }

    /** Neue und geänderte Dateien. */
    fun changed(before: Map<String, Pair<Long, Long>>, after: Map<String, Pair<Long, Long>>): Set<String> = after.filter { (p, v) -> before[p] != v }.keys
}
