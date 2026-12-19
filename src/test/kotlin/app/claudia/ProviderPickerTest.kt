package app.claudia

import app.claudia.core.HttpResult
import app.claudia.llm.CatalogModel
import app.claudia.llm.CatalogProvider
import app.claudia.llm.ExcludedModels
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ProviderPicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Zweistufige LLM-Auswahl (Anbieter → Modell) und der verbesserte Modell-Parser (Gemini, Fehlergründe, Cache). */
class ProviderPickerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val groq = Provider("groq", "Groq", "https://api.groq.com/openai/v1")
    private val ovh = Provider("ovhcloud", "OVHcloud", "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1")
    private fun m(p: Provider, id: String, anonymous: Boolean = false) = LlmModel(p, id, anonymous = anonymous, tools = true)

    private val all = listOf(
        m(Provider.OLLAMA, "qwen2.5-coder:7b").copy(free = true),
        m(groq, "llama-3.3-70b"), m(groq, "qwen3-32b"), m(groq, "gpt-oss-20b"), m(groq, "kimi-k2"),
        m(ovh, "mistral-7b", anonymous = true), m(ovh, "llama-3.1-8b", anonymous = true))

    // ---------------------------------------------------------------- Anbieter-Dropdown

    @Test fun providerListHasOneEntryPerProviderWithCounts() {
        val e = ProviderPicker.providers(all)
        assertEquals(listOf("OLLAMA", "groq", "ovhcloud"), e.map { it.name })
        assertEquals(listOf(1, 4, 2), e.map { it.count })
        assertTrue(e.first { it.name == "OLLAMA" }.local)
        assertTrue(e.first { it.name == "ovhcloud" }.anonymous)
        assertTrue(e.all { it.ready == ProviderPicker.Ready.READY })
    }

    @Test fun excludedModelsAreNotCountedAndEmptyProvidersDisappear() {
        val e = ProviderPicker.providers(all, excluded = setOf("groq:kimi-k2", "ovhcloud:mistral-7b", "ovhcloud:llama-3.1-8b"))
        assertEquals(listOf("OLLAMA", "groq"), e.map { it.name })
        assertEquals(3, e.first { it.name == "groq" }.count)
    }

    @Test fun statusDotShowsDownAndError() {
        val down = all.filter { it.provider.name == "ovhcloud" }.map { it.key }.toSet()
        val e = ProviderPicker.providers(all, down = down, errors = mapOf("groq" to "Key fehlt oder falsch (HTTP 401)"))
        assertEquals(ProviderPicker.Ready.DOWN, e.first { it.name == "ovhcloud" }.ready)
        assertEquals(ProviderPicker.Ready.ERROR, e.first { it.name == "groq" }.ready)
        assertEquals("Key fehlt oder falsch (HTTP 401)", e.first { it.name == "groq" }.error)
    }

    @Test fun providerWithFailedFetchAndNoModelsStaysVisibleWithReason() {
        val e = ProviderPicker.providers(all.filter { it.provider.name != "groq" }, errors = mapOf("groq" to "Zeitüberschreitung"), errorLabels = mapOf("groq" to "Groq"))
        val g = e.last()
        assertEquals("groq", g.name); assertEquals("Groq", g.label); assertEquals(0, g.count)
        assertEquals(ProviderPicker.Ready.ERROR, g.ready); assertEquals("Zeitüberschreitung", g.error)
    }

    // ---------------------------------------------------------------- Modell-Dropdown

    @Test fun modelListShowsOnlyTheChosenProvider() {
        val ids = ProviderPicker.modelsFor(all, "groq").map { it.key }
        assertEquals(4, ids.size)
        assertTrue(ids.all { it.startsWith("groq:") })
    }

    @Test fun pinnedAndFavoritesComeFirstThenTheRest() {
        val l = ProviderPicker.modelsFor(all, "groq", pinned = listOf("kimi-k2"), favorites = setOf("groq:qwen3-32b", "ovhcloud:mistral-7b")).map { it.id }
        assertEquals(listOf("kimi-k2", "qwen3-32b"), l.take(2))
        assertEquals(setOf("llama-3.3-70b", "gpt-oss-20b"), l.drop(2).toSet())
        assertEquals(4, l.size)                      // nichts doppelt, nichts von OVHcloud
    }

    @Test fun excludedModelsFromExcludedFileAreHidden() {
        val f = tmp.newFile("excluded_models.txt")
        f.writeText("groq:kimi-k2\nre:^groq:gpt-oss\n")
        val ex = ExcludedModels(f).effective(all)
        val l = ProviderPicker.modelsFor(all, "groq", excluded = ex, pinned = listOf("kimi-k2")).map { it.id }
        assertEquals(setOf("llama-3.3-70b", "qwen3-32b"), l.toSet())
        assertFalse("kimi-k2" in l)                  // angepinnt, aber ausgeschlossen → bleibt draußen
    }

    @Test fun switchingProviderPicksLastUsedThenPinnedThenFirst() {
        assertEquals("groq:qwen3-32b", ProviderPicker.modelAfterSwitch(all, "groq", lastKey = "groq:qwen3-32b")?.key)
        assertEquals("groq:kimi-k2", ProviderPicker.modelAfterSwitch(all, "groq", lastKey = "ovhcloud:mistral-7b", pinned = listOf("kimi-k2"))?.key)
        assertEquals("groq:gpt-oss-20b", ProviderPicker.modelAfterSwitch(all, "groq", favorites = setOf("groq:gpt-oss-20b"))?.key)
        // letztes Modell ausgeschlossen bzw. nicht erreichbar → nicht gewählt
        assertNotNull(ProviderPicker.modelAfterSwitch(all, "groq", lastKey = "groq:kimi-k2", excluded = setOf("groq:kimi-k2")))
        assertNotEquals("groq:kimi-k2", ProviderPicker.modelAfterSwitch(all, "groq", lastKey = "groq:kimi-k2", down = setOf("groq:kimi-k2"))?.key)
        assertNull(ProviderPicker.modelAfterSwitch(all, "gibt-es-nicht"))
    }

    private fun assertNotEquals(a: Any?, b: Any?) = assertFalse("$a == $b", a == b)

    // ---------------------------------------------------------------- Parser (Gemini nativ + OpenAI-kompatibel)

    private val gemini = Provider("google-gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai")

    private val nativeBody = """{"models":[
        {"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash","inputTokenLimit":1048576,"thinking":true,
         "supportedGenerationMethods":["generateContent","countTokens"]},
        {"name":"models/gemini-2.0-flash","inputTokenLimit":1048576,"supportedGenerationMethods":["generateContent","streamGenerateContent"]},
        {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
        {"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent","countTextTokens"]},
        {"name":"models/imagen-4.0-generate-001","supportedGenerationMethods":["predict"]},
        {"name":"models/veo-3.0-generate-001","supportedGenerationMethods":["predictLongRunning"]},
        {"name":"models/aqa","supportedGenerationMethods":["generateAnswer"]},
        {"name":"models/gemini-2.0-flash-live-001","supportedGenerationMethods":["bidiGenerateContent"]},
        {"name":"models/gemini-2.5-flash-image","supportedGenerationMethods":["generateContent"]}
    ]}"""

    @Test fun geminiNativeListStripsPrefixAndDropsNonChatModels() {
        val l = LlmDiscovery.parseModelList(nativeBody, gemini, emptyList(), anonymous = false)
        assertEquals(listOf("gemini-2.5-flash", "gemini-2.0-flash"), l.map { it.id })
        assertTrue(l.none { it.id.startsWith("models/") })
        assertEquals(1_048_576, l.first().contextLength)
        assertTrue(l.first().reasoning)
    }

    @Test fun geminiOpenAiCompatibleListIsCleanedToo() {
        val body = """{"object":"list","data":[{"id":"models/gemini-2.5-pro"},{"id":"models/text-embedding-004"},{"id":"models/imagen-3.0-generate-002"},
            {"id":"models/veo-2.0-generate-001"},{"id":"models/aqa"},{"id":"models/gemini-2.5-flash"}]}"""
        assertEquals(listOf("gemini-2.5-pro", "gemini-2.5-flash"), LlmDiscovery.parseModelList(body, gemini, emptyList(), anonymous = false).map { it.id })
    }

    @Test fun parserKeepsMoreThan25ModelsOfOneProvider() {
        val body = """{"data":[""" + (1..80).joinToString(",") { """{"id":"model-$it"}""" } + "]}"
        assertEquals(80, LlmDiscovery.parseModelList(body, groq, emptyList(), anonymous = false).size)
    }

    @Test fun geminiNativeUrlOnlyForGoogle() {
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000", LlmDiscovery.geminiNativeUrl(gemini.baseUrl))
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000", LlmDiscovery.geminiNativeUrl("https://generativelanguage.googleapis.com/v1beta"))
        assertNull(LlmDiscovery.geminiNativeUrl("https://api.groq.com/openai/v1"))
    }

    // ---------------------------------------------------------------- Live-Abruf: Fehlergründe, nativer Gemini-Weg, Cache

    private fun provider(url: String, slug: String = "demo", live: List<String> = emptyList()) =
        CatalogProvider(slug, slug, url, models = emptyList(), liveModels = live)

    @Test fun failureReasonIsReportedForUnauthorizedTimeoutAndServerError() {
        fun reason(res: HttpResult?): String? = LlmDiscovery(FakeHttp(res?.let { mapOf("https://x.example.org/v1/models" to it) } ?: emptyMap()), tmp.newFolder(), env = emptyMap())
            .fetchProvider(provider("https://x.example.org/v1"), "k").error
        assertTrue(reason(HttpResult(401, "{}"))!!.contains("401"))
        assertTrue(reason(HttpResult(429, "{}"))!!.contains("429"))
        assertTrue(reason(HttpResult(502, "{}"))!!.contains("502"))
        assertNotNull(reason(null))                                  // Timeout / keine Verbindung
        assertNull(LlmDiscovery(FakeHttp(mapOf("https://x.example.org/v1/models" to HttpResult(200, """{"data":[{"id":"a"}]}"""))), tmp.newFolder(), env = emptyMap())
            .fetchProvider(provider("https://x.example.org/v1"), "k").error)
    }

    @Test fun discoverResultCarriesErrorsPerProviderAndNote() {
        val p = provider("https://x.example.org/v1", "demo")
        val r = LlmDiscovery(FakeHttp(mapOf("https://x.example.org/v1/models" to HttpResult(401, "{}"))), tmp.newFolder(),
            env = mapOf("DEMO_API_KEY" to "k"), catalog = { listOf(p) }).discover()
        assertTrue(r.errors.getValue("demo").contains("401"))
        assertTrue(r.notes.any { it.contains("Demo") || it.contains("demo") && it.contains("401") })
    }

    @Test fun geminiFallsBackToNativeEndpointWithKeyHeader() {
        val http = FakeHttp(mapOf(
            "https://generativelanguage.googleapis.com/v1beta/openai/models" to HttpResult(404, "{}"),
            "https://generativelanguage.googleapis.com/v1beta/models" to HttpResult(200, nativeBody)))
        val live = mutableMapOf<String, List<String>>()
        val d = LlmDiscovery(http, tmp.newFolder(), env = emptyMap(), onLive = { s, ids -> live[s] = ids })
        val f = d.fetchProvider(provider(gemini.baseUrl, "google-gemini"), "AIza-test")
        assertEquals(listOf("gemini-2.5-flash", "gemini-2.0-flash"), f.models?.map { it.id })
        assertNull(f.error)
        assertEquals(listOf("gemini-2.5-flash", "gemini-2.0-flash"), live["google-gemini"])
        val nativeCall = http.requests.last { it.first.contains("/v1beta/models") }
        assertEquals("AIza-test", nativeCall.third["x-goog-api-key"])
    }

    @Test fun lastSavedListIsUsedWhenProviderIsUnreachable() {
        val d = LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap())
        val f = d.fetchProvider(provider("https://x.example.org/v1", live = listOf("kept-model")), "k")
        assertEquals(listOf("kept-model"), f.models?.map { it.id })
        assertNotNull(f.error)                                       // der Grund bleibt sichtbar
    }

    @Test fun liveListReplacesTheCachedOneInProvidersJson() {
        val file = tmp.newFolder().resolve("providers.json")
        val cat = FreeCatalog(file, FakeHttp(), updateUrl = { null })
        val slug = cat.list().first { it.usable }.slug
        cat.setLive(slug, listOf("old-a", "old-b"))
        assertEquals(listOf("old-a", "old-b"), FreeCatalog(file, FakeHttp(), updateUrl = { null }).list().first { it.slug == slug }.liveModels)
        cat.setLive(slug, listOf("new-a"))                           // abgeschaltete Modelle fallen weg
        val again = FreeCatalog(file, FakeHttp(), updateUrl = { null }).list().first { it.slug == slug }
        assertEquals(listOf("new-a"), again.liveModels)
        assertTrue(again.liveAt > 0)
        assertFalse(again.edited)
        assertTrue(CatalogModel("x").id == "x")
    }
}
