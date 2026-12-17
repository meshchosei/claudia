package app.claudia

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Aufteilung der Chat-Bühne (v0.9.35): Einzelansicht, 2 bzw. 3 Tabs nebeneinander oder 2×2-Raster. */
enum class PaneLayout(val panes: Int, val label: String, val cols: Int, val rows: Int) {
    ONE(1, "1", 1, 1), TWO(2, "2", 2, 1), THREE(3, "3", 3, 1), GRID(4, "2×2", 2, 2);
}

/**
 * Zustand des Multi-Tab-Arbeitsmodus (v0.9.35) – reine Logik ohne Compose, damit Kopfleiste, Tastenkürzel, Fenster
 * (Main.kt) und Tests denselben Stand sehen:
 *  - [layout]: wie viele Tabs gleichzeitig auf der Bühne stehen,
 *  - [workMode]: Arbeitsmodus (Fenster maximiert, rechte Seitenleiste eingeklappt),
 *  - [sideOpen]: rechte Seitenleiste ausgeklappt (Symbol in der Kopfleiste),
 *  - [assigned]: Tab-ID je Kachel (null = frei; wird beim Anzeigen mit offenen Tabs aufgefüllt, siehe [resolve]),
 *  - [vacated]: Kacheln, deren Tab geschlossen wurde; sie bleiben leer (v0.9.38).
 */
class WorkStage {
    private val _layout = MutableStateFlow(PaneLayout.ONE)
    val layout: StateFlow<PaneLayout> = _layout
    private val _workMode = MutableStateFlow(false)
    val workMode: StateFlow<Boolean> = _workMode
    private val _sideOpen = MutableStateFlow(true)
    val sideOpen: StateFlow<Boolean> = _sideOpen
    private val _assigned = MutableStateFlow<List<String?>>(List(MAX_PANES) { null })
    val assigned: StateFlow<List<String?>> = _assigned

    private val _vacated = MutableStateFlow<Set<Int>>(emptySet())
    val vacated: StateFlow<Set<Int>> = _vacated

    /** Nach jeder Änderung des Stands (zum sofortigen Speichern, v0.9.39). */
    @Volatile var onChange: () -> Unit = {}

    private fun snapshot(): List<Any> = listOf(_layout.value, _workMode.value, _sideOpen.value, _assigned.value, _vacated.value, focus)

    /** [block] ausführen und bei geändertem Stand [onChange] melden. */
    private fun <T> changing(block: () -> T): T {
        val before = snapshot()
        return block().also { if (snapshot() != before) onChange() }
    }

    /** Stand für `tabs.json`; [nameOf] = Name eines benannten Tabs (null = unbenannt), als zweiter Schlüssel neben der ID. */
    fun toJson(nameOf: (String) -> String?): JSONObject = JSONObject()
        .put("layout", _layout.value.name).put("work_mode", _workMode.value).put("side_open", _sideOpen.value).put("focus", focus)
        .put("vacated", JSONArray(_vacated.value.sorted()))
        .put("panes", JSONArray(_assigned.value.map { id -> id?.let { JSONObject().put("id", it).putOpt("name", nameOf(it)) } ?: JSONObject.NULL }))

    /**
     * Gespeicherten Stand anwenden (beim Start, nach dem Laden der Tabs; ohne [onChange]). [idFor] ordnet ID bzw. Name einer
     * Kachel einem geladenen Tab zu; null = den Tab gibt es nicht mehr.
     */
    fun restore(o: JSONObject, idFor: (id: String, name: String?) -> String?) {
        _layout.value = PaneLayout.entries.firstOrNull { it.name == o.optString("layout") } ?: PaneLayout.ONE
        _workMode.value = o.optBoolean("work_mode", false)
        _sideOpen.value = o.optBoolean("side_open", true)
        focus = o.optInt("focus", 0).coerceIn(0, MAX_PANES - 1)
        val panes = o.optJSONArray("panes")
        val used = mutableSetOf<String>()
        _assigned.value = List(MAX_PANES) { i ->
            panes?.optJSONObject(i)?.let { p -> idFor(p.optString("id"), p.optString("name").takeIf { it.isNotEmpty() }) }?.takeIf(used::add)
        }
        val v = o.optJSONArray("vacated")
        _vacated.value = (0 until (v?.length() ?: 0)).map { v!!.optInt(it, -1) }
            .filter { it in 0 until MAX_PANES && _assigned.value[it] == null }.toSet()
    }

    fun sideVisible(): Boolean = _sideOpen.value

    fun setLayout(l: PaneLayout) = changing { if (l != _layout.value) _vacated.value = emptySet(); _layout.value = l }

    /**
     * Tab [tabId] wurde geschlossen: seine sichtbare Kachel bleibt leer. Liefert den Tab einer anderen sichtbaren Kachel
     * (dorthin wandert der Fokus) oder null.
     */
    fun vacate(tabId: String): String? = changing { vacatePane(tabId) }

