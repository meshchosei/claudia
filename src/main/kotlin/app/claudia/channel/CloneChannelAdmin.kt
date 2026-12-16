package app.claudia.channel

import app.claudia.core.CloneDisplayName
import app.claudia.core.Config
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fern-Diagnose und -Einstellung der Nachrichtenkanäle eines Klons (MCP-Werkzeuge `get_clone_status` und
 * `update_clone_config`): Zustand je Kanal ohne Zugangsdaten, und eine Positivliste der Werte, die die Mutter live ändern darf.
 */
object CloneChannelAdmin {
    const val GET_STATUS = "get_clone_status"
    const val UPDATE_CONFIG = "update_clone_config"
    /** `channels.paused=true`: alle Kanäle ruhen, ihre Einstellungen bleiben. */
    const val PAUSED_KEY = "channels.paused"
    /** So viele Protokollzeilen liefert der Status je Kanal. */
    const val LOG_LINES = 10

    fun paused(config: Config): Boolean = config[PAUSED_KEY] == "true"

    /** Werte, die per Fernzugriff änderbar sind (Zugangsdaten und Tokens nicht). Alias → Schlüssel ohne `channel.<typ>.`. */
    private val FIELDS = mapOf(
        "enabled" to ChannelKeys.ENABLED, "autoreplywithai" to ChannelKeys.AUTO_REPLY, "auto_reply" to ChannelKeys.AUTO_REPLY, "autoreply" to ChannelKeys.AUTO_REPLY,
        "tokensavermode" to ChannelKeys.TOKEN_SAVER, "tokensaver" to ChannelKeys.TOKEN_SAVER, "token_saver" to ChannelKeys.TOKEN_SAVER,
        "topic" to "topic", "serverurl" to "server_url", "server_url" to "server_url",
        "roomid" to "default_room_id", "default_room_id" to "default_room_id",
        "allowedsenders" to ChannelKeys.SENDERS, "allowed_senders" to ChannelKeys.SENDERS,
        "model" to ChannelKeys.MODEL, "profile" to ChannelKeys.PROFILE,
    )
    private val FLAGS = setOf(ChannelKeys.ENABLED, ChannelKeys.AUTO_REPLY, ChannelKeys.TOKEN_SAVER)
    private val TOPIC = Regex("^[A-Za-z0-9_-]{1,64}$")

    /** Geprüfte Änderung: Schlüssel → Wert (null = entfernen), betroffene Kanäle, ggf. Test-Kanal. */
    class Plan(val changes: Map<String, String?>, val types: Set<ChannelType>, val pausedChanged: Boolean, val test: ChannelType?) {
        fun summary(): String = (changes.entries.map { "${it.key.removePrefix("channel.")}=${it.value ?: "–"}" } +
            listOfNotNull(test?.let { "Testnachricht über ${it.label}" })).joinToString(", ")
    }

    private fun type(name: String): ChannelType? = ChannelType.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /**
     * Eingabe prüfen: `{"changes": {"ntfy.enabled": true, "ntfy.topic": "x", "channels.paused": false}, "test_channel": "ntfy"}`
     * (die Änderungen dürfen auch direkt im Objekt stehen). Alles oder nichts: bei einem Fehler wird nichts geändert.
     */
    fun plan(input: JSONObject): Plan {
        val src = input.optJSONObject("changes") ?: JSONObject(input.toString()).also { it.remove("test_channel"); it.remove("test") }
        val changes = linkedMapOf<String, String?>()
        val types = linkedSetOf<ChannelType>()
        var pausedChanged = false
        for (name in src.keys().asSequence().toList()) {
            val raw = src.get(name)
            if (name == PAUSED_KEY || name == "paused") {
                changes[PAUSED_KEY] = flag(name, raw).let { if (it == "true") "true" else null }
                pausedChanged = true
                continue
            }
            if (name == CloneDisplayName.KEY || name == "displayName") {
                // leer = zurück auf den Klon-Namen
                val text = if (raw == JSONObject.NULL) "" else raw.toString().trim()
                if (text.isNotEmpty()) CloneDisplayName.problem(text)?.let { throw IllegalArgumentException("$name: $it") }
                changes[CloneDisplayName.KEY] = text.ifEmpty { null }
                continue
            }
            val parts = name.removePrefix("channel.").split('.', limit = 2)
            val t = type(parts[0]) ?: throw IllegalArgumentException("Unbekannter Schlüssel: $name (erwartet z. B. ntfy.enabled, channels.paused oder clone.displayName)")
            val field = FIELDS[parts.getOrElse(1) { "" }.lowercase()]
                ?: throw IllegalArgumentException("Nicht änderbar: $name (erlaubt: enabled, autoReplyWithAi, tokenSaverMode, topic, serverUrl, roomId, allowedSenders, model, profile)")
            val value = value(name, t, field, raw)
            changes[ChannelKeys.key(t, field)] = value
            types += t
        }
        val test = input.optString("test_channel").ifBlank { input.optString("test") }.takeIf { it.isNotBlank() }
            ?.let { type(it) ?: throw IllegalArgumentException("Unbekannter Kanal: $it") }
        require(changes.isNotEmpty() || test != null) { "Nichts zu tun: changes (z. B. ntfy.autoReplyWithAi) oder test_channel angeben" }
        return Plan(changes, types, pausedChanged, test)
    }

