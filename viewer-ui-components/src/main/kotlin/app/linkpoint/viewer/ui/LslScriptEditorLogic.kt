package app.linkpoint.viewer.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorDiagnosticCode
import app.linkpoint.core.lsl.LslPreprocessorDiagnosticSeverity
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintQuickFix
import app.linkpoint.core.script.ScriptLintQuickFixKind
import app.linkpoint.core.script.ScriptLintReason
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptOfflineLinter
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import java.util.UUID
import app.linkpoint.viewer.host.ViewerResourceBridge

enum class LslEditorDismissAction {
    DISMISS,
    CONFIRM_DISCARD,
    BLOCK,
}

enum class LslScriptLoadMode {
    /** Explicitly created brand-new script item; seed with DEFAULT_LSL_SOURCE. */
    NEW_SCRIPT_TEMPLATE,

    /** Non-modifiable task script; do not fetch source or inject boilerplate. */
    TASK_RESTRICTED_READ_ONLY,

    /** Existing script with a concrete non-zero asset UUID; fetch via ViewerAsset. */
    VIEWER_ASSET,

    /** Existing modifiable task script with a masked asset UUID; fetch via UDP SIM_INV_ITEM transfer. */
    TASK_TRANSFER,

    /** Existing non-task script whose asset UUID is missing/masked; fail closed without boilerplate. */
    MISSING_ASSET_ERROR,
}

data class LslErrorLocation(
    val line: Int,
    val col: Int,
)

data class LslReplaceResult(
    val text: String,
    val cursorOffset: Int,
    val replacedCount: Int,
)

data class ScriptSnippet(
    val id: String,
    val label: String,
    val body: String,
)

data class ScriptEditHistoryLimits(
    val maxEntries: Int,
    val maxTotalBytes: Int,
)

data class RestoredScriptSource(
    val source: String,
    val hasLoadedSource: Boolean,
)

/**
 * Bounded undo/redo history for cursor-aware [TextFieldValue] edits (typing, symbol insertion,
 * indentation, snippet insertion, and Find & Replace operations) with device-tier byte caps,
 * rapid single-character typing coalescing, and memory-trim pruning.
 */
