package app.claudia

import app.claudia.core.HttpResult
import app.claudia.llm.FreeCatalog
import app.claudia.llm.LlmDiscovery
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Hugging Face Inference Providers: eingebauter Anbieter, Token `hf_…` (auch aus HF_TOKEN), Modelle über den Router. */
class HuggingFaceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val models = "https://router.huggingface.co/v1/models"

    private fun host(provider: String, ctx: Int, tools: Boolean, status: String = "live") =
        JSONObject().put("provider", provider).put("status", status).put("context_length", ctx).put("supports_tools", tools)

    /** Antwort im Format des HF-Routers (`providers[]` je Modell, `architecture.*_modalities`). */
    private val body = JSONObject().put("object", "list").put("data", JSONArray()
        .put(JSONObject().put("id", "zai-org/GLM-4.5").put("architecture", JSONObject().put("input_modalities", JSONArray().put("text")).put("output_modalities", JSONArray().put("text")))
            .put("providers", JSONArray().put(host("novita", 131072, true))))
        .put(JSONObject().put("id", "meta-llama/Llama-3.3-70B-Instruct").put("providers", JSONArray().put(host("groq", 131072, true)).put(host("together", 65536, false))))
        .put(JSONObject().put("id", "Qwen/Qwen2.5-VL-72B-Instruct").put("architecture", JSONObject().put("input_modalities", JSONArray().put("text").put("image")))
            .put("providers", JSONArray().put(host("nebius", 32768, false))))
        .put(JSONObject().put("id", "Qwen/Qwen2.5-Coder-32B-Instruct").put("providers", JSONArray().put(host("nscale", 32768, true))))
        .put(JSONObject().put("id", "old/offline-model").put("providers", JSONArray().put(host("x", 4096, true, status = "error"))))
        .put(JSONObject().put("id", "black-forest-labs/FLUX.1-dev").put("architecture", JSONObject().put("output_modalities", JSONArray().put("image")))))
        .toString()

    private fun discovery(http: FakeHttp, env: Map<String, String>) = LlmDiscovery(http, tmp.newFolder(), env = env)

    @Test fun builtInProviderEntry() {
        val p = FreeCatalog.DEFAULTS.single { it.slug == FreeCatalog.HF_SLUG }
        assertEquals("Hugging Face", p.name)
        assertEquals("https://router.huggingface.co/v1", p.baseUrl)
        assertFalse("braucht ein Token", p.anonymous)
        assertTrue("HF_TOKEN" in FreeCatalog.envFor(p.slug) && "HF_TOKEN" in p.keyEnv)
        assertEquals(listOf("Qwen/Qwen2.5-Coder-32B-Instruct", "meta-llama/Llama-3.3-70B-Instruct"), p.models.take(2).map { it.id })
        assertEquals("https://huggingface.co/settings/tokens", p.apiKeyUrl)
        // Katalog-Schreibweisen → derselbe Eintrag mit Router-URL und Standard-Modellen
        val fromCatalog = FreeCatalog.parseDataJson(JSONObject().put("providers", JSONArray().put(JSONObject().put("name", "HuggingFace")
            .put("baseUrl", "https://api-inference.huggingface.co/v1").put("models", JSONArray().put(JSONObject().put("id", "some/model"))))).toString())
        assertEquals(FreeCatalog.HF_SLUG, fromCatalog.single().slug); assertEquals(FreeCatalog.HF_URL, fromCatalog.single().baseUrl)
        assertTrue(fromCatalog.single().models.map { it.id }.containsAll(listOf("Qwen/Qwen2.5-Coder-32B-Instruct", "some/model")))
        assertEquals(1, FreeCatalog.withDefaults(fromCatalog).count { it.slug == FreeCatalog.HF_SLUG })
    }

    @Test fun tokenFromEnvironmentLoadsRouterModels() {
        val http = FakeHttp(mapOf(models to HttpResult(200, body)))
        val r = discovery(http, mapOf("HF_TOKEN" to "hf_test123")).discover()
        val req = http.requests.single { it.first == models }
        assertEquals("Bearer hf_test123", req.third["Authorization"])
        assertEquals("Umgebung HF_TOKEN", r.keySources[FreeCatalog.HF_SLUG])
        assertEquals("hf_test123", r.keys[FreeCatalog.HF_SLUG])
        val hf = r.models.filter { it.provider.name == FreeCatalog.HF_SLUG }
        val byId = hf.associateBy { it.id }
        // Chat-Modelle mit Fähigkeiten aus providers[]; offline und Bild-Generatoren fallen weg
        assertEquals(setOf("Qwen/Qwen2.5-Coder-32B-Instruct", "meta-llama/Llama-3.3-70B-Instruct", "zai-org/GLM-4.5", "Qwen/Qwen2.5-VL-72B-Instruct"), byId.keys)
        assertTrue(byId.getValue("meta-llama/Llama-3.3-70B-Instruct").tools)
        assertEquals(131072, byId.getValue("meta-llama/Llama-3.3-70B-Instruct").contextLength)
        assertFalse(byId.getValue("Qwen/Qwen2.5-VL-72B-Instruct").tools)
        assertTrue(byId.getValue("Qwen/Qwen2.5-VL-72B-Instruct").vision)
        assertTrue(byId.getValue("Qwen/Qwen2.5-Coder-32B-Instruct").preferred && byId.getValue("Qwen/Qwen2.5-Coder-32B-Instruct").coder)
        assertFalse(hf.any { it.anonymous })
        assertEquals("https://router.huggingface.co/v1", hf.first().provider.baseUrl)
        assertEquals("Hugging Face", hf.first().provider.label)
        // Standard-Auswahl steht in der Anbieter-Liste oben
        val parsed = LlmDiscovery.parseModelList(body, hf.first().provider, FreeCatalog.HF_MODELS, anonymous = false)
        assertEquals(listOf("Qwen/Qwen2.5-Coder-32B-Instruct", "meta-llama/Llama-3.3-70B-Instruct"), parsed.take(2).map { it.id })
    }

    @Test fun tokenFromConfigAndNoRequestWithoutToken() {
        val http = FakeHttp(mapOf(models to HttpResult(200, body)))
        val r = discovery(http, emptyMap()).discover { slug -> if (slug == FreeCatalog.HF_SLUG) "hf_cfg" else null }
        assertEquals("Konfiguration", r.keySources[FreeCatalog.HF_SLUG])
        assertEquals("Bearer hf_cfg", http.requests.single { it.first == models }.third["Authorization"])
        // ohne Token: Router wird gar nicht angefragt
        val none = FakeHttp(mapOf(models to HttpResult(200, body)))
        val r2 = discovery(none, emptyMap()).discover()
        assertTrue(none.requests.none { it.first.startsWith("https://router.huggingface.co") })
        assertNull(r2.keySources[FreeCatalog.HF_SLUG])
        assertTrue(r2.models.none { it.provider.name == FreeCatalog.HF_SLUG })
        // Router lehnt das Token ab → keine Modelle, Hinweis
        val denied = discovery(FakeHttp(mapOf(models to HttpResult(401, "{}"))), mapOf("HF_TOKEN" to "hf_bad")).discover()
        assertTrue(denied.models.none { it.provider.name == FreeCatalog.HF_SLUG })
        assertTrue(denied.notes.any { it.startsWith("Hugging Face") && ("nicht erreichbar" in it || "401" in it) })
    }
}
