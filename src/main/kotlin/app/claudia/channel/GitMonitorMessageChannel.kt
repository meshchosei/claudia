package app.claudia.channel

import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.core.JdkHttp
import app.claudia.i18n.tr
import app.claudia.tools.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/**
 * Git-Monitor: meldet neue Issues, Kommentare und Pull/Merge Requests auf GitHub, Gitea/Forgejo (Codeberg) und GitLab.
 *
 * Nur lesend: Der Kanal stellt ausschließlich GET-Anfragen, [send] schlägt immer fehl – CLAUDiA kann darüber nichts
 * veröffentlichen. Je Endpunkt merkt sich ein [Cursor] den Stand (auch über Neustarts, [stateFile]); beim ersten Abruf
 * wird nur der Stand gemerkt. ETag bzw. Last-Modified gehen beim nächsten Abruf mit, damit Unverändertes als 304 kommt.
 */
class GitMonitorMessageChannel(
    private val config: GitMonitorConfig,
    scope: CoroutineScope,
    private val http: Http = JdkHttp(followRedirects = false),           // eine Weiterleitung nähme den Token mit
    private val stateFile: File? = null,
    private val pollMs: Long = config.pollSeconds * 1000L,
    backoffStartMs: Long = 30_000,
    backoffMaxMs: Long = 600_000,
    private val now: () -> Long = System::currentTimeMillis,
) : BaseChannel(ChannelType.GIT, scope, backoffStartMs, backoffMaxMs) {
    private val parsed = GitRepos.parse(config.repositories)
    private val tokens = GitTokens.parse(config.token)
    private val ignored = config.ownUsers.map { it.removePrefix("@").lowercase() }.toSet()

    /** Stand eines Endpunkts: höchste gemeldete Nummer, jüngste Änderung, höchster GitLab-Kommentar, Zeitpunkt des Abrufs. */
    private data class Cursor(val last: Long, val time: Instant, val note: Long = 0, val at: Long = 0)
    /** Prüfmarken für bedingte Anfragen; gelten nur für genau diese Adresse. */
    private class Validator(val url: String, val etag: String?, val modified: String?)
    private class Failure(message: String, val status: Int = 0, val offline: Boolean = false) : Exception(message)
    /** Ein Endpunkt eines Repositorys; [run] liefert neue Meldungen und merkt sich den Stand selbst. */
    private class Part(val key: String, val optional: Boolean = false, val run: suspend () -> List<IncomingMessage>)

    private val cursors = LinkedHashMap<String, Cursor>()
    private val validators = HashMap<String, Validator>()
    private val detected = ConcurrentHashMap<String, GitRepo>()
    private val pausedUntil = ConcurrentHashMap<String, Long>()
    /** GitLab-Repositories, die Kommentare verweigern; alles andere wird dort trotzdem gemeldet. */
    private val notesDenied = LinkedHashSet<String>()

    override fun problem(): String? = when {
        parsed.invalid.isNotEmpty() -> tr("Nicht erkannt: {0} – erwartet z. B. github:owner/repo oder https://git.example.org/owner/repo", parsed.invalid.joinToString(", "))
        parsed.repos.isEmpty() -> tr("Keine Repositories eingetragen")
        !config.issues && !config.comments && !config.pulls -> tr("Keine Ereignisse ausgewählt")
        else -> tokens.problem(parsed.repos)
    }

    override suspend fun send(message: OutgoingMessage): Result<Unit> =
        Result.failure(UnsupportedOperationException(tr("Der Git-Monitor liest nur mit – es wurde nichts veröffentlicht.")))

    /** Alle Repositories prüfen; Erfolg nur, wenn jedes erreichbar ist. */
    override suspend fun testConnection(): Result<String> = attempt {
        problem()?.let { error(it) }
        val results = coroutineScope {
            parsed.repos.map { r -> async {
                r to attempt { val t = resolve(r); fetch(t, api(t)); t.platform!!.label }
            } }.awaitAll()
        }
        val bad = results.filter { it.second.isFailure }
        if (bad.isNotEmpty()) error(bad.joinToString("\n") { (r, e) -> r.name + ": " + (e.exceptionOrNull()?.message ?: "?") })
        tr("{0} erreichbar: {1}", results.size, results.joinToString(", ") { (r, l) -> "${r.name} (${l.getOrNull()})" })
    }

    // ---------------------------------------------------------------- Anfragen

    private fun api(r: GitRepo): String = when (r.platform!!) {
        GitPlatform.GITHUB -> (if (r.authority == "github.com") "https://api.github.com" else r.base + "/api/v3") + "/repos/" + r.path
        GitPlatform.GITEA -> r.base + "/api/v1/repos/" + r.path
        GitPlatform.GITLAB -> r.base + "/api/v4/projects/" + r.path.replace("/", "%2F")
    }

    private fun headers(r: GitRepo): Map<String, String> {
        val token = tokens.of(r)
        return mapOf("User-Agent" to "CLAUDiA", "Accept" to if (r.platform == GitPlatform.GITHUB) "application/vnd.github+json" else "application/json") +
            (if (r.platform == GitPlatform.GITHUB) mapOf("X-GitHub-Api-Version" to "2022-11-28") else emptyMap()) +
            when {
                token == null -> emptyMap()
                r.platform == GitPlatform.GITLAB -> mapOf("PRIVATE-TOKEN" to token)
                r.platform == GitPlatform.GITEA -> mapOf("Authorization" to "token $token")
                else -> mapOf("Authorization" to "Bearer $token")
            }
    }

    /** GET; null = unverändert seit [known] (HTTP 304). */
    private suspend fun fetch(r: GitRepo, url: String, known: Validator? = null): HttpResult? {
        pausedUntil[r.authority]?.let { if (now() < it) throw Failure(tr("Abruflimit erreicht, weiter ab {0}", LocalTime.hm(it)), 429) }
        val conditional = known?.takeIf { it.url == url }?.let { v ->
            v.etag?.let { mapOf("If-None-Match" to it) } ?: v.modified?.let { mapOf("If-Modified-Since" to it) }
        }.orEmpty()
        val a = http.getAbortable(url, headers(r) + conditional, REQUEST_MS) ?: throw Failure(tr("Server nicht erreichbar"), offline = true)
        noteLimit(r.authority, a)
        return when (a.status) {
            304 -> null
            in 200..299 -> a
            429 -> throw Failure(limitText(r.authority), 429)
            403 -> throw Failure(if ((pausedUntil[r.authority] ?: 0) > now()) limitText(r.authority) else tr("Zugriff verweigert (Token prüfen)") + " (HTTP 403)", 403)
            401 -> throw Failure(tr("Token fehlt oder ist ungültig") + " (HTTP 401)", 401)
            404, 410 -> throw Failure(tr("Nicht gefunden – Adresse prüfen; private Repositories brauchen einen Token") + " (HTTP ${a.status})", a.status)
            in 300..399 -> throw Failure(tr("Repository wurde verschoben oder umbenannt – Adresse anpassen") + " (HTTP ${a.status})", a.status)
            else -> throw Failure("HTTP ${a.status}", a.status)
        }
    }

    private fun limitText(host: String) = tr("Abruflimit erreicht, weiter ab {0}", LocalTime.hm(pausedUntil[host] ?: now()))

    /** Aufgebrauchtes Abruflimit merken: Bis zur Freigabe geht keine weitere Anfrage an diesen Server. */
    private fun noteLimit(host: String, a: HttpResult) {
        val retry = a.headers["retry-after"]?.trim()?.toLongOrNull()
        val empty = (a.headers["x-ratelimit-remaining"] ?: a.headers["ratelimit-remaining"])?.trim() == "0"
        if (a.status != 429 && !empty && !(a.status == 403 && retry != null)) return
        val reset = (a.headers["x-ratelimit-reset"] ?: a.headers["ratelimit-reset"])?.trim()?.toLongOrNull()?.times(1000)
        val until = retry?.let { now() + it * 1000 } ?: reset ?: (now() + DEFAULT_PAUSE_MS)
        if (until > now()) pausedUntil[host] = until.coerceAtMost(now() + MAX_PAUSE_MS)
    }

    /** Plattform einer eigenen Instanz an ihrer Schnittstelle erkennen – ohne Token. */
    private suspend fun resolve(r: GitRepo): GitRepo {
        r.platform?.let { return r }
        detected[r.key]?.let { return it }
        var answered = false
        suspend fun probe(url: String): Pair<Int, JSONObject>? {
            val a = http.getAbortable(url, mapOf("User-Agent" to "CLAUDiA", "Accept" to "application/json"), REQUEST_MS) ?: return null
            answered = true
            return runCatching { JSONObject(a.body) }.getOrNull()?.takeIf { a.status == 200 || a.status == 401 || a.status == 403 }?.let { a.status to it }
        }
        val gitea = r.on(GitPlatform.GITEA)
        val found = when {
            probe(gitea.base + "/api/v1/version")?.let { (s, o) -> s != 200 || o.has("version") } == true -> gitea
            probe(r.base + "/api/v4/version") != null -> r.on(GitPlatform.GITLAB)
            probe(r.base + "/api/v3/meta") != null -> r.on(GitPlatform.GITHUB)
            !answered -> throw Failure(tr("Server nicht erreichbar"), offline = true)
            else -> throw Failure(tr("Plattform nicht erkannt – gitea:, gitlab: oder github: vor die Adresse setzen"))
        }
        detected[r.key] = found
        return found
    }

    // ---------------------------------------------------------------- Abruf

    override suspend fun CoroutineScope.receive() {
        loadCursors()
        pollLoop(pollMs) { poll() }
    }

    private suspend fun poll() {
        val problems = LinkedHashSet<String>()
        val found = mutableListOf<IncomingMessage>()
        var succeeded = 0
        var offlineOnly = true
        fun failed(r: GitRepo, e: Failure) { problems += r.name + ": " + e.message; if (!e.offline) offlineOnly = false }
        for (r in parsed.repos) {
            val parts = try { parts(resolve(r)) } catch (e: Failure) { failed(r, e); continue }
            // abgewählte Endpunkte vergessen: beim Wiedereinschalten soll nichts Altes nachkommen
            cursors.keys.removeAll { it.startsWith(r.key + "|") && parts.none { p -> p.key == it } }
            for (p in parts) try { found += p.run(); succeeded++ }
                catch (e: Failure) { if (p.optional && e.status in OFF) succeeded++ else failed(r, e) }
        }
        notesDenied.forEach { problems += it + ": " + tr("Kommentare gibt dieser GitLab-Server nur mit Token heraus – Token eintragen oder „Kommentare“ abwählen") }
        // erst den Stand sichern, dann melden: ein Neustart dazwischen meldet nichts doppelt
        withContext(NonCancellable) {
            saveCursors()
            found.sortedBy { it.timestamp }.forEach { emit(it) }
        }
        val text = problems.joinToString("\n").ifEmpty { null }
        if (succeeded == 0 && offlineOnly && text != null) error(text)   // kein Netz: mit wachsender Wartezeit neu versuchen
        fault = text.takeIf { succeeded == 0 }
        warning = text
    }

    private fun parts(r: GitRepo): List<Part> {
        val url = api(r)
        val items = config.issues || config.pulls
        return when (r.platform!!) {
            GitPlatform.GITHUB -> listOfNotNull(
                Part(r.key + "|items") { github(r, r.key + "|items", "$url/issues?state=all&sort=created&direction=desc&per_page=$PAGE", "number", ::issueItem) }.takeIf { items },
                Part(r.key + "|comments") { github(r, r.key + "|comments", "$url/issues/comments?sort=created&direction=desc&per_page=$PAGE", "id", ::commentItem) }.takeIf { config.comments })
            GitPlatform.GITEA -> listOfNotNull(
                Part(r.key + "|items") { gitea(r, r.key + "|items", "$url/issues?state=all&limit=$PAGE", "number", ::issueItem) }.takeIf { items },
                Part(r.key + "|comments") { gitea(r, r.key + "|comments", "$url/issues/comments?limit=$PAGE", "id", ::commentItem) }.takeIf { config.comments })
            // GitLab hat keine Liste aller Kommentare: sie hängen an den zuletzt geänderten Issues und Merge Requests
            GitPlatform.GITLAB -> listOfNotNull(
                Part(r.key + "|issues", optional = !config.issues && config.pulls) { gitlab(r, r.key + "|issues", "$url/issues", Kind.ISSUE) }.takeIf { config.issues || config.comments },
                Part(r.key + "|merges", optional = !config.pulls) { gitlab(r, r.key + "|merges", "$url/merge_requests", Kind.PULL) }.takeIf { config.pulls || config.comments })
        }
    }

    /** Alle Seiten ab [url], solange [more] weitere verlangt; null = unverändert. Die Prüfmarke landet in [store]. */
    private suspend fun pages(r: GitRepo, key: String, url: String, store: MutableList<Validator>, more: (List<JSONObject>) -> Boolean): Page? {
        val first = fetch(r, url, validators[key]) ?: return null
        val all = objects(first).toMutableList()
        var last: List<JSONObject> = all.toList()
        var n = 1
        while (last.size >= PAGE && n < MAX_PAGES && more(last)) {
            last = objects(fetch(r, "$url&page=${++n}") ?: break)
            all += last
        }
        val etag = first.headers["etag"]?.takeIf { it.isNotBlank() }
        val modified = first.headers["last-modified"]?.takeIf { it.isNotBlank() }
        if (etag != null || modified != null) store += Validator(url, etag, modified)
        return Page(all, first.headers["date"]?.let { d -> runCatching { ZonedDateTime.parse(d, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull() }
            ?: Instant.ofEpochMilli(now()).truncatedTo(ChronoUnit.SECONDS))
    }
    private class Page(val items: List<JSONObject>, val serverTime: Instant)

    private fun objects(a: HttpResult): List<JSONObject> = runCatching { JSONArray(a.body).let { l -> (0 until l.length()).map(l::getJSONObject) } }
        .getOrElse { throw Failure(tr("Ungültige Antwort vom Server"), a.status) }

    private fun commit(key: String, c: Cursor, v: List<Validator>) {
        cursors[key] = c.copy(at = now())
        if (v.isEmpty()) validators.remove(key) else validators[key] = v.first()
    }
    /** Unverändert: nur den Zeitpunkt auffrischen. */
    private fun unchanged(key: String): List<IncomingMessage> { cursors[key]?.let { cursors[key] = it.copy(at = now()) }; return emptyList() }

    /** GitHub: nach Erstellung absteigend sortiert, Nummern steigen – neu ist alles oberhalb der gemerkten. */
    private suspend fun github(r: GitRepo, key: String, url: String, id: String, item: (GitRepo, JSONObject) -> Item): List<IncomingMessage> {
        val old = cursors[key]
        val v = mutableListOf<Validator>()
        val page = pages(r, key, url, v) { last -> old != null && last.all { it.optLong(id) > old.last } } ?: return unchanged(key)
        commit(key, Cursor(maxOf(old?.last ?: 0, page.items.maxOfOrNull { it.optLong(id) } ?: 0), page.serverTime), v)
        return if (old == null) emptyList() else messages(r, page.items.filter { it.optLong(id) > old.last }.map { item(r, it) })
    }

    /**
     * Gitea/Forgejo: `since` grenzt auf seit dem gemerkten Zeitpunkt Geändertes ein, deshalb ist die Sortierung egal. Neu
     * ist, was seitdem entstand und eine höhere Nummer hat (Bearbeitetes nicht).
     */
    private suspend fun gitea(r: GitRepo, key: String, url: String, id: String, item: (GitRepo, JSONObject) -> Item): List<IncomingMessage> {
        val old = cursors[key]
        val since = old?.time ?: Instant.ofEpochMilli(now()).minusSeconds(600)
        // Erststart der Issue-Liste: ohne `since`, damit die höchste Nummer bekannt ist
        val full = if (old == null && id == "number") url else "$url&since=" + URLEncoder.encode(since.truncatedTo(ChronoUnit.SECONDS).toString(), "UTF-8")
        val v = mutableListOf<Validator>()
        val page = pages(r, key, full, v) { old != null } ?: return unchanged(key)
        val top = maxOf(old?.last ?: 0, page.items.maxOfOrNull { it.optLong(id) } ?: 0)
        if (old == null) { commit(key, Cursor(top, page.serverTime), emptyList()); return emptyList() }
        commit(key, Cursor(top, page.items.maxOfOrNull { time(it, "updated_at") }?.let { maxOf(it, old.time) } ?: old.time), v)
        return messages(r, page.items.filter { it.optLong(id) > old.last && time(it, "created_at") >= old.time.truncatedTo(ChronoUnit.SECONDS) }
            .distinctBy { it.optLong(id) }.map { item(r, it) })
    }

    /** GitLab: die zuletzt geänderten Einträge; neue melden, bei geänderten die Kommentare nachsehen. */
    private suspend fun gitlab(r: GitRepo, key: String, url: String, kind: Kind): List<IncomingMessage> {
        val old = cursors[key]
        val v = mutableListOf<Validator>()
        val page = pages(r, key, "$url?scope=all&state=all&order_by=updated_at&sort=desc&per_page=$PAGE", v) { last ->
            old != null && last.all { time(it, "updated_at") > old.time }
        } ?: return unchanged(key)
        val newest = page.items.maxOfOrNull { time(it, "updated_at") } ?: page.serverTime
        val top = maxOf(old?.last ?: 0, page.items.maxOfOrNull { it.optLong("iid") } ?: 0)
        if (old == null) { commit(key, Cursor(top, newest), v); return emptyList() }

        val found = mutableListOf<Item>()
        if (if (kind == Kind.ISSUE) config.issues else config.pulls)
            page.items.filter { it.optLong("iid") > old.last && time(it, "created_at") >= old.time }.mapTo(found) {
                Item(kind, it.optLong("iid"), it.optLong("iid"), it.optJSONObject("author")?.optString("username").orEmpty(), it.optString("title"),
                    it.optString("description"), it.optString("web_url"), time(it, "created_at"))
            }
        var reached = maxOf(newest, old.time)
        var note = old.note
        if (config.comments) {
            val changed = page.items.filter { time(it, "updated_at") > old.time }.sortedBy { time(it, "updated_at") }
            val batch = changed.take(MAX_CHANGED)
            for (i in batch.filter { it.optInt("user_notes_count", 1) > 0 }) {
                val iid = i.optLong("iid")
                val notes = try { objects(fetch(r, "$url/$iid/notes?order_by=created_at&sort=desc&per_page=$PAGE") ?: continue) }
                    catch (e: Failure) {
                        if (e.status == 404) continue
                        if (e.status == 401 || e.status == 403) { notesDenied += r.name; break }
                        throw e
                    }
                notesDenied -= r.name
                // ohne bekannte Kommentar-Nummer zählt nur die Zeit, sonst würde der jüngste alte Kommentar gemeldet
                val from = if (old.note > 0) old.time.minusSeconds(2) else old.time
                notes.filter { !it.optBoolean("system") && it.optLong("id") > old.note && time(it, "created_at") > from }.mapTo(found) {
                    Item(if (kind == Kind.ISSUE) Kind.COMMENT else Kind.PULL_COMMENT, it.optLong("id"), iid, it.optJSONObject("author")?.optString("username").orEmpty(),
                        i.optString("title"), it.optString("body"), i.optString("web_url") + "#note_" + it.optLong("id"), time(it, "created_at"))
                }
                note = maxOf(note, notes.maxOfOrNull { it.optLong("id") } ?: 0)
            }
            if (batch.size < changed.size) { reached = time(batch.last(), "updated_at"); v.clear() }   // der Rest folgt beim nächsten Abruf
        }
        commit(key, Cursor(top, reached, note), v)
        return messages(r, found)
    }

    // ---------------------------------------------------------------- Meldungen

    private enum class Kind { ISSUE, PULL, COMMENT, PULL_COMMENT }
    private class Item(val kind: Kind, val id: Long, val number: Long, val author: String, val title: String, val body: String, val url: String, val created: Instant)

    /** GitHub und Gitea führen Pull Requests in der Issue-Liste mit. */
    private fun issueItem(@Suppress("UNUSED_PARAMETER") r: GitRepo, o: JSONObject) = Item(if (o.isNull("pull_request")) Kind.ISSUE else Kind.PULL, o.optLong("number"), o.optLong("number"),
        o.optJSONObject("user")?.optString("login").orEmpty(), o.optString("title"), o.optString("body"), o.optString("html_url"), time(o, "created_at"))

    private fun commentItem(@Suppress("UNUSED_PARAMETER") r: GitRepo, o: JSONObject): Item {
        val url = o.optString("html_url")
        val parent = o.optString("issue_url").ifEmpty { o.optString("pull_request_url") }
        val pull = "/pull/" in url || "/pulls/" in url || o.optString("pull_request_url").isNotEmpty()
        return Item(if (pull) Kind.PULL_COMMENT else Kind.COMMENT, o.optLong("id"), parent.trimEnd('/').substringAfterLast('/').toLongOrNull() ?: 0,
            o.optJSONObject("user")?.optString("login").orEmpty(), "", o.optString("body"), url, time(o, "created_at"))
    }

    private fun messages(r: GitRepo, items: List<Item>): List<IncomingMessage> = items.filter { i ->
        i.author.lowercase() !in ignored && when (i.kind) { Kind.ISSUE -> config.issues; Kind.PULL -> config.pulls; else -> config.comments }
    }.map { i ->
        val author = i.author.ifEmpty { "?" }
        val place = r.path + if (i.kind == Kind.PULL && r.platform == GitPlatform.GITLAB) "!${i.number}" else "#${i.number}"
        // das Wichtigste zuerst: Weiterleitungen an MeshCore werden nach 120 Zeichen abgeschnitten
        val head = when (i.kind) {
            Kind.ISSUE -> tr("Neues Issue {0} von {1}", place, author)
            Kind.PULL -> if (r.platform == GitPlatform.GITLAB) tr("Neuer Merge Request {0} von {1}", place, author) else tr("Neuer Pull Request {0} von {1}", place, author)
            else -> tr("Neuer Kommentar zu {0} von {1}", place, author)
        } + if (i.title.isBlank()) "" else ": " + i.title.trim()
        val body = i.body.replace(HTML_COMMENT, "").replace("\r\n", "\n").replace(Regex("\n{3,}"), "\n\n").trim()
        val text = listOf(head, ChannelManager.fit(body, MAX_BODY), i.url).filter { it.isNotBlank() }.joinToString("\n")
        IncomingMessage("${r.key}|${i.kind}|${i.number}|${i.id}", ChannelType.GIT, author, place, text, i.created.toEpochMilli(), mapOf("url" to i.url))
    }

    private fun time(o: JSONObject, field: String): Instant = runCatching { OffsetDateTime.parse(o.optString(field)).toInstant() }.getOrDefault(Instant.EPOCH)

    // ---------------------------------------------------------------- Stand über Neustarts

    /** Nur Stände noch überwachter Repositories; nach längerer Pause beginnt die Überwachung neu statt alles nachzumelden. */
    private fun loadCursors() {
        val o = runCatching { JSONObject(stateFile!!.readText()) }.getOrNull() ?: return
        for (key in o.keys()) {
            val c = o.optJSONObject(key) ?: continue
            if (parsed.repos.none { it.key == key.substringBeforeLast('|') || detectedKey(it) == key.substringBeforeLast('|') }) continue
            if (now() - c.optLong("at") > MAX_AGE_MS) continue
            val t = runCatching { Instant.parse(c.getString("time")) }.getOrNull() ?: continue
            cursors.putIfAbsent(key, Cursor(c.optLong("last"), t, c.optLong("note"), c.optLong("at")))
        }
    }
    /** Schlüssel nach der Plattform-Erkennung: Der Unterordner wechselt nur zwischen [GitRepo.base] und [GitRepo.path]. */
    private fun detectedKey(r: GitRepo) = r.on(GitPlatform.GITEA).key

    private fun saveCursors() {
        val file = stateFile ?: return
        runCatching {
            val o = JSONObject()
            cursors.forEach { (k, c) -> o.put(k, JSONObject().put("last", c.last).put("time", c.time.toString()).put("note", c.note).put("at", c.at)) }
            file.absoluteFile.parentFile.mkdirs()
            val tmp = Files.createTempFile(file.absoluteFile.parentFile.toPath(), "git_monitor", ".tmp")      // Rechte 0600
            try { Files.writeString(tmp, o.toString(1)); Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
            finally { Files.deleteIfExists(tmp) }
        }
    }

    companion object {
        /** Datei im Konfigurationsordner mit den Ständen (Repository-Namen und Nummern, keine Inhalte). */
        const val STATE_FILE = "git_monitor.json"
        private const val REQUEST_MS = 15_000L
        private const val PAGE = 50
        private const val MAX_PAGES = 4
        /** Höchstens so viele geänderte GitLab-Einträge je Abruf auf Kommentare prüfen. */
        private const val MAX_CHANGED = 20
        private const val MAX_BODY = 1_500
        private const val DEFAULT_PAUSE_MS = 15 * 60_000L
        private const val MAX_PAUSE_MS = 60 * 60_000L
        private const val MAX_AGE_MS = 7 * 24 * 3_600_000L
        /** Bereich im Repository abgeschaltet. */
        private val OFF = setOf(403, 404, 410)
        private val HTML_COMMENT = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
    }
}
