package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.HELP_LAYER
import app.claudia.ui.SETTINGS_LAYER
import app.claudia.ui.handleShortcut as uiShortcut
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Einheitliches Tastatur-Konzept: F1, F2, Strg+N, Strg+O, Strg+R, Esc – wirksam, in Tooltips, Hilfe und Handbuch (keine Kästchen in Knöpfen). */
class ShortcutsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    /** Taste wie im Fenster gedrückt (KeyDown); [ctrl] = Strg. */
    private data class K(val key: Key, val ctrl: Boolean)
    private fun key(k: Key, ctrl: Boolean = false) = K(k, ctrl)
    private fun handleShortcut(app: Claudia, k: K, pickFolder: app.claudia.ui.FolderPicker? = null) = uiShortcut(app, k.key, ctrl = k.ctrl, pickFolder = pickFolder)

    private var discoveries = 0
    private val gate = CompletableDeferred<Unit>()

    private fun claudia(): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        return Claudia(Config(tmp.newFolder()), http, object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply { gate.await(); return ChatReply("fertig", emptyList()) }
        }, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { discoveries++; LlmDiscovery(http, home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    @Test fun everyShortcutTriggersItsAction() {
        val c = claudia()
        // F1 / F2: öffnen und schließen
        assertTrue(handleShortcut(c, key(Key.F1))); assertTrue(c.help.value)
        assertTrue(handleShortcut(c, key(Key.F1))); assertFalse(c.help.value)
        assertTrue(handleShortcut(c, key(Key.F2))); assertTrue(c.settings.value != null)
        assertTrue(handleShortcut(c, key(Key.F2))); assertNull(c.settings.value)
        // Strg+N: neues Gespräch
        val before = c.chatFrom.value
        c.history.add(app.claudia.agent.HistoryEvent.Kind.SYSTEM, "alt")
        assertTrue(handleShortcut(c, key(Key.N, ctrl = true))); assertTrue(c.chatFrom.value > before)
        // Strg+O: Ordnerwahl → Arbeitsordner
        val target = tmp.newFolder("neu")
        assertTrue(handleShortcut(c, key(Key.O, ctrl = true)) { it(target) })
        assertEquals(target.canonicalPath, c.workspace.value.canonicalPath)
        assertFalse("ohne Ordnerwahl nicht verbraucht", handleShortcut(c, key(Key.O, ctrl = true), null))
        // Strg+R: Modelle neu laden
        val n = discoveries
        assertTrue(handleShortcut(c, key(Key.R, ctrl = true)))
        val t0 = System.currentTimeMillis(); while (discoveries == n && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
        assertTrue(discoveries > n)
        // ohne Strg: N/O/R sind normale Tasten
        assertFalse(handleShortcut(c, key(Key.N))); assertFalse(handleShortcut(c, key(Key.R)))
    }

    @Test fun escapeClosesTopmostOverlayThenStopsGeneration() {
        val c = claudia()
        c.openSettings(); c.openHelp()                                                       // Hilfe schließt Einstellungen
        c.openSettings(); c.openConfig(Claudia.ConfigKind.CLI_BACKENDS)
        assertTrue(c.editing.value != null)
        assertTrue(handleShortcut(c, key(Key.Escape))); assertNull(c.editing.value); assertTrue(c.settings.value != null)
        assertTrue(handleShortcut(c, key(Key.Escape))); assertNull(c.settings.value)
        assertFalse("nichts offen, nichts läuft", handleShortcut(c, key(Key.Escape)))
        // laufende Generierung abbrechen
        assertTrue(c.send("Lange Aufgabe"))
        val t0 = System.currentTimeMillis(); while (!c.busy.value && System.currentTimeMillis() - t0 < 2000) Thread.sleep(10)
        assertTrue(handleShortcut(c, key(Key.Escape)))
        val t1 = System.currentTimeMillis(); while (c.busy.value && System.currentTimeMillis() - t1 < 5000) Thread.sleep(20)
        assertFalse(c.busy.value)
        assertTrue(c.history.events.value.any { it.text == "Abgebrochen." })
        // Abbruch unmittelbar nach dem Senden (bevor die Aufgabe startet) darf CLAUDiA nicht „beschäftigt“ hängen lassen
        repeat(20) {
            assertTrue(c.send("Sofort abbrechen $it")); c.stop()
            val t2 = System.currentTimeMillis(); while (c.busy.value && System.currentTimeMillis() - t2 < 3000) Thread.sleep(5)
            assertFalse("hängt nach Sofort-Abbruch #$it", c.busy.value)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun keysAreShownInButtonsAndDocumented() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, {}) } }
        waitForIdle()
        // keine Kürzel-Kästchen in den Knöpfen (Kürzel stehen in Tooltips, Hilfe und Handbuch)
        listOf("F1", "F2", "Strg+N", "Strg+O", "Strg+R", "Strg+,").forEach { onNodeWithText(it, useUnmergedTree = true).assertDoesNotExist() }
        onNodeWithText("?", useUnmergedTree = true).assertExists(); onNodeWithText("↻", useUnmergedTree = true).assertExists()
        // Hilfe-Abschnitt und Handbuch nennen alle Kürzel
        val keys = Help.SHORTCUTS.map { it.key }
        listOf("F1", "F2", "Strg+N", "Strg+O", "Strg+R", "Alt+M", "Strg+Enter", "Esc", "Strg+Umschalt+T", "Strg+W", "Strg+Tab / Strg+Bild↓",
            "F11 / Strg+Umschalt+M").forEach { assertTrue(it, it in keys) }
        val hb = Help.handbook()!!
        listOf("`F1`", "`F2`", "`Strg+N`", "`Strg+O`", "`Strg+R`", "`Esc`").forEach { assertTrue("Handbuch ohne $it", it in hb) }
        // F1 und F2 auch über die echte Tastatur im Fenster
        handleShortcut(c, key(Key.F1)); waitForIdle(); onNodeWithContentDescription(HELP_LAYER).assertExists()
        handleShortcut(c, key(Key.F2)); waitForIdle(); onNodeWithContentDescription(HELP_LAYER).assertDoesNotExist()
        onNodeWithContentDescription(SETTINGS_LAYER).assertExists()
        assertTrue(File("README.md").readText().contains("| `Strg+R` | Modelle neu laden |"))
    }
}
