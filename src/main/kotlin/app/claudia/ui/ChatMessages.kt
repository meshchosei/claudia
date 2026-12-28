package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.onClick
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date

// Nachrichtenliste des Gesprächs.

/**
 * Alle Nachrichten in EINEM SelectionContainer (durchgehende Maus-Auswahl). Eigene, überspringbare Komponente mit stabilen
 * Parametern: Tastendrücke im Eingabefeld, Ticker, Kopier-Häkchen & Co. setzen die (lange) Liste nicht neu zusammen.
 */
@Composable
internal fun ChatMessages(items: ChatItems, list: androidx.compose.foundation.ScrollState, onCopied: () -> Unit, onRightClick: (HistoryEvent) -> Unit,
                         onEdit: ((HistoryEvent) -> Unit)? = null,
                         reserve: androidx.compose.ui.unit.Dp = 0.dp) {
    SelectionContainer {
        Column(Modifier.fillMaxSize().verticalScroll(list).padding(start = 12.dp, top = 12.dp, bottom = 12.dp + reserve, end = 12.dp + CHAT_SCROLLBAR_WIDTH)
            .semantics { contentDescription = CHAT_LIST }, verticalArrangement = Arrangement.spacedBy(MESSAGE_GAP)) {
            val last = items.list.lastOrNull()?.seq
            items.list.forEach { e -> androidx.compose.runtime.key(e.seq) { EventCard(e, onCopied, onRightClick, onEdit, gap = if (e.seq == last) 0.dp else MESSAGE_GAP) } }
        }
    }
}
const val CHAT_LIST = "Nachrichtenliste"
/** Abstand zwischen zwei Nachrichten. */
val MESSAGE_GAP = 8.dp
const val EXPAND_OUTPUT = "Ausgabe aufklappen "
const val CHAT_PANE = "Gespräch"
const val CLEAR_CHAT = "Verlauf löschen"
const val COPY_ONE = "Nachricht kopieren"
const val EDIT_ONE = "Nachricht bearbeiten & ab hier neu senden"
const val EDIT_BANNER = "Bearbeite Nachricht – beim Senden werden nachfolgende Antworten ersetzt"
const val EDIT_CANCEL = "Abbrechen"
const val COPIED = "Kopiert"

/** Bezeichnung einer Nachricht (Kopf der Karte und Kopiertext). */
fun eventLabel(e: HistoryEvent): String = when (e.kind) {
    HistoryEvent.Kind.PROMPT -> tr("DU")
    HistoryEvent.Kind.ANSWER -> "CLAUDiA"
    HistoryEvent.Kind.TOOL_CALL -> tr("WERKZEUG · {0}", e.tool)
    HistoryEvent.Kind.TOOL_RESULT -> tr("ERGEBNIS · {0}", e.tool)
    HistoryEvent.Kind.FILE_CHANGE -> tr("DATEI GEÄNDERT")
    HistoryEvent.Kind.ERROR -> tr("FEHLER")
    HistoryEvent.Kind.REVIEW -> tr("EXTERNER HINWEIS")
    else -> "SYSTEM"
}

/** Ruhige Systemzeile: erste Zeile, Hinweise mit Herkunft. */
fun calmLine(e: HistoryEvent): String = (if (e.kind == HistoryEvent.Kind.REVIEW) tr("Externer Hinweis: ") else "") + e.text.lineSequence().first()

/** Ganzes Gespräch als Text (für „Alles kopieren“). */
fun transcript(events: List<HistoryEvent>): String = events.joinToString("\n\n") { e ->
    "${eventLabel(e)}  ${SimpleDateFormat("HH:mm:ss").format(Date(e.timeMs))}\n${e.text}"
}

