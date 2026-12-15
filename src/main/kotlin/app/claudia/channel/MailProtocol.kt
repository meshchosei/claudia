package app.claudia.channel

import app.claudia.i18n.tr
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.Charset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/*
 * Schlanke Umsetzung von IMAP, SMTP und dem nötigen Teil von MIME (ohne zusätzliche Bibliothek).
 * TLS immer mit Prüfung der Zertifikatskette, der Rechnername nur per Kanal-Einstellung abschaltbar;
 * unverschlüsselt nur zum eigenen Rechner.
 */

private val LATIN1: Charset = Charsets.ISO_8859_1

/** `localhost` bzw. eine Loopback-Adresse (z. B. eine lokale Mail-Brücke). */
fun isLoopbackHost(host: String): Boolean = host.equals("localhost", ignoreCase = true) ||
    (host.matches(Regex("""127(\.\d{1,3}){3}|\[?::1]?""")) && runCatching { InetAddress.getByName(host).isLoopbackAddress }.getOrDefault(false))

/** TLS-Vorgaben einer Mail-Verbindung. [factory] ersetzen nur Tests (eigener Vertrauensspeicher). */
class MailTls(
    val checkHostname: Boolean = true,
    val factory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
    /** SMTP-Ports mit STARTTLS; alle anderen (465) beginnen direkt mit TLS. Ändern nur Tests. */
    val startTlsPorts: Set<Int> = setOf(25, 587),
)

internal class MailConnection(private val host: String, port: Int, implicitTls: Boolean, timeoutMs: Int,
                              private val security: MailTls) : Closeable {
    private var socket: Socket = Socket()
    private lateinit var input: BufferedInputStream
    private lateinit var output: OutputStream

    init {
        try {
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            if (implicitTls) secure(port) else streams()
        } catch (e: Exception) {
            close()
            throw IllegalStateException(tr("Server {0}:{1} nicht erreichbar", host, port.toString()) + " (${e.message ?: e.javaClass.simpleName})")
        }
    }

    private fun streams() { input = BufferedInputStream(socket.getInputStream()); output = socket.getOutputStream() }

    /** Verbindung (auch nach STARTTLS) auf TLS umstellen. */
    fun secure(port: Int = socket.port) {
        val tls = security.factory.createSocket(socket, host, port, true) as SSLSocket
        tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = if (security.checkHostname) "HTTPS" else null }
        tls.startHandshake()
        socket = tls
        streams()
    }

    /** Eine Zeile ohne CRLF (Bytes 1:1 als Latin-1). */
    fun readLine(): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) error(tr("Verbindung vom Server beendet"))
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
            if (out.size() > MAX_LINE) error(tr("Ungültige Antwort vom Server"))
        }
        return String(out.toByteArray(), LATIN1)
    }

    fun readBytes(n: Int): ByteArray {
        val bytes = input.readNBytes(n)
        if (bytes.size != n) error(tr("Verbindung vom Server beendet"))
        return bytes
    }

    fun readTimeout(ms: Int) { socket.soTimeout = ms }
    fun write(bytes: ByteArray) { output.write(bytes); output.flush() }
    fun writeLine(line: String) = write((line + "\r\n").toByteArray(Charsets.UTF_8))

    override fun close() { runCatching { socket.close() } }

    private companion object { const val MAX_LINE = 1_000_000 }
}

/** IMAP4rev1, nur die benötigten Befehle. */
internal class ImapClient(host: String, port: Int, tls: Boolean, timeoutMs: Int, security: MailTls) : Closeable {
    /** Antwortzeile ohne Literale, dazu die Literale. */
    private data class Reply(val text: String, val literals: List<ByteArray>)
    /** Argument, das als Zeichenkette bzw. Literal gesendet wird. */
    private class Value(val text: String)

    private val con = MailConnection(host, port, tls && port != 143, timeoutMs, security)
    private var tag = 0

    init {
        try {
            if (!con.readLine().startsWith("* ")) error(tr("Kein IMAP-Server"))
            if (tls && port == 143) { command("STARTTLS"); con.secure() }
        } catch (e: Exception) { con.close(); throw e }
    }

