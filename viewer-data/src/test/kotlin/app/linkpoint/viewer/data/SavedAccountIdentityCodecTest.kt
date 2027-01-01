package app.linkpoint.viewer.data

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SavedAccountIdentityCodecTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun legacyFiveFieldRowsDecodeWithDeterministicFallbackAccentAndDefaults() {
        val raw = listOf(
            "agni|Second Life|Maya Linden|last|1700000000000",
            "agni|Second Life|Aria Trader|home|1700000001000",
        ).joinToString("\n")

        val decoded = SavedAccountCodec.decode(raw)
        assertEquals(2, decoded.size)

        val maya = decoded.first { it.residentName == "Maya Linden" }
        assertEquals("agni", maya.gridKey)
        assertEquals("Second Life", maya.gridLabel)
        assertEquals("last", maya.startLocation)
        assertEquals(1700000000000L, maya.lastLoginMs)
        assertNull(maya.roleBadge)
        assertNull(maya.notificationToneUri)
        assertTrue(maya.useDistinctNotificationGroup)

        val expectedAccent = AccountAccentColor.defaultForIdentity("agni", "Maya Linden")
        assertEquals(expectedAccent.key, maya.accentColorKey)
        assertEquals(expectedAccent, maya.resolvedAccentColor())
        assertEquals(expectedAccent, AccountAccentColor.defaultForIdentity("AGNI", "  maya linden "))
    }

    @Test
    fun nineFieldIdentityRoundTripPreservesAccentRoleToneAndGroupFlag() {
        val profiles = listOf(
            SavedAccountProfile(
                gridKey = "agni",
                gridLabel = "Second Life",
                residentName = "Maya Linden",
                startLocation = "last",
                lastLoginMs = 1700000100000L,
                accentColorKey = AccountAccentColor.CYAN.key,
                roleBadge = "Main",
                notificationToneUri = "content://settings/system/notification_sound",
                useDistinctNotificationGroup = true,
            ),
            SavedAccountProfile(
                gridKey = "agni",
                gridLabel = "Second Life",
                residentName = "Storebot Resident",
                startLocation = "home",
                lastLoginMs = 1700000200000L,
                accentColorKey = AccountAccentColor.AMBER.key,
                roleBadge = "Store Manager",
                notificationToneUri = null,
                useDistinctNotificationGroup = false,
            ),
        )

        val encoded = SavedAccountCodec.encode(profiles)
        val decoded = SavedAccountCodec.decode(encoded)
        assertEquals(2, decoded.size)

        val storebot = decoded[0]
        assertEquals("Storebot Resident", storebot.residentName)
        assertEquals(AccountAccentColor.AMBER, storebot.resolvedAccentColor())
        assertEquals("Store Manager", storebot.sanitizedRoleBadge())
        assertNull(storebot.notificationToneUri)
        assertFalse(storebot.useDistinctNotificationGroup)

        val maya = decoded[1]
        assertEquals("Maya Linden", maya.residentName)
        assertEquals(AccountAccentColor.CYAN, maya.resolvedAccentColor())
        assertEquals("Main", maya.sanitizedRoleBadge())
        assertEquals("content://settings/system/notification_sound", maya.notificationToneUri)
        assertTrue(maya.useDistinctNotificationGroup)
    }

    @Test
    fun roleBadgeSanitizationTrimsCollapsesWhitespaceAndEnforcesMaxLength() {
        assertNull(SavedAccountProfile.normalizeRoleBadge(null))
        assertNull(SavedAccountProfile.normalizeRoleBadge("   \t\n  "))
        assertEquals("RP Alt", SavedAccountProfile.normalizeRoleBadge("  RP\t\n  Alt  "))
        assertEquals(
            "1234567890123456",
            SavedAccountProfile.normalizeRoleBadge("12345678901234567890"),
        )
    }

    @Test
    fun unknownAccentKeyFallsBackToDeterministicIdentityAccent() {
        val profile = SavedAccountProfile(
            gridKey = "osgrid",
            gridLabel = "OSGrid",
            residentName = "Builder Bot",
            accentColorKey = "nonexistent_color",
        )
        assertEquals(
            AccountAccentColor.defaultForIdentity("osgrid", "Builder Bot"),
            profile.resolvedAccentColor(),
        )
        assertNotEquals(0, AccountAccentColor.entries.size)
        assertEquals(6, AccountAccentColor.entries.size)
    }
}
