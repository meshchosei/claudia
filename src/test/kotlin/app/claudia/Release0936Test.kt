package app.claudia

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick

import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatClient
import app.claudia.llm.ChatReply
import app.claudia.llm.CliBackends
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.TokenCount
import app.claudia.llm.TokenCountingChat
import app.claudia.llm.TokenLevel
import app.claudia.llm.TokenTracker
import app.claudia.llm.TokenUsage
import app.claudia.llm.Tokens
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MODEL_FIELD
import app.claudia.ui.MODEL_TOKENS
import app.claudia.ui.MODEL_TOKEN_EDITOR
import app.claudia.ui.NAMED_TABS_BUTTON
import app.claudia.ui.NAMED_TAB_DELETE
import app.claudia.ui.NAMED_TAB_RESTORE
import app.claudia.ui.TAB_EDIT
import app.claudia.ui.TAB_NAME_ERROR
import app.claudia.ui.TAB_RENAME
import app.claudia.ui.TAB_POPOVER
import app.claudia.ui.TAB_PREFIX
import app.claudia.ui.TAB_TOKENS
import app.claudia.ui.TAB_TOKEN_HIDDEN
import app.claudia.ui.TOKEN_BANNER
import app.claudia.ui.TOKEN_LIMIT_APPLY
import app.claudia.ui.TOKEN_LIMIT_FIELD
import app.claudia.ui.TOKEN_OVER
import app.claudia.ui.TOKEN_RESET
import app.claudia.ui.TOKEN_STATS
import app.claudia.ui.tabTokenTip
import kotlinx.coroutines.runBlocking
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

