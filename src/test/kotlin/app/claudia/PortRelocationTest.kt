package app.claudia

import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpServer
import app.claudia.peer.CloneList
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.peer.SecureCloneStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket

/** Port-Trennung (Mutter 47920+, lokale Klone 47930+), automatisches Ausweichen und Wiederfinden verschobener lokaler Klone. */
class PortRelocationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val secret = "d4".repeat(32)

    /** [n] aufeinanderfolgende freie Ports (Tests dürfen die echten 47920..47949 nicht anfassen). */
    private fun freeRange(n: Int): IntRange {
        var base = 41000 + (System.nanoTime() % 4000).toInt()
        while (true) {
            val r = base until base + n
            if (r.all { SecureCloneStore.portFree(it) }) return r
            base += n
        }
    }

    private fun mother(scan: IntRange, port: Int = 0): Claudia {
        val cfg = Config(tmp.newFolder())
        return Claudia(cfg, JdkHttp(), mcpPort = port, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock.NONE,
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, cloneScanPorts = scan, peerIntervalMs = 3_600_000)
            .also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    /** Abgesicherter Klon (eincompilierter Schlüssel) auf [port] mit Ausweichen wie `--port`. */
    private fun clone(port: Int, strict: Boolean = false, key: String = secret): Claudia =
        Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = port, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = SecureLock(key),
            discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, fixedPort = true, strictPort = strict, gui = false)
            .also { apps += it }

    private fun register(m: Claudia, port: Int, local: Boolean = true) {
        m.secureClones.add(SecureClone("probe", secret, 0, "amd64", port, remotePort = port, local = local))
        m.remotes.add(RemoteInstance("127.0.0.1", port, secret, "claudia-clone-probe (lokal)"))
    }

    @Test fun portRangesAreSeparated() {
        assertEquals(47920, McpServer.DEFAULT_PORT)
        assertEquals((47920..47929).toList(), McpServer.candidates(47920))                       // Mutter & Schwestern
        assertEquals(47930, SecureCloneStore.FIRST_DIRECT_PORT)                                     // lokale Klone
        assertEquals((47930..47949).toList(), McpServer.candidates(47930, explicit = true))         // --port 47930 → bis 47949
        assertEquals(listOf(47930), McpServer.candidates(47930, explicit = true, strict = true))    // --strict-port
        assertEquals(47920..47949, CLONE_SCAN_PORTS)
        // lokaler Klon bekommt nie einen Mutter-Port, auch wenn alles frei ist
        val store = SecureCloneStore(File(tmp.newFolder(), "s.json"))
        assertEquals(47930, store.nextDirectPort(setOf(47920), free = { true }))
        assertEquals(47932, store.nextDirectPort(setOf(47930), free = { it != 47931 }))
        // Kommandozeile
        assertEquals(Headless.Options(port = 47930, fixedPort = true, daemon = true), Headless.parse(arrayOf("--port", "47930", "--daemon"), implicit = true))
        assertTrue(Headless.parse(arrayOf("--headless", "--port", "47930", "--strict-port"))!!.strictPort)
        assertTrue(Banner.help().contains("--strict-port"))
    }

    @Test fun busyPortFallsBackToNextFreeEvenWithExplicitPortAndDaemon() {
        val r = freeRange(4)
        ServerSocket(r.first, 1, InetAddress.getLoopbackAddress()).use {
            val c = clone(r.first)
            assertTrue(c.startServer()); assertEquals(r.first + 1, c.server.actualPort)
            // zweiter Klon auf demselben Wunschport → wieder ein Port weiter
            val c2 = clone(r.first)
            assertTrue(c2.startServer()); assertEquals(r.first + 2, c2.server.actualPort)
            // nur --strict-port bricht ab
            val strict = clone(r.first, strict = true)
            assertFalse(strict.startServer()); assertFalse(strict.server.running)
        }
    }

    @Test fun motherFindsMovedLocalCloneAndUpdatesSecureClonesJson() {
        val r = freeRange(8)
        val m = mother(r); assertTrue(m.isMother)
        val c = clone(r.first + 5); assertTrue(c.startServer())
        register(m, r.first + 2)                                   // eingetragen auf 2, läuft aber auf 5
        val moved = runBlocking { m.reconnectClones() }
        assertEquals(listOf(r.first + 5), moved.map { it.port })
        assertEquals("http://127.0.0.1:${r.first + 5}/mcp", m.remotes.list.value.single().url)
        assertEquals(r.first + 5, m.secureClones.list.value.single().localPort)
        assertTrue(File(m.config.dir, "secure_clones.json").readText().contains("\"local_port\": ${r.first + 5}"))
        assertEquals(m.remotes.list.value.single().url, m.secureClones.list.value.single().url)
        assertTrue("verbunden", m.peers.peers.value.any { it.url == "http://127.0.0.1:${r.first + 5}/mcp" })
        assertTrue(m.history.events.value.any { "läuft jetzt auf Port ${r.first + 5}" in it.text })
        // erreichbar → nichts zu tun
        assertTrue(runBlocking { m.reconnectClones() }.isEmpty())
    }

    @Test fun motherAnsweringOnTheClonePortDoesNotCount() {
        val r = freeRange(6)
        val m = mother(r, port = r.first).also { assertTrue(it.startServer()) }
        assertEquals(r.first, m.server.actualPort)
        val c = clone(r.first + 3); assertTrue(c.startServer())
        register(m, r.first)                                       // Eintrag zeigt auf Mutter selbst
        assertFalse(m.probeClone(r.first, secret))
        assertEquals(r.first + 3, runBlocking { m.reconnectClones() }.single().port)
    }

    @Test fun checkButtonRelocatesAndUnknownCloneStaysUnchanged() {
        val r = freeRange(6)
        val m = mother(r)
        val c = clone(r.first + 4); assertTrue(c.startServer())
        register(m, r.first + 1)
        val entry = CloneList.of(m.peers.peers.value, m.remotes.list.value, m.secureClones.list.value).single()
        val p = runBlocking { m.checkClone(entry) }.getOrThrow()
        assertEquals("http://127.0.0.1:${r.first + 4}/mcp", p.url)
        assertEquals(r.first + 4, m.secureClones.list.value.single().localPort)
        // Klon mit anderem Schlüssel: wird nicht „gefunden“, Eintrag bleibt
        val m2 = mother(r)
        m2.remotes.add(RemoteInstance("127.0.0.1", r.first + 1, "e5".repeat(32), "fremd"))
        assertNull(runBlocking { m2.relocateClone(m2.remotes.list.value.single()) })
        assertEquals(r.first + 1, m2.remotes.list.value.single().port)
    }

    @Test fun portScanDoesNotLockOutOtherInstances() {
        val r = freeRange(2)
        val m = mother(r)
        val c = clone(r.first); assertTrue(c.startServer())
        repeat(McpServer.MAX_FAILURES + 5) { assertFalse(m.probeClone(r.first, "f6".repeat(32))) }
        assertTrue("Klon nach Port-Suche weiter erreichbar", m.probeClone(r.first, secret))
    }
    @Test fun startAndStopScriptsInTheClonePackage() {
        val sh = listOf("/bin/sh", "/usr/bin/sh").firstOrNull { File(it).canExecute() }
        org.junit.Assume.assumeTrue(sh != null && (File("/usr/bin/pgrep").canExecute() || File("/bin/pgrep").canExecute()))
        fun render(t: String) = File("packaging/clone/$t").readText().replace("@PKG@", "claudia-clone-probe").replace("@NAME@", "probe").replace("@PORT@", "47930")
        val dir = File(tmp.newFolder(), "claudia-clone-probe").apply { mkdirs() }
        File(dir, "bin").mkdirs(); File(dir, "lib").mkdirs()
        val start = File(dir, "start.sh").apply { writeText(render("start.sh.in")); setExecutable(true) }
        val stop = File(dir, "stop.sh").apply { writeText(render("stop.sh.in")); setExecutable(true) }
        listOf(start, stop).forEach { assertEquals(it.name, 0, ProcessBuilder(sh, "-n", it.path).start().waitFor()) }
        // start.sh muss den Starter mit Klon-Port starten (zusätzliche Optionen werden durchgereicht).
        val argsFile = File(tmp.root, "args.txt")
        File(dir, "bin/claudia-clone-probe").apply { writeText("#!/bin/sh\necho \"$@\" > ${argsFile.path}\n"); setExecutable(true) }
        assertEquals(0, ProcessBuilder(start.path, "--strict-port").start().waitFor())
        assertEquals("--port 47930 --daemon --strict-port", argsFile.readText().trim())
        // stop.sh beendet genau den Prozess, der aus diesem Ordner läuft (Erkennung über <ordner>/lib/)
        val proc = ProcessBuilder(sh, "-c", "sleep 60", File(dir.canonicalFile, "lib/claudia.jar").path).start()
        Thread.sleep(300)
        val out = ProcessBuilder(stop.path).redirectErrorStream(true).start().let { it.waitFor(); it.inputStream.bufferedReader().readText() }
        assertTrue(out, proc.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)); assertTrue(out, out.contains("beendet"))
        assertTrue(ProcessBuilder(stop.path).start().let { it.waitFor(); it.inputStream.bufferedReader().readText() }.contains("läuft nicht"))
        // Gradle legt beide ausführbar ins .tar.gz
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("include(\"install-service.sh\", \"uninstall-service.sh\", \"start.sh\", \"stop.sh\")") && gradle.contains("\"start.sh\", \"stop.sh\").forEach"))
    }
}
