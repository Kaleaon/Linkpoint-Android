package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GridSearchPeopleSocialActionsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    private val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val strangerId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val friendId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val offeredId = UUID.fromString("44444444-4444-4444-8444-444444444444")

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setConnectionState(app.host.session, ConnectionState.DISCONNECTED)
        seedFriends(app.host.session, emptyList())
        seedOutgoingFriendRequests(app.host.session, emptySet())
        seedGridSearchState(app.host.session, GridSearchState())
        app.host.imTarget.value = null
        app.host.dismissProfile()
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedFriends(session: ViewerSession, friends: List<Friend>) {
        val field = ViewerSession::class.java.getDeclaredField("_friends")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<Friend>>).value = friends
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedOutgoingFriendRequests(session: ViewerSession, ids: Set<UUID>) {
        val field = ViewerSession::class.java.getDeclaredField("_outgoingFriendRequests")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Set<UUID>>).value = ids
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedGridSearchState(session: ViewerSession, state: GridSearchState) {
        val field = ViewerSession::class.java.getDeclaredField("_gridSearch")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<GridSearchState>).value = state
    }

    private fun configureSession(
        session: ViewerSession,
        connectionState: ConnectionState = ConnectionState.CONNECTED,
        friends: List<Friend> = emptyList(),
        outgoingOffers: Set<UUID> = emptySet(),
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

        seedFriends(session, friends)
        seedOutgoingFriendRequests(session, outgoingOffers)
        setConnectionState(session, connectionState)
    }

    @Test
    fun residentAvatarMonogramAndRelationshipHelpersHandleAllCases() {
        assertEquals("GL", residentAvatarMonogram("Governor Linden"))
        assertEquals("A", residentAvatarMonogram("Aria"))
        assertEquals("MJ", residentAvatarMonogram("  maya   jade  resident "))
        assertEquals("", residentAvatarMonogram("   "))

        assertEquals(
            PeopleSearchRelationship.SELF,
            resolvePeopleSearchRelationship(selfId, selfId, setOf(selfId), setOf(selfId)),
        )
        assertEquals(
            PeopleSearchRelationship.FRIEND,
            resolvePeopleSearchRelationship(friendId, selfId, setOf(friendId), setOf(friendId)),
        )
        assertEquals(
            PeopleSearchRelationship.OFFERED,
            resolvePeopleSearchRelationship(offeredId, selfId, setOf(friendId), setOf(offeredId)),
        )
        assertEquals(
            PeopleSearchRelationship.NONE,
            resolvePeopleSearchRelationship(strangerId, selfId, setOf(friendId), setOf(offeredId)),
        )
    }

    @Test
    fun peopleRowsRenderMonogramsRelationshipPillsInlineImAndProfileActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(
            session = app.host.session,
            friends = listOf(Friend(friendId, "Aria Friend", online = true, rightsGiven = 0, rightsHas = 0)),
            outgoingOffers = setOf(offeredId),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PEOPLE,
                query = "Resident",
                hasSearched = true,
                people = listOf(
                    DirPeopleResult(strangerId, "Nova", "Resident", online = true),
                    DirPeopleResult(friendId, "Aria", "Friend", online = true),
                    DirPeopleResult(offeredId, "Orion", "Pending", online = false),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        // Stranger row: avatar monogram, Add Friend, IM, Profile
        val _ = composeRule.onNodeWithTag("grid_search_people_avatar_$strangerId", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("NR", useUnmergedTree = true).assertIsDisplayed()
        val addFriendBtn = composeRule.onNodeWithTag("grid_search_people_add_friend_$strangerId")
        val _ = addFriendBtn.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = addFriendBtn.assertContentDescriptionContains("Add Friend", substring = true)
        val _ = addFriendBtn.assertContentDescriptionContains("Nova Resident", substring = true)

        val imBtn = composeRule.onNodeWithTag("grid_search_people_im_$strangerId")
        val _ = imBtn.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = imBtn.assertContentDescriptionContains("IM", substring = true)
        val _ = imBtn.assertContentDescriptionContains("Nova Resident", substring = true)

        val profileBtn = composeRule.onNodeWithTag("grid_search_people_profile_$strangerId")
        val _ = profileBtn.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)

        // Friend row: Friend pill, no Add Friend button, IM and Profile present
        val _ = composeRule.onNodeWithTag("grid_search_people_relationship_$friendId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionContains(app.getString(FeatureSocialR.string.social_people_badge_friend))
        composeRule.onNodeWithTag("grid_search_people_add_friend_$friendId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("grid_search_people_im_$friendId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Offered row: Offered pill, no Add Friend button, IM and Profile present
        val _ = composeRule.onNodeWithTag("grid_search_people_relationship_$offeredId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionContains(app.getString(FeatureSocialR.string.commerce_grid_search_badge_offered))
        composeRule.onNodeWithTag("grid_search_people_add_friend_$offeredId").assertDoesNotExist()

        // Tapping IM opens resident conversation via host.imTarget
        val _ = imBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(strangerId to "Nova Resident", app.host.imTarget.value)
    }

    @Test
    fun tappingAddFriendTransitionsToOfferedAndPersistsAcrossTabSwitch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(session = app.host.session)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
        val peopleSearchResult = GridSearchState(
            tab = GridSearchTab.PEOPLE,
            query = "Nova",
            hasSearched = true,
            people = listOf(DirPeopleResult(strangerId, "Nova", "Resident", online = true)),
        )
        seedGridSearchState(app.host.session, peopleSearchResult)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_people_add_friend_$strangerId").performClick()
        composeRule.waitForIdle()

        assertTrue(strangerId in app.host.session.outgoingFriendRequests.value)
        composeRule.onNodeWithTag("grid_search_people_add_friend_$strangerId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("grid_search_people_relationship_$strangerId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionContains(app.getString(FeatureSocialR.string.commerce_grid_search_badge_offered))

        // Switch away to Places tab, return to People tab, and deliver repeat search results in the same session
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
        composeRule.waitForIdle()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
        composeRule.waitForIdle()
        seedGridSearchState(app.host.session, peopleSearchResult)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("grid_search_people_add_friend_$strangerId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("grid_search_people_relationship_$strangerId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionContains(app.getString(FeatureSocialR.string.commerce_grid_search_badge_offered))

        // Tapping Profile routes to unified ProfileScreen via host.openProfile
        val _ = composeRule.onNodeWithTag("grid_search_people_profile_$strangerId").performClick()
        composeRule.waitForIdle()
        assertEquals(strangerId to "Nova Resident", app.host.profileTarget.value)
    }

    @Test
    fun profileScreenReflectsPendingOutgoingFriendOfferAsOfferedAndDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(
            session = app.host.session,
            outgoingOffers = setOf(strangerId),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ProfileScreen(
                    host = app.host,
                    targetId = strangerId,
                    targetName = "Nova Resident",
                    selfIdOverride = selfId,
                    loadProfile = { null },
                    loadPicks = { emptyList() },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("profile_overflow_btn").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("profile_menu_add_friend")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertTextContains(app.getString(FeatureSocialR.string.commerce_grid_search_badge_offered))
    }

    @Test
    fun selfRowOmitsAddFriendAndImAndDisconnectedDisablesAddFriendWithoutMutatingOffers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(
            session = app.host.session,
            connectionState = ConnectionState.DISCONNECTED,
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PEOPLE,
                query = "Tester",
                hasSearched = true,
                people = listOf(
                    DirPeopleResult(selfId, "Self", "Tester", online = true),
                    DirPeopleResult(strangerId, "Nova", "Resident", online = false),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        // Self row omits Add Friend and IM, keeps Profile
        composeRule.onNodeWithTag("grid_search_people_add_friend_$selfId").assertDoesNotExist()
        composeRule.onNodeWithTag("grid_search_people_im_$selfId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("grid_search_people_profile_$selfId")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)

        // Stranger row disables Add Friend while disconnected and surfaces reconnecting banner
        val _ = composeRule.onNodeWithTag("grid_search_reconnecting_banner").assertIsDisplayed()
        val addFriendBtn = composeRule.onNodeWithTag("grid_search_people_add_friend_$strangerId")
        val _ = addFriendBtn.assertIsDisplayed().assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        val _ = addFriendBtn.performClick()
        composeRule.waitForIdle()
        assertFalse(strangerId in app.host.session.outgoingFriendRequests.value)
    }

    @Test
    fun peopleRowContainerIsNotClickableAndConfirmationBannerAnnouncesPolitely() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSession(session = app.host.session)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "people")
        seedGridSearchState(
            app.host.session,
            GridSearchState(
                tab = GridSearchTab.PEOPLE,
                query = "Nova",
                hasSearched = true,
                people = listOf(DirPeopleResult(strangerId, "Nova", "Resident", online = true)),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GridSearchScreen(app.host)
            }
        }
        composeRule.waitForIdle()

        // Outer card must not expose a nested click action.
        val _ = composeRule.onNodeWithTag("grid_search_people_row_$strangerId").assertHasNoClickAction()
        val _ = composeRule.onNodeWithTag("grid_search_results_summary")
            .assertIsDisplayed()
            .assertTextContains("1 result", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Sending a friend request shows a polite confirmation status banner.
        val _ = composeRule.onNodeWithTag("grid_search_people_add_friend_$strangerId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_search_status_message")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun peopleSearchResultRowWrapsLongNameAndStatusAt320dpAnd2xFontScale() {
        val longFirstName = "AlexandriaConstance"
        val longLastName = "MontgomeryVandenbergResident"
        val fullName = "$longFirstName $longLastName"
        val longStatus = "Offline / Hidden Presence Status Across Regions"

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        PeopleSearchResultRow(
                            person = DirPeopleResult(strangerId, longFirstName, longLastName, online = false),
                            relationship = PeopleSearchRelationship.NONE,
                            isConnected = true,
                            statusLabel = longStatus,
                            friendBadgeLabel = "Friend",
                            offeredBadgeLabel = "Offered",
                            addFriendLabel = "Add Friend",
                            imLabel = "IM",
                            profileLabel = "Profile",
                            onAddFriend = {},
                            onOpenIm = {},
                            onOpenProfile = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val nameLayoutResults = mutableListOf<TextLayoutResult>()
        val nameMatcher = composeRule.onNodeWithText(fullName).assertIsDisplayed()
        val nameNode = nameMatcher.fetchSemanticsNode()
        val _ = nameNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(nameLayoutResults)
        assertTrue("Expected fullName TextLayoutResult", nameLayoutResults.isNotEmpty())
        val nameLayout = nameLayoutResults.first()
        assertEquals("Expected fullName to allow unlimited lines", Int.MAX_VALUE, nameLayout.layoutInput.maxLines)
        assertTrue("Expected fullName not to use Ellipsis overflow", nameLayout.layoutInput.overflow != TextOverflow.Ellipsis)
        assertFalse("Expected fullName not to overflow vertically", nameLayout.didOverflowHeight)
        assertFalse("Expected fullName not to be ellipsized", nameLayout.isLineEllipsized(nameLayout.lineCount - 1))
        assertTrue("Expected fullName bounds within 320dp", nameMatcher.getUnclippedBoundsInRoot().right <= 321.dp)

        val statusLayoutResults = mutableListOf<TextLayoutResult>()
        val statusMatcher = composeRule.onNodeWithText(longStatus).assertIsDisplayed()
        val statusNode = statusMatcher.fetchSemanticsNode()
        val _ = statusNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(statusLayoutResults)
        assertTrue("Expected statusLabel TextLayoutResult", statusLayoutResults.isNotEmpty())
        val statusLayout = statusLayoutResults.first()
        assertEquals("Expected statusLabel to allow unlimited lines", Int.MAX_VALUE, statusLayout.layoutInput.maxLines)
        assertTrue("Expected statusLabel not to use Ellipsis overflow", statusLayout.layoutInput.overflow != TextOverflow.Ellipsis)
        assertFalse("Expected statusLabel not to overflow vertically", statusLayout.didOverflowHeight)
        assertFalse("Expected statusLabel not to be ellipsized", statusLayout.isLineEllipsized(statusLayout.lineCount - 1))
        assertTrue("Expected statusLabel bounds within 320dp", statusMatcher.getUnclippedBoundsInRoot().right <= 321.dp)
    }
}
