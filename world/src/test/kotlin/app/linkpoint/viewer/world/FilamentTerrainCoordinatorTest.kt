package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.RenderDebugFilter
import com.google.android.filament.RenderableManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import sun.misc.Unsafe
import java.lang.reflect.Modifier
import java.util.UUID

class FilamentTerrainCoordinatorTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private class FakeTerrainControlTarget(
        val name: String,
        val textureIds: Set<UUID> = emptySet(),
        var activeMaterialHandle: Long = 0L,
        var replacementMaterialHandle: Long = 0L,
    ) : FilamentTerrainControlTarget {
        var isVisible: Boolean = true
            private set
        val visibleHistory = ArrayList<Boolean>()
        var rebindDetailSamplersCount: Int = 0
        val triplanarHistory = ArrayList<TriplanarCall>()
        val deviceTierHistory = ArrayList<DeviceTierCall>()
        var replaceLitMaterialCount: Int = 0
        var resetPbrCachesCount: Int = 0
        val trimTierHistory = ArrayList<MemoryTrimTier>()
        val trimAggressiveHistory = ArrayList<Boolean>()
        val causticsHistory = ArrayList<CausticsCall>()
        var collectTexturesCount: Int = 0
        var collectMaterialInstancesCount: Int = 0
        var destroyCount: Int = 0

        override fun setVisible(show: Boolean) {
            isVisible = show
            val _ = visibleHistory.add(show)
        }

        override fun rebindDetailSamplers() {
            rebindDetailSamplersCount++
        }

        override fun setTriplanarEnabled(
            enabled: Boolean,
            fadeStartMeters: Float,
            fadeEndMeters: Float,
        ) {
            val _ = triplanarHistory.add(TriplanarCall(enabled, fadeStartMeters, fadeEndMeters))
        }

        override fun updateDeviceTier(
            tier: DeviceTier,
            maxTextureDimension: Int,
        ) {
            val _ = deviceTierHistory.add(DeviceTierCall(tier, maxTextureDimension))
        }

        override fun replaceLitMaterial() {
            replaceLitMaterialCount++
            if (replacementMaterialHandle != 0L) {
                activeMaterialHandle = replacementMaterialHandle
            }
        }

        override fun resetPbrCaches() {
            resetPbrCachesCount++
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
            collectTexturesCount++
            val _ = out.addAll(textureIds)
        }

        override fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager) {
            collectMaterialInstancesCount++
            if (activeMaterialHandle != 0L) {
                val _ = out.add(activeMaterialHandle)
            }
        }

        override fun destroy() {
            destroyCount++
        }
    }

    private fun allocateRenderableManagerStub(): RenderableManager {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as Unsafe
        return unsafe.allocateInstance(RenderableManager::class.java) as RenderableManager
    }

    @Test
    fun `control updates fan out to root and every active neighbor terrain`() {
        val rootTex = UUID(0L, 1L)
        val n1Tex = UUID(0L, 2L)
        val n2Tex = UUID(0L, 3L)

        val root = FakeTerrainControlTarget(
            name = "root",
            textureIds = setOf(rootTex),
            activeMaterialHandle = 100L,
            replacementMaterialHandle = 200L,
        )
        val createdNeighbors = ArrayList<FakeTerrainControlTarget>()
        val coordinator = FilamentTerrainCoordinator(
            root = root,
            createNeighbor = {
                val index = createdNeighbors.size + 1
                FakeTerrainControlTarget(
                    name = "neighbor-$index",
                    textureIds = setOf(if (index == 1) n1Tex else n2Tex),
                    activeMaterialHandle = 100L + index,
                    replacementMaterialHandle = 200L + index,
                ).also { val _ = createdNeighbors.add(it) }
            },
        )

        val n1 = coordinator.getOrCreateNeighbor(1001L)
        val n2 = coordinator.getOrCreateNeighbor(1002L)
        val allTargets = listOf(root, n1, n2)

        coordinator.rebindDetailSamplers()
        coordinator.setTriplanarEnabled(enabled = true, fadeStartMeters = 45f, fadeEndMeters = 120f)
        coordinator.updateDeviceTier(DeviceTier.CONSTRAINED, 256)
        coordinator.replaceLitMaterial()
        coordinator.resetPbrCaches()
        coordinator.trimMemory(MemoryTrimTier.NORMAL)
        coordinator.trimMemory(aggressive = true)
        coordinator.updateUnderwaterCaustics(
            strength = 0.75f,
            timeSeconds = 12.5f,
            colorR = 0.2f,
            colorG = 0.6f,
            colorB = 0.9f,
            frozen = true,
        )

        for (target in allTargets) {
            assertEquals("${target.name} rebindDetailSamplers", 1, target.rebindDetailSamplersCount)
            assertEquals(
                "${target.name} latest triplanar",
                TriplanarCall(enabled = true, fadeStartMeters = 45f, fadeEndMeters = 120f),
                target.triplanarHistory.last(),
            )
            assertEquals(
                "${target.name} updateDeviceTier",
                listOf(DeviceTierCall(DeviceTier.CONSTRAINED, 256)),
                target.deviceTierHistory,
            )
            assertEquals("${target.name} replaceLitMaterial", 1, target.replaceLitMaterialCount)
            assertEquals("${target.name} resetPbrCaches", 1, target.resetPbrCachesCount)
            assertEquals("${target.name} trimMemory(tier)", listOf(MemoryTrimTier.NORMAL), target.trimTierHistory)
            assertEquals("${target.name} trimMemory(aggressive)", listOf(true), target.trimAggressiveHistory)
            assertEquals(
                "${target.name} updateUnderwaterCaustics",
                listOf(CausticsCall(0.75f, 12.5f, 0.2f, 0.6f, 0.9f, true)),
                target.causticsHistory,
            )
        }

        val activeTextures = HashSet<UUID>()
        coordinator.collectActiveTextures(activeTextures)
        assertEquals(setOf(rootTex, n1Tex, n2Tex), activeTextures)

        val rm = allocateRenderableManagerStub()
        val activeMaterials = HashSet<Long>()
        coordinator.collectActiveMaterialInstances(activeMaterials, rm)
        assertEquals(
            "After replaceLitMaterial, retired handles 100..102 must no longer be pinned",
            setOf(200L, 201L, 202L),
            activeMaterials,
        )
    }

    @Test
    fun `lazy neighbor creation replays cached triplanar and visibility settings immediately`() {
        val root = FakeTerrainControlTarget("root")
        var createCount = 0
        val coordinator = FilamentTerrainCoordinator(
            root = root,
            createNeighbor = {
                createCount++
                FakeTerrainControlTarget("neighbor-$createCount")
            },
        )

        // Configure controls BEFORE any neighbor terrain enters draw distance.
        coordinator.setTriplanarEnabled(enabled = true, fadeStartMeters = 32f, fadeEndMeters = 96f)
        coordinator.applyRenderDebugFilter(RenderDebugFilter(showTerrain = true, isolatedLocalId = 77L))

        assertTrue("Root stays visible during object isolation", root.isVisible)

        val created = coordinator.getOrCreateNeighbor(2001L)
        assertEquals(1, createCount)
        assertFalse("Newly created neighbor must inherit hidden isolation state", created.isVisible)
        assertEquals(listOf(false), created.visibleHistory)
        assertEquals(
            listOf(TriplanarCall(enabled = true, fadeStartMeters = 32f, fadeEndMeters = 96f)),
            created.triplanarHistory,
        )

        // Subsequent lookup for the same handle reuses the instance without re-running creation.
        val cached = coordinator.getOrCreateNeighbor(2001L)
        assertSame(created, cached)
        assertEquals(1, createCount)
        assertEquals(1, created.visibleHistory.size)
        assertEquals(1, created.triplanarHistory.size)
    }

    @Test
    fun `visibility isolation hides neighbor terrains independently of root terrain`() {
        val root = FakeTerrainControlTarget("root")
        var createCount = 0
        val coordinator = FilamentTerrainCoordinator(
            root = root,
            createNeighbor = {
                createCount++
                FakeTerrainControlTarget("neighbor-$createCount")
            },
        )

        val n1 = coordinator.getOrCreateNeighbor(3001L)
        assertTrue(root.isVisible)
        assertTrue(n1.isVisible)

        // Developer Mode object isolation hides neighbors while keeping root visible.
        coordinator.applyRenderDebugFilter(RenderDebugFilter(showTerrain = true, isolatedLocalId = 99L))
        assertTrue("Root terrain must stay visible when showTerrain=true during isolation", root.isVisible)
        assertFalse("Neighbor terrain must be hidden while isolatedLocalId is active", n1.isVisible)

        // Exiting isolation restores neighbor visibility.
        coordinator.applyRenderDebugFilter(RenderDebugFilter(showTerrain = true, isolatedLocalId = null))
        assertTrue(root.isVisible)
        assertTrue(n1.isVisible)

        // Hiding terrain hides both root and neighbors, and new neighbors start hidden.
        coordinator.applyRenderDebugFilter(RenderDebugFilter(showTerrain = false, isolatedLocalId = null))
        assertFalse(root.isVisible)
        assertFalse(n1.isVisible)
        val n2 = coordinator.getOrCreateNeighbor(3002L)
        assertFalse(n2.isVisible)
    }

    @Test
    fun `retainNeighbors and destroy lifecycle stop broadcasting to evicted neighbors`() {
        val root = FakeTerrainControlTarget("root")
        var createCount = 0
        val coordinator = FilamentTerrainCoordinator(
            root = root,
            createNeighbor = {
                createCount++
                FakeTerrainControlTarget("neighbor-$createCount")
            },
        )

        val n1 = coordinator.getOrCreateNeighbor(4001L)
        val n2 = coordinator.getOrCreateNeighbor(4002L)
        assertTrue(coordinator.hasNeighbors)
        assertEquals(2, coordinator.neighborCount)

        coordinator.retainNeighbors(setOf(4002L))
        assertEquals(1, coordinator.neighborCount)
        assertSame(n2, coordinator.neighborAt(0))
        assertEquals(1, n1.destroyCount)
        assertEquals(0, n2.destroyCount)

        coordinator.rebindDetailSamplers()
        assertEquals(1, root.rebindDetailSamplersCount)
        assertEquals("Evicted neighbor must not receive broadcasts", 0, n1.rebindDetailSamplersCount)
        assertEquals(1, n2.rebindDetailSamplersCount)

        coordinator.destroyAllNeighbors()
        assertFalse(coordinator.hasNeighbors)
        assertEquals(0, coordinator.neighborCount)
        assertEquals(0, root.destroyCount)
        assertEquals(1, n2.destroyCount)

        val n3 = coordinator.getOrCreateNeighbor(4003L)
        coordinator.clearNeighborsCpuOnly()
        assertFalse(coordinator.hasNeighbors)
        assertEquals("CPU-only clear must not invoke destroy()", 0, n3.destroyCount)

        val n4 = coordinator.getOrCreateNeighbor(4004L)
        coordinator.destroyAll()
        assertEquals(1, root.destroyCount)
        assertEquals(1, n4.destroyCount)
        assertFalse(coordinator.hasNeighbors)
    }

    @Test
    fun `WorldRenderer encapsulates raw neighborTerrains map as private`() {
        val field = WorldRenderer::class.java.getDeclaredField("neighborTerrains")
        assertTrue(
            "WorldRenderer.neighborTerrains must be private so delegates route controls through terrainCoordinator",
            Modifier.isPrivate(field.modifiers),
        )
    }
}
