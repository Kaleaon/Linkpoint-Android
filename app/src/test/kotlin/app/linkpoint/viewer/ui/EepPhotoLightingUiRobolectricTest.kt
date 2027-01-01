package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Water
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral Robolectric Compose UI tests for photo and still-camera EEP lighting matching across
 * [PhototoolsDrawer], [EepEditorDialog], and [EepCameraLightingCaptureDialog].
 */
@RunWith(RobolectricTestRunner::class)
class EepPhotoLightingUiRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private fun fakePhotoPickerRegistryOwner(resultUriProvider: () -> Uri?): ActivityResultRegistryOwner {
        val registry = object : ActivityResultRegistry() {
            override fun <I : Any?, O : Any?> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                dispatchResult(requestCode, resultUriProvider())
            }
        }
        return object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
    }

    private fun writeSunsetTestPng(app: TestLinkpointApp): Uri {
        val bmp = createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until 32) {
                val color = when {
                    y < 11 -> Color.rgb(48, 36, 84)
                    y < 21 -> Color.rgb(245, 118, 38)
                    else -> Color.rgb(42, 26, 20)
                }
                for (x in 0 until 32) {
                    bmp.setPixel(x, y, color)
                }
            }
            val file = File(app.cacheDir, "eep_test_sunset_${System.nanoTime()}.png")
            FileOutputStream(file).use { out ->
                val _ = bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            return Uri.fromFile(file)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun customWater(): Water = Water(
        fogColor = doubleArrayOf(0.18, 0.37, 0.59),
        fogDensity = 5.25,
        fogMod = 0.65,
        fresnelOffset = 0.28,
        fresnelScale = 0.62,
        blurMultiplier = 0.09,
        normalScale = Env.DEFAULT_WATER.normalScale,
        scaleAbove = Env.DEFAULT_WATER.scaleAbove,
        scaleBelow = Env.DEFAULT_WATER.scaleBelow,
        wave1Direction = Env.DEFAULT_WATER.wave1Direction,
        wave2Direction = Env.DEFAULT_WATER.wave2Direction,
        normalMap = Env.DEFAULT_WATER.normalMap,
        transparentTexture = Env.DEFAULT_WATER.transparentTexture,
    )

    @Test
    fun phototoolsEnvironmentTabMatchesPhotoPreservesWaterAndOffersEepStudioHandoff() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        val initialWater = customWater()
        host.session.setFixedEnvironment(Env.DEFAULT_SKY, initialWater, null)

        val sunsetUri = writeSunsetTestPng(app)
        var openEepCalls = 0
        val registryOwner = fakePhotoPickerRegistryOwner { sunsetUri }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = null,
                        selectedFormat = SnapshotFormat.PNG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        capturing = false,
                        captureStatus = null,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onCapture2d = {},
                        onCapture360 = {},
                        onUploadSnapshotToSl = {},
                        onOpenEepEditor = { openEepCalls++ },
                        onCameraChanged = {},
                        onHideHud = {},
                        onClose = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
        val _ = composeRule.onNodeWithTag("phototools_match_photo")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.phototoolsSkyState.value.activePreset == "Matched"
        }

        val sample = host.session.environment.value.sample(0.0)
        assertTrue(
            "Matched sunset sky should have warm horizon (R > B)",
            sample.sky.blueHorizon[0] > sample.sky.blueHorizon[2] + 0.3,
        )
        assertEquals(
            "Matching a sky photo must leave current Water untouched",
            initialWater.fogDensity,
            sample.water.fogDensity,
            1e-3,
        )

        val _ = composeRule.onNodeWithTag("phototools_match_status").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_match_finetune_eep")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, openEepCalls)
    }

    @Test
    fun phototoolsEnvironmentTabHandlesCanceledAndUnreadablePhotoGracefully() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        host.auroraWeather.setPhototoolsSkyPreset("Region")

        var nextUri: Uri? = null
        val registryOwner = fakePhotoPickerRegistryOwner { nextUri }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = null,
                        selectedFormat = SnapshotFormat.PNG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        capturing = false,
                        captureStatus = null,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onCapture2d = {},
                        onCapture360 = {},
                        onUploadSnapshotToSl = {},
                        onOpenEepEditor = {},
                        onCameraChanged = {},
                        onHideHud = {},
                        onClose = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()

        // 1. Canceled picker -> clean no-op
        nextUri = null
        val _ = composeRule.onNodeWithTag("phototools_match_photo").performClick()
        composeRule.waitForIdle()
        assertEquals("Region", host.phototoolsSkyState.value.activePreset)

        // 2. Unreadable URI -> inline error shown
        nextUri = Uri.fromFile(File(app.cacheDir, "does_not_exist_${System.nanoTime()}.png"))
        val _ = composeRule.onNodeWithTag("phototools_match_photo").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("phototools_match_error").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        assertEquals("Region", host.phototoolsSkyState.value.activePreset)
    }

    @Test
    fun rlvaEnvironmentLockDisablesMatchersInPhototoolsAndEepEditor() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockSource = UUID.randomUUID()
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(lockSource, "Relay", "@setenv=n")

        try {
            var showEep by mutableStateOf(false)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (!showEep) {
                        PhototoolsDrawer(
                            host = host,
                            cameraRig = null,
                            selectedFormat = SnapshotFormat.PNG,
                            selectedResolution = SnapshotResolution.NATIVE,
                            capturing = false,
                            captureStatus = null,
                            onSelectFormat = {},
                            onSelectResolution = {},
                            onCapture2d = {},
                            onCapture360 = {},
                            onUploadSnapshotToSl = {},
                            onOpenEepEditor = {},
                            onCameraChanged = {},
                            onHideHud = {},
                            onClose = {},
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxWidth().height(560.dp)) {
                            EepEditorDialog(
                                host = host,
                                onDismiss = {},
                                embeddedInSheet = true,
                            )
                        }
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("phototools_tab_environment").performClick()
            val _ = composeRule.onNodeWithTag("phototools_match_photo").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_match_camera").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("phototools_rlva_env_locked").assertIsDisplayed()

            showEep = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("eep_match_photo").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("eep_match_camera").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("eep_rlva_env_locked").assertIsDisplayed()
        } finally {
            val _ = host.session.rlva.processCommand(lockSource, "Relay", "@clear")
            host.setRlvaEnabled(false)
        }
    }

    @Test
    fun eepEditorSkyTabMatchesPhotoUpdatesLivePreviewAndSupportsRevert() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRlvaEnabled(false)
        val _ = host.session.clearFixedEnvironment()

        val sunsetUri = writeSunsetTestPng(app)
        val registryOwner = fakePhotoPickerRegistryOwner { sunsetUri }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxWidth().height(560.dp)) {
                        EepEditorDialog(
                            host = host,
                            onDismiss = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("eep_match_photo")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("eep_editor_status").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        val matchedSample = host.session.environment.value.sample(0.0)
        assertTrue(
            "EEP Editor photo match must preview warm sunset horizon locally",
            matchedSample.sky.blueHorizon[0] > matchedSample.sky.blueHorizon[2] + 0.3,
        )

        val _ = composeRule.onNodeWithTag("eep_footer_overflow_button").performClick()
        val _ = composeRule.onNodeWithTag("eep_revert_local").performClick()
        composeRule.waitForIdle()
        assertEquals("Region", host.phototoolsSkyState.value.activePreset)
    }

    @Test
    fun eepCameraLightingCaptureDialogBindsCapturesRecoversAndUnbindsOnDismiss() {
        val fakeLifecycle = FakeLifecycleOwner().apply {
            registry.currentState = Lifecycle.State.RESUMED
        }
        val base = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0)
        val expectedMatched = base.copy(sunAzimuth = 250f, sunElevation = 14f, sunlightR = 1.25f)

        val bindCount = AtomicInteger(0)
        val unbindCount = AtomicInteger(0)
        var failNextBind = true
        var receivedDraft: EepDraftState? = null
        var showDialog by mutableStateOf(true)

        val fakeBinder: EepCameraSessionBinder = { _, _, _, _, _, onBound, onError ->
            val attempt = bindCount.incrementAndGet()
            if (failNextBind && attempt == 1) {
                failNextBind = false
                onError(IllegalStateException("Camera busy"))
            } else {
                onBound(
                    object : EepCameraCaptureHandle {
                        override fun captureLighting(
                            baseDraft: EepDraftState,
                            onSuccess: (EepDraftState) -> Unit,
                            onError: (Throwable) -> Unit,
                        ) {
                            onSuccess(expectedMatched)
                        }
                    },
                )
            }
            {
                val _ = unbindCount.incrementAndGet()
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycle) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showDialog) {
                        EepCameraLightingCaptureDialog(
                            baseDraft = base,
                            onMatched = { matched ->
                                receivedDraft = matched
                                showDialog = false
                            },
                            onDismiss = { showDialog = false },
                            cameraSessionBinder = fakeBinder,
                        )
                    }
                }
            }
        }

        // First bind fails -> inline error and Retry button shown
        val _ = composeRule.onNodeWithTag("eep_camera_match_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_camera_match_capture_btn").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("eep_camera_match_retry_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Second bind succeeds -> Sample Lighting enabled -> captures and dismisses
        val _ = composeRule.onNodeWithTag("eep_camera_match_capture_btn")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertNotNull(receivedDraft)
        assertEquals(expectedMatched, receivedDraft)
        assertEquals("Each bind must cleanly unbind on retry and dismiss", bindCount.get(), unbindCount.get())
    }
}
