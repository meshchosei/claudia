package app.claudia

import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.Tier
import app.claudia.ui.filterModels
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** OpenRouter mit Key: voller Chat-Katalog (nicht nur :free), Filter für Bild/Audio/Embedding, angepinnte Modell-IDs. */
class OpenRouterCatalogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val key = "sk-or-v1-" + "0f".repeat(32)
    private val body = """{"data":[
        {"id":"qwen/qwen3-coder:free","pricing":{"prompt":"0","completion":"0"},"supported_parameters":["tools"],
         "architecture":{"input_modalities":["text"],"output_modalities":["text"]}},
        {"id":"openai/gpt-4.1-mini","pricing":{"prompt":"0.0000004","completion":"0.0000016"},"supported_parameters":["tools"]},
        {"id":"anthropic/claude-opus-4.5","pricing":{"prompt":"0.000005","completion":"0.000025"},"supported_parameters":["tools","reasoning"],
         "architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},"context_length":200000},
        {"id":"x-ai/grok-4","pricing":{"prompt":"0.000003","completion":"0.000015"},"supported_parameters":["tools"]},
        {"id":"some/old-chat","pricing":{"prompt":"0.000001","completion":"0.000001"}},
        {"id":"google/gemini-2.5-flash-image","pricing":{"prompt":"0.0000003","completion":"0.0000025"},
         "architecture":{"input_modalities":["text","image"],"output_modalities":["image","text"]}},
        {"id":"black-forest/painter","pricing":{"prompt":"0.00001","completion":"0"},"architecture":{"input_modalities":["text"],"output_modalities":["image"]}},
        {"id":"openai/text-embedding-3-small","pricing":{"prompt":"0.00000002","completion":"0"}},
        {"id":"openai/gpt-4o-audio-preview","pricing":{"prompt":"0.0000025","completion":"0.00001"},"supported_parameters":["tools"]}
    ]}"""

    @Test fun fullCatalogWithKeyContainsAllChatModelsButNoImageAudioOrEmbeddings() {
        val http = FakeHttp(mapOf("https://openrouter.ai/api/v1/models" to HttpResult(200, body)))
        val r = LlmDiscovery(http, tmp.newFolder(), env = mapOf("OPENROUTER_API_KEY" to key), onlineFree = { true }, catalog = { app.claudia.llm.FreeCatalog.DEFAULTS }).discover()
        val or = r.models.filter { it.provider.name == "OPENROUTER" }.map { it.id }
        // alle großen Chat-Modelle – nicht nur :free und die kleine Standard-Auswahl
        listOf("qwen/qwen3-coder:free", "openai/gpt-4.1-mini", "anthropic/claude-opus-4.5", "x-ai/grok-4", "some/old-chat").forEach { assertTrue("$it in $or", it in or) }
        // reine Bild-/Audio-/Embedding-Endpunkte fallen weg
        listOf("black-forest/painter", "openai/text-embedding-3-small", "openai/gpt-4o-audio-preview", "google/gemini-2.5-flash-image").forEach { assertFalse("$it in $or", it in or) }
        // kostenlose zuerst, Standard-Modell hervorgehoben, Fähigkeiten aus der API
        assertEquals("qwen/qwen3-coder:free", or.first())
        val all = r.models.associateBy { it.id }
        assertTrue(all.getValue("openai/gpt-4.1-mini").preferred)
        assertFalse(all.getValue("x-ai/grok-4").preferred)
        assertTrue(all.getValue("anthropic/claude-opus-4.5").vision && all.getValue("anthropic/claude-opus-4.5").reasoning)
        assertFalse(all.getValue("some/old-chat").tools)
        assertEquals(Tier.PAID, all.getValue("x-ai/grok-4").tier)
        assertTrue(r.notes.any { it.contains("1 kostenlose + 4 kostenpflichtige") })
        // Key geht nur an OpenRouter
        assertTrue(http.requests.filter { it.third["Authorization"] == "Bearer $key" }.all { it.first.startsWith("https://openrouter.ai/") })
    }

    @Test fun withoutKeyOpenRouterIsNotQueried() {
        val http = FakeHttp(mapOf("https://openrouter.ai/api/v1/models" to HttpResult(200, body)))
        val r = LlmDiscovery(http, tmp.newFolder(), env = emptyMap(), catalog = { app.claudia.llm.FreeCatalog.DEFAULTS }).discover()
        assertTrue(r.models.none { it.provider.name == "OPENROUTER" })
        assertTrue(http.requests.none { it.first.startsWith("https://openrouter.ai/") })
    }

    @Test fun pinnedIdsAreAlwaysOfferedEvenIfUnknownToTheCatalog() {
        val ms = LlmDiscovery.parseOpenRouter(body, listOf("x-ai/grok-4", "OPENROUTER:mistralai/brand-new-model", "kein gültiger name"))
        assertTrue(ms.single { it.id == "x-ai/grok-4" }.preferred)
        val fresh = ms.single { it.id == "mistralai/brand-new-model" }
        assertTrue(fresh.preferred && fresh.tools && !fresh.free)
        assertTrue(ms.none { it.id.contains(" ") })
        assertNull(LlmDiscovery.normalizeOpenRouterId("nur-ein-name"))
        assertEquals("openrouter/auto", LlmDiscovery.normalizeOpenRouterId("  openrouter/auto "))
    }

    @Test fun mainModelMenuShowsAllPaidOpenRouterModelsWithPinnedAndTopFirstThenAz() {
        val pinned = LlmDiscovery.parseOpenRouter(body, listOf("x-ai/grok-4")) + LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")
        // ohne Suche: alle – auch bezahlte ohne :free
        val plain = filterModels(pinned, "").map { it.id }
        listOf("openai/gpt-4.1-mini", "anthropic/claude-opus-4.5", "x-ai/grok-4", "some/old-chat", "qwen/qwen3-coder:free", "qwen2.5-coder:7b").forEach { assertTrue("$it in $plain", it in plain) }
        assertEquals(listOf("x-ai/grok-4"), filterModels(pinned, "grok").map { it.id })
        // Gruppe KOSTENPFLICHTIG: aktives Modell, dann angepinnte/Top-Modelle, dann A–Z
        val groups = app.claudia.ui.ModelGroups(filterModels(pinned, ""), first = "OPENROUTER:some/old-chat")
        val paid = groups.single { it.first == Tier.PAID.title }.second.map { it.id }
        assertEquals(listOf("some/old-chat", "openai/gpt-4.1-mini", "x-ai/grok-4", "anthropic/claude-opus-4.5"), paid)
    }

    @Test fun pinningAnyIdPersistsInTheCatalogAndAppearsImmediately() {
        val cfg = Config(tmp.newFolder()); val home = tmp.newFolder()
        val app = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) })
        apps += app
        assertNotNull(app.pinModels("openrouter", "kaputt mit leerzeichen"))
        assertTrue(app.catalog.list().single { it.slug == "openrouter" }.pinned.isEmpty())
        app.pinModels("openrouter", "openai/gpt-5")          // ohne Key: hinzugefügt mit Hinweis
        assertEquals(listOf("openai/gpt-5"), app.catalog.list().single { it.slug == "openrouter" }.pinned)
        assertEquals(listOf("openai/gpt-5"), FreeCatalog(app.catalog.file, FakeHttp()).list().single { it.slug == "openrouter" }.pinned)
        val m = app.models.value.single { it.key == "OPENROUTER:openai/gpt-5" }
        assertTrue(m.preferred && !m.free && m in filterModels(app.models.value, ""))
        app.unpinModel("openrouter", "openai/gpt-5")
        assertTrue(app.catalog.list().single { it.slug == "openrouter" }.pinned.isEmpty())
    }

    @Test fun oldOpenRouterPinsFromConfigMoveIntoTheCatalog() {
        val cfg = Config(tmp.newFolder()); cfg.openRouterPinned = listOf("openai/gpt-4.1", "x-ai/grok-4")
        val app = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), discovery = { LlmDiscovery(FakeHttp(), tmp.root, env = emptyMap()) })
        apps += app
        assertEquals(listOf("openai/gpt-4.1", "x-ai/grok-4"), app.catalog.list().single { it.slug == "openrouter" }.pinned)
        assertTrue(cfg.openRouterPinned.isEmpty())
    }
}
