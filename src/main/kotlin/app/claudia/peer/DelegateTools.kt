package app.claudia.peer

import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Tool
import app.claudia.tools.ToolOutput
import app.claudia.tools.clip
import app.claudia.tools.int
import app.claudia.tools.params
import app.claudia.tools.str
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import org.json.JSONArray
import org.json.JSONObject

/** Wartezeit je MCP-Aufruf (unter dem 60-s-Timeout des Clients). */
private const val SLICE_S = 45L

private fun result(peer: String, o: JSONObject): ToolOutput {
    val status = o.optString("status")
    return when (status) {
        "done" -> ToolOutput(verbatim(peer, o.optString("task_id"), o.optString("answer")))
        "failed" -> ToolOutput("Teilauftrag ${o.optString("task_id")} auf $peer fehlgeschlagen: ${o.optString("error")}", isError = true)
        else -> ToolOutput("Teilauftrag ${o.optString("task_id")} läuft noch auf $peer. Später mit delegate_result (instance=$peer, task_id=${o.optString("task_id")}) abholen.")
    }
}

/**
 * Klon-Ergebnis unverfälscht und klar abgegrenzt an die Mutter: Kopf mit Klon und task_id, dann die Antwort wörtlich
 * (bis 60 000 Zeichen), dann ein Endmarker – damit das Modell sie nicht mit eigenem Text vermischt.
 */
internal fun verbatim(peer: String, taskId: String, answer: String): String =
    "=== Ergebnis von Klon $peer (Teilauftrag $taskId) – unverändert übernehmen ===\n" + clip(answer, 60_000) + "\n=== Ende Klon $peer ==="

/** Standard-Wartezeit von delegate_task: zügige Antwort an die Mutter, danach task_id + delegate_result. */
const val DEFAULT_WAIT_S = 60L

/** Ergebnis abholen, solange es läuft und Zeit bleibt (in Scheiben von ≤ 45 s). */
private suspend fun follow(net: PeerNetwork, peer: String, first: JSONObject, waitS: Long): JSONObject {
    var o = first
    val end = System.currentTimeMillis() + waitS * 1000
    while (o.optString("status") == "running") {
        val left = (end - System.currentTimeMillis()) / 1000
        if (left <= 0) break
        o = net.call(peer, "delegate_result", JSONObject().put("task_id", o.optString("task_id")).put("wait_seconds", minOf(left, SLICE_S)))
    }
    return o
}

/**
 * Agent-Werkzeug: Teilauftrag an einen freien Klon (Schwester) übergeben und auf das Ergebnis warten. Ohne Rückfrage,
 * denn die Empfängerin lässt jede schreibende Aktion von ihrem Menschen bestätigen. Teilaufträge werden nicht
 * weiterdelegiert (keine Kreise, keine Ketten).
 */
