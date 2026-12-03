package app.claudia

import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpWatchTool
import app.claudia.mcp.WatchStore
import app.claudia.tools.JobManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/** MCP-Beobachtungen überstehen einen Neustart (`watches.json`) und laufen weiter, bis sie enden oder ausdrücklich gestoppt werden. */
class WatchPersistenceTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun logs(vararg t: String) = JSONObject().put("logs", org.json.JSONArray(t.map { JSONObject().put("text", it) })).toString()

    @Test fun activeWatchSurvivesRestartAndStopsOnlyWhenStopped() = runBlocking {
        val store = WatchStore(File(tmp.newFolder("cfg"), "watches.json"))
        val scratch = tmp.newFolder("scratch")
        val readOnly = { s: String, t: String -> if (s == "meshchoseiandroid" && t == "get_logs") true else null }
        // --- erster Lauf: dauerhafte Beobachtung starten
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val jobs1 = JobManager(scope1, { scratch })
        val answers1 = ArrayDeque(listOf(logs("a", "b"), logs("b", "c")))
        val w1 = McpWatchTool(jobs1, readOnly, { _, _, _ -> (answers1.removeFirstOrNull() ?: logs()) to false }, sleep = { delay(5) }, store = store)
        val out = w1.run(JSONObject().put("server", "meshchoseiandroid").put("tool", "get_logs").put("duration_min", 0).put("interval_sec", 5)
            .put("arguments", JSONObject().put("level", "warn")))
        assertTrue(out.text, out.text.contains("bis zum ausdrücklichen Stopp") && out.text.contains("Neustart"))
        withTimeout(5000) { while (!jobs1.get(1)!!.progress.contains("3 Einträge")) delay(10) }
        val saved = store.list().single()
        assertEquals("meshchoseiandroid", saved.server); assertEquals("warn", saved.arguments.getString("level")); assertEquals(0L, saved.endsMs)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(store.file.toPath())))
        val result = File(saved.resultFile)
        assertEquals(jobs1.get(1)!!.resultFile, result.path)
        // --- CLAUDiA wird beendet (kein ausdrücklicher Stopp): Beobachtung bleibt gespeichert
        scope1.cancel(); delay(100)
        assertEquals(1, store.list().size)
        // --- Neustart: Fortsetzung in dieselbe Datei, schon gesammelte Einträge nicht doppelt
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val jobs2 = JobManager(scope2, { scratch })
        val answers2 = ArrayDeque(listOf(logs("c", "d")))
        var connected = false
        val w2 = McpWatchTool(jobs2, { s, t -> if (connected) readOnly(s, t) else null },     // Server verbindet sich erst kurz nach dem Start
            { _, _, _ -> (answers2.removeFirstOrNull() ?: logs()) to false }, sleep = { connected = true; delay(5) }, store = store)
        assertEquals(1, w2.resume())
        val job = jobs2.jobs.value.single()
        assertTrue(job.title, job.title.contains("fortgesetzt") && job.title.contains("bis zum Stopp"))
        withTimeout(5000) { while (!jobs2.get(job.id)!!.progress.contains("4 Einträge")) delay(10) }
        assertEquals(listOf("a", "b", "c", "d"), result.readLines().map { JSONObject(it).getString("text") })
        // --- ausdrücklich gestoppt (job_cancel): vergessen, kein Fortsetzen mehr
        jobs2.cancel(job.id)
        withTimeout(5000) { while (store.list().isNotEmpty()) delay(10) }
        assertEquals(0, McpWatchTool(JobManager(scope2, { scratch }), readOnly, { _, _, _ -> logs() to false }, store = store).resume())
        scope2.cancel()
    }

    @Test fun timedWatchesResumeForRemainingTimeOrAreDroppedWhenExpired() = runBlocking {
        val store = WatchStore(File(tmp.newFolder("cfg"), "watches.json"))
        val now = System.currentTimeMillis()
        store.put(WatchStore.Watch("w-alt", "m", "get_logs", JSONObject(), 30, now - 1000, "", now - 3_600_000))          // abgelaufen
        store.put(WatchStore.Watch("w-neu", "m", "get_logs", JSONObject(), 5, now + 60_000, "", now - 60_000))             // noch 1 Min
        store.put(WatchStore.Watch("w-weg", "fehlt", "get_logs", JSONObject(), 5, 0, "", now))                              // Server nie da
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val jobs = JobManager(scope, { tmp.newFolder("s") })
        val w = McpWatchTool(jobs, { s, _ -> if (s == "m") true else null }, { _, _, _ -> logs("x") to false }, sleep = { delay(5) }, store = store)
        assertEquals(1, w.resume(connectWaitMs = 20))
        assertEquals(setOf("w-neu", "w-weg"), store.list().map { it.id }.toSet())          // abgelaufen entfernt; nicht verbundener Server bleibt für später
        assertTrue(jobs.jobs.value.single().endsMs == now + 60_000)
        scope.cancel()
    }

    @Test fun finishedWatchIsRemovedFromStore() = runBlocking {
        val store = WatchStore(File(tmp.newFolder("cfg"), "watches.json"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val jobs = JobManager(scope, { tmp.newFolder("s") })
        var t = System.currentTimeMillis()
        val w = McpWatchTool(jobs, { _, _ -> true }, { _, _, _ -> logs("x") to false }, sleep = { t += it; delay(1) }, store = store, now = { t })
        w.run(JSONObject().put("server", "m").put("tool", "get_logs").put("duration_min", 1).put("interval_sec", 5))
        assertEquals(1, store.list().size)
        assertEquals(JobManager.State.DONE, jobs.await(1, 5000)!!.state)
        assertTrue(store.list().isEmpty())
        scope.cancel()
    }

    /** CLAUDiA legt die Ablage im Konfigurationsordner an (`~/.config/claudia/watches.json`). */
    @Test fun claudiaUsesWatchesJsonInConfigDir() {
        val cfg = tmp.newFolder("c")
        val c = Claudia(Config(cfg), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) })
        try { assertEquals(File(cfg, "watches.json"), c.watchStore.file) } finally { c.shutdown() }
    }
}
