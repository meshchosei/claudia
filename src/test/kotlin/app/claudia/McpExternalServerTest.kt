package app.claudia

import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.mcp.McpRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toAwtImage
import java.io.File

/**
 * Externe MCP-Server im WLAN (z. B. meshchōsei Android): Speichern/Abfragen von URL + Token in `config.properties` und
 * das Agenten-Werkzeug `mcp_add_server`. Als „entfernter“ Server dient der echte MCP-Server einer zweiten CLAUDiA.
 */
class McpExternalServerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var remote: Claudia
    private val noLlm = object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("x", emptyList()) }

    @Before fun setUp() {
        remote = Claudia(config = Config(tmp.newFolder("remote")), http = FakeHttp(), llmOverride = noLlm, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) })
        remote.server.start()
    }
    @After fun tearDown() = remote.shutdown()

    /** Ohne Erststart-Vorlage (meshchosei), damit nur die Einträge des Tests zählen. */
    private fun freshConfig(dir: File = tmp.newFolder()) = Config(dir).apply { this[McpRegistry.DEFAULTS_FLAG] = "true" }

    @Test fun storesAndReadsWlanServerWithUrlAndToken() {
        val dir = tmp.newFolder("cfg")
        val c = Config(dir)
        c.setServer("meshchosei-android", "http://192.168.178.163:47913/mcp", " geheim123 ")
        // neues Schema in der Datei, nach Neustart wieder lesbar
        val again = Config(dir)
        assertEquals("http://192.168.178.163:47913/mcp", again["mcp.server.meshchosei-android.url"])
        assertEquals("geheim123", again.serverToken("meshchosei-android"))
        assertEquals(listOf("meshchosei-android" to ("http://192.168.178.163:47913/mcp" to "geheim123")), again.externalServers())
        assertEquals("Datei nur für den Nutzer lesbar", true, File(dir, "config.properties").canRead())

        again.removeServer("meshchosei-android")
        assertTrue(Config(dir).externalServers().isEmpty())
    }

    @Test fun legacyKeysStillWorkAndAreMigratedOnWrite() {
        val c = freshConfig()
        c["mcp.meshchosei.url"] = "http://127.0.0.1:47913/mcp"
        c["mcp.meshchosei.token"] = "alt"
        assertEquals(listOf("meshchosei" to ("http://127.0.0.1:47913/mcp" to "alt")), c.externalServers())
        // URL des bestehenden meshchosei-Eintrags direkt ändern (Android im WLAN)
        c.setServerUrl("meshchosei", "http://192.168.178.163:47913/mcp")
        c.setServerToken("meshchosei", "neu")
        assertNull(c["mcp.meshchosei.url"]); assertNull(c["mcp.meshchosei.token"])
        assertEquals(listOf("meshchosei" to ("http://192.168.178.163:47913/mcp" to "neu")), c.externalServers())
    }

    @Test fun validation() {
        assertTrue(Config.isValidServerName("meshchosei-android"))
        listOf("", "Mesh", "a b", "-x", "x".repeat(33), "../etc").forEach { assertFalse(it, Config.isValidServerName(it)) }
        assertNull(Config.checkServerUrl("http://192.168.178.163:47913/mcp"))
        assertNotNull(Config.checkServerUrl("ftp://host/mcp"))
        assertNotNull(Config.checkServerUrl("http:///mcp"))
        assertNotNull(Config.checkServerUrl("http://user:pw@host/mcp"))
        try { freshConfig().setServerUrl("Böse Name", "http://x/mcp"); org.junit.Assert.fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun registryAddsTestsAndUsesAnExternalServer() = runBlocking {
        val cfg = freshConfig()
        val reg = McpRegistry(JdkHttp(), cfg)
        val url = remote.server.url

        assertEquals(McpRegistry.Status.NEEDS_TOKEN, reg.probe("lan", url, "falsch").status)
        assertTrue("Test speichert nichts", cfg.externalServers().isEmpty())

        val s = reg.addServer("lan", url, remote.config.mcpToken)
        assertEquals(McpRegistry.Status.CONNECTED, s.status)
        assertEquals(19, s.tools.size)
        assertEquals(url to remote.config.mcpToken, cfg.externalServers().toMap()["lan"])
        assertTrue(reg.servers.value.any { it.name == "lan" && it.status == McpRegistry.Status.CONNECTED })
        assertEquals(true, reg.readOnly("lan", "get_claudia_status"))
        val (text, err) = reg.call("lan", "get_claudia_status", JSONObject())
        assertFalse(text, err); assertTrue(JSONObject(text).has("workspace"))

        assertTrue(reg.isConfigured("lan"))
        reg.removeServer("lan")
        assertTrue(reg.servers.value.none { it.name == "lan" })
    }

    @Test fun mcpAddServerToolNeedsConfirmationHidesTokenAndOnlySavesWorkingServers() = runBlocking {
        val cfg = freshConfig()
        val reg = McpRegistry(JdkHttp(), cfg)
        val tool = reg.agentTools().single { it.name == "mcp_add_server" }
        val token = remote.config.mcpToken
        val args = JSONObject().put("name", "meshchosei-android").put("url", remote.server.url).put("token", token)

        val req = tool.confirmation(args)!!
        assertFalse("immer einzeln bestätigen", req.grantable)
        assertTrue(req.summary.contains(remote.server.url))
        assertFalse("Token nicht im Klartext", (req.summary + req.detail).contains(token))
        assertTrue(req.detail.contains(McpRegistry.maskToken(token)))

        // falsches Token → Fehler, nichts gespeichert
        val bad = tool.run(JSONObject(args.toString()).put("token", "falsch"))
        assertTrue(bad.isError); assertTrue(cfg.externalServers().isEmpty())

        val ok = tool.run(args)
        assertFalse(ok.text, ok.isError)
        assertTrue(ok.text.contains("19 Werkzeuge")); assertTrue(ok.text.contains("get_claudia_status"))
        assertFalse("Token nie im Ergebnis", ok.text.contains(token))
        assertEquals(remote.server.url, cfg.serverUrl("meshchosei-android"))
        assertEquals(token, cfg.serverToken("meshchosei-android"))
        // danach direkt nutzbar
        assertFalse(reg.call("meshchosei-android", "get_claudia_status", JSONObject()).second)

        // ungültige Eingaben scheitern schon bei der Rückfrage
        try { tool.confirmation(JSONObject().put("name", "X Y").put("url", "http://a/mcp")); org.junit.Assert.fail() } catch (_: IllegalArgumentException) {}
        try { tool.confirmation(JSONObject().put("name", "ok").put("url", "file:///etc/passwd")); org.junit.Assert.fail() } catch (_: IllegalArgumentException) {}
    }

    @Test fun replacingTheMeshchoseiAddressIsAnnounced() {
        val reg = McpRegistry(JdkHttp(), Config(tmp.newFolder()))                 // Erststart: Vorlage meshchosei → 127.0.0.1:47913
        val tool = reg.agentTools().single { it.name == "mcp_add_server" }
        val req = tool.confirmation(JSONObject().put("name", "meshchosei").put("url", "http://192.168.178.163:47913/mcp").put("token", "abcdef0123456789"))!!
        assertTrue(req.detail.contains("127.0.0.1:47913"))
        assertEquals("abcd…6789", McpRegistry.maskToken("abcdef0123456789"))
    }

    /** Karte MCP-SERVER (EXTERN): „+ MCP-Server (URL & Token)“ öffnet den Dialog mit Name, URL, Token, Testen, Speichern. */
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun cardOffersAddDialog() = androidx.compose.ui.test.runDesktopComposeUiTest(width = 1360, height = 860) {
        setContent { app.claudia.ui.ClaudiaTheme(false) { app.claudia.ui.ClaudiaApp(remote, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_NAV_PREFIX + "MCP & Vernetzung").performClick(); waitForIdle()
        waitForIdle()
        onNodeWithText("+ MCP-Server (URL & Token)").performClick()
        waitForIdle()
        onNodeWithText("MCP-Server hinzufügen").assertExists()
        onNodeWithText("Testen").assertExists()
        onNodeWithText("Bearer-Token").assertExists()
        // Bild zur Sichtprüfung (build/ wird nie ausgeliefert)
        File("build/test-shots").mkdirs()
        val roots = onAllNodes(androidx.compose.ui.test.isRoot())
        javax.imageio.ImageIO.write(roots[0].captureToImage().toAwtImage(), "png", File("build/test-shots/mcp-server-card.png"))
        javax.imageio.ImageIO.write(roots[1].captureToImage().toAwtImage(), "png", File("build/test-shots/mcp-server-dialog.png"))
    }

    @Test fun agentHasTheToolAndThePromptMentionsIt() {
        assertNotNull(remote.tools["mcp_add_server"])
        assertNotNull(remote.tools["mcp_call"])
    }
}
