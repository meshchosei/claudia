package app.claudia

import app.claudia.Claudia.CloneBuildState
import app.claudia.agent.HistoryEvent
import app.claudia.core.SecureLock
import app.claudia.i18n.tr
import app.claudia.mcp.McpServer
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// Abgesicherte und lokale Klone: bauen, hochladen, prüfen, starten, stoppen.

/** Rumpf von [Claudia.buildSecureClone]. */
internal fun Claudia.buildSecureCloneImpl(name: String, expiry: app.claudia.peer.CloneBuild.Expiry, arch: String, deb: Boolean, out: File, now: Long, target: app.claudia.peer.CloneBuild.Target, portFree: (Int) -> Boolean, deployTo: String?, sshPort: String, sshKey: String, cleanOld: Boolean, handover: app.claudia.core.CloneHandover): Job? {
    if (_cloneBuild.value.running) return null
    val fail = { m: String -> _cloneBuild.value = CloneBuildState(error = m); null }
    if (!isMother) return fail(tr(MOTHER_ONLY))
    val id = runCatching { Headless.instanceId(name) }.getOrElse { return fail(tr("Name: mindestens 3 Zeichen (a–z, 0–9, -)")) }
    if (arch !in app.claudia.peer.CloneBuild.ARCHS) return fail(tr("Unbekannte Architektur: {0}", arch))
    if (deb && arch != "amd64") return fail(tr(".deb gibt es nur für amd64"))
    val src = app.claudia.peer.CloneBuild.sourceDir(config)
        ?: return fail(tr("CLAUDiA-Quellen mit {0} nicht gefunden – clone_source_dir in config.properties setzen", app.claudia.peer.CloneBuild.SCRIPT))
    val secret = SecureLock.newSecret()
    val expiresAt = expiry.at(now)
    val local = target == app.claudia.peer.CloneBuild.Target.LOCAL
    // Ablaufzeit nach dem Zeitlimit: vorziehen statt abweisen (sonst liefe die Bereinigung nie)
    val fitted = handover.fitTo(expiresAt, now)
    val moved = fitted.expiresAt.takeIf { it != handover.expiresAt }
    if (!fitted.isEmpty) {
        // ein lokaler Klon hat einen eigenen Konfigurationsordner (Kanäle ja), Wipe-Regeln gibt es dort nicht
        if (local && (!app.claudia.core.CloneExpiryParser.unlimited(fitted.expiresAt) || fitted.wipePin.isNotBlank())) return fail(tr("Selbstbereinigung gibt es nur für Server-Klone"))
        fitted.problem(config, expiresAt, now)?.let { return fail(it) }
        if (!local && !File(src, app.claudia.peer.CloneBuild.SCRIPT).readText().contains("CLONE_CONFIG"))
            return fail(tr("Die CLAUDiA-Quellen sind zu alt für die Kanal-Übergabe – aktualisieren oder Auswahl leeren"))
    }
    // ältere Vorlagen würden beim Einspielen des bloßen Namens die Kanäle auf dem Server löschen
    val takesName = local || File(src, app.claudia.peer.CloneBuild.SCRIPT).readText().contains(app.claudia.core.CloneDisplayName.KEY)
    if (!takesName && fitted.displayName.isNotBlank()) return fail(tr("Die CLAUDiA-Quellen sind zu alt für den Rufnamen – aktualisieren oder „Klon-Name“ wählen"))
    val named = fitted.copy(displayName = app.claudia.core.CloneDisplayName.resolve(fitted.displayName, id))
    val previous = secureClones.list.value.firstOrNull { it.name == id }?.takeIf { it.local == local }
    // lokal: Klon läuft hier direkt auf 47930 … (eigener Bereich, getrennt von Mutter/Schwestern 47920..47929) und wird ohne Tunnel unter 127.0.0.1:<port> eingetragen
    val localPort = previous?.localPort ?: if (local) secureClones.nextDirectPort(
        (listOf(server.actualPort) + instances.all().map { it.port } + remotes.list.value.filter { it.host == "127.0.0.1" }.map { it.port }).toSet(), portFree)
        else secureClones.nextLocalPort()
    val sshTarget = deployTo?.trim()?.takeIf { it.isNotEmpty() && !local }?.let {
        val d = app.claudia.peer.CloneBuild.sshDest(it, sshPort, sshKey)
            ?: return fail(tr("SSH-Ziel ungültig: {0} (z. B. root@server, Port 1–65535)", listOf(it, sshPort, sshKey).filter(String::isNotBlank).joinToString(" · ")))
        if (d.key != null && !File(d.key).canRead()) return fail(tr("SSH-Schlüssel nicht gefunden oder nicht lesbar: {0}", d.key))
        d
    }
    val cmd = app.claudia.peer.CloneBuild.command(src, id, expiresAt, arch, deb, out, if (local) localPort else 47920)
    _cloneBuild.value = CloneBuildState(running = true, log = listOfNotNull(tr("Baue claudia-clone-{0} ({1}) …", id, arch),
        moved?.let { tr("Selbstbereinigung auf {0} vorgezogen – eine Minute vor dem Zeitlimit des Klons", app.claudia.core.CloneExpiryParser.describe(it).orEmpty()) }))
    return scope.launch(Dispatchers.IO) {
        val packages = mutableListOf<String>()
        var seed: File? = null
        val code = runCatching {
            seed = if (local || (fitted.isEmpty && !takesName)) null else named.writeSeed(config)
            val env = mapOf("CLONE_SECRET" to secret) + listOfNotNull(seed?.let { "CLONE_CONFIG" to it.path })
            cloneRunner.run(cmd, env, src) { line ->
                if (line.startsWith("PAKET: ")) packages += line.removePrefix("PAKET: ").trim()
                if (!line.startsWith("SCHLÜSSEL")) _cloneBuild.update { it.copy(log = (it.log + line).takeLast(40)) }
            }
        }.getOrElse { _cloneBuild.update { s -> s.copy(log = s.log + (it.message ?: it.toString())) }; -1 }
        seed?.delete()
        if (code != 0 || packages.isEmpty()) {
            _cloneBuild.update { it.copy(running = false, error = tr("Bau fehlgeschlagen (Exit-Code {0})", code)) }
            return@launch
        }
        val c = app.claudia.peer.SecureClone(id, secret, expiresAt, arch, localPort, remotePort = if (local) localPort else 47920,
            packages = packages, createdMs = now, local = local,
            spec = app.claudia.peer.CloneSpec(expiry, deb, handover))
        secureClones.list.value.firstOrNull { it.name == id }?.let { old -> remotes.remove(old.url) }
        secureClones.add(c)
        remotes.add(app.claudia.peer.RemoteInstance("127.0.0.1", c.localPort, secret, if (local) "${c.pkg} (lokal)" else "${c.pkg} (SSH-Tunnel)"))
        history.add(HistoryEvent.Kind.SYSTEM, tr("Abgesicherter Klon {0} gebaut: {1} · Tunnel: {2}", c.pkg, packages.joinToString(), c.sshCommand))
        if (sshTarget == null) { _cloneBuild.update { it.copy(running = false, done = c) }; return@launch }
        _cloneBuild.update { it.copy(done = c) }
        // Ziel merken: kopierbare Tunnel-/Dienst-Befehle ohne <nutzer>-Platzhalter
        val target = c.copy(tunnelTarget = sshTarget.target, sshPort = sshTarget.port ?: 0).also { secureClones.add(it) }
        _cloneBuild.update { it.copy(done = target) }
        val result = deploySecureClone(target, packages, sshTarget, src, cleanOld)
        _cloneBuild.update { it.copy(running = false, deployed = result.getOrNull(), error = result.exceptionOrNull()?.message) }
    }
}

