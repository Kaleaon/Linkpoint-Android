package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.ParticlePreset
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class OfflineBuildStudioParticlesStateTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun classifyOfflineSceneChangeDetectsParticleTransitionsAsGeometry() {
        val base = SimObject(
            localId = 1L,
            fullId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
        )
        val withFire = base.copy(particles = ParticlePreset.FIRE.toParticleParams())
        val withSmoke = base.copy(particles = ParticlePreset.SMOKE.toParticleParams())

        assertEquals(
            OfflineBuildStudioState.SceneChangeKind.NONE,
            classifyOfflineSceneChange(mapOf(1L to base), mapOf(1L to base), emptyMap(), emptyMap()),
        )
        assertEquals(
            OfflineBuildStudioState.SceneChangeKind.GEOMETRY,
            classifyOfflineSceneChange(mapOf(1L to base), mapOf(1L to withFire), emptyMap(), emptyMap()),
        )
        assertEquals(
            OfflineBuildStudioState.SceneChangeKind.GEOMETRY,
            classifyOfflineSceneChange(mapOf(1L to withFire), mapOf(1L to withSmoke), emptyMap(), emptyMap()),
        )
        assertEquals(
            OfflineBuildStudioState.SceneChangeKind.GEOMETRY,
            classifyOfflineSceneChange(mapOf(1L to withFire), mapOf(1L to base), emptyMap(), emptyMap()),
        )
        assertEquals(
            OfflineBuildStudioState.SceneChangeKind.NONE,
            classifyOfflineSceneChange(mapOf(1L to withFire), mapOf(1L to withFire), emptyMap(), emptyMap()),
        )
    }

    @Test
    fun deployTaskScriptCommitsParticlesAndScriptAtomicallyWithSingleUndoStep() = runTest {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val initialGeometryVersion = state.sceneGeometryVersion
        val historyRevisionBeforeDeploy = state.historyRevision

        val fireParams = ParticlePreset.FIRE.toParticleParams()
        val scriptSource = "default { state_entry() { llParticleSystem([]); } }"
        val result = backend.deployTaskScript(
            localId = prim.localId,
            objectId = prim.fullId,
            name = "ParticleEmitter",
            source = scriptSource,
            particles = fireParams,
        )
        assertTrue("Expected atomic deployTaskScript to succeed: ${result.errorMessage}", result.success)
        assertEquals(
            "Deploy must record exactly one undo step",
            historyRevisionBeforeDeploy + 1,
            state.historyRevision,
        )
        assertTrue(
            "Deploying particles must bump sceneGeometryVersion",
            state.sceneGeometryVersion > initialGeometryVersion,
        )
        assertEquals(fireParams, state.scene.get(prim.localId)?.particles)
        val scripts = state.taskInventoryFor(prim.localId).filter { it.isScript }
        assertEquals(1, scripts.size)
        assertEquals("ParticleEmitter", scripts.single().name)
        assertEquals(scriptSource, backend.taskScriptSourceFor(scripts.single()))

        // Single Undo reverts both the particles and the deployed script.
        assertNotNull(state.undo())
        assertNull("Single Undo must revert committed particles", state.scene.get(prim.localId)?.particles)
        assertTrue("Single Undo must remove deployed script", state.taskInventoryFor(prim.localId).isEmpty())

        // Single Redo restores both the particles and the deployed script.
        assertNotNull(state.redo())
        assertEquals(fireParams, state.scene.get(prim.localId)?.particles)
        val restoredScripts = state.taskInventoryFor(prim.localId).filter { it.isScript }
        assertEquals(1, restoredScripts.size)
        assertEquals(scriptSource, backend.taskScriptSourceFor(restoredScripts.single()))
    }

    @Test
    fun deployTaskScriptOnLockedOrMissingPrimFailsCleanlyWithNoOrphanScript() = runTest {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        val info = state.inspectInfoFor(prim.localId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = prim.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = info.ownerMask and InventoryPermissions.PERM_MOVE.inv(),
                previousMask = info.ownerMask,
            ),
        )
        assertTrue(state.isPrimLocked(prim.localId))

        val historyRevisionBefore = state.historyRevision
        var errorMessage: String? = null
        val lockedResult = backend.deployTaskScript(
            localId = prim.localId,
            objectId = prim.fullId,
            name = "BlockedEmitter",
            source = "default { state_entry() {} }",
            particles = ParticlePreset.SPARKLES.toParticleParams(),
            onError = { errorMessage = it },
        )
        assertFalse(lockedResult.success)
        assertNotNull(errorMessage)
        assertEquals("Locked deploy must not push undo history", historyRevisionBefore, state.historyRevision)
        assertNull("Locked deploy must not mutate particles", state.scene.get(prim.localId)?.particles)
        assertTrue("Locked deploy must leave no orphan script", state.taskInventoryFor(prim.localId).isEmpty())

        val missingResult = backend.deployTaskScript(
            localId = 999_999L,
            objectId = UUID.randomUUID(),
            name = "MissingPrimScript",
            source = "default { state_entry() {} }",
            particles = ParticlePreset.FIRE.toParticleParams(),
        )
        assertFalse(missingResult.success)
        assertEquals(historyRevisionBefore, state.historyRevision)
    }
}
