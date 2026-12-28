package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.AgentRole
import app.claudia.Claudia
import app.claudia.Claudia.SettingsPage
import app.claudia.PromptTemplate
import app.claudia.Schedule
import app.claudia.ScheduleRules
import app.claudia.SystemDoctor
import app.claudia.agent.SessionArchive
import app.claudia.core.SetupBackup
import app.claudia.i18n.tr
import app.claudia.peer.SecureClone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/*
 * v0.9.34: Klon-Monitor, Arbeitsprofile, Komplett-Backup, Sitzungssuche/Vorlagen/Verdichten und System-Doctor.
 * Der Klon-Status hängt als kompakte Zusatzzeile ([CloneMonitorLine]) und ↻ ([CloneCheckButton]) in der bestehenden Karte
 * CLAUDiA-KLONE; ChatPane.kt ruft sonst nur [TemplateInsertEffect] (Eingabefeld) auf, die übrigen Panels hängen in
 * [SettingsLayer] an ihren Einstellungs-Seiten.
 */

/** Kennungen (Barrierefreiheit/Tests). */
const val MONITOR_ROW = "Klon-Status: "
const val MONITOR_CHECK = "Klone jetzt prüfen"
const val ROLE_PREFIX = "Arbeitsprofil: "
const val SESSION_SEARCH = "Sitzungen durchsuchen"
const val SESSION_HIT = "Sitzungstreffer"
const val TEMPLATE_USE = "Vorlage einfügen: "
const val TEMPLATE_EDIT = "Vorlage bearbeiten: "
const val TEMPLATE_EDIT_TITLE = "Titel ändern: "
const val TEMPLATE_EDIT_CONTENT = "Text ändern: "
const val TEMPLATE_EDIT_SAVE = "Änderung speichern: "
const val TEMPLATE_EDIT_CANCEL = "Bearbeiten abbrechen: "
const val TEMPLATE_DELETE = "Vorlage löschen: "
const val TEMPLATE_TITLE = "Titel der Vorlage"
const val TEMPLATE_CONTENT = "Text der Vorlage"
const val TEMPLATE_SAVE = "Vorlage speichern"
const val COMPACT_CHAT = "Verlauf verdichten"
const val DOCTOR_RUN = "System prüfen"
const val DOCTOR_ROW = "Prüfung: "

private val WHEN = DateTimeFormatter.ofPattern("EE dd.MM. HH:mm")

// ------------------------------------------------------------------ Klon-Status (in CLAUDiA-KLONE)

/** Status eines abgesicherten Klons: online (null = noch nicht geprüft), Prüfzeit, nächste geplante Aufgabe. */
data class CloneMonitorRow(val clone: SecureClone, val online: Boolean?, val checkedAt: LocalDateTime?, val next: Pair<Schedule, LocalDateTime?>?)

/** Aufgaben, die auf [c] laufen oder von seinem Ergebnis ausgelöst werden (Name, Groß-/Kleinschreibung egal). */
fun schedulesFor(c: SecureClone, list: List<Schedule>): List<Schedule> =
    list.filter { it.enabled && (it.target.equals(c.name, true) || it.clone.equals(c.name, true)) }

/** Nächste Aufgabe für [c]: früheste Zeit zuerst; reine Ergebnis-Aufgaben (ohne Zeit) danach. */
fun nextScheduleFor(c: SecureClone, list: List<Schedule>, now: LocalDateTime): Pair<Schedule, LocalDateTime?>? =
    schedulesFor(c, list).map { it to ScheduleRules.nextRun(it, now) }.minWithOrNull(compareBy(nullsLast()) { it.second })

/**
 * Status aller abgesicherten Klone nach Klon-Name (Prüfung über [Claudia.probeClone] im Hintergrund) und die Prüf-Aktion
 * für das ↻ der Karte CLAUDiA-KLONE. Ohne abgesicherte Klone: leere Map.
 */
