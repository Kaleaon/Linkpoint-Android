package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.QuickPrefsLayoutSettings
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.data.quickPrefsLayoutSettings
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.resetQuickPrefsLayoutSettings
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolvePanelHeaderContainerContrastColor
import app.linkpoint.viewer.ui.components.resolveThemedContainerOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.resolveThemedContainerPrimaryButtonColors
import app.linkpoint.viewer.updateQuickPrefsLayoutSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * Behavioral Compose Robolectric tests for Quick-Prefs inline Edit Mode, pinned catalog controls,
 * section reordering/visibility, two-tap reset confirmation, and fail-closed security invariants.
 */
@RunWith(RobolectricTestRunner::class)
class QuickPrefsEditModeComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun catalogIsFailClosedAndCoversAllSettingsCategories() {
        val entries = QuickPrefsCatalog.entries
        assertTrue("Catalog must not be empty", entries.isNotEmpty())

        for (entry in entries) {
            assertFalse(
                "Catalog must never expose excluded key '${entry.prefKey}'",
                PrefsKeyRegistry.isExcludedKey(entry.prefKey),
            )
            for (exact in PrefsKeyRegistry.EXCLUDED_EXACT_KEYS) {
                assertTrue(
                    "Catalog must not contain EXCLUDED_EXACT_KEYS entry '$exact'",
                    entry.prefKey != exact,
                )
            }
            for (prefix in PrefsKeyRegistry.EXCLUDED_PREFIXES) {
                assertFalse(
                    "Catalog must not contain EXCLUDED_PREFIXES key '${entry.prefKey}' ($prefix)",
                    entry.prefKey.startsWith(prefix),
                )
            }
            assertNotNull(
                "Every catalog entry '${entry.prefKey}' must resolve in PrefsKeyRegistry",
                PrefsKeyRegistry.resolve(entry.prefKey),
            )
        }

