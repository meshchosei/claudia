package app.claudia.channel

import app.claudia.core.Config
import app.claudia.i18n.tr
import java.net.URI

/** Schnittstellen, die der Git-Monitor spricht. [label] ist ein Eigenname und wird nicht übersetzt. */
enum class GitPlatform(val label: String) { GITHUB("GitHub"), GITEA("Gitea/Forgejo"), GITLAB("GitLab") }

/**
 * Ein überwachtes Repository. [base] = Server samt etwaigem Unterordner ohne Schrägstrich am Ende, [path] = `owner/repo`
 * (GitLab auch mit Untergruppen). [platform] null = erst am Server zu erkennen.
 */
data class GitRepo(val platform: GitPlatform?, val base: String, val path: String) {
    /** Rechnername mit Port; danach richtet sich, welcher Token mitgeht. */
    val authority: String get() = base.substringAfter("://").substringBefore('/')
    val name: String get() = base.substringAfter("://") + "/" + path
    val key: String get() = "$base/$path".lowercase()

    /** Auf [p] festlegen. Nur GitLab kennt Untergruppen; sonst gehören überzählige Teile zum Unterordner des Servers. */
    fun on(p: GitPlatform): GitRepo {
        val parts = path.split('/')
        if (p == GitPlatform.GITLAB || parts.size <= 2) return copy(platform = p)
        return GitRepo(p, base + "/" + parts.dropLast(2).joinToString("/"), parts.takeLast(2).joinToString("/"))
    }
}

/** Liest die Repository-Liste: Kurzformen (`github:owner/repo`) und Adressen, getrennt durch Zeilen, Kommas oder Leerzeichen. */
object GitRepos {
    class Parsed(val repos: List<GitRepo>, /** Nicht verstandene Einträge, ohne Zugangsdaten. */ val invalid: List<String>)

    private class Prefix(val platform: GitPlatform, val base: String?)
    private val PREFIXES = mapOf(
        "github" to Prefix(GitPlatform.GITHUB, "https://github.com"),
        "codeberg" to Prefix(GitPlatform.GITEA, "https://codeberg.org"),
        "gitlab" to Prefix(GitPlatform.GITLAB, "https://gitlab.com"),
        "gitea" to Prefix(GitPlatform.GITEA, null),
        "forgejo" to Prefix(GitPlatform.GITEA, null),
    )
    private val HOSTS = mapOf("github.com" to GitPlatform.GITHUB, "codeberg.org" to GitPlatform.GITEA, "gitlab.com" to GitPlatform.GITLAB)
    private val SHORT = Regex("""^([A-Za-z]+):(?!//)(.+)$""")
    private val SEGMENT = Regex("""^[A-Za-z0-9_.~+-]+$""")
    /** Unterseiten eines Repositorys in eingefügten Browser-Adressen. */
    private val PAGES = setOf("issues", "pulls", "pull", "merge_requests", "src", "tree", "blob", "commits", "commit", "releases", "wiki", "actions", "projects")
    internal val SEPARATOR = Regex("""[\s,;]+""")

    fun parse(text: String): Parsed {
        val repos = linkedMapOf<String, GitRepo>()
        val invalid = mutableListOf<String>()
        text.split(SEPARATOR).filter { it.isNotEmpty() }.forEach { raw ->
            val r = entry(raw)
            if (r == null) invalid += raw.replace(Regex("""//[^/@]*@"""), "//•••@").take(80) else repos.putIfAbsent(r.key, r)
        }
        return Parsed(repos.values.toList(), invalid)
    }

    private fun entry(raw: String): GitRepo? {
        val short = SHORT.find(raw)
        val prefix = short?.let { PREFIXES[it.groupValues[1].lowercase()] ?: return null }
        val rest = short?.groupValues?.get(2) ?: raw
        val url = when {
            rest.startsWith("https://", true) || rest.startsWith("http://", true) -> rest
            prefix?.base != null -> prefix.base + "/" + rest.trimStart('/')
            '.' in rest.substringBefore('/') || rest.startsWith("localhost") -> "https://$rest"    // Rechnername ohne https://
            else -> return null
        }
        if (Config.checkServerUrl(url) != null) return null                                        // auch: Zugangsdaten in der Adresse
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        val authority = u.rawAuthority.lowercase().removePrefix("www.")
        val platform = prefix?.platform ?: HOSTS[authority]
        var parts = u.path.orEmpty().split('/').filter { it.isNotEmpty() }.takeWhile { it != "-" }
        parts = if (authority == "github.com" || authority == "codeberg.org") parts.take(2)
            else parts.withIndex().takeWhile { (i, s) -> i < 2 || s !in PAGES }.map { it.value }
        if (parts.size < 2) return null
        parts = parts.dropLast(1) + parts.last().removeSuffix(".git")
        if (parts.any { !SEGMENT.matches(it) || it == "." || it == ".." }) return null
        val repo = GitRepo(platform, u.scheme.lowercase() + "://" + authority, parts.joinToString("/"))
        return platform?.let(repo::on) ?: repo
    }

    /** Kurzname oder Adresse eines Servers → Rechnername, wie ihn [GitRepo.authority] liefert; null = kein Server. */
    internal fun authority(text: String): String? {
        val t = text.trim().lowercase()
        PREFIXES[t]?.let { return it.base?.substringAfter("://") }
        val host = t.substringAfter("://").substringBefore('/').removePrefix("www.")
        return host.takeIf { '.' in it || ':' in it || it == "localhost" }
    }
}

/**
 * API-Tokens: ein einzelner Token oder je Server `rechnername=token`. Ein Token ohne Servernamen gilt nur, solange alle
 * übrigen Repositories auf **einem** Server liegen – sonst bekäme ein fremder Server den Zugang eines anderen zu sehen.
 */
class GitTokens private constructor(private val byHost: Map<String, String>, private val plain: List<String>) {
    fun problem(repos: List<GitRepo>): String? = when {
        (byHost.values + plain).any { t -> t.any { it.code !in 33..126 } } -> tr("Access Token enthält ungültige Zeichen")
        plain.size > 1 || (plain.isNotEmpty() && repos.map { it.authority }.filter { it !in byHost }.distinct().size > 1) ->
            tr("Mehrere Server: Token bitte je Server angeben, z. B. github.com=…, codeberg.org=…")
        else -> null
    }

    fun of(repo: GitRepo): String? = byHost[repo.authority] ?: plain.singleOrNull()

    companion object {
        fun parse(text: String): GitTokens {
            val hosts = mutableMapOf<String, String>()
            val plain = mutableListOf<String>()
            text.split(GitRepos.SEPARATOR).filter { it.isNotEmpty() }.forEach { t ->
                val host = if ('=' in t) GitRepos.authority(t.substringBefore('=')) else null
                if (host != null) t.substringAfter('=').takeIf { it.isNotEmpty() }?.let { hosts[host] = it } else plain += t
            }
            return GitTokens(hosts, plain)
        }
    }
}
