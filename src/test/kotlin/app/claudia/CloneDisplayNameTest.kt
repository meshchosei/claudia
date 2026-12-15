package app.claudia

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.channel.ChannelManager
import app.claudia.channel.ChannelStatus
import app.claudia.channel.ChannelType
import app.claudia.channel.CloneChannelAdmin
import app.claudia.channel.IncomingMessage
import app.claudia.channel.MessageChannel
import app.claudia.channel.Mime
import app.claudia.channel.OutgoingMessage
import app.claudia.core.CloneDisplayName
import app.claudia.core.CloneHandover
import app.claudia.core.Config
import app.claudia.core.JdkHttp
import app.claudia.core.SetupBackup
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.llm.LlmDiscovery
import app.claudia.mcp.McpClient
import app.claudia.peer.CloneBuild
import app.claudia.peer.CloneList
import app.claudia.peer.CloneSpec
import app.claudia.peer.LocalClones
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.ui.ADMIN_TAB
import app.claudia.ui.CLONE_BUILD
import app.claudia.ui.CLONE_NAME
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.DIAG_NAME_APPLY
import app.claudia.ui.INSTANCE_NAME_CHOICE
import app.claudia.ui.INSTANCE_NAME_CUSTOM
import app.claudia.ui.INSTANCE_NAME_HINT
import app.claudia.ui.SecureCloneBuildForm
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Properties

