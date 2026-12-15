package app.claudia

import app.claudia.channel.ChannelConfig
import app.claudia.channel.ChannelKeys
import app.claudia.channel.ChannelStatus
import app.claudia.channel.ChannelType
import app.claudia.channel.EmailConfig
import app.claudia.channel.EmailMessageChannel
import app.claudia.channel.IncomingMessage
import app.claudia.channel.MeshCoreConfig
import app.claudia.channel.MeshCoreMessageChannel
import app.claudia.channel.MessageChannel
import app.claudia.channel.NtfyConfig
import app.claudia.channel.NtfyMessageChannel
import app.claudia.channel.OutgoingMessage
import app.claudia.channel.TelegramConfig
import app.claudia.channel.TelegramMessageChannel
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

/** Telegram, ntfy, E-Mail und MeshCore gegen lokale Attrappen; Token-Sparmodus je Kanal. */
class ChannelProtocolTest {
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

    private fun <T : AutoCloseable> mock(m: T) = m.also { closing += it }

    /** Kanal verbinden und Eingehendes mitschreiben. */
    private fun listen(c: MessageChannel, until: ChannelStatus.State = ChannelStatus.State.CONNECTED): CopyOnWriteArrayList<IncomingMessage> {
        channels += c
        val got = CopyOnWriteArrayList<IncomingMessage>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { c.incoming.collect { got += it } }
        runBlocking { c.connect() }
        waitFor(what = "${c.displayName} verbunden") { c.status.value.state == until }
        return got
    }

    // ---------------------------------------------------------------- Telegram

    private fun telegram(server: MockTelegram, token: String = server.token) = TelegramMessageChannel(
        TelegramConfig(true, token, listOf("42"), true, apiUrl = server.url), scope, pollTimeoutSeconds = 0, idleDelayMs = 20)

    @Test fun telegramTestsSendsAndSkipsOldMessages() {
        val server = mock(MockTelegram())
        server.waiting = listOf(server.update(42, "ALT"))
        val c = telegram(server)
        assertEquals("@claudia_test_bot", runBlocking { c.testConnection() }.getOrThrow())
        val got = listen(c)
        server.deliver(7, "ich bin ein Bot", bot = true)
        server.deliver(42, "Hallo", chat = -100)
        waitFor(what = "Nachricht") { got.isNotEmpty() }
        assertEquals(listOf("Hallo"), got.map { it.text })
        assertEquals("42", got[0].sender)
        assertEquals("-100", got[0].conversationId)
        runBlocking { c.send(OutgoingMessage("zurück", "-100", got[0].id)) }.getOrThrow()
        val sent = server.sent().single()
        assertEquals(-100L, sent.getLong("chat_id"))
        assertEquals("zurück", sent.getString("text"))
    }

    @Test fun telegramWrongTokenFailsWithoutLeakingIt() {
        val server = mock(MockTelegram())
        val error = runBlocking { telegram(server, "999:falsch-geheim").testConnection() }.exceptionOrNull()!!.message!!
        assertTrue(error, error.contains("401"))
        assertFalse(error, error.contains("falsch-geheim"))
    }

    // ---------------------------------------------------------------- ntfy

    private fun ntfy(server: MockNtfy, token: String = "tk_test") = NtfyMessageChannel(
        NtfyConfig(true, server.url, "thema-test", token, autoReplyWithAi = true), scope, reconnectMs = 50)

    @Test fun ntfyIgnoresOldAndOwnMessages() {
        val server = mock(MockNtfy())
        val c = ntfy(server)
        assertTrue(runBlocking { c.testConnection() }.isSuccess)
        val got = listen(c)
        runBlocking { c.send(OutgoingMessage("eigene Antwort")) }.getOrThrow()
        server.deliver("n1", "Status?")
        waitFor(what = "Nachricht") { got.isNotEmpty() }
        Thread.sleep(200)
        assertEquals("weder Altes noch Eigenes (Schleifenschutz)", listOf("Status?"), got.map { it.text })
        assertEquals("claudia", server.published().single().headers["x-tags"])
    }

    @Test fun ntfyReportsRefusedAccess() {
        val server = mock(MockNtfy())
        val result = runBlocking { ntfy(server, "tk_falsch").testConnection() }
        assertTrue(result.exceptionOrNull()!!.message!!.contains("401"))
    }

    // ---------------------------------------------------------------- E-Mail

    private fun email(server: MockMail, password: String = "geheimes-passwort") = EmailConfig(true,
        "127.0.0.1", server.imapPort, false, "127.0.0.1", server.smtpPort, false, "claudia@example.org", password,
        allowedSenders = listOf("ich@example.org"), autoReplyWithAi = true)

    private fun channel(c: EmailConfig) = EmailMessageChannel(c, scope, pollMs = 50, timeoutMs = 5_000)

