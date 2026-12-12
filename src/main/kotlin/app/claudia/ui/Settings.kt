package app.claudia.ui

import app.claudia.KeyCombo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.agent.AgentLoop
import app.claudia.Claudia
import app.claudia.core.SetupBackup
import app.claudia.peer.CloneBuild
import app.claudia.peer.CloneList
import app.claudia.peer.Role
import app.claudia.MOTHER_ONLY
import app.claudia.peer.SecureClone
import app.claudia.Claudia.SettingsPage
import app.claudia.i18n.tr
import app.claudia.mcp.McpRegistry

/** Kennungen (Tests, Barrierefreiheit). */
const val SETTINGS_BUTTON = "Einstellungen öffnen"
const val SETTINGS_LAYER = "Einstellungen"
const val SETTINGS_DONE = "Fertig"
const val SETTINGS_NAV_PREFIX = "Einstellungen: "

/** Icon und Bauhaus-Farbe je Einstellungs-Kategorie. */
fun settingsNavIcon(p: SettingsPage, b: Bauhaus): Pair<androidx.compose.ui.graphics.vector.ImageVector, Color> = when (p) {
    SettingsPage.MODELS -> Icons.Filled.Psychology to b.blue
    SettingsPage.COMMANDS -> Icons.Filled.Schedule to b.blue
    SettingsPage.INTERFACE -> Icons.Filled.Keyboard to b.yellow
    SettingsPage.MCP -> Icons.Filled.Hub to b.yellow
    SettingsPage.CLONES -> Icons.Filled.Dns to b.red
    SettingsPage.SECURITY -> Icons.Filled.Security to b.green
    SettingsPage.AGENT_ROLES -> Icons.Filled.Person to b.blue
    SettingsPage.BACKUP -> Icons.Filled.Backup to b.yellow
    SettingsPage.SYSTEM_DOCTOR -> Icons.Filled.MedicalServices to b.red
}
/** Untertitel je Kategorie (zweite Zeile im Menü). */
fun settingsNavSubtitle(p: SettingsPage): String = when (p) {
    SettingsPage.MODELS -> "Anbieter, Keys, Katalog, Erreichbarkeit"
    SettingsPage.COMMANDS -> "Geplante Aufgaben, eigene /befehle"
    SettingsPage.INTERFACE -> "Tastenkürzel"
    SettingsPage.MCP -> "Eingehender Server & externe Server"
    SettingsPage.CLONES -> "Klone, LAN, Team-Secret, Setup"
    SettingsPage.SECURITY -> "Freigaben & Regeln"
    SettingsPage.AGENT_ROLES -> "Profile, Gedächtnis, Sitzungssuche, Vorlagen"
    SettingsPage.BACKUP -> "Komplett-Backup & Wiederherstellen"
    SettingsPage.SYSTEM_DOCTOR -> "Backends, MCP, Klone, Rechte"
}

/** Linke Menü-Spalte (meshchōsei): zweizeilige Einträge, ruhiger Abschluss ohne Zierlinie. */
@Composable
fun NavColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.width(NAV_WIDTH).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), content = content)
    }
}

/**
 * Zweizeiliger Menüpunkt: Icon links, Titel oben, kurzer Untertitel darunter. Aktiv = dezente Akzent-Hinterlegung (~15 %),
 * Icon in seiner Bauhaus-Farbe, Titel fett in Akzentfarbe; inaktiv = ruhiges helles Icon, Titel in Textfarbe, grauer Untertitel.
 */
