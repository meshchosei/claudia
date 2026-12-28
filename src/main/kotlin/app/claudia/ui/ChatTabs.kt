package app.claudia.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.ChatSession
import app.claudia.Claudia
import app.claudia.MAX_TABS
import app.claudia.i18n.tr
import kotlinx.coroutines.launch

// Chat-Tabs in der Kopfleiste.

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
internal fun ChatTabsInline(app: Claudia, modifier: Modifier = Modifier) {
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
