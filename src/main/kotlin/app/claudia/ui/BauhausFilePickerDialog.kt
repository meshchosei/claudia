package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.KeyCombo
import app.claudia.code.CodeTree
import app.claudia.core.FileBrowser
import app.claudia.core.FileEntry
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Kennungen des Auswahldialogs (Barrierefreiheit/Tests). */
const val PICKER = "Dateiauswahl"
const val PICKER_PATH = "Pfad"
const val PICKER_UP = "Übergeordneter Ordner"
const val PICKER_PLACE = "Ort: "
const val PICKER_LIST = "Inhalt des Ordners"
const val PICKER_ENTRY = "Eintrag: "
const val PICKER_SCROLL = "Scrollbalken Dateiauswahl"
const val PICKER_PLACES_SCROLL = "Scrollbalken Orte"
const val PICKER_HIDDEN = "Versteckte zeigen"
const val PICKER_ALL = "Alle Dateien"
const val PICKER_NEW = "Neuer Ordner"
const val PICKER_NEW_NAME = "Name des neuen Ordners"
const val PICKER_NEW_OK = "Ordner anlegen"
const val PICKER_NEW_CANCEL = "Neuen Ordner abbrechen"
const val PICKER_NAME = "Dateiname"
const val PICKER_CHOICE = "Auswahl"
const val PICKER_ERROR = "Fehler Dateiauswahl"
const val PICKER_OK = "Auswahl übernehmen"
const val PICKER_CANCEL = "Auswahl abbrechen"
const val PICKER_REPLACE = "Datei ersetzen"

private val UP_KEYS = KeyCombo.parse("Backspace")!!
private val ROW_HEIGHT = 28.dp
/** Innerhalb dieser Zeit gilt der zweite Klick auf denselben Eintrag als Doppelklick. */
private const val DOUBLE_CLICK_MS = 400L

/** Dateigröße in der Schreibweise der Oberflächensprache, z. B. `1,5 MB`. */
internal fun fileSize(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    var v = bytes / 1000.0; var unit = 0
    while (v >= 999.95 && unit < 3) { v /= 1000; unit++ }
    return String.format(if (I18n.lang == Lang.EN) Locale.ENGLISH else Locale.GERMAN, "%.1f %s", v, listOf("kB", "MB", "GB", "TB")[unit])
}

/** Gelesener Ordner; [entries] null = nicht lesbar. */
private class Listing(val dir: File, val entries: List<FileEntry>?)

