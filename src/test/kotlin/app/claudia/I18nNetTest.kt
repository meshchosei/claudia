package app.claudia

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.i18n.tr
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.Tier
import app.claudia.mcp.McpClient
import app.claudia.mcp.McpServer
import app.claudia.peer.LanAnnounce
import app.claudia.peer.LanDiscovery
import app.claudia.peer.LanPacket
import app.claudia.peer.PeerKind
import app.claudia.peer.RemoteInstance
import app.claudia.peer.RemoteStore
import app.claudia.peer.Team
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.LANG_GAP
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.abs

/** Sprachumschaltung DE ↔ EN, UDP-LAN-Discovery (Paketformat, Team-Secret) und Remote-Klonen über IP/Port + Token. */
class I18nNetTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() }; I18n.lang = Lang.DE }

    private fun claudia(reply: String = "ok", lan: Boolean = false, secret: String? = null) =
        Claudia(Config(tmp.newFolder()).also { it.lanMode = lan; it.teamSecret = secret }, JdkHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply(reply, emptyList())
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
            instancesDir = tmp.newFolder()).also { apps += it; it.setWorkspace(tmp.newFolder()); it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")) }

    // ------------------------------------------------------------------ Sprache

    @Test fun languageDetectionAndPersistence() {
        assertEquals(Lang.DE, Lang.resolve(null, Locale.GERMANY))
        assertEquals(Lang.DE, Lang.resolve(null, Locale("de", "AT")))
        assertEquals(Lang.EN, Lang.resolve(null, Locale.US))
        assertEquals(Lang.EN, Lang.resolve(null, Locale.FRENCH))
        assertEquals(Lang.EN, Lang.resolve("en", Locale.GERMANY))          // gespeicherte Wahl gewinnt
        assertEquals(Lang.DE, Lang.resolve("de", Locale.US))
        val c = claudia()
        assertNull(c.config.language)
        c.setLanguage(Lang.EN)
        assertEquals(Lang.EN, I18n.lang)
        assertEquals("en", Config(c.config.dir).language)                   // dauerhaft
        assertEquals("Send", tr("Senden")); assertEquals("WORKSPACE", tr("ARBEITSORDNER"))
        assertEquals("3 changed file(s)", tr("{0} geänderte Datei(en)", 3))
        c.setLanguage(Lang.DE)
        assertEquals("Senden", tr("Senden")); assertEquals("3 geänderte Datei(en)", tr("{0} geänderte Datei(en)", 3))
        assertEquals("unbekannt bleibt", tr("unbekannt bleibt"))
    }

    /** Jeder `tr("…")`-Schlüssel im Quelltext (und jeder dynamische Schlüssel wie Kartentitel) hat eine englische Fassung. */
    @Test fun translationTableIsComplete() {
        val keys = mutableSetOf<String>()
        File("src/main/kotlin").walkTopDown().filter { it.extension == "kt" }.forEach { f ->
            Regex("""\btr\("((?:[^"\\$]|\\.)*)"""").findAll(f.readText()).forEach { m ->
                keys += m.groupValues[1].replace("\\n", "\n").replace("\\\"", "\"")
            }
        }
        assertTrue("zu wenige Schlüssel gefunden: ${keys.size}", keys.size > 120)
        keys += listOf("EXTERNE HINWEISE", "ARBEITSORDNER", "MCP-SERVER (EXTERN)", "MCP-SERVER (EINGEHEND)", "MODELL-ERKENNUNG", "CLAUDiA-KLONE",
            app.claudia.ui.COPY_ALL, app.claudia.ui.CLEAR_CHAT, app.claudia.ui.COPY_ONE, app.claudia.ui.COPIED, app.claudia.ui.CHAT_SUBLINE, app.claudia.ui.INPUT_HINT,
            app.claudia.ui.DISCLAIMER_ACCEPT, Banner.DISCLAIMER, app.claudia.ui.CLONE_NAME, app.claudia.ui.CLONE_BUILD, app.claudia.ui.CLONE_DEB, "Baue …", "Pro Zielrechner: maximal ein abgesicherter Headless-Klon", "Pro Zielrechner ist maximal ein abgesicherter Headless-Klon zulässig – beim Installieren eines neuen Klon-Pakets wird ein älterer Klon auf demselben System automatisch abgelöst. Für mehrere parallele Instanzen auf einem Rechner bitte weitere Instanzen der Vollversion verwenden.", app.claudia.ui.REMOTE_HOST, app.claudia.ui.REMOTE_PORT, app.claudia.ui.ADD_REMOTE_TOGGLE, app.claudia.ui.BUILD_CLONE_TOGGLE, "Klon beenden", "Wirklich beenden?", "Logs laden", app.claudia.ui.CONTROL_REVOKE, app.claudia.MOTHER_ONLY, app.claudia.OUTDATED_CLONE, "Schwester", "Prüfe …", "Server (SSH-Tunnel 47950+)", "Lokal (direkt 47930+)", "ABGESICHERTER HEADLESS-KLON", "Dienst", "System", "Hell", "Dunkel", "fertig", "abgebrochen", "fehlgeschlagen", "Konfiguration", Provider.OLLAMA.label, Provider.LMSTUDIO.label) +
            Tier.values().map { it.title } + app.claudia.peer.CloneBuild.Expiry.entries.map { it.label } + app.claudia.ui.AdminTab.entries.map { it.label }
        val missing = keys.filter { it !in I18n.EN }
        assertTrue("ohne Übersetzung: $missing", missing.isEmpty())
        // Pflicht-Beispiele aus der Vorgabe
        I18n.lang = Lang.EN
        assertEquals("MCP SERVERS (EXTERNAL)", tr("MCP-SERVER (EXTERN)")); assertEquals("MODEL DISCOVERY", tr("MODELL-ERKENNUNG"))
        assertEquals("CLAUDIA CLONES", tr("CLAUDiA-KLONE")); assertEquals("↻ Models", tr("↻ Modelle"))
        assertTrue(tr(Banner.DISCLAIMER).startsWith("Use at your own risk."))
    }

    /** Flaggen rechts neben den Design-Icons (gleiche Zeile, 18 dp Abstand); Klick schaltet die ganze Oberfläche um. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun flagsSwitchTheWholeUi() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        runBlocking { c.discoverModels() }                                   // MODELL-ERKENNUNG erscheint erst nach einer Suche
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithText("GESPRÄCH").assertExists(); onNodeWithText("Senden").assertExists(); onNodeWithText("ARBEITSORDNER").assertExists()
        onNodeWithContentDescription("Sprache: Deutsch").assertIsSelected()
        onNodeWithContentDescription("Sprache: English").assertIsNotSelected()
        val dark = onNodeWithContentDescription("Design: Dunkel").getBoundsInRoot()
        val de = onNodeWithContentDescription("Sprache: Deutsch").getBoundsInRoot()
        val en = onNodeWithContentDescription("Sprache: English").getBoundsInRoot()
        val bar = onNodeWithContentDescription("Palette Bauhaus").getBoundsInRoot()
        assertTrue("gleiche Zeile", abs((de.top - dark.top).value) < 4f && abs((en.top - dark.top).value) < 4f)
        assertTrue("rechts daneben mit Abstand: ${de.left - dark.right}", de.left - dark.right >= LANG_GAP && en.left > de.right - 1.dp)
        assertTrue("Palettenbalken darunter", bar.top >= de.bottom - 1.dp)
        onNodeWithContentDescription("Sprache: English").performClick()
        waitForIdle()
        listOf("CONVERSATION", "Send", "WORKSPACE", "MCP SERVERS", "CLAUDIA CLONES").forEach { onNodeWithText(it, substring = true, useUnmergedTree = true).assertExists() }
        onNodeWithText("GESPRÄCH").assertDoesNotExist()
        onNodeWithContentDescription("Theme: Dark").assertExists()
        onNodeWithContentDescription("Sprache: English").assertIsSelected()
        assertEquals("en", c.config.language)
        onNodeWithContentDescription("Sprache: Deutsch").performClick()
        waitForIdle()
        onNodeWithText("GESPRÄCH").assertExists()
        assertEquals("de", c.config.language)
    }

    // ------------------------------------------------------------------ UDP-Paketformat & Team-Secret

    @Test fun lanPacketFormatNeverContainsTokens() {
        val team = Team("geheimes-team-passwort")
        val token = Config(tmp.newFolder()).mcpToken
        val a = LanAnnounce("cabc123", "werkstatt", 47921, "qwen2.5-coder:7b", "ready", 1_800_000_000_000)
        val bytes = LanPacket.encode(a, team)
        val text = String(bytes)
        val o = JSONObject(text)
        assertEquals(setOf("magic", "id", "host", "port", "model", "status", "ts", "team"), o.keySet())
        assertEquals("claudia-lan/1", o.getString("magic"))
        assertFalse("kein Team-Token", text.contains(team.token))
        assertFalse("kein Secret", text.contains("geheimes-team-passwort"))
        assertFalse("kein MCP-Token", text.contains(token))
        assertEquals(32, o.getString("team").length)
        assertTrue(bytes.size <= LanPacket.MAX_BYTES)
        assertEquals(a.copy(team = o.getString("team")), LanPacket.decode(bytes))
        // ohne Team: kein Nachweis
        assertFalse(JSONObject(String(LanPacket.encode(a, null))).has("team"))
        // Unsinn wird verworfen
        assertNull(LanPacket.decode("kein json".toByteArray()))
        assertNull(LanPacket.decode(text.replace("claudia-lan/1", "andere/1").toByteArray()))
        assertNull(LanPacket.decode(JSONObject(text).put("id", "../böse").toString().toByteArray()))
        assertNull(LanPacket.decode(JSONObject(text).put("port", 70000).toString().toByteArray()))
        assertNull(LanPacket.decode(JSONObject(text).put("status", "evil").toString().toByteArray()))
        assertNull(LanPacket.decode(ByteArray(LanPacket.MAX_BYTES + 1) { 'x'.code.toByte() }))
        assertEquals("?", LanPacket.decode(JSONObject(text).put("host", "x y<script>").toString().toByteArray())!!.host)
    }

    @Test fun teamSecretVerification() {
        val t1 = Team("geheimes-team-passwort"); val t1b = Team("geheimes-team-passwort"); val t2 = Team("anderes-passwort")
        assertEquals("gleiches Secret → gleiches Token", t1.token, t1b.token)
        assertNotEquals(t1.token, t2.token)
        assertEquals(64, t1.token.length)
        assertNull(Team.of("kurz")); assertNull(Team.of(null))
        assertTrue(runCatching { Team("1234567") }.isFailure)
        val now = 1_800_000_000_000
        val a = LanPacket.decode(LanPacket.encode(LanAnnounce("cabc123", "h", 47920, null, "ready", now), t1))!!
        assertTrue(LanPacket.sameTeam(a, t1b, now + 5_000))
        assertFalse("anderes Secret", LanPacket.sameTeam(a, t2, now))
        assertFalse("kein eigenes Secret", LanPacket.sameTeam(a, null, now))
        assertFalse("zu alt (Wiederholung)", LanPacket.sameTeam(a, t1, now + LanPacket.MAX_SKEW_MS + 1))
        assertFalse("Port verfälscht", LanPacket.sameTeam(a.copy(port = 47921), t1, now))
        assertFalse("ohne Nachweis", LanPacket.sameTeam(a.copy(team = null), t1, now))
    }

    @Test fun lanDiscoveryReceivesOverUdpAndIgnoresItself() = runBlocking {
        val loopback = InetAddress.getByName("127.0.0.1")
        val team = Team("geheimes-team-passwort")
        val clock = AtomicLong(System.currentTimeMillis())
        val t = clock.get()
        // Port 0: das System vergibt den Port beim Binden – nichts kann ihn vorher wegschnappen
        val d = LanDiscovery("cself1", { null }, { team }, port = 0, ttlMs = 30_000, now = clock::get, bindAddress = loopback)
        d.start()
        try {
            assertTrue(d.error ?: "", d.running)
            assertTrue("Empfänger läuft", d.awaitReceiving(10_000))
            val port = d.localPort
            assertTrue("Port $port", port > 0)
            DatagramSocket(0, loopback).use { s ->
                fun send(a: LanAnnounce, tm: Team?) { val b = LanPacket.encode(a, tm); s.send(DatagramPacket(b, b.size, loopback, port)) }
                send(LanAnnounce("cself1", "ich", 47920, null, "ready", t), team)            // eigenes Paket
                send(LanAnnounce("cpeer01", "werkstatt", 47921, "m", "ready", t), team)      // Team
                send(LanAnnounce("cfremd1", "laptop", 47922, null, "busy", t), Team("anderes-passwort"))
            }
            // Reihenfolge bleibt auf Loopback erhalten: sind beide anderen da, ist auch das eigene Paket schon verarbeitet
            val found = withTimeoutOrNull(10_000) { d.found.first { it.size >= 2 } }
            val f = (found ?: d.found.value).associateBy { it.id }
            assertEquals(setOf("cpeer01", "cfremd1"), f.keys)
            assertTrue(f.getValue("cpeer01").sameTeam); assertFalse(f.getValue("cfremd1").sameTeam)
            assertEquals("127.0.0.1", f.getValue("cpeer01").address)
            assertEquals("http://127.0.0.1:47921/mcp", f.getValue("cpeer01").url)
            clock.addAndGet(31_000); d.prune()
            assertTrue("verfallen", d.found.value.isEmpty())
        } finally { d.stop() }
    }

    /** Aufräumen (Sende-Thread) und Empfang laufen gleichzeitig: kein gerade empfangener Eintrag darf verloren gehen. */
    @Test fun lanDiscoveryKeepsPeersWhilePruningConcurrently() {
        val d = LanDiscovery("cself1", { null }, { null }, ttlMs = 600_000)
        val done = AtomicBoolean(false)
        val pruner = thread { while (!done.get()) d.prune() }
        val ids = (1..500).map { "cpeer-$it" }
        try {
            ids.forEach { id ->
                val b = LanPacket.encode(LanAnnounce(id, "h", 47920, null, "ready", System.currentTimeMillis()), null)
                assertTrue(d.receive(b, b.size, InetAddress.getLoopbackAddress()))
            }
        } finally { done.set(true); pruner.join() }
        assertEquals(ids.toSet(), d.found.value.map { it.id }.toSet())
    }

    /** Gleiches Team-Secret → automatische Kopplung über das Team-Token; anderes Secret → keine Kopplung. */
    @Test fun sameTeamPairsAutomaticallyAndDelegates() = runBlocking {
        val a = claudia(reply = "Ergebnis von A", lan = true, secret = "geheimes-team-passwort")
        val b = claudia(secret = "geheimes-team-passwort")
        val stranger = claudia(secret = "anderes-passwort")
        assertTrue(a.startServer())
        assertTrue("LAN-Modus bindet alle Schnittstellen", a.server.boundLan)
        assertNotEquals(a.config.mcpToken, b.config.mcpToken)
        val ann = LanAnnounce(a.instances.selfId, "rechner-a", a.server.actualPort, "qwen2.5-coder:7b", "ready", System.currentTimeMillis())
        val packet = LanPacket.encode(ann, a.team())
        assertTrue(b.lan.receive(packet, packet.size, InetAddress.getLoopbackAddress()))
        assertTrue(stranger.lan.receive(packet, packet.size, InetAddress.getLoopbackAddress()))
        val peer = b.peers.refresh().single()
        assertEquals(a.instances.selfId, peer.id); assertEquals(PeerKind.LAN, peer.kind); assertEquals("rechner-a", peer.label)
        assertTrue("fremdes Team koppelt nicht", stranger.peers.refresh().isEmpty())
        assertFalse(stranger.lan.found.value.single().sameTeam)
        // Team-Token öffnet A, ein fremdes nicht
        assertTrue(McpClient(JdkHttp(), "a", a.server.url) { b.team()!!.token }.listTools().isNotEmpty())
        try { McpClient(JdkHttp(), "a", a.server.url) { stranger.team()!!.token }.listTools(); fail() } catch (e: McpClient.McpError) { assertTrue(e.unauthorized) }
        // Arbeitsteilung über die LAN-Kopplung
        val out = b.tools["delegate_task"]!!.run(JSONObject().put("task", "Teil für A").put("wait_seconds", 20))
        assertFalse(out.text, out.isError); assertTrue(out.text, out.text.contains("Ergebnis von A"))
        // Status: LAN-Modus in get_claudia_status
        assertTrue(a.statusJson().getBoolean("lan_mode")); assertFalse(b.statusJson().getBoolean("lan_mode"))
    }

    // ------------------------------------------------------------------ Remote-Klonen (IP/Domain : Port + Token)

    @Test fun remoteInstanceValidationAndStore() {
        val tok = "0123456789abcdef0123"
        assertEquals("http://192.168.1.20:47920/mcp", RemoteInstance.of("192.168.1.20", 47920, tok).url)
        assertEquals("http://claudia.example.org:8443/mcp", RemoteInstance.of(" claudia.example.org ", 8443, tok).url)
        assertEquals("http://[fe80::1]:47920/mcp", RemoteInstance.of("fe80::1", 47920, tok).url)
        val https = RemoteInstance.of("https://claudia.example.org/proxy", 443, tok)
        assertEquals("https://claudia.example.org/proxy/mcp", https.url); assertTrue(https.encrypted)
        assertFalse(RemoteInstance.of("10.0.0.2", 47920, tok).encrypted)
        listOf(Triple("", 47920, tok), Triple("host name", 47920, tok), Triple("a/b", 47920, tok), Triple("h@x.org", 1, tok),
            Triple("10.0.0.2", 0, tok), Triple("10.0.0.2", 70000, tok), Triple("10.0.0.2", 47920, "kurz"), Triple("10.0.0.2", 47920, "mit leer zeichen 12345")).forEach { (h, p, t) ->
            assertTrue("$h:$p", runCatching { RemoteInstance.of(h, p, t) }.isFailure)
        }
        val f = File(tmp.newFolder(), "remotes.json")
        val s = RemoteStore(f)
        s.add(RemoteInstance.of("10.0.0.2", 47920, tok, "Werkstatt"))
        s.add(RemoteInstance.of("10.0.0.2", 47920, tok + "x", "Werkstatt neu"))        // gleiche Adresse → ersetzt
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        val again = RemoteStore(f).list.value.single()
        assertEquals("Werkstatt neu", again.name); assertEquals(tok + "x", again.token)
        s.remove(again.url)
        assertTrue(RemoteStore(f).list.value.isEmpty())
    }

    @Test fun remoteInstanceTestAddDelegateRemove() = runBlocking {
        val a = claudia(reply = "Antwort aus der Ferne")
        val b = claudia()
        assertTrue(a.startServer())
        val r = RemoteInstance.of("127.0.0.1", a.server.actualPort, a.config.mcpToken, "Server A")
        val p = b.testRemote(r).getOrThrow()
        assertEquals(a.instances.selfId, p.id); assertEquals(PeerKind.REMOTE, p.kind); assertTrue(p.ready)
        val wrong = b.testRemote(RemoteInstance.of("127.0.0.1", a.server.actualPort, "f".repeat(48)))
        assertTrue(wrong.isFailure); assertTrue(wrong.exceptionOrNull()!!.message!!, wrong.exceptionOrNull()!!.message!!.contains("Zugriff verweigert"))
        assertTrue(b.testRemote(RemoteInstance.of("127.0.0.1", DatagramSocket(0).use { it.localPort }, a.config.mcpToken)).isFailure)
        b.addRemote(r)
        assertEquals(listOf(r.url), RemoteStore(File(b.config.dir, "remotes.json")).list.value.map { it.url })     // dauerhaft
        val peer = b.peers.refresh().single()
        assertEquals(PeerKind.REMOTE, peer.kind); assertEquals("Server A", peer.label); assertEquals(r.url, peer.url)
        assertTrue(b.systemPrompt().contains(a.instances.selfId))
        val out = b.tools["delegate_task"]!!.run(JSONObject().put("task", "Bitte rechnen").put("instance", a.instances.selfId).put("wait_seconds", 20))
        assertFalse(out.text, out.isError); assertTrue(out.text, out.text.contains("Antwort aus der Ferne"))
        b.removeRemote(r)
        assertTrue(b.peers.refresh().isEmpty())
    }

    // ------------------------------------------------------------------ Server: Team-Token, Sperre gegen Token-Raten, LAN-Bindung

    @Test fun serverAcceptsTeamTokenAndLocksOutGuessers() {
        val tok = Config(tmp.newFolder()).mcpToken
        val team = Team("geheimes-team-passwort")
        val s = McpServer({ tok }, { emptyList() }, port = 0, extraTokens = { listOf(team.token) })
        s.start()
        try {
            val http = JdkHttp()
            val init = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}"""
            fun post(t: String) = http.post(s.url, init, mapOf("Authorization" to "Bearer $t"))!!.status
            assertEquals(200, post(tok)); assertEquals(200, post(team.token))
            assertFalse(s.boundLan)
            repeat(McpServer.MAX_FAILURES) { assertEquals(401, post("x".repeat(48))) }
            assertEquals("gesperrt – auch mit richtigem Token", 429, post(tok))
        } finally { s.stop() }
        val lan = McpServer({ tok }, { emptyList() }, port = 0, lan = { true })
        lan.start()
        try { assertTrue(lan.boundLan) } finally { lan.stop() }
        assertFalse("zu kurze Tokens gelten nie", McpServer.authorized("Bearer t", "t"))
    }
}
