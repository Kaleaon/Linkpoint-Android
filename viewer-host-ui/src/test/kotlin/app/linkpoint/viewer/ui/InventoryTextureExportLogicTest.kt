package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InventoryTextureExportLogicTest {

    private val folderId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val assetId = UUID.fromString("22222222-2222-2222-2222-222222222222")

    private fun textureItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID = folderId,
        name: String = "Oak Planks Diffuse",
        assetType: Int = InventoryActionLogic.ASSET_TEXTURE,
        assetId: UUID? = this.assetId,
        ownerMask: Long = InventoryPermissions.PERM_CMT,
        baseMask: Long = InventoryPermissions.PERM_CMT,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = 0,
        description = "",
        assetId = assetId,
        ownerMask = ownerMask,
        baseMask = baseMask,
    )

    private fun stateWith(vararg items: InventoryItem): InventoryState = InventoryState(
        items = items.groupBy { it.parentId },
    )

    @Test
    fun allowsRealFullPermTextureInLiveInventoryState() {
        val item = textureItem(
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_ALL,
        )
        val state = stateWith(item)
        assertTrue(InventoryTextureExportLogic.canSaveAs(state, item))
    }

    @Test
    fun rejectsEveryNonFullPermOwnerAndBaseMaskCombination() {
        val bits = listOf(
            InventoryPermissions.PERM_COPY,
            InventoryPermissions.PERM_MODIFY,
            InventoryPermissions.PERM_TRANSFER,
        )
        val allMasks = (0 until 8).map { combo ->
            var mask = 0L
            for (i in bits.indices) {
                if ((combo and (1 shl i)) != 0) mask = mask or bits[i]
            }
            mask
        }

        for (ownerMask in allMasks) {
            for (baseMask in allMasks) {
                val item = textureItem(ownerMask = ownerMask, baseMask = baseMask)
                val state = stateWith(item)
                val expected = (ownerMask and baseMask and InventoryPermissions.PERM_CMT) == InventoryPermissions.PERM_CMT
                assertEquals(
                    "ownerMask=0x${ownerMask.toString(16)} baseMask=0x${baseMask.toString(16)}",
                    expected,
                    InventoryTextureExportLogic.canSaveAs(state, item),
                )
            }
        }
    }

    @Test
    fun rejectsSyntheticEmbeddedNotecardItemEvenWithDefaultFullPermMasks() {
        val embedded = textureItem(
            parentId = Messages.NULL_UUID,
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
        )
        // Even if someone placed a NULL_UUID-parented item in the map, it must still be rejected.
        val state = stateWith(embedded)
        assertFalse(InventoryTextureExportLogic.canSaveAs(state, embedded))
    }

    @Test
    fun rejectsItemNotPresentInLiveInventoryState() {
        val forged = textureItem(
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
        )
        val emptyState = InventoryState()
        assertFalse(InventoryTextureExportLogic.canSaveAs(emptyState, forged))
    }

    @Test
    fun usesLiveInventoryStatePermissionsRatherThanStaleCallerSnapshot() {
        val id = UUID.randomUUID()
        val staleFullPerm = textureItem(
            id = id,
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
        )
        val liveNoTrans = textureItem(
            id = id,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
            baseMask = InventoryPermissions.PERM_ALL,
        )
        val state = stateWith(liveNoTrans)
        assertFalse(InventoryTextureExportLogic.canSaveAs(state, staleFullPerm))
    }

    @Test
    fun allowsInventoryLinkResolvingToFullPermTextureAndRejectsRestrictedOrBrokenLinks() {
        val fullTarget = textureItem(
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        val linkToFull = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Link to Full",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = fullTarget.id,
            ownerMask = 0L,
            baseMask = 0L,
        )

        val restrictedTarget = textureItem(
            ownerMask = InventoryPermissions.PERM_COPY,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        val linkToRestricted = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Link to Restricted",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = restrictedTarget.id,
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
        )

        val brokenLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Broken Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
        )

        val notecardTarget = textureItem(
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        val linkToNotecard = InventoryItem(
            id = UUID.randomUUID(),
            parentId = folderId,
            name = "Link to Notecard",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = notecardTarget.id,
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
        )

        val state = stateWith(
            fullTarget,
            linkToFull,
            restrictedTarget,
            linkToRestricted,
            brokenLink,
            notecardTarget,
            linkToNotecard,
        )

        assertTrue(InventoryTextureExportLogic.canSaveAs(state, linkToFull))
        assertFalse(InventoryTextureExportLogic.canSaveAs(state, linkToRestricted))
        assertFalse(InventoryTextureExportLogic.canSaveAs(state, brokenLink))
        assertFalse(InventoryTextureExportLogic.canSaveAs(state, linkToNotecard))
    }

    @Test
    fun rejectsNonTextureAndMissingOrNullAssetId() {
        val notecard = textureItem(assetType = InventoryActionLogic.ASSET_NOTECARD)
        val nullAsset = textureItem(assetId = null)
        val zeroAsset = textureItem(assetId = Messages.NULL_UUID)
        val state = stateWith(notecard, nullAsset, zeroAsset)

        assertFalse(InventoryTextureExportLogic.canSaveAs(state, notecard))
        assertFalse(InventoryTextureExportLogic.canSaveAs(state, nullAsset))
        assertFalse(InventoryTextureExportLogic.canSaveAs(state, zeroAsset))
    }

    @Test
    fun sanitizesSuggestedFileNameAndDeduplicatesKnownExtensions() {
        assertEquals(
            "Oak Planks Diffuse.png",
            InventoryTextureExportLogic.suggestedFileName("Oak Planks Diffuse", TextureExportFormat.PNG),
        )
        assertEquals(
            "Oak Planks Diffuse.tga",
            InventoryTextureExportLogic.suggestedFileName("Oak Planks Diffuse.png", TextureExportFormat.TGA),
        )
        assertEquals(
            "wood_bark_v2.png",
            InventoryTextureExportLogic.suggestedFileName("  wood/bark:v2?.TGA  ", TextureExportFormat.PNG),
        )
        assertEquals(
            "texture.tga",
            InventoryTextureExportLogic.suggestedFileName("///...***", TextureExportFormat.TGA),
        )
    }
}
