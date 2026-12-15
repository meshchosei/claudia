package app.claudia

import app.claudia.channel.ChannelEvents
import app.claudia.channel.ChannelManager
import app.claudia.channel.ChannelRoute
import app.claudia.channel.ChannelStatus
import app.claudia.channel.ChannelType
import app.claudia.channel.IncomingMessage
import app.claudia.channel.MessageChannel
import app.claudia.channel.OutgoingMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

class ChannelManagerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    private class Fake(override val type: ChannelType = ChannelType.MESHCORE, override val maxLength: Int? = null) : MessageChannel {
        override val displayName = type.label
        override val status = MutableStateFlow(ChannelStatus(ChannelStatus.State.DISCONNECTED))
        override val incoming = MutableSharedFlow<IncomingMessage>(extraBufferCapacity = 64)
        val sent = CopyOnWriteArrayList<OutgoingMessage>()
        override suspend fun connect() { status.value = ChannelStatus(ChannelStatus.State.CONNECTED) }
        override suspend fun disconnect() { status.value = ChannelStatus(ChannelStatus.State.DISCONNECTED) }
        override suspend fun send(message: OutgoingMessage): Result<Unit> { sent += message; return Result.success(Unit) }
        override suspend fun testConnection() = Result.success("ich")
        fun say(sender: String, text: String) = incoming.tryEmit(IncomingMessage("id-$text", type, sender, "raum", text, 0))
    }

    private val received = CopyOnWriteArrayList<String>()
    private val rejected = CopyOnWriteArrayList<String>()
    private val events = object : ChannelEvents {
        override fun received(message: IncomingMessage) { received += message.text }
        override fun rejected(message: IncomingMessage) { rejected += message.sender }
    }

    private fun manager(lockDir: java.io.File? = null, reply: (IncomingMessage) -> String? = { "Echo: ${it.text}" }) =
        ChannelManager(scope, { m, _ -> reply(m) }, events, lockDir)

    @Test fun routesAllowedSendersAndRepliesInOrder() = runBlocking {
        val c = Fake()
        val m = manager()
        m.start(c, ChannelRoute(listOf("@Ich:test"), autoReply = true))
        assertEquals(ChannelStatus.State.CONNECTED, c.status.value.state)
        c.say("@fremd:test", "rm"); c.say("@ich:test", "eins"); c.say("@fremd:test", "nochmal"); c.say("@ich:test", "zwei")
        waitFor { c.sent.size == 2 }
        assertEquals(listOf("Echo: eins", "Echo: zwei"), c.sent.map { it.text })
        assertEquals("raum", c.sent[0].conversationId)
        assertEquals("id-eins", c.sent[0].replyToId)
        assertEquals("einmal je Absender gemeldet", listOf("@fremd:test"), rejected.toList())
    }

    @Test fun emptyWhitelistAllowsEveryoneAndNoAutoReplyOnlyReports() = runBlocking {
        assertTrue(ChannelRoute().permits("@wer:test"))
        assertFalse(ChannelRoute(listOf("@ich:test")).permits("@ich:test.boese"))
        val c = Fake()
        val m = manager()
        m.start(c, ChannelRoute(autoReply = false))
        c.say("@wer:test", "hallo")
        waitFor { received.size == 1 }
        Thread.sleep(150)
        assertTrue(c.sent.isEmpty())
    }

    @Test fun repliesAreCutToTheChannelLength() = runBlocking {
        val c = Fake(maxLength = 120)
        val m = manager { "x".repeat(500) }
        m.start(c, ChannelRoute(autoReply = true))
        c.say("@ich:test", "lang")
        waitFor { c.sent.size == 1 }
        assertEquals(120, c.sent[0].text.length)
        assertTrue(c.sent[0].text.endsWith("…"))
        m.send(ChannelType.MESHCORE, OutgoingMessage("y".repeat(121))).getOrThrow()
        assertEquals(120, c.sent[1].text.length)
        assertEquals("kurz", ChannelManager.fit("kurz", 120))
        assertEquals("ab", ChannelManager.fit("ab", null))
        // Emoji (Surrogatpaar) an der Schnittkante wird nicht zerteilt
        assertEquals("ab…", ChannelManager.fit("ab😀cd", 4))
    }

    @Test fun replacingAndStoppingDisconnects() = runBlocking {
        val old = Fake(); val new = Fake()
        val m = manager()
        m.start(old, ChannelRoute(autoReply = true))
        m.start(new, ChannelRoute(autoReply = true))
        assertEquals(ChannelStatus.State.DISCONNECTED, old.status.value.state)
        old.say("@ich:test", "alt")
        new.say("@ich:test", "neu")
        waitFor { new.sent.size == 1 }
        assertTrue(old.sent.isEmpty())
        m.stopAll()
        assertEquals(ChannelStatus.State.DISCONNECTED, new.status.value.state)
        assertTrue(m.channels.value.isEmpty())
        assertTrue(m.send(ChannelType.MESHCORE, OutgoingMessage("x")).isFailure)
    }

    @Test fun onlyOneInstanceReceivesPerConfigFolder() = runBlocking {
        val dir = tmp.newFolder()
        val first = manager(dir); val second = manager(dir)
        assertTrue(first.start(Fake(), ChannelRoute()))
        val other = Fake()
        assertFalse(second.start(other, ChannelRoute()))
        assertEquals(ChannelStatus.State.DISCONNECTED, other.status.value.state)
        assertEquals(setOf(ChannelType.MESHCORE), second.blocked.value)
        first.stopAll()
        assertTrue(second.start(Fake(), ChannelRoute()))
        second.stopAll()
    }
}
