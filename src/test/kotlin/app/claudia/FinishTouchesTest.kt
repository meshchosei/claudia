package app.claudia

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.claudia.agent.AgentLoop
import app.claudia.agent.History
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.core.SecureLock
import app.claudia.core.SetupBackup
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.ExcludedModels
import app.claudia.llm.FallbackChat
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmException
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.peer.CloneAdmin
import app.claudia.peer.SecureClone
import app.claudia.tools.ToolRegistry
import app.claudia.ui.ACTIVITY_TICKER
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.HANDBOOK_CHAPTER
import app.claudia.ui.HANDBOOK_TOC
import app.claudia.ui.MODEL_PICK_ROW
import app.claudia.ui.PROVIDER_EXPAND
import app.claudia.ui.STARTER_APPLY
import app.claudia.ui.STARTER_DIALOG
import app.claudia.ui.STARTER_SELF
import app.claudia.ui.sortModelsAz
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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

/** Abschluss-Feinschliff: Starter-Paket, A–Z-Sortierung, Klon-Key-Verwaltung, Klon-429-Ausweichen, Ticker, CPU, Handbuch, Feldhöhen. */
class FinishTouchesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } } }

    private val llm7 = JSONObject().put("data", JSONArray()
        .put(JSONObject().put("id", "gamma-chat").put("capabilities", JSONObject().put("tools", true)))
        .put(JSONObject().put("id", "Alpha-coder").put("capabilities", JSONObject().put("tools", true)))
        .put(JSONObject().put("id", "beta-test").put("capabilities", JSONObject().put("tools", true)))).toString()
    private val groq = JSONObject().put("data", JSONArray().put(JSONObject().put("id", "llama-3.3-70b-versatile"))).toString()

    private fun claudia(cfg: Config = Config(tmp.newFolder()), lock: SecureLock = SecureLock.NONE, gui: Boolean = true, chat: ChatBackend? = null): Claudia {
        val home = tmp.newFolder()
        val http = FakeHttp(mapOf("https://api.llm7.io/v1/models" to HttpResult(200, llm7), "https://api.groq.com/openai/v1/models" to HttpResult(200, groq)))
        return Claudia(cfg, http, chat, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(), lock = lock, gui = gui,
            discovery = { LlmDiscovery(http, home, env = emptyMap(), catalog = { app.claudia.llm.FreeCatalog.DEFAULTS }) })
            .also { apps += it; it.setWorkspace(tmp.newFolder()); runBlocking { it.discoverModels() } }
    }

    // ------------------------------------------------------------------ Starter-Paket

    @Test fun starterOfferedOnceWithoutKeysAndAppliesCuratedSetup() {
        val c = claudia()
        assertTrue(StarterPack.needed(c.config, emptyMap()))
        assertFalse("mit Key aus der Umgebung nicht", StarterPack.needed(c.config, mapOf("groq" to "Umgebung GROQ_API_KEY")))
        c.checkStarter(); assertTrue(c.starterOffer.value)
        // vorher: das Test-Modell ist sichtbar
        assertTrue(c.models.value.any { it.id == "beta-test" } && "llm7-io:beta-test" !in c.excluded.value)
        val done = c.applyStarter()
        assertFalse(c.starterOffer.value)
        assertEquals("true", Config(c.config.dir)[StarterPack.OFFERED_KEY])
        assertEquals(AppVersion.NAME, Config(c.config.dir)[StarterPack.APPLIED_KEY])
        listOf("catalog_sources.txt", "cli_backends.txt", "excluded_models.txt").forEach { assertTrue(it, File(c.config.dir, it).isFile) }
        assertTrue(done.any { it.startsWith("excluded_models.txt") })
        assertEquals(listOf("explain", "fix", "git-summary", "review", "status", "tests"), c.slash.list().map { it.name })
        // Platzhalter-/Test-Modell jetzt ausgeschlossen, echte Modelle nicht
        assertTrue("llm7-io:beta-test" in c.excluded.value)
        assertFalse("llm7-io:gamma-chat" in c.excluded.value)
        val ex = ExcludedModels(File(c.config.dir, ExcludedModels.FILE_NAME))
        assertTrue("x:text-embedding-3" in ex); assertTrue("x:llama-guard-3" in ex); assertFalse("x:qwen2.5-coder:32b" in ex)
        // wieder einschalten trotz Muster
        c.setModelExcluded(c.models.value.single { it.id == "beta-test" }, false)
        assertFalse("llm7-io:beta-test" in c.excluded.value)
        assertTrue(File(c.config.dir, ExcludedModels.FILE_NAME).readText().contains("+llm7-io:beta-test"))
        // zweites Anwenden ändert nichts doppelt, nie wieder angeboten
        assertTrue(StarterPack.apply(c.config).none { it.startsWith("excluded_models.txt") })
        c.checkStarter(); assertFalse(c.starterOffer.value)
        // „Selbst einrichten“
        val d = claudia(); d.checkStarter(); assertTrue(d.starterOffer.value)
        d.declineStarter(); d.checkStarter(); assertFalse(d.starterOffer.value)
        assertFalse(File(d.config.dir, ExcludedModels.FILE_NAME).isFile)
    }

    @Test fun starterZipInRepoImportsViaSetupBackup() {
        val repoZip = File(StarterPack.ZIP_NAME)
        assertTrue("claudia-starter-config.zip im Projektstamm", repoZip.isFile)
        val zip = File(tmp.newFolder(), "s.zip"); StarterPack.writeZip(zip)
        assertFalse("ohne Passwort", SetupBackup.needsPassword(zip))
        for (z in listOf(zip, repoZip)) {
            val cfg = Config(tmp.newFolder())
            val sum = SetupBackup.import(cfg, z)
            assertTrue(sum.files.toString(), sum.files.containsAll(listOf("catalog_sources.txt", "cli_backends.txt", "excluded_models.txt", "commands/review.md", "commands/fix.md")))
            assertEquals("true", cfg[StarterPack.OFFERED_KEY])
            assertTrue(cfg.all().keys.none { SetupBackup.isSecret(it) })
            assertEquals(StarterPack.EXCLUDE_PATTERNS, ExcludedModels(File(cfg.dir, ExcludedModels.FILE_NAME)).patterns())
            assertEquals(6, File(cfg.dir, "commands").listFiles()!!.size)
        }
        assertTrue(File("build.gradle.kts").readText().contains("register<JavaExec>(\"starterZip\")"))
        assertTrue(File("build-release.sh").readText().contains("claudia-starter-config.zip"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun starterDialogButtons() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia(); c.checkStarter()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        onNodeWithContentDescription(STARTER_DIALOG).assertExists()
        onNodeWithContentDescription(STARTER_SELF).assertExists()
        onNodeWithContentDescription(STARTER_APPLY).performClick(); waitForIdle()
        onNodeWithContentDescription(STARTER_DIALOG).assertDoesNotExist()
        assertEquals(6, c.slash.list().size)
    }

    // ------------------------------------------------------------------ Modelle A–Z, Klick übernimmt

    @OptIn(ExperimentalTestApi::class)
    @Test fun providerModelsSortedAzAndClickSelects() = runDesktopComposeUiTest(width = 1360, height = 1200) {
        val p = Provider("x", "X", "https://x/v1")
        assertEquals(listOf("Alpha", "beta", "Gamma", "zeta"), sortModelsAz(listOf("zeta", "Gamma", "Alpha", "beta").map { LlmModel(p, it) }).map { it.id })
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        c.openSettings(Claudia.SettingsPage.MODELS); waitForIdle()
        onNodeWithContentDescription(PROVIDER_EXPAND + "llm7-io").performScrollTo().performClick(); waitForIdle()
        // Anbieter stehen A → Z (LLM7 in der Mitte): letzte Modellzeile in den Blick holen, dann alle drei gemeinsam messen
        onNodeWithContentDescription(MODEL_PICK_ROW + "llm7-io:gamma-chat").performScrollTo(); waitForIdle()
        val ys = listOf("Alpha-coder", "beta-test", "gamma-chat").map { onNodeWithContentDescription(MODEL_PICK_ROW + "llm7-io:$it").getBoundsInRoot().top }
        assertEquals("A–Z", ys.sorted(), ys)
        onNodeWithContentDescription(MODEL_PICK_ROW + "llm7-io:gamma-chat").performScrollTo().performClick(); waitForIdle()
        assertEquals("llm7-io:gamma-chat", c.model.value?.key)
        onNodeWithText("gamma-chat  ·", substring = true).assertExists()                          // oben in der Kopfleiste
    }

    // ------------------------------------------------------------------ Klon: Anbieter-Keys fernverwalten

    @Test fun cloneSetsAndDeletesProviderKeysAndReloadsModels() {
        val c = claudia(lock = SecureLock("ab".repeat(32)), gui = false)
        val tools = c.servedTools().associateBy { it.name }
        listOf(CloneAdmin.SET_PROVIDER_KEY, CloneAdmin.DELETE_PROVIDER_KEY).forEach { assertFalse(it, tools.getValue(it).readOnly) }
        assertTrue(c.models.value.none { it.provider.name == "groq" })
        val r = tools.getValue(CloneAdmin.SET_PROVIDER_KEY).handler(JSONObject().put("providerId", "groq").put("key", "gsk_test_1234567890"))
        assertTrue(r.optBoolean("ok")); assertEquals("groq", r.optString("providerId"))
        assertFalse("Key nie in der Antwort", r.toString().contains("gsk_test"))
        assertEquals("gsk_test_1234567890", Config(c.config.dir)["provider.groq.key"])
        assertTrue("Katalog sofort neu geladen", c.models.value.any { it.id == "llama-3.3-70b-versatile" })
        assertEquals(1, r.optInt("provider_models"))
        val d = tools.getValue(CloneAdmin.DELETE_PROVIDER_KEY).handler(JSONObject().put("providerId", "groq"))
        assertTrue(d.optBoolean("removed")); assertNull(Config(c.config.dir)["provider.groq.key"])
        assertTrue(c.models.value.none { it.provider.name == "groq" })
        // eigener Endpunkt
        val e = tools.getValue(CloneAdmin.SET_PROVIDER_KEY).handler(JSONObject().put("providerId", "custom").put("key", "sk-custom-123456")
            .put("url", "https://llm.example.org/v1").put("model", "my-model").put("name", "Werkstatt"))
        assertTrue(e.optBoolean("ok")); assertEquals("sk-custom-123456", Config(c.config.dir)["provider.${e.optString("providerId")}.key"])
        // ungültig
        listOf(JSONObject().put("providerId", "../etc").put("key", "x".repeat(20)), JSONObject().put("providerId", "groq").put("key", "kurz"),
            JSONObject().put("providerId", "custom").put("key", "x".repeat(20))).forEach { a ->
            try { tools.getValue(CloneAdmin.SET_PROVIDER_KEY).handler(a); fail("angenommen: $a") } catch (_: IllegalArgumentException) {}
        }
        assertEquals(listOf("hugging-face", "openrouter", "groq", "mistral-ai", "anthropic", "openai", "custom"), CloneAdmin.KEY_PROVIDERS.keys.toList())
    }

    @Test fun normalInstanceAsksHumanBeforeRemoteKeyChange() {
        val c = claudia()
        c.gate = app.claudia.tools.ConfirmationGate { false }
        try { c.servedTools().single { it.name == CloneAdmin.SET_PROVIDER_KEY }.handler(JSONObject().put("providerId", "groq").put("key", "gsk_test_1234567890")); fail() }
        catch (e: IllegalStateException) { assertTrue(e.message!!.contains("abgelehnt")) }
        assertNull(c.config["provider.groq.key"])
    }

    // ------------------------------------------------------------------ Klon: 429 → nächstes Modell

    private fun scripted(fails: Set<String>, calls: MutableList<String>) = object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            calls += model.id
            if (model.id in fails) throw LlmException("HTTP 429 Too Many Requests", 429)
            return ChatReply("ok von ${model.id}", emptyList())
        }
    }

    @Test fun headlessCloneFallsBackOn429IncludingLocalModels() = runBlocking {
        val gw = Provider.freeLlmApi("http://127.0.0.1:3001/v1")
        val local = LlmModel(gw, "auto"); val ollama = LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b")
        val paid = LlmModel(Provider.OPENROUTER, "anthropic/claude-sonnet", free = false)
        val cli = LlmModel(Provider("CLAUDE_CLI", "Claude CLI", "/usr/bin/claude", cli = app.claudia.llm.CliSpec(listOf("/usr/bin/claude"))), "sonnet", free = false)
        val cloud = LlmModel(Provider("groq", "Groq", "https://g/v1"), "llama-3.3-70b")
        val msg = listOf(JSONObject().put("role", "user").put("content", "x"))
        // Klon: lokales Gateway im 429 → weicher auf Ollama bzw. Cloud aus; nie kostenpflichtig oder CLI
        val calls = mutableListOf<String>()
        val clone = FallbackChat(scripted(setOf("auto"), calls), { listOf(local, paid, cli, ollama, cloud) }, maxAlternatives = 5, includeLocal = { true })
        val r = clone.complete(local, msg, JSONArray())
        assertTrue(r.content, r.content == "ok von qwen2.5-coder:7b" || r.content == "ok von llama-3.3-70b")
        assertTrue(calls.none { it == "anthropic/claude-sonnet" || it == "sonnet" })
        assertTrue("bleibt beim Ausweichmodell", clone.replacementFor(local) != null)
        // alle limitiert → klare Meldung
        val all = FallbackChat(scripted(setOf("auto", "qwen2.5-coder:7b", "llama-3.3-70b"), mutableListOf()), { listOf(local, ollama, cloud) }, includeLocal = { true }, sleep = {})
        try { all.complete(local, msg, JSONArray()); fail() } catch (e: LlmException) { assertTrue(e.message!!.contains("Rate-Limit")) }
        // Oberfläche (nicht headless): lokales Modell weicht wie bisher nicht aus
        val gui = FallbackChat(scripted(setOf("auto"), mutableListOf()), { listOf(local, ollama, cloud) })
        try { gui.complete(local, msg, JSONArray()); fail() } catch (e: LlmException) { assertEquals(429, e.status) }
        // im Klon verdrahtet: gui = false
        val fails = mutableListOf<String>()
        val c = claudia(lock = SecureLock("cd".repeat(32)), gui = false, chat = scripted(setOf("gamma-chat"), fails))
        val ans = c.fallback.complete(c.models.value.single { it.id == "gamma-chat" }, msg, JSONArray())
        assertTrue(ans.content!!.startsWith("ok von ")); assertFalse(ans.content!!.endsWith("gamma-chat"))
    }

    // ------------------------------------------------------------------ Ticker, Schritt-Limit, CPU, SSH

    @Test fun activityTickerStepLimitCpuAndTunnel() = runBlocking {
        assertEquals(80, AgentLoop.DEFAULT_MAX_STEPS)
        assertEquals("▸ Lese src/Main.kt …", AgentLoop.activityText("read_file", JSONObject().put("path", "src/Main.kt")))
        assertEquals("▸ Bearbeite a.txt …", AgentLoop.activityText("edit_file", JSONObject().put("path", "a.txt")))
        assertEquals("▸ Führe aus ./gradlew test …", AgentLoop.activityText("run_shell", JSONObject().put("command", "./gradlew test")))
        assertEquals("▸ Delegiere an Klon c1 …", AgentLoop.activityText("delegate_task", JSONObject().put("peer", "c1")))
        val cfg = Config(tmp.newFolder()); assertEquals(80, cfg.maxToolSteps); cfg.maxToolSteps = 5; assertEquals(5, Config(cfg.dir).maxToolSteps); cfg.maxToolSteps = 1; assertEquals("mindestens 5", 5, cfg.maxToolSteps)
        // Schleife nutzt das eingestellte Limit und meldet Aktivität (zuletzt null)
        val acts = mutableListOf<String?>()
        var n = 0
        val endless = object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) =
            ChatReply(null, listOf(app.claudia.llm.ToolCall("c${n++}", "read_file", JSONObject().put("path", "x").put("n", n)))) }
        val ans = AgentLoop(endless, ToolRegistry(emptyList()), { true }, History(), { "S" }, steps = { cfg.maxToolSteps }, onActivity = { acts += it })
            .run("los", LlmModel(Provider.OLLAMA, "m"))
        assertTrue(ans, ans.startsWith("Abgebrochen: mehr als 5 Schritte"))
        assertTrue(acts.contains("▸ Lese x …")); assertTrue(acts.any { it?.contains("Schritt 5/5") == true }); assertNull(acts.last())
        // Container-CPU: cgroup-Datei, sonst ps
        val cg = tmp.newFolder("cg"); File(cg, "cpu.stat").writeText("usage_usec 1000\n"); File(cg, "cpu.max").writeText("200000 100000\n")
        val (pct, src) = CloneAdmin.containerCpu(cg, sampleMs = 10, cores = 8) { null }!!
        assertEquals(0.0, pct, 0.01); assertTrue(src, src.startsWith("cgroup (2.0 Kerne)"))
        assertEquals(20.0 to "ps", CloneAdmin.containerCpu(tmp.newFolder("leer"), sampleMs = 1, cores = 2) { "10.0\n 30.0\n" })
        assertNull(CloneAdmin.containerCpu(tmp.newFolder("nix"), sampleMs = 1, cores = 2) { null })
        assertTrue(CloneAdmin.systemInfo(tmp.root).has("cpus"))
        assertEquals("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L 47950:127.0.0.1:47920 <nutzer>@<server>", SecureClone("x", "ab".repeat(32), 0, "amd64", 47950).sshCommand)
        assertTrue(File("build-secure-clone.sh").readText().contains("ssh -f -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -N -L"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun tickerShowsDuringAnswerAndChatInputIsCompact() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val gate = CompletableDeferred<Unit>()
        val c = claudia(chat = object : ChatBackend { override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply { gate.await(); return ChatReply("fertig", emptyList()) } })
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        // Eingabe einzeilig 38–40 dp
        val h = onNodeWithContentDescription(CHAT_INPUT).getBoundsInRoot().let { it.bottom - it.top }
        assertTrue("Eingabe $h", h >= 38.dp && h <= 40.5.dp)
        onNodeWithContentDescription(ACTIVITY_TICKER).assertDoesNotExist()
        assertTrue(c.send("Hallo"))
        waitUntil(3000) { runCatching { onNodeWithContentDescription(ACTIVITY_TICKER).assertExists() }.isSuccess }
        onNodeWithText("Denke nach", substring = true).assertExists()
        gate.complete(Unit)
        waitUntil(5000) { !c.busy.value }; waitForIdle()
        onNodeWithContentDescription(ACTIVITY_TICKER).assertDoesNotExist()
        // weitere Felder ebenfalls kompakt (Einstellungen → eigener Endpunkt / Keys)
        c.openSettings(Claudia.SettingsPage.MCP); waitForIdle()
        onNodeWithText("+ MCP-Server (URL & Token)").performScrollTo().performClick(); waitForIdle()
        val fields = onAllNodes(androidx.compose.ui.test.hasSetTextAction()).fetchSemanticsNodes().map { it.boundsInRoot.height / density.density }
        assertTrue("alle Felder 38–40 dp: $fields", fields.isNotEmpty() && fields.all { it in 38f..40.5f })
    }

    /** HANDBUCH.md: Kapitel lückenlos 1…N (keine „5a“), Inhaltsverzeichnis = Überschriften, Querverweise gültig. */
    @Test fun handbookChaptersNumberedWithoutGaps() {
        val md = java.io.File("HANDBUCH.md").readText()
        val heads = md.lines().mapNotNull { app.claudia.ui.HANDBOOK_CHAPTER_RE.find(it)?.groupValues }
        assertTrue("genug Kapitel: ${heads.size}", heads.size >= 20)
        assertEquals((1..heads.size).map { it.toString() }, heads.map { it[1] })
        assertFalse("keine Buchstaben-Nummern", Regex("""(?m)^(## )?\d+[a-z]\. """).containsMatchIn(md))
        val toc = md.substringAfter("## Inhalt").substringBefore("---").lines().map { it.trim() }.filter { it.isNotEmpty() }
        assertEquals(heads.map { "${it[1]}. ${it[2]}" }, toc)
        Regex("""Kapitel (\d+)""").findAll(md).forEach { assertTrue("Verweis ${it.value}", it.groupValues[1].toInt() in 1..heads.size) }
        // Code-Zäune paarweise (Inline-Code am Zeilenanfang zählt nicht) – sonst würde der Rest als Code gesetzt
        assertTrue("Code-Blöcke geschlossen", md.lines().count { app.claudia.ui.HANDBOOK_FENCE_RE.matches(it.trim()) } % 2 == 0)
        // ins Paket eingebettet ist genau diese Fassung
        assertEquals(md.trim(), app.claudia.Help.handbook()?.trim())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun handbookTocScrollsToChapter() = runDesktopComposeUiTest(width = 1360, height = 860) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        waitForIdle()
        c.openHelp(handbook = true); waitForIdle()
        val n = java.io.File("HANDBUCH.md").readLines().count { app.claudia.ui.HANDBOOK_CHAPTER_RE.matches(it) }
        val layer = onNodeWithContentDescription(app.claudia.ui.HELP_LAYER).fetchSemanticsNode().boundsInRoot
        val y = { k: Int -> onNodeWithContentDescription(HANDBOOK_CHAPTER + k, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y / density.density }
        assertTrue("Kapitel 15 anfangs weit unten", y(15) > 860f)
        // alle Kapitel werden als Überschrift gesetzt (nicht als Code) und Fließtext nach Kapitel 10 ist normaler Text
        (1..n).forEach { onNodeWithContentDescription(HANDBOOK_CHAPTER + it, useUnmergedTree = true).assertExists() }
        // jeder einzelne Eintrag (auch das frühere „5a“ = 6) springt exakt zu seinem Kapitel
        (1..n).forEach { k ->
            onNodeWithContentDescription(HANDBOOK_TOC + k).performScrollTo().performClick()
            waitForIdle(); mainClock.advanceTimeBy(1000); waitForIdle()
            onNodeWithContentDescription(HANDBOOK_CHAPTER + k, useUnmergedTree = true).assertIsDisplayed()
            val top = y(k); val layerTop = layer.top / density.density
            // oben im Inhalt; nur die letzten Kapitel dürfen tiefer stehen (Ende des Dokuments erreicht)
            if (k <= n - 3) assertTrue("Kapitel $k oben: $top (Ebene ab $layerTop)", top - layerTop in 0f..160f)
        }
    }
}
