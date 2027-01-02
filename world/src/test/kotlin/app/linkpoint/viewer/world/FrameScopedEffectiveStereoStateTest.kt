package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesLocalProbeCapturePass
import app.linkpoint.viewer.world.gles.GlesPlanarMirrorPass
import app.linkpoint.viewer.world.gles.GlesWaterPlanarReflectionPass
import app.linkpoint.viewer.world.gles.shouldDrawGlesGodRays
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedProjectedWorldLabelCoordinator
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Behavioral unit tests enforcing frame-scoped effective stereo state across Filament
 * (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`) pipelines.
 *
 * The static source-guard forbidding raw `stereoPreviewEnabled` reads outside
 * `BaseWorldRenderEngine.kt` is enforced in `tools/ci/check_kotlin_source_invariants.py`.
 */
class FrameScopedEffectiveStereoStateTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun baseWorldRenderEnginePreservesPreferenceAcrossSuppressionAndLatchesPerFrameState() {
        BaseWorldRenderEngineTest().withEngine { engine, _ ->
            engine.stereoPreviewEnabled = true

            // Normal headroom allows stereo preview.
            assertTrue(
                engine.evaluateEffectiveStereoPreviewActive(
                    viewportWidth = 1920,
                    effectiveBatterySaver = false,
                    appliedThermalTier = ThermalHeadroomTier.NORMAL,
                    powerStateThermalThrottling = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )

            // Battery saver suppresses effective stereo without mutating user preference.
            assertFalse(
                engine.evaluateEffectiveStereoPreviewActive(
                    viewportWidth = 1920,
                    effectiveBatterySaver = true,
                    appliedThermalTier = ThermalHeadroomTier.NORMAL,
                    powerStateThermalThrottling = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
            assertTrue("User stereo preference must remain true under battery saver", engine.stereoPreviewEnabled)

            // Thermal throttling and CONSERVE budget suppress effective stereo.
            assertFalse(
                engine.evaluateEffectiveStereoPreviewActive(
                    viewportWidth = 1920,
                    effectiveBatterySaver = false,
                    appliedThermalTier = ThermalHeadroomTier.THROTTLED,
                    powerStateThermalThrottling = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                ),
            )
            assertFalse(
                engine.evaluateEffectiveStereoPreviewActive(
                    viewportWidth = 1920,
                    effectiveBatterySaver = false,
                    appliedThermalTier = ThermalHeadroomTier.NORMAL,
                    powerStateThermalThrottling = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                ),
            )
            assertTrue("User stereo preference must remain true under thermal/conserve", engine.stereoPreviewEnabled)

            // Frame-scoped latching prevents mid-frame drift when preference mutates mid-frame.
            val latchedActive = engine.beginFrameEffectiveStereoState(
                cubemapActive = false,
                effectiveStereoPreviewActive = true,
            )
            assertTrue(latchedActive)
            assertTrue(engine.activeFrameEffectiveStereoActive)

            engine.stereoPreviewEnabled = false
            assertTrue(
                "Latched frame stereo state must not drift mid-frame when stereoPreviewEnabled toggles",
                engine.activeFrameEffectiveStereoActive,
            )
            engine.endFrameEffectiveStereoState()
            assertFalse(
                "After endFrameEffectiveStereoState(), unlatched fallback reflects updated state",
                engine.activeFrameEffectiveStereoActive,
            )

            // Cubemap capture always forces frame-scoped effective stereo to false.
            engine.stereoPreviewEnabled = true
            val cubemapLatched = engine.beginFrameEffectiveStereoState(
                cubemapActive = true,
                effectiveStereoPreviewActive = true,
            )
            assertFalse(cubemapLatched)
            assertFalse(engine.activeFrameEffectiveStereoActive)
            engine.endFrameEffectiveStereoState()
        }
    }

    @Test
    fun suppressedStereoProjectsWorldLabelsAndHudHoverAcrossFullMonoViewport() {
        val store = SceneStore()
        val obj = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            text = "Centered Prim",
        )
        store.putForTest(obj)

        val pose = CameraPose(
            eye = Vec3(10f, 4f, 2f),
            center = Vec3(10f, 10f, 2f),
            up = Vec3(0f, 0f, 1f),
        )
        val viewportWidth = 1080
        val viewportHeight = 1920
        val hudLabel = ProjectedWorldLabel(
            localId = 999L,
            kind = ProjectedWorldLabelKind.HOVER_TEXT,
            text = "HUD Hover",
            screenX = 540f,
            screenY = 960f,
            distanceMeters = 0f,
            isHud = true,
        )

        val effectiveStereoActive = shouldAllowStereoPreviewForRenderer(
            stereoPreviewEnabled = true,
            viewportWidth = viewportWidth,
            deviceTier = DeviceTier.CONSTRAINED,
            effectiveBatterySaver = false,
            appliedThermalTier = ThermalHeadroomTier.NORMAL,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertFalse("CONSTRAINED tier must suppress stereo preview", effectiveStereoActive)

        val coordinator = SharedProjectedWorldLabelCoordinator()
        coordinator.showHoverTextLabels = true
        coordinator.update(
            scene = store,
            selfAvatarId = null,
            knownNameProvider = { null },
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = null,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = effectiveStereoActive,
            lastStereoEyes = pose to pose,
            hudHoverLabelsProvider = { listOf(hudLabel) },
        )

        val labels = coordinator.projectedWorldLabels.value
        val primLabel = labels.firstOrNull { it.localId == 101L }
        assertNotNull("Expected centered prim hover text to project", primLabel)
        assertEquals(
            "Suppressed stereo mono frame must project centered prim at full viewport center (540px, not 270px)",
            viewportWidth / 2f,
            primLabel!!.screenX,
            2f,
        )
        assertTrue(
            "HUD hover labels must remain visible on suppressed stereo mono frames",
            labels.any { it.isHud && it.localId == 999L },
        )
    }

    @Test
    fun suppressedStereoProjectsBuildGizmoAcrossFullMonoViewport() {
        val store = SceneStore()
        val obj = SimObject(
            localId = 42L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        store.putForTest(obj)

        val pose = CameraPose(
            eye = Vec3(10f, 4f, 2f),
            center = Vec3(10f, 10f, 2f),
            up = Vec3(0f, 0f, 1f),
        )
        val viewportWidth = 1080
        val viewportHeight = 1920
        val effectiveStereoActive = shouldAllowStereoPreviewForRenderer(
            stereoPreviewEnabled = true,
            viewportWidth = viewportWidth,
            deviceTier = DeviceTier.STANDARD,
            effectiveBatterySaver = true,
            appliedThermalTier = ThermalHeadroomTier.NORMAL,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertFalse("Battery saver must suppress stereo preview", effectiveStereoActive)

        val controller = ViewportGizmoController(
            scene = store,
            ownLocalIdProvider = { null },
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                selectedLocalIds = listOf(42L),
                density = 2f,
            ),
        )
        controller.updateFrame(
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
            nowNanos = 1_000_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = effectiveStereoActive,
            lastStereoEyes = pose to pose,
        )

        val state = controller.gizmoState.value
        assertTrue("Expected gizmo overlay to be active", state.active)
        assertEquals(
            "Suppressed stereo mono frame must project gizmo origin at full viewport center (540px, not 270px)",
            viewportWidth / 2f,
            state.pivotScreenX,
            2f,
        )
    }

    @Test
    fun suppressedStereoKeepsMonoCullingReflectionsPostFxAndCaptureEligible() {
        val monoPose = CameraPose(
            eye = Vec3(10f, 4f, 2f),
            center = Vec3(10f, 10f, 2f),
            up = Vec3(0f, 0f, 1f),
        )
        val leftEyePose = monoPose.copy(eye = Vec3(9.9f, 4f, 2f))
        val rightEyePose = monoPose.copy(eye = Vec3(10.1f, 4f, 2f))

        // Suppressed by CONSTRAINED tier while raw preference is true.
        val effectiveStereoActive = shouldAllowStereoPreviewForRenderer(
            stereoPreviewEnabled = true,
            viewportWidth = 1080,
            deviceTier = DeviceTier.CONSTRAINED,
            effectiveBatterySaver = false,
            appliedThermalTier = ThermalHeadroomTier.NORMAL,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertFalse(effectiveStereoActive)

        // Culling uses mono pose (not left stereo eye).
        val cullingParams = CubemapCaptureCoordinator.resolveCullingParams(
            cubemapOverride = null,
            monoPose = monoPose,
            monoCamPos = monoPose.eye,
            stereoEyes = leftEyePose to rightEyePose,
            stereoPreviewEnabled = effectiveStereoActive,
            viewportWidth = 1080,
            viewportHeight = 1920,
            fovDegrees = 60f,
        )
        assertEquals(monoPose.eye, cullingParams.camPos)

        // GLES reflections, local probes, mirrors, god rays, and split-wipe stay eligible on mono frames.
        assertTrue(
            GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = effectiveStereoActive,
                cubemapOverrideActive = false,
                showWater = true,
                isolatedLocalId = null,
                cameraZ = 25f,
                waterHeight = 20f,
                allowPlanarMirrorsBudget = true,
                shadowDetail = 2,
            ),
        )
        assertTrue(
            GlesLocalProbeCapturePass.shouldRunLocalProbeCapture(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                dynamicSkyIbl = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = effectiveStereoActive,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                deviceTier = DeviceTier.STANDARD,
                allowLocalProbeCaptureBudget = true,
            ),
        )
        assertTrue(
            GlesPlanarMirrorPass.shouldRenderPlanarMirror(
                isEs3 = true,
                fboBroken = false,
                optionalPostAllowed = true,
                pictureInPictureMode = false,
                stereoPreviewEnabled = effectiveStereoActive,
                cubemapOverrideActive = false,
                isolatedLocalId = null,
                hasReflectionProbes = true,
                deviceTier = DeviceTier.STANDARD,
                allowPlanarMirrorsBudget = true,
                shadowDetail = 2,
            ),
        )
        assertTrue(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = !effectiveStereoActive,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.5f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
                thermalThrottling = false,
            ),
        )
        assertTrue(
            CinematicLook.resolveLiveSplitWipeAvailability(
                batterySaverEnabled = false,
                thermalThrottling = false,
                stereoPreviewEnabled = effectiveStereoActive,
                isFilamentBackend = true,
                capturingPanorama = false,
                isGles3PostProcessSupported = true,
                deviceTier = DeviceTier.STANDARD,
                gpuOverloadedOrConserve = false,
            ).available,
        )

        // Filament post-FX, HDR snapshot, and offscreen snapshot stay eligible when effective stereo is false.
        val postOptions = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = AntiAliasingMode.TAA,
            ssaoQuality = SsaoQuality.MEDIUM,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            postProcessingActive = true,
            batterySaverEnabled = false,
            thermalThrottling = false,
            dynamicResolutionActive = false,
            fsrUpscalingActive = false,
            bloomEnabled = true,
            deviceTier = DeviceTier.HIGH_END,
            gpuOverloaded = false,
            motionVectorsSupported = true,
            stereoActive = effectiveStereoActive,
            fxaaSupported = true,
            postProcessingSupported = true,
            directionalContactShadowsActive = false,
            conserveMode = false,
            cubemapCaptureActive = false,
            terrainTriplanarRequested = false,
            volumetricCloudsRequested = false,
        )
        assertTrue("SSR should remain eligible when effective stereo is false", postOptions.ssrEnabled)

        assertTrue(
            isHdrSnapshotRenderStateEligible(
                deviceTier = DeviceTier.STANDARD,
                batterySaverActive = false,
                thermalProtectionActive = false,
                started = true,
                destroyed = false,
                viewportWidth = 1080,
                viewportHeight = 1920,
                stereoPreviewEnabled = effectiveStereoActive,
                cubemapCaptureActive = false,
                externalDisplayOnlyMode = false,
                externalViewportWidth = 0,
                externalViewportHeight = 0,
                sdkInt = 34,
            ),
        )
        assertTrue(
            OffscreenHiResSnapshotPolicy.isRenderStateEligible(
                started = true,
                destroyed = false,
                teardownAbandoned = false,
                viewportWidth = 1080,
                viewportHeight = 1920,
                stereoPreviewEnabled = effectiveStereoActive,
                cubemapCaptureActive = false,
                externalDisplayOnlyMode = false,
                externalViewportWidth = 0,
                externalViewportHeight = 0,
                isSoftwareGlRenderer = false,
                deviceTier = DeviceTier.STANDARD,
                batterySaverActive = false,
                thermalProtectionActive = false,
            ),
        )
    }
}
