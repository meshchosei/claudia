package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import app.claudia.llm.LlmDiscovery
import app.claudia.llm.LlmModel
import app.claudia.llm.cleanEndpointText
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Modell-Erkennung, Anbieter, Endpunkte und Erreichbarkeit.

internal fun Claudia.setRouterOn(s: ChatSession, enabled: Boolean) {
    s.routerOn.value = enabled && routerSlots.all().isNotEmpty()
    s.routedModel.value = null
    saveTabs()
}

/** Rumpf von [Claudia.discoverModels]. */
internal suspend fun Claudia.discoverModelsImpl(explicit: Boolean) {
    _discovering.value = true
    try {
        val reportGateway = explicit || config.freeLlmApiSeen
        val r = withContext(Dispatchers.IO) { discovery().discover(config["openrouter_api_key"], reportGateway) { slug -> config["provider.$slug.key"] } }
        if (r.gatewayAnswered) config.freeLlmApiSeen = true
        llmKeys = r.keys
        _keySources.value = r.keySources
        // Für Anbieter mit (neuem) Key zählen frühere „Anmeldung nötig“-Ausfälle nicht mehr
        if (r.models.filter { !it.anonymous && it.provider.name in r.keys }.map { it.provider.name }.distinct()
                .map { health.resetAuthFailures(it) }.any { it }) _down.value = health.downKeys()
        // Nackter Start: anonyme Online-Modelle nie übernehmen (auch wenn eine Erkennung sie liefert) – lokal, CLI und mit Key bleiben
        // Eigene Endpunkte, die während der Suche gelöscht wurden, nicht wieder einsetzen
        val live = catalog.providers.value.map { it.slug.lowercase() }.toSet()
        val ms = (if (config.onlineSources) r.models else r.models.filter { it.local || it.cli || !it.anonymous })
            .filter { !it.provider.name.startsWith("custom-") || it.provider.name.lowercase() in live }
        refreshExcluded(ms)
        _models.value = ms
        _llmNotes.value = r.notes
        _providerErrors.value = r.errors
        val default = LlmDiscovery.pickDefault(ms.filter { it.key !in _down.value && it.key !in _excluded.value }, config.lastModel)
        // jeder Tab behält sein Modell, solange es verfügbar ist (auch das nach einem Neustart gewünschte)
        _sessions.value.forEach { s ->
            s.model.value = s.prefs.value.model?.let { k -> ms.firstOrNull { it.key == k } }
                ?: channelModelKey(s)?.let { k -> ms.firstOrNull { it.key == k } }
                ?: s.model.value?.takeIf { m -> ms.any { it.key == m.key } }
                ?: s.preferredModelKey?.let { k -> ms.firstOrNull { it.key == k } } ?: default
        }
        // Wichtige Lage auch im Gespräch melden – nur bei Änderung, nicht bei jeder Suche erneut
        if (r.models.isEmpty() && !noModelNoted) {
            noModelNoted = true
            history.add(HistoryEvent.Kind.SYSTEM, tr("Kein LLM gefunden – Ollama oder LM Studio starten oder einen kostenlosen Key eintragen (Einstellungen → Modelle & Katalog)."))
        } else if (r.models.isNotEmpty() && noModelNoted) {
            noModelNoted = false
            history.add(HistoryEvent.Kind.SYSTEM, tr("Modell bereit: {0} ({1} erkannt)", current().model.value?.id, r.models.size))
        }
    } finally { _discovering.value = false }
}

/** Rumpf von [Claudia.selectModel]. */
internal fun Claudia.selectModelImpl(m: LlmModel) {
    val s = _active.value
    s.model.value = m; s.preferredModelKey = m.key
    when {
        s.prefs.value.model != null -> s.prefs.value = s.prefs.value.copy(model = m.key)
        // Kanal-Tab mit eigenem Modell: die Wahl gilt für den Kanal, nicht als Standard
        channelModelKey(s) != null -> config[app.claudia.channel.ChannelKeys.key(channelOf(s)!!, app.claudia.channel.ChannelKeys.MODEL)] = m.key
        else -> config.lastModel = m.key
    }
    config["last_model.${m.provider.name}"] = m.key        // „zuletzt genutzt“ je Anbieter (Anbieterwechsel im Dropdown)
    fallback.reset(); cliNotice(m); saveTabs()
}

