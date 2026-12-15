package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpClient
import app.claudia.mcp.McpRegistry
import app.claudia.ui.CARD_BAR
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MCP_INCOMING_STATE
import app.claudia.ui.MCP_MANAGE
import app.claudia.ui.MCP_SERVER_TOGGLE
import app.claudia.ui.MCP_TOGGLE
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.net.ServerSocket

/** An/Aus-Schalter des eigenen MCP-Servers und Pausieren externer Server ohne Löschen. */
class McpSwitchTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun freePort() = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    /** Lässt sich der Port belegen? Dann hat ihn niemand mehr offen. */
    private fun portFree(p: Int) = runCatching { ServerSocket(p, 1, InetAddress.getLoopbackAddress()).close() }.isSuccess

    private fun app(cfg: Config, port: Int = 0): Claudia {
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = port, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    private fun answers(c: Claudia): Boolean =
        runCatching { McpClient(JdkHttp(), "t", c.server.url) { c.config.mcpToken }.listTools().isNotEmpty() }.getOrDefault(false)

    @Test fun switchingOffReleasesThePortAndSwitchingOnServesAgain() {
        val dir = tmp.newFolder()
        val port = freePort()
        val c = app(Config(dir), port)
        assertTrue("Standard ist an", c.config.mcpServerEnabled)
        assertTrue(c.startServer())
        assertTrue(answers(c))
        assertTrue(c.instances.all().any { it.port == port })

        c.setMcpServerEnabled(false)
        assertFalse(c.server.running)
        assertFalse(c.mcpServerOn.value)
        assertTrue("Port ist wieder frei", portFree(port))
        assertTrue("kein toter Eintrag im Instanz-Verzeichnis", c.instances.all().none { it.port == port })
        assertEquals("false", Config(dir)["mcp.server.enabled"])
        // LAN-Umschalten darf den Server nicht heimlich wieder starten
        c.setLanMode(false)
        assertFalse(c.server.running)

        c.setMcpServerEnabled(true)
        assertTrue(c.server.running)
        assertEquals(port, c.server.actualPort)
        assertTrue(answers(c))
        assertEquals("true", Config(dir)["mcp.server.enabled"])
    }

    @Test fun disabledServerStaysOffAfterRestartAndHeadlessSaysSo() {
        val dir = tmp.newFolder()
        Config(dir).mcpServerEnabled = false
        val port = freePort()
        val c = app(Config(dir), port)
        assertFalse(c.startServer())
        assertFalse(c.server.running)
        assertTrue(portFree(port))
        assertTrue(Headless.info(c, Headless.Options(port = port)).contains("MCP-Server: aus (mcp.server.enabled=false)"))
    }

    @Test fun externalServerCanBePausedWithoutLosingItsConfiguration() {
        val dir = tmp.newFolder()
        Config(dir).setServer("lager", "http://192.0.2.7:47913/mcp", "geheim-geheim")
        val http = FakeHttp()
        val reg = McpRegistry(http, Config(dir))
        reg.setEnabled("lager", false)
        val paused = runBlocking { reg.refresh() }.single { it.name == "lager" }
        assertEquals(McpRegistry.Status.DISABLED, paused.status)
        assertNull("pausiert = keine Verbindung", reg.client("lager"))
        assertTrue(runBlocking { reg.call("lager", "x", JSONObject()) }.first.contains("deaktiviert"))
        // bleibt nach Neustart pausiert, Adresse und Token sind noch da
        assertFalse(Config(dir).serverEnabled("lager"))
        assertEquals("http://192.0.2.7:47913/mcp", Config(dir).serverUrl("lager"))
        assertEquals("geheim-geheim", Config(dir).serverToken("lager"))

        reg.setEnabled("lager", true)
        assertTrue(Config(dir).serverEnabled("lager"))
        runBlocking { reg.refresh(); reg.check("lager") }
        assertTrue(reg.servers.value.single { it.name == "lager" }.status != McpRegistry.Status.DISABLED)
        // Löschen entfernt auch den Schalter
        reg.setEnabled("lager", false)
        runBlocking { reg.removeServer("lager") }
        assertNull(Config(dir)["mcp.server.lager.enabled"])
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun sidebarHidesTheMcpBlockOnlyWithoutOwnAndExternalServers() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = app(Config(tmp.newFolder()))
        c.startServer()
        runBlocking { c.mcp.removeServer("meshchosei") }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        if (!c.stage.sideOpen.value) c.stage.toggleSide()
        fun shown(expected: Boolean) {
            waitForIdle()
            val n = if (expected) 1 else 0
            assertEquals(n, onAllNodesWithContentDescription(CARD_BAR + "MCP-SERVER").fetchSemanticsNodes().size)
            assertEquals(n, onAllNodesWithContentDescription(MCP_MANAGE).fetchSemanticsNodes().size)
        }
        shown(true) // eigener Server an, nichts Externes
        c.setMcpServerEnabled(false); shown(false)

        // ein externer Eintrag genügt – auch pausiert
        runBlocking { c.mcp.addServer("lager", "http://192.0.2.7:47913/mcp", null) }; shown(true)
        c.mcp.setEnabled("lager", false); shown(true)
        runBlocking { c.mcp.removeServer("lager") }; shown(false)

        c.setMcpServerEnabled(true); shown(true)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aConfiguredServerShowsTheBlockBeforeItWasChecked() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val cfg = Config(tmp.newFolder())
        cfg.mcpServerEnabled = false
        val c = app(cfg)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        if (!c.stage.sideOpen.value) c.stage.toggleSide()
        waitForIdle()
        assertTrue(c.mcp.servers.value.isEmpty()) // noch ungeprüft, nur die Vorlage steht in der Konfiguration
        onNodeWithContentDescription(CARD_BAR + "MCP-SERVER").assertExists()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun sidebarShowsOffAndTheSwitchesWorkInSettings() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val cfg = Config(tmp.newFolder())
        val c = app(cfg)
        c.startServer()
        runBlocking { c.mcp.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        c.openSettings(SettingsPage.MCP); waitForIdle()
        onNodeWithContentDescription(MCP_SERVER_TOGGLE).performScrollTo().performClick(); waitForIdle()
        assertFalse(c.server.running)
        onNodeWithContentDescription(MCP_TOGGLE + "meshchosei").performScrollTo().performClick(); waitForIdle()
        assertFalse(Config(cfg.dir).serverEnabled("meshchosei"))
        c.closeSettings(); waitForIdle()
        onNodeWithContentDescription(MCP_INCOMING_STATE, useUnmergedTree = true).assertTextContains("Aus", substring = true)

        c.openSettings(SettingsPage.MCP); waitForIdle()
        onNodeWithContentDescription(MCP_SERVER_TOGGLE).performScrollTo().performClick(); waitForIdle()
        assertTrue(c.server.running)
        c.closeSettings(); waitForIdle()
        onNodeWithContentDescription(MCP_INCOMING_STATE, useUnmergedTree = true).assertTextContains(":${c.server.actualPort}", substring = true)
    }
}