    @Test fun emailReadsOnlyNewAllowedMailAndRepliesInThread() {
        val server = mock(MockMail())
        server.deliver("ich@example.org", "Alt", "ALTE POST")
        val c = channel(email(server))
        assertTrue(runBlocking { c.testConnection() }.isSuccess)
        val got = listen(c)
        server.deliver("fremd@example.net", "Werbung", "kauf mich")
        server.deliver("claudia@example.org", "Selbst", "eigene Post")
        server.deliver("Ich <ich@example.org>", "Frage", "Wie ist der Stand?\n\n> altes Zitat")
        waitFor(what = "Mail") { got.isNotEmpty() }
        assertEquals("Betreff: Frage\nWie ist der Stand?", got.single().text)
        waitFor(what = "gelesen markiert") { server.seen(4) }
        assertFalse("Fremdes bleibt ungelesen", server.seen(2))
        assertFalse("Altes bleibt ungelesen", server.seen(1))

        runBlocking { c.send(OutgoingMessage("Alles grün.", got[0].conversationId, got[0].id)) }.getOrThrow()
        assertEquals(listOf("ich@example.org"), server.recipients)
        val mail = server.outbox.single()
        assertTrue(mail, mail.contains("Subject: Re: Frage\r\n"))
        assertTrue(mail, mail.contains("In-Reply-To: <m4@example.org>\r\n"))
        assertEquals("Alles grün.", String(Base64.getMimeDecoder().decode(mail.substringAfter("\r\n\r\n"))))
    }

    @Test fun emailWrongPasswordIsReportedWithoutRepeatingIt() {
        val server = mock(MockMail())
        val error = runBlocking { channel(email(server, "ganz-falsch")).testConnection() }.exceptionOrNull()!!.message!!
        assertFalse(error, error.contains("ganz-falsch"))
    }

    @Test fun emailWithoutTlsOnlyOnThisComputer() {
        val c = channel(EmailConfig(true, "mail.example.org", 143, false, "mail.example.org", 587, false, "a@example.org", "x"))
        assertTrue(runBlocking { c.testConnection() }.exceptionOrNull()!!.message!!.contains("TLS"))
    }

    // ---------------------------------------------------------------- MeshCore

    private fun meshcore(server: MockMeshchosei) = MeshCoreMessageChannel(
        MeshCoreConfig(true, server.url + "/mcp", allowedSenders = listOf("Knoten1"), autoReplyWithAi = true),
        scope, Config(tmp.newFolder()), pollMs = 50)

    @Test fun meshCoreCutsAnswersTo120Characters() {
        val server = mock(MockMeshchosei())
        server.deliver("Knoten1", "ALT")
        val c = meshcore(server)
        assertTrue(runBlocking { c.testConnection() }.isSuccess)
        val got = listen(c)
        server.deliver("Knoten1", "Wetter?", channel = 2)
        waitFor(what = "Nachricht") { got.isNotEmpty() }
        assertEquals(listOf("Wetter?"), got.map { it.text })

        runBlocking { c.send(OutgoingMessage("Wort ".repeat(60), got[0].conversationId)) }.getOrThrow()
        val args = server.sent.single()
        val text = args.getString("text")
        assertTrue("${text.length}: $text", text.length <= 120)
        assertTrue(text, text.endsWith("Wort…"))
        assertEquals(2, args.getInt("channel"))
        assertEquals(120, c.shorten("x".repeat(500)).length)
        assertEquals("kurz und knapp", c.shorten("kurz und\n  knapp"))
    }

    @Test fun meshCoreWithoutSendToolSaysSo() {
        val server = mock(MockMeshchosei(withSendTool = false))
        assertTrue(runBlocking { meshcore(server).testConnection() }.exceptionOrNull()!!.message!!.contains("Nur Empfang"))
    }

    private fun realMeshcore(server: RealMeshchosei, target: String = "#test", allowed: List<String> = listOf("Funker")) =
        MeshCoreMessageChannel(MeshCoreConfig(true, server.url + "/mcp", target = target, allowedSenders = allowed),
            scope, Config(tmp.newFolder()), pollMs = 50)

    @Test fun meshCoreReadsTheRealMeshchoseiFormat() {
        val server = mock(RealMeshchosei())
        server.channelMessage(2, "Funker", "ALT")
        val c = realMeshcore(server)
        val got = listen(c)
        waitFor(what = "verbunden") { c.status.value.state == ChannelStatus.State.CONNECTED }
        server.channelMessage(0, "Funker", "anderer Kanal")
        server.channelMessage(2, "Funker", "Hallo #test")
        server.channelMessage(2, "Funker", "ohne Kanalnamen", withName = false)
        waitFor(what = "zwei Nachrichten") { got.size == 2 }
        assertEquals(listOf("Hallo #test", "ohne Kanalnamen"), got.map { it.text })
        assertEquals("Funker", got[0].sender)
        assertEquals("channel:2", got[0].conversationId)
        assertTrue(c.status.value.error!!, c.status.value.error!!.startsWith("Nur Empfang"))
    }

    @Test fun meshCoreSaysWhenTheNodeIsGoneAndRecovers() {
        val server = mock(RealMeshchosei().apply { nodeConnected = false })
        val c = realMeshcore(server)
        val got = listen(c, ChannelStatus.State.ERROR)
        assertTrue(c.status.value.error!!, c.status.value.error!!.contains("keinen Companion-Node"))
        assertTrue(runBlocking { c.testConnection() }.exceptionOrNull()!!.message!!.contains("USB-Gerät getrennt"))
        server.nodeConnected = true
        waitFor(what = "wieder verbunden") { c.status.value.state == ChannelStatus.State.CONNECTED }
        server.channelMessage(2, "Funker", "wieder da")
        waitFor(what = "Nachricht") { got.isNotEmpty() }
    }

