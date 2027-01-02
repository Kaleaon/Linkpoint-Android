package app.linkpoint.viewer.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ParcelStatusQuickSheet
import app.linkpoint.viewer.ui.components.TopBarLocationCluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TopBarLocationClusterAndSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun restrictedAhernSnapshot(hideLocation: Boolean = false): ParcelStatusSnapshot = ParcelStatusSnapshot.from(
        region = RegionInfo(name = "Ahern", access = 21, handle = 1L),
        parcel = ParcelInfo(
            localId = 1,
            name = "Ahern Welcome Plaza",
            description = "",
            areaSqm = 1024,
            ownerId = null,
            maxPrims = 300,
            totalPrims = 50,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = 0L, // NO_FLY, NO_BUILD, NO_SCRIPTS, NO_VOICE all active
        ),
        agentPosition = Vec3(128f, 128f, 24f),
        hideLocation = hideLocation,
        isConnected = true,
    )

    @Test
    fun topBarLocationClusterRendersMaturityParcelRestrictionsAndHandlesTap() {
        var tapped = false
        val snapshot = restrictedAhernSnapshot()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                Surface {
                    TopBarLocationCluster(
                        snapshot = snapshot,
                        titleText = "Ahern",
                        fallbackSubtitle = "Resident",
                        onClick = { tapped = true },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("top_bar_location_cluster")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("top_bar_maturity_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionContains("Moderate", substring = true)
        val _ = composeRule.onNodeWithText("Ahern", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("top_bar_parcel_name", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("Ahern Welcome Plaza")
        val _ = composeRule.onNodeWithTag("top_bar_restriction_icon_no_fly", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("top_bar_restriction_icon_no_build", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("top_bar_restriction_icon_no_scripts", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("top_bar_restriction_overflow", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("+1")

        val _ = composeRule.onNodeWithTag("top_bar_location_cluster").performClick()
        assertTrue(tapped)
    }

    @Test
    fun topBarLocationClusterHidesParcelMaturityAndRestrictionsWhenLocationHidden() {
        val snapshot = restrictedAhernSnapshot(hideLocation = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                Surface {
                    TopBarLocationCluster(
                        snapshot = snapshot,
                        titleText = "Location Hidden",
                        fallbackSubtitle = "Resident",
                        onClick = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("top_bar_location_cluster").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Location Hidden", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("top_bar_maturity_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("top_bar_parcel_name", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("top_bar_restriction_overflow", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun parcelStatusQuickSheetShowsAllRestrictionsAndInvokesActions() {
        val snapshot = restrictedAhernSnapshot()
        var aboutLandTapped = false
        var copiedSlurl: String? = null
        var addLandmarkTapped = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                ParcelStatusQuickSheet(
                    snapshot = snapshot,
                    onDismiss = {},
                    onAboutLand = { aboutLandTapped = true },
                    onCopySlurl = { copiedSlurl = it },
                    onAddLandmark = { addLandmarkTapped = true },
                )
            }
        }

        val _ = composeRule.onNodeWithText("Ahern Welcome Plaza").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_status_sheet_subtitle")
            .assertIsDisplayed()
            .assertTextEquals("Ahern (128, 128, 24)")
        val _ = composeRule.onNodeWithTag("parcel_status_sheet_maturity_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_status_restriction_no_fly").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_status_restriction_no_build").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_status_restriction_no_scripts").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_status_restriction_no_voice").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("parcel_status_action_about_land")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertTrue(aboutLandTapped)

        val _ = composeRule.onNodeWithTag("parcel_status_action_copy_slurl")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertEquals("secondlife://Ahern/128/128/24", copiedSlurl)

        val _ = composeRule.onNodeWithTag("parcel_status_action_add_landmark")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertTrue(addLandmarkTapped)
    }

    @Test
    fun parcelStatusQuickSheetMasksLocationAndDisablesSharingWhenHidden() {
        val snapshot = restrictedAhernSnapshot(hideLocation = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                ParcelStatusQuickSheet(
                    snapshot = snapshot,
                    onDismiss = {},
                    onAboutLand = {},
                    onCopySlurl = {},
                    onAddLandmark = {},
                )
            }
        }

        val _ = composeRule.onNodeWithText("Location Hidden").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_status_sheet_subtitle").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_status_sheet_maturity_pill").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_status_location_hidden_note").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_status_action_about_land").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("parcel_status_action_copy_slurl").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("parcel_status_action_add_landmark").assertIsNotEnabled()
    }

    @Test
    fun topBarLocationClusterRendersMaturityBadgeUnderBrutalistLayout() {
        var tapped = false
        val snapshot = restrictedAhernSnapshot()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("midnight"),
                layout = LayoutPacks.BRUTALIST,
            ) {
                Surface {
                    TopBarLocationCluster(
                        snapshot = snapshot,
                        titleText = "Ahern",
                        fallbackSubtitle = "Resident",
                        onClick = { tapped = true },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("top_bar_location_cluster")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("top_bar_maturity_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertWidthIsAtLeast(18.dp)
            .assertHeightIsAtLeast(18.dp)
            .assertContentDescriptionContains("Moderate", substring = true)
        val _ = composeRule.onNodeWithText("M", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ahern", useUnmergedTree = true).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("top_bar_location_cluster").performClick()
        assertTrue(tapped)
    }

    @Test
    fun parcelStatusQuickSheetUsesThemedSectionTitleWithMetroHeadingStyling() {
        val snapshot = restrictedAhernSnapshot()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("midnight"),
                layout = LayoutPacks.byKey("metro"),
            ) {
                ParcelStatusQuickSheet(
                    snapshot = snapshot,
                    onDismiss = {},
                    onAboutLand = {},
                    onCopySlurl = {},
                    onAddLandmark = {},
                )
            }
        }
        composeRule.waitForIdle()

        val headingNode = composeRule.onNodeWithTag("parcel_status_restrictions_heading")
            .assertIsDisplayed()
            .assertTextEquals("parcel restrictions")
            .fetchSemanticsNode()
        assertTrue(
            "Expected restrictions heading to expose Heading semantics via ThemedSectionTitle",
            headingNode.config.getOrNull(SemanticsProperties.Heading) != null,
        )
        val _ = composeRule.onNodeWithTag("section_title_metro_bar", useUnmergedTree = true)
            .assertIsDisplayed()

        val layouts = mutableListOf<TextLayoutResult>()
        val getLayout = headingNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertTrue("Expected text layout action on restrictions heading", getLayout != null)
        val _ = getLayout?.action?.invoke(layouts)
        assertTrue("Expected at least one TextLayoutResult", layouts.isNotEmpty())
        assertEquals(
            "Expected Metro HeadStyle.PIVOT Light font weight on restrictions heading",
            FontWeight.Light,
            layouts.first().layoutInput.style.fontWeight,
        )
    }
}
