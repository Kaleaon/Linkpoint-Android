package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class AdaptiveSocialTwoPaneLayoutComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun friendsScreen_sizesDetailPaneProportionallyAt600And672AndCapsAt1000() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000101")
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

        var containerWidthDp by mutableStateOf(600.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        FriendsScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("friend_row_$friendId").performClick()
        composeRule.waitForIdle()

        // 600dp container: primary list >= 360dp (>= 60%) and detail pane in 220..239dp.
        val primary600 = composeRule.onNodeWithTag("friends_primary_pane").getUnclippedBoundsInRoot()
        val detail600 = composeRule.onNodeWithTag("friends_detail_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected friends primary pane >= 360dp at 600dp container, got ${primary600.width}",
            primary600.width >= 360.dp,
        )
        assertTrue(
            "Expected friends detail pane in 220..239dp at 600dp container, got ${detail600.width}",
            detail600.width in 220.dp..239.dp,
        )
        assertTrue(
            "Expected detail pane (${detail600.left}) to sit to the right of primary pane (${primary600.right})",
            detail600.left >= primary600.right - 1.dp,
        )
        val _ = composeRule.onNodeWithTag("friend_im_$friendId").assertIsDisplayed()

        // 672dp container (1200dp tablet 56% split host): proportional ~255dp detail pane.
        composeRule.runOnUiThread { containerWidthDp = 672.dp }
        composeRule.waitForIdle()
        val primary672 = composeRule.onNodeWithTag("friends_primary_pane").getUnclippedBoundsInRoot()
        val detail672 = composeRule.onNodeWithTag("friends_detail_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected friends detail pane ~255dp at 672dp container, got ${detail672.width}",
            detail672.width in 252.dp..259.dp,
        )
        assertTrue(
            "Expected friends primary pane >= 412dp at 672dp container, got ${primary672.width}",
            primary672.width >= 412.dp,
        )

        // 1000dp container: detail pane caps at 340dp.
        composeRule.runOnUiThread { containerWidthDp = 1000.dp }
        composeRule.waitForIdle()
        val detail1000 = composeRule.onNodeWithTag("friends_detail_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected friends detail pane capped at 340dp at 1000dp container, got ${detail1000.width}",
            detail1000.width in 339.dp..341.dp,
        )
    }

    @Test
    fun chatScreenGroupRoster_sizesProportionallyAt600And672AndCapsAt1000() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000201")
        val memberId = UUID.fromString("00000000-0000-0000-0000-000000000202")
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
                        text = "Hello everyone in group chat!",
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

        var containerWidthDp by mutableStateOf(600.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        ChatScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_thread_chip_$groupId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_roster_toggle").performClick()
        composeRule.waitForIdle()

        // 600dp container: transcript >= 370dp (>= 62%) and roster in 200..229dp.
        val transcript600 = composeRule.onNodeWithTag("group_transcript_pane").getUnclippedBoundsInRoot()
        val roster600 = composeRule.onNodeWithTag("group_roster_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected group transcript pane >= 370dp at 600dp container, got ${transcript600.width}",
            transcript600.width >= 370.dp,
        )
        assertTrue(
            "Expected group roster pane in 200..229dp at 600dp container, got ${roster600.width}",
            roster600.width in 200.dp..229.dp,
        )
        assertTrue(
            "Expected roster pane (${roster600.left}) to sit to the right of transcript (${transcript600.right})",
            roster600.left >= transcript600.right - 1.dp,
        )
        val _ = composeRule.onNodeWithTag("group_roster_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Alice Builder").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("group_roster_profile_$memberId").assertIsDisplayed()

        // 672dp container: proportional ~242dp roster pane.
        composeRule.runOnUiThread { containerWidthDp = 672.dp }
        composeRule.waitForIdle()
        val transcript672 = composeRule.onNodeWithTag("group_transcript_pane").getUnclippedBoundsInRoot()
        val roster672 = composeRule.onNodeWithTag("group_roster_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected group roster pane ~242dp at 672dp container, got ${roster672.width}",
            roster672.width in 239.dp..245.dp,
        )
        assertTrue(
            "Expected group transcript pane >= 426dp at 672dp container, got ${transcript672.width}",
            transcript672.width >= 426.dp,
        )

        // 1000dp container: roster pane caps at 280dp.
        composeRule.runOnUiThread { containerWidthDp = 1000.dp }
        composeRule.waitForIdle()
        val roster1000 = composeRule.onNodeWithTag("group_roster_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected group roster pane capped at 280dp at 1000dp container, got ${roster1000.width}",
            roster1000.width in 279.dp..281.dp,
        )
    }

    @Test
    fun chatScreenGroupRoster_stacksModeratorControlsUnclippedAt600And672() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000211")
        val memberId = UUID.fromString("00000000-0000-0000-0000-000000000212")
        val participantName = "Alice Builder"
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(
            host.session,
            "_groups",
            listOf(
                GroupInfo(
                    id = groupId,
                    name = "Builders Guild",
                    acceptNotices = true,
                    powers = GroupPowers.SESSION_MODERATE,
                ),
            ),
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
                        fromName = participantName,
                        text = "Hello everyone in group chat!",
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
                    memberId to GroupSessionParticipant(agentId = memberId, name = participantName),
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

        var containerWidthDp by mutableStateOf(600.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        ChatScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_thread_chip_$groupId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_roster_toggle").performClick()
        composeRule.waitForIdle()

        fun assertStackedModeratorRowUnclipped(widthLabel: Dp) {
            val _ = composeRule.onNodeWithTag("group_roster_sheet").assertIsDisplayed()
            val rosterBounds = composeRule.onNodeWithTag("group_roster_pane").getUnclippedBoundsInRoot()

            val nameNode = composeRule.onNode(
                hasText(participantName) and hasAnyAncestor(hasTestTag("group_roster_row_$memberId")),
            )
            val _ = nameNode.assertIsDisplayed()
            val nameBounds = nameNode.getUnclippedBoundsInRoot()

            val muteTextNode = composeRule.onNodeWithTag("group_roster_mute_text_$memberId")
            val muteVoiceNode = composeRule.onNodeWithTag("group_roster_mute_voice_$memberId")
            val moreNode = composeRule.onNodeWithTag("group_roster_more_$memberId")
            val _ = muteTextNode.assertIsDisplayed()
            val _ = muteVoiceNode.assertIsDisplayed()
            val _ = moreNode.assertIsDisplayed()

            val muteTextBounds = muteTextNode.getUnclippedBoundsInRoot()
            val muteVoiceBounds = muteVoiceNode.getUnclippedBoundsInRoot()
            val moreBounds = moreNode.getUnclippedBoundsInRoot()

            // Stacked layout places all three moderation actions below the participant name.
            assertTrue(
                "Expected text mute button (${muteTextBounds.top}) below participant name (${nameBounds.bottom}) at $widthLabel",
                muteTextBounds.top >= nameBounds.bottom - 1.dp,
            )
            assertTrue(
                "Expected voice mute button (${muteVoiceBounds.top}) below participant name (${nameBounds.bottom}) at $widthLabel",
                muteVoiceBounds.top >= nameBounds.bottom - 1.dp,
            )
            assertTrue(
                "Expected overflow button (${moreBounds.top}) below participant name (${nameBounds.bottom}) at $widthLabel",
                moreBounds.top >= nameBounds.bottom - 1.dp,
            )

            // Participant name and all three buttons stay inside group_roster_pane horizontally.
            listOf(
                "participant name" to nameBounds,
                "text mute button" to muteTextBounds,
                "voice mute button" to muteVoiceBounds,
                "overflow button" to moreBounds,
            ).forEach { (label, bounds) ->
                assertTrue(
                    "Expected $label left (${bounds.left}) >= roster left (${rosterBounds.left}) at $widthLabel",
                    bounds.left >= rosterBounds.left - 1.dp,
                )
                assertTrue(
                    "Expected $label right (${bounds.right}) <= roster right (${rosterBounds.right}) at $widthLabel",
                    bounds.right <= rosterBounds.right + 1.dp,
                )
            }

            // Left-to-right non-overlapping order across the three moderation buttons.
            assertTrue(
                "Expected voice mute (${muteVoiceBounds.left}) to sit right of text mute (${muteTextBounds.right}) at $widthLabel",
                muteVoiceBounds.left >= muteTextBounds.right - 1.dp,
            )
            assertTrue(
                "Expected overflow (${moreBounds.left}) to sit right of voice mute (${muteVoiceBounds.right}) at $widthLabel",
                moreBounds.left >= muteVoiceBounds.right - 1.dp,
            )

            // Both mute buttons preserve the 48dp minimum touch target in both dimensions.
            assertTrue(
                "Expected text mute width >= 48dp at $widthLabel, got ${muteTextBounds.width}",
                muteTextBounds.width >= 48.dp,
            )
            assertTrue(
                "Expected text mute height >= 48dp at $widthLabel, got ${muteTextBounds.height}",
                muteTextBounds.height >= 48.dp,
            )
            assertTrue(
                "Expected voice mute width >= 48dp at $widthLabel, got ${muteVoiceBounds.width}",
                muteVoiceBounds.width >= 48.dp,
            )
            assertTrue(
                "Expected voice mute height >= 48dp at $widthLabel, got ${muteVoiceBounds.height}",
                muteVoiceBounds.height >= 48.dp,
            )
        }

        assertStackedModeratorRowUnclipped(600.dp)

        composeRule.runOnUiThread { containerWidthDp = 672.dp }
        composeRule.waitForIdle()
        assertStackedModeratorRowUnclipped(672.dp)
    }

    @Test
    fun radarScreen_collapsesToSinglePaneOn700x420CompactHeightAndUsesTwoPaneWhenTallEnough() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = UUID.fromString("00000000-0000-0000-0000-000000000301"),
                    name = "Nearby Resident",
                    x = 132,
                    y = 128,
                    z = 25,
                    distance = 4.0,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_RADAR, "avatar")

        var windowHeightDp by mutableStateOf(420.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = 700f,
                    heightDp = windowHeightDp.value,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(700.dp).height(windowHeightDp)) {
                        RadarScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 700x420dp compact-height window must collapse to single-pane layout.
        composeRule.onNodeWithTag("radar_two_pane_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("radar_portrait_collapsed_bar").assertIsDisplayed()

        // 700x520dp tall-enough window enters two-pane layout.
        composeRule.runOnUiThread { windowHeightDp = 520.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("radar_two_pane_row").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_portrait_collapsed_bar").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun mapScreen_capsInspectorAt420dpOnWideTabletsAndScalesProportionallyOnNarrowTwoPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "Ahern", access = 21, handle = 1099511628032000L),
        )
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))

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
                        MapScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 600dp narrow two-pane: map canvas preserves >= 360dp floor while inspector shrinks.
        val canvas600 = composeRule.onNodeWithTag("map_primary_pane").getUnclippedBoundsInRoot()
        val inspector600 = composeRule.onNodeWithTag("map_inspector_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected map canvas >= 360dp at 600dp container, got ${canvas600.width}",
            canvas600.width >= 359.dp,
        )
        assertTrue(
            "Expected map inspector < 260dp at 600dp container, got ${inspector600.width}",
            inspector600.width in 180.dp..260.dp,
        )

        // 840dp container: inspector scales proportionally below 420dp cap.
        composeRule.runOnUiThread { containerWidthDp = 840.dp }
        composeRule.waitForIdle()
        val canvas840 = composeRule.onNodeWithTag("map_primary_pane").getUnclippedBoundsInRoot()
        val inspector840 = composeRule.onNodeWithTag("map_inspector_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected map inspector proportional in 330..370dp at 840dp container, got ${inspector840.width}",
            inspector840.width in 330.dp..370.dp,
        )
        assertTrue(
            "Expected map canvas > inspector at 840dp container, got canvas=${canvas840.width}, inspector=${inspector840.width}",
            canvas840.width > inspector840.width,
        )

        // 1280dp tablet (~1200dp post-rail, ~1176dp inner): inspector capped at <= 420dp, canvas gets remainder.
        composeRule.runOnUiThread { containerWidthDp = 1200.dp }
        composeRule.waitForIdle()
        val canvas1200 = composeRule.onNodeWithTag("map_primary_pane").getUnclippedBoundsInRoot()
        val inspector1200 = composeRule.onNodeWithTag("map_inspector_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected map inspector capped at <= 420dp on 1280dp tablet (~1200dp post-rail), got ${inspector1200.width}",
            inspector1200.width in 419.dp..421.dp,
        )
        assertTrue(
            "Expected map canvas to absorb remaining width (>= 720dp) at 1200dp, got ${canvas1200.width}",
            canvas1200.width >= 720.dp,
        )

        // 1400dp tablet (~1320dp post-rail, ~1296dp inner): inspector stays capped at <= 420dp.
        composeRule.runOnUiThread { containerWidthDp = 1320.dp }
        composeRule.waitForIdle()
        val canvas1320 = composeRule.onNodeWithTag("map_primary_pane").getUnclippedBoundsInRoot()
        val inspector1320 = composeRule.onNodeWithTag("map_inspector_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected map inspector capped at <= 420dp on 1400dp tablet (~1320dp post-rail), got ${inspector1320.width}",
            inspector1320.width in 419.dp..421.dp,
        )
        assertTrue(
            "Expected map canvas to absorb remaining width (>= 840dp) at 1320dp, got ${canvas1320.width}",
            canvas1320.width >= 840.dp,
        )
    }
}
