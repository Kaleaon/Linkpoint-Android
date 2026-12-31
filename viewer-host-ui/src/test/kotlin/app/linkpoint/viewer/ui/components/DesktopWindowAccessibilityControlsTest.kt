package app.linkpoint.viewer.ui.components

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DesktopWindowAccessibilityControlsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun stepDesktopFloaterRectPreservesShadedYOnHeightResizeAndClampsHeightBounds() {
        val viewport = LpViewport(1280, 800)
        val parkedShaded = LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440)

        val taller = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaHeightDp = 24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 464), taller)

        val shorter = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaHeightDp = -24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 416), shorter)

        val clampedMinHeight = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaHeightDp = -1000,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(
            LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = LayoutPackStateController.MIN_FLOATER_HEIGHT_DP),
            clampedMinHeight,
        )

        val clampedMaxHeight = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaHeightDp = 1000,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(
            LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = viewport.height),
            clampedMaxHeight,
        )
    }

    @Test
    fun buildFloaterResizeCustomActionsPreservesShadedYAndUnshadeReclampsToExpandedHeight() {
        val viewport = LpViewport(1280, 800)
        var overrides: Map<String, String> = emptyMap()
        val controller = LayoutPackStateController(
            initialPackKey = "polished",
            initialPaletteKey = "ink",
            loadOverrides = { overrides },
            saveOverrides = { overrides = it },
            initialViewport = viewport,
        )
        val _ = controller.floatPanel("inventory", LpRect(xDp = 40, yDp = 360, widthDp = 420, heightDp = 440))
        assertTrue(controller.togglePanelShaded("inventory"))

        val parkedShaded = LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440)
        val _ = controller.floatPanel("inventory", parkedShaded, headerHeightDp = 26)

        val resizeActions = buildFloaterResizeCustomActions(
            widerLabel = "Wider",
            narrowerLabel = "Narrower",
            tallerLabel = "Taller",
            shorterLabel = "Shorter",
            currentRect = { controller.layoutState.value.panels["inventory"]!!.floatRectDp!! },
            currentViewport = { viewport },
            currentShaded = { controller.isPanelShaded("inventory") },
            currentHeaderHeightDp = { 26 },
            onFocus = {},
            onRectChange = { updated ->
                val _ = controller.floatPanel("inventory", updated, headerHeightDp = 26)
            },
        )

        assertTrue(resizeActions.first { it.label == "Taller" }.action())
        assertEquals(
            LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 464),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        assertTrue(resizeActions.first { it.label == "Shorter" }.action())
        assertEquals(
            LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        assertTrue(resizeActions.first { it.label == "Taller" }.action())
        assertEquals(
            LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 464),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        // Unshading clamps yDp against the updated expanded height (800 - 464 = 336).
        assertFalse(controller.togglePanelShaded("inventory"))
        assertEquals(
            LpRect(xDp = 40, yDp = 800 - 464, widthDp = 420, heightDp = 464),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )
    }
}