/**
 * Der eine Datei- und Ordner-Auswahldialog der App: Ordner wählen, Datei(en) wählen oder Speicherort festlegen ([PickMode]).
 * Er füllt sein eigenes Fenster ([FilePickerWindow]), ohne Hintergrundbild; geöffnet wird er über [FilePickerState.open].
 * [onClose] folgt beim Abbrechen und nach einer übernommenen Auswahl (`request.onPick`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BauhausFilePickerDialog(request: PickRequest, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    val mode = request.mode
    val home = remember { File(System.getProperty("user.home")) }
    var dir by remember { mutableStateOf(FileBrowser.startDir(request.start, home)) }
    var path by remember { mutableStateOf(dir.path) }
    var hidden by remember { mutableStateOf(false) }
    var all by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var listing by remember { mutableStateOf<Listing?>(null) }
    var chosen by remember { mutableStateOf(emptySet<File>()) }
    // Tastatur-Stelle in der Liste und Ausgangspunkt für Umschalt-Klick; beim Hochgehen steht sie auf dem verlassenen Ordner
    var cursor by remember { mutableStateOf<File?>(null) }
    var anchor by remember { mutableStateOf<File?>(null) }
    /** Nach dem nächsten Einlesen auswählen (neu angelegter Ordner). */
    var fresh by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var newFolder by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf(request.suggested) }
    var replace by remember { mutableStateOf<File?>(null) }
    val list = rememberLazyListState()
    val listFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    var listFocused by remember { mutableStateOf(false) }

    // Abgeleitetes als Zustand statt als einfache Werte: Compose merkt sich die Aktionen unten, sie läsen sonst einen alten Stand
    val shown by remember { derivedStateOf { listing?.takeIf { it.dir == dir } } }
    val entries by remember { derivedStateOf { shown?.entries.orEmpty() } }
    val unreadable by remember { derivedStateOf { shown?.let { it.entries == null } == true } }
    val files by remember { derivedStateOf { entries.filter { !it.dir && it.file in chosen }.map { it.file } } }
    val folder by remember { derivedStateOf { chosen.singleOrNull() ?: dir } }
    val typed by remember { derivedStateOf { path.trim() != dir.path } }
    val ready by remember { derivedStateOf { typed || when (mode) {
        PickMode.FOLDER -> shown?.entries != null
        PickMode.FILE -> files.isNotEmpty()
        PickMode.SAVE -> name.isNotBlank() && !unreadable
    } } }

    LaunchedEffect(dir, hidden, all, reload) {
        val types = request.types.takeIf { !all }
        val read = withContext(Dispatchers.IO) { Listing(dir, FileBrowser.list(dir, files = mode != PickMode.FOLDER, types, hidden)) }
        val found = read.entries.orEmpty().map { it.file }
        listing = read
        chosen = chosen.intersect(found.toSet())
        fresh?.let { f -> if (f in found) { chosen = setOf(f); cursor = f; anchor = f }; fresh = null }
        val at = found.indexOf(cursor)
        if (at < 0) cursor = null
        withFrameNanos { }                                           // erst dann kennt die Liste ihre neuen Zeilen
        list.scrollToItem((at - 3).coerceAtLeast(0))
    }
    // Fokus sofort in die Liste; erneut, sobald das neue Fenster den Tastaturfokus vom Desktop bekommt
    val active = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(active) { withFrameNanos { }; if (!hasFocus) runCatching { listFocus.requestFocus() } }

    fun go(to: File, from: File? = null) {
        error = null; newFolder = null; path = to.path
        if (to == dir) { reload++; return }
        chosen = emptySet(); cursor = from; anchor = null; dir = to
    }
    fun up() { dir.parentFile?.let { go(it, from = dir) } }
    fun pick(files: List<File>) {
        val refused = request.onPick(files)
        if (refused == null) onClose() else { replace = null; error = refused }
    }
    fun finish(files: List<File>) {
        val gone = files.firstOrNull { !it.exists() }
        val locked = files.firstOrNull { !it.canRead() }
        when {
            gone != null -> { error = tr("„{0}“ gibt es nicht mehr. Bitte neu auswählen.", gone.name); reload++ }
            locked != null -> error = tr("„{0}“ ist nicht lesbar: keine Leserechte. Bitte etwas anderes wählen.", locked.path)
            else -> pick(files)
        }
    }
    fun save(into: File) {
        val n = name.trim()
        if (!FileBrowser.validName(n)) { error = tr("Bitte einen Dateinamen ohne „/“ eingeben."); return }
        val target = File(into, if (FileBrowser.matches(File(n), request.types)) n else n + "." + request.types!!.first())
        when {
            target.isDirectory -> error = tr("„{0}“ ist ein Ordner. Bitte einen anderen Namen wählen.", target.name)
            !(if (target.exists()) target else into).canWrite() -> error = tr("Keine Schreibrechte in diesem Ordner. Bitte einen anderen Ort wählen.")
            target.exists() -> { error = null; replace = target }
            else -> pick(listOf(target))
        }
    }
    /** Eingetippten Pfad übernehmen; [confirm] = Hauptaktion statt nur Enter im Feld. */
    fun submitPath(confirm: Boolean) {
        val f = FileBrowser.resolve(path, dir, home)
        when {
            f == null || !f.exists() -> error = tr("Nicht gefunden: {0} – bitte den Pfad prüfen.", path.trim())
            f.isDirectory -> when {
                confirm && mode == PickMode.FOLDER -> finish(listOf(f))
                confirm && mode == PickMode.SAVE -> save(f)
                else -> { go(f); listFocus.requestFocus() }
            }
            mode == PickMode.FILE -> finish(listOf(f))
            else -> error = tr("„{0}“ ist eine Datei. Bitte einen Ordner angeben.", f.name)
        }
    }
    fun confirm() {
        if (!ready) return
        if (typed) submitPath(confirm = true)
        else when (mode) { PickMode.FOLDER -> finish(listOf(folder)); PickMode.FILE -> finish(files); PickMode.SAVE -> save(dir) }
    }
    fun select(e: FileEntry, toggle: Boolean = false, range: Boolean = false) {
        error = null; path = dir.path
        val many = request.multiple && !e.dir
        val from = entries.indexOfFirst { it.file == anchor }; val to = entries.indexOf(e)
        chosen = when {
            range && many && from >= 0 -> entries.subList(minOf(from, to), maxOf(from, to) + 1).filter { !it.dir }.map { it.file }.toSet()
            toggle && e.file in chosen -> chosen - e.file
            toggle && many -> entries.filter { !it.dir && it.file in chosen }.map { it.file }.toSet() + e.file
            else -> setOf(e.file)
        }
        cursor = e.file
        if (!range) anchor = e.file
        if (mode == PickMode.SAVE && !e.dir) name = e.file.name
    }
    fun activate(e: FileEntry) {
        if (e.dir) return go(e.file)
        when (mode) {
            PickMode.FILE -> finish(if (e.file in chosen && files.size > 1) files else listOf(e.file))
            PickMode.SAVE -> { name = e.file.name; save(dir) }
            PickMode.FOLDER -> {}
        }
    }
    fun move(to: Int, range: Boolean) {
        val e = entries.getOrNull(to.coerceIn(0, (entries.size - 1).coerceAtLeast(0))) ?: return
        select(e, range = range)
        val i = entries.indexOf(e); val seen = list.layoutInfo.visibleItemsInfo
        val page = (seen.size - 2).coerceAtLeast(1)
        scope.launch {
            if (seen.isEmpty() || i <= seen.first().index) list.scrollToItem(i)
            else if (i >= seen.last().index) list.scrollToItem((i - page + 1).coerceAtLeast(0))
        }
    }
    fun create() {
        FileBrowser.createFolder(dir, newFolder.orEmpty()).onSuccess {
            error = null; newFolder = null; path = dir.path
            if (it.name.startsWith(".")) hidden = true
            fresh = it; reload++
            listFocus.requestFocus()
        }.onFailure { error = it.message }
    }

    // Enter wirkt erst beim Loslassen: sonst löste das Loslassen nach dem Schließen den Knopf darunter noch einmal aus
    var onRelease by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun enter(e: KeyEvent, action: () -> Unit): Boolean {
        if (e.type != KeyEventType.KeyDown || (e.key != Key.Enter && e.key != Key.NumPadEnter)) return false
        onRelease = action
        return true
    }
    fun listKey(e: KeyEvent): Boolean {
        if (e.isCtrlPressed || e.isAltPressed || e.isMetaPressed) return false
        val at = entries.indexOfFirst { it.file == cursor }
        if (enter(e) { entries.getOrNull(at)?.let(::activate) }) return true
        val page = (list.layoutInfo.visibleItemsInfo.size - 2).coerceAtLeast(1)
        val target = when (e.key) {
            Key.DirectionUp -> if (at < 0) entries.size - 1 else at - 1
            Key.DirectionDown -> at + 1
            Key.PageUp -> at - page
            Key.PageDown -> at + page
            Key.MoveHome -> 0
            Key.MoveEnd -> entries.size - 1
            Key.Backspace -> { if (e.type == KeyEventType.KeyDown) up(); return true }
            else -> return false
        }
        if (e.type == KeyEventType.KeyDown) move(target, range = e.isShiftPressed)
        return true
    }

    // Ecken 2 dp auch für Knöpfe und Felder in diesem Fenster
    CompositionLocalProvider(LocalControlShape provides Square) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).semantics { contentDescription = PICKER }
            .onFocusChanged { hasFocus = it.hasFocus }.onPreviewKeyEvent { e ->
                val released = onRelease
                when {
                    e.type == KeyEventType.KeyUp && released != null && (e.key == Key.Enter || e.key == Key.NumPadEnter) -> { onRelease = null; released(); true }
                    e.type == KeyEventType.KeyDown && e.key == Key.Escape -> { if (newFolder != null) { newFolder = null; error = null; listFocus.requestFocus() } else onClose(); true }
                    (e.isCtrlPressed || e.isMetaPressed) && enter(e, ::confirm) -> true
                    else -> false
                }
            }) {
            BauhausBar(b.blue) { Text(request.title.uppercase(), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Box(Modifier.fillMaxWidth().height(1.dp).background(b.line))
            Column(Modifier.weight(1f).fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallIcon(Icons.Filled.ArrowUpward, withKeys(tr(PICKER_UP), UP_KEYS), b.ink, enabled = dir.parentFile != null, size = 20.dp, id = PICKER_UP,
                        delayMillis = WINDOW_TIP_DELAY) { up(); listFocus.requestFocus() }
                    CompactField(path, { path = it; error = null }, Modifier.weight(1f).semantics { contentDescription = PICKER_PATH }
                        .onPreviewKeyEvent { enter(it) { submitPath(confirm = false) } }, singleLine = true,
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp))
                    if (mode != PickMode.FILE) CalmButton(tr(PICKER_NEW), null, Modifier.semantics { contentDescription = PICKER_NEW },
                        enabled = newFolder == null && shown?.entries != null) { error = null; newFolder = "" }
                }
                newFolder?.let { text ->
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactField(text, { newFolder = it; error = null }, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = PICKER_NEW_NAME }
                            .onPreviewKeyEvent { enter(it, ::create) }, singleLine = true, placeholder = { Text(tr(PICKER_NEW_NAME)) })
                        CalmButton(tr("Anlegen"), b.blue, Modifier.semantics { contentDescription = PICKER_NEW_OK }, enabled = text.isNotBlank(), onClick = ::create)
                        NeutralButton(tr("Verwerfen"), Modifier.semantics { contentDescription = PICKER_NEW_CANCEL }) { newFolder = null; error = null; listFocus.requestFocus() }
                    }
                }
                Row(Modifier.weight(1f).fillMaxWidth().border(1.dp, if (listFocused) b.blue else b.line, Square).padding(1.dp)) {
                    Places(home, dir, Modifier.width(140.dp).fillMaxHeight()) { go(it); listFocus.requestFocus() }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(b.line))
                    BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().background(b.paper).semantics { contentDescription = PICKER_LIST }
                        .focusRequester(listFocus).onFocusChanged { listFocused = it.isFocused }.onKeyEvent(::listKey).focusable()
                        // Klick auf die freie Fläche hebt die Auswahl auf (beim Ordnerwählen gilt dann der gezeigte Ordner)
                        .pointerInput(Unit) { detectTapGestures { chosen = emptySet(); listFocus.requestFocus() } }) {
                        val details = maxWidth >= 440.dp
                        val lastClick = remember { arrayOfNulls<Pair<File, Long>>(1) }
                        LazyColumn(Modifier.fillMaxSize().padding(end = SCROLLBAR_WIDTH + 2.dp), state = list) {
                            items(entries, key = { it.file.path }) { e ->
                                EntryRow(e, e.file in chosen, listFocused && e.file == cursor, details, showSize = mode != PickMode.FOLDER, onSelect = { select(e) }) { at, toggle, range ->
                                    listFocus.requestFocus()
                                    val twice = !toggle && !range && lastClick[0]?.let { (f, t) -> f == e.file && at - t <= DOUBLE_CLICK_MS } == true
                                    lastClick[0] = if (twice) null else e.file to at
                                    if (twice) activate(e) else select(e, toggle, range)
                                }
                            }
                        }
                        if (shown != null && entries.isEmpty()) Text(when {
                            unreadable && !dir.isDirectory -> tr("Diesen Ordner gibt es nicht mehr. Bitte einen anderen wählen.")
                            unreadable -> tr("Dieser Ordner ist nicht lesbar: keine Leserechte. Bitte einen anderen wählen.")
                            mode == PickMode.FOLDER -> tr("Keine Unterordner.")
                            request.types != null && !all -> tr("Keine passenden Dateien. „Alle Dateien“ zeigt auch andere.")
                            else -> tr("Der Ordner ist leer.")
                        }, fontSize = 13.sp, color = b.muted, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(16.dp))
                        val overflow by remember { derivedStateOf { list.canScrollForward || list.canScrollBackward } }
                        VisibleVerticalScrollbar(rememberScrollbarAdapter(list), overflow, PICKER_SCROLL, Modifier.align(Alignment.CenterEnd))
                    }
                }
                if (mode == PickMode.SAVE) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr(PICKER_NAME), fontSize = 13.sp)
                    CompactField(name, { name = it; error = null }, Modifier.weight(1f).semantics { contentDescription = PICKER_NAME }
                        .onPreviewKeyEvent { enter(it, ::confirm) }, singleLine = true)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SquareSwitch(tr(PICKER_HIDDEN), hidden, PICKER_HIDDEN, tr(if (hidden) "an" else "aus")) { hidden = !hidden }
                    request.types?.let { types ->
                        SquareSwitch(tr(PICKER_ALL), all, PICKER_ALL, tr(if (all) "an" else "aus")) { all = !all }
                        if (!all) Text(types.joinToString { ".$it" }, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = b.muted,
                            modifier = Modifier.align(Alignment.CenterVertically))
                    }
                }
                val problem = error
                val choice = when {
                    problem != null -> problem
                    typed -> tr("Auswahl: {0}", path.trim())
                    mode == PickMode.FOLDER -> tr("Auswahl: {0}", folder.path)
                    mode == PickMode.SAVE -> tr("Speichern in: {0}", dir.path)
                    files.isEmpty() -> tr(if (request.multiple) "Bitte Dateien auswählen (mehrere mit Strg oder Umschalt)." else "Bitte eine Datei auswählen.")
                    files.size == 1 -> tr("Auswahl: {0}", files.first().path)
                    else -> tr("Auswahl: {0} Dateien", files.size)
                }
                // Auswahl und Knöpfe in einer Zeile: im kleinsten Fenster bleibt so Platz für die Liste
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Farbe nur als Balken, die Schrift bleibt in Textfarbe (Kontrast)
                    if (problem != null) Box(Modifier.width(CARD_STRIPE).height(16.dp).background(b.red))
                    Text(choice, fontSize = 12.sp, color = if (problem != null) b.ink else b.muted, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { contentDescription = if (problem != null) PICKER_ERROR else PICKER_CHOICE; stateDescription = choice })
                    NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = PICKER_CANCEL }, onClick = onClose)
                    PrimaryButton(tr(if (mode == PickMode.SAVE) "Speichern" else "Auswählen"), Modifier.semantics { contentDescription = PICKER_OK }, enabled = ready, onClick = ::confirm)
                }
            }
        }
        replace?.let { f ->
            BauhausDialog(onDismissRequest = { replace = null }, color = b.red, maxWidth = 480.dp, title = { Text(tr("DATEI ERSETZEN")) },
                text = { Text(tr("„{0}“ gibt es schon. Der bisherige Inhalt geht verloren.", f.name), fontSize = 13.sp) },
                dismissButton = { NeutralButton(tr("Abbrechen")) { replace = null } },
                confirmButton = { DangerButton(tr("Ersetzen"), Modifier.semantics { contentDescription = PICKER_REPLACE }) { pick(listOf(f)) } })
        }
    }
}

