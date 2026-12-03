package app.claudia.llm

import org.json.JSONArray
import org.json.JSONObject

/**
 * Standard-Anbieter als reine Daten (`providers.json` im Repository, eingebettet ins Paket). Im Kotlin-Code steht kein
 * Online-Anbieter mehr: Anbieter, Basis-URLs, Key-Variablen, Katalog-Quellen und Normalisierungsregeln kommen alle von hier.
 * [PACKAGED] ist die eingebettete Fassung; [parse] liest auch eine nachgeladene (GitHub) oder lokale Fassung.
 */
data class ProviderData(
    val providers: List<CatalogProvider>,
    val rules: Rules,
    /** Quellen des Free-LLM-Katalogs (id → Typ + URL), z. B. `status` → awesome-freellm-apis `status.json`. */
    val catalogSources: List<Source>,
    /** In der Klon-Key-Verwaltung fest angezeigte Anbieter (Reihenfolge wie hier). */
    val featured: List<String>,
    /** Woher „Quellen von GitHub nachladen“ die aktuelle Fassung holt (nur https). */
    val updateUrl: String?,
) {
    data class Source(val id: String, val type: String, val url: String, val enabled: Boolean = true)

    /** Regeln, mit denen Einträge aus den Live-Katalogen aufbereitet werden. */
    data class Rules(
        val keyEnv: Map<String, List<String>> = emptyMap(),
        /** Slug → OpenAI-kompatible Basis-URL (der Katalog nennt teils die native API). */
        val openAiUrl: Map<String, String> = emptyMap(),
        /** Ohne Anmeldung nutzbar (geprüft). */
        val anonymous: Set<String> = emptySet(),
        /** Ziel-Slug → andere Schreibweisen desselben Anbieters. */
        val aliases: Map<String, Set<String>> = emptyMap(),
        /** Anbieter, deren eigene Modell-Auswahl vor den Katalog-Modellen steht (z. B. Hugging Face). */
        val curatedModelsFirst: Set<String> = emptySet(),
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("key_env", JSONObject().apply { keyEnv.forEach { (k, v) -> put(k, JSONArray(v)) } })
            .put("openai_url", JSONObject(openAiUrl))
            .put("anonymous", JSONArray(anonymous.sorted()))
            .put("aliases", JSONObject().apply { aliases.forEach { (k, v) -> put(k, JSONArray(v.sorted())) } })
            .put("curated_models_first", JSONArray(curatedModelsFirst.sorted()))

        companion object {
            fun parse(o: JSONObject?): Rules {
                if (o == null) return Rules()
                fun strings(a: JSONArray?) = a?.let { x -> (0 until x.length()).map { x.optString(it).trim() }.filter { it.isNotEmpty() } }.orEmpty()
                fun obj(name: String) = o.optJSONObject(name) ?: JSONObject()
                return Rules(
                    keyEnv = obj("key_env").let { m -> m.keySet().associateWith { strings(m.optJSONArray(it)).filter { v -> ENV_NAME.matches(v) } } },
                    openAiUrl = obj("openai_url").let { m -> m.keySet().associateWith { m.optString(it).trim().trimEnd('/') }.filterValues { it.startsWith("https://") } },
                    anonymous = strings(o.optJSONArray("anonymous")).toSet(),
                    aliases = obj("aliases").let { m -> m.keySet().associateWith { strings(m.optJSONArray(it)).toSet() } },
                    curatedModelsFirst = strings(o.optJSONArray("curated_models_first")).toSet(),
                )
            }
        }
    }

    fun source(id: String): String? = catalogSources.firstOrNull { it.id == id }?.url
    fun provider(slug: String): CatalogProvider? = providers.firstOrNull { it.slug == slug }

    companion object {
        /** Name der Datendatei (Repository-Root, Paket-Ressource und `~/.config/claudia/`). */
        const val FILE = "providers.json"
        private val ENV_NAME = Regex("[A-Z][A-Z0-9_]{1,63}")
        private val SOURCE_TYPES = setOf("status", "readme", "data-json")

        /** Text der eingebetteten `providers.json` (Ressource im Paket). */
        val PACKAGED_TEXT: String by lazy {
            ProviderData::class.java.getResourceAsStream("/$FILE")?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: error("$FILE fehlt im Paket")
        }

        /** Eingebettete Standard-Anbieter. */
        val PACKAGED: ProviderData by lazy { parse(PACKAGED_TEXT) ?: error("$FILE im Paket ist ungültig") }

        /**
         * Datei lesen; null, wenn sie kein gültiges Anbieter-Format hat. Anbieter ohne https-URL (außer lokal) fallen weg,
         * damit eine nachgeladene Fassung keine unverschlüsselten Ziele einschleusen kann.
         */
        fun parse(text: String): ProviderData? {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
            val a = o.optJSONArray("providers") ?: return null
            val providers = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .mapNotNull { CatalogProvider.parse(it.put("source", CatalogProvider.SOURCE_BUILTIN)) }
                .filter { it.baseUrl.startsWith("https://") }
                .distinctBy { it.slug }
            if (providers.isEmpty()) return null
            val sources = o.optJSONArray("catalog_sources")?.let { s -> (0 until s.length()).mapNotNull { s.optJSONObject(it) } }.orEmpty().mapNotNull { s ->
                val type = s.optString("type").lowercase().takeIf { it in SOURCE_TYPES } ?: return@mapNotNull null
                val url = s.optString("url").trim().takeIf { it.startsWith("https://") } ?: return@mapNotNull null
                Source(s.optString("id").ifBlank { url }, type, url, s.optBoolean("enabled", true))
            }
            val featured = o.optJSONArray("featured")?.let { f -> (0 until f.length()).map { f.optString(it).trim() } }.orEmpty()
                .filter { s -> providers.any { it.slug == s } }
            return ProviderData(providers, Rules.parse(o.optJSONObject("rules")), sources, featured,
                o.optString("update_url").trim().takeIf { it.startsWith("https://") })
        }
    }
}
