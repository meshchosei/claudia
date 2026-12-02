package app.claudia.tools

import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.i18n.tr
import org.json.JSONObject
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Schutz vor Abrufen ins eigene Netz (SSRF): nur http/https, keine Zugangsdaten in der URL, und **jede** Adresse, zu der
 * der Host auflöst, muss öffentlich sein – kein Loopback (127.0.0.0/8, ::1), keine privaten Netze (10/8, 172.16/12,
 * 192.168/16, fc00::/7), kein Link-Local (169.254/16 inkl. Cloud-Metadaten, fe80::/10), kein CGNAT (100.64/10),
 * kein 0.0.0.0/Multicast. Weiterleitungen werden einzeln erneut geprüft.
 */
object UrlGuard {
    /** null = erlaubt, sonst Grund. [resolve] ist für Tests austauschbar. */
    fun check(url: String, resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): String? {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return "ungültige URL"
        if (u.scheme?.lowercase() !in setOf("http", "https")) return "nur http:// und https:// erlaubt"
        val host = u.host?.trim('[', ']')?.lowercase()?.takeIf { it.isNotEmpty() } ?: return "URL ohne Host"
        if (!u.rawUserInfo.isNullOrEmpty()) return "keine Zugangsdaten in der URL"
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan") || '.' !in host && ':' !in host)
            return "lokaler Hostname ($host) – nur öffentliche Adressen"
        val addrs = runCatching { resolve(host) }.getOrElse { return "Host nicht gefunden: $host" }
        if (addrs.isEmpty()) return "Host nicht gefunden: $host"
        addrs.firstOrNull { !public(it) }?.let { return "lokale/private Adresse ${it.hostAddress} – nur öffentliche Adressen" }
        return null
    }

    fun public(a: InetAddress): Boolean {
        if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
        val b = a.address
        if (a is Inet4Address) {
            val o0 = b[0].toInt() and 0xff; val o1 = b[1].toInt() and 0xff
            if (o0 == 0 || o0 == 127 || o0 == 10 || o0 >= 224) return false
            if (o0 == 100 && o1 in 64..127) return false                 // CGNAT
            if (o0 == 169 && o1 == 254) return false
            if (o0 == 172 && o1 in 16..31) return false
            if (o0 == 192 && o1 == 168) return false
            if (o0 == 192 && o1 == 0 && (b[2].toInt() and 0xff) == 0) return false
            if (o0 == 198 && (o1 == 18 || o1 == 19)) return false        // Benchmark-Netz
        }
        if (a is Inet6Address) {
            val first = b[0].toInt() and 0xff
            if (first and 0xfe == 0xfc) return false                      // fc00::/7 (Unique Local)
            if (first == 0xfe && (b[1].toInt() and 0xc0) == 0x80) return false
            // IPv4-gemappt (::ffff:a.b.c.d) und IPv4-kompatibel (::a.b.c.d) → IPv4-Regeln
            if (b.take(10).all { it.toInt() == 0 } && (((b[10].toInt() and 0xff) == 0xff && (b[11].toInt() and 0xff) == 0xff) || (b[10].toInt() == 0 && b[11].toInt() == 0)))
                return public(InetAddress.getByAddress(b.copyOfRange(12, 16)))
            // NAT64 (64:ff9b::/96, 64:ff9b:1::/48) – eingebettete IPv4 z. B. 169.254.169.254 (Cloud-Metadaten)
            if ((b[0].toInt() and 0xff) == 0x00 && (b[1].toInt() and 0xff) == 0x64 && (b[2].toInt() and 0xff) == 0xff && (b[3].toInt() and 0xff) == 0x9b)
                return public(InetAddress.getByAddress(b.copyOfRange(12, 16)))
            // 6to4 (2002::/16): IPv4 in Byte 2–5
            if ((b[0].toInt() and 0xff) == 0x20 && (b[1].toInt() and 0xff) == 0x02) return public(InetAddress.getByAddress(b.copyOfRange(2, 6)))
            if ((b[0].toInt() and 0xff) == 0xfe && (b[1].toInt() and 0xc0) == 0xc0) return false        // fec0::/10 (Site-Local, veraltet)
        }
        return true
    }
}

