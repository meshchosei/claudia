package app.claudia.llm

import java.io.File

/**
 * Quellen des Free-LLM-Katalogs – frei editierbar in `~/.config/claudia/catalog_sources.txt` (bzw. in der Karte
 * MODELL-ERKENNUNG). Eine Quelle je Zeile: `<typ> <url>`; `typ` = `status` (JSON im Format von awesome-freellm-apis
 * `status.json`), `data-json` (JSON im Format von mnfst/awesome-free-llm-apis `data.json`) oder `readme` (Markdown mit der
 * Tabelle „Base URLs & API Keys“ oder im Abschnitt-Format „### Anbieter“ + „Base URL: …“ + Modelltabelle). URLs: `https://…` oder eine lokale
 * Datei `file:///…`. Mit `#` auskommentierte Zeilen sind abgeschaltet. Fällt eine Quelle weg oder ist man offline,
 * arbeitet CLAUDiA mit Cache (`providers.json`), eigenen Endpunkten, Ollama/LM Studio und lokalen CLIs weiter.
 */
class CatalogSources(val file: File) {
    enum class Type(val keyword: String) { STATUS("status"), README("readme"), DATA_JSON("data-json") }
    data class Source(val type: Type, val url: String, val enabled: Boolean = true) {
        /** Kurzname für Meldungen, z. B. `status.json`. */
        val label: String get() = url.substringBefore('?').trimEnd('/').substringAfterLast('/').ifBlank { url }
    }

    /** Text der Datei (bei Bedarf mit den Standardquellen angelegt). */
    fun text(): String {
        if (!file.isFile) runCatching { write(DEFAULT_TEXT) }
        return runCatching { file.readText() }.getOrDefault(DEFAULT_TEXT)
    }

    /** Alle Einträge (auch abgeschaltete); ungültige Zeilen werden ignoriert. */
    fun all(): List<Source> = parse(text())

    fun enabled(): List<Source> = all().filter { it.enabled }

    /** Neuen Text prüfen und speichern; liefert die Fehlermeldungen (leer = gespeichert). */
    fun save(text: String): List<String> {
        val errors = validate(text)
        if (errors.isEmpty()) write(text.trimEnd() + "\n")
        return errors
    }

    private fun write(t: String) { file.parentFile?.mkdirs(); file.writeText(t) }

    companion object {
        private val P get() = ProviderData.PACKAGED
        /** Standard-Quellen – alle aus `providers.json` (`catalog_sources`), nicht aus dem Code. */
        val STATUS_URL: String get() = P.source("status").orEmpty()
        val README_URL: String get() = P.source("readme").orEmpty()
        val MNFST_DATA_URL: String get() = P.source("mnfst-data").orEmpty()
        val MNFST_README_URL: String get() = P.source("mnfst-readme").orEmpty()

        val DEFAULT_TEXT: String get() = """
            # CLAUDiA – Quellen des Free-LLM-Katalogs (eine je Zeile: <typ> <url>)
            # typ: status = JSON im Format von awesome-freellm-apis/status.json · data-json = JSON im Format von mnfst/awesome-free-llm-apis/data.json
            #      readme = Markdown (Tabelle „Base URLs & API Keys“ oder Abschnitte „### Anbieter“ + „Base URL: …“ + Modelltabelle)
            # URL: https://… oder lokale Datei file:///pfad/datei.json
            # Abschalten: Zeile mit # auskommentieren. Eigene Quellen einfach ergänzen. Ohne Quelle/offline: Cache providers.json.
        """.trimIndent() + "\n" + P.catalogSources.joinToString("") { (if (it.enabled) "" else "# ") + "${it.type} ${it.url}\n" }

        private val LINE = Regex("""^\s*(#\s*)?(status|readme|data-json)\s+(\S+)\s*$""", RegexOption.IGNORE_CASE)

        fun parse(text: String): List<Source> = text.lines().mapNotNull { l ->
            val m = LINE.matchEntire(l) ?: return@mapNotNull null
            val url = m.groupValues[3]
            if (!validUrl(url)) return@mapNotNull null
            Source(Type.values().first { it.keyword.equals(m.groupValues[2], true) }, url, enabled = m.groupValues[1].isEmpty())
        }

        fun validUrl(u: String) = u.startsWith("https://") || u.startsWith("file:/") || Regex("^http://(127\\.0\\.0\\.1|localhost)(:\\d+)?/").containsMatchIn(u)

        /** Fehler je Zeile (aktive Zeilen müssen `status|readme <url>` sein; Kommentare und Leerzeilen sind frei). */
        fun validate(text: String): List<String> = text.lines().withIndex().mapNotNull { (i, raw) ->
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("#")) return@mapNotNull null
            val m = LINE.matchEntire(l) ?: return@mapNotNull "Zeile ${i + 1}: erwartet „status <url>“, „readme <url>“ oder „data-json <url>“"
            if (!validUrl(m.groupValues[3])) "Zeile ${i + 1}: URL muss mit https:// oder file:/ beginnen (oder lokal http://127.0.0.1 sein)" else null
        }
    }
}
