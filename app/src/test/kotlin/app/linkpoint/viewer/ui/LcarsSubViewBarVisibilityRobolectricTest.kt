package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LcarsDecorativeLabelKey
import app.linkpoint.viewer.ui.components.LocalLcarsRailHostedSubViewKey
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LcarsSubViewBarVisibilityRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun lcarsLayout() = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

    private fun prim(localId: Long): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = 0L,
        position = Vec3(128f, 128f, 24f),
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        textures = TextureEntry(
            FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        ),
    )

    @Composable
    private fun makeLcarsState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
        navLayout: NavigationLayoutProjection = NavigationLayoutProjection.DEFAULT,
    ): ShellChromeState = ShellChromeState(
        title = "LCARS",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,000",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        navLayout = navLayout,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    private fun tabTagFor(screenKey: String, entryId: String): String = when (screenKey) {
        ScreenSubViewRegistry.SCREEN_CHAT -> when (entryId) {
            "local" -> "chat_tab_local"
            "im" -> "chat_tab_messages"
            else -> "chat_tab_groups"
        }

        ScreenSubViewRegistry.SCREEN_PEOPLE -> "people_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_CONTACTS -> "contacts_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_RADAR -> "radar_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_MAP -> "map_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_INVENTORY -> "inventory_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_MUTE_LIST -> "blocked_filter_$entryId"

        ScreenSubViewRegistry.SCREEN_PARCEL -> "parcel_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_SEARCH -> "grid_search_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_PROFILE -> "profile_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_OUTFITS -> when (entryId) {
            "outfits" -> "outfits_tab_outfits"
            "saved" -> "outfits_tab_saved"
            "starters" -> "outfits_tab_starters"
            else -> "outfits_tab_appearance"
        }

        ScreenSubViewRegistry.SCREEN_CALENDAR -> "calendar_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_ASSET_BLACKLIST -> "blacklist_scope_$entryId"

        ScreenSubViewRegistry.SCREEN_ROUTINES_AND_RULES -> "automation_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_SOUND -> "sound_screen_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_DESTINATIONS -> "destinations_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_GESTURES -> "gestures_tab_$entryId"

        else -> "subview_tab_${screenKey.lowercase()}_$entryId"
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactLcarsRendersSubViewBarForAll19LiveShellScreensWithAccessibleTouchTargets() {
        val host = testHost()
        assertEquals(27, ScreenSubViewRegistry.LIVE_SHELL_SCREENS.size)

        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.LIVE_SHELL_SCREENS.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = false,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                        ),
                    ) {
                        Column(Modifier.fillMaxSize()) {
                            SubViewBarHost(
                                host = host,
                                screenKey = activeScreenKey,
                            )
                        }
                    }
                }
            }
        }

        for (screenKey in ScreenSubViewRegistry.LIVE_SHELL_SCREENS) {
            composeRule.runOnUiThread {
                activeScreenKey = screenKey
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shell_lcars_rail").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()

            val entries = host.subViews.entriesFor(screenKey)
            assertTrue("Expected non-empty sub-views for $screenKey", entries.isNotEmpty())
            val firstTag = tabTagFor(screenKey, entries.first().id)
            val firstBounds = composeRule.onNodeWithTag(firstTag)
                .assertExists()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for $screenKey/$firstTag, was ${firstBounds.height}",
                firstBounds.height >= 48.dp,
            )

            if (entries.size > 1) {
                val secondEntry = entries[1]
                val secondTag = tabTagFor(screenKey, secondEntry.id)
                val _ = composeRule.onNodeWithTag(secondTag).performClick()
                composeRule.waitForIdle()
                assertEquals(
                    "Expected tapping $secondTag to select ${secondEntry.id} for $screenKey",
                    secondEntry.id,
                    host.subViews.activeSubViews.value[screenKey],
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsSuppressesBarOnlyWhenRailHostsMatchingScreenKey() {
        val host = testHost()
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var hostedScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_CHAT)
        var hideOnLcars by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = true,
                            selected = selectedDestination,
                            onSelect = { selectedDestination = it },
                        ),
                    ) {
                        Column(Modifier.fillMaxSize()) {
                            SubViewBarHost(
                                host = host,
                                screenKey = hostedScreenKey,
                                hideOnLcars = hideOnLcars,
                            )
                        }
                    }
                }
            }
        }

        // Wide LCARS with CHAT active: rail hosts CHAT, so SubViewBarHost suppresses duplicate bar.
        val _ = composeRule.onNodeWithTag("shell_lcars_rail").assertExists()
        val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
        composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()

        // Same wide LCARS rail hosting CHAT, but SubViewBarHost asks for INVENTORY (not hosted by rail): bar renders.
        composeRule.runOnUiThread {
            hostedScreenKey = ScreenSubViewRegistry.SCREEN_INVENTORY
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()

        // Wide LCARS with WORLD active: rail hosts no sub-views, so SubViewBarHost renders for any live screen key.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.WORLD
            hostedScreenKey = ScreenSubViewRegistry.SCREEN_CHAT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lcars_subview_group_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()

        // Wide LCARS with CHAT active and hideOnLcars = false (split-cockpit pane): bar stays visible.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.CHAT
            hostedScreenKey = ScreenSubViewRegistry.SCREEN_CHAT
            hideOnLcars = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun buildStudioRendersAll8TabsOnCompactLcars() {
        verifyBuildStudioTabsOnLcars(isWide = false, widthDp = 360, heightDp = 800)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun buildStudioRendersAll8TabsOnWideLcars() {
        verifyBuildStudioTabsOnLcars(isWide = true, widthDp = 1024, heightDp = 768)
    }

    private fun verifyBuildStudioTabsOnLcars(
        isWide: Boolean,
        widthDp: Int,
        heightDp: Int,
    ) {
        val host = testHost()
        val obj = prim(localId = 901L)
        host.session.scene.putForTest(obj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = widthDp.dp, height = heightDp.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = isWide,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                        ),
                    ) {
                        BuildStudioSheet(
                            host = host,
                            selectedObject = obj,
                            initialTab = BuildStudioTab.OBJECT,
                            onClose = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
        assertEquals(10, BuildStudioTab.entries.size)
        for (tab in BuildStudioTab.entries) {
            val tag = "build_tab_${tab.name.lowercase()}"
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val bounds = node.assertExists().getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for $tag, was ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun peopleHubRendersAll5TabsOnCompactLcars() {
        verifyPeopleHubTabsOnLcars(isWide = false, widthDp = 360, heightDp = 800)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun peopleHubRendersAll5TabsOnWideLcarsEvenWhenRailHostsPeopleSubViews() {
        verifyPeopleHubTabsOnLcars(isWide = true, widthDp = 1024, heightDp = 768)
    }

    private fun verifyPeopleHubTabsOnLcars(
        isWide: Boolean,
        widthDp: Int,
        heightDp: Int,
    ) {
        val host = testHost()
        host.activePeopleHubTab.value = PeopleHubTab.FRIENDS.name

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = widthDp.dp, height = heightDp.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = isWide,
                            selected = NavDestination.FRIENDS,
                            onSelect = {},
                        ),
                    ) {
                        PeopleHubScreen(host = host)
                    }
                }
            }
        }

        composeRule.waitForIdle()
        if (isWide) {
            composeRule.onNodeWithTag("lcars_subview_group_people").assertDoesNotExist()
        } else {
            composeRule.onNodeWithTag("shell_lcars_rail").assertDoesNotExist()
        }
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
        assertEquals(5, PeopleHubTab.entries.size)
        for (tab in PeopleHubTab.entries) {
            val tag = "people_hub_tab_${tab.name.lowercase()}"
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val bounds = node.assertExists().getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for $tag, was ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }
        val _ = composeRule.onNodeWithTag("people_subscreen_filter_strip_people").assertIsDisplayed()
        for (entryId in listOf("all", "online", "offline")) {
            val bounds = composeRule.onNodeWithTag("people_tab_$entryId").assertExists().getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for people_tab_$entryId, was ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsRailRendersLocalizedShortLabelsAndFullContentDescriptions() {
        RuntimeEnvironment.setQualifiers("+de")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = true,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val localTab = composeRule.onNodeWithTag("lcars_subview_chat_local").assertExists()
        assertEquals(
            "LOK",
            composeRule.onNodeWithTag("lcars_subview_chat_local_label", useUnmergedTree = true)
                .fetchSemanticsNode().config.getOrNull(LcarsDecorativeLabelKey),
        )
        val _ = localTab.assertContentDescriptionEquals("Lokal")

        val imTab = composeRule.onNodeWithTag("lcars_subview_chat_im").assertExists()
        assertEquals(
            "NACHRICHT",
            composeRule.onNodeWithTag("lcars_subview_chat_im_label", useUnmergedTree = true)
                .fetchSemanticsNode().config.getOrNull(LcarsDecorativeLabelKey),
        )
        val _ = imTab.assertContentDescriptionEquals("Nachrichten")

        val groupTab = composeRule.onNodeWithTag("lcars_subview_chat_group").assertExists()
        assertEquals(
            "GRUP",
            composeRule.onNodeWithTag("lcars_subview_chat_group_label", useUnmergedTree = true)
                .fetchSemanticsNode().config.getOrNull(LcarsDecorativeLabelKey),
        )
        val _ = groupTab.assertContentDescriptionEquals("Gruppen")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun subViewBarHostRendersLocalizedFullLabelsForNonChatScreens() {
        RuntimeEnvironment.setQualifiers("+de")
        val host = testHost()
        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_PEOPLE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = false,
                            selected = NavDestination.FRIENDS,
                            onSelect = {},
                        ),
                    ) {
                        Column(Modifier.fillMaxSize()) {
                            SubViewBarHost(
                                host = host,
                                screenKey = activeScreenKey,
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("people_tab_all").assertExists().assertTextContains("ALLE FREUNDE")

        composeRule.runOnUiThread {
            activeScreenKey = ScreenSubViewRegistry.SCREEN_TRANSACTIONS
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("subview_tab_transactions_payments")
            .assertExists()
            .assertTextContains("ZAHLUNGEN")
        val _ = composeRule.onNodeWithTag("subview_tab_transactions_receipts")
            .assertExists()
            .assertTextContains("BELEGE")
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun sampleInboxInventory(itemCount: Int): InventoryState {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val inboxFolderId = UUID.fromString("00000000-0000-4000-8000-000000000202")
        val inboxItems = List(itemCount) { index ->
            InventoryItem(
                id = UUID(0L, 1000L + index),
                parentId = inboxFolderId,
                name = "Gift $index",
                assetType = InventoryActionLogic.ASSET_OBJECT,
                invType = 6,
                description = "",
                assetId = null,
                ownerMask = InventoryItem.PERM_COPY,
            )
        }
        return InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                inboxFolderId to InventoryFolder(inboxFolderId, rootId, "Received Items", 50, 1),
            ),
            items = linkedMapOf(inboxFolderId to inboxItems),
            loaded = setOf(rootId, inboxFolderId),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsRailGatesMarketplaceOnLocalAndOpenSimAndFallsBackToAll() {
        val host = testHost()
        val originalProfile = host.session.gridCapabilityProfile.value
        val originalSelection = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY] ?: "all"
        try {
            setSessionFlow(
                host.session,
                "_gridCapabilityProfile",
                GridCapabilityProfile(platform = GridPlatform.SECOND_LIFE),
            )
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "marketplace")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeLcarsState(
                                isWide = true,
                                selected = NavDestination.INVENTORY,
                                onSelect = {},
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Second Life grid keeps Marketplace visible and selected in wide LCARS rail.
            val _ = composeRule.onNodeWithTag("lcars_subview_inventory_marketplace")
                .assertExists()
                .assertIsSelected()

            // Local grid hides Marketplace and falls back active selection to "all".
            composeRule.runOnUiThread {
                setSessionFlow(
                    host.session,
                    "_gridCapabilityProfile",
                    GridCapabilityProfile(platform = GridPlatform.LOCAL),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("lcars_subview_inventory_marketplace").assertDoesNotExist()
            assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
            val _ = composeRule.onNodeWithTag("lcars_subview_inventory_all")
                .assertExists()
                .assertIsSelected()

            // OpenSim grid also hides Marketplace and falls back if "marketplace" is selected.
            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "marketplace")
                setSessionFlow(
                    host.session,
                    "_gridCapabilityProfile",
                    GridCapabilityProfile(platform = GridPlatform.OPENSIM),
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("lcars_subview_inventory_marketplace").assertDoesNotExist()
            assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
            val _ = composeRule.onNodeWithTag("lcars_subview_inventory_all")
                .assertExists()
                .assertIsSelected()
        } finally {
            setSessionFlow(host.session, "_gridCapabilityProfile", originalProfile)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, originalSelection)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsRailDisplaysLiveChatAndInboxBadgesAndClearsLocalChatRead() {
        val host = testHost()
        val originalUnread = host.session.chatUnreadState.value
        val originalNotices = host.session.unreadNoticeCount.value
        val originalInventory = host.session.inventory.value
        val originalChatSelection = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_CHAT] ?: "local"
        val imSessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
            setSessionFlow(
                host.session,
                "_chatUnreadState",
                ChatUnreadState(
                    localCount = 3,
                    imCounts = mapOf(imSessionId to 5),
                    groupCounts = mapOf(groupId to 2),
                ),
            )
            setSessionFlow(host.session, "_unreadNoticeCount", 4)
            setSessionFlow(host.session, "_inventory", sampleInboxInventory(itemCount = 2))

            var selectedDestination by mutableStateOf(NavDestination.CHAT)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeLcarsState(
                                isWide = true,
                                selected = selectedDestination,
                                onSelect = { selectedDestination = it },
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Chat rail rows show live badges, unread-inclusive content descriptions, and 48.dp rail touch targets.
            val localRow = composeRule.onNodeWithTag("lcars_subview_chat_local").assertExists()
            val _ = localRow.assertContentDescriptionEquals("Local, 3 unread")
            val localBounds = localRow.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target width for lcars_subview_chat_local, was ${localBounds.width}",
                localBounds.width >= 48.dp,
            )
            assertTrue(
                "Expected >= 48.dp touch target height for lcars_subview_chat_local, was ${localBounds.height}",
                localBounds.height >= 48.dp,
            )
            assertEquals(
                "3",
                composeRule.onNodeWithTag("lcars_subview_chat_local_badge", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .onChild()
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(LcarsDecorativeLabelKey),
            )

            val imRow = composeRule.onNodeWithTag("lcars_subview_chat_im")
                .assertExists()
                .assertContentDescriptionEquals("Messages, 5 unread")
            val imBounds = imRow.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for lcars_subview_chat_im, was ${imBounds.height}",
                imBounds.height >= 48.dp,
            )
            assertEquals(
                "5",
                composeRule.onNodeWithTag("lcars_subview_chat_im_badge", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .onChild()
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(LcarsDecorativeLabelKey),
            )

            // Group badge combines group chat unread (2) + unread notices (4) = 6.
            val groupRow = composeRule.onNodeWithTag("lcars_subview_chat_group")
                .assertExists()
                .assertContentDescriptionEquals("Groups, 6 unread")
            val groupBounds = groupRow.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for lcars_subview_chat_group, was ${groupBounds.height}",
                groupBounds.height >= 48.dp,
            )
            assertEquals(
                "6",
                composeRule.onNodeWithTag("lcars_subview_chat_group_badge", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .onChild()
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(LcarsDecorativeLabelKey),
            )

            // Clicking "local" in the wide LCARS rail marks local chat read and clears its badge.
            val _ = localRow.performClick()
            composeRule.waitForIdle()
            assertEquals("local", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_CHAT])
            assertEquals(0, host.session.chatUnreadState.value.localCount)
            composeRule.onNodeWithTag("lcars_subview_chat_local_badge", useUnmergedTree = true).assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("lcars_subview_chat_local")
                .assertExists()
                .assertContentDescriptionEquals("Local")

            // Switch to Inventory and verify received items inbox badge and content description.
            composeRule.runOnUiThread {
                selectedDestination = NavDestination.INVENTORY
            }
            composeRule.waitForIdle()
            val inboxRow = composeRule.onNodeWithTag("lcars_subview_inventory_inbox").assertExists()
            val _ = inboxRow.performScrollTo()
            composeRule.waitForIdle()
            val _ = inboxRow.assertContentDescriptionEquals("Inbox, 2 unread")
            val inboxBounds = inboxRow.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target width for lcars_subview_inventory_inbox, was ${inboxBounds.width}",
                inboxBounds.width >= 48.dp,
            )
            assertTrue(
                "Expected >= 48.dp touch target height for lcars_subview_inventory_inbox, was ${inboxBounds.height}",
                inboxBounds.height >= 48.dp,
            )
            assertEquals(
                "2",
                composeRule.onNodeWithTag("lcars_subview_inventory_inbox_badge", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .onChild()
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(LcarsDecorativeLabelKey),
            )
        } finally {
            setSessionFlow(host.session, "_chatUnreadState", originalUnread)
            setSessionFlow(host.session, "_unreadNoticeCount", originalNotices)
            setSessionFlow(host.session, "_inventory", originalInventory)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, originalChatSelection)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun subViewBarHostMaintainsMarketplaceGatingBadgesAndLocalChatReadParity() {
        val host = testHost()
        val originalProfile = host.session.gridCapabilityProfile.value
        val originalUnread = host.session.chatUnreadState.value
        val originalNotices = host.session.unreadNoticeCount.value
        val originalInventory = host.session.inventory.value
        val originalChatSelection = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_CHAT] ?: "local"
        val originalInvSelection = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY] ?: "all"
        val imSessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "marketplace")
            setSessionFlow(
                host.session,
                "_gridCapabilityProfile",
                GridCapabilityProfile(platform = GridPlatform.OPENSIM),
            )
            setSessionFlow(
                host.session,
                "_chatUnreadState",
                ChatUnreadState(
                    localCount = 2,
                    imCounts = mapOf(imSessionId to 3),
                    groupCounts = mapOf(groupId to 1),
                ),
            )
            setSessionFlow(host.session, "_unreadNoticeCount", 2)
            setSessionFlow(host.session, "_inventory", sampleInboxInventory(itemCount = 3))

            var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_INVENTORY)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeLcarsState(
                                isWide = false,
                                selected = NavDestination.INVENTORY,
                                onSelect = {},
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = activeScreenKey,
                                )
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Compact LCARS SubViewBarHost hides Marketplace on OpenSim, falls back to "all", and shows inbox badge.
            composeRule.onNodeWithTag("inventory_tab_marketplace").assertDoesNotExist()
            assertEquals("all", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_INVENTORY])
            val _ = composeRule.onNodeWithTag("inventory_tab_all").assertExists().assertIsSelected()
            val _ = composeRule.onNodeWithTag("inventory_tab_inbox_badge")
                .assertIsDisplayed()
                .assertTextContains("3")

            // Switch to Chat and verify chat badges + markLocalChatRead on local tab tap.
            composeRule.runOnUiThread {
                activeScreenKey = ScreenSubViewRegistry.SCREEN_CHAT
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("chat_tab_local_badge")
                .assertIsDisplayed()
                .assertTextContains("2")
            val _ = composeRule.onNodeWithTag("chat_tab_messages_badge")
                .assertIsDisplayed()
                .assertTextContains("3")
            val _ = composeRule.onNodeWithTag("chat_tab_groups_badge")
                .assertIsDisplayed()
                .assertTextContains("3")

            val _ = composeRule.onNodeWithTag("chat_tab_local").performClick()
            composeRule.waitForIdle()
            assertEquals("local", host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_CHAT])
            assertEquals(0, host.session.chatUnreadState.value.localCount)
            composeRule.onNodeWithTag("chat_tab_local_badge").assertDoesNotExist()
        } finally {
            setSessionFlow(host.session, "_gridCapabilityProfile", originalProfile)
            setSessionFlow(host.session, "_chatUnreadState", originalUnread)
            setSessionFlow(host.session, "_unreadNoticeCount", originalNotices)
            setSessionFlow(host.session, "_inventory", originalInventory)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, originalChatSelection)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, originalInvSelection)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsFallsBackToSegmentedBarWhenActiveDestinationIsHiddenFromWideItems() {
        val host = testHost()
        val hideableDestinations = listOf(
            NavDestination.CHAT to ScreenSubViewRegistry.SCREEN_CHAT,
            NavDestination.RADAR to ScreenSubViewRegistry.SCREEN_RADAR,
            NavDestination.MAP to ScreenSubViewRegistry.SCREEN_MAP,
            NavDestination.INVENTORY to ScreenSubViewRegistry.SCREEN_INVENTORY,
            NavDestination.OUTFITS to ScreenSubViewRegistry.SCREEN_OUTFITS,
            NavDestination.OBJECTS to ScreenSubViewRegistry.SCREEN_OBJECTS,
            NavDestination.PARCEL to ScreenSubViewRegistry.SCREEN_PARCEL,
            NavDestination.TRANSACTIONS to ScreenSubViewRegistry.SCREEN_TRANSACTIONS,
            NavDestination.MUTE_LIST to ScreenSubViewRegistry.SCREEN_MUTE_LIST,
        )
        val originalSelections = hideableDestinations.associate { (_, screenKey) ->
            screenKey to host.subViews.activeSubViews.value[screenKey]
        }
        val originalMoreSubscreen = host.activeMoreSubscreen.value

        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_CHAT)
        var navLayout by mutableStateOf(
            NavigationLayoutProjection(
                wideItems = listOf(NavDestination.WORLD, NavDestination.MORE),
            ),
        )
        var observedHostedKey: String? = "uninitialized"

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeLcarsState(
                                isWide = true,
                                selected = selectedDestination,
                                onSelect = { selectedDestination = it },
                                navLayout = navLayout,
                            ),
                        ) {
                            observedHostedKey = LocalLcarsRailHostedSubViewKey.current
                            Column(Modifier.fillMaxSize()) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = activeScreenKey,
                                )
                            }
                        }
                    }
                }
            }

            // All 9 hideable destinations fall back to ThemedSegmentedSubViewBar when hidden from wideItems.
            for ((destination, screenKey) in hideableDestinations) {
                composeRule.runOnUiThread {
                    selectedDestination = destination
                    activeScreenKey = screenKey
                    navLayout = NavigationLayoutProjection(
                        wideItems = NavDestination.ALL_ITEMS.filterNot { it == destination },
                    )
                }
                composeRule.waitForIdle()

                assertNull(
                    "Expected LocalLcarsRailHostedSubViewKey to be null when $destination is hidden",
                    observedHostedKey,
                )
                val _ = composeRule.onNodeWithTag("shell_lcars_rail").assertExists()
                composeRule.onNodeWithTag("nav_tab_${destination.testTagKey}").assertDoesNotExist()
                composeRule.onNodeWithTag("lcars_subview_group_${screenKey.lowercase()}").assertDoesNotExist()
                val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()

                val entries = host.subViews.entriesFor(screenKey)
                assertTrue("Expected non-empty sub-views for $screenKey", entries.isNotEmpty())
                if (entries.size > 1) {
                    val targetEntry = entries.firstOrNull {
                        it.id != host.subViews.activeSubViews.value[screenKey]
                    } ?: entries[1]
                    val targetTag = tabTagFor(screenKey, targetEntry.id)
                    val _ = composeRule.onNodeWithTag(targetTag).performClick()
                    composeRule.waitForIdle()
                    assertEquals(
                        "Expected tapping $targetTag to select ${targetEntry.id} for $screenKey",
                        targetEntry.id,
                        host.subViews.activeSubViews.value[screenKey],
                    )
                }
            }

            // Switching to a visible destination in wideItems restores inline rail hosting and bar suppression.
            composeRule.runOnUiThread {
                selectedDestination = NavDestination.MAP
                activeScreenKey = ScreenSubViewRegistry.SCREEN_MAP
                navLayout = NavigationLayoutProjection(
                    wideItems = listOf(NavDestination.WORLD, NavDestination.MAP, NavDestination.MORE),
                )
            }
            composeRule.waitForIdle()
            assertEquals(ScreenSubViewRegistry.SCREEN_MAP, observedHostedKey)
            val _ = composeRule.onNodeWithTag("lcars_subview_group_map").assertExists()
            composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()

            // Protected MORE destination keeps hosting its active subscreen in the rail.
            composeRule.runOnUiThread {
                host.activeMoreSubscreen.value = "INVENTORY"
                selectedDestination = NavDestination.MORE
                activeScreenKey = ScreenSubViewRegistry.SCREEN_INVENTORY
                navLayout = NavigationLayoutProjection(
                    wideItems = listOf(NavDestination.WORLD, NavDestination.MORE),
                )
            }
            composeRule.waitForIdle()
            assertEquals(ScreenSubViewRegistry.SCREEN_INVENTORY, observedHostedKey)
            val _ = composeRule.onNodeWithTag("lcars_subview_group_inventory").assertExists()
            composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()
        } finally {
            host.activeMoreSubscreen.value = originalMoreSubscreen
            for ((screenKey, selection) in originalSelections) {
                if (selection != null) {
                    host.subViews.select(screenKey, selection)
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsRailReservesNoSubViewHeightWhenActiveDestinationIsHiddenFromWideItems() {
        val visibleWithoutChat = NavDestination.ALL_ITEMS.filterNot { it == NavDestination.CHAT }
        var selectedDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = true,
                            selected = selectedDestination,
                            onSelect = { selectedDestination = it },
                            navLayout = NavigationLayoutProjection(wideItems = visibleWithoutChat),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val baselineWorldHeight = composeRule.onNodeWithTag("nav_tab_world")
            .assertExists()
            .getUnclippedBoundsInRoot()
            .height
        val baselineMoreHeight = composeRule.onNodeWithTag("nav_tab_more")
            .assertExists()
            .getUnclippedBoundsInRoot()
            .height

        // Selecting hidden CHAT must budget subItemCount = 0 and extraFixedHeight = 0.dp (no item compression).
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.CHAT
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lcars_subview_group_chat").assertDoesNotExist()
        val hiddenChatWorldHeight = composeRule.onNodeWithTag("nav_tab_world")
            .assertExists()
            .getUnclippedBoundsInRoot()
            .height
        val hiddenChatMoreHeight = composeRule.onNodeWithTag("nav_tab_more")
            .assertExists()
            .getUnclippedBoundsInRoot()
            .height

        assertEquals(
            "Expected rail item height for WORLD to remain unchanged when hidden CHAT is active",
            baselineWorldHeight,
            hiddenChatWorldHeight,
        )
        assertEquals(
            "Expected rail item height for MORE to remain unchanged when hidden CHAT is active",
            baselineMoreHeight,
            hiddenChatMoreHeight,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsChatRendersTrailingUtilityStripWithParityAndHidesOnOpenThread() {
        val host = testHost()
        val originalChatSelection = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_CHAT] ?: "local"
        val originalLocalAuto = host.chatTranslationLocalAuto.value
        val originalImTarget = host.imTarget.value
        val originalConferenceTarget = host.conferenceTarget.value
        val originalGroupTarget = host.groupTarget.value

        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var hostedScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_CHAT)

        try {
            host.chatNavigationState.clearAll()
            host.imTarget.value = null
            host.conferenceTarget.value = null
            host.groupTarget.value = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeLcarsState(
                                isWide = true,
                                selected = selectedDestination,
                                onSelect = { selectedDestination = it },
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = hostedScreenKey,
                                )
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Wide LCARS rail hosts Chat tabs, suppresses segmented bar, and renders trailing utility strip.
            val _ = composeRule.onNodeWithTag("shell_lcars_rail").assertExists()
            val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
            composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()
            composeRule.onNodeWithTag("chat_tab_local").assertDoesNotExist()
            composeRule.onNodeWithTag("chat_tab_messages").assertDoesNotExist()
            composeRule.onNodeWithTag("chat_tab_groups").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("subview_rail_hosted_trailing_bar", useUnmergedTree = true)
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar_trailing", useUnmergedTree = true)
                .assertIsDisplayed()

            // Local sub-view exposes Presence, Local search, and More menu (Auto-translate + Chat logs) >= 48dp.
            val presenceBounds = composeRule.onNodeWithTag("presence_status_chip")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for presence_status_chip, was ${presenceBounds.height}",
                presenceBounds.height >= 48.dp,
            )
            val searchBounds = composeRule.onNodeWithTag("local_chat_search_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target width for local_chat_search_button, was ${searchBounds.width}",
                searchBounds.width >= 48.dp,
            )
            assertTrue(
                "Expected >= 48.dp touch target height for local_chat_search_button, was ${searchBounds.height}",
                searchBounds.height >= 48.dp,
            )
            val moreNode = composeRule.onNodeWithTag("chat_chrome_more_button").assertIsDisplayed()
            val moreBounds = moreNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target width for chat_chrome_more_button, was ${moreBounds.width}",
                moreBounds.width >= 48.dp,
            )
            assertTrue(
                "Expected >= 48.dp touch target height for chat_chrome_more_button, was ${moreBounds.height}",
                moreBounds.height >= 48.dp,
            )

            val _ = moreNode.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("local_chat_auto_translate_chip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_open_logs_chip").assertIsDisplayed()
            // Close menu by toggling auto-translate.
            val _ = composeRule.onNodeWithTag("local_chat_auto_translate_chip").performClick()
            composeRule.waitForIdle()
            assertEquals(!originalLocalAuto, host.chatTranslationLocalAuto.value)

            // Switching to IM list view hides local-only controls while keeping Presence and Chat logs.
            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("presence_status_chip").assertIsDisplayed()
            composeRule.onNodeWithTag("local_chat_search_button").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("chat_chrome_more_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("local_chat_auto_translate_chip").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("chat_open_logs_chip").assertIsDisplayed()

            // Opening an IM thread hides the trailing utility strip completely.
            composeRule.runOnUiThread {
                host.imTarget.value = UUID.randomUUID() to "Alice"
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("subview_rail_hosted_trailing_bar", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("themed_segmented_subview_bar_trailing", useUnmergedTree = true)
                .assertDoesNotExist()

            // Opening a Conference thread also hides the trailing utility strip completely.
            composeRule.runOnUiThread {
                host.imTarget.value = null
                host.conferenceTarget.value = UUID.randomUUID() to "Team Conf"
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("subview_rail_hosted_trailing_bar", useUnmergedTree = true).assertDoesNotExist()

            // Switching to Groups list restores trailing controls without local-only actions.
            composeRule.runOnUiThread {
                host.conferenceTarget.value = null
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("subview_rail_hosted_trailing_bar", useUnmergedTree = true)
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("presence_status_chip").assertIsDisplayed()
            composeRule.onNodeWithTag("local_chat_search_button").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("chat_chrome_more_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("local_chat_auto_translate_chip").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("chat_open_logs_chip").assertIsDisplayed()

            // Opening a Group thread hides the trailing utility strip completely.
            composeRule.runOnUiThread {
                host.groupTarget.value = UUID.randomUUID() to "Builders"
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("subview_rail_hosted_trailing_bar", useUnmergedTree = true).assertDoesNotExist()

            // Non-Chat rail-hosted screen emits neither segmented bar nor trailing strip.
            composeRule.runOnUiThread {
                host.groupTarget.value = null
                selectedDestination = NavDestination.MAP
                hostedScreenKey = ScreenSubViewRegistry.SCREEN_MAP
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lcars_subview_group_map").assertExists()
            composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()
            composeRule.onNodeWithTag("subview_rail_hosted_trailing_bar", useUnmergedTree = true).assertDoesNotExist()
        } finally {
            host.setChatTranslationLocalAuto(originalLocalAuto)
            host.imTarget.value = originalImTarget
            host.conferenceTarget.value = originalConferenceTarget
            host.groupTarget.value = originalGroupTarget
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, originalChatSelection)
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactHeightWideLcarsKeepsAllFourChatUtilitiesReachable() {
        val host = testHost()
        val originalChatSelection = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_CHAT] ?: "local"
        val originalImTarget = host.imTarget.value
        val originalConferenceTarget = host.conferenceTarget.value
        val originalGroupTarget = host.groupTarget.value

        try {
            host.chatNavigationState.clearAll()
            host.imTarget.value = null
            host.conferenceTarget.value = null
            host.groupTarget.value = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                    Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeLcarsState(
                                isWide = true,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                                )
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Compact-height wide LCARS keeps start rail hosting Chat tabs and renders trailing utility strip.
            val _ = composeRule.onNodeWithTag("shell_lcars_rail").assertExists()
            val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
            composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("subview_rail_hosted_trailing_bar", useUnmergedTree = true)
                .assertIsDisplayed()

            val presenceBounds = composeRule.onNodeWithTag("presence_status_chip")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for presence_status_chip in compact-height wide LCARS, was ${presenceBounds.height}",
                presenceBounds.height >= 48.dp,
            )
            val searchBounds = composeRule.onNodeWithTag("local_chat_search_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for local_chat_search_button in compact-height wide LCARS, was ${searchBounds.height}",
                searchBounds.height >= 48.dp,
            )
            val moreNode = composeRule.onNodeWithTag("chat_chrome_more_button").assertIsDisplayed()
            val moreBounds = moreNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for chat_chrome_more_button in compact-height wide LCARS, was ${moreBounds.height}",
                moreBounds.height >= 48.dp,
            )
            val _ = moreNode.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("local_chat_auto_translate_chip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_open_logs_chip").assertIsDisplayed()
        } finally {
            host.imTarget.value = originalImTarget
            host.conferenceTarget.value = originalConferenceTarget
            host.groupTarget.value = originalGroupTarget
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, originalChatSelection)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun wideLcarsBookClampedTrailingStripCollapsesInlineUtilitiesIntoMoreMenu() {
        val host = testHost()
        val originalChatSelection = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_CHAT] ?: "local"
        val originalImTarget = host.imTarget.value
        val originalConferenceTarget = host.conferenceTarget.value
        val originalGroupTarget = host.groupTarget.value

        try {
            host.chatNavigationState.clearAll()
            host.imTarget.value = null
            host.conferenceTarget.value = null
            host.groupTarget.value = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                    Box(Modifier.size(width = 600.dp, height = 900.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LCARS_SPLIT_FRAME,
                            state = makeLcarsState(
                                isWide = true,
                                selected = NavDestination.CHAT,
                                onSelect = {},
                            ),
                        ) {
                            Column(Modifier.fillMaxSize()) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                                    bookMaxWidthDp = 360.dp,
                                )
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_lcars_rail").assertExists()
            val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
            composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()
            val stripBounds = composeRule.onNodeWithTag("subview_rail_hosted_trailing_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected book-clamped trailing strip width <= 360.dp, was ${stripBounds.width}",
                stripBounds.width <= 360.dp,
            )

            // Narrow book-clamped width collapses Presence and Search into chat_chrome_more_button.
            composeRule.onNodeWithTag("presence_status_chip").assertDoesNotExist()
            val moreNode = composeRule.onNodeWithTag("chat_chrome_more_button").assertIsDisplayed()
            val moreBounds = moreNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for chat_chrome_more_button, was ${moreBounds.height}",
                moreBounds.height >= 48.dp,
            )
            val _ = moreNode.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("chat_chrome_presence_action").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("local_chat_search_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("local_chat_auto_translate_chip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("chat_open_logs_chip").assertIsDisplayed()
        } finally {
            host.imTarget.value = originalImTarget
            host.conferenceTarget.value = originalConferenceTarget
            host.groupTarget.value = originalGroupTarget
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, originalChatSelection)
        }
    }
}
