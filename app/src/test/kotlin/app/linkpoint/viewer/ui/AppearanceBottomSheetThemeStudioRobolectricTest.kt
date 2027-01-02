package app.linkpoint.viewer.ui

import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.ThemeValidationError
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppearanceBottomSheetThemeStudioRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun threeTabsRenderWith48dpTouchTargetsAndSwitchBetweenCustomizePalettesAndLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.byKey(paletteKey), layout = LayoutPacks.DEFAULT) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Tabs meet 48dp minimum height
        val _ = composeRule.onNodeWithTag("appearance_tab_customize").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Footer actions meet 48dp minimum height
        val _ = composeRule.onNodeWithTag("theme_studio_save").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_share").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_export").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_import").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_reset").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // All 15 tokens exist and meet 48dp touch height
        for (token in CustomThemeCodec.EDITABLE_THEME_TOKENS) {
            val _ = composeRule.onNodeWithTag("theme_token_${token.key}")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
        }

        // Switch to Palettes tab
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").assertIsSelected()
        val _ = composeRule.onNodeWithTag("appearance_featured_combos").assertExists()

        // Switch to Layouts tab
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").assertIsSelected()
        val _ = composeRule.onNodeWithTag("appearance_large_type_switch").assertExists()
        val reduceMotionSwitch = composeRule.onNodeWithTag("appearance_reduce_motion_switch")
        val _ = reduceMotionSwitch.assertExists().assertHeightIsAtLeast(48.dp)
        val initialReduceMotion = app.host.reduceMotionEnabled.value
        val _ = reduceMotionSwitch.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(!initialReduceMotion, app.host.reduceMotionEnabled.value)
        app.host.setReduceMotionEnabled(initialReduceMotion)
    }

    @Test
    fun editingTokenTriggersLivePreviewContrastWarningSaveAndReset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.resetCustomTheme()
        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Rename theme (and verify 48-char cap)
        composeRule.onNodeWithTag("theme_studio_name_input").performTextClearance()
        composeRule.onNodeWithTag("theme_studio_name_input").performTextInput("Midnight Phosphor")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_name_counter").assertTextContains("17/48")

        // Open Muted text (ink2) color picker and set it to match surf (#101A1C) -> 1.0:1 low contrast
        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextClearance()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextInput("#101A1C")
        val _ = composeRule.onNodeWithTag("color_picker_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Live preview updated immediately and Low contrast banner lists failing pair
        assertEquals("#101A1C", app.host.customTheme.value?.colors?.get("ink2"))
        val _ = composeRule.onNodeWithTag("theme_studio_contrast_warning")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Muted text on surface: 1.0:1", substring = true)

        // Save to device persists to Prefs
        val _ = composeRule.onNodeWithTag("theme_studio_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertTrue(app.host.prefs.customThemeJson.contains("Midnight Phosphor"))
        assertTrue(app.host.prefs.customThemeJson.contains("#101A1C"))

        // Malformed import fails closed and leaves active saved theme intact
        val badImport = app.host.importCustomThemeJson("""{"version":99,"colors":{}}""")
        assertFalse(badImport.valid)
        assertEquals("Midnight Phosphor", app.host.customTheme.value?.name)

        // Settings backup and reset include custom_theme_v1
        val backupJson = app.host.exportSettingsBackupJson(setOf(SettingsCategory.APPEARANCE_UI))
        assertTrue(backupJson.contains("custom_theme_v1"))
        val parsedBackup = SettingsBackupCodec.decode(backupJson)
        assertTrue(parsedBackup is SettingsBackupParseResult.Success)

        val _ = app.host.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertNull(app.host.customTheme.value)
        assertEquals("", app.host.prefs.customThemeJson)

        val doc = (parsedBackup as SettingsBackupParseResult.Success).document
        val _ = app.host.importSettingsBackup(doc, setOf(SettingsCategory.APPEARANCE_UI))
        assertNotNull(app.host.customTheme.value)
        assertEquals("Midnight Phosphor", app.host.customTheme.value?.name)

        // Reset button opens confirmation dialog before clearing custom theme
        val _ = composeRule.onNodeWithTag("theme_studio_reset")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertNotNull(app.host.customTheme.value)
        val _ = composeRule.onNodeWithTag("theme_studio_reset_confirm")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertNull(app.host.customTheme.value)
        assertEquals("", app.host.prefs.customThemeJson)
    }

    @Test
    fun dirtyDismissPromptsSaveDiscardAndKeepEditingAndDiscardRestoresPersistedTheme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.resetCustomTheme()
        val saved = CustomThemeCodec.themeFromPalette(Palettes.byKey("ink"), name = "Saved Theme", active = true)
        app.host.saveCustomTheme(saved)

        var dismissedCount = 0
        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = { dismissedCount++ })
            }
        }
        composeRule.waitForIdle()

        // Make an unsaved rename edit (updates live preview but not prefs)
        composeRule.onNodeWithTag("theme_studio_name_input").performTextClearance()
        composeRule.onNodeWithTag("theme_studio_name_input").performTextInput("Unsaved Draft")
        composeRule.waitForIdle()
        assertEquals("Unsaved Draft", app.host.customTheme.value?.name)
        assertTrue(app.host.prefs.customThemeJson.contains("Saved Theme"))

        // Tapping close prompts Save / Discard / Keep editing and does NOT dismiss yet
        val _ = composeRule.onNodeWithTag("appearance_sheet_close")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(0, dismissedCount)
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_keep_editing")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_discard")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_save")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Keep editing keeps the sheet open with the unsaved draft intact
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_keep_editing")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(0, dismissedCount)
        assertEquals("Unsaved Draft", app.host.customTheme.value?.name)

        // Close again and choose Discard -> reverts host.customTheme to persisted theme and closes
        val _ = composeRule.onNodeWithTag("appearance_sheet_close")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_discard")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, dismissedCount)
        assertEquals("Saved Theme", app.host.customTheme.value?.name)
        assertEquals(
            CustomThemeCodec.parsePersistedOrNull(app.host.prefs.customThemeJson),
            app.host.customTheme.value,
        )
    }

    @Test
    fun dirtyDismissSavePersistsDraftAndClosesSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.resetCustomTheme()

        var dismissedCount = 0
        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = { dismissedCount++ })
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("theme_studio_name_input").performTextClearance()
        composeRule.onNodeWithTag("theme_studio_name_input").performTextInput("Saved On Close")
        composeRule.waitForIdle()
        assertEquals("", app.host.prefs.customThemeJson)

        val _ = composeRule.onNodeWithTag("appearance_sheet_close")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_unsaved_save")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, dismissedCount)
        assertEquals("Saved On Close", app.host.customTheme.value?.name)
        assertTrue(app.host.prefs.customThemeJson.contains("Saved On Close"))
    }

    @Test
    fun resetConfirmationAndUndoSnackbarRestoreClearedCustomTheme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        val saved = CustomThemeCodec.themeFromPalette(Palettes.byKey("ink"), name = "Keeper Theme", active = true)
        app.host.saveCustomTheme(saved)

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Cancel on ConfirmDestructiveDialog leaves theme intact
        val _ = composeRule.onNodeWithTag("theme_studio_reset")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_reset_cancel")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("Keeper Theme", app.host.customTheme.value?.name)
        assertTrue(app.host.prefs.customThemeJson.contains("Keeper Theme"))

        // Confirm clears theme and shows Undo snackbar
        val _ = composeRule.onNodeWithTag("theme_studio_reset")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_reset_confirm")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertNull(app.host.customTheme.value)
        assertEquals("", app.host.prefs.customThemeJson)

        // Tapping Undo restores both customTheme and prefs.customThemeJson
        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("Keeper Theme", app.host.customTheme.value?.name)
        assertTrue(app.host.prefs.customThemeJson.contains("Keeper Theme"))
    }

    @Test
    fun paletteSwitchAndFeaturedComboShowUndoSnackbarRestoringPaletteAndCustomTheme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        val saved = CustomThemeCodec.themeFromPalette(Palettes.byKey("ink"), name = "Custom Ink", active = true)
        app.host.saveCustomTheme(saved)

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Switch to Palettes tab
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Select a featured combo with a different palette
        val combo = LayoutPacks.FEATURED_COMBOS.first { it.paletteKey != "ink" }
        val _ = composeRule.onNodeWithTag("featured_combo_${combo.id}")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(combo.paletteKey, app.host.palette.value)
        assertNull(app.host.customTheme.value)
        assertEquals("", app.host.prefs.customThemeJson)

        // Undo restores both previous palette key and custom theme JSON
        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals("ink", app.host.palette.value)
        assertEquals("Custom Ink", app.host.customTheme.value?.name)
        assertTrue(app.host.prefs.customThemeJson.contains("Custom Ink"))

        // Also verify direct preset palette switch Undo
        val _ = composeRule.onNodeWithTag("appearance_palettes_list")
            .performScrollToNode(hasTestTag("colour_presets_expand_all_toggle"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("colour_presets_expand_all_toggle")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val otherPalette = Palettes.ALL.first { it.key != "ink" }
        val _ = composeRule.onNodeWithTag("appearance_palettes_list")
            .performScrollToNode(hasTestTag("palette_${otherPalette.key}"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("palette_${otherPalette.key}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(otherPalette.key, app.host.palette.value)
        assertNull(app.host.customTheme.value)

        val _ = composeRule.onNodeWithTag("undo_snackbar_action")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals("ink", app.host.palette.value)
        assertEquals("Custom Ink", app.host.customTheme.value?.name)
        assertTrue(app.host.prefs.customThemeJson.contains("Custom Ink"))
    }

    @Test
    fun colorPickerCancelRevertsToInitialHexAndQuickSwatchesMeet48dpAndSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        val saved = CustomThemeCodec.themeFromPalette(Palettes.byKey("ink"), name = "Picker Test", active = true)
        app.host.saveCustomTheme(saved)
        val initialInk2 = saved.colors.getValue("ink2")

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // All 8 quick-picker swatches have >= 48dp height and non-empty contentDescription with hex
        val expectedSwatches = listOf(
            "22ff88" to "#22FF88",
            "00e477" to "#00E477",
            "ffbd58" to "#FFBD58",
            "6ec1ff" to "#6EC1FF",
            "d278ff" to "#D278FF",
            "ff6b7a" to "#FF6B7A",
            "dfe3e1" to "#DFE3E1",
            "0a0f0e" to "#0A0F0E",
        )
        // Scroll to the bottom row once so all 8 swatches are measured at the same scroll offset
        val _ = composeRule.onNodeWithTag("color_picker_swatch_0a0f0e").performScrollTo()
        composeRule.waitForIdle()
        val rowTops = expectedSwatches.map { (suffix, hex) ->
            val node = composeRule.onNodeWithTag("color_picker_swatch_$suffix")
            val _ = node.assertHeightIsAtLeast(48.dp)
            val cd = node.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")
            assertTrue("Expected non-empty contentDescription containing $hex, got '$cd'", cd.contains(hex))
            node.getUnclippedBoundsInRoot().top.value
        }
        // 2x4 grid: first 4 swatches share row 1, last 4 share row 2 below row 1
        assertEquals(rowTops[0], rowTops[3], 1.5f)
        assertEquals(rowTops[4], rowTops[7], 1.5f)
        assertTrue("Expected second row of swatches below first row", rowTops[4] > rowTops[0] + 40f)

        // Edit hex -> live preview updates -> tap Cancel -> reverts to initialHex
        composeRule.onNodeWithTag("color_picker_hex_input").performTextClearance()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextInput("#101A1C")
        composeRule.waitForIdle()
        assertEquals("#101A1C", app.host.customTheme.value?.colors?.get("ink2"))

        val _ = composeRule.onNodeWithTag("color_picker_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(initialInk2, app.host.customTheme.value?.colors?.get("ink2"))
        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performScrollTo()
            .assertTextContains(initialInk2, substring = true)
    }

    @Test
    fun secondaryFooterButtonsRenderIn2x2GridAt320dpWidthAndLargeType() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1.4f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = true,
                ) {
                    Box(modifier = Modifier.width(320.dp)) {
                        CustomThemeStudioFooter(
                            onSave = {},
                            onShareLink = {},
                            onExportJson = {},
                            onImportJson = {},
                            onReset = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("theme_studio_save")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("theme_studio_more_actions")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val share = composeRule.onNodeWithTag("theme_studio_share").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val export = composeRule.onNodeWithTag("theme_studio_export").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val importBtn = composeRule.onNodeWithTag("theme_studio_import").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val reset = composeRule.onNodeWithTag("theme_studio_reset").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val shareBounds = share.getUnclippedBoundsInRoot()
        val exportBounds = export.getUnclippedBoundsInRoot()
        val importBounds = importBtn.getUnclippedBoundsInRoot()
        val resetBounds = reset.getUnclippedBoundsInRoot()

        // Overflow menu stacks secondary actions vertically in order
        assertTrue("Expected Export below Share", exportBounds.top.value > shareBounds.top.value)
        assertTrue("Expected Import below Export", importBounds.top.value > exportBounds.top.value)
        assertTrue("Expected Reset below Import", resetBounds.top.value > importBounds.top.value)
    }

    @Test
    @Config(qualifiers = "+es")
    fun themeStudioRendersLocalizedChromeTokensContrastAndValidationErrorsInSpanish() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.resetCustomTheme()

        var formattedVersionError = ""
        var formattedMissingTokenError = ""

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
            ) {
                formattedVersionError = ThemeValidationError.UnsupportedVersion("2").formatLocalized()
                formattedMissingTokenError = ThemeValidationError.MissingRequiredToken(
                    tokenKey = "pri",
                    labelRes = FeatureWorldToolsR.string.theme_studio_token_pri,
                ).formatLocalized()
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Tabs and footer render in Spanish
        val _ = composeRule.onNodeWithTag("appearance_tab_customize").assertTextContains("Personalizar")
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").assertTextContains("Paletas")
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").assertTextContains("Diseños")
        val _ = composeRule.onNodeWithTag("theme_studio_save").assertTextContains("Guardar en el dispositivo")
        val _ = composeRule.onNodeWithTag("theme_studio_share").assertTextContains("Compartir enlace")
        val _ = composeRule.onNodeWithTag("theme_studio_export").assertTextContains("Exportar JSON")
        val _ = composeRule.onNodeWithTag("theme_studio_import").assertTextContains("Importar")
        val _ = composeRule.onNodeWithTag("theme_studio_reset").assertTextContains("Restablecer")

        // Token tile label renders in Spanish
        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performScrollTo()
            .assertTextContains("Texto atenuado", substring = true)

        // Trigger low contrast warning and verify Spanish title and contrast pair label
        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextClearance()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextInput("#101A1C")
        val _ = composeRule.onNodeWithTag("color_picker_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("theme_studio_contrast_warning")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Bajo contraste", substring = true)
            .assertTextContains("Texto atenuado sobre superficie:", substring = true)

        // Save status banner renders in Spanish
        val _ = composeRule.onNodeWithTag("theme_studio_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_status_banner")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Guardado en el dispositivo").assertIsDisplayed()

        // Sheet title renders in Spanish
        val _ = composeRule.onNodeWithText("Estudio de temas").assertExists()

        // Typed validation errors format in Spanish
        assertTrue(formattedVersionError.contains("Versión de tema no compatible"))
        assertTrue(formattedMissingTokenError.contains("Falta el token de color obligatorio"))
        assertTrue(formattedMissingTokenError.contains("Primario"))
    }

    @Test
    fun appearanceStudioLauncherCardOmitsCrtBadgeOnNonPipBoyLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.DEFAULT) {
                AppearanceStudioLauncherCard(
                    currentPaletteKey = "ink",
                    crtEffectsEnabled = true,
                    crtPausedByPowerPolicy = false,
                    onOpenStudio = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_appearance_launcher_card").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_appearance_crt_badge").assertDoesNotExist()
        composeRule.onNodeWithText(app.getString(R.string.settings_appearance_badge_crt_on), substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(app.getString(R.string.settings_appearance_badge_crt_off), substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(app.getString(R.string.settings_appearance_crt_on), substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(app.getString(R.string.settings_appearance_crt_off), substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(app.getString(R.string.settings_appearance_badge_crt_paused), substring = true).assertDoesNotExist()
    }

    @Test
    fun appearanceStudioLauncherCardShowsPausedCrtBadgeForPipBoyUnderPowerPolicy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("pipboy_green"), layout = LayoutPacks.PIP_BOY) {
                AppearanceStudioLauncherCard(
                    currentPaletteKey = "pipboy_green",
                    crtEffectsEnabled = false,
                    crtPausedByPowerPolicy = true,
                    onOpenStudio = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pausedLabel = app.getString(R.string.settings_appearance_badge_crt_paused)
        val _ = composeRule.onNodeWithText(pausedLabel).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("· $pausedLabel", substring = true).assertIsDisplayed()
    }

    @Test
    fun appearanceStudioLauncherCardUsesActiveLocalLayoutAndWinampButtonShapeWhenHostLayoutDiffers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        var resolvedButtonShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink"), layout = LayoutPacks.WINAMP) {
                resolvedButtonShape = LocalLinkpointLook.current.buttonShape
                AppearanceStudioLauncherCard(
                    currentPaletteKey = "ink",
                    crtEffectsEnabled = false,
                    onOpenStudio = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(LayoutPacks.DEFAULT.key, app.host.layout.value)
        assertEquals(RectangleShape, resolvedButtonShape)
        val _ = composeRule.onNodeWithTag("settings_appearance_launcher_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_open_appearance_studio").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("${LayoutPacks.WINAMP.name} · ${Palettes.byKey("ink").name}").assertIsDisplayed()
        composeRule.onNodeWithText(LayoutPacks.DEFAULT.name, substring = true).assertDoesNotExist()
    }

    @Test
    fun featuredDesignCombosExposeAllFivePipBoyCombosWith48dpTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("pipboy_green"), layout = LayoutPacks.PIP_BOY) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val expectedPipBoyComboIds = listOf(
            "pipboy_3000",
            "mojave_amber",
            "pipboy_vault_blue",
            "pipboy_monochrome",
            "pipboy_field_manual",
        )
        for (comboId in expectedPipBoyComboIds) {
            val _ = composeRule.onNodeWithTag("featured_combo_$comboId")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun appearanceStudioLauncherCardGatesCrtBadgeToPipBoyAndShowsPausedState() {
        var layoutKey by mutableStateOf(LayoutPacks.DEFAULT.key)
        var paletteKey by mutableStateOf("ink")
        var crtEnabled by mutableStateOf(true)
        var crtPaused by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceStudioLauncherCard(
                    currentPaletteKey = paletteKey,
                    crtEffectsEnabled = crtEnabled,
                    crtPausedByPowerPolicy = crtPaused,
                    onOpenStudio = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Non-Pip-Boy layout must omit CRT badge and subtitle segment even when crtEffectsEnabled is true
        composeRule.onNodeWithTag("settings_appearance_crt_badge").assertDoesNotExist()
        composeRule.onNodeWithText("CRT", substring = true).assertDoesNotExist()

        // Switching to Pip-Boy shows CRT ON badge and subtitle segment
        layoutKey = LayoutPacks.PIP_BOY.key
        paletteKey = "pipboy_green"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_appearance_crt_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("CRT ON").assertIsDisplayed()

        // Power pause shows CRT PAUSED badge
        crtEnabled = false
        crtPaused = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_appearance_crt_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("CRT PAUSED").assertIsDisplayed()

        // Disabled without power pause shows CRT OFF badge
        crtPaused = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_appearance_crt_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("CRT OFF").assertIsDisplayed()
    }

    @Test
    fun terminalFeaturedComboAppliesTerminalLayoutAndInkPaletteAndBracketsPreviewTitle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.POLISHED.key)
        app.host.setPalette("obsidian")

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val terminalCombo = LayoutPacks.FEATURED_COMBOS.first {
            it.layoutKey == LayoutPacks.TERMINAL.key && it.paletteKey == "ink"
        }
        val _ = composeRule.onNodeWithTag("featured_combo_${terminalCombo.id}")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(LayoutPacks.TERMINAL.key, app.host.layout.value)
        assertEquals("ink", app.host.palette.value)
        val _ = composeRule.onNodeWithText("[ TERMINAL · INK TERMINAL ]").assertExists()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("appearance_live_preview_top_rule").assertDoesNotExist()
    }

    @Test
    fun macAquaWireframeUsesRoundedCornersSemanticTrafficLightsAndRendersInLayoutsTab() {
        assertEquals(CornerRadius(9f, 9f), wireframeOuterCornerRadius(NavChrome.MAC_AQUA))
        assertEquals(
            wireframeOuterCornerRadius(NavChrome.M3_EXPRESSIVE),
            wireframeOuterCornerRadius(NavChrome.MAC_AQUA),
        )
        assertEquals(
            wireframeOuterCornerRadius(NavChrome.SKEUOMORPH),
            wireframeOuterCornerRadius(NavChrome.MAC_AQUA),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("aqua_pinstripe")
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        app.host.resetCustomTheme()

        var capturedScheme: ColorScheme? = null
        var capturedLinkpointColors: LinkpointColors? = null

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                capturedScheme = MaterialTheme.colorScheme
                capturedLinkpointColors = LocalLinkpoint.current
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val cs = requireNotNull(capturedScheme)
        val lp = requireNotNull(capturedLinkpointColors)
        assertEquals(
            listOf(cs.error, lp.warn, lp.ok),
            macAquaWireframeTrafficLightColors(cs, lp),
        )

        // Switch to Layouts tab and verify the Mac OS Aqua layout pack tile renders and selects cleanly
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").assertIsSelected()

        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("appearance_layout_packs_recessed_container"))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("layout_pack_mac_aqua")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(LayoutPacks.MAC_AQUA.key, app.host.layout.value)
        val _ = composeRule.onNodeWithTag("layout_pack_mac_aqua").assertIsSelected()
    }

    @Test
    fun brutalistSelectionKeeps1dpBorderWidthWhileNonBrutalistPacksKeep2dp() {
        assertEquals(1.dp, layoutPackTileBorderWidth(LayoutPacks.BRUTALIST, selected = true))
        assertEquals(1.dp, layoutPackTileBorderWidth(LayoutPacks.BRUTALIST, selected = false))
        assertEquals(1.dp, paletteRowSelectedBorderWidth(LayoutPacks.BRUTALIST))

        assertEquals(2.dp, layoutPackTileBorderWidth(LayoutPacks.DEFAULT, selected = true))
        assertEquals(2.dp, paletteRowSelectedBorderWidth(LayoutPacks.DEFAULT))
        val topPivotPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
        assertEquals(0.5.dp, layoutPackTileBorderWidth(topPivotPack, selected = false))
        assertEquals(2.dp, layoutPackTileBorderWidth(topPivotPack, selected = true))

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.setLayout(LayoutPacks.BRUTALIST.key)
        app.host.resetCustomTheme()

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("appearance_layout_packs_recessed_container"))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("layout_pack_brutalist")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsSelected()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_palettes_list")
            .performScrollToNode(hasTestTag("colour_presets_expand_all_toggle"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("colour_presets_expand_all_toggle")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_palettes_list")
            .performScrollToNode(hasTestTag("palette_ink"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("palette_ink").assertIsDisplayed()
    }

    @Test
    fun stargateWireframeUsesSharpOuterCornersAndRendersInLayoutsTab() {
        assertEquals(CornerRadius(0f, 0f), wireframeOuterCornerRadius(NavChrome.STARGATE_COMMAND))
        assertEquals(
            wireframeOuterCornerRadius(NavChrome.CYBERPUNK),
            wireframeOuterCornerRadius(NavChrome.STARGATE_COMMAND),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("stargate_sg1")
        app.host.setLayout(LayoutPacks.STARGATE.key)
        app.host.resetCustomTheme()

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("layout_pack_stargate"))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("layout_pack_stargate")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsSelected()
    }

    @Test
    fun stargateWireframeChevronTrapezoidsMirrorInRtlAndClampTipInsets() {
        assertTrue(computeStargateWireframeChevronTrapezoids(widthPx = 0f, heightPx = 48f, isRtl = false).isEmpty())
        assertTrue(computeStargateWireframeChevronTrapezoids(widthPx = 4f, heightPx = 48f, isRtl = true).isEmpty())
        assertTrue(computeStargateWireframeChevronTrapezoids(widthPx = 72f, heightPx = 2f, isRtl = false).isEmpty())
        assertTrue(computeStargateWireframeChevronTrapezoids(widthPx = 72f, heightPx = 48f, isRtl = false, count = 0).isEmpty())

        val width = 72f
        val height = 48f
        val ltr = computeStargateWireframeChevronTrapezoids(widthPx = width, heightPx = height, isRtl = false)
        val rtl = computeStargateWireframeChevronTrapezoids(widthPx = width, heightPx = height, isRtl = true)

        assertEquals(7, ltr.size)
        assertEquals(7, rtl.size)
        assertEquals(2f, ltr.first().left, 0.01f)
        assertEquals(width - 2f, ltr.last().right, 0.01f)
        assertEquals(width - 2f, rtl.first().right, 0.01f)
        assertEquals(2f, rtl.last().left, 0.01f)

        for (i in ltr.indices) {
            val lSeg = ltr[i]
            val rSeg = rtl[i]
            assertEquals(i, lSeg.logicalIndex)
            assertEquals(i, rSeg.logicalIndex)
            assertEquals(lSeg.width, rSeg.width, 0.01f)
            assertEquals("RTL segment $i must mirror LTR horizontally", width - lSeg.right, rSeg.left, 0.01f)
            assertTrue("Expected positive trapezoid tip inset for segment $i", lSeg.tipInset > 0f)
            assertTrue(
                "Expected trapezoid tip inset (${lSeg.tipInset}) <= 25% of width (${lSeg.width})",
                lSeg.tipInset <= lSeg.width * 0.25f + 0.001f,
            )
            assertTrue(
                "Expected non-inverted trapezoid top edge for segment $i",
                lSeg.left + lSeg.tipInset < lSeg.right - lSeg.tipInset,
            )
            if (i < ltr.lastIndex) {
                assertTrue("Expected LTR segment $i to precede ${i + 1}", lSeg.right <= ltr[i + 1].left + 0.01f)
                assertTrue("Expected RTL segment $i to sit right of ${i + 1}", rSeg.left >= rtl[i + 1].right - 0.01f)
            }
        }
        // Active chevron (index 2) shifts from left half in LTR to right half in RTL.
        assertTrue("Active LTR chevron must sit in left half", ltr[2].left + ltr[2].width * 0.5f < width * 0.5f)
        assertTrue("Active RTL chevron must sit in right half", rtl[2].left + rtl[2].width * 0.5f > width * 0.5f)

        // Narrow positive canvas width still clamps tipInset <= 25% of segment width without inverting paths.
        val narrow = computeStargateWireframeChevronTrapezoids(widthPx = 14f, heightPx = 48f, isRtl = false)
        assertEquals(7, narrow.size)
        for (seg in narrow) {
            assertTrue("Expected positive narrow segment width", seg.width > 0f)
            assertTrue("Expected positive narrow tip inset", seg.tipInset > 0f)
            assertTrue("Expected narrow tip inset <= 25% of width", seg.tipInset <= seg.width * 0.25f + 0.001f)
            assertTrue("Expected non-inverted narrow trapezoid", seg.left + seg.tipInset < seg.right - seg.tipInset)
        }

        // Compose LayoutWireframePreview in both LTR and RTL without errors.
        var direction by mutableStateOf(LayoutDirection.Ltr)
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                LinkpointTheme(
                    palette = Palettes.byKey("stargate_sg1"),
                    layout = LayoutPacks.STARGATE,
                ) {
                    LayoutWireframePreview(
                        chrome = NavChrome.STARGATE_COMMAND,
                        selected = true,
                        modifier = Modifier
                            .size(width = 72.dp, height = 48.dp)
                            .testTag("stargate_wireframe_preview"),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stargate_wireframe_preview").assertIsDisplayed()

        composeRule.runOnIdle { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stargate_wireframe_preview").assertIsDisplayed()
    }

    @Test
    fun materialYouLightModeSingleTokenEditKeepsLightModeAndResolvedBaseTokens() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.setLayout(LayoutPacks.M3_EXPRESSIVE.key)
        app.host.resetCustomTheme()

        var observedScheme: ColorScheme? = null
        var observedExtra: LinkpointColors? = null

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
                customTheme = customTheme,
            ) {
                observedScheme = MaterialTheme.colorScheme
                observedExtra = LocalLinkpoint.current
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Switch to Palettes tab and select Material You in system light mode
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("palette_material_you")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(Palettes.MATERIAL_YOU_KEY, app.host.palette.value)
        assertNull(app.host.customTheme.value)
        val baselineScheme = requireNotNull(observedScheme)
        val baselineExtra = requireNotNull(observedExtra)
        assertTrue("Material You in OS light mode must start light", baselineExtra.isLight)

        val expectedBgHex = CustomThemeCodec.colorToHex(baselineScheme.background)
        val expectedSurfHex = CustomThemeCodec.colorToHex(baselineScheme.surface)
        val expectedSurf2Hex = CustomThemeCodec.colorToHex(baselineScheme.surfaceContainerHigh)
        val expectedInkHex = CustomThemeCodec.colorToHex(baselineScheme.onSurface)
        val expectedInk2Hex = CustomThemeCodec.colorToHex(baselineScheme.onSurfaceVariant)
        val expectedSecHex = CustomThemeCodec.colorToHex(baselineScheme.secondary)
        val expectedSec2Hex = CustomThemeCodec.colorToHex(baselineScheme.tertiary)

        // Switch back to Customize tab and edit a single token (pri)
        val _ = composeRule.onNodeWithTag("appearance_tab_customize")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("theme_token_pri")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextClearance()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextInput("#1E40AF")
        val _ = composeRule.onNodeWithTag("color_picker_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val editedTheme = requireNotNull(app.host.customTheme.value)
        assertTrue("Single-token edit should activate custom theme preview", editedTheme.active)
        assertEquals("#1E40AF", editedTheme.colors["pri"])
        assertEquals(expectedBgHex, editedTheme.colors["bg"])
        assertEquals(expectedSurfHex, editedTheme.colors["surf"])
        assertEquals(expectedSurf2Hex, editedTheme.colors["surf2"])
        assertEquals(expectedInkHex, editedTheme.colors["ink"])
        assertEquals(expectedInk2Hex, editedTheme.colors["ink2"])
        assertEquals(expectedSecHex, editedTheme.colors["sec"])
        assertEquals(expectedSec2Hex, editedTheme.colors["sec2"])
        assertTrue(
            "Editing one token on Material You in OS light mode must remain light",
            requireNotNull(observedExtra).isLight,
        )
    }

    @Test
    fun oledVoidLayoutDisclosesOverridesAndUpdatesContrastWarningsWithoutLosingDraftEdits() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setPalette("aero")
        app.host.setLayout(LayoutPacks.DEFAULT.key)

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Non-void layout hides the void override banner and token override badges
        composeRule.onNodeWithTag("theme_studio_void_override_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("theme_token_bg_void_override", useUnmergedTree = true).assertDoesNotExist()

        // Make an unsaved draft edit (rename theme)
        composeRule.onNodeWithTag("theme_studio_name_input").performTextClearance()
        composeRule.onNodeWithTag("theme_studio_name_input").performTextInput("Aero Void Draft")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_name_counter").assertTextContains("15/48")

        // Switch to LCARS (OLED Void layout)
        val voidLayout = LayoutPacks.ALL.first { it.useVoidBackground }
        app.host.setLayout(voidLayout.key)
        composeRule.waitForIdle()

        // Unsaved draft edit is preserved across layout switch
        val _ = composeRule.onNodeWithTag("theme_studio_name_counter").assertTextContains("15/48")

        // Void override banner appears without false contrast warnings on unmodified palette
        val _ = composeRule.onNodeWithTag("theme_studio_void_override_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(voidLayout.name, substring = true)
        composeRule.onNodeWithTag("theme_studio_contrast_warning").assertDoesNotExist()

        // Editing Primary to a dark color on OLED Void triggers runtime-adjusted contrast warning
        val _ = composeRule.onNodeWithTag("theme_token_pri")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextClearance()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextInput("#101A1C")
        val _ = composeRule.onNodeWithTag("color_picker_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_contrast_warning")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Primary on background", substring = true)
            .assertTextContains(app.getString(R.string.theme_studio_low_contrast_adjusted_note), substring = true)

        // Overridden light-palette tokens show void override indicator; accent tokens do not
        for (overriddenKey in listOf("bg", "surf", "surf2", "ink", "ink2")) {
            val _ = composeRule.onNodeWithTag("theme_token_$overriddenKey")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag(
                "theme_token_${overriddenKey}_void_override",
                useUnmergedTree = true,
            ).assertExists()
            val _ = composeRule.onNodeWithTag(
                "theme_token_${overriddenKey}_void_swatch",
                useUnmergedTree = true,
            ).assertExists()
        }
        composeRule.onNodeWithTag("theme_token_pri_void_override", useUnmergedTree = true).assertDoesNotExist()

        // Switching back to non-void layout hides void banner and badges while preserving draft
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_studio_void_override_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("theme_token_bg_void_override", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("theme_studio_name_counter").assertTextContains("15/48")
    }

    @Test
    fun unmodifiedCanonicalPaletteShowsNoContrastWarningInNormalAndHighContrastModes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        app.host.setPalette("ink")
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        var highContrastOverride by mutableStateOf(false)

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.DEFAULT,
                customTheme = customTheme,
                highContrastOverride = highContrastOverride,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_studio_contrast_warning").assertDoesNotExist()

        highContrastOverride = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("theme_studio_contrast_warning").assertDoesNotExist()

        // Editing ink2 to match surf still triggers warning with runtime-adjusted explanation
        val _ = composeRule.onNodeWithTag("theme_token_ink2")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextClearance()
        composeRule.onNodeWithTag("color_picker_hex_input").performTextInput("#101A1C")
        val _ = composeRule.onNodeWithTag("color_picker_done")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("theme_studio_contrast_warning")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Muted text on surface: 1.0:1", substring = true)
            .assertTextContains(app.getString(R.string.theme_studio_low_contrast_adjusted_note), substring = true)
    }

    @Test
    fun appearanceStudioLauncherCardReflectsHighContrastAndOsReducedMotionWhilePreservingPowerPause() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val resolver = app.contentResolver
        val scaleUri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val previousScale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        var highContrastOverride by mutableStateOf(false)
        var crtEffectsEnabled by mutableStateOf(true)
        var crtPausedByPowerPolicy by mutableStateOf(false)

        try {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy_green"),
                    layout = LayoutPacks.PIP_BOY,
                    highContrastOverride = highContrastOverride,
                ) {
                    AppearanceStudioLauncherCard(
                        currentPaletteKey = "pipboy_green",
                        crtEffectsEnabled = crtEffectsEnabled,
                        crtPausedByPowerPolicy = crtPausedByPowerPolicy,
                        onOpenStudio = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val crtOn = app.getString(R.string.settings_appearance_badge_crt_on)
            val crtOff = app.getString(R.string.settings_appearance_badge_crt_off)
            val crtPaused = app.getString(R.string.settings_appearance_badge_crt_paused)

            val _ = composeRule.onNodeWithText(crtOn).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("· $crtOn", substring = true).assertIsDisplayed()

            // High Contrast pauses enabled CRT and aligns badge and subtitle to CRT PAUSED
            highContrastOverride = true
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtOn).assertDoesNotExist()
            composeRule.onNodeWithText(crtOff).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtPaused).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("· $crtPaused", substring = true).assertIsDisplayed()

            // Disabled CRT under High Contrast without power pause remains CRT OFF
            crtEffectsEnabled = false
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtPaused).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtOff).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("· $crtOff", substring = true).assertIsDisplayed()

            // Power policy pause preserves CRT PAUSED priority over High Contrast even when CRT is disabled
            crtPausedByPowerPolicy = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(crtPaused).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("· $crtPaused", substring = true).assertIsDisplayed()

            // Clearing power policy and High Contrast with CRT enabled restores CRT ON
            crtPausedByPowerPolicy = false
            highContrastOverride = false
            crtEffectsEnabled = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(crtOn).assertIsDisplayed()

            // OS reduced motion (ANIMATOR_DURATION_SCALE == 0f) pauses enabled CRT and aligns badge and subtitle to CRT PAUSED
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtOn).assertDoesNotExist()
            composeRule.onNodeWithText(crtOff).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtPaused).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("· $crtPaused", substring = true).assertIsDisplayed()

            // Disabled CRT under OS reduced motion without power pause remains CRT OFF
            crtEffectsEnabled = false
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtPaused).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtOff).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("· $crtOff", substring = true).assertIsDisplayed()

            // Power policy pause preserves CRT PAUSED priority over OS reduced motion
            crtPausedByPowerPolicy = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(crtPaused).assertIsDisplayed()
            val _ = composeRule.onNodeWithText("· $crtPaused", substring = true).assertIsDisplayed()
        } finally {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, previousScale)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun liveDesignPreviewCardShowsCrtPausedForHighContrastReducedMotionAndPowerPolicy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val resolver = app.contentResolver
        val scaleUri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val previousScale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        var highContrastOverride by mutableStateOf(false)
        var crtEffectsEnabled by mutableStateOf(true)
        var crtPausedByPowerPolicy by mutableStateOf(false)

        try {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            val pipBoyPalette = Palettes.byKey("pipboy_green")
            composeRule.setContent {
                LinkpointTheme(
                    palette = pipBoyPalette,
                    layout = LayoutPacks.PIP_BOY,
                    highContrastOverride = highContrastOverride,
                ) {
                    LiveDesignPreviewCard(
                        activeLayout = LayoutPacks.PIP_BOY,
                        activePalette = pipBoyPalette,
                        crtEffectsEnabled = crtEffectsEnabled,
                        glassEffectsEnabled = false,
                        crtPausedByPowerPolicy = crtPausedByPowerPolicy,
                    )
                }
            }
            composeRule.waitForIdle()

            val crtOn = app.getString(R.string.settings_appearance_badge_crt_on)
            val crtOff = app.getString(R.string.settings_appearance_badge_crt_off)
            val crtPaused = app.getString(R.string.settings_appearance_badge_crt_paused)

            // Enabled CRT with no pauses shows CRT ON
            val _ = composeRule.onNodeWithText(crtOn).assertIsDisplayed()

            // High Contrast pauses enabled CRT -> CRT PAUSED
            highContrastOverride = true
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtOn).assertDoesNotExist()
            composeRule.onNodeWithText(crtOff).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtPaused).assertIsDisplayed()

            // Disabled CRT under High Contrast without power pause -> CRT OFF
            crtEffectsEnabled = false
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtPaused).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtOff).assertIsDisplayed()

            // Clearing High Contrast and re-enabling CRT -> CRT ON
            highContrastOverride = false
            crtEffectsEnabled = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(crtOn).assertIsDisplayed()

            // OS reduced motion pauses enabled CRT -> CRT PAUSED
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtOn).assertDoesNotExist()
            composeRule.onNodeWithText(crtOff).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtPaused).assertIsDisplayed()

            // Disabled CRT under OS reduced motion without power pause -> CRT OFF
            crtEffectsEnabled = false
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtPaused).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtOff).assertIsDisplayed()

            // Restoring normal animator scale with CRT disabled -> CRT OFF
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(crtOff).assertIsDisplayed()

            // Power policy pause -> CRT PAUSED even when CRT is disabled
            crtPausedByPowerPolicy = true
            composeRule.waitForIdle()
            composeRule.onNodeWithText(crtOff).assertDoesNotExist()
            val _ = composeRule.onNodeWithText(crtPaused).assertIsDisplayed()
        } finally {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, previousScale)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun appearanceLayoutPackSectionShowsAccessibilityCrtPausedNoteForHighContrastAndOsReducedMotion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val resolver = app.contentResolver
        val scaleUri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val previousScale = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        var highContrastOverride by mutableStateOf(false)

        try {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
            app.host.setLayout(LayoutPacks.PIP_BOY.key)
            app.host.setPalette("pipboy_green")
            app.host.setCrtEffectsEnabled(true)

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy_green"),
                    layout = LayoutPacks.PIP_BOY,
                    highContrastOverride = highContrastOverride,
                ) {
                    AppearanceBottomSheet(host = app.host, onDismiss = {})
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("appearance_crt_scanlines_switch"))
            composeRule.waitForIdle()

            val accessibilityNote = app.getString(R.string.settings_appearance_crt_accessibility_paused_note)

            // Normal mode with active CRT shows no paused note
            composeRule.onNodeWithTag("appearance_crt_paused_note").assertDoesNotExist()

            // High Contrast suppresses active CRT and displays accessibility pause note
            highContrastOverride = true
            composeRule.waitForIdle()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("appearance_crt_paused_note"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_crt_paused_note")
                .assertIsDisplayed()
                .assertTextContains(accessibilityNote)

            // Turning CRT off hides the accessibility pause note
            app.host.setCrtEffectsEnabled(false)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_crt_paused_note").assertDoesNotExist()

            // Re-enabling CRT and clearing High Contrast hides the note
            app.host.setCrtEffectsEnabled(true)
            highContrastOverride = false
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_crt_paused_note").assertDoesNotExist()

            // OS reduced motion (ANIMATOR_DURATION_SCALE == 0f) suppresses active CRT and displays accessibility pause note
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
            composeRule.waitForIdle()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("appearance_crt_paused_note"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_crt_paused_note")
                .assertIsDisplayed()
                .assertTextContains(accessibilityNote)
        } finally {
            val _ = Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, previousScale)
            resolver.notifyChange(scaleUri, null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun brutalistAppearancePickerAndPreviewUseOpaque1dpFramesWhileNonBrutalistAndEditorialStayUnchanged() {
        val palette = Palettes.byKey("ink")

        // Brutalist in standard and high-contrast modes
        for (highContrast in listOf(false, true)) {
            val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
            val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
            val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra, highContrast = highContrast)

            val pickerColor = resolveLayoutPackPickerContainerColor(LayoutPacks.BRUTALIST, brutalistCs)
            assertEquals(brutalistCs.surfaceContainer, pickerColor)
            assertEquals(1f, pickerColor.alpha, 0.0001f)

            val pickerBorder = requireNotNull(
                resolveLayoutPackPickerContainerBorder(
                    activeLayout = LayoutPacks.BRUTALIST,
                    look = brutalistLook,
                    colorScheme = brutalistCs,
                    containerColor = pickerColor,
                ),
            )
            assertTrue("Expected Brutalist picker border >= 1.dp (highContrast=$highContrast), got ${pickerBorder.width}", pickerBorder.width >= 1.dp)
            assertTrue(
                "Expected Brutalist picker border >= controlBorderWidth (${brutalistLook.controlBorderWidth}), got ${pickerBorder.width}",
                pickerBorder.width >= brutalistLook.controlBorderWidth,
            )

            assertEquals(PreviewCardChrome.BRUTALIST_FRAME, brutalistLook.previewCardChrome)
            val previewColor = previewCardInnerContainerColor(
                useEditorialInkRules = false,
                colorScheme = brutalistCs,
                previewCardChrome = brutalistLook.previewCardChrome,
            )
            assertEquals(brutalistCs.surfaceContainer, previewColor)
            assertEquals(1f, previewColor.alpha, 0.0001f)

            val previewBorder = requireNotNull(
                previewCardInnerBorder(
                    useEditorialInkRules = false,
                    previewLook = brutalistLook,
                    colorScheme = brutalistCs,
                ),
            )
            assertEquals(brutalistLook.controlBorderWidth, previewBorder.width)
            assertTrue("Expected Brutalist preview border >= 1.dp (highContrast=$highContrast), got ${previewBorder.width}", previewBorder.width >= 1.dp)
        }

        // Non-Brutalist default layout keeps recessed 45% alpha picker container and uses controlBorderWidth on preview inner card
        val defaultCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
        val defaultExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra)
        assertEquals(
            defaultCs.surfaceDim.copy(alpha = 0.45f),
            resolveLayoutPackPickerContainerColor(LayoutPacks.DEFAULT, defaultCs),
        )
        assertNull(resolveLayoutPackPickerContainerBorder(LayoutPacks.DEFAULT, defaultLook, defaultCs))
        assertEquals(
            defaultCs.surfaceBright.copy(alpha = 0.85f),
            previewCardInnerContainerColor(
                useEditorialInkRules = false,
                colorScheme = defaultCs,
                previewCardChrome = defaultLook.previewCardChrome,
            ),
        )
        val defaultPreviewBorder = requireNotNull(
            previewCardInnerBorder(
                useEditorialInkRules = false,
                previewLook = defaultLook,
                colorScheme = defaultCs,
            ),
        )
        assertEquals(defaultLook.controlBorderWidth, defaultPreviewBorder.width)

        // Default layout in High Contrast promotes inner preview container to opaque surfaceBright and enforces >= 2.dp border
        val defaultHcCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = true)
        val defaultHcExtra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, highContrast = true)
        val defaultHcLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultHcCs, defaultHcExtra, highContrast = true)
        val defaultHcInnerColor = previewCardInnerContainerColor(
            useEditorialInkRules = false,
            colorScheme = defaultHcCs,
            previewCardChrome = defaultHcLook.previewCardChrome,
            highContrast = true,
        )
        assertEquals(defaultHcCs.surfaceBright, defaultHcInnerColor)
        assertEquals(1f, defaultHcInnerColor.alpha, 0.0001f)
        val defaultHcPreviewBorder = requireNotNull(
            previewCardInnerBorder(
                useEditorialInkRules = false,
                previewLook = defaultHcLook,
                colorScheme = defaultHcCs,
            ),
        )
        assertEquals(defaultHcLook.controlBorderWidth, defaultHcPreviewBorder.width)
        assertTrue(
            "Expected Default High Contrast inner preview border >= 2.dp, got ${defaultHcPreviewBorder.width}",
            defaultHcPreviewBorder.width >= 2.dp,
        )

        // Polished Glass layout routes inner preview card to frosted inset rim (null border) when glass is on in standard contrast,
        // and enforces controlBorderWidth when glass is off or High Contrast is active.
        val polishedCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED)
        val polishedLook = LookResolver.resolve(LayoutPacks.POLISHED, polishedCs, polishedExtra)
        assertEquals(PreviewCardChrome.LIQUID_GLASS, polishedLook.previewCardChrome)
        assertNull(
            previewCardInnerBorder(
                useEditorialInkRules = false,
                previewLook = polishedLook,
                colorScheme = polishedCs,
                glassEnabled = true,
            ),
        )
        val polishedGlassOffBorder = requireNotNull(
            previewCardInnerBorder(
                useEditorialInkRules = false,
                previewLook = polishedLook,
                colorScheme = polishedCs,
                glassEnabled = false,
            ),
        )
        assertEquals(polishedLook.controlBorderWidth, polishedGlassOffBorder.width)

        val polishedHcCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED, highContrast = true)
        val polishedHcExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, highContrast = true)
        val polishedHcLook = LookResolver.resolve(LayoutPacks.POLISHED, polishedHcCs, polishedHcExtra, highContrast = true)
        val polishedHcInnerColor = previewCardInnerContainerColor(
            useEditorialInkRules = false,
            colorScheme = polishedHcCs,
            previewCardChrome = polishedHcLook.previewCardChrome,
            highContrast = true,
        )
        assertEquals(polishedHcCs.surfaceBright, polishedHcInnerColor)
        assertEquals(1f, polishedHcInnerColor.alpha, 0.0001f)
        for (glassEnabled in listOf(true, false)) {
            val polishedHcBorder = requireNotNull(
                previewCardInnerBorder(
                    useEditorialInkRules = false,
                    previewLook = polishedHcLook,
                    colorScheme = polishedHcCs,
                    glassEnabled = glassEnabled,
                ),
            )
            assertEquals(polishedHcLook.controlBorderWidth, polishedHcBorder.width)
            assertTrue(
                "Expected Polished High Contrast inner preview border >= 2.dp (glassEnabled=$glassEnabled), got ${polishedHcBorder.width}",
                polishedHcBorder.width >= 2.dp,
            )
        }

        // Editorial / Swiss hairline frames stay transparent and borderless
        val pressCs = buildLinkpointColorScheme(palette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(palette, LayoutPacks.PRESS)
        val pressLook = LookResolver.resolve(LayoutPacks.PRESS, pressCs, pressExtra)
        assertEquals(
            Color.Transparent,
            previewCardInnerContainerColor(
                useEditorialInkRules = true,
                colorScheme = pressCs,
                previewCardChrome = pressLook.previewCardChrome,
            ),
        )
        assertNull(previewCardInnerBorder(useEditorialInkRules = true, previewLook = pressLook, colorScheme = pressCs))

        val swissCs = buildLinkpointColorScheme(palette, LayoutPacks.SWISS)
        val swissExtra = buildLinkpointExtraColors(palette, LayoutPacks.SWISS)
        val swissLook = LookResolver.resolve(LayoutPacks.SWISS, swissCs, swissExtra)
        assertEquals(
            Color.Transparent,
            previewCardInnerContainerColor(
                useEditorialInkRules = true,
                colorScheme = swissCs,
                previewCardChrome = swissLook.previewCardChrome,
            ),
        )
        assertNull(previewCardInnerBorder(useEditorialInkRules = true, previewLook = swissLook, colorScheme = swissCs))

        // Robolectric UI verification under LayoutPacks.BRUTALIST in standard and high-contrast modes
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.setLayout(LayoutPacks.BRUTALIST.key)
        app.host.resetCustomTheme()
        var highContrastOverride by mutableStateOf(false)

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
                highContrastOverride = highContrastOverride,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Standard mode Brutalist preview frame and picker container
        val _ = composeRule.onNodeWithTag("appearance_live_preview_brutalist_frame").assertIsDisplayed()
        composeRule.onNodeWithTag("appearance_live_preview_editorial_frame").assertDoesNotExist()
        composeRule.onNodeWithTag("appearance_live_preview_swiss_frame").assertDoesNotExist()
        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("appearance_layout_packs_recessed_container"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_layout_packs_recessed_container").assertIsDisplayed()

        // High-contrast mode keeps both Brutalist frames rendered
        highContrastOverride = true
        composeRule.waitForIdle()
        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("appearance_live_preview_brutalist_frame"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_brutalist_frame").assertIsDisplayed()
        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("appearance_layout_packs_recessed_container"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_layout_packs_recessed_container").assertIsDisplayed()

        // Switching away from Brutalist removes the Brutalist preview frame tag while keeping the picker container
        highContrastOverride = false
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_live_preview_brutalist_frame").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("appearance_layout_packs_recessed_container").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun tablet840dpRendersSideBySidePreviewAndPackPanesForPalettesAndLayoutsAndKeepsPreviewVisibleWhileScrolling() {
        assertTwoColumnPalettesAndLayoutsBehavior()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun desktop1280dpRendersSideBySidePreviewAndPackPanesForPalettesAndLayoutsAndKeepsPreviewVisibleWhileScrolling() {
        assertTwoColumnPalettesAndLayoutsBehavior()
    }

    @Test
    fun compactPhoneKeepsSingleColumnStackedLayoutForPalettesAndLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        app.host.resetCustomTheme()

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Palettes tab stays single-column below 840dp
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_palettes_two_column_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_featured_combos").assertExists()

        // Layouts tab stays single-column below 840dp
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_layouts_two_column_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_layouts_list")
            .performScrollToNode(hasTestTag("appearance_layout_packs_recessed_container"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_layout_packs_recessed_container").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun widthTransitionBetweenSingleAndTwoColumnPreservesExpandedPaletteState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        app.host.resetCustomTheme()

        var simulatedWidthDp by mutableStateOf(411.dp)

        composeRule.setContent {
            val baseWindowInfo = LocalWindowInfo.current
            val density = LocalDensity.current
            val widthPx = with(density) { simulatedWidthDp.roundToPx() }
            val heightPx = baseWindowInfo.containerSize.height
            val fakeWindowInfo = object : WindowInfo by baseWindowInfo {
                override val containerSize: IntSize
                    get() = IntSize(widthPx, heightPx)
            }
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalWindowInfo provides fakeWindowInfo) {
                LinkpointTheme(
                    palette = Palettes.byKey(paletteKey),
                    layout = LayoutPacks.byKey(layoutKey),
                ) {
                    AppearanceBottomSheet(host = app.host, onDismiss = {})
                }
            }
        }
        composeRule.waitForIdle()

        // Start in single-column mode on Palettes tab and expand all colour preset groups
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_palettes_two_column_row").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("appearance_palettes_list")
            .performScrollToNode(hasTestTag("colour_presets_expand_all_toggle"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("colour_presets_expand_all_toggle")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_palettes_list")
            .performScrollToNode(hasTestTag("palette_ink"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("palette_ink").assertIsDisplayed()

        // Transition to >= 840dp two-column mode: expanded palette state must survive via MovableTwoPaneLayout
        simulatedWidthDp = 1040.dp
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_palettes_two_column_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("palette_ink").assertExists()

        // Transition back to single-column mode: expanded palette state still preserved
        simulatedWidthDp = 411.dp
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("appearance_palettes_two_column_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("palette_ink").assertExists()
    }

    private fun assertTwoColumnPalettesAndLayoutsBehavior() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setPalette("ink")
        app.host.setLayout(LayoutPacks.DEFAULT.key)
        app.host.resetCustomTheme()

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        // Palettes tab: side-by-side preview pane and scrolling colour pack list
        val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_palettes_two_column_row").assertIsDisplayed()
        val previewPaneBounds = composeRule.onNodeWithTag("appearance_palettes_preview_pane")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val palettesListBounds = composeRule.onNodeWithTag("appearance_palettes_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected palettes preview pane (${previewPaneBounds.left}..${previewPaneBounds.right}) to sit to the left of palettes list (${palettesListBounds.left}..${palettesListBounds.right})",
            previewPaneBounds.right <= palettesListBounds.left,
        )

        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_featured_combos").assertExists()

        // Expand colour packs and scroll the trailing list; LiveDesignPreviewCard stays pinned and visible
        val _ = composeRule.onNodeWithTag("colour_presets_expand_all_toggle")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val lastPalette = Palettes.ALL.last()
        val _ = composeRule.onNodeWithTag("appearance_palettes_list")
            .performScrollToNode(hasTestTag("palette_${lastPalette.key}"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()

        // Layouts tab: side-by-side preview pane and scrolling layout pack list
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("appearance_layouts_two_column_row").assertIsDisplayed()
        val layoutsPreviewBounds = composeRule.onNodeWithTag("appearance_layouts_preview_pane")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val layoutsListBounds = composeRule.onNodeWithTag("appearance_layouts_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected layouts preview pane (${layoutsPreviewBounds.left}..${layoutsPreviewBounds.right}) to sit to the left of layouts list (${layoutsListBounds.left}..${layoutsListBounds.right})",
            layoutsPreviewBounds.right <= layoutsListBounds.left,
        )

        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_large_type_switch").assertExists()

        // Scroll the trailing layout pack list; LiveDesignPreviewCard stays pinned and visible
        val _ = composeRule.onNodeWithTag("appearance_layouts_list")
            .performScrollToNode(hasTestTag("appearance_layout_packs_recessed_container"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
    }

    @Test
    fun inAppReduceMotionShowsCrtPausedInWiredSettingsAndAppearanceStudioWhileKeepingSwitchChecked() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prevLayout = app.host.layout.value
        val prevPalette = app.host.palette.value
        val prevCrt = app.host.crtEffectsEnabled.value
        val prevReduceMotion = app.host.reduceMotionEnabled.value
        try {
            app.host.setLayout(LayoutPacks.PIP_BOY.key)
            app.host.setPalette("pipboy_green")
            app.host.setCrtEffectsEnabled(true)
            app.host.setReduceMotionEnabled(true)

            composeRule.setContent {
                val reduceMotion by app.host.reduceMotionEnabled.collectAsStateWithLifecycle()
                val crtPref by app.host.crtEffectsEnabled.collectAsStateWithLifecycle()
                val uiEffects by app.host.uiEffectsState.collectAsStateWithLifecycle()
                CompositionLocalProvider(
                    LocalReduceMotionPreference provides reduceMotion,
                ) {
                    LinkpointTheme(
                        palette = Palettes.byKey("pipboy_green"),
                        layout = LayoutPacks.PIP_BOY,
                        crtEffectsEnabled = crtPref,
                        uiEffectsState = uiEffects,
                    ) {
                        SettingsScreen(host = app.host)
                    }
                }
            }
            composeRule.waitForIdle()

            val crtPaused = app.getString(R.string.settings_appearance_badge_crt_paused)
            val crtOff = app.getString(R.string.settings_appearance_badge_crt_off)
            val crtOn = app.getString(R.string.settings_appearance_badge_crt_on)

            val _ = composeRule.onNodeWithTag("settings_appearance_crt_badge")
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithText(crtPaused).assertIsDisplayed()
            composeRule.onNodeWithText(crtOn).assertDoesNotExist()
            composeRule.onNodeWithText(crtOff).assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("settings_open_appearance_studio")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()

            // Palettes tab preview card must show CRT PAUSED, not CRT OFF
            val _ = composeRule.onNodeWithTag("appearance_tab_palettes")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNode(
                hasAnyAncestor(hasTestTag("appearance_live_preview_card")) and hasText(crtPaused),
            ).assertIsDisplayed()
            composeRule.onNodeWithText(crtOn).assertDoesNotExist()
            composeRule.onNodeWithText(crtOff).assertDoesNotExist()

            // Layouts tab preview card shows CRT PAUSED while the CRT Scanlines switch stays checked
            val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNode(
                hasAnyAncestor(hasTestTag("appearance_live_preview_card")) and hasText(crtPaused),
            ).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("appearance_crt_paused_note").assertExists()
            assertTrue(
                "Persisted host.crtEffectsEnabled preference must remain true under in-app Reduce Motion",
                app.host.crtEffectsEnabled.value,
            )
            assertEquals(
                ToggleableState.On,
                composeRule.onNodeWithTag("appearance_crt_scanlines_switch")
                    .fetchSemanticsNode()
                    .config[SemanticsProperties.ToggleableState],
            )
        } finally {
            app.host.setReduceMotionEnabled(prevReduceMotion)
            app.host.setCrtEffectsEnabled(prevCrt)
            app.host.setLayout(prevLayout)
            app.host.setPalette(prevPalette)
        }
    }
}
