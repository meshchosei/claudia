package app.claudia.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import app.claudia.Claudia
import app.claudia.KeyCombo
import app.claudia.PaneLayout
import app.claudia.code.CodeDoc
import app.claudia.code.CodeInspector
import app.claudia.code.CodeJump
import app.claudia.code.CodeLanguage
import app.claudia.code.CodeNode
import app.claudia.code.CodeTree
import app.claudia.code.LivePreview
import app.claudia.code.Syntax
import app.claudia.code.SyntaxKind
import app.claudia.code.SyntaxSpan
import app.claudia.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Cursor
import java.awt.Dimension
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Code-Inspektor („Code prüfen“) je Chat-Tab mit Dateibaum und Editor: angedockt im Hauptfenster neben dem Gespräch oder als
 * eigenes natives Fenster ([Claudia.codeDocked]). Der Zustand liegt im [CodeInspector] des Tabs und übersteht den Wechsel
 * zwischen beiden; geöffnet und geschlossen wird über [Claudia.openCodeWindow] und [Claudia.requestCloseCodeWindow].
 */

/** Knopf im Kopf jedes Chat-Tabs (Tooltip) und seine Kennung, gefolgt vom Tab-Titel. */
const val CODE_OPEN = "Code prüfen"
const val CODE_OPEN_ID = "Code prüfen: "
/** Kennungen im Code-Fenster (Barrierefreiheit/Tests). */
const val CODE_WINDOW = "Code-Fenster: "
const val CODE_TREE = "Dateibaum"
const val CODE_FILE = "Datei: "
const val CODE_FOLDER = "Unterordner: "
const val CODE_CHANGED = "vom Modell geändert"
const val CODE_UNSAVED = "nicht gespeichert"
const val CODE_BUILD_DIRS = "Build- und Cache-Ordner"
const val CODE_TEXT = "Code-Editor"
const val CODE_LINES = "Zeilennummern"
const val CODE_REVIEW = "Änderung prüfen"
const val CODE_SAVE = "Datei speichern"
const val CODE_DISCARD = "Änderungen verwerfen"
const val CODE_DISCARD_CONFIRM = "Verwerfen bestätigen"
const val CODE_NOTICE = "Hinweis Code-Fenster"
const val CODE_OVERWRITE = "Trotzdem speichern"
const val CODE_RELOAD = "Datei neu laden"
const val CODE_SENSITIVE_SEND = "Trotzdem senden"
const val CODE_CLOSE_DIALOG = "Rückfrage ungespeicherte Änderungen"
const val CODE_CLOSE_SAVE = "Speichern und schließen"
const val CODE_CLOSE_DISCARD = "Ohne Speichern schließen"
const val CODE_CLOSE_CANCEL = "Schließen abbrechen"
const val CODE_TREE_SCROLL = "Scrollbalken Dateibaum"
const val CODE_V_SCROLL = "Scrollbalken Code senkrecht"
const val CODE_H_SCROLL = "Scrollbalken Code waagerecht"
const val CODE_FOLLOW = "Folge der KI"
const val CODE_STATUS = "Status Code-Fenster"
const val CODE_DOCKED = "Angedockter Code-Inspektor"
const val CODE_POP = "Code in eigenem Fenster öffnen"
const val CODE_DOCK = "Code zurück ins Hauptfenster"
const val CODE_DOCK_TILES = "Andocken geht nur in der Einzelansicht – im Hauptfenster sind mehrere Kacheln offen"
const val CODE_DOCK_DETACHED = "Andocken geht nur, wenn auch der Tab im Hauptfenster ist"
const val CODE_CLOSE = "Code-Inspektor schließen"
const val CODE_TREE_COLLAPSE = "Dateibaum einklappen"
const val CODE_TREE_EXPAND = "Dateibaum aufklappen"
const val CODE_TREE_REFRESH = "Dateibaum aktualisieren"
const val CODE_TREE_RAIL = "Eingeklappter Dateibaum"
const val CODE_TREE_NEWS = "Das Modell hat Dateien geändert"
const val CODE_TREE_SPLIT = "Trennlinie Dateibaum"
const val CODE_CHAT_SPLIT = "Trennlinie Gespräch und Code"

/** Breite des eingeklappten Dateibaums (nur Symbole). */
val CODE_RAIL_WIDTH = 38.dp
/** Dateibaum: Breite ab Werk und kleinste gezogene Breite. */
val CODE_TREE_WIDTH = 220.dp
val CODE_TREE_MIN = 140.dp

/** Breite des Dateibaums in einem [total] breiten Code-Inspektor; [dragged] = gezogene Breite in dp. Er nimmt nie mehr als die Hälfte ein. */
fun codeTreeWidth(dragged: Float?, total: Dp): Dp =
    (dragged?.dp ?: minOf(CODE_TREE_WIDTH, total * 0.35f)).coerceAtLeast(CODE_TREE_MIN).coerceAtMost(total / 2)

/** Abstand des Dateiabgleichs mit der Festplatte. */
private const val REFRESH_MS = 1_000L

private val SAVE_KEYS = KeyCombo.parse("Ctrl+S")!!
private val CLOSE_KEYS = KeyCombo.parse("Ctrl+W")!!
private val REVIEW_KEYS = KeyCombo.parse("Ctrl+Enter")!!

/** Fenstertitel mit eindeutiger Zugehörigkeit, z. B. `Code-Prüfung – Parser (mein-projekt)`. */
fun codeWindowTitle(tabLabel: String, folder: java.io.File): String = tr("Code-Prüfung – {0} ({1})", tabLabel, folder.name.ifEmpty { folder.path })