/** HTML → Lesetext: Skripte, Styles, Navigation-Rauschen raus, Blöcke als Zeilen, Entities dekodiert, Leerraum gestrafft. */
object HtmlText {
    private val DROP = Regex("""(?is)<(script|style|noscript|svg|template|iframe|object|canvas|head)\b[^>]*>.*?</\1\s*>""")
    private val COMMENT = Regex("""(?s)<!--.*?-->""")
    private val BLOCK = Regex("""(?i)</?(p|div|section|article|main|header|footer|nav|aside|h[1-6]|ul|ol|table|tr|blockquote|pre|form|figure|figcaption|dl|dt|dd|hr)\b[^>]*>""")
    private val BR = Regex("""(?i)<br\s*/?>""")
    private val LI = Regex("""(?i)<li\b[^>]*>""")
    private val CELL = Regex("""(?i)</t[dh]\s*>""")
    private val TAG = Regex("""(?s)<[^>]+>""")
    private val TITLE = Regex("""(?is)<title\b[^>]*>(.*?)</title\s*>""")
    private val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–", "mdash" to "—",
        "hellip" to "…", "laquo" to "«", "raquo" to "»", "bdquo" to "„", "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’", "copy" to "©",
        "reg" to "®", "trade" to "™", "euro" to "€", "auml" to "ä", "ouml" to "ö", "uuml" to "ü", "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß", "middot" to "·")

    fun title(html: String): String? = TITLE.find(html)?.groupValues?.get(1)?.let { decode(TAG.replace(it, "")).replace(Regex("\\s+"), " ").trim() }?.ifEmpty { null }

    fun decode(s: String): String = Regex("""&(#x[0-9a-fA-F]+|#\d+|[A-Za-z]+);""").replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.drop(2).toIntOrNull(16)?.let { cp -> runCatching { String(Character.toChars(cp)) }.getOrNull() } ?: m.value
            e.startsWith("#") -> e.drop(1).toIntOrNull()?.let { cp -> runCatching { String(Character.toChars(cp)) }.getOrNull() } ?: m.value
            else -> ENTITIES[e] ?: m.value
        }
    }

    fun toText(html: String): String {
        var s = COMMENT.replace(html, " ")
        s = DROP.replace(s, " ")
        s = BR.replace(s, "\n"); s = LI.replace(s, "\n- "); s = CELL.replace(s, " | "); s = BLOCK.replace(s, "\n")
        s = decode(TAG.replace(s, " "))
        return s.lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }.filter { it.isNotEmpty() && it != "|" && it != "-" }
            .joinToString("\n").replace(Regex("\n{3,}"), "\n\n")
    }
}

/**
 * `fetch_url(url, maxChars?)`: liest eine öffentliche HTTP/HTTPS-Seite (Dokus, Links, GitHub) als reinen Text.
 * Timeout 15 s, bis zu 5 Weiterleitungen (jede geprüft), HTML bereinigt, sauber gekürzt. Private/lokale Ziele sind gesperrt.
 * Rückfrage einmal je Host (für die Aufgabe freigebbar) – die URL selbst könnte sonst Daten nach außen tragen.
 */
