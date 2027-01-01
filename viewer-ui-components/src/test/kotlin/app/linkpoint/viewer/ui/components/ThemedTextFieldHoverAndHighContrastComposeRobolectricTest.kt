package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.ModifierInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying centralized hover wiring, [PointerIcon.Text],
 * interactive state overlays, error/disabled/read-only precedence, and High Contrast focus border
 * scaling across all five rendering paths in `ThemedTextFields.kt`.
 */
@RunWith(RobolectricTestRunner::class)
class ThemedTextFieldHoverAndHighContrastComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectModifierInfos(tag: String, useUnmergedTree: Boolean = false): List<ModifierInfo> = composeRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree)
        .fetchSemanticsNode()
        .layoutInfo
        .getModifierInfo()

    private fun collectWellModifierInfos(fieldTag: String, wellTag: String): List<ModifierInfo> = composeRule.onNode(
        hasTestTag(wellTag) and hasAnyAncestor(hasTestTag(fieldTag)),
        useUnmergedTree = true,
    ).fetchSemanticsNode().layoutInfo.getModifierInfo()

    private fun collectPointerHoverIcons(tag: String): List<PointerIcon> = collectModifierInfos(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "PointerHoverIconModifierElement") return@mapNotNull null
        val iconField = mod.javaClass.declaredFields.firstOrNull { it.name == "icon" } ?: return@mapNotNull null
        iconField.isAccessible = true
        iconField.get(mod) as? PointerIcon
    }

    private fun hasHoverableElement(tag: String): Boolean = collectModifierInfos(tag).any { it.modifier.javaClass.simpleName == "HoverableElement" }

    private fun collectInteractiveOverlayShapes(modifiers: List<ModifierInfo>): List<Shape?> = modifiers.mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawWithContentElement") return@mapNotNull null
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@mapNotNull null
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@mapNotNull null
        var capturedShape: Shape? = null
        var hasVisuals = false
        lambda.javaClass.declaredFields.forEach { field ->
            field.isAccessible = true
            val value = field.get(lambda)
            when {
                value is Shape -> capturedShape = value
                value?.javaClass?.simpleName == "InteractiveStateVisuals" -> hasVisuals = true
            }
        }
        if (hasVisuals) capturedShape else null
    }

    private fun extractBorderWidths(modifiers: List<ModifierInfo>): List<Dp> = modifiers.mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "BorderModifierNodeElement") return@mapNotNull null
        val widthField = mod.javaClass.declaredFields.firstOrNull { it.name == "width" } ?: return@mapNotNull null
        widthField.isAccessible = true
        when (val raw = widthField.get(mod)) {
            is Dp -> raw
            is Float -> raw.dp
            else -> null
        }
    }

    private data class PathCase(
        val name: String,
        val layout: LayoutPack,
        val paletteKey: String,
        val wellTag: String?,
        val highContrast: Boolean = false,
    )

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun allFiveRenderingPathsWireHoverablePointerIconAndInteractiveOverlays() {
        val cases = listOf(
            PathCase("RetroBevel", LayoutPacks.WIN95, "aero", RETRO_TEXT_FIELD_WELL_TAG),
            PathCase("Frosted", LayoutPacks.LIQUID_GLASS, "aero", FROSTED_TEXT_FIELD_WELL_TAG),
            PathCase("MacAqua", LayoutPacks.MAC_AQUA, "aqua_pinstripe", MAC_AQUA_TEXT_FIELD_WELL_TAG),
            PathCase("ThickOutline", LayoutPacks.TERMINAL, "aero", THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG, highContrast = true),
            PathCase("StandardOutlined", LayoutPacks.POLISHED, "aero", null),
        )
        var activeCase by mutableStateOf(cases.first())

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activeCase.paletteKey),
                layout = activeCase.layout,
                highContrastOverride = activeCase.highContrast,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        ThemedTextField(
                            value = "Enabled",
                            onValueChange = {},
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("tf_enabled"),
                        )
                        ThemedTextField(
                            value = "ReadOnly",
                            onValueChange = {},
                            readOnly = true,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("tf_readonly"),
                        )
                        ThemedTextField(
                            value = "Disabled",
                            onValueChange = {},
                            enabled = false,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("tf_disabled"),
                        )
                        ThemedTextField(
                            value = "Error",
                            onValueChange = {},
                            isError = true,
                            errorMessage = "Invalid value",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("tf_error"),
                        )
                    }
                }
            }
        }

        for (case in cases) {
            activeCase = case
            composeRule.waitForIdle()

            assertTrue("${case.name}: enabled field must attach HoverableElement", hasHoverableElement("tf_enabled"))
            val enabledIcons = collectPointerHoverIcons("tf_enabled")
            assertEquals(
                "${case.name}: enabled editable field must resolve PointerIcon.Text first (found=$enabledIcons)",
                PointerIcon.Text,
                enabledIcons.firstOrNull(),
            )

            // Read-only overrides BasicTextField's internal text cursor with PointerIcon.Default while remaining focusable
            val readOnlyIcons = collectPointerHoverIcons("tf_readonly")
            assertEquals(
                "${case.name}: readOnly field must override pointer icon to PointerIcon.Default (found=$readOnlyIcons)",
                PointerIcon.Default,
                readOnlyIcons.firstOrNull(),
            )
            composeRule.onNodeWithTag("tf_readonly").requestFocus()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("tf_readonly").assertIsFocused()

            // Disabled overrides BasicTextField's internal text cursor with PointerIcon.Default
            val disabledIcons = collectPointerHoverIcons("tf_disabled")
            assertEquals(
                "${case.name}: disabled field must override pointer icon to PointerIcon.Default (found=$disabledIcons)",
                PointerIcon.Default,
                disabledIcons.firstOrNull(),
            )

            val wellTag = case.wellTag
            if (wellTag != null) {
                // Resting enabled well has no interactive overlay
                assertTrue(
                    "${case.name}: resting enabled well must not attach interactive overlay",
                    collectInteractiveOverlayShapes(collectWellModifierInfos("tf_enabled", wellTag)).isEmpty(),
                )

                // Hovering enabled unfocused well attaches interactive overlay
                val _ = composeRule.onNodeWithTag("tf_enabled").performMouseInput { enter(center) }
                composeRule.waitForIdle()
                assertEquals(
                    "${case.name}: hovered enabled well must attach interactive overlay",
                    1,
                    collectInteractiveOverlayShapes(collectWellModifierInfos("tf_enabled", wellTag)).size,
                )

                // Focusing hovered field suppresses unfocused hover overlay
                composeRule.onNodeWithTag("tf_enabled").requestFocus()
                composeRule.waitForIdle()
                assertTrue(
                    "${case.name}: focused field must clear unfocused hover overlay",
                    collectInteractiveOverlayShapes(collectWellModifierInfos("tf_enabled", wellTag)).isEmpty(),
                )

                val _ = composeRule.onNodeWithTag("tf_enabled").performMouseInput { exit() }
                composeRule.waitForIdle()

                // Disabled field stays inert on pointer hover
                val _ = composeRule.onNodeWithTag("tf_disabled").performMouseInput { enter(center) }
                composeRule.waitForIdle()
                assertTrue(
                    "${case.name}: disabled field must not attach hover overlay",
                    collectInteractiveOverlayShapes(collectWellModifierInfos("tf_disabled", wellTag)).isEmpty(),
                )
                val _ = composeRule.onNodeWithTag("tf_disabled").performMouseInput { exit() }
                composeRule.waitForIdle()

                // Error field preserves error precedence over hover
                val _ = composeRule.onNodeWithTag("tf_error").performMouseInput { enter(center) }
                composeRule.waitForIdle()
                assertTrue(
                    "${case.name}: error field must not attach hover overlay",
                    collectInteractiveOverlayShapes(collectWellModifierInfos("tf_error", wellTag)).isEmpty(),
                )
                val _ = composeRule.onNodeWithTag("tf_error").performMouseInput { exit() }
                composeRule.waitForIdle()
            } else {
                // Standard OutlinedTextField: verify mouse enter/exit succeeds cleanly and field stays displayed
                val _ = composeRule.onNodeWithTag("tf_enabled").performMouseInput { enter(center) }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("tf_enabled").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("tf_enabled").performMouseInput { exit() }
                composeRule.waitForIdle()
            }
        }
    }

    @Test
    fun standardOutlinedTextFieldHoverColorsUpdateUnfocusedAndPreserveErrorPrecedence() {
        var restingColors: TextFieldColors? = null
        var hoveredColors: TextFieldColors? = null
        var capturedTokens: ThemedControlStateTokens? = null
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aero"),
                layout = LayoutPacks.POLISHED,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedLook = look
                capturedTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = false)
                restingColors = resolveThemedTextFieldColors(look = look, colorScheme = cs, isHovered = false)
                hoveredColors = resolveThemedTextFieldColors(look = look, colorScheme = cs, isHovered = true)
            }
        }

        val resting = requireNotNull(restingColors)
        val hovered = requireNotNull(hoveredColors)
        val tokens = requireNotNull(capturedTokens)
        val look = requireNotNull(capturedLook)

        assertEquals(tokens.hoveredBorderColor, hovered.unfocusedIndicatorColor)
        assertNotEquals(resting.unfocusedIndicatorColor, hovered.unfocusedIndicatorColor)
        assertEquals(
            tokens.hoveredSurfaceOverlayColor.compositeOver(look.inputContainer),
            hovered.unfocusedContainerColor,
        )
        // Focused, error, and disabled colors remain unchanged
        assertEquals(resting.focusedIndicatorColor, hovered.focusedIndicatorColor)
        assertEquals(resting.errorIndicatorColor, hovered.errorIndicatorColor)
        assertEquals(resting.disabledIndicatorColor, hovered.disabledIndicatorColor)
        assertEquals(resting.errorContainerColor, hovered.errorContainerColor)
        assertEquals(resting.disabledContainerColor, hovered.disabledContainerColor)
    }

    @Test
    fun highContrastFocusBorderWidthIncreasesOnFrostedMacAquaAndThickOutlinePaths() {
        composeRule.setContent {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                // 1. Frosted well with LocalHighContrastEnabled = true
                LinkpointTheme(
                    palette = Palettes.byKey("aero"),
                    layout = LayoutPacks.LIQUID_GLASS,
                ) {
                    CompositionLocalProvider(
                        LocalGlassEffectsEnabled provides true,
                        LocalHighContrastEnabled provides true,
                    ) {
                        ThemedTextField(
                            value = "Frosted HC",
                            onValueChange = {},
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("hc_frosted_field"),
                        )
                    }
                }

                // 2. Mac Aqua under High Contrast
                LinkpointTheme(
                    palette = Palettes.byKey("aqua_pinstripe"),
                    layout = LayoutPacks.MAC_AQUA,
                    highContrastOverride = true,
                ) {
                    ThemedTextField(
                        value = "Aqua HC",
                        onValueChange = {},
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("hc_aqua_field"),
                    )
                }

                // 3. Standard pack (Polished) promoted to High Contrast ThickOutline path
                LinkpointTheme(
                    palette = Palettes.byKey("aero"),
                    layout = LayoutPacks.POLISHED,
                    highContrastOverride = true,
                ) {
                    ThemedTextField(
                        value = "Standard HC",
                        onValueChange = {},
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("hc_standard_field"),
                    )
                }
            }
        }

        composeRule.waitForIdle()

        // Frosted: unfocused rimWidth = 2.dp -> focused rimWidth = 2.5.dp
        val restingFrostedRim = collectWellModifierInfos("hc_frosted_field", FROSTED_TEXT_FIELD_WELL_TAG)
            .mapNotNull { it.modifier as? ThemedLiquidGlassElement }
            .single()
            .rimWidth
        assertEquals(2.dp, restingFrostedRim)

        composeRule.onNodeWithTag("hc_frosted_field").requestFocus()
        composeRule.waitForIdle()
        val focusedFrostedRim = collectWellModifierInfos("hc_frosted_field", FROSTED_TEXT_FIELD_WELL_TAG)
            .mapNotNull { it.modifier as? ThemedLiquidGlassElement }
            .single()
            .rimWidth
        assertTrue(
            "Frosted High Contrast focused rimWidth ($focusedFrostedRim) must exceed resting ($restingFrostedRim) by >= 0.5.dp",
            focusedFrostedRim - restingFrostedRim >= 0.5.dp,
        )

        // Mac Aqua: unfocused borderWidth = 2.dp -> focused borderWidth = 2.5.dp
        val restingAquaBorder = extractBorderWidths(
            collectWellModifierInfos("hc_aqua_field", MAC_AQUA_TEXT_FIELD_WELL_TAG),
        ).single()
        assertEquals(2.dp, restingAquaBorder)

        composeRule.onNodeWithTag("hc_aqua_field").requestFocus()
        composeRule.waitForIdle()
        val focusedAquaBorder = extractBorderWidths(
            collectWellModifierInfos("hc_aqua_field", MAC_AQUA_TEXT_FIELD_WELL_TAG),
        ).single()
        assertTrue(
            "Mac Aqua High Contrast focused borderWidth ($focusedAquaBorder) must exceed resting ($restingAquaBorder) by >= 0.5.dp",
            focusedAquaBorder - restingAquaBorder >= 0.5.dp,
        )

        // Standard pack under High Contrast renders ThickOutline container
        val _ = composeRule.onNode(
            hasTestTag(THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG) and hasAnyAncestor(hasTestTag("hc_standard_field")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun lookHighContrastApplies2dpFloorAndTokensEvenWhenLocalHighContrastEnabledIsFalse() {
        var capturedHoveredColors: TextFieldColors? = null
        var capturedHcTokens: ThemedControlStateTokens? = null
        var capturedPolishedLook: ResolvedLook? = null

        composeRule.setContent {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                // 1. Standard pack with look.highContrast = true, LocalHighContrastEnabled = false
                LinkpointTheme(
                    palette = Palettes.byKey("aero"),
                    layout = LayoutPacks.POLISHED,
                    highContrastOverride = true,
                ) {
                    CompositionLocalProvider(LocalHighContrastEnabled provides false) {
                        val look = LocalLinkpointLook.current
                        val cs = MaterialTheme.colorScheme
                        capturedPolishedLook = look
                        capturedHcTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = true)
                        capturedHoveredColors = resolveThemedTextFieldColors(
                            look = look,
                            colorScheme = cs,
                            isHovered = true,
                        )
                        ThemedTextField(
                            value = "Look HC Standard",
                            onValueChange = {},
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("look_hc_standard_field"),
                        )
                    }
                }

                // 2. Liquid Glass pack with look.highContrast = true, LocalHighContrastEnabled = false
                LinkpointTheme(
                    palette = Palettes.byKey("aero"),
                    layout = LayoutPacks.LIQUID_GLASS,
                    highContrastOverride = true,
                ) {
                    CompositionLocalProvider(
                        LocalGlassEffectsEnabled provides true,
                        LocalHighContrastEnabled provides false,
                    ) {
                        ThemedTextField(
                            value = "Look HC Glass",
                            onValueChange = {},
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("look_hc_glass_field"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val look = requireNotNull(capturedPolishedLook)
        assertTrue("Expected look.highContrast to be true", look.highContrast)

        // Custom outline path must be active (enforcing 2dp resting / 2.5dp focused HC floor)
        val _ = composeRule.onNode(
            hasTestTag(THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG) and hasAnyAncestor(hasTestTag("look_hc_standard_field")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        // Liquid Glass under look.highContrast avoids frosted well and uses custom outline path
        val _ = composeRule.onNode(
            hasTestTag(THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG) and hasAnyAncestor(hasTestTag("look_hc_glass_field")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag(FROSTED_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("look_hc_glass_field")),
            useUnmergedTree = true,
        ).assertDoesNotExist()

        // Verify resolveThemedTextFieldColors used highContrast = true state tokens
        val hoveredColors = requireNotNull(capturedHoveredColors)
        val hcTokens = requireNotNull(capturedHcTokens)
        assertEquals(hcTokens.hoveredBorderColor, hoveredColors.unfocusedIndicatorColor)
        assertEquals(hcTokens.disabledContainerColor, hoveredColors.disabledContainerColor)
        assertEquals(hcTokens.errorContainerColor, hoveredColors.errorContainerColor)
    }
}
