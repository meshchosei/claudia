package app.claudia

import androidx.compose.ui.test.*
import app.claudia.channel.ChannelType
import app.claudia.core.CloneHandover
import app.claudia.core.Config
import app.claudia.core.SelfWipeService
import app.claudia.core.SetupBackup
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.ui.*
import app.claudia.Claudia.SettingsPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/** Welche Kanäle und Wipe-Regeln ein Klon-Paket bzw. Setup-Archiv mitbekommt. */
class CloneHandoverTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val now = 1_800_000_000_000L
    private val pin = "geheime-pin-123"

    /** Hauptinstanz mit allen Kanälen außer ntfy. */
    private fun mainConfig(): Config = Config(tmp.newFolder()).apply {
        update(mapOf(
            "channel.matrix.enabled" to "true", "channel.matrix.access_token" to "matrix-token",
            "channel.telegram.enabled" to "true", "channel.telegram.token" to "tg-token", "channel.telegram.allowed_senders" to "42",
            "channel.matrix.homeserver_url" to "https://matrix.example.org", "channel.matrix.default_room_id" to "!haupt:example.org",
            "channel.email.enabled" to "true", "channel.email.password" to "mail=pass: wort",
            "channel.email.imap_host" to "imap.example.org", "channel.email.smtp_host" to "smtp.example.org",
            "channel.email.user" to "haupt@example.org", "channel.email.address" to "absender@example.org",
            "channel.meshcore.enabled" to "true", "channel.meshcore.server" to "meshchosei",
            "mcp.server.meshchosei.url" to "http://127.0.0.1:1/mcp", "mcp.server.andere.url" to "http://127.0.0.1:2/mcp",
            "openrouter_api_key" to "or-key", "clone.wipe.pin" to "pin-der-hauptinstanz"))
    }

    @Test fun preselectionIsEveryConfiguredChannelExceptMeshCore() {
        val cfg = mainConfig()
        assertEquals(setOf(ChannelType.MATRIX, ChannelType.TELEGRAM, ChannelType.EMAIL, ChannelType.MESHCORE), CloneHandover.configured(cfg))
        assertEquals(setOf(ChannelType.MATRIX, ChannelType.TELEGRAM, ChannelType.EMAIL), CloneHandover.preselected(cfg))
        assertTrue(CloneHandover.preselected(Config(tmp.newFolder())).isEmpty())
    }

    @Test fun onlySelectedChannelsAndGivenWipeRulesAreTakenOver() {
        val cfg = mainConfig()
        val s = CloneHandover(setOf(ChannelType.EMAIL, ChannelType.MATRIX), " 72h ", " $pin ").settings(cfg)
        assertEquals("mail=pass: wort", s["channel.email.password"])
        assertEquals("matrix-token", s["channel.matrix.access_token"])
        assertTrue(s.keys.filter { it.startsWith("channel.") }.all { it.startsWith("channel.email.") || it.startsWith("channel.matrix.") })
        assertEquals("72h", s[SelfWipeService.EXPIRES_KEY]); assertEquals(pin, s[SelfWipeService.PIN_KEY])

        // ohne Angaben keine Wipe-Schlüssel – auch nicht die der Hauptinstanz
        val plain = CloneHandover(setOf(ChannelType.EMAIL)).settings(cfg)
        assertTrue(plain.keys.none { it.startsWith("clone.") })

        val mesh = CloneHandover(setOf(ChannelType.MESHCORE)).settings(cfg)
        assertEquals("http://127.0.0.1:1/mcp", mesh["mcp.server.meshchosei.url"])
        assertFalse(mesh.containsKey("mcp.server.andere.url"))

        val seed = CloneHandover(setOf(ChannelType.EMAIL), wipePin = pin).writeSeed(cfg)
        try {
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(seed.toPath())))
            assertEquals("mail=pass: wort", load(seed).getProperty("channel.email.password"))
        } finally { seed.delete() }
        assertFalse(CloneHandover(wipePin = pin).toString().contains(pin))
    }

    @Test fun uselessOrDangerousInputsAreRejected() {
        val cfg = mainConfig()
        val tg = setOf(ChannelType.TELEGRAM)
        fun problem(h: CloneHandover, buildExpiry: Long = 0) = h.problem(cfg, buildExpiry, now)
        assertNull(problem(CloneHandover(tg, "72h", pin)))
        assertNull(problem(CloneHandover(expiresAt = "2099-01-01T00:00:00Z")))
        assertNotNull(problem(CloneHandover(expiresAt = "bald")))
        assertNotNull(problem(CloneHandover(expiresAt = "2001-01-01T00:00:00Z")))
        // Ablaufzeit nach dem Zeitlimit: kein Fehler mehr – fitTo zieht sie auf eine Minute vor das Zeitlimit vor
        val late = CloneHandover(expiresAt = "24h").fitTo(now + 3_600_000, now)
        assertEquals(java.time.Instant.ofEpochMilli(now + 3_540_000).toString(), late.expiresAt)
        assertNull(problem(late, now + 3_600_000))
        assertNull(problem(CloneHandover(expiresAt = "72"), now + 3_600_000))
        assertNull(problem(CloneHandover(expiresAt = "1h"), now + 86_400_000))
        assertNotNull(problem(CloneHandover(tg, wipePin = "kurz")))
        assertNotNull("PIN ohne Kanal", problem(CloneHandover(wipePin = pin)))
        assertNotNull("E-Mail ohne erlaubte Absender nimmt nichts an", problem(CloneHandover(setOf(ChannelType.EMAIL), wipePin = pin)))
    }

    // ------------------------------------------------------------------ eigene Ziele der Schwester

    @Test fun sisterGetsItsOwnTargetsAndTheMainInstanceStaysUnchanged() {
        val cfg = mainConfig().apply { update(mapOf("channel.ntfy.topic" to "haupt-thema", "channel.ntfy.token" to "tk-haupt")) }
        val before = HashMap(cfg.all())
        val handover = CloneHandover(setOf(ChannelType.NTFY, ChannelType.EMAIL, ChannelType.MATRIX), overrides = mapOf(
            ChannelType.NTFY to mapOf("topic" to " claudia-schwester-1 ", "server_url" to "https://ntfy.example.org"),
            ChannelType.EMAIL to mapOf("user" to "schwester@example.org", "password" to " eigenes ", "subject_filter" to "[S]"),
            ChannelType.MATRIX to mapOf("default_room_id" to "https://matrix.to/#/%21neu%3Aexample.org?via=example.org"),
            ChannelType.TELEGRAM to mapOf("token" to "nicht-gewählt")))
        val s = handover.settings(cfg)
        assertEquals("true", s["channel.ntfy.enabled"]); assertEquals("claudia-schwester-1", s["channel.ntfy.topic"])
        assertEquals("https://ntfy.example.org", s["channel.ntfy.server_url"])
        assertNull("Token der Hauptinstanz nicht an einen fremden Server", s["channel.ntfy.token"])
        assertEquals("schwester@example.org", s["channel.email.user"]); assertEquals(" eigenes ", s["channel.email.password"])
        assertEquals("[S]", s["channel.email.subject_filter"]); assertNull(s["channel.email.address"])
        assertEquals("!neu:example.org", s["channel.matrix.default_room_id"])
        assertEquals("matrix-token", s["channel.matrix.access_token"])
        assertNull(s["channel.telegram.token"])
        assertEquals(before, HashMap(cfg.all()))
        assertFalse(handover.toString().contains("eigenes"))
    }

    @Test fun channelsUnusedByTheMainInstanceNeedTheirOwnValues() {
        val cfg = Config(tmp.newFolder())
        val empty = CloneHandover(setOf(ChannelType.NTFY))
        assertNotNull(empty.problem(cfg, 0, now))
        val own = empty.copy(overrides = mapOf(ChannelType.NTFY to mapOf("topic" to "claudia-schwester-2")), wipePin = pin)
        assertNull(own.problem(cfg, 0, now))
        assertEquals("true", own.settings(cfg)["channel.ntfy.enabled"])

        val token = mapOf("token" to "t")
        val tg = CloneHandover(setOf(ChannelType.TELEGRAM), wipePin = pin, overrides = mapOf(ChannelType.TELEGRAM to token))
        assertNotNull("ohne Chat-IDs kein /wipe", tg.problem(cfg, 0, now))
        assertNull(tg.copy(overrides = mapOf(ChannelType.TELEGRAM to token + ("allowed_senders" to "7"))).problem(cfg, 0, now))

        val mesh = CloneHandover(setOf(ChannelType.MESHCORE), overrides = mapOf(ChannelType.MESHCORE to mapOf("server" to "http://10.0.0.2/mcp")))
        assertEquals("http://10.0.0.2/mcp", mesh.settings(cfg)["channel.meshcore.server"])
        assertTrue(cfg.all().keys.none { it.startsWith("channel.") })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun cloneFormTakesOwnTargetsForAnUnusedChannel() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = mother(mainConfig())
        val runner = Recorder(); c.cloneRunner = runner
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(BUILD_CLONE_TOGGLE).performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(cloneTargetField(ChannelType.NTFY, "Thema")).assertDoesNotExist()
        onNodeWithContentDescription(CLONE_CHANNEL + "ntfy").performScrollTo().performClick()
        onNodeWithContentDescription(cloneTargetField(ChannelType.NTFY, "Thema")).performScrollTo().performTextInput("claudia-schwester-ui")
        onNodeWithContentDescription(cloneTargetField(ChannelType.EMAIL, "Betreff-Filter")).performScrollTo().performTextInput("[Schwester]")
        onNodeWithContentDescription(CLONE_NAME).performScrollTo().performTextInput("vps-ziel")
        onNodeWithContentDescription(CLONE_BUILD).performScrollTo().performClick()
        runBlocking { repeat(100) { if (runner.seed == null) kotlinx.coroutines.delay(20) } }
        val seed = runner.seed!!
        assertEquals("claudia-schwester-ui", seed.getProperty("channel.ntfy.topic"))
        assertEquals("true", seed.getProperty("channel.ntfy.enabled"))
        assertEquals("[Schwester]", seed.getProperty("channel.email.subject_filter"))
        assertNull(c.config["channel.ntfy.topic"]); assertNull(c.config["channel.email.subject_filter"])
    }

    // ------------------------------------------------------------------ Klon-Bau

    private class Recorder : CloneBuild.Runner {
        var env: Map<String, String> = emptyMap(); var seed: Properties? = null
        override fun run(cmd: List<String>, env: Map<String, String>, dir: File, onLine: (String) -> Unit): Int {
            this.env = env
            seed = env["CLONE_CONFIG"]?.let { path -> Properties().apply { File(path).inputStream().use { load(it) } } }
            onLine("PAKET: ${cmd[cmd.indexOf("--out") + 1]}/claudia-clone-${cmd[cmd.indexOf("--name") + 1]}.tar.gz")
            return 0
        }
    }

    private fun mother(cfg: Config, script: String = "# CLONE_CONFIG\n"): Claudia {
        val src = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText("//"); File(this, CloneBuild.SCRIPT).writeText(script) }
        cfg["clone_source_dir"] = src.path
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it }
    }

    private fun build(c: Claudia, name: String, handover: CloneHandover, target: CloneBuild.Target = CloneBuild.Target.SERVER) =
        c.buildSecureClone(name, CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), target = target, handover = handover, portFree = { true })

    @Test fun buildHandsTheSeedToTheScriptAndDeletesIt() {
        val c = mother(mainConfig())
        val runner = Recorder(); c.cloneRunner = runner
        runBlocking { build(c, "mit-kanal", CloneHandover(setOf(ChannelType.EMAIL, ChannelType.MATRIX), "72h"))!!.join() }
        val seed = runner.seed!!
        assertEquals("matrix-token", seed.getProperty("channel.matrix.access_token"))
        assertEquals("72h", seed.getProperty(SelfWipeService.EXPIRES_KEY))
        assertNull(seed.getProperty("channel.meshcore.enabled")); assertNull(seed.getProperty("channel.telegram.token"))
        assertEquals("Anbieter-Key des Modells wandert mit", "or-key", seed.getProperty("openrouter_api_key"))
        assertFalse("Datei nach dem Bau gelöscht", File(runner.env.getValue("CLONE_CONFIG")).exists())

        runBlocking { build(c, "ohne-alles", CloneHandover())!!.join() }
        assertFalse(runner.env.containsKey("CLONE_CONFIG"))

        assertNull(build(c, "lokal-test", CloneHandover(expiresAt = "72h"), CloneBuild.Target.LOCAL))
        assertNull(build(c, "kurze-pin", CloneHandover(setOf(ChannelType.TELEGRAM), wipePin = "kurz")))
        val old = mother(mainConfig(), script = "#!/bin/sh\n").apply { cloneRunner = runner }
        assertNull("altes Bau-Skript würde die Auswahl still verwerfen", build(old, "alt-quelle", CloneHandover(setOf(ChannelType.MATRIX))))
    }

    @Test fun buildAcceptsPlainHoursEvenBeyondTheTimeLimit() {
        val c = mother(mainConfig())
        val runner = Recorder(); c.cloneRunner = runner
        val pin = "geheim-1234"
        val tg = setOf(ChannelType.TELEGRAM)
        listOf("72", "72h", "3d").forEach { raw ->
            // Zeitlimit unbegrenzt: Wert kommt unverändert (als Stunden) ins Paket
            runBlocking { c.buildSecureClone("frei-$raw", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(), handover = CloneHandover(tg, raw, pin), portFree = { true })!!.join() }
            assertEquals(raw, "72h", runner.seed!!.getProperty(SelfWipeService.EXPIRES_KEY))
        }
        // Zeitlimit 24 Stunden, Ablaufzeit 72: kein Abbruch, die Bereinigung wird vor das Zeitlimit gezogen
        val now = System.currentTimeMillis()
        val job = c.buildSecureClone("knapp", CloneBuild.Expiry.DAY, "amd64", false, tmp.newFolder(), now = now, handover = CloneHandover(tg, "72", pin), portFree = { true })
        assertNotNull(c.cloneBuild.value.error, job)
        runBlocking { job!!.join() }
        assertEquals(java.time.Instant.ofEpochMilli(now + 86_400_000 - 60_000).toString(), runner.seed!!.getProperty(SelfWipeService.EXPIRES_KEY))
        assertTrue(c.cloneBuild.value.log.toString(), c.cloneBuild.value.log.any { "vorgezogen" in it })
        assertEquals("72", c.secureClones.list.value.first { it.name == "knapp" }.spec!!.handover.expiresAt)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun cloneFormShowsCheckboxesAndBuildsWithTheSelection()= runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = mother(mainConfig())
        val runner = Recorder(); c.cloneRunner = runner
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(BUILD_CLONE_TOGGLE).performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(CLONE_CHANNEL + "Matrix").assertIsSelected()
        onNodeWithContentDescription(CLONE_CHANNEL + "MeshCore").assertIsNotSelected()
        onNodeWithContentDescription(CLONE_CHANNEL + "ntfy").assertIsNotSelected().assertIsEnabled()
        onNodeWithContentDescription(CLONE_CHANNEL + "Telegram").performScrollTo().performClick()
        onNodeWithContentDescription(CLONE_WIPE_EXPIRY).performScrollTo().performTextInput("48h")
        onNodeWithContentDescription(CLONE_NAME).performScrollTo().performTextInput("vps-test")
        onNodeWithContentDescription(CLONE_BUILD).performScrollTo().performClick()
        runBlocking { repeat(100) { if (runner.seed == null) kotlinx.coroutines.delay(20) } }
        val seed = runner.seed!!
        assertEquals("48h", seed.getProperty(SelfWipeService.EXPIRES_KEY))
        assertEquals("true", seed.getProperty("channel.email.enabled"))
        assertNull(seed.getProperty("channel.telegram.token")); assertNull(seed.getProperty("channel.meshcore.enabled"))
    }

    // ------------------------------------------------------------------ Setup-Export

    @Test fun setupExportLeavesOutUncheckedChannelsAndNeverCarriesWipeRules() {
        val cfg = mainConfig()
        fun exported(channels: Set<ChannelType>?): Properties {
            val zip = File(tmp.newFolder(), "setup.zip")
            SetupBackup.export(cfg, zip, SetupBackup.KeyMode.OMIT, channels = channels)
            return ZipFile(zip).use { z -> Properties().apply { z.getInputStream(z.getEntry(SetupBackup.CONFIG)).use { load(it) } } }
        }
        val some = exported(setOf(ChannelType.EMAIL, ChannelType.MATRIX))
        assertEquals("true", some.getProperty("channel.email.enabled")); assertEquals("true", some.getProperty("channel.matrix.enabled"))
        assertTrue(some.stringPropertyNames().none { it.startsWith("channel.meshcore.") || it.startsWith("channel.telegram.") || it.startsWith("clone.") })
        assertEquals("true", exported(null).getProperty("channel.meshcore.enabled"))
    }

    // ------------------------------------------------------------------ Skripte im Paket

    private fun load(f: File) = Properties().apply { f.inputStream().use { load(it) } }

    private fun sh(script: File, env: Map<String, String>, vararg args: String): String {
        val p = ProcessBuilder(listOf("/bin/sh", script.path) + args).redirectErrorStream(true).apply { environment().putAll(env) }.start()
        val out = p.inputStream.bufferedReader().readText()
        assertTrue(p.waitFor(30, TimeUnit.SECONDS)); assertEquals(out, 0, p.exitValue())
        return out
    }

    private fun render(name: String) = File("packaging/clone/$name.in").readText()
        .replace("@PKG@", "claudia-clone-x").replace("@NAME@", "x").replace("@PORT@", "47920").replace("@TOKEN@", "t".repeat(64))

    @Test fun installServiceMergesTheSeedAndLeavesNoCopyInTheProgramFolder() {
        assumeTrue(File("/bin/sh").canExecute())
        val base = tmp.newFolder()
        val pkg = File(base, "claudia-clone-x").apply { mkdirs() }
        File(pkg, "claudia-clone-x.service").writeText(render("clone.service"))
        File(pkg, "install-service.sh").writeText(render("install-service.sh"))
        File(pkg, "config.properties").writeText("channel.matrix.access_token=neu\nclone.wipe.pin=$pin\n")
        val bin = File(base, "bin").apply { mkdirs() }
        listOf("systemctl", "getent", "useradd", "usermod", "chown", "pgrep").forEach { n ->
            File(bin, n).apply { writeText("#!/bin/sh\nexit 0\n"); setExecutable(true) }
        }
        File(bin, "id").apply { writeText("#!/bin/sh\necho 0\n"); setExecutable(true) }
        val root = File(base, "root")
        val conf = File(root, "var/lib/claudia-clone-x/.config/claudia/config.properties")
        conf.parentFile.mkdirs()
        conf.writeText("mcp_token=bleibt\nchannel.telegram.token=alt\nclone.expires.at=1h\ntheme=DARK\n")

        sh(File(pkg, "install-service.sh"), mapOf("PATH" to bin.path + ":" + System.getenv("PATH"), "CLAUDIA_CLONE_ROOT" to root.path), "--no-start")

        val p = load(conf)
        assertEquals("neu", p.getProperty("channel.matrix.access_token")); assertEquals(pin, p.getProperty("clone.wipe.pin"))
        assertEquals("bleibt", p.getProperty("mcp_token")); assertEquals("DARK", p.getProperty("theme"))
        assertNull(p.getProperty("channel.telegram.token")); assertNull(p.getProperty("clone.expires.at"))
        assertFalse(File(root, "opt/claudia-clone-x/config.properties").exists())
        assertFalse(File(pkg, "config.properties").exists())
    }

    @Test fun startScriptMergesTheSeedIntoTheDataFolder() {
        assumeTrue(File("/bin/sh").canExecute() && !File("/etc/systemd/system/claudia-clone-x.service").exists())
        val pkg = tmp.newFolder("claudia-clone-x")
        val script = File(pkg, "start.sh").apply { writeText(render("start.sh")) }
        File(pkg, "bin").mkdirs()
        File(pkg, "bin/claudia-clone-x").apply { writeText("#!/bin/sh\nexit 0\n"); setExecutable(true) }
        File(pkg, "config.properties").writeText("channel.matrix.access_token=neu\n")

        val fresh = tmp.newFolder()
        sh(script, mapOf("HOME" to fresh.path))
        assertEquals("neu", load(File(fresh, ".config/claudia/config.properties")).getProperty("channel.matrix.access_token"))

        val used = tmp.newFolder()
        val own = File(used, ".config/claudia/config.properties").apply { parentFile.mkdirs(); writeText("theme=DARK\n") }
        File(pkg, "config.properties").writeText("channel.matrix.access_token=neu\n")
        sh(script, mapOf("HOME" to used.path))
        val merged = own.readText()
        assertTrue(merged.contains("theme=DARK") && merged.contains("channel.matrix.access_token=neu"))
        assertFalse("Kopie im Paket entfernt", File(pkg, "config.properties").exists())
    }

    @Test fun selfWipeAlsoRemovesTheSeedNextToTheProgram() {
        val root = File(tmp.newFolder(), "claudia-clone-x")
        val own = File(root, "lib/claudia.jar").apply { parentFile.mkdirs(); writeText("jar") }
        val seed = File(root, "config.properties").apply { writeText("channel.matrix.access_token=x") }
        assertTrue(seed.canonicalFile in SelfWipeService.programFiles(own, own.path))
    }
}