class FetchUrlTool(private val http: Http, private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
                   /** „Im Nutzerverzeichnis automatisch erlauben“: öffentliche Seiten ohne Dialog lesen (Sperre lokaler/privater Adressen bleibt). */
                   private val autoAllow: () -> Boolean = { false }) : Tool {
    override val name = NAME
    override val description = "Ruft eine öffentliche Web-Seite (http/https) ab und liefert den reinen Lesetext ohne HTML/Skripte – für Dokumentationen, " +
        "Links und GitHub-Seiten (github.com/…/blob/… wird als Rohdatei gelesen). Lokale/private Adressen sind gesperrt. maxChars: Länge des Texts (Standard 20000)."
    override val parameters = params("url" to str("http(s)-Adresse"), "maxChars" to int("Höchstens so viele Zeichen Text (500–100000, Standard 20000)"), required = listOf("url"))

    override fun confirmation(args: JSONObject): ConfirmRequest? {
        val url = rewrite(args.optString("url").trim())
        UrlGuard.check(url, resolve)?.let { throw Forbidden(tr("fetch_url gesperrt: {0}", it)) }
        if (autoAllow()) return null
        val host = URI(url).host.lowercase()
        return ConfirmRequest(name, tr("Web-Seite abrufen: {0}", url), tr("Nur lesen (GET, 15 s Timeout). Freigabe gilt für {0}.", host), grants = setOf("fetch_url:$host"))
    }

    override suspend fun run(args: JSONObject): ToolOutput = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val max = args.optInt("maxChars", DEFAULT_MAX).coerceIn(500, 100_000)
        var url = rewrite(args.optString("url").trim())
        var r: HttpResult? = null
        for (hop in 0..MAX_REDIRECTS) {
            UrlGuard.check(url, resolve)?.let { return@withContext ToolOutput("fetch_url gesperrt: $it ($url)", isError = true) }
            r = http.get(url, mapOf("User-Agent" to USER_AGENT, "Accept" to "text/html,text/plain,text/markdown,application/json;q=0.9,*/*;q=0.5"), TIMEOUT_MS)
                ?: return@withContext ToolOutput("Keine Antwort von $url (Timeout ${TIMEOUT_MS / 1000} s oder keine Verbindung)", isError = true)
            val loc = r.headers["location"]
            if (r.status in 300..399 && loc != null) {
                if (hop == MAX_REDIRECTS) return@withContext ToolOutput("Zu viele Weiterleitungen (> $MAX_REDIRECTS) ab $url", isError = true)
                url = runCatching { URI(url).resolve(loc.trim()).toString() }.getOrElse { return@withContext ToolOutput("Ungültige Weiterleitung: $loc", isError = true) }
                continue
            }
            break
        }
        val res = r!!
        if (res.status !in 200..299) return@withContext ToolOutput("HTTP ${res.status} bei $url", isError = true)
        val type = res.headers["content-type"]?.lowercase().orEmpty()
        val textual = type.isEmpty() || type.startsWith("text/") || "json" in type || "xml" in type || "markdown" in type || "javascript" in type
        if (!textual) return@withContext ToolOutput("Kein Text ($type) – fetch_url liest nur Web-Seiten und Textdateien", isError = true)
        val html = "html" in type || (type.isEmpty() && Regex("""(?i)<(html|body|!doctype html)""").containsMatchIn(res.body.take(2000)))
        val title = if (html) HtmlText.title(res.body) else null
        val text = if (html) HtmlText.toText(res.body) else res.body.trim()
        ToolOutput(render(url, res.status, title, text, max))
    }

    companion object {
        const val NAME = "fetch_url"
        const val TIMEOUT_MS = 15_000L
        const val DEFAULT_MAX = 20_000
        const val MAX_REDIRECTS = 5
        const val USER_AGENT = "CLAUDiA-fetch_url/" + app.claudia.AppVersion.NAME

        /** github.com/<o>/<r>/blob/<ref>/<pfad> → Rohdatei (statt der schweren HTML-Ansicht). */
        fun rewrite(url: String): String = Regex("""^https://github\.com/([^/]+)/([^/]+)/blob/(.+)$""").find(url)
            ?.let { m -> "https://raw.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2]}/${m.groupValues[3]}" } ?: url

        /** Kopf (URL, Status, Titel) + Text, an einer Zeilen- bzw. Wortgrenze auf [max] Zeichen gekürzt. */
        fun render(url: String, status: Int, title: String?, text: String, max: Int): String {
            val cut = if (text.length <= max) text else {
                val hard = text.take(max)
                val at = maxOf(hard.lastIndexOf('\n'), hard.lastIndexOf(' ')).takeIf { it > max * 0.8 } ?: max
                hard.take(at).trimEnd() + "\n\n… gekürzt: ${at} von ${text.length} Zeichen – für mehr maxChars erhöhen."
            }
            return "URL: $url · HTTP $status" + (title?.let { "\nTitel: $it" } ?: "") + "\n\n" + cut
        }
    }
}
