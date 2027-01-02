package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.os.PowerManager
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import app.linkpoint.core.DeviceHardwareProfile
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.QuickPrefsLayoutSettings
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.quickPrefsLayoutSettings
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
import app.linkpoint.viewer.world.AndroidGameMode
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

/**
 * Behavioral Compose Robolectric tests for Quick-Prefs inline Edit Mode, pinned catalog controls,
 * section reordering/visibility, two-tap reset confirmation, and fail-closed security invariants.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickPrefsEditModeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        composeRule.onNodeWithTag("quick_prefs_catalog_search").performTextInput("Hover Text")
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
        val _ = composeRule.onNodeWithTag("quick_prefs_catalog_pin_draw_distance_meters")
            .performScrollTo()
            .performClick()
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
        composeRule.onNodeWithTag("quick_prefs_rename_input").performTextClearance()
        composeRule.onNodeWithTag("quick_prefs_rename_input").performTextInput("Club Draw")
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

    @Test
    fun editPinnedDialogFormatsAndParsesFractionalBoundsForActiveLocale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val meshEntry = requireNotNull(QuickPrefsCatalog.findByPrefKey("mesh_lod_factor"))
        val pinned = QuickPrefsPinnedControl(
            id = "pin_mesh_lod",
            prefKey = "mesh_lod_factor",
            customMin = 0.5f,
            customMax = 3.5f,
            customStep = 0.25f,
        )
        var activeConfig by mutableStateOf(
            Configuration(app.resources.configuration).apply { setLocale(Locale.GERMANY) },
        )
        var saveCount = 0
        var savedMin: Float? = null
        var savedMax: Float? = null
        var savedStep: Float? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    QuickPrefsEditPinnedDialog(
                        pinned = pinned,
                        entry = meshEntry,
                        onDismiss = {},
                        onSave = { _, min, max, step ->
                            saveCount += 1
                            savedMin = min
                            savedMax = max
                            savedStep = step
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // German locale formats initial custom bounds and default labels with commas.
        val _ = composeRule.onNodeWithTag("quick_prefs_bounds_min_input").assertTextContains("0,5", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_bounds_max_input").assertTextContains("3,5", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_bounds_step_input").assertTextContains("0,25", substring = true)

        // Comma-decimal edits persist as floats instead of silently reverting to null/defaults.
        composeRule.onNodeWithTag("quick_prefs_bounds_min_input").performTextClearance()
        composeRule.onNodeWithTag("quick_prefs_bounds_min_input").performTextInput("0,75")
        composeRule.onNodeWithTag("quick_prefs_bounds_max_input").performTextClearance()
        composeRule.onNodeWithTag("quick_prefs_bounds_max_input").performTextInput("3,25")
        composeRule.onNodeWithTag("quick_prefs_bounds_step_input").performTextClearance()
        composeRule.onNodeWithTag("quick_prefs_bounds_step_input").performTextInput("0,5")
        val _ = composeRule.onNodeWithTag("quick_prefs_rename_save").performClick()
        composeRule.waitForIdle()

        assertEquals(1, saveCount)
        assertEquals(0.75f, savedMin)
        assertEquals(3.25f, savedMax)
        assertEquals(0.5f, savedStep)

        // Clearing a bound field preserves null reset semantics.
        composeRule.onNodeWithTag("quick_prefs_bounds_step_input").performTextClearance()
        val _ = composeRule.onNodeWithTag("quick_prefs_rename_save").performClick()
        composeRule.waitForIdle()

        assertEquals(2, saveCount)
        assertNull("Clearing step field must save null to fall back to catalog defaults", savedStep)

        // Switching to US English formats bounds with periods and parses period decimals.
        activeConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.US) }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_prefs_bounds_min_input").assertTextContains("0.5", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_bounds_max_input").assertTextContains("3.5", substring = true)
        val _ = composeRule.onNodeWithTag("quick_prefs_bounds_step_input").assertTextContains("0.25", substring = true)

        composeRule.onNodeWithTag("quick_prefs_bounds_min_input").performTextClearance()
        composeRule.onNodeWithTag("quick_prefs_bounds_min_input").performTextInput("0.75")
        composeRule.onNodeWithTag("quick_prefs_bounds_max_input").performTextClearance()
        composeRule.onNodeWithTag("quick_prefs_bounds_max_input").performTextInput("3.75")
        composeRule.onNodeWithTag("quick_prefs_bounds_step_input").performTextClearance()
        composeRule.onNodeWithTag("quick_prefs_bounds_step_input").performTextInput("0.5")
        val _ = composeRule.onNodeWithTag("quick_prefs_rename_save").performClick()
        composeRule.waitForIdle()

        assertEquals(3, saveCount)
        assertEquals(0.75f, savedMin)
        assertEquals(3.75f, savedMax)
        assertEquals(0.5f, savedStep)
    }

    @Test
    fun sliderBoundsMatchRenderSettingBoundsAndPreserveHighUltraAndUltraValues() {
        val drawSpec = QuickPrefsCatalog.findByPrefKey("draw_distance_meters")?.control
            as? QuickPrefsControlSpec.Slider
        val maxObjectsSpec = QuickPrefsCatalog.findByPrefKey("max_drawn_objects")?.control
            as? QuickPrefsControlSpec.Slider
        val lodSpec = QuickPrefsCatalog.findByPrefKey("mesh_lod_factor")?.control
            as? QuickPrefsControlSpec.Slider
        val physicsSpec = QuickPrefsCatalog.findByPrefKey("avatar_physics_detail")?.control
            as? QuickPrefsControlSpec.Slider
        assertNotNull(drawSpec)
        assertNotNull(maxObjectsSpec)
        assertNotNull(lodSpec)
        assertNotNull(physicsSpec)

        assertEquals(RenderSettingBounds.MIN_DRAW_DISTANCE_METERS, drawSpec!!.defaultMin, 0f)
        assertEquals(RenderSettingBounds.MAX_DRAW_DISTANCE_METERS, drawSpec.defaultMax, 0f)
        assertEquals(RenderSettingBounds.MIN_DRAWN_OBJECTS.toFloat(), maxObjectsSpec!!.defaultMin, 0f)
        assertEquals(RenderSettingBounds.MAX_DRAWN_OBJECTS.toFloat(), maxObjectsSpec.defaultMax, 0f)
        assertEquals(RenderSettingBounds.MIN_LOD_FACTOR, lodSpec!!.defaultMin, 0f)
        assertEquals(RenderSettingBounds.MAX_LOD_FACTOR, lodSpec.defaultMax, 0f)
        assertEquals(RenderSettingBounds.MIN_AVATAR_PHYSICS_DETAIL, physicsSpec!!.defaultMin, 0f)
        assertEquals(RenderSettingBounds.MAX_AVATAR_PHYSICS_DETAIL, physicsSpec.defaultMax, 0f)

        // Legacy customMin below 300 for max_drawn_objects normalizes cleanly to 300.
        val legacyPinned = QuickPrefsPinnedControl(
            id = "legacy_objects",
            prefKey = "max_drawn_objects",
            customMin = 100f,
            customMax = 2500f,
        )
        val normalizedBounds = legacyPinned.resolveSliderBounds(
            defaultMin = maxObjectsSpec.defaultMin,
            defaultMax = maxObjectsSpec.defaultMax,
            defaultStep = maxObjectsSpec.defaultStep,
        )
        assertEquals(RenderSettingBounds.MIN_DRAWN_OBJECTS.toFloat(), normalizedBounds.min, 0f)
        assertEquals(RenderSettingBounds.MAX_DRAWN_OBJECTS.toFloat(), normalizedBounds.max, 0f)

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        try {
            host.setDrawDistanceMeters(GraphicsPreset.HIGH_ULTRA.drawDistanceMeters)
            host.setMaxDrawnObjects(GraphicsPreset.HIGH_ULTRA.maxDrawnObjects)
            host.updateQuickPrefsLayoutSettings {
                QuickPrefsLayoutSettings.DEFAULT.copy(
                    pinnedControls = listOf(
                        QuickPrefsPinnedControl(id = "pin_draw", prefKey = "draw_distance_meters"),
                        QuickPrefsPinnedControl(id = "pin_objects", prefKey = "max_drawn_objects"),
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

            val drawRange = RenderSettingBounds.MIN_DRAW_DISTANCE_METERS..RenderSettingBounds.MAX_DRAW_DISTANCE_METERS
            val objectsRange = RenderSettingBounds.MIN_DRAWN_OBJECTS.toFloat()..RenderSettingBounds.MAX_DRAWN_OBJECTS.toFloat()

            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_draw_distance_meters")
                .performScrollTo()
                .assertRangeInfoEquals(ProgressBarRangeInfo(GraphicsPreset.HIGH_ULTRA.drawDistanceMeters, drawRange))
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_drawn_objects")
                .performScrollTo()
                .assertRangeInfoEquals(ProgressBarRangeInfo(GraphicsPreset.HIGH_ULTRA.maxDrawnObjects.toFloat(), objectsRange))
            val _ = composeRule.onNodeWithTag("quick_prefs_draw_distance")
                .performScrollTo()
                .assertRangeInfoEquals(ProgressBarRangeInfo(GraphicsPreset.HIGH_ULTRA.drawDistanceMeters, drawRange))

            composeRule.runOnUiThread {
                host.setDrawDistanceMeters(GraphicsPreset.ULTRA.drawDistanceMeters)
                host.setMaxDrawnObjects(GraphicsPreset.ULTRA.maxDrawnObjects)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_draw_distance_meters")
                .performScrollTo()
                .assertRangeInfoEquals(ProgressBarRangeInfo(GraphicsPreset.ULTRA.drawDistanceMeters, drawRange))
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_max_drawn_objects")
                .performScrollTo()
                .assertRangeInfoEquals(ProgressBarRangeInfo(GraphicsPreset.ULTRA.maxDrawnObjects.toFloat(), objectsRange))
            val _ = composeRule.onNodeWithTag("quick_prefs_draw_distance")
                .performScrollTo()
                .assertRangeInfoEquals(ProgressBarRangeInfo(GraphicsPreset.ULTRA.drawDistanceMeters, drawRange))
        } finally {
            host.setDrawDistanceMeters(RenderSettingBounds.DEFAULT_DRAW_DISTANCE_METERS)
            host.setMaxDrawnObjects(RenderSettingBounds.DEFAULT_DRAWN_OBJECTS)
            host.resetQuickPrefsLayoutSettings()
        }
    }

    @Test
    fun quickPrefsGatesRenderingTogglesUnderBatterySaverAndBackendLimitsWithoutMutatingPrefs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialBackend = host.renderBackendStatus.value
        try {
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                activeFilamentApi = FilamentBackendApi.VULKAN,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                vulkanCapability = VulkanCapabilityInfo(
                    supported = true,
                    major = 1,
                    minor = 2,
                    patch = 0,
                    hardwareLevel = 1,
                    sdkInt = 33,
                ),
            )
            host.setBatterySaverEnabled(false)
            host.setGlowOn(true)
            host.setDynamicResolutionEnabled(false)
            host.setPbrMaterialsEnabled(true)
            host.setDynamicSkyIbl(true)
            host.setSsrEnabled(true)
            host.setAdaptiveExposure(true)
            host.updateQuickPrefsLayoutSettings {
                QuickPrefsLayoutSettings.DEFAULT.copy(
                    pinnedControls = listOf(
                        QuickPrefsPinnedControl(id = "pin_glow", prefKey = "glow_on"),
                        QuickPrefsPinnedControl(id = "pin_dyn_res", prefKey = "dynamic_resolution_enabled"),
                        QuickPrefsPinnedControl(id = "pin_pbr", prefKey = "pbr_materials_enabled"),
                        QuickPrefsPinnedControl(id = "pin_sky_ibl", prefKey = "dynamic_sky_ibl"),
                        QuickPrefsPinnedControl(id = "pin_ssr", prefKey = "ssr_enabled"),
                        QuickPrefsPinnedControl(id = "pin_ae", prefKey = "adaptive_exposure"),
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

            // Expand built-in Graphics & Performance accordion to inspect quick_prefs_glow.
            val _ = composeRule.onNodeWithTag("quick_prefs_accordion_graphics_advanced")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            // Under Battery Saver: glow, SSR, and adaptive exposure lock off; dynamic resolution locks on.
            composeRule.runOnUiThread {
                host.setBatterySaverEnabled(true)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_glow")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("Battery Saver", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_glow_on")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("Battery Saver", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_dynamic_resolution_enabled")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOn()
                .assertTextContains("Battery Saver", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_ssr_enabled")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("Battery Saver", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_adaptive_exposure")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("Battery Saver", substring = true)

            // Stored user preferences must remain intact.
            assertTrue(host.glowOn.value)
            assertFalse(host.dynamicResolutionEnabled.value)
            assertTrue(host.ssrEnabled.value)
            assertTrue(host.adaptiveExposure.value)

            // Turn off Battery Saver and simulate Vulkan < 1.2 -> PBR locks off with badge.
            composeRule.runOnUiThread {
                host.setBatterySaverEnabled(false)
                host.renderBackendStatus.value = host.renderBackendStatus.value.copy(
                    activeFilamentApi = FilamentBackendApi.VULKAN,
                    vulkanCapability = VulkanCapabilityInfo(
                        supported = true,
                        major = 1,
                        minor = 1,
                        patch = 2,
                        hardwareLevel = 1,
                        sdkInt = 33,
                    ),
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_pbr_materials_enabled")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("Vulkan < 1.2", substring = true)
            assertTrue(host.pbrMaterialsEnabled.value)

            // Simulate OpenGL ES 2.0 backend -> dynamic res, sky IBL, SSR, and adaptive exposure lock off.
            composeRule.runOnUiThread {
                host.renderBackendStatus.value = RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 2,
                    detectedGlesMinor = 0,
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_dynamic_resolution_enabled")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("ES 3.0+", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_dynamic_sky_ibl")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("ES 3.0+", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_ssr_enabled")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("ES 3.0+", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_adaptive_exposure")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("ES 3.0+", substring = true)

            // Turning back to Filament ES 3.2 restores enabled state and stored values.
            composeRule.runOnUiThread {
                host.renderBackendStatus.value = RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_adaptive_exposure")
                .performScrollTo()
                .assertIsEnabled()
                .assertIsOn()
            assertTrue(host.dynamicSkyIbl.value)
            assertTrue(host.ssrEnabled.value)
            assertTrue(host.adaptiveExposure.value)
        } finally {
            host.setBatterySaverEnabled(false)
            host.renderBackendStatus.value = initialBackend
            host.resetQuickPrefsLayoutSettings()
        }
    }

    @Test
    fun quickPrefsAndPinnedControlsReflectConstrainedArcSystemBatterySaverAndThermalVSyncLimits() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val powerManager = app.getSystemService(PowerManager::class.java)!!
        val initialTier = host.deviceTierState.value
        val initialProfile = host.deviceHardwareProfile.value
        val initialArc = host.maxAvatarComplexity.value
        val initialCap = host.frameRateCap.value
        try {
            host.applyRuntimeDeviceTierReclassification(
                DeviceTier.CONSTRAINED,
                DeviceHardwareProfile(isLowRamDevice = true),
            )
            host.setMaxAvatarComplexity(120_000)
            host.setBatterySaverEnabled(false)
            host.setFrameRateCap(FrameRateCap.AUTO)
            host.updateQuickPrefsLayoutSettings {
                QuickPrefsLayoutSettings.DEFAULT.copy(
                    pinnedControls = listOf(
                        QuickPrefsPinnedControl(id = "pin_arc", prefKey = "max_avatar_complexity"),
                        QuickPrefsPinnedControl(id = "pin_battery", prefKey = "battery_saver_enabled"),
                        QuickPrefsPinnedControl(id = "pin_fps", prefKey = "frame_rate_cap"),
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

            // Expand Graphics & Performance accordion.
            val _ = composeRule.onNodeWithTag("quick_prefs_accordion_graphics_advanced")
                .performScrollTo()
                .assertTextContains("35k ARC", substring = true)
                .assertTextContains("30 FPS", substring = true)
                .performClick()
            composeRule.waitForIdle()

            // Both built-in and pinned ARC sliders surface 35k ARC active ceiling and Constrained tier badge.
            assertTrue(
                "Expected Constrained tier badges for built-in and pinned ARC controls",
                composeRule.onAllNodesWithText("Constrained tier", substring = true).fetchSemanticsNodes().size >= 2,
            )
            assertTrue(
                "Expected active 35k ARC readouts for built-in and pinned ARC sliders",
                composeRule.onAllNodesWithText("35k ARC", substring = true).fetchSemanticsNodes().size >= 2,
            )
            assertEquals(120_000, host.maxAvatarComplexity.value)

            // Activate OS Power Saver -> built-in & pinned Battery Saver reflect ON + disabled + OS Power Saver summary without mutating pref.
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(true)
            composeRule.runOnUiThread {
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_battery_saver")
                .performScrollTo()
                .assertIsOn()
                .assertIsNotEnabled()
                .assertTextContains("OS Power Saver", substring = true)
                .assertTextContains("Managed by system power saver", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_battery_saver_enabled")
                .performScrollTo()
                .assertIsOn()
                .assertIsNotEnabled()
                .assertTextContains("OS Power Saver", substring = true)
                .assertTextContains("Managed by system power saver", substring = true)
            assertFalse(host.batterySaverEnabled.value)

            // Switch to Android Game Mode Battery + proactive thermal headroom protection (thermalThrottling = false).
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            composeRule.runOnUiThread {
                host.displayPowerMonitor.setGameModeOverrideForTesting(AndroidGameMode.BATTERY)
                host.displayPowerMonitor.setThermalOverrideForTesting(
                    DevicePowerDisplayMonitor.ThermalSensorOverride(
                        thermalThrottling = false,
                        thermalHeadroom = 0.92f,
                    ),
                )
                host.displayPowerMonitor.refresh()
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_battery_saver")
                .performScrollTo()
                .assertIsOn()
                .assertIsNotEnabled()
                .assertTextContains("Game Mode: Battery", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_battery_saver_enabled")
                .performScrollTo()
                .assertIsOn()
                .assertIsNotEnabled()
                .assertTextContains("Game Mode: Battery", substring = true)

            val _ = composeRule.onNodeWithTag("quick_prefs_frame_rate_cap_live_summary")
                .performScrollTo()
                .assertTextContains("Thermal limit", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_frame_rate_cap")
                .performScrollTo()
                .assert(hasAnyDescendant(hasText("Thermal limit", substring = true)))
            assertFalse(host.batterySaverEnabled.value)
        } finally {
            Shadows.shadowOf(powerManager).setIsPowerSaveMode(false)
            host.displayPowerMonitor.setGameModeOverrideForTesting(null)
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            host.displayPowerMonitor.refresh()
            host.applyRuntimeDeviceTierReclassification(initialTier, initialProfile)
            host.setMaxAvatarComplexity(initialArc)
            host.setBatterySaverEnabled(false)
            host.setFrameRateCap(initialCap)
            host.resetQuickPrefsLayoutSettings()
        }
    }

    @Test
    fun catalogRegistersAllElevenPromotedGraphicsAndGovernorControlsUnderGraphicsCategory() {
        val newlyRegisteredKeys = listOf(
            "terrain_triplanar_enabled",
            "volumetric_clouds_enabled",
            "soft_shadow_pcss_enabled",
            "anisotropy_level",
            "effects_budget_tier",
            "bounce_light_level",
            "avatar_lod_factor",
            "avatar_pbr_materials_mode",
            "avatar_draw_distance_meters",
            "max_attachments_per_avatar",
            "governor_degradation_priority",
        )
        for (key in newlyRegisteredKeys) {
            val entry = QuickPrefsCatalog.findByPrefKey(key)
            assertNotNull("Expected QuickPrefsCatalog to register '$key'", entry)
            assertEquals(
                "Expected '$key' to resolve under GRAPHICS_PHOTOTOOLS",
                SettingsCategory.GRAPHICS_PHOTOTOOLS,
                entry!!.category,
            )
        }

        val avatarLod = QuickPrefsCatalog.findByPrefKey("avatar_lod_factor")?.control
            as? QuickPrefsControlSpec.Slider
        assertNotNull(avatarLod)
        assertEquals("Match World", avatarLod!!.valueFormatter(AVATAR_LOD_SLIDER_MIN, Locale.US))
        assertEquals("1.50x", avatarLod.valueFormatter(1.5f, Locale.US))

        val avatarDraw = QuickPrefsCatalog.findByPrefKey("avatar_draw_distance_meters")?.control
            as? QuickPrefsControlSpec.Slider
        assertNotNull(avatarDraw)
        assertEquals("Match World", avatarDraw!!.valueFormatter(AVATAR_DRAW_DISTANCE_SLIDER_MIN, Locale.US))
        assertEquals("128 m", avatarDraw.valueFormatter(128f, Locale.US))

        val maxAttach = QuickPrefsCatalog.findByPrefKey("max_attachments_per_avatar")?.control
            as? QuickPrefsControlSpec.Slider
        assertNotNull(maxAttach)
        assertEquals("Auto", maxAttach!!.valueFormatter(MAX_ATTACHMENTS_SLIDER_MIN, Locale.US))
        assertEquals("Unlimited", maxAttach.valueFormatter(MAX_ATTACHMENTS_SLIDER_MAX, Locale.US))
        assertEquals("24", maxAttach.valueFormatter(24f, Locale.US))
    }

    @Test
    fun pinnedPromotedControlsRespectOpenGlEsGatingAndUpdateHostStateOnFilament() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialBackend = host.renderBackendStatus.value
        val initialDeviceTier = host._deviceTier.value
        try {
            host._deviceTier.value = DeviceTier.HIGH_END
            host.renderBackendStatus.value = RenderBackendStatus(
                requestedBackend = RenderEngineBackend.FILAMENT,
                activeBackend = RenderEngineBackend.FILAMENT,
                activeFilamentApi = FilamentBackendApi.VULKAN,
                detectedGlesMajor = 3,
                detectedGlesMinor = 2,
                vulkanCapability = VulkanCapabilityInfo(
                    supported = true,
                    major = 1,
                    minor = 2,
                    patch = 0,
                    hardwareLevel = 1,
                    sdkInt = 33,
                ),
            )
            host.setBatterySaverEnabled(false)
            host.setShadowDetail(2)
            host.setTerrainTriplanarEnabled(false)
            host.setVolumetricCloudsEnabled(false)
            host.setSoftShadowPcssEnabled(false)
            host.setAnisotropyLevel(4f)
            host.setEffectsBudgetTier(EffectsBudgetTier.MEDIUM)
            host.setBounceLightLevel(0)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.MATCH_WORLD)
            host.setGovernorDegradationPriority(GovernorDegradationPriority.BALANCED)
            host.updateQuickPrefsLayoutSettings {
                QuickPrefsLayoutSettings.DEFAULT.copy(
                    pinnedControls = listOf(
                        QuickPrefsPinnedControl(id = "pin_triplanar", prefKey = "terrain_triplanar_enabled"),
                        QuickPrefsPinnedControl(id = "pin_clouds", prefKey = "volumetric_clouds_enabled"),
                        QuickPrefsPinnedControl(id = "pin_pcss", prefKey = "soft_shadow_pcss_enabled"),
                        QuickPrefsPinnedControl(id = "pin_aniso", prefKey = "anisotropy_level"),
                        QuickPrefsPinnedControl(id = "pin_effects", prefKey = "effects_budget_tier"),
                        QuickPrefsPinnedControl(id = "pin_bounce", prefKey = "bounce_light_level"),
                        QuickPrefsPinnedControl(id = "pin_avatar_pbr", prefKey = "avatar_pbr_materials_mode"),
                        QuickPrefsPinnedControl(id = "pin_gov", prefKey = "governor_degradation_priority"),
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

            // Toggle and select controls on Filament -> updates ViewerHost live.
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_terrain_triplanar_enabled")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_volumetric_clouds_enabled")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_soft_shadow_pcss_enabled")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_anisotropy_level").performScrollTo()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_anisotropy_level_8x")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_effects_budget_tier").performScrollTo()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_effects_budget_tier_ultra")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_bounce_light_level").performScrollTo()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_bounce_light_level_2")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode").performScrollTo()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_avatar_pbr_materials_mode_base_color_only")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_governor_degradation_priority").performScrollTo()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_governor_degradation_priority_protect_avatars")
                .performScrollTo()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            assertTrue(host.terrainTriplanarEnabled.value)
            assertTrue(host.volumetricCloudsEnabled.value)
            assertTrue(host.softShadowPcssEnabled.value)
            assertEquals(8f, host.anisotropyLevel.value, 0.01f)
            assertEquals(EffectsBudgetTier.ULTRA, host.effectsBudgetTier.value)
            assertEquals(2, host.bounceLightLevel.value)
            assertEquals(AvatarPbrMaterialsMode.BASE_COLOR_ONLY, host.avatarPbrMaterialsMode.value)
            assertEquals(GovernorDegradationPriority.PROTECT_AVATARS, host.governorDegradationPriority.value)

            // Switch to OpenGL ES 3.0 -> Filament-only controls lock off/disabled without mutating prefs.
            composeRule.runOnUiThread {
                host.renderBackendStatus.value = RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 0,
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_volumetric_clouds_enabled")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("Filament only", substring = true)
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_soft_shadow_pcss_enabled")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertIsOff()
                .assertTextContains("Filament only", substring = true)

            // Under Battery Saver, segmented anisotropy choice also locks disabled without mutating prefs.
            composeRule.runOnUiThread {
                host.setBatterySaverEnabled(true)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_anisotropy_level").performScrollTo()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_anisotropy_level_8x")
                .performScrollTo()
                .assertIsNotEnabled()

            assertTrue(host.volumetricCloudsEnabled.value)
            assertTrue(host.softShadowPcssEnabled.value)
            assertEquals(8f, host.anisotropyLevel.value, 0.01f)
        } finally {
            host._deviceTier.value = initialDeviceTier
            host.renderBackendStatus.value = initialBackend
            host.setBatterySaverEnabled(false)
            host.setShadowDetail(1)
            host.setTerrainTriplanarEnabled(false)
            host.setVolumetricCloudsEnabled(false)
            host.setSoftShadowPcssEnabled(false)
            host.setAnisotropyLevel(RenderSettingBounds.DEFAULT_ANISOTROPY_LEVEL)
            host.setEffectsBudgetTier(EffectsBudgetTier.DEFAULT)
            host.setBounceLightLevel(0)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.DEFAULT)
            host.setGovernorDegradationPriority(GovernorDegradationPriority.BALANCED)
            host.resetQuickPrefsLayoutSettings()
        }
    }

    @Test
    fun developerOnlyCatalogEntriesHiddenUntilDeveloperModeEnabled() {
        val devKeys = listOf(
            "show_render_stats",
            "show_lag_meter",
            "performance_monitor_enabled",
            "developer_mode_enabled",
        )
        for (key in devKeys) {
            val entry = QuickPrefsCatalog.findByPrefKey(key)
            assertNotNull("Catalog must contain $key", entry)
            assertTrue("$key must be marked developerOnly", entry!!.developerOnly)
        }
        assertFalse(
            "Non-developer entry draw_distance_meters must not be developerOnly",
            QuickPrefsCatalog.findByPrefKey("draw_distance_meters")!!.developerOnly,
        )

        var developerModeEnabled by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsAddSettingSheet(
                    pinnedPrefKeys = emptySet(),
                    onPinSetting = {},
                    onUnpinSetting = {},
                    onDismiss = {},
                    developerModeEnabled = developerModeEnabled,
                )
            }
        }
        composeRule.waitForIdle()

        for (key in devKeys) {
            composeRule.onNodeWithTag("quick_prefs_catalog_search").performTextInput(key)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("quick_prefs_catalog_row_$key").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("quick_prefs_catalog_search_clear").performClick()
            composeRule.waitForIdle()
        }

        composeRule.runOnIdle { developerModeEnabled = true }
        composeRule.waitForIdle()

        for (key in devKeys) {
            composeRule.onNodeWithTag("quick_prefs_catalog_search").performTextInput(key)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("quick_prefs_catalog_row_$key").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("quick_prefs_catalog_search_clear").performClick()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun pinnedDeveloperControlsHideWhenDeveloperModeOffAndRestoreWhenReenabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setDeveloperModeEnabled(true)
        host.updateQuickPrefsLayoutSettings {
            QuickPrefsLayoutSettings.DEFAULT.copy(
                pinnedControls = listOf(
                    QuickPrefsPinnedControl(id = "pin_render_stats", prefKey = "show_render_stats"),
                    QuickPrefsPinnedControl(id = "pin_lag_meter", prefKey = "show_lag_meter"),
                ),
            )
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    QuickPrefsDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // With developer mode enabled, pinned developer controls are visible in normal mode.
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_section").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_show_render_stats").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_show_lag_meter").assertIsDisplayed()

            // Enter Edit Mode: both developer pins are listed with count 2.
            val _ = composeRule.onNodeWithTag("quick_prefs_edit_mode_toggle").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("quick_prefs_edit_pinned_count").assertTextContains("2")
            val _ = composeRule.onNodeWithTag("quick_prefs_edit_pinned_row_show_render_stats").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("quick_prefs_edit_pinned_row_show_lag_meter").assertIsDisplayed()

            // Toggle developer mode off: pins disappear from Edit Mode, persisted layout stays intact.
            composeRule.runOnIdle { host.setDeveloperModeEnabled(false) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("quick_prefs_edit_pinned_count").assertTextContains("0")
            composeRule.onNodeWithTag("quick_prefs_edit_pinned_row_show_render_stats").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_edit_pinned_row_show_lag_meter").assertDoesNotExist()
            assertEquals(
                listOf("show_render_stats", "show_lag_meter"),
                host.quickPrefsLayoutSettings.value.pinnedControls.map { it.prefKey },
            )

            // Exit Edit Mode: PinnedQuickPrefsSection is not rendered at all while developer mode is off.
            val _ = composeRule.onNodeWithTag("quick_prefs_edit_done_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("quick_prefs_pinned_section").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_pinned_show_render_stats").assertDoesNotExist()

            // Turn developer mode back on: persisted developer pins reappear automatically.
            composeRule.runOnIdle { host.setDeveloperModeEnabled(true) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_section").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_show_render_stats").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("quick_prefs_pinned_show_lag_meter").assertIsDisplayed()
        } finally {
            host.setDeveloperModeEnabled(false)
            host.resetQuickPrefsLayoutSettings()
        }
    }
}
