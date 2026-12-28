package app.linkpoint.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BoxPreflightAuditorTest {

    private val ownerId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherCreatorId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val boxId = UUID.fromString("33333333-3333-4333-8333-333333333333")

    private fun boxInfo(
        name: String = "Summer Dress Delivery Box",
        ownerMask: Long = ObjectPermissionsLogic.PERM_ALL,
        owner: UUID? = ownerId,
    ): ObjectInspectInfo = ObjectInspectInfo(
        objectId = boxId,
        name = name,
        ownerId = owner,
        ownerMask = ownerMask,
    )

    private fun taskItem(
        name: String,
        assetType: Int = 5,
        ownerMask: Long = ObjectPermissionsLogic.PERM_ALL,
        nextOwnerMask: Long = ObjectPermissionsLogic.PERM_COPY,
        itemOwnerId: UUID? = ownerId,
    ): TaskInventoryItem = TaskInventoryItem(
        itemId = UUID.randomUUID(),
        parentId = boxId,
        assetId = UUID.randomUUID(),
        name = name,
        description = "",
        assetType = assetType,
        invType = assetType,
        ownerMask = ownerMask,
        nextOwnerMask = nextOwnerMask,
        ownerId = itemOwnerId,
        baseMask = ObjectPermissionsLogic.PERM_ALL,
        creatorId = otherCreatorId,
    )

    @Test
    fun cleanBoxWithCopyNoTransferPresetHasNoLeaksMismatchesOrPackagingWarnings() {
        val items = listOf(
            taskItem("Unpacker.lsl", assetType = 10, nextOwnerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MOVE),
            taskItem("Store Landmark", assetType = 3, nextOwnerMask = ObjectPermissionsLogic.PERM_COPY),
            taskItem("Read Me", assetType = 7, nextOwnerMask = ObjectPermissionsLogic.PERM_COPY),
            taskItem("Summer Dress", assetType = 5, nextOwnerMask = ObjectPermissionsLogic.PERM_COPY),
        )

        val report = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(),
            items = items,
            preset = BoxPermissionPreset.COPY_NO_TRANSFER,
            agentId = ownerId,
        )

        assertTrue(report.isClean)
        assertFalse(report.hasCriticalLeak)
        assertEquals(0, report.leakCount)
        assertEquals(0, report.mismatchCount)
        assertTrue(report.packagingWarnings.isEmpty())
        assertTrue(report.fixableItems.isEmpty())
        assertTrue(report.itemResults.all { it.severity == BoxItemAuditSeverity.OK && it.matchesPreset })
    }

    @Test
    fun copyTransferLeakFlaggedForNonFullPermPresetsAndAllowedForFullPerm() {
        val fullPermScript = taskItem(
            name = "Unpacker.lsl",
            assetType = 10,
            nextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        )
        val nonFullPermPresets = listOf(
            BoxPermissionPreset.COPY_NO_TRANSFER,
            BoxPermissionPreset.MOD_COPY_NO_TRANSFER,
            BoxPermissionPreset.NO_COPY_TRANSFER,
            BoxPermissionPreset.MOD_NO_COPY_TRANSFER,
        )

        for (preset in nonFullPermPresets) {
            val report = BoxPreflightAuditor.audit(
                inspectInfo = boxInfo(),
                items = listOf(fullPermScript),
                preset = preset,
                agentId = ownerId,
            )
            assertTrue("Preset $preset must flag Copy+Transfer leak", report.hasCriticalLeak)
            assertEquals(1, report.leakCount)
            assertEquals(1, report.mismatchCount)
            val result = report.itemResults.single()
            assertTrue(result.hasCopyTransferLeak)
            assertEquals(BoxItemAuditSeverity.CRITICAL, result.severity)
            assertTrue(result.isFixable)
            assertEquals(
                preset.targetNextOwnerMask,
                result.sanitizedFixMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
            )
        }

        val fullPermReport = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(),
            items = listOf(fullPermScript),
            preset = BoxPermissionPreset.FULL_PERM,
            agentId = ownerId,
        )
        assertFalse(fullPermReport.hasCriticalLeak)
        assertEquals(0, fullPermReport.leakCount)
        assertEquals(0, fullPermReport.mismatchCount)
        assertEquals(BoxItemAuditSeverity.OK, fullPermReport.itemResults.single().severity)
    }

    @Test
    fun presetMismatchWithoutLeakIsWarningAndComputesSanitizedFixMask() {
        val copyOnlyDress = taskItem(
            name = "Dress",
            assetType = 5,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            nextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
        )

        val report = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(),
            items = listOf(copyOnlyDress),
            preset = BoxPermissionPreset.MOD_COPY_NO_TRANSFER,
            agentId = ownerId,
        )

        assertFalse(report.hasCriticalLeak)
        assertEquals(0, report.leakCount)
        assertEquals(1, report.mismatchCount)
        val result = report.itemResults.single()
        assertFalse(result.matchesPreset)
        assertFalse(result.hasCopyTransferLeak)
        assertEquals(BoxItemAuditSeverity.WARNING, result.severity)
        assertTrue(result.isFixable)
        assertEquals(
            ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            result.sanitizedFixMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        )
    }

    @Test
    fun packagingReadinessFlagsDefaultNameBlankNameAndMissingAssets() {
        val defaultNameReport = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(name = "Object"),
            items = emptyList(),
            preset = BoxPermissionPreset.COPY_NO_TRANSFER,
            agentId = ownerId,
        )
        assertEquals(
            listOf(
                BoxPackagingWarning.DEFAULT_OR_BLANK_NAME,
                BoxPackagingWarning.MISSING_UNPACKER_SCRIPT,
                BoxPackagingWarning.MISSING_LANDMARK,
                BoxPackagingWarning.MISSING_NOTECARD,
            ),
            defaultNameReport.packagingWarnings,
        )

        val blankNameReport = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(name = "   "),
            items = listOf(taskItem("Unpacker", assetType = 10)),
            preset = BoxPermissionPreset.COPY_NO_TRANSFER,
            agentId = ownerId,
        )
        assertEquals(
            listOf(
                BoxPackagingWarning.DEFAULT_OR_BLANK_NAME,
                BoxPackagingWarning.MISSING_LANDMARK,
                BoxPackagingWarning.MISSING_NOTECARD,
            ),
            blankNameReport.packagingWarnings,
        )
    }

    @Test
    fun noModifyItemOrNoModifyBoxDisablesFixabilityWhileReportingActualBits() {
        val noModItem = taskItem(
            name = "ThirdPartyScript.lsl",
            assetType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_TRANSFER,
            nextOwnerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_TRANSFER,
            itemOwnerId = ownerId,
        )

        val report = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(),
            items = listOf(noModItem),
            preset = BoxPermissionPreset.COPY_NO_TRANSFER,
            agentId = ownerId,
        )

        val result = report.itemResults.single()
        assertFalse(result.nextOwnerModify)
        assertTrue(result.nextOwnerCopy)
        assertTrue(result.nextOwnerTransfer)
        assertTrue(result.hasCopyTransferLeak)
        assertFalse(result.canModifyItem)
        assertFalse(result.isFixable)
        assertTrue(report.fixableItems.isEmpty())

        val noModBoxReport = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(ownerMask = ObjectPermissionsLogic.PERM_COPY, owner = otherCreatorId),
            items = listOf(
                taskItem(
                    name = "ModifiableItem",
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    nextOwnerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_TRANSFER,
                ),
            ),
            preset = BoxPermissionPreset.COPY_NO_TRANSFER,
            agentId = ownerId,
        )
        assertFalse(noModBoxReport.itemResults.single().canModifyItem)
        assertFalse(noModBoxReport.itemResults.single().isFixable)
    }

    @Test
    fun sanitizeNextOwnerMaskPreventsImpossiblePresetFixesFromMarkingItemFixable() {
        // Owner has Modify + Copy only (no Transfer); asking for No-Copy / Transfer
        // sanitizes back to Copy because owner cannot grant Transfer.
        val copyOnlyOwnedItem = taskItem(
            name = "NoTransTexture",
            assetType = 0,
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            nextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
        )

        val report = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(),
            items = listOf(copyOnlyOwnedItem),
            preset = BoxPermissionPreset.NO_COPY_TRANSFER,
            agentId = ownerId,
        )

        val result = report.itemResults.single()
        assertFalse(result.matchesPreset)
        assertTrue(result.canModifyItem)
        assertEquals(
            ObjectPermissionsLogic.PERM_COPY,
            result.sanitizedFixMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        )
        assertFalse(result.isFixable)
    }

    @Test
    fun impossiblePresetNeverOffersPartialChangeAndUnknownOwnerCannotFix() {
        val copyAndModify = taskItem(
            name = "No transfer item",
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
            nextOwnerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        val report = BoxPreflightAuditor.audit(
            inspectInfo = boxInfo(),
            items = listOf(copyAndModify, copyAndModify.copy(itemId = UUID.randomUUID(), ownerId = null)),
            preset = BoxPermissionPreset.NO_COPY_TRANSFER,
            agentId = ownerId,
        )
        assertFalse(report.itemResults.first().matchesPreset)
        assertFalse(report.itemResults.first().isFixable)
        assertEquals(copyAndModify.nextOwnerMask, report.itemResults.first().sanitizedFixMask)
        assertFalse(report.itemResults.last().canModifyItem)
        assertTrue(report.fixableItems.isEmpty())
    }
}
