package app.claudia

import app.claudia.core.Config
import app.claudia.core.SecureLock
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.peer.SecureClone
import app.claudia.peer.SshDest
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
 * v0.9.18: Klon-Installation komplett von allein – install-service.sh löst alle anderen `claudia-clone-*.service` ab,
 * startet den eigenen Dienst (`enable --now`, `--no-start` zum Vorbereiten), prüft ihn per Health-Check und gibt einen
 * sofort ausführbaren TUNNEL-Befehl aus (`--tunnel-target`, `--local-port`). Der Direkt-Upload reicht beides durch,
 * folgt einem Ausweich-Port und prüft den lokalen Tunnel-Port der Mutter.
 */
class Release0918Test {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val secret = "d4".repeat(32)
    private val opts = "ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes"

    @Test fun versionIs0918() {
        assertEquals("0.9.33", AppVersion.NAME)
        assertTrue(File("build.gradle.kts").readText().contains("val appVersion = \"0.9.33\""))
        assertEquals("# CLAUDiA v0.9.33", File("README.md").readLines().first())
        assertTrue(File("HANDBUCH.md").readText().contains("Version 0.9.33"))
        assertTrue(File("docs/index.html").readText().contains("\"softwareVersion\": \"0.9.33\""))
        assertTrue(File("README.md").readText().contains("--no-start") && File("HANDBUCH.md").readText().contains("--tunnel-target"))
    }

    // ------------------------------------------------------------------ install-service.sh in einer Test-Wurzel

    private class Run(val code: Int, val out: String, val calls: List<String>, val root: File) {
        fun line(prefix: String) = out.lines().firstOrNull { it.startsWith(prefix) }
    }

