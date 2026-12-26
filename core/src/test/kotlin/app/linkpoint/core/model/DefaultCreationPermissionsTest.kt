package app.linkpoint.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultCreationPermissionsTest {

    @Test
    fun defaultPermissionsMatchFullPermNextOwnerAndNoSharing() {
        val defaults = DefaultCreationPermissions.DEFAULT
        for (category in CreationPermissionCategory.entries) {
            val perms = defaults.forCategory(category)
            assertTrue(perms.nextOwnerModify)
            assertTrue(perms.nextOwnerCopy)
            assertTrue(perms.nextOwnerTransfer)
            assertFalse(perms.shareWithGroup)
            assertFalse(perms.allowEveryoneCopy)
            assertEquals(0x0008E000L, perms.nextOwnerMask)
            assertEquals(581632, perms.nextOwnerMask.toInt())
            assertEquals(0L, perms.groupMask)
            assertEquals(0L, perms.everyoneMask)
            assertTrue(perms.needsPostRezPermissionsUpdate())
        }
    }

    @Test
    fun needsPostRezPermissionsUpdateMatchesSimulatorTransferOnlyBaseline() {
        val transferOnly = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = false,
            nextOwnerTransfer = true,
            shareWithGroup = false,
            allowEveryoneCopy = false,
        )
        assertEquals(CategoryDefaultPermissions.SIMULATOR_PRIM_DEFAULT_NEXT_OWNER_MASK, transferOnly.nextOwnerMask)
        assertFalse(transferOnly.needsPostRezPermissionsUpdate())

        // Enabling any extra next-owner bit (Modify or Copy) or switching to Copy-only requires post-rez update.
        assertTrue(CategoryDefaultPermissions.DEFAULT.needsPostRezPermissionsUpdate())
        assertTrue(transferOnly.withNextOwnerModify(true).needsPostRezPermissionsUpdate())
        assertTrue(transferOnly.withNextOwnerCopy(true).needsPostRezPermissionsUpdate())
        assertTrue(
            CategoryDefaultPermissions(
                nextOwnerModify = false,
                nextOwnerCopy = true,
                nextOwnerTransfer = false,
            ).needsPostRezPermissionsUpdate(),
        )

        // Enabling Group or Everyone sharing on a transfer-only prim also requires post-rez update.
        assertTrue(transferOnly.withShareWithGroup(true).needsPostRezPermissionsUpdate())
        assertTrue(transferOnly.withAllowEveryoneCopy(true).needsPostRezPermissionsUpdate())
    }

    @Test
    fun disablingCopyWhenTransferOffAutomaticallyReEnablesTransfer() {
        val copyOnly = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = true,
            nextOwnerTransfer = false,
        )
        val afterDisablingCopy = copyOnly.withNextOwnerCopy(false)
        assertFalse(afterDisablingCopy.nextOwnerCopy)
        assertTrue(afterDisablingCopy.nextOwnerTransfer)
        assertEquals(
            ObjectPermissionsLogic.PERM_MOVE or ObjectPermissionsLogic.PERM_TRANSFER,
            afterDisablingCopy.nextOwnerMask,
        )
    }

    @Test
    fun disablingTransferWhenCopyOffAutomaticallyReEnablesCopy() {
        val transferOnly = CategoryDefaultPermissions(
            nextOwnerModify = true,
            nextOwnerCopy = false,
            nextOwnerTransfer = true,
        )
        val afterDisablingTransfer = transferOnly.withNextOwnerTransfer(false)
        assertTrue(afterDisablingTransfer.nextOwnerCopy)
        assertFalse(afterDisablingTransfer.nextOwnerTransfer)
        assertTrue(afterDisablingTransfer.nextOwnerModify)
        assertEquals(
            ObjectPermissionsLogic.PERM_MOVE or
                ObjectPermissionsLogic.PERM_MODIFY or
                ObjectPermissionsLogic.PERM_COPY,
            afterDisablingTransfer.nextOwnerMask,
        )
    }

    @Test
    fun sanitizedFixesInvalidBothCopyAndTransferFalse() {
        val invalid = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = false,
            nextOwnerTransfer = false,
            shareWithGroup = true,
            allowEveryoneCopy = true,
        )
        val clean = invalid.sanitized()
        assertTrue(clean.nextOwnerCopy || clean.nextOwnerTransfer)
        assertTrue(clean.nextOwnerTransfer)
        assertEquals(ObjectPermissionsLogic.GROUP_SHARE_MASK, clean.groupMask)
        assertEquals(ObjectPermissionsLogic.PERM_COPY, clean.everyoneMask)
        assertTrue(clean.needsPostRezPermissionsUpdate())
    }

    @Test
    fun encodeDecodeRoundTripsAndSanitizesCorruptedStrings() {
        val custom = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = true,
            nextOwnerTransfer = false,
            shareWithGroup = true,
            allowEveryoneCopy = true,
        )
        val encoded = custom.encode()
        assertEquals("mCtGE", encoded)
        assertEquals(custom, CategoryDefaultPermissions.decode(encoded))

        // Corrupted "mctge" (neither Copy nor Transfer) must sanitize to keep Transfer enabled.
        val repaired = CategoryDefaultPermissions.decode("mctge")
        assertTrue(repaired.nextOwnerCopy || repaired.nextOwnerTransfer)
        assertFalse(repaired.nextOwnerModify)
        assertTrue(repaired.nextOwnerTransfer)

        // Blank or malformed strings fall back to DEFAULT.
        assertEquals(CategoryDefaultPermissions.DEFAULT, CategoryDefaultPermissions.decode(null))
        assertEquals(CategoryDefaultPermissions.DEFAULT, CategoryDefaultPermissions.decode(""))
        assertEquals(CategoryDefaultPermissions.DEFAULT, CategoryDefaultPermissions.decode("bad"))
    }

    @Test
    fun categoryRoutingCoversAssetCodesAndUploadTypes() {
        val config = DefaultCreationPermissions(
            objects = CategoryDefaultPermissions(nextOwnerModify = false, nextOwnerCopy = true, nextOwnerTransfer = false),
            uploads = CategoryDefaultPermissions(nextOwnerModify = true, nextOwnerCopy = false, nextOwnerTransfer = true),
            scripts = CategoryDefaultPermissions(nextOwnerModify = false, nextOwnerCopy = false, nextOwnerTransfer = true),
            notecards = CategoryDefaultPermissions(nextOwnerModify = true, nextOwnerCopy = true, nextOwnerTransfer = false),
            gestures = CategoryDefaultPermissions(shareWithGroup = true),
            wearables = CategoryDefaultPermissions(allowEveryoneCopy = true),
        )

        assertEquals(config.objects, config.forAssetTypeCode(6))
        assertEquals(config.notecards, config.forAssetTypeCode(7))
        assertEquals(config.scripts, config.forAssetTypeCode(10))
        assertEquals(config.gestures, config.forAssetTypeCode(21))
        assertEquals(config.wearables, config.forAssetTypeCode(5))
        assertEquals(config.wearables, config.forAssetTypeCode(13))
        assertEquals(config.uploads, config.forAssetTypeCode(0))

        assertEquals(config.uploads, config.forUploadAssetType("texture", "texture"))
        assertEquals(config.uploads, config.forUploadAssetType("mesh", "object"))
        assertEquals(config.notecards, config.forUploadAssetType("notecard", "notecard"))
        assertEquals(config.scripts, config.forUploadAssetType("lsltext", "script"))
        assertEquals(config.gestures, config.forUploadAssetType("gesture", "gesture"))
        assertEquals(config.wearables, config.forUploadAssetType("clothing", "wearable"))
    }
}
