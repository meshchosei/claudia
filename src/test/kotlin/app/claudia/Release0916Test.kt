package app.claudia

import app.claudia.core.Config
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.peer.SecureClone
import app.claudia.peer.SshDest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * v0.9.16: zuverlässiger Direkt-Upload per SSH (mkdir → scp → Installation → Tunnel, Port/Schlüssel, klare Fehlermeldungen),
 * kopierbare Klon- und Tunnel-Befehle mit Keepalive und ein install-service.sh, das alte Klon-Dienste sauber ablöst.
 */
class Release0916Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val secret = "c3".repeat(32)
    private val tunnel = "ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:47920 <nutzer>@<server>"
    private val sshOpts = listOf("-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=accept-new", "-o", "ConnectTimeout=10")

    @Test fun versionIs0916() {
        assertEquals("0.9.17", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.17\""))
        assertEquals("# CLAUDiA v0.9.17", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.17"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.17\""))
    }

    // ------------------------------------------------------------------ SSH-Ziel, Port, Schlüssel

    @Test fun sshDestParsesTargetPortAndKey() {
        assertEquals(SshDest("root@server"), CloneBuild.sshDest("root@server"))
        assertEquals(SshDest("root@server", 2222), CloneBuild.sshDest("root@server:2222"))
        assertEquals(SshDest("root@server", 2222), CloneBuild.sshDest("ssh://root@server:2222"))
        assertEquals("Port-Feld hat Vorrang", SshDest("root@server", 2200), CloneBuild.sshDest("root@server:2222", port = "2200"))
        assertEquals(SshDest("hetzner", null, "/home/u/.ssh/id_ed25519"), CloneBuild.sshDest(" hetzner ", key = "~/.ssh/id_ed25519", home = "/home/u"))
        assertEquals("root@server:2222", SshDest("root@server", 2222).label)
        listOf(CloneBuild.sshDest("root@server", port = "0"), CloneBuild.sshDest("root@server", port = "70000"), CloneBuild.sshDest("root@server:99999"),
            CloneBuild.sshDest("root@server", port = "22a"), CloneBuild.sshDest("-oProxyCommand=x"), CloneBuild.sshDest("root@server; rm -rf /"),
            CloneBuild.sshDest("root@server", key = "-oProxyCommand=x"), CloneBuild.sshDest("root@server", key = "a\nb"), CloneBuild.sshDest(""))
            .forEach { assertNull(it) }
    }

    @Test fun deployCommandsCreateTargetDirBeforeScpAndPassPortAndKey() {
        val c = SecureClone("hetzner-1", secret, 0, "amd64", localPort = 47951)
        val dest = SshDest("deploy@server", 2222, "/k/id_ed25519")
        val steps = CloneBuild.deployCommands(c, File("/out/claudia-clone-hetzner-1.tar.gz"), dest, File("/tmp/t.log"))
        assertEquals(4, steps.size)
        val (mkdir, scp, install, tun) = steps
        val key = listOf("-i", "/k/id_ed25519", "-o", "IdentitiesOnly=yes")
        // 1. Zielordner anlegen (mkdir -p) – vor scp
        assertEquals(listOf("ssh") + sshOpts + listOf("-p", "2222") + key + "deploy@server", mkdir.dropLast(1))
        assertTrue(mkdir.last(), mkdir.last().startsWith("set -e; mkdir -p \"\$HOME/claudia-clones\"; chmod 700"))
        // 2. scp mit großem -P in genau diesen Ordner
        assertEquals(listOf("scp") + sshOpts + listOf("-P", "2222") + key + listOf("/out/claudia-clone-hetzner-1.tar.gz", "deploy@server:claudia-clones/"), scp)
        // 3. Installation im selben Ordner, Schlüsselkopie wird per trap immer gelöscht
        assertEquals(listOf("ssh") + sshOpts + listOf("-p", "2222") + key + "deploy@server", install.dropLast(1))
        listOf("cd \"\$HOME/claudia-clones\"", "trap 'rm -rf ./claudia-clone-hetzner-1 ./claudia-clone-hetzner-1.tar.gz' EXIT",
            "\$S ./claudia-clone-hetzner-1/install-service.sh;", "\$S systemctl enable --now claudia-clone-hetzner-1")
            .forEach { assertTrue("$it fehlt", install.last().contains(it)) }
        listOf(mkdir.last(), install.last()).forEach { assertEquals(0, ProcessBuilder("sh", "-n", "-c", it).start().waitFor()) }
        // 4. Tunnel mit Keepalive und ExitOnForwardFailure, Port mit -p
        assertEquals(listOf("ssh", "-f") + sshOpts + listOf("-p", "2222") + key + listOf("-o", "ServerAliveInterval=30", "-o", "ServerAliveCountMax=3",
            "-o", "ExitOnForwardFailure=yes", "-N", "-L", "47951:127.0.0.1:47920", "deploy@server"), tun.drop(4))
        // ohne Port/Schlüssel: keine Zusatzoptionen
        val plain = CloneBuild.deployCommands(c, File("x.tar.gz"), "root@srv", File("l"))
        assertFalse(plain.flatten().any { it == "-p" || it == "-P" || it == "-i" })
        plain.take(3).forEach { cmd -> assertEquals(sshOpts, cmd.subList(1, 7)) }
    }

    @Test fun diagnoseExplainsTypicalSshFailures() {
        fun d(vararg l: String) = CloneBuild.diagnose(l.toList())
        assertTrue(d("root@srv: Permission denied (publickey).")!!.contains("ssh-copy-id"))
        assertTrue(d("Host key verification failed.")!!.contains("known_hosts"))
        assertTrue(d("ssh: Could not resolve hostname srv: Name or service not known")!!.contains("nicht auflösbar"))
        assertTrue(d("ssh: connect to host 1.2.3.4 port 22: Connection refused")!!.contains("SSH-Port"))
        assertTrue(d("ssh: connect to host 1.2.3.4 port 22: Connection timed out")!!.contains("Zeitüberschreitung"))
        assertTrue(d("sudo: a password is required")!!.contains("NOPASSWD"))
        assertTrue(d("bind [127.0.0.1]:47951: Address already in use", "channel_setup_fwd_listener_tcpip: cannot listen to port: 47951")!!.contains("Tunnel-Port belegt"))
        assertNull(d("irgendwas anderes"))
    }

    // ------------------------------------------------------------------ Direkt-Upload aus der Mutter

    private fun mother(runner: CloneBuild.Runner): Claudia {
        val src = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText(""); File(this, CloneBuild.SCRIPT).writeText("") }
        val cfg = Config(tmp.newFolder()); cfg["clone_source_dir"] = src.path
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = SecureLock.NONE).also { apps += it; it.cloneRunner = runner; it.deployWaitTries = 1 }
    }

    /** Bau liefert ein echtes .tar.gz; Upload-Schritte werden aufgezeichnet, Schritt [failAt] (0-basiert) scheitert mit [lines]. */
    private fun recorder(failAt: Int = -1, lines: List<String> = emptyList(), echo: (List<String>) -> List<String> = { emptyList() }): Pair<CloneBuild.Runner, MutableList<List<String>>> {
        val calls = CopyOnWriteArrayList<List<String>>()
        val out = tmp.newFolder()
        val runner = CloneBuild.Runner { cmd, env, _, onLine ->
            if (cmd.first() == "bash") {
                val n = cmd[cmd.indexOf("--name") + 1]
                val tar = File(out, "claudia-clone-$n.tar.gz").apply { writeText("paket") }
                onLine("PAKET: ${tar.path}"); onLine("SCHLÜSSEL: ${env["CLONE_SECRET"]}"); 0
            } else {
                calls += cmd
                echo(cmd).forEach(onLine)
                if (calls.size - 1 == failAt) { lines.forEach(onLine); 255 } else 0
            }
        }
        return runner to calls
    }

    @Test fun deployWithPortAndKeyRunsFourStepsAndMasksTheToken() {
        val key = tmp.newFile("id_ed25519").apply { writeText("KEY") }
        var token = ""
        val (runner, calls) = recorder(echo = { cmd -> if (cmd.last().contains("install-service.sh")) listOf("PORT: 47920", "TOKEN: $token") else emptyList() })
        val m = mother(runner)
        // Token ist erst nach dem Bau bekannt – aus dem Klon-Eintrag holen, bevor der Installationsschritt läuft
        val wrapped = CloneBuild.Runner { cmd, env, dir, onLine -> if (cmd.first() != "bash") token = m.secureClones.list.value.first().secret; runner.run(cmd, env, dir, onLine) }
        m.cloneRunner = wrapped
        runBlocking { m.buildSecureClone("hetzner-3", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), deployTo = "deploy@server", sshPort = "2222", sshKey = key.path)!!.join() }
        val s = m.cloneBuild.value
        assertNull(s.error, s.error)
        assertEquals(4, calls.size)
        assertTrue(calls[0].last().contains("mkdir -p"))
        assertEquals("scp", calls[1].first()); assertTrue(calls[1].containsAll(listOf("-P", "2222", "-i", key.path)))
        assertTrue(calls[2].containsAll(listOf("-p", "2222"))); assertTrue(calls[3].containsAll(listOf("-p", "2222", "-L")))
        assertTrue(s.log.any { it.startsWith("Verbinde mit deploy@server:2222") })
        assertTrue("Token nie im Protokoll", token.isNotEmpty() && s.log.none { it.contains(token) })
        assertTrue(s.log.contains("TOKEN: <Token wie gespeichert>"))
    }

    @Test fun deployFailureShowsStepExitCodeLastLineAndHint() {
        val (runner, calls) = recorder(failAt = 2, lines = listOf("sudo: a password is required"))
        val m = mother(runner)
        runBlocking { m.buildSecureClone("hetzner-4", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), deployTo = "user@server")!!.join() }
        assertEquals(3, calls.size)
        val e = m.cloneBuild.value.error!!
        listOf("Schritt 3/4", "Installieren & Dienst starten", "Exit-Code 255", "sudo: a password is required", "NOPASSWD").forEach { assertTrue("$it fehlt in: $e", e.contains(it)) }
        assertTrue(m.history.events.value.any { it.text.contains("Direkt-Upload claudia-clone-hetzner-4") && it.text.contains("Schritt 3/4") })
        // fehlender Schlüssel / ungültiger Port → gar nicht erst bauen
        assertNull(m.buildSecureClone("x-key", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), deployTo = "root@srv", sshKey = "/gibt/es/nicht"))
        assertTrue(m.cloneBuild.value.error!!.contains("SSH-Schlüssel nicht gefunden"))
        assertNull(m.buildSecureClone("x-port", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), deployTo = "root@srv", sshPort = "70000"))
        assertTrue(m.cloneBuild.value.error!!.contains("SSH-Ziel ungültig"))
    }

    // ------------------------------------------------------------------ kopierbare Befehle

    @Test fun copyableCloneAndTunnelCommands() {
        val srv = SecureClone("hetzner-1", secret, 0, "amd64", 47950)
        assertEquals(tunnel, srv.sshCommand)
        assertEquals(tunnel, CloneBuild.tunnelCommand(47950, 47920))
        assertEquals("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47952:127.0.0.1:47925 root@srv",
            CloneBuild.tunnelCommand(47952, 47925, "root@srv"))
        assertEquals("tar xzf claudia-clone-hetzner-1.tar.gz && ./claudia-clone-hetzner-1/start.sh", srv.startCommand)
        assertEquals("./claudia-clone-hetzner-1/stop.sh", srv.stopCommand)
        assertEquals("sudo ./claudia-clone-hetzner-1/install-service.sh && sudo systemctl enable --now claudia-clone-hetzner-1", srv.serviceCommand)
        assertEquals("sudo ./claudia-clone-hetzner-1/install-service.sh --port 47925 && sudo systemctl enable --now claudia-clone-hetzner-1",
            srv.copy(remotePort = 47925).serviceCommand)
        // dieselben Optionen im Bau-Skript, in install-service.sh und in der Doku
        assertTrue(File("build-secure-clone.sh").readText().contains("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:\${PORT}"))
        assertTrue(File("packaging/clone/install-service.sh.in").readText().contains("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:\$PORT"))
        listOf("README.md", "HANDBUCH.md").forEach { f ->
            assertTrue(f, File(f).readText().contains(tunnel))
            assertFalse("alter Tunnel ohne Keepalive in $f", File(f).readText().contains("ssh -f -o ServerAliveInterval=30 -N -L"))
        }
    }

    // ------------------------------------------------------------------ install-service.sh, start.sh, stop.sh

    private fun render(t: String) = File("packaging/clone/$t").readText().replace("@PKG@", "claudia-clone-probe").replace("@NAME@", "probe")
        .replace("@PORT@", "47993").replace("@TOKEN@", secret)

    @Test fun installServiceStopsOldClonesAndPrintsPortTokenAndTunnel() {
        val script = render("install-service.sh.in")
        assertEquals(0, ProcessBuilder("sh", "-n", "-c", script).start().waitFor())
        // alte Dienste: auflisten (geladen + Unit-Dateien) und einzeln stoppen/deaktivieren – keine Glob-Muster bei disable
        listOf("systemctl list-units --all --plain --no-legend --no-pager 'claudia-clone-*.service'",
            "systemctl list-unit-files --plain --no-legend --no-pager 'claudia-clone-*.service'",
            "/etc/systemd/system/claudia-clone-*.service", "systemctl disable --now \"\$u\"", "systemctl reset-failed \"\$u\"")
            .forEach { assertTrue(it, script.contains(it)) }
        assertFalse(script.contains("systemctl disable --now 'claudia-clone-*.service'"))
        // Abschluss: Port, Token, Tunnel
        listOf("echo \"PORT: \$PORT\"", "echo \"TOKEN: \$TOKEN\"", "echo \"TUNNEL: ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes")
            .forEach { assertTrue(it, script.contains(it)) }
        assertTrue(script.contains("TOKEN=\"$secret\""))
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle.contains("render(\"install-service.sh.in\").replace(\"@TOKEN@\", cloneSecret)"))
        assertFalse("Token nur in install-service.sh", File("packaging/clone/clone.service.in").readText().contains("@TOKEN@"))
    }

    /** Das Prozess-Muster trifft Klon-JVMs und Starter, aber nie das laufende install-service.sh oder die ssh-Sitzung (früher: Selbstabschuss). */
    @Test fun clonePidPatternNeverMatchesTheInstallerItself() {
        val script = File("packaging/clone/install-service.sh.in").readText()
        val pattern = Regex("pgrep -f -- '([^']+)'").find(script)!!.groupValues[1]
        val re = Regex(pattern)
        val c = SecureClone("probe", secret, 0, "amd64", 47951)
        val remote = CloneBuild.deployCommands(c, File("claudia-clone-probe.tar.gz"), "root@srv", File("l"))[2].last()
        listOf("/bin/sh ./claudia-clone-probe/install-service.sh --port 47925", "sudo -n ./claudia-clone-probe/install-service.sh", "bash -c $remote",
            "sh -c tar xzf claudia-clone-probe.tar.gz && ./claudia-clone-probe/start.sh")
            .forEach { assertFalse("trifft fälschlich: $it", re.containsMatchIn(it)) }
        listOf("java -Djava.awt.headless=true -cp /opt/claudia-clone-probe/lib/* app.claudia.MainKt --headless --port 47920",
            "/bin/sh /home/u/claudia-clone-probe/bin/claudia-clone-probe --port 47920 --daemon")
            .forEach { assertTrue("trifft nicht: $it", re.containsMatchIn(it)) }
        // echtes pgrep (ERE) wie im Skript
        assumeTrue(File("/usr/bin/pgrep").canExecute() || File("/bin/pgrep").canExecute())
        val dir = File(tmp.newFolder(), "claudia-clone-probe").apply { File(this, "lib").mkdirs() }
        val jvm = ProcessBuilder("sh", "-c", "sleep 30", File(dir, "lib/claudia.jar").path).start()
        val installer = ProcessBuilder("sh", "-c", "sleep 30", File(dir, "install-service.sh").path).start()
        try {
            Thread.sleep(300)
            val found = ProcessBuilder("pgrep", "-f", "--", pattern).start().let { it.waitFor(5, TimeUnit.SECONDS); it.inputStream.bufferedReader().readLines() }.map { it.trim().toLong() }
            assertTrue(found.toString(), jvm.pid() in found)
            assertFalse(found.toString(), installer.pid() in found)
        } finally { jvm.destroyForcibly(); installer.destroyForcibly() }
        // eigene Shell und Vorfahren werden zusätzlich ausgeschlossen
        assertTrue(script.contains("self_and_ancestors") && script.contains("/proc/\$p/status"))
    }

    @Test fun startDoesNotDuplicateAServiceAndStopHandlesIt() {
        val start = render("start.sh.in"); val stop = render("stop.sh.in")
        listOf(start, stop).forEach { assertEquals(0, ProcessBuilder("sh", "-n", "-c", it).start().waitFor()) }
        assertTrue(start.contains("systemctl is-active --quiet claudia-clone-probe") && start.contains("läuft bereits als systemd-Dienst"))
        assertTrue(stop.contains("systemctl stop claudia-clone-probe"))
        assertTrue(start.trimEnd().endsWith("exec \"\$D/bin/claudia-clone-probe\" --port 47993 --daemon \"\$@\""))
    }
}
