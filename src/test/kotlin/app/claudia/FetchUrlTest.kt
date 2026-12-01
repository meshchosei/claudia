package app.claudia

import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.tools.FetchUrlTool
import app.claudia.tools.Forbidden
import app.claudia.tools.HtmlText
import app.claudia.tools.UrlGuard
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress

/** `fetch_url`: HTML-Bereinigung, Schutz gegen lokale/private Ziele (auch per DNS und Weiterleitung), Kürzung, Timeout. */
class FetchUrlTest {
    /** Test-DNS: Namen → feste Adressen (nie echtes Netz). */
    private val dns = mapOf(
        "docs.example.org" to "93.184.216.34", "github.com" to "140.82.121.3", "raw.githubusercontent.com" to "185.199.108.133",
        "intranet.example.org" to "192.168.1.20", "rebind.example.org" to "127.0.0.1", "mixed.example.org" to "93.184.216.35,10.0.0.5",
        "v6.example.org" to "2606:2800:220:1:248:1893:25c8:1946")
    private val resolve: (String) -> List<InetAddress> = { h ->
        dns[h]?.split(',')?.map { InetAddress.getByName(it) } ?: if (h.first().isDigit() || ':' in h) listOf(InetAddress.getByName(h)) else throw java.net.UnknownHostException(h)
    }

    private class RecordingHttp(val routes: Map<String, HttpResult>) : Http {
        val calls = mutableListOf<Pair<String, Long>>()
        override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? { calls += url to timeoutMs; return routes[url] }
        override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? = null
    }

    private fun html(body: String, title: String = "Doku") = """<!DOCTYPE html><html><head><title>$title</title><style>p{color:red}</style>
        <script>var secret = "nicht lesen";</script></head><body>$body</body></html>"""

    @Test fun htmlIsCleanedToReadableText() {
        val page = html("""<nav><ul><li><a href="/">Start</a></li><li>Doku</li></ul></nav>
            <h1>Installation &amp; Start</h1><p>Erst <b>bauen</b>,<br>dann&nbsp;starten &ndash; fertig. &#x263A; &#8364;</p>
            <!-- Kommentar --><script type="module">alert(1)</script><noscript>JS aus</noscript>
            <table><tr><th>Option</th><th>Wirkung</th></tr><tr><td>--port</td><td>MCP-Port</td></tr></table>
            <pre><code>./gradlew packageDeb</code></pre><svg><text>Grafik</text></svg>""", title = "CLAUDiA &ndash; Doku")
        val t = HtmlText.toText(page)
        listOf("secret", "alert", "color:red", "Kommentar", "JS aus", "Grafik", "<", ">", "&amp;", "&nbsp;").forEach { assertFalse("„$it“ übrig:\n$t", t.contains(it)) }
        assertTrue(t, t.contains("Installation & Start"))
        assertTrue(t, t.contains("Erst bauen ,\ndann starten – fertig. ☺ €") || t.contains("Erst bauen,\ndann starten – fertig. ☺ €"))
        assertTrue(t, t.lines().contains("- Start") && t.lines().contains("- Doku"))
        assertTrue(t, t.contains("--port | MCP-Port"))
        assertTrue(t, t.contains("./gradlew packageDeb"))
        assertFalse("kein Leerzeilen-Wust", t.contains("\n\n\n"))
        assertEquals("CLAUDiA – Doku", HtmlText.title(page))
    }

    @Test fun localAndPrivateTargetsAreBlocked() {
        listOf("http://127.0.0.1:47920/mcp", "http://localhost:8080/", "http://192.168.178.1/", "http://10.0.0.1/", "http://172.20.0.5/",
            "http://169.254.169.254/latest/meta-data/", "http://[::1]/", "http://[fd00::1]/", "http://[fe80::1]/", "http://[::ffff:127.0.0.1]/",
            "http://100.64.0.1/", "http://0.0.0.0/", "http://router/", "http://nas.local/", "http://intranet.example.org/",
            "http://rebind.example.org/", "http://mixed.example.org/", "file:///etc/passwd", "ftp://docs.example.org/x", "https://user:pw@docs.example.org/",
            "http://gibtsnicht.example.org/").forEach { assertNotNull(it, UrlGuard.check(it, resolve)) }
        assertTrue(UrlGuard.check("http://192.168.178.1/", resolve)!!.contains("192.168.178.1"))
        listOf("https://docs.example.org/guide", "http://93.184.216.34/", "https://github.com/x/y", "https://v6.example.org/").forEach { assertNull(it, UrlGuard.check(it, resolve)) }
    }

