package app.linkpoint.viewer.world

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.handleDressingRoomTrimEvent
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class OfflineDressingRoomTrimRobolectricTest {

    @Test
    fun viewerHostTrimMemoryDispatchesDressingRoomEventsWithoutOverwritingPrimaryEngine() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("dressing_room_trim_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.CONSTRAINED)
        val host = ViewerHost(app, prefs)

        val primaryEngineTrimTiers = ArrayList<MemoryTrimTier>()
        val primaryEngine = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = primaryEngineTrimTiers.add(tier)
            }
        }
        host.registerActiveRenderEngine(primaryEngine)

        val normalTrims = ArrayList<MemoryTrimTier>()
        var rendererDestroyed = false
        var force2DFallback = false

        val collectJob = launch {
            host.dressingRoomTrimEvent.drop(1).collect { event ->
                handleDressingRoomTrimEvent(
                    tier = event.tier,
                    onNormalTrim = { tier -> val _ = normalTrims.add(tier) },
                    onAggressiveTrim = {
                        rendererDestroyed = true
                        force2DFallback = true
                    },
                )
            }
        }
        // Yield once so collector starts observing before trimMemory signals fire.
        kotlinx.coroutines.yield()

        host.trimMemory(MemoryTrimTier.NORMAL)
        kotlinx.coroutines.yield()
        assertEquals(1L, host.dressingRoomTrimEvent.value.sequence)
        assertEquals(MemoryTrimTier.NORMAL, host.dressingRoomTrimEvent.value.tier)
        assertEquals(listOf(MemoryTrimTier.NORMAL), normalTrims)
        assertFalse(rendererDestroyed)
        assertFalse(force2DFallback)
        assertEquals(listOf(MemoryTrimTier.NORMAL), primaryEngineTrimTiers)

        host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        kotlinx.coroutines.yield()
        assertEquals(2L, host.dressingRoomTrimEvent.value.sequence)
        assertEquals(MemoryTrimTier.AGGRESSIVE, host.dressingRoomTrimEvent.value.tier)
        assertTrue("Aggressive trim must destroy 3D dressing room renderer", rendererDestroyed)
        assertTrue("Aggressive trim must enable 2D lookbook fallback", force2DFallback)
        assertEquals(listOf(MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE), primaryEngineTrimTiers)

        collectJob.cancel()
        host.unregisterActiveRenderEngine(primaryEngine)
    }
}
