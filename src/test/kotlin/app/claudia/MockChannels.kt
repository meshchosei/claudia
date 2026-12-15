package app.claudia

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Gemeinsames Gerüst der HTTP-Attrappen auf 127.0.0.1. */
abstract class MockHttpServer : AutoCloseable {
    data class Request(val method: String, val path: String, val query: String, val headers: Map<String, String>, val body: String)

    val requests = CopyOnWriteArrayList<Request>()
    private val executor = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url: String get() = "http://127.0.0.1:${server.address.port}"
    @Volatile protected var closed = false

    protected abstract fun handle(x: HttpExchange, r: Request)

    fun start() {
        server.executor = executor
        server.createContext("/") { x ->
            val r = Request(x.requestMethod, x.requestURI.rawPath, x.requestURI.rawQuery.orEmpty(),
                x.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }, x.requestBody.readBytes().decodeToString())
            requests += r
            runCatching { handle(x, r) }
        }
        server.start()
    }

    protected fun answer(x: HttpExchange, status: Int, body: String) {
        val out = body.toByteArray()
        x.sendResponseHeaders(status, out.size.toLong())
        x.responseBody.use { it.write(out) }
    }

    override fun close() { closed = true; server.stop(0); executor.shutdownNow() }
}

/** Telegram-Bot-API: `getMe`, `getUpdates`, `sendMessage`. */
class MockTelegram : MockHttpServer() {
    val token = "123456:test-token_ABC"
    /** Beim Start bereits wartende Nachrichten (dürfen nie ausgeführt werden). */
    @Volatile var waiting: List<JSONObject> = emptyList()
    private val updates = LinkedBlockingQueue<JSONObject>()
    private var id = 100

    fun update(from: Long, text: String, chat: Long = from, bot: Boolean = false): JSONObject {
        val n = ++id
        return JSONObject().put("update_id", n).put("message", JSONObject().put("message_id", n + 1000).put("date", 1)
            .put("from", JSONObject().put("id", from).put("is_bot", bot)).put("chat", JSONObject().put("id", chat)).put("text", text))
    }

    fun deliver(from: Long, text: String, chat: Long = from, bot: Boolean = false) = updates.put(update(from, text, chat, bot))
    fun sent(): List<JSONObject> = requests.filter { it.path.endsWith("/sendMessage") }.map { JSONObject(it.body) }

    override fun handle(x: HttpExchange, r: Request) {
        if (!r.path.startsWith("/bot$token/")) return answer(x, 401, """{"ok":false,"description":"Unauthorized"}""")
        val result: Any = when (r.path.substringAfterLast('/')) {
            "getMe" -> JSONObject().put("username", "claudia_test_bot")
            "sendMessage" -> JSONObject().put("message_id", 1)
            "getUpdates" -> {
                if (JSONObject(r.body).optLong("offset") == -1L) JSONArray(waiting.takeLast(1))
                else JSONArray(listOfNotNull(updates.poll(100, TimeUnit.MILLISECONDS)))
            }
            else -> return answer(x, 404, """{"ok":false}""")
        }
        answer(x, 200, JSONObject().put("ok", true).put("result", result).toString())
    }

    init { start() }
}

/** ntfy-Server: `/auth`, Veröffentlichen, Abfrage (`poll=1`) und offener Datenstrom. */
class MockNtfy(private val topic: String = "thema-test", private val token: String = "tk_test") : MockHttpServer() {
    /** Jüngste gespeicherte Nachricht beim Start. */
    @Volatile var cached: JSONObject? = message("alt1", "ALTE NACHRICHT")
    private val queue = LinkedBlockingQueue<JSONObject>()
    private var ids = 0

    fun message(id: String, text: String, tags: List<String> = emptyList()): JSONObject =
        JSONObject().put("id", id).put("event", "message").put("time", 1).put("message", text).put("tags", JSONArray(tags))

    fun deliver(id: String, text: String, tags: List<String> = emptyList()) = queue.put(message(id, text, tags))
    fun published() = requests.filter { it.method == "POST" }

