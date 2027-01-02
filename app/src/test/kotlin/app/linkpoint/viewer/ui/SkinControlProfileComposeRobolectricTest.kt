package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CheckboxControlStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CrtStatus
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalCrtStatus
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadioControlStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.SwitchControlStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.CHAMFERED_HUD_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.CHAMFERED_HUD_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.FrostedBackdropScope
import app.linkpoint.viewer.ui.components.GLASS_SPECULAR_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.GLASS_SPECULAR_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.HAIRLINE_RULE_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.HAIRLINE_RULE_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.HairlineSliderTrackColors
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.MAC_AQUA_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.MAC_AQUA_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.MacAquaSliderOrbColors
import app.linkpoint.viewer.ui.components.PanelLeadingBadge
import app.linkpoint.viewer.ui.components.PanelLeadingDecoration
import app.linkpoint.viewer.ui.components.SEGMENTED_BLOCKS_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SEGMENTED_BLOCKS_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SEGMENTED_PILLS_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SEGMENTED_PILLS_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SHARP_BLOCK_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SHARP_BLOCK_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SKEUOMORPH_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SKEUOMORPH_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SOFT_ROUNDED_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SOFT_ROUNDED_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.STARGATE_CHEVRONS_CIRCULAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.STARGATE_CHEVRONS_LINEAR_PROGRESS_TAG
import app.linkpoint.viewer.ui.components.SheetDragHandleStyle
import app.linkpoint.viewer.ui.components.SkeuomorphRecessedLighting
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedCircularProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSheetDragHandle
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveArtDecoRuleHeaderColors
import app.linkpoint.viewer.ui.components.resolveHairlineSliderTrackColors
import app.linkpoint.viewer.ui.components.resolveLcarsCheckboxColors
import app.linkpoint.viewer.ui.components.resolveLcarsRadioColors
import app.linkpoint.viewer.ui.components.resolveLcarsSliderColors
import app.linkpoint.viewer.ui.components.resolveLcarsSwitchColors
import app.linkpoint.viewer.ui.components.resolveMacAquaSliderOrbColors
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.resolveSegmentedPillTrackGeometry
import app.linkpoint.viewer.ui.components.resolveSkeuomorphHighlightColor
import app.linkpoint.viewer.ui.components.resolveSkeuomorphRecessedLighting
import app.linkpoint.viewer.ui.components.resolveSliderActiveFillStartX
import app.linkpoint.viewer.ui.components.resolveSliderActiveFillWidth
import app.linkpoint.viewer.ui.components.resolveSliderSegmentStartX
import app.linkpoint.viewer.ui.components.resolveStargateCheckboxColors
import app.linkpoint.viewer.ui.components.resolveStargateRadioColors
import app.linkpoint.viewer.ui.components.resolveStargateSliderThumbColors
import app.linkpoint.viewer.ui.components.resolveStargateSwitchColors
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
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkinControlProfileComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun all21LayoutPacksRenderExhaustiveSkinNativeControls() {
        val palette = Palettes.ALL.first()
        composeRule.setContent {
            Column {
                for (pack in LayoutPacks.ALL) {
                    LinkpointTheme(palette = palette, layout = pack) {
                        SkinSwitchIndicator(checked = true, enabled = true)
                        SkinCheckboxIndicator(checked = true, enabled = true)
                        SkinRadioIndicator(selected = true, enabled = true)
                        SkinSlider(value = 0.5f, onValueChange = {})
                        ThemedLinearProgressIndicator(progress = { 0.5f })
                        ThemedCircularProgressIndicator(progress = { 0.5f })
                    }
                }
            }
        }
        val expectedTags = listOf(
            "skin_switch_aero",
            "skin_switch_artdeco",
            "skin_switch_editorial",
            "skin_switch_orbital",
            "skin_switch_compact",
            "skin_switch_m3_expressive",
            "skin_switch_polished",
            "skin_switch_skeuomorph",
            "skin_checkbox_aero",
            "skin_checkbox_editorial",
            "skin_checkbox_orbital",
            "skin_checkbox_compact",
            "skin_checkbox_m3_expressive",
            "skin_checkbox_polished",
            "skin_checkbox_skeuomorph",
            "skin_radio_aero",
            "skin_radio_editorial",
            "skin_radio_orbital",
            "skin_radio_compact",
            "skin_radio_m3_expressive",
            "skin_radio_polished",
            "skin_radio_skeuomorph",
        )
        for (tag in expectedTags) {
            val _ = composeRule.onNodeWithTag(tag).assertExists()
        }
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_orbital", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_compact", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_polished", useUnmergedTree = true).assertExists()

        // MAC_AQUA uses AQUA_GEL indicators; FRUTIGER_AERO uses AERO_GLOSS; LIQUID_GLASS uses FROSTED_GLASS.
        val aquaGlassTags = listOf(
            "skin_switch_glass",
            "skin_checkbox_glass",
            "skin_radio_glass",
        )
        for (tag in aquaGlassTags) {
            composeRule.onAllNodesWithTag(tag).assertCountEquals(1)
        }
        val frostedGlassTags = listOf(
            "skin_switch_frosted_glass",
            "skin_checkbox_frosted_glass",
            "skin_radio_frosted_glass",
        )
        for (tag in frostedGlassTags) {
            val _ = composeRule.onNodeWithTag(tag).assertExists()
        }

        // All 21 packs must dispatch through SkinProgressStyle to skin-native linear & circular renderers.
        val expectedProgressTagCounts = listOf(
            "skin_progress_linear_win95" to 2,
            "skin_progress_circular_win95" to 2,
            MAC_AQUA_LINEAR_PROGRESS_TAG to 1,
            MAC_AQUA_CIRCULAR_PROGRESS_TAG to 1,
            SKEUOMORPH_LINEAR_PROGRESS_TAG to 1,
            SKEUOMORPH_CIRCULAR_PROGRESS_TAG to 1,
            SEGMENTED_BLOCKS_LINEAR_PROGRESS_TAG to 2,
            SEGMENTED_BLOCKS_CIRCULAR_PROGRESS_TAG to 2,
            SEGMENTED_PILLS_LINEAR_PROGRESS_TAG to 1,
            SEGMENTED_PILLS_CIRCULAR_PROGRESS_TAG to 1,
            CHAMFERED_HUD_LINEAR_PROGRESS_TAG to 1,
            CHAMFERED_HUD_CIRCULAR_PROGRESS_TAG to 1,
            STARGATE_CHEVRONS_LINEAR_PROGRESS_TAG to 1,
            STARGATE_CHEVRONS_CIRCULAR_PROGRESS_TAG to 1,
            HAIRLINE_RULE_LINEAR_PROGRESS_TAG to 3,
            HAIRLINE_RULE_CIRCULAR_PROGRESS_TAG to 3,
            SHARP_BLOCK_LINEAR_PROGRESS_TAG to 2,
            SHARP_BLOCK_CIRCULAR_PROGRESS_TAG to 2,
            GLASS_SPECULAR_LINEAR_PROGRESS_TAG to 4,
            GLASS_SPECULAR_CIRCULAR_PROGRESS_TAG to 4,
            SOFT_ROUNDED_LINEAR_PROGRESS_TAG to 3,
            SOFT_ROUNDED_CIRCULAR_PROGRESS_TAG to 3,
        )
        for ((tag, count) in expectedProgressTagCounts) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).assertCountEquals(count)
        }
    }

    @Test
    fun orbitalFrostedBackdropScopeAlignsLocalLinkpointLookControlTokens() {
        val palette = Palettes.byKey("stargate_atlantis")
        var capturedPrimary: Color? = null
        var capturedLook: ResolvedLook? = null
        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.ORBITAL) {
                    FrostedBackdropScope(active = true) {
                        capturedPrimary = MaterialTheme.colorScheme.primary
                        capturedLook = LocalLinkpointLook.current
                        Column {
                            SkinSwitchIndicator(checked = true, enabled = true)
                            SkinCheckboxIndicator(checked = true, enabled = true)
                            SkinRadioIndicator(selected = true, enabled = true)
                            SkinSlider(value = 0.5f, onValueChange = {})
                        }
                    }
                }
            }
        }

        val primary = requireNotNull(capturedPrimary)
        val look = requireNotNull(capturedLook)
        assertEquals(
            "FrostedBackdropScope must align LocalLinkpointLook.controlTrackOn with calibrated MaterialTheme.colorScheme.primary",
            primary,
            look.controlTrackOn,
        )
        val thumbContrast = ColorContrast.contrastRatio(look.controlThumbOn, look.controlTrackOn)
        assertTrue(
            "FrostedBackdropScope controlThumbOn contrast ${"%.2f".format(thumbContrast)}:1 must be >= 4.5:1",
            thumbContrast >= ColorContrast.WCAG_AA_TEXT - 0.01,
        )
        val _ = composeRule.onNodeWithTag("skin_switch_orbital").assertExists()
        val _ = composeRule.onNodeWithTag("skin_checkbox_orbital").assertExists()
        val _ = composeRule.onNodeWithTag("skin_radio_orbital").assertExists()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_orbital", useUnmergedTree = true).assertExists()
    }

    @Test
    fun dockedAndRailLayoutPacksRenderExplicitLoginHeaders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val packToTag = listOf(
            LayoutPacks.POLISHED.key to "login_header_polished",
            LayoutPacks.COMPACT.key to "login_header_compact",
            LayoutPacks.RULE_RAIL.key to "login_header_artdeco",
            LayoutPacks.METRO.key to "login_header_metro",
            LayoutPacks.ORBITAL.key to "login_header_orbital",
            LayoutPacks.MAC_AQUA.key to "login_header_mac_aqua",
            LayoutPacks.M3_EXPRESSIVE.key to "login_header_m3_expressive",
            LayoutPacks.SKEUOMORPH.key to "login_header_skeuomorph",
        )
        app.host.setLayout(packToTag.first().first)

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        for ((layoutKey, headerTag) in packToTag) {
            composeRule.runOnUiThread {
                app.host.setLayout(layoutKey)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(headerTag).assertExists()
        }
    }

    @Test
    fun metroLoginHeaderAndStateBlockApplyLowercaseLightPivotTypographyWithTalkBackSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.METRO.key)

        composeRule.setContent {
            LinkpointApp(app.host)
        }
        composeRule.waitForIdle()

        val expectedRawSignIn = app.getString(R.string.shell_login_tab_sign_in)
        val expectedLowerSignIn = expectedRawSignIn.lowercase()
        val metroHeaderNode = composeRule.onNodeWithTag("login_header_metro", useUnmergedTree = true)
            .assertExists()
            .fetchSemanticsNode()
        val titleNode = metroHeaderNode.children.firstOrNull { child ->
            child.config.getOrNull(SemanticsProperties.Text)?.any { it.text == expectedLowerSignIn } == true
        }
        assertNotNull(
            "login_header_metro must render lowercase heading '$expectedLowerSignIn'",
            titleNode,
        )
        assertEquals(
            "login_header_metro must preserve original mixed-case label in TalkBack contentDescription",
            listOf(expectedRawSignIn),
            titleNode!!.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val layoutResults = mutableListOf<TextLayoutResult>()
        val getTextLayoutResult = titleNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertNotNull("login_header_metro text node must expose GetTextLayoutResult", getTextLayoutResult)
        assertTrue(getTextLayoutResult!!.invoke(layoutResults))
        val renderedStyle = layoutResults.single().layoutInput.style
        assertEquals("login_header_metro must use FontWeight.Light", FontWeight.Light, renderedStyle.fontWeight)
        assertEquals("login_header_metro must use -0.25.sp letterSpacing", (-0.25).sp, renderedStyle.letterSpacing)
    }

    @Test
    fun metroStateBlockAppliesLowercaseLightTypographyAndPreservesTalkBackSemantics() {
        val palette = Palettes.ALL.first()
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.METRO) {
                LinkpointStateBlock(
                    kind = StateBlockKind.OFFLINE,
                    title = "Region Offline",
                    message = "Unable to connect right now.",
                )
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithText("region offline", useUnmergedTree = true)
            .assertExists()
            .fetchSemanticsNode()
        assertEquals(
            "Metro LinkpointStateBlock must preserve mixed-case title in TalkBack contentDescription",
            listOf("Region Offline"),
            titleNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val layoutResults = mutableListOf<TextLayoutResult>()
        val getTextLayoutResult = titleNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertNotNull("LinkpointStateBlock title node must expose GetTextLayoutResult", getTextLayoutResult)
        assertTrue(getTextLayoutResult!!.invoke(layoutResults))
        val renderedStyle = layoutResults.single().layoutInput.style
        assertEquals("Metro LinkpointStateBlock title must use FontWeight.Light", FontWeight.Light, renderedStyle.fontWeight)
        assertEquals("Metro LinkpointStateBlock title must use -0.25.sp letterSpacing", (-0.25).sp, renderedStyle.letterSpacing)
    }

    @Test
    fun textBearingSwitchStylesRenderLocalizedLabelsAcrossLocalesAndFontScales() {
        val textBearingStyles = listOf(
            Triple(SwitchControlStyle.TERMINAL_BRACKET, "skin_switch_terminal", R.string.shell_skin_switch_terminal_on to R.string.shell_skin_switch_terminal_off),
            Triple(SwitchControlStyle.METRO_BLOCK, "skin_switch_metro", R.string.shell_skin_switch_metro_on to R.string.shell_skin_switch_metro_off),
            Triple(SwitchControlStyle.LCARS_PILL, "skin_switch_lcars", R.string.shell_skin_switch_on to R.string.shell_skin_switch_off),
            Triple(SwitchControlStyle.WINAMP_LED, "skin_switch_winamp", R.string.shell_skin_switch_on to R.string.shell_skin_switch_off),
            Triple(SwitchControlStyle.WIN95_BEVEL, "skin_switch_win95", R.string.shell_skin_switch_on to R.string.shell_skin_switch_off),
        )
        val styleToPack = textBearingStyles.associate { (style, _, _) ->
            style to LayoutPacks.ALL.first { LookResolver.controlProfileFor(it).switchStyle == style }
        }
        assertEquals(5, styleToPack.size)

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.ALL.first()
        var currentChecked by mutableStateOf(true)
        var currentFontScale by mutableFloatStateOf(1.0f)
        var currentLocaleTag by mutableStateOf("de")

        fun localizedContextFor(tag: String) = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            },
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val localizedContext = localizedContextFor(currentLocaleTag)
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration,
                LocalDensity provides Density(baseDensity.density, fontScale = currentFontScale),
            ) {
                Column {
                    for ((style, _, _) in textBearingStyles) {
                        val pack = styleToPack.getValue(style)
                        LinkpointTheme(palette = palette, layout = pack) {
                            SkinSwitchIndicator(checked = currentChecked, enabled = true)
                        }
                    }
                }
            }
        }

        val locales = listOf("de", "fr", "ja", "ru", "ar")
        for (localeTag in locales) {
            val expectedCtx = localizedContextFor(localeTag)
            for (scale in listOf(1.0f, 2.0f)) {
                for (checked in listOf(true, false)) {
                    composeRule.runOnUiThread {
                        currentLocaleTag = localeTag
                        currentFontScale = scale
                        currentChecked = checked
                    }
                    composeRule.waitForIdle()
                    for ((_, tag, resPair) in textBearingStyles) {
                        val expectedText = expectedCtx.getString(if (checked) resPair.first else resPair.second)
                        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                        val _ = node.assertExists()
                        val _ = node.assert(
                            !hasText(expectedText, substring = true) and
                                !hasAnyDescendant(hasText(expectedText, substring = true)),
                        )
                        val bounds = node.getBoundsInRoot()
                        assertTrue(
                            "Expected non-zero width for $tag in $localeTag at ${scale}x (got ${bounds.right - bounds.left})",
                            (bounds.right - bounds.left) > 0.dp,
                        )
                        assertTrue(
                            "Expected non-zero height for $tag in $localeTag at ${scale}x (got ${bounds.bottom - bounds.top})",
                            (bounds.bottom - bounds.top) > 0.dp,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun chamferedSliderRendersWithoutCrashingOnNarrowWidths() {
        val palette = Palettes.ALL.first()
        val chamferPacks = listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)
        val widths = listOf(12.dp, 24.dp, 48.dp, 120.dp)
        var sliderValue by mutableFloatStateOf(0.5f)
        var sliderEnabled by mutableStateOf(true)

        for (pack in chamferPacks) {
            assertEquals(SliderTrackStyle.CHAMFERED, LookResolver.controlProfileFor(pack).sliderTrackStyle)
        }

        composeRule.setContent {
            Column {
                for (pack in chamferPacks) {
                    LinkpointTheme(palette = palette, layout = pack) {
                        for (width in widths) {
                            Box(modifier = Modifier.width(width)) {
                                SkinSlider(
                                    value = sliderValue,
                                    onValueChange = { sliderValue = it },
                                    enabled = sliderEnabled,
                                    modifier = Modifier.testTag("chamfer_slider_${pack.key}_${width.value.toInt()}"),
                                )
                            }
                        }
                    }
                }
            }
        }

        val states = listOf(
            0f to true,
            0.5f to true,
            1f to true,
            0.5f to false,
            0f to false,
        )
        for ((targetValue, targetEnabled) in states) {
            composeRule.runOnUiThread {
                sliderValue = targetValue
                sliderEnabled = targetEnabled
            }
            composeRule.waitForIdle()
            for (pack in chamferPacks) {
                for (width in widths) {
                    val node = composeRule
                        .onNodeWithTag("chamfer_slider_${pack.key}_${width.value.toInt()}")
                    val _ = node.assertExists()
                    val bounds = node.getBoundsInRoot()
                    assertTrue(
                        "Expected non-zero width for ${pack.key} at $width (value=$targetValue, enabled=$targetEnabled)",
                        (bounds.right - bounds.left) > 0.dp,
                    )
                    assertTrue(
                        "Expected non-zero height for ${pack.key} at $width (value=$targetValue, enabled=$targetEnabled)",
                        (bounds.bottom - bounds.top) > 0.dp,
                    )
                }
            }
        }
    }

    @Test
    fun m3ExpressiveSectionTitleRendersLeadingPillAndM3ChromeComposesCleanly() {
        val palette = Palettes.ALL.first()
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = activePack) {
                Column {
                    ThemedSectionTitle(title = "Display")
                    PanelLeadingDecoration(
                        badge = PanelLeadingBadge.M3_PILL,
                        accentColor = MaterialTheme.colorScheme.primary,
                    )
                    ThemedSheetDragHandle(
                        style = SheetDragHandleStyle.ROUNDED_PILL,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedHudChip(
                        label = "Inactive",
                        onClick = {},
                    )
                    ThemedHudChip(
                        label = "Active",
                        selected = true,
                        onClick = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("section_title_m3_expressive_pill", useUnmergedTree = true)
            .assertExists()

        // Non-M3 packs must not render the M3 Expressive section title pill
        for (nonM3Pack in listOf(LayoutPacks.POLISHED, LayoutPacks.SWISS)) {
            composeRule.runOnUiThread { activePack = nonM3Pack }
            composeRule.waitForIdle()
            composeRule
                .onNodeWithTag("section_title_m3_expressive_pill", useUnmergedTree = true)
                .assertDoesNotExist()
        }
    }

    @Test
    fun artDecoHeadersAndSectionTitlesRenderWithin360DpAtDefaultAnd130PercentFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.ALL.first()
        var currentFontScale by mutableFloatStateOf(1.0f)

        app.host.setLayout(LayoutPacks.RULE_RAIL.key)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = currentFontScale),
            ) {
                Column(modifier = Modifier.width(360.dp)) {
                    LinkpointTheme(palette = palette, layout = LayoutPacks.RULE_RAIL) {
                        ThemedSectionTitle(
                            title = "Editorial Section",
                            fillMaxWidth = true,
                            modifier = Modifier.testTag("artdeco_section_title"),
                        )
                    }
                    LinkpointApp(app.host)
                }
            }
        }

        for (scale in listOf(1.0f, 1.3f)) {
            composeRule.runOnUiThread {
                currentFontScale = scale
            }
            composeRule.waitForIdle()

            val sectionNode = composeRule.onNodeWithTag("artdeco_section_title")
            val _ = sectionNode.assertExists()
            val sectionBounds = sectionNode.getBoundsInRoot()
            assertTrue(
                "Art Deco section title width should be positive at ${scale}x",
                (sectionBounds.right - sectionBounds.left) > 0.dp,
            )
            assertTrue(
                "Art Deco section title should fit within 360.dp at ${scale}x (right=${sectionBounds.right})",
                sectionBounds.right <= 360.dp,
            )

            val headerNode = composeRule.onNodeWithTag("login_header_artdeco")
            val _ = headerNode.assertExists()
            val headerBounds = headerNode.getBoundsInRoot()
            assertTrue(
                "Art Deco login header width should be positive at ${scale}x",
                (headerBounds.right - headerBounds.left) > 0.dp,
            )
            assertTrue(
                "Art Deco login header should fit within 360.dp at ${scale}x (right=${headerBounds.right})",
                headerBounds.right <= 360.dp,
            )
        }
    }

    @Test
    fun artDecoLoginHeaderUsesCanonicalRuleHeadFramingWithoutDuplicateCardTopRule() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.RULE_RAIL.key)
        app.host.setPalette("deco")

        composeRule.setContent {
            Column(modifier = Modifier.width(360.dp)) {
                LinkpointApp(app.host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_header_artdeco").assertExists()
        composeRule.onNodeWithTag("login_card_shell_top_rule", useUnmergedTree = true).assertDoesNotExist()

        val topDivider = composeRule.onNodeWithTag("art_deco_rule_header_top_divider", useUnmergedTree = true)
        val eyebrow = composeRule.onNodeWithTag("art_deco_rule_header_eyebrow", useUnmergedTree = true)
        val subtitle = composeRule.onNodeWithTag("art_deco_rule_header_subtitle", useUnmergedTree = true)
        val bottomDivider = composeRule.onNodeWithTag("art_deco_rule_header_bottom_divider", useUnmergedTree = true)

        val _ = topDivider.assertExists()
        val _ = eyebrow.assertExists()
        val _ = subtitle.assertExists()
        val _ = bottomDivider.assertExists()

        val topBounds = topDivider.getBoundsInRoot()
        val eyebrowBounds = eyebrow.getBoundsInRoot()
        val subtitleBounds = subtitle.getBoundsInRoot()
        val bottomBounds = bottomDivider.getBoundsInRoot()

        assertTrue(
            "Top double-hairline Art Deco divider should be ~6dp tall (got ${topBounds.bottom - topBounds.top})",
            (topBounds.bottom - topBounds.top) >= 5.dp,
        )
        assertTrue(
            "Bottom single hairline divider should be <= 2dp tall (got ${bottomBounds.bottom - bottomBounds.top})",
            (bottomBounds.bottom - bottomBounds.top) <= 2.dp,
        )
        assertTrue(
            "Top divider ($topBounds) must sit above eyebrow ($eyebrowBounds)",
            topBounds.bottom <= eyebrowBounds.top + 0.5.dp,
        )
        assertTrue(
            "Eyebrow ($eyebrowBounds) must stack above subtitle ($subtitleBounds)",
            eyebrowBounds.bottom <= subtitleBounds.top + 0.5.dp,
        )
        assertTrue(
            "Subtitle ($subtitleBounds) must sit above bottom hairline ($bottomBounds)",
            subtitleBounds.bottom <= bottomBounds.top + 0.5.dp,
        )

        val eyebrowResults = mutableListOf<TextLayoutResult>()
        val _ = eyebrow
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(eyebrowResults)
        assertEquals(1, eyebrowResults.size)
        assertEquals(TextAlign.Center, eyebrowResults.single().layoutInput.style.textAlign)

        val subtitleResults = mutableListOf<TextLayoutResult>()
        val _ = subtitle
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(subtitleResults)
        assertEquals(1, subtitleResults.size)
        assertEquals(TextAlign.Center, subtitleResults.single().layoutInput.style.textAlign)
    }

    @Test
    fun artDecoLoginHeaderStacksEyebrowAndSubtitleWithoutTruncationAcrossLocalesAndFontScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("deco")
        var currentLocaleTag by mutableStateOf("en")
        var currentFontScale by mutableFloatStateOf(1.0f)

        fun localizedContextFor(tag: String) = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            },
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val localizedContext = localizedContextFor(currentLocaleTag)
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration,
                LocalDensity provides Density(baseDensity.density, fontScale = currentFontScale),
            ) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.RULE_RAIL) {
                    val look = LocalLinkpointLook.current
                    Column(modifier = Modifier.width(360.dp)) {
                        LoginCardShell(
                            layout = LayoutPacks.RULE_RAIL,
                            look = look,
                            glassEnabled = false,
                        ) {
                            LoginBrandHeader(brandHeader = "Linkpoint")
                        }
                    }
                }
            }
        }

        val locales = listOf("en", "es")
        val fontScales = listOf(1.0f, 1.5f, 2.0f)

        for (localeTag in locales) {
            val expectedCtx = localizedContextFor(localeTag)
            val expectedEyebrow = expectedCtx.getString(R.string.settings_theme_pack_rule_rail_name).uppercase()
            val expectedSubtitle = expectedCtx.getString(R.string.shell_login_tab_sign_in).uppercase()
            for (scale in fontScales) {
                composeRule.runOnUiThread {
                    currentLocaleTag = localeTag
                    currentFontScale = scale
                }
                composeRule.waitForIdle()

                val ctx = "locale=$localeTag fontScale=$scale"
                composeRule.onNodeWithTag("login_card_shell_top_rule", useUnmergedTree = true).assertDoesNotExist()

                val headerNode = composeRule.onNodeWithTag("login_header_artdeco", useUnmergedTree = true)
                val _ = headerNode.assertExists()
                val headerBounds = headerNode.getBoundsInRoot()
                assertTrue(
                    "$ctx header width must fit within 360.dp (right=${headerBounds.right})",
                    headerBounds.right <= 360.dp + 0.5.dp,
                )

                val eyebrowNode = composeRule.onNodeWithTag("art_deco_rule_header_eyebrow", useUnmergedTree = true)
                val subtitleNode = composeRule.onNodeWithTag("art_deco_rule_header_subtitle", useUnmergedTree = true)
                val _ = eyebrowNode.assert(hasText(expectedEyebrow))
                val _ = subtitleNode.assert(hasText(expectedSubtitle))

                val eyebrowResults = mutableListOf<TextLayoutResult>()
                val _ = eyebrowNode
                    .fetchSemanticsNode()
                    .config[SemanticsActions.GetTextLayoutResult]
                    .action
                    ?.invoke(eyebrowResults)
                assertEquals("$ctx eyebrow expected single TextLayoutResult", 1, eyebrowResults.size)
                val eyebrowLayout = eyebrowResults.single()
                assertEquals("$ctx eyebrow must stay on one line", 1, eyebrowLayout.lineCount)
                assertFalse("$ctx eyebrow '$expectedEyebrow' must not overflow", eyebrowLayout.hasVisualOverflow)
                assertFalse("$ctx eyebrow '$expectedEyebrow' must not ellipsize", eyebrowLayout.isLineEllipsized(0))
                assertEquals("$ctx eyebrow must be centered", TextAlign.Center, eyebrowLayout.layoutInput.style.textAlign)
                assertTrue(
                    "$ctx eyebrow tracking must be capped at <= ${LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING}sp (got ${eyebrowLayout.layoutInput.style.letterSpacing})",
                    eyebrowLayout.layoutInput.style.letterSpacing.value <= LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING + 0.01f,
                )

                val subtitleResults = mutableListOf<TextLayoutResult>()
                val _ = subtitleNode
                    .fetchSemanticsNode()
                    .config[SemanticsActions.GetTextLayoutResult]
                    .action
                    ?.invoke(subtitleResults)
                assertEquals("$ctx subtitle expected single TextLayoutResult", 1, subtitleResults.size)
                val subtitleLayout = subtitleResults.single()
                assertEquals("$ctx subtitle must stay on one line", 1, subtitleLayout.lineCount)
                assertFalse("$ctx subtitle '$expectedSubtitle' must not overflow", subtitleLayout.hasVisualOverflow)
                assertFalse("$ctx subtitle '$expectedSubtitle' must not ellipsize", subtitleLayout.isLineEllipsized(0))
                assertEquals("$ctx subtitle must be centered", TextAlign.Center, subtitleLayout.layoutInput.style.textAlign)
                assertTrue(
                    "$ctx subtitle tracking must be capped at <= ${LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING}sp (got ${subtitleLayout.layoutInput.style.letterSpacing})",
                    subtitleLayout.layoutInput.style.letterSpacing.value <= LayoutPacks.MAX_LABEL_SMALL_LETTER_SPACING + 0.01f,
                )

                val eyebrowBounds = eyebrowNode.getBoundsInRoot()
                val subtitleBounds = subtitleNode.getBoundsInRoot()
                assertTrue(
                    "$ctx eyebrow ($eyebrowBounds) must stack above subtitle ($subtitleBounds)",
                    eyebrowBounds.bottom <= subtitleBounds.top + 0.5.dp,
                )
            }
        }
    }

    @Test
    fun artDecoLoginHeaderMeetsWcagAaContrastAgainstBackgroundAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val layout = LayoutPacks.RULE_RAIL
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val colors = resolveArtDecoRuleHeaderColors(
                colorScheme = cs,
                surfaceBackground = cs.background,
            )
            val eyebrowRatio = ColorContrast.contrastRatio(colors.eyebrow, cs.background)
            if (eyebrowRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                failures += "${palette.key} eyebrow contrast ${"%.2f".format(eyebrowRatio)}:1 < 4.5:1 against background"
            }
            val subtitleRatio = ColorContrast.contrastRatio(colors.subtitle, cs.background)
            if (subtitleRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                failures += "${palette.key} subtitle contrast ${"%.2f".format(subtitleRatio)}:1 < 4.5:1 against background"
            }

            val standardMetallic = resolveArtDecoMetallicStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = false,
                isFocused = true,
                surfaceBackground = cs.background,
            )
            val solidRatio = ColorContrast.contrastRatio(standardMetallic.solidColor, cs.background)
            if (solidRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                failures += "${palette.key} metallic solidColor contrast ${"%.2f".format(solidRatio)}:1 < 3.0:1 against background"
            }
            val subtleRatio = ColorContrast.contrastRatio(standardMetallic.subtleColor, cs.background)
            if (subtleRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                failures += "${palette.key} metallic subtleColor contrast ${"%.2f".format(subtleRatio)}:1 < 3.0:1 against background"
            }

            val highContrastMetallic = resolveArtDecoMetallicStyle(
                metallic = extra.metallic,
                fallbackAccent = cs.primary,
                reducedMotion = false,
                highContrast = true,
                isFocused = true,
                surfaceBackground = cs.background,
            )
            val hcSolidRatio = ColorContrast.contrastRatio(highContrastMetallic.solidColor, cs.background)
            if (hcSolidRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                failures += "${palette.key} high-contrast metallic solidColor contrast ${"%.2f".format(hcSolidRatio)}:1 < 4.5:1 against background"
            }
        }
        assertTrue("Art Deco login header contrast failures:\n${failures.joinToString("\n")}", failures.isEmpty())

        val decoPalette = Palettes.byKey("deco")
        val decoCs = buildLinkpointColorScheme(decoPalette, layout)
        assertNotEquals("deco background and surface should be distinct", decoCs.background, decoCs.surface)
        val expectedColors = resolveArtDecoRuleHeaderColors(
            colorScheme = decoCs,
            surfaceBackground = decoCs.background,
        )

        composeRule.setContent {
            LinkpointTheme(palette = decoPalette, layout = layout) {
                Column(modifier = Modifier.width(360.dp)) {
                    LoginBrandHeader(brandHeader = "Linkpoint")
                }
            }
        }
        composeRule.waitForIdle()

        val eyebrowResults = mutableListOf<TextLayoutResult>()
        val _ = composeRule
            .onNodeWithTag("art_deco_rule_header_eyebrow", useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(eyebrowResults)
        assertEquals(expectedColors.eyebrow, eyebrowResults.single().layoutInput.style.color)

        val subtitleResults = mutableListOf<TextLayoutResult>()
        val _ = composeRule
            .onNodeWithTag("art_deco_rule_header_subtitle", useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(subtitleResults)
        assertEquals(expectedColors.subtitle, subtitleResults.single().layoutInput.style.color)
    }

    @Test
    fun winampRadioBevelWellAndSharpBeveledSliderGrooveRenderAcrossStatesAndWidths() {
        val palette = Palettes.ALL.first()
        val winampProfile = LookResolver.controlProfileFor(LayoutPacks.WINAMP)
        val win95Profile = LookResolver.controlProfileFor(LayoutPacks.WIN95)
        assertEquals(CheckboxControlStyle.WINAMP_LED, winampProfile.checkboxStyle)
        assertEquals(RadioControlStyle.WINAMP_LED, winampProfile.radioStyle)
        assertEquals(SliderThumbStyle.WINAMP_FADER, winampProfile.sliderThumbStyle)
        assertEquals(SliderTrackStyle.SHARP, winampProfile.sliderTrackStyle)
        assertEquals(SliderThumbStyle.WIN95_BEVEL, win95Profile.sliderThumbStyle)
        assertEquals(SliderTrackStyle.SHARP, win95Profile.sliderTrackStyle)

        val bevelPacks = listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95)
        val widths = listOf(24.dp, 120.dp, 240.dp)
        val fractions = listOf(0f, 0.5f, 1f)
        var checkedBox by mutableStateOf(false)
        var selectedRadio by mutableStateOf(false)

        composeRule.setContent {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                LinkpointTheme(palette = palette, layout = LayoutPacks.WINAMP) {
                    SkinCheckboxIndicator(
                        checked = checkedBox,
                        enabled = true,
                    )
                    SkinRadioIndicator(
                        selected = selectedRadio,
                        enabled = true,
                    )
                }
                for (pack in bevelPacks) {
                    LinkpointTheme(palette = palette, layout = pack) {
                        for (width in widths) {
                            for ((idx, frac) in fractions.withIndex()) {
                                Box(modifier = Modifier.width(width)) {
                                    SkinSlider(
                                        value = frac,
                                        onValueChange = {},
                                        modifier = Modifier.testTag(
                                            "bevel_slider_${pack.key}_${width.value.toInt()}_$idx",
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        for (active in listOf(false, true)) {
            checkedBox = active
            selectedRadio = active
            composeRule.waitForIdle()

            val checkboxNode = composeRule.onNodeWithTag("skin_checkbox_winamp")
            val _ = checkboxNode.assertExists()
            val checkboxBounds = checkboxNode.getBoundsInRoot()
            assertTrue("WINAMP checkbox width > 0dp", (checkboxBounds.right - checkboxBounds.left) > 0.dp)
            assertTrue("WINAMP checkbox height > 0dp", (checkboxBounds.bottom - checkboxBounds.top) > 0.dp)

            val checkNode = composeRule.onNodeWithTag("skin_checkbox_winamp_check", useUnmergedTree = true)
            if (active) {
                val _ = checkNode.assertExists()
            } else {
                checkNode.assertDoesNotExist()
            }

            val radioNode = composeRule.onNodeWithTag("skin_radio_winamp")
            val _ = radioNode.assertExists()
            val radioBounds = radioNode.getBoundsInRoot()
            assertTrue("WINAMP radio width > 0dp", (radioBounds.right - radioBounds.left) > 0.dp)
            assertTrue("WINAMP radio height > 0dp", (radioBounds.bottom - radioBounds.top) > 0.dp)

            val dotNode = composeRule.onNodeWithTag("skin_radio_winamp_dot", useUnmergedTree = true)
            if (active) {
                val _ = dotNode.assertExists()
            } else {
                dotNode.assertDoesNotExist()
            }
        }

        for (pack in bevelPacks) {
            for (width in widths) {
                for (idx in fractions.indices) {
                    val sliderNode = composeRule.onNodeWithTag(
                        "bevel_slider_${pack.key}_${width.value.toInt()}_$idx",
                    )
                    val _ = sliderNode.assertExists()
                    val bounds = sliderNode.getBoundsInRoot()
                    assertTrue(
                        "${pack.key} slider at $width must render with positive width",
                        (bounds.right - bounds.left) > 0.dp,
                    )
                    assertTrue(
                        "${pack.key} slider at $width must render with positive height",
                        (bounds.bottom - bounds.top) > 0.dp,
                    )
                }
            }
        }
    }

    @Test
    fun macAquaSliderThumbRendersWithGlassEnabledAndDisabled() {
        val macAquaPack = LayoutPacks.MAC_AQUA
        assertEquals(SliderThumbStyle.AQUA_ORB, LookResolver.controlProfileFor(macAquaPack).sliderThumbStyle)

        val paletteKeys = listOf("aqua_pinstripe", "paper")
        var activePaletteKey by mutableStateOf(paletteKeys.first())
        var glassEnabled by mutableStateOf(true)
        var capturedOrbColors by mutableStateOf<MacAquaSliderOrbColors?>(null)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.requireByKey(activePaletteKey), layout = macAquaPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    capturedOrbColors = resolveMacAquaSliderOrbColors(
                        colorScheme = MaterialTheme.colorScheme,
                        specularHighlight = LocalLinkpoint.current.specularHighlight,
                        policy = MacAquaAccessibilityPolicy.from(
                            LocalLinkpointLook.current,
                            glassEnabled = glassEnabled,
                        ),
                    )
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                    )
                }
            }
        }

        for (paletteKey in paletteKeys) {
            for (enabled in listOf(true, false)) {
                composeRule.runOnUiThread {
                    activePaletteKey = paletteKey
                    glassEnabled = enabled
                }
                composeRule.waitForIdle()
                val thumbNode = composeRule.onNodeWithTag("skin_slider_thumb_aqua", useUnmergedTree = true)
                val _ = thumbNode.assertExists()
                val bounds = thumbNode.getBoundsInRoot()
                assertTrue(
                    "Expected non-zero width for skin_slider_thumb_aqua ($paletteKey, glassEnabled=$enabled, got ${bounds.right - bounds.left})",
                    (bounds.right - bounds.left) > 0.dp,
                )
                assertTrue(
                    "Expected non-zero height for skin_slider_thumb_aqua ($paletteKey, glassEnabled=$enabled, got ${bounds.bottom - bounds.top})",
                    (bounds.bottom - bounds.top) > 0.dp,
                )
                val orb = requireNotNull(capturedOrbColors)
                val orbPeak = if (enabled) orb.orbGel.specularPeakSurface else orb.orbGel.base.copy(alpha = 1f)
                assertTrue(
                    "Slider orb border contrast < 3.0 ($paletteKey, glassEnabled=$enabled)",
                    ColorContrast.contrastRatio(orb.border, orb.orbGel.base) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Slider orb border peak contrast < 3.0 ($paletteKey, glassEnabled=$enabled)",
                    ColorContrast.contrastRatio(orb.border, orbPeak) >= ColorContrast.WCAG_AA_CHROME,
                )
                if (!enabled) {
                    assertEquals(1f, orb.orbGel.base.alpha, 1e-6f)
                    assertEquals(1f, orb.border.alpha, 1e-6f)
                }
            }
        }
    }

    @Test
    fun hairlineSliderResolvesControlBorderAndControlTrackOnTokens() {
        val hairlinePacks = listOf(LayoutPacks.SWISS, LayoutPacks.PRESS)
        val paletteKeys = listOf("cyber_ice", "paper", "noir")
        var activePair by mutableStateOf(paletteKeys.first() to hairlinePacks.first())
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedColors by mutableStateOf<HairlineSliderTrackColors?>(null)

        for (pack in hairlinePacks) {
            assertEquals(SliderTrackStyle.HAIRLINE, LookResolver.controlProfileFor(pack).sliderTrackStyle)
        }

        composeRule.setContent {
            val (paletteKey, pack) = activePair
            LinkpointTheme(palette = Palettes.requireByKey(paletteKey), layout = pack) {
                val look = LocalLinkpointLook.current
                capturedLook = look
                capturedColors = resolveHairlineSliderTrackColors(look)
                SkinSlider(
                    value = 0.6f,
                    onValueChange = {},
                    modifier = Modifier.testTag("hairline_slider_${pack.key}"),
                )
            }
        }

        for (paletteKey in paletteKeys) {
            for (pack in hairlinePacks) {
                activePair = paletteKey to pack
                composeRule.waitForIdle()

                val look = requireNotNull(capturedLook)
                val colors = requireNotNull(capturedColors)
                val ctx = "$paletteKey/${pack.key}"
                assertEquals("$ctx hairline base track must use resolved.controlBorder", look.controlBorder, colors.trackColor)
                assertEquals("$ctx hairline end ticks must use resolved.controlBorder", look.controlBorder, colors.endTickColor)
                assertEquals("$ctx hairline active fill must use resolved.controlTrackOn", look.controlTrackOn, colors.activeTrackColor)

                val _ = composeRule.onNodeWithTag("hairline_slider_${pack.key}").assertExists()
            }
        }
    }

    @Test
    fun m3ExpressiveSliderRendersVerticalBarThumb() {
        assertEquals(
            SliderThumbStyle.M3_EXPRESSIVE_BAR,
            LookResolver.controlProfileFor(LayoutPacks.M3_EXPRESSIVE).sliderThumbStyle,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.M3_EXPRESSIVE) {
                Box(modifier = Modifier.width(200.dp)) {
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                        modifier = Modifier.testTag("m3_expressive_slider"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("m3_expressive_slider").assertExists()
        val thumbNode = composeRule.onNodeWithTag("skin_slider_thumb_m3_expressive", useUnmergedTree = true)
        val _ = thumbNode.assertExists()
        val thumbBounds = thumbNode.getBoundsInRoot()
        val thumbWidth = thumbBounds.right - thumbBounds.left
        val thumbHeight = thumbBounds.bottom - thumbBounds.top
        assertTrue(
            "Expected M3 Expressive vertical bar thumb (height > width), got $thumbWidth x $thumbHeight",
            thumbHeight > thumbWidth,
        )
    }

    @Test
    fun lcarsRadioIndicatorTogglesWithSelectionAndSwitchTagMeasuresPillContainer() {
        val palette = Palettes.ALL.first()
        var selected by mutableStateOf(false)
        var checked by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LCARS) {
                Column {
                    SkinRadioIndicator(selected = selected, enabled = true)
                    SkinSwitchIndicator(checked = checked, enabled = true)
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("skin_radio_lcars", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("skin_radio_lcars_indicator", useUnmergedTree = true).assertDoesNotExist()

        val uncheckedBounds = composeRule.onNodeWithTag("skin_switch_lcars", useUnmergedTree = true).getBoundsInRoot()
        assertTrue(
            "Expected LCARS switch container width >= 64.dp when unchecked (got ${uncheckedBounds.right - uncheckedBounds.left})",
            (uncheckedBounds.right - uncheckedBounds.left) >= 64.dp,
        )
        assertTrue(
            "Expected LCARS switch container height >= 28.dp when unchecked (got ${uncheckedBounds.bottom - uncheckedBounds.top})",
            (uncheckedBounds.bottom - uncheckedBounds.top) >= 28.dp,
        )

        composeRule.runOnUiThread {
            selected = true
            checked = true
        }
        composeRule.waitForIdle()

        val radioIndicator = composeRule.onNodeWithTag("skin_radio_lcars_indicator", useUnmergedTree = true)
        val _ = radioIndicator.assertExists()
        val radioIndicatorBounds = radioIndicator.getBoundsInRoot()
        assertTrue(
            "Expected non-zero LCARS radio indicator width (got ${radioIndicatorBounds.right - radioIndicatorBounds.left})",
            (radioIndicatorBounds.right - radioIndicatorBounds.left) > 0.dp,
        )
        assertTrue(
            "Expected non-zero LCARS radio indicator height (got ${radioIndicatorBounds.bottom - radioIndicatorBounds.top})",
            (radioIndicatorBounds.bottom - radioIndicatorBounds.top) > 0.dp,
        )

        val checkedBounds = composeRule.onNodeWithTag("skin_switch_lcars", useUnmergedTree = true).getBoundsInRoot()
        assertTrue(
            "Expected LCARS switch container width >= 64.dp when checked (got ${checkedBounds.right - checkedBounds.left})",
            (checkedBounds.right - checkedBounds.left) >= 64.dp,
        )
        assertTrue(
            "Expected LCARS switch container height >= 28.dp when checked (got ${checkedBounds.bottom - checkedBounds.top})",
            (checkedBounds.bottom - checkedBounds.top) >= 28.dp,
        )

        composeRule.runOnUiThread {
            selected = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skin_radio_lcars_indicator", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun lcarsThemedSwitchClearsDecorativeLabelSemanticsWhileKeepingToggleRole() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val onLabel = app.getString(R.string.shell_skin_switch_on)
        val offLabel = app.getString(R.string.shell_skin_switch_off)
        var checked by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                ThemedSwitch(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    modifier = Modifier.testTag("lcars_themed_switch"),
                )
            }
        }

        val switchNode = composeRule.onNodeWithTag("lcars_themed_switch")
        val indicatorNode = composeRule.onNodeWithTag("skin_switch_lcars", useUnmergedTree = true)
        val noDecorativeText = !hasText(onLabel, substring = true) and
            !hasText(offLabel, substring = true) and
            !hasAnyDescendant(hasText(onLabel, substring = true)) and
            !hasAnyDescendant(hasText(offLabel, substring = true))

        composeRule.waitForIdle()
        val _ = switchNode
            .assertExists()
            .assert(isToggleable())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertIsOff()
            .assert(noDecorativeText)
        val _ = indicatorNode.assertExists().assert(noDecorativeText)

        val _ = switchNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Expected clicking LCARS ThemedSwitch to toggle checked state on", checked)

        val _ = switchNode
            .assert(isToggleable())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertIsOn()
            .assert(noDecorativeText)
        val _ = indicatorNode.assertExists().assert(noDecorativeText)
    }

    @Test
    fun winampWin95AndMetroThemedSwitchesClearDecorativeLabelSemanticsWhileKeepingToggleRole() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        data class SwitchCase(
            val pack: LayoutPack,
            val expectedStyle: SwitchControlStyle,
            val switchTag: String,
            val indicatorTag: String,
            val onLabel: String,
            val offLabel: String,
        )
        val cases = listOf(
            SwitchCase(
                pack = LayoutPacks.WINAMP,
                expectedStyle = SwitchControlStyle.WINAMP_LED,
                switchTag = "winamp_themed_switch",
                indicatorTag = "skin_switch_winamp",
                onLabel = app.getString(R.string.shell_skin_switch_on),
                offLabel = app.getString(R.string.shell_skin_switch_off),
            ),
            SwitchCase(
                pack = LayoutPacks.WIN95,
                expectedStyle = SwitchControlStyle.WIN95_BEVEL,
                switchTag = "win95_themed_switch",
                indicatorTag = "skin_switch_win95",
                onLabel = app.getString(R.string.shell_skin_switch_on),
                offLabel = app.getString(R.string.shell_skin_switch_off),
            ),
            SwitchCase(
                pack = LayoutPacks.METRO,
                expectedStyle = SwitchControlStyle.METRO_BLOCK,
                switchTag = "metro_themed_switch",
                indicatorTag = "skin_switch_metro",
                onLabel = app.getString(R.string.shell_skin_switch_metro_on),
                offLabel = app.getString(R.string.shell_skin_switch_metro_off),
            ),
        )
        for (testCase in cases) {
            assertEquals(
                testCase.expectedStyle,
                LookResolver.controlProfileFor(testCase.pack).switchStyle,
            )
        }
        val checkedStates = cases.associate { it.switchTag to mutableStateOf(false) }

        composeRule.setContent {
            Column {
                for (testCase in cases) {
                    val checkedState = checkedStates.getValue(testCase.switchTag)
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = testCase.pack) {
                        ThemedSwitch(
                            checked = checkedState.value,
                            onCheckedChange = { checkedState.value = it },
                            modifier = Modifier.testTag(testCase.switchTag),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        for (testCase in cases) {
            val switchNode = composeRule.onNodeWithTag(testCase.switchTag)
            val indicatorNode = composeRule.onNodeWithTag(testCase.indicatorTag, useUnmergedTree = true)
            val noDecorativeText = !hasText(testCase.onLabel, substring = true) and
                !hasText(testCase.offLabel, substring = true) and
                !hasAnyDescendant(hasText(testCase.onLabel, substring = true)) and
                !hasAnyDescendant(hasText(testCase.offLabel, substring = true))

            val _ = switchNode
                .assertExists()
                .assert(isToggleable())
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assertIsOff()
                .assert(noDecorativeText)
            val _ = indicatorNode.assertExists().assert(noDecorativeText)

            val _ = switchNode.performClick()
            composeRule.waitForIdle()
            assertTrue(
                "Expected clicking ${testCase.switchTag} to toggle checked state on",
                checkedStates.getValue(testCase.switchTag).value,
            )

            val _ = switchNode
                .assert(isToggleable())
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assertIsOn()
                .assert(noDecorativeText)
            val _ = indicatorNode.assertExists().assert(noDecorativeText)
        }
    }

    @Test
    fun lcarsSliderRendersTaggedPillThumbWithNonZeroBounds() {
        assertEquals(
            SliderThumbStyle.LCARS_PILL,
            LookResolver.controlProfileFor(LayoutPacks.LCARS).sliderThumbStyle,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Box(modifier = Modifier.width(200.dp)) {
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                        modifier = Modifier.testTag("lcars_slider"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lcars_slider").assertExists()
        val thumbNode = composeRule.onNodeWithTag("skin_slider_thumb_lcars", useUnmergedTree = true)
        val _ = thumbNode.assertExists()
        val thumbBounds = thumbNode.getBoundsInRoot()
        val thumbWidth = thumbBounds.right - thumbBounds.left
        val thumbHeight = thumbBounds.bottom - thumbBounds.top
        assertTrue(
            "Expected non-zero LCARS slider thumb width (got $thumbWidth)",
            thumbWidth > 0.dp,
        )
        assertTrue(
            "Expected non-zero LCARS slider thumb height (got $thumbHeight)",
            thumbHeight > 0.dp,
        )
    }

    @Test
    fun skeuomorphControlsRenderTopLitRecessedLightingAndAnimatedSwitchTravelInLightAndDarkPalettes() {
        val profile = LookResolver.controlProfileFor(LayoutPacks.SKEUOMORPH)
        assertEquals(SwitchControlStyle.SKEUOMORPH_GROOVE, profile.switchStyle)
        assertEquals(CheckboxControlStyle.SKEUOMORPH_WELL, profile.checkboxStyle)
        assertEquals(RadioControlStyle.SKEUOMORPH_WELL, profile.radioStyle)
        assertEquals(SliderThumbStyle.SKEUOMORPH_KNOB, profile.sliderThumbStyle)
        assertEquals(SliderTrackStyle.TACTILE_GROOVE, profile.sliderTrackStyle)

        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }
        val palettes = listOf(lightPalette, darkPalette)
        val narrowWidths = listOf(4.dp, 8.dp, 16.dp, 120.dp)

        var activePalette by mutableStateOf(palettes.first())
        var isChecked by mutableStateOf(false)
        var isEnabled by mutableStateOf(true)
        var capturedLighting by mutableStateOf<SkeuomorphRecessedLighting?>(null)
        var capturedBaseFills by mutableStateOf<List<Color>>(emptyList())

        composeRule.setContent {
            LinkpointTheme(palette = activePalette, layout = LayoutPacks.SKEUOMORPH) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                capturedLighting = resolveSkeuomorphRecessedLighting(
                    isLight = lp.isLight,
                    scrim = cs.scrim,
                    surfaceContainerLowest = cs.surfaceContainerLowest,
                    specularHighlight = lp.specularHighlight,
                )
                capturedBaseFills = listOf(
                    look.controlTrackOn,
                    look.controlTrackOff,
                    cs.surfaceContainerLowest,
                    lp.trackFill,
                )

                Column {
                    SkinSwitchIndicator(checked = isChecked, enabled = isEnabled)
                    SkinCheckboxIndicator(checked = isChecked, enabled = isEnabled)
                    SkinRadioIndicator(selected = isChecked, enabled = isEnabled)
                    for (width in narrowWidths) {
                        Box(modifier = Modifier.width(width)) {
                            SkinSlider(
                                value = if (isChecked) 0.75f else 0.25f,
                                onValueChange = {},
                                enabled = isEnabled,
                                modifier = Modifier.testTag("skeuomorph_slider_${width.value.toInt()}"),
                            )
                        }
                    }
                }
            }
        }

        for (palette in palettes) {
            composeRule.runOnUiThread {
                activePalette = palette
                isChecked = false
                isEnabled = true
            }
            composeRule.waitForIdle()

            val lighting = requireNotNull(capturedLighting)
            val ctx = "${palette.key} (light=${palette.light})"
            assertTrue(
                "$ctx top shadow stop must be darker than bottom catchlight stop",
                lighting.topShadowColor.luminance() < lighting.bottomCatchlightColor.luminance(),
            )
            assertTrue(
                "$ctx top shadow alpha must be positive",
                lighting.topShadowColor.alpha > 0f,
            )
            assertTrue(
                "$ctx bottom catchlight alpha must be positive",
                lighting.bottomCatchlightColor.alpha > 0f,
            )
            for (baseFill in capturedBaseFills) {
                val topComposite = lighting.topShadowColor.compositeOver(baseFill)
                val bottomComposite = lighting.bottomCatchlightColor.compositeOver(baseFill)
                assertTrue(
                    "$ctx composited top stop must be darker than bottom stop over $baseFill",
                    topComposite.luminance() < bottomComposite.luminance(),
                )
            }

            val offThumbBounds = composeRule
                .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
                .assertExists()
                .getBoundsInRoot()

            composeRule.runOnUiThread {
                isChecked = true
            }
            composeRule.waitForIdle()

            val onThumbBounds = composeRule
                .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
                .assertExists()
                .getBoundsInRoot()
            assertTrue(
                "$ctx animated switch thumb must travel right when toggled on (off=${offThumbBounds.left}, on=${onThumbBounds.left})",
                onThumbBounds.left > offThumbBounds.left,
            )

            for (enabledState in listOf(true, false)) {
                composeRule.runOnUiThread {
                    isEnabled = enabledState
                }
                composeRule.waitForIdle()

                for (tag in listOf("skin_switch_skeuomorph", "skin_checkbox_skeuomorph", "skin_radio_skeuomorph")) {
                    val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertExists().getBoundsInRoot()
                    assertTrue("$ctx $tag width > 0", (bounds.right - bounds.left) > 0.dp)
                    assertTrue("$ctx $tag height > 0", (bounds.bottom - bounds.top) > 0.dp)
                }
                val thumbNodes = composeRule.onAllNodesWithTag("skin_slider_thumb_skeuomorph", useUnmergedTree = true)
                thumbNodes.assertCountEquals(narrowWidths.size)
                for (width in narrowWidths) {
                    val sliderBounds = composeRule
                        .onNodeWithTag("skeuomorph_slider_${width.value.toInt()}")
                        .assertExists()
                        .getBoundsInRoot()
                    assertTrue("$ctx slider at $width width > 0", (sliderBounds.right - sliderBounds.left) > 0.dp)
                    assertTrue("$ctx slider at $width height > 0", (sliderBounds.bottom - sliderBounds.top) > 0.dp)
                }
            }
        }
    }

    @Test
    fun skeuomorphHighlightsPreserveTopLitShadingAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val lightPalettes = Palettes.ALL.filter { it.light }
        val darkPalettes = Palettes.ALL.filter { !it.light }
        assertTrue("Expected at least one light palette", lightPalettes.isNotEmpty())
        assertTrue("Expected at least one dark palette", darkPalettes.isNotEmpty())

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH)
            val highlight = resolveSkeuomorphHighlightColor(
                isLight = lp.isLight,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            )
            val lighting = resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            )
            val ctx = "${palette.key} (light=${lp.isLight})"

            assertTrue("$ctx top shadow alpha must be positive", lighting.topShadowColor.alpha > 0f)
            assertTrue("$ctx bottom catchlight alpha must be positive", lighting.bottomCatchlightColor.alpha > 0f)
            assertTrue(
                "$ctx top shadow stop must be darker than bottom catchlight stop",
                lighting.topShadowColor.luminance() < lighting.bottomCatchlightColor.luminance(),
            )

            if (lp.isLight) {
                assertEquals(
                    "$ctx light palette highlight must use surfaceContainerLowest",
                    cs.surfaceContainerLowest,
                    highlight,
                )
                assertTrue(
                    "$ctx raised thumb top stop luminance (${highlight.luminance()}) must be >= bottom stop (${cs.surfaceContainerHigh.luminance()})",
                    highlight.luminance() >= cs.surfaceContainerHigh.luminance(),
                )
                assertTrue(
                    "$ctx recessed catchlight luminance (${lighting.bottomCatchlightColor.luminance()}) must be >= trackFill (${lp.trackFill.luminance()})",
                    lighting.bottomCatchlightColor.luminance() >= lp.trackFill.luminance(),
                )
                val topComposite = lighting.topShadowColor.compositeOver(lp.trackFill)
                val bottomComposite = lighting.bottomCatchlightColor.compositeOver(lp.trackFill)
                assertTrue(
                    "$ctx composited catchlight luminance (${bottomComposite.luminance()}) must be >= trackFill (${lp.trackFill.luminance()})",
                    bottomComposite.luminance() >= lp.trackFill.luminance(),
                )
                assertTrue(
                    "$ctx composited top shadow must remain darker than bottom catchlight over trackFill",
                    topComposite.luminance() < bottomComposite.luminance(),
                )
            } else {
                assertEquals(
                    "$ctx dark palette highlight must preserve specularHighlight",
                    lp.specularHighlight,
                    highlight,
                )
            }
        }
    }

    @Test
    fun skeuomorphSwitchAnimatesWhenMotionActiveAndSnapsImmediatelyUnderReducedMotion() {
        val activeMotionProfile = MotionResolver.resolve(
            motionProfile = MotionProfile.EXPRESSIVE,
            reducedMotion = false,
            powerOrThermalSuspended = false,
            expressiveAllowed = true,
        )
        assertFalse(activeMotionProfile.isMotionCollapsed)

        val collapsedMotionProfile = MotionResolver.collapsedFor(MotionProfile.EXPRESSIVE)
        assertTrue(collapsedMotionProfile.isMotionCollapsed)

        var activeMotion by mutableStateOf(activeMotionProfile)
        var isChecked by mutableStateOf(false)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first { it.light }, layout = LayoutPacks.SKEUOMORPH) {
                CompositionLocalProvider(LocalLinkpointMotion provides activeMotion) {
                    SkinSwitchIndicator(checked = isChecked, enabled = true)
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        val offLeft = composeRule
            .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
            .assertExists()
            .getBoundsInRoot()
            .left

        // Active motion: 160ms tween should be mid-flight at 48ms and settled after 200ms.
        composeRule.runOnUiThread { isChecked = true }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(48L)
        composeRule.waitForIdle()
        val midFlightLeft = composeRule
            .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
            .getBoundsInRoot()
            .left

        composeRule.mainClock.advanceTimeBy(200L)
        composeRule.waitForIdle()
        val onLeft = composeRule
            .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
            .getBoundsInRoot()
            .left

        assertTrue(
            "Expected active-motion thumb to travel smoothly (off=$offLeft, mid=$midFlightLeft, on=$onLeft)",
            midFlightLeft > offLeft && midFlightLeft < onLeft,
        )

        // Reduced motion: toggling checked must snap immediately on the next frame without intermediate travel.
        composeRule.runOnUiThread {
            activeMotion = collapsedMotionProfile
            isChecked = false
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val snappedOffLeft = composeRule
            .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
            .getBoundsInRoot()
            .left
        assertEquals(
            "Expected reduced-motion switch thumb to snap immediately to off position",
            offLeft.value,
            snappedOffLeft.value,
            0.01f,
        )

        composeRule.runOnUiThread { isChecked = true }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val snappedOnLeft = composeRule
            .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
            .getBoundsInRoot()
            .left
        assertEquals(
            "Expected reduced-motion switch thumb to snap immediately to on position",
            onLeft.value,
            snappedOnLeft.value,
            0.01f,
        )

        // Mid-flight collapse: enabling reduced motion while a tween is in flight snaps immediately to target.
        composeRule.runOnUiThread {
            activeMotion = activeMotionProfile
            isChecked = false
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(48L)
        composeRule.waitForIdle()
        val returnMidFlightLeft = composeRule
            .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
            .getBoundsInRoot()
            .left
        assertTrue(
            "Expected return animation to be mid-flight before collapse (off=$offLeft, mid=$returnMidFlightLeft, on=$onLeft)",
            returnMidFlightLeft > offLeft && returnMidFlightLeft < onLeft,
        )

        composeRule.runOnUiThread { activeMotion = collapsedMotionProfile }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        val collapsedMidFlightLeft = composeRule
            .onNodeWithTag("skin_switch_skeuomorph_thumb", useUnmergedTree = true)
            .getBoundsInRoot()
            .left
        assertEquals(
            "Expected enabling reduced motion mid-flight to snap immediately to target off position",
            offLeft.value,
            collapsedMidFlightLeft.value,
            0.01f,
        )
    }

    @Test
    fun metroSectionTitleRendersLowercaseLightPivotWithLeadingBarAcrossPalettesAndFontScales() {
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }
        val palettes = listOf(lightPalette, darkPalette)
        val sampleTitle = "Graphics & Post-Processing Pipeline"

        var activePalette by mutableStateOf(lightPalette)
        var currentFontScale by mutableFloatStateOf(1.0f)
        var capturedTitleMediumSize = TextUnit.Unspecified
        var capturedPrimary = Color.Unspecified
        var capturedSurfaces: List<Pair<String, Color>> = emptyList()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = currentFontScale),
            ) {
                LinkpointTheme(palette = activePalette, layout = LayoutPacks.METRO) {
                    val cs = MaterialTheme.colorScheme
                    capturedTitleMediumSize = MaterialTheme.typography.titleMedium.fontSize
                    capturedPrimary = cs.primary
                    capturedSurfaces = listOf(
                        "background" to cs.background,
                        "surface" to cs.surface,
                        "surfaceContainer" to cs.surfaceContainer,
                        "surfaceContainerLow" to cs.surfaceContainerLow,
                    )
                    Column(modifier = Modifier.width(360.dp)) {
                        ThemedSectionTitle(
                            title = sampleTitle,
                            fillMaxWidth = true,
                            modifier = Modifier.testTag("metro_section_title"),
                        )
                    }
                }
            }
        }

        for (palette in palettes) {
            composeRule.runOnUiThread {
                activePalette = palette
            }
            for (scale in listOf(1.0f, 1.3f, 2.0f)) {
                composeRule.runOnUiThread {
                    currentFontScale = scale
                }
                composeRule.waitForIdle()

                val ctx = "${palette.key}(light=${palette.light})@${scale}x"

                // WCAG AA foreground contrast for Metro section title color across light and dark palettes
                for ((surfaceName, surfaceColor) in capturedSurfaces) {
                    val ratio = ColorContrast.contrastRatio(capturedPrimary, surfaceColor)
                    assertTrue(
                        "$ctx primary vs $surfaceName contrast $ratio must meet WCAG AA (${ColorContrast.WCAG_AA_TEXT})",
                        ratio >= ColorContrast.WCAG_AA_TEXT,
                    )
                }

                // Outer Column retains heading() semantics and merges only the lowercase label
                val sectionNode = composeRule.onNodeWithTag("metro_section_title")
                val _ = sectionNode.assertExists()
                val _ = sectionNode.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                val mergedTexts = sectionNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
                assertEquals(
                    "$ctx merged heading text must be lowercase",
                    listOf(sampleTitle.lowercase()),
                    mergedTexts?.map { it.text },
                )

                val sectionBounds = sectionNode.getBoundsInRoot()
                assertTrue(
                    "$ctx section height must be positive",
                    (sectionBounds.bottom - sectionBounds.top) > 0.dp,
                )
                assertTrue(
                    "$ctx section right (${sectionBounds.right}) must fit within 360.dp",
                    sectionBounds.right <= 360.dp,
                )

                // Leading 3.dp sharp accent bar exists, clears semantics, and does not overlap text
                val barNode = composeRule.onNodeWithTag("section_title_metro_bar", useUnmergedTree = true)
                val _ = barNode.assertExists()
                val barSemantics = barNode.fetchSemanticsNode().config
                assertTrue(
                    "$ctx Metro bar must clear semantics for screen readers",
                    barSemantics.isClearingSemantics,
                )
                assertNull(
                    "$ctx Metro bar must not expose text semantics",
                    barSemantics.getOrNull(SemanticsProperties.Text),
                )
                assertNull(
                    "$ctx Metro bar must not expose contentDescription semantics",
                    barSemantics.getOrNull(SemanticsProperties.ContentDescription),
                )
                val barBounds = barNode.getBoundsInRoot()
                assertEquals(
                    "$ctx Metro bar width must be 3.dp",
                    3f,
                    (barBounds.right - barBounds.left).value,
                    0.5f,
                )
                assertTrue(
                    "$ctx Metro bar height must be positive",
                    (barBounds.bottom - barBounds.top) > 0.dp,
                )

                // Text renders lowercase titleMedium FontWeight.Light with -0.25.sp letter spacing without overlapping bar
                val textNode = composeRule.onNodeWithText(sampleTitle.lowercase(), useUnmergedTree = true)
                val _ = textNode.assertExists()
                val textBounds = textNode.getBoundsInRoot()
                assertTrue(
                    "$ctx text left (${textBounds.left}) must not overlap bar right (${barBounds.right})",
                    textBounds.left >= barBounds.right,
                )
                assertTrue(
                    "$ctx text right (${textBounds.right}) must fit within 360.dp",
                    textBounds.right <= 360.dp,
                )

                val layoutResults = mutableListOf<TextLayoutResult>()
                val _ = textNode
                    .fetchSemanticsNode()
                    .config[SemanticsActions.GetTextLayoutResult]
                    .action
                    ?.invoke(layoutResults)
                assertEquals("$ctx expected a single TextLayoutResult", 1, layoutResults.size)
                val resolvedStyle = layoutResults.single().layoutInput.style
                assertEquals("$ctx font weight must be Light", FontWeight.Light, resolvedStyle.fontWeight)
                assertEquals("$ctx letter spacing must be -0.25.sp", (-0.25).sp, resolvedStyle.letterSpacing)
                assertEquals("$ctx font size must match titleMedium", capturedTitleMediumSize, resolvedStyle.fontSize)
            }
        }
    }

    @Test
    fun nonMetroPacksDoNotRenderMetroSectionBarAndPreserveTypographyAndCasing() {
        val palette = Palettes.ALL.first()
        val sampleTitle = "Display Settings"
        var activePack by mutableStateOf(LayoutPacks.POLISHED)
        var capturedLabelLargeSize = TextUnit.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = activePack) {
                capturedLabelLargeSize = MaterialTheme.typography.labelLarge.fontSize
                ThemedSectionTitle(
                    title = sampleTitle,
                    modifier = Modifier.testTag("non_metro_section_title"),
                )
            }
        }

        val nonMetroPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.SWISS,
            LayoutPacks.PSP_XMB,
            LayoutPacks.M3_EXPRESSIVE,
        )
        for (pack in nonMetroPacks) {
            composeRule.runOnUiThread {
                activePack = pack
            }
            composeRule.waitForIdle()

            composeRule
                .onNodeWithTag("section_title_metro_bar", useUnmergedTree = true)
                .assertDoesNotExist()

            val expectedText = if (pack.uppercaseHeaders) sampleTitle.uppercase() else sampleTitle
            val textNode = composeRule.onNodeWithText(expectedText, useUnmergedTree = true)
            val _ = textNode.assertExists()

            val layoutResults = mutableListOf<TextLayoutResult>()
            val _ = textNode
                .fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult]
                .action
                ?.invoke(layoutResults)
            assertEquals("${pack.key} expected a single TextLayoutResult", 1, layoutResults.size)
            val resolvedStyle = layoutResults.single().layoutInput.style
            assertEquals(
                "${pack.key} must preserve labelLarge font size",
                capturedLabelLargeSize,
                resolvedStyle.fontSize,
            )
            assertEquals(
                "${pack.key} must preserve pack headerLetterSpacing",
                pack.headerLetterSpacing.sp,
                resolvedStyle.letterSpacing,
            )
        }
    }

    @Test
    fun stargateControlsMeetWcagContrastAcrossAllPalettesAndExposeSliderThumbTag() {
        assertTrue("Expected at least 64 palettes", Palettes.ALL.size >= 64)
        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val resolved = LookResolver.resolve(LayoutPacks.STARGATE, colorScheme, extra)
            val stateTokens = ThemedControlStateTokens.resolve(resolved, colorScheme, extra.trackFill)
            val surface = colorScheme.surface.copy(alpha = 1f)

            for (checked in listOf(true, false)) {
                val sw = resolveStargateSwitchColors(colorScheme, stateTokens, checked)
                assertTrue(
                    "Stargate switch border contrast < 3.0 for ${palette.key} (checked=$checked)",
                    ColorContrast.contrastRatio(sw.border, sw.trackFill) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Stargate switch thumb contrast < 3.0 for ${palette.key} (checked=$checked)",
                    ColorContrast.contrastRatio(sw.thumb, sw.trackFill) >= ColorContrast.WCAG_AA_CHROME,
                )

                val cb = resolveStargateCheckboxColors(colorScheme, stateTokens, checked)
                if (checked) {
                    assertTrue(
                        "Stargate checkbox fill contrast < 3.0 for ${palette.key}",
                        ColorContrast.contrastRatio(cb.boxFill, surface) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "Stargate checkbox check tint contrast < 4.5 for ${palette.key}",
                        ColorContrast.contrastRatio(cb.checkTint, cb.boxFill) >= ColorContrast.WCAG_AA_TEXT,
                    )
                } else {
                    assertTrue(
                        "Stargate unchecked checkbox border contrast < 3.0 for ${palette.key}",
                        ColorContrast.contrastRatio(cb.border, cb.boxFill) >= ColorContrast.WCAG_AA_CHROME,
                    )
                }

                val radio = resolveStargateRadioColors(colorScheme, stateTokens, selected = checked)
                assertTrue(
                    "Stargate radio ring border contrast < 3.0 for ${palette.key} (selected=$checked)",
                    ColorContrast.contrastRatio(radio.ringBorder, surface) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Stargate radio dot fill contrast < 3.0 for ${palette.key}",
                    ColorContrast.contrastRatio(radio.dotFill, surface) >= ColorContrast.WCAG_AA_CHROME,
                )
            }

            val thumb = resolveStargateSliderThumbColors(colorScheme)
            assertTrue(
                "Stargate slider thumb fill contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(thumb.fill, surface) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate slider thumb border contrast < 3.0 for ${palette.key}",
                ColorContrast.contrastRatio(thumb.border, thumb.fill) >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        var isEnabled by mutableStateOf(true)
        var isChecked by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.STARGATE) {
                Column(modifier = Modifier.width(240.dp)) {
                    SkinSwitchIndicator(checked = isChecked, enabled = isEnabled)
                    SkinCheckboxIndicator(checked = isChecked, enabled = isEnabled)
                    SkinRadioIndicator(selected = isChecked, enabled = isEnabled)
                    SkinSlider(value = 0.5f, onValueChange = {}, enabled = isEnabled)
                }
            }
        }

        for (enabledState in listOf(true, false)) {
            composeRule.runOnUiThread {
                isEnabled = enabledState
                isChecked = enabledState
            }
            composeRule.waitForIdle()
            val expectedTags = listOf(
                "skin_switch_stargate",
                "skin_checkbox_stargate",
                "skin_radio_stargate",
                "skin_slider_thumb_stargate",
            )
            for (tag in expectedTags) {
                val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertExists().getBoundsInRoot()
                assertTrue("Expected positive width for $tag (enabled=$enabledState)", (bounds.right - bounds.left) > 0.dp)
                assertTrue("Expected positive height for $tag (enabled=$enabledState)", (bounds.bottom - bounds.top) > 0.dp)
            }
        }
    }

    @Test
    fun stargateControlsMeetHighContrastFloorsAcrossAll64Palettes() {
        assertTrue("Expected at least 64 palettes", Palettes.ALL.size >= 64)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, colorScheme, highContrast = true)
            val resolved = LookResolver.resolve(LayoutPacks.STARGATE, colorScheme, extra, highContrast = true)
            val stateTokens = ThemedControlStateTokens.resolve(resolved, colorScheme, extra.trackFill)
            val surface = colorScheme.surface.copy(alpha = 1f)

            for (checked in listOf(true, false)) {
                val sw = resolveStargateSwitchColors(
                    colorScheme = colorScheme,
                    stateTokens = stateTokens,
                    checked = checked,
                    chromeFloor = resolved.chromeFloor,
                )
                if (ColorContrast.contrastRatio(sw.border, sw.trackFill) < resolved.chromeFloor - epsilon) {
                    failures += "${palette.key} switch border (checked=$checked)"
                }
                if (ColorContrast.contrastRatio(sw.thumb, sw.trackFill) < resolved.chromeFloor - epsilon) {
                    failures += "${palette.key} switch thumb (checked=$checked)"
                }

                val cb = resolveStargateCheckboxColors(
                    colorScheme = colorScheme,
                    stateTokens = stateTokens,
                    checked = checked,
                    textFloor = resolved.textFloor,
                    chromeFloor = resolved.chromeFloor,
                )
                if (checked) {
                    if (ColorContrast.contrastRatio(cb.boxFill, surface) < resolved.chromeFloor - epsilon) {
                        failures += "${palette.key} checkbox boxFill"
                    }
                    if (ColorContrast.contrastRatio(cb.checkTint, cb.boxFill) < resolved.textFloor - epsilon) {
                        failures += "${palette.key} checkbox checkTint"
                    }
                } else {
                    if (ColorContrast.contrastRatio(cb.border, cb.boxFill) < resolved.chromeFloor - epsilon) {
                        failures += "${palette.key} unchecked checkbox border"
                    }
                }

                val radio = resolveStargateRadioColors(
                    colorScheme = colorScheme,
                    stateTokens = stateTokens,
                    selected = checked,
                    chromeFloor = resolved.chromeFloor,
                )
                if (ColorContrast.contrastRatio(radio.ringBorder, surface) < resolved.chromeFloor - epsilon) {
                    failures += "${palette.key} radio ringBorder (selected=$checked)"
                }
                if (ColorContrast.contrastRatio(radio.dotFill, surface) < resolved.chromeFloor - epsilon) {
                    failures += "${palette.key} radio dotFill"
                }
            }

            val thumb = resolveStargateSliderThumbColors(
                colorScheme = colorScheme,
                chromeFloor = resolved.chromeFloor,
            )
            if (ColorContrast.contrastRatio(thumb.fill, surface) < resolved.chromeFloor - epsilon) {
                failures += "${palette.key} slider thumb fill"
            }
            if (ColorContrast.contrastRatio(thumb.border, thumb.fill) < resolved.chromeFloor - epsilon) {
                failures += "${palette.key} slider thumb border"
            }
        }

        assertTrue(
            "Stargate High-Contrast control failures (${failures.size}):\n${failures.take(40).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsSegmentedPillSliderRoundsFilledCountsAndClampsNarrowWidths() {
        val expectedCounts = listOf(
            0.0f to 0,
            0.09f to 1,
            0.59f to 6,
            0.99f to 10,
            1.0f to 10,
        )
        for ((fraction, expectedFilled) in expectedCounts) {
            val geometry = resolveSegmentedPillTrackGeometry(
                trackWidthPx = 200f,
                trackHeightPx = 14f,
                segments = 10,
                nominalGapPx = 4f,
                nominalHeightPx = 12f,
                fraction = fraction,
            )
            assertNotNull("Expected non-null geometry at fraction=$fraction", geometry)
            assertEquals(
                "Expected rounded filled segment count at fraction=$fraction",
                expectedFilled,
                geometry!!.filledCount,
            )
        }

        assertNull(
            resolveSegmentedPillTrackGeometry(
                trackWidthPx = 0f,
                trackHeightPx = 14f,
                segments = 10,
                nominalGapPx = 4f,
                nominalHeightPx = 12f,
                fraction = 0.5f,
            ),
        )
        assertNull(
            resolveSegmentedPillTrackGeometry(
                trackWidthPx = 200f,
                trackHeightPx = 0f,
                segments = 10,
                nominalGapPx = 4f,
                nominalHeightPx = 12f,
                fraction = 0.5f,
            ),
        )

        val widthsToTest = listOf(1f, 5f, 10f, 20f, 35f, 36f, 40f, 100f, 240f)
        for (trackWidthPx in widthsToTest) {
            val geometry = resolveSegmentedPillTrackGeometry(
                trackWidthPx = trackWidthPx,
                trackHeightPx = 14f,
                segments = 10,
                nominalGapPx = 12f,
                nominalHeightPx = 16f,
                fraction = 0.59f,
            )
            assertNotNull("Expected valid geometry for trackWidthPx=$trackWidthPx", geometry)
            val g = geometry!!
            assertTrue("Expected positive segmentWidthPx for width=$trackWidthPx", g.segmentWidthPx > 0f)
            assertTrue("Expected non-negative gapPx for width=$trackWidthPx", g.gapPx >= 0f)
            assertTrue(
                "Expected segmentHeightPx (${g.segmentHeightPx}) <= trackHeightPx (14f)",
                g.segmentHeightPx <= 14f,
            )
            val lastRightEdge = (g.segments - 1) * (g.segmentWidthPx + g.gapPx) + g.segmentWidthPx
            assertTrue(
                "Expected rightmost segment edge ($lastRightEdge) <= trackWidthPx ($trackWidthPx)",
                lastRightEdge <= trackWidthPx + 1e-3f,
            )
        }

        val narrowWidths = listOf(0.dp, 4.dp, 16.dp, 200.dp)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Column {
                    for ((index, width) in narrowWidths.withIndex()) {
                        Box(modifier = Modifier.width(width)) {
                            SkinSlider(
                                value = 0.59f,
                                onValueChange = {},
                                modifier = Modifier.testTag("lcars_narrow_slider_$index"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        for (index in narrowWidths.indices) {
            val _ = composeRule.onNodeWithTag("lcars_narrow_slider_$index").assertExists()
        }
    }

    @Test
    fun lcarsSegmentedPillSliderIndexesFilledSegmentsRightToLeftInRtl() {
        val ltr = resolveSegmentedPillTrackGeometry(
            trackWidthPx = 200f,
            trackHeightPx = 14f,
            segments = 10,
            nominalGapPx = 4f,
            nominalHeightPx = 12f,
            fraction = 0.3f,
            isRtl = false,
        )!!
        val rtl = resolveSegmentedPillTrackGeometry(
            trackWidthPx = 200f,
            trackHeightPx = 14f,
            segments = 10,
            nominalGapPx = 4f,
            nominalHeightPx = 12f,
            fraction = 0.3f,
            isRtl = true,
        )!!

        assertEquals(3, ltr.filledCount)
        assertEquals(3, rtl.filledCount)
        val ltrLayouts = ltr.segmentLayouts()
        val rtlLayouts = rtl.segmentLayouts()

        assertEquals(listOf(0, 1, 2), ltrLayouts.filter { it.isFilled }.map { it.visualIndex })
        assertEquals(listOf(9, 8, 7), rtlLayouts.filter { it.isFilled }.map { it.visualIndex })
        assertTrue(
            "In LTR, first filled segment must sit on left edge (0f)",
            ltrLayouts.first().leftPx == 0f,
        )
        assertEquals(
            "In RTL, first filled segment must sit on right edge",
            200f,
            rtlLayouts.first().leftPx + rtl.segmentWidthPx,
            0.05f,
        )
        assertTrue(
            "In RTL, filled segments must sit strictly to the right of unfilled segments",
            rtlLayouts.filter { it.isFilled }.minOf { it.leftPx } >
                rtlLayouts.filter { !it.isFilled }.maxOf { it.leftPx },
        )

        val values = listOf(0f, 0.3f, 0.6f, 1f)
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                    Column(modifier = Modifier.width(240.dp)) {
                        for ((index, sliderValue) in values.withIndex()) {
                            SkinSlider(
                                value = sliderValue,
                                onValueChange = {},
                                modifier = Modifier.testTag("lcars_rtl_slider_$index"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        for (index in values.indices) {
            val bounds = composeRule.onNodeWithTag("lcars_rtl_slider_$index").getBoundsInRoot()
            assertTrue("Expected positive width for RTL LCARS slider $index", bounds.right > bounds.left)
            assertTrue("Expected positive height for RTL LCARS slider $index", bounds.bottom > bounds.top)
        }
    }

    @Test
    fun lcarsPillControlsShareContrastAndBorderWidthTokens() {
        val profile = LookResolver.controlProfileFor(LayoutPacks.LCARS)
        assertEquals(SwitchControlStyle.LCARS_PILL, profile.switchStyle)
        assertEquals(CheckboxControlStyle.LCARS_PILL, profile.checkboxStyle)
        assertEquals(RadioControlStyle.LCARS_PILL, profile.radioStyle)
        assertEquals(SliderTrackStyle.SEGMENTED_PILLS, profile.sliderTrackStyle)

        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
            val checkedColors = resolveLcarsCheckboxColors(colorScheme, checked = true)
            val uncheckedColors = resolveLcarsCheckboxColors(colorScheme, checked = false)

            assertEquals(
                "LCARS checkbox checked fill must use primary for ${palette.key}",
                colorScheme.primary,
                checkedColors.boxFill,
            )
            assertEquals(
                "LCARS checkbox unchecked fill must match LCARS switch/radio surfaceContainerHigh for ${palette.key}",
                colorScheme.surfaceContainerHigh,
                uncheckedColors.boxFill,
            )
            val ratio = ColorContrast.contrastRatio(checkedColors.checkTint, checkedColors.boxFill)
            assertTrue(
                "LCARS checkbox checkmark contrast ($ratio) must meet WCAG AA text (>= ${ColorContrast.WCAG_AA_TEXT}) for ${palette.key}",
                ratio >= ColorContrast.WCAG_AA_TEXT,
            )

            assertEquals(
                "LCARS checkbox highContrast=false must match default for ${palette.key}",
                checkedColors,
                resolveLcarsCheckboxColors(colorScheme, checked = true, highContrast = false),
            )
            val hcScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = true)
            val hcCheckedColors = resolveLcarsCheckboxColors(hcScheme, checked = true, highContrast = true)
            val hcRatio = ColorContrast.contrastRatio(hcCheckedColors.checkTint, hcCheckedColors.boxFill)
            assertTrue(
                "LCARS checkbox high-contrast checkmark contrast ($hcRatio) must meet WCAG AAA text (>= ${ColorContrast.WCAG_HIGH_CONTRAST_TEXT}) for ${palette.key}",
                hcRatio >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
        }

        val customBorderPack = LayoutPacks.LCARS.copy(key = "lcars_custom_border", borderWidth = 2.dp)
        var activePack by mutableStateOf(LayoutPacks.LCARS)
        var activeChecked by mutableStateOf(true)
        var capturedBorderWidth by mutableStateOf(0.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                capturedBorderWidth = LocalLinkpointLook.current.controlBorderWidth
                Column {
                    SkinSwitchIndicator(checked = activeChecked, enabled = true)
                    SkinCheckboxIndicator(checked = activeChecked, enabled = true)
                    SkinRadioIndicator(selected = activeChecked, enabled = true)
                }
            }
        }

        for ((pack, expectedBorderWidth) in listOf(LayoutPacks.LCARS to 1.dp, customBorderPack to 2.dp)) {
            for (checked in listOf(true, false)) {
                composeRule.runOnUiThread {
                    activePack = pack
                    activeChecked = checked
                }
                composeRule.waitForIdle()
                assertEquals(expectedBorderWidth, capturedBorderWidth)
                for (tag in listOf("skin_switch_lcars", "skin_checkbox_lcars", "skin_radio_lcars")) {
                    val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertExists().getBoundsInRoot()
                    assertTrue("Expected positive width for $tag (checked=$checked)", (bounds.right - bounds.left) > 0.dp)
                    assertTrue("Expected positive height for $tag (checked=$checked)", (bounds.bottom - bounds.top) > 0.dp)
                }
            }
        }
    }

    @Test
    fun lcarsPillControlsDisabledContrastClampedAcrossAll64Palettes() {
        assertEquals("Expected canonical 64-palette sweep", 64, Palettes.ALL.size)

        for (highContrast in listOf(false, true)) {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, highContrast = highContrast)
                val resolved = LookResolver.resolve(LayoutPacks.LCARS, colorScheme, extra, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(
                    resolved,
                    colorScheme,
                    extra.trackFill,
                    highContrast = highContrast,
                )
                val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
                val cardSurfaceOpaque = if (resolved.cardSurface.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, resolved.cardSurface, resolved.cardSurface.alpha)
                } else {
                    resolved.cardSurface.copy(alpha = 1f)
                }
                val backgroundOpaque = if (colorScheme.background.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, colorScheme.background, colorScheme.background.alpha)
                } else {
                    colorScheme.background.copy(alpha = 1f)
                }
                val surfaceContainerOpaque = if (colorScheme.surfaceContainer.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, colorScheme.surfaceContainer, colorScheme.surfaceContainer.alpha)
                } else {
                    colorScheme.surfaceContainer.copy(alpha = 1f)
                }
                val surfaceContainerHighOpaque = if (colorScheme.surfaceContainerHigh.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, colorScheme.surfaceContainerHigh, colorScheme.surfaceContainerHigh.alpha)
                } else {
                    colorScheme.surfaceContainerHigh.copy(alpha = 1f)
                }
                val surfaceContainerHighestOpaque = if (colorScheme.surfaceContainerHighest.alpha < 1f) {
                    ColorContrast.blend(surfaceOpaque, colorScheme.surfaceContainerHighest, colorScheme.surfaceContainerHighest.alpha)
                } else {
                    colorScheme.surfaceContainerHighest.copy(alpha = 1f)
                }
                val parentEnvelope = listOf(
                    cardSurfaceOpaque,
                    backgroundOpaque,
                    surfaceOpaque,
                    surfaceContainerOpaque,
                    surfaceContainerHighOpaque,
                    surfaceContainerHighestOpaque,
                )

                for (checked in listOf(false, true)) {
                    val ctx = "${palette.key} highContrast=$highContrast checked=$checked"

                    // Enabled colors remain identical to pre-existing LCARS styling.
                    val enabledSwitch = resolveLcarsSwitchColors(resolved, colorScheme, stateTokens, checked = checked, enabled = true)
                    val expectedSwitchFill = if (checked) colorScheme.primary else colorScheme.surfaceContainerHigh
                    val expectedSwitchBorder = if (checked) colorScheme.primary else colorScheme.outlineVariant
                    val expectedSwitchFg = ColorContrast.bestOnColor(
                        expectedSwitchFill,
                        colorScheme.onPrimary,
                        colorScheme.onSurface,
                        textFloor,
                    )
                    assertEquals("Enabled LCARS switch fill changed for $ctx", expectedSwitchFill, enabledSwitch.trackFill)
                    assertEquals("Enabled LCARS switch border changed for $ctx", expectedSwitchBorder, enabledSwitch.border)
                    assertEquals("Enabled LCARS switch foreground changed for $ctx", expectedSwitchFg, enabledSwitch.foreground)

                    val enabledCheckbox = resolveLcarsCheckboxColors(resolved, colorScheme, stateTokens, checked = checked, enabled = true)
                    val legacyCheckbox = resolveLcarsCheckboxColors(colorScheme, checked = checked, highContrast = highContrast)
                    assertEquals("Enabled LCARS checkbox colors must match legacy resolver for $ctx", legacyCheckbox, enabledCheckbox)
                    assertEquals("Enabled LCARS checkbox border must use primary for $ctx", colorScheme.primary, enabledCheckbox.border)

                    val enabledRadio = resolveLcarsRadioColors(resolved, colorScheme, stateTokens, selected = checked, enabled = true)
                    val expectedRadioFill = if (checked) colorScheme.primary else colorScheme.surfaceContainerHigh
                    val expectedRadioIndicator = ColorContrast.bestOnColor(
                        colorScheme.primary,
                        colorScheme.onPrimary,
                        colorScheme.onSurface,
                        textFloor,
                    )
                    assertEquals("Enabled LCARS radio fill changed for $ctx", expectedRadioFill, enabledRadio.ringFill)
                    assertEquals("Enabled LCARS radio border changed for $ctx", colorScheme.primary, enabledRadio.border)
                    assertEquals("Enabled LCARS radio indicator changed for $ctx", expectedRadioIndicator, enabledRadio.indicatorFill)

                    // Disabled colors are opaque, visually muted, and contrast-clamped.
                    val disabledSwitch = resolveLcarsSwitchColors(resolved, colorScheme, stateTokens, checked = checked, enabled = false)
                    val disabledCheckbox = resolveLcarsCheckboxColors(resolved, colorScheme, stateTokens, checked = checked, enabled = false)
                    val disabledRadio = resolveLcarsRadioColors(resolved, colorScheme, stateTokens, selected = checked, enabled = false)

                    assertEquals("Disabled LCARS switch fill must be opaque for $ctx", 1f, disabledSwitch.trackFill.alpha, 0.0001f)
                    assertEquals("Disabled LCARS switch border must be opaque for $ctx", 1f, disabledSwitch.border.alpha, 0.0001f)
                    assertEquals("Disabled LCARS switch foreground must be opaque for $ctx", 1f, disabledSwitch.foreground.alpha, 0.0001f)
                    assertEquals("Disabled LCARS checkbox fill must be opaque for $ctx", 1f, disabledCheckbox.boxFill.alpha, 0.0001f)
                    assertEquals("Disabled LCARS checkbox border must be opaque for $ctx", 1f, disabledCheckbox.border.alpha, 0.0001f)
                    assertEquals("Disabled LCARS checkbox checkTint must be opaque for $ctx", 1f, disabledCheckbox.checkTint.alpha, 0.0001f)
                    assertEquals("Disabled LCARS radio fill must be opaque for $ctx", 1f, disabledRadio.ringFill.alpha, 0.0001f)
                    assertEquals("Disabled LCARS radio border must be opaque for $ctx", 1f, disabledRadio.border.alpha, 0.0001f)
                    assertEquals("Disabled LCARS radio indicator must be opaque for $ctx", 1f, disabledRadio.indicatorFill.alpha, 0.0001f)

                    if (enabledSwitch.trackFill.copy(alpha = 1f) != cardSurfaceOpaque) {
                        assertNotEquals("Disabled LCARS switch fill must be muted vs enabled for $ctx", enabledSwitch.trackFill, disabledSwitch.trackFill)
                    }
                    if (enabledCheckbox.boxFill.copy(alpha = 1f) != cardSurfaceOpaque) {
                        assertNotEquals("Disabled LCARS checkbox fill must be muted vs enabled for $ctx", enabledCheckbox.boxFill, disabledCheckbox.boxFill)
                    }
                    if (enabledRadio.ringFill.copy(alpha = 1f) != cardSurfaceOpaque) {
                        assertNotEquals("Disabled LCARS radio fill must be muted vs enabled for $ctx", enabledRadio.ringFill, disabledRadio.ringFill)
                    }

                    val switchFgRatio = ColorContrast.contrastRatio(disabledSwitch.foreground, disabledSwitch.trackFill)
                    assertTrue(
                        "Disabled LCARS switch foreground contrast ($switchFgRatio) must be >= $chromeFloor for $ctx",
                        switchFgRatio >= chromeFloor,
                    )
                    val checkboxFgRatio = ColorContrast.contrastRatio(disabledCheckbox.checkTint, disabledCheckbox.boxFill)
                    assertTrue(
                        "Disabled LCARS checkbox checkmark contrast ($checkboxFgRatio) must be >= $chromeFloor for $ctx",
                        checkboxFgRatio >= chromeFloor,
                    )
                    val radioFgRatio = ColorContrast.contrastRatio(disabledRadio.indicatorFill, disabledRadio.ringFill)
                    assertTrue(
                        "Disabled LCARS radio indicator contrast ($radioFgRatio) must be >= $chromeFloor for $ctx",
                        radioFgRatio >= chromeFloor,
                    )

                    if (!highContrast) {
                        val expectedAaSwitchFill = ColorContrast.blend(
                            cardSurfaceOpaque,
                            if (enabledSwitch.trackFill.alpha < 1f) {
                                ColorContrast.blend(cardSurfaceOpaque, enabledSwitch.trackFill, enabledSwitch.trackFill.alpha)
                            } else {
                                enabledSwitch.trackFill.copy(alpha = 1f)
                            },
                            stateTokens.disabledAlpha,
                        )
                        val expectedAaCheckboxFill = ColorContrast.blend(
                            cardSurfaceOpaque,
                            if (enabledCheckbox.boxFill.alpha < 1f) {
                                ColorContrast.blend(cardSurfaceOpaque, enabledCheckbox.boxFill, enabledCheckbox.boxFill.alpha)
                            } else {
                                enabledCheckbox.boxFill.copy(alpha = 1f)
                            },
                            stateTokens.disabledAlpha,
                        )
                        val expectedAaRadioFill = ColorContrast.blend(
                            cardSurfaceOpaque,
                            if (enabledRadio.ringFill.alpha < 1f) {
                                ColorContrast.blend(cardSurfaceOpaque, enabledRadio.ringFill, enabledRadio.ringFill.alpha)
                            } else {
                                enabledRadio.ringFill.copy(alpha = 1f)
                            },
                            stateTokens.disabledAlpha,
                        )
                        assertEquals("AA disabled LCARS switch fill must stay unchanged for $ctx", expectedAaSwitchFill, disabledSwitch.trackFill)
                        assertEquals("AA disabled LCARS checkbox fill must stay unchanged for $ctx", expectedAaCheckboxFill, disabledCheckbox.boxFill)
                        assertEquals("AA disabled LCARS radio fill must stay unchanged for $ctx", expectedAaRadioFill, disabledRadio.ringFill)
                    }

                    for (bg in listOf(disabledSwitch.trackFill) + parentEnvelope) {
                        val borderRatio = ColorContrast.contrastRatio(disabledSwitch.border, bg)
                        assertTrue(
                            "Disabled LCARS switch border contrast ($borderRatio) must be >= $chromeFloor for $ctx",
                            borderRatio >= chromeFloor,
                        )
                    }
                    for (bg in listOf(disabledCheckbox.boxFill) + parentEnvelope) {
                        val borderRatio = ColorContrast.contrastRatio(disabledCheckbox.border, bg)
                        assertTrue(
                            "Disabled LCARS checkbox border contrast ($borderRatio) must be >= $chromeFloor for $ctx",
                            borderRatio >= chromeFloor,
                        )
                    }
                    for (bg in listOf(disabledRadio.ringFill) + parentEnvelope) {
                        val borderRatio = ColorContrast.contrastRatio(disabledRadio.border, bg)
                        assertTrue(
                            "Disabled LCARS radio border contrast ($borderRatio) must be >= $chromeFloor for $ctx",
                            borderRatio >= chromeFloor,
                        )
                    }
                }
            }
        }

        var activeChecked by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                Column {
                    SkinSwitchIndicator(checked = activeChecked, enabled = false)
                    SkinCheckboxIndicator(checked = activeChecked, enabled = false)
                    SkinRadioIndicator(selected = activeChecked, enabled = false)
                }
            }
        }
        for (checked in listOf(true, false)) {
            composeRule.runOnUiThread {
                activeChecked = checked
            }
            composeRule.waitForIdle()
            val expectedTags = if (checked) {
                listOf(
                    "skin_switch_lcars",
                    "skin_checkbox_lcars",
                    "skin_radio_lcars",
                    "skin_radio_lcars_indicator",
                )
            } else {
                listOf(
                    "skin_switch_lcars",
                    "skin_checkbox_lcars",
                    "skin_radio_lcars",
                )
            }
            for (tag in expectedTags) {
                val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertExists().getBoundsInRoot()
                assertTrue("Expected positive width for disabled $tag (checked=$checked)", (bounds.right - bounds.left) > 0.dp)
                assertTrue("Expected positive height for disabled $tag (checked=$checked)", (bounds.bottom - bounds.top) > 0.dp)
            }
        }
    }

    @Test
    fun lcarsSliderDisabledContrastClampedAcrossAll64Palettes() {
        assertEquals("Expected canonical 64-palette sweep", 64, Palettes.ALL.size)

        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)

            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = LayoutPacks.LCARS,
                    scheme = colorScheme,
                    highContrast = highContrast,
                )
                val resolved = LookResolver.resolve(LayoutPacks.LCARS, colorScheme, extra, highContrast = highContrast)
                val stateTokens = ThemedControlStateTokens.resolve(
                    resolved,
                    colorScheme,
                    extra.trackFill,
                    highContrast = highContrast,
                )
                val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
                val opaqueOverSurface: (Color) -> Color = { color ->
                    if (color.alpha < 1f) {
                        ColorContrast.blend(surfaceOpaque, color, color.alpha)
                    } else {
                        color.copy(alpha = 1f)
                    }
                }
                val surfaceEnvelope = listOf(
                    "cardSurface" to opaqueOverSurface(resolved.cardSurface),
                    "background" to opaqueOverSurface(colorScheme.background),
                    "surface" to surfaceOpaque,
                    "surfaceContainer" to opaqueOverSurface(colorScheme.surfaceContainer),
                    "surfaceContainerHigh" to opaqueOverSurface(colorScheme.surfaceContainerHigh),
                    "surfaceContainerHighest" to opaqueOverSurface(colorScheme.surfaceContainerHighest),
                )
                val cardSurfaceOpaque = surfaceEnvelope.first().second
                val ctx = "${palette.key} highContrast=$highContrast"

                // Enabled LCARS slider fills/thumb stay unchanged; unfilledSegmentOutline is opaque and contrast-clamped.
                val enabledColors = resolveLcarsSliderColors(
                    look = resolved,
                    colorScheme = colorScheme,
                    trackFill = extra.trackFill,
                    trackOutline = extra.trackOutline,
                    stateTokens = stateTokens,
                    enabled = true,
                    highContrast = highContrast,
                )
                assertEquals("Enabled LCARS slider thumbFill changed for $ctx", colorScheme.primary, enabledColors.thumbFill)
                assertEquals("Enabled LCARS slider thumbBorder changed for $ctx", colorScheme.background, enabledColors.thumbBorder)
                assertEquals("Enabled LCARS slider filledSegmentFill changed for $ctx", colorScheme.primary, enabledColors.filledSegmentFill)
                assertEquals("Enabled LCARS slider unfilledSegmentFill changed for $ctx", extra.trackFill, enabledColors.unfilledSegmentFill)
                assertEquals("Enabled LCARS slider unfilledSegmentOutline must be opaque for $ctx", 1f, enabledColors.unfilledSegmentOutline.alpha, 0.0001f)
                val enabledUnfilledFillOpaque = if (enabledColors.unfilledSegmentFill.alpha < 1f) {
                    ColorContrast.blend(cardSurfaceOpaque, enabledColors.unfilledSegmentFill, enabledColors.unfilledSegmentFill.alpha)
                } else {
                    enabledColors.unfilledSegmentFill.copy(alpha = 1f)
                }
                val enabledOutlineVsFillRatio = ColorContrast.contrastRatio(
                    enabledColors.unfilledSegmentOutline,
                    enabledUnfilledFillOpaque,
                )
                assertTrue(
                    "Enabled LCARS slider unfilledSegmentOutline contrast ($enabledOutlineVsFillRatio) over unfilledSegmentFill must be >= $chromeFloor for $ctx",
                    enabledOutlineVsFillRatio >= chromeFloor,
                )
                for ((surfaceName, surfaceColor) in surfaceEnvelope) {
                    val enabledOutlineRatio = ColorContrast.contrastRatio(enabledColors.unfilledSegmentOutline, surfaceColor)
                    assertTrue(
                        "Enabled LCARS slider unfilledSegmentOutline contrast ($enabledOutlineRatio) over $surfaceName must be >= $chromeFloor for $ctx",
                        enabledOutlineRatio >= chromeFloor,
                    )
                }

                // Disabled LCARS slider colors must be opaque, visually muted, and contrast-clamped.
                val disabledColors = resolveLcarsSliderColors(
                    look = resolved,
                    colorScheme = colorScheme,
                    trackFill = extra.trackFill,
                    trackOutline = extra.trackOutline,
                    stateTokens = stateTokens,
                    enabled = false,
                    highContrast = highContrast,
                )
                assertEquals("Disabled LCARS slider thumbFill must be opaque for $ctx", 1f, disabledColors.thumbFill.alpha, 0.0001f)
                assertEquals("Disabled LCARS slider thumbBorder must be opaque for $ctx", 1f, disabledColors.thumbBorder.alpha, 0.0001f)
                assertEquals("Disabled LCARS slider filledSegmentFill must be opaque for $ctx", 1f, disabledColors.filledSegmentFill.alpha, 0.0001f)
                assertEquals("Disabled LCARS slider unfilledSegmentFill must be opaque for $ctx", 1f, disabledColors.unfilledSegmentFill.alpha, 0.0001f)
                assertEquals("Disabled LCARS slider unfilledSegmentOutline must be opaque for $ctx", 1f, disabledColors.unfilledSegmentOutline.alpha, 0.0001f)

                if (enabledColors.filledSegmentFill.copy(alpha = 1f) != cardSurfaceOpaque) {
                    assertNotEquals(
                        "Disabled LCARS slider filledSegmentFill must be muted vs enabled for $ctx",
                        enabledColors.filledSegmentFill,
                        disabledColors.filledSegmentFill,
                    )
                    assertNotEquals(
                        "Disabled LCARS slider thumbFill must be muted vs enabled for $ctx",
                        enabledColors.thumbFill,
                        disabledColors.thumbFill,
                    )
                }

                for ((surfaceName, surfaceColor) in surfaceEnvelope) {
                    val filledRatio = ColorContrast.contrastRatio(disabledColors.filledSegmentFill, surfaceColor)
                    assertTrue(
                        "Disabled LCARS slider filledSegmentFill contrast ($filledRatio) over $surfaceName must be >= $chromeFloor for $ctx",
                        filledRatio >= chromeFloor,
                    )
                    val thumbRatio = ColorContrast.contrastRatio(disabledColors.thumbFill, surfaceColor)
                    assertTrue(
                        "Disabled LCARS slider thumbFill contrast ($thumbRatio) over $surfaceName must be >= $chromeFloor for $ctx",
                        thumbRatio >= chromeFloor,
                    )
                    val outlineRatio = ColorContrast.contrastRatio(disabledColors.unfilledSegmentOutline, surfaceColor)
                    assertTrue(
                        "Disabled LCARS slider unfilledSegmentOutline contrast ($outlineRatio) over $surfaceName must be >= $chromeFloor for $ctx",
                        outlineRatio >= chromeFloor,
                    )
                }

                val outlineVsUnfilledRatio = ColorContrast.contrastRatio(
                    disabledColors.unfilledSegmentOutline,
                    disabledColors.unfilledSegmentFill,
                )
                assertTrue(
                    "Disabled LCARS slider unfilledSegmentOutline contrast ($outlineVsUnfilledRatio) over unfilledSegmentFill must be >= $chromeFloor for $ctx",
                    outlineVsUnfilledRatio >= chromeFloor,
                )

                val thumbBorderVsFillRatio = ColorContrast.contrastRatio(
                    disabledColors.thumbBorder,
                    disabledColors.thumbFill,
                )
                assertTrue(
                    "Disabled LCARS slider thumbBorder contrast ($thumbBorderVsFillRatio) over thumbFill must be >= $chromeFloor for $ctx",
                    thumbBorderVsFillRatio >= chromeFloor,
                )
            }
        }

        var highContrastOverride by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.LCARS,
                highContrastOverride = highContrastOverride,
            ) {
                Box(modifier = Modifier.width(220.dp)) {
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                        enabled = false,
                        modifier = Modifier.testTag("lcars_disabled_slider"),
                    )
                }
            }
        }

        for (hc in listOf(false, true)) {
            composeRule.runOnUiThread {
                highContrastOverride = hc
            }
            composeRule.waitForIdle()
            val sliderNode = composeRule.onNodeWithTag("lcars_disabled_slider")
            val _ = sliderNode.assertExists().assertIsNotEnabled()
            val thumbBounds = composeRule.onNodeWithTag("skin_slider_thumb_lcars", useUnmergedTree = true)
                .assertExists()
                .getBoundsInRoot()
            assertTrue("Expected positive width for disabled LCARS slider thumb (hc=$hc)", (thumbBounds.right - thumbBounds.left) > 0.dp)
            assertTrue("Expected positive height for disabled LCARS slider thumb (hc=$hc)", (thumbBounds.bottom - thumbBounds.top) > 0.dp)

            val disabledAlphas = mutableListOf<Float>()
            val queue = ArrayDeque<LayoutInfo>()
            queue.add(sliderNode.fetchSemanticsNode().layoutInfo)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                current.getModifierInfo().forEach { info ->
                    val mod = info.modifier
                    val alphaField = mod.javaClass.declaredFields.firstOrNull {
                        it.name == "alpha" && (it.type == Float::class.javaPrimitiveType || it.type == Float::class.java)
                    }
                    if (alphaField != null) {
                        alphaField.isAccessible = true
                        val alphaValue = alphaField.get(mod) as? Float
                        if (alphaValue != null && alphaValue < 1f) {
                            disabledAlphas.add(alphaValue)
                        }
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
            assertTrue(
                "Disabled LCARS SkinSlider must not apply raw disabled alpha dimming (hc=$hc), found $disabledAlphas",
                disabledAlphas.isEmpty(),
            )
        }
    }

    @Test
    fun pspXmbPanelHeaderUsesSingle8DpGapBetweenLeadingDotAndTitle() {
        val palette = Palettes.ALL.first()
        val panelTitle = "Cross Media Bar"

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.PSP_XMB) {
                ThemedToolPanel(
                    title = panelTitle,
                    modifier = Modifier.width(320.dp),
                ) {}
            }
        }
        composeRule.waitForIdle()

        val dotNode = composeRule.onNodeWithTag("panel_leading_psp_dot", useUnmergedTree = true)
        val dotBounds = dotNode.assertExists().getBoundsInRoot()
        assertTrue(
            "PSP leading dot must clear semantics for screen readers",
            dotNode.fetchSemanticsNode().config.isClearingSemantics,
        )
        assertEquals(
            "PSP leading dot width must be 8.dp",
            8f,
            (dotBounds.right - dotBounds.left).value,
            0.5f,
        )
        assertEquals(
            "PSP leading dot height must be 8.dp",
            8f,
            (dotBounds.bottom - dotBounds.top).value,
            0.5f,
        )

        val titleBounds = composeRule
            .onNodeWithText(panelTitle, useUnmergedTree = true)
            .assertExists()
            .getBoundsInRoot()
        val gapDp = (titleBounds.left - dotBounds.right).value
        assertEquals(
            "PSP_XMB panel header must have a single 8.dp gap between PSP_DOT and title (not 24.dp)",
            8f,
            gapDp,
            0.5f,
        )
    }

    @Test
    fun sliderRtlCoordinateHelpersMirrorContinuousAndSegmentedTracks() {
        val trackWidth = 200f
        for (fraction in listOf(0f, 0.5f, 1f)) {
            val activeWidth = resolveSliderActiveFillWidth(trackWidth, fraction)
            assertEquals(trackWidth * fraction, activeWidth, 1e-3f)
            assertEquals(0f, resolveSliderActiveFillStartX(trackWidth, activeWidth, isRtl = false), 1e-3f)
            val rtlStart = resolveSliderActiveFillStartX(trackWidth, activeWidth, isRtl = true)
            assertEquals(trackWidth - activeWidth, rtlStart, 1e-3f)
            assertEquals(trackWidth, rtlStart + activeWidth, 1e-3f)
        }

        // Clamping for out-of-range, NaN, and zero/negative track widths
        assertEquals(0f, resolveSliderActiveFillWidth(trackWidth, -0.5f), 1e-3f)
        assertEquals(trackWidth, resolveSliderActiveFillWidth(trackWidth, 1.5f), 1e-3f)
        assertEquals(0f, resolveSliderActiveFillWidth(trackWidth, Float.NaN), 1e-3f)
        assertEquals(0f, resolveSliderActiveFillWidth(0f, 0.5f), 1e-3f)
        assertEquals(0f, resolveSliderActiveFillStartX(0f, 50f, isRtl = true), 1e-3f)
        assertEquals(0f, resolveSliderActiveFillStartX(trackWidth, 250f, isRtl = true), 1e-3f)
        assertEquals(trackWidth, resolveSliderActiveFillStartX(trackWidth, -10f, isRtl = true), 1e-3f)

        // Segmented tracks (10 chamfered segments and 12 block segments)
        for (segments in listOf(10, 12)) {
            val gap = 3f
            val segW = (trackWidth - gap * (segments - 1)) / segments
            val ltrFirst = resolveSliderSegmentStartX(trackWidth, 0, segW, gap, isRtl = false)
            val ltrLast = resolveSliderSegmentStartX(trackWidth, segments - 1, segW, gap, isRtl = false)
            val rtlFirst = resolveSliderSegmentStartX(trackWidth, 0, segW, gap, isRtl = true)
            val rtlLast = resolveSliderSegmentStartX(trackWidth, segments - 1, segW, gap, isRtl = true)

            assertEquals(0f, ltrFirst, 1e-3f)
            assertEquals(trackWidth, ltrLast + segW, 1e-3f)
            assertEquals(trackWidth - segW, rtlFirst, 1e-3f)
            assertEquals(trackWidth, rtlFirst + segW, 1e-3f)
            assertEquals(0f, rtlLast, 1e-3f)

            for (i in 0 until segments - 1) {
                val currRtl = resolveSliderSegmentStartX(trackWidth, i, segW, gap, isRtl = true)
                val nextRtl = resolveSliderSegmentStartX(trackWidth, i + 1, segW, gap, isRtl = true)
                assertEquals(segW + gap, currRtl - nextRtl, 1e-3f)
            }
        }

        // Narrow track where segments * segW + (segments - 1) * gap exceeds trackWidth must not produce negative X in RTL
        val narrowWidth = 12f
        val narrowSegments = 10
        val narrowGap = 3f
        val narrowSegW = 3f
        for (i in 0 until narrowSegments) {
            val rtlX = resolveSliderSegmentStartX(narrowWidth, i, narrowSegW, narrowGap, isRtl = true)
            assertTrue(
                "Expected non-negative RTL segment X for narrow track (index=$i, got $rtlX)",
                rtlX >= 0f,
            )
        }
    }

    @Test
    fun chamferedSlidersMirrorThumbPositionAndRenderCleanlyInRtl() {
        val palette = Palettes.ALL.first()
        val packToThumbTag = listOf(
            LayoutPacks.CYBERPUNK to "skin_slider_thumb_cyberpunk",
            LayoutPacks.STARGATE to "skin_slider_thumb_stargate",
        )
        val narrowWidths = listOf(12.dp, 24.dp, 48.dp)
        var sliderValue by mutableFloatStateOf(0f)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Column {
                    for ((pack, _) in packToThumbTag) {
                        LinkpointTheme(palette = palette, layout = pack) {
                            Box(modifier = Modifier.width(200.dp)) {
                                SkinSlider(
                                    value = sliderValue,
                                    onValueChange = { sliderValue = it },
                                    modifier = Modifier.testTag("rtl_chamfer_slider_${pack.key}"),
                                )
                            }
                            for (width in narrowWidths) {
                                Box(modifier = Modifier.width(width)) {
                                    SkinSlider(
                                        value = sliderValue,
                                        onValueChange = { sliderValue = it },
                                        modifier = Modifier.testTag("rtl_chamfer_narrow_${pack.key}_${width.value.toInt()}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val thumbCentersByPack = packToThumbTag.associate { (pack, _) -> pack.key to mutableListOf<Float>() }
        for (targetValue in listOf(0f, 0.5f, 1f)) {
            composeRule.runOnUiThread {
                sliderValue = targetValue
            }
            composeRule.waitForIdle()

            for ((pack, thumbTag) in packToThumbTag) {
                // First matching thumb belongs to the 200.dp slider
                val thumbNode = composeRule.onAllNodesWithTag(thumbTag, useUnmergedTree = true)[0]
                val thumbBounds = thumbNode.assertExists().getBoundsInRoot()
                assertTrue(
                    "Expected positive thumb width for $thumbTag in RTL (value=$targetValue)",
                    (thumbBounds.right - thumbBounds.left) > 0.dp,
                )
                val centerX = ((thumbBounds.left + thumbBounds.right) / 2f).value
                thumbCentersByPack.getValue(pack.key).add(centerX)

                for (width in narrowWidths) {
                    val narrowNode = composeRule.onNodeWithTag("rtl_chamfer_narrow_${pack.key}_${width.value.toInt()}")
                    val narrowBounds = narrowNode.assertExists().getBoundsInRoot()
                    assertTrue(
                        "Expected positive width for ${pack.key} narrow RTL slider at $width (value=$targetValue)",
                        (narrowBounds.right - narrowBounds.left) > 0.dp,
                    )
                    assertTrue(
                        "Expected positive height for ${pack.key} narrow RTL slider at $width (value=$targetValue)",
                        (narrowBounds.bottom - narrowBounds.top) > 0.dp,
                    )
                }
            }
        }

        for ((pack, thumbTag) in packToThumbTag) {
            val centers = thumbCentersByPack.getValue(pack.key)
            assertEquals(3, centers.size)
            assertTrue(
                "Expected $thumbTag to move left in RTL as value increases from 0f (${centers[0]}) to 0.5f (${centers[1]})",
                centers[1] < centers[0],
            )
            assertTrue(
                "Expected $thumbTag to move left in RTL as value increases from 0.5f (${centers[1]}) to 1f (${centers[2]})",
                centers[2] < centers[1],
            )
        }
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
    fun compactDockControlsHonorHighContrastAndCustomBorderWidthsAcrossStates() {
        val palette = Palettes.ALL.first()
        var activePack by mutableStateOf(LayoutPacks.COMPACT)
        var highContrast by mutableStateOf(false)
        var checked by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                Column {
                    SkinSwitchIndicator(checked = checked, enabled = true)
                    SkinCheckboxIndicator(checked = checked, enabled = true)
                    SkinRadioIndicator(selected = checked, enabled = true)
                    Box(modifier = Modifier.width(200.dp)) {
                        SkinSlider(value = 0.5f, onValueChange = {})
                    }
                }
            }
        }

        fun assertCompactBorders(
            label: String,
            expectedSwitch: Dp,
            expectedCheckbox: Dp,
            expectedRadio: Dp,
            expectedSliderThumb: Dp,
        ) {
            val controls = listOf(
                Triple("skin_switch_compact", false, expectedSwitch),
                Triple("skin_checkbox_compact", false, expectedCheckbox),
                Triple("skin_radio_compact", false, expectedRadio),
                Triple("skin_slider_thumb_compact", true, expectedSliderThumb),
            )
            for ((tag, useUnmerged, expectedWidth) in controls) {
                val node = composeRule.onNodeWithTag(tag, useUnmergedTree = useUnmerged)
                val bounds = node.assertExists().getBoundsInRoot()
                assertTrue("$label $tag width must be > 0.dp", (bounds.right - bounds.left) > 0.dp)
                assertTrue("$label $tag height must be > 0.dp", (bounds.bottom - bounds.top) > 0.dp)
                val widths = extractSubtreeBorderWidthsDp(node.fetchSemanticsNode().layoutInfo)
                assertEquals("$label $tag border width", expectedWidth, widths.firstOrNull())
            }
        }

        // Default contrast (borderWidth = 1.dp): baseline stroke widths stay unchanged across states
        for (state in listOf(false, true)) {
            composeRule.runOnUiThread {
                activePack = LayoutPacks.COMPACT
                highContrast = false
                checked = state
            }
            composeRule.waitForIdle()
            assertEquals(1.dp, requireNotNull(capturedLook).controlBorderWidth)
            assertCompactBorders(
                label = "default-contrast(checked=$state)",
                expectedSwitch = 1.dp,
                expectedCheckbox = 1.25.dp,
                expectedRadio = if (state) 1.75.dp else 1.25.dp,
                expectedSliderThumb = 1.25.dp,
            )
        }

        // High contrast: all four Compact Dock controls elevate border width to 2.dp across states
        for (state in listOf(false, true)) {
            composeRule.runOnUiThread {
                activePack = LayoutPacks.COMPACT
                highContrast = true
                checked = state
            }
            composeRule.waitForIdle()
            assertEquals(2.dp, requireNotNull(capturedLook).controlBorderWidth)
            assertCompactBorders(
                label = "high-contrast(checked=$state)",
                expectedSwitch = 2.dp,
                expectedCheckbox = 2.dp,
                expectedRadio = 2.dp,
                expectedSliderThumb = 2.dp,
            )
        }

        // Custom Compact Dock pack with wider borderWidth (> 2.dp) scales cleanly through resolved.controlBorderWidth
        composeRule.runOnUiThread {
            activePack = LayoutPacks.COMPACT.copy(borderWidth = 3.dp)
            highContrast = false
            checked = true
        }
        composeRule.waitForIdle()
        assertEquals(3.dp, requireNotNull(capturedLook).controlBorderWidth)
        assertCompactBorders(
            label = "custom-3dp(checked=true)",
            expectedSwitch = 3.dp,
            expectedCheckbox = 3.dp,
            expectedRadio = 3.dp,
            expectedSliderThumb = 3.dp,
        )
    }

    @Test
    fun polishedGlassControlsHonorHighContrastAndCustomBorderWidthsAcrossStates() {
        val palette = Palettes.ALL.first()
        var activePack by mutableStateOf(LayoutPacks.POLISHED)
        var highContrast by mutableStateOf(false)
        var checked by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                Column {
                    SkinSwitchIndicator(checked = checked, enabled = true)
                    SkinCheckboxIndicator(checked = checked, enabled = true)
                    SkinRadioIndicator(selected = checked, enabled = true)
                    Box(modifier = Modifier.width(200.dp)) {
                        SkinSlider(value = 0.5f, onValueChange = {})
                    }
                }
            }
        }

        fun assertPolishedBorders(
            label: String,
            expectedSwitch: Dp,
            expectedCheckbox: Dp,
            expectedRadio: Dp,
            expectedSliderThumb: Dp,
        ) {
            val controls = listOf(
                Triple("skin_switch_polished", false, expectedSwitch),
                Triple("skin_checkbox_polished", false, expectedCheckbox),
                Triple("skin_radio_polished", false, expectedRadio),
                Triple("skin_slider_thumb_polished", true, expectedSliderThumb),
            )
            for ((tag, useUnmerged, expectedWidth) in controls) {
                val node = composeRule.onNodeWithTag(tag, useUnmergedTree = useUnmerged)
                val bounds = node.assertExists().getBoundsInRoot()
                assertTrue("$label $tag width must be > 0.dp", (bounds.right - bounds.left) > 0.dp)
                assertTrue("$label $tag height must be > 0.dp", (bounds.bottom - bounds.top) > 0.dp)
                val widths = extractSubtreeBorderWidthsDp(node.fetchSemanticsNode().layoutInfo)
                assertEquals("$label $tag border width", expectedWidth, widths.firstOrNull())
            }
        }

        // Default contrast (borderWidth = 1.dp): baseline stroke widths stay unchanged across states
        for (state in listOf(false, true)) {
            composeRule.runOnUiThread {
                activePack = LayoutPacks.POLISHED
                highContrast = false
                checked = state
            }
            composeRule.waitForIdle()
            assertEquals(1.dp, requireNotNull(capturedLook).controlBorderWidth)
            assertPolishedBorders(
                label = "default-contrast(checked=$state)",
                expectedSwitch = 1.dp,
                expectedCheckbox = 1.5.dp,
                expectedRadio = if (state) 2.dp else 1.5.dp,
                expectedSliderThumb = 1.5.dp,
            )
        }

        // High contrast: all four Polished Glass controls elevate border width to 2.dp across states
        for (state in listOf(false, true)) {
            composeRule.runOnUiThread {
                activePack = LayoutPacks.POLISHED
                highContrast = true
                checked = state
            }
            composeRule.waitForIdle()
            assertEquals(2.dp, requireNotNull(capturedLook).controlBorderWidth)
            assertPolishedBorders(
                label = "high-contrast(checked=$state)",
                expectedSwitch = 2.dp,
                expectedCheckbox = 2.dp,
                expectedRadio = 2.dp,
                expectedSliderThumb = 2.dp,
            )
        }

        // Custom Polished Glass pack with wider borderWidth (> 2.dp) scales cleanly through resolved.controlBorderWidth
        for (state in listOf(false, true)) {
            composeRule.runOnUiThread {
                activePack = LayoutPacks.POLISHED.copy(borderWidth = 3.dp)
                highContrast = false
                checked = state
            }
            composeRule.waitForIdle()
            assertEquals(3.dp, requireNotNull(capturedLook).controlBorderWidth)
            assertPolishedBorders(
                label = "custom-3dp(checked=$state)",
                expectedSwitch = 3.dp,
                expectedCheckbox = 3.dp,
                expectedRadio = 3.dp,
                expectedSliderThumb = 3.dp,
            )
        }
    }

    @Test
    fun frutigerAeroControlsRenderInNormalNonGlassAndHighContrastModes() {
        val palette = Palettes.byKey("aero")
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var checked by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.FRUTIGER_AERO,
                    highContrastOverride = highContrast,
                ) {
                    capturedLook = LocalLinkpointLook.current
                    Column {
                        SkinSwitchIndicator(checked = checked, enabled = true)
                        SkinCheckboxIndicator(checked = checked, enabled = true)
                        SkinRadioIndicator(selected = checked, enabled = true)
                    }
                }
            }
        }

        val aeroTags = listOf("skin_switch_aero", "skin_checkbox_aero", "skin_radio_aero")

        // 1. Normal glossed mode (glassEnabled = true, highContrast = false)
        for (state in listOf(false, true)) {
            composeRule.runOnUiThread {
                glassEnabled = true
                highContrast = false
                checked = state
            }
            composeRule.waitForIdle()
            assertEquals(1.dp, requireNotNull(capturedLook).controlBorderWidth)
            for (tag in aeroTags) {
                val node = composeRule.onNodeWithTag(tag)
                val bounds = node.assertExists().getBoundsInRoot()
                assertTrue("normal(checked=$state) $tag width > 0.dp", (bounds.right - bounds.left) > 0.dp)
                assertTrue("normal(checked=$state) $tag height > 0.dp", (bounds.bottom - bounds.top) > 0.dp)
            }
        }

        // 2. Non-glass fallback (glassEnabled = false, highContrast = false): opaque fill + 1.dp controlBorderWidth
        for (state in listOf(false, true)) {
            composeRule.runOnUiThread {
                glassEnabled = false
                highContrast = false
                checked = state
            }
            composeRule.waitForIdle()
            assertEquals(1.dp, requireNotNull(capturedLook).controlBorderWidth)
            for (tag in aeroTags) {
                val node = composeRule.onNodeWithTag(tag)
                val bounds = node.assertExists().getBoundsInRoot()
                assertTrue("non-glass(checked=$state) $tag width > 0.dp", (bounds.right - bounds.left) > 0.dp)
                assertTrue("non-glass(checked=$state) $tag height > 0.dp", (bounds.bottom - bounds.top) > 0.dp)
                val widths = extractSubtreeBorderWidthsDp(node.fetchSemanticsNode().layoutInfo)
                assertTrue("non-glass(checked=$state) $tag expected border widths", widths.isNotEmpty())
                for (width in widths) {
                    assertEquals("non-glass(checked=$state) $tag border width", 1.dp, width)
                }
            }
        }

        // 3. High-contrast mode (highContrast = true, both glassEnabled = true and false): opaque fill + 2.dp border
        for (glass in listOf(true, false)) {
            for (state in listOf(false, true)) {
                composeRule.runOnUiThread {
                    glassEnabled = glass
                    highContrast = true
                    checked = state
                }
                composeRule.waitForIdle()
                assertEquals(2.dp, requireNotNull(capturedLook).controlBorderWidth)
                for (tag in aeroTags) {
                    val node = composeRule.onNodeWithTag(tag)
                    val bounds = node.assertExists().getBoundsInRoot()
                    assertTrue("high-contrast(glass=$glass, checked=$state) $tag width > 0.dp", (bounds.right - bounds.left) > 0.dp)
                    assertTrue("high-contrast(glass=$glass, checked=$state) $tag height > 0.dp", (bounds.bottom - bounds.top) > 0.dp)
                    val widths = extractSubtreeBorderWidthsDp(node.fetchSemanticsNode().layoutInfo)
                    assertTrue("high-contrast(glass=$glass, checked=$state) $tag expected border widths", widths.isNotEmpty())
                    for (width in widths) {
                        assertEquals("high-contrast(glass=$glass, checked=$state) $tag border width", 2.dp, width)
                    }
                }
            }
        }
    }

    @Test
    fun allLayoutPacksHonorHighContrastAndCustomControlBorderWidthsAcrossStates() {
        assertEquals(21, LayoutPacks.ALL.size)
        val palette = Palettes.ALL.first()
        var activePack by mutableStateOf(LayoutPacks.ALL.first())
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(true)
        var checked by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = palette,
                    layout = activePack,
                    highContrastOverride = highContrast,
                ) {
                    capturedLook = LocalLinkpointLook.current
                    Column {
                        Box(modifier = Modifier.testTag("all_packs_audit_switch")) {
                            SkinSwitchIndicator(checked = checked, enabled = true)
                        }
                        Box(modifier = Modifier.testTag("all_packs_audit_checkbox")) {
                            SkinCheckboxIndicator(checked = checked, enabled = true)
                        }
                        Box(modifier = Modifier.testTag("all_packs_audit_radio")) {
                            SkinRadioIndicator(selected = checked, enabled = true)
                        }
                        Box(modifier = Modifier.width(200.dp).testTag("all_packs_audit_slider")) {
                            SkinSlider(value = if (checked) 0.75f else 0.25f, onValueChange = {})
                        }
                    }
                }
            }
        }

        val controlTags = listOf(
            "all_packs_audit_switch",
            "all_packs_audit_checkbox",
            "all_packs_audit_radio",
            "all_packs_audit_slider",
        )
        // Win95 and Winamp render 3D bevel frames via drawWithContent instead of Modifier.border.
        val bevelOnlyPacks = setOf(LayoutPacks.WIN95.key, LayoutPacks.WINAMP.key)

        for (pack in LayoutPacks.ALL) {
            // 1. High Contrast mode across both glassEnabled = true/false and checked = false/true
            for (glass in listOf(true, false)) {
                for (state in listOf(false, true)) {
                    composeRule.runOnUiThread {
                        activePack = pack
                        glassEnabled = glass
                        highContrast = true
                        checked = state
                    }
                    composeRule.waitForIdle()
                    val look = requireNotNull(capturedLook)
                    assertTrue(
                        "pack=${pack.key} HC(glass=$glass, checked=$state) controlBorderWidth=${look.controlBorderWidth} must be >= 2.dp",
                        look.controlBorderWidth >= 2.dp,
                    )
                    val observedWidths = mutableListOf<Dp>()
                    for (tag in controlTags) {
                        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                        node.assertExists()
                        val widths = extractSubtreeBorderWidthsDp(node.fetchSemanticsNode().layoutInfo)
                        for (width in widths) {
                            assertTrue(
                                "pack=${pack.key} HC(glass=$glass, checked=$state) $tag border width $width must be >= 2.dp (all=$widths)",
                                width >= 2.dp,
                            )
                        }
                        observedWidths.addAll(widths)
                    }
                    if (pack.key !in bevelOnlyPacks) {
                        assertTrue(
                            "pack=${pack.key} HC(glass=$glass, checked=$state) expected at least one Modifier.border width",
                            observedWidths.isNotEmpty(),
                        )
                    }
                }
            }

            // 2. Custom 3.dp borderWidth in non-glass mode scales every control border cleanly to >= 3.dp
            for (state in listOf(false, true)) {
                composeRule.runOnUiThread {
                    activePack = pack.copy(borderWidth = 3.dp)
                    glassEnabled = false
                    highContrast = false
                    checked = state
                }
                composeRule.waitForIdle()
                val look = requireNotNull(capturedLook)
                assertEquals(
                    "pack=${pack.key} custom-3dp(checked=$state) controlBorderWidth",
                    3.dp,
                    look.controlBorderWidth,
                )
                val observedWidths = mutableListOf<Dp>()
                for (tag in controlTags) {
                    val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    node.assertExists()
                    val widths = extractSubtreeBorderWidthsDp(node.fetchSemanticsNode().layoutInfo)
                    for (width in widths) {
                        assertTrue(
                            "pack=${pack.key} custom-3dp(checked=$state) $tag border width $width must be >= 3.dp (all=$widths)",
                            width >= 3.dp,
                        )
                    }
                    observedWidths.addAll(widths)
                }
                if (pack.key !in bevelOnlyPacks) {
                    assertTrue(
                        "pack=${pack.key} custom-3dp(checked=$state) expected at least one Modifier.border width",
                        observedWidths.isNotEmpty(),
                    )
                }
            }
        }
    }

    @Test
    fun compactDockLoginHeaderStaysSingleLineWithGapOnNarrowScreensAcrossLocalesAndFontScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.ALL.first()
        var currentLocaleTag by mutableStateOf("es")
        var currentFontScale by mutableFloatStateOf(2.0f)
        var currentLargeType by mutableStateOf(true)
        var currentWidth by mutableStateOf(320.dp)
        var capturedListSpacing by mutableStateOf(0.dp)

        fun localizedContextFor(tag: String) = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            },
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val localizedContext = localizedContextFor(currentLocaleTag)
            val layoutDirection = if (localizedContext.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                LayoutDirection.Rtl
            } else {
                LayoutDirection.Ltr
            }
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration,
                LocalLayoutDirection provides layoutDirection,
                LocalDensity provides Density(baseDensity.density, fontScale = currentFontScale),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.COMPACT,
                    largeTypeEnabled = currentLargeType,
                ) {
                    capturedListSpacing = LocalLinkpointDensity.current.listSpacing
                    Column(modifier = Modifier.width(currentWidth)) {
                        LoginBrandHeader(brandHeader = "Linkpoint")
                    }
                }
            }
        }

        val locales = listOf("es", "ru", "ar")
        val testCases = listOf(
            Triple(320.dp, 2.0f, true),
            Triple(220.dp, 2.0f, true),
        )
        for (localeTag in locales) {
            val expectedCtx = localizedContextFor(localeTag)
            val isRtl = expectedCtx.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val expectedLayoutName = expectedCtx.getString(R.string.settings_theme_pack_compact_name)
            val expectedSignIn = expectedCtx.getString(R.string.shell_login_tab_sign_in)
            for ((width, fontScale, largeType) in testCases) {
                composeRule.runOnUiThread {
                    currentLocaleTag = localeTag
                    currentWidth = width
                    currentFontScale = fontScale
                    currentLargeType = largeType
                }
                composeRule.waitForIdle()

                val ctx = "locale=$localeTag width=$width fontScale=$fontScale largeType=$largeType rtl=$isRtl"
                assertTrue("$ctx expected positive listSpacing (got $capturedListSpacing)", capturedListSpacing > 0.dp)

                val headerNode = composeRule.onNodeWithTag("login_header_compact", useUnmergedTree = true)
                val _ = headerNode.assertExists()
                val headerBounds = headerNode.getBoundsInRoot()
                assertTrue(
                    "$ctx header width (${headerBounds.right - headerBounds.left}) must fit within $width",
                    (headerBounds.right - headerBounds.left) <= width + 0.5.dp,
                )

                val leadingNode = composeRule.onNodeWithText(expectedLayoutName, useUnmergedTree = true)
                val trailingNode = composeRule.onNodeWithText(expectedSignIn, useUnmergedTree = true)
                val _ = leadingNode.assertExists()
                val _ = trailingNode.assertExists()

                val leadingResults = mutableListOf<TextLayoutResult>()
                val _ = leadingNode
                    .fetchSemanticsNode()
                    .config[SemanticsActions.GetTextLayoutResult]
                    .action
                    ?.invoke(leadingResults)
                assertEquals("$ctx leading label expected single TextLayoutResult", 1, leadingResults.size)
                assertEquals(
                    "$ctx leading label must stay on a single line",
                    1,
                    leadingResults.single().lineCount,
                )

                val trailingResults = mutableListOf<TextLayoutResult>()
                val _ = trailingNode
                    .fetchSemanticsNode()
                    .config[SemanticsActions.GetTextLayoutResult]
                    .action
                    ?.invoke(trailingResults)
                assertEquals("$ctx trailing label expected single TextLayoutResult", 1, trailingResults.size)
                assertEquals(
                    "$ctx trailing label must stay on a single line",
                    1,
                    trailingResults.single().lineCount,
                )

                val leadingBounds = leadingNode.getBoundsInRoot()
                val trailingBounds = trailingNode.getBoundsInRoot()
                val horizontalGap = if (isRtl) {
                    leadingBounds.left - trailingBounds.right
                } else {
                    trailingBounds.left - leadingBounds.right
                }
                assertTrue(
                    "$ctx labels must not overlap and must preserve >= $capturedListSpacing gap (got $horizontalGap, leading=$leadingBounds, trailing=$trailingBounds)",
                    horizontalGap >= capturedListSpacing - 0.5.dp,
                )
                assertTrue(
                    "$ctx leading label ($leadingBounds) must stay inside header ($headerBounds)",
                    leadingBounds.left >= headerBounds.left - 0.5.dp &&
                        leadingBounds.right <= headerBounds.right + 0.5.dp,
                )
                assertTrue(
                    "$ctx trailing label ($trailingBounds) must stay inside header ($headerBounds)",
                    trailingBounds.left >= headerBounds.left - 0.5.dp &&
                        trailingBounds.right <= headerBounds.right + 0.5.dp,
                )
            }
        }
    }

    @Test
    fun pipBoyLoginHeaderStaysSingleLineWithUnclippedCrtBadgeAcrossLocalesAndFontScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("pipboy_green")
        var currentLocaleTag by mutableStateOf("en")
        var currentFontScale by mutableFloatStateOf(2.0f)
        var currentLargeType by mutableStateOf(true)
        var currentWidth by mutableStateOf(320.dp)
        var currentCrtEnabled by mutableStateOf(true)
        var capturedListSpacing by mutableStateOf(0.dp)

        fun localizedContextFor(tag: String) = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            },
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val localizedContext = localizedContextFor(currentLocaleTag)
            val layoutDirection = if (localizedContext.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                LayoutDirection.Rtl
            } else {
                LayoutDirection.Ltr
            }
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration,
                LocalLayoutDirection provides layoutDirection,
                LocalDensity provides Density(baseDensity.density, fontScale = currentFontScale),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.PIP_BOY,
                    largeTypeEnabled = currentLargeType,
                ) {
                    CompositionLocalProvider(LocalCrtEffectsEnabled provides currentCrtEnabled) {
                        capturedListSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                        Column(modifier = Modifier.width(currentWidth)) {
                            LoginBrandHeader(brandHeader = "Linkpoint")
                        }
                    }
                }
            }
        }

        val locales = listOf("en", "fr", "es", "ar")
        val expectedBannerByLocale = mapOf(
            "en" to "[ LINKPOINT OS // SIGN IN ]",
            "fr" to "[ LINKPOINT OS // CONNEXION ]",
            "es" to "[ LINKPOINT OS // ENTRAR ]",
            "ar" to "[ LINKPOINT OS // تسجيل الدخول ]",
        )
        val expectedSpokenByLocale = mapOf(
            "en" to "LINKPOINT OS — SIGN IN",
            "fr" to "LINKPOINT OS — CONNEXION",
            "es" to "LINKPOINT OS — ENTRAR",
            "ar" to "LINKPOINT OS — تسجيل الدخول",
        )
        val widths = listOf(320.dp, 220.dp)
        val crtStates = listOf(true, false)
        for (localeTag in locales) {
            val expectedCtx = localizedContextFor(localeTag)
            val isRtl = expectedCtx.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val expectedTitle = expectedCtx.getString(R.string.shell_login_linkpoint_os_sign_in)
            assertEquals(
                "locale=$localeTag expected localized Pip-Boy banner string",
                expectedBannerByLocale.getValue(localeTag),
                expectedTitle,
            )
            val expectedSpoken = expectedSpokenByLocale.getValue(localeTag)
            for (crtEnabled in crtStates) {
                val expectedBadge = expectedCtx.getString(
                    if (crtEnabled) R.string.shell_login_crt_on else R.string.shell_login_crt_off,
                )
                for (width in widths) {
                    composeRule.runOnUiThread {
                        currentLocaleTag = localeTag
                        currentWidth = width
                        currentFontScale = 2.0f
                        currentLargeType = true
                        currentCrtEnabled = crtEnabled
                    }
                    composeRule.waitForIdle()

                    val ctx = "locale=$localeTag width=$width fontScale=2.0 crtEnabled=$crtEnabled rtl=$isRtl"
                    assertTrue("$ctx expected positive listSpacing (got $capturedListSpacing)", capturedListSpacing > 0.dp)

                    val headerNode = composeRule.onNodeWithTag("login_header_pipboy", useUnmergedTree = true)
                    val _ = headerNode.assertExists()
                    val headerBounds = headerNode.getBoundsInRoot()
                    assertTrue(
                        "$ctx header width (${headerBounds.right - headerBounds.left}) must fit within $width",
                        (headerBounds.right - headerBounds.left) <= width + 0.5.dp,
                    )

                    val leadingNode = composeRule.onNodeWithText(expectedTitle, useUnmergedTree = true)
                    val trailingNode = composeRule.onNodeWithText(expectedBadge, useUnmergedTree = true)
                    val _ = leadingNode.assertExists()
                    val _ = trailingNode.assertExists()

                    val spokenDescriptions = leadingNode
                        .fetchSemanticsNode()
                        .config
                        .getOrNull(SemanticsProperties.ContentDescription)
                        .orEmpty()
                    assertEquals(
                        "$ctx leading title must expose clean TalkBack ContentDescription",
                        listOf(expectedSpoken),
                        spokenDescriptions,
                    )
                    val spokenLabel = spokenDescriptions.single()
                    assertTrue(
                        "$ctx spoken TalkBack label '$spokenLabel' must be non-blank, trimmed, and free of [, ], and //",
                        spokenLabel.isNotBlank() &&
                            spokenLabel == spokenLabel.trim() &&
                            '[' !in spokenLabel &&
                            ']' !in spokenLabel &&
                            "//" !in spokenLabel,
                    )

                    val leadingResults = mutableListOf<TextLayoutResult>()
                    val _ = leadingNode
                        .fetchSemanticsNode()
                        .config[SemanticsActions.GetTextLayoutResult]
                        .action
                        ?.invoke(leadingResults)
                    assertEquals("$ctx leading title expected single TextLayoutResult", 1, leadingResults.size)
                    val leadingLayout = leadingResults.single()
                    val leadingLastLine = leadingLayout.lineCount - 1
                    val leadingVisibleEnd = leadingLayout.getLineEnd(leadingLastLine, visibleEnd = true)
                    assertTrue(
                        "$ctx leading title '$expectedTitle' must render completely without ellipsis or truncation " +
                            "(lineCount=${leadingLayout.lineCount}, ellipsized=${leadingLayout.isLineEllipsized(leadingLastLine)}, " +
                            "visibleEnd=$leadingVisibleEnd/${expectedTitle.length})",
                        leadingLayout.lineCount >= 1 &&
                            !leadingLayout.isLineEllipsized(leadingLastLine) &&
                            leadingVisibleEnd == expectedTitle.length,
                    )

                    val trailingResults = mutableListOf<TextLayoutResult>()
                    val _ = trailingNode
                        .fetchSemanticsNode()
                        .config[SemanticsActions.GetTextLayoutResult]
                        .action
                        ?.invoke(trailingResults)
                    assertEquals("$ctx CRT badge expected single TextLayoutResult", 1, trailingResults.size)
                    val trailingLayout = trailingResults.single()
                    assertEquals(
                        "$ctx CRT badge must stay on a single line",
                        1,
                        trailingLayout.lineCount,
                    )
                    val visibleEnd = trailingLayout.getLineEnd(0, visibleEnd = true)
                    val lineRight = trailingLayout.getLineRight(0)
                    assertTrue(
                        "$ctx CRT badge '$expectedBadge' must render completely without clipping or ellipsis " +
                            "(ellipsized=${trailingLayout.isLineEllipsized(0)}, " +
                            "visibleEnd=$visibleEnd/${expectedBadge.length}, " +
                            "size=${trailingLayout.size}, lineRight=$lineRight)",
                        !trailingLayout.isLineEllipsized(0) &&
                            visibleEnd == expectedBadge.length &&
                            lineRight <= trailingLayout.size.width + 0.5f,
                    )

                    val leadingBounds = leadingNode.getBoundsInRoot()
                    val trailingBounds = trailingNode.getBoundsInRoot()
                    val horizontalGap = if (isRtl) {
                        leadingBounds.left - trailingBounds.right
                    } else {
                        trailingBounds.left - leadingBounds.right
                    }
                    val stackedWithoutOverlap = trailingBounds.top >= leadingBounds.bottom - 0.5.dp
                    val singleRowWithoutOverlap = horizontalGap >= capturedListSpacing - 0.5.dp
                    assertTrue(
                        "$ctx labels must not overlap (horizontalGap=$horizontalGap, " +
                            "leading=$leadingBounds, trailing=$trailingBounds, expectedGap=$capturedListSpacing)",
                        singleRowWithoutOverlap || stackedWithoutOverlap,
                    )
                    assertTrue(
                        "$ctx leading title ($leadingBounds) must stay inside header ($headerBounds)",
                        leadingBounds.left >= headerBounds.left - 0.5.dp &&
                            leadingBounds.right <= headerBounds.right + 0.5.dp,
                    )
                    assertTrue(
                        "$ctx CRT badge ($trailingBounds) must stay inside header ($headerBounds)",
                        trailingBounds.left >= headerBounds.left - 0.5.dp &&
                            trailingBounds.right <= headerBounds.right + 0.5.dp,
                    )
                    val _ = composeRule
                        .onNodeWithTag("login_header_pipboy_telemetry_rule", useUnmergedTree = true)
                        .assertExists()
                }
            }
        }
    }

    @Test
    fun pipBoyLoginHeaderColorsMeetWcagContrastAcrossAllPipBoyPalettesAndHighContrast() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        for (key in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(key)
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, highContrast = highContrast)
                val look = LookResolver.resolve(
                    layout = LayoutPacks.PIP_BOY,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val colors = resolvePipBoyLoginHeaderColors(
                    colorScheme = cs,
                    cardSurface = look.cardSurface,
                    textFloor = look.textFloor,
                )
                val expectedFloor = ColorContrast.textFloor(highContrast)
                val opaqueCard = look.cardSurface.copy(alpha = 1f)
                val bannerRatio = ColorContrast.contrastRatio(colors.bannerColor, opaqueCard)
                val badgeRatio = ColorContrast.contrastRatio(colors.crtBadgeColor, opaqueCard)
                assertTrue(
                    "palette=$key hc=$highContrast banner contrast $bannerRatio must be >= $expectedFloor",
                    bannerRatio >= expectedFloor - 0.01,
                )
                assertTrue(
                    "palette=$key hc=$highContrast CRT badge contrast $badgeRatio must be >= $expectedFloor",
                    badgeRatio >= expectedFloor - 0.01,
                )
                val bracketColor = resolvePipBoyTacticalAccentColor(
                    accentColor = cs.primary,
                    surfaceBackground = look.cardSurface,
                    highContrast = highContrast,
                )
                val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)
                val bracketRatio = ColorContrast.contrastRatio(bracketColor, opaqueCard)
                assertTrue(
                    "palette=$key hc=$highContrast bracket contrast $bracketRatio must be >= $expectedChromeFloor",
                    bracketRatio >= expectedChromeFloor - 0.01,
                )
            }
        }
    }

    @Test
    fun pipBoyLoginCardShellAttachesCornerBracketsInStandardAndHighContrastModes() {
        var paletteKey by mutableStateOf("pipboy_green")
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = highContrast,
            ) {
                LoginCardShell(
                    layout = LayoutPacks.PIP_BOY,
                    look = LocalLinkpointLook.current,
                    glassEnabled = false,
                    modifier = Modifier.testTag("pipboy_login_card_shell"),
                ) {
                    LoginBrandHeader(brandHeader = "Linkpoint")
                }
            }
        }

        for (case in listOf("pipboy_green" to false, "pipboy_manual" to false, "pipboy_manual" to true)) {
            composeRule.runOnUiThread {
                paletteKey = case.first
                highContrast = case.second
            }
            composeRule.waitForIdle()
            val cardNode = composeRule.onNodeWithTag("pipboy_login_card_shell").assertIsDisplayed()
            val hasBrackets = cardNode
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .any { it.modifier.javaClass.simpleName == "DrawWithContentElement" }
            assertTrue(
                "Expected Pip-Boy LoginCardShell (${case.first}, hc=${case.second}) to attach pipBoyCornerBrackets",
                hasBrackets,
            )
        }
    }

    @Test
    fun winampUncheckedSwitchInvertsToSunkenSingleBevelWhenPressedAndStaysInertWhenDisabled() {
        var enabled by mutableStateOf(true)
        var pressed by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.WINAMP,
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
            val bevels = composeRule.onNodeWithTag("skin_switch_winamp", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .mapNotNull { it.modifier as? Bevel3DFrameElement }
            assertEquals("WINAMP switch must apply exactly one Bevel3DFrameElement", 1, bevels.size)
            return bevels.single()
        }

        // At rest: enabled unchecked switch is raised 1.25dp single bevel
        val restingBevel = switchBevel()
        assertFalse("Unchecked WINAMP switch must be raised at rest", restingBevel.sunken)
        assertEquals(1.25.dp, restingBevel.strokeWidth)
        assertFalse(restingBevel.doubleBevel)

        // Pressed: enabled unchecked switch inverts to sunken 1.25dp single bevel
        pressed = true
        val pressedBevel = switchBevel()
        assertTrue("Enabled unchecked WINAMP switch must invert to sunken while pressed", pressedBevel.sunken)
        assertEquals(1.25.dp, pressedBevel.strokeWidth)
        assertFalse(pressedBevel.doubleBevel)

        // Released: enabled unchecked switch returns to raised 1.25dp single bevel
        pressed = false
        val releasedBevel = switchBevel()
        assertFalse("Enabled unchecked WINAMP switch must return to raised on release", releasedBevel.sunken)
        assertEquals(1.25.dp, releasedBevel.strokeWidth)
        assertFalse(releasedBevel.doubleBevel)

        // Disabled + pressed: unchecked switch remains raised
        enabled = false
        pressed = true
        val disabledPressedBevel = switchBevel()
        assertFalse(
            "Disabled unchecked WINAMP switch must remain raised even when pressed is true",
            disabledPressedBevel.sunken,
        )
        assertEquals(1.25.dp, disabledPressedBevel.strokeWidth)
        assertFalse(disabledPressedBevel.doubleBevel)
    }

    @Test
    fun m3ExpressiveSwitchUsesStandardGeometryFixedInsetAcrossDensitiesDisabledAndBorderWidth() {
        val palette = Palettes.ALL.first()
        val customBorderPack = LayoutPacks.M3_EXPRESSIVE.copy(
            key = "m3_expressive_custom_border",
            borderWidth = 3.dp,
        )
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var activeDensityProfile by mutableStateOf(DensityProfile.STANDARD)
        var activeHighContrast by mutableStateOf(false)
        var activeChecked by mutableStateOf(true)
        var activeEnabled by mutableStateOf(true)
        var activePressed by mutableStateOf(false)
        var capturedBorderWidth by mutableStateOf(0.dp)
        var capturedHudChipIconGap by mutableStateOf(0.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activePack,
                highContrastOverride = activeHighContrast,
            ) {
                CompositionLocalProvider(
                    LocalLinkpointDensity provides LookResolver.densityTokensFor(activeDensityProfile),
                ) {
                    capturedBorderWidth = LocalLinkpointLook.current.controlBorderWidth
                    capturedHudChipIconGap = LocalLinkpointDensity.current.hudChipIconGap
                    Column {
                        Box(modifier = Modifier.testTag("m3_switch_host")) {
                            SkinSwitchIndicator(
                                checked = activeChecked,
                                enabled = activeEnabled,
                                pressed = activePressed,
                            )
                        }
                        ThemedSwitch(
                            checked = activeChecked,
                            onCheckedChange = { activeChecked = it },
                            enabled = activeEnabled,
                            modifier = Modifier.testTag("m3_themed_switch"),
                        )
                    }
                }
            }
        }

        // 1. Verify concentric M3 cap geometry (52dp x 32dp track; 16dp unchecked, 24dp checked,
        //    and 28dp pressed-when-enabled thumbs centered on (16dp, 16dp) / (36dp, 16dp))
        //    across COMPACT (3dp gap), STANDARD (4dp), and COMFORTABLE (5dp).
        val expectedHudChipGaps = mapOf(
            DensityProfile.COMPACT to 3.dp,
            DensityProfile.STANDARD to 4.dp,
            DensityProfile.COMFORTABLE to 5.dp,
        )
        for (profile in DensityProfile.entries) {
            for (checked in listOf(true, false)) {
                for (enabled in listOf(true, false)) {
                    for (pressed in listOf(false, true)) {
                        composeRule.runOnUiThread {
                            activePack = LayoutPacks.M3_EXPRESSIVE
                            activeDensityProfile = profile
                            activeHighContrast = false
                            activeChecked = checked
                            activeEnabled = enabled
                            activePressed = pressed
                        }
                        composeRule.waitForIdle()

                        val ctx = "M3_EXPRESSIVE(density=$profile, checked=$checked, enabled=$enabled, pressed=$pressed)"
                        assertEquals(
                            "$ctx expected density token hudChipIconGap to vary across profiles",
                            expectedHudChipGaps.getValue(profile),
                            capturedHudChipIconGap,
                        )

                        val trackNode = composeRule.onNodeWithTag("m3_switch_host", useUnmergedTree = true)
                            .assertIsDisplayed()
                        val trackBounds = trackNode.getBoundsInRoot()
                        val trackWidth = trackBounds.right - trackBounds.left
                        val trackHeight = trackBounds.bottom - trackBounds.top
                        assertEquals("$ctx track width must be 52.dp", 52.dp.value, trackWidth.value, 0.5f)
                        assertEquals("$ctx track height must be 32.dp", 32.dp.value, trackHeight.value, 0.5f)

                        val thumbNode = composeRule.onAllNodesWithTag(
                            "skin_switch_m3_expressive_thumb",
                            useUnmergedTree = true,
                        )[0].assertIsDisplayed()
                        val thumbBounds = thumbNode.getBoundsInRoot()
                        val expectedThumbSize = when {
                            pressed && enabled -> 28.dp
                            checked -> 24.dp
                            else -> 16.dp
                        }
                        val thumbWidth = thumbBounds.right - thumbBounds.left
                        val thumbHeight = thumbBounds.bottom - thumbBounds.top
                        assertEquals(
                            "$ctx thumb width must be $expectedThumbSize",
                            expectedThumbSize.value,
                            thumbWidth.value,
                            0.5f,
                        )
                        assertEquals(
                            "$ctx thumb height must be $expectedThumbSize",
                            expectedThumbSize.value,
                            thumbHeight.value,
                            0.5f,
                        )

                        val expectedConcentricInset = (32.dp - expectedThumbSize) / 2f
                        val horizontalInset = if (checked) {
                            trackBounds.right - thumbBounds.right
                        } else {
                            thumbBounds.left - trackBounds.left
                        }
                        assertEquals(
                            "$ctx thumb horizontal inset must be concentric ($expectedConcentricInset) regardless of density profile",
                            expectedConcentricInset.value,
                            horizontalInset.value,
                            0.5f,
                        )

                        val topInset = thumbBounds.top - trackBounds.top
                        val bottomInset = trackBounds.bottom - thumbBounds.bottom
                        assertEquals("$ctx thumb top inset", expectedConcentricInset.value, topInset.value, 0.5f)
                        assertEquals("$ctx thumb bottom inset", expectedConcentricInset.value, bottomInset.value, 0.5f)

                        val thumbCenterX = (thumbBounds.left + thumbBounds.right) / 2f
                        val thumbCenterY = (thumbBounds.top + thumbBounds.bottom) / 2f
                        val expectedCenterX = if (checked) {
                            trackBounds.right - 16.dp
                        } else {
                            trackBounds.left + 16.dp
                        }
                        val expectedCenterY = trackBounds.top + 16.dp
                        assertEquals("$ctx thumb center X must match pill endcap center", expectedCenterX.value, thumbCenterX.value, 0.5f)
                        assertEquals("$ctx thumb center Y must match pill endcap center", expectedCenterY.value, thumbCenterY.value, 0.5f)

                        // Verify ThemedSwitch preserves >= 48.dp accessible touch target around the 32.dp track.
                        val themedSwitchNode = composeRule.onNodeWithTag("m3_themed_switch", useUnmergedTree = true)
                            .assertIsDisplayed()
                        val themedSwitchBounds = themedSwitchNode.getBoundsInRoot()
                        assertTrue(
                            "$ctx ThemedSwitch width (${themedSwitchBounds.right - themedSwitchBounds.left}) must be >= 52.dp",
                            (themedSwitchBounds.right - themedSwitchBounds.left) >= 51.5.dp,
                        )
                        assertTrue(
                            "$ctx ThemedSwitch height (${themedSwitchBounds.bottom - themedSwitchBounds.top}) must be >= 48.dp",
                            (themedSwitchBounds.bottom - themedSwitchBounds.top) >= 47.5.dp,
                        )
                        if (!enabled) {
                            val _ = themedSwitchNode.assertIsNotEnabled()
                        }
                    }
                }
            }
        }

        // 2. Verify border width equals resolved.controlBorderWidth consistently across checked, unchecked,
        //    and pressed states under normal, high-contrast, and custom 3.dp border configurations without
        //    overlapping the border.
        val borderConfigs = listOf(
            Triple(LayoutPacks.M3_EXPRESSIVE, false, "normal"),
            Triple(LayoutPacks.M3_EXPRESSIVE, true, "high_contrast"),
            Triple(customBorderPack, false, "custom_3dp"),
        )
        for ((pack, highContrast, label) in borderConfigs) {
            for (checked in listOf(true, false)) {
                for (pressed in listOf(false, true)) {
                    composeRule.runOnUiThread {
                        activePack = pack
                        activeDensityProfile = DensityProfile.STANDARD
                        activeHighContrast = highContrast
                        activeChecked = checked
                        activeEnabled = true
                        activePressed = pressed
                    }
                    composeRule.waitForIdle()

                    val ctx = "M3_EXPRESSIVE($label, checked=$checked, pressed=$pressed)"
                    if (highContrast) {
                        assertTrue(
                            "$ctx high-contrast controlBorderWidth ($capturedBorderWidth) must be >= 2.dp",
                            capturedBorderWidth >= 2.dp,
                        )
                    }
                    if (label == "custom_3dp") {
                        assertEquals("$ctx custom controlBorderWidth must be 3.dp", 3.dp, capturedBorderWidth)
                    }

                    val trackNode = composeRule.onNodeWithTag("m3_switch_host", useUnmergedTree = true)
                        .assertIsDisplayed()
                    val observedWidths = extractSubtreeBorderWidthsDp(trackNode.fetchSemanticsNode().layoutInfo)
                    assertTrue(
                        "$ctx expected at least one Modifier.border width on M3_EXPRESSIVE_PILL",
                        observedWidths.isNotEmpty(),
                    )
                    for (width in observedWidths) {
                        assertEquals(
                            "$ctx border width must match resolved.controlBorderWidth ($capturedBorderWidth), got $observedWidths",
                            capturedBorderWidth,
                            width,
                        )
                    }

                    val trackBounds = trackNode.getBoundsInRoot()
                    val thumbBounds = composeRule.onAllNodesWithTag(
                        "skin_switch_m3_expressive_thumb",
                        useUnmergedTree = true,
                    )[0].assertIsDisplayed().getBoundsInRoot()
                    val maxThumbForBorder = (32.dp - capturedBorderWidth * 2f).coerceAtLeast(0.dp)
                    val expectedThumbSize = when {
                        pressed -> 28.dp.coerceAtMost(maxThumbForBorder)
                        checked -> 24.dp.coerceAtMost(maxThumbForBorder)
                        else -> 16.dp.coerceAtMost(maxThumbForBorder)
                    }
                    assertEquals(
                        "$ctx thumb width must be $expectedThumbSize",
                        expectedThumbSize.value,
                        (thumbBounds.right - thumbBounds.left).value,
                        0.5f,
                    )
                    assertEquals(
                        "$ctx thumb height must be $expectedThumbSize",
                        expectedThumbSize.value,
                        (thumbBounds.bottom - thumbBounds.top).value,
                        0.5f,
                    )
                    val minBorderClearance = capturedBorderWidth - 0.5.dp
                    assertTrue(
                        "$ctx thumb ($thumbBounds) must not overlap $capturedBorderWidth border inside track ($trackBounds)",
                        thumbBounds.left >= trackBounds.left + minBorderClearance &&
                            thumbBounds.right <= trackBounds.right - minBorderClearance &&
                            thumbBounds.top >= trackBounds.top + minBorderClearance &&
                            thumbBounds.bottom <= trackBounds.bottom - minBorderClearance,
                    )
                    val thumbCenterX = (thumbBounds.left + thumbBounds.right) / 2f
                    val thumbCenterY = (thumbBounds.top + thumbBounds.bottom) / 2f
                    val expectedCenterX = if (checked) trackBounds.right - 16.dp else trackBounds.left + 16.dp
                    val expectedCenterY = trackBounds.top + 16.dp
                    assertEquals("$ctx thumb center X must stay concentric", expectedCenterX.value, thumbCenterX.value, 0.5f)
                    assertEquals("$ctx thumb center Y must stay concentric", expectedCenterY.value, thumbCenterY.value, 0.5f)
                }
            }
        }
    }

    @Test
    fun pipBoyLoginBrandHeaderRendersPausedStatusAndSpokenTalkBackDescriptions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var crtStatus by mutableStateOf(CrtStatus.ON)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
            ) {
                CompositionLocalProvider(
                    LocalCrtStatus provides crtStatus,
                    LocalCrtEffectsEnabled provides (crtStatus == CrtStatus.ON),
                ) {
                    Column(modifier = Modifier.width(320.dp)) {
                        LoginBrandHeader(brandHeader = "Linkpoint")
                    }
                }
            }
        }

        val cases = listOf(
            Triple(CrtStatus.ON, R.string.shell_login_crt_on, R.string.shell_crt_status_on_cd),
            Triple(CrtStatus.OFF, R.string.shell_login_crt_off, R.string.shell_crt_status_off_cd),
            Triple(CrtStatus.PAUSED_POWER, R.string.shell_login_crt_paused, R.string.shell_crt_status_paused_power_cd),
            Triple(CrtStatus.PAUSED_A11Y, R.string.shell_login_crt_paused, R.string.shell_crt_status_paused_a11y_cd),
        )
        for ((status, badgeRes, cdRes) in cases) {
            composeRule.runOnUiThread { crtStatus = status }
            composeRule.waitForIdle()
            val expectedBadge = app.getString(badgeRes)
            val expectedCd = app.getString(cdRes)
            val badgeNode = composeRule.onNodeWithText(expectedBadge, useUnmergedTree = true)
            val _ = badgeNode.assertIsDisplayed()
            val descriptions = badgeNode
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription)
                .orEmpty()
            assertEquals("status=$status must expose spoken TalkBack description", listOf(expectedCd), descriptions)
        }
    }
}
