package app.claudia.ui

import kotlin.math.roundToInt
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Slider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.KeyCombo
import app.claudia.Schedule
import app.claudia.ShortcutAction
import app.claudia.ShortcutPreset
import app.claudia.core.BackdropPosition
import app.claudia.core.Config
import app.claudia.i18n.tr

/** Kennungen (Tests, Barrierefreiheit). */
const val SCHED_ADD = "+ Neue geplante Aufgabe"
const val SCHED_NAME = "Name der Aufgabe"
const val SCHED_PROMPT = "Prompt der Aufgabe"
const val SCHED_TARGET = "Ziel-Instanz"
const val SCHED_TARGET_ITEM = "Ziel: "
const val SCHED_TIME = "Uhrzeit (HH:MM)"
const val SCHED_END = "Ende (HH:MM)"
const val SCHED_MODE = "Zeitmodus: "
const val SCHED_DAYS = "Tage: "
const val SCHED_CLONE = "Auslösender Klon"
const val SCHED_CLONE_ITEM = "Auslöser-Klon: "
const val SCHED_SAVE_BTN = "Aufgabe speichern"
const val SCHED_CANCEL = "Bearbeiten abbrechen"
const val SCHED_ERROR = "Zeitplan-Fehler"
const val SCHED_ROW = "Geplante Aufgabe: "
const val SCHED_TOGGLE = "Aktiv: "
const val SCHED_RUN = "Jetzt ausführen: "
const val SCHED_EDIT = "Aufgabe bearbeiten: "
const val SCHED_DELETE = "Aufgabe löschen: "
const val SCHED_INFO = "Zeitplan-Meldung"
const val LOCAL_TARGET_LABEL = "Mutter (lokal)"

const val SHORTCUT_PRESET = "Kürzel-Vorgabe: "
const val SHORTCUT_RESET = "Auf Standard zurücksetzen"
const val SHORTCUT_ROW = "Kürzel: "
const val SHORTCUT_KEY = "Kürzel aufzeichnen: "
const val SHORTCUT_CONFLICT = "Doppelbelegung: "
const val SHORTCUT_ERROR = "Kürzel-Fehler"
const val SCHED_HINT = "Automationen laufen einmal pro Tag – zur festen Uhrzeit oder irgendwann im Zeitbereich, sobald CLAUDiA frei ist. Auch headless auf Klonen. Aufgaben auf der Mutter können auch bei jedem Ergebnis eines Klons anlaufen. Ergebnisse erscheinen im Verlauf mit [Zeitplan · Name]."
const val SHORTCUT_HINT = "Kürzel stehen nicht auf den Knöpfen, sondern in deren Tooltips. Zum Ändern auf eine Taste klicken und die neue Kombination drücken (schaltet auf „Individuell“). Fest: F2 Einstellungen, Alt+M Modell-Auswahl, Strg+O Ordner, Strg+R Modelle neu laden."