    private fun command(vararg args: Any): List<Reply> {
        val id = "c${++tag}"
        var line = StringBuilder(id)
        for (a in args) {
            if (a !is Value) { line.append(' ').append(a); continue }
            if (a.text.all { it.code in 32..126 }) {
                line.append(" \"").append(a.text.replace("\\", "\\\\").replace("\"", "\\\"")).append('"')
            } else {
                val bytes = a.text.toByteArray(Charsets.UTF_8)
                line.append(" {").append(bytes.size).append('}')
                con.writeLine(line.toString())
                if (!con.readLine().startsWith("+")) error(tr("IMAP-Befehl abgelehnt"))
                con.write(bytes)
                line = StringBuilder()
            }
        }
        con.writeLine(line.toString())
        val replies = mutableListOf<Reply>()
        while (true) {
            var part = con.readLine()
            if (part.startsWith("$id ")) {
                val status = part.substring(id.length + 1)
                if (!status.startsWith("OK", ignoreCase = true)) error(status.take(160))
                return replies
            }
            val text = StringBuilder()
            val literals = mutableListOf<ByteArray>()
            while (true) {
                val literal = LITERAL.find(part)
                if (literal == null) { text.append(part); break }
                val size = literal.groupValues[1].toLong()
                if (size > MAX_LITERAL) error(tr("Ungültige Antwort vom Server"))
                text.append(part, 0, literal.range.first)
                literals += con.readBytes(size.toInt())
                part = con.readLine()
            }
            replies += Reply(text.toString(), literals)
        }
    }

    fun login(user: String, password: String) {
        try { command("LOGIN", Value(user), Value(password)) }
        catch (e: IllegalStateException) {
            throw IllegalStateException(tr("IMAP-Anmeldung fehlgeschlagen") + ": " + e.message.orEmpty().replace(password, "•••"))
        }
    }

    /** Ordner öffnen → (UIDVALIDITY, nächste UID). */
    fun select(folder: String): Pair<Long, Long> {
        val replies = try { command("SELECT", Value(folder)) }
            catch (e: IllegalStateException) { throw IllegalStateException(tr("Ordner nicht gefunden: {0}", folder)) }
        fun number(name: String) = replies.firstNotNullOfOrNull { Regex("""\[$name (\d+)]""").find(it.text)?.groupValues?.get(1)?.toLong() }
        val next = number("UIDNEXT") ?: ((search("ALL").maxOrNull() ?: 0) + 1)
        return (number("UIDVALIDITY") ?: 0) to next
    }

    private fun search(criteria: String): List<Long> = command("UID", "SEARCH", criteria)
        .filter { it.text.startsWith("* SEARCH") }.flatMap { r -> r.text.removePrefix("* SEARCH").split(' ').mapNotNull { it.toLongOrNull() } }

    /** Ungelesene Nachrichten ab [from] (aufsteigend). */
    fun unseen(from: Long): List<Long> = search("UID $from:* UNSEEN").filter { it >= from }.sorted()

    /** Nachricht lesen, ohne sie als gelesen zu markieren. */
    fun fetch(uid: Long, maxBytes: Int): ByteArray? =
        command("UID", "FETCH", uid, "(BODY.PEEK[]<0.$maxBytes>)").firstNotNullOfOrNull { it.literals.firstOrNull() }

    fun markSeen(uid: Long) { command("UID", "STORE", uid, "+FLAGS.SILENT", "(\\Seen)") }

    override fun close() { runCatching { con.writeLine("c${++tag} LOGOUT") }; con.close() }

    private companion object {
        val LITERAL = Regex("""\{(\d+)}$""")
        const val MAX_LITERAL = 2_000_000L
    }
}

/** SMTP mit STARTTLS bzw. TLS und `AUTH PLAIN`/`LOGIN`. */
internal class SmtpClient(host: String, port: Int, tls: Boolean, private val timeoutMs: Int, security: MailTls) : Closeable {
    private val con = MailConnection(host, port, tls && port !in security.startTlsPorts, timeoutMs, security)
    private val extensions: String

    init {
        try {
            expect(220)
            var hello = ehlo()
            if (tls && port in security.startTlsPorts) {
                try { send("STARTTLS", 220); con.secure() }
                catch (e: Exception) { throw IllegalStateException(tr("STARTTLS fehlgeschlagen") + ": " + (e.message ?: e.javaClass.simpleName)) }
                hello = ehlo()
            }
            extensions = hello
        } catch (e: Exception) { con.close(); throw e }
    }

