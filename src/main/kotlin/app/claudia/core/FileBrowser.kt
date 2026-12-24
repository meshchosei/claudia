package app.claudia.core

import app.claudia.i18n.tr
import java.io.File
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files

/** Eintrag im Datei- und Ordner-Auswahldialog. */
data class FileEntry(val file: File, val dir: Boolean, val size: Long, val modified: Long)

/** Schnellzugriff im Auswahldialog; [exists] false = auf diesem Rechner nicht vorhanden. */
data class FilePlace(val label: String, val dir: File, val exists: Boolean)

/** Dateisystem-Teil des Auswahldialogs (ohne Oberfläche). */
object FileBrowser {
    /** Ordner zuerst, dann Dateien, jeweils A–Z; null = nicht lesbar. [types] = Endungen in Kleinbuchstaben ohne Punkt (null = alle). */
    fun list(dir: File, files: Boolean, types: List<String>? = null, hidden: Boolean = false): List<FileEntry>? =
        dir.listFiles()?.asSequence()
            ?.filter { hidden || !it.name.startsWith(".") }
            ?.map { f -> f.isDirectory.let { d -> FileEntry(f, d, if (d) 0 else f.length(), f.lastModified()) } }
            ?.filter { it.dir || (files && matches(it.file, types)) }
            ?.sortedWith(compareBy({ !it.dir }, { it.file.name.lowercase() }, { it.file.name }))?.toList()

    fun matches(f: File, types: List<String>?): Boolean = types == null || f.extension.lowercase() in types

    /** Erster vorhandener Ordner von [wanted] aufwärts, sonst [home]. */
    fun startDir(wanted: File?, home: File): File =
        generateSequence(wanted?.absoluteFile?.normalize()) { it.parentFile }.firstOrNull { it.isDirectory && it.canRead() } ?: home

    /** Eingetippter Pfad: `~`, absolut oder relativ zu [current]; null = unbrauchbar. */
    fun resolve(text: String, current: File, home: File): File? {
        val t = text.trim()
        if (t.isEmpty() || '\u0000' in t) return null
        val f = when { t == "~" -> home; t.startsWith("~/") -> File(home, t.drop(2)); else -> File(t) }
        return (if (f.isAbsolute) f else File(current, t)).normalize()
    }

    /** Taugt [name] als Name einer Datei oder eines Ordners? */
    fun validName(name: String): Boolean = name.isNotBlank() && name != "." && name != ".." && '/' !in name && '\u0000' !in name

    /** Neuen Unterordner anlegen; der Fehlertext nennt Ursache und nächsten Schritt. */
    fun createFolder(parent: File, name: String): Result<File> {
        val n = name.trim()
        if (!validName(n)) return Result.failure(IllegalArgumentException(tr("Bitte einen Namen ohne „/“ eingeben.")))
        val f = File(parent, n)
        return runCatching { Files.createDirectory(f.toPath()); f }.recoverCatching { e ->
            throw IllegalStateException(when (e) {
                is FileAlreadyExistsException -> tr("„{0}“ gibt es hier schon. Bitte einen anderen Namen wählen.", n)
                is AccessDeniedException -> tr("Keine Schreibrechte in diesem Ordner. Bitte einen anderen Ort wählen.")
                else -> tr("Der Ordner lässt sich nicht anlegen: {0}", e.message ?: e.javaClass.simpleName)
            })
        }
    }

    /** Schnellzugriff: Home, `gitprojekte` (nur falls vorhanden), Schreibtisch, Dokumente, Downloads. */
    fun places(home: File): List<FilePlace> {
        val xdg = userDirs(home)
        fun place(label: String, key: String, vararg names: String): FilePlace {
            val dir = xdg[key]?.takeIf { it != home } ?: names.map { File(home, it) }.let { all -> all.firstOrNull { it.isDirectory } ?: all.first() }
            return FilePlace(label, dir, dir.isDirectory)
        }
        return listOfNotNull(FilePlace("Home", home, home.isDirectory),
            File(home, "gitprojekte").takeIf { it.isDirectory }?.let { FilePlace("gitprojekte", it, true) },
            place("Schreibtisch", "XDG_DESKTOP_DIR", "Schreibtisch", "Desktop"),
            place("Dokumente", "XDG_DOCUMENTS_DIR", "Dokumente", "Documents"),
            place("Downloads", "XDG_DOWNLOAD_DIR", "Downloads"))
    }

    /** Vom Desktop festgelegte Ordner aus `~/.config/user-dirs.dirs` (die Namen hängen von der Systemsprache ab). */
    private fun userDirs(home: File): Map<String, File> = runCatching {
        File(home, ".config/user-dirs.dirs").readLines().mapNotNull { line ->
            Regex("""^\s*(XDG_\w+_DIR)="(.+)"\s*$""").find(line)?.destructured?.let { (key, path) ->
                key to File(if (path.startsWith("\$HOME")) home.path + path.removePrefix("\$HOME") else path).normalize()
            }
        }.toMap()
    }.getOrDefault(emptyMap())
}
