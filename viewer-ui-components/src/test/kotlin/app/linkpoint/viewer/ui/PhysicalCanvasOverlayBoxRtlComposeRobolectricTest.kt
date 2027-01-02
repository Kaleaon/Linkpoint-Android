package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhysicalCanvasOverlayBoxRtlComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun anchorsChildrenToPhysicalTopLeftInRtlWhilePreservingAmbientLayoutDirection() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var observedInnerDirection: LayoutDirection? = null
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                Box(modifier = Modifier.size(400.dp, 200.dp)) {
                    PhysicalCanvasOverlayBox(modifier = Modifier.fillMaxSize()) {
                        observedInnerDirection = LocalLayoutDirection.current
                        Box(
                            modifier = Modifier
                                .absoluteOffset { IntOffset(48, 24) }
                                .size(32.dp)
                                .testTag("physical_overlay_child"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val ltrBounds = composeRule.onNodeWithTag("physical_overlay_child").getUnclippedBoundsInRoot()
        assertEquals(LayoutDirection.Ltr, observedInnerDirection)

        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()

        val rtlBounds = composeRule.onNodeWithTag("physical_overlay_child").getUnclippedBoundsInRoot()
        assertEquals(LayoutDirection.Rtl, observedInnerDirection)

        val ltrLeftPx = ltrBounds.left.value * densityScale
        val rtlLeftPx = rtlBounds.left.value * densityScale
        val ltrTopPx = ltrBounds.top.value * densityScale
        val rtlTopPx = rtlBounds.top.value * densityScale

        assertEquals(48f, rtlLeftPx, 1f)
        assertEquals(24f, rtlTopPx, 1f)
        assertEquals(0f, abs(rtlLeftPx - ltrLeftPx), 1f)
        assertEquals(0f, abs(rtlTopPx - ltrTopPx), 1f)
    }
}
