package app.claudia.ui

/**
 * Text-Verlauf für den Konfig-Editor: Rückgängig/Wiederholen. Schnelle Tipp-Folgen (innerhalb von [coalesceMs]) werden zu
 * einem Schritt zusammengefasst, damit „Rückgängig“ nicht Buchstabe für Buchstabe springt; [checkpoint] erzwingt einen neuen
 * Schritt (z. B. vor dem Einfügen). Höchstens [max] Schritte.
 */
class EditorHistory(val original: String, private val max: Int = 200, private val coalesceMs: Long = 800,
                    private val now: () -> Long = System::currentTimeMillis) {
    var text: String = original; private set
    private val undo = ArrayDeque<String>()
    private val redo = ArrayDeque<String>()
    private var lastEdit: Long? = null

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()
    /** Geändert gegenüber dem geladenen Stand? */
    val dirty: Boolean get() = text != original

    /** Neuer Text (Tippen, Einfügen …); gleicher Text = nichts. */
    fun edit(new: String) {
        if (new == text) return
        val t = now()
        val last = lastEdit
        if (last == null || t - last > coalesceMs || undo.isEmpty()) {
            undo.addLast(text)
            if (undo.size > max) undo.removeFirst()
        }
        redo.clear()
        text = new
        lastEdit = t
    }

    /** Nächste Änderung beginnt sicher einen eigenen Schritt. */
    fun checkpoint() { lastEdit = null }

    fun undo(): Boolean {
        val prev = undo.removeLastOrNull() ?: return false
        redo.addLast(text); text = prev; lastEdit = null
        return true
    }

    fun redo(): Boolean {
        val next = redo.removeLastOrNull() ?: return false
        undo.addLast(text); text = next; lastEdit = null
        return true
    }
}
