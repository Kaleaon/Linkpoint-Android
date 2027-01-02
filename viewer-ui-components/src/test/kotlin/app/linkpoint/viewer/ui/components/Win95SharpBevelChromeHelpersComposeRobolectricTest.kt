package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Win95SharpBevelChromeHelpersComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resolveSharpBevelFrameInset_returnsFourDpForWin95SingleForWinampAndZeroForNonBevelPacks() {
        val palette = Palettes.byKey("win95_classic")
        val cases = listOf(
            Triple(LayoutPacks.WIN95, 4.dp, true),
            Triple(LayoutPacks.WINAMP, 1.25.dp, false),
            Triple(LayoutPacks.MAC_AQUA, 0.dp, false),
            Triple(LayoutPacks.LCARS, 0.dp, false),
            Triple(LayoutPacks.STARGATE, 0.dp, false),
            Triple(LayoutPacks.FRUTIGER_AERO, 0.dp, false),
            Triple(LayoutPacks.SKEUOMORPH, 0.dp, false),
            Triple(LayoutPacks.POLISHED, 0.dp, false),
        )
        for ((layout, expectedInset, expectedWin95Chrome) in cases) {
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(palette, layout),
                extra = buildLinkpointExtraColors(palette, layout),
            )
            assertEquals(
                "${layout.key} sharp-bevel frame inset mismatch",
                expectedInset,
                resolveSharpBevelFrameInset(look = look, layout = layout),
            )
            assertEquals(
                "${layout.key} isWin95SharpBevelChrome mismatch",
                expectedWin95Chrome,
                isWin95SharpBevelChrome(look = look, layout = layout),
            )
        }
    }

    @Test
    fun sharpBevelFrameInsetModifier_appliesFourDpInsetInWin95AndZeroInPolished() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                val look = LocalLinkpointLook.current
                val layout = LocalLinkpointLayout.current
                Box(
                    modifier = Modifier
                        .size(100.dp)
                        .testTag("win95_outer")
                        .sharpBevelFrameInset(look = look, layout = layout),
                ) {
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .testTag("win95_inner"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val outer = composeRule.onNodeWithTag("win95_outer").getUnclippedBoundsInRoot()
        val inner = composeRule.onNodeWithTag("win95_inner").getUnclippedBoundsInRoot()
        assertTrue("Expected inner left >= outer left + 4dp", inner.left >= outer.left + 3.5.dp)
        assertTrue("Expected inner top >= outer top + 4dp", inner.top >= outer.top + 3.5.dp)
        assertTrue("Expected inner right <= outer right - 4dp", inner.right <= outer.right - 3.5.dp)
        assertTrue("Expected inner bottom <= outer bottom - 4dp", inner.bottom <= outer.bottom - 3.5.dp)
    }

    @Test
    fun desktopStatusActionButton_usesRaisedToSunkenBevelInWin95AndFlatInPolished() {
        var clicks = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                DesktopStatusActionButton(
                    onClick = { clicks++ },
                    modifier = Modifier.testTag("win95_status_btn"),
                ) {
                    Text("L$ 500")
                }
            }
        }
        composeRule.waitForIdle()

        val buttonNode = composeRule.onNodeWithTag("win95_status_btn")
        val _ = buttonNode.assertIsDisplayed()
        val _ = buttonNode.assertWidthIsAtLeast(48.dp)
        val _ = buttonNode.assertHeightIsAtLeast(48.dp)

        val idleBevels = buttonNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Win95 DesktopStatusActionButton must apply one Bevel3DFrameElement", 1, idleBevels.size)
        assertEquals(2.dp, idleBevels.single().strokeWidth)
        assertTrue(idleBevels.single().doubleBevel)
        assertFalse("Idle DesktopStatusActionButton bevel must be raised", idleBevels.single().sunken)

        val _ = buttonNode.performTouchInput { down(center) }
        composeRule.waitForIdle()

        val pressedBevels = buttonNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals(1, pressedBevels.size)
        assertTrue("Pressed DesktopStatusActionButton bevel must be sunken", pressedBevels.single().sunken)

        val _ = buttonNode.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun desktopStatusActionButton_omitsRetroBevelInNonBevelPack() {
        var clicks = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                DesktopStatusActionButton(
                    onClick = { clicks++ },
                    modifier = Modifier.testTag("polished_status_btn"),
                ) {
                    Text("L$ 500")
                }
            }
        }
        composeRule.waitForIdle()

        val buttonNode = composeRule.onNodeWithTag("polished_status_btn")
        val _ = buttonNode.assertIsDisplayed()
        val _ = buttonNode.assertWidthIsAtLeast(48.dp)
        val _ = buttonNode.assertHeightIsAtLeast(48.dp)

        val bevels = buttonNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Polished DesktopStatusActionButton must not apply retro bevel", 0, bevels.size)

        val _ = buttonNode.performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun win95HudTitlebarBand_rendersTitleAndTrailingContent() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Win95HudTitlebarBand(
                    title = "Camera Controls",
                    modifier = Modifier.testTag("hud_titlebar_band"),
                    trailingContent = {
                        Text(
                            text = "X",
                            modifier = Modifier.testTag("hud_titlebar_close"),
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("hud_titlebar_band").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Camera Controls").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("hud_titlebar_close").assertIsDisplayed()
    }

    @Test
    fun panelChromeStyle_outerPaddingMatchesSharpBevelFrameInsetAcrossPacks() {
        val palette = Palettes.byKey("win95_classic")
        val typography = Typography()
        val cases = listOf(
            LayoutPacks.WIN95 to 4.dp,
            LayoutPacks.WINAMP to 1.25.dp,
            LayoutPacks.MAC_AQUA to 0.dp,
            LayoutPacks.LCARS to 0.dp,
            LayoutPacks.STARGATE to 0.dp,
            LayoutPacks.FRUTIGER_AERO to 0.dp,
            LayoutPacks.SKEUOMORPH to 0.dp,
            LayoutPacks.POLISHED to 0.dp,
        )
        for ((layout, expectedOuterPadding) in cases) {
            val colorScheme = buildLinkpointColorScheme(palette, layout)
            val extra = buildLinkpointExtraColors(palette, layout)
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = colorScheme,
                extra = extra,
            )
            val style = panelChromeStyle(
                pack = layout,
                accentColor = colorScheme.primary,
                colorScheme = colorScheme,
                typography = typography,
                extra = extra,
                resolvedLook = look,
            )
            assertEquals(
                "${layout.key} panelChromeStyle outerPadding mismatch",
                expectedOuterPadding,
                style.outerPadding,
            )
            val modalTokens = modalChromeTokens(
                pack = layout,
                accentColor = colorScheme.primary,
                colorScheme = colorScheme,
                typography = typography,
                extra = extra,
                resolvedLook = look,
            )
            if (layout == LayoutPacks.WIN95) {
                val expectedGradient = resolveWin95TitlebarGradientColors(
                    colorScheme = colorScheme,
                    highContrast = look.highContrast,
                    startColor = colorScheme.primary,
                    preferredContent = style.titleColor,
                )
                assertEquals(
                    "WIN95 panelChromeStyle must populate headerGradientEnd",
                    expectedGradient.end,
                    style.headerGradientEnd,
                )
                assertEquals(
                    "WIN95 modalChromeTokens must propagate headerGradientEnd",
                    expectedGradient.end,
                    modalTokens.panelStyle.headerGradientEnd,
                )
            } else {
                assertEquals(
                    "${layout.key} panelChromeStyle must leave headerGradientEnd null",
                    null,
                    style.headerGradientEnd,
                )
                assertEquals(
                    "${layout.key} modalChromeTokens must leave headerGradientEnd null",
                    null,
                    modalTokens.panelStyle.headerGradientEnd,
                )
            }
        }
    }

    @Test
    fun themedDropdownMenu_insetsItemsByFourDpInWin95AndZeroInPolished() {
        var activeLayout by mutableStateOf<LayoutPack>(LayoutPacks.WIN95)
        composeRule.setContent {
            val palette = if (activeLayout == LayoutPacks.WIN95) {
                Palettes.byKey("win95_classic")
            } else {
                Palettes.ALL.first()
            }
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
            ) {
                Box(modifier = Modifier.size(200.dp)) {
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                        modifier = Modifier.testTag("dropdown_menu_root"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Preferences") },
                            onClick = {},
                            modifier = Modifier.testTag("dropdown_menu_item"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val win95ItemNode = composeRule.onNodeWithTag("dropdown_menu_item")
        val _ = win95ItemNode.assertIsDisplayed()
        val _ = win95ItemNode.assertHeightIsAtLeast(48.dp)
        val win95Outer = composeRule.onNodeWithTag("dropdown_menu_root").getUnclippedBoundsInRoot()
        val win95Item = win95ItemNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Win95 dropdown item left (${win95Item.left}) must be >= outer left (${win95Outer.left}) + 4dp",
            win95Item.left >= win95Outer.left + 3.5.dp,
        )
        assertTrue(
            "Win95 dropdown item top (${win95Item.top}) must be >= outer top (${win95Outer.top}) + 4dp",
            win95Item.top >= win95Outer.top + 3.5.dp,
        )
        assertTrue(
            "Win95 dropdown item right (${win95Item.right}) must be <= outer right (${win95Outer.right}) - 4dp",
            win95Item.right <= win95Outer.right - 3.5.dp,
        )
        assertTrue(
            "Win95 dropdown item bottom (${win95Item.bottom}) must be <= outer bottom (${win95Outer.bottom}) - 4dp",
            win95Item.bottom <= win95Outer.bottom - 3.5.dp,
        )

        composeRule.runOnUiThread {
            activeLayout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val polishedOuter = composeRule.onNodeWithTag("dropdown_menu_root").getUnclippedBoundsInRoot()
        val polishedItem = composeRule.onNodeWithTag("dropdown_menu_item").getUnclippedBoundsInRoot()
        assertTrue(
            "Polished dropdown item left (${polishedItem.left}) should have 0dp sharp-bevel inset from outer (${polishedOuter.left})",
            polishedItem.left - polishedOuter.left <= 0.5.dp,
        )
        assertTrue(
            "Polished dropdown item right (${polishedItem.right}) should have 0dp sharp-bevel inset from outer (${polishedOuter.right})",
            polishedOuter.right - polishedItem.right <= 0.5.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedExposedDropdownMenu_insetsItemsByFourDpInWin95AndZeroInPolished() {
        var activeLayout by mutableStateOf<LayoutPack>(LayoutPacks.WIN95)
        composeRule.setContent {
            val palette = if (activeLayout == LayoutPacks.WIN95) {
                Palettes.byKey("win95_classic")
            } else {
                Palettes.ALL.first()
            }
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
            ) {
                ExposedDropdownMenuBox(
                    expanded = true,
                    onExpandedChange = {},
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Box(
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text("Anchor")
                    }
                    ThemedExposedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                        modifier = Modifier.testTag("exposed_dropdown_root"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Classic Grid") },
                            onClick = {},
                            modifier = Modifier.testTag("exposed_dropdown_item"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val win95ItemNode = composeRule.onNodeWithTag("exposed_dropdown_item")
        val _ = win95ItemNode.assertIsDisplayed()
        val _ = win95ItemNode.assertHeightIsAtLeast(48.dp)
        val win95Outer = composeRule.onNodeWithTag("exposed_dropdown_root").getUnclippedBoundsInRoot()
        val win95Item = win95ItemNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Win95 exposed dropdown item left (${win95Item.left}) must be >= outer left (${win95Outer.left}) + 4dp",
            win95Item.left >= win95Outer.left + 3.5.dp,
        )
        assertTrue(
            "Win95 exposed dropdown item top (${win95Item.top}) must be >= outer top (${win95Outer.top}) + 4dp",
            win95Item.top >= win95Outer.top + 3.5.dp,
        )
        assertTrue(
            "Win95 exposed dropdown item right (${win95Item.right}) must be <= outer right (${win95Outer.right}) - 4dp",
            win95Item.right <= win95Outer.right - 3.5.dp,
        )
        assertTrue(
            "Win95 exposed dropdown item bottom (${win95Item.bottom}) must be <= outer bottom (${win95Outer.bottom}) - 4dp",
            win95Item.bottom <= win95Outer.bottom - 3.5.dp,
        )

        composeRule.runOnUiThread {
            activeLayout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val polishedOuter = composeRule.onNodeWithTag("exposed_dropdown_root").getUnclippedBoundsInRoot()
        val polishedItem = composeRule.onNodeWithTag("exposed_dropdown_item").getUnclippedBoundsInRoot()
        assertTrue(
            "Polished exposed dropdown item left (${polishedItem.left}) should have 0dp sharp-bevel inset from outer (${polishedOuter.left})",
            polishedItem.left - polishedOuter.left <= 0.5.dp,
        )
        assertTrue(
            "Polished exposed dropdown item right (${polishedItem.right}) should have 0dp sharp-bevel inset from outer (${polishedOuter.right})",
            polishedOuter.right - polishedItem.right <= 0.5.dp,
        )
    }

    @Test
    fun themedDialog_insetsTitlebarAndBodyByFourDpInWin95AndZeroInPolished() {
        var activeLayout by mutableStateOf<LayoutPack>(LayoutPacks.WIN95)
        composeRule.setContent {
            val palette = if (activeLayout == LayoutPacks.WIN95) {
                Palettes.byKey("win95_classic")
            } else {
                Palettes.ALL.first()
            }
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
            ) {
                ThemedDialog(
                    title = "Display Settings",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("dialog_root"),
                    closeTestTag = "dialog_close",
                    bodyHorizontalPadding = 0.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .testTag("dialog_body"),
                    ) {
                        Text("Dialog body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val win95Root = composeRule.onNodeWithTag("dialog_root").getUnclippedBoundsInRoot()
        val win95Title = composeRule.onNodeWithText("Display Settings").getUnclippedBoundsInRoot()
        val win95Close = composeRule.onNodeWithTag("dialog_close").getUnclippedBoundsInRoot()
        val win95Body = composeRule.onNodeWithTag("dialog_body").getUnclippedBoundsInRoot()
        assertTrue(
            "Win95 dialog title left (${win95Title.left}) must be >= root left (${win95Root.left}) + 4dp",
            win95Title.left >= win95Root.left + 3.5.dp,
        )
        assertTrue(
            "Win95 dialog close top (${win95Close.top}) must be >= root top (${win95Root.top}) + 4dp",
            win95Close.top >= win95Root.top + 3.5.dp,
        )
        assertTrue(
            "Win95 dialog close right (${win95Close.right}) must be <= root right (${win95Root.right}) - 4dp",
            win95Close.right <= win95Root.right - 3.5.dp,
        )
        assertTrue(
            "Win95 dialog body left (${win95Body.left}) must be >= root left (${win95Root.left}) + 4dp",
            win95Body.left >= win95Root.left + 3.5.dp,
        )
        assertTrue(
            "Win95 dialog body right (${win95Body.right}) must be <= root right (${win95Root.right}) - 4dp",
            win95Body.right <= win95Root.right - 3.5.dp,
        )
        assertTrue(
            "Win95 dialog body bottom (${win95Body.bottom}) must be <= root bottom (${win95Root.bottom}) - 4dp",
            win95Body.bottom <= win95Root.bottom - 3.5.dp,
        )

        composeRule.runOnUiThread {
            activeLayout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val polishedRoot = composeRule.onNodeWithTag("dialog_root").getUnclippedBoundsInRoot()
        val polishedBody = composeRule.onNodeWithTag("dialog_body").getUnclippedBoundsInRoot()
        assertTrue(
            "Polished dialog body left (${polishedBody.left}) should have 0dp sharp-bevel inset from root (${polishedRoot.left})",
            polishedBody.left - polishedRoot.left <= 0.5.dp,
        )
        assertTrue(
            "Polished dialog body right (${polishedBody.right}) should have 0dp sharp-bevel inset from root (${polishedRoot.right})",
            polishedRoot.right - polishedBody.right <= 0.5.dp,
        )
    }

    @Test
    fun themedToolPanel_insetsTitlebarAndBodyByFourDpInWin95AndZeroInPolishedAndEmbedded() {
        var activeLayout by mutableStateOf<LayoutPack>(LayoutPacks.WIN95)
        var embeddedInSheet by mutableStateOf(false)
        composeRule.setContent {
            val palette = if (activeLayout == LayoutPacks.WIN95) {
                Palettes.byKey("win95_classic")
            } else {
                Palettes.ALL.first()
            }
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
            ) {
                ThemedToolPanel(
                    title = "Inventory",
                    onClose = {},
                    modifier = Modifier.testTag("panel_root"),
                    closeTestTag = "panel_close",
                    embeddedInSheet = embeddedInSheet,
                    bodyPaddingOverride = PaddingValues(0.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .testTag("panel_body"),
                    ) {
                        Text("Panel body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val win95Root = composeRule.onNodeWithTag("panel_root").getUnclippedBoundsInRoot()
        val win95Header = composeRule.onNodeWithTag("tool_panel_chrome_header").getUnclippedBoundsInRoot()
        val win95Body = composeRule.onNodeWithTag("panel_body").getUnclippedBoundsInRoot()
        assertTrue(
            "Win95 tool panel header left (${win95Header.left}) must be >= root left (${win95Root.left}) + 4dp",
            win95Header.left >= win95Root.left + 3.5.dp,
        )
        assertTrue(
            "Win95 tool panel header top (${win95Header.top}) must be >= root top (${win95Root.top}) + 4dp",
            win95Header.top >= win95Root.top + 3.5.dp,
        )
        assertTrue(
            "Win95 tool panel header right (${win95Header.right}) must be <= root right (${win95Root.right}) - 4dp",
            win95Header.right <= win95Root.right - 3.5.dp,
        )
        assertTrue(
            "Win95 tool panel body left (${win95Body.left}) must be >= root left (${win95Root.left}) + 4dp",
            win95Body.left >= win95Root.left + 3.5.dp,
        )
        assertTrue(
            "Win95 tool panel body right (${win95Body.right}) must be <= root right (${win95Root.right}) - 4dp",
            win95Body.right <= win95Root.right - 3.5.dp,
        )
        assertTrue(
            "Win95 tool panel body bottom (${win95Body.bottom}) must be <= root bottom (${win95Root.bottom}) - 4dp",
            win95Body.bottom <= win95Root.bottom - 3.5.dp,
        )

        composeRule.runOnUiThread {
            embeddedInSheet = true
        }
        composeRule.waitForIdle()

        val embeddedRoot = composeRule.onNodeWithTag("panel_root").getUnclippedBoundsInRoot()
        val embeddedHeader = composeRule.onNodeWithTag("tool_panel_chrome_header").getUnclippedBoundsInRoot()
        assertTrue(
            "Embedded Win95 tool panel must omit outerPadding on left",
            embeddedHeader.left - embeddedRoot.left <= 0.5.dp,
        )
        assertTrue(
            "Embedded Win95 tool panel must omit outerPadding on top",
            embeddedHeader.top - embeddedRoot.top <= 0.5.dp,
        )

        composeRule.runOnUiThread {
            embeddedInSheet = false
            activeLayout = LayoutPacks.POLISHED
        }
        composeRule.waitForIdle()

        val polishedRoot = composeRule.onNodeWithTag("panel_root").getUnclippedBoundsInRoot()
        val polishedHeader = composeRule.onNodeWithTag("tool_panel_chrome_header").getUnclippedBoundsInRoot()
        val polishedBody = composeRule.onNodeWithTag("panel_body").getUnclippedBoundsInRoot()
        assertTrue(
            "Polished tool panel header left (${polishedHeader.left}) should have 0dp sharp-bevel inset from root (${polishedRoot.left})",
            polishedHeader.left - polishedRoot.left <= 0.5.dp,
        )
        assertTrue(
            "Polished tool panel header top (${polishedHeader.top}) should have 0dp sharp-bevel inset from root (${polishedRoot.top})",
            polishedHeader.top - polishedRoot.top <= 0.5.dp,
        )
        assertTrue(
            "Polished tool panel body left (${polishedBody.left}) should have 0dp sharp-bevel inset from root (${polishedRoot.left})",
            polishedBody.left - polishedRoot.left <= 0.5.dp,
        )
        assertTrue(
            "Polished tool panel body right (${polishedBody.right}) should have 0dp sharp-bevel inset from root (${polishedRoot.right})",
            polishedRoot.right - polishedBody.right <= 0.5.dp,
        )
        assertTrue(
            "Polished tool panel body bottom (${polishedBody.bottom}) should have 0dp sharp-bevel inset from root (${polishedRoot.bottom})",
            polishedRoot.bottom - polishedBody.bottom <= 0.5.dp,
        )
    }
}
