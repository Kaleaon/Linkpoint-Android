package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.MeshOccluderProxyBox
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.UUID

class WorldRendererOcclusionConfigTest {

    @Test
    fun buildOcclusionConfigPopulatesTextureHasAlphaMeshProxyAndHeightmapSnapshot() {
        val vp = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        val texId = UUID(0x1111L, 1L)
        val meshId = UUID(0x2222L, 1L)
        val proxy = MeshOccluderProxyBox(-0.49f, -0.49f, -0.49f, 0.49f, 0.49f, 0.49f, faceCount = 1)
        val snapshot = HeightmapSnapshot(
            version = 3,
            heights = FloatArray(Heightmap.SIZE * Heightmap.SIZE) { 20f },
            have = BooleanArray(Heightmap.PATCHES_PER_EDGE * Heightmap.PATCHES_PER_EDGE) { true },
        )

        val cfg = WorldRendererSceneSyncDelegate.buildOcclusionConfig(
            deviceTier = DeviceTier.STANDARD,
            filter = RenderDebugFilter(enableOcclusionCulling = true),
            viewProjValid = true,
            viewProj = vp,
            pbrAlphaModeForFace = { _, _ -> null },
            textureHasAlpha = { id -> if (id == texId) false else null },
            meshOccluderProxyBox = { id -> if (id == meshId) proxy else null },
            heightmapSnapshot = snapshot,
        )
        assertNotNull(cfg)
        cfg!!
        assertEquals(false, cfg.textureHasAlpha?.invoke(texId))
        assertNull(cfg.textureHasAlpha?.invoke(UUID(0x3333L, 1L)))
        assertSame(proxy, cfg.meshOccluderProxyBox?.invoke(meshId))
        assertSame(snapshot, cfg.heightmapSnapshot)

        // Constrained tier or invalid viewProj disables occlusion config.
        assertNull(
            WorldRendererSceneSyncDelegate.buildOcclusionConfig(
                deviceTier = DeviceTier.CONSTRAINED,
                filter = RenderDebugFilter(enableOcclusionCulling = true),
                viewProjValid = true,
                viewProj = vp,
                pbrAlphaModeForFace = { _, _ -> null },
                textureHasAlpha = { false },
                meshOccluderProxyBox = { proxy },
                heightmapSnapshot = snapshot,
            ),
        )
        assertNull(
            WorldRendererSceneSyncDelegate.buildOcclusionConfig(
                deviceTier = DeviceTier.STANDARD,
                filter = RenderDebugFilter(enableOcclusionCulling = true),
                viewProjValid = false,
                viewProj = vp,
                pbrAlphaModeForFace = { _, _ -> null },
                textureHasAlpha = { false },
                meshOccluderProxyBox = { proxy },
                heightmapSnapshot = snapshot,
            ),
        )
    }

    @Test
    fun buildOcclusionConfigClearsHeightmapSnapshotWhenShowTerrainIsFalse() {
        val vp = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        val snapshot = HeightmapSnapshot(
            version = 4,
            heights = FloatArray(Heightmap.SIZE * Heightmap.SIZE) { 20f },
            have = BooleanArray(Heightmap.PATCHES_PER_EDGE * Heightmap.PATCHES_PER_EDGE) { true },
        )

        val cfg = WorldRendererSceneSyncDelegate.buildOcclusionConfig(
            deviceTier = DeviceTier.STANDARD,
            filter = RenderDebugFilter(enableOcclusionCulling = true, showTerrain = false),
            viewProjValid = true,
            viewProj = vp,
            pbrAlphaModeForFace = { _, _ -> null },
            textureHasAlpha = { false },
            meshOccluderProxyBox = { null },
            heightmapSnapshot = snapshot,
        )
        assertNotNull(cfg)
        assertNull(cfg!!.heightmapSnapshot)
    }

    @Test
    fun buildOcclusionConfigReturnsNullUnderThermalBatterySaverAndConserveLimits() {
        val vp = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        val enabledFilter = RenderDebugFilter(enableOcclusionCulling = true)

        assertNotNull(
            WorldRendererSceneSyncDelegate.buildOcclusionConfig(
                deviceTier = DeviceTier.STANDARD,
                filter = enabledFilter,
                viewProjValid = true,
                viewProj = vp,
                pbrAlphaModeForFace = { _, _ -> null },
                textureHasAlpha = { false },
                meshOccluderProxyBox = { null },
                heightmapSnapshot = null,
                thermalTier = ThermalHeadroomTier.NORMAL,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertNotNull(
            WorldRendererSceneSyncDelegate.buildOcclusionConfig(
                deviceTier = DeviceTier.HIGH_END,
                filter = enabledFilter,
                viewProjValid = true,
                viewProj = vp,
                pbrAlphaModeForFace = { _, _ -> null },
                textureHasAlpha = { false },
                meshOccluderProxyBox = { null },
                heightmapSnapshot = null,
                thermalTier = ThermalHeadroomTier.NORMAL,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            ),
        )

        assertNull(
            WorldRendererSceneSyncDelegate.buildOcclusionConfig(
                deviceTier = DeviceTier.HIGH_END,
                filter = enabledFilter,
                viewProjValid = true,
                viewProj = vp,
                pbrAlphaModeForFace = { _, _ -> null },
                textureHasAlpha = { false },
                meshOccluderProxyBox = { null },
                heightmapSnapshot = null,
                thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertNull(
            WorldRendererSceneSyncDelegate.buildOcclusionConfig(
                deviceTier = DeviceTier.HIGH_END,
                filter = enabledFilter,
                viewProjValid = true,
                viewProj = vp,
                pbrAlphaModeForFace = { _, _ -> null },
                textureHasAlpha = { false },
                meshOccluderProxyBox = { null },
                heightmapSnapshot = null,
                thermalTier = ThermalHeadroomTier.THROTTLED,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertNull(
            WorldRendererSceneSyncDelegate.buildOcclusionConfig(
                deviceTier = DeviceTier.HIGH_END,
                filter = enabledFilter,
                viewProjValid = true,
                viewProj = vp,
                pbrAlphaModeForFace = { _, _ -> null },
                textureHasAlpha = { false },
                meshOccluderProxyBox = { null },
                heightmapSnapshot = null,
                thermalTier = ThermalHeadroomTier.NORMAL,
                batterySaverEnabled = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertNull(
            WorldRendererSceneSyncDelegate.buildOcclusionConfig(
                deviceTier = DeviceTier.HIGH_END,
                filter = enabledFilter,
                viewProjValid = true,
                viewProj = vp,
                pbrAlphaModeForFace = { _, _ -> null },
                textureHasAlpha = { false },
                meshOccluderProxyBox = { null },
                heightmapSnapshot = null,
                thermalTier = ThermalHeadroomTier.NORMAL,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            ),
        )
    }
}
