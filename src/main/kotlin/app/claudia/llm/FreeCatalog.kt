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
) {
    /** Nutzbar: aktiv, OpenAI-kompatibel, HTTPS-URL ohne Platzhalter (z. B. `{account_id}`). */
    val usable: Boolean get() = enabled && openAi && '{' !in baseUrl && status?.equals("offline", true) != true &&
        (baseUrl.startsWith("https://") || (source == SOURCE_USER && LOCAL_URL.containsMatchIn(baseUrl)))

    fun toJson(): JSONObject = JSONObject().put("slug", slug).put("name", name).put("base_url", baseUrl).put("enabled", enabled)
        .put("anonymous", anonymous).put("key_env", JSONArray(keyEnv)).putOpt("api_key_url", apiKeyUrl).putOpt("max_context", maxContext)
        .put("models", JSONArray(models.map { it.toJson() })).put("openai_compatible", openAi).putOpt("status", status)
        .put("source", source).put("edited", edited)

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
                o.optBoolean("edited"))
        }

        private val ENV_NAME = Regex("[A-Z][A-Z0-9_]{1,63}")
        private val LOCAL_URL = Regex("^http://(127\\.0\\.0\\.1|localhost)(:\\d+)?(/|$)")
    }
}

/**
 * Dynamischer Free-LLM-Katalog: lokale, bearbeitbare Kopie in `~/.config/claudia/providers.json`; beim Start wird im
 * Hintergrund der Live-Katalog von awesome-freellm-apis geladen (`status.json`, Fallback `README.md`) und mit den
 * Einträgen des Nutzers zusammengeführt. Ohne Netz und ohne Cache gelten die eingebauten [DEFAULTS].
 */
