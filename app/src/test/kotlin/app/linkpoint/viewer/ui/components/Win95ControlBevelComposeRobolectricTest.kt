package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.icons.filled.Explore
import app.linkpoint.viewer.ui.AddCustomGridDialog
import app.linkpoint.viewer.ui.DesktopChromeState
import app.linkpoint.viewer.ui.DesktopMenuButtonsRow
import app.linkpoint.viewer.ui.LiveDesignPreviewCard
import app.linkpoint.viewer.ui.LoginCardShell
import app.linkpoint.viewer.ui.MoreHubTile
import app.linkpoint.viewer.ui.MoreHubTileModel
import app.linkpoint.viewer.ui.MoreProfileCard
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.ShellChromeState
import app.linkpoint.viewer.ui.Win95ClassicShell
import app.linkpoint.viewer.ui.WorldChatBar
import app.linkpoint.viewer.ui.defaultDesktopFloaters
import app.linkpoint.viewer.ui.resolveMoreHubChromeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral unit and Robolectric Compose tests verifying Retro OS (`NavChrome.WIN95_CLASSIC`)
 * bevel tokens, polarity, pressed inversion, 28dp close button sizing, and non-Win95 theme
 * preservation across [ThemedTextField], [ThemedChip], [SkinRadioIndicator],
 * [ToolPanelCloseButton], and [WorldChatBar].
 */
