package app.claudia

import androidx.compose.ui.test.*
import app.claudia.channel.ChannelConfig
import app.claudia.channel.ChannelType
import app.claudia.core.CloneHandover
import app.claudia.core.Config
import app.claudia.llm.LlmDiscovery
import app.claudia.peer.CloneBuild
import app.claudia.peer.SecureCloneStore
import app.claudia.ui.*
import app.claudia.Claudia.SettingsPage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties

/** Kanal-Optionen und Standardwerte im Klon-Paket sowie nachträgliches Bearbeiten und Neu-Exportieren eines Klons. */
class CloneEditTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { it.shutdown() } }

    private val pin = "geheime-pin-123"

    private class Recorder : CloneBuild.Runner {
        var seed: Properties? = null
        override fun run(cmd: List<String>, env: Map<String, String>, dir: File, onLine: (String) -> Unit): Int {
            seed = env["CLONE_CONFIG"]?.let { path -> Properties().apply { File(path).inputStream().use { load(it) } } }
            onLine("PAKET: " + cmd[cmd.indexOf("--out") + 1] + "/claudia-clone-" + cmd[cmd.indexOf("--name") + 1] + ".tar.gz")
            return 0
        }
    }

    private fun mother(): Claudia {
        val cfg = Config(tmp.newFolder())
        val src = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText("//"); File(this, CloneBuild.SCRIPT).writeText("# CLONE_CONFIG\n") }
        cfg["clone_source_dir"] = src.path
        val home = tmp.newFolder()
        return Claudia(cfg, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it }
    }

    private fun build(c: Claudia, name: String, h: CloneHandover, expiry: CloneBuild.Expiry = CloneBuild.Expiry.NEVER) =
        c.buildSecureClone(name, expiry, "amd64", false, tmp.newFolder(), handover = h, portFree = { true })

    private val ntfy = mapOf("server_url" to " https://ntfy.example.org ", "topic" to " claudia-schwester-9 ", "token" to "tk_abc",
        "model" to "OPENROUTER:gratis/modell", "profile" to "RESEARCH_NEWS", "token_saver" to "false")

    @Test fun ntfyCloneAnswersByDefaultAndTakesAllSisterFields() {
        val c = mother(); val runner = Recorder(); c.cloneRunner = runner
        runBlocking { build(c, "ntfy-schwester", CloneHandover(setOf(ChannelType.NTFY), overrides = mapOf(ChannelType.NTFY to ntfy)))!!.join() }
        val s = runner.seed!!
        assertEquals("true", s.getProperty("channel.ntfy.enabled"))
        assertEquals("KI-Antwort ist ohne Eingabe an", "true", s.getProperty("channel.ntfy.auto_reply"))
        assertEquals("https://ntfy.example.org", s.getProperty("channel.ntfy.server_url"))
        assertEquals("claudia-schwester-9", s.getProperty("channel.ntfy.topic"))
        assertEquals("tk_abc", s.getProperty("channel.ntfy.token"))
        assertEquals("OPENROUTER:gratis/modell", s.getProperty("channel.ntfy.model"))
        assertEquals("RESEARCH_NEWS", s.getProperty("channel.ntfy.profile"))
        assertEquals("false", s.getProperty("channel.ntfy.token_saver"))
        // die Datei lässt sich als Kanal laden: antwortet wirklich
        val cfg = Config(tmp.newFolder()).apply { update(s.stringPropertyNames().associateWith { s.getProperty(it) }) }
        val loaded = ChannelConfig.load(ChannelType.NTFY, cfg)
        assertTrue(loaded.enabled && loaded.autoReplyWithAi && !loaded.tokenSaver)
        assertTrue("Hauptinstanz unverändert", c.config.all().keys.none { it.startsWith("channel.ntfy.") })
    }

    @Test fun explicitChoicesWinOverTheDefault() {
        val cfg = Config(tmp.newFolder())
        val off = CloneHandover(setOf(ChannelType.NTFY, ChannelType.EMAIL), overrides = mapOf(
            ChannelType.NTFY to mapOf("topic" to "t-1", "auto_reply" to "false"),
            ChannelType.EMAIL to mapOf("user" to "s@example.org", "password" to "p", "imap_host" to "i", "smtp_host" to "s",
                "allowed_senders" to "ich@example.org", "allow_invalid_tls_cert" to "true", "subject_filter" to "[S]")))
        val s = off.settings(cfg)
        assertEquals("false", s["channel.ntfy.auto_reply"])
        assertEquals("Standard bleibt an", "true", s["channel.email.auto_reply"])
        assertEquals("true", s["channel.email.allow_invalid_tls_cert"])
        assertEquals("ich@example.org", s["channel.email.allowed_senders"]); assertEquals("[S]", s["channel.email.subject_filter"])
        assertNull(off.problem(cfg, 0, 1_800_000_000_000L))
    }

    @Test fun handoverSurvivesJsonRoundTrip() {
        val h = CloneHandover(setOf(ChannelType.NTFY, ChannelType.TELEGRAM), "72h", pin, mapOf(ChannelType.NTFY to ntfy))
        assertEquals(h, CloneHandover.fromJson(h.toJson()))
        assertEquals(CloneHandover(), CloneHandover.fromJson(null))
    }

    @Test fun existingCloneCanBeReopenedChangedAndExportedAgain() {
        val c = mother(); val runner = Recorder(); c.cloneRunner = runner
        val first = CloneHandover(setOf(ChannelType.NTFY), "72h", pin, mapOf(ChannelType.NTFY to ntfy))
        runBlocking { build(c, "wieder-offen", first, CloneBuild.Expiry.WEEK)!!.join() }
        val saved = c.secureClones.list.value.single { it.name == "wieder-offen" }
        assertEquals(CloneBuild.Expiry.WEEK, saved.spec!!.expiry); assertEquals(first, saved.spec!!.handover)
        // übersteht einen Neustart (secure_clones.json)
        val reloaded = SecureCloneStore(c.secureClones.file).list.value.single { it.name == "wieder-offen" }
        assertEquals(saved.spec, reloaded.spec)

        // ändern: anderes Thema, Auto-Antwort aus, kürzere Ablaufzeit, neue PIN, anderes Zeitlimit
        val edited = reloaded.spec!!.handover.let { h ->
            h.copy(expiresAt = "24h", wipePin = "neue-pin-4567", overrides = mapOf(ChannelType.NTFY to (h.overrides.getValue(ChannelType.NTFY) +
                mapOf("topic" to "claudia-neu", "auto_reply" to "false"))))
        }
        runBlocking { build(c, reloaded.name, edited, CloneBuild.Expiry.MONTH)!!.join() }
        val s = runner.seed!!
        assertEquals("claudia-neu", s.getProperty("channel.ntfy.topic")); assertEquals("false", s.getProperty("channel.ntfy.auto_reply"))
        assertEquals("tk_abc", s.getProperty("channel.ntfy.token"))
        assertEquals("24h", s.getProperty(app.claudia.core.SelfWipeService.EXPIRES_KEY))
        assertEquals("neue-pin-4567", s.getProperty(app.claudia.core.SelfWipeService.PIN_KEY))
        val again = c.secureClones.list.value.filter { it.name == "wieder-offen" }
        assertEquals("kein zweiter Eintrag", 1, again.size)
        assertEquals(CloneBuild.Expiry.MONTH, again.single().spec!!.expiry); assertEquals(edited, again.single().spec!!.handover)
        assertEquals("gleicher Port", saved.localPort, again.single().localPort)
        assertNotEquals("neues Paket, neuer Schlüssel", saved.secret, again.single().secret)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun editIconReopensTheFormPrefilledAndBuildsAgain() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = mother(); val runner = Recorder(); c.cloneRunner = runner
        runBlocking { build(c, "ui-klon", CloneHandover(setOf(ChannelType.NTFY), overrides = mapOf(ChannelType.NTFY to ntfy)))!!.join() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(SettingsPage.CLONES); waitForIdle()
        onNodeWithContentDescription(CLONE_EDIT_BUILD + ": claudia-clone-ui-klon").performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_EDIT_TITLE).assertExists()
        onNodeWithContentDescription(CLONE_NAME).assertIsNotEnabled()
        onNodeWithContentDescription(CLONE_CHANNEL + "ntfy").assertIsSelected()
        onNodeWithContentDescription(cloneTestButton(ChannelType.NTFY)).performScrollTo().assertExists()
        onNodeWithContentDescription(cloneTargetField(ChannelType.NTFY, MATRIX_AUTO_REPLY)).performScrollTo().assertIsSelected()
        onNodeWithContentDescription(cloneTargetField(ChannelType.NTFY, "Thema")).performScrollTo().performTextClearance()
        onNodeWithContentDescription(cloneTargetField(ChannelType.NTFY, "Thema")).performTextInput("claudia-ui-neu")
        onNodeWithContentDescription(CLONE_BUILD).performScrollTo().performClick()
        runBlocking { repeat(100) { if (runner.seed?.getProperty("channel.ntfy.topic") != "claudia-ui-neu") kotlinx.coroutines.delay(20) } }
        assertEquals("claudia-ui-neu", runner.seed!!.getProperty("channel.ntfy.topic"))
        assertEquals("true", runner.seed!!.getProperty("channel.ntfy.auto_reply"))
    }
}
