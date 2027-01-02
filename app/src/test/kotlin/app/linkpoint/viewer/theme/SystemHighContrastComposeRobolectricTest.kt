package app.linkpoint.viewer.theme

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ui.CrtScanlineOverlay
import app.linkpoint.viewer.ui.FloaterCaptionButton
import app.linkpoint.viewer.ui.LiveDesignPreviewCard
import app.linkpoint.viewer.ui.MinimapRadarContrastColors
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.rememberMinimapRadarContrastColors
import app.linkpoint.viewer.ui.resolveMinimapRadarContrastColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
class SystemHighContrastComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeAlphas(root: LayoutInfo): List<Float> {
        val alphas = mutableListOf<Float>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            current.getModifierInfo().forEach { info ->
                val mod = info.modifier
                val alphaField = mod.javaClass.declaredFields.firstOrNull {
                    it.name == "alpha" && (it.type == Float::class.javaPrimitiveType || it.type == Float::class.java)
                }
                if (alphaField != null) {
                    alphaField.isAccessible = true
                    val value = (alphaField.get(mod) as? Float)
                    if (value != null && value < 1f) {
                        alphas.add(value)
                    }
                }
            }
            val getChildren = current.javaClass.methods.firstOrNull {
                (it.name == "getChildren" || it.name.startsWith("getChildren$")) && it.parameterCount == 0
            }
            val children = (getChildren?.invoke(current) as? List<*>)?.filterIsInstance<LayoutInfo>().orEmpty()
            queue.addAll(children)
        }
        return alphas
    }

    @Test
    fun linkpointThemePropagatesHighContrastAndDisablesGlassAndBlur() {
        var highContrastOverride by mutableStateOf<Boolean?>(null)
        val effectsAllowingGlass = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            appBatterySaver = false,
            hardwareTier = DeviceHardwareTier.STANDARD,
            motionProfile = MotionProfile.STANDARD,
        )

        var observedHighContrast = true
        var observedCrt = false
        var observedGlass = false
        var observedBlur = false
        var observedLook: ResolvedLook? = null
        var observedExtra: LinkpointColors? = null
        var observedTokens: ThemedControlStateTokens? = null

        val aeroPalette = Palettes.byKey("aero")
        val liquidGlassLayout = LayoutPacks.byKey("liquid_glass")
        val expectedStandardExtra = buildLinkpointExtraColors(aeroPalette, liquidGlassLayout, highContrast = false)
        val expectedHighContrastExtra = buildLinkpointExtraColors(aeroPalette, liquidGlassLayout, highContrast = true)

        composeRule.setContent {
            LinkpointTheme(
                palette = aeroPalette,
                layout = liquidGlassLayout,
                crtEffectsEnabled = true,
                glassEffectsEnabled = true,
                uiEffectsState = effectsAllowingGlass,
                highContrastOverride = highContrastOverride,
            ) {
                observedHighContrast = LocalHighContrastEnabled.current
                observedCrt = LocalCrtEffectsEnabled.current
                observedGlass = LocalGlassEffectsEnabled.current
                observedBlur = LocalBackdropBlurEnabled.current
                observedLook = LocalLinkpointLook.current
                observedExtra = LocalLinkpoint.current
                observedTokens = rememberThemedControlStateTokens()
            }
        }

        composeRule.waitForIdle()
        assertFalse("Default high contrast must be false when system contrast is standard", observedHighContrast)
        assertTrue("CRT effects must stay enabled when high contrast is off", observedCrt)
        assertTrue("Glass effects must stay enabled when high contrast is off", observedGlass)
        assertTrue("Backdrop blur must stay enabled when high contrast is off", observedBlur)
        val initialExtra = requireNotNull(observedExtra)
        assertEquals("LocalLinkpoint.mutedOnSurface must match standard when high contrast is off", expectedStandardExtra.mutedOnSurface, initialExtra.mutedOnSurface)
        assertEquals("LocalLinkpoint.trackOutline must match standard when high contrast is off", expectedStandardExtra.trackOutline, initialExtra.trackOutline)
        assertEquals("LocalLinkpoint.ok must match standard when high contrast is off", expectedStandardExtra.ok, initialExtra.ok)
        assertEquals(ThemedControlStateTokens.DISABLED_ALPHA, observedTokens?.disabledAlpha ?: 0f, 0.0001f)

        highContrastOverride = true
        composeRule.waitForIdle()
        assertTrue("LocalHighContrastEnabled must reflect highContrastOverride=true", observedHighContrast)
        assertFalse("CRT effects must be disabled when high contrast is active", observedCrt)
        assertFalse("Glass effects must be disabled when high contrast is active", observedGlass)
        assertFalse("Backdrop blur must be disabled when high contrast is active", observedBlur)
        val hcExtra = requireNotNull(observedExtra)
        assertEquals("LocalLinkpoint.mutedOnSurface must recompose to high contrast", expectedHighContrastExtra.mutedOnSurface, hcExtra.mutedOnSurface)
        assertEquals("LocalLinkpoint.mutedTabOnBackground must recompose to high contrast", expectedHighContrastExtra.mutedTabOnBackground, hcExtra.mutedTabOnBackground)
        assertEquals("LocalLinkpoint.trackOutline must recompose to high contrast", expectedHighContrastExtra.trackOutline, hcExtra.trackOutline)
        assertEquals("LocalLinkpoint.ok must recompose to high contrast", expectedHighContrastExtra.ok, hcExtra.ok)
        assertEquals("LocalLinkpoint.warn must recompose to high contrast", expectedHighContrastExtra.warn, hcExtra.warn)
        assertEquals("LocalLinkpoint.info must recompose to high contrast", expectedHighContrastExtra.info, hcExtra.info)
        val hcLook = requireNotNull(observedLook)
        assertEquals(1.0f, hcLook.cardSurface.alpha, 0.0001f)
        assertEquals(1.0f, hcLook.panelSurface.alpha, 0.0001f)
        assertEquals(1.0f, hcLook.hudOverlaySurfaceAlpha, 0.0001f)
        assertTrue(hcLook.controlBorderWidth >= 2.dp)
        assertFalse(hcLook.paletteBlurEnabled)
        val hcTokens = requireNotNull(observedTokens)
        assertTrue(hcTokens.disabledAlpha > ThemedControlStateTokens.DISABLED_ALPHA)
        assertTrue(hcTokens.disabledAlpha < 1.0f)

        highContrastOverride = false
        composeRule.waitForIdle()
        assertFalse("LocalHighContrastEnabled must recompose back to false", observedHighContrast)
        assertTrue("CRT effects must re-enable when high contrast turns off", observedCrt)
        assertTrue("Glass effects must re-enable when high contrast turns off", observedGlass)
        assertTrue("Backdrop blur must re-enable when high contrast turns off", observedBlur)
        val restoredExtra = requireNotNull(observedExtra)
        assertEquals("LocalLinkpoint.mutedOnSurface must restore standard when high contrast turns off", expectedStandardExtra.mutedOnSurface, restoredExtra.mutedOnSurface)
        assertEquals("LocalLinkpoint.trackOutline must restore standard when high contrast turns off", expectedStandardExtra.trackOutline, restoredExtra.trackOutline)
        assertEquals("LocalLinkpoint.ok must restore standard when high contrast turns off", expectedStandardExtra.ok, restoredExtra.ok)
        assertEquals(ThemedControlStateTokens.DISABLED_ALPHA, observedTokens.disabledAlpha, 0.0001f)
    }

    @Test
    fun minimapRadarUsesReactiveEffectiveContrastEvenWhenPaletteIsUnchanged() {
        var highContrastOverride by mutableStateOf<Boolean?>(false)
        val palette = Palettes.byKey("aero")
        val layout = LayoutPacks.DEFAULT
        val scheme = buildLinkpointColorScheme(palette, layout).copy(
            primary = Color(0xFF909090),
            tertiary = Color(0xFF909090),
            surfaceContainerLow = Color.White,
        )
        val extra = buildLinkpointExtraColors(palette, layout, scheme = scheme)
        val mapPalette = extra.mapCartographicPalette()
        val ordinary = resolveMinimapRadarContrastColors(scheme, extra, mapPalette, highContrast = false)
        val high = resolveMinimapRadarContrastColors(scheme, extra, mapPalette, highContrast = true)
        assertTrue("Fixture must require stronger foreground contrast", ordinary.fovConeOutlineColor != high.fovConeOutlineColor)
        var observed: MinimapRadarContrastColors? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout, highContrastOverride = highContrastOverride) {
                // Keep all color arguments constant to verify the contrast setting itself invalidates the cache.
                observed = rememberMinimapRadarContrastColors(scheme, extra, mapPalette)
            }
        }

        composeRule.waitForIdle()
        assertEquals(ordinary, observed)
        highContrastOverride = true
        composeRule.waitForIdle()
        assertEquals(high, observed)
        highContrastOverride = false
        composeRule.waitForIdle()
        assertEquals(ordinary, observed)
    }

    @Test
    fun disabledFloaterCaptionButtonTabAndEditorialSliderUseHighContrastDisabledAlpha() {
        var highContrastOverride by mutableStateOf(true)
        var observedThumbStyle: SliderThumbStyle? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = highContrastOverride,
            ) {
                val look = LocalLinkpointLook.current
                observedThumbStyle = look.controlProfile.sliderThumbStyle
                val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                Column {
                    FloaterCaptionButton(
                        chrome = chrome,
                        icon = LinkpointIcons.Action.Close,
                        contentDescription = "Close",
                        onClick = {},
                        enabled = false,
                        chromeTestTag = "hc_disabled_caption_button",
                    )
                    ThemedTab(
                        selected = false,
                        onClick = {},
                        enabled = false,
                        text = { Text("Disabled Tab") },
                        modifier = Modifier.testTag("hc_disabled_tab"),
                    )
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                        enabled = false,
                        modifier = Modifier.testTag("hc_disabled_slider"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(SliderThumbStyle.EDITORIAL_MARKER, observedThumbStyle)

        val hcAlpha = ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
        val captionAlphas = collectSubtreeAlphas(
            composeRule.onNodeWithTag("hc_disabled_caption_button", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Disabled FloaterCaptionButton must use $hcAlpha alpha in high contrast, got $captionAlphas", captionAlphas.any { kotlin.math.abs(it - hcAlpha) < 0.001f })

        val tabAlphas = collectSubtreeAlphas(
            composeRule.onNodeWithTag("hc_disabled_tab", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Disabled ThemedTab must use $hcAlpha alpha in high contrast, got $tabAlphas", tabAlphas.any { kotlin.math.abs(it - hcAlpha) < 0.001f })

        val sliderAlphas = collectSubtreeAlphas(
            composeRule.onNodeWithTag("hc_disabled_slider", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Disabled SkinSlider thumb and track must use $hcAlpha alpha in high contrast, got $sliderAlphas",
            sliderAlphas.count { kotlin.math.abs(it - hcAlpha) < 0.001f } >= 2,
        )

        highContrastOverride = false
        composeRule.waitForIdle()

        val stdAlpha = ThemedControlStateTokens.DISABLED_ALPHA
        val stdCaptionAlphas = collectSubtreeAlphas(
            composeRule.onNodeWithTag("hc_disabled_caption_button", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Disabled FloaterCaptionButton must use $stdAlpha alpha in standard mode, got $stdCaptionAlphas", stdCaptionAlphas.any { kotlin.math.abs(it - stdAlpha) < 0.001f })

        val stdTabAlphas = collectSubtreeAlphas(
            composeRule.onNodeWithTag("hc_disabled_tab", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue("Disabled ThemedTab must use $stdAlpha alpha in standard mode, got $stdTabAlphas", stdTabAlphas.any { kotlin.math.abs(it - stdAlpha) < 0.001f })

        val stdSliderAlphas = collectSubtreeAlphas(
            composeRule.onNodeWithTag("hc_disabled_slider", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Disabled SkinSlider thumb and track must use $stdAlpha alpha in standard mode, got $stdSliderAlphas",
            stdSliderAlphas.count { kotlin.math.abs(it - stdAlpha) < 0.001f } >= 2,
        )
    }

    @Test
    fun linkpointThemeGatesCrtEffectsOnUiEffectsStateSuspensionAndHighContrast() {
        var highContrastOverride by mutableStateOf(false)
        var uiEffectsState by mutableStateOf(
            UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
                appBatterySaver = false,
                reducedMotion = false,
                hardwareTier = DeviceHardwareTier.STANDARD,
                motionProfile = MotionProfile.STANDARD,
            ),
        )
        var observedCrt = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy"),
                layout = LayoutPacks.byKey("pipboy"),
                crtEffectsEnabled = true,
                uiEffectsState = uiEffectsState,
                highContrastOverride = highContrastOverride,
            ) {
                observedCrt = LocalCrtEffectsEnabled.current
            }
        }

        composeRule.waitForIdle()
        assertTrue("CRT effects must be enabled when uiEffectsState permits CRT and high contrast is off", observedCrt)

        uiEffectsState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            appBatterySaver = true,
            reducedMotion = false,
            hardwareTier = DeviceHardwareTier.STANDARD,
            motionProfile = MotionProfile.STANDARD,
        )
        composeRule.waitForIdle()
        assertFalse("CRT effects must be disabled when battery saver suspends uiEffectsState", observedCrt)

        uiEffectsState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            appBatterySaver = false,
            reducedMotion = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            motionProfile = MotionProfile.STANDARD,
        )
        composeRule.waitForIdle()
        assertFalse("CRT effects must be disabled when reduced motion disables CRT in uiEffectsState", observedCrt)

        uiEffectsState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            appBatterySaver = false,
            reducedMotion = false,
            hardwareTier = DeviceHardwareTier.STANDARD,
            motionProfile = MotionProfile.STANDARD,
        )
        composeRule.waitForIdle()
        assertTrue("CRT effects must restore once uiEffectsState suspension clears", observedCrt)

        highContrastOverride = true
        composeRule.waitForIdle()
        assertFalse("CRT effects must be disabled when high contrast is active even if uiEffectsState permits CRT", observedCrt)

        highContrastOverride = false
        composeRule.waitForIdle()
        assertTrue("CRT effects must restore once high contrast clears", observedCrt)
    }

    @Test
    fun highContrastSuppressesCrtScanlineOverlayFromTheme() {
        var highContrastOverride by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy"),
                layout = LayoutPacks.byKey("pipboy"),
                crtEffectsEnabled = true,
                highContrastOverride = highContrastOverride,
            ) {
                Box(modifier = Modifier.size(120.dp)) {
                    CrtScanlineOverlay()
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()

        highContrastOverride = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()

        highContrastOverride = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()
    }

    @Test
    fun highContrastSuppressesCrtOverlayAndOnBadgeInLiveDesignPreviewCard() {
        var highContrastOverride by mutableStateOf(false)
        val pipBoyLayout = LayoutPacks.byKey("pipboy")
        val pipBoyPalette = Palettes.byKey("pipboy")

        composeRule.setContent {
            LinkpointTheme(
                palette = pipBoyPalette,
                layout = pipBoyLayout,
                crtEffectsEnabled = true,
                highContrastOverride = highContrastOverride,
            ) {
                LiveDesignPreviewCard(
                    activeLayout = pipBoyLayout,
                    activePalette = pipBoyPalette,
                    crtEffectsEnabled = true,
                    glassEffectsEnabled = false,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_pipboy_telemetry_rule").assertExists()
        val _ = composeRule.onNodeWithText("CRT ON").assertExists()

        highContrastOverride = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_pipboy_telemetry_rule").assertExists()
        composeRule.onNodeWithText("CRT ON").assertDoesNotExist()
        composeRule.onNodeWithText("CRT OFF").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("CRT PAUSED").assertExists()

        highContrastOverride = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_pipboy_telemetry_rule").assertExists()
        val _ = composeRule.onNodeWithText("CRT ON").assertExists()
    }

    @Test
    fun osReducedMotionSuppressesLocalCrtEffectsAndOverlayFromTheme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val resolver = app.contentResolver
        val scaleUri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val previousScale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        try {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            var observedCrt = false

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy"),
                    layout = LayoutPacks.byKey("pipboy"),
                    crtEffectsEnabled = true,
                ) {
                    observedCrt = LocalCrtEffectsEnabled.current
                    Box(modifier = Modifier.size(120.dp)) {
                        CrtScanlineOverlay()
                    }
                }
            }

            composeRule.waitForIdle()
            assertTrue("CRT effects must be enabled when OS animator scale is normal", observedCrt)
            val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()

            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            assertFalse("OS reduced motion (ANIMATOR_DURATION_SCALE == 0f) must suppress LocalCrtEffectsEnabled", observedCrt)
            composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()

            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            assertTrue("CRT effects must restore when OS animator scale returns to normal", observedCrt)
            val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()
        } finally {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, previousScale)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun osReducedMotionSuppressesCrtOverlayAndOnBadgeInLiveDesignPreviewCard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val resolver = app.contentResolver
        val scaleUri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val previousScale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val pipBoyLayout = LayoutPacks.byKey("pipboy")
        val pipBoyPalette = Palettes.byKey("pipboy")
        try {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)

            composeRule.setContent {
                LinkpointTheme(
                    palette = pipBoyPalette,
                    layout = pipBoyLayout,
                    crtEffectsEnabled = true,
                ) {
                    LiveDesignPreviewCard(
                        activeLayout = pipBoyLayout,
                        activePalette = pipBoyPalette,
                        crtEffectsEnabled = true,
                        glassEffectsEnabled = false,
                    )
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()
            val _ = composeRule.onNodeWithText("CRT ON").assertExists()

            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
            composeRule.onNodeWithText("CRT ON").assertDoesNotExist()
            composeRule.onNodeWithText("CRT OFF").assertDoesNotExist()
            val _ = composeRule.onNodeWithText("CRT PAUSED").assertExists()

            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()
            val _ = composeRule.onNodeWithText("CRT ON").assertExists()
        } finally {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, previousScale)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun linkpointThemeProvidesTypedLocalCrtStatusAcrossAllPolicies() {
        var crtPref by mutableStateOf(true)
        var highContrastOverride by mutableStateOf(false)
        var uiEffectsState by mutableStateOf(
            UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
            ),
        )
        var observedStatus = CrtStatus.OFF
        var observedEnabled = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy"),
                layout = LayoutPacks.byKey("pipboy"),
                crtEffectsEnabled = crtPref,
                uiEffectsState = uiEffectsState,
                highContrastOverride = highContrastOverride,
            ) {
                observedStatus = LocalCrtStatus.current
                observedEnabled = LocalCrtEffectsEnabled.current
            }
        }

        composeRule.waitForIdle()
        assertEquals(CrtStatus.ON, observedStatus)
        assertTrue(observedEnabled)

        uiEffectsState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            appBatterySaver = true,
        )
        composeRule.waitForIdle()
        assertEquals(CrtStatus.PAUSED_POWER, observedStatus)
        assertFalse(observedEnabled)

        uiEffectsState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            reducedMotion = true,
        )
        composeRule.waitForIdle()
        assertEquals(CrtStatus.PAUSED_A11Y, observedStatus)
        assertFalse(observedEnabled)

        uiEffectsState = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
        )
        highContrastOverride = true
        composeRule.waitForIdle()
        assertEquals(CrtStatus.PAUSED_A11Y, observedStatus)
        assertFalse(observedEnabled)

        crtPref = false
        uiEffectsState = UiEffectsPolicy.resolve(
            crtPreference = false,
            glassPreference = true,
        )
        composeRule.waitForIdle()
        assertEquals(CrtStatus.OFF, observedStatus)
        assertFalse(observedEnabled)
    }
}
