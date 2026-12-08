package app.claudia

import app.claudia.ui.BauhausDark
import app.claudia.ui.BauhausLight
import app.claudia.ui.FILTER_OFF_ALPHA
import app.claudia.ui.filterTint
import org.junit.Assert.assertEquals
import org.junit.Test

/** v0.9.26: schlichtes Augen-Symbol als Filter der Modell-Auswahl. */
class Release0926Test {
    @Test fun activeUsesForegroundAndInactiveIsDimmed() {
        listOf(BauhausLight, BauhausDark).forEach { b ->
            assertEquals(b.ink, filterTint(b, true))
            assertEquals(b.muted.copy(alpha = FILTER_OFF_ALPHA), filterTint(b, false))
        }
    }
}
