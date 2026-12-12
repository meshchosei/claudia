package app.claudia.llm

import app.claudia.i18n.tr
import app.claudia.core.Http
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Bereinigt kopierte Endpunkt-URLs und API-Keys (v0.9.20): entfernt alle Steuerzeichen (`\r`, `\n`, `\t` …) sowie
 * Leerraum und unsichtbare Zeichen (Zero-Width-Space, BOM) – vorn, hinten und mittendrin. Sonst scheitert `URI(...)`
 * mit „Illegal character in path“ bzw. der Key landet als ungültiger HTTP-Header.
 */
fun cleanEndpointText(raw: String): String = buildString(raw.length) {
    for (c in raw) if (!Character.isISOControl(c) && !Character.isWhitespace(c) && c != '​' && c != '﻿' && c != ' ') append(c)
}

/**
 * Findet automatisch nutzbare Modelle – ohne Einstellungen:
 *  1. lokal: Ollama (`/api/tags`, Port 11434) und LM Studio (`/v1/models`, Port 1234)
 *  2. OpenRouter: Key aus `OPENROUTER_API_KEY`, `~/.config/claudia`, `~/.bashrc`/`~/.profile`/`~/.zshrc`;
 *     dann `/models` → alle Chat-Modelle (kostenlose zuerst, dazu alle kostenpflichtigen; reine Bild-/Audio-/Embedding-
 *     Endpunkte fallen weg) plus selbst angepinnte Modell-IDs ([openRouterPinned]).
 *  3. Free-LLM-Katalog ([catalog]): jeder Anbieter mit Key (Umgebung `GROQ_API_KEY` …, Konfiguration, Shell-Dateien)
 *     über sein `/models`; Anbieter, die ohne Anmeldung gehen (OVHcloud, LLM7 …), auch ganz ohne Key.
 * Alle Abfragen laufen parallel; das Ergebnis ist nach Fähigkeiten sortiert ([LlmModel.sortByCapability]).
 */
