package app.claudia

import app.claudia.i18n.tr

/**
 * Eingebaute Hilfe („?“-Knopf, F1, `/help`): Abschnitte aus den **laufenden** Daten (eigene /befehle, Werkzeuge der
 * Schwester, MCP-Werkzeuge dieser Instanz, Kommandozeile) plus feste Tastenkürzel und Orte – und das komplette
 * `HANDBUCH.md` (beim Bau als Ressource eingebettet).
 */
object Help {
    data class Entry(val key: String, val text: String)
    data class Section(val title: String, val entries: List<Entry> = emptyList(), val block: String? = null)

    /** Tastenkürzel der Oberfläche mit [bindings] (Vorgabe: Belegung des Betriebssystems) – dieselbe Liste wie in den Einstellungen. */
    fun shortcuts(bindings: Map<ShortcutAction, KeyCombo> = ShortcutAction.entries.associateWith { KeyCombo.parse(it.default(ShortcutPreset.forOs()))!! }): List<Entry> =
        app.claudia.ui.ShortcutOverview.groups(bindings).flatMap { g -> g.items.map { Entry(it.keys(), tr(it.label)) } }

    /** Tastenkürzel mit der Vorgabe-Belegung. */
    val SHORTCUTS: List<Entry> get() = shortcuts()

    /** Wichtige Dateien und Orte. */
    val PLACES = listOf(
        Entry("~/.config/claudia/config.properties", "Einstellungen, Keys, MCP-Server, Token (nur für dich lesbar)"),
        Entry("~/.config/claudia/commands/", "eigene /befehle (global), *.md oder *.txt, Platzhalter {{input}}"),
        Entry("<Arbeitsordner>/.claudia/commands/", "eigene /befehle für dieses Projekt (Vorrang vor global)"),
        Entry("~/.config/claudia/memory.md", "globales Gedächtnis (Fakten über dich und deine Umgebung)"),
        Entry("<Arbeitsordner>/.claudia/memory.md", "Projekt-Gedächtnis"),
        Entry("~/.config/claudia/providers.json", "Free-LLM-Katalog (bearbeitbar)"),
        Entry("~/.config/claudia/excluded_models.txt", "ausgeschlossene Modelle"),
        Entry("~/.config/claudia/model_health.json", "Erreichbarkeit der Modelle (★)"),
        Entry("~/.config/claudia/secure_clones.json", "gebaute abgesicherte Klone mit Schlüssel (0600)"),
        Entry("~/.config/claudia/remotes.json", "eingetragene Remote-/Tunnel-Klone"),
        Entry("~/.config/claudia/shortcuts.json", "Tastenkürzel (Vorgabe bzw. eigene Belegung)"),
        Entry("~/.config/claudia/schedules.json", "Zeitplan / Automationen"),
        Entry("~/.local/state/claudia/mother.lock", "Sperre der Mutter-Instanz"),
        Entry("~/.local/share/claudia/history/", "Sitzungsarchiv (search_history)"),
        Entry("~/claudia-clones/", "gebaute Klon-Pakete (.tar.gz/.deb, start.sh, stop.sh)"),
        Entry("~/.local/state/claudia/headless.log", "Log von --daemon-Starts"),
        Entry("HANDBUCH.md", "vollständige Anleitung (auch hier unter „Handbuch“)"),
    )

    /** `/help` im Gespräch. */
    fun slashText(app: Claudia): String {
        val cmds = app.slash.list()
        return buildString {
            append(tr("Eigene /befehle:")).append('\n')
            if (cmds.isEmpty()) append("  ").append(tr("(keine – lege .md-Dateien in ~/.config/claudia/commands/ an)")).append('\n')
            cmds.forEach { c -> append("  /${c.name}").append(if (c.project) " [${tr("Projekt")}]" else "").append(" – ").append(c.summary).append('\n') }
            append("  /help – ").append(tr("diese Liste")).append('\n')
            append(tr("Aufruf: /name [Zusatztext] – der Zusatztext ersetzt {{input}} in der Vorlage.")).append('\n')
            append(tr("Vollständige Hilfe mit allen Funktionen: „?“ oben rechts oder F1."))
        }
    }

    fun sections(app: Claudia): List<Section> = listOf(
        Section(tr("Eigene /befehle"), app.slash.list().map { Entry("/${it.name}" + if (it.project) " [${tr("Projekt")}]" else "", it.summary) } +
            Entry("/help", tr("alle /befehle im Gespräch auflisten"))),
        Section(tr("Tastenkürzel"), shortcuts(app.shortcuts.state.value.bindings)),
        Section(tr("Werkzeuge der Schwester"), app.tools.all.map { Entry(it.name, firstSentence(it.description)) }),
        Section(tr("MCP-Werkzeuge dieser Instanz (eingehend)"), app.servedTools().map { Entry(it.name, firstSentence(it.description)) }),
        Section(tr("Kommandozeile"), block = Banner.options().trim()),
        Section(tr("Dateien & Orte"), PLACES),
        Section(tr("Abgesicherte Headless-Klone"), listOf(Entry(
            tr("Pro Zielrechner: maximal ein abgesicherter Headless-Klon"),
            tr("Pro Zielrechner ist maximal ein abgesicherter Headless-Klon zulässig – beim Installieren eines neuen Klon-Pakets wird ein älterer Klon auf demselben System automatisch abgelöst. Für mehrere parallele Instanzen auf einem Rechner bitte weitere Instanzen der Vollversion verwenden.")
        )))
    )

    /** Erster Satz – Abkürzungen wie „z. B.“, „bzw.“, „ca.“ beenden keinen Satz; lange Sätze an einer Wortgrenze mit „…“. */
    fun firstSentence(s: String): String {
        val end = Regex("""[.!?](?=\s+[A-ZÄÖÜ(„"]|$)""").findAll(s).firstOrNull { m ->
            val word = s.substring(0, m.range.first).takeLastWhile { !it.isWhitespace() && it != '(' }
            word.length > 2 && word.lowercase() !in ABBREV && !word.matches(Regex("""\d+"""))
        }?.range?.first
        val first = (if (end != null) s.substring(0, end + 1) else s).trim()
        return if (first.length <= 240) first else first.take(240).substringBeforeLast(' ') + " …"
    }
    private val ABBREV = setOf("bzw", "usw", "ggf", "inkl", "evtl", "vgl", "max", "min", "ca", "etc", "sog", "zb", "dh")

    /** Das Handbuch (eingebettet aus HANDBUCH.md), null = nicht im Paket. */
    fun handbook(): String? = Help::class.java.getResourceAsStream("/HANDBUCH.md")?.use { it.readBytes().toString(Charsets.UTF_8) }
}
