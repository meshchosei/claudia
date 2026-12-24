package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.code.CodeInspector
import app.claudia.code.FileSnapshot
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.CliBackends
import app.claudia.llm.CliChat
import app.claudia.llm.FileEdit
import app.claudia.llm.LlmModel
import app.claudia.llm.ToolEvent
import app.claudia.ui.CODE_STATUS
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.CodeWindowContent
import java.io.File
import java.nio.file.Files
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

/** „Folge der KI“ während eines laufenden CLI-Auftrags: Datei-Aufrufe, Änderungen auf der Festplatte und Pfade. */
@OptIn(ExperimentalTestApi::class)
class FollowCliTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private lateinit var gates: File
    @After fun tearDown() { apps.forEach { a -> a.sessions.value.forEach { s -> runCatching { a.stop(session = s) } }; runCatching { a.shutdown() } } }

    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!ok()) { assertTrue("Zeitüberschreitung: $what", System.currentTimeMillis() < end); Thread.sleep(10) }
    }

    // ---- Nachgestelltes `claude -p`: läuft im Arbeitsordner und wartet an jedem [gate], bis der Test ihn mit [go] öffnet

    private fun gate(n: String) = "touch '$gates/at-$n'; while [ ! -f '$gates/$n' ]; do sleep 0.02; done"
    private fun reached(n: String) = waitFor("Haltepunkt $n") { File(gates, "at-$n").exists() }
    private fun go(n: String) { File(gates, n).writeText("") }
    private fun line(o: JSONObject) = "cat <<'ENDE'\n$o\nENDE"
    private fun message(type: String, block: JSONObject) = line(JSONObject().put("type", type).put("message", JSONObject().put("content", JSONArray().put(block))))
    private fun use(id: String, tool: String, vararg input: Pair<String, Any>) =
        message("assistant", JSONObject().put("type", "tool_use").put("id", id).put("name", tool).put("input", JSONObject(input.toMap())))
    private fun done(id: String) = message("user", JSONObject().put("type", "tool_result").put("tool_use_id", id).put("content", "ok"))

    /** CLAUDiA, deren Modell das Skript aus [steps] ist; [files] liegen vorher im Arbeitsordner. */
    private fun claudia(vararg steps: String, files: Map<String, String> = emptyMap(), ws: File = tmp.newFolder()): Pair<Claudia, ChatSession> {
        val dir = tmp.newFolder()
        File(dir, "claude").apply { writeText("#!/bin/sh\ncat >/dev/null\n" + steps.joinToString("\n") + "\necho '{\"type\":\"result\",\"result\":\"fertig\"}'\n"); setExecutable(true) }
        val m = CliBackends.detect(CliBackends.DEFAULT_TEXT, mapOf("PATH" to dir.path), tmp.newFolder()).first.single { it.id == "claude-sonnet" }
        files.forEach { (n, t) -> File(ws, n).apply { parentFile.mkdirs(); writeText(t) } }
        val cli = CliChat({ ws }, liveProgress = { true })
        val c = Claudia(Config(tmp.newFolder()), FakeHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply = cli.complete(model, messages, tools)
        }, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), autoFollowUp = false, gui = true)
        apps += c; c.setWorkspace(ws); c.selectModel(m)
        return c to c.activeTab.value
    }
    private fun gates() { gates = tmp.newFolder() }
    private fun Claudia.begin(s: ChatSession) = assertTrue(send("los", session = s))
    private fun finished(s: ChatSession) = waitFor("Lauf fertig") { !s.busy.value }

    // ------------------------------------------------------------------ Datei-Aufrufe der claude CLI

    @Test fun writeAndEditAppearAtOnceWithRelativeAndAbsolutePaths() {
        gates(); val ws = tmp.newFolder()
        val (c, s) = claudia(
            use("t1", "Write", "file_path" to "src/Neu.kt", "content" to "class Neu\n"), gate("1"),
            "mkdir -p src; printf 'class Neu\\n' > src/Neu.kt", done("t1"), gate("2"),
            use("t2", "Edit", "file_path" to "$ws/a.kt", "old_string" to "zwei", "new_string" to "ZWEI"), gate("3"),
            "printf 'eins\\nZWEI\\ndrei\\n' > a.kt", done("t2"), gate("4"),
            files = mapOf("a.kt" to "eins\nzwei\ndrei\n"), ws = ws)
        val w = c.openCodeWindow(s.id)!!
        c.begin(s)
        // relativ, Datei gibt es noch nicht: der Inhalt kommt aus dem Aufruf
        waitFor("Vorschau") { w.shownLive != null }; reached("1")
        assertEquals("src/Neu.kt", w.shownLive!!.path); assertEquals("class Neu\n", w.shownLive!!.text); assertEquals("Neu.kt", w.busy!!.name)
        go("1"); waitFor("geschrieben") { w.live == null && w.current?.path == "src/Neu.kt" }
        assertNull(w.busy); assertEquals(setOf(1), w.addedLines(w.current!!)); assertTrue(s.busy.value)
        // absolut, vorhandene Datei
        go("2"); waitFor("Edit") { w.shownLive?.path == "a.kt" }
        assertEquals("eins\nZWEI\ndrei\n", w.shownLive!!.text); assertEquals(setOf(2), w.shownLive!!.added); assertEquals(2, w.jump!!.line)
        go("3"); waitFor("geändert") { w.live == null && w.current?.text == "eins\nZWEI\ndrei\n" }
        assertEquals(setOf(2), w.addedLines(w.current!!)); assertTrue("noch vor dem Ende des Laufs", s.busy.value)
        go("4"); finished(s); assertEquals(setOf("$ws/src/Neu.kt", "$ws/a.kt").map { File(it).canonicalPath }.toSet(), s.changedFiles.value)
    }

    /** Die gemeldete Lücke: der Inspektor bekam nichts, wenn er erst nach dem Start des CLI-Laufs geöffnet wurde. */
    @Test fun inspectorOpenedDuringTheRunCatchesUp() {
        gates()
        val (c, s) = claudia(use("t1", "Write", "file_path" to "a.kt", "content" to "neu\n"), gate("1"),
            "printf 'neu\\n' > a.kt", done("t1"), use("t2", "Write", "file_path" to "b.kt", "content" to "b\n"), gate("2"))
        c.begin(s); reached("1")
        waitFor("Statusleiste") { s.activity.value?.contains("Write a.kt") == true }
        val w = c.openCodeWindow(s.id)!!
        assertEquals("laufender Aufruf sofort sichtbar", "a.kt", w.shownLive?.path)
        go("1"); waitFor("folgt weiter") { w.shownLive?.path == "b.kt" }
        assertTrue(s.busy.value); go("2"); finished(s)
    }

    // ------------------------------------------------------------------ Änderungen auf der Festplatte während des Laufs

    @Test fun diskChangesShowUpBeforeTheRunEnds() {
        gates()
        val (c, s) = claudia(gate("1"), "printf 'eins\\nneu\\nzwei\\n' > a.kt", gate("2"), "printf 'x\\n' > ganz-neu.txt", gate("3"),
            files = mapOf("a.kt" to "eins\nzwei\n", "b.kt" to "b\n"))
        val w = c.openCodeWindow(s.id)!!
        c.begin(s); reached("1"); Thread.sleep(400)                 // Ausgangsstand ist vorgemerkt
        assertNull(w.current)
        val at = System.currentTimeMillis(); go("1")
        waitFor("a.kt live") { w.current?.path == "a.kt" }
        assertTrue("sofort, nicht erst am Ende", System.currentTimeMillis() - at < 3_000 && s.busy.value)
        assertEquals("eins\nneu\nzwei\n", w.current!!.text)
        assertEquals("nur die geänderte Zeile, obwohl die Datei nie offen war", setOf(2), w.addedLines(w.current!!)); assertEquals(2, w.jump!!.line)
        assertTrue(File(w.root, "a.kt").path in s.changedFiles.value)
        go("2"); waitFor("neue Datei live") { w.current?.path == "ganz-neu.txt" }
        assertEquals(setOf(1), w.addedLines(w.current!!)); assertTrue(s.busy.value)
        go("3"); finished(s); assertEquals("ganz-neu.txt", w.current!!.path)
    }

    @Test fun ownUnsavedTextIsKeptAndOwnSavingIsNotTheModels() {
        gates()
        val (c, s) = claudia(gate("1"), "printf 'vom Modell\\n' > a.kt", gate("2"), files = mapOf("a.kt" to "alt\n", "b.kt" to "b\n"))
        val w = c.openCodeWindow(s.id)!!; val b = File(w.root, "b.kt")
        c.begin(s); reached("1")
        w.open(b); w.current!!.text = "meins\n"; assertTrue(w.save(w.current!!)); Thread.sleep(600)
        assertTrue(s.changedFiles.value.isEmpty())
        w.current!!.text = "Entwurf\n"; go("1")
        waitFor("erkannt") { s.changedFiles.value.isNotEmpty() }
        assertEquals(setOf(File(w.root, "a.kt").path), s.changedFiles.value)
        assertEquals("b.kt", w.current!!.path); assertEquals("Entwurf\n", w.current!!.text)
        go("2"); finished(s)
    }

    // ------------------------------------------------------------------ Pfade

    @Test fun symlinkedWorkspaceAndPathsReachTheSameFile() {
        gates(); val real = tmp.newFolder().canonicalFile; val link = File(tmp.root, "verknuepft")
        Files.createSymbolicLink(link.toPath(), real.toPath())
        val (c, s) = claudia(use("t1", "Write", "file_path" to "$link/a.kt", "content" to "eins\n"), gate("1"), done("t1"),
            use("t2", "Edit", "file_path" to "$real/a.kt", "old_string" to "alt", "new_string" to "zwei"), gate("2"),
            files = mapOf("a.kt" to "alt\n"), ws = link)
        val w = c.openCodeWindow(s.id)!!
        c.begin(s); waitFor("über die Verknüpfung") { w.shownLive?.text == "eins\n" }
        assertEquals(File(real, "a.kt"), w.shownFile)
        go("1"); waitFor("direkt") { w.shownLive?.text == "zwei\n" }; assertEquals(File(real, "a.kt"), w.shownFile)
        go("2"); finished(s); assertEquals(setOf("$real/a.kt"), s.changedFiles.value)
        // der Tab wechselt den Ordner: der nächste Aufruf gilt sofort dort
        val other = tmp.newFolder().canonicalFile; File(other, "c.kt").writeText("c\n"); c.setWorkspace(other)
        w.onTool(ToolEvent.Writing("x", FileEdit("./c.kt", "d\n"), true)); assertEquals(File(other, "c.kt"), w.shownFile)
    }

    @Test fun statusLineNamesFilesWithoutAPreview() = runDesktopComposeUiTest(width = 1100, height = 700) {
        val (c, s) = claudia(); val w = c.openCodeWindow(s.id)!!
        File(w.root, "bild.bin").writeBytes(byteArrayOf(0, 1, 2))
        setContent { ClaudiaTheme(false) { CodeWindowContent(c, w) } }
        fun status(text: String) { waitForIdle(); onNodeWithContentDescription(CODE_STATUS).assert(hasStateDescription(text)) }
        w.onTool(ToolEvent.Writing("1", FileEdit("../fremd.kt", "z"), true)); assertNull(w.live)
        status("KI schreibt außerhalb des Arbeitsordners: fremd.kt …")
        w.onTool(ToolEvent.Writing("2", FileEdit("bild.bin", old = "a", new = "b"), true)); assertNull("keine leere Vorschau", w.live)
        status("KI schreibt: bild.bin …")
        w.onTool(ToolEvent.Finished("2", false, null)); status("Folge der KI: wartet auf Änderungen")
    }

    // ------------------------------------------------------------------ Werkzeugnamen

    @Test fun commonToolNamesAreRecognised() {
        fun of(tool: String, json: String) = FileEdit.of(tool, JSONObject(json))
        for (n in listOf("write", "Write", "write_file", "WRITE_FILE", "create_file", "CreateFile"))
            assertEquals(n, FileEdit("a", "x"), of(n, """{"file_path":"a","content":"x"}"""))
        for (n in listOf("edit", "Edit", "edit_file", "Edit_File"))
            assertEquals(n, FileEdit("a", old = "x", new = "y"), of(n, """{"path":"a","old_string":"x","new_string":"y"}"""))
        val swaps = listOf(FileEdit.Swap("a", "b"), FileEdit.Swap("c", "", true))
        for (n in listOf("multi_edit", "MultiEdit", "multiedit"))
            assertEquals(n, FileEdit("a", edits = swaps), of(n, """{"file_path":"a","edits":[{"old_string":"a","new_string":"b"},{"old_string":"c","new_string":"","replace_all":true}]}"""))
        for (n in listOf("patch", "Patch", "apply_patch")) {
            assertEquals(FileEdit("src/a.kt"), of(n, JSONObject().put("patch", "--- a/src/a.kt\t2026\n+++ b/src/a.kt\t2026\n@@ -1 +1 @@\n-x\n+y").toString()))
            assertEquals(FileEdit("neu.kt"), of(n, JSONObject().put("input", "*** Begin Patch\n*** Add File: neu.kt\n+x\n").toString()))
        }
        assertNull("Pfad noch unvollständig", FileEdit.partial("patch", """{"patch":"+++ b/src/a"""))
        assertEquals(FileEdit("a"), FileEdit.partial("MultiEdit", """{"file_path":"a","edits":[{"old_string":"a","""))
        for (n in listOf("read_file", "Read", "run_shell", "Bash", "list_dir")) { assertFalse(FileEdit.writes(n)); assertNull(of(n, """{"path":"a"}""")) }
    }

    @Test fun multiEditShowsAllReplacements() {
        val (c, s) = claudia(files = mapOf("a.kt" to "a\nb\nc\n")); val w = c.openCodeWindow(s.id)!!
        val e = FileEdit("a.kt", edits = listOf(FileEdit.Swap("a\n", "A\n"), FileEdit.Swap("c\n", "C\n")))
        w.onTool(ToolEvent.Writing("1", e, true)); assertEquals("A\nb\nC\n", w.shownLive!!.text); assertEquals(setOf(1, 3), w.shownLive!!.added)
        File(w.root, "a.kt").writeText("A\nb\nC\n"); w.onTool(ToolEvent.Finished("1", true, "a.kt"))
        assertEquals(setOf(1, 3), w.addedLines(w.current!!))
    }

    // ------------------------------------------------------------------ Vorgemerkte Texte

    @Test fun onlyTheSnapshotsOwnStateIsRemembered() {
        val (c, s) = claudia(files = mapOf("a.kt" to "a\n", "b.kt" to "b\n")); val w: CodeInspector = c.openCodeWindow(s.id)!!
        val a = File(w.root, "a.kt"); val b = File(w.root, "b.kt")
        val snap = FileSnapshot.take(w.root)!!
        b.writeText("b\nschon neu\n")                                // zwischen Aufnahme und Lesen geändert
        w.remember(snap, budgetMs = 5_000)
        a.writeText("a\nzwei\n"); w.filesChanged(setOf(a.path), emptySet()); assertEquals(setOf(2), w.addedLines(w.current!!))
        w.filesChanged(setOf(b.path), emptySet()); assertTrue("Ausgangsstand unbekannt: nichts Falsches kennzeichnen", w.addedLines(w.current!!).isEmpty())
    }
}
