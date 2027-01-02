package app.linkpoint.viewer.ui

import android.app.Application
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LandWatchdogLeaseEditorsDismissGuardRobolectricTest {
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
                if (id != 0) id else FeatureWorldToolsR.string.land_watchdog_add_lease_title
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun rentLeaseEditorCleanDismissesImmediatelyAndDirtyPromptsOnBack() {
        var open by mutableStateOf(true)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (open) {
                    RentLeaseEditorDialog(
                        initial = null,
                        defaultSlurl = "secondlife://Harbor/128/128/25",
                        defaultParcelName = "Harbor Plot",
                        onSave = {},
                        onDismiss = {
                            dismissCount++
                            open = false
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Clean draft dismisses immediately on Back press without confirmation.
        val cleanDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        composeRule.runOnUiThread {
            cleanDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertFalse(open)
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()

        // Re-open, edit a field, and verify Back opens discard confirmation.
        composeRule.runOnUiThread { open = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rent_lease_editor_name").performTextInput("Main Tier Box")
        composeRule.waitForIdle()

        val dirtyDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        composeRule.runOnUiThread {
            dirtyDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertTrue(open)
        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()

        // Keep Editing keeps the dialog open with the entered draft intact.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()

        assertTrue(open)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rent_lease_editor_name").assertTextContains("Main Tier Box")

        // Cancel button while dirty also prompts, and Confirm discards cleanly.
        val _ = composeRule.onNodeWithTag("rent_lease_editor_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(open)
        assertEquals(2, dismissCount)
    }

    @Test
    fun tenantLeaseEditorCleanDismissesImmediatelyAndDirtyPromptsOnBack() {
        var open by mutableStateOf(true)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (open) {
                    TenantLeaseEditorDialog(
                        initial = null,
                        onSave = {},
                        onDismiss = {
                            dismissCount++
                            open = false
                        },
                        defaultParcelName = "Market Stall 4",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Clean draft dismisses immediately on Back press.
        val cleanDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        composeRule.runOnUiThread {
            cleanDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertFalse(open)
        assertEquals(1, dismissCount)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()

        // Re-open, edit tenant name, and verify Back opens discard confirmation.
        composeRule.runOnUiThread { open = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("tenant_lease_editor_name").performScrollTo().performTextInput("Owen Resident")
        composeRule.waitForIdle()

        val dirtyDialog = ShadowDialog.getLatestDialog() as ComponentDialog
        composeRule.runOnUiThread {
            dirtyDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        assertTrue(open)
        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("form_discard_confirm").assertIsDisplayed()

        // Keep Editing preserves draft.
        val _ = composeRule.onNodeWithTag("form_discard_keep_editing").performClick()
        composeRule.waitForIdle()

        assertTrue(open)
        composeRule.onNodeWithTag("form_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("tenant_lease_editor_name").assertTextContains("Owen Resident")

        // Back again -> Discard Changes closes cleanly.
        composeRule.runOnUiThread {
            dirtyDialog.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("form_discard_confirm").performClick()
        composeRule.waitForIdle()

        assertFalse(open)
        assertEquals(2, dismissCount)
    }
}
