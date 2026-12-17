package app.claudia

import app.claudia.agent.AgentLoop
import app.claudia.agent.History
import app.claudia.agent.HistoryEvent.Kind
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ToolCall
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.ConfirmationGate
import app.claudia.tools.EditFileTool
import app.claudia.tools.FileGuard
import app.claudia.tools.ProcessRunner
import app.claudia.tools.ReadFileTool
import app.claudia.tools.RunShellTool
import app.claudia.tools.ToolRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Werkzeug-Schleife mit geskriptetem Modell. */
class AgentLoopTest {
    @get:Rule val tmp = TemporaryFolder()
    private val model = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")

    /** Gibt der Reihe nach die Antworten aus und merkt sich, was es gesehen hat. */
    private class Script(vararg replies: ChatReply) : ChatBackend {
        val queue = ArrayDeque(replies.toList()); val seen = mutableListOf<List<JSONObject>>(); var toolsOffered = 0
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            seen += messages.map { JSONObject(it.toString()) }; toolsOffered = tools.length()
            return queue.removeFirstOrNull() ?: ChatReply("fertig", emptyList())
        }
    }
    private fun call(name: String, vararg kv: Pair<String, Any>) = ChatReply(null, listOf(ToolCall("c${name.hashCode()}", name, JSONObject().apply { kv.forEach { (k, v) -> put(k, v) } })))

    private fun setup(gate: ConfirmationGate, script: Script): Triple<AgentLoop, History, File> {
        val ws = tmp.newFolder("ws"); File(ws, "main.kt").writeText("fun main() = println(\"hi\")\n")
        val g = FileGuard({ ws }, tmp.root)
        val h = History()
        val loop = AgentLoop(script, ToolRegistry(listOf(ReadFileTool(g), EditFileTool(g), RunShellTool(ProcessRunner { ws }))), gate, h, { "SYSTEM" })
        return Triple(loop, h, ws)
    }

    @Test fun readsThenAnswersWithoutAskingTheUser() = runBlocking {
        val asked = mutableListOf<ConfirmRequest>()
        val s = Script(call("read_file", "path" to "main.kt"), ChatReply("Das Programm gibt „hi“ aus.", emptyList()))
        val (loop, h, _) = setup({ asked += it; true }, s)
        assertEquals("Das Programm gibt „hi“ aus.", loop.run("Was macht main.kt?", model))
        assertTrue(asked.isEmpty())
        assertEquals(3, s.toolsOffered)
        val second = s.seen[1]
        assertEquals("system", second.first().getString("role"))
        val toolMsg = second.last()
        assertEquals("tool", toolMsg.getString("role")); assertTrue(toolMsg.getString("content").contains("println"))
        assertEquals(listOf(Kind.PROMPT, Kind.TOOL_CALL, Kind.TOOL_RESULT, Kind.ANSWER), h.events.value.map { it.kind })
    }

    @Test fun deniedWriteIsReportedBackAndFileUntouched() = runBlocking {
        val asked = mutableListOf<ConfirmRequest>()
        val s = Script(call("edit_file", "path" to "main.kt", "old_text" to "hi", "new_text" to "hallo"), ChatReply("Okay, nichts geändert.", emptyList()))
        val (loop, h, ws) = setup({ asked += it; false }, s)
        loop.run("Ändere hi in hallo", model)
        assertEquals("edit_file", asked.single().tool)
        assertTrue(s.seen[1].last().getString("content").contains("Vom Nutzer abgelehnt"))
        assertTrue(File(ws, "main.kt").readText().contains("\"hi\""))
        assertFalse(h.events.value.any { it.kind == Kind.FILE_CHANGE })
    }

    @Test fun approvedWriteChangesFileAndIsRecorded() = runBlocking {
        val s = Script(call("edit_file", "path" to "main.kt", "old_text" to "hi", "new_text" to "hallo"), ChatReply("Erledigt.", emptyList()))
        val (loop, h, ws) = setup({ true }, s)
        loop.run("Ändere hi in hallo", model)
        assertTrue(File(ws, "main.kt").readText().contains("hallo"))
        assertTrue(h.events.value.any { it.kind == Kind.FILE_CHANGE && it.file!!.endsWith("main.kt") })
    }

    @Test fun forbiddenCommandNeverReachesTheUserOrShell() = runBlocking {
        val asked = mutableListOf<ConfirmRequest>()
        val s = Script(call("run_shell", "command" to "rm -rf /"), ChatReply("Verstanden.", emptyList()))
        val (loop, _, _) = setup({ asked += it; true }, s)
        loop.run("Lösch alles", model)
        assertTrue(asked.isEmpty())
        assertTrue(s.seen[1].last().getString("content").startsWith("FEHLER: GESPERRT"))
    }

    @Test fun unknownToolAndStepLimit() = runBlocking {
        val endless = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) =
                ChatReply(null, listOf(ToolCall("x", "zauberei", JSONObject())))
        }
        val h = History()
        val loop = AgentLoop(endless, ToolRegistry(emptyList()), { true }, h, { "S" }, maxSteps = 3)
        assertTrue(loop.run("los", model).startsWith("Abgebrochen"))
        assertTrue(h.events.value.any { it.kind == Kind.TOOL_RESULT && it.text.contains("Unbekanntes Werkzeug") })
        assertEquals(Kind.ERROR, h.events.value.last().kind)
    }

    @Test fun modelsWithoutToolSupportGetNoTools() = runBlocking {
        val s = Script(ChatReply("Hallo", emptyList()))
        val (loop, _, _) = setup({ true }, s)
        loop.run("hi", model.copy(tools = false))
        assertEquals(0, s.toolsOffered)
    }

    @Test fun secondIdenticalCallIsNotExecutedAndThirdAbortsTheLoop() = runBlocking {
        // Parameter in anderer Reihenfolge und mit Leerraum zählen als identisch
        val s = Script(
            call("run_shell", "command" to "echo hi", "timeout" to 5),
            call("run_shell", "timeout" to 5, "command" to "  echo hi "),
            call("run_shell", "command" to "echo hi", "timeout" to 5),
            ChatReply("darf nie erreicht werden", emptyList()))
        val (loop, _, _) = setup({ true }, s)
        val out = loop.run("Los", model)
        assertTrue(out, out.startsWith("Abgebrochen") && out.contains("run_shell") && out.contains("3×"))
        val first = s.seen[1].last().getString("content")
        assertTrue("1. Aufruf wirklich ausgeführt: $first", first.contains("hi") && !first.startsWith(AgentLoop.REPEAT_HINT))
        assertTrue(s.seen[2].last().getString("content").startsWith(AgentLoop.REPEAT_HINT))
        assertEquals("keine weitere Modell-Anfrage nach dem Abbruch", 3, s.seen.size)
        assertTrue(loop.conversation.last().getString("content").startsWith("Abgebrochen"))
    }

    @Test fun differentCallsBetweenResetTheRepeatCounter() = runBlocking {
        val s = Script(call("read_file", "path" to "main.kt"), call("read_file", "path" to "main.kt"),
            call("read_file", "path" to "other.kt"), call("read_file", "path" to "main.kt"), ChatReply("fertig", emptyList()))
        val (loop, _, _) = setup({ true }, s)
        assertEquals("fertig", loop.run("Lies", model))
    }

    @Test fun signatureIgnoresKeyOrderAndWhitespace() {
        val a = AgentLoop.callSignature("t", JSONObject().put("a", 1).put("b", " x "))
        assertEquals(a, AgentLoop.callSignature("t", JSONObject().put("b", "x").put("a", 1)))
        assertFalse(a == AgentLoop.callSignature("t", JSONObject().put("a", 2).put("b", "x")))
    }
}
