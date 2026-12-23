package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableLayerOrderCodec
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.SceneStore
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
}
