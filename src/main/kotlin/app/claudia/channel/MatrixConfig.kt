package app.claudia.channel

import app.claudia.AgentRole
import app.claudia.core.Config
import kotlinx.coroutines.CoroutineScope
import java.net.URLDecoder

private val MATRIX_TO = Regex("""^(?:https?://)?matrix\.to/#/""", RegexOption.IGNORE_CASE)

/**
 * Eingabe im Raum-Feld zur reinen Raum-ID machen: `matrix.to`-Einladungslinks (auch URL-kodiert, mit `?via=…` oder
 * Ereignis-Anhang) und `%21…` werden aufgelöst, Leerraum entfernt. Alles andere bleibt, damit die Prüfung es meldet.
 */
fun normalizeMatrixRoomId(input: String): String {
    val text = input.trim().removeSurrounding("<", ">").trim()
    val link = MATRIX_TO.find(text)
    val id = if (link == null) text else text.substring(link.range.last + 1).substringBefore('?').substringBefore('/')
    if (id.isEmpty()) return text
    if (link == null && !id.startsWith("%21")) return id
    return runCatching { URLDecoder.decode(id.replace("+", "%2B"), "UTF-8") }.getOrDefault(id).trim()
}

/** Matrix-Einstellungen (`channel.matrix.*` in `config.properties`, Datei-Rechte 0600). */
data class MatrixConfig(
    override val enabled: Boolean = false,
    val homeserverUrl: String = "",
    val accessToken: String = "",
    val defaultRoomId: String = "",
    override val allowedSenders: List<String> = emptyList(),
    override val autoReplyWithAi: Boolean = false,
    /** Modell-Schlüssel `PROVIDER:id` für den Matrix-Tab; leer = Standard-Modell. */ override val model: String = "",
    /** Arbeitsprofil für den Matrix-Tab; null = Standard-Profil. */ override val profile: AgentRole? = null,
    /** Token-Sparmodus: Antworten ohne Werkzeug-Schema. */ override val tokenSaver: Boolean = false,
) : ChannelConfig {
    override val type get() = ChannelType.MATRIX
    override val route: ChannelRoute get() = ChannelRoute(allowedSenders, autoReplyWithAi)

    override fun values() = ChannelConfig.commonValues(this) +
        mapOf("homeserver_url" to homeserverUrl, "access_token" to accessToken, "default_room_id" to defaultRoomId)
    override fun create(scope: CoroutineScope, config: Config) = MatrixMessageChannel(this, scope)

    /** Der Token darf nie in Protokollen oder Fehlermeldungen auftauchen. */
    override fun toString(): String = "MatrixConfig(enabled=$enabled, homeserverUrl=$homeserverUrl, accessToken=" +
        (if (accessToken.isEmpty()) "" else "•••") + ", defaultRoomId=$defaultRoomId, allowedSenders=$allowedSenders, autoReplyWithAi=$autoReplyWithAi, model=$model, profile=$profile)"

    fun save(config: Config) = config.update(mapOf(
        KEY_ENABLED to if (enabled) "true" else null,
        KEY_URL to homeserverUrl.trim(),
        KEY_TOKEN to accessToken.trim(),
        KEY_ROOM to normalizeMatrixRoomId(defaultRoomId),
        KEY_SENDERS to allowedSenders.joinToString(","),
        KEY_AUTO_REPLY to if (autoReplyWithAi) "true" else null,
        KEY_MODEL to model.trim().ifEmpty { null },
        KEY_PROFILE to profile?.name,
        KEY_TOKEN_SAVER to if (tokenSaver) "true" else null,
    ))

    companion object {
        const val KEY_ENABLED = "channel.matrix.enabled"
        const val KEY_URL = "channel.matrix.homeserver_url"
        const val KEY_TOKEN = "channel.matrix.access_token"
        const val KEY_ROOM = "channel.matrix.default_room_id"
        const val KEY_SENDERS = "channel.matrix.allowed_senders"
        const val KEY_AUTO_REPLY = "channel.matrix.auto_reply"

        const val KEY_MODEL = "channel.matrix.model"
        const val KEY_PROFILE = "channel.matrix.profile"
        const val KEY_TOKEN_SAVER = "channel.matrix.token_saver"

        /** Gespeichertes Profil; fehlt es oder ist es unbekannt, gilt das Standard-Profil (null). */
        fun parseProfile(s: String?): AgentRole? = AgentRole.entries.firstOrNull { it.name.equals(s?.trim(), ignoreCase = true) }

        fun parseSenders(text: String): List<String> = text.split(',', ';', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

        fun load(config: Config) = MatrixConfig(
            enabled = config[KEY_ENABLED] == "true",
            homeserverUrl = config[KEY_URL].orEmpty(),
            accessToken = config[KEY_TOKEN].orEmpty(),
            defaultRoomId = normalizeMatrixRoomId(config[KEY_ROOM].orEmpty()),
            allowedSenders = parseSenders(config[KEY_SENDERS].orEmpty()),
            autoReplyWithAi = config[KEY_AUTO_REPLY] == "true",
            model = config[KEY_MODEL]?.trim().orEmpty(),
            profile = parseProfile(config[KEY_PROFILE]),
            tokenSaver = config[KEY_TOKEN_SAVER] == "true",
        )
    }
}