    override fun handle(x: HttpExchange, r: Request) {
        if (r.headers["authorization"] != "Bearer $token") return answer(x, 401, """{"error":"unauthorized"}""")
        when {
            r.path == "/$topic/auth" -> answer(x, 200, """{"success":true}""")
            r.method == "POST" && r.path == "/$topic" -> {
                val m = message("out${++ids}", r.body, listOfNotNull(r.headers["x-tags"]))
                queue.put(m)                                            // der Server liefert auch Eigenes an alle Abonnenten
                answer(x, 200, m.toString())
            }
            r.path == "/$topic/json" && "poll=1" in r.query -> answer(x, 200, cached?.toString().orEmpty())
            r.path == "/$topic/json" -> {
                x.sendResponseHeaders(200, 0)
                x.responseBody.use { out ->
                    while (!closed) {
                        val m = queue.poll(50, TimeUnit.MILLISECONDS) ?: JSONObject().put("event", "keepalive")
                        out.write((m.toString() + "\n").toByteArray()); out.flush()
                    }
                }
            }
            else -> answer(x, 404, "{}")
        }
    }

    init { start() }
}

/** meshchōsei als MCP-Server (JSON-RPC) mit Lese- und – abschaltbar – Sende-Werkzeug. */
class MockMeshchosei(private val withSendTool: Boolean = true) : MockHttpServer() {
    val inbox = CopyOnWriteArrayList<JSONObject>()
    val sent = CopyOnWriteArrayList<JSONObject>()
    private var received = 0

    fun deliver(sender: String, text: String, channel: Int = 0, prefix: String = "ab12cd34") {
        inbox += JSONObject().put("received", "t${++received}").put("kind", "channel").put("channel_index", channel)
            .put("sender", sender).put("sender_key_prefix", prefix).put("text", text)
    }

    private fun tool(name: String, vararg params: String) = JSONObject().put("name", name)
        .put("inputSchema", JSONObject().put("type", "object").put("properties", JSONObject().also { p -> params.forEach { p.put(it, JSONObject()) } }))

    override fun handle(x: HttpExchange, r: Request) {
        val q = JSONObject(r.body)
        if (!q.has("id")) return answer(x, 202, "")
        val result = when (q.getString("method")) {
            "initialize" -> JSONObject().put("serverInfo", JSONObject().put("name", "meshchosei"))
            "tools/list" -> JSONObject().put("tools", JSONArray().put(tool("get_companion_messages", "limit"))
                .also { if (withSendTool) it.put(tool("send_companion_message", "text", "channel", "to")) })
            else -> {
                val p = q.getJSONObject("params")
                val out = if (p.getString("name") == "get_companion_messages") JSONObject().put("messages", JSONArray(inbox.toList()))
                    else JSONObject().put("ok", true).also { sent += p.getJSONObject("arguments") }
                JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", out.toString())))
            }
        }
        answer(x, 200, JSONObject().put("jsonrpc", "2.0").put("id", q.get("id")).put("result", result).toString())
    }

    init { start() }
}

