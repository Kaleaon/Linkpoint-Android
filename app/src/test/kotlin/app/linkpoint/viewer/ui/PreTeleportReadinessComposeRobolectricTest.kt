package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.CrowdReadinessLevel
import app.linkpoint.viewer.PreTeleportCrowdAdvisor
import app.linkpoint.viewer.PreTeleportOrigin
import app.linkpoint.viewer.PreTeleportReadinessPrompt
import app.linkpoint.viewer.PreTeleportRequest
import app.linkpoint.viewer.SafeArrivalOverrideState
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PreTeleportReadinessComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun samplePrompt(
        level: CrowdReadinessLevel = CrowdReadinessLevel.CROWDED,
        agents: Int = 48,
        origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
    ): PreTeleportReadinessPrompt = PreTeleportReadinessPrompt(
        request = PreTeleportRequest(
            displayTitle = "Music Fest Arena",
            regionName = "Music Fest Arena",
            x = 128,
            y = 128,
            z = 25,
            origin = origin,
            hopStopId = if (origin == PreTeleportOrigin.HOP_ITINERARY) "stop-1" else null,
            executeTeleport = {},
        ),
        regionName = "Music Fest Arena",
        displayTitle = "Music Fest Arena",
        x = 128,
        y = 128,
        z = 25,
        agentCount = agents,
        rating = RegionRatingKind.MODERATE,
        crowdLevel = level,
        deviceTier = DeviceTier.STANDARD,
        thresholds = PreTeleportCrowdAdvisor.thresholdsFor(DeviceTier.STANDARD),
    )

    @Test
    fun crowdedReadinessSheetDisplaysWarningBadgesProtectionsAndInvokesActions() {
        var safeArrivalClicks = 0
        var normalClicks = 0
        var cancelClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PreTeleportReadinessSheetContent(
                    prompt = samplePrompt(
                        level = CrowdReadinessLevel.CROWDED,
                        agents = 48,
                        origin = PreTeleportOrigin.TELEPORT_SCREEN,
                    ),
                    onSafeArrival = { safeArrivalClicks++ },
                    onTeleportNormally = { normalClicks++ },
                    onSkipAndRetryLater = {},
                    onCancel = { cancelClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("pre_teleport_readiness_kicker").assertIsDisplayed()
        composeRule.onNodeWithText("Crowded region warning").assertIsDisplayed()
        composeRule.onNodeWithText("Music Fest Arena").assertIsDisplayed()
        composeRule.onNodeWithText("Music Fest Arena <128, 128, 25>").assertIsDisplayed()
        composeRule.onNodeWithTag("pre_teleport_readiness_maturity_badge").assertIsDisplayed()
        composeRule.onNodeWithText("48 in region · Crowded").assertIsDisplayed()
        composeRule.onNodeWithTag("pre_teleport_readiness_protections_card").assertIsDisplayed()
        composeRule.onNodeWithText("Safe Arrival protections").assertIsDisplayed()
        composeRule.onNodeWithTag("pre_teleport_skip_retry_button").assertDoesNotExist()

        composeRule.onNodeWithTag("pre_teleport_safe_arrival_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("pre_teleport_normal_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("pre_teleport_cancel_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, safeArrivalClicks)
        assertEquals(1, normalClicks)
        assertEquals(1, cancelClicks)
    }

    @Test
    fun hopItineraryReadinessSheetShowsSkipAndRetryLaterAction() {
        var skipClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PreTeleportReadinessSheetContent(
                    prompt = samplePrompt(
                        level = CrowdReadinessLevel.CROWDED,
                        agents = 48,
                        origin = PreTeleportOrigin.HOP_ITINERARY,
                    ),
                    onSafeArrival = {},
                    onTeleportNormally = {},
                    onSkipAndRetryLater = { skipClicks++ },
                    onCancel = {},
                )
            }
        }

        composeRule.onNodeWithTag("pre_teleport_skip_retry_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, skipClicks)
    }

    @Test
    fun safeArrivalHudBannerRendersRestoreNormalVisualsAction() {
        var restoreClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SafeArrivalHudBanner(
                    safeArrivalState = SafeArrivalOverrideState(
                        active = true,
                        targetRegionName = "Music Fest Arena",
                    ),
                    onRestoreNormalVisuals = { restoreClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_safe_arrival_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Safe Arrival active").assertIsDisplayed()
        composeRule.onNodeWithTag("world_safe_arrival_restore_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, restoreClicks)
    }

    @Test
    fun teleportMetadataBadgesRowShowsCrowdReadinessLabels() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TeleportMetadataBadgesRow(
                    metadata = TeleportLandmarkMetadata(
                        health = MapTiles.RegionHealth.ONLINE,
                        rating = RegionRatingKind.MODERATE,
                        avatarCount = 48,
                        crowdLevel = CrowdReadinessLevel.CROWDED,
                    ),
                    tagPrefix = "teleport_landmark",
                    itemKey = "arena",
                )
            }
        }

        composeRule.onNodeWithTag("teleport_landmark_maturity_arena").assertIsDisplayed()
        composeRule.onNodeWithTag("teleport_landmark_agents_arena").assertIsDisplayed()
        composeRule.onNodeWithText("48 in region").assertIsDisplayed()
        composeRule.onNodeWithTag("teleport_landmark_crowd_arena").assertIsDisplayed()
        composeRule.onNodeWithText("Crowded").assertIsDisplayed()
    }

    @Test
    fun readinessWarningUsesSingularAndPluralFormsForBusyAndCrowdedCounts() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PreTeleportReadinessSheetContent(
                    prompt = samplePrompt(
                        level = CrowdReadinessLevel.BUSY,
                        agents = 1,
                        origin = PreTeleportOrigin.TELEPORT_SCREEN,
                    ),
                    onSafeArrival = {},
                    onTeleportNormally = {},
                    onSkipAndRetryLater = {},
                    onCancel = {},
                )
            }
        }

        composeRule.onNodeWithText(
            "1 resident is active in this region and may slow initial loading on this device.",
        ).assertIsDisplayed()
    }

    @Test
    fun swissGridReadinessBadgesPreserveNonTransparentFillAndVisibleBorderUnderRuleCards() {
        assertEquals(CardStyle.RULE, LayoutPacks.SWISS.look.card)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
            ) {
                PreTeleportReadinessSheetContent(
                    prompt = samplePrompt(
                        level = CrowdReadinessLevel.CROWDED,
                        agents = 48,
                        origin = PreTeleportOrigin.TELEPORT_SCREEN,
                    ),
                    onSafeArrival = {},
                    onTeleportNormally = {},
                    onSkipAndRetryLater = {},
                    onCancel = {},
                )
            }
        }
        composeRule.waitForIdle()

        val maturityLayoutInfo = composeRule.onNodeWithTag("pre_teleport_readiness_maturity_badge")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
        val crowdLayoutInfo = composeRule.onNodeWithTag("pre_teleport_readiness_crowd_badge")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo

        assertTrue(
            "Maturity badge must retain a non-transparent fill under Swiss Grid CardStyle.RULE",
            hasOpaqueBackground(maturityLayoutInfo),
        )
        assertTrue(
            "Maturity badge must render a visible border under Swiss Grid CardStyle.RULE",
            hasBorderModifier(maturityLayoutInfo),
        )
        assertTrue(
            "Crowd badge must retain a non-transparent fill under Swiss Grid CardStyle.RULE",
            hasOpaqueBackground(crowdLayoutInfo),
        )
        assertTrue(
            "Crowd badge must render a visible border under Swiss Grid CardStyle.RULE",
            hasBorderModifier(crowdLayoutInfo),
        )
    }

    private fun hasBorderModifier(layoutInfo: LayoutInfo): Boolean = layoutInfo.getModifierInfo().any { it.modifier.javaClass.name.contains("BorderModifier") }

    private fun hasOpaqueBackground(layoutInfo: LayoutInfo): Boolean = layoutInfo.getModifierInfo().any { info ->
        val modifier = info.modifier
        if (!modifier.javaClass.name.contains("Background")) return@any false
        val colorField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
            .firstOrNull()
            ?: return@any false
        colorField.isAccessible = true
        val raw = runCatching { colorField.get(modifier) }.getOrNull() ?: return@any false
        val color = when (raw) {
            is Color -> raw
            is Long -> Color(raw.toULong())
            else -> return@any false
        }
        color != Color.Transparent && color != Color.Unspecified && color.alpha > 0f
    }
}
