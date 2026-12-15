package app.claudia

import app.claudia.channel.CloneChannelAdmin
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpClient
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.peer.CloneList
import app.claudia.peer.RemoteInstance
import app.claudia.ui.ADMIN_TAB
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.DIAG_AUTO_REPLY
import app.claudia.ui.DIAG_CHANNEL
import app.claudia.ui.DIAG_LLM
import app.claudia.ui.DIAG_PAUSE
import app.claudia.ui.DIAG_REFRESH
import app.claudia.ui.DIAG_TEST
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** `get_clone_status` und `update_clone_config`: Live-Diagnose und Live-Umschalten der Kanäle eines Klons über MCP. */
class CloneDiagnosisTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val closeables = mutableListOf<AutoCloseable>()

    @Before fun german() { I18n.lang = Lang.DE }
    @After fun tearDown() {
        apps.forEach { runCatching { it.shutdown() } }
        closeables.forEach { runCatching { it.close() } }
    }

    private fun until(what: String, ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { check(System.currentTimeMillis() < end) { "Zeitüberschreitung: $what" }; Thread.sleep(20) }
    }

    private fun config(vararg values: Pair<String, String>) = Config(tmp.newFolder()).apply { update(values.toMap()) }

    private fun ntfyConfig(ntfy: MockNtfy, vararg more: Pair<String, String>) = config("channel.ntfy.enabled" to "true", "channel.ntfy.server_url" to ntfy.url,
        "channel.ntfy.topic" to "thema-test", "channel.ntfy.token" to "tk_test", *more)

    /** Klon ohne Oberfläche (headless), MCP-Server läuft. */
    private fun clone(config: Config, lock: SecureLock = SecureLock.NONE): Claudia {
        val home = tmp.newFolder()
        val c = Claudia(config, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, autoFollowUp = false, gui = false, lock = lock)
        apps += c
        c.start()
        if (!c.server.running) assertTrue(c.startServer())
        return c
    }

    private fun call(c: Claudia, tool: String, args: JSONObject = JSONObject()): Pair<JSONObject, Boolean> {
        val (text, err) = McpClient(JdkHttp(), "t", c.server.url) { c.lock.secret ?: c.config.mcpToken }.callTool(tool, args)
        return runCatching { JSONObject(text) }.getOrElse { JSONObject().put("error", text) } to err
    }

    private fun status(c: Claudia) = call(c, CloneChannelAdmin.GET_STATUS).also { assertFalse(it.first.toString(), it.second) }.first
    private fun ntfyOf(c: Claudia) = status(c).getJSONObject("channels").getJSONObject("ntfy")
    private fun update(c: Claudia, changes: JSONObject) = call(c, CloneChannelAdmin.UPDATE_CONFIG, JSONObject().put("changes", changes))
    private fun waitConnected(c: Claudia) = until("ntfy verbunden") { ntfyOf(c).getString("state") == "connected" }

    @Test fun statusShowsChannelTargetAutoReplyConnectionAndLog() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = clone(ntfyConfig(ntfy, "channel.ntfy.auto_reply" to "true", "channel.ntfy.token_saver" to "false"))
        waitConnected(c)
        val s = status(c)
        assertEquals(AppVersion.NAME, s.getString("version"))
        assertTrue(s.isNull("expiresAt")); assertEquals("unbegrenzt", s.getString("remaining"))
        val n = s.getJSONObject("channels").getJSONObject("ntfy")
        assertTrue(n.getBoolean("enabled")); assertTrue(n.getBoolean("autoReplyWithAi")); assertFalse(n.getBoolean("tokenSaverMode"))
        assertEquals("thema-test", n.getString("topic")); assertEquals("verbunden", n.getString("connection"))
        val log = n.getJSONArray("log").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertTrue(log.toString(), log.any { "Kanal gestartet" in it && "Auto-Antwort an" in it })
        assertTrue(log.any { "Verbindung: connected" in it })
        assertTrue(log.size <= CloneChannelAdmin.LOG_LINES)
        // ausgeschaltete Kanäle werden mit aufgeführt, aber als „aus“
        s.getJSONObject("channels").getJSONObject("telegram").let { assertFalse(it.getBoolean("enabled")); assertEquals("off", it.getString("state")) }
    }

    @Test fun statusExplainsMissingApiKeyAndNeverLeaksKeys() {
        val ntfy = MockNtfy().also { closeables += it }
        val secret = "gsk-GEHEIM-1234567890abcdef"
        val c = clone(ntfyConfig(ntfy, "channel.ntfy.auto_reply" to "true", "last_model" to "OPENROUTER:vendor/modell", "provider.groq.key" to secret))
        waitConnected(c)
        val s = status(c)
        val llm = s.getJSONObject("llm")
        assertFalse(llm.getBoolean("ready"))
        assertEquals("API-Key fehlt: openrouter", llm.getString("problem"))
        assertEquals(listOf("openrouter"), llm.getJSONArray("missingKeys").let { a -> (0 until a.length()).map { a.getString(it) } })
        assertTrue(llm.getJSONArray("providers").toString(), (0 until llm.getJSONArray("providers").length()).any { llm.getJSONArray("providers").getString(it) == "groq: aktiv" })
        assertFalse(s.toString().contains(secret)); assertFalse(s.toString().contains("tk_test"))
        // eine Nachricht kommt an, eine Antwort entsteht nicht – das Protokoll sagt, warum
        ntfy.deliver("n1", "Hallo Klon")
        until("Protokoll") { ntfyOf(c).getJSONArray("log").toString().contains("KI-Antwort fehlgeschlagen") }
        val n = ntfyOf(c)
        assertTrue(n.getInt("received") >= 1)
        assertTrue(n.getJSONArray("log").toString(), n.getJSONArray("log").toString().contains("Nachricht von"))
    }

    @Test fun updateSwitchesAutoReplyLiveAndPersistsIt() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = clone(ntfyConfig(ntfy, "channel.ntfy.auto_reply" to "false"))
        waitConnected(c)
        assertFalse(ntfyOf(c).getBoolean("autoReplyWithAi"))
        ntfy.deliver("n1", "erste")
        until("ohne Auto-Antwort") { ntfyOf(c).getJSONArray("log").toString().contains("KI-Auto-Antwort ist aus") }

        val (r, err) = update(c, JSONObject().put("ntfy.autoReplyWithAi", true))
        assertFalse(r.toString(), err)
        assertTrue(r.getJSONObject("channels").getJSONObject("ntfy").getBoolean("autoReplyWithAi"))
        assertEquals("true", c.config["channel.ntfy.auto_reply"])                          // gespeichert
        assertEquals("true", Config(c.config.dir)["channel.ntfy.auto_reply"])              // auch auf der Platte
        waitConnected(c)
        // die alte Mock-Verbindung kann kurz noch Nachrichten schlucken → bis zur neuen Verbindung wiederholen
        var n = 0
        until("mit Auto-Antwort") { if (n < 100 && n++ % 10 == 0) ntfy.deliver("n2-$n", "zweite"); ntfyOf(c).getJSONArray("log").toString().contains("wird beantwortet") }

        assertFalse(update(c, JSONObject().put("ntfy.autoReplyWithAi", false)).second)
        assertFalse(ntfyOf(c).getBoolean("autoReplyWithAi"))
        assertNull(c.config["channels.paused"])
    }

    @Test fun updateChangesTopicAndReconnects() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = clone(ntfyConfig(ntfy))
        waitConnected(c)
        val (r, err) = update(c, JSONObject().put("ntfy.topic", "anderes-thema"))
        assertFalse(r.toString(), err)
        assertEquals("anderes-thema", c.config["channel.ntfy.topic"])
        assertEquals("anderes-thema", ntfyOf(c).getString("topic"))
        until("neue Verbindung") { ntfy.requests.any { "/anderes-thema" in it.path } }
    }

    @Test fun pauseStopsChannelsAndResumeRestartsThem() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = clone(ntfyConfig(ntfy, "channel.ntfy.auto_reply" to "true"))
        waitConnected(c)
        val paused = update(c, JSONObject().put("channels.paused", true)).first
        assertTrue(paused.getBoolean("channelsPaused"))
        assertEquals("true", c.config["channels.paused"])
        assertTrue(c.channels.channels.value.isEmpty())
        status(c).let { assertTrue(it.getBoolean("channelsPaused")); assertEquals("paused", it.getJSONObject("channels").getJSONObject("ntfy").getString("state")) }
        assertTrue(ntfyOf(c).getBoolean("enabled"))                                           // Einstellungen bleiben

        update(c, JSONObject().put("channels.paused", false))
        assertNull(c.config["channels.paused"])
        waitConnected(c)
        assertFalse(status(c).getBoolean("channelsPaused"))
    }

    @Test fun testMessageGoesThroughTheRunningChannel() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = clone(ntfyConfig(ntfy))
        waitConnected(c)
        val (r, err) = call(c, CloneChannelAdmin.UPDATE_CONFIG, JSONObject().put("test_channel", "ntfy"))
        assertFalse(r.toString(), err)
        assertTrue(r.getJSONObject("test").getBoolean("ok"))
        until("Veröffentlichung") { ntfy.published().isNotEmpty() }
        assertTrue(ntfy.published().single().body.startsWith("CLAUDiA Testnachricht"))
        assertEquals(1, ntfyOf(c).getInt("sent"))
        // pausiert: kein Versand, klare Meldung
        update(c, JSONObject().put("channels.paused", true))
        val failed = call(c, CloneChannelAdmin.UPDATE_CONFIG, JSONObject().put("test_channel", "ntfy")).first.getJSONObject("test")
        assertFalse(failed.getBoolean("ok")); assertTrue(failed.getString("error"), "nicht aktiv" in failed.getString("error"))
    }

    @Test fun invalidOrSecretChangesAreRefusedAndChangeNothing() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = clone(ntfyConfig(ntfy))
        waitConnected(c)
        val before = c.config.all()
        listOf(JSONObject().put("ntfy.token", "neu"), JSONObject().put("ntfy.password", "x"), JSONObject().put("ntfy.topic", "mit leerzeichen"),
            JSONObject().put("ntfy.autoReplyWithAi", "vielleicht"), JSONObject().put("unbekannt.enabled", true),
            JSONObject().put("ntfy.autoReplyWithAi", true).put("ntfy.topic", "ungültig!")).forEach { bad ->
            val (r, err) = update(c, bad)
            assertTrue(bad.toString() + " → " + r, err)
        }
        assertEquals(before, c.config.all())                                                 // alles oder nichts
        assertTrue(call(c, CloneChannelAdmin.UPDATE_CONFIG).second)                          // nichts zu tun
    }

    @Test fun lockedCloneShowsNoChannelRestriction() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = clone(ntfyConfig(ntfy, "channel.ntfy.auto_reply" to "true"), lock = SecureLock("ab".repeat(32)))
        assertFalse(status(c).has("channelRestriction"))
    }

    @Test fun toolsAreServedWithCorrectReadOnlyFlags() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = clone(ntfyConfig(ntfy))
        val names = c.servedTools().map { it.name }
        assertTrue(CloneChannelAdmin.GET_STATUS in names && CloneChannelAdmin.UPDATE_CONFIG in names)
        assertTrue(c.servedTools().first { it.name == CloneChannelAdmin.GET_STATUS }.readOnly)
        assertFalse(c.servedTools().first { it.name == CloneChannelAdmin.UPDATE_CONFIG }.readOnly)
    }

    // ------------------------------------------------------------------ Admin-Overlay der Mutter

    private fun mother(): Claudia {
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun channelsTabShowsLiveStatusAndSwitchesPauseAutoReplyAndTest() = runDesktopComposeUiTest(width = 1360, height = 960) {
        val ntfy = MockNtfy().also { closeables += it }
        val clone = clone(ntfyConfig(ntfy, "channel.ntfy.auto_reply" to "false", "last_model" to "OPENROUTER:vendor/modell"))
        waitConnected(clone)
        val ctrl = mother()
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, clone.config.mcpToken, "klon-ntfy"))
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        fun shown(block: () -> Unit) = runCatching { block(); true }.getOrDefault(false)

        onNodeWithContentDescription(ADMIN_TAB + "Kanäle & Diagnose").performClick()
        waitUntil(8000) { shown { onNodeWithContentDescription(DIAG_CHANNEL + "ntfy connected").assertExists() } }
        onNodeWithContentDescription(DIAG_LLM + "nicht bereit").assertExists()                    // Key fehlt → rot
        onNodeWithText("API-Key fehlt: openrouter", substring = true).assertExists()
        onNodeWithText("Thema: thema-test", substring = true).assertExists()
        onNodeWithText("KI-Antwort AUS", substring = true).assertExists()

        // KI-Antwort live einschalten
        onNodeWithContentDescription(DIAG_AUTO_REPLY + "ntfy").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(8000) { clone.config["channel.ntfy.auto_reply"] == "true" }
        waitUntil(8000) { shown { onNodeWithText("KI-Antwort AN", substring = true).assertExists() } }

        // Testnachricht über den laufenden Kanal
        waitUntil(8000) { shown { onNodeWithContentDescription(DIAG_CHANNEL + "ntfy connected").assertExists() } }
        onNodeWithContentDescription(DIAG_TEST + "ntfy").performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(8000) { ntfy.published().any { it.body.startsWith("CLAUDiA Testnachricht") } }
        waitUntil(8000) { shown { onNodeWithText("✓ Testnachricht über ntfy gesendet").assertExists() } }

        // Kanäle pausieren und wieder fortsetzen
        onNodeWithContentDescription(DIAG_PAUSE).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(8000) { clone.config["channels.paused"] == "true" }
        waitUntil(8000) { shown { onNodeWithContentDescription(DIAG_CHANNEL + "ntfy paused").assertExists() } }
        onNodeWithContentDescription(DIAG_PAUSE).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(8000) { clone.config["channels.paused"] == null }
        onNodeWithContentDescription(DIAG_REFRESH).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(8000) { shown { onNodeWithContentDescription(DIAG_CHANNEL + "ntfy connected").assertExists() } }
    }
}
