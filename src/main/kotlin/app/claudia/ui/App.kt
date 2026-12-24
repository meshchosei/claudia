package app.claudia.ui

import app.claudia.channel.ChannelType
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import app.claudia.llm.RouterSlot
import app.claudia.llm.ProviderPicker

import app.claudia.MAX_TABS
import app.claudia.ShortcutAction
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.ui.onExternalDrag
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Banner
import app.claudia.Claudia
import app.claudia.ChatSession
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.onClick
import androidx.compose.animation.core.animateFloat
import app.claudia.AppVersion
import app.claudia.agent.Attachments
import app.claudia.agent.Attachment
import app.claudia.agent.HistoryEvent
import app.claudia.agent.startNotes
import app.claudia.llm.CatalogProvider
import app.claudia.llm.ProviderData
import app.claudia.llm.LlmModel
import app.claudia.core.UpdateCheck
import app.claudia.llm.FreeCatalog
import app.claudia.agent.MemoryStore
import app.claudia.llm.ModelHealth
import app.claudia.i18n.tr
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.peer.CloneEntry
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.claudia.peer.CloneState
import app.claudia.peer.LocalClones
import app.claudia.peer.CloneTask
import app.claudia.peer.CloneTasks
import app.claudia.OUTDATED_CLONE
import app.claudia.Schedule
import app.claudia.outdated
import app.claudia.peer.Peer
import org.json.JSONArray
import org.json.JSONObject
import app.claudia.peer.Role
import app.claudia.peer.CloneList
import app.claudia.peer.PeerKind
import app.claudia.peer.STATUS_READY
import app.claudia.peer.Team
import app.claudia.peer.RemoteInstance
import app.claudia.peer.SecureClone
import app.claudia.llm.Provider
import app.claudia.mcp.McpRegistry
import app.claudia.mcp.McpServer
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import java.awt.Toolkit
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onSizeChanged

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

/** Kleines klickbares Icon (ohne Rahmen) mit Tooltip und Beschreibung für Tests/Screenreader. */
@Composable
fun SmallIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, enabled: Boolean = true, size: androidx.compose.ui.unit.Dp = 16.dp,
              alpha: Float = 1f, selected: Boolean? = null, id: String = label, above: Boolean = false, delayMillis: Int = 600,
              onClick: () -> Unit) = Tip(label, above, delayMillis) {
    Box(Modifier.semantics { contentDescription = id; if (selected != null) this.selected = selected }
        .clickable(enabled = enabled, onClick = onClick).padding(4.dp)) {
        Icon(icon, contentDescription = null, tint = tint.copy(alpha = if (enabled) alpha else 0.3f), modifier = Modifier.size(size))
    }
}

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

@Composable
fun ClaudiaApp(app: Claudia, theme: String, onTheme: (String) -> Unit, pickFolder: FolderPicker,
               palette: Palette = Palette.BAUHAUS, onPalette: (Palette) -> Unit = {}) {
    val b = LocalBauhaus.current
    ProvideBackdrop(app) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).backdrop().onPreviewKeyEvent { e -> tabKey(app, e) || handleShortcut(app, e, pickFolder) }) {
        TopBar(app, pickFolder)
        // Feine 2-dp-Bauhaus-Akzentlinie unter der ruhigen Kopfleiste
        Box(Modifier.fillMaxWidth().height(TOP_BAR_LINE).background(b.accent).semantics { contentDescription = TOP_BAR_ACCENT })
        // Rechts: ausgeklappte Seitenleiste oder – am Fensterrand – die schmale Symbol-Leiste
        val sideOpen by app.stage.sideOpen.collectAsState()
        Row(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxHeight().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            // Gespräch; Konfigurationsdateien öffnen sich als großer Editor-Layer darüber
            val host by app.overlayHost.collectAsState()
            Box(Modifier.weight(1f).fillMaxHeight()) {
                // je Tab eigene Ansicht (Eingabe-Entwurf, Scroll-Position, Mitscrollen); der Lauf selbst gehört dem Tab, nicht der Ansicht
                // v0.9.35: 1, 2, 3 oder 2×2 Tabs gleichzeitig (MultiPaneStage.kt)
                MultiPaneStage(app, Modifier.fillMaxSize())
                if (host == null) OverlayLayers(app)
            }
            // Rechte Spalte feste, schmale Breite (früher ≈ 1/3 breiter) – das Gespräch bekommt den Platz;
            // einklappbar über das Seitenleisten-Symbol oben an der Leiste, im Arbeitsmodus (v0.9.35) zunächst eingeklappt
            if (sideOpen) SidePane(app, pickFolder, theme, onTheme, palette, onPalette, Modifier.width(SIDE_PANE_WIDTH).fillMaxHeight())
        }
        if (!sideOpen) SideRail(app, pickFolder, Modifier.fillMaxHeight())
        }
    }
    ChannelReadEffect(app)
    val mainTab by app.mainTab.collectAsState()
    ConfirmDialog(app, mainTab)
    CloseBusyTabDialog(app)            // v0.9.37: × an einem arbeitenden Tab → 4-Wege-Schutzabfrage (TokenAndTabPanels.kt)
    TabPrefsDialog(app, pickFolder)    // v0.9.38: ⚙ an einem benannten Tab
    // Tab mit ungespeicherten Änderungen im Code-Fenster schließen bzw. Programm beenden
    CodeCloseDialog(app) { it.id == null || (it.tab != null && !app.isDetached(it.id)) }
    val starter by app.starterOffer.collectAsState()
    if (starter) StarterDialog(app)
    }
}

/** Hintergrundbild samt Deckkraft, Ausrichtung und Größe für alles in [content]; [main] = Hauptfenster („Nur im Hauptfenster“). */
@Composable
internal fun ProvideBackdrop(app: Claudia, main: Boolean = true, content: @Composable () -> Unit) {
    val source by app.backgroundImage.collectAsState()
    val mainOnly by app.backgroundMainOnly.collectAsState()
    val hidden = mainOnly && !main
    val backdrop = remember(app, source, hidden) { if (hidden) null else loadBackdrop(app.config.dir, source) }
    val backdropOpacity = app.backgroundOpacity.collectAsState()
    val backdropPosition = app.backgroundPosition.collectAsState()
    val backdropScale = app.backgroundScale.collectAsState()
    val frame = remember { mutableStateOf<androidx.compose.ui.unit.IntRect?>(null) }
    CompositionLocalProvider(LocalBackdrop provides backdrop, LocalBackdropOpacity provides backdropOpacity,
        LocalBackdropPosition provides backdropPosition, LocalBackdropScale provides backdropScale, LocalBackdropFrame provides frame, content = content)
}

/** Einstellungen, Hilfe, Klon-Admin und Editor – in dem Fenster, aus dem sie geöffnet wurden ([Claudia.overlayHost]). */
@Composable
internal fun OverlayLayers(app: Claudia) {
    val settings by app.settings.collectAsState()
    val help by app.help.collectAsState()
    val admin by app.admin.collectAsState()
    val editing by app.editing.collectAsState()
    settings?.let { SettingsLayer(app, it, Modifier.fillMaxSize()) }
    if (help) HelpLayer(app, Modifier.fillMaxSize())
    admin?.let { CloneAdminLayer(app, it, Modifier.fillMaxSize()) }          // Klon-Admin über den Einstellungen
    editing?.let { ConfigEditorLayer(app, it, Modifier.fillMaxSize()) }      // Editor über den Einstellungen
}

// ------------------------------------------------------------------ Chat-Tabs

const val TAB_BAR = "Chat-Tabs"
const val TAB_PREFIX = "Tab: "
const val TAB_NEW = "Neuer Chat-Tab"
const val TAB_DETACH = "In eigenem Fenster öffnen"
const val TAB_DETACH_LOCKED = "In eigenem Fenster öffnen – ein Tab bleibt im Hauptfenster"
const val TAB_ATTACH = "Zurück ins Hauptfenster"
/** Kennungen (Barrierefreiheit/Tests), gefolgt vom Tab-Titel. */
const val TAB_DETACH_ID = "In eigenem Fenster öffnen: "
const val TAB_ATTACH_ID = "Zurück ins Hauptfenster: "
const val WINDOW_TIP_DELAY = 400
const val TAB_CLOSE = "Tab schließen: "
const val TAB_STATUS = "Tab-Status: "
const val TAB_RENAME = "Tab umbenennen"
const val TAB_RENAME_TIP = "Tab umbenennen (Doppelklick auf den Tab; Enter übernimmt, Esc bricht ab)"
const val TAB_PREFS_TIP = "Tab-Einstellungen (Modell, Sparmodus, Profil, Ordner)"
const val NEWLINE_TIP = "Zeilenumbruch: Enter oder Umschalt+Enter"
val TAB_HEIGHT = 40.dp

/** Tab-Kürzel: Strg+Umschalt+T neu, Strg+W schließen, Strg+Tab / Strg+Bild↓ weiter, Strg+Umschalt+Tab / Strg+Bild↑ zurück. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun tabKey(app: Claudia, e: androidx.compose.ui.input.key.KeyEvent): Boolean =
    e.type == KeyEventType.KeyDown && tabKey(app, e.key, e.isCtrlPressed, e.isAltPressed, e.isShiftPressed)

/** Dieselbe Auswertung ohne Ereignis-Objekt (auch für Tests). */
fun tabKey(app: Claudia, key: Key, ctrl: Boolean, alt: Boolean = false, shift: Boolean = false): Boolean {
    if (!ctrl || alt || app.shortcutRecording) return false
    return when {
        key == Key.T && shift -> { app.newTabWithPrefs(); true }
        key == Key.W && !shift && app.codeFocused && app.dockedCode() != null -> { app.dockedCode()?.let { app.requestCloseCodeWindow(it.tabId) }; true }
        key == Key.W && !shift -> app.sessions.value.size > 1 && app.requestCloseTab(app.activeTab.value.id)
        key == Key.Tab -> { app.cycleTab(if (shift) -1 else 1); true }
        key == Key.PageDown && !shift -> { app.cycleTab(1); true }
        key == Key.PageUp && !shift -> { app.cycleTab(-1); true }
        else -> false
    }
}

/**
 * Schlanke Tab-Leiste unter der Kopfleiste: je Tab Status-Quadrat (blau pulsierend = arbeitet, gelb = wartet auf Freigabe,
 * grün = neu fertig), Titel (Doppelklick = umbenennen), × ab 2 Tabs; rechts „+“ für einen neuen Tab.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ChatTabsInline(app: Claudia, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val all by app.sessions.collectAsState()
    val detached by app.detached.collectAsState()
    val tabs = all.filterNot { it.id in detached }
    val active by app.mainTab.collectAsState()
    val tabScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    var viewportWidth by remember { mutableStateOf(0) }
    val tabBounds = remember { mutableStateMapOf<String, Pair<Int, Int>>() }

    LaunchedEffect(tabs.size, active.id, viewportWidth) {
        val bounds = tabBounds[active.id] ?: return@LaunchedEffect
        if (viewportWidth <= 0) return@LaunchedEffect
        val visibleStart = tabScroll.value
        val visibleEnd = visibleStart + viewportWidth
        val target = when {
            bounds.first < visibleStart -> bounds.first
            bounds.second > visibleEnd -> bounds.second - viewportWidth
            else -> null
        } ?: return@LaunchedEffect
        tabScroll.animateScrollTo(target.coerceIn(0, tabScroll.maxValue))
    }

    Row(modifier.semantics { contentDescription = TAB_BAR }, verticalAlignment = Alignment.CenterVertically) {
        val showArrows = tabScroll.maxValue > 0
        if (showArrows) {
            Text("‹", fontSize = 16.sp, color = b.muted, modifier = Modifier
                .alpha(if (tabScroll.value > 0) 0.8f else 0.3f)
                .clickable(enabled = tabScroll.value > 0) {
                    focusRequester.requestFocus()
                    scope.launch { tabScroll.animateScrollTo((tabScroll.value - 180).coerceAtLeast(0)) }
                }
                .padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Box(Modifier.weight(1f)
            .onSizeChanged { viewportWidth = it.width }
            .focusRequester(focusRequester)
            .onFocusChanged { hasFocus = it.isFocused }
            .focusable()
            .onPointerEvent(PointerEventType.Scroll) { ev ->
                val dy = ev.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                if (dy != 0f) {
                    focusRequester.requestFocus()
                    scope.launch { tabScroll.scrollBy(dy * 48f) }
                }
            }
            .draggable(state = rememberDraggableState { delta ->
                focusRequester.requestFocus()
                scope.launch { tabScroll.scrollBy(-delta) }
            }, orientation = Orientation.Horizontal)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                if (tabs.isEmpty() || (!hasFocus && !e.isAltPressed)) return@onPreviewKeyEvent false
                val idx = tabs.indexOfFirst { it.id == active.id }.coerceAtLeast(0)
                when (e.key) {
                    Key.DirectionLeft -> {
                        if (idx > 0) app.selectTab(tabs[idx - 1].id)
                        else scope.launch { tabScroll.animateScrollTo((tabScroll.value - 180).coerceAtLeast(0)) }
                        true
                    }

                    Key.DirectionRight -> {
                        if (idx < tabs.lastIndex) app.selectTab(tabs[idx + 1].id)
                        else scope.launch { tabScroll.animateScrollTo((tabScroll.value + 180).coerceAtMost(tabScroll.maxValue)) }
                        true
                    }

                    else -> false
                }
            }) {
            Row(Modifier.horizontalScroll(tabScroll), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                tabs.forEach { s ->
                    androidx.compose.runtime.key(s.id) {
                        val idx = all.indexOf(s)
                        val label = if (idx == 0) tr("GESPRÄCH") else "${tr("GESPRÄCH")} ${idx + 1}"
                        ChatTab(app, s, s === active, closable = tabs.size > 1, fallbackTitle = label,
                            modifier = Modifier.onGloballyPositioned { c ->
                                val start = c.positionInParent().x.toInt()
                                tabBounds[s.id] = start to (start + c.size.width)
                            })
                    }
                }
            }
        }
        if (showArrows) {
            Text("›", fontSize = 16.sp, color = b.muted, modifier = Modifier
                .alpha(if (tabScroll.value < tabScroll.maxValue) 0.8f else 0.3f)
                .clickable(enabled = tabScroll.value < tabScroll.maxValue) {
                    focusRequester.requestFocus()
                    scope.launch { tabScroll.animateScrollTo((tabScroll.value + 180).coerceAtMost(tabScroll.maxValue)) }
                }
                .padding(horizontal = 6.dp, vertical = 2.dp))
        }
        Spacer(Modifier.width(4.dp))
        val tabLimitReached = all.size >= MAX_TABS
        SmallIcon(
            Icons.Filled.Add,
            if (tabLimitReached) tr("Maximal {0} Chat-Tabs offen", MAX_TABS) else withKeys(tr("Neuer Chat-Tab"), ShortcutOverview.NEW_TAB),
            b.muted,
            enabled = !tabLimitReached,
            id = TAB_NEW
        ) { app.newTabWithPrefs() }
        // v0.9.36: geschlossene benannte Tabs wiederherstellen (TokenAndTabPanels.kt)
        ClosedNamedTabsButton(app)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatTab(app: Claudia, s: ChatSession, selected: Boolean, closable: Boolean, fallbackTitle: String = tr("GESPRÄCH"), modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val title by s.title.collectAsState()
    val busy by s.busy.collectAsState()
    val pending by s.pending.collectAsState()
    val unseen by s.unseen.collectAsState()
    val status = when { pending != null -> ChatSession.Status.WAITING; busy -> ChatSession.Status.WORKING; unseen -> ChatSession.Status.DONE; else -> ChatSession.Status.IDLE }
    var renaming by remember { mutableStateOf(false) }
    // v0.9.36: Popover (Token-Reset, Warnlimit) per Klick auf den angezeigten Tab bzw. seinen Zähler
    var popover by remember { mutableStateOf(false) }
    val named by s.named.collectAsState()
    var badgeFits by remember { mutableStateOf(true) }
    val activeBg = if (selected && closable) b.blue.copy(alpha = 0.16f) else Color.Transparent
    val shownTitle = if (title == "Chat" || title.startsWith("Chat ")) fallbackTitle else title
    Column(modifier.then(if (closable) Modifier.width(208.dp) else Modifier.width(IntrinsicSize.Max))) {
      // Hover: voller Name, exakte Tokens und Limit – sofort, wenn der Zähler aus Platzmangel ausgeblendet ist
      // die Blase liegt unter dem Zeiger – solange Popover oder Umbenennen offen sind, bliebe sie über dem Popover stehen
      TabTokenTooltip(s, shownTitle, show = !popover && !renaming, delayMillis = if (badgeFits) 600 else 0) {
        Row(Modifier.fillMaxWidth().height(TAB_HEIGHT).background(activeBg)
            .semantics { contentDescription = TAB_PREFIX + title; this.selected = selected }
            .combinedClickable(onClick = { if (selected) popover = true else app.selectTab(s.id) }, onDoubleClick = { app.selectTab(s.id); renaming = true })
            .padding(start = 10.dp, end = if (closable) 4.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (status != ChatSession.Status.IDLE) {
                TabStatusMark(status)
                Spacer(Modifier.width(7.dp))
            }
            if (renaming) Box(Modifier.weight(1f, fill = closable)) { TabNameEditor(app, s, 130.dp) { renaming = false } }
            else TitleWithBadge(Modifier.weight(1f, fill = closable), onFit = { badgeFits = it }, title = {
                Text(shownTitle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else b.muted)
            }, badge = { TabTokenBadge(s, title) { app.selectTab(s.id); popover = true } })
            if (!renaming) QueueBadge(s, title)
            if (!badgeFits && !renaming) Box(Modifier.size(0.dp).semantics { contentDescription = TAB_TOKEN_HIDDEN + title })
            if (!renaming) {
                SmallIcon(Icons.Filled.Edit, tr(TAB_RENAME_TIP), b.muted, size = 12.dp, id = TAB_EDIT + title) { app.selectTab(s.id); renaming = true }
                SmallIcon(Icons.Filled.Settings, tr(TAB_PREFS_TIP), b.muted, size = 12.dp, id = TAB_PREFS + title) {
                    app.selectTab(s.id); app.openTabPrefs(s.id)
                }
            }
            if (closable) {
                Spacer(Modifier.width(2.dp))
                // arbeitet der Tab noch, fragt der Schließen-Dialog nach (v0.9.37: so lassen / im Hintergrund / beenden / löschen)
                SmallIcon(Icons.Filled.Close, withKeys(tr("Tab schließen"), ShortcutOverview.CLOSE_TAB), if (busy) b.red else b.muted, size = 11.dp, id = TAB_CLOSE + title) {
                    app.requestCloseTab(s.id)
                }
            }
        }
      }
        TabPopover(app, s, popover, onClose = { popover = false })
    }
}

/** Kleines Status-Quadrat im Tab (mit Tooltip). */
@Composable
internal fun TabStatusMark(status: ChatSession.Status) {
    val b = LocalBauhaus.current
    val text = when (status) {
        ChatSession.Status.WORKING -> tr("arbeitet")
        ChatSession.Status.WAITING -> tr("wartet auf Freigabe")
        ChatSession.Status.DONE -> tr("neu fertig")
        ChatSession.Status.IDLE -> tr("bereit")
    }
    val pulse = if (status == ChatSession.Status.WORKING) {
        val t = androidx.compose.animation.core.rememberInfiniteTransition()
        t.animateFloat(0.35f, 1f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(700),
            androidx.compose.animation.core.RepeatMode.Reverse)).value
    } else 1f
    Tip(text) {
        Box(Modifier.size(8.dp).semantics { contentDescription = TAB_STATUS + status.name }.then(when (status) {
            ChatSession.Status.WORKING -> Modifier.alpha(pulse).background(b.blue)
            ChatSession.Status.WAITING -> Modifier.background(b.yellow)
            ChatSession.Status.DONE -> Modifier.background(b.green)
            ChatSession.Status.IDLE -> Modifier
        }))
    }
}

