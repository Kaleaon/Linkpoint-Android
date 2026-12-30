package app.linkpoint.viewer

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.util.Rational
import android.view.View
import android.widget.FrameLayout
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.WorldViewportPipBoundsTracker
import app.linkpoint.viewer.world.AdaptiveVSyncController
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.WorldSurfaceView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * Unit and wiring contract tests for Android Picture-in-Picture (PiP) mode:
 * - PiP eligibility (logged in on [NavDestination.WORLD], setting enabled, device supported)
 * - Viewport render lifecycle preservation across `ON_PAUSE` while in PiP
 * - Foreground / `AgentPause` suppression while PiP is visible
 * - 30 FPS V-Sync cap and 0.65x render scale cap in PiP
 * - Manifest, `MainActivity`, `Root`, and `WorldScreen` wiring contracts
 */
class PictureInPictureModeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0))
    }

    private fun resolveAppFile(relative: String): File {
        val candidates = listOf(File(relative), File("app/$relative"), File("../app/$relative"))
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relative from ${File(".").absolutePath}")
    }

    @Test
    fun pipEligibilityRequiresLoggedInOnWorldTabAndOptInSetting() {
        assertTrue(
            PictureInPicturePolicy.isEligible(
                connectionState = ConnectionState.CONNECTED,
                activeAppTab = NavDestination.WORLD.name,
                settingEnabled = true,
                deviceSupported = true,
            ),
        )
        assertTrue(
            PictureInPicturePolicy.isEligible(
                connectionState = ConnectionState.RECONNECTING,
                activeAppTab = "world",
                settingEnabled = true,
                deviceSupported = true,
            ),
        )

        // Setting disabled (default opt-in off)
        assertFalse(
            PictureInPicturePolicy.isEligible(
                connectionState = ConnectionState.CONNECTED,
                activeAppTab = NavDestination.WORLD.name,
                settingEnabled = false,
                deviceSupported = true,
            ),
        )

        // Device does not support PiP
        assertFalse(
            PictureInPicturePolicy.isEligible(
                connectionState = ConnectionState.CONNECTED,
                activeAppTab = NavDestination.WORLD.name,
                settingEnabled = true,
                deviceSupported = false,
            ),
        )

        // Non-WORLD destinations are ineligible
        for (dest in NavDestination.entries.filter { it != NavDestination.WORLD }) {
            assertFalse(
                "Destination ${dest.name} must not trigger PiP",
                PictureInPicturePolicy.isEligible(
                    connectionState = ConnectionState.CONNECTED,
                    activeAppTab = dest.toTelemetryTabName(),
                    settingEnabled = true,
                    deviceSupported = true,
                ),
            )
        }

        // Disconnected / connecting / logging out states are ineligible
        for (state in listOf(ConnectionState.DISCONNECTED, ConnectionState.CONNECTING, ConnectionState.LOGGING_OUT)) {
            assertFalse(
                "State $state must not trigger PiP",
                PictureInPicturePolicy.isEligible(
                    connectionState = state,
                    activeAppTab = NavDestination.WORLD.name,
                    settingEnabled = true,
                    deviceSupported = true,
                ),
            )
        }
    }

    @Test
    fun worldViewportStaysRenderingWhileStartedInPipAndStopsOnStop() {
        // Normal foreground resumed state
        assertTrue(
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = true,
                isStarted = true,
                isInPictureInPictureMode = false,
            ),
        )

        // Paused while still STARTED outside PiP (e.g. translucent dialog or paused multi-window) keeps rendering
        assertTrue(
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = false,
                isStarted = true,
                isInPictureInPictureMode = false,
            ),
        )

        // Moving to STOPPED outside PiP must stop rendering
        assertFalse(
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = false,
                isStarted = false,
                isInPictureInPictureMode = false,
            ),
        )

        // Entering PiP moves Activity to STARTED (paused, not resumed): must keep rendering
        assertTrue(
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = false,
                isStarted = true,
                isInPictureInPictureMode = true,
            ),
        )

        // Dismissing PiP moves Activity to STOPPED: must stop rendering
        assertFalse(
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = false,
                isStarted = false,
                isInPictureInPictureMode = true,
            ),
        )

        // Inactive World tab never renders visible even when resumed or in PiP
        assertFalse(
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = false,
                isResumed = true,
                isStarted = true,
                isInPictureInPictureMode = false,
            ),
        )
        assertFalse(
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = false,
                isResumed = false,
                isStarted = true,
                isInPictureInPictureMode = true,
            ),
        )
    }

    @Test
    fun sessionLifecycleTrackerSkipsAgentPauseWhilePipIsVisible() = runBlocking {
        val transitions = mutableListOf<Boolean>()
        val tracker = SessionLifecycleTracker(onTransition = { transitions += it })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(stubHttp, scope)
        val binding = bindForegroundLifecycle(scope, tracker.appInForeground, session)
        try {
            tracker.onActivityStarted()
            assertTrue(tracker.appInForeground.value)
            assertTrue(session.inForeground.value)

            // Entering PiP keeps foreground active even if onStop fires on an edge transition
            tracker.setPictureInPicture(true)
            tracker.onActivityStopped()
            assertTrue("PiP must keep appInForeground true to skip AgentPause", tracker.appInForeground.value)
            assertTrue("ViewerSession must stay inForeground while PiP is visible", session.inForeground.value)

            // Exiting PiP with no started Activity transitions to background so AgentPause can run
            tracker.setPictureInPicture(false)
            assertFalse(tracker.appInForeground.value)
            assertFalse(session.inForeground.value)
            assertEquals(listOf(true, false), transitions)
        } finally {
            binding.cancel()
            scope.cancel()
        }
    }

    @Test
    fun pipCapsRenderScaleToPointSixFiveAndFrameRateToThirtyFps() {
        val pipProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
            dynamicResolutionEnabled = false,
            drawDistanceMeters = 128f,
            maxDrawnObjects = 1000,
            batterySaverEnabled = false,
            pictureInPictureMode = true,
        )
        assertTrue(pipProfile.enabled)
        assertEquals(0.65f, pipProfile.maxScale, 0.0001f)
        assertEquals(0.50f, pipProfile.minScale, 0.0001f)
        assertFalse(pipProfile.highQualityUpscaling)

        // Even when battery saver is also enabled, PiP's tighter 0.65 cap wins
        val pipAndBatteryProfile = WorldRenderOptimization.resolveRenderResolutionProfile(
            dynamicResolutionEnabled = true,
            drawDistanceMeters = 128f,
            maxDrawnObjects = 1000,
            batterySaverEnabled = true,
            pictureInPictureMode = true,
        )
        assertEquals(0.65f, pipAndBatteryProfile.maxScale, 0.0001f)

        val vsync = AdaptiveVSyncController()
        for (refreshHz in listOf(60f, 90f, 120f)) {
            for (mode in VSyncMode.entries) {
                val decision = vsync.resolve(
                    mode = mode,
                    displayRefreshHz = refreshHz,
                    power = DevicePowerState(isCharging = true, batteryPercent = 100, inPictureInPicture = true),
                )
                assertEquals(
                    "PiP must cap target FPS to 30 on ${refreshHz}Hz ($mode)",
                    30f,
                    decision.targetFps,
                    0.01f,
                )
                assertEquals(30f, decision.surfaceFrameRateHint, 0.01f)
                assertTrue(decision.statusBadge.startsWith("PiP"))
            }
        }
    }

    @Test
    fun pipGeometryPolicyValidatesBoundsAndGatesSeamlessResize() {
        val valid = PictureInPicturePolicy.PipViewportBounds(left = 96, top = 64, right = 1096, bottom = 664)
        assertTrue(PictureInPicturePolicy.isValidViewportBounds(valid))
        assertTrue(PictureInPicturePolicy.shouldEnableSeamlessResize(valid))

        val resolvedValid = PictureInPicturePolicy.resolveGeometry(valid)
        assertEquals(valid, resolvedValid.sourceBounds)
        assertEquals(PictureInPicturePolicy.PipAspectRatio(5, 3), resolvedValid.aspectRatio)
        assertTrue(resolvedValid.seamlessResizeEnabled)

        val invalidCases = listOf(
            null,
            PictureInPicturePolicy.PipViewportBounds(0, 0, 0, 0),
            PictureInPicturePolicy.PipViewportBounds(100, 100, 100, 500),
            PictureInPicturePolicy.PipViewportBounds(100, 500, 500, 500),
            PictureInPicturePolicy.PipViewportBounds(500, 100, 100, 400),
            PictureInPicturePolicy.PipViewportBounds(-10, 0, 500, 400),
            PictureInPicturePolicy.PipViewportBounds(0, -10, 500, 400),
        )
        for (bounds in invalidCases) {
            assertFalse("Bounds $bounds must be rejected", PictureInPicturePolicy.isValidViewportBounds(bounds))
            assertFalse("Seamless resize must be disabled for $bounds", PictureInPicturePolicy.shouldEnableSeamlessResize(bounds))
            val resolved = PictureInPicturePolicy.resolveGeometry(bounds)
            assertNull("sourceBounds must be omitted for $bounds", resolved.sourceBounds)
            assertEquals(
                PictureInPicturePolicy.PipAspectRatio(
                    PictureInPicturePolicy.ASPECT_RATIO_NUMERATOR,
                    PictureInPicturePolicy.ASPECT_RATIO_DENOMINATOR,
                ),
                resolved.aspectRatio,
            )
            assertFalse(resolved.seamlessResizeEnabled)
        }
    }

    @Test
    fun pipGeometryPolicyClampsAspectRatioToAndroidSupportedRange() {
        // Ultra-wide split-screen / tabletop viewport (> 2.39:1) clamps to 239:100
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(239, 100),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(0, 0, 2400, 600),
            ),
        )
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(239, 100),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(0, 0, 240, 100),
            ),
        )
        // Exact upper bound stays 239:100
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(239, 100),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(0, 0, 2390, 1000),
            ),
        )

        // Ultra-tall narrow split-screen viewport (< 1:2.39) clamps to 100:239
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(100, 239),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(0, 0, 300, 1200),
            ),
        )
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(100, 239),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(0, 0, 100, 240),
            ),
        )
        // Exact lower bound stays 100:239
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(100, 239),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(0, 0, 1000, 2390),
            ),
        )

        // Normal ratios reduce cleanly via GCD
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(16, 9),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(0, 0, 1920, 1080),
            ),
        )
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(1, 1),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(80, 40, 1080, 1040),
            ),
        )
        assertEquals(
            PictureInPicturePolicy.PipAspectRatio(6, 13),
            PictureInPicturePolicy.computeAspectRatio(
                PictureInPicturePolicy.PipViewportBounds(0, 0, 1080, 2340),
            ),
        )
    }

    @Test
    fun pipGeometryCoordinatorCoalescesDeduplicatesAndCancelsOnDestroy() {
        val posted = ArrayDeque<Runnable>()
        val applied = mutableListOf<PipParamsSnapshot>()
        val coordinator = PictureInPictureGeometryCoordinator(
            isPipSupported = { true },
            postToMainLooper = { posted.addLast(it) },
            removeFromMainLooper = { posted.remove(it) },
            applyParams = { snapshot ->
                applied += snapshot
                true
            },
        )

        // Multiple updates before the main looper runs coalesce into a single posted Runnable.
        val bounds = PictureInPicturePolicy.PipViewportBounds(96, 64, 896, 664)
        coordinator.updateEligibilityState(autoEnter = true, voiceMuted = false)
        coordinator.onViewportBoundsChanged(bounds)
        coordinator.schedulePostLayoutRefresh()
        assertEquals(1, posted.size)
        assertTrue("Updates must not apply synchronously before post-layout flush", applied.isEmpty())

        posted.removeFirst().run()
        assertEquals(1, applied.size)
        assertEquals(bounds, applied.single().geometry.sourceBounds)
        assertEquals(PictureInPicturePolicy.PipAspectRatio(4, 3), applied.single().geometry.aspectRatio)
        assertTrue(applied.single().geometry.seamlessResizeEnabled)

        // Identical state + bounds must not trigger duplicate setPictureInPictureParams IPC calls.
        coordinator.onViewportBoundsChanged(bounds)
        coordinator.updateEligibilityState(autoEnter = true, voiceMuted = false)
        coordinator.schedulePostLayoutRefresh()
        while (posted.isNotEmpty()) {
            posted.removeFirst().run()
        }
        assertEquals(1, applied.size)

        // Clearing bounds falls back to 16:9 with seamless resize disabled.
        coordinator.onViewportBoundsChanged(null)
        assertEquals(1, posted.size)
        posted.removeFirst().run()
        assertEquals(2, applied.size)
        assertNull(applied.last().geometry.sourceBounds)
        assertEquals(PictureInPicturePolicy.PipAspectRatio(16, 9), applied.last().geometry.aspectRatio)
        assertFalse(applied.last().geometry.seamlessResizeEnabled)

        // Destroy cancels pending refreshes and ignores subsequent updates.
        coordinator.onViewportBoundsChanged(bounds)
        assertEquals(1, posted.size)
        coordinator.destroy()
        assertTrue(posted.isEmpty())
        coordinator.schedulePostLayoutRefresh()
        assertTrue(posted.isEmpty())
        assertEquals(2, applied.size)
    }

    @Test
    fun manifestAndActivityWirePictureInPictureContract() {
        val manifest = resolveAppFile("src/main/AndroidManifest.xml").readText()
        val mainActivity = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer")
        val root = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
        val worldScreen = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "MainActivity manifest entry must declare android:supportsPictureInPicture=\"true\"",
            manifest.contains("android:supportsPictureInPicture=\"true\""),
        )
        assertTrue(
            "MainActivity must configure PictureInPictureParams with aspect ratio, RemoteActions, and lifecycle hooks",
            mainActivity.contains("PictureInPictureParams.Builder()") &&
                mainActivity.contains("setAspectRatio(aspectRatio)") &&
                mainActivity.contains("setActions(listOf(muteAction, fullscreenAction))") &&
                mainActivity.contains("setAutoEnterEnabled(true)") &&
                mainActivity.contains("override fun onUserLeaveHint()") &&
                mainActivity.contains("override fun onPictureInPictureModeChanged("),
        )
        assertFalse(
            "MainActivity must not read window?.decorView?.getGlobalVisibleRect for PiP sourceRectHint",
            mainActivity.contains("window?.decorView?.getGlobalVisibleRect"),
        )
        assertTrue(
            "MainActivity must wire Voice Mute and Fullscreen RemoteActions",
            mainActivity.contains("VoiceCallNotifications.ACTION_TOGGLE_MUTE") &&
                mainActivity.contains("PictureInPicturePolicy.ACTION_RESTORE_FULLSCREEN"),
        )
        assertTrue(
            "Root must observe host.isInPictureInPictureMode, announce PiP transitions " +
                "politely to TalkBack, and render chrome-free worldViewport",
            Regex(
                """host\.isInPictureInPictureMode\.collectAsStateWithLifecycle\(\)[\s\S]*?pip_announcement_entered[\s\S]*?pip_announcement_exited[\s\S]*?linkpointPoliteStatus\(pipAnnouncement\)[\s\S]*?testTag\("pip_mode_live_region"\)""",
            ).containsMatchIn(root) &&
                root.contains("if (isInPictureInPictureMode && destination == NavDestination.WORLD)"),
        )
        assertTrue(
            "WorldScreen must sync renderer.pictureInPictureMode and pause HUD overlays in PiP",
            worldScreen.contains("renderer.pictureInPictureMode = isInPip") &&
                worldScreen.contains("PictureInPicturePolicy.shouldRenderWorldViewport(") &&
                worldScreen.contains("if (isActive && !isInPip)"),
        )
    }
}

