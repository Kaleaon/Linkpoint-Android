package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.DebugSettingWriteResult
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.inspectDebugSetting
import app.linkpoint.viewer.inspectDebugSettings
import app.linkpoint.viewer.resetDebugSetting
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.writeDebugSetting
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DebugSettingsCompactLayoutComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun debugSettingsScreenFoldsHeaderAndEmptyStateIntoListInCompactLandscapeImeViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val entries = host.inspectDebugSettings()
        assertTrue("Expected at least 6 debug settings entries", entries.size >= 6)
        val laterKey = entries[5].key

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 640.dp, height = 240.dp)) {
                    DebugSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("debug_settings_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("debug_settings_search_input").assertIsDisplayed()

        // Scrolling down in the 240dp IME-reduced landscape viewport exposes list rows and scrolls header away.
        val _ = composeRule.onNodeWithTag("debug_settings_list")
            .performScrollToNode(hasTestTag("debug_setting_row_$laterKey"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_setting_row_$laterKey").assertIsDisplayed()
        composeRule.onNodeWithTag("debug_settings_search_input").assertDoesNotExist()

        // Scroll back up to header and verify empty state renders inside the folded LazyColumn.
        val _ = composeRule.onNodeWithTag("debug_settings_list")
            .performScrollToNode(hasTestTag("debug_settings_search_input"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("debug_settings_search_input").performTextInput("zzzz_no_such_debug_key")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_settings_list")
            .performScrollToNode(hasTestTag("debug_settings_empty_state"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_settings_empty_state").assertIsDisplayed()
    }

    @Test
    fun debugSettingsScreenStacksFilterToggleAndKeepsKeyVisibleAt320dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val longValue = "https://example.invalid/very-long-debug-setting-value-0123456789"
        val stringEntry = host.inspectDebugSettings()
            .filter { it.valueType == PrefValueType.STRING }
            .first { host.writeDebugSetting(it.key, TypedPrefValue.StringVal(longValue)) is DebugSettingWriteResult.Success }
        val renderedValue = requireNotNull(host.inspectDebugSetting(stringEntry.key)).displayValue()

        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.size(width = 320.dp, height = 640.dp)) {
                        DebugSettingsScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Category chip strip retains full row width above "Changed only" switch.
            val stripBounds = composeRule.onNodeWithTag("debug_settings_category_strip")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val switchBounds = composeRule.onNodeWithTag("debug_settings_changed_only_switch")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected category chip strip width (${stripBounds.width.value}dp) >= 240dp on 320dp phone at 2.0x",
                stripBounds.width.value >= 240f,
            )
            assertTrue(
                "Expected Changed only switch (${switchBounds.top.value}dp) to stack below category strip (${stripBounds.bottom.value}dp)",
                switchBounds.top.value >= stripBounds.bottom.value - 1f,
            )

            // Filter to the 60+ char string setting and verify key remains visible with non-zero width.
            composeRule.onNodeWithTag("debug_settings_search_input").performTextInput(stringEntry.key)
            composeRule.waitForIdle()
            val rowTag = "debug_setting_row_${stringEntry.key}"
            val _ = composeRule.onNodeWithTag("debug_settings_list")
                .performScrollToNode(hasTestTag(rowTag))
            composeRule.waitForIdle()
            val rowBounds = composeRule.onNodeWithTag(rowTag)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val keyBounds = composeRule.onNode(
                hasText(stringEntry.key) and hasAnyAncestor(hasTestTag(rowTag)),
                useUnmergedTree = true,
            )
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val valueBounds = composeRule.onNode(
                hasText(renderedValue) and hasAnyAncestor(hasTestTag(rowTag)),
                useUnmergedTree = true,
            )
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected setting row width (${rowBounds.width.value}dp) >= 240dp",
                rowBounds.width.value >= 240f,
            )
            assertTrue(
                "Expected setting key '${stringEntry.key}' to remain visible with non-zero width, actual=${keyBounds.width.value}dp",
                keyBounds.width.value > 0f,
            )
            assertTrue(
                "Expected long value (${valueBounds.top.value}dp) to stack below key (${keyBounds.bottom.value}dp)",
                valueBounds.top.value >= keyBounds.bottom.value - 1f,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
            val _ = host.resetDebugSetting(stringEntry.key)
        }
    }
}
