package app.claudia

import app.claudia.channel.ChannelStatus
import app.claudia.channel.ChannelType
import app.claudia.channel.IncomingMessage
import app.claudia.channel.MatrixConfig
import app.claudia.channel.MatrixMessageChannel
import app.claudia.channel.OutgoingMessage
import app.claudia.i18n.I18n
import app.claudia.i18n.Lang
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Matrix-Kanal gegen einen lokalen Mock-Homeserver. */
class MatrixChannelTest {
    private val server = MockMatrix()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val received = CopyOnWriteArrayList<IncomingMessage>()
    @Before fun german() { I18n.lang = Lang.DE }
    @After fun tearDown() { scope.cancel(); server.close() }

    private fun channel(token: String = server.token, room: String = MockMatrix.ROOM, url: String = server.url): MatrixMessageChannel {
        val c = MatrixMessageChannel(MatrixConfig(true, url, token, room), scope, syncTimeoutMs = 100, backoffStartMs = 20, backoffMaxMs = 80)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { c.incoming.collect { received += it } }
        return c
    }

    private fun syncRequests() = server.requests.filter { it.path.endsWith("/sync") }

    @Test fun whoamiReturnsUserId() = runBlocking {
        assertEquals(MockMatrix.ME, channel().testConnection().getOrThrow())
        assertEquals(listOf("/_matrix/client/v3/account/whoami", "/_matrix/client/v3/joined_rooms"), server.requests.map { it.path })
        assertTrue(server.requests.all { it.method == "GET" && it.auth == "Bearer ${server.token}" })
    }

    @Test fun testNamesTheProblemBriefly() = runBlocking {
        suspend fun problem(c: MatrixMessageChannel) = c.testConnection().exceptionOrNull()?.message
        assertEquals("401 Ungültiger Token", problem(channel(token = "syt_falsch")))
        assertEquals("Raum nicht gefunden", problem(channel(room = "!anderer:test")))
        assertEquals("Raum-ID fehlt", problem(channel(room = "")))
        assertEquals("Server nicht erreichbar", problem(channel(url = "http://127.0.0.1:1")))
        // noch nicht beigetreten, aber eingeladen: in Ordnung, der Kanal nimmt die Einladung beim Verbinden an
        server.joined = emptyList()
        server.initial = 200 to JSONObject().put("next_batch", "s0")
            .put("rooms", JSONObject().put("invite", JSONObject().put(MockMatrix.ROOM, JSONObject())))
        assertEquals(MockMatrix.ME, channel().testConnection().getOrThrow())
        assertTrue("Prüfen tritt nicht bei", server.requests.none { it.method == "POST" })
    }

    @Test fun badTokenAndBadInputGiveClearErrorsWithoutToken() = runBlocking {
        val error = channel(token = "syt_falsch_geheim").testConnection().exceptionOrNull()!!.message!!
        assertTrue(error, "401" in error && "Token" in error)
        assertFalse(error, "geheim" in error)
        assertTrue(channel(token = "").testConnection().isFailure)
        assertTrue(channel(url = "matrix.org").testConnection().isFailure)
        assertTrue(channel(token = "zwei\nzeilen").testConnection().isFailure)
        assertTrue(channel(room = "#raum:test").send(OutgoingMessage("x")).isFailure)
        assertFalse("der Token steht nie in toString", "geheim" in MatrixConfig(accessToken = "geheim").toString())
    }

    @Test fun sendPutsTextMessageWithEncodedRoomAndUniqueTransaction() = runBlocking {
        val c = channel()
        c.send(OutgoingMessage("Hallo „Welt“ 👋")).getOrThrow()
        c.send(OutgoingMessage("Antwort", replyToId = "\$abc")).getOrThrow()
        val (first, second) = server.sent()
        assertTrue(first.path, first.path.startsWith("/_matrix/client/v3/rooms/%21raum%3Atest/send/m.room.message/"))
        assertFalse(first.path == second.path)
        assertEquals("Bearer ${server.token}", first.auth)
        val body = JSONObject(first.body)
        assertEquals("m.text", body.getString("msgtype"))
        assertEquals("Hallo „Welt“ 👋", body.getString("body"))
        assertEquals("\$abc", JSONObject(second.body).getJSONObject("m.relates_to").getJSONObject("m.in_reply_to").getString("event_id"))
    }

