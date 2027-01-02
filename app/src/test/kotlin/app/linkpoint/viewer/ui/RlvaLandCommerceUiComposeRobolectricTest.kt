package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelPurchaseSubmissionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class RlvaLandCommerceUiComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000042")
        val _ = host.session.rlva.processCommand(controllerId, "RLVa Collar", command)
        setSessionFlow<List<RlvaRestriction>>(
            host.session,
            "_rlvaRestrictions",
            host.session.rlva.activeRestrictions(),
        )
    }

    private fun sampleForSaleParcel(): ParcelInfo = ParcelInfo(
        localId = 42,
        name = "Emerald Cove",
        description = "Waterfront parcel",
        areaSqm = 1024,
        ownerId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
        maxPrims = 350,
        totalPrims = 12,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.FOR_SALE or ParcelFlags.USE_PASS_LIST,
        salePrice = 500,
        passPrice = 50,
        passHours = 2f,
    )

    @Test
    fun buyLandModalDisablesConfirmAndShowsLocalizedWarningBannerUnderBuyPayAndInteractLocks() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_buy_land_modal_prefs")
        val parcel = sampleForSaleParcel()
        setSessionFlow<Int?>(host.session, "_balance", 5_000)
        setSessionFlow<ParcelInfo?>(host.session, "_parcel", parcel)
        setSessionFlow<EstateCovenantInfo?>(
            host.session,
            "_estateCovenant",
            EstateCovenantInfo(
                covenantId = Messages.NULL_UUID,
                timestamp = 0L,
                estateName = "Emerald Estate",
                estateOwnerId = requireNotNull(parcel.ownerId),
            ),
        )
        host.setRlvaEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                BuyLandModal(
                    host = host,
                    parcel = parcel,
                    onDismiss = {},
                    onStatus = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Unrestricted: confirm button enabled, no RLVa warning banner.
        val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").assertIsEnabled()
        composeRule.onNodeWithTag("buy_land_rlva_warning_banner").assertDoesNotExist()

        val cases = listOf(
            "@buy=n" to FeatureWorldToolsR.string.core_notice_rlva_buy_restricted,
            "@pay=n" to FeatureWorldToolsR.string.core_notice_rlva_pay_restricted,
            "@interact=n" to R.string.core_notice_rlva_interact_restricted,
        )
        for ((command, expectedStringRes) in cases) {
            applyRlvaCommand(host, "@clear")
            applyRlvaCommand(host, command)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("buy_land_rlva_warning_banner")
                .assertIsDisplayed()
                .assertTextContains(app.getString(expectedStringRes), substring = true)
            val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").assertIsNotEnabled()
        }

        // Clearing restrictions removes banner and re-enables confirm.
        applyRlvaCommand(host, "@clear")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("buy_land_rlva_warning_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").assertIsEnabled()
    }

    @Test
    fun buyLandModalSurfacesLocalizedFeedbackWhenBlockedByRlvaAtSubmission() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_buy_land_submit_prefs")
        val parcel = sampleForSaleParcel()
        setSessionFlow<Int?>(host.session, "_balance", 5_000)
        setSessionFlow<ParcelInfo?>(host.session, "_parcel", parcel)
        setSessionFlow<EstateCovenantInfo?>(
            host.session,
            "_estateCovenant",
            EstateCovenantInfo(
                covenantId = Messages.NULL_UUID,
                timestamp = 0L,
                estateName = "Emerald Estate",
                estateOwnerId = requireNotNull(parcel.ownerId),
            ),
        )
        host.setRlvaEnabled(true)

        val statuses = mutableListOf<String>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                BuyLandModal(
                    host = host,
                    parcel = parcel,
                    onDismiss = {},
                    onStatus = { statuses += it },
                )
            }
        }
        composeRule.waitForIdle()

        // Simulate a race where the RLVa lock arrives in RlvaEngine just before the user clicks confirm
        // (before _rlvaRestrictions recomposition disables the button).
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000043")
        val _ = host.session.rlva.processCommand(controllerId, "RLVa Collar", "@buy=n")

        val _ = composeRule.onNodeWithTag("buy_land_confirm_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val expectedMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_buy_restricted)
        val _ = composeRule.onNodeWithTag("buy_land_submission_error")
            .assertIsDisplayed()
            .assertTextContains(expectedMsg, substring = true)
        assertEquals(listOf(expectedMsg), statuses)
    }

    @Test
    fun estateToolsSectionBuyPassDialogDisablesConfirmAndShowsWarningBannerUnderBuyPayAndInteractLocks() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("rlva_estate_buy_pass_prefs")
        val parcel = sampleForSaleParcel()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow<Int?>(host.session, "_balance", 5_000)
        setSessionFlow<ParcelInfo?>(host.session, "_parcel", parcel)
        host.setRlvaEnabled(true)

        val feedbackEvents = mutableListOf<AsyncActionFeedback>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                EstateToolsSection(
                    host = host,
                    parcel = parcel,
                    onFeedback = { feedbackEvents += it },
                )
            }
        }
        composeRule.waitForIdle()

        // Open the Buy Pass confirmation dialog.
        val _ = composeRule.onNodeWithTag("parcel_buy_pass_btn")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("estate_confirm_action_btn").assertIsEnabled()
        composeRule.onNodeWithTag("estate_buy_pass_rlva_warning_banner").assertDoesNotExist()

        val cases = listOf(
            "@buy=n" to FeatureWorldToolsR.string.core_notice_rlva_buy_restricted,
            "@pay=n" to FeatureWorldToolsR.string.core_notice_rlva_pay_restricted,
            "@interact=n" to R.string.core_notice_rlva_interact_restricted,
        )
        for ((command, expectedStringRes) in cases) {
            applyRlvaCommand(host, "@clear")
            applyRlvaCommand(host, command)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("estate_buy_pass_rlva_warning_banner")
                .assertIsDisplayed()
                .assertTextContains(app.getString(expectedStringRes), substring = true)
            val _ = composeRule.onNodeWithTag("estate_confirm_action_btn").assertIsNotEnabled()
        }

        // Clearing restrictions re-enables confirm; simulate lock race on click to verify BlockedByRlva feedback.
        applyRlvaCommand(host, "@clear")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_buy_pass_rlva_warning_banner").assertDoesNotExist()

        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000044")
        val _ = host.session.rlva.processCommand(controllerId, "RLVa Collar", "@pay=n")

        val _ = composeRule.onNodeWithTag("estate_confirm_action_btn").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(
            ParcelPurchaseSubmissionResult.BlockedByRlva(SessionNoticeReason.RlvaPayRestricted),
            host.session.buyParcelPass(),
        )
        val expectedPayMsg = app.getString(FeatureWorldToolsR.string.core_notice_rlva_pay_restricted)
        assertEquals(listOf(AsyncActionFeedback.Error(expectedPayMsg)), feedbackEvents)
    }
}
