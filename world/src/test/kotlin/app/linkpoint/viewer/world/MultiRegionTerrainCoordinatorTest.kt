package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import com.google.android.filament.RenderableManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import sun.misc.Unsafe
import java.util.UUID

/**
 * Pure-Kotlin JVM unit tests for [MultiRegionTerrainCoordinator] verifying control fan-out,
 * lazy neighbor state replay, Developer Mode visibility isolation, retired material reclamation,
 * and neighbor lifecycle pruning without loading Filament JNI.
 */
class MultiRegionTerrainCoordinatorTest {

    private data class TriplanarCall(
        val enabled: Boolean,
        val fadeStartMeters: Float,
        val fadeEndMeters: Float,
    )

    private data class DeviceTierCall(
        val tier: DeviceTier,
        val maxTextureDimension: Int,
    )

    private data class CausticsCall(
        val strength: Float,
        val timeSeconds: Float,
        val colorR: Float,
        val colorG: Float,
        val colorB: Float,
        val frozen: Boolean,
    )

    private class FakeTerrainTarget(
        val label: String,
        val activeTextures: MutableSet<UUID> = LinkedHashSet(),
        var materialHandle: Long = 0L,
    ) : FilamentTerrainControlTarget {
        var visible: Boolean = true
            private set
        val visibilityHistory = ArrayList<Boolean>()
        var rebindDetailSamplersCalls: Int = 0
            private set
        val triplanarHistory = ArrayList<TriplanarCall>()
        val deviceTierHistory = ArrayList<DeviceTierCall>()
        var replaceLitMaterialCalls: Int = 0
            private set
        var resetPbrCachesCalls: Int = 0
            private set
        val trimTierHistory = ArrayList<MemoryTrimTier>()
        val trimAggressiveHistory = ArrayList<Boolean>()
        val causticsHistory = ArrayList<CausticsCall>()
        var collectTexturesCalls: Int = 0
            private set
        var collectMaterialInstancesCalls: Int = 0
            private set
        var destroyDeferredCalls: Int = 0
            private set
        var destroyCalls: Int = 0
            private set

        override fun setVisible(show: Boolean) {
            visible = show
            val _ = visibilityHistory.add(show)
        }

        override fun rebindDetailSamplers() {
            rebindDetailSamplersCalls++
        }

        override fun setTriplanarEnabled(
            enabled: Boolean,
            fadeStartMeters: Float,
            fadeEndMeters: Float,
        ) {
            val _ = triplanarHistory.add(TriplanarCall(enabled, fadeStartMeters, fadeEndMeters))
        }

        override fun updateDeviceTier(tier: DeviceTier) {
            updateDeviceTier(tier, TERRAIN_PBR_ARRAY_DIMENSION)
        }

        override fun updateDeviceTier(tier: DeviceTier, maxTextureDimension: Int) {
            val _ = deviceTierHistory.add(DeviceTierCall(tier, maxTextureDimension))
        }

        override fun replaceLitMaterial() {
            replaceLitMaterialCalls++
            materialHandle += 1000L
        }

        override fun resetPbrCaches() {
            resetPbrCachesCalls++
        }

        override fun trimMemory(tier: MemoryTrimTier) {
            val _ = trimTierHistory.add(tier)
        }

        override fun trimMemory(aggressive: Boolean) {
            val _ = trimAggressiveHistory.add(aggressive)
        }

        override fun updateUnderwaterCaustics(
            strength: Float,
            timeSeconds: Float,
            colorR: Float,
            colorG: Float,
            colorB: Float,
            frozen: Boolean,
        ) {
            val _ = causticsHistory.add(CausticsCall(strength, timeSeconds, colorR, colorG, colorB, frozen))
        }

        override fun collectActiveTextures(out: MutableSet<UUID>) {
            collectTexturesCalls++
            val _ = out.addAll(activeTextures)
        }

        override fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
            collectMaterialInstancesCalls++
            if (materialHandle != 0L) {
                val _ = out.add(materialHandle)
            }
        }

