package app.claudia

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpClient
import app.claudia.peer.AdminShell
import app.claudia.peer.CloneAdmin
import app.claudia.peer.CloneList
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.peer.ServerAdmin
import app.claudia.peer.ShellOut
import app.claudia.tools.ConfirmationGate
import app.claudia.ui.ADMIN_CANCEL
import app.claudia.ui.ADMIN_CONFIRM
import app.claudia.ui.ADMIN_TAB
import app.claudia.ui.CONFIG_EDITOR
import app.claudia.ui.CONFIG_EDITOR_TEXT
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.EDITOR_SAVE
import app.claudia.ui.LOGS_LOAD
import app.claudia.ui.LOGS_TEXT
import app.claudia.ui.LOGS_UNIT
import app.claudia.ui.REMOTE_OPEN
import app.claudia.ui.REMOTE_PATH
import app.claudia.ui.SERVICE_ACTION
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Server-Administration: clone_services, clone_logs, clone_read_file, clone_write_file, clone_control und das Admin-Overlay. */
class AdminEndpointsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val secret = "ad".repeat(32)

    private val units = """
        cron.service            loaded active   running Regular background program processing daemon
        nginx.service           loaded active   running A high performance web server
        ssh.service             loaded active   running OpenBSD Secure Shell server
        ● postgresql.service    loaded failed   failed  PostgreSQL RDBMS
        claudia-clone-x.service loaded active   running CLAUDiA abgesicherter Headless-Klon (x)
        getty@tty1.service      loaded active   running Getty on tty1
        apt-daily.service       loaded inactive dead    Daily apt download activities
    """.trimIndent()
    private val ps = """
            PID USER     %CPU %MEM   RSS COMMAND
           1234 www-data 12.5  1.2 52000 nginx
            987 postgres  3.0  8.4 350000 postgres
              1 root      0.1  0.2  9000 systemd
    """.trimIndent()
    private val ss = """
        LISTEN 0      511          0.0.0.0:80        0.0.0.0:*    users:(("nginx",pid=1234,fd=6))
        LISTEN 0      128          0.0.0.0:22        0.0.0.0:*
        LISTEN 0      50     [::ffff:127.0.0.1]:47920        *:*    users:(("java",pid=55,fd=46))
    """.trimIndent()

    /** Unechte Shell: systemctl/ps/ss/journalctl/sudo mit festen Antworten; alle Aufrufe werden mitgeschrieben. */
    private class FakeShell(val units: String, val ps: String, val ss: String, var systemctlOk: Boolean = true, var sudo: Boolean = false) : AdminShell {
        val calls = CopyOnWriteArrayList<List<String>>()
        override fun run(cmd: List<String>, timeoutS: Long): ShellOut {
            calls += cmd
            return when {
                cmd.take(2) == listOf("systemctl", "list-units") -> ShellOut(0, units)
                cmd.take(2) == listOf("systemctl", "is-active") -> ShellOut(0, if (systemctlOk || sudo) "inactive\n" else "active\n")
                cmd.first() == "systemctl" -> if (systemctlOk) ShellOut(0, "") else ShellOut(1, "", "Interactive authentication required.")
                cmd.take(3) == listOf("sudo", "-n", "true") -> ShellOut(if (sudo) 0 else 1, "")
                cmd.take(2) == listOf("sudo", "-n") -> ShellOut(0, "")
                cmd.first() == "ps" -> ShellOut(0, ps)
                cmd.first() == "ss" -> ShellOut(0, ss)
                cmd.first() == "journalctl" -> ShellOut(0, (1..5).joinToString("\n") { "2026-12-01T10:0$it nginx[1]: Zeile $it" + if (it == 3) " ERROR kaputt" else "" } + "\n")
                else -> ShellOut(127, "", "unbekannt")
            }
        }
    }

    private fun claudia(lock: SecureLock = SecureLock.NONE): Claudia {
        val home = tmp.newFolder()
        return Claudia(Config(tmp.newFolder()), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = lock).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    private fun clone(shell: FakeShell = FakeShell(units, ps, ss)): Claudia = claudia(SecureLock(secret, stealth = true)).also { it.adminShell = shell; assertTrue(it.startServer()) }

    private fun call(c: Claudia, tool: String, args: JSONObject = JSONObject()): Pair<JSONObject, Boolean> {
        val (text, err) = McpClient(JdkHttp(), "t", c.server.url) { c.lock.secret ?: c.config.mcpToken }.callTool(tool, args)
        return runCatching { JSONObject(text) }.getOrElse { JSONObject().put("error", text) } to err
    }

    private fun names(o: JSONObject, key: String) = o.getJSONArray(key).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    // ------------------------------------------------------------------ clone_services

    @Test fun servicesListImportantUnitsTopProcessesAndActions() {
        val sh = FakeShell(units, ps, ss); val c = clone(sh)
        val (r, err) = call(c, CloneAdmin.SERVICES)
        assertFalse(err)
        val svc = names(r, "services")
        assertEquals(listOf("cron.service", "nginx.service", "ssh.service", "postgresql.service", "claudia-clone-x.service"), svc.map { it.getString("unit") })
        assertEquals("failed", svc.first { it.getString("unit") == "postgresql.service" }.getString("active"))
        assertEquals(7, names(call(c, CloneAdmin.SERVICES, JSONObject().put("all", true)).first, "services").size)
        val top = names(r, "processes_cpu").first()
        assertEquals(1234L, top.getLong("pid")); assertEquals("nginx", top.getString("command")); assertEquals(12.5, top.getDouble("cpu"), 0.01)
        assertTrue(sh.calls.any { it.first() == "ps" && "--sort=-rss" in it })
        // Stopp → systemctl stop nginx.service, Status danach
        val stop = call(c, CloneAdmin.SERVICES, JSONObject().put("action", "stop").put("unit", "nginx")).first
        assertTrue(stop.getBoolean("ok")); assertEquals("nginx.service", stop.getString("unit")); assertEquals("inactive", stop.getString("active"))
        assertTrue(listOf("systemctl", "stop", "nginx.service") in sh.calls)
        // ohne Rechte: Fehler mit Hinweis; mit sudo -n: zweiter Versuch über sudo
        sh.systemctlOk = false
        val denied = call(c, CloneAdmin.SERVICES, JSONObject().put("action", "restart").put("unit", "nginx.service")).first
        assertFalse(denied.getBoolean("ok")); assertTrue(denied.getString("hint").contains("sudoers"))
        sh.sudo = true
        val viaSudo = call(c, CloneAdmin.SERVICES, JSONObject().put("action", "restart").put("unit", "nginx.service")).first
        assertTrue(viaSudo.getBoolean("ok")); assertEquals("sudo -n systemctl", viaSudo.getString("via"))
        // ungültige Namen und Aktionen
        listOf("rm -rf /", "-x", "a;b", "").forEach { u -> assertTrue(u, call(c, CloneAdmin.SERVICES, JSONObject().put("action", "stop").put("unit", u)).second) }
        assertTrue(call(c, CloneAdmin.SERVICES, JSONObject().put("action", "mask").put("unit", "nginx")).second)
        // Ports in clone_status
        val ports = names(call(c, CloneAdmin.STATUS).first, "ports")
        assertEquals(listOf(22, 80, 47920), ports.map { it.getInt("port") }); assertEquals("nginx", ports.first { it.getInt("port") == 80 }.getString("process"))
    }

    // ------------------------------------------------------------------ clone_logs

    @Test fun logsFromJournalOrFileWithFilter() {
        val sh = FakeShell(units, ps, ss); val c = clone(sh)
        val r = call(c, CloneAdmin.LOGS, JSONObject().put("unit", "nginx").put("lines", 50).put("priority", "err")).first
        assertEquals("journal:nginx.service", r.getString("source")); assertEquals(5, r.getInt("count"))
        assertEquals(listOf("journalctl", "--no-pager", "-o", "short-iso", "-n", "50", "-u", "nginx.service", "-p", "err"), sh.calls.last { it.first() == "journalctl" })
        assertEquals(1, call(c, CloneAdmin.LOGS, JSONObject().put("grep", "error")).first.getInt("count"))
        call(c, CloneAdmin.LOGS, JSONObject().put("lines", 99999))                                  // höchstens 2000 Zeilen
        assertEquals("2000", sh.calls.last { it.first() == "journalctl" }.let { it[it.indexOf("-n") + 1] })
        assertTrue(call(c, CloneAdmin.LOGS, JSONObject().put("priority", "laut")).second)
        val log = File(tmp.root, "app.log").apply { writeText((1..300).joinToString("\n") { "eintrag $it" } + "\n") }
        val f = call(c, CloneAdmin.LOGS, JSONObject().put("file", log.path).put("lines", 3)).first
        assertEquals("file:${log.path}", f.getString("source")); assertEquals("eintrag 298\neintrag 299\neintrag 300", f.getString("text"))
        assertTrue(call(c, CloneAdmin.LOGS, JSONObject().put("file", "/gibt/es/nicht.log")).second)
    }

    // ------------------------------------------------------------------ clone_read_file / clone_write_file

    @Test fun readAndWriteFilesSafely() {
        val c = clone()
        val f = File(tmp.newFolder("etc"), "app.conf").apply { writeText("port=80\n") }
        Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-r-----"))
        val r = call(c, CloneAdmin.READ_FILE, JSONObject().put("path", f.path)).first
        assertEquals("port=80\n", r.getString("text")); assertTrue(r.getBoolean("writable")); val mod = r.getLong("modified_ms")
        Thread.sleep(20)
        val w = call(c, CloneAdmin.WRITE_FILE, JSONObject().put("path", f.path).put("text", "port=8080\n").put("expected_modified_ms", mod).put("backup", true))
        assertFalse(w.first.toString(), w.second)
        assertEquals("port=8080\n", f.readText()); assertEquals("port=80\n", File(f.parentFile, "app.conf.bak").readText())
        assertEquals("rw-r-----", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))     // Rechte bleiben
        assertTrue(f.parentFile.listFiles()!!.none { it.name.endsWith(".claudia") })                          // keine Reste
        // fremde Änderung dazwischen → abgelehnt, Datei unverändert
        val conflict = call(c, CloneAdmin.WRITE_FILE, JSONObject().put("path", f.path).put("text", "x").put("expected_modified_ms", mod))
        assertTrue(conflict.second); assertTrue(conflict.first.toString().contains("inzwischen")); assertEquals("port=8080\n", f.readText())
        // neue Datei, Binärdatei, zu groß, fehlende Rechte
        val neu = File(f.parentFile, "neu.txt")
        assertFalse(call(c, CloneAdmin.WRITE_FILE, JSONObject().put("path", neu.path).put("text", "hallo")).second); assertEquals("hallo", neu.readText())
        val bin = File(tmp.root, "x.bin").apply { writeBytes(byteArrayOf(1, 0, 2)) }
        assertTrue(call(c, CloneAdmin.READ_FILE, JSONObject().put("path", bin.path)).first.toString().contains("Binärdatei"))
        val big = File(tmp.root, "big.txt").apply { writeText("a".repeat(1_000_001)) }
        assertTrue(call(c, CloneAdmin.READ_FILE, JSONObject().put("path", big.path)).second)
        val ro = tmp.newFolder("ro"); val roFile = File(ro, "fest.conf").apply { writeText("x") }
        roFile.setWritable(false)
        assertTrue(call(c, CloneAdmin.WRITE_FILE, JSONObject().put("path", roFile.path).put("text", "y")).first.toString().contains("Schreibrechte"))
        assertTrue(call(c, CloneAdmin.READ_FILE, JSONObject().put("path", "/gibt/es/nicht")).second)
        assertTrue(call(c, CloneAdmin.WRITE_FILE, JSONObject().put("path", "/gibt/es/nicht/x").put("text", "y")).second)
    }

    @Test fun normalClaudiaAsksBeforeEveryServerAdminAction() {
        val c = claudia(); c.adminShell = FakeShell(units, ps, ss); assertTrue(c.startServer())
        var asked = mutableListOf<String>()
        c.gate = ConfirmationGate { asked += it.tool; false }
        val f = File(tmp.root, "a.txt").apply { writeText("a") }
        listOf(CloneAdmin.SERVICES to JSONObject(), CloneAdmin.LOGS to JSONObject(), CloneAdmin.READ_FILE to JSONObject().put("path", f.path),
            CloneAdmin.WRITE_FILE to JSONObject().put("path", f.path).put("text", "b"), CloneAdmin.CONTROL to JSONObject().put("action", "restart"))
            .forEach { (t, a) -> assertTrue(t, call(c, t, a).second) }
        assertEquals(listOf("clone_services", "clone_logs", "clone_read_file", "clone_write_file", "clone_control"), asked)
        assertEquals("a", f.readText())
    }

    /** `--headless`: alle Admin-Werkzeuge der Tabs 2–4 ohne GUI-Rückfrage; Shell, Schreiben, Neustart, Abschalten bleiben gesperrt. */
    @Test fun headlessInstanceAllowsAdminToolsWithoutGuiConfirmation() {
        val tags = app.claudia.core.HttpResult(200, """{"models":[{"name":"qwen2.5-coder:7b"},{"name":"llama3.2:3b"}]}""")
        fun headless(cfg: Config = Config(tmp.newFolder())): Pair<Claudia, FakeShell> {
            val home = tmp.newFolder(); val sh = FakeShell(units, ps, ss)
            val c = Claudia(cfg, JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), gui = false,
                discovery = { LlmDiscovery(FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to tags)), home, env = emptyMap()) })
                .also { apps += it; it.setWorkspace(tmp.newFolder()); it.adminShell = sh; kotlinx.coroutines.runBlocking { it.discoverModels() }; assertTrue(it.startServer()) }
            c.gate = Headless.denyGate(c)                                    // wie im echten Headless-Start: kein Mensch da
            return c to sh
        }
        val (c, sh) = headless()
        val f = File(tmp.root, "h.txt").apply { writeText("hallo") }
        val other = c.models.value.first { it.key != c.model.value?.key }
        val calls = listOf(
            CloneAdmin.STATUS to JSONObject(),                                                             // Systeminfo
            CloneAdmin.SERVICES to JSONObject(),                                                           // Dienste-Liste
            CloneAdmin.SERVICES to JSONObject().put("action", "restart").put("unit", "nginx"),             // Dienst-Aktion
            CloneAdmin.LOGS to JSONObject(),
            CloneAdmin.READ_FILE to JSONObject().put("path", f.path),
            CloneAdmin.GET_MODELS to JSONObject(),
            CloneAdmin.SET_MODEL to JSONObject().put("model", other.key),
            CloneAdmin.PROVIDER_STATUS to JSONObject(),
            CloneAdmin.SET_PROVIDER_KEY to JSONObject().put("providerId", "groq").put("key", "gsk_" + "x".repeat(40)),
            CloneAdmin.DELETE_PROVIDER_KEY to JSONObject().put("providerId", "groq"),
            CloneAdmin.REFRESH_MODELS to JSONObject())
        calls.forEach { (t, a) ->
            val (r, err) = call(c, t, a)
            assertFalse("$t: $r", r.toString().contains("keine Freigabe"))
            assertFalse("$t: $r", err)
        }
        assertEquals(other.key, c.model.value?.key)
        assertTrue("Dienst-Aktion lief über die Shell", sh.calls.any { it.contains("restart") && it.any { a -> a.startsWith("nginx") } })
        assertFalse("keine Ablehnung im Verlauf", c.history.events.value.any { it.text.contains("abgelehnt") })
        assertTrue(c.history.events.value.any { it.text.contains("freigegeben (Admin-Werkzeug)") })
        // weiterhin gesperrt: Shell-Befehl, Datei schreiben, Neustart, Abschalten
        listOf(CloneAdmin.EXEC to JSONObject().put("command", "id"), CloneAdmin.WRITE_FILE to JSONObject().put("path", f.path).put("text", "neu"),
            CloneAdmin.CONTROL to JSONObject().put("action", "restart"), CloneAdmin.SHUTDOWN to JSONObject())
            .forEach { (t, a) -> assertTrue(t, call(c, t, a).second) }
        assertEquals("hallo", f.readText())
        assertTrue(c.server.running)
        // abschaltbar: headless_admin=off → wieder abgelehnt
        val cfg = Config(tmp.newFolder()); cfg["headless_admin"] = "off"
        val (strict, _) = headless(cfg)
        assertTrue(call(strict, CloneAdmin.LOGS).second)
        assertTrue(strict.history.events.value.any { it.text.contains("abgelehnt") })
    }

    // ------------------------------------------------------------------ clone_control & Neustart

    @Test fun controlSetsWorkspaceAndRestarts() {
        val c = clone()
        val ws = tmp.newFolder("neu")
        assertEquals(ws.path, call(c, CloneAdmin.CONTROL, JSONObject().put("action", "set_workspace").put("path", ws.path)).first.getString("workspace"))
        assertEquals(ws.canonicalPath, c.workspace.value.canonicalPath)
        assertTrue(call(c, CloneAdmin.CONTROL, JSONObject().put("action", "set_workspace").put("path", "/gibt/es/nicht")).second)
        val restarted = CountDownLatch(1); c.onRemoteRestart = { restarted.countDown() }
        assertTrue(call(c, CloneAdmin.CONTROL, JSONObject().put("action", "restart")).first.getBoolean("restarting"))
        assertTrue(restarted.await(5, TimeUnit.SECONDS))
        // systemd übernimmt den Neustart (Exit 75 → Restart=on-failure), sonst verzögerter Selbststart
        assertEquals(Daemon.RESTART_EXIT, Daemon.restart(arrayOf("--port", "47993"), null, env = mapOf("INVOCATION_ID" to "x")) { _, _ -> fail(); 0 to null })
        var spawned: List<String>? = null
        assertEquals(0, Daemon.restart(arrayOf("--port", "47993", "--daemon"), null, env = emptyMap()) { cmd, _ -> spawned = cmd; 0 to 1L })
        assertEquals(listOf("sh", "-c", "sleep 2; exec \"\$@\"", "claudia-restart"), spawned!!.take(4)); assertFalse("--daemon" in spawned!!)
    }

    // ------------------------------------------------------------------ Remote-Dateien im Editor-Layer

    @Test fun remoteFileOpensInEditorAndSavesBack() {
        val clone = clone()
        val ctrl = claudia()
        ctrl.secureClones.add(SecureClone("x", secret, 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, secret, "claudia-clone-x (SSH-Tunnel)"))
        val id = runBlocking { ctrl.peers.refresh() }.single().id
        val f = File(tmp.newFolder("srv"), "site.conf").apply { writeText("listen 80;\n") }
        runBlocking { ctrl.openRemoteFile(id, f.path) }
        val doc = ctrl.editing.value!!
        assertEquals(Claudia.ConfigKind.REMOTE_FILE, doc.kind); assertEquals("listen 80;\n", doc.text); assertEquals(f.path, doc.remote!!.path)
        Thread.sleep(20)
        assertTrue(runBlocking { ctrl.saveRemoteFile("listen 8080;\n") }.isEmpty())
        assertEquals("listen 8080;\n", f.readText()); assertNull(ctrl.editing.value)
        // inzwischen auf dem Server geändert → Fehler, Editor bleibt offen
        runBlocking { ctrl.openRemoteFile(id, f.path) }
        Thread.sleep(20); f.writeText("fremd\n"); f.setLastModified(System.currentTimeMillis() + 5000)
        val err = runBlocking { ctrl.saveRemoteFile("meins\n") }
        assertTrue(err.single().contains("inzwischen")); assertEquals("fremd\n", f.readText()); assertTrue(ctrl.editing.value != null)
    }

    // ------------------------------------------------------------------ Admin-Overlay: Dienste und Logs

    @OptIn(ExperimentalTestApi::class)
    @Test fun servicesTabConfirmsActionsAndLogsTabLoadsAndEditsFiles() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val sh = FakeShell(units, ps, ss); val clone = clone(sh)
        val ctrl = claudia()
        ctrl.secureClones.add(SecureClone("x", secret, 0, "amd64", clone.server.actualPort))
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, secret, "claudia-clone-x (SSH-Tunnel)"))
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        // Tab 2: Dienste mit Status, Stopp erst nach Bestätigung
        onNodeWithContentDescription(ADMIN_TAB + "Dienste & Prozesse").performClick()
        waitUntil(5000) { runCatching { onNodeWithText("nginx.service").assertExists(); true }.getOrDefault(false) }
        onNodeWithText("failed (failed)").assertExists()
        onNodeWithText("TOP-PROZESSE").assertExists()
        onNodeWithContentDescription(SERVICE_ACTION + "stop:nginx.service").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithText("Dienst ‚nginx.service‘ auf", substring = true).assertExists()
        onNodeWithContentDescription(ADMIN_CANCEL).performClick(); waitForIdle()
        assertTrue(sh.calls.none { it == listOf("systemctl", "stop", "nginx.service") })
        onNodeWithContentDescription(SERVICE_ACTION + "stop:nginx.service").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(ADMIN_CONFIRM).performClick()
        waitUntil(5000) { sh.calls.any { it == listOf("systemctl", "stop", "nginx.service") } }
        waitUntil(5000) { runCatching { onNodeWithText("✓ nginx.service: inactive").assertExists(); true }.getOrDefault(false) }
        // Tab 3: Logs laden
        onNodeWithContentDescription(ADMIN_TAB + "Logs & Remote-Dateien").performClick(); waitForIdle()
        onNodeWithContentDescription(LOGS_UNIT).performTextInput("nginx")
        onNodeWithContentDescription(LOGS_LOAD).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(5000) { runCatching { onNodeWithContentDescription(LOGS_TEXT).assertExists(); true }.getOrDefault(false) }
        onNodeWithText("ERROR kaputt", substring = true).assertExists()
        // Remote-Datei im großen Editor öffnen, ändern, speichern
        val f = File(tmp.newFolder("srv"), "app.conf").apply { writeText("a=1\n") }
        onNodeWithContentDescription(REMOTE_PATH).performTextInput(f.path)
        onNodeWithContentDescription(REMOTE_OPEN).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(5000) { ctrl.editing.value != null }
        waitForIdle()
        onNodeWithContentDescription(CONFIG_EDITOR).assertExists()
        onNodeWithContentDescription(CONFIG_EDITOR_TEXT).performTextClearance()
        onNodeWithContentDescription(CONFIG_EDITOR_TEXT).performTextInput("a=2\n")
        onNodeWithContentDescription(EDITOR_SAVE).performClick()
        waitUntil(5000) { ctrl.editing.value == null }
        assertEquals("a=2\n", f.readText())
    }
}
