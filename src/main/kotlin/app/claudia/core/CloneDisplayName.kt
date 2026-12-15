package app.claudia.core

import app.claudia.i18n.tr

/**
 * Rufname einer Klon-Instanz (`clone.displayName`): so nennt sie sich gegenüber dem Modell und so steht sie als Absender in
 * ausgehenden Kanal-Nachrichten. Ohne Eintrag heißt ein gebauter Klon wie sein Paket (`claudia-clone-<name>`), alles andere [MAIN].
 */
object CloneDisplayName {
    const val KEY = "clone.displayName"
    /** Name der Hauptinstanz. */
    const val MAIN = "CLAUDiA"
    const val MAX_LENGTH = 40
    /** Vom Startprogramm des Klon-Pakets gesetzt: der Klon-Name. */
    const val PACKAGE_PROPERTY = "claudia.cloneName"

    enum class Choice(val label: String) { CLONE("Klon-Name"), MAIN("CLAUDiA"), CUSTOM("Eigener Name") }

    fun packageName(): String? = System.getProperty(PACKAGE_PROPERTY)?.let(::clean)?.ifEmpty { null }

    /** Einzeilig, ohne Steuerzeichen, höchstens [MAX_LENGTH] Zeichen. */
    fun clean(raw: String): String {
        val one = raw.replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim()
        if (one.length <= MAX_LENGTH) return one
        val end = if (one[MAX_LENGTH - 1].isHighSurrogate()) MAX_LENGTH - 1 else MAX_LENGTH
        return one.substring(0, end).trim()
    }

    /** Warum [raw] nicht als Name taugt; null = in Ordnung. */
    fun problem(raw: String): String? = when {
        raw.isBlank() -> tr("Eigenen Rufnamen eingeben")
        raw.trim().length > MAX_LENGTH -> tr("Rufname: höchstens {0} Zeichen", MAX_LENGTH)
        raw.trim().any { it.isISOControl() } -> tr("Rufname: nur eine Zeile ohne Steuerzeichen")
        else -> null
    }

    /** Auswahl (leer = Klon-Name) → Name, der in die Konfiguration des Klons kommt. */
    fun resolve(chosen: String, cloneName: String): String = clean(chosen).ifEmpty { cloneName }

    /** Wirksamer Name: eingetragener, sonst der des Klon-Pakets, sonst [MAIN]. */
    fun of(config: Config, cloneName: String?): String =
        config[KEY]?.let(::clean)?.ifEmpty { null } ?: cloneName?.let(::clean)?.ifEmpty { null } ?: MAIN

    /** Welche der drei Möglichkeiten [name] ist (leer = Klon-Name). */
    fun choiceOf(name: String, cloneName: String?): Choice = when (name) {
        "", cloneName -> Choice.CLONE
        MAIN -> Choice.MAIN
        else -> Choice.CUSTOM
    }

    /** Hinweis für den System-Prompt; leer bei der Hauptinstanz. */
    fun promptHint(name: String): String = if (name == MAIN) "" else
        "Dein Rufname ist „$name“. Du bist eine Klon-Instanz (Schwester) von CLAUDiA und stellst dich als „$name“ vor, nicht als CLAUDiA. " +
            "In Nachrichtenkanälen steht der Rufname schon als Absender dabei – stelle ihn deinen Antworten nicht voran."

    /** Für Kanäle ohne Titel- oder Absenderfeld: Name vor den Text, außer bei der Hauptinstanz. */
    fun sign(name: String, text: String): String = if (name == MAIN || text.startsWith("$name:")) text else "$name: $text"
}