@Composable
fun NavItem(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, title: String, subtitle: String, selected: Boolean,
            desc: String, iconDesc: String? = null, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    // Tooltip mit vollem Untertitel (in der Leiste oft gekürzt); klickdurchlässig wie alle Blasen ([Tip])
    Tip("$title – $subtitle") {
    Row(Modifier.fillMaxWidth().background(if (selected) b.accent.copy(alpha = NAV_ACTIVE_ALPHA) else Color.Transparent)
        .semantics { contentDescription = desc; this.selected = selected }.clickable(onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = if (selected) tint else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            modifier = Modifier.size(20.dp).let { m -> if (iconDesc != null) m.semantics { contentDescription = iconDesc } else m })
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = if (selected) FontWeight.Black else FontWeight.Medium, color = if (selected) b.accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    }
}
val NAV_WIDTH = 240.dp
const val NAV_ACTIVE_ALPHA = 0.15f

const val SETTINGS_NAV_ICON = "Kategorie-Icon: "

// ------------------------------------------------------------------ Cockpit (rechte Seitenleiste)

/** Deutlicher Knopf oben rechts: Zahnrad + „Einstellungen“ (F2). */
@Composable
private fun Dot(c: Color) = Box(Modifier.padding(top = 1.dp).size(8.dp).background(c))

/** MCP-Status: eingehender Server und externe Server mit Status-Punkten; Verwalten im Overlay. */
@Composable
fun McpStatusCard(app: Claudia) {
    val b = LocalBauhaus.current
    val servers by app.mcp.servers.collectAsState()
    val needsToken = servers.count { it.status == McpRegistry.Status.NEEDS_TOKEN }
    Card("MCP-SERVER", b.red, initiallyOpen = true, alert = needsToken > 0, alertKey = needsToken, onOpen = { app.closeHelp(); app.openSettings(SettingsPage.MCP) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Dot(if (app.server.running) b.green else b.red); Spacer(Modifier.width(6.dp))
            Text(tr("Eingehend"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text("  " + (if (app.server.running) ":${app.server.actualPort}" + (if (app.server.boundLan) " · LAN" else "") else tr("aus")),
                fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = b.muted)
        }
        servers.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(when (s.status) { McpRegistry.Status.CONNECTED -> b.green; McpRegistry.Status.NEEDS_TOKEN -> b.yellow; else -> b.muted }); Spacer(Modifier.width(6.dp))
                Text(s.name, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("  " + when (s.status) { McpRegistry.Status.CONNECTED -> tr("verbunden · {0} Werkzeuge", s.tools.size); McpRegistry.Status.NEEDS_TOKEN -> tr("Token nötig"); else -> tr("nicht erreichbar") },
                    fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        EditLink(if (needsToken > 0) tr("Token eintragen …") else tr("MCP verwalten …")) { app.openSettings(SettingsPage.MCP) }
    }
}

/** Kartentitel: Anzahl ausschließlich anderer Instanzen (LAN-Schwestern, Remote-Klone, gebaute Klone) – nie die Mutter selbst. */
fun cloneCardTitle(count: Int): String = "CLAUDiA-KLONE ($count)"

/** Die eigene Instanz: jede CLAUDiA-Oberfläche, an der der Mensch arbeitet, ist die administrierende Mutter. */
@Composable
internal fun MotherLine(app: Claudia, size: androidx.compose.ui.unit.TextUnit) {
    val role by app.role.collectAsState()
    Text(if (role == Role.MOTHER) tr("Mutter (diese Instanz · Port {0})", app.server.actualPort) else tr("Schwester (diese Instanz · Port {0})", app.server.actualPort),
        fontFamily = FontFamily.Monospace, fontSize = size, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { contentDescription = MOTHER_LINE })
}

/**
 * Hinweis auf einer Schwester: keine Admin-Rechte, wer Mutter ist; ist gerade keine Mutter aktiv, kann diese Instanz
 * die Rolle übernehmen.
 */
@Composable
internal fun SisterNotice(app: Claudia) {
    val b = LocalBauhaus.current
    val role by app.role.collectAsState()
    if (role == Role.MOTHER) return
    var tick by remember { mutableStateOf(0) }
    val mother = remember(role, tick) { app.motherInfo() }
    Column(Modifier.padding(vertical = 6.dp).fillMaxWidth().border(1.5.dp, b.yellow).padding(8.dp).semantics { contentDescription = SISTER_NOTICE }) {
        Text(tr(MOTHER_ONLY), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(mother?.let { tr("Mutter: {0}", it) } ?: tr("Keine Mutter aktiv (nächste gestartete Instanz wird Mutter)"), fontSize = 11.sp, color = b.muted)
        if (mother == null && app.motherLock != null) Spacer(Modifier.height(4.dp))
        if (mother == null && app.motherLock != null) RowButton(tr("Mutter-Rolle übernehmen"), TAKE_MOTHER) { app.takeMother(); tick++ }
    }
}
const val SISTER_NOTICE = "Schwester-Hinweis"
const val TAKE_MOTHER = "Mutter-Rolle übernehmen"
const val MOTHER_LINE = "Mutter-Instanz"

/** Klone: Anzahl & Status; Verwalten im Overlay. */
@Composable
fun ClonesStatusCard(app: Claudia) {
    val b = LocalBauhaus.current
    val peers by app.peers.peers.collectAsState()
    val found by app.lan.found.collectAsState()
    val remotes by app.remotes.list.collectAsState()
    val secure by app.secureClones.list.collectAsState()
    // gezählt werden nur andere Instanzen – nie die Mutter selbst
    val clones = CloneList.of(peers, remotes, secure)
    val (monitor, checkClones) = rememberCloneMonitor(app)
    Card(cloneCardTitle(clones.size), b.green, key = "CLAUDiA-KLONE", initiallyOpen = true, onOpen = { app.closeHelp(); app.openSettings(SettingsPage.CLONES) },
        trailing = if (secure.isEmpty()) null else { { CloneCheckButton(checkClones) } }) {
        // Mutter zweizeilig wie die Klon-Einträge darunter
        val role by app.role.collectAsState()
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = MOTHER_LINE }) {
            Dot(if (role == Role.MOTHER) b.green else b.yellow); Spacer(Modifier.width(6.dp))
            Text(tr(if (role == Role.MOTHER) "Mutter" else "Schwester"), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Text(tr("diese Instanz · Port {0}", app.server.actualPort), fontSize = 11.sp, color = b.muted, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp))
        if (role != Role.MOTHER) Text(app.motherInfo()?.let { tr("Mutter: {0}", it) } ?: tr("keine Mutter aktiv"), fontSize = 11.sp, color = b.yellow,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp))
        if (peers.isEmpty()) Text(tr("Noch kein Klon verbunden."), fontSize = 11.sp, color = b.muted)
        peers.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(b.green); Spacer(Modifier.width(6.dp))
                Text((p.label ?: p.id).removeSuffix(" (SSH-Tunnel)").removeSuffix(" (lokal)"), fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("${p.kindLabel()} · " + tr("verbunden") + (p.model?.let { " · $it" } ?: ""), fontSize = 11.sp, color = b.muted, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp))
            // abgesicherter Klon: kompakte Zusatzzeile (Port · geprüft, ggf. nächster Auftrag)
            CloneMonitorLine(clones.firstOrNull { it.peer?.id == p.id }?.secure?.let { monitor[it.name] }, 14.dp)
        }
        // eingetragene, (noch) nicht verbundene abgesicherte Klone: Status aus der Prüfung (↻)
        clones.filter { !it.connected && it.secure != null }.forEach { e ->
            val r = monitor[e.secure!!.name]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(when (r?.online) { true -> b.green; false -> b.red; null -> b.muted }); Spacer(Modifier.width(6.dp))
                Text(e.name, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CloneMonitorLine(r, 14.dp)
        }
        val offline = clones.count { !it.connected && it.secure == null }   // abgesicherte stehen oben einzeln
        if (offline > 0) Text(tr("{0} eingetragen, nicht verbunden", offline), fontSize = 11.sp, color = b.muted)
        val unpaired = found.count { f -> peers.none { it.id == f.id } }
        if (unpaired > 0) Text(tr("{0} im LAN gefunden, nicht gekoppelt", unpaired), fontSize = 11.sp, color = b.yellow)
        EditLink(tr("Klone verwalten …")) { app.openSettings(SettingsPage.CLONES) }
    }
}

// ------------------------------------------------------------------ Overlay

/**
 * Großes, zweispaltiges Einstellungs-Overlay über dem Gespräch: links die Kategorien, rechts der Inhalt (alle bisherigen
 * Formulare als Abschnitte). Schließen mit „Fertig“ oder Esc.
 */
@Composable
fun SettingsLayer(app: Claudia, page: SettingsPage, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(modifier.fillMaxSize().border(2.dp, b.line, Square).background(b.paper)
        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { runCatching { focus.requestFocus() } }
        // Tasten-Handler VOR focusable(): sonst liegt er unterhalb des fokussierten Knotens und bekommt Esc nie
        .onPreviewKeyEvent { e -> if (!app.shortcutRecording && e.type == KeyEventType.KeyDown && e.key == Key.Escape) { app.closeSettings(); true } else false }
        .focusRequester(focus).focusable()
        .semantics { contentDescription = SETTINGS_LAYER }) {
        // Kopfzeile
        // Ruhiger Kopf wie alle Karten: 4-dp-Farbbalken links, Titel in Textfarbe; „Fertig“ fest rechts (Titel kürzt sich, nie der Knopf)
        val bar = MaterialTheme.colorScheme.surface
        Row(Modifier.fillMaxWidth().background(bar).height(IntrinsicSize.Min).semantics { contentDescription = CARD_BAR + "EINSTELLUNGEN" }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(CARD_STRIPE).fillMaxHeight().background(b.accent))
            Icon(Icons.Filled.Settings, contentDescription = null, tint = b.accent, modifier = Modifier.padding(start = 12.dp).size(18.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(tr("EINSTELLUNGEN"), style = BarTitleStyle.copy(fontSize = 13.sp), color = b.ink, maxLines = 1)
                Text(tr(page.title), fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Tip(withKeys(tr("Einstellungen schließen"), KeyCombo("Esc"))) {
                BarButton(tr("Fertig"), bar, Modifier.padding(end = 10.dp).semantics { contentDescription = SETTINGS_DONE }) { app.closeSettings() }
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(b.line))
        Row(Modifier.weight(1f).fillMaxWidth()) {
            // Linke Navigation
            NavColumn {
                SettingsPage.values().forEach { p ->
                    val (icon, tint) = settingsNavIcon(p, b)
                    NavItem(icon, tint, tr(p.title), tr(settingsNavSubtitle(p)), p == page, SETTINGS_NAV_PREFIX + tr(p.title), SETTINGS_NAV_ICON + p.name) { app.openSettings(p) }
                }
            }
            Box(Modifier.width(2.dp).fillMaxHeight().background(b.line))
            // Inhalt
            val scroll = rememberScrollState()
            LaunchedEffect(page) { scroll.scrollTo(0) }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(start = 20.dp, end = 24.dp, top = 16.dp, bottom = 20.dp)
                    .semantics { contentDescription = SETTINGS_CONTENT }, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    CompositionLocalProvider(LocalCardSection provides true) {
                        when (page) {
                            SettingsPage.MODELS -> ModelNotesCard(app)
                            SettingsPage.COMMANDS -> CommandsPage(app)
                            SettingsPage.INTERFACE -> InterfacePage(app)
                            SettingsPage.MCP -> { IncomingMcpCard(app); McpServersCard(app) }
                            SettingsPage.CLONES -> { InstancesCard(app); SetupSection(app) }
                            SettingsPage.SECURITY -> SecuritySection(app)
                            SettingsPage.AGENT_ROLES -> { AgentProfilesPanel(app); TabManagerPanel(app); MemoryCard(app); SessionToolsPanel(app) }
                            SettingsPage.BACKUP -> CompleteBackupPanel(app)
                            SettingsPage.SYSTEM_DOCTOR -> SystemDoctorPanel(app)
                        }
                    }
                }
                androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scroll),
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = bauhausScrollbarStyle())
            }
        }
    }
}

const val SETTINGS_CONTENT = "Einstellungen-Inhalt"

/** 4. Sicherheit: Schalter Auto-Freigabe und die Regeln im Überblick. */
/** Schritt-Limit je Auftrag (Werkzeug-Schleife), Standard 80. */
@Composable
private fun StepLimitRow(app: Claudia) {
    val b = LocalBauhaus.current
    var steps by remember { mutableStateOf(app.config.maxToolSteps) }
    Text(tr("SCHRITT-LIMIT JE AUFTRAG"), fontSize = 10.sp, fontWeight = FontWeight.Black, color = b.muted, letterSpacing = 1.sp)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        AgentLoop.STEP_CHOICES.forEach { n ->
            val sel = n == steps
            Text("$n", fontSize = 12.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = if (sel) onColor(b.accent) else b.ink,
                modifier = Modifier.semantics { contentDescription = STEP_LIMIT + n; selected = sel }.border(1.dp, if (sel) b.accent else b.line, CALM_SHAPE)
                    .background(if (sel) b.accent else Color.Transparent, CALM_SHAPE).clickable { steps = n; app.config.maxToolSteps = n }.padding(horizontal = 9.dp, vertical = 3.dp))
        }
        Text("  " + tr("Werkzeug-Schritte, bevor CLAUDiA nachfragt („weiter“)"), fontSize = 11.sp, color = b.muted)
    }
}
const val STEP_LIMIT = "Schritt-Limit: "

@Composable
private fun SecuritySection(app: Claudia) {
    val b = LocalBauhaus.current
    var auto by remember { mutableStateOf(app.config.autoAllowHome) }
    SectionBlock("FREIGABEN", b.red) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().semantics { contentDescription = AUTO_ALLOW_SWITCH; selected = auto }
            .clickable { auto = !auto; app.setAutoAllowHome(auto) }.padding(vertical = 4.dp)) {
            Box(Modifier.padding(end = 8.dp).size(14.dp).border(1.5.dp, b.muted).background(if (auto) b.green else Color.Transparent))
            Text(tr("Im Nutzerverzeichnis automatisch erlauben"), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        StepLimitRow(app)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            RuleColumn(tr("OHNE DIALOG"), b.green, Modifier.weight(1f), if (auto) listOf(
                tr("Lesen im Arbeitsordner und unter ~, Git lesen, Suchen, Gedächtnis, Modelle abfragen"),
                tr("Dateien schreiben/ändern im Arbeitsordner und unter ~"),
                tr("Bauen, Testen und Arbeiten im Arbeitsordner (z. B. ./gradlew test, npm test, git commit)"),
                tr("Shell: Verkettungen (&&), git/gh, rm -rf im Arbeitsordner, ssh/scp, Systempfade lesen (z. B. /usr/lib/jvm, /dev/ttyUSB0)"),
                tr("Scratch-Ordner, Auswertungen in der Sandbox, lesende MCP-Werkzeuge"),
                tr("Webseiten abrufen (fetch_url, nur öffentliche Adressen)"),
                tr("System-Info lesen: free, df, uname, uptime, ps, ss -tuln"))
            else listOf(tr("Nur Lesendes (Arbeitsordner, Git, Suchen, lesende Befehle und MCP-Werkzeuge)"), tr("Scratch-Ordner und Sandbox-Auswertungen"),
                tr("System-Info lesen: free, df, uname, uptime, ps, ss -tuln")))
            RuleColumn(tr("IMMER MIT DIALOG"), b.red, Modifier.weight(1f), listOf(
                tr("sudo, su, pkexec, doas – jeder Aufruf"),
                tr("Schreiben in Systemordner (/etc, /boot, /usr, /opt, /var …), Dateien außerhalb von ~ und Arbeitsordner"),
                tr("Partitionieren/Formatieren (fdisk, parted, wipefs, cryptsetup), rekursives Löschen außerhalb des Arbeitsordners"),
                tr("Schlüssel- und Token-Dateien (~/.ssh, ~/.gnupg, .env), Login-/Autostart-Dateien"),
                tr("Geräte-Werkzeuge über MCP (set_…, send_…, flash_…)")) + (if (auto) emptyList() else listOf(tr("Jede schreibende Aktion (Automatik aus)"))))
        }
        Spacer(Modifier.height(8.dp))
        Text(tr("Gesperrt (nie ausgeführt): rm -rf /, mkfs auf Geräten, dd auf /dev/…, curl … | sh, shutdown/reboot."), fontSize = 12.sp, color = b.muted)
    }
}

@Composable
private fun RuleColumn(title: String, color: Color, modifier: Modifier, rules: List<String>) {
    val b = LocalBauhaus.current
    Column(modifier.border(1.dp, b.line).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(10.dp).background(color)); Spacer(Modifier.width(8.dp)); Text(title, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp) }
        rules.forEach { Text("· $it", fontSize = 12.sp) }
    }
}

