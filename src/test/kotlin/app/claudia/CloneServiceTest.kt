package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.SecureLock
import app.claudia.mcp.McpServer
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureCloneStore
import app.claudia.ui.CLONE_COPY_TOKEN
import app.claudia.ui.CLONE_EDIT
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.Clip
import app.claudia.ui.REMOTE_HOST
import app.claudia.ui.REMOTE_PORT
import app.claudia.ui.REMOTE_SAVE
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Optional

/** Klon-Verwaltung (Host/Port bearbeiten, Token kopieren), `--daemon`/`--port` und die systemd-Unit im Klon-Paket. */
class CloneServiceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val oldSink = Clip.sink
    @After fun tearDown() { apps.forEach { it.shutdown() }; Clip.sink = oldSink }

    private fun claudia(cfg: Config = Config(tmp.newFolder()), port: Int = 0, fixedPort: Boolean = false): Claudia {
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = port, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = SecureLock.NONE, fixedPort = fixedPort).also { apps += it }
    }

    /** CLAUDiA mit einem „gebauten“ abgesicherten Klon (Bau ohne Gradle). */
    private fun withBuiltClone(): Claudia {
        val src = tmp.newFolder("quellen").apply { File(this, "build.gradle.kts").writeText(""); File(this, CloneBuild.SCRIPT).writeText("") }
        val cfg = Config(tmp.newFolder("cfg")); cfg["clone_source_dir"] = src.path
        val c = claudia(cfg)
        c.cloneRunner = CloneBuild.Runner { cmd, _, _, onLine -> onLine("PAKET: /x/claudia-clone-${cmd[cmd.indexOf("--name") + 1]}.tar.gz"); 0 }
        runBlocking { c.buildSecureClone("probe", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder("out"))!!.join() }
        return c
    }

    @Test fun editHostAndPortKeepsTokenAndMovesTheSecureClone() {
        val c = withBuiltClone()
        val r = c.remotes.list.value.single(); val secret = c.secureClones.list.value.single().secret
        assertEquals("http://127.0.0.1:47950/mcp", r.url)
        val moved = c.editRemote(r, "127.0.0.1", 47921)
        assertEquals("http://127.0.0.1:47921/mcp", moved.url); assertEquals(secret, moved.token); assertEquals(r.name, moved.name)
        assertEquals(listOf(moved.url), c.remotes.list.value.map { it.url })
        val sc = c.secureClones.list.value.single()
        assertEquals(47921, sc.localPort); assertEquals(moved.url, sc.url)
        assertEquals(moved.url, SecureCloneStore(File(c.config.dir, "secure_clones.json")).list.value.single().url)   // dauerhaft
        // direkte IP (z. B. --bind-all im LAN)
        assertEquals("http://192.168.178.40:47920/mcp", c.editRemote(moved, "192.168.178.40", 47920).url)
        assertEquals("192.168.178.40", c.secureClones.list.value.single().host)
        // ungültig / schon eingetragen → Fehler, nichts geändert
        val cur = c.remotes.list.value.single()
        listOf("" to 47920, "127.0.0.1" to 0, "127.0.0.1" to 70000, "kein host!" to 1).forEach { (h, p) ->
            try { c.editRemote(cur, h, p); fail("$h:$p") } catch (_: IllegalArgumentException) {}
        }
        c.addRemote(RemoteInstance.of("10.0.0.2", 47920, "x".repeat(32), "anderer"))
        try { c.editRemote(cur, "10.0.0.2", 47920); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("schon eingetragen")) }
        assertTrue(c.editRemote(cur, "192.168.178.40", 47920) === cur)                       // unverändert
        // Forget findet den Klon auch nach dem Umzug
        c.forgetSecureClone("probe")
        assertEquals(listOf("anderer"), c.remotes.list.value.map { it.name })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun pencilDialogAndCopyTokenInClonesAndMemory() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = withBuiltClone()
        val r = c.remotes.list.value.single(); val secret = c.secureClones.list.value.single().secret
        var clip: String? = null; Clip.sink = { clip = it; true }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        // Token kopieren in den aufgeklappten Details des Klons
        // Paket & Befehle stehen direkt unter der Klon-Zeile
        onNodeWithContentDescription(CLONE_COPY_TOKEN + "probe").performScrollTo().performClick(); waitForIdle()
        assertEquals(secret, clip)
        onNodeWithText("sudo ./claudia-clone-probe/install-service.sh --local-port 47950").assertExists()
        // ✎ neben ✕ beim (nicht erreichbaren) Remote-Klon → Dialog mit Host/Port
        onNodeWithContentDescription(CLONE_EDIT + "claudia-clone-probe").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(REMOTE_PORT).performTextClearance()
        onNodeWithContentDescription(REMOTE_PORT).performTextInput("0")
        onNodeWithContentDescription(REMOTE_SAVE).performClick(); waitForIdle()
        onNodeWithText("Ungültiger Port: 0").assertExists()                                  // Dialog bleibt offen
        onNodeWithContentDescription(REMOTE_PORT).performTextClearance()
        onNodeWithContentDescription(REMOTE_PORT).performTextInput("47921")
        onNodeWithContentDescription(REMOTE_HOST).performTextClearance()
        onNodeWithContentDescription(REMOTE_HOST).performTextInput("127.0.0.1")
        onNodeWithContentDescription(REMOTE_SAVE).performClick(); waitForIdle()
        assertEquals("http://127.0.0.1:47921/mcp", c.remotes.list.value.single().url)
        onNodeWithContentDescription(REMOTE_SAVE).assertDoesNotExist()
        onNodeWithContentDescription(CLONE_EDIT + "claudia-clone-probe").assertExists()
    }

    // ------------------------------------------------------------------ --daemon / --port

    @Test fun daemonAndFixedPortOptions() {
        assertEquals(Headless.Options(daemon = true), Headless.parse(arrayOf("--headless", "--daemon")))
        assertEquals(Headless.Options(port = 47993, fixedPort = true, daemon = true), Headless.parse(arrayOf("--daemon", "--port", "47993"), implicit = true))
        assertFalse(Headless.parse(arrayOf("--headless"))!!.fixedPort)
        assertTrue(Banner.help().contains("--daemon"))
        // eigener Aufruf ohne --daemon (jpackage-Starter bzw. java … MainKt …)
        fun info(cmd: String?, args: Array<String>?) = object : ProcessHandle.Info {
            override fun command() = Optional.ofNullable(cmd); override fun arguments() = Optional.ofNullable(args)
            override fun commandLine() = Optional.empty<String>(); override fun startInstant() = Optional.empty<java.time.Instant>()
            override fun totalCpuDuration() = Optional.empty<java.time.Duration>(); override fun user() = Optional.empty<String>()
        }
        assertEquals(listOf("/opt/claudia-clone-x/bin/claudia-clone-x", "--port", "47993"),
            Daemon.selfCommand(arrayOf(), info("/opt/claudia-clone-x/bin/claudia-clone-x", arrayOf("--daemon", "--port", "47993"))))
        val fallback = Daemon.selfCommand(arrayOf("--headless", "--daemon"), info(null, null))
        assertTrue(fallback.first().endsWith("/bin/java")); assertEquals(listOf("app.claudia.MainKt", "--headless"), fallback.takeLast(2))
        assertEquals(listOf("/usr/bin/setsid", "a"), Daemon.detached(listOf("a")) { if (it == "setsid") "/usr/bin/setsid" else null })
        assertEquals(listOf("/usr/bin/nohup", "a"), Daemon.detached(listOf("a")) { if (it == "nohup") "/usr/bin/nohup" else null })
        assertEquals(listOf("a"), Daemon.detached(listOf("a")) { null })
    }

    @Test fun daemonReturnsImmediatelyAndStaysQuiet() {
        val v = "CLAUDiA ${AppVersion.NAME}\n"
        val lock = SecureLock("ab".repeat(32))
        var spawned: Pair<List<String>, File?>? = null
        val out = StringBuilder()
        assertEquals(0, Headless.run(arrayOf("--daemon", "--port", "47993"), lock, out::append) { c, log -> spawned = c to log; 0 to 4711L })
        assertEquals(v, out.toString())                                                      // stiller Klon: nur die Version
        assertFalse("--daemon" in spawned!!.first); assertNull("kein Log im stillen Modus", spawned!!.second)
        out.clear()
        assertEquals(1, Headless.run(arrayOf("--daemon"), lock, out::append) { _, _ -> 1 to null })
        assertEquals(v, out.toString())
        // normaler Headless-Start: Hinweis mit PID und Log
        out.clear()
        assertEquals(0, Headless.run(arrayOf("--headless", "--daemon"), SecureLock.NONE, out::append) { _, log -> assertTrue(log != null); 0 to 99L })
        assertTrue(out.toString(), out.toString().contains("PID 99"))
        // echter Hintergrundprozess: läuft weiter → PID; stirbt sofort → dessen Exit-Code; Ausgabe ins Log
        val log = File(tmp.root, "d.log")
        val (code, pid) = Daemon.spawn(listOf("sh", "-c", "echo gestartet; sleep 5"), log, waitMs = 400)
        assertEquals(0, code); assertTrue(pid != null)
        ProcessHandle.of(pid!!).ifPresent { it.destroy() }
        assertEquals(3 to null, Daemon.spawn(listOf("sh", "-c", "exit 3"), null, waitMs = 2000))
        assertTrue(log.readText().contains("gestartet"))
    }

    @Test fun explicitPortFallsBackOnlyStrictPortFails() {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { busy ->
            val fixed = claudia(port = busy.localPort, fixedPort = true)
            assertEquals(McpServer.FALLBACK_SPAN, fixed.server.candidates.size)
            assertTrue(fixed.startServer()); assertTrue(fixed.server.actualPort > busy.localPort)
            val strict = Claudia(Config(tmp.newFolder()), FakeHttp(), mcpPort = busy.localPort, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
                discovery = { LlmDiscovery(FakeHttp(), tmp.newFolder(), env = emptyMap()) }, lock = SecureLock.NONE, fixedPort = true, strictPort = true).also { apps += it }
            assertEquals(listOf(busy.localPort), strict.server.candidates)
            assertFalse(strict.startServer()); assertFalse(strict.server.running)
            val range = claudia(port = busy.localPort)
            assertTrue(range.server.candidates.size > 1)
            assertTrue(range.startServer()); assertTrue(range.server.actualPort != busy.localPort)
        }
    }

    // ------------------------------------------------------------------ systemd-Unit & install-service.sh

    private fun render(t: String, pkg: String = "claudia-clone-probe", port: Int = 47993) =
        File("packaging/clone/$t").readText().replace("@PKG@", pkg).replace("@NAME@", pkg.removePrefix("claudia-clone-")).replace("@PORT@", port.toString())

    @Test fun generatedSystemdUnitAndInstallScript() {
        val unit = render("clone.service.in")
        assertFalse(unit.contains("@"))
        val lines = unit.lines().map { it.trim() }
        listOf("[Unit]", "[Service]", "[Install]", "Type=simple", "User=claudia-clone", "ExecStart=/opt/claudia-clone-probe/bin/claudia-clone-probe --port 47993",
            "StateDirectory=claudia-clone-probe", "Environment=\"HOME=/var/lib/claudia-clone-probe\"", "Environment=\"JAVA_TOOL_OPTIONS=-Duser.home=/var/lib/claudia-clone-probe\"", "Restart=on-failure", "NoNewPrivileges=yes", "WantedBy=multi-user.target", "StartLimitIntervalSec=300", "StartLimitBurst=5")
            .forEach { assertTrue(it, it in lines) }
        assertFalse("Type=simple: nicht selbst forken", unit.contains("--daemon"))
        assertFalse("kein Schlüssel in der Unit", Regex("[0-9a-f]{32}").containsMatchIn(unit))
        // Gradle legt Unit und Skript in .tar.gz und .deb (/lib/systemd/system, nicht gestartet)
        val gradle = File("build.gradle.kts").readText()
        listOf("clone.service.in", "install-service.sh.in", "lib/systemd/system/\$pkgName.service", "opt/\$pkgName/install-service.sh", "clonePort")
            .forEach { assertTrue(it, gradle.contains(it)) }
        assertFalse("nicht ungefragt starten", gradle.contains("systemctl enable") || gradle.contains("systemctl start"))
        // amd64: eigene jlink-Laufzeit mit bin/java (die Compose-Laufzeit hat keinen java-Befehl)
        assertTrue(gradle.contains("into(\"runtime\") { from(cloneRuntime) }") && gradle.contains("--add-modules"))
        // Kein „/*“ in Kommentaren (Kotlin verschachtelt Block-Kommentare → Rest des Skripts wäre auskommentiert)
        gradle.lines().filter { it.trim().startsWith("/**") || it.trim().startsWith("*") }.forEach { assertFalse(it, it.trim().drop(2).contains("/*")) }
        // install-service.sh: Syntax, Hilfe, Port-Prüfung, nur als root
        val sh = listOf("/bin/sh", "/usr/bin/sh").firstOrNull { File(it).canExecute() }
        assumeTrue(sh != null)
        val script = File(tmp.root, "install-service.sh").apply { writeText(render("install-service.sh.in")) }
        fun run(vararg a: String): Pair<Int, String> { val p = ProcessBuilder(listOf(sh!!, script.path) + a).redirectErrorStream(true).start()
            return p.waitFor() to p.inputStream.bufferedReader().readText() }
        assertEquals(0, ProcessBuilder(sh, "-n", script.path).start().waitFor())
        assertTrue("Script muss die systemweiten alten Klone erkennen", script.readText().contains("list-unit-files --plain --no-legend --no-pager 'claudia-clone-*.service'"))
        assertTrue("… und jeden einzeln ablösen", script.readText().contains("systemctl disable --now \"${'$'}u\""))
        assertTrue("Manuell gestartete Klon-JVMs werden gesucht, nie das Skript selbst", script.readText().contains("pgrep -f -- 'claudia-clone-[a-z0-9-]+/(lib/|bin/claudia-clone-)'"))
        assertTrue(script.readText().contains("kill -TERM ${'$'}pids"))
        assertTrue(script.readText().contains("kill -KILL \"${'$'}pid\" 2>/dev/null || true"))
        assertTrue(run("--help").second.contains("47993"))
        assertEquals(2, run("--port", "abc").first); assertEquals(2, run("--port", "70000").first)
        if (System.getProperty("user.name") != "root") assertEquals(1, run("--port", "47921").first)
        // Port-Ersetzung wie im Skript
        val p = ProcessBuilder("sed", "s|--port [0-9][0-9]*|--port 47921|").redirectErrorStream(true).start()
        p.outputStream.use { it.write(unit.toByteArray()) }
        assertTrue(p.inputStream.bufferedReader().readText().contains("ExecStart=/opt/claudia-clone-probe/bin/claudia-clone-probe --port 47921"))
    }
}
