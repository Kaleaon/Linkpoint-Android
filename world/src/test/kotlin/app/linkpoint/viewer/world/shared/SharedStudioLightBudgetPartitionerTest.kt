package app.linkpoint.viewer.world.shared

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.ResolvedStudioLight
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesLightUniform
import app.linkpoint.viewer.world.gles.glesStudioLightPriority
import app.linkpoint.viewer.world.gles.mergeGlesStudioLight
import app.linkpoint.viewer.world.gles.prioritizeGlesStudioLights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Behavioral tests for [SharedStudioLightBudgetPartitioner] and GLES parity. */
class SharedStudioLightBudgetPartitionerTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun light(
        slot: StudioLightSlot,
        x: Float = slot.ordinal.toFloat() + 10f,
        thermallyCapped: Boolean = false,
    ) = ResolvedStudioLight(
        slot = slot,
        position = Vec3(x, 2f, 3f),
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        intensityCandela = 100f,
        requestedIntensityCandela = 100f,
        falloffMeters = StudioLightState.FALLOFF_METERS,
        thermallyCapped = thermallyCapped,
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
    fun ordersSlotsKeyThenRimThenFillRegardlessOfInputOrder() {
        val fill = light(StudioLightSlot.FILL, x = 20f)
        val rim = light(StudioLightSlot.RIM, x = 30f)
        val key = light(StudioLightSlot.KEY, x = 10f)

        val permutations = listOf(
            listOf(key, fill, rim),
            listOf(fill, rim, key),
            listOf(rim, fill, key),
            listOf(key, rim, fill),
            listOf(fill, key, rim),
            listOf(rim, key, fill),
        )
        for (input in permutations) {
            val prioritized = SharedStudioLightBudgetPartitioner.prioritize(input, maxLights = 6)
            assertEquals(
                listOf(StudioLightSlot.KEY, StudioLightSlot.RIM, StudioLightSlot.FILL),
                prioritized.map { it.slot },
            )
        }
    }

    @Test
    fun truncatesAndComputesRemainingWorldLightsAcrossBudgets() {
        val three = listOf(
            light(StudioLightSlot.FILL, x = 20f),
            light(StudioLightSlot.KEY, x = 10f),
            light(StudioLightSlot.RIM, x = 30f),
        )

        val neg = SharedStudioLightBudgetPartitioner.partition(three, maxLocalLights = -3)
        assertTrue(neg.keptStudioLights.isEmpty())
        assertEquals(0, neg.remainingWorldLocalLights)

        val zero = SharedStudioLightBudgetPartitioner.partition(three, maxLocalLights = 0)
        assertTrue(zero.keptStudioLights.isEmpty())
        assertEquals(0, zero.remainingWorldLocalLights)

        val one = SharedStudioLightBudgetPartitioner.partition(three, maxLocalLights = 1)
        assertEquals(listOf(StudioLightSlot.KEY), one.keptStudioLights.map { it.slot })
        assertEquals(0, one.remainingWorldLocalLights)

        val two = SharedStudioLightBudgetPartitioner.partition(three, maxLocalLights = 2)
        assertEquals(listOf(StudioLightSlot.KEY, StudioLightSlot.RIM), two.keptStudioLights.map { it.slot })
        assertEquals(0, two.remainingWorldLocalLights)

        val threeBudget = SharedStudioLightBudgetPartitioner.partition(three, maxLocalLights = 3)
        assertEquals(
            listOf(StudioLightSlot.KEY, StudioLightSlot.RIM, StudioLightSlot.FILL),
            threeBudget.keptStudioLights.map { it.slot },
        )
        assertEquals(0, threeBudget.remainingWorldLocalLights)

        val sixBudget = SharedStudioLightBudgetPartitioner.partition(three, maxLocalLights = 6)
        assertEquals(
            listOf(StudioLightSlot.KEY, StudioLightSlot.RIM, StudioLightSlot.FILL),
            sixBudget.keptStudioLights.map { it.slot },
        )
        assertEquals(3, sixBudget.remainingWorldLocalLights)

        val twentyFourBudget = SharedStudioLightBudgetPartitioner.partition(three, maxLocalLights = 24)
        assertEquals(3, twentyFourBudget.keptStudioLights.size)
        assertEquals(21, twentyFourBudget.remainingWorldLocalLights)
    }

    @Test
    fun respectsOptionalMaxStudioLightsCapAndReturnsRemainderToWorldLights() {
        val three = listOf(
            light(StudioLightSlot.KEY),
            light(StudioLightSlot.FILL),
            light(StudioLightSlot.RIM),
        )

        val cappedToTwo = SharedStudioLightBudgetPartitioner.partition(
            resolvedStudioLights = three,
            maxLocalLights = 6,
            maxStudioLights = 2,
        )
        assertEquals(listOf(StudioLightSlot.KEY, StudioLightSlot.RIM), cappedToTwo.keptStudioLights.map { it.slot })
        assertEquals(4, cappedToTwo.remainingWorldLocalLights)

        val cappedToOne = SharedStudioLightBudgetPartitioner.partition(
            resolvedStudioLights = three,
            maxLocalLights = 6,
            maxStudioLights = 1,
        )
        assertEquals(listOf(StudioLightSlot.KEY), cappedToOne.keptStudioLights.map { it.slot })
        assertEquals(5, cappedToOne.remainingWorldLocalLights)

        val cappedToZero = SharedStudioLightBudgetPartitioner.partition(
            resolvedStudioLights = three,
            maxLocalLights = 6,
            maxStudioLights = 0,
        )
        assertTrue(cappedToZero.keptStudioLights.isEmpty())
        assertEquals(6, cappedToZero.remainingWorldLocalLights)
    }

    @Test
    fun emptyStudioLightsLeavesFullWorldBudget() {
        val partition = SharedStudioLightBudgetPartitioner.partition(emptyList(), maxLocalLights = 6)
        assertTrue(partition.keptStudioLights.isEmpty())
        assertEquals(6, partition.remainingWorldLocalLights)

        val zeroPartition = SharedStudioLightBudgetPartitioner.partition(emptyList(), maxLocalLights = 0)
        assertTrue(zeroPartition.keptStudioLights.isEmpty())
        assertEquals(0, zeroPartition.remainingWorldLocalLights)
    }

    @Test
    fun matchesGlesStudioLightPriorityAndMergeAcrossBudgets() {
        for (slot in StudioLightSlot.entries) {
            assertEquals(
                SharedStudioLightBudgetPartitioner.slotPriority(slot),
                glesStudioLightPriority(slot),
            )
        }
        val studioLights = listOf(
            light(StudioLightSlot.FILL, x = 20f),
            light(StudioLightSlot.KEY, x = 10f),
            light(StudioLightSlot.RIM, x = 30f),
        )
        val prims = (1..10).map { prim(it.toFloat()) }

        for (budget in listOf(0, 1, 2, 3, 6, 8)) {
            val shared = SharedStudioLightBudgetPartitioner.partition(studioLights, maxLocalLights = budget)
            val glesPrioritized = prioritizeGlesStudioLights(studioLights, maxLights = budget)
            assertEquals(shared.keptStudioLights, glesPrioritized)

            val merged = mergeGlesStudioLight(prims, studioLights, maxLights = budget)
            assertEquals(
                shared.keptStudioLights.size + minOf(prims.size, shared.remainingWorldLocalLights),
                merged.size,
            )
            assertEquals(shared.keptStudioLights.map { it.position.x }, merged.take(shared.keptStudioLights.size).map { it.x })
        }
    }
}