class ScriptEditHistory(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxTotalBytes: Int = DEFAULT_MAX_TOTAL_BYTES,
    private val coalesceWindowMs: Long = DEFAULT_COALESCE_WINDOW_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private enum class EditKind {
        NONE,
        INSERT,
        DELETE,
    }

    private var maxEntriesLimit: Int = maxEntries.coerceAtLeast(1)
    private var maxTotalBytesLimit: Int = maxTotalBytes.coerceAtLeast(0)
    private val undoStack = ArrayDeque<TextFieldValue>()
    private val redoStack = ArrayDeque<TextFieldValue>()
    private var totalRetainedBytes: Int = 0
    private var lastEditKind: EditKind = EditKind.NONE
    private var lastEditCursor: Int = -1
    private var lastEditTimestampMs: Long = Long.MIN_VALUE

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoDepth: Int get() = undoStack.size
    val redoDepth: Int get() = redoStack.size
    val retainedBytes: Int get() = totalRetainedBytes
    val maxEntries: Int get() = maxEntriesLimit
    val maxTotalBytes: Int get() = maxTotalBytesLimit

    fun record(
        previous: TextFieldValue,
        next: TextFieldValue,
        coalesce: Boolean = true,
        timestampMs: Long = clockMs(),
    ) {
        if (previous.text == next.text) return
        clearRedoStack()

        val editKind = classifySingleCharEdit(previous, next)
        val withinWindow = timestampMs >= lastEditTimestampMs &&
            (timestampMs - lastEditTimestampMs) <= coalesceWindowMs
        if (coalesce &&
            editKind != EditKind.NONE &&
            undoStack.isNotEmpty() &&
            lastEditKind == editKind &&
            previous.selection.start == lastEditCursor &&
            withinWindow
        ) {
            lastEditCursor = next.selection.start
            lastEditTimestampMs = timestampMs
            return
        }

        undoStack.addLast(previous)
        totalRetainedBytes += estimateEntryBytes(previous)
        if (coalesce && editKind != EditKind.NONE) {
            lastEditKind = editKind
            lastEditCursor = next.selection.start
            lastEditTimestampMs = timestampMs
        } else {
            resetCoalescing()
        }
        val _ = evictToBudget(preferRedoFirst = true)
    }

    fun undo(current: TextFieldValue): TextFieldValue? {
        if (undoStack.isEmpty()) return null
        resetCoalescing()
        val restored = undoStack.removeLast()
        totalRetainedBytes = (totalRetainedBytes - estimateEntryBytes(restored)).coerceAtLeast(0)
        redoStack.addLast(current)
        totalRetainedBytes += estimateEntryBytes(current)
        val _ = evictToBudget(preferRedoFirst = false)
        return restored
    }

    fun redo(current: TextFieldValue): TextFieldValue? {
        if (redoStack.isEmpty()) return null
        resetCoalescing()
        val restored = redoStack.removeLast()
        totalRetainedBytes = (totalRetainedBytes - estimateEntryBytes(restored)).coerceAtLeast(0)
        undoStack.addLast(current)
        totalRetainedBytes += estimateEntryBytes(current)
        val _ = evictToBudget(preferRedoFirst = true)
        return restored
    }

    /**
     * Prunes retained snapshots in response to a system memory trim event.
     *
     * - Under normal trim (`aggressive = false`), clears `redoStack` and prunes `undoStack`
     *   to at most half of its current entries and half of `maxTotalBytes`.
     * - Under aggressive trim (`aggressive = true`), drops all remaining non-essential snapshots.
     *
     * Returns the number of evicted snapshots.
     */
    fun trim(aggressive: Boolean): Int {
        resetCoalescing()
        var evicted = clearRedoStack()
        if (aggressive) {
            evicted += undoStack.size
            undoStack.clear()
            totalRetainedBytes = 0
            return evicted
        }
        if (undoStack.isEmpty()) return evicted
        val targetEntries = (undoStack.size / 2)
            .coerceAtLeast(1)
            .coerceAtMost((maxEntriesLimit / 2).coerceAtLeast(1))
        val targetBytes = maxTotalBytesLimit / 2
        while (undoStack.size > targetEntries || (totalRetainedBytes > targetBytes && undoStack.isNotEmpty())) {
            removeOldestUndo()
            evicted += 1
        }
        return evicted
    }

    fun applyDeviceTier(tier: DeviceTier): Int {
        val limits = limitsFor(tier)
        maxEntriesLimit = limits.maxEntries.coerceAtLeast(1)
        maxTotalBytesLimit = limits.maxTotalBytes.coerceAtLeast(0)
        val evicted = evictToBudget(preferRedoFirst = true)
        if (evicted > 0) {
            resetCoalescing()
        }
        return evicted
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        totalRetainedBytes = 0
        resetCoalescing()
    }

    private fun clearRedoStack(): Int {
        val removed = redoStack.size
        if (removed == 0) return 0
        for (entry in redoStack) {
            totalRetainedBytes = (totalRetainedBytes - estimateEntryBytes(entry)).coerceAtLeast(0)
        }
        redoStack.clear()
        return removed
    }

    private fun evictToBudget(preferRedoFirst: Boolean): Int {
        var evicted = 0
        while (undoStack.size > maxEntriesLimit) {
            removeOldestUndo()
            evicted += 1
        }
        while (redoStack.size > maxEntriesLimit) {
            removeOldestRedo()
            evicted += 1
        }
        while (totalRetainedBytes > maxTotalBytesLimit) {
            if (preferRedoFirst && redoStack.isNotEmpty()) {
                removeOldestRedo()
                evicted += 1
            } else if (undoStack.isNotEmpty()) {
                removeOldestUndo()
                evicted += 1
            } else if (redoStack.isNotEmpty()) {
                removeOldestRedo()
                evicted += 1
            } else {
                break
            }
        }
        return evicted
    }

    private fun removeOldestUndo() {
        val removed = undoStack.removeFirst()
        totalRetainedBytes = (totalRetainedBytes - estimateEntryBytes(removed)).coerceAtLeast(0)
    }

    private fun removeOldestRedo() {
        val removed = redoStack.removeFirst()
        totalRetainedBytes = (totalRetainedBytes - estimateEntryBytes(removed)).coerceAtLeast(0)
    }

    private fun resetCoalescing() {
        lastEditKind = EditKind.NONE
        lastEditCursor = -1
        lastEditTimestampMs = Long.MIN_VALUE
    }

    private fun classifySingleCharEdit(previous: TextFieldValue, next: TextFieldValue): EditKind {
        if (!previous.selection.collapsed || !next.selection.collapsed) return EditKind.NONE
        val delta = next.text.length - previous.text.length
        return when (delta) {
            1 -> {
                val insertPos = previous.selection.start
                if (next.selection.start == insertPos + 1 &&
                    insertPos in next.text.indices &&
                    next.text[insertPos] != '\n'
                ) {
                    EditKind.INSERT
                } else {
                    EditKind.NONE
                }
            }

            -1 -> {
                val prevCursor = previous.selection.start
                val nextCursor = next.selection.start
                if (nextCursor == prevCursor - 1 || nextCursor == prevCursor) {
                    EditKind.DELETE
                } else {
                    EditKind.NONE
                }
            }

            else -> EditKind.NONE
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 100
        const val DEFAULT_MAX_TOTAL_BYTES = 6 * 1024 * 1024
        const val CONSTRAINED_MAX_ENTRIES = 30
        const val CONSTRAINED_MAX_TOTAL_BYTES = 1 * 1024 * 1024
        const val STANDARD_MAX_ENTRIES = 60
        const val STANDARD_MAX_TOTAL_BYTES = 3 * 1024 * 1024
        const val HIGH_END_MAX_ENTRIES = DEFAULT_MAX_ENTRIES
        const val HIGH_END_MAX_TOTAL_BYTES = DEFAULT_MAX_TOTAL_BYTES
        const val DEFAULT_COALESCE_WINDOW_MS = 750L

        fun limitsFor(tier: DeviceTier): ScriptEditHistoryLimits = when (tier) {
            DeviceTier.CONSTRAINED -> ScriptEditHistoryLimits(
                maxEntries = CONSTRAINED_MAX_ENTRIES,
                maxTotalBytes = CONSTRAINED_MAX_TOTAL_BYTES,
            )

            DeviceTier.STANDARD -> ScriptEditHistoryLimits(
                maxEntries = STANDARD_MAX_ENTRIES,
                maxTotalBytes = STANDARD_MAX_TOTAL_BYTES,
            )

            DeviceTier.HIGH_END -> ScriptEditHistoryLimits(
                maxEntries = HIGH_END_MAX_ENTRIES,
                maxTotalBytes = HIGH_END_MAX_TOTAL_BYTES,
            )
        }

        fun forDeviceTier(
            tier: DeviceTier,
            coalesceWindowMs: Long = DEFAULT_COALESCE_WINDOW_MS,
            clockMs: () -> Long = System::currentTimeMillis,
        ): ScriptEditHistory {
            val limits = limitsFor(tier)
            return ScriptEditHistory(
                maxEntries = limits.maxEntries,
                maxTotalBytes = limits.maxTotalBytes,
                coalesceWindowMs = coalesceWindowMs,
                clockMs = clockMs,
            )
        }

        internal fun estimateEntryBytes(value: TextFieldValue): Int = value.text.length * 2
    }
}

object LslScriptEditorLogic {
    const val DEFAULT_LSL_SOURCE =
        "// New LSL Script\ndefault\n{\n    state_entry()\n    {\n        llSay(0, \"Hello, Avatar!\");\n    }\n}\n"

    const val DEFAULT_SLUA_SOURCE =
        "-- New SLua Script\nlocal function onTouch(detected)\n    ll.Say(0, \"Hello, \" .. ll.DetectedName(0) .. \"!\")\nend\n\nLLEvents.on(\"touch_start\", onTouch)\nll.Say(0, \"Hello, Avatar!\")\n"

    val SYMBOL_BAR_KEYS: List<String> = listOf(
        "{", "}", "(", ")", "[", "]", "\"", "'", ":", ";", "=", "==", "~=", "->", "--", "..",
    )

    val LSL_SNIPPETS: List<ScriptSnippet> = listOf(
        ScriptSnippet(
            id = "lsl_state_entry",
            label = "state_entry() { ... }",
            body = "state_entry()\n{\n    llSay(0, \"Ready\");\n}\n",
        ),
        ScriptSnippet(
            id = "lsl_touch_start",
            label = "touch_start(integer n)",
            body = "touch_start(integer total_number)\n{\n    llSay(0, \"Touched by \" + llDetectedName(0));\n}\n",
        ),
        ScriptSnippet(
            id = "lsl_listen",
            label = "listen(ch, name, id, msg)",
            body = "listen(integer channel, string name, key id, string message)\n{\n    llOwnerSay(name + \": \" + message);\n}\n",
        ),
        ScriptSnippet(
            id = "lsl_timer",
            label = "timer() { ... }",
            body = "timer()\n{\n    llSetTimerEvent(0.0);\n}\n",
        ),
        ScriptSnippet(
            id = "lsl_say",
            label = "llSay(0, \"...\");",
            body = "llSay(0, \"Hello\");",
        ),
        ScriptSnippet(
            id = "lsl_owner_say",
            label = "llOwnerSay(\"...\");",
            body = "llOwnerSay(\"Debug\");",
        ),
        ScriptSnippet(
            id = "lsl_listen_call",
            label = "llListen(0, \"\", llGetOwner(), \"\");",
            body = "llListen(0, \"\", llGetOwner(), \"\");",
        ),
    )

    val SLUA_SNIPPETS: List<ScriptSnippet> = listOf(
        ScriptSnippet(
            id = "slua_touch_start",
            label = "LLEvents.on(\"touch_start\", ...)",
            body = "LLEvents.on(\"touch_start\", function(detected)\n    ll.Say(0, \"Touched by \" .. ll.DetectedName(0))\nend)\n",
        ),
        ScriptSnippet(
            id = "slua_listen",
            label = "LLEvents.on(\"listen\", ...)",
            body = "LLEvents.on(\"listen\", function(channel, name, id, message)\n    ll.OwnerSay(name .. \": \" .. message)\nend)\n",
        ),
        ScriptSnippet(
            id = "slua_timer",
            label = "LLTimers.every(1.0, ...)",
            body = "LLTimers.every(1.0, function()\n    ll.OwnerSay(\"Tick\")\nend)\n",
        ),
        ScriptSnippet(
            id = "slua_local_fn",
            label = "local function name()",
            body = "local function handleEvent()\n    \nend\n",
        ),
        ScriptSnippet(
            id = "slua_say",
            label = "ll.Say(0, \"...\")",
            body = "ll.Say(0, \"Hello\")",
        ),
        ScriptSnippet(
            id = "slua_owner_say",
            label = "ll.OwnerSay(\"...\")",
            body = "ll.OwnerSay(\"Debug\")",
        ),
        ScriptSnippet(
            id = "slua_listen_call",
            label = "ll.Listen(0, \"\", ll.GetOwner(), \"\")",
            body = "ll.Listen(0, \"\", ll.GetOwner(), \"\")",
        ),
    )

    fun defaultSourceFor(target: ScriptTarget): String = when (target.language) {
        ScriptLanguage.SLUA -> DEFAULT_SLUA_SOURCE
        ScriptLanguage.LSL -> DEFAULT_LSL_SOURCE
    }

    fun isStarterTemplate(source: String): Boolean = source == DEFAULT_LSL_SOURCE || source == DEFAULT_SLUA_SOURCE

    fun snippetsFor(language: ScriptLanguage): List<ScriptSnippet> = when (language) {
        ScriptLanguage.SLUA -> SLUA_SNIPPETS
        ScriptLanguage.LSL -> LSL_SNIPPETS
    }

    /**
     * Infer the most likely [ScriptTarget] from filename extension or source syntax markers while
     * honoring [supportsSlua] and [fallback].
     */
    fun detectLikelyTarget(
        source: String,
        scriptName: String = "",
        supportsSlua: Boolean = false,
        fallback: ScriptTarget = ScriptTarget.MONO,
    ): ScriptTarget {
        val lowerName = scriptName.lowercase()
        val hasSluaExt = lowerName.endsWith(".luau") || lowerName.endsWith(".slua")
        val hasLslExt = lowerName.endsWith(".lsl")
        if (hasLslExt) return if (fallback.language == ScriptLanguage.LSL) fallback else ScriptTarget.MONO
        val looksLikeSlua = hasSluaExt || (
            !source.contains("state_entry") &&
                (
                    source.contains("ll.") ||
                        source.contains("LLEvents.") ||
                        source.contains("LLTimers.") ||
                        (source.contains("local ") && source.contains("end"))
                    )
            )
        if (looksLikeSlua && supportsSlua) return ScriptTarget.SLUA
        return if (!supportsSlua && fallback == ScriptTarget.SLUA) ScriptTarget.MONO else fallback
    }

    /** Insert [insertion] at the active cursor or replace the active selection in [current]. */
    fun insertAtCursor(current: TextFieldValue, insertion: String): TextFieldValue {
        val text = current.text
        val start = minOf(current.selection.start, current.selection.end).coerceIn(0, text.length)
        val end = maxOf(current.selection.start, current.selection.end).coerceIn(start, text.length)
        val updated = buildString(text.length - (end - start) + insertion.length) {
            append(text, 0, start)
            append(insertion)
            append(text, end, text.length)
        }
        val newCursor = start + insertion.length
        return TextFieldValue(text = updated, selection = TextRange(newCursor))
    }

    /**
     * Applies a verified [ScriptLintQuickFix] span replacement to [current] and places the cursor
     * at the end of the replacement text, or returns `null` if the span is out of bounds.
     */
    fun applyQuickFix(current: TextFieldValue, quickFix: ScriptLintQuickFix): TextFieldValue? {
        val updated = ScriptOfflineLinter.applyQuickFix(current.text, quickFix) ?: return null
        val newCursor = (quickFix.startOffset + quickFix.replacement.length).coerceIn(0, updated.length)
        return TextFieldValue(text = updated, selection = TextRange(newCursor))
    }

    /** Indent the current line(s) covered by [current]'s selection by [spaces] spaces. */
    fun indentSelection(current: TextFieldValue, spaces: Int = 4): TextFieldValue {
        val pad = " ".repeat(spaces.coerceAtLeast(1))
        val text = current.text
        val start = minOf(current.selection.start, current.selection.end).coerceIn(0, text.length)
        val end = maxOf(current.selection.start, current.selection.end).coerceIn(start, text.length)
        if (start == end) {
            return insertAtCursor(current, pad)
        }
        val lineStart = text.lastIndexOf('\n', startIndex = (start - 1).coerceAtLeast(0)).let {
            if (it < 0) 0 else it + 1
        }
        val selectedBlock = text.substring(lineStart, end)
        val lines = selectedBlock.split('\n')
        val indented = lines.joinToString("\n") { "$pad$it" }
        val updated = buildString(text.length + lines.size * pad.length) {
            append(text, 0, lineStart)
            append(indented)
            append(text, end, text.length)
        }
        return TextFieldValue(
            text = updated,
            selection = TextRange(start + pad.length, end + lines.size * pad.length),
        )
    }

    /** Outdent the current line(s) covered by [current]'s selection by up to [spaces] leading spaces or a tab. */
    fun outdentSelection(current: TextFieldValue, spaces: Int = 4): TextFieldValue {
        val text = current.text
        val start = minOf(current.selection.start, current.selection.end).coerceIn(0, text.length)
        val end = maxOf(current.selection.start, current.selection.end).coerceIn(start, text.length)
        val lineStart = text.lastIndexOf('\n', startIndex = (start - 1).coerceAtLeast(0)).let {
            if (it < 0) 0 else it + 1
        }
        val blockEnd = if (start == end) {
            text.indexOf('\n', startIndex = start).let { if (it < 0) text.length else it }
        } else {
            end
        }
        val block = text.substring(lineStart, blockEnd)
        val lines = block.split('\n')
        var totalRemoved = 0
        var firstLineRemoved = 0
        val outdented = lines.mapIndexed { idx, line ->
            val removeCount = when {
                line.startsWith("\t") -> 1
                else -> line.take(spaces.coerceAtLeast(1)).takeWhile { it == ' ' }.length
            }
            if (idx == 0) firstLineRemoved = removeCount
            totalRemoved += removeCount
            line.drop(removeCount)
        }.joinToString("\n")
        if (totalRemoved == 0) return current
        val updated = buildString(text.length - totalRemoved) {
            append(text, 0, lineStart)
            append(outdented)
            append(text, blockEnd, text.length)
        }
        val newStart = (start - firstLineRemoved).coerceAtLeast(lineStart)
        val newEnd = if (start == end) {
            newStart
        } else {
            (end - totalRemoved).coerceAtLeast(newStart)
        }
        return TextFieldValue(text = updated, selection = TextRange(newStart, newEnd))
    }

    private val PAREN_LINE_COL_REGEX = Regex("""\(\s*(\d+)\s*,\s*(\d+)\s*\)""")
    private val WORD_LINE_COL_REGEX = Regex("""\bline\s+(\d+)\s*[:,]\s*(?:col(?:umn)?\s*)?(\d+)\b""", RegexOption.IGNORE_CASE)
    private val WORD_LINE_ONLY_REGEX = Regex("""\bline\s+(\d+)\b""", RegexOption.IGNORE_CASE)
    private val LUAU_CHUNK_LINE_COL_REGEX = Regex("""(?:\[string\s+"[^"]*"\]|[\w./-]+\.(?:luau|slua|lua)):(\d+)(?::(\d+))?:""")

    fun canSave(
        saving: Boolean,
        loading: Boolean,
        loadError: String?,
        hasLoadedSource: Boolean = true,
        readOnly: Boolean = false,
    ): Boolean = !readOnly && hasLoadedSource && !saving && !loading && loadError == null

    const val INLINE_SAVEABLE_SOURCE_MAX_CHARS: Int = 16 * 1024

    fun sourceFingerprint(source: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
        return "${source.length}:${digest.toHexString()}"
    }

    fun matchesFingerprint(source: String, fingerprint: String): Boolean {
        val separatorIndex = fingerprint.indexOf(':')
        if (separatorIndex <= 0) return false
        val expectedLength = fingerprint.substring(0, separatorIndex).toIntOrNull() ?: return false
        if (source.length != expectedLength) return false
        return sourceFingerprint(source) == fingerprint
    }

    fun resolveRestoredSource(
        hasLoadedSource: Boolean,
        savedInlineSource: String,
        savedDraftToken: String?,
        sessionDraft: String?,
    ): RestoredScriptSource {
        if (!hasLoadedSource) {
            return RestoredScriptSource(source = "", hasLoadedSource = false)
        }
        if (savedDraftToken != null) {
            return if (sessionDraft != null) {
                RestoredScriptSource(source = sessionDraft, hasLoadedSource = true)
            } else {
                RestoredScriptSource(source = "", hasLoadedSource = false)
            }
        }
        return RestoredScriptSource(source = savedInlineSource, hasLoadedSource = true)
    }

    fun isDirty(
        hasLoadedSource: Boolean,
        loadError: String?,
        source: String,
        baselineFingerprint: String,
    ): Boolean = hasLoadedSource && loadError == null && !matchesFingerprint(source, baselineFingerprint)

    fun dismissAction(saving: Boolean, isDirty: Boolean): LslEditorDismissAction = when {
        saving -> LslEditorDismissAction.BLOCK
        isDirty -> LslEditorDismissAction.CONFIRM_DISCARD
        else -> LslEditorDismissAction.DISMISS
    }

    fun shouldFetchSource(hasLoadedSource: Boolean, loadAttempt: Int): Boolean = !hasLoadedSource || loadAttempt > 0

    // Null/blank/invisible/default-avatar/BoM sentinel asset IDs name no
    // readable script asset:
    // task scripts must load via task transfer, never a ViewerAsset fetch.
    fun isMaskedOrMissingAssetId(assetId: UUID?): Boolean = assetId == null ||
        (assetId.mostSignificantBits == 0L && assetId.leastSignificantBits == 0L) ||
        assetId == FaceAppearance.BLANK_ID ||
        AvatarTextureSlots.isInvisibleTexture(assetId) ||
        assetId == AvatarTextureSlots.IMG_DEFAULT_AVATAR ||
        AvatarTextureSlots.isBomSentinel(assetId)

    fun resolveLoadMode(
        isTaskScript: Boolean,
        assetId: UUID?,
        isNewScript: Boolean = false,
        readOnly: Boolean = false,
    ): LslScriptLoadMode = when {
        isNewScript && !readOnly -> LslScriptLoadMode.NEW_SCRIPT_TEMPLATE
        isTaskScript && readOnly -> LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY
        !isMaskedOrMissingAssetId(assetId) -> LslScriptLoadMode.VIEWER_ASSET
        isTaskScript -> LslScriptLoadMode.TASK_TRANSFER
        else -> LslScriptLoadMode.MISSING_ASSET_ERROR
    }

    fun findMatches(source: String, query: String, matchCase: Boolean = false): List<IntRange> {
        if (query.isEmpty() || source.isEmpty()) return emptyList()
        val matches = mutableListOf<IntRange>()
        var startIndex = 0
        while (startIndex <= source.length - query.length) {
            val found = source.indexOf(query, startIndex = startIndex, ignoreCase = !matchCase)
            if (found < 0) break
            matches.add(found until (found + query.length))
            startIndex = found + query.length
        }
        return matches
    }

    fun stepMatchIndex(currentIndex: Int, matchCount: Int, delta: Int): Int {
        if (matchCount <= 0) return -1
        if (currentIndex !in 0 until matchCount) {
            return if (delta >= 0) 0 else matchCount - 1
        }
        return Math.floorMod(currentIndex + delta, matchCount)
    }

    fun formatMatchCounter(activeIndex: Int, matchCount: Int): String = if (matchCount <= 0 || activeIndex !in 0 until matchCount) {
        "0 / 0"
    } else {
        "${activeIndex + 1} / $matchCount"
    }

    fun replaceMatch(
        source: String,
        matches: List<IntRange>,
        activeIndex: Int,
        replacement: String,
    ): LslReplaceResult {
        if (activeIndex !in matches.indices) {
            return LslReplaceResult(text = source, cursorOffset = 0, replacedCount = 0)
        }
        val range = matches[activeIndex]
        if (range.first < 0 || range.last >= source.length || range.first > range.last) {
            return LslReplaceResult(text = source, cursorOffset = 0, replacedCount = 0)
        }
        val updated = buildString(source.length - (range.last - range.first + 1) + replacement.length) {
            append(source, 0, range.first)
            append(replacement)
            append(source, range.last + 1, source.length)
        }
        return LslReplaceResult(
            text = updated,
            cursorOffset = range.first + replacement.length,
            replacedCount = 1,
        )
    }

    fun replaceAll(
        source: String,
        query: String,
        replacement: String,
        matchCase: Boolean = false,
    ): LslReplaceResult {
        val matches = findMatches(source, query, matchCase)
        if (matches.isEmpty()) {
            return LslReplaceResult(text = source, cursorOffset = 0, replacedCount = 0)
        }
        val sb = StringBuilder(source.length)
        var cursor = 0
        var lastCursor = 0
        for (range in matches) {
            sb.append(source, cursor, range.first)
            sb.append(replacement)
            lastCursor = sb.length
            cursor = range.last + 1
        }
        sb.append(source, cursor, source.length)
        return LslReplaceResult(
            text = sb.toString(),
            cursorOffset = lastCursor,
            replacedCount = matches.size,
        )
    }

    fun lineCount(source: String): Int = maxOf(1, source.count { it == '\n' } + 1)

    fun lineColToOffset(source: String, line: Int, col: Int = 1): Int {
        if (source.isEmpty()) return 0
        val targetLine = line.coerceAtLeast(1)
        var currentLine = 1
        var lineStart = 0
        while (true) {
            val nlIndex = source.indexOf('\n', startIndex = lineStart)
            if (currentLine == targetLine || nlIndex < 0) {
                val rawLineEnd = if (nlIndex >= 0) nlIndex else source.length
                val effectiveEnd = if (rawLineEnd > lineStart && source[rawLineEnd - 1] == '\r') {
                    rawLineEnd - 1
                } else {
                    rawLineEnd
                }
                val lineLength = (effectiveEnd - lineStart).coerceAtLeast(0)
                val colOffset = (col - 1).coerceIn(0, lineLength)
                return lineStart + colOffset
            }
            lineStart = nlIndex + 1
            currentLine++
        }
    }

    fun lineIndexForOffset(source: String, offset: Int): Int {
        val clamped = offset.coerceIn(0, source.length)
        var lines = 0
        for (i in 0 until clamped) {
            if (source[i] == '\n') lines++
        }
        return lines
    }

    /**
     * Parses simulator compile error coordinates from Second Life and OpenSimulator diagnostics:
     * - `(0, 15) : ERROR : Syntax error` (0-indexed Second Life LSL compiler)
     * - `(12, 4) : Error CS1002: ; expected` (1-indexed OpenSim / SL compiler)
     * - `Line 12, Column 4: ...` / `line 12:4 ...`
     * - `Syntax error on line 12`
     *
     * Clamps line and column to at least `1` so 0-indexed coordinates land safely on valid 1-based bounds.
     */
    fun parseCompileErrorLocation(errorLine: String): LslErrorLocation? {
        PAREN_LINE_COL_REGEX.find(errorLine)?.let { match ->
            val rawLine = match.groupValues[1].toIntOrNull() ?: return null
            val rawCol = match.groupValues[2].toIntOrNull() ?: return null
            return LslErrorLocation(
                line = rawLine.coerceAtLeast(1),
                col = rawCol.coerceAtLeast(1),
            )
        }
        WORD_LINE_COL_REGEX.find(errorLine)?.let { match ->
            val rawLine = match.groupValues[1].toIntOrNull() ?: return null
            val rawCol = match.groupValues[2].toIntOrNull() ?: return null
            return LslErrorLocation(
                line = rawLine.coerceAtLeast(1),
                col = rawCol.coerceAtLeast(1),
            )
        }
        WORD_LINE_ONLY_REGEX.find(errorLine)?.let { match ->
            val rawLine = match.groupValues[1].toIntOrNull() ?: return null
            return LslErrorLocation(
                line = rawLine.coerceAtLeast(1),
                col = 1,
            )
        }
        LUAU_CHUNK_LINE_COL_REGEX.find(errorLine)?.let { match ->
            val rawLine = match.groupValues[1].toIntOrNull() ?: return null
            val rawCol = match.groupValues[2].toIntOrNull() ?: 1
            return LslErrorLocation(
                line = rawLine.coerceAtLeast(1),
                col = rawCol.coerceAtLeast(1),
            )
        }
        return null
    }
}

fun resolveScriptDisplayFileName(context: Context, uri: Uri): String? = try {
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx)?.trim() else null
        } else {
            null
        }
    }
} catch (ce: CancellationException) {
    throw ce
} catch (_: Exception) {
    null
}