        override fun destroyDeferred() {
            destroyDeferredCalls++
        }

        override fun destroy() {
            destroyCalls++
        }
    }

    private fun allocateRenderableManagerStub(): RenderableManager {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null) as Unsafe
        return unsafe.allocateInstance(RenderableManager::class.java) as RenderableManager
    }

    @Test(timeout = 15_000L)
    fun fansOutAllRuntimeControlsToRootAndEveryActiveNeighbor() {
        val rootTex = UUID(0L, 1L)
        val n1Tex = UUID(0L, 2L)
        val n2Tex = UUID(0L, 3L)
        val root = FakeTerrainTarget("root", activeTextures = linkedSetOf(rootTex), materialHandle = 101L)
        val coordinator = MultiRegionTerrainCoordinator(root)
        val neighbor1 = coordinator.getOrCreateNeighbor(10L) {
            FakeTerrainTarget("n1", activeTextures = linkedSetOf(n1Tex), materialHandle = 201L)
        }
        val neighbor2 = coordinator.getOrCreateNeighbor(20L) {
            FakeTerrainTarget("n2", activeTextures = linkedSetOf(n2Tex), materialHandle = 301L)
        }
        val allTargets = listOf(root, neighbor1, neighbor2)

        // 1. Anisotropy sampler rebind.
        coordinator.rebindDetailSamplers()
        for (t in allTargets) {
            assertEquals("rebindDetailSamplers on ${t.label}", 1, t.rebindDetailSamplersCalls)
        }

        // 2. Triplanar cliff projection and fade distances.
        coordinator.setTriplanarEnabled(enabled = true, fadeStartMeters = 48f, fadeEndMeters = 112f)
        for (t in allTargets) {
            assertEquals(
                "setTriplanarEnabled on ${t.label}",
                TriplanarCall(enabled = true, fadeStartMeters = 48f, fadeEndMeters = 112f),
                t.triplanarHistory.last(),
            )
        }

        // 3. Device tier + texture dimension update and lit material replacement.
        val rm = allocateRenderableManagerStub()
        val beforeSwapHandles = HashSet<Long>()
        coordinator.collectActiveMaterialInstances(beforeSwapHandles, rm)
        assertEquals(setOf(101L, 201L, 301L), beforeSwapHandles)

        coordinator.updateDeviceTier(DeviceTier.CONSTRAINED, 256)
        coordinator.replaceLitMaterial()
        for (t in allTargets) {
            assertEquals(
                "updateDeviceTier on ${t.label}",
                listOf(DeviceTierCall(DeviceTier.CONSTRAINED, 256)),
                t.deviceTierHistory,
            )
            assertEquals("replaceLitMaterial on ${t.label}", 1, t.replaceLitMaterialCalls)
        }

        // After replaceLitMaterial, retired generation handles (101, 201, 301) are no longer pinned.
        val afterSwapHandles = HashSet<Long>()
        coordinator.collectActiveMaterialInstances(afterSwapHandles, rm)
        assertEquals(setOf(1101L, 1201L, 1301L), afterSwapHandles)
        assertFalse(101L in afterSwapHandles)
        assertFalse(201L in afterSwapHandles)
        assertFalse(301L in afterSwapHandles)

        // 4. Texture flush: resetPbrCaches + updateDeviceTier.
        coordinator.resetPbrCaches()
        coordinator.updateDeviceTier(DeviceTier.STANDARD, 512)
        for (t in allTargets) {
            assertEquals("resetPbrCaches on ${t.label}", 1, t.resetPbrCachesCalls)
            assertEquals(
                "second updateDeviceTier on ${t.label}",
                DeviceTierCall(DeviceTier.STANDARD, 512),
                t.deviceTierHistory.last(),
            )
        }

        // 5. Tiered and aggressive memory trims.
        coordinator.trimMemory(MemoryTrimTier.NORMAL)
        coordinator.trimMemory(aggressive = true)
        for (t in allTargets) {
            assertEquals("trimMemory(tier) on ${t.label}", listOf(MemoryTrimTier.NORMAL), t.trimTierHistory)
            assertEquals("trimMemory(aggressive) on ${t.label}", listOf(true), t.trimAggressiveHistory)
        }

        // 6. Underwater caustics.
        coordinator.updateUnderwaterCaustics(
            strength = 0.65f,
            timeSeconds = 12.5f,
            colorR = 0.2f,
            colorG = 0.7f,
            colorB = 0.9f,
            frozen = true,
        )
        for (t in allTargets) {
            assertEquals(
                "updateUnderwaterCaustics on ${t.label}",
                listOf(CausticsCall(0.65f, 12.5f, 0.2f, 0.7f, 0.9f, true)),
                t.causticsHistory,
            )
        }

        // 7. Active texture collection.
        val activeTextures = HashSet<UUID>()
        coordinator.collectActiveTextures(activeTextures)
        assertEquals(setOf(rootTex, n1Tex, n2Tex), activeTextures)
        for (t in allTargets) {
            assertEquals("collectActiveTextures on ${t.label}", 1, t.collectTexturesCalls)
        }
    }

    @Test(timeout = 15_000L)
    fun replaysCachedTriplanarAndNeighborVisibilityOnLazyNeighborCreation() {
        val root = FakeTerrainTarget("root")
        val coordinator = MultiRegionTerrainCoordinator(root)

        // Mutate state before any neighbor exists.
        coordinator.setTriplanarEnabled(enabled = true, fadeStartMeters = 32f, fadeEndMeters = 80f)
        coordinator.setVisibility(showRoot = true, showNeighbors = false)

        val neighbor1 = coordinator.getOrCreateNeighbor(100L) { FakeTerrainTarget("n1") }
        assertEquals(listOf(false), neighbor1.visibilityHistory)
        assertFalse(neighbor1.visible)
        assertEquals(
            listOf(TriplanarCall(enabled = true, fadeStartMeters = 32f, fadeEndMeters = 80f)),
            neighbor1.triplanarHistory,
        )

        // Subsequent lookup for the same handle returns the existing instance without recreating or re-applying.
        val sameNeighbor = coordinator.getOrCreateNeighbor(100L) {
            fail("Existing neighbor handle must not invoke factory again")
            FakeTerrainTarget("unexpected")
        }
        assertSame(neighbor1, sameNeighbor)
        assertEquals(1, neighbor1.visibilityHistory.size)
        assertEquals(1, neighbor1.triplanarHistory.size)

        // Update cached state, then lazily create a second neighbor.
        coordinator.setTriplanarEnabled(enabled = false, fadeStartMeters = 0f, fadeEndMeters = 0f)
        coordinator.setVisibility(showRoot = true, showNeighbors = true)

        val neighbor2 = coordinator.getOrCreateNeighbor(200L) { FakeTerrainTarget("n2") }
        assertTrue(neighbor2.visible)
        assertEquals(listOf(true), neighbor2.visibilityHistory)
        assertEquals(
            listOf(TriplanarCall(enabled = false, fadeStartMeters = 0f, fadeEndMeters = 0f)),
            neighbor2.triplanarHistory,
        )
    }

    @Test(timeout = 15_000L)
    fun preservesIndependentRootAndNeighborVisibilityForDeveloperIsolation() {
        val root = FakeTerrainTarget("root")
        val coordinator = MultiRegionTerrainCoordinator(root)
        val existingNeighbor = coordinator.getOrCreateNeighbor(1L) { FakeTerrainTarget("existing") }

        assertTrue(coordinator.rootVisible)
        assertTrue(coordinator.neighborsVisible)
        assertTrue(root.visible)
        assertTrue(existingNeighbor.visible)

        // Developer Mode object isolation: showTerrain = true, isolatedLocalId != null -> root visible, neighbors hidden.
        coordinator.setVisibility(showRoot = true, showNeighbors = false)
        assertTrue(coordinator.rootVisible)
        assertFalse(coordinator.neighborsVisible)
        assertTrue(root.visible)
        assertFalse(existingNeighbor.visible)

        // A neighbor created during isolation starts hidden while root stays visible.
        val lazyNeighbor = coordinator.getOrCreateNeighbor(2L) { FakeTerrainTarget("lazy") }
        assertTrue(root.visible)
        assertFalse(lazyNeighbor.visible)

        // Hiding terrain entirely hides both root and neighbors.
        coordinator.setVisibility(showRoot = false, showNeighbors = false)
        assertFalse(root.visible)
        assertFalse(existingNeighbor.visible)
        assertFalse(lazyNeighbor.visible)

        // Clearing isolation with showTerrain = true restores root and all neighbors.
        coordinator.setVisibility(showRoot = true, showNeighbors = true)
        assertTrue(root.visible)
        assertTrue(existingNeighbor.visible)
        assertTrue(lazyNeighbor.visible)
    }

    @Test(timeout = 15_000L)
    fun retainNeighborsAndTeardownLifecycleDestroyOnlyRemovedTargets() {
        val root = FakeTerrainTarget("root")
        val coordinator = MultiRegionTerrainCoordinator(root)
        val n1 = coordinator.getOrCreateNeighbor(1L) { FakeTerrainTarget("n1") }
        val n2 = coordinator.getOrCreateNeighbor(2L) { FakeTerrainTarget("n2") }
        val n3 = coordinator.getOrCreateNeighbor(3L) { FakeTerrainTarget("n3") }

        assertTrue(coordinator.hasNeighbors)
        assertEquals(3, coordinator.neighborCount)

        // Retain only handle 2L -> live-evicts 1L and 3L via destroyDeferred() (never immediate destroy()).
        coordinator.retainNeighbors(setOf(2L))
        assertEquals(1, coordinator.neighborCount)
        assertEquals(1, n1.destroyDeferredCalls)
        assertEquals(0, n1.destroyCalls)
        assertEquals(0, n2.destroyDeferredCalls)
        assertEquals(0, n2.destroyCalls)
        assertEquals(1, n3.destroyDeferredCalls)
        assertEquals(0, n3.destroyCalls)

        // Future broadcasts reach only root and retained neighbor 2L.
        coordinator.rebindDetailSamplers()
        assertEquals(1, root.rebindDetailSamplersCalls)
        assertEquals(0, n1.rebindDetailSamplersCalls)
        assertEquals(1, n2.rebindDetailSamplersCalls)
        assertEquals(0, n3.rebindDetailSamplersCalls)

        val visited = ArrayList<String>()
        coordinator.forEachNeighbor { val _ = visited.add(it.label) }
        assertEquals(listOf("n2"), visited)

        // destroyAllNeighbors live-evicts remaining neighbors via destroyDeferred() and leaves root intact.
        coordinator.destroyAllNeighbors()
        assertFalse(coordinator.hasNeighbors)
        assertEquals(0, root.destroyDeferredCalls)
        assertEquals(0, root.destroyCalls)
        assertEquals(1, n2.destroyDeferredCalls)
        assertEquals(0, n2.destroyCalls)

        // clearNeighborsCpuOnly drops references without calling destroyDeferred() or destroy().
        val n4 = coordinator.getOrCreateNeighbor(4L) { FakeTerrainTarget("n4") }
        coordinator.clearNeighborsCpuOnly()
        assertFalse(coordinator.hasNeighbors)
        assertEquals(0, n4.destroyDeferredCalls)
        assertEquals(0, n4.destroyCalls)

        // destroyAll (flushed full teardown) immediately destroys root and active neighbors without deferring.
        val n5 = coordinator.getOrCreateNeighbor(5L) { FakeTerrainTarget("n5") }
        coordinator.destroyAll()
        assertFalse(coordinator.hasNeighbors)
        assertEquals(0, root.destroyDeferredCalls)
        assertEquals(1, root.destroyCalls)
        assertEquals(0, n5.destroyDeferredCalls)
        assertEquals(1, n5.destroyCalls)
    }
}