class FreeCatalog(val file: File, private val http: Http, private val now: () -> Long = System::currentTimeMillis,
                  /** Editierbare Katalog-Quellen (`catalog_sources.txt` neben `providers.json`). */
                  val sources: CatalogSources = CatalogSources(File(file.parentFile ?: File("."), "catalog_sources.txt"))) {
    private val _providers = MutableStateFlow(load())
    val providers: StateFlow<List<CatalogProvider>> = _providers
    @Volatile var updatedAt: String? = null; private set
    @Volatile var source: String = "eingebaut"; private set

    fun list(): List<CatalogProvider> = _providers.value

    private fun load(): List<CatalogProvider> {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return withDefaults(emptyList())
        updatedAt = o.optString("catalog_updated_at").takeIf { it.isNotBlank() }
        source = o.optString("source").ifBlank { "providers.json" }
        val a = o.optJSONArray("providers") ?: JSONArray()
        return withDefaults((0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(CatalogProvider::parse) })
    }

    @Synchronized fun save() {
        val o = JSONObject().put("_hinweis", HINT).put("catalog_sources", sources.file.path).putOpt("catalog_updated_at", updatedAt).put("source", source)
            .put("saved_ms", now()).put("providers", JSONArray(_providers.value.map { it.toJson() }))
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(o.toString(2))
            runCatching { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------")) }
        }
    }

    /**
     * Live-Katalog holen und einarbeiten. true = Anbieterliste hat sich geändert. Netzfehler lassen den Cache unverändert.
     */
    fun refresh(): Boolean {
        val active = sources.enabled()
        val loaded = mutableListOf<String>()
        fun fetch(src: CatalogSources.Source): String? = (if (src.url.startsWith("file:")) runCatching { File(java.net.URI(src.url)).readText() }.getOrNull()
            else http.get(src.url, timeoutMs = 8000)?.takeIf { it.status == 200 }?.body)
        // Statusquellen: Anbieter aller erreichbaren Quellen zusammenführen (frühere Quelle gewinnt je Slug)
        var updated: String? = null
        val fromStatus = active.filter { it.type != CatalogSources.Type.README }.flatMap { src ->
            val body = fetch(src) ?: return@flatMap emptyList()
            val list = runCatching { if (src.type == CatalogSources.Type.DATA_JSON) parseDataJson(body) else parseStatus(body) }.getOrNull().orEmpty()
            if (list.isNotEmpty()) { loaded += src.label; updated = updated ?: runCatching { JSONObject(body).optString("catalog_updated_at") }.getOrNull()?.takeIf { it.isNotBlank() } }
            list
        }.distinctBy { it.slug }.takeIf { it.isNotEmpty() }
        val readmes = active.filter { it.type == CatalogSources.Type.README }.mapNotNull { src -> fetch(src)?.also { loaded += src.label } }
        val fromReadme = readmes.flatMap { runCatching { parseReadmeProviders(it) + parseReadmeSections(it) }.getOrNull().orEmpty() }.distinctBy { it.slug }.takeIf { it.isNotEmpty() }
        val base = fromStatus ?: fromReadme ?: return false
        val models = readmes.map { runCatching { parseReadmeModels(it) }.getOrNull().orEmpty() }.fold(emptyMap<String, List<CatalogModel>>()) { a, m -> m + a }
        val fresh = base.map { p ->
            val ms = models[p.name].orEmpty()
            p.copy(models = ms.ifEmpty { p.models }, anonymous = p.anonymous || ms.any { it.anonymous })
        }
        val before = _providers.value
        _providers.value = merge(before, fresh)
        updatedAt = updated ?: updatedAt
        source = loaded.distinct().joinToString(" + ")
        save()
        return _providers.value != before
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
        _providers.value = _providers.value.filter { it.slug != slug } + p
        save()
        return p
    }

    /** URL bereinigen und prüfen (https oder lokal), Modell-IDs bereinigen (mind. eine). */
    private fun checkCustom(baseUrl: String, models: List<String>): Pair<String, List<String>> {
        val url = baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
        require(url.startsWith("https://") || url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) { "URL muss mit https:// beginnen (oder lokal sein)" }
        val ids = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        require(ids.isNotEmpty()) { "Modell fehlt" }
        return url to ids
    }

    /**
     * Eigenen Endpunkt ändern (Name, URL, Modelle, anonym). Der Slug bleibt – Key (`provider.<slug>.key`), gespeichertes
     * Modell und Ausschlüsse gelten weiter. Nur für eigene Endpunkte (`source: user`).
     */
    fun updateCustom(slug: String, name: String, baseUrl: String, models: List<String>, anonymous: Boolean): CatalogProvider {
        val old = _providers.value.firstOrNull { it.slug == slug && it.source == CatalogProvider.SOURCE_USER }
            ?: throw IllegalArgumentException("Eigener Endpunkt nicht gefunden")
        val (url, ids) = checkCustom(baseUrl, models)
        val p = old.copy(name = name.trim().ifBlank { java.net.URI(url).host ?: slug }, baseUrl = url, anonymous = anonymous,
            models = ids.map { id -> old.models.firstOrNull { it.id == id } ?: CatalogModel(id) }, edited = true)
        update(slug) { p }
        return p
    }

    fun remove(slug: String) { _providers.value = _providers.value.filter { it.slug != slug || it.source != CatalogProvider.SOURCE_USER }; save() }

    companion object {
        const val STATUS_URL = CatalogSources.STATUS_URL
        const val README_URL = CatalogSources.README_URL
        const val HINT = "Free-LLM-Anbieter für CLAUDiA (aus awesome-freellm-apis, beim Start aktualisiert). Bearbeitbar: \"enabled\": false " +
            "deaktiviert einen Anbieter, \"edited\": true schützt einen Eintrag vor dem Überschreiben, eigene Endpunkte mit \"source\": \"user\". " +
            "Keys gehören nicht hierher, sondern in Umgebungsvariablen (key_env) oder config.properties (provider.<slug>.key)."

        fun slug(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

        /** Hugging Face Inference Providers: OpenAI-kompatibler Router (Token `hf_…`). */
        const val HF_SLUG = "hugging-face"
        const val HF_URL = "https://router.huggingface.co/v1"
        /** Andere Schreibweisen desselben Anbieters im Live-Katalog → ein Eintrag „Hugging Face“. */
        private val HF_ALIASES = setOf("huggingface", "hugging-face-inference", "hugging-face-inference-providers", "huggingface-inference-providers",
            "hugging-face-inference-api", "huggingface-inference-api")
        /** Starke Open-Weights-Modelle (Standard-Auswahl, stehen in der Liste oben). */
        val HF_MODELS = listOf(CatalogModel("Qwen/Qwen2.5-Coder-32B-Instruct", 32_768), CatalogModel("meta-llama/Llama-3.3-70B-Instruct", 131_072),
            CatalogModel("Qwen/Qwen3-Coder-480B-A35B-Instruct", 262_144), CatalogModel("deepseek-ai/DeepSeek-V3-0324", 163_840))

        /** Bekannte Umgebungsvariablen je Anbieter (zusätzlich immer `<SLUG>_API_KEY`). */
        val KEY_ENV = mapOf(
            "openrouter" to listOf("OPENROUTER_API_KEY"), "groq" to listOf("GROQ_API_KEY"), "google-gemini" to listOf("GEMINI_API_KEY", "GOOGLE_API_KEY"),
            "mistral-ai" to listOf("MISTRAL_API_KEY"), "nvidia-nim" to listOf("NVIDIA_API_KEY", "NVIDIA_NIM_API_KEY"), "cerebras" to listOf("CEREBRAS_API_KEY"),
            "cohere" to listOf("COHERE_API_KEY", "CO_API_KEY"), "z-ai-zhipu-ai" to listOf("ZAI_API_KEY", "ZHIPUAI_API_KEY", "GLM_API_KEY"),
            "llm7-io" to listOf("LLM7_API_KEY"), "ovhcloud-ai-endpoints" to listOf("OVH_AI_ENDPOINTS_ACCESS_TOKEN"), "grok-xai" to listOf("XAI_API_KEY"),
            "modelscope" to listOf("MODELSCOPE_API_KEY"), "siliconflow" to listOf("SILICONFLOW_API_KEY"), "chutes-ai" to listOf("CHUTES_API_KEY"),
            "ollama-cloud" to listOf("OLLAMA_API_KEY"), "opencode" to listOf("OPENCODE_API_KEY"), "kilo-code" to listOf("KILO_API_KEY", "KILOCODE_API_KEY"),
            "github-models" to listOf("GITHUB_TOKEN"),
            HF_SLUG to listOf("HF_TOKEN", "HUGGING_FACE_HUB_TOKEN", "HUGGINGFACE_API_KEY", "HF_API_KEY"),
        )


        /** Für OpenAI Chat Completions abweichende Basis-URLs (der Katalog nennt teils die native API). */
        val OPENAI_URL = mapOf(
            "google-gemini" to "https://generativelanguage.googleapis.com/v1beta/openai",
            "cohere" to "https://api.cohere.ai/compatibility/v1",
            HF_SLUG to HF_URL,
        )

        /** Ohne Anmeldung nutzbar (geprüft; zusätzlich alles, wozu der Katalog „anonymous“ angibt). */
        val ANONYMOUS = setOf("ovhcloud-ai-endpoints", "llm7-io", "kilo-code")

        /** Beschreibung deutet auf Nutzung ohne Key hin (z. B. „no API key required“, „answer with no key“). */
        private val NO_KEY = Regex("""(?i)\bno (api )?key\b|without (an? )?(api )?key|keyless|no account needed""")

        /** Erste Modell-ID in Backticks; reine Anzeigenamen („Command A+“) sind keine API-IDs und fallen weg. */
        private fun codeId(cell: String): String? = Regex("`([^`]+)`").find(cell)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

        /**
         * `data.json` von mnfst/awesome-free-llm-apis: `providers[]` mit `name`, `baseUrl`, `url` (Key-Seite), `description`
         * und `models[]` (`id`, `context`, `rateLimit`).
         */
        fun parseDataJson(json: String): List<CatalogProvider> {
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
                    maxContext = ms.mapNotNull { it.context }.maxOrNull(), models = ms, openAi = url.isNotEmpty()))
            }
        }

        /**
         * README im Abschnitt-Format (mnfst/awesome-free-llm-apis): `### [Anbieter](key-url)`, Beschreibung,
         * `Base URL: `…`` bzw. `OpenAI-compatible base URL: `…`` (hat Vorrang vor „Native API base URL“) und eine
         * Tabelle „Model Name | Context | Max Output | Modality | Rate Limit“.
         */
        fun parseReadmeSections(md: String): List<CatalogProvider> {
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
                    maxContext = ms.mapNotNull { it.context }.maxOrNull(), models = ms, openAi = true))
            }
        }

        fun envFor(slug: String): List<String> = (KEY_ENV[slug].orEmpty() + (slug.uppercase().replace('-', '_') + "_API_KEY")).distinct()

        private fun p(slug: String, name: String, url: String, anonymous: Boolean = false, models: List<CatalogModel> = emptyList(), keyUrl: String? = null) =
            CatalogProvider(slug, name, url, anonymous = anonymous, keyEnv = envFor(slug), apiKeyUrl = keyUrl, models = models, source = CatalogProvider.SOURCE_BUILTIN)

        /** Eingebaute Grundausstattung – wirkt auch ohne Netz und ohne Cache; der Live-Katalog ergänzt bzw. ersetzt sie. */
        val DEFAULTS: List<CatalogProvider> = listOf(
            p("ovhcloud-ai-endpoints", "OVHcloud AI Endpoints", "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1", anonymous = true,
                models = listOf("qwen3.8-27b", "qwen3.6-27b", "qwen3.5-9b").map { CatalogModel(it, 262_000, "2 RPM (anonymous)", anonymous = true) }),
            p("llm7-io", "LLM7.io", "https://api.llm7.io/v1", anonymous = true, keyUrl = "https://token.llm7.io"),
            p("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", keyUrl = "https://openrouter.ai/settings/keys"),
            p("groq", "Groq", "https://api.groq.com/openai/v1", keyUrl = "https://console.groq.com/keys"),
            p("google-gemini", "Google Gemini", OPENAI_URL.getValue("google-gemini"), keyUrl = "https://aistudio.google.com/app/apikey"),
            p("mistral-ai", "Mistral AI", "https://api.mistral.ai/v1", keyUrl = "https://console.mistral.ai/api-keys"),
            p("nvidia-nim", "NVIDIA NIM", "https://integrate.api.nvidia.com/v1", keyUrl = "https://build.nvidia.com/settings/api-keys"),
            p("cerebras", "Cerebras", "https://api.cerebras.ai/v1", keyUrl = "https://cloud.cerebras.ai"),
            p("cohere", "Cohere", OPENAI_URL.getValue("cohere"), keyUrl = "https://dashboard.cohere.com/api-keys"),
            p("z-ai-zhipu-ai", "Z AI (Zhipu AI)", "https://open.bigmodel.cn/api/paas/v4", keyUrl = "https://open.bigmodel.cn/usercenter/apikeys"),
            p(HF_SLUG, "Hugging Face", HF_URL, keyUrl = "https://huggingface.co/settings/tokens", models = HF_MODELS),
        )

        /** Eingebaute Anbieter ergänzen, die (noch) fehlen. */
        fun withDefaults(list: List<CatalogProvider>): List<CatalogProvider> = list + DEFAULTS.filter { d -> list.none { it.slug == d.slug } }

        /** Katalog-Eintrag aufbereiten: URL für OpenAI-Chat, Key-Variablen, anonym-Kennzeichen. */
        private fun normalize(raw: CatalogProvider): CatalogProvider {
            val p = if (raw.slug in HF_ALIASES) raw.copy(slug = HF_SLUG, name = "Hugging Face") else raw
            return p.copy(
                baseUrl = OPENAI_URL[p.slug] ?: p.baseUrl,
                keyEnv = (p.keyEnv + envFor(p.slug)).distinct(),
                anonymous = p.anonymous || p.slug in ANONYMOUS,
                // Hugging Face: Katalog-Modelle um die Standard-Auswahl ergänzen (sie stehen dann oben)
                models = if (p.slug == HF_SLUG) (HF_MODELS + p.models).distinctBy { it.id.lowercase() } else p.models)
        }

        /** `status.json` → Anbieter (OpenAI-kompatibel markiert; Anbieter ohne URL bleiben drin, sind aber nicht nutzbar). */
        fun parseStatus(json: String): List<CatalogProvider> {
            val a = JSONObject(json).getJSONArray("providers")
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
                val name = o.optString("provider").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val protocols = o.optJSONArray("verified_protocols")?.let { p -> (0 until p.length()).map { p.optString(it) } }.orEmpty()
                val openAi = protocols.any { it.contains("OpenAI", true) } && protocols.none { it.contains("not OpenAI-compatible", true) || it.contains("No public API", true) }
                normalize(CatalogProvider(slug(o.optString("slug").ifBlank { name }), name, o.optString("base_url").trim().trimEnd('/'),
                    apiKeyUrl = o.optString("api_key_url").takeIf { it.startsWith("https://") }, maxContext = o.optInt("max_context", 0).takeIf { it > 0 },
                    openAi = openAi, status = o.optString("status").takeIf { it.isNotBlank() }))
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
        fun parseReadmeProviders(md: String): List<CatalogProvider> =
            tableRows(md) { it.size >= 3 && it[0] == "Provider" && it.getOrNull(1)?.startsWith("Base URL", true) == true }.mapNotNull { c ->
                val name = c[0].takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val url = Regex("`([^`]+)`").find(c[1])?.groupValues?.get(1)?.trimEnd('/') ?: ""
                normalize(CatalogProvider(slug(name), name, url, openAi = url.isNotEmpty()))
            }

        /**
         * Live-Katalog mit dem bisherigen Stand zusammenführen: Einträge des Nutzers (`source=user`) und bearbeitete
         * (`edited=true`) bleiben unverändert; `enabled` bleibt immer, wie der Nutzer es gesetzt hat; eingebaute Anbieter,
         * die im Katalog fehlen, bleiben erhalten; Katalog-Einträge, die nicht mehr im Katalog stehen, fallen weg.
         */
        fun merge(current: List<CatalogProvider>, fresh: List<CatalogProvider>): List<CatalogProvider> {
            val cur = current.associateBy { it.slug }
            val merged = fresh.map { f ->
                val c = cur[f.slug]
                when {
                    c == null -> f
                    c.edited || c.source == CatalogProvider.SOURCE_USER -> c
                    else -> f.copy(enabled = c.enabled, keyEnv = (f.keyEnv + c.keyEnv).distinct(), models = f.models.ifEmpty { c.models },
                        anonymous = f.anonymous || (c.anonymous && c.source == CatalogProvider.SOURCE_BUILTIN))
                }
            }
            val kept = current.filter { c -> fresh.none { it.slug == c.slug } && (c.source != CatalogProvider.SOURCE_CATALOG || c.edited) }
            return withDefaults(merged + kept)
        }
    }
}
