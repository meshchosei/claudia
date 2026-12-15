package app.claudia

import app.claudia.channel.ChannelType
import app.claudia.core.CloneHandover
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.peer.CloneState
import app.claudia.peer.LocalClones
import app.claudia.ui.activeChannelLines
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties

/** Start, Pause/Fortsetzen und Status lokaler Klone sowie die Kanal-Übersicht in den Einstellungen. */
class CloneControlTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private class Fake : CloneBuild.Runner {
        override fun run(cmd: List<String>, env: Map<String, String>, dir: File, onLine: (String) -> Unit): Int {
            onLine("PAKET: " + cmd[cmd.indexOf("--out") + 1] + "/claudia-clone-" + cmd[cmd.indexOf("--name") + 1] + ".tar.gz"); return 0
        }
    }

    private val ntfy = mapOf("server_url" to "https://ntfy.example.org", "topic" to "claudia-schwester-9", "model" to "OPENROUTER:gratis/modell")

    private fun mother(): Claudia {
        val cfg = Config(tmp.newFolder())
        val src = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText("//"); File(this, CloneBuild.SCRIPT).writeText("# CLONE_CONFIG\n") }
        cfg["clone_source_dir"] = src.path
        cfg["provider.openrouter.key"] = "sk-or-test-1234567890"
        cfg["provider.groq.key"] = "gsk-test-0987654321"
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.cloneRunner = Fake() }
    }

    private fun buildLocal(c: Claudia, out: File = tmp.newFolder()) {
        runBlocking { c.buildSecureClone("lokal-ntfy", CloneBuild.Expiry.NEVER, "amd64", false, out, target = CloneBuild.Target.LOCAL,
            handover = CloneHandover(setOf(ChannelType.NTFY), overrides = mapOf(ChannelType.NTFY to ntfy)), portFree = { true })!!.join() }
        assertNotNull(c.secureClones.list.value.firstOrNull { it.name == "lokal-ntfy" })
    }

    private fun props(f: File) = Properties().apply { f.inputStream().use { load(it) } }

    @Test fun pauseAndResumeSwitchTheCloneChannelsAndRewriteItsConfig() {
        val c = mother(); buildLocal(c)
        val clone = { c.secureClones.list.value.first { it.name == "lokal-ntfy" } }
        assertEquals(CloneState.STOPPED, c.cloneState(clone()))
        runBlocking { c.toggleCloneChannels("lokal-ntfy")!!.join() }
        assertTrue(clone().spec!!.paused)
        val file = File(LocalClones.dataDir(clone()), "config.properties")
        assertEquals("false", props(file).getProperty("channel.ntfy.enabled"))
        assertEquals("true", props(file).getProperty("channel.ntfy.auto_reply"))
        runBlocking { c.toggleCloneChannels("lokal-ntfy")!!.join() }
        assertFalse(clone().spec!!.paused)
        assertEquals("true", props(file).getProperty("channel.ntfy.enabled"))
        runBlocking { c.toggleCloneChannels("lokal-ntfy")!!.join() }
        assertTrue(app.claudia.peer.SecureCloneStore(c.secureClones.file).list.value.first().spec!!.paused)
        assertEquals(CloneState.PAUSED, LocalClones.state(clone(), reachable = true))
        assertEquals(CloneState.RUNNING, LocalClones.state(clone().let { it.copy(spec = it.spec!!.copy(paused = false)) }, reachable = true))
    }

    @Test fun startHandsOverConfigWithKeysOfTheChosenProviderAndLogsStatus() {
        val c = mother(); buildLocal(c)
        val clone = c.secureClones.list.value.first()
        val bin = File(LocalClones.packageDir(clone), "bin/${clone.pkg}").apply { parentFile.mkdirs(); writeText("#!/bin/sh\n") }
        var started: List<String>? = null
        c.localClones = LocalClones(spawner = { cmd, _ -> started = cmd; 0 })
        runBlocking { c.startLocalClone("lokal-ntfy", waitMs = 0)!!.join() }
        assertEquals(listOf(bin.path, "--config-dir", LocalClones.dataDir(clone).path, "--port", clone.localPort.toString(), "--strict-port"), started)
        val p = props(File(LocalClones.dataDir(clone), "config.properties"))
        assertEquals("true", p.getProperty("channel.ntfy.enabled"))
        assertEquals("true", p.getProperty("channel.ntfy.auto_reply"))
        assertEquals("claudia-schwester-9", p.getProperty("channel.ntfy.topic"))
        assertEquals("sk-or-test-1234567890", p.getProperty("provider.openrouter.key"))
        assertNull("Keys anderer Anbieter bleiben hier", p.getProperty("provider.groq.key"))
        val log = File(LocalClones.dataDir(clone), LocalClones.LOG).readText()
        assertTrue(log, log.contains("ntfy · KI-Antwort AN"))
        assertTrue(log, log.contains("API: Key für das gewählte Modell vorhanden"))
        assertFalse("keine Geheimnisse im Log", log.contains("sk-or-test") || log.contains(clone.secret))
    }

    @Test fun missingApiKeyIsReportedInTheCloneLog() {
        val c = mother(); c.config["provider.openrouter.key"] = null; buildLocal(c)
        val clone = c.secureClones.list.value.first()
        File(LocalClones.packageDir(clone), "bin/${clone.pkg}").apply { parentFile.mkdirs(); writeText("#!/bin/sh\n") }
        c.localClones = LocalClones(spawner = { _, _ -> 0 })
        runBlocking { c.startLocalClone("lokal-ntfy", waitMs = 0)!!.join() }
        assertTrue(LocalClones().logTail(clone).joinToString("\n").contains("API: Key fehlt für OPENROUTER"))
    }

    @Test fun channelOverviewListsOwnAndCloneChannels() {
        val c = mother(); buildLocal(c)
        assertTrue(activeChannelLines(c).any { it.startsWith("Klon „lokal-ntfy“: ntfy aktiv") })
        runBlocking { c.toggleCloneChannels("lokal-ntfy")!!.join() }
        assertTrue(activeChannelLines(c).any { it.contains("lokal-ntfy") && it.endsWith("pausiert") })
        assertTrue(activeChannelLines(c).first().startsWith("Diese Instanz"))
    }

    @Test fun headlessAcceptsConfigDir() {
        assertEquals("/tmp/x", Headless.parse(arrayOf("--headless", "--config-dir", "/tmp/x"))!!.configDir)
        assertEquals("/tmp/y", Headless.parse(arrayOf("--headless", "--config-dir=/tmp/y"))!!.configDir)
        assertThrows(IllegalArgumentException::class.java) { Headless.parse(arrayOf("--headless", "--config-dir")) }
    }
}