@Composable
internal fun rememberCloneMonitor(app: Claudia): Pair<Map<String, CloneMonitorRow>, () -> Unit> {
    val clones by app.secureClones.list.collectAsState()
    val schedules by app.schedules.list.collectAsState()
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<Map<String, Pair<Boolean, LocalDateTime>>>(emptyMap()) }
    val check: () -> Unit = {
        scope.launch {
            val r = withContext(Dispatchers.IO) { clones.associate { c -> c.name to (app.probeClone(c.localPort, c.secret, c.host) to app.clock()) } }
            status = status + r
        }
    }
    LaunchedEffect(clones.map { it.name }) { if (clones.isNotEmpty()) check() }
    val now = app.clock()
    return clones.associate { c -> c.name to CloneMonitorRow(c, status[c.name]?.first, status[c.name]?.second, nextScheduleFor(c, schedules, now)) } to check
}

private val CHECKED = DateTimeFormatter.ofPattern("HH:mm:ss")

/**
 * Kompakte Zusatzzeilen unter einem Klon-Eintrag: `host:port · geprüft HH:MM:SS` und – nur wenn hier ein Auftrag für den
 * Klon geplant ist – der nächste Auftrag. Kein „Kein Auftrag geplant“: Zeitpläne können auch direkt auf dem Klon laufen.
 */
fun cloneMonitorLines(r: CloneMonitorRow): List<String> {
    val checked = r.checkedAt?.let { " · " + tr("geprüft {0}", it.format(CHECKED)) } ?: ""
    val next = r.next?.let { n -> n.second?.let { tr("Nächster Auftrag: {0} · {1}", n.first.name, it.format(WHEN)) } ?: tr("Wartet auf Ergebnis: {0}", n.first.name) }
    return listOfNotNull("${r.clone.host}:${r.clone.localPort}$checked", next)
}