/** Je Tab mit geöffnetem, nicht angedocktem Code-Inspektor ein natives Fenster. */
@Composable
fun ApplicationScope.CodeWindows(app: Claudia, dark: Boolean, palette: Palette, files: FilePickerState) {
    val open by app.codeWindows.collectAsState()
    val popped by app.codePopped.collectAsState()
    val detached by app.detached.collectAsState()
    val layout by app.stage.layout.collectAsState()
    open.forEach { (id, inspector) ->
        if (layout != PaneLayout.ONE || id in popped || id in detached) key(id) { CodeWindow(app, inspector, dark, palette, files) }
    }
}

/** Code-Inspektor im Hauptfenster rechts neben dem Gespräch; die linke Linie zeichnet dessen Rahmen. */
@Composable
fun DockedCode(app: Claudia, w: CodeInspector, modifier: Modifier) {
    val line = LocalBauhaus.current.line
    val onePx = with(LocalDensity.current) { 1f.toDp() }
    DisposableEffect(w) { onDispose { app.codeFocused = false } }
    Box(modifier.semantics { contentDescription = CODE_DOCKED }.onFocusChanged { app.codeFocused = it.hasFocus }
        .drawWithContent {
            drawContent()
            drawRect(line, size = Size(size.width, 1f)); drawRect(line, Offset(0f, size.height - 1f), Size(size.width, 1f))
            drawRect(line, Offset(size.width - 1f, 0f), Size(1f, size.height))
        }.padding(top = onePx, end = onePx, bottom = onePx)) { CodeWindowContent(app, w, docked = true) }
}

@Composable
private fun CodeWindow(app: Claudia, w: CodeInspector, dark: Boolean, palette: Palette, files: FilePickerState) {
    val state = rememberWindowState(size = DpSize(1180.dp, 820.dp))
    val icon = remember { BitmapPainter(Signet.icon(256).toComposeImageBitmap()) }
    Window(onCloseRequest = { app.requestCloseCodeWindow(w.tabId) }, title = codeWindowTitle(codeTabLabel(app, w), w.root), icon = icon, state = state) {
        window.minimumSize = Dimension(820, 520)
        val raise by app.codeRaise.collectAsState()
        LaunchedEffect(raise) { if (raise.first == w.tabId) { state.isMinimized = false; window.toFront(); window.requestFocus() } }
        ClaudiaTheme(dark, palette, files) { CodeWindowContent(app, w) }
    }
}

@Composable
private fun codeTabLabel(app: Claudia, w: CodeInspector): String {
    val title by w.tab.title.collectAsState()
    val tabs by app.sessions.collectAsState()
    return paneTabLabel(title, tabs.indexOfFirst { it.id == w.tabId }.coerceAtLeast(0))
}

/** Unter dieser Breite stehen die Aktionen in einer eigenen Zeile unter dem Titel. */
private val CODE_WIDE = 860.dp

