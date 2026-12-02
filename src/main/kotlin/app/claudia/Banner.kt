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
    const val DISCLAIMER = "Nutzung auf eigene Verantwortung. CLAUDiA ist eine experimentelle KI-Schwester: KI-Ausgaben können falsch " +
        "sein – bitte kritisch prüfen. System- und Shell-Befehle sowie Dateiänderungen nur nach eigener Prüfung freigeben. " +
        "Keine Gewährleistung."

    fun version(): String = TEXT + "\nCLAUDiA ${AppVersion.NAME}\n"

    /** Abgesicherter Klon: nur die Versionsnummer (keine Pfade, Token-Hinweise oder Optionen). */
    fun quiet(): String = "CLAUDiA ${AppVersion.NAME}\n"

    fun help(): String = TEXT + options()

    /** Aufruf und Optionen (ohne Banner) – auch für das Hilfe-Overlay der Oberfläche. */
    fun options(): String = """
        |
        |CLAUDiA ${AppVersion.NAME} – persönliche KI-Coding- & System-Schwester (Compose Desktop, bidirektionales MCP)
        |
        |Aufruf:  claudia [Option]
        |  (ohne)       Oberfläche starten; der aktuelle Ordner wird zum Arbeitsordner (außer / und ~)
        |  --help, -h   diese Hilfe
        |  --version    Banner und Version
        |  --selftest   gebündelte Java-Module prüfen (Exit-Code 0 = alles da)
        |  --headless   ohne Fenster als Hintergrund-Klon (MCP-Server, LAN-Discovery, LLM-Pool, delegate_task)
        |    --port <n>   MCP-Port, belegt → nächster freier (bis +19); ohne: 47920..47929
        |    --strict-port  genau den --port nutzen, belegt → Exit-Code 1
        |    --name <n>   Klon-Name/ID (z. B. mini-server)
        |    --local      nur 127.0.0.1 statt LAN
        |    --bind-all   abgesicherter Klon: auf allen Schnittstellen statt nur 127.0.0.1
        |    --daemon     im Hintergrund starten (setsid/nohup) und sofort zurückkehren
        |    --no-auth    im LAN ohne Token (nur private Netze; auch lan_no_auth=true)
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
        out.print(console(text)); out.flush()
    }

    /**
     * Konsolen-Ausgabe: beginnt sie mit dem ASCII-Banner, steht davor ein Zeilenumbruch – so landet die erste Banner-Zeile
     * nie neben dem Shell-Prompt, sondern das ganze Banner steht ab Zeile 1 linksbündig untereinander.
     */
    fun console(text: String): String = if (text.startsWith(TEXT)) "\n" + text else text
}
