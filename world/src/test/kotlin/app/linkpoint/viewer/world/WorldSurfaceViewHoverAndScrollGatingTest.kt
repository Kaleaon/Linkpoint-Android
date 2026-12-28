package app.linkpoint.viewer.world

import android.content.Context
import android.view.InputDevice
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.accessibility.AccessibilityManager
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WorldSurfaceViewHoverAndScrollGatingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun obtainMouseEvent(
        action: Int,
        x: Float = 120f,
        y: Float = 140f,
        vscroll: Float = 0f,
        eventTimeMs: Long = 1_000L,
        source: Int = InputDevice.SOURCE_MOUSE,
    ): MotionEvent {
        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            },
        )
        val coords = arrayOf(
            MotionEvent.PointerCoords().apply {
                this.x = x
                this.y = y
                if (action == MotionEvent.ACTION_SCROLL) {
                    setAxisValue(MotionEvent.AXIS_VSCROLL, vscroll)
                }
            },
        )
        return MotionEvent.obtain(
            eventTimeMs,
            eventTimeMs,
            action,
            1,
            props,
            coords,
            0,
            0,
            1f,
            1f,
            0,
            0,
            source,
            0,
        )
    }

    private fun createViewWithTalkBackDisabled(): WorldSurfaceView {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val am = ctx.getSystemService(AccessibilityManager::class.java)!!
        shadowOf(am).setEnabled(false)
        shadowOf(am).setTouchExplorationEnabled(false)
        return WorldSurfaceView(ctx).apply {
            layout(0, 0, 800, 600)
        }
    }

    @Test
    fun mouseHoverSkipsDispatchAndResetsCursorWhenSuppressedAndResumesWhenCleared() {
        val view = createViewWithTalkBackDisabled()
        var suppressed = false
        val hoverCalls = mutableListOf<Pair<Float, Float>>()
        var exitCalls = 0
        view.isViewportPointerSuppressedProvider = { suppressed }
        view.onMouseHover = { x, y, _, _ ->
            hoverCalls += x to y
            view.applyHoverPointerIcon(interactive = true)
        }
        view.onMouseHoverExit = { exitCalls++ }

        // Normal hover dispatches and switches cursor to TYPE_HAND.
        val enter = obtainMouseEvent(MotionEvent.ACTION_HOVER_ENTER, x = 200f, y = 250f, eventTimeMs = 1_000L)
        try {
            assertTrue(view.dispatchGenericMotionEvent(enter))
        } finally {
            enter.recycle()
        }
        assertEquals(1, hoverCalls.size)
        assertEquals(PointerIcon.TYPE_HAND, view.currentPointerIconType)

        // Enabling suppression via provider skips hover dispatch and resets stale cursor to TYPE_ARROW.
        suppressed = true
        val moveWhileSuppressed = obtainMouseEvent(MotionEvent.ACTION_HOVER_MOVE, x = 240f, y = 260f, eventTimeMs = 1_100L)
        try {
            assertFalse(view.dispatchGenericMotionEvent(moveWhileSuppressed))
        } finally {
            moveWhileSuppressed.recycle()
        }
        assertEquals(1, hoverCalls.size)
        assertEquals(PointerIcon.TYPE_ARROW, view.currentPointerIconType)
        assertEquals(1, exitCalls)

        // Clearing suppression allows hover dispatch to resume immediately.
        suppressed = false
        val moveAfterResume = obtainMouseEvent(MotionEvent.ACTION_HOVER_MOVE, x = 280f, y = 270f, eventTimeMs = 1_200L)
        try {
            assertTrue(view.dispatchGenericMotionEvent(moveAfterResume))
        } finally {
            moveAfterResume.recycle()
        }
        assertEquals(2, hoverCalls.size)
        assertEquals(PointerIcon.TYPE_HAND, view.currentPointerIconType)
    }

    @Test
    fun setViewportPointerSuppressedImmediatelyResetsCursorWithoutRecursingOnNotifyExitFalse() {
        val view = createViewWithTalkBackDisabled()
        var exitCalls = 0
        view.onMouseHoverExit = {
            exitCalls++
            // Simulate renderer.clearViewportHover() calling back with notifyExit = false.
            view.clearMouseHoverState(notifyExit = false)
        }

        view.applyHoverPointerIcon(interactive = true)
        assertEquals(PointerIcon.TYPE_HAND, view.currentPointerIconType)

        view.setViewportPointerSuppressed(true)
        assertEquals(PointerIcon.TYPE_ARROW, view.currentPointerIconType)
        assertEquals("setViewportPointerSuppressed(true) must notify exit once without recursing", 1, exitCalls)
        assertTrue(view.isViewportPointerSuppressed())

        view.setViewportPointerSuppressed(false)
        assertFalse(view.isViewportPointerSuppressed())
    }

    @Test
    fun uncapturedScrollIsBlockedWhenSuppressedWhileCapturedMouselookScrollRemainsIntact() {
        val view = createViewWithTalkBackDisabled()
        val uncapturedScrolls = mutableListOf<Float>()
        val capturedScrolls = mutableListOf<Float>()
        view.onMouseScroll = { vscroll ->
            uncapturedScrolls += vscroll
            true
        }
        view.onCapturedPointerScroll = { vscroll ->
            capturedScrolls += vscroll
        }

        // Uncaptured scroll works when not suppressed.
        val activeScroll = obtainMouseEvent(MotionEvent.ACTION_SCROLL, vscroll = 1.0f, eventTimeMs = 1_000L)
        try {
            assertTrue(view.onGenericMotionEvent(activeScroll))
        } finally {
            activeScroll.recycle()
        }
        assertEquals(listOf(1.0f), uncapturedScrolls)

        // Uncaptured scroll is blocked when suppressed via setViewportPointerSuppressed(true).
        view.setViewportPointerSuppressed(true)
        val blockedScroll = obtainMouseEvent(MotionEvent.ACTION_SCROLL, vscroll = -1.0f, eventTimeMs = 1_100L)
        try {
            assertFalse(view.onGenericMotionEvent(blockedScroll))
        } finally {
            blockedScroll.recycle()
        }
        assertEquals(listOf(1.0f), uncapturedScrolls)

        // Captured-pointer mouselook scroll continues to work independently.
        assertTrue(
            view.handleCapturedPointerEvent(
                actionMasked = MotionEvent.ACTION_SCROLL,
                x = 0f,
                y = 0f,
                buttonState = 0,
                vscroll = 2.0f,
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
            ),
        )
        assertEquals(listOf(2.0f), capturedScrolls)

        // Uncaptured scroll resumes when suppression is cleared.
        view.setViewportPointerSuppressed(false)
        val resumedScroll = obtainMouseEvent(MotionEvent.ACTION_SCROLL, vscroll = -0.5f, eventTimeMs = 1_200L)
        try {
            assertTrue(view.onGenericMotionEvent(resumedScroll))
        } finally {
            resumedScroll.recycle()
        }
        assertEquals(listOf(1.0f, -0.5f), uncapturedScrolls)
    }
}
