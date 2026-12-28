package app.linkpoint.viewer.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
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
                )
            }
        }

        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
                )
            }
        }

        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
                )
            }
        }

        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        assertEquals(0, grantedCount)
        assertEquals(0, deniedCount)
        val _ = composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.mic_permission_recovery_voice_title)).assertIsDisplayed()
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
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        val _ = composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.mic_permission_recovery_dictation_title)).assertIsDisplayed()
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
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
    fun `leaving composition clears pending continuation`() {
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
                        )
                    }
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request(onGranted = { grantedCount++ })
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
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request(onGranted = { grantedCount++ })
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        val _ = composeRule.onNodeWithTag("mic_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.mic_permission_recovery_sound_upload_title)).assertIsDisplayed()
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
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
        }
        composeRule.waitForIdle()

        assertEquals(1, promptLaunches)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.camera_permission_recovery_texture_title)).assertIsDisplayed()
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
            expectedTitleRes = R.string.camera_permission_recovery_passthrough_title,
            expectedBodyRes = R.string.camera_permission_recovery_passthrough_body,
        )
    }

    @Test
    fun `live face puppeteering handles first denial, permanent denial recovery, settings resume, and dismissal`() {
        assertCameraReasonRecoveryLifecycle(
            reason = CameraPermissionReason.LIVE_FACE_PUPPETEERING,
            expectedTitleRes = R.string.camera_permission_recovery_live_face_title,
            expectedBodyRes = R.string.camera_permission_recovery_live_face_body,
        )
    }

    @Test
    fun `color eyedropper handles first denial, permanent denial recovery, settings resume, and dismissal`() {
        assertCameraReasonRecoveryLifecycle(
            reason = CameraPermissionReason.COLOR_EYEDROPPER,
            expectedTitleRes = R.string.camera_permission_recovery_color_eyedropper_title,
            expectedBodyRes = R.string.camera_permission_recovery_color_eyedropper_body,
        )
    }

    @Test
    fun `ar spatial inspector handles first denial, permanent denial recovery, settings resume, and dismissal`() {
        assertCameraReasonRecoveryLifecycle(
            reason = CameraPermissionReason.AR_SPATIAL_INSPECTOR,
            expectedTitleRes = R.string.camera_permission_recovery_ar_inspector_title,
            expectedBodyRes = R.string.camera_permission_recovery_ar_inspector_body,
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
                    )
                }
            }
        }

        // 1. First denial (rationale becomes true): invokes onDenied without recovery dialog.
        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
                    )
                }
            }
        }

        composeRule.runOnIdle {
            requester!!.request(
                onGranted = { grantedCount++ },
                onDenied = { deniedCount++ },
            )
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
}