/** Inhalt des Code-Inspektors: Kopf mit Aktionen, links der Dateibaum, rechts der Editor. [docked] = im Hauptfenster. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CodeWindowContent(app: Claudia, w: CodeInspector, docked: Boolean = false) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val label = codeTabLabel(app, w)
    val doc = w.current
    val live by remember(w) { derivedStateOf { w.shownLive } }
    val dirty by remember(doc) { derivedStateOf { doc?.dirty == true } }
    val reviewable by remember(w) { derivedStateOf { w.reviewable } }
    var working by remember { mutableStateOf(false) }
    // angedockt nimmt der Editor beim Zurückkehren zum Tab nicht den Fokus: sonst landete Getipptes im Code statt im Gespräch
    var restored by remember(w) { mutableStateOf(if (docked) w.shownFile else null) }
    val shownFile = w.shownFile
    SideEffect { if (restored != null && shownFile != restored) restored = null }

    // Abgleich mit der Festplatte: regelmäßig und sofort, wenn ein Werkzeug dieses Tabs etwas geändert hat
    val changed by w.tab.changedFiles.collectAsState()
    val events by w.tab.history.events.collectAsState()
    LaunchedEffect(w) { withContext(Dispatchers.IO) { while (isActive) { w.refresh(); delay(REFRESH_MS) } } }
    LaunchedEffect(w, changed, events.lastOrNull()?.seq) { withContext(Dispatchers.IO) { w.refresh() } }

    fun run(action: () -> Unit) {
        if (working) return
        working = true
        scope.launch { try { withContext(Dispatchers.IO) { action() } } finally { working = false } }
    }
    fun save(overwrite: Boolean = false) { doc?.takeIf { it.dirty || overwrite }?.let { d -> run { w.save(d, overwrite) } } }
    fun review(sensitiveOk: Boolean = false) {
        if (!w.reviewable) return
        run {
            when (val r = app.requestCodeReview(w.tabId, sensitiveOk)) {
                Claudia.CodeReview.Sent -> w.notice = CodeInspector.Notice(tr("Prüfung läuft im Tab „{0}“.", label))
                Claudia.CodeReview.Queued -> w.notice = CodeInspector.Notice(tr("Der Tab „{0}“ arbeitet noch – die Prüfung steht in seiner Warteschlange.", label))
                Claudia.CodeReview.AskSensitive -> w.ask = CodeInspector.Ask.SENSITIVE
                is Claudia.CodeReview.Refused -> w.notice = CodeInspector.Notice(r.reason, error = true)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val width = maxWidth
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).semantics { contentDescription = CODE_WINDOW + w.tabId }
        .onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val cmd = (e.isCtrlPressed || e.isMetaPressed) && !e.isAltPressed && !e.isShiftPressed
            when {
                cmd && e.key == Key.S -> { save(); true }
                cmd && e.key == Key.Enter -> { review(); true }
                cmd && e.key == Key.W -> { app.requestCloseCodeWindow(w.tabId); true }
                else -> false
            }
        }) {
        val wide = width >= CODE_WIDE
        val actions = @Composable {
            FollowToggle(w)
            NeutralButton(tr("Verwerfen"), Modifier.semantics { contentDescription = CODE_DISCARD }, enabled = dirty && !working) { w.ask = CodeInspector.Ask.DISCARD }
            Tip(withKeys(tr("Speichern"), SAVE_KEYS), delayMillis = WINDOW_TIP_DELAY) {
                // blau wie jedes „Speichern“, aber ohne blaue Kontur: Hauptknopf ist „Änderung prüfen“
                CalmButton(tr("Speichern"), b.blue, Modifier.semantics { contentDescription = CODE_SAVE }, enabled = dirty && !working) { save() }
            }
            Tip(withKeys(tr("Speichert die Datei und lässt die Änderung oder Markierung im Tab „{0}“ prüfen", label), REVIEW_KEYS), delayMillis = WINDOW_TIP_DELAY) {
                PrimaryButton(tr(CODE_REVIEW), Modifier.semantics { contentDescription = CODE_REVIEW }, enabled = reviewable && !working) { review() }
            }
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(MaterialTheme.colorScheme.surface), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(b.accent))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(label, style = BarTitleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(w.root.path.replace(System.getProperty("user.home"), "~"), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (wide) Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { PlaceIcons(app, w, docked) }
        }
        // Balken gezeichnet statt über IntrinsicSize: das rechnet bei umgebrochenen Knöpfen nur mit einer Zeile
        if (!wide) FlowRow(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .drawBehind { drawRect(b.accent, size = Size(CARD_STRIPE.toPx(), size.height)) }
            .padding(start = CARD_STRIPE + 12.dp, end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
        Box(Modifier.fillMaxWidth().height(1.dp).background(b.line))
        if (doc?.conflict == true) NoticeRow(tr("„{0}“ wurde außerhalb geändert oder gelöscht. Deine Änderungen sind noch nicht gespeichert.", doc.path), b.yellow) {
            TinyButton(tr("Neu laden"), CODE_RELOAD, enabled = !working) { w.ask = CodeInspector.Ask.DISCARD }
            TinyButton(tr(CODE_OVERWRITE), CODE_OVERWRITE, enabled = !working) { save(overwrite = true) }
        }
        w.notice?.let { NoticeRow(it.text, if (it.error) b.red else b.blue) }
        val treeOpen by app.codeTreeOpen.collectAsState()
        val dragged by app.codeTreeWidth.collectAsState()
        val treeList = rememberLazyListState()                       // hier, damit die Scroll-Stellung das Einklappen übersteht
        val onePx = with(LocalDensity.current) { 1f.toDp() }
        val treeWidth = codeTreeWidth(dragged, width)
        Row(Modifier.weight(1f).fillMaxWidth()) {
            if (treeOpen) FileTree(w, changed, treeList, title = treeWidth >= 170.dp, onCollapse = { app.setCodeTreeOpen(false) }, Modifier.width(treeWidth).fillMaxHeight())
            else TreeRail(w, Modifier.width(CODE_RAIL_WIDTH - onePx).fillMaxHeight()) { app.setCodeTreeOpen(true) }
            Box(Modifier.width(onePx).fillMaxHeight().background(b.line))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val file = live?.file ?: doc?.file
                if (file == null) Text(tr(if (treeOpen) "Bitte links eine Datei auswählen." else "Bitte links den Dateibaum aufklappen und eine Datei auswählen."),
                    fontSize = 13.sp, color = b.muted, modifier = Modifier.align(Alignment.Center).padding(horizontal = 16.dp))
                else key(file.path) { CodeArea(w, doc, live, autoFocus = file != restored) }
                if (treeOpen) {
                    val density = LocalDensity.current
                    val total by rememberUpdatedState(width)
                    Splitter(CODE_TREE_SPLIT, "${treeWidth.value.roundToInt()} dp", Modifier.align(Alignment.CenterStart), onReset = { app.setCodeTreeWidth(null) },
                        onDone = app::saveCodeSplits, position = { with(density) { codeTreeWidth(app.codeTreeWidth.value, total).toPx() } }) { x ->
                        app.setCodeTreeWidth(codeTreeWidth(with(density) { x.toDp() }.value, total).value)
                    }
                }
            }
        }
        StatusBar(w)
    }
    }

    fun answered() { w.ask = null }
    if (w.ask == CodeInspector.Ask.DISCARD && doc != null) BauhausDialog(onDismissRequest = ::answered, color = b.red, maxWidth = 480.dp,
        title = { Text(tr("ÄNDERUNGEN VERWERFEN")) },
        text = { Text(tr("Deine ungespeicherten Änderungen an „{0}“ gehen verloren.", doc.path), fontSize = 13.sp) },
        dismissButton = { NeutralButton(tr("Abbrechen")) { answered() } },
        confirmButton = { DangerButton(tr("Verwerfen"), Modifier.semantics { contentDescription = CODE_DISCARD_CONFIRM }) { answered(); run { w.discard(doc) } } })
    if (w.ask == CodeInspector.Ask.SENSITIVE && doc != null) {
        val model by w.tab.model.collectAsState()
        BauhausDialog(onDismissRequest = ::answered, color = b.yellow, maxWidth = 520.dp,
            title = { Text(tr("MÖGLICHE ZUGANGSDATEN")) },
            text = { Text(tr("Der Pfad „{0}“ sieht nach Schlüssel, Token oder Zugangsdaten aus. Die geänderten Zeilen gehen an das Modell {1}.", doc.path, model?.id ?: "–"), fontSize = 13.sp) },
            dismissButton = { NeutralButton(tr("Abbrechen")) { answered() } },
            confirmButton = { DangerButton(tr(CODE_SENSITIVE_SEND), Modifier.semantics { contentDescription = CODE_SENSITIVE_SEND }) { answered(); review(sensitiveOk = true) } })
    }
    CodeCloseDialog(app) { it.id == w.tabId && it.tab == null }
}

/** Herauslösen und Schließen (angedockt) bzw. Zurückholen (eigenes Fenster; ohne Platz im Hauptfenster gedimmt mit Grund). */
@Composable
private fun PlaceIcons(app: Claudia, w: CodeInspector, docked: Boolean) {
    val fg = MaterialTheme.colorScheme.onSurface
    if (docked) {
        SmallIcon(Icons.AutoMirrored.Filled.OpenInNew, tr(CODE_POP), fg, id = CODE_POP, delayMillis = WINDOW_TIP_DELAY) { app.popCode(w.tabId) }
        SmallIcon(Icons.Filled.Close, withKeys(tr(CODE_CLOSE), CLOSE_KEYS), fg, id = CODE_CLOSE, delayMillis = WINDOW_TIP_DELAY) { app.requestCloseCodeWindow(w.tabId) }
        return
    }
    val layout by app.stage.layout.collectAsState()
    val detached by app.detached.collectAsState()
    val blocked = if (w.tabId in detached) CODE_DOCK_DETACHED else if (layout != PaneLayout.ONE) CODE_DOCK_TILES else null
    SmallIcon(Icons.Filled.CloseFullscreen, tr(blocked ?: CODE_DOCK), fg, enabled = blocked == null, id = CODE_DOCK, delayMillis = WINDOW_TIP_DELAY) { app.dockCode(w.tabId) }
}