    private fun flag(name: String, raw: Any?): String = when {
        raw is Boolean -> raw.toString()
        raw is String && raw.trim().lowercase() in setOf("true", "false") -> raw.trim().lowercase()
        else -> throw IllegalArgumentException("$name: true oder false erwartet")
    }

    private fun value(name: String, type: ChannelType, field: String, raw: Any?): String? {
        if (field in FLAGS) return flag(name, raw)
        val text = when (raw) {
            is JSONArray -> (0 until raw.length()).joinToString(", ") { raw.optString(it).trim() }
            JSONObject.NULL -> ""
            else -> raw.toString().trim()
        }
        if (text.isEmpty()) return if (field == "topic" || field == "default_room_id") throw IllegalArgumentException("$name darf nicht leer sein") else null
        when (field) {
            "topic" -> require(type == ChannelType.NTFY && TOPIC.matches(text)) { "$name: Thema aus Buchstaben, Ziffern, - und _ (höchstens 64 Zeichen)" }
            "server_url" -> require(type == ChannelType.NTFY && (text.startsWith("https://") || text.startsWith("http://"))) { "$name: http(s)-Adresse erwartet" }
            "default_room_id" -> { require(type == ChannelType.MATRIX) { "$name gibt es nur bei Matrix" }; return normalizeMatrixRoomId(text) }
            ChannelKeys.PROFILE -> require(MatrixConfig.parseProfile(text) != null) { "$name: unbekanntes Arbeitsprofil" }
        }
        return text
    }

    /** Ziel des Kanals für die Anzeige: Thema, Raum oder Benutzername – ohne Zugangsdaten. */
    private fun target(c: ChannelConfig): Pair<String, String>? = when (c) {
        is NtfyConfig -> "topic" to c.topic
        is MatrixConfig -> "roomId" to c.defaultRoomId
        is EmailConfig -> "username" to c.user
        is MeshCoreConfig -> "target" to c.target
        is GitMonitorConfig -> "repositories" to GitRepos.parse(c.repositories).repos.joinToString(", ") { it.name }
        is TelegramConfig -> null
    }

    /** Verbindungsstand als Text (`verbunden`, `Fehler: …`, `pausiert` …) und als Schlüssel (`connected`, `error` …). */
    fun connection(c: ChannelConfig, manager: ChannelManager, paused: Boolean, blocked: String? = null): Pair<String, String> {
        val live = manager.channels.value[c.type]
        return when {
            !c.enabled -> "aus" to "off"
            paused -> "pausiert" to "paused"
            live == null && blocked != null -> "Fehler: $blocked" to "error"
            live == null -> if (c.type in manager.blocked.value) "Fehler: eine andere CLAUDiA-Instanz empfängt bereits" to "error" else "nicht gestartet" to "stopped"
            else -> live.status.value.let { st ->
                when (st.state) {
                    ChannelStatus.State.CONNECTED -> "verbunden" + (st.error?.let { " (Hinweis: $it)" } ?: "") to "connected"
                    ChannelStatus.State.CONNECTING -> "verbinde …" to "connecting"
                    ChannelStatus.State.ERROR -> "Fehler: ${st.error ?: "unbekannt"}" to "error"
                    ChannelStatus.State.DISCONNECTED -> "getrennt" to "disconnected"
                }
            }
        }
    }

    /** Zustand aller Kanäle als JSON ([blocked] = Grund, warum sie auf diesem Klon gar nicht starten) (Schlüssel = Kanalname klein: ntfy, matrix, email, telegram, meshcore). */
    fun channels(config: Config, manager: ChannelManager, blocked: String? = null): JSONObject {
        val out = JSONObject()
        val paused = paused(config)
        for (type in ChannelType.entries) {
            val c = ChannelConfig.load(type, config)
            val (text, state) = connection(c, manager, paused, blocked)
            val stats = manager.stats(type, LOG_LINES)
            val o = JSONObject().put("enabled", c.enabled).put("autoReplyWithAi", c.autoReplyWithAi).put("tokenSaverMode", c.tokenSaver)
                .put("connection", text).put("state", state)
                .put("received", stats.received).put("sent", stats.sent).put("failed", stats.failed).put("log", JSONArray(stats.log))
                .put("model", c.model.ifBlank { JSONObject.NULL }).put("profile", c.profile?.name ?: JSONObject.NULL)
            target(c)?.let { (k, v) -> o.put(k, v) }
            if (c is TelegramConfig || c is EmailConfig || c is MeshCoreConfig) o.put("allowedSenders", c.allowedSenders.size)
            out.put(type.name.lowercase(), o)
        }
        return out
    }
}