// ------------------------------------------------------------------ Kopfzeile: Logo, Modell-Leiste, Design

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TopBar(app: Claudia, pickFolder: FolderPicker) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val model by app.model.collectAsState()
    val models by app.models.collectAsState()
    val discovering by app.discovering.collectAsState()
    val down by app.down.collectAsState()
    val excluded by app.excluded.collectAsState()
    val open by app.modelMenu.collectAsState()
    val routerOn by app.routerEnabled.collectAsState()
    val slots by app.routerAssignments.collectAsState()
    val routed by app.routedModel.collectAsState()
    // Kopfzeile: bei aktivem Lokal-Router das Router-Ziel statt des (alten) Einzelmodells des Tabs
    val shown = if (routerOn) routed ?: app.routerTarget(slots, models) ?: model else model
    val favorites by app.favorites.collectAsState()
    // Zweistufige Auswahl: links der Anbieter, rechts nur dessen Modelle
    val providerErrors by app.providerErrors.collectAsState()
    val catalogProviders by app.catalog.providers.collectAsState()
    var providerOpen by remember { mutableStateOf(false) }
    val providerLabels = remember(catalogProviders) { catalogProviders.associate { it.slug to it.name } + ("OPENROUTER" to "OpenRouter") }
    val providerEntries = remember(models, excluded, down, providerErrors, providerLabels) {
        ProviderPicker.providers(models, excluded, down, providerErrors, providerLabels) }
    // Anzeige von A bis Z, davor „ALLE“; die Vorauswahl beim Anbieterwechsel folgt weiter der Fähigkeiten-Reihenfolge
    val sortedEntries = ProviderPicker.alphabetical(providerEntries) { tr(it.label) }
    // Wahl im Anbieter-Feld: Standard „ALLE“; ein verschwundener Anbieter fällt darauf zurück
    var providerScope by remember { mutableStateOf(ALL_PROVIDERS) }
    val currentEntry = providerEntries.firstOrNull { it.name == providerScope }
    val inMenu = currentEntry?.name ?: ALL_PROVIDERS
    // Klon-Modus: solange das Admin-Overlay zu einem verbundenen Klon offen ist, wählt diese Auswahl das LLM des Klons
    val admin by app.admin.collectAsState()
    val clone by app.cloneLlm.collectAsState()
    val cloneMode = clone?.takeIf { admin != null }
    val cloneKey = cloneMode?.active?.optString("key")
    val onlyUsablePref by app.cloneOnlyUsable.collectAsState()
    val onlyUsable = cloneMode != null && onlyUsablePref
    // Modell, auf dem das Menü beim Öffnen steht (aktiv: des Klons im Klon-Modus, sonst das des Tabs)
    val focusKey = if (cloneMode != null) cloneKey else model?.key
    val cloneText = cloneMode?.let { c ->
        val head = tr("Klon {0}", admin?.name.orEmpty()) + "  →  "
        c.active?.let { head + it.optString("id") + "  ·  " + tr(it.optString("provider")) } ?: head + tr(if (c.loaded) "kein Modell aktiv" else "Lade …")
    }
    // Modell-Zeile, an der gerade die Lesezeichen-Schalter (★ · 1 · 2 · 3) offen sind
    var editKey by remember { mutableStateOf<String?>(null) }
    // v0.9.36: Modell, dessen Token-Teil (Reset, Warnlimit) gerade aufgeklappt ist
    var tokenKey by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    // Tastatur-Navigation im Menü: markierte Zeile (Gruppe + Modell); die Auswertung setzt der Menü-Inhalt
    var marked by remember { mutableStateOf<String?>(null) }
    val menuKeys = remember { ModelMenuKeys() }
    LaunchedEffect(open) { if (!open) { query = ""; editKey = null; marked = null; tokenKey = null } }
    // Ruhige Kopfleiste (neutral wie meshchōsei): Theme-Fläche, Farbe nur im Signet und in der feinen Akzentlinie darunter
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).semantics { contentDescription = TOP_BAR }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        // Signet: geometrischer C-Ring mit Akzentpunkt
        Row(verticalAlignment = Alignment.CenterVertically) {
            SignetMark(24.dp)
            Spacer(Modifier.width(10.dp))
            Text("CLAUDiA", fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 1.5.sp)
            Text("  v${app_version()}", fontSize = 11.sp, color = b.muted)
        }
        Spacer(Modifier.width(24.dp))
        // Anbieter-Dropdown (links): nur aktive/konfigurierte Anbieter mit Statuspunkt; im Klon-Modus entfällt es (der Klon hat seine eigene Liste)
        if (cloneMode == null) {
            Box(Modifier.widthIn(min = PROVIDER_FIELD_MIN, max = PROVIDER_FIELD_MAX).semantics { contentDescription = PROVIDER_FIELD }) {
                Tip(currentEntry?.error ?: tr(PROVIDER_FIELD_TIP)) {
                    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).border(2.dp, b.line, Square).clickable { providerOpen = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        currentEntry?.let { ProviderDot(it.ready); Spacer(Modifier.width(10.dp)) }
                        Text(currentEntry?.label?.let { tr(it) } ?: tr("ALLE"), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                        Text("▾", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
                // Lange Liste in kleinen Fenstern: rollt in eigener Höhe und zeigt dann die gemeinsame Bildlaufleiste
                val providerScroll = rememberScrollState()
                val providerRoom = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }
                DropdownMenu(providerOpen, { providerOpen = false }, modifier = Modifier.widthIn(min = 260.dp, max = 420.dp)) {
                    Box {
                    Column(Modifier.heightIn(max = (providerRoom - PROVIDER_MENU_CHROME).coerceAtLeast(PROVIDER_MENU_MIN_HEIGHT)).verticalScroll(providerScroll)
                        .padding(end = SCROLLBAR_WIDTH)) {
                    if (providerEntries.isEmpty()) DropdownMenuItem(text = { Text(tr("Keine Anbieter aktiv"), fontSize = 13.sp) }, onClick = { providerOpen = false })
                    else DropdownMenuItem(modifier = Modifier.semantics { contentDescription = PROVIDER_ITEM + ALL_PROVIDERS_DESC; selected = currentEntry == null },
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Spacer(Modifier.width(20.dp))
                                Text(tr("ALLE"), fontSize = 13.sp, fontWeight = if (currentEntry == null) FontWeight.Bold else FontWeight.Normal)
                                Spacer(Modifier.width(10.dp))
                                Text(providerEntries.sumOf { it.count }.toString(), fontSize = 11.sp, color = b.muted)
                            }
                        }, onClick = { providerOpen = false; providerScope = ALL_PROVIDERS })
                    sortedEntries.forEach { e ->
                        DropdownMenuItem(modifier = Modifier.semantics { contentDescription = PROVIDER_ITEM + e.name },
                            text = {
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        ProviderDot(e.ready)
                                        Spacer(Modifier.width(10.dp))
                                        Text(tr(e.label), fontSize = 13.sp, fontWeight = if (e.name == inMenu) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f, false))
                                        Spacer(Modifier.width(10.dp))
                                        Text(e.count.toString(), fontSize = 11.sp, color = b.muted)
                                    }
                                    e.error?.let { Text(it, fontSize = 11.sp, color = b.red) }
                                }
                            }, onClick = { providerOpen = false; providerScope = e.name; app.pickProvider(e.name) })
                    }
                    }
                    // Die Bildlaufleiste kann keine intrinsische Messung → abschirmen
                    NoIntrinsics(Modifier.matchParentSize()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                            VisibleVerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(providerScroll),
                                providerScroll.maxValue in 1 until Int.MAX_VALUE, PROVIDER_MENU_SCROLLBAR)
                        }
                    }
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
        }
        // Modell-Leiste: kompakt (340–500 dp) auf eigener Fläche – innen hell bzw. dunkel lesbar wie bisher
        Box(Modifier.widthIn(min = MODEL_FIELD_MIN, max = MODEL_FIELD_MAX).semantics { contentDescription = MODEL_FIELD }) {
            Tip(tr(MODEL_FIELD_TIP)) {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).border(2.dp, b.line, Square).clickable { app.setModelMenu(true) }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(when { cloneMode != null -> if (cloneKey != null) b.green else b.muted; shown == null -> b.muted
                    shown.local -> b.green; shown.free -> b.yellow; else -> b.blue }))
                Spacer(Modifier.width(10.dp))
                Text(cloneText ?: shown?.let { (if (routerOn) tr("Lokal-Router") + " → " else "") + "${it.id}  ·  ${tr(it.provider.label)}${when { it.local -> ""; it.anonymous -> tr(" · anonym"); it.free -> tr(" · kostenlos"); else -> "" }}" +
                    it.badges.takeIf { b -> b.isNotEmpty() }?.joinToString(" · ", prefix = "  ·  ").orEmpty() }
                    ?: if (discovering) tr("Suche Modelle …") else tr("Kein Modell gefunden – Ollama/LM Studio starten oder einen Key eintragen"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
                Text("▾", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            }
            // Das Menü ist ein eigenes Popup und wertet seine Tasten deshalb selbst aus: Alt+M, Alt+W (Klon-Modus), Navigation
            val canFilter = cloneMode != null && models.any { !cloneUsable(it, cloneMode.models) }
            DropdownMenu(open, { app.setModelMenu(false); query = ""; editKey = null }, modifier = Modifier.widthIn(min = MODEL_MENU_MIN_WIDTH, max = MODEL_MENU_MAX_WIDTH)
                .onPreviewKeyEvent { e ->
                    altKey(e, Key.M, 'm') { app.setModelMenu(false) } || (canFilter && altKey(e, Key.W, 'w') { app.toggleCloneOnlyUsable() }) || menuKeys.handle(e)
                }) {
              // Eigene Scroll-Spalte mit begrenzter Höhe und sichtbarer Leiste (36+ Modelle per Mausrad oder Leiste);
              // beim Öffnen steht das aktive Modell im Blick (wie im Klon-Menü: Zeilennummer in der Liste ermitteln)
              // Im Klon-Modus ohne Stufen-Gruppe (die gehört zum Tab); Favoriten bleiben
              // „Nur wählbare“ (Klon-Modus): was der Klon nicht nutzen kann, fällt ganz aus der Liste
              val blocked = cloneMode?.let { c -> models.filterNot { cloneUsable(it, c.models) }.mapTo(HashSet()) { it.key } }.orEmpty()
              // Normalmodus: Modelle des im Anbieter-Feld gewählten Anbieters (oder aller); angepinnte (providers.json) stehen wie Favoriten ganz oben
              val scoped = if (cloneMode != null || inMenu == ALL_PROVIDERS) models else models.filter { it.provider.name == inMenu }
              val pinnedKeys = if (cloneMode != null) emptySet() else scoped.groupBy { it.provider.name }.flatMap { (name, own) ->
                  catalogProviders.firstOrNull { it.slug.equals(name, true) }?.pinned.orEmpty().mapNotNull { id -> own.firstOrNull { it.id == id }?.key }
              }.toSet()
              val listed = filterModels(scoped, query).let { l -> if (onlyUsable) l.filterNot { it.key in blocked } else l }
              val groups = ModelGroups(listed, down, excluded, first = focusKey, slots = if (cloneMode != null) emptyMap() else slots, favorites = favorites + pinnedKeys)
              val lazyMenuState = androidx.compose.foundation.lazy.rememberLazyListState()
              LaunchedEffect(onlyUsable, cloneMode?.loaded, inMenu) {
                  // je Gruppe eine Überschrift davor – dieselbe Zählung wie die Zeilen unten
                  val flat = groups.flatMap { (_, l) -> listOf<String?>(null) + l.map { it.key } }
                  val at = focusKey?.let { flat.indexOf(it) } ?: -1
                  if (at > 0) lazyMenuState.scrollToItem(at - 1)
              }
              val pick = { m: LlmModel ->
                  editKey = null
                  if (cloneMode == null) { app.setRouterEnabled(false); app.selectModel(m) } else app.setCloneModel(m)
                  app.setModelMenu(false); query = ""
              }
              val rows = menuRows(groups, blocked)
              // ohne eigene Markierung gilt bei getipptem Suchtext der erste Treffer
              fun current(): MenuRow? = rows.firstOrNull { it.id == marked } ?: if (query.isNotBlank()) rows.firstOrNull() else null
              menuKeys.handle = handle@{ e ->
                  if (e.type != KeyEventType.KeyDown || e.isAltPressed || e.isCtrlPressed || e.isMetaPressed || e.isShiftPressed) return@handle false
                  // Token-Teil offen: Tasten gehören dem Limit-Feld (Esc klappt ihn zu)
                  if (tokenKey != null) return@handle if (e.key == Key.Escape) { tokenKey = null; true } else false
                  if (e.key == Key.Escape) { app.setModelMenu(false); return@handle true }
                  if (e.key == Key.Enter || e.key == Key.NumPadEnter) return@handle current()?.let { pick(it.model); true } ?: false
                  // Ausgangspunkt: Markierung, sonst das aktive Modell
                  val start = current()?.id ?: rows.firstOrNull { it.model.key == focusKey }?.id
                  val from = rows.indexOfFirst { it.id == start }
                  fun step(by: Int) = if (from < 0) (if (by > 0) 0 else rows.lastIndex) else (from + by).coerceIn(0, rows.lastIndex)
                  val to = when (e.key) {
                      Key.DirectionUp -> step(-1)
                      Key.DirectionDown -> step(1)
                      Key.PageUp -> step(-pageStep(lazyMenuState, rows))
                      Key.PageDown -> step(pageStep(lazyMenuState, rows))
                      Key.MoveHome -> 0
                      Key.MoveEnd -> rows.lastIndex
                      else -> return@handle false
                  }
                  rows.getOrNull(to)?.let { marked = it.id }
                  true
              }
              val mark = current()
              LaunchedEffect(mark?.id) { mark?.let { androidx.compose.runtime.withFrameNanos {}; lazyMenuState.reveal(it.index) } }
              // In niedrigen Fenstern schrumpft die Liste: sonst rollt das ganze Menü zum Suchfeld und der Listenanfang verschwindet
              val window = with(androidx.compose.ui.platform.LocalDensity.current) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }
              val listHeight = (window - MODEL_MENU_CHROME).coerceIn(MODEL_MENU_MIN_HEIGHT, MODEL_MENU_MAX_HEIGHT)
              ModelMenuViewport(lazyMenuState, MODEL_MENU, MODEL_MENU_SCROLLBAR, height = listHeight) {
                groups.forEachIndexed { gi, (title, list) ->
                    item(key = "g-$gi-$title") {
                        GroupHeader(tr(title), groupAccent(gi, b), trailing = if (title == ROUTER_GROUP && slots.isNotEmpty()) ({
                            // Kompakter Ein-/Ausschalter rechts in der Überschrift (sichtbar, sobald eine Stufe 1/2/3 vergeben ist)
                            Row(Modifier.fillMaxHeight().semantics { contentDescription = ROUTER_ACTIVATE }
                                .clickable { if (routerOn) app.setRouterEnabled(false) else { app.activateRouter(); app.setModelMenu(false); query = "" } }
                                .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (routerOn) tr("aktiv") else tr("aus"), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    color = if (routerOn) b.green else MaterialTheme.colorScheme.onSurface)
                                Spacer(Modifier.width(6.dp))
                                Box(Modifier.size(10.dp).background(if (routerOn) b.green else Color.Black).border(1.dp, b.line))
                            }
                        }) else null)
                    }
                    items(list.size, key = { idx -> "$title-${list[idx].key}" }) { idx ->
                        val m = list[idx]
                        // Klon-Modus: nur was der Klon meldet ist wählbar, der Rest steht ausgegraut und nicht klickbar da
                        val usable = m.key !in blocked
                        ModelMenuRow(m, selected = if (cloneMode != null) m.key == cloneKey else m.key == model?.key && !routerOn, isDown = m.key in down, editing = editKey == m.key,
                            favorite = m.key in favorites, mySlots = RouterSlot.entries.filter { slots[it] == m.key },
                            enabled = usable, marked = mark?.id == menuRowId(title, m),
                            onPick = { pick(m) },
                            onEdit = { editKey = if (editKey == m.key) null else m.key },
                            onFavorite = { app.toggleFavorite(m.key) }, onSlot = { s -> app.toggleRouterSlot(s, m.key) },
                            tokens = if (cloneMode == null) ({ ModelTokenBadge(app, m, tokenKey == m.key) { tokenKey = if (tokenKey == m.key) null else m.key } }) else null)
                        if (cloneMode == null && tokenKey == m.key) ModelTokenEditor(app, m)
                    }
                }
                if (models.isEmpty()) item(key = "empty") { DropdownMenuItem(text = { Text(tr("Keine Modelle erkannt")) }, onClick = { app.setModelMenu(false) }) }
                else if (groups.isEmpty()) item(key = "none") { Text(when {
                    onlyUsable && cloneMode?.loaded == false -> tr("Lade …")
                    onlyUsable && query.isBlank() -> tr("Kein wählbares Modell")
                    cloneMode == null && query.isBlank() && providerErrors[inMenu] != null -> providerErrors.getValue(inMenu!!)
                    else -> tr("Kein Modell passt zu „{0}“", query)
                },fontSize = 12.sp, color = b.muted, modifier = Modifier.padding(12.dp)) }
              }
              // unten: kompaktes Suchfeld, daneben im Klon-Modus der Filter-Schalter (Alt+W)
              Row(verticalAlignment = Alignment.CenterVertically) {
                  ModelSearchField(query, { if (it != query) marked = null; query = it }, MODEL_SEARCH, Modifier.weight(1f))
                  if (blocked.isNotEmpty()) FilterToggle(tr(CLONE_ONLY_USABLE_TIP), onlyUsable, CLONE_ONLY_USABLE) { app.toggleCloneOnlyUsable() }
              }
            }
        }
        // ↻ gehört zur LLM-Auswahl: direkt rechts daneben
        Spacer(Modifier.width(6.dp))
        IconButtonQuiet("↻", withKeys(tr("Modelle neu laden"), ShortcutOverview.RELOAD_MODELS), REFRESH_MODELS, enabled = !discovering) {
            scope.launch { app.discoverModels() }
        }
        Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
        // Rechts vier rahmenlose Menüpunkte: ⚙ Einstellungen · Wecker Zeitplan · ? Handbuch · Über – Kürzel jeweils im Tooltip
        val schedules by app.schedules.list.collectAsState()
        val active = schedules.count { it.enabled }
        val keys by app.shortcuts.state.collectAsState()
        fun hint(label: String, a: ShortcutAction): String = withKeys(label, keys.bindings[a])
        val settingsOpen by app.settings.collectAsState()
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.semantics { contentDescription = TOP_MENU }) {
            IconButtonQuiet(Icons.Filled.Settings, hint(tr("Einstellungen"), ShortcutAction.SETTINGS), SETTINGS_BUTTON) {
                if (settingsOpen != null) app.closeSettings() else { app.closeHelp(); app.openSettings() }
            }
            IconButtonQuiet(Icons.Filled.Alarm, hint(tr("Zeitplan"), ShortcutAction.SCHEDULE) + (if (active > 0) " · " + tr("{0} aktiv", active) else ""),
                SCHEDULE_BUTTON) { app.closeHelp(); app.openSettings(Claudia.SettingsPage.COMMANDS) }
            // „?“ öffnet wie F1 direkt das Handbuch
            IconButtonQuiet("?", hint(tr("Handbuch"), ShortcutAction.HELP), HELP_BUTTON) { app.openHelp(handbook = true) }
            TextButtonQuiet(tr("Über"), hint(tr("Über"), ShortcutAction.ABOUT), ABOUT_BUTTON) { app.openAbout() }
        }
        val about by app.about.collectAsState()
        if (about) AboutDialog(app) { app.closeAbout() }
    }
}

/**
 * Listenteil eines Modell-Menüs (Kopfzeile und Klon-Admin): feste Größe, nur sichtbare Zeilen werden gemessen, eigene
 * Bildlaufleiste. Ein Dropdown misst seinen Inhalt intrinsisch – bei hunderten Zeilen sprengt das die Constraints von
 * Compose; deshalb liegt die Liste hinter [NoIntrinsics].
 */
@Composable
fun ModelMenuViewport(state: androidx.compose.foundation.lazy.LazyListState, desc: String, scrollbarDesc: String, modifier: Modifier = Modifier,
                      width: androidx.compose.ui.unit.Dp = MODEL_MENU_MAX_WIDTH, height: androidx.compose.ui.unit.Dp = MODEL_MENU_MAX_HEIGHT,
                      content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    NoIntrinsics(Modifier.width(width).height(height).then(modifier)) {
        androidx.compose.foundation.lazy.LazyColumn(state = state, modifier = Modifier.width(width).heightIn(max = height).padding(end = 10.dp)
            .semantics { contentDescription = desc }, content = content)
        Box(Modifier.fillMaxSize()) {
            // Die Scrollbar kann keine intrinsische Messung (unendliche Höhe) → abschirmen
            NoIntrinsics(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
                androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(state),
                    Modifier.fillMaxHeight().padding(vertical = 4.dp).semantics { contentDescription = scrollbarDesc }, style = bauhausScrollbarStyle())
            }
        }
    }
}

/** Deckkraft nicht wählbarer Einträge (Klon-Modus). */
const val MODEL_DISABLED_ALPHA = 0.35f
const val CLONE_ONLY_USABLE = "Filter: Nur wählbare"

const val CLONE_ONLY_USABLE_TIP = "Nur wählbare Modelle anzeigen (Alt+W)"

/** Alt+Buchstabe (ohne weitere Modifikatoren); auch das zugehörige Zeichen-Ereignis wird verbraucht, damit nichts ins Suchfeld gerät. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun altKey(e: androidx.compose.ui.input.key.KeyEvent, key: Key, char: Char, action: () -> Unit): Boolean {
    if (!e.isAltPressed || e.isCtrlPressed || e.isMetaPressed || e.isShiftPressed) return false
    if (e.key != key && e.utf16CodePoint != char.code) return false
    if (e.type == KeyEventType.KeyDown && e.key == key) action()
    return true
}

const val MODEL_FIELD_TIP = "Modell-Auswahl (Alt+M)"
/** Kennung der per Tastatur markierten Zeile (Tests/Screenreader); Suffix = Modell-Schlüssel. */
const val MODEL_MARKED = "Markiert "

/** Tasten des offenen Modell-Menüs; die Auswertung setzt der Menü-Inhalt, der die Zeilen kennt. */
private class ModelMenuKeys { var handle: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { false } }

/** Wählbare Zeile des Menüs; [index] = Position in der Liste einschließlich der Überschriften. */
private class MenuRow(val id: String, val model: LlmModel, val index: Int)

private fun menuRowId(group: String, m: LlmModel) = "$group-${m.key}"

private fun menuRows(groups: List<Pair<String, List<LlmModel>>>, blocked: Set<String>): List<MenuRow> {
    var index = 0
    return groups.flatMap { (title, list) ->
        index++                                                              // Überschrift
        list.mapNotNull { m -> val at = index++; if (m.key in blocked) null else MenuRow(menuRowId(title, m), m, at) }
    }
}

/** Seitensprung: ganz sichtbare wählbare Zeilen, eine bleibt als Anschluss stehen. */
private fun pageStep(state: androidx.compose.foundation.lazy.LazyListState, rows: List<MenuRow>): Int {
    val info = state.layoutInfo
    val selectable = rows.mapTo(HashSet()) { it.index }
    val visible = info.visibleItemsInfo.count { it.index in selectable && it.offset >= info.viewportStartOffset && it.offset + it.size <= info.viewportEndOffset }
    return (visible - 1).coerceAtLeast(1)
}

/** Nur so weit scrollen, dass die Zeile [index] ganz sichtbar ist; nach oben mit dem Eintrag davor (ggf. die Überschrift). */
private suspend fun androidx.compose.foundation.lazy.LazyListState.reveal(index: Int) {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.index == index }
    if (item != null && item.offset >= info.viewportStartOffset && item.offset + item.size <= info.viewportEndOffset) return
    val above = if (item != null) item.offset < info.viewportStartOffset else index < firstVisibleItemIndex
    if (above) scrollToItem((index - 1).coerceAtLeast(0))
    else {
        scrollToItem(index)
        // an die Unterkante schieben; am Listenende steht die Zeile schon dort (scrollToItem wird begrenzt)
        val now = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return
        scrollBy((now.offset + now.size - layoutInfo.viewportEndOffset).toFloat())
    }
}

/** Farbe des Filter-Symbols: eingeschaltet Vordergrundfarbe, ausgeschaltet ausgegraut. */
fun filterTint(b: Bauhaus, on: Boolean): Color = if (on) b.ink else b.muted.copy(alpha = FILTER_OFF_ALPHA)
const val FILTER_OFF_ALPHA = 0.5f

/** Rahmenloser Augen-Schalter (so groß wie die Werkzeug-Knöpfe) ohne Farbfläche; der Zustand steckt nur in [filterTint]. */
@Composable
private fun FilterToggle(tooltip: String, on: Boolean, desc: String, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    Box(Modifier.padding(end = 8.dp)) {
        Tip(tooltip) {
            Box(Modifier.size(ICON_BUTTON_SIZE)
                .semantics { contentDescription = desc; selected = on; role = androidx.compose.ui.semantics.Role.Button }.clickable(onClick = onClick),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Visibility, contentDescription = null, tint = filterTint(b, on), modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** Kurzer Tooltip-Text je Router-Stufe an den Badges `[1]`/`[2]`/`[3]`. */
fun slotTip(s: RouterSlot): String = when (s) { RouterSlot.GENERAL -> "1 = Alltag"; RouterSlot.CODING -> "2 = Coding"; RouterSlot.ESCALATION -> "3 = Eskalation" }

/**
 * Ein Eintrag der Modell-Liste. Kurzer Klick wählt das Modell ([onPick]); langes Drücken ([MODEL_LONG_PRESS_MS]) oder
 * Rechtsklick öffnet direkt an der Zeile die Lesezeichen-Schalter ★ · [1] · [2] · [3] ([onEdit]). Unmarkierte Modelle
 * sehen im Normalzustand aus wie bisher; vergebene Stufen und Sterne bleiben dezent sichtbar.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ModelMenuRow(m: LlmModel, selected: Boolean, isDown: Boolean, editing: Boolean, favorite: Boolean, mySlots: List<RouterSlot>,
                         enabled: Boolean = true, marked: Boolean = false, onPick: () -> Unit, onEdit: () -> Unit, onFavorite: () -> Unit, onSlot: (RouterSlot) -> Unit,
                         /** v0.9.36: Token-Zähler am Ende der Zeile (null = keiner, z. B. im Klon-Modus). */
                         tokens: (@Composable () -> Unit)? = null) {
    val b = LocalBauhaus.current
    val base = androidx.compose.ui.platform.LocalViewConfiguration.current
    val slow = remember(base) { object : androidx.compose.ui.platform.ViewConfiguration by base { override val longPressTimeoutMillis = MODEL_LONG_PRESS_MS } }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides slow) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(when { marked -> b.ink.copy(alpha = 0.10f); editing -> b.blue.copy(alpha = 0.06f); else -> Color.Transparent })
            .then(if (marked) Modifier.semantics { contentDescription = MODEL_MARKED + m.key } else Modifier)
            .onClick(matcher = androidx.compose.foundation.PointerMatcher.mouse(androidx.compose.ui.input.pointer.PointerButton.Secondary), onClick = onEdit)
            // nicht wählbar: kein Klick und keine Hervorhebung; die Lesezeichen bleiben per langem Druck erreichbar
            .then(if (enabled) Modifier.combinedClickable(onClick = onPick, onLongClick = onEdit)
                  else Modifier.combinedClickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = {}, onLongClick = onEdit))
            .padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 4.dp).alpha(if (enabled) 1f else MODEL_DISABLED_ALPHA)
                .semantics { contentDescription = MODEL_ITEM + m.key; if (!enabled) disabled() }) {
                Text(if (isDown) "★ ${m.id}" else m.id, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isDown) b.muted else Color.Unspecified, softWrap = true, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp))
                ModelInfoRow(m)
            }
            if (editing) {
                Row(Modifier.padding(start = 6.dp).semantics { contentDescription = MODEL_BOOKMARKS + m.key },
                    horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Tip(if (favorite) tr("Favorit entfernen") else tr("Als Favorit markieren")) {
                        Text(if (favorite) "★" else "☆", fontSize = 16.sp, color = if (favorite) b.yellow else b.muted,
                            modifier = Modifier.semantics { contentDescription = MODEL_FAVORITE + m.key; this.selected = favorite }
                                .clickable(onClick = onFavorite).padding(horizontal = 4.dp, vertical = 2.dp))
                    }
                    RouterSlot.entries.forEach { s -> SlotBadge(s, s in mySlots, Modifier.semantics { contentDescription = MODEL_SLOT + "${s.ordinal + 1} " + m.key }) { onSlot(s) } }
                }
            } else if (favorite || mySlots.isNotEmpty()) {
                // vergebene Lesezeichen dezent auch im Normalzustand
                Row(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (favorite) Text("★", fontSize = 12.sp, color = b.yellow.copy(alpha = 0.8f))
                    mySlots.forEach { s -> SlotBadge(s, true, Modifier.alpha(0.7f), small = true, onClick = null) }
                }
            }
            tokens?.invoke()
        }
    }
}

/** Kleines quadratisches Bauhaus-Badge `1`/`2`/`3` einer Router-Stufe; gefüllt = diesem Modell zugewiesen. */
@Composable
private fun SlotBadge(s: RouterSlot, on: Boolean, modifier: Modifier = Modifier, small: Boolean = false, onClick: (() -> Unit)?) {
    val b = LocalBauhaus.current
    val accent = when (s) { RouterSlot.GENERAL -> b.blue; RouterSlot.CODING -> b.red; RouterSlot.ESCALATION -> b.yellow }
    val size = if (small) 16.dp else 20.dp
    val box: @Composable () -> Unit = {
        Box(modifier.size(size).background(if (on) accent else Color.Transparent).border(1.dp, if (on) accent else b.muted, Square)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier), contentAlignment = Alignment.Center) {
            Text("${s.ordinal + 1}", fontSize = if (small) 10.sp else 11.sp, fontWeight = FontWeight.Bold,
                color = if (on) (if (s == RouterSlot.ESCALATION) Color.Black else Color.White) else b.muted)
        }
    }
    if (onClick != null) Tip(tr(slotTip(s))) { box() } else box()
}

/** Zweite Zeile eines Modell-Eintrags: Anbieter · Zugang, „ohne Werkzeuge“ und alle Kennzeichen – umbrechend statt abgeschnitten. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModelInfoRow(m: LlmModel) {
    val b = LocalBauhaus.current
    androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(modelInfoLine(m), fontSize = 11.sp, color = b.muted, modifier = Modifier.align(Alignment.CenterVertically))
        if (!m.tools) Text(tr("  ohne Werkzeuge"), fontSize = 11.sp, color = b.red, modifier = Modifier.align(Alignment.CenterVertically))
        m.badges.forEach { badge -> Badge(badge) }
    }
}

/** Modell passt zur Suche (ID oder Anbieter, auch übersetzt; mehrere Wörter = alle müssen passen). */
fun modelMatches(id: String, provider: String, query: String): Boolean {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val hay = (id + " " + provider + " " + tr(provider)).lowercase()
    return words.all { it in hay }
}

/** Modelle nach Suchtext filtern (für das Menü oben). */
fun filterModels(models: List<LlmModel>, query: String): List<LlmModel> = models.filter { modelMatches(it.id, it.provider.label, query) }


/**
 * Kompaktes 40-dp-Suchfeld am unteren Rand eines Modell-Menüs: „Modell oder Anbieter suchen …“ und × zum Leeren.
 * Fokussiert sich beim Öffnen, damit man gleich tippen kann.
 */
@Composable
fun ModelSearchField(query: String, onChange: (String) -> Unit, desc: String, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(60); runCatching { focus.requestFocus() } }
    Row(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).height(MODEL_SEARCH_HEIGHT).border(1.dp, b.line, CALM_SHAPE)
        .semantics { contentDescription = MODEL_SEARCH_BOX + desc }, verticalAlignment = Alignment.CenterVertically) {
        Text("⌕", fontSize = 14.sp, color = b.muted, modifier = Modifier.padding(start = 8.dp, end = 4.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            androidx.compose.foundation.text.BasicTextField(query, onChange, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.onSurface),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = desc })
            if (query.isEmpty()) Text(tr(MODEL_SEARCH_HINT), fontSize = 13.sp, color = b.muted)
        }
        if (query.isNotEmpty()) Text("×", fontSize = 16.sp, color = b.muted, modifier = Modifier.clickable { onChange("") }
            .semantics { contentDescription = MODEL_SEARCH_CLEAR + desc }.padding(horizontal = 10.dp))
    }
}
val MODEL_SEARCH_HEIGHT = 40.dp
const val MODEL_SEARCH_HINT = "Modell oder Anbieter suchen …"
const val MODEL_SEARCH_BOX = "Suchleiste: "
const val MODEL_SEARCH_CLEAR = "Suche leeren: "
const val MODEL_SEARCH = "Modelle suchen"
const val SCHEDULE_BUTTON = "Zeitplan öffnen"

