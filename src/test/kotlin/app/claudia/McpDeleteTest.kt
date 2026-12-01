package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpRegistry
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MCP_DELETE
import app.claudia.ui.MCP_DELETE_CONFIRM
import app.claudia.ui.MCP_EDIT
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Externe MCP-Server sind alle gleichwertig und dauerhaft löschbar – meshchosei ist nur eine einmalige Erststart-Vorlage. */
class McpDeleteTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private fun names(r: McpRegistry) = runBlocking { r.refresh() }.map { it.name }

    @Test fun meshchoseiCanBeDeletedAndStaysDeletedAfterRestart() {
        val dir = tmp.newFolder()
        val reg = McpRegistry(FakeHttp(), Config(dir))
        // Erststart: Vorlage einmal als normaler Eintrag gespeichert
        assertEquals(listOf("meshchosei"), names(reg))
        assertEquals("http://127.0.0.1:47913/mcp", Config(dir).serverUrl("meshchosei"))
        assertEquals("true", Config(dir)[McpRegistry.DEFAULTS_FLAG])
        assertTrue(reg.isConfigured("meshchosei"))
        // löschen
        assertTrue(runBlocking { reg.removeServer("meshchosei") }.none { it.name == "meshchosei" })
        assertTrue(reg.servers.value.isEmpty())
        // Neustart der Konfiguration (neue Config + neue Registry auf derselben Datei): bleibt gelöscht
        val again = McpRegistry(FakeHttp(), Config(dir))
        assertTrue(names(again).isEmpty())
        assertNull(Config(dir).serverUrl("meshchosei"))
        assertTrue("kein meshchosei-Rest in config.properties", File(dir, "config.properties").readLines().none { it.startsWith("mcp.server.meshchosei.") })
        // und auch ein dritter Start legt nichts wieder an
        assertTrue(names(McpRegistry(FakeHttp(), Config(dir))).isEmpty())
    }

    @Test fun upgradeFromOldVersionKeepsServersOnceThenAllAreDeletable() {
        val dir = tmp.newFolder()
        // ältere Version: meshchosei war fest eingebaut, meshchoseiandroid eingetragen, noch kein Merker
        Config(dir).setServer("meshchoseiandroid", "http://192.168.178.163:47913/mcp", "geheim")
        assertNull(Config(dir)[McpRegistry.DEFAULTS_FLAG])
        val reg = McpRegistry(FakeHttp(), Config(dir))
        assertEquals(setOf("meshchosei", "meshchoseiandroid"), names(reg).toSet())
        // beide gleichwertig löschbar
        runBlocking { reg.removeServer("meshchosei"); reg.removeServer("meshchoseiandroid") }
        assertTrue(names(McpRegistry(FakeHttp(), Config(dir))).isEmpty())
        // eine geänderte meshchosei-Adresse (Android im WLAN) bleibt, wie sie ist – keine Standardadresse dazu
        val d2 = tmp.newFolder()
        Config(d2).setServerUrl("meshchosei", "http://192.168.178.50:47913/mcp")
        val r2 = McpRegistry(FakeHttp(), Config(d2))
        assertEquals(listOf("meshchosei" to "http://192.168.178.50:47913/mcp"), runBlocking { r2.refresh() }.map { it.name to it.url })
        runBlocking { r2.removeServer("meshchosei") }
        assertTrue(names(McpRegistry(FakeHttp(), Config(d2))).isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun everyEntryHasTheSameDeleteButtonWithConfirmation() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val home = tmp.newFolder()
        val cfg = Config(tmp.newFolder())
        cfg.setServer("meshchoseiandroid", "http://192.168.178.163:47913/mcp", null)
        val c = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
        runBlocking { c.mcp.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.MCP); waitForIdle()
        listOf("meshchosei", "meshchoseiandroid").forEach {
            onNodeWithContentDescription(MCP_EDIT + it).assertExists()
            onNodeWithContentDescription(MCP_DELETE + it).assertExists()
        }
        onNodeWithContentDescription(MCP_DELETE + "meshchosei").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(MCP_DELETE_CONFIRM).performClick()
        waitUntil(5000) { c.mcp.servers.value.none { it.name == "meshchosei" } }
        waitForIdle()
        onNodeWithContentDescription(MCP_DELETE + "meshchosei").assertDoesNotExist()
        onNodeWithContentDescription(MCP_DELETE + "meshchoseiandroid").assertExists()
        assertNull(Config(cfg.dir).serverUrl("meshchosei"))
        assertTrue(runBlocking { c.mcp.refresh() }.none { it.name == "meshchosei" })
    }
}