fun formatScriptLintDiagnostic(
    context: Context,
    diagnostic: ScriptLintDiagnostic,
): String {
    val severityTag = when (diagnostic.severity) {
        ScriptLintSeverity.ERROR -> context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_severity_error", "ERROR"))
        ScriptLintSeverity.WARNING -> context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_severity_warning", "WARNING"))
    }
    val message = when (val reason = diagnostic.reason) {
        ScriptLintReason.UnterminatedLslBlockComment ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unterminated_lsl_comment", "Unterminated block comment '/*'"))

        ScriptLintReason.UnterminatedSluaBlockComment ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unterminated_slua_comment", "Unterminated SLua block comment"))

        ScriptLintReason.UnterminatedMultiLineString ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unterminated_multiline_string", "Unterminated multi-line string literal"))

        ScriptLintReason.UnterminatedString ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unterminated_string", "Unterminated string literal"))

        is ScriptLintReason.UnexpectedClosingDelimiter ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unexpected_closing_delimiter", "Unexpected closing '%1\$s' without matching '%2\$s'"),
                reason.closer.toString(),
                reason.expectedOpener.toString(),
            )

        is ScriptLintReason.MismatchedClosingDelimiter ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_mismatched_closing_delimiter", "Mismatched closing '%1\$s' (expected '%2\$s' for '%3\$s' at line %4\$d)"),
                reason.closer.toString(),
                reason.expectedCloser.toString(),
                reason.opener.toString(),
                reason.openerLine,
            )

        is ScriptLintReason.UnclosedDelimiter ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unclosed_delimiter", "Unclosed '%1\$s' (missing '%2\$s')"),
                reason.opener.toString(),
                reason.expectedCloser.toString(),
            )

        is ScriptLintReason.UnknownLslFunction ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unknown_lsl_function", "Unknown LSL function '%1\$s'"),
                reason.functionName,
            )

        is ScriptLintReason.UnknownSluaFunction ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unknown_slua_function", "Unknown SLua function '%1\$s'"),
                reason.functionName,
            )

        is ScriptLintReason.WrongArgCount ->
            context.resources.getQuantityString(
                ViewerResourceBridge.pluralResByName("world_lsl_script_editor_lint_wrong_arg_count", "'%1\$s' expects %2\$d argument, got %3\$d: %4\$s", "'%1\$s' expects %2\$d arguments, got %3\$d: %4\$s"),
                reason.expectedArgs,
                reason.functionName,
                reason.expectedArgs,
                reason.actualArgs,
                reason.signature,
            )

        ScriptLintReason.MissingSemicolon ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_missing_semicolon", "Missing ';' at end of statement"))

        ScriptLintReason.SluaUnexpectedUntil ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_slua_unexpected_until", "Unexpected 'until' without matching 'repeat'"))

        ScriptLintReason.SluaUnexpectedEnd ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_slua_unexpected_end", "Unexpected 'end' without a matching block opener"))

        is ScriptLintReason.SluaRepeatClosedWithEnd ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_slua_repeat_closed_with_end", "'repeat' block at line %1\$d must be closed with 'until', not 'end'"),
                reason.repeatLine,
            )

        is ScriptLintReason.SluaUnclosedBlock ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_slua_unclosed_block", "Unclosed '%1\$s' block (missing '%2\$s')"),
                reason.opener,
                reason.expectedCloser,
            )

        ScriptLintReason.OpenPublicChannelListener ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_open_channel_0_listener", "Open channel-0 listener"))

        is ScriptLintReason.FastTimerInterval ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_fast_timer", "Fast timer (%1\$ss)"),
                reason.intervalSeconds,
            )

        is ScriptLintReason.FastSensorRepeatInterval ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_fast_sensor", "Fast sensor repeat (%1\$ss)"),
                reason.intervalSeconds,
            )

        is ScriptLintReason.UnguardedListGrowth ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unguarded_list_growth", "Unguarded list growth (%1\$s)"),
                reason.variableName,
            )

        is ScriptLintReason.TightSleepInLoop ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_sleep_in_loop", "Sleep inside loop (%1\$s)"),
                reason.functionName,
            )
    }
    return "(${diagnostic.line}, ${diagnostic.column}) : $severityTag : $message"
}