/** Kennungen der Kopfleiste (Tests, Barrierefreiheit). */
const val TOP_BAR = "Kopfleiste"
const val MODEL_FIELD = "Modell-Auswahl"
const val PROVIDER_FIELD = "Anbieter-Auswahl"
const val PROVIDER_ITEM = "Anbieter-Eintrag "
/** Wert der Anbieter-Auswahl für „alle gemeinsam“ (kein gültiger Anbietername). */
const val ALL_PROVIDERS = "*"
const val ALL_PROVIDERS_DESC = "ALLE"
const val PROVIDER_MENU_SCROLLBAR = "Bildlaufleiste Anbieter"
/** Höhe rund um die Anbieter-Liste: Randabstände und Innenränder des Menüs. */
private val PROVIDER_MENU_CHROME = 128.dp
private val PROVIDER_MENU_MIN_HEIGHT = 96.dp
const val PROVIDER_FIELD_TIP = "Anbieter wählen – das Modell-Menü zeigt dann nur dessen Modelle"
val PROVIDER_FIELD_MIN = 150.dp
val PROVIDER_FIELD_MAX = 220.dp

/** Statuspunkt eines Anbieters: grün = einsatzbereit, rot = Abruf fehlgeschlagen, grau = alle Modelle nicht erreichbar. */
@Composable
private fun ProviderDot(ready: ProviderPicker.Ready?) {
    val b = LocalBauhaus.current
    Box(Modifier.size(10.dp).background(when (ready) {
        ProviderPicker.Ready.READY -> b.green
        ProviderPicker.Ready.ERROR -> b.red
        else -> b.muted
    }))
}
const val MODEL_ITEM = "Modell-Eintrag "
const val TOP_BAR_ACCENT = "Kopfleisten-Akzentlinie"
val TOP_BAR_LINE = 2.dp
const val REFRESH_MODELS = "Modelle neu suchen"
val MODEL_FIELD_MIN = 340.dp
val MODEL_FIELD_MAX = 500.dp
val MODEL_MENU_MIN_WIDTH = 520.dp
val MODEL_MENU_MAX_WIDTH = 760.dp

/** Ruhige Hover-Fläche der Icon-Knöpfe (etwas kräftiger als [calmFill]). */
@Composable
fun hoverFill(): Color = androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurface, 0.10f)
val ICON_BUTTON_SIZE = 38.dp
const val ICON_HOVERED = "hervorgehoben"

/** Quadratischer Icon-Knopf der Kopfleiste (38 dp, ohne Rahmen, Hover-Highlight) – nur Zeichen, Bedeutung im Tooltip. */
@Composable
internal fun IconButtonQuiet(glyph: String,tooltip: String, desc: String, enabled: Boolean = true, onClick: () -> Unit) =
    HoverButton(tooltip, desc, Modifier.size(ICON_BUTTON_SIZE), enabled, onClick) { a ->
        Text(glyph, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = a))
    }

/** Einfarbiges Material-Icon als randloser Kopfleisten-Knopf (z. B. Wecker für den Zeitplan). */
@Composable
private fun IconButtonQuiet(icon: androidx.compose.ui.graphics.vector.ImageVector, tooltip: String, desc: String, onClick: () -> Unit) =
    HoverButton(tooltip, desc, Modifier.size(ICON_BUTTON_SIZE), true, onClick) { a ->
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = a), modifier = Modifier.size(20.dp))
    }

/** Text-Knopf der Kopfleiste ohne Rahmen (z. B. „Über“): Klickfläche wie ein Material-Knopf (≥ 58 × 40 dp), Hover-Highlight. */
@Composable
private fun TextButtonQuiet(text: String, tooltip: String, desc: String, onClick: () -> Unit) =
    HoverButton(tooltip, desc, Modifier.heightIn(min = TEXT_BUTTON_MIN_HEIGHT).widthIn(min = TEXT_BUTTON_MIN_WIDTH), true, onClick, showTip = tooltip != text) { a ->
        Text(text, fontSize = 13.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurface.copy(alpha = a), modifier = Modifier.padding(horizontal = 12.dp))
    }

/** Gemeinsame Grundlage: keine Kontur, keine Grundfläche, nur beim Überfahren ein ruhiges Highlight. */
@Composable
private fun HoverButton(tooltip: String, desc: String, size: Modifier, enabled: Boolean, onClick: () -> Unit, showTip: Boolean = true,
                        content: @Composable (alpha: Float) -> Unit) {
    Tip(tooltip, show = showTip) {
        val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val hovered by hover.collectIsHoveredAsState()
        Box(size.clip(CALM_SHAPE)
            .background(if (hovered && enabled) hoverFill() else Color.Transparent, CALM_SHAPE)
            .hoverable(hover, enabled)
            .clickable(interactionSource = hover, indication = null, enabled = enabled, onClick = onClick)
            .semantics { contentDescription = desc; role = androidx.compose.ui.semantics.Role.Button; if (!enabled) disabled(); if (hovered && enabled) stateDescription = ICON_HOVERED },
            contentAlignment = Alignment.Center) { content(if (enabled) 1f else 0.4f) }
    }
}
val TEXT_BUTTON_MIN_HEIGHT = 40.dp
val TEXT_BUTTON_MIN_WIDTH = 58.dp


/** Anbieter · Zugang (lokal / CLI / anonym / mit Key / kostenpflichtig). */
fun modelInfoLine(m: LlmModel): String = listOf(tr(m.provider.label), when {
    m.local -> tr("lokal"); m.cli -> tr("CLI"); m.anonymous -> tr("anonym"); !m.free -> tr("kostenpflichtig"); else -> tr("mit Key")
}).joinToString(" · ")

private fun app_version() = app.claudia.AppVersion.NAME

/** So weit sitzt der Startbildschirm über der Mitte (etwa zwei Zeilen) – unten bleibt mehr vom Hintergrundbild frei. */
val START_LIFT = 40.dp

/** Mittig, aber um [lift] Pixel nach oben gerückt; in niedrigen Kacheln nie über den oberen Rand hinaus. */
internal fun raisedCenter(lift: Int) = Alignment { size, space, _ ->
    androidx.compose.ui.unit.IntOffset((space.width - size.width) / 2, ((space.height - size.height) / 2 - lift).coerceAtLeast(0))
}

/** Kennung und Unterzeile des Banners im leeren Gespräch. */
const val CHAT_BANNER = "CLAUDiA-Banner"
const val CHAT_SUBLINE = "Persönliche KI-Coding- & System-Schwester – frag etwas zum Arbeitsordner (Strg+Enter sendet)."

/**
 * Gruppen der Modell-Leiste nach Fähigkeit & Verfügbarkeit: lokal → kostenlos mit Key (Tools & Coding) → anonym ohne
 * Anmeldung → weitere kostenlose → kostenpflichtig. Innerhalb nach [LlmModel.sortByCapability].
 */
fun ModelGroups(models: List<LlmModel>, down: Set<String> = emptySet(), excluded: Set<String> = emptySet(), first: String? = null,
                slots: Map<RouterSlot, String> = emptyMap(), favorites: Set<String> = emptySet()): List<Pair<String, List<LlmModel>>> {
    // Ausgeschlossene Modelle (Einstellungen → Anbieter) erscheinen gar nicht – auch nicht unter „nicht erreichbar“
    val models = app.claudia.llm.ExcludedModels.filter(models, excluded)
    // Lesezeichen ganz oben: belegte Router-Stufen 1 → 2 → 3, danach Favoriten ★ – jeweils nur einmal, nicht noch einmal weiter unten
    val reachable = models.filter { it.key !in down }
    val routed = RouterSlot.entries.mapNotNull { s -> slots[s]?.let { k -> reachable.firstOrNull { it.key == k } } }.distinctBy { it.key }
    val starred = LlmModel.sortByCapability(reachable.filter { it.key in favorites && routed.none { r -> r.key == it.key } })
    val pinned = (routed + starred).map { it.key }.toSet()
    val top = listOf(ROUTER_GROUP to routed, FAVORITES_GROUP to starred).filter { it.second.isNotEmpty() }
    return top + modelTierGroups(models.filter { it.key !in pinned }, down, first)
}

private fun modelTierGroups(models: List<LlmModel>, down: Set<String>, first: String?): List<Pair<String, List<LlmModel>>> {
    val sorted = LlmModel.sortByCapability(models.filter { it.key !in down })
    // CLI-Programme: je Programm eine eigene Gruppe unter seinem Namen aus cli_backends.txt (z. B. „CLAUDE CLI (ABO)“)
    return app.claudia.llm.Tier.values().flatMap { t ->
        val ms = sorted.filter { it.tier == t }.let { l ->
            // Kostenpflichtig (oft 400+ OpenRouter-Modelle): aktives/zuletzt genutztes, angepinnte und Top-Modelle zuerst, dann A–Z
            if (t != app.claudia.llm.Tier.PAID) l else l.sortedWith(compareByDescending<LlmModel> { it.key == first }.thenByDescending { it.preferred }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.id })
        }
        if (t == app.claudia.llm.Tier.CLI) ms.groupBy { it.provider.label }.map { (label, list) -> label.uppercase() to list } else listOf(t.title to ms)
    }.filter { it.second.isNotEmpty() } +
        // ≥ 3 Fehlversuche: ausgelistet ganz unten (bei Wiedererreichbarkeit automatisch zurück)
        listOf(UNREACHABLE_GROUP to LlmModel.sortByCapability(models.filter { it.key in down })).filter { it.second.isNotEmpty() }
}

/**
 * Farbe des Bauhaus-Balkens der [index]-ten Modellgruppe – unabhängig vom Gruppennamen zyklisch aus den Farben der aktiven
 * Palette (Primär/Rot → Sekundär/Blau → Tertiär/Gelb → …), sodass benachbarte Blöcke immer verschieden gefärbt sind.
 */
fun groupAccent(index: Int, b: Bauhaus): androidx.compose.ui.graphics.Color = listOf(b.red, b.blue, b.yellow)[Math.floorMod(index, 3)]

/** Gruppen-Überschrift im Modell-Dropdown: dezent hinterlegter Farbstreifen über die volle Breite + kräftiger Balken links. */
@Composable
fun GroupHeader(title: String, color: androidx.compose.ui.graphics.Color, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp).height(IntrinsicSize.Min).background(color.copy(alpha = 0.16f))
        .semantics { contentDescription = "$MODEL_GROUP_HEADER $title" }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(color))
        Spacer(Modifier.width(10.dp))
        Text(title, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, color = LocalBauhaus.current.ink,
            modifier = Modifier.padding(vertical = 6.dp).weight(1f))
        trailing?.invoke()
    }
}

/** Kennung der Gruppen-Überschriften im Modell-Dropdown (Tests). */
const val MODEL_GROUP_HEADER = "Modellgruppe"

/** Titel der Gruppe ausgelisteter Modelle. */
const val UNREACHABLE_GROUP = "NICHT ERREICHBAR (★)"

/** Titel der Lesezeichen-Gruppen ganz oben im Modell-Dropdown. */
const val ROUTER_GROUP = "LOKAL-ROUTER · STUFEN"
const val FAVORITES_GROUP = "FAVORITEN ★"
/** Kennungen der Lesezeichen-Schalter an einer Modell-Zeile (Tests/Screenreader); Suffix = Modell-Schlüssel. */
const val MODEL_BOOKMARKS = "Lesezeichen "
const val MODEL_FAVORITE = "Favorit umschalten "
const val MODEL_SLOT = "Router-Stufe "
const val ROUTER_ACTIVATE = "Lokal-Router aktivieren"
/** Haltedauer bis zum Öffnen der Lesezeichen-Schalter an einer Modell-Zeile. */
const val MODEL_LONG_PRESS_MS = 800L

/** Herkunft eines Keys lesbar (Umgebung/Shell/Konfiguration). */
fun sourceLabel(src: String): String = when {
    src.startsWith("Umgebung ") -> tr("Umgebung {0}", src.removePrefix("Umgebung "))
    src.startsWith("Shell ") -> tr("Shell {0}", src.removePrefix("Shell "))
    else -> tr(src)
}

/** Kleines Kennzeichen (Tools, Coding, Reasoning, Vision, Kontext) im Modell-Dropdown. */
@Composable
private fun Badge(text: String) {
    val b = LocalBauhaus.current
    val c = if (text.startsWith("★")) b.red else when (text) { "Tools" -> b.green; "Coding" -> b.blue; "Reasoning" -> b.red; "Vision" -> b.yellow; else -> b.muted }
    Spacer(Modifier.width(6.dp))
    Text(text, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = c, maxLines = 1, softWrap = false,
        modifier = Modifier.border(1.dp, c, Square).padding(horizontal = 4.dp, vertical = 1.dp))
}

// ------------------------------------------------------------------ Chat

/** Kompakte Live-Zeile über der Eingabe, solange eine Antwort läuft: aktueller Schritt (`▸ Lese …`, `▸ Führe aus …`). */
@Composable
private fun ActivityTicker(tab: ChatSession) {
    val b = LocalBauhaus.current
    val busy by tab.busy.collectAsState()
    val act by tab.activity.collectAsState()
    val text = act ?: return
    if (!busy) return
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 6.dp).semantics { contentDescription = ACTIVITY_TICKER }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(6.dp).background(b.accent)); Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
const val ACTIVITY_TICKER = "Aktivität"

const val CHAT_INPUT = "Chat-Eingabe"
/** Deckender Eingabebereich am unteren Rand der Gesprächskarte (Tests). */
const val INPUT_AREA = "Eingabebereich"
const val INPUT_SCROLLBAR = "Bildlaufleiste Eingabe"
/** Höhe des einzeiligen Eingabebereichs (Trennlinie + Feld + Rand): so viel Verlauf bleibt unten frei. */
val INPUT_BASE_HEIGHT = 62.dp
/** Größter Anteil der Verlaufsfläche, den der Eingabebereich überdecken darf. */
const val INPUT_MAX_FRACTION = 0.8f
const val INPUT_HINT = "Aufgabe für CLAUDiA … (Strg+Enter sendet)"
/** Kurzer Platzhalter für schmale Kacheln bzw. wenn der lange nicht in eine Zeile passt (v0.9.39). */
const val INPUT_HINT_SHORT = "Aufgabe für CLAUDiA …"
const val CHANNEL_INPUT_HINT = "Nachricht in den {0}-Raum … (Strg+Enter sendet)"
const val CHANNEL_INPUT_HINT_SHORT = "Nachricht an {0} …"
/** Kanäle ohne „Raum“. */
const val CHANNEL_INPUT_HINT_DIRECT = "Nachricht an {0} … (Strg+Enter sendet)"
/** Kacheln unter dieser Breite bekommen den kurzen Platzhalter und Senden/Stopp als Symbol (v0.9.39). */
val NARROW_PANE = 360.dp
const val SEND_ICON = "Senden (Symbol)"
const val STOP_ICON = "Stopp (Symbol)"

