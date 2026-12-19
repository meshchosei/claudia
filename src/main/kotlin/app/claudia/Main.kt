package app.claudia

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.claudia.ui.Signet
import app.claudia.ui.handleShortcut
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.claudia.ui.Palette
import app.claudia.i18n.tr
import app.claudia.i18n.Lang
import app.claudia.ui.ClaudiaApp
import app.claudia.ui.DetachedWindows
import app.claudia.ui.WindowFocusEffect
import app.claudia.ui.HandoverDialog
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.StartDisclaimer
import app.claudia.ui.WorkModeWindowEffect
import app.claudia.ui.systemPrefersDark
import java.awt.Dimension
import java.io.File
import javax.swing.JFileChooser

/** Text für `--help`/`-h`/`--version` (null = keine dieser Optionen); im abgesicherten Klon nur die Versionsnummer. */
fun cliText(args: Array<String>, lock: app.claudia.core.SecureLock = EmbeddedSecurity.lock): String? = when {
    "--help" in args || "-h" in args -> if (lock.quiet) Banner.quiet() else Banner.help()
    "--version" in args -> if (lock.quiet) Banner.quiet() else Banner.version()
    else -> null
}

fun main(args: Array<String>) {
    cliText(args)?.let { Banner.print(it); return }
    if ("--selftest" in args) { kotlin.system.exitProcess(SelfTest.run()) }
    // abgesicherter Klon: immer ohne Fenster (Mietserver haben kein Display)
    if ("--headless" in args || EmbeddedSecurity.lock.active) { kotlin.system.exitProcess(Headless.run(args)) }
    Banner.print(Banner.startText())
    val app = Claudia()
    // auch bei Abmelden/SIGTERM (ohne Fenster-Schließen): Tabs und Ansicht sichern
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { app.saveTabs() } })
    // Sprache: gespeicherte Wahl, beim allerersten Start die Systemsprache (de → Deutsch, sonst Englisch) – und merken
    app.setLanguage(Lang.resolve(app.config.language))
    // clone_shutdown (nur nach Freigabe durch den Menschen): Fenster schließen und beenden
    app.onRemoteShutdown = { app.shutdown(); kotlin.system.exitProcess(0) }
    app.onRemoteRestart = { Daemon.restart(args, Daemon.defaultLog()); app.shutdown(); kotlin.system.exitProcess(0) }
    // Erststart: erst nach „Verstanden & starten“ im Splash-Fenster wird der Start abgeschlossen (Server, Modelle, Update-Check)
    val finishStart = { app.start(); app.checkForUpdate() }    // Update-Check: leise, einmalig, 4 s Timeout – nur bei neuerer Version ein Hinweis
    if (!needsSplash(app.config)) finishStart()
    val systemDark = systemPrefersDark()
    application {
        var ready by remember { mutableStateOf(!needsSplash(app.config)) }
        if (!ready) {
            Window(onCloseRequest = { app.shutdown(); exitApplication() }, title = "CLAUDiA v${AppVersion.NAME}", resizable = false,
                icon = remember { androidx.compose.ui.graphics.painter.BitmapPainter(Signet.icon(256).toComposeImageBitmap()) },
                state = rememberWindowState(size = DpSize(860.dp, 720.dp), position = WindowPosition(Alignment.Center))) {
                ClaudiaTheme(systemDark, Palette.of(app.config.palette)) {
                    StartDisclaimer(onAccept = { acceptFirstStart(app.config); finishStart(); ready = true },
                        onQuit = { app.shutdown(); exitApplication() })
                }
            }
            return@application
        }
        // Schließen der Mutter mit laufenden Schwestern → erst fragen (Übergabe oder ohne Mutter beenden)
        var askHandover by remember { mutableStateOf(false) }
        // Ordnerwahl für Strg+O auf Fensterebene (wird gesetzt, sobald das Fenster steht)
        var folderPicker by remember { mutableStateOf<(() -> java.io.File?)?>(null) }
        val quit = { app.shutdown(); exitApplication() }
        // Design gilt für Haupt- und Einzel-Fenster gemeinsam
        var theme by remember { mutableStateOf(app.config.theme) }
        val dark = when (theme) { "DARK" -> true; "LIGHT" -> false; else -> systemDark }
        var palette by remember { mutableStateOf(Palette.of(app.config.palette)) }
        DetachedWindows(app, dark, palette)
        val windowState = rememberWindowState(size = DpSize(1360.dp, 860.dp), position = WindowPosition(Alignment.Center))
        // v0.9.35: Multi-Tab-Arbeitsmodus maximiert das Fenster, beim Beenden zurück zur vorherigen Größe
        WorkModeWindowEffect(app.stage, windowState)
        Window(onCloseRequest = { if (app.isMother && app.handoverCandidates().isNotEmpty()) askHandover = true else quit() }, title = "CLAUDiA ${AppVersion.NAME}", icon = remember { androidx.compose.ui.graphics.painter.BitmapPainter(Signet.icon(256).toComposeImageBitmap()) },
            onPreviewKeyEvent = { handleShortcut(app, it, folderPicker) },
            state = windowState) {
            window.minimumSize = Dimension(1000, 640)
            WindowFocusEffect(app, null, window)
            ClaudiaTheme(dark, palette) {
                if (askHandover) HandoverDialog(app, onExit = quit, onCancel = { askHandover = false })
                val pickFolder: () -> java.io.File? = {
                    val c = JFileChooser(app.workspace.value).apply { fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; dialogTitle = tr("Arbeitsordner wählen") }
                    if (c.showOpenDialog(window) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
                }
                folderPicker = pickFolder
                ClaudiaApp(app, theme, onTheme = { theme = it; app.config.theme = it }, pickFolder = pickFolder,
                    palette = palette, onPalette = { palette = it; app.config.palette = it.name })
            }
        }
    }
}

/**
 * „Verstanden & starten“ beim Erststart: Hinweis merken und – bei einer frischen Installation – nackt starten
 * (`online_sources=off`: nur lokale LLMs, bis Starter-Setup oder Einstellungen freie Online-Quellen einschalten).
 */
fun acceptFirstStart(config: app.claudia.core.Config) {
    config.disclaimerAccepted = true
    if (!config.onlineSourcesDecided) config.onlineSources = false
}

/** Erststart-Splash nötig? (solange `disclaimer_accepted_version` nicht gespeichert ist) */
fun needsSplash(config: app.claudia.core.Config): Boolean = !config.splashAccepted

/** `--selftest`: prüft im installierten Paket die nötigen JDK-Module (HTTP-Client, HTTP-Server, HTTPS/EC). */
object SelfTest {
    fun run(): Int {
        val checks = listOf(
            "java.net.http (LLM-Anbindung)" to { Class.forName("java.net.http.HttpClient"); true },
            "jdk.httpserver (MCP-Server)" to { Class.forName("com.sun.net.httpserver.HttpServer"); true },
            "jdk.crypto.ec (HTTPS zu OpenRouter)" to { java.security.Security.getProvider("SunEC") != null },
            "org.json" to { Class.forName("org.json.JSONObject"); true },
            "Konfig-Ordner" to { File(System.getProperty("user.home"), ".config").isDirectory },
        )
        var fail = 0
        for ((n, c) in checks) { val ok = runCatching(c).getOrDefault(false); if (!ok) fail++; println((if (ok) "OK   " else "FEHLT ") + n) }
        return if (fail == 0) 0 else 1
    }
}