/** v0.9.36: einheitliches Token-Tracking (je Modell und je Tab, Reset, Warnlimit) und benannte, wiederherstellbare Tabs. */
@OptIn(ExperimentalTestApi::class)
class Release0936Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    /** Backend, das [usage] meldet (null = keine Angabe → Schätzung). */
    private fun backend(usage: () -> TokenUsage?) = object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("antwort", emptyList(), usage = usage())
    }

    private fun claudia(config: Config = Config(tmp.newFolder()), usage: () -> TokenUsage? = { TokenUsage(1000, 200) }): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"},{"name":"qwen3"}]}""")))
        return Claudia(config, http, backend(usage), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }, autoFollowUp = false, gui = true)
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun sendAndWait(c: Claudia, s: ChatSession, prompt: String) {
        assertTrue(c.send(prompt, session = s))
        val t0 = System.currentTimeMillis()
        while (s.busy.value && System.currentTimeMillis() - t0 < 5000) Thread.sleep(10)
        assertFalse("läuft noch", s.busy.value)
    }

    @Test fun versionIs0936() {
        assertEquals("1.5.0", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"1.5.0\""))
        assertEquals("# CLAUDiA v1.5.0", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 1.5.0"))
        assertTrue(File("docs/index.html").readText().contains("claudia_1.5.0_amd64.deb"))
        assertTrue(File("src/main/kotlin/app/claudia/llm/TokenTracker.kt").isFile)
        assertTrue(File("src/main/kotlin/app/claudia/ui/TokenAndTabPanels.kt").isFile)
    }

    // ---------------------------------------------------------------- Erfassung über alle Backends

    @Test fun usageIsNormalizedAcrossBackends() {
        // OpenAI-kompatibel (OpenAI, OpenRouter, Ollama, Lemonade, FreeLLMAPI, Kilo …)
        assertEquals(TokenUsage(120, 30), Tokens.parse(JSONObject("""{"usage":{"prompt_tokens":120,"completion_tokens":30,"total_tokens":150}}""")))
        // Anthropic-Format: Cache-Tokens werden getrennt erfasst (v1.5.0)
        assertEquals(TokenUsage(10, 77, cacheRead = 2000, cacheWrite = 500), Tokens.parse(JSONObject(
            """{"usage":{"input_tokens":10,"cache_creation_input_tokens":500,"cache_read_input_tokens":2000,"output_tokens":77}}""")))
        // Gemini: usageMetadata inkl. Denk-Tokens
        assertEquals(TokenUsage(40, 25), Tokens.parse(JSONObject("""{"usageMetadata":{"promptTokenCount":40,"candidatesTokenCount":20,"thoughtsTokenCount":5}}""")))
        // nur Summe bekannt
        assertEquals(TokenUsage(99, 0), Tokens.parse(JSONObject("""{"usage":{"total_tokens":99}}""")))
        assertNull(Tokens.parse(JSONObject("""{"choices":[]}""")))
        // ChatClient übernimmt usage aus der Antwort
        val r = ChatClient.parseReply("""{"choices":[{"message":{"role":"assistant","content":"hi"}}],"usage":{"prompt_tokens":7,"completion_tokens":3}}""")
        assertEquals(TokenUsage(7, 3), r.usage)
        // Claude CLI stream-json: usage des result-Ereignisses
        val stream = listOf(
            """{"type":"system","subtype":"init","model":"sonnet"}""",
            """{"type":"assistant","message":{"content":[{"type":"text","text":"x"}],"usage":{"input_tokens":3,"output_tokens":4}}}""",
            """{"type":"result","result":"fertig","usage":{"input_tokens":5,"cache_read_input_tokens":100,"output_tokens":9}}""").joinToString("\n")
        assertEquals(TokenUsage(5, 9, cacheRead = 100), CliBackends.streamUsage(stream))
        // ohne result-usage: Summe der Assistenten-Nachrichten; reiner Text → null (Schätzung)
        assertEquals(TokenUsage(3, 4), CliBackends.streamUsage(stream.lines().take(2).joinToString("\n")))
        assertNull(CliBackends.streamUsage("nur text"))
    }

    @Test fun missingUsageIsEstimatedFromText() = runBlocking {
        val seen = mutableListOf<Pair<String, TokenUsage>>()
        val chat = TokenCountingChat(backend { null }) { m, u -> seen += m.key to u }
        val m = LlmModel(Provider.OLLAMA, "llama3")
        chat.complete(m, listOf(JSONObject().put("role", "user").put("content", "x".repeat(400))), JSONArray())
        assertEquals("OLLAMA:llama3", seen.single().first)
        assertEquals(TokenUsage(100, 2, estimated = true), seen.single().second)        // 400 Zeichen ≈ 100, „antwort“ ≈ 2
        // gemeldete usage hat Vorrang
        TokenCountingChat(backend { TokenUsage(5, 6) }) { _, u -> seen += "" to u }.ask(m, emptyList(), 1000)
        assertEquals(TokenUsage(5, 6), seen.last().second)
    }

    @Test fun formattingLimitsAndLevels() {
        assertEquals("950", Tokens.compact(950, english = false))
        assertEquals("12,4k", Tokens.compact(12_437, english = false))
        assertEquals("48,2k", Tokens.compact(48_234, english = false))
        assertEquals("48.2k", Tokens.compact(48_234, english = true))
        assertEquals("999k", Tokens.compact(999_999, english = false))
        assertEquals("1,3M", Tokens.compact(1_345_000, english = false))
        assertEquals("12.437", Tokens.exact(12_437, english = false))
        assertEquals(50_000L, Tokens.parseLimit("50k").getOrThrow())
        assertEquals(50_000L, Tokens.parseLimit("50 000").getOrThrow())
        assertEquals(12_000L, Tokens.parseLimit("12.000").getOrThrow())
        assertEquals(1_500_000L, Tokens.parseLimit("1,5M").getOrThrow())
        assertEquals(1_500_000L, Tokens.parseLimit("1.5m").getOrThrow())
        assertNull(Tokens.parseLimit("").getOrThrow())
        assertNull(Tokens.parseLimit("0").getOrThrow())
        assertTrue(Tokens.parseLimit("viel").isFailure)
        assertEquals(TokenLevel.NONE, Tokens.level(10, null))
        assertEquals(TokenLevel.OK, Tokens.level(10, 100))
        assertEquals(TokenLevel.NEAR, Tokens.level(80, 100))
        assertEquals(TokenLevel.OVER, Tokens.level(100, 100))
        assertTrue(Tokens.crossed(90, 110, 100)); assertFalse(Tokens.crossed(110, 130, 100)); assertFalse(Tokens.crossed(10, 20, null))
        val tip = tabTokenTip("meshchosei", TokenCount(10_000, 2_437, 3, 1), 50_000)
        assertTrue(tip, tip.startsWith("meshchosei\n"))
        assertTrue(tip, tip.contains("10.000 Neu-Input / 0 Cache-Read / 2.437 Output / 12.437 gesamt"))
        assertTrue(tip, tip.contains("Warnlimit: 50.000 Tokens"))
        assertTrue(tip, tip.contains("1 von 3 Antworten geschätzt"))
    }

    // ---------------------------------------------------------------- Zähler je Modell (token_stats.json)

    @Test fun trackerAccumulatesResetsAndPersists() {
        val f = File(tmp.newFolder(), TokenTracker.FILE)
        val t = TokenTracker(f)
        val a = LlmModel(Provider.OLLAMA, "llama3"); val b = LlmModel(Provider.OLLAMA, "qwen3")
        assertFalse(t.record(a, TokenUsage(100, 20)))
        t.record(a, TokenUsage(50, 10, estimated = true)); t.record(b, TokenUsage(7, 3))
        assertEquals(TokenCount(150, 30, 2, 1), t.of(a.key).count)
        assertEquals(190L, t.backendTotal("OLLAMA").total)
        // Warnlimit: genau die Antwort, die es erreicht, meldet true
        t.setLimit(a.key, 220)
        assertEquals(TokenLevel.NEAR, t.of(a.key).level)                                 // 180 von 220 ≥ 80 %
        assertTrue(t.record(a, TokenUsage(60, 20)))
        assertFalse(t.record(a, TokenUsage(1, 1)))
        assertEquals(TokenLevel.OVER, t.of(a.key).level)
        // dauerhaft (0600) und nach Neustart wieder da
        assertTrue(f.isFile)
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(f.toPath())))
        val again = TokenTracker(f)
        assertEquals(t.of(a.key), again.of(a.key)); assertEquals(220L, again.of(a.key).limit)
        assertEquals("Ollama (lokal)", again.of(a.key).backend)
        // Reset: Zähler 0, Limit bleibt
        again.reset(a.key)
        assertEquals(TokenCount.ZERO, again.of(a.key).count); assertEquals(220L, again.of(a.key).limit)
        assertEquals(TokenCount.ZERO, TokenTracker(f).of(a.key).count)
        again.setLimit(a.key, null); assertNull(TokenTracker(f).of(a.key).limit)
    }

    // ---------------------------------------------------------------- Zähler je Tab und Modell im laufenden Betrieb

    @Test fun answersCountPerModelAndPerTab() {
        val cfg = Config(tmp.newFolder())
        val c = claudia(cfg)
        val t1 = c.activeTab.value
        val llama = c.models.value.first { it.id == "llama3" }
        val qwen = c.models.value.first { it.id == "qwen3" }
        c.selectModel(llama)
        val t2 = c.newTab()
        c.selectModel(qwen)                                                               // Tab 2 nutzt qwen3, Tab 1 llama3
        assertEquals(llama, t1.model.value)
        sendAndWait(c, t1, "eins"); sendAndWait(c, t1, "zwei"); sendAndWait(c, t2, "drei")
        assertEquals(TokenCount(2000, 400, 2, 0), t1.tokens.value)
        assertEquals(TokenCount(1000, 200, 1, 0), t2.tokens.value)
        assertEquals(2400L, c.tokenTracker.of(llama.key).count.total)
        assertEquals(1200L, c.tokenTracker.of(qwen.key).count.total)
        assertTrue(File(cfg.dir, TokenTracker.FILE).isFile)
        // Tab-Stand überlebt einen Neustart (tabs.json)
        c.saveTabs()
        val tabs = JSONObject(File(cfg.dir, TABS_FILE).readText()).getJSONArray("tabs")
        assertEquals(2400L, TokenCount.fromJson(tabs.getJSONObject(0).getJSONObject("tokens")).total)
        // Reset nur dieses Tabs
        c.resetTabTokens(t1.id)
        assertEquals(TokenCount.ZERO, t1.tokens.value); assertEquals(1200L, t2.tokens.value.total)
        assertEquals(2400L, c.tokenTracker.of(llama.key).count.total)                      // Modell-Zähler unabhängig
        c.resetModelTokens(llama.key)
        assertEquals(0L, c.tokenTracker.of(llama.key).count.total)
    }

    @Test fun warnLimitWarnsOnceForTabAndModel() {
        val c = claudia()
        val s = c.activeTab.value
        val m = s.model.value!!
        c.setTabTokenLimit(s.id, 2000)
        c.setModelTokenLimit(m.key, 3000)
        sendAndWait(c, s, "eins")                                                         // 1.200 – darunter
        fun warnings(what: String) = s.history.events.value.count { it.kind == HistoryEvent.Kind.ERROR && what in it.text }
        assertEquals(0, warnings("Token-Warnlimit"))
        sendAndWait(c, s, "zwei")                                                         // 2.400 ≥ 2.000 → Tab-Warnung
        assertEquals(1, warnings("Token-Warnlimit dieses Tabs erreicht: 2,4k von 2,0k"))
        assertEquals(0, warnings("Token-Warnlimit für"))
        sendAndWait(c, s, "drei")                                                         // 3.600 ≥ 3.000 → Modell-Warnung, Tab nicht erneut
        assertEquals(1, warnings("Token-Warnlimit dieses Tabs"))
        assertEquals(1, warnings("Token-Warnlimit für ${m.id} erreicht"))
        assertEquals(TokenLevel.OVER, Tokens.level(s.tokens.value.total, s.tokenLimit.value))
        // nach Reset warnt es beim nächsten Erreichen wieder
        c.resetTabTokens(s.id); sendAndWait(c, s, "vier"); sendAndWait(c, s, "fünf")
        assertEquals(2, warnings("Token-Warnlimit dieses Tabs"))
        c.setTabTokenLimit(s.id, null); assertNull(s.tokenLimit.value)
    }

    // ---------------------------------------------------------------- Benannte Tabs

    @Test fun namedTabSurvivesCloseAndRestartAndCanBeRestored() {
        val cfg = Config(tmp.newFolder())
        val c = claudia(cfg)
        val keep = c.activeTab.value
        val s = c.newTab()
        assertFalse(s.named.value)
        assertNull(c.renameTab(s.id, "  ROADKILL "))
        assertTrue(s.named.value); assertEquals("ROADKILL", s.title.value)
        sendAndWait(c, s, "frage an roadkill")
        c.setTabTokenLimit(s.id, 50_000)
        c.setAgentRole(AgentRole.RESEARCH_NEWS)
        val ws = s.workspace.value
        // automatisch betitelte Tabs sind nicht „benannt“ und verschwinden beim Schließen
        sendAndWait(c, keep, "auto titel")
        assertFalse(keep.named.value)
        assertTrue(c.closeTab(s.id))
        assertEquals(1, c.sessions.value.size)
        val e = c.namedTabs.find("roadkill")
        assertNotNull(e); assertEquals(1200L, e!!.totalTokens)
        assertTrue(File(cfg.dir, NamedTabStore.FILE).isFile)
        c.setAgentRole(AgentRole.CODE_WORKSHOP)
        // nach einem Neustart weiterhin in der Liste
        c.shutdown(); apps.remove(c)
        val c2 = claudia(cfg)
        assertEquals(listOf("ROADKILL"), c2.namedTabs.closed.value.map { it.name })
        val r = c2.restoreNamedTab("roadkill")
        assertNotNull(r)
        assertEquals(r, c2.activeTab.value)
        assertEquals("ROADKILL", r!!.title.value); assertTrue(r.named.value)
        assertEquals(TokenCount(1000, 200, 1, 0), r.tokens.value)
        assertEquals(50_000L, r.tokenLimit.value)
        assertEquals(ws, r.workspace.value)
        assertEquals(AgentRole.RESEARCH_NEWS, c2.agentRole.value)                        // zugewiesenes Arbeitsprofil wieder aktiv
        assertTrue(r.history.events.value.any { it.kind == HistoryEvent.Kind.PROMPT && it.text == "frage an roadkill" })
        assertTrue(r.agent.conversation.any { it.optString("content") == "frage an roadkill" })   // Gesprächskontext fürs Modell
        assertTrue(c2.namedTabs.closed.value.isEmpty())
        assertTrue(r.id != c2.sessions.value.first().id)
        // erneut schließen und endgültig löschen
        assertTrue(c2.closeTab(r.id))
        assertTrue(c2.deleteNamedTab("ROADKILL")); assertFalse(c2.deleteNamedTab("ROADKILL"))
        assertTrue(NamedTabStore(File(cfg.dir, NamedTabStore.FILE)).closed.value.isEmpty())
    }

    @Test fun tabNamesAreUnique() {
        val c = claudia()
        val a = c.activeTab.value; val b = c.newTab(); val d = c.newTab()
        assertNull(c.renameTab(a.id, "meshchosei"))
        assertEquals("Name „MeshChosei“ ist schon an einen offenen Tab vergeben.", c.renameTab(b.id, "MeshChosei"))
        assertFalse(b.named.value)
        assertNull(c.renameTab(a.id, "meshchosei"))                                       // eigener Name bleibt erlaubt
        assertNull(c.renameTab(b.id, "ZephCore"))
        assertTrue(c.closeTab(b.id))
        val err = c.renameTab(d.id, "zephcore")
        assertTrue(err!!, err.contains("geschlossener benannter Tab"))
        // leerer Name: wieder automatisch, nicht mehr benannt
        assertNull(c.renameTab(a.id, "")); assertFalse(a.named.value)
        // endgültig gelöscht → Name wieder frei, nicht mehr wiederherstellbar
        assertTrue(c.deleteNamedTab("ZephCore"))
        assertNull(c.restoreNamedTab("ZephCore"))
        assertNull(c.renameTab(d.id, "zephcore")); assertTrue(d.named.value)
    }

    // ---------------------------------------------------------------- Oberfläche

    @Test fun tabShowsTokensRenamesInlineAndPopoverSetsLimitAndReset() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val s = c.activeTab.value
        s.tokens.value = TokenCount(10_000, 2_437, 2, 0)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_TOKENS + "Chat").assertTextContains("12,4k", substring = true)
        // Stift im Tab: Name direkt in der Leiste
        onNodeWithContentDescription(TAB_EDIT + "Chat").performClick(); waitForIdle()
        onNodeWithContentDescription(TAB_RENAME).performTextReplacement("meshchosei")
        onNodeWithContentDescription(TAB_RENAME).performKeyInput { pressKey(Key.Enter) }; waitForIdle()
        assertEquals("meshchosei", s.title.value); assertTrue(s.named.value)
        onNodeWithContentDescription(TAB_TOKENS + "meshchosei").assertTextContains("12,4k", substring = true)
        // Warnlimit für den Tab: unter dem Stand → rot und Warnbalken über der Eingabe
        onNodeWithContentDescription(TAB_TOKENS + "meshchosei").performClick(); waitForIdle()
        onNodeWithContentDescription(TOKEN_LIMIT_FIELD + "meshchosei").performTextReplacement("10k")
        onNodeWithContentDescription(TOKEN_LIMIT_APPLY + "meshchosei").performClick(); waitForIdle()
        assertEquals(10_000L, s.tokenLimit.value)
        onNodeWithContentDescription(TOKEN_OVER + "meshchosei").assertExists()
        onNodeWithContentDescription(TOKEN_BANNER).assertExists()
        // im Popover steht keine Token-Aufschlüsselung mehr
        onNodeWithContentDescription(TOKEN_STATS + "meshchosei").assert(!hasAnyDescendant(hasText("Eingabe")))
        // Reset im Popover
        onNodeWithContentDescription(TOKEN_RESET + "meshchosei").performClick(); waitForIdle()
        assertEquals(TokenCount.ZERO, s.tokens.value)
        onNodeWithContentDescription(TOKEN_BANNER).assertDoesNotExist()
        // derselbe Name für einen anderen Tab wird abgelehnt (Hinweis unter dem Feld)
        val other = c.newTab(); waitForIdle()
        onNodeWithContentDescription(TAB_EDIT + "Chat").performClick(); waitForIdle()
        onNodeWithContentDescription(TAB_RENAME).performTextReplacement("MESHCHOSEI")
        onNodeWithContentDescription(TAB_RENAME).performKeyInput { pressKey(Key.Enter) }; waitForIdle()
        onNodeWithContentDescription(TAB_NAME_ERROR).assertExists()
        assertFalse(other.named.value)
    }

    @Test fun longNameHidesTokenBadgeButKeepsTooltipInfo() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val s = c.activeTab.value; c.newTab(); c.selectTab(s.id)
        val long = "ein sehr langer Tab-Name für wenig Platz"
        assertNull(c.renameTab(s.id, long))
        s.tokens.value = TokenCount(40_000, 8_234, 4, 0)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(TAB_TOKEN_HIDDEN + long).assertExists()               // passt nicht → ausgeblendet
        // kurzer Name: Zähler sichtbar
        c.renameTab(s.id, "Zeph"); waitForIdle()
        onNodeWithContentDescription(TAB_TOKEN_HIDDEN + "Zeph").assertDoesNotExist()
        onNodeWithContentDescription(TAB_TOKENS + "Zeph").assertTextContains("48,2k", substring = true)
    }

    @Test fun modelMenuShowsTokensWithResetAndLimit() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val m = c.activeTab.value.model.value!!
        c.tokenTracker.record(m, TokenUsage(40_000, 8_234))
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(MODEL_FIELD).performClick(); waitForIdle()
        onNodeWithContentDescription(MODEL_TOKENS + m.key).assertTextContains("48,2k Tok")
        onNodeWithContentDescription(MODEL_TOKENS + m.key).performClick(); waitForIdle()
        onNodeWithContentDescription(MODEL_TOKEN_EDITOR + m.key).assertExists()
        assertEquals(m, c.activeTab.value.model.value)                                    // Klick auf den Zähler wählt kein Modell
        onNodeWithContentDescription(TOKEN_LIMIT_FIELD + m.key).performTextReplacement("40k")
        onNodeWithContentDescription(TOKEN_LIMIT_APPLY + m.key).performClick(); waitForIdle()
        assertEquals(40_000L, c.tokenTracker.of(m.key).limit)
        onNodeWithContentDescription(TOKEN_OVER + m.key).assertExists()
        onNodeWithContentDescription(TOKEN_RESET + m.key).performClick(); waitForIdle()
        assertEquals(0L, c.tokenTracker.of(m.key).count.total)
        onNodeWithContentDescription(MODEL_TOKENS + m.key).assertTextContains("0 Tok")
    }

    @Test fun closedNamedTabsCanBeRestoredAndDeletedFromTabBar() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val c = claudia()
        val a = c.newTab(); c.renameTab(a.id, "meshchosei")
        val b = c.newTab(); c.renameTab(b.id, "ZephCore")
        c.closeTab(a.id); c.closeTab(b.id)
        assertEquals(1, c.sessions.value.size)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(NAMED_TABS_BUTTON).performClick(); waitForIdle()
        onNodeWithContentDescription(NAMED_TAB_RESTORE + "meshchosei").assertExists()
        // löschen braucht einen zweiten Klick innerhalb von 3 s (Testuhr anhalten, sonst verfällt die Bestätigung beim Warten)
        mainClock.autoAdvance = false
        onNodeWithContentDescription(NAMED_TAB_DELETE + "ZephCore").performClick(); mainClock.advanceTimeBy(200)
        assertNotNull(c.namedTabs.find("ZephCore"))
        onNodeWithContentDescription(NAMED_TAB_DELETE + "ZephCore").performClick(); mainClock.advanceTimeBy(200)
        assertNull(c.namedTabs.find("ZephCore"))
        mainClock.autoAdvance = true; waitForIdle()
        onNodeWithContentDescription(NAMED_TAB_RESTORE + "meshchosei").performClick(); waitForIdle()
        assertEquals(2, c.sessions.value.size)
        assertEquals("meshchosei", c.activeTab.value.title.value)
        onNodeWithContentDescription(TAB_PREFIX + "meshchosei").assertExists()
        assertTrue(c.namedTabs.closed.value.isEmpty())
    }
}
