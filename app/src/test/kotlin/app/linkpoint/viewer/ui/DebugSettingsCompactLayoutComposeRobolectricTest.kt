package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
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
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.writeDebugSetting
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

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

    private fun renderNodeToBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    private fun assertToolbarDividerColor(
        layout: LayoutPack,
        highContrastOverride: Boolean?,
        label: String,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var capturedView: View? = null
        var expectedDividerColor = Color.Unspecified
        var rawOutlineVariant = Color.Unspecified

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
                highContrastOverride = highContrastOverride,
            ) {
                expectedDividerColor = resolveThemedDividerStyle(
                    look = LocalLinkpointLook.current,
                    highContrast = LocalHighContrastEnabled.current,
                ).color
                rawOutlineVariant = MaterialTheme.colorScheme.outlineVariant
                Box(Modifier.size(width = 640.dp, height = 640.dp)) {
                    DebugSettingsScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("debug_settings_toolbar_divider").assertIsDisplayed()
        val expectedArgb = expectedDividerColor.toArgb()
        val rawArgb = rawOutlineVariant.toArgb()
        assertFalse(
            "$label test requires resolved divider color (${Integer.toHexString(expectedArgb)}) to differ from raw outlineVariant (${Integer.toHexString(rawArgb)})",
            expectedArgb == rawArgb,
        )

        val bitmap = renderNodeToBitmap(requireNotNull(capturedView), "debug_settings_toolbar_divider")
        try {
            val actualArgb = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            val dr = abs(android.graphics.Color.red(actualArgb) - android.graphics.Color.red(expectedArgb))
            val dg = abs(android.graphics.Color.green(actualArgb) - android.graphics.Color.green(expectedArgb))
            val db = abs(android.graphics.Color.blue(actualArgb) - android.graphics.Color.blue(expectedArgb))
            assertTrue(
                "$label toolbar divider pixel=0x${Integer.toHexString(actualArgb)} should match resolved divider color 0x${Integer.toHexString(expectedArgb)} (raw outlineVariant=0x${Integer.toHexString(rawArgb)})",
                dr <= 2 && dg <= 2 && db <= 2,
            )
        } finally {
            bitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1024dp-h768dp-land")
    @Test
    fun debugSettingsToolbarDividerUsesResolvedColorUnderTerminal() {
        assertToolbarDividerColor(
            layout = LayoutPacks.TERMINAL,
            highContrastOverride = false,
            label = "DebugSettingsScreen TERMINAL",
        )
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1024dp-h768dp-land")
    @Test
    fun debugSettingsToolbarDividerUsesResolvedColorInHighContrast() {
        assertToolbarDividerColor(
            layout = LayoutPacks.TERMINAL,
            highContrastOverride = true,
            label = "DebugSettingsScreen TERMINAL HIGH_CONTRAST",
        )
    }
}
