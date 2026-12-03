package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.agent.ContextWindow
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.LlmDiscovery
import app.claudia.tools.AutoAllow
import app.claudia.tools.CommandSafety
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Forbidden
import app.claudia.tools.ProcessRunner
import app.claudia.tools.RunShellTool
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.CHAT_LIST
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.atChatBottom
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
import java.io.File

/** v0.9.2: flüssiger Chat mit Mitscrollen, Tastatur-Scrollen, 300-s-Shell, flüssige Automatik für git/gh/&&, Kontext-Kürzung. */
class Release092Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private fun instance(): Claudia {
        val c = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) })
        apps += c; c.setWorkspace(tmp.newFolder()); return c
    }

    // ------------------------------------------------------------------ Shell: 300 s

    @Test fun shellTimeoutIsFiveMinutes() {
        assertEquals(300L, RunShellTool.TIMEOUT_SEC)
        val t = RunShellTool(ProcessRunner { tmp.root })
        assertTrue(t.description, t.description.contains("Zeitlimit 300 s"))
        assertFalse(t.description.contains("60 s"))
    }

    // ------------------------------------------------------------------ Automatik: git, gh, && ohne Dialog

    private fun shell(ws: File, home: File) = RunShellTool(ProcessRunner { ws }, { true }, { ws }, home)
    private fun ask(t: RunShellTool, cmd: String): ConfirmRequest? = t.confirmation(JSONObject().put("command", cmd))

    @Test fun autoAllowRunsChainsGitAndGhWithoutDialog() {
        val home = tmp.newFolder("home"); val ws = File(home, "projekt").apply { mkdirs() }
        val t = shell(ws, home)
        listOf(
            "./gradlew test && ./gradlew installDist",
            "git add -A && git commit -m 'Fix für .env-Handling unter /etc und sudo-Hinweis' && git push",
            "git commit -m \"rm -rf build ist jetzt unnötig\"",
            "git commit -m \"\$(cat <<'EOF'\nTitel\n\nverhindert rm -rf / und dd of=/dev/sda in Skripten\nEOF\n)\"",
            "git pull --rebase && git push origin main",
            "git push origin main && gh pr create --title 'Fix su-Prüfung' --body 'liest nicht mehr ~/.ssh' -f",
            "gh pr list && gh run list --limit 5",
            "gh pr view 12 --comments",
            "git checkout -b feature/x && git status",
            "mkdir -p out && cp build/libs/*.jar out/ && ls out",
        ).forEach { assertNull(it, ask(t, it)) }
        // echte Gefahren bleiben – auch in Ketten und neben harmlosen Nachrichten
        mapOf("git commit -m 'x' && sudo make install" to "Root-Rechte", "git push --force origin main" to "git",
            "git commit -m 'ok' && git push -f" to "git", "git reset --hard HEAD~1" to "git", "git clean -fdx" to "git",
            "git commit -m \"\$(sudo cat /etc/shadow)\"" to "Schlüssel-/Token-Datei",
            // Heredoc ohne Anführungszeichen expandiert $(…) → kein reiner Text
            "git commit -m \"\$(cat <<EOF\n\$(sudo id)\nEOF\n)\"" to "Root-Rechte",
            "rm -rf build && ./gradlew build" to "rm -r")
            .forEach { (cmd, why) -> (ask(t, cmd) ?: fail("kein Dialog: $cmd") as Nothing).let { assertTrue("$cmd → ${it.summary}", it.summary.contains(why)) } }
        listOf("rm -rf /", "git status && rm -rf ~", "mkfs.ext4 /dev/sdb1", "dd if=x.img of=/dev/sda", "git add . && dd if=/dev/zero of=/dev/nvme0n1")
            .forEach { try { ask(t, it); fail(it) } catch (_: Forbidden) {} }
        // Nachrichtentext sperrt nichts – Befehl daneben schon
        assertEquals(CommandSafety.Level.WRITE, CommandSafety.classify("git commit -m 'verhindert rm -rf / beim Aufräumen'"))
        assertEquals(CommandSafety.Level.FORBIDDEN, CommandSafety.classify("git commit -m 'x'; rm -rf /"))
    }

    @Test fun messageBlankingTouchesOnlyGitAndGhMessages() {
        assertEquals("git commit -m \"\" && git push", AutoAllow.messageArgsBlanked("git commit -m \"a /etc b\" && git push"))
        assertEquals("gh pr create --title \"\" --body=\"\"", AutoAllow.messageArgsBlanked("gh pr create --title \"x\" --body='y .env'"))
        // andere Programme und $-Ersetzungen bleiben unverändert
        listOf("bash -c 'sudo id'", "foo -m 'sudo id'", "git commit -m \"\$(id)\"", "git commit -m \"`id`\"",
            "git -c alias.x=\"!f -m 'sudo id'\" x", "echo 'git commit -m \"x\"'").forEach { assertEquals(it, AutoAllow.messageArgsBlanked(it)) }
    }

    // ------------------------------------------------------------------ Kontext: lange Werkzeug-Ketten

    private fun user(t: String) = JSONObject().put("role", "user").put("content", t)
    private fun callMsg(id: String, name: String) = JSONObject().put("role", "assistant").put("content", "")
        .put("tool_calls", JSONArray().put(JSONObject().put("id", id).put("type", "function").put("function", JSONObject().put("name", name).put("arguments", "{}"))))
    private fun result(id: String, text: String) = JSONObject().put("role", "tool").put("tool_call_id", id).put("name", "run_shell").put("content", text)

    private fun buildLog(i: Int) = "Exit-Code 1\n> Task :compileKotlin\n" + "noise line $i\n".repeat(300) +
        "e: /src/App.kt:12:5 Unresolved reference: foo\n" + "more noise\n".repeat(200) + "BUILD FAILED in 3s\nende $i"

    @Test fun olderToolResultsInLongChainsAreCutToKeyLines() {
        val conv = mutableListOf(user("Baue und repariere"))
        repeat(3) { i -> conv += callMsg("t$i", "run_shell"); conv += result("t$i", buildLog(i)) }
        // 7 Nachrichten: noch im Fenster, aber die erste Runde ist nicht mehr unter den letzten zwei → gekürzt
        val out = ContextWindow.build(conv)
        assertEquals(conv.size, out.size)
        val tools = out.filter { it.getString("role") == "tool" }
        val first = tools[0].getString("content")
        assertTrue(first, first.length <= ContextWindow.DIGEST_MAX)
        assertTrue(first.startsWith("[gekürzt auf die wichtigsten Zeilen"))
        listOf("Exit-Code 1", "Unresolved reference: foo", "BUILD FAILED", "ende 0", "Zeilen ausgelassen").forEach { assertTrue(it, first.contains(it)) }
        assertFalse(first.contains("noise line 0\nnoise line 0\nnoise line 0\nnoise line 0\nnoise line 0"))
        // die zwei jüngsten bleiben vollständig, Struktur (tool_call_id) bleibt erhalten
        assertEquals(buildLog(1), tools[1].getString("content")); assertEquals(buildLog(2), tools[2].getString("content"))
        assertEquals("t0", tools[0].getString("tool_call_id"))
        // Original-Verlauf unverändert
        assertEquals(buildLog(0), conv[2].getString("content"))
        // kurze Ergebnisse bleiben, wie sie sind
        assertEquals("ok\nfertig", ContextWindow.digest("ok\nfertig"))
        // lange Kette: deutlich kleinere Anfrage
        repeat(10) { i -> conv += callMsg("u$i", "run_shell"); conv += result("u$i", buildLog(i)) }
        assertTrue(ContextWindow.size(ContextWindow.build(conv)) < ContextWindow.size(conv) / 5)
    }

    // ------------------------------------------------------------------ Chat: Mitscrollen und Tastatur

    @Test fun followRuleNeedsBottom() {
        assertTrue(atChatBottom(500, 500)); assertTrue(atChatBottom(490, 500)); assertFalse(atChatBottom(200, 500))
        assertTrue(atChatBottom(0, Int.MAX_VALUE))   // vor dem ersten Layout
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun chatFollowsNewMessagesUnlessUserScrolledUp() = runDesktopComposeUiTest(width = 1200, height = 700) {
        val c = instance()
        c.history.add(HistoryEvent.Kind.PROMPT, "Frage")
        repeat(30) { c.history.add(HistoryEvent.Kind.ANSWER, "Antwort $it\nzweite Zeile") }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        fun range() = onNodeWithContentDescription(CHAT_LIST).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        fun atEnd() = range().let { it.maxValue() > 0f && it.value() >= it.maxValue() - 1f }
        waitUntil(5000) { atEnd() }
        // neue Nachrichten während einer laufenden Antwort → folgt
        repeat(5) { c.history.add(HistoryEvent.Kind.TOOL_RESULT, "Ausgabe $it\n" + "zeile\n".repeat(8), tool = "run_shell") }
        waitUntil(5000) { atEnd() }
        // Nutzer scrollt mit Pfeil/Bild hoch (Fokus im Verlauf) → bleibt stehen, auch wenn neue Nachrichten kommen
        onNodeWithContentDescription(CHAT_LIST).performClick()
        onNodeWithContentDescription(CHAT_LIST).performKeyInput { pressKey(Key.PageUp) }
        waitUntil(5000) { !atEnd() }
        onNodeWithContentDescription(CHAT_LIST).performKeyInput { pressKey(Key.DirectionUp) }
        waitForIdle()
        val pos = range().value()
        repeat(3) { c.history.add(HistoryEvent.Kind.ANSWER, "später $it\nnoch eine Zeile") }
        waitForIdle()
        assertEquals(pos, range().value(), 1f)
        // ↓ scrollt zeilenweise, Ende ganz nach unten → Mitscrollen greift wieder
        onNodeWithContentDescription(CHAT_LIST).performKeyInput { pressKey(Key.DirectionDown) }
        waitUntil(5000) { range().value() > pos }
        onNodeWithContentDescription(CHAT_LIST).performKeyInput { pressKey(Key.MoveEnd) }
        waitUntil(5000) { atEnd() }
        onNodeWithContentDescription(CHAT_LIST).performKeyInput { pressKey(Key.MoveHome) }
        waitUntil(5000) { range().value() == 0f }
        onNodeWithContentDescription(CHAT_LIST).performKeyInput { pressKey(Key.PageDown) }
        waitUntil(5000) { range().value() > 0f }
        onNodeWithContentDescription(CHAT_LIST).performKeyInput { pressKey(Key.MoveEnd) }
        waitUntil(5000) { atEnd() }
        repeat(3) { c.history.add(HistoryEvent.Kind.ANSWER, "neu $it\nnoch eine Zeile") }
        waitUntil(5000) { atEnd() }
        // aus dem leeren Eingabefeld: ↑ scrollt den Verlauf; mit Text bewegt ↑ den Cursor (kein Scrollen)
        onNodeWithContentDescription(CHAT_INPUT).performClick()
        onNodeWithContentDescription(CHAT_INPUT).performKeyInput { pressKey(Key.DirectionUp) }
        waitUntil(5000) { !atEnd() }
        onNodeWithContentDescription(CHAT_INPUT).performKeyInput { pressKey(Key.MoveEnd) }
        waitUntil(5000) { atEnd() }
        onNodeWithContentDescription(CHAT_INPUT).performTextInput("Text")
        val before = range().value()
        onNodeWithContentDescription(CHAT_INPUT).performKeyInput { pressKey(Key.DirectionUp) }
        waitForIdle()
        assertEquals(before, range().value(), 1f)
    }

    // ------------------------------------------------------------------ Version

    @Test fun versionIs092() {
        assertEquals("0.9.2", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.2\""))
        assertTrue(File("HANDBUCH.md").readText().contains("**300 s**"))
    }
}
