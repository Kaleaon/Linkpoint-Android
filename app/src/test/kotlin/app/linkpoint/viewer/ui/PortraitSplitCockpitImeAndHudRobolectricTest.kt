package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.addHudToolbarButton
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.resetHudToolbarLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper
import java.util.UUID

/**
 * Behavioral Robolectric Compose regression suite verifying:
 * 1. `RootSplitCockpitContent` rebalances `PORTRAIT_STACKED` pane weights from 56/44 to 36/64 when
 *    the soft keyboard (IME) opens on 800x1280dp and 840x1280dp portrait tablets, and restores
 *    56/44 when the IME closes.
 * 2. Collapsed vertical `split_cockpit_expand` and `WorldChatBar` (`world_chat_bar`) have zero
 *    bounding-box overlap in both `PORTRAIT_STACKED` and `TABLETOP` modes while preserving the
 *    48dp minimum touch target on `split_cockpit_expand`.
 * 3. `MapScreen` and `PeopleHubScreen` stay single-column inside `AdaptiveSplitCockpitPane` on
 *    both portrait (`800x1280dp`) and wide landscape (`1280x800dp`) tablets.
 */
@RunWith(RobolectricTestRunner::class)
class PortraitSplitCockpitImeAndHudRobolectricTest {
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

    private fun advanceFrames(count: Int = 6) {
        repeat(count) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun dispatchInsets(
        view: View,
        statusTopDp: Float = 0f,
        navBottomDp: Float = 0f,
        imeBottomDp: Float = 0f,
    ) {
        val density = view.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (statusTopDp * density).toInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (navBottomDp * density).toInt()))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (imeBottomDp * density).toInt()))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun intersects(a: DpRect, b: DpRect, toleranceDp: Float = 0.5f): Boolean {
        val overlapX = minOf(a.right.value, b.right.value) - maxOf(a.left.value, b.left.value)
        val overlapY = minOf(a.bottom.value, b.bottom.value) - maxOf(a.top.value, b.top.value)
        return overlapX > toleranceDp && overlapY > toleranceDp
    }

    private fun assertPortraitSplitCockpitImeRebalance(widthDp: Float, heightDp: Float, qualifiers: String) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val widthPx = with(density) { widthDp.dp.toPx() }
            val heightPx = with(density) { heightDp.dp.toPx() }
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = widthDp, heightDp = heightDp),
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.fillMaxSize().imePadding()) {
                        RootSplitCockpitContent(
                            host = app.host,
                            splitMode = SplitCockpitMode.PORTRAIT_STACKED,
                            currentPosture = WindowPostureState.FLAT,
                            containerOriginInWindow = Offset.Zero,
                            containerMaxWidthPx = widthPx,
                            containerMaxHeightPx = heightPx,
                            worldWeight = SPLIT_COCKPIT_WORLD_WEIGHT,
                            dockedWeight = SPLIT_COCKPIT_DOCKED_WEIGHT,
                            mountWorldViewport = true,
                            splitPaneTab = SplitCockpitPane.CHAT,
                            onSelectSplitPaneTab = {},
                            onCollapseSplitCockpit = {},
                            onNavigateToDestination = {},
                            onNavigateToMoreSubscreen = {},
                            toggleZen = {},
                            worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val initialDockedBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val initialFraction = initialDockedBounds.height.value / heightDp
        assertEquals(
            "Expected baseline PORTRAIT_STACKED docked pane to receive ~44% height on ${widthDp}x${heightDp}dp ($initialDockedBounds)",
            0.44f,
            initialFraction,
            0.03f,
        )

        val imeBottomDp = 320f
        composeRule.runOnUiThread {
            dispatchInsets(view = hostView, imeBottomDp = imeBottomDp)
        }
        composeRule.waitForIdle()

        val imeDockedBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val postImeHeightDp = heightDp - imeBottomDp
        val imeFraction = imeDockedBounds.height.value / postImeHeightDp
        assertEquals(
            "Expected IME-visible PORTRAIT_STACKED docked pane to receive ~64% of post-IME height on ${widthDp}x${heightDp}dp ($imeDockedBounds)",
            0.64f,
            imeFraction,
            0.04f,
        )

        composeRule.runOnUiThread {
            dispatchInsets(view = hostView, imeBottomDp = 0f)
        }
        composeRule.waitForIdle()

        val restoredDockedBounds = composeRule.onNodeWithTag("adaptive_split_cockpit_pane").getUnclippedBoundsInRoot()
        val restoredFraction = restoredDockedBounds.height.value / heightDp
        assertEquals(
            "Expected dismissed-IME PORTRAIT_STACKED docked pane to return to ~44% height on ${widthDp}x${heightDp}dp ($restoredDockedBounds)",
            0.44f,
            restoredFraction,
            0.03f,
        )
    }

    @Test
    fun portrait800x1280_rootSplitCockpitRebalancesTo64PercentWhenImeOpens() {
        assertPortraitSplitCockpitImeRebalance(
            widthDp = 800f,
            heightDp = 1280f,
            qualifiers = "w800dp-h1280dp-port",
        )
    }

    @Test
    fun portrait840x1280_rootSplitCockpitRebalancesTo64PercentWhenImeOpens() {
        assertPortraitSplitCockpitImeRebalance(
            widthDp = 840f,
            heightDp = 1280f,
            qualifiers = "w840dp-h1280dp-port",
        )
    }

    @Test
    fun portraitStackedCollapsedExpandChipAndWorldChatBarDoNotOverlap() {
        RuntimeEnvironment.setQualifiers("w800dp-h1280dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 800f, heightDp = 1280f),
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RootDestinationBody(
                        host = app.host,
                        currentDestination = NavDestination.WORLD,
                        isZen = false,
                        canSplit = true,
                        splitMode = SplitCockpitMode.PORTRAIT_STACKED,
                        splitCockpitEnabled = false,
                        mountWorldViewport = true,
                        returnDestination = null,
                        toggleZen = {},
                        onExpandSplitCockpit = {},
                        onSelectDestination = {},
                        onReturnToDestination = {},
                        worldViewport = { isActive, isZen, onToggleZen, onFocusChat ->
                            val selection = remember {
                                FakeWorldRenderEngine() to RenderBackendStatus()
                            }
                            WorldScreenHudTestHost(
                                host = app.host,
                                selection = selection,
                                isActive = isActive,
                                zenMode = isZen,
                                onToggleZen = onToggleZen,
                                onFocusChat = onFocusChat,
                            )
                        },
                    )
                }
            }
        }
        composeRule.runOnUiThread {
            dispatchInsets(view = hostView, statusTopDp = 24f, navBottomDp = 24f)
        }
        composeRule.waitForIdle()

        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        val chatBarBounds = composeRule.onNodeWithTag("world_chat_bar").getUnclippedBoundsInRoot()

        assertTrue(
            "split_cockpit_expand must keep >= 48dp touch target ($expandBounds)",
            expandBounds.width >= 48.dp && expandBounds.height >= 48.dp,
        )
        assertFalse(
            "Collapsed PORTRAIT_STACKED split_cockpit_expand ($expandBounds) must not intersect world_chat_bar ($chatBarBounds)",
            intersects(expandBounds, chatBarBounds),
        )
        assertTrue(
            "world_chat_bar ($chatBarBounds) must sit cleanly above split_cockpit_expand ($expandBounds)",
            chatBarBounds.bottom <= expandBounds.top,
        )
    }

    @Test
    fun tabletopCollapsedExpandChipAndWorldChatBarDoNotOverlap() {
        RuntimeEnvironment.setQualifiers("w600dp-h800dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeTopPx = with(density) { 390.dp.roundToPx() }
            val hingeBottomPx = with(density) { 410.dp.roundToPx() }
            val widthPx = with(density) { 600.dp.roundToPx() }
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = hingeTopPx,
                    right = widthPx,
                    bottom = hingeBottomPx,
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides tabletopPosture,
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = 600f,
                    heightDp = 800f,
                    posture = tabletopPosture,
                ),
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RootDestinationBody(
                        host = app.host,
                        currentDestination = NavDestination.WORLD,
                        isZen = false,
                        canSplit = true,
                        splitMode = SplitCockpitMode.TABLETOP,
                        splitCockpitEnabled = false,
                        mountWorldViewport = true,
                        returnDestination = null,
                        toggleZen = {},
                        onExpandSplitCockpit = {},
                        onSelectDestination = {},
                        onReturnToDestination = {},
                        worldViewport = { isActive, isZen, onToggleZen, onFocusChat ->
                            val selection = remember {
                                FakeWorldRenderEngine() to RenderBackendStatus()
                            }
                            WorldScreenHudTestHost(
                                host = app.host,
                                selection = selection,
                                isActive = isActive,
                                zenMode = isZen,
                                onToggleZen = onToggleZen,
                                onFocusChat = onFocusChat,
                            )
                        },
                    )
                }
            }
        }
        composeRule.runOnUiThread {
            dispatchInsets(view = hostView, statusTopDp = 24f, navBottomDp = 24f)
        }
        composeRule.waitForIdle()

        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        val chatBarBounds = composeRule.onNodeWithTag("world_chat_bar").getUnclippedBoundsInRoot()

        assertTrue(
            "split_cockpit_expand must keep >= 48dp touch target in TABLETOP ($expandBounds)",
            expandBounds.width >= 48.dp && expandBounds.height >= 48.dp,
        )
        assertFalse(
            "Collapsed TABLETOP split_cockpit_expand ($expandBounds) must not intersect world_chat_bar ($chatBarBounds)",
            intersects(expandBounds, chatBarBounds),
        )
        assertTrue(
            "world_chat_bar ($chatBarBounds) must sit cleanly above split_cockpit_expand ($expandBounds) in TABLETOP",
            chatBarBounds.bottom <= expandBounds.top,
        )
    }

    @Test
    fun wideHorizontalCollapsedExpandChipAndRightHudToolbarRailDoNotOverlap() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        lateinit var hostView: View

        try {
            host.resetHudToolbarLayoutSettings()
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_OUTFITS)
            host.addHudToolbarButton(HudToolbarDockEdge.RIGHT, HudToolbarActionIds.TOOL_PLACES)

            composeRule.setContent {
                hostView = LocalView.current
                CompositionLocalProvider(
                    LocalWindowLayoutClass provides classifyWindowLayout(widthDp = 1280f, heightDp = 800f),
                    LocalDecorativeMotionAllowed provides false,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                        RootDestinationBody(
                            host = host,
                            currentDestination = NavDestination.WORLD,
                            isZen = false,
                            canSplit = true,
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            splitCockpitEnabled = false,
                            mountWorldViewport = true,
                            returnDestination = null,
                            toggleZen = {},
                            onExpandSplitCockpit = {},
                            onSelectDestination = {},
                            onReturnToDestination = {},
                            worldViewport = { isActive, isZen, onToggleZen, onFocusChat ->
                                val selection = remember {
                                    FakeWorldRenderEngine() to RenderBackendStatus()
                                }
                                WorldScreenHudTestHost(
                                    host = host,
                                    selection = selection,
                                    isActive = isActive,
                                    zenMode = isZen,
                                    onToggleZen = onToggleZen,
                                    onFocusChat = onFocusChat,
                                )
                            },
                        )
                    }
                }
            }
            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = 24f, navBottomDp = 24f)
            }
            composeRule.waitForIdle()

            val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val rightRailBounds = composeRule.onNodeWithTag("world_toolbar_rail_right")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "split_cockpit_expand must keep >= 48dp touch target ($expandBounds)",
                expandBounds.width >= 48.dp && expandBounds.height >= 48.dp,
            )
            assertTrue(
                "world_toolbar_rail_right must keep >= 48dp touch target ($rightRailBounds)",
                rightRailBounds.width >= 48.dp && rightRailBounds.height >= 48.dp,
            )
            assertFalse(
                "Collapsed WIDE_HORIZONTAL split_cockpit_expand ($expandBounds) must not intersect world_toolbar_rail_right ($rightRailBounds)",
                intersects(expandBounds, rightRailBounds),
            )
            assertTrue(
                "world_toolbar_rail_right ($rightRailBounds) must sit cleanly to the left of split_cockpit_expand ($expandBounds)",
                rightRailBounds.right <= expandBounds.left,
            )
        } finally {
            host.resetHudToolbarLayoutSettings()
        }
    }

    private fun assertMapAndPeopleSingleColumnInSplitCockpit(
        widthDp: Float,
        heightDp: Float,
        paneWidthDp: Float,
        isStackedVertical: Boolean,
        qualifiers: String,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000501")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(
                name = "Ahern",
                access = 13,
                handle = (1000L * 256L shl 32) or (1000L * 256L),
            ),
        )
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
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MAP, "world")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "friends")

        var activeTab = SplitCockpitPane.MAP
        val tabState = androidx.compose.runtime.mutableStateOf(activeTab)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(widthDp = widthDp, heightDp = heightDp),
                LocalNonWorldSplitSelection provides null,
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(paneWidthDp.dp).fillMaxSize()) {
                        AdaptiveSplitCockpitPane(
                            host = host,
                            selected = tabState.value,
                            onSelect = { tabState.value = it },
                            onCollapse = {},
                            onExpandFullScreen = null,
                            isStackedVertical = isStackedVertical,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        advanceFrames()

        // MapScreen inside AdaptiveSplitCockpitPane must stay single-column (portrait footer shown, no map_inspector_scroll side pane).
        val _ = composeRule.onNodeWithTag("map_portrait_footer").assertIsDisplayed()
        composeRule.onNodeWithTag("map_inspector_scroll").assertDoesNotExist()

        // Switch docked cockpit tab to PeopleHubScreen (Friends) and click friend row: must stay single-column.
        composeRule.runOnUiThread {
            activeTab = SplitCockpitPane.PEOPLE
            tabState.value = activeTab
        }
        advanceFrames()

        val _ = composeRule.onNodeWithTag("friend_row_$friendId").performClick()
        advanceFrames()
        composeRule.onNodeWithTag("friends_primary_pane").assertDoesNotExist()
        composeRule.onNodeWithTag("friends_detail_pane").assertDoesNotExist()
    }

    @Test
    fun portraitTablet_mapAndPeopleStaySingleColumnInAdaptiveSplitCockpitPane() {
        assertMapAndPeopleSingleColumnInSplitCockpit(
            widthDp = 800f,
            heightDp = 1280f,
            paneWidthDp = 800f,
            isStackedVertical = true,
            qualifiers = "w800dp-h1280dp-port",
        )
    }

    @Test
    fun wideLandscapeTablet_mapAndPeopleStaySingleColumnInAdaptiveSplitCockpitPane() {
        // 1440dp wide landscape tablet with Desktop Floaters disabled gives a 44% docked pane of ~633dp (>= 600dp).
        assertMapAndPeopleSingleColumnInSplitCockpit(
            widthDp = 1440f,
            heightDp = 900f,
            paneWidthDp = 640f,
            isStackedVertical = false,
            qualifiers = "w1440dp-h900dp-land",
        )
    }
}
