package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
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
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose tests verifying that frosted [ThemedTextField] isolates
 * `label` and `supportingText` outside the liquid-glass input well, clips and curves the well
 * using the resolved [Shape] and [SurfaceCornerRadii], applies calibrated frosted error/disabled
 * colors, and falls back cleanly when [LocalGlassEffectsEnabled] toggles to `false`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrostedTextFieldComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun frostedTextFieldIsolatesLabelAndSupportingTextOutsideWellAndHonorsShapeClippingAndGlassToggle() {
        val palette = Palettes.ALL.first()
        var glassEnabled by mutableStateOf(true)
        var stringVal by mutableStateOf("GridUser")
        var tfvVal by mutableStateOf(TextFieldValue("Second Life"))
        var capturedColors: TextFieldColors? = null
        var capturedLook: ResolvedLook? = null
        var capturedMediumShapeRadius = 0.dp
        var capturedDefaultInputRadius = 0.dp
        var capturedNormalLabelColor = Color.Unspecified
        var capturedErrorLabelColor = Color.Unspecified
        var capturedDisabledLabelColor = Color.Unspecified

        val asymmetricShape = RoundedCornerShape(
            topStart = 18.dp,
            topEnd = 12.dp,
            bottomEnd = 4.dp,
            bottomStart = 6.dp,
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedLook = look
                capturedColors = resolveThemedTextFieldColors(
                    look = look,
                    colorScheme = cs,
                    useFrostedGlass = true,
                )
                capturedMediumShapeRadius = resolveThemedSurfaceUniformCornerRadius(MaterialTheme.shapes.medium) ?: 0.dp
                capturedDefaultInputRadius = resolveThemedSurfaceUniformCornerRadius(look.inputShape) ?: 0.dp

                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Column {
                        ThemedTextField(
                            value = stringVal,
                            onValueChange = { stringVal = it },
                            label = {
                                capturedNormalLabelColor = LocalContentColor.current
                                Text("Avatar Name", modifier = Modifier.testTag("frosted_str_label"))
                            },
                            supportingText = {
                                Text("Displayed in local chat", modifier = Modifier.testTag("frosted_str_helper"))
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("frosted_str_field"),
                        )
                        ThemedTextField(
                            value = tfvVal,
                            onValueChange = { tfvVal = it },
                            label = {
                                capturedErrorLabelColor = LocalContentColor.current
                                Text("Region", modifier = Modifier.testTag("frosted_tfv_label"))
                            },
                            errorMessage = "Region is required",
                            shape = MaterialTheme.shapes.medium,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("frosted_tfv_field"),
                        )
                        ThemedTextField(
                            value = "Square input",
                            onValueChange = {},
                            shape = RectangleShape,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("frosted_rect_field"),
                        )
                        ThemedTextField(
                            value = "Asymmetric input",
                            onValueChange = {},
                            shape = asymmetricShape,
                            enabled = false,
                            label = {
                                capturedDisabledLabelColor = LocalContentColor.current
                                Text("Locked", modifier = Modifier.testTag("frosted_disabled_label"))
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("frosted_asym_disabled_field"),
                        )
                    }
                }
            }
        }

        val expectedColors = requireNotNull(capturedColors)
        val look = requireNotNull(capturedLook)

        // 1. Outer String field does NOT carry ThemedLiquidGlassElement; inner well carries clip + glass
        val strFieldNode = composeRule.onNodeWithTag("frosted_str_field").fetchSemanticsNode()
        val strOuterGlass = strFieldNode.layoutInfo.getModifierInfo()
            .mapNotNull { it.modifier as? ThemedLiquidGlassElement }
        assertEquals("Outer String field must not apply ThemedLiquidGlassElement", 0, strOuterGlass.size)

        val strWellInteraction = composeRule.onNode(
            hasTestTag(FROSTED_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("frosted_str_field")),
            useUnmergedTree = true,
        )
        val strWellModifiers = strWellInteraction.fetchSemanticsNode().layoutInfo.getModifierInfo()
        val strWellGlass = strWellModifiers.mapNotNull { it.modifier as? ThemedLiquidGlassElement }
        assertEquals("Inner String well must apply exactly one ThemedLiquidGlassElement", 1, strWellGlass.size)
        assertEquals(capturedDefaultInputRadius, strWellGlass.single().cornerRadius)
        assertTrue(
            "Inner String well must apply clip before themedLiquidGlass",
            hasClipBeforeGlass(strWellModifiers.map { it.modifier.javaClass.simpleName }),
        )

        // Label sits strictly above well; supportingText sits strictly below well
        val strLabelBounds = composeRule.onNodeWithTag("frosted_str_label", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val strWellBounds = strWellInteraction.getUnclippedBoundsInRoot()
        val strHelperBounds = composeRule.onNodeWithTag("frosted_str_helper", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "String label bottom (${strLabelBounds.bottom}) must be above well top (${strWellBounds.top})",
            strLabelBounds.bottom <= strWellBounds.top,
        )
        assertTrue(
            "String helper top (${strHelperBounds.top}) must be below well bottom (${strWellBounds.bottom})",
            strHelperBounds.top >= strWellBounds.bottom,
        )

        // 2. TextFieldValue overload with MaterialTheme.shapes.medium and errorMessage
        val tfvFieldNode = composeRule.onNodeWithTag("frosted_tfv_field").fetchSemanticsNode()
        val tfvOuterGlass = tfvFieldNode.layoutInfo.getModifierInfo()
            .mapNotNull { it.modifier as? ThemedLiquidGlassElement }
        assertEquals("Outer TFV field must not apply ThemedLiquidGlassElement", 0, tfvOuterGlass.size)

        val tfvWellInteraction = composeRule.onNode(
            hasTestTag(FROSTED_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("frosted_tfv_field")),
            useUnmergedTree = true,
        )
        val tfvWellModifiers = tfvWellInteraction.fetchSemanticsNode().layoutInfo.getModifierInfo()
        val tfvWellGlass = tfvWellModifiers.mapNotNull { it.modifier as? ThemedLiquidGlassElement }.single()
        assertEquals(capturedMediumShapeRadius, tfvWellGlass.cornerRadius)
        assertEquals(capturedMediumShapeRadius, tfvWellGlass.bottomCornerRadius)
        assertTrue(
            "Inner TFV well must apply clip before themedLiquidGlass",
            hasClipBeforeGlass(tfvWellModifiers.map { it.modifier.javaClass.simpleName }),
        )

        val tfvLabelBounds = composeRule.onNodeWithTag("frosted_tfv_label", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val tfvWellBounds = tfvWellInteraction.getUnclippedBoundsInRoot()
        val tfvErrorBounds = composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and
                hasAnyAncestor(hasTestTag("frosted_tfv_field")),
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        assertTrue(
            "TFV label bottom (${tfvLabelBounds.bottom}) must be above well top (${tfvWellBounds.top})",
            tfvLabelBounds.bottom <= tfvWellBounds.top,
        )
        assertTrue(
            "TFV error top (${tfvErrorBounds.top}) must be below well bottom (${tfvWellBounds.bottom})",
            tfvErrorBounds.top >= tfvWellBounds.bottom,
        )

        // 3. RectangleShape field resolves 0.dp corner radius and clips well
        val rectWellModifiers = composeRule.onNode(
            hasTestTag(FROSTED_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("frosted_rect_field")),
            useUnmergedTree = true,
        ).fetchSemanticsNode().layoutInfo.getModifierInfo()
        val rectWellGlass = rectWellModifiers.mapNotNull { it.modifier as? ThemedLiquidGlassElement }.single()
        assertEquals(0.dp, rectWellGlass.cornerRadius)
        assertEquals(0.dp, rectWellGlass.bottomCornerRadius)
        assertTrue(
            "RectangleShape well must apply clip before themedLiquidGlass",
            hasClipBeforeGlass(rectWellModifiers.map { it.modifier.javaClass.simpleName }),
        )

        // 4. Asymmetric shape passes SurfaceCornerRadii and disabled label/border meet contrast
        val asymWellModifiers = composeRule.onNode(
            hasTestTag(FROSTED_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("frosted_asym_disabled_field")),
            useUnmergedTree = true,
        ).fetchSemanticsNode().layoutInfo.getModifierInfo()
        val asymWellGlass = asymWellModifiers.mapNotNull { it.modifier as? ThemedLiquidGlassElement }.single()
        assertEquals(18.dp, asymWellGlass.cornerRadius)
        assertEquals(6.dp, asymWellGlass.bottomCornerRadius)
        assertEquals(
            SurfaceCornerRadii(topStart = 18.dp, topEnd = 12.dp, bottomEnd = 4.dp, bottomStart = 6.dp),
            asymWellGlass.cornerRadii,
        )
        assertNotNull(asymWellGlass.borderColor)

        // 5. Color states & semantics preserved
        assertEquals(expectedColors.unfocusedLabelColor, capturedNormalLabelColor)
        assertEquals(expectedColors.errorLabelColor, capturedErrorLabelColor)
        assertEquals(expectedColors.disabledLabelColor, capturedDisabledLabelColor)
        assertEquals("Region is required", tfvFieldNode.config.getOrNull(SemanticsProperties.Error))
        val _ = composeRule.onNodeWithTag("frosted_asym_disabled_field").assertIsNotEnabled()

        val errorEnvelope = resolveFrostedTextFieldCompositeEnvelope(
            baseSurface = look.inputContainer,
            look = look,
            includeHostCardEnvelope = true,
        )
        assertTrue(
            "Calibrated frosted errorLabelColor must meet 4.5:1",
            errorEnvelope.minOf { bg -> ColorContrast.contrastRatio(expectedColors.errorLabelColor, bg) } >= 4.49,
        )

        // Focus and text input work on frosted BasicTextField path
        composeRule.onNodeWithTag("frosted_str_field").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("frosted_str_field").assertIsFocused()
        assertEquals(expectedColors.focusedLabelColor, capturedNormalLabelColor)
        composeRule.onNodeWithTag("frosted_str_field").performTextInput("42")
        composeRule.waitForIdle()
        assertTrue("Expected text input to update frosted field", stringVal.contains("42"))

        // 6. Runtime LocalGlassEffectsEnabled = false switches cleanly to opaque OutlinedTextField
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag(FROSTED_TEXT_FIELD_WELL_TAG, useUnmergedTree = true).assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("frosted_str_field").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("frosted_tfv_field").assertIsDisplayed()
        assertEquals(
            "Error semantics must survive glass toggle",
            "Region is required",
            composeRule.onNodeWithTag("frosted_tfv_field").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.Error),
        )
    }

    private fun hasClipBeforeGlass(modifierClassNames: List<String>): Boolean {
        val clipIndex = modifierClassNames.indexOfFirst {
            it.contains("GraphicsLayer", ignoreCase = true) || it.contains("Clip", ignoreCase = true)
        }
        val glassIndex = modifierClassNames.indexOfFirst { it == "ThemedLiquidGlassElement" }
        return clipIndex >= 0 && glassIndex > clipIndex
    }
}