/** 2. Befehle & Zeitplan: geplante Aufgaben und eigene /befehle im Überblick. */
@Composable
fun CommandsPage(app: Claudia) {
    ScheduleSection(app)
    val b = LocalBauhaus.current
    SectionBlock("EIGENE BEFEHLE", b.yellow) {
        val cmds = remember { runCatching { app.slash.list() }.getOrDefault(emptyList()) }
        if (cmds.isEmpty()) Text(tr("Noch keine eigenen /befehle."), fontSize = 12.sp, color = b.muted)
        cmds.forEach { c ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("/" + c.name, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(180.dp))
                Text(if (c.project) tr("Projekt") else tr("global"), fontSize = 11.sp, color = b.muted)
            }
        }
        Text(tr("Ablage: ~/.config/claudia/commands/ (global) bzw. <Arbeitsordner>/.claudia/commands/ – Aufruf mit /name im Eingabefeld."),
            fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Geplante Aufgaben: Liste mit Aktiv-Schalter, ▶ Jetzt ausführen, Bearbeiten, Löschen; darunter das Formular. */
@Composable
fun ScheduleSection(app: Claudia) {
    val b = LocalBauhaus.current
    val list by app.schedules.list.collectAsState()
    var editing by remember { mutableStateOf<Schedule?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    SectionBlock("ZEITPLAN", b.blue, trailing = {
        if (editing == null) RowButton(tr(SCHED_ADD), SCHED_ADD) { editing = Schedule(Schedule.newId(), "", "") ; info = null }
    }) {
        Text(tr(SCHED_HINT), fontSize = 12.sp, color = b.muted)
        Spacer(Modifier.height(8.dp))
        if (list.isEmpty() && editing == null) Text(tr("Noch keine geplanten Aufgaben."), fontSize = 12.sp, color = b.muted)
        list.forEach { s ->
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).border(1.dp, b.line.copy(alpha = 0.5f), CALM_SHAPE).padding(10.dp)
                .semantics(mergeDescendants = false) { contentDescription = SCHED_ROW + s.name }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(14.dp).border(1.5.dp, b.muted).background(if (s.enabled) b.green else Color.Transparent)
                        .semantics { contentDescription = SCHED_TOGGLE + s.name; selected = s.enabled }
                        .clickable { app.schedules.setEnabled(s.id, !s.enabled) })
                    Spacer(Modifier.width(8.dp))
                    Text(s.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text((if (s.mode == Schedule.Mode.RESULT) "" else tr(s.mode.label) + " · ") +
                        s.whenText().substringBeforeLast(" · ") + " · " + tr(s.days.label), fontSize = 12.sp, color = b.muted)
                }
                Text(tr("Ziel: {0}", targetLabel(s.target)) + "  ·  " + s.prompt.lineSequence().first().take(100), fontSize = 12.sp, color = b.muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                if (s.lastRunDate != null || s.lastResult != null)
                    Text(listOfNotNull(s.lastRunDate?.let { tr("Zuletzt: {0}", it) }, s.lastResult).joinToString("  ·  "), fontSize = 11.sp, color = b.muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RowButton(tr("▶ Jetzt ausführen"), SCHED_RUN + s.name, b.green) {
                        info = if (app.runSchedule(s, manual = true)) tr("„{0}“ gestartet – Ergebnis im Verlauf.", s.name)
                            else tr("„{0}“: CLAUDiA ist gerade beschäftigt oder hat kein Modell.", s.name)
                    }
                    RowButton(tr("Bearbeiten"), SCHED_EDIT + s.name) { editing = s; info = null }
                    Spacer(Modifier.weight(1f))
                    RowButton(tr("Löschen"), SCHED_DELETE + s.name, b.red) { app.schedules.delete(s.id); if (editing?.id == s.id) editing = null }
                }
            }
        }
        info?.let { Text(it, fontSize = 12.sp, color = b.muted, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = SCHED_INFO }) }
        editing?.let { e -> ScheduleForm(app, e, onDone = { editing = null }) }
    }
}

/** Anzeigename eines Ziels: `local` → „Mutter (lokal)“, Klon → Anzeigename/Hostname, sonst wie eingetragen. */
@Composable
private fun targetLabel(t: String): String = if (t.isBlank() || t == Schedule.LOCAL) tr(LOCAL_TARGET_LABEL) else t

