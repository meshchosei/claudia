package app.claudia.core

/** Ausrichtung des Hintergrundbilds im Chat-Fenster (3×3-Raster, zeilenweise von oben links). Gespeichert wird der Name. */
enum class BackdropPosition(val label: String) {
    TOP_LEFT("Oben-Links"), TOP_CENTER("Oben-Mitte"), TOP_RIGHT("Oben-Rechts"),
    CENTER_LEFT("Mitte-Links"), CENTER("Mitte"), CENTER_RIGHT("Mitte-Rechts"),
    BOTTOM_LEFT("Unten-Links"), BOTTOM_CENTER("Unten-Mitte"), BOTTOM_RIGHT("Unten-Rechts");

    companion object {
        val DEFAULT = BOTTOM_LEFT
        fun of(name: String?): BackdropPosition = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}
