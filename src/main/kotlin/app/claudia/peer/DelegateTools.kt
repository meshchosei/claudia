package app.claudia.peer

import app.claudia.tools.ConfirmRequest
import app.claudia.tools.Tool
import app.claudia.tools.ToolOutput
import app.claudia.tools.clip
import app.claudia.tools.int
import app.claudia.tools.params
import app.claudia.tools.str
import org.json.JSONArray
import org.json.JSONObject

/** Wartezeit je MCP-Aufruf (unter dem 60-s-Timeout des Clients). */
private const val SLICE_S = 45L

private fun result(peer: String, o: JSONObject): ToolOutput {
    val status = o.optString("status")
    return when (status) {
        "done" -> ToolOutput(clip("Ergebnis von Schwester-Instanz $peer (Teilauftrag ${o.optString("task_id")}):\n${o.optString("answer")}"))
        "failed" -> ToolOutput("Teilauftrag ${o.optString("task_id")} auf $peer fehlgeschlagen: ${o.optString("error")}", isError = true)
        else -> ToolOutput("Teilauftrag ${o.optString("task_id")} läuft noch auf $peer. Später mit delegate_result (instance=$peer, task_id=${o.optString("task_id")}) abholen.")
    }
}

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
 * Agent-Werkzeug: Teilauftrag an eine freie Schwester-Instanz übergeben und auf das Ergebnis warten. Ohne Rückfrage,
 * denn die Empfängerin lässt jede schreibende Aktion von ihrem Menschen bestätigen. Teilaufträge werden nicht
 * weiterdelegiert (keine Kreise, keine Ketten).
 */
class DelegateTaskTool(private val net: PeerNetwork, private val selfId: () -> String, private val inDelegatedRun: () -> Boolean) : Tool {
    override val name = "delegate_task"
    override val description = "Übergibt einen in sich geschlossenen Teilauftrag an eine freie Schwester-Instanz von CLAUDiA (eigenes Modell, eigener " +
        "Arbeitsordner, läuft parallel) und wartet auf ihr Ergebnis. Ohne instance wird die erste freie (ready) Instanz gewählt. " +
        "Ist sie nach wait_seconds nicht fertig, kommt die task_id zurück – dann delegate_result."
    override val parameters = params("task" to str("Teilauftrag, ohne Vorwissen verständlich (Ziel, Ordner, gewünschtes Ergebnis)"),
        "instance" to str("Instanz-ID der Schwester (optional)"), "wait_seconds" to int("Wartezeit auf das Ergebnis, Standard 300, höchstens 900"),
        required = listOf("task"))
    override fun confirmation(args: JSONObject): ConfirmRequest? = null

    override suspend fun run(args: JSONObject): ToolOutput {
        if (inDelegatedRun()) return ToolOutput("Dies ist selbst ein Teilauftrag – bitte selbst erledigen, nicht weiterdelegieren.", isError = true)
        val task = args.optString("task").trim()
        if (task.isEmpty()) return ToolOutput("task fehlt", isError = true)
        val wait = args.optLong("wait_seconds", 300).coerceIn(0, 900)
        if (net.peers.value.isEmpty()) runCatching { net.refresh() }
        val want = args.optString("instance").takeIf { it.isNotBlank() }
        val candidates = net.peers.value.filter { if (want != null) it.id == want else it.ready }
        if (candidates.isEmpty()) return ToolOutput(
            if (want != null) "Schwester-Instanz „$want“ nicht verbunden. Bekannt: ${net.peers.value.joinToString { "${it.id} (${it.status})" }.ifEmpty { "keine" }}"
            else "Keine freie Schwester-Instanz. Bekannt: ${net.peers.value.joinToString { "${it.id} (${it.status})" }.ifEmpty { "keine – weitere CLAUDiA starten" }}",
            isError = true)
        val errors = mutableListOf<String>()
        for (p in candidates) {
            val first = try {
                net.call(p.id, "delegate_task", JSONObject().put("task", task).put("from_instance", selfId())
                    .put("from_chain", JSONArray(listOf(selfId()))).put("wait_seconds", minOf(wait, SLICE_S)))
            } catch (e: Exception) { errors += "${p.id}: ${e.message}"; continue }
            return result(p.id, follow(net, p.id, first, (wait - SLICE_S).coerceAtLeast(0)))
        }
        return ToolOutput("Keine Schwester-Instanz hat übernommen – ${errors.joinToString("; ")}", isError = true)
    }
}

/** Agent-Werkzeug: Ergebnis eines übergebenen Teilauftrags abholen. */
class DelegateResultTool(private val net: PeerNetwork) : Tool {
    override val name = "delegate_result"
    override val description = "Holt Stand bzw. Ergebnis eines mit delegate_task an eine Schwester-Instanz übergebenen Teilauftrags."
    override val parameters = params("instance" to str("Instanz-ID der Schwester"), "task_id" to str("task_id aus delegate_task"),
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
