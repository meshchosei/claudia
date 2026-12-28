package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import app.claudia.llm.LlmModel
import app.claudia.mcp.ServedTool
import app.claudia.peer.STATUS_BUSY
import app.claudia.peer.STATUS_READY
import app.claudia.tools.ConfirmRequest
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

// Werkzeuge des eigenen MCP-Servers und ihre JSON-Antworten.

internal fun Claudia.adminTools(): List<ServedTool> = listOf(
    ServedTool(app.claudia.peer.CloneAdmin.STATUS, "Server-Zustand dieses Klons: Hostname, OS, Uptime, CPU-Last, freier RAM und Speicherplatz, Arbeitsordner, Port, " +
        "Modell, Status und Restlaufzeit des Schlüssels.", JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = true) { cloneStatusJson() },
    ServedTool(app.claudia.channel.CloneChannelAdmin.GET_STATUS, "Live-Diagnose dieses Klons als JSON: Version, Rufname (displayName), Restlaufzeit (expiresAt), LLM (Modell, Profil, Anbieter-Keys maskiert, " +
        "einsatzbereit ja/nein samt Grund) und je Nachrichtenkanal enabled, autoReplyWithAi, tokenSaverMode, Ziel (topic/roomId/username), Verbindung (verbunden/Fehler: …), " +
        "Zähler empfangen/gesendet und die letzten 10 Protokollzeilen – damit sieht man, warum ein Kanal nicht antwortet.",
        JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = true) { cloneDiagnosisJson() },
    ServedTool(app.claudia.channel.CloneChannelAdmin.UPDATE_CONFIG, "Ändert Kanal-Einstellungen dieses Klons live, speichert sie und wendet sie sofort an: changes = {\"ntfy.enabled\": true, " +
        "\"ntfy.autoReplyWithAi\": true, \"ntfy.topic\": \"…\", \"channels.paused\": false, \"clone.displayName\": \"Bunker\"} (auch tokenSaverMode, serverUrl, roomId, allowedSenders, model, profile). " +
        "Zugangsdaten sind nicht änderbar. test_channel=ntfy sendet eine Testnachricht über den laufenden Kanal.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("changes", JSONObject().put("type", "object").put("description", "Schlüssel <kanal>.<feld>, channels.paused oder clone.displayName (leer = Klon-Name) → Wert"))
            .put("test_channel", JSONObject().put("type", "string").put("description", "ntfy, matrix, email, telegram, meshcore oder git (prüft nur den Abruf)"))), readOnly = false) { a -> updateCloneConfig(a) },
    ServedTool(app.claudia.peer.CloneAdmin.EXEC, "Führt einen Administrationsbefehl (sh -c) auf dem Rechner dieses Klons aus und liefert exitCode, stdout und stderr. " +
        "Auf abgesicherten Klonen mit gültigem Schlüssel direkt erlaubt, sonst nur nach Freigabe durch den Menschen.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("command", JSONObject().put("type", "string").put("description", "Befehl, z. B. df -h"))
            .put("workdir", JSONObject().put("type", "string").put("description", "Arbeitsordner (Standard: Arbeitsordner des Klons)"))
            .put("timeout_seconds", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", app.claudia.peer.CloneAdmin.MAX_TIMEOUT_S)))
            .put("required", JSONArray(listOf("command"))), readOnly = false) { a ->
        val cmd = a.optString("command").trim()
        require(cmd.isNotEmpty()) { "command fehlt" }
        val dir = a.optString("workdir").trim().takeIf { it.isNotEmpty() }?.let(::File) ?: ws()
        if (!adminAllowed(ConfirmRequest("clone_exec", tr("Fern-Befehl ausführen: {0}", cmd), dir.path, critical = true))) error("abgelehnt (keine Freigabe)")
        history.add(HistoryEvent.Kind.SYSTEM, tr("Fern-Befehl: {0}", cmd))
        app.claudia.peer.CloneAdmin.exec(cmd, dir, a.optLong("timeout_seconds", app.claudia.peer.CloneAdmin.DEFAULT_TIMEOUT_S))
    },
    ServedTool(app.claudia.peer.CloneAdmin.SHUTDOWN, "Beendet diesen Klon sofort und sauber (Fern-Abschaltung / Widerruf).",
        JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = false) {
        if (!adminAllowed(ConfirmRequest("clone_shutdown", tr("Fern-Abschaltung dieser CLAUDiA"), critical = true))) error("abgelehnt (keine Freigabe)")
        history.add(HistoryEvent.Kind.SYSTEM, tr("Fern-Abschaltung angefordert"))
        Thread({ runCatching { Thread.sleep(300) }; onRemoteShutdown() }, "claudia-remote-shutdown").apply { isDaemon = true }.start()
        JSONObject().put("ok", true).put("shutting_down", true).put("instance_id", instances.selfId)
    },
    ServedTool(app.claudia.peer.CloneAdmin.SERVICES, "systemd-Dienste des Klon-Rechners: action=list (wichtige oder mit all=true alle Dienste, dazu Top-Prozesse " +
        "nach CPU und RAM) oder start/stop/restart für unit.", JSONObject().put("type", "object").put("properties", JSONObject()
            .put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf("list", "start", "stop", "restart"))))
            .put("unit", JSONObject().put("type", "string").put("description", "Dienst, z. B. nginx"))
            .put("all", JSONObject().put("type", "boolean"))), readOnly = false) { a ->
        when (val action = a.optString("action", "list").ifBlank { "list" }) {
            "list" -> {
                if (!adminAllowed(ConfirmRequest("clone_services", tr("Dienste und Prozesse dieses Rechners anzeigen")))) error("abgelehnt (keine Freigabe)")
                JSONObject().put("services", JSONArray(app.claudia.peer.ServerAdmin.services(adminShell, a.optBoolean("all")).map { it.toJson() }))
                    .put("processes_cpu", JSONArray(app.claudia.peer.ServerAdmin.processes(adminShell, "pcpu").map { it.toJson() }))
                    .put("processes_mem", JSONArray(app.claudia.peer.ServerAdmin.processes(adminShell, "rss").map { it.toJson() }))
            }
            else -> {
                val u = app.claudia.peer.ServerAdmin.unit(a.optString("unit"))
                if (!adminAllowed(ConfirmRequest("clone_services", tr("Dienst {0}: {1}", u, action), critical = true))) error("abgelehnt (keine Freigabe)")
                history.add(HistoryEvent.Kind.SYSTEM, tr("Fern-Dienst: {0} {1}", action, u))
                app.claudia.peer.ServerAdmin.serviceAction(adminShell, action, u)
            }
        }
    },
    ServedTool(app.claudia.peer.CloneAdmin.LOGS, "Logs des Klon-Rechners: journalctl (optional unit, priority err/warning/…, lines bis 2000) oder das Ende einer Log-Datei (file); grep filtert.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("unit", JSONObject().put("type", "string")).put("lines", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", app.claudia.peer.ServerAdmin.MAX_LOG_LINES))
            .put("priority", JSONObject().put("type", "string")).put("file", JSONObject().put("type", "string")).put("grep", JSONObject().put("type", "string"))), readOnly = true) { a ->
        if (!adminAllowed(ConfirmRequest("clone_logs", tr("Logs dieses Rechners lesen")))) error("abgelehnt (keine Freigabe)")
        app.claudia.peer.ServerAdmin.logs(adminShell, a.optString("unit").ifBlank { null }, a.optInt("lines", 200), a.optString("priority").ifBlank { null },
            a.optString("file").ifBlank { null }, a.optString("grep").ifBlank { null })
    },
    ServedTool(app.claudia.peer.CloneAdmin.READ_FILE, "Liest eine Text-/Konfigurationsdatei vom Klon-Rechner (höchstens 1 MB): text, size, modified_ms, writable.",
        JSONObject().put("type", "object").put("properties", JSONObject().put("path", JSONObject().put("type", "string")))
            .put("required", JSONArray(listOf("path"))), readOnly = true) { a ->
        val sensitive = app.claudia.tools.FileGuard.isSensitive(app.claudia.peer.ServerAdmin.expand(a.optString("path")))
        if (!adminAllowed(ConfirmRequest(if (sensitive) "clone_read_file_sensitive" else "clone_read_file", tr("Datei lesen: {0}", a.optString("path")), critical = sensitive)))
            error(if (sensitive) "abgelehnt: Schlüssel-/Token-/Zugangsdatei – nur mit Freigabe am Gerät" else "abgelehnt (keine Freigabe)")
        app.claudia.peer.ServerAdmin.readFile(a.optString("path"))
    },
    ServedTool(app.claudia.peer.CloneAdmin.WRITE_FILE, "Schreibt eine Text-/Konfigurationsdatei auf dem Klon-Rechner (atomar, Rechte bleiben). expected_modified_ms aus " +
        "clone_read_file verhindert das Überschreiben fremder Änderungen; backup=true legt <datei>.bak an.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("path", JSONObject().put("type", "string")).put("text", JSONObject().put("type", "string"))
            .put("expected_modified_ms", JSONObject().put("type", "integer")).put("backup", JSONObject().put("type", "boolean")))
            .put("required", JSONArray(listOf("path", "text"))), readOnly = false) { a ->
        if (!adminAllowed(ConfirmRequest("clone_write_file", tr("Datei schreiben: {0}", a.optString("path")), critical = true))) error("abgelehnt (keine Freigabe)")
        history.add(HistoryEvent.Kind.SYSTEM, tr("Fern-Datei geschrieben: {0}", a.optString("path")))
        app.claudia.peer.ServerAdmin.writeFile(a.optString("path"), a.optString("text"), if (a.has("expected_modified_ms")) a.optLong("expected_modified_ms") else null, a.optBoolean("backup"))
    },
    ServedTool(app.claudia.peer.CloneAdmin.CONTROL, "Klon-Steuerung: action=set_workspace (path) wechselt den Arbeitsordner, action=restart startet den Klon neu.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("action", JSONObject().put("type", "string").put("enum", JSONArray(listOf("set_workspace", "restart"))))
            .put("path", JSONObject().put("type", "string"))).put("required", JSONArray(listOf("action"))), readOnly = false) { a ->
        when (a.optString("action")) {
            "set_workspace" -> {
                val dir = File(a.optString("path").trim().let { if (it.startsWith("~/") || it == "~") System.getProperty("user.home") + it.drop(1) else it })
                require(dir.isDirectory) { "Ordner gibt es nicht: ${dir.path}" }
                if (!adminAllowed(ConfirmRequest("clone_control", tr("Arbeitsordner wechseln: {0}", dir.path), critical = true))) error("abgelehnt (keine Freigabe)")
                setWorkspace(dir)
                JSONObject().put("ok", true).put("workspace", ws().path)
            }
            "restart" -> {
                if (!adminAllowed(ConfirmRequest("clone_control", tr("Fern-Neustart dieser CLAUDiA"), critical = true))) error("abgelehnt (keine Freigabe)")
                history.add(HistoryEvent.Kind.SYSTEM, tr("Fern-Neustart angefordert"))
                Thread({ runCatching { Thread.sleep(300) }; onRemoteRestart() }, "claudia-remote-restart").apply { isDaemon = true }.start()
                JSONObject().put("ok", true).put("restarting", true)
            }
            else -> error("action: set_workspace oder restart")
        }
    },
)

