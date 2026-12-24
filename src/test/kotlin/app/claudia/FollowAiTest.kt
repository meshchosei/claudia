package app.claudia

import app.claudia.code.CodeInspector
import app.claudia.code.LineDiff
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatClient
import app.claudia.llm.ChatReply
import app.claudia.llm.CliBackends
import app.claudia.llm.CliChat
import app.claudia.llm.FileEdit
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.PartialJson
import app.claudia.llm.Provider
import app.claudia.llm.ToolCall
import app.claudia.llm.ToolEvent
import app.claudia.llm.ToolStream
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** „Folge der KI“: Datenstrom vom Modell, automatisches Umschalten im Code-Fenster und Pause bei eigenen Änderungen. */
class FollowAiTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val servers = mutableListOf<HttpServer>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } }; servers.forEach { it.stop(0) } }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) { assertTrue("Zeitüberschreitung: $what", System.currentTimeMillis() < end); Thread.sleep(10) }
    }

    // ------------------------------------------------------------------ Unvollständige Parameter

    @Test fun partialArgumentsAreReadable() {
        fun v(raw: String) = PartialJson.parse(raw).mapValues { it.value.text to it.value.complete }
        assertEquals(mapOf("path" to ("a.kt" to true), "content" to ("x\n\"y" to false)), v("""{"path":"a.kt","content":"x\n\"y"""))
        // mitten in einer Maskierung abgeschnitten
        assertEquals("ab" to false, v("""{"c":"ab\""")["c"]); assertEquals("ab" to false, v("""{"c":"ab\u00e""")["c"]); assertEquals("abä" to true, v("""{"c":"ab\u00e4"}""")["c"])
        assertEquals(mapOf("n" to ("[1,{\"a\":\"}\"}]" to true), "b" to ("true" to true), "z" to ("" to true)), v("""{"n":[1,{"a":"}"}],"b":true,"z":""}"""))
        assertTrue(v("").isEmpty()); assertTrue(v("""{"pa""").isEmpty())
        // ein halber Pfad zählt nicht, ein halber Suchtext auch nicht
        assertNull(FileEdit.partial("write_file", """{"path":"src/Ma"""))
        assertNull(FileEdit.partial("read_file", """{"path":"a"}"""))
        assertEquals(FileEdit("a"), FileEdit.partial("edit_file", """{"path":"a","old_text":"va"""))
        assertEquals(FileEdit("a", old = "x", new = "y", all = true), FileEdit.of("Edit", JSONObject("""{"file_path":"a","old_string":"x","new_string":"y","replace_all":true}""")))
    }

    @Test fun addedLinesAndLastChange() {
        assertEquals(setOf(1, 2) to 2, LineDiff.added(null, "a\nb\n")); assertEquals(emptySet<Int>() to 0, LineDiff.added(null, ""))
        assertEquals(setOf(2, 4) to 4, LineDiff.added("a\nb\nc\n", "a\nX\nc\nY\n"))
        assertEquals("gelöschte Zeile: Stelle davor", emptySet<Int>() to 1, LineDiff.added("a\nb\nc\n", "a\nc\n"))
        assertEquals(emptySet<Int>() to 0, LineDiff.added("a", "a"))
    }

    // ------------------------------------------------------------------ Datenstrom über HTTP

    private val tools = JSONArray().put(JSONObject().put("type", "function"))
    private val hi = listOf(JSONObject().put("role", "user").put("content", "hi"))
    private val bodies = CopyOnWriteArrayList<JSONObject>()

    /** Server, der jede Anfrage an [answer] gibt; Zeilen gehen sofort hinaus. */
    private fun server(answer: (JSONObject, status: (Int) -> Unit, send: (String) -> Unit) -> Unit): LlmModel {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0); servers += s
        s.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        s.createContext("/") { x ->
            val body = JSONObject(x.requestBody.readBytes().decodeToString()); bodies += body
            var code = 200; var open = false
            answer(body, { code = it }) { line ->
                if (!open) { x.sendResponseHeaders(code, 0); open = true }
                x.responseBody.write((line + "\n").toByteArray()); x.responseBody.flush()
            }
            x.close()
        }
        s.start()
        return LlmModel(Provider.OLLAMA.copy(baseUrl = "http://127.0.0.1:${s.address.port}/v1"), "test-modell")
    }
    private fun chunk(delta: String, finish: String? = null) = """data: {"choices":[{"index":0,"delta":$delta,"finish_reason":${finish?.let { "\"$it\"" }}}]}""" + "\n"
    private fun args(i: Int?, id: String?, name: String?, args: String) = JSONObject().put("tool_calls", JSONArray().put(JSONObject().putOpt("index", i).putOpt("id", id)
        .put("function", JSONObject().putOpt("name", name).put("arguments", args)))).toString()
    private val plain = """{"choices":[{"message":{"content":"ohne Datenstrom"}}]}"""
    private fun client() = ChatClient(JdkHttp(), { null })

    @Test fun draftsArriveWhileTheModelIsStillWriting() = runBlocking {
        val seen = CountDownLatch(1); val events = CopyOnWriteArrayList<ToolEvent>()
        val m = server { _, _, send ->
            send(chunk("""{"role":"assistant","content":"Ich lege an."}"""))
            send(chunk(args(0, "c1", "write_file", """{"path":"a.kt",""")))
            send(chunk(args(0, null, null, """"content":"eins\nzw""")))
            // der Rest folgt erst, wenn der Zwischenstand angekommen ist
            if (seen.await(5, TimeUnit.SECONDS)) send(chunk(args(0, null, null, """ei\n"}""")))
            // zweiter Aufruf ohne hochgezählten Index
            send(chunk(args(0, "c2", "read_file", """{"path":"b"}"""), "tool_calls"))
            send("""data: {"choices":[],"usage":{"prompt_tokens":7,"completion_tokens":3}}""" + "\n"); send("data: [DONE]")
        }
        val r = withContext(ToolStream { events += it; seen.countDown() }) { client().complete(m, hi, tools) }
        assertEquals("Ich lege an.", r.content)
        assertEquals(listOf("write_file", "read_file"), r.toolCalls.map { it.name }); assertEquals(listOf("c1", "c2"), r.toolCalls.map { it.id })
        assertEquals("eins\nzwei\n", r.toolCalls[0].arguments.getString("content"))
        assertEquals(7L, r.usage!!.input.toLong()); assertEquals(3L, r.usage!!.output.toLong())
        val w = events.map { it as ToolEvent.Writing }
        assertTrue(w.toString(), w.first().edit.content.orEmpty() != "eins\nzwei\n"); assertEquals("eins\nzwei\n", w.last().edit.content)
        assertTrue(w.all { it.id == "c1" && !it.running })
        assertTrue(bodies.single().getBoolean("stream"))
    }

    @Test fun withoutAnOpenCodeWindowRequestsStayAsTheyWere() = runBlocking {
        val m = server { _, _, send -> send(plain) }
        assertEquals("ohne Datenstrom", client().complete(m, hi, tools).content)
        assertFalse(bodies.single().getBoolean("stream")); assertFalse(bodies.single().has("stream_options"))
    }

    @Test fun serversWithoutStreamingStillAnswer() = runBlocking {
        // lehnt ab, bricht ohne Ende-Meldung ab: je einmal ohne Datenstrom wiederholt, danach gar nicht mehr versucht
        for (broken in listOf(false, true)) {
            bodies.clear()
            val m = server { b, status, send -> if (!b.getBoolean("stream")) send(plain) else if (broken) send(chunk("""{"content":"hal"}""")) else { status(400); send("""{"error":{"message":"stream unsupported"}}""") } }
            val c = client()
            withContext(ToolStream {}) { repeat(2) { assertEquals("ohne Datenstrom", c.complete(m, hi, tools).content) } }
            assertEquals(listOf(true, false, false), bodies.map { it.getBoolean("stream") })
        }
        // `stream` ignoriert: die normale Antwort gilt
        bodies.clear()
        val m = server { _, _, send -> send(plain) }
        assertEquals("ohne Datenstrom", withContext(ToolStream {}) { client().complete(m, hi, tools) }.content); assertEquals(1, bodies.size)
        // Fehler im Datenstrom und Rate-Limit bleiben Fehler
        for ((status, line) in listOf(200 to """data: {"error":{"message":"voll","code":429}}""", 429 to """{"error":{"message":"voll"}}""")) {
            val e = server { _, s, send -> s(status); send(line) }
            try { withContext(ToolStream {}) { client().complete(e, hi, tools) }; fail() } catch (x: LlmException) { assertEquals(429, x.status) }
        }
    }

    // ------------------------------------------------------------------ claude CLI

    private fun cli(script: String): LlmModel {
        val dir = tmp.newFolder()
        File(dir, "claude").apply { writeText("#!/bin/sh\necho x >> \"$dir/starts\"\ncat >/dev/null\n$script\n"); setExecutable(true) }
        return CliBackends.detect(CliBackends.DEFAULT_TEXT, mapOf("PATH" to dir.path), tmp.newFolder()).first.single { it.id == "claude-sonnet" }
    }

    @Test fun claudeCliReportsFilesWhileWriting() = runBlocking {
        fun ev(e: String) = "echo '{\"type\":\"stream_event\",\"event\":$e}'"
        val m = cli(listOf(
            ev("""{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"t1","name":"Write","input":{}}}"""),
            ev("""{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"file_path\":\"a.kt\",\"content\":\"ei"}}""").replace("\\\"", "\\\\\"").replace("echo ", "printf '%b\\n' "),
            """echo '{"type":"assistant","message":{"content":[{"type":"tool_use","id":"t1","name":"Write","input":{"file_path":"a.kt","content":"eins"}}]}}'""",
            """echo '{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"t1","content":"ok"}]}}'""",
            """echo '{"type":"result","subtype":"success","is_error":false,"result":"fertig"}'""").joinToString("\n"))
        val events = CopyOnWriteArrayList<ToolEvent>()
        val r = withContext(ToolStream { events += it }) { CliChat({ tmp.root }, liveProgress = { true }).complete(m, hi, JSONArray()) }
        assertEquals("fertig", r.content)
        assertEquals(listOf(ToolEvent.Writing("t1", FileEdit("a.kt", "ei"), false), ToolEvent.Writing("t1", FileEdit("a.kt", "eins"), true), ToolEvent.Finished("t1", true, "a.kt")), events.toList())
    }

    @Test fun olderClaudeCliIsRestartedWithoutTheUnknownOption() = runBlocking {
        val m = cli("""for a in "${'$'}@"; do [ "${'$'}a" = "--include-partial-messages" ] && { echo "error: unknown option '${'$'}a'" >&2; exit 1; }; done
            echo '{"type":"result","result":"alt"}'""")
        val c = CliChat({ tmp.root }, liveProgress = { true })
        withContext(ToolStream {}) { repeat(2) { assertEquals("alt", c.complete(m, hi, JSONArray()).content) } }
        assertEquals(3, File(File(m.provider.cli!!.command.first()).parentFile, "starts").readLines().size)
    }

    // ------------------------------------------------------------------ Umschalten im Code-Fenster

    /** Modell, das jeden Aufruf erst als Zwischenstände meldet und an [step] anhält. */
    private fun claudia(vararg calls: Pair<String, JSONObject>, step: (String) -> Unit = {}): Claudia {
        val left = ArrayDeque(calls.toList())
        return Claudia(Config(tmp.newFolder()), FakeHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                val (name, args) = left.removeFirstOrNull() ?: return ChatReply("fertig", emptyList())
                val id = "c${left.size}"; val raw = args.toString()
                currentCoroutineContext()[ToolStream]?.draft(id, name, raw.dropLast(4), last = true)
                step("entsteht $id")
                return ChatReply("", listOf(ToolCall(id, name, args)))
            }
        }, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), autoFollowUp = false, gui = true).also {
            apps += it; it.setWorkspace(tmp.newFolder()); it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")); it.config.autoAllowHome = true
            it.gate = app.claudia.tools.ConfirmationGate { r -> step("Freigabe ${r.tool}"); "nein" !in r.summary }
        }
    }
    private fun obj(vararg p: Pair<String, String>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v) } }
    private fun write(path: String, text: String) = "write_file" to JSONObject("""{"path":${JSONObject.quote(path)},"content":${JSONObject.quote(text)}}""")
    private fun Claudia.runIn(s: ChatSession) { assertTrue(send("los", session = s)); waitFor("Lauf fertig") { !s.busy.value } }

    @Test fun windowSwitchesToTheFileItsTabIsWriting() {
        var atDraft: () -> Unit = {}
        val c = claudia(write("src/neu/Neu.kt", "class Neu\nval a = 1\nval b = 2\n")) { if (it.startsWith("entsteht")) atDraft() }
        val a = c.activeTab.value; val b = c.newTab(); c.setWorkspace(tmp.newFolder())
        File(a.workspace.value, "src").mkdirs(); val old = File(a.workspace.value, "alt.kt").apply { writeText("alt\n") }
        val wa = c.openCodeWindow(a.id)!!; val wb = c.openCodeWindow(b.id)!!
        assertTrue("ab Werk an", wa.follow); wa.open(old)
        var checked = false
        atDraft = {
            val l = wa.shownLive!!
            assertEquals("src/neu/Neu.kt", l.path); assertTrue(l.text, l.text.startsWith("class Neu\nval a = 1\nval b"))
            assertEquals(setOf(1, 2, 3), l.added); assertEquals(3, wa.jump!!.line)
            // noch nicht auf der Platte, im Baum aber schon an ihrem Platz ausgewählt
            assertFalse(l.file.exists()); assertEquals(l.file, wa.shownFile)
            assertEquals(listOf("src", "neu/Neu.kt", "alt.kt"), wa.nodes.map { it.name })
            assertNull(wb.live); checked = true
        }
        c.runIn(a)
        assertTrue(checked)
        val f = File(a.workspace.value, "src/neu/Neu.kt")
        assertNull(wa.live); assertEquals(f, wa.current!!.file); assertEquals(f.readText(), wa.current!!.text)
        assertEquals(setOf(1, 2, 3), wa.addedLines(wa.current!!)); assertEquals(3, wa.jump!!.line)
        assertTrue("Änderungsdatum im Baum", wa.nodes.first { it.file == f }.modified > 0)
        assertNull("anderer Tab bleibt unberührt", wb.current); assertNull(wb.jump)
    }

    @Test fun editsJumpToTheChangedLineAndMarkOnlyNewLines() {
        val c = claudia("edit_file" to obj("path" to "a.kt", "old_text" to "z50\n", "new_text" to "neu1\nneu2\n"))
        val s = c.activeTab.value; val f = File(s.workspace.value, "a.kt").apply { writeText((1..100).joinToString("") { "z$it\n" }) }
        val w = c.openCodeWindow(s.id)!!
        c.runIn(s)
        assertEquals(f, w.current!!.file); assertEquals(setOf(50, 51), w.addedLines(w.current!!)); assertEquals(51, w.jump!!.line)
        // eigene Eingabe verschiebt Zeilen: die Kennzeichnung verschwindet, statt falsch zu stehen
        w.current!!.text = "x\n" + w.current!!.text; assertTrue(w.addedLines(w.current!!).isEmpty())
    }

    @Test fun unsavedChangesPauseSwitching() {
        val c = claudia(write("b.kt", "neu\n"), write("a.kt", "vom Modell\n"), write("c.kt", "drei\n"))
        val s = c.activeTab.value; val a = File(s.workspace.value, "a.kt").apply { writeText("alt\n") }
        val w = c.openCodeWindow(s.id)!!; w.open(a)
        val doc = w.current!!; doc.text = "mein Text\n"
        assertTrue(w.paused); assertTrue(w.follow)
        c.runIn(s)
        assertSame(doc, w); assertEquals("mein Text\n", doc.text); assertTrue(doc.conflict); assertNull(w.jump); assertNull(w.shownLive)
        assertEquals("geschrieben hat das Modell trotzdem", "vom Modell\n", a.readText())
        // nach dem Verwerfen geht es von selbst weiter
        w.discard(doc); assertFalse(w.paused)
        w.onTool(ToolEvent.Writing("x", FileEdit("b.kt", "ne"), false))
        assertEquals("b.kt", w.shownLive!!.path)
    }
    private fun assertSame(doc: app.claudia.code.CodeDoc, w: CodeInspector) = org.junit.Assert.assertSame(doc, w.current)

    @Test fun ownChoiceAndSwitchedOffAreRespected() {
        val c = claudia(); val s = c.activeTab.value; val root = s.workspace.value
        val a = File(root, "a.kt").apply { writeText("a\n") }; val b = File(root, "b.kt").apply { writeText("b\n") }
        val w = c.openCodeWindow(s.id)!!
        fun draft(id: String, text: String) = w.onTool(ToolEvent.Writing(id, FileEdit("a.kt", text), false))
        fun finish(id: String, text: String) { a.writeText(text); w.onTool(ToolEvent.Finished(id, true, a.path)) }
        draft("1", "a1"); assertEquals(a, w.shownFile)
        w.open(b); draft("1", "a12"); assertNull(w.shownLive); assertNotNull("Status bleibt", w.live)
        finish("1", "a123\n"); assertEquals("selbst gewählt: kein Rücksprung", b, w.shownFile)
        draft("2", "x"); assertEquals("nächster Aufruf: wieder folgen", a, w.shownFile); finish("2", "xy\n")
        w.toggleFollow(); w.open(b); draft("3", "y"); assertEquals(b, w.shownFile)
        w.toggleFollow(); assertEquals("beim Einschalten sofort zur laufenden Datei", "y", w.shownLive!!.text)
        // Abbruch: keine halbe Datei stehen lassen
        w.onTool(ToolEvent.Idle); assertNull(w.live); assertEquals("xy\n", w.current!!.text)
        // außerhalb des Arbeitsordners wird nichts gezeigt
        w.onTool(ToolEvent.Writing("4", FileEdit("../fremd.kt", "z"), false)); assertNull(w.live)
    }

    @Test fun refusedWriteLeavesNoPreview() {
        val c = claudia(write("nein.kt", "x\n")); c.config.autoAllowHome = false
        val s = c.activeTab.value; val w = c.openCodeWindow(s.id)!!
        c.runIn(s)
        assertNull(w.live); assertNull(w.current); assertTrue(w.nodes.isEmpty()); assertFalse(File(s.workspace.value, "nein.kt").exists())
    }

    @Test fun severalEditsInARowShowTheirOwnLines() {
        val c = claudia(); val s = c.activeTab.value; val f = File(s.workspace.value, "a.kt").apply { writeText("a\nb\nc\n") }
        val w = c.openCodeWindow(s.id)!!
        val e1 = FileEdit("a.kt", old = "a\n", new = "A\n"); val e2 = FileEdit("a.kt", old = "c\n", new = "C\n")
        w.onTool(ToolEvent.Writing("1", e1, false)); w.onTool(ToolEvent.Writing("2", e2, false))
        w.onTool(ToolEvent.Writing("1", e1, true, untouched = true)); f.writeText("A\nb\nc\n"); w.onTool(ToolEvent.Finished("1", true, f.path))
        w.onTool(ToolEvent.Writing("2", e2, true, untouched = true)); assertEquals("A\nb\nC\n", w.shownLive!!.text); assertEquals(setOf(3), w.shownLive!!.added)
        f.writeText("A\nb\nC\n"); w.onTool(ToolEvent.Finished("2", true, f.path)); assertEquals(setOf(3), w.addedLines(w.current!!))
    }

    @Test fun shellChangesAreFollowedToo() {
        val c = claudia("run_shell" to obj("command" to "printf 'eins\\nzwei\\n' > shell.txt"))
        val s = c.activeTab.value; val w = c.openCodeWindow(s.id)!!
        c.runIn(s)
        assertEquals("shell.txt", w.current!!.path); assertEquals(setOf(1, 2), w.addedLines(w.current!!))
    }

    @Test fun typingDuringASwitchIsNeverLost() {
        val c = claudia(); val s = c.activeTab.value; val root = s.workspace.value
        val a = File(root, "a.kt").apply { writeText("a\n") }; File(root, "b.kt").writeText("b\n")
        val w = c.openCodeWindow(s.id)!!; w.open(a); val doc = w.current!!
        w.onTool(ToolEvent.Writing("1", FileEdit("b.kt", "neu"), false))
        doc.text = "getippt\n"; w.keep(doc)                            // Eingabe kam noch beim alten Editor an
        assertSame(doc, w); assertEquals(listOf(doc), w.dirtyDocs); assertTrue(w.paused); assertNull(w.shownLive)
    }
}
