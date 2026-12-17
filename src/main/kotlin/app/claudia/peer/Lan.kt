package app.claudia.peer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Gemeinsames LAN-Team-Secret: Aus dem Passwort wird per HMAC-SHA256 ein Team-Schlüssel abgeleitet, daraus
 * (a) ein Team-Token, das jede Instanz des Teams zusätzlich als Bearer-Token akzeptiert, und
 * (b) ein Nachweis je Ankündigung (`team` im UDP-Paket), an dem andere Team-Mitglieder erkennen, dass der Absender
 * dasselbe Secret kennt – ohne dass Secret oder Token je im Broadcast stehen.
 */
class Team(secret: String) {
    init { require(secret.length >= MIN_LEN) { "Team-Secret zu kurz (mindestens $MIN_LEN Zeichen)" } }
    private val key: ByteArray = hmac(secret.toByteArray(), "claudia-team-key-v1")

    /** Bearer-Token für MCP zwischen Team-Mitgliedern (64 Hex-Zeichen). */
    val token: String = hex(hmac(key, "claudia-team-mcp-token-v1"))

    /** Nachweis für eine Ankündigung (32 Hex-Zeichen); mit Rolle ist auch sie abgesichert (nicht fälschbar). */
    fun proof(id: String, port: Int, ts: Long, role: String? = null, since: Long = 0): String =
        hex(hmac(key, "announce|$id|$port|$ts" + (role?.let { "|$it|$since" } ?: ""))).take(32)

    /** Nachweis prüfen (konstante Zeit). */
    fun verify(id: String, port: Int, ts: Long, proof: String?, role: String? = null, since: Long = 0): Boolean =
        proof != null && MessageDigest.isEqual(proof(id, port, ts, role, since).toByteArray(), proof.toByteArray())

    companion object {
        const val MIN_LEN = 8
        fun hmac(key: ByteArray, msg: String): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(msg.toByteArray()) }
        fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun of(secret: String?): Team? = secret?.takeIf { it.length >= MIN_LEN }?.let { Team(it) }
    }
}

/** Inhalt einer UDP-Ankündigung – bewusst ohne Token. */
data class LanAnnounce(val id: String, val host: String, val port: Int, val model: String?, val status: String, val ts: Long, val team: String? = null,
                       /** mother / sister / clone; `gone` = Abmeldung beim Beenden. [since] = Mutter seit (Epoch-ms). */
                       val role: String? = null, val since: Long = 0,
                       /** Klon nimmt aus privaten Netzen Anfragen ohne Token an (`--no-auth`) – Hinweis für „Verbinden“ ohne Token-Feld. */
                       val noAuth: Boolean = false) {
    val mother: Boolean get() = role == ROLE_MOTHER
    val gone: Boolean get() = role == ROLE_GONE
}

const val ROLE_MOTHER = "mother"
const val ROLE_SISTER = "sister"
const val ROLE_CLONE = "clone"
const val ROLE_GONE = "gone"

/**
 * UDP-Paketformat (JSON, höchstens [MAX_BYTES]): `{"magic":"claudia-lan/1","id","host","port","model","status","ts","team"?}`.
 * `team` = Nachweis des Team-Secrets ([Team.proof]); niemals Bearer-Token oder Secret.
 */
object LanPacket {
    const val MAGIC = "claudia-lan/1"
    const val PORT = 47930
    const val MAX_BYTES = 1024
    /** Ankündigungen älter/neuer als das gelten nicht (Uhrzeit-Abweichung, Wiederholung). */
    const val MAX_SKEW_MS = 120_000L
    private val HOST = Regex("[A-Za-z0-9._-]{1,64}")
    private val MODEL = Regex("[^\\u0000-\\u001f]{1,120}")

    fun encode(a: LanAnnounce, team: Team?): ByteArray = JSONObject().put("magic", MAGIC).put("id", a.id).put("host", a.host.take(64)).put("port", a.port)
        .putOpt("model", a.model?.take(120)).put("status", a.status).put("ts", a.ts).putOpt("team", team?.proof(a.id, a.port, a.ts, a.role, a.since))
        .putOpt("role", a.role).apply { if (a.since > 0) put("since", a.since); if (a.noAuth) put("no_auth", true) }
        .toString().toByteArray().also { require(it.size <= MAX_BYTES) { "Ankündigung zu groß" } }

    /** Paket prüfen und lesen; alles Fremde/Kaputte → null. */
    fun decode(bytes: ByteArray, len: Int = bytes.size): LanAnnounce? {
        if (len <= 0 || len > MAX_BYTES) return null
        val o = runCatching { JSONObject(String(bytes, 0, len, Charsets.UTF_8)) }.getOrNull() ?: return null
        if (o.optString("magic") != MAGIC) return null
        val id = o.optString("id").takeIf { it.matches(Regex("[a-z0-9-]{3,40}")) } ?: return null
        val port = o.optInt("port", -1).takeIf { it in 1..65535 } ?: return null
        val status = o.optString("status").takeIf { it == STATUS_READY || it == STATUS_BUSY } ?: return null
        val ts = o.optLong("ts", -1).takeIf { it > 0 } ?: return null
        return LanAnnounce(id, o.optString("host").takeIf { it.matches(HOST) } ?: "?", port, o.optString("model").takeIf { it.matches(MODEL) }, status, ts,
            o.optString("team").takeIf { it.matches(Regex("[0-9a-f]{32}")) },
            o.optString("role").takeIf { it in setOf(ROLE_MOTHER, ROLE_SISTER, ROLE_CLONE, ROLE_GONE) }, o.optLong("since").coerceAtLeast(0),
            noAuth = o.optBoolean("no_auth", false))
    }

