package app.claudia

import app.claudia.agent.HistoryEvent
import app.claudia.i18n.tr
import kotlinx.coroutines.launch
import org.json.JSONObject

// Mutter-Rolle, LAN-Modus, Remote-Klone und Handshake.

/** Rumpf von [Claudia.motherInfo]. */
internal fun Claudia.motherInfoImpl(): String? {
    if (isMother) return tr("diese Instanz · Port {0}", server.actualPort)
    motherLock?.holder()?.let { return tr("{0} · Port {1} (dieser Rechner)", it.id, it.port) }
    app.claudia.peer.MotherLock(app.claudia.peer.MotherLock.defaultFile()).takeIf { motherLock == null }?.holder()?.let { return tr("{0} · Port {1} (dieser Rechner)", it.id, it.port) }
    lan.found.value.firstOrNull { it.sameTeam && it.announce.mother }?.let { return tr("{0} · {1} (LAN)", it.announce.host, it.id) }
    return null
}

/** Rumpf von [Claudia.takeMother]. */
internal fun Claudia.takeMotherImpl(): Boolean {
    if (isMother) return true
    val lk = motherLock ?: return false
    if (!lk.tryAcquire(app.claudia.peer.MotherLock.Info(instances.selfId, ProcessHandle.current().pid(), server.actualPort, System.currentTimeMillis()))) return false
    motherSince = System.currentTimeMillis()
    _role.value = app.claudia.peer.Role.MOTHER
    history.add(HistoryEvent.Kind.SYSTEM, tr("Diese Instanz ist jetzt die Mutter (Admin-Rechte)."))
    runCatching { lan.send() }
    return true
}

/** Rumpf von [Claudia.transferMother]. */
internal suspend fun Claudia.transferMotherImpl(peerId: String) {
    requireMother()
    releaseMother()
    val r = runCatching { peers.call(peerId, "claudia_take_mother", JSONObject().put("from", instances.selfId)) }
    if (r.isFailure || r.getOrNull()?.optBoolean("ok") != true) {
        takeMother()
        error(tr("Übergabe an {0} fehlgeschlagen: {1}", peerId, r.exceptionOrNull()?.message ?: r.getOrNull()?.optString("error").orEmpty()))
    }
    history.add(HistoryEvent.Kind.SYSTEM, tr("Mutter-Rolle an {0} übergeben", peerId))
}

/** Rumpf von [Claudia.checkLanMother]. */
internal fun Claudia.checkLanMotherImpl(list: List<app.claudia.peer.LanInstance>) {
    if (!isMother) return
    val older = list.firstOrNull { it.sameTeam && it.announce.mother && it.id != instances.selfId &&
        (it.announce.since < motherSince || (it.announce.since == motherSince && it.id < instances.selfId)) } ?: return
    releaseMother()
    history.add(HistoryEvent.Kind.SYSTEM, tr("Im LAN ist bereits eine Mutter aktiv ({0}) – diese Instanz läuft als Schwester.", older.announce.host))
}

/** Rumpf von [Claudia.extraTargets]. */
internal fun Claudia.extraTargetsImpl(): List<app.claudia.peer.PeerTarget> {
    val local = instances.others().map { it.id }.toSet()
    val t = team()
    val lanTeam = if (t == null) emptyList() else lan.found.value.filter { it.sameTeam && it.id !in local }
        .map { app.claudia.peer.PeerTarget(it.url, t.token, app.claudia.peer.PeerKind.LAN, it.id, it.announce.host) }
    val secure = secureClones.list.value.map { it.url }.toSet()
    return lanTeam + remotes.list.value.map { app.claudia.peer.PeerTarget(it.url, it.token,
        if (it.url in secure) app.claudia.peer.PeerKind.SECURE else app.claudia.peer.PeerKind.REMOTE, label = it.name) }
}

/** Rumpf von [Claudia.setLanMode]. */
internal fun Claudia.setLanModeImpl(on: Boolean) {
    config.lanMode = on
    if (lock.active) return                                // abgesicherter Klon: Bindung nur über --bind-all
    if (!mcpServerWanted) return                           // Server abgeschaltet: gilt beim nächsten Einschalten
    runCatching { server.restart(); instances.register(server.actualPort, config.mcpToken) }
        .onFailure { history.add(HistoryEvent.Kind.ERROR, tr("MCP-Server nicht gestartet (Ports {0} belegt?): {1}", "${server.candidates.first()}..${server.candidates.last()}", it.message)) }
    history.add(HistoryEvent.Kind.SYSTEM, if (on) tr("LAN-Modus an: erreichbar unter {0} (Bearer-Token nötig)", lanUrl() ?: "0.0.0.0:${server.actualPort}")
        else tr("LAN-Modus aus: MCP-Server nur noch lokal (127.0.0.1)"))
    if (on) runCatching { lan.send() }
}

/** Rumpf von [Claudia.editRemote]. */
internal fun Claudia.editRemoteImpl(old: app.claudia.peer.RemoteInstance, host: String, port: Int): app.claudia.peer.RemoteInstance {
    requireMother()
    val r = app.claudia.peer.RemoteInstance.of(host, port, old.token, old.name).copy(addedMs = old.addedMs)
    if (r.url == old.url) return old
    require(remotes.list.value.none { it.url == r.url }) { tr("{0} ist schon eingetragen", r.url) }
    remotes.replace(old.url, r)
    secureClones.moved(old.url, r.host, r.port)
    history.add(HistoryEvent.Kind.SYSTEM, tr("Remote-Klon {0} geändert: {1}", r.name, r.url))
    scope.launch { runCatching { peers.refresh() } }
    return r
}

/** Rumpf von [Claudia.removeRemote]. */
internal fun Claudia.removeRemoteImpl(r: app.claudia.peer.RemoteInstance) {
    requireMother()
    remotes.remove(r.url)
    secureClones.list.value.filter { it.url == r.url }.forEach { closeTunnel(it); secureClones.remove(it.name) }
    peers.drop(r.url)
    history.add(HistoryEvent.Kind.SYSTEM, tr("Remote-Klon {0} entfernt", r.url))
    scope.launch { runCatching { peers.refresh() } }
}
