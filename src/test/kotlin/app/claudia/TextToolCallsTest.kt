package app.claudia

import app.claudia.agent.AgentLoop
import app.claudia.agent.History
import app.claudia.agent.HistoryEvent.Kind
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.TextToolCalls
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.EditFileTool
import app.claudia.tools.FileGuard
import app.claudia.tools.ReadFileTool
import app.claudia.tools.ToolRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Werkzeugaufrufe als JSON im Antworttext (lokale Ollama-Modelle). */
class TextToolCallsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val known = setOf("read_file", "list_dir", "edit_file")

    @Test fun bareJson() {
        val c = TextToolCalls.parse("""{"name": "read_file", "arguments": {"path": "README.md"}}""", known).single()
        assertEquals("read_file", c.name); assertEquals("README.md", c.arguments.getString("path"))
        // nackt mitten im Text, mit Klammern in Strings
        val d = TextToolCalls.parse("Ich lese die Datei:\n{\"name\":\"read_file\",\"arguments\":{\"path\":\"a{b}.kt\"}}\nDanach antworte ich.", known).single()
        assertEquals("a{b}.kt", d.arguments.getString("path"))
    }

    @Test fun fencedJsonBlock() {
        val text = "Gern!\n```json\n{\n  \"name\": \"list_dir\",\n  \"arguments\": {\"path\": \".\"}\n}\n```"
        val c = TextToolCalls.parse(text, known).single()
        assertEquals("list_dir", c.name); assertEquals(".", c.arguments.getString("path"))
        assertEquals("list_dir", TextToolCalls.parse("```\n{\"name\":\"list_dir\",\"arguments\":{}}\n```", known).single().name)
    }

    @Test fun toolCallTagsIncludingSeveralAndUnclosed() {
        val text = """<tool_call>{"name": "read_file", "arguments": {"path": "a.kt"}}</tool_call>
            <tool_call>
            {"name": "read_file", "arguments": "{\"path\": \"b.kt\"}"}
            </tool_call>"""
        val calls = TextToolCalls.parse(text, known)
        assertEquals(listOf("a.kt", "b.kt"), calls.map { it.arguments.getString("path") })
        assertEquals(listOf("text_call_0", "text_call_1"), calls.map { it.id })
        // Tag ohne Abschluss (abgeschnittene Antwort)
        assertEquals("c.kt", TextToolCalls.parse("<tool_call>\n{\"name\":\"read_file\",\"arguments\":{\"path\":\"c.kt\"}}", known).single().arguments.getString("path"))
    }

    @Test fun variantsParametersFunctionWrapperAndList() {
        assertEquals("x", TextToolCalls.parse("""{"name":"read_file","parameters":{"path":"x"}}""", known).single().arguments.getString("path"))
        assertEquals("y", TextToolCalls.parse("""{"type":"function","function":{"name":"read_file","arguments":{"path":"y"}}}""", known).single().arguments.getString("path"))
        assertEquals(2, TextToolCalls.parse("""[{"name":"list_dir","arguments":{}},{"name":"read_file","arguments":{"path":"z"}}]""", known).size)
        assertEquals(0, TextToolCalls.parse("""{"name":"list_dir"}""", known).single().arguments.length())
    }

    @Test fun ignoresUnknownToolsInvalidJsonAndPlainAnswers() {
        assertTrue(TextToolCalls.parse("""{"name": "rm_everything", "arguments": {}}""", known).isEmpty())
        assertTrue(TextToolCalls.parse("""{"name": "read_file", "arguments": {"path": """, known).isEmpty())
        assertTrue(TextToolCalls.parse("""{"name": "read_file", "arguments": 42}""", known).isEmpty())
        assertTrue(TextToolCalls.parse("Die Konfiguration ist {\"port\": 8080} – fertig.", known).isEmpty())
        assertTrue(TextToolCalls.parse("Hallo!", known).isEmpty())
        assertTrue(TextToolCalls.parse(null, known).isEmpty())
    }

    @Test fun tagWinsOverDuplicateBareJson() {
        // derselbe Aufruf im Tag und (durch das Tag) nackt im Text → nur einmal
        assertEquals(1, TextToolCalls.parse("<tool_call>{\"name\":\"list_dir\",\"arguments\":{}}</tool_call>", known).size)
    }

    // ------------------------------------------------------------------ in der Agenten-Schleife

    private class Script(vararg replies: ChatReply) : ChatBackend {
        val queue = ArrayDeque(replies.toList()); val seen = mutableListOf<List<JSONObject>>()
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            seen += messages.map { JSONObject(it.toString()) }
            return queue.removeFirstOrNull() ?: ChatReply("fertig", emptyList())
        }
    }

    private fun loop(script: Script, asked: MutableList<ConfirmRequest>, allow: Boolean = true): Triple<AgentLoop, History, File> {
        val ws = tmp.newFolder("ws"); File(ws, "main.kt").writeText("fun main() = println(\"hi\")\n")
        val g = FileGuard({ ws }, tmp.root)
        val h = History()
        return Triple(AgentLoop(script, ToolRegistry(listOf(ReadFileTool(g), EditFileTool(g))), { asked += it; allow }, h, { "S" }), h, ws)
    }

    @Test fun agentExecutesTextToolCallOfLocalModel() = runBlocking {
        val s = Script(ChatReply("```json\n{\"name\": \"read_file\", \"arguments\": {\"path\": \"main.kt\"}}\n```", emptyList()), ChatReply("Gibt hi aus.", emptyList()))
        val asked = mutableListOf<ConfirmRequest>()
        val (agent, h, _) = loop(s, asked)
        assertEquals("Gibt hi aus.", agent.run("Was macht main.kt?", LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")))
        val toolMsg = s.seen[1].last()
        assertEquals("tool", toolMsg.getString("role")); assertTrue(toolMsg.getString("content").contains("println"))
        assertEquals("read_file", s.seen[1][s.seen[1].size - 2].getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("name"))
        assertTrue(h.events.value.any { it.kind == Kind.TOOL_CALL && it.tool == "read_file" })
    }

    @Test fun textToolCallGoesThroughConfirmation() = runBlocking {
        val s = Script(ChatReply("<tool_call>{\"name\":\"edit_file\",\"arguments\":{\"path\":\"main.kt\",\"old_text\":\"hi\",\"new_text\":\"hallo\"}}</tool_call>", emptyList()),
            ChatReply("Okay.", emptyList()))
        val asked = mutableListOf<ConfirmRequest>()
        val (agent, _, ws) = loop(s, asked, allow = false)
        agent.run("Ändere hi", LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        assertEquals("edit_file", asked.single().tool)
        assertTrue(File(ws, "main.kt").readText().contains("\"hi\""))
        assertTrue(s.seen[1].last().getString("content").contains("Vom Nutzer abgelehnt"))
    }

    @Test fun claudeCliAnswersAreNeverParsedAsToolCalls() = runBlocking {
        val text = "{\"name\": \"read_file\", \"arguments\": {\"path\": \"main.kt\"}}"
        val s = Script(ChatReply(text, emptyList()))
        val (agent, h, _) = loop(s, mutableListOf())
        assertEquals(text, agent.run("Zeig ein Beispiel", LlmModel(Provider("CLAUDE_CLI", "Claude CLI (Abo)", "/usr/bin/claude", cli = app.claudia.llm.CliSpec(listOf("/usr/bin/claude"))), "claude-sonnet", free = false)))
        assertTrue(h.events.value.none { it.kind == Kind.TOOL_CALL })
    }
}
