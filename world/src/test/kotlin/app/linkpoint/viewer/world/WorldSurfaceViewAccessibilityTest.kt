package app.linkpoint.viewer.world

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class WorldSurfaceViewAccessibilityTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingParent(context: Context) : FrameLayout(context) {
        val sentEvents = mutableListOf<AccessibilityEvent>()

        override fun requestSendAccessibilityEvent(child: View, event: AccessibilityEvent): Boolean {
            sentEvents += event
            return true
        }
    }

    private fun withSdkInt(sdkInt: Int, block: () -> Unit) {
        val original = Build.VERSION.SDK_INT
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdkInt)
        try {
            block()
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", original)
        }
    }

    @Test
    fun createAccessibilityNodeInfoSetsScreenBoundsFromParentBoundsAndHostOffset() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val parent = RecordingParent(activity)
        val view = WorldSurfaceView(activity)
        parent.addView(view)
        activity.setContentView(parent)
        parent.layout(0, 0, 1000, 1000)
        view.layout(40, 60, 840, 660)

        val nodeId = WorldSurfaceView.sceneVirtualId(101L)
        val parentBounds = Rect(80, 100, 220, 240)
        view.virtualNodesProvider = { _, _ ->
            listOf(
                VirtualWorldNode(
                    virtualId = nodeId,
                    boundsInParent = parentBounds,
                    label = "Door",
                    roleDescription = "Interactive object",
                    isHudPrim = false,
                    localId = 101L,
                    centerXPx = 150f,
                    centerYPx = 170f,
                ),
            )
        }

        val provider = ViewCompat.getAccessibilityDelegate(view)?.getAccessibilityNodeProvider(view)
        assertNotNull("WorldSurfaceView must expose an AccessibilityNodeProviderCompat", provider)

        val node = provider!!.createAccessibilityNodeInfo(nodeId)
        assertNotNull("Virtual node info must be created for matching virtualId", node)
        assertEquals("Door", node!!.contentDescription)
        assertEquals("Interactive object", node.roleDescription)

        val hostLocation = IntArray(2)
        view.getLocationOnScreen(hostLocation)
        assertEquals(40, hostLocation[0])
        assertEquals(60, hostLocation[1])

        val expectedScreenBounds = Rect(parentBounds).apply {
            offset(hostLocation[0], hostLocation[1])
        }
        val actualScreenBounds = Rect()
        node.getBoundsInScreen(actualScreenBounds)
        assertEquals(expectedScreenBounds, actualScreenBounds)
    }

    @Test
    fun sendEventForVirtualViewDispatchesEventsOnApi30AndAbove() {
        withSdkInt(Build.VERSION_CODES.R) {
            assertVirtualViewEventsDispatched()
        }
    }

    @Test
    fun sendEventForVirtualViewDispatchesEventsOnApi29Fallback() {
        withSdkInt(Build.VERSION_CODES.Q) {
            assertVirtualViewEventsDispatched()
        }
    }

    private fun assertVirtualViewEventsDispatched() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val am = ctx.getSystemService(AccessibilityManager::class.java)!!
        shadowOf(am).setEnabled(true)
        shadowOf(am).setTouchExplorationEnabled(true)

        val parent = RecordingParent(ctx)
        val view = WorldSurfaceView(ctx)
        parent.addView(view)
        parent.layout(0, 0, 1000, 1000)
        view.layout(0, 0, 800, 600)

        val nodeId = WorldSurfaceView.hudVirtualId(42L)
        view.virtualNodesProvider = { _, _ ->
            listOf(
                VirtualWorldNode(
                    virtualId = nodeId,
                    boundsInParent = Rect(10, 20, 110, 120),
                    label = "HUD Button",
                    isHudPrim = true,
                    localId = 42L,
                    centerXPx = 60f,
                    centerYPx = 70f,
                ),
            )
        }
        view.virtualNodeClickHandler = { _, _, _ -> true }

        val provider = ViewCompat.getAccessibilityDelegate(view)?.getAccessibilityNodeProvider(view)
        assertNotNull("WorldSurfaceView must expose an AccessibilityNodeProviderCompat", provider)

        assertTrue(provider!!.performAction(nodeId, AccessibilityNodeInfoCompat.ACTION_ACCESSIBILITY_FOCUS, null))
        assertEquals(nodeId, view.focusedVirtualNode()?.virtualId)
        assertTrue(provider.performAction(nodeId, AccessibilityNodeInfoCompat.ACTION_CLICK, null))
        view.invalidateVirtualNodes()

        assertEquals(3, parent.sentEvents.size)

        val focusEvent = parent.sentEvents[0]
        assertEquals(AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED, focusEvent.eventType)
        assertEquals("HUD Button", focusEvent.contentDescription)
        assertEquals("android.widget.Button", focusEvent.className)
        assertEquals(ctx.packageName, focusEvent.packageName)
        assertTrue(focusEvent.isEnabled)

        val clickEvent = parent.sentEvents[1]
        assertEquals(AccessibilityEvent.TYPE_VIEW_CLICKED, clickEvent.eventType)
        assertEquals("HUD Button", clickEvent.contentDescription)

        val contentChangedEvent = parent.sentEvents[2]
        assertEquals(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, contentChangedEvent.eventType)
    }
}
