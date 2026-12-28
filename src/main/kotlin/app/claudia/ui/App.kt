package app.claudia.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.claudia.AppVersion
import app.claudia.Claudia
import app.claudia.core.UpdateCheck
import app.claudia.i18n.tr
import kotlinx.coroutines.launch

@Composable
fun ClaudiaApp(app: Claudia, theme: String, onTheme: (String) -> Unit, pickFolder: FolderPicker,
               palette: Palette = Palette.BAUHAUS, onPalette: (Palette) -> Unit = {}) {
    val b = LocalBauhaus.current
    ProvideBackdrop(app) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).backdrop().onPreviewKeyEvent { e -> tabKey(app, e) || handleShortcut(app, e, pickFolder) }) {
        TopBar(app, pickFolder)
        // Feine 2-dp-Bauhaus-Akzentlinie unter der ruhigen Kopfleiste
        Box(Modifier.fillMaxWidth().height(TOP_BAR_LINE).background(b.accent).semantics { contentDescription = TOP_BAR_ACCENT })
        // Rechts: ausgeklappte Seitenleiste oder – am Fensterrand – die schmale Symbol-Leiste
        val sideOpen by app.stage.sideOpen.collectAsState()
        Row(Modifier.fillMaxSize()) {
        Row(Modifier.weight(1f).fillMaxHeight().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            // Gespräch; Konfigurationsdateien öffnen sich als großer Editor-Layer darüber
            val host by app.overlayHost.collectAsState()
            Box(Modifier.weight(1f).fillMaxHeight()) {
                // je Tab eigene Ansicht (Eingabe-Entwurf, Scroll-Position, Mitscrollen); der Lauf selbst gehört dem Tab, nicht der Ansicht
                // v0.9.35: 1, 2, 3 oder 2×2 Tabs gleichzeitig (MultiPaneStage.kt)
                MultiPaneStage(app, Modifier.fillMaxSize())
                if (host == null) OverlayLayers(app)
            }
            // Rechte Spalte feste, schmale Breite (früher ≈ 1/3 breiter) – das Gespräch bekommt den Platz;
            // einklappbar über das Seitenleisten-Symbol oben an der Leiste, im Arbeitsmodus (v0.9.35) zunächst eingeklappt
            if (sideOpen) SidePane(app, pickFolder, theme, onTheme, palette, onPalette, Modifier.width(SIDE_PANE_WIDTH).fillMaxHeight())
        }
        if (!sideOpen) SideRail(app, pickFolder, Modifier.fillMaxHeight())
        }
    }
    ChannelReadEffect(app)
    val mainTab by app.mainTab.collectAsState()
    ConfirmDialog(app, mainTab)
    CloseBusyTabDialog(app)            // v0.9.37: × an einem arbeitenden Tab → 4-Wege-Schutzabfrage (TokenAndTabPanels.kt)
    TabPrefsDialog(app, pickFolder)    // v0.9.38: ⚙ an einem benannten Tab
    // Tab mit ungespeicherten Änderungen im Code-Fenster schließen bzw. Programm beenden
    CodeCloseDialog(app) { it.id == null || (it.tab != null && !app.isDetached(it.id)) }
    val starter by app.starterOffer.collectAsState()
    if (starter) StarterDialog(app)
    }
}

/** Hintergrundbild samt Deckkraft, Ausrichtung und Größe für alles in [content]; [main] = Hauptfenster („Nur im Hauptfenster“). */
@Composable
internal fun ProvideBackdrop(app: Claudia, main: Boolean = true, content: @Composable () -> Unit) {
    val source by app.backgroundImage.collectAsState()
    val mainOnly by app.backgroundMainOnly.collectAsState()
    val hidden = mainOnly && !main
    val backdrop = remember(app, source, hidden) { if (hidden) null else loadBackdrop(app.config.dir, source) }
    val backdropOpacity = app.backgroundOpacity.collectAsState()
    val backdropPosition = app.backgroundPosition.collectAsState()
    val backdropScale = app.backgroundScale.collectAsState()
    val frame = remember { mutableStateOf<androidx.compose.ui.unit.IntRect?>(null) }
    CompositionLocalProvider(LocalBackdrop provides backdrop, LocalBackdropOpacity provides backdropOpacity,
        LocalBackdropPosition provides backdropPosition, LocalBackdropScale provides backdropScale, LocalBackdropFrame provides frame, content = content)
}

/** Einstellungen, Hilfe, Klon-Admin und Editor – in dem Fenster, aus dem sie geöffnet wurden ([Claudia.overlayHost]). */
@Composable
internal fun OverlayLayers(app: Claudia) {
    val settings by app.settings.collectAsState()
    val help by app.help.collectAsState()
    val admin by app.admin.collectAsState()
    val editing by app.editing.collectAsState()
    settings?.let { SettingsLayer(app, it, Modifier.fillMaxSize()) }
    if (help) HelpLayer(app, Modifier.fillMaxSize())
    admin?.let { CloneAdminLayer(app, it, Modifier.fillMaxSize()) }          // Klon-Admin über den Einstellungen
    editing?.let { ConfigEditorLayer(app, it, Modifier.fillMaxSize()) }      // Editor über den Einstellungen
}

