package app.linkpoint.viewer

import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnBlockedSlot
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnRevertResult
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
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
        var captureCount = 0
        var revertSnapshots = mutableListOf<TryOnOutfitSnapshot>()
        var detachCalls = mutableListOf<Pair<UUID, String>>()
        var restoreAttachmentCalls = mutableListOf<Pair<UUID, Int>>()
        var takeOffWearableCalls = mutableListOf<UUID>()
        var restoreWearableCalls = mutableListOf<Pair<UUID, WearableType>>()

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
            return nextRevertResult
        }

        override fun detachAttachment(itemId: UUID, pointName: String): OutfitActionResult {
            detachCalls += itemId to pointName
            return OutfitActionResult.Success(itemCount = 1)
        }

        override fun restoreAttachment(itemId: UUID, pointId: Int): OutfitActionResult {
            restoreAttachmentCalls += itemId to pointId
            return OutfitActionResult.Success(itemCount = 1)
        }

        override fun takeOffWearable(itemId: UUID): OutfitActionResult {
            takeOffWearableCalls += itemId
            return OutfitActionResult.Success(itemCount = 1)
        }

        override fun restoreWearable(itemId: UUID, slot: WearableType): OutfitActionResult {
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
                TryOnBlockedSlot("Skull", "Blocked by @remattach:skull=n"),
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
        assertTrue(remaining.lastNotice?.contains("Skull") == true)
    }

    @Test
    fun toggleAttachmentAndWearableDiffInvokeExpectedGatewayOperations() = runTest {
        val gateway = FakeTryOnSandboxGateway()
        val controller = TryOnSandboxController(gateway)
        val _ = controller.tryOnFolder(UUID.randomUUID(), "Jacket Demo") {
            OutfitActionResult.Success(itemCount = 2)
        }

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
        val attRes = controller.toggleAttachmentDiff(displacedEntry)
        assertTrue(attRes.isSuccess)
        assertEquals(listOf(addedId to "skull"), gateway.detachCalls)
        assertEquals(listOf(displacedId to 2), gateway.restoreAttachmentCalls)

        val alphaId = UUID.randomUUID()
        val wearableEntry = TryOnWearableDiffEntry(
            slot = WearableType.ALPHA,
            kind = TryOnWearableDiffKind.ADDED,
            itemId = alphaId,
            itemName = "Demo Torso Alpha",
            currentLayerIndex = 1,
        )
        val wearRes = controller.toggleWearableDiff(wearableEntry)
        assertTrue(wearRes.isSuccess)
        assertEquals(listOf(alphaId), gateway.takeOffWearableCalls)
    }
}
