package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.ParticlePreset
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.shared.TextureColorSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class OfflineBuildStudioParticlesTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun studioProfileExcludesParticleShadersAtStartupAndLazyLoaderLoadsAndCleansUpOnFailure() {
        val studioStartup = selectCoreStartupMaterialNamesForProfile(
            deviceTier = DeviceTier.STANDARD,
            loadProfile = MaterialLoadProfile.STUDIO,
        )
        assertFalse("STUDIO startup must not eagerly load particle shader", "particle" in studioStartup)
        assertFalse("STUDIO startup must not eagerly load particle_add", "particle_add" in studioStartup)
        assertFalse("STUDIO startup must not eagerly load particle_multiply", "particle_multiply" in studioStartup)
        assertFalse("STUDIO startup must not eagerly load particle_screen", "particle_screen" in studioStartup)
        assertFalse("STUDIO startup must not eagerly load terrain", Materials.MATERIAL_TERRAIN in studioStartup)
        assertFalse("STUDIO startup must not eagerly load sky", "sky" in studioStartup)
        assertFalse("STUDIO startup must not eagerly load water", "water" in studioStartup)

        val loadedNames = mutableListOf<String>()
        val loaded = loadParticleCoreMaterialsGuarded(
            loadMaterial = { name ->
                val _ = loadedNames.add(name)
                "mat:$name"
            },
            destroyMaterial = { error("Unexpected cleanup on success: $it") },
        )
        assertNotNull(loaded)
        val nonNullLoaded = loaded!!
        assertEquals(PARTICLE_CORE_MATERIAL_NAMES, loadedNames)
        assertEquals("mat:particle", nonNullLoaded.particle)
        assertEquals("mat:particle_add", nonNullLoaded.particleAdd)
        assertEquals("mat:particle_multiply", nonNullLoaded.particleMultiply)
        assertEquals("mat:particle_screen", nonNullLoaded.particleScreen)
        assertEquals(4, nonNullLoaded.all().size)

        val destroyedOnFailure = mutableListOf<String>()
        val failedLoad = loadParticleCoreMaterialsGuarded(
            loadMaterial = { name ->
                if (name == "particle_multiply") {
                    throw IllegalStateException("Simulated particle shader load failure")
                }
                "mat:$name"
            },
            destroyMaterial = { mat ->
                val _ = destroyedOnFailure.add(mat)
            },
        )
        assertNull("Expected guarded loader to return null on failure", failedLoad)
        assertEquals(
            "Partially loaded particle shaders must be destroyed in reverse order on failure",
            listOf("mat:particle_add", "mat:particle"),
            destroyedOnFailure,
        )
    }

    @Test
    fun framePacerRunsContinuouslyOnlyWhileContinuousAnimationIsActiveAndRespectsPause() {
        var scheduleCalls = 0
        var cancelCalls = 0
        val pacer = BuildStudioFramePacer(
            capTo30Fps = false,
            scheduleFrame = { scheduleCalls++ },
            cancelFrame = { cancelCalls++ },
        )

        // Initial dirty frame renders once and does not schedule extra frames when idle.
        pacer.requestFrameIfDirty(started = true, destroyed = false)
        assertEquals(1, scheduleCalls)
        val renderedInitial = pacer.onDoFrame(
            frameTimeNanos = 100_000_000L,
            started = true,
            destroyed = false,
            hasSurface = true,
            renderFrame = { true },
        )
        assertTrue(renderedInitial)
        assertEquals("Idle scene must not schedule extra frames", 1, scheduleCalls)
        assertFalse(pacer.isFrameDirty)
        assertFalse(pacer.continuousAnimationActive)

        // Enabling continuous animation schedules a frame and keeps scheduling on each doFrame.
        pacer.setContinuousAnimation(active = true, started = true, destroyed = false)
        assertTrue(pacer.continuousAnimationActive)
        assertEquals(2, scheduleCalls)

        val renderedAnim1 = pacer.onDoFrame(
            frameTimeNanos = 116_666_667L,
            started = true,
            destroyed = false,
            hasSurface = true,
            renderFrame = { true },
        )
        assertTrue(renderedAnim1)
        assertEquals("Continuous animation should reschedule after frame", 3, scheduleCalls)

        // Pausing cancels scheduled frames and suppresses further scheduling.
        pacer.setPaused(paused = true, started = true, destroyed = false)
        assertEquals(1, cancelCalls)
        pacer.requestFrameIfDirty(started = true, destroyed = false)
        assertEquals(3, scheduleCalls)

        // Resuming while continuous animation is active restarts frame scheduling.
        pacer.setPaused(paused = false, started = true, destroyed = false)
        assertEquals(4, scheduleCalls)

        // Disabling continuous animation returns to on-demand scheduling with zero extra draws.
        pacer.setContinuousAnimation(active = false, started = true, destroyed = false)
        val renderedFinal = pacer.onDoFrame(
            frameTimeNanos = 133_333_333L,
            started = true,
            destroyed = false,
            hasSurface = true,
            renderFrame = { true },
        )
        assertFalse("Idle pacer without dirty flag should skip unnecessary frame", renderedFinal)
        assertEquals("Returning to idle must schedule zero extra frames", 4, scheduleCalls)
    }

    @Test
    fun resourceBudgetCollectsCommittedAndPreviewParticleTexturesAsSrgb() {
        val committedTex = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val previewTex = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val primWithCommitted = SimObject(
            localId = 10L,
            fullId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
            particles = ParticlePreset.FIRE.toParticleParams().copy(textureId = committedTex),
        )
        val primWithZeroTex = SimObject(
            localId = 11L,
            fullId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"),
            particles = ParticlePreset.FIRE.toParticleParams().copy(textureId = UUID(0L, 0L)),
        )
        val override = ParticlePreviewOverride(
            localId = 10L,
            params = ParticlePreset.SPARKLES.toParticleParams().copy(textureId = previewTex),
        )

        val usages = collectActiveBuildStudioTextureUsages(
            objects = listOf(primWithCommitted, primWithZeroTex),
            particlePreviewOverride = override,
        )
        assertEquals(setOf(TextureUsage.SRGB_COLOR), usages[committedTex])
        assertEquals(setOf(TextureUsage.SRGB_COLOR), usages[previewTex])
        assertNull("Zero UUID must not be recorded in texture usages", usages[UUID(0L, 0L)])

        val colorSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = listOf(primWithCommitted),
            particlePreviewOverride = override,
        )
        assertEquals(setOf(TextureColorSpace.SRGB), colorSpaces[committedTex])
        assertEquals(setOf(TextureColorSpace.SRGB), colorSpaces[previewTex])

        val activeIds = collectActiveBuildStudioTextureIds(
            objects = listOf(primWithCommitted),
            particlePreviewOverride = override,
        )
        assertTrue(committedTex in activeIds)
        assertTrue(previewTex in activeIds)
    }

    @Test
    fun offlineParticleSourceAndAnimationHelpersTrackActiveEmittersAndOverrides() {
        val scene = SceneStore()
        val primId = 7L
        val prim = SimObject(
            localId = primId,
            fullId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc"),
        )
        scene.putObject(prim)

        assertFalse(hasActiveOfflineParticleSource(scene, null))
        assertFalse(shouldContinueOfflineParticleAnimation(scene, null, totalSprites = 0))
        assertTrue(shouldContinueOfflineParticleAnimation(scene, null, totalSprites = 5))

        // Preview override on an existing object without committed particles activates simulation.
        val override = ParticlePreviewOverride(
            localId = primId,
            params = ParticlePreset.FIRE.toParticleParams(),
        )
        assertTrue(hasActiveOfflineParticleSource(scene, override))
        assertTrue(shouldContinueOfflineParticleAnimation(scene, override, totalSprites = 0))

        // Preview override targeting a non-existent object does not count as an active source.
        val missingOverride = ParticlePreviewOverride(
            localId = 999L,
            params = ParticlePreset.FIRE.toParticleParams(),
        )
        assertFalse(hasActiveOfflineParticleSource(scene, missingOverride))

        // Committed particles on a prim activate simulation even without an override.
        scene.putObject(prim.copy(particles = ParticlePreset.SMOKE.toParticleParams()))
        assertTrue(hasActiveOfflineParticleSource(scene, null))

        // Step dt clamps first frame and large pauses safely.
        val firstDt = computeOfflineParticleStepDt(
            frameTimeNanos = 500_000_000L,
            lastStepFrameTimeNanos = 0L,
        )
        assertEquals(1f / 60f, firstDt, 1e-5f)
        val clampedDt = computeOfflineParticleStepDt(
            frameTimeNanos = 5_000_000_000L,
            lastStepFrameTimeNanos = 1_000_000_000L,
        )
        assertEquals(0.1f, clampedDt, 1e-5f)
    }
}
