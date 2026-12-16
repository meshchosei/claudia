package app.claudia

import com.sun.net.httpserver.HttpExchange
import app.claudia.channel.GitPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Git-Server mit den Leseschnittstellen von GitHub (v3), Gitea/Forgejo (v1) oder GitLab (v4), ein Repository `team/projekt`.
 * Sortierung, Seiten, `since` und ETag wie beim Original; jede schreibende Anfrage wird mit 500 beantwortet.
 */
class MockGit(val platform: GitPlatform) : MockHttpServer() {
    class Entry(val number: Long, val author: String, val title: String, val pull: Boolean, val created: Instant) { @Volatile var updated = created }
    class Note(val id: Long, val on: Entry, val author: String, val text: String, val created: Instant)

    val entries = CopyOnWriteArrayList<Entry>()
    val notes = CopyOnWriteArrayList<Note>()
    /** Verlangter Token; null = öffentlich. */
    @Volatile var token: String? = null
    @Volatile var notesNeedToken = false
    /** Statt jeder Repository-Antwort: Status und Kopfzeilen. */
    @Volatile var refuse: Pair<Int, Map<String, String>>? = null
    val unchanged = CopyOnWriteArrayList<String>()

    private fun stamp(old: Boolean): Instant = Instant.now().truncatedTo(ChronoUnit.MILLIS).let { if (old) it.minusSeconds(86_400) else it }

    /** GitLab zählt Issues und Merge Requests getrennt, die anderen gemeinsam. */
    fun open(author: String, title: String, pull: Boolean = false, old: Boolean = false): Entry {
        val same = entries.filter { platform != GitPlatform.GITLAB || it.pull == pull }
        return Entry((same.maxOfOrNull { it.number } ?: 0) + 1, author, title, pull, stamp(old)).also { entries += it }
    }

    fun comment(on: Entry, author: String, text: String, old: Boolean = false) {
        val n = Note(1000L + notes.size, on, author, text, stamp(old))
        notes += n; on.updated = n.created
    }

    val spec get() = platform.name.lowercase().let { if (it == "gitea") "forgejo" else it } + ":$url/team/projekt"

    private fun send(x: HttpExchange, r: Request, body: String) {
        val etag = "\"" + body.hashCode().toString(16) + "\""
        x.responseHeaders["ETag"] = listOf(etag)
        if (r.headers["if-none-match"] == etag) { unchanged += r.path; x.sendResponseHeaders(304, -1); x.close() } else answer(x, 200, body)
    }

    private fun <T> page(r: Request, all: List<T>): List<T> {
        val q = r.query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        val size = (q["per_page"] ?: q["limit"])!!.toInt()
        return all.drop(((q["page"]?.toInt() ?: 1) - 1) * size).take(size)
    }

    private fun since(r: Request) = Regex("""(?:^|&)since=([^&]+)""").find(r.query)?.let { Instant.parse(java.net.URLDecoder.decode(it.groupValues[1], "UTF-8")) } ?: Instant.EPOCH

    override fun handle(x: HttpExchange, r: Request) {
        if (r.method != "GET") return answer(x, 500, "{}")
        when (r.path) {
            "/api/v1/version" -> return if (platform == GitPlatform.GITEA) answer(x, 200, """{"version":"11.0.1+gitea-1.22.0"}""") else answer(x, 404, "{}")
            "/api/v4/version" -> return if (platform == GitPlatform.GITLAB) answer(x, 401, """{"message":"401 Unauthorized"}""") else answer(x, 404, "{}")
            "/api/v3/meta" -> return if (platform == GitPlatform.GITHUB) answer(x, 200, "{}") else answer(x, 404, "{}")
        }
        refuse?.let { (status, headers) -> headers.forEach { (k, v) -> x.responseHeaders[k] = listOf(v) }; return answer(x, status, "{}") }
        val given = r.headers["private-token"] ?: r.headers["authorization"]
        val expected = token?.let { when (platform) { GitPlatform.GITHUB -> "Bearer $it"; GitPlatform.GITEA -> "token $it"; else -> it } }
        if (given != expected) return answer(x, 401, """{"message":"Bad credentials"}""")
        val root = when (platform) { GitPlatform.GITHUB -> "/api/v3/repos/team/projekt"; GitPlatform.GITEA -> "/api/v1/repos/team/projekt"; else -> "/api/v4/projects/team%2Fprojekt" }
        if (!r.path.startsWith(root)) return answer(x, 404, """{"message":"Not Found"}""")
        val rest = r.path.removePrefix(root)
        if (rest.isEmpty()) return answer(x, 200, """{"id":1}""")
        if (platform == GitPlatform.GITLAB) return gitlab(x, r, rest)
        val after = since(r)
        when (rest) {
            "/issues" -> send(x, r, JSONArray(page(r, entries.filter { !it.updated.isBefore(after) }.sortedByDescending { it.number }).map { e ->
                JSONObject().put("id", 5000 + e.number).put("number", e.number).put("title", e.title).put("body", "Text zu ${e.title}")
                    .put("user", JSONObject().put("login", e.author)).put("html_url", "$url/team/projekt/issues/${e.number}")
                    .put("created_at", e.created.toString()).put("updated_at", e.updated.toString())
                    // Gitea liefert das Feld immer, bei Issues als null
                    .put("pull_request", if (e.pull) JSONObject().put("merged", false) else JSONObject.NULL) }).toString())
            "/issues/comments" -> send(x, r, JSONArray(page(r, notes.filter { !it.created.isBefore(after) }
                .let { l -> if (platform == GitPlatform.GITHUB) l.sortedByDescending { it.id } else l }).map { n ->
                JSONObject().put("id", n.id).put("body", n.text).put("user", JSONObject().put("login", n.author))
                    .put("html_url", "$url/team/projekt/issues/${n.on.number}#issuecomment-${n.id}").put("issue_url", "$url/api/issues/${n.on.number}")
                    .put("created_at", n.created.toString()).put("updated_at", n.created.toString()) }).toString())
            else -> answer(x, 404, "{}")
        }
    }

    private fun gitlab(x: HttpExchange, r: Request, rest: String) {
        val pull = rest.startsWith("/merge_requests")
        val list = entries.filter { it.pull == pull }
        Regex("""^/(?:issues|merge_requests)/(\d+)/notes$""").find(rest)?.let { m ->
            if (notesNeedToken) return answer(x, 401, """{"message":"401 Unauthorized"}""")
            return send(x, r, JSONArray(page(r, notes.filter { it.on.pull == pull && it.on.number == m.groupValues[1].toLong() }.sortedByDescending { it.id }).map { n ->
                JSONObject().put("id", n.id).put("body", n.text).put("author", JSONObject().put("username", n.author))
                    .put("system", n.author == "system").put("created_at", n.created.toString()) }).toString())
        }
        if (rest != "/issues" && rest != "/merge_requests") return answer(x, 404, "{}")
        send(x, r, JSONArray(page(r, list.sortedByDescending { it.updated }).map { e ->
            JSONObject().put("id", 9000 + e.number).put("iid", e.number).put("title", e.title).put("description", "Text zu ${e.title}")
                .put("author", JSONObject().put("username", e.author)).put("web_url", "$url/team/projekt/-$rest/${e.number}")
                .put("user_notes_count", notes.count { it.on === e }).put("created_at", e.created.toString()).put("updated_at", e.updated.toString()) }).toString())
    }

    init { start() }
}
