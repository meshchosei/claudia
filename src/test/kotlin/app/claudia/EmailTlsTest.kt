package app.claudia

import androidx.compose.ui.test.*
import app.claudia.channel.ChannelKeys
import app.claudia.channel.ChannelType
import app.claudia.channel.EmailConfig
import app.claudia.channel.EmailMessageChannel
import app.claudia.channel.MailTls
import app.claudia.channel.ChannelStatus
import app.claudia.channel.Mime
import app.claudia.channel.OutgoingMessage
import app.claudia.channel.SmtpClient
import app.claudia.agent.HistoryEvent
import app.claudia.core.Config
import app.claudia.llm.ChatBackend
import app.claudia.llm.ChatReply
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.Provider
import app.claudia.ui.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/** `allowInvalidTlsCert`: nur der Rechnername darf abweichen, unbekannte Aussteller bleiben abgelehnt. */
@OptIn(ExperimentalTestApi::class)
class EmailTlsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob())
    private val servers = mutableListOf<MockMail>()
    private val apps = mutableListOf<Claudia>()
    @After fun tearDown() { scope.cancel(); servers.forEach { it.close() }; apps.forEach { runCatching { it.shutdown() } } }

    /** Zertifikat für den Rechnernamen des Providers, nicht für 127.0.0.1 (nur für diesen Testlauf erzeugt). */
    private val keys: KeyStore by lazy {
        val file = File(tmp.newFolder(), "mail.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val process = ProcessBuilder(keytool, "-genkeypair", "-keystore", file.path, "-storetype", "PKCS12",
            "-storepass", PASS, "-keypass", PASS, "-alias", "mail", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
            "-dname", "CN=mail.provider.example", "-ext", "SAN=dns:mail.provider.example").redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(output, 0, process.waitFor())
        KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, PASS.toCharArray()) } }
    }

    private fun serverContext(): SSLContext {
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, PASS.toCharArray()) }
        return SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
    }

    private fun server(): MockMail = MockMail(tls = serverContext()).also { servers += it }

    /** Vertraut dem Testzertifikat wie einer bekannten Zertifizierungsstelle. */
    private fun trusting(): SSLContext {
        val trust = KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("mail", keys.getCertificate("mail")) }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trust) }
        return SSLContext.getInstance("TLS").apply { init(null, tm.trustManagers, null) }
    }

    private fun config(server: MockMail, allow: Boolean) = EmailConfig(true,
        "127.0.0.1", server.imapPort, true, "127.0.0.1", server.smtpPort, true, "claudia@example.org", "geheimes-passwort",
        allowInvalidTlsCert = allow)

    private fun connect(c: EmailConfig, trusted: Boolean) = runBlocking {
        val channel = if (!trusted) EmailMessageChannel(c, scope, timeoutMs = 5_000)
        else EmailMessageChannel(c, scope, timeoutMs = 5_000,
            tls = MailTls(checkHostname = !c.allowInvalidTlsCert, factory = trusting().socketFactory))
        channel.testConnection()
    }

    @Test fun strictByDefaultRejectsForeignHostName() {
        val error = connect(config(server(), allow = false), trusted = true).exceptionOrNull()!!.message!!
        assertTrue(error, error.contains("subject alternative", ignoreCase = true))
    }

    @Test fun allowedMismatchConnectsImapAndSmtp() {
        val result = connect(config(server(), allow = true), trusted = true)
        assertTrue(result.exceptionOrNull()?.message.orEmpty(), result.isSuccess)
    }

    /** Ohne eigenen Vertrauensspeicher: der Schalter macht kein selbst ausgestelltes Zertifikat gültig. */
    @Test fun unknownIssuerStaysRejected() {
        assertTrue(connect(config(server(), allow = true), trusted = false).isFailure)
    }

    @Test fun settingIsOffByDefaultAndStored() {
        val config = Config(tmp.newFolder())
        assertFalse(EmailConfig().allowInvalidTlsCert)
        assertFalse(EmailConfig.load(config).allowInvalidTlsCert)
        config[ChannelKeys.key(ChannelType.EMAIL, "allow_invalid_tls_cert")] = "true"
        val loaded = EmailConfig.load(config)
        assertTrue(loaded.allowInvalidTlsCert)
        assertEquals("true", loaded.values()["allow_invalid_tls_cert"])
    }

    @Test fun switchInEmailCardSavesImmediately() = runDesktopComposeUiTest(width = 1360, height = 900) {
        val c = Claudia(Config(tmp.newFolder()), mcpPort = 0, scratchDir = tmp.newFolder(), instancesDir = tmp.newFolder(),
            autoFollowUp = false, gui = true).also { apps += it }
        setContent { ClaudiaTheme(false) { ClaudiaApp(c, "LIGHT", {}, { null }) } }
        c.openSettings(Claudia.SettingsPage.CHANNELS); c.focusChannel(ChannelType.EMAIL); waitForIdle()
        val switch = { onNodeWithContentDescription(channelField(ChannelType.EMAIL, "Abweichendes TLS-Zertifikat erlauben")) }
        switch().performScrollTo().assertIsNotSelected().performClick(); waitForIdle()
        assertTrue(EmailConfig.load(Config(c.config.dir)).allowInvalidTlsCert)
        switch().assertIsSelected().performClick(); waitForIdle()
        assertFalse(EmailConfig.load(Config(c.config.dir)).allowInvalidTlsCert)
    }

    // ---------------------------------------------------------------- SMTP: STARTTLS, Implicit TLS, Fehler

    private fun smtpServer(startTls: Boolean, auth: String = "PLAIN") =
        MockMail(tls = serverContext(), startTls = startTls, authMethods = auth).also { servers += it }

    /** Wie Port 587 ([startTls]) bzw. 465; die Attrappe lauscht auf einem freien Port. */
    private fun sender(server: MockMail, startTls: Boolean, password: String = "geheimes-passwort") = EmailMessageChannel(
        config(server, allow = true).copy(password = password), scope, timeoutMs = 5_000,
        tls = MailTls(checkHostname = false, factory = trusting().socketFactory,
            startTlsPorts = if (startTls) setOf(server.smtpPort) else setOf(25, 587)))

    private fun send(channel: EmailMessageChannel) = runBlocking { channel.send(OutgoingMessage("Antwort", "ich@example.org")) }

    @Test fun onlySubmissionPortsUseStartTls() {
        assertEquals(setOf(25, 587), MailTls().startTlsPorts)
    }

    @Test fun startTlsUpgradesThenAuthenticatesAndSends() {
        val server = smtpServer(startTls = true)
        send(sender(server, startTls = true)).getOrThrow()
        assertEquals(listOf("EHLO", "STARTTLS", "EHLO", "AUTH PLAIN", "MAIL", "RCPT", "DATA"), server.commands.filter { it != "QUIT" })
        val mail = server.outbox.single()
        listOf("Date: ", "Message-ID: <", "From: CLAUDiA <claudia@example.org>", "To: <ich@example.org>", "Subject: ",
            "Content-Type: text/plain; charset=UTF-8").forEach { assertTrue("$it fehlt:\n$mail", mail.contains(it)) }
    }

    @Test fun implicitTlsSendsWithoutStartTls() {
        val server = smtpServer(startTls = false)
        send(sender(server, startTls = false)).getOrThrow()
        assertFalse("STARTTLS" in server.commands)
        assertEquals(1, server.outbox.size)
    }

    @Test fun authLoginOnlyServerWorks() {
        val server = smtpServer(startTls = true, auth = "LOGIN")
        server.acceptedAuth = setOf("LOGIN")
        send(sender(server, startTls = true)).getOrThrow()
        assertEquals(listOf("AUTH LOGIN"), server.commands.filter { it.startsWith("AUTH") })
    }

    @Test fun rejectedAuthPlainFallsBackToLogin() {
        val server = smtpServer(startTls = false, auth = "PLAIN LOGIN")
        server.acceptedAuth = setOf("LOGIN")
        send(sender(server, startTls = false)).getOrThrow()
        assertEquals(listOf("AUTH PLAIN", "AUTH LOGIN"), server.commands.filter { it.startsWith("AUTH") })
    }

    @Test fun wrongPasswordShowsSmtpReplyWithoutSecret() {
        val channel = sender(smtpServer(startTls = true), startTls = true, password = "ganz-falsch")
        val error = send(channel).exceptionOrNull()!!.message!!
        assertTrue(error, "SMTP 535" in error)
        assertFalse(error, "ganz-falsch" in error)
        assertEquals(ChannelStatus.State.ERROR, channel.status.value.state)
        assertEquals(error, channel.status.value.error)
    }

    @Test fun missingStartTlsIsNamed() {
        val server = MockMail().also { servers += it }
        val c = EmailConfig(true, "127.0.0.1", server.imapPort, false, "127.0.0.1", server.smtpPort, true,
            "claudia@example.org", "geheimes-passwort")
        val error = send(EmailMessageChannel(c, scope, timeoutMs = 5_000, tls = MailTls(startTlsPorts = setOf(server.smtpPort))))
            .exceptionOrNull()!!.message!!
        assertTrue(error, "STARTTLS fehlgeschlagen" in error)
    }

    @Test fun rejectionSetsErrorUntilTheNextSuccessfulSend() {
        val server = smtpServer(startTls = false)
        server.rcptReply = "550 5.7.1 Relaying denied"
        val channel = sender(server, startTls = false)
        assertTrue(send(channel).isFailure)
        assertEquals(ChannelStatus.State.ERROR, channel.status.value.state)
        assertTrue(channel.status.value.error!!, "RCPT TO: SMTP 550 5.7.1 Relaying denied" in channel.status.value.error!!)
        server.rcptReply = "251 wird weitergeleitet"
        send(channel).getOrThrow()
        assertEquals(ChannelStatus.State.CONNECTED, channel.status.value.state)
    }

    @Test fun leadingDotsAreStuffed() {
        val server = MockMail().also { servers += it }
        SmtpClient("127.0.0.1", server.smtpPort, false, 5_000, MailTls()).use {
            it.login("claudia@example.org", "geheimes-passwort")
            it.mail("claudia@example.org", "ich@example.org", "Subject: x\r\n\r\n.\r\n.punkt\r\nEnde")
        }
        assertEquals("Subject: x\r\n\r\n.\r\n.punkt\r\nEnde\r\n", server.outbox.single())
    }

    @Test fun longReferencesAreFolded() {
        val refs = (1..60).joinToString(" ") { "<nachricht-$it-${"x".repeat(40)}@example.org>" }
        val mail = Mime.compose("claudia@example.org", "ich@example.org", "Re: x", "y", "<letzte@example.org>", refs)
        assertTrue(mail.split("\r\n").all { it.length <= 998 })
        assertTrue(mail.contains("\r\n <letzte@example.org>\r\n"))
    }

    /** Der ganze Weg: Mail → KI → Versand abgelehnt → Fehlerzeile im E-Mail-Tab, Status bleibt auf Fehler. */
    @Test fun rejectedReplyAppearsInTheEmailTab() {
        val server = MockMail().also { servers += it }
        server.rcptReply = "550 5.7.1 Relaying denied"
        val backend = object : ChatBackend {
            override suspend fun complete(model: LlmModel, messages: List<JSONObject>, tools: JSONArray) = ChatReply("Hallo zurück", emptyList())
        }
        val home = tmp.newFolder()
        val c = Claudia(Config(tmp.newFolder()), llmOverride = backend, mcpPort = 0, scratchDir = tmp.newFolder(),
            instancesDir = tmp.newFolder(), discovery = { LlmDiscovery(FakeHttp(), home, env = emptyMap()) }, autoFollowUp = false)
            .also { apps += it }
        c.setWorkspace(tmp.newFolder())
        c.selectModel(LlmModel(Provider.OLLAMA, "qwen2.5-coder:7b"))
        c.saveChannelValues(ChannelType.EMAIL, mapOf("enabled" to "true", "imap_host" to "127.0.0.1",
            "imap_port" to server.imapPort.toString(), "imap_tls" to "false", "smtp_host" to "127.0.0.1",
            "smtp_port" to server.smtpPort.toString(), "smtp_tls" to "false", "user" to "claudia@example.org",
            "password" to "geheimes-passwort", "poll_seconds" to "10", "allowed_senders" to "ich@example.org", "auto_reply" to "true"))
        fun status() = c.channels.channels.value[ChannelType.EMAIL]?.status?.value
        waitFor(what = "E-Mail verbunden") { status()?.state == ChannelStatus.State.CONNECTED }
        server.deliver("ich@example.org", "Frage", "Wie geht es?")
        fun errors() = c.sessions.value.firstOrNull { it.channel == "EMAIL" }?.history?.events?.value
            ?.filter { it.kind == HistoryEvent.Kind.ERROR }.orEmpty()
        waitFor(30_000, "Fehlerzeile im E-Mail-Tab") { errors().isNotEmpty() }
        assertTrue(errors().single().text, "SMTP 550 5.7.1 Relaying denied" in errors().single().text)
        assertEquals(ChannelStatus.State.ERROR, status()!!.state)
    }

    private companion object { const val PASS = "nur-fuer-den-test" }
}
