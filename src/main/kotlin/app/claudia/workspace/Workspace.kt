package app.claudia.workspace

import java.io.File
import java.util.concurrent.TimeUnit

/** Git-Stand eines Repositories. */
data class GitInfo(val root: File, val branch: String, val changed: List<String>, val commits: List<String>, val ahead: Int? = null, val behind: Int? = null) {
    val dirty: Boolean get() = changed.isNotEmpty()
}

/**
 * Arbeitsordner und darin liegende Git-Repositories. Gestartet aus dem Menü ist das Startverzeichnis meist `~` –
 * dann wird der zuletzt genutzte Arbeitsordner genommen.
 */
object Workspace {
    fun initial(cwd: File = File(System.getProperty("user.dir")), last: String?, home: File = File(System.getProperty("user.home"))): File {
        val lastDir = last?.let(::File)?.takeIf { it.isDirectory }
        // Aus dem Startmenü gestartet ist das Startverzeichnis „/“ oder ~ – kein sinnvoller Projektordner
        val notAProject = cwd.canonicalPath == "/" || cwd.canonicalPath == home.canonicalPath || !cwd.isDirectory
        return if (notAProject) lastDir ?: home else cwd
    }

    /** Repositories: der Ordner selbst (oder sein Git-Wurzelordner) sowie Unterordner bis Tiefe 2. Höchstens 20. */
    fun findRepos(dir: File, git: (File, List<String>) -> String? = ::gitOut): List<File> {
        val out = LinkedHashSet<File>()
        git(dir, listOf("rev-parse", "--show-toplevel"))?.trim()?.takeIf { it.isNotEmpty() }?.let { out += File(it) }
        dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name }?.forEach { a ->
            if (File(a, ".git").exists()) out += a
            else a.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && File(it, ".git").exists() }?.sortedBy { it.name }?.forEach { out += it }
        }
        return out.take(20).toList()
    }

    fun gitInfo(repo: File, git: (File, List<String>) -> String? = ::gitOut): GitInfo? {
        val branch = git(repo, listOf("rev-parse", "--abbrev-ref", "HEAD"))?.trim() ?: return null
        val status = git(repo, listOf("status", "--porcelain"))?.lines()?.filter { it.isNotBlank() }.orEmpty()
        val commits = git(repo, listOf("log", "--oneline", "-n", "5"))?.lines()?.filter { it.isNotBlank() }.orEmpty()
        val ab = git(repo, listOf("rev-list", "--left-right", "--count", "@{upstream}...HEAD"))?.trim()?.split(Regex("\\s+"))
        return GitInfo(repo, branch, status, commits, ab?.getOrNull(1)?.toIntOrNull(), ab?.getOrNull(0)?.toIntOrNull())
    }

    fun gitOut(dir: File, args: List<String>): String? = runCatching {
        val p = ProcessBuilder(listOf("git", "-C", dir.path) + args).redirectErrorStream(false).start()
        val text = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(5, TimeUnit.SECONDS)) { p.destroyForcibly(); null } else if (p.exitValue() == 0) text else null
    }.getOrNull()
}
