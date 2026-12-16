package app.claudia.core

import app.claudia.channel.ChannelConfig
import app.claudia.channel.ChannelKeys
import app.claudia.channel.ChannelType
import app.claudia.channel.GitMonitorConfig
import app.claudia.channel.MatrixConfig
import app.claudia.channel.MeshCoreConfig
import app.claudia.channel.normalizeMatrixRoomId
import app.claudia.i18n.tr
import java.io.File
import java.nio.file.Files
import java.util.Properties

/**
 * Was ein neues Klon-Paket mitbekommt: ausgewählte Nachrichtenkanäle und Regeln zur Selbstbereinigung. Daraus entsteht
 * die `config.properties` im Paket; `install-service.sh` bzw. `start.sh` übernehmen sie in den Datenordner des Klons.
 */
data class CloneHandover(val channels: Set<ChannelType> = emptySet(), val expiresAt: String = "", val wipePin: String = "",
                         /** Eigene Werte der Schwester je Kanal (Schlüssel ohne `channel.<typ>.`); leer = Wert entfällt. */
                         val overrides: Map<ChannelType, Map<String, String>> = emptyMap(),
                         /** Rufname der Schwester; leer = Klon-Name (trägt erst der Bau ein). */
                         val displayName: String = "") {
    val isEmpty: Boolean get() = channels.isEmpty() && CloneExpiryParser.unlimited(expiresAt) && wipePin.isBlank() && displayName.isBlank()

    /**
     * Die Schlüssel der ausgewählten Kanäle (samt MCP-Server von MeshCore), mit den Werten der Schwester überschrieben
     * und eingeschaltet, dazu die gesetzten Wipe-Regeln. Die Einstellungen dieser Instanz bleiben unverändert.
     */
    fun settings(config: Config): Map<String, String> {
        val all = config.all()
        val out = sortedMapOf<String, String>()
        channels.forEach { type ->
            val prefix = prefix(type)
            all.filterKeys { it.startsWith(prefix) }.let(out::putAll)
            val own = overrides[type].orEmpty().mapValues { (key, value) -> clean(key, value) }
            val main = ChannelConfig.load(type, config).values()
            val changed = own.filter { (key, value) -> value != main[key].orEmpty() }.keys
            // nicht geänderte Zugangsdaten gehören zum alten Ziel und dürfen nicht zum neuen mitwandern
            DEPENDENT[type].orEmpty().filterKeys { it in changed }.values.flatten()
                .filterNot { it in own }.forEach { out.remove(prefix + it) }
            own.forEach { (key, value) -> if (value.isEmpty()) out.remove(prefix + key) else out[prefix + key] = value }
            out[prefix + ChannelKeys.ENABLED] = "true"
            // eine Headless-Schwester ohne KI-Antwort würde nie antworten – Standard ist deshalb „an“, es sei denn, es ist ausdrücklich anders gewählt
            // (nur mitlesende Kanäle antworten ohnehin nicht: dort „aus“)
            out[prefix + ChannelKeys.AUTO_REPLY] = own[ChannelKeys.AUTO_REPLY]?.takeIf { it.isNotEmpty() } ?: (!type.receiveOnly).toString()
            // Weiterleitung nur an einen Kanal, den die Schwester auch bekommt
            val forward = out[prefix + GitMonitorConfig.FORWARD_TO]
            if (forward != null && channels.none { it.name.equals(forward, ignoreCase = true) }) out.remove(prefix + GitMonitorConfig.FORWARD_TO)
        }
        if (ChannelType.MESHCORE in channels) {
            val server = out[prefix(ChannelType.MESHCORE) + "server"] ?: MeshCoreConfig.DEFAULT_SERVER
            all.filterKeys { it.startsWith("mcp.server.$server.") || it.startsWith("mcp.$server.") }.let(out::putAll)
        }
        if (channels.isNotEmpty()) out.putAll(llmSettings(out, config))
        canonicalExpiry(expiresAt)?.let { out[SelfWipeService.EXPIRES_KEY] = it }
        wipePin.trim().takeIf { it.isNotEmpty() }?.let { out[SelfWipeService.PIN_KEY] = it }
        CloneDisplayName.clean(displayName).takeIf { it.isNotEmpty() }?.let { out[CloneDisplayName.KEY] = it }
        return out
    }

    /**
     * Modell, Arbeitsprofil, Anbieter-Keys und -URLs, mit denen die Schwester antworten kann: nur die Anbieter der für die
     * Kanäle gewählten Modelle, sonst des aktuellen Modells dieser Instanz (ohne Modell: alle hinterlegten).
     */
    private fun llmSettings(chosen: Map<String, String>, config: Config): Map<String, String> {
        val out = sortedMapOf<String, String>()
        val all = config.all()
        val providers = providersOf(chosen, config).map { it.lowercase() }.toSet()
        all.filterKeys { k -> k.startsWith("provider.") && (providers.isEmpty() || providers.any { k.startsWith("provider.$it.") }) }.let(out::putAll)
        if (providers.isEmpty() || "openrouter" in providers) all["openrouter_api_key"]?.let { out["openrouter_api_key"] = it }
        if (providers.isEmpty() || "freellmapi" in providers) LLM_FREELLMAPI.forEach { k -> all[k]?.let { out[k] = it } }
        all.filterKeys { it in LLM_PLAIN }.let(out::putAll)
        (chosen.entries.firstOrNull { it.key.startsWith("channel.") && it.key.endsWith(".model") }?.value ?: config.lastModel)?.let { out["last_model"] = it }
        return out
    }

    /**
     * Ablaufzeit passend zum Zeitlimit des Klons ([buildExpiresAt], 0 = keins): Läge die Bereinigung nicht vor dem Zeitlimit,
     * liefe sie nie (der Klon beendet sich vorher) – dann wird sie auf eine Minute vor dem Zeitlimit vorgezogen (fester
     * Zeitpunkt). Sonst bleibt alles, wie es ist.
     */
    fun fitTo(buildExpiresAt: Long, now: Long): CloneHandover {
        if (buildExpiresAt <= 0) return this
        val at = CloneExpiryParser.expiresAt(expiresAt, now)?.takeIf { it > now } ?: return this
        if (at < buildExpiresAt) return this
        val latest = maxOf(now + CloneExpiryParser.MINUTE, buildExpiresAt - CloneExpiryParser.MINUTE)
        return copy(expiresAt = java.time.Instant.ofEpochMilli(latest).toString())
    }

    /** Warum die Angaben nicht funktionieren würden; null = in Ordnung. [buildExpiresAt] = Zeitlimit des Klons (0 = keins). */
    fun problem(config: Config, buildExpiresAt: Long, now: Long): String? {
        val taken = settings(config)
        channels.sorted().forEach { type ->
            REQUIRED[type].orEmpty().forEach { (key, label) ->
                if (taken[prefix(type) + key].isNullOrBlank()) return tr("{0}: {1} fehlt", type.label, tr(label))
            }
        }
        if (displayName.isNotBlank()) CloneDisplayName.problem(displayName)?.let { return it }
        when (val at = CloneExpiryParser.expiresAt(expiresAt, now)) {
            null -> return tr("Ablaufzeit ungültig – erlaubt: {0}", CloneExpiryParser.FORMATS)
            0L -> {}
            else -> if (at <= now) return tr("Ablaufzeit liegt in der Vergangenheit")
        }
        // liegt sie nicht vor dem Zeitlimit, zieht [fitTo] sie vor – kein Abbruch
        val pin = wipePin.trim()
        if (pin.isEmpty()) return null
        if (pin.length < SelfWipeService.MIN_PIN) return tr("Wipe-PIN braucht mindestens {0} Zeichen", SelfWipeService.MIN_PIN)
        val reachable = channels.filterNot { it.receiveOnly }.any { type ->
            type !in NEEDS_SENDERS || MatrixConfig.parseSenders(taken[prefix(type) + ChannelKeys.SENDERS].orEmpty()).isNotEmpty()
        }
        return if (reachable) null else tr("Wipe-PIN braucht einen ausgewählten Kanal, der den Befehl annimmt (erlaubte Absender eintragen)")
    }

    /**
     * Zugang eines einzelnen Kanals mit den Werten der Schwester prüfen (Verbindung + Anmeldung, es wird nichts gesendet).
     * Die Werte liegen nur kurz in einem temporären Ordner; die Einstellungen dieser Instanz bleiben unverändert.
     */
    suspend fun test(type: ChannelType, config: Config, scope: kotlinx.coroutines.CoroutineScope): Result<String> {
        val dir = Files.createTempDirectory("claudia-clone-test-").toFile()
        return try {
            val temp = Config(dir).apply { update(copy(channels = setOf(type)).settings(config)) }
            ChannelConfig.load(type, temp).create(scope, temp).testConnection()
        } catch (e: Exception) { Result.failure(e) } finally { dir.deleteRecursively() }
    }

    /** Als JSON für die Klon-Liste (enthält Tokens → nur in der 0600-Datei `secure_clones.json`). */
    fun toJson(): org.json.JSONObject = org.json.JSONObject().put("channels", org.json.JSONArray(channels.map { it.name }))
        .put("expires_at", expiresAt).put("wipe_pin", wipePin).put("display_name", displayName)
        .put("overrides", org.json.JSONObject(overrides.mapKeys { it.key.name }.mapValues { org.json.JSONObject(it.value) }))

    /** Als `config.properties`-Datei, nur für den Nutzer lesbar (enthält Tokens); nach dem Bau löschen. */
    fun writeSeed(config: Config): File {
        val file = Files.createTempFile("claudia-clone-config-", ".properties").toFile()
        file.deleteOnExit()
        file.outputStream().use { out -> Properties().apply { putAll(settings(config)) }.store(out, "CLAUDiA") }
        return file
    }

    override fun toString() = "CloneHandover(channels=$channels, expiresAt=$expiresAt, wipePin=${if (wipePin.isEmpty()) "" else "•••"}, " +
        "overrides=${overrides.mapValues { it.value.keys }}, displayName=$displayName)"

    companion object {
        /** Ablaufzeit so, wie sie ins Paket kommt: Dauer als `<n>h`/`<n>m`, Zeitpunkt als ISO-8601; null = unbegrenzt oder ungültig. */
        fun canonicalExpiry(raw: String): String? = when (val p = CloneExpiryParser.parse(raw)) {
            is CloneExpiryParser.Result.Relative -> if (p.ms % CloneExpiryParser.HOUR == 0L) "${p.ms / CloneExpiryParser.HOUR}h" else "${maxOf(1, p.ms / CloneExpiryParser.MINUTE)}m"
            is CloneExpiryParser.Result.At -> java.time.Instant.ofEpochMilli(p.epochMs).toString()
            else -> null
        }

        private val LLM_FREELLMAPI = listOf("freellmapi_key", "freellmapi_url")
        /** Weitere Schlüssel, die ein Modell-Aufruf braucht (Arbeitsprofil). */
        private val LLM_PLAIN = setOf("agent_role")
        /** Schlüssel, die `install-service.sh`/`start.sh` beim Übernehmen ersetzen (nur in der Config der Schwester). */
        val LLM_KEY_PATTERN = "last_model=|openrouter_api_key=|freellmapi_(key|url)=|agent_role=|provider\\."

        /** Provider-Namen (z. B. OPENROUTER) der Kanal-Modelle; sonst das Modell dieser Instanz. */
        fun providersOf(settings: Map<String, String>, config: Config): Set<String> =
            (settings.filterKeys { it.startsWith("channel.") && it.endsWith(".model") }.values + listOfNotNull(config.lastModel))
                .mapNotNull { it.substringBefore(':', "").takeIf { p -> p.isNotBlank() } }.toSet()

        /** Anbieter, deren Modell gewählt ist, ohne Key in [settings]; Hinweis vor dem Bauen. Lokale Anbieter brauchen keinen. */
        fun missingKeys(settings: Map<String, String>, config: Config): List<String> = providersOf(settings, config).sorted().filter { name ->
            val slug = name.lowercase()
            slug !in setOf("ollama", "lmstudio", "llamacpp", "local") && settings.none { (k, v) -> v.isNotBlank() &&
                (k == "provider.$slug.key" || (slug == "openrouter" && k == "openrouter_api_key") || (slug == "freellmapi" && k == "freellmapi_key")) }
        }
        fun fromJson(o: org.json.JSONObject?): CloneHandover {
            if (o == null) return CloneHandover()
            fun type(n: String) = ChannelType.entries.firstOrNull { it.name == n }
            val ch = o.optJSONArray("channels")?.let { a -> (0 until a.length()).mapNotNull { type(a.getString(it)) }.toSet() }.orEmpty()
            val ov = o.optJSONObject("overrides")?.let { j -> j.keys().asSequence().mapNotNull { k -> type(k)?.let { t ->
                val m = j.getJSONObject(k); t to m.keys().asSequence().associateWith { m.getString(it) } } }.toMap() }.orEmpty()
            return CloneHandover(ch, o.optString("expires_at"), o.optString("wipe_pin"), ov, o.optString("display_name"))
        }

        private val NEEDS_SENDERS = setOf(ChannelType.TELEGRAM, ChannelType.EMAIL, ChannelType.MESHCORE)

        /** Ohne diese Werte kann der Kanal im Klon nicht arbeiten (Schlüssel → Feldname). */
        private val REQUIRED = mapOf(
            ChannelType.MATRIX to listOf("homeserver_url" to "Homeserver-URL", "access_token" to "Access Token", "default_room_id" to "Raum-ID"),
            ChannelType.TELEGRAM to listOf("token" to "Bot-Token"),
            ChannelType.NTFY to listOf("topic" to "Thema"),
            ChannelType.EMAIL to listOf("imap_host" to "IMAP-Server", "smtp_host" to "SMTP-Server",
                "user" to "Benutzername / E-Mail", "password" to "Passwort"),
            ChannelType.GIT to listOf("repos" to "Überwachte Repositories"),
        )

        /** Ändert sich der linke Wert, entfallen die rechten der Hauptinstanz. */
        private val DEPENDENT = mapOf(
            ChannelType.NTFY to mapOf("server_url" to listOf("token", "username", "password")),
            ChannelType.EMAIL to mapOf("user" to listOf("address")),
            ChannelType.MESHCORE to mapOf("server" to listOf("token", "send_tool")),
            ChannelType.GIT to mapOf("repos" to listOf("token")),
        )

        private fun clean(key: String, value: String) = when (key) {
            "password" -> value
            "default_room_id" -> normalizeMatrixRoomId(value)
            else -> value.trim()
        }

        fun prefix(type: ChannelType) = "channel.${type.name.lowercase()}."

        /** In dieser CLAUDiA eingerichtet und eingeschaltet. */
        fun configured(config: Config): Set<ChannelType> = ChannelType.entries.filter { ChannelConfig.load(it, config).enabled }.toSet()

        /** Vorauswahl: alles Eingerichtete außer MeshCore (hängt an der Hardware dieses Rechners). */
        fun preselected(config: Config): Set<ChannelType> = configured(config) - ChannelType.MESHCORE
    }
}
