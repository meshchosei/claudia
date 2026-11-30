package app.claudia.llm

import app.claudia.core.Http
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Erreichbarkeit der Modelle über Zeit – dauerhaft in `~/.config/claudia/model_health.json`. Je Modell-Schlüssel
 * `consecutiveFailures` und `lastChecked`. Ein Erfolg setzt den Zähler auf 0, echte Nicht-Erreichbarkeit (404, 410,
 * Verbindungsfehler, Timeout, Modell nicht mehr gelistet) erhöht ihn um 1; Rate-Limits (429) und sonstige vorübergehende
 * Fehler ändern ihn nicht. Ab [STRIKES] Fehlversuchen gilt ein Modell als nicht erreichbar (★) und wird ausgelistet –
 * bis es wieder antwortet.
 */
class ModelHealth(val file: File, private val now: () -> Long = System::currentTimeMillis) {
    enum class Outcome { OK, DEAD, NEUTRAL }
    data class Entry(val consecutiveFailures: Int = 0, val lastChecked: Long = 0, val lastStatus: String? = null)

    private val entries = LinkedHashMap<String, Entry>()
    /** Zeitpunkt des letzten vollständigen Durchlaufs (0 = nie). */
    @Volatile var lastRun: Long = 0; private set

    init { load() }

    @Synchronized private fun load() {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return
        lastRun = o.optLong("last_run", 0)
        o.optJSONObject("models")?.let { m ->
            m.keySet().forEach { k -> m.optJSONObject(k)?.let { e -> entries[k] = Entry(e.optInt("consecutiveFailures", 0), e.optLong("lastChecked", 0), e.optString("lastStatus").ifBlank { null }) } }
        }
    }

    @Synchronized fun save() {
        val m = JSONObject()
        entries.forEach { (k, e) -> m.put(k, JSONObject().put("consecutiveFailures", e.consecutiveFailures).put("lastChecked", e.lastChecked).putOpt("lastStatus", e.lastStatus)) }
        runCatching { file.parentFile?.mkdirs(); file.writeText(JSONObject().put("last_run", lastRun).put("models", m).toString(2)) }
    }

    @Synchronized fun entry(key: String): Entry = entries[key] ?: Entry()
    fun failures(key: String): Int = entry(key).consecutiveFailures
    fun isDown(key: String): Boolean = failures(key) >= STRIKES
    @Synchronized fun downKeys(): Set<String> = entries.filterValues { it.consecutiveFailures >= STRIKES }.keys.toSet()

    /** Ergebnis einer Prüfung eintragen (nicht gespeichert – [save] bzw. [finishRun]). */
    @Synchronized fun record(key: String, outcome: Outcome, status: String? = null) {
        val e = entry(key)
        entries[key] = when (outcome) {
            Outcome.OK -> Entry(0, now(), status ?: "ok")
            Outcome.DEAD -> Entry(e.consecutiveFailures + 1, now(), status)
            Outcome.NEUTRAL -> e.copy(lastChecked = now(), lastStatus = status)
        }
    }

    @Synchronized fun finishRun() { lastRun = now(); save() }

    /** Zähler eines Anbieters zurücksetzen, deren Ausfälle nur an fehlender Anmeldung lagen (Key jetzt vorhanden). */
    @Synchronized fun resetAuthFailures(providerName: String): Boolean {
        val hit = entries.filter { (k, e) -> k.startsWith("$providerName:") && e.consecutiveFailures > 0 && e.lastStatus?.startsWith(AUTH_STATUS) == true }.keys
        hit.forEach { entries[it] = entries.getValue(it).copy(consecutiveFailures = 0, lastStatus = "Key eingetragen") }
        if (hit.isNotEmpty()) save()
        return hit.isNotEmpty()
    }

    /** Fällig nach [intervalDays] Tagen (0 = Aus); noch nie geprüft = fällig. */
    fun due(intervalDays: Int): Boolean = intervalDays > 0 && (lastRun == 0L || now() - lastRun >= intervalDays * DAY_MS)

    companion object {
        const val STRIKES = 3
        const val DAY_MS = 24L * 60 * 60 * 1000
        /** Wählbare Intervalle in Tagen (0 = Aus); Standard 30. */
        val INTERVALS = listOf(0, 7, 14, 30)
        const val DEFAULT_INTERVAL = 30

        /** Status-Text für „anonym, verlangt aber Anmeldung“ – wird zurückgesetzt, sobald ein Key für den Anbieter da ist. */
        const val AUTH_STATUS = "Anmeldung nötig"

        /**
         * HTTP-Ergebnis → Bewertung: 404/410/keine Verbindung zählen als Ausfall, bei [anonymous] Modellen (ohne Key) auch
         * 401/403 („sign in required“); 429 & Co. nie.
         */
        fun classify(status: Int?, anonymous: Boolean = false): Outcome = when (status) {
            null, 404, 410 -> Outcome.DEAD
            401, 403 -> if (anonymous) Outcome.DEAD else Outcome.NEUTRAL
            in 200..299 -> Outcome.OK
            else -> Outcome.NEUTRAL
        }
    }
}

