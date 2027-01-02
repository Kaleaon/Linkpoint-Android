package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogHistoryEntry
import app.linkpoint.core.model.ScriptDialogHistoryOutcome
import app.linkpoint.core.model.ScriptDialogRecordingState
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.OutfitColorPalette
import app.linkpoint.viewer.data.PresetColorSwatch
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.CheckboxControlStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.DesktopCornerStyle
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.DesktopTextTransform
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LoginHeaderStyle
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MAP_LABEL_SCRIM_ALPHA
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadioControlStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SectionTitleDividerKind
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SkinControlProfile
import app.linkpoint.viewer.theme.SkinProgressStyle
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.SwitchControlStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudDisabledOverlaySurface
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.MasterAudioMuteButton
import app.linkpoint.viewer.ui.components.PipBoyTerminalLogRow
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_FOOTER_ACTION_ROW_TAG
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.TranscriptSearchField
import app.linkpoint.viewer.ui.components.TranscriptSearchMatch
import app.linkpoint.viewer.ui.components.hudChipBackgroundColor
import app.linkpoint.viewer.ui.components.hudChipBorder
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.resolveThemedDialogFooterChrome
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.components.sectionTitleDividerStyle
import app.linkpoint.viewer.world.HudStableKey
import app.linkpoint.viewer.world.HudTapMacro
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose contract tests verifying all seven Brutalist UI `testTag`
 * surfaces (`shell_brutalist_root`, `shell_brutalist_bar`, `shell_brutalist_rail`,
 * `login_header_brutalist`, `skin_switch_brutalist`, `skin_checkbox_brutalist`, and
 * `skin_radio_brutalist`) alongside runtime 0dp corners, 1dp borders, zero shadows, and
 * exposed uppercase monospace headers.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrutalistLayoutContractRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val brutalistPack: LayoutPack = LayoutPacks.BRUTALIST

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    // Roleplay personas are account-scoped: save/activate only take effect
    // inside a connected scope for the current avatar on the active grid.
    // Establish that scope the way production does (selfId + CONNECTED,
    // then explicit load) before mutating personas; without it the save
    // is a no-op and no persona card ever renders.
    @Suppress("UNCHECKED_CAST")
    private fun establishRoleplayScope(host: ViewerHost, avatarId: UUID) {
        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking")
        selfIdField.isAccessible = true
        selfIdField.set(host.session, avatarId)
        val stateField = host.session.javaClass.getDeclaredField("_state")
        stateField.isAccessible = true
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED
        host.loadRoleplayPersonasForAvatar(avatarId)
    }

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Raw Grid · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    private fun assertRenderedMonospaceUppercaseHeader(
        expectedTitleUpper: String,
        expectedSubtitleUpper: String,
    ) {
        val titleNode = composeRule.onNodeWithText(expectedTitleUpper)
        val _ = titleNode.assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedSubtitleUpper).assertIsDisplayed()

        // Brutalist headers are exposed uppercase strings without bracket ornaments.
        composeRule.onNodeWithText("[$expectedTitleUpper]").assertDoesNotExist()
        composeRule.onNodeWithText("[ $expectedTitleUpper ]").assertDoesNotExist()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = titleNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult action on Brutalist title header", action.action?.invoke(layouts) == true)
        assertTrue("Expected non-empty TextLayoutResult for Brutalist title header", layouts.isNotEmpty())
        val layoutInput = layouts.first().layoutInput
        assertEquals(expectedTitleUpper, layoutInput.text.text)
        assertFalse(
            "Brutalist header must not include bracket ornaments",
            layoutInput.text.text.contains('[') || layoutInput.text.text.contains(']'),
        )
        assertEquals(
            "Brutalist top-bar title must render with FontFamily.Monospace",
            FontFamily.Monospace,
            layoutInput.style.fontFamily,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactBar_rendersUppercaseMonospaceHeaderAndUpdatesSelectionOnClick() {
        var selected by mutableStateOf(NavDestination.CHAT)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BRUTALIST,
                    state = makeState(
                        isWide = false,
                        selected = selected,
                        onSelect = { selected = it },
                    ),
                ) {
                    Text("Brutalist compact body")
                }
            }
        }

        // Compact phone viewport renders root + bottom bar and hides the wide side rail.
        val _ = composeRule.onNodeWithTag("shell_brutalist_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_brutalist_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_brutalist_rail").assertDoesNotExist()
        assertRenderedMonospaceUppercaseHeader(
            expectedTitleUpper = "LOCAL CHAT",
            expectedSubtitleUpper = "RAW GRID · 128,128",
        )

        fun assertAllCompactTabsHaveOneDpBorders(activeDestination: NavDestination) {
            NavDestination.COMPACT_ITEMS.forEach { destination ->
                val tabNode = composeRule.onNode(
                    hasTestTag("nav_tab_${destination.testTagKey}") and
                        hasAnyAncestor(hasTestTag("shell_brutalist_bar")),
                )
                val _ = tabNode.assertIsDisplayed()
                val borderWidths = extractSubtreeBorderWidthsDp(tabNode.fetchSemanticsNode().layoutInfo)
                val stateLabel = if (destination == activeDestination) "active" else "inactive"
                assertEquals(
                    "Compact Brutalist $stateLabel tab nav_tab_${destination.testTagKey} must render a 1dp border",
                    listOf(1.dp),
                    borderWidths,
                )
            }
        }

        // Every active and inactive compact bar tab must carry a 1dp structural outline border.
        assertAllCompactTabsHaveOneDpBorders(activeDestination = NavDestination.CHAT)

        // Clicking a different compact bar tab honors >= 48dp touch target and updates active selection.
        val targetDestination = NavDestination.COMPACT_ITEMS.first { it != NavDestination.CHAT }
        val targetTab = composeRule.onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
        val _ = targetTab.assertIsDisplayed()
        val tabBounds = targetTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact Brutalist tab height ${tabBounds.height} must be >= 48.dp",
            tabBounds.height >= 47.5.dp,
        )
        val _ = targetTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(targetDestination, selected)
        assertAllCompactTabsHaveOneDpBorders(activeDestination = targetDestination)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideRail_matchesPackGeometryAndUpdatesSelectionOnClick() {
        var selected by mutableStateOf(NavDestination.CHAT)
        var observedState: ShellChromeState? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                val state = makeState(
                    isWide = true,
                    selected = selected,
                    onSelect = { selected = it },
                )
                observedState = state
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BRUTALIST,
                        state = state,
                    ) {
                        Text("Brutalist wide body")
                    }
                }
            }
        }
        val state = requireNotNull(observedState) { "Expected ShellChromeState for Brutalist wide rail" }
        assertEquals(
            "BRUTALIST must resolve LpPackGeometry from LpLayoutModel",
            LpLayoutModel.geometryFor("brutalist"),
            state.packGeometry,
        )

        // Wide viewport renders root + side rail and hides the compact bottom bar.
        val _ = composeRule.onNodeWithTag("shell_brutalist_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_brutalist_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_brutalist_bar").assertDoesNotExist()

        assertRenderedMonospaceUppercaseHeader(
            expectedTitleUpper = "LOCAL CHAT",
            expectedSubtitleUpper = "RAW GRID · 128,128",
        )

        val railBounds = composeRule.onNodeWithTag("shell_brutalist_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Brutalist rail width ${railBounds.width} must be >= $SHELL_PACK_RAIL_MIN_WIDTH",
            railBounds.width >= SHELL_PACK_RAIL_MIN_WIDTH - 0.5.dp,
        )
        assertTrue(
            "Brutalist rail width ${railBounds.width} must be <= $SHELL_ADAPTIVE_RAIL_MAX_WIDTH",
            railBounds.width <= SHELL_ADAPTIVE_RAIL_MAX_WIDTH + 0.5.dp,
        )

        // Selecting Inventory on the wide rail updates active destination.
        val targetDestination = NavDestination.INVENTORY
        val targetTab = composeRule.onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
        val _ = targetTab.assertIsDisplayed()
        val tabBounds = targetTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Wide Brutalist tab height ${tabBounds.height} must be >= 48.dp",
            tabBounds.height >= 47.5.dp,
        )
        val _ = targetTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(targetDestination, selected)
    }

    @Test
    fun loginScreen_rendersBrutalistBlockHeaderWhenBrutalistPackActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.BRUTALIST.key)

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        val expectedLabel = app.getString(R.string.shell_login_brutalist_grid_access)
        val _ = composeRule.onNodeWithTag("login_header_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedLabel).assertIsDisplayed()
    }

    @Test
    fun nativeControls_renderBrutalistIndicatorsInCheckedAndUncheckedStates() {
        var checked by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                Column {
                    SkinSwitchIndicator(checked = checked, enabled = true)
                    SkinCheckboxIndicator(checked = checked, enabled = true)
                    SkinRadioIndicator(selected = checked, enabled = true)
                }
            }
        }

        // Unchecked / unselected state
        val _ = composeRule.onNodeWithTag("skin_switch_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_checkbox_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_radio_brutalist").assertIsDisplayed()

        // Checked / selected state
        checked = true
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("skin_switch_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_checkbox_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_radio_brutalist").assertIsDisplayed()
    }

    @Test
    fun linkpointTheme_resolvesBrutalistSharpZeroShadowMonospaceTokens() {
        var observedLayout: LayoutPack? = null
        var observedLook: ResolvedLook? = null
        var observedTypography: Typography? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                observedLayout = LocalLinkpointLayout.current
                observedLook = LocalLinkpointLook.current
                observedTypography = MaterialTheme.typography
            }
        }

        val layout = requireNotNull(observedLayout) { "Expected LocalLinkpointLayout inside LinkpointTheme" }
        val look = requireNotNull(observedLook) { "Expected LocalLinkpointLook inside LinkpointTheme" }
        val typography = requireNotNull(observedTypography) { "Expected MaterialTheme.typography inside LinkpointTheme" }

        // 0dp sharp corners across layout geometry and resolved look shapes
        assertEquals(CornerProfile.SHARP, layout.cornerProfile)
        assertEquals(0.dp, layout.cornerSmall)
        assertEquals(0.dp, layout.cornerMedium)
        assertEquals(0.dp, layout.cornerLarge)
        assertTrue("Brutalist navIndicatorRadius must be 0dp on all corners", layout.navIndicatorRadius.isZero)
        assertEquals(RectangleShape, look.navIndicatorShape)
        assertEquals(RectangleShape, look.cardShape)
        assertEquals(RectangleShape, look.panelShape)
        assertEquals(RectangleShape, look.controlTrackShape)
        assertEquals(RectangleShape, look.controlThumbShape)
        assertEquals(RectangleShape, look.checkboxShape)
        assertEquals(RectangleShape, look.radioShape)

        // 1dp solid borders across layout, panel, card, and control look tokens
        assertEquals(1.dp, layout.borderWidth)
        assertNotNull("Brutalist panelBorder must be present", look.panelBorder)
        assertEquals(1.dp, look.panelBorder?.width)
        assertNotNull("Brutalist cardBorder must be present", look.cardBorder)
        assertEquals(1.dp, look.cardBorder?.width)
        assertEquals(1.dp, look.controlBorderWidth)

        // Zero shadows and flat non-elevated chrome
        assertEquals(ShadowPolicy.NONE, layout.shadowPolicy)
        assertEquals(ShadowPolicy.NONE, look.shadowPolicy)
        assertEquals(0.dp, look.cardElevation)
        assertFalse("Brutalist chrome must not be elevated", look.elevatedChrome)

        // Exposed uppercase monospace display typography and Brutalist control/login profiles
        assertTrue("Brutalist headers must be uppercase", layout.uppercaseHeaders)
        assertEquals(FontFamily.Monospace, layout.displayFontFamily)
        assertEquals(FontFamily.Monospace, typography.displayLarge.fontFamily)
        assertEquals(FontFamily.Monospace, typography.headlineMedium.fontFamily)
        assertEquals(FontFamily.Monospace, typography.titleLarge.fontFamily)
        assertEquals(FontFamily.Monospace, typography.titleMedium.fontFamily)
        assertEquals(FontFamily.Monospace, typography.labelLarge.fontFamily)
        assertEquals(LoginHeaderStyle.BRUTALIST_BLOCK, look.loginHeaderStyle)
        assertEquals(
            SkinControlProfile(
                switchStyle = SwitchControlStyle.BRUTALIST_BLOCK,
                checkboxStyle = CheckboxControlStyle.BRUTALIST_BLOCK,
                radioStyle = RadioControlStyle.BRUTALIST_SQUARE,
                sliderThumbStyle = SliderThumbStyle.BRUTALIST_BLOCK,
                sliderTrackStyle = SliderTrackStyle.SHARP,
                progressStyle = SkinProgressStyle.SHARP_BLOCK,
            ),
            look.controlProfile,
        )

        // Brutalist HUD chip and viewport overlay tokens
        assertEquals(1.dp, look.hudChipActiveBorderWidth)
        assertEquals(1.dp, look.emphasisBorderWidth())
        assertEquals(1.dp, look.emphasisBorderWidth(1.5.dp))
        assertEquals(1.dp, look.emphasisBorderWidth(2.5.dp))
        assertEquals(1.0f, look.hudChipInactiveAlpha, 0.0001f)
        assertEquals(FontFamily.Monospace, look.hudChipLabelFontFamily)
        assertEquals(0.0.em, look.hudChipLabelLetterSpacing)
        assertEquals(1.dp, look.hudOverlayBorderWidth)
        assertEquals(1.0f, look.hudOverlaySurfaceAlpha, 0.0001f)
        assertEquals(1.0f, look.hudBannerSurfaceAlpha, 0.0001f)
        assertEquals(1.0f, look.hudMacroStripSurfaceAlpha, 0.0001f)
        assertEquals(1.0f, look.hudBannerBorderAlpha, 0.0001f)
        assertEquals(1.0f, look.hudOverlayBorderAlpha, 0.0001f)
        assertEquals(RectangleShape, look.hudStatusIndicatorShape)
        val brutalistScheme = buildLinkpointColorScheme(Palettes.ALL.first(), brutalistPack)
        assertEquals(1.0f, brutalistScheme.hudOverlaySurface(look).alpha, 0.0001f)
        assertEquals(1.0f, brutalistScheme.hudDisabledOverlaySurface(look).alpha, 0.0001f)
        assertEquals(1.0f, brutalistScheme.hudOverlayBorderColor(look).alpha, 0.0001f)
        assertEquals(1.0f, brutalistScheme.hudOverlayBorderColor(look, brutalistScheme.primary).alpha, 0.0001f)
        assertEquals(
            1.dp,
            requireNotNull(
                resolvePresetGroupCardBorder(
                    look = look,
                    containsActive = true,
                    isExpanded = false,
                    groupAccent = brutalistScheme.primary,
                ),
            ).width,
        )

        // Non-Brutalist packs keep their existing translucent overlay & tracking tokens
        val liquidGlassPack = LayoutPacks.LIQUID_GLASS
        val lgScheme = buildLinkpointColorScheme(Palettes.ALL.first(), liquidGlassPack)
        val lgExtra = buildLinkpointExtraColors(Palettes.ALL.first(), liquidGlassPack)
        val lgLook = LookResolver.resolve(liquidGlassPack, lgScheme, lgExtra)
        assertEquals(2.dp, lgLook.hudChipActiveBorderWidth)
        assertEquals(2.dp, lgLook.emphasisBorderWidth())
        assertEquals(1.5.dp, lgLook.emphasisBorderWidth(1.5.dp))
        assertEquals(2.5.dp, lgLook.emphasisBorderWidth(2.5.dp))
        assertEquals(
            1.5.dp,
            requireNotNull(
                resolvePresetGroupCardBorder(
                    look = lgLook,
                    containsActive = true,
                    isExpanded = false,
                    groupAccent = lgScheme.primary,
                ),
            ).width,
        )
        val metroPack = LayoutPacks.METRO
        val metroScheme = buildLinkpointColorScheme(Palettes.ALL.first(), metroPack)
        val metroExtra = buildLinkpointExtraColors(Palettes.ALL.first(), metroPack)
        val metroLook = LookResolver.resolve(metroPack, metroScheme, metroExtra)
        assertEquals(3.dp, metroLook.hudChipActiveBorderWidth)
        assertEquals(2.dp, metroLook.emphasisBorderWidth())
        assertEquals(
            1.5.dp,
            requireNotNull(
                resolvePresetGroupCardBorder(
                    look = metroLook,
                    containsActive = false,
                    isExpanded = true,
                    groupAccent = metroScheme.primary,
                ),
            ).width,
        )
        assertEquals(0.88f, lgLook.hudChipInactiveAlpha, 0.0001f)
        assertEquals(liquidGlassPack.bodyFontFamily, lgLook.hudChipLabelFontFamily)
        assertEquals(0.sp, lgLook.hudChipLabelLetterSpacing)
        assertEquals(1.5.dp, lgLook.hudOverlayBorderWidth)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, lgLook.hudOverlaySurfaceAlpha, 0.0001f)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, lgLook.hudBannerSurfaceAlpha, 0.0001f)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, lgLook.hudMacroStripSurfaceAlpha, 0.0001f)
        assertTrue(
            "Non-Brutalist hudBannerBorderAlpha must be in [0.85f, 1.0f], got ${lgLook.hudBannerBorderAlpha}",
            lgLook.hudBannerBorderAlpha in 0.85f..1.0f,
        )
        assertTrue(
            "Non-Brutalist hudOverlayBorderAlpha must be in [0.55f, 1.0f], got ${lgLook.hudOverlayBorderAlpha}",
            lgLook.hudOverlayBorderAlpha in 0.55f..1.0f,
        )
        assertTrue(
            "Non-Brutalist hudBannerBorder must meet 3.0:1 contrast",
            ColorContrast.compositedContrastRatio(
                lgScheme.outlineVariant.copy(alpha = lgLook.hudBannerBorderAlpha),
                lgLook.cardContrastSurface,
            ) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Non-Brutalist hudOverlayBorder must meet 3.0:1 contrast",
            ColorContrast.compositedContrastRatio(
                lgScheme.outlineVariant.copy(alpha = lgLook.hudOverlayBorderAlpha),
                lgLook.cardContrastSurface,
            ) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertEquals(CircleShape, lgLook.hudStatusIndicatorShape)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, lgScheme.hudOverlaySurface(lgLook).alpha, 0.005f)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, lgScheme.hudDisabledOverlaySurface(lgLook).alpha, 0.005f)
        val lgHudBorder = lgScheme.hudOverlayBorderColor(lgLook)
        assertTrue(
            "Liquid Glass hudOverlayBorderColor alpha ${lgHudBorder.alpha} must stay in [${lgLook.hudOverlayBorderAlpha}, 1.0f]",
            lgHudBorder.alpha in (lgLook.hudOverlayBorderAlpha - 0.0001f)..1.0f,
        )
        val lgHudSurface = lgScheme.hudOverlaySurface(lgLook)
        assertTrue(
            "Liquid Glass hudOverlayBorderColor must meet 3.0:1 composited contrast over black backdrop",
            ColorContrast.compositedContrastRatio(
                lgHudBorder,
                ColorContrast.compositeOver(lgHudSurface, Color.Black),
            ) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Liquid Glass hudOverlayBorderColor must meet 3.0:1 composited contrast over white backdrop",
            ColorContrast.compositedContrastRatio(
                lgHudBorder,
                ColorContrast.compositeOver(lgHudSurface, Color.White),
            ) >= ColorContrast.WCAG_AA_CHROME,
        )
    }

    @Test
    fun hudChipAndVoiceCockpitPill_renderBrutalistMonospaceZeroTrackingAnd48dpTargets() {
        var observedLook: ResolvedLook? = null
        var observedScheme: ColorScheme? = null
        var chipClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                observedLook = LocalLinkpointLook.current
                observedScheme = MaterialTheme.colorScheme
                Column {
                    ThemedHudChip(
                        label = "Radar",
                        active = true,
                        selected = true,
                        role = Role.Tab,
                        onClick = { chipClicks++ },
                        modifier = Modifier.testTag("brutalist_active_hud_chip"),
                    )
                    ThemedHudChip(
                        label = "Camera",
                        active = false,
                        selected = false,
                        role = Role.Tab,
                        onClick = {},
                        modifier = Modifier.testTag("brutalist_inactive_hud_chip"),
                    )
                    VoiceCockpitPill(
                        host = testHost(),
                        onOpenControls = {},
                    )
                }
            }
        }

        val look = requireNotNull(observedLook)
        val cs = requireNotNull(observedScheme)

        // Verify Brutalist HUD chip helper contracts: 1dp active border, 1.0f opaque inactive fill
        val inactiveBg = hudChipBackgroundColor(
            pack = brutalistPack,
            isActive = false,
            enabled = true,
            activeBaseBg = cs.primary,
            resolvedLook = look,
            colorScheme = cs,
        )
        assertEquals(1.0f, inactiveBg.alpha, 0.0001f)
        val activeBorder = hudChipBorder(
            showStatefulActiveCue = true,
            navChrome = NavChrome.BRUTALIST,
            resolvedLook = look,
            chipBorderColor = cs.outlineVariant,
            activeCueColor = cs.onPrimary,
        )
        assertEquals(1.dp, activeBorder?.width)

        // Verify rendered monospace typography, 0em tracking, and >= 48dp touch targets
        val activeChip = composeRule.onNodeWithTag("brutalist_active_hud_chip")
        val _ = activeChip.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("brutalist_inactive_hud_chip").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("voice_cockpit_pill").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val layouts = mutableListOf<TextLayoutResult>()
        val action = composeRule.onNodeWithText("RADAR", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on Brutalist HUD chip", action.action?.invoke(layouts) == true)
        assertTrue("Expected non-empty TextLayoutResult on Brutalist HUD chip", layouts.isNotEmpty())
        assertEquals(FontFamily.Monospace, layouts.first().layoutInput.style.fontFamily)
        assertEquals(0.0.em, layouts.first().layoutInput.style.letterSpacing)

        val _ = activeChip.performClick()
        assertEquals(1, chipClicks)
    }

    @Test
    fun viewportOverlaysAndModeBanners_renderBrutalistOpaqueSharpControlsWith48dpTargets() {
        var zenToggled = 0
        var restoreClicks = 0
        var quickPrefsClicks = 0
        var adjustDoneClicks = 0
        var pickCancelClicks = 0
        var fallbackDismissClicks = 0
        var macroClicks = 0
        var hopNextClicks = 0

        val pendingApproval = McpPendingApproval(
            id = "req-brutalist",
            clientName = "Test Agent",
            toolName = "send_local_chat",
            toolTitle = "Send Local Chat",
            category = McpToolCategory.SOCIAL,
            argumentsSummary = "message=\"Hello\"",
            createdAtMs = System.currentTimeMillis(),
            expiresAtMs = System.currentTimeMillis() + 60_000L,
            canApproveForSession = true,
            extensionsUsed = 0,
            maxExtensions = 2,
        )
        val macros = listOf(
            HudTapMacro(
                id = "m-brutalist",
                label = "AO Sit",
                hudKey = HudStableKey.ObjectUuid(UUID.randomUUID()),
                hudLabel = "AO HUD",
            ),
        )
        val itinerary = HopItinerary(
            id = "hop-brutalist",
            name = "Brutalist Tour",
            stops = listOf(
                HopItineraryStop(id = "s1", title = "Grid Plaza", regionName = "Alpha", status = HopStopStatus.PENDING),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                val quickPrefsFocus = remember { FocusRequester() }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Row {
                        WorldHudRestoreControls(
                            quickPrefsOpen = false,
                            quickPrefsTriggerFocusRequester = quickPrefsFocus,
                            onToggleQuickPrefs = { quickPrefsClicks++ },
                            onRestoreAllHud = { restoreClicks++ },
                        )
                        WorldZenToggleButton(
                            zenMode = false,
                            onToggleZen = { zenToggled++ },
                            modifier = Modifier.testTag("brutalist_zen_toggle"),
                        )
                    }
                    // The approval card scrolls internally; bound it so the
                    // scrolling test Column does not measure it at infinite height.
                    McpApprovalOverlayCard(
                        pending = pendingApproval,
                        queueCount = 1,
                        onDecision = { _, _ -> },
                        onKillSwitch = {},
                        modifier = Modifier.heightIn(max = 480.dp),
                    )
                    HudAdjustModeBanner(
                        activeHudLabel = "AO HUD",
                        hudScalePercent = 100,
                        onReset = {},
                        onDone = { adjustDoneClicks++ },
                    )
                    DiagnosticPickModeBanner(
                        onInspectReticle = {},
                        onCancel = { pickCancelClicks++ },
                    )
                    RenderFallbackModeBanner(
                        fallbackMessage = "Fallback active",
                        onOpenSettings = {},
                        onDismiss = { fallbackDismissClicks++ },
                    )
                    HudMacroStripOverlay(
                        macros = macros,
                        canShowHuds = true,
                        recordModeEnabled = false,
                        onTriggerMacro = { macroClicks++ },
                        onToggleRecordMode = {},
                        onCollapse = {},
                    )
                    HopItineraryHudPill(
                        itinerary = itinerary,
                        paused = false,
                        collapsed = false,
                        onToggleCollapsed = {},
                        onNextStop = { hopNextClicks++ },
                        onSkipStop = {},
                        onTogglePause = {},
                        onExit = {},
                        reducedMotionOverride = true,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_hud_quick_prefs_restore_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("world_hud_restore_chip")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("brutalist_zen_toggle")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("mcp_approval_card").assertExists()
        val _ = composeRule.onNodeWithTag("world_hud_adjust_bar").assertExists()
        val _ = composeRule.onNodeWithTag("world_hud_adjust_done")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("world_diagnostic_pick_banner").assertExists()
        val _ = composeRule.onNodeWithTag("world_diagnostic_pick_cancel")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("render_fallback_banner").assertExists()
        val _ = composeRule.onNodeWithTag("world_hud_macro_strip").assertExists()
        val _ = composeRule.onNodeWithTag("world_hud_macro_chip_m-brutalist")
            .performSemanticsAction(SemanticsActions.OnClick)
        val _ = composeRule.onNodeWithTag("hop_itinerary_hud_pill").assertExists()
        val _ = composeRule.onNodeWithTag("hop_hud_next_stop")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)

        composeRule.waitForIdle()
        assertEquals(1, quickPrefsClicks)
        assertEquals(1, restoreClicks)
        assertEquals(1, zenToggled)
        assertEquals(1, adjustDoneClicks)
        assertEquals(1, pickCancelClicks)
        assertEquals(0, fallbackDismissClicks)
        assertEquals(1, macroClicks)
        assertEquals(1, hopNextClicks)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceState(
        voice: VoiceController,
        state: VoiceSessionState,
    ) {
        val field = VoiceController::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<VoiceSessionState>).value = state
    }

    @Test
    fun brutalistSettingsAccentBadgeAndCockpitPttPillUseMonospaceZeroTracking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setVoicePttToggleMode(false)
        host.setVoicePttEnabled(true)
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = brutalistPack,
                ) {
                    Column {
                        SettingsAccentBadge(
                            text = "Active",
                            accent = MaterialTheme.colorScheme.primary,
                        )
                        VoiceCockpitPill(
                            host = host,
                            onOpenControls = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val badgeNode = composeRule.onNodeWithText("ACTIVE")
            val _ = badgeNode.assertIsDisplayed()
            val badgeLayouts = mutableListOf<TextLayoutResult>()
            val badgeAction = badgeNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected GetTextLayoutResult on SettingsAccentBadge", badgeAction.action?.invoke(badgeLayouts) == true)
            assertTrue("Expected TextLayoutResult for SettingsAccentBadge", badgeLayouts.isNotEmpty())
            assertEquals(FontFamily.Monospace, badgeLayouts.first().layoutInput.style.fontFamily)
            assertEquals(0.sp, badgeLayouts.first().layoutInput.style.letterSpacing)

            val pttNode = composeRule.onNodeWithTag("voice_cockpit_pill")
            val _ = pttNode.assertIsDisplayed()
            val pttLayouts = mutableListOf<TextLayoutResult>()
            val pttAction = pttNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected GetTextLayoutResult on cockpit PTT pill", pttAction.action?.invoke(pttLayouts) == true)
            assertTrue("Expected TextLayoutResult for cockpit PTT pill", pttLayouts.isNotEmpty())
            assertEquals(FontFamily.Monospace, pttLayouts.first().layoutInput.style.fontFamily)
            assertEquals(0.0.em, pttLayouts.first().layoutInput.style.letterSpacing)
        } finally {
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
        }
    }

    @Test
    fun brutalistHudOverlaysResolveOpaqueSurfacesBordersAndCompactToastSpacing() {
        val palette = Palettes.ALL.first()
        val brutalistScheme = buildLinkpointColorScheme(palette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(palette, brutalistPack)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistScheme, brutalistExtra)

        val polishedPack = LayoutPacks.POLISHED
        val polishedScheme = buildLinkpointColorScheme(palette, polishedPack)
        val polishedExtra = buildLinkpointExtraColors(palette, polishedPack)
        val polishedLook = LookResolver.resolve(polishedPack, polishedScheme, polishedExtra)

        // Notification bell floating colors
        val brutalistBell = resolveNotificationBellFloatingColors(brutalistScheme, brutalistLook, hasCaution = false)
        assertEquals(1.0f, brutalistBell.container.alpha, 0.0001f)
        val polishedBell = resolveNotificationBellFloatingColors(polishedScheme, polishedLook, hasCaution = false)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, polishedBell.container.alpha, 0.005f)

        // Viewport hover tooltip & minimap resident callout
        val brutalistTooltip = resolveViewportHoverTooltipFrameStyle(brutalistPack, brutalistLook, brutalistScheme)
        assertEquals(HudOverlayCornerStyle.SHARP, brutalistTooltip.cornerStyle)
        assertEquals(1.0f, brutalistTooltip.fillColor.alpha, 0.0001f)
        assertEquals(1.0f, brutalistTooltip.borderColor.alpha, 0.0001f)
        val polishedTooltip = resolveViewportHoverTooltipFrameStyle(polishedPack, polishedLook, polishedScheme)
        assertTrue(polishedTooltip.useFrostedGlass)
        assertEquals(ColorContrast.LIQUID_GLASS_CARD_ALPHA, polishedTooltip.fillColor.alpha, 0.005f)
        assertTrue(polishedTooltip.borderColor.alpha >= 0.65f)
        val defaultPack = LayoutPacks.DEFAULT
        val defaultScheme = buildLinkpointColorScheme(palette, defaultPack)
        val defaultExtra = buildLinkpointExtraColors(palette, defaultPack)
        val defaultLook = LookResolver.resolve(defaultPack, defaultScheme, defaultExtra)
        val defaultTooltip = resolveViewportHoverTooltipFrameStyle(defaultPack, defaultLook, defaultScheme)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, defaultTooltip.fillColor.alpha, 0.005f)

        val brutalistCallout = resolveMinimapResidentCalloutChrome(brutalistPack, brutalistLook, brutalistScheme)
        assertEquals(1.0f, brutalistCallout.containerColor.alpha, 0.0001f)
        val brutalistCalloutBorderColor = (brutalistCallout.border?.brush as? SolidColor)?.value
        assertNotNull(brutalistCalloutBorderColor)
        assertEquals(1.0f, brutalistCalloutBorderColor!!.alpha, 0.0001f)

        // Nearby chat overlay strip toast surface alpha, border, and spacing
        assertEquals(brutalistLook.densityTokens.listSpacing, resolveNearbyChatToastSpacing(brutalistPack, brutalistLook))
        assertEquals(4.dp, resolveNearbyChatToastSpacing(brutalistPack, brutalistLook))
        // Polished is not Brutalist, so spacing resolves to its compactSpacing token (now 8.dp).
        assertEquals(polishedLook.densityTokens.compactSpacing, resolveNearbyChatToastSpacing(polishedPack, polishedLook))
        assertEquals(8.dp, resolveNearbyChatToastSpacing(polishedPack, polishedLook))

        for (age in 0..2) {
            assertEquals(1.0f, resolveNearbyChatToastSurfaceAlpha(brutalistPack, brutalistLook, age), 0.0001f)
        }
        assertEquals(0.88f, resolveNearbyChatToastSurfaceAlpha(polishedPack, polishedLook, 0), 0.0001f)
        assertEquals(0.72f, resolveNearbyChatToastSurfaceAlpha(polishedPack, polishedLook, 2), 0.0001f)

        val brutalistToastBorder = resolveNearbyChatToastBorder(brutalistPack, brutalistLook, borderAlpha = 0.35f)
        assertNotNull(brutalistToastBorder)
        assertEquals(brutalistLook.controlBorderWidth, brutalistToastBorder!!.width)
        val brutalistToastBorderColor = (brutalistToastBorder.brush as? SolidColor)?.value
        assertNotNull(brutalistToastBorderColor)
        assertEquals(1.0f, brutalistToastBorderColor!!.alpha, 0.0001f)

        val polishedToastBorder = resolveNearbyChatToastBorder(polishedPack, polishedLook, borderAlpha = 0.35f)
        assertNotNull(polishedToastBorder)
        val polishedToastBorderColor = (polishedToastBorder!!.brush as? SolidColor)?.value
        assertNotNull(polishedToastBorderColor)
        assertTrue(
            "Polished toast border alpha should be contrast-clamped in [0.35f, 1.0f], got ${polishedToastBorderColor!!.alpha}",
            polishedToastBorderColor.alpha in 0.35f..1.0f,
        )
        assertTrue(
            "Polished toast border must meet 3.0:1 contrast",
            ColorContrast.compositedContrastRatio(
                polishedToastBorderColor,
                polishedLook.cardContrastSurface,
            ) >= ColorContrast.WCAG_AA_CHROME,
        )

        // Compose render smoke check for Brutalist status banners
        var resumeClicks = 0
        var openMenuClicks = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = brutalistPack,
            ) {
                Column {
                    WorldFrozenBanner(onResume = { resumeClicks++ })
                    WorldQuickTouchBanner(
                        message = "Wooden Chair",
                        onOpenMenu = { openMenuClicks++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_frozen_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_frozen_resume_button").performClick()
        val _ = composeRule.onNodeWithTag("world_quick_touch_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_quick_touch_open_sheet").performClick()
        composeRule.waitForIdle()
        assertEquals(1, resumeClicks)
        assertEquals(1, openMenuClicks)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as kotlinx.coroutines.flow.MutableStateFlow<T>).value = value
    }

    private fun assertRenderedZeroTracking(
        label: String,
        text: String,
        useUnmergedTree: Boolean = false,
    ) {
        val node = composeRule.onNodeWithText(text, useUnmergedTree = useUnmergedTree)
        val _ = node.assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult on $label", action.action?.invoke(layouts) == true)
        assertTrue("Expected non-empty TextLayoutResult on $label", layouts.isNotEmpty())
        assertEquals("$label must render at 0.sp tracking in Brutalist mode", 0.sp, layouts.first().layoutInput.style.letterSpacing)
    }

    @Test
    fun brutalistDisplayAndLabelRolesRenderZeroTrackingInStandardAndLargeType() {
        var largeType by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
                largeTypeEnabled = largeType,
            ) {
                Column {
                    Text(text = "DISPLAY_LARGE_PROBE", style = MaterialTheme.typography.displayLarge)
                    Text(text = "LABEL_LARGE_PROBE", style = MaterialTheme.typography.labelLarge)
                    Text(text = "LABEL_MEDIUM_PROBE", style = MaterialTheme.typography.labelMedium)
                    Text(text = "LABEL_SMALL_PROBE", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        composeRule.waitForIdle()

        assertRenderedZeroTracking("Brutalist standard displayLarge", "DISPLAY_LARGE_PROBE")
        assertRenderedZeroTracking("Brutalist standard labelLarge", "LABEL_LARGE_PROBE")
        assertRenderedZeroTracking("Brutalist standard labelMedium", "LABEL_MEDIUM_PROBE")
        assertRenderedZeroTracking("Brutalist standard labelSmall", "LABEL_SMALL_PROBE")

        composeRule.runOnUiThread { largeType = true }
        composeRule.waitForIdle()

        assertRenderedZeroTracking("Brutalist largeType displayLarge", "DISPLAY_LARGE_PROBE")
        assertRenderedZeroTracking("Brutalist largeType labelLarge", "LABEL_LARGE_PROBE")
        assertRenderedZeroTracking("Brutalist largeType labelMedium", "LABEL_MEDIUM_PROBE")
        assertRenderedZeroTracking("Brutalist largeType labelSmall", "LABEL_SMALL_PROBE")
    }

    @Test
    fun brutalistSharedOverlaysInheritZeroTracking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val alert = NotificationRecord(
            id = "brutalist-alert:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Brutalist Alert",
            subtitle = "Estate",
            body = "Verify dialog category header zero tracking.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )
        val expectedDialogCategory = app.getString(R.string.system_dialog_category_simulator_alert)
            .uppercase(Locale.getDefault())
        val expectedCancelLabel = app.getString(FeatureWorldToolsR.string.world_radial_pie_cancel)
        val expectedFeeQuoteHeader = app.getString(R.string.commerce_upload_server_fee_quote)
        val expectedTouchSliceLabel = slices.first { it.action == RadialPieAction.TOUCH }.label

        setSessionFlow(session, "_notifications", listOf(alert))
        setSessionFlow(session, "_offers", emptyList<PendingOffer>())

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = brutalistPack,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.align(Alignment.TopCenter)) {
                            ServerFeeQuoteTray(
                                quoteState = UploadQuoteState.Idle,
                                balanceLinden = 250,
                                payloadReadyForQuote = true,
                                canConfirmUpload = false,
                                hasUploadCap = true,
                                uploading = false,
                                onRequestQuote = {},
                                onConfirmUpload = {},
                                onRefreshBalance = {},
                            )
                            Box(modifier = Modifier.size(360.dp, 360.dp)) {
                                WorldRadialPieMenuContent(
                                    targetName = "Brutalist Crate",
                                    anchorXPx = 180f,
                                    anchorYPx = 180f,
                                    slices = slices,
                                    onSelectAction = {},
                                    onMoreActions = {},
                                    onDismiss = {},
                                )
                            }
                        }
                        SystemDialogSheetHost(
                            host = host,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            assertRenderedZeroTracking(
                label = "SystemDialogSheetHost category header",
                text = expectedDialogCategory,
            )
            assertRenderedZeroTracking(
                label = "WorldRadialPieMenu radial slice label",
                text = expectedTouchSliceLabel,
                useUnmergedTree = true,
            )
            assertRenderedZeroTracking(
                label = "WorldRadialPieMenu cancel hub label",
                text = expectedCancelLabel,
                useUnmergedTree = true,
            )
            assertRenderedZeroTracking(
                label = "ServerFeeQuoteTray fee quote header",
                text = expectedFeeQuoteHeader,
            )
        } finally {
            setSessionFlow(session, "_notifications", emptyList<NotificationRecord>())
            setSessionFlow(session, "_offers", emptyList<PendingOffer>())
        }
    }

    @Test
    fun lookAwareHudOverlaySurfaceAndBorderHelpersEnforceBrutalistOpaqueBoxContract() {
        val palette = Palettes.ALL.first()

        val brutalistCs = buildLinkpointColorScheme(palette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(palette, brutalistPack)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistCs, brutalistExtra)

        val liquidGlassPack = LayoutPacks.LIQUID_GLASS
        val lgCs = buildLinkpointColorScheme(palette, liquidGlassPack)
        val lgExtra = buildLinkpointExtraColors(palette, liquidGlassPack)
        val lgLook = LookResolver.resolve(liquidGlassPack, lgCs, lgExtra)

        val skeuoPack = LayoutPacks.SKEUOMORPH
        val skeuoCs = buildLinkpointColorScheme(palette, skeuoPack)
        val skeuoExtra = buildLinkpointExtraColors(palette, skeuoPack)
        val skeuoLook = LookResolver.resolve(skeuoPack, skeuoCs, skeuoExtra)

        // ColorScheme.hudOverlaySurface(look) & hudOverlayBorderColor(look)
        assertEquals(1.0f, brutalistCs.hudOverlaySurface(brutalistLook).alpha, 0.005f)
        assertEquals(1.0f, brutalistCs.hudOverlayBorderColor(brutalistLook).alpha, 0.005f)
        assertEquals(1.0f, brutalistCs.hudOverlayBorderColor(brutalistLook, brutalistCs.tertiary).alpha, 0.005f)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, lgCs.hudOverlaySurface(lgLook).alpha, 0.005f)
        val lgOverlayBorder = lgCs.hudOverlayBorderColor(lgLook)
        assertTrue(
            "Liquid Glass hudOverlayBorderColor alpha ${lgOverlayBorder.alpha} must stay in [${lgLook.hudOverlayBorderAlpha}, 1.0f]",
            lgOverlayBorder.alpha in (lgLook.hudOverlayBorderAlpha - 0.0001f)..1.0f,
        )
        val lgOverlaySurface = lgCs.hudOverlaySurface(lgLook)
        assertTrue(
            "Liquid Glass hudOverlayBorderColor must meet 3.0:1 composited contrast over black backdrop",
            ColorContrast.compositedContrastRatio(
                lgOverlayBorder,
                ColorContrast.compositeOver(lgOverlaySurface, Color.Black),
            ) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Liquid Glass hudOverlayBorderColor must meet 3.0:1 composited contrast over white backdrop",
            ColorContrast.compositedContrastRatio(
                lgOverlayBorder,
                ColorContrast.compositeOver(lgOverlaySurface, Color.White),
            ) >= ColorContrast.WCAG_AA_CHROME,
        )

        // NotificationCenterUi floating bell
        val brutalistBell = resolveNotificationBellFloatingColors(brutalistCs, brutalistLook, hasCaution = false)
        assertEquals(1.0f, brutalistBell.container.alpha, 0.005f)
        val lgBell = resolveNotificationBellFloatingColors(lgCs, lgLook, hasCaution = false)
        assertEquals(HUD_OVERLAY_SURFACE_ALPHA, lgBell.container.alpha, 0.005f)

        // ViewportHoverTooltipOverlay & MinimapResidentCalloutChrome
        val brutalistTooltip = resolveViewportHoverTooltipFrameStyle(brutalistPack, brutalistLook, brutalistCs)
        assertEquals(1.0f, brutalistTooltip.fillColor.alpha, 0.005f)
        assertEquals(1.0f, brutalistTooltip.borderColor.alpha, 0.005f)
        assertEquals(0.dp, brutalistTooltip.cornerSizeDp)
        val brutalistCallout = resolveMinimapResidentCalloutChrome(brutalistPack, brutalistLook, brutalistCs)
        assertEquals(1.0f, brutalistCallout.containerColor.alpha, 0.005f)
        assertEquals(1.0f, (requireNotNull(brutalistCallout.border).brush as? SolidColor)?.value?.alpha ?: 0f, 0.005f)

        // WorldRadialPieMenu button borders
        val brutalistPieBorder = requireNotNull(
            resolveRadialPieButtonBorder(
                look = brutalistLook,
                fallbackColor = brutalistCs.hudOverlayBorderColor(brutalistLook),
            ),
        )
        assertEquals(1.dp, brutalistPieBorder.width)
        assertEquals(1.0f, (brutalistPieBorder.brush as? SolidColor)?.value?.alpha ?: 0f, 0.005f)

        // NearbyChatOverlayStrip surface alpha, border, and compact listSpacing (4.dp)
        assertEquals(4.dp, brutalistLook.densityTokens.listSpacing)
        assertEquals(1.0f, resolveNearbyChatToastSurfaceAlpha(brutalistPack, brutalistLook, ageFromNewest = 2), 0.005f)
        assertEquals(0.72f, resolveNearbyChatToastSurfaceAlpha(liquidGlassPack, lgLook, ageFromNewest = 2), 0.005f)
        assertEquals(0.80f, resolveNearbyChatToastSurfaceAlpha(skeuoPack, skeuoLook, ageFromNewest = 2), 0.005f)

        val brutalistToastBorder = requireNotNull(
            resolveNearbyChatToastBorder(brutalistPack, brutalistLook, borderAlpha = 0.35f),
        )
        assertEquals(brutalistLook.controlBorderWidth, brutalistToastBorder.width)
        assertEquals(1.0f, (brutalistToastBorder.brush as? SolidColor)?.value?.alpha ?: 0f, 0.005f)

        val lgToastBorder = requireNotNull(
            resolveNearbyChatToastBorder(liquidGlassPack, lgLook, borderAlpha = 0.35f),
        )
        val lgToastBorderColor = requireNotNull((lgToastBorder.brush as? SolidColor)?.value)
        assertTrue(
            "Non-Brutalist toast border alpha must be clamped into [0.35f, 1.0f], got ${lgToastBorderColor.alpha}",
            lgToastBorderColor.alpha in 0.35f..1.0f,
        )
        assertTrue(
            "Non-Brutalist toast border must meet 3.0:1 contrast",
            ColorContrast.compositedContrastRatio(lgToastBorderColor, lgLook.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
        )
    }

    @Test
    fun desktopChromeContract_enforcesSharpZeroRadiusZeroShadowAcrossAllPaletteCornerStyles() {
        val representativeByStyle = listOf(
            DesktopCornerStyle.SHARP,
            DesktopCornerStyle.ROUNDED,
            DesktopCornerStyle.PILL,
            DesktopCornerStyle.QUIET,
        ).map { style ->
            style to Palettes.ALL.first { it.desktopAdaptation?.windowChrome?.cornerStyle == style }
        }

        for ((style, palette) in representativeByStyle) {
            val cs = buildLinkpointColorScheme(palette, brutalistPack)
            val extra = buildLinkpointExtraColors(palette, brutalistPack, cs)
            val look = LookResolver.resolve(
                layout = brutalistPack,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val tag = "Brutalist/${palette.key} ($style)"
            val da = look.desktopAdaptation

            assertEquals("$tag desktopAdaptation must match pack override", brutalistPack.desktopAdaptation, da)
            assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, da.windowChrome.cornerStyle)
            assertEquals("$tag headerStyle", DesktopHeaderStyle.FLAT, da.windowChrome.headerStyle)
            assertEquals("$tag panelRadius", 0.dp, da.windowChrome.panelRadius)
            assertEquals("$tag controlRadius", 0.dp, da.windowChrome.controlRadius)
            assertEquals("$tag borderWidth", 1.dp, da.windowChrome.borderWidth)
            assertFalse("$tag windowChrome shadow disabled", da.windowChrome.shadow.enabled)
            assertEquals("$tag menuBar letterSpacingEm", 0.0f, da.menuBar.letterSpacingEm, 0.0001f)
            assertEquals("$tag menuBar textTransform", DesktopTextTransform.UPPERCASE, da.menuBar.textTransform)
            assertEquals("$tag menuBar dropdownRadius", 0.dp, da.menuBar.dropdownRadius)
            assertFalse("$tag menuBar dropdownShadow disabled", da.menuBar.dropdownShadow.enabled)
            assertEquals("$tag taskbar buttonRadius", 0.dp, da.taskbar.buttonRadius)
            assertEquals("$tag taskbar quickChatBorderRadius", 0.dp, da.taskbar.quickChatBorderRadius)
            assertEquals("$tag cameraHud panelRadius", 0.dp, da.cameraHud.panelRadius)
            assertEquals("$tag cameraHud buttonRadius", 0.dp, da.cameraHud.buttonRadius)
            assertFalse("$tag cameraHud shadow disabled", da.cameraHud.shadow.enabled)
            assertEquals("$tag sweep titleCapRadius", 0.dp, da.sweep.titleCapRadius)
            assertFalse("$tag sweep showElbowBar", da.sweep.showElbowBar)

            val menuChrome = LookResolver.resolveDesktopMenuBarChrome(da)
            assertEquals("$tag menu controlShape", RectangleShape, menuChrome.controlShape)
            assertEquals("$tag menu dropdownShape", RectangleShape, menuChrome.dropdownShape)
            assertEquals("$tag menu dropdownShadowElevation", 0.dp, menuChrome.dropdownShadowElevation)
            assertTrue("$tag menu height >= 24.dp", menuChrome.height >= 24.dp)

            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(da)
            assertEquals("$tag taskbar buttonShape", RectangleShape, taskbarChrome.buttonShape)
            assertEquals("$tag taskbar quickChatShape", RectangleShape, taskbarChrome.quickChatShape)
            assertTrue("$tag taskbar height >= 24.dp", taskbarChrome.height >= 24.dp)

            val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = da,
                flatOverlayChrome = look.flatOverlayChrome,
            )
            assertEquals("$tag cameraHud panelShape", RectangleShape, hudChrome.panelShape)
            assertEquals("$tag cameraHud buttonShape", RectangleShape, hudChrome.buttonShape)
            assertEquals("$tag cameraHud shadowElevation", 0.dp, hudChrome.shadowElevation)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val floater = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val stateTag = "$tag active=$isActive shaded=$isShaded"
                    assertEquals("$stateTag shape", RectangleShape, floater.shape)
                    assertEquals("$stateTag actionButtonShape", RectangleShape, floater.actionButtonShape)
                    assertEquals("$stateTag borderWidth", 1.dp, floater.borderWidth)
                    assertEquals("$stateTag titleLetterSpacingEm", 0.0f, floater.titleLetterSpacingEm, 0.0001f)
                    assertEquals("$stateTag elevation", 0.dp, floater.elevation)
                    assertFalse("$stateTag shadow disabled", floater.shadow.enabled)
                    assertTrue("$stateTag actionButtonSize >= 24.dp", floater.actionButtonSize >= 24.dp)
                    assertTrue(
                        "$stateTag titleBarForeground WCAG AA text contrast",
                        ColorContrast.contrastRatio(floater.titleBarForeground, floater.titleBarBackground) >= ColorContrast.WCAG_AA_TEXT,
                    )
                    val borderColor = requireNotNull((floater.border?.brush as? SolidColor)?.value)
                    assertTrue(
                        "$stateTag floater border WCAG AA chrome contrast",
                        ColorContrast.contrastRatio(borderColor, floater.windowSurface) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }
        }
    }

    @Test
    fun brutalistHudViewportAndMapOverlaysResolveOpaqueAlphaAndBorders() {
        val palette = Palettes.ALL.first()

        // Brutalist look tokens
        val brutalistScheme = buildLinkpointColorScheme(palette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(palette, brutalistPack)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistScheme, brutalistExtra)
        val brutalistMapPalette = brutalistExtra.mapCartographicPalette()

        // 1. Floating MasterAudioMuteColors: 1.0f alpha in Brutalist, 0.95f in non-Brutalist
        for (muted in listOf(false, true)) {
            val brutalistMute = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
                muted = muted,
                surface = brutalistScheme.surface,
                surfaceContainer = brutalistScheme.surfaceContainerHigh,
                primary = brutalistScheme.primary,
                primaryContainer = brutalistScheme.primaryContainer,
                onPrimaryContainer = brutalistScheme.onPrimaryContainer,
                onSurfaceVariant = brutalistScheme.onSurfaceVariant,
                error = brutalistScheme.error,
                outlineVariant = brutalistScheme.outlineVariant,
                tonalFloating = true,
                overlaySurfaceAlpha = brutalistLook.hudOverlaySurfaceAlpha,
            )
            assertEquals(
                "Brutalist floating MasterAudioMuteColors (muted=$muted) must be opaque",
                1.0f,
                brutalistMute.containerColor.alpha,
                0.0001f,
            )

            // Backwards-compatible default parameter keeps HUD_OVERLAY_SURFACE_ALPHA (0.95f)
            val defaultMute = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
                muted = muted,
                surface = brutalistScheme.surface,
                surfaceContainer = brutalistScheme.surfaceContainerHigh,
                primary = brutalistScheme.primary,
                primaryContainer = brutalistScheme.primaryContainer,
                onPrimaryContainer = brutalistScheme.onPrimaryContainer,
                onSurfaceVariant = brutalistScheme.onSurfaceVariant,
                error = brutalistScheme.error,
                outlineVariant = brutalistScheme.outlineVariant,
                tonalFloating = true,
            )
            assertEquals(
                "Default overlaySurfaceAlpha must preserve HUD_OVERLAY_SURFACE_ALPHA (muted=$muted)",
                HUD_OVERLAY_SURFACE_ALPHA,
                defaultMute.containerColor.alpha,
                0.005f,
            )
        }

        // 2. ViewportOverlayScrimColors: 1.0f for all scrim/pill tokens in Brutalist, 0.0f feather
        val brutalistScrims = resolveViewportOverlayScrimColors(
            colorScheme = brutalistScheme,
            extra = brutalistExtra,
            look = brutalistLook,
        )
        assertEquals(1.0f, brutalistScrims.topScrimStrong.alpha, 0.0001f)
        assertEquals(1.0f, brutalistScrims.topScrimControl.alpha, 0.0001f)
        assertEquals(1.0f, brutalistScrims.bottomScrimControl.alpha, 0.0001f)
        assertEquals(1.0f, brutalistScrims.bottomScrimStrong.alpha, 0.0001f)
        assertEquals(1.0f, brutalistScrims.glassPillContainer.alpha, 0.0001f)
        assertEquals(0.0f, brutalistScrims.scrimFeather.alpha, 0.0001f)

        // 3. MapScreen badges (World Map tile region labels and Mini-Map North badge): 1.0f in Brutalist
        val brutalistMapBadge = resolveMapBadgeScrimColor(brutalistMapPalette.overlayScrim, brutalistLook)
        assertEquals(1.0f, brutalistMapBadge.alpha, 0.0001f)

        // 4. ParcelAdminScreen North badge: 1.0f alpha, sharp look.chipShape, 1dp default Brutalist border
        val brutalistParcelBadge = resolveParcelNorthBadgeStyle(brutalistScheme, brutalistLook)
        assertEquals(1.0f, brutalistParcelBadge.containerColor.alpha, 0.0001f)
        assertEquals(RectangleShape, brutalistParcelBadge.shape)
        assertEquals(brutalistLook.chipShape, brutalistParcelBadge.shape)
        assertTrue("Brutalist Parcel Admin North badge must enable default border", brutalistParcelBadge.useDefaultBorder)
        assertEquals(1.dp, requireNotNull(brutalistLook.cardBorder).width)

        // Non-Brutalist parity: Liquid Glass retains existing translucent overlay alphas and borderless Parcel badge
        val lgPack = LayoutPacks.LIQUID_GLASS
        val lgScheme = buildLinkpointColorScheme(palette, lgPack)
        val lgExtra = buildLinkpointExtraColors(palette, lgPack)
        val lgLook = LookResolver.resolve(lgPack, lgScheme, lgExtra)
        val lgMapPalette = lgExtra.mapCartographicPalette()

        for (muted in listOf(false, true)) {
            val lgMute = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
                muted = muted,
                surface = lgScheme.surface,
                surfaceContainer = lgScheme.surfaceContainerHigh,
                primary = lgScheme.primary,
                primaryContainer = lgScheme.primaryContainer,
                onPrimaryContainer = lgScheme.onPrimaryContainer,
                onSurfaceVariant = lgScheme.onSurfaceVariant,
                error = lgScheme.error,
                outlineVariant = lgScheme.outlineVariant,
                tonalFloating = true,
                overlaySurfaceAlpha = lgLook.hudOverlaySurfaceAlpha,
            )
            assertEquals(HUD_OVERLAY_SURFACE_ALPHA, lgMute.containerColor.alpha, 0.005f)
        }

        val lgScrims = resolveViewportOverlayScrimColors(lgScheme, lgExtra, lgLook)
        assertEquals(VIEWPORT_OVERLAY_TOP_SCRIM_STRONG_ALPHA, lgScrims.topScrimStrong.alpha, 0.005f)
        assertEquals(VIEWPORT_OVERLAY_TOP_SCRIM_CONTROL_ALPHA, lgScrims.topScrimControl.alpha, 0.005f)
        assertEquals(VIEWPORT_OVERLAY_BOTTOM_SCRIM_CONTROL_ALPHA, lgScrims.bottomScrimControl.alpha, 0.005f)
        assertEquals(VIEWPORT_OVERLAY_BOTTOM_SCRIM_STRONG_ALPHA, lgScrims.bottomScrimStrong.alpha, 0.005f)
        assertEquals(VIEWPORT_OVERLAY_GLASS_PILL_ALPHA, lgScrims.glassPillContainer.alpha, 0.005f)
        assertEquals(0.0f, lgScrims.scrimFeather.alpha, 0.0001f)

        val lgMapBadge = resolveMapBadgeScrimColor(lgMapPalette.overlayScrim, lgLook)
        assertEquals(MAP_LABEL_SCRIM_ALPHA, lgMapBadge.alpha, 0.005f)

        val lgParcelBadge = resolveParcelNorthBadgeStyle(lgScheme, lgLook)
        assertEquals(PARCEL_NORTH_BADGE_TRANSLUCENT_ALPHA, lgParcelBadge.containerColor.alpha, 0.005f)
        assertEquals(lgLook.chipShape, lgParcelBadge.shape)
        assertFalse("Non-Brutalist Parcel Admin North badge keeps borderless default", lgParcelBadge.useDefaultBorder)

        // Compose runtime verification: floating MasterAudioMuteButton renders and toggles in Brutalist mode
        var mutedState by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = brutalistPack) {
                MasterAudioMuteButton(
                    muted = mutedState,
                    onToggle = { mutedState = !mutedState },
                    tonalFloating = true,
                    modifier = Modifier.testTag("brutalist_floating_mute"),
                )
            }
        }
        val muteNode = composeRule.onNodeWithTag("brutalist_floating_mute")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = muteNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Expected Brutalist floating MasterAudioMuteButton click to toggle muted state", mutedState)
    }

    private fun extractSubtreeBorderWidthsDp(rootLayoutInfo: LayoutInfo): List<Dp> {
        val widths = mutableListOf<Dp>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            for (info in current.getModifierInfo()) {
                val modifier = info.modifier
                if (!modifier.javaClass.name.contains("BorderModifier")) continue
                val widthField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                    .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                    .firstOrNull()
                val widthDp = widthField?.let { field ->
                    field.isAccessible = true
                    when (val value = field.get(modifier)) {
                        is Dp -> value
                        is Float -> value.dp
                        else -> null
                    }
                }
                if (widthDp != null) {
                    widths.add(widthDp)
                }
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return widths
    }

    @Test
    fun activeChatTranscriptRows_lockWireframePacksTo1dpAndPreserveNonWireframe2dp() {
        val palette = Palettes.ALL.first()
        val wireframePacks = listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL)
        for (pack in wireframePacks) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val alertStyle = KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = extra.warn,
                baseSurface = cs.surfaceContainer,
                onSurface = cs.onSurface,
            )
            val activeSearch = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = cs.surfaceContainer,
                bubbleBorder = cs.outlineVariant,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isActiveSearchMessage = true,
            )
            assertEquals("${pack.key} active search row border width", 1.dp, activeSearch.border?.width)

            val keywordMatch = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = alertStyle.bubbleSurface,
                bubbleBorder = alertStyle.bubbleBorder,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = true,
                isHistorical = false,
                isActiveSearchMessage = false,
            )
            assertEquals("${pack.key} keyword row border width", 1.dp, keywordMatch.border?.width)

            val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
            val hcAlertStyle = KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = hcExtra.warn,
                baseSurface = hcCs.surfaceContainer,
                onSurface = hcCs.onSurface,
            )
            val hcActiveSearch = resolveChatTranscriptRowVisuals(
                look = hcLook,
                colorScheme = hcCs,
                resolvedAlertStyle = hcAlertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isOutgoing = false,
                isActiveSearchMessage = true,
            )
            val hcActiveSearchBorder = requireNotNull(hcActiveSearch.surfaceStyle.border)
            assertEquals("${pack.key} high-contrast active search row border width", 2.dp, hcActiveSearchBorder.width)
            assertTrue(
                "${pack.key} high-contrast active search border contrast < 4.5",
                ColorContrast.compositedContrastRatio(
                    (hcActiveSearchBorder.brush as SolidColor).value,
                    hcCs.background.copy(alpha = 1f),
                ) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )

            val hcKeywordMatch = resolveChatTranscriptRowVisuals(
                look = hcLook,
                colorScheme = hcCs,
                resolvedAlertStyle = hcAlertStyle,
                isKeywordMatch = true,
                isHistorical = false,
                isOutgoing = false,
                isActiveSearchMessage = false,
            )
            val hcKeywordBorder = requireNotNull(hcKeywordMatch.surfaceStyle.border)
            assertEquals("${pack.key} high-contrast keyword row border width", 2.dp, hcKeywordBorder.width)
            assertTrue(
                "${pack.key} high-contrast keyword border contrast < 4.5",
                ColorContrast.compositedContrastRatio(
                    (hcKeywordBorder.brush as SolidColor).value,
                    hcCs.background.copy(alpha = 1f),
                ) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
        }

        val nonWireframePacks = listOf(LayoutPacks.COMPACT, LayoutPacks.LIQUID_GLASS, LayoutPacks.PIP_BOY)
        for (pack in nonWireframePacks) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val alertStyle = KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = extra.warn,
                baseSurface = cs.surfaceContainer,
                onSurface = cs.onSurface,
            )
            val activeSearch = resolveChatTranscriptRowSurfaceStyle(
                look = look,
                colorScheme = cs,
                bubbleBg = cs.surfaceContainer,
                bubbleBorder = cs.outlineVariant,
                resolvedAlertStyle = alertStyle,
                isKeywordMatch = false,
                isHistorical = false,
                isActiveSearchMessage = true,
            )
            assertEquals("${pack.key} active search row border width", 2.dp, activeSearch.border?.width)
            if (look.isCommandPromptChrome) {
                val keywordMatch = resolveChatTranscriptRowSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    bubbleBg = alertStyle.bubbleSurface,
                    bubbleBorder = alertStyle.bubbleBorder,
                    resolvedAlertStyle = alertStyle,
                    isKeywordMatch = true,
                    isHistorical = false,
                    isActiveSearchMessage = false,
                )
                assertEquals("${pack.key} command-prompt keyword row border width", 2.dp, keywordMatch.border?.width)
            }
        }

        val messages = listOf(
            TranscriptMessage(
                id = 501L,
                senderId = null,
                senderHeader = "Operator",
                actionSenderName = "Operator",
                bodyText = "Uplink alert in sector seven.",
                outgoing = false,
                timestampMs = 1_700_000_000_000L,
                isObject = false,
                isHistorical = false,
            ),
        )
        val matcher = KeywordAlertMatcher.compile(
            config = KeywordAlertConfig(
                enabled = true,
                rawKeywords = "uplink",
                watchLocalChat = true,
            ),
        )
        var renderedPack by mutableStateOf(LayoutPacks.TERMINAL)
        var renderedHighContrast by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = renderedPack,
                highContrastOverride = renderedHighContrast,
            ) {
                Column(Modifier.fillMaxSize()) {
                    TranscriptList(
                        messages = messages,
                        emptyMessage = "Empty",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "contract_chat_row_",
                        keywordMatcher = matcher,
                        keywordScope = KeywordAlertScope.LOCAL_CHAT,
                        searchQuery = "sector",
                        activeSearchMatch = TranscriptSearchMatch(
                            messageIndex = 0,
                            messageId = 501L,
                            field = TranscriptSearchField.BODY,
                            occurrenceIndex = 0,
                            start = 16,
                            end = 22,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    PipBoyTerminalLogRow(
                        formattedTime = "12:00",
                        highlightedSender = AnnotatedString("Direct"),
                        senderColor = MaterialTheme.colorScheme.primary,
                        isOutgoing = false,
                        isHistorical = false,
                        isKeywordMatch = true,
                        isActiveSearchMessage = false,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        borderColor = MaterialTheme.colorScheme.secondary,
                        keywordAlertStateA11y = "Alert",
                        messageActionLabel = "Actions",
                        rowTestTag = "contract_direct_log_row",
                        actionsRowTestTag = "contract_direct_log_row_actions",
                        onOpenActions = {},
                    ) {
                        Text("Direct row")
                    }
                }
            }
        }

        assertEquals(
            "Rendered TERMINAL TranscriptList row border width",
            1.dp,
            extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag("contract_chat_row_501").fetchSemanticsNode().layoutInfo,
            ).first(),
        )
        assertEquals(
            "Rendered TERMINAL PipBoyTerminalLogRow border width",
            1.dp,
            extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag("contract_direct_log_row").fetchSemanticsNode().layoutInfo,
            ).first(),
        )

        renderedHighContrast = true
        composeRule.waitForIdle()
        assertEquals(
            "Rendered high-contrast TERMINAL TranscriptList row border width",
            2.dp,
            extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag("contract_chat_row_501").fetchSemanticsNode().layoutInfo,
            ).first(),
        )
        assertEquals(
            "Rendered high-contrast TERMINAL PipBoyTerminalLogRow border width",
            2.dp,
            extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag("contract_direct_log_row").fetchSemanticsNode().layoutInfo,
            ).first(),
        )

        renderedHighContrast = false
        renderedPack = LayoutPacks.PIP_BOY
        composeRule.waitForIdle()
        assertEquals(
            "Rendered standard PIP_BOY TranscriptList row border width",
            2.dp,
            extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag("contract_chat_row_501").fetchSemanticsNode().layoutInfo,
            ).first(),
        )
        assertEquals(
            "Rendered standard PIP_BOY PipBoyTerminalLogRow border width",
            2.dp,
            extractSubtreeBorderWidthsDp(
                composeRule.onNodeWithTag("contract_direct_log_row").fetchSemanticsNode().layoutInfo,
            ).first(),
        )
    }

    @Test
    fun outfitColorSwatches_lockSelectedRingTo1dpInBrutalistPreserve2dpNonWireframeAndKeep05dpHairlines() {
        val selectedPreset = PresetColorSwatch.entries.first()
        val selectedArgb = OutfitColorPalette.toOpaqueArgb(selectedPreset.argb)
        val manualColor = OutfitColorPalette.toOpaqueArgb(PresetColorSwatch.CRIMSON.argb)
        var activePack by mutableStateOf(brutalistPack)
        var showManualDialog by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Column {
                    OutfitColorSwatchFilterBar(
                        selectedColorArgb = selectedArgb,
                        onSelectColorArgb = {},
                        testTagPrefix = "brutalist_test",
                    )
                    OutfitDominantPaletteRow(
                        dominantColors = listOf(selectedArgb),
                        targetColorArgb = null,
                        modifier = Modifier.testTag("brutalist_test_dominant_row"),
                    )
                    if (showManualDialog) {
                        ManualColorSwatchPickerDialog(
                            selectedColorArgb = manualColor,
                            onColorSelected = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        val presetTag = "brutalist_test_color_swatch_${selectedPreset.key}"
        val brutalistPresetWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag(presetTag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Brutalist selected preset swatch must lock borders to 1.dp, got $brutalistPresetWidths",
            brutalistPresetWidths.isNotEmpty() && brutalistPresetWidths.all { it == 1.dp },
        )
        val brutalistDominantWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("brutalist_test_dominant_row", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Brutalist dominant palette dot must preserve 0.5.dp hairline, got $brutalistDominantWidths",
            0.5.dp in brutalistDominantWidths,
        )

        showManualDialog = true
        composeRule.waitForIdle()
        val brutalistManualWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("manual_swatch_option_crimson", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Brutalist selected manual swatch must lock borders to 1.dp, got $brutalistManualWidths",
            brutalistManualWidths.isNotEmpty() && brutalistManualWidths.all { it == 1.dp },
        )

        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val lgPresetWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag(presetTag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Liquid Glass selected preset swatch must preserve 2.dp emphasis ring, got $lgPresetWidths",
            2.dp in lgPresetWidths,
        )
        val lgManualWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("manual_swatch_option_crimson", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Liquid Glass selected manual swatch must preserve 2.dp emphasis ring, got $lgManualWidths",
            2.dp in lgManualWidths,
        )
        val lgDominantWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("brutalist_test_dominant_row", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Liquid Glass dominant palette dot must preserve 0.5.dp hairline, got $lgDominantWidths",
            0.5.dp in lgDominantWidths,
        )
    }

    @Test
    fun imComposePresenceDot_locksTo1dpInBrutalistAndPreserves2dpInLiquidGlass() {
        val host = testHost()
        val friendId = UUID.randomUUID()
        val friendsField = ViewerSession::class.java.getDeclaredField("_friends")
        friendsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (friendsField.get(host.session) as MutableStateFlow<List<Friend>>).value = listOf(
            Friend(
                id = friendId,
                name = "Presence Tester",
                online = true,
                rightsGiven = FriendRights.ONLINE,
                rightsHas = FriendRights.ONLINE,
            ),
        )
        var activePack by mutableStateOf(brutalistPack)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ImComposeResidentSheet(
                    host = host,
                    isConnected = false,
                    onSelectResident = { _, _ -> },
                    onDismiss = {},
                )
            }
        }

        val dotTag = "im_compose_online_dot_$friendId"
        val brutalistDotWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag(dotTag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertEquals(listOf(1.dp), brutalistDotWidths)

        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val lgDotWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag(dotTag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertEquals(listOf(2.dp), lgDotWidths)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun roleplayActivePersonaCard_locksTo1dpInBrutalistAndPreserves15dpInLiquidGlass() {
        val host = testHost()
        establishRoleplayScope(host, UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-444444444444"))
        val persona = RoleplayPersona(
            id = "brutalist-test-persona",
            displayName = "Grid Runner",
        )
        host.saveRoleplayPersona(persona)
        host.activateRoleplayPersona(persona)
        assertTrue(persona in host.roleplayPersonas.value)
        assertEquals(persona.id, host.activeRoleplayPersonaId.value)
        var activePack by mutableStateOf(brutalistPack)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                PersonaStudioSheet(
                    host = host,
                    onOpenIcLogExport = {},
                    onDismiss = {},
                )
            }
        }

        val cardTag = "persona_card_${persona.id}"
        val brutalistCardWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag(cardTag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Brutalist active PersonaCard must lock border to 1.dp, got $brutalistCardWidths",
            1.dp in brutalistCardWidths && brutalistCardWidths.all { it <= 1.dp },
        )

        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val lgCardWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag(cardTag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Liquid Glass active PersonaCard must preserve 1.5.dp border, got $lgCardWidths",
            1.5.dp in lgCardWidths,
        )
    }

    @Test
    fun accountHubPresenceDots_lockTo1dpInBrutalistAndPreserve15dpInLiquidGlass() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val host = testHost()
        var activePack by mutableStateOf(brutalistPack)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Row {
                    HeaderActionIcons(
                        balance = "L$1,250",
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        host = host,
                        forceCollapseSecondary = false,
                    )
                }
            }
        }

        val brutalistTopBarDotWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("topbar_account_hub_button", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Brutalist topbar Account Hub presence dot must lock border to 1.dp, got $brutalistTopBarDotWidths",
            1.dp in brutalistTopBarDotWidths && brutalistTopBarDotWidths.all { it <= 1.dp },
        )

        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val brutalistSheetWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("account_hub_sheet", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Brutalist Account Hub sheet presence dot must lock borders to 1.dp, got $brutalistSheetWidths",
            1.dp in brutalistSheetWidths && brutalistSheetWidths.all { it <= 1.dp },
        )

        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val lgTopBarDotWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("topbar_account_hub_button", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Liquid Glass topbar Account Hub presence dot must preserve 1.5.dp border, got $lgTopBarDotWidths",
            1.5.dp in lgTopBarDotWidths,
        )
        val lgSheetWidths = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("account_hub_sheet", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Liquid Glass Account Hub sheet presence dot must preserve 1.5.dp border, got $lgSheetWidths",
            1.5.dp in lgSheetWidths,
        )
    }

    private fun collectSubtreeLayoutInfos(rootLayoutInfo: LayoutInfo): List<LayoutInfo> {
        val nodes = mutableListOf<LayoutInfo>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(rootLayoutInfo)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            nodes.add(current)
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = childrenMethod?.let { runCatching { it.invoke(current) as? List<*> }.getOrNull() }.orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return nodes
    }

    private fun readFieldValue(target: Any, fieldName: String): Any? {
        val field = generateSequence<Class<*>>(target.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField(fieldName) }.getOrNull() }
            .firstOrNull()
            ?: return null
        field.isAccessible = true
        return field.get(target)
    }

    private fun extractSubtreeBorderShapes(rootLayoutInfo: LayoutInfo): List<Shape> = collectSubtreeLayoutInfos(rootLayoutInfo).flatMap { layoutInfo ->
        layoutInfo.getModifierInfo().mapNotNull { info ->
            val modifier = info.modifier
            if (!modifier.javaClass.name.contains("BorderModifier")) return@mapNotNull null
            readFieldValue(modifier, "shape") as? Shape
        }
    }

    private fun extractSubtreeBorderAlphas(rootLayoutInfo: LayoutInfo): List<Float> = collectSubtreeLayoutInfos(rootLayoutInfo).flatMap { layoutInfo ->
        layoutInfo.getModifierInfo().mapNotNull { info ->
            val modifier = info.modifier
            if (!modifier.javaClass.name.contains("BorderModifier")) return@mapNotNull null
            val brush = readFieldValue(modifier, "brush") as? SolidColor ?: return@mapNotNull null
            brush.value.alpha
        }
    }

    private fun extractSubtreeNonTransparentBackgroundAlphas(rootLayoutInfo: LayoutInfo): List<Float> = collectSubtreeLayoutInfos(rootLayoutInfo).flatMap { layoutInfo ->
        layoutInfo.getModifierInfo().mapNotNull { info ->
            val modifier = info.modifier
            if (!modifier.javaClass.name.contains("Background")) return@mapNotNull null
            val rawColor = readFieldValue(modifier, "color") ?: return@mapNotNull null
            val color = when (rawColor) {
                is Color -> rawColor
                is Long -> Color(rawColor.toULong())
                else -> null
            } ?: return@mapNotNull null
            if (color == Color.Transparent || color == Color.Unspecified) null else color.alpha
        }
    }

    @Test
    fun terrainSculptStudio_honorsBrutalistSharpShapesOpaqueFillsBordersAndBlockSliders() {
        var activePack by mutableStateOf(brutalistPack)
        var showBlocked by mutableStateOf(false)
        var observedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                observedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    TerrainSculptTopStatusPill(
                        elevationMeters = 24.5f,
                        lockedHeightMeters = null,
                        stylusPressure = 0.6f,
                        strengthFraction = 0.5f,
                        canTerraform = !showBlocked,
                        regionBlocksTerraform = showBlocked,
                        isConnected = true,
                        undoFeedback = "Undo sent",
                        onUndo = {},
                        onClose = {},
                    )
                    TerrainSculptDockedPanel(
                        action = TerraformAction.RAISE,
                        brushSize = 1,
                        radiusMeters = 4.0f,
                        strengthFraction = 0.5f,
                        cameraMode = false,
                        sampleMode = false,
                        lockedHeightMeters = null,
                        canTerraform = !showBlocked,
                        regionBlocksTerraform = showBlocked,
                        onSelectAction = {},
                        onSelectBrushSize = {},
                        onRadiusChange = {},
                        onStrengthChange = {},
                        onCameraModeChange = {},
                        onToggleSampleMode = {},
                        onClearLockedHeight = {},
                        onHaptic = {},
                    )
                }
            }
        }

        val brutalistLook = requireNotNull(observedLook)
        assertEquals(SliderThumbStyle.BRUTALIST_BLOCK, brutalistLook.controlProfile.sliderThumbStyle)
        assertEquals(RectangleShape, brutalistLook.panelShape)
        assertEquals(RectangleShape, brutalistLook.badgeShape)
        assertEquals(RectangleShape, brutalistLook.buttonShape)
        assertEquals(RectangleShape, brutalistLook.cardShape)
        assertEquals(RectangleShape, brutalistLook.segShape)
        assertEquals(RectangleShape, brutalistLook.statusDotShape)

        val topPillInfo = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container", useUnmergedTree = true)
            .fetchSemanticsNode().layoutInfo
        val dockedPanelInfo = composeRule.onNodeWithTag("terrain_sculpt_docked_panel", useUnmergedTree = true)
            .fetchSemanticsNode().layoutInfo

        val topShapes = extractSubtreeBorderShapes(topPillInfo)
        val dockedShapes = extractSubtreeBorderShapes(dockedPanelInfo)
        assertTrue("Expected Brutalist top pill border shapes to be non-empty", topShapes.isNotEmpty())
        assertTrue(
            "Brutalist top pill must use RectangleShape everywhere, got $topShapes",
            topShapes.all { it == RectangleShape },
        )
        assertTrue("Expected Brutalist docked panel border shapes to be non-empty", dockedShapes.isNotEmpty())
        assertTrue(
            "Brutalist docked panel must use RectangleShape everywhere, got $dockedShapes",
            dockedShapes.all { it == RectangleShape },
        )

        val topBorderWidths = extractSubtreeBorderWidthsDp(topPillInfo)
        val dockedBorderWidths = extractSubtreeBorderWidthsDp(dockedPanelInfo)
        assertTrue("Expected Brutalist top pill borders to be 1.dp, got $topBorderWidths", topBorderWidths.isNotEmpty() && topBorderWidths.all { it == 1.dp })
        assertTrue("Expected Brutalist docked panel borders to be 1.dp, got $dockedBorderWidths", dockedBorderWidths.isNotEmpty() && dockedBorderWidths.all { it == 1.dp })

        val topBorderAlphas = extractSubtreeBorderAlphas(topPillInfo)
        val dockedBorderAlphas = extractSubtreeBorderAlphas(dockedPanelInfo)
        assertTrue("Expected opaque 1.0f Brutalist top pill borders, got $topBorderAlphas", topBorderAlphas.isNotEmpty() && topBorderAlphas.all { it >= 0.999f })
        assertTrue("Expected opaque 1.0f Brutalist docked panel borders, got $dockedBorderAlphas", dockedBorderAlphas.isNotEmpty() && dockedBorderAlphas.all { it >= 0.999f })

        val topBgAlphas = extractSubtreeNonTransparentBackgroundAlphas(topPillInfo)
        val dockedBgAlphas = extractSubtreeNonTransparentBackgroundAlphas(dockedPanelInfo)
        assertTrue("Expected opaque 1.0f Brutalist top pill fills, got $topBgAlphas", topBgAlphas.isNotEmpty() && topBgAlphas.all { it >= 0.999f })
        assertTrue("Expected opaque 1.0f Brutalist docked panel fills, got $dockedBgAlphas", dockedBgAlphas.isNotEmpty() && dockedBgAlphas.all { it >= 0.999f })

        // Verify both sliders render through ThemedSlider/SkinSlider with Brutalist block thumb border (1.dp RectangleShape)
        for (sliderTag in listOf("terrain_sculpt_radius_slider", "terrain_sculpt_strength_slider")) {
            val sliderInfo = composeRule.onNodeWithTag(sliderTag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo
            val sliderShapes = extractSubtreeBorderShapes(sliderInfo)
            val sliderWidths = extractSubtreeBorderWidthsDp(sliderInfo)
            assertTrue(
                "Brutalist $sliderTag must render ThemedSlider/SkinSlider block thumb with RectangleShape border, got $sliderShapes",
                sliderShapes.isNotEmpty() && sliderShapes.all { it == RectangleShape },
            )
            assertTrue(
                "Brutalist $sliderTag thumb border must be 1.dp, got $sliderWidths",
                sliderWidths.isNotEmpty() && sliderWidths.all { it == 1.dp },
            )
        }

        // Verify blocked parcel/region state also stays sharp and opaque in Brutalist mode
        showBlocked = true
        composeRule.waitForIdle()
        val blockedPillInfo = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container", useUnmergedTree = true)
            .fetchSemanticsNode().layoutInfo
        val blockedShapes = extractSubtreeBorderShapes(blockedPillInfo)
        val blockedBgAlphas = extractSubtreeNonTransparentBackgroundAlphas(blockedPillInfo)
        val blockedBorderAlphas = extractSubtreeBorderAlphas(blockedPillInfo)
        assertTrue("Blocked Brutalist pill must use RectangleShape, got $blockedShapes", blockedShapes.isNotEmpty() && blockedShapes.all { it == RectangleShape })
        assertTrue("Blocked Brutalist pill must use 1.0f opaque fills, got $blockedBgAlphas", blockedBgAlphas.isNotEmpty() && blockedBgAlphas.all { it >= 0.999f })
        assertTrue("Blocked Brutalist pill must use 1.0f opaque borders, got $blockedBorderAlphas", blockedBorderAlphas.isNotEmpty() && blockedBorderAlphas.all { it >= 0.999f })

        // Switching to Liquid Glass adapts borders and shapes away from Brutalist 1.dp/RectangleShape
        showBlocked = false
        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val lgTopInfo = composeRule.onNodeWithTag("terrain_sculpt_top_pill_container", useUnmergedTree = true)
            .fetchSemanticsNode().layoutInfo
        val lgTopWidths = extractSubtreeBorderWidthsDp(lgTopInfo)
        assertTrue(
            "Liquid Glass top pill must adapt to look.hudOverlayBorderWidth (1.5.dp), got $lgTopWidths",
            1.5.dp in lgTopWidths,
        )
    }

    private fun extractSubtreeModifiers(rootLayoutInfo: LayoutInfo): List<Modifier> = collectSubtreeLayoutInfos(rootLayoutInfo).flatMap { layoutInfo ->
        layoutInfo.getModifierInfo().map { it.modifier }
    }

    private fun extractBackgroundBrushes(modifiers: List<Modifier>): List<Brush> = modifiers.mapNotNull { modifier ->
        if (!modifier.javaClass.name.contains("Background")) return@mapNotNull null
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
            .firstOrNull()
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Brush
            }
    }

    private fun extractBackgroundColors(modifiers: List<Modifier>): List<Color> = modifiers.mapNotNull { modifier ->
        if (!modifier.javaClass.name.contains("Background")) return@mapNotNull null
        val brush = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("brush") }.getOrNull() }
            .firstOrNull()
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Brush
            }
        if (brush != null) return@mapNotNull null
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
            .firstOrNull()
            ?.let { field ->
                field.isAccessible = true
                when (val raw = field.get(modifier)) {
                    is Color -> raw
                    is Long -> Color(raw.toULong())
                    else -> null
                }
            }
            ?.takeIf { it != Color.Unspecified }
    }

    private fun hasDrawWithContentModifier(modifiers: List<Modifier>): Boolean = modifiers.any { it.javaClass.name.contains("DrawWithContent") }

    @Test
    fun brutalistCompactNavBar_usesOpaqueOverflowGuttersWithHardEdgeRuleInsteadOfGradient() {
        val palette = Palettes.ALL.first()
        val brutalistScheme = buildLinkpointColorScheme(palette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(palette)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistScheme, brutalistExtra)
        var activePack by mutableStateOf(brutalistPack)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = palette,
                    layout = activePack,
                ) {
                    Box(modifier = Modifier.size(width = 240.dp, height = 640.dp)) {
                        AdaptiveCompactNavBar(
                            forceScroll = true,
                            availableWidthDp = 240.dp,
                            overflowFadeColor = MaterialTheme.colorScheme.surface,
                        ) {
                            NavDestination.COMPACT_ITEMS.forEach { dest ->
                                Box(
                                    modifier = Modifier
                                        .adaptiveItemModifier(selected = dest == NavDestination.CHAT, minScrollItemWidth = 72.dp)
                                        .testTag("compact_overflow_tab_${dest.testTagKey}"),
                                ) {
                                    Text(dest.name)
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Brutalist LTR: end overflow gutter is opaque with 1dp edge rule and zero gradient brush
        val endGutterLtr = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed().fetchSemanticsNode()
        val endModifiersLtr = endGutterLtr.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist compact nav overflow end gutter must not paint Brush gradient, got ${extractBackgroundBrushes(endModifiersLtr)}",
            extractBackgroundBrushes(endModifiersLtr).isEmpty(),
        )
        val endColorsLtr = extractBackgroundColors(endModifiersLtr)
        assertTrue(
            "Brutalist compact nav overflow end gutter must paint opaque fill (alpha == 1f), got $endColorsLtr",
            endColorsLtr.any { it.alpha == 1f },
        )
        assertTrue(
            "Brutalist compact nav overflow end gutter must draw a 1dp inner edge divider",
            hasDrawWithContentModifier(endModifiersLtr),
        )

        // Chevron contrast against opaque surface meets WCAG 2.2 AA (>= 3.0:1)
        val chevronTint = resolveAdaptiveNavOverflowChevronTint(
            colorScheme = brutalistScheme,
            look = brutalistLook,
            surfaceTreatment = brutalistLook.surfaceTreatment,
            fadeColor = brutalistScheme.surface,
            glassEnabled = false,
        )
        val contrastRatio = ColorContrast.contrastRatio(chevronTint, brutalistScheme.surface.copy(alpha = 1f))
        assertTrue(
            "Brutalist compact nav overflow chevron contrast must be >= ${ColorContrast.WCAG_AA_CHROME}, got $contrastRatio",
            contrastRatio >= ColorContrast.WCAG_AA_CHROME,
        )

        // Scroll to last tab -> start overflow gutter appears with opaque fill and 1dp rule
        val lastTab = NavDestination.COMPACT_ITEMS.last()
        val _ = composeRule.onNodeWithTag("compact_overflow_tab_${lastTab.testTagKey}").performScrollTo()
        composeRule.waitForIdle()
        val startGutterLtr = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed().fetchSemanticsNode()
        val startModifiersLtr = startGutterLtr.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist compact nav overflow start gutter must not paint Brush gradient",
            extractBackgroundBrushes(startModifiersLtr).isEmpty(),
        )
        assertTrue(
            "Brutalist compact nav overflow start gutter must paint opaque fill",
            extractBackgroundColors(startModifiersLtr).any { it.alpha == 1f },
        )
        assertTrue(
            "Brutalist compact nav overflow start gutter must draw a 1dp inner edge divider",
            hasDrawWithContentModifier(startModifiersLtr),
        )

        // Brutalist RTL preserves opaque fill + hard edge divider without gradient
        layoutDirection = LayoutDirection.Rtl
        composeRule.waitForIdle()
        val startGutterRtl = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed().fetchSemanticsNode()
        val startModifiersRtl = startGutterRtl.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist RTL compact nav overflow gutter must not paint Brush gradient",
            extractBackgroundBrushes(startModifiersRtl).isEmpty(),
        )
        assertTrue(
            "Brutalist RTL compact nav overflow gutter must draw a 1dp inner edge divider",
            hasDrawWithContentModifier(startModifiersRtl),
        )

        // Standard non-wireframe pack preserves horizontal gradient fade
        layoutDirection = LayoutDirection.Ltr
        activePack = LayoutPacks.M3_EXPRESSIVE
        composeRule.waitForIdle()
        val m3StartGutter = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed().fetchSemanticsNode()
        val m3StartModifiers = m3StartGutter.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Standard M3 Expressive compact nav overflow gutter must preserve Brush.horizontalGradient",
            extractBackgroundBrushes(m3StartModifiers).isNotEmpty(),
        )
    }

    @Test
    fun brutalistWideRail_usesOpaqueOverflowButtonsWithHardEdgeRuleAnd48DpTargets() {
        val palette = Palettes.ALL.first()
        val brutalistScheme = buildLinkpointColorScheme(palette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(palette)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistScheme, brutalistExtra)
        var activePack by mutableStateOf(brutalistPack)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activePack,
            ) {
                Box(modifier = Modifier.size(width = 120.dp, height = 240.dp)) {
                    ScrollableShellRail(
                        baseWidth = 96.dp,
                        baseItemHeight = 64.dp,
                        overflowFadeColor = MaterialTheme.colorScheme.surface,
                    ) {
                        NavDestination.ALL_ITEMS.forEach { dest ->
                            Box(
                                modifier = Modifier
                                    .railItemModifier(selected = dest == NavDestination.CHAT, minHeight = 64.dp)
                                    .size(width = 88.dp, height = 64.dp)
                                    .testTag("rail_overflow_item_${dest.testTagKey}"),
                            ) {
                                Text(dest.name)
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Brutalist bottom overflow button: 48dp min touch target, opaque fill, 1dp horizontal rule, zero gradient
        val bottomNode = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        val bottomModifiers = extractSubtreeModifiers(bottomNode.layoutInfo)
        assertTrue(
            "Brutalist rail bottom overflow button must not paint Brush gradient, got ${extractBackgroundBrushes(bottomModifiers)}",
            extractBackgroundBrushes(bottomModifiers).isEmpty(),
        )
        assertTrue(
            "Brutalist rail bottom overflow button must paint opaque fill (alpha == 1f)",
            extractBackgroundColors(bottomModifiers).any { it.alpha == 1f },
        )
        assertTrue(
            "Brutalist rail bottom overflow button must draw a 1dp horizontal rule",
            hasDrawWithContentModifier(bottomModifiers),
        )

        // Tap bottom overflow button so top overflow button appears
        val _ = composeRule.onNodeWithTag("adaptive_rail_overflow_bottom").performClick()
        composeRule.waitForIdle()
        val topNode = composeRule.onNodeWithTag("adaptive_rail_overflow_top")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        val topModifiers = extractSubtreeModifiers(topNode.layoutInfo)
        assertTrue(
            "Brutalist rail top overflow button must not paint Brush gradient",
            extractBackgroundBrushes(topModifiers).isEmpty(),
        )
        assertTrue(
            "Brutalist rail top overflow button must paint opaque fill (alpha == 1f)",
            extractBackgroundColors(topModifiers).any { it.alpha == 1f },
        )
        assertTrue(
            "Brutalist rail top overflow button must draw a 1dp horizontal rule",
            hasDrawWithContentModifier(topModifiers),
        )

        // Chevron contrast against opaque surface meets WCAG 2.2 AA (>= 3.0:1)
        val chevronTint = resolveAdaptiveNavOverflowChevronTint(
            colorScheme = brutalistScheme,
            look = brutalistLook,
            surfaceTreatment = brutalistLook.surfaceTreatment,
            fadeColor = brutalistScheme.surface,
            glassEnabled = false,
        )
        val contrastRatio = ColorContrast.contrastRatio(chevronTint, brutalistScheme.surface.copy(alpha = 1f))
        assertTrue(
            "Brutalist rail overflow chevron contrast must be >= ${ColorContrast.WCAG_AA_CHROME}, got $contrastRatio",
            contrastRatio >= ColorContrast.WCAG_AA_CHROME,
        )

        // Standard non-wireframe pack preserves vertical gradient fade
        activePack = LayoutPacks.M3_EXPRESSIVE
        composeRule.waitForIdle()
        val m3TopNode = composeRule.onNodeWithTag("adaptive_rail_overflow_top")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val m3TopModifiers = extractSubtreeModifiers(m3TopNode.layoutInfo)
        assertTrue(
            "Standard M3 Expressive rail overflow button must preserve Brush.verticalGradient",
            extractBackgroundBrushes(m3TopModifiers).isNotEmpty(),
        )
    }

    @Test
    fun buildStudioFaceDropperAndSwatchTray_renderBrutalistOpaqueSharp1dpBordersAndPreserveLiquidGlass() {
        val swatchA = MaterialSwatch(
            label = "Brushed Brass",
            pinned = true,
            faceAppearance = CopiedFaceParameters(
                textureId = FaceAppearance.BLANK_ID,
                color = floatArrayOf(0.8f, 0.6f, 0.2f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                offsetU = 0f,
                offsetV = 0f,
                rotation = 0f,
                glow = 0f,
                fullbright = false,
                bumpiness = 0,
                shininess = 0,
                texGen = FaceAppearance.TEX_GEN_DEFAULT,
            ),
            pbrOverride = GltfMaterial(
                baseColor = floatArrayOf(0.8f, 0.6f, 0.2f, 1f),
                metallicFactor = 0.85f,
                roughnessFactor = 0.2f,
            ),
        )
        val swatchB = swatchA.copy(
            id = UUID.randomUUID(),
            label = "Oak Plank",
            pinned = false,
            pbrOverride = null,
        )
        var activePack by mutableStateOf(brutalistPack)
        var cancelled = 0
        var observedLook: ResolvedLook? = null
        var observedScheme: ColorScheme? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                observedLook = LocalLinkpointLook.current
                observedScheme = MaterialTheme.colorScheme
                Column {
                    BuildStudioFaceDropperBar(onCancel = { cancelled++ })
                    BuildStudioMaterialSwatchTray(
                        swatches = listOf(swatchA, swatchB),
                        selectedSwatchId = swatchA.id,
                        channels = MaterialSwatchApplyChannels(),
                        canPickFace = true,
                        applyEnabled = true,
                        onPickFace = {},
                        onSaveCurrentFace = {},
                        onApplySwatch = {},
                        onTogglePin = {},
                        onRemoveSwatch = {},
                        onClearUnpinned = {},
                        onChannelsChange = {},
                    )
                }
            }
        }

        val brutalistLook = requireNotNull(observedLook)
        val brutalistScheme = requireNotNull(observedScheme)

        // Verify Brutalist VIEWPORT_OVERLAY style for BuildStudioFaceDropperBar: 0dp corners, 0dp shadow, opaque fill & border
        val dropperFill = brutalistScheme.hudOverlaySurface(brutalistLook)
        val dropperStyle = resolveThemedSurfaceStyle(
            look = brutalistLook,
            colorScheme = brutalistScheme,
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = brutalistLook.chipShape,
            containerColor = dropperFill,
            borderColor = brutalistScheme.hudOverlayBorderColor(
                look = brutalistLook,
                surfaceBackground = dropperFill,
            ),
        )
        assertEquals(RectangleShape, dropperStyle.shape)
        assertEquals(0.dp, dropperStyle.shadowElevation)
        assertEquals(0.dp, dropperStyle.tonalElevation)
        assertEquals(1.0f, dropperStyle.containerColor.alpha, 0.0001f)
        assertEquals(1.dp, dropperStyle.border?.width)
        assertEquals(1.0f, (dropperStyle.border?.brush as? SolidColor)?.value?.alpha ?: 0f, 0.0001f)

        // Verify Brutalist BADGE style for MaterialSwatchTile pin and PBR/LEGACY badges
        val badgeStyle = resolveThemedSurfaceStyle(
            look = brutalistLook,
            colorScheme = brutalistScheme,
            role = ThemedSurfaceRole.BADGE,
            shape = brutalistLook.badgeShape,
            containerColor = brutalistScheme.hudOverlaySurface(brutalistLook, baseColor = brutalistScheme.surface),
        )
        assertEquals(RectangleShape, badgeStyle.shape)
        assertEquals(0.dp, badgeStyle.shadowElevation)
        assertEquals(1.0f, badgeStyle.containerColor.alpha, 0.0001f)

        // Verify rendered face dropper bar borders and >= 48dp cancel target
        val dropperBar = composeRule.onNodeWithTag("build_face_dropper_bar")
        val _ = dropperBar.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val dropperBorders = extractSubtreeBorderWidthsDp(dropperBar.fetchSemanticsNode().layoutInfo)
        assertTrue(
            "Brutalist BuildStudioFaceDropperBar must lock borders to 1.dp, got $dropperBorders",
            1.dp in dropperBorders && dropperBorders.all { it <= 1.dp },
        )
        val _ = composeRule.onNodeWithTag("build_face_dropper_cancel")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, cancelled)

        // Verify rendered swatch tray and selected/unselected tile borders in Brutalist
        val _ = composeRule.onNodeWithTag("build_material_swatch_tray").assertIsDisplayed()
        val selectedTile = composeRule.onNodeWithTag("build_swatch_tile_0")
        val _ = selectedTile.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val brutalistSelectedTileBorders = extractSubtreeBorderWidthsDp(
            selectedTile.fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Brutalist selected MaterialSwatchTile must lock borders to 1.dp, got $brutalistSelectedTileBorders",
            1.dp in brutalistSelectedTileBorders && brutalistSelectedTileBorders.all { it <= 1.dp },
        )

        // Non-Brutalist pack preserves 2dp emphasis border on selected swatch tile
        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val lgSelectedTileBorders = extractSubtreeBorderWidthsDp(
            composeRule.onNodeWithTag("build_swatch_tile_0").fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Liquid Glass selected MaterialSwatchTile must preserve 2.dp emphasis border, got $lgSelectedTileBorders",
            2.dp in lgSelectedTileBorders,
        )
    }

    @Test
    fun materialEditorDialog_rendersBrutalistSharpBadgesSwatchesAndBlockSwitch() {
        val materialItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000057"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000057"),
            name = "Brushed Brass",
            assetType = InventoryActionLogic.ASSET_MATERIAL,
            invType = 26,
            description = "Metallic PBR material",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000057"),
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val baseline = MaterialEditorDraft()
        var draft by mutableStateOf(baseline.copy(alphaMode = AlphaMode.MASK))
        var readOnlyReason by mutableStateOf<MaterialReadOnlyReason?>(null)
        var observedLook: ResolvedLook? = null
        var observedScheme: ColorScheme? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                observedLook = LocalLinkpointLook.current
                observedScheme = MaterialTheme.colorScheme
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = draft,
                    baselineDraft = baseline,
                    onDraftChange = { draft = it },
                    readOnlyReason = readOnlyReason,
                    canSaveAs = true,
                    loading = false,
                    loadError = null,
                    onRetryLoad = {},
                    saving = false,
                    saveError = null,
                    textureNames = emptyMap(),
                    onBrowseTexture = {},
                    onSave = {},
                    onSaveAs = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(observedLook)
        val cs = requireNotNull(observedScheme)
        assertEquals(RectangleShape, look.badgeShape)
        assertEquals(RectangleShape, look.swatchShape)
        assertEquals(1.0f, look.hudOverlaySurfaceAlpha, 0.0001f)

        // Verify preview status badges render with sharp 0dp badgeShape, 0dp shadow, opaque alpha, and 1dp borders
        val previewBadgeStyle = resolveThemedSurfaceStyle(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.BADGE,
            shape = look.badgeShape,
            containerColor = cs.hudOverlaySurface(look),
            borderColor = cs.outlineVariant,
        )
        assertEquals(RectangleShape, previewBadgeStyle.shape)
        assertEquals(0.dp, previewBadgeStyle.shadowElevation)
        assertEquals(1.0f, previewBadgeStyle.containerColor.alpha, 0.0001f)
        assertEquals(1.dp, previewBadgeStyle.border?.width)

        val _ = composeRule.onNodeWithTag("material_editor_dialog").assertIsDisplayed()
        val previewBadge = composeRule.onNodeWithTag("material_editor_preview_badge")
        val _ = previewBadge.assertIsDisplayed()
        val previewBadgeBorders = extractSubtreeBorderWidthsDp(previewBadge.fetchSemanticsNode().layoutInfo)
        assertTrue(
            "Brutalist preview badge must use 1.dp border, got $previewBadgeBorders",
            1.dp in previewBadgeBorders && previewBadgeBorders.all { it <= 1.dp },
        )

        val modifiedBadge = composeRule.onNodeWithTag("material_editor_modified_badge")
        val _ = modifiedBadge.assertIsDisplayed()
        val modifiedBadgeBorders = extractSubtreeBorderWidthsDp(modifiedBadge.fetchSemanticsNode().layoutInfo)
        assertTrue(
            "Brutalist modified badge must use 1.dp border, got $modifiedBadgeBorders",
            1.dp in modifiedBadgeBorders && modifiedBadgeBorders.all { it <= 1.dp },
        )

        // Verify color swatches have >= 48dp height and 1dp borders, and color picker preview opens cleanly
        val baseColorSwatch = composeRule.onNodeWithTag("material_editor_base_color_swatch")
        val _ = baseColorSwatch.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val swatchBorders = extractSubtreeBorderWidthsDp(baseColorSwatch.fetchSemanticsNode().layoutInfo)
        assertTrue(
            "Brutalist color swatch button must use 1.dp borders, got $swatchBorders",
            1.dp in swatchBorders && swatchBorders.all { it <= 1.dp },
        )
        val _ = baseColorSwatch.performClick()
        composeRule.waitForIdle()
        val pickerPreview = composeRule.onNodeWithTag("material_editor_color_picker_preview")
        val _ = pickerPreview.assertIsDisplayed()
        val pickerPreviewBorders = extractSubtreeBorderWidthsDp(pickerPreview.fetchSemanticsNode().layoutInfo)
        assertTrue(
            "Brutalist color picker preview swatch must use 1.dp border, got $pickerPreviewBorders",
            1.dp in pickerPreviewBorders && pickerPreviewBorders.all { it <= 1.dp },
        )
        val _ = composeRule.onNodeWithTag("material_editor_color_picker_confirm").performClick()
        composeRule.waitForIdle()

        // Verify double-sided toggle renders Brutalist block switch (skin_switch_brutalist) with >= 48dp target
        val doubleSidedSwitch = composeRule.onNodeWithTag("material_editor_double_sided_switch")
        val _ = doubleSidedSwitch.performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("skin_switch_brutalist", useUnmergedTree = true).assertIsDisplayed()
        val _ = doubleSidedSwitch.performClick()
        composeRule.waitForIdle()
        assertTrue("Expected Brutalist ThemedSwitch click to toggle doubleSided", draft.doubleSided)

        // Verify read-only badge renders with 1dp border when editor is read-only
        readOnlyReason = MaterialReadOnlyReason.NO_MODIFY
        composeRule.waitForIdle()
        val readOnlyBadge = composeRule.onNodeWithTag("material_editor_readonly_badge")
        val _ = readOnlyBadge.performScrollTo().assertIsDisplayed()
        val readOnlyBadgeBorders = extractSubtreeBorderWidthsDp(readOnlyBadge.fetchSemanticsNode().layoutInfo)
        assertTrue(
            "Brutalist read-only badge must use 1.dp border, got $readOnlyBadgeBorders",
            1.dp in readOnlyBadgeBorders && readOnlyBadgeBorders.all { it <= 1.dp },
        )
    }

    private fun extractNodeBackgroundColors(layoutInfo: LayoutInfo): List<Color> = layoutInfo.getModifierInfo().mapNotNull { info ->
        val modifier = info.modifier
        if (modifier.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
        val colorField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
            .firstOrNull()
        colorField?.let { field ->
            field.isAccessible = true
            when (val raw = field.get(modifier)) {
                is Color -> raw
                is Long -> Color(raw.toULong())
                else -> null
            }
        }
    }

    private fun extractNodeClipShapes(layoutInfo: LayoutInfo): List<Shape> = layoutInfo.getModifierInfo().mapNotNull { info ->
        val modifier = info.modifier
        if (modifier.javaClass.simpleName == "BackgroundElement") return@mapNotNull null
        val shapeField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("shape") }.getOrNull() }
            .firstOrNull()
        shapeField?.let { field ->
            field.isAccessible = true
            field.get(modifier) as? Shape
        }
    }

    @Test
    fun scriptDialogModalControls_applyBrutalistTokensAndPreserveLiquidGlass() {
        val host = testHost()
        val session = host.session
        val palette = Palettes.ALL.first()
        val brutalistCs = buildLinkpointColorScheme(palette, brutalistPack)
        val lgCs = buildLinkpointColorScheme(palette, LayoutPacks.LIQUID_GLASS)
        val objectId = UUID.randomUUID()
        val dialog = ScriptDialog(
            objectId = objectId,
            objectName = "Brutalist Terminal Console",
            ownerName = "Grid Operator",
            message = "Select an action:",
            channel = -9001,
            imageId = UUID(0, 0),
            buttons = listOf("Alpha", "Beta"),
        )
        val recording = ScriptDialogRecordingState.Recording(
            objectId = objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
            steps = emptyList(),
        )
        val historyEntry = ScriptDialogHistoryEntry(
            referenceId = "dlg:$objectId:-9001:100",
            objectId = objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
            ownerName = dialog.ownerName,
            channel = dialog.channel,
            imageId = dialog.imageId,
            message = dialog.message,
            buttons = dialog.buttons,
            isTextBox = false,
            isFromWornHud = false,
            receivedAt = 100L,
            archivedAt = 200L,
            outcome = ScriptDialogHistoryOutcome.SELECTED,
            selectedResponse = "Alpha",
        )
        setSessionFlow(session, "_dialogs", listOf(dialog))
        setSessionFlow(session, "_scriptDialogRecording", recording)
        setSessionFlow(session, "_dialogHistory", listOf(historyEntry))
        var activePack by mutableStateOf(brutalistPack)

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = palette,
                    layout = activePack,
                ) {
                    SystemDialogSheetHost(host = host)
                }
            }
            composeRule.waitForIdle()

            // Brutalist: opaque macro toggle fill, square dot shape with onTertiaryContainer color,
            // SegStyle.TEXT segmented tabs, and 1dp badge borders.
            val expectedBrutalistRecording = brutalistCs.opaqueContainerColors(ContainerTone.TERTIARY)

            val brutalistRecordNode = composeRule.onNodeWithTag("script_dialog_record_macro")
            val _ = brutalistRecordNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val brutalistRecordColors = extractNodeBackgroundColors(brutalistRecordNode.fetchSemanticsNode().layoutInfo)
            assertTrue(
                "Brutalist active macro toggle must use opaque tertiaryContainer fill, got $brutalistRecordColors",
                brutalistRecordColors.any { it == expectedBrutalistRecording.container && it.alpha == 1f },
            )
            assertEquals(
                listOf(1.dp),
                extractSubtreeBorderWidthsDp(brutalistRecordNode.fetchSemanticsNode().layoutInfo),
            )

            val brutalistDotInfo = composeRule.onNodeWithTag("script_dialog_record_macro_dot", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
            val brutalistDotShapes = extractNodeClipShapes(brutalistDotInfo)
            assertTrue(
                "Brutalist macro recording dot must clip with RectangleShape, got $brutalistDotShapes",
                RectangleShape in brutalistDotShapes && CircleShape !in brutalistDotShapes,
            )
            val brutalistDotColors = extractNodeBackgroundColors(brutalistDotInfo)
            assertTrue(
                "Brutalist active macro recording dot must use opaque onTertiaryContainer, got $brutalistDotColors",
                brutalistDotColors.any { it == expectedBrutalistRecording.content && it.alpha == 1f },
            )

            val brutalistActiveTab = composeRule.onNodeWithTag("script_dialog_tab_active")
            val _ = brutalistActiveTab.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val brutalistActiveTabColors = extractNodeBackgroundColors(brutalistActiveTab.fetchSemanticsNode().layoutInfo)
            assertTrue(
                "Brutalist ThemedSegmentedSelector (SegStyle.TEXT) selected tab must use transparent fill, got $brutalistActiveTabColors",
                brutalistActiveTabColors.all { it.alpha == 0f },
            )
            assertEquals(
                emptyList<Dp>(),
                extractSubtreeBorderWidthsDp(brutalistActiveTab.fetchSemanticsNode().layoutInfo),
            )

            val brutalistHistoryTab = composeRule.onNodeWithTag("script_dialog_tab_history")
            val _ = brutalistHistoryTab.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            assertEquals(
                emptyList<Dp>(),
                extractSubtreeBorderWidthsDp(brutalistHistoryTab.fetchSemanticsNode().layoutInfo),
            )

            val _ = brutalistHistoryTab.performClick()
            composeRule.waitForIdle()
            val brutalistBadgeNode = composeRule.onNodeWithTag("script_dialog_history_outcome_0", useUnmergedTree = true)
            val _ = brutalistBadgeNode.assertIsDisplayed()
            assertEquals(
                listOf(1.dp),
                extractSubtreeBorderWidthsDp(brutalistBadgeNode.fetchSemanticsNode().layoutInfo),
            )
            val _ = composeRule.onNodeWithTag("script_dialog_history_reopen_0")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            // Switch back to Active tab and change pack to Liquid Glass.
            val _ = composeRule.onNodeWithTag("script_dialog_tab_active").performClick()
            activePack = LayoutPacks.LIQUID_GLASS
            composeRule.waitForIdle()

            val lgRecordNode = composeRule.onNodeWithTag("script_dialog_record_macro")
            val _ = lgRecordNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val lgRecordColors = extractNodeBackgroundColors(lgRecordNode.fetchSemanticsNode().layoutInfo)
            assertTrue(
                "Liquid Glass active macro toggle must preserve subtleContainerTint translucent fill, got $lgRecordColors",
                lgRecordColors.any { it == lgCs.subtleContainerTint(ContainerTone.TERTIARY) },
            )

            val lgDotInfo = composeRule.onNodeWithTag("script_dialog_record_macro_dot", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
            val lgDotShapes = extractNodeClipShapes(lgDotInfo)
            assertTrue(
                "Liquid Glass macro recording dot must preserve CircleShape, got $lgDotShapes",
                CircleShape in lgDotShapes,
            )
            val lgDotColors = extractNodeBackgroundColors(lgDotInfo)
            assertTrue(
                "Liquid Glass macro recording dot must preserve tertiary color, got $lgDotColors",
                lgDotColors.any { it == lgCs.tertiary },
            )

            val lgActiveTab = composeRule.onNodeWithTag("script_dialog_tab_active")
            val _ = lgActiveTab.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val lgActiveTabColors = extractNodeBackgroundColors(lgActiveTab.fetchSemanticsNode().layoutInfo)
            assertTrue(
                "Liquid Glass ThemedSegmentedSelector selected tab pill must use translucent frosted fill, got $lgActiveTabColors",
                lgActiveTabColors.any { it.alpha in 0.05f..0.95f },
            )
            assertEquals(
                emptyList<Dp>(),
                extractSubtreeBorderWidthsDp(composeRule.onNodeWithTag("script_dialog_tab_history").fetchSemanticsNode().layoutInfo),
            )

            val _ = composeRule.onNodeWithTag("script_dialog_tab_history").performClick()
            composeRule.waitForIdle()
            val lgBadgeNode = composeRule.onNodeWithTag("script_dialog_history_outcome_0", useUnmergedTree = true)
            val _ = lgBadgeNode.assertIsDisplayed()
            assertEquals(
                emptyList<Dp>(),
                extractSubtreeBorderWidthsDp(lgBadgeNode.fetchSemanticsNode().layoutInfo),
            )
        } finally {
            setSessionFlow(session, "_dialogs", emptyList<ScriptDialog>())
            setSessionFlow<ScriptDialogRecordingState>(session, "_scriptDialogRecording", ScriptDialogRecordingState.Idle)
            setSessionFlow(session, "_dialogHistory", emptyList<ScriptDialogHistoryEntry>())
        }
    }

    private fun extractFocusRingShapeOverride(layoutInfo: LayoutInfo): Shape? {
        val focusRingModifier = layoutInfo.getModifierInfo()
            .firstOrNull { it.modifier.javaClass.simpleName == "LinkpointFocusRingElement" }
            ?.modifier
        assertNotNull(
            "Expected LinkpointFocusRingElement modifier on focusable header",
            focusRingModifier,
        )
        val field = requireNotNull(focusRingModifier).javaClass.getDeclaredField("shapeOverride")
        field.isAccessible = true
        return field.get(focusRingModifier) as Shape?
    }

    @Test
    fun focusableHeader_delegatesToBrutalistRectangleShapeAndHonorsExplicitOverride() {
        var observedLocalFocusRingShape: Shape? = null
        var observedTileShape: Shape? = null
        val explicitOverrideShape = RoundedCornerShape(4.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                observedLocalFocusRingShape = LocalFocusRingShape.current
                observedTileShape = LocalLinkpointLook.current.tileShape
                val defaultFocusRequester = remember { FocusRequester() }
                val overrideFocusRequester = remember { FocusRequester() }
                Column {
                    Text(
                        text = "DEFAULT BRUTALIST HEADER",
                        modifier = Modifier
                            .linkpointFocusableHeader(defaultFocusRequester)
                            .testTag("brutalist_default_focusable_header"),
                    )
                    Text(
                        text = "OVERRIDE HEADER",
                        modifier = Modifier
                            .linkpointFocusableHeader(
                                focusRequester = overrideFocusRequester,
                                shape = explicitOverrideShape,
                            )
                            .testTag("brutalist_override_focusable_header"),
                    )
                    ThemedDialog(
                        onDismissRequest = {},
                        title = "Brutalist Modal",
                    ) {
                        Text("Modal body")
                    }
                }
            }
        }

        // Brutalist LinkpointTheme provides RectangleShape via LocalFocusRingShape and look.tileShape.
        assertEquals(RectangleShape, observedLocalFocusRingShape)
        assertEquals(RectangleShape, observedTileShape)

        // Default linkpointFocusableHeader omits shapeOverride so LinkpointFocusRingNode resolves
        // LocalFocusRingShape (RectangleShape) while preserving focusability and heading semantics.
        val defaultHeaderNode = composeRule.onNodeWithTag("brutalist_default_focusable_header")
        val _ = defaultHeaderNode.requestFocus().assertIsFocused()
        val defaultSemantics = defaultHeaderNode.fetchSemanticsNode()
        assertTrue(
            "Default focusable header must expose heading semantics",
            SemanticsProperties.Heading in defaultSemantics.config,
        )
        assertEquals(
            "Default linkpointFocusableHeader must pass null shapeOverride to delegate to LocalFocusRingShape",
            null,
            extractFocusRingShapeOverride(defaultSemantics.layoutInfo),
        )

        // Explicit shape overrides continue to supersede LocalFocusRingShape.
        val overrideHeaderNode = composeRule.onNodeWithTag("brutalist_override_focusable_header")
        val _ = overrideHeaderNode.requestFocus().assertIsFocused()
        val overrideSemantics = overrideHeaderNode.fetchSemanticsNode()
        assertTrue(
            "Explicit-override focusable header must expose heading semantics",
            SemanticsProperties.Heading in overrideSemantics.config,
        )
        assertEquals(
            "Explicit shape passed to linkpointFocusableHeader must be preserved as shapeOverride",
            explicitOverrideShape,
            extractFocusRingShapeOverride(overrideSemantics.layoutInfo),
        )

        // Production ThemedDialog header inherits Brutalist RectangleShape via null shapeOverride.
        val dialogTitleSemantics = composeRule.onNodeWithText("BRUTALIST MODAL", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertTrue(
            "ThemedDialog header must expose heading semantics",
            SemanticsProperties.Heading in dialogTitleSemantics.config,
        )
        assertEquals(
            "ThemedDialog header must delegate focus ring shape to Brutalist LocalFocusRingShape",
            null,
            extractFocusRingShapeOverride(dialogTitleSemantics.layoutInfo),
        )
    }

    @Test
    fun brutalistThemedDialogAndAlertDialog_renderStructuralFooterDividerAndFlatOpaqueFooter() {
        var activePack by mutableStateOf(brutalistPack)
        var renderAlertDialog by mutableStateOf(false)
        var activeHighContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = activeHighContrast,
            ) {
                if (renderAlertDialog) {
                    ThemedAlertDialog(
                        onDismissRequest = {},
                        title = { Text("Brutalist Alert") },
                        text = { Text("Alert body text") },
                        dismissButton = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.TEXT,
                            ) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.PRIMARY,
                            ) {
                                Text("Confirm")
                            }
                        },
                    )
                } else {
                    ThemedDialog(
                        onDismissRequest = {},
                        title = "Brutalist Action Dialog",
                        dismissButton = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.TEXT,
                            ) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.PRIMARY,
                            ) {
                                Text("Confirm")
                            }
                        },
                    ) {
                        Text("Action dialog body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Action-bearing ThemedDialog in Brutalist renders a 1dp structural divider and flat opaque footer.
        val dialogDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Brutalist ThemedDialog footer divider must have >= 1.dp thickness, got ${dialogDividerBounds.height}",
            dialogDividerBounds.height >= 1.dp,
        )
        composeRule.onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        val dialogFooterNode = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val dialogFooterBackgrounds = extractNodeBackgroundColors(dialogFooterNode.layoutInfo)
        assertTrue(
            "Brutalist ThemedDialog footer must omit translucent surfaceDim fill, got $dialogFooterBackgrounds",
            dialogFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )

        // High-contrast Brutalist ThemedDialog keeps the structural divider and flat opaque footer.
        activeHighContrast = true
        composeRule.waitForIdle()
        val hcDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Brutalist ThemedDialog footer divider must have positive thickness, got ${hcDividerBounds.height}",
            hcDividerBounds.height >= 1.dp,
        )

        // Action-bearing ThemedAlertDialog in Brutalist delegates to the same flat footer and structural divider.
        activeHighContrast = false
        renderAlertDialog = true
        composeRule.waitForIdle()
        val alertDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Brutalist ThemedAlertDialog footer divider must have >= 1.dp thickness, got ${alertDividerBounds.height}",
            alertDividerBounds.height >= 1.dp,
        )
        composeRule.onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        val alertFooterNode = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val alertFooterBackgrounds = extractNodeBackgroundColors(alertFooterNode.layoutInfo)
        assertTrue(
            "Brutalist ThemedAlertDialog footer must omit translucent surfaceDim fill, got $alertFooterBackgrounds",
            alertFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )

        // Non-Brutalist Liquid Glass preserves its translucent surfaceDim footer tint and omits the divider.
        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        val lgFooterNode = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val lgFooterBackgrounds = extractNodeBackgroundColors(lgFooterNode.layoutInfo)
        assertTrue(
            "Non-Brutalist Liquid Glass footer must preserve 0.22f surfaceDim tint, got $lgFooterBackgrounds",
            lgFooterBackgrounds.any { kotlin.math.abs(it.alpha - 0.22f) < 0.02f },
        )

        // Non-Brutalist Press renders its double editorial divider over a transparent unboxed footer row.
        activePack = LayoutPacks.PRESS
        composeRule.waitForIdle()
        val pressDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Press ThemedAlertDialog must render double editorial footer divider (>= 3.5.dp), got ${pressDividerBounds.height}",
            pressDividerBounds.height >= 3.5.dp,
        )
        composeRule.onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        val pressFooterNode = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val pressFooterBackgrounds = extractNodeBackgroundColors(pressFooterNode.layoutInfo)
        assertTrue(
            "Press footer must omit translucent surfaceDim fill, got $pressFooterBackgrounds",
            pressFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )
    }

    @Test
    fun brutalistDialogFooterChrome_omitsDividerWhenButtonlessAndMeetsHighContrastDividerFloor() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                ThemedDialog(
                    onDismissRequest = {},
                    title = "Buttonless Brutalist",
                ) {
                    Text("No footer actions")
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertDoesNotExist()

        // Verify resolveThemedDialogFooterChrome and high-contrast divider contrast floor directly.
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, brutalistPack)
        val extra = buildLinkpointExtraColors(palette)
        val hcLook = LookResolver.resolve(
            layout = brutalistPack,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )
        val brutalistFooter = resolveThemedDialogFooterChrome(
            tokens = hcLook.dialogFooterChrome,
            colorScheme = cs,
        )
        assertTrue("Brutalist footer chrome must enable divider", brutalistFooter.showDivider)
        assertEquals(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG, brutalistFooter.dividerTestTag)
        assertEquals(Color.Transparent, brutalistFooter.backgroundColor)

        val tokens = modalChromeTokens(
            pack = brutalistPack,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = Typography(),
            extra = extra,
            resolvedLook = hcLook,
        )
        val hcDivider = resolveThemedDividerStyle(
            look = hcLook,
            style = ThemedDividerStyle.SINGLE,
            surfaceColor = tokens.opaqueSurfaceRef,
            highContrast = hcLook.highContrast,
        )
        assertEquals(1.0f, hcDivider.color.alpha, 0.001f)
        assertTrue("High-contrast Brutalist divider thickness must be >= 1.dp", hcDivider.thickness >= 1.dp)
        val contrast = ColorContrast.contrastRatio(hcDivider.color, tokens.opaqueSurfaceRef)
        assertTrue(
            "High-contrast Brutalist dialog footer divider must meet 4.5:1 contrast floor, got $contrast",
            contrast >= 4.5,
        )
    }

    @Test
    fun virtualTouchJoystick_enforcesBrutalistOpaqueFillsAndSharpCaptureFocusWhilePreservingNonBrutalistPacks() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, brutalistPack)
            val extra = buildLinkpointExtraColors(palette, brutalistPack)
            val look = LookResolver.resolve(brutalistPack, cs, extra)

            val idleColors = resolveJoystickContrastColors(
                colorScheme = cs,
                extra = extra,
                isPressed = false,
                isRunDetent = false,
                look = look,
            )
            val pressedColors = resolveJoystickContrastColors(
                colorScheme = cs,
                extra = extra,
                isPressed = true,
                isRunDetent = false,
                look = look,
            )
            val idleKnob = resolveJoystickIdleKnobFillColor(colorScheme = cs, look = look)

            if (idleColors.baseFill.alpha != 1f) {
                failures += "${palette.key}: idle baseFill alpha ${idleColors.baseFill.alpha} != 1.0f"
            }
            if (pressedColors.baseFill.alpha != 1f) {
                failures += "${palette.key}: pressed baseFill alpha ${pressedColors.baseFill.alpha} != 1.0f"
            }
            if (idleKnob.alpha != 1f) {
                failures += "${palette.key}: idle knob alpha ${idleKnob.alpha} != 1.0f"
            }
            if (resolveJoystickCaptureShape(look) != look.buttonShape) {
                failures += "${palette.key}: capture shape ${resolveJoystickCaptureShape(look)} != look.buttonShape"
            }
        }
        assertTrue(
            "Brutalist joystick token failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )

        val firstPalette = Palettes.ALL.first()
        val brutalistCs = buildLinkpointColorScheme(firstPalette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(firstPalette, brutalistPack)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistCs, brutalistExtra)
        assertEquals(RectangleShape, resolveJoystickCaptureShape(brutalistLook))
        assertEquals(
            brutalistLook.buttonShape,
            resolveJoystickCaptureShape(
                brutalistLook.copy(navChrome = NavChrome.BOTTOM_DOCK, chromeProfile = ChromeProfile.BRUTALIST),
            ),
        )

        for (pack in listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.POLISHED,
        )) {
            val cs = buildLinkpointColorScheme(firstPalette, pack)
            val extra = buildLinkpointExtraColors(firstPalette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            assertEquals(
                "${pack.key} joystick capture shape must remain CircleShape",
                CircleShape,
                resolveJoystickCaptureShape(look),
            )
            assertEquals(
                "${pack.key} idle joystick baseFill alpha must remain $JOYSTICK_BASE_FILL_IDLE_ALPHA",
                JOYSTICK_BASE_FILL_IDLE_ALPHA,
                resolveJoystickContrastColors(cs, extra, isPressed = false, isRunDetent = false, look = look).baseFill.alpha,
                0.0001f,
            )
            assertEquals(
                "${pack.key} pressed joystick baseFill alpha must remain $JOYSTICK_BASE_FILL_PRESSED_ALPHA",
                JOYSTICK_BASE_FILL_PRESSED_ALPHA,
                resolveJoystickContrastColors(cs, extra, isPressed = true, isRunDetent = false, look = look).baseFill.alpha,
                0.0001f,
            )
            assertEquals(
                "${pack.key} idle joystick knob alpha must remain $JOYSTICK_IDLE_KNOB_FILL_ALPHA",
                JOYSTICK_IDLE_KNOB_FILL_ALPHA,
                resolveJoystickIdleKnobFillColor(cs, look).alpha,
                0.0001f,
            )
        }

        // Robolectric render check under Brutalist theme
        var observedCaptureShape: Shape? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = firstPalette,
                layout = brutalistPack,
            ) {
                observedCaptureShape = resolveJoystickCaptureShape(LocalLinkpointLook.current)
                VirtualTouchJoystick(
                    horizontalMode = JoystickHorizontalMode.STRAFE,
                    onStateChanged = {},
                )
            }
        }
        val _ = composeRule.onNodeWithTag("world_touch_joystick").assertIsDisplayed()
        assertEquals(RectangleShape, observedCaptureShape)
    }

    @Test
    fun worldRadialPieMenu_enforcesBrutalistOpaqueContrastStrokesAndSharpSliceFocusRings() {
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val chromeFloor = if (highContrast) 4.5 else ColorContrast.WCAG_AA_CHROME
            val mode = if (highContrast) "HC" else "STD"

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, brutalistPack)
                val extra = buildLinkpointExtraColors(palette, brutalistPack)
                val look = LookResolver.resolve(brutalistPack, cs, extra, highContrast = highContrast)

                val focusShape = resolveRadialPieSliceFocusRingShape(look)
                if (focusShape != look.buttonShape || focusShape != RectangleShape) {
                    failures += "$mode/${palette.key}: slice focus ring shape $focusShape != RectangleShape"
                }

                val colors = resolveRadialPieSliceColors(
                    colorScheme = cs,
                    extra = extra,
                    look = look,
                    glassEnabled = true,
                    highContrast = highContrast,
                )
                if (colors.activeStroke.alpha != 1f) {
                    failures += "$mode/${palette.key}: activeStroke alpha ${colors.activeStroke.alpha} != 1.0f"
                }
                if (colors.inactiveStroke.alpha != 1f) {
                    failures += "$mode/${palette.key}: inactiveStroke alpha ${colors.inactiveStroke.alpha} != 1.0f"
                }
                if (colors.inactiveFill.alpha != 1f) {
                    failures += "$mode/${palette.key}: inactiveFill alpha ${colors.inactiveFill.alpha} != 1.0f"
                }

                val activeRatio = ColorContrast.contrastRatio(colors.activeStroke, colors.activeFill.copy(alpha = 1f))
                if (activeRatio < chromeFloor - 0.01) {
                    failures += "$mode/${palette.key}: activeStroke contrast ${"%.2f".format(activeRatio)}:1 < $chromeFloor:1"
                }
                val inactiveRatio = ColorContrast.contrastRatio(colors.inactiveStroke, colors.inactiveFill.copy(alpha = 1f))
                if (inactiveRatio < chromeFloor - 0.01) {
                    failures += "$mode/${palette.key}: inactiveStroke contrast ${"%.2f".format(inactiveRatio)}:1 < $chromeFloor:1"
                }
            }
        }
        assertTrue(
            "Brutalist radial pie token/contrast failures (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )

        val firstPalette = Palettes.ALL.first()
        val brutalistCs = buildLinkpointColorScheme(firstPalette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(firstPalette, brutalistPack)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistCs, brutalistExtra)
        val profileOnlyBrutalist = brutalistLook.copy(
            navChrome = NavChrome.BOTTOM_DOCK,
            chromeProfile = ChromeProfile.BRUTALIST,
        )
        assertEquals(brutalistLook.buttonShape, resolveRadialPieSliceFocusRingShape(profileOnlyBrutalist))

        for (pack in listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.POLISHED,
        )) {
            val cs = buildLinkpointColorScheme(firstPalette, pack)
            val extra = buildLinkpointExtraColors(firstPalette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            assertEquals(
                "${pack.key} pie slice focus ring shape must remain CircleShape",
                CircleShape,
                resolveRadialPieSliceFocusRingShape(look),
            )
        }

        for (pack in listOf(LayoutPacks.STARGATE, LayoutPacks.METRO)) {
            val cs = buildLinkpointColorScheme(firstPalette, pack)
            val extra = buildLinkpointExtraColors(firstPalette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val colors = resolveRadialPieSliceColors(cs, extra, look, glassEnabled = true)
            assertEquals(
                "${pack.key} must route activeStroke through hudOverlayBorderColor",
                cs.hudOverlayBorderColor(look, cs.onPrimaryContainer, look.hudOverlayBorderAlpha, colors.activeFill, true),
                colors.activeStroke,
            )
            assertEquals(
                "${pack.key} must route inactiveStroke through hudOverlayBorderColor",
                cs.hudOverlayBorderColor(look, cs.outlineVariant, look.hudOverlayBorderAlpha, colors.inactiveFill, true),
                colors.inactiveStroke,
            )
        }

        // Robolectric render check under Brutalist theme
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )
        var observedSliceFocusShape: Shape? = null
        composeRule.setContent {
            val inputModeManager = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) {
                inputModeManager.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            LinkpointTheme(
                palette = firstPalette,
                layout = brutalistPack,
            ) {
                observedSliceFocusShape = resolveRadialPieSliceFocusRingShape(LocalLinkpointLook.current)
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = "Brutalist Monolith",
                        anchorXPx = 200f,
                        anchorYPx = 400f,
                        slices = slices,
                        onSelectAction = {},
                        onMoreActions = {},
                        onDismiss = {},
                    )
                }
            }
        }
        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()
        val touchSlice = composeRule.onNodeWithTag("world_radial_slice_touch")
        val _ = touchSlice.assertIsDisplayed().requestFocus().assertIsFocused()
        assertEquals(RectangleShape, observedSliceFocusShape)
    }

    @Test
    fun migratedEmphasisBorderWidthsClampToOneDpOnWireframeAndPreservePreferredWidthsOnNonWireframe() {
        val firstPalette = Palettes.ALL.first()
        val migratedPreferredWidths = listOf(1.5.dp, 2.dp, 4.dp)

        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL)) {
            val cs = buildLinkpointColorScheme(firstPalette, pack)
            val extra = buildLinkpointExtraColors(firstPalette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val hcLook = LookResolver.resolve(pack, cs, extra, highContrast = true)

            assertTrue("${pack.key} must use wireframe HUD chrome", look.usesWireframeHudChrome)
            for (preferred in migratedPreferredWidths) {
                assertEquals(
                    "${pack.key} emphasisBorderWidth($preferred) must clamp to 1.dp",
                    1.dp,
                    look.emphasisBorderWidth(preferred),
                )
                val stroke = look.borderStroke(color = cs.primary.copy(alpha = 0.25f), width = look.emphasisBorderWidth(preferred))
                assertEquals("${pack.key} borderStroke width for $preferred", 1.dp, stroke.width)
                val strokeColor = (stroke.brush as androidx.compose.ui.graphics.SolidColor).value
                assertTrue(
                    "${pack.key} borderStroke must enforce WCAG AA chrome contrast >= 3.0:1",
                    ColorContrast.compositedContrastRatio(strokeColor, look.cardContrastSurface) >= ColorContrast.WCAG_AA_CHROME,
                )

                val hcStroke = hcLook.borderStroke(color = cs.primary.copy(alpha = 0.25f), width = hcLook.emphasisBorderWidth(preferred))
                assertEquals("${pack.key} high-contrast borderStroke width for $preferred", 1.dp, hcStroke.width)
                val hcColor = (hcStroke.brush as androidx.compose.ui.graphics.SolidColor).value
                assertTrue(
                    "${pack.key} high-contrast borderStroke must enforce >= 4.5:1",
                    ColorContrast.compositedContrastRatio(hcColor, hcLook.cardContrastSurface) >= 4.5,
                )
            }
            assertEquals(
                "${pack.key} current map tile border width must be 1.dp",
                1.dp,
                resolveWorldMapTileBorderWidth(look = look, isCurrent = true),
            )
            assertEquals(
                "${pack.key} inactive map tile border width must be 1.dp",
                1.dp,
                resolveWorldMapTileBorderWidth(look = look, isCurrent = false),
            )
        }

        for (pack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.METRO)) {
            val cs = buildLinkpointColorScheme(firstPalette, pack)
            val extra = buildLinkpointExtraColors(firstPalette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            for (preferred in migratedPreferredWidths) {
                assertEquals(
                    "${pack.key} emphasisBorderWidth($preferred) must preserve preferred width",
                    preferred,
                    look.emphasisBorderWidth(preferred),
                )
                val stroke = look.borderStroke(color = cs.primary, width = look.emphasisBorderWidth(preferred))
                assertEquals("${pack.key} borderStroke width for $preferred", preferred, stroke.width)
            }
            assertEquals(
                "${pack.key} current map tile border width must preserve 2.dp",
                2.dp,
                resolveWorldMapTileBorderWidth(look = look, isCurrent = true),
            )
            assertEquals(
                "${pack.key} inactive map tile border width must preserve 0.5.dp",
                0.5.dp,
                resolveWorldMapTileBorderWidth(look = look, isCurrent = false),
            )
        }

        // Robolectric composition check verifying LocalLinkpointLook.current under BRUTALIST, TERMINAL, and LIQUID_GLASS.
        var observedBrutalistCurrentTile: Dp? = null
        var observedBrutalistInactiveTile: Dp? = null
        var observedBrutalistShutter: Dp? = null
        var observedTerminalEmphasis: Dp? = null
        var observedLiquidGlassInactiveTile: Dp? = null
        var observedLiquidGlassShutter: Dp? = null

        composeRule.setContent {
            LinkpointTheme(palette = firstPalette, layout = LayoutPacks.BRUTALIST) {
                val look = LocalLinkpointLook.current
                observedBrutalistCurrentTile = resolveWorldMapTileBorderWidth(look = look, isCurrent = true)
                observedBrutalistInactiveTile = resolveWorldMapTileBorderWidth(look = look, isCurrent = false)
                observedBrutalistShutter = look.emphasisBorderWidth(4.dp)
                ContactSetFilterBar(
                    sets = listOf(
                        app.linkpoint.core.tools.ContactSet(
                            id = "vip",
                            name = "VIP",
                            colorArgb = 0xFF336699L,
                            memberIds = listOf("00000000-0000-0000-0000-000000000001"),
                        ),
                    ),
                    selectedSetId = "vip",
                    friends = emptyList(),
                    onSelectSet = {},
                    onOpenManager = {},
                )
            }
            LinkpointTheme(palette = firstPalette, layout = LayoutPacks.TERMINAL) {
                observedTerminalEmphasis = LocalLinkpointLook.current.emphasisBorderWidth(1.5.dp)
            }
            LinkpointTheme(palette = firstPalette, layout = LayoutPacks.LIQUID_GLASS) {
                val look = LocalLinkpointLook.current
                observedLiquidGlassInactiveTile = resolveWorldMapTileBorderWidth(look = look, isCurrent = false)
                observedLiquidGlassShutter = look.emphasisBorderWidth(4.dp)
            }
        }

        val _ = composeRule.onNodeWithTag("contact_sets_filter_vip").assertIsDisplayed()
        assertEquals(1.dp, observedBrutalistCurrentTile)
        assertEquals(1.dp, observedBrutalistInactiveTile)
        assertEquals(1.dp, observedBrutalistShutter)
        assertEquals(1.dp, observedTerminalEmphasis)
        assertEquals(0.5.dp, observedLiquidGlassInactiveTile)
        assertEquals(4.dp, observedLiquidGlassShutter)
    }

    @Test
    fun brutalistSectionTitleRenders1dpUnderlineAndSubtleDividerEnforces1dpFloor() {
        assertEquals(
            SectionTitleDividerKind.SINGLE,
            LookResolver.sectionTitleChromeFor(NavChrome.BRUTALIST).dividerKind,
        )
        assertEquals(
            ThemedDividerStyle.SINGLE,
            sectionTitleDividerStyle(NavChrome.BRUTALIST),
        )

        val firstPalette = Palettes.ALL.first()
        composeRule.setContent {
            LinkpointTheme(palette = firstPalette, layout = brutalistPack) {
                ThemedSectionTitle(
                    title = "Grid Settings",
                    modifier = Modifier.testTag("brutalist_section_title"),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("brutalist_section_title").assertIsDisplayed()
        val dividerBounds = composeRule
            .onNodeWithTag("section_title_single_divider", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Brutalist ThemedSectionTitle underline must render with 1.dp thickness",
            1f,
            (dividerBounds.bottom - dividerBounds.top).value,
            0.25f,
        )

        for (palette in Palettes.ALL) {
            val stdCs = buildLinkpointColorScheme(palette, brutalistPack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, brutalistPack, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(brutalistPack, stdCs, stdExtra, highContrast = false)
            val stdSubtle = resolveThemedDividerStyle(stdLook, style = ThemedDividerStyle.SUBTLE)
            assertEquals(
                "${palette.key}: Brutalist SUBTLE divider must preserve 1.dp floor in standard contrast",
                1.dp,
                stdSubtle.thickness,
            )
            assertEquals(1.dp, stdSubtle.secondaryThickness)
            val stdContrast = ColorContrast.contrastRatio(stdSubtle.color, stdLook.cardContrastSurface.copy(alpha = 1f))
            assertTrue(
                "${palette.key}: Brutalist SUBTLE divider must meet WCAG AA chrome contrast >= 3.0:1, got $stdContrast",
                stdContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )

            val hcCs = buildLinkpointColorScheme(palette, brutalistPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, brutalistPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(brutalistPack, hcCs, hcExtra, highContrast = true)
            val hcSubtle = resolveThemedDividerStyle(
                look = hcLook,
                style = ThemedDividerStyle.SUBTLE,
                highContrast = true,
            )
            assertTrue(
                "${palette.key}: High-contrast Brutalist SUBTLE divider must be >= 2.dp, got ${hcSubtle.thickness}",
                hcSubtle.thickness >= 2.dp,
            )
            val hcContrast = ColorContrast.contrastRatio(hcSubtle.color, hcLook.cardContrastSurface.copy(alpha = 1f))
            assertTrue(
                "${palette.key}: High-contrast Brutalist SUBTLE divider must meet 4.5:1 contrast, got $hcContrast",
                hcContrast >= 4.5 - 0.01,
            )
        }
    }

    @Test
    fun brutalistPureColorResolversEmitOpaqueFillsAndBordersWithWcagContrast() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, brutalistPack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, brutalistPack, cs, highContrast = false)
            val look = LookResolver.resolve(brutalistPack, cs, extra, highContrast = false)

            // 1. resolveTeleportMilestoneColors: opaque when reached in Brutalist, Transparent when pending
            val reachedMilestone = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                reached = true,
                isFailed = false,
                surface = cs.surface,
                surfaceVariant = cs.surfaceVariant,
                onSurface = cs.onSurface,
                onSurfaceVariant = cs.onSurfaceVariant,
                primary = cs.primary,
                error = cs.error,
                outlineVariant = cs.outlineVariant,
                brutalist = true,
            )
            assertEquals("${palette.key}: Brutalist reached milestone must be opaque", 1f, reachedMilestone.itemBackground.alpha, 0.0001f)
            assertEquals("${palette.key}: Brutalist reached milestone border must be opaque", 1f, reachedMilestone.borderColor.alpha, 0.0001f)
            assertTrue(
                "${palette.key}: Brutalist reached milestone text contrast < 4.5:1",
                ColorContrast.contrastRatio(reachedMilestone.textTint, reachedMilestone.itemBackground) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "${palette.key}: Brutalist reached milestone border contrast < 3.0:1",
                ColorContrast.contrastRatio(reachedMilestone.borderColor, cs.surface) >= ColorContrast.WCAG_AA_CHROME,
            )
            val pendingMilestone = AccessibleControlsDefaults.resolveTeleportMilestoneColors(
                reached = false,
                isFailed = false,
                surface = cs.surface,
                surfaceVariant = cs.surfaceVariant,
                onSurface = cs.onSurface,
                onSurfaceVariant = cs.onSurfaceVariant,
                primary = cs.primary,
                error = cs.error,
                outlineVariant = cs.outlineVariant,
                brutalist = true,
            )
            assertEquals(Color.Transparent, pendingMilestone.itemBackground)

            // 2. resolveMasterAudioMuteColors: opaque for non-floating and floating when brutalist = true
            for (muted in listOf(false, true)) {
                for (tonalFloating in listOf(false, true)) {
                    val muteColors = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
                        muted = muted,
                        surface = cs.surface,
                        surfaceContainer = cs.surfaceContainerHigh,
                        primary = cs.primary,
                        primaryContainer = cs.primaryContainer,
                        onPrimaryContainer = cs.onPrimaryContainer,
                        onSurfaceVariant = cs.onSurfaceVariant,
                        error = cs.error,
                        outlineVariant = cs.outlineVariant,
                        tonalFloating = tonalFloating,
                        overlaySurfaceAlpha = look.hudOverlaySurfaceAlpha,
                        brutalist = true,
                    )
                    assertEquals(
                        "${palette.key}: Brutalist MasterAudioMuteColors(muted=$muted, floating=$tonalFloating) container must be opaque",
                        1f,
                        muteColors.containerColor.alpha,
                        0.0001f,
                    )
                    assertEquals(
                        "${palette.key}: Brutalist MasterAudioMuteColors(muted=$muted, floating=$tonalFloating) border must be opaque",
                        1f,
                        muteColors.borderColor.alpha,
                        0.0001f,
                    )
                    assertTrue(
                        "${palette.key}: Brutalist MasterAudioMuteColors icon contrast < 4.5:1",
                        ColorContrast.contrastRatio(muteColors.iconTint, muteColors.containerColor) >= ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }

            // 3. resolveTranscriptBubbleBorder & resolveChatTranscriptRowVisuals: opaque outgoing borders and fills in Brutalist
            val alertStyle = KeywordAlertStyleResolver.resolveFromAccent(
                rawAccent = extra.warn,
                baseSurface = cs.surfaceContainer,
                onSurface = cs.onSurface,
            )
            for (isHistorical in listOf(false, true)) {
                val outgoingBorder = resolveTranscriptBubbleBorder(
                    colorScheme = cs,
                    resolvedAlertStyle = alertStyle,
                    isKeywordMatch = false,
                    isHistorical = isHistorical,
                    isOutgoing = true,
                    brutalist = true,
                )
                assertEquals(
                    "${palette.key}: Brutalist outgoing transcript border (historical=$isHistorical) must be opaque",
                    1f,
                    outgoingBorder.alpha,
                    0.0001f,
                )
                val visuals = resolveChatTranscriptRowVisuals(
                    look = look,
                    colorScheme = cs,
                    resolvedAlertStyle = alertStyle,
                    isKeywordMatch = false,
                    isHistorical = isHistorical,
                    isOutgoing = true,
                    isActiveSearchMessage = false,
                )
                assertEquals(
                    "${palette.key}: Brutalist outgoing transcript container (historical=$isHistorical) must be opaque",
                    1f,
                    visuals.surfaceStyle.containerColor.alpha,
                    0.0001f,
                )
                val strokeColor = (requireNotNull(visuals.surfaceStyle.border).brush as SolidColor).value
                assertEquals(
                    "${palette.key}: Brutalist outgoing transcript borderStroke (historical=$isHistorical) must be opaque",
                    1f,
                    strokeColor.alpha,
                    0.0001f,
                )
            }
        }
    }

    private fun extractNodeBorderWidthsDp(layoutInfo: LayoutInfo): List<Dp> {
        val widths = mutableListOf<Dp>()
        for (info in layoutInfo.getModifierInfo()) {
            val modifier = info.modifier
            if (!modifier.javaClass.name.contains("BorderModifier")) continue
            val widthField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
                .mapNotNull { cls -> runCatching { cls.getDeclaredField("width") }.getOrNull() }
                .firstOrNull()
            val widthDp = widthField?.let { field ->
                field.isAccessible = true
                when (val value = field.get(modifier)) {
                    is Dp -> value
                    is Float -> value.dp
                    else -> null
                }
            }
            if (widthDp != null) {
                widths.add(widthDp)
            }
        }
        return widths
    }

    @Test
    fun brutalistSharedChromePrimitives_renderWithoutSpuriousOuterBoxBorders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.ALL.first { !it.light }
        val softKeyHost = SoftKeyHost()
        val entries = listOf(
            SubViewEntry(id = "all", label = "All", shortLabel = "ALL"),
            SubViewEntry(id = "online", label = "Online", shortLabel = "ON"),
        )
        var selectedTab by mutableStateOf("all")

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            CompositionLocalProvider(LocalSoftKeyRegistry provides softKeyHost) {
                LinkpointTheme(palette = palette, layout = brutalistPack) {
                    val state = ShellChromeState(
                        title = "Chat",
                        subtitle = "Connected",
                        balance = "L$ 500",
                        isWide = false,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = brutalistPack,
                        look = LocalLinkpointLook.current,
                    )
                    BrutalistShell(state = state) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            ThemedSegmentedSubViewBar(
                                entries = entries,
                                selectedId = selectedTab,
                                onSelect = { selectedTab = it },
                                modifier = Modifier.testTag("brutalist_segmented_bar_container"),
                                scrollable = false,
                            )
                            Row {
                                DesktopMenuBarTrigger(
                                    label = "File",
                                    expanded = false,
                                    containerColor = Color.Transparent,
                                    onClick = {},
                                    modifier = Modifier.testTag("brutalist_desktop_trigger_idle"),
                                )
                                DesktopMenuBarTrigger(
                                    label = "Edit",
                                    expanded = true,
                                    onClick = {},
                                    modifier = Modifier.testTag("brutalist_desktop_trigger_expanded"),
                                )
                            }
                            SoftKeyBar(
                                registry = softKeyHost,
                                applySystemBarPadding = false,
                                tagPrefix = "brutalist_soft_key",
                                clampToBookLeadingPane = false,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. ThemedSegmentedSubViewBar (SegStyle.TEXT): zero outer box border strokes.
        val segmentedBarNode = composeRule.onNodeWithTag("brutalist_segmented_bar_container", useUnmergedTree = true)
        val _ = segmentedBarNode.assertIsDisplayed()
        assertEquals(
            "Brutalist ThemedSegmentedSubViewBar (SegStyle.TEXT) must not force an outer 1dp box border",
            emptyList<Dp>(),
            extractSubtreeBorderWidthsDp(segmentedBarNode.fetchSemanticsNode().layoutInfo),
        )

        // 2. DesktopMenuBarTrigger: idle transparent trigger has zero border strokes, expanded trigger retains 1dp border.
        val idleTriggerNode = composeRule.onNodeWithTag("brutalist_desktop_trigger_idle", useUnmergedTree = true)
        val _ = idleTriggerNode.assertIsDisplayed()
        assertEquals(
            "Brutalist idle transparent DesktopMenuBarTrigger must not force a 1dp box border",
            emptyList<Dp>(),
            extractSubtreeBorderWidthsDp(idleTriggerNode.fetchSemanticsNode().layoutInfo),
        )
        val expandedTriggerNode = composeRule.onNodeWithTag("brutalist_desktop_trigger_expanded", useUnmergedTree = true)
        val _ = expandedTriggerNode.assertIsDisplayed()
        assertEquals(
            "Brutalist expanded DesktopMenuBarTrigger must retain its 1dp border",
            listOf(1.dp),
            extractSubtreeBorderWidthsDp(expandedTriggerNode.fetchSemanticsNode().layoutInfo),
        )

        // 3. SoftKeyHost bar: zero outer border strokes on ${tagPrefix}_bar (keeps top ThemedHorizontalDivider).
        val softKeyBarNode = composeRule.onNodeWithTag("brutalist_soft_key_bar", useUnmergedTree = true)
        val _ = softKeyBarNode.assertIsDisplayed()
        assertEquals(
            "Brutalist SoftKeyHost bar must not force a 4-sided 1dp box border",
            emptyList<Dp>(),
            extractSubtreeBorderWidthsDp(softKeyBarNode.fetchSemanticsNode().layoutInfo),
        )

        // 4. BrutalistShell bottom bar: zero outer border strokes on shell_brutalist_bar container itself.
        val brutalistBarNode = composeRule.onNodeWithTag("shell_brutalist_bar", useUnmergedTree = true)
        val _ = brutalistBarNode.assertIsDisplayed()
        assertEquals(
            "BrutalistShell shell_brutalist_bar container must not force a 4-sided 1dp box border",
            emptyList<Dp>(),
            extractNodeBorderWidthsDp(brutalistBarNode.fetchSemanticsNode().layoutInfo),
        )
    }
}
