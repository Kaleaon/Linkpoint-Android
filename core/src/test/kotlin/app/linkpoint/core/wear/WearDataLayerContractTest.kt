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

    @Test
    fun `snapshot round-trips KEY_APP_LANGUAGE_TAG and trims whitespace`() {
        val original = WearPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            updatedAtMs = 99_000L,
            appLanguageTag = "  ja  ",
        )

        val payload = original.toPayloadMap()
        assertEquals("ja", payload[WearPresenceKeys.KEY_APP_LANGUAGE_TAG])

        val decoded = WearPresenceSnapshot.fromPayloadMap(payload)
        assertEquals("ja", decoded.appLanguageTag)
        assertTrue(decoded.connected)
        assertEquals("Ahern", decoded.regionName)
    }

    @Test
    fun `offline snapshot preserves KEY_APP_LANGUAGE_TAG and blank tag clears override`() {
        val offlineLocalized = WearPresenceSnapshot(
            connected = false,
            regionName = "ShouldBeCleared",
            onlineFriendsCount = 5,
            updatedAtMs = 55L,
            appLanguageTag = "  pt-BR  ",
        )

        val payload = offlineLocalized.toPayloadMap()
        assertEquals("pt-BR", payload[WearPresenceKeys.KEY_APP_LANGUAGE_TAG])

        val decoded = WearPresenceSnapshot.fromPayloadMap(payload)
        assertFalse(decoded.connected)
        assertNull(decoded.regionName)
        assertEquals(0, decoded.onlineFriendsCount)
        assertEquals(55L, decoded.updatedAtMs)
        assertEquals("pt-BR", decoded.appLanguageTag)

        val systemDefault = WearPresenceSnapshot(connected = false, appLanguageTag = "   ")
        val clearedPayload = systemDefault.toPayloadMap()
        assertEquals("", clearedPayload[WearPresenceKeys.KEY_APP_LANGUAGE_TAG])
        assertEquals("", WearPresenceSnapshot.fromPayloadMap(clearedPayload).appLanguageTag)
    }

    @Test
    fun `legacy payload omitting KEY_APP_LANGUAGE_TAG decodes cleanly to empty string`() {
        val legacyPayload = mapOf<String, Any?>(
            WearPresenceKeys.CONNECTED to true,
            WearPresenceKeys.REGION_NAME to "Morris",
            WearPresenceKeys.ONLINE_FRIENDS_COUNT to 2,
            WearPresenceKeys.UNREAD_IM_COUNT to 1,
            WearPresenceKeys.VOICE_ACTIVE to false,
            WearPresenceKeys.VOICE_MUTED to false,
            WearPresenceKeys.PRESENCE_STATUS to PresenceStatus.ONLINE.name,
            WearPresenceKeys.UPDATED_AT_MS to 10L,
        )

        val decoded = WearPresenceSnapshot.fromPayloadMap(legacyPayload)
        assertTrue(decoded.connected)
        assertEquals("Morris", decoded.regionName)
        assertEquals("", decoded.appLanguageTag)
    }
}
