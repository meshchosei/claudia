package app.claudia.channel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.RandomAccessFile

/**
 * Was mit eingehenden Nachrichten eines Kanals geschieht.
 * [allowedSenders] leer = jeder im Raum/Chat – außer bei [requireSenders] (offen erreichbare Kanäle): dann niemand,
 * „*“ lässt ausdrücklich alle zu. [autoReply] = von CLAUDiA beantworten und über denselben Kanal zurücksenden
 * (bei [ChannelType.receiveOnly] nur als Entwurf). [forwardTo] = zusätzlich über diesen Kanal weiterleiten.
 */
data class ChannelRoute(val allowedSenders: List<String> = emptyList(), val autoReply: Boolean = false, val requireSenders: Boolean = false,
                        val forwardTo: ChannelType? = null) {
    fun permits(sender: String): Boolean =
        if (allowedSenders.none { it.isNotBlank() }) !requireSenders
        else allowedSenders.any { it.trim().equals(sender, ignoreCase = true) || (requireSenders && it.trim() == "*") }

    /** Auch eine zweite Kennung zählt (`alias`: Telegram-Chat-ID, MeshCore-Schlüsselpräfix). */
    fun permits(m: IncomingMessage): Boolean = permits(m.sender) || m.metadata["alias"]?.let(::permits) == true
}

/** Beantwortet eine Nachricht; [interim] schickt Zwischenmeldungen. null = keine Antwort. */
fun interface ChannelResponder {
    suspend fun reply(message: IncomingMessage, interim: suspend (String) -> Unit): String?
}

/** Ereignisse für Verlauf und Anzeige. */
interface ChannelEvents {
    /** Steuerbefehl vor jeder weiteren Verarbeitung abfangen; true = verbraucht, die Nachricht geht nirgends hin. */
    fun intercept(message: IncomingMessage, permitted: Boolean): Boolean = false
    /** Jede zugelassene Nachricht, mit oder ohne automatische Antwort (Ungelesen-Anzeige). */
    fun arrived(message: IncomingMessage) {}
    /** Zugelassene Nachricht ohne automatische Antwort. */
    fun received(message: IncomingMessage) {}
    /** Absender nicht freigegeben (einmal je Absender). */
    fun rejected(message: IncomingMessage) {}
    /** Warteschlange voll, Nachricht verworfen. */
    fun dropped(message: IncomingMessage) {}
    fun replyFailed(channel: MessageChannel, error: Throwable) {}
    /** Weiterleitung an einen anderen Kanal gescheitert. */
    fun forwardFailed(from: ChannelType, to: ChannelType, error: Throwable) {}
}

/**
 * Verwaltet die aktiven Kanäle (höchstens einer je [ChannelType]), startet und stoppt sie mit der App und leitet
 * eingehende Nachrichten weiter. Je Kanal wird nacheinander abgearbeitet.
 *
 * [lockDir]: Sperrdatei je Kanal, damit bei mehreren CLAUDiA-Instanzen mit derselben Konfiguration nur eine empfängt
 * (sonst würde jede Nachricht mehrfach ausgeführt und beantwortet). null = ohne Sperre.
 */
