package app.claudia

import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Lokaler Mock eines Matrix-Homeservers (Client-Server API v3). Raum `!raum:test`, eigenes Konto `@claudia:test`. */
class MockMatrix : AutoCloseable {
    data class Request(val method: String, val path: String, val query: Map<String, String>, val auth: String?, val body: String)

    val requests = CopyOnWriteArrayList<Request>()
    /** Antworten auf inkrementelle Syncs in Reihenfolge; ist keine da, kommt nach kurzer Wartezeit ein leerer. */
    val syncs = LinkedBlockingQueue<Pair<Int, JSONObject>>()
    @Volatile var initial: Pair<Int, JSONObject> = 200 to sync(event("@ich:test", "ALTE NACHRICHT"))
    @Volatile var token = "syt_test_token"
    /** Räume, in denen das Konto Mitglied ist. */
    @Volatile var joined = listOf(ROOM)

    private val executor = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url: String get() = "http://127.0.0.1:${server.address.port}"

    init {
        server.executor = executor
        server.createContext("/") { x ->
            val query = x.requestURI.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() }
                .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
            val r = Request(x.requestMethod, x.requestURI.rawPath, query, x.requestHeaders.getFirst("Authorization"),
                x.requestBody.readBytes().decodeToString())
            requests += r
            val (status, json) = when {
                r.auth != "Bearer $token" -> 401 to JSONObject().put("errcode", "M_UNKNOWN_TOKEN").put("error", "Unknown token")
                r.path.endsWith("/account/whoami") -> 200 to JSONObject().put("user_id", ME)
                r.path.endsWith("/joined_rooms") -> 200 to JSONObject().put("joined_rooms", JSONArray(joined))
                r.path.endsWith("/sync") -> if (r.query["since"] == null) initial
                    else syncs.poll(200, TimeUnit.MILLISECONDS) ?: (200 to sync())
                r.path.contains("/send/m.room.message/") -> 200 to JSONObject().put("event_id", "\$out${requests.size}")
                r.path.contains("/join/") -> 200 to JSONObject().put("room_id", ROOM)
                else -> 404 to JSONObject().put("errcode", "M_UNRECOGNIZED")
            }
            val out = json.toString().toByteArray()
            runCatching {
                x.sendResponseHeaders(status, out.size.toLong())
                x.responseBody.use { it.write(out) }
            }
        }
        server.start()
    }

    /** Neue Ereignisse im nächsten Sync. */
    fun deliver(vararg events: JSONObject) { syncs.put(200 to sync(*events)) }

    fun sent(): List<Request> = requests.filter { it.method == "PUT" }
    fun sentTexts(): List<String> = sent().map { JSONObject(it.body).getString("body") }

    fun sync(vararg events: JSONObject): JSONObject = JSONObject().put("next_batch", "s${++batch}").put("rooms", JSONObject().put("join",
        JSONObject().put(ROOM, JSONObject().put("timeline", JSONObject().put("events", JSONArray(events.toList()))))))

    private var batch = 0
    private var ids = 0

    fun event(sender: String, text: String, type: String = "m.room.message", msgtype: String = "m.text", relates: JSONObject? = null): JSONObject {
        val content = JSONObject().put("msgtype", msgtype).put("body", text)
        if (relates != null) content.put("m.relates_to", relates)
        return JSONObject().put("type", type).put("sender", sender).put("event_id", "\$in${++ids}").put("origin_server_ts", 1_000L + ids).put("content", content)
    }

    override fun close() { server.stop(0); executor.shutdownNow() }

    companion object {
        const val ME = "@claudia:test"
        const val ROOM = "!raum:test"
    }
}

/** Auf eine Bedingung warten (höchstens [ms]). */
fun waitFor(ms: Long = 10_000, what: String = "Bedingung", check: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (!check()) {
        if (System.currentTimeMillis() > end) throw AssertionError("Zeitüberschreitung: $what")
        Thread.sleep(20)
    }
}
