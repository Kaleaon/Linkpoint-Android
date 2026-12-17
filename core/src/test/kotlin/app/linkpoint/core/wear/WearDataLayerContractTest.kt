package app.linkpoint.core.wear

import app.linkpoint.core.tools.PresenceStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearDataLayerContractTest {
    @Test
    fun `snapshot round-trips through payload map and normalizes fields`() {
        val original = WearPresenceSnapshot(
            connected = true,
            regionName = "  Ahern  ",
            onlineFriendsCount = 12,
            unreadImCount = 3,
            voiceActive = true,
            voiceMuted = true,
            presenceStatus = PresenceStatus.BUSY,
            updatedAtMs = 1_700_000_000_000L,
        )

        val encoded = original.toPayloadMap()
        val decoded = WearPresenceSnapshot.fromPayloadMap(encoded)

        assertTrue(decoded.connected)
        assertEquals("Ahern", decoded.regionName)
        assertEquals(12, decoded.onlineFriendsCount)
        assertEquals(3, decoded.unreadImCount)
        assertTrue(decoded.voiceActive)
        assertTrue(decoded.voiceMuted)
        assertEquals(PresenceStatus.BUSY, decoded.presenceStatus)
        assertTrue(decoded.isAway)
        assertEquals(1_700_000_000_000L, decoded.updatedAtMs)
    }

    @Test
    fun `disconnected snapshot normalizes to offline defaults`() {
        val raw = WearPresenceSnapshot(
            connected = false,
            regionName = "Sandboxes",
            onlineFriendsCount = 5,
            unreadImCount = 2,
            voiceActive = true,
            voiceMuted = true,
            presenceStatus = PresenceStatus.AWAY,
            updatedAtMs = 42L,
        )

        val decoded = WearPresenceSnapshot.fromPayloadMap(raw.toPayloadMap())
        assertFalse(decoded.connected)
        assertNull(decoded.regionName)
        assertEquals(0, decoded.onlineFriendsCount)
        assertEquals(0, decoded.unreadImCount)
        assertFalse(decoded.voiceActive)
        assertFalse(decoded.voiceMuted)
        assertEquals(PresenceStatus.ONLINE, decoded.presenceStatus)
        assertFalse(decoded.isAway)
        assertEquals(42L, decoded.updatedAtMs)
    }

    @Test
    fun `wear commands encode and decode cleanly`() {
        val commands = listOf(
            WearCommand.ToggleVoiceMute,
            WearCommand.ToggleAway,
            WearCommand.SetPresence(PresenceStatus.ONLINE),
            WearCommand.SetPresence(PresenceStatus.AWAY),
            WearCommand.SetPresence(PresenceStatus.BUSY),
            WearCommand.TeleportHome,
            WearCommand.RequestSync,
        )

        for (command in commands) {
            val (path, payload) = command.toPathAndPayload()
            assertEquals(command, WearCommand.fromPathAndPayload(path, payload))
        }

        assertNull(WearCommand.fromPathAndPayload("/unknown/path", ByteArray(0)))
        assertNull(WearCommand.fromPathAndPayload(WearDataLayerPaths.CMD_SET_PRESENCE, ByteArray(0)))
    }
}
