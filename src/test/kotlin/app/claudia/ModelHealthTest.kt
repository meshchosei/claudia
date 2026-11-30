package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.llm.CliSpec
import app.claudia.llm.HealthChecker
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.ModelHealth
import app.claudia.llm.ModelHealth.Outcome
import app.claudia.llm.Provider
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.HEALTH_CHECK_NOW
import app.claudia.ui.ModelGroups
import app.claudia.ui.UNREACHABLE_GROUP
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Erreichbarkeits-Check: 3 Strikes → ★ und Auslistung, 429 zählt nicht, Erfolg setzt zurück, dauerhaft gespeichert. */
class ModelHealthTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val groq = Provider("groq", "Groq", "https://api.groq.com/openai/v1")
    private val ovh = Provider("ovh", "OVH", "https://ovh.example/v1")
    private val a = LlmModel(groq, "llama-3.3-70b")
    private val b = LlmModel(groq, "alt-modell")
    private val anon = LlmModel(ovh, "Qwen3-32B", anonymous = true)

    @Test fun threeStrikesStarAndResetOnSuccess() {
        var t = 1000L
        val f = File(tmp.newFolder(), "model_health.json")
        val h = ModelHealth(f) { t }
        assertEquals(Outcome.NEUTRAL, ModelHealth.classify(429))                // Rate-Limit ist kein Ausfall
        assertEquals(Outcome.NEUTRAL, ModelHealth.classify(503)); assertEquals(Outcome.NEUTRAL, ModelHealth.classify(401))
        assertEquals(Outcome.DEAD, ModelHealth.classify(404)); assertEquals(Outcome.DEAD, ModelHealth.classify(410)); assertEquals(Outcome.DEAD, ModelHealth.classify(null))
        assertEquals(Outcome.OK, ModelHealth.classify(200))
        h.record(a.key, Outcome.DEAD); h.record(a.key, Outcome.DEAD)
        h.record(a.key, ModelHealth.classify(429))                              // 429 dazwischen: Zähler bleibt
        assertEquals(2, h.failures(a.key)); assertFalse(h.isDown(a.key))
        t = 5000; h.record(a.key, Outcome.DEAD)
        assertEquals(3, h.failures(a.key)); assertTrue(h.isDown(a.key)); assertEquals(5000, h.entry(a.key).lastChecked)
        h.finishRun()
        // dauerhaft gespeichert
        val again = ModelHealth(f) { t }
        assertTrue(again.isDown(a.key)); assertEquals(setOf(a.key), again.downKeys()); assertEquals(5000, again.lastRun)
        assertTrue(f.readText().contains("\"consecutiveFailures\": 3") && f.readText().contains("\"lastChecked\": 5000"))
        // Erfolg setzt zurück → reaktiviert
        again.record(a.key, Outcome.OK)
        assertEquals(0, again.failures(a.key)); assertFalse(again.isDown(a.key))
        // Intervall
        assertFalse(again.due(0))                                                // Aus
        t = 5000 + 29 * ModelHealth.DAY_MS; assertFalse(again.due(30)); assertTrue(again.due(7))
        assertTrue(ModelHealth(File(tmp.newFolder(), "x.json")) { 0 }.due(30))  // nie geprüft → fällig
    }

    @Test fun downModelsMoveToStarGroupAtTheBottom() {
        val local = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")
        val groups = ModelGroups(listOf(local, a, b, anon), down = setOf(b.key))
        assertEquals(UNREACHABLE_GROUP, groups.last().first)
        assertEquals(listOf(b), groups.last().second)
        assertTrue(groups.dropLast(1).none { g -> b in g.second })
        assertEquals(listOf("LOKAL", "KOSTENLOS MIT KEY · TOOLS & CODING", "ANONYM · OHNE ANMELDUNG"), groups.dropLast(1).map { it.first })
        assertTrue(ModelGroups(listOf(local, a)).none { it.first == UNREACHABLE_GROUP })
    }

    /** HTTP-Attrappe mit Zähler und wechselbaren Antworten. */
    private class Net(var routes: Map<String, HttpResult?>) : Http {
        val calls = mutableListOf<String>()
        override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? { calls += "GET $url"; return routes.entries.firstOrNull { url.startsWith(it.key) }?.value }
        override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? { calls += "POST $url $body"; return routes.entries.firstOrNull { url.startsWith(it.key) }?.value }
    }

    @Test fun checkerIsNetFriendlyAndClassifiesCorrectly() = runBlocking {
        val net = Net(mapOf("https://api.groq.com/openai/v1/models" to HttpResult(200, """{"data":[{"id":"llama-3.3-70b"}]}"""),
            "https://ovh.example/v1/models" to HttpResult(200, """{"data":[]}"""), "https://ovh.example/v1/chat/completions" to HttpResult(429, "slow down")))
        val bin = tmp.newFolder("bin")
        val cliOk = File(bin, "claude").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        val cli = LlmModel(Provider("CLAUDE_CLI", "Claude CLI", cliOk.path, cli = CliSpec(listOf(cliOk.path))), "claude-sonnet", free = false)
        val cliGone = LlmModel(Provider("X_CLI", "X", "${bin.path}/weg", cli = CliSpec(listOf("${bin.path}/weg"))), "x", free = false)
        val pauses = mutableListOf<Long>(); val progress = mutableListOf<Pair<Int, Int>>()
        val h = ModelHealth(File(tmp.newFolder(), "h.json"))
        HealthChecker(net, { null }, pauseMs = 300, sleep = { pauses += it }).run(listOf(a, b, anon, cli, cliGone), h) { d, t -> progress += d to t }
        // je Anbieter nur ein /models-Abruf; anonymes, nicht gelistetes Modell → Ping mit max_tokens 1
        assertEquals(1, net.calls.count { it == "GET https://api.groq.com/openai/v1/models" })
        assertTrue(net.calls.any { it.startsWith("POST https://ovh.example/v1/chat/completions") && it.contains("\"max_tokens\":1") })
        assertTrue("Pausen zwischen Anfragen", pauses.isNotEmpty() && pauses.all { it == 300L } && pauses.size == 2)
        assertEquals(5 to 5, progress.last())
        assertEquals(0, h.failures(a.key))                                      // gelistet
        assertEquals(1, h.failures(b.key)); assertEquals("nicht mehr gelistet", h.entry(b.key).lastStatus)
        assertEquals(0, h.failures(anon.key)); assertEquals("Ping HTTP 429", h.entry(anon.key).lastStatus)   // 429 zählt nicht
        assertEquals(0, h.failures(cli.key)); assertEquals(1, h.failures(cliGone.key))
        assertTrue(h.lastRun > 0)
        // ein Anbieter weg (Verbindungsfehler), andere antworten → zählt
        net.routes = mapOf("https://ovh.example/v1/models" to HttpResult(200, """{"data":[{"id":"Qwen3-32B"}]}"""))
        HealthChecker(net, { null }, sleep = {}).run(listOf(a, anon), h)
        assertEquals(1, h.failures(a.key))
        // ganz offline (kein Cloud-Anbieter antwortet) → zählt nicht
        net.routes = emptyMap()
        repeat(3) { HealthChecker(net, { null }, sleep = {}).run(listOf(a, anon), h) }
        assertEquals(1, h.failures(a.key)); assertEquals("offline – nicht gewertet", h.entry(a.key).lastStatus)
    }

    @Test fun claudiaDelistsAfterThreeStrikesAndReactivates() = runBlocking {
        val net = Net(mapOf("https://api.groq.com/openai/v1/models" to HttpResult(404, "")))
        val cfg = Config(tmp.newFolder("cfg")); val home = tmp.newFolder("home")
        val c = Claudia(cfg, net, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it }
        c.healthChecker = HealthChecker(net, { null }, sleep = {})
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(a)
        assertEquals(30, cfg.healthIntervalDays)                                // Standard
        repeat(2) { c.checkHealthNow() }
        assertTrue(c.down.value.isEmpty())
        assertEquals(setOf(a.key), c.checkHealthNow())                          // 3. Ausfall → ★
        assertTrue(c.history.events.value.any { it.text.startsWith("★ Nicht erreichbar") && it.text.contains("llama-3.3-70b") })
        assertTrue(File(cfg.dir, "model_health.json").isFile)
        // wieder da → automatisch reaktiviert
        net.routes = mapOf("https://api.groq.com/openai/v1/models" to HttpResult(200, """{"data":[{"id":"llama-3.3-70b"}]}"""))
        assertTrue(c.checkHealthNow().isEmpty())
        assertTrue(c.history.events.value.any { it.text.startsWith("Wieder erreichbar") })
        c.setHealthInterval(7); assertEquals(7, Config(cfg.dir).healthIntervalDays)
        c.setHealthInterval(0); assertEquals(0, Config(cfg.dir).healthIntervalDays)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun intervalChoiceAndCheckNowInCard() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val net = Net(mapOf("https://api.groq.com/openai/v1/models" to HttpResult(410, "")))
        val cfg = Config(tmp.newFolder("cfg")); val home = tmp.newFolder("home")
        val c = Claudia(cfg, net, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it }
        c.healthChecker = HealthChecker(net, { null }, sleep = {})
        runBlocking { c.discoverModels() }
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(a)
        c.selectModel(a)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_BUTTON).performClick(); waitForIdle()
        onNodeWithContentDescription(app.claudia.ui.SETTINGS_NAV_PREFIX + "Modelle & Katalog").performClick(); waitForIdle()
        onNodeWithContentDescription("Prüf-Intervall: 14 T").performScrollTo().performClick(); waitForIdle()
        assertEquals(14, cfg.healthIntervalDays)
        onNodeWithText("Noch nie geprüft", substring = true).assertExists()
        repeat(3) {
            onNodeWithContentDescription(HEALTH_CHECK_NOW).performScrollTo().performClick()
            waitUntil(5000) { runCatching { onNodeWithContentDescription(HEALTH_CHECK_NOW).assertExists() }.isSuccess && c.healthProgress.value == null }
        }
        waitUntil(5000) { c.down.value.isNotEmpty() }
        onNodeWithText("1 nicht erreichbar (★)", substring = true).assertExists()
        // Dropdown: ★ vor dem Namen in der Gruppe NICHT ERREICHBAR (★)
        onNodeWithText("llama-3.3-70b  ·", substring = true).performClick(); waitForIdle()
        onNodeWithText("★ llama-3.3-70b").assertExists()
        onNodeWithContentDescription("${app.claudia.ui.MODEL_GROUP_HEADER} $UNREACHABLE_GROUP").assertExists()
    }
}
