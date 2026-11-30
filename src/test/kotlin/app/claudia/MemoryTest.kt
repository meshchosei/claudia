package app.claudia

import app.claudia.agent.AgentLoop
import app.claudia.agent.ContextWindow
import app.claudia.agent.History
import app.claudia.agent.MemoryStore
import app.claudia.agent.SessionArchive
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ToolCall
import app.claudia.tools.ToolRegistry
import kotlinx.coroutines.runBlocking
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
import java.io.File

/** 3-Stufen-Gedächtnis: memory.md (remember_fact/forget_fact), gleitendes Kontextfenster + Rolling Summary, search_history. */
class MemoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private var app: Claudia? = null
    @After fun tearDown() { app?.shutdown() }
    private val model = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")

    // ------------------------------------------------------------------ Stufe 1: memory.md

    @Test fun rememberAndForgetFactsGlobalAndProject() = runBlocking {
        val ws = tmp.newFolder("ws"); val global = File(tmp.newFolder("cfg"), "memory.md")
        val m = MemoryStore(global) { ws }
        val (remember, forget) = m.tools()
        assertEquals("remember_fact", remember.name); assertEquals("forget_fact", forget.name)
        assertNull(remember.confirmation(JSONObject()))                         // ohne Rückfrage
        assertTrue(remember.run(JSONObject().put("scope", "project").put("fact", "Build mit ./gradlew test --offline")).text.startsWith("Gemerkt (Projekt, 1/40)"))
        remember.run(JSONObject().put("scope", "global").put("fact", "Nutzer bevorzugt Deutsch"))
        remember.run(JSONObject().put("scope", "project").put("fact", "build mit ./GRADLEW test --offline"))   // Duplikat → nicht doppelt
        assertEquals(listOf("build mit ./GRADLEW test --offline"), m.facts(MemoryStore.Scope.PROJECT))
        assertTrue(File(ws, ".claudia/memory.md").readText().contains("- build mit ./GRADLEW test --offline"))
        assertTrue(global.readText().contains("- Nutzer bevorzugt Deutsch"))
        val block = m.promptBlock()
        assertTrue(block, block.startsWith("GEDÄCHTNIS") && block.contains("Global:\n- Nutzer bevorzugt Deutsch") && block.contains("Projekt:\n- build mit"))
        // ungültiger scope
        assertTrue(remember.run(JSONObject().put("scope", "irgendwo").put("fact", "x")).isError)
        // forget über beide Bereiche
        assertTrue(forget.run(JSONObject().put("query", "gradlew")).text.startsWith("Vergessen (1)"))
        assertTrue(m.facts(MemoryStore.Scope.PROJECT).isEmpty())
        assertTrue(forget.run(JSONObject().put("query", "gibtsnicht")).text.contains("Kein gemerkter Fakt"))
    }

    @Test fun memoryIsHardLimitedTo40ShortFactsAndRedacted() {
        val m = MemoryStore(File(tmp.newFolder(), "memory.md")) { tmp.root }
        repeat(45) { m.remember(MemoryStore.Scope.GLOBAL, "Fakt $it") }
        val facts = m.facts(MemoryStore.Scope.GLOBAL)
        assertEquals(MemoryStore.MAX_FACTS, facts.size)
        assertEquals("Fakt 5", facts.first()); assertEquals("Fakt 44", facts.last())   // älteste fallen weg
        m.remember(MemoryStore.Scope.GLOBAL, "x".repeat(500) + "\nzweite Zeile")
        assertTrue(m.facts(MemoryStore.Scope.GLOBAL).last().length <= MemoryStore.MAX_LEN)
        m.remember(MemoryStore.Scope.GLOBAL, "Key ist sk-or-v1-0123456789abcdef0123456789abcdef")
        assertFalse(m.facts(MemoryStore.Scope.GLOBAL).last().contains("0123456789abcdef0123"))
        assertEquals("", MemoryStore(File(tmp.newFolder(), "m.md")) { tmp.newFolder() }.promptBlock())
    }

    @Test fun memoryFlowsIntoSystemPromptAndToolsAreRegistered() {
        val c = claudia()
        assertTrue(listOf("remember_fact", "forget_fact", "search_history").all { n -> c.tools[n] != null })
        c.memory.remember(MemoryStore.Scope.PROJECT, "Tests liegen in src/test/kotlin")
        val p = c.systemPrompt()
        assertTrue(p.contains("GEDÄCHTNIS") && p.contains("- Tests liegen in src/test/kotlin") && p.contains("search_history"))
        assertTrue(File(c.config.dir, "memory.md").path.endsWith("memory.md"))
    }

    // ------------------------------------------------------------------ Stufe 2: Kontextfenster + Rolling Summary

    private fun user(t: String) = JSONObject().put("role", "user").put("content", t)
    private fun answer(t: String) = JSONObject().put("role", "assistant").put("content", t)
    private fun callMsg(id: String, name: String) = JSONObject().put("role", "assistant").put("content", "")
        .put("tool_calls", JSONArray().put(JSONObject().put("id", id).put("type", "function").put("function", JSONObject().put("name", name).put("arguments", "{}"))))
    private fun result(id: String, name: String, text: String) = JSONObject().put("role", "tool").put("tool_call_id", id).put("name", name).put("content", text)

    @Test fun windowKeepsLast8InFullAndSummarizesOlderTurns() {
        val conv = mutableListOf<JSONObject>()
        repeat(10) { i ->
            conv += user("Frage $i"); conv += callMsg("c$i", "read_file"); conv += result("c$i", "read_file", "Zeile A$i\n" + "x\n".repeat(200)); conv += answer("Antwort $i")
        }
        conv += user("Aktuelle Frage")
        val out = ContextWindow.build(conv)
        val summary = out.first()
        assertEquals("system", summary.getString("role"))
        val lines = summary.getString("content").lines().drop(1)
        assertTrue("höchstens 5 Zeilen: $lines", lines.size in 1..ContextWindow.SUMMARY_LINES)
        assertTrue(lines.first(), lines.first().startsWith("- (") && lines.first().contains("ältere Aufträge"))
        assertTrue(summary.getString("content").contains("Nutzer: Frage") && summary.getString("content").contains("Werkzeuge: read_file"))
        // aktuelle Frage unverändert am Ende
        assertEquals("Aktuelle Frage", out.last().getString("content"))
        // ältere Tool-Ergebnisse: höchstens Einzeiler, nie Volltext; keine verwaisten tool-Nachrichten
        assertTrue(out.none { it.optString("content").contains("x\nx\nx") })
        assertTrue(out.none { it.optString("role") == "tool" })
        assertTrue(out.any { it.optString("content").contains("[read_file → Zeile A9 (+200 Zeilen, gekürzt)]") })
        assertTrue("deutlich kleiner", ContextWindow.size(out) < ContextWindow.size(conv) / 5)
    }

    @Test fun currentTaskKeepsToolStructureAndCompactsOlderResults() {
        val conv = mutableListOf(user("Alt"), answer("Alte Antwort"), user("Baue das Projekt"))
        repeat(6) { i -> conv += callMsg("t$i", "run_shell"); conv += result("t$i", "run_shell", "Ausgabe $i\n" + "log\n".repeat(50)) }
        val out = ContextWindow.build(conv)
        val from = out.indexOfFirst { it.optString("content") == "Baue das Projekt" }
        val task = out.subList(from, out.size)
        assertEquals(13, task.size)                                     // ganze Struktur des laufenden Auftrags
        val tools = task.filter { it.getString("role") == "tool" }
        assertEquals(6, tools.size)
        assertTrue(tools.take(2).all { it.getString("content").startsWith("Ausgabe") && it.getString("content").contains("gekürzt") })
        assertTrue(tools.last().getString("content").contains("log\nlog"))  // letzte im Fenster: Volltext
        // kurze Gespräche bleiben unverändert
        assertEquals(listOf(user("a"), answer("b")).map { it.toString() }, ContextWindow.build(listOf(user("a"), answer("b"))).map { it.toString() })
    }

    @Test fun agentSendsOnlyTheWindowToTheModel() = runBlocking {
        var seen = emptyList<JSONObject>()
        val llm = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply { seen = messages; return ChatReply("ok", emptyList()) }
        }
        val loop = AgentLoop(llm, ToolRegistry(emptyList()), { true }, History(), { "SYS" })
        repeat(12) { loop.run("Frage $it", model) }
        assertEquals(24, loop.conversation.size)                         // voller Verlauf bleibt lokal erhalten
        assertEquals("SYS", seen.first().getString("content"))
        assertTrue(seen[1].getString("content").startsWith(ContextWindow.SUMMARY_HEAD))
        assertEquals(ContextWindow.WINDOW + 2, seen.size)                 // System + Zusammenfassung + 8 Nachrichten
    }

    // ------------------------------------------------------------------ Stufe 3: Archiv + search_history

    @Test fun archiveStoresSessionsAndSearchHistoryFindsThem() = runBlocking {
        val a = SessionArchive(tmp.newFolder("history"))
        assertNull(a.save(listOf(answer("nur Antwort")), "/ws"))       // ohne Nutzerfrage: nichts
        val f = a.save(listOf(user("Wie heißt der Docker-Container für Postgres?"), callMsg("1", "run_shell"),
            result("1", "run_shell", "pg-main  postgres:16\nweitere"), answer("Der Container heißt pg-main.")), "/home/u/projekt")!!
        assertTrue(f.name.endsWith(".jsonl"))
        a.save(listOf(user("Anderes Thema: Kotlin Coroutines"), answer("Coroutines sind leichtgewichtig.")), "/ws2")
        val hits = a.search("postgres container")
        assertTrue(hits.isNotEmpty())
        assertEquals("/home/u/projekt", hits.first().workspace)
        val tool = a.SearchTool()
        assertNull(tool.confirmation(JSONObject().put("query", "x")))     // nur lesend
        val out = tool.run(JSONObject().put("query", "pg-main"))
        assertTrue(out.text, out.text.contains("Treffer") && out.text.contains("pg-main") && out.text.contains("/home/u/projekt"))
        assertTrue(tool.run(JSONObject().put("query", "nirgendwo")).text.startsWith("Keine Treffer"))
    }

    @Test fun newChatAndShutdownArchiveTheSession() = runBlocking {
        val c = claudia()
        c.agent.run("Merke: Server heißt bunker", model)
        c.newChat()
        assertTrue(c.agent.conversation.isEmpty())
        assertEquals(1, c.archive.sessions().size)
        assertTrue(c.archive.dir.path.startsWith(tmp.root.path))           // Tests schreiben nie ins echte Archiv
        assertTrue(c.archive.search("bunker").isNotEmpty())
        c.agent.run("Zweite Sitzung", model)
        c.shutdown(); app = null
        assertEquals(2, c.archive.sessions().size)
    }

    private fun claudia(): Claudia = Claudia(Config(tmp.newFolder("cfg")), FakeHttp(), object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("ok", emptyList())
    }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder())
        .also { app = it; it.setWorkspace(tmp.newFolder("ws")) }
}
