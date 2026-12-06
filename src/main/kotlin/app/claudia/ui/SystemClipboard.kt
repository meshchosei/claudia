package app.claudia.ui

import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Kopieren unter Linux sofort und ohne Blockieren: zuerst `wl-copy` (wenn `WAYLAND_DISPLAY` gesetzt), dann
 * `xclip -selection clipboard` (wenn `DISPLAY` gesetzt) – reiner UTF-8-Text über stdin. Nur wenn keines der beiden
 * Programme vorhanden ist (oder es scheitert), die AWT-Zwischenablage.
 *
 * Hintergrund: Die AWT-Zwischenablage hängt unter Wayland/XWayland gern mehrere Sekunden und verliert den Inhalt,
 * sobald das Fenster den Fokus abgibt; `wl-copy`/`xclip` halten den Text selbst bereit.
 */
class SystemClipboard(
    private val env: Map<String, String> = System.getenv(),
    private val find: (String) -> File? = { onPath(it, env) },
    private val start: (List<String>) -> Process = { ProcessBuilder(it).redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD).start() },
    private val awt: (String) -> Boolean = { text -> runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }.isSuccess },
    private val waitMs: Long = 1500,
) {
    /** Befehle in Reihenfolge des Vorrangs, nur vorhandene Programme bei passender Sitzung. */
    fun commands(): List<List<String>> = buildList {
        if (!env["WAYLAND_DISPLAY"].isNullOrBlank()) find("wl-copy")?.let { add(listOf(it.path, "--type", "text/plain;charset=utf-8")) }
        if (!env["DISPLAY"].isNullOrBlank()) find("xclip")?.let { add(listOf(it.path, "-selection", "clipboard", "-in")) }
    }

    /** Text kopieren; true = übernommen. */
    fun copy(text: String): Boolean {
        for (cmd in commands()) if (runCatching { pipe(cmd, text) }.getOrDefault(false)) return true
        return awt(text)
    }

    /**
     * Text über stdin schreiben und stdin schließen. `wl-copy`/`xclip` lesen alles, gehen dann in den Hintergrund und
     * beenden den Vordergrundprozess – wir warten höchstens [waitMs]; läuft er danach noch, gilt das als Erfolg.
     */
    private fun pipe(cmd: List<String>, text: String): Boolean {
        val p = start(cmd)
        p.outputStream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return if (p.waitFor(waitMs, TimeUnit.MILLISECONDS)) p.exitValue() == 0 else true
    }

    companion object {
        /** Ausführbares Programm im `PATH` suchen. */
        fun onPath(name: String, env: Map<String, String>): File? =
            env["PATH"].orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }
                .map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }

        val DEFAULT by lazy { SystemClipboard() }
    }
}

/**
 * X11-PRIMARY-Auswahl (`Toolkit.systemSelection`, unter Wayland/Windows meist nicht vorhanden): Compose setzt sie selbst
 * nicht, daher veröffentlicht CLAUDiA die eigene Markierung dort (Mittelklick-Einfügen) und liest sie als Rückfall für
 * „Kopieren“ zurück – aber nur, solange sie noch von CLAUDiA stammt, nie fremde Markierungen anderer Programme.
 */
object PrimarySelection {
    @Volatile private var mine: String? = null
    private val owner = java.awt.datatransfer.ClipboardOwner { _, _ -> mine = null }

    fun publish(text: String) {
        if (text.isEmpty()) return
        runCatching { Toolkit.getDefaultToolkit().systemSelection?.let { it.setContents(StringSelection(text), owner); mine = text } }
    }

    fun read(): String? {
        val own = mine ?: return null
        val now = runCatching { Toolkit.getDefaultToolkit().systemSelection?.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String }.getOrNull()
        return now?.takeIf { it == own } ?: own.takeIf { now == null }
    }
}