class ChannelManager(
    private val scope: CoroutineScope,
    private val responder: ChannelResponder,
    private val events: ChannelEvents = object : ChannelEvents {},
    private val lockDir: File? = null,
    /** Rufname dieser Instanz, bei jeder Nachricht neu gelesen. */
    private val sender: () -> String = { app.claudia.core.CloneDisplayName.MAIN },
) {
    private class Entry(val channel: MessageChannel, val jobs: List<Job>, val lock: RandomAccessFile?)

    /** Zähler und die jüngsten Ereignisse eines Kanals (für die Fern-Diagnose; ohne Nachrichtentexte). */
    class Stats(val received: Int, val sent: Int, val failed: Int, val log: List<String>)
    private class Diag { var received = 0; var sent = 0; var failed = 0; val log = ArrayDeque<String>() }
    private val diag = java.util.concurrent.ConcurrentHashMap<ChannelType, Diag>()

    /** Ereignis im Kanal-Protokoll vermerken (die jüngsten [LOG_SIZE] bleiben). */
    fun note(type: ChannelType, text: String) {
        val d = diag.getOrPut(type) { Diag() }
        synchronized(d) { d.log.addLast(java.time.Instant.now().toString().substringBefore('.').removeSuffix("Z") + "Z " + text.take(300)); while (d.log.size > LOG_SIZE) d.log.removeFirst() }
    }

    private fun count(type: ChannelType, change: Diag.() -> Unit) { val d = diag.getOrPut(type) { Diag() }; synchronized(d) { d.change() } }

    /** Zähler und Protokoll eines Kanals; die jüngsten [lines] Zeilen, älteste zuerst. */
    fun stats(type: ChannelType, lines: Int = 10): Stats {
        val d = diag[type] ?: return Stats(0, 0, 0, emptyList())
        return synchronized(d) { Stats(d.received, d.sent, d.failed, d.log.takeLast(lines)) }
    }

    private val mutex = Mutex()
    private val entries = mutableMapOf<ChannelType, Entry>()
    private val _channels = MutableStateFlow<Map<ChannelType, MessageChannel>>(emptyMap())
    val channels: StateFlow<Map<ChannelType, MessageChannel>> = _channels
    private val _blocked = MutableStateFlow<Set<ChannelType>>(emptySet())
    /** Kanäle, die nicht gestartet wurden, weil eine andere Instanz sie bereits empfängt. */
    val blocked: StateFlow<Set<ChannelType>> = _blocked

    /** Kanal aktivieren und verbinden; ein vorhandener desselben Typs wird vorher beendet. false = von anderer Instanz belegt. */
    suspend fun start(channel: MessageChannel, route: ChannelRoute): Boolean = mutex.withLock {
        remove(channel.type)
        var lock: RandomAccessFile? = null
        if (lockDir != null) {
            lock = acquire(File(lockDir, "channel-${channel.type.name.lowercase()}.lock"))
            if (lock == null) { _blocked.value += channel.type; return@withLock false }
        }
        val queue = Channel<IncomingMessage>(QUEUE)
        val refused = mutableSetOf<String>()
        val worker = scope.launch { for (m in queue) answer(channel, m) }
        // eigene Warteschlange: eine Weiterleitung wartet nicht auf den KI-Lauf
        val target = route.forwardTo?.takeIf { it != channel.type && !it.receiveOnly }
        val notices = Channel<IncomingMessage>(QUEUE)
        val forwarder = scope.launch { if (target != null) for (m in notices) forward(channel.type, target, m) }
        note(channel.type, "Kanal gestartet" + if (route.autoReply) " (KI-Auto-Antwort an)" else " (KI-Auto-Antwort aus – Nachrichten werden nur angezeigt)")
        val watcher = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var last: ChannelStatus? = null
            channel.status.collect { st ->
                if (last?.state != st.state || last?.error != st.error) note(channel.type, "Verbindung: " + st.state.name.lowercase() + (st.error?.let { " – $it" } ?: ""))
                last = st
            }
        }
        // UNDISPATCHED: erst sammeln, dann verbinden – sonst ginge die erste Nachricht verloren
        val collector = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            channel.incoming.collect { m ->
                if (events.intercept(m, route.permits(m))) return@collect      // hier, nicht in der Warteschlange: wirkt auch während eines Laufs
                if (route.permits(m)) {
                    events.arrived(m); count(m.channel) { received++ }
                    if (target != null && !notices.trySend(m).isSuccess) note(m.channel, "Weiterleitung an ${target.label} ausgelassen (Warteschlange voll)")
                }
                when {
                    !route.permits(m) -> {
                        note(m.channel, "Nachricht von ${m.sender} abgewiesen (Absender nicht freigegeben)")
                        if (refused.size < MAX_REFUSED && refused.add(m.sender)) events.rejected(m)
                    }
                    !route.autoReply -> { note(m.channel, "Nachricht von ${m.sender} empfangen – keine Antwort, KI-Auto-Antwort ist aus"); events.received(m) }
                    !queue.trySend(m).isSuccess -> { note(m.channel, "Nachricht von ${m.sender} verworfen (Warteschlange voll)"); events.dropped(m) }
                    else -> note(m.channel, "Nachricht von ${m.sender} empfangen (${m.text.length} Zeichen) – wird beantwortet")
                }
            }
        }
        entries[channel.type] = Entry(channel, listOf(collector, worker, forwarder, watcher), lock)
        publish()
        channel.connect()
        true
    }

    suspend fun stop(type: ChannelType) = mutex.withLock { remove(type) }

    suspend fun stopAll() = mutex.withLock { entries.keys.toList().forEach { remove(it) } }

    /** Über einen aktiven Kanal senden (auf [MessageChannel.maxLength] gekürzt). */
    suspend fun send(type: ChannelType, message: OutgoingMessage): Result<Unit> {
        val channel = _channels.value[type] ?: return Result.failure(IllegalStateException("Kanal ${type.label} ist nicht aktiv"))
        return deliver(channel, message, "Nachricht gesendet")
    }

    /** Senden mit Zähler und Protokoll. */
    private suspend fun deliver(channel: MessageChannel, message: OutgoingMessage, what: String): Result<Unit> =
        sendVia(channel, message.copy(sender = sender())).also { r ->
            r.onSuccess { count(channel.type) { sent++ }; note(channel.type, what) }
                .onFailure { count(channel.type) { failed++ }; note(channel.type, "$what fehlgeschlagen: ${it.message ?: it.javaClass.simpleName}") }
        }

    private suspend fun forward(from: ChannelType, to: ChannelType, m: IncomingMessage) {
        val channel = _channels.value[to]
        val result = try {
            if (channel == null) Result.failure(IllegalStateException(app.claudia.i18n.tr("Kanal ist nicht verbunden")))
            else deliver(channel, OutgoingMessage(m.text, channel.noticeTarget()), "Meldung von ${from.label} weitergeleitet")
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
        result.onSuccess { note(from, "Meldung an ${to.label} weitergeleitet") }.onFailure {
            note(from, "Weiterleitung an ${to.label} fehlgeschlagen: ${it.message ?: it.javaClass.simpleName}")
            events.forwardFailed(from, to, it)
        }
    }

    private suspend fun answer(channel: MessageChannel, m: IncomingMessage) {
        suspend fun back(text: String) {
            deliver(channel, OutgoingMessage(text, m.conversationId, m.id), "Antwort gesendet").onFailure { events.replyFailed(channel, it) }
        }
        try {
            val reply = responder.reply(m) { if (!channel.type.receiveOnly) back(it) }?.takeIf { it.isNotBlank() }
            if (channel.type.receiveOnly) note(channel.type, "KI-Lauf beendet – Entwurf nur im Tab, nichts veröffentlicht")
            else if (reply == null) note(channel.type, "Keine Antwort erzeugt") else back(reply)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            count(channel.type) { failed++ }
            note(channel.type, "Antwort nicht erzeugt: ${e.message ?: e.javaClass.simpleName}")
            events.replyFailed(channel, e)
        }
    }

    private suspend fun remove(type: ChannelType) {
        _blocked.value -= type
        val e = entries.remove(type) ?: return
        publish()
        e.jobs.forEach { it.cancelAndJoin() }
        runCatching { e.channel.disconnect() }
        runCatching { e.lock?.close() }                        // Schließen gibt die Dateisperre frei
    }

    private fun publish() { _channels.value = entries.mapValues { it.value.channel } }

    private fun acquire(file: File): RandomAccessFile? {
        file.parentFile?.mkdirs()
        val f = RandomAccessFile(file, "rw")
        val ok = runCatching { f.channel.tryLock() != null }.getOrDefault(false)   // auch: schon in dieser JVM gesperrt
        if (ok) return f
        f.close()
        return null
    }

    companion object {
        /** Höchstens so viele unbeantwortete Nachrichten je Kanal. */
        const val QUEUE = 20
        /** So viele Protokollzeilen je Kanal bleiben erhalten. */
        const val LOG_SIZE = 50
        private const val MAX_REFUSED = 100

        /** Auf [max] Zeichen kürzen (mit „…“), ohne Surrogatpaare (Emoji) zu zerschneiden. */
        fun fit(text: String, max: Int?): String {
            if (max == null || text.length <= max) return text
            if (max <= 0) return ""
            var end = max - 1
            if (end > 0 && text[end - 1].isHighSurrogate()) end--
            return text.substring(0, end).trimEnd() + "…"
        }

        /** Senden mit Rufname (falls der Kanal kein Feld dafür hat) und der Längen-Normalisierung des Kanals. */
        suspend fun sendVia(channel: MessageChannel, message: OutgoingMessage): Result<Unit> {
            val text = if (channel.showsSender) message.text else app.claudia.core.CloneDisplayName.sign(message.sender, message.text)
            return channel.send(message.copy(text = channel.shorten(text)))
        }
    }
}