@Composable
private fun ScheduleForm(app: Claudia, start: Schedule, onDone: () -> Unit) {
    val b = LocalBauhaus.current
    var name by remember(start.id) { mutableStateOf(start.name) }
    var prompt by remember(start.id) { mutableStateOf(start.prompt) }
    var target by remember(start.id) { mutableStateOf(start.target) }
    var mode by remember(start.id) { mutableStateOf(start.mode) }
    var time by remember(start.id) { mutableStateOf(start.time) }
    var end by remember(start.id) { mutableStateOf(start.end.ifBlank { "" }) }
    var days by remember(start.id) { mutableStateOf(start.days) }
    var clone by remember(start.id) { mutableStateOf(start.clone) }
    var cloneOpen by remember { mutableStateOf(false) }
    var error by remember(start.id) { mutableStateOf<String?>(null) }
    var targetOpen by remember { mutableStateOf(false) }
    val peers by app.peers.peers.collectAsState()
    Column(Modifier.fillMaxWidth().padding(top = 10.dp).border(1.dp, b.blue, CALM_SHAPE).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr(if (app.schedules.get(start.id) == null) "NEUE AUFGABE" else "AUFGABE BEARBEITEN"), fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
        CompactField(name, { name = it }, Modifier.fillMaxWidth().semantics { contentDescription = SCHED_NAME }, singleLine = true,
            placeholder = { Text(tr("Name, z. B. Wetter Shanghai"), fontSize = 13.sp) })
        CompactField(prompt, { prompt = it }, Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 160.dp).semantics { contentDescription = SCHED_PROMPT },
            placeholder = { Text(tr("Prompt, z. B. Wie ist das Wetter in Shanghai?"), fontSize = 13.sp) })
        // Ziel-Instanz
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Ziel-Instanz"), fontSize = 12.sp, color = b.muted, modifier = Modifier.width(110.dp))
            Box {
                Row(Modifier.border(1.dp, b.line, CALM_SHAPE).clickable { targetOpen = true }.padding(horizontal = 10.dp, vertical = 8.dp)
                    .semantics { contentDescription = SCHED_TARGET }, verticalAlignment = Alignment.CenterVertically) {
                    Text(targetLabel(target), fontSize = 13.sp); Text("  ▾", fontSize = 13.sp)
                }
                DropdownMenu(targetOpen, { targetOpen = false }) {
                    DropdownMenuItem(text = { Text(tr(LOCAL_TARGET_LABEL)) }, onClick = { target = Schedule.LOCAL; targetOpen = false },
                        modifier = Modifier.semantics { contentDescription = SCHED_TARGET_ITEM + Schedule.LOCAL })
                    peers.forEach { p ->
                        val n = p.label ?: p.hostname ?: p.id
                        DropdownMenuItem(text = { Text(n + if (n != p.id) "  ·  ${p.id}" else "") }, onClick = { target = n; targetOpen = false; if (mode == Schedule.Mode.RESULT) mode = Schedule.Mode.FIXED },
                            modifier = Modifier.semantics { contentDescription = SCHED_TARGET_ITEM + n })
                    }
                }
            }
        }
        // Zeitmodus
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("Zeitmodus"), fontSize = 12.sp, color = b.muted, modifier = Modifier.width(110.dp))
            // den Klon-Auslöser gibt es nur für Aufgaben auf der Mutter
            Schedule.Mode.entries.filter { it != Schedule.Mode.RESULT || target == Schedule.LOCAL }
                .forEach { m -> Chip(tr(m.label), mode == m, SCHED_MODE + m.name) { mode = m } }
        }
        if (mode == Schedule.Mode.RESULT) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Wenn Klon"), fontSize = 12.sp, color = b.muted, modifier = Modifier.width(110.dp))
            Box {
                Row(Modifier.border(1.dp, b.line, CALM_SHAPE).clickable { cloneOpen = true }.padding(horizontal = 10.dp, vertical = 8.dp)
                    .semantics { contentDescription = SCHED_CLONE }, verticalAlignment = Alignment.CenterVertically) {
                    Text(clone.ifBlank { tr("— wählen —") }, fontSize = 13.sp); Text("  ▾", fontSize = 13.sp)
                }
                DropdownMenu(cloneOpen, { cloneOpen = false }) {
                    if (peers.isEmpty()) DropdownMenuItem(text = { Text(tr("Kein Klon verbunden")) }, onClick = { cloneOpen = false })
                    peers.forEach { p ->
                        // gemeinsamer Name (mehrere Klone auf einem Rechner) → die eindeutige ID eintragen
                        val n = (p.label ?: p.hostname)?.takeIf { x -> peers.count { (it.label ?: it.hostname) == x } == 1 } ?: p.id
                        DropdownMenuItem(text = { Text(n + if (n != p.id) "  ·  ${p.id}" else "") }, onClick = { clone = n; cloneOpen = false },
                            modifier = Modifier.semantics { contentDescription = SCHED_CLONE_ITEM + n })
                    }
                }
            }
            Text("  " + tr("ein Ergebnis liefert"), fontSize = 12.sp, color = b.muted)
        }
        if (mode != Schedule.Mode.RESULT) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr(if (mode == Schedule.Mode.RANGE) "Zeitbereich" else "Uhrzeit"), fontSize = 12.sp, color = b.muted, modifier = Modifier.width(110.dp))
            CompactField(time, { time = it.take(5) }, Modifier.width(90.dp).semantics { contentDescription = SCHED_TIME }, singleLine = true,
                placeholder = { Text("HH:MM", fontSize = 13.sp) })
            if (mode == Schedule.Mode.RANGE) {
                Text("–", fontSize = 14.sp)
                CompactField(end, { end = it.take(5) }, Modifier.width(90.dp).semantics { contentDescription = SCHED_END }, singleLine = true,
                    placeholder = { Text("HH:MM", fontSize = 13.sp) })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(tr("Tage"), fontSize = 12.sp, color = b.muted, modifier = Modifier.width(110.dp))
            Schedule.Days.entries.forEach { d -> Chip(tr(d.label), days == d, SCHED_DAYS + d.name) { days = d } }
        }
        error?.let { Text("✕ $it", color = b.red, fontSize = 12.sp, modifier = Modifier.semantics { contentDescription = SCHED_ERROR }) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RowButton(tr("Speichern"), SCHED_SAVE_BTN, b.blue) {
                val s = start.copy(name = name.trim(), prompt = prompt.trim(), target = target.ifBlank { Schedule.LOCAL }, mode = mode, time = time.trim(),
                    end = if (mode == Schedule.Mode.RANGE) end.trim() else "", days = days, clone = if (mode == Schedule.Mode.RESULT) clone else "")
                    // eine ausgeblendete, halb getippte Uhrzeit darf das Speichern nicht verhindern
                    .let { if (mode == Schedule.Mode.RESULT && !Schedule.validTime(it.time)) it.copy(time = start.time) else it }
                runCatching { app.schedules.save(s) }.onSuccess { onDone() }.onFailure { error = tr(it.message ?: "ungültig") }
            }
            RowButton(tr("Abbrechen"), SCHED_CANCEL) { onDone() }
        }
    }
}