/**
 * Direkt-Upload nach dem Bau: Zielordner per ssh anlegen, `.tar.gz` per scp hochladen, entpacken, Dienst installieren und
 * starten (install-service.sh: `enable --now` + Health-Check), Hintergrund-Tunnel öffnen, prüfen, ob der lokale Tunnel-Port
 * erreichbar ist, dann bis zu ~20 s auf die Antwort des Klons über den Tunnel warten. Weicht der Klon auf dem Server auf einen
 * Ausweich-Port aus (`PORT:` der Installation), zeigt der Tunnel dorthin. Jeder Schritt und jede ssh/scp-Ausgabezeile landet im
 * Bau-Protokoll; im Fehlerfall nennt die Meldung Schritt, Exit-Code, letzte Zeile und Hinweis.
 */
internal suspend fun Claudia.deploySecureClone(built: app.claudia.peer.SecureClone, packages: List<String>, dest: app.claudia.peer.SshDest, dir: File, cleanOld: Boolean): Result<String> = runCatching {
    var c = built
    val tar = packages.map(::File).firstOrNull { it.name.endsWith(".tar.gz") } ?: error(tr("Kein .tar.gz-Paket zum Hochladen gebaut"))
    if (!tar.isFile) error(tr("Paket {0} nicht gefunden", tar.path))
    val target = dest.label
    val log = File.createTempFile("claudia-tunnel-", ".log").apply { deleteOnExit() }
    val labels = listOf(tr("Verbinde mit {0} und lege ~/{1} an …", target, app.claudia.peer.CloneBuild.REMOTE_DIR),
        tr("Lade {0} nach {1} hoch …", tar.name, target), tr("Entpacke, installiere und starte Dienst {0} …", c.pkg),
        tr("Öffne Tunnel 127.0.0.1:{0} → {1}:{2} …", c.localPort, target, c.remotePort))
    val steps = app.claudia.peer.CloneBuild.deployCommands(c, tar, dest, log, cleanOld)
    steps.forEachIndexed { i, planned ->
        // Tunnel erst nach der Installation festlegen – zum tatsächlichen Port des Klons
        val cmd = if (i == steps.lastIndex) app.claudia.peer.CloneBuild.deployCommands(c, tar, dest, log, cleanOld)[i] else planned
        _cloneBuild.update { it.copy(log = (it.log + labels[i]).takeLast(40)) }
        // alter Tunnel desselben Klons (gleicher lokaler Port) blockiert sonst ExitOnForwardFailure
        if (i == steps.lastIndex) stopOldTunnels(c.localPort)
        val out = mutableListOf<String>()
        // install-service.sh gibt das Token aus – im Protokoll der Mutter nie im Klartext (sie kennt es ohnehin)
        val code = runCatching { cloneRunner.run(cmd, emptyMap(), dir) { raw -> val line = raw.replace(c.secret, "<Token wie gespeichert>")
            out += line; _cloneBuild.update { it.copy(log = (it.log + line).takeLast(40)) } } }
            .getOrElse { e -> out += (e.message ?: e.toString()); -1 }
        if (code != 0) {
            val last = out.map(String::trim).lastOrNull { it.isNotEmpty() }
            val hint = app.claudia.peer.CloneBuild.diagnose(out)?.let(::tr)
                ?: tr("SSH-Schlüssel für {0} eingerichtet? sudo ohne Passwort?", target)
            val msg = tr("Direkt-Upload: Schritt {0}/{1} ({2}) fehlgeschlagen (Exit-Code {3})", i + 1, steps.size,
                tr(app.claudia.peer.CloneBuild.DEPLOY_STEPS[i]), code) + (last?.let { ": $it" } ?: "") + " – " + hint
            history.add(HistoryEvent.Kind.SYSTEM, tr("Direkt-Upload {0} → {1}: {2}", c.pkg, target, msg))
            error(msg)
        }
        if (i == 2) app.claudia.peer.CloneBuild.installedPort(out)?.takeIf { it != c.remotePort }?.let { p ->
            _cloneBuild.update { it.copy(log = (it.log + tr("Klon lauscht auf Ausweich-Port {0} – Tunnel zeigt dorthin", p)).takeLast(40)) }
            c = c.copy(remotePort = p).also { secureClones.add(it); _cloneBuild.update { s -> s.copy(done = it) } }
        }
    }
    // lokaler Tunnel-Port der Mutter muss jetzt offen sein – sonst hängt der Klon nur scheinbar
    var tunnelUp = false
    for (attempt in 1..maxOf(1, minOf(deployWaitTries, 10))) { if (tunnelProbe(c.localPort)) { tunnelUp = true; break }; kotlinx.coroutines.delay(500) }
    if (!tunnelUp) {
        val msg = tr("Direkt-Upload: Dienst läuft, aber der Tunnel-Port 127.0.0.1:{0} ist nicht erreichbar – Tunnel von Hand: {1}", c.localPort, c.sshCommand)
        history.add(HistoryEvent.Kind.SYSTEM, tr("Direkt-Upload {0} → {1}: {2}", c.pkg, target, msg))
        error(msg)
    }
    val r = app.claudia.peer.RemoteInstance("127.0.0.1", c.localPort, c.secret, "${c.pkg} (SSH-Tunnel)")
    var ok = false
    for (attempt in 1..deployWaitTries) { if (testRemote(r).isSuccess) { ok = true; break }; kotlinx.coroutines.delay(1000) }
    runCatching { peers.refresh() }
    val msg = if (ok) tr("✓ {0} läuft auf {1} und ist über den Tunnel verbunden.", c.pkg, target)
        else tr("Hochgeladen und gestartet – der Klon antwortet über den Tunnel (noch) nicht; „Prüfen“ in der Klon-Liste.")
    history.add(HistoryEvent.Kind.SYSTEM, tr("Direkt-Upload {0} → {1}: {2}", c.pkg, target, msg))
    msg
}