/** LLM-Bereitschaft für `get_clone_status`; Anbieter nur als „name: aktiv“, nie der Key. */
internal fun Claudia.cloneLlmJson(): JSONObject {
    val m = current().model.value
    val set = providerStatusJson().getJSONArray("providers").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.filter { it.optBoolean("set") }
    val missing = app.claudia.core.CloneHandover.missingKeys(config.all(), config).filter { name ->
        set.none { it.optString("id").equals(name, true) } && _models.value.firstOrNull { it.provider.name.equals(name, true) }?.cli != true }
    val problem = when {
        missing.isNotEmpty() -> "API-Key fehlt: " + missing.joinToString { it.lowercase() }
        m == null && config.lastModel == null -> "Kein Modell gewählt"
        m == null -> if (_discovering.value) "Modelle werden noch geladen" else "Modell ${config.lastModel} nicht verfügbar"
        else -> null
    }
    return JSONObject().put("ready", problem == null).putOpt("problem", problem).putOpt("model", m?.id ?: config.lastModel)
        .putOpt("provider", m?.provider?.name?.lowercase()).put("profile", _agentRole.value.name)
        .put("providers", JSONArray(set.map { it.optString("id") + ": aktiv" })).put("missingKeys", JSONArray(missing.map { it.lowercase() }))
}

