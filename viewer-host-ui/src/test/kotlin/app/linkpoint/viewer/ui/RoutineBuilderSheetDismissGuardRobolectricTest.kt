package app.linkpoint.viewer.ui

import android.app.Application
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RoutineBuilderSheetDismissGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else UiComponentsR.string.automation_builder_new_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun routineBuilderCleanDismissesImmediatelyAndDirtyPromptsOnScrimAndBack() {
        var open by mutableStateOf(true)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (open) {
                    RoutineBuilderSheet(
                        initialRoutine = null,
                        availableAoSetNames = emptyList(),
                        availableOutfits = emptyList(),
                        availableLandmarks = emptyList(),
                        onDismiss = {
                            dismissCount++
                            open = false
                        },
                        onSave = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Clean routine builder dismisses immediately on scrim tap.
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()
        assertFalse(open)
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()

        // Re-open, type a routine name, and verify scrim tap prompts before discarding.
        composeRule.runOnUiThread { open = true }
        composeRule.waitForIdle()
        val sheetDialog = ShadowDialog.getLatestDialog() as ComponentDialog

        composeRule.onNodeWithTag("routine_builder_name_input").performScrollTo().performTextInput("Evening Stage Prep")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal_scrim").performTouchInput {
            click(Offset(8f, 8f))
        }
        composeRule.waitForIdle()

        assertTrue(open)
        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()

        // Keep Editing preserves draft text.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()
        assertTrue(open)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("routine_builder_name_input").assertTextContains("Evening Stage Prep")

        // Back press while dirty also opens confirmation, and Confirm discards cleanly.
        composeRule.runOnUiThread {
            sheetDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(open)
        assertEquals(2, dismissCount)
    }
}