    @Test fun syncSkipsHistoryOwnAndNonTextMessages() = runBlocking {
        val c = channel()
        c.connect()
        waitFor(what = "verbunden") { c.status.value.state == ChannelStatus.State.CONNECTED }
        server.deliver(
            server.event(MockMatrix.ME, "eigene Nachricht"),
            server.event("@bot:test", "Bot-Hinweis", msgtype = "m.notice"),
            server.event("@ich:test", "* korrigiert", relates = JSONObject().put("rel_type", "m.replace")),
            server.event("@ich:test", "Bild.png", msgtype = "m.image"),
            server.event("@ich:test", "> <@claudia:test> vorher\n\nund jetzt?", relates = JSONObject().put("m.in_reply_to", JSONObject().put("event_id", "\$x"))),
            server.event("@ich:test", "Wie ist die Last?"))
        waitFor(what = "zwei Nachrichten") { received.size >= 2 }
        waitFor(what = "weiterer Sync") { syncRequests().size >= 4 }
        assertEquals(listOf("und jetzt?", "Wie ist die Last?"), received.map { it.text })
        val m = received.last()
        assertEquals(ChannelType.MATRIX, m.channel)
        assertEquals("@ich:test", m.sender)
        assertEquals(MockMatrix.ROOM, m.conversationId)
        // Erststart: ohne since, timeout=0, nur der eingestellte Raum – danach Long-Polling ab next_batch
        val first = syncRequests()[0]
        assertEquals("0", first.query["timeout"])
        assertFalse("since" in first.query)
        assertTrue(first.query.getValue("filter"), MockMatrix.ROOM in first.query.getValue("filter"))
        assertEquals("100", syncRequests()[1].query["timeout"])
        assertEquals("s1", syncRequests()[1].query["since"])
        c.disconnect()
        assertEquals(ChannelStatus.State.DISCONNECTED, c.status.value.state)
        Thread.sleep(400)
        val count = syncRequests().size
        Thread.sleep(400)
        assertEquals("nach disconnect kein Sync mehr", count, syncRequests().size)
    }

    @Test fun networkErrorsAreRetriedFromTheSamePosition() = runBlocking {
        server.syncs.put(502 to JSONObject())
        server.syncs.put(502 to JSONObject())
        server.deliver(server.event("@ich:test", "nach der Störung"))
        val c = channel()
        c.connect()
        waitFor(what = "Nachricht nach Fehlern") { received.isNotEmpty() }
        waitFor(what = "wieder verbunden") { c.status.value.state == ChannelStatus.State.CONNECTED }
        assertEquals(listOf("s1", "s1", "s1"), syncRequests().drop(1).take(3).map { it.query["since"] })
        c.disconnect()
    }

    @Test fun invalidTokenStopsTheLoop() = runBlocking {
        val c = channel(token = "syt_abgelaufen")
        c.connect()
        waitFor(what = "Fehler") { c.status.value.state == ChannelStatus.State.ERROR }
        Thread.sleep(300)
        assertEquals("kein weiterer Versuch", 1, server.requests.size)
    }

    @Test fun unreachableServerShowsError() = runBlocking {
        val c = channel(url = "http://127.0.0.1:1")
        c.connect()
        waitFor(what = "Fehler") { c.status.value.state == ChannelStatus.State.ERROR }
        assertEquals("Homeserver nicht erreichbar", c.status.value.error)
        c.disconnect()
    }

    @Test fun encryptedRoomIsReported() = runBlocking {
        val c = channel()
        c.connect()
        server.deliver(server.event("@ich:test", "", type = "m.room.encrypted"))
        waitFor(what = "Warnung") { c.status.value.error?.contains("verschlüsselt") == true }
        assertEquals(ChannelStatus.State.CONNECTED, c.status.value.state)
        assertTrue(received.isEmpty())
        c.disconnect()
    }

    @Test fun inviteToConfiguredRoomIsAccepted() = runBlocking {
        server.initial = 200 to JSONObject().put("next_batch", "s0").put("rooms", JSONObject().put("invite", JSONObject().put(MockMatrix.ROOM, JSONObject())))
        val c = channel()
        c.connect()
        waitFor(what = "Beitritt") { server.requests.any { it.method == "POST" && it.path == "/_matrix/client/v3/join/%21raum%3Atest" } }
        c.disconnect()
    }
}