/** Rufname der Klon-Instanz (`clone.displayName`): Auswahl, Bau, System-Prompt, Absender in den Kanälen, Fern-Änderung. */
class CloneDisplayNameTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val closeables = mutableListOf<AutoCloseable>()

    @Before fun german() { I18n.lang = Lang.DE }
    @After fun tearDown() {
        apps.forEach { runCatching { it.shutdown() } }
        closeables.forEach { runCatching { it.close() } }
    }

    private fun until(what: String, ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { check(System.currentTimeMillis() < end) { "Zeitüberschreitung: $what" }; Thread.sleep(20) }
    }

    private fun config(vararg values: Pair<String, String>) = Config(tmp.newFolder()).apply { update(values.toMap()) }

    private fun clone(config: Config, name: String? = "tochter"): Claudia {
        val home = tmp.newFolder()
        return Claudia(config, FakeHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, autoFollowUp = false, gui = false, cloneName = name).also { apps += it }
    }

    private fun started(c: Claudia) = c.also { it.start(); if (!it.server.running) assertTrue(it.startServer()) }

    private fun call(c: Claudia, tool: String, args: JSONObject = JSONObject()): Pair<JSONObject, Boolean> {
        val (text, err) = McpClient(JdkHttp(), "t", c.server.url) { c.config.mcpToken }.callTool(tool, args)
        return runCatching { JSONObject(text) }.getOrElse { JSONObject().put("error", text) } to err
    }

    private fun rename(c: Claudia, name: Any) = call(c, CloneChannelAdmin.UPDATE_CONFIG, JSONObject().put("changes", JSONObject().put(CloneDisplayName.KEY, name)))

    private fun ntfyConfig(ntfy: MockNtfy, vararg more: Pair<String, String>) = config("channel.ntfy.enabled" to "true", "channel.ntfy.server_url" to ntfy.url,
        "channel.ntfy.topic" to "thema-test", "channel.ntfy.token" to "tk_test", *more)

    private fun waitConnected(c: Claudia) = until("ntfy verbunden") {
        c.channels.channels.value[ChannelType.NTFY]?.status?.value?.state == ChannelStatus.State.CONNECTED
    }

    // ------------------------------------------------------------------ Name bestimmen

    @Test fun defaultsToCloneNameAndHonoursMainAndCustom() {
        assertEquals("tochter", clone(config()).displayName)
        assertEquals("CLAUDiA", clone(config(CloneDisplayName.KEY to "CLAUDiA")).displayName)
        assertEquals("Schwester-2", clone(config(CloneDisplayName.KEY to " Schwester-2 ")).displayName)
        assertEquals("ohne Klon-Paket bleibt es CLAUDiA", "CLAUDiA", clone(config(), name = null).displayName)
        assertEquals(CloneDisplayName.Choice.CLONE, CloneDisplayName.choiceOf("", "tochter"))
        assertEquals(CloneDisplayName.Choice.CLONE, CloneDisplayName.choiceOf("tochter", "tochter"))
        assertEquals(CloneDisplayName.Choice.MAIN, CloneDisplayName.choiceOf("CLAUDiA", "tochter"))
        assertEquals(CloneDisplayName.Choice.CUSTOM, CloneDisplayName.choiceOf("Bunker", "tochter"))
    }

    @Test fun namesAreOneShortLine() {
        assertEquals("Bunker Zwei", CloneDisplayName.clean(" Bunker\r\nZwei\u0000 "))
        assertEquals(40, CloneDisplayName.clean("x".repeat(60)).length)
        assertNull(CloneDisplayName.problem("Bunker 🛰"))
        listOf("", "  ", "x".repeat(41), "a\nb").forEach { assertNotNull(it, CloneDisplayName.problem(it)) }
    }

    // ------------------------------------------------------------------ System-Prompt

    @Test fun systemPromptNamesTheCloneOnlyWhenItDiffers() {
        assertTrue(clone(config(CloneDisplayName.KEY to "Bunker")).systemPrompt().contains("Dein Rufname ist „Bunker“"))
        assertTrue(clone(config()).systemPrompt().contains("Dein Rufname ist „tochter“"))
        assertFalse(clone(config(CloneDisplayName.KEY to "CLAUDiA")).systemPrompt().contains("Rufname"))
        assertFalse(clone(config(), name = null).systemPrompt().contains("Rufname"))
    }

    // ------------------------------------------------------------------ Kanäle

    @Test fun ntfyTitleCarriesTheNameAndChangesLive() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = started(clone(ntfyConfig(ntfy, CloneDisplayName.KEY to "Bunker")))
        waitConnected(c)
        fun send(text: String): String {
            runBlocking { c.channels.send(ChannelType.NTFY, OutgoingMessage(text)).getOrThrow() }
            return ntfy.published().last { it.body == text }.headers.getValue("x-title")
        }
        assertEquals("Bunker", send("eins"))
        assertFalse(rename(c, "Schwester-2").second)
        assertEquals("Schwester-2", send("zwei"))
        assertFalse(rename(c, "CLAUDiA").second)
        assertEquals("CLAUDiA", send("drei"))
        assertFalse(rename(c, "Höhle").second)
        assertEquals("=?UTF-8?B?" + java.util.Base64.getEncoder().encodeToString("Höhle".toByteArray()) + "?=", send("vier"))
        assertFalse(rename(c, "").second)
        assertEquals("leer = Klon-Name", "tochter", send("fünf"))
    }

    @Test fun mailFromHeaderShowsTheName() {
        fun from(name: String) = Mime.compose("k@example.org", "ich@example.org", "x", "y", null, null, name).lineSequence().first { it.startsWith("From: ") }.trim()
        assertEquals("From: Bunker <k@example.org>", from("Bunker"))
        assertEquals("From: \"Dr. \\\"B\\\" <x>\" <k@example.org>", from("Dr. \"B\" <x>"))
        assertTrue(from("Höhle").startsWith("From: =?utf-8?b?"))
        assertFalse("keine zweite Kopfzeile", Mime.compose("k@example.org", "ich@example.org", "x", "y", null, null, "A\r\nBcc: z").contains("\r\nBcc:"))
    }

    private class Fake(override val type: ChannelType, override val maxLength: Int?) : MessageChannel {
        override val displayName = type.label
        override val status = MutableStateFlow(ChannelStatus(ChannelStatus.State.CONNECTED))
        override val incoming = MutableSharedFlow<IncomingMessage>()
        var last = ""
        override suspend fun connect() {}
        override suspend fun disconnect() {}
        override suspend fun send(message: OutgoingMessage): Result<Unit> { last = message.text; return Result.success(Unit) }
        override suspend fun testConnection() = Result.success("")
    }

    @Test fun channelsWithoutTitleGetTheNameInFrontOfTheText() = runBlocking {
        val matrix = Fake(ChannelType.MATRIX, null)
        ChannelManager.sendVia(matrix, OutgoingMessage("Hallo", sender = "Bunker")); assertEquals("Bunker: Hallo", matrix.last)
        ChannelManager.sendVia(matrix, OutgoingMessage("Bunker: Hallo", sender = "Bunker")); assertEquals("Bunker: Hallo", matrix.last)
        ChannelManager.sendVia(matrix, OutgoingMessage("Hallo")); assertEquals("Hallo", matrix.last)
        val mesh = Fake(ChannelType.MESHCORE, 120)
        ChannelManager.sendVia(mesh, OutgoingMessage("x".repeat(200), sender = "Bunker"))
        assertTrue(mesh.last.startsWith("Bunker: x")); assertEquals(120, mesh.last.length)
    }

    // ------------------------------------------------------------------ Fern-Diagnose

    @Test fun statusShowsAndUpdateStoresTheName() {
        val c = started(clone(config()))
        call(c, CloneChannelAdmin.GET_STATUS).first.let { assertEquals("tochter", it.getString("displayName")); assertEquals("tochter", it.getString("cloneName")) }
        val (r, err) = rename(c, "Bunker")
        assertFalse(r.toString(), err); assertEquals("Bunker", r.getString("displayName"))
        assertEquals("Bunker", Config(c.config.dir)[CloneDisplayName.KEY])
        assertEquals("Bunker", call(c, CloneChannelAdmin.GET_STATUS).first.getString("displayName"))
        listOf("x".repeat(41), "a\nb").forEach { assertTrue(it, rename(c, it).second) }
        assertEquals("abgelehnt ändert nichts", "Bunker", c.displayName)
    }

    // ------------------------------------------------------------------ Klon-Bau

    private class Recorder : CloneBuild.Runner {
        var runs = 0; var seed: Properties? = null
        override fun run(cmd: List<String>, env: Map<String, String>, dir: File, onLine: (String) -> Unit): Int {
            runs++
            seed = env["CLONE_CONFIG"]?.let { path -> Properties().apply { File(path).inputStream().use { load(it) } } }
            onLine("PAKET: " + cmd[cmd.indexOf("--out") + 1] + "/claudia-clone-" + cmd[cmd.indexOf("--name") + 1] + ".tar.gz")
            return 0
        }
    }

    private fun mother(script: String = "# CLONE_CONFIG clone.displayName\n"): Claudia {
        val src = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText("//"); File(this, CloneBuild.SCRIPT).writeText(script) }
        val home = tmp.newFolder()
        return Claudia(config("clone_source_dir" to src.path), JdkHttp(), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }).also { apps += it; it.setWorkspace(tmp.newFolder()) }
    }

    private fun build(c: Claudia, chosen: String) = c.buildSecureClone("tochter", CloneBuild.Expiry.NEVER, "amd64", false, tmp.newFolder(),
        handover = CloneHandover(displayName = chosen), portFree = { true })

    @Test fun buildWritesTheChosenNameIntoTheSeed() {
        val c = mother(); val runner = Recorder(); c.cloneRunner = runner
        for ((chosen, expected) in listOf("" to "tochter", "CLAUDiA" to "CLAUDiA", "Bunker" to "Bunker")) {
            runBlocking { build(c, chosen)!!.join() }
            assertEquals(expected, runner.seed!!.getProperty(CloneDisplayName.KEY))
            assertEquals("Auswahl bleibt zum Bearbeiten erhalten", chosen, c.secureClones.list.value.single().spec!!.handover.displayName)
        }
        assertEquals(CloneHandover(displayName = "Bunker"), CloneHandover.fromJson(CloneHandover(displayName = "Bunker").toJson()))
        assertTrue("wandert nicht über das Setup-Archiv", CloneDisplayName.KEY in SetupBackup.LOCAL_ONLY)
    }

    @Test fun oldSourcesBuildTheDefaultButRefuseAnotherName() {
        val c = mother("# CLONE_CONFIG\n"); val runner = Recorder(); c.cloneRunner = runner
        assertNull(build(c, "Bunker")); assertEquals(0, runner.runs)
        runBlocking { build(c, "")!!.join() }
        assertEquals(1, runner.runs); assertNull(runner.seed)
    }

    @Test fun localCloneGetsTheNameAndRenamingIsRemembered() {
        val c = mother()
        val local = SecureClone("tochter", "ab".repeat(32), 0, "amd64", 47931, local = true, spec = CloneSpec())
        assertEquals("tochter", LocalClones.settings(local, c.config)[CloneDisplayName.KEY])
        c.secureClones.add(local)
        c.cloneRenamed(local.url, "Bunker")
        assertEquals("Bunker", LocalClones.settings(c.secureClones.list.value.single(), c.config)[CloneDisplayName.KEY])
        c.cloneRenamed(local.url, "tochter")
        assertEquals("", c.secureClones.list.value.single().spec!!.handover.displayName)
    }

    /** Nur der Name im Paket: Kanäle und Keys auf dem Server bleiben. */
    @Test fun nameOnlyPackageKeepsTheServerConfiguration() {
        assumeTrue(File("/bin/sh").canExecute() && !File("/etc/systemd/system/claudia-clone-x.service").exists())
        val pkg = tmp.newFolder("claudia-clone-x")
        val script = File(pkg, "start.sh").apply {
            writeText(File("packaging/clone/start.sh.in").readText().replace("@PKG@", "claudia-clone-x").replace("@NAME@", "x").replace("@PORT@", "47920"))
        }
        File(pkg, "bin").mkdirs()
        File(pkg, "bin/claudia-clone-x").apply { writeText("#!/bin/sh\nexit 0\n"); setExecutable(true) }
        val home = tmp.newFolder()
        val conf = File(home, ".config/claudia/config.properties").apply { parentFile.mkdirs() }
        fun run(seed: Map<String, String>): Properties {
            conf.writeText("channel.ntfy.topic=bleibt\nprovider.groq.key=k\nclone.displayName=Alt\ntheme=DARK\n")
            File(pkg, "config.properties").outputStream().use { o -> Properties().apply { putAll(seed) }.store(o, "CLAUDiA") }
            val p = ProcessBuilder("/bin/sh", script.path).redirectErrorStream(true).apply { environment()["HOME"] = home.path }.start()
            val out = p.inputStream.bufferedReader().readText()
            assertEquals(out, 0, p.waitFor())
            assertEquals("Name steht genau einmal", 1, conf.readLines().count { it.startsWith("clone.displayName=") })
            return Properties().apply { conf.inputStream().use { load(it) } }
        }
        run(mapOf(CloneDisplayName.KEY to "Höhle")).let {
            assertEquals("Höhle", it.getProperty(CloneDisplayName.KEY))
            assertEquals("bleibt", it.getProperty("channel.ntfy.topic")); assertEquals("k", it.getProperty("provider.groq.key"))
        }
        run(mapOf(CloneDisplayName.KEY to "Neu", "channel.matrix.enabled" to "true")).let {
            assertEquals("Neu", it.getProperty(CloneDisplayName.KEY)); assertEquals("DARK", it.getProperty("theme"))
            assertNull("mit Kanälen wird wie bisher ersetzt", it.getProperty("channel.ntfy.topic"))
        }
    }

    // ------------------------------------------------------------------ Oberfläche

    @OptIn(ExperimentalTestApi::class)
    @Test fun dialogOffersThreeChoicesAndBuildsWithTheCustomName() = runDesktopComposeUiTest(width = 1000, height = 2400) {
        val c = mother(); val runner = Recorder(); c.cloneRunner = runner
        setContent { ClaudiaTheme(false) { androidx.compose.foundation.layout.Column { SecureCloneBuildForm(c) } } }
        onNodeWithContentDescription(CLONE_NAME).performTextInput("tochter"); waitForIdle()
        onNodeWithContentDescription(INSTANCE_NAME_HINT).assertTextEquals("Meldet sich als: tochter")
        onNodeWithContentDescription(INSTANCE_NAME_CHOICE + "CLAUDiA").performClick(); waitForIdle()
        onNodeWithContentDescription(INSTANCE_NAME_HINT).assertTextEquals("Meldet sich als: CLAUDiA")
        onNodeWithContentDescription(INSTANCE_NAME_CHOICE + "Eigener Name").performClick(); waitForIdle()
        onNodeWithContentDescription(CLONE_BUILD).assertIsNotEnabled()
        onNodeWithContentDescription(INSTANCE_NAME_CUSTOM).performTextInput("Bunker"); waitForIdle()
        onNodeWithContentDescription(INSTANCE_NAME_HINT).assertTextEquals("Meldet sich als: Bunker")
        // ohne Home-Ordner des Nutzers zu berühren: der Bau-Befehl ist ersetzt
        onNodeWithContentDescription(CLONE_BUILD).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(8000) { runner.seed != null }
        assertEquals("Bunker", runner.seed!!.getProperty(CloneDisplayName.KEY))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun adminViewRenamesTheRunningClone() = runDesktopComposeUiTest(width = 1360, height = 1100) {
        val clone = started(clone(config()))
        val ctrl = mother()
        ctrl.remotes.add(RemoteInstance("127.0.0.1", clone.server.actualPort, clone.config.mcpToken, "klon"))
        runBlocking { ctrl.peers.refresh() }
        setContent { ClaudiaTheme(false) { ClaudiaApp(ctrl, "LIGHT", {}, { null }) } }
        ctrl.openAdmin(CloneList.of(ctrl.peers.peers.value, ctrl.remotes.list.value, ctrl.secureClones.list.value).single()); waitForIdle()
        onNodeWithContentDescription(ADMIN_TAB + "Kanäle & Diagnose").performClick()
        fun shown(block: () -> Unit) = runCatching { block(); true }.getOrDefault(false)
        waitUntil(8000) { shown { onNodeWithText("Meldet sich als: tochter", substring = true).assertExists() } }
        onNodeWithContentDescription(INSTANCE_NAME_CHOICE + "Eigener Name").performSemanticsAction(SemanticsActions.OnClick); waitForIdle()
        onNodeWithContentDescription(INSTANCE_NAME_CUSTOM).performTextInput("Bunker"); waitForIdle()
        onNodeWithContentDescription(DIAG_NAME_APPLY).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(8000) { clone.displayName == "Bunker" }
    }
}