fun formatScriptLintWarningTitle(
    context: Context,
    diagnostic: ScriptLintDiagnostic,
): String {
    val label = when (val reason = diagnostic.reason) {
        ScriptLintReason.OpenPublicChannelListener ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_open_channel_0_listener", "Open channel-0 listener"))

        is ScriptLintReason.FastTimerInterval ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_fast_timer", "Fast timer (%1\$ss)"),
                reason.intervalSeconds,
            )

        is ScriptLintReason.FastSensorRepeatInterval ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_fast_sensor", "Fast sensor repeat (%1\$ss)"),
                reason.intervalSeconds,
            )

        is ScriptLintReason.UnguardedListGrowth ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unguarded_list_growth", "Unguarded list growth (%1\$s)"),
                reason.variableName,
            )

        is ScriptLintReason.TightSleepInLoop ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_sleep_in_loop", "Sleep inside loop (%1\$s)"),
                reason.functionName,
            )

        else -> diagnostic.message
    }
    return context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_line_prefix", "Line %1\$d · %2\$s"), diagnostic.line, label)
}

fun formatScriptLintImpactTip(
    context: Context,
    diagnostic: ScriptLintDiagnostic,
): String? = when (val reason = diagnostic.reason) {
    ScriptLintReason.OpenPublicChannelListener ->
        context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_open_channel_0_listener_tip", "Processes all public chat in the region."))

    is ScriptLintReason.FastTimerInterval ->
        context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_fast_timer_tip", "Sub-second timers increase simulator frame time."))

    is ScriptLintReason.FastSensorRepeatInterval ->
        context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_fast_sensor_tip", "Frequent repeating sensors increase simulator load."))

    is ScriptLintReason.UnguardedListGrowth ->
        context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_unguarded_list_growth_tip", "Appending in loops or repeating events risks Mono stack-heap collisions."))

    is ScriptLintReason.TightSleepInLoop ->
        context.getString(
            ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_sleep_in_loop_tip", "Calling %1\$s inside a loop stalls script event queues."),
            reason.functionName,
        )

    else -> null
}