/** Rumpf von [Claudia.pickProvider]. */
internal fun Claudia.pickProviderImpl(name: String) {
    val prov = _models.value.filter { it.provider.name == name }
    if (prov.isEmpty()) { scope.launch { refreshProvider(name) }; return }
    val pinned = catalog.providers.value.firstOrNull { it.slug.equals(name, true) }?.pinned.orEmpty()
    val m = app.claudia.llm.ProviderPicker.modelAfterSwitch(_models.value, name, config["last_model.$name"], _excluded.value, pinned, _favorites.value, _down.value)
    if (m != null) selectModel(m)
}

/** Rumpf von [Claudia.refreshProvider]. */
internal suspend fun Claudia.refreshProviderImpl(name: String): String? {
    val slug = if (name.equals("OPENROUTER", true)) "openrouter" else name
    val p = catalog.providers.value.firstOrNull { it.slug.equals(slug, true) } ?: return null
    val key = (config["provider.${p.slug}.key"] ?: (if (p.slug == "openrouter") config["openrouter_api_key"] else null) ?: llmKeys[p.slug]
        ?: llmKeys[name])?.trim()?.takeIf { it.isNotEmpty() }
    if (key == null && !p.anonymous) { _providerErrors.value = _providerErrors.value + (name to tr("Kein Key eingetragen")); return tr("Kein Key eingetragen") }
    _discovering.value = true
    try {
        val d = discovery()
        val f = withContext(Dispatchers.IO) {
            if (p.slug == "openrouter") d.openRouter(key!!, p).let { app.claudia.llm.LlmDiscovery.Fetch(it, if (it == null) tr("nicht erreichbar") else null) }
            else d.fetchProvider(p, key)
        }
        val pn = if (p.slug == "openrouter") "OPENROUTER" else p.slug
        _providerErrors.value = if (f.error == null) _providerErrors.value - pn else _providerErrors.value + (pn to f.error)
        f.models?.let { fresh ->
            val own = fresh.filter { m -> !(m.anonymous && !config.onlineSources) }
            _models.value = _models.value.filter { it.provider.name != pn } + own
            refreshExcluded()
            if (_active.value.model.value == null || _active.value.model.value?.provider?.name == pn && own.none { it.key == _active.value.model.value?.key })
                app.claudia.llm.ProviderPicker.modelAfterSwitch(_models.value, pn, config["last_model.$pn"], _excluded.value, p.pinned, _favorites.value, _down.value)?.let { selectModel(it) }
        }
        return f.error
    } finally { _discovering.value = false }
}

internal fun Claudia.cliNotice(m: LlmModel, s: ChatSession = _active.value) {
    if (!m.cli) { cliNoticeFor = null; return }
    if (cliNoticeFor == m.key) return
    cliNoticeFor = m.key
    s.history.add(HistoryEvent.Kind.SYSTEM, tr(app.claudia.llm.CliBackends.NOTICE, m.provider.label, File(m.provider.baseUrl).name))
}

/** Rumpf von [Claudia.pinModels]. */
internal fun Claudia.pinModelsImpl(slug: String, input: String): String? {
    val p = catalog.providers.value.firstOrNull { it.slug == slug } ?: return tr("Quelle nicht gefunden")
    val ids = app.claudia.llm.FreeCatalog.modelIds(input)
    if (ids.isEmpty()) return tr("Keine gültige Modell-ID (z. B. openai/gpt-4.1-mini oder llama-3.3-70b)")
    catalog.setPinned(slug, p.pinned + ids)
    val or = slug == "openrouter"
    val prov = if (or) app.claudia.llm.Provider.openRouter(p.baseUrl, p.name) else app.claudia.llm.Provider(p.slug, p.name, p.baseUrl)
    var ms = _models.value
    for (id in ids) {
        val known = ms.firstOrNull { it.provider.name == prov.name && it.id == id }
        val m = known?.copy(preferred = true) ?: LlmModel(prov, id, free = if (or) id.endsWith(":free") else !p.paid, tools = true, preferred = true,
            anonymous = p.anonymous && !hasProviderKey(slug), reasoning = LlmModel.guessReasoning(id), vision = LlmModel.guessVision(id))
        ms = if (known != null) ms.map { if (it === known) m else it } else ms + m
    }
    _models.value = ms
    refreshExcluded()
    history.add(HistoryEvent.Kind.SYSTEM, tr("Modell-ID(s) bei {0} hinzugefügt: {1}", p.name, ids.joinToString()))
    return if (!p.anonymous && !hasProviderKey(slug)) tr(PINNED_WITHOUT_KEY) else null
}

