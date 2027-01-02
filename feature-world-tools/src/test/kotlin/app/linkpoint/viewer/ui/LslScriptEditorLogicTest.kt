package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.script.ScriptOfflineLinter
import app.linkpoint.viewer.ui.components.ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP
import app.linkpoint.viewer.ui.components.ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP
import app.linkpoint.viewer.ui.components.ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.resolveAdaptiveDialogSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LslScriptEditorLogicTest {

    private fun readEditorSource(): String = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")

    @Test
    fun canSaveBlocksWhileLoadingSavingOrLoadErrorPresent() {
        assertFalse(LslScriptEditorLogic.canSave(saving = false, loading = true, loadError = null))
        assertFalse(LslScriptEditorLogic.canSave(saving = true, loading = false, loadError = null))
        assertFalse(LslScriptEditorLogic.canSave(saving = false, loading = false, loadError = "connection timed out"))
        assertFalse(LslScriptEditorLogic.canSave(saving = true, loading = true, loadError = "timeout"))
        assertTrue(LslScriptEditorLogic.canSave(saving = false, loading = false, loadError = null))
    }

    @Test
    fun isDirtyRequiresLoadedSourceWithoutLoadErrorAndTracksEdits() {
        val initial = "default { state_entry() { llSay(0, \"Hi\"); } }"
        val edited = "default { state_entry() { llSay(0, \"Updated\"); } }"
        val sameLengthEdited = "default { state_entry() { llSay(0, \"Yo\"); } }"
        val initialFingerprint = LslScriptEditorLogic.sourceFingerprint(initial)
        val editedFingerprint = LslScriptEditorLogic.sourceFingerprint(edited)

        // Not loaded yet
        assertFalse(
            LslScriptEditorLogic.isDirty(
                hasLoadedSource = false,
                loadError = null,
                source = edited,
                baselineFingerprint = initialFingerprint,
            ),
        )
        // Load failed
        assertFalse(
            LslScriptEditorLogic.isDirty(
                hasLoadedSource = true,
                loadError = "download failed",
                source = edited,
                baselineFingerprint = initialFingerprint,
            ),
        )
        // Loaded and unchanged
        assertFalse(
            LslScriptEditorLogic.isDirty(
                hasLoadedSource = true,
                loadError = null,
                source = initial,
                baselineFingerprint = initialFingerprint,
            ),
        )
        // Loaded and edited (different length)
        assertTrue(
            LslScriptEditorLogic.isDirty(
                hasLoadedSource = true,
                loadError = null,
                source = edited,
                baselineFingerprint = initialFingerprint,
            ),
        )
        // Loaded and edited with identical length still detects SHA-256 mismatch
        assertEquals(initial.length, sameLengthEdited.length)
        assertTrue(
            LslScriptEditorLogic.isDirty(
                hasLoadedSource = true,
                loadError = null,
                source = sameLengthEdited,
                baselineFingerprint = initialFingerprint,
            ),
        )
        // Clean compile updates baselineFingerprint to source fingerprint
        assertFalse(
            LslScriptEditorLogic.isDirty(
                hasLoadedSource = true,
                loadError = null,
                source = edited,
                baselineFingerprint = editedFingerprint,
            ),
        )
    }

    @Test
    fun resolveRestoredSourceHandlesInlineRotationAndProcessDeathRecovery() {
        // Small script stored inline in rememberSaveable survives rotation and process death
        val inlineRestored = LslScriptEditorLogic.resolveRestoredSource(
            hasLoadedSource = true,
            savedInlineSource = "default {}",
            savedDraftToken = null,
            sessionDraft = null,
        )
        assertEquals("default {}", inlineRestored.source)
        assertTrue(inlineRestored.hasLoadedSource)

        // Large script offloaded to ViewerHost draft store survives rotation
        val largeDraft = "x".repeat(LslScriptEditorLogic.INLINE_SAVEABLE_SOURCE_MAX_CHARS + 128)
        val rotatedRestored = LslScriptEditorLogic.resolveRestoredSource(
            hasLoadedSource = true,
            savedInlineSource = "",
            savedDraftToken = UUID.randomUUID().toString(),
            sessionDraft = largeDraft,
        )
        assertEquals(largeDraft, rotatedRestored.source)
        assertTrue(rotatedRestored.hasLoadedSource)

        // Process death clears in-memory draft store -> resets hasLoadedSource so editor reloads cleanly
        val afterProcessDeath = LslScriptEditorLogic.resolveRestoredSource(
            hasLoadedSource = true,
            savedInlineSource = "",
            savedDraftToken = UUID.randomUUID().toString(),
            sessionDraft = null,
        )
        assertEquals("", afterProcessDeath.source)
        assertFalse(afterProcessDeath.hasLoadedSource)
        assertTrue(LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = afterProcessDeath.hasLoadedSource, loadAttempt = 0))
    }

    @Test
    fun scriptEditorDraftStoreBoundsEntriesBytesAndProtectsActiveDraftOnTrim() {
        val store = ScriptEditorDraftStore(maxEntries = 2, maxTotalBytes = 400)
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val id3 = UUID.randomUUID()

        store.put(id1, "a".repeat(80)) // 160 bytes
        store.put(id2, "b".repeat(80)) // 160 bytes (total 320)
        assertEquals(2, store.entryCount)
        assertEquals(320, store.retainedBytes)

        // Adding a 3rd draft evicts least-recently-used (id1)
        store.put(id3, "c".repeat(80))
        assertNull(store.get(id1))
        assertEquals(2, store.entryCount)
        assertEquals(320, store.retainedBytes)

        // Aggressive trim evicts non-active drafts while preserving protected active draft
        store.trim(aggressive = true, protectedItemId = id3)
        assertNull(store.get(id2))
        assertEquals("c".repeat(80), store.get(id3))
        assertEquals(1, store.entryCount)

        store.clear()
        assertEquals(0, store.entryCount)
        assertEquals(0, store.retainedBytes)
    }

    @Test
    fun scriptEditorDraftStoreBindAccountPreservesSameAccountAndClearsDifferentAccount() {
        val store = ScriptEditorDraftStore(maxEntries = 4, maxTotalBytes = 1024)
        val itemA = UUID.randomUUID()
        val itemB = UUID.randomUUID()

        store.bindAccount("agni:alice.resident")
        store.put(itemA, "default { state_entry() {} }")
        val initialBytes = store.retainedBytes
        assertTrue(initialBytes > 0)

        // Blank account keys are ignored without clearing existing drafts
        store.bindAccount("   ")
        assertEquals("default { state_entry() {} }", store.get(itemA))
        assertEquals(initialBytes, store.retainedBytes)

        // Re-binding the same normalized account key preserves drafts and retainedBytes
        store.bindAccount("  agni:alice.resident  ")
        assertEquals("default { state_entry() {} }", store.get(itemA))
        assertEquals(1, store.entryCount)
        assertEquals(initialBytes, store.retainedBytes)

        // Binding a different account clears all drafts and resets retainedBytes to zero
        store.bindAccount("osgrid:bob.resident")
        assertNull(store.get(itemA))
        assertEquals(0, store.entryCount)
        assertEquals(0, store.retainedBytes)

        // Subsequent clear() resets bound account so a future bind does not spuriously wipe new drafts
        store.clear()
        store.put(itemB, "integer x = 1;")
        store.bindAccount("agni:alice.resident")
        assertEquals("integer x = 1;", store.get(itemB))
        assertEquals(1, store.entryCount)
    }

    @Test
    fun dismissActionBlocksWhileSavingAndConfirmsWhenDirty() {
        assertEquals(
            LslEditorDismissAction.BLOCK,
            LslScriptEditorLogic.dismissAction(saving = true, isDirty = false),
        )
        assertEquals(
            LslEditorDismissAction.BLOCK,
            LslScriptEditorLogic.dismissAction(saving = true, isDirty = true),
        )
        assertEquals(
            LslEditorDismissAction.CONFIRM_DISCARD,
            LslScriptEditorLogic.dismissAction(saving = false, isDirty = true),
        )
        assertEquals(
            LslEditorDismissAction.DISMISS,
            LslScriptEditorLogic.dismissAction(saving = false, isDirty = false),
        )
    }

    @Test
    fun shouldFetchSourceSkipsRefetchAfterRotationUnlessRetryRequested() {
        // Initial open before source is loaded
        assertTrue(LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = false, loadAttempt = 0))
        // After configuration change (rotation) with already-loaded source
        assertFalse(LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = true, loadAttempt = 0))
        // Explicit Retry increments loadAttempt
        assertTrue(LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = false, loadAttempt = 1))
        assertTrue(LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = true, loadAttempt = 1))
    }

    @Test
    fun canSaveBlocksWhenReadOnlyOrSourceNotLoaded() {
        assertFalse(
            LslScriptEditorLogic.canSave(
                saving = false,
                loading = false,
                loadError = null,
                hasLoadedSource = false,
                readOnly = false,
            ),
        )
        assertFalse(
            LslScriptEditorLogic.canSave(
                saving = false,
                loading = false,
                loadError = null,
                hasLoadedSource = true,
                readOnly = true,
            ),
        )
        assertFalse(
            LslScriptEditorLogic.canSave(
                saving = false,
                loading = false,
                loadError = "Simulator denied access",
                hasLoadedSource = false,
                readOnly = false,
            ),
        )
        assertTrue(
            LslScriptEditorLogic.canSave(
                saving = false,
                loading = false,
                loadError = null,
                hasLoadedSource = true,
                readOnly = false,
            ),
        )
    }

    @Test
    fun resolveLoadModeRoutesMaskedTaskScriptsToTransferAndGatesNoModifyScripts() {
        val concreteAsset = UUID.fromString("12345678-1234-4123-8123-123456789abc")

        assertTrue(LslScriptEditorLogic.isMaskedOrMissingAssetId(null))
        assertTrue(LslScriptEditorLogic.isMaskedOrMissingAssetId(UUID(0L, 0L)))
        assertFalse(LslScriptEditorLogic.isMaskedOrMissingAssetId(concreteAsset))

        // Blank/invisible/default-avatar/BoM sentinel asset IDs are masked
        // too, never ViewerAsset-fetched:
        // task scripts route to transfer, inventory scripts fail closed.
        for (sentinel in listOf(
            UUID.fromString("5748decc-f629-461c-9a36-a35a221fe21f"),
            UUID.fromString("38b86f85-2575-52a9-a531-23108d8da837"),
            UUID.fromString("8dcd4a48-2d37-4909-9f78-f7a9eb4ef903"),
            UUID.fromString("5a9f4a74-30f2-821c-b88d-70499d3e7183"),
            UUID.fromString("c228d1cf-4b5d-4ba8-84f4-899a0796aa97"),
        )) {
            assertTrue(LslScriptEditorLogic.isMaskedOrMissingAssetId(sentinel))
            assertEquals(
                LslScriptLoadMode.TASK_TRANSFER,
                LslScriptEditorLogic.resolveLoadMode(
                    isTaskScript = true,
                    assetId = sentinel,
                    isNewScript = false,
                    readOnly = false,
                ),
            )
            assertEquals(
                LslScriptLoadMode.MISSING_ASSET_ERROR,
                LslScriptEditorLogic.resolveLoadMode(
                    isTaskScript = false,
                    assetId = sentinel,
                    isNewScript = false,
                    readOnly = false,
                ),
            )
        }

        // Existing modifiable task scripts with masked asset IDs must fetch via SIM_INV_ITEM transfer,
        // NEVER falling back to NEW_SCRIPT_TEMPLATE.
        assertEquals(
            LslScriptLoadMode.TASK_TRANSFER,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = true,
                assetId = null,
                isNewScript = false,
                readOnly = false,
            ),
        )
        assertEquals(
            LslScriptLoadMode.TASK_TRANSFER,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = true,
                assetId = UUID(0L, 0L),
                isNewScript = false,
                readOnly = false,
            ),
        )

        // Existing non-modifiable task scripts open in restricted read-only mode regardless of asset ID.
        assertEquals(
            LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = true,
                assetId = null,
                isNewScript = false,
                readOnly = true,
            ),
        )
        assertEquals(
            LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = true,
                assetId = UUID(0L, 0L),
                isNewScript = false,
                readOnly = true,
            ),
        )
        assertEquals(
            LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = true,
                assetId = concreteAsset,
                isNewScript = false,
                readOnly = true,
            ),
        )

        // Full-perm task scripts and personal inventory scripts with real asset IDs still use ViewerAsset.
        assertEquals(
            LslScriptLoadMode.VIEWER_ASSET,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = true,
                assetId = concreteAsset,
                isNewScript = false,
                readOnly = false,
            ),
        )
        assertEquals(
            LslScriptLoadMode.VIEWER_ASSET,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = false,
                assetId = concreteAsset,
                isNewScript = false,
                readOnly = false,
            ),
        )
        assertEquals(
            LslScriptLoadMode.VIEWER_ASSET,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = false,
                assetId = concreteAsset,
                isNewScript = false,
                readOnly = true,
            ),
        )

        // Existing non-task scripts with a missing/zero asset ID fail closed rather than injecting boilerplate.
        assertEquals(
            LslScriptLoadMode.MISSING_ASSET_ERROR,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = false,
                assetId = null,
                isNewScript = false,
                readOnly = false,
            ),
        )
        assertEquals(
            LslScriptLoadMode.MISSING_ASSET_ERROR,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = false,
                assetId = UUID(0L, 0L),
                isNewScript = false,
                readOnly = false,
            ),
        )

        // Only explicitly created brand-new editable scripts seed DEFAULT_LSL_SOURCE.
        assertEquals(
            LslScriptLoadMode.NEW_SCRIPT_TEMPLATE,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = true,
                assetId = null,
                isNewScript = true,
                readOnly = false,
            ),
        )
        assertEquals(
            LslScriptLoadMode.NEW_SCRIPT_TEMPLATE,
            LslScriptEditorLogic.resolveLoadMode(
                isTaskScript = false,
                assetId = null,
                isNewScript = true,
                readOnly = false,
            ),
        )
    }

    @Test
    fun editorDialogWiringEnforcesNonDestructiveRecoveryPersistenceAndGuards() {
        val src = readEditorSource()

        assertFalse(
            "LslScriptEditorDialog must not overwrite source with a download error comment on failure",
            src.contains("// Could not download LSL source"),
        )
        assertTrue(
            "LslScriptEditorDialog must rethrow CancellationException on coroutine catch",
            src.contains("catch (ce: CancellationException)"),
        )
        assertTrue(
            "LslScriptEditorDialog must persist compact editor state with rememberSaveable(itemId)",
            src.contains("var savedDraftToken by rememberSaveable(itemId)") &&
                src.contains("var baselineFingerprint by rememberSaveable(itemId)") &&
                src.contains("var hasLoadedSource by rememberSaveable(itemId)") &&
                src.contains("var scriptTarget by rememberSaveable(itemId)") &&
                src.contains("var running by rememberSaveable(itemId)"),
        )
        assertTrue(
            "LslScriptEditorDialog must expose a 48dp Retry control tagged lsl_retry_button",
            src.contains("testTag(\"lsl_retry_button\")") && src.contains("minHeight = 48.dp"),
        )
        assertTrue(
            "LslScriptEditorDialog must guard dirty dismissal via ConfirmDestructiveDialog",
            src.contains("ConfirmDestructiveDialog(") &&
                src.contains("onDismissRequest = requestDismiss") &&
                src.contains("onClick = requestDismiss"),
        )
        assertTrue(
            "LslScriptEditorDialog must style error status banners with error tokens and polite live region",
            src.contains("cs.themedSubtleContainerTint(ContainerTone.ERROR)") &&
                src.contains("if (hasErrorStatus) cs.error else cs.primary") &&
                src.contains(".linkpointPoliteStatus()"),
        )
    }

    @Test
    fun findMatchesSupportsCaseSensitivityAndNonOverlappingSearch() {
        val sample = "integer count = 0;\nCOUNT = count + 1;\n// aaaa"

        val insensitive = LslScriptEditorLogic.findMatches(sample, "count", matchCase = false)
        assertEquals(listOf(8..12, 19..23, 27..31), insensitive)

        val sensitive = LslScriptEditorLogic.findMatches(sample, "count", matchCase = true)
        assertEquals(listOf(8..12, 27..31), sensitive)

        val nonOverlapping = LslScriptEditorLogic.findMatches(sample, "aa", matchCase = true)
        assertEquals(listOf(41..42, 43..44), nonOverlapping)

        assertTrue(LslScriptEditorLogic.findMatches(sample, "", matchCase = false).isEmpty())
        assertTrue(LslScriptEditorLogic.findMatches("", "count", matchCase = false).isEmpty())
    }

    @Test
    fun stepMatchIndexWrapsAroundAndFormatsCounter() {
        assertEquals(-1, LslScriptEditorLogic.stepMatchIndex(0, matchCount = 0, delta = 1))
        assertEquals("0 / 0", LslScriptEditorLogic.formatMatchCounter(-1, 0))
        assertEquals("0 / 0", LslScriptEditorLogic.formatMatchCounter(0, 0))

        assertEquals(1, LslScriptEditorLogic.stepMatchIndex(0, matchCount = 3, delta = 1))
        assertEquals(0, LslScriptEditorLogic.stepMatchIndex(2, matchCount = 3, delta = 1))
        assertEquals(2, LslScriptEditorLogic.stepMatchIndex(0, matchCount = 3, delta = -1))
        assertEquals(1, LslScriptEditorLogic.stepMatchIndex(2, matchCount = 3, delta = -1))

        assertEquals("1 / 3", LslScriptEditorLogic.formatMatchCounter(0, 3))
        assertEquals("3 / 3", LslScriptEditorLogic.formatMatchCounter(2, 3))
    }

    @Test
    fun replaceMatchUpdatesOnlyActiveMatchAndMarksSourceDirty() {
        val initial = "integer foo = 1;\nfoo = foo + 2;\n"
        val matches = LslScriptEditorLogic.findMatches(initial, "foo", matchCase = true)
        assertEquals(3, matches.size)

        val replaced = LslScriptEditorLogic.replaceMatch(initial, matches, activeIndex = 1, replacement = "bar")
        assertEquals(1, replaced.replacedCount)
        assertEquals("integer foo = 1;\nbar = foo + 2;\n", replaced.text)
        assertTrue(
            LslScriptEditorLogic.isDirty(
                hasLoadedSource = true,
                loadError = null,
                source = replaced.text,
                baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(initial),
            ),
        )

        val outOfBounds = LslScriptEditorLogic.replaceMatch(initial, matches, activeIndex = 99, replacement = "bar")
        assertEquals(0, outOfBounds.replacedCount)
        assertEquals(initial, outOfBounds.text)
    }

    @Test
    fun replaceAllReplacesEveryMatchRespectingCaseToggle() {
        val initial = "llSay(0, \"foo\");\n// FOO\nstring foo = \"bar\";"

        val sensitive = LslScriptEditorLogic.replaceAll(initial, "foo", "baz", matchCase = true)
        assertEquals(2, sensitive.replacedCount)
        assertEquals("llSay(0, \"baz\");\n// FOO\nstring baz = \"bar\";", sensitive.text)

        val insensitive = LslScriptEditorLogic.replaceAll(initial, "foo", "baz", matchCase = false)
        assertEquals(3, insensitive.replacedCount)
        assertEquals("llSay(0, \"baz\");\n// baz\nstring baz = \"bar\";", insensitive.text)

        // Replacement containing query does not loop infinitely
        val selfExpanding = LslScriptEditorLogic.replaceAll("x + x", "x", "xx", matchCase = true)
        assertEquals(2, selfExpanding.replacedCount)
        assertEquals("xx + xx", selfExpanding.text)

        val noMatch = LslScriptEditorLogic.replaceAll(initial, "missing", "baz", matchCase = false)
        assertEquals(0, noMatch.replacedCount)
        assertEquals(initial, noMatch.text)
    }

    @Test
    fun lineColToOffsetConvertsAndClampsSafelyAcrossLineEndings() {
        val unix = "line1\nline2\nline3"
        assertEquals(3, LslScriptEditorLogic.lineCount(unix))
        assertEquals(0, LslScriptEditorLogic.lineColToOffset(unix, line = 1, col = 1))
        assertEquals(0, LslScriptEditorLogic.lineColToOffset(unix, line = 0, col = 0))
        assertEquals(6, LslScriptEditorLogic.lineColToOffset(unix, line = 2, col = 1))
        assertEquals(8, LslScriptEditorLogic.lineColToOffset(unix, line = 2, col = 3))
        assertEquals(11, LslScriptEditorLogic.lineColToOffset(unix, line = 2, col = 99))
        assertEquals(12, LslScriptEditorLogic.lineColToOffset(unix, line = 999, col = 1))

        val crlf = "ab\r\ncd\r\n"
        assertEquals(3, LslScriptEditorLogic.lineCount(crlf))
        assertEquals(2, LslScriptEditorLogic.lineColToOffset(crlf, line = 1, col = 99))
        assertEquals(4, LslScriptEditorLogic.lineColToOffset(crlf, line = 2, col = 1))
        assertEquals(8, LslScriptEditorLogic.lineColToOffset(crlf, line = 3, col = 1))

        assertEquals(0, LslScriptEditorLogic.lineColToOffset("", line = 5, col = 3))
    }

    @Test
    fun parseCompileErrorLocationHandlesSecondLifeAndOpenSimFormats() {
        // 0-indexed Second Life LSL compiler coordinate clamps 0 -> 1 safely
        assertEquals(
            LslErrorLocation(line = 1, col = 15),
            LslScriptEditorLogic.parseCompileErrorLocation("(0, 15) : ERROR : Syntax error"),
        )
        assertEquals(
            LslErrorLocation(line = 1, col = 1),
            LslScriptEditorLogic.parseCompileErrorLocation("(0, 0) : ERROR : Unexpected EOF"),
        )
        // Standard 1-indexed Second Life / OpenSim coordinate
        assertEquals(
            LslErrorLocation(line = 12, col = 4),
            LslScriptEditorLogic.parseCompileErrorLocation("(12, 4) : Error CS1002: ; expected"),
        )
        assertEquals(
            LslErrorLocation(line = 42, col = 9),
            LslScriptEditorLogic.parseCompileErrorLocation("Line (42, 9): Name not defined within scope"),
        )
        // Word-based line/column diagnostics
        assertEquals(
            LslErrorLocation(line = 7, col = 3),
            LslScriptEditorLogic.parseCompileErrorLocation("Line 7, Column 3: Type mismatch"),
        )
        assertEquals(
            LslErrorLocation(line = 19, col = 1),
            LslScriptEditorLogic.parseCompileErrorLocation("Syntax error on line 19"),
        )
        // Generic non-positional errors remain non-clickable
        assertNull(LslScriptEditorLogic.parseCompileErrorLocation("Compilation failed"))
        assertNull(LslScriptEditorLogic.parseCompileErrorLocation("Script upload denied"))
    }

    @Test
    fun syntaxTransformationAppliesDistinctMatchHighlightsWithIdentityMapping() {
        val code = "llSay(0, \"hi\");\nllSay(0, \"bye\");"
        val matches = LslScriptEditorLogic.findMatches(code, "llSay", matchCase = true)
        val passiveColor = Color(0x55224466)
        val activeColor = Color(0x88FFAA00)

        val transformation = LslSyntaxTransformation(
            keywordColor = Color.Blue,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            matchRanges = matches,
            activeMatchIndex = 1,
            matchHighlightColor = passiveColor,
            activeMatchHighlightColor = activeColor,
        )

        val transformed = transformation.filter(AnnotatedString(code))
        assertEquals(code, transformed.text.text)
        assertEquals(OffsetMapping.Identity, transformed.offsetMapping)

        val bgSpans = transformed.text.spanStyles.filter { it.item.background != Color.Unspecified }
        assertEquals(2, bgSpans.size)
        assertEquals(passiveColor, bgSpans[0].item.background)
        assertEquals(matches[0].first, bgSpans[0].start)
        assertEquals(matches[0].last + 1, bgSpans[0].end)
        assertEquals(activeColor, bgSpans[1].item.background)
        assertEquals(matches[1].first, bgSpans[1].start)
        assertEquals(matches[1].last + 1, bgSpans[1].end)
    }

    @Test
    fun syntaxTransformationHighlightsAllLslTokenCategoriesAndIgnoresInsideCommentsAndStrings() {
        val code = """
            // default llSay "ignored"
            /* multi-line
               state_entry TRUE osTeleportAgent */
            integer count = 42;
            float pi = 3.14;
            string label = "escaped \"quote\" and \\ slash with default llSay";
            key k = NULL_KEY;
            vector v = <1, 2, 3>;
            rotation r = <0, 0, 0, 1>;
            list items = [TRUE, FALSE, 0xFF];
            default {
                state_entry() {
                    if (count > 0) {
                        llSay(0, label);
                        osGetGridName();
                    }
                    integer 0default_guard = 123llSay;
                    integer lloyd = os_var;
                }
            }
        """.trimIndent()

        val keywordColor = Color(0xFF112233)
        val eventColor = Color(0xFF223344)
        val builtinColor = Color(0xFF334455)
        val stringColor = Color(0xFF445566)
        val commentColor = Color(0xFF556677)

        val transformation = LslSyntaxTransformation(
            keywordColor = keywordColor,
            eventColor = eventColor,
            builtinColor = builtinColor,
            stringColor = stringColor,
            commentColor = commentColor,
        )

        val transformed = transformation.filter(AnnotatedString(code))
        assertEquals(code, transformed.text.text)
        assertEquals(OffsetMapping.Identity, transformed.offsetMapping)

        val spans = transformed.text.spanStyles
        fun tokensForColor(color: Color): List<String> = spans.filter { it.item.color == color }.map { transformed.text.subSequence(it.start, it.end).text }

        assertEquals(
            listOf(
                "// default llSay \"ignored\"",
                "/* multi-line\n   state_entry TRUE osTeleportAgent */",
            ),
            tokensForColor(commentColor),
        )
        assertEquals(
            listOf("\"escaped \\\"quote\\\" and \\\\ slash with default llSay\""),
            tokensForColor(stringColor),
        )
        assertEquals(
            listOf(
                "integer",
                "float",
                "string",
                "key",
                "NULL_KEY",
                "vector",
                "rotation",
                "list",
                "TRUE",
                "FALSE",
                "default",
                "if",
                "integer",
                "integer",
            ),
            tokensForColor(keywordColor),
        )
        assertEquals(listOf("state_entry"), tokensForColor(eventColor))
        assertEquals(listOf("llSay", "osGetGridName"), tokensForColor(builtinColor))

        // Keywords and events must keep SemiBold weight
        assertTrue(spans.filter { it.item.color == keywordColor }.all { it.item.fontWeight == FontWeight.SemiBold })
        assertTrue(spans.filter { it.item.color == eventColor }.all { it.item.fontWeight == FontWeight.SemiBold })

        // Reusable SpanStyle instances across tokens of the same category
        val keywordSpans = spans.filter { it.item.color == keywordColor }
        assertTrue(keywordSpans.size > 1)
        keywordSpans.forEach { assertSame(keywordSpans.first().item, it.item) }

        val builtinSpans = spans.filter { it.item.color == builtinColor }
        assertEquals(2, builtinSpans.size)
        assertSame(builtinSpans[0].item, builtinSpans[1].item)

        val commentSpans = spans.filter { it.item.color == commentColor }
        assertEquals(2, commentSpans.size)
        assertSame(commentSpans[0].item, commentSpans[1].item)
    }

    @Test
    fun syntaxTransformationHandlesLongStringsUnclosedConstructsAndOutOfBoundsMatches() {
        val transformation = LslSyntaxTransformation(
            keywordColor = Color.Blue,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            matchRanges = listOf(-5..2, 0..999_999),
            activeMatchIndex = 1,
            matchHighlightColor = Color(0x440000FF),
            activeMatchHighlightColor = Color(0x88FF0000),
        )

        // 8 KiB escaped string literal (previously caused StackOverflowError in STRING_REGEX)
        val longString = "string s = \"" + "a\\\"".repeat(2731) + "\";"
        assertTrue(longString.length > 8192)
        val longStringResult = transformation.filter(AnnotatedString(longString))
        val stringSpans = longStringResult.text.spanStyles.filter { it.item.color == Color.Green }
        assertEquals(1, stringSpans.size)
        assertEquals(11, stringSpans[0].start)
        assertEquals(longString.length - 1, stringSpans[0].end)

        // 16 KiB unclosed string literal (previously caused StackOverflowError in STRING_REGEX)
        val unclosedQuote = "string s = \"" + "x".repeat(16_384)
        assertTrue(unclosedQuote.length > 16_384)
        val unclosedQuoteResult = transformation.filter(AnnotatedString(unclosedQuote))
        val unclosedStringSpans = unclosedQuoteResult.text.spanStyles.filter { it.item.color == Color.Green }
        assertEquals(1, unclosedStringSpans.size)
        assertEquals(11, unclosedStringSpans[0].start)
        assertEquals(unclosedQuote.length, unclosedStringSpans[0].end)

        // Unclosed block comment and /*/ edge case
        val unclosedBlock = "/* unclosed default llSay"
        val unclosedBlockSpans = transformation.filter(AnnotatedString(unclosedBlock))
            .text.spanStyles.filter { it.item.color == Color.Gray }
        assertEquals(1, unclosedBlockSpans.size)
        assertEquals(0, unclosedBlockSpans[0].start)
        assertEquals(unclosedBlock.length, unclosedBlockSpans[0].end)

        val slashStarSlash = "/*/ still comment"
        val slashStarSlashSpans = transformation.filter(AnnotatedString(slashStarSlash))
            .text.spanStyles.filter { it.item.color == Color.Gray }
        assertEquals(1, slashStarSlashSpans.size)
        assertEquals(0, slashStarSlashSpans[0].start)
        assertEquals(slashStarSlash.length, slashStarSlashSpans[0].end)

        // Trailing backslash in unclosed string literal does not overflow bounds
        val trailingEscape = "\"abc\\"
        val trailingEscapeSpans = transformation.filter(AnnotatedString(trailingEscape))
            .text.spanStyles.filter { it.item.color == Color.Green }
        assertEquals(1, trailingEscapeSpans.size)
        assertEquals(0, trailingEscapeSpans[0].start)
        assertEquals(trailingEscape.length, trailingEscapeSpans[0].end)

        // Out-of-bounds matchRanges clamp cleanly to 0..raw.length
        val bgSpans = unclosedBlock.let {
            transformation.filter(AnnotatedString(it)).text.spanStyles.filter { span ->
                span.item.background != Color.Unspecified
            }
        }
        assertEquals(2, bgSpans.size)
        assertEquals(0, bgSpans[0].start)
        assertEquals(3, bgSpans[0].end)
        assertEquals(0, bgSpans[1].start)
        assertEquals(unclosedBlock.length, bgSpans[1].end)
    }

    @Test
    fun syntaxSpanCacheSkipsRelexingAcrossSearchNavigationAndRelexesOnEditOrColorChange() {
        val code = "default { state_entry() { llSay(0, \"hello\"); llSay(0, \"world\"); } }"
        val matches = LslScriptEditorLogic.findMatches(code, "llSay", matchCase = true)
        val cache = LslSyntaxSpanCache()
        val passiveColor = Color(0x44224466)
        val activeColor = Color(0x88FFAA00)

        val step0 = LslSyntaxTransformation(
            keywordColor = Color.Blue,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            matchRanges = matches,
            activeMatchIndex = 0,
            matchHighlightColor = passiveColor,
            activeMatchHighlightColor = activeColor,
            syntaxCache = cache,
        )
        val out0 = step0.filter(AnnotatedString(code))
        assertEquals(1, cache.lexCount)

        // Stepping to next search match creates a new transformation sharing the cache -> zero re-lex
        val step1 = LslSyntaxTransformation(
            keywordColor = Color.Blue,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            matchRanges = matches,
            activeMatchIndex = 1,
            matchHighlightColor = passiveColor,
            activeMatchHighlightColor = activeColor,
            syntaxCache = cache,
        )
        val out1 = step1.filter(AnnotatedString(code))
        assertEquals(1, cache.lexCount)

        // Active match background moved from match 0 to match 1
        val bg0 = out0.text.spanStyles.filter { it.item.background != Color.Unspecified }
        val bg1 = out1.text.spanStyles.filter { it.item.background != Color.Unspecified }
        assertEquals(activeColor, bg0[0].item.background)
        assertEquals(passiveColor, bg0[1].item.background)
        assertEquals(passiveColor, bg1[0].item.background)
        assertEquals(activeColor, bg1[1].item.background)

        // Clearing search highlights also hits cache
        val noSearch = LslSyntaxTransformation(
            keywordColor = Color.Blue,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            syntaxCache = cache,
        )
        val _ = noSearch.filter(AnnotatedString(code))
        assertEquals(1, cache.lexCount)

        // Editing script text triggers a single re-lex
        val _ = noSearch.filter(AnnotatedString("$code\n// edited"))
        assertEquals(2, cache.lexCount)

        // Changing a syntax color triggers a single re-lex
        val themeChanged = LslSyntaxTransformation(
            keywordColor = Color.Red,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            syntaxCache = cache,
        )
        val _ = themeChanged.filter(AnnotatedString("$code\n// edited"))
        assertEquals(3, cache.lexCount)
    }

    @Test
    fun syntaxTransformationImplementsValueEqualsAndHashCode() {
        val matches = listOf(0..4, 10..14)
        val a = LslSyntaxTransformation(
            keywordColor = Color.Blue,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            matchRanges = matches,
            activeMatchIndex = 0,
            matchHighlightColor = Color.Yellow,
            activeMatchHighlightColor = Color.Red,
            syntaxCache = LslSyntaxSpanCache(),
        )
        val b = LslSyntaxTransformation(
            keywordColor = Color.Blue,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            matchRanges = listOf(0..4, 10..14),
            activeMatchIndex = 0,
            matchHighlightColor = Color.Yellow,
            activeMatchHighlightColor = Color.Red,
            syntaxCache = LslSyntaxSpanCache(),
        )
        val differentActiveIndex = LslSyntaxTransformation(
            keywordColor = Color.Blue,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            matchRanges = matches,
            activeMatchIndex = 1,
            matchHighlightColor = Color.Yellow,
            activeMatchHighlightColor = Color.Red,
        )
        val differentColor = LslSyntaxTransformation(
            keywordColor = Color.Black,
            eventColor = Color.Cyan,
            builtinColor = Color.Magenta,
            stringColor = Color.Green,
            commentColor = Color.Gray,
            matchRanges = matches,
            activeMatchIndex = 0,
            matchHighlightColor = Color.Yellow,
            activeMatchHighlightColor = Color.Red,
        )

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, differentActiveIndex)
        assertNotEquals(a, differentColor)
    }

    @Test
    fun listenSnippetsDefaultToOwnerFilteredListenersAndQuickFixPatchesExactSpan() {
        val lslListen = LslScriptEditorLogic.LSL_SNIPPETS.first { it.id == "lsl_listen_call" }
        assertEquals("llListen(0, \"\", llGetOwner(), \"\");", lslListen.body)
        assertTrue(ScriptOfflineLinter.lint(lslListen.body, ScriptLanguage.LSL).isEmpty())

        val sluaListen = LslScriptEditorLogic.SLUA_SNIPPETS.first { it.id == "slua_listen_call" }
        assertEquals("ll.Listen(0, \"\", ll.GetOwner(), \"\")", sluaListen.body)
        assertTrue(ScriptOfflineLinter.lint(sluaListen.body, ScriptLanguage.SLUA).isEmpty())

        val source = "default { state_entry() { llSetTimerEvent(0.2); } }"
        val diag = ScriptOfflineLinter.lint(source, ScriptLanguage.LSL).single()
        val quickFix = diag.quickFix
        assertNotNull(quickFix)
        val patched = LslScriptEditorLogic.applyQuickFix(TextFieldValue(source), quickFix!!)
        assertNotNull(patched)
        assertEquals("default { state_entry() { llSetTimerEvent(1.0); } }", patched!!.text)
        assertTrue(ScriptOfflineLinter.lint(patched.text, ScriptLanguage.LSL).isEmpty())
    }

    @Test
    fun shouldUseTwoColumnScriptEditorLayoutMatchesTabletAndCompactBreakpoints() {
        // Adaptive dialog spec twoColumn = true with non-compact body height enables two-column mode
        assertTrue(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = true, availableHeight = 520.dp))
        assertTrue(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = true, availableHeight = 280.dp))
        assertTrue(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = true, availableHeight = Dp.Unspecified))

        // Adaptive dialog spec twoColumn = false stays single-column
        assertFalse(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = false, availableHeight = 540.dp))

        // Compact body heights (< 280.dp, e.g. IME-reduced) stay single-column even when twoColumn = true
        assertFalse(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = true, availableHeight = 279.dp))
        assertFalse(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = true, availableHeight = 200.dp))

        // Host unified scroll stays single-column even when twoColumn = true
        assertFalse(
            shouldUseTwoColumnScriptEditorLayout(
                adaptiveDialogTwoColumn = true,
                availableHeight = 540.dp,
                hostUnifiedScroll = true,
            ),
        )

        // CREATIVE_STUDIO archetype bounds resolve to 720.dp on tablets, 860.dp on desktop, 680.dp max height,
        // enable twoColumn on tablet/desktop, and clamp twoColumn to false on phone, compact-height viewports
        // (< 480.dp), and narrow foldable safe panes (< 600.dp).
        val phoneSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 390.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 844.dp,
        )
        assertFalse(phoneSpec.twoColumn)
        assertFalse(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = phoneSpec.twoColumn, availableHeight = 540.dp))

        val tabletSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 900.dp,
        )
        assertEquals(ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP, tabletSpec.maxWidth)
        assertEquals(ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP, tabletSpec.maxHeight)
        assertFalse(tabletSpec.applyReadingMeasure)
        assertTrue(tabletSpec.twoColumn)
        assertTrue(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = tabletSpec.twoColumn, availableHeight = 540.dp))

        val desktopSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
        )
        assertEquals(ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP, desktopSpec.maxWidth)
        assertEquals(ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP, desktopSpec.maxHeight)
        assertTrue(desktopSpec.twoColumn)
        assertTrue(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = desktopSpec.twoColumn, availableHeight = 560.dp))

        val compactHeightSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 420.dp,
        )
        assertFalse(compactHeightSpec.twoColumn)
        assertFalse(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = compactHeightSpec.twoColumn, availableHeight = 320.dp))

        val narrowFoldableSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 900.dp,
            safePaneWidthDp = 410.dp,
        )
        assertFalse(narrowFoldableSpec.twoColumn)
        assertFalse(shouldUseTwoColumnScriptEditorLayout(adaptiveDialogTwoColumn = narrowFoldableSpec.twoColumn, availableHeight = 540.dp))
    }
}
