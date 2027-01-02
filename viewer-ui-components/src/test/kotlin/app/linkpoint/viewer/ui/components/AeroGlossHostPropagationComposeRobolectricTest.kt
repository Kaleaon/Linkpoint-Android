package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AeroGlossHostPropagationComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun allGlossedContainerHostsProvideLocalAeroGlossHostInFrutigerAeroMode() {
        var rootInAeroHost = true
        var surfaceInAeroHost = false
        var untreatedSurfaceInAeroHost = true
        var cardInAeroHost = false
        var clickableSurfaceInAeroHost = false
        var viewportOverlayInAeroHost = false
        var dockedSheetInAeroHost = false
        var toolPanelInAeroHost = false
        var hudSurfaceInAeroHost = false
        var tabRowInAeroHost = false
        var modalDialogInAeroHost = false
        var dropdownMenuInAeroHost = false
        var exposedDropdownInAeroHost = false

        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aero"),
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = highContrast,
            ) {
                rootInAeroHost = LocalAeroGlossHost.current
                Column {
                    ThemedSurface {
                        surfaceInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedSurface(applySurfaceTreatment = false) {
                        untreatedSurfaceInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedCard {
                        cardInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedClickableSurface(onClick = {}) {
                        clickableSurfaceInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedViewportOverlay {
                        viewportOverlayInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedDockedSheetSurface {
                        dockedSheetInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedToolPanel(title = "Panel") {
                        toolPanelInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedHudSurface {
                        hudSurfaceInAeroHost = LocalAeroGlossHost.current
                    }
                    ThemedTabRow(selectedTabIndex = 0) {
                        tabRowInAeroHost = LocalAeroGlossHost.current
                        ThemedTab(selected = true, onClick = {}, text = { Text("Tab") })
                    }
                    Box {
                        ThemedDropdownMenu(expanded = true, onDismissRequest = {}) {
                            dropdownMenuInAeroHost = LocalAeroGlossHost.current
                        }
                    }
                    ExposedDropdownMenuBox(expanded = true, onExpandedChange = {}) {
                        Box(Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable))
                        ThemedExposedDropdownMenu(expanded = true, onDismissRequest = {}) {
                            exposedDropdownInAeroHost = LocalAeroGlossHost.current
                        }
                    }
                    ThemedDialog(
                        title = "Dialog",
                        onDismissRequest = {},
                    ) {
                        modalDialogInAeroHost = LocalAeroGlossHost.current
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Root outside any glossed container must not be an Aero gloss host", rootInAeroHost)
        assertTrue("ThemedSurface must provide LocalAeroGlossHost = true", surfaceInAeroHost)
        assertFalse("ThemedSurface(applySurfaceTreatment = false) must not provide LocalAeroGlossHost = true", untreatedSurfaceInAeroHost)
        assertTrue("ThemedCard must provide LocalAeroGlossHost = true", cardInAeroHost)
        assertTrue("ThemedClickableSurface must provide LocalAeroGlossHost = true", clickableSurfaceInAeroHost)
        assertTrue("ThemedViewportOverlay must provide LocalAeroGlossHost = true", viewportOverlayInAeroHost)
        assertTrue("ThemedDockedSheetSurface must provide LocalAeroGlossHost = true", dockedSheetInAeroHost)
        assertTrue("ThemedToolPanel must provide LocalAeroGlossHost = true", toolPanelInAeroHost)
        assertTrue("ThemedHudSurface must provide LocalAeroGlossHost = true", hudSurfaceInAeroHost)
        assertTrue("ThemedTabRow must provide LocalAeroGlossHost = true", tabRowInAeroHost)
        assertTrue("ThemedModalDialog must provide LocalAeroGlossHost = true", modalDialogInAeroHost)
        assertTrue("ThemedDropdownMenu must provide LocalAeroGlossHost = true", dropdownMenuInAeroHost)
        assertTrue("ThemedExposedDropdownMenu must provide LocalAeroGlossHost = true", exposedDropdownInAeroHost)

        // Switching to high-contrast disables SurfaceTreatment.GLOSS across all container hosts
        highContrast = true
        composeRule.waitForIdle()
        assertFalse("ThemedSurface must clear LocalAeroGlossHost in high-contrast", surfaceInAeroHost)
        assertFalse("ThemedCard must clear LocalAeroGlossHost in high-contrast", cardInAeroHost)
        assertFalse("ThemedClickableSurface must clear LocalAeroGlossHost in high-contrast", clickableSurfaceInAeroHost)
        assertFalse("ThemedDockedSheetSurface must clear LocalAeroGlossHost in high-contrast", dockedSheetInAeroHost)
        assertFalse("ThemedToolPanel must clear LocalAeroGlossHost in high-contrast", toolPanelInAeroHost)
        assertFalse("ThemedHudSurface must clear LocalAeroGlossHost in high-contrast", hudSurfaceInAeroHost)
        assertFalse("ThemedTabRow must clear LocalAeroGlossHost in high-contrast", tabRowInAeroHost)
        assertFalse("ThemedModalDialog must clear LocalAeroGlossHost in high-contrast", modalDialogInAeroHost)
        assertFalse("ThemedDropdownMenu must clear LocalAeroGlossHost in high-contrast", dropdownMenuInAeroHost)
        assertFalse("ThemedExposedDropdownMenu must clear LocalAeroGlossHost in high-contrast", exposedDropdownInAeroHost)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun popupDialogAndBottomSheetResetLocalAeroGlossHostWhenOpenedFromGlossedHost() {
        var ancestorInAeroHost = false
        var popupRootInAeroHost = true
        var popupInnerSurfaceInAeroHost = false
        var dialogBodyInAeroHost = false
        var bottomSheetBodyInAeroHost = false
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aero"),
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    ThemedSurface {
                        ancestorInAeroHost = LocalAeroGlossHost.current
                        ThemedPopup(onDismissRequest = {}) {
                            popupRootInAeroHost = LocalAeroGlossHost.current
                            ThemedSurface {
                                popupInnerSurfaceInAeroHost = LocalAeroGlossHost.current
                            }
                        }
                        ThemedDialog(
                            title = "Nested Dialog",
                            onDismissRequest = {},
                        ) {
                            dialogBodyInAeroHost = LocalAeroGlossHost.current
                        }
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            paneTitleText = "Nested Sheet",
                            archetype = AdaptiveSheetArchetype.DEFAULT,
                        ) {
                            bottomSheetBodyInAeroHost = LocalAeroGlossHost.current
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("Outer glossed surface must provide LocalAeroGlossHost = true", ancestorInAeroHost)
        assertFalse("ThemedPopup must reset LocalAeroGlossHost to false at its window boundary", popupRootInAeroHost)
        assertTrue("Standalone ThemedSurface inside ThemedPopup must re-establish LocalAeroGlossHost = true", popupInnerSurfaceInAeroHost)
        assertTrue("ThemedDialog opened from a glossed host must establish its own gloss host", dialogBodyInAeroHost)
        assertTrue("ThemedBottomSheet opened from a glossed host must establish its own gloss host", bottomSheetBodyInAeroHost)

        glassEnabled = false
        composeRule.waitForIdle()
        assertFalse("ThemedPopup root must remain false when glass effects are disabled", popupRootInAeroHost)
        assertFalse("ThemedSurface inside ThemedPopup must clear LocalAeroGlossHost when glass effects are disabled", popupInnerSurfaceInAeroHost)
        assertFalse("ThemedDialog must clear LocalAeroGlossHost when glass effects are disabled", dialogBodyInAeroHost)
        assertFalse("ThemedBottomSheet must clear LocalAeroGlossHost when glass effects are disabled", bottomSheetBodyInAeroHost)
    }

    @Test
    fun nestedHudSurfaceToolPanelAndHudChipKeepHostPropagationAndClearWhenGlassDisabled() {
        var nestedHudInAeroHost = false
        var nestedToolPanelInAeroHost = false
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aero"),
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    ThemedSurface {
                        Column {
                            ThemedHudSurface {
                                nestedHudInAeroHost = LocalAeroGlossHost.current
                            }
                            ThemedToolPanel(title = "Nested Tool") {
                                nestedToolPanelInAeroHost = LocalAeroGlossHost.current
                            }
                            ThemedHudChip(
                                label = "Nested Chip",
                                onClick = {},
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("Nested ThemedHudSurface inside glossed host must preserve LocalAeroGlossHost = true for children", nestedHudInAeroHost)
        assertTrue("Nested ThemedToolPanel inside glossed host must preserve LocalAeroGlossHost = true for children", nestedToolPanelInAeroHost)

        glassEnabled = false
        composeRule.waitForIdle()
        assertFalse("Nested ThemedHudSurface must clear LocalAeroGlossHost when glass is disabled", nestedHudInAeroHost)
        assertFalse("Nested ThemedToolPanel must clear LocalAeroGlossHost when glass is disabled", nestedToolPanelInAeroHost)

        glassEnabled = true
        highContrast = true
        composeRule.waitForIdle()
        assertFalse("Nested ThemedHudSurface must clear LocalAeroGlossHost in high contrast", nestedHudInAeroHost)
        assertFalse("Nested ThemedToolPanel must clear LocalAeroGlossHost in high contrast", nestedToolPanelInAeroHost)
    }

    @Test
    fun chromeDecorationPolicyHudChipAndFloaterBorderRespectAeroGlossHostAndRimOwnership() {
        val pack = LayoutPacks.FRUTIGER_AERO
        val palette = Palettes.byKey("aero")
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, cs)
        val look = LookResolver.resolve(pack, cs, extra)
        val insetFill = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = extra.isLight)

        assertEquals(
            ChromeSurfaceDecorationKind.GLOSS,
            resolveChromeSurfaceDecorationKind(pack, inAeroGlossHost = false),
        )
        assertEquals(
            ChromeSurfaceDecorationKind.STANDARD,
            resolveChromeSurfaceDecorationKind(pack, inAeroGlossHost = true),
        )
        assertTrue(chromeSurfaceUsesShaderBackdrop(pack, inAeroGlossHost = false))
        assertFalse(chromeSurfaceUsesShaderBackdrop(pack, inAeroGlossHost = true))
        assertEquals(
            Color.Transparent,
            resolveChromeSurfaceContainerColor(pack, insetFill, inAeroGlossHost = false),
        )
        assertEquals(
            insetFill,
            resolveChromeSurfaceContainerColor(pack, insetFill, inAeroGlossHost = true),
        )

        val nestedBorder = resolveNestedAeroGlossChromeInsetBorder(
            look = look,
            colorScheme = cs,
            isLight = extra.isLight,
            baseSurface = look.panelSurface,
            insetColor = insetFill,
        )
        assertEquals(
            nestedBorder,
            resolveChromeSurfaceBorder(pack, nestedBorder, inAeroGlossHost = true),
        )
        val borderPolicy = resolveHudSurfaceBorderPolicy(
            pack = pack,
            styleBorder = null,
            fallbackBorder = nestedBorder,
            inAeroGlossHost = true,
        )
        assertEquals(nestedBorder, borderPolicy.surfaceBorder)
        val borderColor = (nestedBorder.brush as SolidColor).value
        val baseSurface = look.panelSurface.copy(alpha = 1f)
        val insetOverBase = ColorContrast.compositeOver(insetFill, baseSurface)
        assertTrue(
            "Nested Aero inset border must meet chrome contrast floor against host surface",
            ColorContrast.contrastRatio(borderColor, baseSurface) >= look.chromeFloor,
        )
        assertTrue(
            "Nested Aero inset border must meet chrome contrast floor against composited inset fill",
            ColorContrast.contrastRatio(borderColor, insetOverBase) >= look.chromeFloor,
        )

        assertTrue(hudChipUsesShaderBackdrop(pack, isActive = false, inAeroGlossHost = false))
        assertFalse(hudChipUsesShaderBackdrop(pack, isActive = false, inAeroGlossHost = true))
        assertFalse(hudChipUsesShaderBackdrop(pack, isActive = true, inAeroGlossHost = true))
        assertTrue(
            "Nested Aero HUD chip must use non-transparent solid background when inAeroGlossHost = true",
            hudChipBackgroundColor(
                pack = pack,
                isActive = false,
                enabled = true,
                activeBaseBg = cs.primary,
                resolvedLook = look,
                colorScheme = cs,
                inAeroGlossHost = true,
            ) != Color.Transparent,
        )

        assertNull(
            "Standalone Frutiger Aero floater geometry popover must defer rim border to glossy shader",
            resolveFloaterGeometryPopoverBorder(look, glassEnabled = true),
        )
        assertNotNull(
            "Frutiger Aero floater geometry popover must keep border when glass is disabled",
            resolveFloaterGeometryPopoverBorder(look, glassEnabled = false),
        )
        val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
        assertNotNull(
            "High-contrast Frutiger Aero floater geometry popover must keep border",
            resolveFloaterGeometryPopoverBorder(hcLook, glassEnabled = true),
        )
        val explicitBorder = BorderStroke(1.dp, cs.outline)
        assertEquals(
            explicitBorder,
            resolveChromeSurfaceBorder(pack, explicitBorder, inAeroGlossHost = true),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun interactiveControlsSuppressAeroGlossInsideGlossedHostsAndWhenGlassOrHighContrastToggled() {
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        val standaloneEntries = listOf(
            SubViewEntry(id = "standalone_seg_one", label = "One"),
            SubViewEntry(id = "standalone_seg_two", label = "Two"),
        )
        val surfaceEntries = listOf(
            SubViewEntry(id = "surface_seg_one", label = "One"),
            SubViewEntry(id = "surface_seg_two", label = "Two"),
        )
        val cardEntries = listOf(
            SubViewEntry(id = "card_seg_one", label = "One"),
            SubViewEntry(id = "card_seg_two", label = "Two"),
        )
        val panelEntries = listOf(
            SubViewEntry(id = "panel_seg_one", label = "One"),
            SubViewEntry(id = "panel_seg_two", label = "Two"),
        )
        val dialogEntries = listOf(
            SubViewEntry(id = "dialog_seg_one", label = "One"),
            SubViewEntry(id = "dialog_seg_two", label = "Two"),
        )
        val sheetEntries = listOf(
            SubViewEntry(id = "sheet_seg_one", label = "One"),
            SubViewEntry(id = "sheet_seg_two", label = "Two"),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aero"),
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Column {
                        // Standalone controls (LocalAeroGlossHost.current == false)
                        ThemedChip(
                            onClick = {},
                            selected = true,
                            label = { Text("Standalone Chip") },
                            modifier = Modifier.testTag("standalone_chip"),
                        )
                        ThemedIconButton(
                            onClick = {},
                            checked = true,
                            modifier = Modifier.testTag("standalone_icon_btn"),
                        ) {
                            Text("I")
                        }
                        ThemedFilledTonalIconButton(
                            onClick = {},
                            modifier = Modifier.testTag("standalone_tonal_btn"),
                        ) {
                            Text("T")
                        }
                        ThemedHudIconButton(
                            onClick = {},
                            active = true,
                            modifier = Modifier.testTag("standalone_hud_btn"),
                        ) {
                            Text("H")
                        }
                        ThemedSegmentedSubViewBar(
                            entries = standaloneEntries,
                            selectedId = "standalone_seg_one",
                            onSelect = {},
                            testTagProvider = { it.id },
                        )

                        // Nested inside ThemedSurface
                        ThemedSurface {
                            Column {
                                ThemedChip(
                                    onClick = {},
                                    selected = true,
                                    label = { Text("Surface Chip") },
                                    modifier = Modifier.testTag("surface_chip"),
                                )
                                ThemedIconButton(
                                    onClick = {},
                                    checked = true,
                                    modifier = Modifier.testTag("surface_icon_btn"),
                                ) {
                                    Text("I")
                                }
                                ThemedFilledTonalIconButton(
                                    onClick = {},
                                    modifier = Modifier.testTag("surface_tonal_btn"),
                                ) {
                                    Text("T")
                                }
                                ThemedHudIconButton(
                                    onClick = {},
                                    active = true,
                                    modifier = Modifier.testTag("surface_hud_btn"),
                                ) {
                                    Text("H")
                                }
                                ThemedSegmentedSubViewBar(
                                    entries = surfaceEntries,
                                    selectedId = "surface_seg_one",
                                    onSelect = {},
                                    testTagProvider = { it.id },
                                )
                            }
                        }

                        // Nested inside ThemedCard
                        ThemedCard {
                            Column {
                                ThemedChip(
                                    onClick = {},
                                    selected = true,
                                    label = { Text("Card Chip") },
                                    modifier = Modifier.testTag("card_chip"),
                                )
                                ThemedIconButton(
                                    onClick = {},
                                    checked = true,
                                    modifier = Modifier.testTag("card_icon_btn"),
                                ) {
                                    Text("I")
                                }
                                ThemedFilledTonalIconButton(
                                    onClick = {},
                                    modifier = Modifier.testTag("card_tonal_btn"),
                                ) {
                                    Text("T")
                                }
                                ThemedHudIconButton(
                                    onClick = {},
                                    active = true,
                                    modifier = Modifier.testTag("card_hud_btn"),
                                ) {
                                    Text("H")
                                }
                                ThemedSegmentedSubViewBar(
                                    entries = cardEntries,
                                    selectedId = "card_seg_one",
                                    onSelect = {},
                                    testTagProvider = { it.id },
                                )
                            }
                        }

                        // Nested inside ThemedToolPanel
                        ThemedToolPanel(title = "Aero Panel") {
                            ThemedChip(
                                onClick = {},
                                selected = true,
                                label = { Text("Panel Chip") },
                                modifier = Modifier.testTag("panel_chip"),
                            )
                            ThemedIconButton(
                                onClick = {},
                                checked = true,
                                modifier = Modifier.testTag("panel_icon_btn"),
                            ) {
                                Text("I")
                            }
                            ThemedFilledTonalIconButton(
                                onClick = {},
                                modifier = Modifier.testTag("panel_tonal_btn"),
                            ) {
                                Text("T")
                            }
                            ThemedHudIconButton(
                                onClick = {},
                                active = true,
                                modifier = Modifier.testTag("panel_hud_btn"),
                            ) {
                                Text("H")
                            }
                            ThemedSegmentedSubViewBar(
                                entries = panelEntries,
                                selectedId = "panel_seg_one",
                                onSelect = {},
                                testTagProvider = { it.id },
                            )
                        }

                        // Nested inside ThemedDialog
                        ThemedDialog(
                            title = "Aero Dialog",
                            onDismissRequest = {},
                        ) {
                            ThemedChip(
                                onClick = {},
                                selected = true,
                                label = { Text("Dialog Chip") },
                                modifier = Modifier.testTag("dialog_chip"),
                            )
                            ThemedIconButton(
                                onClick = {},
                                checked = true,
                                modifier = Modifier.testTag("dialog_icon_btn"),
                            ) {
                                Text("I")
                            }
                            ThemedFilledTonalIconButton(
                                onClick = {},
                                modifier = Modifier.testTag("dialog_tonal_btn"),
                            ) {
                                Text("T")
                            }
                            ThemedHudIconButton(
                                onClick = {},
                                active = true,
                                modifier = Modifier.testTag("dialog_hud_btn"),
                            ) {
                                Text("H")
                            }
                            ThemedSegmentedSubViewBar(
                                entries = dialogEntries,
                                selectedId = "dialog_seg_one",
                                onSelect = {},
                                testTagProvider = { it.id },
                            )
                        }

                        // Nested inside ThemedBottomSheet
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            paneTitleText = "Aero Sheet",
                            archetype = AdaptiveSheetArchetype.DEFAULT,
                        ) {
                            ThemedChip(
                                onClick = {},
                                selected = true,
                                label = { Text("Sheet Chip") },
                                modifier = Modifier.testTag("sheet_chip"),
                            )
                            ThemedIconButton(
                                onClick = {},
                                checked = true,
                                modifier = Modifier.testTag("sheet_icon_btn"),
                            ) {
                                Text("I")
                            }
                            ThemedFilledTonalIconButton(
                                onClick = {},
                                modifier = Modifier.testTag("sheet_tonal_btn"),
                            ) {
                                Text("T")
                            }
                            ThemedHudIconButton(
                                onClick = {},
                                active = true,
                                modifier = Modifier.testTag("sheet_hud_btn"),
                            ) {
                                Text("H")
                            }
                            ThemedSegmentedSubViewBar(
                                entries = sheetEntries,
                                selectedId = "sheet_seg_one",
                                onSelect = {},
                                testTagProvider = { it.id },
                            )
                        }
                    }
                }
            }
        }

        fun modifierNames(tag: String): List<String> = composeRule
            .onNodeWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier.javaClass.simpleName }

        val standaloneTags = listOf(
            "standalone_chip",
            "standalone_icon_btn",
            "standalone_tonal_btn",
            "standalone_hud_btn",
            "standalone_seg_one",
        )
        val nestedTags = listOf("surface", "card", "panel", "dialog", "sheet").flatMap { host ->
            listOf(
                "${host}_chip",
                "${host}_icon_btn",
                "${host}_tonal_btn",
                "${host}_hud_btn",
                "${host}_seg_one",
            )
        }

        composeRule.waitForIdle()
        for (tag in standaloneTags) {
            assertTrue(
                "$tag must attach ThemedFrutigerAeroGlossElement when standalone in FRUTIGER_AERO (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
            val _ = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertHeightIsAtLeast(48.dp)
        }
        for (tag in nestedTags) {
            assertFalse(
                "$tag inside glossed Aero host must NOT attach ThemedFrutigerAeroGlossElement (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
            val _ = composeRule.onNodeWithTag(tag, useUnmergedTree = true).assertHeightIsAtLeast(48.dp)
        }

        // Disabling glass effects suppresses Aero gloss on both standalone and nested controls
        glassEnabled = false
        composeRule.waitForIdle()
        for (tag in standaloneTags + nestedTags) {
            assertFalse(
                "$tag must omit ThemedFrutigerAeroGlossElement when LocalGlassEffectsEnabled = false (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }

        // High-contrast mode suppresses Aero gloss on both standalone and nested controls
        glassEnabled = true
        highContrast = true
        composeRule.waitForIdle()
        for (tag in standaloneTags + nestedTags) {
            assertFalse(
                "$tag must omit ThemedFrutigerAeroGlossElement when highContrastOverride = true (got ${modifierNames(tag)})",
                "ThemedFrutigerAeroGlossElement" in modifierNames(tag),
            )
        }
    }
}