    private fun ehlo() = send("EHLO [127.0.0.1]", 250)

    private fun expect(vararg codes: Int): String {
        val all = StringBuilder()
        while (true) {
            val line = con.readLine()
            all.appendLine(line)
            if (line.length < 4 || line[3] != '-') {
                if (line.take(3).toIntOrNull() !in codes.asList()) error("SMTP ${line.take(160)}")
                return all.toString()
            }
        }
    }

    private fun send(command: String, vararg codes: Int): String { con.writeLine(command); return expect(*codes) }

    /** Angebotenes Verfahren nutzen; bietet der Server beide (oder keines) an, folgt auf eine Ablehnung das andere. */
    fun login(user: String, password: String) {
        fun encode(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
        val plain = { send("AUTH PLAIN " + encode("\u0000$user\u0000$password"), 235); Unit }
        val login = { send("AUTH LOGIN", 334); send(encode(user), 334); send(encode(password), 235); Unit }
        // auch die alte Schreibweise „AUTH=LOGIN“
        val offered = extensions.lines().map { it.drop(4).uppercase() }.filter { it.startsWith("AUTH") }
            .flatMap { it.split(' ', '=').drop(1) }.toSet()
        val methods = when {
            "LOGIN" in offered && "PLAIN" !in offered -> listOf(login)
            "PLAIN" in offered && "LOGIN" !in offered -> listOf(plain)
            else -> listOf(plain, login)
        }
        var failure: Exception? = null
        for (method in methods) {
            try { method(); return } catch (e: Exception) { if (failure == null) failure = e }
        }
        throw IllegalStateException(tr("SMTP-Anmeldung fehlgeschlagen") + ": " + failure?.message.orEmpty())
    }

    private fun step(name: String, command: String, vararg codes: Int) {
        try { send(command, *codes) }
        catch (e: IllegalStateException) { throw IllegalStateException("$name: ${e.message}") }
    }

    /** Nimmt der Server diesen Absender an? Es wird nichts versendet. */
    fun checkSender(from: String) {
        step("MAIL FROM", "MAIL FROM:<$from>", 250)
        step("RSET", "RSET", 250)
    }

    fun mail(from: String, to: String, data: String) {
        step("MAIL FROM", "MAIL FROM:<$from>", 250)
        step("RCPT TO", "RCPT TO:<$to>", 250, 251)
        step("DATA", "DATA", 354)
        val stuffed = data.split("\r\n").joinToString("\r\n") { if (it.startsWith(".")) ".$it" else it }
        // Server prüfen die Nachricht oft erst jetzt (Spam-Filter) und antworten spät
        con.readTimeout(maxOf(timeoutMs, 120_000))
        step("DATA", "$stuffed\r\n.", 250)
    }

    override fun close() { runCatching { con.writeLine("QUIT") }; con.close() }
}

/** Gelesene Nachricht: Kopfzeilen (Namen klein) und Klartext. */
data class Mail(val headers: Map<String, String>, val text: String) {
    fun header(name: String): String = headers[name.lowercase()].orEmpty()
    val subject: String get() = Mime.decodeWords(header("subject")).trim()
    /** Absenderadresse; null, wenn sie fehlt oder nicht eindeutig ist. */
    val from: String? get() = Mime.address(header("from"))
    /** Maschinell erzeugte Post (Abwesenheitsnotiz, Verteiler, Unzustellbarkeit) – nie beantworten. */
    val automatic: Boolean get() = header("auto-submitted").let { it.isNotEmpty() && !it.equals("no", ignoreCase = true) } ||
        header("precedence").lowercase() in setOf("bulk", "list", "junk", "auto_reply") || header("list-id").isNotEmpty() ||
        header("x-autoreply").isNotEmpty() || from?.substringBefore('@')?.lowercase() in setOf("mailer-daemon", "noreply", "no-reply", "postmaster")
}

object Mime {
    private val ADDRESS = Regex("""[^\s<>"(),;:\\\[\]@]+@[^\s<>"(),;:\\\[\]@]+""")
    private val WORD = Regex("""=\?([^?]+)\?([bBqQ])\?([^?]*)\?=""")

