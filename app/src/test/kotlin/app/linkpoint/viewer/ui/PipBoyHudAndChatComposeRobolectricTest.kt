package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.PIP_BOY_COMPASS_TICK_COUNT
import app.linkpoint.viewer.ui.components.PIP_BOY_CROSSHAIR_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_JOYSTICK_TICK_COUNT
import app.linkpoint.viewer.ui.components.PIP_BOY_SHOUT_RING_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_WHISPER_RING_ALPHA
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying Pip-Boy HUD and chat styling across
 * [WorldMinimapOverlay], [VirtualTouchJoystick], [WorldChatBar], and [ChatScreen]
 * (`TranscriptList` and `Composer`), plus isolation for non-Pip-Boy layout packs.
 */
@RunWith(RobolectricTestRunner::class)
class PipBoyHudAndChatComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun setSessionFlow(session: Any, fieldName: String, value: Any?) {
        val field = session.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(session) as MutableStateFlow<Any?>).value = value
    }

    @Test
    fun pipBoyRadarScopeConstantsMatchReferenceSpecification() {
        assertEquals(16, PIP_BOY_COMPASS_TICK_COUNT)
        assertEquals(8, PIP_BOY_JOYSTICK_TICK_COUNT)
        assertEquals(0.55f, PIP_BOY_CROSSHAIR_ALPHA, 1e-4f)
        assertEquals(0.58f, PIP_BOY_SHOUT_RING_ALPHA, 1e-4f)
        assertEquals(0.85f, PIP_BOY_WHISPER_RING_ALPHA, 1e-4f)
    }

    @Test
    fun pipBoyMinimapOverlayRendersAndPreservesControlsAndSemantics() {
        var zoomClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                WorldMinimapOverlay(
                    state = MiniMapState(visible = true, showChatRings = true),
                    selfPos = Vec3(128f, 128f, 25f),
                    selfId = null,
                    cameraYawRad = 0f,
                    nearbyAvatars = emptyList(),
                    rlvaCanShowMinimap = true,
                    rlvaCanShowLocation = true,
                    onTapWalk = { _, _ -> },
                    onLongPressTeleport = { _, _ -> },
                    onCycleZoom = { zoomClicks++ },
                    onToggleRotate = {},
                    onClose = { closeClicks++ },
                    compact = false,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_minimap_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("minimap_canvas").assertExists()
        val _ = composeRule.onNodeWithTag("minimap_zoom_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("minimap_close_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.waitForIdle()
        assertEquals(1, zoomClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun pipBoyVirtualTouchJoystickRendersAndMaintainsWcagAaContrast() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                VirtualTouchJoystick(
                    horizontalMode = JoystickHorizontalMode.TURN,
                    onStateChanged = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_touch_joystick").assertIsDisplayed()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
            for ((pressed, runDetent) in listOf(false to false, true to false, true to true)) {
                val colors = resolveJoystickContrastColors(cs, extra, isPressed = pressed, isRunDetent = runDetent)
                val outerContrast = ColorContrast.contrastRatio(colors.outerBorder, colors.outerHalo)
                assertTrue(
                    "${palette.key} Pip-Boy joystick outer contrast $outerContrast < 3.0",
                    outerContrast >= ColorContrast.WCAG_AA_CHROME,
                )
                val guideContrast = ColorContrast.contrastRatio(colors.runGuideRing, colors.guideHalo)
                assertTrue(
                    "${palette.key} Pip-Boy joystick run guide contrast $guideContrast < 3.0",
                    guideContrast >= ColorContrast.WCAG_AA_CHROME,
                )
                val tickContrast = ColorContrast.contrastRatio(colors.directionTick, colors.tickHalo)
                assertTrue(
                    "${palette.key} Pip-Boy joystick tick contrast $tickContrast < 3.0",
                    tickContrast >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "${palette.key} Pip-Boy joystick baseFill must remain opaque enough over 3D scenes",
                    colors.baseFill != Color.Transparent && colors.baseFill.alpha >= JOYSTICK_BASE_FILL_IDLE_ALPHA - 0.005f,
                )
            }
        }

        val canonicalPipBoyKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        for (key in canonicalPipBoyKeys) {
            val palette = requireNotNull(Palettes.byKey(key)) { "Missing canonical palette $key" }
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, highContrast = true)
            val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, extra, highContrast = true)
            val hcFloor = ColorContrast.chromeFloor(highContrast = true)
            for ((pressed, runDetent) in listOf(false to false, true to false, true to true)) {
                val colors = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = extra,
                    isPressed = pressed,
                    isRunDetent = runDetent,
                    look = look,
                    highContrast = true,
                )
                assertTrue(
                    "$key HC Pip-Boy joystick outer contrast < $hcFloor",
                    ColorContrast.contrastRatio(colors.outerBorder, colors.outerHalo) >= hcFloor,
                )
                assertTrue(
                    "$key HC Pip-Boy joystick run guide contrast < $hcFloor",
                    ColorContrast.contrastRatio(colors.runGuideRing, colors.guideHalo) >= hcFloor,
                )
                assertTrue(
                    "$key HC Pip-Boy joystick tick contrast < $hcFloor",
                    ColorContrast.contrastRatio(colors.directionTick, colors.tickHalo) >= hcFloor,
                )
                val knobFill = resolvePipBoyJoystickKnobFillColor(
                    colorScheme = cs,
                    look = look,
                    isPressed = pressed,
                    isRunDetent = runDetent,
                    highContrast = true,
                )
                assertEquals(
                    "$key HC Pip-Boy joystick knob fill must be opaque (pressed=$pressed, run=$runDetent)",
                    1f,
                    knobFill.alpha,
                    1e-4f,
                )
                val knobAccent = when {
                    runDetent -> cs.tertiary
                    pressed -> cs.primary
                    else -> colors.directionTick
                }
                val knobHalo = resolvePipBoyJoystickKnobHaloColor(
                    knobAccentColor = knobAccent,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = true,
                )
                assertTrue(
                    "$key HC Pip-Boy joystick knob halo contrast < $hcFloor (pressed=$pressed, run=$runDetent)",
                    ColorContrast.contrastRatio(knobAccent, knobHalo) >= hcFloor,
                )
            }
        }
    }

    @Test
    fun worldChatBarShowsPipBoyPromptOnlyUnderPipBoyLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_pipboy_prompt").assertExists()
    }

    @Test
    fun worldChatBarOmitsPipBoyPromptUnderDefaultLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        composeRule.onNodeWithTag("world_chat_pipboy_prompt").assertDoesNotExist()
    }

    @Test
    fun transcriptListRendersPipBoyTerminalLogRowsWithBracketedTimestampsAndBadges() {
        val senderId = UUID.randomUUID()
        val contactSet = ContactSet(id = "vip", name = "VIP", colorArgb = 0xFF33FF66L)
        val messages = listOf(
            TranscriptMessage(
                id = 101L,
                senderId = senderId,
                senderHeader = "Vault Dweller",
                actionSenderName = "Vault Dweller",
                bodyText = "Found a working water chip near the sector.",
                outgoing = false,
                timestampMs = 1_700_000_000_000L,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 102L,
                senderId = null,
                senderHeader = "You",
                actionSenderName = "You",
                bodyText = "Copy that, heading back.",
                outgoing = true,
                timestampMs = 1_700_000_060_000L,
                isObject = false,
                isHistorical = false,
            ),
        )
        val matcher = KeywordAlertMatcher.compile(
            config = KeywordAlertConfig(
                enabled = true,
                rawKeywords = "water chip",
                watchLocalChat = true,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                TranscriptList(
                    messages = messages,
                    emptyMessage = "No messages",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "local_chat_row_",
                    resolveContactSet = { id, _ ->
                        if (id == senderId) {
                            ResolvedContactSetInfo(
                                sets = listOf(contactSet),
                                primarySet = contactSet,
                                colorArgb = contactSet.colorArgb,
                                alias = null,
                            )
                        } else {
                            ResolvedContactSetInfo()
                        }
                    },
                    keywordMatcher = matcher,
                    keywordScope = KeywordAlertScope.LOCAL_CHAT,
                )
            }
        }

        val incomingRow = composeRule.onNodeWithTag("local_chat_row_101")
        val _ = incomingRow.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_row_actions_101").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("water chip", substring = true).assertIsDisplayed()
        val _ = composeRule.onAllNodesWithText("[", substring = true).assertCountEquals(0)
        val _ = composeRule.onAllNodesWithText("]", substring = true).assertCountEquals(0)
        val _ = composeRule.onAllNodesWithText(":", substring = true).assertCountEquals(2)
        val _ = composeRule.onNodeWithText("Vault Dweller", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_set_badge_101", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("chat_keyword_alert_badge_101", useUnmergedTree = true).assertExists()

        val outgoingRow = composeRule.onNodeWithTag("local_chat_row_102")
        val _ = outgoingRow.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_row_actions_102").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Copy that, heading back.", substring = true).assertIsDisplayed()
    }

    @Test
    fun chatScreenComposerShowsPipBoyPromptUnderPipBoyLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 7L,
                    kind = ChatKind.LOCAL,
                    fromId = UUID.randomUUID(),
                    fromName = "Overseer",
                    text = "Welcome to Vault 13.",
                    outgoing = false,
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PIP_BOY) {
                Box(Modifier.width(411.dp).fillMaxSize()) {
                    ChatScreen(host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("chat_composer_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_pipboy_prompt", useUnmergedTree = true).assertExists()
    }

    @Test
    fun chatScreenComposerOmitsPipBoyPromptUnderDefaultLayout() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(411.dp).fillMaxSize()) {
                    ChatScreen(host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("chat_composer_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("chat_composer_input").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_composer_pipboy_prompt", useUnmergedTree = true).assertDoesNotExist()
    }
}