/** Kleiner Umschalt-Chip (ruhig, ausgewählt = Akzentrahmen + fette Schrift). */
@Composable
internal fun Chip(text: String, on: Boolean, desc: String, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    // aktive Auswahl einheitlich Blau
    Box(Modifier.border(if (on) 2.dp else 1.dp, if (on) b.blue else b.line, CALM_SHAPE).background(if (on) b.blue.copy(alpha = 0.12f) else Color.Transparent, CALM_SHAPE)
        .clickable(onClick = onClick).semantics { contentDescription = desc; selected = on }.padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(text, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) b.blue else MaterialTheme.colorScheme.onSurface)
    }
}

/** 4. Oberfläche & Darstellung: Tastenkürzel (Plattform-Vorgabe, eigene Belegung per Klick + Tastendruck). */
@Composable
fun InterfacePage(app: Claudia) {
    val b = LocalBauhaus.current
    val st by app.shortcuts.state.collectAsState()
    var recording by remember { mutableStateOf<ShortcutAction?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) { onDispose { app.shortcutRecording = false } }
    BackdropBlock(app)
    SectionBlock("TASTENKÜRZEL", b.yellow) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ShortcutPreset.entries.forEach { p -> Chip(tr(p.label), st.preset == p, SHORTCUT_PRESET + p.name) { app.shortcuts.applyPreset(p); recording = null; error = null } }
            Spacer(Modifier.weight(1f))
            RowButton(tr(SHORTCUT_RESET), SHORTCUT_RESET) { app.shortcuts.reset(); recording = null; error = null }
        }
        Text(tr(SHORTCUT_HINT),
            fontSize = 11.sp, color = b.muted, modifier = Modifier.padding(vertical = 8.dp))
        val conflicts = app.shortcuts.conflicts()
        ShortcutAction.entries.forEach { a ->
            val combo = st.bindings[a]
            val clash = combo?.let { c -> conflicts[c]?.filter { it != a } }.orEmpty()
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = false) { contentDescription = SHORTCUT_ROW + a.name }) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(a.label), fontSize = 13.sp, modifier = Modifier.weight(1f))
                    KeyRecorder(app, combo, recording == a,
                        onStart = { recording = a; error = null },
                        onStop = { recording = null },
                        onCombo = { c ->
                            recording = null
                            runCatching { app.shortcuts.set(a, c) }.onFailure { error = tr(it.message ?: "ungültig") }.onSuccess { error = null }
                        }, desc = SHORTCUT_KEY + a.name)
                }
                if (clash.isNotEmpty()) Text(tr("Doppelt belegt mit: {0}", clash.joinToString { tr(it.label) }), fontSize = 11.sp, color = b.red,
                    modifier = Modifier.padding(bottom = 2.dp).semantics { contentDescription = SHORTCUT_CONFLICT + a.name })
            }
        }
        error?.let { Text("✕ $it", fontSize = 12.sp, color = b.red, modifier = Modifier.padding(top = 4.dp).semantics { contentDescription = SHORTCUT_ERROR }) }
    }
    ShortcutOverviewBlock(st.bindings)
}

