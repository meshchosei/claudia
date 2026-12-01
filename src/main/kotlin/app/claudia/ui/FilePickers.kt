package app.claudia.ui

import app.claudia.i18n.tr
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Datei-Dialoge (Tests ersetzen die Funktionen). Nativer AWT-Dialog, damit er wie der Rest des Desktops aussieht. */
object FilePickers {
    /** Mehrere Dateien zum Anhängen wählen. */
    var attach: () -> List<File> = {
        dialog(tr("Dateien anhängen"), FileDialog.LOAD, null, multiple = true)
    }
    /** Ziel für den Setup-Export. */
    var saveZip: (suggested: String) -> File? = { name ->
        dialog(tr("Setup exportieren (.zip)"), FileDialog.SAVE, name).firstOrNull()?.let { if (it.name.endsWith(".zip")) it else File(it.path + ".zip") }
    }
    /** Setup-Archiv zum Import wählen. */
    var openZip: () -> File? = { dialog(tr("Setup importieren (.zip)"), FileDialog.LOAD, null, filter = "zip").firstOrNull() }

    private fun dialog(title: String, mode: Int, file: String?, multiple: Boolean = false, filter: String? = null): List<File> {
        val d = FileDialog(null as Frame?, title, mode)
        d.directory = System.getProperty("user.home"); file?.let { d.file = it }
        d.isMultipleMode = multiple
        filter?.let { ext -> d.setFilenameFilter { _, n -> n.lowercase().endsWith(".$ext") } }
        d.isVisible = true
        return if (multiple) d.files.toList() else listOfNotNull(d.file?.let { File(d.directory, it) })
    }
}
