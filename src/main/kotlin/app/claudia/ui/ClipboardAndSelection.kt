package app.claudia.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.onClick
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import java.awt.Toolkit

// Zwischenablage, Textauswahl und Kopier-Kontextmenü.

/** Zwischenablage (Tests ersetzen [sink]); true = übernommen. Kopieren unter Linux über wl-copy/xclip, siehe [SystemClipboard]. */
object Clip {
    var sink: (String) -> Boolean = { text -> SystemClipboard.DEFAULT.copy(text) }
    /** Text aus der System-Zwischenablage (null = leer/kein Text). */
    var source: () -> String? = { runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String }.getOrNull() }
    /** AWT-Systemzwischenablage direkt (`systemClipboard.setContents`); Tests ersetzen. */
    var awt: (String) -> Boolean = { text -> runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(java.awt.datatransfer.StringSelection(text), null) }.isSuccess }
    /** Compose-Zwischenablage (`LocalClipboardManager.current.setText`); Tests ersetzen. */
    var compose: (androidx.compose.ui.platform.ClipboardManager?, String) -> Boolean = { cm, text ->
        cm != null && runCatching { cm.setText(androidx.compose.ui.text.AnnotatedString(text)) }.isSuccess }
    /** X11-PRIMARY-Auswahl: eigene Markierung veröffentlichen bzw. zurücklesen (nur solange sie von CLAUDiA stammt). */
    var publishPrimary: (String) -> Unit = { PrimarySelection.publish(it) }
    var primary: () -> String? = { PrimarySelection.read() }
}
fun copy(text: String): Boolean = Clip.sink(text)

/**
 * Markierten Text explizit in die System-Zwischenablage schreiben: über Compose ([cm]), direkt über AWT und zuletzt über
 * [Clip.sink] (wl-copy/xclip – hält den Text auch nach Fokusverlust). true nur, wenn [text] nicht leer ist und
 * mindestens ein Weg ihn übernommen hat – nur dann darf „Kopiert“ erscheinen.
 */
fun copySelection(text: String, cm: androidx.compose.ui.platform.ClipboardManager?): Boolean {
    if (text.isEmpty()) return false
    val viaCompose = Clip.compose(cm, text)
    val viaAwt = Clip.awt(text)
    val viaSink = runCatching { Clip.sink(text) }.getOrDefault(false)
    return viaCompose || viaAwt || viaSink
}

/** Kurzes Feedback (z. B. „Kopiert“ / Häkchen): [fire] schaltet [on] für [ms] Millisekunden ein. */
class Flash(private val ms: Long = 1500) {
    var on by mutableStateOf(false); private set
    private var n by mutableStateOf(0)
    fun fire() { n++ }
    @Composable fun Effect() { LaunchedEffect(n) { if (n > 0) { on = true; kotlinx.coroutines.delay(ms); on = false } } }
}

@Composable
fun rememberFlash(): Flash = remember { Flash() }.also { it.Effect() }

/**
 * Rechtsklick-Menü in Textauswahlen: „Kopieren“ füllt die Zwischenablage zusätzlich direkt (AWT) und meldet [onCopied];
 * [extra] ergänzt eigene Einträge (z. B. „Ganzes Gespräch kopieren“, das auch nicht sichtbare Nachrichten erfasst).
 */
/**
 * Merkt den zuletzt markierten Text des Verlaufs: Compose löscht die Auswahl schon beim Rechtsklick-Press (bzw. beim
 * Fokuswechsel auf das Menü). Ein Linksklick leert die Erinnerung bewusst, ein Rechtsklick hält den Text für „Kopieren“ fest.
 */