const val ABOUT_BUTTON = "Über CLAUDiA"
const val ABOUT_TITLE = "Über"
/** Gruppe der vier Menüpunkte oben rechts (⚙ · Zeitplan · ? · Über). */
const val TOP_MENU = "Menü der Kopfleiste"
const val ABOUT_BUTTONS = "Über-Knöpfe"
const val ABOUT_CLOSE = "Über schließen"
const val ABOUT_DIALOG = "Über-Dialog"
const val ABOUT_CHECK = "Jetzt nach Updates suchen"
const val ABOUT_STATUS = "Update-Status"
const val ABOUT_DISCLAIMER = "Disclaimer erneut anzeigen"
const val ABOUT_REPO = "GitHub-Repository"
const val REPO_URL = "https://github.com/meshchosei/claudia"

/** Meldung zum Ergebnis einer Update-Prüfung (DE/EN). */
fun updateStatusText(s: UpdateCheck.Status): String = when (s) {
    is UpdateCheck.Status.UpToDate -> tr("CLAUDiA v{0} ist aktuell", s.current)
    is UpdateCheck.Status.Available -> tr("Neue Version v{0} verfügbar (installiert: v{1})", s.release.version, AppVersion.NAME)
    is UpdateCheck.Status.Unreachable -> tr("Update-Prüfung nicht möglich: {0}", tr(s.reason))
    UpdateCheck.Status.Disabled -> tr("Update-Prüfung ist abgeschaltet (update_url=off)")
}

const val ABOUT_THIRD_PARTY = "Drittanbieter-Lizenzen"
const val ABOUT_LICENSE_BLOCK = "Lizenz-Angaben"
const val ABOUT_PRIVACY = "Datenschutz-Hinweis"
const val PRIVACY_DIALOG = "Datenschutz"
const val DISCLAIMER_PRIVACY = "Disclaimer: Datenschutz"
const val LICENSES_DIALOG = "Lizenzen"

/** Lizenztexte aus dem Paket: CLAUDiA (GPL-3.0) und Drittanbieter (THIRD-PARTY-LICENSES.md); null = nicht eingebettet. */
fun bundledLicense(name: String): String? = Claudia::class.java.getResourceAsStream("/$name")?.use { it.readBytes().toString(Charsets.UTF_8) }

/** „Drittanbieter: Apache 2.0 · OpenJDK GPLv2+CE“ → Übersicht aller Komponenten und Lizenzen (THIRD-PARTY-LICENSES.md). */
@Composable
fun LicensesDialog(onClose: () -> Unit) = DocInfoDialog(tr("Drittanbieter-Lizenzen"), LICENSES_DIALOG,
    bundledLicense("THIRD-PARTY-LICENSES.md") ?: tr("Lizenzübersicht nicht im Paket – siehe THIRD-PARTY-LICENSES.md in den Quellen."), onClose)

/** Datenschutzerklärung in der Oberflächensprache (DATENSCHUTZ.md bzw. PRIVACY.md). */
fun privacyText(): String? = bundledLicense(if (app.claudia.i18n.I18n.lang == app.claudia.i18n.Lang.EN) "PRIVACY.md" else "DATENSCHUTZ.md")

@Composable
fun PrivacyDialog(onClose: () -> Unit) = DocInfoDialog(tr("Datenschutz"), PRIVACY_DIALOG,
    privacyText() ?: tr("Datenschutzerklärung nicht im Paket – siehe DATENSCHUTZ.md in den Quellen."), onClose)

/** Kleines, ruhiges Info-Fenster: neutraler Balken, Markdown-Text scrollbar, „Schließen“. */
@Composable
private fun DocInfoDialog(title: String, desc: String, markdown: String, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    val scroll = rememberScrollState()
    BauhausDialog(onDismissRequest = onClose, color = b.muted, maxWidth = 740.dp, modifier = Modifier.width(720.dp).semantics { contentDescription = desc },
        title = { Text(title, fontSize = 15.sp) },
        text = {
            // Text links, rechts daneben dieselbe schlanke Bildlaufleiste wie in Chat, Einstellungen und Handbuch
            Box(Modifier.heightIn(max = 440.dp)) {
                Column(Modifier.padding(end = SIDE_SCROLLBAR_GAP + 4.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(4.dp)) { Handbook(markdown, scroll) }
                NoIntrinsics(Modifier.align(Alignment.CenterEnd).fillMaxHeight()) {
                    androidx.compose.foundation.VerticalScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(scroll),
                        Modifier.fillMaxHeight().semantics { contentDescription = desc + DOC_SCROLLBAR }, style = bauhausScrollbarStyle())
                }
            }
        },
        confirmButton = { NeutralButton(tr("Schließen")) { onClose() } })
}