/** IMAP- und SMTP-Server, nur auf 127.0.0.1; ohne [tls] unverschlüsselt. */
class MockMail(private val user: String = "claudia@example.org", private val password: String = "geheimes-passwort",
               private val tls: javax.net.ssl.SSLContext? = null,
               /** SMTP beginnt unverschlüsselt und stellt erst mit STARTTLS um. */
               private val startTls: Boolean = false,
               private val authMethods: String = "PLAIN") : AutoCloseable {
    /** Antwort auf `RCPT TO` (z. B. eine Ablehnung). */
    @Volatile var rcptReply = "250 ok"
    /** Angenommene Anmeldeverfahren – kann von den angebotenen abweichen. */
    @Volatile var acceptedAuth = setOf("PLAIN", "LOGIN")
    /** Empfangene Befehle (ohne Nachrichteninhalt und Anmeldedaten). */
    val commands = CopyOnWriteArrayList<String>()
    private class Stored(val uid: Long, val raw: String) { @Volatile var seen = false }

    private val inbox = CopyOnWriteArrayList<Stored>()
    /** Versendete Nachrichten (Rohtext). */
    val outbox = CopyOnWriteArrayList<String>()
    val recipients = CopyOnWriteArrayList<String>()
    private val imap = listen()
    private val smtp = if (startTls) ServerSocket(0, 10, InetAddress.getLoopbackAddress()) else listen()
    private fun listen(): ServerSocket = tls?.serverSocketFactory?.createServerSocket(0, 10, InetAddress.getLoopbackAddress())
        ?: ServerSocket(0, 10, InetAddress.getLoopbackAddress())
    val imapPort get() = imap.localPort
    val smtpPort get() = smtp.localPort

    init { serve(imap, ::imapSession); serve(smtp, ::smtpSession) }

    fun deliver(from: String, subject: String, body: String, extra: String = "") {
        val uid = (inbox.maxOfOrNull { it.uid } ?: 0) + 1
        inbox += Stored(uid, "From: $from\r\nTo: $user\r\nSubject: $subject\r\nMessage-ID: <m$uid@example.org>\r\n" +
            "Content-Type: text/plain; charset=utf-8\r\n$extra\r\n$body\r\n")
    }

    fun seen(uid: Long) = inbox.first { it.uid == uid }.seen

    private fun serve(server: ServerSocket, session: (Socket) -> Unit) = thread(isDaemon = true) {
        while (!server.isClosed) {
            val s = runCatching { server.accept() }.getOrNull() ?: break
            thread(isDaemon = true) { runCatching { s.use(session) } }
        }
    }

    private fun imapSession(s: Socket) {
        val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val out = s.getOutputStream()
        fun say(line: String) { out.write((line + "\r\n").toByteArray(Charsets.ISO_8859_1)); out.flush() }
        say("* OK bereit")
        while (true) {
            val line = input.readLine() ?: return
            val (tag, rest) = line.split(' ', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            when {
                rest.startsWith("LOGIN") -> say(if (rest == "LOGIN \"$user\" \"$password\"") "$tag OK" else "$tag NO falsches Passwort")
                rest.startsWith("SELECT") ->
                    if (rest != "SELECT \"INBOX\"") say("$tag NO kein Ordner") else {
                        say("* OK [UIDVALIDITY 7] ok"); say("* OK [UIDNEXT ${(inbox.maxOfOrNull { it.uid } ?: 0) + 1}] ok"); say("$tag OK")
                    }
                rest.startsWith("UID SEARCH UID ") -> {
                    val from = rest.removePrefix("UID SEARCH UID ").substringBefore(':').toLong()
                    say("* SEARCH " + inbox.filter { it.uid >= from && !it.seen }.joinToString(" ") { it.uid.toString() }); say("$tag OK")
                }
                rest.startsWith("UID FETCH") -> {
                    val m = inbox.first { it.uid == rest.split(' ')[2].toLong() }
                    val bytes = m.raw.toByteArray()
                    say("* 1 FETCH (UID ${m.uid} BODY[]<0> {${bytes.size}}"); out.write(bytes); say(")"); say("$tag OK")
                }
                rest.startsWith("UID STORE") -> { inbox.first { it.uid == rest.split(' ')[2].toLong() }.seen = true; say("$tag OK") }
                rest.startsWith("LOGOUT") -> { say("$tag OK"); return }
                else -> say("$tag BAD")
            }
        }
    }

    private fun smtpSession(plain: Socket) {
        var s = plain
        var input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        var out = s.getOutputStream()
        fun say(line: String) { out.write((line + "\r\n").toByteArray()); out.flush() }
        fun decode(b64: String) = String(Base64.getDecoder().decode(b64))
        var secured = !startTls
        say("220 bereit")
        while (true) {
            val line = input.readLine() ?: return
            commands += line.split(' ').take(if (line.startsWith("AUTH")) 2 else 1).joinToString(" ")
            when {
                line.startsWith("EHLO") -> { say("250-mock"); say(if (secured) "250 AUTH $authMethods" else "250 STARTTLS") }
                line == "STARTTLS" && !secured -> {
                    say("220 los")
                    val layered = tls!!.socketFactory.createSocket(s, "127.0.0.1", s.port, true) as javax.net.ssl.SSLSocket
                    layered.useClientMode = false
                    layered.startHandshake()
                    s = layered; input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1); out = s.getOutputStream()
                    secured = true
                }
                line.startsWith("QUIT") -> { say("221 ok"); return }
                !secured -> say("530 erst STARTTLS")
                line.startsWith("AUTH PLAIN ") -> say(when {
                    "PLAIN" !in acceptedAuth -> "504 Verfahren nicht unterstuetzt"
                    decode(line.removePrefix("AUTH PLAIN ")) == "\u0000$user\u0000$password" -> "235 ok"
                    else -> "535 falsches Passwort"
                })
                line == "AUTH LOGIN" -> if ("LOGIN" !in acceptedAuth) say("504 Verfahren nicht unterstuetzt") else {
                    say("334 VXNlcm5hbWU6"); val name = decode(input.readLine() ?: return)
                    say("334 UGFzc3dvcmQ6"); val secret = decode(input.readLine() ?: return)
                    say(if (name == user && secret == password) "235 ok" else "535 falsches Passwort")
                }
                line.startsWith("MAIL FROM") -> say("250 ok")
                line.startsWith("RSET") -> say("250 ok")
                line.startsWith("RCPT TO") -> { recipients += line.substringAfter('<').substringBefore('>'); say(rcptReply) }
                line == "DATA" -> {
                    say("354 weiter")
                    val data = StringBuilder()
                    while (true) { val l = input.readLine() ?: return; if (l == ".") break; data.append(l.removePrefix(".")).append("\r\n") }
                    outbox += data.toString(); say("250 ok")
                }
                else -> say("500 ?")
            }
        }
    }

    override fun close() { imap.close(); smtp.close() }
}

