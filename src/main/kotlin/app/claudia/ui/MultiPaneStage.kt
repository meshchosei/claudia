package app.claudia.ui

import app.claudia.ShortcutAction
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import app.claudia.ChatSession
import app.claudia.Claudia
import app.claudia.MAX_TABS
import app.claudia.PaneLayout
import app.claudia.WorkStage
import app.claudia.i18n.tr
import java.io.File

/*
 * v0.9.35: Multi-Tab-Arbeitsmodus. Die Chat-Bühne zeigt 1, 2 oder 3 Tabs nebeneinander bzw. 4 im 2×2-Raster; jede Kachel
 * ist ein vollwertiges [ChatPane] mit eigenem Kachel-Kopf (Tab-Wähler, Live-Punkt, Modell), Verlauf und Eingabefeld.
 * Der Zustand (Layout, Arbeitsmodus, Seitenleiste, Tab je Kachel) liegt in [WorkStage] (`app.stage`).
 */

/** Kennungen (Barrierefreiheit/Tests). */
const val STAGE = "Chat-Bühne: "
const val PANE_PREFIX = "Kachel "
const val PANE_PICKER = "Tab-Wähler Kachel "
const val PANE_PICK = "Tab in Kachel legen: "
const val PANE_NEW_TAB = "Neuer Tab in Kachel "
const val PANE_MODEL = "Modell Kachel "
const val PANE_LIVE = "Live-Status Kachel "
const val LAYOUT_PREFIX = "Layout "
const val SIDE_TOGGLE = "Seitenleiste ein-/ausklappen"
const val PANE_CLOSE = "Kachel schließen "
const val PANE_MOVE_LEFT = "Kachel nach links verschieben "
const val PANE_TITLEBAR = "Titelleiste Kachel "
const val PANE_RESTORE = "Benannten Tab wiederherstellen in Kachel "
const val PANE_RESTORE_ENTRY = "In Kachel wiederherstellen: "
const val FOLDER_BUTTON = "Arbeitsordner schnell wechseln"
const val FOLDER_POPUP = "Ordner-Fenster"
const val FOLDER_FIELD = "Ordner-Pfad"
const val FOLDER_APPLY = "Ordner übernehmen"
const val FOLDER_ENTRY = "Ordner: "
const val FOLDER_PICK = "Ordner wählen"
const val FOLDER_ERROR = "Ordner-Fehler"
const val STAGE_CONTROLS = "Layout-Wahl"
const val SIDE_RAIL = "Schmale Seitenleiste"

/** Breite der eingeklappten Seitenleiste (nur Symbole). */
val SIDE_RAIL_WIDTH = 46.dp

/** Abstand zwischen zwei Kacheln; getrennt werden sie allein durch ihre eigenen 1-px-Rahmen. */
val PANE_GAP = 9.dp

/** Anzeigename eines Layouts (Tooltip). */
fun layoutName(l: PaneLayout): String = when (l) {
    PaneLayout.ONE -> "Einzelansicht"
    PaneLayout.TWO -> "2 Tabs nebeneinander"
    PaneLayout.THREE -> "3 Tabs nebeneinander"
    PaneLayout.GRID -> "4 Tabs im 2×2-Raster"
}

/** Tab-Titel wie in der Tab-Leiste: automatische Titel „Chat“ erscheinen als „GESPRÄCH n“. */
fun paneTabLabel(title: String, index: Int): String =
    if (title == "Chat" || title.startsWith("Chat ")) (if (index == 0) tr("GESPRÄCH") else "${tr("GESPRÄCH")} ${index + 1}") else title

/**
 * Chat-Bühne: in der Einzelansicht der angezeigte Tab (mit Tab-Leiste), sonst [PaneLayout.cols] × [PaneLayout.rows]
 * Kacheln. Belegung: [WorkStage.resolve] (angezeigter Tab immer sichtbar, freie Kacheln mit weiteren Tabs aufgefüllt).
 */
