package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableLayerOrderCodec
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class TryOnOutfitSandboxTest {

    private val selfId = UUID.fromString("00000000-0000-4000-8000-000000000099")
    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val cofId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val clothingId = UUID.fromString("90000000-0000-4000-8000-000000000001")
    private val hairBaseId = UUID.fromString("20000000-0000-4000-8000-000000000001")
    private val demoHairId = UUID.fromString("20000000-0000-4000-8000-000000000002")
    private val jacketId = UUID.fromString("20000000-0000-4000-8000-000000000003")
    private val alphaBaseId = UUID.fromString("30000000-0000-4000-8000-000000000001")
    private val alphaDemoId = UUID.fromString("30000000-0000-4000-8000-000000000002")
    private val tattooBaseId = UUID.fromString("30000000-0000-4000-8000-000000000003")
    private val tattooDemoId = UUID.fromString("30000000-0000-4000-8000-000000000004")

    private fun makeInventory(
        items: List<InventoryItem>,
    ): InventoryState = InventoryState(
        folders = mapOf(
            rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
        ),
        items = items.groupBy { it.parentId },
    )

    private fun linkItem(
        targetId: UUID,
        name: String,
        description: String = "",
    ): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = cofId,
        name = name,
        assetType = 24,
        invType = 0,
        description = description,
        assetId = targetId,
    )

    private fun realItem(
        id: UUID,
        name: String,
        assetType: Int,
        flags: Int = 0,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = clothingId,
        name = name,
        assetType = assetType,
        invType = if (assetType == 5) 18 else 6,
        description = "",
        assetId = UUID.randomUUID(),
        flags = flags,
    )

    private fun complexityReport(
        totalArc: Int,
        attachments: List<AttachmentComplexity>,
    ): AvatarComplexityReport = AvatarComplexityReport(
        avatarId = selfId,
        localId = 1L,
        score = totalArc,
        attachmentCount = attachments.size,
        triangleEstimate = attachments.sumOf { it.triangleEstimate },
        isJellyDoll = false,
        attachments = attachments,
    )

    @Test
    fun captureSnapshotAndComputeDiffClassifiesDisplacedAttachmentsBomLayersAndArcDelta() {
        val baseHairItem = realItem(hairBaseId, "Default Hair", assetType = 6)
        val demoHairItem = realItem(demoHairId, "Demo Hair", assetType = 6)
        val demoJacketItem = realItem(jacketId, "Cyber Jacket", assetType = 6)
        val baseAlphaItem = realItem(alphaBaseId, "Base Torso Alpha", assetType = 5, flags = WearableType.ALPHA.code)
        val demoAlphaItem = realItem(alphaDemoId, "Demo Torso Alpha", assetType = 5, flags = WearableType.ALPHA.code)
        val baseTattooItem = realItem(tattooBaseId, "Base Tattoo", assetType = 5, flags = WearableType.TATTOO.code)
        val demoTattooItem = realItem(tattooDemoId, "Demo Tattoo", assetType = 5, flags = WearableType.TATTOO.code)

        val baselineInv = makeInventory(
            listOf(
                baseHairItem,
                demoHairItem,
                demoJacketItem,
                baseAlphaItem,
                demoAlphaItem,
                baseTattooItem,
                demoTattooItem,
                linkItem(hairBaseId, "Default Hair"),
                linkItem(alphaBaseId, "Base Torso Alpha", WearableLayerOrderCodec.format(WearableType.ALPHA, 0).orEmpty()),
                linkItem(tattooBaseId, "Base Tattoo", WearableLayerOrderCodec.format(WearableType.TATTOO, 0).orEmpty()),
            ),
        )

        val baselineWearables = mapOf(
            WearableType.ALPHA to listOf(
                WornWearable(WearableType.ALPHA, alphaBaseId, baseAlphaItem.assetId ?: UUID.randomUUID(), "Base Torso Alpha"),
            ),
            WearableType.TATTOO to listOf(
                WornWearable(WearableType.TATTOO, tattooBaseId, baseTattooItem.assetId ?: UUID.randomUUID(), "Base Tattoo"),
            ),
        )
        val baselineTracker = WornAttachmentTracker().apply {
            recordFallback(hairBaseId, attachmentPt = 2) // Skull = 2
        }
        val baselineReport = complexityReport(
            totalArc = 42_100,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 10L,
                    attachItemId = hairBaseId,
                    displayName = "Default Hair",
                    attachmentPoint = 2,
                    score = 5_000,
                    triangleEstimate = 1_000,
                    isMesh = true,
                ),
            ),
        )

        val baseline = TryOnOutfitSandbox.captureSnapshot(
            inventory = baselineInv,
            cofId = cofId,
            baseOutfitFolderId = null,
            wornWearables = baselineWearables,
            attachedItemIds = setOf(hairBaseId),
            wornAttachmentTracker = baselineTracker,
            scene = SceneStore(),
            selfId = selfId,
            complexityReport = baselineReport,
            nowMs = 1_000L,
        )

        assertEquals(42_100, baseline.totalArcScore)
        assertTrue(baseline.cofTargetIds.containsAll(setOf(hairBaseId, alphaBaseId, tattooBaseId)))
        assertEquals(listOf(alphaBaseId), baseline.wearablesBySlot[WearableType.ALPHA]?.map { it.itemId })

        val currentInv = makeInventory(
            listOf(
                baseHairItem,
                demoHairItem,
                demoJacketItem,
                baseAlphaItem,
                demoAlphaItem,
                baseTattooItem,
                demoTattooItem,
                linkItem(demoHairId, "Demo Hair"),
                linkItem(jacketId, "Cyber Jacket"),
                linkItem(alphaBaseId, "Base Torso Alpha", WearableLayerOrderCodec.format(WearableType.ALPHA, 0).orEmpty()),
                linkItem(alphaDemoId, "Demo Torso Alpha", WearableLayerOrderCodec.format(WearableType.ALPHA, 1).orEmpty()),
                linkItem(tattooDemoId, "Demo Tattoo", WearableLayerOrderCodec.format(WearableType.TATTOO, 0).orEmpty()),
            ),
        )
        val currentWearables = mapOf(
            WearableType.ALPHA to listOf(
                WornWearable(WearableType.ALPHA, alphaBaseId, baseAlphaItem.assetId ?: UUID.randomUUID(), "Base Torso Alpha"),
                WornWearable(WearableType.ALPHA, alphaDemoId, demoAlphaItem.assetId ?: UUID.randomUUID(), "Demo Torso Alpha"),
            ),
            WearableType.TATTOO to listOf(
                WornWearable(WearableType.TATTOO, tattooDemoId, demoTattooItem.assetId ?: UUID.randomUUID(), "Demo Tattoo"),
            ),
        )
        val currentTracker = WornAttachmentTracker().apply {
            recordFallback(demoHairId, attachmentPt = 2)
            recordFallback(jacketId, attachmentPt = 1)
        }
        val currentReport = complexityReport(
            totalArc = 56_300,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 11L,
                    attachItemId = demoHairId,
                    displayName = "Demo Hair",
                    attachmentPoint = 2,
                    score = 11_200,
                    triangleEstimate = 2_400,
                    isMesh = true,
                ),
                AttachmentComplexity(
                    localId = 12L,
                    attachItemId = jacketId,
                    displayName = "Cyber Jacket",
                    attachmentPoint = 1,
                    score = 8_000,
                    triangleEstimate = 3_200,
                    isMesh = true,
                ),
            ),
        )

        val currentAttachments = TryOnOutfitSandbox.collectCurrentAttachments(
            inventory = currentInv,
            cofId = cofId,
            attachedItemIds = setOf(demoHairId, jacketId),
            wornAttachmentTracker = currentTracker,
            scene = SceneStore(),
            selfId = selfId,
            complexityReport = currentReport,
        )

        val diff = TryOnOutfitSandbox.computeDiff(
            baseline = baseline,
            currentWearables = currentWearables,
            currentAttachments = currentAttachments,
            currentComplexity = currentReport,
        )

        val skullDiff = diff.attachmentDiffs.first { it.pointId == 2 }
        assertEquals(TryOnAttachmentDiffKind.DISPLACED, skullDiff.kind)
        assertEquals("Demo Hair", skullDiff.addedName)
        assertEquals("Default Hair", skullDiff.displacedName)
        assertEquals(6_200, skullDiff.arcDelta)

        val chestDiff = diff.attachmentDiffs.first { it.pointId == 1 }
        assertEquals(TryOnAttachmentDiffKind.ADDED, chestDiff.kind)
        assertEquals("Cyber Jacket", chestDiff.addedName)
        assertEquals(8_000, chestDiff.arcDelta)

        assertTrue(
            diff.wearableDiffs.any {
                it.kind == TryOnWearableDiffKind.ADDED &&
                    it.itemId == alphaDemoId &&
                    it.currentLayerIndex == 1
            },
        )
        assertTrue(
            diff.wearableDiffs.any {
                it.slot == WearableType.TATTOO &&
                    (it.kind == TryOnWearableDiffKind.REPLACED || it.kind == TryOnWearableDiffKind.ADDED)
            },
        )

        assertEquals(42_100, diff.complexity.baselineArc)
        assertEquals(56_300, diff.complexity.currentArc)
        assertEquals(14_200, diff.complexity.deltaArc)
        assertEquals(34, diff.complexity.percentDelta)
        assertTrue(diff.hasChanges)
    }

    @Test
    fun computeDiffDetectsBomLayerReorderAndHandlesUnknownArcWithoutFakingZero() {
        val alpha1 = realItem(alphaBaseId, "Alpha One", assetType = 5, flags = WearableType.ALPHA.code)
        val alpha2 = realItem(alphaDemoId, "Alpha Two", assetType = 5, flags = WearableType.ALPHA.code)
        val inv = makeInventory(listOf(alpha1, alpha2))

        val baselineWearables = mapOf(
            WearableType.ALPHA to listOf(
                WornWearable(WearableType.ALPHA, alphaBaseId, alpha1.assetId ?: UUID.randomUUID(), "Alpha One"),
                WornWearable(WearableType.ALPHA, alphaDemoId, alpha2.assetId ?: UUID.randomUUID(), "Alpha Two"),
            ),
        )
        val reorderedWearables = mapOf(
            WearableType.ALPHA to listOf(
                WornWearable(WearableType.ALPHA, alphaDemoId, alpha2.assetId ?: UUID.randomUUID(), "Alpha Two"),
                WornWearable(WearableType.ALPHA, alphaBaseId, alpha1.assetId ?: UUID.randomUUID(), "Alpha One"),
            ),
        )

        val baseline = TryOnOutfitSandbox.captureSnapshot(
            inventory = inv,
            cofId = cofId,
            baseOutfitFolderId = null,
            wornWearables = baselineWearables,
            attachedItemIds = emptySet(),
            wornAttachmentTracker = WornAttachmentTracker(),
            scene = SceneStore(),
            selfId = selfId,
            complexityReport = null,
        )
        val diff = TryOnOutfitSandbox.computeDiff(
            baseline = baseline,
            currentWearables = reorderedWearables,
            currentAttachments = emptyMap(),
            currentComplexity = null,
        )

        assertTrue(diff.wearableDiffs.any { it.kind == TryOnWearableDiffKind.LAYER_REORDERED && it.itemId == alphaDemoId })
        assertNull(diff.complexity.baselineArc)
        assertNull(diff.complexity.currentArc)
        assertNull(diff.complexity.deltaArc)
        assertNull(diff.complexity.percentDelta)
    }

    @Test
    fun computeDiffReturnsNoChangesWhenCurrentMatchesBaseline() {
        val alpha1 = realItem(alphaBaseId, "Alpha One", assetType = 5, flags = WearableType.ALPHA.code)
        val inv = makeInventory(listOf(alpha1))
        val worn = mapOf(
            WearableType.ALPHA to listOf(
                WornWearable(WearableType.ALPHA, alphaBaseId, alpha1.assetId ?: UUID.randomUUID(), "Alpha One"),
            ),
        )
        val baseline = TryOnOutfitSandbox.captureSnapshot(
            inventory = inv,
            cofId = cofId,
            baseOutfitFolderId = null,
            wornWearables = worn,
            attachedItemIds = emptySet(),
            wornAttachmentTracker = WornAttachmentTracker(),
            scene = SceneStore(),
            selfId = selfId,
            complexityReport = null,
        )
        val diff = TryOnOutfitSandbox.computeDiff(
            baseline = baseline,
            currentWearables = worn,
            currentAttachments = emptyMap(),
            currentComplexity = null,
        )

        assertFalse(diff.hasChanges)
        assertEquals(0, diff.changedSlotCount)
    }

    @Test
    fun collectCurrentAttachmentsSkipsTemporaryOnRezBodyAndHudAttachments() {
        val baseHairItem = realItem(hairBaseId, "Default Hair", assetType = 6)
        val inv = makeInventory(listOf(baseHairItem, linkItem(hairBaseId, "Default Hair")))
        val scene = SceneStore()
        val selfLocalId = 100L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 2,
                attachItemId = hairBaseId,
            ),
        )
        val tempPropId = UUID.randomUUID()
        val tempHudFullId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = tempPropId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 103L,
                fullId = tempHudFullId,
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = null,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )

        val snapshot = TryOnOutfitSandbox.captureSnapshot(
            inventory = inv,
            cofId = cofId,
            baseOutfitFolderId = null,
            wornWearables = emptyMap(),
            attachedItemIds = setOf(hairBaseId),
            wornAttachmentTracker = WornAttachmentTracker(),
            scene = scene,
            selfId = selfId,
        )

        assertEquals(setOf(hairBaseId), snapshot.attachmentsByItemId.keys)
        assertFalse(tempPropId in snapshot.attachmentsByItemId)
        assertFalse(tempHudFullId in snapshot.attachmentsByItemId)
    }

    @Test
    fun snapshotDoesNotInventInventoryIdentityFromWorldFullIdOrStaleTemporaryAliases() {
        val worldOnlyId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val tempWorldId = UUID.randomUUID()
        val knownInventoryId = UUID.randomUUID()
        val tempLink = linkItem(tempItemId, "Temporary prop")
        val persistentItem = realItem(jacketId, "Persistent jacket", assetType = 6)
        val inv = makeInventory(
            listOf(
                realItem(tempItemId, "Temporary prop", assetType = 6),
                tempLink,
                persistentItem,
                linkItem(jacketId, "Persistent jacket"),
                realItem(knownInventoryId, "Known inventory", assetType = 6),
                linkItem(knownInventoryId, "Known inventory"),
            ),
        )
        val scene = SceneStore()
        val selfLocalId = 100L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(localId = 101L, fullId = worldOnlyId, parentId = selfLocalId, attachmentPoint = 6),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = tempWorldId,
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = tempItemId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )
        scene.putForTest(
            SimObject(localId = 103L, fullId = knownInventoryId, parentId = selfLocalId, attachmentPoint = 6),
        )
        val tracker = WornAttachmentTracker().apply {
            recordFallback(knownInventoryId, attachmentPt = 39)
            recordFallback(jacketId, attachmentPt = 39)
            recordFallback(tempItemId, attachmentPt = AttachmentPoint.HUD_CENTER)
        }
        val current = TryOnOutfitSandbox.collectCurrentAttachments(
            inventory = inv,
            cofId = cofId,
            attachedItemIds = setOf(worldOnlyId, tempWorldId, tempItemId, tempLink.id, jacketId, knownInventoryId),
            wornAttachmentTracker = tracker,
            scene = scene,
            selfId = selfId,
        )
        assertEquals("Only independently valid inventory attachments are restorable", setOf(jacketId, knownInventoryId), current.keys)
        assertEquals(39, current[jacketId]?.pointId)
        assertEquals("Do not treat a coincident world UUID as live point evidence", 39, current[knownInventoryId]?.pointId)
    }

    @Test
    fun temporaryCopyDoesNotHideOrOverrideConfirmedPermanentInventoryAttachment() {
        val inv = makeInventory(listOf(realItem(hairBaseId, "Hair", assetType = 6), linkItem(hairBaseId, "Hair")))
        val scene = SceneStore()
        val selfLocalId = 100L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(localId = 101L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 2, attachItemId = hairBaseId),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = hairBaseId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )
        val current = TryOnOutfitSandbox.collectCurrentAttachments(
            inventory = inv,
            cofId = cofId,
            attachedItemIds = setOf(hairBaseId),
            wornAttachmentTracker = WornAttachmentTracker(),
            scene = scene,
            selfId = selfId,
        )
        assertEquals(setOf(hairBaseId), current.keys)
        assertEquals("Restore must use the confirmed permanent root, not the temporary copy's slot", 2, current[hairBaseId]?.pointId)
    }

    @Test
    fun computeDiffDetectsSameItemMovedAttachmentPointsAndDisplacements() {
        val movedItem = realItem(hairBaseId, "Versatile Prop", assetType = 6)
        val displacedItem = realItem(jacketId, "Right Hand Ring", assetType = 6)
        val inv = makeInventory(listOf(movedItem, displacedItem))
        val baselineTracker = WornAttachmentTracker().apply {
            recordFallback(hairBaseId, attachmentPt = 2) // Skull
            recordFallback(jacketId, attachmentPt = 6) // Right Hand
        }
        val baseline = TryOnOutfitSandbox.captureSnapshot(
            inventory = inv,
            cofId = cofId,
            baseOutfitFolderId = null,
            wornWearables = emptyMap(),
            attachedItemIds = setOf(hairBaseId, jacketId),
            wornAttachmentTracker = baselineTracker,
            scene = SceneStore(),
            selfId = selfId,
        )

        // Move Versatile Prop from Skull (2) to Left Hand (5) while keeping Right Hand Ring intact.
        val movedToEmptyTracker = WornAttachmentTracker().apply {
            recordFallback(hairBaseId, attachmentPt = 5)
            recordFallback(jacketId, attachmentPt = 6)
        }
        val movedToEmptyCurrent = TryOnOutfitSandbox.collectCurrentAttachments(
            inventory = inv,
            cofId = cofId,
            attachedItemIds = setOf(hairBaseId, jacketId),
            wornAttachmentTracker = movedToEmptyTracker,
            scene = SceneStore(),
            selfId = selfId,
        )
        val movedToEmptyDiff = TryOnOutfitSandbox.computeDiff(
            baseline = baseline,
            currentWearables = emptyMap(),
            currentAttachments = movedToEmptyCurrent,
        )
        assertTrue(movedToEmptyDiff.hasChanges)
        assertEquals(2, movedToEmptyDiff.attachmentDiffs.size)
        val addedEntry = movedToEmptyDiff.attachmentDiffs.first { it.kind == TryOnAttachmentDiffKind.ADDED }
        assertEquals(5, addedEntry.pointId)
        assertEquals(hairBaseId, addedEntry.addedItemId)
        val removedEntry = movedToEmptyDiff.attachmentDiffs.first { it.kind == TryOnAttachmentDiffKind.REMOVED }
        assertEquals(2, removedEntry.pointId)
        assertEquals(hairBaseId, removedEntry.displacedItemId)

        // Move Versatile Prop from Skull (2) onto Right Hand (6), displacing Right Hand Ring.
        val movedDisplacingTracker = WornAttachmentTracker().apply {
            recordFallback(hairBaseId, attachmentPt = 6)
        }
        val movedDisplacingCurrent = TryOnOutfitSandbox.collectCurrentAttachments(
            inventory = inv,
            cofId = cofId,
            attachedItemIds = setOf(hairBaseId),
            wornAttachmentTracker = movedDisplacingTracker,
            scene = SceneStore(),
            selfId = selfId,
        )
        val movedDisplacingDiff = TryOnOutfitSandbox.computeDiff(
            baseline = baseline,
            currentWearables = emptyMap(),
            currentAttachments = movedDisplacingCurrent,
        )
        assertEquals(2, movedDisplacingDiff.attachmentDiffs.size)
        val displacedEntry = movedDisplacingDiff.attachmentDiffs.first { it.kind == TryOnAttachmentDiffKind.DISPLACED }
        assertEquals(6, displacedEntry.pointId)
        assertEquals(hairBaseId, displacedEntry.addedItemId)
        assertEquals(jacketId, displacedEntry.displacedItemId)
        val vacatedEntry = movedDisplacingDiff.attachmentDiffs.first { it.kind == TryOnAttachmentDiffKind.REMOVED }
        assertEquals(2, vacatedEntry.pointId)
        assertEquals(hairBaseId, vacatedEntry.displacedItemId)
    }

    @Test
    fun computeDiffIgnoresUnknownZeroPointIdFallbacksWhenDetectingMoves() {
        val baseHairItem = realItem(hairBaseId, "Default Hair", assetType = 6)
        val inv = makeInventory(listOf(baseHairItem))
        val baselineWithKnownPoint = TryOnOutfitSandbox.captureSnapshot(
            inventory = inv,
            cofId = cofId,
            baseOutfitFolderId = null,
            wornWearables = emptyMap(),
            attachedItemIds = setOf(hairBaseId),
            wornAttachmentTracker = WornAttachmentTracker().apply { recordFallback(hairBaseId, attachmentPt = 2) },
            scene = SceneStore(),
            selfId = selfId,
        )
        val currentWithUnknownPoint = TryOnOutfitSandbox.collectCurrentAttachments(
            inventory = inv,
            cofId = cofId,
            attachedItemIds = setOf(hairBaseId),
            wornAttachmentTracker = WornAttachmentTracker(),
            scene = SceneStore(),
            selfId = selfId,
        )
        assertEquals(0, currentWithUnknownPoint[hairBaseId]?.pointId)

        val diffFromKnownToUnknown = TryOnOutfitSandbox.computeDiff(
            baseline = baselineWithKnownPoint,
            currentWearables = emptyMap(),
            currentAttachments = currentWithUnknownPoint,
        )
        assertFalse(diffFromKnownToUnknown.hasChanges)

        val baselineWithUnknownPoint = TryOnOutfitSandbox.captureSnapshot(
            inventory = inv,
            cofId = cofId,
            baseOutfitFolderId = null,
            wornWearables = emptyMap(),
            attachedItemIds = setOf(hairBaseId),
            wornAttachmentTracker = WornAttachmentTracker(),
            scene = SceneStore(),
            selfId = selfId,
        )
        val currentWithKnownPoint = TryOnOutfitSandbox.collectCurrentAttachments(
            inventory = inv,
            cofId = cofId,
            attachedItemIds = setOf(hairBaseId),
            wornAttachmentTracker = WornAttachmentTracker().apply { recordFallback(hairBaseId, attachmentPt = 2) },
            scene = SceneStore(),
            selfId = selfId,
        )
        val diffFromUnknownToKnown = TryOnOutfitSandbox.computeDiff(
            baseline = baselineWithUnknownPoint,
            currentWearables = emptyMap(),
            currentAttachments = currentWithKnownPoint,
        )
        assertFalse(diffFromUnknownToKnown.hasChanges)
    }

    @Test
    fun tryOnRevertResultAccountsForSkippedWearableIds() {
        val skippedId = UUID.randomUUID()
        val full = TryOnRevertResult(restoredWearableSlotCount = 2)
        assertTrue(full.isFullRevert)
        assertFalse(full.isPartialRevert)

        val partial = TryOnRevertResult(
            restoredWearableSlotCount = 1,
            skippedWearableIds = setOf(skippedId),
            wearableLimitMessage = "Cannot wear more than 60 wearables at once. Skipped 1 wearable.",
        )
        assertFalse(partial.isFullRevert)
        assertTrue(partial.isPartialRevert)

        val failed = partial.copy(
            failureReason = TryOnRevertFailureReason.COF_SYNC_FAILED,
            failureMessage = "Failed",
        )
        assertFalse(failed.isFullRevert)
        assertFalse(failed.isPartialRevert)
    }

    @Test
    fun tryOnWearableBudgeterPrioritizesFixedAndReducingBeforeNetIncreasing() {
        val fixedLayers = List(58) { idx ->
            WornWearable(WearableType.TATTOO, UUID.randomUUID(), UUID.randomUUID(), "Fixed Tattoo $idx")
        }
        val tryOnJacket = WornWearable(WearableType.JACKET, UUID.randomUUID(), UUID.randomUUID(), "Try-On Jacket")
        val tryOnShirt = WornWearable(WearableType.SHIRT, UUID.randomUUID(), UUID.randomUUID(), "Try-On Shirt")
        val baseShirt = WornWearable(WearableType.SHIRT, UUID.randomUUID(), UUID.randomUUID(), "Base Shirt")
        val baseAlpha1 = WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), "Base Alpha 1")
        val baseAlpha2 = WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), "Base Alpha 2")
        val baseShirtItem = realItem(baseShirt.itemId, "Base Shirt", assetType = 5, flags = WearableType.SHIRT.code)
        val baseAlpha1Item = realItem(baseAlpha1.itemId, "Base Alpha 1", assetType = 5, flags = WearableType.ALPHA.code)
        val baseAlpha2Item = realItem(baseAlpha2.itemId, "Base Alpha 2", assetType = 5, flags = WearableType.ALPHA.code)

        // Fixed = 58 -> remainingBudget = 2.
        // JACKET: cur=[tryOnJacket], base=[] (delta -1 -> uses 0 slots, frees tryOnJacket).
        // SHIRT: cur=[tryOnShirt], base=[baseShirt] (delta 0 -> uses 1 slot, remaining=1).
        // ALPHA: cur=[], base=[baseAlpha1, baseAlpha2] (delta +2 -> admits baseAlpha1, skips baseAlpha2).
        val budget = TryOnWearableBudgeter.budget(
            fixedWearables = mapOf(WearableType.TATTOO to fixedLayers),
            candidates = listOf(
                TryOnWearableSlotCandidate(
                    slot = WearableType.ALPHA,
                    currentLayers = emptyList(),
                    baselineLayers = listOf(baseAlpha1, baseAlpha2),
                    resolvedItemsById = mapOf(
                        baseAlpha1.itemId to baseAlpha1Item,
                        baseAlpha2.itemId to baseAlpha2Item,
                    ),
                ),
                TryOnWearableSlotCandidate(
                    slot = WearableType.JACKET,
                    currentLayers = listOf(tryOnJacket),
                    baselineLayers = emptyList(),
                    resolvedItemsById = emptyMap(),
                ),
                TryOnWearableSlotCandidate(
                    slot = WearableType.SHIRT,
                    currentLayers = listOf(tryOnShirt),
                    baselineLayers = listOf(baseShirt),
                    resolvedItemsById = mapOf(baseShirt.itemId to baseShirtItem),
                ),
            ),
            maxWearables = WearableType.MAX_WORN_WEARABLES,
        )

        assertTrue(budget.limitExceeded)
        assertEquals(WearableType.MAX_WORN_WEARABLES, WornWearablesStore.countWornWearables(budget.desiredWearables))
        assertEquals(listOf(baseShirt), budget.desiredWearables[WearableType.SHIRT])
        assertEquals(listOf(baseAlpha1), budget.desiredWearables[WearableType.ALPHA])
        assertNull(budget.desiredWearables[WearableType.JACKET])
        assertEquals(setOf(baseAlpha2.itemId), budget.skippedWearableIds)
        assertEquals(setOf(tryOnJacket.itemId, tryOnShirt.itemId), budget.removedTargetIds)
        assertEquals(setOf(baseShirt.itemId, baseAlpha1.itemId), budget.itemsToLink.map { it.id }.toSet())
    }
}