const val DOC_SCROLLBAR = " – Bildlaufleiste"

/** Ruhige, anklickbare Info-Zeile im Sekundärgrau (ohne Link-Blau) mit kleinem ⓘ. */
@Composable
internal fun QuietInfoLine(text: String, desc: String, onClick: () -> Unit) {
    val b = LocalBauhaus.current
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = desc }
        .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon.Hand).clickable(onClick = onClick)) {
        Text(text, fontSize = 12.sp, color = b.muted)
        Text("  ⓘ", fontSize = 11.sp, color = b.muted)
    }
}

/** „Über CLAUDiA“ im ruhigen Bauhaus-Stil: Version, Lizenz, Repository, Update-Prüfung, Disclaimer. */
@Composable
fun AboutDialog(app: Claudia, onClose: () -> Unit) {
    val b = LocalBauhaus.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<UpdateCheck.Status?>(null) }
    var checking by remember { mutableStateOf(false) }
    var showDisclaimer by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }
    if (showDisclaimer) { DisclaimerDialog { showDisclaimer = false }; return }
    if (showLicenses) { LicensesDialog { showLicenses = false }; return }
    var showPrivacy by remember { mutableStateOf(false) }
    if (showPrivacy) { PrivacyDialog { showPrivacy = false }; return }
    BauhausDialog(onDismissRequest = onClose, color = b.blue, maxWidth = 560.dp, modifier = Modifier.width(520.dp).semantics { contentDescription = ABOUT_DIALOG },
        title = { Text(tr(ABOUT_TITLE)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SignetMark(36.dp); Spacer(Modifier.width(12.dp))
                    Column {
                        Text("CLAUDiA", fontWeight = FontWeight.Black, fontSize = 20.sp, letterSpacing = 1.5.sp)
                        Text("v${AppVersion.NAME} · Linux", fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = b.muted)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(tr("Persönliche KI-Coding- & System-Schwester für Linux"), fontSize = 13.sp)
                // Lizenzen: zwei ruhige Zeilen im Sekundärgrau; „Drittanbieter …“ öffnet ein kleines Info-Fenster
                Column(Modifier.padding(top = 4.dp).semantics { contentDescription = ABOUT_LICENSE_BLOCK }) {
                    Text(tr("Lizenz: GPL-3.0 (Open Source)"), fontSize = 12.sp, color = b.muted)
                    Text(COPYLEFT_LINE, fontSize = 12.sp, color = b.muted, modifier = Modifier.semantics { contentDescription = ABOUT_COPYLEFT })
                    QuietInfoLine(tr("Drittanbieter: Apache 2.0 · OpenJDK GPLv2+CE"), ABOUT_THIRD_PARTY) { showLicenses = true }
                    QuietInfoLine(tr("Datenschutz: keine Telemetrie · Cloud-Modelle senden Daten"), ABOUT_PRIVACY) { showPrivacy = true }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(REPO_URL, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = b.blue,
                        modifier = Modifier.clickable { openLink(REPO_URL) }.semantics { contentDescription = ABOUT_REPO })
                    Text(" ↗", fontSize = 13.sp, color = b.blue)
                }
                Spacer(Modifier.height(8.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(b.line.copy(alpha = 0.6f)))
                Spacer(Modifier.height(4.dp))
                val s = status
                Text(if (checking) tr("Suche nach Updates …") else s?.let { updateStatusText(it) } ?: tr("Beim Start wird einmal leise nach Updates gesucht."),
                    fontSize = 13.sp, fontWeight = if (s != null) FontWeight.Bold else FontWeight.Normal,
                    color = when (s) { is UpdateCheck.Status.UpToDate -> b.green; is UpdateCheck.Status.Available -> b.blue
                        is UpdateCheck.Status.Unreachable -> b.red; else -> b.muted },
                    modifier = Modifier.semantics { contentDescription = ABOUT_STATUS })
                if (s is UpdateCheck.Status.Available) Text(s.release.url + " ↗", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = b.blue,
                    modifier = Modifier.clickable { openLink(s.release.url) }.semantics { contentDescription = UPDATE_OPEN })
            }
        },
        // drei gleich breite Ein-Wort-Knöpfe in einer Reihe
        confirmButton = {
            Row(Modifier.fillMaxWidth().semantics { contentDescription = ABOUT_BUTTONS }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CalmButton(tr("Updates"), null, Modifier.weight(1f).semantics { contentDescription = ABOUT_CHECK }, enabled = !checking) {
                    checking = true
                    scope.launch { status = runCatching { app.checkUpdateNow() }.getOrElse { UpdateCheck.Status.Unreachable(it.message ?: "Fehler") }; checking = false }
                }
                CalmButton(tr("Disclaimer"), null, Modifier.weight(1f).semantics { contentDescription = ABOUT_DISCLAIMER }) { showDisclaimer = true }
                NeutralButton(tr("Schließen"), Modifier.weight(1f).semantics { contentDescription = ABOUT_CLOSE }) { onClose() }
            }
        })
}