/** Umschalter „Folge der KI“: Quadrat gefüllt = an, gelb = pausiert (eigene Änderungen offen), leer = aus. */
@Composable
private fun FollowToggle(w: CodeInspector) {
    val b = LocalBauhaus.current
    val paused by remember(w) { derivedStateOf { w.paused } }
    Tip(tr("Zeigt sofort die Datei, die das Modell dieses Tabs gerade schreibt. Pausiert bei eigenen ungespeicherten Änderungen."), delayMillis = WINDOW_TIP_DELAY) {
        SquareSwitch(tr(CODE_FOLLOW), w.follow, CODE_FOLLOW, tr(if (!w.follow) "aus" else if (paused) "pausiert" else "an"), mark = if (paused) b.yellow else b.blue) { w.toggleFollow() }
    }
}

/** Statusleiste: was das Modell gerade schreibt und ob das Fenster ihm folgt. */
@Composable
private fun StatusBar(w: CodeInspector) {
    val b = LocalBauhaus.current
    val paused by remember(w) { derivedStateOf { w.paused } }
    val asking = w.tab.pending.collectAsState().value != null
    val writing = w.busy?.let {
        tr(if (asking) "KI wartet auf Freigabe: {0}" else if (it.outside) "KI schreibt außerhalb des Arbeitsordners: {0} …" else "KI schreibt: {0} …", it.name)
    }
    val pause = if (paused) tr("Folge der KI pausiert: eigene Änderungen sind noch nicht gespeichert.") else null
    val text = listOfNotNull(writing, pause).joinToString(" · ").ifEmpty { tr(if (w.follow) "Folge der KI: wartet auf Änderungen" else "Folge der KI ist aus") }
    Box(Modifier.fillMaxWidth().height(1.dp).background(b.line))
    Row(Modifier.fillMaxWidth().height(26.dp).background(MaterialTheme.colorScheme.surface), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(if (paused) b.yellow else if (writing != null) b.blue else Color.Transparent))
        Text(text, fontSize = 12.sp, color = if (writing != null || paused) b.ink else b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp).semantics { contentDescription = CODE_STATUS; stateDescription = text })
    }
}

/**
 * Rückfrage zu ungespeicherten Änderungen. Sie erscheint dort, wo geschlossen wurde ([here]): im Code-Fenster, im Fenster
 * des Chat-Tabs oder beim Beenden im Hauptfenster.
 */
@Composable
fun CodeCloseDialog(app: Claudia, here: (Claudia.CodeCloseAsk) -> Boolean) {
    val ask = app.codeAsk.collectAsState().value?.takeIf(here) ?: return
    val b = LocalBauhaus.current
    val files = app.codeWindows.value.filterKeys { ask.id == null || it == ask.id }.values.flatMap { it.dirtyDocs }.map { it.path }
    fun choose(c: Claudia.CodeCloseChoice) { app.resolveCodeClose(c) }
    BauhausDialog(onDismissRequest = { choose(Claudia.CodeCloseChoice.CANCEL) }, color = b.yellow, maxWidth = 560.dp,
        modifier = Modifier.semantics { contentDescription = CODE_CLOSE_DIALOG },
        title = { Text(tr("UNGESPEICHERTE ÄNDERUNGEN")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(when {
                    ask.id == null -> tr("In den Code-Fenstern sind noch Änderungen offen. Vor dem Beenden speichern?")
                    ask.tab != null -> tr("Mit dem Tab schließt sich auch sein Code-Fenster. Änderungen vorher speichern?")
                    else -> tr("Änderungen vor dem Schließen speichern?")
                }, fontSize = 13.sp)
                files.take(8).forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (files.size > 8) Text(tr("… und {0} weitere", files.size - 8), fontSize = 12.sp, color = b.muted)
            }
        },
        dismissButton = {
            NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = CODE_CLOSE_CANCEL }) { choose(Claudia.CodeCloseChoice.CANCEL) }
            DangerButton(tr("Verwerfen"), Modifier.semantics { contentDescription = CODE_CLOSE_DISCARD }) { choose(Claudia.CodeCloseChoice.DISCARD) }
        },
        confirmButton = { PrimaryButton(tr("Speichern"), Modifier.semantics { contentDescription = CODE_CLOSE_SAVE }) { choose(Claudia.CodeCloseChoice.SAVE) } })
}

