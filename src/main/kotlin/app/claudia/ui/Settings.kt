package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.Claudia
import app.claudia.Claudia.SettingsPage
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.i18n.tr
import app.claudia.mcp.McpRegistry
import java.io.File

/** Kennungen (Tests, Barrierefreiheit). */
const val SETTINGS_BUTTON = "Einstellungen öffnen"
const val SETTINGS_LAYER = "Einstellungen"
const val SETTINGS_DONE = "Fertig"
const val SETTINGS_NAV_PREFIX = "Einstellungen: "

/** Strg+, öffnet die Einstellungen (auch im Fenster registriert, siehe Main.kt). */
fun settingsShortcut(app: Claudia, e: KeyEvent): Boolean {
    if (e.type == KeyEventType.KeyDown && (e.isCtrlPressed || e.isMetaPressed) && e.key == Key.Comma) { app.openSettings(); return true }
    return false
}

// ------------------------------------------------------------------ Cockpit (rechte Seitenleiste)

/** Deutlicher Knopf oben rechts: Zahnrad + „Einstellungen“ (Strg+,). */
@Composable
fun SettingsButton(app: Claudia) {
    val b = LocalBauhaus.current
    Tip(tr("Einstellungen (Strg+,)")) {
        Button(onClick = { app.openSettings() }, shape = Square, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            colors = ButtonDefaults.buttonColors(containerColor = b.ink, contentColor = b.paper),
            modifier = Modifier.fillMaxWidth().padding(end = SIDE_SCROLLBAR_GAP).semantics { contentDescription = SETTINGS_BUTTON }) {
            Icon(Icons.Filled.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(tr("Einstellungen"), fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            Text(tr("Strg+,"), fontSize = 10.sp, color = b.paper.copy(alpha = 0.7f))
        }
    }
}

@Composable
private fun Dot(c: Color) = Box(Modifier.padding(top = 1.dp).size(8.dp).background(c))

/** MCP-Status: eingehender Server und externe Server mit Status-Punkten; Verwalten im Overlay. */
@Composable
fun McpStatusCard(app: Claudia) {
    val b = LocalBauhaus.current
    val servers by app.mcp.servers.collectAsState()
    val needsToken = servers.count { it.status == McpRegistry.Status.NEEDS_TOKEN }
    Card("MCP-SERVER", Color(0xFF141414), initiallyOpen = true, alert = needsToken > 0, alertKey = needsToken) {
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

/** Klone im LAN: Anzahl & Status; Verwalten im Overlay. */
@Composable
fun ClonesStatusCard(app: Claudia) {
    val b = LocalBauhaus.current
    val peers by app.peers.peers.collectAsState()
    val found by app.lan.found.collectAsState()
    Card("CLAUDiA-KLONE (${peers.size + 1})", b.green, key = "CLAUDiA-KLONE", initiallyOpen = true) {
        Text(tr("Diese: {0} · Port {1}", app.instances.selfId, app.server.actualPort), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        if (peers.isEmpty()) Text(tr("Noch kein Klon verbunden."), fontSize = 11.sp, color = b.muted)
        peers.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(if (p.ready) b.green else b.yellow); Spacer(Modifier.width(6.dp))
                Text(p.id, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("  ${p.status}" + (p.model?.let { " · $it" } ?: ""), fontSize = 11.sp, color = b.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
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
fun SettingsLayer(app: Claudia, page: SettingsPage, theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit,
                  pickFolder: () -> File?, modifier: Modifier = Modifier) {
    val b = LocalBauhaus.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(modifier.fillMaxSize().border(2.dp, b.line, Square).background(b.paper)
        .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { runCatching { focus.requestFocus() } }
        // Tasten-Handler VOR focusable(): sonst liegt er unterhalb des fokussierten Knotens und bekommt Esc nie
        .onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { app.closeSettings(); true } else false }
        .focusRequester(focus).focusable()
        .semantics { contentDescription = SETTINGS_LAYER }) {
        // Kopfzeile
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(b.accent))
            Icon(Icons.Filled.Settings, contentDescription = null, tint = b.ink, modifier = Modifier.padding(start = 12.dp).size(18.dp))
            Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(tr("EINSTELLUNGEN"), fontWeight = FontWeight.Black, fontSize = 13.sp, letterSpacing = 1.2.sp)
                Text(tr(page.title), fontSize = 11.sp, color = b.muted)
            }
            Button(onClick = { app.closeSettings() }, shape = Square, contentPadding = PaddingValues(horizontal = 16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = b.accent, contentColor = onColor(b.accent)),
                modifier = Modifier.padding(end = 10.dp).semantics { contentDescription = SETTINGS_DONE }) { Text(tr("Fertig"), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(b.line))
        Row(Modifier.weight(1f).fillMaxWidth()) {
            // Linke Navigation
            Column(Modifier.width(230.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).padding(vertical = 8.dp)) {
                SettingsPage.values().forEachIndexed { i, p ->
                    val sel = p == page
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).background(if (sel) b.accent.copy(alpha = 0.12f) else Color.Transparent)
                        .semantics { contentDescription = SETTINGS_NAV_PREFIX + tr(p.title); selected = sel }.clickable { app.openSettings(p) },
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(4.dp).fillMaxHeight().background(if (sel) b.accent else Color.Transparent))
                        Text("${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.Black, color = if (sel) b.accent else b.muted, modifier = Modifier.padding(start = 14.dp).width(20.dp))
                        Text(tr(p.title), fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.padding(vertical = 11.dp, horizontal = 4.dp))
                    }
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
                            SettingsPage.MCP -> { IncomingMcpCard(app); McpServersCard(app) }
                            SettingsPage.CLONES -> { InstancesCard(app); MemoryCard(app) }
                            SettingsPage.SECURITY -> SecuritySection(app, pickFolder)
                            SettingsPage.DISPLAY -> DisplaySection(app, theme, onTheme, palette, onPalette)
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
/** Präfix der Auswahlfelder in „Darstellung & Sprache“ (eindeutig neben den Symbolen im Fuß). */
const val CHOICE_PREFIX = "Auswahl "

/** 4. Sicherheit & Arbeitsordner: Arbeitsordner, Schalter Auto-Freigabe und die Regeln im Überblick. */
@Composable
private fun SecuritySection(app: Claudia, pickFolder: () -> File?) {
    val b = LocalBauhaus.current
    val ws by app.workspace.collectAsState()
    SectionBlock("ARBEITSORDNER", b.blue) {
        Text(ws.path, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        OutlinedButton(onClick = { pickFolder()?.let { app.setWorkspace(it) } }, shape = Square, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(tr("Ordner wechseln …"), fontSize = 12.sp) }
    }
    var auto by remember { mutableStateOf(app.config.autoAllowHome) }
    SectionBlock("FREIGABEN", b.red) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().semantics { contentDescription = AUTO_ALLOW_SWITCH; selected = auto }
            .clickable { auto = !auto; app.setAutoAllowHome(auto) }.padding(vertical = 4.dp)) {
            Box(Modifier.padding(end = 8.dp).size(14.dp).border(1.5.dp, b.muted).background(if (auto) b.green else Color.Transparent))
            Text(tr("Im Nutzerverzeichnis automatisch erlauben"), fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            RuleColumn(tr("OHNE DIALOG"), b.green, Modifier.weight(1f), if (auto) listOf(
                tr("Lesen im Arbeitsordner und unter ~, Git lesen, Suchen, Gedächtnis, Modelle abfragen"),
                tr("Dateien schreiben/ändern im Arbeitsordner und unter ~"),
                tr("Bauen, Testen und Arbeiten im Arbeitsordner (z. B. ./gradlew test, npm test, git commit)"),
                tr("Scratch-Ordner, Auswertungen in der Sandbox, lesende MCP-Werkzeuge"))
            else listOf(tr("Nur Lesendes (Arbeitsordner, Git, Suchen, lesende Befehle und MCP-Werkzeuge)"), tr("Scratch-Ordner und Sandbox-Auswertungen")))
            RuleColumn(tr("IMMER MIT DIALOG"), b.red, Modifier.weight(1f), listOf(
                tr("sudo, su, pkexec, doas – jeder Aufruf"),
                tr("Schreiben außerhalb von ~ und Arbeitsordner (/etc, /usr, /opt, /mnt …), Systempfade in Befehlen"),
                tr("rm -r / rm -rf, dd, mkfs, shred, find -delete, chmod -R, git reset --hard"),
                tr("Schlüssel- und Token-Dateien (~/.ssh, ~/.gnupg, .env), Login-/Autostart-Dateien"),
                tr("Fernzugriff (ssh, scp), Code in eine Shell leiten, Dienste ändern"),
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

/** 5. Darstellung & Sprache: Hell/Dunkel/System, die 4 Paletten, DE/EN – groß und gut klickbar. */
@Composable
private fun DisplaySection(app: Claudia, theme: String, onTheme: (String) -> Unit, palette: Palette, onPalette: (Palette) -> Unit) {
    val b = LocalBauhaus.current
    val dark = b.paper.luminance() < 0.5f
    @Composable fun Choice(label: String, sel: Boolean, id: String, onClick: () -> Unit, content: @Composable RowScope.() -> Unit = {}) {
        Row(Modifier.border(if (sel) 2.dp else 1.dp, if (sel) b.accent else b.line).background(if (sel) b.accent.copy(alpha = 0.1f) else Color.Transparent)
            .semantics { contentDescription = id; selected = sel }.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            content()
            Text(label, fontSize = 13.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
        }
    }
    SectionBlock("DESIGN", b.yellow) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            THEME_OPTIONS.forEach { (k, l, icon) ->
                Choice(tr(l), theme == k, CHOICE_PREFIX + tr("Design: {0}", tr(l)), { onTheme(k) }) { Icon(icon, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)) }
            }
        }
    }
    SectionBlock("PALETTE", b.red) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Palette.values().forEach { p ->
                val shown = p.applyTo(if (dark) BauhausDark else BauhausLight, dark)
                Choice(p.label, p == palette, CHOICE_PREFIX + "Palette ${p.label}", { onPalette(p) }) {
                    Row(Modifier.size(width = 36.dp, height = 12.dp)) { listOf(shown.red, shown.blue, shown.yellow).forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(c)) } }
                    Spacer(Modifier.width(8.dp))
                }
            }
        }
    }
    SectionBlock("SPRACHE", b.blue) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lang.values().forEach { l ->
                Choice(l.label, l == I18n.lang, CHOICE_PREFIX + "Sprache: ${l.label}", { app.setLanguage(l) }) {
                    Flag(l, Modifier.size(width = 21.dp, height = 14.dp)); Spacer(Modifier.width(8.dp))
                }
            }
        }
    }
}
