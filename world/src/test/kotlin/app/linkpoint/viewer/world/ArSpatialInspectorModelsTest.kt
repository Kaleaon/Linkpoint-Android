package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshUploadEncoder
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ArSpatialInspectorModelsTest {

    @Test
    fun fromOfflineBuildNormalizesAndGroundsLinksetAtOrigin() {
        val scene = SceneStore()
        val root = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            position = Vec3(10f, 20f, 5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(2f, 4f, 1f),
        )
        val child = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            position = Vec3(0f, 0f, 1.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 2f),
        )
        scene.putObject(root)
        scene.putObject(child)

        val subject = ArSpatialSubjectAdapter.fromOfflineBuild(
            scene = scene,
            advisoryLandImpact = 7,
            title = "Gazebo Build",
        )

        assertEquals("Gazebo Build", subject.title)
        assertEquals(7, subject.landImpact)
        assertEquals(2, subject.prims.size)
        // Root spans Z [4.5, 5.5], child at world Z=6.5 spans Z [5.5, 7.5] -> total height 3.0m
        assertEquals(2.0f, subject.boundsSizeMeters.x, 1e-3f)
        assertEquals(4.0f, subject.boundsSizeMeters.y, 1e-3f)
        assertEquals(3.0f, subject.boundsSizeMeters.z, 1e-3f)
        // Grounded so minimum Z sits flush at z = 0
        val minZ = subject.prims.minOf { prim -> prim.localPosition.z - prim.scale.z * 0.5f }
        assertEquals(0f, minZ, 1e-3f)
    }

    @Test
    fun fromWorldObjectClonesOnlyTargetLinkset() {
        val scene = SceneStore()
        val root = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1.5f, 1.5f, 1.0f),
        )
        val child = SimObject(
            localId = 2L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            position = Vec3(0f, 0f, 1.0f),
            scale = Vec3(0.5f, 0.5f, 1.0f),
        )
        val unrelated = SimObject(
            localId = 3L,
            fullId = UUID.randomUUID(),
            position = Vec3(140f, 140f, 25f),
            scale = Vec3(5f, 5f, 5f),
        )
        scene.putObject(root)
        scene.putObject(child)
        scene.putObject(unrelated)

        // Picking child should resolve entire root + child linkset, excluding unrelated object.
        val subject = ArSpatialSubjectAdapter.fromWorldObject(
            scene = scene,
            targetObject = child,
            title = "Lantern Post",
            landImpact = 3,
        )

        assertEquals("Lantern Post", subject.title)
        assertEquals(3, subject.landImpact)
        assertEquals(2, subject.prims.size)
        assertTrue(subject.prims.none { it.localId == 3L })
        assertEquals(1.5f, subject.boundsSizeMeters.x, 1e-3f)
        assertEquals(1.5f, subject.boundsSizeMeters.y, 1e-3f)
        assertEquals(2.0f, subject.boundsSizeMeters.z, 1e-3f)
    }

    @Test
    fun fromMeshUploadAndDecodeAllFourLods() {
        val positions = floatArrayOf(
            0f, 0f, 0f,
            2f, 0f, 0f,
            2f, 1f, 0f,
            0f, 1f, 0f,
            0f, 0f, 3f,
            2f, 0f, 3f,
            2f, 1f, 3f,
            0f, 1f, 3f,
        )
        val normals = FloatArray(positions.size) { i -> if (i % 3 == 2) 1f else 0f }
        val uvs = FloatArray(16) { 0.5f }
        val indices = intArrayOf(
            0, 1, 2, 0, 2, 3,
            4, 5, 6, 4, 6, 7,
            0, 1, 5, 0, 5, 4,
            2, 3, 7, 2, 7, 6,
            1, 2, 6, 1, 6, 5,
            3, 0, 4, 3, 4, 7,
        )
        val model = MeshUploadEncoder.ParsedModel(
            name = "TestCrate",
            submeshes = listOf(
                MeshUploadEncoder.SubmeshInput(
                    name = "CrateFace",
                    positions = positions,
                    normals = normals,
                    uvs = uvs,
                    indices = indices,
                ),
            ),
        )
        val pkg = MeshUploadEncoder.encodeMultiLodPackage(model)

        val subject = ArSpatialSubjectAdapter.fromMeshUpload(
            title = "Test Crate",
            llMeshBytes = pkg.llMeshBytes,
            boundsSizeMeters = pkg.boundsSize,
            highTriangles = pkg.highTriangles,
            mediumTriangles = pkg.mediumTriangles,
            lowTriangles = pkg.lowTriangles,
            lowestTriangles = pkg.lowestTriangles,
        )

        assertEquals("Test Crate", subject.title)
        assertEquals(2.0f, subject.boundsSizeMeters.x, 1e-2f)
        assertEquals(1.0f, subject.boundsSizeMeters.y, 1e-2f)
        assertEquals(3.0f, subject.boundsSizeMeters.z, 1e-2f)
        assertEquals(pkg.highTriangles, subject.lodTriangleCounts[ArSpatialMeshLod.HIGH])
        assertEquals(pkg.lowestTriangles, subject.lodTriangleCounts[ArSpatialMeshLod.LOWEST])

        // Every LOD tier must decode and normalize cleanly.
        for (lod in ArSpatialMeshLod.entries) {
            val normalized = ArSpatialSubjectAdapter.decodeAndNormalizeMeshLod(subject.llMeshBytes, lod)
            assertNotNull("Expected LOD $lod to decode", normalized)
            assertTrue("Expected faces in LOD $lod", normalized!!.faces.isNotEmpty())
        }
    }

    @Test
    fun reducerHandlesPresetsPinchScaleLodsAndFallbackTransitions() {
        val subject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Chair",
            prims = emptyList(),
            boundsSizeMeters = Vec3(4.0f, 4.0f, 2.0f),
            landImpact = 4,
        )
        var state = ArSpatialInspectorReducer.initial(subject)
        assertEquals(ArSpatialScalePreset.TABLETOP, state.scalePreset)
        assertEquals(0.125f, state.currentScale, 1e-4f)
        assertEquals("1:8", state.tabletopRatioBadge)
        assertTrue(state.liveLightMatchEnabled)
        assertTrue(state.showBoundsOverlay)
        assertFalse(state.isArMode)
        assertNull(state.fallbackReason)

        // Switch to 1:1 true scale
        state = ArSpatialInspectorReducer.selectScalePreset(state, ArSpatialScalePreset.TRUE_SCALE)
        assertEquals(ArSpatialScalePreset.TRUE_SCALE, state.scalePreset)
        assertEquals(1.0f, state.currentScale, 1e-4f)
        assertEquals("1:1", state.activeScaleRatioBadge)

        // Pinch scale clamps to [0.02x, 2.50x]
        state = ArSpatialInspectorReducer.applyPinchScale(state, 5.0f)
        assertEquals(ArCoreCoordinateBridge.MAX_SUBJECT_SCALE, state.currentScale, 1e-5f)
        state = ArSpatialInspectorReducer.applyPinchScale(state, 0.001f)
        assertEquals(ArCoreCoordinateBridge.MIN_SUBJECT_SCALE, state.currentScale, 1e-5f)

        // Toggle bounds & live light match
        state = ArSpatialInspectorReducer.toggleBoundsOverlay(state)
        assertFalse(state.showBoundsOverlay)
        state = ArSpatialInspectorReducer.toggleLiveLightMatch(state)
        assertFalse(state.liveLightMatchEnabled)

        // Select LOD
        state = ArSpatialInspectorReducer.selectLod(state, ArSpatialMeshLod.LOW)
        assertEquals(ArSpatialMeshLod.LOW, state.selectedLod)

        // Enter AR mode
        state = ArSpatialInspectorReducer.onArModeReady(state)
        assertTrue(state.isArMode)
        assertEquals(ArCoreTrackingStatus.SCANNING_SURFACES, state.arTrackingStatus)
        assertNull(state.fallbackReason)

        // Tracking anchored
        state = ArSpatialInspectorReducer.onTrackingStatusChanged(state, ArCoreTrackingStatus.ANCHORED)
        assertTrue(state.isAnchored)

        // Unsupported ARCore falls back to 3D orbit studio mode
        state = ArSpatialInspectorReducer.onFallbackTo3DStudio(state, ArSpatialFallbackReason.ARCORE_UNSUPPORTED)
        assertFalse(state.isArMode)
        assertEquals(ArSpatialFallbackReason.ARCORE_UNSUPPORTED, state.fallbackReason)
        assertEquals(ArCoreTrackingStatus.INACTIVE, state.arTrackingStatus)
    }

    @Test
    fun defaultLodAndReducerInitialRespectDeviceTierWhilePreservingManualSelection() {
        assertEquals(ArSpatialMeshLod.MEDIUM, ArSpatialMeshLod.defaultForTier(DeviceTier.CONSTRAINED))
        assertEquals(ArSpatialMeshLod.HIGH, ArSpatialMeshLod.defaultForTier(DeviceTier.STANDARD))
        assertEquals(ArSpatialMeshLod.HIGH, ArSpatialMeshLod.defaultForTier(DeviceTier.HIGH_END))

        val subject = ArSpatialInspectorSubject.MeshUpload(
            title = "Sculpted Vase",
            llMeshBytes = byteArrayOf(1, 2, 3),
            boundsSizeMeters = Vec3(0.8f, 0.8f, 1.2f),
            lodTriangleCounts = mapOf(
                ArSpatialMeshLod.HIGH to 1200,
                ArSpatialMeshLod.MEDIUM to 600,
                ArSpatialMeshLod.LOW to 250,
                ArSpatialMeshLod.LOWEST to 80,
            ),
        )

        val constrainedState = ArSpatialInspectorReducer.initial(subject, deviceTier = DeviceTier.CONSTRAINED)
        assertEquals(ArSpatialMeshLod.MEDIUM, constrainedState.selectedLod)

        val standardState = ArSpatialInspectorReducer.initial(subject, deviceTier = DeviceTier.STANDARD)
        assertEquals(ArSpatialMeshLod.HIGH, standardState.selectedLod)

        val highEndState = ArSpatialInspectorReducer.initial(subject, deviceTier = DeviceTier.HIGH_END)
        assertEquals(ArSpatialMeshLod.HIGH, highEndState.selectedLod)

        // Manual user LOD override remains intact
        val manualOverride = ArSpatialInspectorReducer.selectLod(constrainedState, ArSpatialMeshLod.HIGH)
        assertEquals(ArSpatialMeshLod.HIGH, manualOverride.selectedLod)
    }

    @Test
    fun resolveArSpatialInspectorRenderProfileRespectsTierPolicyPowerAndThermalState() {
        val constrained = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = true,
        )
        assertTrue(constrained.resolutionProfile.enabled)
        assertFalse(constrained.screenSpaceRefractionEnabled)
        assertFalse(constrained.allowLitBlend)
        assertFalse(constrained.shadowsEnabled)
        assertEquals(0, constrained.shadowMapSize)
        assertFalse(constrained.antiAliasingEnabled)
        assertEquals(FilamentDithering.NONE, constrained.dithering)
        assertTrue(constrained.capTo30Fps)

        val standard = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        assertTrue(standard.screenSpaceRefractionEnabled)
        assertTrue(standard.allowLitBlend)
        assertTrue(standard.shadowsEnabled)
        assertEquals(DEFAULT_STUDIO_SHADOW_MAP_SIZE, standard.shadowMapSize)
        assertTrue(standard.antiAliasingEnabled)
        assertEquals(FilamentDithering.TEMPORAL, standard.dithering)
        assertFalse(standard.capTo30Fps)

        val standardBatterySaver = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            batterySaverEnabled = true,
        )
        assertTrue(standardBatterySaver.resolutionProfile.enabled)
        assertFalse(standardBatterySaver.screenSpaceRefractionEnabled)
        assertFalse(standardBatterySaver.shadowsEnabled)
        assertEquals(FilamentDithering.NONE, standardBatterySaver.dithering)
        assertTrue(standardBatterySaver.capTo30Fps)

        val highEndThrottled = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.THROTTLED,
        )
        assertTrue(highEndThrottled.resolutionProfile.enabled)
        assertFalse(highEndThrottled.screenSpaceRefractionEnabled)
        assertFalse(highEndThrottled.shadowsEnabled)
        assertTrue(highEndThrottled.capTo30Fps)

        val noPostFx = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = false,
        )
        assertFalse(noPostFx.resolutionProfile.enabled)
        assertFalse(noPostFx.screenSpaceRefractionEnabled)
        assertFalse(noPostFx.shadowsEnabled)
        assertFalse(noPostFx.antiAliasingEnabled)
        assertEquals(FilamentDithering.NONE, noPostFx.dithering)
        assertEquals(FilamentQualityLevel.LOW, noPostFx.hdrColorBufferQuality)
    }

    @Test
    fun resolveArSpatialInspectorRenderProfileEnforcesSharedHdrBufferAndDitheringPolicy() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val normal = resolveArSpatialInspectorRenderProfile(
                deviceTier = tier,
                postProcessingSupported = true,
            )
            assertEquals(FilamentQualityLevel.HIGH, normal.hdrColorBufferQuality)
            assertEquals(FilamentDithering.TEMPORAL, normal.dithering)
        }

        val cappedProfiles = listOf(
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.CONSTRAINED,
                postProcessingSupported = true,
            ),
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                batterySaverEnabled = true,
            ),
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                gameMode = AndroidGameMode.BATTERY,
            ),
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                thermalTier = ThermalHeadroomTier.THROTTLED,
            ),
        )
        for (profile in cappedProfiles) {
            assertEquals(FilamentQualityLevel.MEDIUM, profile.hdrColorBufferQuality)
            assertEquals(FilamentDithering.NONE, profile.dithering)
        }

        for (tier in DeviceTier.entries) {
            val noPostFx = resolveArSpatialInspectorRenderProfile(
                deviceTier = tier,
                postProcessingSupported = false,
            )
            assertEquals(FilamentQualityLevel.LOW, noPostFx.hdrColorBufferQuality)
            assertEquals(FilamentDithering.NONE, noPostFx.dithering)
        }
    }

    @Test
    fun resolveArInspectorFaceShaderGatesRefractionByPolicyAndPowerState() {
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
            resolveArInspectorFaceShader(
                shader = WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
                allowScreenSpaceRefraction = true,
                allowLitBlend = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
            resolveArInspectorFaceShader(
                shader = WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
                allowScreenSpaceRefraction = false,
                allowLitBlend = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            resolveArInspectorFaceShader(
                shader = WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
                allowScreenSpaceRefraction = false,
                allowLitBlend = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
            resolveArInspectorFaceShader(
                shader = WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
                allowScreenSpaceRefraction = true,
                allowLitBlend = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
            resolveArInspectorFaceShader(
                shader = WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
                allowScreenSpaceRefraction = false,
                allowLitBlend = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            resolveArInspectorFaceShader(
                shader = WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT,
                allowScreenSpaceRefraction = false,
                allowLitBlend = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
            resolveArInspectorFaceShader(
                shader = WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
                allowScreenSpaceRefraction = false,
                allowLitBlend = false,
            ),
        )
    }

    @Test
    fun frameRateCapAndSharedPacingCoordinatorObeyTierBatterySaverAndThermalTransitions() {
        val normalPower = DevicePowerState(isCharging = true, batteryPercent = 90)
        val batterySaverPower = DevicePowerState(isCharging = false, batteryPercent = 30, osPowerSaveMode = true)
        val throttledPower = DevicePowerState(
            isCharging = false,
            batteryPercent = 60,
            thermalThrottling = true,
            thermalHeadroom = 0.95f,
        )

        val standardProfile = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        val constrainedProfile = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = true,
        )

        assertEquals(
            FrameRateCap.AUTO,
            resolveArInspectorFrameRateCap(arModeActive = false, profile = standardProfile, powerState = normalPower),
        )
        assertEquals(
            FrameRateCap.FPS_30,
            resolveArInspectorFrameRateCap(arModeActive = false, profile = constrainedProfile, powerState = normalPower),
        )
        assertEquals(
            FrameRateCap.AUTO,
            resolveArInspectorFrameRateCap(arModeActive = true, profile = constrainedProfile, powerState = normalPower),
        )
        assertEquals(
            FrameRateCap.FPS_30,
            resolveArInspectorFrameRateCap(arModeActive = true, profile = standardProfile, powerState = batterySaverPower),
        )
        assertEquals(
            FrameRateCap.FPS_30,
            resolveArInspectorFrameRateCap(arModeActive = true, profile = standardProfile, powerState = throttledPower),
        )

        val coordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val normalTelemetry = DisplayPowerTelemetry(refreshRateHz = 60f, powerState = normalPower)
        val initialSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.AUTO,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(60f, initialSync.decision.targetFps, 0.5f)

        // Live tier downgrade to CONSTRAINED caps pacing to 30 FPS and skips alternating 60 Hz VSyncs
        val tierResult = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertTrue(tierResult.tierChanged)
        val constrainedSync = coordinator.syncDisplayTelemetry(
            telemetry = normalTelemetry,
            vsyncMode = VSyncMode.ADAPTIVE,
            frameRateCap = FrameRateCap.FPS_30,
            batterySaverEnabled = false,
            forceSync = true,
        )
        assertEquals(30f, constrainedSync.decision.targetFps, 0.5f)

        val t0 = 1_000_000_000L
        assertTrue(coordinator.shouldRenderFrame(t0))
        coordinator.lastRenderedFrameNanos = t0
        // Next 60 Hz VSync (~16.6ms later) should be skipped under 30 FPS cap
        assertFalse(coordinator.shouldRenderFrame(t0 + 16_666_667L))
        // Following 60 Hz VSync (~33.3ms later) should render
        assertTrue(coordinator.shouldRenderFrame(t0 + 33_333_333L))
    }

    @Test
    fun resolveArInspectorFrameRateCapAndProfileHonorUserCapsAndInAppBatterySaver() {
        val normalPower = DevicePowerState(isCharging = true, batteryPercent = 90)
        val inAppBatterySaverPower = DevicePowerState(
            isCharging = false,
            batteryPercent = 85,
            osPowerSaveMode = false,
            appBatterySaver = true,
        )
        assertTrue(inAppBatterySaverPower.effectiveBatterySaver)

        val standardProfile = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        val constrainedProfile = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = true,
        )
        val inAppSaverProfile = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            batterySaverEnabled = inAppBatterySaverPower.effectiveBatterySaver,
            thermalTier = inAppBatterySaverPower.thermalTier,
            gameMode = inAppBatterySaverPower.gameMode,
        )
        assertTrue(inAppSaverProfile.capTo30Fps)
        assertFalse(inAppSaverProfile.shadowsEnabled)
        assertFalse(inAppSaverProfile.ssaoEnabled)
        assertFalse(inAppSaverProfile.antiAliasingEnabled)

        // Explicit user caps apply in both ARCore and 3D orbit modes on standard tier under normal power.
        for (cap in listOf(FrameRateCap.FPS_24, FrameRateCap.FPS_30, FrameRateCap.FPS_45, FrameRateCap.FPS_60)) {
            assertEquals(
                cap,
                resolveArInspectorFrameRateCap(
                    arModeActive = true,
                    profile = standardProfile,
                    powerState = normalPower,
                    userFrameRateCap = cap,
                ),
            )
            assertEquals(
                cap,
                resolveArInspectorFrameRateCap(
                    arModeActive = false,
                    profile = standardProfile,
                    powerState = normalPower,
                    userFrameRateCap = cap,
                ),
            )
        }

        // Constrained tier: ARCore preserves explicit caps above 30 FPS under normal power; 3D orbit clamps to 30 FPS.
        assertEquals(
            FrameRateCap.FPS_45,
            resolveArInspectorFrameRateCap(
                arModeActive = true,
                profile = constrainedProfile,
                powerState = normalPower,
                userFrameRateCap = FrameRateCap.FPS_45,
            ),
        )
        assertEquals(
            FrameRateCap.FPS_30,
            resolveArInspectorFrameRateCap(
                arModeActive = false,
                profile = constrainedProfile,
                powerState = normalPower,
                userFrameRateCap = FrameRateCap.FPS_45,
            ),
        )
        assertEquals(
            FrameRateCap.FPS_24,
            resolveArInspectorFrameRateCap(
                arModeActive = false,
                profile = constrainedProfile,
                powerState = normalPower,
                userFrameRateCap = FrameRateCap.FPS_24,
            ),
        )

        // In-app Battery Saver (without OS power save) enforces 30 FPS cap in both ARCore and 3D orbit,
        // while preserving stricter 24 FPS user cap.
        assertEquals(
            FrameRateCap.FPS_30,
            resolveArInspectorFrameRateCap(
                arModeActive = true,
                profile = inAppSaverProfile,
                powerState = inAppBatterySaverPower,
                userFrameRateCap = FrameRateCap.FPS_60,
            ),
        )
        assertEquals(
            FrameRateCap.FPS_30,
            resolveArInspectorFrameRateCap(
                arModeActive = false,
                profile = inAppSaverProfile,
                powerState = inAppBatterySaverPower,
                userFrameRateCap = FrameRateCap.AUTO,
            ),
        )
        assertEquals(
            FrameRateCap.FPS_24,
            resolveArInspectorFrameRateCap(
                arModeActive = true,
                profile = inAppSaverProfile,
                powerState = inAppBatterySaverPower,
                userFrameRateCap = FrameRateCap.FPS_24,
            ),
        )
    }

    @Test
    fun resolveArSpatialInspectorRenderProfileGatesScreenSpaceRefractionViaPolicy() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val profile = resolveArSpatialInspectorRenderProfile(
                deviceTier = tier,
                postProcessingSupported = true,
            )
            assertTrue("Expected screenSpaceRefractionEnabled=true for unthrottled $tier", profile.screenSpaceRefractionEnabled)
        }

        val disabledProfiles = listOf(
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.CONSTRAINED,
                postProcessingSupported = true,
            ),
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                batterySaverEnabled = true,
            ),
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                gameMode = AndroidGameMode.BATTERY,
            ),
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                thermalTier = ThermalHeadroomTier.THROTTLED,
            ),
            resolveArSpatialInspectorRenderProfile(
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = false,
            ),
        )
        for (profile in disabledProfiles) {
            assertFalse("Expected screenSpaceRefractionEnabled=false for $profile", profile.screenSpaceRefractionEnabled)
        }
    }

    @Test
    fun arInspectorAdpfAndVrrHintsTrackOrbitArPowerThermalWorkAndTeardown() {
        val coordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val applier = SharedSurfaceFrameRateApplier()
        val appliedRates = mutableListOf<Float>()
        val targetDurations = mutableListOf<Long>()
        val powerEfficiencyStates = mutableListOf<Boolean>()
        val reportedWorkDurations = mutableListOf<Long>()
        var sessionClosed = false

        val fakeSession = object : PerformanceHintSessionAdapter {
            override fun reportActualWorkDuration(actualDurationNanos: Long) {
                val _ = reportedWorkDurations.add(actualDurationNanos)
            }

            override fun reportActualWorkDuration(
                totalDurationNanos: Long,
                cpuDurationNanos: Long,
                gpuDurationNanos: Long,
                workPeriodStartTimestampNanos: Long,
            ) {
                val _ = reportedWorkDurations.add(totalDurationNanos)
            }

            override fun updateTargetWorkDuration(targetDurationNanos: Long) {
                val _ = targetDurations.add(targetDurationNanos)
            }

            override fun setPreferPowerEfficiency(enabled: Boolean) {
                val _ = powerEfficiencyStates.add(enabled)
            }

            override fun close() {
                sessionClosed = true
            }
        }
        val hintController = RenderPerformanceHintController(
            sdkInt = 35,
            sessionFactory = { _, initialTarget ->
                val _ = targetDurations.add(initialTarget)
                fakeSession
            },
            tidProvider = { 42 },
        )

        fun sync(
            telemetry: DisplayPowerTelemetry,
            arModeActive: Boolean,
            forceSync: Boolean = false,
        ): SharedFramePacingCoordinator.TelemetrySyncResult {
            val profile = resolveArSpatialInspectorRenderProfile(
                deviceTier = coordinator.currentDeviceTier,
                postProcessingSupported = true,
                batterySaverEnabled = telemetry.powerState.effectiveBatterySaver,
                thermalTier = telemetry.powerState.thermalTier,
                gameMode = telemetry.powerState.gameMode,
            )
            val effectiveCap = resolveArInspectorFrameRateCap(
                arModeActive = arModeActive,
                profile = profile,
                powerState = telemetry.powerState,
            )
            val syncResult = coordinator.syncDisplayTelemetry(
                telemetry = telemetry,
                vsyncMode = VSyncMode.ADAPTIVE,
                frameRateCap = effectiveCap,
                batterySaverEnabled = telemetry.powerState.effectiveBatterySaver,
                forceSync = forceSync,
            )
            if (syncResult.vsyncDirty) {
                applier.applyInternal(
                    surfaceValid = true,
                    sdkInt = 35,
                    decision = syncResult.decision,
                    onApi30 = { rate, _ -> val _ = appliedRates.add(rate) },
                    onApi31 = { rate, _ -> val _ = appliedRates.add(rate) },
                )
                hintController.updateTargetFps(syncResult.decision.targetFps)
            }
            if (syncResult.preferPowerEfficiencyChanged || forceSync) {
                hintController.setPreferPowerEfficiency(syncResult.preferPowerEfficiency)
            }
            return syncResult
        }

        val nominal120 = DisplayPowerTelemetry(
            refreshRateHz = 120f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 90),
        )
        val initialSync = sync(nominal120, arModeActive = false, forceSync = true)
        assertFalse(initialSync.preferPowerEfficiency)
        assertTrue(powerEfficiencyStates.none { it })
        assertEquals(initialSync.decision.surfaceFrameRateHint, appliedRates.last(), 0.01f)
        assertTrue(targetDurations.isNotEmpty())

        // 1. Downgrading to CONSTRAINED in 3D orbit caps VRR and ADPF target to 30 FPS.
        val tierResult = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertTrue(tierResult.tierChanged)
        val constrainedSync = sync(nominal120, arModeActive = false, forceSync = true)
        assertEquals(30f, constrainedSync.decision.targetFps, 0.01f)
        assertEquals(30f, appliedRates.last(), 0.01f)
        assertEquals(
            RenderPerformanceHintController.targetWorkDurationNanosForFps(30f),
            targetDurations.last(),
        )

        // 2. AR mode under OS Power Save Mode + thermal throttling caps to 30 FPS and enables preferPowerEfficiency.
        val _ = coordinator.updateDeviceTier(DeviceTier.STANDARD)
        val ecoTelemetry = DisplayPowerTelemetry(
            refreshRateHz = 120f,
            powerState = DevicePowerState(
                osPowerSaveMode = true,
                thermalHeadroom = 0.95f,
                thermalThrottling = true,
            ),
        )
        val ecoSync = sync(ecoTelemetry, arModeActive = true, forceSync = true)
        assertEquals(30f, ecoSync.decision.targetFps, 0.01f)
        assertTrue(ecoSync.preferPowerEfficiency)
        assertTrue(powerEfficiencyStates.last())

        // 3. Per-frame work duration reporting forwards measured workNanos to ADPF.
        hintController.reportActualWorkDuration(
            totalDurationNanos = 8_200_000L,
            cpuDurationNanos = 8_200_000L,
            gpuDurationNanos = 0L,
            workPeriodStartTimestampNanos = 987_654_321L,
            targetFps = coordinator.currentVSyncDecision.targetFps,
        )
        assertEquals(listOf(8_200_000L), reportedWorkDurations)

        // 4. Resetting surface applier re-applies hints after surface recreation, and close() tears down ADPF.
        val countBeforeReset = appliedRates.size
        applier.reset()
        applier.applyInternal(
            surfaceValid = true,
            sdkInt = 35,
            decision = ecoSync.decision,
            onApi30 = { rate, _ -> val _ = appliedRates.add(rate) },
            onApi31 = { rate, _ -> val _ = appliedRates.add(rate) },
        )
        assertEquals(countBeforeReset + 1, appliedRates.size)

        hintController.close()
        assertTrue(sessionClosed)
    }

    @Test
    fun resolveArInspectorFramePassPolicyHandlesArPassthroughStartupAndOrbitFallback() {
        // Active ARCore passthrough with a submitted camera HardwareBuffer uses dual-view compositing.
        val activeAr = resolveArInspectorFramePassPolicy(
            arModeRequested = true,
            arCoreSessionActive = true,
            hasSubmittedCameraFrame = true,
        )
        assertTrue(activeAr.translucentMainView)
        assertFalse(activeAr.clearSwapChain)
        assertEquals(0.0, activeAr.clearAlpha, 1e-6)
        assertTrue(activeAr.discardBeforeClear)
        assertTrue(activeAr.renderCameraBackground)

        // AR startup before ARCore session activates clears to opaque black without drawing camera pass.
        val arStartingSession = resolveArInspectorFramePassPolicy(
            arModeRequested = true,
            arCoreSessionActive = false,
            hasSubmittedCameraFrame = false,
        )
        assertFalse(arStartingSession.translucentMainView)
        assertTrue(arStartingSession.clearSwapChain)
        assertEquals(1.0, arStartingSession.clearAlpha, 1e-6)
        assertTrue(arStartingSession.discardBeforeClear)
        assertFalse(arStartingSession.renderCameraBackground)

        // AR session active but before the first camera HardwareBuffer arrives still clears to opaque black.
        val arAwaitingFirstFrame = resolveArInspectorFramePassPolicy(
            arModeRequested = true,
            arCoreSessionActive = true,
            hasSubmittedCameraFrame = false,
        )
        assertFalse(arAwaitingFirstFrame.translucentMainView)
        assertTrue(arAwaitingFirstFrame.clearSwapChain)
        assertEquals(1.0, arAwaitingFirstFrame.clearAlpha, 1e-6)
        assertTrue(arAwaitingFirstFrame.discardBeforeClear)
        assertFalse(arAwaitingFirstFrame.renderCameraBackground)

        // 3D orbit studio mode uses opaque blend mode with skybox fill (no swapchain clear, no camera pass).
        val orbitMode = resolveArInspectorFramePassPolicy(
            arModeRequested = false,
            arCoreSessionActive = false,
            hasSubmittedCameraFrame = false,
        )
        assertFalse(orbitMode.translucentMainView)
        assertFalse(orbitMode.clearSwapChain)
        assertEquals(1.0, orbitMode.clearAlpha, 1e-6)
        assertTrue(orbitMode.discardBeforeClear)
        assertFalse(orbitMode.renderCameraBackground)

        // Fallback to 3D orbit mode always forces opaque blend mode and disables camera pass even if stale flags exist.
        val fallbackFromAr = resolveArInspectorFramePassPolicy(
            arModeRequested = false,
            arCoreSessionActive = true,
            hasSubmittedCameraFrame = true,
        )
        assertEquals(orbitMode, fallbackFromAr)
    }

    @Test
    fun drainTrimReclaimsRetiredMaterialsAfterTrimWhileProtectingGridAndBoundsHandles() {
        data class FakeMaterial(val name: String, val nativeHandle: Long)

        val subjectMaterial = FakeMaterial("subject", nativeHandle = 0x1001L)
        val gridMaterial = FakeMaterial("grid", nativeHandle = 0x2001L)
        val boundsMaterial = FakeMaterial("bounds", nativeHandle = 0x3001L)

        val subjectEntities = mutableListOf(101)
        val gridEntities = mutableListOf(201)
        var boundsBoxEntity3d = 301
        val handleByEntity = mapOf(
            101 to longArrayOf(subjectMaterial.nativeHandle),
            201 to longArrayOf(gridMaterial.nativeHandle),
            301 to longArrayOf(boundsMaterial.nativeHandle),
        )

        val retired = mutableListOf<FakeMaterial>()
        val destroyed = mutableListOf<FakeMaterial>()
        val callOrder = mutableListOf<String>()

        fun reclaimUnusedRetiredMaterialsLikeRenderer() {
            val activeNativeObjects = HashSet<Long>()
            collectActiveRenderableMaterialHandles(
                entities = subjectEntities,
                out = activeNativeObjects,
                instanceOf = { it },
                primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
                materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
            )
            collectActiveRenderableMaterialHandles(
                entities = gridEntities,
                out = activeNativeObjects,
                instanceOf = { it },
                primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
                materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
            )
            if (boundsBoxEntity3d != 0) {
                collectActiveRenderableMaterialHandles(
                    entities = listOf(boundsBoxEntity3d),
                    out = activeNativeObjects,
                    instanceOf = { it },
                    primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
                    materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
                )
            }
            val _ = MaterialRetirementLogic.reclaimUnused(
                retired = retired,
                activeNativeObjects = activeNativeObjects,
                nativeObjectOf = { it.nativeHandle },
                onDestroy = {
                    val _ = destroyed.add(it)
                    true
                },
            )
        }

        val pendingTrim = PendingTrimSignal()
        val uploadedTextures = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = false)
        val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
        val textureLoadQueue = BuildStudioTextureLoadQueue()
        val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)
        val trimDispatcher = RenderThreadTrimDispatcher(
            pendingTrim = pendingTrim,
            postToMain = {},
            removeFromMain = {},
            isStarted = { true },
            isDestroyed = { false },
            onDrainStopped = {},
        )

        val trimHost = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = Unit

            override fun clearSceneGeometry() {
                val _ = callOrder.add("clearSubjectGeometry")
                subjectEntities.clear()
            }

            override fun flushAndWait(reason: String): Boolean = true
            override fun onBeforeDestroyTexture(texture: String) = Unit
            override fun destroyTexture(texture: String) = Unit

            override fun trimMaterials(aggressive: Boolean) {
                val _ = callOrder.add("trimMaterials:$aggressive")
                val _ = retired.addAll(listOf(subjectMaterial, gridMaterial, boundsMaterial))
            }

            override fun reclaimRetiredMaterials() {
                val _ = callOrder.add("reclaimRetiredMaterials")
                reclaimUnusedRetiredMaterialsLikeRenderer()
            }

            override fun clearStagingPool() = Unit
            override fun markSceneGeometryDirty() = Unit
            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) = Unit
        }

        val result = trimCoordinator.drainTrim(
            tier = MemoryTrimTier.AGGRESSIVE,
            host = trimHost,
            textureLoadQueue = textureLoadQueue,
            trimDispatcher = trimDispatcher,
            fromStoppedHandler = false,
        )

        assertTrue(result.completed)
        assertEquals(
            listOf("clearSubjectGeometry", "trimMaterials:true", "reclaimRetiredMaterials"),
            callOrder,
        )
        assertEquals(listOf(subjectMaterial), destroyed)
        assertTrue("Live grid material must survive AR inspector trim", gridMaterial in retired)
        assertTrue("Live bounds box material must survive AR inspector trim", boundsMaterial in retired)

        // Once floor grid and bounds box entities are destroyed, reclamation frees their materials too.
        gridEntities.clear()
        boundsBoxEntity3d = 0
        reclaimUnusedRetiredMaterialsLikeRenderer()
        assertEquals(listOf(subjectMaterial, gridMaterial, boundsMaterial), destroyed)
        assertTrue(retired.isEmpty())
    }

    @Test
    fun gpuCacheFlushReclaimsDetachedSubjectMaterialsWhileProtectingGridAndBoundsHandles() {
        data class FakeMaterial(val name: String, val nativeHandle: Long)

        val subjectMaterial = FakeMaterial("subject", nativeHandle = 0x4001L)
        val gridMaterial = FakeMaterial("grid", nativeHandle = 0x5001L)
        val boundsMaterial = FakeMaterial("bounds", nativeHandle = 0x6001L)

        val subjectEntities = mutableListOf(111)
        val gridEntities = mutableListOf(211)
        val boundsBoxEntity3d = 311
        val handleByEntity = mapOf(
            111 to longArrayOf(subjectMaterial.nativeHandle),
            211 to longArrayOf(gridMaterial.nativeHandle),
            311 to longArrayOf(boundsMaterial.nativeHandle),
        )

        val retired = mutableListOf<FakeMaterial>()
        val destroyed = mutableListOf<FakeMaterial>()
        val callOrder = mutableListOf<String>()

        val uploadedTextures = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = false)
        val textureBudgetController = BuildStudioTextureBudgetController(uploadedTextures)
        val trimCoordinator = BuildStudioTrimCoordinator(textureBudgetController)

        val trimHost = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = Unit

            override fun clearSceneGeometry() {
                val _ = callOrder.add("clearSubjectGeometry")
                subjectEntities.clear()
            }

            override fun flushAndWait(reason: String): Boolean = true
            override fun onBeforeDestroyTexture(texture: String) = Unit
            override fun destroyTexture(texture: String) = Unit

            override fun trimMaterials(aggressive: Boolean) {
                val _ = callOrder.add("trimMaterials")
                val _ = retired.addAll(listOf(subjectMaterial, gridMaterial, boundsMaterial))
            }

            override fun reclaimRetiredMaterials() {
                val _ = callOrder.add("reclaimRetiredMaterials")
                val activeNativeObjects = HashSet<Long>()
                collectActiveRenderableMaterialHandles(
                    entities = subjectEntities,
                    out = activeNativeObjects,
                    instanceOf = { it },
                    primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
                    materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
                )
                collectActiveRenderableMaterialHandles(
                    entities = gridEntities,
                    out = activeNativeObjects,
                    instanceOf = { it },
                    primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
                    materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
                )
                if (boundsBoxEntity3d != 0) {
                    collectActiveRenderableMaterialHandles(
                        entities = listOf(boundsBoxEntity3d),
                        out = activeNativeObjects,
                        instanceOf = { it },
                        primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
                        materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
                    )
                }
                val _ = MaterialRetirementLogic.reclaimUnused(
                    retired = retired,
                    activeNativeObjects = activeNativeObjects,
                    nativeObjectOf = { it.nativeHandle },
                    onDestroy = {
                        val _ = destroyed.add(it)
                        true
                    },
                )
            }

            override fun clearStagingPool() = Unit
            override fun markSceneGeometryDirty() = Unit
            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) = Unit
        }

        val result = trimCoordinator.executeGpuCacheFlush(
            flushTextures = true,
            flushGeometry = true,
            host = trimHost,
        )

        assertTrue(result.completed)
        assertEquals(
            listOf("clearSubjectGeometry", "trimMaterials", "reclaimRetiredMaterials"),
            callOrder,
        )
        assertEquals(listOf(subjectMaterial), destroyed)
        assertTrue("Live grid material must survive GPU cache flush", gridMaterial in retired)
        assertTrue("Live bounds box material must survive GPU cache flush", boundsMaterial in retired)
    }

    @Test
    fun surfaceLeaseRejectsLateCallbacksAndDeferredCreationAfterReplacement() {
        val old = Any()
        val replacement = Any()
        val lease = ArInspectorSurfaceLease<Any>()
        lease.attach(old)
        val oldGeneration = requireNotNull(lease.created(old))
        assertTrue(lease.isCurrentReady(old, oldGeneration))

        lease.attach(replacement)
        assertFalse(lease.ready)
        assertFalse(lease.isCurrentReady(old, oldGeneration))
        assertNull(lease.created(old))
        assertFalse(lease.destroyed(old))

        val replacementGeneration = requireNotNull(lease.created(replacement))
        assertTrue(lease.isCurrentReady(replacement, replacementGeneration))
        assertFalse(lease.destroyed(old))
        assertTrue(lease.isCurrentReady(replacement, replacementGeneration))

        assertTrue(lease.destroyed(replacement))
        assertFalse(lease.ready)
        assertFalse(lease.isCurrentReady(replacement, replacementGeneration))

        // A SurfaceHolder can be reused, but an old deferred create must never be replayed.
        val newGeneration = requireNotNull(lease.created(replacement))
        assertFalse(lease.isCurrentReady(replacement, replacementGeneration))
        assertTrue(lease.isCurrentReady(replacement, newGeneration))
        lease.clear()
        assertFalse(lease.isCurrentReady(replacement, newGeneration))
        assertNull(lease.currentGeneration(replacement))
    }

    @Test
    fun rendererRestoresOnlySurfacesItConcealedEvenAfterReattachment() {
        val old = Any()
        val replacement = Any()
        val lease = ArInspectorSurfaceVisibilityLease<Any>()

        assertTrue(lease.conceal(old, wasVisible = true))
        assertFalse(lease.conceal(replacement, wasVisible = false))
        assertFalse(lease.restore(replacement, isInvisible = true))
        assertTrue(lease.restore(old, isInvisible = true))
        assertFalse(lease.restore(old, isInvisible = true))

        assertTrue(lease.conceal(old, wasVisible = true))
        assertFalse(lease.restore(old, isInvisible = false))
        assertFalse(lease.restore(old, isInvisible = true))

        assertTrue(lease.conceal(old, wasVisible = true))
        lease.clear()
        assertFalse(lease.restore(old, isInvisible = true))
    }

    @Test
    fun stoppedArSessionRequiresNewFrameBeforeCameraCanRender() {
        val staleSubmittedFlagAfterStop = resolveArInspectorFramePassPolicy(
            arModeRequested = true,
            arCoreSessionActive = false,
            hasSubmittedCameraFrame = true,
        )
        assertTrue(staleSubmittedFlagAfterStop.clearSwapChain)
        assertFalse(staleSubmittedFlagAfterStop.renderCameraBackground)

        val reconnectedAwaitingFrame = resolveArInspectorFramePassPolicy(
            arModeRequested = true,
            arCoreSessionActive = true,
            hasSubmittedCameraFrame = false,
        )
        assertTrue(reconnectedAwaitingFrame.clearSwapChain)
        assertFalse(reconnectedAwaitingFrame.renderCameraBackground)
    }

    @Test
    fun cameraTeardownRetiresConsumerBeforeProducerAndStopsCameraOnGpuStall() {
        for ((backendDrained, streamFlushed) in listOf(true to true, true to false, false to false)) {
            val calls = mutableListOf<String>()
            var retired = false
            teardownArCorePassthroughLifecycle(
                hasActiveSession = true,
                hasSceneLayer = true,
                hasLightingOverride = true,
                destroySceneLayer = {
                    retired = tryRetireArInspectorCameraLayer(
                        hideLayer = { calls += "hide" },
                        backendDrained = {
                            calls += "drain"
                            backendDrained
                        },
                        destroyLayer = {
                            calls += "destroy"
                            streamFlushed
                        },
                    )
                },
                pauseAndCloseSession = { calls += "release bridge" },
                resetTrackingStatus = { calls += "tracking" },
                restoreLighting = { calls += "lighting" },
            )

            assertEquals(backendDrained && streamFlushed, retired)
            assertEquals(
                (if (backendDrained) listOf("drain", "hide", "destroy") else listOf("drain")) +
                    listOf("release bridge", "tracking", "lighting"),
                calls,
            )
        }
    }

    @Test
    fun pauseTransfersPendingGpuFlushFromCancelledFrameToSingleStoppedDrain() {
        val pending = PendingGpuCacheFlushSignal()
        var activeFrame = true
        var destroyed = false
        val dispatch = ArInspectorStoppedGpuCacheFlushDispatch(pending, { activeFrame }, { destroyed })
        val retries = ArInspectorStoppedGpuCacheFlushRetries()
        val posted = mutableListOf<Long>()
        val post: (Long) -> Boolean = { delay ->
            posted += delay
            true
        }

        pending.request(flushTextures = true, flushGeometry = false)
        dispatch.schedule(0L, post)
        assertTrue(pending.isPending)
        assertTrue(posted.isEmpty())

        // Pausing removes the only scheduled frame; transfer its work to the stopped Handler.
        activeFrame = false
        dispatch.onPause(wasPaused = false, post = post)
        assertEquals("Pause alone must schedule the abandoned frame's work", listOf(0L), posted)
        dispatch.onPause(wasPaused = true, post = post)
        dispatch.schedule(0L, post)
        assertEquals(listOf(0L), posted)
        assertTrue(dispatch.beginDrain())
        val request = requireNotNull(pending.consume())
        assertTrue(request.flushTextures)

        // Timeout rearms the original request; the ordinary bounded retry still applies.
        pending.request(request.flushTextures, request.flushGeometry, request.flushMedia)
        retries.scheduleAfterTimeout(true, false, destroyed) { dispatch.schedule(it, post) }
        assertEquals(listOf(0L, 250L), posted)

        // Resume before retry fires: callback yields to the active frame without consuming bits.
        activeFrame = true
        assertFalse(dispatch.beginDrain())
        assertTrue(pending.isPending)
        // Pause again before that frame runs: handoff must work even after the callback yielded.
        activeFrame = false
        dispatch.onPause(wasPaused = false, post = post)
        dispatch.onPause(wasPaused = true, post = post)
        assertEquals(listOf(0L, 250L, 0L), posted)
        assertTrue(dispatch.beginDrain())
        assertTrue(requireNotNull(pending.consume()).flushTextures)
        assertFalse(pending.isPending)

        destroyed = true
        pending.request(flushTextures = false, flushGeometry = true)
        dispatch.onPause(wasPaused = false, post = post)
        dispatch.cancel()
        assertFalse(dispatch.beginDrain())
        assertEquals(3, posted.size)
    }

    @Test
    fun stoppedGpuFlushDispatchAllowsRetryAfterHandlerRejectsPost() {
        val pending = PendingGpuCacheFlushSignal()
        val dispatch = ArInspectorStoppedGpuCacheFlushDispatch(pending, { false }, { false })
        pending.request(flushTextures = true, flushGeometry = false)
        var posted = 0
        var rejected = 0
        dispatch.onPause(wasPaused = false) {
            rejected++
            false
        }
        assertEquals(1, rejected)
        dispatch.schedule(0L) {
            posted++
            true
        }
        assertEquals(1, posted)
        assertTrue(dispatch.beginDrain())
        assertTrue(requireNotNull(pending.consume()).flushTextures)
    }

    @Test
    fun repeatedPausedUpdateDoesNotReviveExhaustedStoppedGpuFlush() {
        val pending = PendingGpuCacheFlushSignal()
        val dispatch = ArInspectorStoppedGpuCacheFlushDispatch(pending, { false }, { false })
        val retries = ArInspectorStoppedGpuCacheFlushRetries()
        val posted = mutableListOf<Long>()
        val post: (Long) -> Boolean = { delay ->
            posted += delay
            true
        }
        pending.request(flushTextures = true, flushGeometry = false)
        repeat(4) {
            retries.scheduleAfterTimeout(true, false, false) { dispatch.schedule(it, post) }
            assertTrue(dispatch.beginDrain())
            val request = requireNotNull(pending.consume())
            pending.request(request.flushTextures, request.flushGeometry, request.flushMedia)
        }
        retries.scheduleAfterTimeout(true, false, false) { dispatch.schedule(it, post) }
        dispatch.onPause(wasPaused = true, post = post)
        assertEquals(listOf(250L, 500L, 1_000L, 2_000L), posted)
        assertTrue(pending.isPending)
    }

    @Test
    fun stoppedGpuFlushTimeoutRearmsCoalescedWorkWithBoundedDelayedRetries() {
        val signal = PendingGpuCacheFlushSignal()
        val retries = ArInspectorStoppedGpuCacheFlushRetries()
        val delays = mutableListOf<Long>()
        signal.request(flushTextures = true, flushGeometry = false)
        val initial = requireNotNull(signal.consume())
        assertFalse(signal.isPending)

        // A timed-out stopped flush keeps all request bits pending and schedules a retry.
        repeat(6) {
            signal.request(
                flushTextures = initial.flushTextures,
                flushGeometry = initial.flushGeometry,
                flushMedia = initial.flushMedia,
            )
            retries.scheduleAfterTimeout(
                fromStoppedHandler = true,
                hasActiveFrame = false,
                destroyed = false,
                schedule = { delays += it },
            )
        }
        assertEquals(listOf(250L, 500L, 1_000L, 2_000L), delays)
        assertTrue(signal.isPending)

        // A request from a new cache invalidation resets the retry budget; do not
        // duplicate an active frame's drain or schedule after renderer destruction.
        retries.reset()
        signal.request(flushTextures = false, flushGeometry = true)
        retries.scheduleAfterTimeout(false, false, false) { delays += it }
        retries.scheduleAfterTimeout(true, true, false) { delays += it }
        retries.scheduleAfterTimeout(true, false, true) { delays += it }
        assertEquals(4, delays.size)
        retries.scheduleAfterTimeout(true, false, false) { delays += it }
        assertEquals(250L, delays.last())
        val merged = requireNotNull(signal.consume())
        assertTrue(merged.flushTextures)
        assertTrue(merged.flushGeometry)
    }

    @Test
    fun fromOfflineBuildAndWorldObjectPreservePbrAndLegacyMaterials() {
        val scene = SceneStore()
        val baseMatId = UUID.randomUUID()
        val baseTexId = UUID.randomUUID()
        val normalTexId = UUID.randomUUID()
        val specTexId = UUID.randomUUID()
        val prim = SimObject(
            localId = 700L,
            fullId = UUID.randomUUID(),
            position = Vec3(1f, 2f, 3f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            materialIds = listOf(baseMatId),
        )
        scene.putObject(prim)
        val pbrOverride = MaterialOverride(
            metallicFactor = 0.85f,
            roughnessFactor = 0.25f,
            textures = listOf(baseTexId),
        )
        scene.setLocalFaceOverride(prim.localId, 0, pbrOverride)
        val legacyMat = LegacyMaterial(
            normMap = normalTexId,
            specMap = specTexId,
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
        )
        scene.setLocalLegacyMaterial(prim.localId, 1, legacyMat)

        val baseMat = GltfMaterial(
            textures = mapOf(TextureSlot.NORMAL to normalTexId),
            metallicFactor = 0.2f,
            roughnessFactor = 0.7f,
        )
        val offlineSubject = ArSpatialSubjectAdapter.fromOfflineBuild(
            scene = scene,
            advisoryLandImpact = 2,
            title = "PBR Box",
            baseMaterialLookup = { id -> if (id == baseMatId) baseMat else null },
        )
        val capturedPrim = offlineSubject.prims.single()
        val face0Pbr = requireNotNull(capturedPrim.pbrByFace[0])
        assertEquals(0.85f, face0Pbr.metallic, 1e-4f)
        assertEquals(0.25f, face0Pbr.roughness, 1e-4f)
        assertEquals(baseTexId, face0Pbr.textures[TextureSlot.BASE_COLOR])
        assertEquals(normalTexId, face0Pbr.textures[TextureSlot.NORMAL])
        assertEquals(legacyMat, capturedPrim.legacyMaterialsByFace[1])

        val worldSubject = ArSpatialSubjectAdapter.fromWorldObject(
            scene = scene,
            targetObject = prim,
            title = "World PBR Box",
            landImpact = 2,
            baseMaterialLookup = { id -> if (id == baseMatId) baseMat else null },
        )
        val worldFace0Pbr = requireNotNull(worldSubject.prims.single().pbrByFace[0])
        assertEquals(0.85f, worldFace0Pbr.metallic, 1e-4f)
        assertEquals(0.25f, worldFace0Pbr.roughness, 1e-4f)
        assertEquals(baseTexId, worldFace0Pbr.textures[TextureSlot.BASE_COLOR])
        assertEquals(normalTexId, worldFace0Pbr.textures[TextureSlot.NORMAL])
        assertEquals(legacyMat, worldSubject.prims.single().legacyMaterialsByFace[1])
    }

    @Test
    fun prepareArInspectorPrimFacesAppliesPlanarUvsAndBindsPbrAndLegacyMaterials() {
        val baseTexId = UUID.randomUUID()
        val normalTexId = UUID.randomUUID()
        val mrTexId = UUID.randomUUID()
        val legacyNormalId = UUID.randomUUID()
        val legacySpecId = UUID.randomUUID()
        val defaultApp = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            texGen = FaceAppearance.TEX_GEN_DEFAULT,
        )
        val planarApp = defaultApp.copy(texGen = FaceAppearance.TEX_GEN_PLANAR)
        val textures = TextureEntry(default = defaultApp, faces = mapOf(0 to planarApp))
        val pbr = ResolvedPbr.resolve(
            base = GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseTexId,
                    TextureSlot.NORMAL to normalTexId,
                    TextureSlot.METALLIC_ROUGHNESS to mrTexId,
                ),
                metallicFactor = 0.9f,
                roughnessFactor = 0.2f,
            ),
            override = null,
        )
        val legacy = LegacyMaterial(
            normMap = legacyNormalId,
            specMap = legacySpecId,
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
        )
        val scale = Vec3(3.0f, 1.5f, 2.0f)
        val prim = ArSpatialRenderablePrim(
            localId = 701L,
            params = PrimParams(),
            localPosition = Vec3.ZERO,
            localRotation = Quat.IDENTITY,
            scale = scale,
            textures = textures,
            pbrByFace = mapOf(0 to pbr),
            legacyMaterialsByFace = mapOf(1 to legacy),
        )

        val prepared = prepareArInspectorPrimFaces(
            prim = prim,
            allowLit = true,
            allowExtendedPbr = true,
            allowScreenSpaceRefraction = true,
            allowLitBlend = true,
            allowLitRefraction = true,
        )
        assertTrue(prepared.size >= 6)
        val rawFace0 = PrimVolume.build(prim.params).faces.first { it.faceIndex == 0 }
        val expectedPlanarFace0 = PlanarUvProjector.projectFace(rawFace0, scale)
        val preparedFace0 = prepared.first { it.faceIndex == 0 }
        assertArrayEquals(expectedPlanarFace0.uvs, preparedFace0.meshFace.uvs, 1e-6f)
        assertEquals(baseTexId, preparedFace0.resolvedMaterial.baseTextureId)
        assertEquals(normalTexId, preparedFace0.resolvedMaterial.normalTextureId)
        assertEquals(mrTexId, preparedFace0.resolvedMaterial.mrOrSpecTextureId)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, preparedFace0.effectiveShader)

        val preparedFace1 = prepared.first { it.faceIndex == 1 }
        assertEquals(legacyNormalId, preparedFace1.resolvedMaterial.normalTextureId)
        assertEquals(legacySpecId, preparedFace1.resolvedMaterial.mrOrSpecTextureId)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, preparedFace1.effectiveShader)

        // When lit materials are unsupported, faces fall back cleanly to unlit shaders.
        val unlitPrepared = prepareArInspectorPrimFaces(
            prim = prim,
            allowLit = false,
            allowExtendedPbr = false,
            allowScreenSpaceRefraction = false,
            allowLitBlend = false,
            allowLitRefraction = false,
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            unlitPrepared.first { it.faceIndex == 0 }.effectiveShader,
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
            unlitPrepared.first { it.faceIndex == 1 }.effectiveShader,
        )

        val usages = collectArInspectorSubjectTextureUsages(
            subject = ArSpatialInspectorSubject.OfflineBuild(
                title = "PBR + Legacy",
                prims = listOf(prim),
                boundsSizeMeters = scale,
                landImpact = 1,
            ),
            deviceTier = DeviceTier.HIGH_END,
            allowLit = true,
        )
        assertTrue(TextureUsage.SRGB_COLOR in usages[baseTexId].orEmpty())
        assertTrue(TextureUsage.TANGENT_NORMAL in usages[normalTexId].orEmpty())
        assertTrue(TextureUsage.LINEAR_DATA in usages[mrTexId].orEmpty())
        assertTrue(TextureUsage.TANGENT_NORMAL in usages[legacyNormalId].orEmpty())
        assertTrue(TextureUsage.LINEAR_DATA in usages[legacySpecId].orEmpty())
    }

    @Test
    fun fromMeshUploadPreservesResolvedFaceTexturesAndDiffuseColors() {
        val texBytes0 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val tint = floatArrayOf(0.8f, 0.4f, 0.2f, 1.0f)
        val subject = ArSpatialSubjectAdapter.fromMeshUpload(
            title = "Textured Crate",
            llMeshBytes = byteArrayOf(1, 2, 3),
            boundsSizeMeters = floatArrayOf(1f, 1f, 1f),
            highTriangles = 12,
            mediumTriangles = 8,
            lowTriangles = 4,
            lowestTriangles = 2,
            resolvedFaces = listOf(
                MeshUploadEncoder.ResolvedFaceDescriptor(
                    materialKey = "wood",
                    diffuseColor = tint,
                    textureIndex = 0,
                ),
                MeshUploadEncoder.ResolvedFaceDescriptor(
                    materialKey = "trim",
                    diffuseColor = floatArrayOf(1f, 1f, 1f, 1f),
                    textureIndex = -1,
                ),
            ),
            embeddedTextures = listOf(texBytes0),
        )

        val expectedTexId = ArSpatialSubjectAdapter.syntheticMeshUploadTextureId(0)
        assertEquals(expectedTexId, subject.faceTextureIds[0])
        assertNull(subject.faceTextureIds[1])
        assertArrayEquals(texBytes0, subject.embeddedTextureBytesById[expectedTexId])

        val face0App = resolveArInspectorMeshFaceAppearance(subject, faceIndex = 0)
        assertEquals(expectedTexId, face0App.textureId)
        assertArrayEquals(tint, face0App.color, 1e-5f)

        val face1App = resolveArInspectorMeshFaceAppearance(subject, faceIndex = 1)
        assertEquals(FaceAppearance.NULL_ID, face1App.textureId)

        val usages = collectArInspectorSubjectTextureUsages(
            subject = subject,
            deviceTier = DeviceTier.STANDARD,
            allowLit = true,
        )
        assertEquals(setOf(TextureUsage.SRGB_COLOR), usages[expectedTexId])
    }
}