/**
 * Beendet eigene, noch laufende `ssh -f … -L <port>:127.0.0.1:…`-Tunnel auf [localPort] (vor einem neuen Tunnel und beim
 * Löschen eines Klons). Rückgabe = Anzahl. Tests setzen [TUNNELS_CHILDREN_ONLY], damit sie nie echte Tunnel treffen.
 */
internal fun Claudia.stopOldTunnels(localPort: Int): Int = runCatching {
    val me = ProcessHandle.current().info().user().orElse(null)
    val processes = if (java.lang.Boolean.getBoolean(TUNNELS_CHILDREN_ONLY)) ProcessHandle.current().descendants() else ProcessHandle.allProcesses()
    processes.filter { p ->
        val info = p.info()
        val args = info.arguments().orElse(null)?.toList() ?: return@filter false
        info.command().orElse("").endsWith("/ssh") && (me == null || info.user().orElse(null) == me) &&
            args.zipWithNext().any { (a, b) -> a == "-L" && b.startsWith("$localPort:127.0.0.1:") }
    }.toList().count { it.destroy() }
}.getOrDefault(0)

/** Beim Löschen eines SSH-Tunnel-Klons den lokalen Tunnel beenden, damit sein Port frei wird. */
internal fun Claudia.closeTunnel(c: app.claudia.peer.SecureClone) {
    // lokale Test-Klone und direkt per IP erreichte Klone haben keinen Tunnel
    if (c.local || !isLoopback(c.host)) return
    if (stopOldTunnels(c.localPort) > 0) history.add(HistoryEvent.Kind.SYSTEM, tr("SSH-Tunnel auf 127.0.0.1:{0} beendet", c.localPort))
}

