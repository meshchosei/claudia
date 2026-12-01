package app.claudia.llm

import java.io.File

/**
 * Vom Nutzer ausgeschlossene Modelle – dauerhaft in `~/.config/claudia/excluded_models.txt` (ein Modell-Schlüssel
 * `ANBIETER:modell` je Zeile, `#` = Kommentar). Ausgeschlossene Modelle fehlen im Modell-Dropdown und werden nie als
 * Ausweichmodell (429/401) gewählt, bleiben aber in der Anbieter-Liste sichtbar, damit man sie wieder einschalten kann.
 */
class ExcludedModels(val file: File) {
    private val keys = LinkedHashSet<String>()

    init { load() }

    @Synchronized private fun load() {
        keys.clear()
        runCatching { file.readLines() }.getOrNull()?.map { it.trim() }?.filter { it.isNotEmpty() && !it.startsWith("#") }?.forEach { keys += it }
    }

    @Synchronized fun all(): Set<String> = keys.toSet()
    @Synchronized operator fun contains(key: String) = key in keys

    /** [key] aus- (true) oder wieder einschließen (false); speichert sofort. true = geändert. */
    @Synchronized fun set(key: String, excluded: Boolean): Boolean {
        val changed = if (excluded) keys.add(key) else keys.remove(key)
        if (changed) save()
        return changed
    }

    @Synchronized private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(HEADER + keys.joinToString("") { "$it\n" })
        }
    }

    companion object {
        const val FILE_NAME = "excluded_models.txt"
        private const val HEADER = "# Von CLAUDiA ausgeschlossene Modelle (ANBIETER:modell je Zeile) – nicht im Dropdown, nie Ausweichmodell.\n"

        /** Ohne ausgeschlossene Modelle. */
        fun filter(models: List<LlmModel>, excluded: Set<String>): List<LlmModel> =
            if (excluded.isEmpty()) models else models.filter { it.key !in excluded }
    }
}
