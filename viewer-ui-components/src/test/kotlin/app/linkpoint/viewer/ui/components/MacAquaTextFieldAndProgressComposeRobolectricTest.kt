package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.LayoutDirection
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose tests verifying Mac OS X Aqua ([LayoutPacks.MAC_AQUA]) text-field
 * decoration and skin-native gel progress indicators, including external label placement,
 * focus/text entry, accessibility semantics, glass/high-contrast/reduced-motion toggles, RTL
 * support, and non-Aqua isolation.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MacAquaTextFieldAndProgressComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun macAquaTextFieldRendersRecessedWellExternalLabelAndPreservesFocusInputAndSemantics() {
        val palette = Palettes.byKey("aqua_pinstripe")
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var stringVal by mutableStateOf("Alice")
        var tfvVal by mutableStateOf(TextFieldValue("Ahern"))
        var capturedLook: ResolvedLook? = null
        var capturedHighContrast = false

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedHighContrast = LocalHighContrastEnabled.current
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides glassEnabled,
                ) {
                    Column {
                        ThemedTextField(
                            value = stringVal,
                            onValueChange = { stringVal = it },
                            label = { Text("Avatar Name", modifier = Modifier.testTag("aqua_str_label")) },
                            supportingText = { Text("Public display name", modifier = Modifier.testTag("aqua_str_helper")) },
                            accessibilityLabel = "Avatar Name Input",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("aqua_str_field"),
                        )
                        ThemedTextField(
                            value = tfvVal,
                            onValueChange = { tfvVal = it },
                            label = { Text("Region", modifier = Modifier.testTag("aqua_tfv_label")) },
                            errorMessage = "Region is required",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("aqua_tfv_field"),
                        )
                        ThemedTextField(
                            value = "Read-only",
                            onValueChange = {},
                            enabled = false,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("aqua_disabled_field"),
                        )
                    }
                }
            }
        }

        // All three Aqua fields render the dedicated Aqua well testTag
        composeRule.onAllNodesWithTag(MAC_AQUA_TEXT_FIELD_WELL_TAG, useUnmergedTree = true).assertCountEquals(3)

        // Label sits strictly above well; supporting text sits strictly below well
        val strWell = composeRule.onNode(
            hasTestTag(MAC_AQUA_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("aqua_str_field")),
            useUnmergedTree = true,
        )
        val strLabelBounds = composeRule.onNodeWithTag("aqua_str_label", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val strWellBounds = strWell.getUnclippedBoundsInRoot()
        val strHelperBounds = composeRule.onNodeWithTag("aqua_str_helper", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Label bottom (${strLabelBounds.bottom}) must be above well top (${strWellBounds.top})",
            strLabelBounds.bottom <= strWellBounds.top,
        )
        assertTrue(
            "Helper top (${strHelperBounds.top}) must be below well bottom (${strWellBounds.bottom})",
            strHelperBounds.top >= strWellBounds.bottom,
        )

        // Accessibility label and error semantics preserved
        val strNode = composeRule.onNodeWithTag("aqua_str_field").fetchSemanticsNode()
        assertEquals(
            listOf("Avatar Name Input"),
            strNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val tfvNode = composeRule.onNodeWithTag("aqua_tfv_field").fetchSemanticsNode()
        assertEquals("Region is required", tfvNode.config.getOrNull(SemanticsProperties.Error))
        val _ = composeRule.onNodeWithTag("aqua_disabled_field").assertIsNotEnabled()

        // Focus and text input work on String and TextFieldValue overloads
        composeRule.onNodeWithTag("aqua_str_field").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("aqua_str_field").assertIsFocused()
        composeRule.onNodeWithTag("aqua_str_field").performTextInput(" Resident")
        composeRule.waitForIdle()
        assertTrue("Expected String field to update", stringVal.contains("Resident"))

        composeRule.onNodeWithTag("aqua_tfv_field").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("aqua_tfv_field").assertIsFocused()
        composeRule.onNodeWithTag("aqua_tfv_field").performTextInput(" Sandbox")
        composeRule.waitForIdle()
        assertTrue("Expected TextFieldValue field to update", tfvVal.text.contains("Sandbox"))

        // Toggling glass off and high contrast on downgrades AQUA_PORCELAIN -> STANDARD
        // while keeping Aqua control identity and recessed well active
        composeRule.runOnUiThread {
            glassEnabled = false
            highContrast = true
        }
        composeRule.waitForIdle()
        val hcLook = requireNotNull(capturedLook)
        assertTrue("Expected LinkpointTheme to propagate highContrastOverride = true", capturedHighContrast)
        assertEquals(SurfaceTreatment.STANDARD, hcLook.surfaceTreatment)
        assertTrue("Expected usesMacAquaControls to stay true in high contrast", hcLook.usesMacAquaControls)
        composeRule.onAllNodesWithTag(MAC_AQUA_TEXT_FIELD_WELL_TAG, useUnmergedTree = true).assertCountEquals(3)
        val _ = composeRule.onNodeWithTag("aqua_str_field").assertIsDisplayed()
        assertEquals(
            "Region is required",
            composeRule.onNodeWithTag("aqua_tfv_field").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error),
        )
    }

    @Test
    fun macAquaProgressIndicatorsRenderAndExposeProgressBarRangeInfoUnderAllModes() {
        val palette = Palettes.byKey("aqua_pinstripe")
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var reducedMotion by mutableStateOf(false)
        var layoutDir by mutableStateOf(LayoutDirection.Ltr)
        var capturedLook: ResolvedLook? = null
        var capturedHighContrast = false

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedHighContrast = LocalHighContrastEnabled.current
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides glassEnabled,
                    LocalReduceMotionPreference provides reducedMotion,
                    LocalLayoutDirection provides layoutDir,
                ) {
                    Column {
                        ThemedLinearProgressIndicator(
                            progress = { 0.65f },
                            modifier = Modifier.fillMaxWidth().testTag("aqua_linear_det"),
                        )
                        ThemedLinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().testTag("aqua_linear_indet"),
                        )
                        ThemedCircularProgressIndicator(
                            progress = { 0.40f },
                            modifier = Modifier.testTag("aqua_circular_det"),
                        )
                        ThemedCircularProgressIndicator(
                            modifier = Modifier.testTag("aqua_circular_indet"),
                        )
                    }
                }
            }
        }

        // Aqua linear and circular progress indicators render with deterministic testTags
        composeRule.onAllNodesWithTag(MAC_AQUA_LINEAR_PROGRESS_TAG, useUnmergedTree = true).assertCountEquals(2)
        composeRule.onAllNodesWithTag(MAC_AQUA_CIRCULAR_PROGRESS_TAG, useUnmergedTree = true).assertCountEquals(2)

        // ProgressBarRangeInfo semantics match determinate and indeterminate states
        assertEquals(
            ProgressBarRangeInfo(current = 0.65f, range = 0f..1f),
            composeRule.onNodeWithTag("aqua_linear_det").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(
            ProgressBarRangeInfo.Indeterminate,
            composeRule.onNodeWithTag("aqua_linear_indet").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(
            ProgressBarRangeInfo(current = 0.40f, range = 0f..1f),
            composeRule.onNodeWithTag("aqua_circular_det").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(
            ProgressBarRangeInfo.Indeterminate,
            composeRule.onNodeWithTag("aqua_circular_indet").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ProgressBarRangeInfo),
        )

        // Toggle glass off, high contrast on, reduced motion on, and RTL — surfaceTreatment
        // downgrades to STANDARD while all four Mac Aqua progress indicators remain active
        composeRule.runOnUiThread {
            glassEnabled = false
            highContrast = true
            reducedMotion = true
            layoutDir = LayoutDirection.Rtl
        }
        composeRule.waitForIdle()
        val hcLook = requireNotNull(capturedLook)
        assertTrue("Expected LinkpointTheme to propagate highContrastOverride = true", capturedHighContrast)
        assertEquals(SurfaceTreatment.STANDARD, hcLook.surfaceTreatment)
        assertTrue("Expected usesMacAquaControls to stay true in high contrast", hcLook.usesMacAquaControls)
        composeRule.onAllNodesWithTag(MAC_AQUA_LINEAR_PROGRESS_TAG, useUnmergedTree = true).assertCountEquals(2)
        composeRule.onAllNodesWithTag(MAC_AQUA_CIRCULAR_PROGRESS_TAG, useUnmergedTree = true).assertCountEquals(2)
        val _ = composeRule.onNodeWithTag("aqua_linear_det").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("aqua_linear_indet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("aqua_circular_det").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("aqua_circular_indet").assertIsDisplayed()
    }

    @Test
    fun nonAquaPackDoesNotUseMacAquaTextFieldOrProgressDecorations() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                Column {
                    ThemedTextField(
                        value = "Hello",
                        onValueChange = {},
                        label = { Text("Modern Field") },
                        modifier = Modifier.fillMaxWidth().testTag("modern_field"),
                    )
                    ThemedLinearProgressIndicator(
                        progress = { 0.5f },
                        modifier = Modifier.fillMaxWidth().testTag("modern_linear"),
                    )
                    ThemedCircularProgressIndicator(
                        progress = { 0.5f },
                        modifier = Modifier.testTag("modern_circular"),
                    )
                }
            }
        }

        composeRule.onAllNodesWithTag(MAC_AQUA_TEXT_FIELD_WELL_TAG, useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithTag(MAC_AQUA_LINEAR_PROGRESS_TAG, useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithTag(MAC_AQUA_CIRCULAR_PROGRESS_TAG, useUnmergedTree = true).assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("modern_field").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modern_linear").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("modern_circular").assertIsDisplayed()
    }
}