/**
 * Gesprächsansicht eines Tabs. Einzelansicht: der angezeigte Tab mit Tab-Leiste im Kopf. Multi-Tab-Bühne (v0.9.35,
 * [MultiPaneStage]): je Kachel ein fester [tab] mit eigenem Kachel-Kopf ([header]) – Verlauf, Status und Eingabe lesen
 * direkt diesen Tab, damit alle sichtbaren Tabs gleichzeitig live weiterlaufen. Jede Bedienung in einer Kachel (Klick,
 * Eingabe, Senden) macht deren Tab zum angezeigten Tab; Werkzeuge, Freigaben und Modell-Leiste folgen ihm.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ChatPane(app: Claudia, modifier: Modifier, tab: ChatSession = remember { app.activeTab.value },
                      header: (@Composable RowScope.() -> Unit)? = null, highlight: Boolean = false, primary: Boolean = true,
                      /** Kachel-Nummer ab 1 (0 = Einzelansicht). */ tile: Int = 0,
                      /** Kachel um eine Position nach links schieben (nur mit [tile] > 0). */ onMoveLeft: () -> Unit = {},
                      /** Ansicht in einem Einzel-Fenster ([DetachedTabContent]). */ detached: Boolean = false) {
    val b = LocalBauhaus.current
    val events by tab.history.events.collectAsState()
    val busy by tab.busy.collectAsState()
    val editing by tab.editingSeq.collectAsState()
    val activeTab by app.activeTab.collectAsState()
    val isActive = activeTab === tab
    /** Diese Kachel bedienen → ihr Tab wird der angezeigte Tab (Modell-Leiste, Freigaben, Kürzel). */
    fun focusTab() { if (app.activeTab.value !== tab) app.selectTab(tab.id) }
    var input by remember { mutableStateOf(tab.draft) }
    LaunchedEffect(input) { tab.draft = input }
    // Column + verticalScroll statt LazyColumn: alle Nachrichten sind im SelectionContainer zusammengesetzt, damit eine
    // Maus-Auswahl über beliebig viele Nachrichten hinweg (auch über den sichtbaren Bereich hinaus) mit Strg+C kopiert werden kann
    val list = rememberScrollState()
    val chatFrom by tab.chatFrom.collectAsState()
    // Nur das aktuelle Gespräch (ab Start bzw. letztem „Neu“); der vollständige Verlauf bleibt für MCP erhalten
    // Externe Hinweise (post_claudia_review) erscheinen hier als ruhige Zeile (Details in der rechten Leiste)
    // als unveränderliches Paket gemerkt: die Nachrichtenliste ([ChatMessages]) wird nur neu aufgebaut, wenn sich wirklich
    // Nachrichten ändern – nicht bei jedem Tastendruck im Eingabefeld, nicht beim Kopier-Häkchen, nicht bei busy/Ticker
    val items = remember(events, chatFrom) { ChatItems(events.filter { it.seq >= chatFrom }) }
    val shown = items.list
    val started = shown.any { it.kind == HistoryEvent.Kind.PROMPT }
    // Mitscrollen: solange der Nutzer unten ist, folgt der Verlauf neuen Nachrichten und wachsenden Antworten. Scrollt er
    // selbst nach oben, bleibt die Ansicht stehen; ist er wieder ganz unten (Maus, Bild↓, Ende), greift das Mitscrollen erneut.
    // Nur echte Positionsänderungen zählen – wächst nur der Inhalt (maxValue), bleibt der Zustand.
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list) { androidx.compose.runtime.snapshotFlow { list.value }.collect { v -> follow = atChatBottom(v, list.maxValue) } }
    LaunchedEffect(list) {
        androidx.compose.runtime.snapshotFlow { list.maxValue }.collect { max -> if (follow && max != Int.MAX_VALUE && list.value < max) list.scrollTo(max) }
    }
    // eigene neue Nachricht → immer ans Ende und wieder mitscrollen
    val lastPrompt = shown.lastOrNull { it.kind == HistoryEvent.Kind.PROMPT }?.seq
    LaunchedEffect(lastPrompt) {
        if (lastPrompt != null) { follow = true; androidx.compose.runtime.withFrameNanos { }; if (list.maxValue != Int.MAX_VALUE) list.scrollTo(list.maxValue) }
    }
    val scroller = rememberCoroutineScope()
    val inputFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    if (isActive) TemplateInsertEffect(app) { input = it; runCatching { inputFocus.requestFocus() } }      // v0.9.34: Prompt-Vorlagen (nur die angezeigte Kachel)
    val chatFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var inputFocused by remember { mutableStateOf(false) }
    val focusTick by app.focusInput.collectAsState()
    LaunchedEffect(focusTick) { if (focusTick > 0 && app.activeTab.value === tab) runCatching { inputFocus.requestFocus() } }
    /**
     * Tastatur-Scrollen im Gesprächsverlauf: Bild↑/Bild↓ immer; ↑/↓ und Pos1/Ende, wenn der Fokus im Verlauf liegt oder
     * das Eingabefeld leer ist (sonst bewegen sie den Cursor im Text – dort Pos1/Ende mit Strg).
     */
    val stepPx = with(androidx.compose.ui.platform.LocalDensity.current) { CHAT_STEP.toPx() }
    val textManager = remember { mutableStateOf<androidx.compose.foundation.text.TextContextMenu.TextManager?>(null) }
    val copied = rememberFlash()
    val selMemory = remember { RightClickSelection() }
    // Auswahl-Beobachtung (öffentliches Gegenstück zu onSelectionChange des SelectionContainers): jede Änderung beim
    // Ziehen/Loslassen landet in selMemory; ist sie 300 ms stabil, wird sie zusätzlich als X11-PRIMARY veröffentlicht
    LaunchedEffect(Unit) {
        snapshotFlow { textManager.value?.selectedText?.text.orEmpty() }.collectLatest { s ->
            selMemory.observe(s)
            if (s.isNotEmpty()) { kotlinx.coroutines.delay(300); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Clip.publishPrimary(s) } } }
        }
    }
    val rightClicked = remember { mutableStateOf<HistoryEvent?>(null) }
    val onRightClick = remember { { e: HistoryEvent -> rightClicked.value = e } }
    // ✎ an einer eigenen Nachricht: Text ins Eingabefeld, Bearbeitungsmodus (Banner) – erst das Senden ersetzt den Verlauf
    val onEdit = remember(app, tab) { { e: HistoryEvent -> focusTab(); app.beginEdit(e.seq)?.let { input = it; runCatching { inputFocus.requestFocus() } }; Unit } }
    fun scrollKey(e: androidx.compose.ui.input.key.KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown || !started || e.isAltPressed) return false
        // Strg+C im Verlauf: markierten Text in die Zwischenablage (im Eingabefeld kopiert das Feld selbst)
        if (e.key == Key.C && e.isCtrlPressed && !inputFocused) {
            val t = textManager.value?.selectedText?.text.orEmpty()
            if (t.isEmpty()) return false
            if (copy(t)) copied.fire()
            return true
        }
        val free = !inputFocused || input.isEmpty()
        val page = (list.viewportSize * 0.85f).coerceAtLeast(120f)
        val step: (suspend () -> Unit)? = when {
            e.key == Key.PageUp -> { { list.animateScrollBy(-page) } }
            e.key == Key.PageDown -> { { list.animateScrollBy(page) } }
            e.key == Key.MoveHome && (free || e.isCtrlPressed) -> { { list.scrollTo(0) } }
            e.key == Key.MoveEnd && (free || e.isCtrlPressed) -> { { list.scrollTo(list.maxValue) } }
            // ↑/↓ ohne Animation: bei gehaltener Taste (Wiederholung) gleichmäßig statt ruckelnd abgebrochener Animationen
            e.key == Key.DirectionUp && free && !e.isCtrlPressed && !e.isShiftPressed -> { { list.scrollBy(-stepPx) } }
            e.key == Key.DirectionDown && free && !e.isCtrlPressed && !e.isShiftPressed -> { { list.scrollBy(stepPx) } }
            else -> null
        }
        step?.let { scroller.launch { it() } }
        return step != null
    }
    val attached by tab.attachments.collectAsState()
    var attachErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var dragOver by remember { mutableStateOf(false) }
    /** Frei: senden. Beschäftigt: an die Warteschlange des Tabs anhängen. */
    fun send() {
        if (input.isBlank() && attached.isEmpty()) return
        focusTab()
        if (if (tab.busy.value) app.enqueue(input, tab) else app.sendWithAttachments(input)) { input = ""; attachErrors = emptyList() }
    }
    fun addFiles(files: List<File>) { if (files.isNotEmpty()) { focusTab(); attachErrors = app.attach(files) } }
    // Feedback: „Kopiert“ in der Titelzeile (alle Kopierwege), Häkchen am Alles-kopieren-Icon
    val allCopied = rememberFlash()
    fun copyAll() { if (copy(transcript(shown))) { copied.fire(); allCopied.fire() } }

    // Dateien per Drag & Drop irgendwo aufs Gespräch ziehen → als Anhang über dem Eingabefeld
    val drop = Modifier.onExternalDrag(onDragStart = { dragOver = true }, onDragExit = { dragOver = false }) { v ->
        dragOver = false
        (v.dragData as? androidx.compose.ui.DragData.FilesList)?.let { addFiles(Attachments.filesFromDrop(it.readFiles())) }
    }
    val onePx = with(androidx.compose.ui.platform.LocalDensity.current) { 1f.toDp() }
    Column(modifier.then(drop).border(if (dragOver) 2.dp else onePx, if (dragOver) b.yellow else b.line, Square)
        .background(MaterialTheme.colorScheme.surface).backdrop()
        .onPreviewKeyEvent { scrollKey(it) }
        // Klick irgendwo in die Kachel macht ihren Tab zum angezeigten (Initial-Phase: vor Knöpfen und Textfeldern)
        .pointerInput(tab) { awaitPointerEventScope { while (true) {
            if (awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).type == PointerEventType.Press) focusTab() } } }
        .semantics { contentDescription = CHAT_PANE }) {
        // Kartenkopf wie alle Karten: 4-dp-Farbbalken links, Titel in Textfarbe, Aktionen rechts
        val fg = MaterialTheme.colorScheme.onSurface
        // Kachel: Titelleiste hebt sich von der Fläche ab; die angezeigte Kachel erkennt man an ihr und am Akzentbalken links
        val surface = MaterialTheme.colorScheme.surface
        val dark = b.paper.luminance() < 0.5f
        val barFill = if (tile == 0) Color.Transparent else androidx.compose.ui.graphics.lerp(surface, fg,
            if (dark) (if (highlight) 0.18f else 0.07f) else (if (highlight) 0.03f else 0.11f))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).then(if (tile == 0) Modifier.textPlate() else Modifier).background(barFill).semantics { contentDescription = CARD_BAR + "GESPRÄCH" }, verticalAlignment = Alignment.CenterVertically) {
          Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(if (tile == 0 || highlight) b.accent else b.line))
          Row(Modifier.weight(1f).padding(start = 6.dp, end = 6.dp, top = 0.dp, bottom = 0.dp), verticalAlignment = Alignment.CenterVertically) {
            if (header != null) header() else ChatTabsInline(app, Modifier.weight(1f))
            if (copied.on) Text("✓ " + tr(COPIED), color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 6.dp))
            // „Gesamten Chat kopieren“: dezentes Icon (Tooltip) direkt neben dem Chat-Leeren-Icon
            val keys by app.shortcuts.state.collectAsState()
            SmallIcon(if (allCopied.on) Icons.Filled.Check else Icons.Filled.ContentCopy, withKeys(tr(COPY_ALL), keys.bindings[ShortcutAction.COPY_CHAT]), fg,
                enabled = shown.isNotEmpty(), id = tr(COPY_ALL)) { copyAll() }
            SmallIcon(Icons.Filled.DeleteSweep, tr(CLEAR_CHAT) + " · " + withKeys(tr("Neuer Chat"), keys.bindings[ShortcutAction.NEW_CHAT]), fg, enabled = !busy, id = tr(CLEAR_CHAT)) { focusTab(); app.newChat() }
            val every by app.sessions.collectAsState()
            val popped by app.detached.collectAsState()
            val tabTitle by tab.title.collectAsState()
            val open = every.filterNot { it.id in popped }
            SmallIcon(Icons.Filled.Code, tr(CODE_OPEN), fg, id = CODE_OPEN_ID + tabTitle, delayMillis = WINDOW_TIP_DELAY) { app.openCodeWindow(tab.id) }
            if (detached) {
                SmallIcon(Icons.Filled.Settings, tr(TAB_PREFS_TIP), fg, id = TAB_PREFS + tabTitle) { focusTab(); app.openTabPrefs(tab.id) }
                SmallIcon(Icons.Filled.CloseFullscreen, tr(TAB_ATTACH), fg, id = TAB_ATTACH_ID + tabTitle, delayMillis = WINDOW_TIP_DELAY) { app.attachTab(tab.id) }
            } else {
                // gesperrt (sichtbar, gedimmt), solange es der einzige Tab im Hauptfenster ist
                SmallIcon(Icons.AutoMirrored.Filled.OpenInNew, tr(if (open.size > 1) TAB_DETACH else TAB_DETACH_LOCKED), fg,
                    enabled = open.size > 1, id = TAB_DETACH_ID + tabTitle, delayMillis = WINDOW_TIP_DELAY) { app.detachTab(tab.id) }
            }
            if (tile > 0) {
                SmallIcon(Icons.Filled.Settings, tr(TAB_PREFS_TIP), fg, id = TAB_PREFS + tabTitle) { focusTab(); app.openTabPrefs(tab.id) }
                Box(Modifier.semantics { contentDescription = PANE_TITLEBAR + tile + if (highlight) " aktiv" else "" })
                SmallIcon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kachel nach links verschieben"), fg, id = PANE_MOVE_LEFT + tile, onClick = onMoveLeft)
                SmallIcon(Icons.Filled.Close, if (open.size > 1) withKeys(tr("Tab schließen"), ShortcutOverview.CLOSE_TAB) else tr("Der letzte Tab bleibt offen"), fg,
                    enabled = open.size > 1, id = PANE_CLOSE + tile) { app.requestCloseTab(tab.id) }
            }
          }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(b.line.copy(alpha = 0.6f)))
        if (primary) UpdateHint(app)
        // Verlauf und Eingabebereich liegen übereinander: Der Verlauf behält seine Höhe, mehrzeiliger Text und
        // Warteschlange wachsen als deckende Fläche nach oben darüber – höchstens bis [INPUT_MAX_FRACTION] der Fläche.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val overlayMax = (maxHeight * INPUT_MAX_FRACTION).coerceAtLeast(INPUT_BASE_HEIGHT)
            val density = androidx.compose.ui.platform.LocalDensity.current
            var overlayPx by remember { mutableStateOf(0) }
            var fieldPx by remember { mutableStateOf(0) }
            var statusPx by remember { mutableStateOf(0) }
            // Zusätzlicher Platz am Ende des Verlaufs für Statuszeilen (Ticker, Warteschlange, Anhänge …), damit die letzte
            // Nachricht sichtbar bleibt. Das Wachsen des Textfelds zählt nicht: Beim Tippen bewegt sich nichts.
            val reserve by remember(density) { derivedStateOf { with(density) {
                (overlayPx - (fieldPx - FIELD_HEIGHT.roundToPx()).coerceAtLeast(0) - INPUT_BASE_HEIGHT.roundToPx()).coerceAtLeast(0).toDp()
            } } }
            Box(Modifier.fillMaxSize().padding(bottom = INPUT_BASE_HEIGHT)) {
                if (!started) {
                    // Leeres Gespräch: CLAUDiA-Banner etwas über der Mitte, darunter kurze Unterzeile und Systemmeldungen (z. B. Arbeitsordner)
                    Box(Modifier.fillMaxSize(), contentAlignment = raisedCenter(with(density) { START_LIFT.roundToPx() })) {
                        Column(Modifier.padding(16.dp).textPlate().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val bannerStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 15.sp)
                            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                            val bannerWidth = remember(bannerStyle, density) { measurer.measure(Banner.TEXT.trimEnd('\n'), bannerStyle, softWrap = false).size.width }
                            // neben dem angedockten Code ist das Gespräch schmal: lieber kein Banner als ein abgeschnittenes
                            if (tile > 0 || bannerWidth <= with(density) { (this@BoxWithConstraints.maxWidth - 48.dp).toPx() }) {
                                Text(Banner.TEXT.trimEnd('\n'), style = bannerStyle, softWrap = false, maxLines = 8, color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.semantics { contentDescription = CHAT_BANNER })
                                Spacer(Modifier.height(14.dp))
                            }
                            Text(tr(CHAT_SUBLINE), color = b.muted, fontSize = 13.sp)
                            startNotes(shown).forEach { e ->
                                Spacer(Modifier.height(4.dp))
                                Text(calmLine(e), color = if (e.kind == HistoryEvent.Kind.ERROR) b.red else b.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else Box(Modifier.fillMaxSize()) {
                    // Gewicht an der Box, nicht am SelectionContainer: der reicht es nicht weiter – die Liste nahm sonst die volle
                    // Höhe und schob die Eingabezeile aus dem Fenster (nach der ersten Nachricht kein Eingabefeld mehr)
                    // Rechtsklick: „Kopieren“ (Auswahl) mit Feedback, dazu „Ganzes Gespräch kopieren“ – erfasst auch weggescrollte Nachrichten,
                    // (Sicherheitsnetz zusätzlich zur durchgehenden Maus-Auswahl)
                    val defaultRep = androidx.compose.foundation.LocalContextMenuRepresentation.current
                    val rep = if (defaultRep is androidx.compose.foundation.DefaultContextMenuRepresentation) NonFocusingContextMenu else defaultRep
                    CompositionLocalProvider(androidx.compose.foundation.LocalContextMenuRepresentation provides rep) {
                    CopyContextMenu(onCopied = { copied.fire() }, manager = textManager, fallback = { selMemory.pinned }, extra = {
                        // „Nachricht kopieren“ nur, wenn der Rechtsklick auf einer Nachricht lag; die Textmarkierung bleibt unberührt
                        listOfNotNull(rightClicked.value?.let { m -> androidx.compose.foundation.ContextMenuItem(COPY_ONE) { if (copy(m.text)) copied.fire() } },
                            androidx.compose.foundation.ContextMenuItem(COPY_ALL) { copyAll() })
                    }) {
                        // eine durchgehende Auswahl über mehrere Nachrichten hinweg
                        // Klick in den Verlauf (auch neben den Text) holt den Tastatur-Fokus dorthin → ↑/↓/Pos1/Ende scrollen den Verlauf
                        val onCopied = remember(copied) { { copied.fire() } }
                        Box(Modifier.fillMaxSize().focusRequester(chatFocus).focusable().pointerInput(Unit) {
                            awaitPointerEventScope { while (true) { val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                if (ev.type == androidx.compose.ui.input.pointer.PointerEventType.Press) {
                                    // Initial-Phase: läuft vor Compose' eigener Auswahl-Löschung beim Rechtsklick
                                    if (ev.buttons.isSecondaryPressed) selMemory.rightPress(textManager.value?.selectedText?.text.orEmpty())
                                    else selMemory.leftPress()
                                    runCatching { chatFocus.requestFocus() }
                                } } }
                        }) { ChatMessages(items, list, onCopied, onRightClick, if (busy || tab.channel != null) null else onEdit, reserve) }
                    }
                    }
                    // gut sichtbarer, greifbarer Scrollbalken rechts an der Nachrichtenliste
                    androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(list),
                        Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp).semantics { contentDescription = CHAT_SCROLLBAR },
                        style = bauhausScrollbarStyle())
                }
            }
            // deckend und ohne Durchklicken auf den verdeckten Verlauf
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = overlayMax).onSizeChanged { overlayPx = it.height }
                .background(MaterialTheme.colorScheme.surface).backdrop().pointerInput(Unit) {}.semantics { contentDescription = INPUT_AREA }) {
                Box(Modifier.fillMaxWidth().height(2.dp).background(if (dragOver) b.yellow else b.line))
                Column(Modifier.fillMaxWidth().onSizeChanged { statusPx = it.height }.textPlate()
                    .heightIn(max = (overlayMax - INPUT_BASE_HEIGHT - FIELD_HEIGHT).coerceAtLeast(0.dp)).verticalScroll(rememberScrollState())) {
                    if (dragOver) Text(tr(DROP_HINT), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(start = 12.dp, top = 6.dp))
                    if (attached.isNotEmpty() || attachErrors.isNotEmpty()) AttachmentChips(attached, attachErrors, onRemove = { focusTab(); app.detach(it) })
                    PromptQueueBar(app, tab)
                    if (tab.channel == null) SlashSuggestions(app, input) { input = it }
                    if (editing != null) EditBanner(onCancel = { focusTab(); app.cancelEdit() })
                    TokenLimitBanner(app, tab)      // v0.9.36: Warnlimit von Tab oder Modell erreicht
                    ActivityTicker(tab)
                }
                var rowWidth by remember { mutableStateOf(0) }
                val channelLabel = ChannelType.entries.firstOrNull { it.name == tab.channel && !it.receiveOnly }?.label
                val narrow = rowWidth > 0 && rowWidth < with(androidx.compose.ui.platform.LocalDensity.current) { NARROW_PANE.roundToPx() }
                Row(Modifier.fillMaxWidth().onSizeChanged { rowWidth = it.width }.textPlate().padding(10.dp), verticalAlignment = Alignment.Bottom) {
                    // Büroklammer: Dateien/Bilder anhängen
                    Box(Modifier.height(FIELD_HEIGHT), contentAlignment = Alignment.Center) {
                        val picker = LocalFilePicker.current
                        SmallIcon(Icons.Filled.AttachFile, tr(ATTACH_BUTTON), b.muted, size = 20.dp, above = true) {
                            // das Auswahlfenster sperrt nichts: der Tab kann inzwischen geschlossen sein
                            FilePickers.attach(picker) { files ->
                                if (tab !in app.sessions.value) tr("Der zugehörige Tab ist geschlossen. Bitte abbrechen und neu wählen.") else { addFiles(files); null }
                            }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    // Hinweistext selbst gezeichnet: der M3-Platzhalter wurde in diesem Layout nicht platziert (Größe 0, unsichtbar)
                    var fieldWidth by remember { mutableStateOf(0) }
                    Box(Modifier.weight(1f).onSizeChanged { fieldWidth = it.width; fieldPx = it.height }) {
                        // startet einzeilig (40 dp) und wächst bei mehrzeiligem Text über den Verlauf nach oben, danach rollt der Text
                        val inputScroll = rememberScrollState()
                        val fieldMax = (overlayMax - INPUT_BASE_HEIGHT + FIELD_HEIGHT - with(density) { statusPx.toDp() }).coerceAtLeast(FIELD_HEIGHT)
                        CompactField(input, { input = it }, scroll = inputScroll, modifier = Modifier.fillMaxWidth().heightIn(min = FIELD_HEIGHT, max = fieldMax).focusRequester(inputFocus)
                            .onFocusChanged { inputFocused = it.isFocused; if (it.isFocused) focusTab() }.semantics { contentDescription = CHAT_INPUT }
                            .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && (it.key == Key.Enter || it.key == Key.NumPadEnter) && it.isCtrlPressed) { send(); true } else false },
                            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp), shape = Square, colors = fieldColors())
                        if (input.isEmpty()) InputPlaceholder(narrow, fieldWidth, channelLabel, Modifier.align(Alignment.CenterStart))
                        if (inputScroll.maxValue in 1 until Int.MAX_VALUE) Box(Modifier.matchParentSize()) {
                            androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(inputScroll),
                                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 4.dp, horizontal = 2.dp)
                                    .semantics { contentDescription = INPUT_SCROLLBAR },
                                style = bauhausScrollbarStyle())
                        }
                    }
                    Spacer(Modifier.width(if (narrow) 6.dp else 10.dp))
                    val sendTip = withKeys(tr("Senden"), ShortcutOverview.SEND) + " · " + tr(NEWLINE_TIP)
                    val stopTip = withKeys(tr("Stopp"), app.shortcuts.state.collectAsState().value.bindings[ShortcutAction.CANCEL])
                    val queueTip = withKeys(tr("Anhängen"), ShortcutOverview.SEND)
                    val canSend = input.isNotBlank() || attached.isNotEmpty()
                    // Kanal-Tab: während einer Antwort wird nicht angehängt, sondern sofort gesendet
                    val direct = tab.channel != null
                    if (narrow) {
                        if (busy) {
                            IconAction(Icons.Filled.Stop, stopTip, STOP_ICON, b.red) { app.stop(session = tab) }
                            Spacer(Modifier.width(6.dp))
                            if (direct) IconAction(Icons.AutoMirrored.Filled.Send, sendTip, SEND_ICON, b.blue, enabled = canSend) { send() }
                            else IconAction(Icons.AutoMirrored.Filled.PlaylistAdd, queueTip, QUEUE_ICON, b.blue, enabled = canSend) { send() }
                        } else IconAction(Icons.AutoMirrored.Filled.Send, sendTip, SEND_ICON, b.blue,
                            enabled = input.isNotBlank() || attached.isNotEmpty()) { send() }
                    } else if (busy) {
                        Tip(stopTip, show = stopTip != tr("Stopp")) { CalmButton(tr("Stopp"), b.red, Modifier.height(FIELD_HEIGHT), strong = true) { app.stop(session = tab) } }
                        Spacer(Modifier.width(8.dp))
                        if (direct) Tip(sendTip) { CalmButton(tr("Senden"), b.blue, Modifier.height(FIELD_HEIGHT), strong = true, enabled = canSend) { send() } }
                        else Tip(queueTip) { CalmButton(tr("Anhängen"), b.blue, Modifier.height(FIELD_HEIGHT).semantics { contentDescription = QUEUE_BUTTON }, strong = true, enabled = canSend) { send() } }
                    } else Tip(sendTip) { CalmButton(tr("Senden"), b.blue, Modifier.height(FIELD_HEIGHT), strong = true, enabled = input.isNotBlank() || attached.isNotEmpty()) { send() } }
                }
            }
        }
    }
}

/** Platzhalter im Eingabefeld: immer einzeilig; kurz in schmalen Kacheln oder wenn der lange Text nicht hineinpasst. */
@Composable
private fun InputPlaceholder(narrow: Boolean, fieldWidth: Int, channel: String?, modifier: Modifier) {
    val long = if (channel != null) tr(if (channel == ChannelType.MATRIX.label) CHANNEL_INPUT_HINT else CHANNEL_INPUT_HINT_DIRECT, channel) else tr(INPUT_HINT)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontSize = 14.sp)
    val side = with(androidx.compose.ui.platform.LocalDensity.current) { 11.dp.roundToPx() }
    val needed = remember(long, style, measurer) { measurer.measure(long, style, softWrap = false, maxLines = 1).size.width }
    Text(if (narrow || (fieldWidth > 0 && needed + 2 * side > fieldWidth)) if (channel != null) tr(CHANNEL_INPUT_HINT_SHORT, channel) else tr(INPUT_HINT_SHORT) else long,
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(horizontal = 11.dp))
}

/** Senden/Stopp als quadratisches Symbol in schmalen Kacheln – gleiche Kontur wie [CalmButton]. */
@Composable
private fun IconAction(icon: androidx.compose.ui.graphics.vector.ImageVector, tooltip: String, desc: String, color: Color,
                       enabled: Boolean = true, onClick: () -> Unit) {
    val c = color.copy(alpha = if (enabled) 1f else 0.4f)
    Tip(tooltip) {
        Box(Modifier.size(FIELD_HEIGHT).background(calmFill(), CALM_SHAPE).border(1.dp, c, CALM_SHAPE)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(18.dp), tint = c) }
    }
}

const val COPY_ALL = "Gesamten Chat kopieren"
const val CHAT_SCROLLBAR = "Bildlaufleiste Gespräch"
val CHAT_SCROLLBAR_WIDTH = 12.dp
/** Schrittweite von Pfeil ↑/↓ im Verlauf. */
val CHAT_STEP = 48.dp
/** Toleranz (px), ab der der Verlauf als „ganz unten“ gilt (Mitscrollen an). */
const val CHAT_FOLLOW_SLACK_PX = 24

/** Steht der Verlauf (praktisch) am Ende? Dann folgt er neuen Nachrichten. */
fun atChatBottom(value: Int, max: Int): Boolean = max == Int.MAX_VALUE || value >= max - CHAT_FOLLOW_SLACK_PX

/** Unveränderliche Nachrichten-Liste: Compose überspringt [ChatMessages], solange sie gleich bleibt. */
@androidx.compose.runtime.Immutable
data class ChatItems(val list: List<HistoryEvent>)

/**
 * Alle Nachrichten in EINEM SelectionContainer (durchgehende Maus-Auswahl). Eigene, überspringbare Komponente mit stabilen
 * Parametern: Tastendrücke im Eingabefeld, Ticker, Kopier-Häkchen & Co. setzen die (lange) Liste nicht neu zusammen.
 */
@Composable
private fun ChatMessages(items: ChatItems, list: androidx.compose.foundation.ScrollState, onCopied: () -> Unit, onRightClick: (HistoryEvent) -> Unit,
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
const val ATTACH_BUTTON = "Dateien anhängen (Text, Code, Logs, Bilder)"
const val DROP_HINT = "Dateien hier ablegen, um sie anzuhängen"
const val ATTACHMENT_REMOVE = "Anhang entfernen: "
const val UPDATE_HINT = "Update-Hinweis"
const val UPDATE_OPEN = "Release öffnen"
const val UPDATE_DISMISS = "Update-Hinweis schließen"

/** Kleine, entfernbare Vorschau-Chips über dem Eingabefeld (Bild: Miniatur, Text: Zeilenzahl). */
@Composable
private fun AttachmentChips(list: List<Attachment>, errors: List<String>, onRemove: (String) -> Unit) {
    val b = LocalBauhaus.current
    Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (list.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            list.forEach { a ->
                Row(Modifier.border(1.dp, b.line).background(MaterialTheme.colorScheme.surfaceVariant).height(IntrinsicSize.Min)
                    .semantics { contentDescription = "Anhang: ${a.name}" }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(4.dp).fillMaxHeight().background(if (a.isImage) b.blue else b.green))
                    val thumb = remember(a.path) { if (a.isImage) runCatching { org.jetbrains.skia.Image.makeFromEncoded(java.util.Base64.getDecoder().decode(a.base64)).toComposeImageBitmap() }.getOrNull() else null }
                    if (thumb != null) androidx.compose.foundation.Image(thumb, null, Modifier.padding(start = 6.dp).size(24.dp), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    else Icon(if (a.isImage) Icons.Filled.Image else Icons.Filled.Description, null, Modifier.padding(start = 6.dp).size(16.dp), tint = b.muted)
                    Text(a.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp).widthIn(max = 220.dp))
                    Text(if (a.isImage) humanSize(a.size) else tr("{0} Zeilen", Attachments.lineCount(a)) + if (a.truncated) " ✂" else "",
                        fontSize = 10.sp, color = b.muted, modifier = Modifier.padding(start = 6.dp))
                    SmallIcon(Icons.Filled.Close, tr("Anhang entfernen"), b.muted, size = 12.dp, id = ATTACHMENT_REMOVE + a.name) { onRemove(a.path) }
                }
            }
        }
        errors.forEach { Text(it, fontSize = 11.sp, color = b.red) }
    }
}

private fun humanSize(n: Long): String = when { n >= 1024 * 1024 -> "%.1f MB".format(n / 1048576.0); n >= 1024 -> "${n / 1024} KB"; else -> "$n B" }

/** Ruhiger Hinweis auf eine neuere Version (nur wenn es eine gibt) mit Direktlink zum Release. */
@Composable
private fun UpdateHint(app: Claudia) {
    val b = LocalBauhaus.current
    val u by app.update.collectAsState()
    val r = u ?: return
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).height(IntrinsicSize.Min).semantics { contentDescription = UPDATE_HINT },
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(6.dp).fillMaxHeight().background(b.yellow))
        Text(tr("Neue Version {0} verfügbar (installiert: {1})", r.version, AppVersion.NAME), fontSize = 12.sp,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp))
        TextButton(onClick = { openLink(r.url) }, contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.semantics { contentDescription = UPDATE_OPEN }) { Text(tr(UPDATE_OPEN) + " ↗", fontSize = 12.sp) }
        SmallIcon(Icons.Filled.Close, tr(UPDATE_DISMISS), b.muted, size = 14.dp) { app.dismissUpdate() }
        Spacer(Modifier.width(4.dp))
    }
}

/** Link im Browser öffnen (xdg-open, sonst AWT Desktop). */
fun openLink(url: String) {
    if (!url.startsWith("https://")) return
    Thread {
        val ok = runCatching { ProcessBuilder("xdg-open", url).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start(); true }.getOrDefault(false)
        if (!ok) runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
    }.apply { isDaemon = true }.start()
}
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
private fun EditBanner(onCancel: () -> Unit) {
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

// ------------------------------------------------------------------ Seitenleiste

@Composable
private fun SidePane(app: Claudia, pickFolder: FolderPicker, theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit,
                     modifier: Modifier) {
    val scroll = rememberScrollState()
    Column(modifier) {
        // Kopfzeile der Seitenleiste: Layout-Symbole 1 · 2 · 3 · 2×2 direkt neben dem Einklapp-Schalter (MultiPaneStage.kt)
        Row(Modifier.fillMaxWidth().padding(end = SIDE_SCROLLBAR_GAP, bottom = 6.dp), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            StageControls(app)
            Spacer(Modifier.width(10.dp))
            SideToggle(app)
        }
        // Reine Status- und Schnellzugriffsleiste: Einstellungen öffnet das Zahnrad oben in der Kopfleiste
        // Nur der Kartenbereich scrollt (mit schmaler Bauhaus-Leiste rechts); der Fuß darunter bleibt fest unten mittig
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize().padding(end = SIDE_SCROLLBAR_GAP).verticalScroll(scroll).semantics { contentDescription = SIDE_CARDS },
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // Live-Cockpit: nur Status – alle Formulare liegen im Einstellungs-Overlay
                ReviewsCard(app)
                WorkspaceCard(app, pickFolder)
                ChannelsStatusCard(app)
                McpStatusCard(app)
                ClonesStatusCard(app)
            }
            androidx.compose.foundation.VerticalScrollbar(
                androidx.compose.foundation.rememberScrollbarAdapter(scroll),
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().semantics { contentDescription = SIDE_SCROLLBAR },
                style = bauhausScrollbarStyle())
        }
        SideFooter(theme, onTheme, palette, onPalette, I18n.lang) { app.setLanguage(it) }
    }
}

/** Die eine Bildlaufleiste der App: [SCROLLBAR_WIDTH], eckig, grauer Griff ohne Spur – beim Überfahren heller. */
@Composable
fun bauhausScrollbarStyle(): androidx.compose.foundation.ScrollbarStyle {
    return androidx.compose.foundation.ScrollbarStyle(minimalHeight = 24.dp, thickness = SCROLLBAR_WIDTH, shape = Square, hoverDurationMillis = 250,
        unhoverColor = SCROLLBAR_THUMB, hoverColor = SCROLLBAR_THUMB_HOVER)
}

/** Hülle, die bei Intrinsic-Messungen 0 meldet statt den Inhalt zu fragen (für Elemente ohne Intrinsics, z. B. Scrollbars). */
@Composable
fun NoIntrinsics(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    androidx.compose.ui.layout.Layout(content, modifier, object : androidx.compose.ui.layout.MeasurePolicy {
        override fun androidx.compose.ui.layout.MeasureScope.measure(measurables: List<androidx.compose.ui.layout.Measurable>,
                                                                     constraints: androidx.compose.ui.unit.Constraints): androidx.compose.ui.layout.MeasureResult {
            val ps = measurables.map { it.measure(constraints) }
            return layout(ps.maxOfOrNull { it.width } ?: 0, ps.maxOfOrNull { it.height } ?: 0) { ps.forEach { it.place(0, 0) } }
        }
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, height: Int) = 0
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, height: Int) = 0
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, width: Int) = 0
        override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>, width: Int) = 0
    })

/** Modell-Dropdown: höchstens so hoch, Inhalt scrollt mit eigener Leiste. */
val MODEL_MENU_MAX_HEIGHT = 420.dp
val MODEL_MENU_MIN_HEIGHT = 120.dp
/** Höhe rund um die Modellliste: Ränder des Menüs und Suchfeld. */
val MODEL_MENU_CHROME = 168.dp
const val MODEL_MENU = "Modellliste"
const val MODEL_MENU_SCROLLBAR = "Bildlaufleiste Modellliste"

/** Kennungen des scrollbaren Kartenbereichs und seiner Leiste (Tests, Screenreader). */
const val SIDE_CARDS = "Karten der rechten Leiste"
const val SIDE_SCROLLBAR = "Bildlaufleiste rechte Leiste"
/** Platz zwischen Karten und Bildlaufleiste. */
val SIDE_SCROLLBAR_GAP = 8.dp

/** Breite der rechten Spalte. */
val SIDE_PANE_WIDTH = 248.dp
const val COPYLEFT = "🄯 2026 AHGH"
const val COPYLEFT_LINE = "Copyleft $COPYLEFT"
const val ABOUT_COPYLEFT = "Copyleft"

const val TRI_LINE = "Bauhaus-Linie"

val THEME_OPTIONS = listOf(
    Triple("SYSTEM", "System", androidx.compose.material.icons.Icons.Filled.Contrast),
    Triple("LIGHT", "Hell", androidx.compose.material.icons.Icons.Filled.LightMode),
    Triple("DARK", "Dunkel", androidx.compose.material.icons.Icons.Filled.DarkMode),
)

/** Abstand zwischen Design-Icons und Flaggen. */
val LANG_GAP = 18.dp

/** Flagge ohne Rahmen: Deutschland (Schwarz-Rot-Gold) bzw. Vereinigtes Königreich (vereinfacht). */
@Composable
fun Flag(l: Lang, modifier: Modifier) = androidx.compose.foundation.Canvas(modifier) {
    val w = size.width; val h = size.height
    when (l) {
        Lang.DE -> listOf(Color(0xFF000000), Color(0xFFDD0000), Color(0xFFFFCE00)).forEachIndexed { i, c ->
            drawRect(c, topLeft = androidx.compose.ui.geometry.Offset(0f, h * i / 3f), size = androidx.compose.ui.geometry.Size(w, h / 3f + 0.5f))
        }
        Lang.EN -> {
            val blue = Color(0xFF012169); val red = Color(0xFFC8102E)
            drawRect(blue)
            val o = androidx.compose.ui.geometry.Offset.Zero
            val br = androidx.compose.ui.geometry.Offset(w, h)
            val tr2 = androidx.compose.ui.geometry.Offset(w, 0f); val bl = androidx.compose.ui.geometry.Offset(0f, h)
            drawLine(Color.White, o, br, strokeWidth = h * 0.2f); drawLine(Color.White, tr2, bl, strokeWidth = h * 0.2f)
            drawLine(red, o, br, strokeWidth = h * 0.07f); drawLine(red, tr2, bl, strokeWidth = h * 0.07f)
            drawRect(Color.White, topLeft = androidx.compose.ui.geometry.Offset(w * 0.4f, 0f), size = androidx.compose.ui.geometry.Size(w * 0.2f, h))
            drawRect(Color.White, topLeft = androidx.compose.ui.geometry.Offset(0f, h * 0.35f), size = androidx.compose.ui.geometry.Size(w, h * 0.3f))
            drawRect(red, topLeft = androidx.compose.ui.geometry.Offset(w * 0.44f, 0f), size = androidx.compose.ui.geometry.Size(w * 0.12f, h))
            drawRect(red, topLeft = androidx.compose.ui.geometry.Offset(0f, h * 0.41f), size = androidx.compose.ui.geometry.Size(w, h * 0.18f))
        }
    }
}

