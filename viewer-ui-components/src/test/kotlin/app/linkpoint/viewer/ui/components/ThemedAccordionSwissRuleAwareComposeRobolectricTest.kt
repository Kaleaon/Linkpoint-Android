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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedAccordionSwissRuleAwareComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun swissAccordionAlignsHeaderAndFlatBodyTo2dpGridWithSingleTopRule() {
        assertRulePackAccordionAlignmentAndSingleRule(LayoutPacks.SWISS)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun ruleRailAccordionAlignsHeaderAndFlatBodyTo2dpGridWithSingleTopRule() {
        assertRulePackAccordionAlignmentAndSingleRule(LayoutPacks.RULE_RAIL)
    }

    private fun assertRulePackAccordionAlignmentAndSingleRule(pack: LayoutPack) {
        var expanded by mutableStateOf(true)
        var resolvedLook: ResolvedLook? = null
        var colorSchemeSnapshot: ColorScheme? = null
        var surfaceBgArgb = 0
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = pack) {
                val cs = MaterialTheme.colorScheme
                resolvedLook = LocalLinkpointLook.current
                colorSchemeSnapshot = cs
                surfaceBgArgb = cs.background.toArgb()
                Surface(color = cs.background) {
                    Column(modifier = Modifier.width(320.dp)) {
                        ThemedCard(modifier = Modifier.fillMaxWidth().testTag("sibling_card")) {
                            Text(
                                text = "Sibling Card Copy",
                                modifier = Modifier.testTag("sibling_card_text"),
                            )
                        }
                        ThemedAccordionSection(
                            title = "Landing Point",
                            expanded = expanded,
                            onToggle = { expanded = !expanded },
                            modifier = Modifier.testTag("rule_accordion_header"),
                            containerModifier = Modifier
                                .fillMaxWidth()
                                .testTag("rule_accordion_container"),
                        ) {
                            ThemedAccordionBodyContainer(
                                containerColor = cs.surfaceContainerLow,
                                boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("rule_accordion_body_container"),
                            ) { contentPadding ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(contentPadding),
                                ) {
                                    Text(
                                        text = "Body Control",
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("rule_accordion_body_text"),
                                    )
                                }
                            }
                        }
                        ThemedAccordionSection(
                            title = "Danger Zone",
                            expanded = false,
                            onToggle = {},
                            isDanger = true,
                            modifier = Modifier.testTag("rule_danger_header"),
                            containerModifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Danger Action")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        val cs = requireNotNull(colorSchemeSnapshot)
        val view = requireNotNull(rootView)

        val siblingCardBounds = composeRule.onNodeWithTag("sibling_card").getUnclippedBoundsInRoot()
        val siblingTextBounds = composeRule.onNodeWithTag("sibling_card_text").getUnclippedBoundsInRoot()
        val headerNode = composeRule.onNodeWithTag("rule_accordion_header")
        val headerBounds = headerNode.getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithText("Landing Point", ignoreCase = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bodyContainerNode = composeRule.onNodeWithTag("rule_accordion_body_container")
        val bodyContainerBounds = bodyContainerNode.getUnclippedBoundsInRoot()
        val bodyTextBounds = composeRule.onNodeWithTag("rule_accordion_body_text").getUnclippedBoundsInRoot()
        val dangerHeaderBounds = composeRule.onNodeWithTag("rule_danger_header").getUnclippedBoundsInRoot()
        val dangerTitleBounds = composeRule.onNodeWithText("Danger Zone", ignoreCase = true, useUnmergedTree = true).getUnclippedBoundsInRoot()

        assertEquals(
            "${pack.key}: resolveThemedAccordionHeaderHorizontalPadding must return 2.dp for transparent header",
            2.dp,
            resolveThemedAccordionHeaderHorizontalPadding(
                look = look,
                colorScheme = cs,
                isDanger = false,
            ),
        )
        assertEquals(
            "${pack.key}: resolveThemedAccordionHeaderHorizontalPadding must preserve screenPadding for danger header",
            look.densityTokens.screenPadding,
            resolveThemedAccordionHeaderHorizontalPadding(
                look = look,
                colorScheme = cs,
                isDanger = true,
            ),
        )
        if (look.sectionTitleChrome.leadingIndicator == app.linkpoint.viewer.theme.SectionTitleLeadingIndicator.NONE) {
            assertEquals(
                "${pack.key}: transparent accordion header title must align at 2.dp inset",
                2f,
                (titleBounds.left - headerBounds.left).value,
                1.5f,
            )
            assertEquals(
                "${pack.key}: transparent accordion header title must align with sibling ThemedCard text",
                (siblingTextBounds.left - siblingCardBounds.left).value,
                (titleBounds.left - headerBounds.left).value,
                1.5f,
            )
            assertEquals(
                "${pack.key}: danger accordion header must preserve screenPadding inset",
                look.densityTokens.screenPadding.value,
                (dangerTitleBounds.left - dangerHeaderBounds.left).value,
                1.5f,
            )
        } else {
            val transparentTitleOffset = (titleBounds.left - headerBounds.left).value
            val dangerTitleOffset = (dangerTitleBounds.left - dangerHeaderBounds.left).value
            assertEquals(
                "${pack.key}: transparent header must sit (screenPadding - 2.dp) closer to left edge than tinted danger header",
                (look.densityTokens.screenPadding - 2.dp).value,
                dangerTitleOffset - transparentTitleOffset,
                1.5f,
            )
        }
        assertEquals(
            "${pack.key}: expanded body container must have 0.dp start shift relative to header",
            0f,
            (bodyContainerBounds.left - headerBounds.left).value,
            1f,
        )
        assertEquals(
            "${pack.key}: expanded body controls must align at 2.dp inset matching sibling cards",
            2f,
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
        val headerTopY = headerRectPx.top.roundToInt().coerceIn(0, bitmap.height - 1)
        assertEquals(
            "${pack.key}: accordion header top edge must render the single top hairline rule",
            ruleStyle.ruleColor.toArgb(),
            bitmap.getPixel(headerMidX, headerTopY),
        )
        assertNotEquals(
            "${pack.key}: accordion header top hairline rule must contrast with background",
            surfaceBgArgb,
            bitmap.getPixel(headerMidX, headerTopY),
        )

        val bodyRectPx = bodyContainerNode.fetchSemanticsNode().boundsInRoot
        val bodyMidX = ((bodyRectPx.left + bodyRectPx.right) / 2f).roundToInt().coerceIn(0, bitmap.width - 1)
        val bodyTopY = bodyRectPx.top.roundToInt().coerceIn(0, bitmap.height - 1)
        assertEquals(
            "${pack.key}: flat accordion body top edge must not draw a second hairline rule",
            surfaceBgArgb,
            bitmap.getPixel(bodyMidX, bodyTopY),
        )
    }

    @Test
    fun swissInlineStatusBannersAlignTransparentTonesTo2dpAndKeep16dpForTintedTones() {
        assertRulePackInlineStatusBanners(LayoutPacks.SWISS)
    }

    @Test
    fun ruleRailInlineStatusBannersAlignTransparentTonesTo2dpAndKeep16dpForTintedTones() {
        assertRulePackInlineStatusBanners(LayoutPacks.RULE_RAIL)
    }

    private fun assertRulePackInlineStatusBanners(pack: LayoutPack) {
        var resolvedLook: ResolvedLook? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = pack) {
                resolvedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.width(320.dp)) {
                    ThemedInlineStatusBanner(
                        message = "Warning notice",
                        tone = StatusBadgeTone.WARNING,
                        icon = null,
                        modifier = Modifier.testTag("banner_warning_${pack.key}"),
                    )
                    ThemedInlineStatusBanner(
                        message = "Positive notice",
                        tone = StatusBadgeTone.POSITIVE,
                        icon = null,
                        modifier = Modifier.testTag("banner_positive_${pack.key}"),
                    )
                    ThemedInlineStatusBanner(
                        message = "Neutral notice",
                        tone = StatusBadgeTone.NEUTRAL,
                        icon = null,
                        modifier = Modifier.testTag("banner_neutral_${pack.key}"),
                    )
                    ThemedInlineStatusBanner(
                        message = "Error notice",
                        tone = StatusBadgeTone.ERROR,
                        icon = null,
                        modifier = Modifier.testTag("banner_error_${pack.key}"),
                    )
                    ThemedInlineStatusBanner(
                        message = "Primary notice",
                        tone = StatusBadgeTone.PRIMARY,
                        icon = null,
                        modifier = Modifier.testTag("banner_primary_${pack.key}"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(resolvedLook)
        for ((tag, msg) in listOf(
            "banner_warning_${pack.key}" to "Warning notice",
            "banner_positive_${pack.key}" to "Positive notice",
            "banner_neutral_${pack.key}" to "Neutral notice",
        )) {
            val bannerBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val textBounds = composeRule.onNodeWithText(msg, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals(
                "${pack.key}: $tag text must align at 2.dp horizontal inset",
                2f,
                (textBounds.left - bannerBounds.left).value,
                1.5f,
            )
        }
        for ((tag, msg) in listOf(
            "banner_error_${pack.key}" to "Error notice",
            "banner_primary_${pack.key}" to "Primary notice",
        )) {
            val bannerBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val textBounds = composeRule.onNodeWithText(msg, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals(
                "${pack.key}: $tag text must preserve screenPadding horizontal inset",
                look.densityTokens.screenPadding.value,
                (textBounds.left - bannerBounds.left).value,
                1.5f,
            )
        }
    }

    @Test
    fun boxedPackPreservesAccordionBodyIndentAndCardContentPadding() {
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
                    title = "Landing Point",
                    expanded = true,
                    onToggle = {},
                    modifier = Modifier.testTag("boxed_header"),
                    containerModifier = Modifier.width(320.dp),
                ) {
                    ThemedAccordionBodyContainer(
                        boxedContentPadding = PaddingValues(cardPaddingDp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("boxed_body_container"),
                    ) { contentPadding ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(contentPadding),
                        ) {
                            Text(
                                text = "Boxed Body Control",
                                modifier = Modifier.testTag("boxed_body_text"),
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
            val headerBounds = composeRule.onNodeWithTag("boxed_header").getUnclippedBoundsInRoot()
            val bodyContainerBounds = composeRule.onNodeWithTag("boxed_body_container").getUnclippedBoundsInRoot()
            val bodyTextBounds = composeRule.onNodeWithTag("boxed_body_text").getUnclippedBoundsInRoot()

            assertEquals(
                "${pack.key}: Boxed pack must preserve compactSpacing body start indent",
                look.densityTokens.compactSpacing.value,
                (bodyContainerBounds.left - headerBounds.left).value,
                1.5f,
            )
            assertEquals(
                "${pack.key}: Boxed pack must preserve boxed cardPadding inside body container",
                cardPaddingDp.value,
                (bodyTextBounds.left - bodyContainerBounds.left).value,
                1.5f,
            )
        }
    }
}
