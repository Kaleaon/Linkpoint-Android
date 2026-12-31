package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Test

class RetiredMaterialFogScopeTest {
    @Test
    fun retiredWorldUnlitReceivesWaterAndAerialFogUntilNativeReclamation() {
        val worldAndHud = linkedMapOf("world" to "world-live", "hud" to "hud-live")
        val retired = listOf("retired-live", "retired-dead")
        val water = mutableListOf<String>()
        val aerial = mutableListOf<String>()
        val alive: (String) -> Boolean = { !it.endsWith("-dead") }
        UnlitAndParticleFogBindingLogic.broadcastWaterFogToUnlitAndParticles(
            activeUnlitEntries = worldAndHud.entries,
            isHud = { it == "hud" },
            retiredUnlitInstances = retired,
            staticBatchUnlitInstances = listOf("batch-live", "batch-dead"),
            unlitTerrainInstances = listOf("terrain-live", "terrain-dead"),
            particleInstances = listOf("particle-live", "particle-dead"),
            isAlive = alive,
            applyWaterFog = { water += it },
        )
        UnlitAndParticleFogBindingLogic.broadcastAerialFogToUnlitAndParticles(
            activeUnlitEntries = worldAndHud.entries,
            isHud = { it == "hud" },
            retiredUnlitInstances = retired,
            staticBatchUnlitInstances = listOf("batch-live", "batch-dead"),
            unlitTerrainInstances = listOf("terrain-live", "terrain-dead"),
            particleInstances = listOf("particle-live", "particle-dead"),
            aerialFogOnlyInstances = listOf("wall-live", "wall-dead"),
            isAlive = alive,
            applyAerialFog = { aerial += it },
        )
        assertEquals(listOf("world-live", "retired-live", "batch-live", "terrain-live", "particle-live"), water)
        assertEquals(water + "wall-live", aerial)
    }

    @Test
    fun retiredLitAndMirrorsReceiveBothFogUpdatesOnlyWhileNative() {
        val water = mutableListOf<String>()
        val aerial = mutableListOf<String>()
        val lit = listOf("lit-live", "lit-dead", "mask-live", "blend-live", "skin-live")
        val mirrors = listOf("mirror-live", "mirror-dead")
        val alive: (String) -> Boolean = { !it.endsWith("-dead") }
        UnlitAndParticleFogBindingLogic.forEachRetiredLitAndMirrorFogTarget(lit, mirrors, alive) { water += it }
        UnlitAndParticleFogBindingLogic.forEachRetiredLitAndMirrorFogTarget(lit, mirrors, alive) { aerial += it }
        assertEquals(listOf("lit-live", "mask-live", "blend-live", "skin-live", "mirror-live"), water)
        assertEquals(water, aerial)
    }
}
