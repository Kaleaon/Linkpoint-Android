package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class TryOnSandboxUiComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleState(
        baselineArc: Int? = 42_100,
        currentArc: Int? = 56_300,
        deltaArc: Int? = 14_200,
        percentDelta: Int? = 34,
        lastNotice: String? = null,
    ): TryOnSessionState {
        val snapshot = TryOnOutfitSnapshot(
            capturedAtMs = 1_000L,
            baseOutfitFolderId = null,
            cofTargetIds = emptySet(),
            wearableOrderDescriptions = emptyMap(),
            wearablesBySlot = emptyMap(),
            attachmentsByItemId = emptyMap(),
            totalArcScore = baselineArc,
        )
        val diff = TryOnOutfitDiff(
            attachmentDiffs = listOf(
                TryOnAttachmentDiffEntry(
                    pointId = 2,
                    pointLabel = "Skull",
                    kind = TryOnAttachmentDiffKind.DISPLACED,
                    addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
                    addedName = "Demo Hair",
                    displacedItemId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
                    displacedName = "Default Hair",
                    arcDelta = 6_200,
                ),
            ),
            wearableDiffs = listOf(
                TryOnWearableDiffEntry(
                    slot = WearableType.ALPHA,
                    kind = TryOnWearableDiffKind.ADDED,
                    itemId = UUID.fromString("30000000-0000-4000-8000-000000000002"),
                    itemName = "Demo Torso Alpha",
                    currentLayerIndex = 1,
                ),
            ),
            complexity = TryOnComplexitySummary(
                baselineArc = baselineArc,
                currentArc = currentArc,
                deltaArc = deltaArc,
                percentDelta = percentDelta,
            ),
        )
        return TryOnSessionState(
            activeDemoName = "Cyber Jacket Demo",
            triedFolderIds = listOf(UUID.fromString("40000000-0000-4000-8000-000000000001")),
            baseline = snapshot,
            diff = diff,
            lastNotice = lastNotice,
            lastNoticeIsError = lastNotice != null,
        )
    }

    @Test
    fun floatingBarDisplaysDemoTitleMetricsAndInvokesActions() {
        var expanded = false
        var reverted = false
        var kept = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnFloatingBar(
                    state = sampleState(lastNotice = "RLVa blocked revert for: Skull"),
                    onExpandDiff = { expanded = true },
                    onRevert = { reverted = true },
                    onKeep = { kept = true },
                )
            }
        }

        composeRule.onNodeWithTag("try_on_floating_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Try-On: Cyber Jacket Demo").assertIsDisplayed()
        composeRule.onNodeWithTag("try_on_bar_notice").assertIsDisplayed()

        composeRule.onNodeWithText("Try-On: Cyber Jacket Demo").performClick()
        composeRule.onNodeWithTag("try_on_bar_revert_button").performClick()
        composeRule.onNodeWithTag("try_on_bar_keep_button").performClick()

        assertTrue(expanded)
        assertTrue(reverted)
        assertTrue(kept)
    }

    @Test
    fun diffBottomSheetRendersSectionsAndTriggersItemToggle() {
        val state = sampleState()
        var toggledAttachment: TryOnAttachmentDiffEntry? = null
        var toggledWearable: TryOnWearableDiffEntry? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnDiffBottomSheet(
                    state = state,
                    onDismiss = {},
                    onRevert = {},
                    onKeep = {},
                    onToggleAttachment = { toggledAttachment = it },
                    onToggleWearable = { toggledWearable = it },
                )
            }
        }

        composeRule.onNodeWithTag("try_on_diff_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Try-On Diff").assertIsDisplayed()
        composeRule.onNodeWithText("Displaced Attachments").assertIsDisplayed()
        composeRule.onNodeWithText("Wearable & Alpha Layers").assertIsDisplayed()
        composeRule.onNodeWithText("Complexity Impact").assertIsDisplayed()
        composeRule.onNodeWithTag("try_on_diff_complexity_section").assertIsDisplayed()

        composeRule.onNodeWithTag("try_on_diff_attachment_toggle_2").performClick()
        assertEquals(2, toggledAttachment?.pointId)

        val alphaEntry = state.diff.wearableDiffs.single()
        composeRule.onNodeWithTag("try_on_diff_wearable_toggle_${alphaEntry.slot.code}").performClick()
        assertEquals(alphaEntry.itemId, toggledWearable?.itemId)
    }
}
