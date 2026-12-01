package app.claudia

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpClient
import app.claudia.peer.CloneAdmin
import app.claudia.peer.CloneAdminTool
import app.claudia.peer.CloneEntry
import app.claudia.peer.CloneList
import app.claudia.peer.Peer
import app.claudia.peer.PeerKind
import app.claudia.peer.RemoteInstance
import app.claudia.peer.STATUS_READY
import app.claudia.peer.SecureClone
import app.claudia.peer.SecureCloneStore
import app.claudia.tools.ConfirmationGate
import app.claudia.ui.CLONE_DELETE
import app.claudia.ui.CLONE_ADMIN
import app.claudia.ui.ADMIN_BAR
import app.claudia.ui.ADMIN_TAB
import app.claudia.ui.ADMIN_LAYER
import app.claudia.ui.ADMIN_CONFIRM
import app.claudia.ui.CONTROL_REVOKE
import app.claudia.ui.TERMINAL_TOGGLE
import app.claudia.ui.TERMINAL_INPUT
import app.claudia.ui.TERMINAL_RUN
import app.claudia.ui.CLONE_DELETE_CONFIRM
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Einheitliche Klon-Liste, Bearer-Connect abgesicherter Klone und Fern-Administration (clone_status/_exec/_shutdown). */
class CloneAdminTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val secret = "5e".repeat(32)
    private val hour = 3_600_000L

    private fun claudia(lock: SecureLock = SecureLock.NONE, cfg: Config = Config(tmp.newFolder())): Claudia {
        val home = tmp.newFolder()
        return Claudia(cfg, JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = lock).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    /** Laufender abgesicherter Klon (eincompilierter Schlüssel) + steuernde CLAUDiA, in der er als gebauter Klon eingetragen ist. */
    private fun pair(expiresAt: Long = System.currentTimeMillis() + 2 * hour, key: String = secret): Pair<Claudia, Claudia> {
        val clone = claudia(SecureLock(secret, expiresAt, stealth = true))
        assertTrue(clone.startServer())
        val ctrl = claudia()
        val sc = SecureClone("probe", key, expiresAt, "amd64", clone.server.actualPort)
        ctrl.secureClones.add(sc)
        ctrl.remotes.add(RemoteInstance("127.0.0.1", sc.localPort, key, "${sc.pkg} (SSH-Tunnel)"))
        return clone to ctrl
    }

    // ------------------------------------------------------------------ einheitliche Liste

    @Test fun unifiedListShowsEveryCloneOnceAndDeleteRemovesEverywhere() {
        val ctrl = claudia()
        val now = System.currentTimeMillis()
        val sc = SecureClone("hetzner-1", secret, now + 3 * 24 * hour + 5 * hour, "amd64", 47950)
        ctrl.secureClones.add(sc); ctrl.remotes.add(RemoteInstance("127.0.0.1", 47950, secret, "${sc.pkg} (SSH-Tunnel)"))
        ctrl.addRemote(RemoteInstance.of("10.0.0.7", 47920, "r".repeat(32), "nas"))
        val orphan = SecureClone("alt", "a".repeat(64), 0, "arm64", 47951)
        ctrl.secureClones.add(orphan)                                                          // ohne Remote-Eintrag (z. B. aus Vorversion)
        val lan = Peer("c0ffee1", 47920, "qwen", "/srv", STATUS_READY, "0.2", now, url = "http://192.168.1.9:47920/mcp", kind = PeerKind.LAN)
        val tunnelPeer = Peer("cabc123", 47920, null, "/srv", STATUS_READY, "0.2", now, url = sc.url, kind = PeerKind.SECURE)
        val list = CloneList.of(listOf(lan, tunnelPeer), ctrl.remotes.list.value, ctrl.secureClones.list.value)
        assertEquals(listOf("claudia-clone-hetzner-1", "nas", "claudia-clone-alt", "c0ffee1"), list.map { it.name })   // jeder genau einmal
        val (secure, remote, old, lanE) = list
        assertEquals(PeerKind.SECURE, secure.kind); assertTrue(secure.connected); assertTrue(secure.badge(now).startsWith("Abgesichert · Restzeit 3 T 5 h"))
        assertEquals("Remote", remote.badge()); assertEquals("LAN", lanE.badge()); assertFalse(lanE.deletable)
        assertEquals("Abgesichert · unbegrenzt", old.badge()); assertEquals("Abgesichert · abgelaufen", secure.copy(secure = sc.copy(expiresAt = now - 1)).badge(now))
        // ein ✕ löscht überall: Remote-Eintrag, secure_clones.json, Liste
        ctrl.deleteClone(secure)
        assertTrue(ctrl.remotes.list.value.none { it.url == sc.url })
        assertTrue(ctrl.secureClones.list.value.none { it.name == "hetzner-1" })
        assertTrue(SecureCloneStore(File(ctrl.config.dir, "secure_clones.json")).list.value.none { it.name == "hetzner-1" })
        ctrl.deleteClone(old); ctrl.deleteClone(remote)
        assertTrue(ctrl.secureClones.list.value.isEmpty()); assertTrue(ctrl.remotes.list.value.isEmpty())
        assertTrue(CloneList.of(emptyList(), ctrl.remotes.list.value, ctrl.secureClones.list.value).isEmpty())
    }

    // ------------------------------------------------------------------ Bearer-Connect

    @Test fun securedCloneConnectsDirectlyWithBearerAndIsUsable() {
        val (clone, ctrl) = pair()
        // Tarnkappe: kein claudia_hello, aber die Admin-Werkzeuge
        val tools = McpClient(JdkHttp(), "t", clone.server.url) { secret }.listTools().map { it.name }
        assertFalse("claudia_hello" in tools); assertTrue(tools.containsAll(CloneAdmin.TOOLS + "delegate_task"))
        val peers = runBlocking { ctrl.peers.refresh() }
        val p = peers.single()
        assertEquals(PeerKind.SECURE, p.kind); assertEquals(clone.instances.selfId, p.id)
        assertEquals("http://127.0.0.1:${clone.server.actualPort}/mcp", p.url); assertEquals("claudia-clone-probe (SSH-Tunnel)", p.label)
        assertTrue(p.expiresAt > System.currentTimeMillis())
        assertTrue(CloneList.of(peers, ctrl.remotes.list.value, ctrl.secureClones.list.value).single().connected)
        // nutzbar: Aufrufe per ID (delegate_task/Admin gehen denselben Weg)
        assertEquals(clone.instances.selfId, runBlocking { ctrl.cloneStatus(p.id) }.getString("instance_id"))
        // falscher Schlüssel → nicht verbunden
        val (_, other) = pair(key = "77".repeat(32))
        assertTrue(runBlocking { other.peers.refresh() }.isEmpty())
        // manueller Remote-Klon ohne claudia_hello (z. B. abgesicherter Klon direkt eingetragen) → ebenfalls direkt verbunden
        val manual = claudia(); manual.addRemote(RemoteInstance.of("127.0.0.1", clone.server.actualPort, secret, "direkt"))
        assertEquals(PeerKind.REMOTE, runBlocking { manual.peers.refresh() }.single().kind)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun connectedSecuredCloneIsGreenInCockpitAndAdminButtonsWork() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val (clone, ctrl) = pair()
        val down = CountDownLatch(1); clone.onRemoteShutdown = { down.countDown() }
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithText("claudia-clone-probe").assertExists()                                       // Cockpit rechts (Name ganz)
        onNodeWithText("Abgesichert · verbunden", substring = true).assertExists()
        ctrl.openSettings(SettingsPage.CLONES); waitForIdle()
        val name = "claudia-clone-probe"
        onNodeWithText("  verbunden", substring = true).assertExists()                            // grün verbunden in der Klon-Liste
        onNodeWithContentDescription(CLONE_ADMIN + name).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        // Tab 1: System & Ressourcen (live) mit Balken
        waitUntil(5000) { runCatching { onNodeWithText("Hostname").assertExists(); true }.getOrDefault(false) }
        onNodeWithText("OS / Kernel").assertExists(); onNodeWithText("LAUSCHENDE PORTS (ss -tlnp)").assertExists()
        listOf("CPU-Last", "RAM", "Festplatte").forEach { onNodeWithContentDescription(ADMIN_BAR + it, substring = true).assertExists() }
        // Tab 4: Restlaufzeit, Experten-Terminal, Widerruf
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick(); waitForIdle()
        waitUntil(5000) { runCatching { onNodeWithText("1 h 59 min (bis ", substring = true).assertExists(); true }.getOrDefault(false) }
        onNodeWithContentDescription(TERMINAL_TOGGLE).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(TERMINAL_INPUT).performTextInput("printf 'antwort-%s' 42")
        onNodeWithContentDescription(TERMINAL_RUN).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(5000) { runCatching { onNodeWithText("antwort-42", substring = true).assertExists(); true }.getOrDefault(false) }
        onNodeWithText("Exit-Code 0", substring = true).assertExists()
        onNodeWithContentDescription(CONTROL_REVOKE).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithText("Klon ‚$name‘ sofort beenden?", substring = true).assertExists()             // erst bestätigen
        assertEquals(1L, down.count)
        onNodeWithContentDescription(ADMIN_CONFIRM).performClick()
        assertTrue("Klon beendet sich", down.await(5, TimeUnit.SECONDS))
        waitUntil(5000) { ctrl.secureClones.list.value.isEmpty() }                                // Widerruf löscht Schlüssel & Eintrag
        waitForIdle()
        onNodeWithContentDescription(ADMIN_LAYER).assertDoesNotExist()
        assertTrue(ctrl.secureClones.list.value.isEmpty() && ctrl.remotes.list.value.isEmpty() && ctrl.peers.peers.value.isEmpty())
    }

    // ------------------------------------------------------------------ clone_status / clone_exec / clone_shutdown

    private fun call(c: Claudia, tool: String, args: JSONObject = JSONObject()): Pair<JSONObject, Boolean> {
        val (text, err) = McpClient(JdkHttp(), "t", c.server.url) { c.lock.secret ?: c.config.mcpToken }.callTool(tool, args)
        return runCatching { JSONObject(text) }.getOrElse { JSONObject().put("error", text) } to err
    }

    @Test fun cloneStatusReportsServerFacts() {
        val (clone, _) = pair(expiresAt = System.currentTimeMillis() + 5 * hour + 60_000)
        val (s, err) = call(clone, CloneAdmin.STATUS)
        assertFalse(err)
        listOf("hostname", "os", "uptime", "cpu_load", "cpus", "mem_free_bytes", "mem_total_bytes", "disk_free_bytes", "workspace", "port", "remaining", "instance_id")
            .forEach { assertTrue(it, s.has(it)) }
        assertEquals(clone.server.actualPort, s.getInt("port")); assertEquals(clone.workspace.value.path, s.getString("workspace"))
        assertTrue(s.getBoolean("secured")); assertTrue(s.getString("remaining"), s.getString("remaining").startsWith("5 h"))
        assertTrue(s.getLong("mem_total_bytes") > 0 && s.getLong("disk_total_bytes") > 0)
        // ohne Ablauf: unbegrenzt, ohne remaining_ms
        val free = claudia(SecureLock(secret)); free.startServer()
        call(free, CloneAdmin.STATUS).first.let { assertEquals("unbegrenzt", it.getString("remaining")); assertFalse(it.has("remaining_ms")) }
        assertEquals("2 h 05 min", CloneAdmin.duration(2 * hour + 5 * 60_000)); assertEquals("12 min", CloneAdmin.duration(12 * 60_000))
    }

    @Test fun cloneExecRunsCommandsDirectlyWithTheKey() {
        val (clone, _) = pair()
        val (r, err) = call(clone, CloneAdmin.EXEC, JSONObject().put("command", "echo hi; echo fehler >&2; exit 3"))
        assertFalse(err)
        assertEquals(3, r.getInt("exitCode")); assertEquals("hi\n", r.getString("stdout")); assertEquals("fehler\n", r.getString("stderr")); assertFalse(r.getBoolean("timed_out"))
        val wd = tmp.newFolder("ziel")
        assertEquals(wd.canonicalPath, call(clone, CloneAdmin.EXEC, JSONObject().put("command", "pwd -P").put("workdir", wd.path)).first.getString("stdout").trim())
        val slow = call(clone, CloneAdmin.EXEC, JSONObject().put("command", "sleep 10").put("timeout_seconds", 1)).first
        assertTrue(slow.getBoolean("timed_out")); assertEquals(-1, slow.getInt("exitCode"))
        assertTrue(call(clone, CloneAdmin.EXEC, JSONObject().put("command", " ")).second)
        // ohne gültigen Schlüssel kein Zugriff
        try { McpClient(JdkHttp(), "t", clone.server.url) { "11".repeat(32) }.callTool(CloneAdmin.EXEC, JSONObject().put("command", "id")); fail() }
        catch (e: McpClient.McpError) { assertTrue(e.unauthorized) }
    }

    @Test fun normalClaudiaAsksTheHumanBeforeRemoteExecOrShutdown() {
        val c = claudia(); assertTrue(c.startServer())
        var asked = 0; var allow = false
        c.gate = ConfirmationGate { asked++; allow }
        val down = CountDownLatch(1); c.onRemoteShutdown = { down.countDown() }
        val denied = call(c, CloneAdmin.EXEC, JSONObject().put("command", "echo nein"))
        assertTrue(denied.second); assertTrue(denied.first.toString().contains("abgelehnt"))
        assertTrue(call(c, CloneAdmin.SHUTDOWN).second); assertEquals(1L, down.count)
        allow = true
        assertEquals("ja\n", call(c, CloneAdmin.EXEC, JSONObject().put("command", "echo ja")).first.getString("stdout"))
        assertEquals(3, asked)
        assertFalse(call(c, CloneAdmin.STATUS).second)                                           // Status ohne Rückfrage
        assertEquals(3, asked)
    }

    @Test fun cloneShutdownEndsTheCloneAndDropsItFromTheList() {
        val (clone, ctrl) = pair()
        val down = CountDownLatch(1); clone.onRemoteShutdown = { down.countDown() }
        val id = runBlocking { ctrl.peers.refresh() }.single().id
        val r = runBlocking { ctrl.cloneShutdown(id) }
        assertTrue(r.getBoolean("shutting_down"))
        assertTrue(down.await(5, TimeUnit.SECONDS))
        assertTrue(ctrl.peers.peers.value.isEmpty())
        assertEquals(1, ctrl.secureClones.list.value.size)                                       // beenden ≠ löschen
        assertTrue(ctrl.history.events.value.any { it.text.startsWith("Klon $id aus der Ferne beendet") })
    }

    @Test fun llmToolAsksForExecAndShutdownButNotStatus() {
        val (_, ctrl) = pair()
        val tool = ctrl.tools["clone_admin"] as CloneAdminTool
        assertNull(tool.confirmation(JSONObject().put("instance", "x").put("action", "status")))
        assertNotNull(tool.confirmation(JSONObject().put("instance", "x").put("action", "exec").put("command", "rm -rf /tmp/x"))!!.critical)
        assertTrue(tool.confirmation(JSONObject().put("instance", "x").put("action", "shutdown"))!!.critical)
        val id = runBlocking { ctrl.peers.refresh() }.single().id
        val out = runBlocking { tool.run(JSONObject().put("instance", id).put("action", "exec").put("command", "echo werkzeug")) }
        assertFalse(out.isError); assertTrue(out.text.contains("werkzeug"))
        assertTrue(runBlocking { tool.run(JSONObject().put("instance", id).put("action", "status")) }.text.contains("hostname"))
    }
}