const val BACKDROP_PICK = "Bild wählen …"
const val BACKDROP_STANDARD = "Standard (Tarantel)"
const val BACKDROP_OFF = "Aus"
const val BACKDROP_CHOICE = "Hintergrundbild: "
const val BACKDROP_POSITION = "Bild-Ausrichtung: "
const val BACKDROP_STATUS = "Hintergrundbild-Status"
const val BACKDROP_MAIN_ONLY = "Nur im Hauptfenster"
const val BACKDROP_HINT = "Tipp: Ein PNG mit transparentem Hintergrund (Alpha-Kanal) passt sich automatisch an Hell- und Dunkelmodus an und lässt sich sauber an jeder Ecke ausrichten."

/** Hintergrundbild: Auswahl, Ausrichtung (3×3-Raster), Größe, Deckkraft und „Nur im Hauptfenster“. Alles wirkt sofort. */
@Composable
private fun BackdropBlock(app: Claudia) {
    val b = LocalBauhaus.current
    val picker = LocalFilePicker.current
    val percent by app.backgroundOpacity.collectAsState()
    val source by app.backgroundImage.collectAsState()
    val position by app.backgroundPosition.collectAsState()
    val scale by app.backgroundScale.collectAsState()
    val mainOnly by app.backgroundMainOnly.collectAsState()
    val off = source == Config.BACKGROUND_OFF
    val standard = source == Config.BACKGROUND_STANDARD || (source == null && !java.io.File(app.config.dir, BACKDROP_FILE).isFile)
    val own = source?.takeIf { !off && !standard }?.let { java.io.File(it) }
    var error by remember { mutableStateOf<String?>(null) }
    // gespeichertes Bild verschoben oder beschädigt → Hinweis; gezeigt wird solange das Standardbild
    val broken = remember(source) { own?.let { readBackdrop(it).exceptionOrNull()?.message } }
    SectionBlock("HINTERGRUNDBILD", b.blue) {
        val choices = @Composable {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip(tr(BACKDROP_PICK), !off && !standard, BACKDROP_CHOICE + BACKDROP_PICK) {
                    FilePickers.openImage(picker) { f ->
                        readBackdrop(f).onSuccess { app.setBackgroundImage(f.absolutePath) }.exceptionOrNull()?.message.also { error = it }
                    }
                }
                Chip(tr(BACKDROP_STANDARD), standard, BACKDROP_CHOICE + BACKDROP_STANDARD) { app.setBackgroundImage(Config.BACKGROUND_STANDARD); error = null }
                Chip(tr(BACKDROP_OFF), off, BACKDROP_CHOICE + BACKDROP_OFF) { app.setBackgroundImage(Config.BACKGROUND_OFF); error = null }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 620.dp) Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                choices()
                Text(tr(BACKDROP_HINT), fontSize = 11.sp, color = b.muted, modifier = Modifier.weight(1f))
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices()
                Text(tr(BACKDROP_HINT), fontSize = 11.sp, color = b.muted)
            }
        }
        val problem = error ?: broken?.let { it + " " + tr("Das Standardbild wird gezeigt.") }
        if (problem != null) Text("✕ $problem", fontSize = 12.sp, color = b.red,
            modifier = Modifier.padding(top = 8.dp).semantics { contentDescription = BACKDROP_STATUS })
        else if (own != null) Text(own.name, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp).semantics { contentDescription = BACKDROP_STATUS })
        Spacer(Modifier.height(12.dp))
        // ohne Bild bleiben Raster und Regler sichtbar, aber gedimmt und gesperrt
        Row(Modifier.alpha(if (off) 0.4f else 1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            PositionGrid(position, enabled = !off) { app.setBackgroundPosition(it) }
            Column(Modifier.weight(1f)) {
                Text(tr("Ausrichtung") + ": " + tr(position.label), fontSize = 13.sp)
                PercentSlider(tr("Bildgröße"), scale, 25..150, BACKDROP_SCALE, enabled = !off) { app.setBackgroundScale(it) }
                PercentSlider(tr("Deckkraft"), percent, 10..100, BACKDROP_SLIDER, enabled = !off) { app.setBackgroundOpacity(it) }
            }
        }
        Row(Modifier.padding(top = 8.dp).alpha(if (off) 0.4f else 1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            SquareSwitch(tr(BACKDROP_MAIN_ONLY), mainOnly, BACKDROP_MAIN_ONLY, tr(if (mainOnly) "an" else "aus"), enabled = !off) { app.setBackgroundMainOnly(!mainOnly) }
            Text(tr("Einzel-Fenster zeigen dann nur die Grundfarbe. Hinter Code steht nie ein Bild."), fontSize = 11.sp, color = b.muted, modifier = Modifier.weight(1f))
        }
    }
}