    @Test fun fetchesPageWithTimeoutTitleAndCleanText() = runBlocking {
        val http = RecordingHttp(mapOf("https://docs.example.org/guide" to HttpResult(200, html("<h2>Kapitel 1</h2><p>Hallo Welt</p>"), mapOf("content-type" to "text/html; charset=utf-8"))))
        val tool = FetchUrlTool(http, resolve)
        val r = tool.run(JSONObject().put("url", "https://docs.example.org/guide"))
        assertFalse(r.text, r.isError)
        assertTrue(r.text.startsWith("URL: https://docs.example.org/guide · HTTP 200\nTitel: Doku"))
        assertTrue(r.text.contains("Kapitel 1\nHallo Welt"))
        assertFalse(r.text.contains("secret"))
        assertEquals(15_000L, http.calls.single().second)
        // Rückfrage einmal je Host, für die Aufgabe freigebbar; private Ziele gar nicht erst
        val req = tool.confirmation(JSONObject().put("url", "https://docs.example.org/guide"))!!
        assertEquals(setOf("fetch_url:docs.example.org"), req.grants); assertTrue(req.grantable)
        try { tool.confirmation(JSONObject().put("url", "http://192.168.1.1/")); fail("private Adresse erlaubt") } catch (_: Forbidden) {}
    }

    @Test fun redirectsArePrivacyCheckedAndFollowed() = runBlocking {
        val http = RecordingHttp(mapOf(
            "https://docs.example.org/alt" to HttpResult(301, "", mapOf("location" to "/neu")),
            "https://docs.example.org/neu" to HttpResult(200, "Klartext-Doku", mapOf("content-type" to "text/plain")),
            "https://docs.example.org/boese" to HttpResult(302, "", mapOf("location" to "http://127.0.0.1:47920/mcp")),
            "https://docs.example.org/loop" to HttpResult(302, "", mapOf("location" to "https://docs.example.org/loop"))))
        val tool = FetchUrlTool(http, resolve)
        val ok = tool.run(JSONObject().put("url", "https://docs.example.org/alt"))
        assertFalse(ok.text, ok.isError); assertTrue(ok.text.contains("Klartext-Doku")); assertTrue(ok.text.startsWith("URL: https://docs.example.org/neu"))
        val bad = tool.run(JSONObject().put("url", "https://docs.example.org/boese"))
        assertTrue(bad.isError); assertTrue(bad.text, bad.text.contains("gesperrt"))
        assertTrue("lokales Ziel nie angefragt", http.calls.none { it.first.contains("127.0.0.1") })
        assertTrue(tool.run(JSONObject().put("url", "https://docs.example.org/loop")).text.contains("Weiterleitungen"))
    }

    @Test fun clippingGithubRewriteAndNonText() = runBlocking {
        val long = (1..3000).joinToString(" ") { "wort$it" }
        val http = RecordingHttp(mapOf(
            "https://docs.example.org/lang" to HttpResult(200, long, mapOf("content-type" to "text/plain")),
            "https://raw.githubusercontent.com/o/r/main/README.md" to HttpResult(200, "# Projekt", mapOf("content-type" to "text/plain")),
            "https://docs.example.org/bild.png" to HttpResult(200, "\u0089PNG", mapOf("content-type" to "image/png")),
            "https://docs.example.org/fehlt" to HttpResult(404, "nope")))
        val tool = FetchUrlTool(http, resolve)
        val r = tool.run(JSONObject().put("url", "https://docs.example.org/lang").put("maxChars", 1000))
        val body = r.text.substringAfter("\n\n")
        assertTrue(r.text, body.contains("… gekürzt:") && body.contains("von ${long.length} Zeichen"))
        assertTrue("an Wortgrenze", body.substringBefore("\n\n…").split(' ').last().matches(Regex("wort\\d+")))
        assertTrue(body.substringBefore("\n\n…").length <= 1000)
        assertEquals("https://raw.githubusercontent.com/o/r/main/README.md", FetchUrlTool.rewrite("https://github.com/o/r/blob/main/README.md"))
        assertTrue(tool.run(JSONObject().put("url", "https://github.com/o/r/blob/main/README.md")).text.contains("# Projekt"))
        assertTrue(tool.run(JSONObject().put("url", "https://docs.example.org/bild.png")).let { it.isError && it.text.contains("Kein Text") })
        assertTrue(tool.run(JSONObject().put("url", "https://docs.example.org/fehlt")).let { it.isError && it.text.contains("404") })
        // Standard 20000 Zeichen, Grenzen 500..100000
        assertTrue(tool.run(JSONObject().put("url", "https://docs.example.org/lang").put("maxChars", 10)).text.substringAfter("\n\n").substringBefore("\n\n…").length <= 500)
    }

    @Test fun registeredAsReadToolInClaudia() {
        val c = Claudia(app.claudia.core.Config(kotlin.io.path.createTempDirectory().toFile()), FakeHttp(), mcpPort = 0,
            scratchDir = kotlin.io.path.createTempDirectory().toFile(), instancesDir = kotlin.io.path.createTempDirectory().toFile())
        try {
            assertNotNull(c.tools["fetch_url"])
            assertTrue(c.systemPrompt().contains("fetch_url"))
        } finally { c.shutdown() }
    }
}