const val SETUP_EXPORT = "Setup exportieren (.zip)"
const val SETUP_IMPORT = "Setup importieren (.zip)"
const val SETUP_WITH_KEYS = "Keys verschlüsselt mitnehmen"
const val SETUP_PASSWORD = "Passwort für die Keys"

/**
 * Setup umziehen: Ein-Klick-Export/-Import als .zip (Einstellungen, externe MCP-Server, Katalog-Quellen, CLI-Backends,
 * globales Gedächtnis) – für einen neuen Rechner oder einen Klon auf der TV-Box. Keys wahlweise weglassen oder mit
 * Passwort verschlüsselt mitnehmen.
 */
@Composable
internal fun SetupSection(app: Claudia) {
    val b = LocalBauhaus.current
    var withKeys by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    SectionBlock("SETUP UMZIEHEN", b.yellow) {
        Text(tr("Sichert Einstellungen, externe MCP-Server, Katalog-Quellen, CLI-Backends und das globale Gedächtnis in einer .zip – zum Wiederherstellen auf einem anderen Rechner oder Klon. Eigenes MCP-Token und Arbeitsordner bleiben auf diesem Rechner."),
            fontSize = 12.sp, color = b.muted)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = SETUP_WITH_KEYS; selected = withKeys }
            .clickable { withKeys = !withKeys; msg = null }.padding(vertical = 4.dp)) {
            Box(Modifier.padding(end = 8.dp).size(14.dp).border(1.5.dp, b.muted).background(if (withKeys) b.green else Color.Transparent))
            Text(tr(SETUP_WITH_KEYS), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text("  " + tr(if (withKeys) "(AES-256, Passwort nötig)" else "(ohne Keys und Tokens)"), fontSize = 12.sp, color = b.muted)
        }
        CompactField(password, { password = it; msg = null }, singleLine = true, shape = Square, colors = fieldColors(),
            label = { Text(tr(SETUP_PASSWORD), fontSize = 12.sp) },
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            modifier = Modifier.width(320.dp).semantics { contentDescription = SETUP_PASSWORD })
        Text(tr("Beim Export nur mit „Keys verschlüsselt mitnehmen“, beim Import nur für verschlüsselte Keys nötig."), fontSize = 11.sp, color = b.muted)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (withKeys && password.length < 8) { msg = tr("Passwort mit mindestens 8 Zeichen nötig") to false }
                else FilePickers.saveZip("claudia-setup-${java.time.LocalDate.now()}.zip")?.let { target ->
                    msg = runCatching {
                        val s = app.exportSetup(target, if (withKeys) SetupBackup.KeyMode.ENCRYPTED else SetupBackup.KeyMode.OMIT,
                            password.toCharArray().takeIf { withKeys })
                        tr("Exportiert nach {0}: {1} Einstellungen, {2} Keys, {3} Dateien.", target.path, s.settings, s.secrets, s.files.size) to true
                    }.getOrElse { tr("Export fehlgeschlagen: {0}", tr(it.message ?: "")) to false }
                }
            }, shape = Square, colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
                modifier = Modifier.semantics { contentDescription = SETUP_EXPORT }) { Text(tr(SETUP_EXPORT), fontSize = 12.sp) }
            OutlinedButton(onClick = {
                FilePickers.openZip()?.let { zip ->
                    msg = runCatching {
                        val pw = password.toCharArray().takeIf { password.isNotEmpty() }
                        val locked = SetupBackup.needsPassword(zip) && pw == null
                        val s = app.importSetup(zip, pw)
                        tr("Importiert: {0} Einstellungen, {1} Keys, {2} Dateien.", s.settings, s.secrets, s.files.size) +
                            (if (locked) " " + tr("Keys übersprungen – Passwort eingeben und erneut importieren.") else "") to true
                    }.getOrElse { tr("Import fehlgeschlagen: {0}", tr(it.message ?: "")) to false }
                }
            }, shape = Square, modifier = Modifier.semantics { contentDescription = SETUP_IMPORT }) { Text(tr(SETUP_IMPORT), fontSize = 12.sp) }
        }
        msg?.let { (m, ok) -> Spacer(Modifier.height(6.dp)); Text(m, fontSize = 12.sp, color = if (ok) b.green else b.red, modifier = Modifier.semantics { contentDescription = "Setup-Meldung" }) }
    }
}

