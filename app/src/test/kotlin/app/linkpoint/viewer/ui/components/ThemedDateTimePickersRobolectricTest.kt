package app.linkpoint.viewer.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ShadowPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedDateTimePickerRow] hosts its
 * Material 3 `DatePicker` inside [ThemedDialog] with full layout-pack modal chrome (including
 * Brutalist 0dp corners, 0dp elevation, and 1dp contrast-verified border) and renders cleanly
 * without clipping on compact 360dp viewports.
 */
@RunWith(RobolectricTestRunner::class)
class ThemedDateTimePickersRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun brutalistCompactViewport_displaysDatePickerDialogAndButtonsWithoutClipping() {
        var currentDateTime by mutableStateOf(LocalDateTime.of(2026, 11, 5, 19, 30))
        var callbackCount = 0
        var observedModalTokens: ModalChromeTokens? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                observedModalTokens = modalChromeTokens(
                    pack = LocalLinkpointLayout.current,
                    accentColor = MaterialTheme.colorScheme.primary,
                    colorScheme = MaterialTheme.colorScheme,
                    typography = MaterialTheme.typography,
                    extra = LocalLinkpoint.current,
                    resolvedLook = LocalLinkpointLook.current,
                )
                ThemedDateTimePickerRow(
                    dateTime = currentDateTime,
                    onDateTimeChange = {
                        currentDateTime = it
                        callbackCount++
                    },
                    dateLabel = "Start Date",
                    timeLabel = "Start Time",
                    dateTestTag = "brutalist_date_trigger",
                    timeTestTag = "brutalist_time_trigger",
                )
            }
        }

        val tokens = requireNotNull(observedModalTokens) {
            "Expected modalChromeTokens to resolve inside LinkpointTheme(BRUTALIST)"
        }
        assertEquals(
            "Brutalist date picker ThemedDialog must use sharp 0dp corners (RectangleShape)",
            RectangleShape,
            tokens.dialogShape,
        )
        assertEquals(
            "Brutalist date picker ThemedDialog must use ShadowPolicy.NONE",
            ShadowPolicy.NONE,
            tokens.panelStyle.shadowPolicy,
        )
        val elevation = chromeElevationFor(
            shadowPolicy = tokens.panelStyle.shadowPolicy,
            elevatedShadow = 12.dp,
            bevelShadow = 3.dp,
            isTransparentSurface = false,
        )
        assertEquals(0.dp, elevation.shadow)
        assertEquals(0.dp, elevation.tonal)
        assertNotNull("Brutalist date picker ThemedDialog must have a 1dp border", tokens.border)
        assertEquals(1.dp, tokens.border?.width)

        val _ = composeRule.onNodeWithTag("brutalist_date_trigger").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val dialogNode = composeRule.onNodeWithTag("brutalist_date_trigger_dialog")
        val confirmNode = composeRule.onNodeWithTag("brutalist_date_trigger_confirm")
        val cancelNode = composeRule.onNodeWithTag("brutalist_date_trigger_cancel")

        val _ = dialogNode.assertIsDisplayed()
        val _ = confirmNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = cancelNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val dialogBounds = dialogNode.getBoundsInRoot()
        val dialogUnclipped = dialogNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Dialog width (${dialogBounds.width}) must fit within 360dp compact viewport",
            dialogBounds.width > 0.dp && dialogBounds.width <= 360.dp,
        )
        assertTrue(
            "Dialog must not be horizontally clipped (bounds=${dialogBounds.width}, unclipped=${dialogUnclipped.width})",
            dialogBounds.width >= dialogUnclipped.width - 1.dp,
        )

        val confirmBounds = confirmNode.getBoundsInRoot()
        val confirmUnclipped = confirmNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Confirm button must not be horizontally clipped (bounds=${confirmBounds.width}, unclipped=${confirmUnclipped.width})",
            confirmBounds.width >= confirmUnclipped.width - 1.dp,
        )
        assertTrue(
            "Confirm button must not be vertically clipped (bounds=${confirmBounds.height}, unclipped=${confirmUnclipped.height})",
            confirmBounds.height >= confirmUnclipped.height - 1.dp,
        )
        assertTrue(
            "Confirm button right edge (${confirmBounds.right}) must stay inside dialog right edge (${dialogBounds.right})",
            confirmBounds.right <= dialogBounds.right + 1.dp,
        )

        val cancelBounds = cancelNode.getBoundsInRoot()
        val cancelUnclipped = cancelNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Cancel button must not be horizontally clipped (bounds=${cancelBounds.width}, unclipped=${cancelUnclipped.width})",
            cancelBounds.width >= cancelUnclipped.width - 1.dp,
        )
        assertTrue(
            "Cancel button must not be vertically clipped (bounds=${cancelBounds.height}, unclipped=${cancelUnclipped.height})",
            cancelBounds.height >= cancelUnclipped.height - 1.dp,
        )

        // Brutalist ThemedDialog renders uppercase "START DATE" once in its modal header;
        // DatePicker(title = null) must not render a duplicate Material 3 "Select date" title.
        val _ = composeRule.onNodeWithText("START DATE").assertIsDisplayed()
        assertEquals(
            "Expected no default Material 3 'Select date' title inside ThemedDialog",
            0,
            composeRule.onAllNodes(hasText("Select date", ignoreCase = true)).fetchSemanticsNodes().size,
        )

        // Verify both edges of the 7-column calendar grid (Nov 1 = Sunday, Nov 6 = Friday, Nov 7 = Saturday in Nov 2026)
        // stay displayed, unclipped, and non-crowded inside the 360dp dialog bounds.
        val firstColDay = composeRule.onNodeWithText("November 1, 2026", substring = true)
        val sixthColDay = composeRule.onNodeWithText("November 6, 2026", substring = true)
        val lastColDay = composeRule.onNodeWithText("November 7, 2026", substring = true)
        val _ = firstColDay.assertIsDisplayed()
        val _ = sixthColDay.assertIsDisplayed()
        val _ = lastColDay.assertIsDisplayed()
        val firstColBounds = firstColDay.getBoundsInRoot()
        val sixthColBounds = sixthColDay.getBoundsInRoot()
        val lastColBounds = lastColDay.getBoundsInRoot()
        val lastColUnclipped = lastColDay.getUnclippedBoundsInRoot()
        assertTrue(
            "Column 1 day left (${firstColBounds.left}) must stay inside dialog left (${dialogBounds.left})",
            firstColBounds.left >= dialogBounds.left - 1.dp,
        )
        assertTrue(
            "Column 7 day right (${lastColBounds.right}) must stay inside dialog right (${dialogBounds.right})",
            lastColBounds.right <= dialogBounds.right + 1.dp,
        )
        assertTrue(
            "Column 7 day must not be horizontally clipped (bounds=${lastColBounds.width}, unclipped=${lastColUnclipped.width})",
            lastColBounds.width >= lastColUnclipped.width - 1.dp,
        )
        assertTrue(
            "Adjacent Friday/Saturday columns must retain >= 40dp spacing on 360dp viewport (fri=${sixthColBounds.left}, sat=${lastColBounds.left})",
            lastColBounds.left - sixthColBounds.left >= 40.dp,
        )

        // Pick a new date (Nov 7, 2026) and confirm that UTC epoch-ms conversion preserves LocalTime (19:30).
        val _ = lastColDay.performClick()
        composeRule.waitForIdle()
        val _ = confirmNode.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("brutalist_date_trigger_dialog").assertDoesNotExist()
        assertEquals(1, callbackCount)
        assertEquals(LocalDateTime.of(2026, 11, 7, 19, 30), currentDateTime)
    }

    @Test
    fun datePickerDialogCancelDismissesWithoutModifyingDateTime() {
        val initial = LocalDateTime.of(2026, 11, 5, 14, 45)
        var currentDateTime by mutableStateOf(initial)
        var callbackCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.BRUTALIST,
            ) {
                ThemedDateTimePickerRow(
                    dateTime = currentDateTime,
                    onDateTimeChange = {
                        currentDateTime = it
                        callbackCount++
                    },
                    dateLabel = "Expiry Date",
                    timeLabel = "Expiry Time",
                    dateTestTag = "cancel_date_trigger",
                    timeTestTag = "cancel_time_trigger",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("cancel_date_trigger").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("cancel_date_trigger_dialog").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("cancel_date_trigger_cancel").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("cancel_date_trigger_dialog").assertDoesNotExist()
        assertEquals(0, callbackCount)
        assertEquals(initial, currentDateTime)
    }
}
