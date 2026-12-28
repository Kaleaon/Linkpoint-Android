package app.linkpoint.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyShieldPolicyRedactionTest {

    @Test
    fun stateEffectiveHoverTextAndSpatialPinsHonorShieldAndRlvaFlags() {
        val activeShield = PrivacyShieldState(manualEnabled = true)
        assertFalse(activeShield.effectiveShowHoverTextWorld(savedShowHoverText = true, rlvaAllowsWorldHoverText = true))
        assertFalse(activeShield.effectiveShowHoverTextHud(savedShowHoverText = true, rlvaAllowsHudHoverText = true))
        assertFalse(activeShield.effectiveShowSpatialPins(rlvaAllowsLocation = true))

        val inactiveShield = PrivacyShieldState(manualEnabled = false)
        assertFalse(inactiveShield.effectiveShowHoverTextWorld(savedShowHoverText = true, rlvaAllowsWorldHoverText = false))
        assertTrue(inactiveShield.effectiveShowHoverTextHud(savedShowHoverText = true, rlvaAllowsHudHoverText = true))
        assertFalse(inactiveShield.effectiveShowHoverTextHud(savedShowHoverText = true, rlvaAllowsHudHoverText = false))
        assertTrue(inactiveShield.effectiveShowHoverTextWorld(savedShowHoverText = true, rlvaAllowsWorldHoverText = true))
        assertFalse(inactiveShield.effectiveShowHoverTextWorld(savedShowHoverText = false, rlvaAllowsWorldHoverText = true))
        assertFalse(inactiveShield.effectiveShowSpatialPins(rlvaAllowsLocation = false))
        assertTrue(inactiveShield.effectiveShowSpatialPins(rlvaAllowsLocation = true))
    }

    @Test
    fun redactConferenceTitleMasksNameDerivedTitlesWhenHidden() {
        assertEquals(
            "Conference",
            PrivacyShieldPolicy.redactConferenceTitle(
                rawTitle = "Alice Resident's Conference",
                hideNames = true,
            ),
        )
        assertEquals(
            "Private Group",
            PrivacyShieldPolicy.redactConferenceTitle(
                rawTitle = "Alice Resident's Conference",
                hideNames = true,
                fallback = "Private Group",
            ),
        )
        assertEquals(
            "Alice Resident's Conference",
            PrivacyShieldPolicy.redactConferenceTitle(
                rawTitle = "Alice Resident's Conference",
                hideNames = false,
            ),
        )
        assertEquals(
            "Conference",
            PrivacyShieldPolicy.redactConferenceTitle(
                rawTitle = "   ",
                hideNames = false,
            ),
        )
    }

    @Test
    fun redactSpatialSummaryClearsWhenLocationHidden() {
        assertEquals(
            "(128, 128, 30)",
            PrivacyShieldPolicy.redactSpatialSummary("(128, 128, 30)", hideLocation = false),
        )
        assertNull(PrivacyShieldPolicy.redactSpatialSummary("(128, 128, 30)", hideLocation = true))
        assertNull(PrivacyShieldPolicy.redactSpatialSummary("   ", hideLocation = false))
    }

    @Test
    fun systemChatRedactionMasksResidentDerivedLinesAndPreservesGenericNotices() {
        assertTrue(PrivacyShieldPolicy.isResidentDerivedSystemChat("Alice Resident offered you an item: Cozy Scarf"))
        assertEquals(
            "Resident offered you an item: Cozy Scarf",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Alice Resident offered you an item: Cozy Scarf",
                hideNames = true,
            ),
        )

        assertTrue(PrivacyShieldPolicy.isResidentDerivedSystemChat("Bob Resident invited you to conference Bob's Party"))
        assertEquals(
            "Resident invited you to conference Conference",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Bob Resident invited you to conference Bob's Party",
                hideNames = true,
            ),
        )

        assertTrue(PrivacyShieldPolicy.isResidentDerivedSystemChat("Conference \"Alice Resident's Conference\" closed (no longer active)."))
        assertEquals(
            "Conference \"Conference\" closed (no longer active).",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Conference \"Alice Resident's Conference\" closed (no longer active).",
                hideNames = true,
            ),
        )

        assertTrue(PrivacyShieldPolicy.isResidentDerivedSystemChat("Auto-accepted teleport offer from Carol Resident (RLVa)"))
        assertEquals(
            "Auto-accepted teleport offer from Resident (RLVa)",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Auto-accepted teleport offer from Carol Resident (RLVa)",
                hideNames = true,
            ),
        )

        // When hideNames is false, original text is preserved.
        assertEquals(
            "Alice Resident offered you an item: Cozy Scarf",
            PrivacyShieldPolicy.redactSystemChatText(
                rawText = "Alice Resident offered you an item: Cozy Scarf",
                hideNames = false,
            ),
        )

        // Generic system notices must remain readable even when hideNames is true.
        val genericNotices = listOf(
            "Region restart in 5 minutes.",
            "Connected to simulator.",
            "Draw distance set to 128 m.",
        )
        for (notice in genericNotices) {
            assertFalse("Expected generic notice: $notice", PrivacyShieldPolicy.isResidentDerivedSystemChat(notice))
            assertEquals(
                notice,
                PrivacyShieldPolicy.redactSystemChatText(
                    rawText = notice,
                    hideNames = true,
                ),
            )
        }
    }
}
