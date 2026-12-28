package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.onExternalDrag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.AppVersion
import app.claudia.Banner
import app.claudia.ChatSession
import app.claudia.Claudia
import app.claudia.ShortcutAction
import app.claudia.agent.Attachment
import app.claudia.agent.Attachments
import app.claudia.agent.HistoryEvent
import app.claudia.agent.startNotes
import app.claudia.channel.ChannelType
import app.claudia.i18n.tr
import java.io.File
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Gesprächsbereich mit Eingabefeld, Anhängen und Hinweisen.

/** So weit sitzt der Startbildschirm über der Mitte (etwa zwei Zeilen) – unten bleibt mehr vom Hintergrundbild frei. */
val START_LIFT = 40.dp

/** Mittig, aber um [lift] Pixel nach oben gerückt; in niedrigen Kacheln nie über den oberen Rand hinaus. */
internal fun raisedCenter(lift: Int) = Alignment { size, space, _ ->
    androidx.compose.ui.unit.IntOffset((space.width - size.width) / 2, ((space.height - size.height) / 2 - lift).coerceAtLeast(0))
}

/** Kennung und Unterzeile des Banners im leeren Gespräch. */
const val CHAT_BANNER = "CLAUDiA-Banner"
const val CHAT_SUBLINE = "Persönliche KI-Coding- & System-Schwester – frag etwas zum Arbeitsordner (Strg+Enter sendet)."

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
