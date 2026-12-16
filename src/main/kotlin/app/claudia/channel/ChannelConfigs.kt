package app.claudia.channel

import app.claudia.AgentRole
import app.claudia.core.Config
import kotlinx.coroutines.CoroutineScope

/** Schlüssel in `config.properties`: `channel.<typ>.<name>`. */
object ChannelKeys {
    const val ENABLED = "enabled"
    const val SENDERS = "allowed_senders"
    const val AUTO_REPLY = "auto_reply"
    const val MODEL = "model"
    const val PROFILE = "profile"
    const val TOKEN_SAVER = "token_saver"

    fun key(type: ChannelType, name: String) = "channel.${type.name.lowercase()}.$name"

    /** Ohne Festlegung antworten die offen erreichbaren Kanäle sparsam und ohne Werkzeuge; Matrix wie bisher mit. */
    fun tokenSaverDefault(type: ChannelType) = type != ChannelType.MATRIX

    fun tokenSaver(config: Config, type: ChannelType): Boolean = config[key(type, TOKEN_SAVER)]?.let { it == "true" } ?: tokenSaverDefault(type)

    /** Änderungen an diesen Werten brauchen keine neue Verbindung. */
    val TAB_ONLY = setOf(MODEL, PROFILE, TOKEN_SAVER)
}

/** Einstellungen eines Nachrichtenkanals. */
sealed interface ChannelConfig {
    val type: ChannelType
    val enabled: Boolean
    val allowedSenders: List<String>
    val autoReplyWithAi: Boolean
    /** Modell-Schlüssel `PROVIDER:id` für den Kanal-Tab; leer = Standard-Modell. */
    val model: String
    /** Arbeitsprofil für den Kanal-Tab; null = Standard-Profil. */
    val profile: AgentRole?
    /** Token-Sparmodus: Antworten ohne Werkzeug-Schema. */
    val tokenSaver: Boolean
    val route: ChannelRoute

    /** Werte für die Eingabefelder (Schlüssel ohne `channel.<typ>.`). */
    fun values(): Map<String, String>
    fun create(scope: CoroutineScope, config: Config): MessageChannel

    companion object {
        fun load(type: ChannelType, config: Config): ChannelConfig = when (type) {
            ChannelType.MATRIX -> MatrixConfig.load(config)
            ChannelType.TELEGRAM -> TelegramConfig.load(config)
            ChannelType.NTFY -> NtfyConfig.load(config)
            ChannelType.EMAIL -> EmailConfig.load(config)
            ChannelType.MESHCORE -> MeshCoreConfig.load(config)
            ChannelType.GIT -> GitMonitorConfig.load(config)
        }

        fun commonValues(c: ChannelConfig): Map<String, String> = mapOf(
            ChannelKeys.ENABLED to c.enabled.toString(),
            ChannelKeys.SENDERS to c.allowedSenders.joinToString(", "),
            ChannelKeys.AUTO_REPLY to c.autoReplyWithAi.toString(),
            ChannelKeys.TOKEN_SAVER to c.tokenSaver.toString(),
        )
    }
}

/** Liest die Werte eines Kanals. */
internal class ChannelReader(private val config: Config, private val type: ChannelType) {
    operator fun invoke(name: String): String = config[ChannelKeys.key(type, name)]?.trim().orEmpty()
    fun raw(name: String): String = config[ChannelKeys.key(type, name)].orEmpty()
    fun flag(name: String, default: Boolean = false): Boolean = invoke(name).let { if (it.isEmpty()) default else it == "true" }
    fun number(name: String, default: Int, range: IntRange): Int = invoke(name).toIntOrNull()?.takeIf { it in range } ?: default
    val enabled get() = flag(ChannelKeys.ENABLED)
    val senders get() = MatrixConfig.parseSenders(invoke(ChannelKeys.SENDERS))
    val autoReply get() = flag(ChannelKeys.AUTO_REPLY)
    val model get() = invoke(ChannelKeys.MODEL)
    val profile get() = MatrixConfig.parseProfile(invoke(ChannelKeys.PROFILE))
    val tokenSaver get() = ChannelKeys.tokenSaver(config, type)
}

/** Telegram-Bot. [apiUrl] nur für eigene Bot-API-Server (`channel.telegram.api_url`). */
data class TelegramConfig(
    override val enabled: Boolean = false,
    val botToken: String = "",
    override val allowedSenders: List<String> = emptyList(),
    override val autoReplyWithAi: Boolean = false,
    override val model: String = "",
    override val profile: AgentRole? = null,
    override val tokenSaver: Boolean = true,
    val apiUrl: String = DEFAULT_API,
) : ChannelConfig {
    override val type get() = ChannelType.TELEGRAM
    override val route get() = ChannelRoute(allowedSenders, autoReplyWithAi, requireSenders = true)
    override fun values() = ChannelConfig.commonValues(this) + mapOf("token" to botToken)
    override fun create(scope: CoroutineScope, config: Config) = TelegramMessageChannel(this, scope)
    override fun toString() = "TelegramConfig(enabled=$enabled, botToken=${masked(botToken)}, allowedSenders=$allowedSenders)"

    companion object {
        const val DEFAULT_API = "https://api.telegram.org"
        fun load(config: Config) = ChannelReader(config, ChannelType.TELEGRAM).let { r ->
            TelegramConfig(r.enabled, r("token"), r.senders, r.autoReply, r.model, r.profile, r.tokenSaver, r("api_url").ifEmpty { DEFAULT_API })
        }
    }
}

