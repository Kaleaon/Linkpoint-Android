package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFocusRingShape
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.icons.filled.Tune
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharedControlsAndSurfaceTreatmentComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun chromeSurfacesRenderAcrossFrostedGlossBevelAndPipBoyPacks() {
        val packs = listOf(
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.PIP_BOY,
            LayoutPacks.POLISHED,
        )
        var activePack by mutableStateOf(packs.first())
        var showDialog by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedHudSurface(
                        modifier = Modifier.testTag("hud_surface"),
                    ) {
                        Text("HUD Surface")
                    }
                    ThemedToolPanel(
                        title = "Inspector",
                        modifier = Modifier.testTag("tool_panel"),
                    ) {
                        Text("Tool Body")
                    }
                    ThemedDockedSheetSurface(
                        paneTitleText = "Docked Sheet",
                        modifier = Modifier.testTag("docked_sheet"),
                    ) {
                        Text("Sheet Body")
                    }
                    if (showDialog) {
                        ThemedDialog(
                            onDismissRequest = { showDialog = false },
                            title = "Surface Dialog",
                            modifier = Modifier.testTag("themed_dialog"),
                            content = { Text("Dialog Body") },
                        )
                    }
                }
            }
        }

        for (pack in packs) {
            activePack = pack
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("hud_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("tool_panel").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("docked_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("themed_dialog").assertIsDisplayed()
        }
    }

    @Test
    fun themedTabRowAndThemedTabConsumeLookTokensAndPreserveTouchTargets() {
        val packs = listOf(
            LayoutPacks.SWISS,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.LCARS,
            LayoutPacks.M3_EXPRESSIVE,
        )
        var activePack by mutableStateOf(packs.first())
        var selectedIndex by mutableIntStateOf(0)
        var observedTabFocusShape: Shape? = null
        var expectedNavIndicatorShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                expectedNavIndicatorShape = LocalLinkpointLook.current.navIndicatorShape
                ThemedTabRow(
                    selectedTabIndex = selectedIndex,
                    modifier = Modifier.testTag("themed_tab_row"),
                ) {
                    listOf("Access", "Region", "Covenant").forEachIndexed { idx, label ->
                        ThemedTab(
                            selected = selectedIndex == idx,
                            onClick = { selectedIndex = idx },
                            modifier = Modifier.testTag("tab_$idx"),
                            text = {
                                if (idx == 0) {
                                    observedTabFocusShape = LocalFocusRingShape.current
                                }
                                Text(label)
                            },
                        )
                    }
                }
            }
        }

        for (pack in packs) {
            activePack = pack
            selectedIndex = 0
            composeRule.waitForIdle()

            assertEquals(
                "${pack.key} ThemedTab must provide navIndicatorShape to LocalFocusRingShape",
                expectedNavIndicatorShape,
                observedTabFocusShape,
            )

            val tab0Bounds = composeRule.onNodeWithTag("tab_0").getUnclippedBoundsInRoot()
            assertTrue("${pack.key} tab height must be >= 48dp", tab0Bounds.height >= 48.dp)

            val tab1 = composeRule.onNodeWithTag("tab_1")
            val _ = if (pack == LayoutPacks.CYBERPUNK) {
                tab1.performSemanticsAction(SemanticsActions.OnClick)
            } else {
                tab1.performClick()
            }
            composeRule.waitForIdle()
            assertEquals("Clicking tab 1 must update selectedIndex on ${pack.key}", 1, selectedIndex)
        }
    }

    @Test
    fun toggleRowsScaleVerticalPaddingAcrossDensityTiersAndUsePackTileShape() {
        var activePack by mutableStateOf(LayoutPacks.CYBERPUNK) // COMPACT (6.dp)
        var switchChecked by mutableStateOf(false)
        var checkboxChecked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var observedRowFocusShape: Shape? = null
        var expectedTileShape: Shape? = null

        val longSummary = "Line 1\nLine 2\nLine 3"

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                expectedTileShape = LocalLinkpointLook.current.tileShape
                Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                    ThemedSwitchRow(
                        title = "Enable Haptics",
                        summary = longSummary,
                        checked = switchChecked,
                        onCheckedChange = { switchChecked = it },
                        titleAccessory = { observedRowFocusShape = LocalFocusRingShape.current },
                        modifier = Modifier.testTag("switch_row"),
                    )
                    ThemedCheckboxRow(
                        title = "Remember Grid",
                        summary = longSummary,
                        checked = checkboxChecked,
                        onCheckedChange = { checkboxChecked = it },
                        modifier = Modifier.testTag("checkbox_row"),
                    )
                    ThemedRadioRow(
                        title = "Filament Vulkan",
                        summary = longSummary,
                        selected = radioSelected,
                        onClick = { radioSelected = true },
                        modifier = Modifier.testTag("radio_row"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("COMPACT row focus shape must match tileShape", expectedTileShape, observedRowFocusShape)
        val compactSwitchH = composeRule.onNodeWithTag("switch_row").getUnclippedBoundsInRoot().height
        val compactCheckH = composeRule.onNodeWithTag("checkbox_row").getUnclippedBoundsInRoot().height
        val compactRadioH = composeRule.onNodeWithTag("radio_row").getUnclippedBoundsInRoot().height
        assertTrue("COMPACT switch row >= 48dp", compactSwitchH >= 48.dp)
        assertTrue("COMPACT checkbox row >= 48dp", compactCheckH >= 48.dp)
        assertTrue("COMPACT radio row >= 48dp", compactRadioH >= 48.dp)

        // STANDARD (10.dp)
        activePack = LayoutPacks.TERMINAL
        composeRule.waitForIdle()
        assertEquals("STANDARD row focus shape must match tileShape", expectedTileShape, observedRowFocusShape)
        val standardSwitchH = composeRule.onNodeWithTag("switch_row").getUnclippedBoundsInRoot().height
        val standardCheckH = composeRule.onNodeWithTag("checkbox_row").getUnclippedBoundsInRoot().height
        val standardRadioH = composeRule.onNodeWithTag("radio_row").getUnclippedBoundsInRoot().height
        assertTrue("STANDARD switch row ($standardSwitchH) > COMPACT ($compactSwitchH)", standardSwitchH > compactSwitchH)
        assertTrue("STANDARD checkbox row ($standardCheckH) > COMPACT ($compactCheckH)", standardCheckH > compactCheckH)
        assertTrue("STANDARD radio row ($standardRadioH) > COMPACT ($compactRadioH)", standardRadioH > compactRadioH)

        // COMFORTABLE (14.dp)
        activePack = LayoutPacks.M3_EXPRESSIVE
        composeRule.waitForIdle()
        assertEquals("COMFORTABLE row focus shape must match tileShape", expectedTileShape, observedRowFocusShape)
        val comfortableSwitchH = composeRule.onNodeWithTag("switch_row").getUnclippedBoundsInRoot().height
        val comfortableCheckH = composeRule.onNodeWithTag("checkbox_row").getUnclippedBoundsInRoot().height
        val comfortableRadioH = composeRule.onNodeWithTag("radio_row").getUnclippedBoundsInRoot().height
        assertTrue("COMFORTABLE switch row ($comfortableSwitchH) > STANDARD ($standardSwitchH)", comfortableSwitchH > standardSwitchH)
        assertTrue("COMFORTABLE checkbox row ($comfortableCheckH) > STANDARD ($standardCheckH)", comfortableCheckH > standardCheckH)
        assertTrue("COMFORTABLE radio row ($comfortableRadioH) > STANDARD ($standardRadioH)", comfortableRadioH > standardRadioH)
    }

    @Test
    fun themedCheckboxTogglesAndPreserves48DpTouchTargetAcrossPacks() {
        val packs = listOf(
            LayoutPacks.SWISS,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.LCARS,
        )
        var activePack by mutableStateOf(packs.first())
        var checked by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ThemedCheckbox(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    modifier = Modifier.testTag("standalone_checkbox"),
                )
            }
        }

        for (pack in packs) {
            activePack = pack
            checked = false
            composeRule.waitForIdle()

            val node = composeRule.onNodeWithTag("standalone_checkbox")
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("${pack.key} checkbox height >= 48dp", bounds.height >= 48.dp)
            assertTrue("${pack.key} checkbox width >= 48dp", bounds.width >= 48.dp)

            val _ = if (pack == LayoutPacks.CYBERPUNK) {
                node.performSemanticsAction(SemanticsActions.OnClick)
            } else {
                node.performClick()
            }
            composeRule.waitForIdle()
            assertTrue("${pack.key} checkbox should toggle to checked", checked)
        }
    }

    @Test
    fun themedSurfaceRendersAllRolesAndPreservesContrastAcrossAllPacks() {
        val samplePacks = listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.WIN95,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.LCARS,
        )
        var activePack by mutableStateOf(samplePacks.first())

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    for (role in ThemedSurfaceRole.entries) {
                        ThemedSurface(
                            role = role,
                            modifier = Modifier.testTag("themed_surface_${role.name.lowercase()}"),
                        ) {
                            Text("Role ${role.name}")
                        }
                    }
                }
            }
        }

        for (pack in samplePacks) {
            activePack = pack
            composeRule.waitForIdle()
            for (role in ThemedSurfaceRole.entries) {
                val _ = composeRule.onNodeWithTag("themed_surface_${role.name.lowercase()}").assertIsDisplayed()
            }
        }

        // Verify pure-Kotlin style resolution & WCAG AA text contrast across all 21 layout packs.
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            for (role in ThemedSurfaceRole.entries) {
                val style = resolveThemedSurfaceStyle(look, cs, role = role)
                val bg = when {
                    style.containerColor == Color.Transparent -> cs.surface
                    style.containerColor.alpha < 1f -> style.containerColor.compositeOver(cs.surface)
                    else -> style.containerColor
                }
                val ratio = ColorContrast.contrastRatio(style.contentColor, bg)
                assertTrue(
                    "${pack.key}/${role.name} content contrast ($ratio) must meet WCAG AA",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
            val snackStyle = resolveLinkpointSnackbarStyle(look, cs)
            assertEquals("${pack.key} snackbar shape must match look.panelShape", look.panelShape, snackStyle.shape)
            assertTrue(
                "${pack.key} snackbar text contrast must meet WCAG AA",
                ColorContrast.contrastRatio(snackStyle.contentColor, snackStyle.containerColor) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "${pack.key} snackbar action contrast must meet WCAG AA",
                ColorContrast.contrastRatio(snackStyle.actionContentColor, snackStyle.containerColor) >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun linkpointSnackbarHostRendersPackChromeAndEnforces48DpTouchTargets() {
        val packs = listOf(
            LayoutPacks.METRO,
            LayoutPacks.STARGATE,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.WIN95,
            LayoutPacks.LIQUID_GLASS,
        )
        var activePack by mutableStateOf(packs.first())
        val hostState = SnackbarHostState()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                LaunchedEffect(Unit) {
                    val _ = hostState.showSnackbar(
                        message = "Landmark saved",
                        actionLabel = "Undo",
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                LinkpointSnackbarHost(hostState = hostState)
            }
        }

        for (pack in packs) {
            activePack = pack
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
            val actionBounds = composeRule.onNodeWithTag("undo_snackbar_action").getUnclippedBoundsInRoot()
            val dismissBounds = composeRule.onNodeWithTag("undo_snackbar_dismiss").getUnclippedBoundsInRoot()
            assertTrue("${pack.key} snackbar action height >= 48dp", actionBounds.height >= 48.dp)
            assertTrue("${pack.key} snackbar action width >= 48dp", actionBounds.width >= 48.dp)
            assertTrue("${pack.key} snackbar dismiss height >= 48dp", dismissBounds.height >= 48.dp)
            assertTrue("${pack.key} snackbar dismiss width >= 48dp", dismissBounds.width >= 48.dp)
        }
    }

    @Test
    fun linkpointSnackbarHostRendersOnOrbitalHudAcrossLightAndDarkPalettes() {
        val palettes = listOf(
            Palettes.byKey("retro_os"),
            Palettes.byKey("liquid_glass"),
            Palettes.byKey("liquid_glass_dark"),
            Palettes.byKey("aurora"),
        )
        var activePalette by mutableStateOf(palettes.first())
        val hostState = SnackbarHostState()

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.ORBITAL,
            ) {
                LaunchedEffect(Unit) {
                    val _ = hostState.showSnackbar(
                        message = "Teleport bookmark saved",
                        actionLabel = "Undo",
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                LinkpointSnackbarHost(hostState = hostState)
            }
        }

        for (palette in palettes) {
            activePalette = palette
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Teleport bookmark saved").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Undo").assertIsDisplayed()
            val actionBounds = composeRule.onNodeWithTag("undo_snackbar_action").getUnclippedBoundsInRoot()
            val dismissBounds = composeRule.onNodeWithTag("undo_snackbar_dismiss").getUnclippedBoundsInRoot()
            assertTrue("${palette.key} orbital snackbar action height >= 48dp", actionBounds.height >= 48.dp)
            assertTrue("${palette.key} orbital snackbar action width >= 48dp", actionBounds.width >= 48.dp)
            assertTrue("${palette.key} orbital snackbar dismiss height >= 48dp", dismissBounds.height >= 48.dp)
            assertTrue("${palette.key} orbital snackbar dismiss width >= 48dp", dismissBounds.width >= 48.dp)
        }
    }

    @Test
    fun metroSnackbarAndHudSurfaceUseViewportOverlayTokens() {
        val pack = LayoutPacks.METRO
        val typography = Typography()
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val snackStyle = resolveLinkpointSnackbarStyle(look, cs)
            val snackBorder = requireNotNull(snackStyle.border) {
                "${palette.key} x metro snackbar must resolve non-null viewport overlay border"
            }
            assertEquals("${palette.key} x metro snackbar elevation must be 0.dp", 0.dp, snackStyle.elevation)
            val snackBorderColor = requireNotNull((snackBorder.brush as? SolidColor)?.value) {
                "${palette.key} x metro snackbar border must use SolidColor"
            }
            val borderContrast = ColorContrast.contrastRatio(snackBorderColor, snackStyle.containerColor)
            assertTrue(
                "${palette.key} x metro snackbar border contrast ($borderContrast) must meet WCAG AA chrome",
                borderContrast >= ColorContrast.WCAG_AA_CHROME,
            )

            val hudStyle = panelChromeStyle(
                pack = pack,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = look,
            )
            val effectiveHudContainer = resolveChromeSurfaceContainerColor(
                pack = pack,
                fallbackContainerColor = hudStyle.containerColor,
                hasContainerColorOverride = false,
            )
            assertEquals(
                "${palette.key} x metro ThemedHudSurface must use viewportOverlaySurface",
                look.viewportOverlaySurface,
                effectiveHudContainer,
            )
            val overrideColor = cs.errorContainer
            val overriddenHudContainer = resolveChromeSurfaceContainerColor(
                pack = pack,
                fallbackContainerColor = overrideColor,
                hasContainerColorOverride = true,
            )
            assertEquals(
                "${palette.key} x metro ThemedHudSurface must honor containerColorOverride",
                overrideColor,
                overriddenHudContainer,
            )
            val hudBorderPolicy = resolveHudSurfaceBorderPolicy(
                pack = pack,
                styleBorder = hudStyle.border,
                fallbackBorder = look.viewportOverlayBorder ?: look.panelBorder,
            )
            assertNotNull("${palette.key} x metro ThemedHudSurface must resolve non-null border", hudBorderPolicy.surfaceBorder)
            assertEquals(
                "${palette.key} x metro ThemedHudSurface must use viewportOverlayBorder",
                look.viewportOverlayBorder,
                hudBorderPolicy.surfaceBorder,
            )
        }
    }

    @Test
    fun m3ExpressiveAccentedTonalCardRendersWithoutAddingStartPadding() {
        val m3 = LayoutPacks.M3_EXPRESSIVE
        val palette = Palettes.byKey("material_design_dark")
        val scheme = buildLinkpointColorScheme(palette, m3)
        val extra = buildLinkpointExtraColors(palette, m3)
        val look = LookResolver.resolve(m3, scheme, extra)
        assertEquals(0.dp, look.cardAccentBarWidth)
        assertEquals(2.dp, look.cardAccentOutlineWidth)
        assertEquals(null, look.panelBorder)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = m3,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedCard(
                        modifier = Modifier.testTag("m3_plain_card"),
                    ) {
                        Text(
                            text = "Plain tonal card",
                            modifier = Modifier.testTag("m3_plain_card_text"),
                        )
                    }
                    ThemedCard(
                        accentBarColor = scheme.primary,
                        modifier = Modifier.testTag("m3_accented_card"),
                    ) {
                        Text(
                            text = "Accented tonal card",
                            modifier = Modifier.testTag("m3_accented_card_text"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("m3_plain_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("m3_accented_card").assertIsDisplayed()
        val plainLeft = composeRule.onNodeWithTag("m3_plain_card_text").getUnclippedBoundsInRoot().left
        val accentedLeft = composeRule.onNodeWithTag("m3_accented_card_text").getUnclippedBoundsInRoot().left
        assertEquals(
            "Accented M3 tonal card must not add start padding like FLAT or CAP",
            plainLeft,
            accentedLeft,
        )
    }

    @Test
    fun softCardPacksIndentAccentedCardsByFourDpInLtrAndRtlWithoutShiftingUnaccentedCards() {
        val softPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.MAC_AQUA,
        )
        val palette = Palettes.byKey("ink")

        composeRule.setContent {
            Column(modifier = Modifier.fillMaxWidth()) {
                for (pack in softPacks) {
                    val scheme = buildLinkpointColorScheme(palette, pack)
                    LinkpointTheme(
                        palette = palette,
                        layout = pack,
                    ) {
                        ThemedCard(
                            modifier = Modifier.testTag("soft_${pack.key}_plain_ltr"),
                        ) {
                            Text(
                                text = "Plain ${pack.key}",
                                modifier = Modifier.testTag("soft_${pack.key}_plain_ltr_text"),
                            )
                        }
                        ThemedCard(
                            accentBarColor = Color.Transparent,
                            modifier = Modifier.testTag("soft_${pack.key}_transparent_ltr"),
                        ) {
                            Text(
                                text = "Transparent ${pack.key}",
                                modifier = Modifier.testTag("soft_${pack.key}_transparent_ltr_text"),
                            )
                        }
                        ThemedCard(
                            accentBarColor = scheme.error,
                            modifier = Modifier.testTag("soft_${pack.key}_accented_ltr"),
                        ) {
                            Text(
                                text = "Accented ${pack.key}",
                                modifier = Modifier.testTag("soft_${pack.key}_accented_ltr_text"),
                            )
                        }
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            ThemedCard(
                                modifier = Modifier.testTag("soft_${pack.key}_plain_rtl"),
                            ) {
                                Text(
                                    text = "Plain RTL ${pack.key}",
                                    modifier = Modifier.testTag("soft_${pack.key}_plain_rtl_text"),
                                )
                            }
                            ThemedCard(
                                accentBarColor = scheme.error,
                                modifier = Modifier.testTag("soft_${pack.key}_accented_rtl"),
                            ) {
                                Text(
                                    text = "Accented RTL ${pack.key}",
                                    modifier = Modifier.testTag("soft_${pack.key}_accented_rtl_text"),
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        for (pack in softPacks) {
            val plainLeftLtr = composeRule.onNodeWithTag("soft_${pack.key}_plain_ltr_text").getUnclippedBoundsInRoot().left
            val transparentLeftLtr = composeRule.onNodeWithTag("soft_${pack.key}_transparent_ltr_text").getUnclippedBoundsInRoot().left
            val accentedLeftLtr = composeRule.onNodeWithTag("soft_${pack.key}_accented_ltr_text").getUnclippedBoundsInRoot().left

            assertEquals(
                "${pack.key} unaccented soft card must align with Transparent accentBarColor in LTR",
                transparentLeftLtr,
                plainLeftLtr,
            )
            assertEquals(
                "${pack.key} accented soft card must indent content by 3.dp in LTR",
                3.dp.value,
                (accentedLeftLtr - plainLeftLtr).value,
                0.5f,
            )

            val plainRightRtl = composeRule.onNodeWithTag("soft_${pack.key}_plain_rtl_text").getUnclippedBoundsInRoot().right
            val accentedRightRtl = composeRule.onNodeWithTag("soft_${pack.key}_accented_rtl_text").getUnclippedBoundsInRoot().right
            assertEquals(
                "${pack.key} accented soft card must indent content by 3.dp from visual start (right) in RTL",
                3.dp.value,
                (plainRightRtl - accentedRightRtl).value,
                0.5f,
            )
        }
    }

    @Test
    fun retroBevelChromeHelperGatesWinampAndWin95OnlyAndResolvesPolarity() {
        val palette = Palettes.ALL.first()
        val bevelPacks = listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95)
        val nonBevelPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.LCARS,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.SKEUOMORPH,
        )

        for (pack in bevelPacks) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            assertTrue("${pack.key} must enable retro bevel chrome", look.usesRetroBevelChrome())
        }
        for (pack in nonBevelPacks) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            assertFalse("${pack.key} must not enable retro bevel chrome", look.usesRetroBevelChrome())
        }

        assertEquals(RetroBevelPolarity.RAISED, resolveRetroBevelPolarity(selectedOrChecked = false, pressed = false))
        assertEquals(RetroBevelPolarity.SUNKEN, resolveRetroBevelPolarity(selectedOrChecked = true, pressed = false))
        assertEquals(RetroBevelPolarity.PRESSED, resolveRetroBevelPolarity(selectedOrChecked = false, pressed = true))
        assertEquals(RetroBevelPolarity.PRESSED, resolveRetroBevelPolarity(selectedOrChecked = true, pressed = true))
    }

    @Test
    fun winampBevelControlFamiliesPreserveTouchTargetsSemanticsAndFocusRings() {
        val packs = listOf(
            LayoutPacks.WINAMP,
            LayoutPacks.WIN95,
            LayoutPacks.POLISHED,
            LayoutPacks.LCARS,
            LayoutPacks.M3_EXPRESSIVE,
        )
        var activePack by mutableStateOf(packs.first())
        var queryText by mutableStateOf("")
        var noteValue by mutableStateOf(TextFieldValue("Deck note"))
        var filterSelected by mutableStateOf(false)
        var assistClickCount by mutableIntStateOf(0)
        var selectedSegment by mutableStateOf("eq")
        var selectedTab by mutableIntStateOf(0)
        var selectedScrollableTab by mutableIntStateOf(0)
        var iconClickCount by mutableIntStateOf(0)
        var iconChecked by mutableStateOf(false)
        var tonalIconClickCount by mutableIntStateOf(0)

        var expectedChipShape: Shape? = null
        var observedChipFocusShape: Shape? = null
        var expectedTabShape: Shape? = null
        var observedTabFocusShape: Shape? = null
        var expectedButtonShape: Shape? = null
        var observedIconFocusShape: Shape? = null
        var observedTonalIconFocusShape: Shape? = null

        val segmentEntries = listOf(
            SubViewEntry("eq", "EQ"),
            SubViewEntry("pl", "Playlist"),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                val look = LocalLinkpointLook.current
                expectedChipShape = look.chipShape
                expectedTabShape = look.navIndicatorShape
                expectedButtonShape = look.buttonShape

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    ThemedTextField(
                        value = queryText,
                        onValueChange = { queryText = it },
                        label = { Text("Search Inventory") },
                        errorMessage = "Query required",
                        accessibilityLabel = "Search Inventory",
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("winamp_text_string"),
                    )
                    ThemedTextField(
                        value = noteValue,
                        onValueChange = { noteValue = it },
                        label = { Text("Landmark Note") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("winamp_text_tfv"),
                    )
                    Row {
                        ThemedChip(
                            onClick = { filterSelected = !filterSelected },
                            selected = filterSelected,
                            label = {
                                observedChipFocusShape = LocalFocusRingShape.current
                                Text("Favorites")
                            },
                            modifier = Modifier.testTag("winamp_filter_chip"),
                        )
                        ThemedChip(
                            onClick = { assistClickCount++ },
                            label = { Text("Reset") },
                            modifier = Modifier.testTag("winamp_assist_chip"),
                        )
                    }
                    ThemedSegmentedSubViewBar(
                        entries = segmentEntries,
                        selectedId = selectedSegment,
                        onSelect = { selectedSegment = it },
                        hideOnLcars = false,
                    )
                    ThemedTabRow(
                        selectedTabIndex = selectedTab,
                        modifier = Modifier.testTag("winamp_tab_row"),
                    ) {
                        listOf("Main", "Playlist").forEachIndexed { idx, title ->
                            ThemedTab(
                                selected = selectedTab == idx,
                                onClick = { selectedTab = idx },
                                modifier = Modifier.testTag("winamp_tab_$idx"),
                                text = {
                                    if (idx == 0) {
                                        observedTabFocusShape = LocalFocusRingShape.current
                                    }
                                    Text(title)
                                },
                            )
                        }
                    }
                    ThemedTabRow(
                        selectedTabIndex = selectedScrollableTab,
                        scrollable = true,
                        modifier = Modifier.testTag("winamp_scrollable_tab_row"),
                    ) {
                        listOf("Estate", "Region", "Covenant").forEachIndexed { idx, title ->
                            ThemedTab(
                                selected = selectedScrollableTab == idx,
                                onClick = { selectedScrollableTab = idx },
                                modifier = Modifier.testTag("winamp_scrollable_tab_$idx"),
                                text = { Text(title) },
                            )
                        }
                    }
                    Row {
                        ThemedIconButton(
                            onClick = { iconClickCount++ },
                            modifier = Modifier.testTag("winamp_icon_btn"),
                        ) {
                            observedIconFocusShape = LocalFocusRingShape.current
                            Icon(Icons.Filled.PlayArrow, contentDescription = "Play")
                        }
                        ThemedIconButton(
                            onClick = { iconChecked = !iconChecked },
                            checked = iconChecked,
                            modifier = Modifier.testTag("winamp_icon_toggle_btn"),
                        ) {
                            Icon(Icons.Filled.Star, contentDescription = "Favorite")
                        }
                        ThemedFilledTonalIconButton(
                            onClick = { tonalIconClickCount++ },
                            modifier = Modifier.testTag("winamp_tonal_icon_btn"),
                        ) {
                            observedTonalIconFocusShape = LocalFocusRingShape.current
                            Icon(Icons.Filled.Tune, contentDescription = "Equalizer")
                        }
                    }
                }
            }
        }

        for (pack in packs) {
            activePack = pack
            queryText = ""
            filterSelected = false
            assistClickCount = 0
            selectedSegment = "eq"
            selectedTab = 0
            selectedScrollableTab = 0
            iconClickCount = 0
            iconChecked = false
            tonalIconClickCount = 0
            composeRule.waitForIdle()

            // Text fields (String and TextFieldValue overloads)
            val _ = composeRule.onNodeWithTag("winamp_text_string").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Search Inventory").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Query required").assertIsDisplayed()
            composeRule.onNodeWithTag("winamp_text_string").performTextInput("Ahern")
            composeRule.waitForIdle()
            assertEquals("${pack.key} string text field must accept input", "Ahern", queryText)
            val _ = composeRule.onNodeWithTag("winamp_text_tfv").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Landmark Note").assertIsDisplayed()

            // Chips (FilterChip and AssistChip)
            assertEquals("${pack.key} chip focus shape", expectedChipShape, observedChipFocusShape)
            val minTouchPx = with(composeRule.density) { 48.dp.toPx() }
            val filterChipTouchBounds = composeRule.onNodeWithTag("winamp_filter_chip").fetchSemanticsNode().touchBoundsInRoot
            val assistChipTouchBounds = composeRule.onNodeWithTag("winamp_assist_chip").fetchSemanticsNode().touchBoundsInRoot
            assertTrue(
                "${pack.key} filter chip touch height (${filterChipTouchBounds.height}px) >= 48dp (${minTouchPx}px)",
                filterChipTouchBounds.height >= minTouchPx - 0.5f,
            )
            assertTrue(
                "${pack.key} assist chip touch height (${assistChipTouchBounds.height}px) >= 48dp (${minTouchPx}px)",
                assistChipTouchBounds.height >= minTouchPx - 0.5f,
            )
            val _ = composeRule.onNodeWithTag("winamp_filter_chip").performClick()
            val _ = composeRule.onNodeWithTag("winamp_assist_chip").performClick()
            composeRule.waitForIdle()
            assertTrue("${pack.key} filter chip must toggle", filterSelected)
            assertEquals("${pack.key} assist chip must invoke onClick", 1, assistClickCount)

            // Segmented sub-view bar
            val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
            val barNode = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .fetchSemanticsNode()
            val segEqNode = composeRule.onNodeWithTag("subview_tab_eq", useUnmergedTree = true)
                .fetchSemanticsNode()
            val trayBevels = collectContainerBevels(
                segmentNode = segEqNode,
                barNode = barNode,
            )
            if (pack == LayoutPacks.WINAMP || pack == LayoutPacks.WIN95) {
                assertEquals(
                    "${pack.key} segmented bar container must install exactly one Bevel3DFrameElement",
                    1,
                    trayBevels.size,
                )
                val trayBevel = trayBevels.single()
                assertTrue("${pack.key} segmented bar tray bevel must be sunken", trayBevel.sunken)
                assertFalse("${pack.key} segmented bar tray bevel must use single stroke (doubleBevel = false)", trayBevel.doubleBevel)
                assertTrue(
                    "${pack.key} segmented bar container must install zero raised Bevel3DFrameElements",
                    trayBevels.none { !it.sunken },
                )
            } else {
                assertTrue(
                    "${pack.key} segmented bar container must install zero Bevel3DFrameElements",
                    trayBevels.isEmpty(),
                )
            }
            val segEqBounds = composeRule.onNodeWithTag("subview_tab_eq").getUnclippedBoundsInRoot()
            assertTrue("${pack.key} segment height >= 48dp", segEqBounds.height >= 48.dp)
            val _ = composeRule.onNodeWithTag("subview_tab_pl").performClick()
            composeRule.waitForIdle()
            assertEquals("${pack.key} segmented bar must switch selection", "pl", selectedSegment)

            // Tabs (fixed and scrollable)
            val isRetroBevelPack = pack == LayoutPacks.WINAMP || pack == LayoutPacks.WIN95
            val _ = composeRule.onNodeWithTag("winamp_tab_row").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("winamp_scrollable_tab_row").assertIsDisplayed()
            assertEquals("${pack.key} tab focus shape", expectedTabShape, observedTabFocusShape)
            val fixedIndicator = composeRule.onNode(
                hasTestTag(THEMED_TAB_ROW_INDICATOR_TAG) and hasAnyAncestor(hasTestTag("winamp_tab_row")),
                useUnmergedTree = true,
            )
            val scrollableIndicator = composeRule.onNode(
                hasTestTag(THEMED_TAB_ROW_INDICATOR_TAG) and hasAnyAncestor(hasTestTag("winamp_scrollable_tab_row")),
                useUnmergedTree = true,
            )
            if (isRetroBevelPack) {
                fixedIndicator.assertDoesNotExist()
                scrollableIndicator.assertDoesNotExist()
            } else {
                val _ = fixedIndicator.assertExists()
                val _ = scrollableIndicator.assertExists()
            }
            val tab0Bounds = composeRule.onNodeWithTag("winamp_tab_0").getUnclippedBoundsInRoot()
            assertTrue("${pack.key} tab height >= 48dp", tab0Bounds.height >= 48.dp)
            val _ = composeRule.onNodeWithTag("winamp_tab_1").performClick()
            val scrollableTab0Bounds = composeRule.onNodeWithTag("winamp_scrollable_tab_0").getUnclippedBoundsInRoot()
            assertTrue("${pack.key} scrollable tab height >= 48dp", scrollableTab0Bounds.height >= 48.dp)
            val _ = composeRule.onNodeWithTag("winamp_scrollable_tab_1").performClick()
            composeRule.waitForIdle()
            assertEquals("${pack.key} tab click must update selection", 1, selectedTab)
            assertEquals("${pack.key} scrollable tab click must update selection", 1, selectedScrollableTab)

            // Icon buttons (standard, toggleable, and filled tonal)
            assertEquals("${pack.key} icon button focus shape", expectedButtonShape, observedIconFocusShape)
            assertEquals("${pack.key} tonal icon button focus shape", expectedButtonShape, observedTonalIconFocusShape)
            for (tag in listOf("winamp_icon_btn", "winamp_icon_toggle_btn", "winamp_tonal_icon_btn")) {
                val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                assertTrue("${pack.key} $tag height >= 48dp", bounds.height >= 48.dp)
                assertTrue("${pack.key} $tag width >= 48dp", bounds.width >= 48.dp)
            }
            val _ = composeRule.onNodeWithTag("winamp_icon_btn").performClick()
            val _ = composeRule.onNodeWithTag("winamp_icon_toggle_btn").performClick()
            val _ = composeRule.onNodeWithTag("winamp_tonal_icon_btn").performClick()
            composeRule.waitForIdle()
            assertEquals("${pack.key} icon button click count", 1, iconClickCount)
            assertTrue("${pack.key} icon toggle button checked", iconChecked)
            assertEquals("${pack.key} tonal icon button click count", 1, tonalIconClickCount)
        }
    }

    private fun collectContainerBevels(
        segmentNode: SemanticsNode,
        barNode: SemanticsNode,
    ): List<Bevel3DFrameElement> {
        val out = mutableListOf<Bevel3DFrameElement>()
        var current: LayoutInfo? = segmentNode.layoutInfo.parentInfo
        val barLayout = barNode.layoutInfo
        while (current != null) {
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    if (element is Bevel3DFrameElement) {
                        out += element
                    }
                }
            }
            if (current == barLayout) break
            current = current.parentInfo
        }
        return out
    }

    @Test
    fun shouldApplySegmentedSubViewBarSurfaceTreatmentDisablesInnerTreatmentOnlyForCustomBeveledFillTrays() {
        val lightPalette = Palettes.ALL.first { it.light }
        val darkPalette = Palettes.ALL.first { !it.light }

        fun resolveLook(packKey: String, dark: Boolean = false) = run {
            val pack = LayoutPacks.byKey(packKey)
            val palette = if (dark) darkPalette else lightPalette
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            LookResolver.resolve(pack, cs, extra)
        }

        // Custom-beveled SegStyle.FILL trays must disable inner ThemedSurface treatment
        val winampLook = resolveLook("winamp", dark = true)
        assertFalse(
            "WINAMP_CLASSIC FILL tray must disable inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(winampLook),
        )
        val win95Look = resolveLook("win95", dark = false)
        assertFalse(
            "WIN95_CLASSIC FILL tray must disable inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(win95Look),
        )
        val skeuomorphLook = resolveLook("skeuomorph", dark = false)
        assertFalse(
            "SKEUOMORPH FILL tray must disable inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(skeuomorphLook),
        )

        // Retro bevel look with retroControlBevel disabled must keep inner surface treatment so bevels are not dropped
        val win95DisabledBevelLook = win95Look.copy(
            retroControlBevel = win95Look.retroControlBevel.copy(enabled = false),
        )
        assertTrue(
            "Retro look with retroControlBevel.enabled = false must keep inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(win95DisabledBevelLook),
        )

        // Other surface treatments and Pip-Boy must keep inner surface treatment
        assertTrue(
            "FRUTIGER_AERO (GLOSS) must keep inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(resolveLook("frutiger_aero")),
        )
        assertTrue(
            "MAC_AQUA (AQUA_PORCELAIN) must keep inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(resolveLook("mac_aqua")),
        )
        assertTrue(
            "PIP_BOY must keep inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(resolveLook("pip_boy", dark = true)),
        )
        val orbitalLook = resolveLook("orbital", dark = true)
        assertTrue(
            "ORBITAL (FROSTED) must keep inner surface treatment when not nested in a frosted host",
            shouldApplySegmentedSubViewBarSurfaceTreatment(orbitalLook),
        )
        assertFalse(
            "ORBITAL (FROSTED) must disable inner surface treatment when nested in a frosted host",
            shouldApplySegmentedSubViewBarSurfaceTreatment(orbitalLook, nestedInFrostedHost = true),
        )

        // Non-FILL SegStyle values must keep inner surface treatment even on bevel looks
        assertTrue(
            "SegStyle.PIVOT must keep inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(winampLook, segStyle = SegStyle.PIVOT),
        )
        assertTrue(
            "SegStyle.TEXT must keep inner surface treatment",
            shouldApplySegmentedSubViewBarSurfaceTreatment(skeuomorphLook, segStyle = SegStyle.TEXT),
        )
    }

    @Test
    fun darkSharpBevelSnackbarUsesDarkGunmetalSurfaceWithRaisedBevelPolarityAndContrast() {
        val winampPalette = Palettes.byKey("winamp_classic")
        val winampCs = buildLinkpointColorScheme(winampPalette, LayoutPacks.WINAMP)
        val winampExtra = buildLinkpointExtraColors(winampPalette, LayoutPacks.WINAMP)

        for (highContrast in listOf(false, true)) {
            val look = LookResolver.resolve(
                layout = LayoutPacks.WINAMP,
                colorScheme = winampCs,
                extra = winampExtra,
                highContrast = highContrast,
            )
            val style = resolveLinkpointSnackbarStyle(look = look, colorScheme = winampCs, pack = LayoutPacks.WINAMP)
            val mode = if (highContrast) "high-contrast" else "normal"

            assertEquals(
                "WINAMP ($mode) snackbar must use surfaceContainerHigh (#222835)",
                Color(0xFF222835),
                style.containerColor,
            )
            assertEquals(
                "WINAMP ($mode) snackbar containerColor must match colorScheme.surfaceContainerHigh",
                winampCs.surfaceContainerHigh,
                style.containerColor,
            )

            val bevel = resolveBevel3DColors(
                isLight = winampPalette.light,
                specularHighlight = ColorContrast.specularHighlightFor(winampCs),
                surfaceBright = winampCs.surfaceBright,
                scrim = winampCs.scrim,
            )
            val compositedOuterLight = bevel.outerLight.compositeOver(style.containerColor)
            val compositedOuterDark = bevel.outerDark.compositeOver(style.containerColor)
            val containerLum = ColorContrast.relativeLuminance(style.containerColor)
            assertTrue(
                "WINAMP ($mode) composited outerLight must be brighter than containerColor",
                ColorContrast.relativeLuminance(compositedOuterLight) > containerLum,
            )
            assertTrue(
                "WINAMP ($mode) composited outerDark must be darker than containerColor",
                ColorContrast.relativeLuminance(compositedOuterDark) < containerLum,
            )

            val minFloor = ColorContrast.textFloor(highContrast)
            assertTrue(
                "WINAMP ($mode) snackbar message contrast must meet $minFloor:1",
                ColorContrast.contrastRatio(style.contentColor, style.containerColor) >= minFloor,
            )
            assertTrue(
                "WINAMP ($mode) snackbar action contrast must meet $minFloor:1",
                ColorContrast.contrastRatio(style.actionContentColor, style.containerColor) >= minFloor,
            )
        }

        // Fallback to surface when surfaceContainerHigh is unspecified or transparent
        val normalWinampLook = LookResolver.resolve(LayoutPacks.WINAMP, winampCs, winampExtra)
        val unspecifiedFallback = resolveLinkpointSnackbarStyle(
            look = normalWinampLook,
            colorScheme = winampCs.copy(surfaceContainerHigh = Color.Unspecified),
            pack = LayoutPacks.WINAMP,
        )
        assertEquals(winampCs.surface, unspecifiedFallback.containerColor)
        val transparentFallback = resolveLinkpointSnackbarStyle(
            look = normalWinampLook,
            colorScheme = winampCs.copy(surfaceContainerHigh = Color.Transparent),
            pack = LayoutPacks.WINAMP,
        )
        assertEquals(winampCs.surface, transparentFallback.containerColor)

        // Light sharp-bevel (WIN95 + retro_os) and non-bevel packs keep inverseSurface
        val preservedCases = listOf(
            Palettes.byKey("retro_os") to LayoutPacks.WIN95,
            winampPalette to LayoutPacks.M3_EXPRESSIVE,
            winampPalette to LayoutPacks.METRO,
        )
        for ((palette, pack) in preservedCases) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val style = resolveLinkpointSnackbarStyle(look = look, colorScheme = cs, pack = pack)
            assertEquals(
                "${palette.key} x ${pack.key} snackbar must keep inverseSurface",
                cs.inverseSurface,
                style.containerColor,
            )
        }
    }

    @Test
    fun winampLightPalettesUseSurfaceContainerHighBevelChassisWhileWin95KeepsInverseSurface() {
        val lightPalettes = Palettes.ALL.filter { it.light }
        assertEquals("Expected 17 canonical light palettes", 17, lightPalettes.size)

        for (palette in lightPalettes) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.WINAMP)

            for (highContrast in listOf(false, true)) {
                val mode = if (highContrast) "high-contrast" else "normal"
                val look = LookResolver.resolve(
                    layout = LayoutPacks.WINAMP,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val style = resolveLinkpointSnackbarStyle(
                    look = look,
                    colorScheme = cs,
                    pack = LayoutPacks.WINAMP,
                )

                assertEquals(
                    "WINAMP x ${palette.key} ($mode) snackbar must use surfaceContainerHigh",
                    cs.surfaceContainerHigh,
                    style.containerColor,
                )
                assertTrue(
                    "WINAMP x ${palette.key} ($mode) snackbar container must remain a light surface",
                    ColorContrast.isLightSurface(style.containerColor),
                )

                val minFloor = ColorContrast.textFloor(highContrast)
                assertTrue(
                    "WINAMP x ${palette.key} ($mode) snackbar content contrast must meet $minFloor:1",
                    ColorContrast.contrastRatio(style.contentColor, style.containerColor) >= minFloor,
                )
                assertTrue(
                    "WINAMP x ${palette.key} ($mode) snackbar action contrast must meet $minFloor:1",
                    ColorContrast.contrastRatio(style.actionContentColor, style.containerColor) >= minFloor,
                )
            }

            // Fallback to surface when surfaceContainerHigh is unspecified or transparent
            val normalLook = LookResolver.resolve(LayoutPacks.WINAMP, cs, extra)
            val unspecifiedFallback = resolveLinkpointSnackbarStyle(
                look = normalLook,
                colorScheme = cs.copy(surfaceContainerHigh = Color.Unspecified),
                pack = LayoutPacks.WINAMP,
            )
            assertEquals(
                "WINAMP x ${palette.key} unspecified surfaceContainerHigh must fall back to surface",
                cs.surface,
                unspecifiedFallback.containerColor,
            )
            val transparentFallback = resolveLinkpointSnackbarStyle(
                look = normalLook,
                colorScheme = cs.copy(surfaceContainerHigh = Color.Transparent),
                pack = LayoutPacks.WINAMP,
            )
            assertEquals(
                "WINAMP x ${palette.key} transparent surfaceContainerHigh must fall back to surface",
                cs.surface,
                transparentFallback.containerColor,
            )
        }

        // WIN95 with retro_os must still keep inverseSurface
        val retroOs = Palettes.byKey("retro_os")
        val win95Cs = buildLinkpointColorScheme(retroOs, LayoutPacks.WIN95)
        val win95Extra = buildLinkpointExtraColors(retroOs, LayoutPacks.WIN95)
        val win95Look = LookResolver.resolve(LayoutPacks.WIN95, win95Cs, win95Extra)
        val win95Style = resolveLinkpointSnackbarStyle(
            look = win95Look,
            colorScheme = win95Cs,
            pack = LayoutPacks.WIN95,
        )
        assertEquals(
            "WIN95 x retro_os snackbar must keep inverseSurface",
            win95Cs.inverseSurface,
            win95Style.containerColor,
        )
    }

    @Test
    fun artDecoThemedTabRowUsesHighContrastActiveUnderlineHeightInFixedAndScrollableRows() {
        var highContrast by mutableStateOf(false)
        var fixedSelected by mutableIntStateOf(0)
        var scrollableSelected by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.RULE_RAIL,
                highContrastOverride = highContrast,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ThemedTabRow(
                        selectedTabIndex = fixedSelected,
                        scrollable = false,
                        modifier = Modifier.testTag("art_deco_fixed_tab_row"),
                    ) {
                        listOf("General", "Estate", "Covenant").forEachIndexed { idx, label ->
                            ThemedTab(
                                selected = fixedSelected == idx,
                                onClick = { fixedSelected = idx },
                                text = { Text(label) },
                            )
                        }
                    }
                    ThemedTabRow(
                        selectedTabIndex = scrollableSelected,
                        scrollable = true,
                        modifier = Modifier.testTag("art_deco_scrollable_tab_row"),
                    ) {
                        listOf("General", "Estate", "Covenant").forEachIndexed { idx, label ->
                            ThemedTab(
                                selected = scrollableSelected == idx,
                                onClick = { scrollableSelected = idx },
                                text = { Text(label) },
                            )
                        }
                    }
                }
            }
        }

        val fixedIndicator = composeRule.onNode(
            hasTestTag(THEMED_TAB_ROW_INDICATOR_TAG) and hasAnyAncestor(hasTestTag("art_deco_fixed_tab_row")),
            useUnmergedTree = true,
        )
        val scrollableIndicator = composeRule.onNode(
            hasTestTag(THEMED_TAB_ROW_INDICATOR_TAG) and hasAnyAncestor(hasTestTag("art_deco_scrollable_tab_row")),
            useUnmergedTree = true,
        )

        composeRule.waitForIdle()
        val stdFixedHeight = fixedIndicator.getUnclippedBoundsInRoot().height
        val stdScrollableHeight = scrollableIndicator.getUnclippedBoundsInRoot().height
        assertEquals("Standard Art Deco fixed indicator height must be 2.dp", 2f, stdFixedHeight.value, 0.25f)
        assertEquals("Standard Art Deco scrollable indicator height must be 2.dp", 2f, stdScrollableHeight.value, 0.25f)

        highContrast = true
        composeRule.waitForIdle()
        val hcFixedHeight = fixedIndicator.getUnclippedBoundsInRoot().height
        val hcScrollableHeight = scrollableIndicator.getUnclippedBoundsInRoot().height
        assertEquals("High Contrast Art Deco fixed indicator height must be 3.dp", 3f, hcFixedHeight.value, 0.25f)
        assertEquals("High Contrast Art Deco scrollable indicator height must be 3.dp", 3f, hcScrollableHeight.value, 0.25f)
        assertTrue(
            "High Contrast fixed indicator ($hcFixedHeight) must be thicker than standard ($stdFixedHeight)",
            hcFixedHeight > stdFixedHeight,
        )
        assertTrue(
            "High Contrast scrollable indicator ($hcScrollableHeight) must be thicker than standard ($stdScrollableHeight)",
            hcScrollableHeight > stdScrollableHeight,
        )
    }
}
