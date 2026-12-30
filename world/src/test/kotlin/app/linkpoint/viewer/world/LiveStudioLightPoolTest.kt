package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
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

    @Test
    fun allowedFilamentStudioLightCountEnforcesBudgetPowerAndDeviceTierCaps() {
        val normal = FilamentPowerLoadPolicy()

        assertEquals(0, allowedFilamentStudioLightCount(0, normal, DeviceTier.HIGH_END))
        assertEquals(0, allowedFilamentStudioLightCount(-2, normal, DeviceTier.STANDARD))
        assertEquals(1, allowedFilamentStudioLightCount(1, normal, DeviceTier.HIGH_END))
        assertEquals(2, allowedFilamentStudioLightCount(2, normal, DeviceTier.HIGH_END))
        assertEquals(3, allowedFilamentStudioLightCount(8, normal, DeviceTier.HIGH_END))
        assertEquals(3, allowedFilamentStudioLightCount(8, normal, DeviceTier.STANDARD))

        assertEquals(2, allowedFilamentStudioLightCount(8, normal, DeviceTier.CONSTRAINED))
        assertEquals(1, allowedFilamentStudioLightCount(1, normal, DeviceTier.CONSTRAINED))
        assertEquals(0, allowedFilamentStudioLightCount(0, normal, DeviceTier.CONSTRAINED))

        val constrainedPolicies = listOf(
            FilamentPowerLoadPolicy(batterySaverEnabled = true),
            FilamentPowerLoadPolicy(gpuOverloaded = true),
            FilamentPowerLoadPolicy(thermalThrottling = true),
            FilamentPowerLoadPolicy(conserveMode = true),
        )
        for (policy in constrainedPolicies) {
            assertEquals(1, allowedFilamentStudioLightCount(8, policy, DeviceTier.HIGH_END))
            assertEquals(1, allowedFilamentStudioLightCount(8, policy, DeviceTier.STANDARD))
            assertEquals(1, allowedFilamentStudioLightCount(8, policy, DeviceTier.CONSTRAINED))
            assertEquals(0, allowedFilamentStudioLightCount(0, policy, DeviceTier.HIGH_END))
        }
    }

    @Test
    fun zeroBudgetDestroysAllEntitiesAndClearsThermalCap() {
        val pool = IntArray(StudioLightSlot.entries.size)
        var nextEntityId = 200
        val destroyed = ArrayList<Int>()
        val threeSlots = StudioLightState.fromPreset(StudioLightPreset.NEON_RIM, enabled = true)

        val initialResolved = StudioLight.resolveAll(
            state = threeSlots,
            eye = eye,
            target = target,
            up = up,
            thermalThrottling = true,
        )
        val initialCapped = syncStudioLightPool(
            pool = pool,
            resolvedLights = prioritizeFilamentStudioLights(
                studioLights = initialResolved,
                maxAllowedLights = allowedFilamentStudioLightCount(
                    maxFilamentLocalLights = 8,
                    powerPolicy = FilamentPowerLoadPolicy(),
                    deviceTier = DeviceTier.HIGH_END,
                ),
            ),
            createLight = { nextEntityId++ },
            updateLight = { _, _ -> },
            destroyLight = { destroyed += it },
        )
        assertTrue(initialCapped)
        assertEquals(3, pool.count { it != 0 })
        val createdEntities = pool.toSet()

        val allowedZero = allowedFilamentStudioLightCount(
            maxFilamentLocalLights = 0,
            powerPolicy = FilamentPowerLoadPolicy(thermalThrottling = true),
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(0, allowedZero)

        val afterZeroCapped = syncStudioLightPool(
            pool = pool,
            resolvedLights = prioritizeFilamentStudioLights(initialResolved, allowedZero),
            createLight = { nextEntityId++ },
            updateLight = { _, _ -> },
            destroyLight = { destroyed += it },
        )
        assertFalse(afterZeroCapped)
        assertEquals(0, pool.count { it != 0 })
        assertEquals(createdEntities, destroyed.toSet())
    }

    @Test
    fun constrainedPowerPolicyReducesThreeLightsToKeyOnlyAndDestroysTrimmedSlots() {
        val pool = IntArray(StudioLightSlot.entries.size)
        var nextEntityId = 300
        val destroyed = ArrayList<Int>()
        val threeSlots = StudioLightState.fromPreset(StudioLightPreset.NEON_RIM, enabled = true)

        val allThree = StudioLight.resolveAll(threeSlots, eye, target, up, thermalThrottling = false)
        assertFalse(
            syncStudioLightPool(
                pool = pool,
                resolvedLights = prioritizeFilamentStudioLights(allThree, 3),
                createLight = { nextEntityId++ },
                updateLight = { _, _ -> },
                destroyLight = { destroyed += it },
            ),
        )
        val keyEntity = pool[StudioLightSlot.KEY.ordinal]
        val fillEntity = pool[StudioLightSlot.FILL.ordinal]
        val rimEntity = pool[StudioLightSlot.RIM.ordinal]
        assertTrue(keyEntity != 0 && fillEntity != 0 && rimEntity != 0)

        val batterySaverPolicy = FilamentPowerLoadPolicy(batterySaverEnabled = true)
        val allowed = allowedFilamentStudioLightCount(
            maxFilamentLocalLights = 8,
            powerPolicy = batterySaverPolicy,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(1, allowed)

        val trimmed = prioritizeFilamentStudioLights(allThree, allowed)
        assertEquals(listOf(StudioLightSlot.KEY), trimmed.map { it.slot })

        assertFalse(
            syncStudioLightPool(
                pool = pool,
                resolvedLights = trimmed,
                createLight = { nextEntityId++ },
                updateLight = { _, _ -> },
                destroyLight = { destroyed += it },
            ),
        )
        assertEquals(keyEntity, pool[StudioLightSlot.KEY.ordinal])
        assertEquals(0, pool[StudioLightSlot.FILL.ordinal])
        assertEquals(0, pool[StudioLightSlot.RIM.ordinal])
        assertEquals(setOf(fillEntity, rimEntity), destroyed.toSet())
    }

    @Test
    fun constrainedDeviceTierReducesThreeLightsToKeyAndRimOnly() {
        val pool = IntArray(StudioLightSlot.entries.size)
        var nextEntityId = 400
        val destroyed = ArrayList<Int>()
        val threeSlots = StudioLightState.fromPreset(StudioLightPreset.NEON_RIM, enabled = true)

        val allThree = StudioLight.resolveAll(threeSlots, eye, target, up, thermalThrottling = false)
        assertFalse(
            syncStudioLightPool(
                pool = pool,
                resolvedLights = prioritizeFilamentStudioLights(allThree, 3),
                createLight = { nextEntityId++ },
                updateLight = { _, _ -> },
                destroyLight = { destroyed += it },
            ),
        )
        val keyEntity = pool[StudioLightSlot.KEY.ordinal]
        val fillEntity = pool[StudioLightSlot.FILL.ordinal]
        val rimEntity = pool[StudioLightSlot.RIM.ordinal]

        val allowed = allowedFilamentStudioLightCount(
            maxFilamentLocalLights = 8,
            powerPolicy = FilamentPowerLoadPolicy(),
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(2, allowed)

        val trimmed = prioritizeFilamentStudioLights(allThree, allowed)
        assertEquals(listOf(StudioLightSlot.KEY, StudioLightSlot.RIM), trimmed.map { it.slot })

        assertFalse(
            syncStudioLightPool(
                pool = pool,
                resolvedLights = trimmed,
                createLight = { nextEntityId++ },
                updateLight = { _, _ -> },
                destroyLight = { destroyed += it },
            ),
        )
        assertEquals(keyEntity, pool[StudioLightSlot.KEY.ordinal])
        assertEquals(rimEntity, pool[StudioLightSlot.RIM.ordinal])
        assertEquals(0, pool[StudioLightSlot.FILL.ordinal])
        assertEquals(listOf(fillEntity), destroyed)
    }

    @Test
    fun thermalCapClearsWhenCappedSlotsAreTrimmedByBudget() {
        val pool = IntArray(StudioLightSlot.entries.size)
        var nextEntityId = 500
        val destroyed = ArrayList<Int>()

        // Key is below THERMAL_CAP_CANDELA (40f), while Rim and Fill exceed it and are thermally capped.
        val state = StudioLightState(
            enabled = true,
            key = StudioLightState.DEFAULT_KEY.copy(enabled = true, intensityCandela = 25f),
            fill = StudioLightState.DEFAULT_FILL.copy(enabled = true, intensityCandela = 120f),
            rim = StudioLightState.DEFAULT_RIM.copy(enabled = true, intensityCandela = 140f),
        )
        val resolvedThrottled = StudioLight.resolveAll(
            state = state,
            eye = eye,
            target = target,
            up = up,
            thermalThrottling = true,
        )
        assertTrue(resolvedThrottled.any { it.thermallyCapped })

        // Uncapped count keeps all 3 slots -> thermal cap is active because Rim/Fill are capped.
        assertTrue(
            syncStudioLightPool(
                pool = pool,
                resolvedLights = prioritizeFilamentStudioLights(resolvedThrottled, 3),
                createLight = { nextEntityId++ },
                updateLight = { _, _ -> },
                destroyLight = { destroyed += it },
            ),
        )

        // Thermal throttling constrains allowed count to 1 -> only Key (25f, not capped) remains.
        val allowed = allowedFilamentStudioLightCount(
            maxFilamentLocalLights = 8,
            powerPolicy = FilamentPowerLoadPolicy(thermalThrottling = true),
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(1, allowed)
        val trimmed = prioritizeFilamentStudioLights(resolvedThrottled, allowed)
        assertEquals(listOf(StudioLightSlot.KEY), trimmed.map { it.slot })
        assertFalse(trimmed.single().thermallyCapped)

        val cappedAfterTrim = syncStudioLightPool(
            pool = pool,
            resolvedLights = trimmed,
            createLight = { nextEntityId++ },
            updateLight = { _, _ -> },
            destroyLight = { destroyed += it },
        )
        assertFalse(cappedAfterTrim)
        assertEquals(1, pool.count { it != 0 })
        assertEquals(2, destroyed.size)
    }
}