/** Deckkraft im Fußbereich: aktive Wahl voll, inaktive abgeblasst. */
const val ACTIVE_ALPHA = 1f
const val INACTIVE_ALPHA = 0.35f

/** Fußbereich der rechten Spalte, minimalistisch und mittig: drei Design-Icons, vier Paletten-Balken, Copyleft – ohne Text, ohne Rahmen. */
@Composable
private fun SideFooter(theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit, lang: Lang = I18n.lang, onLang: (Lang) -> Unit = { I18n.lang = it }) {
    val b = LocalBauhaus.current
    val dark = b.paper.luminance() < 0.5f
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // Ruhig: Design-Icons und Flaggen ohne Rahmen – die aktive Wahl voll deckend, die übrigen abgeblasst
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            THEME_OPTIONS.forEach { (k, l, icon) ->
                val sel = theme == k
                SmallIcon(icon, tr("Design: {0}", tr(l)), MaterialTheme.colorScheme.onBackground, size = 14.dp,
                    alpha = if (sel) ACTIVE_ALPHA else INACTIVE_ALPHA, selected = sel, above = true) { onTheme(k) }
            }
            // Sprache: zwei kleine Flaggen rechts daneben, etwas abgesetzt
            Spacer(Modifier.width(LANG_GAP))
            Lang.values().forEach { l ->
                val sel = l == lang
                Tip(l.label, above = true) {
                    Box(Modifier.semantics { contentDescription = "Sprache: ${l.label}"; selected = sel }.clickable { onLang(l) }.padding(4.dp)) {
                        Flag(l, Modifier.size(width = 18.dp, height = 12.dp).alpha(if (sel) ACTIVE_ALPHA else INACTIVE_ALPHA))
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Palette.values().forEach { p ->
                val sel = p == palette
                val shown = p.applyTo(if (dark) BauhausDark else BauhausLight, dark)
                // Je Palette drei Farbstreifen; aktive voll deckend, inaktive abgeblasst, ohne Rahmen
                Tip(tr("Palette {0}", p.label), above = true) {
                    Row(Modifier.semantics { contentDescription = "Palette ${p.label}"; selected = sel }
                        .clickable { onPalette(p) }.padding(vertical = 3.dp).size(width = 36.dp, height = 8.dp)
                        .alpha(if (sel) ACTIVE_ALPHA else INACTIVE_ALPHA)) {
                        listOf(shown.red, shown.blue, shown.yellow).forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(c)) }
                    }
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(COPYLEFT, fontSize = 10.sp, color = b.muted)
    }
}

/**
 * Karte der rechten Spalte – startet eingeklappt. [alert] = wichtige Meldung/Aktion: Karte klappt automatisch auf
 * (erneut bei jeder Änderung von [alertKey], z. B. neuer Hinweis).
 */
@Composable
fun Card(title: String, color: Color, trailing: (@Composable () -> Unit)? = null, key: String = title, alert: Boolean = false, alertKey: Any? = null,
         initiallyOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    // Im Einstellungs-Overlay: großer, immer offener Abschnitt statt Karte
    if (LocalCardSection.current) { SectionBlock(title, color, trailing, key, content); return }
    // Auf-/Zuklappen je Karte ([key] bleibt stabil, auch wenn sich der Titel z. B. durch eine Anzahl ändert)
    var open by remember(key) { mutableStateOf(alert || initiallyOpen) }
    LaunchedEffect(alert, alertKey) { if (alert) open = true }
    BauhausCard(tr(key) + title.removePrefix(key), color, barKey = key, onTitleClick = { open = !open }, trailing = {
        trailing?.invoke()
        Text(if (open) "▲" else "▼", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
            modifier = Modifier.semantics { contentDescription = (if (open) tr("Einklappen: ") else tr("Ausklappen: ")) + tr(key) }
                .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { open = !open }
                .padding(start = 6.dp))
    }, content = if (open) content else null)   // Inhalt ist nie als Fläche klickbar – Aktionen nur über die Symbole in den Zeilen
}

/** true = [Card] zeichnet sich als großer Abschnitt (Einstellungs-Overlay). */
val LocalCardSection = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Abschnitt im Einstellungs-Overlay: dieselbe volle farbige Titelleiste wie im Cockpit ([BauhausCard]), Inhalt immer sichtbar. */
@Composable
fun SectionBlock(title: String, color: Color, trailing: (@Composable () -> Unit)? = null, key: String = title, content: @Composable ColumnScope.() -> Unit) {
    BauhausCard(tr(key) + title.removePrefix(key), color, Modifier.semantics { contentDescription = "$SECTION_PREFIX${tr(key)}" }, barKey = key,
        trailing = trailing?.let { t -> { t() } }, contentPadding = 16.dp, content = content)
}

/** Präfix der Barrierefreiheits-Kennung eines Abschnitts im Einstellungs-Overlay. */
const val SECTION_PREFIX = "Abschnitt: "

@Composable
private fun ReviewsCard(app: Claudia) {
    val b = LocalBauhaus.current
    val reviews by app.reviews.collectAsState()
    if (reviews.isEmpty()) return
    Card("EXTERNE HINWEISE (${reviews.size})", b.red, key = "EXTERNE HINWEISE", alert = true, alertKey = reviews.size) {
        reviews.asReversed().forEach { r ->
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 4.dp).size(8.dp).background(when (r.severity) { "critical" -> b.red; "warning" -> b.yellow; else -> b.blue }))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(SimpleDateFormat("HH:mm").format(Date(r.timeMs)), r.severity.uppercase(), r.file?.let { f -> f + (r.line?.let { ":$it" } ?: "") }).joinToString(" · "),
                        fontSize = 10.sp, color = b.muted, fontWeight = FontWeight.Bold)
                    SelectionContainer { Text(r.text, fontSize = 13.sp) }
                    Row {
                        TextButton(onClick = { app.send(tr("Externer Hinweis{0}:\n{1}\n\nBitte prüfen und ggf. umsetzen.", r.file?.let { tr(" zu {0}", it) } ?: "", r.text)) }) { Text(tr("An CLAUDiA geben"), fontSize = 12.sp) }
                        TextButton(onClick = { app.dismissReview(r) }) { Text(tr("Erledigt"), fontSize = 12.sp) }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
internal fun WorkspaceCard(app: Claudia, pickFolder: FolderPicker) {
    val ws by app.workspace.collectAsState()
    // nur der gewählte Arbeitsordner – keine Auflistung von Git-Repositories der Festplatte
    Card(WORKSPACE_CARD, LocalBauhaus.current.blue, initiallyOpen = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ws.path, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f).semantics { contentDescription = WORKSPACE_PATH })
            Spacer(Modifier.width(6.dp))
            SideIconButton(Icons.Filled.FolderOpen, withKeys(tr("Ordner wechseln …"), ShortcutOverview.OPEN_FOLDER), WORKSPACE_CHANGE) { changeWorkspace(app, pickFolder) }
        }
    }
}
const val WORKSPACE_CARD = "ARBEITSORDNER"
const val WORKSPACE_PATH = "Gewählter Arbeitsordner"
const val WORKSPACE_CHANGE = "Arbeitsordner wechseln"

/** Kennungen der Zeilen-Buttons externer MCP-Server (für Tests). */
const val MCP_EDIT = "MCP bearbeiten "
const val MCP_DELETE = "MCP löschen "
const val MCP_DELETE_CONFIRM = "MCP-Löschen bestätigen"
/** Aktiv-Schalter eines externen Servers (+ Name) bzw. des eigenen Servers. */
const val MCP_TOGGLE = "MCP aktiv "
const val MCP_SERVER_TOGGLE = "Eigener MCP-Server aktiv"

@Composable
internal fun McpServersCard(app: Claudia) {
    val b = LocalBauhaus.current
    val servers by app.mcp.servers.collectAsState()
    val scope = rememberCoroutineScope()
    var tokenFor by remember { mutableStateOf<String?>(null) }
    /** Dialog „MCP-Server“: null = zu, "" = neuer Server, sonst Name des bearbeiteten Servers. */
    var editFor by remember { mutableStateOf<String?>(null) }
    var deleteFor by remember { mutableStateOf<String?>(null) }
    val needsToken = servers.count { it.status == McpRegistry.Status.NEEDS_TOKEN }
    Card("MCP-SERVER (EXTERN)", b.yellow, trailing = {
        Text("↻", modifier = Modifier.clickable { scope.launch { app.refreshMcp() } }.padding(horizontal = 6.dp))
    }, alert = needsToken > 0, alertKey = needsToken) {
        if (servers.isEmpty()) Text(tr("Keine bekannten MCP-Server."), fontSize = 12.sp, color = b.muted)
        servers.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(when (s.status) { McpRegistry.Status.CONNECTED -> b.green; McpRegistry.Status.NEEDS_TOKEN -> b.yellow; else -> b.muted }))
                Spacer(Modifier.width(6.dp))
                Text(s.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text("  " + when (s.status) { McpRegistry.Status.CONNECTED -> tr("verbunden · {0} Werkzeuge", s.tools.size); McpRegistry.Status.NEEDS_TOKEN -> tr("Token nötig"); McpRegistry.Status.DISABLED -> tr("Aus"); McpRegistry.Status.CHECKING -> tr("prüfe …"); else -> tr("nicht erreichbar") },
                    fontSize = 12.sp, color = b.muted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(s.url, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted)
            // Jeder Eintrag gleich: Bearbeiten und – nach Bestätigung – dauerhaft Löschen
            Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val active = s.status != McpRegistry.Status.DISABLED
                Row(Modifier.semantics { contentDescription = MCP_TOGGLE + s.name; selected = active }
                    .clickable { app.setExternalMcpEnabled(s.name, !active) }.padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (active) b.green else Color.Transparent))
                    Text(tr("Aktiv"), fontSize = 12.sp)
                }
                RowButton(tr("Bearbeiten"), MCP_EDIT + s.name) { editFor = s.name }
                RowButton(tr("Löschen"), MCP_DELETE + s.name, color = b.red) { deleteFor = s.name }
            }
            if (s.status == McpRegistry.Status.NEEDS_TOKEN) Row {
                if (s.name == "meshchosei") TextButton(onClick = { if (app.mcp.importMeshchoseiToken()) scope.launch { app.mcp.refresh() } }) { Text(tr("Token aus meshchōsei übernehmen"), fontSize = 12.sp) }
                TextButton(onClick = { tokenFor = s.name }) { Text(tr("Token eingeben"), fontSize = 12.sp) }
            }
            Spacer(Modifier.height(4.dp))
        }
        OutlinedButton(onClick = { editFor = "" }, shape = Square, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
            Text(tr("+ MCP-Server (URL & Token)"), fontSize = 12.sp, maxLines = 1)
        }
    }
    deleteFor?.let { name ->
        BauhausDialog(onDismissRequest = { deleteFor = null }, shape = Square, color = b.red, title = { Text(tr("MCP-Server löschen")) },
            text = { Text(tr("MCP-Server ‚{0}‘ wirklich löschen? (Adresse und Token werden entfernt)", name)) },
            confirmButton = { DangerButton(tr("Löschen"), Modifier.semantics { contentDescription = MCP_DELETE_CONFIRM }) {
                deleteFor = null; scope.launch { app.mcp.removeServer(name) } } },
            dismissButton = { NeutralButton(tr("Abbrechen")) { deleteFor = null } })
    }
    tokenFor?.let { name ->
        var t by remember { mutableStateOf("") }
        BauhausDialog(onDismissRequest = { tokenFor = null }, shape = Square, title = { Text(tr("Token für „{0}“", name)) },
            text = { CompactField(t, { t = it }, singleLine = true, shape = Square, colors = fieldColors(), visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()) },
            confirmButton = { PrimaryButton(tr("Speichern"), enabled = t.isNotBlank()) { app.mcp.setToken(name, t); tokenFor = null; scope.launch { app.mcp.refresh() } } },
            dismissButton = { NeutralButton(tr("Abbrechen")) { tokenFor = null } })
    }
    editFor?.let { McpServerDialog(app, it) { editFor = null } }
}

/**
 * Externen MCP-Server eintragen oder ändern (Name, URL, Bearer-Token), mit „Testen“ vor dem Speichern. Beim Bearbeiten
 * bleibt ein leeres Token-Feld = bisheriges Token behalten.
 */
@Composable
private fun McpServerDialog(app: Claudia, existing: String, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val editing = existing.isNotEmpty()
    val current = app.mcp.servers.value.firstOrNull { it.name == existing }
    var name by remember { mutableStateOf(existing) }
    var url by remember { mutableStateOf(current?.url ?: "http://") }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<McpRegistry.Server?>(null) }
    val effectiveToken = token.ifBlank { if (editing) app.config.serverToken(existing) ?: "" else "" }
    val problem = app.mcp.validate(name.trim(), url.trim())
    BauhausDialog(onDismissRequest = { if (!busy) onClose() }, shape = Square,
        title = { Text(if (editing) tr("MCP-Server „{0}“ ändern", existing) else tr("MCP-Server hinzufügen")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(420.dp)) {
                CompactField(name, { name = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '-' || c == '_' }.take(32); result = null }, enabled = !editing,
                    label = { Text(tr("Name")) }, placeholder = { Text("meshchosei-android") }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth())
                CompactField(url, { url = it.trim(); result = null }, label = { Text(tr("URL")) }, placeholder = { Text("http://192.168.178.163:47913/mcp") },
                    singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth())
                CompactField(token, { token = it.trim(); result = null }, label = { Text(tr("Bearer-Token")) },
                    placeholder = { Text(if (editing && app.config.serverToken(existing) != null) tr("leer = bisheriges behalten") else tr("optional")) },
                    singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                if (name.isNotEmpty() && url.length > 7) problem?.let { Text(it, fontSize = 12.sp, color = b.red) }
                result?.let { r ->
                    Text(when (r.status) {
                        McpRegistry.Status.CONNECTED -> "✓ " + tr("verbunden · {0} Werkzeuge", r.tools.size) + (r.note?.let { " ($it)" } ?: "")
                        McpRegistry.Status.NEEDS_TOKEN -> "✕ " + tr("Token fehlt oder falsch")
                        else -> "✕ " + tr("nicht erreichbar") + (r.note?.let { " – $it" } ?: "")
                    }, fontSize = 12.sp, color = if (r.status == McpRegistry.Status.CONNECTED) b.green else b.red)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CalmButton(if (busy) tr("Teste…") else tr("Testen"), enabled = !busy && problem == null) {
                    busy = true; scope.launch { result = app.mcp.probe(name.trim(), url.trim(), effectiveToken); busy = false } }
                PrimaryButton(tr("Speichern"), enabled = !busy && problem == null) {
                    busy = true; scope.launch { app.mcp.addServer(name.trim(), url.trim(), effectiveToken); busy = false; onClose() } }
            }
        },
        dismissButton = { NeutralButton(tr("Abbrechen"), enabled = !busy) { onClose() } })
}

const val REMOTE_HOST = "IP / Host"
const val REMOTE_PORT = "Port"
const val REMOTE_SAVE = "Klon-Adresse speichern"

/** IP/Host und Port eines eingetragenen Remote-/Tunnel-Klons ändern (Token und Name bleiben). */
@Composable
internal fun EditRemoteDialog(app: Claudia, r: RemoteInstance, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    var host by remember { mutableStateOf(r.host) }
    var port by remember { mutableStateOf(r.port.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    BauhausDialog(onDismissRequest = onClose, shape = Square, title = { Text(tr("Klon „{0}“ bearbeiten", r.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(380.dp)) {
                CompactField(host, { host = it.trim(); error = null }, label = { Text(tr(REMOTE_HOST)) }, placeholder = { Text("127.0.0.1") },
                    singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth().semantics { contentDescription = REMOTE_HOST })
                CompactField(port, { v -> port = v.filter { it.isDigit() }.take(5); error = null }, label = { Text(tr(REMOTE_PORT)) },
                    placeholder = { Text("47921") }, singleLine = true, shape = Square, colors = fieldColors(),
                    modifier = Modifier.width(140.dp).semantics { contentDescription = REMOTE_PORT })
                Text(tr("Token und Name bleiben. Für lokale Tests ohne SSH-Tunnel z. B. 127.0.0.1 und den Port des Klons."), fontSize = 11.sp, color = b.muted)
                error?.let { Text(it, fontSize = 12.sp, color = b.red) }
            }
        },
        confirmButton = {
            PrimaryButton(tr("Speichern"), Modifier.semantics { contentDescription = REMOTE_SAVE }) {
                runCatching { app.editRemote(r, host, port.toIntOrNull() ?: 0) }
                    .onSuccess { onClose() }.onFailure { error = tr(it.message ?: "Fehler") }
            }
        },
        dismissButton = { NeutralButton(tr("Abbrechen")) { onClose() } })
}

/**
 * Eingehender MCP-Server dieser CLAUDiA – neutral für jedes MCP-fähige Programm (Claude Code, Codex, Cursor, eigene Skripte,
 * andere CLAUDiA-Klone): URL und Bearer-Token zum Kopieren, dazu eine allgemeine `mcpServers`-Konfiguration.
 */
@Composable
internal fun IncomingMcpCard(app: Claudia) {
    val b = LocalBauhaus.current
    var copied by remember { mutableStateOf<String?>(null) }
    val serverOn by app.mcpServerOn.collectAsState()
    val running = serverOn && app.server.running
    val token = app.config.mcpToken
    Card(INCOMING_MCP_CARD, b.red, alert = serverOn && !running) {
        if (!app.lock.active) CheckRow(tr("Eigener MCP-Server aktiv"), MCP_SERVER_TOGGLE, "", serverOn) { app.setMcpServerEnabled(!serverOn) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (running) b.green else if (serverOn) b.red else b.muted))
            Spacer(Modifier.width(6.dp))
            Text(if (running) app.server.url else if (serverOn) tr("MCP-Server aus (Port {0} belegt?)", app.server.port) else tr("Aus"), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                modifier = Modifier.weight(1f))
            if (running) SmallIcon(Icons.Filled.ContentCopy, tr("URL kopieren"), b.muted) { copy(app.server.url); copied = "URL" }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Bearer-Token: {0}", "••••" + token.takeLast(4)), fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f))
            SmallIcon(Icons.Filled.ContentCopy, tr("Token kopieren"), b.muted) { copy(token); copied = "Token" }
        }
        Text(tr("Jedes MCP-fähige Programm kann sich verbinden – z. B. Claude Code, Codex, Cursor, eigene Skripte oder andere CLAUDiA-Klone (HTTP, Header Authorization: Bearer <Token>)."),
            fontSize = 11.sp, color = b.muted)
        Text(tr("Werkzeuge: {0}", "get_claudia_status, get_claudia_history, post_claudia_review, claudia_hello, delegate_task"), fontSize = 11.sp, color = b.muted)
        Spacer(Modifier.height(6.dp))
        OutlinedButton(onClick = { copy(McpServer.mcpJson(app.server.url, token)); copied = tr("Konfiguration") }, shape = Square, enabled = running,
            modifier = Modifier.fillMaxWidth()) { Text(tr("JSON-Konfiguration kopieren"), fontSize = 12.sp, maxLines = 1) }
        copied?.let { Text(tr("{0} in die Zwischenablage kopiert.", it), fontSize = 11.sp, color = b.green) }
    }
}

/** Titel der Karte des eingehenden MCP-Servers. */
const val INCOMING_MCP_CARD = "MCP-SERVER (EINGEHEND)"

/** Modell-Erkennung: Hinweise, Anbieter des Free-LLM-Katalogs (Key-Feld, an/aus) und eigener Endpunkt. */
@Composable
internal fun ModelNotesCard(app: Claudia) {
    val b = LocalBauhaus.current
    val notes by app.llmNotes.collectAsState()
    val models by app.models.collectAsState()
    val discovering by app.discovering.collectAsState()
    val providers by app.catalog.providers.collectAsState()
    val sources by app.keySources.collectAsState()
    var keyFor by remember { mutableStateOf<String?>(null) }
    var key by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val down by app.down.collectAsState()
    val excluded by app.excluded.collectAsState()
    var expanded by remember { mutableStateOf(setOf<String>()) }
    // Gar kein LLM gefunden → Karte klappt auf (Key eintragen bzw. Hinweise lesen)
    Card("MODELL-ERKENNUNG", b.blue, alert = models.isEmpty() && !discovering) {
        notes.forEach { Text("· $it", fontSize = 12.sp) }
        if (models.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(tr("Kein Modell gefunden. Ollama oder LM Studio starten – oder unten einen kostenlosen Key eintragen."), fontSize = 12.sp, color = b.muted)
        }
        Spacer(Modifier.height(8.dp))
        HealthRow(app)
        Spacer(Modifier.height(8.dp))
        FreeLlmApiRow(app)
        Spacer(Modifier.height(8.dp))
        OnlineSourcesRow(app)
        EditLink(tr("⚙ Einrichten – Starter-Setup …")) { app.showStarter() }
        Spacer(Modifier.height(8.dp))
        Text(tr("ANBIETER"), fontSize = 10.sp, fontWeight = FontWeight.Black, color = b.muted, letterSpacing = 1.sp)
        // strikt A → Z nach Anzeigename – an/aus oder Key ändern nie die Position (lokale Quellen stehen fest darunter)
        val shown = sortProvidersAz(providers.filter { it.openAi && it.baseUrl.isNotBlank() && '{' !in it.baseUrl })
        val byProvider = providerModels(models, shown.map { it.slug })
        fun toggle(id: String) { expanded = if (id in expanded) expanded - id else expanded + id }
        shown.forEach { p ->
            val src = sources[p.slug]
            val own = byProvider.catalog[p.slug.lowercase()].orEmpty()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                // An/aus: gefülltes Quadrat = aktiv
                Box(Modifier.semantics { contentDescription = tr("Anbieter {0}", p.name); selected = p.enabled }.clickable { app.setProviderEnabled(p.slug, !p.enabled) }
                    .padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (p.enabled) (if (src != null || p.anonymous) b.green else b.muted) else Color.Transparent))
                // Schlüssel-Icon direkt hinter dem Namen: grün = Key hinterlegt, blass = keiner (anonyme Quellen ohne Key: kein Icon)
                val keySlot: (@Composable () -> Unit)? = if (p.anonymous && src == null) null else { {
                    GlyphAction(Glyph.KEY, if (src != null) tr("API-Key hinterlegt ({0}) – klicken zum Ändern", sourceLabel(src)) else tr("Kein API-Key – klicken zum Eintragen"),
                        KEY_ICON + p.slug, if (src != null) b.green else b.muted.copy(alpha = 0.55f), active = keyFor == p.slug, boxSize = 18.dp) {
                        keyFor = if (keyFor == p.slug) null else p.slug; key = ""
                    }
                } }
                ProviderHeader(p.name, p.slug, own, excluded, p.slug in expanded, Modifier.weight(1f).alpha(if (p.enabled) 1f else INACTIVE_ALPHA), keySlot) { toggle(p.slug) }
                // ruhige Icons statt Wörter: Stift = Bearbeiten, Mülleimer = Löschen (je mit Tooltip) – für jede Online-Quelle gleich
                Spacer(Modifier.width(6.dp))
                GlyphAction(Glyph.PENCIL, tr("Bearbeiten"), CUSTOM_EDIT + p.slug, if (editing == p.slug) b.ink else b.blue, active = editing == p.slug) {
                    editing = if (editing == p.slug) null else p.slug; deleting = null
                }
                Spacer(Modifier.width(2.dp))
                GlyphAction(Glyph.TRASH, tr("Löschen"), CUSTOM_DELETE + p.slug, b.red, active = deleting == p.slug) {
                    deleting = if (deleting == p.slug) null else p.slug
                }
            }
            // Rückfrage beim Löschen – eine ruhige Zeile direkt darunter
            if (deleting == p.slug) Row(Modifier.padding(start = 16.dp, top = 1.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("„{0}“ endgültig löschen?", p.name), fontSize = 11.sp, color = b.red)
                Text(tr("Ja, löschen"), fontSize = 11.sp, color = b.red, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = CUSTOM_DELETE_CONFIRM + p.slug }
                        .clickable { app.removeProviderEntry(p.slug); deleting = null; if (editing == p.slug) editing = null })
                Text("·", fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(horizontal = 4.dp))
                Text(tr("Abbrechen"), fontSize = 11.sp, color = b.muted, modifier = Modifier.clickable { deleting = null })
            }
            if (keyFor == p.slug) Column(Modifier.padding(start = 16.dp, top = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(src?.let { tr("Key aus: {0}", sourceLabel(it)) } ?: tr("Variable: {0}", (FreeCatalog.KEY_ENV[p.slug] ?: p.keyEnv.take(1)).joinToString(" / ")), fontSize = 10.sp, color = b.muted)
                p.apiKeyUrl?.let { u -> Text(tr("Key holen: {0}", u), fontSize = 10.sp, color = b.blue, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { copy(u) }) }
                CompactField(key, { key = it }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(if (p.slug == FreeCatalog.HF_SLUG) "hf_…" else "API-Key", fontSize = 12.sp) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrimaryButton(tr("Speichern"), enabled = key.isNotBlank()) { app.setProviderKey(p.slug, key); key = ""; keyFor = null }
                    if (src == "Konfiguration") DangerButton(tr("Löschen")) { app.setProviderKey(p.slug, ""); keyFor = null }
                }
            }
            if (editing == p.slug) Box(Modifier.padding(start = 16.dp)) { CustomEndpointForm(app, edit = p) { editing = null } }
            if (p.slug in expanded) {
                ModelPinRow(app, p)
                ProviderModelList(app, own, down, excluded)
            }
        }
        // Weitere Quellen ohne Katalog-Eintrag: lokale Server (Ollama, LM Studio), FreeLLMAPI-Gateway, CLI-Backends …
        byProvider.other.forEach { (prov, own) ->
            val id = "#" + prov.name
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(b.green))
                ProviderHeader(tr(prov.label), prov.name, own, excluded, id in expanded, Modifier.weight(1f)) { toggle(id) }
            }
            if (id in expanded) ProviderModelList(app, own, down, excluded)
        }
        Spacer(Modifier.height(6.dp))
        Text(if (custom) tr("▲ Eigener Endpunkt") else tr("▼ Eigener Endpunkt (URL + Key + Modell)"), fontSize = 12.sp, color = b.blue,
            modifier = Modifier.clickable { custom = !custom })
        if (custom) CustomEndpointForm(app) { custom = false }
        Spacer(Modifier.height(4.dp))
        ProviderSourcesActions(app)
        EditLink(tr("✎ Katalog-Quellen bearbeiten")) { app.openConfig(Claudia.ConfigKind.CATALOG_SOURCES) }
        EditLink(tr("✎ CLI-Backends bearbeiten (lokale Programme)")) { app.openConfig(Claudia.ConfigKind.CLI_BACKENDS) }
        CliLiveProgressRow(app)
        Spacer(Modifier.height(6.dp))
        Text(tr("Katalog: awesome-freellm-apis") + (app.catalog.updatedAt?.let { tr(" · Stand {0}", it) } ?: tr(" · eingebaut")) +
            tr(". Bearbeitbar in {0}; Keys in config.properties (nur für dich lesbar).", app.catalog.file.path.replace(System.getProperty("user.home"), "~")),
            fontSize = 10.sp, color = b.muted)
    }
}

