package app.claudia

import app.claudia.agent.AgentLoop
import app.claudia.agent.Attachment
import app.claudia.agent.History
import app.claudia.agent.HistoryEvent
import app.claudia.llm.LlmModel
import app.claudia.tools.ConfirmRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

/** Eingereihter Auftrag der Prompt-Warteschlange eines Tabs („Anhängen“). */
data class QueuedPrompt(val id: Long, val text: String, val attachments: List<Attachment> = emptyList())

/**
 * Ein Chat-Tab: eigener Verlauf, eigenes Modell, eigener Arbeitsordner und eigener Agenten-Lauf. Läuft in Tab 1 ein Build,
 * arbeitet er im Hintergrund weiter, während in Tab 2 ein anderes Gespräch läuft. Werkzeuge, Freigaben und System-Prompt
 * eines Laufs sehen über [Claudia.current] immer „ihren“ Tab (auch wenn gerade ein anderer Tab angezeigt wird).
 */
class ChatSession(val id: String, title: String, workspace: File, model: LlmModel?, val history: History = History()) {
    /** Tab-Titel (automatisch aus der ersten Nachricht, per Doppelklick umbenennbar). */
    val title = MutableStateFlow(title)
    /**
     * Tab eines Nachrichtenkanals (Name des [app.claudia.channel.ChannelType]), sonst null. Aufträge von außen laufen
     * hier ohne automatische Freigaben.
     */
    @Volatile var channel: String? = null
    /** Titel folgt noch der ersten Nachricht (false nach erster Nachricht oder manuellem Umbenennen). */
    @Volatile var autoTitle = true
    /**
     * Vom Nutzer bewusst benannt (v0.9.36, einmaliger Name): solche Tabs landen beim Schließen samt Verlauf, Arbeitsprofil
     * und Token-Stand in `named_tabs.json` und lassen sich wieder öffnen. Automatische Titel zählen nicht.
     */
    val named = MutableStateFlow(false)
    /** Token-Verbrauch dieses Tabs (Eingabe/Ausgabe über alle Modelle, v0.9.36); Reset im Tab-Popover. */
    val tokens = MutableStateFlow(app.claudia.llm.TokenCount.ZERO)
    /** Warnlimit dieses Tabs in Tokens (null = keins). */
    val tokenLimit = MutableStateFlow<Long?>(null)
    /** Tab-Preferences (v0.9.38, seit 1.5.4 für jeden Tab): Überschreibungen globaler Einstellungen für genau diesen Tab. */
    val prefs = MutableStateFlow(TabPrefs())
    val workspace = MutableStateFlow(workspace)
    val model = MutableStateFlow(model)
    /** Lokal-Router dieses Tabs eingeschaltet („aktiv“) – pro Tab wie das Modell, in `tabs.json` gespeichert. */
    val routerOn = MutableStateFlow(false)
    /** Stufen-Modell des letzten Routing-Schritts (Kopfzeile); null = noch keiner seit der letzten Router-Änderung. */
    val routedModel = MutableStateFlow<LlmModel?>(null)
    /** Gewünschtes Modell (Schlüssel) – bleibt über Neustarts erhalten, auch wenn die Modelle noch gesucht werden. */
    @Volatile var preferredModelKey: String? = model?.key
    val busy = MutableStateFlow(false)
    val activity = MutableStateFlow<String?>(null)
    /** Prompt-Warteschlange (FIFO): wird nach jedem regulär beendeten Lauf der Reihe nach gesendet. */
    val queue = MutableStateFlow<List<QueuedPrompt>>(emptyList())
    /** Warteschlange angehalten (Stopp, Fehler, Neustart) – läuft erst nach „Fortsetzen“ weiter. */
    val queuePaused = MutableStateFlow(false)
    val queueIds = AtomicLong()
    /** Kanal-Nachrichten ohne KI-Lauf, die während eines Laufs kamen: erst danach ins Gespräch (sonst bräche die Werkzeug-Folge). */
    val inbound = ConcurrentLinkedQueue<JSONObject>()
    val pending = MutableStateFlow<Pair<ConfirmRequest, CompletableDeferred<Boolean>>?>(null)
    val attachments = MutableStateFlow<List<Attachment>>(emptyList())
    /** Erste Verlaufsnummer des aktuellen Gesprächs („Neu“ leert die Anzeige). */
    val chatFrom = MutableStateFlow(0L)
    /** Dateien (volle Pfade), die das Modell dieses Tabs in der laufenden Sitzung erstellt oder geändert hat (Code-Fenster). */
    val changedFiles = MutableStateFlow<Set<String>>(emptySet())
    /** Antwort ist fertig geworden, während der Tab nicht angezeigt wurde. */
    val unseen = MutableStateFlow(false)
    /** Noch nicht gesendeter Text im Eingabefeld (bleibt beim Tab-Wechsel erhalten). */
    @Volatile var draft: String = ""

