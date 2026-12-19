package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import app.claudia.ChatSession
import app.claudia.Claudia
import app.claudia.KeyCombo
import app.claudia.ShortcutAction
import app.claudia.i18n.tr
import java.awt.Dimension
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.io.File
import javax.swing.JFileChooser

/*
 * Einzel-Fenster („Pop-out“): jeder ausgelöste Tab ([Claudia.detached]) bekommt ein eigenes natives Fenster im selben
 * Prozess. Es zeigt dieselbe [ChatSession] – Verlauf, Stream, Einstellungen und Design sind nicht kopiert.
 */

/** Fenstertitel eines ausgelösten Tabs. */
fun detachedTitle(title: String, index: Int): String = "CLAUDiA – " + paneTabLabel(title, index)

/** Kennung der Modell-Anzeige im Kopf eines Einzel-Fensters. */
const val DETACHED_MODEL = "Modell Einzel-Fenster"

/** Je ausgelöstem Tab ein Fenster. */
@Composable
fun ApplicationScope.DetachedWindows(app: Claudia, dark: Boolean, palette: Palette) {
    val tabs by app.sessions.collectAsState()
    val detached by app.detached.collectAsState()
    tabs.forEachIndexed { index, tab ->
        if (tab.id in detached) key(tab.id) { DetachedWindow(app, tab, index, dark, palette) }
    }
}

@Composable
private fun DetachedWindow(app: Claudia, tab: ChatSession, index: Int, dark: Boolean, palette: Palette) {
    val title by tab.title.collectAsState()
    val state = rememberWindowState(size = DpSize(760.dp, 820.dp))
    val icon = remember { BitmapPainter(Signet.icon(256).toComposeImageBitmap()) }
    var picker by remember { mutableStateOf<(() -> File?)?>(null) }
    val raise by app.raise.collectAsState()
    LaunchedEffect(raise) { if (raise.first == tab.id) state.isMinimized = false }
    Window(onCloseRequest = { app.closeDetachedWindow(tab.id) }, title = detachedTitle(title, index), icon = icon, state = state,
        onPreviewKeyEvent = { detachedKey(app, tab.id, it, picker) }) {
        window.minimumSize = Dimension(640, 560)
        WindowFocusEffect(app, tab.id, window)
        val pickFolder: () -> File? = {
            val c = JFileChooser(tab.workspace.value).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = tr("Arbeitsordner wählen") }
            if (c.showOpenDialog(window) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
        }
        picker = pickFolder
        ClaudiaTheme(dark, palette) { DetachedTabContent(app, tab, pickFolder) }
    }
}

/** Fokus eines Fensters an die App melden ([id] null = Hauptfenster) und es auf Bitte nach vorn holen. */
@Composable
fun WindowFocusEffect(app: Claudia, id: String?, window: java.awt.Window) {
    DisposableEffect(window) {
        val listener = object : WindowFocusListener {
            override fun windowGainedFocus(e: WindowEvent?) = app.windowFocused(id)
            override fun windowLostFocus(e: WindowEvent?) {}
        }
        window.addWindowFocusListener(listener)
        if (window.isFocused) app.windowFocused(id)
        onDispose { window.removeWindowFocusListener(listener) }
    }
    val raise by app.raise.collectAsState()
    LaunchedEffect(raise) { if (raise.second > 0 && raise.first == id) { window.toFront(); window.requestFocus() } }
}

/** Inhalt eines Einzel-Fensters: die vollständige Chat-Ansicht des Tabs samt seinen Dialogen. */
@Composable
fun DetachedTabContent(app: Claudia, tab: ChatSession, pickFolder: () -> File?) {
    val host by app.overlayHost.collectAsState()
    ProvideBackdrop(app) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(8.dp)) {
            ChatPane(app, Modifier.fillMaxSize(), tab = tab, header = { DetachedHead(app, tab) }, primary = false, detached = true)
            if (host == tab.id) OverlayLayers(app)
        }
        ConfirmDialog(app, tab)
        CloseBusyTabDialog(app, window = tab.id)
        TabPrefsDialog(app, pickFolder, window = tab.id)
    }
}