    private fun vacatePane(tabId: String): String? {
        if (_layout.value == PaneLayout.ONE) return null
        val pane = _assigned.value.indexOf(tabId)
        if (pane !in 0 until _layout.value.panes) return null
        val list = _assigned.value.toMutableList().also { it[pane] = null }
        _assigned.value = list
        _vacated.value = _vacated.value + pane
        val other = list.take(_layout.value.panes).indexOfFirst { it != null }
        if (other < 0) return null
        focus = other
        return list[other]
    }

    /** Arbeitsmodus ein/aus. Einschalten klappt die Seitenleiste ein, Ausschalten wieder aus; aus der Einzelansicht wird „2 nebeneinander“. */
    fun setWorkMode(on: Boolean) = changing {
        if (_workMode.value == on) return@changing
        _workMode.value = on
        _sideOpen.value = !on
        if (on && _layout.value == PaneLayout.ONE) _layout.value = PaneLayout.TWO
    }
    fun toggleWorkMode() = setWorkMode(!_workMode.value)

    /** Seitenleiste auf- bzw. zuklappen. */
    fun toggleSide() = changing { _sideOpen.value = !_sideOpen.value }

    /**
     * Tab [tabId] in Kachel [pane] legen. Steht er schon in einer anderen Kachel, tauschen beide Kacheln ihre Tabs –
     * so erscheint nie ein Tab doppelt. [shown] = aktuell angezeigte Belegung (Ergebnis von [resolve]).
     */
    fun assign(pane: Int, tabId: String, shown: List<String?> = _assigned.value) = changing {
        val list = (shown + List(MAX_PANES) { null }).take(MAX_PANES).toMutableList()
        if (pane !in 0 until MAX_PANES) return@changing
        val other = list.indexOf(tabId)
        if (other >= 0 && other != pane) list[other] = list[pane]
        list[pane] = tabId
        _vacated.value = _vacated.value - pane
        _assigned.value = list
        focus = pane
    }

    /**
     * Kachel [pane] um eine Position nach links/vorne schieben (v1.5.2); die erste wandert ans Ende, die übrigen rücken auf.
     * Im 2×2-Raster also 4 → 3 → 2 → 1 → 4. Leere Kacheln und der Fokus ziehen mit. [shown] = aktuell angezeigte Belegung.
     */
    fun moveLeft(pane: Int, shown: List<String?> = _assigned.value.take(_layout.value.panes)) = changing {
        val n = _layout.value.panes
        if (n < 2 || pane !in 0 until n) return@changing
        // order[neue Position] = bisherige Position
        val order = (0 until n).toMutableList().apply { removeAt(pane); add(if (pane == 0) n - 1 else pane - 1, pane) }
        val hidden = _assigned.value.drop(n).map { id -> id?.takeIf { it !in shown } }
        val vacated = _vacated.value
        _assigned.value = order.map { shown.getOrNull(it) } + hidden
        _vacated.value = vacated.filter { it >= n }.toSet() + order.indices.filter { order[it] in vacated }
        if (focus < n) focus = order.indexOf(focus)
    }

    /** Kachel, in der zuletzt der angezeigte Tab stand – dorthin kommt ein per Strg+Tab gewählter, noch unsichtbarer Tab. */
    @Volatile var focus = 0
        private set

    /**
     * Ergebnis von [resolve] übernehmen, damit aufgefüllte Kacheln stabil bleiben (keine Wirkung bei gleichem Stand);
     * merkt sich die Kachel des angezeigten Tabs [activeId] als [focus].
     */
    fun keep(shown: List<String?>, activeId: String) = changing {
        shown.indexOf(activeId).takeIf { it >= 0 }?.let { focus = it }
        val filled = shown.indices.filter { shown[it] != null }.toSet()
        if (_vacated.value.any { it in filled }) _vacated.value = _vacated.value - filled
        val full = (shown + List(MAX_PANES) { null }).take(MAX_PANES)
        val merged = full.mapIndexed { i, id -> id ?: _assigned.value.getOrNull(i)?.takeIf { it !in full && i !in _vacated.value } }
        if (merged != _assigned.value) _assigned.value = merged
    }

    companion object {
        const val MAX_PANES = 4

        /**
         * Belegung der [layout.panes] Kacheln: gespeicherte Zuweisung (nur noch offene Tabs, jeder höchstens einmal); der
         * angezeigte Tab [activeId] ist immer sichtbar (sonst in Kachel [focus]); freie Kacheln füllen sich mit den übrigen
         * Tabs in Tab-Reihenfolge. null = keine weiteren Tabs offen (leere Kachel).
         */
        fun resolve(layout: PaneLayout, assigned: List<String?>, tabIds: List<String>, activeId: String, focus: Int = 0,
                    vacated: Set<Int> = emptySet()): List<String?> {
            val n = layout.panes
            val out = MutableList<String?>(n) { null }
            for (i in 0 until n) {
                val id = assigned.getOrNull(i) ?: continue
                if (id in tabIds && id !in out) out[i] = id
            }
            if (activeId in tabIds && activeId !in out) out[vacated.firstOrNull { it < n && out[it] == null } ?: focus.coerceIn(0, n - 1)] = activeId
            val rest = tabIds.filter { it !in out }.iterator()
            for (i in 0 until n) if (out[i] == null && i !in vacated && rest.hasNext()) out[i] = rest.next()
            return out
        }
    }
}
