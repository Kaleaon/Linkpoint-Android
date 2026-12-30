package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.ProceduralArrayConfig
import app.linkpoint.core.scene.ProceduralArrayMode
import app.linkpoint.core.scene.ProceduralArraySolver
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProceduralArrayBackendTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun offlineAtomicCreationAutoLinksAndRevertsInSingleUndo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val initialCount = state.scene.size

        val solution = ProceduralArraySolver.solve(
            origin = Vec3(0f, 0f, 1f),
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.ARCH,
                count = 7,
                radius = 4f,
                arcAngleDeg = 180f,
                faceCenter = true,
            ),
        )
        val progressSteps = mutableListOf<ProceduralArrayCreateProgress>()
        val result = runBlocking {
            backend.createProceduralArray(
                request = ProceduralArrayCreateRequest(
                    mode = ProceduralArrayMode.ARCH,
                    instances = solution.instances,
                    sourceLocalId = null,
                    preset = PrimPreset.BOX,
                    autoLink = true,
                ),
                onProgress = { progressSteps += it },
            )
        }

        assertTrue(result.succeeded)
        assertTrue(result.linked)
        assertEquals(7, result.createdLocalIds.size)
        assertEquals(initialCount + 7, state.scene.size)
        assertTrue(progressSteps.any { it.phase == ProceduralArrayCreatePhase.COMPLETED })

        // Verify root-first linking: root has parentId == 0, all children have parentId == rootId
        val rootId = result.createdLocalIds.first()
        val rootObj = state.scene.get(rootId)
        assertNotNull(rootObj)
        assertEquals(0L, rootObj!!.parentId)
        for (childId in result.createdLocalIds.drop(1)) {
            val child = state.scene.get(childId)
            assertNotNull(child)
            assertEquals(rootId, child!!.parentId)
        }

        // One Undo tap reverts all 7 generated prims atomically
        assertTrue(state.canUndo)
        assertNotNull(state.undo())
        assertEquals(initialCount, state.scene.size)

        // One Redo tap restores all 7 generated prims
        assertTrue(state.canRedo)
        assertNotNull(state.redo())
        assertEquals(initialCount + 7, state.scene.size)
    }

    @Test
    fun offlineCreationClonesSourcePrimAppearanceAndLeavesWideSpanUnlinked() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        backend.rezPrim(PrimPreset.BOX)
        val source = state.scene.snapshot().first()
        val tintedAppearance = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(0.2f, 0.8f, 0.9f, 1f),
            repeatU = 2f,
            repeatV = 2f,
            glow = 0.25f,
        )
        state.scene.putObject(
            source.copy(
                textures = TextureEntry(default = tintedAppearance, faces = emptyMap()),
            ),
        )

        val wideSolution = ProceduralArraySolver.solve(
            origin = Vec3(0f, 0f, 1f),
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.RADIAL,
                count = 4,
                radius = 40f, // diameter 80m > 54m link limit
                arcAngleDeg = 360f,
            ),
        )
        val result = runBlocking {
            backend.createProceduralArray(
                request = ProceduralArrayCreateRequest(
                    mode = ProceduralArrayMode.RADIAL,
                    instances = wideSolution.instances,
                    sourceLocalId = source.localId,
                    preset = PrimPreset.BOX,
                    autoLink = true,
                ),
            )
        }

        assertTrue(result.succeeded)
        assertFalse(result.linked)
        assertEquals(4, result.createdLocalIds.size)
        for (id in result.createdLocalIds) {
            val prim = state.scene.get(id)!!
            assertEquals(0L, prim.parentId)
            assertEquals(0.25f, prim.textures?.default?.glow ?: 0f, 1e-4f)
        }
    }

    @Test
    fun offlineCreationRejectsEmptyInstancesCleanly() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val initialCount = state.scene.size

        var errorSeen: String? = null
        val result = runBlocking {
            backend.createProceduralArray(
                request = ProceduralArrayCreateRequest(
                    mode = ProceduralArrayMode.LINEAR,
                    instances = emptyList(),
                    preset = PrimPreset.BOX,
                ),
                onError = { errorSeen = it },
            )
        }

        assertFalse(result.succeeded)
        assertEquals(initialCount, state.scene.size)
        assertTrue(result.errorMessage != null || errorSeen != null)
    }
}
