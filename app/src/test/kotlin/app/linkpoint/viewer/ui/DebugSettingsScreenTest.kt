package app.linkpoint.viewer.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.DebugSettingEntry
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.inspectDebugSetting
import app.linkpoint.viewer.inspectDebugSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class DebugSettingsScreenTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun filterDebugSettingsMatchesByKeyCategoryValueAndChangedOnly() {
        val entries = listOf(
            DebugSettingEntry(
                key = "draw_distance_meters",
                category = SettingsCategory.GRAPHICS_PHOTOTOOLS,
                valueType = PrefValueType.FLOAT,
                storedValue = TypedPrefValue.FloatVal(256f),
            ),
            DebugSettingEntry(
                key = "max_drawn_objects",
                category = SettingsCategory.GRAPHICS_PHOTOTOOLS,
                valueType = PrefValueType.INT,
                storedValue = null,
            ),
            DebugSettingEntry(
                key = "palette",
                category = SettingsCategory.APPEARANCE_UI,
                valueType = PrefValueType.STRING,
                storedValue = TypedPrefValue.StringVal("midnight_slate"),
            ),
        )
        val labels = mapOf(
            SettingsCategory.GRAPHICS_PHOTOTOOLS to "Graphics & Phototools",
            SettingsCategory.APPEARANCE_UI to "Appearance & UI",
        )

        // Substring by key name
        val byKey = filterDebugSettings(entries, "draw_distance", null, false) { labels[it] ?: it.wireKey }
        assertEquals(listOf("draw_distance_meters"), byKey.map { it.key })

        // Substring by category label
        val byCategoryLabel = filterDebugSettings(entries, "phototools", null, false) { labels[it] ?: it.wireKey }
        assertEquals(listOf("draw_distance_meters", "max_drawn_objects"), byCategoryLabel.map { it.key })

        // Substring by current stringified value
        val byValue = filterDebugSettings(entries, "midnight", null, false) { labels[it] ?: it.wireKey }
        assertEquals(listOf("palette"), byValue.map { it.key })

        // Category bucket + changedOnly
        val changedGraphics = filterDebugSettings(
            entries = entries,
            query = "",
            selectedCategory = SettingsCategory.GRAPHICS_PHOTOTOOLS,
            changedOnly = true,
        ) { labels[it] ?: it.wireKey }
        assertEquals(listOf("draw_distance_meters"), changedGraphics.map { it.key })
    }

    @Test
    fun debugSettingsScreenSearchEditResetAndUndoSyncLiveViewerHostState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialDrawDistance = host.drawDistanceMeters.value

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DebugSettingsScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("debug_settings_screen").assertIsDisplayed()

        // Search for draw_distance_meters
        val searchInput = composeRule.onNodeWithTag("debug_settings_search_input")
        searchInput.performTextInput("draw_distance_meters")
        composeRule.waitForIdle()

        // Open editor bottom sheet for draw_distance_meters
        val row = composeRule.onNodeWithTag("debug_setting_row_draw_distance_meters")
        val _ = row.assertIsDisplayed()
        val _ = row.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("debug_settings_editor_sheet").assertIsDisplayed()

        // Enter a new float value and Apply
        val valueInput = composeRule.onNodeWithTag("debug_settings_editor_value_input")
        valueInput.performTextClearance()
        valueInput.performTextInput("320.0")
        val _ = composeRule.onNodeWithTag("debug_settings_editor_apply_button").performClick()
        composeRule.waitForIdle()

        // Live ViewerHost StateFlow updated immediately
        assertEquals(320f, host.drawDistanceMeters.value, 0.01f)
        assertTrue(host.inspectDebugSetting("draw_distance_meters")?.isModified == true)

        // Undo banner appears and reverts the edit
        val _ = composeRule.onNodeWithTag("debug_settings_undo_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("debug_settings_undo_button").performClick()
        composeRule.waitForIdle()

        assertEquals(initialDrawDistance, host.drawDistanceMeters.value, 0.01f)
        assertFalse(host.inspectDebugSetting("draw_distance_meters")?.isModified == true)
    }

    @Test
    fun developerSettingsScreenExposesDebugSettingsEntryButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var opened = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DeveloperSettingsScreen(
                    host = app.host,
                    onOpenDebugSettings = { opened = true },
                )
            }
        }

        val button = composeRule.onNodeWithTag("dev_settings_open_debug_settings_button")
        val _ = button.assertIsDisplayed()
        val _ = button.performClick()
        composeRule.waitForIdle()

        assertTrue("Expected tapping Debug Settings button to invoke onOpenDebugSettings", opened)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun debugSettingsScreenClampsToPress520dpMeasureOnWideViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val firstKey = host.inspectDebugSettings().first().key

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                DebugSettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val screenBounds = composeRule.onNodeWithTag("debug_settings_screen")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val screenWidth = screenBounds.width.value
        assertTrue(
            "Expected debug_settings_screen width ($screenWidth dp) to clamp to Press 520dp measure",
            screenWidth > 0f && screenWidth <= 520f + 1f,
        )
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val screenCenterX = (screenBounds.left.value + screenBounds.right.value) / 2f
        assertTrue(
            "Expected debug_settings_screen center ($screenCenterX dp) to be centered on root ($rootCenterX dp)",
            abs(screenCenterX - rootCenterX) <= 4f,
        )

        val rowBounds = composeRule.onNodeWithTag("debug_setting_row_$firstKey")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected debug setting row width (${rowBounds.width.value} dp) to fit within 520dp Press measure",
            rowBounds.width.value > 0f && rowBounds.width.value <= 520f + 1f,
        )
    }

    @Test
    fun debugSettingsRowsStackFlushOnPressAndPreserveListSpacingOnDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val entries = host.inspectDebugSettings()
        assertTrue("Expected at least 2 debug settings entries", entries.size >= 2)
        val firstKey = entries[0].key
        val secondKey = entries[1].key

        var activePack by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                DebugSettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val pressRowA = composeRule.onNodeWithTag("debug_setting_row_$firstKey")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressRowB = composeRule.onNodeWithTag("debug_setting_row_$secondKey")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val pressGap = pressRowB.top.value - pressRowA.bottom.value
        assertTrue(
            "Expected 0dp flush spacing between debug setting rows on Press, actual=$pressGap dp",
            abs(pressGap) <= 1f,
        )

        composeRule.runOnUiThread { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultRowA = composeRule.onNodeWithTag("debug_setting_row_$firstKey")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val defaultRowB = composeRule.onNodeWithTag("debug_setting_row_$secondKey")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val defaultGap = defaultRowB.top.value - defaultRowA.bottom.value
        val expectedDefaultSpacing = LookResolver.listSpacingFor(LayoutPacks.DEFAULT).value
        assertTrue(
            "Expected non-Press debug setting rows to retain ~$expectedDefaultSpacing dp spacing, actual=$defaultGap dp",
            abs(defaultGap - expectedDefaultSpacing) <= 1.5f,
        )
    }

    @Test
    fun debugSettingRowTapDispatchesButtonTapAudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { recordedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    DebugSettingsScreen(host = app.host)
                }
            }
        }

        val searchInput = composeRule.onNodeWithTag("debug_settings_search_input")
        searchInput.performTextInput("draw_distance_meters")
        composeRule.waitForIdle()
        recordedSounds.clear()

        val row = composeRule.onNodeWithTag("debug_setting_row_draw_distance_meters")
        val _ = row.assertIsDisplayed()
        val _ = row.performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Expected tapping DebugSettingRow to dispatch BUTTON_TAP, got $recordedSounds",
            recordedSounds.contains(UiInteractionSound.BUTTON_TAP),
        )
        val _ = composeRule.onNodeWithTag("debug_settings_editor_sheet").assertIsDisplayed()
    }

    @Test
    fun debugSettingRowEnforcesHighContrastTwoDpBorderFloorUnderCyberpunk() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var observedLook: ResolvedLook? = null
        var observedColorScheme: ColorScheme? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_dark"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = true,
            ) {
                observedLook = LocalLinkpointLook.current
                observedColorScheme = MaterialTheme.colorScheme
                DebugSettingsScreen(host = app.host)
            }
        }

        val searchInput = composeRule.onNodeWithTag("debug_settings_search_input")
        searchInput.performTextInput("draw_distance_meters")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("debug_setting_row_draw_distance_meters").assertIsDisplayed()

        val look = requireNotNull(observedLook)
        val cs = requireNotNull(observedColorScheme)
        assertTrue(look.highContrast)
        assertEquals(2.dp, look.controlBorderWidth)
        assertEquals(2.dp, look.borderStroke(color = cs.outlineVariant).width)
        assertEquals(2.dp, look.borderStroke(color = cs.primary).width)
    }

    @Test
    fun lcarsLayoutPackFormatsHeaderTitleAndRendersRowsAndStatusBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val expectedTitle = SettingsThemeStyle.formatTitle(
            app.getString(R.string.debug_settings_title),
            LayoutPacks.LCARS,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                DebugSettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("debug_settings_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
        composeRule.onNodeWithTag("debug_settings_search_input").performTextInput("draw_distance_meters")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("debug_setting_row_draw_distance_meters")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("debug_settings_editor_copy_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_settings_status_banner").assertIsDisplayed()
    }
}