    fun isAddress(s: String) = ADDRESS.matches(s)

    fun address(header: String): String? {
        // Anzeigenamen in Anführungszeichen und Kommentare entfernen: darin darf nichts als Adresse gelten
        val bare = header.replace(Regex(""""(\\.|[^"\\])*""""), " ").replace(Regex("""\([^()]*\)"""), " ").trim()
        if (',' in bare) return null
        val angled = Regex("<([^<>]*)>").findAll(bare).toList()
        if (angled.size > 1) return null
        return (angled.firstOrNull()?.groupValues?.get(1) ?: bare).trim().takeIf(::isAddress)
    }

    /** `=?utf-8?q?…?=` auflösen. */
    fun decodeWords(s: String): String = WORD.replace(s.replace(Regex("""\?=\s+=\?"""), "?==?")) { m ->
        val (name, mode, data) = m.destructured
        runCatching {
            val bytes = if (mode.equals("b", ignoreCase = true)) Base64.getMimeDecoder().decode(data) else quotedPrintable(data.replace('_', ' '))
            String(bytes, charset(name))
        }.getOrDefault(m.value)
    }

    private fun charset(name: String): Charset = runCatching { Charset.forName(name.substringBefore('*').trim()) }.getOrDefault(Charsets.UTF_8)

    fun quotedPrintable(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '=') {
                if (s.startsWith("=\r\n", i)) { i += 3; continue }
                if (s.startsWith("=\n", i)) { i += 2; continue }
                val hex = if (i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (hex != null) { out.write(hex); i += 3; continue }
            }
            out.write(c.code); i++
        }
        return out.toByteArray()
    }

    /** Rohe Nachricht (Bytes als Latin-1 gelesen) zerlegen. */
    fun parse(raw: ByteArray): Mail {
        val (headers, body) = split(String(raw, LATIN1))
        // 8-Bit-Kopfzeilen sind in der Praxis UTF-8
        val decoded = headers.mapValues { String(it.value.toByteArray(LATIN1), Charsets.UTF_8) }
        val (plain, html) = text(headers, body, 0)
        return Mail(decoded, (plain ?: html?.let(::stripHtml) ?: "").replace("\r\n", "\n").trim())
    }

    private fun split(message: String): Pair<Map<String, String>, String> {
        val normalized = message.replace("\r\n", "\n")
        val end = normalized.indexOf("\n\n")
        val head = if (end < 0) normalized else normalized.substring(0, end)
        val headers = LinkedHashMap<String, String>()
        head.replace(Regex("\n[ \t]+"), " ").lines().forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) headers.putIfAbsent(line.substring(0, colon).trim().lowercase(), line.substring(colon + 1).trim())
        }
        return headers to (if (end < 0) "" else normalized.substring(end + 2))
    }

    private fun parameter(header: String, name: String): String? =
        Regex("""(?i)\b$name\s*=\s*("([^"]*)"|[^;\s]+)""").find(header)?.let { it.groups[2]?.value ?: it.groupValues[1] }

    /** (text/plain, text/html) eines Teils. */
    private fun text(headers: Map<String, String>, body: String, depth: Int): Pair<String?, String?> {
        val contentType = headers["content-type"] ?: "text/plain"
        val mime = contentType.substringBefore(';').trim().lowercase()
        if (headers["content-disposition"]?.trim()?.startsWith("attachment", ignoreCase = true) == true) return null to null
        if (mime.startsWith("multipart/")) {
            val boundary = parameter(contentType, "boundary") ?: return null to null
            if (depth > 5) return null to null
            var plain: String? = null
            var html: String? = null
            ("\n$body").split("\n--$boundary").drop(1).forEach { part ->
                if (part.startsWith("--")) return@forEach
                val (h, b) = split(part.removePrefix("\n"))
                val (p, x) = text(h, b, depth + 1)
                plain = plain ?: p; html = html ?: x
            }
            return plain to html
        }
        if (mime != "text/plain" && mime != "text/html") return null to null
        val bytes = when (headers["content-transfer-encoding"]?.trim()?.lowercase()) {
            "base64" -> runCatching { Base64.getMimeDecoder().decode(body) }.getOrElse { body.toByteArray(LATIN1) }
            "quoted-printable" -> quotedPrintable(body)
            else -> body.toByteArray(LATIN1)
        }
        val decoded = String(bytes, charset(parameter(contentType, "charset") ?: "utf-8"))
        return if (mime == "text/html") null to decoded else decoded to null
    }

    private fun stripHtml(html: String): String = html.replace(Regex("(?is)<(style|script)[^>]*>.*?</\\1>"), " ")
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>"), "\n").replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")