/** Kopf eines Einzel-Fensters: Status, Tab-Name (umbenennbar) und Modell (Klick öffnet die Tab-Einstellungen). */
@Composable
private fun RowScope.DetachedHead(app: Claudia, tab: ChatSession) {
    val b = LocalBauhaus.current
    val tabs by app.sessions.collectAsState()
    val title by tab.title.collectAsState()
    val busy by tab.busy.collectAsState()
    val pending by tab.pending.collectAsState()
    val model by tab.model.collectAsState()
    val routerOn by tab.routerOn.collectAsState()
    val routed by tab.routedModel.collectAsState()
    var renaming by remember { mutableStateOf(false) }
    val label = paneTabLabel(title, tabs.indexOfFirst { it.id == tab.id }.coerceAtLeast(0))
    val status = when { pending != null -> ChatSession.Status.WAITING; busy -> ChatSession.Status.WORKING; else -> ChatSession.Status.IDLE }
    Row(Modifier.weight(1f).height(TAB_HEIGHT).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (status == ChatSession.Status.IDLE) Tip(tr("bereit")) { Box(Modifier.size(8.dp).border(1.dp, b.muted, RectangleShape)) }
        else TabStatusMark(status)
        Spacer(Modifier.width(7.dp))
        if (renaming) TabNameEditor(app, tab, 170.dp) { renaming = false }
        else Text(label, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 220.dp).clickable { renaming = true }.semantics { contentDescription = TAB_EDIT + title })
        QueueBadge(tab, title)
        Spacer(Modifier.width(10.dp))
        val m = if (routerOn) routed ?: model else model
        Text(m?.let { (if (routerOn) tr("Lokal-Router") + " → " else "") + it.id } ?: tr("kein Modell"), fontSize = 11.sp, color = b.muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).clickable { app.openTabPrefs(tab.id) }.semantics { contentDescription = DETACHED_MODEL })
    }
}

/**
 * Tasten eines Einzel-Fensters: Esc schließt zuerst dessen Dialog, Strg+W gibt das Fenster auf, die Modell-Wahl öffnet die
 * Tab-Einstellungen (die Modell-Leiste gibt es nur im Hauptfenster); alles übrige wie im Hauptfenster ([handleShortcut]).
 */
fun detachedKey(app: Claudia, id: String, e: KeyEvent, pickFolder: (() -> File?)? = null): Boolean =
    (e.type == KeyEventType.KeyDown && detachedKey(app, id, e.key, e.isCtrlPressed, e.isAltPressed, e.isShiftPressed, e.isMetaPressed)) ||
        handleShortcut(app, e, pickFolder)

/** Nur die Sonderfälle des Einzel-Fensters (ohne Ereignis-Objekt, auch für Tests); false = normales Kürzel. */
fun detachedKey(app: Claudia, id: String, key: Key, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false, meta: Boolean = false): Boolean {
    if (app.shortcutRecording) return false
    val plain = !ctrl && !alt && !shift && !meta
    if (plain && key == Key.Escape) {
        if (app.closeAsk.value == id) { app.resolveCloseTab(id, Claudia.CloseChoice.KEEP); return true }
        if (app.prefsFor.value == id) { app.closeTabPrefs(); return true }
    }
    if (ctrl && !alt && !shift && key == Key.W) { app.closeDetachedWindow(id); return true }
    val bound = keyName(key)?.let { app.shortcuts.match(KeyCombo(it, ctrl, meta, alt, shift)) }
    if (bound == ShortcutAction.MODEL_PICKER || (alt && !ctrl && !shift && !meta && key == Key.M)) { app.openTabPrefs(id); return true }
    return false
}
