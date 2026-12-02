package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.mcp.McpClient
import app.claudia.mcp.McpServer
import app.claudia.peer.InstanceEntry
import app.claudia.peer.InstanceRegistry
import app.claudia.peer.PeerNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/** Mehrere CLAUDiA-Instanzen: Portvergabe, Instanz-Verzeichnis mit PID-Prüfung, Handshake `claudia_hello`, `delegate_task`. */
class InstancesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val blockers = mutableListOf<ServerSocket>()
    @After fun tearDown() { apps.forEach { it.shutdown() }; blockers.forEach { it.close() } }

    private fun block(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also { blockers += it }.localPort
    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    private fun llm(reply: suspend () -> String) = object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply(reply(), emptyList())
    }

    /** Instanz mit eigener Konfiguration (eigenes Token), gemeinsamem Instanz-Verzeichnis und echtem HTTP zwischen den Instanzen. */
    private fun instance(dir: File, reply: suspend () -> String = { "ok" }, port: Int = 0, withModel: Boolean = true) =
        Claudia(Config(tmp.newFolder()), JdkHttp(), llm(reply), mcpPort = port, discovery = { LlmDiscovery(app.claudia.FakeHttp(), tmp.newFolder(), env = emptyMap()) },
            scratchDir = tmp.newFolder(), autoFollowUp = false, instancesDir = dir).also {
            apps += it
            it.setWorkspace(tmp.newFolder())
            if (withModel) it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        }

    // ------------------------------------------------------------------ Portvergabe

    @Test fun serverFallsBackToNextFreePortInRange() {
        val busy = block()
        val free = freePort()
        val s = McpServer({ "t" }, { emptyList() }, port = busy, candidates = listOf(busy, free))
        s.start()
        try { assertEquals(free, s.actualPort); assertTrue(s.url.endsWith(":$free/mcp")) } finally { s.stop() }
        // alle belegt → klare Meldung
        val all = McpServer({ "t" }, { emptyList() }, port = busy, candidates = listOf(busy, block()))
        try { all.start(); fail() } catch (e: java.net.BindException) { assertTrue(e.message!!.contains("belegt")) }
        assertFalse(all.running)
        // Standard: 47920..47929
        assertEquals((47920..47929).toList(), McpServer({ "t" }, { emptyList() }).candidates)
        assertEquals(listOf(0), McpServer({ "t" }, { emptyList() }, port = 0).candidates)
    }

    @Test fun secondInstanceTakesNextPortAndRegistersItself() {
        val dir = tmp.newFolder("instances")
        val base = block()                     // „erste Instanz“ hält den Basisport
        val c = instance(dir, port = base)
        assertTrue(c.startServer())
        assertTrue("Port ${c.server.actualPort}", c.server.actualPort in base + 1..base + 9)
        assertTrue(c.history.events.value.any { it.kind == HistoryEvent.Kind.SYSTEM && it.text.contains("Port ${c.server.actualPort}") && it.text.contains("weiterer CLAUDiA-Klon") })
        val f = File(dir, "${c.instances.selfId}.json")
        val e = InstanceEntry.parse(JSONObject(f.readText()))!!
        assertEquals(c.server.actualPort, e.port)
        assertEquals(c.config.mcpToken, e.token)
        assertEquals(ProcessHandle.current().pid(), e.pid)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.toPath())))
        c.shutdown()
        assertFalse("Eintrag beim Beenden entfernt", f.exists())
    }

    @Test fun registryCleansDeadAndBrokenEntries() {
        val dir = tmp.newFolder("instances")
        val alive = mutableSetOf(100L, 200L)
        val a = InstanceRegistry(dir, "caaaaa", 100, alive = { it in alive })
        val b = InstanceRegistry(dir, "cbbbbb", 200, alive = { it in alive })
        a.register(47920, "tokenA"); b.register(47921, "tokenB")
        File(dir, "kaputt.json").writeText("{nicht json")
        File(dir, "cfalsch.json").writeText(InstanceEntry("canders", 100, 47922, "t", 0).toJson().toString())   // Name passt nicht zur ID
        assertEquals(listOf("cbbbbb"), a.others().map { it.id })
        assertFalse(File(dir, "kaputt.json").exists()); assertFalse(File(dir, "cfalsch.json").exists())
        assertEquals(47921, a.others().single().port); assertEquals("tokenB", a.others().single().token)
        alive -= 200L                                                  // Prozess von b ist tot
        assertTrue(a.others().isEmpty())
        assertFalse("toter Eintrag gelöscht", File(dir, "cbbbbb.json").exists())
        assertTrue("eigener Eintrag bleibt", File(dir, "caaaaa.json").exists())
        a.unregister()
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".json") })
        assertTrue(InstanceRegistry.pidAlive(ProcessHandle.current().pid()))
    }

    // ------------------------------------------------------------------ Handshake

    @Test fun helloHandshakeFindsSistersBothWays() = runBlocking {
        val dir = tmp.newFolder("instances")
        val a = instance(dir); val b = instance(dir)
        assertTrue(a.startServer()); assertTrue(b.startServer())
        assertNotEquals(a.instances.selfId, b.instances.selfId)

        // claudia_hello direkt über MCP (mit dem Token aus dem Instanz-Eintrag)
        val entry = b.instances.others().single()
        assertEquals(a.instances.selfId, entry.id)
        val client = McpClient(JdkHttp(), "a", entry.url) { entry.token }
        assertTrue(client.listTools().map { it.name }.containsAll(listOf("claudia_hello", "delegate_task", "delegate_result")))
        val hello = JSONObject(client.callTool("claudia_hello", JSONObject()).first)
        assertEquals(a.instances.selfId, hello.getString("instance_id"))
        assertEquals(a.server.actualPort, hello.getInt("port"))
        assertEquals("qwen2.5-coder:7b", hello.getString("model"))
        assertEquals(a.workspace.value.path, hello.getString("workspace"))
        assertEquals("ready", hello.getString("status"))
        // falsches Token → abgewiesen
        try { McpClient(JdkHttp(), "a", entry.url) { "falsch" }.listTools(); fail() } catch (e: McpClient.McpError) { assertTrue(e.unauthorized) }

        // b begrüßt alle → kennt a; a kennt b sofort durch den Handshake (ohne eigenen Durchlauf)
        val found = b.peers.refresh().single()
        assertEquals(a.instances.selfId, found.id); assertTrue(found.ready); assertEquals(a.server.actualPort, found.port)
        assertEquals(b.instances.selfId, a.peers.peers.value.single().id)
        // in System-Prompt und Status sichtbar, Verbindung als Systemzeile im Gespräch
        assertTrue(b.systemPrompt().contains("Klone / Schwestern (gleichwertige CLAUDiA-Instanzen auf diesem Rechner, im LAN oder remote):"))
        assertTrue(b.systemPrompt(), b.systemPrompt().contains("- instance_id ${a.instances.selfId} · Name – · Host ${app.claudia.peer.LanDiscovery.hostname()} · ready · Standard-Modell qwen2.5-coder:7b"))
        assertTrue(b.systemPrompt().contains("delegate_task"))
        assertEquals(a.instances.selfId, b.statusJson().getJSONArray("sister_instances").getJSONObject(0).getString("id"))
        repeat(50) { if (b.history.events.value.none { it.text.startsWith("Klon ${a.instances.selfId} verbunden") }) delay(20) }
        assertTrue(b.history.events.value.any { it.kind == HistoryEvent.Kind.SYSTEM && it.text.startsWith("Klon ${a.instances.selfId} verbunden") })

        // ohne Modell meldet eine Instanz „busy“; beendete Instanz fällt heraus
        val c = instance(dir, withModel = false); assertTrue(c.startServer())
        assertEquals("busy", b.peers.refresh().first { it.id == c.instances.selfId }.status)
        c.shutdown(); a.shutdown()
        assertTrue(b.peers.refresh().isEmpty())
    }

    @Test fun parseHelloRejectsGarbage() {
        assertNull(PeerNetwork.parseHello(JSONObject().put("instance_id", "../x").put("port", 1), 0))
        assertNull(PeerNetwork.parseHello(JSONObject().put("instance_id", "cabc12").put("port", 70000), 0))
        assertEquals("busy", PeerNetwork.parseHello(JSONObject().put("instance_id", "cabc12").put("port", 47921).put("status", "??"), 0)!!.status)
    }

    // ------------------------------------------------------------------ Arbeitsteilung

    @Test fun delegateTaskRunsOnFreeSisterAndReturnsTheResult() = runBlocking {
        val dir = tmp.newFolder("instances")
        val worker = instance(dir, reply = { "Ergebnis: 42 Dateien" })
        val boss = instance(dir)
        worker.startServer(); boss.startServer()
        boss.peers.refresh()

        val out = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "Zähle die Kotlin-Dateien").put("wait_seconds", 30))
        assertFalse(out.text, out.isError)
        assertTrue(out.text, out.text.contains("Ergebnis: 42 Dateien") && out.text.contains(worker.instances.selfId))
        // Teilauftrag lief sichtbar im Gespräch der Schwester
        val prompt = worker.history.events.value.first { it.kind == HistoryEvent.Kind.PROMPT }
        assertTrue(prompt.text.startsWith("[Teilauftrag von CLAUDiA-Instanz ${boss.instances.selfId} ") && prompt.text.contains("Zähle die Kotlin-Dateien"))
        assertTrue(worker.history.events.value.any { it.kind == HistoryEvent.Kind.SYSTEM && it.text.contains("von Klon ${boss.instances.selfId} übernommen") })
        // Kein Werkzeug fragt beim Auftraggeber nach
        assertNull(boss.tools["delegate_task"]!!.confirmation(JSONObject().put("task", "x")))
    }

    @Test fun delegateTaskWithoutWaitingAndLaterResult() = runBlocking {
        val dir = tmp.newFolder("instances")
        val gate = CompletableDeferred<Unit>()
        val worker = instance(dir, reply = { gate.await(); "spät fertig" })
        val boss = instance(dir)
        worker.startServer(); boss.startServer()
        boss.peers.refresh()

        val out = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "Lange Aufgabe").put("wait_seconds", 0))
        assertTrue(out.text, out.text.contains("läuft noch"))
        val taskId = Regex("task_id=(t[0-9a-f]+)").find(out.text)!!.groupValues[1]
        // beschäftigt: weiterer Auftrag wird abgewiesen
        boss.peers.refresh()
        assertEquals("busy", boss.peers.peers.value.single().status)
        val second = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "Noch was").put("instance", worker.instances.selfId).put("wait_seconds", 0))
        assertTrue(second.text, second.isError && second.text.contains("busy"))
        val none = boss.tools["delegate_task"]!!.run(JSONObject().put("task", "Noch was"))
        assertTrue(none.text, none.isError && none.text.contains("Kein freier Klon"))

        gate.complete(Unit)
        val res = boss.tools["delegate_result"]!!.run(JSONObject().put("instance", worker.instances.selfId).put("task_id", taskId).put("wait_seconds", 20))
        assertFalse(res.text, res.isError)
        assertTrue(res.text, res.text.contains("spät fertig"))
        val unknown = boss.tools["delegate_result"]!!.run(JSONObject().put("instance", worker.instances.selfId).put("task_id", "tnichtda"))
        assertTrue(unknown.isError)
    }

    @Test fun noChainsNoCirclesNoSister() = runBlocking {
        val dir = tmp.newFolder("instances")
        val a = instance(dir)
        a.startServer()
        // keine Schwester bekannt
        val alone = a.tools["delegate_task"]!!.run(JSONObject().put("task", "x"))
        assertTrue(alone.isError && alone.text.contains("Kein freier Klon"))
        // Kreis: Auftrag stammt von dieser Instanz selbst
        try { a.acceptDelegated("x", "cfremd", listOf(a.instances.selfId)); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("Kreis")) }
        try { a.acceptDelegated(" ", "cfremd", emptyList()); fail() } catch (e: IllegalArgumentException) { }
        // während eines übernommenen Teilauftrags wird nicht weiterdelegiert
        val gate = CompletableDeferred<Unit>()
        var inner: String? = null
        val w = Claudia(Config(tmp.newFolder()), JdkHttp(), object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                inner = apps.last().tools["delegate_task"]!!.run(JSONObject().put("task", "weiter")).text; gate.complete(Unit); return ChatReply("ok", emptyList())
            }
        }, mcpPort = 0, discovery = { LlmDiscovery(app.claudia.FakeHttp(), tmp.newFolder(), env = emptyMap()) }, scratchDir = tmp.newFolder(), instancesDir = dir).also { apps += it }
        w.selectModel(LlmModel(Provider.OLLAMA, "m"))
        w.acceptDelegated("Teil", "cfremd", listOf("cfremd"))
        gate.await()
        assertTrue(inner!!, inner!!.contains("nicht weiterdelegieren"))
    }
}