/** ntfy-Thema (ntfy.sh oder eigener Server). Das Thema ist zugleich der Zugang – wer es kennt, kann schreiben. */
data class NtfyConfig(
    override val enabled: Boolean = false,
    val serverUrl: String = DEFAULT_SERVER,
    val topic: String = "",
    val token: String = "",
    val username: String = "",
    val password: String = "",
    override val autoReplyWithAi: Boolean = false,
    override val model: String = "",
    override val profile: AgentRole? = null,
    override val tokenSaver: Boolean = true,
) : ChannelConfig {
    override val type get() = ChannelType.NTFY
    override val allowedSenders: List<String> get() = emptyList()       // ntfy kennt keine Absender
    override val route get() = ChannelRoute(emptyList(), autoReplyWithAi)
    override fun values() = ChannelConfig.commonValues(this) +
        mapOf("server_url" to serverUrl, "topic" to topic, "token" to token, "username" to username, "password" to password)
    override fun create(scope: CoroutineScope, config: Config) = NtfyMessageChannel(this, scope)
    override fun toString() = "NtfyConfig(enabled=$enabled, serverUrl=$serverUrl, token=${masked(token)}, password=${masked(password)})"

    companion object {
        const val DEFAULT_SERVER = "https://ntfy.sh"
        fun load(config: Config) = ChannelReader(config, ChannelType.NTFY).let { r ->
            NtfyConfig(r.enabled, r("server_url").ifEmpty { DEFAULT_SERVER }, r("topic"), r("token"), r("username"), r.raw("password"),
                r.autoReply, r.model, r.profile, r.tokenSaver)
        }
    }
}

/** E-Mail über IMAP (Empfang) und SMTP (Antwort). */
data class EmailConfig(
    override val enabled: Boolean = false,
    val imapHost: String = "",
    val imapPort: Int = 993,
    val imapTls: Boolean = true,
    val smtpHost: String = "",
    val smtpPort: Int = 465,
    val smtpTls: Boolean = true,
    val user: String = "",
    val password: String = "",
    /** Eigene Absenderadresse; leer = [user]. */
    val address: String = "",
    val folder: String = "INBOX",
    val subjectFilter: String = "",
    val pollSeconds: Int = 60,
    override val allowedSenders: List<String> = emptyList(),
    override val autoReplyWithAi: Boolean = false,
    override val model: String = "",
    override val profile: AgentRole? = null,
    override val tokenSaver: Boolean = true,
    /** Zertifikat darf auf einen anderen Rechnernamen lauten (Shared Hosting); die Zertifizierungsstelle wird weiter geprüft. */
    val allowInvalidTlsCert: Boolean = false,
) : ChannelConfig {
    override val type get() = ChannelType.EMAIL
    override val route get() = ChannelRoute(allowedSenders, autoReplyWithAi, requireSenders = true)
    val from: String get() = address.ifBlank { user }.trim()
    override fun values() = ChannelConfig.commonValues(this) + mapOf(
        "imap_host" to imapHost, "imap_port" to imapPort.toString(), "imap_tls" to imapTls.toString(),
        "smtp_host" to smtpHost, "smtp_port" to smtpPort.toString(), "smtp_tls" to smtpTls.toString(),
        "user" to user, "password" to password, "address" to address, "folder" to folder, "subject_filter" to subjectFilter,
        "poll_seconds" to pollSeconds.toString(), "allow_invalid_tls_cert" to allowInvalidTlsCert.toString())
    override fun create(scope: CoroutineScope, config: Config) = EmailMessageChannel(this, scope)
    override fun toString() = "EmailConfig(enabled=$enabled, imapHost=$imapHost, smtpHost=$smtpHost, password=${masked(password)})"

    companion object {
        fun load(config: Config) = ChannelReader(config, ChannelType.EMAIL).let { r ->
            val ports = 1..65535
            EmailConfig(r.enabled, r("imap_host"), r.number("imap_port", 993, ports), r.flag("imap_tls", true),
                r("smtp_host"), r.number("smtp_port", 465, ports), r.flag("smtp_tls", true),
                r("user"), r.raw("password"), r("address"),
                r("folder").ifEmpty { "INBOX" }, r("subject_filter"), r.number("poll_seconds", 60, 10..86_400),
                r.senders, r.autoReply, r.model, r.profile, r.tokenSaver, r.flag("allow_invalid_tls_cert"))
        }
    }
}

