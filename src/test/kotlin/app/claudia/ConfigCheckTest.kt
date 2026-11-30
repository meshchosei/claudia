package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.ConfigChecker.Level
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.CatalogSources
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.EDITOR_APPLY
import app.claudia.ui.EDITOR_CHECK
import app.claudia.ui.EDITOR_CHECK_RESULT
import app.claudia.ui.EDITOR_UNDO
import app.claudia.ui.CONFIG_EDITOR_TEXT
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

/** „Prüfen“ im Konfig-Editor: lokale Vorab-Prüfung + LLM-Check mit geschwärzten Keys und übernehmbarem Vorschlag. */
class ConfigCheckTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }
    private val model = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")

    /** Modell-Attrappe: merkt sich die Anfrage und antwortet fest. */
    private class Llm(val answer: String) : ChatBackend {
        var seen: List<JSONObject> = emptyList()
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply { seen = messages; return ChatReply(answer, emptyList()) }
    }

    private val status = """{"providers":[{"provider":"Groq","slug":"groq","base_url":"https://api.groq.com/openai/v1","verified_protocols":["OpenAI-compatible"]}]}"""

    @Test fun catalogSourcesAreFetchedAndParsedLocally() {
        val http = FakeHttp(mapOf("https://ok.example/status.json" to HttpResult(200, status), "https://gone.example/" to HttpResult(404, "weg"),
            "https://html.example/" to HttpResult(200, "<html>keine Daten</html>")))
        val local = File(tmp.newFolder(), "eigen.json").apply { writeText(status) }
        val text = "# Quellen\nstatus https://ok.example/status.json\nstatus https://gone.example/s.json\nstatus https://html.example/x.json\n" +
            "status https://offline.example/s.json\nstatus ${local.toURI()}\n# status https://abgeschaltet.example/x.json\nkaputt\n"
        val f = ConfigChecker(http).local(Claudia.ConfigKind.CATALOG_SOURCES, text)
        fun at(line: Int) = f.single { it.line == line }
        assertEquals(Level.OK, at(2).level); assertTrue(at(2).message, at(2).message.contains("1 Anbieter"))
        assertEquals(Level.ERROR, at(3).level); assertTrue(at(3).message.startsWith("HTTP 404"))
        assertEquals(Level.ERROR, at(4).level); assertTrue(at(4).message.contains("nicht im Format"))
        assertEquals(Level.ERROR, at(5).level); assertTrue(at(5).message.startsWith("Nicht erreichbar"))
        assertEquals(Level.OK, at(6).level)
        assertEquals(Level.ERROR, at(8).level)                                          // Syntaxfehler mit Zeilennummer
        assertTrue(http.requests.none { it.first.contains("abgeschaltet") })            // abgeschaltete Quellen werden nicht abgerufen
        assertEquals(Level.WARN, ConfigChecker(http).local(Claudia.ConfigKind.CATALOG_SOURCES, "# alles aus\n").single().level)
    }

    @Test fun cliProgramsAreLookedUpInPath() {
        val bin = tmp.newFolder("bin")
        File(bin, "claude").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        val c = ConfigChecker(FakeHttp(), env = mapOf("PATH" to bin.path), home = tmp.newFolder())
        val text = "Claude CLI | claude-sonnet=sonnet | claude -p --model {model} {prompt}\nCodex CLI | gpt-5-codex | codex exec -m {model}\nOhne Modell | x | claude --fest\n"
        val f = c.local(Claudia.ConfigKind.CLI_BACKENDS, text)
        assertTrue(f.any { it.level == Level.OK && it.line == 1 && it.message.contains("${bin.path}/claude") })
        assertTrue(f.any { it.level == Level.WARN && it.line == 2 && it.message.contains("„codex“ nicht gefunden") })
        assertTrue(f.any { it.level == Level.INFO && it.line == 2 && it.message.contains("stdin") })
        assertTrue(f.any { it.level == Level.WARN && it.line == 3 && it.message.contains("kein {model}") })
    }

    @Test fun memoryLimitsAndSecretsAreFlagged() {
        val text = "# Projekt\n- Build: ./gradlew test\n- Key: sk-or-v1-0123456789abcdef0123456789\nfreier Text\n- " + "x".repeat(250) + "\n"
        val f = ConfigChecker(FakeHttp()).local(Claudia.ConfigKind.MEMORY_PROJECT, text)
        assertTrue(f.any { it.level == Level.OK && it.message == "3/40 Stichpunkte" })
        assertTrue(f.any { it.level == Level.WARN && it.line == 3 && it.message.contains("Geheimnis") })
        assertTrue(f.any { it.level == Level.INFO && it.line == 4 })
        assertTrue(f.any { it.level == Level.ERROR && it.line == 5 })
    }

    @Test fun llmGetsRedactedTextAndFindingsAndMaySuggestAFullFile() = runBlocking {
        val bin = tmp.newFolder("bin")
        val c = ConfigChecker(FakeHttp(), env = mapOf("PATH" to bin.path), home = tmp.newFolder())
        val text = "Mein LLM | m1 | mein-llm --api-key sk-abcdefghijklmnopqrstuvwxyz123456 --url https://x.example/v1?key=GEHEIM123 {prompt}\n"
        val llm = Llm("- Programm fehlt im PATH.\n- Besser {model} nutzen.\n```text\nMein LLM | m1 | mein-llm --model {model} {prompt}\n```")
        val r = c.check(Claudia.ConfigKind.CLI_BACKENDS, "cli_backends.txt", text, model, llm)
        val sent = llm.seen.joinToString("\n") { it.getString("content") }
        assertFalse(sent, sent.contains("abcdefghijklmnopqrstuvwxyz") || sent.contains("GEHEIM123"))   // Keys geschwärzt
        assertTrue(sent.contains("cli_backends.txt") && sent.contains("Name | Modelle | Befehl") && sent.contains("WARN (Zeile 1)"))
        assertEquals("qwen2.5-coder:7b", r.llmModel)
        assertEquals("- Programm fehlt im PATH.\n- Besser {model} nutzen.", r.llmAnswer)
        assertEquals("Mein LLM | m1 | mein-llm --model {model} {prompt}\n", r.suggestion)
        assertEquals(Level.WARN, r.worst)
        // Vorschlag mit geschwärzten Stellen oder ohne Änderung wird nicht angeboten (Keys gingen sonst verloren)
        assertNull(c.check(Claudia.ConfigKind.CLI_BACKENDS, "f", text, model, Llm("ok\n```\nX | m | x --key •••\n```")).suggestion)
        assertNull(c.check(Claudia.ConfigKind.MEMORY_GLOBAL, "f", "- a\n", model, Llm("passt\n```\n- a\n```")).suggestion)
        // ohne Modell: nur lokal; Modellfehler werden gemeldet
        assertTrue(c.check(Claudia.ConfigKind.MEMORY_GLOBAL, "f", "- a\n", null, null).llmError!!.contains("nur lokale Prüfung"))
        val failing = object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply = throw app.claudia.llm.LlmException("HTTP 429", 429) }
        assertTrue(c.check(Claudia.ConfigKind.MEMORY_GLOBAL, "f", "- a\n", model, failing).llmError!!.contains("HTTP 429"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun checkButtonShowsResultAndAppliesSuggestion() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val llm = Llm("- Fakt 2 ist doppelt.\n```text\n# Gedächtnis\n\n- Fakt 1\n```")
        val home = tmp.newFolder("home")
        val c = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), llm, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder("ws")); it.selectModel(model) }
        c.memory.saveText(app.claudia.agent.MemoryStore.Scope.GLOBAL, "# Gedächtnis\n\n- Fakt 1\n- Fakt 1 doppelt\n")
        c.openConfig(Claudia.ConfigKind.MEMORY_GLOBAL)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(EDITOR_CHECK).assertIsDisplayed().performClick()
        waitUntil(5000) { runCatching { onNodeWithText("Einschätzung von qwen2.5-coder:7b:").assertExists() }.isSuccess }
        onNodeWithContentDescription(EDITOR_CHECK_RESULT).assertIsDisplayed()
        onNodeWithText("2/40 Stichpunkte", substring = true).assertExists()
        onNodeWithText("- Fakt 2 ist doppelt.").assertExists()
        onNodeWithContentDescription(EDITOR_APPLY).performClick(); waitForIdle()
        assertEquals("# Gedächtnis\n\n- Fakt 1\n", text())
        onNodeWithContentDescription(EDITOR_APPLY).assertDoesNotExist()
        onNodeWithContentDescription(EDITOR_UNDO).performClick(); waitForIdle()       // Übernahme ist rückgängig zu machen
        assertTrue(text().contains("- Fakt 1 doppelt"))
    }

    @OptIn(ExperimentalTestApi::class)
    private fun androidx.compose.ui.test.ComposeUiTest.text(): String =
        onNodeWithContentDescription(CONFIG_EDITOR_TEXT).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
}
