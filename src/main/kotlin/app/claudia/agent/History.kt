package app.claudia.agent

import app.claudia.core.Redact
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Ein Eintrag im Verlauf (Oberfläche, MCP `get_claudia_history`). Texte sind von Geheimnissen bereinigt. */
data class HistoryEvent(val timeMs: Long, val kind: Kind, val text: String, val tool: String? = null, val file: String? = null, val severity: String? = null,
                        /** Laufende Nummer (stabil, auch wenn alte Einträge wegfallen). */
                        val seq: Long = 0,
                        /** Versandstand einer eigenen Nachricht an einen Nachrichtenkanal; sonst null. */
                        val delivery: Delivery? = null) {
    enum class Delivery { SENDING, SENT, FAILED }
    enum class Kind { PROMPT, TOOL_CALL, TOOL_RESULT, FILE_CHANGE, ANSWER, ERROR, REVIEW, SYSTEM }
}

/** Die [n] jüngsten Meldungen für den Startbildschirm; gleiche Meldungen erscheinen nur einmal, an der Stelle der jüngsten. */
fun startNotes(events: List<HistoryEvent>, n: Int = 3): List<HistoryEvent> =
    events.asReversed().distinctBy { it.kind to it.text }.take(n).asReversed()

class History(private val max: Int = 1000, private val now: () -> Long = System::currentTimeMillis) {
    private val _events = MutableStateFlow<List<HistoryEvent>>(emptyList())
    val events: StateFlow<List<HistoryEvent>> = _events

    private var counter = 0L
    /** Nummer, die der nächste Eintrag bekommt. */
    val nextSeq: Long @Synchronized get() = counter + 1

    @Synchronized
    fun add(kind: HistoryEvent.Kind, text: String, tool: String? = null, file: String? = null, severity: String? = null,
            delivery: HistoryEvent.Delivery? = null): HistoryEvent {
        val e = HistoryEvent(now(), kind, Redact.text(text), tool, file, severity, seq = ++counter, delivery = delivery)
        _events.update { (it + e).takeLast(max) }
        return e
    }

    /** Gespeicherten Eintrag wiederherstellen (Tabs nach Neustart) – mit ursprünglicher Zeit, neuer laufender Nummer. */
    @Synchronized
    fun restore(kind: HistoryEvent.Kind, text: String, timeMs: Long, tool: String? = null, file: String? = null, delivery: HistoryEvent.Delivery? = null): HistoryEvent {
        val e = HistoryEvent(timeMs, kind, Redact.text(text), tool, file, seq = ++counter, delivery = delivery)
        _events.update { (it + e).takeLast(max) }
        return e
    }

    /** Versandstand des Eintrags [seq] nachtragen. */
    fun setDelivery(seq: Long, delivery: HistoryEvent.Delivery) {
        _events.update { list -> list.map { if (it.seq == seq) it.copy(delivery = delivery) else it } }
    }

    fun clear() { _events.value = emptyList() }

    /** Entfernt alle Einträge ab Nummer [seq] (inklusive); liefert, wie viele Nutzer-Nachrichten ([HistoryEvent.Kind.PROMPT]) dabei wegfielen. */
    @Synchronized
    fun truncateFrom(seq: Long): Int {
        val drop = _events.value.filter { it.seq >= seq }
        if (drop.isEmpty()) return 0
        _events.update { list -> list.filter { it.seq < seq } }
        return drop.count { it.kind == HistoryEvent.Kind.PROMPT }
    }
    fun last(n: Int, kinds: Set<HistoryEvent.Kind>? = null): List<HistoryEvent> = _events.value.filter { kinds == null || it.kind in kinds }.takeLast(n)
}