/** Hinweiszeile mit Farbbalken; die Schrift bleibt in Textfarbe (Kontrast). */
@Composable
private fun NoticeRow(text: String, color: Color, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(MaterialTheme.colorScheme.surfaceVariant), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(color))
        Text(text, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 6.dp).semantics { contentDescription = CODE_NOTICE; stateDescription = text })
        Row(Modifier.padding(end = 12.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

// ------------------------------------------------------------------ Dateibaum

/** Auge: Build- und Cache-Ordner ein-/ausblenden. */
@Composable
private fun BuildDirsIcon(w: CodeInspector, io: (() -> Unit) -> Unit) = SmallIcon(if (w.showBuild) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
    tr(if (w.showBuild) "Build- und Cache-Ordner ausblenden" else "Build- und Cache-Ordner zeigen (.git, build, node_modules …)"),
    LocalBauhaus.current.ink, alpha = if (w.showBuild) 1f else 0.55f, selected = w.showBuild, id = CODE_BUILD_DIRS, delayMillis = WINDOW_TIP_DELAY) { io { w.toggleBuildDirs() } }

/** Baum sofort neu einlesen; blauer Punkt = das Modell hat seit dem Einklappen etwas angelegt oder geändert. */
@Composable
private fun RefreshIcon(w: CodeInspector, news: Boolean, io: (() -> Unit) -> Unit) {
    val b = LocalBauhaus.current
    val hint = tr(CODE_TREE_NEWS)
    Box {
        SmallIcon(Icons.Filled.Refresh, tr(CODE_TREE_REFRESH) + if (news) " · $hint" else "", b.ink, id = tr(CODE_TREE_REFRESH), delayMillis = WINDOW_TIP_DELAY) {
            io { w.treeSeen(); w.refresh() }
        }
        if (news) Box(Modifier.align(Alignment.TopEnd).size(6.dp).background(b.blue, CircleShape).semantics { contentDescription = hint })
    }
}

/** Eingeklappter Dateibaum: schmaler Streifen wie die Seitenleiste rechts – Aufklappen, Build-Ordner, Aktualisieren. */
@Composable
private fun TreeRail(w: CodeInspector, modifier: Modifier, onExpand: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val io: (() -> Unit) -> Unit = { action -> scope.launch(Dispatchers.IO) { action() } }
    // Blasen neben den Streifen: darunter lägen sie auf dem nächsten Symbol
    CompositionLocalProvider(LocalTipBeside provides true) {
        Column(modifier.background(MaterialTheme.colorScheme.surfaceVariant).semantics { contentDescription = CODE_TREE_RAIL }.padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StageChip(false, tr(CODE_TREE_EXPAND), tr(CODE_TREE_EXPAND), onExpand, WINDOW_TIP_DELAY) { sidebarGlyph(false, b.ink, left = true) }
            BuildDirsIcon(w, io)
            RefreshIcon(w, w.treeNews, io)
        }
    }
}

/** Greifzone und Tastenschritt einer ziehbaren Trennlinie. */
val SPLIT_GRIP = 6.dp
private val SPLIT_STEP = 16.dp

/**
 * Ziehbare 1-px-Trennlinie. Die Greifzone beginnt auf der Linie und reicht nach rechts, damit der Scrollbalken links davon
 * frei bleibt. [position] = heutige Lage in Pixeln, [onMove] = gewünschte (der Aufrufer begrenzt); Doppelklick und Pos1
 * setzen zurück, mit Fokus verschieben auch ← und →. [onDone] folgt nach jeder abgeschlossenen Änderung.
 */
@Composable
internal fun Splitter(label: String, state: String, modifier: Modifier, onReset: () -> Unit, onDone: () -> Unit, position: () -> Float, onMove: (Float) -> Unit) {
    val blue = LocalBauhaus.current.blue
    val step = with(LocalDensity.current) { SPLIT_STEP.toPx() }
    val now by rememberUpdatedState(position); val move by rememberUpdatedState(onMove)
    val reset by rememberUpdatedState(onReset); val done by rememberUpdatedState(onDone)
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val name = tr(label)
    // die Greifzone wandert beim Ziehen mit: Bewegungen deshalb am Fenster messen
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(modifier.offset { IntOffset(-1, 0) }.width(SPLIT_GRIP).fillMaxHeight().onPlaced { place[0] = it }
        .semantics { contentDescription = name; stateDescription = state }
        .hoverable(hover).pointerHoverIcon(PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)))
        .onFocusChanged { focused = it.isFocused }
        .onKeyEvent { e ->
            if (e.isCtrlPressed || e.isAltPressed || e.isShiftPressed || e.isMetaPressed) return@onKeyEvent false
            if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight && e.key != Key.MoveHome) return@onKeyEvent false
            if (e.type == KeyEventType.KeyDown) {
                when (e.key) { Key.DirectionLeft -> move(now() - step); Key.DirectionRight -> move(now() + step); else -> reset() }
                done()
            }
            true
        }
        .focusable()
        .pointerInput(Unit) {
            fun x(local: Offset) = place[0]?.takeIf { it.isAttached }?.localToRoot(local)?.x ?: local.x
            var lastClick: Long? = null
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val from = x(down.position); val start = now()
                var moved = false
                dragging = true
                try {
                    drag(down.id) { c ->
                        val dx = x(c.position) - from
                        if (moved || abs(dx) >= 1f) { moved = true; move(start + dx) }
                        c.consume()
                    }
                } finally { dragging = false; if (moved) done() }
                val double = !moved && lastClick?.let { down.uptimeMillis - it <= viewConfiguration.doubleTapTimeoutMillis } == true
                if (double) { reset(); done() }
                lastClick = down.uptimeMillis.takeIf { !moved && !double }
            }
        }
        .drawBehind { if (hovered || dragging || focused) drawRect(blue, size = Size(2.dp.toPx(), size.height)) })
}

