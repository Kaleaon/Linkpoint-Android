package app.linkpoint.viewer

import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnBlockedSlot
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnRevertFailureReason
import app.linkpoint.core.TryOnRevertResult
import app.linkpoint.core.TryOnUnresolvedItem
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.ui.UiText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TryOnSandboxControllerTest {

    private class FakeTryOnSandboxGateway : TryOnSandboxGateway {
        var crowdDietActive = false
        var crowdDietNotice = "Restore your Crowd Diet outfit before starting Try-On."
        var captureCount = 0
        var revertSnapshots = mutableListOf<TryOnOutfitSnapshot>()
        var restoreWearableSlotOrderCalls = mutableListOf<Pair<TryOnOutfitSnapshot, WearableType>>()
        var detachCalls = mutableListOf<Pair<UUID, String>>()
        var validateRestoreAttachmentCalls = mutableListOf<Pair<UUID, Int>>()
        var restoreAttachmentCalls = mutableListOf<Pair<UUID, Int>>()
        var takeOffWearableCalls = mutableListOf<UUID>()
        var restoreWearableCalls = mutableListOf<Pair<UUID, WearableType>>()
        val callLog = mutableListOf<String>()

        var revertAction: (suspend (TryOnOutfitSnapshot) -> TryOnRevertResult)? = null
        var nextRestoreSlotOrderResult: OutfitActionResult = OutfitActionResult.Success(itemCount = 1)
        var nextValidateRestoreAttachmentResult: OutfitActionResult = OutfitActionResult.Success(itemCount = 1)
        var nextRevertResult: TryOnRevertResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            detachedAttachmentCount = 1,
            restoredWearableSlotCount = 1,
        )
        var nextDiff: TryOnOutfitDiff = TryOnOutfitDiff(
            attachmentDiffs = listOf(
                TryOnAttachmentDiffEntry(
                    pointId = 2,
                    pointLabel = "Skull",
                    kind = TryOnAttachmentDiffKind.DISPLACED,
                    addedItemId = UUID.fromString("22222222-0000-4000-8000-000000000001"),
                    addedName = "Demo Hair",
                    displacedItemId = UUID.fromString("11111111-0000-4000-8000-000000000001"),
                    displacedName = "Default Hair",
                    arcDelta = 6_200,
                ),
            ),
            wearableDiffs = emptyList(),
            complexity = TryOnComplexitySummary(
                baselineArc = 42_100,
                currentArc = 48_300,
                deltaArc = 6_200,
                percentDelta = 15,
            ),
        )

        override fun isCrowdDietActive(): Boolean = crowdDietActive

        override fun crowdDietActiveNotice(): String = crowdDietNotice

        override fun captureSnapshot(): TryOnOutfitSnapshot {
            captureCount++
            return TryOnOutfitSnapshot(
                capturedAtMs = 1_000L * captureCount,
                baseOutfitFolderId = null,
                cofTargetIds = emptySet(),
                wearableOrderDescriptions = emptyMap(),
                wearablesBySlot = emptyMap(),
                attachmentsByItemId = emptyMap(),
                totalArcScore = 42_100,
            )
        }

        override fun computeDiff(baseline: TryOnOutfitSnapshot): TryOnOutfitDiff = nextDiff

        override suspend fun revertToSnapshot(snapshot: TryOnOutfitSnapshot): TryOnRevertResult {
            revertSnapshots += snapshot
            return revertAction?.invoke(snapshot) ?: nextRevertResult
        }

        override suspend fun restoreWearableSlotOrder(
            snapshot: TryOnOutfitSnapshot,
            slot: WearableType,
        ): OutfitActionResult {
            restoreWearableSlotOrderCalls += snapshot to slot
            return nextRestoreSlotOrderResult
        }

        override fun detachAttachment(itemId: UUID, pointName: String): OutfitActionResult {
            detachCalls += itemId to pointName
            callLog += "detach:$itemId"
            return OutfitActionResult.Success(itemCount = 1)
        }

        override suspend fun validateRestoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult {
            validateRestoreAttachmentCalls += itemId to pointId
            callLog += "validate:$itemId"
            return nextValidateRestoreAttachmentResult
        }

        override suspend fun restoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult {
            restoreAttachmentCalls += itemId to pointId
            callLog += "restore:$itemId"
            return OutfitActionResult.Success(itemCount = 1)
        }

        override fun takeOffWearable(itemId: UUID): OutfitActionResult {
            takeOffWearableCalls += itemId
            return OutfitActionResult.Success(itemCount = 1)
        }

        override suspend fun restoreWearable(itemId: UUID, slot: WearableType): OutfitActionResult {
            restoreWearableCalls += itemId to slot
            return OutfitActionResult.Success(itemCount = 1)
        }
    }

    @Test
    fun chainedTryOnPreservesOriginalBaselineUntilKeepOrRevert() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()

        val firstRes = controller.tryOnFolder(folderA, "Cyber Jacket Demo") {
            OutfitActionResult.Success(itemCount = 2)
        }
        assertTrue(firstRes.isSuccess)
        assertEquals(1, gateway.captureCount)
        val firstSession = controller.session.value
        assertNotNull(firstSession)
        assertEquals("Cyber Jacket Demo", firstSession?.activeDemoName)
        assertEquals(1_000L, firstSession?.baseline?.capturedAtMs)

        // Chaining a second try-on must NOT recapture the baseline
        val secondRes = controller.tryOnFolder(folderB, "Neon Boots Demo") {
            OutfitActionResult.Success(itemCount = 1)
        }
        assertTrue(secondRes.isSuccess)
        assertEquals(1, gateway.captureCount)
        val secondSession = controller.session.value
        assertNotNull(secondSession)
        assertEquals("Neon Boots Demo", secondSession?.activeDemoName)
        assertEquals(listOf(folderA, folderB), secondSession?.triedFolderIds)
        assertEquals(1_000L, secondSession?.baseline?.capturedAtMs)

        // Revert must revert to the original pre-shopping baseline
        val revertRes = controller.revert()
        assertNotNull(revertRes)
        assertEquals(1, gateway.revertSnapshots.size)
        assertEquals(1_000L, gateway.revertSnapshots.single().capturedAtMs)
        assertNull(controller.session.value)
    }

    @Test
    fun keepClearsSessionWithoutCallingRevert() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)

        val _ = controller.tryOnFolder(UUID.randomUUID(), "Demo Dress") {
            OutfitActionResult.Success(itemCount = 1)
        }
        assertNotNull(controller.session.value)

        controller.keep()
        assertNull(controller.session.value)
        assertTrue(gateway.revertSnapshots.isEmpty())
    }

    @Test
    fun partialRlvaRevertKeepsSessionOpenWithErrorNoticeNamingBlockedSlots() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        gateway.nextRevertResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            detachedAttachmentCount = 0,
            blockedSlots = listOf(
                TryOnBlockedSlot(
                    slotLabel = "Skull",
                    reason = "Blocked by @remattach:skull=n",
                    pointId = 2,
                ),
            ),
        )
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Locked Hair Demo") {
            OutfitActionResult.Success(itemCount = 1)
        }

        val result = controller.revert()
        assertEquals(1, result.blockedSlots.size)

        val remaining = controller.session.value
        assertNotNull("Session should remain active when RLVa blocks some slots", remaining)
        assertFalse(remaining!!.isReverting)
        assertTrue(remaining.lastNoticeIsError)
        assertEquals(
            UiText.StringResource(
                R.string.try_on_notice_rlva_blocked_revert,
                UiText.StringResource(R.string.enum_attachment_point_skull),
            ),
            remaining.lastNotice,
        )
    }

    @Test
    fun toggleAttachmentAndWearableDiffInvokeExpectedGatewayOperations() = runTest {
        val addedId = UUID.randomUUID()
        val displacedId = UUID.randomUUID()
        val displacedEntry = TryOnAttachmentDiffEntry(
            pointId = 2,
            pointLabel = "Skull",
            kind = TryOnAttachmentDiffKind.DISPLACED,
            addedItemId = addedId,
            addedName = "Demo Hair",
            displacedItemId = displacedId,
            displacedName = "Default Hair",
            arcDelta = 1_500,
        )
        val alphaId = UUID.randomUUID()
        val wearableEntry = TryOnWearableDiffEntry(
            slot = WearableType.ALPHA,
            kind = TryOnWearableDiffKind.ADDED,
            itemId = alphaId,
            itemName = "Demo Torso Alpha",
            currentLayerIndex = 1,
        )
        val gateway = FakeTryOnSandboxGateway().apply {
            nextDiff = TryOnOutfitDiff(
                attachmentDiffs = listOf(displacedEntry),
                wearableDiffs = listOf(wearableEntry),
                complexity = TryOnComplexitySummary(42_100, 43_600, 1_500, 4),
            )
        }
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Jacket Demo") {
            OutfitActionResult.Success(itemCount = 2)
        }

        val attRes = controller.toggleAttachmentDiff(displacedEntry)
        assertTrue(attRes.isSuccess)
        assertEquals(listOf(addedId to "skull"), gateway.detachCalls)
        assertEquals(listOf(displacedId to 2), gateway.restoreAttachmentCalls)

        val wearRes = controller.toggleWearableDiff(wearableEntry)
        assertTrue(wearRes.isSuccess)
        assertEquals(listOf(alphaId), gateway.takeOffWearableCalls)
    }

    @Test
    fun revertResetsIsRevertingAndPreservesSessionOnCancellationOrException() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Demo Jacket") {
            OutfitActionResult.Success(itemCount = 1)
        }
        assertNotNull(controller.session.value)

        // 1. CancellationException during revert resets isReverting and preserves session.
        gateway.revertAction = { throw kotlinx.coroutines.CancellationException("screen left") }
        val cancelThrown = runCatching { controller.revert() }.exceptionOrNull()
        assertTrue(cancelThrown is kotlinx.coroutines.CancellationException)
        val afterCancel = controller.session.value
        assertNotNull("Session must remain active after cancelled revert", afterCancel)
        assertFalse("isReverting must reset to false after cancellation", afterCancel!!.isReverting)

        // 2. RuntimeException during revert also resets isReverting and preserves session.
        gateway.revertAction = { throw IllegalStateException("COF timeout") }
        val errThrown = runCatching { controller.revert() }.exceptionOrNull()
        assertTrue(errThrown is IllegalStateException)
        val afterErr = controller.session.value
        assertNotNull("Session must remain active after failed revert", afterErr)
        assertFalse("isReverting must reset to false after exception", afterErr!!.isReverting)
    }

    @Test
    fun firstTryOnFailureOrCancellationPreservesBaselineWhenDiffHasChangesAndClearsWhenUnchanged() = runTest {
        val emptyDiff = TryOnOutfitDiff(
            attachmentDiffs = emptyList(),
            wearableDiffs = emptyList(),
            complexity = TryOnComplexitySummary(42_100, 42_100, 0, 0),
        )
        val changedDiff = FakeTryOnSandboxGateway().nextDiff

        // 1. First try-on fails with zero diff -> session clears.
        run {
            val gateway = FakeTryOnSandboxGateway().apply { nextDiff = emptyDiff }
            val controller = TryOnSandboxController(gateway)
            val res = controller.tryOnFolder(UUID.randomUUID(), "Empty Demo") {
                OutfitActionResult.Failed("Failed before mutation")
            }
            assertFalse(res.isSuccess)
            assertNull("Session should clear when first try-on fails with no diff", controller.session.value)
        }

        // 2. First try-on fails after partial mutation -> baseline preserved with error notice.
        run {
            val gateway = FakeTryOnSandboxGateway().apply { nextDiff = emptyDiff }
            val controller = TryOnSandboxController(gateway)
            val res = controller.tryOnFolder(UUID.randomUUID(), "Partial Demo") {
                gateway.nextDiff = changedDiff
                OutfitActionResult.Failed("Partial wear failure")
            }
            assertFalse(res.isSuccess)
            val session = controller.session.value
            assertNotNull("Baseline must be preserved when appearance changed before failure", session)
            assertTrue(session!!.diff.hasChanges)
            assertTrue(session.lastNoticeIsError)
            assertEquals(UiText.DynamicString("Partial wear failure"), session.lastNotice)
            assertEquals(1_000L, session.baseline.capturedAtMs)
        }

        // 3. First try-on cancels with zero diff -> session clears.
        run {
            val gateway = FakeTryOnSandboxGateway().apply { nextDiff = emptyDiff }
            val controller = TryOnSandboxController(gateway)
            val thrown = runCatching {
                controller.tryOnFolder(UUID.randomUUID(), "Cancelled Empty Demo") {
                    throw kotlinx.coroutines.CancellationException("cancelled")
                }
            }.exceptionOrNull()
            assertTrue(thrown is kotlinx.coroutines.CancellationException)
            assertNull("Session should clear when first try-on cancels with no diff", controller.session.value)
        }

        // 4. First try-on cancels after partial mutation -> baseline preserved for one-tap Undo.
        run {
            val gateway = FakeTryOnSandboxGateway().apply { nextDiff = emptyDiff }
            val controller = TryOnSandboxController(gateway)
            val thrown = runCatching {
                controller.tryOnFolder(UUID.randomUUID(), "Cancelled Partial Demo") {
                    gateway.nextDiff = changedDiff
                    throw kotlinx.coroutines.CancellationException("cancelled mid-wear")
                }
            }.exceptionOrNull()
            assertTrue(thrown is kotlinx.coroutines.CancellationException)
            val session = controller.session.value
            assertNotNull("Baseline must be preserved when appearance changed before cancellation", session)
            assertTrue(session!!.diff.hasChanges)
            assertEquals(1_000L, session.baseline.capturedAtMs)
        }
    }

    @Test
    fun toggleLayerReorderedWearableDiffRestoresOnlyTargetSlotWithoutFullRevertOrDetach() = runTest {
        val alphaId = UUID.randomUUID()
        val reorderedEntry = TryOnWearableDiffEntry(
            slot = WearableType.ALPHA,
            kind = TryOnWearableDiffKind.LAYER_REORDERED,
            itemId = alphaId,
            itemName = "Demo Alpha",
            previousItemId = alphaId,
            previousItemName = "Demo Alpha",
            previousLayerIndex = 0,
            currentLayerIndex = 1,
        )
        val gateway = FakeTryOnSandboxGateway().apply {
            nextDiff = TryOnOutfitDiff(
                attachmentDiffs = emptyList(),
                wearableDiffs = listOf(reorderedEntry),
                complexity = TryOnComplexitySummary(42_100, 42_100, 0, 0),
            )
        }
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "BoM Demo") {
            OutfitActionResult.Success(itemCount = 2)
        }

        val res = controller.toggleWearableDiff(reorderedEntry)
        assertTrue(res.isSuccess)
        assertTrue("LAYER_REORDERED must NOT call full-outfit revertToSnapshot", gateway.revertSnapshots.isEmpty())
        assertTrue("LAYER_REORDERED must NOT detach tried-on attachments", gateway.detachCalls.isEmpty())
        assertEquals(1, gateway.restoreWearableSlotOrderCalls.size)
        assertEquals(WearableType.ALPHA, gateway.restoreWearableSlotOrderCalls.single().second)
        assertEquals(1_000L, gateway.restoreWearableSlotOrderCalls.single().first.capturedAtMs)
    }

    @Test
    fun partialUnresolvedRevertKeepsSessionOpenWithErrorNoticeNamingMissingItems() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val missingId = UUID.randomUUID()
        gateway.nextRevertResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            detachedAttachmentCount = 1,
            unresolvedItems = listOf(
                TryOnUnresolvedItem(itemId = missingId, label = "Default Hair"),
            ),
        )
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Demo Hair") {
            OutfitActionResult.Success(itemCount = 1)
        }

        val result = controller.revert()
        assertFalse("Unresolved baseline items must not report full revert", result.isFullRevert)
        assertEquals(1, result.unresolvedItems.size)

        val remaining = controller.session.value
        assertNotNull("Session must remain active when baseline items fail to resolve", remaining)
        assertFalse(remaining!!.isReverting)
        assertTrue(remaining.lastNoticeIsError)
        assertEquals(
            UiText.StringResource(
                R.string.try_on_notice_unresolved_revert,
                UiText.DynamicString("Default Hair"),
            ),
            remaining.lastNotice,
        )

        // When both RLVa-blocked slots and unresolved items occur, combine both localized notices.
        gateway.nextRevertResult = TryOnRevertResult(
            blockedSlots = listOf(
                TryOnBlockedSlot(slotLabel = "Skull", reason = "Locked", pointId = 2),
            ),
            unresolvedItems = listOf(
                TryOnUnresolvedItem(itemId = missingId, label = "Default Hair"),
            ),
        )
        val _ = controller.revert()
        assertEquals(
            UiText.StringResource(
                R.string.try_on_notice_partial_revert_pair,
                UiText.StringResource(
                    R.string.try_on_notice_rlva_blocked_revert,
                    UiText.StringResource(R.string.enum_attachment_point_skull),
                ),
                UiText.StringResource(
                    R.string.try_on_notice_unresolved_revert,
                    UiText.DynamicString("Default Hair"),
                ),
            ),
            controller.session.value?.lastNotice,
        )
    }

    @Test
    fun toggleDisplacedAttachmentDiffValidatesBeforeDetachingAndKeepsTryOnItemOnMissingBaseline() = runTest {
        val addedId = UUID.randomUUID()
        val displacedId = UUID.randomUUID()
        val displacedEntry = TryOnAttachmentDiffEntry(
            pointId = 2,
            pointLabel = "Skull",
            kind = TryOnAttachmentDiffKind.DISPLACED,
            addedItemId = addedId,
            addedName = "Demo Hair",
            displacedItemId = displacedId,
            displacedName = "Deleted Default Hair",
            arcDelta = 1_500,
        )

        // 1. When displaced baseline item is missing/deleted, do NOT detach the try-on attachment.
        run {
            val gateway = FakeTryOnSandboxGateway().apply {
                nextDiff = TryOnOutfitDiff(
                    attachmentDiffs = listOf(displacedEntry),
                    wearableDiffs = emptyList(),
                    complexity = TryOnComplexitySummary(42_100, 43_600, 1_500, 4),
                )
                nextValidateRestoreAttachmentResult = OutfitActionResult.Failed("Item is no longer available in Inventory.")
            }
            val controller = TryOnSandboxController(gateway)
            val _ = controller.tryOnFolder(UUID.randomUUID(), "Demo Hair") {
                OutfitActionResult.Success(itemCount = 1)
            }

            val res = controller.toggleAttachmentDiff(displacedEntry)
            assertFalse("Restore of deleted baseline attachment must fail", res.isSuccess)
            assertEquals(listOf(displacedId to 2), gateway.validateRestoreAttachmentCalls)
            assertTrue("Try-on attachment must NOT be detached when baseline validation fails", gateway.detachCalls.isEmpty())
            assertTrue("restoreAttachment must NOT be invoked when validation fails", gateway.restoreAttachmentCalls.isEmpty())
            val session = controller.session.value
            assertNotNull(session)
            assertTrue(session!!.lastNoticeIsError)
            assertEquals(UiText.DynamicString("Item is no longer available in Inventory."), session.lastNotice)
        }

        // 2. When displaced baseline item validates (e.g. resolved on demand), validate -> detach -> restore in order.
        run {
            val gateway = FakeTryOnSandboxGateway().apply {
                nextDiff = TryOnOutfitDiff(
                    attachmentDiffs = listOf(displacedEntry),
                    wearableDiffs = emptyList(),
                    complexity = TryOnComplexitySummary(42_100, 43_600, 1_500, 4),
                )
            }
            val controller = TryOnSandboxController(gateway)
            val _ = controller.tryOnFolder(UUID.randomUUID(), "Demo Hair") {
                OutfitActionResult.Success(itemCount = 1)
            }

            val res = controller.toggleAttachmentDiff(displacedEntry)
            assertTrue("Restore of valid displaced baseline attachment must succeed", res.isSuccess)
            assertEquals(
                listOf("validate:$displacedId", "detach:$addedId", "restore:$displacedId"),
                gateway.callLog,
            )
        }
    }

    @Test
    fun outfitActionFailuresResolveToLocalizedUiTextOrServerDetail() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Base Demo") {
            OutfitActionResult.Success(itemCount = 1)
        }

        val _ = controller.tryOnFolder(UUID.randomUUID(), "Disconnected Demo") {
            OutfitActionResult.NotConnected
        }
        assertEquals(
            UiText.StringResource(R.string.outfits_action_not_connected),
            controller.session.value?.lastNotice,
        )

        val _ = controller.tryOnFolder(UUID.randomUUID(), "RLVa Generic Demo") {
            OutfitActionResult.BlockedByRlva(reason = null)
        }
        assertEquals(
            UiText.StringResource(R.string.outfits_action_blocked_by_rlva),
            controller.session.value?.lastNotice,
        )

        val _ = controller.tryOnFolder(UUID.randomUUID(), "RLVa Detail Demo") {
            OutfitActionResult.BlockedByRlva(reason = "@remattach:skull=n")
        }
        assertEquals(
            UiText.DynamicString("@remattach:skull=n"),
            controller.session.value?.lastNotice,
        )

        val _ = controller.tryOnFolder(UUID.randomUUID(), "Mandatory Body Part Demo") {
            OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE)
        }
        assertEquals(
            UiText.StringResource(
                R.string.outfits_action_mandatory_body_part,
                UiText.StringResource(R.string.enum_wearable_type_shape),
            ),
            controller.session.value?.lastNotice,
        )

        val _ = controller.tryOnFolder(UUID.randomUUID(), "Blank Failure Demo") {
            OutfitActionResult.Failed("")
        }
        assertEquals(
            UiText.StringResource(R.string.outfits_action_failed),
            controller.session.value?.lastNotice,
        )
    }

    @Test
    fun revertFailureReasonsAndTypedBlockedSlotsResolveToLocalizedUiText() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Revert Test Demo") {
            OutfitActionResult.Success(itemCount = 1)
        }

        gateway.nextRevertResult = TryOnRevertResult(
            failureMessage = "Not connected to Second Life",
            failureReason = TryOnRevertFailureReason.NOT_CONNECTED,
        )
        val _ = controller.revert()
        assertEquals(
            UiText.StringResource(R.string.try_on_notice_revert_not_connected),
            controller.session.value?.lastNotice,
        )

        gateway.nextRevertResult = TryOnRevertResult(
            failureMessage = "Failed to update Current Outfit folder while reverting try-on changes.",
            failureReason = TryOnRevertFailureReason.COF_SYNC_FAILED,
        )
        val _ = controller.revert()
        assertEquals(
            UiText.StringResource(R.string.try_on_notice_revert_cof_sync_failed),
            controller.session.value?.lastNotice,
        )

        gateway.nextRevertResult = TryOnRevertResult(
            failureMessage = "Custom server error",
            failureReason = null,
        )
        val _ = controller.revert()
        assertEquals(
            UiText.DynamicString("Custom server error"),
            controller.session.value?.lastNotice,
        )

        gateway.nextRevertResult = TryOnRevertResult(
            blockedSlots = listOf(
                TryOnBlockedSlot("Alpha", "Locked", wearableType = WearableType.ALPHA),
                TryOnBlockedSlot("Right Hand", "Locked", pointId = 6),
                TryOnBlockedSlot("Right Hand", "Locked again", pointId = 6),
                TryOnBlockedSlot("Point #99", "Locked", pointId = 99),
                TryOnBlockedSlot("Attachment", "Locked", pointId = 0),
                TryOnBlockedSlot("Legacy Slot", "Locked"),
            ),
        )
        val _ = controller.revert()
        val expectedJoined = listOf(
            UiText.StringResource(R.string.enum_wearable_type_alpha),
            UiText.StringResource(R.string.enum_attachment_point_right_hand),
            UiText.StringResource(R.string.enum_attachment_point_numbered, 99),
            UiText.StringResource(R.string.enum_attachment_point_generic),
            UiText.DynamicString("Legacy Slot"),
        ).reduce { acc, item ->
            UiText.StringResource(R.string.try_on_notice_slot_list_pair, acc, item)
        }
        assertEquals(
            UiText.StringResource(R.string.try_on_notice_rlva_blocked_revert, expectedJoined),
            controller.session.value?.lastNotice,
        )
        assertNull("Partial RLVa revert must not emit trash handoff prompt", controller.handoff.value)
    }

    @Test
    fun keepAndFileEmitsKeepAndFileHandoffWithAllTriedFolderIds() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()

        val _ = controller.tryOnFolder(folderA, "Cyber Jacket Demo") { OutfitActionResult.Success(itemCount = 2) }
        val _ = controller.tryOnFolder(folderB, "Neon Boots Demo") { OutfitActionResult.Success(itemCount = 1) }

        controller.keepAndFile()

        assertNull(controller.session.value)
        val handoff = controller.handoff.value as? TryOnPostSessionHandoff.KeepAndFile
        assertNotNull("Expected KeepAndFile handoff after keepAndFile()", handoff)
        assertEquals("Neon Boots Demo", handoff!!.demoName)
        assertEquals(listOf(folderA, folderB), handoff.folderIds)

        controller.dismissHandoff()
        assertNull(controller.handoff.value)
    }

    @Test
    fun fullRevertEmitsRevertTrashPromptHandoffAndClearResetsIt() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()

        val _ = controller.tryOnFolder(folderA, "Cyber Jacket Demo") { OutfitActionResult.Success(itemCount = 2) }
        val _ = controller.tryOnFolder(folderB, "Neon Boots Demo") { OutfitActionResult.Success(itemCount = 1) }

        val revertResult = controller.revert()
        assertTrue(revertResult.isFullRevert)
        assertNull(controller.session.value)

        val handoff = controller.handoff.value as? TryOnPostSessionHandoff.RevertTrashPrompt
        assertNotNull("Expected RevertTrashPrompt after full revert", handoff)
        assertEquals("Neon Boots Demo", handoff!!.demoName)
        assertEquals(listOf(folderA, folderB), handoff.folderIds)

        controller.clear()
        assertNull(controller.handoff.value)
    }

    @Test
    fun showHandoffErrorKeepsActiveHandoffOpenAndSurfacesMessage() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)
        val folderA = UUID.randomUUID()

        val _ = controller.tryOnFolder(folderA, "Cyber Jacket Demo") { OutfitActionResult.Success(itemCount = 1) }
        controller.keepAndFile()

        val error = UiText.DynamicString("Protected folder cannot be moved")
        controller.showHandoffError(error)

        val keepHandoff = controller.handoff.value as? TryOnPostSessionHandoff.KeepAndFile
        assertNotNull("KeepAndFile handoff must stay open on error", keepHandoff)
        assertEquals(error, keepHandoff!!.errorMessage)

        val command = app.linkpoint.viewer.ui.InventoryUndoCommand.Rename(folderA, true, "Old", "New")
        controller.showHandoffResult(
            demoName = "Cyber Jacket Demo",
            folderIds = listOf(folderA),
            summary = UiText.DynamicString("Moved 1 folder"),
            undoCommand = command,
            errorMessage = error,
        )
        val completed = controller.handoff.value as? TryOnPostSessionHandoff.ActionCompleted
        assertNotNull(completed)
        assertTrue(completed!!.undoCommand === command)
        assertEquals(error, completed.errorMessage)
    }

    @Test
    fun capSkippedRevertKeepsSessionActiveRefreshesDiffAndDisplaysAttachmentLimitNotice() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val skippedId = UUID.randomUUID()
        val limitMsg = "Attachment limit reached (38 / 38). Skipped 1 attachment."
        gateway.nextRevertResult = TryOnRevertResult(
            restoredAttachmentCount = 1,
            detachedAttachmentCount = 0,
            skippedAttachmentIds = setOf(skippedId),
            attachmentLimitMessage = limitMsg,
        )
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Demo Hair") {
            OutfitActionResult.Success(itemCount = 1)
        }

        val result = controller.revert()
        assertFalse("Cap-skipped revert must not report full revert", result.isFullRevert)
        assertTrue("Cap-skipped revert must report partial revert", result.isPartialRevert)

        val remaining = controller.session.value
        assertNotNull("Session must stay active when baseline attachments are cap-skipped", remaining)
        assertFalse(remaining!!.isReverting)
        assertTrue(remaining.lastNoticeIsError)
        assertEquals(UiText.DynamicString(limitMsg), remaining.lastNotice)
        assertNull("Handoff prompt must not open on partial cap-skipped revert", controller.handoff.value)

        // Combined RLVa-blocked slot and attachment cap overflow surfaces both notices.
        val zeroFitMsg = "Attachment limit reached (38 / 38). Detach an item before adding more attachments."
        gateway.nextRevertResult = TryOnRevertResult(
            blockedSlots = listOf(
                TryOnBlockedSlot(slotLabel = "Right Hand", reason = "RLVa @remattach=n", pointId = 6),
            ),
            skippedAttachmentIds = setOf(skippedId),
            attachmentLimitMessage = zeroFitMsg,
        )
        val combined = controller.revert()
        assertFalse(combined.isFullRevert)
        assertTrue(combined.isPartialRevert)
        assertEquals(
            UiText.StringResource(
                R.string.try_on_notice_partial_revert_pair,
                UiText.StringResource(
                    R.string.try_on_notice_rlva_blocked_revert,
                    UiText.StringResource(R.string.enum_attachment_point_right_hand),
                ),
                UiText.DynamicString(zeroFitMsg),
            ),
            controller.session.value?.lastNotice,
        )
    }

    @Test
    fun tryOnFolderBlocksStartWhileCrowdDietIsActiveAndSucceedsAfterRestore() = runTest {
        val gateway = FakeTryOnSandboxGateway().apply {
            crowdDietActive = true
        }
        val controller = TryOnSandboxController(gateway)
        val folderId = UUID.randomUUID()
        var wearCalls = 0

        val blocked = controller.tryOnFolder(folderId, "Cyber Jacket Demo") {
            wearCalls++
            OutfitActionResult.Success(itemCount = 2)
        }

        assertTrue("Expected OutfitActionResult.Failed when Crowd Diet is active", blocked is OutfitActionResult.Failed)
        assertEquals(gateway.crowdDietNotice, (blocked as OutfitActionResult.Failed).reason)
        assertEquals("Baseline snapshot must not be captured while Crowd Diet is active", 0, gateway.captureCount)
        assertEquals("Wear action must not execute while Crowd Diet is active", 0, wearCalls)
        assertNull("Try-On session must remain null when blocked by Crowd Diet", controller.session.value)

        // Once Crowd Diet is restored, Try-On proceeds normally and captures the full baseline.
        gateway.crowdDietActive = false
        val allowed = controller.tryOnFolder(folderId, "Cyber Jacket Demo") {
            wearCalls++
            OutfitActionResult.Success(itemCount = 2)
        }

        assertTrue(allowed.isSuccess)
        assertEquals(1, gateway.captureCount)
        assertEquals(1, wearCalls)
        assertNotNull(controller.session.value)
    }

    @Test
    fun toggleAttachmentAndWearableDiffRejectMidRevertCallsWithoutMutatingWornItems() = runTest {
        val addedId = UUID.randomUUID()
        val displacedId = UUID.randomUUID()
        val attachmentEntry = TryOnAttachmentDiffEntry(
            pointId = 2,
            pointLabel = "Skull",
            kind = TryOnAttachmentDiffKind.DISPLACED,
            addedItemId = addedId,
            addedName = "Demo Hair",
            displacedItemId = displacedId,
            displacedName = "Default Hair",
            arcDelta = 1_500,
        )
        val alphaId = UUID.randomUUID()
        val wearableEntry = TryOnWearableDiffEntry(
            slot = WearableType.ALPHA,
            kind = TryOnWearableDiffKind.ADDED,
            itemId = alphaId,
            itemName = "Demo Torso Alpha",
            currentLayerIndex = 1,
        )
        val revertStarted = CompletableDeferred<Unit>()
        val allowRevertFinish = CompletableDeferred<Unit>()
        val gateway = FakeTryOnSandboxGateway().apply {
            nextDiff = TryOnOutfitDiff(
                attachmentDiffs = listOf(attachmentEntry),
                wearableDiffs = listOf(wearableEntry),
                complexity = TryOnComplexitySummary(42_100, 43_600, 1_500, 4),
            )
            revertAction = {
                val _ = revertStarted.complete(Unit)
                allowRevertFinish.await()
                nextRevertResult
            }
        }
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Cyber Jacket Demo") {
            OutfitActionResult.Success(itemCount = 2)
        }

        val revertJob = async { controller.revert() }
        revertStarted.await()
        assertTrue("Expected session.isReverting while revert is in flight", controller.session.value?.isReverting == true)

        val attachmentRes = controller.toggleAttachmentDiff(attachmentEntry)
        val wearableRes = controller.toggleWearableDiff(wearableEntry)
        assertTrue("Mid-revert attachment toggle must be rejected", attachmentRes is OutfitActionResult.NotWorn)
        assertTrue("Mid-revert wearable toggle must be rejected", wearableRes is OutfitActionResult.NotWorn)
        assertTrue(gateway.validateRestoreAttachmentCalls.isEmpty())
        assertTrue(gateway.detachCalls.isEmpty())
        assertTrue(gateway.restoreAttachmentCalls.isEmpty())
        assertTrue(gateway.takeOffWearableCalls.isEmpty())
        assertTrue(gateway.restoreWearableCalls.isEmpty())
        assertTrue(gateway.restoreWearableSlotOrderCalls.isEmpty())

        val _ = allowRevertFinish.complete(Unit)
        assertTrue(revertJob.await().isFullRevert)
        assertNull(controller.session.value)
    }

    @Test
    fun toggleAttachmentAndWearableDiffRejectStaleEntriesNotInActiveDiff() = runTest {
        val addedId = UUID.randomUUID()
        val displacedId = UUID.randomUUID()
        val staleAttachmentEntry = TryOnAttachmentDiffEntry(
            pointId = 2,
            pointLabel = "Skull",
            kind = TryOnAttachmentDiffKind.DISPLACED,
            addedItemId = addedId,
            addedName = "Demo Hair",
            displacedItemId = displacedId,
            displacedName = "Default Hair",
            arcDelta = 1_500,
        )
        val alphaId = UUID.randomUUID()
        val staleWearableEntry = TryOnWearableDiffEntry(
            slot = WearableType.ALPHA,
            kind = TryOnWearableDiffKind.ADDED,
            itemId = alphaId,
            itemName = "Demo Torso Alpha",
            currentLayerIndex = 1,
        )
        val emptyDiff = TryOnOutfitDiff(
            attachmentDiffs = emptyList(),
            wearableDiffs = emptyList(),
            complexity = TryOnComplexitySummary(42_100, 42_100, 0, 0),
        )
        val gateway = FakeTryOnSandboxGateway().apply {
            nextDiff = TryOnOutfitDiff(
                attachmentDiffs = listOf(staleAttachmentEntry),
                wearableDiffs = listOf(staleWearableEntry),
                complexity = TryOnComplexitySummary(42_100, 43_600, 1_500, 4),
            )
        }
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Cyber Jacket Demo") {
            OutfitActionResult.Success(itemCount = 2)
        }

        // Live appearance changed so neither entry is in the active diff anymore.
        gateway.nextDiff = emptyDiff

        val attachmentRes = controller.toggleAttachmentDiff(staleAttachmentEntry)
        val wearableRes = controller.toggleWearableDiff(staleWearableEntry)
        assertTrue("Stale attachment toggle must be rejected", attachmentRes is OutfitActionResult.NotWorn)
        assertTrue("Stale wearable toggle must be rejected", wearableRes is OutfitActionResult.NotWorn)
        assertTrue(gateway.validateRestoreAttachmentCalls.isEmpty())
        assertTrue(gateway.detachCalls.isEmpty())
        assertTrue(gateway.restoreAttachmentCalls.isEmpty())
        assertTrue(gateway.takeOffWearableCalls.isEmpty())
        assertTrue(gateway.restoreWearableCalls.isEmpty())
        assertTrue(gateway.restoreWearableSlotOrderCalls.isEmpty())
        assertEquals(emptyDiff, controller.session.value?.diff)
    }
}
