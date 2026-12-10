package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.CliBackends
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** v0.9.32: eigene Nachricht bearbeiten und den Verlauf ab dort neu starten („Edit & Retry“). */
class Release0932Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    /** Jede Anfrage merkt sich die Nutzer-/Assistenten-Nachrichten, die das Modell bekommt (= Kontext, den auch das CLI-Backend erhält). */
    private fun instance(seen: MutableList<List<String>> = CopyOnWriteArrayList()) =
        Claudia(Config(tmp.newFolder()), JdkHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                seen += messages.filter { it.optString("role") in setOf("user", "assistant") }.map { it.optString("content") }
                return ChatReply("Antwort auf " + messages.last().optString("content"), emptyList())
            }
        }, mcpPort = 0, discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(),
            autoFollowUp = false, instancesDir = tmp.newFolder(), gui = true).also {
            apps += it; it.setWorkspace(tmp.newFolder()); it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")); it.startServer()
        }

    private fun Claudia.ask(text: String) {
        assertTrue(sendWithAttachments(text))
        val end = System.currentTimeMillis() + 15_000
        while (busy.value) { if (System.currentTimeMillis() > end) throw AssertionError("Zeitüberschreitung"); Thread.sleep(20) }
    }

    private fun Claudia.prompts() = history.events.value.filter { it.kind == HistoryEvent.Kind.PROMPT }

    @Test fun versionIs0932() {
        assertEquals("0.9.33", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.33\""))
        assertEquals("# CLAUDiA v0.9.33", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.33"))
        val page = File("docs/index.html").readText()
        assertTrue(page.contains("\"softwareVersion\": \"0.9.33\""))
        assertTrue(page.contains("claudia_0.9.33_amd64.deb"))
    }

    @Test fun editReplacesHistoryFromThatMessage() {
        val seen = CopyOnWriteArrayList<List<String>>()
        val app = instance(seen)
        app.ask("eins"); app.ask("zwei"); app.ask("drei")
        val second = app.prompts()[1]
        assertEquals("zwei", app.beginEdit(second.seq))
        assertEquals(second.seq, app.editingSeq.value)
        app.ask("zwei korrigiert")
        assertEquals(listOf("eins", "zwei korrigiert"), app.prompts().map { it.text })
        val shown = app.history.events.value.map { it.text }
        assertFalse(shown.any { it.contains("drei") })
        assertFalse(shown.any { it == "zwei" || it == "Antwort auf zwei" })
        assertNull(app.editingSeq.value)
        // Das Modell sah beim Neustart weder die alte zweite noch die dritte Runde
        assertEquals(listOf("eins", "Antwort auf eins", "zwei korrigiert"), seen.last())
        assertEquals(4, app.activeTab.value.agent.conversation.size)
    }

    @Test fun editingTheFirstMessageResetsEverythingAndTheTitle() {
        val seen = CopyOnWriteArrayList<List<String>>()
        val app = instance(seen)
        app.ask("alt"); app.ask("weiter")
        assertEquals("alt", app.activeTab.value.title.value)
        app.beginEdit(app.prompts().first().seq)
        app.ask("neu")
        assertEquals(listOf("neu"), seen.last())
        assertEquals(listOf("neu"), app.prompts().map { it.text })
        assertEquals("neu", app.activeTab.value.title.value)
    }

    @Test fun cliContextHasNoOldBallastAfterEdit() {
        val app = instance()
        app.ask("Frage A"); app.ask("falsche Annahme")
        app.beginEdit(app.prompts()[1].seq)
        app.ask("richtige Annahme")
        // Das CLI ist zustandslos: sein Prompt entsteht aus dem Gespräch – darin darf nichts Altes mehr stehen
        val cliPrompt = CliBackends.prompt(app.activeTab.value.agent.conversation.toList())
        assertTrue(cliPrompt.contains("Frage A"))
        assertTrue(cliPrompt.contains("richtige Annahme"))
        assertFalse(cliPrompt.contains("falsche Annahme"))
    }

    @Test fun cancelKeepsTheHistory() {
        val app = instance()
        app.ask("eins"); app.ask("zwei")
        val before = app.history.events.value
        val convBefore = app.activeTab.value.agent.conversation.size
        assertNotNull(app.beginEdit(app.prompts()[0].seq))
        app.cancelEdit()
        assertNull(app.editingSeq.value)
        assertEquals(before, app.history.events.value)
        assertEquals(convBefore, app.activeTab.value.agent.conversation.size)
        // danach normal weiter: es wird angehängt, nichts entfernt
        app.ask("drei")
        assertEquals(listOf("eins", "zwei", "drei"), app.prompts().map { it.text })
    }

    @Test fun onlyOwnMessagesAreEditable() {
        val app = instance()
        app.ask("eins")
        val answer = app.history.events.value.first { it.kind == HistoryEvent.Kind.ANSWER }
        assertNull(app.beginEdit(answer.seq))
        assertNull(app.beginEdit(9999))
        assertNull(app.editingSeq.value)
    }

    @Test fun truncateIsCountedFromTheEndSoNewChatDoesNotBreakTheMapping() {
        val app = instance()
        app.ask("alt1"); app.ask("alt2")
        app.newChat()
        app.ask("neu1"); app.ask("neu2")
        app.beginEdit(app.prompts().first { it.text == "neu1" }.seq)
        app.ask("neu1 geändert")
        assertEquals(2, app.activeTab.value.agent.conversation.size)
        assertEquals("neu1 geändert", app.activeTab.value.agent.conversation.first().optString("content"))
        assertTrue(app.prompts().any { it.text == "alt1" })
    }

    @Test fun historyTruncateReturnsRemovedPrompts() {
        val h = app.claudia.agent.History()
        h.add(HistoryEvent.Kind.PROMPT, "a"); val b = h.add(HistoryEvent.Kind.PROMPT, "b"); h.add(HistoryEvent.Kind.ANSWER, "x")
        assertEquals(1, h.truncateFrom(b.seq))
        assertEquals(listOf("a"), h.events.value.map { it.text })
        assertEquals(0, h.truncateFrom(999))
    }
}
