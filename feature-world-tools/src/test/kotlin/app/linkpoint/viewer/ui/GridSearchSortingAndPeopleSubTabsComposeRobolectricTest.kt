package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirClassifiedResult
import app.linkpoint.core.model.DirEventResult
import app.linkpoint.core.model.DirGroupResult
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.DirPlaceResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchFilter
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w840dp-h1200dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GridSearchSortingAndPeopleSubTabsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null
    private var activeHost: ViewerHost? = null

    private val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val friendAlphaId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val friendBetaId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val nearbyCloseId = UUID.fromString("44444444-4444-4444-8444-444444444444")
    private val nearbyFarId = UUID.fromString("55555555-5555-4555-8555-555555555555")
    private val gridPersonId = UUID.fromString("66666666-6666-4666-8666-666666666666")

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.commerce_grid_search_clear_action
            },
            pluralProvider = { name ->
                val id = app.resources.getIdentifier(name, "plurals", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.plurals.commerce_grid_search_results_count
            },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDown() {
        val host = activeHost
        if (host != null) {
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            setSessionFlow(host.session, "_friends", emptyList<Friend>())
            setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
            setSessionFlow(host.session, "_outgoingFriendRequests", emptySet<UUID>())
            setSessionFlow(host.session, "_gridSearch", GridSearchState())
            host.imTarget.value = null
            host.dismissProfile()
        }
        activeHost = null
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    private fun createTestHost(
        name: String,
        connectionState: ConnectionState = ConnectionState.CONNECTED,
        friends: List<Friend> = emptyList(),
        nearby: List<NearbyAvatar> = emptyList(),
    ): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("grid_search_test_$name", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp))
        activeHost = host
        configureSession(
            session = host.session,
            connectionState = connectionState,
            friends = friends,
            nearby = nearby,
        )
        return host
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun configureSession(
        session: ViewerSession,
        connectionState: ConnectionState = ConnectionState.CONNECTED,
        friends: List<Friend> = emptyList(),
        nearby: List<NearbyAvatar> = emptyList(),
    ) {
        val sessionId = UUID.randomUUID()
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, sessionId)

        val loginField = ViewerSession::class.java.getDeclaredField("login")
        loginField.isAccessible = true
        loginField.set(
            session,
            LoginResult(
                agentId = selfId.toString(),
                sessionId = sessionId.toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = 9000,
                seedCapability = "",
                firstName = "Self",
                lastName = "Tester",
                regionX = 1000,
                regionY = 1000,
                message = "Welcome",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            ),
        )

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)

        setSessionFlow(session, "_friends", friends)
        setSessionFlow(session, "_nearby", nearby)
        setSessionFlow(session, "_state", connectionState)
    }

    @Test
    fun clientSideComparatorsAndLocalPeopleFiltersAreDeterministic() {
        val events = listOf(
            DirEventResult(selfId, "Zeta Jazz", 10L, "Today", unixTime = 2000L, eventFlags = 0L),
            DirEventResult(selfId, "Alpha Acoustic", 11L, "Today", unixTime = 3000L, eventFlags = 0L),
            DirEventResult(selfId, "Beta Blues", 12L, "Today", unixTime = 1000L, eventFlags = 0L),
        )
        assertEquals(
            listOf("Beta Blues", "Zeta Jazz", "Alpha Acoustic"),
            sortEventsResults(events, GridSearchEventsSortOrder.SOONEST).map { it.name },
        )
        assertEquals(
            listOf("Alpha Acoustic", "Beta Blues", "Zeta Jazz"),
            sortEventsResults(events, GridSearchEventsSortOrder.NAME_ASC).map { it.name },
        )

        val groups = listOf(
            DirGroupResult(UUID.randomUUID(), "Zeta Builders", members = 50, searchOrder = 1f),
            DirGroupResult(UUID.randomUUID(), "Alpha Architects", members = 12, searchOrder = 2f),
            DirGroupResult(UUID.randomUUID(), "Mega Explorers", members = 400, searchOrder = 3f),
        )
        assertEquals(
            listOf("Mega Explorers", "Zeta Builders", "Alpha Architects"),
            sortGroupsResults(groups, GridSearchGroupsSortOrder.MEMBERS_DESC).map { it.groupName },
        )
        assertEquals(
            listOf("Alpha Architects", "Mega Explorers", "Zeta Builders"),
            sortGroupsResults(groups, GridSearchGroupsSortOrder.NAME_ASC).map { it.groupName },
        )

        val classifieds = listOf(
            DirClassifiedResult(UUID.randomUUID(), "Zeta Rentals", 100L, 200L, priceForListing = 500),
            DirClassifiedResult(UUID.randomUUID(), "Alpha Boats", 100L, 200L, priceForListing = 150),
            DirClassifiedResult(UUID.randomUUID(), "Prime Islands", 100L, 200L, priceForListing = 2500),
        )
        assertEquals(
            listOf("Prime Islands", "Zeta Rentals", "Alpha Boats"),
            sortClassifiedsResults(classifieds, GridSearchClassifiedsSortOrder.LISTING_FEE_DESC).map { it.name },
        )
        assertEquals(
            listOf("Alpha Boats", "Prime Islands", "Zeta Rentals"),
            sortClassifiedsResults(classifieds, GridSearchClassifiedsSortOrder.NAME_ASC).map { it.name },
        )

        val friends = listOf(
            Friend(friendBetaId, "Zara Offline", online = false, rightsGiven = 0, rightsHas = 0),
            Friend(friendAlphaId, "Aria Vance", online = true, rightsGiven = 0, rightsHas = 0),
        )
        assertEquals(listOf(friendAlphaId, friendBetaId), filterLocalFriends(friends, "").map { it.id })
        assertEquals(listOf(friendAlphaId), filterLocalFriends(friends, "aria").map { it.id })

        val nearby = listOf(
            NearbyAvatar(nearbyFarId, "Far Resident", 128, 128, 25, distance = 42.0),
            NearbyAvatar(nearbyCloseId, "Close Resident", 128, 128, 25, distance = 6.0),
        )
        assertEquals(listOf(nearbyCloseId, nearbyFarId), filterLocalNearby(nearby, "").map { it.id })
        assertEquals(listOf(nearbyFarId), filterLocalNearby(nearby, "far").map { it.id })
    }

    @Test
    fun placesSortSelectorResetsToPageOneAndSendsNameSortFlags() {
        val host = createTestHost(name = "places_sort")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                tab = GridSearchTab.PLACES,
                query = "Oxbridge",
                queryStart = 100,
                hasSearched = true,
                places = listOf(
                    DirPlaceResult(UUID.randomUUID(), "Caledon Oxbridge", forSale = false, auction = false, dwell = 1420f),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host)
            }
        }
        composeRule.waitForIdle()

        val sortChip = composeRule.onNodeWithTag("grid_search_sort_chip")
        val _ = sortChip.assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Traffic ↓", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Traffic ↓"))

        val _ = sortChip.performClick()
        composeRule.waitForIdle()

        val nameOption = composeRule.onNodeWithTag("grid_search_sort_option_places_name_asc")
        val _ = nameOption.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val updated = host.session.gridSearch.value
        assertEquals(GridSearchTab.PLACES, updated.tab)
        assertEquals(GridSearchSortOrder.NAME_ASC, updated.filter.sortOrder)
        assertEquals(0, updated.queryStart)
        assertTrue(
            "Places NAME_ASC query must include DFQ_NAME_SORT | DFQ_SORT_ASC",
            (updated.filter.placesQueryFlags() and (GridSearchFilter.DFQ_NAME_SORT or GridSearchFilter.DFQ_SORT_ASC)) ==
                (GridSearchFilter.DFQ_NAME_SORT or GridSearchFilter.DFQ_SORT_ASC),
        )
    }

    @Test
    fun eventsGroupsAndClassifiedsSortImmediatelyWithoutRemoteQueriesAndStayIsolated() {
        val host = createTestHost(name = "client_sort")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "events")
        val initialEventQueryId = UUID.randomUUID()
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                queryId = initialEventQueryId,
                tab = GridSearchTab.EVENTS,
                query = "",
                hasSearched = true,
                events = listOf(
                    DirEventResult(selfId, "Zeta Jazz", 1L, "Today 6pm", unixTime = 1000L, eventFlags = 0L),
                    DirEventResult(selfId, "Alpha Acoustic", 2L, "Today 8pm", unixTime = 2000L, eventFlags = 0L),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host)
            }
        }
        composeRule.waitForIdle()

        // Default Events sort is Soonest -> Zeta Jazz (1000) above Alpha Acoustic (2000).
        val zetaBefore = composeRule.onNodeWithText("Zeta Jazz").getUnclippedBoundsInRoot()
        val alphaBefore = composeRule.onNodeWithText("Alpha Acoustic").getUnclippedBoundsInRoot()
        assertTrue("Soonest sort should place Zeta Jazz above Alpha Acoustic", zetaBefore.top < alphaBefore.top)

        val _ = composeRule.onNodeWithTag("grid_search_sort_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("Soonest", substring = true)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_sort_option_events_name_asc").performClick()
        composeRule.waitForIdle()

        // Client-side reorder without issuing a new remote query.
        assertEquals(initialEventQueryId, host.session.gridSearch.value.queryId)
        val alphaAfter = composeRule.onNodeWithText("Alpha Acoustic").getUnclippedBoundsInRoot()
        val zetaAfter = composeRule.onNodeWithText("Zeta Jazz").getUnclippedBoundsInRoot()
        assertTrue("Name A-Z sort should place Alpha Acoustic above Zeta Jazz", alphaAfter.top < zetaAfter.top)

        // Switch to Groups and verify Members ↓ -> Name A-Z client-side reorder.
        val initialGroupQueryId = UUID.randomUUID()
        composeRule.runOnIdle {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "groups")
            setSessionFlow(
                host.session,
                "_gridSearch",
                GridSearchState(
                    queryId = initialGroupQueryId,
                    tab = GridSearchTab.GROUPS,
                    query = "",
                    hasSearched = true,
                    groups = listOf(
                        DirGroupResult(UUID.randomUUID(), "Zeta Builders", members = 500, searchOrder = 1f),
                        DirGroupResult(UUID.randomUUID(), "Alpha Guild", members = 40, searchOrder = 2f),
                    ),
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_sort_chip")
            .assertIsDisplayed()
            .assertTextContains("Members ↓", substring = true)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_sort_option_groups_name_asc").performClick()
        composeRule.waitForIdle()

        assertEquals(initialGroupQueryId, host.session.gridSearch.value.queryId)
        assertTrue(
            composeRule.onNodeWithText("Alpha Guild").getUnclippedBoundsInRoot().top <
                composeRule.onNodeWithText("Zeta Builders").getUnclippedBoundsInRoot().top,
        )

        // Switch to Classifieds and verify Listing L$ ↓ -> Name A-Z client-side reorder.
        val initialClassifiedQueryId = UUID.randomUUID()
        composeRule.runOnIdle {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "classifieds")
            setSessionFlow(
                host.session,
                "_gridSearch",
                GridSearchState(
                    queryId = initialClassifiedQueryId,
                    tab = GridSearchTab.CLASSIFIEDS,
                    query = "",
                    hasSearched = true,
                    classifieds = listOf(
                        DirClassifiedResult(UUID.randomUUID(), "Zeta Estates", 100L, 200L, priceForListing = 1200),
                        DirClassifiedResult(UUID.randomUUID(), "Alpha Cabins", 100L, 200L, priceForListing = 250),
                    ),
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_sort_chip")
            .assertIsDisplayed()
            .assertTextContains("Listing L$ ↓", substring = true)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_sort_option_classifieds_name_asc").performClick()
        composeRule.waitForIdle()

        assertEquals(initialClassifiedQueryId, host.session.gridSearch.value.queryId)
        assertTrue(
            composeRule.onNodeWithText("Alpha Cabins").getUnclippedBoundsInRoot().top <
                composeRule.onNodeWithText("Zeta Estates").getUnclippedBoundsInRoot().top,
        )

        // Switch to Land Sales: Places/Events/Groups/Classifieds sort choices must not inflate Land Sales Filters count.
        composeRule.runOnIdle {
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "land_sales")
            setSessionFlow(
                host.session,
                "_gridSearch",
                GridSearchState(
                    tab = GridSearchTab.LAND_SALES,
                    query = "",
                    hasSearched = false,
                    searching = false,
                ),
            )
        }
        composeRule.waitForIdle()
        val activeSubViewAfter = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SEARCH]
        assertEquals("land_sales", activeSubViewAfter)
        val filterToggle = composeRule.onNodeWithTag("grid_search_filter_toggle")
        val _ = filterToggle.assertIsDisplayed()
        val toggleText = filterToggle.fetchSemanticsNode().config
            .getOrElse(SemanticsProperties.Text) { emptyList() }
            .joinToString(" ") { it.text }
        assertTrue("Land Sales filter toggle must not show an inflated active filter count, got: $toggleText", !toggleText.contains("("))
        composeRule.onNodeWithTag("grid_search_sort_chip").assertDoesNotExist()
    }

    @Test
    fun peopleSubTabsFilterFriendsAndNearbyLocallyWithoutRemoteQueriesOrDisconnectError() {
        val host = createTestHost(
            name = "people_subtabs",
            connectionState = ConnectionState.DISCONNECTED,
            friends = listOf(
                Friend(friendAlphaId, "Aria Vance", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(friendBetaId, "Bram Sterling", online = false, rightsGiven = 0, rightsHas = 0),
            ),
            nearby = listOf(
                NearbyAvatar(nearbyCloseId, "Chloe Nearby", 128, 128, 25, distance = 12.0),
                NearbyAvatar(nearbyFarId, "Dorian Distant", 160, 128, 25, distance = 48.0),
            ),
        )
        val initialQueryId = UUID.randomUUID()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(
                queryId = initialQueryId,
                tab = GridSearchTab.PEOPLE,
                query = "",
                hasSearched = true,
                people = listOf(DirPeopleResult(gridPersonId, "Grid", "Resident", online = true)),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(host)
            }
        }
        composeRule.waitForIdle()

        // All three People scope sub-tabs must render with >= 48.dp targets and explicit testTags.
        val friendsTab = composeRule.onNodeWithTag("grid_search_people_scope_friends")
        val nearbyTab = composeRule.onNodeWithTag("grid_search_people_scope_nearby")
        val gridTab = composeRule.onNodeWithTag("grid_search_people_scope_grid")
        val _ = friendsTab.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = nearbyTab.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = gridTab.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // GRID sub-tab preserves remote DirPeopleQuery results and pagination bar.
        val _ = composeRule.onNodeWithTag("grid_search_people_row_$gridPersonId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_pagination_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_reconnecting_banner").assertIsDisplayed()

        // Switch to FRIENDS: hides pagination and disconnect banner, shows live friends locally.
        val _ = friendsTab.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("grid_search_pagination_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_reconnecting_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("grid_search_people_row_$friendAlphaId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_people_row_$friendBetaId").assertIsDisplayed()

        // Typing filters friends locally with zero remote queries.
        composeRule.onNodeWithTag("grid_search_input").performTextInput("Aria")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_people_row_$friendAlphaId").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_search_people_row_$friendBetaId").assertDoesNotExist()
        assertEquals(initialQueryId, host.session.gridSearch.value.queryId)

        // Reused PeopleSearchResultRow actions work on FRIENDS.
        val _ = composeRule.onNodeWithTag("grid_search_people_im_$friendAlphaId").performClick()
        composeRule.waitForIdle()
        assertEquals(friendAlphaId to "Aria Vance", host.imTarget.value)

        // Clear filter and switch to NEARBY.
        val _ = composeRule.onNodeWithTag("grid_search_clear").performClick()
        composeRule.waitForIdle()
        val _ = nearbyTab.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("grid_search_pagination_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_reconnecting_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("grid_search_people_row_$nearbyCloseId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("grid_search_people_row_$nearbyFarId").assertIsDisplayed()

        composeRule.onNodeWithTag("grid_search_input").performTextInput("Chloe")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("grid_search_people_row_$nearbyCloseId").assertIsDisplayed()
        composeRule.onNodeWithTag("grid_search_people_row_$nearbyFarId").assertDoesNotExist()
        assertEquals(initialQueryId, host.session.gridSearch.value.queryId)

        // Profile action works on NEARBY.
        val _ = composeRule.onNodeWithTag("grid_search_people_profile_$nearbyCloseId").performClick()
        composeRule.waitForIdle()
        assertEquals(nearbyCloseId to "Chloe Nearby", host.profileTarget.value)
    }
}