/** Rumpf von [Claudia.cloneDiagnosisJson]. */
internal fun Claudia.cloneDiagnosisJsonImpl(now: Long): JSONObject = JSONObject()
    .put("version", AppVersion.NAME).put("instance_id", instances.selfId).put("secured", lock.active)
    .put("displayName", displayName).put("cloneName", cloneName ?: JSONObject.NULL)
    .put("expiresAt", if (lock.expiresAt > 0) Instant.ofEpochMilli(lock.expiresAt).toString() else JSONObject.NULL)
    .put("remaining", app.claudia.peer.CloneAdmin.remaining(lock.expiresAt, now)?.let { app.claudia.peer.CloneAdmin.duration(it) } ?: "unbegrenzt")
    .put("llm", cloneLlmJson())
    .put("channelsPaused", app.claudia.channel.CloneChannelAdmin.paused(config))
    .put("channels", app.claudia.channel.CloneChannelAdmin.channels(config, channels))
    .put("generatedAt", Instant.ofEpochMilli(now).toString())

/** `update_clone_config`: prüfen, speichern, sofort anwenden; optional Testnachricht. Antwort = neuer Kanalzustand. */
internal fun Claudia.updateCloneConfig(a: JSONObject): JSONObject {
    val plan = app.claudia.channel.CloneChannelAdmin.plan(a)
    if (!adminAllowed(ConfirmRequest(app.claudia.channel.CloneChannelAdmin.UPDATE_CONFIG, tr("Kanal-Einstellungen ändern: {0}", plan.summary()), critical = false)))
        error("abgelehnt (keine Freigabe)")
    val out = JSONObject()
    if (plan.changes.isNotEmpty()) {
        config.update(plan.changes)
        history.add(HistoryEvent.Kind.SYSTEM, tr("Fern-Einstellung der Kanäle: {0}", plan.summary()))
        plan.types.forEach { t -> channels.note(t, "Einstellung geändert: " + plan.changes.filterKeys { it.startsWith(app.claudia.core.CloneHandover.prefix(t)) }
            .entries.joinToString { it.key.substringAfterLast('.') + "=" + (it.value ?: "–") }) }
        kotlinx.coroutines.runBlocking {
            plan.types.forEach { t -> _sessions.value.filter { it.channel == t.name }.forEach(::applyChannelModel) }
            if (plan.pausedChanged) applyChannels() else plan.types.forEach { applyChannels(it) }
        }
        if (plan.pausedChanged && wipePin() != null && app.claudia.channel.CloneChannelAdmin.paused(config))
            out.put("warning", "Kanäle pausiert – /wipe per Nachricht ist bis zum Fortsetzen nicht erreichbar")
    }
    plan.test?.let { t ->
        val sent = kotlinx.coroutines.runBlocking {
            // ein nur mitlesender Kanal kann nichts senden: dort den Zugang prüfen
            if (t.receiveOnly) channelConfig(t).create(scope, config).testConnection().map { }
            else channels.send(t, app.claudia.channel.OutgoingMessage((if (displayName == app.claudia.core.CloneDisplayName.MAIN) displayName else "$displayName:") + " Testnachricht von ${instances.selfId} · ${Instant.now().toString().substringBefore('.')}Z"))
        }
        out.put("test", JSONObject().put("channel", t.name.lowercase()).put("ok", sent.isSuccess).putOpt("error", sent.exceptionOrNull()?.message))
    }
    return out.put("ok", true).put("displayName", displayName).put("channelsPaused", app.claudia.channel.CloneChannelAdmin.paused(config))
        .put("channels", app.claudia.channel.CloneChannelAdmin.channels(config, channels))
}

