package app.claudia

import app.claudia.agent.AgentLoop
import app.claudia.agent.History
import app.claudia.core.Config
import app.claudia.llm.CliBackends
import app.claudia.llm.CliChat
import app.claudia.llm.CliProgress
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.tools.ToolRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * v0.9.17: an-/abschaltbarer Live-Fortschritt für `claude -p` (`--output-format stream-json --verbose`): Werkzeugschritte
 * erscheinen als `CLI · Read App.kt` in der Statusanzeige, die Antwort ist der `result`-Text (Fallback: normaler Text).
 */
class Release0917Test {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun versionIs0917() {
        assertEquals("0.9.18", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.18\""))
        assertEquals("# CLAUDiA v0.9.18", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.18"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.18\""))
        assertTrue(File("README.md").readText().contains("cli_live_progress=false"))
    }

    // ------------------------------------------------------------------ stream-json → Statuszeilen

    private fun toolUse(name: String, input: JSONObject) = JSONObject().put("type", "assistant").put("message", JSONObject()
        .put("content", JSONArray().put(JSONObject().put("type", "tool_use").put("id", "t1").put("name", name).put("input", input)))).toString()

    @Test fun parsesToolStepsFromStreamJson() {
        assertEquals("CLI · Read App.kt", CliBackends.streamStatus(toolUse("Read", JSONObject().put("file_path", "/home/u/claudia/src/main/kotlin/app/claudia/ui/App.kt"))))
        assertEquals("CLI · Edit CloneWizard.kt", CliBackends.streamStatus(toolUse("Edit", JSONObject().put("file_path", "/p/CloneWizard.kt").put("old_string", "a"))))
        assertEquals("CLI · Write Neu.kt", CliBackends.streamStatus(toolUse("Write", JSONObject().put("file_path", "src/Neu.kt"))))
        assertEquals("CLI · Bash ./gradlew test", CliBackends.streamStatus(toolUse("Bash", JSONObject().put("command", "./gradlew   test\n"))))
        assertEquals("CLI · Grep streamStatus", CliBackends.streamStatus(toolUse("Grep", JSONObject().put("pattern", "streamStatus"))))
        assertEquals("CLI · TodoWrite", CliBackends.streamStatus(toolUse("TodoWrite", JSONObject().put("todos", JSONArray()))))
        assertEquals("CLI · mcp__x__y https://a.b", CliBackends.streamStatus(toolUse("mcp__x__y", JSONObject().put("url", "https://a.b"))))
        val long = CliBackends.streamStatus(toolUse("Bash", JSONObject().put("command", "echo " + "x".repeat(200))))!!
        assertTrue(long, long.endsWith("…") && long.length <= "CLI · Bash ".length + 70)
        assertEquals("CLI · Start claude-sonnet-5-5", CliBackends.streamStatus("""{"type":"system","subtype":"init","model":"claude-sonnet-5-5"}"""))
    }

    @Test fun ignoresNonToolLines() {
        listOf("", "kein json", "{kaputt", """{"type":"user","message":{"content":[{"type":"tool_result","content":"x"}]}}""",
            """{"type":"assistant","message":{"content":[{"type":"text","text":"Ich lese die Datei."}]}}""",
            """{"type":"result","subtype":"success","result":"fertig"}""").forEach { assertNull(it, CliBackends.streamStatus(it)) }
    }

    @Test fun resultTextWithFallbacks() {
        val stream = listOf("""{"type":"system","subtype":"init"}""", toolUse("Read", JSONObject().put("file_path", "a.kt")),
            """{"type":"assistant","message":{"content":[{"type":"text","text":"Zwischentext"}]}}""",
            """{"type":"result","subtype":"success","is_error":false,"result":"  Fertig: 3 Dateien geändert.  "}""").joinToString("\n")
        assertEquals("Fertig: 3 Dateien geändert.", CliBackends.streamResult(stream))
        assertNull(CliBackends.streamError(stream))
        // ohne result-Ereignis → Textblöcke der Antwort
        assertEquals("Teil 1\n\nTeil 2", CliBackends.streamResult(listOf(
            """{"type":"assistant","message":{"content":[{"type":"text","text":"Teil 1"}]}}""",
            """{"type":"assistant","message":{"content":[{"type":"text","text":"Teil 2"}]}}""").joinToString("\n")))
        // gar kein JSON (ältere CLI / --output-format text) → normaler Text
        assertEquals("Antwort als Text\nzweite Zeile", CliBackends.streamResult("Antwort als Text\nzweite Zeile\n"))
        assertEquals("Fehler: Limit erreicht", CliBackends.streamError("""{"type":"result","subtype":"error_during_execution","is_error":true,"result":"Fehler: Limit erreicht"}"""))
    }

    // ------------------------------------------------------------------ Befehlsbau

    @Test fun streamJsonOnlyForClaudePrintAndReplacesOutputFormat() {
        val cmd = CliBackends.parse(CliBackends.DEFAULT_TEXT).first().command
        val s = CliBackends.withStreamJson(cmd)
        assertEquals(listOf("claude", "--output-format", "stream-json", "--verbose"), s.take(4))
        assertEquals("nur ein --output-format", 1, s.count { it == "--output-format" })
        assertFalse("text" in s)
        assertEquals(listOf("--", "{prompt}"), s.takeLast(2))
        assertEquals(s, CliBackends.withStreamJson(s))                                        // idempotent
        val eq = listOf("claude", "-p", "--output-format=json", "--verbose", "--", "{prompt}")
        assertEquals(listOf("claude", "--output-format", "stream-json", "-p", "--verbose", "--", "{prompt}"), CliBackends.withStreamJson(eq))
        // Prompt hinter „--“ bleibt unangetastet, selbst wenn er wie eine Option aussieht
        assertEquals(listOf("--", "--output-format"), CliBackends.withStreamJson(listOf("claude", "-p", "--", "--output-format")).takeLast(2))
        listOf(listOf("codex", "exec", "{prompt}"), listOf("gemini", "-p", "{prompt}"), listOf("claude", "--model", "x"))
            .forEach { assertEquals(it, CliBackends.withStreamJson(it)) }
    }

    @Test fun configSwitchDefaultsOn() {
        assertEquals("cli_live_progress", CliBackends.LIVE_PROGRESS_KEY)
        assertTrue(CliBackends.liveProgressEnabled(null)); assertTrue(CliBackends.liveProgressEnabled("true"))
        assertFalse(CliBackends.liveProgressEnabled("false")); assertFalse(CliBackends.liveProgressEnabled("aus"))
    }

    // ------------------------------------------------------------------ CliChat mit Platzhalter-claude

    /** Platzhalter-`claude`: protokolliert Argumente; mit `stream-json` → JSON-Zeilen (mit Pause), sonst Text. */
    private fun mockClaude(dir: File, result: String = "Alles grün."): File = File(dir, "claude").apply {
        writeText("""
            #!/bin/sh
            log="${'$'}(dirname "${'$'}0")/claude.log"
            : > "${'$'}log"
            stream=0
            for a in "${'$'}@"; do printf 'ARG:%s\n' "${'$'}a" >> "${'$'}log"; [ "${'$'}a" = "stream-json" ] && stream=1; done
            cat >/dev/null
            if [ ${'$'}stream = 1 ]; then
              echo '{"type":"system","subtype":"init","model":"sonnet"}'
              echo '{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Read","input":{"file_path":"/w/App.kt"}}]}}'
              sleep 0.3
              echo '{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Bash","input":{"command":"./gradlew test"}}]}}'
              echo '{"type":"result","subtype":"success","is_error":false,"result":"$result"}'
            else
              echo "Ruhige Textantwort"
            fi
        """.trimIndent() + "\n")
        setExecutable(true)
    }

    private fun model(claude: File): LlmModel =
        CliBackends.detect(CliBackends.DEFAULT_TEXT, mapOf("PATH" to claude.parent), tmp.newFolder()).first.single { it.id == "claude-sonnet" }
    private fun args(claude: File) = File(claude.parent, "claude.log").readLines().filter { it.startsWith("ARG:") }.map { it.removePrefix("ARG:") }
    private val hi = listOf(JSONObject().put("role", "user").put("content", "hi"))

    @Test fun liveOnStreamsStatusAndReturnsResult() = runBlocking {
        val claude = mockClaude(tmp.newFolder("on"))
        val seen = CopyOnWriteArrayList<String>()
        val reply = withContext(CliProgress { seen += it }) {
            CliChat({ tmp.root }, liveProgress = { true }).complete(model(claude), hi, JSONArray())
        }
        assertEquals("Alles grün.", reply.content)
        assertEquals(listOf("CLI · Start sonnet", "CLI · Read App.kt", "CLI · Bash ./gradlew test"), seen.toList())
        val a = args(claude)
        assertTrue(a.toString(), a.containsAll(listOf("stream-json", "--verbose")) && "text" !in a && a.last() == "hi")
    }

    @Test fun liveOffKeepsQuietTextBehaviour() = runBlocking {
        val claude = mockClaude(tmp.newFolder("off"))
        val seen = CopyOnWriteArrayList<String>()
        val reply = withContext(CliProgress { seen += it }) {
            CliChat({ tmp.root }, liveProgress = { false }).complete(model(claude), hi, JSONArray())
        }
        assertEquals("Ruhige Textantwort", reply.content)
        assertTrue(seen.isEmpty())
        val a = args(claude)
        assertTrue(a.toString(), "stream-json" !in a && "--verbose" !in a && a.containsAll(listOf("--output-format", "text")))
    }

    @Test fun liveOnFallsBackToPlainTextFromOldCli() = runBlocking {
        // eine CLI, die stream-json ignoriert und Text ausgibt → Text wird trotzdem Antwort
        val dir = tmp.newFolder("old")
        val claude = File(dir, "claude").apply { writeText("#!/bin/sh\ncat >/dev/null\necho 'Nur Text'\n"); setExecutable(true) }
        assertEquals("Nur Text", CliChat({ tmp.root }, liveProgress = { true }).complete(model(claude), hi, JSONArray()).content)
    }

    @Test fun liveOnReportsResultError() = runBlocking {
        val dir = tmp.newFolder("err")
        val claude = File(dir, "claude").apply {
            writeText("#!/bin/sh\ncat >/dev/null\necho '{\"type\":\"result\",\"subtype\":\"error_max_turns\",\"is_error\":true,\"result\":\"Zu viele Runden\"}'\n"); setExecutable(true)
        }
        try { CliChat({ tmp.root }, liveProgress = { true }).complete(model(claude), hi, JSONArray()); fail() }
        catch (e: LlmException) { assertTrue(e.message, e.message!!.contains("Zu viele Runden")) }
    }

    @Test fun otherClisStayQuietEvenWhenOn() = runBlocking {
        val dir = tmp.newFolder("codex")
        val codex = File(dir, "codex").apply { writeText("#!/bin/sh\nprintf '%s\\n' \"\$@\" > \"\$(dirname \"\$0\")/codex.log\"\necho 'codex sagt hallo'\n"); setExecutable(true) }
        val m = CliBackends.detect("Codex CLI | gpt-5-codex | codex exec -m {model} {prompt}", mapOf("PATH" to dir.path), tmp.newFolder()).first.single()
        assertEquals("codex sagt hallo", CliChat({ tmp.root }, liveProgress = { true }).complete(m, hi, JSONArray()).content)
        assertFalse(File(dir, "codex.log").readText().contains("stream-json"))
    }

    @Test fun agentLoopShowsLiveStepsInTabActivity() = runBlocking {
        val claude = mockClaude(tmp.newFolder("tab"))
        val activity = CopyOnWriteArrayList<String?>()
        val loop = AgentLoop(CliChat({ tmp.root }, liveProgress = { true }), ToolRegistry(emptyList()), { true }, History(), { "S" },
            onActivity = { activity += it })
        assertEquals("Alles grün.", loop.run("hi", model(claude)))
        assertTrue(activity.toString(), activity.first()!!.startsWith("▸ Denke nach"))
        assertTrue(activity.toString(), activity.containsAll(listOf("▸ CLI · Read App.kt", "▸ CLI · Bash ./gradlew test")))
        assertNull(activity.last())
    }

    @Test fun claudiaReadsAndWritesSwitch() {
        val dir = tmp.newFolder("cfg")
        val c = Config(dir)
        assertTrue(CliBackends.liveProgressEnabled(c[CliBackends.LIVE_PROGRESS_KEY]))
        c[CliBackends.LIVE_PROGRESS_KEY] = "false"
        assertFalse(CliBackends.liveProgressEnabled(Config(dir)[CliBackends.LIVE_PROGRESS_KEY]))
    }
}
