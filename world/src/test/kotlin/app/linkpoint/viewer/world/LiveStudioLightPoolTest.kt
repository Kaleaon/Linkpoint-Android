package app.linkpoint.viewer.world

import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLight
import app.linkpoint.core.scene.StudioLightPreset
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Behavioral tests for the 3-slot live Filament studio point-light entity pool. */
class LiveStudioLightPoolTest {

    private val eye = Vec3(128f, 128f, 30f)
    private val target = Vec3(130f, 128f, 30f)
    private val up = Vec3(0f, 0f, 1f)

    @Test
    fun enablingOneTwoOrThreeSlotsCreatesExactEntityCountAndDestroysAllWhenDisabled() {
        val pool = IntArray(StudioLightSlot.entries.size)
        var nextEntityId = 100
        val created = ArrayList<Pair<Int, StudioLightSlot>>()
        val updated = ArrayList<Pair<Int, StudioLightSlot>>()
        val destroyed = ArrayList<Int>()

        fun sync(state: StudioLightState, thermalThrottling: Boolean = false): Boolean {
            val resolved = StudioLight.resolveAll(state, eye, target, up, thermalThrottling)
            return syncStudioLightPool(
                pool = pool,
                resolvedLights = resolved,
                createLight = { light ->
                    val id = nextEntityId++
                    created += id to light.slot
                    id
                },
                updateLight = { entity, light ->
                    updated += entity to light.slot
                },
                destroyLight = { entity ->
                    destroyed += entity
                },
            )
        }

        // 1 slot active (Key only)
        val oneSlot = StudioLightState(
            enabled = true,
            key = StudioLightState.DEFAULT_KEY.copy(enabled = true),
            fill = StudioLightState.DEFAULT_FILL.copy(enabled = false),
            rim = StudioLightState.DEFAULT_RIM.copy(enabled = false),
        )
        assertFalse(sync(oneSlot))
        assertEquals(1, pool.count { it != 0 })
        assertEquals(listOf(100 to StudioLightSlot.KEY), created)
        assertTrue(updated.isEmpty())
        assertTrue(destroyed.isEmpty())

        // 2 slots active (Key updated in place, Rim created)
        val twoSlots = oneSlot.copy(rim = StudioLightState.DEFAULT_RIM.copy(enabled = true))
        assertFalse(sync(twoSlots))
        assertEquals(2, pool.count { it != 0 })
        assertEquals(2, created.size)
        assertEquals(StudioLightSlot.RIM, created.last().second)
        assertEquals(listOf(100 to StudioLightSlot.KEY), updated)
        assertTrue(destroyed.isEmpty())

        // 3 slots active (Key + Rim updated in place, Fill created)
        val threeSlots = StudioLightState.fromPreset(StudioLightPreset.NEON_RIM, enabled = true)
        assertTrue(sync(threeSlots, thermalThrottling = true))
        assertEquals(3, pool.count { it != 0 })
        assertEquals(3, created.size)
        assertEquals(StudioLightSlot.FILL, created.last().second)
        assertTrue(destroyed.isEmpty())

        // Turn off Fill only -> destroys only Fill entity
        val fillEntity = pool[StudioLightSlot.FILL.ordinal]
        val withoutFill = threeSlots.copy(fill = threeSlots.fill.copy(enabled = false))
        assertFalse(sync(withoutFill, thermalThrottling = false))
        assertEquals(2, pool.count { it != 0 })
        assertEquals(listOf(fillEntity), destroyed)
        assertEquals(0, pool[StudioLightSlot.FILL.ordinal])

        // Turn off Studio Light completely -> destroys remaining entities
        assertFalse(sync(withoutFill.copy(enabled = false)))
        assertEquals(0, pool.count { it != 0 })
        assertEquals(3, destroyed.size)
    }

    @Test
    fun reportsThermalCapTrueWhenAnyActiveLightIsCapped() {
        val pool = IntArray(StudioLightSlot.entries.size)
        var nextId = 1
        val lights = listOf(
            ResolvedStudioLight(
                slot = StudioLightSlot.KEY,
                position = Vec3(0f, 0f, 0f),
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                intensityCandela = StudioLightState.THERMAL_CAP_CANDELA,
                requestedIntensityCandela = 160f,
                falloffMeters = StudioLightState.FALLOFF_METERS,
                thermallyCapped = true,
            ),
            ResolvedStudioLight(
                slot = StudioLightSlot.FILL,
                position = Vec3(1f, 0f, 0f),
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                intensityCandela = 30f,
                requestedIntensityCandela = 30f,
                falloffMeters = StudioLightState.FALLOFF_METERS,
                thermallyCapped = false,
            ),
        )
        val capped = syncStudioLightPool(
            pool = pool,
            resolvedLights = lights,
            createLight = { nextId++ },
            updateLight = { _, _ -> },
            destroyLight = {},
        )
        assertTrue(capped)
    }
}
