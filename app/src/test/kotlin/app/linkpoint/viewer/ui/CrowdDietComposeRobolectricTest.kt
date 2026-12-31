package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.CrowdDietCandidate
import app.linkpoint.viewer.CrowdDietPlan
import app.linkpoint.viewer.CrowdDietPreset
import app.linkpoint.viewer.CrowdDietSessionState
import app.linkpoint.viewer.CrowdDietShedItem
import app.linkpoint.viewer.CrowdReadinessLevel
import app.linkpoint.viewer.PreTeleportCrowdAdvisor
import app.linkpoint.viewer.PreTeleportOrigin
import app.linkpoint.viewer.PreTeleportReadinessPrompt
import app.linkpoint.viewer.PreTeleportRequest
import app.linkpoint.viewer.SafeArrivalOverrideState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class CrowdDietComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private companion object {
        const val POINT_SKULL = 2
        const val POINT_SPINE = 9
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleHeavyPlan(preset: CrowdDietPreset = CrowdDietPreset.UNDER_80K_ARC): CrowdDietPlan {
        val candidate = CrowdDietCandidate(
            itemId = UUID.fromString("11111111-0000-4000-8000-000000000001"),
            localId = 10L,
            objectId = UUID.fromString("11111111-0000-4000-8000-000000000001"),
            name = "Feathered Wings",
            pointId = POINT_SPINE,
            pointLabel = "Spine",
            arcScore = 48_000,
            scriptMemoryBytes = 1_024_000L,
            scriptUrls = 1,
            isHud = false,
            isRlvaLocked = false,
        )
        return CrowdDietPlan(
            preset = preset,
            currentArc = 122_000,
            currentScriptMemoryBytes = 1_024_000L,
            projectedArc = 74_000,
            projectedScriptMemoryBytes = 0L,
            estimatedArcSaved = 48_000,
            estimatedScriptMemorySavedBytes = 1_024_000L,
            candidatesToShed = listOf(candidate),
            lockedCandidates = emptyList(),
            allRankedCandidates = listOf(candidate),
            exceedsCrowdThreshold = true,
        )
    }

    @Test
    fun crowdDietCardIdleStateMeetsTouchTargetsAndSwitchesPresets() {
        var selectedPreset: CrowdDietPreset? = null
        var startClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthCrowdDietCard(
                    crowdDietState = CrowdDietSessionState(active = false, preset = CrowdDietPreset.UNDER_80K_ARC),
                    plan = sampleHeavyPlan(),
                    canMutateOutfit = true,
                    isTryOnActive = false,
                    onSelectPreset = { selectedPreset = it },
                    onStartCrowdDiet = { startClicks++ },
                    onRestoreOutfit = {},
                )
            }
        }

        composeRule.onNodeWithTag("avatar_health_crowd_diet_card").assertIsDisplayed()
        composeRule.onNodeWithText("Crowd Diet").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_health_crowd_diet_preset_arc")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("avatar_health_crowd_diet_preset_scripts")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(CrowdDietPreset.TRIM_HEAVY_SCRIPTS, selectedPreset)

        composeRule.onNodeWithTag("avatar_health_crowd_diet_start")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, startClicks)
    }

    @Test
    fun crowdDietCardDisablesStartDuringTryOnSession() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthCrowdDietCard(
                    crowdDietState = CrowdDietSessionState(active = false),
                    plan = sampleHeavyPlan(),
                    canMutateOutfit = true,
                    isTryOnActive = true,
                    onSelectPreset = {},
                    onStartCrowdDiet = {},
                    onRestoreOutfit = {},
                )
            }
        }

        composeRule.onNodeWithTag("avatar_health_crowd_diet_try_on_hint").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_health_crowd_diet_start").assertIsNotEnabled()
    }

    @Test
    fun crowdDietCardActiveStateShowsBadgeAndRestoreButton() {
        var restoreClicks = 0
        val activeState = CrowdDietSessionState(
            active = true,
            shedItems = listOf(
                CrowdDietShedItem(
                    itemId = UUID.randomUUID(),
                    localId = 10L,
                    name = "Feathered Wings",
                    pointId = POINT_SPINE,
                    pointLabel = "Spine",
                    arcScore = 48_000,
                    scriptMemoryBytes = 1_024_000L,
                ),
                CrowdDietShedItem(
                    itemId = UUID.randomUUID(),
                    localId = 11L,
                    name = "Flexi Hair",
                    pointId = POINT_SKULL,
                    pointLabel = "Skull",
                    arcScore = 24_400,
                    scriptMemoryBytes = 512_000L,
                ),
            ),
            estimatedArcSaved = 72_400,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthCrowdDietCard(
                    crowdDietState = activeState,
                    plan = sampleHeavyPlan(),
                    canMutateOutfit = true,
                    isTryOnActive = false,
                    onSelectPreset = {},
                    onStartCrowdDiet = {},
                    onRestoreOutfit = { restoreClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("avatar_health_crowd_diet_active_badge").assertIsDisplayed()
        composeRule.onNodeWithText("Restore Outfit (2)").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_health_crowd_diet_restore")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, restoreClicks)
    }

    @Test
    fun preTeleportReadinessSheetShowsCrowdDietToggleAndTriggersOptIn() {
        var crowdDietEnabled by mutableStateOf(false)
        var safeArrivalClicks = 0
        val prompt = PreTeleportReadinessPrompt(
            request = PreTeleportRequest(
                displayTitle = "Music Fest Arena",
                regionName = "Music Fest Arena",
                x = 128,
                y = 128,
                z = 25,
                origin = PreTeleportOrigin.TELEPORT_SCREEN,
                executeTeleport = {},
            ),
            regionName = "Music Fest Arena",
            displayTitle = "Music Fest Arena",
            x = 128,
            y = 128,
            z = 25,
            agentCount = 52,
            rating = RegionRatingKind.MODERATE,
            crowdLevel = CrowdReadinessLevel.CROWDED,
            deviceTier = DeviceTier.STANDARD,
            thresholds = PreTeleportCrowdAdvisor.thresholdsFor(DeviceTier.STANDARD),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PreTeleportReadinessSheetContent(
                    prompt = prompt,
                    crowdDietPlan = sampleHeavyPlan(),
                    crowdDietEnabled = crowdDietEnabled,
                    onCrowdDietEnabledChange = { crowdDietEnabled = it },
                    onSafeArrival = { safeArrivalClicks++ },
                    onTeleportNormally = {},
                    onSkipAndRetryLater = {},
                    onCancel = {},
                )
            }
        }

        composeRule.onNodeWithTag("pre_teleport_crowd_diet_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("pre_teleport_safe_arrival_button")
            .assertIsDisplayed()
            .performClick()

        assertTrue("Crowd Diet opt-in switch must toggle on", crowdDietEnabled)
        assertEquals(1, safeArrivalClicks)
    }

    @Test
    fun crowdDietBannerAndPriorityQueueRenderAccessibleRestoreAction() {
        var restoreOutfitClicks = 0
        val activeCrowdDiet = CrowdDietSessionState(
            active = true,
            shedItems = listOf(
                CrowdDietShedItem(
                    itemId = UUID.randomUUID(),
                    localId = 10L,
                    name = "Feathered Wings",
                    pointId = POINT_SPINE,
                    pointLabel = "Spine",
                    arcScore = 72_400,
                    scriptMemoryBytes = 0L,
                ),
            ),
            estimatedArcSaved = 72_400,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CrowdDietHudBanner(
                    crowdDietState = activeCrowdDiet,
                    onRestoreOutfit = { restoreOutfitClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_crowd_diet_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Crowd Diet active").assertIsDisplayed()
        composeRule.onNodeWithTag("world_crowd_diet_restore_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, restoreOutfitClicks)

        assertEquals(
            TopCenterBannerKind.CROWD_DIET,
            WorldHudBannerQueue.selectHighestPriority(crowdDietActive = true),
        )
        assertEquals(
            TopCenterBannerKind.SAFE_ARRIVAL,
            WorldHudBannerQueue.selectHighestPriority(
                safeArrivalActive = true,
                crowdDietActive = true,
            ),
        )
    }

    @Test
    fun combinedSafeArrivalHudBannerOffersBothRestoreOutfitAndRestoreVisuals() {
        var restoreOutfitClicks = 0
        var restoreVisualsClicks = 0
        val activeCrowdDiet = CrowdDietSessionState(
            active = true,
            shedItems = listOf(
                CrowdDietShedItem(
                    itemId = UUID.randomUUID(),
                    localId = 10L,
                    name = "Feathered Wings",
                    pointId = POINT_SPINE,
                    pointLabel = "Spine",
                    arcScore = 72_400,
                    scriptMemoryBytes = 0L,
                ),
            ),
            estimatedArcSaved = 72_400,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SafeArrivalHudBanner(
                    safeArrivalState = SafeArrivalOverrideState(
                        active = true,
                        targetRegionName = "Music Fest Arena",
                    ),
                    onRestoreNormalVisuals = { restoreVisualsClicks++ },
                    crowdDietState = activeCrowdDiet,
                    onRestoreCrowdDietOutfit = { restoreOutfitClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("world_safe_arrival_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("world_safe_arrival_restore_outfit_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.onNodeWithTag("world_safe_arrival_restore_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, restoreOutfitClicks)
        assertEquals(1, restoreVisualsClicks)
    }

    @Test
    fun crowdDietCardActiveStateDisablesRestoreAndShowsWarningDuringTryOn() {
        var restoreClicks = 0
        val activeState = CrowdDietSessionState(
            active = true,
            shedItems = listOf(
                CrowdDietShedItem(
                    itemId = UUID.randomUUID(),
                    localId = 10L,
                    name = "Feathered Wings",
                    pointId = POINT_SPINE,
                    pointLabel = "Spine",
                    arcScore = 48_000,
                    scriptMemoryBytes = 1_024_000L,
                ),
            ),
            estimatedArcSaved = 48_000,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthCrowdDietCard(
                    crowdDietState = activeState,
                    plan = sampleHeavyPlan(),
                    canMutateOutfit = true,
                    isTryOnActive = true,
                    onSelectPreset = {},
                    onStartCrowdDiet = {},
                    onRestoreOutfit = { restoreClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("avatar_health_crowd_diet_try_on_hint").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("avatar_health_crowd_diet_restore").assertIsNotEnabled()
        assertEquals(0, restoreClicks)
    }

    @Test
    fun crowdDietAndSafeArrivalBannersDisableRestoreOutfitDuringTryOn() {
        val activeCrowdDiet = CrowdDietSessionState(
            active = true,
            shedItems = listOf(
                CrowdDietShedItem(
                    itemId = UUID.randomUUID(),
                    localId = 10L,
                    name = "Feathered Wings",
                    pointId = POINT_SPINE,
                    pointLabel = "Spine",
                    arcScore = 72_400,
                    scriptMemoryBytes = 0L,
                ),
            ),
            estimatedArcSaved = 72_400,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CrowdDietHudBanner(
                    crowdDietState = activeCrowdDiet,
                    isTryOnActive = true,
                    onRestoreOutfit = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_crowd_diet_restore_button").assertIsNotEnabled()
    }

    @Test
    fun safeArrivalBannerDisablesCrowdDietRestoreOutfitDuringTryOn() {
        val activeCrowdDiet = CrowdDietSessionState(
            active = true,
            shedItems = listOf(
                CrowdDietShedItem(
                    itemId = UUID.randomUUID(),
                    localId = 10L,
                    name = "Feathered Wings",
                    pointId = POINT_SPINE,
                    pointLabel = "Spine",
                    arcScore = 72_400,
                    scriptMemoryBytes = 0L,
                ),
            ),
            estimatedArcSaved = 72_400,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SafeArrivalHudBanner(
                    safeArrivalState = SafeArrivalOverrideState(
                        active = true,
                        targetRegionName = "Music Fest Arena",
                    ),
                    onRestoreNormalVisuals = {},
                    crowdDietState = activeCrowdDiet,
                    isTryOnActive = true,
                    onRestoreCrowdDietOutfit = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_safe_arrival_restore_outfit_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_safe_arrival_restore_button").assertIsEnabled()
    }
}