/** Rumpf von [Claudia.cloneStatusJson]. */
internal fun Claudia.cloneStatusJsonImpl(now: Long): JSONObject = app.claudia.peer.CloneAdmin.systemInfo(ws())
    .put("models", JSONArray(modelIdsForPeers()))
    .put("instance_id", instances.selfId).put("version", AppVersion.NAME).put("port", server.actualPort)
    .put("workspace", ws().path).putOpt("model", current().model.value?.id)
    .put("status", if (current().busy.value || current().model.value == null) STATUS_BUSY else STATUS_READY)
    .put("secured", lock.active).put("expires_at_ms", lock.expiresAt).putOpt("expires_at", if (lock.expiresAt > 0) Instant.ofEpochMilli(lock.expiresAt).toString() else null)
    .putOpt("remaining_ms", app.claudia.peer.CloneAdmin.remaining(lock.expiresAt, now))
    .put("remaining", app.claudia.peer.CloneAdmin.remaining(lock.expiresAt, now)?.let { app.claudia.peer.CloneAdmin.duration(it) } ?: "unbegrenzt")
    .put("process_uptime_s", java.lang.management.ManagementFactory.getRuntimeMXBean().uptime / 1000)
    .put("ports", JSONArray(runCatching { app.claudia.peer.ServerAdmin.ports(adminShell) }.getOrDefault(emptyList()).map { it.toJson() }))

/** Rumpf von [Claudia.providerStatusJson]. */
internal fun Claudia.providerStatusJsonImpl(): JSONObject {
    val src = _keySources.value
    fun entry(slug: String, name: String): JSONObject {
        val configured = config["provider.$slug.key"] != null || (slug == "openrouter" && config["openrouter_api_key"] != null)
        val source = if (configured) "Konfiguration" else src[slug]
        return JSONObject().put("id", slug).put("name", name).put("set", configured || source != null).putOpt("source", source)
            .put("models", _models.value.count { it.provider.name.equals(slug, true) })
    }
    val fixed = app.claudia.peer.CloneAdmin.KEY_PROVIDERS.filterKeys { it != "custom" }.map { (slug, name) -> entry(slug, name) }
    val custom = catalog.list().filter { it.source == app.claudia.llm.CatalogProvider.SOURCE_USER }.map { p -> entry(p.slug, p.name).put("custom", true).put("url", p.baseUrl) }
    return JSONObject().put("providers", JSONArray(fixed + custom)).put("online_sources", config.onlineSources).put("models", _models.value.size)
}

/** Key setzen bzw. (leer) löschen und den Modellkatalog sofort neu laden – blockierend, damit die Antwort die neue Modellzahl kennt. */
internal fun Claudia.applyProviderKey(slug: String, key: String) {
    storeProviderKey(slug, key)
    runCatching { kotlinx.coroutines.runBlocking { discoverModels() } }
}

