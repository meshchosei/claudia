package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Start und Beenden, eigener MCP-Server.

/** Rumpf von [Claudia.start]. */
internal fun Claudia.startImpl() {
    if (armSelfWipe()) return                              // Ablaufzeit schon erreicht: nichts mehr starten
    runCatching { cliBackends.text() }                     // Vorlage cli_backends.txt anlegen, falls noch nicht da
    if (gui) runCatching { slash.seed() }                  // Erststart: Beispiel-Befehle /review, /status, /git-summary
    startServer()
    scope.launch {
        discoverModels()                                   // sofort mit Cache bzw. eingebauten Anbietern
        if (gui) checkStarter()                            // Erststart ohne Online-Keys → Starter-Paket anbieten
        // Live-Katalog im Hintergrund (nur mit freien Online-Quellen oder eigenem Key); neue/geänderte Anbieter → erneut erkennen
        if (config.onlineSources && withContext(Dispatchers.IO) { runCatching { catalog.refresh(::hasProviderKey) }.getOrDefault(false) }) {
            history.add(HistoryEvent.Kind.SYSTEM, tr("Free-LLM-Katalog aktualisiert: {0} nutzbare Anbieter", catalog.list().count { it.usable }) +
                (catalog.updatedAt?.let { tr(" · Stand {0}", it) } ?: ""))
            discoverModels()
        }
    }
    scope.launch { refreshWorkspace() }
    scope.launch { refreshMcp() }
    // gespeicherte MCP-Beobachtungen fortsetzen (Oberfläche und --headless); wartet selbst, bis die Server verbunden sind
    scope.launch {
        val n = runCatching { watchTool.resume() }.getOrDefault(0)
        if (n > 0) history.add(HistoryEvent.Kind.SYSTEM, tr("{0} MCP-Beobachtung(en) nach dem Neustart fortgesetzt", n))
    }
    startHealthSchedule()
    startScheduler()
    startCloneTasks()
    scope.launch { applyChannels() }
    // Mutter: eingetragene Klone sofort anpingen; lokale Klone auf neuem Port automatisch wiederfinden
    if (isMother) scope.launch { runCatching { reconnectClones() } }
    // abgesicherter Klon (Tarnkappe): grüßt niemanden – er wird nur von seiner CLAUDiA direkt angesprochen
    if (!lock.active) peerJob = scope.launch { while (isActive) { runCatching { peers.refresh() }; delay(peerIntervalMs) } }
    if (!lock.active) lan.start()                          // abgesicherter Klon: keine UDP-Broadcasts (Rechenzentrum)
    // Neue LAN-Instanzen melden; Team-Mitglieder sofort koppeln
    lanJob = scope.launch {
        var known = emptySet<String>()
        lan.found.collect { list ->
            checkLanMother(list)
            val fresh = list.filter { it.id !in known && instances.others().none { o -> o.id == it.id } }
            // nur neue, noch nicht gekoppelte Instanzen melden – gekoppelte/verbundene (und gleiches Team, das sofort
            // koppelt) erscheinen einheitlich als „Klon … verbunden (LAN · …)“
            fresh.filter { !it.sameTeam && !lanPaired(it) }.forEach {
                history.add(HistoryEvent.Kind.SYSTEM, tr("CLAUDiA im LAN gefunden: {0} ({1}){2}", it.announce.host, it.address, ""))
            }
            known = list.map { it.id }.toSet()
            if (fresh.any { it.sameTeam }) runCatching { peers.refresh() }
        }
    }
}

/** Rumpf von [Claudia.startServer]. */
internal fun Claudia.startServerImpl(): Boolean {
    if (!mcpServerWanted) return false
    runCatching { server.start() }.onFailure {
        history.add(HistoryEvent.Kind.ERROR, tr("MCP-Server nicht gestartet (Ports {0} belegt?): {1}", "${server.candidates.first()}..${server.candidates.last()}", it.message))
        return false
    }
    motherLock?.update(app.claudia.peer.MotherLock.Info(instances.selfId, ProcessHandle.current().pid(), server.actualPort, motherSince))
    // abgesicherter Klon: Schlüssel nicht ins Instanz-Verzeichnis schreiben
    if (!lock.active) runCatching { instances.register(server.actualPort, config.mcpToken) }
    if (server.port != 0 && server.actualPort != server.port)
        history.add(HistoryEvent.Kind.SYSTEM, tr("MCP-Server auf Port {0} (Port {1} belegt – weiterer CLAUDiA-Klon läuft)", server.actualPort, server.port))
    return true
}

internal fun Claudia.applyMcpServerSetting() {
    if (mcpServerWanted) startServer() else { server.stop(); runCatching { instances.unregister() } }
    _mcpServerOn.value = mcpServerWanted
    runCatching { lan.send() }
}

/** Rumpf von [Claudia.shutdown]. */
internal fun Claudia.shutdownImpl() {
    // während der Selbstbereinigung nichts speichern; SIGTERM wartet, bis sie fertig ist
    if (wiping) { runCatching { wipeDone.await(60, java.util.concurrent.TimeUnit.SECONDS) }; return }
    kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(2_000) { channels.stopAll() } }
    // alle Tabs ins Archiv (nur der neue Teil); die Tabs selbst bleiben über den Neustart erhalten (tabs.json)
    _sessions.value.forEach { archiveTab(it, clear = !persistTabs) }; saveTabs()
    // Hintergrund-Tabs (v0.9.37): bisheriger Stand in named_tabs.json bzw. ins Archiv, dann Lauf beenden
    _background.value.forEach { s -> finalizeBackground(s); s.job?.cancel() }
    _sessions.value.forEach { it.job?.cancel() }; peerJob?.cancel(); lanJob?.cancel(); schedulerJob?.cancel(); cloneTaskJob?.cancel(); outboxJob?.cancel(); peerNotes.cancel()
    runCatching { motherLock?.release() }
    lan.stop(); runCatching { instances.unregister() }; server.stop()
}