/** Rumpf von [Claudia.probeClone]. */
internal fun Claudia.probeCloneImpl(port: Int, token: String, host: String): Boolean {
    if (port !in 1..65535 || (isLoopback(host) && server.running && port == server.actualPort)) return false
    val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize").put("params", JSONObject()
        .put("protocolVersion", "2025-03-26").put("capabilities", JSONObject()).put("clientInfo", JSONObject().put("name", "claudia-probe").put("version", AppVersion.NAME)))
    val r = runCatching { http.post(app.claudia.peer.RemoteInstance(host, port, token).url, body.toString(), mapOf("Authorization" to "Bearer $token",
        "Accept" to "application/json, text/event-stream", "Content-Type" to "application/json", McpServer.PROBE_HEADER to "1"), timeoutMs = PROBE_TIMEOUT_MS) }.getOrNull()
    return r != null && r.status in 200..299
}

/** Rumpf von [Claudia.relocateClone]. */
internal suspend fun Claudia.relocateCloneImpl(r: app.claudia.peer.RemoteInstance): app.claudia.peer.RemoteInstance? = withContext(Dispatchers.IO) {
    if (!isLoopback(r.host) || r.token == config.mcpToken) return@withContext null      // Schwestern mit gemeinsamem Token: über das Instanz-Verzeichnis
    if (probeClone(r.port, r.token, r.host)) return@withContext null
    // nicht absuchen: andere eingetragene lokale Klone und registrierte Schwester-Instanzen (gemeinsames Token, nie dieser Klon)
    val taken = (remotes.list.value.filter { it.url != r.url && isLoopback(it.host) }.map { it.port } + instances.all().map { it.port }).toSet()
    val found = cloneScanPorts.firstOrNull { p -> p != r.port && p !in taken && probeClone(p, r.token, r.host) } ?: return@withContext null
    val moved = r.copy(port = found)
    if (remotes.list.value.any { it.url == moved.url }) return@withContext null
    remotes.replace(r.url, moved)
    secureClones.moved(r.url, r.host, found)
    history.add(HistoryEvent.Kind.SYSTEM, tr("Klon {0} läuft jetzt auf Port {1} (vorher {2}) – Eintrag automatisch aktualisiert", r.name, found, r.port))
    moved
}

