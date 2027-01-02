package app.linkpoint.viewer.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@RunWith(RobolectricTestRunner::class)
class BuildStudioColorEyedropperComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }

    private fun denyingPermissionRegistryOwner(
        onLaunchCount: () -> Unit = {},
    ): ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                onLaunchCount()
                dispatchResult(requestCode, false)
            }
        }
    }

    @After
    fun tearDown() {
        BuildStudioRecentSwatchSession.clear()
    }

    @Test
    fun pbrColorCardAppliesTargetAwareConversionFromRecentSwatch() {
        val midGray = SampledSrgbColor.fromRgb8(128, 128, 128)
        var capturedLinear: FloatArray? = null
        var capturedDisplay: FloatArray? = null
        val sampler = BuildStudioColorSamplerState(
            recentSwatches = listOf(midGray),
            canSampleViewport = true,
            onRequestViewportSample = { _, _ -> },
            onRequestCameraSample = { _, _ -> },
            onRecordRecentSwatch = {},
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    PbrColorCard(
                        title = "Base Color",
                        r = 1f,
                        g = 1f,
                        b = 1f,
                        enabled = true,
                        onRChange = {},
                        onGChange = {},
                        onBChange = {},
                        onCommit = {},
                        testTagPrefix = "test_pbr",
                        colorTarget = ColorSamplingTarget.LINEAR_PBR,
                        colorSampler = sampler,
                        onApplySampledColor = { capturedLinear = it },
                    )
                    PbrColorCard(
                        title = "Tint Color",
                        r = 1f,
                        g = 1f,
                        b = 1f,
                        enabled = true,
                        onRChange = {},
                        onGChange = {},
                        onBChange = {},
                        onCommit = {},
                        testTagPrefix = "test_legacy",
                        colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
                        colorSampler = sampler,
                        onApplySampledColor = { capturedDisplay = it },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("test_pbr_viewport_eyedropper").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("test_pbr_camera_eyedropper").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("test_pbr_recent_swatch_0").assertHeightIsAtLeast(48.dp).performClick()
        val _ = composeRule.onNodeWithTag("test_legacy_recent_swatch_0").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val linear = assertNotNullAndReturn(capturedLinear)
        val display = assertNotNullAndReturn(capturedDisplay)
        val expectedSrgb = 128f / 255f
        val expectedLinear = DynamicSH.srgbToLinear(expectedSrgb.toDouble()).toFloat()

        assertEquals(expectedLinear, linear[0], 1e-4f)
        assertEquals(expectedSrgb, display[0], 1e-4f)
    }

    @Test
    fun buildStudioRendersUpgradedColorCardForLegacyTintAndPointLight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val obj = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            light = LightParams(
                colorR = 0.8f,
                colorG = 0.4f,
                colorB = 0.2f,
                intensity = 1f,
                radius = 10f,
                falloff = 0.75f,
                cutoff = 0.01f,
            ),
        )
        BuildStudioRecentSwatchSession.record(SampledSrgbColor.fromRgb8(64, 128, 192))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = obj,
                    initialTab = BuildStudioTab.TEXTURE,
                    onClose = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_legacy_tint_color").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithTag("build_legacy_tint_color_viewport_eyedropper").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithTag("build_legacy_tint_color_camera_eyedropper").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithTag("build_legacy_tint_color_recent_swatch_0").performScrollTo().assertExists()

        // Switch to Features tab and verify Point Light card also exposes eyedroppers + shared recent swatch
        val _ = composeRule.onNodeWithTag("build_tab_features").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.FEATURES_POINT_LIGHT))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_light_color").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithTag("features_light_color_viewport_eyedropper").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithTag("features_light_color_camera_eyedropper").performScrollTo().assertExists()
        val _ = composeRule.onNodeWithTag("features_light_color_recent_swatch_0").performScrollTo().assertExists()
    }

    @Test
    fun viewportLoupeDialogSamplesCenterColorAndRecyclesBitmapOnDismiss() {
        val bmp = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(32, 160, 224))
        }
        var picked: SampledSrgbColor? = null
        var showDialog by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    ViewportColorLoupeDialog(
                        snapshotBitmap = bmp,
                        onColorSelected = {
                            picked = it
                            showDialog = false
                        },
                        onDismiss = { showDialog = false },
                        recycleOnDispose = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("viewport_loupe_hex_readout").assertTextContains("#20A0E0")
        val _ = composeRule.onNodeWithTag("viewport_loupe_apply_btn").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        assertNotNull(picked)
        assertEquals("#20A0E0", picked?.toHexString())
        assertTrue(bmp.isRecycled)
    }

    @Test
    fun cameraEyedropperBindsUpdatesLiveSwatchFreezesPaletteAndUnbindsOnDismiss() {
        var onSampleRef: ((CameraColorFrameSample) -> Unit)? = null
        var unboundCount = 0
        var torchStates = mutableListOf<Boolean>()
        var selectedColor: SampledSrgbColor? = null
        var showDialog by mutableStateOf(true)

        val fakeBinder: CameraColorSessionBinder =
            { _, _, _, _, _, _, onSample, onBound, _ ->
                onSampleRef = onSample
                onBound(
                    object : CameraColorSessionHandle {
                        override val hasTorch: Boolean = true
                        override fun setTorchEnabled(enabled: Boolean) {
                            torchStates.add(enabled)
                        }
                    },
                )
                val unbind: () -> Unit = { unboundCount++ }
                unbind
            }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    CameraColorEyedropperDialog(
                        hasCameraHardware = true,
                        cameraPermissionGranted = true,
                        cameraPermissionDenied = false,
                        onRequestCameraPermission = {},
                        onColorSelected = {
                            selectedColor = it
                            showDialog = false
                        },
                        onDismiss = { showDialog = false },
                        cameraSessionBinder = fakeBinder,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val liveSample = CameraColorFrameSample(
            centerColor = SampledSrgbColor.fromRgb8(200, 80, 40),
            gridArgbSamples = intArrayOf(
                Color.rgb(200, 80, 40),
                Color.rgb(200, 80, 40),
                Color.rgb(40, 180, 90),
                Color.rgb(40, 180, 90),
            ),
        )
        composeRule.runOnIdle {
            onSampleRef?.invoke(liveSample)
        }
        composeRule.waitForIdle()

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val stateOn = app.getString(R.string.a11y_state_on)
        val stateOff = app.getString(R.string.a11y_state_off)
        val lensBack = app.getString(BuildStudioR.string.upload_camera_lens_back)
        val lensFront = app.getString(BuildStudioR.string.upload_camera_lens_front)

        val _ = composeRule.onNodeWithTag("camera_eyedropper_hex_readout").assertTextContains("#C85028")

        // Verify initial toggleable & active-lens state semantics (WCAG 2.2 SC 4.1.2)
        val freezeInitialConfig = composeRule.onNodeWithTag("camera_eyedropper_freeze_btn")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, stateOff))
            .fetchSemanticsNode()
            .config
        assertNull(freezeInitialConfig.getOrNull(SemanticsProperties.Selected))

        val torchInitialConfig = composeRule.onNodeWithTag("camera_eyedropper_torch_btn")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, stateOff))
            .fetchSemanticsNode()
            .config
        assertNull(torchInitialConfig.getOrNull(SemanticsProperties.Selected))

        val _ = composeRule.onNodeWithTag("camera_eyedropper_switch_camera")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, lensBack))

        val _ = composeRule.onNodeWithTag("camera_eyedropper_torch_btn").performClick()
        assertTrue(torchStates.contains(true))
        val _ = composeRule.onNodeWithTag("camera_eyedropper_torch_btn")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, stateOn))

        // Switching to front camera updates lens stateDescription, hides torch, and resets torch to false
        val _ = composeRule.onNodeWithTag("camera_eyedropper_switch_camera").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_switch_camera")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, lensFront))
        composeRule.onNodeWithTag("camera_eyedropper_torch_btn").assertDoesNotExist()
        assertEquals(false, torchStates.lastOrNull())

        // Switch back to rear camera and confirm torch returns in Off state
        val _ = composeRule.onNodeWithTag("camera_eyedropper_switch_camera").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_switch_camera")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, lensBack))
        val _ = composeRule.onNodeWithTag("camera_eyedropper_torch_btn")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, stateOff))

        // Freeze frame and wait for dominant palette chips to appear
        val _ = composeRule.onNodeWithTag("camera_eyedropper_freeze_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("camera_eyedropper_palette_chip_0").assertExists()
                true
            }.getOrDefault(false)
        }

        val _ = composeRule.onNodeWithTag("camera_eyedropper_freeze_btn")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, stateOn))

        // Verify palette heading semantics (WCAG 2.2 SC 1.3.1)
        val _ = composeRule.onNodeWithTag("camera_eyedropper_palette_title")
            .performScrollTo()
            .assert(isHeading())

        // Verify palette swatch chip exposes visible hex label, merged contentDescription, Role.Button, and 48dp target (WCAG 2.2 SC 1.4.1)
        val chip0Node = composeRule.onNodeWithTag("camera_eyedropper_palette_chip_0")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .fetchSemanticsNode()
        val chip0Hex = chip0Node.config.getOrNull(SemanticsProperties.Text)
            ?.joinToString("") { it.text }
            .orEmpty()
        assertTrue("Expected visible hex label on palette chip, got '$chip0Hex'", chip0Hex.matches(Regex("#[0-9A-F]{6}")))
        val expectedChip0Desc = app.getString(BuildStudioR.string.world_build_studio_eyedropper_swatch_cd, chip0Hex)
        val _ = composeRule.onNodeWithTag("camera_eyedropper_palette_chip_0")
            .assertContentDescriptionEquals(expectedChip0Desc)
            .performClick()
        composeRule.waitForIdle()

        assertNotNull(selectedColor)
        assertTrue(unboundCount >= 1)
    }

    @Test
    fun cameraEyedropperPaletteChipsKeepVisibleHexLabelsAndTouchTargetsAt200PercentFontScale() {
        var onSampleRef: ((CameraColorFrameSample) -> Unit)? = null
        val fakeBinder: CameraColorSessionBinder =
            { _, _, _, _, _, _, onSample, onBound, _ ->
                onSampleRef = onSample
                onBound(
                    object : CameraColorSessionHandle {
                        override val hasTorch: Boolean = false
                        override fun setTorchEnabled(enabled: Boolean) {}
                    },
                )
                val unbind: () -> Unit = {}
                unbind
            }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CameraColorEyedropperDialog(
                        hasCameraHardware = true,
                        cameraPermissionGranted = true,
                        cameraPermissionDenied = false,
                        onRequestCameraPermission = {},
                        onColorSelected = {},
                        onDismiss = {},
                        cameraSessionBinder = fakeBinder,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.runOnIdle {
            onSampleRef?.invoke(
                CameraColorFrameSample(
                    centerColor = SampledSrgbColor.fromRgb8(200, 80, 40),
                    gridArgbSamples = intArrayOf(
                        Color.rgb(200, 80, 40),
                        Color.rgb(40, 180, 90),
                        Color.rgb(32, 96, 224),
                    ),
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_eyedropper_freeze_btn").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("camera_eyedropper_palette_chip_0").assertExists()
                true
            }.getOrDefault(false)
        }

        val _ = composeRule.onNodeWithTag("camera_eyedropper_palette_title")
            .performScrollTo()
            .assert(isHeading())
        for (index in 0..2) {
            val chip = composeRule.onNodeWithTag("camera_eyedropper_palette_chip_$index")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
            val hexText = chip.fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.Text)
                ?.joinToString("") { it.text }
                .orEmpty()
            assertTrue("Expected visible hex label on chip $index, got '$hexText'", hexText.matches(Regex("#[0-9A-F]{6}")))
        }
    }

    @Test
    fun cameraEyedropperFallbackRuntimeErrorExposesAssertiveLiveRegion() {
        val fakeBinder: CameraColorSessionBinder =
            { _, _, _, _, _, _, _, _, onError ->
                onError(IllegalStateException("Camera hardware busy"))
                val unbind: () -> Unit = {}
                unbind
            }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CameraColorEyedropperDialog(
                    hasCameraHardware = true,
                    cameraPermissionGranted = true,
                    cameraPermissionDenied = false,
                    onRequestCameraPermission = {},
                    onColorSelected = {},
                    onDismiss = {},
                    cameraSessionBinder = fakeBinder,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_message")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }

    @Test
    fun cameraEyedropperPermissionDeniedShowsGracefulViewportFallback() {
        var viewportFallbackClicked = false
        var permissionRequested = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CameraColorEyedropperDialog(
                    hasCameraHardware = true,
                    cameraPermissionGranted = false,
                    cameraPermissionDenied = true,
                    onRequestCameraPermission = { permissionRequested = true },
                    onColorSelected = {},
                    onDismiss = {},
                    onFallbackToViewport = { viewportFallbackClicked = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_card").assertExists()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_message")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("camera_eyedropper_grant_permission_btn")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_viewport_btn")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertTrue(permissionRequested)
        assertTrue(viewportFallbackClicked)
    }

    @Test
    fun cameraEyedropperPermanentDenialShowsOpenSettingsCtaAndPreservesViewportFallback() {
        var openSettingsClicked = false
        var viewportFallbackClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CameraColorEyedropperDialog(
                    hasCameraHardware = true,
                    cameraPermissionGranted = false,
                    cameraPermissionDenied = true,
                    onRequestCameraPermission = { error("Should invoke Open Settings instead of runtime prompt") },
                    onColorSelected = {},
                    onDismiss = {},
                    onFallbackToViewport = { viewportFallbackClicked = true },
                    isCameraPermissionPermanentlyDenied = true,
                    onOpenAppSettings = { openSettingsClicked = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_message")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        composeRule.onNodeWithTag("camera_eyedropper_grant_permission_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_open_settings_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_viewport_btn")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertTrue(openSettingsClicked)
        assertTrue(viewportFallbackClicked)
    }

    @Test
    fun buildStudioColorSamplerPermanentDenialOpensSettingsAndRefreshesOnResume() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        host.markCameraPermissionRequested()

        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        var launchCount = 0
        val fakeRegistryOwner = denyingPermissionRegistryOwner { launchCount++ }
        var sampler: BuildStudioColorSamplerState? = null
        val noOpBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, _, _ -> {} }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides fakeLifecycleOwner,
                LocalActivityResultRegistryOwner provides fakeRegistryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    sampler = rememberBuildStudioColorSamplerState(
                        onCaptureViewportBitmap = null,
                        onStatus = { _, _ -> },
                        cameraSessionBinder = noOpBinder,
                        host = host,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            sampler!!.onRequestCameraSample(ColorSamplingTarget.DISPLAY_SRGB) {}
        }
        composeRule.waitForIdle()

        // OS prompt launches first even when host already recorded a prior request; denial without rationale opens recovery dialog.
        assertEquals(1, launchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.camera_permission_recovery_color_eyedropper_title))
            .assertIsDisplayed()

        // Dismissing recovery dialog exposes the Open Settings CTA inside the fallback card.
        val _ = composeRule.onNodeWithTag("camera_permission_dismiss_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_open_settings_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertEquals(Uri.fromParts("package", app.packageName, null), started.data)

        // Granting CAMERA in Android Settings and returning refreshes state on ON_RESUME.
        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_eyedropper_fallback_card").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_viewfinder").assertIsDisplayed()
    }

    @Test
    fun buildStudioColorSamplerStandaloneWithoutHostRecoversAfterDenialOnResume() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)

        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        var launchCount = 0
        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    launchCount++
                    dispatchResult(requestCode, false)
                }
            }
        }
        var sampler: BuildStudioColorSamplerState? = null
        val noOpBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, _, _ -> {} }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides fakeLifecycleOwner,
                LocalActivityResultRegistryOwner provides fakeRegistryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    sampler = rememberBuildStudioColorSamplerState(
                        onCaptureViewportBitmap = null,
                        onStatus = { _, _ -> },
                        cameraSessionBinder = noOpBinder,
                        host = null,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            sampler!!.onRequestCameraSample(ColorSamplingTarget.DISPLAY_SRGB) {}
        }
        composeRule.waitForIdle()

        assertEquals(1, launchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_permission_open_settings_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_eyedropper_viewfinder").assertIsDisplayed()
    }

    @Test
    fun buildStudioColorSamplerPermanentDenialShowsOnlyRecoveryDialogUntilDismissed() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        host.markCameraPermissionRequested()

        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        var launchCount = 0
        val fakeRegistryOwner = denyingPermissionRegistryOwner { launchCount++ }
        var sampler: BuildStudioColorSamplerState? = null
        val noOpBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, _, _ -> {} }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides fakeLifecycleOwner,
                LocalActivityResultRegistryOwner provides fakeRegistryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    sampler = rememberBuildStudioColorSamplerState(
                        onCaptureViewportBitmap = null,
                        onStatus = { _, _ -> },
                        cameraSessionBinder = noOpBinder,
                        host = host,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            sampler!!.onRequestCameraSample(ColorSamplingTarget.DISPLAY_SRGB) {}
        }
        composeRule.waitForIdle()

        assertEquals(1, launchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_color_eyedropper_dialog").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("camera_permission_dismiss_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("camera_color_eyedropper_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_card").assertIsDisplayed()
    }

    @Test
    fun buildStudioColorSamplerRecoveryDialogClosesAndOpensViewfinderOnceOnResumeGrant() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        host.markCameraPermissionRequested()

        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        val fakeRegistryOwner = denyingPermissionRegistryOwner()
        var sampler: BuildStudioColorSamplerState? = null
        var bindCount = 0
        val countingBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, _, _ ->
            bindCount++
            {}
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides fakeLifecycleOwner,
                LocalActivityResultRegistryOwner provides fakeRegistryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    sampler = rememberBuildStudioColorSamplerState(
                        onCaptureViewportBitmap = null,
                        onStatus = { _, _ -> },
                        cameraSessionBinder = countingBinder,
                        host = host,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            sampler!!.onRequestCameraSample(ColorSamplingTarget.DISPLAY_SRGB) {}
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("camera_color_eyedropper_dialog").assertDoesNotExist()

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            shadowOf(app).grantPermissions(Manifest.permission.CAMERA)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("camera_color_eyedropper_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_viewfinder").assertIsDisplayed()
        assertEquals(1, bindCount)

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()
        assertEquals(1, bindCount)
    }

    @Test
    fun buildStudioColorSamplerRecoverySettingsReturnWithoutGrantActivatesFallbackCard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        host.markCameraPermissionRequested()

        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        val fakeRegistryOwner = denyingPermissionRegistryOwner()
        var sampler: BuildStudioColorSamplerState? = null
        val noOpBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, _, _ -> {} }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides fakeLifecycleOwner,
                LocalActivityResultRegistryOwner provides fakeRegistryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    sampler = rememberBuildStudioColorSamplerState(
                        onCaptureViewportBitmap = null,
                        onStatus = { _, _ -> },
                        cameraSessionBinder = noOpBinder,
                        host = host,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            sampler!!.onRequestCameraSample(ColorSamplingTarget.DISPLAY_SRGB) {}
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("camera_permission_open_settings_button").performClick()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            fakeLifecycleOwner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("camera_color_eyedropper_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_open_settings_btn").assertIsDisplayed()
    }

    @Test
    fun outfitCameraColorMatcherShowsGrantPermissionInitiallyAfterPriorRequestAndSwitchesToSettingsAfterDenial() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, true)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        host.markCameraPermissionRequested()

        val fakeLifecycleOwner = FakeLifecycleOwner()
        fakeLifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        var launchCount = 0
        val fakeRegistryOwner = denyingPermissionRegistryOwner { launchCount++ }
        val noOpBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, _, _ -> {} }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLifecycleOwner provides fakeLifecycleOwner,
                LocalActivityResultRegistryOwner provides fakeRegistryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitCameraColorMatcherHost(
                        host = host,
                        visible = true,
                        selectedColorArgb = null,
                        onColorSelected = {},
                        onDismiss = {},
                        hasCameraHardwareOverride = true,
                        cameraSessionBinder = noOpBinder,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Even though host.markCameraPermissionRequested() was previously set (e.g. after one-time expiry),
        // initial composition renders Grant Permission instead of jumping straight to Open Settings.
        val _ = composeRule.onNodeWithTag("camera_eyedropper_grant_permission_btn")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, launchCount)
        val _ = composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_permission_dismiss_button").performClick()
        composeRule.waitForIdle()

        // After the in-session permanent denial callback, the fallback card exposes Open Settings.
        composeRule.onNodeWithTag("camera_eyedropper_grant_permission_btn").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_open_settings_btn").assertIsDisplayed()
    }

    @Test
    fun buildStudioColorSamplerNoHardwareOpensEyedropperImmediatelyWithoutRecoveryDialog() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_CAMERA_ANY, false)
        shadowOf(app).denyPermissions(Manifest.permission.CAMERA)
        host.markCameraPermissionRequested()

        var sampler: BuildStudioColorSamplerState? = null
        val noOpBinder: CameraColorSessionBinder = { _, _, _, _, _, _, _, _, _ -> {} }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                sampler = rememberBuildStudioColorSamplerState(
                    onCaptureViewportBitmap = null,
                    onStatus = { _, _ -> },
                    cameraSessionBinder = noOpBinder,
                    host = host,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            sampler!!.onRequestCameraSample(ColorSamplingTarget.DISPLAY_SRGB) {}
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("camera_permission_recovery_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("camera_color_eyedropper_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("camera_eyedropper_fallback_card").assertIsDisplayed()
    }

    @Test
    fun viewportLoupeCanvasRegistersCapSafeSystemGestureExclusionAndClearsOnDismiss() {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(64, 128, 192))
        }
        var showDialog by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDialog) {
                    ViewportColorLoupeDialog(
                        snapshotBitmap = bmp,
                        onColorSelected = { showDialog = false },
                        onDismiss = { showDialog = false },
                        recycleOnDispose = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        val canvasNode = composeRule.onNodeWithTag("viewport_loupe_canvas")
        val _ = canvasNode.assertIsDisplayed()
        val canvasBounds = canvasNode.getUnclippedBoundsInRoot()

        val dialogDecorView = requireNotNull(ShadowDialog.getLatestDialog()?.window?.decorView) {
            "Expected active ViewportColorLoupeDialog window"
        }
        val activeRects = collectSystemGestureExclusionRects(dialogDecorView)
        assertEquals("Expected one systemGestureExclusion rect for viewport_loupe_canvas", 1, activeRects.size)
        val activeRect = activeRects.single()
        val canvasHeightPx = (canvasBounds.bottom.value - canvasBounds.top.value) * density
        val expectedHeightPx = min(canvasHeightPx, 200f * density)
        val expectedCenterYPx = ((canvasBounds.top.value + canvasBounds.bottom.value) * 0.5f) * density
        val actualCenterYPx = (activeRect.top + activeRect.bottom) * 0.5f
        assertTrue(
            "Viewport loupe exclusion height (${activeRect.height() / density}dp) must stay within 200dp cap",
            activeRect.height() / density <= 200.5f,
        )
        assertTrue(
            "Viewport loupe exclusion height (${activeRect.height()}) should match capped height ($expectedHeightPx)",
            abs(activeRect.height() - expectedHeightPx) <= 2f,
        )
        assertTrue(
            "Viewport loupe exclusion rect must stay vertically centered (actual=$actualCenterYPx, expected=$expectedCenterYPx)",
            abs(actualCenterYPx - expectedCenterYPx) <= 2f,
        )

        composeRule.runOnUiThread { showDialog = false }
        composeRule.waitForIdle()
        val rectsAfterDismiss = collectSystemGestureExclusionRects(dialogDecorView)
        assertTrue(
            "Dismissed viewport loupe dialog must clear systemGestureExclusion rects, found $rectsAfterDismiss",
            rectsAfterDismiss.isEmpty(),
        )
    }

    private fun collectSystemGestureExclusionRects(root: View): List<android.graphics.Rect> {
        val rects = mutableListOf<android.graphics.Rect>()
        fun visit(view: View) {
            val _ = rects.addAll(view.systemGestureExclusionRects)
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    visit(view.getChildAt(i))
                }
            }
        }
        visit(root)
        return rects
    }

    private fun <T> assertNotNullAndReturn(value: T?): T {
        assertNotNull(value)
        return requireNotNull(value)
    }
}
