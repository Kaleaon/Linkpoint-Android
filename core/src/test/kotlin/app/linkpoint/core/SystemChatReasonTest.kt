package app.linkpoint.core

import app.linkpoint.core.model.CharacterTestGender
import app.linkpoint.core.model.DeRezActionKind
import app.linkpoint.core.model.DetachBatchKind
import app.linkpoint.core.model.InventoryOfferAutoDeclineReason
import app.linkpoint.core.model.LibraryCopyActionKind
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.ScriptPermissionActionKind
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.model.WearableType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class SystemChatReasonTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun diagnosticEnglishIsDeterministicAndNonBlank() {
        val sampleId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val reasons = listOf(
            SystemChatReason.FriendRequestSent,
            SystemChatReason.FollowingResident("Alice Resident"),
            SystemChatReason.PaidLinden(250, "Bob Resident", note = "Tip", isResident = true),
            SystemChatReason.DetachedBatch(3, DetachBatchKind.HUDS, skippedRlvaCount = 1),
            SystemChatReason.SavedOutfit("Night Out", savedCount = 4, skippedBrokenLinkCount = 1),
            SystemChatReason.RezzedPrimPreset(PrimPreset.BOX),
            SystemChatReason.TerraformedLand(TerraformAction.RAISE),
            SystemChatReason.WearingItemInSlot("Denim Jacket", WearableType.JACKET),
            SystemChatReason.AvatarHealthCharacterTestNoStarter(CharacterTestGender.FEMALE),
            SystemChatReason.AutoDeclinedInventoryOffer("Mallory", InventoryOfferAutoDeclineReason.RLVA),
            SystemChatReason.CopyingLibraryItem("Starter Shirt", LibraryCopyActionKind.WEAR),
            SystemChatReason.DeRezRejected(DeRezActionKind.MOVE_TO_TRASH),
            SystemChatReason.ScriptPermissionDecisionNotice(
                action = ScriptPermissionActionKind.GRANTED,
                permissions = "Animate Avatar",
                objectName = "Dance Ball",
                ownerName = "DJ Nova",
                requiresCaution = false,
            ),
            SystemChatReason.AnimationExplorerStoppedSingle(sampleId),
            SystemChatReason.RawServerNotice("Region says hello"),
        )
        reasons.forEach { reason ->
            assertTrue(
                "Expected non-blank diagnostic English for ${reason::class.simpleName}",
                reason.toDiagnosticEnglish().isNotBlank(),
            )
        }
        assertEquals("Region says hello", SystemChatReason.RawServerNotice("Region says hello").toDiagnosticEnglish())
    }

    @Test
    fun redactResidentNamesRedactsOnlyResidentFields() {
        val following = SystemChatReason.FollowingResident("Alice Resident")
        val redactedFollowing = following.redactResidentNames("Resident") as SystemChatReason.FollowingResident
        assertEquals("Resident", redactedFollowing.targetName)
        assertNotEquals(following, redactedFollowing)

        val paidResident = SystemChatReason.PaidLinden(100, "Alice Resident", isResident = true)
        val redactedPaidResident = paidResident.redactResidentNames("Resident") as SystemChatReason.PaidLinden
        assertEquals("Resident", redactedPaidResident.targetName)

        val paidObject = SystemChatReason.PaidLinden(100, "Coffee Vendor", isResident = false)
        assertEquals(paidObject, paidObject.redactResidentNames("Resident"))

        val targetResident = SystemChatReason.TargetNoLongerNearby("Bob Resident", isResident = true)
        val redactedTarget = targetResident.redactResidentNames("Resident") as SystemChatReason.TargetNoLongerNearby
        assertEquals("Resident", redactedTarget.targetLabel)

        val targetObject = SystemChatReason.TargetNoLongerNearby("Chair", isResident = false)
        assertEquals(targetObject, targetObject.redactResidentNames("Resident"))

        val raw = SystemChatReason.RawServerNotice("Alice Resident entered the region")
        assertEquals(raw, raw.redactResidentNames("Resident"))
        assertFalse(SystemChatReason.FriendRequestSent.redactResidentNames("Resident") != SystemChatReason.FriendRequestSent)
    }
}
