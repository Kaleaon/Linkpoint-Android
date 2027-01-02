package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose semantics tests verifying that migrated mutually exclusive chip pickers
 * across feature modules expose [SemanticsProperties.SelectableGroup], [Role.RadioButton], and
 * [SemanticsProperties.Selected] (without checkbox [ToggleableState]), while adjacent toggle
 * controls in mixed toolbars remain outside the radio group with [Role.Checkbox].
 */
@RunWith(RobolectricTestRunner::class)
class RadioChipPickerSemanticsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldGesturesSheetModeToggleIsolatesRadioGroupFromQuickStripCheckbox() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = emptyList(),
                    inventoryGestures = emptyList(),
                    onPlayActive = {},
                    onPlayInventory = {},
                    onActivate = {},
                    onDeactivate = {},
                    onOpenManager = {},
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_mode_group")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val _ = composeRule.onNodeWithTag("world_gestures_mode_soundboard")
            .assert(hasAnyAncestor(hasTestTag("world_gestures_mode_group")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertIsNotSelected()

        val _ = composeRule.onNodeWithTag("world_gestures_mode_list")
            .assert(hasAnyAncestor(hasTestTag("world_gestures_mode_group")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertIsSelected()

        val _ = composeRule.onNodeWithTag("world_gestures_quick_strip_toggle")
            .assert(!hasAnyAncestor(hasTestTag("world_gestures_mode_group")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

        val _ = composeRule.onNodeWithTag("world_gestures_mode_soundboard").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_mode_soundboard").assertIsSelected()
        val _ = composeRule.onNodeWithTag("world_gestures_mode_list").assertIsNotSelected()
    }

    @Test
    fun bomLayerManagerCategoryFilterUsesSelectableGroupWithRadioButtons() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BomLayerManagerTab(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("bom_filter_strip")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val _ = composeRule.onNodeWithTag("bom_filter_all")
            .assert(hasAnyAncestor(hasTestTag("bom_filter_strip")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertIsSelected()

        val _ = composeRule.onNodeWithTag("bom_filter_bom")
            .assert(hasAnyAncestor(hasTestTag("bom_filter_strip")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("bom_filter_all").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("bom_filter_bom").assertIsSelected()
    }

    @Test
    fun avatarHealthCrowdDietPresetsExposeSelectableGroupAndRadioSemantics() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AvatarHealthSheet(
                    host = host,
                    onResetSkeleton = {},
                    onClose = {},
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("avatar_health_crowd_diet_preset_row")
            .performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val _ = composeRule.onNodeWithTag("avatar_health_crowd_diet_preset_arc")
            .assert(hasAnyAncestor(hasTestTag("avatar_health_crowd_diet_preset_row")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertIsSelected()

        val _ = composeRule.onNodeWithTag("avatar_health_crowd_diet_preset_scripts")
            .assert(hasAnyAncestor(hasTestTag("avatar_health_crowd_diet_preset_row")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("avatar_health_crowd_diet_preset_arc").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("avatar_health_crowd_diet_preset_scripts").assertIsSelected()
    }

    @Test
    fun offlineTravelJournalSectionFilterExposesSelectableGroupAndRadioSemantics() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val account = OfflineHubAccountOption(
            gridKey = "secondlife",
            gridLabel = "Second Life",
            residentName = "Test Resident",
            canonicalScope = "secondlife:test.resident",
            legacyAccountKey = "test.resident",
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineTravelJournalTab(
                    host = host,
                    account = account,
                    onConnectAndTeleport = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_hub_journal_section_filter")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val _ = composeRule.onNodeWithTag("offline_hub_journal_filter_snapshots")
            .assert(hasAnyAncestor(hasTestTag("offline_hub_journal_section_filter")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertIsSelected()

        val _ = composeRule.onNodeWithTag("offline_hub_journal_filter_field_notes")
            .assert(hasAnyAncestor(hasTestTag("offline_hub_journal_section_filter")))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_hub_journal_filter_snapshots").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("offline_hub_journal_filter_field_notes").assertIsSelected()
    }
}
