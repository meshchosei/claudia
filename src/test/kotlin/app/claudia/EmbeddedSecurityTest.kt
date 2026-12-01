package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.Claudia.SettingsPage
import app.claudia.core.Config
import app.claudia.core.SecureLock
import app.claudia.core.SecureLock.Verdict
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpServer
import app.claudia.peer.CloneBuild
import app.claudia.peer.SecureCloneStore
import app.claudia.ui.CLONE_ARCH
import app.claudia.ui.CLONE_BUILD
import app.claudia.ui.CLONE_EXPIRY
import app.claudia.ui.CLONE_DELETE
import app.claudia.ui.CLONE_ADMIN
import app.claudia.ui.ADMIN_TAB
import app.claudia.ui.ADMIN_CLOSE
import app.claudia.ui.CLONE_DELETE_CONFIRM
import app.claudia.ui.BUILD_CLONE_TOGGLE
import app.claudia.ui.CLONE_NAME
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Abgesicherte Headless-Klone: eincompilierter Schlüssel, Zeitlimit, nur 127.0.0.1, keine LAN-Discovery, stille Ausgabe. */
class EmbeddedSecurityTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val servers = mutableListOf<McpServer>()
    @After fun tearDown() { apps.forEach { it.shutdown() }; servers.forEach { it.stop() } }

    private val key = "a1".repeat(32)                                               // 64 Hex-Zeichen = 256 Bit
    private val http = HttpClient.newHttpClient()
    private fun post(url: String, auth: String?, body: String = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""): HttpResponse<String> =
        http.send(HttpRequest.newBuilder(URI(url)).POST(HttpRequest.BodyPublishers.ofString(body))
            .apply { auth?.let { header("Authorization", "Bearer $it") } }.build(), HttpResponse.BodyHandlers.ofString())

    @Test fun normalBuildIsNotLockedAndGradleKnowsTheProperties() {
        assertEquals("", EmbeddedSecurity.SECRET); assertEquals(0L, EmbeddedSecurity.EXPIRES_AT); assertFalse(EmbeddedSecurity.STEALTH)
        assertFalse(EmbeddedSecurity.lock.active); assertFalse(EmbeddedSecurity.lock.quiet)
        val gradle = File("build.gradle.kts").readText()
        listOf("cloneSecret", "cloneExpiresAt", "cloneStealth", "generateEmbeddedSecurity", "EmbeddedSecurity.kt", "cloneDist").forEach { assertTrue(it, gradle.contains(it)) }
    }

    @Test fun lockVerdictsValidKeyWrongKeyAndExpiry() {
        val lock = SecureLock(key, expiresAt = 10_000)
        assertTrue(lock.active && lock.quiet)
        assertEquals(Verdict.OK, lock.check("Bearer $key", now = 9_999))
        assertEquals(200, lock.check("bearer  $key ", now = 0).status)
        assertEquals(Verdict.UNAUTHORIZED, lock.check("Bearer ${key.dropLast(1)}0", now = 0)); assertEquals(401, Verdict.UNAUTHORIZED.status)
        assertEquals(Verdict.UNAUTHORIZED, lock.check(null, now = 0)); assertEquals(Verdict.UNAUTHORIZED, lock.check(key, now = 0))
        assertEquals(Verdict.EXPIRED, lock.check("Bearer $key", now = 10_001)); assertEquals(403, Verdict.EXPIRED.status)
        assertFalse(SecureLock(key, 0).expired(Long.MAX_VALUE))                        // 0 = unbegrenzt
        assertFalse(SecureLock.matches("Bearer kurz", "kurz"))                            // zu kurze Schlüssel gelten nie
        val a = SecureLock.newSecret(); val b = SecureLock.newSecret()
        assertTrue(Regex("^[0-9a-f]{64}$").matches(a)); assertNotEquals(a, b)
        assertTrue(SecureLock(null, stealth = true).quiet); assertFalse(SecureLock(null, stealth = true).active)
    }

    @Test fun serverAcceptsOnlyTheEmbeddedKeyAndRejectsEverythingAfterExpiry() {
        var now = 1_000L
        val expired = AtomicInteger()
        val s = McpServer({ "eigenes-zufalls-token-".repeat(2) }, { emptyList() }, port = 0, extraTokens = { listOf("team-token-".repeat(3)) },
            now = { now }, lock = SecureLock(key, expiresAt = 5_000), onExpired = { expired.incrementAndGet() }).also { servers += it }
        s.start()
        assertFalse(s.boundLan)
        assertEquals(200, post(s.url, key).statusCode())                                // gültiger Schlüssel
        val wrong = post(s.url, key.replace('a', 'b'))
        assertEquals(401, wrong.statusCode()); assertEquals("""{"error":"unauthorized"}""", wrong.body())
        assertEquals(401, post(s.url, "eigenes-zufalls-token-".repeat(2)).statusCode())  // kein eigenes Token
        assertEquals(401, post(s.url, "team-token-".repeat(3)).statusCode())             // kein Team-Token
        assertEquals(401, post(s.url, null).statusCode())
        now = 5_001                                                                        // Zeitlimit abgelaufen
        val r = post(s.url, key)
        assertEquals(403, r.statusCode()); assertEquals("""{"error":"expired"}""", r.body())
        assertEquals(403, post(s.url, null).statusCode())
        assertEquals(1, expired.get())                                                     // Beenden nur einmal angestoßen
    }

    private fun clone(lock: SecureLock, bindAll: Boolean = false, cfg: Config = Config(tmp.newFolder())): Claudia {
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = File(tmp.root, "inst-${apps.size}"),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, lock = lock, bindAll = bindAll).also { apps += it }
    }

    @Test fun cloneUsesOnlyTheKeyNoLanDiscoveryAndBindsLocallyUnlessBindAll() {
        val cfg = Config(tmp.newFolder("cfg"))
        cfg.teamSecret = "team-secret-mit-genug-zeichen"; cfg.lanMode = true                 // selbst gespeicherter LAN-Modus zählt nicht
        val c = clone(SecureLock(key, stealth = true), cfg = cfg)
        c.start()
        assertTrue(c.server.running); assertFalse(c.server.boundLan); assertFalse(c.lan.running)
        assertEquals(200, post(c.server.url, key).statusCode())
        assertEquals(401, post(c.server.url, c.team()!!.token).statusCode())
        assertFalse("kein eigenes Zufalls-Token erzeugt", File(cfg.dir, "config.properties").readText().contains("mcp_token"))
        assertFalse("Schlüssel nicht im Instanz-Verzeichnis", File(tmp.root, "inst-0").listFiles().orEmpty().any { it.readText().contains(key) })
        c.setLanMode(true); assertFalse(c.server.boundLan)
        val all = clone(SecureLock(key), bindAll = true)
        assertTrue(all.startServer()); assertTrue(all.server.boundLan)
        // Headless: --bind-all wird erkannt, im abgesicherten Klon auch ohne --headless
        assertEquals(Headless.Options(bindAll = true), Headless.parse(arrayOf("--headless", "--bind-all")))
        assertEquals(Headless.Options(port = 47999, fixedPort = true), Headless.parse(arrayOf("--port", "47999"), implicit = true))
        assertNull(Headless.parse(arrayOf("--port", "47999")))
    }

    @Test fun quietOutputShowsOnlyTheVersion() {
        val v = "CLAUDiA ${AppVersion.NAME}\n"
        val locked = SecureLock(key); val stealth = SecureLock(null, stealth = true)
        for (l in listOf(locked, stealth)) for (a in listOf("--help", "-h", "--version")) assertEquals(a, v, cliText(arrayOf(a), l))
        assertTrue(cliText(arrayOf("--help"), SecureLock.NONE)!!.contains("--headless"))
        assertTrue(cliText(arrayOf("--version"), SecureLock.NONE)!!.startsWith(Banner.TEXT))
        assertNull(cliText(arrayOf("--headless"), locked))
        // Headless: abgelaufener Klon startet nicht und schreibt nur die Version; falsche Option → nur Version, Exit 2
        val out = StringBuilder()
        assertEquals(0, Headless.run(arrayOf("--headless", "--port", "0"), SecureLock(key, expiresAt = 1), out::append))
        assertEquals(v, out.toString())
        out.clear()
        assertEquals(2, Headless.run(arrayOf("--headless", "--gibts-nicht"), locked, out::append))
        assertEquals(v, out.toString())
        assertFalse(Banner.quiet().contains("/")); assertFalse(Banner.quiet().contains("token", ignoreCase = true))
    }

    @Test fun expiryWatchEndsTheCloneWithoutAnyRequest() {
        val done = CountDownLatch(1)
        Headless.expiryWatch(SecureLock(key, expiresAt = System.currentTimeMillis() + 150)) { done.countDown() }
        assertTrue(done.await(3, TimeUnit.SECONDS))
    }

    // ------------------------------------------------------------------ „Abgesicherten Headless-Klon bauen“

    private fun sources(): File = tmp.newFolder("quellen").apply {
        File(this, "build.gradle.kts").writeText("// test"); File(this, CloneBuild.SCRIPT).writeText("#!/bin/sh\n")
    }

    private class FakeRunner(val exit: Int = 0) : CloneBuild.Runner {
        var cmd: List<String> = emptyList(); var env: Map<String, String> = emptyMap()
        override fun run(cmd: List<String>, env: Map<String, String>, dir: File, onLine: (String) -> Unit): Int {
            this.cmd = cmd; this.env = env
            onLine("Baue …"); val out = cmd[cmd.indexOf("--out") + 1]
            if (exit == 0) { onLine("PAKET: $out/claudia-clone-${cmd[cmd.indexOf("--name") + 1]}.tar.gz"); onLine("SCHLÜSSEL: ${env["CLONE_SECRET"]}") }
            return exit
        }
    }

    @Test fun buildStoresKeyExpiryAndTunnelOnlyInThisClaudia() {
        val cfg = Config(tmp.newFolder("cfg")); cfg["clone_source_dir"] = sources().path
        val c = clone(SecureLock.NONE, cfg = cfg)
        val fake = FakeRunner(); c.cloneRunner = fake
        val now = 1_800_000_000_000L
        runBlocking { c.buildSecureClone("Hetzner 1", CloneBuild.Expiry.WEEK, "amd64", deb = true, out = tmp.newFolder("out"), now = now)!!.join() }
        val secret = fake.env.getValue("CLONE_SECRET")
        assertTrue(Regex("^[0-9a-f]{64}$").matches(secret))
        assertFalse("Schlüssel nie als Argument", fake.cmd.any { it.contains(secret) })
        assertEquals((now + 7 * 86_400_000L).toString(), fake.cmd[fake.cmd.indexOf("--expires") + 1])
        assertTrue(fake.cmd.containsAll(listOf("--name", "hetzner-1", "--arch", "amd64", "--deb")))
        val s = c.cloneBuild.value
        assertFalse(s.running); assertNull(s.error); assertFalse("Schlüssel nicht im Log", s.log.any { it.contains(secret) })
        val stored = c.secureClones.list.value.single()
        assertEquals(secret, stored.secret); assertEquals(now + 7 * 86_400_000L, stored.expiresAt); assertEquals(SecureCloneStore.FIRST_LOCAL_PORT, stored.localPort)
        assertEquals("ssh -N -L 47950:127.0.0.1:47920 <nutzer>@<server>", stored.sshCommand)
        val f = File(cfg.dir, "secure_clones.json")
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())))
        assertEquals(secret, SecureCloneStore(f).list.value.single().secret)                   // dauerhaft
        // als Remote-Klon über den Tunnel eingetragen – nur diese CLAUDiA kennt den Schlüssel
        val remote = c.remotes.list.value.single()
        assertEquals("http://127.0.0.1:47950/mcp", remote.url); assertEquals(secret, remote.token)
        // zweiter Klon → nächster Tunnel-Port, unbegrenzt = "never"
        runBlocking { c.buildSecureClone("zweiter", CloneBuild.Expiry.NEVER, "arm64", deb = false, out = tmp.newFolder("out2"), now = now)!!.join() }
        assertEquals("never", fake.cmd[fake.cmd.indexOf("--expires") + 1])
        assertEquals(47951, c.secureClones.list.value.first { it.name == "zweiter" }.localPort)
        c.forgetSecureClone("hetzner-1")
        assertEquals(listOf("zweiter"), c.secureClones.list.value.map { it.name }); assertEquals(1, c.remotes.list.value.size)
        // Fehler: Bau scheitert, Quellen fehlen, .deb für arm64, Name zu kurz
        c.cloneRunner = FakeRunner(exit = 1)
        runBlocking { c.buildSecureClone("dritter", CloneBuild.Expiry.HOUR, "amd64", false, tmp.newFolder("o3"))!!.join() }
        assertEquals("Bau fehlgeschlagen (Exit-Code 1)", c.cloneBuild.value.error); assertEquals(1, c.secureClones.list.value.size)
        assertNull(c.buildSecureClone("x", CloneBuild.Expiry.HOUR, "amd64", false)); assertTrue(c.cloneBuild.value.error!!.startsWith("Name"))
        assertNull(c.buildSecureClone("arm-box", CloneBuild.Expiry.HOUR, "arm64", true)); assertEquals(".deb gibt es nur für amd64", c.cloneBuild.value.error)
        cfg["clone_source_dir"] = tmp.newFolder("leer").path
        assertNull(CloneBuild.sourceDir(cfg, home = tmp.newFolder("home")))
        assertNull(c.buildSecureClone("vierter", CloneBuild.Expiry.HOUR, "amd64", false)); assertTrue(c.cloneBuild.value.error!!.contains("clone_source_dir"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun buildButtonInClonesAndMemory() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val cfg = Config(tmp.newFolder("cfg")); cfg["clone_source_dir"] = sources().path
        val c = clone(SecureLock.NONE, cfg = cfg)
        val fake = FakeRunner(); c.cloneRunner = fake
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(CLONE_NAME).assertDoesNotExist()                         // Aktion ist zugeklappt
        onNodeWithContentDescription(BUILD_CLONE_TOGGLE).performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(CLONE_NAME).performScrollTo().performTextInput("vps-frankfurt")
        onNodeWithContentDescription(CLONE_EXPIRY + "24 Stunden").performScrollTo().performClick()
        onNodeWithContentDescription(CLONE_ARCH + "arm64").performScrollTo().performClick()
        onNodeWithContentDescription(CLONE_BUILD).performScrollTo().performClick()
        runBlocking { repeat(100) { if (c.secureClones.list.value.isEmpty()) kotlinx.coroutines.delay(20) } }
        waitForIdle()
        assertEquals("arm64", c.secureClones.list.value.single().arch)
        assertTrue(fake.cmd.containsAll(listOf("--name", "vps-frankfurt", "--arch", "arm64")) && "--deb" !in fake.cmd)
        onNodeWithText("claudia-clone-vps-frankfurt").assertExists()                       // in der einen Klon-Liste
        onNodeWithContentDescription(CLONE_ADMIN + "claudia-clone-vps-frankfurt").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Klon-Steuerung").performClick(); waitForIdle()
        onNodeWithText("ssh -N -L 47950:127.0.0.1:47920 <nutzer>@<server>").assertExists()
        onNodeWithContentDescription(ADMIN_CLOSE).performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_DELETE + "claudia-clone-vps-frankfurt").performScrollTo().performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(CLONE_DELETE_CONFIRM).performClick(); waitForIdle()
        assertTrue(c.secureClones.list.value.isEmpty()); assertTrue(c.remotes.list.value.isEmpty())
        onNodeWithText("claudia-clone-vps-frankfurt").assertDoesNotExist()
    }

    @Test fun scriptValidatesInputsAndNeverPrintsTheKeyInDryRun() {
        val bash = listOf("/bin/bash", "/usr/bin/bash").firstOrNull { File(it).canExecute() }
        assumeTrue(bash != null)
        fun run(vararg a: String, secret: String? = key): Pair<Int, String> {
            val p = ProcessBuilder(listOf(bash!!, "build-secure-clone.sh") + a).redirectErrorStream(true)
                .apply { environment().remove("CLONE_SECRET"); secret?.let { environment()["CLONE_SECRET"] = it } }.start()
            return p.waitFor() to p.inputStream.bufferedReader().readText()
        }
        assertEquals(0, ProcessBuilder(bash, "-n", "build-secure-clone.sh").start().waitFor())
        val (ok, plan) = run("--name", "Test_1", "--expires", "7d", "--arch", "amd64", "--deb", "--dry-run")
        assertEquals(plan, 0, ok)
        assertTrue(plan, plan.contains("claudia-clone-test-1 arch=amd64") && plan.contains("deb=1") && plan.contains("tasks=cloneDist packageDeb"))
        assertFalse(plan.contains(key))
        assertTrue(run("--name", "abc", "--dry-run").second.contains("expiresAt=0"))
        assertEquals(2, run("--name", "x", "--dry-run").first)
        assertEquals(2, run("--name", "abc", "--arch", "arm64", "--deb", "--dry-run").first)
        assertEquals(2, run("--name", "abc", "--expires", "gestern", "--dry-run").first)
        assertEquals(2, run("--name", "abc", "--dry-run", secret = "zu-kurz").first)
        assertTrue(run("--help").second.contains("--expires"))
    }
}
