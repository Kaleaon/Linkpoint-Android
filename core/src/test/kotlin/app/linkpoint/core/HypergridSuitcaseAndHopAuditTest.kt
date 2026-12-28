package app.linkpoint.core

import app.linkpoint.core.model.HypergridAuditIssue
import app.linkpoint.core.model.HypergridSuitcaseAudit
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.tools.ViewerUriAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class HypergridSuitcaseAndHopAuditTest {
    @Test
    fun `FT_SUITCASE is 100 and protected in InventoryFolder isProtectedDefault`() {
        assertEquals(100, ViewerSession.FT_SUITCASE)
        val rootId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val suitcase = InventoryFolder(
            id = suitcaseId,
            parentId = rootId,
            name = "My Suitcase",
            typeDefault = ViewerSession.FT_SUITCASE,
            version = 1,
        )
        assertTrue(suitcase.isProtectedDefault)
        assertTrue(suitcase.isSuitcase)

        val userFolder = InventoryFolder(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "Travel Outfits",
            typeDefault = -1,
            version = 1,
        )
        assertFalse(userFolder.isProtectedDefault)
        assertFalse(userFolder.isSuitcase)

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                suitcaseId to suitcase,
                userFolder.id to userFolder,
            ),
        )
        assertEquals(suitcaseId, inv.suitcaseFolderId())
        assertTrue(inv.isSystemProtectedFolder(suitcaseId))
        assertTrue(inv.isInSuitcase(suitcaseId))
        assertTrue(inv.isInSuitcase(userFolder.id))
        assertFalse(inv.isInSuitcase(rootId))
    }

    @Test
    fun `SlurlParser detects cross-grid hop destinations and ignores same-grid hosts`() {
        val action = SlurlParser.parseAction("hop://hg.osgrid.org:80/Wright%20Plaza/128/128/25")
        assertTrue(action is ViewerUriAction.Teleport)
        val dest = (action as ViewerUriAction.Teleport).destination
        assertEquals("Wright Plaza", dest.region)
        assertEquals("hg.osgrid.org:80", dest.gridHost)

        // Different grid host -> cross-grid
        assertTrue(
            SlurlParser.isCrossGridDestination(
                destination = dest,
                activeLoginUrl = "https://login.kitely.com:8002/",
            ),
        )

        // Same grid host -> not cross-grid
        assertFalse(
            SlurlParser.isCrossGridDestination(
                destination = dest,
                activeLoginUrl = "http://hg.osgrid.org:80/",
            ),
        )

        // Common subdomain alias (login.example.org vs grid.example.org) -> same grid
        val aliasDest = SlurlDestination(region = "Plaza", gridHost = "grid.example.org:8002")
        assertFalse(
            SlurlParser.isCrossGridDestination(
                destination = aliasDest,
                activeLoginUrl = "http://login.example.org:8002/",
            ),
        )

        // Local secondlife:// destination without gridHost -> not cross-grid
        val localDest = SlurlDestination(region = "Ahern", gridHost = null)
        assertFalse(
            SlurlParser.isCrossGridDestination(
                destination = localDest,
                activeLoginUrl = "http://login.osgrid.org/",
            ),
        )
    }

    @Test
    fun `HypergridSuitcaseAudit flags worn items outside Suitcase or missing PERM_EXPORT`() {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val suitcaseSubId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val compliantJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseSubId,
            name = "HG Travel Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val outsideButExportable = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Exportable Boots",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val insideNoExport = InventoryItem(
            id = UUID.randomUUID(),
            parentId = suitcaseId,
            name = "No-Export Hair",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY,
            baseMask = InventoryPermissions.PERM_COPY,
        )
        val outsideAndNoExport = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Locked HUD",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_MODIFY,
            baseMask = InventoryPermissions.PERM_MODIFY,
        )

        fun linkTo(target: InventoryItem) = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = target.name,
            assetType = ViewerSession.AT_LINK,
            invType = target.invType,
            description = "",
            assetId = target.id,
        )

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                suitcaseSubId to InventoryFolder(suitcaseSubId, suitcaseId, "HG Outfits", -1, 1),
                wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
            ),
            items = mapOf(
                suitcaseSubId to listOf(compliantJacket),
                suitcaseId to listOf(insideNoExport),
                wardrobeId to listOf(outsideButExportable, outsideAndNoExport),
                cofId to listOf(
                    linkTo(compliantJacket),
                    linkTo(outsideButExportable),
                    linkTo(insideNoExport),
                    linkTo(outsideAndNoExport),
                ),
            ),
        )

        val openSimAudit = HypergridSuitcaseAudit.auditCurrentOutfit(
            inventory = inv,
            targetGridHost = "hg.osgrid.org:80",
            gridPlatform = GridPlatform.OPENSIM,
        )
        assertTrue(openSimAudit.hasWarnings)
        assertEquals(4, openSimAudit.auditedItemCount)
        assertEquals(suitcaseId, openSimAudit.suitcaseFolderId)
        assertEquals(3, openSimAudit.findings.size)

        val byId = openSimAudit.findings.associateBy { it.resolvedItem.id }
        assertFalse(compliantJacket.id in byId)

        val bootsFinding = byId.getValue(outsideButExportable.id)
        assertEquals(setOf(HypergridAuditIssue.OUTSIDE_SUITCASE), bootsFinding.issues)
        assertTrue(bootsFinding.canCopyToSuitcase)

        val hairFinding = byId.getValue(insideNoExport.id)
        assertEquals(setOf(HypergridAuditIssue.MISSING_EXPORT_PERMISSION), hairFinding.issues)
        assertFalse(hairFinding.canCopyToSuitcase)

        val hudFinding = byId.getValue(outsideAndNoExport.id)
        assertEquals(
            setOf(HypergridAuditIssue.OUTSIDE_SUITCASE, HypergridAuditIssue.MISSING_EXPORT_PERMISSION),
            hudFinding.issues,
        )
        assertFalse(hudFinding.canCopyToSuitcase)

        assertEquals(1, openSimAudit.eligibleForSuitcaseCopy.size)
        assertEquals(outsideButExportable.id, openSimAudit.eligibleForSuitcaseCopy.single().resolvedItem.id)

        // Second Life grids must suppress Hypergrid Suitcase warnings completely
        val slAudit = HypergridSuitcaseAudit.auditCurrentOutfit(
            inventory = inv,
            targetGridHost = "hg.osgrid.org:80",
            gridPlatform = GridPlatform.SECOND_LIFE,
        )
        assertFalse(slAudit.hasWarnings)
        assertEquals(0, slAudit.auditedItemCount)
    }

    @Test
    fun `HypergridSuitcaseAudit classifies unresolved COF links as UNRESOLVED_LINK and non-copyable`() {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val suitcaseId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val wardrobeId = UUID.randomUUID()

        val unloadedTargetId = UUID.randomUUID()
        val unresolvedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = "Unloaded Travel Coat",
            assetType = ViewerSession.AT_LINK,
            invType = 18,
            description = "",
            assetId = unloadedTargetId,
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val directCofItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = "Direct COF Item",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val trashedItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = trashId,
            name = "Trashed Hat",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val trashedLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = trashedItem.name,
            assetType = ViewerSession.AT_LINK,
            invType = trashedItem.invType,
            description = "",
            assetId = trashedItem.id,
        )
        val copyableOutsideItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = wardrobeId,
            name = "Exportable Scarf",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
            baseMask = InventoryPermissions.PERM_COPY or ObjectPermissionsLogic.PERM_EXPORT,
        )
        val copyableLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = cofId,
            name = copyableOutsideItem.name,
            assetType = ViewerSession.AT_LINK,
            invType = copyableOutsideItem.invType,
            description = "",
            assetId = copyableOutsideItem.id,
        )

        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
                suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", ViewerSession.FT_SUITCASE, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                wardrobeId to InventoryFolder(wardrobeId, rootId, "Wardrobe", -1, 1),
            ),
            items = mapOf(
                trashId to listOf(trashedItem),
                wardrobeId to listOf(copyableOutsideItem),
                cofId to listOf(unresolvedLink, directCofItem, trashedLink, copyableLink),
            ),
        )

        val audit = HypergridSuitcaseAudit.auditCurrentOutfit(
            inventory = inv,
            targetGridHost = "hg.osgrid.org:80",
            gridPlatform = GridPlatform.OPENSIM,
        )

        assertEquals(4, audit.auditedItemCount)
        assertEquals(4, audit.findings.size)
        val byId = audit.findings.associateBy { it.resolvedItem.id }

        val unresolvedFinding = byId.getValue(unresolvedLink.id)
        assertEquals(setOf(HypergridAuditIssue.UNRESOLVED_LINK), unresolvedFinding.issues)
        assertFalse(unresolvedFinding.canCopyToSuitcase)

        val directCofFinding = byId.getValue(directCofItem.id)
        assertEquals(setOf(HypergridAuditIssue.UNRESOLVED_LINK), directCofFinding.issues)
        assertFalse(directCofFinding.canCopyToSuitcase)

        val trashedFinding = byId.getValue(trashedItem.id)
        assertEquals(setOf(HypergridAuditIssue.OUTSIDE_SUITCASE), trashedFinding.issues)
        assertFalse(trashedFinding.canCopyToSuitcase)

        val copyableFinding = byId.getValue(copyableOutsideItem.id)
        assertEquals(setOf(HypergridAuditIssue.OUTSIDE_SUITCASE), copyableFinding.issues)
        assertTrue(copyableFinding.canCopyToSuitcase)

        assertEquals(listOf(copyableOutsideItem.id), audit.eligibleForSuitcaseCopy.map { it.resolvedItem.id })
        assertEquals(2, audit.unresolvedLinks.size)
    }
}