@RunWith(RobolectricTestRunner::class)
class PictureInPictureGeometryRobolectricTest {

    private fun launchMainActivityWithPipFeature(): Pair<MainActivity, MutableList<PictureInPictureParams>> {
        val app = RuntimeEnvironment.getApplication()
        Shadows.shadowOf(app.packageManager)
            .setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true)
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        ShadowLooper.idleMainLooper()
        val applied = mutableListOf<PictureInPictureParams>()
        activity.pipParamsApplier = { params -> applied += params }
        return activity to applied
    }

    private fun attachWorldSurfaceInChromeInsetHost(
        activity: MainActivity,
        insetLeft: Int,
        insetTop: Int,
        viewportWidth: Int,
        viewportHeight: Int,
    ): Triple<FrameLayout, WorldSurfaceView, WorldViewportPipBoundsTracker> {
        val root = FrameLayout(activity)
        val surfaceView = WorldSurfaceView(activity)
        root.addView(
            surfaceView,
            FrameLayout.LayoutParams(viewportWidth, viewportHeight).apply {
                leftMargin = insetLeft
                topMargin = insetTop
            },
        )
        activity.setContentView(root)
        val tracker = WorldViewportPipBoundsTracker { bounds ->
            activity.pipGeometryCoordinator.onViewportBoundsChanged(bounds)
        }
        tracker.attach(surfaceView)
        return Triple(root, surfaceView, tracker)
    }

    private fun updateViewportLayoutParams(
        surfaceView: WorldSurfaceView,
        insetLeft: Int,
        insetTop: Int,
        viewportWidth: Int,
        viewportHeight: Int,
    ) {
        surfaceView.layoutParams = FrameLayout.LayoutParams(viewportWidth, viewportHeight).apply {
            leftMargin = insetLeft
            topMargin = insetTop
        }
        surfaceView.requestLayout()
    }

    @Test
    fun chromeInsetViewportUsesLiveWorldSurfaceBoundsNotDecorView() {
        val (activity, applied) = launchMainActivityWithPipFeature()
        val (_, surfaceView, tracker) = attachWorldSurfaceInChromeInsetHost(
            activity = activity,
            insetLeft = 56,
            insetTop = 48,
            viewportWidth = 320,
            viewportHeight = 240,
        )
        try {
            ShadowLooper.idleMainLooper()
            assertTrue("Expected PiP params to be applied after viewport layout", applied.isNotEmpty())
            val params = applied.last()
            assertEquals(Rect(56, 48, 376, 288), params.sourceRectHint)
            assertEquals(Rational(4, 3), params.aspectRatio)
            assertTrue(params.isSeamlessResizeEnabled)
            assertEquals(2, params.actions.size)
        } finally {
            tracker.detach(surfaceView)
        }
    }

    @Test
    fun configChangeAndPipTransitionRefreshPostLayoutAndDeduplicate() {
        val (activity, applied) = launchMainActivityWithPipFeature()
        val (_, surfaceView, tracker) = attachWorldSurfaceInChromeInsetHost(
            activity = activity,
            insetLeft = 0,
            insetTop = 48,
            viewportWidth = 300,
            viewportHeight = 450,
        )
        try {
            ShadowLooper.idleMainLooper()
            assertEquals(1, applied.size)
            assertEquals(Rect(0, 48, 300, 498), applied.last().sourceRectHint)
            assertEquals(Rational(2, 3), applied.last().aspectRatio)

            // Rotation / configuration change must NOT push stale pre-layout bounds synchronously.
            val landscapeConfig = Configuration(activity.resources.configuration).apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
            }
            activity.onConfigurationChanged(landscapeConfig)
            activity.onPictureInPictureModeChanged(false, landscapeConfig)
            assertEquals(
                "onConfigurationChanged and onPictureInPictureModeChanged must defer until post-layout",
                1,
                applied.size,
            )

            // Layout settles with a left navigation rail inset and resized 2:1 viewport.
            updateViewportLayoutParams(
                surfaceView = surfaceView,
                insetLeft = 72,
                insetTop = 24,
                viewportWidth = 320,
                viewportHeight = 160,
            )
            ShadowLooper.idleMainLooper()
            assertEquals(2, applied.size)
            assertEquals(Rect(72, 24, 392, 184), applied.last().sourceRectHint)
            assertEquals(Rational(2, 1), applied.last().aspectRatio)
            assertTrue(applied.last().isSeamlessResizeEnabled)

            // Repeating layout/config refresh with identical geometry is deduplicated.
            activity.onConfigurationChanged(landscapeConfig)
            tracker.sync(surfaceView)
            ShadowLooper.idleMainLooper()
            assertEquals(2, applied.size)
        } finally {
            tracker.detach(surfaceView)
        }
    }

    @Test
    fun extremeSplitScreenAndTabletopAspectRatiosClampWithoutException() {
        val (activity, applied) = launchMainActivityWithPipFeature()
        val (_, surfaceView, tracker) = attachWorldSurfaceInChromeInsetHost(
            activity = activity,
            insetLeft = 0,
            insetTop = 0,
            viewportWidth = 400,
            viewportHeight = 100,
        )
        try {
            ShadowLooper.idleMainLooper()
            assertEquals(Rect(0, 0, 400, 100), applied.last().sourceRectHint)
            assertEquals(Rational(239, 100), applied.last().aspectRatio)
            assertTrue(applied.last().isSeamlessResizeEnabled)

            // Narrow vertical split-screen pane (< 1:2.39) clamps cleanly to 100:239.
            updateViewportLayoutParams(
                surfaceView = surfaceView,
                insetLeft = 0,
                insetTop = 0,
                viewportWidth = 100,
                viewportHeight = 400,
            )
            ShadowLooper.idleMainLooper()
            assertEquals(Rect(0, 0, 100, 400), applied.last().sourceRectHint)
            assertEquals(Rational(100, 239), applied.last().aspectRatio)
            assertTrue(applied.last().isSeamlessResizeEnabled)
        } finally {
            tracker.detach(surfaceView)
        }
    }

    @Test
    fun hiddenOrReleasedViewportOmitsSourceRectHintDisablesSeamlessResizeAndFallsBackTo16By9() {
        val (activity, applied) = launchMainActivityWithPipFeature()
        val (_, surfaceView, tracker) = attachWorldSurfaceInChromeInsetHost(
            activity = activity,
            insetLeft = 40,
            insetTop = 32,
            viewportWidth = 300,
            viewportHeight = 200,
        )
        ShadowLooper.idleMainLooper()
        assertEquals(Rect(40, 32, 340, 232), applied.last().sourceRectHint)
        assertEquals(Rational(3, 2), applied.last().aspectRatio)
        assertTrue(applied.last().isSeamlessResizeEnabled)

        // Hide primary surface (e.g. external display presentation or inactive tab).
        surfaceView.visibility = View.GONE
        tracker.sync(surfaceView)
        ShadowLooper.idleMainLooper()
        assertNull(applied.last().sourceRectHint)
        assertEquals(Rational(16, 9), applied.last().aspectRatio)
        assertFalse(applied.last().isSeamlessResizeEnabled)

        // Restore visibility -> bounds and seamless resize resume.
        surfaceView.visibility = View.VISIBLE
        surfaceView.requestLayout()
        ShadowLooper.idleMainLooper()
        assertEquals(Rect(40, 32, 340, 232), applied.last().sourceRectHint)
        assertEquals(Rational(3, 2), applied.last().aspectRatio)
        assertTrue(applied.last().isSeamlessResizeEnabled)

        // Release / detach clears bounds back to safe crossfade fallback.
        tracker.detach(surfaceView)
        ShadowLooper.idleMainLooper()
        assertNull(applied.last().sourceRectHint)
        assertEquals(Rational(16, 9), applied.last().aspectRatio)
        assertFalse(applied.last().isSeamlessResizeEnabled)
    }
}