/** CLI-Backend-Einstellung: Live-Fortschritt (`cli_live_progress`) für `claude -p` an/aus. */
@Composable
private fun CliLiveProgressRow(app: Claudia) {
    val b = LocalBauhaus.current
    var on by remember { mutableStateOf(app.cliLiveProgress) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().semantics { contentDescription = CLI_LIVE_PROGRESS_SWITCH; selected = on }
        .clickable { on = !on; app.setCliLiveProgress(on) }.padding(vertical = 3.dp)) {
        Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (on) b.green else Color.Transparent))
        Text(tr("Live-Fortschritt für claude-CLI (stream-json)"), fontSize = 12.sp)
    }
    Text(tr("An: Werkzeugschritte wie „CLI · Read App.kt“ erscheinen live in der Statusanzeige. Aus: ruhige Anzeige ohne Zwischenschritte."),
        fontSize = 10.sp, color = b.muted, modifier = Modifier.padding(start = 16.dp))
}
const val CLI_LIVE_PROGRESS_SWITCH = "Live-Fortschritt CLI"

/**
 * Einheitlich bei jedem Anbieter (aufgeklappt): „Modell-ID hinzufügen … [Hinzufügen]“ – eine oder mehrere IDs (Komma)
 * dauerhaft anpinnen; angepinnte IDs als Chips mit × zum Entfernen.
 */
@Composable
private fun ModelPinRow(app: Claudia, p: CatalogProvider) {
    val b = LocalBauhaus.current
    var id by remember(p.slug) { mutableStateOf("") }
    var msg by remember(p.slug) { mutableStateOf<String?>(null) }
    fun add() { msg = app.pinModels(p.slug, id); if (msg == null || msg == tr(app.PINNED_WITHOUT_KEY)) id = "" }
    Row(Modifier.padding(start = 16.dp, top = 2.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CompactField(id, { id = it; msg = null }, singleLine = true, shape = Square, colors = fieldColors(),
            textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
            placeholder = { Text(tr("Modell-ID hinzufügen …"), fontSize = 11.sp) },
            modifier = Modifier.weight(1f).semantics { contentDescription = MODEL_PIN_FIELD + p.slug }
                .onPreviewKeyEvent { e -> if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.Enter && id.isNotBlank()) { add(); true } else false })
        Text(tr("Hinzufügen"), fontSize = 11.sp, color = if (id.isNotBlank()) b.blue else b.muted,
            modifier = Modifier.semantics { contentDescription = MODEL_PIN_ADD + p.slug }.clickable(enabled = id.isNotBlank()) { add() }.padding(horizontal = 6.dp))
    }
    msg?.let { Text(it, fontSize = 10.sp, color = if (it == tr(app.PINNED_WITHOUT_KEY)) b.muted else b.red, modifier = Modifier.padding(start = 16.dp)) }
    if (p.pinned.isNotEmpty()) Row(Modifier.padding(start = 16.dp, top = 2.dp, bottom = 2.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        p.pinned.forEach { pid ->
            Row(Modifier.border(1.dp, b.line, Square).padding(horizontal = 5.dp, vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(pid, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                Text(" ×", fontSize = 11.sp, color = b.muted, modifier = Modifier.semantics { contentDescription = MODEL_PIN_REMOVE + p.slug + ":" + pid }
                    .clickable { app.unpinModel(p.slug, pid) })
            }
        }
    }
}
const val MODEL_PIN_FIELD = "Modell-ID hinzufügen: "
const val MODEL_PIN_ADD = "Modell-ID hinzufügen bestätigen: "
const val MODEL_PIN_REMOVE = "Modell-ID entfernen: "

/** Online-Anbieter strikt A → Z nach Anzeigename (ohne Groß-/Kleinschreibung), unabhängig von an/aus, Key oder anonym. */
fun sortProvidersAz(list: List<CatalogProvider>): List<CatalogProvider> =
    list.sortedWith(compareBy<CatalogProvider, String>(String.CASE_INSENSITIVE_ORDER) { it.name.trim() }.thenBy { it.slug })

/** Schlichte Bauhaus-Glyphen der Anbieter-Kopfzeile. */
enum class Glyph { PENCIL, TRASH, KEY }

/**
 * Kleines Canvas-Icon als ruhige Aktion (Stift, Mülleimer): geometrische Striche in der Themenfarbe, Klickfläche 22 dp,
 * kurzer Tooltip; beim Überfahren bzw. aktiv leicht hinterlegt.
 */
@Composable
internal fun GlyphAction(glyph: Glyph, tooltip: String, desc: String, color: Color, active: Boolean = false, boxSize: androidx.compose.ui.unit.Dp = 22.dp,
                         onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    Tip(tooltip) {
        Box(Modifier.size(boxSize).background(if (hover || active) color.copy(alpha = 0.14f) else Color.Transparent)
            .hoverable(source).clickable(interactionSource = source, indication = null, onClick = onClick)
            .semantics { contentDescription = desc; selected = active; role = androidx.compose.ui.semantics.Role.Button },
            contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.size(13.dp)) {
                val w = size.minDimension
                val stroke = w * 0.13f
                when (glyph) {
                    Glyph.PENCIL -> {
                        // Schaft diagonal, Spitze als kleines Dreieck, Kappe als Querstrich
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.32f, w * 0.68f), androidx.compose.ui.geometry.Offset(w * 0.86f, w * 0.14f), strokeWidth = w * 0.24f)
                        val tip = androidx.compose.ui.graphics.Path().apply {
                            moveTo(w * 0.06f, w * 0.94f); lineTo(w * 0.17f, w * 0.60f); lineTo(w * 0.40f, w * 0.83f); close()
                        }
                        drawPath(tip, color)
                        drawLine(color.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(w * 0.62f, w * 0.20f), androidx.compose.ui.geometry.Offset(w * 0.80f, w * 0.38f), strokeWidth = stroke * 0.6f)
                    }
                    Glyph.KEY -> {
                        // Reide als Ring links, Schaft nach rechts, zwei Bart-Zähne nach unten
                        drawCircle(color, radius = w * 0.2f, center = androidx.compose.ui.geometry.Offset(w * 0.26f, w * 0.5f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.46f, w * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.96f, w * 0.5f), strokeWidth = stroke)
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.9f, w * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.9f, w * 0.72f), strokeWidth = stroke)
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.74f, w * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.74f, w * 0.66f), strokeWidth = stroke)
                    }
                    Glyph.TRASH -> {
                        // Deckel, Griff, Korpus mit zwei Rillen
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.08f, w * 0.22f), androidx.compose.ui.geometry.Offset(w * 0.92f, w * 0.22f), strokeWidth = stroke)
                        drawRect(color, androidx.compose.ui.geometry.Offset(w * 0.38f, w * 0.06f), androidx.compose.ui.geometry.Size(w * 0.24f, w * 0.12f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 0.8f))
                        drawRect(color, androidx.compose.ui.geometry.Offset(w * 0.2f, w * 0.32f), androidx.compose.ui.geometry.Size(w * 0.6f, w * 0.62f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.42f, w * 0.44f), androidx.compose.ui.geometry.Offset(w * 0.42f, w * 0.82f), strokeWidth = stroke * 0.7f)
                        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.58f, w * 0.44f), androidx.compose.ui.geometry.Offset(w * 0.58f, w * 0.82f), strokeWidth = stroke * 0.7f)
                    }
                }
            }
        }
    }
}

/** Modelle je Anbieter: [catalog] = Katalog-Slug (klein) → Modelle; [other] = Quellen ohne Katalog-Eintrag (lokal, Gateway, CLI). */
internal class ProviderModels(val catalog: Map<String, List<LlmModel>>, val other: List<Pair<Provider, List<LlmModel>>>)

/** Erkannte Modelle den Anbietern zuordnen (Modell-Anbieter `name` = Katalog-Slug, OpenRouter `OPENROUTER` = `openrouter`). */
internal fun providerModels(models: List<LlmModel>, slugs: List<String>): ProviderModels {
    val known = slugs.map { it.lowercase() }.toSet()
    val (cat, rest) = models.partition { it.provider.name.lowercase() in known }
    return ProviderModels(cat.groupBy { it.provider.name.lowercase() },
        rest.groupBy { it.provider.name }.map { (_, list) -> list.first().provider to list })
}

/** „14 Modelle · 2 ausgeschlossen“. */
internal fun modelCountText(total: Int, excluded: Int): String =
    (if (total == 1) tr("1 Modell") else tr("{0} Modelle", total)) + (if (excluded > 0) tr(" · {0} ausgeschlossen", excluded) else "")

/** Anbietername mit Pfeil ▸/▾ und Modellanzahl – Klick klappt die Modell-Liste auf. */
@Composable
private fun ProviderHeader(name: String, id: String, own: List<LlmModel>, excluded: Set<String>, open: Boolean, modifier: Modifier,
                           keySlot: (@Composable () -> Unit)? = null, onToggle: () -> Unit) {
    val b = LocalBauhaus.current
    Row(modifier.semantics(mergeDescendants = true) { contentDescription = PROVIDER_EXPAND + id; selected = open }.clickable(onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically) {
        Text(if (open) "▾ " else "▸ ", fontSize = 11.sp, color = b.muted)
        Text(name, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        // „OpenAI [Schlüssel] · 3 Modelle“
        if (keySlot != null) { Spacer(Modifier.width(4.dp)); keySlot() }
        Text((if (keySlot != null) " · " else "  ") + modelCountText(own.size, own.count { it.key in excluded }), fontSize = 10.sp, color = b.muted, maxLines = 1, softWrap = false)
    }
}

/** Aufgeklappte Modell-Liste eines Anbieters: ID, Fähigkeiten (Tools, Vision, Kontext), Zustand (Anonym / ★) und Aktiv ↔ Ausgeschlossen. */
@Composable
private fun ProviderModelList(app: Claudia, own: List<LlmModel>, down: Set<String>, excluded: Set<String>) {
    val b = LocalBauhaus.current
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 2.dp, bottom = 6.dp).border(1.dp, b.line, Square).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (own.isEmpty()) Text(tr("Keine Modelle erkannt (Key fehlt, Anbieter aus oder nicht erreichbar)"), fontSize = 11.sp, color = b.muted)
        // alphabetisch A–Z; Klick auf ein aktives Modell übernimmt es sofort als aktives LLM oben
        val current by app.model.collectAsState()
        sortModelsAz(own).forEach { m ->
            val off = m.key in excluded
            val isCurrent = m.key == current?.key
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
                .background(if (isCurrent) b.accent.copy(alpha = 0.12f) else Color.Transparent)
                .semantics(mergeDescendants = true) { contentDescription = MODEL_ROW + m.key; selected = isCurrent }) {
                // Klick auf den Namen übernimmt das Modell (eigene Klickfläche – nicht verschachtelt mit dem Schalter rechts)
                Text(m.id, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    textDecoration = if (off) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                    color = if (off) b.muted else Color.Unspecified, modifier = Modifier.weight(1f).semantics { contentDescription = MODEL_PICK_ROW + m.key }
                        .clickable(enabled = !off) { app.selectModel(m) })
                modelStatusBadges(m, m.key in down).forEach { Badge(it) }
                Spacer(Modifier.width(6.dp))
                val c = if (off) b.red else b.green
                Text(if (off) tr("Ausgeschlossen") else tr("Aktiv"), fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, color = if (off) onColor(b.red) else c, maxLines = 1, softWrap = false,
                    modifier = Modifier.semantics { contentDescription = MODEL_EXCLUDE + m.key; selected = !off; role = androidx.compose.ui.semantics.Role.Switch }
                        .border(1.dp, c, Square).background(if (off) b.red else Color.Transparent)
                        .clickable { app.setModelExcluded(m, !off) }.padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
    }
}

/** Modelle einer Anbieter-Untergruppe alphabetisch (A–Z, ohne Groß-/Kleinschreibung). */
fun sortModelsAz(models: List<LlmModel>): List<LlmModel> = models.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.id })

/** Kompakte Kennzeichen einer Modellzeile: Tools, Vision, Kontext, Anonym bzw. ★ Nicht erreichbar. */
internal fun modelStatusBadges(m: LlmModel, down: Boolean): List<String> = listOfNotNull(
    "Tools".takeIf { m.tools }, "Vision".takeIf { m.vision }, m.contextLength?.let { LlmModel.contextLabel(it) },
    if (down) tr("★ Nicht erreichbar") else tr("Anonym").takeIf { m.anonymous })

/** Kennungen für Tests. */
const val PROVIDER_EXPAND = "Modelle von "
const val MODEL_ROW = "Modell "
const val MODEL_PICK_ROW = "Modell übernehmen "
const val MODEL_EXCLUDE = "Ausschließen "

/** Erreichbarkeits-Check: Intervall (Aus / 7 / 14 / 30 Tage), „Jetzt prüfen“ mit Fortschritt, Stand. */
@Composable
private fun HealthRow(app: Claudia) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val progress by app.healthProgress.collectAsState()
    val down by app.down.collectAsState()
    var interval by remember { mutableStateOf(app.config.healthIntervalDays) }
    Text(tr("ERREICHBARKEIT"), fontSize = 10.sp, fontWeight = FontWeight.Black, color = b.muted, letterSpacing = 1.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        ModelHealth.INTERVALS.forEach { d ->
            val label = if (d == 0) tr("Aus") else tr("{0} T", d)
            val sel = d == interval
            Text(label, fontSize = 11.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = if (sel) onColor(b.accent) else b.ink,
                modifier = Modifier.semantics { contentDescription = tr("Prüf-Intervall: {0}", label); selected = sel }.border(1.dp, if (sel) b.accent else b.line)
                    .background(if (sel) b.accent else Color.Transparent).clickable { interval = d; app.setHealthInterval(d) }.padding(horizontal = 7.dp, vertical = 2.dp))
        }
    }
    val p = progress
    if (p != null) {
        androidx.compose.material3.LinearProgressIndicator(progress = { if (p.second == 0) 0f else p.first.toFloat() / p.second }, color = b.accent,
            trackColor = b.line, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(4.dp).semantics { contentDescription = HEALTH_PROGRESS })
        Text(tr("Prüfe {0}/{1} …", p.first, p.second), fontSize = 11.sp, color = b.muted)
    } else Text(tr("Jetzt prüfen"), fontSize = 12.sp, color = b.blue,
        modifier = Modifier.semantics { contentDescription = HEALTH_CHECK_NOW }.clickable { scope.launch { runCatching { app.checkHealthNow() } } }.padding(vertical = 2.dp))
    val last = app.health.lastRun
    Text((if (last > 0) tr("Zuletzt: {0}", java.text.SimpleDateFormat("dd.MM.yyyy HH:mm").format(java.util.Date(last))) else tr("Noch nie geprüft")) +
        (if (down.isNotEmpty()) tr(" · {0} nicht erreichbar (★)", down.size) else ""), fontSize = 10.sp, color = if (down.isNotEmpty()) b.red else b.muted)
}

/** Kennung des Schalters „Im Nutzerverzeichnis automatisch erlauben“. */
const val AUTO_ALLOW_SWITCH = "Automatisch erlauben"

/** Kennungen für Tests. */
const val HEALTH_CHECK_NOW = "Erreichbarkeit jetzt prüfen"
const val HEALTH_PROGRESS = "Erreichbarkeits-Fortschritt"

/** Schalter „Freie Online-Quellen nutzen“ – aus = nackter Start (nur lokale LLMs und Anbieter mit eigenem Key). */
@Composable
private fun OnlineSourcesRow(app: Claudia) {
    val b = LocalBauhaus.current
    var on by remember { mutableStateOf(app.config.onlineSources) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().semantics { contentDescription = ONLINE_SOURCES_SWITCH; selected = on }
        .clickable { on = !on; app.setOnlineSources(on) }) {
        Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (on) b.green else Color.Transparent))
        Text(tr("Freie Online-Quellen nutzen (anonyme Anbieter & Live-Katalog)"), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
    if (!on) Text(tr("Aus: nur lokale LLMs (Ollama, LM Studio, llama.cpp, CLI) und Anbieter mit eigenem Key."), fontSize = 10.sp, color = b.muted,
        modifier = Modifier.padding(start = 16.dp, top = 2.dp))
}
const val ONLINE_SOURCES_SWITCH = "Freie Online-Quellen"

/** Schalter „Lokales FreeLLMAPI erkennen“ mit editierbarer Gateway-URL und kompaktem, optionalem Token-Feld. */
@Composable
private fun FreeLlmApiRow(app: Claudia) {
    val b = LocalBauhaus.current
    var on by remember { mutableStateOf(app.config.freeLlmApi) }
    var hasKey by remember { mutableStateOf(app.config.freeLlmApiKey != null) }
    var keyOpen by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(app.config.freeLlmApiUrl) }
    var urlErr by remember { mutableStateOf<String?>(null) }
    var urlSaved by remember { mutableStateOf(app.config.freeLlmApiUrl) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(Modifier.semantics { contentDescription = FREELLMAPI_SWITCH; selected = on }.clickable { on = !on; app.setFreeLlmApi(on) }
            .padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (on) b.green else Color.Transparent))
        Text(tr("Lokales FreeLLMAPI erkennen"), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).clickable { on = !on; app.setFreeLlmApi(on) })
        if (on) Text(if (hasKey) "Token ✓" else "Token", fontSize = 11.sp, color = if (hasKey) b.green else b.blue,
            modifier = Modifier.semantics { contentDescription = FREELLMAPI_TOKEN }.clickable { keyOpen = !keyOpen; key = "" }.padding(start = 6.dp))
    }
    if (on) Row(Modifier.padding(start = 16.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        CompactField(url, { url = it; urlErr = null }, singleLine = true, shape = Square, colors = fieldColors(),
            textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
            placeholder = { Text(Provider.FREELLMAPI_DEFAULT_URL, fontSize = 11.sp) },
            modifier = Modifier.weight(1f).semantics { contentDescription = FREELLMAPI_URL })
        if (url.trim() != urlSaved) TextButton(onClick = {
            urlErr = app.setFreeLlmApiUrl(url)
            if (urlErr == null) { urlSaved = app.config.freeLlmApiUrl; url = urlSaved }
        }, contentPadding = PaddingValues(horizontal = 6.dp), modifier = Modifier.semantics { contentDescription = FREELLMAPI_URL_SAVE }) { Text(tr("Übernehmen"), fontSize = 11.sp) }
    }
    if (on) urlErr?.let { Text(tr(it), fontSize = 11.sp, color = b.red, modifier = Modifier.padding(start = 16.dp)) }
    if (on && keyOpen) Column(Modifier.padding(start = 16.dp, top = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("Optional – nur nötig, wenn das Gateway ein Token verlangt (freellmapi-…)."), fontSize = 10.sp, color = b.muted)
        CompactField(key, { key = it }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth(),
            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text("freellmapi-…", fontSize = 12.sp) },
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PrimaryButton(tr("Speichern"), enabled = key.isNotBlank()) { app.setFreeLlmApiKey(key); hasKey = true; key = ""; keyOpen = false }
            if (hasKey) DangerButton(tr("Löschen")) { app.setFreeLlmApiKey(""); hasKey = false; keyOpen = false }
        }
    }
}

/** Kennungen für Tests. */
const val FREELLMAPI_SWITCH = "FreeLLMAPI-Schalter"
const val FREELLMAPI_TOKEN = "FreeLLMAPI-Token"
const val FREELLMAPI_URL = "FreeLLMAPI-URL"
const val FREELLMAPI_URL_SAVE = "FreeLLMAPI-URL übernehmen"

/** Link in einer Karte, der eine Konfigurationsdatei im großen Editor-Layer öffnet. */
@Composable
fun EditLink(label: String, onClick: () -> Unit) {
    Text(label, fontSize = 12.sp, color = LocalBauhaus.current.blue, modifier = Modifier.semantics { contentDescription = label }.clickable(onClick = onClick).padding(vertical = 2.dp))
}

/** Gedächtnis: Anzahl gemerkter Fakten (global/Projekt) und Archiv; Dateien öffnen sich im Editor-Layer. */
@Composable
internal fun MemoryCard(app: Claudia) {
    val b = LocalBauhaus.current
    val ws by app.workspace.collectAsState()
    val events by app.events.collectAsState()
    val editing by app.editing.collectAsState()
    // nach Gedächtnis-Änderungen (Werkzeug, Editor, Ordnerwechsel) neu zählen
    val g = remember(events.size, editing, ws) { app.memory.facts(MemoryStore.Scope.GLOBAL).size }
    val p = remember(events.size, editing, ws) { app.memory.facts(MemoryStore.Scope.PROJECT).size }
    val sessions = remember(events.size, editing) { app.archive.sessions().size }
    Card("GEDÄCHTNIS", b.blue) {
        EditLink(tr("✎ Global: {0}/{1} Fakten", g, MemoryStore.MAX_FACTS)) { app.openConfig(Claudia.ConfigKind.MEMORY_GLOBAL) }
        EditLink(tr("✎ Projekt: {0}/{1} Fakten", p, MemoryStore.MAX_FACTS)) { app.openConfig(Claudia.ConfigKind.MEMORY_PROJECT) }
        Text(tr("Archiv: {0} Sitzungen (search_history)", sessions), fontSize = 11.sp, color = b.muted)
    }
}

/** Formular „Eigener Endpunkt“: OpenAI-kompatible URL, optional Key, Modell. */
@Composable
private fun CustomEndpointForm(app: Claudia, edit: CatalogProvider? = null, onDone: () -> Unit) {
    val b = LocalBauhaus.current
    // Bearbeiten: Felder mit den gespeicherten Werten vorbelegt; der Key wird nie angezeigt (leer = unverändert)
    var name by remember(edit) { mutableStateOf(edit?.name.orEmpty()) }
    var url by remember(edit) { mutableStateOf(edit?.baseUrl.orEmpty()) }
    var key by remember(edit) { mutableStateOf("") }
    var model by remember(edit) { mutableStateOf(edit?.models?.joinToString(", ") { it.id }.orEmpty()) }
    var removeKey by remember(edit) { mutableStateOf(false) }
    val hadKey = edit != null && (app.config["provider.${edit.slug}.key"] != null || (edit.slug == "openrouter" && app.config["openrouter_api_key"] != null))
    // eigene Endpunkte: leer oder * = alle Modelle über /models abrufen; sonst optional (leer = automatisch erkennen)
    val own = edit == null || edit.source == CatalogProvider.SOURCE_USER
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Esc = Abbrechen: ungespeicherte Eingaben verwerfen (der Zustand lebt nur in diesem Formular) und schließen
    Column(Modifier.padding(top = 4.dp).onPreviewKeyEvent { e ->
        if (e.type == androidx.compose.ui.input.key.KeyEventType.KeyDown && e.key == androidx.compose.ui.input.key.Key.Escape && !busy) { onDone(); true } else false
    }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun field(v: String, set: (String) -> Unit, hint: String, secret: Boolean = false) =
            CompactField(v, set, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(hint, fontSize = 12.sp) },
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
        field(name, { name = it }, tr("Name (optional)"))
        field(url, { url = it }, "https://…/v1")
        field(key, { key = it; if (it.isNotBlank()) removeKey = false }, if (hadKey) tr("Key (leer = unverändert)") else tr("Key (leer = ohne)"), secret = true)
        if (hadKey) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = CUSTOM_REMOVE_KEY; selected = removeKey }
            .clickable { removeKey = !removeKey; if (removeKey) key = "" }) {
            Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (removeKey) b.red else Color.Transparent))
            Text(tr("Gespeicherten Key entfernen"), fontSize = 11.sp)
        }
        field(model, { model = it }, if (own) tr(CUSTOM_MODELS_HINT) else tr("Modell-IDs (optional, mehrere mit Komma)"))
        // nur die Meldung dieses Versuchs (höchstens 3 Zeilen) – nie Chat-Antworten oder Berichte aus anderen Puffern
        error?.let { Text(tr(it), fontSize = 11.sp, color = b.red, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.semantics { contentDescription = CUSTOM_ERROR }) }
        fun submit() {
            busy = true; error = null
            // ggf. Netz (/models) – nicht im UI-Thread
            scope.launch {
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { if (edit == null) app.addCustomEndpoint(name, url, key, model) else app.updateProviderEntry(edit.slug, name, url, key, model, removeKey) }
                }
                busy = false
                r.onSuccess { onDone() }.onFailure { error = endpointErrorText(it) }
            }
        }
        // Speichern und Abbrechen gleichberechtigt nebeneinander
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton(if (busy) tr("Lade …") else if (edit == null) tr("Hinzufügen") else tr("Speichern"),
                Modifier.weight(1f).semantics { contentDescription = if (edit == null) CUSTOM_ADD else CUSTOM_SAVE + edit.slug }, enabled = url.isNotBlank() && !busy) { submit() }
            NeutralButton(tr("Abbrechen"), Modifier.weight(1f).semantics { contentDescription = CUSTOM_CANCEL + (edit?.slug ?: "") }, enabled = !busy) { onDone() }
        }
    }
}

/**
 * „Quellen von GitHub nachladen“ (aktuelle providers.json; lokale Keys, Anpassungen, eigene und gelöschte Quellen bleiben)
 * und – wenn Standard-Quellen gelöscht wurden – „Gelöschte Standard-Quellen wiederherstellen“.
 */
