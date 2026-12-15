package app.claudia

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.claudia.channel.ChannelStatus
import app.claudia.channel.ChannelType
import app.claudia.channel.MatrixConfig
import app.claudia.core.Config
import app.claudia.core.HttpResult
import app.claudia.ui.MATRIX_CHANNEL_MODEL
import app.claudia.ui.MATRIX_TAKE_MODEL
import app.claudia.ui.MATRIX_RESET_MODEL
import kotlinx.coroutines.runBlocking
import app.claudia.core.SetupBackup
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.agent.HistoryEvent
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.llm.ToolCall
import app.claudia.tools.ConfirmRequest
import app.claudia.tools.ConfirmationGate
import androidx.compose.ui.test.getBoundsInRoot
import app.claudia.ui.CHANNEL_CARD_ROW
import app.claudia.ui.CHANNEL_MANAGE
import app.claudia.ui.CHANNEL_OPEN
import app.claudia.ui.CHANNEL_RAIL
import app.claudia.ui.CHAT_INPUT
import app.claudia.ui.MATRIX_AUTO_REPLY
import app.claudia.ui.MATRIX_ENABLED
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.MATRIX_RESULT
import app.claudia.ui.MATRIX_SENDERS
import app.claudia.ui.MATRIX_ROOM
import app.claudia.ui.MATRIX_TEST
import app.claudia.ui.MATRIX_TEST_FAILED
import app.claudia.ui.MATRIX_TEST_NEUTRAL
import app.claudia.ui.MATRIX_TEST_OK
import app.claudia.ui.SETTINGS_DONE
import app.claudia.ui.Bauhaus
import app.claudia.ui.LocalBauhaus
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.performTextClearance
import app.claudia.ui.MATRIX_TOKEN
import app.claudia.ui.MATRIX_URL
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Matrix ↔ CLAUDiA: Antwort im eigenen Tab, keine automatische Freigabe, Einstellungsseite. */
@OptIn(ExperimentalTestApi::class)
class ChannelIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockMatrix()
    private val apps = mutableListOf<Claudia>()
    private val asked = CopyOnWriteArrayList<ConfirmRequest>()
    @Before fun german() { I18n.lang = Lang.DE }
    @After fun tearDown() { apps.forEach { runCatching { it.shutdown() } }; server.close(); I18n.lang = Lang.DE }

    /** Hält Aufträge mit „warte“ an, bis der Test sie freigibt. */
    private val release = CompletableDeferred<Unit>()

    /** Antwortet mit dem Text; bei „schreibe“ erst ein write_file-Aufruf. */
    private val backend = object : ChatBackend {
        override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
            val last = messages.last()
            if (last.optString("role") == "tool") return ChatReply("Ergebnis: " + last.optString("content").take(60), emptyList())
            val text = last.optString("content")
            if ("warte" in text) release.await()
            return when {
                "schreibe" in text -> ChatReply(null, listOf(ToolCall("t1", "write_file", JSONObject().put("path", "neu.txt").put("content", "x"))))
                "geheim" in text -> ChatReply("Token: ${server.token.padEnd(30, 'x')}", emptyList())
                else -> ChatReply("Antwort auf: " + text.lineSequence().last(), emptyList())
            }
        }
    }

    private fun claudia(config: Config = Config(tmp.newFolder())): Claudia {
        val home = tmp.newFolder()
        return Claudia(config, llmOverride = backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, autoFollowUp = false).also {
            apps += it
            it.setWorkspace(tmp.newFolder())
            it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
            it.gate = ConfirmationGate { req -> asked += req; false }
        }
    }

    private fun matrix(autoReply: Boolean = true) =
        MatrixConfig(true, server.url, server.token, MockMatrix.ROOM, listOf("@ich:test"), autoReply)

    private fun connected(c: Claudia) = waitFor(what = "Matrix verbunden") {
        c.channels.channels.value[ChannelType.MATRIX]?.status?.value?.state == ChannelStatus.State.CONNECTED
    }

    @Test fun configIsPersistedAndTokenTreatedAsSecret() {
        val c = claudia()
        assertFalse("Standard: aus", c.matrixConfig().enabled)
        c.saveMatrixConfig(matrix().copy(enabled = false))
        assertEquals(matrix().copy(enabled = false), MatrixConfig.load(Config(c.config.dir)))
        assertTrue(SetupBackup.isSecret(MatrixConfig.KEY_TOKEN))
        val zip = File(tmp.root, "setup.zip")
        SetupBackup.export(c.config, zip, SetupBackup.KeyMode.OMIT)
        val target = Config(tmp.newFolder())
        SetupBackup.import(target, zip)
        assertEquals("", MatrixConfig.load(target).accessToken)
        assertEquals(MockMatrix.ROOM, MatrixConfig.load(target).defaultRoomId)
    }

    @Test fun answersInItsOwnTabWithoutSwitching() {
        val c = claudia()
        val active = c.activeTab.value
        c.saveMatrixConfig(matrix())
        connected(c)
        server.deliver(server.event("@fremd:test", "ich darf nicht"), server.event("@ich:test", "Hallo"))
        waitFor(what = "Antwort") { server.sent().isNotEmpty() }
        assertEquals(listOf("Antwort auf: Hallo"), server.sentTexts())
        val tab = c.sessions.value.single { it.channel == "MATRIX" }
        assertEquals("Matrix", tab.title.value)
        assertTrue(c.activeTab.value === active)
        assertFalse(active.agent.conversation.any { "Hallo" in it.optString("content") })
    }

    @Test fun writingFromOutsideAlwaysNeedsApproval() {
        val c = claudia()
        assertTrue("Automatik ist an", c.config.autoAllowHome)
        c.saveMatrixConfig(matrix())
        connected(c)
        server.deliver(server.event("@ich:test", "schreibe eine Datei"))
        waitFor(what = "Antwort") { server.sent().isNotEmpty() }
        assertEquals(listOf("write_file"), asked.map { it.tool })
        val tab = c.sessions.value.single { it.channel == "MATRIX" }
        assertFalse(File(tab.workspace.value, "neu.txt").exists())
        assertTrue(server.sentTexts().single(), "abgelehnt" in server.sentTexts().single())
    }

    @Test fun secretsNeverLeaveViaReplyAndDisablingStops() {
        val c = claudia()
        c.saveMatrixConfig(matrix())
        connected(c)
        server.deliver(server.event("@ich:test", "geheim"))
        waitFor(what = "Antwort") { server.sent().isNotEmpty() }
        assertFalse(server.sentTexts().single(), server.token in server.sentTexts().single())
        c.saveMatrixConfig(matrix().copy(enabled = false))
        waitFor(what = "beendet") { c.channels.channels.value.isEmpty() }
    }

    @Test fun headlessStartConnectsAndShutdownReleases() {
        val config = Config(tmp.newFolder())
        matrix().save(config)
        val c = claudia(config)
        c.start()
        connected(c)
        val channel = c.channels.channels.value.getValue(ChannelType.MATRIX)
        assertTrue(Headless.info(c, Headless.Options()).contains("Matrix-Kanal: an"))
        c.shutdown()
        assertEquals(ChannelStatus.State.DISCONNECTED, channel.status.value.state)
    }

    @Test fun typingInTheMatrixTabSendsIntoTheRoomWithoutAiRun() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = claudia()
        c.saveMatrixConfig(matrix())
        connected(c)
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openChannelChat(ChannelType.MATRIX); waitForIdle()
        onNodeWithContentDescription(CHAT_INPUT).performTextInput("Hallo Raum")
        onNodeWithText("Senden").performClick()
        waitUntil(10_000) { c.matrixTab()!!.history.events.value.any { it.delivery == HistoryEvent.Delivery.SENT } }
        waitForIdle()
        onNodeWithText("✓ Gesendet").assertExists()
        assertEquals(listOf("Hallo Raum"), server.sentTexts())
        assertEquals(listOf("Hallo Raum"), c.bubbles())
        assertTrue(c.matrixTab()!!.history.events.value.none { it.kind == HistoryEvent.Kind.ANSWER })
        assertNull("gesendete Nachrichten sind nicht bearbeitbar", c.beginEdit(c.matrixTab()!!.history.events.value.last().seq))

        // eingehend löst weiterhin die KI-Antwort aus
        server.deliver(server.event("@ich:test", "Frage aus Element"))
        waitUntil(10_000) { server.sent().size == 2 }
        assertEquals("Antwort auf: Frage aus Element", server.sentTexts().last())
    }

    @Test fun theMatrixTabSendsWhileBusyAndReportsFailures() {
        val c = claudia()
        c.saveMatrixConfig(matrix())
        connected(c)
        c.openChannelChat(ChannelType.MATRIX)
        server.deliver(server.event("@ich:test", "warte bitte"))
        waitFor(what = "KI-Lauf") { c.matrixTab()!!.busy.value }
        assertTrue(c.enqueue("Zwischendurch", c.matrixTab()))
        waitFor(what = "gesendet") { server.sentTexts() == listOf("Zwischendurch") }
        assertTrue(c.matrixTab()!!.queue.value.isEmpty())
        assertFalse("Befehle gehen nicht in den Raum", c.sendWithAttachments("/unbekannt"))
        release.complete(Unit)
        waitFor(what = "Antwort") { server.sent().size == 2 && !c.matrixTab()!!.busy.value }

        c.saveMatrixConfig(matrix().copy(enabled = false))
        waitFor(what = "Kanal aus") { ChannelType.MATRIX !in c.channels.channels.value }
        assertTrue(c.sendWithAttachments("kommt nicht an"))
        waitFor(what = "Fehlermeldung") { c.matrixTab()!!.history.events.value.any { it.kind == HistoryEvent.Kind.ERROR && "nicht verbunden" in it.text } }
        assertEquals(HistoryEvent.Delivery.FAILED, c.matrixTab()!!.history.events.value.last { it.kind == HistoryEvent.Kind.PROMPT }.delivery)
        assertEquals(2, server.sent().size)
    }

    @Test fun testButtonTurnsGreenOrRedAndResetsOnEdit() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = claudia()
        var theme: Bauhaus? = null
        setContent { ClaudiaTheme(false) { theme = LocalBauhaus.current; ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(Claudia.SettingsPage.CHANNELS); waitForIdle()
        fun button() = onNodeWithContentDescription(MATRIX_TEST)
        fun state() = button().fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        fun result() = onNodeWithContentDescription(MATRIX_RESULT)
        fun test(expected: String) {
            button().performScrollTo().performClick()
            waitUntil(10_000) { state() == expected }
            waitForIdle()
        }
        fun near(a: Color, b: Color) = listOf(a.red - b.red, a.green - b.green, a.blue - b.blue).all { kotlin.math.abs(it) < 0.12f }
        fun filledWith(color: Color): Boolean {
            val pixels = button().captureToImage().toPixelMap()
            return (0 until pixels.width).count { near(pixels[it, pixels.height / 4], color) } > pixels.width / 2
        }
        onNodeWithText("Speichern und anwenden").assertDoesNotExist()
        onNodeWithText("Verbindung testen").assertDoesNotExist()
        onNodeWithText("Testnachricht senden").assertDoesNotExist()
        onNodeWithContentDescription(MATRIX_URL).performTextInput(server.url)
        onNodeWithContentDescription(MATRIX_TOKEN).performTextInput("syt_falsch")
        onNodeWithContentDescription(MATRIX_ROOM).performTextInput(MockMatrix.ROOM)
        assertEquals(MATRIX_TEST_NEUTRAL, state())

        test(MATRIX_TEST_FAILED)
        result().assert(hasText("401 Ungültiger Token"))
        assertTrue("rot", filledWith(theme!!.red))

        onNodeWithContentDescription(MATRIX_TOKEN).performScrollTo().performTextClearance()
        onNodeWithContentDescription(MATRIX_TOKEN).performTextInput(server.token); waitForIdle()
        assertEquals(MATRIX_TEST_NEUTRAL, state())
        result().assertDoesNotExist()

        test(MATRIX_TEST_OK)
        result().assert(hasText("✓ " + MockMatrix.ME))
        assertTrue("grün", filledWith(theme!!.green))
        assertEquals("Testen speichert wie jede Änderung", server.token, c.config[MatrixConfig.KEY_TOKEN])
        assertTrue("keine Testnachricht", server.sent().isEmpty())

        onNodeWithContentDescription(MATRIX_SENDERS).performScrollTo().performTextInput("@ich:test"); waitForIdle()
        assertEquals("Absender sind keine Verbindungsdaten", MATRIX_TEST_OK, state())
        onNodeWithContentDescription(MATRIX_ROOM).performScrollTo().performTextInput("x"); waitForIdle()
        assertEquals(MATRIX_TEST_NEUTRAL, state())
        test(MATRIX_TEST_FAILED)
        result().assert(hasText("Raum nicht gefunden"))
    }

    @Test fun unreadMessagesShowUpAndOpeningTheChatClearsThem() {
        val c = claudia()
        c.saveMatrixConfig(matrix(autoReply = false))
        connected(c)
        val active = c.activeTab.value
        server.deliver(server.event("@ich:test", "Hallo\nzusammen"), server.event("@fremd:test", "nein"), server.event("@ich:test", "noch eine"))
        waitFor(what = "ungelesen") { c.channelUnread.value[ChannelType.MATRIX]?.count == 2 }
        assertEquals("noch eine", c.channelUnread.value.getValue(ChannelType.MATRIX).preview)
        assertTrue(c.activeTab.value === active)
        c.openChannelChat(ChannelType.MATRIX)
        assertEquals("MATRIX", c.activeTab.value.channel)
        assertTrue(c.channelUnread.value.isEmpty())
        waitFor(what = "im Tab") { c.activeTab.value.history.events.value.any { "Hallo" in it.text } }
        server.deliver(server.event("@ich:test", "sichtbar"))
        waitFor(what = "im Tab") { c.activeTab.value.history.events.value.any { "sichtbar" in it.text } }
        assertTrue("sichtbarer Chat zählt nicht", c.channelUnread.value.isEmpty())
    }

    private fun Claudia.matrixTab() = sessions.value.firstOrNull { it.channel == "MATRIX" }
    private fun Claudia.bubbles() = matrixTab()?.history?.events?.value.orEmpty().filter { it.kind == HistoryEvent.Kind.PROMPT }.map { it.text }

    @Test fun switchesAndFieldsSurviveLeavingThePageAndReloading() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(Claudia.SettingsPage.CHANNELS); waitForIdle()
        onNodeWithContentDescription(MATRIX_AUTO_REPLY).performScrollTo().assertIsNotSelected().performClick(); waitForIdle()
        assertTrue("Umschalten speichert sofort", MatrixConfig.load(Config(c.config.dir)).autoReplyWithAi)
        onNodeWithContentDescription(MATRIX_URL).performScrollTo().performTextInput(server.url); waitForIdle()
        assertNull("nicht je Tastendruck", c.config[MatrixConfig.KEY_URL]?.takeIf { it.isNotEmpty() })
        onNodeWithContentDescription(MATRIX_TOKEN).performTextInput(server.token); waitForIdle()
        assertEquals("Feld verlassen speichert", server.url, c.config[MatrixConfig.KEY_URL])
        onNodeWithContentDescription(MATRIX_ROOM).performTextInput(MockMatrix.ROOM)
        onNodeWithContentDescription(MATRIX_SENDERS).performTextInput("@ich:test")
        onNodeWithContentDescription(MATRIX_ENABLED).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(MATRIX_SENDERS).performScrollTo().performTextInput(", @du:test")
        connected(c)
        val before = c.channels.channels.value.getValue(ChannelType.MATRIX)
        onNodeWithContentDescription(SETTINGS_DONE).performClick(); waitForIdle()    // „Fertig“

        val expected = matrix().copy(allowedSenders = listOf("@ich:test", "@du:test"))
        assertEquals(expected, MatrixConfig.load(Config(c.config.dir)))
        assertEquals(expected, c.matrixConfig())
        waitFor(what = "neu gestartet") { c.channels.channels.value[ChannelType.MATRIX].let { it != null && it !== before } }
        connected(c)
        c.openSettings(Claudia.SettingsPage.CHANNELS); waitForIdle()
        onNodeWithContentDescription(MATRIX_AUTO_REPLY).performScrollTo().assertIsSelected()
        onNodeWithContentDescription(MATRIX_ENABLED).performScrollTo().assertIsSelected()
        // der laufende Kanal arbeitet mit den gespeicherten Werten
        Thread.sleep(600)            // MockMatrix: hängende Anfragen beendeter Kanäle würden das Ereignis sonst wegnehmen
        server.deliver(server.event("@du:test", "Hallo"))
        waitUntil(10_000) { server.sent().isNotEmpty() }
        assertEquals(listOf("Antwort auf: Hallo"), server.sentTexts())
    }

    @Test fun aSecondInstanceDoesNotOverwriteTheSettings() {
        val dir = tmp.newFolder()
        val other = Config(dir)                                // liest den Stand, bevor Matrix eingerichtet ist
        matrix().save(Config(dir))
        other.theme = "DARK"
        assertEquals(matrix(), MatrixConfig.load(Config(dir)))
        assertEquals("DARK", Config(dir).theme)
    }

    @Test fun withoutAutoReplyTheMessageIsAChatBubbleAndPartOfTheConversation() {
        val c = claudia()
        c.saveMatrixConfig(matrix(autoReply = false))
        connected(c)
        server.deliver(server.event("@fremd:test", "nein"), server.event("@ich:test", "Hallo"))
        waitFor(what = "Blase") { c.bubbles().isNotEmpty() }
        assertEquals(listOf("[Matrix · @ich:test]\nHallo"), c.bubbles())
        val tab = c.matrixTab()!!
        waitFor(what = "im Gespräch") { tab.agent.conversation.isNotEmpty() }
        assertEquals("user", tab.agent.conversation.single().optString("role"))
        assertFalse(tab.busy.value)
        assertTrue(server.sent().isEmpty())
    }

    @Test fun withAutoReplyTheBubbleIsFollowedByTheAnswer() {
        val c = claudia()
        c.saveMatrixConfig(matrix())
        connected(c)
        server.deliver(server.event("@ich:test", "Hallo"))
        waitFor(what = "Antwort") { server.sent().isNotEmpty() }
        assertEquals(listOf("[Matrix · @ich:test]\nHallo"), c.bubbles())
        val kinds = c.matrixTab()!!.history.events.value.map { it.kind }
        assertTrue(kinds.indexOf(HistoryEvent.Kind.PROMPT) < kinds.indexOf(HistoryEvent.Kind.ANSWER))
        assertEquals(listOf("Antwort auf: Hallo"), server.sentTexts())
    }

    @Test fun aMessageDuringARunJoinsTheConversationAfterwards() {
        val c = claudia()
        c.saveMatrixConfig(matrix(autoReply = false))
        connected(c)
        val tab = c.channelTab(ChannelType.MATRIX)!!
        assertTrue(c.send("warte kurz", session = tab))
        waitFor(what = "läuft") { tab.agent.conversation.isNotEmpty() }
        server.deliver(server.event("@ich:test", "zwischendurch"))
        waitFor(what = "eingegangen") { c.channelUnread.value.isNotEmpty() && tab.inbound.isNotEmpty() }
        assertEquals("nicht mitten in den Lauf", 1, tab.agent.conversation.size)
        release.complete(Unit)
        waitFor(what = "fertig") { !tab.busy.value && tab.inbound.isEmpty() }
        assertEquals(listOf("user", "assistant", "user"), tab.agent.conversation.map { it.optString("role") })
        assertEquals("[Matrix · @ich:test]\nzwischendurch", c.bubbles().last())
    }

    @Test fun withoutAModelTheMessageStillShowsUp() {
        val c = claudia()
        c.saveMatrixConfig(matrix())
        connected(c)
        val tab = c.channelTab(ChannelType.MATRIX)!!
        tab.model.value = null
        server.deliver(server.event("@ich:test", "Hallo"))
        waitFor(what = "Antwort") { server.sent().isNotEmpty() }
        assertEquals(listOf("[Matrix · @ich:test]\nHallo"), c.bubbles())
        assertTrue(server.sentTexts().single(), "Kein Modell" in server.sentTexts().single())
    }

    @Test fun chatButtonIsMarkedWhileTheTabIsVisible() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        if (!c.stage.sideOpen.value) c.stage.toggleSide()
        c.saveMatrixConfig(matrix(autoReply = false))
        connected(c)
        val button = { onNodeWithContentDescription(CHANNEL_OPEN + "Matrix", useUnmergedTree = true) }
        waitUntil(10_000) { runCatching { button().assertExists() }.isSuccess }
        button().assertIsEnabled().performClick(); waitForIdle()
        button().assertIsNotEnabled()
        c.openSettings(Claudia.SettingsPage.CHANNELS); waitForIdle()      // Einstellungen verdecken den Chat
        button().assertIsEnabled()
        c.closeSettings()
        c.stage.setLayout(PaneLayout.TWO); waitForIdle()                  // weiterhin in einer Kachel zu sehen
        button().assertIsNotEnabled()
        c.stage.setLayout(PaneLayout.ONE); c.newTab(); waitForIdle()
        button().assertIsEnabled()
        c.stage.toggleSide(); waitForIdle()
        onNodeWithContentDescription(CHANNEL_RAIL + "Matrix").assertIsEnabled().performClick(); waitForIdle()
        onNodeWithContentDescription(CHANNEL_RAIL + "Matrix").assertIsNotEnabled()
    }

    @Test fun gearNextToTheChatIconOpensTheChannelSettings() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        if (!c.stage.sideOpen.value) c.stage.toggleSide()
        c.saveMatrixConfig(matrix(autoReply = false))
        connected(c)
        val gear = { onNodeWithContentDescription(CHANNEL_MANAGE + "Matrix", useUnmergedTree = true) }
        waitUntil(10_000) { runCatching { gear().assertExists() }.isSuccess }
        val chat = onNodeWithContentDescription(CHANNEL_OPEN + "Matrix", useUnmergedTree = true).getBoundsInRoot()
        val manage = gear().getBoundsInRoot()
        assertEquals("gleiche Zeile", chat.top, manage.top)
        assertEquals("direkt daneben", chat.right, manage.left)
        assertEquals("gleiche Größe", chat.right - chat.left, manage.right - manage.left)
        // Kanalname und Status sind keine Klickfläche
        val tab = c.activeTab.value
        onNodeWithContentDescription(CHANNEL_CARD_ROW + "Matrix", useUnmergedTree = true).performTouchInput { click(centerLeft + Offset(20f, 0f)) }
        waitForIdle()
        assertNull(c.settings.value)
        assertEquals(tab, c.activeTab.value)
        gear().performClick(); waitForIdle()
        assertEquals(Claudia.SettingsPage.CHANNELS, c.settings.value)
        gear().assertIsEnabled()                       // bleibt auch bei offener Seite nutzbar
    }

    @Test fun openChatUsesAFreeTile() {
        val c = claudia()
        c.stage.setLayout(PaneLayout.TWO)
        val first = c.activeTab.value
        c.openChannelChat(ChannelType.MATRIX)
        assertEquals("MATRIX", c.activeTab.value.channel)
        assertTrue(c.onScreen(first))
        assertTrue(c.onScreen(c.activeTab.value))
    }

    @Test fun sidebarShowsChannelBlockOnlyWhenActive() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = claudia()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        if (!c.stage.sideOpen.value) c.stage.toggleSide()
        waitForIdle()
        onNodeWithContentDescription(CHANNEL_CARD_ROW + "Matrix").assertDoesNotExist()
        c.saveMatrixConfig(matrix(autoReply = false))
        connected(c)
        waitUntil(10_000) { runCatching { onNodeWithContentDescription(CHANNEL_CARD_ROW + "Matrix", useUnmergedTree = true).assertExists() }.isSuccess }
        server.deliver(server.event("@ich:test", "Hallo"))
        waitUntil(10_000) { c.channelUnread.value.isNotEmpty() }
        waitUntil(10_000) { runCatching { onNodeWithText("● Neu", useUnmergedTree = true).assertExists() }.isSuccess }
        // kompaktes Sprechblasen-Icon in der Kanal-Zeile öffnet den Chat
        onNodeWithContentDescription(CHANNEL_OPEN + "Matrix", useUnmergedTree = true).performClick(); waitForIdle()
        assertEquals("MATRIX", c.activeTab.value.channel)
        waitUntil(10_000) { c.channelUnread.value.isEmpty() }
        c.newTab(); waitForIdle()
        server.deliver(server.event("@ich:test", "Nochmal"))
        waitUntil(10_000) { c.channelUnread.value.isNotEmpty() }
        c.stage.toggleSide(); waitForIdle()
        onNodeWithContentDescription(CHANNEL_RAIL + "Matrix").assert(SemanticsMatcher("neu") {
            "● Neu" in it.config[SemanticsProperties.StateDescription]
        }).performClick()
        waitForIdle()
        assertEquals("MATRIX", c.activeTab.value.channel)
        assertTrue(c.channelUnread.value.isEmpty())
    }

    private val ollama = FakeHttp(mapOf("http://127.0.0.1:11434/api/tags" to
        HttpResult(200, """{"models":[{"name":"qwen2.5-coder:7b"},{"name":"llama3.2:3b"}]}""")))
    private val standardModel = "OLLAMA:qwen2.5-coder:7b"
    private val ownModel = "OLLAMA:llama3.2:3b"

    private fun withModels(config: Config = Config(tmp.newFolder())): Claudia {
        val home = tmp.newFolder()
        return Claudia(config, llmOverride = backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(ollama, home, env = emptyMap()) }, autoFollowUp = false).also { c ->
            apps += c
            c.setWorkspace(tmp.newFolder())
            runBlocking { c.discoverModels() }
            c.selectModel(c.models.value.single { it.key == standardModel })
            c.gate = ConfirmationGate { req -> asked += req; false }
        }
    }

    @Test fun modelAndProfileArePersistedAndDefaultToStandard() {
        val c = claudia()
        assertEquals("", c.matrixConfig().model)
        assertNull(c.matrixConfig().profile)
        val own = matrix().copy(enabled = false, model = ownModel, profile = AgentRole.RESEARCH_NEWS)
        c.saveMatrixConfig(own)
        assertEquals(own, MatrixConfig.load(Config(c.config.dir)))
        c.saveMatrixConfig(own.copy(model = "", profile = null))
        assertNull(c.config[MatrixConfig.KEY_MODEL])
        assertNull(c.config[MatrixConfig.KEY_PROFILE])
    }

    @Test fun theMatrixTabUsesItsOwnModelAndProfile() {
        val c = withModels()
        c.saveMatrixConfig(matrix().copy(model = ownModel, profile = AgentRole.RESEARCH_NEWS))
        connected(c)
        val active = c.activeTab.value
        server.deliver(server.event("@ich:test", "schreibe eine Datei"))
        waitFor(what = "Antwort") { server.sent().isNotEmpty() }
        val tab = c.matrixTab()!!
        assertEquals(ownModel, tab.model.value?.key)
        assertEquals(AgentRole.RESEARCH_NEWS, c.roleOf(tab))
        assertTrue("Profil lehnt ohne Rückfrage ab", asked.isEmpty())
        assertEquals(standardModel, active.model.value?.key)
        assertEquals(AgentRole.DEFAULT, c.roleOf(active))
        assertEquals(standardModel, c.config.lastModel)
    }

    @Test fun changingModelOrProfileUpdatesTheTabWithoutReconnecting() {
        val c = withModels()
        c.saveMatrixConfig(matrix())
        connected(c)
        val channel = c.channels.channels.value.getValue(ChannelType.MATRIX)
        val tab = c.channelTab(ChannelType.MATRIX)!!
        assertEquals(standardModel, tab.model.value?.key)
        runBlocking { c.saveMatrixConfig(matrix().copy(model = ownModel, profile = AgentRole.CAREFUL_REVIEWER)).join() }
        assertEquals(ownModel, tab.model.value?.key)
        assertEquals(AgentRole.CAREFUL_REVIEWER, c.roleOf(tab))
        assertTrue(c.channels.channels.value[ChannelType.MATRIX] === channel)
        runBlocking { c.saveMatrixConfig(matrix()).join() }
        assertEquals(standardModel, tab.model.value?.key)
        assertEquals(AgentRole.DEFAULT, c.roleOf(tab))
    }

    @Test fun headlessStartAppliesModelAndProfile() {
        val config = Config(tmp.newFolder())
        config.lastModel = standardModel
        matrix().copy(model = ownModel, profile = AgentRole.RESEARCH_NEWS).save(config)
        val c = withModels(config)
        c.start()
        connected(c)
        server.deliver(server.event("@ich:test", "Hallo"))
        waitFor(what = "Antwort") { server.sent().isNotEmpty() }
        assertEquals(ownModel, c.matrixTab()!!.model.value?.key)
        val info = Headless.info(c, Headless.Options())
        assertTrue(info, "Modell llama3.2:3b" in info && "Profil Recherche & News" in info)
    }

    @Test fun settingsPageTakesOverTheCurrentModelAndProfile() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = withModels()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(Claudia.SettingsPage.CHANNELS); waitForIdle()
        onNodeWithContentDescription(MATRIX_CHANNEL_MODEL).assert(hasText("Standard (aktives Modell)"))
        onNodeWithContentDescription(MATRIX_RESET_MODEL).assertDoesNotExist()
        c.selectModel(c.models.value.single { it.key == ownModel })      // wie oben in der Hauptleiste gewählt
        c.setAgentRole(AgentRole.RESEARCH_NEWS)
        waitForIdle()
        onNodeWithContentDescription(MATRIX_TAKE_MODEL).performScrollTo().performClick(); waitForIdle()
        assertEquals(ownModel, c.config[MatrixConfig.KEY_MODEL])
        assertEquals("RESEARCH_NEWS", c.config[MatrixConfig.KEY_PROFILE])
        onNodeWithContentDescription(MATRIX_CHANNEL_MODEL).assert(hasText("llama3.2:3b", substring = true))
        onNodeWithContentDescription(MATRIX_CHANNEL_MODEL).assert(hasText("Recherche & News", substring = true))
        onNodeWithContentDescription(MATRIX_RESET_MODEL).performScrollTo().performClick(); waitForIdle()
        assertNull(c.config[MatrixConfig.KEY_MODEL])
        assertNull(c.config[MatrixConfig.KEY_PROFILE])
        onNodeWithContentDescription(MATRIX_CHANNEL_MODEL).assert(hasText("Standard (aktives Modell)"))
    }

    @Test fun takingOverTheModelKeepsFieldEditsAndViceVersa() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = withModels()
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(Claudia.SettingsPage.CHANNELS); waitForIdle()
        onNodeWithContentDescription(MATRIX_SENDERS).performScrollTo().performTextInput("@ich:test"); waitForIdle()
        onNodeWithContentDescription(MATRIX_TAKE_MODEL).performScrollTo().performClick(); waitForIdle()
        onNodeWithContentDescription(MATRIX_AUTO_REPLY).performScrollTo().performClick(); waitForIdle()
        assertTrue(c.matrixConfig().autoReplyWithAi)
        assertEquals(listOf("@ich:test"), c.matrixConfig().allowedSenders)
        assertEquals("Speichern behält das Modell", standardModel, c.matrixConfig().model)
        onNodeWithContentDescription(MATRIX_SENDERS).performScrollTo().performTextInput(", @du:test")
        c.openSettings(Claudia.SettingsPage.MCP); waitForIdle()      // andere Kategorie verlässt die Seite
        assertEquals(listOf("@ich:test", "@du:test"), c.matrixConfig().allowedSenders)
        assertEquals(standardModel, c.matrixConfig().model)
    }
}
