package app.claudia

import app.claudia.core.Config
import app.claudia.core.HttpAborts
import app.claudia.core.HttpResult
import app.claudia.core.JdkHttp
import app.claudia.agent.HistoryEvent
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatClient
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.tools.ProcessRunner
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Abbrechen / Esc bricht hart ab: laufende HTTP-Anfrage (hängender Anbieter), MCP-/Klon-Aufruf, Shell- und CLI-Prozesse –
 * die Oberfläche ist nie länger als die kurze Frist „beschäftigt“, auch wenn ein Anbieter gar nicht reagiert.
 */
class HardCancelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val servers = mutableListOf<com.sun.net.httpserver.HttpServer>()
    @After fun tearDown() { apps.forEach { it.shutdown() }; servers.forEach { it.stop(0) } }

    /** Lokaler „Anbieter“, der die Verbindung annimmt und nie antwortet; [closed] zählt, wann der Client die Verbindung kappt. */
    private fun hangingServer(closed: CountDownLatch? = null): String {
        val s = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        s.executor = java.util.concurrent.Executors.newCachedThreadPool()
        s.createContext("/") { ex ->
            runCatching { ex.requestBody.readAllBytes() }
            // nie antworten; sobald der Client die Verbindung abbricht, schlägt der Schreibversuch fehl
            val end = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < end) {
                Thread.sleep(50)
                val gone = runCatching { ex.sendResponseHeaders(102, -1); ex.responseBody.flush() }.isFailure
                if (gone) { closed?.countDown(); break }
            }
            runCatching { ex.close() }
        }
        s.start(); servers += s
        return "http://127.0.0.1:${s.address.port}/v1"
    }

    @Test fun jdkHttpAbortsHangingRequestImmediately() = runBlocking {
        val url = hangingServer()
        val before = HttpAborts.count.get()
        val r = GlobalScope.async(Dispatchers.IO) { JdkHttp().postAbortable("$url/chat/completions", "{}", timeoutMs = 120_000) }
        delay(400)
        val t0 = System.currentTimeMillis()
        r.cancel(); runCatching { r.await() }
        val ms = System.currentTimeMillis() - t0
        assertTrue("sofort beendet: $ms ms", ms < 500)
        assertTrue("Verbindung hart abgebrochen", HttpAborts.count.get() > before)
    }

    @Test fun chatClientCancelEndsHangingProvider() = runBlocking {
        val url = hangingServer()
        val model = LlmModel(Provider("HANG", "Hänger", url), "m")
        val client = ChatClient(JdkHttp(), { "key" })
        val job = GlobalScope.launch(Dispatchers.IO) { client.complete(model, listOf(JSONObject().put("role", "user").put("content", "hi")), JSONArray()) }
        delay(400)
        val t0 = System.currentTimeMillis(); job.cancel(); job.join()
        assertTrue("ChatClient sofort frei: ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 500)
    }

    @Test fun blockingHttpIsInterruptedByDefaultAbortable() = runBlocking {
        val entered = CountDownLatch(1); var interrupted = false
        val http = object : app.claudia.core.Http {
            override fun get(url: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? = null
            override fun post(url: String, body: String, headers: Map<String, String>, timeoutMs: Long): HttpResult? {
                entered.countDown()
                try { Thread.sleep(30_000) } catch (e: InterruptedException) { interrupted = true; throw e }
                return null
            }
        }
        val job = GlobalScope.launch(Dispatchers.IO) { http.postAbortable("http://x", "{}") }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val t0 = System.currentTimeMillis(); job.cancel(); job.join()
        assertTrue(System.currentTimeMillis() - t0 < 500); assertTrue("Thread unterbrochen", interrupted)
    }

    @Test fun shellProcessAndChildrenAreKilledOnCancel() = runBlocking {
        val marker = "31.${System.nanoTime() % 100000}"
        val runner = ProcessRunner { tmp.root }
        val job = GlobalScope.launch(Dispatchers.IO) { runner.run(listOf("bash", "-c", "sleep $marker & sleep $marker; wait"), timeoutSec = 60) }
        delay(500)
        assertTrue("läuft", alive(marker))
        val t0 = System.currentTimeMillis(); job.cancel(); job.join()
        assertTrue("sofort: ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 600)
        val t1 = System.currentTimeMillis(); while (alive(marker) && System.currentTimeMillis() - t1 < 2000) Thread.sleep(50)
        assertFalse("Prozess samt Kindprozessen beendet (destroyForcibly)", alive(marker))
    }

    private fun alive(marker: String): Boolean =
        ProcessHandle.allProcesses().anyMatch { p -> p.info().commandLine().orElse("").let { it.contains("sleep $marker") && !it.contains("bash") } }

    private fun claudia(backend: ChatBackend): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to HttpResult(200, """{"models":[{"name":"llama3"}]}""")))
        return Claudia(Config(tmp.newFolder()), http, backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(http, home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    private fun waitIdle(c: Claudia, ms: Long): Long {
        val t0 = System.currentTimeMillis(); while (c.busy.value && System.currentTimeMillis() - t0 < ms) Thread.sleep(10)
        return System.currentTimeMillis() - t0
    }

    @Test fun stopFreesUiAtOnceForCooperativeHang() {
        val started = CountDownLatch(1)
        val c = claudia(object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply { started.countDown(); delay(60_000); return ChatReply("zu spät", emptyList()) }
        })
        assertTrue(c.send("hängt")); assertTrue(started.await(3, TimeUnit.SECONDS))
        c.stop()
        val ms = waitIdle(c, 3000)
        assertFalse(c.busy.value); assertTrue("sofort: $ms ms", ms < 500)
        assertTrue(c.history.events.value.any { it.text == "Abgebrochen." })
    }

    /** Ein Anbieter-Aufruf, der weder auf Abbruch noch auf Interrupt reagiert: nach der Frist wird der Lauf abgekoppelt. */
    @Test fun stopDetachesNonCooperativeRunAndUiStaysUsable() {
        val started = CountDownLatch(1); val release = CountDownLatch(1); var calls = 0
        val c = claudia(object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                if (++calls == 1) {
                    started.countDown()
                    // stur blockierend: ignoriert Interrupts und Coroutine-Abbruch
                    while (true) { try { if (release.await(20, TimeUnit.SECONDS)) break } catch (_: InterruptedException) {} }
                    return ChatReply("verspätete Antwort", emptyList())
                }
                return ChatReply("neue Antwort", emptyList())
            }
        })
        c.STOP_GRACE_MS = 300
        var result: Pair<String?, String?>? = null
        assertTrue(c.send("hängt hart", onResult = { a, e -> result = a to e })); assertTrue(started.await(3, TimeUnit.SECONDS))
        c.stop()
        val ms = waitIdle(c, 3000)
        assertFalse("Oberfläche frei", c.busy.value); assertTrue("nach der Frist: $ms ms", ms < 1200)
        assertTrue(c.history.events.value.any { it.kind == HistoryEvent.Kind.SYSTEM && it.text.contains("verworfen") })
        assertEquals(null to "abgebrochen", result)
        // sofort wieder nutzbar
        assertTrue(c.send("weiter"))
        val t0 = System.currentTimeMillis(); while (c.history.events.value.none { it.text == "neue Antwort" } && System.currentTimeMillis() - t0 < 3000) Thread.sleep(20)
        assertTrue(c.history.events.value.any { it.text == "neue Antwort" })
        waitIdle(c, 2000)
        // der abgekoppelte Lauf endet später – er darf weder „busy“ noch das Ergebnis noch einmal verändern
        release.countDown(); Thread.sleep(300)
        assertFalse(c.busy.value); assertEquals(null to "abgebrochen", result)
    }

    @Test fun cancellationIsNotSwallowedAsToolError() {
        val src = File("src/main/kotlin/app/claudia/agent/AgentLoop.kt").readText()
        assertTrue(src.contains("catch (e: kotlinx.coroutines.CancellationException) { throw e }"))
        val c = File("src/main/kotlin/app/claudia/Claudia.kt").readText()
        assertTrue(c.contains("j.cancel()") && c.contains("withTimeoutOrNull(STOP_GRACE_MS)"))
    }
}
