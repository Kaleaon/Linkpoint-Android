package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isNotFocusable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.data.ScriptCompileOutcome
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKey
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LslScriptRevisionHistoryComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleInventoryScript(id: UUID): InventoryItem = InventoryItem(
        id = id,
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "Revision Test Script",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
    )

    @Test
    fun historyToolbarOpensDiffViewerRollsBackUndoablyAndSurvivesMemoryTrim() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val scriptId = UUID.randomUUID()
        val accountKey = app.host.activeAccountKey()
        val revKey = ScriptRevisionKey.Inventory(scriptId)
        val _ = app.host.scriptRevisionStore.clearScript(accountKey, revKey)

        val olderGoodSource = "// Working v1\ndefault\n{\n    state_entry()\n    {\n        llSay(0, \"Good v1\");\n    }\n}\n"
        val newerBrokenSource = "// Broken v2\ndefault\n{\n    state_entry()\n    {\n        llSay(0, \"Broken v2\"\n    }\n}\n"
        val _ = app.host.scriptRevisionStore.record(
            accountKey = accountKey,
            key = revKey,
            source = olderGoodSource,
            kind = ScriptRevisionKind.POST_COMPILE,
            target = "MONO",
            compileOutcome = ScriptCompileOutcome.SUCCESS,
            timestampMs = 1_000L,
        )
        val _ = app.host.scriptRevisionStore.record(
            accountKey = accountKey,
            key = revKey,
            source = newerBrokenSource,
            kind = ScriptRevisionKind.POST_COMPILE,
            target = "MONO",
            compileOutcome = ScriptCompileOutcome.FAILURE,
            errorCount = 1,
            timestampMs = 2_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(scriptId),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Trigger aggressive memory trim — persisted disk revisions must remain intact.
        app.host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        composeRule.waitForIdle()
        assertEquals(2, app.host.scriptRevisionStore.listRevisions(accountKey, revKey).size)

        // Recovery banner appears because latest persisted revision differs from starter baseline.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("lsl_recovered_draft_banner").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Open History dialog from toolbar.
        val _ = composeRule.onNodeWithTag("lsl_history_button").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("lsl_history_dialog").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Newest revision (failed compile) is index 0; older compiled revision is index 1.
        val _ = composeRule.onNodeWithTag("lsl_revision_item_0").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_revision_badge_failed_0", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_revision_diff_preview").assertIsDisplayed()

        // Select the older compiled revision and switch compare mode to Live source, then Rollback.
        val _ = composeRule.onNodeWithTag("lsl_revision_list")
            .performScrollToNode(hasTestTag("lsl_revision_item_1"))
        val _ = composeRule.onNodeWithTag("lsl_revision_badge_compiled_1", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_revision_item_1").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_diff_compare_live").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_revision_rollback_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        // Editor now holds the rolled-back source, is marked dirty against baseline, and Undo reverts it.
        composeRule.onNodeWithTag("lsl_history_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("lsl_source_input").assertTextContains("Good v1", substring = true)
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_undo_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_source_input").assertTextContains("Hello, Avatar!", substring = true)

        val _ = app.host.scriptRevisionStore.clearScript(accountKey, revKey)
    }

    @Test
    fun restrictedReadOnlyTaskScriptHidesHistoryControl() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val objectId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val taskScript = TaskInventoryItem(
            itemId = itemId,
            parentId = objectId,
            name = "Protected Task Script",
            description = "",
            assetId = UUID(0L, 0L),
            assetType = 10,
            invType = 10,
            ownerId = UUID.randomUUID(),
            baseMask = 0,
            ownerMask = 0,
            groupMask = 0,
            everyoneMask = 0,
            nextOwnerMask = 0,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = objectId,
                    scriptItem = taskScript,
                    onDismiss = {},
                    canModify = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_read_only_state").assertIsDisplayed()
        composeRule.onNodeWithTag("lsl_history_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_recovered_draft_banner").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun revisionHistoryDialogRendersCompareChipsRevisionsRollbackAndDiffOn320dp() {
        var rolledBackId: String? = null
        val revisions = listOf(
            ScriptRevision(
                id = "rev_2",
                scriptKey = "inv-compact-320",
                timestampMs = 2_000L,
                kind = ScriptRevisionKind.POST_COMPILE,
                compileOutcome = ScriptCompileOutcome.SUCCESS,
                target = "MONO",
                source = "default { state_entry() { llSay(0, \"v2\"); } }",
            ),
            ScriptRevision(
                id = "rev_1",
                scriptKey = "inv-compact-320",
                timestampMs = 1_000L,
                kind = ScriptRevisionKind.AUTOSAVE,
                compileOutcome = ScriptCompileOutcome.NONE,
                target = "MONO",
                source = "default { state_entry() { llSay(0, \"v1\"); } }",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptRevisionHistoryDialog(
                    scriptName = "CompactFlipPhone.lsl",
                    revisions = revisions,
                    currentSource = "default { state_entry() { llSay(0, \"draft\"); } }",
                    baselineSource = "default { state_entry() { llSay(0, \"live\"); } }",
                    readOnly = false,
                    initialSelectedRevisionId = "rev_2",
                    onRollback = { rolledBackId = it.id },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_history_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_diff_compare_current").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_diff_compare_live").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_revision_list").assertExists()
        val _ = composeRule.onNodeWithTag("lsl_revision_item_0").assertExists()
        val rollbackNode = composeRule.onNodeWithTag("lsl_revision_rollback_button")
        try {
            val _ = rollbackNode.performScrollTo()
        } catch (_: AssertionError) {
            // Control is already pinned within viewport.
        }
        val _ = rollbackNode.assertIsDisplayed().assertIsEnabled()
        val diffNode = composeRule.onNodeWithTag("lsl_revision_diff_preview")
        try {
            val _ = diffNode.performScrollTo()
        } catch (_: AssertionError) {
            // Diff preview is already within viewport.
        }
        val _ = diffNode.assertIsDisplayed()
        val _ = rollbackNode.performClick()
        composeRule.waitForIdle()
        assertEquals("rev_2", rolledBackId)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun revisionDiffPreviewSupports2dDpadCaptureScrollingAndBackExitOn320dp() {
        var dismissed = false
        val oldLines = (1..32).joinToString("\n") { idx ->
            "    llOwnerSay(\"older_line_${idx}_payload_with_extra_columns_for_horizontal_overflow_test_abcdef0123456789\");"
        }
        val newLines = (1..32).joinToString("\n") { idx ->
            "    llOwnerSay(\"newer_line_${idx}_payload_with_extra_columns_for_horizontal_overflow_test_9876543210fedcba\");"
        }
        val revisions = listOf(
            ScriptRevision(
                id = "rev_long",
                scriptKey = "inv-compact-dpad-320",
                timestampMs = 3_000L,
                kind = ScriptRevisionKind.POST_COMPILE,
                compileOutcome = ScriptCompileOutcome.SUCCESS,
                target = "MONO",
                source = "default\n{\n$oldLines\n}",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptRevisionHistoryDialog(
                    scriptName = "DpadDiff.lsl",
                    revisions = revisions,
                    currentSource = "default\n{\n$newLines\n}",
                    baselineSource = null,
                    readOnly = false,
                    initialSelectedRevisionId = "rev_long",
                    onRollback = {},
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeRule.waitForIdle()

        val diffNode = composeRule.onNodeWithTag("lsl_revision_diff_preview")
        try {
            val _ = diffNode.performScrollTo()
        } catch (_: AssertionError) {
            // Diff preview is already within viewport.
        }
        val _ = diffNode.assertIsDisplayed()
            .assert(isFocusable())
            .assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))

        // Enter capture mode with DirectionCenter.
        val _ = diffNode.requestFocus().performKeyInput {
            pressKey(Key.DirectionCenter)
        }
        composeRule.waitForIdle()
        val _ = diffNode.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        val verticalScrollNode = composeRule.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyAncestor(hasTestTag("lsl_revision_diff_preview")),
        )
        val horizontalScrollNode = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
                hasAnyAncestor(hasTestTag("lsl_revision_diff_preview")),
        ).onFirst()

        val initialVertical = verticalScrollNode.fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()
        val initialHorizontal = horizontalScrollNode.fetchSemanticsNode()
            .config[SemanticsProperties.HorizontalScrollAxisRange].value()
        assertEquals(0f, initialVertical, 0.01f)
        assertEquals(0f, initialHorizontal, 0.01f)

        // Scroll vertically (DirectionDown + PageDown) and horizontally (DirectionRight) while captured.
        val _ = diffNode.performKeyInput {
            pressKey(Key.DirectionDown)
            pressKey(Key.PageDown)
            pressKey(Key.DirectionRight)
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()

        val afterDownVertical = verticalScrollNode.fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()
        val afterRightHorizontal = horizontalScrollNode.fetchSemanticsNode()
            .config[SemanticsProperties.HorizontalScrollAxisRange].value()
        assertTrue("Expected vertical scroll offset to advance, was $afterDownVertical", afterDownVertical > 0f)
        assertTrue("Expected horizontal scroll offset to advance, was $afterRightHorizontal", afterRightHorizontal > 0f)

        // Scroll back up and left while captured.
        val _ = diffNode.performKeyInput {
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionUp)
        }
        composeRule.waitForIdle()

        val afterLeftHorizontal = horizontalScrollNode.fetchSemanticsNode()
            .config[SemanticsProperties.HorizontalScrollAxisRange].value()
        assertTrue(
            "Expected horizontal scroll offset to decrease on DirectionLeft ($afterLeftHorizontal < $afterRightHorizontal)",
            afterLeftHorizontal < afterRightHorizontal,
        )

        // Exit capture mode with Key.Back without dismissing the dialog.
        val _ = diffNode.performKeyInput {
            pressKey(Key.Back)
        }
        composeRule.waitForIdle()
        val _ = diffNode.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertFalse("Key.Back should exit diff capture without dismissing the dialog", dismissed)
        val _ = composeRule.onNodeWithTag("lsl_history_dialog").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun identicalRevisionDiffPreviewIsNotFocusable() {
        val source = "default { state_entry() { llSay(0, \"same\"); } }"
        val revisions = listOf(
            ScriptRevision(
                id = "rev_same",
                scriptKey = "inv-same-320",
                timestampMs = 1_000L,
                kind = ScriptRevisionKind.AUTOSAVE,
                compileOutcome = ScriptCompileOutcome.NONE,
                target = "MONO",
                source = source,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptRevisionHistoryDialog(
                    scriptName = "Identical.lsl",
                    revisions = revisions,
                    currentSource = source,
                    baselineSource = null,
                    readOnly = false,
                    initialSelectedRevisionId = "rev_same",
                    onRollback = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_revision_diff_preview").assert(isNotFocusable())
    }
}
