package app.linkpoint.viewer.ui

import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineLinearArrayTest {
    @Test
    fun mixedSelectionRepeatsWholeLinksetsOnceAndUndoesAsOneEdit() {
        val state = OfflineBuildStudioState()
        val child = state.createPrim(OfflinePrimShapePreset.SPHERE, Vec3(12f, 10f, 10f))
        val root = state.createPrim(position = Vec3(10f, 10f, 10f))
        assertTrue(OfflineSceneBuildBackend(state).linkObjects(listOf(child.localId, root.localId)) {})
        val single = state.createPrim(position = Vec3(20f, 10f, 10f))
        state.selectAll()
        val original = state.selectedLocalIds
        val step = Vec3(-2f, 0.5f, 1f)
        assertEquals(6, state.arrayPartCount(2, step))
        assertTrue(state.createLinearArray(2, step))
        val copies = state.selectedLocalIds
        assertEquals(4, copies.size)
        assertEquals(9, state.primsSnapshot().map { it.fullId }.distinct().size)
        for (i in 1..2) {
            val roots = copies.map { state.scene.get(it)!! }
            assertTrue(roots.any { it.position == single.position + step * i.toFloat() })
            val linked = roots.single { it.position == root.position + step * i.toFloat() }
            val part = state.primsSnapshot().single { it.parentId == linked.localId }
            assertEquals(Vec3(2f, 0f, 0f), part.position)
            assertEquals(child.params, part.params)
        }
        assertNotNull(state.undo())
        assertEquals(original, state.selectedLocalIds)
        assertEquals(3, state.scene.size)
        assertNotNull(state.redo())
        assertEquals(copies, state.selectedLocalIds)
        assertEquals(9, state.scene.size)
    }

    @Test
    fun linearArrayCopiesLegacyMaterialsOverridesInspectInfoAndInventory() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child = state.createPrim(OfflinePrimShapePreset.SPHERE, Vec3(12f, 10f, 10f))
        val root = state.createPrim(position = Vec3(10f, 10f, 10f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})

        val override = MaterialOverride(metallicFactor = 0.75f)
        val legacyMaterial = LegacyMaterial(normMap = UUID.randomUUID(), specColorB = 0.5f)
        state.scene.setLocalFaceOverride(child.localId, 0, override)
        state.scene.setLocalLegacyMaterial(child.localId, 0, legacyMaterial)
        assertTrue(backend.renameObject(child.localId, name = "Array Child", description = "Part"))
        val itemId = UUID.randomUUID()
        state.setTaskInventoryInternal(
            child.localId,
            listOf(
                TaskInventoryItem(
                    itemId = itemId,
                    parentId = child.fullId!!,
                    assetId = UUID.randomUUID(),
                    name = "PartScript",
                    description = "Part script",
                    assetType = 10,
                    invType = 10,
                ),
            ),
        )

        state.selectPrim(root.localId)
        assertTrue(state.createLinearArray(1, Vec3(3f, 0f, 0f)))

        val clonedRootId = state.selectedLocalIds.single()
        val clonedChild = state.primsSnapshot().single { it.parentId == clonedRootId }
        assertEquals(override, state.scene.overridesFor(clonedChild.localId)?.get(0))
        assertEquals(legacyMaterial, state.scene.localLegacyMaterialsFor(clonedChild.localId)?.get(0))
        assertEquals("Array Child", state.inspectInfoFor(clonedChild.localId)?.name)
        val clonedInv = state.taskInventoryFor(clonedChild.localId)
        assertEquals(1, clonedInv.size)
        assertEquals("PartScript", clonedInv[0].name)
        assertTrue(clonedInv[0].itemId != itemId)
        assertEquals(clonedChild.fullId, clonedInv[0].parentId)

        assertNotNull(state.undo())
        assertEquals(2, state.scene.size)
        assertNotNull(state.redo())
        assertEquals(legacyMaterial, state.scene.localLegacyMaterialsFor(clonedChild.localId)?.get(0))
    }

    @Test
    fun invalidOrOversizedArraysNeverPartiallyCommit() {
        val state = OfflineBuildStudioState()
        val step = Vec3(1f, 0f, 0f)
        assertFalse(state.createLinearArray(1, step))
        val prim = state.createPrim(position = Vec3(255f, 20f, 20f))
        assertFalse(state.createLinearArray(2, step))
        assertFalse(state.createLinearArray(0, step))
        assertFalse(state.createLinearArray(1, Vec3.ZERO))
        assertFalse(state.createLinearArray(1, Vec3(Float.NaN, 0f, 0f)))
        assertEquals(listOf(prim.localId), state.selectedLocalIds)
        assertEquals(1, state.scene.size)
        assertTrue(state.createLinearArray(1, step))
        repeat(7) { val _ = state.createPrim() }
        state.selectAll()
        assertFalse(state.createLinearArray(64, Vec3(0f, 0f, 1f)))
        assertEquals(9, state.scene.size)
    }
}
