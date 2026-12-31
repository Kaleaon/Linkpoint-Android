package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.LandHoldingsState
import app.linkpoint.core.model.LandRequestError
import app.linkpoint.core.model.LandTierSummary
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.TenantLeaseRecord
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MyLandScreenRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val ownerId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val guildId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val clubId = UUID.fromString("bbbbbbbb-cccc-dddd-eeee-ffffffffffff")

    private fun sampleState(): LandHoldingsState = LandHoldingsState(
        parcels = listOf(
            GroupParcelInfo(
                ownerId = ownerId,
                name = "Coral Cove Beach",
                actualArea = 1024,
                billableArea = 1024,
                globalX = 256_128f,
                globalY = 256_064f,
                globalZ = 22f,
                simName = "Blake Sea",
                productSku = "056",
            ),
            GroupParcelInfo(
                ownerId = ownerId,
                name = "Skyline Workshop",
                actualArea = 512,
                billableArea = 0,
                globalX = 256_210f,
                globalY = 256_044f,
                globalZ = 300f,
                simName = "Caledon Oxbridge",
                productSku = "023",
            ),
        ),
        totalParcelArea = 1536,
        totalBillableArea = 1024,
        tier = LandTierSummary(
            allowedSqm = 4096,
            committedSqm = 2560,
            hasReceivedTier = true,
        ),
        groupContributions = listOf(
            GroupInfo(id = guildId, name = "Builders Guild", acceptNotices = true, contribution = 1024),
            GroupInfo(id = clubId, name = "Bay City Yacht Club", acceptNotices = true, contribution = 512),
        ),
        totalGroupContribution = 1536,
        loading = false,
        complete = true,
        hasReceivedReply = true,
        error = null,
    )

    @Test
    fun rendersTierAllowanceOwnedParcelsAndGroupContributionsWithActions() {
        var refreshClicks = 0
        var teleportedParcel: GroupParcelInfo? = null
        var mappedParcel: GroupParcelInfo? = null
        var openedGroup: GroupInfo? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MyLandScreenContent(
                    state = sampleState(),
                    onRefresh = { refreshClicks++ },
                    onTeleportToParcel = { teleportedParcel = it },
                    onShowParcelOnMap = { mappedParcel = it },
                    onOpenGroupContribution = { openedGroup = it },
                )
            }
        }

        // Tier summary card & tabular values
        val _ = composeRule.onNodeWithTag("my_land_tier_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_tier_percent").assertTextContains("62.5% used")
        val _ = composeRule.onNodeWithTag("my_land_tier_allowed_value").assertTextContains("4,096 m²")
        val _ = composeRule.onNodeWithTag("my_land_tier_current_value").assertTextContains("2,560 m²")
        val _ = composeRule.onNodeWithTag("my_land_tier_available_value").assertTextContains("1,536 m²")

        // Refresh button meets >= 48 dp touch target and triggers callback
        val _ = composeRule.onNodeWithTag("my_land_refresh_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, refreshClicks)

        // Owned parcels render name, region/coords/area, land type badge, and Teleport/Map buttons >= 48 dp
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcel_card_0"))
        val _ = composeRule.onNodeWithText("Coral Cove Beach").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Blake Sea (128, 64, 22) · 1,024 m²").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_parcel_type_0").assertTextContains("Mainland")
        val _ = composeRule.onNodeWithTag("my_land_parcel_teleport_0")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Coral Cove Beach", teleportedParcel?.name)

        val _ = composeRule.onNodeWithTag("my_land_parcel_map_0")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Blake Sea", mappedParcel?.simName)

        // Second parcel displays Estate type badge
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcel_card_1"))
        val _ = composeRule.onNodeWithText("Skyline Workshop").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_parcel_type_1").assertTextContains("Estate")

        // Group contributions render and deep-link to tapped group
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_group_row_0"))
        val _ = composeRule.onNodeWithText("Builders Guild").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("1,024 m² donated").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_group_row_0")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(guildId, openedGroup?.id)
    }

    @Test
    fun parcelSearchFiltersByNameAndRegion() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MyLandScreenContent(
                    state = sampleState(),
                    onRefresh = {},
                    onTeleportToParcel = {},
                    onShowParcelOnMap = {},
                    onOpenGroupContribution = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_search_toggle"))
        val _ = composeRule.onNodeWithTag("my_land_search_toggle").performClick()
        composeRule.onNodeWithTag("my_land_search_input").performTextInput("Caledon")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("my_land_parcels_count").assertTextContains("1")
        val _ = composeRule.onNodeWithText("Skyline Workshop").assertIsDisplayed()
        composeRule.onNodeWithText("Coral Cove Beach").assertDoesNotExist()
    }

    @Test
    fun rendersEmptyStatesAndUnknownTierDashesCleanly() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MyLandScreenContent(
                    state = LandHoldingsState(hasReceivedReply = true, complete = true),
                    onRefresh = {},
                    onTeleportToParcel = {},
                    onShowParcelOnMap = {},
                    onOpenGroupContribution = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("my_land_tier_allowed_value").assertTextContains("—")
        val _ = composeRule.onNodeWithTag("my_land_tier_current_value").assertTextContains("—")
        val _ = composeRule.onNodeWithTag("my_land_tier_available_value").assertTextContains("—")
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcels_empty"))
        val _ = composeRule.onNodeWithTag("my_land_parcels_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_groups_empty"))
        val _ = composeRule.onNodeWithTag("my_land_groups_empty").assertIsDisplayed()
    }

    @Test
    fun rendersTimeoutErrorWithRetryAction() {
        var retried = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MyLandScreenContent(
                    state = LandHoldingsState(
                        loading = false,
                        error = LandRequestError.TimedOut,
                    ),
                    onRefresh = { retried = true },
                    onTeleportToParcel = {},
                    onShowParcelOnMap = {},
                    onOpenGroupContribution = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcels_error"))
        val _ = composeRule.onNodeWithTag("my_land_parcels_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Retry").performClick()
        assertTrue(retried)
    }

    @Test
    fun moreHubDisplaysMyLandAndNavigatesToMyLandScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.fillMaxSize()) {
                    MoreScreen(host = app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_my_land"))
        val _ = composeRule.onNodeWithTag("more_item_my_land")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("my_land_screen_content").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_tier_card").assertIsDisplayed()
    }

    @Test
    fun brutalistLayoutAppliesSquareBadgesCompactDensityAndMinTouchTargets() {
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.BRUTALIST) {
                capturedLook = LocalLinkpointLook.current
                MyLandScreenContent(
                    state = sampleState(),
                    onRefresh = {},
                    onTeleportToParcel = {},
                    onShowParcelOnMap = {},
                    onOpenGroupContribution = {},
                )
            }
        }

        val look = requireNotNull(capturedLook)
        assertEquals(RectangleShape, look.badgeShape)
        assertEquals(RectangleShape, look.cardShape)
        assertNotNull(look.cardBorder)
        assertEquals(1.dp, look.cardBorder?.width)
        assertEquals(8.dp, look.densityTokens.screenPadding)
        assertEquals(8.dp, look.densityTokens.cardPadding)
        assertEquals(4.dp, look.densityTokens.listSpacing)
        assertEquals(6.dp, look.densityTokens.rowVerticalPadding)
        assertEquals(12.dp, look.densityTokens.sectionSpacing)

        // Compact screenPadding (8.dp) places the tier card closer to the root edge than Default (16.dp).
        val listBounds = composeRule.onNodeWithTag("my_land_list").getUnclippedBoundsInRoot()
        val tierCardBounds = composeRule.onNodeWithTag("my_land_tier_card").getUnclippedBoundsInRoot()
        val horizontalInset = tierCardBounds.left - listBounds.left
        assertTrue(
            "Expected Brutalist horizontal screenPadding around 8.dp, got $horizontalInset",
            horizontalInset in 7.dp..9.dp,
        )

        // Progress bar, count pills, and land type badge render cleanly in Brutalist mode.
        val _ = composeRule.onNodeWithTag("my_land_tier_progress").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_refresh_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcels_count"))
        val _ = composeRule.onNodeWithTag("my_land_parcels_count")
            .assertIsDisplayed()
            .assertTextContains("2")
        val _ = composeRule.onNodeWithTag("my_land_search_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcel_card_0"))
        val _ = composeRule.onNodeWithTag("my_land_parcel_type_0")
            .assertIsDisplayed()
            .assertTextContains("Mainland")
        val _ = composeRule.onNodeWithTag("my_land_parcel_teleport_0")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("my_land_parcel_map_0")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Group contributions section preserves >= 48.dp (64.dp minHeight) touch targets under compact padding.
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_groups_count"))
        val _ = composeRule.onNodeWithTag("my_land_groups_count")
            .assertIsDisplayed()
            .assertTextContains("2")
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_group_row_0"))
        val _ = composeRule.onNodeWithTag("my_land_group_row_0")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun brutalistLayoutRendersUnknownTierAndZeroProgressWithoutClipErrors() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.BRUTALIST) {
                MyLandScreenContent(
                    state = LandHoldingsState(
                        tier = LandTierSummary(
                            allowedSqm = 0,
                            committedSqm = 0,
                            hasReceivedTier = false,
                        ),
                        hasReceivedReply = true,
                        complete = true,
                    ),
                    onRefresh = {},
                    onTeleportToParcel = {},
                    onShowParcelOnMap = {},
                    onOpenGroupContribution = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("my_land_tier_progress").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_tier_used_subtitle").assertTextContains("—")
        val _ = composeRule.onNodeWithTag("my_land_tier_allowed_value").assertTextContains("—")
        val _ = composeRule.onNodeWithTag("my_land_tier_current_value").assertTextContains("—")
        val _ = composeRule.onNodeWithTag("my_land_tier_available_value").assertTextContains("—")
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcels_count"))
        val _ = composeRule.onNodeWithTag("my_land_parcels_count").assertTextContains("0")
    }

    @Test
    fun frutigerAeroRendersThemedSurfacesWithTagsTouchTargetsAndNonGlassFallback() {
        var glassEnabled by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    MyLandScreenContent(
                        state = sampleState(),
                        onRefresh = {},
                        onTeleportToParcel = {},
                        onShowParcelOnMap = {},
                        onOpenGroupContribution = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("my_land_parcels_count").assertIsDisplayed().assertTextContains("2")
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcel_card_0"))
        val _ = composeRule.onNodeWithTag("my_land_parcel_card_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_parcel_type_0").assertIsDisplayed().assertTextContains("Mainland")
        val _ = composeRule.onNodeWithTag("my_land_parcel_teleport_0").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("my_land_parcel_map_0").assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_groups_list"))
        val _ = composeRule.onNodeWithTag("my_land_groups_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_group_row_0").assertHeightIsAtLeast(48.dp)

        // Verify clean fallback when glass effects are disabled
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("my_land_groups_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcel_card_0"))
        val _ = composeRule.onNodeWithTag("my_land_parcel_card_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("my_land_parcel_type_0").assertIsDisplayed()
    }

    @Test
    fun myLandCountPillsAdaptAcrossCyberpunkMetroAndPolishedPacks() {
        var layoutPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var observedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = layoutPack) {
                observedLook = LocalLinkpointLook.current
                MyLandScreenContent(
                    state = sampleState(),
                    onRefresh = {},
                    onTeleportToParcel = {},
                    onShowParcelOnMap = {},
                    onOpenGroupContribution = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcels_count"))
        val _ = composeRule.onNodeWithTag("my_land_parcels_count").assertIsDisplayed().assertTextContains("2")
        assertTrue(observedLook?.badgeShape is CutCornerShape)

        composeRule.runOnUiThread { layoutPack = LayoutPacks.METRO }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("my_land_parcels_count").assertIsDisplayed().assertTextContains("2")
        assertEquals(RectangleShape, observedLook?.badgeShape)

        composeRule.runOnUiThread { layoutPack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("my_land_parcels_count").assertIsDisplayed().assertTextContains("2")
        assertTrue(observedLook?.badgeShape is RoundedCornerShape)
    }

    @Test
    fun ownedParcelCardDisplaysAssignedTenantStatusBadgeAndRoutesManageTenantAction() {
        val nowMs = 1_800_000_000_000L
        val assignedTenant = TenantLeaseRecord(
            id = "tenant-coral",
            tenantName = "Maya Resident",
            parcelName = "Coral Cove Beach",
            regionName = "Blake Sea",
            rentAmountLinden = 750,
            billingCycleDays = 7,
            paidThroughUtcMs = nowMs + 5L * 24L * 60L * 60_000L,
            gracePeriodDays = 3,
        )
        var managedParcelName = ""
        var managedLeaseId: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                MyLandScreenContent(
                    state = sampleState(),
                    onRefresh = {},
                    onTeleportToParcel = {},
                    onShowParcelOnMap = {},
                    onOpenGroupContribution = {},
                    tenantLeases = listOf(assignedTenant),
                    nowMs = nowMs,
                    onManageTenant = { parcel, lease ->
                        managedParcelName = parcel.name
                        managedLeaseId = lease?.id
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcel_card_0"))
        val _ = composeRule.onNodeWithTag("my_land_parcel_tenant_badge_0")
            .assertIsDisplayed()
            .assertTextContains("Maya Resident · Active")
        val _ = composeRule.onNodeWithTag("my_land_parcel_manage_tenant_0")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Coral Cove Beach", managedParcelName)
        assertEquals("tenant-coral", managedLeaseId)

        // Unassigned parcel has no tenant badge, and Manage Tenant passes null lease
        val _ = composeRule.onNodeWithTag("my_land_list").performScrollToNode(hasTestTag("my_land_parcel_card_1"))
        composeRule.onNodeWithTag("my_land_parcel_tenant_badge_1").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("my_land_parcel_manage_tenant_1")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Skyline Workshop", managedParcelName)
        assertEquals(null, managedLeaseId)
    }
}