const val CLONE_NAME = "Klon-Name"
const val CLONE_BUILD = "Abgesicherten Headless-Klon bauen"
const val CLONE_DEB = "Zusätzlich .deb"
/** Präfixe der Auswahl-Chips (Zeitlimit/Architektur) für Tests. */
const val CLONE_EXPIRY = "Zeitlimit: "
const val CLONE_ARCH = "Architektur: "
const val CLONE_COPY_TOKEN = "Token kopieren: "
const val CLONE_TARGET = "Ziel: "

/** Auswahl-Chip im Bauhaus-Stil (eckig, gefüllt wenn gewählt). */
@Composable
private fun PickChip(text: String, selected: Boolean, desc: String, enabled: Boolean = true, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    Box(Modifier.semantics { contentDescription = desc; this.selected = selected }.alpha(if (enabled) 1f else 0.4f)
        .border(1.5.dp, if (selected) b.accent else b.muted).background(if (selected) b.accent else Color.Transparent)
        .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp)) {
        Text(text, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, color = if (selected) onColor(b.accent) else MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * „+ Abgesicherten Headless-Klon bauen“ (in der Klon-Karte): Name, Zeitlimit, Architektur → Paket mit eincompiliertem
 * 256-Bit-Schlüssel (MCP nur damit, nur 127.0.0.1, keine LAN-Discovery, stille Ausgabe). Der fertige Klon erscheint in der Liste.
 */
const val CLONE_SSH_TARGET = "SSH-Ziel (optional, z. B. root@server)"
const val CLONE_DEPLOY = "Nach dem Bau direkt hochladen, installieren & Tunnel starten"
const val CLONE_DEPLOY_RESULT = "Direkt-Upload-Ergebnis"
const val CLONE_CLEAN_OLD = "Alte Klon-Überreste auf dem Server entfernen (--clean-old)"
const val CLONE_SSH_PORT = "SSH-Port (optional, Standard 22)"
const val CLONE_SSH_KEY = "SSH-Schlüssel (optional, z. B. ~/.ssh/id_ed25519)"

@Composable
internal fun SecureCloneBuildForm(app: Claudia) {
    val b = LocalBauhaus.current
    var name by remember { mutableStateOf("") }
    var expiry by remember { mutableStateOf(CloneBuild.Expiry.NEVER) }
    var arch by remember { mutableStateOf("amd64") }
    var deb by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(CloneBuild.Target.SERVER) }
    var sshTarget by remember { mutableStateOf("") }
    var sshPort by remember { mutableStateOf("") }
    var sshKey by remember { mutableStateOf("") }
    var deploy by remember { mutableStateOf(false) }
    var cleanOld by remember { mutableStateOf(false) }
    val state by app.cloneBuild.collectAsState()
    Column(Modifier.padding(start = 8.dp, top = 4.dp)) {
        Text(tr("Für Mietserver: Paket mit eincompiliertem 256-Bit-Schlüssel – MCP nur mit diesem Schlüssel, nur 127.0.0.1 (Zugriff per SSH-Tunnel), keine LAN-Discovery, im Terminal nur die Versionsnummer. Nach Ablauf des Zeitlimits lehnt der Klon alles mit 403 ab und beendet sich."),
            fontSize = 11.sp, color = b.muted)
        Spacer(Modifier.height(4.dp))
        Text(tr("Pro Zielrechner: maximal ein abgesicherter Headless-Klon"),
            fontSize = 11.sp, color = b.red)
        Spacer(Modifier.height(6.dp))
        CompactField(name, { name = it }, singleLine = true, shape = Square, colors = fieldColors(),
            label = { Text(tr(CLONE_NAME), fontSize = 12.sp) }, placeholder = { Text("hetzner-1", fontSize = 12.sp) },
            modifier = Modifier.width(320.dp).semantics { contentDescription = CLONE_NAME })
        Spacer(Modifier.height(6.dp))
        Text(tr("Zeitlimit"), fontSize = 11.sp, color = b.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            CloneBuild.Expiry.entries.forEach { e -> PickChip(tr(e.label), expiry == e, CLONE_EXPIRY + e.label) { expiry = e } }
        }
        Text(tr("Ziel"), fontSize = 11.sp, color = b.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            CloneBuild.Target.entries.forEach { t -> PickChip(tr(t.label), target == t, CLONE_TARGET + t.label) { target = t } }
        }
        if (target == CloneBuild.Target.LOCAL) Text(tr("Test-Klon auf diesem Rechner: wird direkt mit 127.0.0.1:47930 … eingetragen und ist nach dem Start sofort verbunden."), fontSize = 11.sp, color = b.muted)
        Text(tr("Ziel-Architektur"), fontSize = 11.sp, color = b.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
            CloneBuild.ARCHS.forEach { a -> PickChip(a, arch == a, CLONE_ARCH + a) { arch = a; if (a != "amd64") deb = false } }
            Spacer(Modifier.width(10.dp))
            PickChip(tr(CLONE_DEB), deb, CLONE_DEB, enabled = arch == "amd64") { deb = !deb }
        }
        if (arch == "arm64") Text(tr("arm64: .tar.gz ohne gebündelte Laufzeit – auf dem Server Java 17+ nötig (openjdk-17-jre-headless)."), fontSize = 11.sp, color = b.muted)
        // optional: nach dem Bau direkt per SSH hochladen, als Dienst installieren/starten und Tunnel öffnen (nur Server-Ziel)
        if (target == CloneBuild.Target.SERVER) {
            Spacer(Modifier.height(6.dp))
            CompactField(sshTarget, { sshTarget = it.trim(); if (it.isBlank()) deploy = false }, singleLine = true, shape = Square, colors = fieldColors(),
                placeholder = { Text(tr(CLONE_SSH_TARGET), fontSize = 12.sp) }, modifier = Modifier.width(320.dp).semantics { contentDescription = CLONE_SSH_TARGET })
            val canDeploy = sshTarget.isNotBlank()
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)
                .semantics { contentDescription = CLONE_DEPLOY; selected = deploy && canDeploy }.clickable(enabled = canDeploy) { deploy = !deploy }) {
                Box(Modifier.padding(end = 8.dp).size(12.dp).border(1.5.dp, if (canDeploy) b.muted else b.line).background(if (deploy && canDeploy) b.green else Color.Transparent))
                Text(tr(CLONE_DEPLOY), fontSize = 12.sp, color = if (canDeploy) MaterialTheme.colorScheme.onSurface else b.muted)
            }
            if (deploy && canDeploy) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)
                    .semantics { contentDescription = CLONE_CLEAN_OLD; selected = cleanOld }.clickable { cleanOld = !cleanOld }) {
                    Box(Modifier.padding(end = 8.dp).size(12.dp).border(1.5.dp, b.muted).background(if (cleanOld) b.green else Color.Transparent))
                    Text(tr(CLONE_CLEAN_OLD), fontSize = 12.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    CompactField(sshPort, { v -> sshPort = v.filter(Char::isDigit).take(5) }, singleLine = true, shape = Square, colors = fieldColors(),
                        placeholder = { Text(tr(CLONE_SSH_PORT), fontSize = 12.sp) }, modifier = Modifier.width(150.dp).semantics { contentDescription = CLONE_SSH_PORT })
                    CompactField(sshKey, { sshKey = it.trim() }, singleLine = true, shape = Square, colors = fieldColors(),
                        placeholder = { Text(tr(CLONE_SSH_KEY), fontSize = 12.sp) }, modifier = Modifier.width(320.dp).semantics { contentDescription = CLONE_SSH_KEY })
                }
                Text(tr("Per SSH-Schlüssel ohne Passwort (BatchMode, neue Server-Schlüssel werden angenommen); auf dem Ziel root oder sudo ohne Passwort. Tunnel: 127.0.0.1 → Ziel:47920."),
                    fontSize = 11.sp, color = b.muted)
            }
        }
        Spacer(Modifier.height(6.dp))
        Button(onClick = { app.buildSecureClone(name, expiry, arch, deb, target = target,
            deployTo = sshTarget.takeIf { deploy && it.isNotBlank() && target == CloneBuild.Target.SERVER }, sshPort = sshPort, sshKey = sshKey, cleanOld = cleanOld) }, enabled = !state.running, shape = Square,
            colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
            modifier = Modifier.semantics { contentDescription = CLONE_BUILD }) { Text(tr(if (state.running) "Baue …" else CLONE_BUILD), fontSize = 12.sp) }
        if (state.running || state.error != null) {
            Spacer(Modifier.height(6.dp))
            state.log.takeLast(if (state.running) 4 else 8).forEach { Text(it, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            state.error?.let { Text(it, fontSize = 12.sp, color = b.red, modifier = Modifier.semantics { contentDescription = "Klon-Meldung" }) }
        }
        state.done?.let { Text(tr("Fertig: {0} – steht oben in der Liste.", it.pkg), fontSize = 12.sp, color = b.green) }
        state.deployed?.let { Text(it, fontSize = 12.sp, color = if (it.startsWith("✓")) b.green else b.muted, modifier = Modifier.semantics { contentDescription = CLONE_DEPLOY_RESULT }) }
    }
}

