package app.linkpoint.viewer.world

import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesLightUniform
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.glesStudioLightUniform
import app.linkpoint.viewer.world.gles.mergeGlesStudioLight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Behavioral vectors for the GLES studio-light uniform mapping and 3-slot merge. */
class GlesStudioLightTest {
    private fun resolved(
        intensityCandela: Float,
        slot: StudioLightSlot = StudioLightSlot.KEY,
        x: Float = 1f,
    ) = ResolvedStudioLight(
        slot = slot,
        position = Vec3(x, 2f, 3f),
        colorR = 1f,
        colorG = 0.5f,
        colorB = 0.25f,
        intensityCandela = intensityCandela,
        requestedIntensityCandela = intensityCandela,
        falloffMeters = StudioLightState.FALLOFF_METERS,
        thermallyCapped = false,
    )

    private fun prim(x: Float) = GlesLightUniform(
        x = x,
        y = 0f,
        z = 0f,
        radius = 10f,
        r = 1f,
        g = 1f,
        b = 1f,
        intensity = 1f,
    )

    @Test
    fun defaultIntensityMapsToOneFullPrimLight() {
        val uniform = glesStudioLightUniform(
            resolved(StudioLightState.DEFAULT_INTENSITY_CANDELA),
        )
        assertEquals(1f, uniform.intensity, 0.0001f)
        assertEquals(LightParams.DEFAULT.falloff, uniform.falloff, 0.0001f)
        assertEquals(StudioLightState.FALLOFF_METERS, uniform.radius, 0.0001f)
        assertEquals(1f, uniform.x, 0.0001f)
        assertEquals(2f, uniform.y, 0.0001f)
        assertEquals(3f, uniform.z, 0.0001f)
        assertEquals(0.5f, uniform.g, 0.0001f)
    }

    @Test
    fun thermalCapAndMaximumScaleRelativeToDefault() {
        val capped = glesStudioLightUniform(
            resolved(StudioLightState.THERMAL_CAP_CANDELA),
        )
        assertEquals(
            StudioLightState.THERMAL_CAP_CANDELA /
                StudioLightState.DEFAULT_INTENSITY_CANDELA,
            capped.intensity,
            0.0001f,
        )
        val maximum = glesStudioLightUniform(
            resolved(StudioLightState.MAX_INTENSITY_CANDELA),
        )
        assertEquals(4f, maximum.intensity, 0.0001f)
    }

    @Test
    fun studioLightReservesFirstSlotWithinBudget() {
        val studio = prim(99f)
        val selected = listOf(prim(1f), prim(2f), prim(3f))
        val merged = mergeGlesStudioLight(selected, studio, maxLights = 2)
        assertEquals(listOf(studio, selected[0]), merged)
    }

    @Test
    fun studioLightLeaves23PrimSlotsOnEs3And7OnEs2() {
        val studio = prim(99f)
        val prims = (1..30).map { prim(it.toFloat()) }

        val mergedEs3 = mergeGlesStudioLight(prims, studio, maxLights = GlesShaderCatalog.MAX_POINT_LIGHTS_ES3)
        assertEquals(24, mergedEs3.size)
        assertEquals(studio, mergedEs3.first())
        assertEquals(prims.take(23), mergedEs3.drop(1))

        val mergedEs2 = mergeGlesStudioLight(prims, studio, maxLights = GlesShaderCatalog.MAX_POINT_LIGHTS_ES2)
        assertEquals(8, mergedEs2.size)
        assertEquals(studio, mergedEs2.first())
        assertEquals(prims.take(7), mergedEs2.drop(1))
    }

    @Test
    fun mergeWithoutStudioLightTruncatesToBudget() {
        val selected = listOf(prim(1f), prim(2f), prim(3f))
        assertEquals(selected.take(2), mergeGlesStudioLight(selected, null, 2))
        assertEquals(selected, mergeGlesStudioLight(selected, null, 8))
    }

    @Test
    fun zeroBudgetEmitsNothing() {
        assertTrue(mergeGlesStudioLight(listOf(prim(1f)), prim(99f), 0).isEmpty())
        assertTrue(mergeGlesStudioLight(emptyList(), prim(99f), 0).isEmpty())
        val threeSlots = listOf(
            resolved(120f, StudioLightSlot.KEY, x = 10f),
            resolved(60f, StudioLightSlot.FILL, x = 20f),
            resolved(90f, StudioLightSlot.RIM, x = 30f),
        )
        assertTrue(mergeGlesStudioLight(listOf(prim(1f)), threeSlots, 0).isEmpty())
    }

    @Test
    fun multiSlotMergePrioritizesKeyThenRimThenFillWithinBudget() {
        // Input intentionally in Key, Fill, Rim order; merger must prioritize Key, Rim, Fill.
        val key = resolved(120f, StudioLightSlot.KEY, x = 10f)
        val fill = resolved(60f, StudioLightSlot.FILL, x = 20f)
        val rim = resolved(90f, StudioLightSlot.RIM, x = 30f)
        val studioLights = listOf(key, fill, rim)
        val prims = (1..10).map { prim(it.toFloat()) }

        // maxLights = 1 -> Key only
        val budget1 = mergeGlesStudioLight(prims, studioLights, maxLights = 1)
        assertEquals(listOf(10f), budget1.map { it.x })

        // maxLights = 2 -> Key, Rim
        val budget2 = mergeGlesStudioLight(prims, studioLights, maxLights = 2)
        assertEquals(listOf(10f, 30f), budget2.map { it.x })

        // maxLights = 3 -> Key, Rim, Fill (no prims)
        val budget3 = mergeGlesStudioLight(prims, studioLights, maxLights = 3)
        assertEquals(listOf(10f, 30f, 20f), budget3.map { it.x })

        // maxLights = 8 (ES2) -> Key, Rim, Fill + 5 prims
        val budgetEs2 = mergeGlesStudioLight(prims, studioLights, maxLights = GlesShaderCatalog.MAX_POINT_LIGHTS_ES2)
        assertEquals(8, budgetEs2.size)
        assertEquals(listOf(10f, 30f, 20f), budgetEs2.take(3).map { it.x })
        assertEquals(prims.take(5), budgetEs2.drop(3))
    }
}