    @Test fun meshCoreWarnsWhenTheFilteredChannelIsNotOnTheNode() {
        val server = mock(RealMeshchosei().apply { channelNames.remove(2) })
        val c = realMeshcore(server)
        listen(c)
        waitFor(what = "Hinweis") { c.status.value.error?.contains("#test") == true }
        assertEquals(ChannelStatus.State.CONNECTED, c.status.value.state)
        assertTrue(c.status.value.error!!, c.status.value.error!!.contains("Public"))
    }

    @Test fun meshCoreAcceptsAFullPublicKeyForDirectMessages() {
        val server = mock(RealMeshchosei())
        val key = "AB12CD34EF56" + "0".repeat(52)
        val c = realMeshcore(server, target = key, allowed = listOf(key))
        val got = listen(c)
        waitFor(what = "verbunden") { c.status.value.state == ChannelStatus.State.CONNECTED }
        server.directMessage("ab12cd34ef56", "Nachbar", "direkt")
        waitFor(what = "Nachricht") { got.isNotEmpty() }
        assertTrue(MeshCoreConfig(allowedSenders = listOf(key)).route.permits(got[0]))
    }

    // ---------------------------------------------------------------- Konfiguration

    @Test fun savedValuesRoundTripAndSecretsStayOutOfToString() {
        for (type in ChannelType.entries - ChannelType.MATRIX) {
            val config = Config(tmp.newFolder())
            config.update(mapOf(ChannelKeys.key(type, "password") to "streng-geheim-1", ChannelKeys.key(type, "token") to "streng-geheim-2"))
            val loaded = ChannelConfig.load(type, config)
            assertTrue("$type: offene Kanäle antworten ab Werk ohne Werkzeuge", loaded.tokenSaver)
            assertFalse("$type: Standard ist aus", loaded.enabled)
            assertFalse(loaded.toString(), loaded.toString().contains("streng-geheim"))
        }
    }

    // ---------------------------------------------------------------- Token-Sparmodus je Kanal (Ende zu Ende)

    private class Call(val system: String, val tools: Int)

    private fun claudia(calls: MutableList<Call>, answer: String = "ok"): Claudia {
        val home = tmp.newFolder()
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray): ChatReply {
                calls += Call(messages.first().optString("content"), tools.length())
                return ChatReply(answer, emptyList())
            }
        }
        return Claudia(Config(tmp.newFolder()), llmOverride = backend, mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, autoFollowUp = false).also {
            apps += it
            it.setWorkspace(tmp.newFolder())
            it.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        }
    }

    @Test fun tokenSaverOfAChannelSendsNoToolSchema() {
        val server = mock(MockTelegram())
        val calls = CopyOnWriteArrayList<Call>()
        val c = claudia(calls)
        c.saveChannelValues(ChannelType.TELEGRAM, mapOf("token" to server.token, "api_url" to server.url,
            ChannelKeys.SENDERS to "42", ChannelKeys.AUTO_REPLY to "true", ChannelKeys.ENABLED to "true"))
        waitFor(what = "Telegram verbunden") {
            c.channels.channels.value[ChannelType.TELEGRAM]?.status?.value?.state == ChannelStatus.State.CONNECTED
        }
        server.deliver(42, "eins")
        waitFor(what = "erste Antwort") { server.sent().size == 1 }
        assertEquals("Sparmodus ist ab Werk an", 0, calls.last().tools)

        c.saveChannelValues(ChannelType.TELEGRAM, mapOf(ChannelKeys.TOKEN_SAVER to "false"))
        server.deliver(42, "zwei")
        waitFor(what = "zweite Antwort") { server.sent().size == 2 }
        assertTrue("mit Werkzeugen", calls.last().tools > 5)
    }

    @Test fun meshCoreAutoReplyGetsTheShortHintAndStaysShort() {
        val server = mock(MockMeshchosei())
        val calls = CopyOnWriteArrayList<Call>()
        val c = claudia(calls, "sehr lange Antwort ".repeat(30))
        c.saveChannelValues(ChannelType.MESHCORE, mapOf("server" to server.url + "/mcp",
            ChannelKeys.SENDERS to "Knoten1", ChannelKeys.AUTO_REPLY to "true", ChannelKeys.ENABLED to "true"))
        waitFor(what = "MeshCore verbunden") {
            c.channels.channels.value[ChannelType.MESHCORE]?.status?.value?.state == ChannelStatus.State.CONNECTED
        }
        server.deliver("Knoten1", "Lage?")
        waitFor(20_000, "Antwort") { server.sent.isNotEmpty() }
        assertTrue(calls.last().system.contains("HÖCHSTENS 120 Zeichen"))
        assertTrue(server.sent.single().getString("text").length <= 120)
    }
}