/** Gebauter abgesicherter Klon: Ablauf, Kopier-Befehle (SSH-Tunnel, Start, Dienst), Token, Pakete. */
@Composable
internal fun SecureCloneDetails(c: SecureClone, tokenAllowed: Boolean = true) {
    val b = LocalBauhaus.current
    Text(when { c.expiresAt == 0L -> tr("unbegrenzt"); c.expired() -> tr("abgelaufen")
        else -> tr("bis {0}", java.time.Instant.ofEpochMilli(c.expiresAt).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().withNano(0).withSecond(0).toString().replace('T', ' ')) } +
        " · ${c.arch} · " + tr(if (c.local) "Lokal" else "Server") + " · ${c.url}", fontSize = 11.sp, color = b.muted)
    val rows = buildList {
        c.packagePaths().forEach { add(tr("Paket") to it) }
        if (c.local) add(tr("Entpacken") to c.unpackCommand)
        add(tr("Start") to c.startCommand)
        add(tr("Stopp") to c.stopCommand)
        if (!c.local) add(tr("SSH-Tunnel") to c.sshCommand)
        add(tr("Dienst") to c.serviceCommand)
    }
    rows.forEach { (label, cmd) -> CommandRow(label, cmd, c.name) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        var tokenCopied by remember(c.secret) { mutableStateOf(false) }
        RowButton("⧉ " + tr("Token kopieren"), CLONE_COPY_TOKEN + c.name, enabled = tokenAllowed) { tokenCopied = copy(c.secret) }
        Text("  " + if (tokenCopied) "✓ " + tr("kopiert") else tr("für secure_clones.json / Remote-Eintrag"), fontSize = 11.sp, color = if (tokenCopied) b.green else b.muted)
    }
}

/** Eine kompakte Befehlszeile: Beschriftung, Befehl (Monospace, einzeilig), Kopier-Button. */
@Composable
private fun CommandRow(label: String, cmd: String, clone: String) {
    val b = LocalBauhaus.current
    var copied by remember(cmd) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 3.dp).semantics { contentDescription = CLONE_CMD + label + ": " + clone }) {
        Text(label, fontSize = 11.sp, color = b.muted, modifier = Modifier.width(86.dp))
        Text(cmd, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        // kompaktes Bauhaus-Kästchen statt Material-Button (der wäre 40 dp hoch)
        Box(Modifier.semantics { contentDescription = CLONE_COPY + label + ": " + clone; role = androidx.compose.ui.semantics.Role.Button }
            .border(1.dp, if (copied) b.green else b.muted).clickable { copied = copy(cmd) }.padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text(if (copied) "✓ " + tr("kopiert") else "⧉ " + tr("Kopieren"), fontSize = 11.sp, color = if (copied) b.green else MaterialTheme.colorScheme.onSurface)
        }
    }
}
const val CLONE_CMD = "Befehl "
const val CLONE_COPY = "Kopieren "
const val CLONE_COMMANDS_TOGGLE = "Paket & Befehle: "
