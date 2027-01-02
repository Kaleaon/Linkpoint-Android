package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveActionItem
import app.linkpoint.viewer.ui.components.AdaptiveCoordinateInputGroup
import app.linkpoint.viewer.ui.components.AdaptiveHeaderActionBar
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.shouldUseFourColumnMetricStrip
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp")
class AdaptiveActionBarPrimitivesComposeRobolectricTest {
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

    @Test
    fun compactSpaceAndFourColumnMetricBreakpointsMatchContract() {
        assertTrue(isCompactActionBarSpace(maxWidth = 360.dp, fontScale = 1.0f))
        assertTrue(isCompactActionBarSpace(maxWidth = 399.dp, fontScale = 1.0f))
        assertFalse(isCompactActionBarSpace(maxWidth = 400.dp, fontScale = 1.0f))
        assertTrue(isCompactActionBarSpace(maxWidth = 480.dp, fontScale = 1.3f))
        assertTrue(isCompactActionBarSpace(maxWidth = 840.dp, fontScale = 2.0f))

        assertFalse(shouldUseFourColumnMetricStrip(maxWidth = 520.dp, fontScale = 1.0f))
        assertFalse(shouldUseFourColumnMetricStrip(maxWidth = 599.dp, fontScale = 1.0f))
        assertTrue(shouldUseFourColumnMetricStrip(maxWidth = 600.dp, fontScale = 1.0f))
        assertTrue(shouldUseFourColumnMetricStrip(maxWidth = 640.dp, fontScale = 1.29f))
        assertFalse(shouldUseFourColumnMetricStrip(maxWidth = 640.dp, fontScale = 1.3f))
        assertFalse(shouldUseFourColumnMetricStrip(maxWidth = 900.dp, fontScale = 2.0f))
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
                    secondaryActions = listOf(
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
        val _ = composeRule.onNodeWithTag("notification_drawer_open_full_screen")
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
    @Config(qualifiers = "w412dp-h915dp-port")
    fun chatComposerRetainsReadableEditorAt412dpWithRoleplayActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Ahern", access = 13, handle = 1L))

        composeRule.setContent {
            WithFontScale(fontScale = 1.0f) {
                Box(Modifier.fillMaxSize()) {
                    ChatScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_composer_input")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(160.dp)
        val _ = composeRule.onNodeWithTag("chat_composer_send")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
        composeRule.runOnIdle { host.chatDrafts.setDraft(ChatDraftKey.Local, "/42 test") }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_chat_channel_label")
            .assertIsDisplayed()
            .assertTextEquals(app.getString(R.string.world_chat_channel_label, 42))
        val _ = composeRule.onNodeWithTag("chat_composer_input").assertWidthIsAtLeast(160.dp)
        composeRule.runOnIdle { host.chatDrafts.setDraft(ChatDraftKey.Local, "") }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("chat_composer_more_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("chat_composer_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_shout_switch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_roleplay_toggle").assertIsDisplayed()
    }

    @Test
    fun groupChatHeaderCollapsesSecondaryButtonsIntoOverflowAt360dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.randomUUID()
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(
                    id = groupId,
                    name = "Linkpoint Builders Guild International",
                    acceptNotices = true,
                    powers = 0L,
                ),
            ),
        )
        host.groupTarget.value = groupId to "Linkpoint Builders Guild International"

        composeRule.setContent {
            WithFontScale(fontScale = 2.0f) {
                Box(Modifier.fillMaxSize()) {
                    ChatScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        assertNodeWithinHorizontalViewport("group_search_button", 360f)
        assertNodeWithinHorizontalViewport("group_header_more_button", 360f)

        val _ = composeRule.onNodeWithTag("group_header_more_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_header_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_overflow_mute_item").assertIsDisplayed()
    }

    @Test
    fun transactionsHeroKeepsSingleActionRowAndInsightsToggleVisibleOn360x600At1x() {
        RuntimeEnvironment.setQualifiers("w360dp-h600dp")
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

        assertNodeWithinHorizontalViewport("transactions_send_linden_button", 360f)
        assertNodeWithinHorizontalViewport("transactions_actions_more_button", 360f)
        val _ = composeRule.onNodeWithTag("transactions_insights_toggle").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("transactions_actions_more_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("transactions_actions_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_buy_linden_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("transactions_web_history_button").assertIsDisplayed()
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

    @Test
    fun profileHeroBannerContainsScaledTextAndStacksActionBarAt320dpAnd360dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val targetId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val longName = "Alexandria Montclair-Kensington Resident"
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        val viewportWidthState = mutableStateOf(320.dp)
        val fontScaleState = mutableFloatStateOf(1.5f)

        composeRule.setContent {
            WithFontScale(fontScale = fontScaleState.floatValue) {
                Box(Modifier.size(width = viewportWidthState.value, height = 800.dp)) {
                    ProfileScreen(
                        host = host,
                        targetId = targetId,
                        targetName = longName,
                        selfIdOverride = selfId,
                        loadProfile = {
                            AvatarProfile(
                                id = targetId,
                                about = "Builder and explorer",
                                bornOn = "01/01/2020",
                                partnerId = null,
                                profileUrl = "",
                                flags = ProfileFlagBits.ONLINE or ProfileFlagBits.ALLOW_PUBLISH,
                            )
                        },
                        loadPicks = { emptyList() },
                    )
                }
            }
        }

        for (widthDp in listOf(320, 360)) {
            for (fontScale in listOf(1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    viewportWidthState.value = widthDp.dp
                    fontScaleState.floatValue = fontScale
                }
                composeRule.waitForIdle()

                val bannerBounds = composeRule.onNodeWithTag("profile_hero_banner", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot
                val portraitBounds = composeRule.onNodeWithTag("profile_hero_portrait", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot
                val nameBounds = composeRule.onNodeWithTag("profile_display_name", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot
                val statusBounds = composeRule.onNodeWithTag("profile_status_line", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot

                assertTrue(
                    "profile_hero_portrait ($portraitBounds) must overlap bottom edge of profile_hero_banner ($bannerBounds) at ${widthDp}dp/${fontScale}x",
                    portraitBounds.top < bannerBounds.bottom && portraitBounds.bottom > bannerBounds.bottom,
                )
                assertTrue(
                    "profile_display_name ($nameBounds) must render below profile_hero_banner ($bannerBounds) at ${widthDp}dp/${fontScale}x",
                    nameBounds.top >= bannerBounds.bottom - 1f,
                )
                assertTrue(
                    "profile_status_line ($statusBounds) must render below profile_hero_banner ($bannerBounds) at ${widthDp}dp/${fontScale}x",
                    statusBounds.top >= bannerBounds.bottom - 1f,
                )
                assertNodeWithinHorizontalViewport("profile_display_name", widthDp.toFloat())
                assertNodeWithinHorizontalViewport("profile_status_line", widthDp.toFloat())

                assertNodeWithinHorizontalViewport("profile_im_btn", widthDp.toFloat())
                assertNodeWithinHorizontalViewport("profile_offer_tp_btn", widthDp.toFloat())
                assertNodeWithinHorizontalViewport("profile_overflow_btn", widthDp.toFloat())

                val _ = composeRule.onNodeWithTag("profile_im_btn").assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("profile_offer_tp_btn").assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("profile_overflow_btn")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)

                val imBounds = composeRule.onNodeWithTag("profile_im_btn").fetchSemanticsNode().boundsInRoot
                val tpBounds = composeRule.onNodeWithTag("profile_offer_tp_btn").fetchSemanticsNode().boundsInRoot
                assertTrue(
                    "profile_offer_tp_btn (top=${tpBounds.top}) should stack below profile_im_btn (bottom=${imBounds.bottom}) at ${widthDp}dp/${fontScale}x",
                    tpBounds.top >= imBounds.bottom - 1f,
                )
            }
        }
    }

    @Test
    fun mapPortraitActionFooterStacksWithoutClippingAt320dpAnd360dp() {
        val viewportWidthState = mutableStateOf(320.dp)
        val fontScaleState = mutableFloatStateOf(1.5f)
        var teleportClicks = 0
        var bookmarkClicks = 0

        composeRule.setContent {
            WithFontScale(fontScale = fontScaleState.floatValue) {
                Box(Modifier.width(viewportWidthState.value)) {
                    MapPortraitActionFooter(
                        isConnected = true,
                        canTeleport = true,
                        onTeleport = { teleportClicks++ },
                        onBookmark = { bookmarkClicks++ },
                    )
                }
            }
        }

        var expectedClicks = 0
        for (widthDp in listOf(320, 360)) {
            for (fontScale in listOf(1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    viewportWidthState.value = widthDp.dp
                    fontScaleState.floatValue = fontScale
                }
                composeRule.waitForIdle()

                assertNodeWithinHorizontalViewport("map_teleport_button", widthDp.toFloat())
                assertNodeWithinHorizontalViewport("map_create_landmark_button", widthDp.toFloat())

                val _ = composeRule.onNodeWithTag("map_teleport_button")
                    .assertHeightIsAtLeast(48.dp)
                    .performSemanticsAction(SemanticsActions.OnClick)
                val _ = composeRule.onNodeWithTag("map_create_landmark_button")
                    .assertHeightIsAtLeast(48.dp)
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeRule.waitForIdle()
                expectedClicks++
                assertTrue("Teleport must remain clickable at ${widthDp}dp/${fontScale}x", teleportClicks == expectedClicks)
                assertTrue("Bookmark must remain clickable at ${widthDp}dp/${fontScale}x", bookmarkClicks == expectedClicks)

                val teleportBounds = composeRule.onNodeWithTag("map_teleport_button").fetchSemanticsNode().boundsInRoot
                val bookmarkBounds = composeRule.onNodeWithTag("map_create_landmark_button").fetchSemanticsNode().boundsInRoot
                assertTrue(
                    "Bookmark (top=${bookmarkBounds.top}) should stack below Teleport (bottom=${teleportBounds.bottom}) at ${widthDp}dp/${fontScale}x",
                    bookmarkBounds.top >= teleportBounds.bottom - 1f,
                )
            }
        }
    }

    @Test
    fun notificationCenterDrawerKeepsDndSwitchAndGroupNoticeActionsInsideDrawerAt320dpAnd360dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val noticeId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val groupId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val recordId = "group_notice_$noticeId"
        val now = System.currentTimeMillis()

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = noticeId,
                    groupId = groupId,
                    groupName = "Linkpoint Builders Guild",
                    senderName = "Aria Resident",
                    subject = "Weekly Build Contest Pack",
                    body = "Grab the attachment to join the event.",
                    timestampMs = now,
                    hasAttachment = true,
                    attachmentAssetType = 6,
                    attachmentName = "Contest Kit Box",
                    attachmentState = NoticeAttachmentState.AVAILABLE,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = recordId,
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Weekly Build Contest Pack",
                    subtitle = "Linkpoint Builders Guild",
                    body = "Grab the attachment to join the event.",
                    timestampMs = now,
                    status = NotificationStatus.UNREAD,
                    referenceId = noticeId.toString(),
                    groupId = groupId.toString(),
                    hasAttachment = true,
                    attachmentName = "Contest Kit Box",
                    attachmentTypeLabel = "Object",
                    attachmentAssetType = 6,
                ),
            ),
        )

        val viewportWidthState = mutableStateOf(320.dp)
        val fontScaleState = mutableFloatStateOf(1.5f)

        composeRule.setContent {
            WithFontScale(fontScale = fontScaleState.floatValue) {
                Box(Modifier.size(width = viewportWidthState.value, height = 900.dp)) {
                    NotificationCenterDrawer(
                        host = host,
                        onDismiss = {},
                    )
                }
            }
        }

        for (widthDp in listOf(320, 360)) {
            for (fontScale in listOf(1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    viewportWidthState.value = widthDp.dp
                    fontScaleState.floatValue = fontScale
                }
                composeRule.waitForIdle()

                val drawerBounds = composeRule.onNodeWithTag("notification_center_drawer", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot
                val switchBounds = composeRule.onNodeWithTag("notification_dnd_switch", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot
                assertTrue(
                    "notification_dnd_switch right (${switchBounds.right}) must stay within drawer right (${drawerBounds.right}) at ${widthDp}dp/${fontScale}x",
                    switchBounds.right <= drawerBounds.right + 1f && switchBounds.left >= drawerBounds.left - 1f,
                )
                val _ = composeRule.onNodeWithTag("notification_dnd_row").assertHeightIsAtLeast(48.dp)

                val saveTag = "notif_group_notice_save_$recordId"
                val declineTag = "notif_group_notice_decline_$recordId"
                val _ = composeRule.onNodeWithTag("notification_hub_list")
                    .performScrollToNode(hasTestTag("notification_card_group_notice"))
                composeRule.waitForIdle()

                val saveBounds = composeRule.onNodeWithTag(saveTag, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()
                    .boundsInRoot
                val declineBounds = composeRule.onNodeWithTag(declineTag, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()
                    .boundsInRoot

                assertTrue(
                    "$saveTag ($saveBounds) must stay inside drawer ($drawerBounds) at ${widthDp}dp/${fontScale}x",
                    saveBounds.left >= drawerBounds.left - 1f && saveBounds.right <= drawerBounds.right + 1f,
                )
                assertTrue(
                    "$declineTag ($declineBounds) must stay inside drawer ($drawerBounds) at ${widthDp}dp/${fontScale}x",
                    declineBounds.left >= drawerBounds.left - 1f && declineBounds.right <= drawerBounds.right + 1f,
                )
                assertTrue(
                    "$declineTag (top=${declineBounds.top}) should stack below $saveTag (bottom=${saveBounds.bottom}) at ${widthDp}dp/${fontScale}x",
                    declineBounds.top >= saveBounds.bottom - 1f,
                )
            }
        }
    }

    private fun assertInventoryFilterSheetFitsAtWidth(qualifiers: String, widthDp: Int) {
        val widthLabel = "${widthDp}dp"
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val filtersTitle = app.getString(UiComponentsR.string.commerce_grid_search_filters)
        val fontScaleState = mutableFloatStateOf(1.5f)

        composeRule.setContent {
            WithFontScale(fontScale = fontScaleState.floatValue) {
                InventoryFilterSheet(
                    filterState = InventoryFilterState(),
                    selectedAssetTypes = emptySet(),
                    enabled = true,
                    onSelectAssetFilter = {},
                    onToggleExtraAssetType = {},
                    onTogglePermissionFilter = {},
                    onToggleIncludeTrash = {},
                    onToggleDemosOnly = {},
                    onReset = {},
                    onDismiss = {},
                )
            }
        }

        for (fontScale in listOf(1.5f, 2.0f)) {
            composeRule.runOnIdle { fontScaleState.floatValue = fontScale }
            composeRule.waitForIdle()

            val sheetBounds = composeRule.onNodeWithTag("inventory_filter_sheet", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
            val headingSemantics = composeRule.onNodeWithText(filtersTitle, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val headingBounds = headingSemantics.boundsInRoot
            val headingLayouts = mutableListOf<TextLayoutResult>()
            val getTextLayout = headingSemantics.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            val _ = getTextLayout?.invoke(headingLayouts)
            assertTrue(
                "Filters heading ($headingBounds) must stay inside sheet ($sheetBounds) with non-zero width at $widthLabel/${fontScale}x",
                headingBounds.left >= sheetBounds.left - 1f &&
                    headingBounds.right <= sheetBounds.right + 1f &&
                    headingBounds.width > 0f,
            )
            // PanelChromeHeader reserves 48dp for the close button + 12dp gap beside the title.
            val expectedHeaderTitleMaxWidthPx = (widthDp - 32 - 60) * composeRule.density.density
            assertTrue(
                "Filters heading must receive uncrushed header width (>= $expectedHeaderTitleMaxWidthPx) and stay single-line at $widthLabel/${fontScale}x: " +
                    "bounds=$headingBounds, constraint=${headingLayouts.firstOrNull()?.layoutInput?.constraints?.maxWidth}, lines=${headingLayouts.firstOrNull()?.lineCount}",
                headingLayouts.isNotEmpty() &&
                    headingLayouts.first().layoutInput.constraints.maxWidth >= expectedHeaderTitleMaxWidthPx - 1f &&
                    headingLayouts.first().lineCount == 1,
            )

            for (tag in listOf("inventory_filter_sheet_reset", "inventory_filter_sheet_done")) {
                val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()
                    .boundsInRoot
                assertTrue(
                    "$tag ($bounds) must stay inside sheet ($sheetBounds) at $widthLabel/${fontScale}x",
                    bounds.left >= sheetBounds.left - 1f && bounds.right <= sheetBounds.right + 1f,
                )
            }

            for (tag in listOf("inventory_filter_date_newer_than", "inventory_filter_date_older_than")) {
                val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()
                    .boundsInRoot
                assertTrue(
                    "$tag ($bounds) must stay inside sheet ($sheetBounds) at $widthLabel/${fontScale}x",
                    bounds.left >= sheetBounds.left - 1f && bounds.right <= sheetBounds.right + 1f,
                )
            }
        }
    }

    @Test
    fun inventoryFilterSheetKeepsHeaderAndDateDirectionChipsWithinBoundsAt320dp() {
        assertInventoryFilterSheetFitsAtWidth(qualifiers = "w320dp-h800dp", widthDp = 320)
    }

    @Test
    fun inventoryFilterSheetKeepsHeaderAndDateDirectionChipsWithinBoundsAt360dp() {
        assertInventoryFilterSheetFitsAtWidth(qualifiers = "w360dp-h800dp", widthDp = 360)
    }

    @Test
    fun adaptiveHeaderActionBarSelectedActionPreservesToggleSemanticsAndTouchTarget() {
        var toggled = false
        composeRule.setContent {
            AdaptiveHeaderActionBar(
                title = { Text("Toggle Test", maxLines = 1) },
                primaryAction = AdaptiveActionItem(
                    label = "Filter",
                    icon = Icons.Filled.Search,
                    selected = true,
                    stateDescription = "Active",
                    onClick = { toggled = true },
                    testTag = "test_selected_toggle",
                ),
            )
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("test_selected_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(
            ToggleableState.On,
            node.config.getOrNull(SemanticsProperties.ToggleableState),
        )
        val _ = composeRule.onNodeWithTag("test_selected_toggle")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue("Selected inline toggle action must remain clickable", toggled)
    }

    private fun collectRoundedTactileBevels(node: SemanticsNode): List<RoundedTactileBevelElement> {
        val out = mutableListOf<RoundedTactileBevelElement>()
        node.layoutInfo.getModifierInfo().forEach { info ->
            info.modifier.foldIn(Unit) { _, element ->
                if (element is RoundedTactileBevelElement) {
                    out += element
                }
            }
        }
        return out
    }

    private fun collectSharpRetroBevels(node: SemanticsNode): List<Bevel3DFrameElement> {
        val out = mutableListOf<Bevel3DFrameElement>()
        node.layoutInfo.getModifierInfo().forEach { info ->
            info.modifier.foldIn(Unit) { _, element ->
                if (element is Bevel3DFrameElement) {
                    out += element
                }
            }
        }
        return out
    }

    @Test
    fun skeuomorphAdaptiveHeaderActionBarAppliesAndSuppressesRoundedTactileBevel() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.SKEUOMORPH) {
                AdaptiveHeaderActionBar(
                    title = { Text("Local Chat", maxLines = 1) },
                    modifier = Modifier.testTag("skeuo_action_bar_chrome"),
                    applyHeaderChrome = true,
                )
                AdaptiveHeaderActionBar(
                    title = { Text("No Chrome", maxLines = 1) },
                    modifier = Modifier.testTag("skeuo_action_bar_no_chrome"),
                    applyHeaderChrome = false,
                )
                AdaptiveHeaderActionBar(
                    title = { Text("No Decorators", maxLines = 1) },
                    modifier = Modifier.testTag("skeuo_action_bar_no_decorators"),
                    applyHeaderChrome = true,
                    showHeaderDecorators = false,
                )
                AdaptiveHeaderActionBar(
                    title = { Text("No Background", maxLines = 1) },
                    modifier = Modifier.testTag("skeuo_action_bar_no_bg"),
                    applyHeaderChrome = true,
                    showHeaderContainerBackground = false,
                )
            }
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = true,
            ) {
                AdaptiveHeaderActionBar(
                    title = { Text("High Contrast", maxLines = 1) },
                    modifier = Modifier.testTag("skeuo_action_bar_hc"),
                    applyHeaderChrome = true,
                )
            }
        }
        composeRule.waitForIdle()

        val chromeNode = composeRule.onNodeWithTag("skeuo_action_bar_chrome", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val roundedBevels = collectRoundedTactileBevels(chromeNode)
        assertEquals(1, roundedBevels.size)
        val bevel = roundedBevels.single()
        assertEquals(0.dp, bevel.cornerRadius)
        assertEquals(0.dp, bevel.bottomCornerRadius)
        assertTrue("Skeuomorph adaptive action bar tactile bevel must be raised", bevel.raised)
        assertFalse("Skeuomorph adaptive action bar must not draw a competing rim", bevel.drawRim)
        assertTrue("Skeuomorph adaptive action bar must omit bottom edge when flat", bevel.omitBottomEdgeWhenFlat)
        assertTrue(
            "Skeuomorph adaptive action bar must not attach sharp retro Bevel3DFrameElement",
            collectSharpRetroBevels(chromeNode).isEmpty(),
        )

        for (tag in listOf(
            "skeuo_action_bar_no_chrome",
            "skeuo_action_bar_no_decorators",
            "skeuo_action_bar_no_bg",
            "skeuo_action_bar_hc",
        )) {
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            assertTrue(
                "Expected zero RoundedTactileBevelElements on $tag",
                collectRoundedTactileBevels(node).isEmpty(),
            )
        }
    }

    @Test
    fun win95AdaptiveHeaderActionBarPreservesSharpRetroBevelWithoutRoundedTactileBevel() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.WIN95) {
                AdaptiveHeaderActionBar(
                    title = { Text("Win95 Chat", maxLines = 1) },
                    modifier = Modifier.testTag("win95_action_bar_chrome"),
                    applyHeaderChrome = true,
                )
            }
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("win95_action_bar_chrome", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Expected sharp retro Bevel3DFrameElement on win95_action_bar_chrome",
            collectSharpRetroBevels(node).isNotEmpty(),
        )
        assertTrue(
            "Expected zero RoundedTactileBevelElements on win95_action_bar_chrome",
            collectRoundedTactileBevels(node).isEmpty(),
        )
    }
}
