package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kNativeDecoder
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.SnapshotAttachment
import app.linkpoint.viewer.data.SnapshotQuat
import app.linkpoint.viewer.data.SnapshotVec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.math.sqrt

class OfflineDressingRoomRendererTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun evaluateDressingRoomPreFlightHandlesVulkanGles3Gles2AndInitError() {
        val noVulkan = VulkanCapabilityInfo(
            supported = false,
            hardwareLevel = -1,
            sdkInt = 34,
        )
        val okDecision = evaluateDressingRoomPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = null,
        )
        assertTrue(okDecision.isFilamentSupported)

        val unsupportedDecision = evaluateDressingRoomPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 2,
            glesMinor = 0,
            filamentInitError = null,
        )
        assertFalse(unsupportedDecision.isFilamentSupported)
        assertNotNull(unsupportedDecision.fallbackReason)

        val erroredDecision = evaluateDressingRoomPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = IllegalStateException("EGL init failed"),
        )
        assertFalse(erroredDecision.isFilamentSupported)
        assertNotNull(erroredDecision.fallbackReason)
    }

    @Test
    fun cameraStateOrbitsClampsPitchAndZoomAndResetsCleanly() {
        val initial = DressingRoomCameraState()
        val initialEye = initial.eyePosition()
        assertTrue(initialEye.z > 0f)

        val pitchedUp = initial.orbit(deltaX = 50f, deltaY = 10_000f)
        assertTrue(pitchedUp.pitchDeg <= DressingRoomCameraState.MAX_PITCH_DEG + 1e-4f)

        val pitchedDown = pitchedUp.orbit(deltaX = 0f, deltaY = -20_000f)
        assertTrue(pitchedDown.pitchDeg >= DressingRoomCameraState.MIN_PITCH_DEG - 1e-4f)

        val zoomedIn = initial.zoom(100f)
        assertEquals(DressingRoomCameraState.MIN_DISTANCE_METERS, zoomedIn.distanceMeters, 1e-4f)

        val zoomedOut = initial.zoom(0.01f)
        assertEquals(DressingRoomCameraState.MAX_DISTANCE_METERS, zoomedOut.distanceMeters, 1e-4f)

        val invalidZoom = initial.zoom(Float.NaN)
        assertEquals(initial.distanceMeters, invalidZoom.distanceMeters, 1e-5f)
    }

    @Test
    fun poseAndLightingPresetsExposeValidRigOverridesAndStudioLighting() {
        assertTrue(DressingRoomPosePreset.NEUTRAL.resolveBoneOverrides().isEmpty())
        for (preset in DressingRoomPosePreset.entries) {
            val overrides = preset.resolveBoneOverrides()
            if (preset != DressingRoomPosePreset.NEUTRAL) {
                assertTrue("Pose ${preset.name} should provide bone overrides", overrides.isNotEmpty())
            }
        }

        for (light in DressingRoomLightingPreset.entries) {
            assertEquals(3, light.keyDirection.size)
            assertEquals(3, light.fillDirection.size)
            assertEquals(3, light.rimDirection.size)
            assertEquals(4, light.backdropRgba.size)
            assertTrue(light.keyIntensity > 0f)
            assertTrue(light.fillIntensity > 0f)
            assertTrue(light.rimIntensity > 0f)
            val keyLen = sqrt(
                light.keyDirection[0] * light.keyDirection[0] +
                    light.keyDirection[1] * light.keyDirection[1] +
                    light.keyDirection[2] * light.keyDirection[2],
            )
            assertEquals(1f, keyLen, 0.05f)
        }
    }

    @Test
    fun assetLoaderAuditsAndLoadsCachedAssetsStrictlyFromDiskWithoutGridSwitching() {
        val cache = AssetCacheManager(tempFolder.newFolder("asset_cache"), initialGridKey = "agni")
        val cachedTexId = UUID.randomUUID()
        val missingTexId = UUID.randomUUID()
        val missingMeshId = UUID.randomUUID()
        val missingMatId = UUID.randomUUID()

        // Encode a tiny 4x4 RGBA J2K texture into grid "aditi", then switch active grid back to "agni".
        val rgba = ByteArray(4 * 4 * 4) { 0x7F.toByte() }
        val j2kBytes = J2kEncoder.encode(width = 4, height = 4, components = 4, pixels = rgba).bytes
        val _ = cache.switchGrid("aditi")
        cache.textures.put("tex_$cachedTexId", j2kBytes)
        val _ = cache.switchGrid("agni")
        assertEquals("agni", cache.activeGridKey())

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "aditi",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            visualParams = ByteArray(0),
            bakedSlotTextures = mapOf(
                AvatarTextureSlots.HEAD_BAKED to cachedTexId,
                AvatarTextureSlots.UPPER_BAKED to missingTexId,
            ),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 100L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = missingMeshId,
                    sculptType = 5,
                    textureEntryBytes = TextureEntry(
                        default = FaceAppearance(
                            textureId = FaceAppearance.NULL_ID,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = emptyMap(),
                    ).serialize(),
                    materialIds = listOf(missingMatId),
                    primParams = PrimParams(),
                ),
            ),
        )

        // Active grid must remain "agni" after reading from "aditi".
        val audit = OfflineDressingRoomAssetLoader.auditSnapshot(snapshot, "aditi", cache)
        assertEquals("agni", cache.activeGridKey())
        assertEquals(1, audit.totalMeshes)
        assertEquals(0, audit.cachedMeshes)
        assertEquals(2, audit.totalTextures)
        assertEquals(1, audit.cachedTextures)
        assertEquals(1, audit.totalMaterials)
        assertEquals(0, audit.cachedMaterials)
        assertTrue(audit.hasMissingAssets)
        assertEquals(1, audit.totalCached)

        val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(snapshot, "aditi", cache, maxTextureDim = 64)
        assertEquals("agni", cache.activeGridKey())
        assertEquals(1, loaded.textures.size)
        assertNotNull(loaded.textures[cachedTexId])
        assertEquals(4, loaded.textures[cachedTexId]?.width)
        assertEquals(4, loaded.textures[cachedTexId]?.height)

        // Reading a snapshot scoped to "agni" must not see "aditi"'s cached texture.
        val agniAudit = OfflineDressingRoomAssetLoader.auditSnapshot(snapshot.copy(gridKey = "agni"), "agni", cache)
        assertEquals(0, agniAudit.cachedTextures)
    }

    @Test
    fun evaluateDressingRoomPreFlightHonorsBackendPreferencesAndVulkanAutoFallback() {
        val vulkanCapable = VulkanCapabilityInfo(
            supported = true,
            major = 1,
            minor = 3,
            patch = 0,
            hardwareLevel = 1,
            sdkInt = 34,
            gpuRenderer = "Adreno (TM) 740",
        )

        val autoVulkan = evaluateDressingRoomPreFlight(
            vulkanCapability = vulkanCapable,
            glesMajor = 3,
            glesMinor = 2,
            requestedBackend = RenderEngineBackend.FILAMENT,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = false,
        )
        assertTrue(autoVulkan.isFilamentSupported)
        assertEquals(FilamentBackendApi.VULKAN, autoVulkan.activeFilamentApi)
        assertNull(autoVulkan.fallbackReason)

        val glesPreference = evaluateDressingRoomPreFlight(
            vulkanCapability = vulkanCapable,
            glesMajor = 3,
            glesMinor = 2,
            requestedBackend = RenderEngineBackend.FILAMENT,
            filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = false,
        )
        assertTrue(glesPreference.isFilamentSupported)
        assertEquals(FilamentBackendApi.OPENGL_ES, glesPreference.activeFilamentApi)

        val vulkanCrashFallback = evaluateDressingRoomPreFlight(
            vulkanCapability = vulkanCapable,
            glesMajor = 3,
            glesMinor = 2,
            requestedBackend = RenderEngineBackend.FILAMENT,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
        )
        assertTrue(vulkanCrashFallback.isFilamentSupported)
        assertEquals(FilamentBackendApi.OPENGL_ES, vulkanCrashFallback.activeFilamentApi)
        assertNotNull(vulkanCrashFallback.fallbackReason)

        val legacyGlesBackend = evaluateDressingRoomPreFlight(
            vulkanCapability = vulkanCapable,
            glesMajor = 3,
            glesMinor = 2,
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = false,
        )
        assertFalse(legacyGlesBackend.isFilamentSupported)
        assertEquals(RenderEngineBackend.OPENGL_ES, legacyGlesBackend.activeBackend)
    }

    @Test
    fun assetLoaderUsesWaveletDiscardLevelsEnforcesConstrainedTierLimitsAndRejectsOversizedStreams() {
        val cache = AssetCacheManager(tempFolder.newFolder("tier_cache"), initialGridKey = "agni")
        val constrainedTier = TextureMemoryTier.fromDeviceTier(DeviceTier.CONSTRAINED)
        assertEquals(256, constrainedTier.maxDimension)
        assertEquals(4L * 1024 * 1024, constrainedTier.maxSourcePixels)

        val texId = UUID.randomUUID()
        // Encode a 512x512 RGBA J2K texture so constrained 256px tier requires discardLevels = 1.
        val pixels = ByteArray(512 * 512 * 4) { 0x60.toByte() }
        val j2kBytes = J2kEncoder.encode(width = 512, height = 512, components = 4, pixels = pixels).bytes
        assertEquals(1, J2kHeader.discardLevelsFor(j2kBytes, constrainedTier.maxDimension))
        cache.textures.put("tex_$texId", j2kBytes)

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            visualParams = ByteArray(0),
            bakedSlotTextures = mapOf(AvatarTextureSlots.HEAD_BAKED to texId),
            attachments = emptyList(),
        )

        var observedDiscardLevels = -1
        var observedMaxSourcePixels = -1L
        val previousNative = J2kDecoder.currentNativeDecoder()
        try {
            J2kDecoder.installNativeDecoder(
                J2kNativeDecoder { _, discardLevels, maxSourcePixels ->
                    observedDiscardLevels = discardLevels
                    observedMaxSourcePixels = maxSourcePixels
                    null // delegate to pure-Kotlin decoder
                },
            )
            val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
                snapshot = snapshot,
                gridKey = "agni",
                assetCacheManager = cache,
                maxTextureDim = constrainedTier.maxDimension,
                maxSourcePixels = constrainedTier.maxSourcePixels,
            )
            assertEquals(1, observedDiscardLevels)
            assertEquals(constrainedTier.maxSourcePixels, observedMaxSourcePixels)
            val tex = loaded.textures[texId]
            assertNotNull(tex)
            assertTrue("Expected constrained texture width <= 256, got ${tex?.width}", (tex?.width ?: 999) <= 256)
            assertTrue("Expected constrained texture height <= 256, got ${tex?.height}", (tex?.height ?: 999) <= 256)

            // Releasing CPU textures after GPU upload drops all heap RGBA buffers while keeping audit/meshes/materials.
            val released = loaded.withoutCpuTextures()
            assertTrue(released.textures.isEmpty())
            assertEquals(loaded.audit, released.audit)
        } finally {
            J2kDecoder.installNativeDecoder(previousNative)
        }

        // Oversized codestreams above maxSourcePixels must be rejected before decoding.
        val rejected = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = snapshot,
            gridKey = "agni",
            assetCacheManager = cache,
            maxTextureDim = constrainedTier.maxDimension,
            maxSourcePixels = 64L * 64L,
        )
        assertTrue(rejected.textures.isEmpty())
        assertEquals(0, rejected.audit.cachedTextures)
    }

    @Test
    fun frameSchedulerRendersOnlyWhenDirtyAndPacesActiveGestures() {
        var postedCallbacks = 0
        var removedCallbacks = 0
        val scheduler = DressingRoomFrameScheduler(
            postFrameCallback = { postedCallbacks++ },
            removeFrameCallback = { removedCallbacks++ },
        )
        val vsync60 = AdaptiveVSyncController().resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(),
            deviceTier = DeviceTier.STANDARD,
        )

        scheduler.onStarted()
        scheduler.onSurfaceReady()
        assertEquals(1, postedCallbacks)
        assertTrue(scheduler.isFrameCallbackScheduled)

        var renderedFrames = 0
        var lastFlags = listOf<Boolean>()
        val firstRendered = scheduler.onDoFrame(1_000_000_000L, vsync60) { l, p, s, c, sf ->
            renderedFrames++
            lastFlags = listOf(l, p, s, c, sf)
            true
        }
        assertTrue(firstRendered)
        assertEquals(1, renderedFrames)
        assertEquals(listOf(true, true, false, true, true), lastFlags)
        assertFalse(scheduler.isAnyDirty)
        assertFalse(scheduler.isFrameCallbackScheduled)
        assertEquals(1, postedCallbacks)

        // Idle doFrame must neither submit a frame nor repost Choreographer.
        val idleRendered = scheduler.onDoFrame(1_016_666_666L, vsync60) { _, _, _, _, _ ->
            renderedFrames++
            true
        }
        assertFalse(idleRendered)
        assertEquals(1, renderedFrames)
        assertEquals(1, postedCallbacks)

        // Each dirty source schedules exactly one render and returns to idle.
        val dirtyTriggers: List<Pair<() -> Unit, List<Boolean>>> = listOf(
            { scheduler.markCameraDirty() } to listOf(false, false, false, true, false),
            { scheduler.markPoseDirty() } to listOf(false, true, false, false, false),
            { scheduler.markLightingDirty() } to listOf(true, false, false, false, false),
            { scheduler.markSurfaceDirty() } to listOf(false, false, false, true, true),
            { scheduler.markSceneDirty() } to listOf(false, false, true, false, false),
        )
        var nowNs = 2_000_000_000L
        for ((trigger, expectedFlags) in dirtyTriggers) {
            val prevPosts = postedCallbacks
            val prevFrames = renderedFrames
            trigger()
            assertEquals(prevPosts + 1, postedCallbacks)
            assertTrue(scheduler.isFrameCallbackScheduled)
            val didRender = scheduler.onDoFrame(nowNs, vsync60) { l, p, s, c, sf ->
                renderedFrames++
                lastFlags = listOf(l, p, s, c, sf)
                true
            }
            assertTrue(didRender)
            assertEquals(prevFrames + 1, renderedFrames)
            assertEquals(expectedFlags, lastFlags)
            assertFalse(scheduler.isAnyDirty)
            assertFalse(scheduler.isFrameCallbackScheduled)
            nowNs += 50_000_000L
        }

        // Constrained tier (30 FPS cap on 120 Hz display) paces rapid gesture frames without dropping dirty state.
        val vsyncConstrained30 = AdaptiveVSyncController().resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 120f,
            power = DevicePowerState(),
            deviceTier = DeviceTier.CONSTRAINED,
        )
        scheduler.markCameraDirty()
        val beforePacedFrames = renderedFrames
        // Only 8 ms after previous frame -> must defer and repost callback.
        val deferred = scheduler.onDoFrame(nowNs - 50_000_000L + 8_000_000L, vsyncConstrained30) { _, _, _, _, _ ->
            renderedFrames++
            true
        }
        assertFalse(deferred)
        assertEquals(beforePacedFrames, renderedFrames)
        assertTrue(scheduler.cameraDirty)
        assertTrue(scheduler.isFrameCallbackScheduled)

        // 40 ms after previous frame -> eligible to render and return to idle.
        val pacedRendered = scheduler.onDoFrame(nowNs - 50_000_000L + 40_000_000L, vsyncConstrained30) { _, _, _, _, _ ->
            renderedFrames++
            true
        }
        assertTrue(pacedRendered)
        assertEquals(beforePacedFrames + 1, renderedFrames)
        assertFalse(scheduler.isAnyDirty)
        assertFalse(scheduler.isFrameCallbackScheduled)

        // Portrait capture renders synchronously even when idle.
        val captureRendered = scheduler.renderForCapture(nowNs + 100_000_000L) { _, _, _, _, _ ->
            renderedFrames++
            true
        }
        assertTrue(captureRendered)
        assertEquals(beforePacedFrames + 2, renderedFrames)

        scheduler.markCameraDirty()
        scheduler.onSurfaceDestroyed()
        assertEquals(1, removedCallbacks)
        assertFalse(scheduler.isFrameCallbackScheduled)
    }

    @Test
    fun rendererImplementsRenderMemoryTrimmableAndScalesGpuTextureCapByTier() {
        assertTrue(RenderMemoryTrimmable::class.java.isAssignableFrom(OfflineDressingRoomRenderer::class.java))
        assertTrue(maxOfflineGpuTexturesForTier(DeviceTier.CONSTRAINED) < maxOfflineGpuTexturesForTier(DeviceTier.STANDARD))
        assertTrue(maxOfflineGpuTexturesForTier(DeviceTier.STANDARD) < maxOfflineGpuTexturesForTier(DeviceTier.HIGH_END))
    }
}
