package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ConfigurationInfo
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.world.FilamentInitStatus
import app.linkpoint.viewer.world.FilamentRuntimeState
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderFallbackReason
import app.linkpoint.viewer.world.RenderMemoryTrimmable
import app.linkpoint.viewer.world.evaluatePlanetPreFlight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class PlanetScreenTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(
            File("src/main/kotlin/$relPath"),
            File("app/src/main/kotlin/$relPath"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
    }

    @Test
    fun leaveButtonRequiresConfirmationBeforeLeavingWorld() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = LocalWorldSession(
            params = PlanetParams(seed = 42L, name = "Test World"),
            displayName = "Explorer",
        )
        app.host.worldSession.value = session

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        val _ = composeRule.onNodeWithTag("planet_leave").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertNotNull("Clicking Leave must not leave world before confirmation", app.host.worldSession.value)
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("planet_leave_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertNotNull("Dismissing confirmation must keep world session active", app.host.worldSession.value)
        composeRule.onNodeWithTag("planet_leave_confirm").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("planet_leave").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertNull("Confirming leave dialog must clear active world session", app.host.worldSession.value)
    }

    @Test
    fun systemBackOpensLeaveConfirmationInsteadOfExitingImmediately() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = LocalWorldSession(
            params = PlanetParams(seed = 99L, name = "Back Test World"),
            displayName = "Explorer",
        )
        app.host.worldSession.value = session

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertNotNull("System back must not leave world before confirmation", app.host.worldSession.value)
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("planet_leave_dismiss").performClick()
        composeRule.waitForIdle()
        assertNotNull("Dismissing confirmation after back press must keep world active", app.host.worldSession.value)

        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertNull("Confirming leave after back press must clear world session", app.host.worldSession.value)
    }

    @Test
    fun planetScreenContractsAvoidRawJumpThreadAndGateLeaveWithBackHandler() {
        val src = readAppSource("app/linkpoint/viewer/ui/PlanetScreen.kt")

        assertFalse("PlanetScreen must not spawn raw Thread instances", src.contains("Thread {"))
        assertFalse("PlanetScreen must not sleep on a raw thread", src.contains("Thread.sleep("))
        assertTrue("PlanetScreen must manage HoldPad tap pulses via rememberCoroutineScope", src.contains("rememberCoroutineScope()"))
        assertTrue("PlanetScreen must register BackHandler", src.contains("BackHandler(enabled = !showLeaveConfirm)"))
        assertTrue("PlanetScreen must confirm leave via ConfirmDestructiveDialog", src.contains("ConfirmDestructiveDialog("))
        val leaveWorldCalls = Regex("""host\.leaveWorld\(\)""").findAll(src).count()
        assertTrue("host.leaveWorld() should only be invoked once (inside confirmation onConfirm)", leaveWorldCalls == 1)
    }

    @Test
    fun viewerHostTrimMemoryDispatchesToRegisteredPlanetRenderMemoryTrimmable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val received = mutableListOf<MemoryTrimTier>()
        val fakePlanetRenderer = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                received += tier
            }
        }

        app.host.registerActiveRenderEngine(fakePlanetRenderer)
        try {
            app.host.trimMemory(MemoryTrimTier.MODERATE)
            app.host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(listOf(MemoryTrimTier.MODERATE, MemoryTrimTier.AGGRESSIVE), received)
        } finally {
            app.host.unregisterActiveRenderEngine(fakePlanetRenderer)
        }

        app.host.trimMemory(MemoryTrimTier.NORMAL)
        assertEquals(
            "Unregistered renderer must not receive further trimMemory calls",
            listOf(MemoryTrimTier.MODERATE, MemoryTrimTier.AGGRESSIVE),
            received,
        )
    }

    @Test
    fun gles2DeviceFallsBackToGlesPlanetRendererWithoutInitializingFilament() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val gles2Config = ConfigurationInfo().apply {
            reqGlEsVersion = 0x00020000
        }
        Shadows.shadowOf(activityManager).setDeviceConfigurationInfo(gles2Config)
        NativeGraphicsLoader.resetForTesting()

        val preFlight = evaluatePlanetPreFlight(app, filamentInitError = null)
        assertEquals(RenderEngineBackend.OPENGL_ES, preFlight.activeBackend)
        assertFalse(preFlight.isFilamentSupported)
        assertEquals(RenderFallbackReason.GlesVersionTooLow(2, 0), preFlight.fallbackReason)

        val session = LocalWorldSession(
            params = PlanetParams(seed = 77L, name = "GLES 2 World"),
            displayName = "Explorer",
        )
        app.host.worldSession.value = session

        composeRule.setContent {
            LinkpointApp(app.host)
        }
        composeRule.waitForIdle()

        assertEquals(
            "GLES 2.0 pre-flight must skip NativeGraphicsLoader.ensureInitialized before GlesPlanetRenderer fallback",
            FilamentInitStatus.NOT_ATTEMPTED,
            FilamentRuntimeState.status,
        )

        // Leave control remains functional on GLES 2.0 devices.
        val _ = composeRule.onNodeWithTag("planet_leave").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("planet_leave_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertNull("Leave confirmation must clear world session on GLES 2.0", app.host.worldSession.value)
    }
}
