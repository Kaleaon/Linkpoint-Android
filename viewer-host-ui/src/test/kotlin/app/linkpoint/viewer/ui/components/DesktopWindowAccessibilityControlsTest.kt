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
    fun stepDesktopFloaterRectIgnoresDeltaHeightWhenShadedAndAllowsHorizontalAndUnshadedResize() {
        val viewport = LpViewport(1280, 800)
        val parkedShaded = LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440)

        val taller = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaHeightDp = 24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(parkedShaded, taller)

        val shorter = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaHeightDp = -24,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(parkedShaded, shorter)

        val extremeShrink = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaHeightDp = -1000,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(parkedShaded, extremeShrink)

        val extremeGrow = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaHeightDp = 1000,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(parkedShaded, extremeGrow)

        // Horizontal resize and movement still apply while shaded and keep stored heightDp intact.
        val widerWhileShaded = stepDesktopFloaterRect(
            rect = parkedShaded,
            viewport = viewport,
            deltaXDp = 12,
            deltaYDp = 10,
            deltaWidthDp = 24,
            deltaHeightDp = 48,
            shaded = true,
            headerHeightDp = 26,
        )
        assertEquals(LpRect(xDp = 52, yDp = 710, widthDp = 444, heightDp = 440), widerWhileShaded)

        // Unshaded vertical resize still updates and clamps heightDp normally.
        val unshaded = LpRect(xDp = 40, yDp = 100, widthDp = 420, heightDp = 440)
        assertEquals(
            LpRect(xDp = 40, yDp = 100, widthDp = 420, heightDp = 464),
            stepDesktopFloaterRect(rect = unshaded, viewport = viewport, deltaHeightDp = 24, shaded = false),
        )
        assertEquals(
            LpRect(xDp = 40, yDp = 100, widthDp = 420, heightDp = LayoutPackStateController.MIN_FLOATER_HEIGHT_DP),
            stepDesktopFloaterRect(rect = unshaded, viewport = viewport, deltaHeightDp = -1000, shaded = false),
        )
        assertEquals(
            LpRect(xDp = 40, yDp = 0, widthDp = 420, heightDp = viewport.height),
            stepDesktopFloaterRect(rect = unshaded, viewport = viewport, deltaHeightDp = 1000, shaded = false),
        )
    }

    @Test
    fun buildFloaterResizeCustomActionsLocksHeightWhileShadedAndRestoresStoredHeightOnUnshade() {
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
            LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        assertTrue(resizeActions.first { it.label == "Shorter" }.action())
        assertEquals(
            LpRect(xDp = 40, yDp = 700, widthDp = 420, heightDp = 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        // Horizontal resize remains active while shaded.
        assertTrue(resizeActions.first { it.label == "Wider" }.action())
        assertEquals(
            LpRect(xDp = 40, yDp = 700, widthDp = 444, heightDp = 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )

        // Unshading clamps yDp against the preserved expanded height (800 - 440 = 360).
        assertFalse(controller.togglePanelShaded("inventory"))
        assertEquals(
            LpRect(xDp = 40, yDp = 800 - 440, widthDp = 444, heightDp = 440),
            controller.layoutState.value.panels["inventory"]?.floatRectDp,
        )
    }
}
