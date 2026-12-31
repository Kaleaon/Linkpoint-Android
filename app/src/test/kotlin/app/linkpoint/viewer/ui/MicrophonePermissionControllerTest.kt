package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class MicrophonePermissionControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private class DeferredPermissionRegistry : ActivityResultRegistry() {
        var lastRequestCode: Int? = null
        var lastRequestedPermission: String? = null
        var launchCount: Int = 0

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launchCount++
            lastRequestCode = requestCode
            lastRequestedPermission = input as? String
        }
    }

    private class MutableRegistryOwner(
        initialRegistry: DeferredPermissionRegistry,
    ) : ActivityResultRegistryOwner {
        var currentRegistry: DeferredPermissionRegistry = initialRegistry
        override val activityResultRegistry: ActivityResultRegistry
            get() = currentRegistry
    }

    @Test
    fun `resolveRuntimePermissionAction always launches OS prompt when not granted and permanent denial is evaluated post-callback`() {
        assertEquals(RuntimePermissionAction.GRANTED, resolveRuntimePermissionAction(isGranted = true))
        assertEquals(RuntimePermissionAction.REQUEST_RUNTIME_PERMISSION, resolveRuntimePermissionAction(isGranted = false))

        assertFalse(isRuntimePermissionPermanentlyDenied(granted = true, shouldShowRationale = false))
        assertFalse(isRuntimePermissionPermanentlyDenied(granted = true, shouldShowRationale = true))
        assertFalse(isRuntimePermissionPermanentlyDenied(granted = false, shouldShowRationale = true))
        assertTrue(isRuntimePermissionPermanentlyDenied(granted = false, shouldShowRationale = false))
    }

    @Test
    fun `one-time expiry or revocation with alreadyRequested true and rationale false still launches OS prompt and succeeds on grant`() {
        var promptLaunches = 0
        var grantedCount = 0
        var deniedCount = 0
        var requester: MicrophonePermissionRequester? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                requester = rememberMicrophonePermissionRequester(
                    reason = MicrophonePermissionReason.VOICE,
                    hasRequestedPermission = { true },
                    markPermissionRequested = {},
                    checkPermission = { false },
                    shouldShowRationale = { false },
                    launchPermissionRequest = { onResult ->
                        promptLaunches++
                        onResult(true)
                    },
                    openSettings = { error("Should not open Settings when OS prompt is granted") },
                    onGranted = { grantedCount++ },
                    onDenied = { deniedCount++ },
                )
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        assertEquals(1, grantedCount)
        assertEquals(0, deniedCount)
        composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertDoesNotExist()
    }

    @Test
    fun `buildAppDetailsSettingsIntent and launchAppDetailsSettings target package with new task flag for non-activity context`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val intent = buildAppDetailsSettingsIntent(app.packageName)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals(Uri.fromParts("package", app.packageName, null), intent.data)

        assertTrue(launchAppDetailsSettings(app))
        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertEquals(Uri.fromParts("package", app.packageName, null), started.data)
        assertTrue((started.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun `first denial with rationale invokes onDenied without showing recovery dialog`() {
        var alreadyRequested = false
        var shouldShowRationale = false
        var promptLaunches = 0
        var grantedCount = 0
        var deniedCount = 0
        var requester: MicrophonePermissionRequester? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                requester = rememberMicrophonePermissionRequester(
                    reason = MicrophonePermissionReason.VOICE,
                    hasRequestedPermission = { alreadyRequested },
                    markPermissionRequested = { alreadyRequested = true },
                    checkPermission = { false },
                    shouldShowRationale = { shouldShowRationale },
                    launchPermissionRequest = { onResult ->
                        promptLaunches++
                        // After a single denial on Android 11+, shouldShowRationale becomes true.
                        shouldShowRationale = true
                        onResult(false)
                    },
                    openSettings = { true },
                    onGranted = { grantedCount++ },
                    onDenied = { deniedCount++ },
                )
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        assertTrue(alreadyRequested)
        assertEquals(1, promptLaunches)
        assertEquals(0, grantedCount)
        assertEquals(1, deniedCount)
        composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertDoesNotExist()
    }

    @Test
    fun `second denial without rationale displays voice recovery dialog and cancel preserves fallback`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var alreadyRequested = true
        var shouldShowRationale = true
        var promptLaunches = 0
        var grantedCount = 0
        var deniedCount = 0
        var requester: MicrophonePermissionRequester? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                requester = rememberMicrophonePermissionRequester(
                    reason = MicrophonePermissionReason.VOICE,
                    hasRequestedPermission = { alreadyRequested },
                    markPermissionRequested = { alreadyRequested = true },
                    checkPermission = { false },
                    shouldShowRationale = { shouldShowRationale },
                    launchPermissionRequest = { onResult ->
                        promptLaunches++
                        // Second denial permanently denies on Android 11+: rationale becomes false.
                        shouldShowRationale = false
                        onResult(false)
                    },
                    openSettings = { true },
                    onGranted = { grantedCount++ },
                    onDenied = { deniedCount++ },
                )
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        assertEquals(0, grantedCount)
        assertEquals(0, deniedCount)
        val _ = composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.mic_permission_recovery_voice_title)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mic_permission_open_settings_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("mic_permission_dismiss_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.waitForIdle()
        assertEquals(0, grantedCount)
        assertEquals(1, deniedCount)
        composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertDoesNotExist()
    }

    @Test
    fun `permanent denial for dictation opens settings and auto-resumes continuation on grant`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var hasMic = false
        var promptLaunches = 0
        var settingsOpened = 0
        var grantedCount = 0
        var deniedCount = 0
        var requester: MicrophonePermissionRequester? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberMicrophonePermissionRequester(
                        reason = MicrophonePermissionReason.DICTATION,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermission = { hasMic },
                        shouldShowRationale = { false },
                        launchPermissionRequest = { onResult ->
                            promptLaunches++
                            onResult(false)
                        },
                        openSettings = {
                            settingsOpened++
                            true
                        },
                        onGranted = { grantedCount++ },
                        onDenied = { deniedCount++ },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        val _ = composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.mic_permission_recovery_dictation_title)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mic_permission_open_settings_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, settingsOpened)
        assertEquals(0, grantedCount)
        assertEquals(0, deniedCount)
        composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertDoesNotExist()

        // Simulate switching to Android Settings, granting RECORD_AUDIO, and returning.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasMic = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        assertEquals(1, grantedCount)
        assertEquals(0, deniedCount)

        // Subsequent resume must not re-run the already-consumed continuation.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(1, grantedCount)
    }

    @Test
    fun `returning from settings without granting permission invokes onDenied and clears pending continuation`() {
        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var hasMic = false
        var grantedCount = 0
        var deniedCount = 0
        var requester: MicrophonePermissionRequester? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberMicrophonePermissionRequester(
                        reason = MicrophonePermissionReason.VOICE,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermission = { hasMic },
                        shouldShowRationale = { false },
                        launchPermissionRequest = { onResult -> onResult(false) },
                        openSettings = { true },
                        onGranted = { grantedCount++ },
                        onDenied = { deniedCount++ },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mic_permission_open_settings_button").performClick()
        composeRule.waitForIdle()

        // Return without granting RECORD_AUDIO: invokes onDenied so callers enter fallback.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(0, grantedCount)
        assertEquals(1, deniedCount)

        // Even if permission is granted later, the cleared continuation must not run.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasMic = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(0, grantedCount)
        assertEquals(1, deniedCount)
    }

    @Test
    fun `leaving composition detaches lifecycle observer so unmounted caller does not fire`() {
        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var mounted by mutableStateOf(true)
        var hasMic = false
        var grantedCount = 0
        var requester: MicrophonePermissionRequester? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (mounted) {
                        requester = rememberMicrophonePermissionRequester(
                            reason = MicrophonePermissionReason.VOICE,
                            hasRequestedPermission = { true },
                            markPermissionRequested = {},
                            checkPermission = { hasMic },
                            shouldShowRationale = { false },
                            launchPermissionRequest = { onResult -> onResult(false) },
                            openSettings = { true },
                            onGranted = { grantedCount++ },
                        )
                    }
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("mic_permission_open_settings_button").performClick()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            mounted = false
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasMic = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(0, grantedCount)
    }

    @Test
    fun `resolveRuntimePermissionAction and permanent denial decision hold for both CAMERA and RECORD_AUDIO`() {
        for (permission in listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) {
            assertEquals(
                "Action mismatch for permission=$permission isGranted=true",
                RuntimePermissionAction.GRANTED,
                resolveRuntimePermissionAction(isGranted = true),
            )
            assertEquals(
                "Action mismatch for permission=$permission isGranted=false",
                RuntimePermissionAction.REQUEST_RUNTIME_PERMISSION,
                resolveRuntimePermissionAction(isGranted = false),
            )
            assertFalse(
                "Granted callback for $permission must not be permanently denied",
                isRuntimePermissionPermanentlyDenied(granted = true, shouldShowRationale = false),
            )
            assertFalse(
                "Denial with rationale for $permission must not be permanently denied",
                isRuntimePermissionPermanentlyDenied(granted = false, shouldShowRationale = true),
            )
            assertTrue(
                "Denial without rationale for $permission must be permanently denied",
                isRuntimePermissionPermanentlyDenied(granted = false, shouldShowRationale = false),
            )
        }
    }

    @Test
    fun `permanent denial for sound upload shows sound-recording copy and auto-resumes on grant`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var hasMic = false
        var promptLaunches = 0
        var settingsOpened = 0
        var grantedCount = 0
        var requester: MicrophonePermissionRequester? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberMicrophonePermissionRequester(
                        reason = MicrophonePermissionReason.SOUND_UPLOAD,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermission = { hasMic },
                        shouldShowRationale = { false },
                        launchPermissionRequest = { onResult ->
                            promptLaunches++
                            onResult(false)
                        },
                        openSettings = {
                            settingsOpened++
                            true
                        },
                        onGranted = { grantedCount++ },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        val _ = composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.mic_permission_recovery_sound_upload_title)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mic_permission_open_settings_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, settingsOpened)
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasMic = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(1, grantedCount)
    }

    @Test
    fun `camera permanent denial opens settings and auto-resumes capture on grant`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var hasCamera = false
        var promptLaunches = 0
        var settingsOpened = 0
        var grantedCount = 0
        var deniedCount = 0
        var requester: CameraPermissionRequester? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberCameraPermissionRequester(
                        reason = CameraPermissionReason.TEXTURE_CAPTURE,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermission = { hasCamera },
                        shouldShowRationale = { false },
                        launchPermissionRequest = { onResult ->
                            promptLaunches++
                            onResult(false)
                        },
                        openSettings = {
                            settingsOpened++
                            true
                        },
                        onGranted = { grantedCount++ },
                        onDenied = { deniedCount++ },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.camera_permission_recovery_texture_title)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_permission_dismiss_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("camera_permission_open_settings_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, settingsOpened)
        assertEquals(0, grantedCount)
        assertEquals(0, deniedCount)

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasCamera = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(1, grantedCount)
        assertEquals(0, deniedCount)
    }

    @Test
    fun `camera passthrough handles first denial, permanent denial recovery, settings resume, and dismissal`() {
        assertCameraReasonRecoveryLifecycle(
            reason = CameraPermissionReason.CAMERA_PASSTHROUGH,
            expectedTitleRes = UiComponentsR.string.camera_permission_recovery_passthrough_title,
            expectedBodyRes = UiComponentsR.string.camera_permission_recovery_passthrough_body,
        )
    }

    @Test
    fun `live face puppeteering handles first denial, permanent denial recovery, settings resume, and dismissal`() {
        assertCameraReasonRecoveryLifecycle(
            reason = CameraPermissionReason.LIVE_FACE_PUPPETEERING,
            expectedTitleRes = UiComponentsR.string.camera_permission_recovery_live_face_title,
            expectedBodyRes = UiComponentsR.string.camera_permission_recovery_live_face_body,
        )
    }

    @Test
    fun `color eyedropper handles first denial, permanent denial recovery, settings resume, and dismissal`() {
        assertCameraReasonRecoveryLifecycle(
            reason = CameraPermissionReason.COLOR_EYEDROPPER,
            expectedTitleRes = UiComponentsR.string.camera_permission_recovery_color_eyedropper_title,
            expectedBodyRes = UiComponentsR.string.camera_permission_recovery_color_eyedropper_body,
        )
    }

    @Test
    fun `ar spatial inspector handles first denial, permanent denial recovery, settings resume, and dismissal`() {
        assertCameraReasonRecoveryLifecycle(
            reason = CameraPermissionReason.AR_SPATIAL_INSPECTOR,
            expectedTitleRes = UiComponentsR.string.camera_permission_recovery_ar_inspector_title,
            expectedBodyRes = UiComponentsR.string.camera_permission_recovery_ar_inspector_body,
        )
    }

    private fun assertCameraReasonRecoveryLifecycle(
        reason: CameraPermissionReason,
        expectedTitleRes: Int,
        expectedBodyRes: Int,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var hasCamera = false
        var hasRequested = false
        var shouldShowRationale = false
        var runtimeLaunchCount = 0
        var pendingRuntimeResult: ((Boolean) -> Unit)? = null
        var settingsOpened = 0
        var grantedCount = 0
        var deniedCount = 0
        var requester: CameraPermissionRequester? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberCameraPermissionRequester(
                        reason = reason,
                        hasRequestedPermission = { hasRequested },
                        markPermissionRequested = { hasRequested = true },
                        checkPermission = { hasCamera },
                        shouldShowRationale = { shouldShowRationale },
                        launchPermissionRequest = { onResult ->
                            runtimeLaunchCount++
                            pendingRuntimeResult = onResult
                        },
                        openSettings = {
                            settingsOpened++
                            true
                        },
                        onGranted = { grantedCount++ },
                        onDenied = { deniedCount++ },
                    )
                }
            }
        }

        // 1. First denial (rationale becomes true): invokes onDenied without recovery dialog.
        composeRule.runOnIdle {
            requester!!.request()
            shouldShowRationale = true
            pendingRuntimeResult!!.invoke(false)
        }
        composeRule.waitForIdle()

        assertTrue(hasRequested)
        assertEquals(1, runtimeLaunchCount)
        assertEquals(0, grantedCount)
        assertEquals(1, deniedCount)
        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()

        // 2. Permanent denial (OS callback returns denied with rationale false): launches prompt first, then shows recovery dialog.
        composeRule.runOnIdle {
            shouldShowRationale = false
            requester!!.request()
            pendingRuntimeResult!!.invoke(false)
        }
        composeRule.waitForIdle()

        assertEquals(2, runtimeLaunchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(expectedTitleRes)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(expectedBodyRes)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_permission_dismiss_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        assertEquals(0, settingsOpened)
        assertEquals(0, grantedCount)
        assertEquals(2, deniedCount)

        // 3. Re-request -> OS callback returns denied without rationale -> Open Settings -> return on ON_RESUME without granting: invokes onDenied and clears pending request.
        composeRule.runOnIdle {
            requester!!.request()
            pendingRuntimeResult!!.invoke(false)
        }
        composeRule.waitForIdle()

        assertEquals(3, runtimeLaunchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_open_settings_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, settingsOpened)
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(0, grantedCount)
        assertEquals(3, deniedCount)

        // 4. Re-request -> OS callback returns denied without rationale -> Open Settings -> grant CAMERA -> ON_RESUME auto-continues.
        composeRule.runOnIdle {
            requester!!.request()
            pendingRuntimeResult!!.invoke(false)
        }
        composeRule.waitForIdle()

        assertEquals(4, runtimeLaunchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_open_settings_button").performClick()
        composeRule.waitForIdle()

        assertEquals(2, settingsOpened)
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasCamera = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(1, grantedCount)
        assertEquals(3, deniedCount)
    }

    @Test
    fun `dismissRecovery closes recovery dialog and clears pending request`() {
        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var hasCamera = false
        var grantedCount = 0
        var deniedCount = 0
        var requester: CameraPermissionRequester? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberCameraPermissionRequester(
                        reason = CameraPermissionReason.COLOR_EYEDROPPER,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermission = { hasCamera },
                        shouldShowRationale = { false },
                        launchPermissionRequest = { onResult -> onResult(false) },
                        openSettings = { true },
                        onGranted = { grantedCount++ },
                        onDenied = { deniedCount++ },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()

        composeRule.runOnIdle {
            requester!!.dismissRecovery()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        assertEquals(0, grantedCount)
        assertEquals(0, deniedCount)

        // Later permission grant on ON_RESUME must not invoke the cleared pending continuation.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasCamera = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        assertEquals(0, grantedCount)
        assertEquals(0, deniedCount)
    }

    @Test
    fun `ON_RESUME grant while recovery dialog is visible closes dialog and invokes onGranted once`() {
        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED

        var hasCamera = false
        var grantedCount = 0
        var deniedCount = 0
        var requester: CameraPermissionRequester? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycleOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberCameraPermissionRequester(
                        reason = CameraPermissionReason.COLOR_EYEDROPPER,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermission = { hasCamera },
                        shouldShowRationale = { false },
                        launchPermissionRequest = { onResult -> onResult(false) },
                        openSettings = { true },
                        onGranted = { grantedCount++ },
                        onDenied = { deniedCount++ },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()

        // Resuming while still denied keeps the recovery dialog visible.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        assertEquals(0, grantedCount)
        assertEquals(0, deniedCount)

        // Granting permission before ON_RESUME closes the recovery dialog and resumes once.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasCamera = true
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        assertEquals(1, grantedCount)
        assertEquals(0, deniedCount)

        // Subsequent resume must not re-invoke onGranted.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(1, grantedCount)
    }

    @Test
    fun `ActivityResultContracts RECORD_AUDIO grant survives Activity recreation and dispatches saved action key once`() {
        val restorationTester = StateRestorationTester(composeRule)
        val initialRegistry = DeferredPermissionRegistry()
        val registryOwner = MutableRegistryOwner(initialRegistry)
        var lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.RESUMED
        }

        val grantedKeys = mutableListOf<String>()
        val deniedKeys = mutableListOf<String>()
        var requester: MicrophonePermissionRequester? = null

        restorationTester.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides lifecycleOwner,
                LocalActivityResultRegistryOwner provides registryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberMicrophonePermissionRequester(
                        reason = MicrophonePermissionReason.VOICE,
                        hasRequestedPermission = { false },
                        markPermissionRequested = {},
                        checkPermissionOverride = { false },
                        shouldShowRationaleOverride = { false },
                        openSettingsOverride = { true },
                        onGranted = { key -> grantedKeys.add(key) },
                        onDenied = { key -> deniedKeys.add(key) },
                    )
                }
            }
        }

        // Launch real ActivityResultContracts.RequestPermission(RECORD_AUDIO) with a custom action key.
        composeRule.runOnIdle {
            requester!!.request("rejoin_with_microphone")
        }
        composeRule.waitForIdle()

        assertEquals(1, initialRegistry.launchCount)
        assertEquals(Manifest.permission.RECORD_AUDIO, initialRegistry.lastRequestedPermission)
        val requestCode = requireNotNull(initialRegistry.lastRequestCode)

        // Emulate Activity recreation while GrantPermissionsActivity is still open:
        // save/restore ActivityResultRegistry state and recreate composition with a fresh lifecycle owner.
        val savedRegistryState = Bundle()
        initialRegistry.onSaveInstanceState(savedRegistryState)
        val restoredRegistry = DeferredPermissionRegistry().apply {
            onRestoreInstanceState(savedRegistryState)
        }
        registryOwner.currentRegistry = restoredRegistry
        lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.STARTED
        }

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertTrue(grantedKeys.isEmpty())
        assertTrue(deniedKeys.isEmpty())

        // OS delivers grant to the recreated ActivityResultRegistry.
        composeRule.runOnIdle {
            val _ = restoredRegistry.dispatchResult(requestCode, true)
        }
        composeRule.waitForIdle()

        assertEquals(listOf("rejoin_with_microphone"), grantedKeys)
        assertTrue(deniedKeys.isEmpty())

        // Resuming the recreated Activity after result delivery must not fire again.
        composeRule.runOnIdle {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(listOf("rejoin_with_microphone"), grantedKeys)
    }

    @Test
    fun `ActivityResultContracts CAMERA grant survives Activity recreation with multi-action key`() {
        val restorationTester = StateRestorationTester(composeRule)
        val initialRegistry = DeferredPermissionRegistry()
        val registryOwner = MutableRegistryOwner(initialRegistry)
        var lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.RESUMED
        }

        val grantedKeys = mutableListOf<String>()
        val deniedKeys = mutableListOf<String>()
        var requester: CameraPermissionRequester? = null

        restorationTester.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides lifecycleOwner,
                LocalActivityResultRegistryOwner provides registryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberCameraPermissionRequesterWithOverrides(
                        reason = CameraPermissionReason.TEXTURE_CAPTURE,
                        hasRequestedPermission = { false },
                        markPermissionRequested = {},
                        checkPermissionOverride = { false },
                        shouldShowRationaleOverride = { false },
                        openSettingsOverride = { true },
                        onGranted = { key -> grantedKeys.add(key) },
                        onDenied = { key -> deniedKeys.add(key) },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request("scan_pbr_material")
        }
        composeRule.waitForIdle()

        assertEquals(1, initialRegistry.launchCount)
        assertEquals(Manifest.permission.CAMERA, initialRegistry.lastRequestedPermission)
        val requestCode = requireNotNull(initialRegistry.lastRequestCode)

        val savedRegistryState = Bundle()
        initialRegistry.onSaveInstanceState(savedRegistryState)
        val restoredRegistry = DeferredPermissionRegistry().apply {
            onRestoreInstanceState(savedRegistryState)
        }
        registryOwner.currentRegistry = restoredRegistry
        lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.STARTED
        }

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            val _ = restoredRegistry.dispatchResult(requestCode, true)
        }
        composeRule.waitForIdle()

        assertEquals(listOf("scan_pbr_material"), grantedKeys)
        assertTrue(deniedKeys.isEmpty())
    }

    @Test
    fun `recovery dialog survives Activity recreation with matching copy and cancel invokes re-bound onDenied`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val restorationTester = StateRestorationTester(composeRule)
        val initialRegistry = DeferredPermissionRegistry()
        val registryOwner = MutableRegistryOwner(initialRegistry)
        var lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.RESUMED
        }

        val grantedKeys = mutableListOf<String>()
        val deniedKeys = mutableListOf<String>()
        var requester: CameraPermissionRequester? = null

        restorationTester.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides lifecycleOwner,
                LocalActivityResultRegistryOwner provides registryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberCameraPermissionRequesterWithOverrides(
                        reason = CameraPermissionReason.POSE_CAPTURE,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermissionOverride = { false },
                        shouldShowRationaleOverride = { false },
                        openSettingsOverride = { true },
                        onGranted = { key -> grantedKeys.add(key) },
                        onDenied = { key -> deniedKeys.add(key) },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request()
        }
        composeRule.waitForIdle()
        val requestCode = requireNotNull(initialRegistry.lastRequestCode)

        // Permanent denial opens the recovery dialog.
        composeRule.runOnIdle {
            val _ = initialRegistry.dispatchResult(requestCode, false)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.camera_permission_recovery_pose_title)).assertIsDisplayed()

        // Rotate / recreate Activity while the recovery dialog is visible.
        lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.RESUMED
        }
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.camera_permission_recovery_pose_title)).assertIsDisplayed()
        assertTrue(grantedKeys.isEmpty())
        assertTrue(deniedKeys.isEmpty())

        // Tapping Cancel invokes the re-bound onDenied fallback once and clears saved state.
        val _ = composeRule.onNodeWithTag("camera_permission_dismiss_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        assertTrue(grantedKeys.isEmpty())
        assertEquals(listOf(RuntimePermissionRequester.DEFAULT_ACTION_KEY), deniedKeys)
    }

    @Test
    fun `returning from App Settings after Activity recreation runs onGranted when granted`() {
        assertSettingsReturnAfterRecreation(grantedInSettings = true)
    }

    @Test
    fun `returning from App Settings after Activity recreation runs onDenied when still off`() {
        assertSettingsReturnAfterRecreation(grantedInSettings = false)
    }

    private fun assertSettingsReturnAfterRecreation(grantedInSettings: Boolean) {
        val restorationTester = StateRestorationTester(composeRule)
        val initialRegistry = DeferredPermissionRegistry()
        val registryOwner = MutableRegistryOwner(initialRegistry)
        var lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.RESUMED
        }

        var hasMic = false
        var settingsOpened = 0
        val grantedKeys = mutableListOf<String>()
        val deniedKeys = mutableListOf<String>()
        var requester: MicrophonePermissionRequester? = null

        restorationTester.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides lifecycleOwner,
                LocalActivityResultRegistryOwner provides registryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberMicrophonePermissionRequester(
                        reason = MicrophonePermissionReason.DICTATION,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermissionOverride = { hasMic },
                        shouldShowRationaleOverride = { false },
                        openSettingsOverride = {
                            settingsOpened++
                            true
                        },
                        onGranted = { key -> grantedKeys.add(key) },
                        onDenied = { key -> deniedKeys.add(key) },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request("dictate")
        }
        composeRule.waitForIdle()
        val requestCode = requireNotNull(initialRegistry.lastRequestCode)

        composeRule.runOnIdle {
            val _ = initialRegistry.dispatchResult(requestCode, false)
        }
        composeRule.waitForIdle()

        // Tap Open Settings and pause while user is in ACTION_APPLICATION_DETAILS_SETTINGS.
        val _ = composeRule.onNodeWithTag("mic_permission_open_settings_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, settingsOpened)

        composeRule.runOnIdle {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }

        // Emulate Activity recreation while in Settings (restored at STARTED before ON_RESUME).
        hasMic = grantedInSettings
        lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.STARTED
        }
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertTrue(grantedKeys.isEmpty())
        assertTrue(deniedKeys.isEmpty())

        // User navigates back from Settings -> ON_RESUME triggers pending action once.
        composeRule.runOnIdle {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        if (grantedInSettings) {
            assertEquals(listOf("dictate"), grantedKeys)
            assertTrue(deniedKeys.isEmpty())
        } else {
            assertTrue(grantedKeys.isEmpty())
            assertEquals(listOf("dictate"), deniedKeys)
        }

        // Subsequent ON_PAUSE -> ON_RESUME must not re-fire.
        composeRule.runOnIdle {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            hasMic = true
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        if (grantedInSettings) {
            assertEquals(listOf("dictate"), grantedKeys)
            assertTrue(deniedKeys.isEmpty())
        } else {
            assertTrue(grantedKeys.isEmpty())
            assertEquals(listOf("dictate"), deniedKeys)
        }
    }

    @Test
    fun `dismissRecovery clears saved action key across Activity recreation so later ON_RESUME does not fire`() {
        val restorationTester = StateRestorationTester(composeRule)
        val initialRegistry = DeferredPermissionRegistry()
        val registryOwner = MutableRegistryOwner(initialRegistry)
        var lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.RESUMED
        }

        var hasCamera = false
        val grantedKeys = mutableListOf<String>()
        val deniedKeys = mutableListOf<String>()
        var requester: CameraPermissionRequester? = null

        restorationTester.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides lifecycleOwner,
                LocalActivityResultRegistryOwner provides registryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    requester = rememberCameraPermissionRequesterWithOverrides(
                        reason = CameraPermissionReason.COLOR_EYEDROPPER,
                        hasRequestedPermission = { true },
                        markPermissionRequested = {},
                        checkPermissionOverride = { hasCamera },
                        shouldShowRationaleOverride = { false },
                        openSettingsOverride = { true },
                        onGranted = { key -> grantedKeys.add(key) },
                        onDenied = { key -> deniedKeys.add(key) },
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request("eyedropper")
        }
        composeRule.waitForIdle()
        val requestCode = requireNotNull(initialRegistry.lastRequestCode)

        composeRule.runOnIdle {
            val _ = initialRegistry.dispatchResult(requestCode, false)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()

        // Explicitly dismiss recovery and recreate Activity; later permission grant on ON_RESUME must not fire.
        composeRule.runOnIdle {
            requester!!.dismissRecovery()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()

        hasCamera = true
        lifecycleOwner = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.STARTED
        }
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            lifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        assertTrue(grantedKeys.isEmpty())
        assertTrue(deniedKeys.isEmpty())
    }
}
