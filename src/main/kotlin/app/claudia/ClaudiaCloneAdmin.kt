package app.claudia

import app.claudia.Claudia.CloneLlm
import app.claudia.Claudia.ConfigDoc
import app.claudia.Claudia.ConfigKind
import app.claudia.Claudia.RemoteDoc
import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import app.claudia.llm.LlmModel
import java.io.File
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// Fern-Administration verbundener Klone.

/**
 * Aktives Modell und Modelle des Klons holen; den Antwort-Check ([CloneLlm.check]) gibt es neu nur, wenn sich das
 * aktive Modell geändert hat. [error] ist eine Fehlermeldung aus einem vorigen Schritt (z. B. fehlgeschlagener Wechsel).
 */
internal suspend fun Claudia.loadCloneLlm(peerId: String, error: String? = null) {
    val prev = _cloneLlm.value?.takeIf { it.peerId == peerId }
    val r = runCatching { cloneCall(peerId, app.claudia.peer.CloneAdmin.GET_MODELS) }
    val d = r.getOrNull()
    val active = d?.optJSONObject("active")
    val models = d?.optJSONArray("models")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
    val keep = prev?.check?.takeIf { active != null && prev.active?.optString("key") == active.optString("key") }
    _cloneLlm.value = CloneLlm(peerId, active, models, keep, loaded = true,
        error = error ?: r.exceptionOrNull()?.let { "✕ " + (it.message ?: "") })
    if (active == null || keep != null) return
    val key = active.optString("key")
    val check = runCatching { cloneCall(peerId, app.claudia.peer.CloneAdmin.PING_MODEL, timeoutMs = 60_000) }
        .getOrElse { JSONObject().put("ok", false).put("error", if (outdated(it)) tr(OUTDATED_CLONE) else (it.message ?: "")) }
    _cloneLlm.value = _cloneLlm.value?.takeIf { it.peerId == peerId && it.active?.optString("key") == key }?.copy(check = check)
}

/** Rumpf von [Claudia.setCloneModel]. */
internal fun Claudia.setCloneModelImpl(m: LlmModel) {
    val peerId = _cloneLlm.value?.peerId ?: return
    scope.launch {
        val failed = runCatching { cloneCall(peerId, app.claudia.peer.CloneAdmin.SET_MODEL, JSONObject().put("model", m.key).put("id", m.id)
            .put("provider", m.provider.name).put("provider_label", m.provider.label)) }.exceptionOrNull()
        if (failed == null) history.add(HistoryEvent.Kind.SYSTEM, tr("Klon {0}: Modell gewählt: {1}", peerId, m.id))
        loadCloneLlm(peerId, failed?.let { "✕ " + (it.message ?: "") })
    }
}

/** Rumpf von [Claudia.motherProviderKeys]. */
internal fun Claudia.motherProviderKeysImpl(env: (String) -> String?): List<JSONObject> {
    fun key(slug: String, keyEnv: List<String> = emptyList()): String? = (config["provider.$slug.key"] ?: (if (slug == "openrouter") config["openrouter_api_key"] else null)
        ?: (keyEnv + app.claudia.llm.FreeCatalog.envFor(slug)).distinct().firstNotNullOfOrNull { env(it)?.trim()?.takeIf { v -> v.isNotEmpty() } })
        ?.trim()?.takeIf { it.length in 8..512 && it.none(Char::isWhitespace) }
    val out = mutableListOf<JSONObject>()
    val covered = mutableSetOf<String>()
    for (p in catalog.providers.value) {
        val k = key(p.slug, p.keyEnv)
        val models = JSONArray(p.models.map { it.id })
        when {
            // eigene Endpunkte: immer (auch ohne Key) – mit Name, Basis-URL, Key und vollständiger Modellliste
            p.slug.startsWith("custom-") && p.models.isNotEmpty() -> out += JSONObject().put("providerId", "custom").put("key", k ?: "")
                .put("name", p.name).put("url", p.baseUrl).put("model", p.models.first().id).put("models", models)
            k == null -> continue
            // generisch: jede Quelle aus providers.json mit Key – samt Name, Basis-URL und Modellliste (der Klon gleicht ab)
            else -> out += JSONObject().put("providerId", p.slug).put("key", k).put("name", p.name).put("url", p.baseUrl).put("models", models)
                .put("edited", p.edited).apply { p.models.firstOrNull()?.let { put("model", it.id) } }
        }
        covered += p.slug
    }
    // Keys in der Konfiguration ohne (geladenen) Katalog-Eintrag – der Klon kennt den Anbieter vielleicht trotzdem
    config.all().keys.mapNotNull { Regex("""^provider\.([a-z0-9][a-z0-9-]{0,63})\.key$""").find(it)?.groupValues?.get(1) }
        .filter { it !in covered }.sorted().forEach { slug -> key(slug)?.let { out += JSONObject().put("providerId", slug).put("key", it).put("name", slug) } }
    if ("openrouter" !in covered) key("openrouter")?.let { out += JSONObject().put("providerId", "openrouter").put("key", it).put("name", "OpenRouter") }
    return out.distinctBy { it.optString("providerId") + "|" + it.optString("url") }
}