/**
 * Netzschonende Prüfung aller Modelle: je Anbieter höchstens ein `GET /models` (Ergebnis für alle seine Modelle), zwischen
 * Anfragen [pauseMs] Pause. Ist ein anonymes Modell dort nicht gelistet, folgt ein minimaler Ping (`max_tokens = 1`).
 * Lokale CLI-Programme: Programmdatei vorhanden und ausführbar. Keys gehen nur an ihren Anbieter.
 */
class HealthChecker(private val http: Http, private val keyFor: (Provider) -> String?, private val pauseMs: Long = 300,
                    private val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }) {
    suspend fun run(models: List<LlmModel>, health: ModelHealth, progress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
        val lists = HashMap<String, Pair<Int?, Set<String>?>>()          // Anbieter → (Status, gelistete IDs)
        var first = true
        suspend fun pause() { if (!first) sleep(pauseMs); first = false }
        // Erst je Anbieter einmal /models abrufen. Antwortet KEIN Cloud-Anbieter, ist der Rechner offline –
        // dann zählt der Lauf für Cloud-Modelle nicht (sonst wäre nach drei Offline-Prüfungen alles ausgelistet).
        models.filter { it.provider.cli == null }.map { it.provider }.distinctBy { it.name }.forEach { p ->
            pause()
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { http.get("${p.baseUrl}/models", headers(p), timeoutMs = 8000) }
            lists[p.name] = r?.status to (if (r?.status == 200) runCatching { ids(r.body) }.getOrNull() else null)
        }
        val remote = models.map { it.provider }.filter { it.cli == null && !it.local }.distinctBy { it.name }
        val offline = remote.isNotEmpty() && remote.all { lists[it.name]?.first == null }
        models.forEachIndexed { i, m ->
            progress(i, models.size)
            val p = m.provider
            if (p.cli != null) {
                val ok = File(p.baseUrl).let { it.isFile && it.canExecute() }
                health.record(m.key, if (ok) ModelHealth.Outcome.OK else ModelHealth.Outcome.DEAD, if (ok) "Programm vorhanden" else "Programm fehlt")
                return@forEachIndexed
            }
            if (offline && !p.local) { health.record(m.key, ModelHealth.Outcome.NEUTRAL, "offline – nicht gewertet"); return@forEachIndexed }
            val (status, ids) = lists[p.name] ?: (null to null)
            val listed = ids?.let { m.id in it || m.id.removePrefix("models/") in it }
            when {
                // anonyme Modelle (ohne Key): minimaler Ping – eine öffentliche /models-Liste heißt nicht, dass Chat ohne Anmeldung geht
                (status == 200 || status == 401 || status == 403) && m.anonymous -> {
                    pause()
                    val body = JSONObject().put("model", m.id).put("max_tokens", 1).put("stream", false)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { http.post("${p.baseUrl}/chat/completions", body.toString(), headers(p), timeoutMs = 15_000) }
                    health.record(m.key, ModelHealth.classify(r?.status, anonymous = true), when (r?.status) {
                        null -> "keine Verbindung"; 401, 403 -> "${ModelHealth.AUTH_STATUS} (HTTP ${r.status})"; else -> "Ping HTTP ${r.status}" })
                }
                listed == true -> health.record(m.key, ModelHealth.Outcome.OK, "gelistet")
                // Liste lesbar, Modell fehlt darin → zurückgezogen (wie 404)
                listed == false -> health.record(m.key, ModelHealth.Outcome.DEAD, "nicht mehr gelistet")
                else -> health.record(m.key, ModelHealth.classify(status, m.anonymous),
                    if (m.anonymous && (status == 401 || status == 403)) "${ModelHealth.AUTH_STATUS} (HTTP $status)" else status?.let { "HTTP $it" } ?: "keine Verbindung")
            }
        }
        progress(models.size, models.size)
        health.finishRun()
    }

    private fun headers(p: Provider): Map<String, String> =
        if (p.local && p.name != Provider.FREELLMAPI_NAME) emptyMap() else keyFor(p)?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()

    private fun ids(body: String): Set<String> {
        val root = body.trim()
        val a = if (root.startsWith("[")) JSONArray(root) else JSONObject(root).let { it.optJSONArray("data") ?: it.optJSONArray("models") ?: JSONArray() }
        return (0 until a.length()).mapNotNull { i ->
            val o = a.opt(i)
            (if (o is JSONObject) o.optString("id").ifBlank { o.optString("name") } else o as? String)?.removePrefix("models/")?.takeIf { it.isNotBlank() }
        }.toSet()
    }
}