        val coveredCategories = entries.map { it.category }.toSet()
        for (category in SettingsCategory.entries) {
            assertTrue(
                "Catalog should provide at least one control for ${category.wireKey}",
                category in coveredCategories,
            )
        }
    }

    @Test
    fun sliderFormattersUseSuppliedLocale() {
        val meshLod = QuickPrefsCatalog.findByPrefKey("mesh_lod_factor")?.control
            as? QuickPrefsControlSpec.Slider
        assertNotNull("mesh_lod_factor slider must exist", meshLod)
        assertEquals("1.50x", meshLod!!.valueFormatter(1.5f, Locale.US))
        assertEquals("1,50x", meshLod.valueFormatter(1.5f, Locale.GERMANY))
        assertEquals("0.5–4.0x", meshLod.rangeFormatter(0.5f, 4.0f, Locale.US))
        assertEquals("0,5–4,0x", meshLod.rangeFormatter(0.5f, 4.0f, Locale.GERMANY))

        val maxDrawn = QuickPrefsCatalog.findByPrefKey("max_drawn_objects")?.control
            as? QuickPrefsControlSpec.Slider
        assertNotNull("max_drawn_objects slider must exist", maxDrawn)
        assertEquals("2,000", maxDrawn!!.valueFormatter(2_000f, Locale.US))
        assertEquals("2.000", maxDrawn.valueFormatter(2_000f, Locale.GERMANY))
    }

    @Test
    fun editModeEntersInlineMeetsTouchTargetsAndPersistsPinnedControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetQuickPrefsLayoutSettings()
        host.setShowHoverText(true)

        var closeCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = { closeCount += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        val editToggle = composeRule.onNodeWithTag("quick_prefs_edit_mode_toggle")
        val _ = editToggle.assertIsDisplayed()
        val _ = editToggle.assertHeightIsAtLeast(48.dp)
        val _ = editToggle.performClick()
        composeRule.waitForIdle()

        assertEquals("Entering Edit Mode must not close QuickPrefsDrawer", 0, closeCount)
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_mode_content").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_reset_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_done_button").assertHeightIsAtLeast(48.dp)

        // Open Add Setting picker sheet, filter by category, and search for hover text.
        val addButton = composeRule.onNodeWithTag("quick_prefs_add_setting_button")
        val _ = addButton.assertHeightIsAtLeast(48.dp)
        val _ = addButton.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_add_setting_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_prefs_catalog_search").performTextInput("Hover Text")
        composeRule.waitForIdle()

        val pinHover = composeRule.onNodeWithTag("quick_prefs_catalog_pin_show_hover_text")
        val _ = pinHover.assertIsDisplayed()
        val _ = pinHover.assertHeightIsAtLeast(48.dp)
        val _ = pinHover.performClick()
        composeRule.waitForIdle()

        // Verify persisted in host + prefs.
        assertEquals(
            listOf("show_hover_text"),
            host.quickPrefsLayoutSettings.value.pinnedControls.map { it.prefKey },
        )
        assertEquals(
            listOf("show_hover_text"),
            host.prefs.quickPrefsLayoutSettings.pinnedControls.map { it.prefKey },
        )

        // Filter by Graphics category and pin Draw Distance.
        val _ = composeRule.onNodeWithTag("quick_prefs_catalog_search_clear").performClick()
        val _ = composeRule
            .onNodeWithTag("quick_prefs_catalog_filter_${SettingsCategory.GRAPHICS_PHOTOTOOLS.wireKey}")
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("quick_prefs_catalog_pin_draw_distance_meters").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf("show_hover_text", "draw_distance_meters"),
            host.quickPrefsLayoutSettings.value.pinnedControls.map { it.prefKey },
        )
    }

    @Test
    fun pinnedSectionRendersAtTopAndTogglesLiveHostState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setShowHoverText(true)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings.DEFAULT.copy(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(
                        id = "pin_hover",
                        prefKey = "show_hover_text",
                        customLabel = "Custom Hover",
                    ),
                ),
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val pinnedTop = composeRule.onNodeWithTag("quick_prefs_pinned_section").getUnclippedBoundsInRoot().top
        val routinesTop = composeRule.onNodeWithTag("quick_routines_section").getUnclippedBoundsInRoot().top
        assertTrue("Pinned section must appear above built-in sections", pinnedTop < routinesTop)

        val _ = composeRule.onNodeWithText("Custom Hover").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_prefs_pinned_show_hover_text").performClick()
        composeRule.waitForIdle()

        assertFalse("Toggling pinned Hover Text must update ViewerHost live", host.showHoverText.value)
    }

    @Test
    fun editModeReordersRenamesHidesSectionsAndResetsWithConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings.DEFAULT.copy(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "p1", prefKey = "show_hover_text"),
                    QuickPrefsPinnedControl(id = "p2", prefKey = "draw_distance_meters"),
                ),
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Enter Edit Mode.
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_mode_toggle").performClick()
        composeRule.waitForIdle()

        // Move second pinned item up.
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_pinned_up_draw_distance_meters").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf("draw_distance_meters", "show_hover_text"),
            host.quickPrefsLayoutSettings.value.pinnedControls.map { it.prefKey },
        )

        // Rename draw_distance_meters.
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_pinned_rename_draw_distance_meters").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("quick_prefs_rename_input").performTextClearance()
        val _ = composeRule.onNodeWithTag("quick_prefs_rename_input").performTextInput("Club Draw")
        val _ = composeRule.onNodeWithTag("quick_prefs_rename_save").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Club Draw",
            host.quickPrefsLayoutSettings.value.pinnedControls.first().customLabel,
        )

        // Hide Privacy section and move Quick Routines down.
        val _ = composeRule
            .onNodeWithTag("quick_prefs_edit_section_visibility_${QuickPrefsLayoutSettings.SECTION_PRIVACY}")
            .performScrollTo()
            .performClick()
        val _ = composeRule
            .onNodeWithTag("quick_prefs_edit_section_down_${QuickPrefsLayoutSettings.SECTION_QUICK_ROUTINES}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(
            host.quickPrefsLayoutSettings.value.isSectionHidden(QuickPrefsLayoutSettings.SECTION_PRIVACY),
        )
        assertEquals(
            QuickPrefsLayoutSettings.SECTION_QUICK_ROUTINES,
            host.quickPrefsLayoutSettings.value.sectionOrder[1],
        )

        // Two-tap Reset: first tap opens confirmation dialog without resetting yet.
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_reset_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, host.quickPrefsLayoutSettings.value.pinnedControls.size)

        // Confirm reset.
        val _ = composeRule.onNodeWithTag("quick_prefs_reset_confirm").performClick()
        composeRule.waitForIdle()

        assertEquals(QuickPrefsLayoutSettings.DEFAULT, host.quickPrefsLayoutSettings.value)
        assertEquals(QuickPrefsLayoutSettings.DEFAULT, host.prefs.quickPrefsLayoutSettings)
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_pinned_count").assertTextContains("0")
    }

    @Test
    fun privacyShieldDisablesPinnedHoverTextControl() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setShowHoverText(true)
        host.setPrivacyShieldManualEnabled(true)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings.DEFAULT.copy(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_hover", prefKey = "show_hover_text"),
                ),
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("quick_prefs_pinned_show_hover_text")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        // Restore clean state.
        host.setPrivacyShieldManualEnabled(false)
        host.resetQuickPrefsLayoutSettings()
    }

    @Test
    fun lcarsLayoutPackRendersAddSettingSheetWithChromeHeaderAndControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rawTitle = app.getString(R.string.world_quick_prefs_catalog_title)
        val expectedTitle = SettingsThemeStyle.formatTitle(rawTitle, LayoutPacks.LCARS)
        val closeCd = app.getString(R.string.shell_chrome_close_named_cd, rawTitle)
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                QuickPrefsAddSettingSheet(
                    pinnedPrefKeys = emptySet(),
                    onPinSetting = {},
                    onUnpinSetting = {},
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_add_setting_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_prefs_catalog_search").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_prefs_catalog_filter_all")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithContentDescription(closeCd)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Expected chrome header close button to invoke onDismiss", dismissed)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun addSettingSheetUsesSingleRowCategoryChipStripOn320dpPortrait() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsAddSettingSheet(
                    pinnedPrefKeys = emptySet(),
                    onPinSetting = {},
                    onUnpinSetting = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val rowBounds = composeRule.onNodeWithTag("quick_prefs_catalog_filter_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val allBounds = composeRule.onNodeWithTag("quick_prefs_catalog_filter_all")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val firstCategoryTag = "quick_prefs_catalog_filter_${SettingsCategory.entries.first().wireKey}"
        val firstCategoryBounds = composeRule.onNodeWithTag(firstCategoryTag)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected single-row horizontal chip strip height < 80.dp, got ${rowBounds.height}",
            rowBounds.height < 80.dp,
        )
        assertTrue(
            "Expected All ($allBounds) and first category ($firstCategoryBounds) chips to share one row",
            firstCategoryBounds.top < allBounds.bottom && allBounds.top < firstCategoryBounds.bottom,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun addSettingSheetUnpinsChromeAndKeepsCatalogReachableInLandscapeImeAt2xFontScale() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    QuickPrefsAddSettingSheet(
                        pinnedPrefKeys = emptySet(),
                        onPinSetting = {},
                        onUnpinSetting = {},
                        onDismiss = {},
                        modifier = Modifier.heightIn(max = 260.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_add_setting_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_prefs_catalog_search").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("quick_prefs_catalog_filter_row").performScrollTo().assertIsDisplayed()
        val firstEntry = QuickPrefsCatalog.entries.first()
        val firstRowBounds = composeRule.onNodeWithTag("quick_prefs_catalog_row_${firstEntry.prefKey}")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected first catalog row to have positive height in compact landscape unified scroll, got $firstRowBounds",
            firstRowBounds.height > 0.dp,
        )
    }

    @Test
    fun lcarsSweepHeaderEditModeButtonsMeetTouchTargetsAndContrastInNormalMode() {
        verifyLcarsSweepHeaderEditModeButtons(highContrast = false)
    }

    @Test
    fun lcarsSweepHeaderEditModeButtonsMeetTouchTargetsAndContrastInHighContrastMode() {
        verifyLcarsSweepHeaderEditModeButtons(highContrast = true)
    }

    private fun verifyLcarsSweepHeaderEditModeButtons(highContrast: Boolean) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetQuickPrefsLayoutSettings()

        var observedHeaderContrastCheckPassed = false
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val style = panelChromeStyle(
                    pack = LayoutPacks.LCARS,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    extra = lp,
                    resolvedLook = look,
                )
                val headerContrast = resolvePanelHeaderContainerContrastColor(style)
                val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = highContrast)
                val outlinedBorder = headerContrast?.let {
                    resolveThemedContainerOutlinedButtonBorder(
                        borderColor = it,
                        enabled = true,
                        isRetroBevel = false,
                        look = look,
                        stateTokens = stateTokens,
                    )
                }
                val adaptedPrimary = headerContrast?.let {
                    resolveThemedContainerPrimaryButtonColors(
                        containerContrastColor = it,
                        containerBackgroundColor = style.headerBackground,
                        look = look,
                        colorScheme = cs,
                        stateTokens = stateTokens,
                    )
                }
                if (headerContrast != null && outlinedBorder != null && adaptedPrimary != null) {
                    val expectedChrome = if (highContrast) 4.5 else 3.0
                    val expectedText = if (highContrast) 7.0 else 4.5
                    val outlinedBorderColor = (outlinedBorder.brush as SolidColor).value
                    observedHeaderContrastCheckPassed =
                        ColorContrast.contrastRatio(outlinedBorderColor, style.headerBackground) >= expectedChrome &&
                        ColorContrast.contrastRatio(headerContrast, style.headerBackground) >= expectedText &&
                        ColorContrast.contrastRatio(adaptedPrimary.first, style.headerBackground) >= expectedChrome &&
                        ColorContrast.contrastRatio(adaptedPrimary.second, adaptedPrimary.first) >= expectedText
                }

                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "LCARS HeadStyle.SWEEP header actions must meet chrome & text contrast floors (highContrast=$highContrast)",
            observedHeaderContrastCheckPassed,
        )

        val _ = composeRule.onNodeWithTag("quick_prefs_edit_mode_toggle").performClick()
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("quick_prefs_edit_reset_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule
            .onNodeWithTag("quick_prefs_edit_done_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Tapping Done exits Edit Mode cleanly.
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_done_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("quick_prefs_edit_mode_toggle").assertIsDisplayed()
    }
}
