package app.claudia.llm

import app.claudia.core.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/** Ein Modell aus dem Katalog („Best Free Models“ im README). */
data class CatalogModel(val id: String, val context: Int? = null, val rateLimit: String? = null, val anonymous: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("id", id).putOpt("context", context).putOpt("rate_limit", rateLimit).put("anonymous", anonymous)

    companion object {
        fun parse(o: JSONObject): CatalogModel? = o.optString("id").takeIf { it.isNotBlank() }?.let {
            CatalogModel(it, o.optInt("context", 0).takeIf { c -> c > 0 }, o.optString("rate_limit").takeIf { r -> r.isNotBlank() }, o.optBoolean("anonymous"))
        }
    }
}

/**
 * Ein Free-LLM-Anbieter (OpenAI-kompatibel). Herkunft: `catalog` (awesome-freellm-apis), `builtin` (CLAUDiA kennt ihn,
 * auch ohne Netz) oder `user` (eigener Endpunkt). Der Nutzer darf `providers.json` bearbeiten: `enabled=false`
 * deaktiviert, `edited=true` schützt einen Eintrag vor dem Überschreiben durch den Live-Katalog.
 */
data class CatalogProvider(
    val slug: String,
    val name: String,
    val baseUrl: String,
    val enabled: Boolean = true,
    /** Ohne Registrierung und ohne Key nutzbar. */
    val anonymous: Boolean = false,
    val keyEnv: List<String> = emptyList(),
    val apiKeyUrl: String? = null,
    val maxContext: Int? = null,
    val models: List<CatalogModel> = emptyList(),
    /** Spricht OpenAI Chat Completions (nur solche nutzt CLAUDiA). */
    val openAi: Boolean = true,
    val status: String? = null,
    val source: String = SOURCE_CATALOG,
    val edited: Boolean = false,
    /** Kostenpflichtig (z. B. OpenAI, Anthropic): Modelle nie als kostenloses Ausweichmodell. */
    val paid: Boolean = false,
    /** `/models` abfragen? false = nur die Modelle aus diesem Eintrag (Anbieter ohne kompatible Modellliste). */
    val listModels: Boolean = true,
    /** Selbst angepinnte Modell-IDs („Modell-ID hinzufügen“): erscheinen immer, auch wenn `/models` sie nicht nennt. */
    val pinned: List<String> = emptyList(),
    /** Zuletzt live per `/models` gelesene Modell-IDs (Cache; ersetzt jeweils die ganze Liste, veraltete fallen so weg). */
    val liveModels: List<String> = emptyList(),
    /** Zeitpunkt (ms) des letzten erfolgreichen Live-Abrufs, 0 = nie. */
    val liveAt: Long = 0,
) {
    /** Nutzbar: aktiv, OpenAI-kompatibel, HTTPS-URL ohne Platzhalter (z. B. `{account_id}`). */
    val usable: Boolean get() = enabled && openAi && '{' !in baseUrl && status?.equals("offline", true) != true &&
        (baseUrl.startsWith("https://") || (source == SOURCE_USER && LOCAL_URL.containsMatchIn(baseUrl)))

    fun toJson(): JSONObject = JSONObject().put("slug", slug).put("name", name).put("base_url", baseUrl).put("enabled", enabled)
        .put("anonymous", anonymous).put("key_env", JSONArray(keyEnv)).putOpt("api_key_url", apiKeyUrl).putOpt("max_context", maxContext)
        .put("models", JSONArray(models.map { it.toJson() })).put("openai_compatible", openAi).putOpt("status", status)
        .put("source", source).put("edited", edited).put("paid", paid).put("list_models", listModels).put("pinned", JSONArray(pinned))
        .put("live_models", JSONArray(liveModels)).put("live_at", liveAt)

    companion object {
        const val SOURCE_CATALOG = "catalog"
        const val SOURCE_BUILTIN = "builtin"
        const val SOURCE_USER = "user"

        fun parse(o: JSONObject): CatalogProvider? {
            val slug = FreeCatalog.slug(o.optString("slug").ifBlank { o.optString("name") }).takeIf { it.isNotEmpty() } ?: return null
            val models = o.optJSONArray("models")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(CatalogModel::parse) } }.orEmpty()
            val env = o.optJSONArray("key_env")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.matches(ENV_NAME) } }.orEmpty()
            return CatalogProvider(slug, o.optString("name").ifBlank { slug }, o.optString("base_url").trim().trimEnd('/'), o.optBoolean("enabled", true),
                o.optBoolean("anonymous"), env, o.optString("api_key_url").takeIf { it.isNotBlank() }, o.optInt("max_context", 0).takeIf { it > 0 },
                models, o.optBoolean("openai_compatible", true), o.optString("status").takeIf { it.isNotBlank() }, o.optString("source", SOURCE_CATALOG),
                o.optBoolean("edited"), o.optBoolean("paid"), o.optBoolean("list_models", true),
                o.optJSONArray("pinned")?.let { a -> (0 until a.length()).mapNotNull { FreeCatalog.modelId(a.optString(it)) } }.orEmpty().distinct(),
                o.optJSONArray("live_models")?.let { a -> (0 until a.length()).mapNotNull { FreeCatalog.modelId(a.optString(it)) } }.orEmpty().distinct(), o.optLong("live_at", 0))
        }

        private val ENV_NAME = Regex("[A-Z][A-Z0-9_]{1,63}")
        private val LOCAL_URL = Regex("^http://(127\\.0\\.0\\.1|localhost)(:\\d+)?(/|$)")
    }
}

