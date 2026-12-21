package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.J2kException
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.J2kNativeDecoder
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.data.SnapshotAttachment
import app.linkpoint.viewer.data.SnapshotQuat
import app.linkpoint.viewer.data.SnapshotVec3
import app.linkpoint.viewer.ui.handleDressingRoomTrimEvent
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
            val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
                flushAndWait = { false },
                destroySwapChain = { events += "destroySwapChain:${it.id}" },
            )
            val _ = coordinator.onSurfaceCreated { FakeSwapChain("dressing-pending") }
            val _ = coordinator.onSurfaceDestroyed()
            val _ = coordinator.onSurfaceCreated { FakeSwapChain("dressing-window") }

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
        assertTrue(DressingRoomTextureKey(sharedId, TextureColorSpace.LINEAR) in keys)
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
        val sharedLinear = cache.linearTexture(sharedId)
        assertNotNull(sharedColor)
        assertNotNull(sharedLinear)
        assertNotSame(sharedColor, sharedLinear)
        assertEquals(Texture.InternalFormat.SRGB8_A8, sharedColor?.format)
        assertEquals(Texture.InternalFormat.RGBA8, sharedLinear?.format)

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
        assertNull(cache.linearTexture(sharedId))

        val destroyed = ArrayList<FakeGpuTexture>()
        cache.destroyAll { tex -> val _ = destroyed.add(tex) }
        assertEquals(2, destroyed.size)
        assertEquals(0, cache.size)
        assertNull(cache.colorTexture(sharedId))
        assertNull(cache.linearTexture(sharedId))
    }

    private data class FakeGpuTexture(
        val handle: Int,
        val format: Texture.InternalFormat,
    )
}
