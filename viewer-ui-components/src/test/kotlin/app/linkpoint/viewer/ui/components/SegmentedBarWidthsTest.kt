package app.linkpoint.viewer.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentedBarWidthsTest {
    @Test
    fun distributesRemainderToLabelThatNeedsExtraPixelBeforeLeadingSlots() {
        val widths = computeSegmentedBarWidthsPx(
            intrinsicWidthsPx = listOf(64, 101, 64),
            availableWidthPx = 309,
            spacingPx = 4,
        )
        assertEquals(listOf(100, 101, 100), widths)
        assertEquals(309, widths.sum() + 8)
    }

    @Test
    fun reservesRequiredRemainderAndSpendsDiscretionaryRemainderAtStart() {
        assertEquals(
            listOf(101, 100, 101),
            computeSegmentedBarWidthsPx(
                intrinsicWidthsPx = listOf(64, 64, 101),
                availableWidthPx = 310,
                spacingPx = 4,
            ),
        )
        // Two labels need the extra pixel but only one is available: keep the existing
        // uneven-fill fallback, never make a segment narrower than its intrinsic width.
        assertEquals(
            listOf(76, 113, 112),
            computeSegmentedBarWidthsPx(
                intrinsicWidthsPx = listOf(64, 101, 101),
                availableWidthPx = 309,
                spacingPx = 4,
            ),
        )
    }

    @Test
    fun fittingSegmentsUseBalancedSlotsWheneverAnIntrinsicRespectingAllocationExists() {
        for (a in 1..5) {
            for (b in 1..5) {
                for (c in 1..5) {
                    val intrinsic = listOf(a, b, c)
                    for (spacing in 0..2) {
                        for (available in 1..24) {
                            val contentWidth = available - spacing * 2
                            val widths = computeSegmentedBarWidthsPx(intrinsic, available, spacing)
                            if (contentWidth <= intrinsic.sum()) {
                                assertEquals(intrinsic, widths)
                            } else {
                                assertEquals(available, widths.sum() + spacing * 2)
                                assertTrue(widths.indices.all { widths[it] >= intrinsic[it] })
                                val base = contentWidth / 3
                                val remainder = contentWidth % 3
                                val maxSlot = base + if (remainder > 0) 1 else 0
                                val canBalance = intrinsic.all { it <= maxSlot } && intrinsic.count { it > base } <= remainder
                                if (canBalance) {
                                    assertTrue(
                                        "intrinsic=$intrinsic available=$available spacing=$spacing widths=$widths",
                                        widths.max() - widths.min() <= 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
