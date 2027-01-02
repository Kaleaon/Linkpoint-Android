package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishedGlassShellStateBlockDockClearanceComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 411.dp,
        selected: NavDestination = NavDestination.WORLD,
        snack: SnackbarHostState = remember { SnackbarHostState() },
        destinationBadges: Map<NavDestination, Int> = emptyMap(),
        compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
        subscreenHeader: ShellSubscreenHeader? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = snack,
        host = testHost(),
        destinationBadges = destinationBadges,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        compactItems = compactItems,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
        subscreenHeader = subscreenHeader,
    )

    @Test
    fun linkpointStateBlockOptInClearsFloatingDockAndDefaultKeepsInlineSpacing() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val viewportWidth = 360.dp
        val viewportHeight = 460.dp
        var optInClearance by mutableStateOf(true)
        var isWide by mutableStateOf(false)

        try {
            composeRule.setContent {
                val width = if (isWide) 840.dp else viewportWidth
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = width, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isWide,
                                viewportWidthDp = width,
                            ),
                        ) {
                            LinkpointStateBlock(
                                title = "No items yet",
                                message = "This full-screen state block has a long description so its action button sits near the lower edge on compact viewports.",
                                actionLabel = "Create item",
                                onAction = {},
                                applyShellOverlayBottomPadding = optInClearance,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("test_state_block_host"),
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Opt-in enabled under PolishedGlassShell keeps card and CTA strictly above floating dock.
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val optInCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta").performScrollTo()
            composeRule.waitForIdle()
            val optInCtaBounds = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Opt-in state block card bottom (${optInCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                optInCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "Opt-in state block CTA bottom (${optInCtaBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                optInCtaBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "Opt-in state block CTA ($optInCtaBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(optInCtaBounds, dockBounds),
            )

            // Default (applyShellOverlayBottomPadding = false) preserves inline spacing without dock padding.
            composeRule.runOnUiThread { optInClearance = false }
            composeRule.waitForIdle()
            val defaultCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Opt-in clearance card center (${(optInCardBounds.top + optInCardBounds.bottom) / 2}) must shift above default inline card center (${(defaultCardBounds.top + defaultCardBounds.bottom) / 2})",
                (optInCardBounds.top + optInCardBounds.bottom) < (defaultCardBounds.top + defaultCardBounds.bottom) - 10.dp,
            )

            // When dock hides in wide mode, LocalShellOverlayInsets drops to 0.dp so opt-in adds no extra bottom gap.
            composeRule.runOnUiThread {
                isWide = true
                optInClearance = true
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val wideOptInCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            composeRule.runOnUiThread { optInClearance = false }
            composeRule.waitForIdle()
            val wideDefaultCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(
                "Wide mode with hidden dock must produce identical bottom position with or without opt-in",
                wideDefaultCardBounds.bottom.value,
                wideOptInCardBounds.bottom.value,
                1.0f,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun groupsEmptyStateScrollsAndClearsFloatingDockAtCompactViewportAndLargeFontScale() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.8f)
        val host = testHost()
        val session = host.session
        val previousGroups = session.groups.value
        val previousNotices = session.groupNotices.value
        setSessionFlowValue(session, "_groups", emptyList<GroupInfo>())
        setSessionFlowValue(session, "_groupNotices", emptyList<GroupNotice>())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        val viewportWidth = 360.dp
        val viewportHeight = 480.dp

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.GROUPS,
                            ),
                        ) {
                            GroupsScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("group_create_button").performScrollTo()
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val createButtonBounds = composeRule.onNodeWithTag("group_create_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "group_create_button bottom (${createButtonBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                createButtonBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "group_create_button ($createButtonBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(createButtonBounds, dockBounds),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            setSessionFlowValue(session, "_groups", previousGroups)
            setSessionFlowValue(session, "_groupNotices", previousNotices)
        }
    }

    @Test
    fun chatImAndGroupEmptyStatesClearFloatingDockAtCompactViewport() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val host = testHost()
        val session = host.session
        val previousChat = session.chat.value
        val previousGroups = session.groups.value
        val previousActiveSessions = session.activeGroupSessions.value
        setSessionFlowValue(session, "_chat", emptyList<ChatEntry>())
        setSessionFlowValue(session, "_groups", emptyList<GroupInfo>())
        setSessionFlowValue(session, "_activeGroupSessions", emptySet<UUID>())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

        val viewportWidth = 360.dp
        val viewportHeight = 520.dp

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.CHAT,
                            ),
                        ) {
                            ChatScreen(host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            val _ = composeRule.onNodeWithTag("im_empty_state").assertIsDisplayed()
            val imCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("linkpoint_state_block_secondary_cta").performScrollTo()
            composeRule.waitForIdle()
            val imSecondaryCtaBounds = composeRule.onNodeWithTag("linkpoint_state_block_secondary_cta")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "im_empty_state card bottom (${imCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                imCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "im_empty_state CTA bottom (${imSecondaryCtaBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                imSecondaryCtaBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "im_empty_state CTA ($imSecondaryCtaBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(imSecondaryCtaBounds, dockBounds),
            )

            // Switch to empty group chat and verify group_empty_state clears floating dock.
            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("group_empty_state").assertIsDisplayed()
            val groupCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta").performScrollTo()
            composeRule.waitForIdle()
            val groupPrimaryCtaBounds = composeRule.onNodeWithTag("linkpoint_state_block_primary_cta")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "group_empty_state card bottom (${groupCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                groupCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "group_empty_state CTA bottom (${groupPrimaryCtaBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                groupPrimaryCtaBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "group_empty_state CTA ($groupPrimaryCtaBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(groupPrimaryCtaBounds, dockBounds),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            setSessionFlowValue(session, "_chat", previousChat)
            setSessionFlowValue(session, "_groups", previousGroups)
            setSessionFlowValue(session, "_activeGroupSessions", previousActiveSessions)
        }
    }

    @Test
    fun experiencesEmptyStateClearsFloatingDockAtCompactViewport() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val host = testHost()
        val viewportWidth = 360.dp
        val viewportHeight = 640.dp

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.MORE,
                            ),
                        ) {
                            ExperiencesScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val _ = composeRule.onNodeWithTag("experiences_empty_state").assertIsDisplayed()
            val cardTag = if (composeRule.onAllNodesWithTag("linkpoint_state_block_offline").fetchSemanticsNodes().isNotEmpty()) {
                "linkpoint_state_block_offline"
            } else {
                "linkpoint_state_block_empty"
            }
            val stateCardBounds = composeRule.onNodeWithTag(cardTag)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "experiences_empty_state card bottom (${stateCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                stateCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "experiences_empty_state card ($stateCardBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(stateCardBounds, dockBounds),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun marketplaceNotMerchantCardAndEmptyStateClearFloatingDockAtLargeFontScale() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        RuntimeEnvironment.setFontScale(1.8f)
        val host = testHost()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000008801")
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        val previousMarketplaceState = host.session.marketplaceListings.value
        setSessionFlowValue(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.NOT_MERCHANT,
                listings = emptyList(),
                isLoading = false,
            ),
        )

        val viewportWidth = 360.dp
        val viewportHeight = 500.dp

        try {
            composeRule.setContent {
                val uiScope = rememberCoroutineScope()
                val snack = remember { SnackbarHostState() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.INVENTORY,
                                snack = snack,
                            ),
                        ) {
                            MarketplaceListingsView(
                                host = host,
                                inv = inv,
                                isConnected = false,
                                searchQuery = "",
                                onSearchQueryChange = {},
                                uiScope = uiScope,
                                snack = snack,
                                onOpenWebUrl = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            val _ = composeRule.onNodeWithTag("marketplace_register_button").performScrollTo()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("marketplace_not_merchant_card")
                .assertIsDisplayed()
            val registerButtonBounds = composeRule.onNodeWithTag("marketplace_register_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "marketplace_register_button bottom (${registerButtonBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                registerButtonBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "marketplace_register_button ($registerButtonBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(registerButtonBounds, dockBounds),
            )

            // Switch to merchant empty state and verify marketplace_empty_state clears floating dock.
            setSessionFlowValue(
                host.session,
                "_marketplaceListings",
                MarketplaceListingsState(
                    merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                    listings = emptyList(),
                    isLoading = false,
                ),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("marketplace_empty_state").assertIsDisplayed()
            val emptyCardBounds = composeRule.onNodeWithTag("linkpoint_state_block_empty")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "marketplace_empty_state card bottom (${emptyCardBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                emptyCardBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "marketplace_empty_state card ($emptyCardBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(emptyCardBounds, dockBounds),
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            setSessionFlowValue(host.session, "_marketplaceListings", previousMarketplaceState)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFlowValue(session: ViewerSession, fieldName: String, value: Any?) {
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
        (field.get(owner) as MutableStateFlow<Any?>).value = value
    }

    private fun rectsIntersect(a: DpRect, b: DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
}
