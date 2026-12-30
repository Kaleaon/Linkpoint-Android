package app.linkpoint.viewer.ui

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.resolveChamferCutSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WorldChatBarCyberpunkComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldChatBarRendersCyberpunkCornerTicksPreservingTouchTargetsAndHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        val cyberpunkBarBounds = composeRule.onNodeWithTag("world_chat_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Cyberpunk chat bar height must be >= 48.dp", cyberpunkBarBounds.height >= 48.dp)
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        composeRule.runOnUiThread { layout = LayoutPacks.COMPACT }
        composeRule.waitForIdle()

        val compactBarBounds = composeRule.onNodeWithTag("world_chat_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Cyberpunk corner ticks must not alter outer chat bar height",
            compactBarBounds.height,
            cyberpunkBarBounds.height,
        )
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun worldChatBarCyberpunkHighContrastOverrideMeetsChromeFloorAndPreservesTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedHighContrast = false
        var observedTickContrast = 0.0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("paper"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = true,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                observedHighContrast = look.highContrast
                val tick = resolveWorldChatBarCyberpunkTickColor(
                    colorScheme = cs,
                    surfaceBackground = look.panelSurface,
                    inputFocused = true,
                    highContrast = look.highContrast,
                )
                observedTickContrast = ColorContrast.contrastRatio(tick, look.panelSurface.copy(alpha = 1f))
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        composeRule.waitForIdle()
        assertTrue("LocalLinkpointLook.highContrast must be true", observedHighContrast)
        assertTrue(
            "High-contrast chat bar tick must meet 4.5:1 chrome floor, got $observedTickContrast",
            observedTickContrast >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
        )
        val _ = composeRule.onNodeWithTag("world_chat_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun nearbyChatOverlayStripAndWorldChatBarHonorLiveLocalHighContrastEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sampleToast = NearbyChatToastItem(
            entry = ChatEntry(
                id = 77L,
                kind = ChatKind.LOCAL,
                fromId = null,
                fromName = "Vex",
                text = "Signal locked.",
                timestampMs = 1_000L,
            ),
            expiresAtMs = Long.MAX_VALUE,
        )
        var liveHighContrast by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("paper"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = false,
            ) {
                CompositionLocalProvider(LocalHighContrastEnabled provides liveHighContrast) {
                    val look = LocalLinkpointLook.current
                    NearbyChatOverlayStrip(
                        toasts = listOf(sampleToast),
                        translationStates = emptyMap(),
                        privacyShieldActive = false,
                        shape = look.badgeShape,
                        onTapToast = {},
                    )
                    WorldChatBar(
                        host = app.host,
                        focusRequester = remember { FocusRequester() },
                        onOpenFullChat = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_chat_fading_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_bar").assertIsDisplayed()

        composeRule.runOnUiThread { liveHighContrast = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_fading_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_bar").assertIsDisplayed()
    }

    @Test
    fun nearbyChatOverlayStripAndWorldChatMiniFeedAlignCyberpunkFeedChamferAndHighContrastTickStroke() {
        val sampleEntry = ChatEntry(
            id = 88L,
            kind = ChatKind.LOCAL,
            fromId = null,
            fromName = "Nyx",
            text = "Grid telemetry synced.",
            timestampMs = 2_000L,
        )
        val sampleToast = NearbyChatToastItem(
            entry = sampleEntry,
            expiresAtMs = Long.MAX_VALUE,
        )
        var highContrast by mutableStateOf(false)
        var capturedFeedShape: Shape? = null
        var capturedTickSpec: NearbyChatToastCyberpunkTickSpec? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("vaporwave"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                capturedFeedShape = look.feedShape
                capturedTickSpec = resolveNearbyChatToastCyberpunkTickSpec(
                    pack = LayoutPacks.CYBERPUNK,
                    look = look,
                    highContrast = highContrast,
                )
                NearbyChatOverlayStrip(
                    toasts = listOf(sampleToast),
                    translationStates = emptyMap(),
                    privacyShieldActive = false,
                    shape = look.feedShape,
                    onTapToast = {},
                )
                WorldChatMiniFeed(
                    lines = listOf(sampleEntry),
                    translationStates = emptyMap(),
                    containerColor = look.panelSurface,
                    border = look.panelBorder,
                    shape = look.feedShape,
                    onOpenFullChat = {},
                    onLinkClick = { _, _ -> },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_fading_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_feed").assertIsDisplayed()

        val density = Density(1f)
        val feedCutShape = capturedFeedShape as CutCornerShape
        assertEquals(8f, feedCutShape.topEnd.toPx(Size(100f, 100f), density), 0.001f)
        assertEquals(8.dp, capturedTickSpec?.cutSize)
        assertEquals(1.5.dp, capturedTickSpec?.strokeWidth)
        assertEquals(8.dp, resolveChamferCutSize(LayoutPacks.CYBERPUNK, ChamferSurfaceRole.FEED))
        assertEquals(6.dp, resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.FEED))

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_fading_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_feed").assertIsDisplayed()
        assertEquals(8.dp, capturedTickSpec?.cutSize)
        assertEquals(2.dp, capturedTickSpec?.strokeWidth)
    }
}