@Composable
fun MultiPaneStage(app: Claudia, modifier: Modifier = Modifier) {
    val layout by app.stage.layout.collectAsState()
    val tabs by app.sessions.collectAsState()
    val active by app.activeTab.collectAsState()
    if (layout == PaneLayout.ONE) {
        Box(modifier.semantics { contentDescription = STAGE + layout.label }) {
            key(active.id) { ChatPane(app, Modifier.fillMaxSize(), tab = active) }
        }
        return
    }
    val assigned by app.stage.assigned.collectAsState()
    val vacated by app.stage.vacated.collectAsState()
    val shown = WorkStage.resolve(layout, assigned, tabs.map { it.id }, active.id, app.stage.focus, vacated)
    LaunchedEffect(shown, active.id) { app.stage.keep(shown, active.id) }
    Column(modifier.semantics { contentDescription = STAGE + layout.label }) {
        for (r in 0 until layout.rows) {
            if (r > 0) Spacer(Modifier.height(PANE_GAP))
            Row(Modifier.weight(1f).fillMaxWidth()) {
                for (c in 0 until layout.cols) {
                    val i = r * layout.cols + c
                    if (c > 0) Spacer(Modifier.width(PANE_GAP))
                    val s = shown.getOrNull(i)?.let { id -> tabs.firstOrNull { it.id == id } }
                    Box(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = PANE_PREFIX + (i + 1) }) {
                        if (s == null) EmptyPane(app, i, shown)
                        else key(s.id) {
                            ChatPane(app, Modifier.fillMaxSize(), tab = s, header = { PaneHead(app, s, i, shown) },
                                highlight = s === active, primary = i == 0, tile = i + 1, onMoveLeft = { app.stage.moveLeft(i, shown) })
                        }
                    }
                }
            }
        }
    }
}

