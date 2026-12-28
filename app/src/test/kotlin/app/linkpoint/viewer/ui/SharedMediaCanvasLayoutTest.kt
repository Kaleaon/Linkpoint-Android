package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasBounds
import app.linkpoint.viewer.ui.components.resolveViewportBoundedCanvasMaxHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedMediaCanvasLayoutTest {
    @Test
    fun twoColumnStudioSpecCapsCanvasWidth() {
        assertEquals(0.75f, sharedMediaCanvasWidthFraction(twoColumn = true), 0.0f)
    }

    @Test
    fun singleColumnSpecKeepsFullCanvasWidth() {
        assertEquals(1.0f, sharedMediaCanvasWidthFraction(twoColumn = false), 0.0f)
    }

    @Test
    fun compactLandscape360DpCapsParcelAndMediaCanvasesBelow220DpWithExactAspectRatio() {
        val parcelBounds = resolveViewportBoundedCanvasBounds(
            windowHeightDp = 360.dp,
            aspectRatio = 1f,
            compactHeightFraction = PARCEL_GRID_COMPACT_HEIGHT_FRACTION,
            minHeight = PARCEL_GRID_COMPACT_MIN_HEIGHT,
        )
        assertTrue(parcelBounds.isBounded)
        assertTrue("Expected 1:1 parcel height < 220dp, got ${parcelBounds.maxHeight}", parcelBounds.maxHeight < 220.dp)
        assertEquals(198f, parcelBounds.maxHeight.value, 0.01f)
        assertEquals(parcelBounds.maxHeight.value, parcelBounds.maxWidth.value, 0.01f)

        val mediaBounds = resolveViewportBoundedCanvasBounds(
            windowHeightDp = 360.dp,
            aspectRatio = 16f / 9f,
            compactHeightFraction = SHARED_MEDIA_COMPACT_HEIGHT_FRACTION,
            minHeight = SHARED_MEDIA_COMPACT_MIN_HEIGHT,
        )
        assertTrue(mediaBounds.isBounded)
        assertTrue("Expected 16:9 media height < 220dp, got ${mediaBounds.maxHeight}", mediaBounds.maxHeight < 220.dp)
        assertEquals(180f, mediaBounds.maxHeight.value, 0.01f)
        assertEquals(320f, mediaBounds.maxWidth.value, 0.01f)
        assertEquals(16f / 9f, mediaBounds.maxWidth.value / mediaBounds.maxHeight.value, 0.001f)
    }

    @Test
    fun portraitPhoneAndTabletHeightsRemainUncapped() {
        val uncappedHeights = listOf(COMPACT_HEIGHT_MIN_DP.dp, 600.dp, 800.dp, 891.dp, 1024.dp)
        for (height in uncappedHeights) {
            val parcelBounds = resolveViewportBoundedCanvasBounds(
                windowHeightDp = height,
                aspectRatio = 1f,
                compactHeightFraction = PARCEL_GRID_COMPACT_HEIGHT_FRACTION,
                minHeight = PARCEL_GRID_COMPACT_MIN_HEIGHT,
            )
            assertFalse("Expected portrait/tablet height $height to stay uncapped for 1:1", parcelBounds.isBounded)
            assertFalse(parcelBounds.maxHeight.isSpecified)
            assertFalse(parcelBounds.maxWidth.isSpecified)

            val mediaBounds = resolveViewportBoundedCanvasBounds(
                windowHeightDp = height,
                aspectRatio = 16f / 9f,
                compactHeightFraction = SHARED_MEDIA_COMPACT_HEIGHT_FRACTION,
                minHeight = SHARED_MEDIA_COMPACT_MIN_HEIGHT,
            )
            assertFalse("Expected portrait/tablet height $height to stay uncapped for 16:9", mediaBounds.isBounded)
        }
    }

    @Test
    fun compactHeightBoundaryFloorAndDegenerateInputsClampSafely() {
        val justBelowThreshold = resolveViewportBoundedCanvasMaxHeight(
            windowHeightDp = (COMPACT_HEIGHT_MIN_DP - 1f).dp,
            compactHeightFraction = 0.5f,
            minHeight = 140.dp,
        )
        assertTrue(justBelowThreshold.isSpecified)
        assertEquals(239.5f, justBelowThreshold.value, 0.01f)

        val floorApplied = resolveViewportBoundedCanvasMaxHeight(
            windowHeightDp = 240.dp,
            compactHeightFraction = 0.5f,
            minHeight = 140.dp,
        )
        assertEquals(140f, floorApplied.value, 0.01f)

        val shorterThanFloor = resolveViewportBoundedCanvasMaxHeight(
            windowHeightDp = 100.dp,
            compactHeightFraction = 0.5f,
            minHeight = 140.dp,
        )
        assertEquals(100f, shorterThanFloor.value, 0.01f)

        assertFalse(
            resolveViewportBoundedCanvasMaxHeight(
                windowHeightDp = Dp.Unspecified,
                compactHeightFraction = 0.5f,
            ).isSpecified,
        )
        assertFalse(
            resolveViewportBoundedCanvasMaxHeight(
                windowHeightDp = Dp.Infinity,
                compactHeightFraction = 0.5f,
            ).isSpecified,
        )
    }
}