/** Prozent-Regler in 5-%-Schritten mit Titel links und Wert rechts. */
@Composable
private fun PercentSlider(title: String, value: Int, range: IntRange, desc: String, enabled: Boolean, onChange: (Int) -> Unit) {
    val b = LocalBauhaus.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, fontSize = 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.width(76.dp))
        Slider(value.toFloat(), { onChange((it / 5f).roundToInt() * 5) }, valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first) / 5 - 1, enabled = enabled, modifier = Modifier.weight(1f).semantics { contentDescription = desc },
            colors = SliderDefaults.colors(thumbColor = b.blue, activeTrackColor = b.blue, inactiveTrackColor = b.line,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent))
        Text("$value %", fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.widthIn(min = 48.dp))
    }
}

/** Neun Kästchen für die Ausrichtung: gewählt = blau gefüllt, Tastaturfokus = kräftiger Rahmen. */
@Composable
private fun PositionGrid(selected: BackdropPosition, enabled: Boolean, onSelect: (BackdropPosition) -> Unit) {
    val b = LocalBauhaus.current
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BackdropPosition.entries.chunked(3).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                line.forEach { p ->
                    val on = p == selected
                    var focused by remember { mutableStateOf(false) }
                    Tip(tr(p.label), delayMillis = 400) {
                        Box(Modifier.size(24.dp).background(if (on) b.blue else calmFill(), Square)
                            .border(if (focused) 2.dp else 1.dp, if (focused && on) b.ink else if (on || focused) b.blue else b.muted, Square)
                            .onFocusChanged { focused = it.isFocused }
                            .semantics { contentDescription = BACKDROP_POSITION + p.label }
                            .selectable(on, enabled = enabled, role = Role.RadioButton) { onSelect(p) })
                    }
                }
            }
        }
    }
}

