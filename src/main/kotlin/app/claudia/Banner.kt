package app.claudia

import java.io.FileOutputStream
import java.io.FileDescriptor
import java.io.PrintStream

/** CLAUDiA-ASCII-Banner (Ressource `banner.txt`, byte-genau) mit Hilfe-, Versions- und Start-Hinweistexten. */
object Banner {
    /** Das Banner exakt wie in `banner.txt` (8 Zeilen, mit abschließendem Zeilenumbruch). */
    val TEXT: String by lazy {
        Banner::class.java.getResourceAsStream("/banner.txt")?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "CLAUDiA\n"
    }

    /** Start-Hinweis (Terminal und Dialog beim ersten Start). */
    const val DISCLAIMER = "CLAUDiA ist ein persönlicher, experimenteller KI-Agent. Er liest und ändert Dateien und führt Befehle aus – " +
        "schreibende und kritische Aktionen nur nach deiner Freigabe. KI-Antworten können falsch sein: Änderungen prüfen, " +
        "wichtige Daten sichern. Nutzung auf eigene Verantwortung, ohne Gewähr."

    fun version(): String = TEXT + "\nCLAUDiA ${AppVersion.NAME}\n"

    fun help(): String = TEXT + """
        |
        |CLAUDiA ${AppVersion.NAME} – persönlicher KI-Coding- & System-Agent (Compose Desktop, bidirektionales MCP)
        |
        |Aufruf:  claudia [Option]
        |  (ohne)       Oberfläche starten; der aktuelle Ordner wird zum Arbeitsordner (außer / und ~)
        |  --help, -h   diese Hilfe
        |  --version    Banner und Version
        |  --selftest   gebündelte Java-Module prüfen (Exit-Code 0 = alles da)
        |
        |MCP-Server für Claude Code: http://127.0.0.1:47920/mcp (Bearer-Token in der Seitenleiste)
        |Konfiguration: ~/.config/claudia/config.properties
        |
        |$DISCLAIMER
        |""".trimMargin()

    /** Text, den CLAUDiA beim Start der Oberfläche ins Terminal schreibt. */
    fun startText(): String = TEXT + "\n" + DISCLAIMER + "\n"

    /** UTF-8-Ausgabe unabhängig von der Terminal-Locale (©, 🄯, ∆, Ð, Þ, µ, ⌊). */
    fun print(text: String) {
        val out = PrintStream(FileOutputStream(FileDescriptor.out), true, Charsets.UTF_8)
        out.print(text); out.flush()
    }
}