    private val QUOTE_INTRO = Regex("""^(On .+wrote:|Am .+schrieb.*:|-{3,}\s*(Ursprüngliche Nachricht|Original Message)\s*-{3,})$""")

    /** Zitate früherer Nachrichten und die Signatur weglassen (spart Tokens, führt Altes nicht erneut aus). */
    fun newText(body: String): String {
        val lines = body.lines()
        val end = lines.indexOfFirst { it == "-- " || it == "--" || QUOTE_INTRO.matches(it.trim()) }
        return (if (end < 0) lines else lines.take(end)).filterNot { it.startsWith(">") }.joinToString("\n").trim()
    }

    private fun clean(s: String) = s.replace(Regex("[\r\n\u0000]+"), " ").trim()

    /** Kopfzeilenwert, bei Nicht-ASCII als kodierte Wörter. */
    private fun encodeWord(s: String): String {
        val c = clean(s)
        if (c.all { it.code in 32..126 }) return c
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < c.length) {
            var end = minOf(start + 30, c.length)
            if (end < c.length && c[end - 1].isHighSurrogate()) end--          // Surrogatpaare nicht trennen
            chunks += c.substring(start, end)
            start = end
        }
        return chunks.joinToString("\r\n ") { "=?utf-8?b?" + Base64.getEncoder().encodeToString(it.toByteArray()) + "?=" }
    }

    /** Kopfzeilenwert für HTTP (ntfy-Titel): eine Zeile, Nicht-ASCII als ein kodiertes Wort. */
    fun headerWord(s: String): String = clean(s).let { c ->
        if (c.all { it.code in 32..126 }) c else "=?UTF-8?B?" + Base64.getEncoder().encodeToString(c.toByteArray()) + "?="
    }

    /** Anzeigename vor der Adresse; mit Sonderzeichen in Anführungszeichen. */
    private fun displayName(s: String): String {
        val c = clean(s)
        return if (c.any { it.code !in 32..126 } || c.all { it.isLetterOrDigit() || it in " -_" }) encodeWord(c)
            else "\"" + c.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }

    /** Vollständige Nachricht zum Versenden (CRLF, Text base64, als automatische Antwort gekennzeichnet). */
    fun compose(from: String, to: String, subject: String, text: String, inReplyTo: String?, references: String?,
                fromName: String = app.claudia.core.CloneDisplayName.MAIN): String {
        require(isAddress(from) && isAddress(to)) { tr("Ungültige E-Mail-Adresse") }
        val headers = mutableListOf(
            "Date: " + ZonedDateTime.now().format(DateTimeFormatter.RFC_1123_DATE_TIME),
            "From: ${displayName(fromName)} <$from>", "To: <$to>", "Subject: " + encodeWord(subject),
            "Message-ID: <${UUID.randomUUID()}@${from.substringAfter('@')}>",
            "Auto-Submitted: auto-replied", "X-CLAUDiA: 1",
            "MIME-Version: 1.0", "Content-Type: text/plain; charset=UTF-8", "Content-Transfer-Encoding: base64")
        inReplyTo?.let(::clean)?.takeIf { it.isNotEmpty() }?.let { id ->
            headers += "In-Reply-To: $id"
            // eine Kennung je Zeile: lange Verläufe überschritten sonst die Zeilengrenze (998) und würden abgelehnt
            val chain = references.orEmpty().split(Regex("\\s+")).map(::clean).filter { it.isNotEmpty() }.takeLast(20) + id
            headers += "References: " + chain.joinToString("\r\n ")
        }
        val body = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(text.toByteArray())
        return headers.joinToString("\r\n") + "\r\n\r\n" + body
    }
}
