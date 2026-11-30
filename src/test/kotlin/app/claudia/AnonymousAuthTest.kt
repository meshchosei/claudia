package app.claudia

import app.claudia.core.Config
import app.claudia.core.Http
import app.claudia.core.HttpResult
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.FallbackChat
import app.claudia.llm.HealthChecker
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.ModelHealth
import app.claudia.llm.Provider
import app.claudia.ui.ModelGroups
import app.claudia.ui.UNREACHABLE_GROUP
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** „Anonyme“ Modelle, die doch eine Anmeldung verlangen (z. B. Kilo Code: HTTP 401 You need to sign in to use this model). */
class AnonymousAuthTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val kilo = Provider("kilo-code", "Kilo Code", "https://api.kilo.ai/api/gateway")
    private val kiloModel = LlmModel(kilo, "kilo-auto/free", anonymous = true)
    private val keyed = LlmModel(Provider("groq", "Groq", "https://api.groq.com/openai/v1"), "llama-3.3-70b")
    private val ovh = LlmModel(Provider("ovh", "OVH", "https://ovh.example/v1"), "Qwen3-32B", anonymous = true)
    private val signIn = LlmException("Kilo Code: HTTP 401 You need to sign in to use this model", 401)

    /** Antwortet je Modell fest oder wirft. */
    private class Script(val fail: Map<String, LlmException>) : ChatBackend {
        val asked = mutableListOf<String>()
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            asked += model.key
            fail[model.key]?.let { throw it }
            return ChatReply("Antwort von ${model.id}", emptyList())
        }
    }

    @Test fun http401OnAnonymousModelFallsBackImmediately() = runBlocking {
        val inner = Script(mapOf(kiloModel.key to signIn))
        val notes = mutableListOf<String>()
        val f = FallbackChat(inner, { listOf(kiloModel, ovh, keyed) }, { notes += it }, sleep = { fail("kein Warten bei 401") })
        val r = f.complete(kiloModel, listOf(JSONObject().put("role", "user").put("content", "hi")), JSONArray())
        assertTrue(r.content!!.startsWith("Antwort von"))
        assertEquals(kiloModel.key, inner.asked.first())
        assertEquals(2, inner.asked.size)                                       // sofort ein Ausweichmodell, kein Abbruch
        assertTrue(notes.toString(), notes.first().startsWith("HTTP 401 bei kilo-auto/free: Anmeldung nötig"))
        assertTrue(f.replacementFor(kiloModel) != null)                         // bleibt für die weiteren Schritte aktiv
        // 403 ebenso
        val f403 = FallbackChat(Script(mapOf(kiloModel.key to LlmException("HTTP 403 forbidden", 403))), { listOf(kiloModel, ovh) })
        assertEquals("Antwort von Qwen3-32B", f403.complete(kiloModel, emptyList(), JSONArray()).content)
        // Modell MIT Key: 401 ist ein echter Key-Fehler → kein stilles Ausweichen
        val withKey = FallbackChat(Script(mapOf(keyed.key to LlmException("HTTP 401 invalid key", 401))), { listOf(keyed, ovh) })
        try { withKey.complete(keyed, emptyList(), JSONArray()); fail("Fehler erwartet") } catch (e: LlmException) { assertEquals(401, e.status) }
        // keine Alternative: verständliche Meldung
        try { FallbackChat(Script(mapOf(kiloModel.key to signIn)), { listOf(kiloModel) }).complete(kiloModel, emptyList(), JSONArray()); fail() }
        catch (e: LlmException) { assertTrue(e.message!!.contains("verlangt eine Anmeldung (HTTP 401)")) }
    }

    /** Kilo: /models ist öffentlich (200, Modell gelistet), Chat verlangt Anmeldung (401). */
    private class Kilo(var chatStatus: Int) : Http {
        override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? =
            if (url.endsWith("/models")) HttpResult(200, """{"data":[{"id":"kilo-auto/free"}]}""") else null
        override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? =
            HttpResult(chatStatus, """{"error":{"message":"You need to sign in to use this model"}}""")
    }

    @Test fun http401CountsAsStrikeForAnonymousModelsAndResetsWithKey() = runBlocking {
        assertEquals(ModelHealth.Outcome.DEAD, ModelHealth.classify(401, anonymous = true))
        assertEquals(ModelHealth.Outcome.DEAD, ModelHealth.classify(403, anonymous = true))
        assertEquals(ModelHealth.Outcome.NEUTRAL, ModelHealth.classify(401))   // mit Key: kein Ausfall (Key-Problem)
        assertEquals(ModelHealth.Outcome.NEUTRAL, ModelHealth.classify(429, anonymous = true))

        val net = Kilo(401)
        val cfg = Config(tmp.newFolder("cfg")); val home = tmp.newFolder("home")
        val c = Claudia(cfg, net, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it }
        c.healthChecker = HealthChecker(net, { null }, sleep = {})
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(c) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(kiloModel)
        repeat(2) { c.checkHealthNow() }
        assertEquals(2, c.health.failures(kiloModel.key))                       // gelistet, aber Ping → 401 zählt
        assertTrue(c.health.entry(kiloModel.key).lastStatus!!.startsWith("Anmeldung nötig (HTTP 401)"))
        assertEquals(setOf(kiloModel.key), c.checkHealthNow())                  // 3. Mal → ★
        assertEquals(UNREACHABLE_GROUP, ModelGroups(listOf(kiloModel, keyed), c.down.value).last().first)
        assertTrue(File(cfg.dir, "model_health.json").readText().contains("\"consecutiveFailures\": 3"))
        // Nutzer trägt einen Key für Kilo ein → Zähler zurück, wieder im normalen Dropdown
        c.setProviderKey("kilo-code", "kilo-geheim")
        assertEquals(0, c.health.failures(kiloModel.key))
        assertFalse(kiloModel.key in c.down.value)
        assertTrue(ModelGroups(listOf(kiloModel, keyed), c.down.value).none { it.first == UNREACHABLE_GROUP })
        // anonymer Zugang klappt wieder (200) → bleibt bei 0
        net.chatStatus = 200
        c.checkHealthNow()
        assertEquals(0, c.health.failures(kiloModel.key))
    }
}