fun formatScriptLintQuickFixLabel(
    context: Context,
    quickFix: ScriptLintQuickFix,
): String = when (quickFix.kind) {
    ScriptLintQuickFixKind.FILTER_LISTENER_TO_OWNER ->
        context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_quick_fix_filter_owner", "Filter to owner"))

    ScriptLintQuickFixKind.SET_TIMER_INTERVAL_ONE_SECOND ->
        context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_quick_fix_set_timer_1s", "Set 1.0s"))

    ScriptLintQuickFixKind.SET_SENSOR_INTERVAL_TWO_SECONDS ->
        context.getString(ViewerResourceBridge.stringResByName("world_lsl_script_editor_lint_quick_fix_set_sensor_2s", "Set 2.0s"))
}

fun formatLslPreprocessorDiagnostic(
    context: Context,
    diagnostic: LslPreprocessorDiagnostic,
): String {
    val prefix = when (diagnostic.severity) {
        LslPreprocessorDiagnosticSeverity.ERROR ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_severity_error", "Preprocessor error"))

        LslPreprocessorDiagnosticSeverity.WARNING ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_severity_warning", "Preprocessor warning"))
    }
    val arg0 = diagnostic.args.getOrNull(0).orEmpty()
    val arg1 = diagnostic.args.getOrNull(1).orEmpty()
    val arg2 = diagnostic.args.getOrNull(2).orEmpty()
    val message = when (diagnostic.code) {
        LslPreprocessorDiagnosticCode.UNTERMINATED_CONDITIONAL ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_unterminated_conditional", "Unterminated conditional directive (missing #endif)"))

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFDEF ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_expected_macro_name_after_ifdef", "Expected macro name after #ifdef"))

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFNDEF ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_expected_macro_name_after_ifndef", "Expected macro name after #ifndef"))

        LslPreprocessorDiagnosticCode.UNEXPECTED_ELIF ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_unexpected_elif", "Unexpected #elif without matching #if"))

        LslPreprocessorDiagnosticCode.ELIF_AFTER_ELSE ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_elif_after_else", "#elif cannot follow #else"))

        LslPreprocessorDiagnosticCode.UNEXPECTED_ELSE ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_unexpected_else", "Unexpected #else without matching #if"))

        LslPreprocessorDiagnosticCode.DUPLICATE_ELSE ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_duplicate_else", "Duplicate #else in conditional block"))

        LslPreprocessorDiagnosticCode.UNEXPECTED_ENDIF ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_unexpected_endif", "Unexpected #endif without matching #if"))

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_UNDEF ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_expected_macro_name_after_undef", "Expected macro name after #undef"))

        LslPreprocessorDiagnosticCode.WARNING_DIRECTIVE ->
            arg0.ifEmpty { context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_warning_directive_empty", "Warning directive triggered")) }

        LslPreprocessorDiagnosticCode.ERROR_DIRECTIVE ->
            arg0.ifEmpty { context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_error_directive_empty", "Error directive triggered")) }

        LslPreprocessorDiagnosticCode.UNKNOWN_DIRECTIVE ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_unknown_directive", "Unknown preprocessor directive #%1\$s"), arg0)

        LslPreprocessorDiagnosticCode.INVALID_DEFINE_DIRECTIVE ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_invalid_define_directive", "Invalid #define directive"))

        LslPreprocessorDiagnosticCode.UNTERMINATED_MACRO_PARAM_LIST ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_unterminated_macro_param_list", "Unterminated parameter list in #define %1\$s"), arg0)

        LslPreprocessorDiagnosticCode.INVALID_MACRO_PARAM ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_invalid_macro_param", "Invalid macro parameter in #define %1\$s"), arg0)

        LslPreprocessorDiagnosticCode.INVALID_INCLUDE_SYNTAX ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_invalid_include_syntax", "Invalid #include syntax: expected \"name\" or <name>"))

        LslPreprocessorDiagnosticCode.CIRCULAR_INCLUDE ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_circular_include", "Circular #include detected: %1\$s"), arg0)

        LslPreprocessorDiagnosticCode.MAX_INCLUDE_DEPTH_EXCEEDED ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_max_include_depth_exceeded", "Maximum #include depth (%1\$d) exceeded while including \"%2\$s\""),
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_include_not_found", "Unable to resolve #include \"%1\$s\""), arg0)

        LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND_WITH_LOCATIONS ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_include_not_found_with_locations", "Unable to resolve #include \"%1\$s\" (searched: %2\$s)"),
                arg0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.INCLUDE_LOAD_FAILED ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_include_load_failed", "Failed to load #include \"%1\$s\": %2\$s"),
                arg0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.MACRO_ARG_COUNT_MISMATCH -> {
            val expectedCount = arg1.toIntOrNull() ?: 0
            val actualCount = arg2.toIntOrNull() ?: 0
            context.resources.getQuantityString(
                ViewerResourceBridge.pluralResByName("world_lsl_preproc_diag_macro_arg_count_mismatch", "Macro %1\$s expects %2\$d argument but got %3\$d", "Macro %1\$s expects %2\$d arguments but got %3\$d"),
                expectedCount,
                arg0,
                expectedCount,
                actualCount,
            )
        }

        LslPreprocessorDiagnosticCode.EMPTY_IF_EXPRESSION ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_empty_if_expression", "Empty #if/#elif expression"))

        LslPreprocessorDiagnosticCode.IF_EXPR_UNEXPECTED_TOKEN ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_if_expr_unexpected_token", "Invalid #if/#elif expression: unexpected token '%1\$s'"), arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_TERNARY_COLON ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_if_expr_expected_ternary_colon", "Invalid #if/#elif expression: expected ':' in ternary expression"))

        LslPreprocessorDiagnosticCode.IF_EXPR_DIVISION_BY_ZERO ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_if_expr_division_by_zero", "Invalid #if/#elif expression: division by zero"))

        LslPreprocessorDiagnosticCode.IF_EXPR_MODULO_BY_ZERO ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_if_expr_modulo_by_zero", "Invalid #if/#elif expression: modulo by zero"))

        LslPreprocessorDiagnosticCode.IF_EXPR_MISSING_CLOSING_PAREN ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_if_expr_missing_closing_paren", "Invalid #if/#elif expression: missing closing ')'"))

        LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_HEX_LITERAL ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_if_expr_invalid_hex_literal", "Invalid #if/#elif expression: invalid hex literal 0x%1\$s"), arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_INT_LITERAL ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_if_expr_invalid_int_literal", "Invalid #if/#elif expression: invalid integer literal %1\$s"), arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_EXPRESSION ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_if_expr_expected_expression", "Invalid #if/#elif expression: expected expression"))

        LslPreprocessorDiagnosticCode.EXPANSION_CHAR_BUDGET_EXCEEDED ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_expansion_char_budget_exceeded", "Macro expansion exceeded the %1\$d-character safety budget"),
                arg0.toLongOrNull() ?: 0L,
            )

        LslPreprocessorDiagnosticCode.MAX_MACRO_EXPANSIONS_EXCEEDED ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_max_macro_expansions_exceeded", "Maximum macro expansions (%1\$d) exceeded while expanding %2\$s"),
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.MAX_INCLUDE_EXPANSIONS_EXCEEDED ->
            context.getString(
                ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_max_include_expansions_exceeded", "Maximum total #include expansions (%1\$d) exceeded while including \"%2\$s\""),
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_EXPRESSION ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_switch_unterminated_expression", "Unterminated switch(…) expression"))

        LslPreprocessorDiagnosticCode.SWITCH_EXPECTED_OPEN_BRACE ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_switch_expected_open_brace", "Expected '{' after switch(%1\$s)"), arg0)

        LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_BLOCK ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_switch_unterminated_block", "Unterminated switch block (missing '}')"))

        LslPreprocessorDiagnosticCode.SWITCH_DUPLICATE_DEFAULT ->
            context.getString(ViewerResourceBridge.stringResByName("world_lsl_preproc_diag_switch_duplicate_default", "Duplicate default: label in switch(%1\$s)"), arg0)

        LslPreprocessorDiagnosticCode.OUTPUT_SIZE_LIMIT_EXCEEDED -> {
            val count = arg0.toIntOrNull() ?: 0
            val limit = arg1.toIntOrNull() ?: 0
            context.resources.getQuantityString(ViewerResourceBridge.pluralResByName("world_lsl_preproc_diag_output_size_limit_exceeded", "Preprocessed script size (%1\$d byte) exceeds the %2\$d-byte (64 KiB) upload limit", "Preprocessed script size (%1\$d bytes) exceeds the %2\$d-byte (64 KiB) upload limit"), count, count, limit)
        }
    }
    val fileSuffix = diagnostic.file?.takeIf(String::isNotBlank)?.let { " [$it]" }.orEmpty()
    val line = diagnostic.line
    return if (line != null && line > 0) "($line, ${(diagnostic.col ?: 1).coerceAtLeast(1)}) : $prefix$fileSuffix: $message" else "$prefix$fileSuffix: $message"
}