@Composable
private fun EventCard(e: HistoryEvent, onCopied: () -> Unit, onRightClick: (HistoryEvent) -> Unit, onEdit: ((HistoryEvent) -> Unit)? = null,
                      /** Abstand zur nächsten Nachricht (0 = letzte). */ gap: androidx.compose.ui.unit.Dp = 0.dp) {
    val b = LocalBauhaus.current
    // Systemmeldungen und Hinweise als ruhige, einzeilige Zeile statt als Karte
    if (e.kind == HistoryEvent.Kind.SYSTEM || e.kind == HistoryEvent.Kind.REVIEW) {
        Text("· " + SimpleDateFormat("HH:mm").format(Date(e.timeMs)) + "  " + calmLine(e),
            fontSize = 11.sp, color = b.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().textPlate(gap).padding(horizontal = 2.dp))
        return
    }
    val mine = rememberFlash()
    val edge = when (e.kind) {
        HistoryEvent.Kind.PROMPT -> b.accent
        HistoryEvent.Kind.ANSWER -> b.ink
        HistoryEvent.Kind.TOOL_CALL, HistoryEvent.Kind.TOOL_RESULT -> b.yellow
        HistoryEvent.Kind.FILE_CHANGE -> b.green
        HistoryEvent.Kind.ERROR -> b.red
        else -> b.muted
    }
    val label = eventLabel(e)
    val mono = e.kind == HistoryEvent.Kind.TOOL_CALL || e.kind == HistoryEvent.Kind.TOOL_RESULT
    var expanded by remember { mutableStateOf(false) }
    // Rechtsklick merkt sich diese Nachricht (ohne das Ereignis zu verbrauchen) → Menüeintrag „Nachricht kopieren“
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).textPlate(gap).pointerInput(e.seq) {
        awaitPointerEventScope { while (true) { val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            if (ev.type == PointerEventType.Press && ev.buttons.isSecondaryPressed) onRightClick(e) } }
    }) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(edge))
        Column(Modifier.weight(1f).padding(start = 10.dp, top = 2.dp, bottom = 2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label + "  " + SimpleDateFormat("HH:mm:ss").format(Date(e.timeMs)), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = b.muted, letterSpacing = 0.8.sp)
                Spacer(Modifier.weight(1f))
                if (mine.on) Text(tr(COPIED), fontSize = 10.sp, color = b.green, fontWeight = FontWeight.Bold)
                // ✎ nur an eigenen Nachrichten: bearbeiten & den Verlauf ab hier neu starten
                if (e.kind == HistoryEvent.Kind.PROMPT && onEdit != null) androidx.compose.foundation.text.selection.DisableSelection {
                    Tip(tr(EDIT_ONE)) {
                        Text("✎", fontSize = 14.sp, color = b.muted, modifier = Modifier.clickable { onEdit(e) }.padding(horizontal = 5.dp)
                            .semantics { contentDescription = EDIT_ONE + " " + e.seq })
                    }
                }
                // Kopieren-Icon je Nachricht: wechselt 1,5 s auf ein Häkchen
                androidx.compose.foundation.text.selection.DisableSelection {
                    SmallIcon(if (mine.on) Icons.Filled.Check else Icons.Filled.ContentCopy,
                        tr(COPY_ONE), if (mine.on) b.green else b.muted, size = 13.dp, id = "${tr(COPY_ONE)} ${e.seq}") { if (copy(e.text)) { mine.fire(); onCopied() } }
                }
            }
            val text = if (mono && !expanded && e.text.length > 600) e.text.take(600) + " …" else e.text
            // Text ohne Klickfläche – sonst würde ein Mausklick die Auswahl über mehrere Nachrichten stören
            Text(text, fontSize = if (mono) 12.sp else 14.sp, fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default)
            e.delivery?.let { DeliveryState(it, e.seq) }
            if (mono && e.text.length > 600) androidx.compose.foundation.text.selection.DisableSelection {
                Text(if (expanded) tr("▴ weniger anzeigen") else tr("▾ alles anzeigen ({0} Zeichen)", e.text.length), fontSize = 11.sp, color = b.accent,
                    modifier = Modifier.padding(top = 2.dp).clickable { expanded = !expanded }.semantics { contentDescription = EXPAND_OUTPUT + e.seq })
            }
        }
    }
}

/** Versandstand unter einer eigenen Kanal-Nachricht. */
@Composable
private fun DeliveryState(d: HistoryEvent.Delivery, seq: Long) {
    val b = LocalBauhaus.current
    val (mark, color) = when (d) {
        HistoryEvent.Delivery.SENDING -> "… " + tr("Wird gesendet") to b.muted
        HistoryEvent.Delivery.SENT -> "✓ " + tr("Gesendet") to b.green
        HistoryEvent.Delivery.FAILED -> "✗ " + tr("Nicht gesendet") to b.red
    }
    Text(mark, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = color,
        modifier = Modifier.padding(top = 2.dp).semantics { contentDescription = DELIVERY_STATE + seq })
}
const val DELIVERY_STATE = "Versandstand "

/** Hinweis über dem Eingabefeld, solange eine frühere Nachricht bearbeitet wird; „Abbrechen“ lässt den Verlauf unberührt. */
@Composable
internal fun EditBanner(onCancel: () -> Unit) {
    val b = LocalBauhaus.current
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).height(IntrinsicSize.Min).semantics { contentDescription = EDIT_BANNER },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(b.yellow))
        Text("✎ " + tr(EDIT_BANNER), fontSize = 12.sp, modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp))
        TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.semantics { contentDescription = EDIT_CANCEL }) {
            Text(tr(EDIT_CANCEL), fontSize = 12.sp)
        }
        Spacer(Modifier.width(4.dp))
    }
}
