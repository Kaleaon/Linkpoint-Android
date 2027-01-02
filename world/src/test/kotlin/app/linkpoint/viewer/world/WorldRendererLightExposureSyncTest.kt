package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.localLightsExposureLuminance
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import sun.misc.Unsafe
import java.util.UUID

class WorldRendererLightExposureSyncTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun allocateUnsafe(clazz: Class<*>): Any {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as Unsafe
        return unsafe.allocateInstance(clazz)
    }

    private fun setField(target: Any, name: String, value: Any?) {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        throw NoSuchFieldException("$name not found on ${target.javaClass.name}")
    }

    private fun createTestRenderer(
        scope: CoroutineScope,
        pose: CameraPose,
    ): Pair<ViewerSession, WorldRenderer> {
        val session = ViewerSession(stubHttp, scope)
        val renderer = allocateUnsafe(WorldRenderer::class.java) as WorldRenderer
        val avatarRenderer = allocateUnsafe(AvatarRenderer::class.java) as AvatarRenderer
        val lighting = Lighting().apply {
            // Dark night baseline so local lights visibly lower adaptiveExposureEv.
            ambient = floatArrayOf(0.02f, 0.02f, 0.03f)
            lightColor = floatArrayOf(0.02f, 0.02f, 0.03f)
        }
        setField(avatarRenderer, "coordinator", SharedAvatarPoseCoordinator())
        setField(renderer, "session", session)
        setField(renderer, "deviceTier", DeviceTier.STANDARD)
        setField(renderer, "avatarRenderer", avatarRenderer)
        setField(renderer, "framePacing", SharedFramePacingCoordinator())
        setField(renderer, "ownerTransformCache", SharedAvatarPoseCoordinator.OwnerTransformCache())
        setField(renderer, "attachmentTransformScratch", SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch())
        val offscreenState = allocateUnsafe(WorldRendererOffscreenState::class.java) as WorldRendererOffscreenState
        setField(offscreenState, "boundProjectorIdsScratch", HashSet<Long>())
        setField(offscreenState, "boundProjectorTexturesScratch", ArrayList<Any>())
        setField(offscreenState, "boundProjectorSrgbScratch", ArrayList<Boolean>())
        setField(offscreenState, "activeBoundProjectors", emptyList<Any>())
        val postProcessState = allocateUnsafe(WorldRendererPostProcessState::class.java) as WorldRendererPostProcessState
        setField(postProcessState, "localProbeAmbiance", app.linkpoint.core.scene.LocalReflectionProbeAmbiance())
        setField(postProcessState, "adaptiveExposure", app.linkpoint.core.scene.AdaptiveExposure())
        setField(renderer, "offscreenState", offscreenState)
        setField(renderer, "postProcessState", postProcessState)
        setField(renderer, "lighting", lighting)
        setField(renderer, "latestEnvSample", session.environment.value.sample(0.0))
        setField(renderer, "cinematicLook", CinematicLookSettings.DEFAULT)
        setField(renderer, "adaptiveExposureEnabled", true)
        setField(renderer, "stats", WorldStats(engineLabel = "Test"))
        setField(renderer, "activeFrameCubemapToken", CubemapCaptureCoordinator.FrameToken.NONE)
        setField(renderer, "frameEffectiveStereoLatched", true)
        setField(renderer, "frameEffectiveStereoValue", false)
        setField(renderer, "cameraRig", CameraRig())
        renderer.lastCameraPose = pose
        renderer.fovDegrees = pose.fovYDegrees
        renderer.aspect = 16.0 / 9.0
        renderer.lastLightRegionHandle = 0L
        setField(renderer, "shadowDetail", 0)
        setField(renderer, "shadowResolutionScale", 1f)
        setField(renderer, "batterySaverEnabled", false)
        setField(renderer, "renderAttachedLights", true)
        renderer.frustumCuller = null
        return session to renderer
    }

    private fun testEffectsBudget(): ResolvedEffectsBudget = ResolvedEffectsBudget(
        maxFilamentLocalLights = 8,
        maxGlesLocalLights = 8,
        maxLightRangeMeters = 64f,
        allowProjectorPrefetch = false,
        maxParticles = 0,
        particleStepDivisor = 1,
        maxWeatherDrops = 0,
        allowWeather = false,
        allowWeatherShelterQuery = false,
        weatherShelterCheckIntervalNs = 1_000_000_000L,
    )

    private fun computeLuminance(renderer: WorldRenderer, pose: CameraPose): Float = localLightsExposureLuminance(
        lights = renderer.lastSyncedLightSpecs,
        camX = pose.eye.x,
        camY = pose.eye.y,
        camZ = pose.eye.z,
        fwdX = pose.center.x - pose.eye.x,
        fwdY = pose.center.y - pose.eye.y,
        fwdZ = pose.center.z - pose.eye.z,
    )

    @Test
    fun syncLightsRetainsActivePointAndSpotLightSpecsForAdaptiveExposureAcrossThrottledFrames() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pose = CameraPose(
                eye = Vec3(128f, 128f, 25f),
                center = Vec3(128f, 136f, 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            )
            val powerPolicy = FilamentPowerLoadPolicy()
            val budget = testEffectsBudget()
            val (session, renderer) = createTestRenderer(scope, pose)
            val (_, baselineRenderer) = createTestRenderer(scope, pose)

            // Add an active point light and an active spotlight in front of the camera.
            val pointLight = SimObject(
                localId = 101L,
                fullId = UUID(0x100L, 0x101L),
                pcode = PCode.PRIM,
                position = Vec3(128f, 131f, 25.5f),
                light = LightParams(
                    colorR = 1f,
                    colorG = 0.95f,
                    colorB = 0.85f,
                    intensity = 1f,
                    radius = 12f,
                    falloff = 0.2f,
                    cutoff = 0.05f,
                ),
            )
            val spotLight = SimObject(
                localId = 102L,
                fullId = UUID(0x100L, 0x102L),
                pcode = PCode.PRIM,
                position = Vec3(129f, 132f, 26f),
                rotation = Quat.IDENTITY,
                light = LightParams(
                    colorR = 0.9f,
                    colorG = 0.95f,
                    colorB = 1f,
                    intensity = 0.9f,
                    radius = 14f,
                    falloff = 0.25f,
                    cutoff = 0.05f,
                ),
                lightImage = LightImageParams(
                    texture = UUID(0x200L, 0x202L),
                    fov = 1.0f,
                    focus = 0.1f,
                    ambiance = 0f,
                ),
            )
            session.scene.putForTest(pointLight)
            session.scene.putForTest(spotLight)

            // Frame 1: NearbyLightFader inserts new lights at visibility=0f and advances fade.
            renderer.avatarEffectsDelegate.syncLights(
                dt = 0.1f,
                shouldSyncNow = true,
                regionHandle = 1001L,
                nowNanos = 1_000_000_000L,
                effectsBudget = budget,
                maxWorldLocalLights = budget.maxFilamentLocalLights,
                powerLoadPolicy = powerPolicy,
                reconcileEntities = false,
            )
            assertTrue("newly inserted lights should be actively fading in", renderer.lightFader.hasActiveFades)

            // Frame 2: syncLights resolves visible specs, retains them in lastSyncedLightSpecs, and clears scratch.
            renderer.avatarEffectsDelegate.syncLights(
                dt = 1f,
                shouldSyncNow = true,
                regionHandle = 1001L,
                nowNanos = 1_250_000_000L,
                effectsBudget = budget,
                maxWorldLocalLights = budget.maxFilamentLocalLights,
                powerLoadPolicy = powerPolicy,
                reconcileEntities = false,
            )
            assertTrue("clearLightSyncScratch must still clear lightSpecsScratch", renderer.lightSpecsScratch.isEmpty())
            assertEquals("both point and spot lights must be retained", 2, renderer.lastSyncedLightSpecs.size)
            assertTrue(renderer.lastSyncedLightSpecs.any { !it.isSpot && it.localId == 101L })
            assertTrue(renderer.lastSyncedLightSpecs.any { it.isSpot && it.localId == 102L })

            val frame2Luminance = computeLuminance(renderer, pose)
            assertTrue("localLightsExposureLuminance must be positive for active lights", frame2Luminance > 0f)

            // Frame 2 adaptive exposure incorporates retained local lights vs no-light baseline.
            renderer.environmentDelegate.syncAdaptiveExposure(
                dt = 1f,
                pose = pose,
                powerPolicy = powerPolicy,
                applyCameraExposure = false,
            )
            baselineRenderer.environmentDelegate.syncAdaptiveExposure(
                dt = 1f,
                pose = pose,
                powerPolicy = powerPolicy,
                applyCameraExposure = false,
            )
            assertTrue(
                "Bright local lights should lower adaptiveExposureEv relative to dark baseline " +
                    "(lit=${renderer.adaptiveExposureEv}, dark=${baselineRenderer.adaptiveExposureEv})",
                renderer.adaptiveExposureEv < baselineRenderer.adaptiveExposureEv,
            )

            // Frame 3: fade is complete and inputs are unchanged, so lightSyncGate skips syncLights.
            assertFalse("fade should be complete after dt=1s", renderer.lightFader.hasActiveFades)
            renderer.avatarEffectsDelegate.syncLights(
                dt = 0.016f,
                shouldSyncNow = false,
                regionHandle = 1001L,
                nowNanos = 1_266_000_000L,
                effectsBudget = budget,
                maxWorldLocalLights = budget.maxFilamentLocalLights,
                powerLoadPolicy = powerPolicy,
                reconcileEntities = false,
            )
            assertEquals("throttled frame must preserve retained light specs", 2, renderer.lastSyncedLightSpecs.size)
            val frame3Luminance = computeLuminance(renderer, pose)
            assertEquals("throttled frame must compute identical local-light luminance", frame2Luminance, frame3Luminance, 1e-6f)

            renderer.environmentDelegate.syncAdaptiveExposure(
                dt = 0.5f,
                pose = pose,
                powerPolicy = powerPolicy,
                applyCameraExposure = false,
            )
            baselineRenderer.environmentDelegate.syncAdaptiveExposure(
                dt = 0.5f,
                pose = pose,
                powerPolicy = powerPolicy,
                applyCameraExposure = false,
            )
            assertTrue(
                "Throttled frame adaptiveExposureEv must continue reflecting local lights",
                renderer.adaptiveExposureEv < baselineRenderer.adaptiveExposureEv,
            )

            // Frame 4: removing all lights clears lastSyncedLightSpecs and returns 0f luminance.
            session.scene.clear()
            renderer.avatarEffectsDelegate.syncLights(
                dt = 1f,
                shouldSyncNow = true,
                regionHandle = 1001L,
                nowNanos = 2_000_000_000L,
                effectsBudget = budget,
                maxWorldLocalLights = budget.maxFilamentLocalLights,
                powerLoadPolicy = powerPolicy,
                reconcileEntities = false,
            )
            assertTrue("removing lights must clear lastSyncedLightSpecs", renderer.lastSyncedLightSpecs.isEmpty())
            assertEquals(0f, computeLuminance(renderer, pose), 0f)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun regionResetClearsRetainedLightSpecsImmediately() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val pose = CameraPose(
                eye = Vec3(128f, 128f, 25f),
                center = Vec3(128f, 136f, 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            )
            val powerPolicy = FilamentPowerLoadPolicy()
            val budget = testEffectsBudget()
            val (session, renderer) = createTestRenderer(scope, pose)

            session.scene.putForTest(
                SimObject(
                    localId = 201L,
                    fullId = UUID(0x200L, 0x201L),
                    pcode = PCode.PRIM,
                    position = Vec3(128f, 130f, 25f),
                    light = LightParams(
                        colorR = 1f,
                        colorG = 1f,
                        colorB = 1f,
                        intensity = 1f,
                        radius = 10f,
                        falloff = 0.2f,
                        cutoff = 0.05f,
                    ),
                ),
            )

            renderer.avatarEffectsDelegate.syncLights(
                dt = 0.1f,
                shouldSyncNow = true,
                regionHandle = 1001L,
                nowNanos = 1_000_000_000L,
                effectsBudget = budget,
                maxWorldLocalLights = budget.maxFilamentLocalLights,
                powerLoadPolicy = powerPolicy,
                reconcileEntities = false,
            )
            renderer.avatarEffectsDelegate.syncLights(
                dt = 1f,
                shouldSyncNow = true,
                regionHandle = 1001L,
                nowNanos = 1_250_000_000L,
                effectsBudget = budget,
                maxWorldLocalLights = budget.maxFilamentLocalLights,
                powerLoadPolicy = powerPolicy,
                reconcileEntities = false,
            )
            assertEquals(1, renderer.lastSyncedLightSpecs.size)
            assertTrue(computeLuminance(renderer, pose) > 0f)

            // Switching region handle with an empty new region clears retained specs immediately.
            session.scene.clear()
            renderer.avatarEffectsDelegate.syncLights(
                dt = 0.016f,
                shouldSyncNow = true,
                regionHandle = 2002L,
                nowNanos = 2_000_000_000L,
                effectsBudget = budget,
                maxWorldLocalLights = budget.maxFilamentLocalLights,
                powerLoadPolicy = powerPolicy,
                reconcileEntities = false,
            )
            assertTrue("region change must clear lastSyncedLightSpecs", renderer.lastSyncedLightSpecs.isEmpty())
            assertEquals(0f, computeLuminance(renderer, pose), 0f)
        } finally {
            scope.cancel()
        }
    }
}