/** `clone_set_provider_key`: Key eines Katalog-Anbieters oder eines eigenen Endpunkts (`custom`) speichern. */
internal fun Claudia.setProviderKeyRemote(a: JSONObject): JSONObject {
    val key = a.optString("key").trim()
    val id = providerSlug(a.optString("providerId"))
    // eigener Endpunkt der Mutter (`custom`) bzw. unbekannte Quelle mit URL → mit demselben Slug anlegen
    val known = catalog.providers.value.firstOrNull { it.slug == id }
    val asEndpoint = id == "custom" || (known == null && a.optString("url").isNotBlank())
    require((asEndpoint && key.isEmpty()) || (key.length in 8..512 && key.none { it.isWhitespace() })) { "key: 8–512 Zeichen ohne Leerzeichen" }
    if (!adminAllowed(ConfirmRequest(app.claudia.peer.CloneAdmin.SET_PROVIDER_KEY, tr("Anbieter-Key setzen: {0}", id), critical = true))) error("abgelehnt (keine Freigabe)")
    val slug = if (asEndpoint) {
        val url = a.optString("url").trim()
        val models = (a.optJSONArray("models")?.let { m -> (0 until m.length()).map { m.optString(it) } }.orEmpty() + a.optString("model")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(url.startsWith("http://") || url.startsWith("https://")) { "url: http(s)-Adresse des eigenen Endpunkts" }
        require(models.isNotEmpty()) { "model: Modell-ID des eigenen Endpunkts" }
        if (id == "custom") catalog.addCustom(a.optString("name").trim().ifEmpty { "Eigener Endpunkt" }, url, models, anonymous = key.isEmpty()).slug
        else catalog.addProvider(id, a.optString("name").trim().ifEmpty { id }, url, models, anonymous = key.isEmpty()).slug
    } else {
        // bekannte Quelle: hat die Mutter sie bearbeitet (andere URL/Modelle), dieselbe Fassung übernehmen
        val url = a.optString("url").trim()
        val models = a.optJSONArray("models")?.let { m -> (0 until m.length()).map { m.optString(it).trim() }.filter { it.isNotEmpty() } }.orEmpty()
        if (known != null && url.startsWith("https://") && (url.trimEnd('/') != known.baseUrl || (a.optBoolean("edited") && models != known.models.map { it.id })))
            catalog.updateProvider(id, a.optString("name").trim().ifEmpty { known.name }, url, models.ifEmpty { known.models.map { it.id } }, anonymous = false)
        id
    }
    if (a.optBoolean("refresh", true)) applyProviderKey(slug, key) else storeProviderKey(slug, key)
    history.add(HistoryEvent.Kind.SYSTEM, tr("Anbieter-Key für {0} per Fernverwaltung gesetzt", slug))
    return JSONObject().put("ok", true).put("providerId", slug).put("models", _models.value.size)
        .put("provider_models", _models.value.count { it.provider.name.equals(slug, true) })
}

internal fun Claudia.modelTools(): List<ServedTool> = listOf(
    ServedTool(app.claudia.peer.CloneAdmin.PROVIDER_STATUS, "Status aller Anbieter-Keys dieses Klons (Hugging Face, OpenRouter, Groq, Mistral, eigene Endpunkte): " +
        "gesetzt ja/nein, Herkunft (Konfiguration/Umgebung/Shell – nie der Key selbst) und Zahl der geladenen Modelle; dazu freie Online-Quellen an/aus.",
        JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = true) { providerStatusJson() },
    ServedTool(app.claudia.peer.CloneAdmin.REFRESH_MODELS, "Lädt sofort alle auf diesem Klon verfügbaren Modelle neu (lokal: Ollama, LM Studio, llama.cpp, CLI; " +
        "online: Anbieter mit Key, eigene Endpunkte) und liefert sie alphabetisch samt aktivem Modell.",
        JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = true) {
        runCatching { kotlinx.coroutines.runBlocking { discoverModels() } }
        val m = current().model.value
        JSONObject().put("active", m?.let { modelJson(it) } ?: JSONObject.NULL).put("count", _models.value.size)
            .put("models", JSONArray(_models.value.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.id }).map { modelJson(it) }))
            .put("providers", JSONObject().apply { _models.value.groupBy { it.provider.label }.forEach { (k, v) -> put(k, v.size) } })
    },
    ServedTool(app.claudia.peer.CloneAdmin.SET_PROVIDER_KEY, "Speichert einen Anbieter-Key (providerId = Katalog-Slug wie hugging-face, openrouter, groq, mistral-ai; " +
        "custom = eigener Endpunkt mit url und model) in config.properties dieses Klons und lädt den Modellkatalog sofort neu. Der Key wird nie zurückgegeben.",
        JSONObject().put("type", "object").put("properties", JSONObject().put("providerId", JSONObject().put("type", "string")).put("key", JSONObject().put("type", "string"))
            .put("url", JSONObject().put("type", "string")).put("model", JSONObject().put("type", "string")).put("name", JSONObject().put("type", "string")))
            .put("required", JSONArray(listOf("providerId", "key"))), readOnly = false) { a -> setProviderKeyRemote(a) },
    ServedTool(app.claudia.peer.CloneAdmin.DELETE_PROVIDER_KEY, "Entfernt den Key eines Anbieters (providerId) aus config.properties dieses Klons und lädt den Modellkatalog neu.",
        JSONObject().put("type", "object").put("properties", JSONObject().put("providerId", JSONObject().put("type", "string")))
            .put("required", JSONArray(listOf("providerId"))), readOnly = false) { a ->
        val slug = providerSlug(a.optString("providerId"))
        if (!adminAllowed(ConfirmRequest(app.claudia.peer.CloneAdmin.DELETE_PROVIDER_KEY, tr("Anbieter-Key löschen: {0}", slug), critical = true))) error("abgelehnt (keine Freigabe)")
        val had = config["provider.$slug.key"] != null || (slug == "openrouter" && config["openrouter_api_key"] != null)
        applyProviderKey(slug, "")
        JSONObject().put("ok", true).put("providerId", slug).put("removed", had).put("models", _models.value.size)
    },
    ServedTool(app.claudia.peer.CloneAdmin.GET_MODELS, "Aktives Modell (LLM) dieses Klons und alle verfügbaren Modelle (key, id, Anbieter, Vision, CLI).",
        JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = true) {
        val m = current().model.value
        JSONObject().put("active", m?.let { modelJson(it) } ?: JSONObject.NULL).put("models", JSONArray(_models.value.map { modelJson(it) }))
            .put("discovering", _discovering.value)
    },
    ServedTool(app.claudia.peer.CloneAdmin.PING_MODEL, "Prüft, ob das aktive Modell dieses Klons antwortet: ein winziger Prompt direkt an das Modell, ohne Ausweichen. " +
        "Liefert ok, Antwortzeit (ms) oder den kurzen Fehler.",
        JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = true) { pingActiveModel() },
    ServedTool(app.claudia.peer.CloneAdmin.SET_MODEL, "Schaltet das aktive Modell dieses Klons live um (model = key oder id aus clone_get_models).",
        JSONObject().put("type", "object").put("properties", JSONObject().put("model", JSONObject().put("type", "string")))
            .put("required", JSONArray(listOf("model"))), readOnly = false) { a ->
        val want = a.optString("model").trim()
        require(want.isNotEmpty()) { "model fehlt" }
        // key → id + Anbieter (Name, dann Anzeigename) → eindeutige id; so klappt es auch, wenn der Anbieter auf dem Klon anders heißt
        val id = a.optString("id").trim().ifEmpty { want.substringAfter(':') }
        val sameId = _models.value.filter { it.id == want || it.id == id }
        val m = _models.value.firstOrNull { it.key == want }
            ?: sameId.firstOrNull { it.provider.name == a.optString("provider") }
            ?: sameId.firstOrNull { a.optString("provider_label").isNotBlank() && it.provider.label.equals(a.optString("provider_label"), true) }
            ?: sameId.distinctBy { it.key }.singleOrNull()
            ?: error(if (sameId.size > 1) tr("Modell „{0}“ gibt es bei mehreren Anbietern – bitte mit key wählen", want) else tr("Modell „{0}“ gibt es auf diesem Klon nicht", want))
        if (!adminAllowed(ConfirmRequest("clone_set_model", tr("Modell aus der Ferne wechseln: {0}", m.id)))) error("abgelehnt (keine Freigabe)")
        selectModel(m)
        history.add(HistoryEvent.Kind.SYSTEM, tr("Modell aus der Ferne gewechselt: {0}", m.id))
        JSONObject().put("ok", true).put("active", modelJson(m))
    },
    // Übergabe der Mutter-Rolle (nur Oberflächen; abgesicherte Klone und Headless nie)
) + (if (!gui || lock.active) emptyList() else listOf(
    ServedTool("claudia_take_mother", "Übergabe: Diese CLAUDiA-Oberfläche übernimmt sofort die Mutter-Rolle (die bisherige Mutter hat sie abgegeben).",
        JSONObject().put("type", "object").put("properties", JSONObject().put("from", JSONObject().put("type", "string"))), readOnly = false) {
        val ok = takeMother()
        JSONObject().put("ok", ok).put("role", roleName()).apply { if (!ok) put("error", tr("Mutter-Sperre ist noch belegt")) }
    }))

