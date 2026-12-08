package app.claudia

import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.text.LocalTextContextMenu
import androidx.compose.foundation.text.TextContextMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.AnnotatedString
import app.claudia.ui.Clip
import app.claudia.ui.CopyContextMenu
import app.claudia.ui.RightClickSelection
import app.claudia.ui.copySelection
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** v0.9.14: Rechtsklick „Kopieren“ schreibt den markierten Text wirklich in die Zwischenablage – „Kopiert“ nur bei Erfolg. */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
class Release0914Test {
    private val sink = mutableListOf<String>()
    private val awt = mutableListOf<String>()
    private val compose = mutableListOf<String>()
    private val old = listOf(Clip.sink, Clip.awt, Clip.compose, Clip.publishPrimary, Clip.primary)

    @Before fun fakeClipboards() {
        Clip.sink = { sink += it; true }
        Clip.awt = { awt += it; true }
        Clip.compose = { _, t -> compose += t; true }
        Clip.publishPrimary = {}
        Clip.primary = { null }
    }

    @Suppress("UNCHECKED_CAST")
    @After fun restore() {
        Clip.sink = old[0] as (String) -> Boolean
        Clip.awt = old[1] as (String) -> Boolean
        Clip.compose = old[2] as (androidx.compose.ui.platform.ClipboardManager?, String) -> Boolean
        Clip.publishPrimary = old[3] as (String) -> Unit
        Clip.primary = old[4] as () -> String?
    }

    @Test fun versionIs0914() { assertEquals("0.9.30", AppVersion.NAME) }

    /** Auswahl als änderbarer Zustand – Compose löscht sie zwischen Menü-Aufbau und Klick. */
    private class Selection(text: String) : TextContextMenu.TextManager {
        var text by mutableStateOf(text)
        var originalCopied = 0
        override val selectedText get() = AnnotatedString(text)
        override val cut: (() -> Unit)? = null
        override val copy: (() -> Unit)? get() = if (text.isEmpty()) null else ({ originalCopied++ })
        override val paste: (() -> Unit)? = null
        override val selectAll: (() -> Unit)? = null
    }

    private fun androidx.compose.ui.test.ComposeUiTest.menu(sel: Selection, saved: () -> String, onCopied: () -> Unit): () -> TextContextMenu.TextManager {
        var captured: TextContextMenu.TextManager? = null
        val recorder = object : TextContextMenu {
            @Composable override fun Area(textManager: TextContextMenu.TextManager, state: ContextMenuState, content: @Composable () -> Unit) { captured = textManager; content() }
        }
        setContent {
            CompositionLocalProvider(LocalTextContextMenu provides recorder) {
                CopyContextMenu(onCopied = onCopied, fallback = saved) { LocalTextContextMenu.current.Area(sel, ContextMenuState()) { Text("Inhalt") } }
            }
        }
        waitForIdle()
        return { captured!! }
    }

    /** Der eigentliche Fehler: Auswahl beim Menü-Aufbau da, beim Klick schon weg → früher nichts kopiert, aber „Kopiert“. */
    @Test fun copyUsesTextFromMenuOpenEvenIfSelectionVanishedBeforeClick() = androidx.compose.ui.test.runDesktopComposeUiTest {
        val sel = Selection("markierter Text")
        var reported = 0
        val tm = menu(sel, { "" }) { reported++ }
        val action = tm().copy!!                          // Menü baut den Eintrag „Kopieren“
        sel.text = ""                                      // Compose löscht die Auswahl (Rechtsklick/Fokus)
        action()
        assertEquals(listOf("markierter Text"), sink)
        assertEquals(listOf("markierter Text"), awt)       // AWT systemClipboard.setContents
        assertEquals(listOf("markierter Text"), compose)   // LocalClipboardManager.setText
        assertEquals(1, reported)
    }

    /** Compose bietet gar kein „Kopieren“ mehr an (Auswahl schon leer) → der beim Rechtsklick gemerkte Text wird kopiert. */
    @Test fun copyFallsBackToPinnedSelection() = androidx.compose.ui.test.runDesktopComposeUiTest {
        val sel = Selection("")
        var reported = 0
        val tm = menu(sel, { "gemerkte Auswahl" }) { reported++ }
        tm().copy!!.invoke()
        assertEquals(listOf("gemerkte Auswahl"), sink)
        assertEquals(listOf("gemerkte Auswahl"), awt)
        assertEquals(listOf("gemerkte Auswahl"), compose)
        assertEquals(1, reported)
        assertEquals(0, sel.originalCopied)
    }

    /** Nichts markiert → kein „Kopieren“ im Menü, nichts in der Zwischenablage, kein „Kopiert“. */
    @Test fun emptySelectionOffersNoCopyAndReportsNothing() = androidx.compose.ui.test.runDesktopComposeUiTest {
        val sel = Selection("")
        var reported = 0
        val tm = menu(sel, { "" }) { reported++ }
        assertNull(tm().copy)
        assertTrue(sink.isEmpty() && awt.isEmpty() && compose.isEmpty())
        assertEquals(0, reported)
    }

    /** Alle Wege scheitern → kein „Kopiert“. */
    @Test fun failedCopyReportsNothing() = androidx.compose.ui.test.runDesktopComposeUiTest {
        Clip.sink = { false }; Clip.awt = { false }; Clip.compose = { _, _ -> false }
        var reported = 0
        val tm = menu(Selection("x"), { "" }) { reported++ }
        tm().copy!!.invoke()
        assertEquals(0, reported)
    }

    @Test fun copySelectionWritesAllChannelsAndRejectsEmpty() {
        assertFalse(copySelection("", null))
        assertTrue(sink.isEmpty() && awt.isEmpty() && compose.isEmpty())
        assertTrue(copySelection("abc", null))
        assertEquals(listOf("abc"), sink); assertEquals(listOf("abc"), awt); assertEquals(listOf("abc"), compose)
    }

    /** X11-PRIMARY als Rückfall, wenn die Beobachtung nichts mitbekommen hat – nie nach einem bewussten Linksklick. */
    @Test fun primarySelectionFallback() {
        val s = RightClickSelection(primary = { "aus PRIMARY" }) { 0L }
        s.rightPress("")
        assertEquals("aus PRIMARY", s.pinned)
        s.leftPress(); s.rightPress("")
        assertEquals("", s.pinned)
        s.observe("neu"); s.rightPress("")
        assertEquals("neu", s.pinned)
    }
}