@Composable
private fun FileTree(w: CodeInspector, changed: Set<String>, list: LazyListState, title: Boolean, onCollapse: () -> Unit, modifier: Modifier) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val io: (() -> Unit) -> Unit = { action -> scope.launch(Dispatchers.IO) { action() } }
    // automatisch gewählte Datei in den sichtbaren Bereich holen
    val shown by remember(w) { derivedStateOf { w.shownFile } }
    val at = w.nodes.indexOfFirst { it.file == shown }
    LaunchedEffect(shown, at >= 0) {
        if (at >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.scrollToItem((at - 3).coerceAtLeast(0))
    }
    Column(modifier.background(MaterialTheme.colorScheme.surface).semantics { contentDescription = CODE_TREE }) {
        Row(Modifier.fillMaxWidth().height(32.dp).padding(start = if (title) 12.dp else 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // schmal gezogen haben die Symbole Vorrang vor der Überschrift
            if (title) Text(tr("DATEIEN"), style = BarTitleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            BuildDirsIcon(w, io)
            RefreshIcon(w, news = false, io)
            StageChip(false, tr(CODE_TREE_COLLAPSE), tr(CODE_TREE_COLLAPSE), onCollapse, WINDOW_TIP_DELAY) { sidebarGlyph(true, b.ink, left = true) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(b.line))
        if (w.nodes.isEmpty()) Text(tr("Der Ordner ist leer."), fontSize = 12.sp, color = b.muted, modifier = Modifier.padding(12.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize().padding(end = SCROLLBAR_WIDTH + 2.dp), state = list) {
                items(w.nodes, key = { it.file.path }) { n ->
                    FileRow(w, n, w.touched(n.file, n.dir, changed), n.file == shown) { io { if (n.dir) w.toggle(n.file) else w.open(n.file) } }
                }
            }
            val overflow by remember { derivedStateOf { list.canScrollForward || list.canScrollBackward } }
            VisibleVerticalScrollbar(rememberScrollbarAdapter(list), overflow, CODE_TREE_SCROLL, Modifier.align(Alignment.CenterEnd))
        }
        if (w.nodes.size >= CodeTree.MAX_NODES) Text(tr("Mehr als {0} Einträge – bitte Ordner zuklappen.", CodeTree.MAX_NODES), fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(8.dp))
    }
}

@Composable
private fun FileRow(w: CodeInspector, n: CodeNode, touched: Boolean, open: Boolean, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    val unsaved = !n.dir && w.docs[n.file.path]?.dirty == true
    val marks = listOfNotNull(tr(CODE_CHANGED).takeIf { touched }, tr(CODE_UNSAVED).takeIf { unsaved })
    val path = n.file.relativeTo(w.root).invariantSeparatorsPath
    Tip((listOf(path) + marks).joinToString(" · "), delayMillis = WINDOW_TIP_DELAY) {
        Row(Modifier.fillMaxWidth().height(24.dp).background(if (open) b.ink.copy(alpha = 0.09f) else Color.Transparent).clickable(onClick = onClick)
            .semantics { contentDescription = (if (n.dir) CODE_FOLDER else CODE_FILE) + path; stateDescription = marks.joinToString(); selected = open },
            verticalAlignment = Alignment.CenterVertically) {
            // Vom Modell geändert: blauer Balken am Rand und fetter Name; Ordner mit Änderungen darin: blaues Quadrat
            Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(if (touched && !n.dir) b.blue else Color.Transparent))
            Spacer(Modifier.width((8 + n.depth * 14).dp))
            Text(if (!n.dir) "" else if (n.expanded) "▾" else "▸", fontSize = 11.sp, color = b.muted, modifier = Modifier.width(14.dp))
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(n.name + if (unsaved) " *" else "", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontWeight = if (touched && !n.dir) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f, fill = false))
            if (touched && n.dir) Box(Modifier.padding(start = 6.dp).size(6.dp).background(b.blue))
            }
            if (!n.dir) Text(CodeTree.stamp(n.modified), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted, maxLines = 1, softWrap = false,
                modifier = Modifier.padding(start = 8.dp, end = 6.dp))
        }
    }
}

// ------------------------------------------------------------------ Editor