internal fun Claudia.modelJson(m: LlmModel): JSONObject = JSONObject().put("key", m.key).put("id", m.id).put("provider", m.provider.label)
    .put("vision", m.vision).put("cli", m.cli).put("local", m.local)
    // Fähigkeiten wie im Modell-Menü (Tools, Coding, Reasoning, Vision, Kontext) – für die Textanzeige im Klon-Admin
    .put("badges", JSONArray(m.badges))

/** Antwort-Check des aktiven Modells (`clone_ping_model`): winziger Prompt ohne Ausweichen; Fehler als Text statt Abbruch. */
internal fun Claudia.pingActiveModel(): JSONObject {
    val m = current().model.value ?: return JSONObject().put("ok", false).put("error", tr("kein Modell aktiv"))
    val timeoutMs = 30_000L
    val start = System.currentTimeMillis()
    return try {
        val reply = kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(timeoutMs + 2_000) {
                rawLlm.ask(m, listOf(JSONObject().put("role", "user").put("content", "Antworte nur mit OK.")), timeoutMs)
            }
        }
        JSONObject().put("ok", true).put("model", m.id).put("ms", System.currentTimeMillis() - start)
            .put("reply", reply.content.orEmpty().trim().take(40))
    } catch (e: Exception) {
        JSONObject().put("ok", false).put("model", m.id).put("ms", System.currentTimeMillis() - start)
            .put("error", (e.message ?: e.javaClass.simpleName).take(160))
    }
}

