package app.claudia.channel

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Gemeinsames Gerüst der Kanäle: Zustand, Empfangsschleife mit Wartezeit nach Fehlern, Start und Ende. */
abstract class BaseChannel(
    override val type: ChannelType,
    private val scope: CoroutineScope,
    private val backoffStartMs: Long = 1_000,
    private val backoffMaxMs: Long = 60_000,
) : MessageChannel {
    override val displayName: String get() = type.label

    private val _status = MutableStateFlow(ChannelStatus(ChannelStatus.State.DISCONNECTED))
    override val status: StateFlow<ChannelStatus> = _status
    private val _incoming = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 64)
    override val incoming: SharedFlow<IncomingMessage> = _incoming
    private var loop: Job? = null

    /** Warnhinweis, der bei bestehender Verbindung sichtbar bleibt. */
    @Volatile protected var warning: String? = null
    /** Der Abruf klappt, aber es kann nichts ankommen: als Fehler zeigen, ohne seltener abzurufen. */
    @Volatile protected var fault: String? = null

    /** Fehler, bei dem weitere Versuche nichts bringen (Zugangsdaten falsch). */
    protected class Fatal(message: String) : Exception(message)
    /** Der Server verlangt eine Pause. */
    protected class RetryAfter(message: String, val ms: Long) : Exception(message)

    /** Was an den Einstellungen fehlt; null = vollständig. */
    protected abstract fun problem(): String?
    /** Empfangen, bis die Coroutine abgebrochen wird. */
    protected abstract suspend fun CoroutineScope.receive()

    protected fun set(state: ChannelStatus.State, error: String? = null) {
        val cur = _status.value
        if (cur.state != state || cur.error != error) _status.value = ChannelStatus(state, error)
    }

    protected suspend fun emit(m: IncomingMessage) = _incoming.emit(m)

    override suspend fun connect() {
        if (loop?.isActive == true) return
        problem()?.let { set(ChannelStatus.State.ERROR, it); return }
        set(ChannelStatus.State.CONNECTING)
        warning = null
        fault = null
        loop = scope.launch(Dispatchers.IO) { receive() }
    }

    override suspend fun disconnect() {
        loop?.cancelAndJoin(); loop = null
        set(ChannelStatus.State.DISCONNECTED)
    }

    /** [step] wiederholen; nach Fehlern wachsende Wartezeit, bei [Fatal] Ende. */
    protected suspend fun CoroutineScope.pollLoop(intervalMs: Long, step: suspend () -> Unit) {
        var failures = 0
        while (isActive) {
            var wait = intervalMs
            try {
                step()
                failures = 0
                val broken = fault
                if (broken != null) set(ChannelStatus.State.ERROR, broken) else set(ChannelStatus.State.CONNECTED, warning)
            } catch (e: CancellationException) { throw e }
            catch (e: Fatal) { set(ChannelStatus.State.ERROR, e.message); return }
            catch (e: Exception) {
                set(ChannelStatus.State.ERROR, e.message ?: e.javaClass.simpleName)
                wait = (backoffStartMs shl failures.coerceAtMost(16)).coerceAtMost(backoffMaxMs)
                if (e is RetryAfter) wait = maxOf(wait, e.ms.coerceAtMost(backoffMaxMs))
                failures++
            }
            if (wait > 0) delay(wait)
        }
    }

    protected suspend fun <T> attempt(block: suspend () -> T): Result<T> = try { Result.success(block()) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
}
