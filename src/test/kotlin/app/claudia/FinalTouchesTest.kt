package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.LlmDiscovery
import app.claudia.tools.FileGuard
import app.claudia.tools.Glob
import app.claudia.tools.SearchFilesTool
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.CHAT_LIST
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.EXPAND_OUTPUT
import kotlinx.coroutines.runBlocking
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

/** Abschluss v0.9: portable JDK-Erkennung, durchgehende Maus-Auswahl im Chat, search_files mit Klammer-Globs. */
class FinalTouchesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    // ------------------------------------------------------------------ 1. JDK 17–21

    @Test fun gradlePropertiesIsPortableAndJdkIsDetected() {
        assertFalse("kein maschinenspezifischer JDK-Pfad", File("gradle.properties").readText().contains("org.gradle.java.home"))
        assertTrue(File("README.md").readText().contains("JDK 17–21"))
        assertTrue(File("build-release.sh").readText().contains("find-jdk.sh") && File("build-release.sh").readText().contains("claudia_select_jdk"))
        assertTrue(File("build-release.sh").readText().contains("find-jdk.sh") && File("build-release.sh").readText().contains("claudia_select_jdk"))
        listOf("gradlew").forEach { f ->
            val t = File(f).readText(); assertTrue(f, t.contains("find-jdk.sh") && t.contains("claudia_select_jdk"))
        }
        // ungültiges JAVA_HOME → bekanntes JDK 17–21 wird gefunden (dieses Test-JDK selbst ist eines)
        val p = ProcessBuilder("sh", "-c", ". gradle/find-jdk.sh; JAVA_HOME=/gibt/es/nicht; claudia_select_jdk && claudia_jdk_version \"\$JAVA_HOME/bin/java\"")
            .redirectErrorStream(false).start()
        val out = p.inputStream.bufferedReader().readText().trim(); p.waitFor()
        val sys = System.getProperty("java.specification.version").toInt()
        if (sys in 17..21 || File("/usr/lib/jvm/java-21-openjdk-amd64/bin/java").canExecute()) {
            assertEquals(0, p.exitValue())
            assertTrue("Version $out", out.toInt() in 17..21)
        }
        // passendes JAVA_HOME bleibt unverändert
        val home = System.getProperty("java.home")
        if (sys in 17..21) {
            val q = ProcessBuilder("sh", "-c", ". gradle/find-jdk.sh; JAVA_HOME='$home'; claudia_select_jdk; printf %s \"\$JAVA_HOME\"").start()
            assertEquals(home, q.inputStream.bufferedReader().readText()); q.waitFor()
        }
    }

    // ------------------------------------------------------------------ 2a. Chat: durchgehende Auswahl

    private fun instance(): Claudia {
        val c = Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) })
        apps += c; c.setWorkspace(tmp.newFolder()); return c
    }

    /**
     * Alle Nachrichten liegen gleichzeitig in EINEM SelectionContainer (scrollbare Column statt LazyColumn): auch weggescrollte
     * Nachrichten sind zusammengesetzt – nur so kann eine Maus-Auswahl über viele Nachrichten hinweg kopiert werden.
     */
    @OptIn(ExperimentalTestApi::class)
    @Test fun chatComposesAllMessagesForContinuousSelection() = runDesktopComposeUiTest(width = 1200, height = 700) {
        val c = instance()
        c.history.add(HistoryEvent.Kind.PROMPT, "Erste Frage")
        repeat(40) { c.history.add(HistoryEvent.Kind.ANSWER, "Antwort Nummer $it\nmit zweiter Zeile") }
        c.history.add(HistoryEvent.Kind.TOOL_RESULT, "x".repeat(900), tool = "run_shell")
        c.history.add(HistoryEvent.Kind.PROMPT, "Letzte Frage")
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        // nach dem Laden steht der Chat am Ende …
        fun range() = onNodeWithContentDescription(CHAT_LIST).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        waitUntil(5000) { range().let { it.maxValue() > 0f && it.value() >= it.maxValue() - 1f } }
        onNodeWithText("Letzte Frage", useUnmergedTree = true).assertExists()
        // … und trotzdem sind auch die weit oben liegenden Nachrichten zusammengesetzt (LazyColumn hätte sie verworfen)
        onNodeWithText("Erste Frage", useUnmergedTree = true).assertExists()
        repeat(40) { onNodeWithText("Antwort Nummer $it\nmit zweiter Zeile", useUnmergedTree = true).assertExists() }
        // Nachrichtentext hat keine Klickfläche (die würde das Ziehen einer Auswahl stören); Aufklappen über eigenen Schalter
        val long = onNodeWithText("x".repeat(600) + " …", useUnmergedTree = true).fetchSemanticsNode()
        assertNull(long.config.getOrNull(SemanticsActions.OnClick))
        onNodeWithContentDescription(EXPAND_OUTPUT, substring = true, useUnmergedTree = true).performClick(); waitForIdle()
        onNodeWithText("x".repeat(900), useUnmergedTree = true).assertExists()
        // Tastatur-Scrollen bleibt: Pos1 bei leerem Eingabefeld → ganz nach oben
        onNodeWithContentDescription(CHAT_INPUT).performClick()
        onNodeWithContentDescription(CHAT_INPUT).performKeyInput { pressKey(Key.MoveHome) }
        waitUntil(5000) { range().value() == 0f }
        onNodeWithContentDescription(CHAT_INPUT).performKeyInput { pressKey(Key.MoveEnd) }
        waitUntil(5000) { range().let { it.value() >= it.maxValue() - 1f } }
        onNodeWithContentDescription(app.claudia.ui.CHAT_SCROLLBAR).assertExists()
    }

    // ------------------------------------------------------------------ 2b. search_files

    @Test fun globSupportsBracesQuestionMarksAndDoubleStar() {
        val g = Glob.toRegex("*.{kt,java,sh}")
        listOf("App.kt", "Main.java", "build.sh").forEach { assertTrue(it, g.matches(it)) }
        listOf("App.kts", "notes.md", "kt", "a.kt.bak").forEach { assertFalse(it, g.matches(it)) }
        assertTrue(Glob.toRegex("test_?.py").matches("test_1.py")); assertFalse(Glob.toRegex("test_?.py").matches("test_12.py"))
        assertTrue(Glob.toRegex("[ab]*.txt").matches("alpha.txt")); assertFalse(Glob.toRegex("[!ab]*.txt").matches("alpha.txt"))
        val deep = Glob.toRegex("src/**/*.kt")
        listOf("src/A.kt", "src/x/y/B.kt").forEach { assertTrue(it, deep.matches(it)) }
        assertFalse(deep.matches("test/A.kt"))
        assertTrue(Glob.toRegex("*.{kt,{java,groovy}}").matches("x.groovy"))
    }

    @Test fun searchFilesRecursesWithBraceGlobAndSkipsBinaries() = runBlocking {
        val ws = tmp.newFolder("build")                       // Suchordner darf selbst „build“ heißen
        fun put(p: String, t: String) = File(ws, p).apply { parentFile.mkdirs(); writeText(t) }
        put("a/App.kt", "val needle = 1"); put("a/b/c/Deep.java", "// needle tief"); put("tools/run.sh", "echo needle")
        put("notes.md", "needle im Markdown"); put("node_modules/x/y.kt", "needle ignoriert")
        File(ws, "a/Fake.kt").writeBytes(byteArrayOf(0x6e, 0x65, 0x65, 0x64, 0x6c, 0x65, 0, 1, 2, 0x0a))   // „needle“ + NUL = binär
        val tool = SearchFilesTool(FileGuard({ ws }, tmp.newFolder("home")))
        val out = tool.run(JSONObject().put("pattern", "needle").put("glob", "*.{kt,java,sh}")).text
        listOf("a/App.kt:1", "a/b/c/Deep.java:1", "tools/run.sh:1").forEach { assertTrue("$it in\n$out", out.contains(it)) }
        listOf("notes.md", "node_modules", "Fake.kt").forEach { assertFalse("$it in\n$out", out.contains(it)) }
        val deep = tool.run(JSONObject().put("pattern", "needle").put("glob", "a/**/*.java")).text
        assertTrue(deep, deep.contains("a/b/c/Deep.java:1")); assertFalse(deep, deep.contains("App.kt"))
        val bad = tool.run(JSONObject().put("pattern", "needle").put("glob", "*.{kt"))
        assertTrue(bad.isError)
    }
}
