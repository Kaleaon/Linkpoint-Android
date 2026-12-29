package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.PrimParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

class PrimforgeProjectTaskTextPersistenceTest {

    @Test
    fun pfsRoundTripPreservesStagedScriptAndNotecardTextPayloads() {
        val primFullId = UUID.randomUUID()
        val scriptAssetId = UUID.randomUUID()
        val notecardAssetId = UUID.randomUUID()
        val emptyNotecardAssetId = UUID.randomUUID()

        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = primFullId,
            assetId = scriptAssetId,
            name = "Greeter",
            description = "Staged offline script",
            assetType = 10,
            invType = 10,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
            baseMask = InventoryPermissions.PERM_ALL,
        )
        val notecardItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = primFullId,
            assetId = notecardAssetId,
            name = "Build Notes",
            description = "Staged offline notecard",
            assetType = 7,
            invType = 7,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
            baseMask = InventoryPermissions.PERM_ALL,
        )
        val emptyNotecardItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = primFullId,
            assetId = emptyNotecardAssetId,
            name = "Empty Note",
            description = "Staged offline notecard",
            assetType = 7,
            invType = 7,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
            baseMask = InventoryPermissions.PERM_ALL,
        )

        val prim = LocalScenePrim(
            localId = 1001L,
            fullId = primFullId,
            name = "Scripted Box",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            params = PrimParams(),
            taskInventory = listOf(scriptItem, notecardItem, emptyNotecardItem),
        )

        val scriptSource = "default\n{\n    state_entry()\n    {\n        llSay(0, \"Bonjour — 世界!\");\n    }\n}\n"
        val notecardBody = "Line 1: Roof truss spacing 2.5m\nLine 2: Accent — café"

        val taskTextAssets = PrimforgeProjectCodec.collectTaskInventoryTextAssets(
            prims = listOf(prim),
            taskAssetTexts = mapOf(
                scriptAssetId to scriptSource,
                notecardAssetId to notecardBody,
                emptyNotecardAssetId to "",
            ),
        )

        assertEquals(PfsAssetKind.SCRIPT, taskTextAssets[scriptAssetId]?.kind)
        assertEquals("lsl", taskTextAssets[scriptAssetId]?.extension)
        assertEquals(PfsAssetKind.NOTECARD, taskTextAssets[notecardAssetId]?.kind)
        assertEquals("txt", taskTextAssets[notecardAssetId]?.extension)
        assertEquals(PfsAssetKind.NOTECARD, taskTextAssets[emptyNotecardAssetId]?.kind)

        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "Contents RoundTrip"),
            regionName = "Contents RoundTrip",
            prims = listOf(prim),
            assets = taskTextAssets,
        )

        val out = ByteArrayOutputStream()
        val exportResult = PrimforgeProjectCodec.write(project, out)
        assertEquals(3, exportResult.assetCount)

        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))
        val restoredTexts = PrimforgeProjectCodec.extractTaskInventoryAssetTexts(imported.project)

        assertEquals(scriptSource, restoredTexts[scriptAssetId])
        assertEquals(notecardBody, restoredTexts[notecardAssetId])
        assertEquals("", restoredTexts[emptyNotecardAssetId])
        assertEquals(PfsAssetKind.SCRIPT, imported.project.assets[scriptAssetId]?.kind)
        assertEquals(PfsAssetKind.NOTECARD, imported.project.assets[notecardAssetId]?.kind)
    }

    @Test
    fun oarExportIncludesStagedScriptAndNotecardAssets() {
        val primFullId = UUID.randomUUID()
        val scriptAssetId = UUID.randomUUID()
        val notecardAssetId = UUID.randomUUID()
        val prim = LocalScenePrim(
            localId = 1001L,
            fullId = primFullId,
            name = "OAR Prim",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            params = PrimParams(),
            taskInventory = listOf(
                TaskInventoryItem(
                    itemId = UUID.randomUUID(),
                    parentId = primFullId,
                    assetId = scriptAssetId,
                    name = "Script",
                    description = "",
                    assetType = LocalGridOarCodec.ASSET_TYPE_LSL,
                    invType = 10,
                ),
                TaskInventoryItem(
                    itemId = UUID.randomUUID(),
                    parentId = primFullId,
                    assetId = notecardAssetId,
                    name = "Note",
                    description = "",
                    assetType = LocalGridOarCodec.ASSET_TYPE_NOTECARD,
                    invType = 7,
                ),
            ),
        )

        val refs = LocalGridOarCodec.collectReferencedAssetTypes(listOf(prim))
        assertEquals(LocalGridOarCodec.ASSET_TYPE_LSL, refs[scriptAssetId])
        assertEquals(LocalGridOarCodec.ASSET_TYPE_NOTECARD, refs[notecardAssetId])

        val scriptBytes = "default { state_entry() {} }".toByteArray(Charsets.UTF_8)
        val noteBytes = "OAR notecard body".toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        val exported = LocalGridOarCodec.exportOar(
            regionName = "OAR Test",
            prims = listOf(prim),
            output = out,
            assets = mapOf(
                scriptAssetId to OarArchiveAsset(
                    assetId = scriptAssetId,
                    assetType = LocalGridOarCodec.ASSET_TYPE_LSL,
                    extension = LocalGridOarCodec.assetFileSuffixForType(LocalGridOarCodec.ASSET_TYPE_LSL),
                    path = "assets/${scriptAssetId}_${LocalGridOarCodec.assetFileSuffixForType(LocalGridOarCodec.ASSET_TYPE_LSL)}",
                    data = scriptBytes,
                ),
                notecardAssetId to OarArchiveAsset(
                    assetId = notecardAssetId,
                    assetType = LocalGridOarCodec.ASSET_TYPE_NOTECARD,
                    extension = LocalGridOarCodec.assetFileSuffixForType(LocalGridOarCodec.ASSET_TYPE_NOTECARD),
                    path = "assets/${notecardAssetId}_${LocalGridOarCodec.assetFileSuffixForType(LocalGridOarCodec.ASSET_TYPE_NOTECARD)}",
                    data = noteBytes,
                ),
            ),
        )
        assertEquals(2, exported.assetCount)

        val imported = LocalGridOarCodec.importOar(ByteArrayInputStream(out.toByteArray()))
        assertTrue(imported.assets.containsKey(scriptAssetId))
        assertTrue(imported.assets.containsKey(notecardAssetId))
        assertEquals("default { state_entry() {} }", String(imported.assets.getValue(scriptAssetId).data, Charsets.UTF_8))
        assertEquals("OAR notecard body", String(imported.assets.getValue(notecardAssetId).data, Charsets.UTF_8))
    }
}
