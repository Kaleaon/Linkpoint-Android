package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kException
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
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
import app.linkpoint.viewer.ui.handleDressingRoomTrimEvent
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
    fun textureBudgetResolvesConstrainedLimitsAndPreservesStandardAndHighEndFidelity() {
        val constrained = DressingRoomTextureBudget.forDeviceTier(DeviceTier.CONSTRAINED)
        assertEquals(256, constrained.maxTextureDim)
        assertEquals(TextureMemoryTier.CONSTRAINED.maxSourcePixels, constrained.maxSourcePixels)
        assertEquals(TextureMemoryTier.CONSTRAINED.maxDecodedCacheBytes, constrained.maxDecodedBytes)

        val standard = DressingRoomTextureBudget.forDeviceTier(DeviceTier.STANDARD)
        assertEquals(512, standard.maxTextureDim)
        assertEquals(TextureMemoryTier.STANDARD.maxSourcePixels, standard.maxSourcePixels)
        assertEquals(TextureMemoryTier.STANDARD.maxDecodedCacheBytes, standard.maxDecodedBytes)

        val highEnd = DressingRoomTextureBudget.forDeviceTier(DeviceTier.HIGH_END)
        assertEquals(512, highEnd.maxTextureDim)
        assertEquals(TextureMemoryTier.STANDARD.maxSourcePixels, highEnd.maxSourcePixels)
        assertEquals(TextureMemoryTier.STANDARD.maxDecodedCacheBytes, highEnd.maxDecodedBytes)
    }

    @Test
    fun constrainedAssetLoadUsesDiscardLevelsEnforcesMaxSourcePixelsAndCapsDecodedBytesWithPriority() {
        val cache = AssetCacheManager(tempFolder.newFolder("constrained_cache"), initialGridKey = "agni")
        val bomTexId = UUID.randomUUID()
        val attachDiffuseId = UUID.randomUUID()
        val pbrNormalId = UUID.randomUUID()
        val matId = UUID.randomUUID()

        // Create a real 512x512 J2K codestream so J2kHeader.discardLevelsFor(bytes, 256) returns 1.
        val solid512 = ByteArray(512 * 512 * 4) { 0x40.toByte() }
        val j2k512 = J2kEncoder.encode(width = 512, height = 512, components = 4, pixels = solid512).bytes
        assertEquals(1, J2kHeader.discardLevelsFor(j2k512, 256))
        assertEquals(0, J2kHeader.discardLevelsFor(j2k512, 512))

        val gltfJson = """{"materials":[{"pbrMetallicRoughness":{"baseColorFactor":[1,1,1,1]},"normalTexture":{"index":0}}],"textures":[{"source":0}],"images":[{"uri":"$pbrNormalId"}]}"""
        val escapedGltfJson = gltfJson.replace("\\", "\\\\").replace("'", "\\'")
        val matAssetBytes = "{'version':'1.1','type':'GLTF 2.0','data':'$escapedGltfJson'}".toByteArray(Charsets.UTF_8)

        cache.textures.put("tex_$bomTexId", j2k512)
        cache.textures.put("tex_$attachDiffuseId", j2k512)
        cache.textures.put("tex_$pbrNormalId", j2k512)
        cache.gltfAssets.put("mat_$matId", matAssetBytes)

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            bakedSlotTextures = mapOf(AvatarTextureSlots.HEAD_BAKED to bomTexId),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 200L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = null,
                    sculptType = 0,
                    textureEntryBytes = TextureEntry(
                        default = FaceAppearance(
                            textureId = attachDiffuseId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = emptyMap(),
                    ).serialize(),
                    materialIds = listOf(matId),
                    primParams = PrimParams(),
                ),
            ),
        )

        val recordedDiscards = ArrayList<Int>()
        val recordedMaxPixels = ArrayList<Long>()
        val prevNative = J2kDecoder.currentNativeDecoder()
        try {
            // Spy via pluggable native backend to observe exact discardLevels and maxSourcePixels
            // passed to J2kDecoder.decode without mutating production code.
            J2kDecoder.installNativeDecoder(
                J2kNativeDecoder { bytes, discardLevels, maxSourcePixels ->
                    val _ = recordedDiscards.add(discardLevels)
                    val _ = recordedMaxPixels.add(maxSourcePixels)
                    val (w, h) = J2kHeader.size(bytes) ?: error("Invalid J2K header")
                    if (w.toLong() * h.toLong() > maxSourcePixels) {
                        throw J2kException("Exceeds maxSourcePixels")
                    }
                    val outW = (w shr discardLevels).coerceAtLeast(1)
                    val outH = (h shr discardLevels).coerceAtLeast(1)
                    J2kImage(
                        width = outW,
                        height = outH,
                        components = 4,
                        data = ByteArray(outW * outH * 4) { 0x7F.toByte() },
                    )
                },
            )

            val budget = DressingRoomTextureBudget.forDeviceTier(DeviceTier.CONSTRAINED)
            // Cap decoded bytes to fit exactly 2 textures at 256x256 RGBA8 (2 * 256 KiB = 512 KiB).
            val twoTexturesBudget = 2L * 256L * 256L * 4L
            val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
                snapshot = snapshot,
                gridKey = "agni",
                assetCacheManager = cache,
                maxTextureDim = budget.maxTextureDim,
                maxSourcePixels = budget.maxSourcePixels,
                maxDecodedBytes = twoTexturesBudget,
            )

            assertEquals(2, loaded.textures.size)
            assertTrue("BoM texture must be prioritized first", bomTexId in loaded.textures)
            assertTrue("Attachment diffuse must be prioritized before PBR normal", attachDiffuseId in loaded.textures)
            assertFalse("PBR normal map must be skipped once byte budget is reached", pbrNormalId in loaded.textures)
            assertTrue("Non-essential PBR texture ID must be tracked", pbrNormalId in loaded.nonEssentialPbrTextureIds)
            assertFalse("BoM texture must not be marked non-essential PBR", bomTexId in loaded.nonEssentialPbrTextureIds)
            assertEquals(listOf(1, 1), recordedDiscards)
            assertEquals(
                listOf(TextureMemoryTier.CONSTRAINED.maxSourcePixels, TextureMemoryTier.CONSTRAINED.maxSourcePixels),
                recordedMaxPixels,
            )
            val totalDecodedBytes = loaded.textures.values.sumOf { td -> td.levels.sumOf { it.size.toLong() } }
            assertTrue(totalDecodedBytes <= twoTexturesBudget)
            assertTrue(totalDecodedBytes <= TextureMemoryTier.CONSTRAINED.maxDecodedCacheBytes)
            for (tex in loaded.textures.values) {
                assertEquals(256, tex.width)
                assertEquals(256, tex.height)
            }

            // Verify maxSourcePixels enforcement rejects oversized textures cleanly.
            val rejected = OfflineDressingRoomAssetLoader.loadDecodedAssets(
                snapshot = snapshot,
                gridKey = "agni",
                assetCacheManager = cache,
                maxTextureDim = budget.maxTextureDim,
                maxSourcePixels = 64L * 64L,
                maxDecodedBytes = budget.maxDecodedBytes,
            )
            assertTrue("Oversized 512x512 textures must be rejected when exceeding maxSourcePixels", rejected.textures.isEmpty())
        } finally {
            J2kDecoder.installNativeDecoder(prevNative)
        }
    }

    @Test
    fun withoutTextureBuffersReleasesJvmRgbaBuffersWhileKeepingMetadata() {
        val texId = UUID.randomUUID()
        val pbrId = UUID.randomUUID()
        val loaded = OfflineDecodedOutfitAssets(
            audit = DressingRoomAssetAudit(totalTextures = 1, cachedTextures = 1),
            meshes = emptyMap(),
            materials = emptyMap(),
            textures = mapOf(
                texId to app.linkpoint.core.image.TextureData(
                    width = 64,
                    height = 64,
                    hasAlpha = true,
                    levels = listOf(ByteArray(64 * 64 * 4)),
                    isTopDown = true,
                ),
            ),
            nonEssentialPbrTextureIds = setOf(pbrId),
        )
        assertEquals(1, loaded.textures.size)

        var retained: OfflineDecodedOutfitAssets? = loaded.withoutTextureBuffers()
        assertNotNull(retained)
        assertTrue("CPU RGBA8 texture buffers must be empty after GPU upload", retained!!.textures.isEmpty())
        assertEquals(loaded.audit, retained.audit)
        assertEquals(setOf(pbrId), retained.nonEssentialPbrTextureIds)

        // Simulating destroy() clears retained decodedAssets completely.
        retained = null
        assertNull(retained)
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

    @Test
    fun framePacerIsIdleWhenCleanCapsConstrainedTo30FpsAndRendersBeforeCapture() {
        var scheduledCount = 0
        var cancelledCount = 0
        var renderedFrames = 0
        val pacer = DressingRoomFramePacer(
            capTo30Fps = true,
            scheduleFrame = { scheduledCount++ },
            cancelFrame = { cancelledCount++ },
        )

        // Initial attach marks dirty and schedules exactly one frame.
        pacer.markDirty(started = true, destroyed = false)
        assertEquals(1, scheduledCount)
        assertTrue(pacer.isFrameDirty)

        // Duplicate dirty marks while already scheduled must not double-post Choreographer.
        pacer.markDirty(started = true, destroyed = false)
        assertEquals(1, scheduledCount)

        // First doFrame renders the initial scene and does NOT re-post when clean.
        val t0 = 1_000_000_000L
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = t0,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(1, renderedFrames)
        assertFalse(pacer.isFrameDirty)
        assertFalse(pacer.isFrameScheduled)
        assertEquals(1, scheduledCount)

        // Calling doFrame while clean submits 0 frames and schedules 0 callbacks.
        assertFalse(
            pacer.onDoFrame(
                frameTimeNanos = t0 + 16_666_667L,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(1, renderedFrames)
        assertEquals(1, scheduledCount)

        // Active camera gesture 16.6 ms later (60 Hz vsync) on CONSTRAINED must throttle to 30 FPS.
        pacer.markDirty(started = true, destroyed = false)
        assertEquals(2, scheduledCount)
        assertFalse(
            pacer.onDoFrame(
                frameTimeNanos = t0 + 16_666_667L,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(1, renderedFrames)
        assertTrue("Throttled dirty frame must reschedule for next vsync", pacer.isFrameScheduled)
        assertEquals(3, scheduledCount)

        // At 33.3 ms (30 FPS interval), the throttled frame renders and then goes idle again.
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = t0 + 33_333_334L,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(2, renderedFrames)
        assertFalse(pacer.isFrameDirty)
        assertFalse(pacer.isFrameScheduled)

        // Portrait capture when frameDirty == false must force 1 frame before invoking capture.
        var captureInvoked = false
        var captureCancelled = false
        pacer.requestPostRenderCapture(
            started = true,
            destroyed = false,
            onRendered = { captureInvoked = true },
            onCancelled = { captureCancelled = true },
        )
        assertTrue(pacer.isFrameDirty)
        assertTrue(pacer.isFrameScheduled)
        assertFalse(captureInvoked)

        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = t0 + 70_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(3, renderedFrames)
        assertTrue("PixelCopy callback must fire immediately after rendered frame", captureInvoked)
        assertFalse(captureCancelled)
        assertFalse(pacer.isFrameScheduled)

        // Pending capture cancelled on destroy invokes onCancelled so UI does not stall.
        var destroyedCaptureCancelled = false
        pacer.requestPostRenderCapture(
            started = true,
            destroyed = false,
            onRendered = {},
            onCancelled = { destroyedCaptureCancelled = true },
        )
        pacer.cancelAll()
        assertTrue(destroyedCaptureCancelled)
        assertEquals(1, cancelledCount)
    }

    @Test
    fun renderProfileEnablesDynamicResolutionAnd30FpsCapOnlyOnConstrained() {
        val constrainedHw = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = true,
        )
        assertTrue(constrainedHw.capTo30Fps)
        assertTrue(constrainedHw.resolutionProfile.enabled)
        assertTrue(constrainedHw.resolutionProfile.minScale < 1.0f)

        val constrainedSw = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = false,
        )
        assertTrue(constrainedSw.capTo30Fps)
        assertFalse("Software OpenGL ES must keep dynamic resolution disabled", constrainedSw.resolutionProfile.enabled)

        val standard = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        assertFalse(standard.capTo30Fps)
        assertFalse(standard.resolutionProfile.enabled)

        val highEnd = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
        )
        assertFalse(highEnd.capTo30Fps)
        assertFalse(highEnd.resolutionProfile.enabled)
    }

    @Test
    fun trimEventHandlerDispatchesNormalTrimAndTriggers2DFallbackOnAggressiveTrim() {
        val normalTiers = ArrayList<MemoryTrimTier>()
        var destroyedCount = 0
        var force2DFallback = false

        handleDressingRoomTrimEvent(
            tier = MemoryTrimTier.NORMAL,
            onNormalTrim = { val _ = normalTiers.add(it) },
            onAggressiveTrim = {
                destroyedCount++
                force2DFallback = true
            },
        )
        assertEquals(listOf(MemoryTrimTier.NORMAL), normalTiers)
        assertEquals(0, destroyedCount)
        assertFalse(force2DFallback)

        handleDressingRoomTrimEvent(
            tier = MemoryTrimTier.AGGRESSIVE,
            onNormalTrim = { val _ = normalTiers.add(it) },
            onAggressiveTrim = {
                destroyedCount++
                force2DFallback = true
            },
        )
        assertEquals(1, normalTiers.size)
        assertEquals(1, destroyedCount)
        assertTrue("Aggressive trim must destroy 3D renderer and enable 2D fallback", force2DFallback)
    }
}
