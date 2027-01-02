package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PressSharedPaddingAndStackMigrationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun inlineStatusBannerAlignsFlushInPressForNeutralTonesAndKeepsInsetForTintedAndNonPress() {
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        var activeTone by mutableStateOf(StatusBadgeTone.NEUTRAL)
        var resolvedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = activePack) {
                resolvedLook = LocalLinkpointLook.current
                Box(modifier = Modifier.width(320.dp)) {
                    ThemedInlineStatusBanner(
                        message = "Status banner message",
                        tone = activeTone,
                        icon = null,
                        modifier = Modifier.testTag("press_inline_banner"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val pressLook = requireNotNull(resolvedLook)
        for (transparentTone in listOf(StatusBadgeTone.NEUTRAL, StatusBadgeTone.WARNING, StatusBadgeTone.POSITIVE)) {
            composeRule.runOnIdle { activeTone = transparentTone }
            composeRule.waitForIdle()
            val bannerBounds = composeRule.onNodeWithTag("press_inline_banner").getUnclippedBoundsInRoot()
            val textBounds = composeRule.onNodeWithText("Status banner message", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertEquals(
                "Press $transparentTone banner text must align flush at 0.dp horizontal inset",
                0f,
                (textBounds.left - bannerBounds.left).value,
                1.5f,
            )
        }

        for (tintedTone in listOf(StatusBadgeTone.ERROR, StatusBadgeTone.PRIMARY)) {
            composeRule.runOnIdle { activeTone = tintedTone }
            composeRule.waitForIdle()
            val bannerBounds = composeRule.onNodeWithTag("press_inline_banner").getUnclippedBoundsInRoot()
            val textBounds = composeRule.onNodeWithText("Status banner message", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertEquals(
                "Press $tintedTone tinted banner text must keep screenPadding horizontal inset",
                pressLook.densityTokens.screenPadding.value,
                (textBounds.left - bannerBounds.left).value,
                1.5f,
            )
        }

        composeRule.runOnIdle {
            activePack = LayoutPacks.DEFAULT
            activeTone = StatusBadgeTone.NEUTRAL
        }
        composeRule.waitForIdle()
        val defaultLook = requireNotNull(resolvedLook)
        val defaultBannerBounds = composeRule.onNodeWithTag("press_inline_banner").getUnclippedBoundsInRoot()
        val defaultTextBounds = composeRule.onNodeWithText("Status banner message", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Non-Press NEUTRAL banner must retain screenPadding horizontal inset",
            defaultLook.densityTokens.screenPadding.value,
            (defaultTextBounds.left - defaultBannerBounds.left).value,
            1.5f,
        )
    }

    @Test
    fun compactStatePrimitiveCardIsFlushInPressAtLargeFontScaleAndInsetForErrorOrNonPress() {
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        var activeKind by mutableStateOf(StateBlockKind.EMPTY)
        var resolvedLook: ResolvedLook? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                LinkpointTheme(palette = Palettes.byKey("ink"), layout = activePack) {
                    resolvedLook = LocalLinkpointLook.current
                    Box(modifier = Modifier.width(360.dp)) {
                        LinkpointStateBlock(
                            kind = activeKind,
                            surface = StateBlockSurface.CARD,
                            title = "Compact State Title",
                            message = "Compact state body text that spans across the card width to measure inset.",
                            scrollable = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pressEmptyCard = composeRule.onNodeWithTag("linkpoint_state_block_empty").getUnclippedBoundsInRoot()
        val pressEmptyBody = composeRule.onNodeWithText(
            "Compact state body text that spans across the card width to measure inset.",
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        assertTrue(
            "Press compact EMPTY state card must use 0.dp horizontal padding at 1.5x font scale, " +
                "cardLeft=${pressEmptyCard.left.value} bodyLeft=${pressEmptyBody.left.value}",
            abs(pressEmptyBody.left.value - pressEmptyCard.left.value) <= 2f,
        )

        composeRule.runOnIdle { activeKind = StateBlockKind.ERROR }
        composeRule.waitForIdle()
        val pressLook = requireNotNull(resolvedLook)
        val pressErrorCard = composeRule.onNodeWithTag("linkpoint_state_block_error").getUnclippedBoundsInRoot()
        val pressErrorBody = composeRule.onNodeWithText(
            "Compact state body text that spans across the card width to measure inset.",
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        assertTrue(
            "Press compact ERROR state card must retain horizontal cardPadding inset",
            (pressErrorBody.left.value - pressErrorCard.left.value) >= pressLook.densityTokens.cardPadding.value - 2f,
        )

        composeRule.runOnIdle {
            activePack = LayoutPacks.DEFAULT
            activeKind = StateBlockKind.EMPTY
        }
        composeRule.waitForIdle()
        val defaultLook = requireNotNull(resolvedLook)
        val defaultEmptyCard = composeRule.onNodeWithTag("linkpoint_state_block_empty").getUnclippedBoundsInRoot()
        val defaultEmptyBody = composeRule.onNodeWithText(
            "Compact state body text that spans across the card width to measure inset.",
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        assertTrue(
            "Non-Press compact EMPTY state card must retain horizontal cardPadding inset",
            (defaultEmptyBody.left.value - defaultEmptyCard.left.value) >= defaultLook.densityTokens.cardPadding.value - 2f,
        )
    }

    @Test
    fun migratedSearchResultCardAndAvatarBudgetStackAlignFlushInPressAndPreserveDefaultSpacing() {
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        var resolvedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = activePack) {
                resolvedLook = LocalLinkpointLook.current
                Box(modifier = Modifier.width(360.dp)) {
                    SearchResultCard(
                        title = "Editorial Gazette",
                        subtitle = "Traffic: 1,240",
                        actionLabel = "Open",
                        onAction = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val pressCard = composeRule.onNodeWithTag("grid_search_result_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val pressTitle = composeRule.onNodeWithText("Editorial Gazette", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(
            "SearchResultCard content must align flush at 0.dp in Press",
            0f,
            (pressTitle.left - pressCard.left).value,
            1.5f,
        )

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        val defaultLook = requireNotNull(resolvedLook)
        val defaultCard = composeRule.onNodeWithTag("grid_search_result_card").assertIsDisplayed().getUnclippedBoundsInRoot()
        val defaultTitle = composeRule.onNodeWithText("Editorial Gazette", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(
            "SearchResultCard content must retain cardPadding inset in non-Press",
            defaultLook.densityTokens.cardPadding.value,
            (defaultTitle.left - defaultCard.left).value,
            1.5f,
        )
    }

    @Test
    fun avatarQualityBudgetControlsStackFlushInPressAndPreserveSectionSpacingOnDefault() {
        var activePack by mutableStateOf(LayoutPacks.PRESS)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = activePack) {
                Box(
                    modifier = Modifier
                        .width(360.dp)
                        .testTag("budget_host"),
                ) {
                    AvatarQualityBudgetControls(
                        avatarLodFactor = 1.0f,
                        onAvatarLodFactorChange = {},
                        avatarPbrMaterialsMode = AvatarPbrMaterialsMode.MATCH_WORLD,
                        onAvatarPbrMaterialsModeChange = {},
                        avatarDrawDistanceMeters = 64f,
                        onAvatarDrawDistanceMetersChange = {},
                        maxAttachmentsPerAvatar = 38,
                        onMaxAttachmentsPerAvatarChange = {},
                        safetyCeilingActive = false,
                        testTagPrefix = "press_budget",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val hostBounds = composeRule.onNodeWithTag("budget_host").getUnclippedBoundsInRoot()
        val lodSliderPress = composeRule.onNodeWithTag("press_budget_avatar_lod_slider", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val pbrChipPress = composeRule.onNodeWithTag("press_budget_avatar_pbr_mode_match_world", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "AvatarQualityBudgetControls PBR chip must align flush with card host in Press, " +
                "hostLeft=${hostBounds.left.value} chipLeft=${pbrChipPress.left.value}",
            abs(pbrChipPress.left.value - hostBounds.left.value) <= 2f,
        )
        val pressVerticalDistance = pbrChipPress.top.value - lodSliderPress.bottom.value

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultHostBounds = composeRule.onNodeWithTag("budget_host").getUnclippedBoundsInRoot()
        val lodSliderDefault = composeRule.onNodeWithTag("press_budget_avatar_lod_slider", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val pbrChipDefault = composeRule.onNodeWithTag("press_budget_avatar_pbr_mode_match_world", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val defaultCardPadding = LookResolver.densityTokensFor(LayoutPacks.DEFAULT).cardPadding.value
        assertTrue(
            "AvatarQualityBudgetControls PBR chip must retain cardPadding inset in Default, " +
                "hostLeft=${defaultHostBounds.left.value} chipLeft=${pbrChipDefault.left.value}",
            (pbrChipDefault.left.value - defaultHostBounds.left.value) >= defaultCardPadding - 2f,
        )
        val defaultVerticalDistance = pbrChipDefault.top.value - lodSliderDefault.bottom.value
        val expectedSectionSpacing = LookResolver.densityTokensFor(LayoutPacks.DEFAULT).sectionSpacing.value
        assertTrue(
            "Default layout should preserve extra sectionSpacing ($expectedSectionSpacing dp) over Press, " +
                "press=$pressVerticalDistance default=$defaultVerticalDistance",
            defaultVerticalDistance - pressVerticalDistance >= expectedSectionSpacing - 2f,
        )
        assertEquals(6.dp, LookResolver.listSpacingFor(LayoutPacks.PRESS))
    }
}
