package app.linkpoint.viewer.world

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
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
}
