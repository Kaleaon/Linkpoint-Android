package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AttachmentUiControlsTest {
    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun resolveWornAttachmentLabelReturnsRealPointNameOrFallsBackToAttachment() {
        val scene = SceneStore()
        val chestItemId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val missingItemId = UUID.randomUUID()

        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                attachmentPoint = 1, // Chest
                attachItemId = chestItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT, // 32 -> HUD Top Right
                attachItemId = hudItemId,
            ),
        )

        val cofFolderId = UUID.randomUUID()
        val chestLink = InventoryItem(UUID.randomUUID(), cofFolderId, "Mesh Armor", 24, 6, "", chestItemId)
        val hudLink = InventoryItem(UUID.randomUUID(), cofFolderId, "AO HUD", 24, 6, "", hudItemId)
        val pendingLink = InventoryItem(UUID.randomUUID(), cofFolderId, "Loading Ring", 24, 6, "", missingItemId)

        assertEquals("Chest", resolveWornAttachmentLabel(chestLink, scene, "Attachment"))
        assertEquals("HUD Top Right", resolveWornAttachmentLabel(hudLink, scene, "Attachment"))
        assertEquals("Attachment", resolveWornAttachmentLabel(pendingLink, scene, "Attachment"))
    }

    @Test
    fun resolveWornAttachmentLabelFallsBackToTrackedPointIdWhenSceneObjectMissing() {
        val scene = SceneStore()
        val cofFolderId = UUID.randomUUID()
        val liveTargetId = UUID.randomUUID()
        val trackedTargetId = UUID.randomUUID()
        val trackedLinkId = UUID.randomUUID()
        val unknownTargetId = UUID.randomUUID()

        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                attachmentPoint = 5, // Left Hand (live scene wins over tracker)
                attachItemId = liveTargetId,
            ),
        )

        val liveItem = InventoryItem(UUID.randomUUID(), cofFolderId, "Live Sword", 24, 6, "", liveTargetId)
        val trackedByTarget = InventoryItem(UUID.randomUUID(), cofFolderId, "Pending Ring", 24, 6, "", trackedTargetId)
        val trackedByLink = InventoryItem(trackedLinkId, cofFolderId, "Pending Hat", 24, 6, "", UUID.randomUUID())
        val unknownItem = InventoryItem(UUID.randomUUID(), cofFolderId, "Unknown", 24, 6, "", unknownTargetId)

        val trackerLookup: (UUID) -> Int? = { id ->
            when (id) {
                liveTargetId -> 6

                // Right Hand (should be overridden by live scene Left Hand)
                trackedTargetId -> 41

                // Left Ring Finger
                trackedLinkId -> 2

                // Skull
                else -> null
            }
        }

        assertEquals("Left Hand", resolveWornAttachmentLabel(liveItem, scene, "Attachment", trackerLookup))
        assertEquals("Left Ring Finger", resolveWornAttachmentLabel(trackedByTarget, scene, "Attachment", trackerLookup))
        assertEquals("Skull", resolveWornAttachmentLabel(trackedByLink, scene, "Attachment", trackerLookup))
        assertEquals("Attachment", resolveWornAttachmentLabel(unknownItem, scene, "Attachment", trackerLookup))
    }

    @Test
    fun worldActionSheetAttachmentEligibilityHelpersDistinguishOwnedWorldObjectsAndWornAttachments() {
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val worldObj = SimObject(localId = 500L, fullId = UUID.randomUUID(), parentId = 0L, ownerId = selfId)
        val avatarObj = SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR)
        val wornRoot = SimObject(localId = 600L, fullId = UUID.randomUUID(), parentId = 10L, attachmentPoint = 1)
        val otherWornRoot = SimObject(localId = 601L, fullId = UUID.randomUUID(), parentId = 20L, attachmentPoint = 1)

        assertTrue(canAttachWorldObject(worldObj, attachRoot = null, ownerId = selfId, selfId = selfId))
        assertTrue(canAttachWorldObject(worldObj, attachRoot = null, ownerId = null, selfId = selfId))
        assertFalse(canAttachWorldObject(worldObj, attachRoot = null, ownerId = otherId, selfId = selfId))
        assertFalse(canAttachWorldObject(avatarObj, attachRoot = null, ownerId = selfId, selfId = selfId))
        assertFalse(canAttachWorldObject(wornRoot, attachRoot = wornRoot, ownerId = selfId, selfId = selfId))

        assertTrue(isLocalWornAttachment(wornRoot, selfAvatarLocalId = 10L))
        assertFalse(isLocalWornAttachment(otherWornRoot, selfAvatarLocalId = 10L))
        assertFalse(isLocalWornAttachment(null, selfAvatarLocalId = 10L))

        val wornChild = SimObject(localId = 602L, fullId = UUID.randomUUID(), parentId = wornRoot.localId)
        assertTrue(canPerformWorldObjectInventoryActions(worldObj, attachRoot = null))
        assertFalse(canPerformWorldObjectInventoryActions(avatarObj, attachRoot = null))
        assertFalse(canPerformWorldObjectInventoryActions(wornRoot, attachRoot = wornRoot))
        assertFalse(canPerformWorldObjectInventoryActions(wornChild, attachRoot = wornRoot))
        assertFalse(canPerformWorldObjectInventoryActions(otherWornRoot, attachRoot = otherWornRoot))
    }

    @Test
    fun uiScreensWireResolvedLabelsAddWearAndWorldAttachDetachActions() {
        val outfitsSrc = loadPackage("app", "app.linkpoint.viewer.ui") + "\n" + loadPackage("app", "app.linkpoint.viewer.ui") +
            loadPackage("viewer-host", "app.linkpoint.viewer.ui")
        val outfitDialogsSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val infoSrc = loadPackage("app", "app.linkpoint.viewer.ui") + loadPackage("app", "app.linkpoint.viewer.ui") + loadPackage("app", "app.linkpoint.viewer.ui")
        val pickerSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(outfitsSrc.contains("resolveWornAttachmentLabel("))
        assertTrue(outfitsSrc.contains("host.session.scene.selfAttachmentRevision.collectAsStateWithLifecycle()"))
        assertTrue(
            outfitsSrc.contains(
                "remember(\n            wornAttachments,\n            searchQuery,\n            attachmentFallbackLabel,\n            selfAttachmentRevision,\n            meObj,\n            sortWornByArc,\n            selfComplexity,\n            activeLocaleTags,\n        )",
            ),
        )
        assertTrue(outfitsSrc.contains("resolveTrackedPointId = host.session::resolveAttachmentPointId"))

        val pickerBlock = KotlinPackageSourceLookup.readDeclarationBlock(
            "app",
            "app.linkpoint.viewer.ui",
            "AttachmentPointPickerDialog",
        )
        val nonPickerUiSrc = pickerSrc.replace(pickerBlock, "")

        assertTrue(infoSrc.contains("inventory_sheet_attach_slot"))
        assertTrue(infoSrc.contains("inventory_sheet_add_attachment"))
        assertTrue(infoSrc.contains("inventory_sheet_wear_attachment"))
        assertTrue(infoSrc.contains("AttachmentPointPickerDialog("))
        assertFalse(nonPickerUiSrc.contains("attach_picker_mode_add"))
        assertFalse(nonPickerUiSrc.contains("attach_picker_mode_wear"))
        assertTrue(pickerBlock.contains("attach_picker_mode_add"))
        assertTrue(pickerBlock.contains("attach_picker_mode_replace"))
        assertTrue(infoSrc.contains("attachInventoryItemResult(item, attachmentPt = 0, add = true)"))
        assertTrue(infoSrc.contains("attachInventoryItemResult(item, attachmentPt = 0, add = false)"))
        assertTrue(infoSrc.contains("attachInventoryItemResult(pendingAttach, encodedPt)"))

        assertTrue(worldSrc.contains("world_action_attach"))
        assertTrue(worldSrc.contains("world_action_detach"))
        assertTrue(worldSrc.contains("session.attachWorldObjectResult(worldActionRoot.localId"))
        assertTrue(worldSrc.contains("session.detachWornObjectResult("))
        val detachChipIdx = worldSrc.indexOf("session.detachWornObjectResult(")
        val detachChipPrefix = worldSrc.substring(maxOf(0, detachChipIdx - 512), detachChipIdx)
        assertTrue(
            "world_action_detach chip must gate on isConnected && !isOutfitMutationBusy",
            detachChipPrefix.contains("enabled = isConnected && !isOutfitMutationBusy"),
        )
        val attachChipIdx = worldSrc.indexOf("session.attachWorldObjectResult(worldActionRoot.localId")
        val attachChipPrefix = worldSrc.substring(maxOf(0, attachChipIdx - 512), attachChipIdx)
        assertTrue(
            "world_action_attach chip must gate on isConnected && !isOutfitMutationBusy",
            attachChipPrefix.contains("enabled = isConnected && !isOutfitMutationBusy"),
        )
        val attachChipSuffix = worldSrc.substring(attachChipIdx, minOf(worldSrc.length, attachChipIdx + 512))
        assertTrue(
            "world_action_attach chip must format results via InventoryActionLogic.formatOutfitActionResult",
            attachChipSuffix.contains("InventoryActionLogic.formatOutfitActionResult("),
        )
        assertFalse(worldSrc.contains("world_action_attach_blocked_rlva"))
        assertFalse(worldSrc.contains("world_action_status_detach_blocked_rlva"))
        assertTrue(worldSrc.contains("canPerformWorldObjectInventoryActions(obj, attachRoot)"))
        assertTrue(worldSrc.contains("if (showWorldInventoryActions)"))
    }

    @Test
    fun worldActionSheetAttachAndDetachUseTypedOutfitActionResultAndBusyGating() {
        val sectionSrc = KotlinPackageSourceLookup.readAppSource(
            "app/src/main/kotlin/app/linkpoint/viewer/ui/WorldActionObjectBuildInventorySection.kt",
        )

        assertTrue(sectionSrc.contains("testTag(\"world_action_detach\")"))
        assertTrue(sectionSrc.contains("testTag(\"world_action_attach\")"))

        val detachIdx = sectionSrc.indexOf("session.detachWornObjectResult(")
        assertTrue("Expected session.detachWornObjectResult in WorldActionObjectBuildInventorySection.kt", detachIdx >= 0)
        val detachPrefix = sectionSrc.substring(maxOf(0, detachIdx - 512), detachIdx)
        assertTrue(
            "world_action_detach chip must gate on isConnected && !isOutfitMutationBusy",
            detachPrefix.contains("enabled = isConnected && !isOutfitMutationBusy"),
        )
        assertTrue(
            "world_action_detach chip must guard call with runConnectedSessionAction",
            detachPrefix.contains("runConnectedSessionAction("),
        )
        val detachSuffix = sectionSrc.substring(detachIdx, minOf(sectionSrc.length, detachIdx + 512))
        assertTrue(
            "world_action_detach must dismiss on success",
            detachSuffix.contains("onDismiss()"),
        )
        assertTrue(
            "world_action_detach must format failure via InventoryActionLogic.formatOutfitActionResult",
            detachSuffix.contains("InventoryActionLogic.formatOutfitActionResult("),
        )

        val attachIdx = sectionSrc.indexOf("session.attachWorldObjectResult(worldActionRoot.localId")
        assertTrue("Expected session.attachWorldObjectResult in WorldActionObjectBuildInventorySection.kt", attachIdx >= 0)
        val attachPrefix = sectionSrc.substring(maxOf(0, attachIdx - 512), attachIdx)
        assertTrue(
            "world_action_attach chip must gate on isConnected && !isOutfitMutationBusy",
            attachPrefix.contains("enabled = isConnected && !isOutfitMutationBusy"),
        )
        assertTrue(
            "world_action_attach chip must guard call with runConnectedSessionAction",
            attachPrefix.contains("runConnectedSessionAction("),
        )
        val attachSuffix = sectionSrc.substring(attachIdx, minOf(sectionSrc.length, attachIdx + 512))
        assertTrue(
            "world_action_attach must format result via InventoryActionLogic.formatOutfitActionResult",
            attachSuffix.contains("InventoryActionLogic.formatOutfitActionResult("),
        )
        assertTrue(
            "world_action_attach must keep world_action_attached_object success string",
            attachSuffix.contains("FeatureWorldToolsR.string.world_action_attached_object"),
        )

        assertFalse(sectionSrc.contains("session.detachSceneObject("))
        assertFalse(sectionSrc.contains("session.attachWorldObject("))
        assertFalse(sectionSrc.contains("world_action_attach_blocked_rlva"))
        assertFalse(sectionSrc.contains("world_action_status_detach_blocked_rlva"))
    }
}
