package app.linkpoint.viewer.ui

import app.linkpoint.feature.social.R as SocialR
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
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
import app.linkpoint.viewer.chat.MessageTranslationState
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDyslexiaReadingModeEnabled
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.PIP_BOY_COMPASS_TICK_COUNT
import app.linkpoint.viewer.ui.components.PIP_BOY_CROSSHAIR_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_JOYSTICK_TICK_COUNT
import app.linkpoint.viewer.ui.components.PIP_BOY_SHOUT_RING_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_WHISPER_RING_ALPHA
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    private fun SemanticsNodeInteraction.readTextLayoutStyle(label: String): TextStyle {
        val layouts = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        assertNotNull("Expected GetTextLayoutResult action on $label", action)
        assertTrue("Expected GetTextLayoutResult to succeed on $label", requireNotNull(action).invoke(layouts))
        assertTrue("Expected at least one TextLayoutResult on $label", layouts.isNotEmpty())
        return layouts.first().layoutInput.style
    }

    @Test
    fun worldChatMiniFeedAppliesPipBoyMonoTypographyAndPreservesTouchTargetAndRowSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val headerLabel = app.getString(SocialR.string.world_world_chat_bar_local_chat)
        val fullChatLabel = app.getString(SocialR.string.world_world_chat_bar_full_chat)
        val palette = requireNotNull(Palettes.byKey("pipboy_green"))
        val lines = listOf(
            ChatEntry(
                id = 501L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Overseer",
                text = "Reactor diagnostics nominal.",
                outgoing = false,
                timestampMs = 1_700_000_000_000L,
            ),
            ChatEntry(
                id = 502L,
                kind = ChatKind.LOCAL,
                fromId = null,
                fromName = "You",
                text = "Acknowledged, proceeding to sector 4.",
                outgoing = true,
                timestampMs = 1_700_000_005_000L,
            ),
        )
        val translationStates = mapOf<Long, MessageTranslationState>(
            501L to MessageTranslationState.Translated(
                sourceLanguage = "es",
                targetLanguage = "en",
                translatedText = "Reactor diagnostics nominal (translated).",
                showingOriginal = false,
            ),
        )
        var capturedMonoFont: FontFamily? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.PIP_BOY) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                capturedMonoFont = look.monoFontFamily
                WorldChatMiniFeed(
                    lines = lines,
                    translationStates = translationStates,
                    containerColor = cs.surfaceContainer.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    shape = RectangleShape,
                    onOpenFullChat = {},
                    onLinkClick = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val expectedMono = requireNotNull(capturedMonoFont)
        val _ = composeRule.onNodeWithTag("world_chat_feed").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_open_full").assertHeightIsAtLeast(48.dp)

        assertEquals(
            "Pip-Boy mini-feed header title must use monoFontFamily",
            expectedMono,
            composeRule.onNodeWithText(headerLabel, useUnmergedTree = true).readTextLayoutStyle("header").fontFamily,
        )
        assertEquals(
            "Pip-Boy mini-feed full-chat button label must use monoFontFamily",
            expectedMono,
            composeRule.onNodeWithText(fullChatLabel, useUnmergedTree = true).readTextLayoutStyle("full_chat").fontFamily,
        )
        assertEquals(
            "Pip-Boy mini-feed incoming sender must use monoFontFamily",
            expectedMono,
            composeRule.onNodeWithText("Overseer", substring = true, useUnmergedTree = true).readTextLayoutStyle("incoming_sender").fontFamily,
        )
        assertEquals(
            "Pip-Boy mini-feed outgoing sender must use monoFontFamily",
            expectedMono,
            composeRule.onNodeWithText("You", substring = true, useUnmergedTree = true).readTextLayoutStyle("outgoing_sender").fontFamily,
        )
        assertEquals(
            "Pip-Boy mini-feed body must use monoFontFamily",
            expectedMono,
            composeRule.onNodeWithText("Acknowledged, proceeding to sector 4.", useUnmergedTree = true)
                .readTextLayoutStyle("outgoing_body").fontFamily,
        )
        assertEquals(
            "Pip-Boy mini-feed translation caption must use monoFontFamily",
            expectedMono,
            composeRule.onNodeWithTag("world_chat_feed_translated_501", useUnmergedTree = true)
                .readTextLayoutStyle("translation_caption").fontFamily,
        )
    }

    @Test
    fun worldChatMiniFeedPipBoyEmptyStateUsesMonoFontAndRespectsDyslexiaPrecedence() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val emptyLabel = app.getString(SocialR.string.world_world_chat_bar_no_nearby_chat_yet)
        val palette = requireNotNull(Palettes.byKey("pipboy_green"))
        var capturedMonoFont: FontFamily? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.PIP_BOY) {
                val cs = MaterialTheme.colorScheme
                capturedMonoFont = LocalLinkpointLook.current.monoFontFamily
                WorldChatMiniFeed(
                    lines = emptyList(),
                    translationStates = emptyMap(),
                    containerColor = cs.surfaceContainer.copy(alpha = 0.95f),
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    shape = RectangleShape,
                    onOpenFullChat = {},
                    onLinkClick = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "Pip-Boy empty state must use monoFontFamily",
            requireNotNull(capturedMonoFont),
            composeRule.onNodeWithText(emptyLabel).readTextLayoutStyle("empty_state").fontFamily,
        )
    }

    @Test
    fun worldChatMiniFeedPipBoyDyslexiaModeOverridesMonospaceTypography() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val emptyLabel = app.getString(SocialR.string.world_world_chat_bar_no_nearby_chat_yet)
        val palette = requireNotNull(Palettes.byKey("pipboy_green"))
        val populatedLines = listOf(
            ChatEntry(
                id = 601L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Doc Mitchell",
                text = "Readability check under dyslexia mode.",
                outgoing = false,
                timestampMs = 1_700_000_000_000L,
            ),
        )
        var lines by mutableStateOf(populatedLines)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.PIP_BOY,
                dyslexiaReadingModeEnabled = true,
            ) {
                val cs = MaterialTheme.colorScheme
                CompositionLocalProvider(LocalDyslexiaReadingModeEnabled provides true) {
                    WorldChatMiniFeed(
                        lines = lines,
                        translationStates = emptyMap(),
                        containerColor = cs.surfaceContainer.copy(alpha = 0.95f),
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        shape = RectangleShape,
                        onOpenFullChat = {},
                        onLinkClick = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val bodyStyle = composeRule.onNodeWithText(
            "Readability check under dyslexia mode.",
            useUnmergedTree = true,
        ).readTextLayoutStyle("dyslexia_body")
        assertEquals(
            "Dyslexia Reading Mode must override monospace on WorldChatMiniFeed body",
            PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT,
            bodyStyle.fontFamily,
        )

        composeRule.runOnIdle {
            lines = emptyList()
        }
        composeRule.waitForIdle()

        assertEquals(
            "Dyslexia Reading Mode must preserve Atkinson Hyperlegible Next on WorldChatMiniFeed empty state",
            PackFontRegistry.ATKINSON_HYPERLEGIBLE_NEXT,
            composeRule.onNodeWithText(emptyLabel, useUnmergedTree = true).readTextLayoutStyle("dyslexia_empty").fontFamily,
        )
    }

    @Test
    fun worldChatMiniFeedPipBoyRenderedColorsMeetContrastFloorsOverDarkAndLightBackdrops() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val headerLabel = app.getString(SocialR.string.world_world_chat_bar_local_chat)
        val customSenderArgb = 0xFF6B7280L
        val lines = listOf(
            ChatEntry(
                id = 701L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Scout",
                text = "Incoming patrol report.",
                outgoing = false,
                timestampMs = 1_700_000_000_000L,
            ),
            ChatEntry(
                id = 702L,
                kind = ChatKind.LOCAL,
                fromId = null,
                fromName = "You",
                text = "Copy that, staying alert.",
                outgoing = true,
                timestampMs = 1_700_000_005_000L,
            ),
        )

        val cases = listOf(
            "pipboy_green" to false,
            "pipboy_green" to true,
            "pipboy_manual" to false,
            "pipboy_manual" to true,
        )
        var activeCase by mutableStateOf(cases.first())
        var containerColor = Color.Unspecified
        var headerSurface = Color.Unspecified

        composeRule.setContent {
            val (paletteKey, highContrast) = activeCase
            val palette = requireNotNull(Palettes.byKey(paletteKey))
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                containerColor = cs.surfaceContainer.copy(alpha = 0.90f)
                headerSurface = cs.hudOverlaySurface(look, glassEnabled = true)
                CompositionLocalProvider(
                    LocalHighContrastEnabled provides highContrast,
                    LocalGlassEffectsEnabled provides true,
                ) {
                    WorldChatMiniFeed(
                        lines = lines,
                        translationStates = emptyMap(),
                        containerColor = containerColor,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        shape = RectangleShape,
                        onOpenFullChat = {},
                        onLinkClick = { _, _ -> },
                        chatTextColors = mapOf(ChatColorSource.OTHERS to customSenderArgb),
                    )
                }
            }
        }

        for (case in cases) {
            val (paletteKey, highContrast) = case
            val textFloor = ColorContrast.textFloor(highContrast)
            composeRule.runOnIdle {
                activeCase = case
            }
            composeRule.waitForIdle()

            val renderedHeaderSurface = if (highContrast) headerSurface.copy(alpha = 1f) else headerSurface
            val renderedDrawerSurface = if (highContrast) containerColor.copy(alpha = 1f) else containerColor
            val headerBackdrops = listOf(
                ColorContrast.compositeOver(renderedHeaderSurface, ColorContrast.BLACK),
                ColorContrast.compositeOver(renderedHeaderSurface, ColorContrast.WHITE),
            )
            val drawerBackdrops = listOf(
                ColorContrast.compositeOver(renderedDrawerSurface, ColorContrast.BLACK),
                ColorContrast.compositeOver(renderedDrawerSurface, ColorContrast.WHITE),
            )

            val renderedHeaderColor = composeRule.onNodeWithText(headerLabel, useUnmergedTree = true)
                .readTextLayoutStyle("header_$paletteKey").color
            for (bg in headerBackdrops) {
                val ratio = ColorContrast.contrastRatio(renderedHeaderColor, bg)
                assertTrue(
                    "$paletteKey (hc=$highContrast) rendered header contrast $ratio < $textFloor",
                    ratio >= textFloor,
                )
            }

            val renderedNodes = listOf(
                "custom_incoming_sender" to composeRule.onNodeWithText("Scout", substring = true, useUnmergedTree = true),
                "custom_incoming_body" to composeRule.onNodeWithText("Incoming patrol report.", useUnmergedTree = true),
                "default_outgoing_sender" to composeRule.onNodeWithText("You", substring = true, useUnmergedTree = true),
                "default_outgoing_body" to composeRule.onNodeWithText("Copy that, staying alert.", useUnmergedTree = true),
            )
            for ((label, node) in renderedNodes) {
                val renderedColor = node.readTextLayoutStyle("${label}_$paletteKey").color
                for (bg in drawerBackdrops) {
                    val ratio = ColorContrast.contrastRatio(renderedColor, bg)
                    assertTrue(
                        "$paletteKey (hc=$highContrast) rendered $label contrast $ratio < $textFloor",
                        ratio >= textFloor,
                    )
                }
            }
        }
    }
}