/** Key speichern bzw. (leer) löschen; abgelehnte Anbieter und Auth-Sperren zurücksetzen. Gemeinsam für Oberfläche und Fernverwaltung. */
internal fun Claudia.storeProviderKey(slug: String, key: String) {
    config["provider.$slug.key"] = key.trim().takeIf { it.isNotEmpty() }
    fallback.forgetDead()
    if (slug == "openrouter" && key.isBlank()) config["openrouter_api_key"] = null
    if (key.isNotBlank() && health.resetAuthFailures(slug)) _down.value = health.downKeys()
}

/** Rumpf von [Claudia.saveCatalogSources]. */
internal fun Claudia.saveCatalogSourcesImpl(text: String): List<String> {
    val errors = catalog.sources.save(text)
    if (errors.isNotEmpty()) return errors
    history.add(HistoryEvent.Kind.SYSTEM, tr("Katalog-Quellen gespeichert: {0} aktiv", catalog.sources.enabled().size))
    scope.launch {
        val changed = withContext(Dispatchers.IO) { runCatching { catalog.refresh(::hasProviderKey) }.getOrDefault(false) }
        if (!changed && catalog.sources.enabled().isNotEmpty() && catalog.source.isBlank())
            history.add(HistoryEvent.Kind.SYSTEM, tr("Katalog-Quellen nicht erreichbar – CLAUDiA nutzt Cache, eigene Endpunkte, Ollama und lokale CLIs."))
        discoverModels()
    }
    return emptyList()
}

/** Rumpf von [Claudia.setModelExcluded]. */
internal fun Claudia.setModelExcludedImpl(m: LlmModel, exclude: Boolean) {
    if (!excludedModels.set(m.key, exclude)) return
    refreshExcluded()
    fallback.reset()
    history.add(HistoryEvent.Kind.SYSTEM, if (exclude) tr("Modell ausgeschlossen: {0} (nicht mehr im Dropdown, kein Ausweichmodell)", m.id)
        else tr("Modell wieder aktiv: {0}", m.id))
}

/** Rumpf von [Claudia.checkHealthNow]. */
internal suspend fun Claudia.checkHealthNowImpl(): Set<String> {
    if (_healthProgress.value != null) return _down.value
    val before = _down.value
    _healthProgress.value = 0 to _models.value.size
    try {
        healthChecker.run(_models.value, health) { d, t -> _healthProgress.value = d to t }
    } finally { _healthProgress.value = null }
    val now = health.downKeys()
    _down.value = now
    (now - before).takeIf { it.isNotEmpty() }?.let { history.add(HistoryEvent.Kind.SYSTEM, tr("★ Nicht erreichbar (3 Fehlversuche in Folge, ausgelistet): {0}", it.joinToString { k -> k.substringAfter(':') })) }
    (before - now).takeIf { it.isNotEmpty() }?.let { history.add(HistoryEvent.Kind.SYSTEM, tr("Wieder erreichbar und reaktiviert: {0}", it.joinToString { k -> k.substringAfter(':') })) }
    return now
}

/** Hintergrund: stündlich nachsehen, ob der Check fällig ist (erster Blick kurz nach dem Start). */
internal fun Claudia.startHealthSchedule() = scope.launch {
    delay(120_000)
    while (isActive) {
        if (health.due(config.healthIntervalDays) && _models.value.isNotEmpty()) runCatching { checkHealthNow() }
        delay(60 * 60 * 1000L)
    }
}

/** Rumpf von [Claudia.setFreeLlmApiUrl]. */
internal fun Claudia.setFreeLlmApiUrlImpl(input: String): String? {
    val (url, err) = app.claudia.llm.Provider.normalizeGatewayUrl(input)
    if (url == null) return err
    config.freeLlmApiUrl = url
    if (config.freeLlmApi) scope.launch { discoverModels() }
    return null
}

/** Rumpf von [Claudia.saveCliBackends]. */
internal fun Claudia.saveCliBackendsImpl(text: String): List<String> {
    val errors = cliBackends.save(text)
    if (errors.isNotEmpty()) return errors
    history.add(HistoryEvent.Kind.SYSTEM, tr("CLI-Backends gespeichert: {0} aktiv", app.claudia.llm.CliBackends.parse(text).count { it.enabled }))
    scope.launch { discoverModels() }
    return emptyList()
}