/** Farben der Syntax-Hervorhebung; auf dem jeweiligen Hintergrund mindestens 4,5 : 1. */
data class SyntaxColors(val keyword: Color, val string: Color, val comment: Color, val number: Color, val type: Color) {
    fun of(k: SyntaxKind): Color = when (k) {
        SyntaxKind.KEYWORD -> keyword; SyntaxKind.STRING -> string; SyntaxKind.COMMENT -> comment; SyntaxKind.NUMBER -> number; SyntaxKind.TYPE -> type
    }
}
val SyntaxLight = SyntaxColors(keyword = Color(0xFF1E4FA3), string = Color(0xFF256B2A), comment = Color(0xFF6B665C), number = Color(0xFFB01E25), type = Color(0xFF7A5200))
val SyntaxDark = SyntaxColors(keyword = Color(0xFF6E9BFF), string = Color(0xFF8CCB8F), comment = Color(0xFF9B958A), number = Color(0xFFFF8A80), type = Color(0xFFFFC928))

/** Längere Zeilen (z. B. minimierte Skripte) werden ohne Farben gezeichnet. */
private const val MAX_COLOURED_LINE = 5_000

/** Zeile [i] des Textes mit den Farben aus den (sortierten) Abschnitten [spans]. */
private fun colouredLine(l: TextLayoutResult, i: Int, spans: List<SyntaxSpan>, colors: SyntaxColors): AnnotatedString {
    val text = l.layoutInput.text.text
    val from = l.getLineStart(i); val to = l.getLineEnd(i, visibleEnd = true)
    if (to - from > MAX_COLOURED_LINE) return AnnotatedString(text.substring(from, to))
    var n = spans.binarySearch { if (it.end <= from) -1 else 1 }.let { -it - 1 }
    val out = ArrayList<AnnotatedString.Range<SpanStyle>>()
    while (n < spans.size && spans[n].start < to) {
        val s = spans[n++]
        out += AnnotatedString.Range(SpanStyle(color = colors.of(s.kind), fontStyle = if (s.kind == SyntaxKind.COMMENT) FontStyle.Italic else null),
            maxOf(s.start, from) - from, minOf(s.end, to) - from)
    }
    return AnnotatedString(text.substring(from, to), out)
}

/** Sichtbare Zeilen bei Scroll-Stand [top] (Pixel im Text) und Höhe [height]. */
private inline fun TextLayoutResult.visibleLines(top: Float, height: Float, draw: (Int) -> Unit) {
    var i = getLineForVerticalPosition(top.coerceAtLeast(0f))
    while (i < lineCount && getLineTop(i) <= top + height) draw(i++)
}

/** Kopfzeile und Editor einer Datei. Die Scroll-Stellung bleibt beim Wechsel von der Live-Vorschau zur gespeicherten Datei. */
@Composable
private fun CodeArea(w: CodeInspector, doc: CodeDoc?, live: LivePreview?, autoFocus: Boolean) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val v = rememberScrollState(); val h = rememberScrollState()
    val file = live?.file ?: doc?.file ?: return
    val language = remember(file) { CodeLanguage.of(file.name) }
    val jump = w.jump?.takeIf { it.file == file }
    Column(Modifier.fillMaxSize().background(b.paper)) {
        Row(Modifier.fillMaxWidth().height(32.dp).background(MaterialTheme.colorScheme.surface).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(live?.path ?: (doc!!.path + if (doc.dirty) " *" else ""), fontFamily = FontFamily.Monospace, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(if (live != null) tr("Live-Vorschau") + " · " + tr(language.label) else tr(language.label), fontSize = 11.sp, color = b.muted)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(b.line))
        // getrennte Textfelder: Rückgängig führt so nie in eine halb geschriebene Vorschau zurück
        key(live != null) {
            if (live != null) CodeEditor({ live.text }, language, live.added, jump, v, h, autoFocus, onEdit = null)
            else if (doc != null) {
                val added by remember(doc) { derivedStateOf { w.addedLines(doc) } }
                CodeEditor({ doc.text }, language, added, jump, v, h, autoFocus, onSelect = { doc.selection = it }) { text ->
                    val first = !doc.dirty
                    doc.text = text
                    if (first) scope.launch(Dispatchers.IO) { w.keep(doc) }
                }
            }
        }
    }
}

/**
 * Editor: Das Textfeld selbst ist durchsichtig und liefert Eingabe, Cursor und Markierung; darüber werden nur die sichtbaren
 * Zeilen farbig gezeichnet. So hängt der Aufwand der Hervorhebung nicht von der Dateilänge ab. [onEdit] null = nur Anzeige.
 */