    /** Stammt die Ankündigung von einem Team-Mitglied (gleiches Secret, Zeit im Fenster)? */
    fun sameTeam(a: LanAnnounce, team: Team?, nowMs: Long): Boolean =
        team != null && kotlin.math.abs(nowMs - a.ts) <= MAX_SKEW_MS && team.verify(a.id, a.port, a.ts, a.team, a.role, a.since)
}

/** Eine im LAN gefundene CLAUDiA-Instanz. */
data class LanInstance(val announce: LanAnnounce, val address: String, val sameTeam: Boolean, val lastSeenMs: Long) {
    val id: String get() = announce.id
    val url: String get() = "http://${if (':' in address) "[$address]" else address}:${announce.port}/mcp"
}

/**
 * Schlanke UDP-LAN-Discovery auf Port [LanPacket.PORT]: lauscht immer (sofern der Port frei ist) und kündigt diese
 * Instanz alle [intervalMs] per Broadcast an, solange [announce] etwas liefert (nur im LAN-Modus). Einträge verfallen
 * nach [ttlMs]. Eigene Pakete werden ignoriert. [port] 0 = freier Port (siehe [localPort]), [bindAddress] null = alle
 * Schnittstellen.
 */
class LanDiscovery(
    private val selfId: String,
    private val announce: () -> LanAnnounce?,
    private val team: () -> Team?,
    private val port: Int = LanPacket.PORT,
    private val intervalMs: Long = 10_000,
    private val ttlMs: Long = 35_000,
    private val now: () -> Long = System::currentTimeMillis,
    private val bindAddress: InetAddress? = null,
) {
    private val _found = MutableStateFlow<List<LanInstance>>(emptyList())
    val found: StateFlow<List<LanInstance>> = _found
    @Volatile private var socket: DatagramSocket? = null
    @Volatile var running = false; private set
    @Volatile private var receiving = CountDownLatch(1)

    /** Tatsächlich belegter UDP-Port, -1 wenn nicht gestartet. */
    val localPort: Int get() = socket?.localPort ?: -1

    /** Warten, bis der Empfänger-Thread läuft (Socket ist dann gebunden). false = Zeit abgelaufen. */
    fun awaitReceiving(timeoutMs: Long): Boolean = receiving.await(timeoutMs, TimeUnit.MILLISECONDS)

    /** Empfangenes Paket verarbeiten (auch für Tests). true = gültig und neu/aktualisiert. */
    fun receive(bytes: ByteArray, len: Int, from: InetAddress): Boolean {
        val a = LanPacket.decode(bytes, len) ?: return false
        if (a.id == selfId) return false
        val t = now()
        val inst = LanInstance(a, from.hostAddress.substringBefore('%'), LanPacket.sameTeam(a, team(), t), t)
        // Abmeldung (beim Beenden): sofort entfernen – keine „Geister“ bis zum Ablauf der TTL
        // Atomar: [prune] läuft im Sende-Thread und würde sonst einen gerade empfangenen Eintrag überschreiben
        if (a.gone) { _found.update { l -> l.filter { it.id != a.id && t - it.lastSeenMs <= ttlMs } }; return true }
        _found.update { l -> (l.filter { it.id != a.id && t - it.lastSeenMs <= ttlMs } + inst).sortedBy { it.announce.host } }
        return true
    }

    fun prune() { val t = now(); _found.update { l -> l.filter { t - it.lastSeenMs <= ttlMs } } }

    /** Grund, falls der UDP-Port nicht belegt werden konnte (z. B. von einem anderen Programm). */
    @Volatile var error: String? = null; private set

    fun start() {
        if (running) return
        val s = runCatching {
            DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(bindAddress, this@LanDiscovery.port)) }
        }.onFailure { error = it.toString() }.getOrNull() ?: return
        val ready = CountDownLatch(1)
        receiving = ready; socket = s; running = true
        Thread({
            val buf = ByteArray(LanPacket.MAX_BYTES + 1)
            ready.countDown()
            while (running && !s.isClosed) runCatching {
                val p = DatagramPacket(buf, buf.size)
                s.receive(p)
                receive(p.data, p.length, p.address)
            }
        }, "claudia-lan-rx").apply { isDaemon = true }.start()
        Thread({
            while (running) {
                runCatching { send() }
                prune()
                runCatching { Thread.sleep(intervalMs) }
            }
        }, "claudia-lan-tx").apply { isDaemon = true }.start()
    }

    /** Ankündigung an alle IPv4-Broadcast-Adressen (wenn [announce] etwas liefert). */
    fun send() {
        val a = announce() ?: return
        val s = socket ?: return
        val data = LanPacket.encode(a, team())
        broadcastAddresses().forEach { addr -> runCatching { s.send(DatagramPacket(data, data.size, addr, s.localPort)) } }
    }

    /** Abmeldung an alle (Rolle `gone`), damit andere den Eintrag sofort entfernen. */
    fun bye() {
        val a = announce() ?: return
        val s = socket ?: return
        val data = LanPacket.encode(a.copy(role = ROLE_GONE, since = 0, ts = now()), team())
        broadcastAddresses().forEach { addr -> runCatching { s.send(DatagramPacket(data, data.size, addr, s.localPort)) } }
    }

    fun stop() { runCatching { bye() }; running = false; socket?.close(); socket = null }

    companion object {
        fun broadcastAddresses(): Set<InetAddress> = (runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast }
        }.getOrDefault(emptyList()) + InetAddress.getByName("255.255.255.255")).toSet()

        /** Erste LAN-IPv4-Adresse dieses Rechners (für Anzeige), sonst null. */
        fun lanAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()

        fun hostname(): String = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("claudia").take(64).replace(Regex("[^A-Za-z0-9._-]"), "-")
    }
}