    /**
     * Führt das gerenderte install-service.sh von claudia-clone-v03 aus – als „root“ mit Platzhalter-Befehlen (`id`,
     * `systemctl`, `ss`, `hostname` …) und Installationswurzel CLAUDIA_CLONE_ROOT. Auf dem System stehen v01 (deaktiviert)
     * und v02 (läuft). [state]: Antwort von `systemctl is-active claudia-clone-v03`; [listen]: Port, auf dem der Dienst lauscht.
     */
    private fun install(vararg args: String, state: String = "active", listen: Int = 47920): Run {
        val sh = listOf("/bin/sh", "/usr/bin/sh").firstOrNull { File(it).canExecute() }
        assumeTrue(sh != null)
        val base = tmp.newFolder()
        val pkg = File(base, "upload/claudia-clone-v03").apply { mkdirs() }
        File(pkg, "claudia-clone-v03.service").writeText(File("packaging/clone/clone.service.in").readText()
            .replace("@PKG@", "claudia-clone-v03").replace("@NAME@", "v03").replace("@PORT@", "47920"))
        val script = File(pkg, "install-service.sh").apply {
            writeText(File("packaging/clone/install-service.sh.in").readText().replace("@PKG@", "claudia-clone-v03").replace("@NAME@", "v03")
                .replace("@PORT@", "47920").replace("@TOKEN@", secret))
        }
        val bin = File(base, "bin").apply { mkdirs() }
        fun fake(name: String, body: String) = File(bin, name).apply { writeText("#!/bin/sh\n$body\n"); setExecutable(true) }
        fake("systemctl", """
            echo "${'$'}*" >> "${'$'}FAKE_LOG"
            case "${'$'}1" in
              list-units) echo "claudia-clone-v02.service loaded active running CLAUDiA v02" ;;
              list-unit-files) printf 'claudia-clone-v01.service disabled\nclaudia-clone-v02.service enabled\n' ;;
              is-active) [ "${'$'}2" = "--quiet" ] && exit 0; echo "${'$'}FAKE_STATE"; [ "${'$'}FAKE_STATE" = active ]; exit ${'$'}? ;;
              show) echo 4242 ;;
            esac
            exit 0""".trimIndent())
        fake("ss", """echo "LISTEN 0 50 [::ffff:127.0.0.1]:${'$'}FAKE_PORT *:* users:((\"java\",pid=4242,fd=9))"""")
        fake("id", """case "${'$'}1" in -u) echo 0 ;; *) echo root ;; esac""")
        fake("hostname", """case "${'$'}1" in -f) echo srv01 ;; -I) echo "203.0.113.7 10.0.0.1" ;; *) echo srv01 ;; esac""")
        fake("journalctl", "echo 'java.lang.Error: kaputt'")
        fake("pgrep", "exit 1"); fake("getent", "exit 0"); fake("useradd", "exit 0"); fake("usermod", "exit 0"); fake("chown", "exit 0"); fake("sleep", "exit 0")
        val root = File(base, "root").apply { mkdirs() }
        val log = File(base, "systemctl.log").apply { writeText("") }
        val pb = ProcessBuilder(listOf(sh!!, script.path) + args).redirectErrorStream(true)
        pb.environment().apply {
            put("PATH", bin.path + ":" + (get("PATH") ?: "/usr/bin:/bin")); put("CLAUDIA_CLONE_ROOT", root.path)
            put("FAKE_LOG", log.path); put("FAKE_STATE", state); put("FAKE_PORT", listen.toString()); remove("SUDO_USER")
        }
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue("install-service.sh hängt", p.waitFor(30, TimeUnit.SECONDS))
        return Run(p.exitValue(), out, log.readLines(), root)
    }

    @Test fun retiresForeignCloneServicesAndStartsItsOwn() {
        val r = install()
        assertEquals(r.out, 0, r.code)
        // v02 (läuft) und v01 (nur Unit-Datei) werden erkannt und mit disable --now abgelöst – nicht nur der eigene Name
        assertTrue(r.calls.toString(), "disable --now claudia-clone-v02.service" in r.calls)
        assertTrue(r.calls.toString(), "disable --now claudia-clone-v01.service" in r.calls)
        assertTrue(r.out, r.out.contains("Alter Klon-Dienst: claudia-clone-v02.service – wird gestoppt und deaktiviert"))
        // danach daemon-reload und enable --now des neuen Dienstes – erst nach dem Ablösen
        val enable = r.calls.indexOf("enable --now claudia-clone-v03")
        assertTrue(r.calls.toString(), enable > r.calls.indexOf("disable --now claudia-clone-v02.service"))
        assertEquals("daemon-reload", r.calls[enable - 1])
        // Health-Check: is-active + Port des Hauptprozesses
        assertTrue(r.calls.drop(enable).containsAll(listOf("is-active claudia-clone-v03", "show -p MainPID --value claudia-clone-v03")))
        assertEquals("STATUS: active", r.line("STATUS:")); assertEquals("PORT: 47920", r.line("PORT:")); assertEquals("TOKEN: $secret", r.line("TOKEN:"))
        // Reihenfolge der Abschlusszeilen
        val tail = r.out.lines().filter { it.matches(Regex("^(STATUS|PORT|TOKEN|TUNNEL): .*")) }.map { it.substringBefore(':') }
        assertEquals(listOf("STATUS", "PORT", "TOKEN", "TUNNEL"), tail)
        // installiert in der Wurzel, Unit mit Port
        assertTrue(File(r.root, "opt/claudia-clone-v03/install-service.sh").isFile)
        assertTrue(File(r.root, "etc/systemd/system/claudia-clone-v03.service").readText().contains("--port 47920"))
        // ohne --tunnel-target: Nutzer@IP des Servers (Hostname ohne Punkt, z. B. Container-ID) – kein Platzhalter
        assertEquals("TUNNEL: $opts -N -L 47950:127.0.0.1:47920 root@203.0.113.7   → http://127.0.0.1:47950/mcp", r.line("TUNNEL:"))
        assertFalse(r.out.contains("<nutzer>"))
    }

    @Test fun noStartOnlyPreparesAndLeavesOtherClonesRunning() {
        val r = install("--no-start")
        assertEquals(r.out, 0, r.code)
        assertFalse(r.calls.toString(), r.calls.any { it.startsWith("enable") })
        assertFalse("andere Klone bleiben", "disable --now claudia-clone-v02.service" in r.calls)
        assertTrue("eigene alte Instanz wird ersetzt", "disable --now claudia-clone-v03.service" in r.calls)
        assertTrue(r.calls.contains("daemon-reload"))
        assertEquals("STATUS: installed", r.line("STATUS:"))
        assertTrue(r.out.contains("weitere Klon-Dienste bleiben aktiv: claudia-clone-v01.service claudia-clone-v02.service"))
        assertTrue(r.out.contains("Starten: systemctl enable --now claudia-clone-v03"))
        // Schalter steht in Skript und Hilfe
        val script = File("packaging/clone/install-service.sh.in").readText()
        assertTrue(script.contains("--no-start) START=0 ;;") && script.contains("systemctl daemon-reload && systemctl enable --now \"\$PKG\""))
    }

    @Test fun tunnelCommandWithTargetAndLocalPortIsReadyToRun() {
        val r = install("--tunnel-target", "deploy@server", "--local-port", "47951")
        assertEquals(r.out, 0, r.code)
        assertEquals("TUNNEL: $opts -N -L 47951:127.0.0.1:47920 deploy@server   → http://127.0.0.1:47951/mcp", r.line("TUNNEL:"))
        assertFalse(r.out.contains("<nutzer>") || r.out.contains("<server>"))
        // SSH-Port und =-Schreibweise
        val p = install("--tunnel-target=root@hetzner", "--local-port=47952", "--ssh-port", "2222")
        assertEquals("TUNNEL: $opts -p 2222 -N -L 47952:127.0.0.1:47920 root@hetzner   → http://127.0.0.1:47952/mcp", p.line("TUNNEL:"))
        // ungültige Werte → Abbruch vor jeder Änderung
        listOf(arrayOf("--tunnel-target", "-oProxyCommand=x"), arrayOf("--tunnel-target", "a b"), arrayOf("--local-port", "0"), arrayOf("--ssh-port", "x"))
            .forEach { a -> val e = install(*a); assertEquals(e.out, 2, e.code); assertTrue(e.calls.isEmpty()) }
    }

    @Test fun healthCheckFollowsFallbackPortAndFailsLoudly() {
        val moved = install("--local-port", "47951", listen = 47921)
        assertEquals(moved.out, 0, moved.code)
        assertEquals("PORT: 47921", moved.line("PORT:"))
        assertTrue(moved.out.contains("Ausweich-Port 47921"))
        assertTrue(moved.line("TUNNEL:")!!.contains("-L 47951:127.0.0.1:47921 "))
        val dead = install("--wait", "2", state = "failed")
        assertEquals(dead.out, 1, dead.code)
        assertEquals("STATUS: failed", dead.line("STATUS:"))
        assertTrue(dead.out.contains("java.lang.Error: kaputt"))
        assertNull("kein Token, kein Tunnel bei Fehlschlag", dead.line("TOKEN:") ?: dead.line("TUNNEL:"))
    }

    @Test fun startAndStopUseTheService() {
        fun render(t: String) = File("packaging/clone/$t").readText().replace("@PKG@", "claudia-clone-v03").replace("@PORT@", "47920")
        val start = render("start.sh.in"); val stop = render("stop.sh.in")
        listOf(start, stop).forEach { assertEquals(0, ProcessBuilder("sh", "-n", "-c", it).start().waitFor()) }
        assertTrue(start.contains("if [ -f /etc/systemd/system/claudia-clone-v03.service ]") && start.contains("\$S systemctl enable --now claudia-clone-v03"))
        assertTrue(stop.contains("\$S systemctl stop claudia-clone-v03"))
    }

    // ------------------------------------------------------------------ Mutter: kopierbare Befehle & Direkt-Upload

    @Test fun copyableServiceCommandPassesTunnelArguments() {
        val c = SecureClone("v03", secret, 0, "amd64", 47951)
        assertEquals("sudo ./claudia-clone-v03/install-service.sh --local-port 47951", c.serviceCommand)
        val known = c.copy(tunnelTarget = "deploy@server", sshPort = 2222)
        assertEquals("sudo ./claudia-clone-v03/install-service.sh --local-port 47951 --tunnel-target deploy@server --ssh-port 2222", known.serviceCommand)
        assertEquals("$opts -p 2222 -N -L 47951:127.0.0.1:47920 deploy@server", known.sshCommand)
        assertEquals("$opts -N -L 47951:127.0.0.1:47925 root@srv", c.copy(tunnelTarget = "root@srv", remotePort = 47925).sshCommand)
        // gespeichert und wieder gelesen
        assertEquals(known, SecureClone.parse(known.toJson()))
        // Einträge vor 0.9.18 (ohne self_start): alter Befehl, denn deren install-service.sh kennt die neuen Optionen nicht
        val old = SecureClone.parse(JSONObject(known.toJson().toString()).apply { remove("self_start"); remove("tunnel_target"); remove("ssh_port") })!!
        assertEquals("sudo ./claudia-clone-v03/install-service.sh && sudo systemctl enable --now claudia-clone-v03", old.serviceCommand)
        // lokaler Test-Klon: kein Tunnel
        assertEquals("sudo ./claudia-clone-l/install-service.sh --port 47931", SecureClone("l", secret, 0, "amd64", 47931, remotePort = 47931, local = true).serviceCommand)
    }

    @Test fun deployHandsTunnelArgumentsToInstallService() {
        val c = SecureClone("v03", secret, 0, "amd64", localPort = 47951)
        val remote = CloneBuild.deployCommands(c, File("claudia-clone-v03.tar.gz"), SshDest("deploy@server", 2222), File("l"))[2].last()
        assertTrue(remote, remote.contains("\$S ./claudia-clone-v03/install-service.sh --local-port 47951 --tunnel-target deploy@server --ssh-port 2222"))
        assertFalse("startet install-service.sh selbst", remote.contains("systemctl enable"))
        assertEquals(0, ProcessBuilder("sh", "-n", "-c", remote).start().waitFor())
        assertEquals(47921, CloneBuild.installedPort(listOf("Hinweis …", "STATUS: active", "PORT: 47921", "TOKEN: x")))
        assertNull(CloneBuild.installedPort(listOf("PORT: abc"))); assertEquals("failed", CloneBuild.installedStatus(listOf("STATUS: failed")))
        assertTrue(CloneBuild.diagnose(listOf("STATUS: failed"))!!.contains("journalctl"))
    }

    private fun mother(lines: List<String>, tunnelUp: Boolean): Pair<Claudia, MutableList<List<String>>> {
        val src = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText(""); File(this, CloneBuild.SCRIPT).writeText("") }
        val cfg = Config(tmp.newFolder()); cfg["clone_source_dir"] = src.path
        val home = tmp.newFolder(); val out = tmp.newFolder()
        val calls = CopyOnWriteArrayList<List<String>>()
        val runner = CloneBuild.Runner { cmd, _, _, onLine ->
            if (cmd.first() == "bash") { onLine("PAKET: " + File(out, "claudia-clone-${cmd[cmd.indexOf("--name") + 1]}.tar.gz").apply { writeText("p") }.path); 0 }
            else { calls += cmd; if (cmd.last().contains("install-service.sh")) lines.forEach(onLine); 0 }
        }
        val m = Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = SecureLock.NONE)
        m.cloneRunner = runner; m.deployWaitTries = 1; m.tunnelProbe = { tunnelUp }; apps += m
        return m to calls
    }

    @Test fun directUploadFollowsReportedPortAndRemembersTarget() {
        val (m, calls) = mother(listOf("STATUS: active", "PORT: 47921", "TOKEN: $secret"), tunnelUp = true)
        runBlocking { m.buildSecureClone("v03", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), deployTo = "deploy@server")!!.join() }
        val s = m.cloneBuild.value
        assertNull(s.error, s.error)
        assertEquals(4, calls.size)
        val lp = s.done!!.localPort
        assertTrue(calls[2].last(), calls[2].last().contains("install-service.sh --local-port $lp --tunnel-target deploy@server"))
        // Tunnel zeigt auf den gemeldeten Ausweich-Port
        assertTrue(calls[3].toString(), calls[3].containsAll(listOf("-L", "$lp:127.0.0.1:47921")))
        val stored = m.secureClones.list.value.single()
        assertEquals(47921, stored.remotePort); assertEquals("deploy@server", stored.tunnelTarget)
        assertEquals("$opts -N -L $lp:127.0.0.1:47921 deploy@server", stored.sshCommand)
        assertTrue(s.log.any { it.contains("Ausweich-Port 47921") })
    }

    @Test fun directUploadReportsUnreachableTunnelPort() {
        val (m, calls) = mother(listOf("STATUS: active", "PORT: 47920"), tunnelUp = false)
        runBlocking { m.buildSecureClone("v04", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), deployTo = "root@server")!!.join() }
        assertEquals(4, calls.size)
        val e = m.cloneBuild.value.error!!
        val lp = m.secureClones.list.value.single().localPort
        assertTrue(e, e.contains("Tunnel-Port 127.0.0.1:$lp ist nicht erreichbar") && e.contains("root@server"))
        assertFalse(e.contains("<nutzer>"))
    }
}