/** Kachel-Kopf: Live-Punkt, Tab-Wähler (▾, jeder offene Tab oder ein neuer), aktuelles Modell des Tabs. */
@Composable
private fun RowScope.PaneHead(app: Claudia, tab: ChatSession, pane: Int, shown: List<String?>) {
    val b = LocalBauhaus.current
    val tabs by app.sessions.collectAsState()
    val title by tab.title.collectAsState()
    val busy by tab.busy.collectAsState()
    val pending by tab.pending.collectAsState()
    val unseen by tab.unseen.collectAsState()
    val model by tab.model.collectAsState()
    val routerOn by tab.routerOn.collectAsState()
    val routed by tab.routedModel.collectAsState()
    val status = when { pending != null -> ChatSession.Status.WAITING; busy -> ChatSession.Status.WORKING; unseen -> ChatSession.Status.DONE; else -> ChatSession.Status.IDLE }
    var open by remember { mutableStateOf(false) }
    var popover by remember { mutableStateOf(false) }
    val index =tabs.indexOfFirst { it.id == tab.id }.coerceAtLeast(0)
    Row(Modifier.weight(1f).height(TAB_HEIGHT).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        // Live-Punkt: immer da (leer = bereit), blau pulsierend = streamt/arbeitet, gelb = Freigabe, grün = neu fertig
        Box(Modifier.semantics { contentDescription = PANE_LIVE + (pane + 1) + ": " + status.name }) {
            if (status == ChatSession.Status.IDLE) Tip(tr("bereit")) { Box(Modifier.size(8.dp).border(1.dp, b.muted, RectangleShape)) }
            else TabStatusMark(status)
        }
        Spacer(Modifier.width(7.dp))
        var renaming by remember { mutableStateOf(false) }
        val named by tab.named.collectAsState()
        if (renaming) TabNameEditor(app, tab, 170.dp) { renaming = false }
        else Box {
            TabTokenTooltip(tab, paneTabLabel(title, index), show = !open && !popover) {
                Row(Modifier.clickable { open = true }.semantics { contentDescription = PANE_PICKER + (pane + 1); role = Role.DropdownList }
                    .padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(paneTabLabel(title, index), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.widthIn(max = 200.dp))
                    Text(" ▾", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            DropdownMenu(open, { open = false }) {
                tabs.forEachIndexed { idx, s ->
                    val t by s.title.collectAsState()
                    val where = shown.indexOf(s.id).takeIf { it >= 0 && it != pane }?.let { "  ·  " + tr("Kachel {0}", it + 1) }.orEmpty()
                    DropdownMenuItem(text = {
                        Text(paneTabLabel(t, idx) + where, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (s.id == tab.id) FontWeight.Bold else FontWeight.Normal)
                    }, onClick = { open = false; app.stage.assign(pane, s.id, shown); app.selectTab(s.id) },
                        modifier = Modifier.semantics { contentDescription = PANE_PICK + paneTabLabel(t, idx) })
                }
                if (tabs.size < MAX_TABS) DropdownMenuItem(text = { Text("+ " + tr("Neuer Chat-Tab"), fontSize = 12.sp) },
                    onClick = { open = false; newTabIn(app, pane, shown) }, modifier = Modifier.semantics { contentDescription = PANE_NEW_TAB + (pane + 1) })
            }
        }
        QueueBadge(tab, title)
        SmallIcon(Icons.Filled.Edit, tr(TAB_RENAME_TIP), MaterialTheme.colorScheme.onSurface, size = 12.dp, id = TAB_EDIT + title) {
            app.selectTab(tab.id); renaming = true
        }
        if (named) SmallIcon(Icons.Filled.Settings, tr(TAB_PREFS_TIP), MaterialTheme.colorScheme.onSurface, size = 12.dp, id = TAB_PREFS + title) {
            app.selectTab(tab.id); app.openTabPrefs(tab.id)
        }
        // Token-Zähler der Kachel; Klick öffnet Reset und Warnlimit
        Box {
            TabTokenTooltip(tab, paneTabLabel(title, index), show = !open && !popover) {
                TabTokenBadge(tab, PANE_PREFIX + (pane + 1)) { app.selectTab(tab.id); popover = true }
            }
            TabPopover(app, tab, popover, onClose = { popover = false })
        }
        Spacer(Modifier.width(8.dp))
        val m = if (routerOn) routed ?: model else model
        Text(m?.let { (if (routerOn) tr("Lokal-Router") + " → " else "") + it.id } ?: tr("kein Modell"), fontSize = 11.sp, color = b.muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { contentDescription = PANE_MODEL + (pane + 1) })
    }
}

/** Neuen Chat-Tab öffnen und direkt in Kachel [pane] legen. */
private fun newTabIn(app: Claudia, pane: Int, shown: List<String?>) {
    if (app.sessions.value.size >= MAX_TABS) return
    val s = app.newTab()
    app.stage.assign(pane, s.id, shown)
    app.requestInputFocus()
}

/** Freie Kachel (ohne Tab, also auch ohne Eingabefeld): Hinweis, „+ Neuer Chat-Tab“ und benannte Tabs wiederherstellen. */
@Composable
private fun EmptyPane(app: Claudia, pane: Int, shown: List<String?>) {
    val b = LocalBauhaus.current
    val tabs by app.sessions.collectAsState()
    Box(Modifier.fillMaxSize().border(1.dp, b.line, Square).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(tr("Kachel ist leer"), fontSize = 12.sp, color = b.muted)
            Spacer(Modifier.height(10.dp))
            CalmButton("+ " + tr("Neuer Chat-Tab"), b.accent, Modifier.semantics { contentDescription = PANE_NEW_TAB + (pane + 1) },
                enabled = tabs.size < MAX_TABS) { newTabIn(app, pane, shown) }
            Spacer(Modifier.height(8.dp))
            val closed by app.namedTabs.closed.collectAsState()
            var open by remember { mutableStateOf(false) }
            Box {
                CalmButton(tr("Tab wiederherstellen"), null, Modifier.semantics { contentDescription = PANE_RESTORE + (pane + 1) },
                    enabled = closed.isNotEmpty() && tabs.size < MAX_TABS) { open = true }
                DropdownMenu(open, { open = false }) {
                    closed.forEach { e ->
                        DropdownMenuItem(text = { Text(e.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = {
                            open = false
                            app.restoreNamedTab(e.name)?.let { app.stage.assign(pane, it.id, shown); app.requestInputFocus() }
                        }, modifier = Modifier.semantics { contentDescription = PANE_RESTORE_ENTRY + e.name })
                    }
                }
            }
        }
    }
}

/**
 * Die vier Layout-Symbole: ausgeklappt nebeneinander in der Kopfzeile der Seitenleiste, eingeklappt ([vertical])
 * untereinander in der schmalen Symbol-Leiste.
 */
@Composable
fun StageControls(app: Claudia, vertical: Boolean = false) {
    val layout by app.stage.layout.collectAsState()
    val keys by app.shortcuts.state.collectAsState()
    val ink = MaterialTheme.colorScheme.onSurface
    val chips: @Composable () -> Unit = {
        PaneLayout.entries.forEach { l ->
            val on = l == layout
            StageChip(on, withKeys(tr(layoutName(l)), keys.bindings[layoutAction(l)]), LAYOUT_PREFIX + l.label, { app.stage.setLayout(l) }) { layoutGlyph(l, if (on) ink else ink.copy(alpha = 0.55f)) }
        }
    }
    val tag = Modifier.semantics { contentDescription = STAGE_CONTROLS }
    if (vertical) Column(tag, verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) { chips() }
    else Row(tag, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) { chips() }
}

/** Seitenleisten-Symbol (wie in Chrome): steht oben an der rechten Leiste, ein- wie ausgeklappt. */
@Composable
fun SideToggle(app: Claudia) {
    val side by app.stage.sideOpen.collectAsState()
    val keys by app.shortcuts.state.collectAsState()
    val ink = MaterialTheme.colorScheme.onSurface
    StageChip(false, withKeys(tr(if (side) "Seitenleiste einklappen" else "Seitenleiste ausklappen"), keys.bindings[ShortcutAction.TOGGLE_SIDEBAR]), SIDE_TOGGLE, { app.stage.toggleSide() }) { sidebarGlyph(side, ink) }
}

/** Eingeklappte Seitenleiste: schmale Symbol-Spalte am rechten Rand – Aufklappen, Arbeitsordner, Layouts 1 · 2 · 3 · 2×2. */
@Composable
fun SideRail(app: Claudia, pickFolder: () -> File?, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val onePx = with(LocalDensity.current) { 1f.toDp() }
    Row(modifier.width(SIDE_RAIL_WIDTH).background(MaterialTheme.colorScheme.surfaceVariant).semantics { contentDescription = SIDE_RAIL }) {
        Box(Modifier.width(onePx).fillMaxHeight().background(b.line))
        // Blasen links neben die Leiste: darunter lägen sie auf dem nächsten Symbol
        androidx.compose.runtime.CompositionLocalProvider(LocalTipBeside provides true) {
            Column(Modifier.weight(1f).fillMaxHeight().padding(top = 14.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SideToggle(app)
                Box(Modifier.width(22.dp).height(onePx).background(b.line))
                FolderQuickButton(app, pickFolder)
                Box(Modifier.width(22.dp).height(onePx).background(b.line))
                StageControls(app, vertical = true)
                ChannelRailIcons(app)
            }
        }
    }
}

/**
 * Blatt-Umrisse im Stil des Kopieren-Symbols: 1 Blatt, 2 bzw. 3 versetzt gestapelte Blätter, 2×2 vier gleiche Quadrate.
 * Nur Konturen (1,5 dp), keine Füllung; von den hinteren Blättern ist nur der überstehende Rand gezeichnet.
 */
private fun DrawScope.layoutGlyph(l: PaneLayout, color: Color) {
    val line = Stroke(1.5.dp.toPx())
    if (l == PaneLayout.GRID) {
        val gap = 3.dp.toPx()
        val side = (minOf(size.width, size.height) - gap) / 2
        val left = (size.width - 2 * side - gap) / 2
        val top = (size.height - 2 * side - gap) / 2
        for (r in 0..1) for (c in 0..1) drawRect(color, Offset(left + c * (side + gap), top + r * (side + gap)), Size(side, side), style = line)
        return
    }
    val sheets = l.panes
    val step = 2.75.dp.toPx()
    val w = (if (sheets == 1) 10.dp else 9.dp).toPx()
    val h = (if (sheets == 1) 13.dp else 10.5.dp).toPx()
    val left = (size.width - w - step * (sheets - 1)) / 2
    val top = (size.height - h - step * (sheets - 1)) / 2
    for (i in 0 until sheets - 1) {
        val x = left + i * step
        val y = top + i * step
        drawPath(Path().apply { moveTo(x + step, y + h); lineTo(x, y + h); lineTo(x, y); lineTo(x + w, y); lineTo(x + w, y + step) }, color, style = line)
    }
    drawRect(color, Offset(left + step * (sheets - 1), top + step * (sheets - 1)), Size(w, h), style = line)
}

/** Rechteck mit abgetrennter rechter Leiste (wie in Chrome); ausgeklappt ist die Leiste gefüllt. */
private fun DrawScope.sidebarGlyph(open: Boolean, color: Color) {
    val line = 1.5.dp.toPx()
    val top = 2.dp.toPx()
    val h = size.height - 2 * top
    val x = size.width * 0.64f
    drawRect(color, Offset(0f, top), Size(size.width, h), style = Stroke(line))
    drawLine(color, Offset(x, top), Offset(x, top + h), line)
    if (open) drawRect(color, Offset(x, top), Size(size.width - x, h))
}

private fun DrawScope.folderGlyph(color: Color) {
    val line = Stroke(1.5.dp.toPx())
    val top = 2.dp.toPx()
    val bottom = size.height - top
    val tab = top + (bottom - top) * 0.22f
    drawPath(Path().apply {
        moveTo(0f, top); lineTo(size.width * 0.4f, top); lineTo(size.width * 0.52f, tab); lineTo(size.width, tab)
        lineTo(size.width, bottom); lineTo(0f, bottom); close()
    }, color, style = line)
}

/** Kleiner, rahmenloser Symbol-Schalter: gewählt = dezent hinterlegt mit feiner Akzentlinie darunter. */
@Composable
private fun StageChip(selected: Boolean, tooltip: String, desc: String, onClick: () -> Unit, glyph: DrawScope.() -> Unit) {
    val b = LocalBauhaus.current
    Tip(tooltip) {
        Box(Modifier.size(width = 30.dp, height = 28.dp)
            .background(if (selected) b.ink.copy(alpha = 0.09f) else Color.Transparent, RectangleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = desc; this.selected = selected; role = Role.Button },
            contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(width = 16.dp, height = 17.dp), glyph)
            if (selected) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).background(b.accent))
        }
    }
}

/** Ordner-Symbol: kleines Fenster zum schnellen Wechseln des Arbeitsordners des angezeigten Tabs. */
@Composable
private fun FolderQuickButton(app: Claudia, pickFolder: () -> File?) {
    val b = LocalBauhaus.current
    val ws by app.workspace.collectAsState()
    val busy by app.busy.collectAsState()
    val ink = MaterialTheme.colorScheme.onSurface
    var open by remember { mutableStateOf(false) }
    Box {
        StageChip(open, withKeys(tr("Arbeitsordner wechseln"), ShortcutOverview.OPEN_FOLDER) + ": " + ws.path, FOLDER_BUTTON, { open = true }) {
            folderGlyph(ink)
        }
        DropdownMenu(open, { open = false }, modifier = Modifier.widthIn(min = 340.dp, max = 440.dp)) {
            var path by remember(ws) { mutableStateOf(ws.path) }
            var error by remember(ws) { mutableStateOf<String?>(null) }
            fun go(dir: File) {
                if (app.busy.value) return
                if (!dir.isAbsolute || !dir.isDirectory) { error = tr("Ordner nicht gefunden: {0}", dir.path); return }
                app.setWorkspace(dir); open = false
            }
            fun typed() {
                val p = path.trim()
                go(File(if (p == "~" || p.startsWith("~/")) System.getProperty("user.home") + p.drop(1) else p))
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { contentDescription = FOLDER_POPUP },
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("ARBEITSORDNER"), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                if (busy) Text(tr("Der Tab arbeitet gerade – den Arbeitsordner erst danach ändern."), fontSize = 11.sp, color = b.red)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TinyField(path, { path = it; error = null }, FOLDER_FIELD, 300.dp, onEnter = ::typed)
                    TinyButton(tr("Wechseln"), FOLDER_APPLY, enabled = !busy, onClick = ::typed)
                }
                error?.let { Text(it, fontSize = 11.sp, color = b.red, modifier = Modifier.semantics { contentDescription = FOLDER_ERROR }) }
                recentFolders(app).filter { it != ws }.forEach { dir ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { go(dir) }.semantics { contentDescription = FOLDER_ENTRY + dir.path }
                        .padding(vertical = 3.dp)) {
                        Text(dir.name.ifEmpty { dir.path }, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                        Text(dir.parent.orEmpty(), fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TinyButton(tr("Ordner wählen …"), FOLDER_PICK, enabled = !busy) { pickFolder()?.let(::go) }
            }
        }
    }
}

/** Ordner der offenen und geschlossenen benannten Tabs, dazu der Home-Ordner (höchstens 8). */
private fun recentFolders(app: Claudia): List<File> =
    (app.sessions.value.map { it.workspace.value } +
        app.namedTabs.closed.value.mapNotNull { it.state.optString("workspace").takeIf { p -> p.isNotBlank() }?.let(::File) } +
        File(System.getProperty("user.home")))
        .filter { it.isDirectory }.distinct().take(8)

/**
 * Fensterlage zum Arbeitsmodus: an → maximiert (vorherige Lage gemerkt), aus → zurück zur gemerkten Lage. Liefert
 * (neue Lage, gemerkte Lage); null als neue Lage = nichts ändern.
 */
fun workModePlacement(on: Boolean, current: WindowPlacement, saved: WindowPlacement?): Pair<WindowPlacement?, WindowPlacement?> = when {
    on -> WindowPlacement.Maximized to (saved ?: current)
    saved != null -> saved to null
    else -> null to null
}

/** Fenster (Main.kt) folgt dem Arbeitsmodus: maximieren beim Einschalten, beim Ausschalten wieder normale Größe. */
@Composable
fun WorkModeWindowEffect(stage: WorkStage, state: WindowState) {
    val on by stage.workMode.collectAsState()
    var saved by remember { mutableStateOf<WindowPlacement?>(null) }
    LaunchedEffect(on) {
        val (next, keep) = workModePlacement(on, state.placement, saved)
        saved = keep
        next?.let { state.placement = it }
    }
}