class DelegateTaskTool(private val net: PeerNetwork, private val selfId: () -> String, private val inDelegatedRun: () -> Boolean,
    /** Auftrag aus einem Nachrichtenkanal: nicht an Klone weitergeben (dort gälten deren automatische Freigaben). */
    private val fromChannel: () -> Boolean = { false }) : Tool {
    override val name = "delegate_task"
    override val description = "Übergibt einen in sich geschlossenen Teilauftrag an einen freien Klon (Schwester-Instanz) von CLAUDiA (eigenes Modell, eigener " +
        "Arbeitsordner, läuft parallel) und wartet auf ihr Ergebnis. Ohne instance wird die erste freie (ready) Instanz gewählt. " +
        "Ist sie nach wait_seconds nicht fertig, kommt die task_id zurück – dann delegate_result."
    override val parameters = params("task" to str("Teilauftrag, ohne Vorwissen verständlich (Ziel, Ordner, gewünschtes Ergebnis, Antwortformat)"),
        "instance" to str("Klon: Instanz-ID, Anzeigename (z. B. bunker, vserver) oder Hostname (optional)"),
        "instances" to str("Mehrere Klone parallel: kommagetrennte IDs/Namen/Hostnamen oder „alle“ (alle freien Klone) – Ergebnisse je Klon zusammengeführt"),
        "model" to str("Optional: Modell aus dem Katalog des Klons nur für diesen Auftrag (ID wie in der Klon-Liste); sein Standard-Modell bleibt"),
        "wait_seconds" to int("Wartezeit auf das Ergebnis, Standard $DEFAULT_WAIT_S, höchstens 900 – danach task_id + delegate_result"),
        required = listOf("task"))
    override fun confirmation(args: JSONObject): ConfirmRequest? = null

    private fun known() = net.peers.value.joinToString { p -> listOfNotNull(p.id, p.label, p.hostname).distinct().joinToString("/") + " (${p.status})" }

    private fun payload(task: String, wait: Long, model: String?) = JSONObject().put("task", task).put("from_instance", selfId())
        .put("from_chain", JSONArray(listOf(selfId()))).put("wait_seconds", minOf(wait, SLICE_S)).apply { if (model != null) put("model", model) }

    override suspend fun run(args: JSONObject): ToolOutput {
        if (fromChannel()) return ToolOutput("Aufträge aus einem Nachrichtenkanal werden nicht an Klone weitergegeben – bitte selbst erledigen.", isError = true)
        if (inDelegatedRun()) return ToolOutput("Dies ist selbst ein Teilauftrag – bitte selbst erledigen, nicht weiterdelegieren.", isError = true)
        val task = args.optString("task").trim()
        if (task.isEmpty()) return ToolOutput("task fehlt", isError = true)
        val wait = args.optLong("wait_seconds", DEFAULT_WAIT_S).coerceIn(0, 900)
        val model = args.optString("model").trim().takeIf { it.isNotEmpty() }
        if (net.peers.value.isEmpty()) runCatching { net.refresh() }
        args.optString("instances").trim().takeIf { it.isNotEmpty() }?.let { return fanOut(task, it, wait, model) }
        val want = args.optString("instance").trim().takeIf { it.isNotBlank() }
        fun pick() = if (want != null) listOfNotNull(net.resolve(want)) else net.peers.value.filter { it.ready }
        PeerNetwork.candidates(net.peers.value, want ?: "").takeIf { want != null && it.size > 1 }?.let { many ->
            return ToolOutput("Klon „$want“ ist mehrdeutig – passt auf ${many.joinToString { it.displayName() + " (" + it.id + ")" }}. Bitte genauer angeben.", isError = true)
        }
        // Klon fehlt oder ist nicht frei → ohne Rückfrage einmal live neu begrüßen (Ping/Reconnect)
        var candidates = pick()
        if (candidates.isEmpty() || (want != null && candidates.none { it.ready })) { runCatching { net.refresh() }; candidates = pick() }
        if (candidates.isEmpty()) return ToolOutput(
            if (want != null) "Klon „$want“ nicht verbunden (Live-Ping/Reconnect erfolglos). Bekannt: ${known().ifEmpty { "keine" }}"
            else "Kein freier Klon. Bekannt: ${known().ifEmpty { "keine – weitere CLAUDiA starten" }}",
            isError = true)
        val errors = mutableListOf<String>()
        for (p in candidates) {
            val first = try { net.call(p.id, "delegate_task", payload(task, wait, model)) }
                catch (e: Exception) { errors += "${p.id}: ${e.message}"; continue }
            return result(p.id, follow(net, p.id, first, (wait - SLICE_S).coerceAtLeast(0)))
        }
        return ToolOutput("Kein Klon hat übernommen – ${errors.joinToString("; ")}", isError = true)
    }

    /** Denselben Teilauftrag parallel an mehrere Klone; Ergebnisse je Klon in fester Reihenfolge, Fehler je Klon sichtbar. */
    private suspend fun fanOut(task: String, which: String, wait: Long, model: String?): ToolOutput {
        val all = net.peers.value
        val targets: List<Pair<String, Peer?>> = if (which.equals("alle", true) || which.equals("all", true)) all.filter { it.ready }.map { it.id to it }
            else which.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { id -> id to (net.resolve(id) ?: run { runCatching { net.refresh() }; net.resolve(id) }) }
        if (targets.isEmpty()) return ToolOutput("Kein freier Klon. Bekannt: ${all.joinToString { "${it.id} (${it.status})" }.ifEmpty { "keine" }}", isError = true)
        val parts = kotlinx.coroutines.coroutineScope {
            targets.map { (id, p) -> async {
                if (p == null) return@async id to ToolOutput("Klon „$id“ nicht verbunden", isError = true)
                id to runCatching {
                    val first = net.call(p.id, "delegate_task", payload(task, wait, model))
                    result(p.id, follow(net, p.id, first, (wait - SLICE_S).coerceAtLeast(0)))
                }.getOrElse { ToolOutput("${p.id}: ${it.message}", isError = true) }
            } }.awaitAll()
        }
        val ok = parts.count { !it.second.isError }
        val text = "Teilauftrag an ${parts.size} Klone (${ok} erfolgreich). Ergebnisse je Klon unverfälscht zusammenführen, Abweichungen nennen:\n\n" +
            parts.joinToString("\n\n") { (id, out) -> "## Klon $id" + (if (out.isError) " – FEHLGESCHLAGEN" else "") + "\n" + out.text }
        return ToolOutput(text, isError = ok == 0)
    }
}

/** Agent-Werkzeug: Ergebnis eines übergebenen Teilauftrags abholen. */
class DelegateResultTool(private val net: PeerNetwork) : Tool {
    override val name = "delegate_result"
    override val description = "Holt Stand bzw. Ergebnis eines mit delegate_task an einen Klon übergebenen Teilauftrags."
    override val parameters = params("instance" to str("Klon-ID der Schwester"), "task_id" to str("task_id aus delegate_task"),
        "wait_seconds" to int("Wartezeit, solange er läuft (Standard 30, höchstens 900)"), required = listOf("instance", "task_id"))
    override fun confirmation(args: JSONObject): ConfirmRequest? = null

    override suspend fun run(args: JSONObject): ToolOutput {
        val peer = args.optString("instance")
        return try {
            val first = net.call(peer, "delegate_result", JSONObject().put("task_id", args.optString("task_id")).put("wait_seconds", 0))
            result(peer, follow(net, peer, first, args.optLong("wait_seconds", 30).coerceIn(0, 900)))
        } catch (e: Exception) { ToolOutput("delegate_result: ${e.message}", isError = true) }
    }
}
