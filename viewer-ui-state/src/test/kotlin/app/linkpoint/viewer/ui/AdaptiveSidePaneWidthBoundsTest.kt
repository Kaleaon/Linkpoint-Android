package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveSidePaneWidthBoundsTest {

    @Test(timeout = 10_000L)
    fun recentPeopleDetailPane_capsAt340dpOnWideTablets() {
        // RecentPeopleScreen & FriendsScreen on 1280dp (~1200dp post-rail) and 1400dp (~1320dp post-rail) tablets.
        val recent1200 = computeAdaptiveSidePaneWidth(
            containerWidth = 1200.dp,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        assertEquals(340f, recent1200.value, 0.01f)

        val recent1320 = computeAdaptiveSidePaneWidth(
            containerWidth = 1320.dp,
            fraction = FRIEND_DETAIL_PANE_WIDTH_FRACTION,
            minWidth = FRIEND_DETAIL_PANE_MIN_WIDTH,
            maxWidth = FRIEND_DETAIL_PANE_MAX_WIDTH,
            minPrimaryWidth = FRIEND_LIST_MIN_PRIMARY_WIDTH,
        )
        assertEquals(340f, recent1320.value, 0.01f)
    }

    @Test(timeout = 10_000L)
    fun mapInspectorPane_scalesProportionallyWith360dpCanvasFloorAndCapsAt420dp() {
        // MapScreen inspector: 42.5% clamped to 240..420dp with 360dp canvas floor and section spacing.
        val mapInner600 = computeAdaptiveSidePaneWidth(
            containerWidth = 576.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(204f, mapInner600.value, 0.01f)
        assertTrue(576f - 12f - mapInner600.value >= 360f)

        val mapInner720 = computeAdaptiveSidePaneWidth(
            containerWidth = 696.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(696f * MAP_INSPECTOR_PANE_WIDTH_FRACTION, mapInner720.value, 0.01f)
        assertTrue(mapInner720.value in 240f..420f)
        assertTrue(696f - 12f - mapInner720.value >= 360f)

        val mapInner840 = computeAdaptiveSidePaneWidth(
            containerWidth = 816.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(816f * MAP_INSPECTOR_PANE_WIDTH_FRACTION, mapInner840.value, 0.01f)
        assertTrue(mapInner840.value in 240f..420f)

        // 1280dp tablet (~1176dp inner width) and 1400dp tablet (~1296dp inner width) cap at 420dp.
        val mapInner1176 = computeAdaptiveSidePaneWidth(
            containerWidth = 1176.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(420f, mapInner1176.value, 0.01f)

        val mapInner1296 = computeAdaptiveSidePaneWidth(
            containerWidth = 1296.dp,
            fraction = MAP_INSPECTOR_PANE_WIDTH_FRACTION,
            minWidth = MAP_INSPECTOR_PANE_MIN_WIDTH,
            maxWidth = ADAPTIVE_SPLIT_MAX_PANE_WIDTH,
            minPrimaryWidth = MAP_CANVAS_MIN_PRIMARY_WIDTH,
            dividerWidth = 12.dp,
        )
        assertEquals(420f, mapInner1296.value, 0.01f)
    }
}
