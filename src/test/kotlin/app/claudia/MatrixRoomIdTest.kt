package app.claudia

import app.claudia.channel.normalizeMatrixRoomId
import org.junit.Assert.assertEquals
import org.junit.Test

/** Raum-Feld: direkte IDs und matrix.to-Einladungslinks ergeben die reine Raum-ID. */
class MatrixRoomIdTest {
    private val v11 = "!xYz987AbCdEfGhIjKlMnOpQrStUvWxYz0123456789A"

    @Test fun idWithoutServerPartStays() = assertEquals(v11, normalizeMatrixRoomId("  $v11 \n"))

    @Test fun classicIdStays() = assertEquals("!abc123:matrix.org", normalizeMatrixRoomId("!abc123:matrix.org"))

    @Test fun inviteLinkWithViaIsReduced() {
        assertEquals(v11, normalizeMatrixRoomId(" https://matrix.to/#/$v11?via=matrix.org&via=example.org "))
        assertEquals("!abc123:matrix.org", normalizeMatrixRoomId("<https://matrix.to/#/!abc123:matrix.org/\$event?via=matrix.org>"))
    }

    @Test fun urlEncodedIdsAreDecoded() {
        assertEquals("!abc123:matrix.org", normalizeMatrixRoomId("https://matrix.to/#/%21abc123%3Amatrix.org?via=matrix.org"))
        assertEquals(v11, normalizeMatrixRoomId("%21" + v11.drop(1)))
    }

    @Test fun otherInputIsLeftForTheCheck() {
        assertEquals("#raum:matrix.org", normalizeMatrixRoomId("https://matrix.to/#/%23raum:matrix.org"))
        assertEquals("https://matrix.to/#/", normalizeMatrixRoomId("https://matrix.to/#/"))
        assertEquals("", normalizeMatrixRoomId("   "))
    }
}
