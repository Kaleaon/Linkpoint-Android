package app.linkpoint.viewer.ui

import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.host.R as ViewerHostR
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.viewer.PendingRoutineTrigger
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TriggerSource
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "+ja")
class UriRoutineTriggerConfirmDialogLocalizationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun builtInRoutineTriggerRendersLocalizedSourceNameSummaryAndSteps() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val trigger = PendingRoutineTrigger(
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerSource = TriggerSource.Nfc,
            routineName = BuiltInRoutines.PHOTO_STUDIO.name,
            routineSummary = BuiltInRoutines.PHOTO_STUDIO.summary,
            stepSummaries = BuiltInRoutines.PHOTO_STUDIO.steps.map { it.label },
            isBuiltIn = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriRoutineTriggerConfirmDialogContent(
                    trigger = trigger,
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }

        val expectedNfc = context.getString(ViewerHostR.string.quick_routine_trigger_source_nfc)
        val expectedSubtitle = context.getString(WorldToolsR.string.uri_routine_confirm_subtitle, expectedNfc)
        val expectedName = context.getString(ViewerHostR.string.quick_routine_photo_studio_name)
        val expectedSummary = context.getString(ViewerHostR.string.quick_routine_photo_studio_summary)
        val expectedStep0 = "1. ${context.getString(ViewerHostR.string.quick_routine_photo_studio_step_0)}"
        val expectedStep1 = "2. ${context.getString(ViewerHostR.string.quick_routine_photo_studio_step_1)}"

        val _ = composeRule.onNodeWithTag("uri_routine_trigger_confirm_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedSubtitle).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedName).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedSummary).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedStep0).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedStep1).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("uri_routine_trigger_confirm").assertIsEnabled()
    }

    @Test
    fun customRoutineTriggerPreservesUserTextAlongsideLocalizedQrSource() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val trigger = PendingRoutineTrigger(
            routineId = "custom_show_prep",
            triggerSource = TriggerSource.Qr(title = "Stage Sign"),
            routineName = "My Stage Routine",
            routineSummary = "Custom lights and pose",
            stepSummaries = listOf("Custom Step Alpha"),
            isBuiltIn = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriRoutineTriggerConfirmDialogContent(
                    trigger = trigger,
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }

        val expectedQr = context.getString(ViewerHostR.string.visual_lens_qr_source_with_title, "Stage Sign")
        val expectedSubtitle = context.getString(WorldToolsR.string.uri_routine_confirm_subtitle, expectedQr)

        val _ = composeRule.onNodeWithText(expectedSubtitle).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("My Stage Routine").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Custom lights and pose").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("1. Custom Step Alpha").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("uri_routine_trigger_confirm").assertIsEnabled()
    }

    @Test
    fun unknownRoutineTriggerRendersLocalizedUnknownMessageAndDisablesConfirm() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val trigger = PendingRoutineTrigger(
            routineId = "missing_routine_42",
            triggerSource = TriggerSource.Uri,
            routineName = null,
            routineSummary = null,
            stepSummaries = emptyList(),
            isBuiltIn = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                UriRoutineTriggerConfirmDialogContent(
                    trigger = trigger,
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }

        val expectedUri = context.getString(ViewerHostR.string.quick_routine_trigger_source_uri)
        val expectedUnknownBody = context.getString(
            WorldToolsR.string.uri_routine_confirm_unknown_body,
            "missing_routine_42",
            expectedUri,
        )

        val _ = composeRule.onNodeWithText(expectedUnknownBody).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("uri_routine_trigger_confirm").assertIsNotEnabled()
    }
}