/**
 * Anbieter-Katalog: lokale, bearbeitbare Kopie in `~/.config/claudia/providers.json` (0600). Beim ersten Start entsteht sie
 * aus der eingebetteten `providers.json` ([ProviderData.PACKAGED]); beim Katalog-Refresh holt CLAUDiA die aktuelle Fassung
 * von GitHub ([reloadDefaults]) und den Live-Katalog der freien Listen. Lokale Anpassungen (bearbeitet, selbst angelegt,
 * gelöscht, an/aus) bleiben dabei erhalten. Im Code selbst steht kein Online-Anbieter.
 */
class FreeCatalog(val file: File, private val http: Http, private val now: () -> Long = System::currentTimeMillis,
                  /** Editierbare Katalog-Quellen (`catalog_sources.txt` neben `providers.json`). */
                  val sources: CatalogSources = CatalogSources(File(file.parentFile ?: File("."), "catalog_sources.txt")),
                  /** Woher die Standard-Anbieter nachgeladen werden (null/leer = nie). */
                  private val updateUrl: () -> String? = { ProviderData.PACKAGED.updateUrl }) {
    /** Regeln zum Aufbereiten der Live-Kataloge (aus der lokalen bzw. nachgeladenen `providers.json`). */
    @Volatile var rules: ProviderData.Rules = ProviderData.PACKAGED.rules; private set
    /** Fest angezeigte Anbieter der Klon-Key-Verwaltung. */
    @Volatile var featured: List<String> = ProviderData.PACKAGED.featured; private set
    /** Vom Nutzer gelöschte Anbieter – kommen weder über die Standard-Liste noch über den Live-Katalog zurück. */
    @Volatile var removed: Set<String> = emptySet(); private set
    /** Herkunft der Standard-Anbieter: `packaged` oder die URL der zuletzt nachgeladenen Fassung. */
    @Volatile private var defaultsFrom: String = PACKAGED_MARK
    private val _providers = MutableStateFlow(load())
    val providers: StateFlow<List<CatalogProvider>> = _providers
    @Volatile var updatedAt: String? = null; private set
    @Volatile var source: String = "eingebaut"; private set

    init { if (!file.isFile) save() }      // erster Start: eingebettete Standard-Anbieter als lokale Kopie anlegen

    fun list(): List<CatalogProvider> = _providers.value

    private fun load(): List<CatalogProvider> {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return withLocalDefaults(emptyList())
        updatedAt = o.optString("catalog_updated_at").takeIf { it.isNotBlank() }
        source = o.optString("source").ifBlank { "providers.json" }
        o.optJSONObject("rules")?.let { rules = ProviderData.Rules.parse(it) }
        o.optJSONArray("featured")?.let { f -> featured = (0 until f.length()).map { f.optString(it) }.filter { it.isNotBlank() } }
        removed = o.optJSONArray("removed")?.let { r -> (0 until r.length()).map { r.optString(it) }.filter { it.isNotBlank() }.toSet() }.orEmpty()
        defaultsFrom = o.optString("defaults_from").ifBlank { PACKAGED_MARK }
        val a = o.optJSONArray("providers") ?: JSONArray()
        val list = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(CatalogProvider::parse) }
        // Stammen die Standard-Anbieter aus dem Paket, gilt nach einem App-Update die neue eingebettete Fassung (unbearbeitete Einträge)
        val synced = if (defaultsFrom != PACKAGED_MARK) list else list.map { p ->
            if (p.source == CatalogProvider.SOURCE_BUILTIN && !p.edited) ProviderData.PACKAGED.provider(p.slug)?.copy(enabled = p.enabled, pinned = p.pinned, liveModels = p.liveModels, liveAt = p.liveAt) ?: p else p
        }
        return withLocalDefaults(synced)
    }

    /** Eingebettete Standard-Anbieter ergänzen, die fehlen – außer vom Nutzer gelöschte. */
    private fun withLocalDefaults(list: List<CatalogProvider>): List<CatalogProvider> =
        list + ProviderData.PACKAGED.providers.filter { d -> d.slug !in removed && list.none { it.slug == d.slug } }

    /** Atomar speichern: temporäre Datei mit 0600 anlegen, schreiben, umbenennen. */
    @Synchronized fun save() {
        val o = JSONObject().put("_hinweis", HINT).put("catalog_sources", sources.file.path).putOpt("catalog_updated_at", updatedAt).put("source", source)
            .put("saved_ms", now()).put("defaults_from", defaultsFrom).put("rules", rules.toJson()).put("featured", JSONArray(featured))
            .put("removed", JSONArray(removed.sorted())).put("providers", JSONArray(_providers.value.map { it.toJson() }))
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile ?: File("."), file.name + ".tmp")
            tmp.delete()
            runCatching { Files.createFile(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))) }
                .onFailure { tmp.createNewFile() }
            tmp.writeText(o.toString(2))
            runCatching { Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE) }
                .onFailure { Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
            runCatching { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------")) }
        }
    }

    /** Ergebnis von „Quellen von GitHub nachladen“. */
    data class ReloadResult(val ok: Boolean, val added: Int = 0, val updated: Int = 0, val kept: Int = 0, val error: String? = null)

    /**
     * Aktuelle `providers.json` von [updateUrl] (GitHub) holen und einarbeiten: neue Standard-Anbieter kommen dazu,
     * unbearbeitete werden aktualisiert; bearbeitete, selbst angelegte und gelöschte bleiben, wie der Nutzer sie hat;
     * an/aus bleibt. Keys liegen nicht hier und sind nie betroffen. Hat ein Anbieter einen Key ([hasKey]), wird seine
     * Basis-URL nie auf einen anderen Host umgestellt (der Key ginge sonst an ein neues Ziel).
     */
    fun reloadDefaults(hasKey: (String) -> Boolean = { false }): ReloadResult {
        val url = updateUrl()?.trim()?.takeIf { it.startsWith("https://") } ?: return ReloadResult(false, error = "Keine Update-Adresse für providers.json")
        val body = http.get(url, timeoutMs = 8000)?.takeIf { it.status == 200 }?.body ?: return ReloadResult(false, error = "GitHub nicht erreichbar")
        val remote = ProviderData.parse(body) ?: return ReloadResult(false, error = "providers.json von GitHub ist ungültig")
        val (list, r) = mergeDefaults(_providers.value, remote.providers, removed, hasKey)
        _providers.value = list
        rules = remote.rules
        featured = remote.featured.ifEmpty { featured }
        defaultsFrom = url
        save()
        return r
    }

    /** Gelöschte Standard-Anbieter zurückholen (eingebettete Fassung); alles andere bleibt. */
    fun restoreDefaults(): Int {
        val back = removed.filter { s -> ProviderData.PACKAGED.provider(s) != null && _providers.value.none { it.slug == s } }
        removed = emptySet()
        _providers.value = withLocalDefaults(_providers.value)
        save()
        return back.size
    }

    /**
     * Live-Katalog holen und einarbeiten. true = Anbieterliste hat sich geändert. Netzfehler lassen den Cache unverändert.
     */
    fun refresh(hasKey: (String) -> Boolean = { false }): Boolean {
        // nur Anfang und Ende vergleichen: dazwischen setzt reloadDefaults die Einträge auf den Standard zurück und refreshLive
        // ergänzt sie wieder – das ist keine Änderung. Die separat gelesenen Modelllisten zählen nicht mit.
        fun state() = _providers.value.map { it.copy(liveModels = emptyList(), liveAt = 0) }.sortedBy { it.slug }
        val before = state()
        runCatching { reloadDefaults(hasKey) }                          // Standard-Anbieter von GitHub (still, falls offline)
        refreshLive()
        return state() != before
    }

    /** Nur die freien Live-Kataloge (catalog_sources.txt) einarbeiten. */
    private fun refreshLive() {
        val active = sources.enabled()
        val loaded = mutableListOf<String>()
        fun fetch(src: CatalogSources.Source): String? = (if (src.url.startsWith("file:")) runCatching { File(java.net.URI(src.url)).readText() }.getOrNull()
            else http.get(src.url, timeoutMs = 8000)?.takeIf { it.status == 200 }?.body)
        // Statusquellen: Anbieter aller erreichbaren Quellen zusammenführen (frühere Quelle gewinnt je Slug)
        var updated: String? = null
        val fromStatus = active.filter { it.type != CatalogSources.Type.README }.flatMap { src ->
            val body = fetch(src) ?: return@flatMap emptyList()
            val list = runCatching { if (src.type == CatalogSources.Type.DATA_JSON) parseDataJson(body, rules) else parseStatus(body, rules) }.getOrNull().orEmpty()
            if (list.isNotEmpty()) { loaded += src.label; updated = updated ?: runCatching { JSONObject(body).optString("catalog_updated_at") }.getOrNull()?.takeIf { it.isNotBlank() } }
            list
        }.distinctBy { it.slug }.takeIf { it.isNotEmpty() }
        val readmes = active.filter { it.type == CatalogSources.Type.README }.mapNotNull { src -> fetch(src)?.also { loaded += src.label } }
        val fromReadme = readmes.flatMap { runCatching { parseReadmeProviders(it, rules) + parseReadmeSections(it, rules) }.getOrNull().orEmpty() }.distinctBy { it.slug }.takeIf { it.isNotEmpty() }
        val base = fromStatus ?: fromReadme ?: return
        val models = readmes.map { runCatching { parseReadmeModels(it) }.getOrNull().orEmpty() }.fold(emptyMap<String, List<CatalogModel>>()) { a, m -> m + a }
        val fresh = base.map { p ->
            val ms = models[p.name].orEmpty()
            p.copy(models = ms.ifEmpty { p.models }, anonymous = p.anonymous || ms.any { it.anonymous })
        }
        _providers.value = merge(_providers.value, fresh, removed)
        updatedAt = updated ?: updatedAt
        source = loaded.distinct().joinToString(" + ")
        save()
    }

    private fun update(slug: String, f: (CatalogProvider) -> CatalogProvider) {
        _providers.value = _providers.value.map { if (it.slug == slug) f(it) else it }
        save()
    }

    fun setEnabled(slug: String, enabled: Boolean) = update(slug) { it.copy(enabled = enabled) }

    /** Eigener OpenAI-kompatibler Endpunkt (URL + Modell); der Key liegt in der Konfiguration, nicht hier. */
    fun addCustom(name: String, baseUrl: String, model: String, anonymous: Boolean): CatalogProvider = addCustom(name, baseUrl, listOf(model), anonymous)

    /** Eigener Endpunkt mit mehreren Modellen (z. B. von der Mutter übernommen); erstes Modell = Standard. */
    fun addCustom(name: String, baseUrl: String, models: List<String>, anonymous: Boolean): CatalogProvider {
        val (url, ids) = checkCustom(baseUrl, models)
        val slug = "custom-" + slug(name.ifBlank { java.net.URI(url).host ?: "endpunkt" })
        val p = CatalogProvider(slug, name.ifBlank { java.net.URI(url).host ?: slug }, url, anonymous = anonymous,
            models = ids.map { CatalogModel(it) }, source = CatalogProvider.SOURCE_USER, edited = true)
        removed = removed - slug
        _providers.value = _providers.value.filter { it.slug != slug } + p
        save()
        return p
    }

    /** URL bereinigen und prüfen (https oder lokal), Modell-IDs bereinigen (mind. eine). */
    private fun checkUrl(baseUrl: String): String {
        val url = cleanEndpointText(baseUrl).trimEnd('/').removeSuffix("/chat/completions")
        require(url.startsWith("https://") || url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) { "URL muss mit https:// beginnen (oder lokal sein)" }
        return url
    }

    private fun checkCustom(baseUrl: String, models: List<String>): Pair<String, List<String>> {
        val url = checkUrl(baseUrl)
        val ids = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(ids.isNotEmpty()) { "Modell fehlt" }
        return url to ids
    }

    /**
     * Beliebige Quelle ändern (Name, Basis-URL, Modelle, anonym). Der Slug bleibt – Key (`provider.<slug>.key`),
     * gespeichertes Modell und Ausschlüsse gelten weiter; `edited` schützt die Änderung vor Live-Katalog und GitHub-Update.
     * Modelle sind optional (leer = über `/models` erkennen); nur eigene Endpunkte brauchen mindestens eines.
     */
    fun updateProvider(slug: String, name: String, baseUrl: String, models: List<String>, anonymous: Boolean): CatalogProvider {
        val old = _providers.value.firstOrNull { it.slug == slug } ?: throw IllegalArgumentException("Quelle nicht gefunden")
        val url = checkUrl(baseUrl)
        val ids = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(ids.isNotEmpty() || old.source != CatalogProvider.SOURCE_USER) { "Modell fehlt" }
        val p = old.copy(name = name.trim().ifBlank { old.name }, baseUrl = url, anonymous = anonymous,
            models = ids.map { id -> old.models.firstOrNull { it.id == id } ?: CatalogModel(id) }, edited = true)
        update(slug) { p }
        return p
    }

    /** Angepinnte Modell-IDs einer Quelle setzen – ändert sonst nichts (keine „bearbeitet“-Markierung, GitHub-Updates gelten weiter). */
    fun setPinned(slug: String, ids: List<String>): CatalogProvider? {
        if (_providers.value.none { it.slug == slug }) return null
        update(slug) { it.copy(pinned = ids.mapNotNull(::modelId).distinct()) }
        return _providers.value.firstOrNull { it.slug == slug }
    }

    /**
     * Live gelesene Modell-IDs eines Anbieters zwischenspeichern (`providers.json`). Die Liste ersetzt die alte vollständig –
     * abgeschaltete Modelle verschwinden damit; mit [ids] leer wird der Cache geleert. Ändert nichts sonst (kein „bearbeitet“).
     */
    fun setLive(slug: String, ids: List<String>) {
        val p = _providers.value.firstOrNull { it.slug == slug } ?: return
        val clean = ids.mapNotNull(::modelId).distinct()
        if (p.liveModels == clean) return
        update(slug) { it.copy(liveModels = clean, liveAt = if (clean.isEmpty()) 0 else now()) }
    }

    /** Frühere Bezeichnung für eigene Endpunkte. */
    fun updateCustom(slug: String, name: String, baseUrl: String, models: List<String>, anonymous: Boolean): CatalogProvider =
        updateProvider(slug, name, baseUrl, models, anonymous)

    /** Quelle mit genau diesem Slug anlegen (z. B. vom Klon übernommen, den er nicht kennt) – als eigener Eintrag. */
    fun addProvider(slug: String, name: String, baseUrl: String, models: List<String>, anonymous: Boolean): CatalogProvider {
        val s = slug(slug).takeIf { it.isNotEmpty() } ?: throw IllegalArgumentException("Slug fehlt")
        val (url, ids) = checkCustom(baseUrl, models)
        val p = CatalogProvider(s, name.ifBlank { s }, url, anonymous = anonymous, models = ids.map { CatalogModel(it) },
            source = CatalogProvider.SOURCE_USER, edited = true)
        removed = removed - s
        _providers.value = _providers.value.filter { it.slug != s } + p
        save()
        return p
    }

    /** Quelle dauerhaft löschen – jede, auch Standard- und Katalog-Anbieter (bleiben gelöscht, bis „wiederherstellen“). */
    fun remove(slug: String) {
        val p = _providers.value.firstOrNull { it.slug == slug } ?: return
        _providers.value = _providers.value.filter { it.slug != slug }
        // nur Standard-/Katalog-Quellen merken (sonst kämen sie über providers.json bzw. den Live-Katalog zurück)
        if (p.source != CatalogProvider.SOURCE_USER) removed = removed + slug
        save()
    }

    companion object {
        val STATUS_URL get() = CatalogSources.STATUS_URL
        val README_URL get() = CatalogSources.README_URL
        /** Herkunftsmarke der eingebetteten Standard-Anbieter. */
        private const val PACKAGED_MARK = "packaged"
        const val HINT = "Free-LLM-Anbieter für CLAUDiA (aus awesome-freellm-apis, beim Start aktualisiert). Bearbeitbar: \"enabled\": false " +
            "deaktiviert einen Anbieter, \"edited\": true schützt einen Eintrag vor dem Überschreiben, eigene Endpunkte mit \"source\": \"user\". " +
            "Keys gehören nicht hierher, sondern in Umgebungsvariablen (key_env) oder config.properties (provider.<slug>.key)."

        private val MODEL_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._:/@+-]{0,199}$")

        /** Bereinigte Modell-ID (`OPENROUTER:`-/`slug:`-Präfix aus dem Modell-Schlüssel nur bei OpenRouter entfernt) oder null. */
        fun modelId(input: String): String? = input.trim().removePrefix("OPENROUTER:").trim().takeIf { MODEL_ID.matches(it) }

        /** „a, b\nc“ → Modell-IDs; ungültige fallen weg. */
        fun modelIds(text: String): List<String> = text.split(',', '\n', ';').mapNotNull { modelId(it) }.distinct()

        fun slug(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

        /** Hugging Face Inference Providers: Slug (Kennung; URL und Modelle stehen in `providers.json`). */
        const val HF_SLUG = "hugging-face"
        private val P get() = ProviderData.PACKAGED
        val HF_URL: String get() = P.provider(HF_SLUG)?.baseUrl.orEmpty()
        /** Standard-Auswahl von Hugging Face (aus `providers.json`). */
        val HF_MODELS: List<CatalogModel> get() = P.provider(HF_SLUG)?.models.orEmpty()
        /** Bekannte Umgebungsvariablen je Anbieter (zusätzlich immer `<SLUG>_API_KEY`) – aus `providers.json`. */
        val KEY_ENV: Map<String, List<String>> get() = P.rules.keyEnv
        /** Für OpenAI Chat Completions abweichende Basis-URLs – aus `providers.json`. */
        val OPENAI_URL: Map<String, String> get() = P.rules.openAiUrl
        /** Ohne Anmeldung nutzbar – aus `providers.json`. */
        val ANONYMOUS: Set<String> get() = P.rules.anonymous

        /** Beschreibung deutet auf Nutzung ohne Key hin (z. B. „no API key required“, „answer with no key“). */
        private val NO_KEY = Regex("""(?i)\bno (api )?key\b|without (an? )?(api )?key|keyless|no account needed""")

        /** Erste Modell-ID in Backticks; reine Anzeigenamen („Command A+“) sind keine API-IDs und fallen weg. */
        private fun codeId(cell: String): String? = Regex("`([^`]+)`").find(cell)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

        /**
         * `data.json` von mnfst/awesome-free-llm-apis: `providers[]` mit `name`, `baseUrl`, `url` (Key-Seite), `description`
         * und `models[]` (`id`, `context`, `rateLimit`).
         */
        fun parseDataJson(json: String, rules: ProviderData.Rules = P.rules): List<CatalogProvider> {
            val a = JSONObject(json).getJSONArray("providers")
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
                val name = o.optString("name").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val url = o.optString("baseUrl").ifBlank { o.optString("base_url") }.trim().trimEnd('/')
                val anon = NO_KEY.containsMatchIn(o.optString("description"))
                val ms = o.optJSONArray("models")?.let { m -> (0 until m.length()).mapNotNull { m.optJSONObject(it) } }.orEmpty().mapNotNull { mo ->
                    val id = mo.optString("id").trim().takeIf { it.isNotEmpty() && ' ' !in it } ?: return@mapNotNull null
                    CatalogModel(id, parseContext(mo.optString("context")), mo.optString("rateLimit").takeIf { it.isNotBlank() && it != "—" }, anon)
                }
                normalize(CatalogProvider(slug(name), name, url, anonymous = anon, apiKeyUrl = o.optString("url").takeIf { it.startsWith("https://") },
                    maxContext = ms.mapNotNull { it.context }.maxOrNull(), models = ms, openAi = url.isNotEmpty()), rules)
            }
        }

        /**
         * README im Abschnitt-Format (mnfst/awesome-free-llm-apis): `### [Anbieter](key-url)`, Beschreibung,
         * `Base URL: `…`` bzw. `OpenAI-compatible base URL: `…`` (hat Vorrang vor „Native API base URL“) und eine
         * Tabelle „Model Name | Context | Max Output | Modality | Rate Limit“.
         */
        fun parseReadmeSections(md: String, rules: ProviderData.Rules = P.rules): List<CatalogProvider> {
            val lines = md.lines()
            val starts = lines.indices.filter { lines[it].startsWith("### ") }
            return starts.mapIndexedNotNull { _, s ->
                val end = (lines.subList(s + 1, lines.size).indexOfFirst { it.startsWith("## ") || it.startsWith("### ") }.takeIf { it >= 0 }?.plus(s + 1)) ?: lines.size
                val body = lines.subList(s + 1, end)
                val head = lines[s].removePrefix("### ").trim()
                val link = Regex("""^\[([^\]]+)\]\(([^)]+)\)""").find(head)
                val name = (link?.groupValues?.get(1) ?: head.replace(Regex("""[^\p{L}\p{N} ()._+-]"""), "")).trim().takeIf { it.isNotEmpty() } ?: return@mapIndexedNotNull null
                fun url(prefix: Regex) = body.firstOrNull { prefix.containsMatchIn(it) }?.let { Regex("`([^`]+)`").find(it)?.groupValues?.get(1) }?.trim()?.trimEnd('/')
                val base = url(Regex("""(?i)^OpenAI-compatible base URL:""")) ?: url(Regex("""(?i)^Base URL:""")) ?: return@mapIndexedNotNull null
                val text = body.takeWhile { !it.trimStart().startsWith("|") }.joinToString(" ")
                val anon = NO_KEY.containsMatchIn(text)
                val tableStart = body.indexOfFirst { it.trimStart().startsWith("|") && cells(it).firstOrNull()?.equals("Model Name", true) == true }
                val ms = if (tableStart < 0) emptyList() else body.drop(tableStart + 2).takeWhile { it.trimStart().startsWith("|") }.map(::cells).mapNotNull { c ->
                    val id = codeId(c.getOrNull(0).orEmpty()) ?: return@mapNotNull null
                    CatalogModel(id, c.getOrNull(1)?.let(::parseContext), c.getOrNull(4)?.takeIf { it.isNotBlank() && it != "—" }, anon)
                }
                normalize(CatalogProvider(slug(name), name, base, anonymous = anon, apiKeyUrl = link?.groupValues?.get(2)?.takeIf { it.startsWith("https://") },
                    maxContext = ms.mapNotNull { it.context }.maxOrNull(), models = ms, openAi = true), rules)
            }
        }

        fun envFor(slug: String, rules: ProviderData.Rules = P.rules): List<String> =
            (rules.keyEnv[slug].orEmpty() + (slug.uppercase().replace('-', '_') + "_API_KEY")).distinct()

        /** Eingebettete Standard-Anbieter (`providers.json` im Paket) – wirken auch ohne Netz und ohne Cache. */
        val DEFAULTS: List<CatalogProvider> get() = P.providers.map { it.copy(keyEnv = (it.keyEnv + envFor(it.slug)).distinct()) }

        /** Eingebaute Anbieter ergänzen, die (noch) fehlen – außer [removed]. */
        fun withDefaults(list: List<CatalogProvider>, removed: Set<String> = emptySet()): List<CatalogProvider> =
            list + DEFAULTS.filter { d -> d.slug !in removed && list.none { it.slug == d.slug } }

        /** Katalog-Eintrag aufbereiten (nach den [rules] aus `providers.json`): Aliase, OpenAI-URL, Key-Variablen, anonym, kuratierte Modelle. */
        private fun normalize(raw: CatalogProvider, rules: ProviderData.Rules = P.rules): CatalogProvider {
            val target = rules.aliases.entries.firstOrNull { raw.slug in it.value }?.key
            val p = if (target != null) raw.copy(slug = target, name = P.provider(target)?.name ?: raw.name) else raw
            val curated = if (p.slug in rules.curatedModelsFirst) P.provider(p.slug)?.models.orEmpty() else emptyList()
            return p.copy(
                baseUrl = rules.openAiUrl[p.slug] ?: p.baseUrl,
                keyEnv = (p.keyEnv + envFor(p.slug, rules)).distinct(),
                anonymous = p.anonymous || p.slug in rules.anonymous,
                models = if (curated.isNotEmpty()) (curated + p.models).distinctBy { it.id.lowercase() } else p.models)
        }

        /**
         * Nachgeladene Standard-Anbieter einarbeiten: neue dazu, unbearbeitete Standard-Einträge aktualisieren (an/aus bleibt),
         * bearbeitete/eigene behalten, gelöschte auslassen. Mit Key: nie auf einen anderen Host umstellen.
         */
        fun mergeDefaults(current: List<CatalogProvider>, remote: List<CatalogProvider>, removed: Set<String>,
                          hasKey: (String) -> Boolean = { false }): Pair<List<CatalogProvider>, ReloadResult> {
            var added = 0; var updated = 0; var kept = 0
            fun host(u: String) = runCatching { java.net.URI(u).host?.lowercase() }.getOrNull()
            val cur = current.associateBy { it.slug }
            val fresh = remote.filter { it.slug !in removed }.map { r ->
                val c = cur[r.slug]
                when {
                    c == null -> { added++; r }
                    c.edited || c.source == CatalogProvider.SOURCE_USER -> { kept++; c }
                    hasKey(r.slug) && host(c.baseUrl) != host(r.baseUrl) -> { kept++; c }
                    else -> r.copy(enabled = c.enabled, pinned = c.pinned, liveModels = c.liveModels, liveAt = c.liveAt).also { if (it != c) updated++ }
                }
            }
            val rest = current.filter { c -> fresh.none { it.slug == c.slug } }
            return (fresh + rest) to ReloadResult(true, added, updated, kept)
        }

        /** `status.json` → Anbieter (OpenAI-kompatibel markiert; Anbieter ohne URL bleiben drin, sind aber nicht nutzbar). */
        fun parseStatus(json: String, rules: ProviderData.Rules = P.rules): List<CatalogProvider> {
            val a = JSONObject(json).getJSONArray("providers")
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
                val name = o.optString("provider").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val protocols = o.optJSONArray("verified_protocols")?.let { p -> (0 until p.length()).map { p.optString(it) } }.orEmpty()
                val openAi = protocols.any { it.contains("OpenAI", true) } && protocols.none { it.contains("not OpenAI-compatible", true) || it.contains("No public API", true) }
                normalize(CatalogProvider(slug(o.optString("slug").ifBlank { name }), name, o.optString("base_url").trim().trimEnd('/'),
                    apiKeyUrl = o.optString("api_key_url").takeIf { it.startsWith("https://") }, maxContext = o.optInt("max_context", 0).takeIf { it > 0 },
                    openAi = openAi, status = o.optString("status").takeIf { it.isNotBlank() }), rules)
            }
        }

        /** Zellen einer Markdown-Tabellenzeile; HTML-Links auf ihren Text reduziert. */
        private fun cells(line: String): List<String> = line.trim().removePrefix("|").removeSuffix("|").split("|")
            .map { it.replace(Regex("<[^>]+>"), "").trim() }

        private fun tableRows(md: String, header: (List<String>) -> Boolean): List<List<String>> {
            val lines = md.lines()
            val start = lines.indexOfFirst { it.trimStart().startsWith("|") && header(cells(it)) }.takeIf { it >= 0 } ?: return emptyList()
            return lines.drop(start + 2).takeWhile { it.trimStart().startsWith("|") }.map(::cells)
        }

        /** Kontextangabe des Katalogs, dezimal gemeint: `262K` → 262 000, `1M` → 1 000 000. */
        fun parseContext(s: String): Int? {
            val m = Regex("""(?i)^\s*([\d.]+)\s*([KM])?\s*$""").find(s) ?: return null
            val n = m.groupValues[1].toDoubleOrNull() ?: return null
            val v = when (m.groupValues[2].uppercase()) { "K" -> n * 1000; "M" -> n * 1_000_000; else -> n }
            return v.toInt().takeIf { it > 0 }
        }

        /** README „Best Free Models by Provider“ → Anbietername → Modelle (leere Anbieterzelle = wie Zeile davor). */
        fun parseReadmeModels(md: String): Map<String, List<CatalogModel>> {
            val out = LinkedHashMap<String, MutableList<CatalogModel>>()
            var provider = ""
            for (c in tableRows(md) { it.size >= 3 && it[0] == "Provider" && it.any { h -> h.equals("Model ID", true) } }) {
                if (c.size < 3) continue
                if (c[0].isNotBlank()) provider = c[0]
                val id = Regex("`([^`]+)`").find(c[2])?.groupValues?.get(1)?.trim() ?: c[2].trim()
                if (provider.isEmpty() || id.isEmpty() || id == "-") continue
                val rate = c.getOrNull(4)?.takeIf { it.isNotBlank() && it != "-" }
                out.getOrPut(provider) { mutableListOf() } += CatalogModel(id, c.getOrNull(3)?.let(::parseContext), rate, rate?.contains("anonymous", true) == true)
            }
            return out
        }

        /** Fallback ohne `status.json`: README „Quick Reference — Base URLs & API Keys“. */
        fun parseReadmeProviders(md: String, rules: ProviderData.Rules = P.rules): List<CatalogProvider> =
            tableRows(md) { it.size >= 3 && it[0] == "Provider" && it.getOrNull(1)?.startsWith("Base URL", true) == true }.mapNotNull { c ->
                val name = c[0].takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val url = Regex("`([^`]+)`").find(c[1])?.groupValues?.get(1)?.trimEnd('/') ?: ""
                normalize(CatalogProvider(slug(name), name, url, openAi = url.isNotEmpty()), rules)
            }

        /**
         * Live-Katalog mit dem bisherigen Stand zusammenführen: Einträge des Nutzers (`source=user`) und bearbeitete
         * (`edited=true`) bleiben unverändert; `enabled` bleibt immer, wie der Nutzer es gesetzt hat; eingebaute Anbieter,
         * die im Katalog fehlen, bleiben erhalten; Katalog-Einträge, die nicht mehr im Katalog stehen, fallen weg.
         */
        fun merge(current: List<CatalogProvider>, fresh: List<CatalogProvider>, removed: Set<String> = emptySet()): List<CatalogProvider> {
            val cur = current.associateBy { it.slug }
            val merged = fresh.filter { it.slug !in removed }.map { f ->
                val c = cur[f.slug]
                when {
                    c == null -> f
                    c.edited || c.source == CatalogProvider.SOURCE_USER -> c
                    // Kosten- und Modelllisten-Kennzeichen aus providers.json bleiben erhalten (die Live-Listen kennen sie nicht)
                    else -> f.copy(enabled = c.enabled, keyEnv = (f.keyEnv + c.keyEnv).distinct(), models = f.models.ifEmpty { c.models },
                        anonymous = f.anonymous || (c.anonymous && c.source == CatalogProvider.SOURCE_BUILTIN),
                        paid = c.paid || f.paid, listModels = c.listModels && f.listModels, pinned = c.pinned, liveModels = c.liveModels, liveAt = c.liveAt)
                }
            }
            val kept = current.filter { c -> fresh.none { it.slug == c.slug } && (c.source != CatalogProvider.SOURCE_CATALOG || c.edited) }
            return withDefaults(merged + kept, removed)
        }
    }
}