internal fun Claudia.baseTools(): List<ServedTool> = listOf(
    ServedTool("get_claudia_status", "Aktueller Zustand von CLAUDiA: aktives Modell, Arbeitsordner, Git-Stand der Repositories, verbundene MCP-Server, ob CLAUDiA gerade arbeitet.",
        JSONObject().put("type", "object").put("properties", JSONObject()), readOnly = true) { statusJson() },
    ServedTool("get_claudia_history", "Letzte Prompts, Werkzeugaufrufe, Dateiänderungen und Antworten von CLAUDiA (neueste zuletzt). Geheimnisse sind geschwärzt.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("limit", JSONObject().put("type", "integer").put("minimum", 1).put("maximum", 500).put("description", "Anzahl Einträge, Standard 50"))
            .put("kinds", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")
                .put("enum", JSONArray(HistoryEvent.Kind.values().map { it.name.lowercase() }))).put("description", "Nur diese Arten"))), readOnly = true) { a ->
        val kinds = a.optJSONArray("kinds")?.let { k -> (0 until k.length()).mapNotNull { i -> runCatching { HistoryEvent.Kind.valueOf(k.getString(i).uppercase()) }.getOrNull() }.toSet() }
        val list = history.last(a.optInt("limit", 50).coerceIn(1, 500), kinds)
        JSONObject().put("events", JSONArray(list.map { e ->
            JSONObject().put("time", Instant.ofEpochMilli(e.timeMs).toString()).put("kind", e.kind.name.lowercase()).put("text", e.text.take(4000))
                .putOpt("tool", e.tool).putOpt("file", e.file).putOpt("severity", e.severity)
        }))
    },
    ServedTool("post_claudia_review", "Schreibt einen Prüfhinweis oder Verbesserungsvorschlag sichtbar in CLAUDiAs Oberfläche (Karte „Externe Hinweise“).",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("text", JSONObject().put("type", "string").put("description", "Hinweis/Vorschlag (Markdown erlaubt)"))
            .put("severity", JSONObject().put("type", "string").put("enum", JSONArray(listOf("info", "warning", "critical"))))
            .put("file", JSONObject().put("type", "string").put("description", "Betroffene Datei (optional)"))
            .put("line", JSONObject().put("type", "integer").put("description", "Zeile (optional)")))
            .put("required", JSONArray(listOf("text"))), readOnly = false) { a ->
        val text = a.optString("text").trim()
        require(text.isNotEmpty()) { "text fehlt" }
        require(text.length <= 20_000) { "text zu lang (höchstens 20 000 Zeichen)" }
        val sev = a.optString("severity", "info").lowercase().takeIf { it in setOf("info", "warning", "critical") } ?: "info"
        val r = addReview(text, sev, a.optString("file").takeIf { it.isNotBlank() }, if (a.has("line")) a.optInt("line") else null)
        JSONObject().put("ok", true).put("shown", true).put("time", Instant.ofEpochMilli(r.timeMs).toString())
    },
    ServedTool("claudia_hello", "Handshake zwischen CLAUDiA-Instanzen: liefert Instanz-ID, Port, aktives Modell, Arbeitsordner und Status (ready/busy). " +
        "Wer eigene Daten (instance_id, port, model, workspace, status) mitschickt, wird als Schwester-Instanz eingetragen.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("instance_id", JSONObject().put("type", "string")).put("port", JSONObject().put("type", "integer"))
            .put("model", JSONObject().put("type", "string")).put("workspace", JSONObject().put("type", "string"))
            .put("status", JSONObject().put("type", "string").put("enum", JSONArray(listOf(STATUS_READY, STATUS_BUSY))))), readOnly = true) { a ->
        if (a.has("instance_id")) peers.noteHello(a)
        helloJson()
    },
    ServedTool("delegate_task", "Übergibt dieser CLAUDiA-Instanz einen Teilauftrag (nur wenn sie frei ist, sonst Fehler „busy“). Er läuft sichtbar in ihrem Gespräch; " +
        "schreibende Aktionen bestätigt dort der Mensch. Antwort: task_id und Status; mit wait_seconds (bis 50) wird auf das Ergebnis gewartet.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("task", JSONObject().put("type", "string").put("description", "Der Teilauftrag, in sich verständlich"))
            .put("from_instance", JSONObject().put("type", "string").put("description", "Instanz-ID des Auftraggebers"))
            .put("from_chain", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "Bisherige Auftraggeber (gegen Kreise)"))
            .put("model", JSONObject().put("type", "string").put("description", "Optional: Modell aus dem Katalog dieser Instanz nur für diesen Auftrag (ID oder provider:id); das Standard-Modell bleibt"))
            .put("wait_seconds", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 50)))
            .put("required", JSONArray(listOf("task"))), readOnly = false) { a ->
        val from = a.optString("from_instance").takeIf { it.isNotBlank() } ?: "extern"
        val chain = a.optJSONArray("from_chain")?.let { c -> (0 until c.length()).map { c.optString(it) } } ?: emptyList()
        val t = acceptDelegated(a.optString("task"), from, chain, a.optString("model").takeIf { it.isNotBlank() })
        (delegatedResult(t.id, a.optLong("wait_seconds", 0).coerceIn(0, 50) * 1000) ?: t).toJson(instances.selfId)
    },
    ServedTool("delegate_result", "Stand bzw. Ergebnis eines mit delegate_task übergebenen Teilauftrags (status running/done/failed, answer). wait_seconds (bis 50) wartet, solange er läuft.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("task_id", JSONObject().put("type", "string")).put("wait_seconds", JSONObject().put("type", "integer").put("minimum", 0).put("maximum", 50)))
            .put("required", JSONArray(listOf("task_id"))), readOnly = true) { a ->
        val t = delegatedResult(a.optString("task_id"), a.optLong("wait_seconds", 0).coerceIn(0, 50) * 1000) ?: error("Unbekannte task_id „${a.optString("task_id")}“")
        t.toJson(instances.selfId)
    },
)

