package app.linkpoint.viewer.world

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.viewer.world.gles.GlesParcelOverlayRenderer
import app.linkpoint.viewer.world.gles.runGlesMemoryTrim
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import sun.misc.Unsafe

/**
 * Pure-JVM unit tests for tier-gated parcel overlay memory trim reclamation and sync-key
 * invalidation across both Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 */
class ParcelOverlayMemoryTrimTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun unsafeInstance(): Unsafe {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        return field.get(null) as Unsafe
    }

    private fun allocateFilamentHost(): WorldRenderer {
        val unsafe = unsafeInstance()
        val host = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        setField(WorldRenderer::class.java, host, "parcelOverlayEntities", ArrayList<Int>())
        setField(WorldRenderer::class.java, host, "parcelOverlayFaces", ArrayList<GpuFace>())
        host.parcelOverlayGeometryBytes = 0L
        host.lastParcelOverlayVersion = -1
        host.lastParcelTerrainVersion = -1
        host.lastParcelShowPropertyLines = false
        host.lastParcelShowLandOwners = false
        host.lastParcelBanLineMode = BanLineMode.HIDE
        host.lastParcelAvatarCellX = -1
        host.lastParcelAvatarCellY = -1
        setField(WorldRenderer::class.java, host, "renderDebugFilter", RenderDebugFilter())
        host.showPropertyLines = false
        host.showLandOwners = false
        host.banLineMode = BanLineMode.HIDE
        return host
    }

    private fun setField(owner: Class<*>, target: Any, name: String, value: Any?) {
        val f = owner.getDeclaredField(name)
        f.isAccessible = true
        f.set(target, value)
    }

    @Test
    fun isParcelOverlayActiveDetectsDirectAndDebugFilterToggles() {
        assertFalse(
            isParcelOverlayActive(
                showPropertyLines = false,
                showLandOwners = false,
                banLineMode = BanLineMode.HIDE,
                filter = RenderDebugFilter(),
            ),
        )
        assertTrue(
            isParcelOverlayActive(
                showPropertyLines = true,
                showLandOwners = false,
                banLineMode = BanLineMode.HIDE,
                filter = RenderDebugFilter(),
            ),
        )
        assertTrue(
            isParcelOverlayActive(
                showPropertyLines = false,
                showLandOwners = true,
                banLineMode = BanLineMode.HIDE,
                filter = RenderDebugFilter(),
            ),
        )
        assertTrue(
            isParcelOverlayActive(
                showPropertyLines = false,
                showLandOwners = false,
                banLineMode = BanLineMode.ON_PROXIMITY,
                filter = RenderDebugFilter(),
            ),
        )
        assertTrue(
            isParcelOverlayActive(
                showPropertyLines = false,
                showLandOwners = false,
                banLineMode = BanLineMode.HIDE,
                filter = RenderDebugFilter(showPropertyLines = true),
            ),
        )
        assertTrue(
            isParcelOverlayActive(
                showPropertyLines = false,
                showLandOwners = false,
                banLineMode = BanLineMode.HIDE,
                filter = RenderDebugFilter(showLandOwners = true),
            ),
        )
        assertTrue(
            isParcelOverlayActive(
                showPropertyLines = false,
                showLandOwners = false,
                banLineMode = BanLineMode.HIDE,
                filter = RenderDebugFilter(banLineMode = BanLineMode.ON_COLLISION),
            ),
        )
    }

    @Test
    fun shouldClearParcelOverlayOnTrimRespectsTierStoppedAndActiveState() {
        // Foreground MODERATE and NORMAL trims with an active overlay keep GPU buffers resident.
        assertFalse(
            shouldClearParcelOverlayOnTrim(
                tier = MemoryTrimTier.MODERATE,
                fromStoppedHandler = false,
                parcelOverlayActive = true,
            ),
        )
        assertFalse(
            shouldClearParcelOverlayOnTrim(
                tier = MemoryTrimTier.NORMAL,
                fromStoppedHandler = false,
                parcelOverlayActive = true,
            ),
        )

        // Foreground AGGRESSIVE trim clears even when the overlay is active.
        assertTrue(
            shouldClearParcelOverlayOnTrim(
                tier = MemoryTrimTier.AGGRESSIVE,
                fromStoppedHandler = false,
                parcelOverlayActive = true,
            ),
        )

        // Stopped trims always clear regardless of tier or active state.
        for (tier in MemoryTrimTier.entries) {
            assertTrue(
                "Stopped $tier trim must clear active parcel overlays",
                shouldClearParcelOverlayOnTrim(
                    tier = tier,
                    fromStoppedHandler = true,
                    parcelOverlayActive = true,
                ),
            )
        }

        // Inactive overlays always clear regardless of tier.
        for (tier in MemoryTrimTier.entries) {
            assertTrue(
                "Inactive overlay must clear on foreground $tier trim",
                shouldClearParcelOverlayOnTrim(
                    tier = tier,
                    fromStoppedHandler = false,
                    parcelOverlayActive = false,
                ),
            )
        }
    }

    @Test
    fun filamentTrimReclaimsAndResetsSyncKeysOnStoppedAggressiveAndInactiveTrims() {
        val cases = listOf(
            Triple(MemoryTrimTier.MODERATE, true, true),
            Triple(MemoryTrimTier.NORMAL, true, true),
            Triple(MemoryTrimTier.AGGRESSIVE, false, true),
            Triple(MemoryTrimTier.MODERATE, false, false),
            Triple(MemoryTrimTier.NORMAL, false, false),
        )

        for ((tier, fromStoppedHandler, active) in cases) {
            val host = allocateFilamentHost()
            host.showPropertyLines = active
            host.lastParcelOverlayVersion = 7
            host.lastParcelTerrainVersion = 12
            host.lastParcelShowPropertyLines = true
            host.lastParcelShowLandOwners = true
            host.lastParcelBanLineMode = BanLineMode.ON_PROXIMITY
            host.lastParcelAvatarCellX = 32
            host.lastParcelAvatarCellY = 48
            host.parcelOverlayGeometryBytes = 16_384L

            val overlayActive = isParcelOverlayActive(
                showPropertyLines = host.showPropertyLines,
                showLandOwners = host.showLandOwners,
                banLineMode = host.banLineMode,
                filter = host.renderDebugFilter,
            )
            val cleared = trimParcelOverlayResources(
                tier = tier,
                fromStoppedHandler = fromStoppedHandler,
                parcelOverlayActive = overlayActive,
                clearOverlay = { host.clearParcelOverlayRenderables(resetSyncState = true) },
            )

            assertTrue("Expected clear for tier=$tier stopped=$fromStoppedHandler active=$active", cleared)
            assertEquals(0L, host.parcelOverlayGeometryBytes)
            assertEquals(0L, host.computeGpuMemoryBreakdown(GpuMemoryBreakdown(), includeShadowAndPassBuffers = false).geometryBytes)
            assertEquals(-1, host.lastParcelOverlayVersion)
            assertEquals(-1, host.lastParcelTerrainVersion)
            assertFalse(host.lastParcelShowPropertyLines)
            assertFalse(host.lastParcelShowLandOwners)
            assertEquals(BanLineMode.HIDE, host.lastParcelBanLineMode)
            assertEquals(-1, host.lastParcelAvatarCellX)
            assertEquals(-1, host.lastParcelAvatarCellY)
        }
    }

    @Test
    fun filamentForegroundModerateAndNormalTrimsKeepActiveParcelOverlayResident() {
        for (tier in listOf(MemoryTrimTier.MODERATE, MemoryTrimTier.NORMAL)) {
            val host = allocateFilamentHost()
            host.showPropertyLines = true
            host.lastParcelOverlayVersion = 7
            host.lastParcelTerrainVersion = 12
            host.lastParcelShowPropertyLines = true
            host.lastParcelShowLandOwners = false
            host.lastParcelBanLineMode = BanLineMode.ON_COLLISION
            host.lastParcelAvatarCellX = 16
            host.lastParcelAvatarCellY = 20
            host.parcelOverlayGeometryBytes = 12_288L

            val overlayActive = isParcelOverlayActive(
                showPropertyLines = host.showPropertyLines,
                showLandOwners = host.showLandOwners,
                banLineMode = host.banLineMode,
                filter = host.renderDebugFilter,
            )
            val cleared = trimParcelOverlayResources(
                tier = tier,
                fromStoppedHandler = false,
                parcelOverlayActive = overlayActive,
                clearOverlay = { host.clearParcelOverlayRenderables(resetSyncState = true) },
            )

            assertFalse("Active foreground $tier trim must not clear parcel overlay", cleared)
            assertEquals(12_288L, host.parcelOverlayGeometryBytes)
            assertEquals(7, host.lastParcelOverlayVersion)
            assertEquals(12, host.lastParcelTerrainVersion)
            assertTrue(host.lastParcelShowPropertyLines)
            assertEquals(BanLineMode.ON_COLLISION, host.lastParcelBanLineMode)
            assertEquals(16, host.lastParcelAvatarCellX)
            assertEquals(20, host.lastParcelAvatarCellY)
        }
    }

    @Test
    fun glesParcelOverlayClearGpuResourcesDeletesBuffersZeroesBytesAndClearsCacheKey() {
        val deletedBatches = mutableListOf<IntArray>()
        val renderer = GlesParcelOverlayRenderer(
            deleteGlBuffers = { handles -> deletedBatches += handles.copyOf() },
        )
        val key = GlesParcelOverlayRenderer.CacheKey(
            overlayVersion = 4,
            terrainVersion = 9,
            showPropertyLines = true,
            showLandOwners = false,
            banLineMode = BanLineMode.ON_PROXIMITY,
            avatarCellX = 12,
            avatarCellY = 18,
        )
        renderer.seedUploadedLayerForTest(vbo = 101, ibo = 201, indexCount = 36, gpuBytes = 4_096L, key = key)
        renderer.seedUploadedLayerForTest(vbo = 102, ibo = 202, indexCount = 24, gpuBytes = 2_048L, key = key)

        assertEquals(2, renderer.uploadedLayerCount)
        assertEquals(6_144L, renderer.estimatedGeometryBytes)
        assertEquals(key, renderer.cachedKey)

        renderer.clearGpuResources()

        assertEquals(1, deletedBatches.size)
        assertArrayEquals(intArrayOf(101, 201, 102, 202), deletedBatches.single())
        assertEquals(0, renderer.uploadedLayerCount)
        assertEquals(0L, renderer.estimatedGeometryBytes)
        assertNull(renderer.cachedKey)

        // Idempotent when already empty (no GL delete call issued).
        renderer.clearGpuResources()
        assertEquals(1, deletedBatches.size)
    }

    @Test
    fun glesTrimPipelineClearsParcelOverlayBeforeGpuMemoryRefreshWhenEligible() {
        val cases = listOf(
            Triple(MemoryTrimTier.MODERATE, true, true),
            Triple(MemoryTrimTier.AGGRESSIVE, false, true),
            Triple(MemoryTrimTier.NORMAL, false, false),
        )

        for ((tier, fromStoppedHandler, active) in cases) {
            val deletedBatches = mutableListOf<IntArray>()
            val renderer = GlesParcelOverlayRenderer(
                deleteGlBuffers = { handles -> deletedBatches += handles.copyOf() },
            )
            val key = GlesParcelOverlayRenderer.CacheKey(
                overlayVersion = 3,
                terrainVersion = 5,
                showPropertyLines = true,
                showLandOwners = true,
                banLineMode = BanLineMode.HIDE,
                avatarCellX = -1,
                avatarCellY = -1,
            )
            renderer.seedUploadedLayerForTest(vbo = 11, ibo = 22, indexCount = 18, gpuBytes = 8_192L, key = key)

            var observedParcelBytesAtStatsRefresh = -1L
            runGlesMemoryTrim(
                tier = tier,
                protectActiveFrame = !fromStoppedHandler,
                trimTextures = { _, _ -> },
                trimAndSweepGeometry = { _ ->
                    val _ = trimParcelOverlayResources(
                        tier = tier,
                        fromStoppedHandler = fromStoppedHandler,
                        parcelOverlayActive = active,
                        clearOverlay = { renderer.clearGpuResources() },
                    )
                },
                releaseParticleBuffers = {},
                releaseWeatherBuffers = {},
                releaseTerrainStagingBuffers = {},
                releaseGeometryScratchBuffers = {},
                clearSculptFaceCache = {},
                releasePostTargets = {},
                releaseShadowTargets = {},
                refreshGpuMemoryStats = {
                    val breakdown = populateParcelBreakdown(renderer.estimatedGeometryBytes)
                    observedParcelBytesAtStatsRefresh = breakdown.geometryBytes
                },
            )

            assertEquals(1, deletedBatches.size)
            assertArrayEquals(intArrayOf(11, 22), deletedBatches.single())
            assertEquals(0L, renderer.estimatedGeometryBytes)
            assertNull(renderer.cachedKey)
            assertEquals(
                "GpuMemoryBreakdown geometryBytes must be 0L during post-trim refresh",
                0L,
                observedParcelBytesAtStatsRefresh,
            )
        }
    }

    @Test
    fun glesForegroundModerateAndNormalTrimsPreserveActiveParcelOverlayBuffers() {
        for (tier in listOf(MemoryTrimTier.MODERATE, MemoryTrimTier.NORMAL)) {
            val deletedBatches = mutableListOf<IntArray>()
            val renderer = GlesParcelOverlayRenderer(
                deleteGlBuffers = { handles -> deletedBatches += handles.copyOf() },
            )
            val key = GlesParcelOverlayRenderer.CacheKey(
                overlayVersion = 5,
                terrainVersion = 8,
                showPropertyLines = true,
                showLandOwners = false,
                banLineMode = BanLineMode.HIDE,
                avatarCellX = -1,
                avatarCellY = -1,
            )
            renderer.seedUploadedLayerForTest(vbo = 31, ibo = 41, indexCount = 48, gpuBytes = 10_240L, key = key)

            var observedParcelBytesAtStatsRefresh = -1L
            runGlesMemoryTrim(
                tier = tier,
                protectActiveFrame = true,
                trimTextures = { _, _ -> },
                trimAndSweepGeometry = { _ ->
                    val _ = trimParcelOverlayResources(
                        tier = tier,
                        fromStoppedHandler = false,
                        parcelOverlayActive = true,
                        clearOverlay = { renderer.clearGpuResources() },
                    )
                },
                releaseParticleBuffers = {},
                releaseWeatherBuffers = {},
                releaseTerrainStagingBuffers = {},
                releaseGeometryScratchBuffers = {},
                clearSculptFaceCache = {},
                releasePostTargets = {},
                releaseShadowTargets = {},
                refreshGpuMemoryStats = {
                    val breakdown = populateParcelBreakdown(renderer.estimatedGeometryBytes)
                    observedParcelBytesAtStatsRefresh = breakdown.geometryBytes
                },
            )

            assertTrue("Foreground $tier trim with active overlay must not delete GL buffers", deletedBatches.isEmpty())
            assertEquals(1, renderer.uploadedLayerCount)
            assertEquals(10_240L, renderer.estimatedGeometryBytes)
            assertNotNull(renderer.cachedKey)
            assertEquals(10_240L, observedParcelBytesAtStatsRefresh)
        }
    }

    private fun populateParcelBreakdown(parcelOverlayBytes: Long): GpuMemoryBreakdown = GpuMemoryBreakdown.populate(
        out = GpuMemoryBreakdown(),
        cachedTextureBytes = 0L,
        mediaTextureBytes = 0L,
        sharedGeometryCacheBytes = 0L,
        ownedDrawnGeometryBytes = 0L,
        environmentGeometryBytes = 0L,
        waterPrimGeometryBytes = 0L,
        parcelOverlayGeometryBytes = parcelOverlayBytes,
        hudGeometryBytes = 0L,
        shadowTargetBytes = 0L,
        postTargetBytes = 0L,
        waterReflectionTargetBytes = 0L,
    )
}
