package app.claudia.llm

import java.io.File

/**
 * Vom Nutzer ausgeschlossene Modelle – dauerhaft in `~/.config/claudia/excluded_models.txt` (ein Modell-Schlüssel
 * `ANBIETER:modell` je Zeile, `#` = Kommentar). Ausgeschlossene Modelle fehlen im Modell-Dropdown und werden nie als
 * Ausweichmodell (429/401) gewählt, bleiben aber in der Anbieter-Liste sichtbar, damit man sie wieder einschalten kann.
 */
class ExcludedModels(val file: File) {
    private val keys = LinkedHashSet<String>()
    /** Muster-Zeilen `re:<regex>` (gegen `ANBIETER:modell`, z. B. aus dem Starter-Paket). */
    private val patterns = LinkedHashSet<String>()
    /** Ausnahmen `+ANBIETER:modell`: trotz Muster aktiv (der Nutzer hat das Modell wieder eingeschaltet). */
    private val allowed = LinkedHashSet<String>()

    init { load() }

    /** Datei neu einlesen (nach Starter-Setup oder Import). */
    fun reload() = load()

    @Synchronized private fun load() {
        keys.clear(); patterns.clear(); allowed.clear()
        runCatching { file.readLines() }.getOrNull()?.map { it.trim() }?.filter { it.isNotEmpty() && !it.startsWith("#") }?.forEach { l ->
            when {
                l.startsWith(PATTERN) -> l.removePrefix(PATTERN).trim().takeIf { p -> runCatching { Regex(p) }.isSuccess }?.let { patterns += it }
                l.startsWith("+") -> allowed += l.removePrefix("+").trim()
                else -> keys += l
            }
        }
    }

    /** Ausdrücklich ausgeschlossene Schlüssel (ohne Muster). */
    @Synchronized fun all(): Set<String> = keys.toSet()
    @Synchronized fun patterns(): List<String> = patterns.toList()
    @Synchronized operator fun contains(key: String) = key in keys || (key !in allowed && patterns.any { Regex(it).containsMatchIn(key) })

    /** Wirksam ausgeschlossen unter [models]: ausdrückliche Schlüssel plus alle Modelle, auf die ein Muster passt. */
    @Synchronized fun effective(models: List<LlmModel>): Set<String> = keys + models.map { it.key }.filter { it in this }

    /** [key] aus- (true) oder wieder einschließen (false); speichert sofort. true = geändert. */
    @Synchronized fun set(key: String, excluded: Boolean): Boolean {
        val before = key in this
        if (excluded) { keys += key; allowed -= key } else { keys -= key; if (patterns.any { Regex(it).containsMatchIn(key) }) allowed += key }
        val changed = before != (key in this)
        if (changed) save()
        return changed
    }

    /** Muster ergänzen (z. B. Starter-Paket); true = neu. */
    @Synchronized fun addPattern(regex: String): Boolean {
        Regex(regex)
        val added = patterns.add(regex)
        if (added) save()
        return added
    }

    @Synchronized private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(HEADER + patterns.joinToString("") { "$PATTERN$it\n" } + keys.joinToString("") { "$it\n" } + allowed.joinToString("") { "+$it\n" })
        }
    }

    companion object {
        const val FILE_NAME = "excluded_models.txt"
        const val PATTERN = "re:"
        private const val HEADER = "# Von CLAUDiA ausgeschlossene Modelle (ANBIETER:modell je Zeile) – nicht im Dropdown, nie Ausweichmodell.\n" +
            "# re:<regex> schließt alle passenden Modelle aus, +ANBIETER:modell nimmt eines davon wieder auf.\n"

        /** Ohne ausgeschlossene Modelle. */
        fun filter(models: List<LlmModel>, excluded: Set<String>): List<LlmModel> =
            if (excluded.isEmpty()) models else models.filter { it.key !in excluded }
    }
}
