package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Compose Robolectric tests verifying that [WorldChatBar] measures its full persistent
 * bottom chrome (input bar + [WorldQuickSoundboardStrip] + [RoleplayChatStrip]) while excluding
 * transient overlays ([WorldChatMiniFeed], [NearbyChatOverlayStrip]), and that bottom HUD
 * clearance and [VoiceLiveCaptionOverlay] anchor cleanly above the measured stack.
 */
@RunWith(RobolectricTestRunner::class)
class WorldChatBarBottomClearanceComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleGestures(): List<ActiveGesture> = listOf(
        ActiveGesture(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Dance Wave",
            trigger = "/wave",
            steps = listOf(GestureStep.Chat("Hi!")),
            loaded = true,
        ),
        ActiveGesture(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Club Spin",
            trigger = "/spin",
            steps = listOf(GestureStep.Chat("Spin!")),
            loaded = true,
        ),
    )

    @Test
    fun singleSoundboardStripIsIncludedInMeasuredChatChromeAcrossDensityProfiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val gestures = sampleGestures()
        val accountScope = app.host.activeAccountKey()
        val _ = app.host.gestureSoundboardStore.clearAccount(accountScope)
        val _ = app.host.gestureSoundboardStore.setFavorite(accountScope, gestures[0].itemId, true)
        seedActiveGestures(app.host.session, gestures)

        var activeProfile by mutableStateOf(DensityProfile.COMPACT)
        val measuredHeightPx = mutableIntStateOf(0)
        var densityScale = 1f

        composeRule.setContent {
            densityScale = LocalDensity.current.density
            val layoutPack = remember(activeProfile) {
                LayoutPacks.DEFAULT.copy(
                    key = "chat_clearance_${activeProfile.name.lowercase()}",
                    densityProfile = activeProfile,
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    onInputBarHeightChanged = { measuredHeightPx.intValue = it },
                )
            }
        }

        for (profile in listOf(DensityProfile.COMPACT, DensityProfile.STANDARD, DensityProfile.COMFORTABLE)) {
            composeRule.runOnUiThread {
                activeProfile = profile
                val _ = app.host.gestureSoundboardStore.setQuickStripVisible(accountScope, false)
            }
            composeRule.waitForIdle()
            val bareHeightDp = measuredHeightPx.intValue / densityScale

            composeRule.runOnUiThread {
                val _ = app.host.gestureSoundboardStore.setQuickStripVisible(accountScope, true)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()
            val withStripHeightDp = measuredHeightPx.intValue / densityScale
            val addedHeightDp = withStripHeightDp - bareHeightDp

            assertTrue(
                "[$profile] Expected quick soundboard strip to add >= 52dp to measured chat chrome, got ${addedHeightDp}dp " +
                    "(bare=${bareHeightDp}dp, withStrip=${withStripHeightDp}dp)",
                addedHeightDp >= 52f,
            )
        }
    }

    @Test
    fun dualStripsAndExpandedDiceTrayExpandMeasuredChromeAndClearHudAndLiveCaptions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val gestures = sampleGestures()
        val accountScope = app.host.activeAccountKey()
        val _ = app.host.gestureSoundboardStore.clearAccount(accountScope)
        val _ = app.host.gestureSoundboardStore.setQuickStripVisible(accountScope, true)
        val _ = app.host.gestureSoundboardStore.setFavorite(accountScope, gestures[0].itemId, true)
        seedActiveGestures(app.host.session, gestures)

        val measuredChatHeightPx = mutableIntStateOf(0)
        val chatBarMinHeight = HUD_MIN_TOUCH_TARGET
        val extraHudPadBottom = 6.dp
        var densityScale = 1f

        composeRule.setContent {
            val density = LocalDensity.current
            densityScale = density.density
            val measuredChatChromeDp = with(density) { measuredChatHeightPx.intValue.toDp() }
            val captionBottomPadding = computeVoiceLiveCaptionBottomPadding(
                measuredChatChromeHeightDp = measuredChatChromeDp,
                chatBarMinHeight = chatBarMinHeight,
                extraHudPadBottom = extraHudPadBottom,
            )
            val measuredBottomHudHeight = computeMeasuredBottomHudHeight(
                liveCaptionHeightDp = 0.dp,
                chatInputBarHeightDp = measuredChatChromeDp,
                extraBottomPadding = extraHudPadBottom,
            )
            val hudClearance = computeHudBottomClearance(
                measuredBottomHudHeight = measuredBottomHudHeight,
                bottomColumnVisible = true,
                extraBottomPadding = extraHudPadBottom,
                minBottomBarHeight = maxOf(HUD_MIN_BOTTOM_BAR_HEIGHT, chatBarMinHeight + 14.dp),
            )
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Simulated bottom HUD cluster anchored via hudBottomClearance
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(bottom = hudClearance)
                            .testTag("simulated_bottom_hud_cluster"),
                    ) {
                        Text("Move")
                    }
                    // Simulated VoiceLiveCaptionOverlay anchored via computeVoiceLiveCaptionBottomPadding
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = captionBottomPadding)
                            .testTag("simulated_voice_live_caption"),
                    ) {
                        Text("Caption")
                    }
                    WorldChatBar(
                        host = app.host,
                        focusRequester = remember { FocusRequester() },
                        onOpenFullChat = {},
                        barMinHeight = chatBarMinHeight,
                        onInputBarHeightChanged = { measuredChatHeightPx.intValue = it },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 6.dp + extraHudPadBottom),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()
        val singleStripPx = measuredChatHeightPx.intValue

        // Expand RoleplayChatStrip
        val _ = composeRule.onNodeWithTag("world_chat_roleplay_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("roleplay_chat_strip").assertIsDisplayed()
        val dualStripPx = measuredChatHeightPx.intValue
        assertTrue(
            "Expected dual strips (${dualStripPx}px) to measure taller than single strip (${singleStripPx}px)",
            dualStripPx > singleStripPx,
        )

        // Expand custom dice tray inside RoleplayChatStrip
        val _ = composeRule.onNodeWithTag("roleplay_dice_tray_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("roleplay_dice_tray").assertIsDisplayed()
        val diceTrayPx = measuredChatHeightPx.intValue
        assertTrue(
            "Expected expanded dice tray (${diceTrayPx}px) to measure taller than collapsed roleplay strip (${dualStripPx}px)",
            diceTrayPx > dualStripPx,
        )

        // Verify zero vertical overlap between persistent chrome, simulated HUD cluster, and live captions
        val chromeBounds = composeRule.onNodeWithTag("world_chat_persistent_chrome").getUnclippedBoundsInRoot()
        val hudBounds = composeRule.onNodeWithTag("simulated_bottom_hud_cluster").getUnclippedBoundsInRoot()
        val captionBounds = composeRule.onNodeWithTag("simulated_voice_live_caption").getUnclippedBoundsInRoot()
        assertTrue(
            "Bottom HUD cluster bottom (${hudBounds.bottom}) must sit above persistent chat chrome top (${chromeBounds.top})",
            hudBounds.bottom <= chromeBounds.top,
        )
        assertTrue(
            "Live caption bottom (${captionBounds.bottom}) must sit above persistent chat chrome top (${chromeBounds.top})",
            captionBounds.bottom <= chromeBounds.top,
        )

        // Collapse both strips and verify live caption returns to baseline offset
        val _ = composeRule.onNodeWithTag("world_chat_roleplay_toggle").performClick()
        composeRule.runOnUiThread {
            val _ = app.host.gestureSoundboardStore.setQuickStripVisible(accountScope, false)
        }
        composeRule.waitForIdle()

        val baselinePx = measuredChatHeightPx.intValue
        assertTrue(
            "Expected baseline input height (${baselinePx}px) to shrink below single-strip height (${singleStripPx}px)",
            baselinePx < singleStripPx,
        )
        val baselineCaptionBounds = composeRule.onNodeWithTag("simulated_voice_live_caption").getUnclippedBoundsInRoot()
        assertTrue(
            "Live caption must move back down toward baseline when strips hide " +
                "(baselineBottom=${baselineCaptionBounds.bottom}, expandedBottom=${captionBounds.bottom})",
            baselineCaptionBounds.bottom > captionBounds.bottom,
        )
        assertTrue("Sanity check densityScale > 0", densityScale > 0f)
    }

    @Test
    fun expandingMiniFeedOrShowingNearbyChatToastsDoesNotInflateMeasuredChatChrome() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountScope = app.host.activeAccountKey()
        val _ = app.host.gestureSoundboardStore.clearAccount(accountScope)
        seedChatEntries(app.host.session, emptyList())

        var feedExpanded by mutableStateOf(false)
        val measuredHeightPx = mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    feedExpanded = feedExpanded,
                    onFeedExpandedChange = { feedExpanded = it },
                    onInputBarHeightChanged = { measuredHeightPx.intValue = it },
                )
            }
        }
        composeRule.waitForIdle()
        val baselineHeightPx = measuredHeightPx.intValue
        assertTrue("Expected positive baseline height, got $baselineHeightPx", baselineHeightPx > 0)

        // Inject a nearby local chat message to trigger NearbyChatOverlayStrip
        composeRule.runOnUiThread {
            seedChatEntries(
                app.host.session,
                listOf(
                    ChatEntry(
                        id = 1L,
                        kind = ChatKind.LOCAL,
                        fromId = UUID.randomUUID(),
                        fromName = "Nova",
                        text = "Hello from nearby chat!",
                        outgoing = false,
                        timestampMs = System.currentTimeMillis(),
                    ),
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(
            "NearbyChatOverlayStrip must not inflate measured persistent chat chrome height",
            baselineHeightPx,
            measuredHeightPx.intValue,
        )

        // Expand WorldChatMiniFeed
        composeRule.runOnUiThread { feedExpanded = true }
        composeRule.waitForIdle()
        assertEquals(
            "Expanding WorldChatMiniFeed must not inflate measured persistent chat chrome height",
            baselineHeightPx,
            measuredHeightPx.intValue,
        )
    }

    @Test
    fun suppressAccessoryStripsHidesSoundboardStripAndScalesChipsWithBarMinHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val gestures = sampleGestures()
        val accountScope = app.host.activeAccountKey()
        val _ = app.host.gestureSoundboardStore.clearAccount(accountScope)
        val _ = app.host.gestureSoundboardStore.setQuickStripVisible(accountScope, true)
        val _ = app.host.gestureSoundboardStore.setFavorite(accountScope, gestures[0].itemId, true)
        seedActiveGestures(app.host.session, gestures)

        var suppressAccessoryStrips by mutableStateOf(false)
        val scaledBarMinHeight = 64.dp
        val measuredHeightPx = mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    barMinHeight = scaledBarMinHeight,
                    suppressAccessoryStrips = suppressAccessoryStrips,
                    onInputBarHeightChanged = { measuredHeightPx.intValue = it },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_quick_soundboard_chip_${gestures[0].itemId}")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(scaledBarMinHeight)
        val visibleHeightPx = measuredHeightPx.intValue

        // Suppressing (edit layout mode / one-handed mode) hides strip and shrinks measured chrome height
        composeRule.runOnUiThread { suppressAccessoryStrips = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_quick_soundboard_strip").assertDoesNotExist()
        assertTrue(
            "Suppressed measured height (${measuredHeightPx.intValue}px) must shrink below visible strip height (${visibleHeightPx}px)",
            measuredHeightPx.intValue < visibleHeightPx,
        )
        assertTrue(
            "Suppressing accessory strips must not mutate persisted quickStripVisible",
            app.host.gestureSoundboardStore.load(accountScope).quickStripVisible,
        )

        // Ending suppression restores strip and height
        composeRule.runOnUiThread { suppressAccessoryStrips = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()
        assertEquals(visibleHeightPx, measuredHeightPx.intValue)
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedActiveGestures(session: ViewerSession, gestures: List<ActiveGesture>) {
        val field = ViewerSession::class.java.getDeclaredField("_activeGestures")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<List<ActiveGesture>>
        flow.value = gestures
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedChatEntries(session: ViewerSession, entries: List<ChatEntry>) {
        val field = ViewerSession::class.java.getDeclaredField("_chat")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<List<ChatEntry>>
        flow.value = entries
    }
}