/** MeshCore über den MCP-Server von meshchōsei. */
data class MeshCoreConfig(
    override val enabled: Boolean = false,
    /** Name eines eingetragenen MCP-Servers oder eine Endpunkt-URL. */
    val server: String = DEFAULT_SERVER,
    /** Token, nur wenn [server] eine URL ist. */
    val token: String = "",
    /** Nur dieser Kanal (Index oder Name) bzw. diese Gegenstelle (Name, Schlüsselpräfix); leer = alles. */
    val target: String = "",
    /** Name des Sende-Werkzeugs; leer = selbst erkennen. */
    val sendTool: String = "",
    override val allowedSenders: List<String> = emptyList(),
    override val autoReplyWithAi: Boolean = false,
    override val model: String = "",
    override val profile: AgentRole? = null,
    override val tokenSaver: Boolean = true,
) : ChannelConfig {
    override val type get() = ChannelType.MESHCORE
    override val route get() = ChannelRoute(allowedSenders, autoReplyWithAi, requireSenders = true)
    override fun values() = ChannelConfig.commonValues(this) +
        mapOf("server" to server, "token" to token, "target" to target, "send_tool" to sendTool)
    override fun create(scope: CoroutineScope, config: Config) = MeshCoreMessageChannel(this, scope, config)
    override fun toString() = "MeshCoreConfig(enabled=$enabled, server=$server, token=${masked(token)}, target=$target)"

    companion object {
        const val DEFAULT_SERVER = "meshchosei"
        fun load(config: Config) = ChannelReader(config, ChannelType.MESHCORE).let { r ->
            MeshCoreConfig(r.enabled, r("server").ifEmpty { DEFAULT_SERVER }, r("token"), r("target"), r("send_tool"),
                r.senders, r.autoReply, r.model, r.profile, r.tokenSaver)
        }
    }
}

/** Git-Monitor: neue Issues, Kommentare und Pull/Merge Requests auf GitHub, Gitea/Forgejo (Codeberg) und GitLab. Nur lesend. */
data class GitMonitorConfig(
    override val enabled: Boolean = false,
    /** Liste wie eingegeben, siehe [GitRepos]. */
    val repositories: String = "",
    /** Eigene Benutzernamen: deren Issues und Kommentare werden nicht gemeldet. */
    val ownUsers: List<String> = emptyList(),
    /** Ein Token oder je Server `rechnername=token`, siehe [GitTokens]. */
    val token: String = "",
    val issues: Boolean = true,
    val comments: Boolean = true,
    val pulls: Boolean = true,
    val pollSeconds: Int = DEFAULT_POLL_SECONDS,
    /** Neue Meldungen zusätzlich über diesen Kanal schicken; null = nicht weiterleiten. */
    val forwardTo: ChannelType? = null,
    /** Erzeugt nur Antwort-Entwürfe im Tab, veröffentlicht nie etwas. */
    override val autoReplyWithAi: Boolean = false,
    override val model: String = "",
    override val profile: AgentRole? = null,
    override val tokenSaver: Boolean = true,
) : ChannelConfig {
    override val type get() = ChannelType.GIT
    override val allowedSenders: List<String> get() = emptyList()       // gemeldet wird jeder außer [ownUsers]
    override val route get() = ChannelRoute(emptyList(), autoReplyWithAi, forwardTo = forwardTo)
    override fun values() = ChannelConfig.commonValues(this) + mapOf(
        "repos" to repositories, "own_users" to ownUsers.joinToString(", "), "token" to token, "poll_seconds" to pollSeconds.toString(),
        "events_issues" to issues.toString(), "events_comments" to comments.toString(), "events_pulls" to pulls.toString(),
        FORWARD_TO to forwardTo?.name?.lowercase().orEmpty())
    override fun create(scope: CoroutineScope, config: Config) =
        GitMonitorMessageChannel(this, scope, stateFile = java.io.File(config.dir, GitMonitorMessageChannel.STATE_FILE))
    override fun toString() = "GitMonitorConfig(enabled=$enabled, repositories=${GitRepos.parse(repositories).repos.map { it.name }}, token=${masked(token)}, forwardTo=$forwardTo)"

    companion object {
        const val DEFAULT_POLL_SECONDS = 300
        const val FORWARD_TO = "forward_to"
        fun load(config: Config) = ChannelReader(config, ChannelType.GIT).let { r ->
            GitMonitorConfig(r.enabled, r("repos"), MatrixConfig.parseSenders(r("own_users")), r("token"),
                r.flag("events_issues", true), r.flag("events_comments", true), r.flag("events_pulls", true),
                r.number("poll_seconds", DEFAULT_POLL_SECONDS, 10..86_400),
                ChannelType.entries.firstOrNull { !it.receiveOnly && it.name.equals(r(FORWARD_TO), ignoreCase = true) },
                r.autoReply, r.model, r.profile, r.tokenSaver)
        }
    }
}

private fun masked(secret: String) = if (secret.isEmpty()) "" else "•••"
