package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.BackdropBlurController
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.LocalBackdropBlurEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.UiEffectsPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose tests verifying that [LinkpointTheme] propagates palette
 * blur/overlay tokens into [LocalLinkpointLook], gates [LocalBackdropBlurEnabled] via
 * [UiEffectsPolicy], and coordinates [LiquidGlassBackdropBlurHost] with [ThemedDialog].
 */
@RunWith(RobolectricTestRunner::class)
class LiquidGlassBackdropBlurComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun linkpointThemePropagatesPaletteEffectsAndGatingToCompositionLocals() {
        var capturedLook: ResolvedLook? = null
        var capturedBlurAllowed: Boolean? = null
        var uiEffectsState by mutableStateOf(
            UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
                hardwareTier = DeviceHardwareTier.STANDARD,
                thermalThrottling = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("liquid_glass"),
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = uiEffectsState.glassEffectsEnabled,
                uiEffectsState = uiEffectsState,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedBlurAllowed = LocalBackdropBlurEnabled.current
                Text("Liquid Glass", modifier = Modifier.testTag("glass_probe"))
            }
        }

        composeRule.waitForIdle()
        val look = capturedLook
        assertNotNull(look)
        assertTrue(look!!.paletteBlurEnabled)
        assertEquals(18.0f, look.paletteBlurRadius, 0.001f)
        assertTrue(look.paletteOverlayEnabled)
        assertEquals(Color(0xFFFFFFFF), look.paletteOverlayColor)
        assertEquals(0.24f, look.paletteOverlayOpacity, 0.001f)
        assertEquals(true, capturedBlurAllowed)

        // Constrained hardware tier disables backdrop blur even when glassEffectsEnabled is true
        composeRule.runOnIdle {
            uiEffectsState = UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
                hardwareTier = DeviceHardwareTier.CONSTRAINED,
                thermalThrottling = false,
            )
        }
        composeRule.waitForIdle()
        assertEquals(false, capturedBlurAllowed)

        // Thermal throttling disables backdrop blur
        composeRule.runOnIdle {
            uiEffectsState = UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
                hardwareTier = DeviceHardwareTier.STANDARD,
                thermalThrottling = true,
            )
        }
        composeRule.waitForIdle()
        assertEquals(false, capturedBlurAllowed)
    }

    @Test
    fun themedDialogActivatesAndReleasesBackdropBlurControllerAroundHost() {
        var showDialog by mutableStateOf(false)
        var capturedController: BackdropBlurController? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("liquid_glass_dark"),
                layout = LayoutPacks.LIQUID_GLASS,
            ) {
                capturedController = LocalBackdropBlurController.current
                Box(Modifier.fillMaxSize()) {
                    LiquidGlassBackdropBlurHost(modifier = Modifier.fillMaxSize()) {
                        Text("2D Underlying Content", modifier = Modifier.testTag("underlying_2d_content"))
                    }
                    if (showDialog) {
                        ThemedDialog(
                            title = "Liquid Glass Modal",
                            onDismissRequest = { showDialog = false },
                            playTransitionSound = false,
                        ) {
                            Text("Dialog Body", modifier = Modifier.testTag("dialog_body"))
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val controller = capturedController
        assertNotNull(controller)
        assertFalse("Backdrop blur should be inactive before modal opens", controller!!.hasActiveOverlay)
        val _ = composeRule.onNodeWithTag("underlying_2d_content").assertIsDisplayed()

        composeRule.runOnIdle { showDialog = true }
        composeRule.waitForIdle()
        assertTrue("Backdrop blur should activate while ThemedDialog is open", controller.hasActiveOverlay)
        val _ = composeRule.onNodeWithTag("dialog_body").assertIsDisplayed()

        composeRule.runOnIdle { showDialog = false }
        composeRule.waitForIdle()
        assertFalse("Backdrop blur should deactivate after ThemedDialog dismisses", controller.hasActiveOverlay)
    }

    @Test
    fun backdropBlurHostActivatesFrostedFallbackForMaterialYouAndGatesConstrainedOrThermal() {
        var showDialog by mutableStateOf(true)
        var capturedLook: ResolvedLook? = null
        var capturedBlurAllowed: Boolean? = null
        var capturedController: BackdropBlurController? = null
        var uiEffectsState by mutableStateOf(
            UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
                hardwareTier = DeviceHardwareTier.STANDARD,
                thermalThrottling = false,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.MATERIAL_YOU,
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = uiEffectsState.glassEffectsEnabled,
                uiEffectsState = uiEffectsState,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedBlurAllowed = LocalBackdropBlurEnabled.current
                capturedController = LocalBackdropBlurController.current
                Box(Modifier.fillMaxSize()) {
                    LiquidGlassBackdropBlurHost(modifier = Modifier.fillMaxSize()) {
                        Text("Material You Content", modifier = Modifier.testTag("material_you_content"))
                    }
                    if (showDialog) {
                        ThemedDialog(
                            title = "Material You Modal",
                            onDismissRequest = { showDialog = false },
                            playTransitionSound = false,
                        ) {
                            Text("Modal Body", modifier = Modifier.testTag("material_you_modal_body"))
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val look = capturedLook!!
        val controller = capturedController!!
        assertFalse("Material You omits raw palette BlurEffect", look.paletteBlurEnabled)
        assertEquals(0f, look.paletteBlurRadius, 0.001f)
        assertEquals(
            LookResolver.DEFAULT_FROSTED_BACKDROP_BLUR_RADIUS_DP,
            look.backdropBlurRadiusDp,
            0.001f,
        )
        assertTrue(controller.hasActiveOverlay)
        assertEquals(true, capturedBlurAllowed)
        assertTrue(
            resolveBackdropBlurRadiusPx(
                active = controller.hasActiveOverlay,
                sdkInt = UiEffectsPolicy.MIN_BACKDROP_BLUR_API,
                surfaceTreatment = look.surfaceTreatment,
                glassEffectsEnabled = uiEffectsState.glassEffectsEnabled,
                backdropBlurAllowed = capturedBlurAllowed!!,
                blurRadiusDp = look.backdropBlurRadiusDp,
                density = 2.0f,
            ) > 0f,
        )
        val _ = composeRule.onNodeWithTag("material_you_modal_body").assertIsDisplayed()

        // Constrained hardware tier gates backdrop blur off
        composeRule.runOnIdle {
            uiEffectsState = UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
                hardwareTier = DeviceHardwareTier.CONSTRAINED,
                thermalThrottling = false,
            )
        }
        composeRule.waitForIdle()
        assertEquals(false, capturedBlurAllowed)
        assertEquals(
            0f,
            resolveBackdropBlurRadiusPx(
                active = controller.hasActiveOverlay,
                sdkInt = UiEffectsPolicy.MIN_BACKDROP_BLUR_API,
                surfaceTreatment = look.surfaceTreatment,
                glassEffectsEnabled = uiEffectsState.glassEffectsEnabled,
                backdropBlurAllowed = capturedBlurAllowed,
                blurRadiusDp = look.backdropBlurRadiusDp,
                density = 2.0f,
            ),
            0.001f,
        )

        // Thermal throttling gates backdrop blur off
        composeRule.runOnIdle {
            uiEffectsState = UiEffectsPolicy.resolve(
                crtPreference = true,
                glassPreference = true,
                hardwareTier = DeviceHardwareTier.STANDARD,
                thermalThrottling = true,
            )
        }
        composeRule.waitForIdle()
        assertEquals(false, capturedBlurAllowed)
        assertEquals(
            0f,
            resolveBackdropBlurRadiusPx(
                active = controller.hasActiveOverlay,
                sdkInt = UiEffectsPolicy.MIN_BACKDROP_BLUR_API,
                surfaceTreatment = look.surfaceTreatment,
                glassEffectsEnabled = uiEffectsState.glassEffectsEnabled,
                backdropBlurAllowed = capturedBlurAllowed,
                blurRadiusDp = look.backdropBlurRadiusDp,
                density = 2.0f,
            ),
            0.001f,
        )
    }

    @Test
    fun backdropBlurCachesRenderEffectAcrossUnrelatedRecompositionsAndReallocatesOnRadiusOrDensityChange() {
        val allocatedRadii = mutableListOf<Float>()
        backdropBlurRenderEffectFactoryForTesting = { radiusPx ->
            allocatedRadii += radiusPx
            BlurEffect(radiusX = radiusPx, radiusY = radiusPx)
        }
        try {
            var showDialog by mutableStateOf(false)
            var unrelatedTick by mutableIntStateOf(0)
            var blurRadiusOverrideDp by mutableStateOf<Float?>(null)
            var densityOverride by mutableStateOf(Density(2.0f))

            composeRule.setContent {
                CompositionLocalProvider(LocalDensity provides densityOverride) {
                    LinkpointTheme(
                        palette = Palettes.byKey("liquid_glass_dark"),
                        layout = LayoutPacks.LIQUID_GLASS,
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            LiquidGlassBackdropBlurHost(
                                modifier = Modifier.fillMaxSize(),
                                blurRadiusOverrideDp = blurRadiusOverrideDp,
                            ) {
                                Text(
                                    text = "Tick $unrelatedTick",
                                    modifier = Modifier.testTag("recomposition_tick_label"),
                                )
                            }
                            if (showDialog) {
                                ThemedDialog(
                                    title = "Caching Modal",
                                    onDismissRequest = { showDialog = false },
                                    playTransitionSound = false,
                                ) {
                                    Text("Modal Tick $unrelatedTick", modifier = Modifier.testTag("caching_modal_body"))
                                }
                            }
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            assertEquals("Inactive backdrop blur must not allocate a RenderEffect", emptyList<Float>(), allocatedRadii)

            // Activate overlay -> allocates once at 18dp * 2.0 density = 36px
            composeRule.runOnIdle { showDialog = true }
            composeRule.waitForIdle()
            assertEquals(listOf(36f), allocatedRadii)

            // Repeated unrelated recompositions while overlay stays open must not reallocate
            repeat(4) { step ->
                composeRule.runOnIdle { unrelatedTick = step + 1 }
                composeRule.waitForIdle()
            }
            assertEquals(
                "Unrelated recompositions while overlay stays open must reuse cached RenderEffect",
                listOf(36f),
                allocatedRadii,
            )

            // Changing blurRadiusDp reallocates at 24dp * 2.0 density = 48px
            composeRule.runOnIdle { blurRadiusOverrideDp = 24f }
            composeRule.waitForIdle()
            assertEquals(listOf(36f, 48f), allocatedRadii)

            // Unrelated recomposition after radius change still reuses the updated cached RenderEffect
            composeRule.runOnIdle { unrelatedTick += 1 }
            composeRule.waitForIdle()
            assertEquals(listOf(36f, 48f), allocatedRadii)

            // Changing display density at runtime reallocates at 24dp * 3.0 density = 72px
            composeRule.runOnIdle { densityOverride = Density(3.0f) }
            composeRule.waitForIdle()
            assertEquals(listOf(36f, 48f, 72f), allocatedRadii)

            // Deactivating clears the cached effect; reopening allocates a fresh RenderEffect
            composeRule.runOnIdle { showDialog = false }
            composeRule.waitForIdle()
            assertEquals(listOf(36f, 48f, 72f), allocatedRadii)

            composeRule.runOnIdle { showDialog = true }
            composeRule.waitForIdle()
            assertEquals(listOf(36f, 48f, 72f, 72f), allocatedRadii)
        } finally {
            backdropBlurRenderEffectFactoryForTesting = null
        }
    }

    @Test
    fun backdropBlurPolicyGatingClearsCachedRenderEffectAndSkipsAllocation() {
        val allocatedRadii = mutableListOf<Float>()
        backdropBlurRenderEffectFactoryForTesting = { radiusPx ->
            allocatedRadii += radiusPx
            BlurEffect(radiusX = radiusPx, radiusY = radiusPx)
        }
        try {
            var uiEffectsState by mutableStateOf(
                UiEffectsPolicy.resolve(
                    crtPreference = true,
                    glassPreference = true,
                    hardwareTier = DeviceHardwareTier.STANDARD,
                    thermalThrottling = false,
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(2.0f)) {
                    LinkpointTheme(
                        palette = Palettes.byKey("liquid_glass_dark"),
                        layout = LayoutPacks.LIQUID_GLASS,
                        glassEffectsEnabled = uiEffectsState.glassEffectsEnabled,
                        uiEffectsState = uiEffectsState,
                    ) {
                        LiquidGlassBackdropBlurHost(
                            modifier = Modifier.fillMaxSize(),
                            active = true,
                        ) {
                            Text("Policy Gated Content", modifier = Modifier.testTag("policy_gated_content"))
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("policy_gated_content").assertIsDisplayed()
            assertEquals(listOf(36f), allocatedRadii)

            // Thermal throttling disables backdrop blur and clears cached effect
            composeRule.runOnIdle {
                uiEffectsState = UiEffectsPolicy.resolve(
                    crtPreference = true,
                    glassPreference = true,
                    hardwareTier = DeviceHardwareTier.STANDARD,
                    thermalThrottling = true,
                )
            }
            composeRule.waitForIdle()
            assertEquals(listOf(36f), allocatedRadii)

            // Recovering from thermal throttling allocates a fresh RenderEffect
            composeRule.runOnIdle {
                uiEffectsState = UiEffectsPolicy.resolve(
                    crtPreference = true,
                    glassPreference = true,
                    hardwareTier = DeviceHardwareTier.STANDARD,
                    thermalThrottling = false,
                )
            }
            composeRule.waitForIdle()
            assertEquals(listOf(36f, 36f), allocatedRadii)
        } finally {
            backdropBlurRenderEffectFactoryForTesting = null
        }
    }
}
