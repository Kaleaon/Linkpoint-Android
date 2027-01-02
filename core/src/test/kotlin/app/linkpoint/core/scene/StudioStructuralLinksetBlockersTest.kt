package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.sim.LocalScenePrim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class StudioStructuralLinksetBlockersTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun oversizedLinksetReturnsLimitBlockerAndSkipsDistanceCheck() {
        val prims = buildList {
            for (idx in 1..256) {
                add(
                    LocalScenePrim(
                        localId = idx.toLong(),
                        parentId = if (idx == 1) 0L else 1L,
                        name = "Prim $idx",
                        x = if (idx == 256) 200f else 0f,
                        y = 0f,
                        z = 0f,
                        sx = 1f,
                        sy = 1f,
                        sz = 1f,
                    ),
                )
            }
        }
        val blockers = evaluateStructuralLinksetBlockers(prims)
        assertEquals(
            listOf(
                StudioPlanPreflightBlocker.LinksetLimitExceeded(
                    primCount = 256,
                    maxPrims = LinksetRules.MAX_LINKSET_PRIMS,
                ),
            ),
            blockers,
        )
    }

    @Test
    fun overSpanAndNonFiniteSpansReturnDistanceBlocker() {
        val widePrims = listOf(
            LocalScenePrim(localId = 1L, parentId = 0L, name = "Root", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            LocalScenePrim(localId = 2L, parentId = 1L, name = "Far", x = 188f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
        )
        val wideBlockers = evaluateStructuralLinksetBlockers(widePrims)
        assertEquals(1, wideBlockers.size)
        val distanceBlocker = wideBlockers.single() as StudioPlanPreflightBlocker.LinksetDistanceExceeded
        assertEquals(60f, distanceBlocker.maxDistanceMeters, 1e-3f)
        assertEquals(LinksetRules.MAX_LINK_DISTANCE_METERS, distanceBlocker.maxAllowedMeters, 0f)

        val nonFinitePrims = listOf(
            LocalScenePrim(localId = 1L, parentId = 0L, name = "Root", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            LocalScenePrim(localId = 2L, parentId = 1L, name = "NaN", x = Float.NaN, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
        )
        val nonFiniteBlockers = evaluateStructuralLinksetBlockers(nonFinitePrims)
        assertEquals(1, nonFiniteBlockers.size)
        assertTrue(nonFiniteBlockers.single() is StudioPlanPreflightBlocker.LinksetDistanceExceeded)
    }

    @Test
    fun singlePrimAndValidLinksetsReturnNoBlockers() {
        assertTrue(evaluateStructuralLinksetBlockers(emptyList()).isEmpty())
        assertTrue(
            evaluateStructuralLinksetBlockers(
                listOf(LocalScenePrim(localId = 1L, parentId = 0L, name = "Solo", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f)),
            ).isEmpty(),
        )
        assertTrue(
            evaluateStructuralLinksetBlockers(
                listOf(
                    LocalScenePrim(localId = 1L, parentId = 0L, name = "Root", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
                    LocalScenePrim(localId = 2L, parentId = 1L, name = "Child", x = 20f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
                ),
            ).isEmpty(),
        )
    }
}