@Composable
private fun CodeEditor(source: () -> String, language: CodeLanguage, added: Set<Int>, jump: CodeJump?, v: ScrollState, h: ScrollState, autoFocus: Boolean,
                       onSelect: (Pair<Int, Int>) -> Unit = {}, onEdit: ((String) -> Unit)?) {
    val b = LocalBauhaus.current
    val colors = if (b.paper.luminance() < 0.5f) SyntaxDark else SyntaxLight
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = b.ink,
        // jede Zeile gleich hoch, auch die erste und letzte: einzeln gezeichnete Zeilen liegen so genau auf dem Textfeld
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
    val focus = remember { FocusRequester() }
    // nur bei selbst gewählten Dateien: sonst landeten Eingaben in einer Datei, zu der gerade umgeschaltet wurde
    LaunchedEffect(Unit) { if (jump == null && autoFocus) runCatching { focus.requestFocus() } }
    val text = source()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val spans by remember { derivedStateOf { layout?.let { Syntax.highlight(it.layoutInput.text.text, language) }.orEmpty() } }
    var state by remember { mutableStateOf(TextFieldValue(text)) }
    // neu geladener oder verworfener Text: Cursor möglichst an derselben Stelle
    val shown = if (state.text == text) state else TextFieldValue(text, TextRange(state.selection.start.coerceAtMost(text.length)))
    SideEffect { if (shown !== state) { state = shown; onSelect(shown.selection.start to shown.selection.end) } }
    // zur geänderten Zeile springen, sobald der zugehörige Text gesetzt ist; je Bitte genau einmal
    val jumped = remember { intArrayOf(0) }
    LaunchedEffect(jump, layout) {
        val l = layout ?: return@LaunchedEffect
        if (jump == null || jump.line <= 0 || jump.n == jumped[0] || l.layoutInput.text.text != text) return@LaunchedEffect
        jumped[0] = jump.n
        v.scrollTo((l.getLineTop((jump.line - 1).coerceIn(0, l.lineCount - 1)) - v.viewportSize / 2f).toInt().coerceAtLeast(0))
        h.scrollTo(0)
    }

    Row(Modifier.fillMaxSize()) {
        LineNumbers(layout, { v.value }, mono.copy(color = b.muted), added, Modifier.fillMaxHeight())
        Box(Modifier.width(1.dp).fillMaxHeight().background(b.line))
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val minW = maxWidth - SCROLLBAR_WIDTH; val minH = maxHeight - SCROLLBAR_WIDTH
            Box(Modifier.fillMaxSize().padding(end = SCROLLBAR_WIDTH, bottom = SCROLLBAR_WIDTH).verticalScroll(v).horizontalScroll(h)) {
                BasicTextField(shown, { new ->
                    // wurde der Text gerade von der Festplatte neu geladen, bezieht sich diese Eingabe noch auf den alten Stand
                    if (shown.text == source()) {
                        state = new
                        onSelect(new.selection.start to new.selection.end)
                        if (new.text != shown.text) onEdit?.invoke(new.text)
                    }
                }, readOnly = onEdit == null, textStyle = mono.copy(color = Color.Transparent), cursorBrush = SolidColor(b.accent), onTextLayout = { layout = it },
                    modifier = Modifier.focusRequester(focus).defaultMinSize(minWidth = minW, minHeight = minH)
                        .padding(start = 10.dp, end = 10.dp, top = CODE_PAD, bottom = CODE_PAD).semantics { contentDescription = CODE_TEXT }
                        .drawWithContent {
                            drawContent()
                            layout?.let { l -> l.visibleLines(v.value - CODE_PAD.toPx(), v.viewportSize.toFloat()) { i ->
                                val line = measurer.measure(colouredLine(l, i, spans, colors), mono, softWrap = false, maxLines = 1)
                                drawText(line, topLeft = Offset(0f, l.getLineTop(i)))
                            } }
                        })
            }
            if (v.maxValue in 1 until Int.MAX_VALUE) VerticalScrollbar(rememberScrollbarAdapter(v), Modifier.align(Alignment.CenterEnd).fillMaxHeight()
                .padding(bottom = SCROLLBAR_WIDTH).semantics { contentDescription = CODE_V_SCROLL }, style = bauhausScrollbarStyle())
            if (h.maxValue in 1 until Int.MAX_VALUE) HorizontalScrollbar(rememberScrollbarAdapter(h), Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .padding(end = SCROLLBAR_WIDTH).semantics { contentDescription = CODE_H_SCROLL }, style = bauhausScrollbarStyle())
        }
    }
}

private val CODE_PAD = 6.dp

/** Zeilen als kurze Bereiche, z. B. `3–7, 12`. */
private fun ranges(lines: Set<Int>): String {
    val out = mutableListOf<IntRange>()
    for (n in lines.sorted()) if (out.lastOrNull()?.last == n - 1) out[out.size - 1] = out.last().first..n else out += n..n
    return out.take(20).joinToString { if (it.first == it.last) "${it.first}" else "${it.first}–${it.last}" } + if (out.size > 20) " …" else ""
}

/** Zeilennummern mit blauem Randstreifen an neuen Zeilen ([added]), gezeichnet an den echten Zeilenpositionen des Textes – nur die sichtbaren, daher auch bei langen Dateien schnell. */
@Composable
private fun LineNumbers(layout: TextLayoutResult?, scroll: () -> Int, style: TextStyle, added: Set<Int>, modifier: Modifier) {
    val blue = LocalBauhaus.current.blue
    val measurer = rememberTextMeasurer()
    val count = layout?.lineCount ?: 1
    val digits = maxOf(3, count.toString().length)
    val digit = remember(style) { measurer.measure("0", style).size.width }
    val width = with(LocalDensity.current) { (digit * digits).toDp() } + 20.dp
    val state = "1–$count" + if (added.isEmpty()) "" else " · " + remember(added) { tr("neu: {0}", ranges(added)) }
    Canvas(modifier.width(width).clipToBounds().semantics { contentDescription = CODE_LINES; stateDescription = state }) {
        val l = layout ?: return@Canvas
        val pad = CODE_PAD.toPx(); val top = scroll()
        l.visibleLines(top - pad, size.height) { i ->
            if (i + 1 in added) drawRect(blue, Offset(size.width - 3.dp.toPx(), l.getLineTop(i) + pad - top), Size(3.dp.toPx(), l.getLineBottom(i) - l.getLineTop(i)))
            val n = measurer.measure((i + 1).toString(), style)
            drawText(n, topLeft = Offset(size.width - 10.dp.toPx() - n.size.width, l.getLineTop(i) + pad - top))
        }
    }
}
