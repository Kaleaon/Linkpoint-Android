package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveCoordinateInputGroup
import app.linkpoint.viewer.ui.components.AdaptiveHeaderActionBar
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.shouldUseFourColumnMetricStrip
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class AdaptiveActionBarPrimitivesComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Composable
    private fun WithFontScale(
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        val base = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = base.density, fontScale = fontScale),
        ) {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                content()
            }
        }
    }

    private fun assertNodeWithinHorizontalViewport(tag: String, viewportWidthDp: Float) {
        val density = composeRule.density.density
        val viewportWidthPx = viewportWidthDp * density
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "Expected '$tag' left (${bounds.left}) >= -1px",
            bounds.left >= -1f,
        )
        assertTrue(
            "Expected '$tag' right (${bounds.right}) <= viewportWidth ($viewportWidthPx) + 1px",
            bounds.right <= viewportWidthPx + 1f,
        )
    }

    private fun assertTextNotClipped(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val _ = composeRule.onNodeWithText(text, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                val _ = action(layouts)
            }
        assertTrue("Expected text layout result for '$text'", layouts.isNotEmpty())
        val layout = layouts.first()
        assertFalse(
            "Expected text '$text' not to clip horizontally " +
                "(size=${layout.size}, lineRight=${layout.getLineRight(0)}, ellipsized=${layout.isLineEllipsized(0)})",
            layout.isLineEllipsized(0) || layout.getLineRight(0) > layout.size.width.toFloat() + 1f,
        )
    }

    @Test
    fun compactSpaceAndFourColumnMetricBreakpointsMatchContract() {
        assertTrue(isCompactActionBarSpace(availableWidth = 360.dp, fontScale = 1.0f))
        assertTrue(isCompactActionBarSpace(availableWidth = 399.dp, fontScale = 1.0f))
        assertFalse(isCompactActionBarSpace(availableWidth = 400.dp, fontScale = 1.0f))
        assertTrue(isCompactActionBarSpace(availableWidth = 480.dp, fontScale = 1.3f))
        assertTrue(isCompactActionBarSpace(availableWidth = 840.dp, fontScale = 2.0f))

        assertFalse(shouldUseFourColumnMetricStrip(availableWidth = 520.dp, fontScale = 1.0f))
        assertFalse(shouldUseFourColumnMetricStrip(availableWidth = 599.dp, fontScale = 1.0f))
        assertTrue(shouldUseFourColumnMetricStrip(availableWidth = 600.dp, fontScale = 1.0f))
        assertTrue(shouldUseFourColumnMetricStrip(availableWidth = 640.dp, fontScale = 1.29f))
        assertFalse(shouldUseFourColumnMetricStrip(availableWidth = 640.dp, fontScale = 1.3f))
        assertFalse(shouldUseFourColumnMetricStrip(availableWidth = 900.dp, fontScale = 2.0f))
    }

    @Test
    fun adaptiveHeaderActionBarCollapsesSecondaryActionsAt360dpAndAtLargeFontScales() {
        var secondaryClicked = false
        composeRule.setContent {
            WithFontScale(fontScale = 2.0f) {
                AdaptiveHeaderActionBar(
                    title = {
                        Text(
                            text = "Very Long Conversation Header Title That Must Ellipsize Cleanly",
                            maxLines = 1,
                            modifier = Modifier.testTag("test_header_title"),
                        )
                    },
                    primaryAction = AdaptiveActionItem(
                        label = "Search",
                        icon = Icons.Filled.Search,
                        onClick = {},
                        testTag = "test_header_primary",
                    ),
                    overflowActions = listOf(
                        AdaptiveActionItem(
                            label = "Details",
                            icon = Icons.Filled.Info,
                            onClick = { secondaryClicked = true },
                            testTag = "test_header_secondary",
                        ),
                    ),
                    overflowButtonTestTag = "test_header_more",
                    overflowMenuTestTag = "test_header_menu",
                )
            }
        }
        composeRule.waitForIdle()

        assertNodeWithinHorizontalViewport("test_header_primary", 360f)
        assertNodeWithinHorizontalViewport("test_header_more", 360f)
        val _ = composeRule.onNodeWithTag("test_header_primary")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("test_header_more")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("test_header_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_header_secondary")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue("Collapsed secondary action must remain invocable", secondaryClicked)
    }

    @Test
    fun notificationCenterDrawerKeepsCloseInsideViewportAndExposesSettingsOverflowAt2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var settingsOpened = false
        var fullScreenOpened = false

        composeRule.setContent {
            WithFontScale(fontScale = 2.0f) {
                Box(Modifier.fillMaxSize()) {
                    NotificationCenterDrawer(
                        host = host,
                        onDismiss = {},
                        onOpenFullScreen = { fullScreenOpened = true },
                        onOpenNotificationSettings = { settingsOpened = true },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertNodeWithinHorizontalViewport("notification_drawer_close", 360f)
        assertNodeWithinHorizontalViewport("notification_drawer_more_button", 360f)
        val _ = composeRule.onNodeWithTag("notification_drawer_close")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("notification_drawer_fullscreen")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(fullScreenOpened)

        val _ = composeRule.onNodeWithTag("notification_drawer_more_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("notification_drawer_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_drawer_settings")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue("Settings action must remain invocable from drawer overflow", settingsOpened)
    }

    @Test
    fun placesDrawerSlurlInputStaysAtLeast160dpWideAt360dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val now = System.currentTimeMillis()
        val entry = TeleportHistoryEntry(
            regionName = "Calleta Metropolitan Hub",
            regionHandle = 1L,
            x = 128f,
            y = 128f,
            z = 30f,
            timestampMs = now,
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_teleportHistory",
            TeleportHistoryState(
                backStack = listOf(entry),
                forwardStack = listOf(entry.copy(regionName = "Morris", timestampMs = now + 1L)),
            ),
        )
        host.recentTeleportLocations.value = listOf(entry)
        host.openPlacesDrawer(PlacesTab.HISTORY)

        composeRule.setContent {
            WithFontScale(fontScale = 2.0f) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = host,
                        onDismiss = host::closePlacesDrawer,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("places_slurl_input")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(160.dp)
        assertNodeWithinHorizontalViewport("places_slurl_go_button", 360f)
        val _ = composeRule.onNodeWithTag("places_slurl_go_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("places_slurl_more_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("places_slurl_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("places_tp_back_button").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("places_tp_forward_button").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun chatComposerKeepsInputAtLeast160dpAndCollapsesShoutToggleAt360dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Ahern", access = 13, handle = 1L))

        composeRule.setContent {
            WithFontScale(fontScale = 2.0f) {
                Box(Modifier.fillMaxSize()) {
                    ChatScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_composer_input")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(160.dp)
        val _ = composeRule.onNodeWithTag("chat_composer_more_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_composer_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_shout_switch").assertIsDisplayed()
    }

    @Test
    fun groupChatHeaderCollapsesSecondaryButtonsIntoOverflowAt360dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(
                    id = groupId,
                    name = "Linkpoint Builders Guild International",
                    title = "Member",
                    inList = true,
                    acceptNotices = true,
                    memberCount = 42,
                    powers = 0L,
                ),
            ),
        )
        host.openGroupChat(groupId)

        composeRule.setContent {
            WithFontScale(fontScale = 2.0f) {
                Box(Modifier.fillMaxSize()) {
                    ChatScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        assertNodeWithinHorizontalViewport("group_chat_search_toggle", 360f)
        assertNodeWithinHorizontalViewport("group_chat_more_button", 360f)
        assertNodeWithinHorizontalViewport("group_chat_mute_button", 360f)

        val _ = composeRule.onNodeWithTag("group_chat_more_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_chat_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_chat_members_toggle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_chat_info_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h600dp")
    fun transactionsHeroKeepsSingleActionRowAndInsightsToggleVisibleOn360x600At1x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_balance", 2500)

        composeRule.setContent {
            WithFontScale(fontScale = 1.0f) {
                Box(Modifier.fillMaxSize()) {
                    TransactionsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        assertNodeWithinHorizontalViewport("transactions_pay_button", 360f)
        assertNodeWithinHorizontalViewport("transactions_actions_more_button", 360f)
        val _ = composeRule.onNodeWithTag("transactions_insights_toggle").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("transactions_actions_more_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("transactions_actions_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_buy_linden_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_export_csv_button").assertIsDisplayed()
    }

    @Test
    fun searchResultCardStacksActionsWithoutClippingAt360dpAcrossFontScales() {
        var fontScaleState = androidx.compose.runtime.mutableFloatStateOf(1.0f)
        var primaryClicks = 0
        var secondaryClicks = 0
        composeRule.setContent {
            WithFontScale(fontScale = fontScaleState.floatValue) {
                Box(Modifier.width(360.dp)) {
                    SearchResultCard(
                        title = "Grand Waterfront Botanical Conservatory",
                        subtitle = "Ahern (128, 128, 30) · Traffic 4,210",
                        actionLabel = "Teleport",
                        onAction = { primaryClicks++ },
                        secondaryActionLabel = "Map",
                        onSecondaryAction = { secondaryClicks++ },
                        secondaryActionTestTag = "search_result_secondary_btn",
                    )
                }
            }
        }
        for ((index, fontScale) in listOf(1.0f, 1.5f, 2.0f).withIndex()) {
            composeRule.runOnIdle { fontScaleState.floatValue = fontScale }
            composeRule.waitForIdle()

            assertNodeWithinHorizontalViewport("search_result_secondary_btn", 360f)
            val _ = composeRule.onNodeWithTag("search_result_secondary_btn")
                .assertHeightIsAtLeast(48.dp)
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            assertTrue("Secondary action must work at fontScale=$fontScale", secondaryClicks == index + 1)
            assertTextNotClipped("Teleport")
            assertTextNotClipped("Map")
        }
    }

    @Test
    fun adaptiveCoordinateInputGroupSwitchesToTwoPlusOneLayoutWhenCompact() {
        composeRule.setContent {
            WithFontScale(fontScale = 1.5f) {
                Box(Modifier.width(360.dp)) {
                    AdaptiveCoordinateInputGroup(
                        xField = { modifier ->
                            ThemedTextField(
                                value = "128",
                                onValueChange = {},
                                label = { Text("X") },
                                modifier = modifier.testTag("coord_x"),
                            )
                        },
                        yField = { modifier ->
                            ThemedTextField(
                                value = "128",
                                onValueChange = {},
                                label = { Text("Y") },
                                modifier = modifier.testTag("coord_y"),
                            )
                        },
                        zField = { modifier ->
                            ThemedTextField(
                                value = "30",
                                onValueChange = {},
                                label = { Text("Z") },
                                modifier = modifier.testTag("coord_z"),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val xBounds = composeRule.onNodeWithTag("coord_x").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val yBounds = composeRule.onNodeWithTag("coord_y").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val zBounds = composeRule.onNodeWithTag("coord_z").assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        assertTrue(
            "X (left=${xBounds.left}) and Y (left=${yBounds.left}) should share the top row",
            kotlin.math.abs(xBounds.top - yBounds.top) < 4f && yBounds.left > xBounds.right - 2f,
        )
        assertTrue(
            "Z (top=${zBounds.top}) should wrap to a second row below X (bottom=${xBounds.bottom})",
            zBounds.top >= xBounds.bottom - 1f,
        )
        assertTrue(
            "Z width (${zBounds.width}) should exceed X width (${xBounds.width}) in 2+1 layout",
            zBounds.width > xBounds.width * 1.5f,
        )
    }
}
