package app.linkpoint.viewer

import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class FriendPresenceAlertRoutingTest {

    @Test
    fun defaultsForUngroupedFriendEmitToastAndOnlineChimeOnly() {
        val online = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = null,
            toastEnabled = true,
            localChatEnabled = false,
            soundEnabled = true,
            doNotDisturb = false,
        )
        assertTrue(online.emitToast)
        assertFalse(online.appendLocalChat)
        assertTrue(online.playOnlineSound)
        assertTrue(online.anyDelivery)

        val offline = FriendPresenceAlertRouter.decide(
            online = false,
            isMuted = false,
            contactSetOverride = null,
            toastEnabled = true,
            localChatEnabled = false,
            soundEnabled = true,
            doNotDisturb = false,
        )
        assertTrue(offline.emitToast)
        assertFalse(offline.appendLocalChat)
        assertFalse(offline.playOnlineSound)
        assertTrue(offline.anyDelivery)
    }

    @Test
    fun globalTogglesCanDisableToastsRouteToLocalChatOrSilenceChime() {
        val allOff = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = null,
            toastEnabled = false,
            localChatEnabled = false,
            soundEnabled = false,
            doNotDisturb = false,
        )
        assertEquals(FriendPresenceAlertDecision.SUPPRESSED, allOff)
        assertFalse(allOff.anyDelivery)

        val localChatOnly = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = null,
            toastEnabled = false,
            localChatEnabled = true,
            soundEnabled = false,
            doNotDisturb = false,
        )
        assertFalse(localChatOnly.emitToast)
        assertTrue(localChatOnly.appendLocalChat)
        assertFalse(localChatOnly.playOnlineSound)

        val chimeOnly = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = null,
            toastEnabled = false,
            localChatEnabled = false,
            soundEnabled = true,
            doNotDisturb = false,
        )
        assertFalse(chimeOnly.emitToast)
        assertFalse(chimeOnly.appendLocalChat)
        assertTrue(chimeOnly.playOnlineSound)
    }

    @Test
    fun contactSetOverrideTrueForcesToastWhenBothGlobalVisualChannelsOff() {
        val decision = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = true,
            toastEnabled = false,
            localChatEnabled = false,
            soundEnabled = false,
            doNotDisturb = false,
        )
        assertTrue(decision.emitToast)
        assertFalse(decision.appendLocalChat)
        assertFalse(decision.playOnlineSound)

        // When Local Chat notices are enabled, Contact Set override does not force an extra toast.
        val localChatRouted = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = true,
            toastEnabled = false,
            localChatEnabled = true,
            soundEnabled = false,
            doNotDisturb = false,
        )
        assertFalse(localChatRouted.emitToast)
        assertTrue(localChatRouted.appendLocalChat)
        assertFalse(localChatRouted.playOnlineSound)
    }

    @Test
    fun contactSetOverrideFalseSuppressesAllDeliveries() {
        val decision = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = false,
            toastEnabled = true,
            localChatEnabled = true,
            soundEnabled = true,
            doNotDisturb = false,
        )
        assertEquals(FriendPresenceAlertDecision.SUPPRESSED, decision)
    }

    @Test
    fun mutedFriendSuppressesEvenWhenContactSetOverrideIsTrue() {
        val decision = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = true,
            contactSetOverride = true,
            toastEnabled = true,
            localChatEnabled = true,
            soundEnabled = true,
            doNotDisturb = false,
        )
        assertEquals(FriendPresenceAlertDecision.SUPPRESSED, decision)
    }

    @Test
    fun doNotDisturbSuppressesToastAndChimeWhilePreservingLocalChat() {
        val dndWithLocalChat = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = true,
            toastEnabled = true,
            localChatEnabled = true,
            soundEnabled = true,
            doNotDisturb = true,
        )
        assertFalse(dndWithLocalChat.emitToast)
        assertTrue(dndWithLocalChat.appendLocalChat)
        assertFalse(dndWithLocalChat.playOnlineSound)

        val dndWithoutLocalChat = FriendPresenceAlertRouter.decide(
            online = true,
            isMuted = false,
            contactSetOverride = true,
            toastEnabled = false,
            localChatEnabled = false,
            soundEnabled = true,
            doNotDisturb = true,
        )
        assertEquals(FriendPresenceAlertDecision.SUPPRESSED, dndWithoutLocalChat)
    }

    @Test
    fun formatLocalChatMessageJoinsDisplayNameAndStatus() {
        assertEquals(
            "Aria Linden is now online",
            FriendPresenceAlertRouter.formatLocalChatMessage(
                displayName = "Aria Linden",
                online = true,
                onlineStatus = "is now online",
                offlineStatus = "went offline",
            ),
        )
        assertEquals(
            "Aria Linden went offline",
            FriendPresenceAlertRouter.formatLocalChatMessage(
                displayName = "Aria Linden",
                online = false,
                onlineStatus = "is now online",
                offlineStatus = "went offline",
            ),
        )
    }

    @Test
    fun friendPresencePreferenceKeysAreRegisteredUnderSocialAo() {
        val keys = listOf(
            Prefs.KEY_FRIEND_PRESENCE_TOAST,
            Prefs.KEY_FRIEND_PRESENCE_LOCAL_CHAT,
            Prefs.KEY_FRIEND_PRESENCE_SOUND,
        )
        for (key in keys) {
            val spec = PrefsKeyRegistry.EXACT_KEYS.firstOrNull { it.key == key }
            assertNotNull("Expected $key in PrefsKeyRegistry.EXACT_KEYS", spec)
            assertEquals(SettingsCategory.SOCIAL_AO, spec?.category)
            assertEquals(PrefValueType.BOOLEAN, spec?.valueType)
        }
    }

    @Test
    fun resolveDisplayNameAndToastRecordRedactNamesAliasesAndSenderMetadataWhenHideNamesActive() {
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000010")

        assertEquals(
            "Bestie",
            FriendPresenceAlertRouter.resolveDisplayName(
                alias = "Bestie",
                friendName = "Aria Vance",
                knownName = "Aria Known",
                fallbackName = "Resident",
                hideNames = false,
            ),
        )
        assertEquals(
            "Resident",
            FriendPresenceAlertRouter.resolveDisplayName(
                alias = "Bestie",
                friendName = "Aria Vance",
                knownName = "Aria Known",
                fallbackName = "Resident",
                hideNames = true,
            ),
        )

        val unrestrictedToast = FriendPresenceAlertRouter.createToastRecord(
            friendId = friendId,
            displayName = "Aria Vance",
            online = true,
            onlineBody = "is now online",
            offlineBody = "went offline",
            timestampMs = 1_234L,
            hideNames = false,
        )
        assertEquals(NotificationKind.FRIEND_PRESENCE, unrestrictedToast.kind)
        assertEquals("Aria Vance", unrestrictedToast.title)
        assertEquals("is now online", unrestrictedToast.body)
        assertEquals(friendId.toString(), unrestrictedToast.senderId)
        assertEquals("Aria Vance", unrestrictedToast.senderName)
        assertEquals(NotificationRecord.FRIEND_PRESENCE_ONLINE, unrestrictedToast.referenceId)

        val redactedOfflineToast = FriendPresenceAlertRouter.createToastRecord(
            friendId = friendId,
            displayName = "Resident",
            online = false,
            onlineBody = "is now online",
            offlineBody = "went offline",
            timestampMs = 2_345L,
            hideNames = true,
        )
        assertEquals(NotificationKind.FRIEND_PRESENCE, redactedOfflineToast.kind)
        assertEquals("Resident", redactedOfflineToast.title)
        assertEquals("went offline", redactedOfflineToast.body)
        assertNull(redactedOfflineToast.senderId)
        assertNull(redactedOfflineToast.senderName)
        assertEquals(NotificationRecord.FRIEND_PRESENCE_OFFLINE, redactedOfflineToast.referenceId)
    }
}