class LlmDiscovery(
    private val http: Http,
    private val home: File = File(System.getProperty("user.home")),
    private val env: Map<String, String> = System.getenv(),
    /** Anbieter aus dem Free-LLM-Katalog (`providers.json`); Standard: eingebaute Grundausstattung. */
    private val catalog: () -> List<CatalogProvider> = { FreeCatalog.DEFAULTS },
    /** Inhalt von `cli_backends.txt` (lokale CLI-Programme als Backends). */
    private val cliText: () -> String = { CliBackends.DEFAULT_TEXT },
    /** freellmapi-Gateway abfragen? Aus = die Adresse wird gar nicht angesprochen. */
    private val freeLlmApi: () -> Boolean = { false },
    /** Optionales Token des Gateways (`freellmapi-…`); geht nur an genau dieses Gateway. */
    private val freeLlmApiKey: () -> String? = { null },
    /** Adresse des Gateways (Standard `http://127.0.0.1:3001/v1`, z. B. auch ein Mini-Server im LAN). */
    private val freeLlmApiUrl: () -> String = { Provider.FREELLMAPI_DEFAULT_URL },
    /** Freie Online-Quellen (anonyme Anbieter) abfragen? false = nackter Start: nur lokal und Anbieter mit eigenem Key. */
    private val onlineFree: () -> Boolean = { true },
    /** Selbst angepinnte OpenRouter-Modell-IDs (Einstellungen → Modelle & Katalog); erscheinen immer, auch ohne Suche. */
    private val openRouterPinned: () -> List<String> = { emptyList() },
    /** Zusätzliche Suchordner für CLI-Programme (im Betrieb: Login-Shell-`PATH` + Systemordner, [CliPaths.machineDirs]). */
    private val cliDirs: () -> List<File> = { emptyList() },
) {
    /**
     * [keys] = Provider-Name → Key (nur für Anfragen an genau diesen Anbieter); [keySources] = Slug → Herkunft des Keys
     * (z. B. „Umgebung GROQ_API_KEY“) – der Key selbst wird nie angezeigt.
     */
    data class Result(val models: List<LlmModel>, val openRouterKey: String?, val notes: List<String>,
                      val keys: Map<String, String> = emptyMap(), val keySources: Map<String, String> = emptyMap(),
                      /** Das freellmapi-Gateway hat geantwortet (Modelle oder Token-Abweisung) – auch wenn es nicht erreichbar gemeldet wurde. */
                      val gatewayAnswered: Boolean = false)

    /**
     * [configKey] = alter OpenRouter-Eintrag; [configKeys] = Key je Anbieter-Slug aus `config.properties`.
     * [reportGateway] = „FreeLLMAPI nicht erreichbar“ in die Hinweise schreiben; false beim automatischen Start-Scan.
     */
    fun discover(configKey: String? = null, reportGateway: Boolean = true, configKeys: (String) -> String? = { null }): Result {
        val notes = mutableListOf<String>()
        val models = mutableListOf<LlmModel>()
        val keys = mutableMapOf<String, String>()
        val sources = mutableMapOf<String, String>()
        var gatewayAnswered = false
        val providers = catalog()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8) { r -> Thread(r, "claudia-llm-discovery").apply { isDaemon = true } }
        try {
            val local = listOf(pool.submit<List<LlmModel>?> { ollama() }, pool.submit<List<LlmModel>?> { lmStudio() }, pool.submit<List<LlmModel>?> { llamaCpp() })
            val gwKey = freeLlmApiKey()?.trim()?.takeIf { it.isNotEmpty() }
            val gwProvider = Provider.freeLlmApi(Provider.normalizeGatewayUrl(freeLlmApiUrl()).first ?: Provider.FREELLMAPI_DEFAULT_URL)
            val gwHost = Provider.hostPort(gwProvider.baseUrl)
            val gateway = if (freeLlmApi()) pool.submit<Pair<List<LlmModel>?, Int?>> { freeLlmApiModels(gwKey, gwProvider) } else null
            // OpenRouter (eigene Logik: voller Chat-Katalog, kostenlose zuerst, Standard- und angepinnte Modelle hervorgehoben)
            // aus dem Katalog (providers.json): gelöscht oder aus = keine Abfrage, auch mit Key in der Umgebung
            val orEntry = providers.firstOrNull { it.slug == "openrouter" && it.baseUrl.startsWith("https://") }
            val orEnabled = orEntry?.enabled ?: false
            // Nackter Start: nur in CLAUDiA eingetragene Keys – Umgebung und Shell-Dateien (~/.bashrc …) werden nicht gelesen
            val strict = !onlineFree()
            val orKey = if (!orEnabled) null else if (strict) (configKey ?: configKeys("openrouter"))?.trim()?.takeIf { it.isNotEmpty() }
                else openRouterKey(configKey ?: configKeys("openrouter"))
            val orJob = orKey?.let { k -> pool.submit<List<LlmModel>?> { openRouter(k, orEntry!!) } }
            // weitere Katalog-Anbieter: mit Key, sonst anonym (wenn möglich)
            val free = onlineFree()
            val others = providers.filter { it.usable && it.slug != "openrouter" }.mapNotNull { p ->
                val found = if (strict) configKeys(p.slug)?.trim()?.takeIf { it.isNotEmpty() }?.let { it to "Konfiguration" } else keyFor(p, configKeys)
                if (found == null && (!p.anonymous || !free)) return@mapNotNull null      // nackter Start: anonyme Anbieter gar nicht ansprechen
                Triple(p, found, pool.submit<List<LlmModel>?> { providerModels(p, found?.first) })
            }
            local[0].get()?.let { models += it; notes += tr("Ollama: {0} Modell(e)", it.size) } ?: notes.add(tr("Ollama nicht erreichbar"))
            local[1].get()?.let { models += it; notes += tr("LM Studio: {0} Modell(e)", it.size) } ?: notes.add(tr("LM Studio nicht erreichbar"))
            local[2].get()?.let { models += it; notes += tr("llama.cpp: {0} Modell(e)", it.size) }        // nur melden, wenn er läuft
            if (!free) notes += tr("Freie Online-Quellen aus (nackter Start) – nur lokale LLMs und Anbieter mit eigenem Key. Einschalten: Starter-Setup oder Einstellungen → Modelle & Katalog")
            val gwResult: Pair<List<LlmModel>?, Int?>? = gateway?.get()
            val gwList = gwResult?.first
            val gwStatus = gwResult?.second
            when {
                gwList != null -> { gatewayAnswered = true; models += gwList; notes += tr("FreeLLMAPI ({0}): {1} Modell(e)", gwHost, gwList.size); gwKey?.let { keys[Provider.FREELLMAPI_NAME] = it } }
                gwStatus == 401 || gwStatus == 403 -> { gatewayAnswered = true; notes += tr("FreeLLMAPI ({0}): Token nötig oder falsch (HTTP {1})", gwHost, gwStatus) }
                // nicht erreichbar: nur melden, wenn gewünscht (Schalter eingeschaltet / Gateway hat schon einmal geantwortet)
                gwResult != null && reportGateway -> notes += tr("FreeLLMAPI ({0}) nicht erreichbar", gwHost)
            }
            if (orKey != null) {
                keys[Provider.OPENROUTER.name] = orKey; sources["openrouter"] = "gefunden"
                orJob!!.get()?.let { models += it; notes += tr("OpenRouter: {0} kostenlose + {1} kostenpflichtige Modelle", it.count { m -> m.free }, it.count { m -> !m.free }) }
                    ?: notes.add(tr("OpenRouter nicht erreichbar"))
            }
            for ((p, found, job) in others) {
                val list = runCatching { job.get() }.getOrNull()
                if (found != null) { keys[p.slug] = found.first; sources[p.slug] = found.second }
                val how = if (found == null) tr("anonym") else app.claudia.llm.LlmDiscovery.sourceText(found.second)
                if (list.isNullOrEmpty()) notes += tr("{0} ({1}): nicht erreichbar", p.name, how)
                else { models += list; notes += tr("{0} ({1}): {2} Modell(e)", p.name, how, list.size) }
            }
            CliBackends.detect(cliText(), env, home, runCatching { cliDirs() }.getOrDefault(emptyList())).let { (ms, ns) -> models += ms; notes += ns }
            val missing = providers.filter { it.usable && !it.anonymous && it.slug !in sources }.map { it.name }
            if (missing.isNotEmpty()) notes += tr("Ohne Key: {0} weitere kostenlose Anbieter – Key unter ANBIETER eintragen oder als Umgebungsvariable setzen", missing.size)
        } finally { pool.shutdownNow() }
        return Result(LlmModel.sortByCapability(models.distinctBy { it.key }), orKey(keys), notes, keys, sources, gatewayAnswered)
    }

    private fun orKey(keys: Map<String, String>) = keys[Provider.OPENROUTER.name]

    /** Key für [p]: Umgebung → Konfiguration → Shell-Startdateien; mit Herkunft (ohne den Key selbst). */
    fun keyFor(p: CatalogProvider, configKeys: (String) -> String? = { null }): Pair<String, String>? {
        val names = (p.keyEnv + FreeCatalog.envFor(p.slug)).distinct()
        names.firstNotNullOfOrNull { n -> env[n]?.trim()?.takeIf { it.isNotEmpty() }?.let { it to "Umgebung $n" } }?.let { return it }
        configKeys(p.slug)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it to "Konfiguration" }
        val rc = rcFiles()
        return names.firstNotNullOfOrNull { n -> rc.firstNotNullOfOrNull { keyFromShellRc(it, n) }?.let { it to "Shell $n" } }
    }

    private fun rcFiles() = listOf(".bashrc", ".profile", ".bash_profile", ".zshrc").mapNotNull { f -> runCatching { File(home, f).readText() }.getOrNull() }

    /** Modelle eines Katalog-Anbieters über `/models` (mit Key oder anonym); ohne Liste die Modelle aus dem Katalog. */
    fun providerModels(p: CatalogProvider, key: String?): List<LlmModel>? {
        val found = providerModelsRaw(p, key)
        if (p.pinned.isEmpty()) return found
        // angepinnte Modell-IDs: immer anbieten (hervorgehoben) – auch wenn /models sie nicht nennt; nicht ohne Antwort/Key
        if (found == null && !(p.anonymous || key != null)) return null
        val provider = Provider(p.slug, p.name, p.baseUrl)
        val have = found.orEmpty().associateBy { it.id }
        val pins = p.pinned.map { id -> have[id]?.copy(preferred = true)
            ?: model(provider, id, true, null, null, null, key == null, preferred = true, free = !p.paid) }
        return pins + found.orEmpty().filter { it.id !in p.pinned }
    }

    private fun providerModelsRaw(p: CatalogProvider, key: String?): List<LlmModel>? {
        val provider = Provider(p.slug, p.name, p.baseUrl)
        val free = !p.paid
        // Anbieter ohne kompatible Modellliste (listModels=false, z. B. Anthropic): die Modelle aus providers.json
        if (!p.listModels) return p.models.map { m -> model(provider, m.id, null, null, null, m.context, key == null, preferred = true, free = free) }.ifEmpty { null }
        val headers = key?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
        val r = http.get("${p.baseUrl}/models", headers, timeoutMs = 8000)
        val listed = r?.takeIf { it.status == 200 }?.let { runCatching { parseModelList(it.body, provider, p.models, anonymous = key == null, free = free) }.getOrNull() }
        if (!listed.isNullOrEmpty()) return listed
        // Anbieter ohne (lesbare) Modellliste: Katalog-Modelle, aber nur wenn er überhaupt antwortet
        if (r == null || p.models.isEmpty()) return null
        if (r.status == 401 || r.status == 403) return null
        return p.models.map { m -> model(provider, m.id, null, null, null, m.context, key == null, preferred = true, free = free) }
    }

    /**
     * Alle Modell-IDs eines OpenAI-kompatiblen Endpunkts über `GET <baseUrl>/models` (Bearer-Key, falls vorhanden) –
     * für eigene Endpunkte, deren Modellfeld leer bzw. `*` ist. Reine Bild-/Audio-/Embedding-Modelle fallen weg.
     * Ergebnis: IDs oder eine Fehlermeldung.
     */
    fun listModelIds(baseUrl: String, key: String?): Pair<List<String>?, String?> {
        val base = cleanEndpointText(baseUrl).trimEnd('/').removeSuffix("/chat/completions")
        val k = key?.let(::cleanEndpointText)?.takeIf { it.isNotBlank() }
        val r = http.get("$base/models", k?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap(), timeoutMs = 8000)
            ?: return null to "Endpunkt nicht erreichbar"
        if (r.status == 401 || r.status == 403) return null to "Key fehlt oder falsch (HTTP ${r.status})"
        if (r.status != 200) return null to "Modellliste nicht abrufbar (HTTP ${r.status})"
        val ids = runCatching {
            val root = r.body.trim()
            val a = if (root.startsWith("[")) JSONArray(root) else JSONObject(root).let { it.optJSONArray("data") ?: it.optJSONArray("models") ?: JSONArray() }
            (0 until a.length()).mapNotNull { i -> (a.opt(i) as? JSONObject)?.let { o -> o.optString("id").ifBlank { o.optString("name") } } ?: (a.opt(i) as? String) }
                .map { it.removePrefix("models/").trim() }.filter { it.isNotEmpty() && !NON_CHAT.containsMatchIn(it) }.distinct()
        }.getOrNull()
        return if (ids.isNullOrEmpty()) null to "Endpunkt meldet keine Modelle" else ids to null
    }

    /** Modelle des lokalen freellmapi-Gateways: (Liste oder null, HTTP-Status falls abgelehnt). */
    fun freeLlmApiModels(key: String?, p: Provider = Provider.FREELLMAPI): Pair<List<LlmModel>?, Int?> {
        val r = http.get("${p.baseUrl}/models", key?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap(), timeoutMs = 2500)
            ?: return null to null
        if (r.status != 200) return null to r.status
        return runCatching { parseFreeLlmApi(r.body, p) }.getOrNull() to 200
    }

    fun ollama(): List<LlmModel>? {
        val r = http.get("http://127.0.0.1:11434/api/tags")?.takeIf { it.status == 200 } ?: return null
        return runCatching {
            val a = JSONObject(r.body).optJSONArray("models") ?: return null
            (0 until a.length()).map { a.getJSONObject(it).getString("name") }.map { LlmModel(Provider.OLLAMA, it) }
        }.getOrNull()
    }

    /** llama.cpp-Server (`llama-server`, OpenAI-kompatibel) auf 127.0.0.1:8080. */
    fun llamaCpp(): List<LlmModel>? {
        val r = http.get("${Provider.LLAMACPP.baseUrl}/models")?.takeIf { it.status == 200 } ?: return null
        return runCatching {
            val a = JSONObject(r.body).optJSONArray("data") ?: return null
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.takeIf { id -> id.isNotBlank() } }
                .filterNot { it.contains("embed", true) }.map { LlmModel(Provider.LLAMACPP, it) }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun lmStudio(): List<LlmModel>? {
        val r = http.get("http://127.0.0.1:1234/v1/models")?.takeIf { it.status == 200 } ?: return null
        return runCatching {
            val a = JSONObject(r.body).optJSONArray("data") ?: return null
            (0 until a.length()).map { a.getJSONObject(it).getString("id") }
                .filterNot { it.contains("embed", true) }.map { LlmModel(Provider.LMSTUDIO, it) }
        }.getOrNull()
    }

    /** Key-Suche: Umgebung → Konfiguration → Shell-Startdateien (`export OPENROUTER_API_KEY=…`). */
    fun openRouterKey(configKey: String? = null): String? {
        val rcFiles = rcFiles()
        return env["OPENROUTER_API_KEY"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: configKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: rcFiles.firstNotNullOfOrNull(::keyFromShellRc)
            // z. B. Claude Code über OpenRouter: ANTHROPIC_AUTH_TOKEN=sk-or-v1-… (Umgebung oder Alias in ~/.bashrc)
            ?: env["ANTHROPIC_AUTH_TOKEN"]?.let(::openRouterToken)
            ?: rcFiles.firstNotNullOfOrNull(::openRouterToken)
    }

    /** Voller OpenRouter-Katalog über `<base_url>/models` des Katalog-Eintrags (Standard `https://openrouter.ai/api/v1`). */
    fun openRouter(key: String, entry: CatalogProvider? = catalog().firstOrNull { it.slug == "openrouter" }): List<LlmModel>? {
        val base = entry?.baseUrl?.takeIf { it.startsWith("https://") } ?: return null
        val r = http.get("$base/models", mapOf("Authorization" to "Bearer $key"), timeoutMs = 8000)?.takeIf { it.status == 200 } ?: return null
        return runCatching { parseOpenRouter(r.body, (entry.pinned + openRouterPinned()).distinct(), Provider.openRouter(base, entry.name)) }.getOrNull()
    }

    companion object {
        private fun export(name: String) = Regex("""^\s*(?:export\s+)?${Regex.escape(name)}\s*=\s*(['"]?)([^'"\s#]+)\1""", RegexOption.MULTILINE)

        /** Letzte Zuweisung gewinnt (wie in der Shell); auskommentierte Zeilen zählen nicht. */
        fun keyFromShellRc(text: String, name: String = "OPENROUTER_API_KEY"): String? =
            export(name).findAll(text).lastOrNull()?.groupValues?.get(2)?.takeIf { !it.startsWith("$") }

        /** Herkunft eines Keys in der Oberflächensprache. */
        fun sourceText(src: String): String = when {
            src.startsWith("Umgebung ") -> tr("Umgebung {0}", src.removePrefix("Umgebung "))
            src.startsWith("Shell ") -> tr("Shell {0}", src.removePrefix("Shell "))
            else -> tr(src)
        }

        /** Keine Chat-Modelle (Sprache, Bilder, Einbettungen, Moderation …). */
        private val NON_CHAT = Regex("""(?i)whisper|tts|embed|bge-|rerank|diffusion|flux|guard|moderation|translate|summari[sz]e|ocr|image|video|audio|voxtral|speech|transcri""")
        /** Chat-Modelle, die erfahrungsgemäß kein Tool-Calling können. */
        private val NO_TOOLS = Regex("""(?i)olala|gemma-?[23]\b|nemo-instruct|mixtral-8x7b|\bvl\b""")

        fun model(p: Provider, id: String, tools: Boolean?, vision: Boolean?, reasoning: Boolean?, ctx: Int?, anonymous: Boolean, preferred: Boolean = false,
                  free: Boolean = true) =
            LlmModel(p, id, free = free, tools = tools ?: !NO_TOOLS.containsMatchIn(id), contextLength = ctx, anonymous = anonymous,
                reasoning = reasoning ?: LlmModel.guessReasoning(id), vision = vision ?: LlmModel.guessVision(id), preferred = preferred)

        /**
         * OpenAI-`/models` eines Free-Anbieters → Chat-Modelle mit Fähigkeiten. Versteht die üblichen Zusatzfelder
         * (`context_length`, `context_window`, `capabilities{tools,vision,reasoning}`, `supported_parameters`, `model_type`,
         * `modalities`). Anonym werden Modelle der Bezahlstufe (`tier: pro`) ausgelassen. Katalog-Empfehlungen zuerst, höchstens [max].
         */
        /**
         * `/v1/models` des freellmapi-Gateways → Modelle. Router-Modelle (`auto`, `auto:fast`, `auto:smart`, `fusion` …)
         * zuerst, danach die freigeschalteten Anbieter-Modelle in Server-Reihenfolge; Embeddings u. Ä. fallen weg.
         */
        fun parseFreeLlmApi(body: String, p: Provider = Provider.FREELLMAPI): List<LlmModel> {
            val root = body.trim()
            val a = if (root.startsWith("[")) JSONArray(root) else JSONObject(root).let { it.optJSONArray("data") ?: it.optJSONArray("models") ?: JSONArray() }
            val ids = (0 until a.length()).mapNotNull { i -> (a.opt(i) as? JSONObject)?.optString("id")?.ifBlank { null } ?: (a.opt(i) as? String) }
                .map { it.trim() }.filter { it.isNotEmpty() && !NON_CHAT.containsMatchIn(it) }.distinct()
            val router = Regex("""^(auto|fusion)(\b|[:_-])""", RegexOption.IGNORE_CASE)
            return (ids.filter { router.containsMatchIn(it) } + ids.filterNot { router.containsMatchIn(it) }).map { id ->
                LlmModel(p, id, free = true, reasoning = LlmModel.guessReasoning(id) || id.contains("smart", true),
                    vision = LlmModel.guessVision(id))
            }
        }

        fun parseModelList(body: String, p: Provider, catalog: List<CatalogModel>, anonymous: Boolean, max: Int = 25, free: Boolean = true): List<LlmModel> {
            val root = body.trim()
            val a = if (root.startsWith("[")) JSONArray(root) else JSONObject(root).let { it.optJSONArray("data") ?: it.optJSONArray("models") ?: JSONArray() }
            val best = catalog.map { it.id.removePrefix("models/").lowercase() }
            val out = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
                val id = o.optString("id").ifBlank { o.optString("name") }.removePrefix("models/").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val type = o.optString("model_type").ifBlank { o.optString("type") }
                if (type.isNotEmpty() && type !in setOf("chat", "llm", "text", "model")) return@mapNotNull null
                val arch = o.optJSONObject("architecture")
                fun strings(a: JSONArray?) = a?.let { m -> (0 until m.length()).map { m.optString(it) } }
                val outMods = strings(o.optJSONObject("modalities")?.optJSONArray("output")) ?: strings(arch?.optJSONArray("output_modalities"))
                if (outMods != null && "text" !in outMods) return@mapNotNull null
                // Hugging Face Router: je Modell `providers[]` mit status, context_length, supports_tools
                val hosts = o.optJSONArray("providers")?.let { h -> (0 until h.length()).mapNotNull { h.optJSONObject(it) } }.orEmpty()
                val live = hosts.filter { !it.has("status") || it.optString("status") == "live" }
                if (hosts.isNotEmpty() && live.isEmpty()) return@mapNotNull null
                if (NON_CHAT.containsMatchIn(id)) return@mapNotNull null
                if (anonymous && o.optString("tier") == "pro") return@mapNotNull null
                val caps = o.optJSONObject("capabilities")
                val sp = o.optJSONArray("supported_parameters")?.let { s -> (0 until s.length()).map { s.optString(it) } }
                val tools = caps?.takeIf { it.has("tools") }?.optBoolean("tools") ?: o.takeIf { it.has("tools_calling") }?.optBoolean("tools_calling")
                    ?: sp?.let { "tools" in it } ?: live.filter { it.has("supports_tools") }.takeIf { it.isNotEmpty() }?.any { it.optBoolean("supports_tools") }
                val inMods = o.optJSONObject("modalities")?.optJSONArray("input")?.let { m -> (0 until m.length()).map { m.optString(it) } }
                val vision = caps?.takeIf { it.has("vision") }?.optBoolean("vision") ?: (inMods ?: strings(arch?.optJSONArray("input_modalities")))?.let { "image" in it }
                val reasoning = caps?.takeIf { it.has("reasoning") }?.optBoolean("reasoning") ?: o.takeIf { it.has("reasoning") && it.opt("reasoning") is Boolean }?.optBoolean("reasoning")
                val ctx = o.optInt("context_length", 0).takeIf { it > 0 }
                    ?: o.optJSONObject("context_window")?.optInt("tokens", 0)?.takeIf { it > 0 }
                    ?: o.optInt("context_window", 0).takeIf { it > 0 }
                    ?: live.maxOfOrNull { it.optInt("context_length", 0) }?.takeIf { it > 0 }
                    ?: catalog.firstOrNull { it.id.equals(id, true) }?.context
                model(p, id, tools, vision, reasoning, ctx, anonymous, preferred = id.lowercase() in best, free = free)
            }.distinctBy { it.id }
            // Katalog-Empfehlungen in Katalog-Reihenfolge zuerst
            return (out.filter { it.preferred }.sortedBy { best.indexOf(it.id.lowercase()) } + out.filterNot { it.preferred }).take(max)
        }

        /** OpenRouter-Schlüsselformat: `sk-or-v1-` + 64 Hex-Zeichen. */
        private val OR_TOKEN = Regex("""sk-or-v1-[0-9a-f]{64}(?![0-9a-zA-Z])""")

        /**
         * Irgendein OpenRouter-Schlüssel im Text (z. B. `alias claude-or="ANTHROPIC_AUTH_TOKEN=sk-or-v1-… claude"`),
         * auskommentierte Zeilen zählen nicht. Auch bei verdoppeltem Präfix (`sk-or-v1-sk-or-v1-…`) wird das gültige
         * Stück gefunden.
         */
        fun openRouterToken(text: String): String? = text.lines().filterNot { it.trimStart().startsWith("#") }
            .flatMap { l -> OR_TOKEN.findAll(l).map { it.value } }.lastOrNull()

        /** Bekannte Standard-Modelle (Präfixe), die zusätzlich zu den kostenlosen angeboten werden. */
        val STANDARD = listOf("anthropic/claude-sonnet", "anthropic/claude-3.5-sonnet", "openai/gpt-4o-mini", "openai/gpt-4.1-mini",
            "google/gemini-2.5-flash", "google/gemini-2.0-flash", "deepseek/deepseek-chat", "qwen/qwen-2.5-coder-32b-instruct", "mistralai/codestral")

        /** Gültige OpenRouter-Modell-ID zum Anpinnen, z. B. `openai/gpt-4.1-mini`, `anthropic/claude-sonnet-4:beta`, `openrouter/auto`. */
        private val OR_MODEL_ID = Regex("""^[A-Za-z0-9][A-Za-z0-9._-]*/[A-Za-z0-9][A-Za-z0-9._:+-]*$""")

        /** Eingabe → bereinigte Modell-ID (ohne `OPENROUTER:`-Präfix und ohne Leerzeichen) oder null, wenn sie keine sein kann. */
        fun normalizeOpenRouterId(input: String): String? =
            input.trim().removePrefix("OPENROUTER:").removePrefix("openrouter:").trim().takeIf { OR_MODEL_ID.matches(it) && it.length <= 200 }

        /**
         * OpenRouter-`/models` → alle Chat-Modelle: kostenlose (Tools zuerst), dann Standard- und angepinnte Modelle
         * (`preferred`, im Menü auch ohne Suche sichtbar), dann alle übrigen kostenpflichtigen. Reine Bild-, Audio- und
         * Embedding-Endpunkte (Ausgabe ohne Text, Name wie `…-image`, `…-audio`, `…embed…`) fallen weg. Angepinnte IDs,
         * die der Katalog (noch) nicht kennt, werden trotzdem angeboten.
         */
        fun parseOpenRouter(body: String, pinned: List<String> = emptyList(), provider: Provider = Provider.OPENROUTER): List<LlmModel> {
            val a = JSONObject(body).getJSONArray("data")
            fun strings(arr: JSONArray?) = arr?.let { m -> (0 until m.length()).map { m.optString(it) } }
            val pins = pinned.mapNotNull(::normalizeOpenRouterId).distinct()
            val all = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
                val id = o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val arch = o.optJSONObject("architecture")
                val outMods = strings(arch?.optJSONArray("output_modalities"))
                val inMods = strings(arch?.optJSONArray("input_modalities"))
                if (id !in pins && ((outMods != null && "text" !in outMods) || (inMods != null && "text" !in inMods) || NON_CHAT.containsMatchIn(id))) return@mapNotNull null
                val pr = o.optJSONObject("pricing")
                val free = id.endsWith(":free") || (pr != null && pr.optString("prompt") == "0" && pr.optString("completion") == "0")
                val sp = strings(o.optJSONArray("supported_parameters"))
                // Tool-Calling nur, wenn OpenRouter es ausdrücklich meldet (`supported_parameters` enthält "tools")
                val tools = sp != null && "tools" in sp
                LlmModel(provider, id, o.optString("name", id), free = free, tools = tools,
                    contextLength = o.optInt("context_length", 0).takeIf { it > 0 },
                    reasoning = (sp != null && ("reasoning" in sp || "include_reasoning" in sp)) || LlmModel.guessReasoning(id),
                    vision = inMods?.let { "image" in it } ?: LlmModel.guessVision(id), preferred = id in pins)
            }.distinctBy { it.id }
            val free = all.filter { it.free }.sortedWith(compareByDescending<LlmModel> { it.tools }.thenByDescending { it.coder }.thenBy { it.id })
            val paid = all.filter { !it.free }
            val std = STANDARD.mapNotNull { pre -> paid.filter { it.id.startsWith(pre) }.minByOrNull { it.id.length } }.distinct()
                .map { it.copy(preferred = true) }
            val stdIds = std.map { it.id }.toSet()
            val pinnedPaid = paid.filter { it.preferred && it.id !in stdIds }
            val rest = paid.filter { !it.preferred && it.id !in stdIds }
                .sortedWith(compareByDescending<LlmModel> { it.tools }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.id })
            // angepinnt, aber nicht im Katalog: trotzdem anbieten (Tools angenommen – OpenRouter meldet sonst einen Fehler)
            val known = all.map { it.id }.toSet()
            val unknown = pins.filter { it !in known }.map { LlmModel(provider, it, free = it.endsWith(":free"), tools = true, preferred = true,
                reasoning = LlmModel.guessReasoning(it), vision = LlmModel.guessVision(it)) }
            return free + std + pinnedPaid + unknown + rest
        }

        /**
         * Vorauswahl ohne Einstellung: zuletzt genutztes → lokal (Coder zuerst) → kostenlos mit Key und Tools (Coder zuerst)
         * → anonym mit Tools (Katalog-Empfehlung zuerst) → irgendein kostenloses mit Tools → erstes.
         */
        fun pickDefault(models: List<LlmModel>, lastKey: String?): LlmModel? =
            models.firstOrNull { it.key == lastKey }
                ?: models.firstOrNull { it.local && it.coder }
                ?: models.firstOrNull { it.local }
                ?: models.firstOrNull { it.tier == Tier.KEY_TOOLS && it.coder }
                ?: models.firstOrNull { it.tier == Tier.KEY_TOOLS }
                ?: models.filter { it.tier == Tier.ANONYMOUS && it.tools }.let { a -> a.firstOrNull { it.preferred } ?: a.firstOrNull() }
                ?: models.firstOrNull { it.free && it.tools }
                ?: models.firstOrNull()
    }
}