    /** Nummer der Nachricht, die gerade bearbeitet wird (null = Normalbetrieb); beim Senden werden sie und alle folgenden ersetzt. */
    val editingSeq = MutableStateFlow<Long?>(null)

    lateinit var agent: AgentLoop
    @Volatile var job: Job? = null
    val runGen = AtomicLong()
    @Volatile var runResult: ((String?, String?) -> Unit)? = null
    @Volatile var runningDelegated = false
    @Volatile var lastProgressMs = 0L
    /** So viele Nachrichten von [AgentLoop.conversation] liegen schon im Sitzungsarchiv (wiederhergestellte Tabs). */
    @Volatile var archivedCount = 0
    /** Auswertungen fertiger Hintergrundjobs, die warten, bis dieser Tab frei ist. */
    val followUps = ConcurrentLinkedQueue<String>()

    /** Status für die Anzeige im Tab. */
    enum class Status { IDLE, WORKING, WAITING, DONE }
    fun status(): Status = when {
        pending.value != null -> Status.WAITING
        busy.value -> Status.WORKING
        unseen.value -> Status.DONE
        else -> Status.IDLE
    }

    companion object {
        const val TITLE_MAX = 28
        /** Kurzer Tab-Titel aus der ersten Nachricht. */
        fun titleFrom(prompt: String): String {
            val one = prompt.replace(Regex("\\s+"), " ").trim().removePrefix("/").ifEmpty { "Chat" }
            return if (one.length <= TITLE_MAX) one else one.take(TITLE_MAX - 1).trimEnd() + "…"
        }

        /** Gespeicherte Verlaufseinträge je Tab (die jüngsten). */
        const val SAVED_EVENTS = 150
        /** Werkzeug-Ausgaben werden fürs Speichern gekürzt. */
        const val SAVED_TOOL_TEXT = 1500
    }

    /**
     * Für `tabs.json` bzw. `named_tabs.json`: Titel, Ordner, Modell, Token-Stand und das sichtbare Gespräch (bereits
     * geschwärzt, siehe [History]); [maxEvents] = so viele jüngste Einträge.
     */
    fun toJson(maxEvents: Int = SAVED_EVENTS): JSONObject {
        val shown = history.events.value.filter { it.seq >= chatFrom.value }.takeLast(maxEvents)
        return JSONObject().put("id", id).put("title", title.value).put("auto_title", autoTitle).put("workspace", workspace.value.path)
            .putOpt("model", model.value?.key ?: preferredModelKey).put("draft", draft).put("router", routerOn.value)
            .put("named", named.value).putOpt("channel", channel).put("tokens", tokens.value.toJson()).putOpt("token_limit", tokenLimit.value)
            .putOpt("prefs", prefs.value.takeIf { !it.isEmpty }?.toJson())
            .putOpt("queue", queue.value.takeIf { it.isNotEmpty() }?.let { q ->
                JSONArray(q.map { JSONObject().put("text", it.text).put("files", JSONArray(it.attachments.map { a -> a.path })) }) })
            .put("events", JSONArray(shown.map { e ->
                val text = if (e.kind == HistoryEvent.Kind.TOOL_RESULT && e.text.length > SAVED_TOOL_TEXT) e.text.take(SAVED_TOOL_TEXT) + " …" else e.text
                JSONObject().put("kind", e.kind.name).put("text", text).put("time", e.timeMs).putOpt("tool", e.tool).putOpt("file", e.file)
                    .putOpt("delivery", e.delivery?.takeIf { it != HistoryEvent.Delivery.SENDING }?.name)
            }))
    }
}

/**
 * Sicht auf einen Wert des gerade aktiven Tabs: `value` liest immer den aktiven Tab, Sammler bekommen beim Tab-Wechsel
 * sofort den Wert des neuen Tabs. So bleiben `app.busy`, `app.model`, `app.workspace` … für Oberfläche, MCP und Tests gleich.
 */
class ActiveFlow<T>(private val active: StateFlow<ChatSession>, private val select: (ChatSession) -> StateFlow<T>) : StateFlow<T> {
    override val value: T get() = select(active.value).value
    override val replayCache: List<T> get() = listOf(value)
    @OptIn(ExperimentalCoroutinesApi::class)
    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        active.flatMapLatest { select(it) }.distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}