/** Zusatzzeilen eines abgesicherten Klons in der Karte CLAUDiA-KLONE (Seitenleiste und Einstellungen). */
@Composable
internal fun CloneMonitorLine(r: CloneMonitorRow?, start: androidx.compose.ui.unit.Dp) {
    r ?: return
    val b = LocalBauhaus.current
    Column(Modifier.padding(start = start).semantics { contentDescription = MONITOR_ROW + r.clone.name }) {
        cloneMonitorLines(r).forEachIndexed { i, t ->
            Text(t, fontSize = 11.sp, color = if (i == 0) b.muted else b.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** ↻ oben rechts in CLAUDiA-KLONE (neben dem Einklapp-Pfeil): prüft alle Klone sofort. */
@Composable
internal fun CloneCheckButton(onClick: () -> Unit) {
    Text("↻", modifier = Modifier.semantics { contentDescription = MONITOR_CHECK }.clickable(onClick = onClick).padding(horizontal = 6.dp))
}

// ------------------------------------------------------------------ Arbeitsprofile

/** Bezeichnung des Sparmodus-Schalters (Einstellungen und Tab-Preferences). */
const val TOKEN_SAVER_LABEL = "Token-Sparmodus (ohne Werkzeuge)"
/** Globaler Sparmodus-Schalter unter den Modell-Einstellungen. */
const val TOKEN_SAVER_GLOBAL = "Token-Sparmodus global"

/** Standardvorgabe für alle Tabs; gespeichert wird weiterhin „Werkzeuge an/aus“ ([Claudia.setToolsEnabled]). */
@Composable
fun TokenSaverCard(app: Claudia) {
    val b = LocalBauhaus.current
    val tools by app.toolsEnabled.collectAsState()
    Card("CHAT", b.blue) {
        CheckRow(tr(TOKEN_SAVER_LABEL), TOKEN_SAVER_GLOBAL, tr("Standard für alle Tabs, spart ~6.000–8.000 Input-Tokens je Anfrage"), !tools) {
            app.setToolsEnabled(!app.toolsEnabled.value)
        }
        Text(tr("Das Profil „Vorsichtiger Prüfer“ arbeitet automatisch ohne Werkzeuge."), fontSize = 12.sp, color = b.muted)
    }
}

@Composable
fun AgentProfilesPanel(app: Claudia) {
    val b = LocalBauhaus.current
    val active by app.agentRole.collectAsState()
    SectionBlock("ARBEITSPROFILE", b.blue) {
        Text(tr("Das Profil legt fest, welche freigabepflichtigen Werkzeuge überhaupt nachfragen dürfen. Lesende Werkzeuge laufen immer."),
            fontSize = 12.sp, color = b.muted)
        Spacer(Modifier.height(6.dp))
        AgentRole.entries.forEach { r ->
            val on = r == active
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()
                .semantics { contentDescription = ROLE_PREFIX + r.name; selected = on }
                .clickable { if (!on) app.setAgentRole(r) }.padding(vertical = 5.dp)) {
                Box(Modifier.padding(top = 2.dp, end = 8.dp).size(14.dp).border(1.5.dp, b.muted).background(if (on) b.blue else Color.Transparent))
                Column {
                    Text(tr(r.label), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(tr(r.description), fontSize = 12.sp, color = b.muted)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Sitzungssuche, Vorlagen, Verdichten

/** Übernimmt Text aus [Claudia.insertIntoInput] (z. B. eine Prompt-Vorlage) ins Eingabefeld. */
@Composable
fun TemplateInsertEffect(app: Claudia, onInsert: (String) -> Unit) {
    val ins by app.insertText.collectAsState()
    LaunchedEffect(ins.first) { app.consumeInsert()?.let(onInsert) }
}

@Composable
fun SessionToolsPanel(app: Claudia) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<SessionArchive.Hit>?>(null) }
    SectionBlock("SITZUNGEN DURCHSUCHEN", b.yellow) {
        Text(tr("Volltextsuche über alle archivierten Gespräche (alle Wörter müssen nicht vorkommen; beste Treffer zuerst)."), fontSize = 12.sp, color = b.muted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CompactField(query, { query = it }, singleLine = true, shape = Square, colors = fieldColors(),
                label = { Text(tr("Suchbegriffe"), fontSize = 12.sp) }, modifier = Modifier.width(320.dp).semantics { contentDescription = SESSION_SEARCH })
            Button(onClick = { scope.launch { hits = withContext(Dispatchers.IO) { app.archive.search(query, 20) } } }, enabled = query.trim().length >= 2,
                shape = Square, colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent))) { Text(tr("Suchen"), fontSize = 12.sp) }
        }
        hits?.let { list ->
            Spacer(Modifier.height(6.dp))
            if (list.isEmpty()) Text(tr("Keine Treffer."), fontSize = 12.sp, color = b.muted)
            list.forEach { h ->
                Column(Modifier.padding(vertical = 3.dp).semantics { contentDescription = SESSION_HIT }) {
                    Text(java.time.Instant.ofEpochMilli(h.timeMs).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().format(WHEN) +
                        " · " + File(h.workspace).name + " · " + h.role, fontSize = 11.sp, color = b.muted)
                    Text(h.snippet, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    TemplatesBlock(app)
    Spacer(Modifier.height(12.dp))
    var compactMsg by remember { mutableStateOf<String?>(null) }
    SectionBlock("VERLAUF VERDICHTEN", b.green) {
        Text(tr("Fasst ältere Teile des aktuellen Gesprächs zu einer kurzen Zusammenfassung zusammen (Volltext landet im Sitzungsarchiv). Spart Kontext bei langen Chats; die Anzeige bleibt erhalten."),
            fontSize = 12.sp, color = b.muted)
        OutlinedButton(onClick = {
            val n = app.compactChat()
            compactMsg = if (n > 0) tr("{0} Nachrichten zusammengefasst.", n) else tr("Nichts zu verdichten (zu kurz oder gerade beschäftigt).")
        }, shape = Square, modifier = Modifier.padding(top = 6.dp).semantics { contentDescription = COMPACT_CHAT }) { Text(tr(COMPACT_CHAT), fontSize = 12.sp) }
        compactMsg?.let { Text(it, fontSize = 12.sp, color = b.muted) }
    }
}

@Composable
private fun TemplatesBlock(app: Claudia) {
    val b = LocalBauhaus.current
    val list by app.templates.list.collectAsState()
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var withRole by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }   // ID der Vorlage, die gerade bearbeitet wird
    SectionBlock("PROMPT-VORLAGEN", b.red) {
        Text(tr("„Einfügen“ übernimmt den Text ins Eingabefeld und stellt das vorgeschlagene Arbeitsprofil ein."), fontSize = 12.sp, color = b.muted)
        Spacer(Modifier.height(4.dp))
        list.forEach { t -> key(t.id) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.content.lineSequence().first().take(120) + (t.role.takeIf { it.isNotEmpty() }?.let { " · " + tr(AgentRole.parse(it).label) } ?: ""),
                        fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PanelLink(tr("Einfügen"), TEMPLATE_USE + t.title) { if (t.role.isNotEmpty()) app.setAgentRole(AgentRole.parse(t.role)); app.insertIntoInput(t.content) }
                Spacer(Modifier.width(10.dp))
                EntryIcon(tr("Bearbeiten"), TEMPLATE_EDIT + t.title, trash = false, color = if (editing == t.id) b.blue else b.ink) {
                    editing = if (editing == t.id) null else t.id
                }
                EntryIcon(tr("Löschen"), TEMPLATE_DELETE + t.title, trash = true, color = b.ink) { app.templates.remove(t.id) }
            }
            if (editing == t.id) TemplateEditor(t, onCancel = { editing = null }) { app.templates.save(it); editing = null }
        } }
        Spacer(Modifier.height(8.dp))
        CompactField(title, { title = it }, singleLine = true, shape = Square, colors = fieldColors(),
            label = { Text(tr(TEMPLATE_TITLE), fontSize = 12.sp) }, modifier = Modifier.width(320.dp).semantics { contentDescription = TEMPLATE_TITLE })
        CompactField(content, { content = it }, shape = Square, colors = fieldColors(),
            label = { Text(tr(TEMPLATE_CONTENT), fontSize = 12.sp) }, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 160.dp).semantics { contentDescription = TEMPLATE_CONTENT })
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { withRole = !withRole }.padding(vertical = 4.dp)) {
            Box(Modifier.padding(end = 8.dp).size(14.dp).border(1.5.dp, b.muted).background(if (withRole) b.green else Color.Transparent))
            Text(tr("Aktuelles Arbeitsprofil mit speichern"), fontSize = 12.sp)
        }
        Button(onClick = {
            runCatching { app.templates.save(PromptTemplate(PromptTemplate.newId(), title, content, if (withRole) app.agentRole.value.name else "")) }
                .onSuccess { title = ""; content = "" }
        }, enabled = title.isNotBlank() && content.isNotBlank(), shape = Square,
            colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
            modifier = Modifier.semantics { contentDescription = TEMPLATE_SAVE }) { Text(tr(TEMPLATE_SAVE), fontSize = 12.sp) }
    }
}

/** Bearbeiten direkt unter der Zeile: Titel und Text vorbelegt; ID, Position und Arbeitsprofil der Vorlage bleiben. */
@Composable
private fun TemplateEditor(t: PromptTemplate, onCancel: () -> Unit, onSave: (PromptTemplate) -> Unit) {
    var title by remember { mutableStateOf(t.title) }
    var content by remember { mutableStateOf(t.content) }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        CompactField(title, { title = it }, singleLine = true, shape = Square, colors = fieldColors(),
            label = { Text(tr(TEMPLATE_TITLE), fontSize = 12.sp) },
            modifier = Modifier.width(320.dp).semantics { contentDescription = TEMPLATE_EDIT_TITLE + t.title })
        CompactField(content, { content = it }, shape = Square, colors = fieldColors(),
            label = { Text(tr(TEMPLATE_CONTENT), fontSize = 12.sp) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 160.dp).semantics { contentDescription = TEMPLATE_EDIT_CONTENT + t.title })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton(tr("Speichern"), Modifier.semantics { contentDescription = TEMPLATE_EDIT_SAVE + t.title },
                enabled = title.isNotBlank() && content.isNotBlank()) { onSave(t.copy(title = title, content = content)) }
            NeutralButton(tr("Abbrechen"), Modifier.semantics { contentDescription = TEMPLATE_EDIT_CANCEL + t.title }) { onCancel() }
        }
    }
}

/** Text-Link wie [EditLink], aber mit eigener Kennung (mehrere gleich beschriftete Links je Liste). */
@Composable
private fun PanelLink(label: String, desc: String, onClick: () -> Unit) =
    Text(label, fontSize = 12.sp, color = LocalBauhaus.current.blue, modifier = Modifier.semantics { contentDescription = desc }.clickable(onClick = onClick).padding(vertical = 2.dp))

// ------------------------------------------------------------------ Komplett-Backup

@Composable
fun CompleteBackupPanel(app: Claudia) {
    val b = LocalBauhaus.current
    SectionBlock("KOMPLETT-BACKUP", b.yellow) {
        Text(tr("Ein Archiv enthält Einstellungen samt externer MCP-Server und Arbeitsprofil, geplante Aufträge, Prompt-Vorlagen, Gedächtnis, Katalog-Quellen, CLI-Backends, eigene /befehle, geschlossene benannte Tabs und die Token-Zähler je Modell. Gebaute Klone (mit ihren Schlüsseln) wandern nur mit, wenn die Keys verschlüsselt mitgenommen werden."),
            fontSize = 12.sp, color = b.muted)
        Spacer(Modifier.height(6.dp))
        (SetupBackup.FILES + SetupBackup.CLONES).forEach { f ->
            val there = File(app.config.dir, f).isFile
            Text((if (there) "● " else "○ ") + f + if (f == SetupBackup.CLONES) "  " + tr("(nur verschlüsselt)") else "", fontSize = 12.sp,
                color = if (there) b.ink else b.muted)
        }
    }
    Spacer(Modifier.height(12.dp))
    SetupSection(app)
}

// ------------------------------------------------------------------ System-Doctor

@Composable
fun SystemDoctorPanel(app: Claudia) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<SystemDoctor.Check>?>(null) }
    var running by remember { mutableStateOf(false) }
    SectionBlock("SYSTEM-CHECK", b.red) {
        Text(tr("Prüft ssh-Client, LLM-Backends, CLI-Programme (Claude Code, Codex, Gemini …), MCP-Server, alle Klone (Erreichbarkeit und Version) und Schreibrechte. Nur lesende, kurze Prüfungen."), fontSize = 12.sp, color = b.muted)
        Button(onClick = {
            running = true
            scope.launch { results = withContext(Dispatchers.IO) { SystemDoctor.run(app) }; running = false }
        }, enabled = !running, shape = Square, colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
            modifier = Modifier.padding(vertical = 6.dp).semantics { contentDescription = DOCTOR_RUN }) { Text(tr(if (running) "Prüfe …" else DOCTOR_RUN), fontSize = 12.sp) }
        results?.groupBy { it.group }?.forEach { (group, checks) ->
            Text(tr(group), fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 6.dp))
            checks.forEach { c -> DoctorRow(c) }
        }
        results?.let { r ->
            val bad = r.count { it.level == SystemDoctor.Level.FAIL }
            Text(if (bad == 0) tr("Alles Wesentliche in Ordnung.") else tr("{0} Problem(e) gefunden.", bad), fontSize = 12.sp,
                color = if (bad == 0) b.green else b.red, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Eine Prüfzeile: Status-Punkt, Name fett, Detail – bricht bei schmalem Fenster um statt mit „…“ abzuschneiden. */
@Composable
fun DoctorRow(c: SystemDoctor.Check) {
    val b = LocalBauhaus.current
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp)
        .semantics { contentDescription = DOCTOR_ROW + c.name + ": " + c.level.name }) {
        Box(Modifier.padding(top = 4.dp).size(8.dp).background(when (c.level) {
            SystemDoctor.Level.OK -> b.green; SystemDoctor.Level.INFO -> b.muted; SystemDoctor.Level.WARN -> b.yellow; SystemDoctor.Level.FAIL -> b.red }))
        Spacer(Modifier.width(6.dp))
        Text(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 12.sp)) { append(c.name) }
            withStyle(SpanStyle(color = b.muted, fontSize = 11.sp)) { append("  " + c.detail) }
        }, softWrap = true, modifier = Modifier.weight(1f))
    }
}
