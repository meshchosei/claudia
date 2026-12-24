package app.claudia

import app.claudia.ui.HANDBOOK_FENCE_RE
import app.claudia.ui.HbBlock
import app.claudia.ui.handbookBlocks
import app.claudia.ui.handbookHits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Lesbarkeit des Handbuchs: kurze Absätze im Markdown, saubere Blöcke in der App. */
class HandbookLayoutTest {
    @Test fun wrappedLinesJoinAndBlankLinesSeparate() {
        val blocks = handbookBlocks("Erste Zeile\nzweite Zeile.\n\nNeuer Absatz.\n\n- **Punkt** eins,\n  umbrochen\n1. zwei\n\n```bash\na\n\nb\n```\n| K | V |\n|---|---|\n| x | y |")
        val table = HbBlock.Table(listOf(listOf("K", "V"), listOf("x", "y")))
        assertEquals(listOf(
            HbBlock.Paragraph("Erste Zeile zweite Zeile."), HbBlock.Paragraph("Neuer Absatz."),
            HbBlock.Item("•", "**Punkt** eins, umbrochen", 0), HbBlock.Item("1.", "zwei", 0),
            HbBlock.Code(listOf("a", "", "b")), table), blocks)
        assertEquals(listOf(table), handbookHits(blocks, "y"))
    }

    /** Screenshots liegen nicht im Paket: In der App bleibt von der Bildzeile nichts übrig. */
    @Test fun imageLinesAreSkippedInTheApp() {
        assertEquals(listOf(HbBlock.Paragraph("Davor."), HbBlock.Paragraph("Danach.")),
            handbookBlocks("Davor.\n\n![Startbildschirm](docs/screenshot1.png)\n\nDanach."))
    }

    @Test fun headingsListsTablesAndCodeAreSurroundedByBlankLines() {
        val lines = File("HANDBUCH.md").readLines()
        val item = Regex("""^\s*([-*]|\d+\.) .*""")
        var code = false
        lines.forEachIndexed { i, l ->
            val prev = lines.getOrNull(i - 1).orEmpty()
            val next = lines.getOrNull(i + 1).orEmpty()
            if (HANDBOOK_FENCE_RE.matches(l.trim())) {
                assertTrue("Leerzeile am Code-Block, Zeile ${i + 1}", if (code) next.isBlank() else prev.isBlank())
                code = !code
                return@forEachIndexed
            }
            if (code) return@forEachIndexed
            if (l.startsWith("#")) assertTrue("Leerzeile um Überschrift, Zeile ${i + 1}", prev.isBlank() && (next.isBlank()) || i == 0)
            if (l.startsWith("|")) assertTrue("Leerzeile um Tabelle, Zeile ${i + 1}",
                (prev.isBlank() || prev.startsWith("|")) && (next.isBlank() || next.startsWith("|")))
            if (item.matches(l)) assertTrue("Leerzeile vor Liste, Zeile ${i + 1}", prev.isBlank() || prev.startsWith(" ") || item.matches(prev))
        }
    }

    @Test fun paragraphsStayShort() {
        val long = handbookBlocks(File("HANDBUCH.md").readText()).filterIsInstance<HbBlock.Paragraph>().filter { it.text.length > 520 }
        assertTrue("zu lange Absätze: " + long.map { it.text.take(60) }, long.isEmpty())
    }
}
