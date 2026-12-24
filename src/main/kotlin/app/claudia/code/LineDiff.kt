package app.claudia.code

/** Zeilenweiser Vergleich zweier Texte (längste gemeinsame Folge) für die Übergabe einer Änderung an das Modell. */
object LineDiff {
    enum class Op(val mark: Char) { SAME(' '), DEL('-'), ADD('+') }

    /** Eine Zeile mit ihrer 1-basierten Nummer im alten bzw. neuen Text (0 = kommt dort nicht vor). */
    data class Line(val op: Op, val text: String, val oldNo: Int, val newNo: Int)

    /** Größte Vergleichstabelle (alte × neue Zeilen im geänderten Bereich); darüber gilt der Bereich als ganz ersetzt. */
    private const val MAX_CELLS = 4_000_000L

    fun lines(old: String, new: String): List<Line> {
        val a = old.split('\n'); val b = new.split('\n')
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val out = ArrayList<Line>(maxOf(a.size, b.size))
        for (i in 0 until head) out += Line(Op.SAME, a[i], i + 1, i + 1)
        middle(a, b, head, a.size - tail, b.size - tail, out)
        for (i in tail downTo 1) out += Line(Op.SAME, a[a.size - i], a.size - i + 1, b.size - i + 1)
        return out
    }

    private fun middle(a: List<String>, b: List<String>, from: Int, endA: Int, endB: Int, out: MutableList<Line>) {
        val n = endA - from; val m = endB - from
        var i = 0; var j = 0
        if (n.toLong() * m <= MAX_CELLS) {
            // lcs[i][j] = Länge der gemeinsamen Folge ab Zeile i bzw. j
            val w = m + 1
            val lcs = IntArray((n + 1) * w)
            for (x in n - 1 downTo 0) for (y in m - 1 downTo 0)
                lcs[x * w + y] = if (a[from + x] == b[from + y]) lcs[(x + 1) * w + y + 1] + 1 else maxOf(lcs[(x + 1) * w + y], lcs[x * w + y + 1])
            while (i < n && j < m) when {
                a[from + i] == b[from + j] -> { out += Line(Op.SAME, a[from + i], from + i + 1, from + j + 1); i++; j++ }
                lcs[(i + 1) * w + j] >= lcs[i * w + j + 1] -> { out += Line(Op.DEL, a[from + i], from + i + 1, 0); i++ }
                else -> { out += Line(Op.ADD, b[from + j], 0, from + j + 1); j++ }
            }
        }
        while (i < n) { out += Line(Op.DEL, a[from + i], from + i + 1, 0); i++ }
        while (j < m) { out += Line(Op.ADD, b[from + j], 0, from + j + 1); j++ }
    }

    /** Neue Zeilen (1-basiert im neuen Text) und die Zeile der letzten Änderung (0 = keine); [old] null = neue Datei. */
    fun added(old: String?, new: String): Pair<Set<Int>, Int> {
        if (old == null) {
            val n = new.count { it == '\n' } + if (new.endsWith('\n')) 0 else 1
            return if (new.isEmpty()) emptySet<Int>() to 0 else (1..n).toSet() to n
        }
        val all = lines(old, new)
        val last = all.indexOfLast { it.op != Op.SAME }
        if (last < 0) return emptySet<Int>() to 0
        // nach einer gelöschten Zeile zählt die Stelle, an der sie stand
        val line = (last downTo 0).firstNotNullOfOrNull { i -> all[i].newNo.takeIf { it > 0 } } ?: 1
        return all.filter { it.op == Op.ADD }.mapTo(LinkedHashSet()) { it.newNo } to line
    }

    /** Unified Diff (`@@ -alt +neu @@`) mit [context] unveränderten Zeilen rundherum; leer bei gleichem Text. */
    fun unified(old: String, new: String, context: Int = 3): String {
        val all = lines(old, new)
        val changed = all.indices.filter { all[it].op != Op.SAME }
        if (changed.isEmpty()) return ""
        val hunks = mutableListOf<IntRange>()
        for (c in changed) {
            val r = (c - context).coerceAtLeast(0)..(c + context).coerceAtMost(all.size - 1)
            val last = hunks.lastOrNull()
            if (last != null && r.first <= last.last + 1) hunks[hunks.size - 1] = last.first..r.last else hunks += r
        }
        return hunks.joinToString("\n") { r ->
            val part = all.subList(r.first, r.last + 1)
            fun span(no: (Line) -> Int): String { val ns = part.map(no).filter { it > 0 }; return "${ns.firstOrNull() ?: 0},${ns.size}" }
            "@@ -${span { it.oldNo }} +${span { it.newNo }} @@\n" + part.joinToString("\n") { it.op.mark + it.text }
        }
    }
}
