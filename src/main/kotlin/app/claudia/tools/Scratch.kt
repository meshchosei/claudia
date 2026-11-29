package app.claudia.tools

import java.io.File

/**
 * Scratch-Ordner für Hilfsdateien, Zwischenergebnisse und Auswertungen (`~/.cache/claudia/scratch`) – damit nichts
 * davon im Arbeitsordner des Nutzers landet. Dateien darin liest und schreibt CLAUDiA ohne Rückfrage.
 */
object Scratch {
    fun defaultDir(home: File = File(System.getProperty("user.home"))): File = File(home, ".cache/claudia/scratch")

    /** Legt den Ordner an (nur für den Nutzer lesbar) und liefert ihn. */
    fun ensure(dir: File): File {
        if (!dir.isDirectory) {
            dir.mkdirs()
            runCatching { dir.setReadable(false, false); dir.setReadable(true, true); dir.setWritable(false, false); dir.setWritable(true, true); dir.setExecutable(false, false); dir.setExecutable(true, true) }
        }
        return dir
    }
}
