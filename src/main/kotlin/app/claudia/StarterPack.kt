package app.claudia

import app.claudia.agent.SlashCommands
import app.claudia.core.Config
import app.claudia.llm.CatalogSources
import app.claudia.llm.CliBackends
import app.claudia.llm.ExcludedModels
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * „Nicht nackt starten“: kuratierte Grundkonfiguration für den ersten Start.
 * - freie Katalog-Quellen aktiv (awesome-freellm-apis + mnfst; anonyme Anbieter wie LLM7, OVHcloud, Kilo Code sofort nutzbar),
 * - bekannte Dummy-/Test-/Schrott-Modelle per Muster ausgeschlossen (`excluded_models.txt`, `re:`-Zeilen),
 * - lokale Ollama-/LM-Studio- und CLI-Erkennung (Vorlage `cli_backends.txt`),
 * - nützliche `/slash`-Befehle (`~/.config/claudia/commands/`),
 * - Erreichbarkeits-Check wöchentlich.
 * Dieselbe Konfiguration gibt es als `claudia-starter-config.zip` (Format von „Setup importieren“).
 */
object StarterPack {
    const val OFFERED_KEY = "starter_offered"
    const val APPLIED_KEY = "starter_applied"
    const val ZIP_NAME = "claudia-starter-config.zip"

    /** Muster für Modelle, die nur Platzhalter, Tests oder keine Chat-Modelle sind. */
    val EXCLUDE_PATTERNS = listOf(
        """(?i)(^|[/:_.-])(test|testing|dummy|mock|echo|demo|placeholder|sample|example|debug)([/:_.-]|$)""",
        """(?i)(embed|rerank|moderation|guard|safety|whisper|tts|transcri|image-gen|text-to-image|ocr)""",
        """(?i)(^|[/:_-])(babbage|davinci|ada|curie)(-\d+)?$""",
    )

    /** Zusätzliche Befehle (die drei Grund-Beispiele legt [SlashCommands.seed] an). */
    val EXTRA_COMMANDS = listOf(
        "explain.md" to """
            # Code erklären
            Erkläre verständlich und knapp, was der folgende Code bzw. die genannte Datei tut – Aufbau, wichtige Abläufe,
            Stolperstellen. Lies die Dateien selbst (read_file/search_files), statt zu raten.
            Was genau: {{input}}
            """.trimIndent() + "\n",
        "tests.md" to """
            # Tests ausführen und auswerten
            Finde heraus, wie dieses Projekt getestet wird (gradlew, npm, pytest, cargo …), führe die Tests aus und fasse das
            Ergebnis zusammen: was schlägt fehl, warum, und was wäre die kleinste Korrektur? Ändere ohne Rückfrage nichts.
            {{input}}
            """.trimIndent() + "\n",
        "fix.md" to """
            # Fehler beheben
            Behebe den folgenden Fehler im Arbeitsordner: Ursache finden, kleinste saubere Korrektur umsetzen, danach bauen
            und testen. Melde, was du geändert hast.
            Fehler: {{input}}
            """.trimIndent() + "\n",
    )

    /** Starter-Einstellungen in `config.properties` (ohne Keys). */
    val SETTINGS = linkedMapOf("health_interval_days" to "7", OFFERED_KEY to "true", APPLIED_KEY to AppVersion.NAME)

    /**
     * Angebot zeigen? Nie, wenn schon angeboten. Beim frischen (nackten) Erststart immer – auch wenn z. B. `HF_TOKEN` in
     * `~/.bashrc` steht; bei älteren Installationen nur, wenn keinerlei Online-Key gefunden wurde.
     */
    fun needed(config: Config, keySources: Map<String, String>): Boolean = config[OFFERED_KEY] != "true" && (config["online_sources"] == "off" ||
        keySources.isEmpty() && config.all().keys.none { it.matches(Regex("""provider\..+\.key|openrouter_api_key""")) })

