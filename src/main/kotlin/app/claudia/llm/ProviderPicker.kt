package app.claudia.llm

/**
 * Zweistufige LLM-Auswahl (Kopfleiste): erst der Anbieter, dann nur dessen Modelle. Reine Logik ohne Oberfläche –
 * die Dropdowns in `TopBar.kt` zeigen nur, was hier berechnet wird.
 */
object ProviderPicker {
    /** Einsatzbereitschaft eines Anbieters (Statuspunkt im Anbieter-Dropdown). */
    enum class Ready { READY, DOWN, ERROR }

    /**
     * Ein Eintrag des Anbieter-Dropdowns. [name] = [Provider.name] (Schlüssel der Modelle), [count] = wählbare Modelle
     * (ohne ausgeschlossene), [error] = Grund, falls der Live-Abruf scheiterte (Tooltip).
     */
    data class Entry(val name: String, val label: String, val count: Int, val ready: Ready, val error: String? = null,
                     val local: Boolean = false, val anonymous: Boolean = false)

    /**
     * Anbieter mit mindestens einem wählbaren Modell, in der Reihenfolge der Fähigkeiten-Sortierung (lokal, CLI, Gateway,
     * mit Key, anonym …). Anbieter ohne Modelle, deren Abruf scheiterte ([errors]), stehen am Ende mit Fehlerpunkt – so
     * bleibt ein `401` oder Timeout sichtbar statt still eine leere Liste zu hinterlassen.
     */
    fun providers(models: List<LlmModel>, excluded: Set<String> = emptySet(), down: Set<String> = emptySet(),
                  errors: Map<String, String> = emptyMap(), errorLabels: Map<String, String> = emptyMap()): List<Entry> {
        val visible = ExcludedModels.filter(models, excluded)
        val byProvider = LlmModel.sortByCapability(visible).groupBy { it.provider.name }
        val entries = byProvider.map { (name, list) ->
            val first = list.first().provider
            val usable = list.count { it.key !in down }
            Entry(name, first.label, list.size, when { usable == 0 -> Ready.DOWN; errors[name] != null -> Ready.ERROR; else -> Ready.READY },
                errors[name], first.local || first.cli != null, list.all { it.anonymous })
        }
        val missing = errors.filterKeys { it !in byProvider }.map { (name, why) -> Entry(name, errorLabels[name] ?: name, 0, Ready.ERROR, why) }
        return entries + missing
    }

    /** Anzeige-Reihenfolge der Anbieter: A–Z nach Beschriftung, Groß-/Kleinschreibung egal. */
    fun <T> alphabetical(items: List<T>, label: (T) -> String): List<T> = items.sortedBy { label(it).lowercase() }

    /**
     * Modelle genau eines Anbieters: ohne ausgeschlossene ([excluded]); angepinnte ([pinned], Modell-IDs aus `providers.json`)
     * und Favoriten ([favorites], Modell-Schlüssel) ganz oben, der Rest in der Reihenfolge der Fähigkeiten-Sortierung.
     */
    fun modelsFor(models: List<LlmModel>, provider: String, excluded: Set<String> = emptySet(),
                  pinned: List<String> = emptyList(), favorites: Set<String> = emptySet()): List<LlmModel> {
        val own = LlmModel.sortByCapability(ExcludedModels.filter(models, excluded).filter { it.provider.name == provider })
        val pins = pinned.mapNotNull { id -> own.firstOrNull { it.id == id } }
        val stars = own.filter { it.key in favorites && pins.none { p -> p.key == it.key } }
        val top = (pins + stars).map { it.key }.toSet()
        return pins + stars + own.filter { it.key !in top }
    }

    /**
     * Modell nach einem Anbieterwechsel: das zuletzt genutzte ([lastKey], falls es zu diesem Anbieter gehört und wählbar ist),
     * sonst das erste angepinnte bzw. favorisierte, sonst das erste erreichbare der Liste – null, wenn der Anbieter keines hat.
     */
    fun modelAfterSwitch(models: List<LlmModel>, provider: String, lastKey: String? = null, excluded: Set<String> = emptySet(),
                         pinned: List<String> = emptyList(), favorites: Set<String> = emptySet(), down: Set<String> = emptySet()): LlmModel? {
        val list = modelsFor(models, provider, excluded, pinned, favorites).filter { it.key !in down }
        return list.firstOrNull { it.key == lastKey } ?: list.firstOrNull()
    }
}
