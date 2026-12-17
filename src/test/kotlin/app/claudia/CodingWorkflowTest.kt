package app.claudia

import app.claudia.agent.AgentLoop
import app.claudia.agent.History
import app.claudia.agent.HistoryEvent.Kind
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ToolCall
import app.claudia.tools.EditFileTool
import app.claudia.tools.EditHints
import app.claudia.tools.FileGuard
import app.claudia.tools.ReadFileTool
import app.claudia.tools.ToolRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Coding-Workflow im System-Prompt, Schrittlimit und verständliche edit_file-Fehler. */
class CodingWorkflowTest {
    @get:Rule val tmp = TemporaryFolder()
    private var app: Claudia? = null
    @After fun tearDown() { app?.shutdown() }
    private val model = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")

    @Test fun systemPromptContainsMandatoryCodingWorkflow() {
        val c = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder())
            .also { app = it; it.setWorkspace(tmp.newFolder("ws")) }
        val p = c.systemPrompt()
        assertTrue(p.contains("CODING-WORKFLOW – verbindlich"))
        // die vier Schritte in dieser Reihenfolge
        val steps = listOf("1. Inspizieren", "2. Umsetzen", "3. Bauen & testen", "4. Abschluss").map { p.indexOf(it) }
        assertTrue("Schritte fehlen/Reihenfolge: $steps", steps.all { it >= 0 } && steps == steps.sorted())
        listOf("list_dir", "search_files", "read_file", "write_file", "edit_file", "run_shell", "./gradlew test", "pytest", "npm test", "cargo test",
            "NIEMALS nur Code-Blöcke", "bis Build und", "Tests grün").forEach { assertTrue("fehlt: $it", p.contains(it)) }
        // eingebettet ohne kaputte Einrückung (trimIndent des Gesamt-Prompts)
        assertTrue(p.lines().none { it.startsWith("            CODING") })
    }

    @Test fun defaultStepLimitAllowsAtLeast25ToolRounds() = runBlocking {
        assertTrue(AgentLoop.DEFAULT_MAX_STEPS >= 25)
        // 25 Werkzeug-Runden (Lesen/Schreiben/Testen …), dann Abschluss – darf nicht abbrechen
        var round = 0
        val llm = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply =
                if (++round <= 25) ChatReply(null, listOf(ToolCall("c$round", "read_file", JSONObject().put("path", "main.kt").put("round", round))))
                else ChatReply("Fertig: main.kt gelesen, Tests grün.", emptyList())
        }
        val ws = tmp.newFolder("ws"); File(ws, "main.kt").writeText("fun main() {}\n")
        val h = History()
        val loop = AgentLoop(llm, ToolRegistry(listOf(ReadFileTool(FileGuard({ ws }, tmp.root)))), { true }, h, { "S" })
        assertEquals("Fertig: main.kt gelesen, Tests grün.", loop.run("Aufgabe", model))
        assertEquals(25, h.events.value.count { it.kind == Kind.TOOL_CALL })
        assertTrue(h.events.value.none { it.kind == Kind.ERROR })
    }

    @Test fun stepLimitStillStopsEndlessLoops() = runBlocking {
        var calls = 0
        val endless = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                calls++; return ChatReply(null, listOf(ToolCall("x", "nix", JSONObject().put("n", calls))))
            }
        }
        val answer = AgentLoop(endless, ToolRegistry(emptyList()), { true }, History(), { "S" }).run("los", model)
        assertTrue(answer, answer.startsWith("Abgebrochen: mehr als ${AgentLoop.DEFAULT_MAX_STEPS} Schritte"))
        assertEquals(AgentLoop.DEFAULT_MAX_STEPS, calls)
    }

    // ------------------------------------------------------------------ edit_file-Fehler

    private val kt = "class A {\n    fun a() {\n        println(\"a\")\n    }\n\n    fun b() {\n        println(\"b\")\n    }\n}\n"

    @Test fun indentationMismatchNamesLinesAndShowsActualText() = runBlocking {
        val ws = tmp.newFolder("ws"); val f = File(ws, "A.kt").apply { writeText(kt) }
        val tool = EditFileTool(FileGuard({ ws }, tmp.root))
        // Modell hat die Einrückung verloren
        val out = tool.run(JSONObject().put("path", "A.kt").put("old_text", "fun b() {\n    println(\"b\")\n}").put("new_text", "fun b() = Unit"))
        assertTrue(out.isError)
        assertTrue(out.text, out.text.contains("abweichende Einrückung") && out.text.contains("Zeile 6–8"))
        assertTrue(out.text, out.text.contains("    6│    fun b() {") && out.text.contains("    7│        println(\"b\")"))
        assertEquals(kt, f.readText())
        // mit der genannten Einrückung klappt es
        val ok = tool.run(JSONObject().put("path", "A.kt").put("old_text", "    fun b() {\n        println(\"b\")\n    }").put("new_text", "    fun b() = Unit"))
        assertTrue(ok.text, !ok.isError && f.readText().contains("    fun b() = Unit"))
    }

    @Test fun ambiguousAndMissingTextNameLineNumbers() {
        val dup = EditHints.explain(kt, "println", EditHints.occurrences(kt, "println"), "A.kt")
        assertTrue(dup, dup.contains("2× in A.kt") && dup.contains("Zeilen 3, 7"))
        val missing = EditHints.explain(kt, "fun a() {\n        println(\"x\")", 0, "A.kt")
        assertTrue(missing, missing.contains("nicht vor") && missing.contains("Zeile 2") && missing.contains("    3│        println(\"a\")"))
        assertTrue(EditHints.explain(kt, "gibt es nicht", 0, "A.kt").contains("read_file"))
        assertEquals(listOf(2..4), EditHints.indentationMatches(kt, "fun a() {\n\tprintln(\"a\")\n}"))
    }
}
