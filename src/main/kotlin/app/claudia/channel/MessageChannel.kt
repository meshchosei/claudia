package app.claudia.channel

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Unterstützte bzw. vorgesehene Nachrichtenkanäle. [label] ist ein Eigenname und wird nicht übersetzt.
 * [receiveOnly]: Der Kanal liest nur mit; KI-Antworten bleiben als Entwurf im Tab, und Befehle nimmt er keine an.
 */
enum class ChannelType(val label: String, val receiveOnly: Boolean = false) {
    MATRIX("Matrix"), TELEGRAM("Telegram"), EMAIL("E-Mail"), NTFY("ntfy"), MESHCORE("MeshCore"),
    GIT("Git-Monitor", receiveOnly = true)
}

/** Eingegangene Nachricht, kanalunabhängig. [conversationId] = Raum, Chat, Thread oder Gegenstelle. */
data class IncomingMessage(
    val id: String,
    val channel: ChannelType,
    val sender: String,
    val conversationId: String,
    val text: String,
    val timestamp: Long,
    val metadata: Map<String, String> = emptyMap(),
)

/** Ungelesene Nachrichten eines Kanals: Anzahl und die jüngste als kurze Vorschau. */
data class ChannelUnread(val count: Int, val sender: String, val preview: String)

/** Ausgehende Nachricht; [conversationId] null = Standard-Raum des Kanals, [sender] = Rufname der Instanz. */
data class OutgoingMessage(val text: String, val conversationId: String? = null, val replyToId: String? = null,
                           val sender: String = app.claudia.core.CloneDisplayName.MAIN)

/**
 * Zustand eines Kanals. [error] ist die letzte Fehlermeldung – bei [State.CONNECTED] ein Warnhinweis
 * (z. B. „Raum ist verschlüsselt“); [since] = Zeitpunkt des letzten Zustandswechsels.
 */
data class ChannelStatus(val state: State, val error: String? = null, val since: Long = System.currentTimeMillis()) {
    enum class State { DISCONNECTED, CONNECTING, CONNECTED, ERROR }
}

/**
 * Ein Nachrichtenkanal. Umsetzungen kümmern sich nur um ihr Protokoll – Absenderprüfung, Weiterleitung an CLAUDiA,
 * Antwort und Längenkürzung erledigt der [ChannelManager].
 *
 * Vertrag: [connect] startet den Empfang und kehrt sofort zurück (Fortschritt über [status]); eigene Nachrichten
 * und alte Verläufe erscheinen nie in [incoming]. [send] und [testConnection] funktionieren auch ohne [connect].
 */
interface MessageChannel {
    val type: ChannelType
    val displayName: String
    val status: StateFlow<ChannelStatus>
    val incoming: SharedFlow<IncomingMessage>

    /** Höchstlänge einer ausgehenden Nachricht in Zeichen (MeshCore z. B. 120); null = unbegrenzt. */
    val maxLength: Int? get() = null

    /** Zeigt der Kanal den Absender in einem eigenen Feld (Titel, „From“)? Sonst steht der Rufname vor dem Text. */
    val showsSender: Boolean get() = false

    /** Ausgehenden Text auf die Grenzen des Kanals bringen. */
    fun shorten(text: String): String = ChannelManager.fit(text, maxLength)

    /**
     * Festes Ziel für weitergeleitete Meldungen; null = das übliche Ziel von [send]. Wirft, wenn keins eingestellt ist: eine
     * Meldung (womöglich aus einem privaten Repository) darf nicht bei dem landen, der zufällig zuletzt geschrieben hat.
     */
    fun noticeTarget(): String? = null

    suspend fun connect()
    suspend fun disconnect()
    suspend fun send(message: OutgoingMessage): Result<Unit>
    /** Zugang prüfen; Erfolg = angemeldete Kennung. */
    suspend fun testConnection(): Result<String>
}