/** Rumpf von [Claudia.addCustomEndpoint]. */
internal fun Claudia.addCustomEndpointImpl(name: String, url: String, key: String, model: String) {
    val u = cleanEndpointText(url); val k = cleanEndpointText(key)          // v0.9.20: kopierte Zeilenumbrüche/Steuerzeichen raus
    val p = catalog.addCustom(name, u, resolveEndpointModels(u, k, model), anonymous = k.isBlank())
    if (k.isNotBlank()) config["provider.${p.slug}.key"] = k
    history.add(HistoryEvent.Kind.SYSTEM, tr("Eigener Endpunkt „{0}“ ({1}, Modell {2}) hinzugefügt", p.name, p.baseUrl,
        p.models.take(5).joinToString { it.id } + (if (p.models.size > 5) tr(" … (+{0})", p.models.size - 5) else "")))
    scope.launch { discoverModels() }
}

/** Rumpf von [Claudia.updateProviderEntry]. */
internal fun Claudia.updateProviderEntryImpl(slug: String, name: String, url: String, key: String, models: String, removeKey: Boolean) {
    val newKey = cleanEndpointText(key)
    val url = cleanEndpointText(url)                                        // v0.9.20: wie beim Anlegen bereinigen
    val old = catalog.providers.value.firstOrNull { it.slug == slug } ?: throw IllegalArgumentException("Quelle nicht gefunden")
    val hasKey = when { newKey.isNotEmpty() -> true; removeKey -> false; else -> hasProviderKey(slug) }
    // anonym bleibt, wer es war und keinen Key bekommt; eigene Endpunkte ohne Key sind anonym
    val anonymous = !hasKey && (old.anonymous || old.source == app.claudia.llm.CatalogProvider.SOURCE_USER)
    // eigener Endpunkt mit leerem Feld bzw. `*`: Modelle über /models (Key: neu eingegeben oder gespeichert); sonst leer = automatisch
    val ids = if (old.source == app.claudia.llm.CatalogProvider.SOURCE_USER || models.trim() == "*")
        (if (old.source == app.claudia.llm.CatalogProvider.SOURCE_USER) resolveEndpointModels(url, newKey.ifEmpty { if (removeKey) null else config["provider.$slug.key"] }, models)
         else emptyList())
    else splitModelIds(models)
    val p = catalog.updateProvider(slug, name, url, ids, anonymous)
    if (newKey.isNotEmpty()) storeProviderKey(slug, newKey) else if (removeKey) storeProviderKey(slug, "")
    fallback.forgetDead()
    history.add(HistoryEvent.Kind.SYSTEM, tr("Quelle „{0}“ geändert ({1}, Modelle: {2})", p.name, p.baseUrl,
        (p.models.take(5).joinToString { it.id } + (if (p.models.size > 5) tr(" … (+{0})", p.models.size - 5) else "")).ifEmpty { tr("automatisch") }))
    scope.launch { discoverModels() }
}

/** Rumpf von [Claudia.removeProviderEntry]. */
internal fun Claudia.removeProviderEntryImpl(slug: String) {
    val p = catalog.providers.value.firstOrNull { it.slug == slug } ?: return
    catalog.remove(slug)
    config["provider.$slug.key"] = null
    if (slug == "openrouter") config["openrouter_api_key"] = null
    val modelName = if (slug == "openrouter") app.claudia.llm.Provider.OPENROUTER.name else slug
    _models.value = _models.value.filter { !it.provider.name.equals(modelName, true) }
    _sessions.value.forEach { s -> if (s.model.value?.provider?.name.equals(modelName, true)) s.model.value = null }
    refreshExcluded()
    history.add(HistoryEvent.Kind.SYSTEM, tr("Quelle „{0}“ gelöscht", p.name))
    scope.launch { discoverModels() }
}

/** Rumpf von [Claudia.reloadProvidersFromGitHub]. */
internal suspend fun Claudia.reloadProvidersFromGitHubImpl(): app.claudia.llm.FreeCatalog.ReloadResult {
    val r = withContext(Dispatchers.IO) { runCatching { catalog.reloadDefaults(::hasProviderKey) }.getOrElse { app.claudia.llm.FreeCatalog.ReloadResult(false, error = it.message) } }
    history.add(HistoryEvent.Kind.SYSTEM, if (r.ok) tr("Quellen von GitHub nachgeladen: {0} neu, {1} aktualisiert, {2} eigene/bearbeitete behalten", r.added, r.updated, r.kept)
        else tr("Quellen nicht nachgeladen: {0}", tr(r.error ?: "unbekannter Fehler")))
    if (r.ok) discoverModels()
    return r
}