/** Rumpf von [Claudia.pushKeysToClone]. */
internal suspend fun Claudia.pushKeysToCloneImpl(peerId: String, setModel: Boolean): JSONObject {
    requireMother()
    val keys = motherProviderKeys()
    val sent = JSONArray(); val failed = JSONArray()
    var refused = false
    for (k in keys) {
        val label = k.optString("name").ifBlank { app.claudia.peer.CloneAdmin.KEY_PROVIDERS[k.optString("providerId")] ?: k.optString("providerId") }
        // Katalog erst am Ende einmal neu laden (refresh=false) – ältere Klone ignorieren das und laden je Key
        runCatching { cloneCall(peerId, app.claudia.peer.CloneAdmin.SET_PROVIDER_KEY, JSONObject(k.toString()).put("refresh", false), timeoutMs = 120_000) }
            .onSuccess { sent.put(label) }.onFailure { e -> if (cloneRefused(e)) refused = true; failed.put("$label: ${cloneError(e)}") }
        if (refused) break                                                  // Klon schreibgeschützt → nicht jeden Key einzeln ablehnen lassen
    }
    val out = JSONObject().put("sent", sent).put("failed", failed)
    if (refused) out.put("refused", tr("Klon lehnt Schreibzugriffe ab – schreibgeschützt (z. B. --no-auth mit headless_admin=off) oder keine Freigabe am Gerät. Keys und Modell wurden nicht übernommen."))
    val refresh = runCatching { cloneCall(peerId, app.claudia.peer.CloneAdmin.REFRESH_MODELS, timeoutMs = 180_000) }.getOrNull()
    out.put("models", refresh?.optInt("count", -1) ?: -1)
    val active = refresh?.optJSONObject("providers")?.keys()?.asSequence()?.sorted()?.toList().orEmpty()
    out.put("providers", JSONArray(active))
    val m = current().model.value
    when {
        !setModel || m == null || refused -> {}
        m.cli -> out.put("model_error", tr("Modell {0} ist ein CLI-Modell der Mutter – auf dem Klon nicht übernommen", m.id))
        else -> runCatching { cloneCall(peerId, app.claudia.peer.CloneAdmin.SET_MODEL, JSONObject().put("model", m.key).put("id", m.id)
                .put("provider", m.provider.name).put("provider_label", m.provider.label)) }
            .onSuccess { r -> out.put("model", r.optJSONObject("active")?.optString("id")?.takeIf { it.isNotBlank() } ?: m.id) }
            .onFailure { e -> out.put("model_error", if (cloneRefused(e)) tr("Klon lehnt den Modellwechsel ab (schreibgeschützt)") else tr("Modell {0} auf dem Klon nicht verfügbar", m.id) + " (" + cloneError(e) + ")") }
    }
    history.add(HistoryEvent.Kind.SYSTEM, when {
        refused -> tr("Klon {0}: Übernahme abgelehnt – schreibgeschützt (--no-auth/headless_admin=off) oder keine Freigabe am Gerät", peerId)
        else -> tr("Klon {0}: Keys übertragen: {1} · aktive Anbieter: {2} · aktives Modell: {3}", peerId,
            (0 until sent.length()).joinToString { sent.getString(it) }.ifEmpty { "–" }, active.joinToString().ifEmpty { "–" },
            out.optString("model").ifBlank { out.optString("model_error").ifBlank { "unverändert" } })
    })
    return out
}

/** Rumpf von [Claudia.cloneCall]. */
internal suspend fun Claudia.cloneCallImpl(peerId: String, tool: String, args: JSONObject, timeoutMs: Long): JSONObject {
    requireMother()
    return try { peers.call(peerId, tool, args, timeoutMs) } catch (e: Exception) {
        // älterer Klon-Build kennt das Werkzeug noch nicht → verständlicher Hinweis statt „Unbekanntes Werkzeug“
        if (outdated(e)) throw IllegalStateException(tr(OUTDATED_CLONE), e) else throw e
    }
}

/** Rumpf von [Claudia.openRemoteFile]. */
internal suspend fun Claudia.openRemoteFileImpl(peerId: String, path: String) {
    val r = cloneCall(peerId, app.claudia.peer.CloneAdmin.READ_FILE, JSONObject().put("path", path))
    val p = r.getString("path")
    _editing.value = ConfigDoc(ConfigKind.REMOTE_FILE, "REMOTE · $peerId", File(p), r.getString("text"),
        tr("Datei auf Klon {0}{1} – Speichern schreibt sie zurück (atomar; abgelehnt, falls sie inzwischen geändert wurde).", peerId,
            if (r.optBoolean("writable", true)) "" else " (" + tr("schreibgeschützt für den Klon-Nutzer") + ")"),
        RemoteDoc(peerId, p, r.optLong("modified_ms")))
}

/** Rumpf von [Claudia.saveRemoteFile]. */
internal suspend fun Claudia.saveRemoteFileImpl(text: String): List<String> {
    val doc = _editing.value ?: return listOf("Keine Datei geöffnet")
    val rd = doc.remote ?: return listOf("Keine Remote-Datei")
    return runCatching {
        cloneCall(rd.peerId, app.claudia.peer.CloneAdmin.WRITE_FILE, JSONObject().put("path", rd.path).put("text", text).put("expected_modified_ms", rd.modifiedMs))
    }.fold({ history.add(HistoryEvent.Kind.SYSTEM, tr("Remote-Datei gespeichert: {0} ({1})", rd.path, rd.peerId)); _editing.value = null; emptyList() },
        { listOf(it.message ?: "Fehler") })
}

/** Rumpf von [Claudia.cloneShutdown]. */
internal suspend fun Claudia.cloneShutdownImpl(peerId: String): JSONObject {
    val url = peers.peers.value.firstOrNull { it.id == peerId }?.url
    val r = cloneCall(peerId, app.claudia.peer.CloneAdmin.SHUTDOWN)
    history.add(HistoryEvent.Kind.SYSTEM, tr("Klon {0} aus der Ferne beendet", peerId))
    url?.let { peers.drop(it) }
    return r
}
