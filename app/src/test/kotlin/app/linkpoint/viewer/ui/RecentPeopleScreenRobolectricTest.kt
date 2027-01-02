package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.CacheOperationState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.clearRecentPeople
import app.linkpoint.viewer.data.loadRecentPeople
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.data.saveRecentPeople
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecentPeopleScreenRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    @Test
    fun controlsExposeSearchLabelSelectableGroupAndSortDropdownSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
                RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.IM, now - 120_000L),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RecentPeopleScreen(app.host)
            }
        }

        val expectedSearchLabel = app.getString(R.string.social_recent_search_placeholder)
        val expectedCollapsed = app.getString(UiComponentsR.string.a11y_state_collapsed)
        val expectedExpanded = app.getString(UiComponentsR.string.a11y_state_expanded)

        // 1. Search input exposes persistent ContentDescription before and after text entry
        val searchNode = composeRule.onNodeWithTag("recent_people_search_input")
        val _ = searchNode.assertContentDescriptionContains(expectedSearchLabel)
        searchNode.performTextInput("Kira")
        composeRule.waitForIdle()
        val _ = searchNode.assertContentDescriptionContains(expectedSearchLabel)

        // 2. Filter chips are grouped in a SelectableGroup excluding sort and clear actions
        val filterGroupNode = composeRule.onNodeWithTag("recent_people_filter_group")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            .fetchSemanticsNode()
        val descendantTags = collectTestTags(filterGroupNode)
        for (option in RecentPeopleFilter.entries) {
            val chipTag = "recent_people_filter_${option.name.lowercase()}"
            assertTrue("Expected $chipTag inside SelectableGroup", chipTag in descendantTags)
        }
        assertFalse(
            "Sort button must stay outside the filter SelectableGroup",
            "recent_people_sort_button" in descendantTags,
        )
        assertFalse(
            "Clear button must stay outside the filter SelectableGroup",
            "recent_people_clear_button" in descendantTags,
        )

        // 3. Sort chip exposes Role.DropdownList and toggles Expanded/Collapsed StateDescription
        val sortButton = composeRule.onNodeWithTag("recent_people_sort_button")
        val _ = sortButton.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.DropdownList))
        val _ = sortButton.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedCollapsed))

        val _ = sortButton.performClick()
        composeRule.waitForIdle()
        val _ = sortButton.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedExpanded))

        val _ = composeRule.onNodeWithTag("recent_people_sort_option_name").performClick()
        composeRule.waitForIdle()
        val _ = sortButton.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedCollapsed))
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun recentPersonRowExposesSelectedSemanticsOnSplitPaneLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
                RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.IM, now - 120_000L),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(720.dp).height(900.dp)) {
                    RecentPeopleScreen(app.host)
                }
            }
        }

        // Initially no row is selected
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("recent_person_row_$daxId").assertIsNotSelected()

        // Selecting Kira in split-pane mode sets selected = true on Kira and false on Dax
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").assertIsSelected()
        val _ = composeRule.onNodeWithTag("recent_person_row_$daxId").assertIsNotSelected()

        // Selecting Dax moves selected = true to Dax and clears Kira
        val _ = composeRule.onNodeWithTag("recent_person_row_$daxId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_$daxId").assertIsSelected()
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").assertIsNotSelected()
    }

    @Test
    fun recentPersonRowRemainsUnselectedByDefaultOnCompactLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(400.dp).height(900.dp)) {
                    RecentPeopleScreen(app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").assertIsNotSelected()
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun recentPeopleScreen_capsDetailPaneAt340dpWithDividerOnWideTabletsAndScalesOnNarrowTwoPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
                RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.IM, now - 120_000L),
            ),
        )

        var containerWidthDp by mutableStateOf(600.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 800f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(800.dp)) {
                        RecentPeopleScreen(app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").performClick()
        composeRule.waitForIdle()

        // Narrow two-pane (600dp): primary >= 360dp, detail shrinks proportionally (~228dp), divider present.
        val primary600 = composeRule.onNodeWithTag("recent_people_primary_pane").getUnclippedBoundsInRoot()
        val detail600 = composeRule.onNodeWithTag("recent_people_detail_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected recent people primary pane >= 360dp at 600dp container, got ${primary600.width}",
            primary600.width >= 360.dp,
        )
        assertTrue(
            "Expected recent people detail pane in 220..239dp at 600dp container, got ${detail600.width}",
            detail600.width in 220.dp..239.dp,
        )
        val dividerGap600 = detail600.left - primary600.right
        assertTrue(
            "Expected ThemedVerticalDivider gap >= 0.75dp at 600dp, got $dividerGap600",
            dividerGap600 >= 0.75.dp,
        )

        // 720dp container: proportional ~273.6dp detail pane, primary >= 445dp.
        composeRule.runOnUiThread { containerWidthDp = 720.dp }
        composeRule.waitForIdle()
        val primary720 = composeRule.onNodeWithTag("recent_people_primary_pane").getUnclippedBoundsInRoot()
        val detail720 = composeRule.onNodeWithTag("recent_people_detail_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected recent people detail pane ~274dp at 720dp container, got ${detail720.width}",
            detail720.width in 271.dp..277.dp,
        )
        assertTrue(
            "Expected recent people primary pane >= 443dp at 720dp container, got ${primary720.width}",
            primary720.width >= 443.dp,
        )

        // 1280dp tablet (~1200dp post-rail): detail pane capped at 340dp with vertical divider.
        composeRule.runOnUiThread { containerWidthDp = 1200.dp }
        composeRule.waitForIdle()
        val primary1200 = composeRule.onNodeWithTag("recent_people_primary_pane").getUnclippedBoundsInRoot()
        val detail1200 = composeRule.onNodeWithTag("recent_people_detail_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected recent people detail pane <= 340dp at 1200dp post-rail, got ${detail1200.width}",
            detail1200.width in 339.dp..341.dp,
        )
        assertTrue(
            "Expected recent people primary pane >= 858dp at 1200dp post-rail, got ${primary1200.width}",
            primary1200.width >= 858.dp,
        )
        val dividerGap1200 = detail1200.left - primary1200.right
        assertTrue(
            "Expected ThemedVerticalDivider gap >= 0.75dp at 1200dp, got $dividerGap1200",
            dividerGap1200 >= 0.75.dp,
        )

        // 1400dp tablet (~1320dp post-rail): detail pane stays capped at 340dp with vertical divider.
        composeRule.runOnUiThread { containerWidthDp = 1320.dp }
        composeRule.waitForIdle()
        val primary1320 = composeRule.onNodeWithTag("recent_people_primary_pane").getUnclippedBoundsInRoot()
        val detail1320 = composeRule.onNodeWithTag("recent_people_detail_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected recent people detail pane <= 340dp at 1320dp post-rail, got ${detail1320.width}",
            detail1320.width in 339.dp..341.dp,
        )
        assertTrue(
            "Expected recent people primary pane >= 978dp at 1320dp post-rail, got ${primary1320.width}",
            primary1320.width >= 978.dp,
        )
        val dividerGap1320 = detail1320.left - primary1320.right
        assertTrue(
            "Expected ThemedVerticalDivider gap >= 0.75dp at 1320dp, got $dividerGap1320",
            dividerGap1320 >= 0.75.dp,
        )
    }

    @Test
    fun recentPeopleScreenUsesBottomSheetOnCompactHeightAndSplitsOnTallTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
                RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.IM, now - 120_000L),
            ),
        )

        var widthDp by mutableStateOf(915.dp)
        var heightDp by mutableStateOf(412.dp)
        var layoutClass by mutableStateOf(classifyWindowLayout(915f, 412f, WindowPostureState.FLAT))

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.requiredSize(widthDp, heightDp)) {
                        RecentPeopleScreen(app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Landscape phone (915dp x 412dp): compact height must route selection to bottom sheet, not split pane.
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Expected adaptive_bottom_sheet on 915x412dp landscape phone",
            composeRule.onAllNodesWithTag("adaptive_bottom_sheet", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        val _ = composeRule.onNodeWithTag("recent_person_detail_sheet").assertIsDisplayed()

        // Short split-screen (412dp x 360dp): still uses bottom sheet, not split pane.
        composeRule.runOnUiThread {
            widthDp = 412.dp
            heightDp = 360.dp
            layoutClass = classifyWindowLayout(412f, 360f, WindowPostureState.FLAT)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected adaptive_bottom_sheet on 412x360dp short split-screen",
            composeRule.onAllNodesWithTag("adaptive_bottom_sheet", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )

        // Tall tablet (915dp x 700dp): switches to side-by-side split pane with no modal bottom sheet.
        composeRule.runOnUiThread {
            widthDp = 915.dp
            heightDp = 700.dp
            layoutClass = classifyWindowLayout(915f, 700f, WindowPostureState.FLAT)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Expected no adaptive_bottom_sheet on 915x700dp tall tablet",
            composeRule.onAllNodesWithTag("adaptive_bottom_sheet", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        val listBounds = composeRule.onNodeWithTag("recent_people_list").getBoundsInRoot()
        val detailBounds = composeRule.onNodeWithTag("recent_person_detail_sheet").assertIsDisplayed().getBoundsInRoot()
        assertTrue(
            "Expected side-by-side detail pane (${detailBounds.left}) beside list (${listBounds.right}) on 915x700dp tablet",
            detailBounds.left >= listBounds.right - 1.dp,
        )
    }

    @Test
    fun peopleHubRecentBadgeExcludesNearbyAndLeftRegionUnderShowNearbyAndRestoresOnLift() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val collarId = UUID.randomUUID()
        val now = System.currentTimeMillis()
        val vexId = UUID.fromString("00000000-0000-0000-0000-000000000104")
        host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
                RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.NEARBY, now - 120_000L),
                RecentPerson(soraId, "Sora Lin", RecentInteractionSource.LEFT_REGION, now - 180_000L),
                RecentPerson(vexId, "Vex Arden", RecentInteractionSource.IM, now - 240_000L),
            ),
        )
        applyRlvaCommand(host, collarId, "@shownearby=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PeopleHubScreen(host)
            }
        }

        val _ = composeRule.onNodeWithTag("people_hub_tab_recent")
            .assertExists()
            .assertTextContains("Recent (2)", substring = true)

        val _ = composeRule.onNodeWithTag("people_hub_tab_recent").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$vexId").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_person_row_$daxId").assertDoesNotExist()
        composeRule.onNodeWithTag("recent_person_row_$soraId").assertDoesNotExist()

        applyRlvaCommand(host, collarId, "@shownearby=y")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("people_hub_tab_recent")
            .assertTextContains("Recent (4)", substring = true)
        val _ = composeRule.onNodeWithTag("recent_person_row_$daxId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$soraId").assertIsDisplayed()
    }

    @Test
    fun recentPeopleScreenAndDetailPanelRedactIdentityAndLocationUnderRlvaAndPrivacyShield() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val collarId = UUID.randomUUID()
        val altId = UUID.fromString("00000000-0000-0000-0000-000000000105")
        val now = System.currentTimeMillis()
        host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(
                    id = kiraId,
                    name = "Kira Vance",
                    source = RecentInteractionSource.LOCAL_CHAT,
                    lastSeenAtMs = now - 60_000L,
                    lastRegionName = "Secret Sanctuary",
                    lastParcelName = "Hidden Garden",
                    encounterCount = 3,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_knownNames",
            mapOf(kiraId to "Kira Vance", altId to "Nyx Mirror"),
        )
        var sets = host.contactSetState.value
        sets = ContactSets.setAlias(sets, kiraId, "SecretAlias")
        sets = ContactSets.setNote(sets, kiraId, "Confidential note")
        sets = ContactSets.linkAlt(sets, residentId = kiraId, altId = altId, label = "ShadowGroup")
        host.contactSetState.value = sets

        applyRlvaCommand(host, collarId, "@shownames=n")
        applyRlvaCommand(host, collarId, "@showloc=n")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RecentPeopleScreen(host)
            }
        }

        // Real name, alias, note, alt badge, and encounter location must not be shown.
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId")
            .assertIsDisplayed()
            .assertTextContains(RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME, substring = true)
        assertTrue(composeRule.onAllNodesWithText("Kira", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("SecretAlias", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret Sanctuary", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Hidden Garden", substring = true).fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("recent_person_encounter_$kiraId").assertDoesNotExist()
        composeRule.onNodeWithTag("linked_alt_badge_$kiraId").assertDoesNotExist()

        // Row IM and Profile buttons are disabled while names are hidden.
        val _ = composeRule.onNodeWithTag("recent_person_im_$kiraId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("recent_person_profile_$kiraId").assertIsNotEnabled()

        // Searching hidden name, alt, or region returns zero matches.
        val searchNode = composeRule.onNodeWithTag("recent_people_search_input")
        searchNode.performTextInput("Kira")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("recent_person_row_$kiraId").assertDoesNotExist()

        searchNode.performTextClearance()
        searchNode.performTextInput("Secret Sanctuary")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("recent_person_row_$kiraId").assertDoesNotExist()

        searchNode.performTextClearance()
        composeRule.waitForIdle()

        // Open detail panel and verify redaction, omitted encounter summary, and disabled actions.
        val _ = composeRule.onNodeWithTag("recent_person_row_$kiraId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("recent_person_detail_sheet").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText("Kira", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret Sanctuary", substring = true).fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("recent_detail_encounter_$kiraId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("recent_detail_im_$kiraId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("recent_detail_profile_$kiraId").assertIsNotEnabled()
        assertEquals(null, host.imTarget.value)

        // Lift RLVa locks and enable Privacy Shield: redaction remains enforced.
        applyRlvaCommand(host, collarId, "@shownames=y")
        applyRlvaCommand(host, collarId, "@showloc=y")
        host.setPrivacyShieldManualEnabled(true)
        composeRule.waitForIdle()

        assertTrue(composeRule.onAllNodesWithText("Kira", substring = true).fetchSemanticsNodes().isEmpty())
        composeRule.onNodeWithTag("recent_detail_encounter_$kiraId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("recent_detail_im_$kiraId").assertIsNotEnabled()

        // Disabling Privacy Shield restores unredacted name, location, and actions cleanly.
        host.setPrivacyShieldManualEnabled(false)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("recent_detail_encounter_$kiraId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_detail_im_$kiraId").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("recent_detail_profile_$kiraId").assertIsEnabled()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    private fun applyRlvaCommand(host: ViewerHost, objectId: UUID, command: String) {
        host.setRlvaEnabled(true)
        host.session.rlva.enabled = true
        val _ = host.session.rlva.processCommand(objectId, "RlvaCollar", command)
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
    }

    private fun collectTestTags(node: SemanticsNode): Set<String> {
        val tags = mutableSetOf<String>()
        node.config.getOrNull(SemanticsProperties.TestTag)?.let { tags.add(it) }
        for (child in node.children) {
            tags.addAll(collectTestTags(child))
        }
        return tags
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class RecentPeopleLifecycleRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val kiraId = UUID.fromString("00000000-0000-0000-0000-000000000101")
    private val daxId = UUID.fromString("00000000-0000-0000-0000-000000000102")
    private val soraId = UUID.fromString("00000000-0000-0000-0000-000000000103")

    @Test
    fun logoutClearsInMemoryRecentPeopleWithoutErasingPersistedStorage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val agniScope = host.activeAccountKey()
        val persisted = listOf(
            RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, 10_000L),
        )
        host.prefs.saveRecentPeople(agniScope, persisted)
        host.reloadRecentPeople()
        assertEquals(listOf(kiraId), host.session.recentPeople.value.map { it.id })

        host.logout()

        assertTrue(
            "logout() must clear in-memory session.recentPeople via clearAccountScopedState()",
            host.session.recentPeople.value.isEmpty(),
        )
        assertEquals(
            "logout() must preserve persisted recent_people_v1_ storage on disk",
            listOf(kiraId),
            host.prefs.loadRecentPeople(agniScope).map { it.id },
        )
    }

    @Test
    fun switchingGridAndEnteringOfflineWorldClearRecentPeopleWithoutCrossGridLeak() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val osgridScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "Alice Resident")

        host.prefs.saveRecentPeople(
            agniScope,
            listOf(RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, 10_000L)),
        )
        host.prefs.saveRecentPeople(
            osgridScope,
            listOf(RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.IM, 20_000L)),
        )
        host.reloadRecentPeople()
        assertEquals(listOf(kiraId), host.session.recentPeople.value.map { it.id })

        // Switching to OSgrid clears Agni residents from memory and does not overwrite OSgrid storage
        host.selectActiveGrid(Grid.OSGRID.key)
        awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.OSGRID))

        assertTrue(host.session.recentPeople.value.isEmpty())
        assertEquals(listOf(kiraId), host.prefs.loadRecentPeople(agniScope).map { it.id })
        assertEquals(listOf(daxId), host.prefs.loadRecentPeople(osgridScope).map { it.id })

        // Entering an offline LINKPOINT_WORLD clears prior-grid residents without erasing stored history
        host.session.hydrateRecentPeople(
            listOf(RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, 30_000L)),
        )
        assertEquals(listOf(kiraId), host.session.recentPeople.value.map { it.id })

        val offlineWorld = Grid.MY_WORLD
        host.enterWorld(offlineWorld, "Explorer")
        awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(offlineWorld))

        assertTrue(
            "enterWorld() must clear prior-grid residents from session.recentPeople",
            host.session.recentPeople.value.isEmpty(),
        )
        assertEquals(listOf(kiraId), host.prefs.loadRecentPeople(agniScope).map { it.id })
        assertEquals(listOf(daxId), host.prefs.loadRecentPeople(osgridScope).map { it.id })
        host.leaveWorld()
    }

    @Test
    fun activeGridAndAllGridCacheClearsEmptyRecentPeopleMemoryAndStorage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        host.selectActiveGrid(Grid.AGNI.key)
        awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.AGNI))

        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val osgridScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "Alice Resident")
        host.prefs.saveRecentPeople(
            agniScope,
            listOf(RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, 10_000L)),
        )
        host.prefs.saveRecentPeople(
            osgridScope,
            listOf(RecentPerson(daxId, "Dax Thorne", RecentInteractionSource.IM, 20_000L)),
        )
        host.reloadRecentPeople()
        assertEquals(listOf(kiraId), host.session.recentPeople.value.map { it.id })

        // Clear active grid (Agni) cache only
        host.clearAllCaches()
        awaitCacheOperationNotRunning(host)

        assertTrue(host.session.recentPeople.value.isEmpty())
        assertTrue(host.prefs.loadRecentPeople(agniScope).isEmpty())
        assertEquals(
            "Clearing active grid cache must not touch another grid's persisted recentPeople",
            listOf(daxId),
            host.prefs.loadRecentPeople(osgridScope).map { it.id },
        )

        // Clear ALL grid caches
        host.session.hydrateRecentPeople(
            listOf(RecentPerson(soraId, "Sora Lin", RecentInteractionSource.NEARBY, 30_000L)),
        )
        host.clearAllGridCaches()
        awaitCacheOperationNotRunning(host)

        assertTrue(host.session.recentPeople.value.isEmpty())
        assertTrue(host.prefs.loadRecentPeople(osgridScope).isEmpty())
    }

    @Test
    fun removeSavedAccountClearsActiveRecentPeopleMemoryAndStorage() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val profile = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val _ = host.prefs.upsertSavedAccount(profile)
        val agniScope = host.activeAccountKey()

        host.prefs.saveRecentPeople(
            agniScope,
            listOf(RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, 10_000L)),
        )
        host.reloadRecentPeople()
        assertEquals(listOf(kiraId), host.session.recentPeople.value.map { it.id })

        host.removeSavedAccount(profile)

        assertTrue(host.session.recentPeople.value.isEmpty())
        assertTrue(host.prefs.loadRecentPeople(agniScope).isEmpty())
    }

    @Test
    fun disconnectedAndUnboundEmissionsDoNotPersistAcrossGrids() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val agniScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val osgridScope = host.prefs.canonicalAccountScope(Grid.OSGRID.key, "Alice Resident")
        host.prefs.clearRecentPeople(agniScope)
        host.prefs.clearRecentPeople(osgridScope)

        // Unbind and switch to OSgrid while disconnected
        host.logout()
        host.selectActiveGrid(Grid.OSGRID.key)
        awaitActiveGridCacheKey(host, GridCacheKey.fromGrid(Grid.OSGRID))

        // While disconnected/unbound, recentPeople emissions must NOT write into OSgrid's recent_people_v1_ key
        assertEquals(ConnectionState.DISCONNECTED, host.session.state.value)
        host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(kiraId, "Kira Vance", RecentInteractionSource.LOCAL_CHAT, 40_000L),
            ),
        )
        assertTrue(
            "Disconnected/unbound emissions must not persist to OSgrid storage",
            host.prefs.loadRecentPeople(osgridScope).isEmpty(),
        )
    }

    private fun awaitGridCacheIdleBlocking(host: ViewerHost) {
        val done = CompletableDeferred<Unit>()
        val scope = liveIoTestScope()
        try {
            val _ = scope.launch {
                host.awaitGridCacheIdle()
                val _ = done.complete(Unit)
            }
            runBlocking { withTimeout(10_000L) { done.await() } }
        } finally {
            scope.cancel()
        }
    }

    private fun awaitActiveGridCacheKey(host: ViewerHost, expectedScope: String) {
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.activeGridCacheKey.first { it == expectedScope }
            }
        }
        awaitGridCacheIdleBlocking(host)
    }

    private fun awaitCacheOperationNotRunning(host: ViewerHost) {
        runBlocking {
            withTimeout(10_000L) {
                val _ = host.cacheOperationState.first { it !is CacheOperationState.Running }
            }
        }
    }
}
