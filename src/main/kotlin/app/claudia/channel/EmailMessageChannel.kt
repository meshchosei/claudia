package app.claudia.channel

import app.claudia.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.ConcurrentHashMap

/**
 * E-Mail: ungelesene Post über IMAP abholen, über SMTP antworten.
 *
 * Nur Post, die nach dem Start eintrifft, von freigegebenen Absendern stammt (und zum Betreff-Filter passt), wird
 * verarbeitet und als gelesen markiert. Alles andere bleibt unangetastet. Eigene und maschinelle Post wird ignoriert.
 */
class EmailMessageChannel(
    private val config: EmailConfig,
    scope: CoroutineScope,
    private val pollMs: Long = config.pollSeconds * 1000L,
    private val timeoutMs: Int = 20_000,
    backoffStartMs: Long = 5_000,
    backoffMaxMs: Long = 300_000,
    private val tls: MailTls = MailTls(checkHostname = !config.allowInvalidTlsCert),
) : BaseChannel(ChannelType.EMAIL, scope, backoffStartMs, backoffMaxMs) {
    override val showsSender = true

    private data class Conversation(val subject: String, val references: String)

    /** Betreff und Verweise je Nachricht, damit die Antwort im selben Gesprächsfaden landet. */
    private val threads = ConcurrentHashMap<String, Conversation>()
    @Volatile private var lastSender: String? = null
    private var validity: Long? = null
    private var next = 0L

    private val imapHost = config.imapHost.trim()
    private val smtpHost = config.smtpHost.trim()

    override fun problem(): String? = when {
        imapHost.isEmpty() -> tr("IMAP-Server fehlt")
        smtpHost.isEmpty() -> tr("SMTP-Server fehlt")
        config.user.isBlank() -> tr("Benutzername fehlt")
        config.password.isEmpty() -> tr("Passwort fehlt")
        !Mime.isAddress(config.from) -> tr("Eigene E-Mail-Adresse fehlt oder ist ungültig")
        !config.imapTls && !isLoopbackHost(imapHost) || !config.smtpTls && !isLoopbackHost(smtpHost) ->
            tr("Ohne TLS nur zum eigenen Rechner (127.0.0.1) – sonst ginge das Passwort offen übers Netz.")
        else -> null
    }

    private fun imap() = ImapClient(imapHost, config.imapPort, config.imapTls, timeoutMs, tls).also {
        try { it.login(config.user, config.password) } catch (e: Exception) { it.close(); throw e }
    }

    private fun smtp() = SmtpClient(smtpHost, config.smtpPort, config.smtpTls, timeoutMs, tls).also {
        try { it.login(config.user, config.password) } catch (e: Exception) { it.close(); throw e }
    }

    override suspend fun testConnection(): Result<String> = attempt {
        problem()?.let { error(it) }
        runInterruptible(Dispatchers.IO) {
            imap().use { it.select(config.folder) }
            smtp().use { it.checkSender(config.from) }
        }
        "${config.from} · IMAP + SMTP"
    }

    private fun replySubject(original: String?, sender: String): String {
        val prefix = config.subjectFilter.trim()
        if (original == null) return prefix.ifEmpty { "[$sender]" }
        if (original.isBlank()) return "Re: " + prefix.ifEmpty { sender }
        return if (original.startsWith("Re:", ignoreCase = true)) original else "Re: $original"
    }

    override fun noticeTarget(): String? = config.allowedSenders.firstOrNull { Mime.isAddress(it.trim()) }?.trim()
        ?: error(tr("Weiterleitung braucht eine feste Adresse bzw. Chat-ID unter den erlaubten Absendern."))

    override suspend fun send(message: OutgoingMessage): Result<Unit> = attempt {
        problem()?.let { error(it) }
        val thread = message.replyToId?.let { threads[it] }
        // Antworten gehen nur an die geprüfte Absenderadresse, nie an ein abweichendes „Reply-To“
        val to = message.conversationId?.takeIf { it.isNotBlank() } ?: lastSender
            ?: config.allowedSenders.firstOrNull { Mime.isAddress(it.trim()) }?.trim()
            ?: error(tr("Kein Empfänger – erst eine Nachricht empfangen oder eine erlaubte Adresse eintragen."))
        val data = Mime.compose(config.from, to, replySubject(thread?.subject, message.sender), message.text,
            thread?.let { message.replyToId }, thread?.references, message.sender)
        try {
            runInterruptible(Dispatchers.IO) { smtp().use { it.mail(config.from, to, data) } }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            val detail = (e.message ?: e.javaClass.simpleName).replace(config.password, "•••")
            val reason = tr("SMTP-Versand fehlgeschlagen: {0}", detail)
            // bleibt als Fehler stehen, bis wieder ein Versand gelingt – der nächste Abruf überschreibt ihn nicht
            fault = reason
            set(ChannelStatus.State.ERROR, reason)
            error(reason)
        }
        if (fault != null) { fault = null; set(ChannelStatus.State.CONNECTED, warning) }
    }

    override suspend fun CoroutineScope.receive() {
        pollLoop(pollMs) {
            val found = runInterruptible(Dispatchers.IO) { fetchNew() }
            for (m in found) emit(m)
        }
    }

    /** Ein Abruf. Der erste merkt sich nur den Stand des Postfachs. */
    private fun fetchNew(): List<IncomingMessage> = imap().use { imap ->
        val (uidValidity, uidNext) = imap.select(config.folder)
        val out = mutableListOf<IncomingMessage>()
        if (validity != uidValidity) {
            validity = uidValidity; next = uidNext
        } else for (uid in imap.unseen(next).take(PER_POLL)) {
            val raw = imap.fetch(uid, MAX_BYTES)
            next = uid + 1
            val mail = Mime.parse(raw ?: continue)
            val message = accept(mail) ?: continue
            imap.markSeen(uid)
            out += message
        }
        out
    }

    private fun accept(mail: Mail): IncomingMessage? {
        val sender = mail.from ?: return null
        if (sender.equals(config.from, ignoreCase = true) || mail.automatic || mail.header("x-claudia").isNotEmpty()) return null
        if (!config.route.permits(sender)) return null
        val prefix = config.subjectFilter.trim()
        if (prefix.isNotEmpty() && !mail.subject.contains(prefix, ignoreCase = true)) return null
        val subject = if (prefix.isEmpty()) mail.subject else mail.subject.replace(prefix, "", ignoreCase = true).trim()
        val body = Mime.newText(mail.text).take(MAX_TEXT)
        val text = listOfNotNull(subject.takeIf { it.isNotEmpty() }?.let { "Betreff: $it" }, body.takeIf { it.isNotEmpty() }).joinToString("\n")
        if (text.isEmpty()) return null
        val id = mail.header("message-id").ifEmpty { "<${System.nanoTime()}@claudia.invalid>" }
        if (threads.size >= 200) threads.clear()
        threads[id] = Conversation(mail.subject, mail.header("references"))
        lastSender = sender
        return IncomingMessage(id, ChannelType.EMAIL, sender, sender, text, System.currentTimeMillis(), mapOf("subject" to subject, "body" to body))
    }

    companion object {
        private const val PER_POLL = 10
        private const val MAX_BYTES = 262_144
        private const val MAX_TEXT = 8_000
    }
}