@Composable
private fun ProviderSourcesActions(app: Claudia) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val providers by app.catalog.providers.collectAsState()
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        NeutralButton(if (busy) tr("Lade …") else tr("Quellen von GitHub nachladen"), Modifier.semantics { contentDescription = PROVIDERS_RELOAD }, enabled = !busy) {
            busy = true; msg = null
            scope.launch {
                val r = app.reloadProvidersFromGitHub()
                msg = if (r.ok) tr("{0} neu, {1} aktualisiert, {2} eigene/bearbeitete behalten", r.added, r.updated, r.kept) else tr(r.error ?: "Fehler")
                busy = false
            }
        }
        if (app.catalog.removed.any { s -> ProviderData.PACKAGED.provider(s) != null && providers.none { it.slug == s } })
            NeutralButton(tr("Gelöschte Standard-Quellen wiederherstellen"), Modifier.semantics { contentDescription = PROVIDERS_RESTORE }) {
                msg = tr("{0} Standard-Quelle(n) wiederhergestellt", app.restoreDefaultProviders())
            }
    }
    msg?.let { Text(it, fontSize = 10.sp, color = b.muted, modifier = Modifier.semantics { contentDescription = PROVIDERS_RELOAD_RESULT }) }
}
const val PROVIDERS_RELOAD = "Quellen von GitHub nachladen"
const val PROVIDERS_RESTORE = "Gelöschte Standard-Quellen wiederherstellen"
const val PROVIDERS_RELOAD_RESULT = "Ergebnis Nachladen"

/**
 * Fehlertext für das Endpunkt-Formular (v0.9.20): nur die Meldung dieses Versuchs, auf höchstens 3 Zeilen gekürzt
 * (je Zeile max. 200 Zeichen). Ohne Meldung ein fester Text.
 */
internal fun endpointErrorText(t: Throwable?): String {
    val lines = (t?.message ?: "").lines().map { it.trim() }.filter { it.isNotEmpty() }.take(3).map { it.take(200) }
    return if (lines.isEmpty()) tr("Speichern fehlgeschlagen") else lines.joinToString("\n")
}

/** Kennungen für Tests: eigene Endpunkte anlegen, bearbeiten, löschen. */
const val CUSTOM_ERROR = "Fehler Endpunkt-Formular"
const val CUSTOM_ADD = "Eigenen Endpunkt hinzufügen"
const val CUSTOM_CANCEL = "Bearbeiten abbrechen: "
/** Schlüssel-Icon einer Anbieter-Kopfzeile (öffnet das Key-Feld). */
const val KEY_ICON = "Key: "
/** Hinweis im Modellfeld eigener Endpunkte. */
const val CUSTOM_MODELS_HINT = "Modell-IDs (Komma) – leer oder * = alle über /models abrufen"
const val CUSTOM_EDIT = "Endpunkt bearbeiten: "
const val CUSTOM_SAVE = "Endpunkt speichern: "
const val CUSTOM_DELETE = "Endpunkt löschen: "
const val CUSTOM_DELETE_CONFIRM = "Endpunkt-Löschen bestätigen: "
const val CUSTOM_REMOVE_KEY = "Gespeicherten Key entfernen"

/** Schwester-Instanzen (lokal, LAN, Remote), LAN-Modus mit Team-Secret, gefundene LAN-Instanzen und „Remote-Klon hinzufügen“. */
const val CLONE_ROW = "Klon: "
const val CLONE_DELETE = "Klon löschen: "
const val CLONE_CHECK = "Prüfen: "
const val CLONE_CHECK_RESULT = "Prüf-Ergebnis: "
const val CLONE_EDIT = "Bearbeiten: "
const val CLONE_ADMIN = "Admin: "
const val CLONE_DELETE_QUESTION = "Lösch-Frage"
const val CLONE_DELETE_CONFIRM = "Löschen bestätigen"
const val CLONE_DELETE_CANCEL = "Löschen abbrechen"
const val CLONE_TASKS = "Klon-Aufträge: "
const val CLONE_TASK_DELETE = "Auftrag löschen: "
const val CLONE_TASK_CONFIRM = "Auftrag löschen bestätigen"
const val CLONE_TASK_CANCEL = "Auftrag löschen abbrechen"
const val CLONE_TASK_EDIT = "Auftrag ändern: "
const val CLONE_TASK_INTERVAL = "Intervall des Auftrags"
const val CLONE_TASK_START = "Start-Uhrzeit des Auftrags"
const val CLONE_TASK_SAVE = "Takt speichern"
const val CLONE_TASK_EDIT_CANCEL = "Takt ändern abbrechen"
const val ADD_REMOTE_TOGGLE = "+ Remote-Klon hinzufügen"
const val REMOTE_TEST = "Remote testen"
const val REMOTE_ADD = "Remote hinzufügen"
const val LAN_SCAN = "LAN-Klone suchen"
const val CLONE_STATE = "Klon-Status: "
const val CLONE_START = "Klon starten: "
const val CLONE_PAUSE = "Kanäle pausieren/fortsetzen: "
const val CLONE_STOP = "Klon stoppen: "
const val CLONE_CHANNELS = "Klon-Kanäle: "
const val CLONE_OP = "Klon-Meldung: "
const val CLONE_LOG_TOGGLE = "Klon-Log: "
const val CLONE_LOG = "Klon-Log-Text: "
const val CLONE_EDIT_BUILD = "Klon öffnen, ändern und neu exportieren"
const val BUILD_CLONE_TOGGLE = "+ Abgesicherten Headless-Klon bauen"

/**
 * Die eine Klon-Karte: oben alle Klone (LAN, Remote, abgesichert) in einer Liste mit Kennzeichnung, ✎ und ✕ (löscht
 * überall), aufklappbar Details (Kopier-Befehle, Token) und Admin (Status, Befehl senden, Klon beenden); darunter LAN
 * und die Aktionen „+ Remote-Klon hinzufügen“ und „+ Abgesicherten Headless-Klon bauen“.
 */
@Composable
internal fun InstancesCard(app: Claudia) {
    val b = LocalBauhaus.current
    val peers by app.peers.peers.collectAsState()
    val found by app.lan.found.collectAsState()
    val remotes by app.remotes.list.collectAsState()
    val secure by app.secureClones.list.collectAsState()
    val role by app.role.collectAsState()
    val scope = rememberCoroutineScope()
    var lanOn by remember { mutableStateOf(if (app.server.running) app.server.boundLan else app.config.lanMode) }
    var secret by remember { mutableStateOf("") }
    var hasSecret by remember { mutableStateOf(app.team() != null) }
    var copied by remember { mutableStateOf(false) }
    var addOpen by remember { mutableStateOf(false) }
    var buildOpen by remember { mutableStateOf(false) }
    var editBuild by remember { mutableStateOf<SecureClone?>(null) }
    var editRemote by remember { mutableStateOf<RemoteInstance?>(null) }
    editRemote?.let { r -> EditRemoteDialog(app, r) { editRemote = null } }
    val entries = CloneList.of(peers, remotes, secure)
    val (monitor, checkClones) = rememberCloneMonitor(app)
    Card(cloneCardTitle(entries.size), b.green, key = "CLAUDiA-KLONE", trailing = {
        CloneCheckButton { checkClones(); scope.launch { runCatching { app.peers.refresh() } } }
    }) {
        val mother = role == Role.MOTHER
        // ---- 1. Diese Instanz (Mutter)
        CloneSubBlock(tr("DIESE INSTANZ (MUTTER)"), b.green, CLONE_BLOCK_SELF) {
            MotherLine(app, 12.sp)
            SisterNotice(app)
        }
        // ---- 2. Lokales Netzwerk: LAN-Modus, Team-Secret, gefundene Instanzen koppeln, Subnetz-Suche
        CloneSubBlock(tr("LOKALES NETZWERK"), b.yellow, CLONE_BLOCK_LAN) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = tr("Im LAN erreichbar"); selected = lanOn }
                .clickable { lanOn = !lanOn; app.setLanMode(lanOn) }) {
                Box(Modifier.padding(end = 6.dp).size(10.dp).border(1.5.dp, b.muted).background(if (lanOn) b.green else Color.Transparent))
                Text(if (lanOn) tr("Im LAN erreichbar") else tr("Nur lokal (127.0.0.1)"), fontSize = 12.sp)
            }
            if (lanOn) app.lanUrl()?.let { Text(tr("LAN-Adresse: {0}", it), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted) }
            Text(if (copied) tr("Token kopiert.") else tr("Eigenen Token kopieren"), fontSize = 11.sp, color = if (copied) b.green else b.blue,
                modifier = Modifier.clickable { copied = copy(app.config.mcpToken) })
            if (hasSecret) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Team-Secret gesetzt") + " ✓", fontSize = 11.sp, color = b.green, modifier = Modifier.weight(1f))
                Text(tr("Entfernen"), fontSize = 11.sp, color = b.red, modifier = Modifier.clickable { app.setTeamSecret(null); hasSecret = false })
            } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CompactField(secret, { secret = it }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.weight(1f).semantics { contentDescription = tr("Team-Secret") },
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(tr("Team-Secret"), fontSize = 12.sp) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                PrimaryButton(tr("Speichern"), enabled = secret.length >= Team.MIN_LEN) { app.setTeamSecret(secret); secret = ""; hasSecret = true }
            }
            // Im LAN gefunden, aber (noch) nicht gekoppelt: ohne Token (--no-auth) direkt „Verbinden“, sonst Token einmalig eingeben
            val paired = remotes.map { it.host to it.port }.toSet()
            val unpaired = found.filter { f -> peers.none { it.id == f.id } && (f.address to f.announce.port) !in paired }
            if (unpaired.isNotEmpty()) Text(tr("Im LAN gefunden"), fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            unpaired.forEach { f -> LanPairRow(app, f.id, f.announce.host, f.address, f.announce.port, f.announce.model, f.announce.noAuth, f.sameTeam,
                ready = f.announce.status == STATUS_READY, enabled = mother) }
            LanScanSection(app, mother)
        }
        // ---- 3. Verbundene & gebaute Klone
        CloneSubBlock(tr("VERBUNDENE & GEBAUTE KLONE"), b.blue, CLONE_BLOCK_CLONES) {
            if (entries.isEmpty()) Text(tr("Noch kein Klon. Ein weiterer CLAUDiA-Klon nimmt automatisch den nächsten freien Port ({0}) und meldet sich hier per claudia_hello.",
                "${McpServer.DEFAULT_PORT}–${McpServer.DEFAULT_PORT + McpServer.RANGE_SIZE - 1}"), fontSize = 11.sp, color = b.muted)
            entries.forEach { e -> CloneEntryRow(app, e, mother, e.secure?.let { monitor[it.name] }, onEditBuild = { editBuild = it; buildOpen = true }) { editRemote = it } }
            Spacer(Modifier.height(4.dp))
            Text(tr("CLAUDiA kann freien Schwestern mit delegate_task Teilaufträge geben."), fontSize = 10.sp, color = b.muted)
            Spacer(Modifier.height(8.dp))
            Text((if (addOpen) "▲ " else "") + tr(ADD_REMOTE_TOGGLE), fontSize = 12.sp, color = if (mother) b.blue else b.muted,
                modifier = Modifier.semantics { contentDescription = ADD_REMOTE_TOGGLE }.clickable(enabled = mother) { addOpen = !addOpen })
            if (addOpen && mother) RemoteForm(app) { addOpen = false }
            Spacer(Modifier.height(4.dp))
            Text((if (buildOpen) "▲ " else "") + tr(BUILD_CLONE_TOGGLE), fontSize = 12.sp, color = if (mother) b.blue else b.muted,
                modifier = Modifier.semantics { contentDescription = BUILD_CLONE_TOGGLE }.clickable(enabled = mother) { editBuild = null; buildOpen = !buildOpen })
            if (buildOpen && mother) key(editBuild?.name) { SecureCloneBuildForm(app, editBuild) }
        }
    }
}

const val CLONE_BLOCK_SELF = "Block: Diese Instanz"
const val CLONE_BLOCK_LAN = "Block: Lokales Netzwerk"
const val CLONE_BLOCK_CLONES = "Block: Verbundene Klone"
const val LAN_CONNECT = "LAN verbinden: "
const val LAN_PAIR_TOKEN = "Token dieser Instanz "

/** Ruhiger Unter-Container der Klon-Karte: feiner Rahmen, schmaler Farbbalken links, kleine Überschrift. */
@Composable
private fun CloneSubBlock(title: String, color: Color, desc: String, content: @Composable ColumnScope.() -> Unit) {
    val b = LocalBauhaus.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp).border(1.dp, b.line, CALM_SHAPE).background(calmFill().copy(alpha = 0.45f), CALM_SHAPE)
        .semantics { contentDescription = desc }) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(color))
            Text(title, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, color = b.muted, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(b.line.copy(alpha = 0.5f)))
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), content = content)
    }
}

/**
 * Wiederkehrende Aufträge eines verbundenen Klons (`clone_task_list`): Name und Intervall, je Auftrag ein × zum Entfernen
 * (`clone_task_remove`, nach Rückfrage). Nur die Mutter sieht und ändert sie.
 */
@Composable
private fun CloneTaskList(app: Claudia, p: Peer, cloneName: String, admin: Boolean) {
    if (!admin) return
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var tasks by remember(p.id) { mutableStateOf<List<JSONObject>?>(null) }
    var err by remember(p.id) { mutableStateOf<String?>(null) }
    var reload by remember(p.id) { mutableStateOf(0) }
    var askRemove by remember(p.id) { mutableStateOf<JSONObject?>(null) }
    var editTask by remember(p.id) { mutableStateOf<JSONObject?>(null) }
    editTask?.let { t -> CloneTaskDialog(app, p, t, onDone = { editTask = null; reload++ }, onCancel = { editTask = null }) }
    LaunchedEffect(p.id, reload) {
        runCatching { app.cloneCall(p.id, CloneTasks.LIST) }
            .onSuccess { r -> val a = r.optJSONArray("tasks") ?: JSONArray(); tasks = (0 until a.length()).map { a.getJSONObject(it) }; err = null }
            .onFailure { err = it.message }
    }
    askRemove?.let { t ->
        BauhausDialog(onDismissRequest = { askRemove = null }, shape = Square, color = b.red, title = { Text(tr("Auftrag löschen")) },
            text = { Text(tr("Wiederkehrenden Auftrag ‚{0}‘ auf Klon ‚{1}‘ löschen?", t.optString("name"), cloneName)) },
            confirmButton = {
                DangerButton(tr("Löschen"), Modifier.semantics { contentDescription = CLONE_TASK_CONFIRM }) {
                    askRemove = null
                    scope.launch {
                        runCatching { app.cloneCall(p.id, CloneTasks.REMOVE, JSONObject().put("id", t.optString("id"))) }.onFailure { err = it.message }
                        reload++
                    }
                }
            },
            dismissButton = { NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = CLONE_TASK_CANCEL }) { askRemove = null } })
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp).semantics { contentDescription = CLONE_TASKS + cloneName }) {
        Text(tr("Wiederkehrende Aufträge"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = b.muted)
        err?.let { Text("✕ $it", fontSize = 11.sp, color = b.red) }
        val list = tasks
        if (list == null && err == null) Text(tr("Lade …"), fontSize = 11.sp, color = b.muted)
        if (list != null && list.isEmpty()) Text(tr("Keine wiederkehrenden Aufträge"), fontSize = 11.sp, color = b.muted)
        list?.forEach { t ->
            val name = t.optString("name")
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val at = t.optString("start_at").takeIf { it.isNotBlank() && it != "null" }
                Text(CloneTask.everyText(t.optInt("interval_minutes")) + (at?.let { " · " + tr("ab {0}", it) } ?: ""),
                    fontSize = 11.sp, color = b.muted, fontFamily = FontFamily.Monospace)
                Text("  ✎", fontSize = 14.sp, color = b.muted,
                    modifier = Modifier.semantics { contentDescription = CLONE_TASK_EDIT + name }.clickable { editTask = t }.padding(horizontal = 6.dp))
                Text("  ×", fontSize = 16.sp, fontWeight = FontWeight.Black, color = b.red,
                    modifier = Modifier.semantics { contentDescription = CLONE_TASK_DELETE + name }.clickable { askRemove = t }.padding(horizontal = 6.dp))
            }
        }
    }
}

/** Takt eines wiederkehrenden Klon-Auftrags ändern: Intervall und optionale Start-Uhrzeit (`clone_task_update`). */
@Composable
private fun CloneTaskDialog(app: Claudia, p: Peer, t: JSONObject, onDone: () -> Unit, onCancel: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var interval by remember(t) { mutableStateOf(t.optInt("interval_minutes").toString()) }
    var startAt by remember(t) { mutableStateOf(t.optString("start_at").takeIf { it != "null" }.orEmpty()) }
    var error by remember(t) { mutableStateOf<String?>(null) }
    BauhausDialog(onDismissRequest = onCancel, shape = Square, color = b.blue, title = { Text(t.optString("name")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Intervall in Minuten"), fontSize = 12.sp, color = b.muted)
                CompactField(interval, { interval = it.take(5) }, Modifier.width(120.dp).semantics { contentDescription = CLONE_TASK_INTERVAL }, singleLine = true)
                Text(tr("Start-Uhrzeit (HH:MM, Ortszeit des Klons; leer = ohne)"), fontSize = 12.sp, color = b.muted)
                CompactField(startAt, { startAt = it.take(5) }, Modifier.width(120.dp).semantics { contentDescription = CLONE_TASK_START }, singleLine = true,
                    placeholder = { Text("HH:MM", fontSize = 13.sp) })
                error?.let { Text("✕ $it", fontSize = 12.sp, color = b.red) }
            }
        },
        confirmButton = {
            RowButton(tr("Speichern"), CLONE_TASK_SAVE, b.blue) {
                val iv = interval.trim().toIntOrNull()?.takeIf { it in CloneTask.MIN_INTERVAL..CloneTask.MAX_INTERVAL }
                val at = startAt.trim()
                if (iv == null) error = tr("Intervall: {0}–{1} Minuten", CloneTask.MIN_INTERVAL, CloneTask.MAX_INTERVAL)
                else if (at.isNotEmpty() && !Schedule.validTime(at)) error = tr("Start-Uhrzeit im Format HH:MM")
                else scope.launch {
                    runCatching { app.cloneCall(p.id, CloneTasks.UPDATE, JSONObject().put("id", t.optString("id")).put("interval_minutes", iv).put("start_at", at)) }
                        .onSuccess { onDone() }
                        .onFailure { error = if (outdated(it)) tr(OUTDATED_CLONE) else it.message }
                }
            }
        },
        dismissButton = { NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = CLONE_TASK_EDIT_CANCEL }) { onCancel() } })
}

/** Gut treffbarer Bauhaus-Text-Button für Klon-Zeilen. */
@Composable
internal fun RowButton(text: String, desc: String, color: Color? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    OutlinedButton(onClick = onClick, enabled = enabled, shape = CALM_SHAPE, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, (color ?: b.line).copy(alpha = if (enabled) 1f else 0.4f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color ?: MaterialTheme.colorScheme.onSurface, containerColor = calmFill()),
        modifier = Modifier.heightIn(min = 34.dp).semantics { contentDescription = desc }) { Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
}

/**
 * Eine Zeile der Klon-Liste: Name, Kennzeichnung, Status; darunter die Buttons „Prüfen“, „Bearbeiten“, „Admin“ und –
 * abgesetzt ganz rechts in Warnfarbe – „Löschen“ (erst nach Bestätigung).
 */
@Composable
private fun CloneEntryRow(app: Claudia, e: CloneEntry, admin: Boolean, status: CloneMonitorRow?, onEditBuild: (SecureClone) -> Unit = {}, onEdit: (RemoteInstance) -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var checking by remember(e.name) { mutableStateOf(false) }
    var checked by remember(e.name) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var confirmDelete by remember(e.name) { mutableStateOf(false) }
    val p = e.peer
    if (confirmDelete) BauhausDialog(onDismissRequest = { confirmDelete = false }, shape = Square, color = b.red,
        title = { Text(tr(if (e.secure != null) "Klon löschen" else "Klon entfernen")) },
        text = { Text(if (e.secure != null) tr("Klon ‚{0}‘ wirklich löschen? (Schlüssel und Eintrag werden entfernt)", e.name)
            else tr("Klon ‚{0}‘ aus der Liste entfernen? (Der Klon selbst läuft weiter.)", e.name), modifier = Modifier.semantics { contentDescription = CLONE_DELETE_QUESTION }) },
        confirmButton = {
            DangerButton(tr(if (e.secure != null) "Löschen" else "Entfernen"), Modifier.semantics { contentDescription = CLONE_DELETE_CONFIRM }) { confirmDelete = false; app.deleteClone(e) }
        },
        dismissButton = { NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = CLONE_DELETE_CANCEL }) { confirmDelete = false } })
    Spacer(Modifier.height(8.dp))
    Column(Modifier.fillMaxWidth().border(1.dp, (if (p != null) b.green else b.muted).copy(alpha = 0.5f)).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = CLONE_ROW + e.name }) {
            val state = e.secure?.let { sc -> LocalClones.state(sc, p != null) }
            val dot = when (state) { CloneState.RUNNING -> b.green; CloneState.PAUSED -> b.yellow; CloneState.STOPPED -> b.red; null -> if (p == null) b.muted else b.green }
            Box(Modifier.size(10.dp).background(dot).semantics { contentDescription = CLONE_STATE + e.name + ": " + (state?.label ?: "") })
            Spacer(Modifier.width(8.dp))
            Text(e.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            // gebauter Klon: rahmenloses Stift-Symbol öffnet Kanäle, Modelle, Ablauf und Wipe-PIN zum Ändern und Neu-Exportieren
            e.secure?.takeIf { it.spec != null && admin }?.let { sc ->
                Spacer(Modifier.width(4.dp))
                IconButtonQuiet("✎", tr(CLONE_EDIT_BUILD), CLONE_EDIT_BUILD + ": " + e.name) { onEditBuild(sc) }
            }
            // lokaler Klon: Start, Pause/Fortsetzen und Stopp als rahmenlose Symbole
            e.secure?.takeIf { it.local && admin }?.let { sc ->
                val ops by app.cloneOps.collectAsState()
                val busy = ops[sc.name]?.startsWith("✕") == false
                Spacer(Modifier.width(2.dp))
                IconButtonQuiet("▶", tr("Klon starten"), CLONE_START + e.name, enabled = state == CloneState.STOPPED && !busy) { app.startLocalClone(sc.name) }
                if (sc.spec != null) {
                    val paused = sc.spec.paused
                    IconButtonQuiet(if (paused) "⏵" else "⏸", tr(if (paused) "Kanäle fortsetzen" else "Kanäle pausieren"), CLONE_PAUSE + e.name, enabled = !busy) { app.toggleCloneChannels(sc.name) }
                }
                IconButtonQuiet("■", tr("Klon stoppen"), CLONE_STOP + e.name, enabled = state != CloneState.STOPPED && !busy) { app.stopLocalClone(sc.name) }
            }
            Text("  " + (state?.let { tr(it.label) + " · " } ?: "") + e.badge(), fontSize = 11.sp, color = if (e.kind == PeerKind.SECURE) b.red else b.muted, maxLines = 1)
            Text("  " + if (p == null) tr("nicht erreichbar") else tr("verbunden") + (if (!p.ready) " · " + tr("beschäftigt") else "") + (p.model?.let { " · $it" } ?: ""), fontSize = 11.sp,
                color = if (p != null) b.green else b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        e.secure?.let { sc ->
            val summary = LocalClones.channelSummary(sc)
            if (summary.isNotEmpty()) Text(summary.joinToString("  ·  ") { tr(it.substringBefore(" · ")) + " · " + tr(it.substringAfter(" · ")) } + if (sc.spec?.paused == true) "  (" + tr("pausiert") + ")" else "",
                fontSize = 11.sp, color = b.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 18.dp).semantics { contentDescription = CLONE_CHANNELS + e.name })
            val ops by app.cloneOps.collectAsState()
            ops[sc.name]?.let { Text(it, fontSize = 11.sp, color = if (it.startsWith("✕")) b.red else b.muted, modifier = Modifier.padding(start = 18.dp).semantics { contentDescription = CLONE_OP + e.name }) }
            if (sc.local) {
                var logOpen by remember(e.name) { mutableStateOf(false) }
                var lines by remember(e.name) { mutableStateOf(emptyList<String>()) }
                LaunchedEffect(logOpen, ops[sc.name], p != null) { if (logOpen) lines = withContext(Dispatchers.IO) { app.localClones.logTail(sc) } }
                Text((if (logOpen) "▾ " else "▸ ") + tr("Klon-Log"), fontSize = 11.sp, color = b.blue, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 18.dp, top = 2.dp).semantics { contentDescription = CLONE_LOG_TOGGLE + e.name }.clickable { logOpen = !logOpen })
                if (logOpen) Text(lines.joinToString("\n").ifBlank { tr("Noch kein Log – Klon starten.") }, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = b.muted,
                    modifier = Modifier.padding(start = 18.dp).semantics { contentDescription = CLONE_LOG + e.name })
            }
        }
        p?.workspace?.let { Text((if (p.kind != PeerKind.LOCAL) "${p.hostname ?: p.host}: " else "") + it, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
            color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 18.dp)) }
        CloneMonitorLine(status, 18.dp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RowButton(tr(if (checking) "Prüfe …" else "Prüfen"), CLONE_CHECK + e.name, enabled = !checking) {
                checking = true
                scope.launch {
                    checked = app.checkClone(e).fold({ tr("✓ verbunden") + (it.model?.let { m -> " · $m" } ?: "") to true }, { "✕ " + (it.message ?: tr("nicht erreichbar")) to false })
                    checking = false
                }
            }
            // Admin-Rechte nur für die Mutter
            e.remote?.let { r -> RowButton(tr("Bearbeiten"), CLONE_EDIT + e.name, enabled = admin) { onEdit(r) } }
            RowButton(tr("Admin"), CLONE_ADMIN + e.name, color = b.blue, enabled = admin) { app.openAdmin(e) }
            Spacer(Modifier.weight(1f))
            if (e.deletable) {
                Spacer(Modifier.width(24.dp))
                RowButton(tr(if (e.secure != null) "Löschen" else "Entfernen"), CLONE_DELETE + e.name, color = b.red, enabled = admin) { confirmDelete = true }
            }
        }
        checked?.let { (t, ok) -> Text(t, fontSize = 11.sp, color = if (ok) b.green else b.red, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = CLONE_CHECK_RESULT + e.name }) }
        // wiederkehrende Aufträge dieses verbundenen Klons – direkt auf dem Klon, hier nur anzeigen und löschen
        if (p != null) CloneTaskList(app, p, e.name, admin)
        // gebauter abgesicherter Klon: Paketpfad und kopierbare Befehle direkt unter der Zeile (aufklappbar)
        e.secure?.let { sc ->
            var cmdsOpen by remember(e.name) { mutableStateOf(true) }
            Text((if (cmdsOpen) "▾ " else "▸ ") + tr("Paket & Befehle"), fontSize = 12.sp, color = b.blue, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 6.dp).semantics { contentDescription = CLONE_COMMANDS_TOGGLE + e.name }.clickable { cmdsOpen = !cmdsOpen }.padding(vertical = 2.dp))
            if (cmdsOpen) Column(Modifier.padding(top = 2.dp, start = 4.dp).fillMaxWidth()) { SecureCloneDetails(sc, tokenAllowed = admin) }
        }
    }
}