/** Rumpf von [Claudia.statusJson]. */
internal fun Claudia.statusJsonImpl(): JSONObject {
    val m = current().model.value
    return JSONObject()
        .put("version", AppVersion.NAME)
        .put("model", m?.let { JSONObject().put("provider", it.provider.name.lowercase()).put("id", it.id).put("free", it.free).put("tools", it.tools) } ?: JSONObject.NULL)
        .putOpt("fallback_model", m?.let { fallback.replacementFor(it)?.id })
        .put("available_models", _models.value.size)
        .put("workspace", ws().path)
        .put("busy", current().busy.value)
        .put("waiting_for_confirmation", current().pending.value?.first?.summary ?: JSONObject.NULL)
        .put("tabs", JSONArray(_sessions.value.map { t -> JSONObject().put("id", t.id).put("title", t.title.value).put("status", t.status().name.lowercase())
            .put("workspace", t.workspace.value.path).putOpt("model", t.model.value?.id).put("active", t === _active.value) }))
        .put("git", JSONArray(_git.value.map { g ->
            JSONObject().put("repo", g.root.path).put("branch", g.branch).put("changed_files", g.changed.size).put("changes", JSONArray(g.changed.take(50)))
                .put("last_commits", JSONArray(g.commits)).putOpt("ahead", g.ahead).putOpt("behind", g.behind)
        }))
        .put("mcp_servers", JSONArray(mcp.servers.value.map { s -> JSONObject().put("name", s.name).put("url", s.url).put("status", s.status.name.lowercase()).put("tools", s.tools.size) }))
        .put("open_reviews", _reviews.value.size)
        .put("instance_id", instances.selfId)
        .put("lan_mode", server.boundLan)
        .put("sister_instances", JSONArray(peers.peers.value.map { p -> JSONObject().put("id", p.id).put("port", p.port).put("status", p.status).putOpt("model", p.model).putOpt("workspace", p.workspace) }))
        .put("jobs", JSONArray(jobs.jobs.value.takeLast(10).map { it.toJson() }))
        .put("task_grants", JSONArray(agent.grantedForTask().sorted()))
}
