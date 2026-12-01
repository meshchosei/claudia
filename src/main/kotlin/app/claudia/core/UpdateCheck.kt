package app.claudia.core

import org.json.JSONObject

/**
 * Leise Update-Prüfung beim Start: einmal asynchron `releases/latest` von GitHub abfragen (Timeout 4 s). Fehler,
 * Offline-Betrieb, Rate-Limits oder unbekannte Antworten bleiben still – ein Hinweis erscheint nur bei einer neueren Version.
 * Die URL ist in `config.properties` als `update_url` änderbar (leer bzw. `off` = keine Prüfung).
 */
object UpdateCheck {
    const val DEFAULT_URL = "https://api.github.com/repos/meshchosei/claudia/releases/latest"
    const val TIMEOUT_MS = 4000L

    data class Release(val version: String, val url: String, val name: String)

    /** URL aus der Konfiguration; null = abgeschaltet. */
    fun url(config: Config): String? = (config["update_url"] ?: DEFAULT_URL).trim().takeIf { it.startsWith("https://") }

    /** Ergebnis einer Prüfung (für „Jetzt nach Updates suchen“). */
    sealed interface Status {
        /** Installierte Version ist die neueste (bzw. neuer als die veröffentlichte). */
        data class UpToDate(val current: String, val latest: String) : Status
        data class Available(val release: Release) : Status
        /** Keine Antwort, HTTP-Fehler, Rate-Limit oder unlesbare Antwort – [reason] in Klartext. */
        data class Unreachable(val reason: String) : Status
        /** Prüfung abgeschaltet (`update_url=off`). */
        data object Disabled : Status
    }

    /** Vollständige Prüfung gegen [url]; wirft nie (offline → [Status.Unreachable]). */
    fun status(http: Http, url: String?, current: String): Status {
        if (url == null) return Status.Disabled
        val r = runCatching { http.get(url, mapOf("Accept" to "application/vnd.github+json", "User-Agent" to "CLAUDiA-update-check"), TIMEOUT_MS) }.getOrNull()
            ?: return Status.Unreachable("keine Verbindung (offline?)")
        if (r.status == 404) return Status.Unreachable("noch keine Veröffentlichung gefunden (HTTP 404)")
        if (r.status == 403 || r.status == 429) return Status.Unreachable("GitHub-Abfragelimit erreicht (HTTP ${r.status}) – später erneut versuchen")
        if (r.status != 200) return Status.Unreachable("HTTP ${r.status}")
        val rel = parse(r.body) ?: return Status.Unreachable("unlesbare Antwort")
        return if (newer(rel.version, current)) Status.Available(rel) else Status.UpToDate(current, rel.version)
    }

    /** Neuere Version als [current]? Sonst (oder bei jedem Fehler) null – für die leise Prüfung beim Start. */
    fun check(http: Http, url: String, current: String): Release? = (status(http, url, current) as? Status.Available)?.release

    /** GitHub-Release-JSON → Version (aus `tag_name`, ohne führendes `v`), Link; Entwürfe und Vorabversionen zählen nicht. */
    fun parse(body: String): Release? = runCatching {
        val o = JSONObject(body)
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
        val tag = o.optString("tag_name").trim().removePrefix("v").removePrefix("V").ifBlank { return null }
        val link = o.optString("html_url").takeIf { it.startsWith("https://") } ?: return null
        Release(tag, link, o.optString("name").ifBlank { tag })
    }.getOrNull()

    /** Versionsvergleich „0.10 > 0.9“, „1.0.1 > 1.0“, „0.3 > 0.3-rc1“; unlesbare Versionen sind nie neuer. */
    fun newer(candidate: String, current: String): Boolean {
        val a = parts(candidate) ?: return false
        val b = parts(current) ?: return false
        for (i in 0 until maxOf(a.first.size, b.first.size)) {
            val x = a.first.getOrElse(i) { 0 }; val y = b.first.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        // gleiche Zahlen: eine Endversion ist neuer als eine Vorabversion (0.3 > 0.3-rc1)
        return a.second == null && b.second != null
    }

    private fun parts(v: String): Pair<List<Int>, String?>? {
        val m = Regex("""^v?(\d+(?:\.\d+)*)(?:[-+~](.+))?$""").matchEntire(v.trim()) ?: return null
        return m.groupValues[1].split('.').map { it.toIntOrNull() ?: return null } to m.groupValues[2].ifEmpty { null }
    }
}
