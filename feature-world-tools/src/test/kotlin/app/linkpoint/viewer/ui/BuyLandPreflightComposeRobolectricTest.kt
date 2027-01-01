package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.economy.LandPreflightClient
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.LandMembershipUpgradeInfo
import app.linkpoint.core.model.LandPreflightResult
import app.linkpoint.core.model.LandPreflightState
import app.linkpoint.core.model.LandUseImpactInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w840dp-h1200dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuyLandPreflightComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.commerce_buy_land_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun sampleParcel(areaSqm: Int = 4096, salePrice: Int = 12_500): ParcelInfo = ParcelInfo(
        localId = 14,
        name = "Sunset Cove",
        description = "Mainland waterfront parcel",
        areaSqm = areaSqm,
        ownerId = UUID.randomUUID(),
        maxPrims = 1406,
        totalPrims = 120,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.FOR_SALE,
        salePrice = salePrice,
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun configureHostForLandPurchase(
        gridKey: String,
        balance: Int = 20_000,
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("buy_land_preflight_$gridKey", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        host.prefs.gridKey = gridKey
        setSessionFlow<Int?>(host.session, "_balance", balance)
        setSessionFlow<EstateCovenantInfo?>(
            host.session,
            "_estateCovenant",
            EstateCovenantInfo(
                covenantId = Messages.NULL_UUID,
                estateName = "Mainland",
                estateOwnerId = Messages.NULL_UUID,
                timestamp = 0,
            ),
        )
        setSessionFlow<List<GroupInfo>>(
            host.session,
            "_groups",
            listOf(
                GroupInfo(
                    id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-111111111111"),
                    name = "Sunset Builders",
                    acceptNotices = true,
                    powers = GroupPowers.GP_LAND_DEED,
                ),
            ),
        )
        return host
    }

    @Test
    fun tierIncreaseRequiresExplicitAckAndTogglingToGroupRerunsPreflight() {
        val host = configureHostForLandPurchase(gridKey = Grid.AGNI.key)
        val recordedBillableAreas = mutableListOf<Int>()
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BuyLandModal(
                        host = host,
                        parcel = sampleParcel(areaSqm = 4096, salePrice = 12_500),
                        onDismiss = {},
                        onStatus = {},
                        preflightLoader = { billableArea, _, _, _ ->
                            recordedBillableAreas += billableArea
                            if (billableArea > 0) {
                                LandPreflightState.Ready(
                                    LandPreflightResult(
                                        landUse = LandUseImpactInfo(
                                            upgradeRequired = true,
                                            action = "New Monthly Tier: 4,096 m² ($22.00 USD / mo)",
                                        ),
                                    ),
                                )
                            } else {
                                LandPreflightState.Ready(
                                    LandPreflightResult(
                                        landUse = LandUseImpactInfo(
                                            upgradeRequired = false,
                                            action = "No change to monthly land use fee.",
                                        ),
                                    ),
                                )
                            }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Initial open on AGNI runs preflight once with parcel area
            assertEquals(listOf(4096), recordedBillableAreas)
            val _ = composeRule.onNodeWithTag("buy_land_preflight_tier_increase").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("buy_land_tier_ack_checkbox").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").performScrollTo().assertIsNotEnabled()

            // Checking acknowledgment enables Confirm Purchase
            val _ = composeRule.onNodeWithTag("buy_land_tier_ack_checkbox").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").performScrollTo().assertIsEnabled()

            // Switching to Buy for Group re-runs preflight with billableArea = 0 and shows No Monthly Fee Increase
            val _ = composeRule.onNodeWithTag("buy_land_mode_group").performScrollTo().assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("buy_land_group_selector").performScrollTo().assertIsDisplayed()
            assertEquals(listOf(4096, 0), recordedBillableAreas)
            val _ = composeRule.onNodeWithTag("buy_land_preflight_no_change").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").performScrollTo().assertIsEnabled()
        } finally {
            host.close()
        }
    }

    @Test
    fun membershipUpgradeBlocksConfirmationAndDisplaysHttpsUpgradeAction() {
        val host = configureHostForLandPurchase(gridKey = Grid.AGNI.key)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BuyLandModal(
                        host = host,
                        parcel = sampleParcel(),
                        onDismiss = {},
                        onStatus = {},
                        preflightLoader = { _, _, _, _ ->
                            LandPreflightState.Ready(
                                LandPreflightResult(
                                    membership = LandMembershipUpgradeInfo(
                                        upgradeRequired = true,
                                        action = "Upgrade to Premium to own mainland.",
                                        planLabels = listOf("Premium", "Premium Plus"),
                                        upgradeUrl = LandPreflightClient.DEFAULT_SECOND_LIFE_MEMBERSHIP_URL,
                                    ),
                                ),
                            )
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("buy_land_preflight_membership_blocker").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Upgrade to Premium to own mainland.").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("buy_land_membership_upgrade_btn").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").performScrollTo().assertIsNotEnabled()
        } finally {
            host.close()
        }
    }

    @Test
    fun preflightErrorShowsRetryBannerAndRecoversWhenRetried() {
        val host = configureHostForLandPurchase(gridKey = Grid.AGNI.key)
        var attempts = 0
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BuyLandModal(
                        host = host,
                        parcel = sampleParcel(),
                        onDismiss = {},
                        onStatus = {},
                        preflightLoader = { _, _, _, _ ->
                            attempts++
                            if (attempts == 1) {
                                LandPreflightState.Error("Billing service timed out")
                            } else {
                                LandPreflightState.Ready(
                                    LandPreflightResult(
                                        landUse = LandUseImpactInfo(upgradeRequired = false),
                                    ),
                                )
                            }
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            assertEquals(1, attempts)
            val _ = composeRule.onNodeWithTag("buy_land_preflight_error").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("buy_land_preflight_retry_btn").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").performScrollTo().assertIsNotEnabled()

            // Tapping Retry re-runs preflight and enables Confirm Purchase on success
            val _ = composeRule.onNodeWithTag("buy_land_preflight_retry_btn").performScrollTo().performClick()
            composeRule.waitForIdle()

            assertEquals(2, attempts)
            val _ = composeRule.onNodeWithTag("buy_land_preflight_no_change").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").performScrollTo().assertIsEnabled()
        } finally {
            host.close()
        }
    }

    @Test
    fun emptyHelperUriSkipsPreflightHidesCardAndAllowsLocalConfirmation() {
        val host = configureHostForLandPurchase(gridKey = Grid.OSGRID.key)
        var calls = 0
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BuyLandModal(
                        host = host,
                        parcel = sampleParcel(),
                        onDismiss = {},
                        onStatus = {},
                        preflightLoader = { _, _, _, _ ->
                            calls++
                            LandPreflightState.Error("Should not be called")
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            assertEquals(0, calls)
            composeRule.onNodeWithTag("buy_land_tier_impact_section").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").performScrollTo().assertIsEnabled()
        } finally {
            host.close()
        }
    }
}
