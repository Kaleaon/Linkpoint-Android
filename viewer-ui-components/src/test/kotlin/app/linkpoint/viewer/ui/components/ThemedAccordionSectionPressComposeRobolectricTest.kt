package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.subtleContainerTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class ThemedAccordionSectionPressComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressAccordionRendersTransparentRuledHeaderZeroGapAndFilledCountBadge() {
        var expanded by mutableStateOf(true)
        var resolvedLook: ResolvedLook? = null
        var surfaceBgArgb = 0
        var countBadgeBgArgb = 0
        var outlineVariantColor = Color.Unspecified
        var colorSchemeSnapshot: ColorScheme? = null
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.PRESS) {
                val cs = MaterialTheme.colorScheme
                resolvedLook = LocalLinkpointLook.current
                colorSchemeSnapshot = cs
                surfaceBgArgb = cs.background.toArgb()
                countBadgeBgArgb = cs.surfaceContainerHighest.toArgb()
                outlineVariantColor = cs.outlineVariant
                Surface(color = cs.background) {
                    ThemedAccordionSection(
                        title = "Look-At Privacy",
                        expanded = expanded,
                        onToggle = { expanded = !expanded },
                        count = 3,
                        countBadgeTestTag = "press_accordion_count_badge",
                        modifier = Modifier.testTag("press_accordion_header"),
                        containerModifier = Modifier
                            .width(300.dp)
                            .testTag("press_accordion_container"),
                    ) {
                        Text(
                            text = "Hide Look-At Target",
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("press_accordion_body"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        val cs = requireNotNull(colorSchemeSnapshot)
        val view = requireNotNull(rootView)
        val headerNode = composeRule.onNodeWithTag("press_accordion_header")
        val bodyNode = composeRule.onNodeWithTag("press_accordion_body")
        val badgeNode = composeRule.onNodeWithTag("press_accordion_count_badge", useUnmergedTree = true)

        val headerBounds = headerNode.getUnclippedBoundsInRoot()
        val bodyBounds = bodyNode.getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithText("Look-At Privacy", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Press accordion header must preserve >= 48.dp touch target height",
            headerBounds.height >= 48.dp,
        )
        assertEquals(
            "Press non-danger accordion header must resolve 0.dp horizontal padding",
            0.dp,
            resolveThemedAccordionHeaderHorizontalPadding(look = look, colorScheme = cs, isDanger = false),
        )
        assertEquals(
            "Press non-danger accordion title must align flush with header left edge",
            0f,
            (titleBounds.left - headerBounds.left).value,
            1.5f,
        )
        assertEquals(
            "Press accordion must stack expanded body with 0.dp cardStackSpacing",
            0f,
            (bodyBounds.top - headerBounds.bottom).value,
            1f,
        )
        headerNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        val ruleStyle = resolveThemedSurfaceRuleStyle(
            look = look,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = outlineVariantColor,
            containerColor = look.cardSurface,
            colorScheme = cs,
        )
        assertEquals(0.dp, ruleStyle.topRuleWidth)
        assertEquals(1.dp, ruleStyle.bottomRuleWidth)
        assertTrue(
            "Press accordion bottom rule must meet WCAG AA chrome contrast",
            ColorContrast.contrastRatio(ruleStyle.ruleColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
        )

        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val headerRectPx = headerNode.fetchSemanticsNode().boundsInRoot
        val headerMidX = ((headerRectPx.left + headerRectPx.right) / 2f).roundToInt().coerceIn(0, bitmap.width - 1)
        val headerTopY = (headerRectPx.top.roundToInt() + 1).coerceIn(0, bitmap.height - 1)
        val headerBottomY = (headerRectPx.bottom.roundToInt() - 1).coerceIn(0, bitmap.height - 1)

        assertEquals(
            "Press non-danger accordion header top edge must remain transparent without a 4-sided box border",
            surfaceBgArgb,
            bitmap.getPixel(headerMidX, headerTopY),
        )
        assertEquals(
            "Press non-danger accordion header bottom edge must render the 1.dp bottom hairline rule",
            ruleStyle.ruleColor.toArgb(),
            bitmap.getPixel(headerMidX, headerBottomY),
        )
        assertNotEquals(
            "Press accordion bottom hairline rule must contrast with the background",
            surfaceBgArgb,
            bitmap.getPixel(headerMidX, headerBottomY),
        )

        val badgeRectPx = badgeNode.fetchSemanticsNode().boundsInRoot
        val badgeFillX = (badgeRectPx.left.roundToInt() + 2).coerceIn(0, bitmap.width - 1)
        val badgeMidY = ((badgeRectPx.top + badgeRectPx.bottom) / 2f).roundToInt().coerceIn(0, bitmap.height - 1)
        val badgeMidX = ((badgeRectPx.left + badgeRectPx.right) / 2f).roundToInt().coerceIn(0, bitmap.width - 1)
        val badgeBottomY = (badgeRectPx.bottom.roundToInt() - 1).coerceIn(0, bitmap.height - 1)
        assertEquals(
            "Press accordion count pill must keep its surfaceContainerHighest container fill",
            countBadgeBgArgb,
            bitmap.getPixel(badgeFillX, badgeMidY),
        )
        assertNotEquals(
            "Press accordion count pill fill must not be stripped to transparent background",
            surfaceBgArgb,
            bitmap.getPixel(badgeFillX, badgeMidY),
        )
        assertNotEquals(
            "Press accordion count pill must not draw a bottom hairline rule",
            ruleStyle.ruleColor.toArgb(),
            bitmap.getPixel(badgeMidX, badgeBottomY),
        )

        headerNode.performClick()
        composeRule.waitForIdle()
        headerNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressDangerAccordionRendersErrorRuleWithoutBoxBorderAndFilledErrorBadge() {
        var resolvedLook: ResolvedLook? = null
        var colorSchemeSnapshot: ColorScheme? = null
        var errorBadgeBgArgb = 0
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.PRESS) {
                val cs = MaterialTheme.colorScheme
                resolvedLook = LocalLinkpointLook.current
                colorSchemeSnapshot = cs
                errorBadgeBgArgb = cs.errorContainer.toArgb()
                Surface(color = cs.background) {
                    ThemedAccordionSection(
                        title = "Moderation",
                        expanded = false,
                        onToggle = {},
                        count = 4,
                        isDanger = true,
                        countBadgeTestTag = "press_danger_count_badge",
                        modifier = Modifier.testTag("press_danger_header"),
                        containerModifier = Modifier.width(300.dp),
                    ) {
                        Text("Mute Avatar")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        val cs = requireNotNull(colorSchemeSnapshot)
        val view = requireNotNull(rootView)
        val headerNode = composeRule.onNodeWithTag("press_danger_header")
        val badgeNode = composeRule.onNodeWithTag("press_danger_count_badge", useUnmergedTree = true)
        val dangerHeaderBounds = headerNode.getUnclippedBoundsInRoot()
        val dangerTitleBounds = composeRule.onNodeWithText("Moderation", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(
            "Press danger accordion header must retain screenPadding horizontal inset",
            look.densityTokens.screenPadding,
            resolveThemedAccordionHeaderHorizontalPadding(look = look, colorScheme = cs, isDanger = true),
        )
        assertEquals(
            "Press danger accordion title must remain inset by screenPadding",
            look.densityTokens.screenPadding.value,
            (dangerTitleBounds.left - dangerHeaderBounds.left).value,
            1.5f,
        )

        val dangerBg = cs.subtleContainerTint(ContainerTone.ERROR)
        val dangerRuleStyle = resolveThemedSurfaceRuleStyle(
            look = look,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = cs.error,
            containerColor = dangerBg,
            colorScheme = cs,
        )
        val normalRuleStyle = resolveThemedSurfaceRuleStyle(
            look = look,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = cs.outlineVariant,
            containerColor = look.cardSurface,
            colorScheme = cs,
        )
        assertEquals(1.dp, dangerRuleStyle.bottomRuleWidth)
        assertNotEquals(normalRuleStyle.ruleColor, dangerRuleStyle.ruleColor)

        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val headerRectPx = headerNode.fetchSemanticsNode().boundsInRoot
        val headerMidX = ((headerRectPx.left + headerRectPx.right) / 2f).roundToInt().coerceIn(0, bitmap.width - 1)
        val headerTopY = (headerRectPx.top.roundToInt() + 1).coerceIn(0, bitmap.height - 1)
        val headerBottomY = (headerRectPx.bottom.roundToInt() - 1).coerceIn(0, bitmap.height - 1)

        assertEquals(
            "Press danger accordion header bottom edge must render the error-tinted 1.dp bottom rule",
            dangerRuleStyle.ruleColor.toArgb(),
            bitmap.getPixel(headerMidX, headerBottomY),
        )
        assertNotEquals(
            "Press danger accordion header must not render a 4-sided error box border on its top edge",
            dangerRuleStyle.ruleColor.toArgb(),
            bitmap.getPixel(headerMidX, headerTopY),
        )

        val badgeRectPx = badgeNode.fetchSemanticsNode().boundsInRoot
        val badgeFillX = (badgeRectPx.left.roundToInt() + 2).coerceIn(0, bitmap.width - 1)
        val badgeMidY = ((badgeRectPx.top + badgeRectPx.bottom) / 2f).roundToInt().coerceIn(0, bitmap.height - 1)
        assertEquals(
            "Press danger accordion count pill must keep its errorContainer fill",
            errorBadgeBgArgb,
            bitmap.getPixel(badgeFillX, badgeMidY),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressExpandedAccordionBodyContainerAlignsFlushAt0dpWithoutDuplicateBottomRule() {
        var resolvedLook: ResolvedLook? = null
        var colorSchemeSnapshot: ColorScheme? = null
        var surfaceBgArgb = 0
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.PRESS) {
                val cs = MaterialTheme.colorScheme
                val currentLook = LocalLinkpointLook.current
                resolvedLook = currentLook
                colorSchemeSnapshot = cs
                surfaceBgArgb = cs.background.toArgb()
                Surface(color = cs.background) {
                    ThemedAccordionSection(
                        title = "Quiet Hours",
                        expanded = true,
                        onToggle = {},
                        modifier = Modifier.testTag("press_body_container_header"),
                        containerModifier = Modifier.width(320.dp),
                    ) {
                        ThemedAccordionBodyContainer(
                            containerColor = currentLook.cardSurface,
                            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("press_body_container"),
                        ) { contentPadding ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(contentPadding),
                            ) {
                                Text(
                                    text = "Quiet Hours Schedule",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("press_body_container_text"),
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        val cs = requireNotNull(colorSchemeSnapshot)
        val view = requireNotNull(rootView)
        val headerNode = composeRule.onNodeWithTag("press_body_container_header")
        val bodyContainerNode = composeRule.onNodeWithTag("press_body_container")
        val bodyTextNode = composeRule.onNodeWithTag("press_body_container_text")

        val headerBounds = headerNode.getUnclippedBoundsInRoot()
        val bodyContainerBounds = bodyContainerNode.getUnclippedBoundsInRoot()
        val bodyTextBounds = bodyTextNode.getUnclippedBoundsInRoot()

        assertEquals(
            "Press expanded ThemedAccordionBodyContainer must align flush at 0.dp with header left edge",
            0f,
            (bodyContainerBounds.left - headerBounds.left).value,
            1f,
        )
        assertEquals(
            "Press expanded ThemedAccordionBodyContainer content must align flush at 0.dp horizontal inset",
            0f,
            (bodyTextBounds.left - headerBounds.left).value,
            1.5f,
        )

        val ruleStyle = resolveThemedSurfaceRuleStyle(
            look = look,
            role = ThemedSurfaceRole.CARD,
            useDefaultBorder = true,
            border = null,
            borderColor = cs.outlineVariant,
            containerColor = look.cardSurface,
            colorScheme = cs,
        )
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val headerRectPx = headerNode.fetchSemanticsNode().boundsInRoot
        val headerMidX = ((headerRectPx.left + headerRectPx.right) / 2f).roundToInt().coerceIn(0, bitmap.width - 1)
        val headerBottomY = (headerRectPx.bottom.roundToInt() - 1).coerceIn(0, bitmap.height - 1)
        assertEquals(
            "Press accordion header must render the single bottom hairline rule",
            ruleStyle.ruleColor.toArgb(),
            bitmap.getPixel(headerMidX, headerBottomY),
        )

        val bodyRectPx = bodyContainerNode.fetchSemanticsNode().boundsInRoot
        val bodyMidX = ((bodyRectPx.left + bodyRectPx.right) / 2f).roundToInt().coerceIn(0, bitmap.width - 1)
        val bodyBottomY = (bodyRectPx.bottom.roundToInt() - 1).coerceIn(0, bitmap.height - 1)
        assertEquals(
            "Press flat accordion body container must not draw a duplicate bottom hairline rule",
            surfaceBgArgb,
            bitmap.getPixel(bodyMidX, bodyBottomY),
        )
    }

    @Test
    fun boxedPacksPreserveAccordionBodyContainerFramingAndCardPadding() {
        val boxedPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
        )
        var activePack by mutableStateOf(boxedPacks.first())
        var resolvedLook: ResolvedLook? = null
        var cardPaddingDp = 0.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("material_design"), layout = activePack) {
                resolvedLook = LocalLinkpointLook.current
                cardPaddingDp = LocalLinkpointDensity.current.cardPadding
                ThemedAccordionSection(
                    title = "Settings",
                    expanded = true,
                    onToggle = {},
                    modifier = Modifier.testTag("boxed_press_parity_header"),
                    containerModifier = Modifier.width(320.dp),
                ) {
                    ThemedAccordionBodyContainer(
                        boxedContentPadding = PaddingValues(cardPaddingDp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("boxed_press_parity_body_container"),
                    ) { contentPadding ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(contentPadding),
                        ) {
                            Text(
                                text = "Boxed Control",
                                modifier = Modifier.testTag("boxed_press_parity_body_text"),
                            )
                        }
                    }
                }
            }
        }

        for (pack in boxedPacks) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            val look = requireNotNull(resolvedLook)
            val headerBounds = composeRule.onNodeWithTag("boxed_press_parity_header").getUnclippedBoundsInRoot()
            val bodyContainerBounds = composeRule.onNodeWithTag("boxed_press_parity_body_container").getUnclippedBoundsInRoot()
            val bodyTextBounds = composeRule.onNodeWithTag("boxed_press_parity_body_text").getUnclippedBoundsInRoot()

            assertEquals(
                "${pack.key}: boxed pack must preserve compactSpacing body start indent",
                look.densityTokens.compactSpacing.value,
                (bodyContainerBounds.left - headerBounds.left).value,
                1.5f,
            )
            assertEquals(
                "${pack.key}: boxed pack must preserve cardPadding inside ThemedAccordionBodyContainer",
                cardPaddingDp.value,
                (bodyTextBounds.left - bodyContainerBounds.left).value,
                1.5f,
            )
        }
    }

    @Test
    fun m3ExpressivePreservesListSpacingAndAccessibilitySemantics() {
        assertNonPressAccordionParity(LayoutPacks.M3_EXPRESSIVE)
    }

    @Test
    fun polishedBoxedPackPreservesListSpacingAndAccessibilitySemantics() {
        assertNonPressAccordionParity(LayoutPacks.POLISHED)
    }

    private fun assertNonPressAccordionParity(pack: LayoutPack) {
        var expanded by mutableStateOf(true)
        var resolvedLook: ResolvedLook? = null
        val headerTag = "non_press_header_${pack.key}"
        val bodyTag = "non_press_body_${pack.key}"

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("material_design"), layout = pack) {
                resolvedLook = LocalLinkpointLook.current
                ThemedAccordionSection(
                    title = "Controls",
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                    count = 2,
                    modifier = Modifier.testTag(headerTag),
                    containerModifier = Modifier.width(300.dp),
                ) {
                    Text(
                        text = "Item",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(bodyTag),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        val headerNode = composeRule.onNodeWithTag(headerTag)
        val headerBounds = headerNode.getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag(bodyTag).getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithText("Controls", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val leadingBounds = if (pack == LayoutPacks.M3_EXPRESSIVE) {
            val pillBounds = composeRule.onNodeWithTag("section_title_m3_expressive_pill", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "${pack.key} accordion title must appear after M3 expressive leading pill",
                titleBounds.left > pillBounds.right,
            )
            pillBounds
        } else {
            titleBounds
        }

        assertTrue(
            "${pack.key} accordion header must preserve >= 48.dp touch target height",
            headerBounds.height >= 48.dp,
        )
        assertEquals(
            "${pack.key} accordion title must retain screenPadding horizontal inset",
            look.densityTokens.screenPadding.value,
            (leadingBounds.left - headerBounds.left).value,
            1.5f,
        )
        assertEquals(
            "${pack.key} accordion must keep densityTokens.listSpacing between header and expanded body",
            look.densityTokens.listSpacing.value,
            (bodyBounds.top - headerBounds.bottom).value,
            1f,
        )

        headerNode.performClick()
        composeRule.waitForIdle()
        headerNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
    }
}
