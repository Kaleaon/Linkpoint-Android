package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric tests for compact Metro pivot mode, per-entry enabled state,
 * non-Metro layout pack adaptation, and migrated drawer/screen tab selection in
 * [ThemedSegmentedSubViewBar].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedSegmentedSubViewBarMetroCompactRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun metroCompactPivotUsesLowercaseLabelsMin48dpTouchTargetsAndSmallerHeightThanStandard() {
        val entries = listOf(
            SubViewEntry(id = "sim_info", label = "Sim Info"),
            SubViewEntry(id = "landmarks", label = "Landmarks (3)"),
        )
        var selectedCompact by mutableStateOf("sim_info")
        var selectedStandard by mutableStateOf("sim_info")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Column(Modifier.width(840.dp)) {
                    Box(Modifier.testTag("standard_pivot_bar")) {
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = selectedStandard,
                            onSelect = { selectedStandard = it },
                            compact = false,
                            hideOnLcars = false,
                            rowTestTag = "standard_pivot_row",
                            testTagProvider = { entry -> "standard_tab_${entry.id}" },
                        )
                    }
                    Box(Modifier.testTag("compact_pivot_bar")) {
                        ThemedSegmentedSubViewBar(
                            entries = entries,
                            selectedId = selectedCompact,
                            onSelect = { selectedCompact = it },
                            compact = true,
                            hideOnLcars = false,
                            rowTestTag = "compact_pivot_row",
                            testTagProvider = { entry -> "compact_tab_${entry.id}" },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Lowercase labels under Metro SegStyle.PIVOT
        val _ = composeRule.onNodeWithTag("compact_tab_sim_info").assertIsDisplayed().assertIsSelected()
        val _ = composeRule.onNodeWithTag("compact_tab_landmarks").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("compact_pivot_row").assertIsDisplayed()

        // Minimum 48.dp touch target height in both compact and standard modes
        val _ = composeRule.onNodeWithTag("compact_tab_sim_info").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("compact_tab_landmarks").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("standard_tab_sim_info").assertHeightIsAtLeast(48.dp)

        val compactBounds = composeRule.onNodeWithTag("compact_pivot_bar").getUnclippedBoundsInRoot()
        val standardBounds = composeRule.onNodeWithTag("standard_pivot_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected compact pivot height (${compactBounds.height}) < standard pivot height (${standardBounds.height})",
            compactBounds.height < standardBounds.height,
        )

        val standardLayouts = mutableListOf<TextLayoutResult>()
        val compactLayouts = mutableListOf<TextLayoutResult>()
        val standardLayoutAction = composeRule.onNodeWithTag("standard_tab_sim_info")
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        val compactLayoutAction = composeRule.onNodeWithTag("compact_tab_sim_info")
            .fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected TextLayoutResult on standard pivot tab", standardLayoutAction?.invoke(standardLayouts) == true && standardLayouts.isNotEmpty())
        assertTrue("Expected TextLayoutResult on compact pivot tab", compactLayoutAction?.invoke(compactLayouts) == true && compactLayouts.isNotEmpty())
        val standardStyle = standardLayouts.first().layoutInput.style
        val compactStyle = compactLayouts.first().layoutInput.style
        assertTrue(
            "Expected standard Metro pivot fontSize (${standardStyle.fontSize}) > compact fontSize (${compactStyle.fontSize})",
            standardStyle.fontSize.value > compactStyle.fontSize.value,
        )
        assertEquals(FontWeight.Normal, standardStyle.fontWeight)
        assertEquals(FontWeight.SemiBold, compactStyle.fontWeight)

        // Click selection works on compact pivot tabs
        val _ = composeRule.onNodeWithTag("compact_tab_landmarks").performClick()
        composeRule.waitForIdle()
        assertEquals("landmarks", selectedCompact)
        val _ = composeRule.onNodeWithTag("compact_tab_landmarks").assertIsSelected()
    }

    @Test
    fun enabledProviderDisablesLockedEntriesAndSuppressesClicks() {
        val entries = listOf(
            SubViewEntry(id = "region", label = "Region"),
            SubViewEntry(id = "midday", label = "Midday"),
            SubViewEntry(id = "sunset", label = "Sunset"),
        )
        var selected by mutableStateOf("region")
        var locked by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Box(Modifier.width(360.dp)) {
                    ThemedSegmentedSubViewBar(
                        entries = entries,
                        selectedId = selected,
                        onSelect = { selected = it },
                        compact = true,
                        hideOnLcars = false,
                        enabledProvider = { entry -> !locked || entry.id == "region" },
                        testTagProvider = { entry -> "sky_tab_${entry.id}" },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sky_tab_region").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("sky_tab_midday").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("sky_tab_sunset").assertIsNotEnabled()

        // Clicking a disabled tab must not change selection
        val _ = composeRule.onNodeWithTag("sky_tab_midday").performClick()
        composeRule.waitForIdle()
        assertEquals("region", selected)

        // Once unlocked, clicking updates selection
        locked = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sky_tab_midday").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("midday", selected)
    }

    @Test
    fun compactBarAdaptsAcrossFillAndTextLayoutPacks() {
        val textLayoutPack = LayoutPacks.ALL.first { it.look.seg == SegStyle.TEXT }
        val entries = listOf(
            SubViewEntry(id = "turn", label = "Turn"),
            SubViewEntry(id = "strafe", label = "Strafe"),
        )
        var selected by mutableStateOf("turn")
        var currentPack by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                Box(Modifier.width(400.dp)) {
                    ThemedSegmentedSubViewBar(
                        entries = entries,
                        selectedId = selected,
                        onSelect = { selected = it },
                        compact = true,
                        hideOnLcars = false,
                        testTagProvider = { entry -> "mode_tab_${entry.id}" },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // SegStyle.FILL pack
        val _ = composeRule.onNodeWithTag("mode_tab_turn").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("mode_tab_strafe").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals("strafe", selected)

        // Switch to SegStyle.TEXT pack
        currentPack = textLayoutPack
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mode_tab_turn").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals("turn", selected)
    }

    @Test
    @Config(qualifiers = "w480dp-h1400dp")
    fun quickPrefsDrawerPreservesTestTagsAndClickSelectionUnderMetro() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                Box(Modifier.width(420.dp).height(1000.dp)) {
                    QuickPrefsDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Presence selector renders lowercase pivot labels and updates host status
        val _ = composeRule.onNodeWithTag("quick_prefs_presence_away")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("AWAY", host.session.presenceConfig.value.status.name)

        // Declutter: controls live in a collapsed accordion; expand it first.
        val _ = composeRule.onNodeWithTag("quick_prefs_accordion_touch_input")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Joystick horizontal mode selector preserves test tags and updates host mode
        val _ = composeRule.onNodeWithTag("quick_prefs_joystick_horizontal_strafe")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("STRAFE", host.joystickHorizontalMode.value.name)

        // Declutter: controls live in a collapsed accordion; expand it first.
        val _ = composeRule.onNodeWithTag("quick_prefs_accordion_sky_presets")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Metro pivot renders lowercase text for sky preset entry
        val _ = composeRule.onNodeWithTag("quick_prefs_sky_midday")
            .performScrollTo()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("midday")
    }
}
