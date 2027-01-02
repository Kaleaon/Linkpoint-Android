package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.AdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Regression suite verifying that hosted non-world screens do not open nested internal horizontal
 * two-pane splits while [NonWorldSplitHost] shows its 44% secondary pane on `1280x800` landscape
 * tablets, and restore their internal two-pane layouts when the host side pane is collapsed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class TabletNonWorldSplitNestingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionAgentId(session: ViewerSession, agentId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, agentId)
    }

    private fun advanceFrames(count: Int = 6) {
        repeat(count) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    @Composable
    private fun TabletSplitHostFixture(
        host: ViewerHost,
        destination: NavDestination,
        sidePaneVisible: Boolean,
        selectionState: NonWorldSplitSelectionState,
        layout: LayoutPack = LayoutPacks.DEFAULT,
        content: @Composable () -> Unit,
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { 1280.dp.toPx() }
        val heightPx = with(density) { 800.dp.toPx() }
        CompositionLocalProvider(
            LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
            LocalDecorativeMotionAllowed provides false,
        ) {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(Modifier.fillMaxSize()) {
                    NonWorldSplitHost(
                        host = host,
                        destination = destination,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState.FLAT,
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = widthPx,
                        containerHeightPx = heightPx,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        selectionState = selectionState,
                        primaryContent = content,
                    )
                }
            }
        }
    }

    @Test
    fun mapScreen_suppressesInternalSplitUnderActiveHostAndRestoresWhenCollapsed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(
                name = "Ahern",
                access = 13,
                handle = (1000L * 256L shl 32) or (1000L * 256L),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.MAP,
                sidePaneVisible = sidePaneVisible,
                selectionState = selectionState,
            ) {
                MapScreen(host = host)
            }
        }
        advanceFrames()

        // Active host split pane: MapScreen stays single-pane (portrait footer visible).
        val _ = composeRule.onNodeWithTag("map_portrait_footer").assertIsDisplayed()

        // Collapsing host side pane restores MapScreen's internal two-pane split.
        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()
        composeRule.onNodeWithTag("map_portrait_footer").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_map_canvas").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_inspector_scroll").assertIsDisplayed()
    }

    @Test
    fun radarScreen_suppressesInternalSplitUnderActiveHostAndRestoresWhenCollapsed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = UUID.fromString("00000000-0000-0000-0000-000000000301"),
                    name = "Nearby Resident",
                    x = 135,
                    y = 130,
                    z = 25,
                    distance = 7.3,
                ),
            ),
        )
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.RADAR,
                sidePaneVisible = sidePaneVisible,
                selectionState = selectionState,
            ) {
                RadarScreen(host = host)
            }
        }
        advanceFrames()

        composeRule.onNodeWithTag("radar_two_pane_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_portrait_plot_container").assertIsDisplayed()

        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()
        val _ = composeRule.onNodeWithTag("radar_two_pane_row").assertIsDisplayed()
    }

    @Test
    fun friendsScreen_suppressesInternalSplitUnderActiveHostAndRestoresWhenCollapsed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000401")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = friendId,
                    name = "Alice Resident",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.FRIENDS,
                sidePaneVisible = sidePaneVisible,
                selectionState = selectionState,
            ) {
                FriendsScreen(host = host)
            }
        }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("friend_row_$friendId").performClick()
        advanceFrames()

        composeRule.onNodeWithTag("friends_primary_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("friends_detail_pane").assertDoesNotExist()

        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("friends_primary_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("friends_detail_pane").assertIsDisplayed()
    }

    @Test
    fun recentPeopleScreen_suppressesInternalSplitUnderActiveHostAndRestoresWhenCollapsed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val personId = UUID.fromString("00000000-0000-0000-0000-000000000501")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(
                    id = personId,
                    name = "Charlie Recent",
                    source = RecentInteractionSource.NEARBY,
                    lastSeenAtMs = System.currentTimeMillis(),
                ),
            ),
        )
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.FRIENDS,
                sidePaneVisible = sidePaneVisible,
                selectionState = selectionState,
            ) {
                RecentPeopleScreen(host = host)
            }
        }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("recent_person_row_$personId").performClick()
        advanceFrames()

        // Active host split pane: list stays full-width inside the 56% primary pane (no inline right-hand split).
        val activeListBounds = composeRule.onNodeWithTag("recent_people_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected recent_people_list to occupy full 56% primary pane (>= 600dp), got ${activeListBounds.width}",
            activeListBounds.width >= 600.dp,
        )

        // Collapsing host side pane restores the inline side-by-side detail panel.
        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()

        val expandedListBounds = composeRule.onNodeWithTag("recent_people_list").getUnclippedBoundsInRoot()
        val detailBounds = composeRule.onNodeWithTag("recent_person_detail_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected inline detail panel (${detailBounds.left}) beside list (${expandedListBounds.right})",
            detailBounds.left >= expandedListBounds.right - 2.dp,
        )
    }

    @Test
    fun groupsChat_suppressesInternalRosterSplitUnderActiveHostAndRestoresWhenCollapsed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000601")
        val memberId = UUID.fromString("00000000-0000-0000-0000-000000000602")
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(GroupInfo(id = groupId, name = "Builders Guild", acceptNotices = true)),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 1L,
                        groupId = groupId,
                        fromId = memberId,
                        fromName = "Alice Builder",
                        text = "Hello builders!",
                        timestampMs = 1_700_000_000_000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupSessionRosters",
            mapOf(
                groupId to mapOf(
                    memberId to GroupSessionParticipant(agentId = memberId, name = "Alice Builder"),
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.CHAT,
                sidePaneVisible = sidePaneVisible,
                selectionState = selectionState,
            ) {
                ChatScreen(host = host)
            }
        }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("group_thread_chip_$groupId").performClick()
        advanceFrames()
        val _ = composeRule.onNodeWithTag("group_roster_toggle").performClick()
        advanceFrames()

        composeRule.onNodeWithTag("group_transcript_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("group_roster_pane").assertDoesNotExist()

        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("group_transcript_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_pane").assertIsDisplayed()
    }

    @Test
    fun offlineBuildStudio_suppressesInternalSplitUnderActiveHostAndRestoresWhenCollapsed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val state = OfflineBuildStudioState()
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.MORE,
                sidePaneVisible = sidePaneVisible,
                selectionState = selectionState,
            ) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                )
            }
        }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("offline_build_split_compact").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_split_expanded").assertDoesNotExist()

        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_split_compact").assertDoesNotExist()
    }

    @Test
    fun pipBoyInventory_routesTapToHostDetailInspectorSuppressesDuplicateInspectorAndRestoresWhenCollapsed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000701")
        val lockerId = UUID.fromString("00000000-0000-4000-8000-000000000702")
        val jumpsuitId = UUID.fromString("20000000-0000-4000-8000-000000000703")
        val jumpsuit = InventoryItem(
            id = jumpsuitId,
            parentId = lockerId,
            name = "Vault Jumpsuit",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "Standard issue Vault 101 jumpsuit",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
        )
        setSessionFlow(
            host.session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    lockerId to InventoryFolder(lockerId, rootId, "Gear Locker", -1, 1),
                ),
                items = linkedMapOf(
                    lockerId to listOf(jumpsuit),
                ),
                loaded = setOf(rootId, lockerId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.INVENTORY,
                sidePaneVisible = sidePaneVisible,
                selectionState = selectionState,
                layout = LayoutPacks.PIP_BOY,
            ) {
                InventoryScreen(host = host)
            }
        }
        advanceFrames()

        // Host split active: neither wide nor compact Pip-Boy inspector pane renders.
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("detail_inspector_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_inspector_empty").assertIsDisplayed()

        // Open folder and tap item -> populates InventoryDetailInspector in the 44% secondary pane.
        val _ = composeRule.onNodeWithText("Gear Locker").performClick()
        advanceFrames()
        val _ = composeRule.onNodeWithText("Vault Jumpsuit").performClick()
        advanceFrames()

        assertEquals(jumpsuitId, selectionState.selectedInventoryItemId)
        composeRule.onNodeWithTag("detail_inspector_empty").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("detail_inventory_item_name")
            .assertIsDisplayed()
            .assertTextContains("Vault Jumpsuit", substring = true)
        composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertDoesNotExist()

        // Collapsing host side pane restores Pip-Boy's internal side-by-side inspector pane.
        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_inspector_inventory").assertDoesNotExist()
    }

    @Test
    fun customThemeStudioSection_staysSingleColumnInNarrowBookPaneAndActiveHostSplit() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)
        var renderNarrowBookPane by mutableStateOf(true)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 412, top = 0, right = 428, bottom = 800),
            isSeparating = true,
        )

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            if (renderNarrowBookPane) {
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 840f, heightDp = 800f, posture = bookPosture),
                    LocalAdaptiveSheetSpec provides AdaptiveSheetSpec(
                        presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                        maxWidth = 412.dp,
                        twoColumn = true,
                    ),
                    LocalDecorativeMotionAllowed provides false,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                        Box(Modifier.width(412.dp)) {
                            CustomThemeStudioTabContent(
                                draftTheme = CustomTheme(name = "Book Test", colors = emptyMap()),
                                fallbackColors = emptyMap(),
                                contrastWarnings = emptyList(),
                                errorMessage = null,
                                statusMessage = null,
                                onDismissError = {},
                                onRenameTheme = {},
                                onSelectToken = {},
                            )
                        }
                    }
                }
            } else {
                TabletSplitHostFixture(
                    host = host,
                    destination = NavDestination.MORE,
                    sidePaneVisible = sidePaneVisible,
                    selectionState = selectionState,
                ) {
                    CustomThemeStudioTabContent(
                        draftTheme = CustomTheme(name = "Host Split Test", colors = emptyMap()),
                        fallbackColors = emptyMap(),
                        contrastWarnings = emptyList(),
                        errorMessage = null,
                        statusMessage = null,
                        onDismissError = {},
                        onRenameTheme = {},
                        onSelectToken = {},
                    )
                }
            }
        }
        advanceFrames()

        // Narrow BOOK half-pane (< 600dp) stays single-column even when adaptiveSpec.twoColumn == true.
        composeRule.onNodeWithTag("theme_studio_two_column_layout").assertDoesNotExist()

        // Inside an active NonWorldSplitHost primary pane on a 1280x800 tablet, stays single-column.
        composeRule.runOnUiThread { renderNarrowBookPane = false }
        advanceFrames()
        composeRule.onNodeWithTag("theme_studio_two_column_layout").assertDoesNotExist()

        // Collapsing the host side pane restores the two-column Theme Studio layout.
        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()
        val _ = composeRule.onNodeWithTag("theme_studio_two_column_layout").assertIsDisplayed()
    }

    @Test
    fun inventorySplit_selectsNonWearableShowsPrimaryActionAndOpensViaButtonOrRetap() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000801")
        val notecardId = UUID.fromString("20000000-0000-4000-8000-000000000802")
        val landmarkId = UUID.fromString("20000000-0000-4000-8000-000000000803")
        val shirtId = UUID.fromString("20000000-0000-4000-8000-000000000804")
        val notecard = InventoryItem(
            id = notecardId,
            parentId = rootId,
            name = "Welcome Guide",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "Orientation note",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000802"),
        )
        val landmark = InventoryItem(
            id = landmarkId,
            parentId = rootId,
            name = "Home Plaza",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = 3,
            description = "Main arrival point",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000803"),
        )
        val shirt = InventoryItem(
            id = shirtId,
            parentId = rootId,
            name = "Canvas Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "Everyday shirt",
            assetId = UUID.fromString("30000000-0000-4000-8000-000000000804"),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                ),
                items = linkedMapOf(
                    rootId to listOf(notecard, landmark, shirt),
                ),
                loaded = setOf(rootId),
            ),
        )
        host.inventoryPaneCoordinator.setDualPaneEnabled(false)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        val selectionState = NonWorldSplitSelectionState()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.INVENTORY,
                sidePaneVisible = true,
                selectionState = selectionState,
            ) {
                InventoryScreen(host = host)
            }
        }
        advanceFrames()

        // First tap selects the notecard and exposes the Read primary action without opening yet.
        val _ = composeRule.onNodeWithText("Welcome Guide").performClick()
        advanceFrames()
        assertEquals(notecardId, selectionState.selectedInventoryItemId)
        composeRule.onNodeWithTag("inventory_notecard_reader_modal").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("detail_inventory_action_open")
            .assertIsDisplayed()
            .assertTextContains("Read", substring = true)

        // Tapping the inspector primary action opens the notecard reader.
        val _ = composeRule.onNodeWithTag("detail_inventory_action_open").performClick()
        advanceFrames()
        val _ = composeRule.onNodeWithTag("inventory_notecard_reader_modal").assertIsDisplayed()

        // Close the reader, then re-tap the already-selected row to open it directly.
        val _ = composeRule.onNodeWithTag("inventory_notecard_close_button").performClick()
        advanceFrames()
        composeRule.onNodeWithTag("inventory_notecard_reader_modal").assertDoesNotExist()

        val _ = composeRule.onNode(hasText("Welcome Guide") and hasClickAction()).performClick()
        advanceFrames()
        val _ = composeRule.onNodeWithTag("inventory_notecard_reader_modal").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("inventory_notecard_close_button").performClick()
        advanceFrames()

        // Selecting a landmark exposes Teleport and opens the landmark confirm dialog.
        val _ = composeRule.onNodeWithText("Home Plaza").performClick()
        advanceFrames()
        val _ = composeRule.onNodeWithTag("detail_inventory_action_open")
            .assertIsDisplayed()
            .assertTextContains("Teleport", substring = true)
        val _ = composeRule.onNodeWithTag("detail_inventory_action_open").performClick()
        advanceFrames()
        val _ = composeRule.onNodeWithTag("inventory_landmark_confirm_dialog").assertIsDisplayed()

        // Selecting a wearable keeps Wear primary and hides detail_inventory_action_open.
        composeRule.runOnUiThread { selectionState.selectInventoryItem(shirt) }
        advanceFrames()
        composeRule.onNodeWithTag("detail_inventory_action_open").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("detail_inventory_action_wear").assertIsDisplayed()
    }

    @Test
    fun chatDetailInspector_isolatesReplyDraftAcrossThreadSwitches() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val peerA = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val peerB = UUID.fromString("00000000-0000-4000-8000-000000000902")
        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Im(peerA, "Alice Resident"))
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.CHAT,
                sidePaneVisible = true,
                selectionState = selectionState,
            ) {
                Box(Modifier.fillMaxSize())
            }
        }
        advanceFrames()

        // Thread context inspector shows Thread Context heading and never renders a duplicate reply composer.
        val _ = composeRule
            .onNodeWithText(app.getString(R.string.split_detail_chat_thread_context_title))
            .assertIsDisplayed()
        composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()
        composeRule.onNodeWithTag("detail_chat_reply_send").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Alice Resident")
        val _ = composeRule.onNodeWithTag("detail_chat_action_profile").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_chat_action_mute").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_chat_action_teleport").assertIsDisplayed()

        // Switching to Local Chat updates title and hides IM-specific actions.
        composeRule.runOnUiThread { selectionState.selectChatThread(ChatDetailSelection.Local) }
        advanceFrames()
        composeRule.onNodeWithTag("detail_chat_action_profile").assertDoesNotExist()
        composeRule.onNodeWithTag("detail_chat_action_teleport").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("detail_chat_context_card").assertIsDisplayed()

        // Switching to another IM peer updates title cleanly.
        composeRule.runOnUiThread {
            selectionState.selectChatThread(ChatDetailSelection.Im(peerB, "Bob Resident"))
        }
        advanceFrames()
        val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Bob Resident")
        val _ = composeRule.onNodeWithTag("detail_chat_action_profile").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_chat_action_teleport").assertIsDisplayed()
    }

    @Test
    fun chatDetailInspector_rendersImConferenceAndGroupMessagesAndSwitchesCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000910")
        val peerA = UUID.fromString("00000000-0000-4000-8000-000000000911")
        val confId = UUID.fromString("00000000-0000-4000-8000-000000000912")
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000000913")
        val imSessionKey = Messages.imSessionId(selfId, peerA)
        val prevChatLogsEnabled = host.chatLogsEnabled.value
        host.setChatLogsEnabled(false)

        setSessionAgentId(host.session, selfId)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = peerA,
                    fromName = "Local Greeter",
                    text = "Local plaza hello",
                    timestampMs = 1000L,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Alice Resident",
                    text = "Incoming IM from Alice",
                    sessionId = imSessionKey,
                    outgoing = false,
                    timestampMs = 2000L,
                ),
                ChatEntry(
                    id = 3L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Me Resident",
                    text = "Outgoing IM reply to Alice",
                    sessionId = imSessionKey,
                    outgoing = true,
                    timestampMs = 3000L,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceChat",
            mapOf(
                confId to listOf(
                    ConferenceChatEntry(
                        id = 10L,
                        sessionId = confId,
                        fromId = peerA,
                        fromName = "Cara Resident",
                        text = "Incoming conference update",
                        outgoing = false,
                        timestampMs = 4000L,
                    ),
                    ConferenceChatEntry(
                        id = 11L,
                        sessionId = confId,
                        fromId = selfId,
                        fromName = "Me Resident",
                        text = "Outgoing conference reply",
                        outgoing = true,
                        timestampMs = 5000L,
                    ),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_groupChat",
            mapOf(
                groupId to listOf(
                    GroupChatEntry(
                        id = 20L,
                        groupId = groupId,
                        fromId = peerA,
                        fromName = "Eve Resident",
                        text = "Incoming group notice",
                        outgoing = false,
                        timestampMs = 6000L,
                    ),
                    GroupChatEntry(
                        id = 21L,
                        groupId = groupId,
                        fromId = selfId,
                        fromName = "Me Resident",
                        text = "Outgoing group reply",
                        outgoing = true,
                        timestampMs = 7000L,
                    ),
                ),
            ),
        )

        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Im(peerA, "Alice Resident"))
        }

        fun onInspectorText(text: String) = composeRule.onNode(
            hasText(text) and hasAnyAncestor(hasTestTag("detail_inspector_chat")),
        )

        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                TabletSplitHostFixture(
                    host = host,
                    destination = NavDestination.CHAT,
                    sidePaneVisible = true,
                    selectionState = selectionState,
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
            advanceFrames()

            // IM thread shows peer context & quick actions without duplicating message transcript or reply input.
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Alice Resident")
            val _ = composeRule.onNodeWithTag("detail_chat_action_profile").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_chat_action_mute").assertIsDisplayed()
            composeRule.onNodeWithTag("detail_chat_reply_input").assertDoesNotExist()
            composeRule.onNodeWithTag("detail_chat_messages_card").assertDoesNotExist()
            onInspectorText("Incoming IM from Alice").assertDoesNotExist()
            onInspectorText("Outgoing IM reply to Alice").assertDoesNotExist()

            // Switching to Conference shows participant roster without message text echo.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Conference(confId, "Design Sync"))
            }
            advanceFrames()
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Design Sync")
            val _ = onInspectorText("Cara Resident").assertIsDisplayed()
            onInspectorText("Incoming conference update").assertDoesNotExist()

            // Switching to Group shows GroupRosterStateCollector participant roster without message text echo.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Group(groupId, "Builders Guild"))
            }
            advanceFrames()
            val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Builders Guild")
            val _ = composeRule.onNodeWithTag("detail_chat_group_roster_section").assertIsDisplayed()
            val _ = onInspectorText("Eve Resident").assertIsDisplayed()
            onInspectorText("Incoming group notice").assertDoesNotExist()

            // Switching to Local shows local speaker context without message text echo.
            composeRule.runOnUiThread {
                selectionState.selectChatThread(ChatDetailSelection.Local)
            }
            advanceFrames()
            val _ = onInspectorText("Local Greeter").assertIsDisplayed()
            onInspectorText("Local plaza hello").assertDoesNotExist()
        } finally {
            setSessionAgentId(host.session, null)
            setSessionFlow(host.session, "_chat", emptyList<ChatEntry>())
            setSessionFlow(host.session, "_conferenceChat", emptyMap<UUID, List<ConferenceChatEntry>>())
            setSessionFlow(host.session, "_groupChat", emptyMap<UUID, List<GroupChatEntry>>())
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            host.setChatLogsEnabled(prevChatLogsEnabled)
        }
    }

    @Test
    fun chatDetailInspector_disconnectedNullSelfIdShowsEmptyPlaceholderSafely() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val offlineStatus = app.getString(FeatureSocialR.string.presence_status_offline)
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000920")
        val peerA = UUID.fromString("00000000-0000-4000-8000-000000000921")

        setSessionAgentId(host.session, null)
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Alice Resident",
                    text = "Prior connected session IM",
                    sessionId = Messages.imSessionId(selfId, peerA),
                    timestampMs = 1000L,
                ),
            ),
        )

        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Im(peerA, "Alice Resident"))
        }

        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                TabletSplitHostFixture(
                    host = host,
                    destination = NavDestination.CHAT,
                    sidePaneVisible = true,
                    selectionState = selectionState,
                ) {
                    Box(Modifier.fillMaxSize())
                }
            }
            advanceFrames()

            val _ = composeRule.onNodeWithText(offlineStatus).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("detail_chat_action_mute").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("detail_chat_action_teleport").assertIsNotEnabled()
            composeRule.onNodeWithText("Prior connected session IM").assertDoesNotExist()
        } finally {
            setSessionFlow(host.session, "_chat", emptyList<ChatEntry>())
        }
    }

    @Test
    fun pipBoyDualPaneInventory_collapsesInternalWideSplitAndProvidesInSplitCockpitPane() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000951")
        setSessionFlow(
            host.session,
            "_inventory",
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                ),
                items = emptyMap(),
                loaded = setOf(rootId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        host.inventoryPaneCoordinator.setDualPaneEnabled(true)
        val selectionState = NonWorldSplitSelectionState()

        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                TabletSplitHostFixture(
                    host = host,
                    destination = NavDestination.INVENTORY,
                    sidePaneVisible = true,
                    selectionState = selectionState,
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    InventoryScreen(host = host)
                }
            }
            advanceFrames()

            // Dual-pane inventory has isSplitSecondaryPaneVisible=true and isSplitDetailPaneActive=false.
            assertTrue(selectionState.isSplitSecondaryPaneVisible)
            assertTrue(!selectionState.isSplitDetailPaneActive)
            val _ = composeRule.onNodeWithTag("inventory_dual_pane_secondary_host").assertIsDisplayed()
            // Internal two-column Pip-Boy inspector pane must not nest inside dual-pane inventory.
            composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertDoesNotExist()
            // Secondary pane receives LocalInSplitCockpitPane = true, so Pip-Boy docks thumb tabs at top
            // (contrast with primary pane where LocalInSplitCockpitPane = false and tabs dock at bottom).
            val primaryHostBounds = composeRule.onNodeWithTag("non_world_split_primary_pane")
                .getUnclippedBoundsInRoot()
            val primaryThumbTabsBounds = composeRule.onNode(
                hasTestTag("inventory_pipboy_thumb_tabs") and
                    hasAnyAncestor(hasTestTag("non_world_split_primary_pane")),
            ).getUnclippedBoundsInRoot()
            val primaryMidY = (primaryHostBounds.top + primaryHostBounds.bottom) / 2
            assertTrue(
                "Expected primary pane Pip-Boy thumb tabs to dock at bottom when LocalInSplitCockpitPane=false " +
                    "(tabsTop=${primaryThumbTabsBounds.top}, hostMid=$primaryMidY)",
                primaryThumbTabsBounds.top > primaryMidY,
            )

            val secondaryHostBounds = composeRule.onNodeWithTag("inventory_dual_pane_secondary_host")
                .getUnclippedBoundsInRoot()
            val secondaryThumbTabsBounds = composeRule.onNode(
                hasTestTag("inventory_pipboy_thumb_tabs") and
                    hasAnyAncestor(hasTestTag("inventory_dual_pane_secondary_host")),
            ).getUnclippedBoundsInRoot()
            val hostMidY = (secondaryHostBounds.top + secondaryHostBounds.bottom) / 2
            assertTrue(
                "Expected secondary pane Pip-Boy thumb tabs to dock at top when LocalInSplitCockpitPane=true " +
                    "(tabsTop=${secondaryThumbTabsBounds.top}, hostMid=$hostMidY)",
                secondaryThumbTabsBounds.top < hostMidY,
            )
        } finally {
            host.inventoryPaneCoordinator.setDualPaneEnabled(false)
        }
    }

    @Test
    fun assetUploadScreen_suppressesInternalSplitUnderActiveHostAndRestoresWhenCollapsed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        val selectionState = NonWorldSplitSelectionState()
        var sidePaneVisible by mutableStateOf(true)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TabletSplitHostFixture(
                host = host,
                destination = NavDestination.INVENTORY,
                sidePaneVisible = sidePaneVisible,
                selectionState = selectionState,
            ) {
                AssetUploadScreen(host = host)
            }
        }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("upload_studio_single_column_layout").assertIsDisplayed()
        composeRule.onNodeWithTag("upload_studio_two_pane_layout").assertDoesNotExist()

        composeRule.runOnUiThread { sidePaneVisible = false }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("upload_studio_two_pane_layout").assertIsDisplayed()
        composeRule.onNodeWithTag("upload_studio_single_column_layout").assertDoesNotExist()
    }

    @Test
    fun peopleHubNearbyTab_clampsPersistentSidePaneToMapOnlyAndRestoresFriendsControls() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = UUID.fromString("00000000-0000-0000-0000-000000000991"),
                    name = "Nearby Resident",
                    x = 135,
                    y = 130,
                    z = 25,
                    distance = 7.3,
                ),
            ),
        )
        val selectionState = NonWorldSplitSelectionState()
        var paneMode by mutableStateOf(PersistentSidePaneMode.MAP)
        var explicitSidePaneModeDestination by mutableStateOf<NavDestination?>(null)

        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                val density = LocalDensity.current
                val widthPx = with(density) { 1280.dp.toPx() }
                val heightPx = with(density) { 800.dp.toPx() }
                val activePeopleHubTab by host.activePeopleHubTab.collectAsStateWithLifecycle()
                val effectiveDestination = resolveEffectiveSplitDestination(
                    destination = NavDestination.FRIENDS,
                    activeMoreSubscreen = null,
                    activePeopleHubTab = activePeopleHubTab,
                )
                CompositionLocalProvider(
                    LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                    LocalDecorativeMotionAllowed provides false,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = host,
                                destination = NavDestination.FRIENDS,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = widthPx,
                                containerHeightPx = heightPx,
                                paneMode = paneMode,
                                onCyclePaneMode = {
                                    val next = cyclePersistentSidePane(
                                        destination = NavDestination.FRIENDS,
                                        paneMode = paneMode,
                                        explicitSidePaneModeDestination = explicitSidePaneModeDestination,
                                        activePeopleHubTab = activePeopleHubTab,
                                    )
                                    paneMode = next.paneMode
                                    explicitSidePaneModeDestination = next.explicitSidePaneModeDestination
                                },
                                onSelectPaneMode = { selected ->
                                    val allowed = allowedSidePaneModesFor(effectiveDestination)
                                    if (allowed.size > 1 && selected in allowed) {
                                        paneMode = selected
                                        explicitSidePaneModeDestination = effectiveDestination
                                    }
                                },
                                sidePaneVisible = true,
                                selectionState = selectionState,
                                hasExplicitPaneMode = explicitSidePaneModeDestination == effectiveDestination,
                            ) {
                                PeopleHubScreen(host = host)
                            }
                        }
                    }
                }
            }
            advanceFrames()

            // Friends tab shows all mode chips; explicitly select BOTH mode for FRIENDS.
            val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("persistent_pane_mode_chip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("persistent_pane_mode_radar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("persistent_pane_mode_chip").performClick()
            advanceFrames()
            assertEquals(PersistentSidePaneMode.BOTH, paneMode)
            assertEquals(NavDestination.FRIENDS, explicitSidePaneModeDestination)
            val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertIsDisplayed()

            // Switching to Nearby clamps side pane to Map-only and hides Both and Radar chips.
            val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").performClick()
            advanceFrames()
            val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertIsDisplayed()
            composeRule.onNodeWithTag("persistent_pane_radar_section").assertDoesNotExist()
            composeRule.onNodeWithTag("persistent_pane_mode_chip").assertDoesNotExist()
            composeRule.onNodeWithTag("persistent_pane_mode_radar").assertDoesNotExist()
            assertEquals(NavDestination.FRIENDS, explicitSidePaneModeDestination)

            // Returning to Friends restores mode chips and preserves the user's explicit BOTH mode.
            val _ = composeRule.onNodeWithTag("people_hub_tab_friends").performClick()
            advanceFrames()
            val _ = composeRule.onNodeWithTag("persistent_pane_mode_chip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("persistent_pane_mode_radar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("persistent_pane_radar_section").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("persistent_pane_map_section").assertIsDisplayed()
        } finally {
            host.activePeopleHubTab.value = null
            setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        }
    }
}
