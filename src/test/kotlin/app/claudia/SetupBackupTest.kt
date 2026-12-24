package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.SetupBackup
import app.claudia.core.SetupBackup.KeyMode
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FilePickers
import app.claudia.ui.SETUP_EXPORT
import app.claudia.ui.SETUP_IMPORT
import app.claudia.ui.SETUP_PASSWORD
import app.claudia.ui.SETUP_WITH_KEYS
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Ein-Klick-Export/-Import des Setups (.zip) für Umzug und TV-Box-Klone. */
class SetupBackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldSave = FilePickers.saveZip; private val oldOpen = FilePickers.openZip
    private val oldLang = app.claudia.i18n.I18n.lang
    @After fun tearDown() { apps.forEach { it.shutdown() }; FilePickers.saveZip = oldSave; FilePickers.openZip = oldOpen; app.claudia.i18n.I18n.lang = oldLang }

    private fun source(): Config = Config(tmp.newFolder("quelle")).apply {
        theme = "DARK"; palette = "NORDIC"; freeLlmApi = true; freeLlmApiUrl = "http://192.168.178.5:3001/v1"
        this["provider.groq.key"] = "gsk_geheim"; this["openrouter_api_key"] = "sk-or-geheim"; freeLlmApiKey = "freellmapi-geheim"; teamSecret = "team-geheim"
        setServer("meshchosei", "http://192.168.178.163:47913/mcp", "mesh-token-geheim")
        workspace = "/home/a/projekt"; mcpToken                                           // rechnerbezogen
        File(dir, "catalog_sources.txt").writeText("status https://example.org/status.json\n")
        File(dir, "cli_backends.txt").writeText("# eigene\nmein-cli | mein-cli -p {prompt}\n")
        File(dir, "memory.md").writeText("- Nutzer mag Bauhaus\n")
        File(dir, "model_health.json").writeText("{}")                                  // gehört nicht ins Setup
    }

    @Test fun exportWithoutKeysContainsSettingsServersAndFilesButNoSecrets() {
        val src = source(); val zip = File(tmp.root, "setup.zip")
        val s = SetupBackup.export(src, zip, KeyMode.OMIT)
        assertEquals(0, s.secrets); assertEquals(listOf("catalog_sources.txt", "cli_backends.txt", "memory.md"), s.files)
        ZipFile(zip).use { z ->
            val names = z.entries().toList().map { it.name }.toSet()
            assertEquals(setOf("setup.json", "config.properties", "catalog_sources.txt", "cli_backends.txt", "memory.md"), names)
            val cfg = z.getInputStream(z.getEntry("config.properties")).readBytes().toString(Charsets.ISO_8859_1)
            listOf("theme=DARK", "palette=NORDIC", "mcp.server.meshchosei.url").forEach { assertTrue(it, cfg.contains(it)) }
            listOf("geheim", "mcp_token", "workspace").forEach { assertFalse(it, cfg.contains(it)) }
        }
        assertFalse(SetupBackup.needsPassword(zip))
        // auf einem „neuen Rechner“: Einstellungen + Server-URL da, Keys fehlen, eigenes Token bleibt
        val dst = Config(tmp.newFolder("ziel")); val ownToken = dst.mcpToken
        SetupBackup.import(dst, zip)
        assertEquals("DARK", dst.theme); assertEquals("http://192.168.178.5:3001/v1", dst.freeLlmApiUrl)
        assertEquals("http://192.168.178.163:47913/mcp", dst.serverUrl("meshchosei")); assertNull(dst.serverToken("meshchosei"))
        assertNull(dst["provider.groq.key"]); assertEquals(ownToken, dst.mcpToken); assertNull(dst.workspace)
        assertEquals("- Nutzer mag Bauhaus\n", File(dst.dir, "memory.md").readText())
        assertTrue(File(dst.dir, "cli_backends.txt").readText().contains("mein-cli"))
        assertFalse(File(dst.dir, "model_health.json").exists())
    }

    @Test fun encryptedKeysRoundTripOnlyWithRightPassword() {
        val src = source(); val zip = File(tmp.root, "mit-keys.zip")
        try { SetupBackup.export(src, zip, KeyMode.ENCRYPTED, "kurz".toCharArray()); fail("kurzes Passwort") } catch (_: IllegalArgumentException) {}
        val s = SetupBackup.export(src, zip, KeyMode.ENCRYPTED, "richtig-gut".toCharArray())
        assertEquals(5, s.secrets)
        ZipFile(zip).use { z -> z.entries().toList().forEach { e -> assertFalse(e.name, z.getInputStream(e).readBytes().toString(Charsets.ISO_8859_1).contains("geheim")) } }
        assertTrue(SetupBackup.needsPassword(zip))
        // falsches Passwort: Fehler, nichts geändert
        val dst = Config(tmp.newFolder("ziel"))
        try { SetupBackup.import(dst, zip, "falsch-falsch".toCharArray()); fail() } catch (e: IllegalArgumentException) { assertEquals("Falsches Passwort oder beschädigte Keys", e.message) }
        assertEquals("SYSTEM", dst.theme); assertFalse(File(dst.dir, "memory.md").exists())
        // ohne Passwort: alles außer den Keys
        val noPw = Config(tmp.newFolder("ohne"))
        assertEquals(0, SetupBackup.import(noPw, zip).secrets); assertNull(noPw["provider.groq.key"]); assertEquals("DARK", noPw.theme)
        // richtiges Passwort: Keys wieder da
        assertEquals(5, SetupBackup.import(dst, zip, "richtig-gut".toCharArray()).secrets)
        assertEquals("gsk_geheim", dst["provider.groq.key"]); assertEquals("sk-or-geheim", dst["openrouter_api_key"])
        assertEquals("mesh-token-geheim", dst.serverToken("meshchosei")); assertEquals("team-geheim", dst.teamSecret); assertEquals("freellmapi-geheim", dst.freeLlmApiKey)
        assertFalse(dst.mcpToken == src.mcpToken)
    }

    @Test fun rejectsForeignArchivesAndIgnoresUnknownEntries() {
        val bad = File(tmp.root, "fremd.zip")
        ZipOutputStream(bad.outputStream()).use { z -> z.putNextEntry(ZipEntry("config.properties")); z.write("theme=DARK".toByteArray()); z.closeEntry() }
        try { SetupBackup.import(Config(tmp.newFolder()), bad); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("setup.json fehlt")) }
        // Zip-Slip und fremde Dateien werden ignoriert
        val evil = File(tmp.root, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("setup.json")); z.write("""{"app":"CLAUDiA"}""".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("../../.bashrc")); z.write("rm -rf ~".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("instances/x.json")); z.write("{}".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("config.properties")); z.write("theme=LIGHT\nmcp_token=fremd\nprovider.x.key=unverschluesselt\n".toByteArray()); z.closeEntry()
        }
        val dir = tmp.newFolder("sicher", "cfg"); val c = Config(dir); val own = c.mcpToken
        SetupBackup.import(c, evil)
        assertEquals("LIGHT", c.theme); assertEquals(own, c.mcpToken); assertNull(c["provider.x.key"])
        assertFalse(File(dir.parentFile, ".bashrc").exists()); assertFalse(File(dir, "instances").exists())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun buttonsInClonesAndMemoryExportAndImport() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val src = source(); val home = tmp.newFolder("h")
        val c = Claudia(src, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder("ws")) }
        val zip = File(tmp.root, "ui.zip")
        FilePickers.saveZip = { _, _, done -> done(zip) }; FilePickers.openZip = { _, done -> done(zip) }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(SETUP_WITH_KEYS).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(SETUP_EXPORT).performScrollTo().performClick(); waitForIdle()
        onNodeWithText("Passwort mit mindestens 8 Zeichen nötig").assertExists()
        assertFalse(zip.exists())
        onNodeWithContentDescription(SETUP_PASSWORD).performTextInput("sicheres-pw")
        onNodeWithContentDescription(SETUP_EXPORT).performScrollTo().performClick(); waitForIdle()
        onNodeWithText("Exportiert nach", substring = true).assertExists()
        assertTrue(SetupBackup.needsPassword(zip))
        // Import (gleiches Passwort steht noch im Feld)
        src.theme = "LIGHT"
        onNodeWithContentDescription(SETUP_IMPORT).performScrollTo().performClick(); waitForIdle()
        onNodeWithText("Importiert:", substring = true).assertExists()
        assertEquals("DARK", src.theme)
        assertTrue(c.history.events.value.any { it.text.startsWith("Setup importiert: ui.zip") })
    }
}
