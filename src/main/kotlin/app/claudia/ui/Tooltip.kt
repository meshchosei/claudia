package app.claudia.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.withContext

// Tooltip-Blasen.

/** Abstand der Tooltip-Blase zu ihrem Element. */
val TIP_GAP = 8.dp

/** true in senkrechten Symbol-Leisten: Blasen erscheinen links daneben und verdecken so keinen Nachbarknopf. */
val LocalTipBeside = androidx.compose.runtime.compositionLocalOf { false }

/**
 * Platziert die Blase mittig unter dem Element ([above] = darüber) und wechselt auf die andere Seite, wenn sie dort nicht
 * ins Fenster passt. Sie wird nie über das Element geschoben – sonst finge sie den Klick ab (z. B. beim Senden-Button am
 * unteren Fensterrand).
 */
class TipPosition(private val above: Boolean, private val gap: Int, private val beside: Boolean = false) : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                                   layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                                   popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset {
        val left = anchorBounds.left - gap - popupContentSize.width
        if (beside && left >= 0) return androidx.compose.ui.unit.IntOffset(left,
            ((anchorBounds.top + anchorBounds.bottom - popupContentSize.height) / 2).coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
        // Leiste am linken Fensterrand (eingeklappter Dateibaum): rechts daneben
        val right = anchorBounds.right + gap
        if (beside && right + popupContentSize.width <= windowSize.width) return androidx.compose.ui.unit.IntOffset(right,
            ((anchorBounds.top + anchorBounds.bottom - popupContentSize.height) / 2).coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
        val over = anchorBounds.top - gap - popupContentSize.height
        val under = anchorBounds.bottom + gap
        val fitsOver = over >= 0
        val fitsUnder = under + popupContentSize.height <= windowSize.height
        val y = if (if (above) fitsOver || !fitsUnder else !fitsUnder && fitsOver) over else under
        val x = (anchorBounds.left + anchorBounds.right - popupContentSize.width) / 2
        return androidx.compose.ui.unit.IntOffset(x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)), y)
    }
}

/** Spätestens nach dieser Standzeit verschwindet eine Blase – auch wenn das Verlassen-Ereignis ausbleibt. */
const val TIP_TIMEOUT_MS = 6_000L

/** Zuletzt überfahrenes Tooltip-Element: höchstens eine Blase ist sichtbar, bei verschachtelten die des inneren. */
private var activeTip by mutableStateOf<Any?>(null)

/**
 * Kleiner Tooltip zu einem Element. Die Blase nimmt keinen Fokus und liegt nie auf dem Element ([TipPosition], mit [above]
 * bevorzugt darüber). Sie verschwindet sofort beim Verlassen, Klicken, Scrollen, Verschieben des Elements oder wenn das
 * Fenster den Fokus verliert, sonst nach [TIP_TIMEOUT_MS]. Eigener Popup-Zustand statt `TooltipArea`, deren Blasen
 * unter Linux stehen bleiben konnten.
 */
@Composable
fun Tip(text: String, above: Boolean = false, delayMillis: Int = 600,
        /** false = Blase vorübergehend unterdrücken, z. B. solange ein Popover darunter offen ist. */
        show: Boolean = true, timeoutMillis: Long = TIP_TIMEOUT_MS, content: @Composable () -> Unit) {
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { TIP_GAP.roundToPx() }
    val beside = LocalTipBeside.current
    val placement = remember(above, gap, beside) { TipPosition(above, gap, beside) }
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    val me = remember { Any() }
    var hovered by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    var position by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Unspecified) }
    val top = activeTip === me
    // nur der Verlust zählt: ein von Anfang an unfokussiertes Fenster (Tests, Zweitmonitor) zeigt Tooltips wie gewohnt
    LaunchedEffect(window) { var had = window.isWindowFocused; androidx.compose.runtime.snapshotFlow { window.isWindowFocused }.collect { if (had && !it) { dismissed = true; visible = false }; had = it } }
    LaunchedEffect(hovered, dismissed, top) {
        visible = false
        if (hovered && !dismissed && top) {
            kotlinx.coroutines.delay(delayMillis.toLong())
            visible = true
        }
    }
    // Standzeit in echter Zeit (nicht über die Animationsuhr), damit sie auch bei ruhendem Fenster abläuft
    LaunchedEffect(visible) {
        if (visible) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { kotlinx.coroutines.delay(timeoutMillis) }
            dismissed = true
            visible = false
        }
    }
    Box(Modifier
        .onGloballyPositioned { c -> val now = c.positionInWindow(); if (now != position) { position = now; if (visible) dismissed = true } }
        .pointerInput(me) {
            var leftAt: androidx.compose.ui.geometry.Offset? = null
            awaitPointerEventScope {
                while (true) {
                    // Initial-Phase (außen vor innen) und ohne zu verbrauchen: das Element reagiert wie ohne Tooltip
                    val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val at = e.changes.first().position
                    // Beim Entfernen der Blase spielt Compose die letzte Zeigerposition erneut ein – das ist kein Wiederkommen
                    val replay = at == leftAt
                    when (e.type) {
                        PointerEventType.Enter -> if (!replay) { leftAt = null; hovered = true; dismissed = false; activeTip = me }
                        PointerEventType.Move -> if (!replay) { leftAt = null; hovered = true; activeTip = me }
                        PointerEventType.Exit -> { leftAt = at; hovered = false; visible = false; if (activeTip === me) activeTip = null }
                        PointerEventType.Press, PointerEventType.Scroll -> { dismissed = true; visible = false }
                    }
                }
            }
        }) {
        content()
        if (visible && show && top) androidx.compose.ui.window.Popup(popupPositionProvider = placement,
            properties = androidx.compose.ui.window.PopupProperties(focusable = false)) {
            Surface(shape = Square, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
                Text(text, fontSize = 11.sp, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
            }
        }
    }
}
