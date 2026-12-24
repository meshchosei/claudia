package app.claudia

import androidx.compose.material3.Text
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import app.claudia.ui.ClaudiaTheme
import app.claudia.ui.FilePickerState
import app.claudia.ui.FilePickerWindow
import app.claudia.ui.Palette
import app.claudia.ui.PickMode
import app.claudia.ui.PickRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Dimension
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import java.awt.event.WindowEvent
import java.io.File
import javax.swing.SwingUtilities
import kotlin.concurrent.thread

/**
 * Das native Auswahlfenster ([FilePickerWindow]) neben einem Hauptfenster. Öffnet echte Fenster, deshalb nur auf Wunsch:
 * `JAVA_TOOL_OPTIONS=-Dclaudia.windowTest=true ./gradlew test --tests '*FilePickerWindowTest'`.
 * Die Tasten gehen direkt an das fokussierte Fenster dieses Programms, nie an andere Programme.
 */
class FilePickerWindowTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun <T> ui(block: () -> T): T { var r: Result<T>? = null; SwingUtilities.invokeAndWait { r = runCatching(block) }; return r!!.getOrThrow() }
    private fun await(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 8000
        while (!ui(check)) { assertTrue("Zeitüberschreitung: $what", System.currentTimeMillis() < end); Thread.sleep(30) }
    }
    private fun pickers() = Frame.getFrames().filter { it.isDisplayable && it.title.endsWith("– CLAUDiA") }
    private fun key(code: Int, mods: Int = 0) {
        ui {
            val to = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner!!
            for (type in listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED)) to.dispatchEvent(KeyEvent(to, type, System.currentTimeMillis(), mods, code, KeyEvent.CHAR_UNDEFINED))
        }
        Thread.sleep(150)
    }

    @Test fun lightWindow() = check(dark = false)
    @Test fun darkWindow() = check(dark = true)

    private fun check(dark: Boolean) {
        assumeTrue(System.getProperty("claudia.windowTest") == "true")
        I18n.lang = Lang.DE
        val git = tmp.newFolder().canonicalFile; File(git, "alpha/src").mkdirs(); File(git, "beta").mkdir()
        val files = FilePickerState(); var result: List<File>? = null; var quit: () -> Unit = {}
        val app = thread {
            application(exitProcessOnExit = false) {
                quit = ::exitApplication
                Window(onCloseRequest = {}, title = "Hauptfenster (Test)") { ClaudiaTheme(dark, files = files) { Text("Hauptfenster") } }
                FilePickerWindow(files, dark, Palette.BAUHAUS)
            }
        }
        fun open() = ui { files.folder(git) { result = listOf(it); null } }
        fun focused() { await("Fokus im Auswahlfenster") { pickers().singleOrNull()?.isFocused == true }; Thread.sleep(400) }
        fun closed(how: String) = await("geschlossen: $how") { pickers().isEmpty() && !files.isOpen }
        try {
            await("Hauptfenster") { Frame.getFrames().any { it.title.startsWith("Hauptfenster") && it.isShowing } }
            open(); focused()
            val window = ui { pickers().single() }
            ui {
                assertEquals("Arbeitsordner wählen – CLAUDiA", window.title); assertEquals(Dimension(560, 400), window.minimumSize)
                assertTrue(window.isResizable); assertNull("gehört keinem anderen Fenster", window.owner)
                assertTrue("Hauptfenster bleibt bedienbar", Frame.getFrames().first { it.title.startsWith("Hauptfenster") }.let { it.isEnabled && it.isFocusableWindow })
            }
            // ohne Mausklick: alpha öffnen, wieder hoch (die Marke steht auf alpha), beta wählen
            key(KeyEvent.VK_DOWN); key(KeyEvent.VK_ENTER); Thread.sleep(300); key(KeyEvent.VK_BACK_SPACE); Thread.sleep(300)
            key(KeyEvent.VK_DOWN); key(KeyEvent.VK_ENTER, KeyEvent.CTRL_DOWN_MASK)
            closed("Auswahl"); assertEquals(listOf(File(git, "beta")), result)

            result = null; open(); focused(); key(KeyEvent.VK_ESCAPE); closed("Esc")
            open(); focused()
            val again = ui { pickers().single() }
            ui { files.open(PickRequest("Bild auswählen", PickMode.FILE, git) { null }) }
            await("neuer Titel") { pickers().singleOrNull()?.title == "Bild auswählen – CLAUDiA" }
            assertSame("dasselbe Fenster", again, ui { pickers().single() })
            ui { again.dispatchEvent(WindowEvent(again, WindowEvent.WINDOW_CLOSING)) }; closed("×")
            assertNull(result)
        } finally { ui { files.close(); quit() }; app.join(5000) }
    }
}