    /** Starter-Konfiguration in [configDir] anlegen (vorhandene Dateien/Befehle bleiben, Muster werden ergänzt). */
    fun apply(config: Config): List<String> {
        val done = mutableListOf<String>()
        val dir = config.dir.apply { mkdirs() }
        File(dir, "catalog_sources.txt").takeIf { !it.isFile }?.let { it.writeText(CatalogSources.DEFAULT_TEXT); done += "catalog_sources.txt" }
        File(dir, "cli_backends.txt").takeIf { !it.isFile }?.let { it.writeText(CliBackends.DEFAULT_TEXT); done += "cli_backends.txt" }
        val ex = ExcludedModels(File(dir, ExcludedModels.FILE_NAME))
        val added = EXCLUDE_PATTERNS.count { ex.addPattern(it) }
        if (added > 0) done += "excluded_models.txt (+$added Muster)"
        val slash = SlashCommands(SlashCommands.defaultDir(dir)) { null }
        slash.seed()
        EXTRA_COMMANDS.forEach { (n, t) -> File(SlashCommands.defaultDir(dir), n).takeIf { !it.exists() }?.let { it.parentFile.mkdirs(); it.writeText(t); done += "commands/$n" } }
        SETTINGS.forEach { (k, v) -> config[k] = v }
        return done
    }

    /** Dieselbe Konfiguration als Setup-Archiv (für GitHub-Release und „Setup importieren“). */
    fun writeZip(target: File) {
        target.absoluteFile.parentFile?.mkdirs()
        val props = java.util.Properties().apply { SETTINGS.forEach { (k, v) -> setProperty(k, v) } }
        val cfg = java.io.ByteArrayOutputStream().also { props.store(it, "CLAUDiA Starter-Setup") }.toByteArray()
        val excluded = "# Starter-Setup: Platzhalter-, Test- und Nicht-Chat-Modelle ausgeschlossen\n" + EXCLUDE_PATTERNS.joinToString("") { "${ExcludedModels.PATTERN}$it\n" }
        val commands = SlashCommands.EXAMPLES + EXTRA_COMMANDS
        ZipOutputStream(target.outputStream()).use { z ->
            fun put(name: String, text: String) { z.putNextEntry(ZipEntry(name).apply { time = 0 }); z.write(text.toByteArray()); z.closeEntry() }
            put(app.claudia.core.SetupBackup.MANIFEST, JSONObject().put("app", "CLAUDiA").put("version", AppVersion.NAME).put("starter", true)
                .put("keys", "OMIT").put("files", listOf("catalog_sources.txt", "cli_backends.txt", ExcludedModels.FILE_NAME) + commands.map { "commands/${it.first}" }).toString(2))
            put(app.claudia.core.SetupBackup.CONFIG, String(cfg))
            put("catalog_sources.txt", CatalogSources.DEFAULT_TEXT)
            put("cli_backends.txt", CliBackends.DEFAULT_TEXT)
            put(ExcludedModels.FILE_NAME, excluded)
            commands.forEach { (n, t) -> put("commands/$n", t) }
            put("LIESMICH.txt", README)
        }
    }

    const val README = "CLAUDiA Starter-Setup\n\nIn CLAUDiA: Einstellungen → Backup & Restore → „Setup importieren (.zip)“ und diese Datei wählen.\n" +
        "Enthält freie Katalog-Quellen, CLI-Backend-Vorlage, Ausschluss-Muster für Platzhalter-/Test-Modelle, nützliche /slash-Befehle.\n" +
        "Keine Keys, keine persönlichen Daten.\n" +
        "CLAUDiA: Copyleft 🄯 2026 AHGH · Lizenz GPL-3.0\n"
}

/** `./gradlew starterZip`: schreibt `claudia-starter-config.zip` an den übergebenen Pfad. */
fun main(args: Array<String>) {
    val target = File(args.firstOrNull() ?: StarterPack.ZIP_NAME)
    StarterPack.writeZip(target)
    println("Starter-Setup: ${target.path}")
}