/**
 * Gefundene LAN-Instanz koppeln. Klon ohne Token (`--no-auth`) → nur „Verbinden“ (kein Token-Feld); sonst ist das Token
 * optional: leer versucht CLAUDiA ohne Token zu verbinden, sonst mit dem eingetragenen. Erfolg → dauerhaft in der Klon-Liste.
 */
@Composable
private fun LanPairRow(app: Claudia, id: String, name: String, address: String, port: Int, model: String?, noAuth: Boolean, sameTeam: Boolean,
                       ready: Boolean = true, enabled: Boolean = true) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // Ankündigung ohne no_auth (z. B. älterer Build)? Kurz ohne Token anfragen – nimmt der Klon an, gilt er als schlüssellos
    var probedOpen by remember(address, port) { mutableStateOf(false) }
    if (!noAuth && !sameTeam) LaunchedEffect(address, port) { probedOpen = app.probeLan(address, port)?.open == true }
    val keyless = noAuth || probedOpen
    fun connect(t: String) {
        val r = runCatching { RemoteInstance.of(address, port, t, name) }
        r.onFailure { msg = tr("Fehler: {0}", it.message) to false }
        r.onSuccess { ri -> busy = true; scope.launch {
            app.testRemote(ri).onSuccess { app.addRemote(ri); token = ""; msg = tr("✓ verbunden – jetzt in „Verbundene & gebaute Klone“") to true }
                .onFailure { msg = (if (t.isEmpty()) tr("Dieser Klon verlangt einen Token") else tr("Fehler: {0}", it.message)) to false }
            busy = false
        } }
    }
    Column(Modifier.padding(top = 4.dp).semantics { contentDescription = LAN_ROW + "$address:$port" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (ready) b.green else b.yellow))
            Spacer(Modifier.width(6.dp))
            Text("$name · $address:$port", fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (keyless) Text("  " + tr("ohne Token"), fontSize = 10.sp, color = b.green, fontWeight = FontWeight.Bold)
        }
        Text((model ?: tr("kein Modell")) + if (sameTeam) " · " + tr("Team ✓") else "", fontSize = 10.sp, color = b.muted)
        if (!sameTeam) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
            if (keyless) {
                PrimaryButton(tr("Verbinden"), Modifier.semantics { contentDescription = LAN_CONNECT + id }, enabled = enabled && !busy) { connect("") }
            } else {
                CompactField(token, { token = it.trim() }, singleLine = true, shape = Square, colors = fieldColors(), modifier = Modifier.weight(1f).semantics { contentDescription = LAN_PAIR_TOKEN + id },
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(tr("Token dieser Instanz (optional bei --no-auth)"), fontSize = 11.sp) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                CalmButton(tr("Koppeln"), b.blue, Modifier.semantics { contentDescription = LAN_CONNECT + id }, enabled = enabled && !busy && (token.isEmpty() || token.length >= 16)) { connect(token) }
            }
        }
        msg?.let { (m, ok) -> Text(m, fontSize = 10.sp, color = if (ok) b.green else b.red) }
    }
}
const val LAN_ROW = "LAN-Instanz "

/** „LAN-Klone suchen“ im eigenen Subnetz (47920..47935); Treffer koppeln wie gefundene Instanzen. */
@Composable
private fun LanScanSection(app: Claudia, enabled: Boolean) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val remotes by app.remotes.list.collectAsState()
    var scanning by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var found by remember { mutableStateOf<List<app.claudia.peer.LanScan.Found>?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
        CalmButton(tr("LAN-Klone suchen"), null, Modifier.semantics { contentDescription = LAN_SCAN }, enabled = enabled && scanning == null) {
            scanning = 0 to 1; found = null
            scope.launch { found = app.scanLan { d, t -> scanning = d to t }; scanning = null }
        }
        scanning?.let { (d, t) -> Text(tr("Suche im Subnetz … {0}/{1}", d, t), fontSize = 11.sp, color = b.muted) }
    }
    found?.let { list ->
        val fresh = list.filter { f -> remotes.none { it.host == f.host && it.port == f.port } }
        if (fresh.isEmpty()) Text(tr("Keine CLAUDiA im Subnetz gefunden (Ports 47920–47935)."), fontSize = 11.sp, color = b.muted)
        fresh.forEach { f -> LanPairRow(app, "${f.host}:${f.port}", f.name?.takeIf { it != "claudia" } ?: "LAN ${f.host}", f.host, f.port, null, f.open, false, enabled = enabled) }
    }
}

/** „Remote-Klon (IP : Port) hinzufügen“: Adresse/Domain, Port, Bearer-Token; Testen + Hinzufügen. */
@Composable
private fun RemoteForm(app: Claudia, onDone: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(McpServer.DEFAULT_PORT.toString()) }
    var token by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun build() = runCatching { RemoteInstance.of(host, port.trim().toIntOrNull() ?: -1, token) }
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun field(v: String, set: (String) -> Unit, hint: String, secret: Boolean = false, mod: Modifier = Modifier.fillMaxWidth()) =
            CompactField(v, set, singleLine = true, shape = Square, colors = fieldColors(), modifier = mod.semantics { contentDescription = hint },
                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp), placeholder = { Text(hint, fontSize = 12.sp) },
                visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            field(host, { host = it }, tr("IP-Adresse oder Domain"), mod = Modifier.weight(1f))
            field(port, { port = it.filter(Char::isDigit).take(5) }, tr("Port"), mod = Modifier.width(72.dp))
        }
        field(token, { token = it }, tr("Bearer-Token (leer = LAN-Klon ohne Token)"), secret = true)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CalmButton(tr("Testen"), null, Modifier.semantics { contentDescription = REMOTE_TEST }, enabled = !busy && host.isNotBlank()) {
                build().onFailure { msg = tr("Fehler: {0}", it.message) to false }.onSuccess { r ->
                    busy = true
                    scope.launch {
                        app.testRemote(r).onSuccess { p -> msg = tr("OK: {0} · {1} · {2}", p.id, p.model ?: tr("kein Modell"), if (p.ready) tr("frei") else tr("beschäftigt")) to true }
                            .onFailure { msg = tr("Fehler: {0}", it.message) to false }
                        busy = false
                    }
                }
            }
            CalmButton(tr("Hinzufügen"), b.blue, Modifier.semantics { contentDescription = REMOTE_ADD }, strong = true, enabled = !busy && host.isNotBlank()) {
                build().onFailure { msg = tr("Fehler: {0}", it.message) to false }.onSuccess { app.addRemote(it); onDone() }
            }
        }
        msg?.let { (m, ok) -> Text(m, fontSize = 11.sp, color = if (ok) b.green else b.red) }
        if (!host.trim().startsWith("https://")) Text(tr("Unverschlüsselt (HTTP): übers Internet nur per VPN/SSH-Tunnel oder als https://-Adresse hinter einem TLS-Proxy."),
            fontSize = 10.sp, color = b.muted)
    }
}

// ------------------------------------------------------------------ Freigabe-Dialog

const val CONFIRM_BUTTONS = "Freigabe-Knöpfe"
const val CONFIRM_ALLOW = "Erlauben"

@Composable
internal fun ConfirmDialog(app: Claudia, tab: ChatSession) {
    val b = LocalBauhaus.current
    val p by tab.pending.collectAsState()
    val (req, _) = p ?: return
    BauhausDialog(onDismissRequest = {}, shape = Square, color = if (req.critical) b.red else b.accent, maxWidth = 720.dp,
        title = { Text(if (req.critical) tr("⚠ Kritische Aktion bestätigen") else tr("Aktion bestätigen")) },
        text = {
            Column {
                Text(tr(req.summary), fontWeight = FontWeight.Bold)
                Text(tr("Werkzeug: {0}", req.tool), fontSize = 12.sp, color = b.muted)
                if (req.detail.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text(req.detail.take(6000), fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                            modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp))
                    }
                }
            }
        },
        // Alle Knöpfe in EINER Zeile über die volle Breite: die Karte „Für diese Aufgabe erlauben“ nimmt mit weight(1f) nur
        // den Restplatz – lange Befehle kürzen sich dort, statt „Erlauben“ aus dem Dialog zu schieben
        confirmButton = {
            Row(Modifier.fillMaxWidth().semantics { contentDescription = CONFIRM_BUTTONS }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                CalmButton(tr("Ablehnen")) { app.answer(false, session = tab) }
                if (req.grantable) OutlinedButton(onClick = { app.answer(true, forTask = true, session = tab) }, shape = CALM_SHAPE, border = androidx.compose.foundation.BorderStroke(1.dp, b.line), modifier = Modifier.weight(1f)) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(tr("Für diese Aufgabe erlauben"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(req.grantLabel(), fontSize = 11.sp, color = b.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                else Spacer(Modifier.weight(1f))
                CalmButton(tr("Erlauben"), if (req.critical) b.red else b.blue, Modifier.semantics { contentDescription = CONFIRM_ALLOW }, strong = true) { app.answer(true) }
            }
        })
}

// ------------------------------------------------------------------ Start-Hinweis (erster Start je Version)

const val STARTER_DIALOG = "Starter-Setup"
const val STARTER_APPLY = "Freie Quellen & Starter-Setup laden"
const val STARTER_SELF = "Selbst einrichten"

/** Einmaliger Einrichtungs-Dialog nach dem ersten Start ohne Online-Keys („Nicht nackt starten“). */
@Composable
fun StarterDialog(app: Claudia) {
    val b = LocalBauhaus.current
    BauhausDialog(onDismissRequest = {}, color = b.green, maxWidth = 620.dp, modifier = Modifier.width(600.dp).semantics { contentDescription = STARTER_DIALOG },
        title = { Text(tr("EINRICHTEN – NICHT NACKT STARTEN")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("Frisch installiert kennt CLAUDiA zunächst nur lokale LLMs (Ollama, LM Studio) – noch kein Online-Anbieter hat einen Key."), fontSize = 13.sp)
                Text(tr("Mit einem Klick aktivierst du eine kuratierte Grundkonfiguration:"), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                listOf("freie Katalog-Quellen und anonyme Anbieter (ohne Key sofort nutzbar)", "bekannte Platzhalter-, Test- und Nicht-Chat-Modelle automatisch ausgeschlossen",
                    "lokale Ollama-, LM-Studio- und CLI-Erkennung aktiv", "nützliche /befehle: /review, /status, /git-summary, /explain, /tests, /fix").forEach { p ->
                    Row { Box(Modifier.padding(top = 6.dp).size(6.dp).background(b.green)); Spacer(Modifier.width(10.dp)); Text(tr(p), fontSize = 13.sp) }
                }
                Text(tr("Keys trägst du später unter Einstellungen → Modelle & Katalog ein. Dieselbe Konfiguration gibt es als claudia-starter-config.zip zum Importieren."),
                    fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { CalmButton(tr(STARTER_APPLY), b.green, Modifier.semantics { contentDescription = STARTER_APPLY }, strong = true) { app.applyStarter() } },
        dismissButton = { CalmButton(tr(STARTER_SELF), null, Modifier.semantics { contentDescription = STARTER_SELF }) { app.declineStarter() } })
}

const val DISCLAIMER_ACCEPT = "Starten"
const val DISCLAIMER_CARD = "Start-Hinweis"
const val DISCLAIMER_CLOSE = "Hinweis schließen"

/** Was CLAUDiA tun kann – und worauf du achtest (Erststart-Splash, „Über“ → „Disclaimer erneut anzeigen“). */
val DISCLAIMER_POINTS = listOf(
    "CLAUDiA kann auf deinen Wunsch Shell-Befehle ausführen, Dateien anlegen und ändern und sich mit lokalen oder entfernten Klonen sowie mit KI-APIs von Drittanbietern verbinden.",
    "Lege vorher Backups wichtiger Daten an.",
    "Prüfe kritische Befehle und Änderungen sorgfältig, bevor du sie freigibst.",
    "Gib gebaute Klon-Pakete und ihre Schlüssel nie an Dritte weiter.",
    "Beachte die Nutzungsbedingungen der eingebundenen KI-Anbieter.",
)

/**
 * Inhalt des Start-Hinweises: Signet, „CLAUDiA v…“, Banner, Disclaimer und die Punkte zur Eigenverantwortung (DE/EN).
 * [onAccept] = „Verstanden & starten“ (Erststart); sonst nur „Schließen“ ([onClose]).
 */
@Composable
fun DisclaimerContent(onAccept: (() -> Unit)?, onQuit: (() -> Unit)?, onClose: (() -> Unit)? = null) {
    val b = LocalBauhaus.current
    BauhausCard(tr(DISCLAIMER_TITLE), b.red, Modifier.widthIn(max = 760.dp).semantics { contentDescription = DISCLAIMER_CARD }, barKey = DISCLAIMER_TITLE,
        contentPadding = 0.dp, titleColor = b.red) {
        // ASCII-Banner über die volle Dialogbreite auf einer einheitlichen dunklen Fläche, darunter ein feiner Trennstrich
        Box(Modifier.fillMaxWidth().semantics { contentDescription = DISCLAIMER_BAND }.background(BANNER_BAND).padding(vertical = 12.dp)
            .horizontalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Text(app.claudia.Banner.TEXT.trimEnd('\n'), fontFamily = FontFamily.Monospace, fontSize = 8.5.sp, lineHeight = 10.5.sp,
                softWrap = false, maxLines = 8, color = BANNER_INK, modifier = Modifier.padding(horizontal = 16.dp).semantics { contentDescription = DISCLAIMER_BANNER })
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(b.line).semantics { contentDescription = DISCLAIMER_RULE })
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            // Signet, „CLAUDiA“ und – etwas kleiner – die Version nebeneinander, mittig
            Column(Modifier.fillMaxWidth().semantics { contentDescription = DISCLAIMER_BRAND }, horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = false) { contentDescription = DISCLAIMER_BRAND_ROW }) {
                    SignetMark(34.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("CLAUDiA", fontWeight = FontWeight.Black, fontSize = 24.sp, letterSpacing = 1.5.sp)
                    Spacer(Modifier.width(8.dp))
                    Text("v${app.claudia.AppVersion.NAME}", fontSize = 13.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(tr("Persönliche KI-Coding- & System-Schwester für Linux"), fontSize = 12.sp, color = b.muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.semantics { contentDescription = DISCLAIMER_STRIPES }) {
                    listOf(b.red, b.yellow, b.blue).forEach { c -> Box(Modifier.size(width = 22.dp, height = 4.dp).background(c)) }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(tr(app.claudia.Banner.DISCLAIMER), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            DISCLAIMER_POINTS.forEach { p ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    Box(Modifier.padding(top = 6.dp).size(6.dp).background(b.red)); Spacer(Modifier.width(10.dp))
                    Text(tr(p), fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            var showPrivacy by remember { mutableStateOf(false) }
            if (showPrivacy) PrivacyDialog { showPrivacy = false }
            QuietInfoLine(tr("Datenschutz: keine Telemetrie · Cloud-Modelle senden Daten"), DISCLAIMER_PRIVACY) { showPrivacy = true }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                onQuit?.let { DisclaimerButton(tr("Beenden"), b.red, DISCLAIMER_QUIT, strong = false, onClick = it) }
                Spacer(Modifier.weight(1f))
                onClose?.let { NeutralButton(tr("Schließen"), Modifier.semantics { contentDescription = DISCLAIMER_CLOSE }, onClick = it) }
                onAccept?.let { PrimaryButton(tr(DISCLAIMER_ACCEPT), Modifier.semantics { contentDescription = DISCLAIMER_ACCEPT_ID }, onClick = it) }
            }
        }
    }
}

/** Dunkles Band hinter dem ASCII-Banner (in beiden Designs gleich) und seine helle Schrift. */
val BANNER_BAND = Color(0xFF1E1E1C)
val BANNER_INK = Color(0xFFECE8DE)
const val DISCLAIMER_BAND = "Banner-Band"
const val DISCLAIMER_RULE = "Banner-Trennstrich"
const val DISCLAIMER_BRAND_ROW = "Signet-Reihe"

const val DISCLAIMER_TITLE = "HINWEIS & EIGENVERANTWORTUNG"
const val DISCLAIMER_BRAND = "Start-Hinweis Branding"
const val DISCLAIMER_BANNER = "Start-Hinweis Banner"
const val DISCLAIMER_STRIPES = "Bauhaus-Striche"
const val DISCLAIMER_QUIT = "Hinweis: Beenden"
const val DISCLAIMER_ACCEPT_ID = "Hinweis: Starten"

/** Knopf des Start-Hinweises – der einheitliche [CalmButton]. */
@Composable
private fun DisclaimerButton(text: String, color: Color, desc: String, strong: Boolean, onClick: () -> Unit) =
    CalmButton(text, if (strong) color else null, Modifier.semantics { contentDescription = desc }, strong = strong, onClick = onClick)

/**
 * Einmaliger Erststart-Splash (eigenes ruhiges Fenster vor dem Hauptfenster, siehe Main.kt): erst „Verstanden & starten“
 * schließt den Start ab und merkt sich das (`disclaimer_accepted_version`).
 */
@Composable
fun StartDisclaimer(onAccept: () -> Unit, onQuit: () -> Unit) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(24.dp),
        contentAlignment = Alignment.Center) {
        DisclaimerContent(onAccept = onAccept, onQuit = onQuit)
    }
}

/** „Über“ → „Disclaimer erneut anzeigen“: derselbe Hinweis, nur zum Lesen. */
@Composable
fun DisclaimerDialog(onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.heightIn(max = 760.dp).verticalScroll(rememberScrollState())) { DisclaimerContent(onAccept = null, onQuit = null, onClose = onClose) }
    }
}

const val ABOUT_BUTTON = "Über CLAUDiA"
const val ABOUT_TITLE = "Über"
/** Gruppe der vier Menüpunkte oben rechts (⚙ · Zeitplan · ? · Über). */
const val TOP_MENU = "Menü der Kopfleiste"
const val ABOUT_BUTTONS = "Über-Knöpfe"
const val ABOUT_CLOSE = "Über schließen"
const val ABOUT_DIALOG = "Über-Dialog"
const val ABOUT_CHECK = "Jetzt nach Updates suchen"
const val ABOUT_STATUS = "Update-Status"
const val ABOUT_DISCLAIMER = "Disclaimer erneut anzeigen"
const val ABOUT_REPO = "GitHub-Repository"
const val REPO_URL = "https://github.com/meshchosei/claudia"

/** Meldung zum Ergebnis einer Update-Prüfung (DE/EN). */
fun updateStatusText(s: UpdateCheck.Status): String = when (s) {
    is UpdateCheck.Status.UpToDate -> tr("CLAUDiA v{0} ist aktuell", s.current)
    is UpdateCheck.Status.Available -> tr("Neue Version v{0} verfügbar (installiert: v{1})", s.release.version, AppVersion.NAME)
    is UpdateCheck.Status.Unreachable -> tr("Update-Prüfung nicht möglich: {0}", tr(s.reason))
    UpdateCheck.Status.Disabled -> tr("Update-Prüfung ist abgeschaltet (update_url=off)")
}

const val ABOUT_THIRD_PARTY = "Drittanbieter-Lizenzen"
const val ABOUT_LICENSE_BLOCK = "Lizenz-Angaben"
const val ABOUT_PRIVACY = "Datenschutz-Hinweis"
const val PRIVACY_DIALOG = "Datenschutz"
const val DISCLAIMER_PRIVACY = "Disclaimer: Datenschutz"
const val LICENSES_DIALOG = "Lizenzen"

/** Lizenztexte aus dem Paket: CLAUDiA (GPL-3.0) und Drittanbieter (THIRD-PARTY-LICENSES.md); null = nicht eingebettet. */
fun bundledLicense(name: String): String? = Claudia::class.java.getResourceAsStream("/$name")?.use { it.readBytes().toString(Charsets.UTF_8) }

/** „Drittanbieter: Apache 2.0 · OpenJDK GPLv2+CE“ → Übersicht aller Komponenten und Lizenzen (THIRD-PARTY-LICENSES.md). */
@Composable
fun LicensesDialog(onClose: () -> Unit) = DocInfoDialog(tr("Drittanbieter-Lizenzen"), LICENSES_DIALOG,
    bundledLicense("THIRD-PARTY-LICENSES.md") ?: tr("Lizenzübersicht nicht im Paket – siehe THIRD-PARTY-LICENSES.md in den Quellen."), onClose)

/** Datenschutzerklärung in der Oberflächensprache (DATENSCHUTZ.md bzw. PRIVACY.md). */
fun privacyText(): String? = bundledLicense(if (app.claudia.i18n.I18n.lang == app.claudia.i18n.Lang.EN) "PRIVACY.md" else "DATENSCHUTZ.md")

@Composable
fun PrivacyDialog(onClose: () -> Unit) = DocInfoDialog(tr("Datenschutz"), PRIVACY_DIALOG,
    privacyText() ?: tr("Datenschutzerklärung nicht im Paket – siehe DATENSCHUTZ.md in den Quellen."), onClose)

/** Kleines, ruhiges Info-Fenster: neutraler Balken, Markdown-Text scrollbar, „Schließen“. */
@Composable
private fun DocInfoDialog(title: String, desc: String, markdown: String, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    val scroll = rememberScrollState()
    BauhausDialog(onDismissRequest = onClose, color = b.muted, maxWidth = 740.dp, modifier = Modifier.width(720.dp).semantics { contentDescription = desc },
        title = { Text(title, fontSize = 15.sp) },
        text = {
            // Text links, rechts daneben dieselbe schlanke Bildlaufleiste wie in Chat, Einstellungen und Handbuch
            Box(Modifier.heightIn(max = 440.dp)) {
                Column(Modifier.padding(end = SIDE_SCROLLBAR_GAP + 4.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(4.dp)) { Handbook(markdown, scroll) }
                NoIntrinsics(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
                    androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scroll),
                        Modifier.fillMaxHeight().semantics { contentDescription = desc + DOC_SCROLLBAR }, style = bauhausScrollbarStyle())
                }
            }
        },
        confirmButton = { NeutralButton(tr("Schließen")) { onClose() } })
}

const val DOC_SCROLLBAR = " – Bildlaufleiste"

/** Ruhige, anklickbare Info-Zeile im Sekundärgrau (ohne Link-Blau) mit kleinem ⓘ. */
@Composable
private fun QuietInfoLine(text: String, desc: String, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = desc }
        .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand).clickable(onClick = onClick)) {
        Text(text, fontSize = 12.sp, color = b.muted)
        Text("  ⓘ", fontSize = 11.sp, color = b.muted)
    }
}

/** „Über CLAUDiA“ im ruhigen Bauhaus-Stil: Version, Lizenz, Repository, Update-Prüfung, Disclaimer. */
@Composable
fun AboutDialog(app: Claudia, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<UpdateCheck.Status?>(null) }
    var checking by remember { mutableStateOf(false) }
    var showDisclaimer by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }
    if (showDisclaimer) { DisclaimerDialog { showDisclaimer = false }; return }
    if (showLicenses) { LicensesDialog { showLicenses = false }; return }
    var showPrivacy by remember { mutableStateOf(false) }
    if (showPrivacy) { PrivacyDialog { showPrivacy = false }; return }
    BauhausDialog(onDismissRequest = onClose, color = b.blue, maxWidth = 560.dp, modifier = Modifier.width(520.dp).semantics { contentDescription = ABOUT_DIALOG },
        title = { Text(tr(ABOUT_TITLE)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SignetMark(36.dp); Spacer(Modifier.width(12.dp))
                    Column {
                        Text("CLAUDiA", fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 1.5.sp)
                        Text("v${AppVersion.NAME} · Linux", fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = b.muted)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(tr("Persönliche KI-Coding- & System-Schwester für Linux"), fontSize = 13.sp)
                // Lizenzen: zwei ruhige Zeilen im Sekundärgrau; „Drittanbieter …“ öffnet ein kleines Info-Fenster
                Column(Modifier.padding(top = 4.dp).semantics { contentDescription = ABOUT_LICENSE_BLOCK }) {
                    Text(tr("Lizenz: GPL-3.0 (Open Source)"), fontSize = 12.sp, color = b.muted)
                    Text(COPYLEFT_LINE, fontSize = 12.sp, color = b.muted, modifier = Modifier.semantics { contentDescription = ABOUT_COPYLEFT })
                    QuietInfoLine(tr("Drittanbieter: Apache 2.0 · OpenJDK GPLv2+CE"), ABOUT_THIRD_PARTY) { showLicenses = true }
                    QuietInfoLine(tr("Datenschutz: keine Telemetrie · Cloud-Modelle senden Daten"), ABOUT_PRIVACY) { showPrivacy = true }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(REPO_URL, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = b.blue,
                        modifier = Modifier.clickable { openLink(REPO_URL) }.semantics { contentDescription = ABOUT_REPO })
                    Text(" ↗", fontSize = 13.sp, color = b.blue)
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(b.line.copy(alpha = 0.6f)))
                Spacer(Modifier.height(4.dp))
                val s = status
                Text(if (checking) tr("Suche nach Updates …") else s?.let { updateStatusText(it) } ?: tr("Beim Start wird einmal leise nach Updates gesucht."),
                    fontSize = 13.sp, fontWeight = if (s != null) FontWeight.Bold else FontWeight.Normal,
                    color = when (s) { is UpdateCheck.Status.UpToDate -> b.green; is UpdateCheck.Status.Available -> b.blue
                        is UpdateCheck.Status.Unreachable -> b.red; else -> b.muted },
                    modifier = Modifier.semantics { contentDescription = ABOUT_STATUS })
                if (s is UpdateCheck.Status.Available) Text(s.release.url + " ↗", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = b.blue,
                    modifier = Modifier.clickable { openLink(s.release.url) }.semantics { contentDescription = UPDATE_OPEN })
            }
        },
        // drei gleich breite Ein-Wort-Knöpfe in einer Reihe
        confirmButton = {
            Row(Modifier.fillMaxWidth().semantics { contentDescription = ABOUT_BUTTONS }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CalmButton(tr("Updates"), null, Modifier.weight(1f).semantics { contentDescription = ABOUT_CHECK }, enabled = !checking) {
                    checking = true
                    scope.launch { status = runCatching { app.checkUpdateNow() }.getOrElse { UpdateCheck.Status.Unreachable(it.message ?: "Fehler") }; checking = false }
                }
                CalmButton(tr("Disclaimer"), null, Modifier.weight(1f).semantics { contentDescription = ABOUT_DISCLAIMER }) { showDisclaimer = true }
                NeutralButton(tr("Schließen"), Modifier.weight(1f).semantics { contentDescription = ABOUT_CLOSE }) { onClose() }
            }
        })
}
