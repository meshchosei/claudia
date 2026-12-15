package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.ChatSession
import app.claudia.Claudia
import app.claudia.i18n.tr

const val QUEUE_BAR = "Prompt-Warteschlange"
const val QUEUE_BUTTON = "Prompt anhängen"
const val QUEUE_ICON = "Anhängen (Symbol)"
const val QUEUE_ENTRY = "Warteschlangen-Eintrag "
const val QUEUE_REMOVE = "Eintrag entfernen "
const val QUEUE_RESUME = "Warteschlange: fortsetzen"
const val QUEUE_CLEAR = "Warteschlange: alle löschen"
const val QUEUE_BADGE = "Wartende Aufträge: "

/** Dezentes `+2` am Tab- bzw. Kacheltitel, solange Aufträge warten. */
@Composable
internal fun QueueBadge(s: ChatSession, label: String) {
    val queue by s.queue.collectAsState()
    if (queue.isNotEmpty()) Text("+${queue.size}", fontSize = 11.sp, maxLines = 1, softWrap = false, color = LocalBauhaus.current.muted,
        modifier = Modifier.padding(horizontal = 3.dp).semantics { contentDescription = QUEUE_BADGE + label })
}

/** Leiste über dem Eingabefeld: wartende Aufträge eines Tabs, einzeln oder alle löschbar, angehalten fortsetzbar. */
@Composable
internal fun PromptQueueBar(app: Claudia, tab: ChatSession) {
    val queue by tab.queue.collectAsState()
    val paused by tab.queuePaused.collectAsState()
    if (queue.isEmpty()) return
    val b = LocalBauhaus.current
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp).height(IntrinsicSize.Min).border(1.dp, b.line, Square)
        .semantics { contentDescription = QUEUE_BAR }) {
        Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(if (paused) b.yellow else b.blue))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Warteschlange ({0})", queue.size) + if (paused) " · " + tr("angehalten") else "", fontSize = 12.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (paused) TinyButton(tr("Warteschlange fortsetzen"), QUEUE_RESUME) { app.resumeQueue(tab) }
                Box(Modifier.width(6.dp))
                // dasselbe Symbol wie „Verlauf löschen“ in den Fenster- und Kachelleisten
                SmallIcon(Icons.Filled.DeleteSweep, tr("Alle wartenden Aufgaben löschen"), MaterialTheme.colorScheme.onSurface,
                    id = QUEUE_CLEAR, above = true) { app.clearQueue(tab) }
            }
            // viele Einträge scrollen, damit Verlauf und Eingabefeld sichtbar bleiben
            Column(Modifier.heightIn(max = 96.dp).verticalScroll(rememberScrollState())) {
                queue.forEachIndexed { i, q ->
                    val preview = q.text.replace(Regex("\\s+"), " ").trim()
                    val files = q.attachments.joinToString { it.name }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. " + preview + if (files.isEmpty()) "" else "  📎 $files", fontSize = 12.sp, color = b.muted, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { contentDescription = QUEUE_ENTRY + (i + 1) })
                        SmallIcon(Icons.Filled.Close, tr("Aus der Warteschlange entfernen"), b.muted, size = 11.dp,
                            id = QUEUE_REMOVE + (i + 1), above = true) { app.removeQueued(tab, q.id) }
                    }
                }
            }
        }
    }
}
