package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineBuildPositionBoundsTest {
    @Test
    fun numericRootPositionRemainsInsideRegionAndRecoversThroughHistory() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val original = state.createPrim(position = Vec3(100f, 100f, 25f))

        assertTrue(backend.editObjectTransform(original.localId, position = Vec3(-20f, 400f, 5000f)))
        val bounded = Vec3(0f, 256f, 4096f)
        assertEquals(bounded, state.scene.get(original.localId)!!.position)
        assertEquals(OfflineSceneEditKind.POSITION, state.undo()?.kind)
        assertEquals(original.position, state.scene.get(original.localId)!!.position)
        assertEquals(OfflineSceneEditKind.POSITION, state.redo()?.kind)
        assertEquals(bounded, state.scene.get(original.localId)!!.position)
    }

    @Test
    fun numericAndBatchChildPositionPreserveSignedLocalBoundsAndFiniteCoordinates() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val root = state.createPrim(position = Vec3(100f, 100f, 25f))
        val child = state.createPrim(position = Vec3(98f, 97f, 21f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)))
        assertEquals(Vec3(-2f, -3f, -4f), state.scene.get(child.localId)!!.position)

        assertTrue(backend.editObjectTransform(child.localId, position = Vec3(-120f, 90f, -80f)))
        assertEquals(Vec3(-54f, 54f, -54f), state.scene.get(child.localId)!!.position)

        val updates = listOf(
            BuildTransformUpdate(child.localId, position = Vec3(Float.NaN, -60f, Float.POSITIVE_INFINITY)),
            BuildTransformUpdate(root.localId, position = Vec3(Float.NEGATIVE_INFINITY, 300f, -5f)),
        )
        assertTrue(backend.editObjectTransformsBatch(updates))
        assertEquals(Vec3(-54f, -54f, -54f), state.scene.get(child.localId)!!.position)
        assertEquals(Vec3(100f, 256f, 0f), state.scene.get(root.localId)!!.position)
        assertEquals(OfflineSceneEditKind.ALIGN, state.undo()?.kind)
        assertEquals(Vec3(-54f, 54f, -54f), state.scene.get(child.localId)!!.position)
        assertEquals(root.position, state.scene.get(root.localId)!!.position)
    }
}
