package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class ParcelAdminAccessAndPassComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionParcelAndOwner(session: Any, parcel: ParcelInfo?, selfId: UUID) {
        val parcelField = session.javaClass.getDeclaredField("_parcel")
        parcelField.isAccessible = true
        (parcelField.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel

        val agentField = session.javaClass.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)
    }

    @Test
    fun optionsTabExposesTerrainGroupObjectEntryAndShowDirectorySwitches() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val parcel = ParcelInfo(
            localId = 11,
            name = "Creator Sandbox",
            description = "Parcel options test",
            areaSqm = 1024,
            ownerId = ownerId,
            musicUrl = "",
            mediaUrl = "",
            totalPrims = 12,
            maxPrims = 300,
            parcelFlags =
            ParcelFlags.ALLOW_TERRAFORM or
                ParcelFlags.ALLOW_GROUP_OBJECT_ENTRY or
                ParcelFlags.SHOW_DIRECTORY,
        )
        setSessionParcelAndOwner(host.session, parcel, ownerId)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "permissions")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithText("Allow Edit Terrain").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Allow Group Object Entry").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Show Place in Search").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun accessTabDisablesGroupAccessWithoutAssignedGroupAndValidatesPassInputs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val ownerId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val parcel = ParcelInfo(
            localId = 12,
            name = "Solo Venue",
            description = "No group assigned",
            areaSqm = 512,
            ownerId = ownerId,
            musicUrl = "",
            mediaUrl = "",
            totalPrims = 5,
            maxPrims = 150,
            groupId = Messages.NULL_UUID,
            parcelFlags = 0L,
            passPrice = 0,
            passHours = 0f,
        )
        setSessionParcelAndOwner(host.session, parcel, ownerId)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "access")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_pass_card").assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("parcel_access_group_switch")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
            .assertIsNotEnabled()
        val _ = composeRule
            .onNodeWithText(app.getString(R.string.settings_parcel_admin_allow_group_access_no_group))
            .performScrollTo()
            .assertIsDisplayed()

        // Enable Sell Passes with 0 price and 0 hours, then click Apply -> inline validation errors appear.
        val _ = composeRule
            .onNodeWithTag("parcel_pass_sell_switch")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
            .assertIsOn()
        val _ = composeRule
            .onNodeWithTag("parcel_pass_apply")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithText(app.getString(R.string.settings_parcel_admin_pass_price_invalid))
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(app.getString(R.string.settings_parcel_admin_pass_hours_invalid))
            .assertIsDisplayed()

        // Entering valid values clears errors on input change.
        val priceInput = composeRule.onNodeWithTag("parcel_pass_price_input")
        val _ = priceInput.performScrollTo()
        priceInput.performTextClearance()
        priceInput.performTextInput("50")
        val hoursInput = composeRule.onNodeWithTag("parcel_pass_hours_input")
        val _ = hoursInput.performScrollTo()
        hoursInput.performTextClearance()
        hoursInput.performTextInput("2.5")
        composeRule.waitForIdle()

        composeRule
            .onNodeWithText(app.getString(R.string.settings_parcel_admin_pass_price_invalid))
            .assertDoesNotExist()
        composeRule
            .onNodeWithText(app.getString(R.string.settings_parcel_admin_pass_hours_invalid))
            .assertDoesNotExist()
    }

    @Test
    fun accessTabEnablesGroupAccessToggleWhenParcelHasAssignedGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val ownerId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
        val groupId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")
        val parcel = ParcelInfo(
            localId = 13,
            name = "Club Lounge",
            description = "Group venue",
            areaSqm = 2048,
            ownerId = ownerId,
            musicUrl = "",
            mediaUrl = "",
            totalPrims = 80,
            maxPrims = 500,
            groupId = groupId,
            parcelFlags = ParcelFlags.USE_ACCESS_GROUP or ParcelFlags.USE_PASS_LIST,
            passPrice = 100,
            passHours = 4f,
        )
        setSessionParcelAndOwner(host.session, parcel, ownerId)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "access")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = host)
            }
        }

        val _ = composeRule
            .onNodeWithTag("parcel_access_group_switch")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsOn()
        val _ = composeRule
            .onNodeWithTag("parcel_pass_sell_switch")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsOn()
    }
}
