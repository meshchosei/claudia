package app.claudia

import app.claudia.channel.ChannelType
import app.claudia.channel.IncomingMessage
import app.claudia.core.Config
import app.claudia.core.SecureLock
import app.claudia.core.SelfWipeService
import app.claudia.core.SelfWipeService.Command
import app.claudia.core.SetupBackup
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.peer.MotherLock
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Selbstbereinigung: ausschließlich in temporären Ordnern; Prozessende und Prozess-Kill sind ersetzt. */
class SelfWipeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    private val closeables = mutableListOf<AutoCloseable>()
    private val llmCalls = AtomicInteger(0)
    private val exits = CopyOnWriteArrayList<Int>()
    private val pin = "geheim-4711"

    @Before fun german() { I18n.lang = Lang.DE }
    @After fun tearDown() {
        apps.forEach { runCatching { it.shutdown() } }
        closeables.forEach { runCatching { it.close() } }
    }

    private fun until(what: String, ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { check(System.currentTimeMillis() < end) { "Zeitüberschreitung: $what" }; Thread.sleep(20) }
    }

    private fun message(text: String, sender: String = "7", meta: Map<String, String> = emptyMap()) =
        IncomingMessage("1", ChannelType.TELEGRAM, sender, sender, text, 0, meta)

    private fun config(vararg values: Pair<String, String>) = Config(tmp.newFolder()).apply { update(values.toMap()) }

    /** Dummy-Daten, wie sie ein Klon ansammelt. */
    private fun fill(dir: File): List<File> = listOf("config.properties.bak", "token_stats.json", "tabs.json", "memory.md", "secure_clones.json",
        "commands/review.md", "history/2026-01-01.md", "clone/outbox/1.json", "headless.log", "data.db")
        .map { File(dir, it).apply { parentFile.mkdirs(); writeText("sk-test-GEHEIM ".repeat(20)) } }

    private fun packageWithJars(): Triple<File, File, File> {
        val root = File(tmp.newFolder(), "claudia-clone-test").apply { File(this, "lib").mkdirs() }
        val own = File(root, "lib/claudia-1.0.jar").apply { writeText("JAR mit Schlüssel") }
        val dep = File(root, "lib/json.jar").apply { writeText("Abhängigkeit") }
        return Triple(root, own, dep)
    }

    private fun claudia(config: Config, gui: Boolean = false, lock: SecureLock = SecureLock.NONE): Claudia {
        val home = tmp.newFolder()
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply { llmCalls.incrementAndGet(); return ChatReply("ok", emptyList()) }
        }
        return Claudia(config, FakeHttp(), backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, autoFollowUp = false, gui = gui, lock = lock).also {
            apps += it
            it.wipeExit = { code -> exits += code }
            it.wipeKill = {}
            it.wipePrograms = { emptyList() }
        }
    }

    // ---- Regeln

    @Test fun withoutSettingsNothingCanTrigger() {
        val s = SelfWipeService(config())
        assertNull(s.pin()); assertNull(s.expiresAt()); assertFalse(s.due()); assertTrue(s.problems().isEmpty())
        assertEquals(Command.NONE, s.command(message("/wipe irgendwas-langes"), true))
    }

    @Test fun shortPinAndBrokenExpiryStayDisabled() {
        val s = SelfWipeService(config("clone.wipe.pin" to "1234567", "clone.expires.at" to "morgen"))
        assertNull(s.pin()); assertNull(s.expiresAt()); assertFalse(s.due())
        assertEquals(2, s.problems().size)
        assertEquals(Command.NONE, s.command(message("/wipe 1234567"), true))
        listOf("0", "-3", "2026-13-40T99:00:00Z", "").forEach { assertNull(it, SelfWipeService(config("clone.expires.at" to it)).expiresAt()) }
    }

    @Test fun expiryAsTimestampAndAsHours() {
        val at = Instant.parse("2026-12-31T10:00:00Z").toEpochMilli()
        listOf("2026-12-31T10:00:00Z", "2026-12-31T11:00:00+01:00").forEach { raw ->
            assertEquals(at, SelfWipeService(config("clone.expires.at" to raw)).expiresAt())
        }
        assertFalse(SelfWipeService(config("clone.expires.at" to "2026-12-31T10:00:00Z")) { at - 1 }.due())
        assertTrue(SelfWipeService(config("clone.expires.at" to "2026-12-31T10:00:00Z")) { at }.due())

        val c = config("clone.expires.at" to "2h")
        var now = at
        assertEquals(at + 7_200_000, SelfWipeService(c) { now }.expiresAt())
        now += 3_600_000                                        // Neustart eine Stunde später: die Laufzeit beginnt nicht neu
        assertEquals(at + 7_200_000, SelfWipeService(Config(c.dir)) { now }.expiresAt())
    }

    @Test fun onlyTheExactPinFromAPermittedSenderIsAccepted() {
        val s = SelfWipeService(config("clone.wipe.pin" to pin))
        assertEquals(Command.ACCEPTED, s.command(message("/wipe $pin"), true))
        assertEquals(Command.ACCEPTED, s.command(message("  /wipe $pin \n"), true))
        assertEquals(Command.REFUSED, s.command(message("/wipe $pin", "8"), false))
        listOf("/wipe falsch-0000", "/wipe", "/wipe ${pin}x", "/wipe $pin bitte", "/wipe  $pin", "/wipe ${pin.uppercase()}").forEachIndexed { i, t ->
            assertEquals(t, Command.REFUSED, s.command(message(t, "s$i"), true))
        }
        listOf("bitte /wipe $pin", "/wipeout", "Hallo").forEach { assertEquals(it, Command.NONE, s.command(message(it), true)) }
        // E-Mail: Betreff oder Text für sich
        assertEquals(Command.ACCEPTED, s.command(message("Betreff: Hallo\n/wipe $pin", meta = mapOf("subject" to "Hallo", "body" to "/wipe $pin")), true))
        assertEquals(Command.ACCEPTED, s.command(message("Betreff: /wipe $pin", meta = mapOf("subject" to "/wipe $pin", "body" to "")), true))
    }

    @Test fun guessingLocksTheSenderForAWhile() {
        var now = 1_000_000L
        val s = SelfWipeService(config("clone.wipe.pin" to pin)) { now }
        repeat(5) { assertEquals(Command.REFUSED, s.command(message("/wipe falsch-000$it"), true)) }
        assertEquals(Command.REFUSED, s.command(message("/wipe $pin"), true))
        assertEquals("andere Absender bleiben frei", Command.ACCEPTED, s.command(message("/wipe $pin", "9"), true))
        now += 15 * 60_000L + 1
        assertEquals(Command.ACCEPTED, s.command(message("/wipe $pin"), true))
    }

    // ---- Überschreiben und Löschen

    @Test fun overwriteLeavesOnlyZeros() {
        val f = tmp.newFile().apply { writeBytes(ByteArray(200_000) { 'A'.code.toByte() }) }
        assertTrue(SelfWipeService.overwrite(f))
        assertArrayEquals(ByteArray(200_000), f.readBytes())
    }

    @Test fun wipeDataRemovesEverythingButNeverFollowsLinks() {
        val data = tmp.newFolder()
        val files = fill(data)
        val outside = tmp.newFolder()
        val keep = File(outside, "projekt.txt").apply { writeText("bleibt") }
        Files.createSymbolicLink(File(data, "link-datei").toPath(), keep.toPath())
        Files.createSymbolicLink(File(data, "link-ordner").toPath(), outside.toPath())
        val readOnly = File(data, "nur-lesbar").apply { writeText("x"); setWritable(false) }
        // ein zweiter Name auf dieselbe Datei zeigt, ob vor dem Löschen wirklich überschrieben wurde
        val witness = File(tmp.newFolder(), "zeuge")
        Files.createLink(witness.toPath(), files.first().toPath())
        val length = witness.length()

        val report = SelfWipeService.wipeData(listOf(data, File(data, "gibt-es-nicht")))
        assertEquals(emptyList<File>(), report.failed)
        files.forEach { assertFalse(it.path, it.exists()) }
        assertFalse(readOnly.exists())
        assertTrue("der Datenordner selbst bleibt", data.isDirectory && data.list()!!.isEmpty())
        assertEquals("bleibt", keep.readText())
        assertArrayEquals(ByteArray(length.toInt()), witness.readBytes())
    }

    @Test fun homeAndRootAreNeverWiped() {
        val home = tmp.newFolder()
        val keep = File(home, "brief.txt").apply { writeText("bleibt") }
        listOf(home, home.parentFile, File("/")).forEach { assertFalse(it.path, SelfWipeService.safeRoot(it, home)) }
        assertTrue(SelfWipeService.safeRoot(File(home, ".config/claudia"), home))
        assertEquals(listOf(home.canonicalFile), SelfWipeService.wipeData(listOf(home), home).failed)
        assertEquals("bleibt", keep.readText())
    }

    @Test fun programFilesOfTheClonePackageOnly() {
        val (root, own, dep) = packageWithJars()
        val script = File(root, "install-service.sh").apply { writeText("TOKEN=abc") }
        val archive = File(root.parentFile, "claudia-clone-test.tar.gz").apply { writeText("Paket") }
        val foreign = File(own.parentFile, "fremd.jar").apply { writeText("gehört jemand anderem") }
        val elsewhere = tmp.newFile("lib.jar")
        val classPath = listOf(own, dep, elsewhere).joinToString(File.pathSeparator) { it.path }

        val files = SelfWipeService.programFiles(own, classPath)
        assertEquals(setOf(own, dep, script, archive).map { it.canonicalFile }.toSet(), files.toSet())
        assertEquals("eigene Jar zuletzt", own.canonicalFile, files.last())
        assertEquals(emptyList<File>(), SelfWipeService.wipeProgram(files).failed)
        listOf(own, dep, script, archive).forEach { assertFalse(it.path, it.exists()) }
        assertTrue(foreign.exists() && elsewhere.exists())

        // aus Klassenordnern (Entwicklung, Tests) oder fremden Jars heraus wird nichts gelöscht
        assertTrue(SelfWipeService.programFiles(tmp.newFolder(), classPath).isEmpty())
        assertTrue(SelfWipeService.programFiles(elsewhere, classPath).isEmpty())
        assertTrue(SelfWipeService.programFiles().isEmpty())
    }

    @Test fun readOnlyProgramFilesAreReportedNotForced() {
        val (_, own, _) = packageWithJars()
        own.setWritable(false)
        assertEquals(listOf(own), SelfWipeService.wipeProgram(listOf(own)).failed)
        assertEquals("JAR mit Schlüssel", own.readText())
    }

    @Test fun setupBackupNeverCarriesTheWipeSettings() {
        assertTrue(SetupBackup.LOCAL_ONLY.containsAll(listOf("clone.expires.at", "clone.wipe.pin")))
    }

    // ---- Instanz

    @Test fun expiredCloneWipesAtStartAndDoesNotStartAnything() {
        val c = config("clone.expires.at" to "2020-01-01T00:00:00Z", "provider.groq.key" to "gsk-test-GEHEIM")
        val files = fill(c.dir)
        val (_, own, dep) = packageWithJars()
        val app = claudia(c)
        app.wipePrograms = { listOf(dep, own) }
        app.start()

        assertEquals(listOf(0), exits.toList())
        files.forEach { assertFalse(it.path, it.exists()) }
        assertFalse(own.exists() || dep.exists())
        assertFalse(app.server.running)
        assertEquals(listOf(SelfWipeService.MARKER), c.dir.list()!!.toList())
        app.shutdown(); app.saveTabs(); c["provider.groq.key"] = "wieder"      // nichts davon legt Dateien neu an
        assertEquals(listOf(SelfWipeService.MARKER), c.dir.list()!!.toList())
    }

    @Test fun expiryAtStartStillSendsTheConfirmation() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = config("clone.expires.at" to "2020-01-01T00:00:00Z", "channel.ntfy.enabled" to "true", "channel.ntfy.server_url" to ntfy.url,
            "channel.ntfy.topic" to "thema-test", "channel.ntfy.token" to "tk_test")
        claudia(c).start()
        assertEquals(listOf(0), exits.toList())
        assertEquals("Klon-Daten bereinigt. Instanz beendet.", ntfy.published().single().body)
    }

    @Test fun expiryDuringOperation() {
        val c = config("clone.expires.at" to Instant.now().plusMillis(1_500).toString())
        val files = fill(c.dir)
        val app = claudia(c)
        app.wipeCheckMs = 50
        app.start()
        assertTrue(exits.isEmpty() && files.all { it.exists() })
        until("Ablauf") { exits.isNotEmpty() }
        files.forEach { assertFalse(it.path, it.exists()) }
    }

    @Test fun desktopAppIsNeverWiped() {
        val c = config("clone.expires.at" to "2020-01-01T00:00:00Z", "clone.wipe.pin" to pin)
        val files = fill(c.dir)
        claudia(c, gui = true).start()
        assertTrue(exits.isEmpty()); files.forEach { assertTrue(it.path, it.exists()) }
    }

    @Test fun headlessSharingDataWithARunningDesktopAppRefuses() {
        val c = config("clone.expires.at" to "2020-01-01T00:00:00Z")
        val files = fill(c.dir)
        val desktop = MotherLock(File(c.dir, "mother.lock"))
        assertTrue(desktop.tryAcquire(MotherLock.Info("gui", ProcessHandle.current().pid(), 0, 0)))
        try {
            val app = claudia(c)
            app.start()
            assertTrue(exits.isEmpty()); files.forEach { assertTrue(it.path, it.exists()) }
            assertTrue(app.history.events.value.any { "nicht ausgeführt" in it.text })
        } finally { desktop.release() }
    }

    @Test fun telegramWipeCommand() {
        val tg = MockTelegram().also { closeables += it }
        val c = config("clone.wipe.pin" to pin)
        val files = fill(c.dir)
        val app = claudia(c)
        app.saveChannelValues(ChannelType.TELEGRAM, mapOf("enabled" to "true", "token" to tg.token, "api_url" to tg.url,
            "allowed_senders" to "7", "auto_reply" to "true"))
        until("Empfang") { tg.requests.count { it.path.endsWith("/getUpdates") } >= 2 }

        tg.deliver(7, "/wipe falsch-0000")
        tg.deliver(8, "/wipe $pin")                             // nicht freigegebener Absender
        until("Ablehnungen") { app.history.events.value.count { "Bereinigungs-Befehl" in it.text } == 2 }
        assertTrue(exits.isEmpty()); files.forEach { assertTrue(it.path, it.exists()) }

        tg.deliver(7, "/wipe $pin")
        until("Bereinigung") { exits.isNotEmpty() }
        files.forEach { assertFalse(it.path, it.exists()) }
        assertFalse(File(c.dir, "config.properties").exists())
        val sent = tg.sent().single()
        assertEquals("Klon-Daten bereinigt. Instanz beendet.", sent.getString("text"))
        assertEquals(7, sent.getInt("chat_id"))
        assertEquals("nie an das Modell", 0, llmCalls.get())
        assertTrue(app.sessions.value.flatMap { it.history.events.value }.none { pin in it.text || "falsch-0000" in it.text })
    }

    @Test fun lockedCloneAnswersNormalMessagesWithAiAndStillAcceptsWipe() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = config("clone.wipe.pin" to pin, "channel.ntfy.enabled" to "true", "channel.ntfy.server_url" to ntfy.url,
            "channel.ntfy.topic" to "thema-test", "channel.ntfy.token" to "tk_test", "channel.ntfy.auto_reply" to "true")
        val app = claudia(c, lock = SecureLock("ab".repeat(32)))
        val model = LlmModel(Provider("groq", "Groq", "https://g.example/v1"), "test-8b")
        app.start()
        until("Modell-Erkennung", 10_000) { !app.discovering.value }
        val field = Claudia::class.java.getDeclaredField("_models").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (field.get(app) as kotlinx.coroutines.flow.MutableStateFlow<List<LlmModel>>).value = listOf(model)
        app.selectModel(model)
        until("Empfang") { ntfy.requests.any { it.path.endsWith("/json") && "poll=1" !in it.query } }

        ntfy.deliver("n1", "Wie spät ist es?")
        until("KI-Antwort") { ntfy.published().any { it.body == "ok" } }
        assertTrue(llmCalls.get() >= 1)
        assertTrue(exits.isEmpty())

        ntfy.deliver("n2", "/wipe $pin")
        until("Bereinigung") { exits.isNotEmpty() }
        assertTrue(ntfy.published().any { it.body == "Klon-Daten bereinigt. Instanz beendet." })
        assertNotNull(SelfWipeService.marker(c.dir).takeIf { it.isFile })
    }

    @Test fun lockedCloneWithoutPinStillStartsChannels() {
        val ntfy = MockNtfy().also { closeables += it }
        val c = config("channel.ntfy.enabled" to "true", "channel.ntfy.server_url" to ntfy.url, "channel.ntfy.topic" to "x")
        val app = claudia(c, lock = SecureLock("ab".repeat(32)))
        app.start()
        until("Kanal gestartet") { app.channels.channels.value.isNotEmpty() }
    }

    @Test fun wipedInstanceDoesNotStartAgain() {
        val dir = tmp.newFolder()
        SelfWipeService.mark(dir)
        val code = Headless.run(arrayOf("--headless"), SecureLock.NONE, out = {}, spawner = { _, _ -> error("darf nicht starten") }, configDir = { dir })
        assertEquals(0, code)
    }
}