const val SHORTCUT_OVERVIEW = "Tastenkürzel-Übersicht"
const val SHORTCUT_OVERVIEW_GROUP = "Kürzel-Gruppe: "
const val SHORTCUT_OVERVIEW_ITEM = "Kürzel-Eintrag: "

/** v1.1.0: alle Tastenkürzel der Oberfläche, gegliedert – belegbare mit aktueller Belegung, dazu alle festen ([ShortcutOverview]). */
@Composable
fun ShortcutOverviewBlock(bindings: Map<ShortcutAction, app.claudia.KeyCombo>) {
    val b = LocalBauhaus.current
    SectionBlock("ALLE TASTENKÜRZEL", b.blue) {
        Column(Modifier.fillMaxWidth().semantics { contentDescription = SHORTCUT_OVERVIEW }) {
            ShortcutOverview.groups(bindings).forEach { g ->
                Text(tr(g.title), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = b.muted,
                    modifier = Modifier.padding(top = 10.dp, bottom = 2.dp).semantics { contentDescription = SHORTCUT_OVERVIEW_GROUP + g.title })
                g.items.forEach { i ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).semantics(mergeDescendants = true) { contentDescription = SHORTCUT_OVERVIEW_ITEM + i.label },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(tr(i.label), fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
                        Text(i.keys(), fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

/** Tasten-Feld: zeigt die Kombination; Klick → „Taste drücken …“ und die nächste Kombination wird übernommen. */
@Composable
private fun KeyRecorder(app: Claudia, combo: KeyCombo?, active: Boolean, onStart: () -> Unit, onStop: () -> Unit, onCombo: (KeyCombo) -> Unit, desc: String) {
    val b = LocalBauhaus.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(active) { app.shortcutRecording = active; if (active) runCatching { focus.requestFocus() } }
    Box(Modifier.widthIn(min = 150.dp).border(if (active) 2.dp else 1.dp, if (active) b.accent else b.line, CALM_SHAPE)
        .background(MaterialTheme.colorScheme.surface, CALM_SHAPE)
        .onPreviewKeyEvent { e ->
            if (!active || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent active
            val name = keyName(e.key) ?: return@onPreviewKeyEvent true                 // nur Modifikator gedrückt → weiter warten
            onCombo(KeyCombo(name, e.isCtrlPressed, e.isMetaPressed, e.isAltPressed, e.isShiftPressed)); true
        }
        .focusRequester(focus).onFocusChanged { if (!it.isFocused && active) onStop() }.focusable()
        .clickable { if (active) onStop() else onStart() }
        .semantics { contentDescription = desc; selected = active }.padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(if (active) tr("Taste drücken …") else combo?.let { localDisplay(it) } ?: tr("— frei —"), fontSize = 12.sp,
            fontFamily = if (active) FontFamily.Default else FontFamily.Monospace, color = if (active) b.accent else MaterialTheme.colorScheme.onSurface)
    }
}

/** Kombination in der Sprache der Oberfläche (Strg/Umschalt bzw. Ctrl/Shift). */
fun localDisplay(c: KeyCombo): String = c.display().let {
    if (app.claudia.i18n.I18n.lang == app.claudia.i18n.Lang.EN) it.replace("Strg", "Ctrl").replace("Umschalt", "Shift").replace("Leertaste", "Space")
        .replace("Bild↑", "PgUp").replace("Bild↓", "PgDn").replace("Pos1", "Home").replace("Ende", "End") else it
}