class RightClickSelection(private val primary: () -> String? = { Clip.primary() },
                          private val clock: () -> Long = System::currentTimeMillis) {
    /** Zuletzt aktiv markierter Text (leer = keine Auswahl bekannt). */
    var last by mutableStateOf("")
        private set
    /** Für das Rechtsklick-Menü festgehaltener Text. */
    var pinned by mutableStateOf("")
        private set
    private var lostAt = -1L
    /** Nach einem bewussten Linksklick gilt „nichts markiert“ – auch die X11-PRIMARY-Auswahl wird dann nicht herangezogen. */
    private var cleared = false

    /** Laufend mit der aktuellen Auswahl aufrufen. Leer nach nicht leer = Auswahl wurde verloren (Zeitstempel). */
    fun observe(selection: String) {
        if (selection.isNotEmpty()) { last = selection; lostAt = -1L; cleared = false }
        else if (last.isNotEmpty() && lostAt < 0L) lostAt = clock()
    }

    /** Bewusster Linksklick: Erinnerung und Rechtsklick-Text verwerfen. */
    fun leftPress() { last = ""; pinned = ""; lostAt = -1L; cleared = true }

    /**
     * Rechtsklick: aktuelle Auswahl, sonst die eben erst verlorene; hat die Beobachtung gar keine Auswahl mitbekommen
     * (und kein Linksklick hat sie bewusst geleert), als Rückfall die X11-PRIMARY-Auswahl von CLAUDiA.
     */
    fun rightPress(current: String) {
        pinned = when {
            current.isNotEmpty() -> current
            last.isNotEmpty() && (lostAt < 0L || clock() - lostAt <= KEEP_MS) -> last
            last.isEmpty() && !cleared -> runCatching { primary() }.getOrNull().orEmpty()
            else -> ""
        }
    }

    companion object { const val KEEP_MS = 2_000L }
}

/**
 * Kontextmenü ohne Fokuswechsel (`PopupProperties(focusable = false)`): die SelectionContainer-Auswahl im Hauptfenster
 * behält Fokus und Markierung. Geschlossen wird per Klick auf einen Eintrag, Klick daneben oder Escape.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
object NonFocusingContextMenu : androidx.compose.foundation.ContextMenuRepresentation {
    @Composable
    override fun Representation(state: androidx.compose.foundation.ContextMenuState, items: () -> List<androidx.compose.foundation.ContextMenuItem>) {
        val open = state.status as? androidx.compose.foundation.ContextMenuState.Status.Open
        val density = androidx.compose.ui.platform.LocalDensity.current
        val at = open?.rect?.topLeft
        Box(Modifier.offset(with(density) { (at?.x ?: 0f).toDp() }, with(density) { (at?.y ?: 0f).toDp() })) {
            DropdownMenu(open != null, { state.status = androidx.compose.foundation.ContextMenuState.Status.Closed },
                properties = androidx.compose.ui.window.PopupProperties(focusable = false)) {
                if (open != null) items().forEach { item ->
                    DropdownMenuItem(text = { Text(item.label) }, onClick = {
                        state.status = androidx.compose.foundation.ContextMenuState.Status.Closed
                        item.onClick()
                    })
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CopyContextMenu(onCopied: () -> Unit, extra: () -> List<androidx.compose.foundation.ContextMenuItem> = { emptyList() },
                    manager: MutableState<androidx.compose.foundation.text.TextContextMenu.TextManager?>? = null,
                    fallback: () -> String = { "" }, content: @Composable () -> Unit) {
    val base = androidx.compose.foundation.text.LocalTextContextMenu.current
    val notify by rememberUpdatedState(onCopied)
    val savedText by rememberUpdatedState(fallback)
    val clipboard by rememberUpdatedState(androidx.compose.ui.platform.LocalClipboardManager.current)
    val menu = remember(base) {
        object : androidx.compose.foundation.text.TextContextMenu {
            @Composable
            override fun Area(textManager: androidx.compose.foundation.text.TextContextMenu.TextManager, state: androidx.compose.foundation.ContextMenuState, content: @Composable () -> Unit) {
                val tm = object : androidx.compose.foundation.text.TextContextMenu.TextManager by textManager {
                    /**
                     * Text schon beim Aufbau des Menüs festhalten (aktuelle Auswahl, sonst die beim Rechtsklick gemerkte):
                     * bis zum Klick auf „Kopieren“ hat Compose die Auswahl oft schon gelöscht – früher wurde dann nichts
                     * kopiert, aber trotzdem „Kopiert“ gemeldet. Nichts markiert → kein „Kopieren“ im Menü.
                     */
                    override val copy: (() -> Unit)? get() {
                        val original = textManager.copy
                        val snapshot = textManager.selectedText.text.ifEmpty { savedText() }
                        if (snapshot.isEmpty()) return null
                        return {
                            val t = textManager.selectedText.text.ifEmpty { snapshot }
                            runCatching { original?.invoke() }
                            if (copySelection(t, clipboard)) notify()
                        }
                    }
                }
                manager?.value = tm
                base.Area(tm, state, content)
            }
        }
    }
    CompositionLocalProvider(androidx.compose.foundation.text.LocalTextContextMenu provides menu) {
        androidx.compose.foundation.ContextMenuDataProvider(items = extra) { content() }
    }
}
