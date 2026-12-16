package app.claudia

import androidx.compose.ui.test.*
import app.claudia.channel.*
import app.claudia.core.CloneHandover
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Git-Monitor gegen Attrappen von GitHub, Gitea/Forgejo (Codeberg) und GitLab. */
@OptIn(ExperimentalTestApi::class)
class GitMonitorTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closing = mutableListOf<AutoCloseable>()
    private val channels = mutableListOf<MessageChannel>()
    private val apps = mutableListOf<Claudia>()

    @After fun tearDown() {
        apps.forEach { runCatching { it.shutdown() } }
        runBlocking { channels.forEach { it.disconnect() } }
        scope.cancel()
        closing.forEach { it.close() }
    }

    private fun mock(p: GitPlatform) = MockGit(p).also { closing += it }
    private fun channel(c: GitMonitorConfig, state: File? = null) = GitMonitorMessageChannel(c, scope, stateFile = state, pollMs = 50)

    /** Verbinden, den ersten Abruf (nur Stand merken) abwarten und Meldungen mitschreiben. */
    private fun listen(c: MessageChannel): CopyOnWriteArrayList<IncomingMessage> {
        channels += c
        val got = CopyOnWriteArrayList<IncomingMessage>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { c.incoming.collect { got += it } }
        runBlocking { c.connect() }
        waitFor(what = "Git-Monitor verbunden") { c.status.value.state == ChannelStatus.State.CONNECTED }
        return got
    }

    private fun parse(text: String) = GitRepos.parse(text)

    // ---------------------------------------------------------------- Eingaben

    @Test fun shortFormsAndAddressesAreUnderstood() {
        val p = parse("github:owner/repo, codeberg:a/b\ngitlab:gruppe/unter/projekt\nhttps://git.example.org/owner/repo.git\n" +
            "https://github.com/x/y/issues/12 https://gitlab.com/g/h/-/issues codeberg.org/c/d")
        assertEquals(emptyList<String>(), p.invalid)
        assertEquals(listOf(
            GitRepo(GitPlatform.GITHUB, "https://github.com", "owner/repo"),
            GitRepo(GitPlatform.GITEA, "https://codeberg.org", "a/b"),
            GitRepo(GitPlatform.GITLAB, "https://gitlab.com", "gruppe/unter/projekt"),
            GitRepo(null, "https://git.example.org", "owner/repo"),
            GitRepo(GitPlatform.GITHUB, "https://github.com", "x/y"),
            GitRepo(GitPlatform.GITLAB, "https://gitlab.com", "g/h"),
            GitRepo(GitPlatform.GITEA, "https://codeberg.org", "c/d")), p.repos)
        // dasselbe Repository nur einmal, Unterordner gehören bei Gitea zum Server
        assertEquals(1, parse("github:Owner/Repo, https://github.com/owner/repo").repos.size)
        assertEquals(GitRepo(GitPlatform.GITEA, "https://example.org/git", "o/r"), parse("gitea:https://example.org/git/o/r").repos.single())
    }

    @Test fun nonsenseIsRejectedWithoutRepeatingCredentials() {
        val p = parse("owner/repo, github:nur-einer, ftp://x.org/a/b, unbekannt:a/b, https://ich:geheim@git.example.org/a/b, github:a/..")
        assertEquals(emptyList<GitRepo>(), p.repos)
        assertEquals(6, p.invalid.size)
        assertFalse(p.invalid.toString(), "geheim" in p.invalid.toString())
    }

    @Test fun aTokenNeverReachesAnotherServer() {
        val repos = parse("github:a/b, codeberg:c/d").repos
        assertNotNull(GitTokens.parse("ghp_einer").problem(repos))
        val t = GitTokens.parse("github=ghp_eins, codeberg.org=zwei")
        assertNull(t.problem(repos))
        assertEquals(listOf("ghp_eins", "zwei"), repos.map { t.of(it) })
        val partial = GitTokens.parse("github.com=ghp_eins")
        assertNull(partial.problem(repos)); assertNull(partial.of(repos[1]))
        assertEquals("ghp_einer", GitTokens.parse("ghp_einer").of(repos[0]))
    }

    // ---------------------------------------------------------------- Plattformen

    /** Alter Bestand bleibt still, Neues von anderen wird genau einmal gemeldet, Eigenes nie, und es wird nur gelesen. */
    private fun reportsOnlyNewFromOthers(p: GitPlatform) {
        val server = mock(p)
        val alt = server.open("bob", "Altes Issue", old = true)
        server.comment(alt, "bob", "Alter Kommentar", old = true)
        val altPull = server.open("bob", "Alter PR", pull = true, old = true)
        server.token = "geheimer-token"
        val c = channel(GitMonitorConfig(true, server.spec, listOf("Meshchosei"), token = "geheimer-token"))
        val got = listen(c)
        waitFor(what = "unveränderte Antworten (304)") { server.unchanged.size >= 3 }
        assertEquals(emptyList<String>(), got.map { it.text })

        val neu = server.open("alice", "Absturz beim Start")
        server.open("meshchosei", "Eigenes Issue")
        server.open("carol", "Behebt den Absturz", pull = true)
        waitFor(what = "Issue und Pull Request") { got.size == 2 }
        server.comment(alt, "dave", "Bei mir auch")
        server.comment(neu, "meshchosei", "Eigener Kommentar")
        if (p == GitPlatform.GITLAB) server.comment(alt, "system", "changed the description")
        waitFor(what = "Kommentar") { got.size == 3 }
        server.comment(altPull, "erin", "Sieht gut aus")
        waitFor(what = "Kommentar am Pull Request") { got.size == 4 }
        Thread.sleep(300)
        assertEquals(got.map { it.text }.toString(), 4, got.size)
        assertEquals(setOf("alice", "carol", "dave", "erin"), got.map { it.sender }.toSet())
        fun of(who: String) = got.first { it.sender == who }
        assertTrue(of("alice").text, of("alice").text.startsWith("Neues Issue team/projekt#${neu.number} von alice: Absturz beim Start\nText zu"))
        assertTrue(of("carol").text, of("carol").text.startsWith(if (p == GitPlatform.GITLAB) "Neuer Merge Request team/projekt!" else "Neuer Pull Request team/projekt#"))
        assertTrue(of("dave").text, of("dave").text.startsWith("Neuer Kommentar zu team/projekt#${alt.number} von dave") && "Bei mir auch" in of("dave").text)
        assertTrue(of("dave").metadata["url"]!!.startsWith(server.url))
        assertNull(c.status.value.error)
        assertEquals(setOf("GET"), server.requests.map { it.method }.toSet())
    }

    @Test fun gitHub() = reportsOnlyNewFromOthers(GitPlatform.GITHUB)
    @Test fun codebergGiteaForgejo() = reportsOnlyNewFromOthers(GitPlatform.GITEA)
    @Test fun gitLab() = reportsOnlyNewFromOthers(GitPlatform.GITLAB)

    @Test fun ownServersAreRecognisedByTheirInterface() {
        for (p in GitPlatform.entries) {
            val server = mock(p)
            server.token = "nur-fuer-das-repository"
            val c = channel(GitMonitorConfig(true, server.url + "/team/projekt", token = "nur-fuer-das-repository"))
            val text = runBlocking { c.testConnection() }.getOrThrow()
            assertTrue(text, p.label in text)
            // die Erkennung fragt ohne Token
            server.requests.filter { "version" in it.path || "meta" in it.path }.forEach { assertTrue(it.path, "authorization" !in it.headers && "private-token" !in it.headers) }
        }
    }

    @Test fun onlySelectedEventsAreReported() {
        for (p in GitPlatform.entries) {
            val server = mock(p)
            val alt = server.open("bob", "Alt", old = true)
            val got = listen(channel(GitMonitorConfig(true, server.spec, issues = false, pulls = false)))
            server.open("alice", "Neu"); server.open("alice", "Neu", pull = true)
            server.comment(alt, "dave", "Kommentar")
            waitFor(what = "Kommentar ($p)") { got.isNotEmpty() }
            Thread.sleep(200)
            assertEquals(listOf("dave"), got.map { it.sender })
        }
    }

    @Test fun gitLabWithoutCommentAccessStillReportsIssues() {
        val server = mock(GitPlatform.GITLAB)
        val alt = server.open("bob", "Alt", old = true)
        server.notesNeedToken = true
        val c = channel(GitMonitorConfig(true, server.spec))
        val got = listen(c)
        server.comment(alt, "dave", "unsichtbar")
        server.open("alice", "Neu")
        waitFor(what = "Issue") { got.any { it.sender == "alice" } }
        waitFor(what = "Hinweis") { c.status.value.error?.contains("nur mit Token") == true }
        assertEquals(ChannelStatus.State.CONNECTED, c.status.value.state)
    }

    @Test fun restartReportsWhatHappenedMeanwhileButNothingTwice() {
        for (p in GitPlatform.entries) {
            val server = mock(p)
            val alt = server.open("bob", "Alt", old = true)
            val state = File(tmp.newFolder(), GitMonitorMessageChannel.STATE_FILE)
            val config = GitMonitorConfig(true, server.spec)
            val first = channel(config, state)
            val got = listen(first)
            server.open("alice", "Eins")
            waitFor(what = "erste Meldung ($p)") { got.size == 1 }
            runBlocking { first.disconnect() }
            server.open("carol", "Zwei"); server.comment(alt, "dave", "Zwischendurch")
            val later = listen(channel(config, state))
            waitFor(what = "Nachgeholtes ($p)") { later.size == 2 }
            Thread.sleep(200)
            assertEquals(setOf("carol", "dave"), later.map { it.sender }.toSet())
            assertFalse("keine Inhalte im Stand", "Zwischendurch" in state.readText())
        }
    }

    @Test fun usedUpLimitPausesRequests() {
        val server = mock(GitPlatform.GITHUB)
        server.refuse = 403 to mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to (System.currentTimeMillis() / 1000 + 600).toString())
        val c = channel(GitMonitorConfig(true, server.spec)).also { channels += it }
        runBlocking { c.connect() }
        waitFor(what = "Hinweis auf das Limit") { c.status.value.error?.contains("Abruflimit") == true }
        Thread.sleep(400)
        assertEquals(1, server.requests.size)
    }

    // ---------------------------------------------------------------- Test-Knopf und „nur lesen“

    @Test fun testChecksEveryRepository() {
        val good = mock(GitPlatform.GITHUB)
        val other = mock(GitPlatform.GITEA)
        val ok = runBlocking { channel(GitMonitorConfig(true, good.spec + "\n" + other.spec)).testConnection() }
        assertTrue(ok.toString(), ok.getOrThrow().startsWith("2 erreichbar"))
        val bad = runBlocking { channel(GitMonitorConfig(true, good.spec + ", github:${good.url}/team/fehlt")).testConnection() }
        assertTrue(bad.toString(), "team/fehlt: Nicht gefunden" in bad.exceptionOrNull()!!.message!!)
        good.token = "x"
        assertTrue(runBlocking { channel(GitMonitorConfig(true, good.spec)).testConnection() }.isFailure)
        assertTrue(runBlocking { channel(GitMonitorConfig(true, "")).testConnection() }.isFailure)
    }

    @Test fun movedRepositoryDoesNotTakeTheTokenAlong() {
        val server = mock(GitPlatform.GITHUB); val foreign = mock(GitPlatform.GITHUB)
        server.refuse = 301 to mapOf("Location" to foreign.url + "/api/v3/repos/team/projekt")
        val r = runBlocking { channel(GitMonitorConfig(true, server.spec, token = "geheim")).testConnection() }
        assertTrue(r.toString(), "verschoben" in r.exceptionOrNull()!!.message!!)
        assertEquals(0, foreign.requests.size)
    }

    @Test fun sendingIsImpossible() {
        val server = mock(GitPlatform.GITHUB)
        assertTrue(runBlocking { channel(GitMonitorConfig(true, server.spec)).send(OutgoingMessage("Hallo", "team/projekt#1")) }.isFailure)
        assertEquals(0, server.requests.size)
    }

    // ---------------------------------------------------------------- Einstellungen

    @Test fun defaultsAreSafeAndValuesRoundTrip() {
        val config = Config(tmp.newFolder())
        val d = GitMonitorConfig.load(config)
        assertFalse(d.enabled); assertFalse(d.autoReplyWithAi); assertTrue(d.tokenSaver)
        assertTrue(d.issues && d.comments && d.pulls)
        assertEquals(300, d.pollSeconds); assertNull(d.forwardTo)
        val c = GitMonitorConfig(true, "github:a/b\ncodeberg:c/d", listOf("ich", "bot"), "github.com=geheim1", false, true, false, 900, ChannelType.NTFY)
        c.values().forEach { (k, v) -> config[ChannelKeys.key(ChannelType.GIT, k)] = v }
        assertEquals(c, GitMonitorConfig.load(Config(config.dir)))
        assertFalse("geheim1" in c.toString())
        config[ChannelKeys.key(ChannelType.GIT, GitMonitorConfig.FORWARD_TO)] = "git"          // nie an sich selbst
        assertNull(GitMonitorConfig.load(config).forwardTo)
    }

    @Test fun cloneGetsForwardingOnlyWithItsTarget() {
        val config = Config(tmp.newFolder())
        GitMonitorConfig(true, "github:a/b", forwardTo = ChannelType.NTFY).values().filterValues { it.isNotEmpty() }
            .forEach { (k, v) -> if (k != ChannelKeys.AUTO_REPLY) config[ChannelKeys.key(ChannelType.GIT, k)] = v }
        config[ChannelKeys.key(ChannelType.NTFY, "topic")] = "thema"
        val alone = CloneHandover(setOf(ChannelType.GIT)).settings(config)
        assertNull(alone["channel.git.forward_to"]); assertEquals("false", alone["channel.git.auto_reply"])
        assertEquals("ntfy", CloneHandover(setOf(ChannelType.GIT, ChannelType.NTFY)).settings(config)["channel.git.forward_to"])
    }

    @Test fun forwardingNeedsAFixedReceiver() {
        assertTrue(runCatching { EmailMessageChannel(EmailConfig(allowedSenders = listOf("*")), scope).noticeTarget() }.isFailure)
        assertEquals("ich@example.org", EmailMessageChannel(EmailConfig(allowedSenders = listOf("*", "ich@example.org")), scope).noticeTarget())
        assertTrue(runCatching { TelegramMessageChannel(TelegramConfig(allowedSenders = listOf("*")), scope).noticeTarget() }.isFailure)
        assertEquals("42", TelegramMessageChannel(TelegramConfig(allowedSenders = listOf("42")), scope).noticeTarget())
    }

    // ---------------------------------------------------------------- Ganzer Weg

    /** KI an, Weiterleitung an ntfy: Entwurf nur im Tab, Meldung bei ntfy, am Git-Server ausschließlich Leseanfragen. */
    @Test fun draftStaysLocalAndNoticeIsForwarded() {
        val server = mock(GitPlatform.GITEA)
        server.open("bob", "Alt", old = true)
        val ntfy = MockNtfy().also { closing += it }
        val prompts = CopyOnWriteArrayList<String>()
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                prompts += messages.joinToString("\n") { it.toString() } + "\nWERKZEUGE=" + tools.length()
                return ChatReply("ENTWURF: Danke für die Meldung", emptyList())
            }
        }
        val home = tmp.newFolder()
        val c = Claudia(Config(tmp.newFolder()), llmOverride = backend, mcpPort = 0, scratchDir = tmp.newFolder(),
            instancesDir = tmp.newFolder(), discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, autoFollowUp = false).also { apps += it }
        c.setWorkspace(tmp.newFolder())
        c.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        fun connected(t: ChannelType) = c.channels.channels.value[t]?.status?.value?.state == ChannelStatus.State.CONNECTED
        c.saveChannelValues(ChannelType.NTFY, mapOf("enabled" to "true", "server_url" to ntfy.url, "topic" to "thema-test", "token" to "tk_test"))
        waitFor(what = "ntfy verbunden") { connected(ChannelType.NTFY) }
        c.saveChannelValues(ChannelType.GIT, mapOf("enabled" to "true", "repos" to server.spec, "poll_seconds" to "10",
            "auto_reply" to "true", "forward_to" to "ntfy"))
        waitFor(what = "Git-Monitor verbunden") { connected(ChannelType.GIT) }

        server.open("alice", "Absturz")
        waitFor(30_000, "Weiterleitung an ntfy") { ntfy.published().isNotEmpty() }
        assertTrue(ntfy.published().single().body, ntfy.published().single().body.startsWith("Neues Issue team/projekt#2 von alice: Absturz"))
        fun tab() = c.sessions.value.first { it.channel == "GIT" }
        waitFor(30_000, "Entwurf im Tab") { c.sessions.value.any { it.channel == "GIT" } && tab().history.events.value.any { "ENTWURF" in it.text } && !tab().busy.value }
        assertTrue(prompts.first(), "WERKZEUGE=0" in prompts.first() && "nicht veröffentlicht" in prompts.first())
        // Eingaben in diesem Tab gehen an die KI, nicht nach außen
        val before = prompts.size
        assertTrue(c.enqueue("Bitte freundlicher", tab()))
        waitFor(30_000, "Überarbeitung") { prompts.size > before }
        Thread.sleep(300)
        assertEquals(setOf("GET"), server.requests.map { it.method }.toSet())
        assertEquals(1, ntfy.published().size)
    }

    @Test fun cardSavesAndTestTurnsGreenOrRed() = runDesktopComposeUiTest(width = 1360, height = 1400) {
        val server = mock(GitPlatform.GITLAB)
        val c = Claudia(Config(tmp.newFolder()), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            autoFollowUp = false, gui = true).also { apps += it }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(Claudia.SettingsPage.CHANNELS); c.focusChannel(ChannelType.GIT); waitForIdle()
        fun field(label: String) = onNodeWithContentDescription(channelField(ChannelType.GIT, label))
        fun test(state: String) {
            onNodeWithContentDescription("Git-Monitor-Test").performScrollTo().performClick()
            waitUntil(10_000) { onAllNodes(hasContentDescription("Git-Monitor-Test") and hasStateDescription(state)).fetchSemanticsNodes().isNotEmpty() }
        }
        fun stored() = GitMonitorConfig.load(Config(c.config.dir))

        field("Überwachte Repositories").performScrollTo().performTextInput(server.spec + "\n" + server.url + "/team/projekt")
        test(MATRIX_TEST_OK)
        assertEquals(1, GitRepos.parse(stored().repositories).repos.size)
        field("Überwachte Repositories").performScrollTo().performTextInput("\n" + server.url + "/team/fehlt\n")
        test(MATRIX_TEST_FAILED)

        field("Kommentare").performScrollTo().assertIsSelected().performClick(); waitForIdle()
        assertFalse(stored().comments)
        onNodeWithContentDescription(MATRIX_AUTO_REPLY).performScrollTo().assertIsNotSelected()
        onNodeWithContentDescription(GIT_FORWARD + GIT_FORWARD_NONE).performScrollTo().assertIsSelected()
        assertEquals(0, onAllNodesWithContentDescription(GIT_FORWARD + "ntfy").fetchSemanticsNodes().size)
    }
}