/** Schnellzugriff links; auf diesem Rechner fehlende Ordner bleiben gedimmt stehen. */
@Composable
private fun Places(home: File, dir: File, modifier: Modifier, onOpen: (File) -> Unit) {
    val b = LocalBauhaus.current
    val places = remember(home) { FileBrowser.places(home) }
    val scroll = rememberScrollState()
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = 4.dp)) {
            places.forEach { p ->
                val here = p.dir == dir
                Row(Modifier.fillMaxWidth().height(ROW_HEIGHT).semantics { contentDescription = PICKER_PLACE + p.label; selected = here }
                    .clickable(enabled = p.exists) { onOpen(p.dir) }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(if (here) b.blue else Color.Transparent))
                    Text(tr(p.label), fontSize = 13.sp, fontWeight = if (here) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = b.ink.copy(alpha = if (p.exists) 1f else 0.4f), modifier = Modifier.padding(horizontal = 8.dp))
                }
            }
        }
        VisibleVerticalScrollbar(rememberScrollbarAdapter(scroll), scroll.maxValue in 1 until Int.MAX_VALUE, PICKER_PLACES_SCROLL, Modifier.align(Alignment.CenterEnd))
    }
}

/** Zeile eines Ordners oder einer Datei. [onPress] = Mausklick mit Zeitpunkt und gedrückten Tasten (Strg, Umschalt). */
@Composable
private fun EntryRow(e: FileEntry, chosen: Boolean, focused: Boolean, details: Boolean, showSize: Boolean, onSelect: () -> Unit, onPress: (Long, Boolean, Boolean) -> Unit) {
    val b = LocalBauhaus.current
    val press by rememberUpdatedState(onPress)
    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT).background(if (chosen) b.blue.copy(alpha = 0.16f) else Color.Transparent)
        .border(1.dp, if (focused) b.blue else Color.Transparent)
        .semantics(mergeDescendants = true) { contentDescription = PICKER_ENTRY + e.file.name; stateDescription = tr(if (e.dir) "Unterordner" else "Datei"); selected = chosen; onClick { onSelect(); true } }
        .pointerInput(e.file) {
            awaitPointerEventScope {
                while (true) {
                    val ev = awaitPointerEvent()
                    if (ev.type != PointerEventType.Press) continue
                    val c = ev.changes.first(); c.consume()
                    if (!ev.buttons.isSecondaryPressed) press(c.uptimeMillis, ev.keyboardModifiers.isCtrlPressed || ev.keyboardModifiers.isMetaPressed, ev.keyboardModifiers.isShiftPressed)
                }
            }
        }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(if (chosen) b.blue else Color.Transparent))
        Spacer(Modifier.width(8.dp))
        Icon(if (e.dir) Icons.Outlined.Folder else Icons.AutoMirrored.Outlined.InsertDriveFile, contentDescription = null, tint = if (e.dir) b.ink else b.muted, modifier = Modifier.size(16.dp))
        Text(e.file.name, fontSize = 13.sp, color = b.ink, fontWeight = if (e.dir) FontWeight.Medium else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
        if (details) {
            if (showSize) Text(if (e.dir) "" else fileSize(e.size), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted, maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.width(80.dp))
            Text(CodeTree.stamp(e.modified), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted, maxLines = 1, softWrap = false, textAlign = TextAlign.End,
                modifier = Modifier.width(100.dp).padding(end = 8.dp))
        }
    }
}
