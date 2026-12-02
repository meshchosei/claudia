package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.input.key.Key
import app.claudia.agent.HistoryEvent
import app.claudia.agent.SlashCommands
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.HELP_BUTTON
import app.claudia.ui.HELP_CLOSE
import app.claudia.ui.HELP_ENTRY
import app.claudia.ui.HELP_LAYER
import app.claudia.ui.HELP_NAV
import app.claudia.ui.HELP_SEARCH
import app.claudia.ui.SLASH_SUGGEST
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Eigene /befehle (global + Projekt, {{input}}), Beispiel-Befehle beim Erststart, /help im Gespräch und das Hilfe-Overlay. */
class SlashCommandsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    @Test fun seedsExamplesOnlyOnFirstStart() {
        val dir = File(tmp.root, "cfg/commands")
        val s = SlashCommands(dir) { null }
        assertTrue(s.seed())
        assertEquals(listOf("git-summary", "review", "status"), s.list().map { it.name })
        assertTrue(File(dir, "review.md").readText().contains("{{input}}"))
        // gelöschte Beispiele kommen nicht wieder: der Ordner existiert
        File(dir, "status.md").delete()
        assertFalse(s.seed())
        assertEquals(listOf("git-summary", "review"), s.list().map { it.name })
    }

    @Test fun parseExpandsTemplatesWithInputProjectOverridesGlobal() {
        val global = tmp.newFolder("global"); val ws = tmp.newFolder("ws")
        File(global, "deb.txt").writeText("Baue das .deb neu und kopiere es nach {{input}}.")
        File(global, "review.md").writeText("# Review\nPrüfe die Änderungen.\nFokus: {{input}}\n")
        File(global, "plain.md").writeText("Zeige den Status.")
        File(global, "Bad Name.md").writeText("x"); File(global, "notes.json").writeText("{}")
        val s = SlashCommands(global) { ws }
        assertEquals(listOf("deb", "plain", "review"), s.list().map { it.name })
        assertEquals("Baue das .deb neu und kopiere es nach /mnt/bunker.", (s.parse("/deb /mnt/bunker") as SlashCommands.Result.Prompt).text)
        assertEquals("# Review\nPrüfe die Änderungen.\nFokus: Sicherheit", (s.parse("/review Sicherheit") as SlashCommands.Result.Prompt).text)
        // ohne Zusatztext fällt die Platzhalter-Zeile weg
        assertEquals("# Review\nPrüfe die Änderungen.", (s.parse("/review") as SlashCommands.Result.Prompt).text)
        // ohne Platzhalter wird der Zusatztext angehängt; Groß-/Kleinschreibung egal
        assertEquals("Zeige den Status.\n\nnur kurz", (s.parse("/PLAIN nur kurz") as SlashCommands.Result.Prompt).text)
        // Projekt (.claudia/commands) hat Vorrang
        File(ws, ".claudia/commands").mkdirs(); File(ws, ".claudia/commands/review.md").writeText("Projekt-Review: {{input}}")
        val p = s.parse("/review x") as SlashCommands.Result.Prompt
        assertEquals("Projekt-Review: x", p.text); assertTrue(p.command.project)
        assertEquals("Review", SlashCommands(global) { null }.find("review")!!.summary)
        // eingebaut, unbekannt, kein Befehl
        assertEquals(SlashCommands.Result.Help, s.parse("/help"))
        assertEquals(SlashCommands.Result.Unknown("gibtsnicht"), s.parse("/gibtsnicht bitte"))
        assertEquals(SlashCommands.Result.None, s.parse("/etc/hosts anzeigen"))
        assertEquals(SlashCommands.Result.None, s.parse("Bitte /review ausführen"))
    }

    private fun claudia(prompts: MutableList<String>): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        return Claudia(Config(tmp.newFolder()), http, object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                prompts += messages.last { it.optString("role") == "user" }.optString("content"); return ChatReply("erledigt", emptyList())
            }
        }, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), discovery = { LlmDiscovery(http, home, env = emptyMap()) })
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    @Test fun chatInputRunsCommandsAndHelpListsThem() {
        val prompts = mutableListOf<String>()
        val c = claudia(prompts)
        assertTrue(c.slash.seed())
        // /help: Liste im Gespräch, nichts an das Modell
        assertTrue(c.sendWithAttachments("/help"))
        val help = c.history.events.value.last()
        assertEquals(HistoryEvent.Kind.SYSTEM, help.kind)
        listOf("/review", "/status", "/git-summary", "/help", "{{input}}", "F1").forEach { assertTrue("$it fehlt:\n${help.text}", help.text.contains(it)) }
        assertTrue(prompts.isEmpty())
        // /review mit Zusatztext → ausgefüllte Vorlage als Aufgabe
        assertTrue(c.sendWithAttachments("/review nur die Tests"))
        val t0 = System.currentTimeMillis(); while (c.busy.value && System.currentTimeMillis() - t0 < 5000) Thread.sleep(20)
        assertTrue(prompts.single().contains("Code-Review") && prompts.single().contains("Zusätzlicher Fokus: nur die Tests"))
        assertTrue(c.history.events.value.any { it.text.startsWith("Befehl /review → Vorlage") })
        // unbekannt → Fehler, nichts gesendet, Eingabe bleibt
        assertFalse(c.sendWithAttachments("/gibtsnicht"))
        assertTrue(c.history.events.value.last().text.contains("/help"))
        assertEquals(1, prompts.size)
        // GUI-Start legt die Beispiele an (Ordner fehlte)
        val fresh = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder()).also { apps += it }
        fresh.start()
        assertEquals(listOf("git-summary", "review", "status"), fresh.slash.list().map { it.name })
    }

    @Test fun helpTextsCoverToolsCommandsAndHandbook() {
        val c = claudia(mutableListOf()); c.slash.seed()
        val s = Help.sections(c)
        val all = s.flatMap { it.entries.map { e -> e.key } }
        listOf("/review", "/help", "Strg+Enter", "F1", "fetch_url", "run_shell", "mcp_add_server", "delegate_task", "claudia_hello", "clone_status",
            "~/.config/claudia/commands/").forEach { assertTrue("$it fehlt in der Hilfe", it in all) }
        assertTrue(s.single { it.block != null }.block!!.contains("--strict-port"))
        val hb = Help.handbook()
        assertNotNull("HANDBUCH.md nicht eingebettet", hb)
        listOf("fetch_url", "/review", "--headless", "--strict-port", "clone_status", "memory.md", "mcp_defaults_initialized", "systemd", "Strg+Enter")
            .forEach { assertTrue("Handbuch ohne $it", hb!!.contains(it)) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun helpOverlayOpensViaButtonAndF1AndSearches() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia(mutableListOf()); c.slash.seed()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(HELP_LAYER).assertDoesNotExist()
        onNodeWithContentDescription(HELP_BUTTON).assertIsDisplayed().performClick(); waitForIdle()
        onNodeWithContentDescription(HELP_LAYER).assertIsDisplayed()
        // „?“ öffnet direkt das Handbuch; die übrigen Abschnitte bleiben über die Navigation erreichbar
        onNodeWithText("CLAUDiA – Handbuch").assertExists()
        onNodeWithContentDescription(HELP_NAV + "Eigene /befehle").performClick(); waitForIdle()
        onNodeWithContentDescription(HELP_ENTRY + "/review").assertExists()
        onNodeWithContentDescription(HELP_NAV + "Werkzeuge der Schwester").performClick(); waitForIdle()
        onNodeWithContentDescription(HELP_ENTRY + "fetch_url").assertExists()
        onNodeWithContentDescription(HELP_SEARCH).performTextInput("strict-port"); waitForIdle()
        assertTrue("Treffer aus Kommandozeile und Handbuch", onAllNodes(androidx.compose.ui.test.hasText("--strict-port", substring = true)).fetchSemanticsNodes().size >= 2)
        onNodeWithContentDescription(HELP_CLOSE).performClick(); waitForIdle()
        onNodeWithContentDescription(HELP_LAYER).assertDoesNotExist()
        // F1 (im Eingabefeld) öffnet, Esc schließt
        val field = onAllNodes(androidx.compose.ui.test.hasSetTextAction()).onFirst()
        field.performClick(); waitForIdle()
        field.performKeyInput { pressKey(Key.F1) }; waitForIdle()
        onNodeWithContentDescription(HELP_LAYER).assertExists()
        onNodeWithContentDescription(HELP_LAYER).performKeyInput { pressKey(Key.Escape) }; waitForIdle()
        onNodeWithContentDescription(HELP_LAYER).assertDoesNotExist()
        // Vorschläge über dem Eingabefeld bei „/re“
        field.performTextInput("/re"); waitForIdle()
        onNodeWithContentDescription(SLASH_SUGGEST + "/review").assertExists().performClick(); waitForIdle()
        onNodeWithText("/review ").assertExists()
    }
}
