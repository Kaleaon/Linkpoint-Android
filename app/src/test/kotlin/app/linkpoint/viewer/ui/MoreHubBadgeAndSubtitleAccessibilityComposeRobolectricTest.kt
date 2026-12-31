package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class MoreHubBadgeAndSubtitleAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun tileStateDescription(tag: String): String? = composeRule.onNodeWithTag(tag)
        .fetchSemanticsNode()
        .config
        .getOrNull(SemanticsProperties.StateDescription)

    private fun tileMergedText(tag: String): List<String> = composeRule.onNodeWithTag(tag)
        .fetchSemanticsNode()
        .config
        .getOrNull(SemanticsProperties.Text)
        .orEmpty()
        .map { it.text }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun nonMetroMoreHubTilesExposeLocalizedUnreadStateDescriptionAndExcludeBareBadgeDigits() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Accessibility Tester"
        val accountScope = host.activeAccountKey()

        val initialUnreadNoticeCount = host.session.unreadNoticeCount.value
        val initialNotifications = host.session.notifications.value
        val initialOutbox = host.pendingOutboxItems.value

        val unreadNotifications = List(3) { index ->
            NotificationRecord(
                id = "notice-$index",
                category = NotificationCategory.ALERTS,
                kind = NotificationKind.SIMULATOR_ALERT,
                title = "Notice $index",
                body = "Body $index",
                timestampMs = 1_700_000_000_000L + index,
                status = NotificationStatus.UNREAD,
            )
        }
        val queuedItem = (
            host.offlineOutboxStore.enqueueNotecardDraft(
                accountScope,
                "Queued Draft",
                "",
                "Draft body",
            ) as OfflineOutboxResult.Ok
            ).value

        try {
            setSessionFlow(host.session, "_unreadNoticeCount", 120)
            setSessionFlow(host.session, "_notifications", unreadNotifications)
            host.pendingOutboxItems.value = listOf(queuedItem)

            var destinationBadges by mutableStateOf(
                mapOf(
                    NavDestination.CHAT to 7,
                    NavDestination.FRIENDS to 5,
                ),
            )
            val visibleDestinations = listOf(NavDestination.WORLD, NavDestination.MORE)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.size(width = 600.dp, height = 960.dp)) {
                        MoreScreen(
                            host = host,
                            visibleNavDestinations = visibleDestinations,
                            destinationBadges = destinationBadges,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Groups (> 99 badge): visual badge exists, full 120 count in stateDescription, no bare "99+" in merged text.
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_groups"))
            val _ = composeRule.onNodeWithTag("more_item_groups_badge", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(
                app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 120, 120),
                tileStateDescription("more_item_groups"),
            )
            assertFalse(
                "Expected Groups merged text not to include bare '99+'",
                "99+" in tileMergedText("more_item_groups"),
            )

            // Notices: visual badge exists, localized count in stateDescription, no bare "3" in merged text.
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_notices"))
            val _ = composeRule.onNodeWithTag("more_item_notices_badge", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(
                app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 3, 3),
                tileStateDescription("more_item_notices"),
            )
            assertFalse(
                "Expected Notices merged text not to include bare '3'",
                "3" in tileMergedText("more_item_notices"),
            )

            // Hidden primary Chat: visual badge exists, localized count in stateDescription, no bare "7" in merged text.
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_nav_chat"))
            val _ = composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertIsDisplayed()
            assertEquals(
                app.resources.getQuantityString(UiComponentsR.plurals.shell_badge_unread_cd, 7, 7),
                tileStateDescription("more_item_nav_chat"),
            )
            assertFalse(
                "Expected hidden Chat merged text not to include bare '7'",
                "7" in tileMergedText("more_item_nav_chat"),
            )

            // Offline Outbox: visual badge exists, stateDescription stays null because subtitle speaks the count, no bare "1".
            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_offline_outbox"))
            val _ = composeRule.onNodeWithTag("more_item_offline_outbox_badge", useUnmergedTree = true).assertIsDisplayed()
            assertNull(tileStateDescription("more_item_offline_outbox"))
            assertFalse(
                "Expected Offline Outbox merged text not to include bare '1'",
                "1" in tileMergedText("more_item_offline_outbox"),
            )

            // Zero badges omit badge nodes and stateDescription.
            setSessionFlow(host.session, "_unreadNoticeCount", 0)
            setSessionFlow(host.session, "_notifications", emptyList<NotificationRecord>())
            composeRule.runOnUiThread { destinationBadges = emptyMap() }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_groups"))
            composeRule.onNodeWithTag("more_item_groups_badge", useUnmergedTree = true).assertDoesNotExist()
            assertNull(tileStateDescription("more_item_groups"))

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_notices"))
            composeRule.onNodeWithTag("more_item_notices_badge", useUnmergedTree = true).assertDoesNotExist()
            assertNull(tileStateDescription("more_item_notices"))

            val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag("more_item_nav_chat"))
            composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertDoesNotExist()
            assertNull(tileStateDescription("more_item_nav_chat"))
        } finally {
            setSessionFlow(host.session, "_unreadNoticeCount", initialUnreadNoticeCount)
            setSessionFlow(host.session, "_notifications", initialNotifications)
            host.pendingOutboxItems.value = initialOutbox
            host.offlineOutboxStore.removeItem(accountScope, queuedItem.id)
        }
    }

    @Test
    fun hiddenPrimaryRecoveryTilesRenderDistinctDescriptiveSubtitlesAcrossStandardAndMetroLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var useMetro by mutableStateOf(false)
        val visibleDestinations = listOf(NavDestination.WORLD, NavDestination.MORE)

        composeRule.setContent {
            val layoutPack = if (useMetro) LayoutPacks.byKey("metro") else LayoutPacks.DEFAULT
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 600.dp, height = 960.dp)) {
                    MoreScreen(
                        host = app.host,
                        visibleNavDestinations = visibleDestinations,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedSubtitles = mapOf(
            "more_item_nav_chat" to app.getString(R.string.more_nav_chat_subtitle),
            "more_item_nav_people" to app.getString(R.string.more_nav_friends_subtitle),
            "more_item_nav_map" to app.getString(R.string.more_nav_map_subtitle),
            "more_item_nav_radar" to app.getString(R.string.more_nav_radar_subtitle),
        )

        fun assertRecoverySubtitles(layoutLabel: String) {
            expectedSubtitles.forEach { (tag, expectedSubtitle) ->
                val _ = composeRule.onNodeWithTag("more_menu_list").performScrollToNode(hasTestTag(tag))
                val mergedText = tileMergedText(tag)
                assertEquals(
                    "$layoutLabel tile $tag should render distinct title and subtitle",
                    2,
                    mergedText.size,
                )
                assertEquals(
                    "$layoutLabel tile $tag should render descriptive subtitle",
                    expectedSubtitle,
                    mergedText[1],
                )
                assertFalse(
                    "$layoutLabel tile $tag subtitle must not repeat title (${mergedText[0]})",
                    mergedText[1].trim().equals(mergedText[0].trim(), ignoreCase = true),
                )
            }
        }

        assertRecoverySubtitles("Standard")

        composeRule.runOnUiThread { useMetro = true }
        composeRule.waitForIdle()
        assertRecoverySubtitles("Metro")
    }

    @Test
    fun syntheticDuplicateSubtitleIsOmittedInMoreHubTileAndMetroMoreLiveTile() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val layout = LocalLinkpointLayout.current
                val look = LocalLinkpointLook.current
                val hubChrome = resolveMoreHubChromeConfig(layout = layout, look = look, glassEnabled = false)
                val cs = MaterialTheme.colorScheme
                Box(Modifier.size(width = 600.dp, height = 600.dp)) {
                    MoreHubTileGrid(
                        tiles = listOf(
                            MoreHubTileModel(
                                testTag = "synthetic_hub_duplicate",
                                title = "Chat",
                                subtitle = "  chat  ",
                                icon = LinkpointIcons.Comms.ChatThread,
                                onClick = {},
                            ),
                            MoreHubTileModel(
                                testTag = "synthetic_hub_distinct",
                                title = "Chat",
                                subtitle = "Local chat & IMs",
                                icon = LinkpointIcons.Comms.ChatThread,
                                onClick = {},
                            ),
                        ),
                        columns = 2,
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        tileShape = look.tileShape,
                        tileSurfaceColor = hubChrome.tileSurfaceColor,
                        profileAndTileBorder = hubChrome.profileAndTileBorder,
                        isFrosted = false,
                    )
                    MetroMoreTileGrid(
                        tiles = listOf(
                            MetroMoreTileModel(
                                testTag = "synthetic_metro_duplicate",
                                title = "Radar",
                                subtitle = "RADAR",
                                icon = LinkpointIcons.Nav.Radar,
                                onClick = {},
                            ),
                            MetroMoreTileModel(
                                testTag = "synthetic_metro_distinct",
                                title = "Radar",
                                subtitle = "Nearby residents",
                                icon = LinkpointIcons.Nav.Radar,
                                onClick = {},
                            ),
                        ),
                        columns = 2,
                        metroTileColors = metroMoreTileColorPairs(cs),
                        colorOffset = 0,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(listOf("Chat"), tileMergedText("synthetic_hub_duplicate"))
        assertEquals(listOf("Chat", "Local chat & IMs"), tileMergedText("synthetic_hub_distinct"))
        assertEquals(listOf("radar"), tileMergedText("synthetic_metro_duplicate"))
        assertEquals(listOf("radar", "Nearby residents"), tileMergedText("synthetic_metro_distinct"))
        assertTrue(shouldRenderMoreTileSubtitle("Chat", "Local chat & IMs"))
        assertFalse(shouldRenderMoreTileSubtitle("Chat", " chat "))
        assertFalse(shouldRenderMoreTileSubtitle("Chat", "   "))
    }
}
