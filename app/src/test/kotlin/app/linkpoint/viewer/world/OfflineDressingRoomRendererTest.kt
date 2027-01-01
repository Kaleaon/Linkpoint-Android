package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kException
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.J2kNativeDecoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedAlphaKind
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.TextureTransformOverride
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.SnapshotAttachment
import app.linkpoint.viewer.data.SnapshotQuat
import app.linkpoint.viewer.data.SnapshotVec3
import app.linkpoint.viewer.ui.handleDressingRoomTrimEvent
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID
import kotlin.math.PI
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
    fun assetLoaderCanonicalizesCustomOpenSimGridForCanonicalAndLegacyRawKeySnapshotsWithStrictIsolation() {
        val cache = AssetCacheManager(tempFolder.newFolder("custom_grid_cache"), initialGridKey = "agni")
        val primaryGrid = Grid(
            key = LoginClient.customGridKey(
                loginUrl = "http://mygrid.opensim.example:8002/",
                gridNick = "My OpenSim",
            ),
            label = "My OpenSim",
            loginUrl = "http://mygrid.opensim.example:8002/",
        )
        val secondaryGrid = Grid(
            key = LoginClient.customGridKey(
                loginUrl = "http://second.opensim.example:9000/",
                gridNick = "Second OpenSim",
            ),
            label = "Second OpenSim",
            loginUrl = "http://second.opensim.example:9000/",
        )
        val primaryCanonical = GridCacheKey.fromGrid(primaryGrid)
        val secondaryCanonical = GridCacheKey.fromGrid(secondaryGrid)
        assertFalse("Raw custom key must differ from canonical GridCacheKey", primaryGrid.key == primaryCanonical)
        assertFalse("Distinct custom grids must not share a cache namespace", primaryCanonical == secondaryCanonical)

        val cachedTexId = UUID.randomUUID()
        val missingTexId = UUID.randomUUID()
        val cachedMeshId = UUID.randomUUID()
        val cachedMatId = UUID.randomUUID()
        val cachedAnimId = UUID.randomUUID()

        val rgba = ByteArray(4 * 4 * 4) { 0x60.toByte() }
        val j2kBytes = J2kEncoder.encode(width = 4, height = 4, components = 4, pixels = rgba).bytes
        val _ = cache.switchGrid(primaryCanonical)
        cache.textures.put("tex_$cachedTexId", j2kBytes)
        cache.meshesAssets.put("mesh_$cachedMeshId", byteArrayOf(1, 2, 3, 4))
        cache.meshesAssets.put("anim_$cachedAnimId", byteArrayOf(5, 6, 7, 8))
        cache.gltfAssets.put("mat_$cachedMatId", "{}".toByteArray(Charsets.UTF_8))
        val _ = cache.switchGrid("agni")
        assertEquals("agni", cache.activeGridKey())

        val configuredGrids = listOf(primaryGrid, secondaryGrid)
        val configuredResolver: (String) -> String = { rawKey ->
            val clean = rawKey.trim()
            val match = configuredGrids.firstOrNull { it.key.trim().equals(clean, ignoreCase = true) }
            when {
                clean.isEmpty() -> GridCacheKey.DEFAULT
                match != null -> GridCacheKey.fromGrid(match)
                else -> GridCacheKey.sanitize(clean)
            }
        }

        val canonicalSnapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = primaryCanonical,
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
                    localId = 200L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = cachedMeshId,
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
                    materialIds = listOf(cachedMatId),
                    primParams = PrimParams(),
                ),
            ),
        )

        // 1. Canonical snapshot audits and decodes cached custom grid assets without switching active grid.
        val canonicalAudit = OfflineDressingRoomAssetLoader.auditSnapshot(
            snapshot = canonicalSnapshot,
            gridKey = primaryCanonical,
            assetCacheManager = cache,
            gridCacheKeyResolver = configuredResolver,
        )
        assertEquals("agni", cache.activeGridKey())
        assertEquals(1, canonicalAudit.cachedMeshes)
        assertEquals(1, canonicalAudit.cachedMaterials)
        assertEquals(1, canonicalAudit.cachedTextures)
        assertEquals(2, canonicalAudit.totalTextures)

        val canonicalLoaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = canonicalSnapshot,
            gridKey = primaryCanonical,
            assetCacheManager = cache,
            maxTextureDim = 64,
            gridCacheKeyResolver = configuredResolver,
        )
        assertEquals("agni", cache.activeGridKey())
        assertEquals(1, canonicalLoaded.textures.size)
        assertNotNull(canonicalLoaded.textures[cachedTexId])

        // 2. Legacy snapshot persisted with raw custom-<slug>-<8-hex> key resolves to GridCacheKey.fromGrid.
        val legacySnapshot = canonicalSnapshot.copy(gridKey = primaryGrid.key)
        val legacyAudit = OfflineDressingRoomAssetLoader.auditSnapshot(
            snapshot = legacySnapshot,
            gridKey = primaryCanonical,
            assetCacheManager = cache,
            gridCacheKeyResolver = configuredResolver,
        )
        assertEquals("agni", cache.activeGridKey())
        assertEquals(1, legacyAudit.cachedMeshes)
        assertEquals(1, legacyAudit.cachedMaterials)
        assertEquals(1, legacyAudit.cachedTextures)

        val legacyLoaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = legacySnapshot,
            gridKey = primaryCanonical,
            assetCacheManager = cache,
            maxTextureDim = 64,
            gridCacheKeyResolver = configuredResolver,
        )
        assertEquals("agni", cache.activeGridKey())
        assertEquals(1, legacyLoaded.textures.size)
        assertNotNull(legacyLoaded.textures[cachedTexId])

        // 3. Blank snapshot gridKey falls back to canonicalized account gridKey.
        val blankGridAudit = OfflineDressingRoomAssetLoader.auditSnapshot(
            snapshot = canonicalSnapshot.copy(gridKey = ""),
            gridKey = primaryGrid.key,
            assetCacheManager = cache,
            gridCacheKeyResolver = configuredResolver,
        )
        assertEquals(1, blankGridAudit.cachedMeshes)
        assertEquals(1, blankGridAudit.cachedMaterials)
        assertEquals(1, blankGridAudit.cachedTextures)

        // 4. Cached animation lookup canonicalizes raw custom grid keys and enforces isolation.
        assertTrue(
            OfflineDressingRoomAssetLoader.hasCachedAnimation(
                animId = cachedAnimId,
                gridKey = primaryGrid.key,
                assetCacheManager = cache,
                gridCacheKeyResolver = configuredResolver,
            ),
        )
        assertTrue(
            OfflineDressingRoomAssetLoader.hasCachedAnimation(
                animId = cachedAnimId,
                gridKey = primaryCanonical,
                assetCacheManager = cache,
                gridCacheKeyResolver = configuredResolver,
            ),
        )
        assertFalse(
            OfflineDressingRoomAssetLoader.hasCachedAnimation(
                animId = cachedAnimId,
                gridKey = "agni",
                assetCacheManager = cache,
                gridCacheKeyResolver = configuredResolver,
            ),
        )
        assertFalse(
            OfflineDressingRoomAssetLoader.hasCachedAnimation(
                animId = cachedAnimId,
                gridKey = secondaryGrid.key,
                assetCacheManager = cache,
                gridCacheKeyResolver = configuredResolver,
            ),
        )

        // 5. Strict cross-grid isolation: agni and a second custom grid must never read primaryGrid's cache.
        val agniAudit = OfflineDressingRoomAssetLoader.auditSnapshot(
            snapshot = canonicalSnapshot.copy(gridKey = "agni"),
            gridKey = "agni",
            assetCacheManager = cache,
            gridCacheKeyResolver = configuredResolver,
        )
        assertEquals(0, agniAudit.cachedMeshes)
        assertEquals(0, agniAudit.cachedMaterials)
        assertEquals(0, agniAudit.cachedTextures)

        val secondaryRawAudit = OfflineDressingRoomAssetLoader.auditSnapshot(
            snapshot = canonicalSnapshot.copy(gridKey = secondaryGrid.key),
            gridKey = secondaryCanonical,
            assetCacheManager = cache,
            gridCacheKeyResolver = configuredResolver,
        )
        assertEquals(0, secondaryRawAudit.cachedMeshes)
        assertEquals(0, secondaryRawAudit.cachedMaterials)
        assertEquals(0, secondaryRawAudit.cachedTextures)

        // 6. Deleted custom grid: canonical snapshot still resolves cleanly via sanitize, and deleted raw key falls back cleanly.
        val deletedGridResolver: (String) -> String = { rawKey -> GridCacheKey.sanitize(rawKey) }
        val deletedCanonicalAudit = OfflineDressingRoomAssetLoader.auditSnapshot(
            snapshot = canonicalSnapshot,
            gridKey = primaryCanonical,
            assetCacheManager = cache,
            gridCacheKeyResolver = deletedGridResolver,
        )
        assertEquals(1, deletedCanonicalAudit.cachedMeshes)
        assertEquals(1, deletedCanonicalAudit.cachedMaterials)
        assertEquals(1, deletedCanonicalAudit.cachedTextures)

        val deletedRawAudit = OfflineDressingRoomAssetLoader.auditSnapshot(
            snapshot = legacySnapshot,
            gridKey = primaryGrid.key,
            assetCacheManager = cache,
            gridCacheKeyResolver = deletedGridResolver,
        )
        assertEquals(0, deletedRawAudit.cachedMeshes)
        assertEquals(0, deletedRawAudit.cachedMaterials)
        assertEquals(0, deletedRawAudit.cachedTextures)
        assertEquals("agni", cache.activeGridKey())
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

    @Test
    fun dressingRoomBoundedTeardownHandlesHealthyInitialTimeoutAndPostSwapChainTimeout() {
        data class FakeSwapChain(val id: String)

        fun runDressingRoomTeardownScenario(
            flushResults: ArrayDeque<Boolean>,
        ): Triple<Boolean, Boolean, List<String>> {
            val events = mutableListOf<String>()
            val drawnEntities = mutableListOf(10, 20)
            val uploadedTextures = linkedMapOf(UUID.randomUUID() to "tex")
            var teardownAbandoned = false
            var coreHandlesCleared = false
            var backendDrained = true
            val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
                flushAndWait = { backendDrained },
                destroySwapChain = { events += "destroySwapChain:${it.id}" },
            )
            val _ = coordinator.onSurfaceCreated { FakeSwapChain("dressing-window") }
            val _ = coordinator.onExternalSurfaceCreated { FakeSwapChain("dressing-pending") }
            backendDrained = false
            val _ = coordinator.onExternalSurfaceDestroyed()

            val completed = destroyFilamentRendererBounded(
                timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
                flushAndWait = {
                    val ok = flushResults.removeFirst()
                    events += "flush:$ok"
                    ok
                },
                hasAnySwapChain = { coordinator.hasAnySwapChain },
                onInitialFlushTimeout = { events += "initialTimeout" },
                onPostSwapChainFlushTimeout = { events += "postTimeout" },
                destroySceneResources = {
                    drawnEntities.clear()
                    uploadedTextures.clear()
                    events += "destroySceneResources"
                    true
                },
                abandonResourcesCpuOnly = {
                    drawnEntities.clear()
                    uploadedTextures.clear()
                    coreHandlesCleared = true
                    events += "abandonDressingRoomResourcesCpuOnly"
                },
                destroyAllSwapChains = { coordinator.destroyAll() },
                abandonAllSwapChains = { coordinator.abandonAll() },
                releaseScratchBuffers = { events += "releaseScratchBuffers" },
                destroyEngineAndCoreHandles = {
                    coreHandlesCleared = true
                    events += "engine.destroy"
                },
                onAbandonStalledBackend = { stage ->
                    teardownAbandoned = true
                    coreHandlesCleared = true
                    events += "abandon:$stage"
                },
            )
            assertTrue("Drawn entities must always be cleared on teardown", drawnEntities.isEmpty())
            assertTrue("Uploaded textures map must always be cleared on teardown", uploadedTextures.isEmpty())
            assertTrue("Core handle references must always be cleared on teardown", coreHandlesCleared)
            assertFalse("SwapChain coordinator must have no retained handles after teardown", coordinator.hasAnySwapChain)
            return Triple(completed, teardownAbandoned, events)
        }

        // 1. Healthy backend: destroys scene resources, swapchains, flushes, and calls engine.destroy().
        val (healthyCompleted, healthyAbandoned, healthyEvents) =
            runDressingRoomTeardownScenario(ArrayDeque(listOf(true, true)))
        assertTrue(healthyCompleted)
        assertFalse(healthyAbandoned)
        assertEquals(
            listOf(
                "flush:true",
                "destroySceneResources",
                "destroySwapChain:dressing-window",
                "destroySwapChain:dressing-pending",
                "flush:true",
                "releaseScratchBuffers",
                "engine.destroy",
            ),
            healthyEvents,
        )

        // 2. Initial flush timeout: abandons resources and SwapChains, skips native destroy and engine.destroy().
        val (initialTimeoutCompleted, initialTimeoutAbandoned, initialTimeoutEvents) =
            runDressingRoomTeardownScenario(ArrayDeque(listOf(false)))
        assertFalse(initialTimeoutCompleted)
        assertTrue(initialTimeoutAbandoned)
        assertEquals(
            listOf(
                "flush:false",
                "initialTimeout",
                "abandonDressingRoomResourcesCpuOnly",
                "releaseScratchBuffers",
                "abandon:initial-flush-timeout",
            ),
            initialTimeoutEvents,
        )

        // 3. Post-swapchain flush timeout: skips engine.destroy() and records swapchain-flush-timeout stage.
        val (postTimeoutCompleted, postTimeoutAbandoned, postTimeoutEvents) =
            runDressingRoomTeardownScenario(ArrayDeque(listOf(true, false)))
        assertFalse(postTimeoutCompleted)
        assertTrue(postTimeoutAbandoned)
        assertEquals(
            listOf(
                "flush:true",
                "destroySceneResources",
                "destroySwapChain:dressing-window",
                "destroySwapChain:dressing-pending",
                "flush:false",
                "postTimeout",
                "releaseScratchBuffers",
                "abandon:swapchain-flush-timeout",
            ),
            postTimeoutEvents,
        )
    }

    @Test
    fun textureColorSpaceAndFormatSelectionSeparatesColorAndLinearPbrMaps() {
        assertEquals(TextureColorSpace.SRGB, dressingRoomTextureColorSpace(TextureSlot.BASE_COLOR))
        assertEquals(TextureColorSpace.SRGB, dressingRoomTextureColorSpace(TextureSlot.EMISSIVE))
        assertEquals(TextureColorSpace.LINEAR, dressingRoomTextureColorSpace(TextureSlot.NORMAL))
        assertEquals(TextureColorSpace.LINEAR, dressingRoomTextureColorSpace(TextureSlot.METALLIC_ROUGHNESS))
        assertEquals(TextureColorSpace.LINEAR, dressingRoomTextureColorSpace(TextureSlot.OCCLUSION))

        assertEquals(
            Texture.InternalFormat.SRGB8_A8,
            dressingRoomTextureInternalFormat(TextureColorSpace.SRGB, supportsSrgbTextureUpload = true),
        )
        assertEquals(
            Texture.InternalFormat.RGBA8,
            dressingRoomTextureInternalFormat(TextureColorSpace.LINEAR, supportsSrgbTextureUpload = true),
        )
        assertEquals(
            Texture.InternalFormat.RGBA8,
            dressingRoomTextureInternalFormat(TextureColorSpace.SRGB, supportsSrgbTextureUpload = false),
        )
        assertEquals(
            Texture.InternalFormat.RGBA8,
            dressingRoomTextureInternalFormat(TextureColorSpace.LINEAR, supportsSrgbTextureUpload = false),
        )
    }

    @Test
    fun shaderSrgbDecodeFlagsEnableOnlyForColorMapsOnRgba8FallbackDevices() {
        assertFalse(dressingRoomRequiresShaderSrgbDecode(TextureColorSpace.SRGB, supportsSrgbTextureUpload = true))
        assertFalse(dressingRoomRequiresShaderSrgbDecode(TextureColorSpace.LINEAR, supportsSrgbTextureUpload = true))
        assertTrue(dressingRoomRequiresShaderSrgbDecode(TextureColorSpace.SRGB, supportsSrgbTextureUpload = false))
        assertFalse(dressingRoomRequiresShaderSrgbDecode(TextureColorSpace.LINEAR, supportsSrgbTextureUpload = false))

        val hwSrgbCache = DressingRoomTextureCache<FakeGpuTexture>(supportsSrgbTextureUpload = true)
        assertFalse(hwSrgbCache.colorRequiresShaderSrgbDecode)

        val fallbackRgbaCache = DressingRoomTextureCache<FakeGpuTexture>(supportsSrgbTextureUpload = false)
        assertTrue(fallbackRgbaCache.colorRequiresShaderSrgbDecode)
    }

    @Test
    fun textureCacheKeepsSeparateColorAndLinearEntriesForSharedUuidAndDestroysAll() {
        val sharedId = UUID.randomUUID()
        val normalOnlyId = UUID.randomUUID()
        val emissiveId = UUID.randomUUID()
        val matId = UUID.randomUUID()

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            visualParams = ByteArray(0),
            bakedSlotTextures = mapOf(AvatarTextureSlots.HEAD_BAKED to sharedId),
            attachments = emptyList(),
        )
        val materials = mapOf(
            matId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to sharedId,
                    TextureSlot.NORMAL to sharedId,
                    TextureSlot.METALLIC_ROUGHNESS to normalOnlyId,
                    TextureSlot.EMISSIVE to emissiveId,
                ),
            ),
        )

        val keys = collectDressingRoomTextureKeys(snapshot, materials)
        assertTrue(DressingRoomTextureKey(sharedId, TextureColorSpace.SRGB) in keys)
        assertTrue(DressingRoomTextureKey(sharedId, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL) in keys)
        assertTrue(DressingRoomTextureKey(normalOnlyId, TextureColorSpace.LINEAR) in keys)
        assertFalse(DressingRoomTextureKey(normalOnlyId, TextureColorSpace.SRGB) in keys)
        assertTrue(DressingRoomTextureKey(emissiveId, TextureColorSpace.SRGB) in keys)

        val sampleData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(ByteArray(2 * 2 * 4) { 0x80.toByte() }),
            isTopDown = true,
        )
        val decoded = mapOf(
            sharedId to sampleData,
            normalOnlyId to sampleData,
            emissiveId to sampleData,
        )

        val cache = DressingRoomTextureCache<FakeGpuTexture>(supportsSrgbTextureUpload = true)
        var nextHandle = 1
        cache.uploadMissing(keys, decoded) { _, format ->
            FakeGpuTexture(handle = nextHandle++, format = format)
        }

        assertEquals(4, cache.size)
        val sharedColor = cache.colorTexture(sharedId)
        val sharedNormal = cache.normalTexture(sharedId)
        assertNotNull(sharedColor)
        assertNotNull(sharedNormal)
        assertNotSame(sharedColor, sharedNormal)
        assertEquals(Texture.InternalFormat.SRGB8_A8, sharedColor?.format)
        assertEquals(Texture.InternalFormat.RGBA8, sharedNormal?.format)

        assertNull(cache.colorTexture(normalOnlyId))
        assertEquals(Texture.InternalFormat.RGBA8, cache.linearTexture(normalOnlyId)?.format)
        assertEquals(Texture.InternalFormat.SRGB8_A8, cache.colorTexture(emissiveId)?.format)

        // Repeated uploads for already-cached keys must not recreate textures.
        val countBeforeRepeat = nextHandle
        cache.uploadMissing(keys, decoded) { _, format ->
            FakeGpuTexture(handle = nextHandle++, format = format)
        }
        assertEquals(countBeforeRepeat, nextHandle)

        // Trim eviction removes both color-space entries for a shared UUID.
        val evicted = cache.remove(sharedId)
        assertEquals(2, evicted.size)
        assertEquals(2, cache.size)
        assertNull(cache.colorTexture(sharedId))
        assertNull(cache.normalTexture(sharedId))

        val destroyed = ArrayList<FakeGpuTexture>()
        cache.destroyAll { tex -> val _ = destroyed.add(tex) }
        assertEquals(2, destroyed.size)
        assertEquals(0, cache.size)
        assertNull(cache.colorTexture(sharedId))
        assertNull(cache.normalTexture(sharedId))
    }

    private data class FakeGpuTexture(
        val handle: Int,
        val format: Texture.InternalFormat,
    )

    @Test
    fun readyAttachmentFilteringGatesBomClassicSlotHidingOnLoadedMeshes() {
        val loadedMeshId = UUID.randomUUID()
        val missingMeshId = UUID.randomUUID()
        val emptyMeshId = UUID.randomUUID()
        val avatarId = UUID.randomUUID()

        val headBomTe = TextureEntry(
            default = FaceAppearance(
                textureId = AvatarTextureSlots.BOM_HEAD,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ).serialize()
        val upperBomTe = TextureEntry(
            default = FaceAppearance(
                textureId = AvatarTextureSlots.BOM_UPPER,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ).serialize()
        val lowerBomTe = TextureEntry(
            default = FaceAppearance(
                textureId = AvatarTextureSlots.BOM_LOWER,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ).serialize()
        val eyesBomTe = TextureEntry(
            default = FaceAppearance(
                textureId = AvatarTextureSlots.BOM_EYES,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = emptyMap(),
        ).serialize()

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = avatarId,
            attachments = listOf(
                // Mesh attachment whose LlMesh.Decoded is loaded
                SnapshotAttachment(
                    localId = 101L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = loadedMeshId,
                    sculptType = 5,
                    textureEntryBytes = headBomTe,
                    primParams = PrimParams(),
                ),
                // Mesh attachment missing from disk cache
                SnapshotAttachment(
                    localId = 102L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = missingMeshId,
                    sculptType = 5,
                    textureEntryBytes = upperBomTe,
                    primParams = PrimParams(),
                ),
                // Non-mesh prim attachment (always renderable via PrimVolume)
                SnapshotAttachment(
                    localId = 103L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 3,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = null,
                    sculptType = 0,
                    textureEntryBytes = lowerBomTe,
                    primParams = PrimParams(),
                ),
                // Mesh attachment whose decoded asset has zero faces
                SnapshotAttachment(
                    localId = 104L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 4,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = emptyMeshId,
                    sculptType = 5,
                    textureEntryBytes = eyesBomTe,
                    primParams = PrimParams(),
                ),
            ),
        )

        val scene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(scene)
        val dummyFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val loadedMeshes = mapOf(
            loadedMeshId to LlMesh.Decoded(lod = "high_lod", faces = listOf(dummyFace), hasSkin = false),
            emptyMeshId to LlMesh.Decoded(lod = "high_lod", faces = emptyList(), hasSkin = false),
        )

        val loadedMeshLocalId = hydrated.attachmentLocalIds[0]
        val primLocalId = hydrated.attachmentLocalIds[2]

        // Before meshes finish loading, only the non-mesh prim attachment is ready.
        val beforeLoadReady = resolveReadyOfflineAttachmentIds(
            scene = scene,
            attachmentLocalIds = hydrated.attachmentLocalIds + 999_999L,
            loadedMeshes = emptyMap(),
        )
        assertEquals(setOf(primLocalId), beforeLoadReady)

        // After loading, loaded mesh + non-mesh prim are ready; missing and empty meshes are excluded.
        val afterLoadReady = resolveReadyOfflineAttachmentIds(
            scene = scene,
            attachmentLocalIds = hydrated.attachmentLocalIds + 999_999L,
            loadedMeshes = loadedMeshes,
        )
        assertEquals(setOf(loadedMeshLocalId, primLocalId), afterLoadReady)

        val attachments = hydrated.attachmentLocalIds.mapNotNull { scene.get(it) }
        val hiddenSlots = AvatarAppearanceResolver.hiddenClassicSlots(
            attachments = attachments,
            readyAttachmentIds = afterLoadReady,
        )
        assertTrue(AvatarTextureSlots.HEAD_BAKED in hiddenSlots)
        assertTrue(AvatarTextureSlots.LOWER_BAKED in hiddenSlots)
        assertFalse(AvatarTextureSlots.UPPER_BAKED in hiddenSlots)
        assertFalse(AvatarTextureSlots.EYES_BAKED in hiddenSlots)
    }

    @Test
    fun assetLoaderPropagatesIsFullyTransparentAndHasAlphaFromDecodedJ2k() {
        val cache = AssetCacheManager(tempFolder.newFolder("alpha_cache"), initialGridKey = "agni")
        val transparentId = UUID.randomUUID()
        val partialAlphaId = UUID.randomUUID()
        val opaqueId = UUID.randomUUID()

        val transparentPixels = ByteArray(4 * 4 * 4) { idx -> if (idx % 4 == 3) 0 else 0x50.toByte() }
        val partialAlphaPixels = ByteArray(4 * 4 * 4) { idx ->
            when {
                idx % 4 != 3 -> 0x60.toByte()
                idx < 4 * 2 * 4 -> 0
                else -> 0xFF.toByte()
            }
        }
        val opaquePixels = ByteArray(4 * 4 * 3) { 0x80.toByte() }

        cache.textures.put("tex_$transparentId", J2kEncoder.encode(4, 4, 4, transparentPixels).bytes)
        cache.textures.put("tex_$partialAlphaId", J2kEncoder.encode(4, 4, 4, partialAlphaPixels).bytes)
        cache.textures.put("tex_$opaqueId", J2kEncoder.encode(4, 4, 3, opaquePixels).bytes)

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            bakedSlotTextures = mapOf(
                AvatarTextureSlots.HEAD_BAKED to transparentId,
                AvatarTextureSlots.UPPER_BAKED to partialAlphaId,
                AvatarTextureSlots.LOWER_BAKED to opaqueId,
            ),
        )

        val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(snapshot, "agni", cache, maxTextureDim = 64)
        val transparentTex = loaded.textures[transparentId]
        val partialTex = loaded.textures[partialAlphaId]
        val opaqueTex = loaded.textures[opaqueId]

        assertNotNull(transparentTex)
        assertTrue(transparentTex!!.hasAlpha)
        assertTrue(transparentTex.isFullyTransparent)

        assertNotNull(partialTex)
        assertTrue(partialTex!!.hasAlpha)
        assertFalse(partialTex.isFullyTransparent)

        assertNotNull(opaqueTex)
        assertFalse(opaqueTex!!.hasAlpha)
        assertFalse(opaqueTex.isFullyTransparent)
    }

    @Test
    fun classicBodyFaceRoutingHonorsBomHidingInvisibleTexturesAndAlphaWearables() {
        val fullyTransparentId = UUID.randomUUID()
        val partialAlphaId = UUID.randomUUID()
        val opaqueId = UUID.randomUUID()
        val decodedTextures = mapOf(
            fullyTransparentId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = true),
            partialAlphaId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = false),
            opaqueId to TextureData(2, 2, hasAlpha = false, levels = listOf(ByteArray(16)), isFullyTransparent = false),
        )

        // BoM hidden slot skips face immediately.
        val bomHidden = resolveOfflineClassicBodyFace(
            isBomHidden = true,
            rawTextureId = opaqueId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertTrue(bomHidden.skip)

        // IMG_INVISIBLE skips classic body face.
        val invisible = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = AvatarTextureSlots.IMG_INVISIBLE,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertTrue(invisible.skip)

        // Full-slot classic alpha wearable (all alpha == 0) skips classic body face.
        val alphaHidden = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = fullyTransparentId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertTrue(alphaHidden.skip)

        // Partial-alpha cutout wearable enables masked = true with 0.5 cutoff.
        val masked = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = partialAlphaId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertFalse(masked.skip)
        assertEquals(partialAlphaId, masked.textureId)
        assertTrue(masked.masked)
        assertEquals(0.5f, masked.cutoff, 1e-5f)

        // Opaque classic baked texture stays unmasked.
        val opaque = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = opaqueId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
        )
        assertFalse(opaque.skip)
        assertEquals(opaqueId, opaque.textureId)
        assertFalse(opaque.masked)
    }

    @Test
    fun attachmentFaceRoutingDispatchesAlphaResolverShadersAndSecondaryPbrBom() {
        val bakedHeadId = UUID.randomUUID()
        val bakedUpperId = UUID.randomUUID()
        val bakedLowerId = UUID.randomUUID()
        val bakedSkirtId = UUID.randomUUID()
        val bakedHairId = UUID.randomUUID()
        val transparentTexId = UUID.randomUUID()
        val partialAlphaTexId = UUID.randomUUID()
        val opaqueTexId = UUID.randomUUID()

        val avatarTe = TextureEntry(
            default = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            faces = mapOf(
                AvatarTextureSlots.HEAD_BAKED to FaceAppearance(bakedHeadId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.UPPER_BAKED to FaceAppearance(bakedUpperId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.LOWER_BAKED to FaceAppearance(bakedLowerId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.SKIRT_BAKED to FaceAppearance(bakedSkirtId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.HAIR_BAKED to FaceAppearance(bakedHairId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            ),
        )
        val appearance = AvatarAppearanceState(
            avatarId = UUID.randomUUID(),
            textures = avatarTe,
            authoritativeTexturesReceived = true,
            authoritativeAppearanceReceived = true,
        )
        val decodedTextures = mapOf(
            transparentTexId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = true),
            partialAlphaTexId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = false),
            opaqueTexId to TextureData(2, 2, hasAlpha = false, levels = listOf(ByteArray(16)), isFullyTransparent = false),
            bakedHeadId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = true),
        )

        fun pbrWith(
            alphaMode: AlphaMode,
            alphaCutoff: Float = 0.5f,
            baseAlpha: Float = 1f,
            textures: Map<TextureSlot, UUID> = emptyMap(),
        ): ResolvedPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, baseAlpha),
            metallic = 0.2f,
            roughness = 0.6f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = alphaMode,
            alphaCutoff = alphaCutoff,
            doubleSided = false,
            textures = textures,
            transforms = emptyMap(),
        )

        val defaultFace = FaceAppearance(opaqueTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)

        // 1. Secondary PBR BoM sentinels resolve across NORMAL, METALLIC_ROUGHNESS, OCCLUSION, and EMISSIVE,
        //    and AlphaMode.MASK routes to MASKED_LIT with the material's alphaCutoff.
        val maskedPbr = pbrWith(
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.35f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to partialAlphaTexId,
                TextureSlot.NORMAL to AvatarTextureSlots.BOM_UPPER,
                TextureSlot.METALLIC_ROUGHNESS to AvatarTextureSlots.BOM_LOWER,
                TextureSlot.OCCLUSION to AvatarTextureSlots.BOM_SKIRT,
                TextureSlot.EMISSIVE to AvatarTextureSlots.BOM_HAIR,
            ),
        )
        val maskedDecision = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = maskedPbr,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, maskedDecision.shader)
        assertEquals(ResolvedAlphaKind.MASK, maskedDecision.resolvedAlpha.kind)
        assertEquals(0.35f, maskedDecision.resolvedAlpha.alphaCutoff, 1e-5f)
        assertEquals(partialAlphaTexId, maskedDecision.baseTextureId)
        assertEquals(bakedUpperId, maskedDecision.normalTextureId)
        assertEquals(bakedLowerId, maskedDecision.mrTextureId)
        assertEquals(bakedSkirtId, maskedDecision.occlusionTextureId)
        assertEquals(bakedHairId, maskedDecision.emissiveTextureId)

        // 2. AlphaMode.BLEND routes to BLEND_LIT (and UNLIT_BLEND when fullbright or unlit).
        val blendPbr = pbrWith(alphaMode = AlphaMode.BLEND, baseAlpha = 0.6f)
        val blendLitDecision = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = blendPbr,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT, blendLitDecision.shader)
        assertEquals(0.6f, blendLitDecision.effectiveAlpha, 1e-5f)

        val blendUnlitDecision = resolveOfflineAttachmentFace(
            faceApp = defaultFace.copy(fullbright = true),
            pbr = blendPbr,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND, blendUnlitDecision.shader)

        // 3. Combined faceApp.color[3] * pbr.baseColor[3] <= 0.01 hides the face.
        val hiddenByPbrAlpha = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = pbrWith(alphaMode = AlphaMode.BLEND, baseAlpha = 0.005f),
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertTrue(hiddenByPbrAlpha.isHidden)

        // 4. Non-BoM fully transparent texture hides, while BoM fully transparent baked texture stays visible.
        val hiddenNonBom = resolveOfflineAttachmentFace(
            faceApp = FaceAppearance(transparentTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            pbr = null,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertTrue(hiddenNonBom.isHidden)

        val visibleBom = resolveOfflineAttachmentFace(
            faceApp = FaceAppearance(AvatarTextureSlots.BOM_HEAD, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            pbr = null,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = true,
        )
        assertFalse(visibleBom.isHidden)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, visibleBom.shader)
        assertEquals(bakedHeadId, visibleBom.baseTextureId)

        // 5. Unlit fallback routes MASK to UNLIT_MASK and OPAQUE to UNLIT_OPAQUE.
        val unlitMask = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = maskedPbr,
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = false,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK, unlitMask.shader)
        assertEquals(0.35f, unlitMask.resolvedAlpha.alphaCutoff, 1e-5f)

        val unlitOpaque = resolveOfflineAttachmentFace(
            faceApp = defaultFace,
            pbr = pbrWith(alphaMode = AlphaMode.OPAQUE),
            appearance = appearance,
            avatarObjectTextures = avatarTe,
            decodedTextures = decodedTextures,
            allowLit = false,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE, unlitOpaque.shader)
        assertNull(unlitOpaque.normalTextureId)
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

        val initFailureLatch = VulkanAutoFallbackLatch(
            category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
            detail = "VK_ERROR_INITIALIZATION_FAILED",
        )
        val initFailureFallback = evaluateDressingRoomPreFlight(
            vulkanCapability = vulkanCapable,
            glesMajor = 3,
            glesMinor = 2,
            requestedBackend = RenderEngineBackend.FILAMENT,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
            vulkanRuntimeFallbackLatch = initFailureLatch,
        )
        assertTrue(initFailureFallback.isFilamentSupported)
        assertEquals(FilamentBackendApi.OPENGL_ES, initFailureFallback.activeFilamentApi)
        assertEquals(
            RenderFallbackReason.VulkanInitFailed("VK_ERROR_INITIALIZATION_FAILED"),
            initFailureFallback.fallbackReason,
        )

        val explicitVulkanBypass = evaluateDressingRoomPreFlight(
            vulkanCapability = vulkanCapable,
            glesMajor = 3,
            glesMinor = 2,
            requestedBackend = RenderEngineBackend.FILAMENT,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
            vulkanRuntimeFallbackLatch = initFailureLatch,
        )
        assertTrue(explicitVulkanBypass.isFilamentSupported)
        assertEquals(FilamentBackendApi.VULKAN, explicitVulkanBypass.activeFilamentApi)
        assertNull(explicitVulkanBypass.fallbackReason)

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
    fun renderProfileReactsToBatterySaverThermalTiersGameModeAndPreservesSoftwareGlesGate() {
        val standardNormal = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        assertFalse(standardNormal.capTo30Fps)
        assertTrue(standardNormal.antiAliasingEnabled)
        assertFalse(standardNormal.resolutionProfile.enabled)

        val batterySaver = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            batterySaverEnabled = true,
        )
        assertTrue(batterySaver.capTo30Fps)
        assertFalse(batterySaver.antiAliasingEnabled)
        assertTrue(batterySaver.resolutionProfile.enabled)
        assertTrue(batterySaver.resolutionProfile.maxScale <= WorldRenderOptimization.THERMAL_PROTECT_MAX_RES_SCALE)

        val preThrottle = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertFalse(preThrottle.capTo30Fps)
        assertTrue(preThrottle.antiAliasingEnabled)
        assertTrue(preThrottle.resolutionProfile.enabled)
        assertTrue(preThrottle.resolutionProfile.maxScale <= WorldRenderOptimization.THERMAL_PRE_THROTTLE_MAX_RES_SCALE)

        val throttled = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.THROTTLED,
        )
        assertTrue(throttled.capTo30Fps)
        assertFalse(throttled.antiAliasingEnabled)
        assertTrue(throttled.resolutionProfile.enabled)
        assertTrue(throttled.resolutionProfile.maxScale <= WorldRenderOptimization.THERMAL_PROTECT_MAX_RES_SCALE)

        val gameModeBattery = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            gameMode = AndroidGameMode.BATTERY,
        )
        assertTrue(gameModeBattery.capTo30Fps)
        assertFalse(gameModeBattery.antiAliasingEnabled)
        assertTrue(gameModeBattery.resolutionProfile.enabled)

        val softwareGlesThrottled = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = false,
            batterySaverEnabled = true,
            thermalTier = ThermalHeadroomTier.THROTTLED,
            gameMode = AndroidGameMode.BATTERY,
        )
        assertTrue(softwareGlesThrottled.capTo30Fps)
        assertFalse(softwareGlesThrottled.antiAliasingEnabled)
        assertFalse(
            "Software OpenGL ES gate must keep dynamic resolution disabled even under battery/thermal pressure",
            softwareGlesThrottled.resolutionProfile.enabled,
        )
    }

    @Test
    fun frameSchedulerWakesFromIdleOnViewQualityDirtyAndReturnsToIdleAfterOneFrame() {
        var postedCallbacks = 0
        val scheduler = DressingRoomFrameScheduler(
            postFrameCallback = { postedCallbacks++ },
            removeFrameCallback = {},
        )
        val vsync60 = AdaptiveVSyncController().resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(),
            deviceTier = DeviceTier.STANDARD,
        )

        scheduler.onStarted()
        scheduler.onSurfaceReady()
        val initialRendered = scheduler.onDoFrame(1_000_000_000L, vsync60) { _, _, _, _, _ -> true }
        assertTrue(initialRendered)
        assertFalse(scheduler.isAnyDirty)
        assertFalse(scheduler.isFrameCallbackScheduled)
        val postsAtIdle = postedCallbacks

        scheduler.markViewQualityDirty()
        assertTrue(scheduler.viewQualityDirty)
        assertTrue(scheduler.isAnyDirty)
        assertTrue(scheduler.isFrameCallbackScheduled)
        assertEquals(postsAtIdle + 1, postedCallbacks)

        var renderedAfterQualityChange = 0
        val didRender = scheduler.onDoFrame(1_050_000_000L, vsync60) { _, _, _, _, _ ->
            renderedAfterQualityChange++
            true
        }
        assertTrue(didRender)
        assertEquals(1, renderedAfterQualityChange)
        assertFalse(scheduler.viewQualityDirty)
        assertFalse(scheduler.isAnyDirty)
        assertFalse(scheduler.isFrameCallbackScheduled)
        assertEquals(postsAtIdle + 1, postedCallbacks)
    }

    @Test
    fun sharedPacingCoordinatorDrivesDressingRoomTierPowerThermalAndHintTransitions() {
        val coordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val applier = SharedSurfaceFrameRateApplier()
        val appliedRates = mutableListOf<Float>()
        val targetDurations = mutableListOf<Long>()
        val powerEfficiencyStates = mutableListOf<Boolean>()
        var sessionClosed = false

        val fakeSession = object : PerformanceHintSessionAdapter {
            override fun reportActualWorkDuration(actualDurationNanos: Long) = Unit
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
            settings: DressingRoomRenderSettings,
            forceSync: Boolean = false,
        ): Pair<DressingRoomRenderProfile, SharedFramePacingCoordinator.TelemetrySyncResult> {
            val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
                batterySaverEnabled = settings.batterySaverEnabled,
                powerState = telemetry.powerState,
            )
            val profile = resolveDressingRoomRenderProfile(
                deviceTier = coordinator.currentDeviceTier,
                postProcessingSupported = true,
                batterySaverEnabled = effectiveBatterySaver,
                thermalTier = telemetry.powerState.thermalTier,
                gameMode = telemetry.powerState.gameMode,
            )
            val effectiveCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
                userFrameRateCap = settings.frameRateCap,
                capTo30Fps = profile.capTo30Fps,
            )
            val syncResult = coordinator.syncDisplayTelemetry(
                telemetry = telemetry,
                vsyncMode = settings.vsyncMode,
                frameRateCap = effectiveCap,
                batterySaverEnabled = settings.batterySaverEnabled,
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
            return profile to syncResult
        }

        val nominal120 = DisplayPowerTelemetry(
            refreshRateHz = 120f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 90),
        )
        val defaultSettings = DressingRoomRenderSettings()
        val (initialProfile, initialSync) = sync(nominal120, defaultSettings, forceSync = true)
        assertTrue(initialProfile.antiAliasingEnabled)
        assertFalse(initialProfile.capTo30Fps)
        assertFalse(initialSync.preferPowerEfficiency)
        assertTrue(powerEfficiencyStates.none { it })

        // 1. User frameRateCap = 45 FPS and VSyncMode.STRICT take effect immediately.
        val capped45Settings = DressingRoomRenderSettings(
            batterySaverEnabled = false,
            frameRateCap = FrameRateCap.FPS_45,
            vsyncMode = VSyncMode.STRICT,
        )
        val (_, capped45Sync) = sync(nominal120, capped45Settings, forceSync = true)
        assertTrue(capped45Sync.decision.targetFps <= 45f)

        // 2. Runtime DeviceTier downgrade to CONSTRAINED disables FXAA, enables dynamic res, and caps to 30 FPS.
        val tierUpdate = coordinator.updateDeviceTier(DeviceTier.CONSTRAINED)
        assertTrue(tierUpdate.tierChanged)
        val (constrainedProfile, constrainedSync) = sync(nominal120, defaultSettings, forceSync = true)
        assertFalse(constrainedProfile.antiAliasingEnabled)
        assertTrue(constrainedProfile.resolutionProfile.enabled)
        assertTrue(constrainedProfile.capTo30Fps)
        assertEquals(30f, constrainedSync.decision.targetFps, 0.01f)
        assertEquals(30f, appliedRates.last(), 0.01f)

        // 3. Restoring STANDARD + enabling OS Power Save Mode / thermal throttling activates preferPowerEfficiency.
        val _ = coordinator.updateDeviceTier(DeviceTier.STANDARD)
        val osPowerSaveTelemetry = DisplayPowerTelemetry(
            refreshRateHz = 120f,
            powerState = DevicePowerState(
                osPowerSaveMode = true,
                thermalHeadroom = 0.95f,
                thermalThrottling = true,
            ),
        )
        val (ecoProfile, ecoSync) = sync(osPowerSaveTelemetry, defaultSettings, forceSync = true)
        assertTrue(ecoProfile.capTo30Fps)
        assertFalse(ecoProfile.antiAliasingEnabled)
        assertTrue(ecoProfile.resolutionProfile.enabled)
        assertEquals(30f, ecoSync.decision.targetFps, 0.01f)
        assertTrue(ecoSync.preferPowerEfficiency)
        assertTrue(powerEfficiencyStates.last())

        // 4. Resetting surface frame rate applier allows re-applying hint on recreated surface, and close() tears down ADPF.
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
    fun trimCoordinatorUnbindsBeforeDestroyOnNormalTrimAndReloadsOnceWhenSurfaceActive() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val baseId = UUID.randomUUID()
        val pbrId = UUID.randomUUID()
        val texData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(ByteArray(2 * 2 * 4) { 0x7F.toByte() }),
        )
        cache.uploadMissing(
            keys = listOf(
                DressingRoomTextureKey(baseId, TextureColorSpace.SRGB),
                DressingRoomTextureKey(pbrId, TextureColorSpace.SRGB),
                DressingRoomTextureKey(pbrId, TextureColorSpace.LINEAR),
            ),
            decoded = mapOf(baseId to texData, pbrId to texData),
            createTexture = { _, format -> "tex_${format.name}_${cache.size}" },
        )
        assertEquals(3, cache.size)
        val baseHandle = cache.colorTexture(baseId)
        val pbrSrgbHandle = cache.colorTexture(pbrId)
        val pbrLinearHandle = cache.linearTexture(pbrId)
        assertNotNull(baseHandle)
        assertNotNull(pbrSrgbHandle)
        assertNotNull(pbrLinearHandle)

        val coordinator = DressingRoomTrimCoordinator(cache)
        val events = ArrayList<String>()

        assertTrue(
            coordinator.executeTrim(
                tier = MemoryTrimTier.NORMAL,
                nonEssentialPbrTextureIds = setOf(pbrId),
                fromStoppedHandler = true,
                isFrameCallbackScheduled = false,
                clearDrawnScene = { val _ = events.add("clearDrawnScene") },
                flushAndWait = {
                    val _ = events.add("flushAndWait")
                    true
                },
                onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
                destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
                trimMaterials = { aggressive -> val _ = events.add("trimMaterials:$aggressive") },
                reclaimRetiredMaterials = { val _ = events.add("reclaimRetired") },
                markSceneDirty = { val _ = events.add("markSceneDirty") },
            ),
        )

        // Base texture stays resident; both sRGB and linear PBR handles are evicted.
        assertEquals(1, cache.size)
        assertEquals(baseHandle, cache.colorTexture(baseId))
        assertNull(cache.colorTexture(pbrId))
        assertNull(cache.linearTexture(pbrId))
        assertTrue(coordinator.texturesEvictedByTrim)

        // Every evicted texture must be unbound strictly before destruction and before material reclamation.
        val unbindSrgbIdx = events.indexOf("unbind:$pbrSrgbHandle")
        val destroySrgbIdx = events.indexOf("destroy:$pbrSrgbHandle")
        val unbindLinearIdx = events.indexOf("unbind:$pbrLinearHandle")
        val destroyLinearIdx = events.indexOf("destroy:$pbrLinearHandle")
        val trimIdx = events.indexOf("trimMaterials:false")
        val reclaimIdx = events.indexOf("reclaimRetired")
        assertTrue(unbindSrgbIdx >= 0 && destroySrgbIdx == unbindSrgbIdx + 1)
        assertTrue(unbindLinearIdx >= 0 && destroyLinearIdx == unbindLinearIdx + 1)
        assertTrue(destroySrgbIdx < trimIdx && destroyLinearIdx < trimIdx)
        assertTrue(trimIdx < reclaimIdx)
        assertTrue(events.contains("markSceneDirty"))

        // While backgrounded (no valid SwapChain) or while a load is already running, reload must not start.
        var reloadCalls = 0
        assertFalse(
            coordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = false,
                isLoadRunning = false,
                startAssetLoad = { reloadCalls++ },
            ),
        )
        assertFalse(
            coordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = true,
                startAssetLoad = { reloadCalls++ },
            ),
        )
        assertEquals(0, reloadCalls)
        assertTrue(coordinator.texturesEvictedByTrim)

        // Once surface is active and idle, reload runs exactly once and clears the flag.
        assertTrue(
            coordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = false,
                startAssetLoad = { reloadCalls++ },
            ),
        )
        assertEquals(1, reloadCalls)
        assertFalse(coordinator.texturesEvictedByTrim)

        // Subsequent frames must not loop reloads even if disk cache also evicted a texture.
        assertFalse(
            coordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = false,
                startAssetLoad = { reloadCalls++ },
            ),
        )
        assertEquals(1, reloadCalls)
    }

    @Test
    fun trimCoordinatorUnbindsBeforeDestroyOnAggressiveTrimAndHandlesEmptyCache() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val firstId = UUID.randomUUID()
        val secondId = UUID.randomUUID()
        val texData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(ByteArray(2 * 2 * 4) { 0x55.toByte() }),
        )
        cache.uploadMissing(
            keys = listOf(
                DressingRoomTextureKey(firstId, TextureColorSpace.SRGB),
                DressingRoomTextureKey(secondId, TextureColorSpace.LINEAR),
            ),
            decoded = mapOf(firstId to texData, secondId to texData),
            createTexture = { _, format -> "agg_${format.name}_${cache.size}" },
        )
        val firstHandle = cache.colorTexture(firstId)
        val secondHandle = cache.linearTexture(secondId)
        assertNotNull(firstHandle)
        assertNotNull(secondHandle)

        val coordinator = DressingRoomTrimCoordinator(cache)
        val events = ArrayList<String>()

        assertTrue(
            coordinator.executeTrim(
                tier = MemoryTrimTier.AGGRESSIVE,
                nonEssentialPbrTextureIds = emptySet(),
                fromStoppedHandler = false,
                isFrameCallbackScheduled = true,
                clearDrawnScene = { val _ = events.add("clearDrawnScene") },
                flushAndWait = {
                    val _ = events.add("flushAndWait")
                    true
                },
                onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
                destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
                trimMaterials = { aggressive -> val _ = events.add("trimMaterials:$aggressive") },
                reclaimRetiredMaterials = { val _ = events.add("reclaimRetired") },
                markSceneDirty = { val _ = events.add("markSceneDirty") },
            ),
        )

        assertEquals(0, cache.size)
        assertTrue(coordinator.texturesEvictedByTrim)
        assertEquals(
            listOf(
                "clearDrawnScene",
                "flushAndWait",
                "unbind:$firstHandle",
                "destroy:$firstHandle",
                "unbind:$secondHandle",
                "destroy:$secondHandle",
                "trimMaterials:true",
                "reclaimRetired",
                "markSceneDirty",
            ),
            events,
        )

        // Completing an in-flight upload clears the eviction flag without triggering a redundant reload.
        coordinator.onTexturesUploaded()
        assertFalse(coordinator.texturesEvictedByTrim)

        // Aggressive trim on an already-empty cache does not mark textures evicted.
        assertTrue(
            coordinator.executeTrim(
                tier = MemoryTrimTier.AGGRESSIVE,
                nonEssentialPbrTextureIds = emptySet(),
                fromStoppedHandler = true,
                isFrameCallbackScheduled = false,
                clearDrawnScene = {},
                flushAndWait = { true },
                onBeforeDestroyTexture = {},
                destroyTexture = {},
                trimMaterials = {},
                reclaimRetiredMaterials = {},
                markSceneDirty = {},
            ),
        )
        assertFalse(coordinator.texturesEvictedByTrim)
    }

    @Test
    fun studioPointLightRigPositionsFillAndRimOppositeDirectionsAndScalesLuminousPower() {
        val expectedRadius = STUDIO_POINT_LIGHT_RADIUS_METERS
        val expectedScale = (4.0 * PI * expectedRadius.toDouble() * expectedRadius.toDouble()).toFloat()
        val centerZ = DressingRoomCameraState.DEFAULT_TARGET_Z

        for (preset in DressingRoomLightingPreset.entries) {
            val rig = resolveStudioPointLightRig(preset)

            fun assertLightMatches(
                label: String,
                spec: StudioPointLightSpec,
                dir: FloatArray,
                color: FloatArray,
                targetLux: Float,
            ) {
                // Vector from avatar center to light must be opposite light ray direction at fixed radius.
                val dx = spec.position.x
                val dy = spec.position.y
                val dz = spec.position.z - centerZ
                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                assertEquals("$label distance from avatar center", expectedRadius, dist, 1e-3f)
                assertEquals("$label x opposite direction", -dir[0] * expectedRadius, dx, 1e-3f)
                assertEquals("$label y opposite direction", -dir[1] * expectedRadius, dy, 1e-3f)
                assertEquals("$label z opposite direction", -dir[2] * expectedRadius, dz, 1e-3f)

                assertEquals("$label colorR", color[0], spec.colorR, 1e-5f)
                assertEquals("$label colorG", color[1], spec.colorG, 1e-5f)
                assertEquals("$label colorB", color[2], spec.colorB, 1e-5f)

                assertTrue("$label intensityLumens must be finite", spec.intensityLumens.isFinite())
                assertEquals("$label luminous power matches 4*pi*r^2*lux", targetLux * expectedScale, spec.intensityLumens, 1f)
                assertTrue("$label falloff must exceed rig radius", spec.falloffMeters > expectedRadius)
                assertEquals("$label default falloff", STUDIO_POINT_LIGHT_FALLOFF_METERS, spec.falloffMeters, 1e-4f)
            }

            assertLightMatches("${preset.name}.fill", rig.fillLight, preset.fillDirection, preset.fillColor, preset.fillIntensity)
            assertLightMatches("${preset.name}.rim", rig.rimLight, preset.rimDirection, preset.rimColor, preset.rimIntensity)
        }

        val customRig = resolveStudioPointLightRig(
            preset = DressingRoomLightingPreset.SOFT_STUDIO,
            centerZ = 1.0f,
            rigRadiusMeters = 2.0f,
            falloffMeters = 12.0f,
        )
        val customScale = (4.0 * PI * 4.0).toFloat()
        assertEquals(
            DressingRoomLightingPreset.SOFT_STUDIO.fillIntensity * customScale,
            customRig.fillLight.intensityLumens,
            1f,
        )
        assertEquals(12.0f, customRig.fillLight.falloffMeters, 1e-4f)
    }

    @Test
    fun studioReflectionsCubemapOutputsFiniteNonZeroTexelsAcrossAllFacesAndMipLevels() {
        val expectedLevels = DynamicCubemap.levelsFor(STUDIO_REFLECTIONS_CUBEMAP_SIZE)

        for (preset in DressingRoomLightingPreset.entries) {
            val cubemap = generateStudioReflectionsCubemap(preset)
            assertEquals(STUDIO_REFLECTIONS_CUBEMAP_SIZE, cubemap.size)
            assertEquals(expectedLevels, cubemap.levels)

            var mip0PeakLuma = 0f
            var coarsestPeakLuma = 0f
            var maxKeyAlignedLuma = 0f
            var minKeyOppositeLuma = Float.MAX_VALUE
            val keyTowardX = -preset.keyDirection[0]
            val keyTowardY = -preset.keyDirection[1]
            val keyTowardZ = -preset.keyDirection[2]

            for (level in 0 until cubemap.levels) {
                val s = cubemap.levelSize(level)
                val packedLevel = cubemap.levelBuffer(level)
                assertEquals(DynamicCubemap.FACE_COUNT * s * s * 4, packedLevel.remaining())

                for (face in 0 until DynamicCubemap.FACE_COUNT) {
                    for (y in 0 until s) {
                        for (x in 0 until s) {
                            val rgb = cubemap.unpackTexel(level, face, x, y)
                            assertTrue("${preset.name} L$level F$face ($x,$y) R finite & >0", rgb[0].isFinite() && rgb[0] > 0f)
                            assertTrue("${preset.name} L$level F$face ($x,$y) G finite & >0", rgb[1].isFinite() && rgb[1] > 0f)
                            assertTrue("${preset.name} L$level F$face ($x,$y) B finite & >0", rgb[2].isFinite() && rgb[2] > 0f)

                            val luma = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2]
                            if (level == 0) {
                                if (luma > mip0PeakLuma) mip0PeakLuma = luma
                                val dir = cubemap.texelDirection(face, x, y)
                                val dotKey = (dir[0] * keyTowardX + dir[1] * keyTowardY + dir[2] * keyTowardZ).toFloat()
                                if (dotKey > 0.9f && luma > maxKeyAlignedLuma) maxKeyAlignedLuma = luma
                                if (dotKey < -0.9f && luma < minKeyOppositeLuma) minKeyOppositeLuma = luma
                            }
                            if (level == cubemap.levels - 1 && luma > coarsestPeakLuma) {
                                coarsestPeakLuma = luma
                            }
                        }
                    }
                }
            }

            assertTrue(
                "${preset.name} mip 0 should have a stronger highlight toward -keyDirection ($maxKeyAlignedLuma) than opposite ($minKeyOppositeLuma)",
                maxKeyAlignedLuma > minKeyOppositeLuma * 1.5f,
            )
            assertTrue(
                "${preset.name} coarsest mip peak ($coarsestPeakLuma) should soften relative to mip 0 peak ($mip0PeakLuma)",
                coarsestPeakLuma < mip0PeakLuma,
            )

            // Verify RGBA8 fallback packing produces exact contiguous 6-face buffers with opaque alpha and non-zero RGB.
            for (level in 0 until cubemap.levels) {
                val s = cubemap.levelSize(level)
                val rgba = packStudioCubemapLevelRgba8(cubemap, level)
                assertEquals(DynamicCubemap.FACE_COUNT * s * s * 4, rgba.remaining())
                var nonZeroChannels = 0
                while (rgba.hasRemaining()) {
                    val r = rgba.get().toInt() and 0xFF
                    val g = rgba.get().toInt() and 0xFF
                    val b = rgba.get().toInt() and 0xFF
                    val a = rgba.get().toInt() and 0xFF
                    assertEquals(255, a)
                    if (r > 0 || g > 0 || b > 0) nonZeroChannels++
                }
                assertEquals(DynamicCubemap.FACE_COUNT * s * s, nonZeroChannels)
            }
        }
    }

    @Test
    fun studioLightingPresetsAndIndirectLightMatchUnitExposureParity() {
        val exposurePlan = resolveStudioCameraExposure()
        assertEquals(FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE_FSTOP, exposurePlan.aperture, 0f)
        assertEquals(FilamentRenderPolicy.BASELINE_CAMERA_SHUTTER_SPEED_SECONDS, exposurePlan.shutterSpeed, 0f)
        assertEquals(FilamentRenderPolicy.BASELINE_CAMERA_SENSITIVITY_ISO, exposurePlan.sensitivity, 0f)
        assertEquals(1.0f, exposurePlan.exposureMultiplier, 0f)
        applyStudioCameraExposure(camera = null)

        val sunny16Exposure = (1.0f / 125.0f * 100.0f) / (120.0f * 16.0f * 16.0f)
        assertEquals(1.0f / STUDIO_SUNNY16_EXPOSURE_SCALE, sunny16Exposure, 1e-9f)
        assertEquals(28_000f * sunny16Exposure, STUDIO_INDIRECT_LIGHT_INTENSITY * exposurePlan.exposureMultiplier, 1e-6f)
        assertTrue(
            "STUDIO_INDIRECT_LIGHT_INTENSITY ($STUDIO_INDIRECT_LIGHT_INTENSITY) should be in unit-exposure range",
            STUDIO_INDIRECT_LIGHT_INTENSITY in 0.5f..1.5f,
        )

        val expectedLegacyLux = mapOf(
            DressingRoomLightingPreset.SOFT_STUDIO to Triple(95_000f, 38_000f, 52_000f),
            DressingRoomLightingPreset.WARM_PORTRAIT to Triple(105_000f, 34_000f, 60_000f),
            DressingRoomLightingPreset.RIM_DRAMA to Triple(85_000f, 20_000f, 92_000f),
            DressingRoomLightingPreset.NEUTRAL_DAYLIGHT to Triple(110_000f, 48_000f, 40_000f),
        )
        assertEquals(DressingRoomLightingPreset.entries.size, expectedLegacyLux.size)

        for (preset in DressingRoomLightingPreset.entries) {
            val (legacyKey, legacyFill, legacyRim) = expectedLegacyLux.getValue(preset)
            assertEquals("${preset.name}.keyIntensity", legacyKey * sunny16Exposure, preset.keyIntensity, 1e-5f)
            assertEquals("${preset.name}.fillIntensity", legacyFill * sunny16Exposure, preset.fillIntensity, 1e-5f)
            assertEquals("${preset.name}.rimIntensity", legacyRim * sunny16Exposure, preset.rimIntensity, 1e-5f)
            assertTrue("${preset.name}.keyIntensity in unit-exposure range", preset.keyIntensity in 1.5f..3.5f)
            assertTrue("${preset.name}.fillIntensity in unit-exposure range", preset.fillIntensity in 0.4f..2.0f)
            assertTrue("${preset.name}.rimIntensity in unit-exposure range", preset.rimIntensity in 0.8f..3.0f)
            assertEquals("${preset.name}.backdropRgba alpha unchanged", 1.0f, preset.backdropRgba[3], 0f)
        }
    }

    @Test
    fun studioReflectionsCubemapPreservesNormalizedSoftboxWeightsAfterRescaling() {
        assertEquals(100_000f / STUDIO_SUNNY16_EXPOSURE_SCALE, STUDIO_REFLECTION_LOBE_REFERENCE_INTENSITY, 1e-6f)

        val expectedWeights = mapOf(
            DressingRoomLightingPreset.SOFT_STUDIO to Triple(0.95f, 0.38f, 0.52f),
            DressingRoomLightingPreset.WARM_PORTRAIT to Triple(1.05f, 0.34f, 0.60f),
            DressingRoomLightingPreset.RIM_DRAMA to Triple(0.85f, 0.20f, 0.92f),
            DressingRoomLightingPreset.NEUTRAL_DAYLIGHT to Triple(1.10f, 0.48f, 0.40f),
        )

        for (preset in DressingRoomLightingPreset.entries) {
            val (expectedKeyW, expectedFillW, expectedRimW) = expectedWeights.getValue(preset)
            assertEquals(
                "${preset.name} normalized key weight",
                expectedKeyW,
                (preset.keyIntensity / STUDIO_REFLECTION_LOBE_REFERENCE_INTENSITY).coerceAtLeast(0.1f),
                1e-5f,
            )
            assertEquals(
                "${preset.name} normalized fill weight",
                expectedFillW,
                (preset.fillIntensity / STUDIO_REFLECTION_LOBE_REFERENCE_INTENSITY).coerceAtLeast(0.05f),
                1e-5f,
            )
            assertEquals(
                "${preset.name} normalized rim weight",
                expectedRimW,
                (preset.rimIntensity / STUDIO_REFLECTION_LOBE_REFERENCE_INTENSITY).coerceAtLeast(0.05f),
                1e-5f,
            )

            // Confirm mip 0 peak radiance reflects full-strength softboxes (not clamped to 0.1f floor).
            val cubemap = generateStudioReflectionsCubemap(preset)
            var peakLuma = 0f
            val s = cubemap.levelSize(0)
            for (face in 0 until DynamicCubemap.FACE_COUNT) {
                for (y in 0 until s) {
                    for (x in 0 until s) {
                        val rgb = cubemap.unpackTexel(0, face, x, y)
                        val luma = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2]
                        if (luma > peakLuma) peakLuma = luma
                    }
                }
            }
            assertTrue(
                "${preset.name} mip 0 peak luma ($peakLuma) should exceed 2.0f with uncollapsed softbox weights",
                peakLuma > 2.0f,
            )
        }
    }

    @Test
    fun bomPbrSentinelsUploadLinearTexturesWithoutCountingRawSentinels() {
        val cache = AssetCacheManager(tempFolder.newFolder("bom_pbr_cache"), initialGridKey = "agni")
        val bakedUpperId = UUID.randomUUID()
        val bakedLowerId = UUID.randomUUID()
        val bakedSkirtId = UUID.randomUUID()
        val bomMatId = UUID.randomUUID()
        val invalidMatId = UUID.randomUUID()

        val sampleJ2k = J2kEncoder.encode(
            width = 4,
            height = 4,
            components = 3,
            pixels = ByteArray(4 * 4 * 3) { 0x80.toByte() },
        ).bytes
        cache.textures.put("tex_$bakedUpperId", sampleJ2k)
        cache.textures.put("tex_$bakedLowerId", sampleJ2k)
        cache.textures.put("tex_$bakedSkirtId", sampleJ2k)

        val bomGltfJson = """
            {
              "materials": [{
                "pbrMetallicRoughness": {
                  "baseColorFactor": [1, 1, 1, 1],
                  "baseColorTexture": {"index": 0},
                  "metallicRoughnessTexture": {"index": 2}
                },
                "normalTexture": {"index": 1},
                "occlusionTexture": {"index": 3},
                "emissiveTexture": {"index": 4}
              }],
              "textures": [
                {"source": 0},
                {"source": 1},
                {"source": 2},
                {"source": 3},
                {"source": 4}
              ],
              "images": [
                {"uri": "${AvatarTextureSlots.BOM_UPPER}"},
                {"uri": "${AvatarTextureSlots.BOM_UPPER}"},
                {"uri": "${AvatarTextureSlots.BOM_LOWER}"},
                {"uri": "${AvatarTextureSlots.BOM_SKIRT}"},
                {"uri": "${AvatarTextureSlots.BOM_AUX1}"}
              ]
            }
        """.trimIndent().replace("\n", "")
        val bomMatBytes = "{'version':'1.1','type':'GLTF 2.0','data':'${bomGltfJson.replace("\\", "\\\\").replace("'", "\\'")}'}"
            .toByteArray(Charsets.UTF_8)
        cache.gltfAssets.put("mat_$bomMatId", bomMatBytes)

        val invalidGltfJson = """
            {
              "materials": [{
                "pbrMetallicRoughness": {
                  "baseColorFactor": [1, 1, 1, 1],
                  "baseColorTexture": {"index": 0},
                  "metallicRoughnessTexture": {"index": 1}
                },
                "normalTexture": {"index": 2}
              }],
              "textures": [{"source": 0}, {"source": 1}, {"source": 2}],
              "images": [
                {"uri": "${AvatarTextureSlots.IMG_INVISIBLE}"},
                {"uri": "${FaceAppearance.NULL_ID}"},
                {"uri": "${FaceAppearance.BLANK_ID}"}
              ]
            }
        """.trimIndent().replace("\n", "")
        val invalidMatBytes = "{'version':'1.1','type':'GLTF 2.0','data':'${invalidGltfJson.replace("\\", "\\\\").replace("'", "\\'")}'}"
            .toByteArray(Charsets.UTF_8)
        cache.gltfAssets.put("mat_$invalidMatId", invalidMatBytes)

        // Supply LOWER_BAKED only via avatar textureEntryBytes to exercise AvatarAppearanceResolver.bakedTextureFor.
        val avatarTe = TextureEntry(
            default = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            faces = mapOf(
                AvatarTextureSlots.LOWER_BAKED to FaceAppearance(bakedLowerId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            ),
        )
        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            textureEntryBytes = avatarTe.serialize(),
            bakedSlotTextures = mapOf(
                AvatarTextureSlots.UPPER_BAKED to bakedUpperId,
                AvatarTextureSlots.SKIRT_BAKED to bakedSkirtId,
            ),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 300L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    position = SnapshotVec3(0f, 0f, 0f),
                    rotation = SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = null,
                    sculptType = 0,
                    textureEntryBytes = ByteArray(0),
                    materialIds = listOf(bomMatId, invalidMatId),
                    primParams = PrimParams(),
                ),
            ),
        )

        val audit = OfflineDressingRoomAssetLoader.auditSnapshot(snapshot, "agni", cache)
        assertEquals(2, audit.totalMaterials)
        assertEquals(2, audit.cachedMaterials)
        assertEquals(3, audit.totalTextures)
        assertEquals(3, audit.cachedTextures)

        val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(snapshot, "agni", cache, maxTextureDim = 64)
        assertEquals(3, loaded.audit.totalTextures)
        assertEquals(3, loaded.audit.cachedTextures)
        assertEquals(setOf(bakedUpperId, bakedLowerId, bakedSkirtId), loaded.textures.keys)
        assertTrue(loaded.nonEssentialPbrTextureIds.isEmpty())

        val keys = collectDressingRoomTextureKeys(snapshot, loaded.materials)
        assertTrue(DressingRoomTextureKey(bakedUpperId, TextureColorSpace.SRGB) in keys)
        assertTrue(DressingRoomTextureKey(bakedUpperId, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL) in keys)
        assertTrue(DressingRoomTextureKey(bakedLowerId, TextureColorSpace.LINEAR) in keys)
        assertTrue(DressingRoomTextureKey(bakedSkirtId, TextureColorSpace.LINEAR) in keys)
        for (sentinel in listOf(
            AvatarTextureSlots.BOM_UPPER,
            AvatarTextureSlots.BOM_LOWER,
            AvatarTextureSlots.BOM_SKIRT,
            AvatarTextureSlots.BOM_AUX1,
            AvatarTextureSlots.IMG_INVISIBLE,
            FaceAppearance.NULL_ID,
            FaceAppearance.BLANK_ID,
        )) {
            assertFalse(DressingRoomTextureKey(sentinel, TextureColorSpace.SRGB) in keys)
            assertFalse(DressingRoomTextureKey(sentinel, TextureColorSpace.LINEAR) in keys)
        }

        val gpuCache = DressingRoomTextureCache<FakeGpuTexture>(supportsSrgbTextureUpload = true)
        var nextHandle = 1
        gpuCache.uploadMissing(keys, loaded.textures) { _, format ->
            FakeGpuTexture(handle = nextHandle++, format = format)
        }

        val upperColor = gpuCache.colorTexture(bakedUpperId)
        val upperNormal = gpuCache.normalTexture(bakedUpperId)
        val lowerLinear = gpuCache.linearTexture(bakedLowerId)
        val skirtLinear = gpuCache.linearTexture(bakedSkirtId)
        assertNotNull(upperColor)
        assertNotNull(upperNormal)
        assertNotSame(upperColor, upperNormal)
        assertEquals(Texture.InternalFormat.SRGB8_A8, upperColor?.format)
        assertEquals(Texture.InternalFormat.RGBA8, upperNormal?.format)
        assertEquals(Texture.InternalFormat.RGBA8, lowerLinear?.format)
        assertEquals(Texture.InternalFormat.RGBA8, skirtLinear?.format)
        assertNull(gpuCache.linearTexture(AvatarTextureSlots.BOM_UPPER))
        assertNull(gpuCache.colorTexture(AvatarTextureSlots.BOM_AUX1))
    }

    @Test
    fun resolveOfflineAttachmentFaceKeepsOpaqueGltfVisibleOnInvisibleLegacyFace() {
        val invisibleLegacyFace = FaceAppearance(
            textureId = AvatarTextureSlots.IMG_INVISIBLE,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val opaquePbrNoBaseColor = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0f,
            roughness = 0.8f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = false,
            textures = emptyMap(),
            transforms = emptyMap(),
        )

        val opaqueDecision = resolveOfflineAttachmentFace(
            faceApp = invisibleLegacyFace,
            pbr = opaquePbrNoBaseColor,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            allowLit = true,
        )
        assertFalse(opaqueDecision.isHidden)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, opaqueDecision.shader)
        assertEquals(ResolvedAlphaKind.OPAQUE, opaqueDecision.resolvedAlpha.kind)
        assertNull(opaqueDecision.baseTextureId)

        val blendDecision = resolveOfflineAttachmentFace(
            faceApp = invisibleLegacyFace,
            pbr = opaquePbrNoBaseColor.copy(alphaMode = AlphaMode.BLEND),
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            allowLit = true,
        )
        assertTrue(blendDecision.isHidden)

        val legacyDecision = resolveOfflineAttachmentFace(
            faceApp = invisibleLegacyFace,
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            allowLit = true,
        )
        assertTrue(legacyDecision.isHidden)

        val concreteBaseId = UUID.randomUUID()
        val opaqueWithBaseColor = resolveOfflineAttachmentFace(
            faceApp = invisibleLegacyFace,
            pbr = opaquePbrNoBaseColor.copy(textures = mapOf(TextureSlot.BASE_COLOR to concreteBaseId)),
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            allowLit = true,
        )
        assertFalse(opaqueWithBaseColor.isHidden)
        assertEquals(concreteBaseId, opaqueWithBaseColor.baseTextureId)
    }

    @Test
    fun resolveOfflineAttachmentPbrMergesCachedMaterialWithOverridesAndHandlesOverrideOnlyFaces() {
        val scene = SceneStore()
        val baseMatId = UUID.randomUUID()
        val missingMatId = UUID.randomUUID()
        val baseTexId = UUID.randomUUID()
        val overrideNormalId = UUID.randomUUID()
        val overrideOnlyBaseId = UUID.randomUUID()

        val cachedBase = GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallicFactor = 0.2f,
            roughnessFactor = 0.8f,
            alphaMode = AlphaMode.OPAQUE,
            doubleSided = false,
            textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
        )
        val materials = mapOf(baseMatId to cachedBase)

        val attachment = SimObject(
            localId = 1_000_100L,
            fullId = UUID.randomUUID(),
            parentId = 1_000_001L,
            attachmentPoint = 1,
            materialIds = listOf(baseMatId, FaceAppearance.NULL_ID, missingMatId),
        )
        scene.putObject(attachment)
        scene.setLocalFaceOverride(
            localId = attachment.localId,
            faceIndex = 0,
            override = MaterialOverride(
                baseColor = floatArrayOf(0.5f, 0.25f, 0.75f, 0.8f),
                roughnessFactor = 0.3f,
                alphaMode = AlphaMode.BLEND,
                doubleSided = true,
                textures = listOf(null, overrideNormalId),
                transforms = mapOf(
                    TextureSlot.BASE_COLOR to TextureTransformOverride(scaleU = 2f, scaleV = 2f),
                ),
            ),
        )
        scene.setLocalFaceOverride(
            localId = attachment.localId,
            faceIndex = 1,
            override = MaterialOverride(
                baseColor = floatArrayOf(0.9f, 0.1f, 0.2f, 1f),
                alphaMode = AlphaMode.MASK,
                alphaCutoff = 0.35f,
                doubleSided = true,
                textures = listOf(overrideOnlyBaseId),
            ),
        )

        // Face 0: cached base material + per-face override merged.
        val face0Pbr = resolveOfflineAttachmentPbr(attachment, 0, scene, materials)
        assertNotNull(face0Pbr)
        assertEquals(0.5f, face0Pbr!!.baseColor[0], 1e-5f)
        assertEquals(0.25f, face0Pbr.baseColor[1], 1e-5f)
        assertEquals(0.75f, face0Pbr.baseColor[2], 1e-5f)
        assertEquals(0.8f, face0Pbr.baseColor[3], 1e-5f)
        assertEquals(0.2f, face0Pbr.metallic, 1e-5f)
        assertEquals(0.3f, face0Pbr.roughness, 1e-5f)
        assertEquals(AlphaMode.BLEND, face0Pbr.alphaMode)
        assertTrue(face0Pbr.doubleSided)
        assertEquals(baseTexId, face0Pbr.textures[TextureSlot.BASE_COLOR])
        assertEquals(overrideNormalId, face0Pbr.textures[TextureSlot.NORMAL])
        assertEquals(2f, face0Pbr.transforms[TextureSlot.BASE_COLOR]?.scaleU ?: 0f, 1e-5f)

        // Face 1: NULL_ID base material + override -> still resolves override-only PBR.
        val face1Pbr = resolveOfflineAttachmentPbr(attachment, 1, scene, materials)
        assertNotNull(face1Pbr)
        assertEquals(0.9f, face1Pbr!!.baseColor[0], 1e-5f)
        assertEquals(AlphaMode.MASK, face1Pbr.alphaMode)
        assertEquals(0.35f, face1Pbr.alphaCutoff, 1e-5f)
        assertTrue(face1Pbr.doubleSided)
        assertEquals(overrideOnlyBaseId, face1Pbr.textures[TextureSlot.BASE_COLOR])

        // Face 2: missing/evicted base material and no override -> returns null.
        assertNull(resolveOfflineAttachmentPbr(attachment, 2, scene, materials))
    }

    @Test
    fun refreshHiddenClassicSlotsHidesClassicBodyWhenBomSentinelIsOnlyInMaterialOverride() {
        val avatarId = UUID.randomUUID()
        val meshAssetId = UUID.randomUUID()
        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = avatarId,
            attachments = listOf(
                SnapshotAttachment(
                    localId = 400L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    sculptAssetId = meshAssetId,
                    sculptType = 5,
                    materialIds = emptyList(),
                    materialOverrides = mapOf(
                        0 to MaterialOverride(
                            textures = listOf(AvatarTextureSlots.BOM_UPPER),
                        ),
                        1 to MaterialOverride(
                            textures = listOf(AvatarTextureSlots.BOM_LOWER),
                        ),
                    ),
                ),
            ),
        )

        val offlineScene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(offlineScene)
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updatePoses(
            all = offlineScene.snapshot(),
            scene = offlineScene,
            dt = 0.016f,
            nowNanos = 1_000_000L,
            ownAvatarId = hydrated.avatarFullId,
        )
        val readyIds = hydrated.attachmentLocalIds.toSet()

        val changed = coordinator.refreshHiddenClassicSlots(
            scene = offlineScene,
            readyAttachmentIds = readyIds,
            pbrResolver = { obj, faceIdx ->
                resolveOfflineAttachmentPbr(obj, faceIdx, offlineScene, emptyMap())
            },
        )
        assertTrue(hydrated.avatarLocalId in changed)
        assertTrue(coordinator.isClassicSlotHidden(hydrated.avatarLocalId, AvatarTextureSlots.UPPER_BAKED))
        assertTrue(coordinator.isClassicSlotHidden(hydrated.avatarLocalId, AvatarTextureSlots.LOWER_BAKED))
        assertFalse(coordinator.isClassicSlotHidden(hydrated.avatarLocalId, AvatarTextureSlots.HEAD_BAKED))
    }

    @Test
    fun resolveOfflineAttachmentFaceUsesSnapshotBakedSlotTexturesWithoutAppearanceOrAvatarTe() {
        val bakedUpperId = UUID.randomUUID()
        val bakedNormalId = UUID.randomUUID()
        val bakedMrId = UUID.randomUUID()
        val bakedOccId = UUID.randomUUID()
        val bakedEmissiveId = UUID.randomUUID()

        val pbrWithBomChannels = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0.5f,
            roughness = 0.5f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = false,
            textures = mapOf(
                TextureSlot.BASE_COLOR to AvatarTextureSlots.BOM_UPPER,
                TextureSlot.NORMAL to AvatarTextureSlots.BOM_LOWER,
                TextureSlot.METALLIC_ROUGHNESS to AvatarTextureSlots.BOM_HEAD,
                TextureSlot.OCCLUSION to AvatarTextureSlots.BOM_SKIRT,
                TextureSlot.EMISSIVE to AvatarTextureSlots.BOM_AUX1,
            ),
            transforms = emptyMap(),
        )
        val faceApp = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val snapshotBakedSlots = mapOf(
            AvatarTextureSlots.UPPER_BAKED to bakedUpperId,
            AvatarTextureSlots.LOWER_BAKED to bakedNormalId,
            AvatarTextureSlots.HEAD_BAKED to bakedMrId,
            AvatarTextureSlots.SKIRT_BAKED to bakedOccId,
            AvatarTextureSlots.AUX1_BAKED to bakedEmissiveId,
        )

        val decision = resolveOfflineAttachmentFace(
            faceApp = faceApp,
            pbr = pbrWithBomChannels,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = emptyMap(),
            allowLit = true,
            bakedSlotTextures = snapshotBakedSlots,
        )
        assertFalse(decision.isHidden)
        assertEquals(bakedUpperId, decision.baseTextureId)
        assertEquals(bakedNormalId, decision.normalTextureId)
        assertEquals(bakedMrId, decision.mrTextureId)
        assertEquals(bakedOccId, decision.occlusionTextureId)
        assertEquals(bakedEmissiveId, decision.emissiveTextureId)
    }

    @Test
    fun overrideTexturesAuditDecodeWithPriorityAndCollectPerSlotColorSpaces() {
        val cache = AssetCacheManager(tempFolder.newFolder("override_pbr_cache"), initialGridKey = "agni")
        val bakedUpperId = UUID.randomUUID()
        val overrideBaseId = UUID.randomUUID()
        val overrideNormalId = UUID.randomUUID()
        val overrideMrId = UUID.randomUUID()
        val overrideEmissiveId = UUID.randomUUID()
        val overrideSpecularId = UUID.randomUUID()

        val sampleJ2k = J2kEncoder.encode(
            width = 4,
            height = 4,
            components = 4,
            pixels = ByteArray(4 * 4 * 4) { 0x66.toByte() },
        ).bytes
        for (id in listOf(
            bakedUpperId,
            overrideBaseId,
            overrideNormalId,
            overrideMrId,
            overrideEmissiveId,
            overrideSpecularId,
        )) {
            cache.textures.put("tex_$id", sampleJ2k)
        }

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            bakedSlotTextures = mapOf(AvatarTextureSlots.UPPER_BAKED to bakedUpperId),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 500L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    materialOverrides = mapOf(
                        0 to MaterialOverride(
                            textures = listOf(
                                overrideBaseId,
                                overrideNormalId,
                                overrideMrId,
                                overrideEmissiveId,
                                overrideSpecularId,
                            ),
                        ),
                        1 to MaterialOverride(
                            textures = listOf(
                                AvatarTextureSlots.BOM_UPPER,
                                AvatarTextureSlots.BOM_UPPER,
                            ),
                        ),
                    ),
                ),
            ),
        )

        val audit = OfflineDressingRoomAssetLoader.auditSnapshot(snapshot, "agni", cache)
        assertEquals(6, audit.totalTextures)
        assertEquals(6, audit.cachedTextures)

        val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(snapshot, "agni", cache, maxTextureDim = 64)
        assertEquals(6, loaded.textures.size)
        assertEquals(
            setOf(overrideNormalId, overrideMrId, overrideEmissiveId, overrideSpecularId),
            loaded.nonEssentialPbrTextureIds,
        )
        assertFalse(bakedUpperId in loaded.nonEssentialPbrTextureIds)
        assertFalse(overrideBaseId in loaded.nonEssentialPbrTextureIds)

        // Verify byte budget prioritizes baked + override BASE_COLOR before override auxiliary maps.
        val twoTexBudget = 2L * 4L * 4L * 4L
        val capped = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = snapshot,
            gridKey = "agni",
            assetCacheManager = cache,
            maxTextureDim = 64,
            maxDecodedBytes = twoTexBudget,
        )
        assertEquals(setOf(bakedUpperId, overrideBaseId), capped.textures.keys)

        // Verify per-slot sRGB vs LINEAR color spaces.
        val keys = collectDressingRoomTextureKeys(snapshot, emptyMap())
        assertTrue(DressingRoomTextureKey(bakedUpperId, TextureColorSpace.SRGB) in keys)
        assertTrue(DressingRoomTextureKey(bakedUpperId, TextureColorSpace.LINEAR) in keys)
        assertTrue(DressingRoomTextureKey(overrideBaseId, TextureColorSpace.SRGB) in keys)
        assertFalse(DressingRoomTextureKey(overrideBaseId, TextureColorSpace.LINEAR) in keys)
        assertTrue(DressingRoomTextureKey(overrideNormalId, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL) in keys)
        assertFalse(DressingRoomTextureKey(overrideNormalId, TextureColorSpace.SRGB) in keys)
        assertTrue(DressingRoomTextureKey(overrideMrId, TextureColorSpace.LINEAR) in keys)
        assertFalse(DressingRoomTextureKey(overrideMrId, TextureColorSpace.SRGB) in keys)
        assertTrue(DressingRoomTextureKey(overrideEmissiveId, TextureColorSpace.SRGB) in keys)
        assertFalse(DressingRoomTextureKey(overrideEmissiveId, TextureColorSpace.LINEAR) in keys)
        assertTrue(DressingRoomTextureKey(overrideSpecularId, TextureColorSpace.SRGB) in keys)
        assertFalse(DressingRoomTextureKey(overrideSpecularId, TextureColorSpace.LINEAR) in keys)
        assertFalse(DressingRoomTextureKey(AvatarTextureSlots.BOM_UPPER, TextureColorSpace.SRGB) in keys)
        assertFalse(DressingRoomTextureKey(AvatarTextureSlots.BOM_UPPER, TextureColorSpace.LINEAR) in keys)
    }

    @Test
    fun animeshSkinPartitioningIsolatesAnimeshOverridesFromAvatarAndGroupsMultiPrimLinksets() {
        val avatarMeshId = UUID.randomUUID()
        val singleAnimeshMeshId = UUID.randomUUID()
        val multiPrimChildMeshId = UUID.randomUUID()
        val staticMeshId = UUID.randomUUID()

        val identityMat = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val avatarSkin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = identityMat.copyOf(),
            inverseBind = listOf(identityMat.copyOf()),
            altInverseBind = null,
            pelvisOffset = 0f,
        )
        val animeshAltBind = identityMat.copyOf().apply {
            this[12] = 0.25f
            this[13] = -0.15f
            this[14] = 0.40f
        }
        val singleAnimeshSkin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = identityMat.copyOf(),
            inverseBind = listOf(identityMat.copyOf()),
            altInverseBind = listOf(animeshAltBind),
            pelvisOffset = 0.65f,
        )
        val multiPrimChildSkin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = identityMat.copyOf(),
            inverseBind = listOf(identityMat.copyOf()),
            altInverseBind = null,
            pelvisOffset = -0.30f,
        )

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 100L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1, // Chest
                    sculptAssetId = avatarMeshId,
                    sculptType = 5,
                    isAnimesh = false,
                ),
                SnapshotAttachment(
                    localId = 200L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 4, // Right Shoulder
                    scale = SnapshotVec3(0.5f, 0.5f, 0.8f),
                    sculptAssetId = singleAnimeshMeshId,
                    sculptType = 5,
                    isAnimesh = true,
                ),
                SnapshotAttachment(
                    localId = 300L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 3, // Left Shoulder
                    scale = SnapshotVec3(0.4f, 0.4f, 0.6f),
                    isAnimesh = true,
                ),
                SnapshotAttachment(
                    localId = 301L,
                    parentId = 300L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 0,
                    scale = SnapshotVec3(0.2f, 0.2f, 0.3f),
                    sculptAssetId = multiPrimChildMeshId,
                    sculptType = 5,
                    isAnimesh = false,
                ),
                SnapshotAttachment(
                    localId = 400L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2, // Skull
                    sculptAssetId = staticMeshId,
                    sculptType = 5,
                    isAnimesh = false,
                ),
            ),
        )

        val scene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(scene)
        val singleAnimeshLocalId = hydrated.attachmentLocalIds[1]
        val multiPrimRootLocalId = hydrated.attachmentLocalIds[2]
        val multiPrimChildLocalId = hydrated.attachmentLocalIds[3]

        val meshes = mapOf(
            avatarMeshId to LlMesh.Decoded(lod = "high", faces = emptyList(), hasSkin = true, skin = avatarSkin),
            singleAnimeshMeshId to LlMesh.Decoded(lod = "high", faces = emptyList(), hasSkin = true, skin = singleAnimeshSkin),
            multiPrimChildMeshId to LlMesh.Decoded(lod = "high", faces = emptyList(), hasSkin = true, skin = multiPrimChildSkin),
            staticMeshId to LlMesh.Decoded(lod = "high", faces = emptyList(), hasSkin = false, skin = null),
        )

        val partition = partitionOfflineRiggedSkins(
            scene = scene,
            avatarLocalId = hydrated.avatarLocalId,
            attachmentLocalIds = hydrated.attachmentLocalIds,
            meshes = meshes,
        )

        assertFalse(partition.isEmpty)
        assertEquals(mapOf(hydrated.avatarLocalId to listOf(avatarSkin)), partition.avatarSkins)
        assertEquals(
            mapOf(
                singleAnimeshLocalId to listOf(singleAnimeshSkin),
                multiPrimRootLocalId to listOf(multiPrimChildSkin),
            ),
            partition.animeshSkins,
        )
        assertFalse(multiPrimChildLocalId in partition.animeshSkins)

        // Verify SharedAvatarPoseCoordinator isolates Animesh joint overrides and pelvis offset
        // from the avatar skeleton while applying them to the Animesh root pose.
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updateJointOverrides(
            avatarSkins = partition.avatarSkins,
            animeshSkins = partition.animeshSkins,
        )
        coordinator.updatePoses(
            all = scene.snapshot(),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000L,
            ownAvatarId = hydrated.avatarFullId,
        )

        val baselineCoordinator = SharedAvatarPoseCoordinator()
        baselineCoordinator.updatePoses(
            all = scene.snapshot(),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000L,
            ownAvatarId = hydrated.avatarFullId,
        )

        val avatarPose = coordinator.poseFor(hydrated.avatarLocalId)
        val baselineAvatarPose = baselineCoordinator.poseFor(hydrated.avatarLocalId)
        assertNotNull(avatarPose)
        assertNotNull(baselineAvatarPose)
        assertEquals(
            baselineAvatarPose!!.attachmentTransform(4).first.z,
            avatarPose!!.attachmentTransform(4).first.z,
            1e-4f,
        )
        assertEquals(
            baselineAvatarPose.attachmentTransform(4).first.x,
            avatarPose.attachmentTransform(4).first.x,
            1e-4f,
        )

        val animeshPose = coordinator.animeshPoseFor(singleAnimeshLocalId)
        val baselineAnimeshPose = baselineCoordinator.animeshPoseFor(singleAnimeshLocalId)
        assertNotNull(animeshPose)
        assertNotNull(baselineAnimeshPose)
        assertEquals(
            baselineAnimeshPose!!.attachmentTransform(10).first.z + 0.65f,
            animeshPose!!.attachmentTransform(10).first.z,
            1e-3f,
        )
    }

    @Test
    fun offlineAttachmentPlacementRoutesRiggedAnimeshMultiPrimNonAnimeshRiggedAndRigidAttachments() {
        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            avatarScale = SnapshotVec3(0.45f, 0.6f, 1.8f),
            hoverHeight = SnapshotVec3(0f, 0f, 0f),
            attachments = listOf(
                // 0: Non-Animesh rigged mesh attachment
                SnapshotAttachment(
                    localId = 100L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1, // Chest
                    position = SnapshotVec3(0.1f, 0.2f, 0.3f),
                    scale = SnapshotVec3(0.5f, 0.5f, 0.5f),
                    isAnimesh = false,
                ),
                // 1: Single-prim rigged Animesh attachment on Right Shoulder
                SnapshotAttachment(
                    localId = 200L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 4, // Right Shoulder
                    position = SnapshotVec3(0.05f, -0.04f, 0.08f),
                    scale = SnapshotVec3(0.5f, 0.5f, 0.75f),
                    isAnimesh = true,
                ),
                // 2: Multi-prim Animesh root on Left Shoulder
                SnapshotAttachment(
                    localId = 300L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 3, // Left Shoulder
                    position = SnapshotVec3(0.02f, 0.06f, 0.04f),
                    scale = SnapshotVec3(0.4f, 0.4f, 0.6f),
                    isAnimesh = true,
                ),
                // 3: Multi-prim Animesh child prim (isAnimesh = false, inherits from root)
                SnapshotAttachment(
                    localId = 301L,
                    parentId = 300L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 0,
                    position = SnapshotVec3(0.12f, 0.0f, 0.0f),
                    scale = SnapshotVec3(0.2f, 0.2f, 0.3f),
                    isAnimesh = false,
                ),
                // 4: Multi-prim Animesh root with non-positive scale.z
                SnapshotAttachment(
                    localId = 350L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 6, // Right Hand
                    scale = SnapshotVec3(0.5f, 0.5f, 0f),
                    isAnimesh = true,
                ),
                // 5: Child prim of zero-scale Animesh root (should fall back to child scale.z)
                SnapshotAttachment(
                    localId = 351L,
                    parentId = 350L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 0,
                    scale = SnapshotVec3(0.2f, 0.2f, 0.45f),
                    isAnimesh = false,
                ),
                // 6: Rigid attachment root on Skull
                SnapshotAttachment(
                    localId = 400L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2, // Skull
                    position = SnapshotVec3(0f, 0f, 0.1f),
                    scale = SnapshotVec3(0.25f, 0.35f, 0.45f),
                    isAnimesh = false,
                ),
                // 7: Rigid attachment child prim
                SnapshotAttachment(
                    localId = 401L,
                    parentId = 400L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 0,
                    position = SnapshotVec3(0.15f, 0f, 0f),
                    scale = SnapshotVec3(0.1f, 0.2f, 0.3f),
                    isAnimesh = false,
                ),
            ),
        )

        val scene = SceneStore()
        val hydrated = snapshot.hydrateIntoScene(scene)
        val avatarObj = scene.get(hydrated.avatarLocalId)!!
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updatePoses(
            all = scene.snapshot(),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000L,
            ownAvatarId = hydrated.avatarFullId,
        )

        val avatarFallbackScaleZ = 1.8f
        val riggedClothingObj = scene.get(hydrated.attachmentLocalIds[0])!!
        val singleAnimeshObj = scene.get(hydrated.attachmentLocalIds[1])!!
        val multiRootObj = scene.get(hydrated.attachmentLocalIds[2])!!
        val multiChildObj = scene.get(hydrated.attachmentLocalIds[3])!!
        val zeroScaleRootObj = scene.get(hydrated.attachmentLocalIds[4])!!
        val zeroScaleChildObj = scene.get(hydrated.attachmentLocalIds[5])!!
        val rigidRootObj = scene.get(hydrated.attachmentLocalIds[6])!!
        val rigidChildObj = scene.get(hydrated.attachmentLocalIds[7])!!

        // 1. Non-Animesh rigged mesh stays at avatar origin with unit scale and avatar skeleton owner.
        val riggedClothingPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = riggedClothingObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        assertFalse(riggedClothingPlacement.isRiggedAnimesh)
        assertEquals(hydrated.avatarLocalId, riggedClothingPlacement.rigOwnerLocalId)
        assertEquals(avatarFallbackScaleZ, riggedClothingPlacement.fallbackScaleZ, 1e-5f)
        assertEquals(Vec3.ZERO, riggedClothingPlacement.position)
        assertEquals(Quat.IDENTITY, riggedClothingPlacement.rotation)
        assertEquals(Vec3(1f, 1f, 1f), riggedClothingPlacement.scale)

        // 2. Single-prim rigged Animesh skins against its own root and places on its attachment bone with unit scale.
        val singleAnimeshPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = singleAnimeshObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        val expectedSingleTransform = coordinator.attachmentWorldTransform(
            avatar = avatarObj,
            avatarWorldPos = Vec3.ZERO,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = singleAnimeshObj,
            member = singleAnimeshObj,
            scene = scene,
            isRigged = true,
            isAnimesh = true,
        )!!
        assertTrue(singleAnimeshPlacement.isRiggedAnimesh)
        assertEquals(singleAnimeshObj.localId, singleAnimeshPlacement.rigOwnerLocalId)
        assertEquals(0.75f, singleAnimeshPlacement.fallbackScaleZ, 1e-5f)
        assertEquals(expectedSingleTransform.first, singleAnimeshPlacement.position)
        assertEquals(expectedSingleTransform.second, singleAnimeshPlacement.rotation)
        assertEquals(Vec3(1f, 1f, 1f), singleAnimeshPlacement.scale)
        assertFalse(
            "Rigged Animesh attachment must not collapse to Vec3.ZERO",
            singleAnimeshPlacement.position == Vec3.ZERO,
        )

        // 3. Multi-prim rigged Animesh child inherits Animesh root owner, root scale.z, and root bone transform.
        val multiChildPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = multiChildObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        val expectedMultiTransform = coordinator.attachmentWorldTransform(
            avatar = avatarObj,
            avatarWorldPos = Vec3.ZERO,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = multiRootObj,
            member = multiChildObj,
            scene = scene,
            isRigged = true,
            isAnimesh = true,
        )!!
        assertTrue(multiChildPlacement.isRiggedAnimesh)
        assertEquals(multiRootObj.localId, multiChildPlacement.rigOwnerLocalId)
        assertEquals(0.6f, multiChildPlacement.fallbackScaleZ, 1e-5f)
        assertEquals(expectedMultiTransform.first, multiChildPlacement.position)
        assertEquals(expectedMultiTransform.second, multiChildPlacement.rotation)
        assertEquals(Vec3(1f, 1f, 1f), multiChildPlacement.scale)

        // 4. Non-positive animeshRoot.scale.z falls back to obj.scale.z.
        val zeroScaleChildPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = zeroScaleChildObj,
            scene = scene,
            isRigged = true,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        assertTrue(zeroScaleChildPlacement.isRiggedAnimesh)
        assertEquals(zeroScaleRootObj.localId, zeroScaleChildPlacement.rigOwnerLocalId)
        assertEquals(0.45f, zeroScaleChildPlacement.fallbackScaleZ, 1e-5f)

        // 5. Rigid root and child attachments keep bone placement and member scale.
        val rigidRootPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = rigidRootObj,
            scene = scene,
            isRigged = false,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        val expectedRigidRoot = coordinator.attachmentWorldTransform(
            avatar = avatarObj,
            avatarWorldPos = Vec3.ZERO,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = rigidRootObj,
            member = rigidRootObj,
            scene = scene,
            isRigged = false,
            isAnimesh = false,
        )!!
        assertFalse(rigidRootPlacement.isRiggedAnimesh)
        assertEquals(expectedRigidRoot.first, rigidRootPlacement.position)
        assertEquals(expectedRigidRoot.second, rigidRootPlacement.rotation)
        assertEquals(Vec3(0.25f, 0.35f, 0.45f), rigidRootPlacement.scale)

        val rigidChildPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = rigidChildObj,
            scene = scene,
            isRigged = false,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        val expectedRigidChild = coordinator.attachmentWorldTransform(
            avatar = avatarObj,
            avatarWorldPos = Vec3.ZERO,
            avatarWorldRot = Quat.IDENTITY,
            attachRoot = rigidRootObj,
            member = rigidChildObj,
            scene = scene,
            isRigged = false,
            isAnimesh = false,
        )!!
        assertFalse(rigidChildPlacement.isRiggedAnimesh)
        assertEquals(expectedRigidChild.first, rigidChildPlacement.position)
        assertEquals(expectedRigidChild.second, rigidChildPlacement.rotation)
        assertEquals(Vec3(0.1f, 0.2f, 0.3f), rigidChildPlacement.scale)

        // 6. Unrigged prim inside an Animesh linkset keeps rigid attachment scale behavior.
        val unriggedAnimeshPlacement = resolveOfflineAttachmentPlacement(
            avatarObj = avatarObj,
            obj = singleAnimeshObj,
            scene = scene,
            isRigged = false,
            avatarFallbackScaleZ = avatarFallbackScaleZ,
            attachmentTransform = coordinator::attachmentWorldTransform,
        )
        assertFalse(unriggedAnimeshPlacement.isRiggedAnimesh)
        assertEquals(Vec3(0.5f, 0.5f, 0.75f), unriggedAnimeshPlacement.scale)
    }

    @Test
    fun resolveOfflineAttachmentFaceAppliesLegacyAlphaModesMapsAndRespectsStrictGltfPrecedence() {
        val diffuseTexId = UUID.randomUUID()
        val transparentDiffuseTexId = UUID.randomUUID()
        val legacyNormId = UUID.randomUUID()
        val legacySpecId = UUID.randomUUID()
        val gltfNormId = UUID.randomUUID()
        val gltfMrId = UUID.randomUUID()
        val legacyMatId = UUID.randomUUID()

        val alphaBearingTex = TextureData(
            width = 4,
            height = 4,
            hasAlpha = true,
            levels = listOf(ByteArray(4 * 4 * 4) { 0x80.toByte() }),
            isFullyTransparent = false,
            isTopDown = true,
        )
        val fullyTransparentTex = TextureData(
            width = 4,
            height = 4,
            hasAlpha = true,
            levels = listOf(ByteArray(4 * 4 * 4) { 0 }),
            isFullyTransparent = true,
            isTopDown = true,
        )
        val decodedTextures = mapOf(
            diffuseTexId to alphaBearingTex,
            transparentDiffuseTexId to fullyTransparentTex,
        )

        val normTransform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val specTransform = TextureTransform(offsetU = -0.2f, offsetV = 0.3f, scaleU = 4f, scaleV = 4f, rotation = 0.25f)
        val maskLegacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = legacyNormId,
            normTransform = normTransform,
            specMap = legacySpecId,
            specTransform = specTransform,
            specColorR = 0.8f,
            specColorG = 0.6f,
            specColorB = 0.4f,
            specExp = 100,
            envIntensity = 30,
        )
        val noneLegacyMat = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.NONE)
        val emissiveLegacyMat = LegacyMaterial(diffuseAlphaMode = LegacyAlphaMode.EMISSIVE)

        val faceApp = FaceAppearance(
            textureId = diffuseTexId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            materialId = legacyMatId,
        )
        val transparentFaceApp = faceApp.copy(textureId = transparentDiffuseTexId)

        // Lookup helper resolves embedded legacy materials by FaceAppearance.materialId.
        assertEquals(maskLegacyMat, resolveOfflineAttachmentLegacyMaterial(faceApp, mapOf(legacyMatId to maskLegacyMat)))
        assertNull(resolveOfflineAttachmentLegacyMaterial(faceApp.copy(materialId = FaceAppearance.NULL_ID), mapOf(legacyMatId to maskLegacyMat)))

        // 1. Legacy MASK routes with normalizedAlphaCutoff, binds normMap/specMap, and converts to dielectric PBR.
        val maskDecision = resolveOfflineAttachmentFace(
            faceApp = faceApp,
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = maskLegacyMat,
        )
        assertEquals(ResolvedAlphaKind.MASK, maskDecision.resolvedAlpha.kind)
        assertEquals(128f / 255f, maskDecision.resolvedAlpha.alphaCutoff, 1e-5f)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, maskDecision.shader)
        assertEquals(legacyNormId, maskDecision.normalTextureId)
        assertEquals(legacySpecId, maskDecision.mrTextureId)
        assertTrue(maskDecision.legacyNormalUv)
        assertFalse(maskDecision.emissiveMask)
        assertNotNull(maskDecision.effectivePbr)
        assertEquals(0f, maskDecision.effectivePbr!!.metallic, 1e-5f)
        assertEquals(normTransform, maskDecision.effectivePbr!!.transforms[TextureSlot.NORMAL])
        assertEquals(specTransform, maskDecision.effectivePbr!!.legacySpecular?.specTransform)

        // 2. Legacy NONE keeps face visible on fully transparent diffuse texture without emissive mask.
        val noneDecision = resolveOfflineAttachmentFace(
            faceApp = transparentFaceApp,
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = noneLegacyMat,
        )
        assertFalse(noneDecision.isHidden)
        assertEquals(ResolvedAlphaKind.OPAQUE, noneDecision.resolvedAlpha.kind)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, noneDecision.shader)
        assertFalse(noneDecision.emissiveMask)

        // 3. Legacy EMISSIVE keeps face visible on fully transparent diffuse texture and enables emissiveMask.
        val emissiveDecision = resolveOfflineAttachmentFace(
            faceApp = transparentFaceApp,
            pbr = null,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = emissiveLegacyMat,
        )
        assertFalse(emissiveDecision.isHidden)
        assertEquals(ResolvedAlphaKind.OPAQUE, emissiveDecision.resolvedAlpha.kind)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, emissiveDecision.shader)
        assertTrue(emissiveDecision.emissiveMask)

        // 4. Strict glTF PBR precedence: pbr overrides legacy alpha mode, cutoff, normal/spec maps, and flags.
        val gltfPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0.9f,
            roughness = 0.2f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.BLEND,
            alphaCutoff = 0.75f,
            doubleSided = true,
            textures = mapOf(
                TextureSlot.NORMAL to gltfNormId,
                TextureSlot.METALLIC_ROUGHNESS to gltfMrId,
            ),
            transforms = emptyMap(),
        )
        val gltfOverrideDecision = resolveOfflineAttachmentFace(
            faceApp = faceApp,
            pbr = gltfPbr,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = maskLegacyMat,
        )
        assertEquals(ResolvedAlphaKind.BLEND, gltfOverrideDecision.resolvedAlpha.kind)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT, gltfOverrideDecision.shader)
        assertEquals(gltfNormId, gltfOverrideDecision.normalTextureId)
        assertEquals(gltfMrId, gltfOverrideDecision.mrTextureId)
        assertEquals(gltfPbr, gltfOverrideDecision.effectivePbr)
        assertFalse(gltfOverrideDecision.legacyNormalUv)
        assertFalse(gltfOverrideDecision.emissiveMask)

        // 5. Even when glTF PBR has no secondary maps, legacy normMap/specMap must not leak through.
        val gltfNoMaps = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0.5f,
            roughness = 0.5f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = false,
            textures = emptyMap(),
            transforms = emptyMap(),
        )
        val gltfNoMapsDecision = resolveOfflineAttachmentFace(
            faceApp = faceApp,
            pbr = gltfNoMaps,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            legacyMaterial = maskLegacyMat,
        )
        assertNull(gltfNoMapsDecision.normalTextureId)
        assertNull(gltfNoMapsDecision.mrTextureId)
        assertFalse(gltfNoMapsDecision.legacyNormalUv)
        assertFalse(gltfNoMapsDecision.emissiveMask)
    }

    @Test
    fun assetLoaderPrioritizesBaseTexturesOverLegacyMapsWhenDecodedByteBudgetIsTight() {
        val cache = AssetCacheManager(tempFolder.newFolder("legacy_map_budget_cache"), initialGridKey = "agni")
        val bomHeadId = UUID.randomUUID()
        val diffuseTexId = UUID.randomUUID()
        val legacyNormId = UUID.randomUUID()
        val legacySpecId = UUID.randomUUID()
        val legacyMatId = UUID.randomUUID()

        val rgba = ByteArray(4 * 4 * 4) { 0x66.toByte() }
        val j2kBytes = J2kEncoder.encode(width = 4, height = 4, components = 4, pixels = rgba).bytes
        cache.textures.put("tex_$bomHeadId", j2kBytes)
        cache.textures.put("tex_$diffuseTexId", j2kBytes)
        cache.textures.put("tex_$legacyNormId", j2kBytes)
        cache.textures.put("tex_$legacySpecId", j2kBytes)

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            bakedSlotTextures = mapOf(AvatarTextureSlots.HEAD_BAKED to bomHeadId),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 100L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2,
                    position = SnapshotVec3.ZERO,
                    rotation = SnapshotQuat.IDENTITY,
                    scale = SnapshotVec3(1f, 1f, 1f),
                    textureEntryBytes = TextureEntry(
                        default = FaceAppearance(
                            textureId = diffuseTexId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                        faces = emptyMap(),
                    ).serialize(),
                ),
            ),
            legacyMaterials = mapOf(
                legacyMatId to LegacyMaterial(
                    diffuseAlphaMode = LegacyAlphaMode.MASK,
                    alphaMaskCutoff = 100,
                    normMap = legacyNormId,
                    specMap = legacySpecId,
                ),
            ),
        )

        // Each 4x4 RGBA8 texture is 64 bytes. Budget of 128 bytes fits only the 2 base textures.
        val tightLoaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = snapshot,
            gridKey = "agni",
            assetCacheManager = cache,
            maxTextureDim = 64,
            maxDecodedBytes = 128L,
        )
        assertTrue("BoM texture must decode first under tight budget", bomHeadId in tightLoaded.textures)
        assertTrue("Diffuse texture must decode before legacy maps", diffuseTexId in tightLoaded.textures)
        assertFalse("Legacy normMap must defer when budget is exhausted", legacyNormId in tightLoaded.textures)
        assertFalse("Legacy specMap must defer when budget is exhausted", legacySpecId in tightLoaded.textures)
        assertEquals(setOf(legacyNormId, legacySpecId), tightLoaded.nonEssentialPbrTextureIds)

        // With ample budget, all 4 textures decode and legacy maps stay marked non-essential.
        val fullLoaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = snapshot,
            gridKey = "agni",
            assetCacheManager = cache,
            maxTextureDim = 64,
            maxDecodedBytes = 4096L,
        )
        assertEquals(setOf(bomHeadId, diffuseTexId, legacyNormId, legacySpecId), fullLoaded.textures.keys)
        assertEquals(setOf(legacyNormId, legacySpecId), fullLoaded.nonEssentialPbrTextureIds)

        // GPU upload keys place primary SRGB textures ahead of legacy LINEAR norm/spec maps.
        val keys = collectDressingRoomTextureKeys(snapshot, emptyMap()).toList()
        val bomIdx = keys.indexOf(DressingRoomTextureKey(bomHeadId, TextureColorSpace.SRGB))
        val diffuseIdx = keys.indexOf(DressingRoomTextureKey(diffuseTexId, TextureColorSpace.SRGB))
        val normIdx = keys.indexOf(DressingRoomTextureKey(legacyNormId, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL))
        val specIdx = keys.indexOf(DressingRoomTextureKey(legacySpecId, TextureColorSpace.LINEAR))
        assertTrue(bomIdx >= 0)
        assertTrue(diffuseIdx >= 0)
        assertTrue(normIdx > diffuseIdx)
        assertTrue(specIdx > diffuseIdx)
    }

    @Test
    fun assetLoaderAuditsAndDecodesCachedSculptMapsAndPreservesThemAcrossTextureRelease() {
        val cache = AssetCacheManager(tempFolder.newFolder("sculpt_cache"), initialGridKey = "agni")
        val cachedSculptId = UUID.randomUUID()
        val corruptSculptId = UUID.randomUUID()
        val missingSculptId = UUID.randomUUID()
        val cachedTexId = UUID.randomUUID()

        val sculptRgb = ByteArray(8 * 8 * 3) { i -> ((i * 29) and 0xFF).toByte() }
        val sculptJ2k = J2kEncoder.encode(width = 8, height = 8, components = 3, pixels = sculptRgb).bytes
        val texRgba = ByteArray(4 * 4 * 4) { 0x7F.toByte() }
        val texJ2k = J2kEncoder.encode(width = 4, height = 4, components = 4, pixels = texRgba).bytes

        cache.textures.put("tex_$cachedSculptId", sculptJ2k)
        cache.textures.put("tex_$corruptSculptId", "corrupt-j2k-payload".toByteArray())
        cache.textures.put("tex_$cachedTexId", texJ2k)

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            bakedSlotTextures = mapOf(AvatarTextureSlots.HEAD_BAKED to cachedTexId),
            attachments = listOf(
                SnapshotAttachment(
                    localId = 101L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    position = SnapshotVec3.ZERO,
                    rotation = SnapshotQuat.IDENTITY,
                    scale = SnapshotVec3(0.5f, 0.5f, 0.5f),
                    sculptAssetId = cachedSculptId,
                    sculptType = 1,
                ),
                SnapshotAttachment(
                    localId = 102L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 2,
                    position = SnapshotVec3.ZERO,
                    rotation = SnapshotQuat.IDENTITY,
                    scale = SnapshotVec3(0.5f, 0.5f, 0.5f),
                    sculptAssetId = corruptSculptId,
                    sculptType = 2,
                ),
                SnapshotAttachment(
                    localId = 103L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 3,
                    position = SnapshotVec3.ZERO,
                    rotation = SnapshotQuat.IDENTITY,
                    scale = SnapshotVec3(0.5f, 0.5f, 0.5f),
                    sculptAssetId = missingSculptId,
                    sculptType = 4,
                ),
            ),
        )

        val preAudit = OfflineDressingRoomAssetLoader.auditSnapshot(snapshot, "agni", cache)
        assertEquals(3, preAudit.totalSculpts)
        assertEquals(2, preAudit.cachedSculpts)
        assertEquals(1, preAudit.missingSculpts)
        assertEquals(1, preAudit.totalTextures)
        assertEquals(1, preAudit.cachedTextures)
        assertEquals(4, preAudit.totalReferenced)
        assertEquals(3, preAudit.totalCached)
        assertEquals(1, preAudit.totalMissing)
        assertTrue(preAudit.hasMissingAssets)

        val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = snapshot,
            gridKey = "agni",
            assetCacheManager = cache,
            maxTextureDim = 64,
        )
        assertEquals(setOf(cachedSculptId), loaded.sculpts.keys)
        val decodedSculpt = loaded.sculpts[cachedSculptId]
        assertNotNull(decodedSculpt)
        assertEquals(8, decodedSculpt!!.width)
        assertEquals(8, decodedSculpt.height)
        assertEquals(3, decodedSculpt.components)
        assertEquals(3, loaded.audit.totalSculpts)
        assertEquals(1, loaded.audit.cachedSculpts)
        assertEquals(2, loaded.audit.missingSculpts)
        assertEquals(4, loaded.audit.totalReferenced)
        assertEquals(2, loaded.audit.totalCached)
        assertEquals(2, loaded.audit.totalMissing)
        assertTrue(loaded.audit.hasMissingAssets)

        val retained = loaded.withoutTextureBuffers()
        assertTrue("CPU RGBA8 texture buffers must be cleared", retained.textures.isEmpty())
        assertEquals("Decoded sculpt maps must be kept after texture buffer release", loaded.sculpts, retained.sculpts)
    }

    @Test
    fun resolveOfflineStaticAttachmentFacesBuildsSculptGeometryAndFallsBackToPrimWhenMissingOrInvalid() {
        val cachedSculptId = UUID.randomUUID()
        val missingSculptId = UUID.randomUUID()
        val invalidSculptId = UUID.randomUUID()

        val sculptPixels = ByteArray(8 * 8 * 3)
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val p = (y * 8 + x) * 3
                sculptPixels[p] = ((x * 255) / 7).toByte()
                sculptPixels[p + 1] = ((y * 255) / 7).toByte()
                sculptPixels[p + 2] = (((x + y) * 255) / 14).toByte()
            }
        }
        val sculptImage = J2kImage(width = 8, height = 8, components = 3, data = sculptPixels)
        val truncatedSculptImage = J2kImage(width = 8, height = 8, components = 3, data = ByteArray(0))

        val loaded = OfflineDecodedOutfitAssets(
            audit = DressingRoomAssetAudit(totalSculpts = 3, cachedSculpts = 1),
            meshes = emptyMap(),
            materials = emptyMap(),
            textures = emptyMap(),
            sculpts = mapOf(
                cachedSculptId to sculptImage,
                invalidSculptId to truncatedSculptImage,
            ),
        )

        val sculptObj = SimObject(
            localId = 201L,
            fullId = UUID.randomUUID(),
            params = PrimParams(),
            sculpt = SculptInfo(assetId = cachedSculptId, type = 1),
        )
        val sculptFaces = resolveOfflineStaticAttachmentFaces(sculptObj, loaded)
        val expectedSculptFace = Sculpt.build(sculptImage, 1)
        val boxFaces = PrimVolume.build(sculptObj.params).faces
        assertEquals(1, sculptFaces.size)
        assertEquals(expectedSculptFace.vertexCount, sculptFaces[0].vertexCount)
        assertEquals(expectedSculptFace.indices.size, sculptFaces[0].indices.size)
        assertTrue(expectedSculptFace.positions.contentEquals(sculptFaces[0].positions))
        assertFalse("Sculpt attachment must not fall back to box prim faces", sculptFaces.size == boxFaces.size)

        val missingSculptObj = SimObject(
            localId = 202L,
            fullId = UUID.randomUUID(),
            params = PrimParams(),
            sculpt = SculptInfo(assetId = missingSculptId, type = 2),
        )
        val missingFallbackFaces = resolveOfflineStaticAttachmentFaces(missingSculptObj, loaded)
        assertEquals(boxFaces.size, missingFallbackFaces.size)
        assertEquals(boxFaces[0].vertexCount, missingFallbackFaces[0].vertexCount)

        val invalidSculptObj = SimObject(
            localId = 203L,
            fullId = UUID.randomUUID(),
            params = PrimParams(),
            sculpt = SculptInfo(assetId = invalidSculptId, type = 1),
        )
        val invalidFallbackFaces = resolveOfflineStaticAttachmentFaces(invalidSculptObj, loaded)
        assertEquals(boxFaces.size, invalidFallbackFaces.size)
        assertEquals(boxFaces[0].vertexCount, invalidFallbackFaces[0].vertexCount)
    }

    @Test
    fun assetAuditAggregatesSculptCountsInTotals() {
        val audit = DressingRoomAssetAudit(
            totalMeshes = 2,
            cachedMeshes = 1,
            totalTextures = 3,
            cachedTextures = 3,
            totalMaterials = 1,
            cachedMaterials = 1,
            totalSculpts = 4,
            cachedSculpts = 2,
        )
        assertEquals(1, audit.missingMeshes)
        assertEquals(2, audit.missingSculpts)
        assertEquals(0, audit.missingTextures)
        assertEquals(0, audit.missingMaterials)
        assertEquals(10, audit.totalReferenced)
        assertEquals(7, audit.totalCached)
        assertEquals(3, audit.totalMissing)
        assertTrue(audit.hasMissingAssets)

        val sculptOnlyMissing = DressingRoomAssetAudit(totalSculpts = 2, cachedSculpts = 0)
        assertEquals(2, sculptOnlyMissing.missingSculpts)
        assertEquals(2, sculptOnlyMissing.totalMissing)
        assertTrue(sculptOnlyMissing.hasMissingAssets)
    }
}
