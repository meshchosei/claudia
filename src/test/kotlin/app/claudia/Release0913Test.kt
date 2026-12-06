package app.claudia

import app.claudia.llm.CliBackends
import app.claudia.llm.CliChat
import app.claudia.llm.LlmModel
import app.claudia.ui.RightClickSelection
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

/** v0.9.13: Rechtsklick behält die zuletzt markierte Auswahl; `claude -p` bekommt eine Standard-Freigabeliste. */
class Release0913Test {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun versionIs0913() { assertEquals("0.9.14", AppVersion.NAME) }

    // ---------------------------------------------------------------- Auswahl beim Rechtsklick

    @Test fun rightClickKeepsJustLostSelection() {
        var now = 1_000L
        val s = RightClickSelection { now }
        s.observe("markierter Text")
        s.observe("")                       // Compose löscht die Auswahl beim Press
        now += 100
        s.rightPress("")
        assertEquals("markierter Text", s.pinned)
    }

    @Test fun rightClickWithLiveSelectionPinsIt() {
        val s = RightClickSelection { 5L }
        s.observe("alt"); s.rightPress("aktuell")
        assertEquals("aktuell", s.pinned)
    }

    @Test fun leftClickClearsMemory() {
        val s = RightClickSelection { 1L }
        s.observe("text"); s.observe("")
        s.leftPress()
        s.rightPress("")
        assertEquals("", s.pinned); assertEquals("", s.last)
    }

    @Test fun staleLossIsNotRestored() {
        var now = 0L
        val s = RightClickSelection { now }
        s.observe("text"); s.observe("")
        now += RightClickSelection.KEEP_MS + 1
        s.rightPress("")
        assertEquals("", s.pinned)
    }

    // ---------------------------------------------------------------- --allowedTools

    @Test fun allowedToolsListIsComplete() {
        val l = CliBackends.ALLOWED_TOOLS
        assertEquals(listOf("Read", "Edit", "Write", "Glob", "Grep"), l.take(5))
        for (t in listOf("Bash(./gradlew *)", "Bash(./build-release.sh *)", "Bash(git status *)", "Bash(git diff *)", "Bash(git log *)",
            "Bash(git add *)", "Bash(git commit *)", "Bash(git push *)", "Bash(gh release *)", "Bash(gh workflow *)", "Bash(gh run *)", "Bash(python3 *)"))
            assertTrue(t, t in l)
    }

    @Test fun withAllowedToolsOnlyForClaudePrint() {
        val cmd = CliBackends.parse(CliBackends.DEFAULT_TEXT).first().command
        val out = CliBackends.withAllowedTools(cmd)
        assertEquals(listOf(cmd[0], "--allowedTools", CliBackends.ALLOWED_TOOLS.joinToString(",")), out.take(3))
        assertEquals(cmd.drop(1), out.drop(3))
        assertEquals(out, CliBackends.withAllowedTools(out))                                   // nicht doppelt
        val own = listOf("claude", "-p", "--allowedTools", "Read", "--", "{prompt}")
        assertEquals(own, CliBackends.withAllowedTools(own))                                    // eigene Liste bleibt
        val codex = listOf("codex", "exec", "{prompt}")
        assertEquals(codex, CliBackends.withAllowedTools(codex))
        val interactive = listOf("claude", "--model", "x")
        assertEquals(interactive, CliBackends.withAllowedTools(interactive))
    }

    @Test fun configSwitch() {
        assertTrue(CliBackends.allowedToolsEnabled(null)); assertTrue(CliBackends.allowedToolsEnabled("true"))
        assertFalse(CliBackends.allowedToolsEnabled("false")); assertFalse(CliBackends.allowedToolsEnabled("OFF"))
    }

    private fun mockClaude(dir: File): File = File(dir, "claude").apply {
        writeText("#!/bin/sh\nlog=\"\$(dirname \"\$0\")/claude.log\"\n: > \"\$log\"\nfor a in \"\$@\"; do printf 'ARG:%s\\n' \"\$a\" >> \"\$log\"; done\ncat >/dev/null\necho ok\n")
        setExecutable(true)
    }

    private fun run(claude: File, allow: Boolean): List<String> = runBlocking {
        val (ms, _) = CliBackends.detect(CliBackends.DEFAULT_TEXT, mapOf("PATH" to claude.parent), tmp.newFolder())
        val m: LlmModel = ms.single { it.id == "claude-sonnet" }
        CliChat({ tmp.root }, allowTools = { allow }).complete(m, listOf(JSONObject().put("role", "user").put("content", "hi")), JSONArray())
        File(claude.parent, "claude.log").readLines().filter { it.startsWith("ARG:") }.map { it.removePrefix("ARG:") }
    }

    @Test fun claudeCliGetsAllowedToolsByDefaultAndCanBeDisabled() {
        val on = run(mockClaude(tmp.newFolder("a")), true)
        val i = on.indexOf("--allowedTools")
        assertTrue(on.toString(), i >= 0 && on[i + 1] == CliBackends.ALLOWED_TOOLS.joinToString(",") && on.last() == "hi")
        assertFalse(run(mockClaude(tmp.newFolder("b")), false).contains("--allowedTools"))
    }
}
