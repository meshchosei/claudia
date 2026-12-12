package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.agent.MemoryStore
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.ui.CHAT_BANNER
import app.claudia.ui.CONFIG_EDITOR
import app.claudia.ui.CONFIG_EDITOR_TEXT
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.Clip
import app.claudia.ui.EDITOR_CANCEL
import app.claudia.ui.EDITOR_COPY
import app.claudia.ui.EDITOR_PASTE
import app.claudia.ui.EDITOR_REDO
import app.claudia.ui.EDITOR_SAVE
import app.claudia.ui.EDITOR_UNDO
import app.claudia.ui.EditorHistory
import app.claudia.ui.SIDE_PANE_WIDTH
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Großer Konfig-Editor-Layer: Undo/Redo-Verlauf, Speichern/Neu laden, Oberfläche. */
class ConfigEditorTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldSink = Clip.sink; private val oldSource = Clip.source
    @After fun tearDown() { apps.forEach { it.shutdown() }; Clip.sink = oldSink; Clip.source = oldSource }

    // ------------------------------------------------------------------ Verlauf

    @Test fun undoRedoWithCoalescedTyping() {
        var t = 0L
        val h = EditorHistory("a", coalesceMs = 800) { t }
        assertFalse(h.canUndo || h.canRedo || h.dirty)
        h.edit("ab"); t += 100; h.edit("abc"); t += 100; h.edit("abcd")     // schnelles Tippen = ein Schritt
        t += 2000; h.edit("abcd!")                                           // Pause = neuer Schritt
        assertTrue(h.dirty)
        assertTrue(h.undo()); assertEquals("abcd", h.text)
        assertTrue(h.undo()); assertEquals("a", h.text)
        assertFalse(h.undo()); assertFalse(h.dirty)
        assertTrue(h.redo()); assertEquals("abcd", h.text)
        assertTrue(h.redo()); assertEquals("abcd!", h.text)
        assertFalse(h.redo())
        // neue Änderung nach Undo verwirft den Redo-Zweig
        h.undo(); h.edit("abcdX"); assertFalse(h.canRedo); assertEquals("abcdX", h.text)
        h.edit("abcdX")                                                      // gleicher Text: kein Schritt
        h.undo(); assertEquals("abcd", h.text)
    }

    @Test fun checkpointSeparatesPasteAndHistoryIsBounded() {
        val h = EditorHistory("", max = 3) { 0L }                            // alles „gleichzeitig“ → würde zusammengefasst
        h.edit("x"); h.checkpoint(); h.edit("x+paste"); h.checkpoint(); h.edit("x+paste!")
        h.undo(); assertEquals("x+paste", h.text)
        h.undo(); assertEquals("x", h.text)
        val small = EditorHistory("0", max = 3) { 0L }
        (1..6).forEach { small.checkpoint(); small.edit("$it") }
        var n = 0; while (small.undo()) n++
        assertEquals(3, n); assertEquals("3", small.text)                     // nur die letzten 3 Schritte
    }

    // ------------------------------------------------------------------ Öffnen, Speichern, sofort neu laden

    private fun claudia(bin: File? = null): Claudia {
        val cfg = Config(tmp.newFolder("cfg")); val home = tmp.newFolder("home")
        return Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = mapOf("PATH" to (bin?.path ?: "/nonexistent")),
                cliText = { runCatching { File(cfg.dir, "cli_backends.txt").takeIf { it.isFile }?.readText() }.getOrNull() ?: "" }) })  // Temp-Ordner kann nach Testende schon weg sein
            .also { apps += it; it.setWorkspace(tmp.newFolder("ws")) }
    }

    @Test fun openSaveAndReloadEveryConfigFile() = kotlinx.coroutines.runBlocking {
        val bin = tmp.newFolder("bin")
        File(bin, "mein-llm").apply { writeText("#!/bin/sh\necho ok\n"); setExecutable(true) }
        val c = claudia(bin)
        // CLI-Backends: Vorlage laden, Fehler zeigen (Layer bleibt offen), gültig speichern → Modelle sofort neu erkannt
        c.openConfig(Claudia.ConfigKind.CLI_BACKENDS)
        val doc = c.editing.value!!
        assertEquals(File(c.config.dir, "cli_backends.txt"), doc.file)
        assertTrue(doc.text.contains("Claude CLI (Abo) |"))
        assertEquals(1, c.saveConfig("kaputt").size); assertTrue(c.editing.value != null)
        assertTrue(c.saveConfig("Mein LLM | m1 | mein-llm {prompt}\n").isEmpty())
        assertNull(c.editing.value)
        repeat(100) { if (c.models.value.none { it.cli }) kotlinx.coroutines.delay(20) }
        assertEquals("m1", c.models.value.single { it.cli }.id)
        // Katalog-Quellen
        c.openConfig(Claudia.ConfigKind.CATALOG_SOURCES)
        assertTrue(c.editing.value!!.text.contains("status https://"))
        assertTrue(c.saveConfig("# alles aus\n").isEmpty())
        assertTrue(c.catalog.sources.enabled().isEmpty())
        // Gedächtnis (Projekt): Grenze geprüft, gespeicherter Text sofort im System-Prompt
        c.openConfig(Claudia.ConfigKind.MEMORY_PROJECT)
        assertEquals(File(c.workspace.value, ".claudia/memory.md"), c.editing.value!!.file)
        assertTrue(c.saveConfig((1..41).joinToString("\n") { "- Fakt $it" }).single().contains("Zu viele Stichpunkte"))
        assertTrue(c.saveConfig("# Projekt\n\n- Tests mit ./gradlew test --offline\n").isEmpty())
        assertTrue(c.systemPrompt().contains("- Tests mit ./gradlew test --offline"))
        // Gedächtnis (global)
        c.openConfig(Claudia.ConfigKind.MEMORY_GLOBAL)
        assertTrue(c.saveConfig("- Antworten auf Deutsch\n").isEmpty())
        assertEquals(listOf("Antworten auf Deutsch"), c.memory.facts(MemoryStore.Scope.GLOBAL))
        // Abbrechen speichert nichts
        c.openConfig(Claudia.ConfigKind.MEMORY_GLOBAL); c.closeConfig()
        assertNull(c.editing.value)
        assertEquals(listOf("Antworten auf Deutsch"), c.memory.facts(MemoryStore.Scope.GLOBAL))
    }

    // ------------------------------------------------------------------ Oberfläche

    @OptIn(ExperimentalTestApi::class)
    @Test fun layerCoversConversationWithSixButtons() = runDesktopComposeUiTest(width = 1360, height = 860) {
        var clipboard = ""
        Clip.sink = { clipboard = it; true }; Clip.source = { " | eingefügt" }
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_NAV_PREFIX + "Profile & Sitzungen").performClick(); waitForIdle()
        onNodeWithContentDescription("✎ Global: 0/40 Fakten").performScrollTo().performClick(); waitForIdle()
        // Layer liegt groß über dem Gespräch (links), nicht in der Seitenleiste
        val layer = onNodeWithContentDescription(CONFIG_EDITOR).assertIsDisplayed().getBoundsInRoot()
        assertTrue("breit: $layer", layer.right - layer.left > 1360.dp - SIDE_PANE_WIDTH - 80.dp)
        assertTrue("links neben der Seitenleiste", layer.right <= 1360.dp - SIDE_PANE_WIDTH)
        val banner = onNodeWithContentDescription(CHAT_BANNER).getBoundsInRoot()       // Gespräch liegt verdeckt darunter
        assertTrue("verdeckt: $banner", banner.left >= layer.left && banner.right <= layer.right && banner.top >= layer.top && banner.bottom <= layer.bottom)
        onNodeWithText("GEDÄCHTNIS · GLOBAL").assertExists()
        // sechs Knöpfe
        listOf(EDITOR_UNDO, EDITOR_REDO, EDITOR_COPY, EDITOR_PASTE, EDITOR_CANCEL, EDITOR_SAVE).forEach { onNodeWithContentDescription(it).assertIsDisplayed() }
        onNodeWithContentDescription(EDITOR_UNDO).assertIsNotEnabled()
        // Tippen → Rückgängig → Wiederholen
        onNodeWithContentDescription(CONFIG_EDITOR_TEXT).performTextInput("- Neuer Fakt")
        waitForIdle()
        onNodeWithContentDescription(EDITOR_UNDO).assertIsEnabled().performClick(); waitForIdle()
        assertFalse(editorText().contains("Neuer Fakt"))
        onNodeWithContentDescription(EDITOR_REDO).assertIsEnabled().performClick(); waitForIdle()
        assertTrue(editorText().contains("- Neuer Fakt"))
        // Kopieren (ohne Auswahl: alles) und Einfügen aus der Zwischenablage
        onNodeWithContentDescription(EDITOR_COPY).performClick(); waitForIdle()
        assertTrue(clipboard.contains("- Neuer Fakt"))
        onNodeWithContentDescription(EDITOR_PASTE).performClick(); waitForIdle()
        assertTrue(editorText().contains(" | eingefügt"))
        // Speichern schließt den Layer und lädt sofort neu
        onNodeWithContentDescription(EDITOR_SAVE).performClick(); waitForIdle()
        onNodeWithContentDescription(CONFIG_EDITOR).assertDoesNotExist()
        assertTrue(c.memory.facts(MemoryStore.Scope.GLOBAL).single().startsWith("Neuer Fakt"))
        // Abbrechen über den Knopf
        onNodeWithContentDescription("✎ Global: 1/40 Fakten").performClick(); waitForIdle()
        onNodeWithContentDescription(EDITOR_CANCEL).performClick(); waitForIdle()
        onNodeWithContentDescription(CONFIG_EDITOR).assertDoesNotExist()
        // Katalog-Quellen und CLI-Backends öffnen sich ebenfalls im Layer
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_NAV_PREFIX + "Modelle & Katalog").performClick(); waitForIdle()
        onNodeWithContentDescription("✎ CLI-Backends bearbeiten (lokale Programme)").performScrollTo().performClick(); waitForIdle()
        onNodeWithText("CLI-BACKENDS").assertExists()
        assertTrue(editorText().contains("Claude CLI (Abo)"))
    }

    @OptIn(ExperimentalTestApi::class)
    private fun androidx.compose.ui.test.ComposeUiTest.editorText(): String =
        onNodeWithContentDescription(CONFIG_EDITOR_TEXT).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
}