@RunWith(RobolectricTestRunner::class)
class Win95ControlBevelComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun retroControlBevelTokensEnableOnlyForWin95ClassicWithCanonicalSpec() {
        val palette = Palettes.byKey("win95_classic")
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val tokens = look.retroControlBevel
            when (pack.navChrome) {
                NavChrome.WIN95_CLASSIC -> {
                    assertTrue("WIN95_CLASSIC must enable retroControlBevel", tokens.enabled)
                    assertEquals("WIN95_CLASSIC bevel thickness must be 2dp", 2.dp, tokens.thickness)
                    assertEquals("WIN95_CLASSIC compact bevel thickness must be 1dp", 1.dp, tokens.compactThickness)
                    assertTrue("WIN95_CLASSIC must use double bevel", tokens.doubleBevel)
                    assertTrue("WIN95_CLASSIC raised polarity must be true", tokens.raisedPolarity)
                    assertFalse("WIN95_CLASSIC sunken polarity must be false", tokens.sunkenPolarity)
                    assertEquals("WIN95_CLASSIC close button must be 28dp", 28.dp, tokens.closeButtonSize)
                    assertEquals("WIN95_CLASSIC close corner radius must be 0dp", 0.dp, tokens.closeButtonCornerRadius)
                    assertEquals("WIN95_CLASSIC inputShape must have 0dp corners", RectangleShape, look.inputShape)
                    assertEquals("WIN95_CLASSIC chipShape must have 0dp corners", RectangleShape, look.chipShape)
                }

                NavChrome.WINAMP_CLASSIC -> {
                    assertTrue("WINAMP_CLASSIC must enable retroControlBevel", tokens.enabled)
                    assertEquals("WINAMP_CLASSIC bevel thickness must be 1.25dp", 1.25.dp, tokens.thickness)
                    assertEquals("WINAMP_CLASSIC compact bevel thickness must be 1.25dp", 1.25.dp, tokens.compactThickness)
                    assertFalse("WINAMP_CLASSIC must use single bevel", tokens.doubleBevel)
                    assertTrue("WINAMP_CLASSIC raised polarity must be true", tokens.raisedPolarity)
                    assertFalse("WINAMP_CLASSIC sunken polarity must be false", tokens.sunkenPolarity)
                    assertEquals("WINAMP_CLASSIC close button must be 28dp", 28.dp, tokens.closeButtonSize)
                    assertEquals("WINAMP_CLASSIC close corner radius must be 0dp", 0.dp, tokens.closeButtonCornerRadius)
                }

                else -> {
                    assertFalse("${pack.key} must not enable retroControlBevel", tokens.enabled)
                    assertEquals("${pack.key} retroControlBevel thickness must be 0dp", 0.dp, tokens.thickness)
                    assertEquals("${pack.key} retroControlBevel compactThickness must be 0dp", 0.dp, tokens.compactThickness)
                    assertFalse("${pack.key} retroControlBevel doubleBevel must be false", tokens.doubleBevel)
                }
            }
        }
    }

    @Test
    fun bevelPolarityHelpersInvertOnSelectedAndPressedStates() {
        val win95Tokens = LookResolver.retroControlBevelFor(LayoutPacks.byKey("win95"))

        // FilterChip / AssistChip bevel polarity
        assertTrue(
            "Idle unselected filter chip must be raised",
            resolveRetroChipBevelRaised(selected = false, isPressed = false, tokens = win95Tokens),
        )
        assertTrue(
            "Idle assist chip must be raised",
            resolveRetroChipBevelRaised(selected = null, isPressed = false, tokens = win95Tokens),
        )
        assertFalse(
            "Selected filter chip must invert to sunken",
            resolveRetroChipBevelRaised(selected = true, isPressed = false, tokens = win95Tokens),
        )
        assertFalse(
            "Pressed unselected filter chip must invert to sunken",
            resolveRetroChipBevelRaised(selected = false, isPressed = true, tokens = win95Tokens),
        )
        assertFalse(
            "Pressed assist chip must invert to sunken",
            resolveRetroChipBevelRaised(selected = null, isPressed = true, tokens = win95Tokens),
        )

        // Close button bevel polarity
        assertTrue(
            "Idle close button must be raised",
            resolveRetroCloseBevelRaised(isPressed = false, tokens = win95Tokens),
        )
        assertFalse(
            "Pressed close button must invert to sunken",
            resolveRetroCloseBevelRaised(isPressed = true, tokens = win95Tokens),
        )
    }

    @Test
    fun themedTextFieldBothOverloadsSuppressFlatIdleBordersInWin95WhilePreservingFocusErrorAndOtherThemes() {
        var activePackKey by mutableStateOf("win95")
        var capturedColors by mutableStateOf<TextFieldColors?>(null)
        var capturedInputShape by mutableStateOf<Any?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedColors = resolveThemedTextFieldColors(look, cs)
                capturedInputShape = look.inputShape

                Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                    ThemedTextField(
                        value = "Search query",
                        onValueChange = {},
                        label = { Text("Query") },
                        modifier = Modifier.fillMaxWidth().testTag("win95_string_field"),
                    )
                    ThemedTextField(
                        value = TextFieldValue("Bad input"),
                        onValueChange = {},
                        label = { Text("Region") },
                        errorMessage = "Region is required",
                        modifier = Modifier.fillMaxWidth().testTag("win95_tfv_error_field"),
                    )
                    ThemedTextField(
                        value = "Locked",
                        onValueChange = {},
                        enabled = false,
                        label = { Text("Disabled") },
                        modifier = Modifier.fillMaxWidth().testTag("win95_disabled_field"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val win95Colors = requireNotNull(capturedColors)
        assertEquals("WIN95_CLASSIC input shape must be RectangleShape", RectangleShape, capturedInputShape)
        assertEquals("WIN95_CLASSIC must suppress flat unfocused outline", Color.Transparent, win95Colors.unfocusedIndicatorColor)
        assertEquals("WIN95_CLASSIC must suppress flat disabled outline", Color.Transparent, win95Colors.disabledIndicatorColor)
        assertNotEquals("WIN95_CLASSIC must preserve focus border color", Color.Transparent, win95Colors.focusedIndicatorColor)
        assertNotEquals("WIN95_CLASSIC must preserve error border color", Color.Transparent, win95Colors.errorIndicatorColor)

        val _ = composeRule.onNodeWithTag("win95_string_field").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("win95_tfv_error_field").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("win95_disabled_field").assertIsDisplayed().assertIsNotEnabled()

        activePackKey = "winamp"
        composeRule.waitForIdle()
        val winampColors = requireNotNull(capturedColors)
        assertEquals("WINAMP_CLASSIC must suppress flat unfocused outline", Color.Transparent, winampColors.unfocusedIndicatorColor)
        assertEquals("WINAMP_CLASSIC must suppress flat disabled outline", Color.Transparent, winampColors.disabledIndicatorColor)
        assertNotEquals("WINAMP_CLASSIC must preserve focus border color", Color.Transparent, winampColors.focusedIndicatorColor)
        assertNotEquals("WINAMP_CLASSIC must preserve error border color", Color.Transparent, winampColors.errorIndicatorColor)

        for (nonBevelKey in listOf("liquid_glass", "frutiger_aero", "stargate")) {
            activePackKey = nonBevelKey
            composeRule.waitForIdle()
            val otherColors = requireNotNull(capturedColors)
            assertNotEquals("$nonBevelKey must retain unfocused flat outline", Color.Transparent, otherColors.unfocusedIndicatorColor)
            assertNotEquals("$nonBevelKey must retain disabled flat outline", Color.Transparent, otherColors.disabledIndicatorColor)
        }
    }

    @Test
    fun themedChipSuppressesFlatBorderInWin95PreservesTouchTargetsAndRetainsNonWin95Borders() {
        var activePackKey by mutableStateOf("win95")
        var selected by mutableStateOf(false)
        var assistClicks = 0
        var capturedFilterBorder by mutableStateOf<BorderStroke?>(null)
        var capturedAssistBorder by mutableStateOf<BorderStroke?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedFilterBorder = resolveThemedFilterChipBorder(
                    enabled = true,
                    selected = selected,
                    look = look,
                    colorScheme = cs,
                )
                capturedAssistBorder = resolveThemedAssistChipBorder(
                    enabled = true,
                    look = look,
                    colorScheme = cs,
                )

                Column(modifier = Modifier.padding(12.dp)) {
                    ThemedChip(
                        onClick = { selected = !selected },
                        label = { Text("Online") },
                        selected = selected,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("win95_filter_chip"),
                    )
                    ThemedChip(
                        onClick = { assistClicks++ },
                        label = { Text("Reset") },
                        selected = null,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("win95_assist_chip"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertNull("WIN95_CLASSIC FilterChip must omit flat BorderStroke in favor of 3D bevel", capturedFilterBorder)
        assertNull("WIN95_CLASSIC AssistChip must omit flat BorderStroke in favor of 3D bevel", capturedAssistBorder)

        val filterChip = composeRule.onNodeWithTag("win95_filter_chip")
        val _ = filterChip.assertIsDisplayed().assertIsNotSelected()
        val filterTouchHeight = with(composeRule.density) {
            filterChip.fetchSemanticsNode().touchBoundsInRoot.height.toDp()
        }
        assertTrue("Win95 FilterChip touch target height ($filterTouchHeight) must be >= 48dp", filterTouchHeight >= 48.dp)
        val _ = filterChip.performClick()
        composeRule.waitForIdle()
        val _ = filterChip.assertIsSelected()

        val assistChip = composeRule.onNodeWithTag("win95_assist_chip")
        val _ = assistChip.assertIsDisplayed()
        val assistTouchHeight = with(composeRule.density) {
            assistChip.fetchSemanticsNode().touchBoundsInRoot.height.toDp()
        }
        assertTrue("Win95 AssistChip touch target height ($assistTouchHeight) must be >= 48dp", assistTouchHeight >= 48.dp)
        assistChip.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assistChip.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals("AssistChip press/release must trigger click", 1, assistClicks)

        activePackKey = "winamp"
        composeRule.waitForIdle()
        assertNull("WINAMP_CLASSIC FilterChip must omit flat BorderStroke in favor of 3D bevel", capturedFilterBorder)
        assertNull("WINAMP_CLASSIC AssistChip must omit flat BorderStroke in favor of 3D bevel", capturedAssistBorder)

        for (nonBevelKey in listOf("liquid_glass", "frutiger_aero", "stargate")) {
            activePackKey = nonBevelKey
            composeRule.waitForIdle()
            assertNotNull("$nonBevelKey FilterChip must retain BorderStroke", capturedFilterBorder)
            assertNotNull("$nonBevelKey AssistChip must retain BorderStroke", capturedAssistBorder)
        }
    }

    @Test
    fun skinRadioIndicatorWin95InsetRendersCircularSunkenWellAcrossStates() {
        var selected by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey("win95"),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    SkinRadioIndicator(selected = selected, enabled = enabled)
                }
            }
        }

        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag("skin_radio_win95", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals("WIN95_INSET radio indicator width must be 18dp", 18.dp, bounds.width)
        assertEquals("WIN95_INSET radio indicator height must be 18dp", 18.dp, bounds.height)

        selected = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("skin_radio_win95", useUnmergedTree = true).assertIsDisplayed()

        enabled = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("skin_radio_win95", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun toolPanelCloseButtonBeveledSquareMeasures28DpInside48DpTouchTargetAndHandlesPress() {
        var closeClicks = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey("win95"),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    ToolPanelCloseButton(
                        onClose = { closeClicks++ },
                        contentDescription = "Close Panel",
                        closeStyle = PanelCloseStyle.BEVELED_SQUARE,
                        tint = MaterialTheme.colorScheme.onSurface,
                        iconSize = 13.dp,
                        closeTestTag = "win95_close_outer",
                        playInteractionSound = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val outer = composeRule.onNodeWithContentDescription("Close Panel")
        val _ = outer
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val squareNode = composeRule
            .onNodeWithTag("tool_panel_close_bevel_square", useUnmergedTree = true)
        val squareBounds = squareNode.getUnclippedBoundsInRoot()
        assertEquals("Win95 beveled close square width must be 28dp", 28.dp, squareBounds.width)
        assertEquals("Win95 beveled close square height must be 28dp", 28.dp, squareBounds.height)

        fun closeSquareBevel(): Bevel3DFrameElement {
            val bevels = squareNode
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("Win95 close square must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        val idleBevel = closeSquareBevel()
        assertEquals("Win95 close square bevel thickness must be 2dp", 2.dp, idleBevel.strokeWidth)
        assertTrue("Win95 close square must use doubleBevel", idleBevel.doubleBevel)
        assertFalse("Idle Win95 close square bevel must be raised", idleBevel.sunken)

        // Exercise pressed state inversion and release click
        outer.performTouchInput { down(center) }
        composeRule.waitForIdle()
        val pressedBevel = closeSquareBevel()
        assertEquals("Pressed Win95 close square bevel thickness must remain 2dp", 2.dp, pressedBevel.strokeWidth)
        assertTrue("Pressed Win95 close square must keep doubleBevel", pressedBevel.doubleBevel)
        assertTrue("Pressed Win95 close square bevel must invert to sunken", pressedBevel.sunken)

        outer.performTouchInput { up() }
        composeRule.waitForIdle()
        val releasedBevel = closeSquareBevel()
        assertFalse("Released Win95 close square bevel must return to raised", releasedBevel.sunken)
        assertEquals("Press and release on Win95 close button must invoke onClose", 1, closeClicks)
    }

    @Test
    fun worldChatBarAppliesSunkenInputWellOnlyInWin95Classic() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePackKey by mutableStateOf("win95")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input_well").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()

        activePackKey = "winamp"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_input_well").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()

        activePackKey = "liquid_glass"
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_chat_input_well").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
    }

    @Test
    fun inlineTranscriptSearchAppliesSunkenInputWellOnlyInWin95Classic() {
        var activePackKey by mutableStateOf("win95")
        var query by mutableStateOf("")
        val worldInput = WorldInputController()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                InlineTranscriptSearchBar(
                    visible = true,
                    query = query,
                    onQueryChange = { query = it },
                    activeMatchIndex = 0,
                    totalMatches = 0,
                    onPrevious = {},
                    onNext = {},
                    onClose = {},
                    worldInput = worldInput,
                    testTagPrefix = "local_chat",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_chat_search_input_well").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_search_input").assertIsDisplayed()

        activePackKey = "winamp"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_chat_search_input_well").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("local_chat_search_input").assertIsDisplayed()

        for (nonRetroKey in listOf("liquid_glass", "frutiger_aero", "stargate")) {
            activePackKey = nonRetroKey
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("local_chat_search_input_well").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("local_chat_search_input").assertIsDisplayed()
        }
    }

    private fun collectAncestorBevelElements(node: SemanticsNode): List<Bevel3DFrameElement> {
        val bevels = mutableListOf<Bevel3DFrameElement>()
        var current: LayoutInfo? = node.layoutInfo
        while (current != null) {
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    if (element is Bevel3DFrameElement) {
                        bevels += element
                    }
                }
            }
            current = current.parentInfo
        }
        return bevels
    }

    @Test
    fun bevelThicknessForAndThemedChromeSurfaceDecorationRespectRetroControlBevelTokens() {
        val palette = Palettes.byKey("winamp_classic")
        val winampPack = LayoutPacks.WINAMP
        val win95Pack = LayoutPacks.WIN95
        val skeuoPack = LayoutPacks.SKEUOMORPH

        val winampScheme = buildLinkpointColorScheme(palette, winampPack)
        val winampLook = LookResolver.resolve(winampPack, winampScheme, buildLinkpointExtraColors(palette, winampPack))
        assertEquals("WINAMP_CLASSIC bevelThicknessFor must resolve 1.25dp", 1.25.dp, bevelThicknessFor(winampLook, winampPack))

        val win95Scheme = buildLinkpointColorScheme(palette, win95Pack)
        val win95Look = LookResolver.resolve(win95Pack, win95Scheme, buildLinkpointExtraColors(palette, win95Pack))
        assertEquals("WIN95_CLASSIC bevelThicknessFor must resolve 2dp", 2.dp, bevelThicknessFor(win95Look, win95Pack))

        val skeuoScheme = buildLinkpointColorScheme(palette, skeuoPack)
        val skeuoLook = LookResolver.resolve(skeuoPack, skeuoScheme, buildLinkpointExtraColors(palette, skeuoPack))
        assertEquals("SKEUOMORPH bevelThicknessFor must resolve 1.5dp", 1.5.dp, bevelThicknessFor(skeuoLook, skeuoPack))

        val winampChromeElements = mutableListOf<Bevel3DFrameElement>()
        Modifier.themedChromeSurfaceDecoration(
            pack = winampPack,
            accentColor = winampScheme.primary,
            colorScheme = winampScheme,
        ).foldIn(Unit) { _, element ->
            if (element is Bevel3DFrameElement) winampChromeElements += element
        }
        val winampChromeBevel = winampChromeElements.single()
        assertFalse("WINAMP_CLASSIC chrome must be raised", winampChromeBevel.sunken)
        assertFalse("WINAMP_CLASSIC chrome must be single bevel", winampChromeBevel.doubleBevel)
        assertEquals("WINAMP_CLASSIC chrome thickness must be 1.25dp", 1.25.dp, winampChromeBevel.strokeWidth)

        val win95ChromeElements = mutableListOf<Bevel3DFrameElement>()
        Modifier.themedChromeSurfaceDecoration(
            pack = win95Pack,
            accentColor = win95Scheme.primary,
            colorScheme = win95Scheme,
        ).foldIn(Unit) { _, element ->
            if (element is Bevel3DFrameElement) win95ChromeElements += element
        }
        val win95ChromeBevel = win95ChromeElements.single()
        assertFalse("WIN95_CLASSIC chrome must be raised", win95ChromeBevel.sunken)
        assertTrue("WIN95_CLASSIC chrome must be double bevel", win95ChromeBevel.doubleBevel)
        assertEquals("WIN95_CLASSIC chrome thickness must be 2dp", 2.dp, win95ChromeBevel.strokeWidth)
    }

    @Test
    fun themedButtonAppliesCanonicalSingleBevelForWinampAndDoubleBevelForWin95() {
        var activePackKey by mutableStateOf("winamp")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                ThemedButton(
                    onClick = {},
                    playInteractionSound = false,
                    modifier = Modifier.testTag("retro_bevel_button"),
                ) {
                    Text("Action")
                }
            }
        }

        composeRule.waitForIdle()
        val winampBevels = collectAncestorBevelElements(
            composeRule.onNodeWithTag("retro_bevel_button", useUnmergedTree = true).fetchSemanticsNode(),
        )
        assertEquals("WINAMP_CLASSIC ThemedButton must apply exactly one bevel", 1, winampBevels.size)
        assertEquals("WINAMP_CLASSIC ThemedButton strokeWidth must be 1.25dp", 1.25.dp, winampBevels.single().strokeWidth)
        assertFalse("WINAMP_CLASSIC ThemedButton must be single bevel", winampBevels.single().doubleBevel)

        activePackKey = "win95"
        composeRule.waitForIdle()
        val win95Bevels = collectAncestorBevelElements(
            composeRule.onNodeWithTag("retro_bevel_button", useUnmergedTree = true).fetchSemanticsNode(),
        )
        assertEquals("WIN95_CLASSIC ThemedButton must apply exactly one bevel", 1, win95Bevels.size)
        assertEquals("WIN95_CLASSIC ThemedButton strokeWidth must be 2dp", 2.dp, win95Bevels.single().strokeWidth)
        assertTrue("WIN95_CLASSIC ThemedButton must be double bevel", win95Bevels.single().doubleBevel)

        for (nonBevelKey in listOf("liquid_glass", "frutiger_aero", "mac_aqua", "skeuomorph")) {
            activePackKey = nonBevelKey
            composeRule.waitForIdle()
            val otherBevels = collectAncestorBevelElements(
                composeRule.onNodeWithTag("retro_bevel_button", useUnmergedTree = true).fetchSemanticsNode(),
            )
            assertTrue("$nonBevelKey ThemedButton must not install Bevel3DFrameElement", otherBevels.isEmpty())
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopMenuButtonsRowDropdownRendersSingleBevelFramePerContainer() {
        var activePackKey by mutableStateOf("winamp")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                Box(modifier = Modifier.size(width = 800.dp, height = 400.dp)) {
                    DesktopMenuButtonsRow(
                        desktopChrome = DesktopChromeState(
                            enabled = true,
                            floaters = defaultDesktopFloaters(),
                        ),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()

        val winampMenuItemNode = composeRule.onAllNodes(hasAnyAncestor(isPopup()), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("desktop_menu_item_") == true }
        val winampPopupBevels = collectAncestorBevelElements(winampMenuItemNode)
        assertEquals(
            "WINAMP_CLASSIC DesktopMenuButtonsRow dropdown must render exactly one Bevel3DFrameElement",
            1,
            winampPopupBevels.size,
        )
        assertEquals(1.25.dp, winampPopupBevels.single().strokeWidth)
        assertFalse(winampPopupBevels.single().doubleBevel)

        // Close and reopen under Win95 Classic
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        activePackKey = "win95"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()

        val win95MenuItemNode = composeRule.onAllNodes(hasAnyAncestor(isPopup()), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("desktop_menu_item_") == true }
        val win95PopupBevels = collectAncestorBevelElements(win95MenuItemNode)
        assertEquals(
            "WIN95_CLASSIC DesktopMenuButtonsRow dropdown must render exactly one Bevel3DFrameElement",
            1,
            win95PopupBevels.size,
        )
        assertEquals(2.dp, win95PopupBevels.single().strokeWidth)
        assertTrue(win95PopupBevels.single().doubleBevel)
    }

    @Test
    fun win95MenuBarStripDropdownRendersSingleCanonicalBevelFrame() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePackKey by mutableStateOf("win95")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val state = ShellChromeState(
                    title = "Local Chat",
                    subtitle = "Welcome Island",
                    balance = "L$1,000",
                    isWide = false,
                    isCompactHeight = false,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.CHAT,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                Win95ClassicShell(state = state) {
                    Text("Win95 body")
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_menu_file_dropdown").assertExists()

        val win95MenuItemNode = composeRule.onAllNodes(hasAnyAncestor(isPopup()), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first { it.config.getOrNull(SemanticsProperties.TestTag) == "win95_menu_item_balance" }
        val win95PopupBevels = collectAncestorBevelElements(win95MenuItemNode)
        assertEquals(
            "WIN95_CLASSIC Win95MenuBarStrip dropdown must render exactly one Bevel3DFrameElement",
            1,
            win95PopupBevels.size,
        )
        assertEquals(2.dp, win95PopupBevels.single().strokeWidth)
        assertTrue(win95PopupBevels.single().doubleBevel)
        assertFalse(win95PopupBevels.single().sunken)

        // Switching to a non-sharp-bevel layout pack leaves no hardcoded Win95 bevel on the popup.
        activePackKey = "liquid_glass"
        composeRule.waitForIdle()
        val nonBevelMenuItemNode = composeRule.onAllNodes(hasAnyAncestor(isPopup()), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .first { it.config.getOrNull(SemanticsProperties.TestTag) == "win95_menu_item_balance" }
        val nonBevelPopupBevels = collectAncestorBevelElements(nonBevelMenuItemNode)
        assertTrue(
            "Non-sharp-bevel Win95MenuBarStrip dropdown must not install Bevel3DFrameElement",
            nonBevelPopupBevels.isEmpty(),
        )
    }

    @Test
    fun worldChatBarRendersSingleCanonicalBevelFrameForWinampAndWin95() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePackKey by mutableStateOf("winamp")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        composeRule.waitForIdle()
        val winampBarBevels = collectAncestorBevelElements(
            composeRule.onNodeWithTag("world_chat_input_well", useUnmergedTree = true).fetchSemanticsNode(),
        ).filter { !it.sunken }
        assertEquals("WINAMP_CLASSIC WorldChatBar container must render exactly one raised Bevel3DFrameElement", 1, winampBarBevels.size)
        assertEquals(1.25.dp, winampBarBevels.single().strokeWidth)
        assertFalse(winampBarBevels.single().doubleBevel)

        activePackKey = "win95"
        composeRule.waitForIdle()
        val win95BarBevels = collectAncestorBevelElements(
            composeRule.onNodeWithTag("world_chat_input_well", useUnmergedTree = true).fetchSemanticsNode(),
        ).filter { !it.sunken }
        assertEquals("WIN95_CLASSIC WorldChatBar container must render exactly one raised Bevel3DFrameElement", 1, win95BarBevels.size)
        assertEquals(2.dp, win95BarBevels.single().strokeWidth)
        assertTrue(win95BarBevels.single().doubleBevel)
    }

    @Test
    fun loginFormCardRendersSingleCanonicalBevelFrameForWinampAndWin95() {
        var activePackKey by mutableStateOf("winamp")
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val layout = LocalLinkpointLayout.current
                val look = LocalLinkpointLook.current
                LoginCardShell(
                    layout = layout,
                    look = look,
                    glassEnabled = false,
                    modifier = Modifier.testTag("login_form_card"),
                ) {
                    Text("Sign in", modifier = Modifier.testTag("login_form_inner_probe"))
                }
            }
        }

        composeRule.waitForIdle()
        val winampBevels = collectAncestorBevelElements(
            composeRule.onNodeWithTag("login_form_inner_probe", useUnmergedTree = true).fetchSemanticsNode(),
        )
        assertEquals("WINAMP_CLASSIC LoginFormCard must render exactly one Bevel3DFrameElement", 1, winampBevels.size)
        assertEquals(1.25.dp, winampBevels.single().strokeWidth)
        assertFalse(winampBevels.single().doubleBevel)

        activePackKey = "win95"
        composeRule.waitForIdle()
        val win95Bevels = collectAncestorBevelElements(
            composeRule.onNodeWithTag("login_form_inner_probe", useUnmergedTree = true).fetchSemanticsNode(),
        )
        assertEquals("WIN95_CLASSIC LoginFormCard must render exactly one Bevel3DFrameElement", 1, win95Bevels.size)
        assertEquals(2.dp, win95Bevels.single().strokeWidth)
        assertTrue(win95Bevels.single().doubleBevel)
    }

    @Test
    fun appearanceLivePreviewCardRendersOnlyPreviewLookBevelAndIsolatesFromActiveTheme() {
        var previewPackKey by mutableStateOf("winamp")
        composeRule.setContent {
            // Host active theme is Win95 Classic (2dp double bevel) to verify preview card stays isolated.
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                LiveDesignPreviewCard(
                    activeLayout = LayoutPacks.byKey(previewPackKey),
                    activePalette = Palettes.byKey("winamp_classic"),
                    crtEffectsEnabled = false,
                    glassEffectsEnabled = true,
                )
            }
        }

        composeRule.waitForIdle()
        val previewCardNode = composeRule.onNodeWithTag("appearance_live_preview_card", useUnmergedTree = true).fetchSemanticsNode()
        val winampInnerChild = composeRule.onAllNodesWithText("Ahern", substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .firstOrNull() ?: previewCardNode
        val winampPreviewBevels = collectAncestorBevelElements(winampInnerChild)
        assertEquals("Winamp preview card must render exactly one Bevel3DFrameElement", 1, winampPreviewBevels.size)
        assertEquals("Winamp preview card must use 1.25dp bevel", 1.25.dp, winampPreviewBevels.single().strokeWidth)
        assertFalse("Winamp preview card must use single bevel", winampPreviewBevels.single().doubleBevel)

        previewPackKey = "win95"
        composeRule.waitForIdle()
        val win95InnerChild = composeRule.onAllNodesWithText("Ahern", substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .firstOrNull()
            ?: composeRule.onNodeWithTag("appearance_live_preview_card", useUnmergedTree = true).fetchSemanticsNode()
        val win95PreviewBevels = collectAncestorBevelElements(win95InnerChild)
        assertEquals("Win95 preview card must render exactly one Bevel3DFrameElement", 1, win95PreviewBevels.size)
        assertEquals("Win95 preview card must use 2dp bevel", 2.dp, win95PreviewBevels.single().strokeWidth)
        assertTrue("Win95 preview card must use double bevel", win95PreviewBevels.single().doubleBevel)

        previewPackKey = "liquid_glass"
        composeRule.waitForIdle()
        val glassInnerChild = composeRule.onAllNodesWithText("Ahern", substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .firstOrNull()
            ?: composeRule.onNodeWithTag("appearance_live_preview_card", useUnmergedTree = true).fetchSemanticsNode()
        val glassPreviewBevels = collectAncestorBevelElements(glassInnerChild)
        assertTrue(
            "Liquid Glass preview card must not inherit active Win95 Bevel3DFrameElement",
            glassPreviewBevels.isEmpty(),
        )
    }

    @Test
    fun themedLinearProgressIndicatorRendersWin95SegmentedBevelAndExposesProgressSemantics() {
        var activePackKey by mutableStateOf("win95")
        var progressValue by mutableFloatStateOf(0.4f)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                    ThemedLinearProgressIndicator(
                        progress = { progressValue },
                        modifier = Modifier.fillMaxWidth().testTag("test_linear_determinate"),
                    )
                    ThemedLinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().testTag("test_linear_indeterminate"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodesWithTag("skin_progress_linear_win95", useUnmergedTree = true)
            .assertCountEquals(2)
        val _ = composeRule.onNodeWithTag("test_linear_determinate")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.4f, range = 0f..1f))
        val _ = composeRule.onNodeWithTag("test_linear_indeterminate")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)

        progressValue = 0.75f
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_linear_determinate")
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.75f, range = 0f..1f))

        activePackKey = "liquid_glass"
        composeRule.waitForIdle()
        val _ = composeRule.onAllNodesWithTag("skin_progress_linear_win95", useUnmergedTree = true)
            .assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("test_linear_determinate")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.75f, range = 0f..1f))
        val _ = composeRule.onNodeWithTag("test_linear_indeterminate")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
    }

    @Test
    fun retroLinearProgressBlockBoundsHelperMirrorsRtlAndClampsEdgeCases() {
        val inset = 4f
        val innerWidth = 100f
        val blockWidth = 8f
        val gap = 2f
        val pitch = blockWidth + gap
        val trackLeft = inset
        val trackRight = inset + innerWidth

        // LTR starts at left inner edge and steps rightward by pitch
        val ltr0 = resolveRetroLinearProgressBlockBounds(inset, innerWidth, 0, blockWidth, gap, isRtl = false)
        val ltr1 = resolveRetroLinearProgressBlockBounds(inset, innerWidth, 1, blockWidth, gap, isRtl = false)
        val ltr9 = resolveRetroLinearProgressBlockBounds(inset, innerWidth, 9, blockWidth, gap, isRtl = false)
        assertEquals(trackLeft, ltr0.leftPx, 1e-3f)
        assertEquals(blockWidth, ltr0.widthPx, 1e-3f)
        assertEquals(trackLeft + pitch, ltr1.leftPx, 1e-3f)
        assertEquals(blockWidth, ltr1.widthPx, 1e-3f)
        assertEquals(trackLeft + 9 * pitch, ltr9.leftPx, 1e-3f)
        assertEquals(blockWidth, ltr9.widthPx, 1e-3f)

        // RTL anchors index 0 to right inner edge and steps leftward by pitch
        val rtl0 = resolveRetroLinearProgressBlockBounds(inset, innerWidth, 0, blockWidth, gap, isRtl = true)
        val rtl1 = resolveRetroLinearProgressBlockBounds(inset, innerWidth, 1, blockWidth, gap, isRtl = true)
        val rtl9 = resolveRetroLinearProgressBlockBounds(inset, innerWidth, 9, blockWidth, gap, isRtl = true)
        assertEquals(trackRight - blockWidth, rtl0.leftPx, 1e-3f)
        assertEquals(trackRight, rtl0.leftPx + rtl0.widthPx, 1e-3f)
        assertEquals(blockWidth, rtl0.widthPx, 1e-3f)
        assertEquals(pitch, rtl0.leftPx - rtl1.leftPx, 1e-3f)
        assertEquals(blockWidth, rtl1.widthPx, 1e-3f)
        assertEquals(trackRight - 9 * pitch - blockWidth, rtl9.leftPx, 1e-3f)
        assertEquals(blockWidth, rtl9.widthPx, 1e-3f)

        // Exact horizontal mirror symmetry across all blocks
        for (i in 0 until 10) {
            val ltr = resolveRetroLinearProgressBlockBounds(inset, innerWidth, i, blockWidth, gap, isRtl = false)
            val rtl = resolveRetroLinearProgressBlockBounds(inset, innerWidth, i, blockWidth, gap, isRtl = true)
            assertEquals(ltr.widthPx, rtl.widthPx, 1e-3f)
            assertEquals(trackLeft + trackRight, ltr.leftPx + rtl.leftPx + rtl.widthPx, 1e-3f)
        }

        // Narrow track (innerWidth < blockWidth) clamps single block inside [inset, inset + innerWidth]
        val narrowInnerWidth = 5f
        val narrowLtr = resolveRetroLinearProgressBlockBounds(inset, narrowInnerWidth, 0, blockWidth, gap, isRtl = false)
        val narrowRtl = resolveRetroLinearProgressBlockBounds(inset, narrowInnerWidth, 0, blockWidth, gap, isRtl = true)
        assertEquals(inset, narrowLtr.leftPx, 1e-3f)
        assertEquals(narrowInnerWidth, narrowLtr.widthPx, 1e-3f)
        assertEquals(inset, narrowRtl.leftPx, 1e-3f)
        assertEquals(narrowInnerWidth, narrowRtl.widthPx, 1e-3f)

        // Partially clipped second block in RTL stays inside [inset, inset + innerWidth]
        val partialRtl = resolveRetroLinearProgressBlockBounds(inset, 14f, 1, blockWidth, gap, isRtl = true)
        assertEquals(inset, partialRtl.leftPx, 1e-3f)
        assertEquals(4f, partialRtl.widthPx, 1e-3f)

        // Out-of-range block index produces zero width in both LTR and RTL
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, innerWidth, 10, blockWidth, gap, isRtl = false).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, innerWidth, 10, blockWidth, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, innerWidth, 25, blockWidth, gap, isRtl = true).widthPx, 1e-3f)

        // Negative and non-finite inputs produce zero width (negative inset/gap clamped safely)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, innerWidth, -1, blockWidth, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, 0f, 0, blockWidth, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, -10f, 0, blockWidth, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, innerWidth, 0, 0f, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, innerWidth, 0, -4f, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(Float.NaN, innerWidth, 0, blockWidth, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, Float.NaN, 0, blockWidth, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, innerWidth, 0, Float.POSITIVE_INFINITY, gap, isRtl = true).widthPx, 1e-3f)
        assertEquals(0f, resolveRetroLinearProgressBlockBounds(inset, innerWidth, 0, blockWidth, Float.NEGATIVE_INFINITY, isRtl = true).widthPx, 1e-3f)

        // Negative inset and gap clamp to 0f without producing negative coordinates
        val negInsetGapRtl = resolveRetroLinearProgressBlockBounds(-4f, 40f, 0, blockWidth, -2f, isRtl = true)
        assertEquals(32f, negInsetGapRtl.leftPx, 1e-3f)
        assertEquals(blockWidth, negInsetGapRtl.widthPx, 1e-3f)
    }

    @Test
    fun themedLinearProgressIndicatorRendersCleanlyInRtlForWin95AndWinampThemes() {
        var activePackKey by mutableStateOf("win95")
        var activePaletteKey by mutableStateOf("win95_classic")
        var progressValue by mutableFloatStateOf(0.35f)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = LayoutPacks.byKey(activePackKey),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        ThemedLinearProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier.fillMaxWidth().testTag("rtl_linear_determinate"),
                        )
                        ThemedLinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().testTag("rtl_linear_indeterminate"),
                        )
                        ThemedLinearProgressIndicator(
                            progress = { progressValue },
                            modifier = Modifier.width(12.dp).testTag("rtl_linear_narrow"),
                        )
                    }
                }
            }
        }

        for ((packKey, paletteKey, updatedProgress) in listOf(
            Triple("win95", "win95_classic", 0.7f),
            Triple("winamp", "winamp_classic", 0.5f),
        )) {
            activePackKey = packKey
            activePaletteKey = paletteKey
            progressValue = 0.35f
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodesWithTag("skin_progress_linear_win95", useUnmergedTree = true)
                .assertCountEquals(3)
            val _ = composeRule.onNodeWithTag("rtl_linear_determinate")
                .assertIsDisplayed()
                .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.35f, range = 0f..1f))
            val _ = composeRule.onNodeWithTag("rtl_linear_indeterminate")
                .assertIsDisplayed()
                .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
            val _ = composeRule.onNodeWithTag("rtl_linear_narrow")
                .assertIsDisplayed()
                .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.35f, range = 0f..1f))

            progressValue = updatedProgress
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("rtl_linear_determinate")
                .assertRangeInfoEquals(ProgressBarRangeInfo(current = updatedProgress, range = 0f..1f))
        }
    }

    @Test
    fun themedCircularProgressIndicatorRendersWin95CircularBevelAndExposesProgressSemantics() {
        var activePackKey by mutableStateOf("win95")
        var progressValue by mutableFloatStateOf(0.5f)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    ThemedCircularProgressIndicator(
                        modifier = Modifier.testTag("test_circular_indeterminate"),
                    )
                    ThemedCircularProgressIndicator(
                        progress = { progressValue },
                        modifier = Modifier.testTag("test_circular_determinate"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodesWithTag("skin_progress_circular_win95", useUnmergedTree = true)
            .assertCountEquals(2)
        val _ = composeRule.onNodeWithTag("test_circular_indeterminate")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
        val _ = composeRule.onNodeWithTag("test_circular_determinate")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.5f, range = 0f..1f))

        activePackKey = "liquid_glass"
        composeRule.waitForIdle()
        val _ = composeRule.onAllNodesWithTag("skin_progress_circular_win95", useUnmergedTree = true)
            .assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("test_circular_indeterminate")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)
        val _ = composeRule.onNodeWithTag("test_circular_determinate")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.5f, range = 0f..1f))
    }

    @Test
    fun addCustomGridDialogRendersWin95BevelSwitchesWithSwitchRoleAndTouchTargets() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey("win95"),
            ) {
                AddCustomGridDialog(
                    onDismiss = {},
                    onAddGrid = { _, _ -> },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodesWithTag("skin_switch_win95", useUnmergedTree = true)
            .assertCountEquals(2)

        val cleartextSwitch = composeRule.onNodeWithTag("custom_grid_allow_cleartext_switch")
        val _ = cleartextSwitch
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsOff()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .performClick()
        composeRule.waitForIdle()
        val _ = cleartextSwitch.assertIsOn()

        val insecureTlsSwitch = composeRule.onNodeWithTag("custom_grid_allow_insecure_tls_switch")
        val _ = insecureTlsSwitch
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsOff()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .performClick()
        composeRule.waitForIdle()
        val _ = insecureTlsSwitch.assertIsOn()
    }

    private fun Modifier.collectBevelElements(): List<Bevel3DFrameElement> = foldIn(mutableListOf()) { acc, element ->
        if (element is Bevel3DFrameElement) {
            acc += element
        }
        acc
    }

    private fun collectBevelElementsOnChain(
        startLayoutInfo: LayoutInfo?,
        stopAt: LayoutInfo? = null,
    ): List<Bevel3DFrameElement> {
        val result = mutableListOf<Bevel3DFrameElement>()
        var current: LayoutInfo? = startLayoutInfo
        while (current != null) {
            current.getModifierInfo().forEach { info ->
                val mod = info.modifier
                if (mod is Bevel3DFrameElement) {
                    result += mod
                }
            }
            if (stopAt != null && current == stopAt) break
            current = current.parentInfo
        }
        return result
    }

    private fun collectBevelElementsOnChain(
        innerNode: SemanticsNode,
        stopAt: LayoutInfo? = null,
    ): List<Bevel3DFrameElement> = collectBevelElementsOnChain(
        startLayoutInfo = innerNode.layoutInfo,
        stopAt = stopAt,
    )

    @Test
    fun bevelThicknessForAndThemedChromeSurfaceDecorationResolveWinampSingleAndWin95DoubleBevel() {
        val winampPack = LayoutPacks.byKey("winamp")
        val winampPalette = Palettes.byKey("winamp_classic")
        val winampCs = buildLinkpointColorScheme(winampPalette, winampPack)
        val winampExtra = buildLinkpointExtraColors(winampPalette, winampPack)
        val winampLook = LookResolver.resolve(winampPack, winampCs, winampExtra)

        assertEquals(
            "WINAMP_CLASSIC bevelThicknessFor must resolve 1.25.dp from retroControlBevel",
            1.25.dp,
            bevelThicknessFor(winampLook, winampPack),
        )
        val winampChromeBevels = Modifier.themedChromeSurfaceDecoration(
            pack = winampPack,
            accentColor = winampCs.primary,
            colorScheme = winampCs,
        ).collectBevelElements()
        assertEquals("WINAMP_CLASSIC chrome surface must attach exactly one Bevel3DFrameElement", 1, winampChromeBevels.size)
        assertEquals("WINAMP_CLASSIC chrome surface bevel thickness must be 1.25.dp", 1.25.dp, winampChromeBevels.single().strokeWidth)
        assertFalse("WINAMP_CLASSIC chrome surface must use single bevel", winampChromeBevels.single().doubleBevel)
        assertFalse("WINAMP_CLASSIC chrome surface must be raised (sunken = false)", winampChromeBevels.single().sunken)

        val win95Pack = LayoutPacks.byKey("win95")
        val win95Palette = Palettes.byKey("win95_classic")
        val win95Cs = buildLinkpointColorScheme(win95Palette, win95Pack)
        val win95Extra = buildLinkpointExtraColors(win95Palette, win95Pack)
        val win95Look = LookResolver.resolve(win95Pack, win95Cs, win95Extra)

        assertEquals(
            "WIN95_CLASSIC bevelThicknessFor must resolve 2.dp from retroControlBevel",
            2.dp,
            bevelThicknessFor(win95Look, win95Pack),
        )
        val win95ChromeBevels = Modifier.themedChromeSurfaceDecoration(
            pack = win95Pack,
            accentColor = win95Cs.primary,
            colorScheme = win95Cs,
        ).collectBevelElements()
        assertEquals("WIN95_CLASSIC chrome surface must attach exactly one Bevel3DFrameElement", 1, win95ChromeBevels.size)
        assertEquals("WIN95_CLASSIC chrome surface bevel thickness must be 2.dp", 2.dp, win95ChromeBevels.single().strokeWidth)
        assertTrue("WIN95_CLASSIC chrome surface must use double bevel", win95ChromeBevels.single().doubleBevel)
        assertFalse("WIN95_CLASSIC chrome surface must be raised (sunken = false)", win95ChromeBevels.single().sunken)
    }

    @Test
    fun themedButtonResolvesWinampSingleBevelAndWin95DoubleBevel() {
        var activePackKey by mutableStateOf("winamp")
        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                ThemedButton(
                    onClick = {},
                    modifier = Modifier.testTag("retro_bevel_button"),
                ) {
                    Text("Action")
                }
            }
        }

        composeRule.waitForIdle()
        val winampBevels = collectBevelElementsOnChain(
            innerNode = composeRule.onNodeWithTag("retro_bevel_button", useUnmergedTree = true).fetchSemanticsNode(),
        )
        assertEquals("WINAMP_CLASSIC ThemedButton must render exactly one Bevel3DFrameElement", 1, winampBevels.size)
        assertEquals("WINAMP_CLASSIC ThemedButton bevel thickness must be 1.25.dp", 1.25.dp, winampBevels.single().strokeWidth)
        assertFalse("WINAMP_CLASSIC ThemedButton must use single bevel", winampBevels.single().doubleBevel)

        activePackKey = "win95"
        composeRule.waitForIdle()
        val win95Bevels = collectBevelElementsOnChain(
            innerNode = composeRule.onNodeWithTag("retro_bevel_button", useUnmergedTree = true).fetchSemanticsNode(),
        )
        assertEquals("WIN95_CLASSIC ThemedButton must render exactly one Bevel3DFrameElement", 1, win95Bevels.size)
        assertEquals("WIN95_CLASSIC ThemedButton bevel thickness must be 2.dp", 2.dp, win95Bevels.single().strokeWidth)
        assertTrue("WIN95_CLASSIC ThemedButton must use double bevel", win95Bevels.single().doubleBevel)
    }

    @Test
    fun desktopMenuButtonsRowDropdownRendersAtMostOneBevelPerContainer() {
        var activePackKey by mutableStateOf("winamp")
        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                DesktopMenuButtonsRow(
                    desktopChrome = DesktopChromeState(),
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val winampMenuItem = composeRule.onNodeWithTag("desktop_menu_item_file_upload", useUnmergedTree = true)
            .fetchSemanticsNode()
        val winampDropdownBevels = collectBevelElementsOnChain(innerNode = winampMenuItem)
        assertEquals(
            "WINAMP_CLASSIC DesktopMenuButtonsRow dropdown must render exactly one Bevel3DFrameElement",
            1,
            winampDropdownBevels.size,
        )
        assertEquals(1.25.dp, winampDropdownBevels.single().strokeWidth)
        assertFalse(winampDropdownBevels.single().doubleBevel)

        activePackKey = "win95"
        composeRule.waitForIdle()
        val win95MenuItem = composeRule.onNodeWithTag("desktop_menu_item_file_upload", useUnmergedTree = true)
            .fetchSemanticsNode()
        val win95DropdownBevels = collectBevelElementsOnChain(innerNode = win95MenuItem)
        assertEquals(
            "WIN95_CLASSIC DesktopMenuButtonsRow dropdown must render exactly one Bevel3DFrameElement",
            1,
            win95DropdownBevels.size,
        )
        assertEquals(2.dp, win95DropdownBevels.single().strokeWidth)
        assertTrue(win95DropdownBevels.single().doubleBevel)
    }

    @Test
    fun worldChatBarRendersSingleCanonicalBevelForWinampAndWin95() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePackKey by mutableStateOf("winamp")
        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    modifier = Modifier.testTag("world_chat_bar_root"),
                )
            }
        }

        composeRule.waitForIdle()
        val winampHistoryToggle = composeRule.onNodeWithTag("world_chat_history_toggle", useUnmergedTree = true)
            .fetchSemanticsNode()
        val winampRoot = composeRule.onNodeWithTag("world_chat_bar_root", useUnmergedTree = true)
            .fetchSemanticsNode()
        val winampContainerBevels = collectBevelElementsOnChain(
            startLayoutInfo = winampHistoryToggle.layoutInfo.parentInfo,
            stopAt = winampRoot.layoutInfo,
        )
        assertEquals(
            "WINAMP_CLASSIC WorldChatBar container must render exactly one Bevel3DFrameElement",
            1,
            winampContainerBevels.size,
        )
        assertEquals(1.25.dp, winampContainerBevels.single().strokeWidth)
        assertFalse(winampContainerBevels.single().doubleBevel)

        activePackKey = "win95"
        composeRule.waitForIdle()
        val win95HistoryToggle = composeRule.onNodeWithTag("world_chat_history_toggle", useUnmergedTree = true)
            .fetchSemanticsNode()
        val win95Root = composeRule.onNodeWithTag("world_chat_bar_root", useUnmergedTree = true)
            .fetchSemanticsNode()
        val win95ContainerBevels = collectBevelElementsOnChain(
            startLayoutInfo = win95HistoryToggle.layoutInfo.parentInfo,
            stopAt = win95Root.layoutInfo,
        )
        assertEquals(
            "WIN95_CLASSIC WorldChatBar container must render exactly one Bevel3DFrameElement",
            1,
            win95ContainerBevels.size,
        )
        assertEquals(2.dp, win95ContainerBevels.single().strokeWidth)
        assertTrue(win95ContainerBevels.single().doubleBevel)
    }

    @Test
    fun loginFormCardRendersAtMostOneBevelPerContainer() {
        var activePackKey by mutableStateOf("winamp")
        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                LoginCardShell(
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    glassEnabled = LocalGlassEffectsEnabled.current,
                    modifier = Modifier.testTag("login_form_card_shell"),
                ) {
                    Text(
                        text = "Login Form Content",
                        modifier = Modifier.testTag("login_form_card_inner"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val winampBevels = collectBevelElementsOnChain(
            innerNode = composeRule.onNodeWithTag("login_form_card_inner", useUnmergedTree = true).fetchSemanticsNode(),
            stopAt = composeRule.onNodeWithTag("login_form_card_shell", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertEquals(
            "WINAMP_CLASSIC LoginFormCard must render exactly one Bevel3DFrameElement",
            1,
            winampBevels.size,
        )
        assertEquals(1.25.dp, winampBevels.single().strokeWidth)
        assertFalse(winampBevels.single().doubleBevel)

        activePackKey = "win95"
        composeRule.waitForIdle()
        val win95Bevels = collectBevelElementsOnChain(
            innerNode = composeRule.onNodeWithTag("login_form_card_inner", useUnmergedTree = true).fetchSemanticsNode(),
            stopAt = composeRule.onNodeWithTag("login_form_card_shell", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertEquals(
            "WIN95_CLASSIC LoginFormCard must render exactly one Bevel3DFrameElement",
            1,
            win95Bevels.size,
        )
        assertEquals(2.dp, win95Bevels.single().strokeWidth)
        assertTrue(win95Bevels.single().doubleBevel)
    }

    @Test
    fun appearanceLivePreviewCardRendersAtMostOneBevelOnOuterContainerAndFollowsPreviewLook() {
        var previewPackKey by mutableStateOf("winamp")
        composeRule.setContent {
            val previewPack = LayoutPacks.byKey(previewPackKey)
            val previewPalette = when (previewPackKey) {
                "winamp" -> Palettes.byKey("winamp_classic")
                "win95" -> Palettes.byKey("win95_classic")
                else -> Palettes.ALL.first { !it.light }
            }
            // Host under an active bevel theme (win95) to ensure outer preview card does not double-stack.
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.byKey("win95"),
            ) {
                LiveDesignPreviewCard(
                    activeLayout = previewPack,
                    activePalette = previewPalette,
                    crtEffectsEnabled = false,
                    glassEffectsEnabled = true,
                )
            }
        }

        composeRule.waitForIdle()
        val winampOuterNode = composeRule.onNodeWithTag("appearance_live_preview_card", useUnmergedTree = true)
            .fetchSemanticsNode()
        val winampOuterBevels = winampOuterNode.layoutInfo.getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals(
            "WINAMP_CLASSIC AppearanceLivePreviewCard outer container must render exactly one Bevel3DFrameElement",
            1,
            winampOuterBevels.size,
        )
        assertEquals(1.25.dp, winampOuterBevels.single().strokeWidth)
        assertFalse(winampOuterBevels.single().doubleBevel)

        previewPackKey = "win95"
        composeRule.waitForIdle()
        val win95OuterNode = composeRule.onNodeWithTag("appearance_live_preview_card", useUnmergedTree = true)
            .fetchSemanticsNode()
        val win95OuterBevels = win95OuterNode.layoutInfo.getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals(
            "WIN95_CLASSIC AppearanceLivePreviewCard outer container must render exactly one Bevel3DFrameElement",
            1,
            win95OuterBevels.size,
        )
        assertEquals(2.dp, win95OuterBevels.single().strokeWidth)
        assertTrue(win95OuterBevels.single().doubleBevel)

        previewPackKey = "liquid_glass"
        composeRule.waitForIdle()
        val glassOuterNode = composeRule.onNodeWithTag("appearance_live_preview_card", useUnmergedTree = true)
            .fetchSemanticsNode()
        val glassOuterBevels = glassOuterNode.layoutInfo.getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals(
            "LIQUID_GLASS AppearanceLivePreviewCard outer container must render zero Bevel3DFrameElements",
            0,
            glassOuterBevels.size,
        )
    }

    private fun countBorderModifiersOnChain(
        startLayoutInfo: LayoutInfo?,
        stopAt: LayoutInfo? = null,
    ): Int {
        var count = 0
        var current: LayoutInfo? = startLayoutInfo
        while (current != null) {
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    if (element.javaClass.name.contains("BorderModifier")) {
                        count++
                    }
                }
            }
            if (stopAt != null && current == stopAt) break
            current = current.parentInfo
        }
        return count
    }

    @Test
    fun sharpBevelSurfacePoliciesSuppressSolidCallerBordersWhilePreservingTransparentNonSolidOptOutAndOtherPacks() {
        val sharpPacks = listOf("win95" to "win95_classic", "winamp" to "winamp_classic")
        for ((packKey, paletteKey) in sharpPacks) {
            val pack = LayoutPacks.byKey(packKey)
            val palette = Palettes.byKey(paletteKey)
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val solidBorder = look.borderStroke(cs.primary)
            val neutralOutlineBorder = BorderStroke(1.dp, cs.outline)
            val gradientBorder = BorderStroke(1.5.dp, Brush.linearGradient(listOf(cs.primary, cs.secondary)))

            assertTrue(
                "$packKey must suppress neutral outline border on opaque sharp-bevel surface",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    border = neutralOutlineBorder,
                    containerColor = look.cardSurface,
                    colorScheme = cs,
                ),
            )
            assertTrue(
                "$packKey must suppress resting null border on opaque sharp-bevel surface",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    border = null,
                    containerColor = look.cardSurface,
                    colorScheme = cs,
                ),
            )
            assertFalse(
                "$packKey must preserve explicit semantic border on opaque sharp-bevel surface",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    border = solidBorder,
                    containerColor = look.cardSurface,
                    colorScheme = cs,
                ),
            )
            assertFalse(
                "$packKey must preserve caller border on Color.Transparent container",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    border = neutralOutlineBorder,
                    containerColor = Color.Transparent,
                    colorScheme = cs,
                ),
            )
            assertFalse(
                "$packKey must preserve non-solid brush border",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    border = gradientBorder,
                    containerColor = look.cardSurface,
                    colorScheme = cs,
                ),
            )
            assertFalse(
                "$packKey must preserve caller border when allowRuleBorderRouting is false",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    border = neutralOutlineBorder,
                    containerColor = look.cardSurface,
                    allowRuleBorderRouting = false,
                    colorScheme = cs,
                ),
            )
            assertFalse(
                "$packKey must preserve caller border when allowSurfaceTreatment is false",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    border = neutralOutlineBorder,
                    containerColor = look.cardSurface,
                    allowSurfaceTreatment = false,
                    colorScheme = cs,
                ),
            )
            assertFalse(
                "$packKey must preserve caller border when useDefaultBorder is false",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    useDefaultBorder = false,
                    border = neutralOutlineBorder,
                    containerColor = look.cardSurface,
                    colorScheme = cs,
                ),
            )

            for (role in ThemedSurfaceRole.entries) {
                val (styleWithOutline, policyWithOutline) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = role,
                    border = neutralOutlineBorder,
                )
                assertNull("$packKey $role resolveThemedSurfaceStyle must suppress neutral outline border", styleWithOutline.border)
                assertNull("$packKey $role resolveThemedSurfacePolicy must suppress neutral outline border", policyWithOutline.surfaceBorder)

                val (styleWithOutlineColor, policyWithOutlineColor) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = role,
                    borderColor = cs.outlineVariant,
                )
                assertNull("$packKey $role resolveThemedSurfaceStyle must suppress neutral outlineVariant borderColor", styleWithOutlineColor.border)
                assertNull("$packKey $role resolveThemedSurfacePolicy must suppress neutral outlineVariant borderColor", policyWithOutlineColor.surfaceBorder)

                val (styleWithSemanticBorder, policyWithSemanticBorder) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = role,
                    border = solidBorder,
                )
                assertNotNull("$packKey $role resolveThemedSurfaceStyle must preserve semantic border", styleWithSemanticBorder.border)
                assertNotNull("$packKey $role resolveThemedSurfacePolicy must preserve semantic border", policyWithSemanticBorder.surfaceBorder)

                val directStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = role,
                    border = neutralOutlineBorder,
                )
                assertNull("$packKey $role direct resolveThemedSurfaceStyle must suppress neutral outline border", directStyle.border)
            }

            val cardPolicyOutline = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                border = neutralOutlineBorder,
            )
            assertNull("$packKey resolveThemedCardSurfacePolicy must suppress neutral outline border", cardPolicyOutline.surfaceBorder)

            val cardPolicyOutlineColor = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                borderColor = cs.outline,
            )
            assertNull("$packKey resolveThemedCardSurfacePolicy must suppress neutral outline borderColor", cardPolicyOutlineColor.surfaceBorder)

            val cardPolicySemantic = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                borderColor = cs.primary,
            )
            assertNotNull("$packKey resolveThemedCardSurfacePolicy must preserve semantic borderColor", cardPolicySemantic.surfaceBorder)

            val directBackdropPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = SurfaceTreatment.BEVEL,
                colorScheme = cs,
                glassEnabled = true,
                resolvedContainerColor = look.cardSurface,
                defaultBorder = neutralOutlineBorder,
                callerBorder = neutralOutlineBorder,
                isSharpBevel = true,
            )
            assertNull("$packKey resolveThemedSurfaceBackdropPolicy must suppress neutral sharp-bevel border", directBackdropPolicy.surfaceBorder)

            val directSemanticBackdropPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = SurfaceTreatment.BEVEL,
                colorScheme = cs,
                glassEnabled = true,
                resolvedContainerColor = look.cardSurface,
                defaultBorder = neutralOutlineBorder,
                callerBorder = solidBorder,
                isSharpBevel = true,
            )
            assertEquals("$packKey resolveThemedSurfaceBackdropPolicy must preserve semantic sharp-bevel border", solidBorder, directSemanticBackdropPolicy.surfaceBorder)

            // Preserved cases: transparent container, non-solid brush, opt-out routing, disabled treatment.
            val (transparentStyle, transparentPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                containerColor = Color.Transparent,
                border = solidBorder,
            )
            assertEquals("$packKey transparent surface style must keep solid border", solidBorder, transparentStyle.border)
            assertEquals("$packKey transparent surface policy must keep solid border", solidBorder, transparentPolicy.surfaceBorder)

            val transparentCardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                containerColor = Color.Transparent,
                borderColor = cs.primary,
            )
            assertEquals("$packKey transparent card must keep borderColor", solidBorder, transparentCardPolicy.surfaceBorder)

            val (_, gradientPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                border = gradientBorder,
            )
            assertEquals("$packKey non-solid brush must be preserved", gradientBorder, gradientPolicy.surfaceBorder)

            val (_, optOutPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                border = solidBorder,
                allowRuleBorderRouting = false,
            )
            assertEquals("$packKey allowRuleBorderRouting=false must preserve solid border", solidBorder, optOutPolicy.surfaceBorder)

            val (_, noTreatmentPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                border = solidBorder,
                allowSurfaceTreatment = false,
            )
            assertEquals("$packKey allowSurfaceTreatment=false must preserve solid border", solidBorder, noTreatmentPolicy.surfaceBorder)
        }

        // Non-sharp packs must retain caller borders (and FROSTED must keep rim routing).
        for (packKey in listOf("skeuomorph", "liquid_glass", "frutiger_aero", "stargate")) {
            val pack = LayoutPacks.byKey(packKey)
            val palette = Palettes.byKey("win95_classic")
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val solidBorder = look.borderStroke(cs.primary)

            assertFalse(
                "$packKey must not suppress caller border as sharp bevel",
                shouldSuppressSharpBevelSurfaceBorder(
                    look = look,
                    border = solidBorder,
                    containerColor = look.cardSurface,
                ),
            )

            val (style, policyGlassOn) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                border = solidBorder,
            )
            assertEquals("$packKey resolveThemedSurfaceStyle must keep solid border", solidBorder, style.border)
            when (look.surfaceTreatment) {
                SurfaceTreatment.FROSTED -> {
                    assertNull("$packKey FROSTED with glass on must continue routing solid border to rim", policyGlassOn.surfaceBorder)
                    assertEquals("$packKey FROSTED rim color must match caller border", cs.primary, policyGlassOn.frostedRimBorderColor)
                    val (_, policyGlassOff) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        border = solidBorder,
                    )
                    assertEquals("$packKey FROSTED with glass off must keep surfaceBorder", solidBorder, policyGlassOff.surfaceBorder)
                }

                SurfaceTreatment.GLOSS -> {
                    assertNull("$packKey GLOSS with glass on must continue routing solid border to gloss rim", policyGlassOn.surfaceBorder)
                    assertEquals("$packKey GLOSS rim color must match caller border", cs.primary, policyGlassOn.glossRimBorderColor)
                    val (_, policyGlassOff) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        border = solidBorder,
                    )
                    assertEquals("$packKey GLOSS with glass off must keep surfaceBorder", solidBorder, policyGlassOff.surfaceBorder)
                }

                else -> {
                    assertEquals("$packKey resolveThemedSurfacePolicy must keep solid border", solidBorder, policyGlassOn.surfaceBorder)
                }
            }

            val cardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = false,
                border = solidBorder,
            )
            assertEquals("$packKey resolveThemedCardSurfacePolicy must keep solid border", solidBorder, cardPolicy.surfaceBorder)
        }
    }

    @Test
    fun outlinedButtonBorderPolicySuppressesSolidCallerBorderOnlyForRetroBevels() {
        for (packKey in listOf("win95", "winamp", "skeuomorph", "liquid_glass", "frutiger_aero")) {
            val pack = LayoutPacks.byKey(packKey)
            val palette = Palettes.byKey(if (packKey == "winamp") "winamp_classic" else "win95_classic")
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val stateTokens = ThemedControlStateTokens.resolve(look, cs)
            val isRetro = look.usesRetroBevelChrome()
            val solidBorder = look.borderStroke(cs.primary)
            val gradientBorder = BorderStroke(1.5.dp, Brush.linearGradient(listOf(cs.primary, cs.secondary)))

            val solidPolicy = resolveThemedOutlinedButtonBorderPolicy(
                enabled = true,
                isRetroBevel = isRetro,
                look = look,
                stateTokens = stateTokens,
                glassEnabled = true,
                callerBorder = solidBorder,
            )
            val gradientPolicy = resolveThemedOutlinedButtonBorderPolicy(
                enabled = true,
                isRetroBevel = isRetro,
                look = look,
                stateTokens = stateTokens,
                glassEnabled = true,
                callerBorder = gradientBorder,
            )

            assertEquals("$packKey non-solid outlined caller border must be preserved", gradientBorder, gradientPolicy.buttonBorder)
            when {
                isRetro -> {
                    assertNull("$packKey retro bevel outlined button must suppress solid caller border", solidPolicy.buttonBorder)
                    assertFalse("$packKey retro bevel must not route to frosted rim", solidPolicy.useFrostedRimBorder)
                }

                look.surfaceTreatment == SurfaceTreatment.FROSTED -> {
                    assertTrue("$packKey FROSTED outlined button must keep frosted rim routing", solidPolicy.useFrostedRimBorder)
                    assertNull("$packKey FROSTED outlined button must keep buttonBorder null when rim owns stroke", solidPolicy.buttonBorder)
                    assertEquals("$packKey FROSTED outlined rim color must match caller border", cs.primary, solidPolicy.frostedRimBorderColor)
                }

                else -> {
                    assertEquals("$packKey non-retro outlined button must preserve solid caller border", solidBorder, solidPolicy.buttonBorder)
                }
            }
        }
    }

    @Test
    fun resolveThemedBorderSpecAndThemedBorderSuppressFlatStrokesOnRetroBevelWithOptInOverride() {
        for (packKey in listOf("win95", "winamp", "skeuomorph", "liquid_glass", "frutiger_aero")) {
            val pack = LayoutPacks.byKey(packKey)
            val palette = Palettes.byKey(if (packKey == "winamp") "winamp_classic" else "win95_classic")
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val defaultSpec = resolveThemedBorderSpec(look = look, color = cs.primary, width = 1.5.dp)
            val optInSpec = resolveThemedBorderSpec(
                look = look,
                color = cs.primary,
                width = 1.5.dp,
                allowOnRetroBevel = true,
            )
            if (look.usesRetroBevelChrome()) {
                assertEquals("$packKey resolveThemedBorderSpec must suppress width to 0.dp by default", 0.dp, defaultSpec.width)
                assertEquals("$packKey resolveThemedBorderSpec must honor allowOnRetroBevel=true", 1.5.dp, optInSpec.width)
            } else {
                assertEquals("$packKey resolveThemedBorderSpec must keep width", 1.5.dp, defaultSpec.width)
                assertEquals("$packKey resolveThemedBorderSpec optIn must keep width", 1.5.dp, optInSpec.width)
            }
        }

        var activePackKey by mutableStateOf("win95")
        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val cs = MaterialTheme.colorScheme
                val solidStroke = BorderStroke(1.5.dp, cs.primary)
                val gradientStroke = BorderStroke(1.5.dp, Brush.linearGradient(listOf(cs.primary, cs.secondary)))
                Column {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .themedBorder(color = cs.primary, width = 1.5.dp)
                            .testTag("tb_color_default"),
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .themedBorder(color = cs.primary, width = 1.5.dp, allowOnRetroBevel = true)
                            .testTag("tb_color_opt_in"),
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .themedBorder(border = solidStroke)
                            .testTag("tb_stroke_default"),
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .themedBorder(border = solidStroke, allowOnRetroBevel = true)
                            .testTag("tb_stroke_opt_in"),
                    )
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .themedBorder(border = gradientStroke)
                            .testTag("tb_stroke_gradient"),
                    )
                }
            }
        }

        for (packKey in listOf("win95", "winamp", "skeuomorph", "liquid_glass", "frutiger_aero")) {
            activePackKey = packKey
            composeRule.waitForIdle()
            val isRetro = packKey == "win95" || packKey == "winamp"
            val expectedDefaultCount = if (isRetro) 0 else 1

            val colorDefaultNode = composeRule.onNodeWithTag("tb_color_default", useUnmergedTree = true).fetchSemanticsNode()
            val colorOptInNode = composeRule.onNodeWithTag("tb_color_opt_in", useUnmergedTree = true).fetchSemanticsNode()
            val strokeDefaultNode = composeRule.onNodeWithTag("tb_stroke_default", useUnmergedTree = true).fetchSemanticsNode()
            val strokeOptInNode = composeRule.onNodeWithTag("tb_stroke_opt_in", useUnmergedTree = true).fetchSemanticsNode()
            val strokeGradientNode = composeRule.onNodeWithTag("tb_stroke_gradient", useUnmergedTree = true).fetchSemanticsNode()

            assertEquals(
                "$packKey themedBorder(color, width) default border modifier count",
                expectedDefaultCount,
                countBorderModifiersOnChain(colorDefaultNode.layoutInfo, stopAt = colorDefaultNode.layoutInfo),
            )
            assertEquals(
                "$packKey themedBorder(color, width, allowOnRetroBevel=true) must always attach border modifier",
                1,
                countBorderModifiersOnChain(colorOptInNode.layoutInfo, stopAt = colorOptInNode.layoutInfo),
            )
            assertEquals(
                "$packKey themedBorder(BorderStroke) default border modifier count",
                expectedDefaultCount,
                countBorderModifiersOnChain(strokeDefaultNode.layoutInfo, stopAt = strokeDefaultNode.layoutInfo),
            )
            assertEquals(
                "$packKey themedBorder(BorderStroke, allowOnRetroBevel=true) must always attach border modifier",
                1,
                countBorderModifiersOnChain(strokeOptInNode.layoutInfo, stopAt = strokeOptInNode.layoutInfo),
            )
            assertEquals(
                "$packKey themedBorder(gradient BorderStroke) must always preserve non-solid brush",
                1,
                countBorderModifiersOnChain(strokeGradientNode.layoutInfo, stopAt = strokeGradientNode.layoutInfo),
            )
        }
    }

    @Test
    fun composeControlsSuppressCallerBordersOverSharpBevelsAcrossSurfacesCardsButtonsAndIconButtons() {
        var activePackKey by mutableStateOf("win95")
        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val callerBorder = look.borderStroke(cs.primary)
                Column(modifier = Modifier.testTag("caller_border_test_root")) {
                    ThemedSurface(
                        border = callerBorder,
                        modifier = Modifier.testTag("surface_border_host"),
                    ) {
                        Text("Surface Border", modifier = Modifier.testTag("surface_border_child"))
                    }
                    ThemedSurface(
                        borderColor = cs.primary,
                        modifier = Modifier.testTag("surface_border_color_host"),
                    ) {
                        Text("Surface BorderColor", modifier = Modifier.testTag("surface_border_color_child"))
                    }
                    ThemedSurface(
                        containerColor = Color.Transparent,
                        border = callerBorder,
                        modifier = Modifier.testTag("surface_transparent_host"),
                    ) {
                        Text("Transparent Surface", modifier = Modifier.testTag("surface_transparent_child"))
                    }
                    ThemedCard(
                        border = callerBorder,
                        modifier = Modifier.testTag("card_border_host"),
                    ) {
                        Text("Card Border", modifier = Modifier.testTag("card_border_child"))
                    }
                    ThemedCard(
                        borderColor = cs.primary,
                        modifier = Modifier.testTag("card_border_color_host"),
                    ) {
                        Text("Card BorderColor", modifier = Modifier.testTag("card_border_color_child"))
                    }
                    ThemedClickableSurface(
                        onClick = {},
                        border = callerBorder,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("clickable_surface_host"),
                    ) {
                        Text("Clickable Surface", modifier = Modifier.testTag("clickable_surface_child"))
                    }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.PRIMARY,
                        border = callerBorder,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("button_primary_host"),
                    ) {
                        Text("Primary", modifier = Modifier.testTag("button_primary_child"))
                    }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.TONAL,
                        border = callerBorder,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("button_tonal_host"),
                    ) {
                        Text("Tonal", modifier = Modifier.testTag("button_tonal_child"))
                    }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.OUTLINED,
                        border = callerBorder,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("button_outlined_host"),
                    ) {
                        Text("Outlined", modifier = Modifier.testTag("button_outlined_child"))
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        playInteractionSound = false,
                        modifier = Modifier
                            .themedBorder(color = cs.primary, width = 1.5.dp, shape = look.buttonShape)
                            .testTag("icon_button_host"),
                    ) {
                        Text("+", modifier = Modifier.testTag("icon_button_child"))
                    }
                }
            }
        }

        val opaqueControlTags = listOf(
            "surface_border_host" to "surface_border_child",
            "surface_border_color_host" to "surface_border_color_child",
            "card_border_host" to "card_border_child",
            "card_border_color_host" to "card_border_color_child",
            "clickable_surface_host" to "clickable_surface_child",
            "button_primary_host" to "button_primary_child",
            "button_tonal_host" to "button_tonal_child",
            "button_outlined_host" to "button_outlined_child",
            "icon_button_host" to "icon_button_child",
        )

        for (packKey in listOf("win95", "winamp", "skeuomorph", "liquid_glass", "frutiger_aero")) {
            activePackKey = packKey
            composeRule.waitForIdle()
            val isSharpRetro = packKey == "win95" || packKey == "winamp"

            for ((hostTag, childTag) in opaqueControlTags) {
                val hostNode = composeRule.onNodeWithTag(hostTag, useUnmergedTree = true).fetchSemanticsNode()
                val childNode = composeRule.onNodeWithTag(childTag, useUnmergedTree = true).fetchSemanticsNode()
                val borderCount = countBorderModifiersOnChain(
                    startLayoutInfo = childNode.layoutInfo,
                    stopAt = hostNode.layoutInfo,
                )
                val bevels = collectBevelElementsOnChain(
                    innerNode = childNode,
                    stopAt = hostNode.layoutInfo,
                )
                val bevelCount = bevels.size
                val preservesSemanticSurfaceBorder = hostTag in setOf(
                    "surface_border_host",
                    "surface_border_color_host",
                    "card_border_host",
                    "card_border_color_host",
                    "clickable_surface_host",
                )

                if (isSharpRetro) {
                    if (preservesSemanticSurfaceBorder) {
                        assertTrue("$packKey $hostTag must preserve semantic BorderModifier around inset 3D bevel", borderCount >= 1)
                        assertEquals("$packKey $hostTag must retain Bevel3DFrameElement", 1, bevelCount)
                        assertTrue("$packKey $hostTag must inset Bevel3DFrameElement inside semantic border", bevels.single().outerInset > 0.dp)
                    } else {
                        assertEquals("$packKey $hostTag must suppress flat BorderModifier over 3D bevel", 0, borderCount)
                        assertEquals("$packKey $hostTag must retain Bevel3DFrameElement", 1, bevelCount)
                    }
                } else {
                    assertEquals("$packKey $hostTag must not install sharp Bevel3DFrameElement", 0, bevelCount)
                    val routedToShaderRim = (packKey == "liquid_glass" || packKey == "frutiger_aero") && hostTag in setOf(
                        "surface_border_host",
                        "surface_border_color_host",
                        "card_border_host",
                        "card_border_color_host",
                        "clickable_surface_host",
                        "button_outlined_host",
                    )
                    if (!routedToShaderRim) {
                        assertTrue("$packKey $hostTag must retain caller BorderModifier", borderCount >= 1)
                    }
                }
            }

            // Transparent container must always preserve its caller border and never install a sharp bevel.
            val transparentHost = composeRule.onNodeWithTag("surface_transparent_host", useUnmergedTree = true).fetchSemanticsNode()
            val transparentChild = composeRule.onNodeWithTag("surface_transparent_child", useUnmergedTree = true).fetchSemanticsNode()
            val transparentBorders = countBorderModifiersOnChain(
                startLayoutInfo = transparentChild.layoutInfo,
                stopAt = transparentHost.layoutInfo,
            )
            val transparentBevels = collectBevelElementsOnChain(
                innerNode = transparentChild,
                stopAt = transparentHost.layoutInfo,
            ).size
            assertTrue("$packKey transparent ThemedSurface must retain caller BorderModifier", transparentBorders >= 1)
            assertEquals("$packKey transparent ThemedSurface must not install Bevel3DFrameElement", 0, transparentBevels)
        }
    }

    @Test
    fun retroBevelTextFieldRendersExternalLabelAndSupportingTextOutsideSunkenWellForBothOverloads() {
        var activePackKey by mutableStateOf("winamp")
        var stringVal by mutableStateOf("SomaFM Groove Salad")
        var tfvVal by mutableStateOf(TextFieldValue("Ahern"))
        var capturedColors by mutableStateOf<TextFieldColors?>(null)
        var capturedNormalLabelColor by mutableStateOf<Color?>(null)
        var capturedErrorLabelColor by mutableStateOf<Color?>(null)
        var capturedDisabledLabelColor by mutableStateOf<Color?>(null)
        var capturedDisabledErrorLabelColor by mutableStateOf<Color?>(null)

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedColors = resolveThemedTextFieldColors(look, cs)
                Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                    ThemedTextField(
                        value = stringVal,
                        onValueChange = { stringVal = it },
                        label = {
                            capturedNormalLabelColor = LocalContentColor.current
                            Text("Stream URL", modifier = Modifier.testTag("retro_str_label"))
                        },
                        supportingText = {
                            Text("Direct Shoutcast or Icecast URL", modifier = Modifier.testTag("retro_str_helper"))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("retro_str_field"),
                    )
                    ThemedTextField(
                        value = tfvVal,
                        onValueChange = { tfvVal = it },
                        label = {
                            capturedErrorLabelColor = LocalContentColor.current
                            Text("Region Name", modifier = Modifier.testTag("retro_tfv_label"))
                        },
                        errorMessage = "Region is required",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("retro_tfv_field"),
                    )
                    ThemedTextField(
                        value = "Locked preset",
                        onValueChange = {},
                        enabled = false,
                        label = {
                            capturedDisabledLabelColor = LocalContentColor.current
                            Text("Preset ID", modifier = Modifier.testTag("retro_disabled_label"))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("retro_disabled_field"),
                    )
                    ThemedTextField(
                        value = "Invalid locked preset",
                        onValueChange = {},
                        enabled = false,
                        isError = true,
                        label = {
                            capturedDisabledErrorLabelColor = LocalContentColor.current
                            Text("Locked Error", modifier = Modifier.testTag("retro_disabled_error_label"))
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("retro_disabled_error_field"),
                    )
                }
            }
        }

        fun assertRetroWellBevelWithoutOuterBorder(
            packKey: String,
            stateLabel: String,
            fieldTag: String,
            expectedDoubleBevel: Boolean,
        ) {
            val wellNode = composeRule.onNode(
                hasTestTag(RETRO_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag(fieldTag)),
                useUnmergedTree = true,
            ).fetchSemanticsNode()
            val wellBevels = wellNode.layoutInfo.getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals(
                "$packKey $stateLabel inner well must apply exactly one Bevel3DFrameElement",
                1,
                wellBevels.size,
            )
            assertTrue("$packKey $stateLabel inner well bevel must be sunken", wellBevels.single().sunken)
            assertEquals(
                "$packKey $stateLabel inner well doubleBevel",
                expectedDoubleBevel,
                wellBevels.single().doubleBevel,
            )
            val outerBorders = countBorderModifiersOnChain(
                startLayoutInfo = wellNode.layoutInfo,
                stopAt = wellNode.layoutInfo,
            )
            assertEquals(
                "$packKey $stateLabel inner well must not wrap sunkenWellBevel with flat Modifier.border",
                0,
                outerBorders,
            )
        }

        for (packKey in listOf("winamp", "win95")) {
            activePackKey = packKey
            composeRule.waitForIdle()

            val expectedColors = requireNotNull(capturedColors)
            val expectedDoubleBevel = packKey == "win95"
            val retroBevel = LookResolver.retroControlBevelFor(LayoutPacks.byKey(packKey))
            val expectedBevelInset = if (packKey == "win95") 3.dp else 1.25.dp
            val expectedHighContrastBevelInset = if (packKey == "win95") 4.dp else 2.dp
            val expectedLinearProgressInset = if (packKey == "win95") 5.dp else 3.25.dp
            val expectedHighContrastLinearProgressInset = if (packKey == "win95") 6.dp else 4.dp
            assertEquals(
                "$packKey retro text field bevel inset must clear the resolved bevel rings",
                expectedBevelInset,
                resolveRetroTextFieldBevelInset(retroBevel),
            )
            assertEquals(
                "$packKey high-contrast retro text field bevel inset must clear the expanded bevel rings",
                expectedHighContrastBevelInset,
                resolveRetroTextFieldBevelInset(retroBevel, highContrast = true),
            )
            assertEquals(
                "$packKey retro linear progress inset must clear the resolved bevel rings plus 2.dp margin",
                expectedLinearProgressInset,
                resolveRetroLinearProgressInset(retroBevel, highContrast = false),
            )
            assertEquals(
                "$packKey high-contrast retro linear progress inset must clear the expanded bevel rings plus 2.dp margin",
                expectedHighContrastLinearProgressInset,
                resolveRetroLinearProgressInset(retroBevel, highContrast = true),
            )

            // Verify String overload: external label above well, helper below well, bevel only on inner well
            val strFieldNode = composeRule.onNodeWithTag("retro_str_field").fetchSemanticsNode()
            val strOuterBevels = strFieldNode.layoutInfo.getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("$packKey outer String field must not apply Bevel3DFrameElement", 0, strOuterBevels.size)

            val strWellInteraction = composeRule.onNode(
                hasTestTag(RETRO_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("retro_str_field")),
                useUnmergedTree = true,
            )
            assertRetroWellBevelWithoutOuterBorder(
                packKey = packKey,
                stateLabel = "idle",
                fieldTag = "retro_str_field",
                expectedDoubleBevel = expectedDoubleBevel,
            )

            val strLabelBounds = composeRule.onNodeWithTag("retro_str_label", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val strWellBounds = strWellInteraction.getUnclippedBoundsInRoot()
            val strHelperBounds = composeRule.onNodeWithTag("retro_str_helper", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(
                "$packKey String label bottom (${strLabelBounds.bottom}) must be above well top (${strWellBounds.top})",
                strLabelBounds.bottom <= strWellBounds.top,
            )
            assertTrue(
                "$packKey String helper top (${strHelperBounds.top}) must be below well bottom (${strWellBounds.bottom})",
                strHelperBounds.top >= strWellBounds.bottom,
            )

            // Verify TextFieldValue overload with errorMessage: label above well, error below well, no outer border
            val tfvWellInteraction = composeRule.onNode(
                hasTestTag(RETRO_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("retro_tfv_field")),
                useUnmergedTree = true,
            )
            assertRetroWellBevelWithoutOuterBorder(
                packKey = packKey,
                stateLabel = "error",
                fieldTag = "retro_tfv_field",
                expectedDoubleBevel = expectedDoubleBevel,
            )
            assertRetroWellBevelWithoutOuterBorder(
                packKey = packKey,
                stateLabel = "disabled",
                fieldTag = "retro_disabled_field",
                expectedDoubleBevel = expectedDoubleBevel,
            )
            assertRetroWellBevelWithoutOuterBorder(
                packKey = packKey,
                stateLabel = "disabled error",
                fieldTag = "retro_disabled_error_field",
                expectedDoubleBevel = expectedDoubleBevel,
            )
            val tfvLabelBounds = composeRule.onNodeWithTag("retro_tfv_label", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val tfvWellBounds = tfvWellInteraction.getUnclippedBoundsInRoot()
            val tfvErrorBounds = composeRule.onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite) and
                    hasAnyAncestor(hasTestTag("retro_tfv_field")),
                useUnmergedTree = true,
            ).getUnclippedBoundsInRoot()
            assertTrue(
                "$packKey TFV label bottom (${tfvLabelBounds.bottom}) must be above well top (${tfvWellBounds.top})",
                tfvLabelBounds.bottom <= tfvWellBounds.top,
            )
            assertTrue(
                "$packKey TFV error top (${tfvErrorBounds.top}) must be below well bottom (${tfvWellBounds.bottom})",
                tfvErrorBounds.top >= tfvWellBounds.bottom,
            )

            // Verify color states: unfocused, error, disabled, and focused
            assertEquals("$packKey unfocused label color", expectedColors.unfocusedLabelColor, capturedNormalLabelColor)
            assertEquals("$packKey error label color", expectedColors.errorLabelColor, capturedErrorLabelColor)
            assertEquals("$packKey disabled label color", expectedColors.disabledLabelColor, capturedDisabledLabelColor)
            assertEquals(
                "$packKey disabled error label color",
                expectedColors.disabledLabelColor,
                capturedDisabledErrorLabelColor,
            )

            // Verify TalkBack semantics: merged label text + SemanticsProperties.Error + disabled state
            val strMergedTexts = strFieldNode.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            assertTrue(
                "$packKey String field merged semantics must include external label (got $strMergedTexts)",
                strMergedTexts.any { it.contains("Stream URL") },
            )
            val tfvFieldNode = composeRule.onNodeWithTag("retro_tfv_field").fetchSemanticsNode()
            val tfvMergedTexts = tfvFieldNode.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            assertTrue(
                "$packKey TFV field merged semantics must include external label (got $tfvMergedTexts)",
                tfvMergedTexts.any { it.contains("Region Name") },
            )
            assertEquals(
                "$packKey TFV field must expose SemanticsProperties.Error",
                "Region is required",
                tfvFieldNode.config.getOrNull(SemanticsProperties.Error),
            )
            val _ = composeRule.onNodeWithTag("retro_disabled_field").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("retro_disabled_error_field").assertIsNotEnabled()

            // Verify focus updates external label color to focusedLabelColor without adding an outer flat border
            composeRule.onNodeWithTag("retro_str_field").requestFocus()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("retro_str_field").assertIsFocused()
            assertEquals("$packKey focused label color", expectedColors.focusedLabelColor, capturedNormalLabelColor)
            assertRetroWellBevelWithoutOuterBorder(
                packKey = packKey,
                stateLabel = "focused",
                fieldTag = "retro_str_field",
                expectedDoubleBevel = expectedDoubleBevel,
            )
            // Focus error field to verify focused+error keeps sunken bevel without outer border and clears focus from retro_str_field
            composeRule.onNodeWithTag("retro_tfv_field").requestFocus()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("retro_tfv_field").assertIsFocused()
            assertEquals("$packKey focused error label color", expectedColors.errorLabelColor, capturedErrorLabelColor)
            assertRetroWellBevelWithoutOuterBorder(
                packKey = packKey,
                stateLabel = "focused error",
                fieldTag = "retro_tfv_field",
                expectedDoubleBevel = expectedDoubleBevel,
            )
        }

        // Verify text input works on retro-bevel field
        activePackKey = "winamp"
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("retro_str_field").performTextInput(" HQ")
        composeRule.waitForIdle()
        assertTrue("Expected text input to update String field value", stringVal.contains("HQ"))

        // Verify non-retro theme keeps standard OutlinedTextField (no retro well wrapper)
        activePackKey = "default"
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag(RETRO_TEXT_FIELD_WELL_TAG, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun resolveWin95NativeBevelUsesEnabledLookTokensAndFallsBackToWin95Pack() {
        val palette = Palettes.byKey("win95_classic")

        val win95Pack = LayoutPacks.WIN95
        val win95Look = LookResolver.resolve(
            win95Pack,
            buildLinkpointColorScheme(palette, win95Pack),
            buildLinkpointExtraColors(palette, win95Pack),
        )
        val resolvedWin95 = resolveWin95NativeBevel(win95Look)
        assertTrue("WIN95 resolved bevel must be enabled", resolvedWin95.enabled)
        assertEquals("WIN95 resolved bevel thickness must be 2dp", 2.dp, resolvedWin95.thickness)
        assertTrue("WIN95 resolved bevel must use doubleBevel", resolvedWin95.doubleBevel)

        val customTokens = RetroControlBevelTokens(
            enabled = true,
            thickness = 3.dp,
            doubleBevel = false,
            raisedPolarity = true,
            sunkenPolarity = false,
            closeButtonSize = 28.dp,
            closeButtonCornerRadius = 0.dp,
        )
        val customLook = win95Look.copy(retroControlBevel = customTokens)
        assertEquals(
            "Enabled custom retroControlBevel must be returned directly",
            customTokens,
            resolveWin95NativeBevel(customLook),
        )

        val nonRetroPack = LayoutPacks.byKey("liquid_glass")
        val nonRetroLook = LookResolver.resolve(
            nonRetroPack,
            buildLinkpointColorScheme(palette, nonRetroPack),
            buildLinkpointExtraColors(palette, nonRetroPack),
        )
        assertFalse("liquid_glass must have retroControlBevel disabled", nonRetroLook.retroControlBevel.enabled)
        val fallbackTokens = resolveWin95NativeBevel(nonRetroLook)
        assertEquals(
            "Disabled retroControlBevel must fall back to canonical LayoutPacks.WIN95 tokens",
            LookResolver.retroControlBevelFor(LayoutPacks.WIN95),
            fallbackTokens,
        )
    }

    @Test
    fun win95NativeSwitchCheckboxAndSliderConsumeRetroControlBevelTokensAcrossStates() {
        var checked by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        var sliderValue by mutableFloatStateOf(0.5f)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    SkinSwitchIndicator(checked = checked, enabled = enabled)
                    SkinCheckboxIndicator(checked = checked, enabled = enabled)
                    SkinSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        enabled = enabled,
                        modifier = Modifier.fillMaxWidth().testTag("win95_native_slider"),
                    )
                }
            }
        }

        composeRule.waitForIdle()

        // Switch unchecked + enabled: raised 2dp double bevel
        val switchUncheckedBevels = composeRule.onNodeWithTag("skin_switch_win95", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("WIN95 switch must apply exactly one Bevel3DFrameElement", 1, switchUncheckedBevels.size)
        assertFalse("Unchecked WIN95 switch bevel must be raised", switchUncheckedBevels.single().sunken)
        assertEquals("WIN95 switch bevel thickness must be 2dp", 2.dp, switchUncheckedBevels.single().strokeWidth)
        assertTrue("WIN95 switch must use doubleBevel", switchUncheckedBevels.single().doubleBevel)

        // Checkbox unchecked + enabled: 18dp sunken compact 1dp double bevel (2dp per edge -> 14dp interior for 13dp checkmark)
        val checkboxNode = composeRule.onNodeWithTag("skin_checkbox_win95", useUnmergedTree = true)
            .assertIsDisplayed()
        val checkboxBounds = checkboxNode.getUnclippedBoundsInRoot()
        assertEquals("WIN95 checkbox width must be 18dp", 18.dp, checkboxBounds.width)
        assertEquals("WIN95 checkbox height must be 18dp", 18.dp, checkboxBounds.height)
        val checkboxBevels = checkboxNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("WIN95 checkbox must apply exactly one Bevel3DFrameElement", 1, checkboxBevels.size)
        assertTrue("WIN95 checkbox bevel must be sunken", checkboxBevels.single().sunken)
        assertEquals("WIN95 checkbox compact bevel strokeWidth must be 1dp", 1.dp, checkboxBevels.single().strokeWidth)
        assertTrue("WIN95 18dp checkbox must use compact double bevel leaving 14dp interior for 13dp checkmark", checkboxBevels.single().doubleBevel)

        // Slider enabled: 12dp x 22dp thumb with raised compact 1dp double bevel
        val _ = composeRule.onNodeWithTag("win95_native_slider")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.5f, range = 0f..1f))
        val sliderThumbNode = composeRule.onNodeWithTag("skin_slider_thumb_win95", useUnmergedTree = true)
            .assertIsDisplayed()
        val sliderThumbBounds = sliderThumbNode.getUnclippedBoundsInRoot()
        assertEquals("WIN95 slider thumb width must be 12dp", 12.dp, sliderThumbBounds.width)
        assertEquals("WIN95 slider thumb height must be 22dp", 22.dp, sliderThumbBounds.height)
        val sliderThumbBevels = sliderThumbNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("WIN95 slider thumb must apply exactly one Bevel3DFrameElement", 1, sliderThumbBevels.size)
        assertFalse("Idle WIN95 slider thumb bevel must be raised", sliderThumbBevels.single().sunken)
        assertEquals("WIN95 slider thumb compact bevel strokeWidth must be 1dp", 1.dp, sliderThumbBevels.single().strokeWidth)
        assertTrue("WIN95 slider thumb must use compact double bevel", sliderThumbBevels.single().doubleBevel)

        // Checked + enabled: switch bevel inverts to sunken while keeping 2dp double bevel
        checked = true
        composeRule.waitForIdle()
        val switchCheckedBevels = composeRule.onNodeWithTag("skin_switch_win95", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Checked WIN95 switch must apply exactly one Bevel3DFrameElement", 1, switchCheckedBevels.size)
        assertTrue("Checked WIN95 switch bevel must invert to sunken", switchCheckedBevels.single().sunken)
        assertEquals("Checked WIN95 switch bevel thickness must be 2dp", 2.dp, switchCheckedBevels.single().strokeWidth)
        assertTrue("Checked WIN95 switch must use doubleBevel", switchCheckedBevels.single().doubleBevel)
        val _ = composeRule.onNodeWithTag("skin_checkbox_win95", useUnmergedTree = true).assertIsDisplayed()

        // Disabled state across switch, checkbox, and slider
        enabled = false
        composeRule.waitForIdle()
        val switchDisabledBevels = composeRule.onNodeWithTag("skin_switch_win95", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Disabled WIN95 switch bevel thickness must remain 2dp", 2.dp, switchDisabledBevels.single().strokeWidth)
        val checkboxDisabledBevels = composeRule.onNodeWithTag("skin_checkbox_win95", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Disabled WIN95 checkbox compact bevel strokeWidth must remain 1dp", 1.dp, checkboxDisabledBevels.single().strokeWidth)
        assertTrue("Disabled WIN95 checkbox must keep doubleBevel", checkboxDisabledBevels.single().doubleBevel)
        val _ = composeRule.onNodeWithTag("win95_native_slider")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun themedFilledTonalIconButtonRendersSunkenBevelWhenActiveOrPressedAcrossWin95AndWinamp() {
        var activePackKey by mutableStateOf("win95")
        var tonalActive by mutableStateOf(false)
        var pressOnlyClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    ThemedFilledTonalIconButton(
                        onClick = { tonalActive = !tonalActive },
                        active = tonalActive,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_tonal_stateful_host"),
                    ) {
                        Text("A", modifier = Modifier.testTag("retro_tonal_stateful_child"))
                    }
                    ThemedFilledTonalIconButton(
                        onClick = { pressOnlyClicks += 1 },
                        active = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_tonal_press_host"),
                    ) {
                        Text("P", modifier = Modifier.testTag("retro_tonal_press_child"))
                    }
                    ThemedFilledTonalIconButton(
                        onClick = {},
                        enabled = false,
                        active = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_tonal_disabled_host"),
                    ) {
                        Text("D", modifier = Modifier.testTag("retro_tonal_disabled_child"))
                    }
                }
            }
        }

        for (packKey in listOf("win95", "winamp")) {
            activePackKey = packKey
            tonalActive = false
            composeRule.waitForIdle()
            val expectedDoubleBevel = packKey == "win95"

            fun bevelFor(hostTag: String, childTag: String): Bevel3DFrameElement {
                val hostNode = composeRule.onNodeWithTag(hostTag, useUnmergedTree = true).fetchSemanticsNode()
                val childNode = composeRule.onNodeWithTag(childTag, useUnmergedTree = true).fetchSemanticsNode()
                val bevels = collectBevelElementsOnChain(
                    innerNode = childNode,
                    stopAt = hostNode.layoutInfo,
                )
                assertEquals("$packKey $hostTag must apply exactly one Bevel3DFrameElement", 1, bevels.size)
                return bevels.single()
            }

            // Inactive enabled button renders raised.
            val idleBevel = bevelFor("retro_tonal_stateful_host", "retro_tonal_stateful_child")
            assertFalse("$packKey inactive ThemedFilledTonalIconButton must be raised", idleBevel.sunken)
            assertEquals("$packKey ThemedFilledTonalIconButton doubleBevel", expectedDoubleBevel, idleBevel.doubleBevel)

            // Toggling active = true via click flips bevel to sunken.
            val _ = composeRule.onNodeWithTag("retro_tonal_stateful_host").performClick()
            composeRule.waitForIdle()
            assertTrue("$packKey click must toggle active state", tonalActive)
            val activeBevel = bevelFor("retro_tonal_stateful_host", "retro_tonal_stateful_child")
            assertTrue("$packKey active ThemedFilledTonalIconButton must be sunken", activeBevel.sunken)
            assertEquals("$packKey active ThemedFilledTonalIconButton doubleBevel", expectedDoubleBevel, activeBevel.doubleBevel)

            // Inactive button pressed via touch renders sunken while pressed, then returns to raised.
            val pressNode = composeRule.onNodeWithTag("retro_tonal_press_host")
            val pressIdleBevel = bevelFor("retro_tonal_press_host", "retro_tonal_press_child")
            assertFalse("$packKey inactive press button must start raised", pressIdleBevel.sunken)
            val beforePressClicks = pressOnlyClicks
            val _ = pressNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressedBevel = bevelFor("retro_tonal_press_host", "retro_tonal_press_child")
            assertTrue("$packKey pressed inactive ThemedFilledTonalIconButton must be sunken", pressedBevel.sunken)
            val _ = pressNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("$packKey press and release must invoke onClick", beforePressClicks + 1, pressOnlyClicks)
            val releasedBevel = bevelFor("retro_tonal_press_host", "retro_tonal_press_child")
            assertFalse("$packKey released inactive ThemedFilledTonalIconButton must return to raised", releasedBevel.sunken)

            // Disabled inactive button remains raised and disabled.
            val _ = composeRule.onNodeWithTag("retro_tonal_disabled_host").assertIsNotEnabled()
            val disabledBevel = bevelFor("retro_tonal_disabled_host", "retro_tonal_disabled_child")
            assertFalse("$packKey disabled inactive ThemedFilledTonalIconButton must remain raised", disabledBevel.sunken)
        }
    }

    @Test
    fun themedHudIconButtonRendersSunkenBevelWhenActiveAcrossWin95AndWinamp() {
        var activePackKey by mutableStateOf("win95")
        var hudActive by mutableStateOf(false)
        var recessedActive by mutableStateOf(false)
        var disabledClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    ThemedHudIconButton(
                        onClick = { hudActive = !hudActive },
                        active = hudActive,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_hud_stateful_host"),
                    ) {
                        Text("H", modifier = Modifier.testTag("retro_hud_stateful_child"))
                    }
                    ThemedHudIconButton(
                        onClick = { recessedActive = !recessedActive },
                        active = recessedActive,
                        recessed = true,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_hud_recessed_host"),
                    ) {
                        Text("R", modifier = Modifier.testTag("retro_hud_recessed_child"))
                    }
                    ThemedHudIconButton(
                        onClick = { disabledClicks += 1 },
                        enabled = false,
                        active = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_hud_disabled_host"),
                    ) {
                        Text("X", modifier = Modifier.testTag("retro_hud_disabled_child"))
                    }
                }
            }
        }

        for (packKey in listOf("win95", "winamp")) {
            activePackKey = packKey
            hudActive = false
            recessedActive = false
            composeRule.waitForIdle()
            val expectedDoubleBevel = packKey == "win95"

            fun bevelAndBorderCountFor(hostTag: String, childTag: String): Pair<Bevel3DFrameElement, Int> {
                val hostNode = composeRule.onNodeWithTag(hostTag, useUnmergedTree = true).fetchSemanticsNode()
                val childNode = composeRule.onNodeWithTag(childTag, useUnmergedTree = true).fetchSemanticsNode()
                val bevels = collectBevelElementsOnChain(
                    innerNode = childNode,
                    stopAt = hostNode.layoutInfo,
                )
                assertEquals("$packKey $hostTag must apply exactly one Bevel3DFrameElement", 1, bevels.size)
                val borderCount = countBorderModifiersOnChain(
                    startLayoutInfo = childNode.layoutInfo,
                    stopAt = hostNode.layoutInfo,
                )
                return bevels.single() to borderCount
            }

            // Standard HUD button: inactive is raised, active is sunken, flat border suppressed.
            val (idleBevel, idleBorders) = bevelAndBorderCountFor("retro_hud_stateful_host", "retro_hud_stateful_child")
            assertFalse("$packKey inactive ThemedHudIconButton must be raised", idleBevel.sunken)
            assertEquals("$packKey ThemedHudIconButton doubleBevel", expectedDoubleBevel, idleBevel.doubleBevel)
            assertEquals("$packKey ThemedHudIconButton must suppress flat BorderModifier", 0, idleBorders)

            val _ = composeRule.onNodeWithTag("retro_hud_stateful_host").performClick()
            composeRule.waitForIdle()
            assertTrue("$packKey HUD button click must toggle active state", hudActive)
            val (activeBevel, activeBorders) = bevelAndBorderCountFor("retro_hud_stateful_host", "retro_hud_stateful_child")
            assertTrue("$packKey active ThemedHudIconButton must be sunken", activeBevel.sunken)
            assertEquals("$packKey active ThemedHudIconButton doubleBevel", expectedDoubleBevel, activeBevel.doubleBevel)
            assertEquals("$packKey active ThemedHudIconButton must suppress flat BorderModifier", 0, activeBorders)

            // Recessed HUD button: keeps expected bevel rendering across inactive and active states.
            val (recessedIdleBevel, recessedIdleBorders) = bevelAndBorderCountFor(
                "retro_hud_recessed_host",
                "retro_hud_recessed_child",
            )
            assertFalse("$packKey inactive recessed ThemedHudIconButton must be raised", recessedIdleBevel.sunken)
            assertEquals("$packKey recessed ThemedHudIconButton must suppress flat BorderModifier", 0, recessedIdleBorders)

            val _ = composeRule.onNodeWithTag("retro_hud_recessed_host").performClick()
            composeRule.waitForIdle()
            assertTrue("$packKey recessed HUD button click must toggle active state", recessedActive)
            val (recessedActiveBevel, _) = bevelAndBorderCountFor(
                "retro_hud_recessed_host",
                "retro_hud_recessed_child",
            )
            assertTrue("$packKey active recessed ThemedHudIconButton must be sunken", recessedActiveBevel.sunken)

            // Disabled HUD button: remains raised and ignores clicks.
            val disabledNode = composeRule.onNodeWithTag("retro_hud_disabled_host")
            val _ = disabledNode.assertIsNotEnabled()
            val (disabledBevel, _) = bevelAndBorderCountFor("retro_hud_disabled_host", "retro_hud_disabled_child")
            assertFalse("$packKey disabled inactive ThemedHudIconButton must remain raised", disabledBevel.sunken)
            val _ = disabledNode.performClick()
            composeRule.waitForIdle()
            assertEquals("$packKey disabled ThemedHudIconButton must not invoke onClick", 0, disabledClicks)
        }
    }

    @Test
    fun parcelAudioBarRendersRetroBevelTokensAcrossWin95AndWinamp() {
        var activePackKey by mutableStateOf("win95")
        val audioState = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Track", station = "Station"),
        )
        val audioSettings = AudioSettings(musicOn = true, musicVolume = 0.6f)

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                ParcelAudioBarContent(
                    audioState = audioState,
                    audioSettings = audioSettings,
                    compact = false,
                    onPrimaryAction = {},
                    onToggleMusicMute = {},
                    onVolumeChange = {},
                )
            }
        }

        for (packKey in listOf("win95", "winamp")) {
            activePackKey = packKey
            composeRule.waitForIdle()
            val expectedThickness = if (packKey == "win95") 2.dp else 1.25.dp
            val expectedDoubleBevel = packKey == "win95"

            val barBevels = composeRule.onNodeWithTag("parcel_audio_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("$packKey parcel_audio_bar must apply exactly one Bevel3DFrameElement", 1, barBevels.size)
            assertEquals("$packKey parcel_audio_bar bevel thickness", expectedThickness, barBevels.single().strokeWidth)
            assertEquals("$packKey parcel_audio_bar doubleBevel", expectedDoubleBevel, barBevels.single().doubleBevel)
            assertFalse("$packKey parcel_audio_bar bevel must be raised", barBevels.single().sunken)
        }
    }

    @Test
    fun win95ClassicShellChromeResolvesCanonical2DpDoubleBevelsAndPolarityInversion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var compactHeight by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 411.dp, height = if (compactHeight) 360.dp else 800.dp)) {
                    val state = ShellChromeState(
                        title = "World",
                        subtitle = "Welcome Island",
                        balance = "L$1,000",
                        isWide = false,
                        isCompactHeight = compactHeight,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selectedDestination,
                        onSelectDestination = { selectedDestination = it },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    Win95ClassicShell(state = state) {
                        Text("Win95 Shell Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        fun bevelOnTag(tag: String): Bevel3DFrameElement {
            val bevels = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("$tag must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        // Standard layout: top bar, 18dp single-bevel titlebar icon, taskbar, Start, tabs, menu trigger
        val topBarBevel = bevelOnTag("shell_win95_top_bar")
        assertEquals(2.dp, topBarBevel.strokeWidth)
        assertTrue(topBarBevel.doubleBevel)
        assertFalse(topBarBevel.sunken)

        val titleIconBevel = bevelOnTag("shell_win95_titlebar_icon")
        assertEquals(2.dp, titleIconBevel.strokeWidth)
        assertFalse("18dp Win95 titlebar icon box must remain single-bevel", titleIconBevel.doubleBevel)
        assertFalse(titleIconBevel.sunken)

        val taskbarBevel = bevelOnTag("shell_win95_taskbar")
        assertEquals(2.dp, taskbarBevel.strokeWidth)
        assertTrue(taskbarBevel.doubleBevel)
        assertFalse(taskbarBevel.sunken)

        val startIdleBevel = bevelOnTag("win95_start_button")
        assertEquals(2.dp, startIdleBevel.strokeWidth)
        assertTrue(startIdleBevel.doubleBevel)
        assertFalse(startIdleBevel.sunken)
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsNotSelected()

        val activeTabBevel = bevelOnTag("nav_tab_world")
        assertEquals(2.dp, activeTabBevel.strokeWidth)
        assertTrue(activeTabBevel.doubleBevel)
        assertTrue("Selected taskbar tab must be sunken", activeTabBevel.sunken)

        val inactiveTabBevel = bevelOnTag("nav_tab_chat")
        assertEquals(2.dp, inactiveTabBevel.strokeWidth)
        assertTrue(inactiveTabBevel.doubleBevel)
        assertFalse("Unselected taskbar tab must be raised", inactiveTabBevel.sunken)

        // Menu trigger starts raised, inverts to sunken when expanded
        val menuCollapsedBevel = bevelOnTag("win95_menu_file")
        assertEquals(2.dp, menuCollapsedBevel.strokeWidth)
        assertTrue(menuCollapsedBevel.doubleBevel)
        assertFalse(menuCollapsedBevel.sunken)

        val _ = composeRule.onNodeWithTag("win95_menu_file").performClick()
        composeRule.waitForIdle()
        val menuExpandedBevel = bevelOnTag("win95_menu_file")
        assertEquals(2.dp, menuExpandedBevel.strokeWidth)
        assertTrue(menuExpandedBevel.doubleBevel)
        assertTrue("Expanded Win95 menu trigger must invert to sunken", menuExpandedBevel.sunken)

        // Selecting MORE sinks Start button and marks it selected
        selectedDestination = NavDestination.MORE
        composeRule.waitForIdle()
        val startSelectedBevel = bevelOnTag("win95_start_button")
        assertEquals(2.dp, startSelectedBevel.strokeWidth)
        assertTrue(startSelectedBevel.doubleBevel)
        assertTrue("Selected Start button must invert to sunken", startSelectedBevel.sunken)
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsSelected()

        // Compact-height layout: compact rail, rail tabs, compact action tray, and 18dp titlebar icon
        selectedDestination = NavDestination.WORLD
        compactHeight = true
        composeRule.waitForIdle()

        val railBevel = bevelOnTag("shell_win95_compact_rail")
        assertEquals(2.dp, railBevel.strokeWidth)
        assertTrue(railBevel.doubleBevel)
        assertFalse(railBevel.sunken)

        val railActiveTabBevel = bevelOnTag("nav_tab_world")
        assertEquals(2.dp, railActiveTabBevel.strokeWidth)
        assertTrue(railActiveTabBevel.doubleBevel)
        assertTrue("Active compact rail tab must be sunken", railActiveTabBevel.sunken)

        val railInactiveTabBevel = bevelOnTag("nav_tab_chat")
        assertEquals(2.dp, railInactiveTabBevel.strokeWidth)
        assertTrue(railInactiveTabBevel.doubleBevel)
        assertFalse("Inactive compact rail tab must be raised", railInactiveTabBevel.sunken)

        val actionTrayBevel = bevelOnTag("shell_win95_compact_action_tray")
        assertEquals(2.dp, actionTrayBevel.strokeWidth)
        assertTrue(actionTrayBevel.doubleBevel)
        assertFalse(actionTrayBevel.sunken)

        val compactTitleIconBevel = bevelOnTag("shell_win95_titlebar_icon")
        assertEquals(2.dp, compactTitleIconBevel.strokeWidth)
        assertFalse("Compact 18dp Win95 titlebar icon box must remain single-bevel", compactTitleIconBevel.doubleBevel)
    }

    private fun collectInteractiveOverlayDrawBorderFlags(
        hostNode: SemanticsNode,
    ): List<Boolean?> = hostNode.layoutInfo.getModifierInfo().mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawWithContentElement") return@mapNotNull null
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" }
            ?: return@mapNotNull null
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@mapNotNull null
        var capturedDrawBorder: Boolean? = null
        var hasVisuals = false
        lambda.javaClass.declaredFields.forEach { field ->
            field.isAccessible = true
            val value = field.get(lambda)
            when {
                value is Boolean && (field.name.contains("drawBorder") || field.type == java.lang.Boolean.TYPE) ->
                    capturedDrawBorder = value

                value?.javaClass?.simpleName == "InteractiveStateVisuals" -> hasVisuals = true
            }
        }
        if (hasVisuals) capturedDrawBorder else null
    }

    @Test
    fun interactiveBevelSurfacesSuppressBordersAndSinkOnPressAcrossWin95AndWinamp() {
        var activePackKey by mutableStateOf("win95")
        var cardClicks by mutableIntStateOf(0)
        var surfaceClicks by mutableIntStateOf(0)
        var holdActive by mutableStateOf(false)
        var holdStarts by mutableIntStateOf(0)
        var holdEnds by mutableIntStateOf(0)
        var readerLargeText by mutableStateOf(false)
        var tileClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val layout = LocalLinkpointLayout.current
                val look = LocalLinkpointLook.current
                val glassEnabled = LocalGlassEffectsEnabled.current
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = layout,
                    look = look,
                    glassEnabled = glassEnabled,
                )
                Column(modifier = Modifier.padding(12.dp)) {
                    ThemedCard(
                        onClick = { cardClicks += 1 },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_clickable_card_host"),
                    ) {
                        Text("Card", modifier = Modifier.testTag("retro_clickable_card_child"))
                    }
                    ThemedClickableSurface(
                        onClick = { surfaceClicks += 1 },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_clickable_surface_host"),
                    ) {
                        Text("Surface", modifier = Modifier.testTag("retro_clickable_surface_child"))
                    }
                    ThemedHoldActionButton(
                        active = holdActive,
                        onHoldStart = { holdStarts += 1 },
                        onHoldEnd = { holdEnds += 1 },
                        onAccessibleActivate = {},
                        contentDescription = "Hold action",
                        stateDescription = if (holdActive) "Active" else "Idle",
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_hold_button_host"),
                    ) {
                        Text("Hold", modifier = Modifier.testTag("retro_hold_button_child"))
                    }
                    ReaderTypographyToggle(
                        largeText = readerLargeText,
                        onToggle = { readerLargeText = it },
                        playInteractionSound = false,
                    )
                    MoreHubTile(
                        tile = MoreHubTileModel(
                            title = "Explore",
                            subtitle = "Destinations",
                            icon = Icons.Filled.Explore,
                            testTag = "retro_more_hub_tile_host",
                            onClick = { tileClicks += 1 },
                        ),
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        tileShape = look.tileShape,
                        tileSurfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        profileAndTileBorder = null,
                        isFrosted = false,
                    )
                }
            }
        }

        for (packKey in listOf("win95", "winamp")) {
            activePackKey = packKey
            holdActive = false
            readerLargeText = false
            composeRule.waitForIdle()
            val expectedDoubleBevel = packKey == "win95"

            fun bevelAndBorderCountFor(hostTag: String, childTag: String? = null): Pair<Bevel3DFrameElement, Int> {
                val hostNode = composeRule.onNodeWithTag(hostTag, useUnmergedTree = true).fetchSemanticsNode()
                val innerNode = if (childTag != null) {
                    composeRule.onNodeWithTag(childTag, useUnmergedTree = true).fetchSemanticsNode()
                } else {
                    hostNode
                }
                val bevels = collectBevelElementsOnChain(
                    innerNode = innerNode,
                    stopAt = hostNode.layoutInfo,
                )
                assertEquals("$packKey $hostTag must apply exactly one Bevel3DFrameElement", 1, bevels.size)
                val borderCount = countBorderModifiersOnChain(
                    startLayoutInfo = innerNode.layoutInfo,
                    stopAt = hostNode.layoutInfo,
                )
                return bevels.single() to borderCount
            }

            fun assertHoverSuppressesInteractiveBorder(hostTag: String) {
                val node = composeRule.onNodeWithTag(hostTag, useUnmergedTree = true)
                val _ = node.performMouseInput { enter(center) }
                composeRule.waitForIdle()
                val drawBorderFlags = collectInteractiveOverlayDrawBorderFlags(node.fetchSemanticsNode())
                assertEquals("$packKey $hostTag hover must attach one interactive overlay", 1, drawBorderFlags.size)
                assertEquals(
                    "$packKey $hostTag hover overlay must suppress flat border",
                    false,
                    drawBorderFlags.single(),
                )
                val _ = node.performMouseInput { exit() }
                composeRule.waitForIdle()
            }

            // 1. Clickable ThemedCard: no resting/hover/press border, sinks on press, returns to raised.
            val (cardIdleBevel, cardIdleBorders) = bevelAndBorderCountFor(
                "retro_clickable_card_host",
                "retro_clickable_card_child",
            )
            assertFalse("$packKey clickable ThemedCard must start raised", cardIdleBevel.sunken)
            assertEquals("$packKey clickable ThemedCard doubleBevel", expectedDoubleBevel, cardIdleBevel.doubleBevel)
            assertEquals("$packKey clickable ThemedCard resting BorderModifier count", 0, cardIdleBorders)
            assertHoverSuppressesInteractiveBorder("retro_clickable_card_host")
            val beforeCardClicks = cardClicks
            val cardNode = composeRule.onNodeWithTag("retro_clickable_card_host", useUnmergedTree = true)
            val _ = cardNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val (cardPressedBevel, cardPressedBorders) = bevelAndBorderCountFor(
                "retro_clickable_card_host",
                "retro_clickable_card_child",
            )
            assertTrue("$packKey pressed clickable ThemedCard must be sunken", cardPressedBevel.sunken)
            assertEquals("$packKey pressed clickable ThemedCard BorderModifier count", 0, cardPressedBorders)
            assertEquals(
                "$packKey pressed clickable ThemedCard must suppress interactive border",
                listOf(false),
                collectInteractiveOverlayDrawBorderFlags(cardNode.fetchSemanticsNode()),
            )
            val _ = cardNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("$packKey clickable ThemedCard release must invoke onClick", beforeCardClicks + 1, cardClicks)
            val (cardReleasedBevel, _) = bevelAndBorderCountFor(
                "retro_clickable_card_host",
                "retro_clickable_card_child",
            )
            assertFalse("$packKey released clickable ThemedCard must return to raised", cardReleasedBevel.sunken)

            // 2. ThemedClickableSurface: hover border suppressed, sinks on press, returns to raised.
            val (surfaceIdleBevel, surfaceIdleBorders) = bevelAndBorderCountFor(
                "retro_clickable_surface_host",
                "retro_clickable_surface_child",
            )
            assertFalse("$packKey ThemedClickableSurface must start raised", surfaceIdleBevel.sunken)
            assertEquals("$packKey ThemedClickableSurface resting BorderModifier count", 0, surfaceIdleBorders)
            assertHoverSuppressesInteractiveBorder("retro_clickable_surface_host")
            val beforeSurfaceClicks = surfaceClicks
            val surfaceNode = composeRule.onNodeWithTag("retro_clickable_surface_host", useUnmergedTree = true)
            val _ = surfaceNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val (surfacePressedBevel, _) = bevelAndBorderCountFor(
                "retro_clickable_surface_host",
                "retro_clickable_surface_child",
            )
            assertTrue("$packKey pressed ThemedClickableSurface must be sunken", surfacePressedBevel.sunken)
            val _ = surfaceNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("$packKey ThemedClickableSurface release must invoke onClick", beforeSurfaceClicks + 1, surfaceClicks)
            val (surfaceReleasedBevel, _) = bevelAndBorderCountFor(
                "retro_clickable_surface_host",
                "retro_clickable_surface_child",
            )
            assertFalse("$packKey released ThemedClickableSurface must return to raised", surfaceReleasedBevel.sunken)

            // 3. ThemedHoldActionButton: hover border suppressed, sinks on pointer hold and active state.
            val (holdIdleBevel, holdIdleBorders) = bevelAndBorderCountFor(
                "retro_hold_button_host",
                "retro_hold_button_child",
            )
            assertFalse("$packKey idle ThemedHoldActionButton must start raised", holdIdleBevel.sunken)
            assertEquals("$packKey idle ThemedHoldActionButton resting BorderModifier count", 0, holdIdleBorders)
            assertHoverSuppressesInteractiveBorder("retro_hold_button_host")
            val beforeHoldStarts = holdStarts
            val beforeHoldEnds = holdEnds
            val holdNode = composeRule.onNodeWithTag("retro_hold_button_host", useUnmergedTree = true)
            val _ = holdNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertEquals("$packKey pointer hold must invoke onHoldStart", beforeHoldStarts + 1, holdStarts)
            val (holdHeldBevel, _) = bevelAndBorderCountFor(
                "retro_hold_button_host",
                "retro_hold_button_child",
            )
            assertTrue("$packKey pointer-held ThemedHoldActionButton must be sunken", holdHeldBevel.sunken)
            assertEquals(
                "$packKey pointer-held ThemedHoldActionButton must suppress interactive border",
                listOf(false),
                collectInteractiveOverlayDrawBorderFlags(holdNode.fetchSemanticsNode()),
            )
            val _ = holdNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("$packKey pointer release must invoke onHoldEnd", beforeHoldEnds + 1, holdEnds)
            val (holdReleasedBevel, _) = bevelAndBorderCountFor(
                "retro_hold_button_host",
                "retro_hold_button_child",
            )
            assertFalse("$packKey released ThemedHoldActionButton must return to raised", holdReleasedBevel.sunken)
            holdActive = true
            composeRule.waitForIdle()
            val (holdActiveBevel, holdActiveBorders) = bevelAndBorderCountFor(
                "retro_hold_button_host",
                "retro_hold_button_child",
            )
            assertTrue("$packKey active ThemedHoldActionButton must be sunken", holdActiveBevel.sunken)
            assertEquals("$packKey active ThemedHoldActionButton BorderModifier count", 0, holdActiveBorders)

            // 4. ReaderTypographyToggle: no resting/hover/press border, sinks on press and when largeText=true.
            val (toggleIdleBevel, toggleIdleBorders) = bevelAndBorderCountFor(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
            assertFalse("$packKey inactive ReaderTypographyToggle must start raised", toggleIdleBevel.sunken)
            assertEquals("$packKey ReaderTypographyToggle doubleBevel", expectedDoubleBevel, toggleIdleBevel.doubleBevel)
            assertEquals("$packKey ReaderTypographyToggle resting BorderModifier count", 0, toggleIdleBorders)
            assertHoverSuppressesInteractiveBorder(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
            val toggleNode = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG, useUnmergedTree = true)
            val _ = toggleNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val (togglePressedBevel, togglePressedBorders) = bevelAndBorderCountFor(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
            assertTrue("$packKey pressed ReaderTypographyToggle must be sunken", togglePressedBevel.sunken)
            assertEquals("$packKey pressed ReaderTypographyToggle BorderModifier count", 0, togglePressedBorders)
            val _ = toggleNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertTrue("$packKey ReaderTypographyToggle release must toggle largeText to true", readerLargeText)
            val (toggleActiveBevel, toggleActiveBorders) = bevelAndBorderCountFor(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
            assertTrue("$packKey active ReaderTypographyToggle must remain sunken", toggleActiveBevel.sunken)
            assertEquals("$packKey active ReaderTypographyToggle BorderModifier count", 0, toggleActiveBorders)

            // 5. MoreHubTile: sinks on press and returns to raised on release.
            val (tileIdleBevel, tileIdleBorders) = bevelAndBorderCountFor("retro_more_hub_tile_host")
            assertFalse("$packKey idle MoreHubTile must start raised", tileIdleBevel.sunken)
            assertEquals("$packKey MoreHubTile doubleBevel", expectedDoubleBevel, tileIdleBevel.doubleBevel)
            assertEquals("$packKey MoreHubTile resting BorderModifier count", 0, tileIdleBorders)
            val beforeTileClicks = tileClicks
            val tileNode = composeRule.onNodeWithTag("retro_more_hub_tile_host", useUnmergedTree = true)
            val _ = tileNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val (tilePressedBevel, _) = bevelAndBorderCountFor("retro_more_hub_tile_host")
            assertTrue("$packKey pressed MoreHubTile must be sunken", tilePressedBevel.sunken)
            val _ = tileNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("$packKey MoreHubTile release must invoke onClick", beforeTileClicks + 1, tileClicks)
            val (tileReleasedBevel, _) = bevelAndBorderCountFor("retro_more_hub_tile_host")
            assertFalse("$packKey released MoreHubTile must return to raised", tileReleasedBevel.sunken)
        }
    }

    @Test
    fun nonBevelPackPreservesReaderToggleBorderAndExplicitDrawBorderOptInWorksOnWin95() {
        var packKey by mutableStateOf("m3_expressive")

        composeRule.setContent {
            val paletteKey = if (packKey == "win95") "win95_classic" else Palettes.ALL.first().key
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(packKey),
            ) {
                val explicitOptInInteraction = remember { MutableInteractionSource() }
                Column(modifier = Modifier.padding(12.dp)) {
                    ReaderTypographyToggle(
                        largeText = false,
                        onToggle = {},
                        playInteractionSound = false,
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .themedInteractiveState(
                                interactionSource = explicitOptInInteraction,
                                drawBorder = true,
                            )
                            .testTag("explicit_opt_in_draw_border_host"),
                    )
                }
            }
        }

        // M3 Expressive preserves resting border and interactive hover border on ReaderTypographyToggle.
        val m3ToggleNode = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG, useUnmergedTree = true)
        val m3Borders = countBorderModifiersOnChain(
            startLayoutInfo = m3ToggleNode.fetchSemanticsNode().layoutInfo,
            stopAt = m3ToggleNode.fetchSemanticsNode().layoutInfo,
        )
        assertTrue("M3 Expressive ReaderTypographyToggle must retain resting BorderModifier", m3Borders >= 1)
        val _ = m3ToggleNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        assertEquals(
            "M3 Expressive ReaderTypographyToggle hover must draw flat border",
            listOf(true),
            collectInteractiveOverlayDrawBorderFlags(m3ToggleNode.fetchSemanticsNode()),
        )
        val _ = m3ToggleNode.performMouseInput { exit() }
        composeRule.waitForIdle()

        // Explicit drawBorder = true opt-in still draws flat border even under WIN95.
        packKey = "win95"
        composeRule.waitForIdle()
        val optInNode = composeRule.onNodeWithTag("explicit_opt_in_draw_border_host", useUnmergedTree = true)
        val _ = optInNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        assertEquals(
            "Explicit drawBorder = true opt-in must still draw interactive border on WIN95",
            listOf(true),
            collectInteractiveOverlayDrawBorderFlags(optInNode.fetchSemanticsNode()),
        )
    }

    @Test
    fun win95ClassicShellControlsSinkOnPressAndNonDesktopStartWiresHoverAndHandPointer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var compactHeight by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 411.dp, height = if (compactHeight) 360.dp else 800.dp)) {
                    val state = ShellChromeState(
                        title = "World",
                        subtitle = "Welcome Island",
                        balance = "L$1,000",
                        isWide = false,
                        isCompactHeight = compactHeight,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selectedDestination,
                        onSelectDestination = { selectedDestination = it },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    Win95ClassicShell(state = state) {
                        Text("Win95 Shell Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        fun bevelOnTag(tag: String): Bevel3DFrameElement {
            val bevels = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("$tag must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        fun pointerHoverIconsOnTag(tag: String): List<PointerIcon> = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { info ->
                val mod = info.modifier
                if (mod.javaClass.simpleName != "PointerHoverIconModifierElement") return@mapNotNull null
                val iconField = mod.javaClass.declaredFields.firstOrNull { it.name == "icon" }
                    ?: return@mapNotNull null
                iconField.isAccessible = true
                iconField.get(mod) as? PointerIcon
            }

        // 1. Non-desktop Start button: Hand pointer icon, hover overlay with drawBorder=false, sinks on press.
        val startNode = composeRule.onNodeWithTag("win95_start_button", useUnmergedTree = true)
        assertEquals(
            "Non-desktop win95_start_button must attach PointerIcon.Hand",
            listOf(PointerIcon.Hand),
            pointerHoverIconsOnTag("win95_start_button"),
        )
        assertTrue(
            "Non-desktop win95_start_button must attach HoverableElement",
            startNode.fetchSemanticsNode().layoutInfo.getModifierInfo().any {
                it.modifier.javaClass.simpleName == "HoverableElement"
            },
        )
        val _ = startNode.performMouseInput { enter(center) }
        composeRule.waitForIdle()
        assertEquals(
            "Non-desktop win95_start_button hover overlay must suppress flat border",
            listOf(false),
            collectInteractiveOverlayDrawBorderFlags(startNode.fetchSemanticsNode()),
        )
        val _ = startNode.performMouseInput { exit() }
        composeRule.waitForIdle()

        assertFalse("Idle non-desktop win95_start_button must be raised", bevelOnTag("win95_start_button").sunken)
        val _ = startNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed non-desktop win95_start_button must sink", bevelOnTag("win95_start_button").sunken)
        val _ = startNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertFalse("Cancelled non-desktop win95_start_button must return to raised", bevelOnTag("win95_start_button").sunken)

        // 2. Bottom taskbar tab: sinks on down-press and returns to raised on cancel / sunken on select.
        val taskbarTabNode = composeRule.onNodeWithTag("nav_tab_chat", useUnmergedTree = true)
        assertFalse("Unselected bottom taskbar tab must start raised", bevelOnTag("nav_tab_chat").sunken)
        val _ = taskbarTabNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed bottom taskbar tab must sink", bevelOnTag("nav_tab_chat").sunken)
        val _ = taskbarTabNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertFalse("Released unselected bottom taskbar tab must return to raised", bevelOnTag("nav_tab_chat").sunken)

        // 3. Win95MenuBarStrip trigger: sinks on down-press and returns to raised on cancel.
        val menuTriggerNode = composeRule.onNodeWithTag("win95_menu_file", useUnmergedTree = true)
        assertFalse("Collapsed win95_menu_file must start raised", bevelOnTag("win95_menu_file").sunken)
        val _ = menuTriggerNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed win95_menu_file must sink", bevelOnTag("win95_menu_file").sunken)
        val _ = menuTriggerNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertFalse("Cancelled win95_menu_file must return to raised", bevelOnTag("win95_menu_file").sunken)

        // 4. Compact-height rail tab: sinks on down-press and returns to raised on cancel.
        compactHeight = true
        composeRule.waitForIdle()
        val railTabNode = composeRule.onNodeWithTag("nav_tab_chat", useUnmergedTree = true)
        assertFalse("Unselected compact rail tab must start raised", bevelOnTag("nav_tab_chat").sunken)
        val _ = railTabNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed compact rail tab must sink", bevelOnTag("nav_tab_chat").sunken)
        val _ = railTabNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertFalse("Cancelled compact rail tab must return to raised", bevelOnTag("nav_tab_chat").sunken)
    }

    @Test
    fun win95AndWinampHudChipsAndMoreProfileCardSinkOnPressAndDisabledChipStaysStatic() {
        var activePackKey by mutableStateOf("win95")
        var enabledChipClicks by mutableIntStateOf(0)
        var disabledChipClicks by mutableIntStateOf(0)
        var profileClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val layout = LocalLinkpointLayout.current
                val look = LocalLinkpointLook.current
                val glassEnabled = LocalGlassEffectsEnabled.current
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = layout,
                    look = look,
                    glassEnabled = glassEnabled,
                )
                Column(modifier = Modifier.padding(12.dp)) {
                    ThemedHudChip(
                        label = "Restore Floater",
                        onClick = { enabledChipClicks += 1 },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_hud_chip_enabled"),
                    )
                    ThemedHudChip(
                        label = "Disabled Chip",
                        onClick = { disabledChipClicks += 1 },
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_hud_chip_disabled"),
                    )
                    MoreProfileCard(
                        accountLabel = "Resident Tester",
                        presenceStatus = PresenceStatus.ONLINE,
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        glassEnabled = false,
                        onClick = { profileClicks += 1 },
                    )
                }
            }
        }

        for (packKey in listOf("win95", "winamp")) {
            activePackKey = packKey
            composeRule.waitForIdle()
            val expectedDoubleBevel = packKey == "win95"

            fun bevelOnTag(tag: String): Bevel3DFrameElement {
                val hostNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
                val bevels = collectBevelElementsOnChain(
                    innerNode = hostNode,
                    stopAt = hostNode.layoutInfo,
                )
                assertEquals("$packKey $tag must apply exactly one Bevel3DFrameElement", 1, bevels.size)
                return bevels.single()
            }

            // 1. Enabled ThemedHudChip sinks on press and returns to raised on release.
            val enabledIdle = bevelOnTag("retro_hud_chip_enabled")
            assertFalse("$packKey enabled ThemedHudChip must start raised", enabledIdle.sunken)
            assertEquals("$packKey enabled ThemedHudChip doubleBevel", expectedDoubleBevel, enabledIdle.doubleBevel)
            val beforeEnabledClicks = enabledChipClicks
            val enabledChipNode = composeRule.onNodeWithTag("retro_hud_chip_enabled", useUnmergedTree = true)
            val _ = enabledChipNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertTrue("$packKey pressed enabled ThemedHudChip must sink", bevelOnTag("retro_hud_chip_enabled").sunken)
            val _ = enabledChipNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("$packKey enabled ThemedHudChip release must invoke onClick", beforeEnabledClicks + 1, enabledChipClicks)
            assertFalse("$packKey released enabled ThemedHudChip must return to raised", bevelOnTag("retro_hud_chip_enabled").sunken)

            // 2. Disabled ThemedHudChip remains raised during pointer press.
            val disabledIdle = bevelOnTag("retro_hud_chip_disabled")
            assertFalse("$packKey disabled ThemedHudChip must start raised", disabledIdle.sunken)
            val beforeDisabledClicks = disabledChipClicks
            val disabledChipNode = composeRule.onNodeWithTag("retro_hud_chip_disabled", useUnmergedTree = true)
            val _ = disabledChipNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertFalse("$packKey disabled ThemedHudChip must stay raised on press", bevelOnTag("retro_hud_chip_disabled").sunken)
            val _ = disabledChipNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("$packKey disabled ThemedHudChip must not invoke onClick", beforeDisabledClicks, disabledChipClicks)
            assertFalse("$packKey disabled ThemedHudChip must remain raised after release", bevelOnTag("retro_hud_chip_disabled").sunken)

            // 3. MoreProfileCard sinks on press and returns to raised on release.
            val profileIdle = bevelOnTag("more_item_my_profile")
            assertFalse("$packKey MoreProfileCard must start raised", profileIdle.sunken)
            assertEquals("$packKey MoreProfileCard doubleBevel", expectedDoubleBevel, profileIdle.doubleBevel)
            val beforeProfileClicks = profileClicks
            val profileNode = composeRule.onNodeWithTag("more_item_my_profile", useUnmergedTree = true)
            val _ = profileNode.performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertTrue("$packKey pressed MoreProfileCard must sink", bevelOnTag("more_item_my_profile").sunken)
            val _ = profileNode.performTouchInput { up() }
            composeRule.waitForIdle()
            assertEquals("$packKey MoreProfileCard release must invoke onClick", beforeProfileClicks + 1, profileClicks)
            assertFalse("$packKey released MoreProfileCard must return to raised", bevelOnTag("more_item_my_profile").sunken)
        }
    }

    @Test
    fun shouldDrawInteractiveBorderReturnsFalseForBevelPacksAndTrueForNonBevelPacks() {
        val palette = Palettes.ALL.first()
        val bevelPackKeys = setOf(
            LayoutPacks.WIN95.key,
            LayoutPacks.WINAMP.key,
            LayoutPacks.SKEUOMORPH.key,
        )

        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val lp = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, lp, palette.effects)
            val expected = !look.retroControlBevel.enabled &&
                !look.usesRetroBevelChrome() &&
                !look.usesSkeuomorphTactileBevel()
            assertEquals(
                "shouldDrawInteractiveBorder() mismatch for ${pack.key}",
                expected,
                look.shouldDrawInteractiveBorder(),
            )
            if (pack.key in bevelPackKeys) {
                assertFalse(
                    "${pack.key} must suppress interactive flat borders",
                    look.shouldDrawInteractiveBorder(),
                )
            } else {
                assertTrue(
                    "Non-bevel pack ${pack.key} must retain interactive flat borders",
                    look.shouldDrawInteractiveBorder(),
                )
            }
        }
    }

    @Test
    fun win95NativeControlsSuppressInteractiveOverlayBordersWhileNonBevelPackRetainsThem() {
        var packKey by mutableStateOf(LayoutPacks.WIN95.key)
        var hovered by mutableStateOf(false)
        var pressed by mutableStateOf(false)
        var dragged by mutableStateOf(false)
        var sliderValue by mutableFloatStateOf(0.5f)
        val sliderInteraction = MutableInteractionSource()

        composeRule.setContent {
            val paletteKey = if (packKey == LayoutPacks.WIN95.key) "win95_classic" else "m3_tonal_dark"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(packKey),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    SkinSwitchIndicator(
                        checked = false,
                        enabled = true,
                        hovered = hovered,
                        pressed = pressed,
                        dragged = dragged,
                        modifier = Modifier.testTag("native_switch_overlay_target"),
                    )
                    SkinCheckboxIndicator(
                        checked = false,
                        enabled = true,
                        hovered = hovered,
                        pressed = pressed,
                        dragged = dragged,
                        modifier = Modifier.testTag("native_checkbox_overlay_target"),
                    )
                    SkinRadioIndicator(
                        selected = false,
                        enabled = true,
                        hovered = hovered,
                        pressed = pressed,
                        dragged = dragged,
                        modifier = Modifier.testTag("native_radio_overlay_target"),
                    )
                    SkinSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        enabled = true,
                        interactionSource = sliderInteraction,
                        modifier = Modifier.fillMaxWidth().testTag("native_slider_overlay_target"),
                    )
                }
            }
        }

        val overlayTags = listOf(
            "native_switch_overlay_target",
            "native_checkbox_overlay_target",
            "native_radio_overlay_target",
            "skin_slider_thumb_overlay",
        )

        fun assertAllDrawBorderFlags(stateLabel: String, expected: Boolean) {
            composeRule.waitForIdle()
            for (tag in overlayTags) {
                val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                assertEquals(
                    "Expected drawBorder=$expected for $tag during $stateLabel ($packKey)",
                    listOf(expected),
                    collectInteractiveOverlayDrawBorderFlags(node),
                )
            }
        }

        // WIN95: hover suppresses flat overlay border across all four native controls
        val hoverEnter = HoverInteraction.Enter()
        hovered = true
        assertTrue(sliderInteraction.tryEmit(hoverEnter))
        assertAllDrawBorderFlags("hover", expected = false)

        // WIN95: press suppresses flat overlay border across all four native controls
        val pressInteraction = PressInteraction.Press(Offset.Zero)
        hovered = false
        pressed = true
        assertTrue(sliderInteraction.tryEmit(HoverInteraction.Exit(hoverEnter)))
        assertTrue(sliderInteraction.tryEmit(pressInteraction))
        assertAllDrawBorderFlags("press", expected = false)

        // WIN95: drag suppresses flat overlay border across all four native controls
        val dragStart = DragInteraction.Start()
        pressed = false
        dragged = true
        assertTrue(sliderInteraction.tryEmit(PressInteraction.Release(pressInteraction)))
        assertTrue(sliderInteraction.tryEmit(dragStart))
        assertAllDrawBorderFlags("drag", expected = false)

        // Clear drag before switching to M3 Expressive
        dragged = false
        assertTrue(sliderInteraction.tryEmit(DragInteraction.Stop(dragStart)))
        composeRule.waitForIdle()

        // Non-bevel pack (M3 Expressive): hover retains flat overlay border on all four native controls
        packKey = LayoutPacks.M3_EXPRESSIVE.key
        val m3HoverEnter = HoverInteraction.Enter()
        hovered = true
        assertTrue(sliderInteraction.tryEmit(m3HoverEnter))
        assertAllDrawBorderFlags("hover", expected = true)
    }

    @Test
    fun win95UncheckedSwitchInvertsToSunkenDoubleBevelWhenPressedAndStaysInertWhenDisabled() {
        var enabled by mutableStateOf(true)
        var pressed by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                SkinSwitchIndicator(
                    checked = false,
                    enabled = enabled,
                    pressed = pressed,
                )
            }
        }

        fun switchBevel(): Bevel3DFrameElement {
            composeRule.waitForIdle()
            val bevels = composeRule.onNodeWithTag("skin_switch_win95", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("WIN95 switch must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        // At rest: enabled unchecked switch is raised 2dp double bevel
        val restingBevel = switchBevel()
        assertFalse("Unchecked WIN95 switch must be raised at rest", restingBevel.sunken)
        assertEquals(2.dp, restingBevel.strokeWidth)
        assertTrue(restingBevel.doubleBevel)

        // Pressed: enabled unchecked switch inverts to sunken 2dp double bevel
        pressed = true
        val pressedBevel = switchBevel()
        assertTrue("Enabled unchecked WIN95 switch must invert to sunken while pressed", pressedBevel.sunken)
        assertEquals(2.dp, pressedBevel.strokeWidth)
        assertTrue(pressedBevel.doubleBevel)

        // Released: enabled unchecked switch returns to raised 2dp double bevel
        pressed = false
        val releasedBevel = switchBevel()
        assertFalse("Enabled unchecked WIN95 switch must return to raised on release", releasedBevel.sunken)
        assertEquals(2.dp, releasedBevel.strokeWidth)
        assertTrue(releasedBevel.doubleBevel)

        // Disabled + pressed: unchecked switch remains raised
        enabled = false
        pressed = true
        val disabledPressedBevel = switchBevel()
        assertFalse(
            "Disabled unchecked WIN95 switch must remain raised even when pressed is true",
            disabledPressedBevel.sunken,
        )
        assertEquals(2.dp, disabledPressedBevel.strokeWidth)
        assertTrue(disabledPressedBevel.doubleBevel)
    }

    @Test
    fun win95DesktopModeControlsSinkOnPressAndRestoreOnCancelOrActive() {
        var triggerExpanded by mutableStateOf(false)
        var pillFocused by mutableStateOf(false)
        var toggleActive by mutableStateOf(false)
        var disabledToggleClicks by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    DesktopMenuBarTrigger(
                        label = "World",
                        expanded = triggerExpanded,
                        containerColor = if (triggerExpanded) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        onClick = { triggerExpanded = !triggerExpanded },
                        modifier = Modifier.testTag("win95_desktop_menu_trigger"),
                    )
                    DesktopTaskbarWindowPill(
                        title = "Inventory",
                        isFocused = pillFocused,
                        isMinimized = false,
                        onClick = { pillFocused = !pillFocused },
                        modifier = Modifier.testTag("win95_desktop_window_pill"),
                    )
                    DesktopTaskbarToggleButton(
                        accessibleLabel = "Camera",
                        active = toggleActive,
                        enabled = true,
                        onClick = { toggleActive = !toggleActive },
                        modifier = Modifier.testTag("win95_desktop_toggle_enabled"),
                    ) {
                        Text("CAM")
                    }
                    DesktopTaskbarToggleButton(
                        accessibleLabel = "Locked",
                        active = false,
                        enabled = false,
                        onClick = { disabledToggleClicks += 1 },
                        modifier = Modifier.testTag("win95_desktop_toggle_disabled"),
                    ) {
                        Text("OFF")
                    }
                }
            }
        }

        fun bevelOnTag(tag: String): Bevel3DFrameElement {
            val rootNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val rootLayout = rootNode.layoutInfo
            val visited = LinkedHashSet<LayoutInfo>()
            fun collectUpToRoot(start: LayoutInfo?) {
                var current = start
                while (current != null && visited.add(current)) {
                    if (current == rootLayout) break
                    current = current.parentInfo
                }
            }
            fun walkSemantics(node: SemanticsNode) {
                collectUpToRoot(node.layoutInfo)
                node.children.forEach(::walkSemantics)
            }
            walkSemantics(rootNode)
            val allMods = mutableListOf<Modifier>()
            visited.forEach { info ->
                info.getModifierInfo().forEach { modInfo ->
                    modInfo.modifier.foldIn(Unit) { _, element ->
                        allMods += element
                    }
                }
            }
            assertTrue(
                "Win95 $tag must attach zero RoundedTactileBevelElements",
                allMods.none { it is RoundedTactileBevelElement },
            )
            val bevels = allMods.filterIsInstance<Bevel3DFrameElement>()
            assertEquals("Win95 $tag must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        // 1. DesktopMenuBarTrigger: idle raised -> press sunken -> cancel raised -> click active sunken -> click idle raised.
        val triggerNode = composeRule.onNodeWithTag("win95_desktop_menu_trigger", useUnmergedTree = true)
        assertFalse("Idle DesktopMenuBarTrigger must start raised", bevelOnTag("win95_desktop_menu_trigger").sunken)
        val _ = triggerNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed DesktopMenuBarTrigger must sink", bevelOnTag("win95_desktop_menu_trigger").sunken)
        val _ = triggerNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertFalse("Cancelled DesktopMenuBarTrigger must return to raised", bevelOnTag("win95_desktop_menu_trigger").sunken)
        assertFalse("Cancelled DesktopMenuBarTrigger must remain collapsed", triggerExpanded)

        val _ = triggerNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Clicked DesktopMenuBarTrigger must become expanded", triggerExpanded)
        assertTrue("Expanded DesktopMenuBarTrigger must render sunken", bevelOnTag("win95_desktop_menu_trigger").sunken)
        val _ = triggerNode.performClick()
        composeRule.waitForIdle()
        assertFalse("Second click must collapse DesktopMenuBarTrigger", triggerExpanded)
        assertFalse("Collapsed DesktopMenuBarTrigger must return to raised", bevelOnTag("win95_desktop_menu_trigger").sunken)

        // 2. DesktopTaskbarWindowPill: idle raised -> press sunken -> cancel raised -> click focused sunken -> click idle raised.
        val pillNode = composeRule.onNodeWithTag("win95_desktop_window_pill", useUnmergedTree = true)
        assertFalse("Unfocused DesktopTaskbarWindowPill must start raised", bevelOnTag("win95_desktop_window_pill").sunken)
        val _ = pillNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed DesktopTaskbarWindowPill must sink", bevelOnTag("win95_desktop_window_pill").sunken)
        val _ = pillNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertFalse("Cancelled DesktopTaskbarWindowPill must return to raised", bevelOnTag("win95_desktop_window_pill").sunken)
        assertFalse("Cancelled DesktopTaskbarWindowPill must remain unfocused", pillFocused)

        val _ = pillNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Clicked DesktopTaskbarWindowPill must become focused", pillFocused)
        assertTrue("Focused DesktopTaskbarWindowPill must render sunken", bevelOnTag("win95_desktop_window_pill").sunken)
        val _ = pillNode.performClick()
        composeRule.waitForIdle()
        assertFalse("Second click must unfocus DesktopTaskbarWindowPill", pillFocused)
        assertFalse("Unfocused DesktopTaskbarWindowPill must return to raised", bevelOnTag("win95_desktop_window_pill").sunken)

        // 3. Enabled DesktopTaskbarToggleButton: idle raised -> press sunken -> cancel raised -> click active sunken -> click idle raised.
        val enabledToggleNode = composeRule.onNodeWithTag("win95_desktop_toggle_enabled", useUnmergedTree = true)
        assertFalse("Inactive DesktopTaskbarToggleButton must start raised", bevelOnTag("win95_desktop_toggle_enabled").sunken)
        val _ = enabledToggleNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue("Pressed DesktopTaskbarToggleButton must sink", bevelOnTag("win95_desktop_toggle_enabled").sunken)
        val _ = enabledToggleNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertFalse("Cancelled DesktopTaskbarToggleButton must return to raised", bevelOnTag("win95_desktop_toggle_enabled").sunken)
        assertFalse("Cancelled DesktopTaskbarToggleButton must remain inactive", toggleActive)

        val _ = enabledToggleNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Clicked DesktopTaskbarToggleButton must become active", toggleActive)
        assertTrue("Active DesktopTaskbarToggleButton must render sunken", bevelOnTag("win95_desktop_toggle_enabled").sunken)
        val _ = enabledToggleNode.performClick()
        composeRule.waitForIdle()
        assertFalse("Second click must deactivate DesktopTaskbarToggleButton", toggleActive)
        assertFalse("Deactivated DesktopTaskbarToggleButton must return to raised", bevelOnTag("win95_desktop_toggle_enabled").sunken)

        // 4. Disabled DesktopTaskbarToggleButton: stays raised on press and fires zero clicks.
        val disabledToggleNode = composeRule.onNodeWithTag("win95_desktop_toggle_disabled", useUnmergedTree = true)
        assertFalse("Disabled DesktopTaskbarToggleButton must start raised", bevelOnTag("win95_desktop_toggle_disabled").sunken)
        val _ = disabledToggleNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertFalse("Disabled DesktopTaskbarToggleButton must stay raised on press", bevelOnTag("win95_desktop_toggle_disabled").sunken)
        val _ = disabledToggleNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals("Disabled DesktopTaskbarToggleButton must fire zero clicks", 0, disabledToggleClicks)
        assertFalse("Disabled DesktopTaskbarToggleButton must remain raised after release", bevelOnTag("win95_desktop_toggle_disabled").sunken)
    }

    @Test
    fun themedChipUsesDoubleBevelInWin95AndSingleBevelInWinamp() {
        var activePackKey by mutableStateOf("win95")
        var selected by mutableStateOf(false)

        composeRule.setContent {
            val paletteKey = if (activePackKey == "winamp") "winamp_classic" else "win95_classic"
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    ThemedChip(
                        onClick = { selected = !selected },
                        label = { Text("Filter") },
                        selected = selected,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("retro_chip_bevel_test"),
                    )
                }
            }
        }

        fun chipBevel(): Bevel3DFrameElement {
            val bevels = composeRule.onNodeWithTag("retro_chip_bevel_test", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("$activePackKey ThemedChip must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        composeRule.waitForIdle()
        val win95Idle = chipBevel()
        assertFalse("Unselected Win95 ThemedChip must be raised", win95Idle.sunken)
        assertTrue("Win95 ThemedChip must use doubleBevel = true", win95Idle.doubleBevel)
        assertEquals("Win95 ThemedChip must use 2dp strokeWidth", 2.dp, win95Idle.strokeWidth)

        // Press inverts raised -> sunken, cancel restores raised
        val chipNode = composeRule.onNodeWithTag("retro_chip_bevel_test")
        val _ = chipNode.performTouchInput { down(center) }
        composeRule.waitForIdle()
        val win95Pressed = chipBevel()
        assertTrue("Pressed Win95 ThemedChip must be sunken", win95Pressed.sunken)
        assertTrue("Pressed Win95 ThemedChip must keep doubleBevel = true", win95Pressed.doubleBevel)

        val _ = chipNode.performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertFalse("Cancelled Win95 ThemedChip must return to raised", chipBevel().sunken)

        // Click selects chip and keeps sunken 2dp double bevel
        val _ = chipNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Click must toggle Win95 ThemedChip selected state", selected)
        val win95Selected = chipBevel()
        assertTrue("Selected Win95 ThemedChip must be sunken", win95Selected.sunken)
        assertTrue("Selected Win95 ThemedChip must keep doubleBevel = true", win95Selected.doubleBevel)
        assertEquals("Selected Win95 ThemedChip must keep 2dp strokeWidth", 2.dp, win95Selected.strokeWidth)

        // Winamp Classic keeps single bevel (doubleBevel = false, strokeWidth = 1.25dp)
        activePackKey = "winamp"
        selected = false
        composeRule.waitForIdle()
        val winampIdle = chipBevel()
        assertFalse("Unselected Winamp ThemedChip must be raised", winampIdle.sunken)
        assertFalse("Winamp ThemedChip must keep doubleBevel = false", winampIdle.doubleBevel)
        assertEquals("Winamp ThemedChip must use 1.25dp strokeWidth", 1.25.dp, winampIdle.strokeWidth)
    }

    @Test
    fun win95SliderThumbInvertsBevelOnPressAndDragAndRestoresOnReleaseOrCancel() {
        var sliderValue by mutableFloatStateOf(0.5f)
        val interactionSource = MutableInteractionSource()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(modifier = Modifier.width(240.dp).padding(12.dp)) {
                    SkinSlider(
                        value = sliderValue,
                        onValueChange = { sliderValue = it },
                        interactionSource = interactionSource,
                        modifier = Modifier.fillMaxWidth().testTag("win95_drag_slider"),
                    )
                }
            }
        }

        fun thumbBevel(): Bevel3DFrameElement {
            val bevels = composeRule.onNodeWithTag("skin_slider_thumb_win95", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("WIN95 slider thumb must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        composeRule.waitForIdle()
        val idle = thumbBevel()
        assertFalse("Idle WIN95 slider thumb must be raised", idle.sunken)
        assertTrue("WIN95 slider thumb must use doubleBevel = true", idle.doubleBevel)
        assertEquals("WIN95 slider thumb must use compact 1dp strokeWidth", 1.dp, idle.strokeWidth)

        // Press interaction -> sunken, release -> raised
        val press = PressInteraction.Press(Offset.Zero)
        assertTrue(interactionSource.tryEmit(press))
        composeRule.waitForIdle()
        assertTrue("Pressed WIN95 slider thumb must invert to sunken", thumbBevel().sunken)
        assertTrue(interactionSource.tryEmit(PressInteraction.Release(press)))
        composeRule.waitForIdle()
        assertFalse("Released WIN95 slider thumb must return to raised", thumbBevel().sunken)

        // Drag interaction -> sunken, stop -> raised
        val dragStart = DragInteraction.Start()
        assertTrue(interactionSource.tryEmit(dragStart))
        composeRule.waitForIdle()
        val dragged = thumbBevel()
        assertTrue("Dragged WIN95 slider thumb must invert to sunken", dragged.sunken)
        assertTrue("Dragged WIN95 slider thumb must keep doubleBevel = true", dragged.doubleBevel)
        assertEquals("Dragged WIN95 slider thumb must keep compact 1dp strokeWidth", 1.dp, dragged.strokeWidth)
        assertTrue(interactionSource.tryEmit(DragInteraction.Stop(dragStart)))
        composeRule.waitForIdle()
        assertFalse("Released drag on WIN95 slider thumb must return to raised", thumbBevel().sunken)

        // Drag interaction -> cancel -> raised
        val cancelledDrag = DragInteraction.Start()
        assertTrue(interactionSource.tryEmit(cancelledDrag))
        composeRule.waitForIdle()
        assertTrue("Second drag on WIN95 slider thumb must invert to sunken", thumbBevel().sunken)
        assertTrue(interactionSource.tryEmit(DragInteraction.Cancel(cancelledDrag)))
        composeRule.waitForIdle()
        assertFalse("Cancelled drag on WIN95 slider thumb must return to raised", thumbBevel().sunken)
    }

    @Test
    fun sharpInsetSliderGrooveBevelScalesInHighContrastWithoutExceedingHalfTrackHeight() {
        val palette = Palettes.byKey("win95_classic")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
        val standardLook = LookResolver.resolve(LayoutPacks.WIN95, cs, extra, highContrast = false)
        val highContrastLook = LookResolver.resolve(LayoutPacks.WIN95, cs, extra, highContrast = true)

        val standardGrooveWidth = resolveSharpInsetSliderGrooveBevelWidth(
            resolved = standardLook,
            highContrast = false,
            trackHeight = 6.dp,
        )
        val highContrastGrooveWidth = resolveSharpInsetSliderGrooveBevelWidth(
            resolved = highContrastLook,
            highContrast = true,
            trackHeight = 6.dp,
        )
        val clampedGrooveWidth = resolveSharpInsetSliderGrooveBevelWidth(
            resolved = highContrastLook.copy(controlBorderWidth = 8.dp),
            highContrast = true,
            trackHeight = 6.dp,
        )

        assertEquals("Standard Win95 sharp inset groove bevel must be 1dp", 1.dp, standardGrooveWidth)
        assertTrue(
            "High Contrast Win95 sharp inset groove bevel ($highContrastGrooveWidth) must exceed standard ($standardGrooveWidth)",
            highContrastGrooveWidth > standardGrooveWidth,
        )
        assertTrue(
            "High Contrast Win95 sharp inset groove bevel ($highContrastGrooveWidth) must be at least 2dp",
            highContrastGrooveWidth >= 2.dp,
        )
        assertTrue(
            "High Contrast Win95 sharp inset groove bevel ($highContrastGrooveWidth) must not exceed half of 6dp track height",
            highContrastGrooveWidth <= 3.dp,
        )
        assertEquals("Oversized border width must clamp to half of 6dp track height (3dp)", 3.dp, clampedGrooveWidth)

        // Verify SkinSlider renders cleanly in High Contrast mode with Win95 layout pack.
        var sliderValue by mutableFloatStateOf(0.4f)
        composeRule.setContent {
            CompositionLocalProvider(LocalHighContrastEnabled provides true) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.WIN95,
                ) {
                    Box(modifier = Modifier.width(240.dp).padding(12.dp)) {
                        SkinSlider(
                            value = sliderValue,
                            onValueChange = { sliderValue = it },
                            modifier = Modifier.fillMaxWidth().testTag("win95_hc_slider"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_hc_slider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_win95", useUnmergedTree = true).assertIsDisplayed()
    }
}