/** Rumpf von [Claudia.startLocalClone]. */
internal fun Claudia.startLocalCloneImpl(name: String, waitMs: Long): Job? {
    requireMother()
    val c = localClone(name) ?: return null
    cloneNote(name, tr("Starte …"))
    return scope.launch(Dispatchers.IO) {
        val err = localClones.start(c, config)
        if (err != null) { cloneNote(name, "✕ " + tr(err)); return@launch }
        val end = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < end && !app.claudia.peer.CloneBuild.portOpen(c.localPort)) delay(300)
        val up = app.claudia.peer.CloneBuild.portOpen(c.localPort)
        localClones.noteLog(c, if (up) "Läuft auf 127.0.0.1:${c.localPort}" else "Keine Antwort auf Port ${c.localPort} – Log oben prüfen")
        runCatching { peers.refresh() }
        cloneNote(name, if (up) null else "✕ " + tr("Klon antwortet nicht – siehe Klon-Log"))
    }
}

/** Rumpf von [Claudia.stopLocalClone]. */
internal fun Claudia.stopLocalCloneImpl(name: String): Job? {
    requireMother()
    val c = localClone(name) ?: return null
    cloneNote(name, tr("Stoppe …"))
    return scope.launch(Dispatchers.IO) {
        val err = localClones.stop(c)
        peers.drop(c.url); runCatching { peers.refresh() }
        cloneNote(name, err?.let { "✕ " + tr(it) })
    }
}

/** Rumpf von [Claudia.toggleCloneChannels]. */
internal fun Claudia.toggleCloneChannelsImpl(name: String, waitMs: Long): Job? {
    requireMother()
    val c = localClone(name)?.takeIf { it.spec != null } ?: return null
    val updated = localClones.withPaused(c, c.spec?.paused != true)
    secureClones.add(updated)
    val running = peers.peers.value.any { it.url == c.url }
    return scope.launch(Dispatchers.IO) {
        if (!running) { localClones.writeConfig(updated, config); localClones.noteLog(updated, if (updated.spec?.paused == true) "Kanäle pausiert" else "Kanäle fortgesetzt"); cloneNote(name, null); return@launch }
        localClones.noteLog(updated, if (updated.spec?.paused == true) "Kanäle pausiert – Neustart" else "Kanäle fortgesetzt – Neustart")
        localClones.stop(updated); peers.drop(updated.url)
        startLocalClone(name, waitMs)?.join()
    }
}