/**
 * Antworten im Format von meshchōsei (Linux, `McpTools.kt`): Status, Kanäle des Nodes und Nachrichten.
 * Ohne Sende-Werkzeug, wie das Original.
 */
class RealMeshchosei : MockHttpServer() {
    @Volatile var nodeConnected = true
    val channelNames = java.util.concurrent.ConcurrentHashMap(mapOf(0 to "Public", 2 to "#test"))
    val inbox = CopyOnWriteArrayList<JSONObject>()
    private var second = 0

    fun channelMessage(index: Int, sender: String, text: String, withName: Boolean = true) {
        inbox += stamp().put("kind", "channel").put("channel_index", index)
            .putOpt("channel_name", if (withName) channelNames[index] else null).put("sender", sender)
            .put("route", "flood").put("hops", 0).put("snr_db", 12.5).put("text", text)
    }

    fun directMessage(prefix: String, name: String, text: String) {
        inbox += stamp().put("kind", "direct").put("sender_key_prefix", prefix).put("sender_name", name)
            .put("route", "direct").put("snr_db", 9.0).put("text", text)
    }

    private fun stamp(): JSONObject {
        val at = "2026-12-14T11:35:%02d.921Z".format(++second)
        return JSONObject().put("received", at).put("sent_at", at)
    }

    override fun handle(x: HttpExchange, r: Request) {
        val q = JSONObject(r.body)
        if (!q.has("id")) return answer(x, 202, "")
        val result = when (q.getString("method")) {
            "initialize" -> JSONObject().put("serverInfo", JSONObject().put("name", "meshchosei"))
            "tools/list" -> JSONObject().put("tools", JSONArray(listOf("get_connection_status", "get_companion_config",
                "get_companion_messages", "send_advert").map { JSONObject().put("name", it).put("inputSchema", JSONObject().put("type", "object")) }))
            else -> content(q.getJSONObject("params").getString("name"))
        }
        answer(x, 200, JSONObject().put("jsonrpc", "2.0").put("id", q.get("id")).put("result", result).toString())
    }

    private fun content(tool: String): JSONObject {
        val out = when (tool) {
            "get_connection_status" -> JSONObject().put("connected", nodeConnected).put("companion_active", nodeConnected)
                .putOpt("last_error", if (nodeConnected) null else "USB-Gerät getrennt")
            "get_companion_config" -> if (!nodeConnected) JSONObject().put("error", "Kein Companion-Node verbunden.")
                else JSONObject().put("channels", JSONArray(channelNames.toSortedMap().map { (i, n) -> JSONObject().put("index", i).put("name", n) }))
            else -> JSONObject().put("total", inbox.size).put("messages", JSONArray(if (nodeConnected) inbox.toList() else emptyList<JSONObject>()))
        }
        return JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", out.toString(2))))
            .put("isError", out.has("error"))
    }

    init { start() }
}
