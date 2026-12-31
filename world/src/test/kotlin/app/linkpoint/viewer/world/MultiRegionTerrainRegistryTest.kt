package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Behavioral unit tests for multi-region terrain material instance tracking using identity sets,
 * uniform broadcasts ([MaterialBroadcastScopeLogic], [UnlitAndParticleFogBindingLogic]), and
 * retired shader protection ([MaterialRetirementLogic]).
 */
class MultiRegionTerrainRegistryTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeMaterial(val handle: Long, val defaultInstanceHandle: Long) {
        var destroyed: Boolean = false
    }

    private class FakeTerrainInstance(
        val label: String,
        val handle: Long,
        val material: FakeMaterial,
        var alive: Boolean = true,
    ) {
        // Deliberately override equals/hashCode to verify identity-set semantics.
        override fun equals(other: Any?): Boolean = other is FakeTerrainInstance && other.material === material
        override fun hashCode(): Int = material.handle.hashCode()
    }

    @Test
    fun `identity set keeps main and neighbor terrains registered and survives neighbor unregister`() {
        val mat = FakeMaterial(handle = 10L, defaultInstanceHandle = 11L)
        val mainTerrain = FakeTerrainInstance(label = "main", handle = 101L, material = mat)
        val northNeighbor = FakeTerrainInstance(label = "north", handle = 102L, material = mat)
        val eastNeighbor = FakeTerrainInstance(label = "east", handle = 103L, material = mat)

        val terrainInstances: MutableSet<FakeTerrainInstance> = Collections.newSetFromMap(IdentityHashMap())
        val _ = terrainInstances.add(mainTerrain)
        val _ = terrainInstances.add(northNeighbor)
        val _ = terrainInstances.add(eastNeighbor)

        assertEquals(3, terrainInstances.size)
        assertTrue(mainTerrain in terrainInstances)
        assertTrue(northNeighbor in terrainInstances)
        assertTrue(eastNeighbor in terrainInstances)

        // Unregistering the last-registered neighbor must leave the main terrain and other neighbor registered.
        val _ = terrainInstances.remove(eastNeighbor)
        assertEquals(2, terrainInstances.size)
        assertTrue(mainTerrain in terrainInstances)
        assertTrue(northNeighbor in terrainInstances)
        assertFalse(eastNeighbor in terrainInstances)

        // Unregistering the remaining neighbor leaves the main terrain registered.
        val _ = terrainInstances.remove(northNeighbor)
        assertEquals(1, terrainInstances.size)
        assertTrue(mainTerrain in terrainInstances)
    }

    @Test
    fun `lit and unlit broadcasts visit all alive main and neighbor terrains and skip dead ones`() {
        val litMat = FakeMaterial(handle = 20L, defaultInstanceHandle = 21L)
        val unlitMat = FakeMaterial(handle = 30L, defaultInstanceHandle = 31L)

        val mainLit = FakeTerrainInstance("main-lit", 201L, litMat, alive = true)
        val neighbor1Lit = FakeTerrainInstance("neighbor1-lit", 202L, litMat, alive = true)
        val neighbor2Lit = FakeTerrainInstance("neighbor2-lit", 203L, litMat, alive = false)

        val litSet: MutableSet<FakeTerrainInstance> = Collections.newSetFromMap(IdentityHashMap())
        val _ = litSet.add(mainLit)
        val _ = litSet.add(neighbor1Lit)
        val _ = litSet.add(neighbor2Lit)

        val litVisited = mutableListOf<String>()
        MaterialBroadcastScopeLogic.forEachActiveLitAndMaskedTarget(
            lit = emptyList(),
            litMasked = emptyList(),
            litBlend = emptyList(),
            litRefract = emptyList(),
            avatarSkinSss = emptyList(),
            avatarSkinSssMask = emptyList(),
            staticBatchLit = emptyList(),
            terrain = litSet,
            isAlive = { it.alive },
            action = { litVisited += it.label },
        )
        assertEquals(setOf("main-lit", "neighbor1-lit"), litVisited.toSet())
        assertEquals(2, litVisited.size)

        val mainUnlit = FakeTerrainInstance("main-unlit", 301L, unlitMat, alive = true)
        val neighbor1Unlit = FakeTerrainInstance("neighbor1-unlit", 302L, unlitMat, alive = true)
        val neighbor2Unlit = FakeTerrainInstance("neighbor2-unlit", 303L, unlitMat, alive = false)

        val unlitSet: MutableSet<FakeTerrainInstance> = Collections.newSetFromMap(IdentityHashMap())
        val _ = unlitSet.add(mainUnlit)
        val _ = unlitSet.add(neighbor1Unlit)
        val _ = unlitSet.add(neighbor2Unlit)

        val relightVisited = mutableListOf<String>()
        MaterialBroadcastScopeLogic.forEachRelightTarget(
            activeUnlitEntries = emptySet<Map.Entry<Boolean, FakeTerrainInstance>>(),
            isHud = { it },
            staticBatchUnlit = emptyList(),
            unlitTerrain = unlitSet,
            isAlive = { it.alive },
            action = { relightVisited += it.label },
        )
        assertEquals(setOf("main-unlit", "neighbor1-unlit"), relightVisited.toSet())

        val waterFogVisited = mutableListOf<String>()
        UnlitAndParticleFogBindingLogic.broadcastWaterFogToUnlitAndParticles(
            activeUnlitEntries = emptySet<Map.Entry<Boolean, FakeTerrainInstance>>(),
            isHud = { it },
            retiredUnlitInstances = emptyList(),
            staticBatchUnlitInstances = emptyList(),
            unlitTerrainInstances = unlitSet,
            particleInstances = emptyList(),
            isAlive = { it.alive },
            applyWaterFog = { waterFogVisited += it.label },
        )
        assertEquals(setOf("main-unlit", "neighbor1-unlit"), waterFogVisited.toSet())

        val aerialFogVisited = mutableListOf<String>()
        UnlitAndParticleFogBindingLogic.broadcastAerialFogToUnlitAndParticles(
            activeUnlitEntries = emptySet<Map.Entry<Boolean, FakeTerrainInstance>>(),
            isHud = { it },
            retiredUnlitInstances = emptyList(),
            staticBatchUnlitInstances = emptyList(),
            unlitTerrainInstances = unlitSet,
            particleInstances = emptyList(),
            aerialFogOnlyInstances = emptyList(),
            isAlive = { it.alive },
            applyAerialFog = { aerialFogVisited += it.label },
        )
        assertEquals(setOf("main-unlit", "neighbor1-unlit"), aerialFogVisited.toSet())
    }

    @Test
    fun `reclaimUnusedMaterials protects retired terrain shader while any main or neighbor terrain references it`() {
        val retiredTerrainShader = FakeMaterial(handle = 500L, defaultInstanceHandle = 501L)
        val newTerrainShader = FakeMaterial(handle = 600L, defaultInstanceHandle = 601L)

        val mainTerrain = FakeTerrainInstance("main", 701L, retiredTerrainShader)
        val neighborTerrain = FakeTerrainInstance("neighbor", 702L, newTerrainShader)

        val terrainInstances: MutableSet<FakeTerrainInstance> = Collections.newSetFromMap(IdentityHashMap())
        val _ = terrainInstances.add(mainTerrain)
        val _ = terrainInstances.add(neighborTerrain)

        val retiredMaterials: MutableSet<FakeMaterial> = Collections.newSetFromMap(IdentityHashMap())
        val _ = retiredMaterials.add(retiredTerrainShader)

        fun runReclaim(): Int = MaterialRetirementLogic.reclaimUnusedMaterials(
            retiredMaterials = retiredMaterials,
            activeNativeObjects = emptySet(),
            liveAndRetiredInstances = terrainInstances,
            materialNativeObjectOf = { if (it.destroyed) 0L else it.handle },
            defaultInstanceNativeObjectOf = { if (it.destroyed) 0L else it.defaultInstanceHandle },
            instanceNativeObjectOf = { if (it.alive) it.handle else 0L },
            materialOfInstance = { it.material },
            onDestroy = { mat ->
                mat.destroyed = true
                true
            },
        )

        // Neighbor registered after main uses newTerrainShader, but main still references retiredTerrainShader.
        assertEquals(0, runReclaim())
        assertFalse("Retired shader must stay protected while main terrain still uses it", retiredTerrainShader.destroyed)
        assertTrue(retiredTerrainShader in retiredMaterials)

        // Once main terrain is unregistered, the retired shader can be reclaimed safely.
        val _ = terrainInstances.remove(mainTerrain)
        assertEquals(1, runReclaim())
        assertTrue("Retired shader should be destroyed once no terrain instance references it", retiredTerrainShader.destroyed)
        assertTrue(retiredMaterials.isEmpty())
    }
}
