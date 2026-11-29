package app.claudia.agent

import app.claudia.core.Redact
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Ein Eintrag im Verlauf (Oberfläche, MCP `get_claudia_history`). Texte sind von Geheimnissen bereinigt. */
data class HistoryEvent(val timeMs: Long, val kind: Kind, val text: String, val tool: String? = null, val file: String? = null, val severity: String? = null) {
    enum class Kind { PROMPT, TOOL_CALL, TOOL_RESULT, FILE_CHANGE, ANSWER, ERROR, REVIEW, SYSTEM }
}

class History(private val max: Int = 1000, private val now: () -> Long = System::currentTimeMillis) {
    private val _events = MutableStateFlow<List<HistoryEvent>>(emptyList())
    val events: StateFlow<List<HistoryEvent>> = _events

    fun add(kind: HistoryEvent.Kind, text: String, tool: String? = null, file: String? = null, severity: String? = null): HistoryEvent {
        val e = HistoryEvent(now(), kind, Redact.text(text), tool, file, severity)
        _events.update { (it + e).takeLast(max) }
        return e
    }

    fun clear() { _events.value = emptyList() }
    fun last(n: Int, kinds: Set<HistoryEvent.Kind>? = null): List<HistoryEvent> = _events.value.filter { kinds == null || it.kind in kinds }.takeLast(n)
}
