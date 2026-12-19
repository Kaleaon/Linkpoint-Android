package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class, qualifiers = "w480dp-h1400dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecentPeopleScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val kiraId = UUID.fromString("00000000-0000-0000-0000-000000000101")
    private val daxId = UUID.fromString("00000000-0000-0000-0000-000000000102")
    private val soraId = UUID.fromString("00000000-0000-0000-0000-000000000103")

    @Test
    fun peopleHubShowsFiveTabsWithRecentCountAndRoutesToRecentScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 120_000L),
                RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.LEFT_REGION, now - 360_000L),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PeopleHubScreen(app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("people_hub_tab_friends").assertExists()
        val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").assertExists()
        val _ = composeRule.onNodeWithTag("people_hub_tab_groups").assertExists()
        val _ = composeRule.onNodeWithTag("people_hub_tab_recent")
            .assertExists()
            .assertTextContains("Recent (2)", substring = true)
        val _ = composeRule.onNodeWithTag("people_hub_tab_contacts").assertExists()

        val _ = composeRule.onNodeWithTag("people_hub_tab_recent").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("recent_people_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$daxId").assertIsDisplayed()
    }

    @Test
    fun recentScreenFiltersBySourceSearchesAndMeetsTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
                RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.LEFT_REGION, now - 120_000L),
                RecentPerson(soraId, "Sora Lin", RecentInteractionSource.IM, now - 180_000L),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RecentPeopleScreen(app.host)
            }
        }

        // Row trailing IM and Profile buttons meet 48dp minimum touch target
        val _ = composeRule.onNodeWithTag("recent_person_im_$kiraId")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("recent_person_profile_$kiraId")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Filter by IM
        val _ = composeRule.onNodeWithTag("recent_people_filter_im").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_$soraId").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_person_row_$kiraId").assertDoesNotExist()
        composeRule.onNodeWithTag("recent_person_row_$daxId").assertDoesNotExist()

        // Filter by Nearby includes LEFT_REGION
        val _ = composeRule.onNodeWithTag("recent_people_filter_nearby").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_$daxId").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_person_row_$soraId").assertDoesNotExist()

        // Reset to All and search by name
        val _ = composeRule.onNodeWithTag("recent_people_filter_all").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("recent_people_search_input").performTextInput("Kira")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_person_row_$daxId").assertDoesNotExist()
    }

    @Test
    fun tappingRecentResidentOpensDetailPanelWithActionsAndClearConfirmationWorks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RecentPeopleScreen(app.host)
            }
        }

        // Open detail sheet for non-friend Kira Vance
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("recent_person_detail_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_detail_im_$kiraId").assertExists()
        val _ = composeRule.onNodeWithTag("recent_detail_profile_$kiraId").assertExists()
        val _ = composeRule.onNodeWithTag("recent_detail_add_friend_$kiraId").assertExists()
        val _ = composeRule.onNodeWithTag("recent_detail_offer_tp_$kiraId").assertExists()
        val _ = composeRule.onNodeWithTag("recent_detail_save_contact_$kiraId").assertExists()
        val _ = composeRule.onNodeWithTag("recent_detail_block_$kiraId").assertExists()
        val _ = composeRule.onNodeWithTag("recent_detail_report_abuse_$kiraId").assertExists()

        // Save Contact from detail sheet
        val _ = composeRule.onNodeWithTag("recent_detail_save_contact_$kiraId")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(app.host.contacts.value.any { it.id == kiraId.toString() && it.name == "Kira Vance" })

        // Message closes sheet and sets IM target
        val _ = composeRule.onNodeWithTag("recent_detail_im_$kiraId")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(kiraId to "Kira Vance", app.host.imTarget.value)

        // Clear Recent shows confirmation dialog and clears session + storage
        val _ = composeRule.onNodeWithTag("recent_people_clear_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_people_clear_confirm_btn").performClick()
        composeRule.waitForIdle()
        assertTrue(app.host.session.recentPeople.value.isEmpty())
        assertTrue(app.host.prefs.loadRecentPeople(app.host.activeAccountKey()).isEmpty())
    }

    @Test
    fun prefsPersistsRecentPeoplePerAccountAndIsRegisteredInPrefsKeyRegistry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scopeA = "agni:alice_resident"
        val scopeB = "agni:bob_resident"
        val entries = listOf(
            RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, 5_000L),
            RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.IM, 8_000L),
        )

        app.host.prefs.saveRecentPeople(scopeA, entries)
        val loadedA = app.host.prefs.loadRecentPeople(scopeA)
        assertEquals(listOf(daxId, kiraId), loadedA.map { it.id })
        assertTrue(app.host.prefs.loadRecentPeople(scopeB).isEmpty())

        app.host.prefs.clearRecentPeople(scopeA)
        assertTrue(app.host.prefs.loadRecentPeople(scopeA).isEmpty())

        assertNotNull(PrefsKeyRegistry.resolve("${Prefs.KEY_RECENT_PEOPLE_V1_PREFIX}test_scope"))
    }

    @Test
    fun filteredEmptyStateExposesResetFiltersActionThatRestoresAllResidents() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
                RecentPerson(soraId, "Sora Lin", RecentInteractionSource.IM, now - 180_000L),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RecentPeopleScreen(app.host)
            }
        }

        // Apply both source filter and non-matching search query
        val _ = composeRule.onNodeWithTag("recent_people_filter_im").performClick()
        composeRule.onNodeWithTag("recent_people_search_input").performTextInput("NoSuchResident")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("recent_people_empty_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Both filter and search query are reset, restoring all residents
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$soraId").assertIsDisplayed()
    }
}
