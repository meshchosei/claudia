package app.claudia

import app.claudia.peer.Peer
import app.claudia.peer.PeerKind
import app.claudia.peer.PeerNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Klon-Auflösung für delegate_task, clone_admin, clone_set_model: ID, Name, Name ohne Klammerzusatz, Hostname, eindeutiger Teilstring. */
class CloneResolveTest {
    private val vserver = Peer("c05a336", 47921, "llama", null, "ready", "0.9", 0, url = "http://127.0.0.1:47921/mcp", kind = PeerKind.SECURE,
        label = "claudia-clone-vserver (SSH-Tunnel)", hostname = "v2202511.example.net")
    private val bunker = Peer("b7e01f2", 47920, "qwen", null, "ready", "0.9", 0, url = "http://192.168.1.20:47920/mcp", kind = PeerKind.LAN,
        label = "claudia-clone-bunker (LAN)", hostname = "bunker.fritz.box")
    private val peers = listOf(vserver, bunker)

    @Test fun nameWithoutSuffixAndUniqueSubstringFindVserver() {
        assertEquals(vserver, PeerNetwork.resolve(peers, "claudia-clone-vserver"))
        assertEquals(vserver, PeerNetwork.resolve(peers, "vserver"))
        assertEquals(vserver, PeerNetwork.resolve(peers, "VSERVER"))
        assertEquals(vserver, PeerNetwork.resolve(peers, "claudia-clone-vserver (SSH-Tunnel)"))
        assertEquals(vserver, PeerNetwork.resolve(peers, "c05a336"))
        assertEquals(vserver, PeerNetwork.resolve(peers, "C05A336"))
        assertEquals(vserver, PeerNetwork.resolve(peers, "v2202511"))
        assertEquals(bunker, PeerNetwork.resolve(peers, "bunker"))
        assertEquals(bunker, PeerNetwork.resolve(peers, "claudia-clone-bunker"))
        assertEquals(bunker, PeerNetwork.resolve(peers, "Claudia-Clone-Bunker (LAN)"))
    }

    @Test fun ambiguousOrTooShortGivesNoGuess() {
        assertNull("„clone“ passt auf beide", PeerNetwork.resolve(peers, "clone"))
        assertEquals(2, PeerNetwork.candidates(peers, "claudia-clone").size)
        assertNull("zu kurz für Teilstring", PeerNetwork.resolve(peers, "v"))
        assertNull(PeerNetwork.resolve(peers, "gibtsnicht"))
        // exakter Treffer schlägt Teilstring: Name „bunker“ eines dritten Klons vs. Teilstring in „claudia-clone-bunker“
        val exact = Peer("aa11bb2", 47930, null, null, "ready", "0.9", 0, kind = PeerKind.LOCAL, label = "bunker")
        assertEquals(exact, PeerNetwork.resolve(peers + exact, "bunker"))
        assertTrue(PeerNetwork.candidates(peers + exact, "bunker").size == 1)
    }

    @Test fun delegateDefaultWaitIs60Seconds() {
        assertEquals(60L, app.claudia.peer.DEFAULT_WAIT_S)
        val src = java.io.File("src/main/kotlin/app/claudia/peer/DelegateTools.kt").readText()
        assertTrue(src.contains("args.optLong(\"wait_seconds\", DEFAULT_WAIT_S)"))
    }
}
