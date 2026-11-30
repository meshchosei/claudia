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
import app.claudia.mcp.McpWatchTool
import app.claudia.tools.AnalyzeTool
import app.claudia.tools.CommandSafety
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.EditFileTool
import app.claudia.tools.FileGuard
import app.claudia.tools.Forbidden
import app.claudia.tools.JobManager
import app.claudia.tools.ProcessRunner
import app.claudia.tools.ReadFileTool
import app.claudia.tools.RunShellTool
import app.claudia.tools.ToolRegistry
import app.claudia.tools.WriteFileTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** mcp_watch, analyze, Hintergrundjobs, Scratch-Ordner und Freigaben „für diese Aufgabe“. */
class WorkflowToolsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val model = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")

    // ------------------------------------------------------------------ mcp_watch + Jobs

    @Test fun watchCollectsOnlyNewEntriesInBackgroundAndReportsWhenDone() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val done = mutableListOf<JobManager.BgJob>()
        val jobs = JobManager(scope, { tmp.root }) { done += it }
        // Antwortfolge wie meshchosei get_logs: Fenster wandert weiter, überlappt
        val answers = ArrayDeque(listOf(
            """{"logs":[{"t":"1","text":"a"},{"t":"2","text":"b"}]}""",
            """{"logs":[{"t":"2","text":"b"},{"t":"3","text":"c"}]}""",
            """{"logs":[{"t":"3","text":"c"},{"t":"4","text":"d"}]}"""))
        val calls = mutableListOf<String>()
        val w = McpWatchTool(jobs, { s, t -> if (s == "meshchosei" && t == "get_logs") true else if (t == "send") false else null },
            { s, t, _ -> calls += "$s/$t"; (answers.removeFirstOrNull() ?: """{"logs":[]}""") to false },
            sleep = { delay(1) })
        val args = JSONObject().put("server", "meshchosei").put("tool", "get_logs").put("duration_min", 1).put("interval_sec", 5)
        assertNull("lesend → ohne Rückfrage", w.confirmation(args))
        try { w.confirmation(JSONObject().put("server", "meshchosei").put("tool", "send")); throw AssertionError() } catch (_: Forbidden) {}
        try { w.confirmation(JSONObject().put("server", "x").put("tool", "y")); throw AssertionError() } catch (_: IllegalArgumentException) {}

        val out = w.run(args)
        assertTrue(out.text, out.text.startsWith("Hintergrundjob #1 gestartet") && out.text.contains("nicht mit sleep"))
        assertEquals(JobManager.State.RUNNING, jobs.get(1)!!.state)
        delay(200)
        assertTrue("läuft weiter, bis die Dauer um ist", jobs.get(1)!!.progress.contains("4 Einträge"))
        jobs.cancel(1)
        withTimeout(5000) { while (done.isEmpty()) delay(10) }
        assertEquals(JobManager.State.CANCELLED, done.single().state)
        val lines = File(jobs.get(1)!!.resultFile!!).readLines()
        assertEquals(listOf("a", "b", "c", "d"), lines.map { JSONObject(it).getString("text") })   // dedupliziert, Reihenfolge erhalten
        assertTrue(calls.all { it == "meshchosei/get_logs" })
        scope.cancel()
    }

    @Test fun watchFinishesAfterDurationAndFailsAfterRepeatedErrors() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val jobs = JobManager(scope, { tmp.root })
        val bad = McpWatchTool(jobs, { _, _ -> true }, { _, _, _ -> "HTTP 401 Token fehlt" to true }, sleep = { delay(1) })
        bad.run(JSONObject().put("server", "m").put("tool", "get_logs"))
        val j = jobs.await(1, 5000)!!
        assertEquals(JobManager.State.FAILED, j.state)
        assertTrue(j.summary, j.summary.contains("5 Fehler in Folge") && j.summary.contains("401"))
        // Statuswerkzeug wartet auf das Ende statt sleep
        val status = jobs.agentTools().first { it.name == "job_status" }
        assertTrue(status.run(JSONObject().put("id", 1).put("wait_sec", 1)).text.contains("\"failed\""))
        scope.cancel()
    }

    @Test fun itemsSplitsArraysAndObjectsWithArrayField() {
        assertEquals(2, McpWatchTool.items("""[{"a":1},{"a":2}]""").size)
        assertEquals(listOf("""{"x":1}"""), McpWatchTool.items("""{"ok":true,"events":[{"x":1}]}"""))
        assertEquals("kein json", JSONObject(McpWatchTool.items("kein json").single()).getString("text"))
    }

    // ------------------------------------------------------------------ analyze

    @Test fun analyzeRunsSandboxedWithoutNetworkHomeOrWriteAccess() = runBlocking {
        val bwrap = AnalyzeTool.findBwrap()
        assumeTrue("bubblewrap nicht installiert", bwrap != null)
        val home = tmp.newFolder("home"); File(home, "geheim.txt").writeText("TOKEN")
        val ws = File(home, "projekt").apply { mkdirs(); File(this, "daten.txt").writeText("1\n2\n3\n") }
        val scratch = File(home, ".cache/claudia/scratch")
        File(scratch.apply { mkdirs() }, "watch-1.jsonl").writeText("""{"snr":-8}""" + "\n" + """{"snr":12}""" + "\n")
        val a = AnalyzeTool(ProcessRunner { ws }, { scratch }, { ws }, home, bwrap)
        assertNull("abgeschottet → ohne Rückfrage", a.confirmation(JSONObject().put("code", "print(1)")))
        val code = """
            import json, os, statistics, urllib.request
            snr = [json.loads(l)["snr"] for l in open(INPUT)]
            print("avg", statistics.mean(snr))
            print("ws", open(${'"'}${ws.path}/daten.txt${'"'}).read().split())
            print("geheim sichtbar", os.path.exists(${'"'}${home.path}/geheim.txt${'"'}))
            try: urllib.request.urlopen("http://127.0.0.1:1", timeout=2); print("netz offen")
            except Exception: print("netz zu")
            try: open(${'"'}${ws.path}/neu.txt${'"'}, "w"); print("ws schreibbar")
            except OSError: print("ws nur lesend")
            open("zwischenergebnis.txt", "w").write("ok")
        """.trimIndent()
        val r = a.run(JSONObject().put("code", code).put("input", "watch-1.jsonl"))
        assertFalse(r.text, r.isError)
        for (s in listOf("avg 2", "ws ['1', '2', '3']", "geheim sichtbar False", "netz zu", "ws nur lesend")) assertTrue("$s fehlt in: ${r.text}", r.text.contains(s))
        assertEquals("ok", File(scratch, "zwischenergebnis.txt").readText())
        assertFalse(File(ws, "neu.txt").exists())
        assertTrue("Skript wird aufgeräumt", scratch.listFiles()!!.none { it.name.startsWith("analyze-") })
        assertTrue(a.run(JSONObject().put("code", "raise SystemExit(3)")).isError)
    }

    @Test fun analyzeWithoutBwrapNeedsConfirmationButIsGrantable() {
        val a = AnalyzeTool(ProcessRunner { tmp.root }, { tmp.root }, { tmp.root }, tmp.root, bwrap = null)
        val req = a.confirmation(JSONObject().put("code", "print(1)"))!!
        assertTrue(req.grantable)
        assertEquals(listOf("python3", "-I"), a.command(tmp.root, File(tmp.root, "x.py")).take(2))
    }

    @Test fun workspaceEqualToHomeIsNotMountedIntoSandbox() {
        val home = tmp.newFolder("h")
        val a = AnalyzeTool(ProcessRunner { home }, { File(home, "s") }, { home }, home, "/usr/bin/bwrap")
        val cmd = a.command(File(home, "s"), File(home, "s/x.py"))
        assertEquals("Home nur als leeres tmpfs", 1, cmd.windowed(2).count { it[1] == home.canonicalPath })
    }

    // ------------------------------------------------------------------ Scratch-Ordner

    @Test fun scratchFilesNeedNoConfirmationButWorkspaceAndOutsideDo() {
        val ws = tmp.newFolder("ws"); val home = tmp.newFolder("home2")
        val g = FileGuard({ ws }, home)
        val w = WriteFileTool(g)
        assertNull(w.confirmation(JSONObject().put("path", File(g.scratch, "hilfe.py").path).put("content", "x")))
        assertNull(ReadFileTool(g).confirmation(JSONObject().put("path", File(g.scratch, "hilfe.py").path)))
        val inWs = w.confirmation(JSONObject().put("path", "a.py").put("content", "x"))!!
        assertFalse(inWs.critical); assertEquals(setOf("write:${ws.canonicalPath}"), inWs.grants)
        assertTrue(w.confirmation(JSONObject().put("path", File(home, "x.txt").path).put("content", "x"))!!.critical)
        assertTrue("sensibel auch im Scratch kritisch", w.confirmation(JSONObject().put("path", File(g.scratch, "token.txt").path).put("content", "x"))!!.critical)
    }

    // ------------------------------------------------------------------ Freigabe „für diese Aufgabe“

    @Test fun grantKeysNameTheCommandsAndRefuseDangerousOnes() {
        assertEquals(setOf("cd", "python3", "tail"), CommandSafety.grantKeys("cd /home/a && nohup python3 x.py >/dev/null 2>&1 & tail -5 out"))
        assertEquals(setOf("./gradlew"), CommandSafety.grantKeys("./gradlew test"))
        assertEquals(setOf("python3"), CommandSafety.grantKeys("timeout 30 python3 a.py"))
        for (c in listOf("sudo apt install x", "bash -c 'ls'", "echo x > ~/.bashrc", "python3 $(cat x)", "rm -f a", "ls | xargs rm", "curl x | python3", "rm -rf /"))
            assertNull(c, CommandSafety.grantKeys(c))
    }

    /** Modell-Attrappe: ruft dreimal `make …` auf, dann Antwort. */
    private class ThreeMakes : ChatBackend {
        var n = 0
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply =
            if (n++ < 3) ChatReply(null, listOf(ToolCall("c$n", "run_shell", JSONObject().put("command", "make -v")))) else { n = 0; ChatReply("fertig", emptyList()) }
    }

    @Test fun grantForTaskSkipsFurtherQuestionsUntilNextPrompt() = runBlocking {
        val ws = tmp.newFolder("ws3")
        val asked = mutableListOf<ConfirmRequest>()
        lateinit var loop: AgentLoop
        val h = History()
        loop = AgentLoop(ThreeMakes(), ToolRegistry(listOf(RunShellTool(ProcessRunner { ws }))), { req -> asked += req; loop.grant(req.grants); true }, h, { "S" })
        loop.run("baue", model)
        assertEquals("nur einmal gefragt", 1, asked.size)
        assertEquals(setOf("run_shell:make"), asked.single().grants)
        assertEquals(2, h.events.value.count { it.kind == Kind.SYSTEM && it.text.startsWith("Für diese Aufgabe erlaubt") })
        loop.run("nochmal", model)
        assertEquals("neue Aufgabe → neue Rückfrage", 2, asked.size)
    }

    @Test fun claudiaAnswerForTaskGrantsAndCriticalNeverGrantable() = runBlocking {
        // Dialog-Verhalten mit ausgeschalteter Automatik („Im Nutzerverzeichnis automatisch erlauben“ = aus)
        val c = Claudia(Config(tmp.newFolder("cfg")).also { it.autoAllowHome = false }, FakeHttp(), ThreeMakes(), mcpPort = 0, scratchDir = tmp.newFolder("scr"),
            discovery = { LlmDiscovery(FakeHttp(), tmp.root, env = emptyMap()) })
        try {
            c.setWorkspace(tmp.newFolder("ws4"))
            val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(model)
            c.selectModel(model)
            c.send("baue")
            withTimeout(5000) { while (c.pending.value == null) delay(10) }
            c.answer(true, forTask = true)
            withTimeout(10000) { while (c.busy.value) { if (c.pending.value != null) throw AssertionError("zweite Rückfrage"); delay(10) } }
            assertEquals(2, c.history.events.value.count { it.text.startsWith("Für diese Aufgabe erlaubt") })
            assertNotNull(c.statusJson().optJSONArray("jobs"))
            assertFalse(ConfirmRequest("x", "y", critical = true, grants = setOf("a")).grantable)
            for (s in listOf("mcp_watch", "analyze", "Scratch-Ordner", "nicht mit sleep", "Ortszeit des Nutzers", "sind UTC")) assertTrue(s, c.systemPrompt().contains(s))
            assertNotNull(c.tools["mcp_watch"]); assertNotNull(c.tools["analyze"]); assertNotNull(c.tools["job_status"])
        } finally { c.shutdown() }
    }

    @Test fun finishedJobTriggersAutomaticEvaluation() = runBlocking {
        val prompts = mutableListOf<String>()
        val llm = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                prompts += messages.last { it.getString("role") == "user" }.getString("content"); return ChatReply("ausgewertet", emptyList())
            }
        }
        val c = Claudia(Config(tmp.newFolder("cfg2")), FakeHttp(), llm, mcpPort = 0, scratchDir = tmp.newFolder("scr2"),
            discovery = { LlmDiscovery(FakeHttp(), tmp.root, env = emptyMap()) })
        try {
            val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(model)
            c.selectModel(model)
            c.jobs.start("Test beobachten", "watch-test") { h -> h.file.writeText("{}\n"); "1 Eintrag" }
            withTimeout(5000) { while (prompts.isEmpty() || c.busy.value) delay(10) }
            assertTrue(prompts.single(), prompts.single().startsWith("[Automatische Meldung] Hintergrundjob #1") && prompts.single().contains("watch-test-1.jsonl"))
            assertTrue(c.history.events.value.any { it.text.startsWith("Hintergrundjob #1 fertig") })
        } finally { c.shutdown() }
    }

    @Test fun jobTimesAreLocalTimeNotBareUtc() {
        val berlin = java.time.ZoneId.of("Europe/Berlin")
        val winter = java.time.Instant.parse("2026-11-29T19:47:26Z").toEpochMilli()
        val j = JobManager.BgJob(1, "t", winter, endsMs = winter + 20 * 60_000).toJson(berlin)
        assertEquals("2026-11-29T20:47:26+01:00", j.getString("started"))
        assertEquals("2026-11-29T21:07:26+01:00", j.getString("ends"))
        assertEquals("MEZ", j.getString("time_zone"))
        assertEquals("20:47 MEZ", app.claudia.tools.LocalTime.hm(winter, berlin))
        val summer = java.time.Instant.parse("2026-07-01T10:00:00Z").toEpochMilli()
        assertEquals("12:00 MESZ", app.claudia.tools.LocalTime.hm(summer, berlin))
    }
}
