package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnOutfitDiff
import app.linkpoint.core.TryOnOutfitSnapshot
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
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
        lastNotice: UiText? = null,
        attachmentDiffs: List<TryOnAttachmentDiffEntry> = listOf(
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
            attachmentDiffs = attachmentDiffs,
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
                    state = sampleState(
                        lastNotice = UiText.StringResource(
                            R.string.try_on_notice_rlva_blocked_revert,
                            UiText.StringResource(R.string.enum_attachment_point_skull),
                        ),
                    ),
                    onExpandDiff = { expanded = true },
                    onRevert = { reverted = true },
                    onKeep = { kept = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("try_on_floating_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Try-On: Cyber Jacket Demo").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_bar_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("RLVa blocked revert for: Skull").assertIsDisplayed()

        val _ = composeRule.onNodeWithText("Try-On: Cyber Jacket Demo").performClick()
        val _ = composeRule.onNodeWithTag("try_on_bar_revert_button").performClick()
        val _ = composeRule.onNodeWithTag("try_on_bar_keep_button").performClick()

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

        val _ = composeRule.onNodeWithTag("try_on_diff_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Try-On Diff").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Displaced Attachments").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Wearable & Alpha Layers").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Complexity Impact").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_diff_complexity_section").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("try_on_diff_attachment_toggle_2").performClick()
        assertEquals(2, toggledAttachment?.pointId)

        val alphaEntry = state.diff.wearableDiffs.single()
        val _ = composeRule.onNodeWithTag("try_on_diff_wearable_toggle_${alphaEntry.slot.code}").performClick()
        assertEquals(alphaEntry.itemId, toggledWearable?.itemId)
    }

    @Test
    @Config(qualifiers = "de-rDE")
    fun diffBottomSheetRendersLocalizedNoticesAttachmentLabelsAndFallbacksInGerman() {
        val germanContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        val notice = UiText.StringResource(
            R.string.try_on_notice_rlva_blocked_revert,
            UiText.StringResource(
                R.string.try_on_notice_slot_list_pair,
                UiText.StringResource(R.string.enum_attachment_point_skull),
                UiText.StringResource(R.string.enum_attachment_point_right_hand),
            ),
        )
        val state = sampleState(
            lastNotice = notice,
            attachmentDiffs = listOf(
                TryOnAttachmentDiffEntry(
                    pointId = 6,
                    pointLabel = "Right Hand",
                    kind = TryOnAttachmentDiffKind.ADDED,
                    addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000006"),
                    addedName = "Demo Sword",
                    arcDelta = 2_400,
                ),
                TryOnAttachmentDiffEntry(
                    pointId = 99,
                    pointLabel = "Point #99",
                    kind = TryOnAttachmentDiffKind.ADDED,
                    addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000099"),
                    addedName = null,
                    arcDelta = 1_100,
                ),
                TryOnAttachmentDiffEntry(
                    pointId = 0,
                    pointLabel = "Attachment",
                    kind = TryOnAttachmentDiffKind.ADDED,
                    addedItemId = UUID.fromString("20000000-0000-4000-8000-000000000000"),
                    addedName = null,
                    arcDelta = 500,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnDiffBottomSheet(
                    state = state,
                    onDismiss = {},
                    onRevert = {},
                    onKeep = {},
                    onToggleAttachment = {},
                    onToggleWearable = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithText("RLVa blockierte das Rückgängigmachen für: Schädel, Rechte Hand")
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Rechte Hand").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Punkt #99").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Anhang").performScrollTo().assertIsDisplayed()
        val _ = composeRule
            .onNodeWithContentDescription(germanContext.getString(R.string.try_on_action_remove_item_cd, "Punkt #99"))
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithContentDescription(germanContext.getString(R.string.try_on_action_remove_item_cd, "Anhang"))
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun arcNumbersReformatWhenRuntimeLocaleSwitchesFromEnUsToDeDe() {
        val baseContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val enLocale = Locale.forLanguageTag("en-US")
        val deLocale = Locale.forLanguageTag("de-DE")
        val enConfig = Configuration(baseContext.resources.configuration).apply { setLocale(enLocale) }
        val deConfig = Configuration(baseContext.resources.configuration).apply { setLocale(deLocale) }
        val enContext = baseContext.createConfigurationContext(enConfig)
        val deContext = baseContext.createConfigurationContext(deConfig)

        var useGerman by mutableStateOf(false)
        val state = sampleState(
            baselineArc = 42_100,
            currentArc = 56_300,
            deltaArc = 14_200,
            percentDelta = 34,
        )

        composeRule.setContent {
            val activeConfig = if (useGerman) deConfig else enConfig
            val activeContext = if (useGerman) deContext else enContext
            CompositionLocalProvider(
                LocalConfiguration provides activeConfig,
                LocalContext provides activeContext,
            ) {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    TryOnFloatingBar(
                        state = state,
                        onExpandDiff = {},
                        onRevert = {},
                        onKeep = {},
                    )
                    TryOnDiffBottomSheet(
                        state = state,
                        onDismiss = {},
                        onRevert = {},
                        onKeep = {},
                        onToggleAttachment = {},
                        onToggleWearable = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("2 slots changed · +14,200 ARC").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Baseline 42,100 → Current 56,300 ARC").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("+6,200 ARC").assertIsDisplayed()

        composeRule.runOnIdle {
            useGerman = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("+14.200 ARC", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("42.100", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("56.300", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("+6.200 ARC").assertIsDisplayed()
    }
}
