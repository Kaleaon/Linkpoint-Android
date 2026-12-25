package app.linkpoint.viewer.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.lsl.LslPreprocessorDiagnosticCode
import app.linkpoint.core.lsl.LslPreprocessorDiagnosticSeverity
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.lsl.LslUnprocessedBlockCodec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.script.ScriptAssistantEngine
import app.linkpoint.core.script.ScriptDictationFormatter
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintReason
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.core.script.ScriptOfflineLinter
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.effectiveFontScale
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.voice.AndroidSpeechRecognizerClient
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.DictationState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.roundToInt

internal enum class LslEditorDismissAction {
    DISMISS,
    CONFIRM_DISCARD,
    BLOCK,
}

internal enum class LslScriptLoadMode {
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

internal data class LslErrorLocation(
    val line: Int,
    val col: Int,
)

internal data class LslReplaceResult(
    val text: String,
    val cursorOffset: Int,
    val replacedCount: Int,
)

internal data class ScriptSnippet(
    val id: String,
    val label: String,
    val body: String,
)

internal data class ScriptEditHistoryLimits(
    val maxEntries: Int,
    val maxTotalBytes: Int,
)

internal data class RestoredScriptSource(
    val source: String,
    val hasLoadedSource: Boolean,
)

/**
 * Bounded session-scoped LRU holder for oversized active script drafts so configuration changes
 * preserve edits without placing large UTF-16 strings into Android's saved-instance Binder bundle.
 */
internal class ScriptEditorDraftStore(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxTotalBytes: Int = DEFAULT_MAX_TOTAL_BYTES,
) {
    private val maxEntriesLimit = maxEntries.coerceAtLeast(1)
    private val maxTotalBytesLimit = maxTotalBytes.coerceAtLeast(0)
    private val lock = Any()
    private val drafts = LinkedHashMap<UUID, String>(16, 0.75f, true)
    private var totalBytes = 0

    val entryCount: Int
        get() = synchronized(lock) { drafts.size }

    val retainedBytes: Int
        get() = synchronized(lock) { totalBytes }

    fun put(itemId: UUID, source: String) {
        synchronized(lock) {
            val previous = drafts.remove(itemId)
            if (previous != null) {
                totalBytes = (totalBytes - estimateUtf16Bytes(previous)).coerceAtLeast(0)
            }
            val nextBytes = estimateUtf16Bytes(source)
            if (nextBytes > maxTotalBytesLimit) {
                evictToBudgetLocked(protectedItemId = null, maxEntries = maxEntriesLimit, maxBytes = maxTotalBytesLimit)
                return
            }
            drafts[itemId] = source
            totalBytes += nextBytes
            evictToBudgetLocked(protectedItemId = itemId, maxEntries = maxEntriesLimit, maxBytes = maxTotalBytesLimit)
        }
    }

    fun get(itemId: UUID): String? = synchronized(lock) { drafts[itemId] }

    fun remove(itemId: UUID) {
        synchronized(lock) {
            val removed = drafts.remove(itemId)
            if (removed != null) {
                totalBytes = (totalBytes - estimateUtf16Bytes(removed)).coerceAtLeast(0)
            }
        }
    }

    fun trim(aggressive: Boolean, protectedItemId: UUID? = null) {
        synchronized(lock) {
            if (aggressive) {
                val iterator = drafts.entries.iterator()
                while (iterator.hasNext()) {
                    val entry = iterator.next()
                    if (entry.key != protectedItemId) {
                        totalBytes = (totalBytes - estimateUtf16Bytes(entry.value)).coerceAtLeast(0)
                        iterator.remove()
                    }
                }
            } else {
                val targetEntries = (maxEntriesLimit / 2).coerceAtLeast(1)
                val targetBytes = maxTotalBytesLimit / 2
                evictToBudgetLocked(
                    protectedItemId = protectedItemId,
                    maxEntries = targetEntries,
                    maxBytes = targetBytes,
                )
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            drafts.clear()
            totalBytes = 0
        }
    }

    private fun evictToBudgetLocked(protectedItemId: UUID?, maxEntries: Int, maxBytes: Int) {
        while (drafts.size > maxEntries || totalBytes > maxBytes) {
            val victimKey = drafts.keys.firstOrNull { it != protectedItemId } ?: break
            val removed = drafts.remove(victimKey) ?: break
            totalBytes = (totalBytes - estimateUtf16Bytes(removed)).coerceAtLeast(0)
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 8
        const val DEFAULT_MAX_TOTAL_BYTES = 1 * 1024 * 1024

        private fun estimateUtf16Bytes(text: String): Int = text.length * 2
    }
}

/**
 * Bounded undo/redo history for cursor-aware [TextFieldValue] edits (typing, symbol insertion,
 * indentation, snippet insertion, and Find & Replace operations) with device-tier byte caps,
 * rapid single-character typing coalescing, and memory-trim pruning.
 */
internal class ScriptEditHistory(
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

internal object LslScriptEditorLogic {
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
            label = "llListen(0, \"\", NULL_KEY, \"\");",
            body = "llListen(0, \"\", NULL_KEY, \"\");",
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
            label = "ll.Listen(0, \"\", NULL_KEY, \"\")",
            body = "ll.Listen(0, \"\", NULL_KEY, \"\")",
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
    private const val HEX_DIGITS: String = "0123456789abcdef"

    fun sourceFingerprint(source: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
        val hex = buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                append(HEX_DIGITS[value ushr 4])
                append(HEX_DIGITS[value and 0x0F])
            }
        }
        return "${source.length}:$hex"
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

internal val LSL_FIND_ROW_STACK_THRESHOLD_DP = 480.dp
internal val LSL_REPLACE_ROW_STACK_THRESHOLD_DP = 400.dp
internal const val LSL_SEARCH_BAR_STACK_FONT_SCALE = 1.15f

internal fun shouldStackLslFindRow(
    innerWidth: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = innerWidth < LSL_FIND_ROW_STACK_THRESHOLD_DP ||
    effectiveFontScale(fontScale, largeTypeEnabled) > LSL_SEARCH_BAR_STACK_FONT_SCALE

internal fun shouldStackLslReplaceRow(
    innerWidth: Dp,
    fontScale: Float,
    largeTypeEnabled: Boolean = false,
): Boolean = innerWidth < LSL_REPLACE_ROW_STACK_THRESHOLD_DP ||
    effectiveFontScale(fontScale, largeTypeEnabled) > LSL_SEARCH_BAR_STACK_FONT_SCALE

/**
 * Full-screen/adaptive LSL Script Editor IDE modal for reading, editing, syntax-highlighting,
 * resetting, toggling Running state, and saving/compiling scripts inside an in-world object.
 */
@Composable
fun LslScriptEditorDialog(
    host: ViewerHost,
    objectId: UUID,
    scriptItem: TaskInventoryItem,
    onDismiss: () -> Unit,
    canModify: Boolean = scriptItem.canModify,
    canControlScript: Boolean = canModify,
    isNewScript: Boolean = false,
    canCopy: Boolean = scriptItem.canCopy,
) {
    LslScriptEditorDialogContent(
        host = host,
        objectId = objectId,
        itemId = scriptItem.itemId,
        assetId = scriptItem.assetId,
        ownerId = scriptItem.ownerId,
        scriptName = scriptItem.name,
        onDismiss = onDismiss,
        readOnly = !canModify,
        canControlScript = canControlScript,
        isNewScript = isNewScript,
        canCopy = canCopy,
    )
}

/**
 * Full-screen/adaptive LSL Script Editor IDE modal for reading, editing, syntax-highlighting,
 * and saving/compiling LSL scripts stored in the resident's Inventory via `UpdateScriptAgent`.
 */
@Composable
fun LslScriptEditorDialog(
    host: ViewerHost,
    inventoryItem: InventoryItem,
    onDismiss: () -> Unit,
    readOnly: Boolean = !inventoryItem.canOwnerModify || inventoryItem.isLink,
    isNewScript: Boolean = false,
    canCopy: Boolean = inventoryItem.canCopy,
) {
    LslScriptEditorDialogContent(
        host = host,
        objectId = null,
        itemId = inventoryItem.id,
        assetId = inventoryItem.assetId,
        ownerId = null,
        scriptName = inventoryItem.name,
        onDismiss = onDismiss,
        readOnly = readOnly,
        isNewScript = isNewScript,
        canCopy = canCopy,
    )
}

@Composable
private fun LslScriptEditorDialogContent(
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    assetId: UUID?,
    ownerId: UUID?,
    scriptName: String,
    onDismiss: () -> Unit,
    readOnly: Boolean = false,
    canControlScript: Boolean = !readOnly,
    isNewScript: Boolean = false,
    canCopy: Boolean = true,
) {
    val isTaskScript = objectId != null
    val loadMode = LslScriptEditorLogic.resolveLoadMode(
        isTaskScript = isTaskScript,
        assetId = assetId,
        isNewScript = isNewScript,
        readOnly = readOnly,
    )
    val isRestrictedTaskReadOnly = loadMode == LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val runningMap by host.session.scriptRunningStates.collectAsStateWithLifecycle()
    val runState = if (objectId != null) runningMap[objectId to itemId] else null
    val capabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val supportsSlua = capabilityProfile.supportsSlua

    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val scriptEditorTrimEvent by host.scriptEditorTrimEvent.collectAsStateWithLifecycle()

    var savedInlineSource by rememberSaveable(itemId) { mutableStateOf("") }
    var savedDraftToken by rememberSaveable(itemId) { mutableStateOf<String?>(null) }
    var baselineFingerprint by rememberSaveable(itemId) {
        mutableStateOf(LslScriptEditorLogic.sourceFingerprint(""))
    }
    var hasLoadedSource by rememberSaveable(itemId) { mutableStateOf(false) }
    var scriptTarget by rememberSaveable(itemId) {
        mutableStateOf(
            when (val t = runState?.target) {
                ScriptTarget.SLUA -> if (supportsSlua) ScriptTarget.SLUA else ScriptTarget.MONO
                null -> ScriptTarget.MONO
                else -> t
            },
        )
    }
    var running by rememberSaveable(itemId) { mutableStateOf(runState?.running ?: true) }

    val initialDraftResolution = remember(itemId) {
        LslScriptEditorLogic.resolveRestoredSource(
            hasLoadedSource = hasLoadedSource,
            savedInlineSource = savedInlineSource,
            savedDraftToken = savedDraftToken,
            sessionDraft = host.scriptEditorDrafts.get(itemId),
        )
    }
    // Only a failed initial restoration is missing source. Once this editor owns live text,
    // the bounded draft cache is a backup, not authority over the loaded/dirty state.
    var missingRestoredDraft by remember(itemId) {
        mutableStateOf(hasLoadedSource && !initialDraftResolution.hasLoadedSource)
    }
    var source by remember(itemId) { mutableStateOf(initialDraftResolution.source) }
    val updateSource: (String) -> Unit = { nextSource ->
        source = nextSource
        if (nextSource.length <= LslScriptEditorLogic.INLINE_SAVEABLE_SOURCE_MAX_CHARS) {
            savedInlineSource = nextSource
            savedDraftToken = null
            host.scriptEditorDrafts.remove(itemId)
        } else {
            savedInlineSource = ""
            savedDraftToken = itemId.toString()
            host.scriptEditorDrafts.put(itemId, nextSource)
        }
    }

    var editorValue by remember(itemId) { mutableStateOf(TextFieldValue(source)) }
    val editHistory = remember(itemId) { ScriptEditHistory.forDeviceTier(deviceTier) }
    var historyVersion by remember(itemId) { mutableIntStateOf(0) }
    LaunchedEffect(editHistory, deviceTier) {
        if (editHistory.applyDeviceTier(deviceTier) > 0) {
            historyVersion += 1
        }
    }
    var lastHandledTrimSeq by remember(itemId) { mutableLongStateOf(scriptEditorTrimEvent.sequence) }
    LaunchedEffect(scriptEditorTrimEvent.sequence) {
        if (scriptEditorTrimEvent.sequence > lastHandledTrimSeq) {
            lastHandledTrimSeq = scriptEditorTrimEvent.sequence
            val evicted = editHistory.trim(aggressive = scriptEditorTrimEvent.tier.isAggressive)
            host.scriptEditorDrafts.trim(
                aggressive = scriptEditorTrimEvent.tier.isAggressive,
                protectedItemId = itemId,
            )
            if (evicted > 0) {
                historyVersion += 1
            }
        }
    }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    var textLayoutResult by remember(itemId) { mutableStateOf<TextLayoutResult?>(null) }

    var showSearchToolbar by rememberSaveable(itemId) { mutableStateOf(false) }
    var showReplaceRow by rememberSaveable(itemId) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(itemId) { mutableStateOf("") }
    var replaceQuery by rememberSaveable(itemId) { mutableStateOf("") }
    var matchCase by rememberSaveable(itemId) { mutableStateOf(false) }
    var activeMatchIndex by rememberSaveable(itemId) { mutableIntStateOf(0) }
    var goToLineInput by rememberSaveable(itemId) { mutableStateOf("") }

    var loading by remember(itemId) {
        mutableStateOf(!initialDraftResolution.hasLoadedSource && !isRestrictedTaskReadOnly)
    }
    var saving by remember(itemId) { mutableStateOf(false) }
    var loadError by remember(itemId) { mutableStateOf<String?>(null) }
    var loadAttempt by remember(itemId) { mutableIntStateOf(0) }
    var compileErrors by remember(itemId) { mutableStateOf<List<String>>(emptyList()) }
    var compilePreprocessorDiagnostics by remember(itemId) { mutableStateOf<List<LslPreprocessorDiagnostic>>(emptyList()) }
    var lintDiagnostics by remember(itemId) { mutableStateOf<List<ScriptLintDiagnostic>>(emptyList()) }
    var showLocalLintBanner by remember(itemId) { mutableStateOf(false) }
    var pendingUploadConfirm by remember(itemId) { mutableStateOf(false) }
    var statusText by remember(itemId) { mutableStateOf<String?>(null) }
    var statusIsError by remember(itemId) { mutableStateOf(false) }
    var showDiscardConfirm by remember(itemId) { mutableStateOf(false) }
    var showLoadOverwriteConfirm by remember(itemId) { mutableStateOf(false) }
    var pendingExportKind by rememberSaveable(itemId) { mutableStateOf(ScriptExportKind.SOURCE) }
    var pendingExportFileName by rememberSaveable(itemId) { mutableStateOf("") }

    val preprocConfig by host.lslPreprocessorConfig.collectAsStateWithLifecycle()
    val isLslTarget = scriptTarget.language == ScriptLanguage.LSL
    var activeTab by rememberSaveable(itemId) { mutableStateOf(LslEditorTab.SOURCE) }
    var showPreprocStrip by rememberSaveable(itemId) { mutableStateOf(false) }
    var preprocResult by remember(itemId) { mutableStateOf<LslPreprocessorResult?>(null) }
    var preprocRunning by remember(itemId) { mutableStateOf(false) }

    LaunchedEffect(isLslTarget) {
        if (!isLslTarget) {
            activeTab = LslEditorTab.SOURCE
            preprocResult = null
            preprocRunning = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    val performHaptic = rememberHapticPerformer()
    val dictationTestHooks = LocalComposerDictationTestHooks.current
    val speechRecognitionAvailable = remember(context, dictationTestHooks) {
        dictationTestHooks?.isAvailable ?: AndroidSpeechRecognizerClient.isRecognitionAvailable(context)
    }
    val dictationController = remember(
        context,
        host.session.voice,
        host.spokenReadout,
        host.audioFocusCoordinator,
        host.systemAudioPolicyGate,
        dictationTestHooks,
    ) {
        dictationTestHooks?.controllerFactory?.invoke()
            ?: ChatVoiceDictationController(
                context = context,
                voiceController = host.session.voice,
                onListeningStateChanged = host.spokenReadout::onDictationStateChanged,
                audioFocusCoordinator = host.audioFocusCoordinator,
                systemAudioPolicyGate = host.systemAudioPolicyGate,
            )
    }
    val dictationState by dictationController.state.collectAsStateWithLifecycle()
    var dictationBaseValue by remember(itemId) { mutableStateOf(TextFieldValue("")) }
    var dictationHasPreview by remember(itemId) { mutableStateOf(false) }
    var lastHandledDictationSeq by remember(dictationController) { mutableLongStateOf(0L) }
    val micPermissionDeniedMsg = stringResource(R.string.world_world_chat_bar_dictate_permission_denied)
    val dictateMicRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.DICTATION,
    )

    DisposableEffect(lifecycleOwner, dictationController) {
        lifecycleOwner.lifecycle.addObserver(dictationController)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(dictationController)
            dictationController.release()
        }
    }
    DisposableEffect(itemId, dictationController) {
        onDispose {
            dictationController.cancel()
        }
    }

    LaunchedEffect(source) {
        if (editorValue.text != source) {
            val clampedStart = editorValue.selection.start.coerceIn(0, source.length)
            val clampedEnd = editorValue.selection.end.coerceIn(clampedStart, source.length)
            editorValue = TextFieldValue(text = source, selection = TextRange(clampedStart, clampedEnd))
        }
    }

    val lineCount = remember(source) { LslScriptEditorLogic.lineCount(source) }
    val searchMatches = remember(source, searchQuery, matchCase) {
        LslScriptEditorLogic.findMatches(source, searchQuery, matchCase)
    }
    val resolvedMatchIndex = if (searchMatches.isEmpty()) -1 else activeMatchIndex.coerceIn(0, searchMatches.lastIndex)
    val canShowEditorTools = hasLoadedSource && !isRestrictedTaskReadOnly && loadError == null && !loading

    LaunchedEffect(source, preprocConfig, isLslTarget, activeTab, canShowEditorTools) {
        if (!canShowEditorTools || !isLslTarget) {
            preprocResult = null
            preprocRunning = false
            return@LaunchedEffect
        }
        if (activeTab != LslEditorTab.PREPROCESSED && !preprocConfig.enabled) {
            preprocRunning = false
            return@LaunchedEffect
        }
        preprocRunning = true
        try {
            preprocResult = host.session.preprocessLslScript(
                source = source,
                scriptName = scriptName,
                assetId = assetId,
                config = preprocConfig,
            )
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            preprocRunning = false
        }
    }

    LaunchedEffect(source, scriptTarget.language, canShowEditorTools) {
        if (!canShowEditorTools) {
            lintDiagnostics = emptyList()
            pendingUploadConfirm = false
            return@LaunchedEffect
        }
        delay(250L)
        val diagnostics = withContext(Dispatchers.Default) {
            ScriptOfflineLinter.lint(source, scriptTarget.language)
        }
        lintDiagnostics = diagnostics
        if (diagnostics.none { it.severity == ScriptLintSeverity.ERROR }) {
            pendingUploadConfirm = false
        }
    }

    val activeCursorOffset = editorValue.selection.end.coerceIn(0, editorValue.text.length)
    val autocompleteSuggestions = remember(
        editorValue.text,
        activeCursorOffset,
        scriptTarget.language,
        canShowEditorTools,
        readOnly,
    ) {
        if (!canShowEditorTools || readOnly) {
            emptyList()
        } else {
            ScriptAssistantEngine.suggestCompletions(
                source = editorValue.text,
                cursorOffset = activeCursorOffset,
                language = scriptTarget.language,
            )
        }
    }
    val activeSignatureHint = remember(
        editorValue.text,
        activeCursorOffset,
        scriptTarget.language,
        canShowEditorTools,
        readOnly,
    ) {
        if (!canShowEditorTools || readOnly) {
            null
        } else {
            ScriptAssistantEngine.activeSignatureHint(
                source = editorValue.text,
                cursorOffset = activeCursorOffset,
                language = scriptTarget.language,
            )
        }
    }

    val applyEditorEdit: (TextFieldValue, Boolean) -> Unit = { next, coalesce ->
        if (!readOnly) {
            if (next.text != editorValue.text) {
                editHistory.record(editorValue, next, coalesce = coalesce)
                historyVersion += 1
                pendingUploadConfirm = false
            }
            editorValue = next
            if (next.text != source) {
                updateSource(next.text)
            }
        }
    }

    fun formatAndInsertDictation(base: TextFieldValue, transcript: String): TextFieldValue {
        val cursor = minOf(base.selection.start, base.selection.end).coerceIn(0, base.text.length)
        val formatted = ScriptDictationFormatter.format(
            source = base.text,
            cursorOffset = cursor,
            transcript = transcript,
            language = scriptTarget.language,
        )
        return LslScriptEditorLogic.insertAtCursor(base, formatted.textToInsert)
    }

    fun startScriptDictation() {
        dictationBaseValue = editorValue
        dictationHasPreview = false
        performHaptic(HapticEffect.TOGGLE_ON)
        dictationController.startListening()
    }

    LaunchedEffect(dictationState) {
        when (val ds = dictationState) {
            is DictationState.Listening -> {
                statusIsError = false
                statusText = if (ds.voiceMicTemporarilyMuted) {
                    context.getString(R.string.world_lsl_script_editor_dictate_listening_muted)
                } else {
                    context.getString(R.string.world_lsl_script_editor_dictate_listening)
                }
                if (ds.partialText.isNotEmpty() && !readOnly) {
                    val preview = formatAndInsertDictation(dictationBaseValue, ds.partialText)
                    dictationHasPreview = true
                    editorValue = preview
                    updateSource(preview.text)
                }
            }

            is DictationState.Result -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    if (!readOnly) {
                        val finalValue = formatAndInsertDictation(dictationBaseValue, ds.finalText)
                        if (finalValue.text != dictationBaseValue.text) {
                            editHistory.record(dictationBaseValue, finalValue, coalesce = false)
                            historyVersion += 1
                            pendingUploadConfirm = false
                        }
                        editorValue = finalValue
                        updateSource(finalValue.text)
                    }
                    dictationHasPreview = false
                    statusText = null
                    statusIsError = false
                    performHaptic(HapticEffect.CONFIRM)
                    dictationController.acknowledgeOutcome()
                }
            }

            is DictationState.Error -> {
                if (ds.sequence != lastHandledDictationSeq) {
                    lastHandledDictationSeq = ds.sequence
                    if (dictationHasPreview && !readOnly) {
                        editorValue = dictationBaseValue
                        updateSource(dictationBaseValue.text)
                    }
                    dictationHasPreview = false
                    performHaptic(HapticEffect.REJECT)
                    statusText = ds.message.asString(context)
                    statusIsError = true
                    dictationController.acknowledgeOutcome()
                }
            }

            DictationState.Idle -> {
                if (dictationHasPreview && !readOnly) {
                    editorValue = dictationBaseValue
                    updateSource(dictationBaseValue.text)
                    dictationHasPreview = false
                }
            }
        }
    }

    val performUndo: () -> Unit = {
        if (!readOnly) {
            editHistory.undo(editorValue)?.let { restored ->
                editorValue = restored
                updateSource(restored.text)
                historyVersion += 1
            }
        }
    }

    val performRedo: () -> Unit = {
        if (!readOnly) {
            editHistory.redo(editorValue)?.let { restored ->
                editorValue = restored
                updateSource(restored.text)
                historyVersion += 1
            }
        }
    }

    val scrollToOffset: (Int, Int) -> Unit = { startOffset, endOffset ->
        val safeStart = startOffset.coerceIn(0, source.length)
        val safeEnd = endOffset.coerceIn(safeStart, source.length)
        editorValue = editorValue.copy(text = source, selection = TextRange(safeStart, safeEnd))
        val _ = scope.launch {
            val layout = textLayoutResult
            if (layout != null) {
                val layoutOffset = safeStart.coerceIn(0, layout.layoutInput.text.length)
                val targetLine = layout.getLineForOffset(layoutOffset)
                val lineTop = layout.getLineTop(targetLine)
                val cursorRect = layout.getCursorRect(layoutOffset)
                vScroll.animateScrollTo((lineTop - 48f).roundToInt().coerceIn(0, vScroll.maxValue))
                hScroll.animateScrollTo((cursorRect.left - 32f).roundToInt().coerceIn(0, hScroll.maxValue))
            } else if (vScroll.maxValue > 0 && lineCount > 1) {
                val targetLineIndex = LslScriptEditorLogic.lineIndexForOffset(source, safeStart)
                val fraction = targetLineIndex.toFloat() / (lineCount - 1).toFloat()
                vScroll.animateScrollTo((fraction * vScroll.maxValue).roundToInt().coerceIn(0, vScroll.maxValue))
            }
        }
    }

    val jumpToMatch: (Int) -> Unit = { targetIndex ->
        if (targetIndex in searchMatches.indices) {
            activeMatchIndex = targetIndex
            val range = searchMatches[targetIndex]
            scrollToOffset(range.first, range.last + 1)
        }
    }

    val performGoToLine: () -> Unit = {
        val requestedLine = goToLineInput.trim().toIntOrNull()
        if (requestedLine != null) {
            val offset = LslScriptEditorLogic.lineColToOffset(source, line = requestedLine, col = 1)
            scrollToOffset(offset, offset)
        }
    }

    val effectiveHasLoadedSource = hasLoadedSource && !missingRestoredDraft
    val isDirty = !readOnly && LslScriptEditorLogic.isDirty(
        hasLoadedSource = effectiveHasLoadedSource,
        loadError = loadError,
        source = source,
        baselineFingerprint = baselineFingerprint,
    )
    val canSave = LslScriptEditorLogic.canSave(
        saving = saving,
        loading = loading,
        loadError = loadError,
        hasLoadedSource = effectiveHasLoadedSource,
        readOnly = readOnly,
    )
    val dismissAction = LslScriptEditorLogic.dismissAction(saving = saving, isDirty = isDirty)
    val requestDismiss = {
        when (dismissAction) {
            LslEditorDismissAction.BLOCK -> Unit

            LslEditorDismissAction.CONFIRM_DISCARD -> showDiscardConfirm = true

            LslEditorDismissAction.DISMISS -> {
                host.scriptEditorDrafts.remove(itemId)
                onDismiss()
            }
        }
    }

    LaunchedEffect(runState) {
        if (runState != null) {
            running = runState.running
            scriptTarget = if (runState.target == ScriptTarget.SLUA && !supportsSlua) {
                ScriptTarget.MONO
            } else {
                runState.target
            }
        }
    }

    LaunchedEffect(supportsSlua) {
        if (!supportsSlua && scriptTarget == ScriptTarget.SLUA) {
            scriptTarget = ScriptTarget.MONO
        }
    }

    LaunchedEffect(itemId, assetId, objectId, loadMode, loadAttempt) {
        if (objectId != null) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.queryScriptRunning(objectId, itemId)
            }
        }
        if (loadMode == LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY) {
            hasLoadedSource = false
            loadError = null
            statusText = null
            statusIsError = false
            loading = false
            return@LaunchedEffect
        }
        if (missingRestoredDraft) {
            hasLoadedSource = false
            savedDraftToken = null
            missingRestoredDraft = false
        }
        if (!LslScriptEditorLogic.shouldFetchSource(hasLoadedSource = hasLoadedSource, loadAttempt = loadAttempt)) {
            loading = false
            return@LaunchedEffect
        }
        when (loadMode) {
            LslScriptLoadMode.NEW_SCRIPT_TEMPLATE -> {
                val starter = LslScriptEditorLogic.defaultSourceFor(scriptTarget)
                updateSource(starter)
                baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(starter)
                editorValue = TextFieldValue(starter)
                editHistory.clear()
                historyVersion += 1
                hasLoadedSource = true
                loadError = null
                statusText = null
                statusIsError = false
                loading = false
            }

            LslScriptLoadMode.MISSING_ASSET_ERROR -> {
                val detail = context.getString(R.string.world_lsl_script_editor_missing_asset_error)
                hasLoadedSource = false
                loadError = detail
                statusText = context.getString(R.string.world_lsl_script_editor_download_failed, detail)
                statusIsError = true
                loading = false
            }

            LslScriptLoadMode.VIEWER_ASSET,
            LslScriptLoadMode.TASK_TRANSFER,
            -> {
                loading = true
                loadError = null
                try {
                    val rawText = if (loadMode == LslScriptLoadMode.TASK_TRANSFER) {
                        host.session.fetchTaskAssetText(
                            taskId = requireNotNull(objectId),
                            itemId = itemId,
                            assetType = 10,
                            ownerId = ownerId,
                            assetId = assetId,
                        )
                    } else {
                        host.session.fetchAssetText(requireNotNull(assetId), assetType = 10)
                    }
                    val decoded = LslUnprocessedBlockCodec.decode(rawText)
                    val detectedTarget = LslScriptEditorLogic.detectLikelyTarget(
                        source = decoded.unprocessedSource,
                        scriptName = scriptName,
                        supportsSlua = supportsSlua,
                        fallback = scriptTarget,
                    )
                    val text = if (detectedTarget.language == ScriptLanguage.LSL && decoded.hasUnprocessedBlock) {
                        decoded.unprocessedSource
                    } else {
                        rawText
                    }
                    updateSource(text)
                    baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(text)
                    editorValue = TextFieldValue(text)
                    editHistory.clear()
                    historyVersion += 1
                    scriptTarget = detectedTarget
                    hasLoadedSource = true
                    loadError = null
                    statusText = null
                    statusIsError = false
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    val detail = err.message?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.world_lsl_script_editor_load_error_fallback)
                    hasLoadedSource = false
                    loadError = detail
                    statusText = context.getString(R.string.world_lsl_script_editor_download_failed, detail)
                    statusIsError = true
                } finally {
                    loading = false
                }
            }

            LslScriptLoadMode.TASK_RESTRICTED_READ_ONLY -> {
                loading = false
            }
        }
    }

    val activeHighlightRanges = if (showSearchToolbar) searchMatches else emptyList()
    val syntaxCache = remember { LslSyntaxSpanCache() }
    val lslTransformation = remember(
        scriptTarget.language,
        cs.primary,
        cs.onPrimary,
        cs.secondary,
        cs.tertiary,
        cs.secondaryContainer,
        cs.onSecondaryContainer,
        lp.ok,
        lp.mutedOnSurface,
        activeHighlightRanges,
        resolvedMatchIndex,
        syntaxCache,
    ) {
        LslSyntaxTransformation.fromTheme(
            colorScheme = cs,
            linkpointColors = lp,
            language = scriptTarget.language,
            matchRanges = activeHighlightRanges,
            activeMatchIndex = resolvedMatchIndex,
            syntaxCache = syntaxCache,
        )
    }

    val vmLabel = when (scriptTarget) {
        ScriptTarget.MONO -> stringResource(R.string.world_lsl_script_editor_mono)
        ScriptTarget.LSL2 -> stringResource(R.string.world_lsl_script_editor_lsl2)
        ScriptTarget.SLUA -> stringResource(R.string.world_lsl_script_editor_slua)
    }
    val activeLanguageLabel = when (scriptTarget) {
        ScriptTarget.MONO -> stringResource(R.string.world_lsl_script_editor_lang_mono)
        ScriptTarget.LSL2 -> stringResource(R.string.world_lsl_script_editor_lang_lsl2)
        ScriptTarget.SLUA -> stringResource(R.string.world_lsl_script_editor_lang_slua)
    }
    val selectScriptTarget: (ScriptTarget) -> Unit = { nextTarget ->
        if (nextTarget != ScriptTarget.SLUA || supportsSlua) {
            val previousLanguage = scriptTarget.language
            scriptTarget = nextTarget
            if (previousLanguage != nextTarget.language &&
                !isDirty &&
                LslScriptEditorLogic.isStarterTemplate(source)
            ) {
                val starter = LslScriptEditorLogic.defaultSourceFor(nextTarget)
                updateSource(starter)
                baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(starter)
                editorValue = TextFieldValue(starter)
                editHistory.clear()
                historyVersion += 1
            }
        }
    }
    val filePermissions = ScriptFileTransferLogic.resolvePermissions(
        canShowEditorTools = canShowEditorTools,
        readOnly = readOnly,
        canCopy = canCopy,
        activeTab = activeTab,
        isLslTarget = isLslTarget,
        preprocessorEnabled = preprocConfig.enabled,
        hasPreprocessedOutput = preprocResult?.preprocessedCode != null,
        preprocessorRunning = preprocRunning,
    )

    val openScriptFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || !filePermissions.canLoadFromFile) return@rememberLauncherForActivityResult
        val _ = scope.launch {
            try {
                val (bytes, displayName) = withContext(Dispatchers.IO) {
                    val data = context.contentResolver.openInputStream(uri)?.use { stream ->
                        ScriptFileTransferLogic.readBoundedBytes(stream)
                    }
                    val name = resolveScriptDisplayFileName(context, uri)
                    data to name
                }
                if (bytes == null) {
                    statusText = context.getString(R.string.world_lsl_script_editor_file_load_open_failed)
                    statusIsError = true
                } else {
                    when (val decoded = ScriptFileTransferLogic.decodeImportedScript(bytes)) {
                        is ScriptFileDecodeResult.Success -> {
                            if (dictationState is DictationState.Listening || dictationHasPreview) {
                                dictationController.cancel()
                                if (dictationHasPreview && !readOnly) {
                                    editorValue = dictationBaseValue
                                    updateSource(dictationBaseValue.text)
                                }
                                dictationHasPreview = false
                            }
                            applyEditorEdit(TextFieldValue(text = decoded.text, selection = TextRange(0)), false)
                            compileErrors = emptyList()
                            compilePreprocessorDiagnostics = emptyList()
                            val label = displayName?.takeIf { it.isNotBlank() }
                                ?: ScriptFileTransferLogic.suggestedExportFileName(
                                    scriptName = scriptName,
                                    language = scriptTarget.language,
                                )
                            statusText = context.getString(R.string.world_lsl_script_editor_file_loaded, label)
                            statusIsError = false
                        }

                        is ScriptFileDecodeResult.Error.TooLarge -> {
                            statusText = context.getString(
                                R.string.world_lsl_script_editor_file_load_too_large,
                                ScriptFileTransferLogic.MAX_SCRIPT_FILE_KIB,
                            )
                            statusIsError = true
                        }

                        ScriptFileDecodeResult.Error.InvalidUtf8 -> {
                            statusText = context.getString(R.string.world_lsl_script_editor_file_load_invalid_utf8)
                            statusIsError = true
                        }

                        ScriptFileDecodeResult.Error.BinaryContent -> {
                            statusText = context.getString(R.string.world_lsl_script_editor_file_load_binary)
                            statusIsError = true
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                statusText = context.getString(
                    R.string.world_lsl_script_editor_file_load_failed,
                    e.toUserFacingError(context = context, logTag = "LslScriptEditor"),
                )
                statusIsError = true
            }
        }
    }

    val saveScriptFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null || !filePermissions.canSaveToFile) return@rememberLauncherForActivityResult
        val exportText = if (pendingExportKind == ScriptExportKind.PREPROCESSED) {
            preprocResult?.preprocessedCode ?: return@rememberLauncherForActivityResult
        } else {
            source
        }
        val fallbackName = pendingExportFileName.ifBlank {
            ScriptFileTransferLogic.suggestedExportFileName(
                scriptName = scriptName,
                language = scriptTarget.language,
                preprocessed = pendingExportKind == ScriptExportKind.PREPROCESSED,
            )
        }
        val _ = scope.launch {
            val (result, displayName) = withContext(Dispatchers.IO) {
                val writeResult = SafDocumentWriter.writeText(
                    context = context,
                    uri = uri,
                    content = exportText,
                    openErrorMessage = context.getString(R.string.world_lsl_script_editor_file_save_open_failed),
                )
                val name = resolveScriptDisplayFileName(context, uri)
                writeResult to name
            }
            result.fold(
                onSuccess = {
                    val label = displayName?.takeIf { it.isNotBlank() } ?: fallbackName
                    statusText = context.getString(R.string.world_lsl_script_editor_file_saved, label)
                    statusIsError = false
                },
                onFailure = { err ->
                    statusText = context.getString(
                        R.string.world_lsl_script_editor_file_save_failed,
                        err.toUserFacingError(context = context, logTag = "LslScriptEditor"),
                    )
                    statusIsError = true
                },
            )
        }
    }

    val launchOpenScriptFile: () -> Unit = {
        val _ = openScriptFileLauncher.safeLaunch(ScriptFileTransferLogic.OPEN_DOCUMENT_MIME_TYPES) {
            statusText = context.getString(R.string.picker_file_unavailable)
            statusIsError = true
        }
    }

    val requestLoadFromFile: () -> Unit = {
        if (filePermissions.canLoadFromFile) {
            if (isDirty) {
                showLoadOverwriteConfirm = true
            } else {
                launchOpenScriptFile()
            }
        }
    }

    val requestSaveToFile: (ScriptExportKind) -> Unit = { kind ->
        val allowed = when (kind) {
            ScriptExportKind.SOURCE -> filePermissions.canSaveToFile
            ScriptExportKind.PREPROCESSED -> filePermissions.canSavePreprocessed
        }
        if (allowed) {
            val suggested = ScriptFileTransferLogic.suggestedExportFileName(
                scriptName = scriptName,
                language = scriptTarget.language,
                preprocessed = kind == ScriptExportKind.PREPROCESSED,
            )
            pendingExportKind = kind
            pendingExportFileName = suggested
            val _ = saveScriptFileLauncher.safeLaunch(suggested) {
                statusText = context.getString(R.string.picker_file_unavailable)
                statusIsError = true
            }
        }
    }

    val scriptStatusLabel = if (isTaskScript) {
        if (running) {
            stringResource(R.string.world_lsl_script_editor_status_running, vmLabel)
        } else {
            stringResource(R.string.world_lsl_script_editor_status_stopped, vmLabel)
        }
    } else {
        stringResource(R.string.world_lsl_script_editor_status_inventory, vmLabel)
    }

    ThemedDialog(
        title = scriptName,
        subtitle = scriptStatusLabel,
        onDismissRequest = requestDismiss,
        canDismiss = dismissAction == LslEditorDismissAction.DISMISS,
        onDismissBlocked = {
            if (dismissAction == LslEditorDismissAction.CONFIRM_DISCARD) {
                showDiscardConfirm = true
            }
        },
        accentColor = if (!isTaskScript || running) cs.primary else cs.error,
        widthFraction = 0.96f,
        maxWidth = 920.dp,
        applyReadingMeasure = false,
        maxHeight = Dp.Unspecified,
        fillMaxHeight = true,
        scrollableBody = false,
        closeTestTag = "lsl_close_button",
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
        headerActions = {
            if (readOnly) {
                Text(
                    text = stringResource(R.string.world_lsl_script_editor_read_only_badge),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("lsl_read_only_badge"),
                )
            }
            if (isDirty) {
                Text(
                    text = stringResource(R.string.world_lsl_script_editor_unsaved_changes),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.tertiary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("lsl_unsaved_indicator"),
                )
            }
            if (objectId != null) {
                ThemedChip(
                    selected = running,
                    enabled = isConnected && canControlScript,
                    onClick = {
                        if (!canControlScript) return@ThemedChip
                        val next = !running
                        try {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = {
                                        statusText = it
                                        statusIsError = true
                                    },
                                ) {
                                    host.session.setScriptRunning(objectId, itemId, next)
                                }
                            ) {
                                running = next
                            }
                        } catch (e: IllegalArgumentException) {
                            statusText = e.message?.takeIf { it.isNotBlank() }
                                ?: context.getString(R.string.world_build_studio_features_read_only)
                            statusIsError = true
                        }
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (running) LinkpointIcons.Media.Play else Icons.Filled.Stop,
                            contentDescription = if (running) {
                                stringResource(R.string.world_lsl_script_editor_running)
                            } else {
                                stringResource(R.string.world_lsl_script_editor_stopped)
                            },
                        )
                    },
                    label = {
                        Text(
                            if (running) {
                                stringResource(R.string.world_lsl_script_editor_running)
                            } else {
                                stringResource(R.string.world_lsl_script_editor_stopped)
                            },
                        )
                    },
                    modifier = Modifier.testTag("lsl_running_toggle"),
                )
            }
            if (!readOnly) {
                ScriptTargetSelectorChip(
                    scriptTarget = scriptTarget,
                    vmLabel = vmLabel,
                    supportsSlua = supportsSlua,
                    onSelectTarget = selectScriptTarget,
                )
            }
        },
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
            val useCompactBodyScroll = maxHeight < 280.dp
            Column(
                modifier = if (useCompactBodyScroll) {
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                } else {
                    Modifier.fillMaxSize()
                },
            ) {
                if (!isConnected) {
                    SimulatorReconnectingBanner(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        testTag = "lsl_reconnecting_banner",
                    )
                }

                // Persistent language label strip (WCAG 2.2 SC 3.3.2) + Undo/Redo/Snippets/Find toolbar
                val canUndo = remember(historyVersion) { editHistory.canUndo }
                val canRedo = remember(historyVersion) { editHistory.canRedo }
                val availableSnippets = remember(scriptTarget.language) {
                    LslScriptEditorLogic.snippetsFor(scriptTarget.language)
                }
                ScriptEditorToolbar(
                    activeLanguageLabel = activeLanguageLabel,
                    canShowEditorTools = canShowEditorTools,
                    readOnly = readOnly || activeTab == LslEditorTab.PREPROCESSED,
                    canUndo = canUndo,
                    canRedo = canRedo,
                    availableSnippets = availableSnippets,
                    showSearchToolbar = showSearchToolbar,
                    lintIssueCount = lintDiagnostics.size,
                    lintBannerExpanded = showLocalLintBanner && lintDiagnostics.isNotEmpty(),
                    showDictateButton = !readOnly && speechRecognitionAvailable,
                    isDictating = dictationState is DictationState.Listening,
                    onToggleLintBanner = {
                        if (lintDiagnostics.isNotEmpty()) {
                            showLocalLintBanner = !showLocalLintBanner
                        } else {
                            showLocalLintBanner = false
                        }
                    },
                    onToggleDictation = {
                        if (dictationState is DictationState.Listening) {
                            dictationController.stopListening()
                        } else {
                            dictateMicRequester.request(
                                onGranted = { startScriptDictation() },
                                onDenied = {
                                    statusText = micPermissionDeniedMsg
                                    statusIsError = true
                                },
                            )
                        }
                    },
                    onUndo = performUndo,
                    onRedo = performRedo,
                    onInsertSnippet = { snippet ->
                        applyEditorEdit(LslScriptEditorLogic.insertAtCursor(editorValue, snippet.body), false)
                    },
                    onToggleSearch = { showSearchToolbar = !showSearchToolbar },
                    showPreprocessorControl = canShowEditorTools && isLslTarget,
                    preprocConfig = preprocConfig,
                    preprocStripVisible = showPreprocStrip || activeTab == LslEditorTab.PREPROCESSED,
                    onTogglePreprocStrip = { showPreprocStrip = !showPreprocStrip },
                    onUpdatePreprocConfig = { host.updateLslPreprocessorConfig(it) },
                    canLoadFromFile = filePermissions.canLoadFromFile,
                    canSaveToFile = filePermissions.canSaveToFile,
                    showSavePreprocessed = filePermissions.showSavePreprocessed,
                    canSavePreprocessed = filePermissions.canSavePreprocessed,
                    onLoadFromFile = requestLoadFromFile,
                    onSaveToFile = { requestSaveToFile(ScriptExportKind.SOURCE) },
                    onSavePreprocessedLsl = { requestSaveToFile(ScriptExportKind.PREPROCESSED) },
                )

                if (canShowEditorTools && isLslTarget) {
                    LslEditorSegmentedTabs(
                        activeTab = activeTab,
                        onSelectTab = { activeTab = it },
                    )
                    AnimatedVisibility(visible = showPreprocStrip || activeTab == LslEditorTab.PREPROCESSED) {
                        LslPreprocessorSummaryStrip(
                            config = preprocConfig,
                            resolvedIncludesCount = preprocResult?.resolvedIncludes?.size ?: 0,
                            onUpdateConfig = { host.updateLslPreprocessorConfig(it) },
                        )
                    }
                }

                AnimatedVisibility(visible = showSearchToolbar && canShowEditorTools) {
                    LslSearchAndReplaceToolbar(
                        host = host,
                        readOnly = readOnly,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { next ->
                            searchQuery = next
                            activeMatchIndex = 0
                            val nextMatches = LslScriptEditorLogic.findMatches(source, next, matchCase)
                            if (nextMatches.isNotEmpty()) {
                                val first = nextMatches.first()
                                scrollToOffset(first.first, first.last + 1)
                            }
                        },
                        matchCase = matchCase,
                        onToggleMatchCase = {
                            matchCase = !matchCase
                            activeMatchIndex = 0
                        },
                        resolvedMatchIndex = resolvedMatchIndex,
                        matchCount = searchMatches.size,
                        onPrevMatch = {
                            val prevIdx = LslScriptEditorLogic.stepMatchIndex(
                                currentIndex = resolvedMatchIndex,
                                matchCount = searchMatches.size,
                                delta = -1,
                            )
                            jumpToMatch(prevIdx)
                        },
                        onNextMatch = {
                            val nextIdx = LslScriptEditorLogic.stepMatchIndex(
                                currentIndex = resolvedMatchIndex,
                                matchCount = searchMatches.size,
                                delta = 1,
                            )
                            jumpToMatch(nextIdx)
                        },
                        showReplaceRow = showReplaceRow,
                        onToggleReplaceRow = { showReplaceRow = !showReplaceRow },
                        onCloseSearch = { showSearchToolbar = false },
                        replaceQuery = replaceQuery,
                        onReplaceQueryChange = { replaceQuery = it },
                        onReplaceCurrent = {
                            val result = LslScriptEditorLogic.replaceMatch(
                                source = source,
                                matches = searchMatches,
                                activeIndex = resolvedMatchIndex,
                                replacement = replaceQuery,
                            )
                            if (result.replacedCount > 0) {
                                val remaining = LslScriptEditorLogic.findMatches(result.text, searchQuery, matchCase)
                                val nextIdx = if (remaining.isEmpty()) 0 else resolvedMatchIndex.coerceIn(0, remaining.lastIndex)
                                activeMatchIndex = nextIdx
                                applyEditorEdit(
                                    TextFieldValue(
                                        text = result.text,
                                        selection = TextRange(result.cursorOffset.coerceIn(0, result.text.length)),
                                    ),
                                    false,
                                )
                            }
                        },
                        onReplaceAll = {
                            val result = LslScriptEditorLogic.replaceAll(
                                source = source,
                                query = searchQuery,
                                replacement = replaceQuery,
                                matchCase = matchCase,
                            )
                            if (result.replacedCount > 0) {
                                activeMatchIndex = 0
                                applyEditorEdit(
                                    TextFieldValue(
                                        text = result.text,
                                        selection = TextRange(result.cursorOffset.coerceIn(0, result.text.length)),
                                    ),
                                    false,
                                )
                            }
                        },
                        goToLineInput = goToLineInput,
                        onGoToLineInputChange = { raw ->
                            goToLineInput = raw.filter(Char::isDigit).take(7)
                        },
                        onGoToLine = performGoToLine,
                    )
                }

                // Code editor body with tabular line numbers or non-destructive load recovery
                Box(
                    modifier = (if (useCompactBodyScroll) Modifier.heightIn(min = 160.dp) else Modifier.weight(1f))
                        .fillMaxWidth()
                        .background(cs.surfaceContainerLowest),
                ) {
                    val currentLoadError = loadError
                    when {
                        isRestrictedTaskReadOnly -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .widthIn(max = 340.dp)
                                    .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = LocalLinkpointDensity.current.sectionSpacing)
                                    .testTag("lsl_read_only_state"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(LocalLinkpointLook.current.badgeShape)
                                        .background(cs.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.System.Locked,
                                        contentDescription = null,
                                        tint = cs.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
                                Text(
                                    text = stringResource(R.string.world_lsl_script_editor_read_only_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = cs.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.linkpointHeading(),
                                )
                                Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                                Text(
                                    text = stringResource(R.string.world_lsl_script_editor_read_only_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }

                        loading -> {
                            LinkpointLoadingState(
                                label = stringResource(R.string.world_lsl_script_editor_loading),
                                layout = LinkpointLoadingLayout.Block,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        currentLoadError != null -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .widthIn(max = 360.dp)
                                    .fillMaxWidth()
                                    .then(if (useCompactBodyScroll) Modifier else Modifier.verticalScroll(rememberScrollState()))
                                    .padding(horizontal = LocalLinkpointDensity.current.controlHorizontalPadding, vertical = LocalLinkpointDensity.current.sectionSpacing)
                                    .testTag("lsl_load_error_state"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(LocalLinkpointLook.current.badgeShape)
                                        .background(cs.subtleContainerTint(ContainerTone.ERROR)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Warning,
                                        contentDescription = null,
                                        tint = cs.error,
                                    )
                                }
                                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
                                Text(
                                    text = stringResource(R.string.world_lsl_script_editor_load_error_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = cs.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .linkpointHeading(),
                                )
                                Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                                Text(
                                    text = stringResource(
                                        R.string.world_lsl_script_editor_load_error_body,
                                        currentLoadError.trimEnd('.'),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(Modifier.height(LocalLinkpointDensity.current.sectionSpacing))
                                ThemedButton(
                                    onClick = {
                                        loadError = null
                                        statusText = null
                                        statusIsError = false
                                        loading = true
                                        loadAttempt += 1
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("lsl_retry_button"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.padding(end = 6.dp),
                                    )
                                    Text(stringResource(R.string.world_lsl_script_editor_retry))
                                }
                            }
                        }

                        else -> {
                            if (isLslTarget && activeTab == LslEditorTab.PREPROCESSED) {
                                LslPreprocessedPreviewPane(
                                    config = preprocConfig,
                                    result = preprocResult,
                                    isRunning = preprocRunning,
                                    lslTransformation = lslTransformation,
                                )
                            } else {
                                val lineNumbersText = remember(lineCount) {
                                    (1..lineCount).joinToString("\n")
                                }
                                val editorCodeStyle = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(vScroll)
                                        .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                                ) {
                                    Text(
                                        text = lineNumbersText,
                                        style = editorCodeStyle.copy(
                                            fontFeatureSettings = "tnum",
                                            color = lp.mutedOnSurface,
                                        ),
                                        modifier = Modifier
                                            .width(44.dp)
                                            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .fillMaxHeight()
                                            .background(cs.outlineVariant.copy(alpha = 0.4f)),
                                    )
                                    val lslSourceCd = stringResource(R.string.world_lsl_source_code_cd)
                                    val editorBringIntoViewRequester = remember { BringIntoViewRequester() }
                                    var editorHasFocus by remember { mutableStateOf(false) }
                                    LaunchedEffect(editorHasFocus, editorValue.selection, textLayoutResult) {
                                        if (!editorHasFocus) return@LaunchedEffect
                                        val layout = textLayoutResult
                                        if (layout != null) {
                                            val cursorOffset = editorValue.selection.end.coerceIn(0, layout.layoutInput.text.length)
                                            val cursorRect = layout.getCursorRect(cursorOffset)
                                            editorBringIntoViewRequester.bringIntoView(cursorRect)
                                        } else {
                                            editorBringIntoViewRequester.bringIntoView()
                                        }
                                    }
                                    val editorInteractionSource = remember { MutableInteractionSource() }
                                    BasicTextField(
                                        value = editorValue,
                                        onValueChange = { next ->
                                            if (!readOnly) {
                                                applyEditorEdit(next, true)
                                            } else {
                                                editorValue = next.copy(text = source)
                                            }
                                        },
                                        readOnly = readOnly,
                                        interactionSource = editorInteractionSource,
                                        onTextLayout = { textLayoutResult = it },
                                        textStyle = editorCodeStyle.copy(
                                            color = cs.onSurface,
                                        ),
                                        cursorBrush = SolidColor(cs.primary),
                                        visualTransformation = lslTransformation,
                                        modifier = Modifier
                                            .weight(1f)
                                            .linkpointFocusRing(interactionSource = editorInteractionSource)
                                            .horizontalScroll(hScroll)
                                            .bringIntoViewRequester(editorBringIntoViewRequester)
                                            .onFocusChanged { focusState ->
                                                editorHasFocus = focusState.hasFocus
                                                if (focusState.hasFocus) {
                                                    val _ = scope.launch {
                                                        val layout = textLayoutResult
                                                        if (layout != null) {
                                                            val cursorOffset = editorValue.selection.end
                                                                .coerceIn(0, layout.layoutInput.text.length)
                                                            editorBringIntoViewRequester.bringIntoView(
                                                                layout.getCursorRect(cursorOffset),
                                                            )
                                                        } else {
                                                            editorBringIntoViewRequester.bringIntoView()
                                                        }
                                                    }
                                                }
                                            }
                                            .padding(horizontal = LocalLinkpointDensity.current.listSpacing)
                                            .worldTextInputFocus(host.worldInput)
                                            .semantics {
                                                contentDescription = lslSourceCd
                                            }
                                            .testTag("lsl_source_input"),
                                    )
                                }
                            }
                        }
                    }
                }

                // IME-docked assistant bars (signature hint + autocomplete) & symbol accessory bar
                if (canShowEditorTools && !readOnly && activeTab == LslEditorTab.SOURCE) {
                    activeSignatureHint?.let { hint ->
                        ScriptSignatureHintBar(hint = hint)
                    }
                    if (autocompleteSuggestions.isNotEmpty()) {
                        ScriptAutocompleteStrip(
                            suggestions = autocompleteSuggestions,
                            onSelectSuggestion = { item ->
                                val applied = ScriptAssistantEngine.applyCompletion(editorValue.text, item)
                                applyEditorEdit(
                                    TextFieldValue(
                                        text = applied.text,
                                        selection = TextRange(applied.cursorOffset),
                                    ),
                                    false,
                                )
                            },
                        )
                    }
                    ScriptSymbolAccessoryBar(
                        onIndent = { applyEditorEdit(LslScriptEditorLogic.indentSelection(editorValue), false) },
                        onOutdent = { applyEditorEdit(LslScriptEditorLogic.outdentSelection(editorValue), false) },
                        onInsertSymbol = { symbol ->
                            applyEditorEdit(LslScriptEditorLogic.insertAtCursor(editorValue, symbol), false)
                        },
                    )
                }

                val performSimulatorSave: () -> Unit = {
                    if (dictationState is DictationState.Listening) {
                        dictationController.cancel()
                    }
                    pendingUploadConfirm = false
                    showLocalLintBanner = false
                    saving = true
                    compileErrors = emptyList()
                    compilePreprocessorDiagnostics = emptyList()
                    statusText = context.getString(R.string.world_lsl_script_editor_status_compiling)
                    statusIsError = false
                    scope.launch {
                        try {
                            val res = if (objectId != null) {
                                host.session.saveTaskScript(
                                    taskId = objectId,
                                    itemId = itemId,
                                    source = source,
                                    target = scriptTarget,
                                    running = running,
                                    scriptName = scriptName,
                                    preprocess = isLslTarget,
                                    preprocessorConfig = preprocConfig,
                                )
                            } else {
                                host.session.saveAgentScript(
                                    itemId = itemId,
                                    source = source,
                                    target = scriptTarget,
                                    scriptName = scriptName,
                                    preprocess = isLslTarget,
                                    preprocessorConfig = preprocConfig,
                                )
                            }
                            compileErrors = res.errors
                            compilePreprocessorDiagnostics = res.preprocessorDiagnostics
                            if (res.compiled) {
                                baselineFingerprint = LslScriptEditorLogic.sourceFingerprint(source)
                                statusIsError = false
                                statusText = when {
                                    isTaskScript && res.running ->
                                        context.getString(R.string.world_lsl_script_editor_status_compiled_running)

                                    isTaskScript ->
                                        context.getString(R.string.world_lsl_script_editor_status_compiled_stopped)

                                    else ->
                                        context.getString(R.string.world_lsl_script_editor_status_compiled_inventory)
                                }
                            } else {
                                statusIsError = true
                                val errorCount = if (res.preprocessorDiagnostics.isNotEmpty()) {
                                    res.preprocessorDiagnostics.size
                                } else {
                                    res.errors.size
                                }
                                statusText = context.resources.getQuantityString(
                                    R.plurals.world_lsl_script_editor_status_compile_failed,
                                    errorCount,
                                    errorCount,
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (err: Exception) {
                            statusIsError = true
                            statusText = if (err is IllegalStateException) {
                                disconnectedMsg
                            } else {
                                err.message?.takeIf { it.isNotBlank() }
                                    ?: context.getString(R.string.world_lsl_script_editor_status_save_failed)
                            }
                        } finally {
                            saving = false
                        }
                    }
                }

                val formattedCompileErrors = if (compilePreprocessorDiagnostics.isNotEmpty()) {
                    compilePreprocessorDiagnostics.map { formatLslPreprocessorDiagnostic(context, it) }
                } else {
                    compileErrors
                }
                val previewDiagnostics = if (isLslTarget && preprocConfig.enabled && activeTab == LslEditorTab.PREPROCESSED) {
                    preprocResult?.diagnostics.orEmpty().map { formatLslPreprocessorDiagnostic(context, it) }
                } else {
                    emptyList()
                }
                val displayedErrors = if (formattedCompileErrors.isNotEmpty()) formattedCompileErrors else previewDiagnostics
                val showingLocalLint = showLocalLintBanner && lintDiagnostics.isNotEmpty() && displayedErrors.isEmpty()
                if (displayedErrors.isNotEmpty() || !statusText.isNullOrBlank() || showingLocalLint) {
                    val hasErrorStatus = statusIsError || displayedErrors.isNotEmpty() || showingLocalLint
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .background(
                                if (hasErrorStatus) cs.errorContainer.copy(alpha = 0.4f) else cs.surfaceContainerLow, // guardrail-allow-container-alpha: legacy LSL error banner verified by LslScriptEditorLogicTest
                            )
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp)
                            .then(
                                if (hasErrorStatus) {
                                    Modifier.linkpointAssertiveAlert()
                                } else {
                                    Modifier.linkpointPoliteStatus()
                                },
                            )
                            .testTag("lsl_status_banner"),
                    ) {
                        statusText?.let { status ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (hasErrorStatus) {
                                    Icon(
                                        imageVector = Icons.Filled.ErrorOutline,
                                        contentDescription = null,
                                        tint = cs.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (hasErrorStatus) cs.error else cs.primary,
                                )
                            }
                        }
                        if (showingLocalLint) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.BadgeAlert,
                                        contentDescription = null,
                                        tint = cs.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = pluralStringResource(
                                            R.plurals.world_lsl_script_editor_local_lint_banner_title,
                                            lintDiagnostics.size,
                                            lintDiagnostics.size,
                                        ),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = cs.error,
                                    )
                                }
                                if (pendingUploadConfirm && !readOnly && isConnected && canSave) {
                                    ThemedButton(
                                        onClick = performSimulatorSave,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lsl_upload_anyway_button"),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.world_lsl_script_editor_upload_anyway),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            lintDiagnostics.forEachIndexed { index, diag ->
                                val jumpLabel = stringResource(
                                    R.string.world_lsl_script_editor_jump_to_error_action,
                                    diag.line,
                                    diag.column,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .audioClickable(
                                            role = Role.Button,
                                            onClickLabel = jumpLabel,
                                        ) {
                                            activeTab = LslEditorTab.SOURCE
                                            val offset = LslScriptEditorLogic.lineColToOffset(
                                                source = source,
                                                line = diag.line,
                                                col = diag.column,
                                            )
                                            scrollToOffset(offset, offset)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 6.dp)
                                        .testTag("lsl_local_lint_row_$index"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    Text(
                                        text = formatScriptLintDiagnostic(context, diag),
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                        color = cs.error,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.ChevronRight,
                                        contentDescription = null,
                                        tint = cs.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        displayedErrors.forEachIndexed { index, err ->
                            val parsedLocation = remember(err) {
                                LslScriptEditorLogic.parseCompileErrorLocation(err)
                            }
                            if (parsedLocation != null) {
                                val jumpLabel = stringResource(
                                    R.string.world_lsl_script_editor_jump_to_error_action,
                                    parsedLocation.line,
                                    parsedLocation.col,
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .audioClickable(
                                            role = Role.Button,
                                            onClickLabel = jumpLabel,
                                        ) {
                                            activeTab = LslEditorTab.SOURCE
                                            val offset = LslScriptEditorLogic.lineColToOffset(
                                                source = source,
                                                line = parsedLocation.line,
                                                col = parsedLocation.col,
                                            )
                                            scrollToOffset(offset, offset)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 6.dp)
                                        .testTag("lsl_compile_error_row_$index"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                        color = cs.error,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = null,
                                        tint = cs.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                    color = cs.error,
                                )
                            }
                        }
                    }
                }

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                ThemedFlowActionRow(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                ) {
                    if (objectId != null) {
                        ThemedButton(
                            enabled = isConnected && canControlScript,
                            onClick = {
                                if (!canControlScript) return@ThemedButton
                                try {
                                    if (runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = {
                                                statusText = it
                                                statusIsError = true
                                            },
                                        ) {
                                            host.session.resetScript(objectId, itemId)
                                        }
                                    ) {
                                        statusText = context.getString(R.string.world_lsl_script_editor_status_reset_sent)
                                        statusIsError = false
                                    }
                                } catch (e: IllegalArgumentException) {
                                    statusText = e.message?.takeIf { it.isNotBlank() }
                                        ?: context.getString(R.string.world_build_studio_features_read_only)
                                    statusIsError = true
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_reset_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                            Text(stringResource(R.string.world_lsl_script_editor_reset))
                        }
                    }
                    if (readOnly) {
                        ThemedButton(
                            onClick = requestDismiss,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(stringResource(R.string.world_lsl_script_editor_close))
                        }
                    } else {
                        ThemedButton(
                            enabled = isConnected && canSave,
                            onClick = {
                                if (!host.session.isConnected()) {
                                    statusText = disconnectedMsg
                                    statusIsError = true
                                    return@ThemedButton
                                }
                                val currentDiagnostics = ScriptOfflineLinter.lint(source, scriptTarget.language)
                                lintDiagnostics = currentDiagnostics
                                if (currentDiagnostics.any { it.severity == ScriptLintSeverity.ERROR }) {
                                    compileErrors = emptyList()
                                    compilePreprocessorDiagnostics = emptyList()
                                    statusText = null
                                    statusIsError = false
                                    showLocalLintBanner = true
                                    pendingUploadConfirm = true
                                    return@ThemedButton
                                }
                                performSimulatorSave()
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_save_compile_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                            Text(
                                if (saving) {
                                    stringResource(R.string.world_lsl_script_editor_saving)
                                } else {
                                    stringResource(R.string.world_lsl_script_editor_save_compile)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDiscardConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_lsl_script_editor_discard_title),
            message = stringResource(R.string.world_lsl_script_editor_discard_body, scriptName),
            confirmLabel = stringResource(R.string.world_lsl_script_editor_discard_confirm),
            dismissLabel = stringResource(R.string.world_lsl_script_editor_discard_keep),
            onConfirm = {
                showDiscardConfirm = false
                host.scriptEditorDrafts.remove(itemId)
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "lsl_discard_confirm",
            dismissTestTag = "lsl_discard_cancel",
        )
    }

    if (showLoadOverwriteConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_lsl_script_editor_file_overwrite_title),
            message = stringResource(R.string.world_lsl_script_editor_file_overwrite_body, scriptName),
            confirmLabel = stringResource(R.string.world_lsl_script_editor_file_overwrite_confirm),
            dismissLabel = stringResource(R.string.world_lsl_script_editor_file_overwrite_cancel),
            onConfirm = {
                showLoadOverwriteConfirm = false
                launchOpenScriptFile()
            },
            onDismiss = { showLoadOverwriteConfirm = false },
            confirmTestTag = "lsl_file_overwrite_confirm",
            dismissTestTag = "lsl_file_overwrite_cancel",
        )
    }
}

@Composable
private fun ScriptTargetSelectorChip(
    scriptTarget: ScriptTarget,
    vmLabel: String,
    supportsSlua: Boolean,
    onSelectTarget: (ScriptTarget) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by remember { mutableStateOf(false) }
    val targetSelectorCd = stringResource(R.string.world_lsl_script_editor_target_selector_cd, vmLabel)
    Box {
        ThemedChip(
            selected = scriptTarget == ScriptTarget.SLUA || scriptTarget == ScriptTarget.MONO,
            onClick = { expanded = true },
            label = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(vmLabel)
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            },
            modifier = Modifier
                .semantics { contentDescription = targetSelectorCd }
                .testTag("lsl_target_selector"),
        )
        ThemedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.testTag("lsl_target_menu"),
        ) {
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.world_lsl_script_editor_target_mono)) },
                onClick = {
                    expanded = false
                    onSelectTarget(ScriptTarget.MONO)
                },
                selected = scriptTarget == ScriptTarget.MONO,
                modifier = Modifier.testTag("lsl_target_mono"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(R.string.world_lsl_script_editor_target_lsl2)) },
                onClick = {
                    expanded = false
                    onSelectTarget(ScriptTarget.LSL2)
                },
                selected = scriptTarget == ScriptTarget.LSL2,
                modifier = Modifier.testTag("lsl_target_lsl2"),
            )
            ThemedDropdownMenuItem(
                text = {
                    Column {
                        Text(stringResource(R.string.world_lsl_script_editor_target_slua))
                        if (!supportsSlua) {
                            Text(
                                text = stringResource(R.string.world_lsl_script_editor_slua_unavailable),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("lsl_target_slua_unavailable"),
                            )
                        }
                    }
                },
                enabled = supportsSlua,
                selected = scriptTarget == ScriptTarget.SLUA,
                onClick = {
                    expanded = false
                    onSelectTarget(ScriptTarget.SLUA)
                },
                modifier = Modifier.testTag("lsl_target_slua"),
            )
        }
    }
}

@Composable
private fun LslSearchAndReplaceToolbar(
    host: ViewerHost,
    readOnly: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    resolvedMatchIndex: Int,
    matchCount: Int,
    onPrevMatch: () -> Unit,
    onNextMatch: () -> Unit,
    showReplaceRow: Boolean,
    onToggleReplaceRow: () -> Unit,
    onCloseSearch: () -> Unit,
    replaceQuery: String,
    onReplaceQueryChange: (String) -> Unit,
    onReplaceCurrent: () -> Unit,
    onReplaceAll: () -> Unit,
    goToLineInput: String,
    onGoToLineInputChange: (String) -> Unit,
    onGoToLine: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerLow)
            .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp)
            .testTag("lsl_search_toolbar"),
    ) {
        val fontScale = currentEffectiveFontScale()
        val stackFindRow = shouldStackLslFindRow(innerWidth = maxWidth, fontScale = fontScale)
        val stackReplaceRow = shouldStackLslReplaceRow(innerWidth = maxWidth, fontScale = fontScale)

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            LslFindSection(
                host = host,
                stackRow = stackFindRow,
                readOnly = readOnly,
                searchQuery = searchQuery,
                onSearchQueryChange = onSearchQueryChange,
                matchCase = matchCase,
                onToggleMatchCase = onToggleMatchCase,
                resolvedMatchIndex = resolvedMatchIndex,
                matchCount = matchCount,
                onPrevMatch = onPrevMatch,
                onNextMatch = onNextMatch,
                showReplaceRow = showReplaceRow,
                onToggleReplaceRow = onToggleReplaceRow,
                onCloseSearch = onCloseSearch,
            )

            AnimatedVisibility(visible = showReplaceRow && !readOnly) {
                LslReplaceSection(
                    host = host,
                    stackRow = stackReplaceRow,
                    replaceQuery = replaceQuery,
                    onReplaceQueryChange = onReplaceQueryChange,
                    hasMatches = matchCount > 0,
                    onReplaceCurrent = onReplaceCurrent,
                    onReplaceAll = onReplaceAll,
                )
            }

            // Go-to-Line row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                ThemedTextField(
                    value = goToLineInput,
                    onValueChange = onGoToLineInputChange,
                    singleLine = true,
                    accessibilityLabel = stringResource(R.string.world_lsl_script_editor_goto_line_placeholder),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.world_lsl_script_editor_goto_line_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { onGoToLine() }),
                    modifier = Modifier
                        .widthIn(min = 104.dp, max = 148.dp)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("lsl_goto_line_input"),
                )
                ThemedButton(
                    enabled = goToLineInput.isNotBlank(),
                    onClick = onGoToLine,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = LocalLinkpointDensity.current.menuItemContentPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("lsl_goto_line_button"),
                ) {
                    Text(stringResource(R.string.world_lsl_script_editor_goto_action))
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        }
    }
}

@Composable
private fun LslFindSection(
    host: ViewerHost,
    stackRow: Boolean,
    readOnly: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    matchCase: Boolean,
    onToggleMatchCase: () -> Unit,
    resolvedMatchIndex: Int,
    matchCount: Int,
    onPrevMatch: () -> Unit,
    onNextMatch: () -> Unit,
    showReplaceRow: Boolean,
    onToggleReplaceRow: () -> Unit,
    onCloseSearch: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val hasMatches = matchCount > 0

    val findInput: @Composable (Modifier) -> Unit = { inputModifier ->
        ThemedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            singleLine = true,
            accessibilityLabel = stringResource(R.string.world_lsl_script_editor_find_placeholder),
            placeholder = {
                Text(
                    text = stringResource(R.string.world_lsl_script_editor_find_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onNextMatch() }),
            modifier = inputModifier
                .worldTextInputFocus(host.worldInput)
                .testTag("lsl_find_input"),
        )
    }

    val findActions: @Composable () -> Unit = {
        ThemedChip(
            selected = matchCase,
            onClick = onToggleMatchCase,
            label = {
                Text(
                    text = stringResource(R.string.world_lsl_script_editor_match_case_short),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics {
                    contentDescription = context.getString(R.string.world_lsl_script_editor_match_case)
                }
                .testTag("lsl_match_case_toggle"),
        )
        Text(
            text = LslScriptEditorLogic.formatMatchCounter(resolvedMatchIndex, matchCount),
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                fontFeatureSettings = "tnum",
            ),
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .testTag("lsl_match_counter"),
        )
        ThemedIconButton(
            enabled = hasMatches,
            onClick = onPrevMatch,
            modifier = Modifier.testTag("lsl_find_prev_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronUp,
                contentDescription = stringResource(R.string.world_lsl_script_editor_find_prev),
            )
        }
        ThemedIconButton(
            enabled = hasMatches,
            onClick = onNextMatch,
            modifier = Modifier.testTag("lsl_find_next_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Nav.ChevronDown,
                contentDescription = stringResource(R.string.world_lsl_script_editor_find_next),
            )
        }
        if (!readOnly) {
            if (showReplaceRow) {
                ThemedFilledTonalIconButton(
                    onClick = onToggleReplaceRow,
                    modifier = Modifier.testTag("lsl_replace_toggle_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.FindReplace,
                        contentDescription = stringResource(R.string.world_lsl_script_editor_replace_toggle),
                    )
                }
            } else {
                ThemedIconButton(
                    onClick = onToggleReplaceRow,
                    modifier = Modifier.testTag("lsl_replace_toggle_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.FindReplace,
                        contentDescription = stringResource(R.string.world_lsl_script_editor_replace_toggle),
                    )
                }
            }
        }
        ThemedIconButton(
            onClick = onCloseSearch,
            modifier = Modifier.testTag("lsl_search_close_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = stringResource(R.string.world_lsl_script_editor_close_search),
            )
        }
    }

    if (stackRow) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            findInput(Modifier.fillMaxWidth())
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                findActions()
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            findInput(Modifier.weight(1f))
            findActions()
        }
    }
}

@Composable
private fun LslReplaceSection(
    host: ViewerHost,
    stackRow: Boolean,
    replaceQuery: String,
    onReplaceQueryChange: (String) -> Unit,
    hasMatches: Boolean,
    onReplaceCurrent: () -> Unit,
    onReplaceAll: () -> Unit,
) {
    val replaceInput: @Composable (Modifier) -> Unit = { inputModifier ->
        ThemedTextField(
            value = replaceQuery,
            onValueChange = onReplaceQueryChange,
            singleLine = true,
            accessibilityLabel = stringResource(R.string.world_lsl_script_editor_replace_placeholder),
            placeholder = {
                Text(
                    text = stringResource(R.string.world_lsl_script_editor_replace_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = inputModifier
                .worldTextInputFocus(host.worldInput)
                .testTag("lsl_replace_input"),
        )
    }

    val replaceActions: @Composable () -> Unit = {
        ThemedButton(
            enabled = hasMatches,
            onClick = onReplaceCurrent,
            variant = ThemedButtonVariant.OUTLINED,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("lsl_replace_button"),
        ) {
            Text(stringResource(R.string.world_lsl_script_editor_replace_action))
        }
        ThemedButton(
            enabled = hasMatches,
            onClick = onReplaceAll,
            variant = ThemedButtonVariant.TONAL,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("lsl_replace_all_button"),
        ) {
            Text(stringResource(R.string.world_lsl_script_editor_replace_all_action))
        }
    }

    if (stackRow) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lsl_replace_row"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            replaceInput(Modifier.fillMaxWidth())
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                replaceActions()
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lsl_replace_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            replaceInput(Modifier.weight(1f))
            replaceActions()
        }
    }
}

@Composable
internal fun ScriptEditorToolbar(
    activeLanguageLabel: String,
    canShowEditorTools: Boolean,
    readOnly: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    availableSnippets: List<ScriptSnippet>,
    showSearchToolbar: Boolean,
    lintIssueCount: Int,
    lintBannerExpanded: Boolean,
    showDictateButton: Boolean,
    isDictating: Boolean,
    onToggleLintBanner: () -> Unit,
    onToggleDictation: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onInsertSnippet: (ScriptSnippet) -> Unit,
    onToggleSearch: () -> Unit,
    showPreprocessorControl: Boolean = false,
    preprocConfig: LslPreprocessorConfig = LslPreprocessorConfig(),
    preprocStripVisible: Boolean = false,
    onTogglePreprocStrip: () -> Unit = {},
    onUpdatePreprocConfig: ((LslPreprocessorConfig) -> LslPreprocessorConfig) -> Unit = {},
    canLoadFromFile: Boolean = false,
    canSaveToFile: Boolean = false,
    showSavePreprocessed: Boolean = false,
    canSavePreprocessed: Boolean = false,
    onLoadFromFile: () -> Unit = {},
    onSaveToFile: () -> Unit = {},
    onSavePreprocessedLsl: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    var showSnippetMenu by remember { mutableStateOf(false) }
    var showFileMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerLow)
            .padding(start = LocalLinkpointDensity.current.screenPadding, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Text(
            text = activeLanguageLabel,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(vertical = 4.dp)
                .testTag("lsl_source_label"),
        )
        if (canShowEditorTools) {
            ThemedFlowActionRow(
                modifier = Modifier.weight(1f),
                fillMaxWidth = false,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ScriptLintStatusBadge(
                    issueCount = lintIssueCount,
                    expanded = lintBannerExpanded,
                    onClick = onToggleLintBanner,
                )
                if (!readOnly && showDictateButton) {
                    if (isDictating) {
                        ThemedFilledTonalIconButton(
                            onClick = onToggleDictation,
                            modifier = Modifier.testTag("lsl_dictate_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_dictate_stop),
                            )
                        }
                    } else {
                        ThemedIconButton(
                            onClick = onToggleDictation,
                            modifier = Modifier.testTag("lsl_dictate_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Media.VoiceMic,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_dictate_start),
                            )
                        }
                    }
                }
                if (!readOnly) {
                    ThemedIconButton(
                        enabled = canUndo,
                        onClick = onUndo,
                        modifier = Modifier.testTag("lsl_undo_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Undo,
                            contentDescription = stringResource(R.string.world_lsl_script_editor_undo),
                        )
                    }
                    ThemedIconButton(
                        enabled = canRedo,
                        onClick = onRedo,
                        modifier = Modifier.testTag("lsl_redo_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Redo,
                            contentDescription = stringResource(R.string.world_lsl_script_editor_redo),
                        )
                    }
                    Box {
                        ThemedIconButton(
                            onClick = { showSnippetMenu = true },
                            modifier = Modifier.testTag("lsl_snippet_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.CodeScript,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_snippets),
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = showSnippetMenu,
                            onDismissRequest = { showSnippetMenu = false },
                            modifier = Modifier.testTag("lsl_snippet_menu"),
                        ) {
                            availableSnippets.forEach { snippet ->
                                ThemedDropdownMenuItem(
                                    text = {
                                        Text(
                                            text = snippet.label,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                            ),
                                        )
                                    },
                                    onClick = {
                                        showSnippetMenu = false
                                        onInsertSnippet(snippet)
                                    },
                                    modifier = Modifier.testTag("lsl_snippet_${snippet.id}"),
                                )
                            }
                        }
                    }
                }
                if (showSearchToolbar) {
                    ThemedFilledTonalIconButton(
                        onClick = onToggleSearch,
                        modifier = Modifier.testTag("lsl_search_toggle_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = stringResource(R.string.world_lsl_script_editor_find_toggle),
                        )
                    }
                } else {
                    ThemedIconButton(
                        onClick = onToggleSearch,
                        modifier = Modifier.testTag("lsl_search_toggle_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = stringResource(R.string.world_lsl_script_editor_find_toggle),
                        )
                    }
                }
                if (showPreprocessorControl) {
                    LslPreprocessorOptionsControl(
                        config = preprocConfig,
                        stripVisible = preprocStripVisible,
                        onToggleStrip = onTogglePreprocStrip,
                        onUpdateConfig = onUpdatePreprocConfig,
                    )
                }
                Box {
                    if (showFileMenu) {
                        ThemedFilledTonalIconButton(
                            onClick = { showFileMenu = false },
                            modifier = Modifier.testTag("lsl_file_menu_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.FolderOpen,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_file_menu),
                            )
                        }
                    } else {
                        ThemedIconButton(
                            onClick = { showFileMenu = true },
                            modifier = Modifier.testTag("lsl_file_menu_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.FolderOpen,
                                contentDescription = stringResource(R.string.world_lsl_script_editor_file_menu),
                            )
                        }
                    }
                    ThemedDropdownMenu(
                        expanded = showFileMenu,
                        onDismissRequest = { showFileMenu = false },
                        modifier = Modifier.testTag("lsl_file_menu"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_lsl_script_editor_file_load)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Inventory.FolderOpen,
                                    contentDescription = null,
                                )
                            },
                            enabled = canLoadFromFile,
                            onClick = {
                                showFileMenu = false
                                onLoadFromFile()
                            },
                            modifier = Modifier.testTag("lsl_file_load_item"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_lsl_script_editor_file_save)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Download,
                                    contentDescription = null,
                                )
                            },
                            enabled = canSaveToFile,
                            onClick = {
                                showFileMenu = false
                                onSaveToFile()
                            },
                            modifier = Modifier.testTag("lsl_file_save_item"),
                        )
                        if (showSavePreprocessed) {
                            ThemedDropdownMenuItem(
                                text = { Text(stringResource(R.string.world_lsl_script_editor_file_save_preprocessed)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Share,
                                        contentDescription = null,
                                    )
                                },
                                enabled = canSavePreprocessed,
                                onClick = {
                                    showFileMenu = false
                                    onSavePreprocessedLsl()
                                },
                                modifier = Modifier.testTag("lsl_file_save_preprocessed_item"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScriptSymbolAccessoryBar(
    onIndent: () -> Unit,
    onOutdent: () -> Unit,
    onInsertSymbol: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    val indentCd = stringResource(R.string.world_lsl_script_editor_indent)
    val outdentCd = stringResource(R.string.world_lsl_script_editor_outdent)
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .background(cs.surfaceContainerLow)
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp)
            .testTag("lsl_symbol_bar"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "indent") {
            SymbolAccessoryKey(
                label = "⇥",
                contentDesc = indentCd,
                testTag = "lsl_indent_button",
                onClick = onIndent,
            )
        }
        item(key = "outdent") {
            SymbolAccessoryKey(
                label = "⇤",
                contentDesc = outdentCd,
                testTag = "lsl_outdent_button",
                onClick = onOutdent,
            )
        }
        items(items = LslScriptEditorLogic.SYMBOL_BAR_KEYS, key = { it }) { symbol ->
            val insertCd = stringResource(R.string.world_lsl_script_editor_symbol_insert_cd, symbol)
            SymbolAccessoryKey(
                label = symbol,
                contentDesc = insertCd,
                testTag = "lsl_symbol_key_$symbol",
                onClick = { onInsertSymbol(symbol) },
            )
        }
    }
}

@Composable
private fun SymbolAccessoryKey(
    label: String,
    contentDesc: String,
    testTag: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        containerColor = cs.surfaceContainerHigh,
        shape = MaterialTheme.shapes.small,
        border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
        useDefaultBorder = false,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(MaterialTheme.shapes.small)
            .audioClickable(
                role = Role.Button,
                onClickLabel = contentDesc,
                onClick = onClick,
            )
            .semantics { contentDescription = contentDesc }
            .testTag(testTag),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal class LslSyntaxSpanCache {
    private var cachedLanguage: ScriptLanguage? = null
    private var cachedText: String? = null
    private var cachedKeywordColor: Color = Color.Unspecified
    private var cachedEventColor: Color = Color.Unspecified
    private var cachedBuiltinColor: Color = Color.Unspecified
    private var cachedStringColor: Color = Color.Unspecified
    private var cachedCommentColor: Color = Color.Unspecified
    private var cachedSpans: List<AnnotatedString.Range<SpanStyle>> = emptyList()

    internal var lexCount: Int = 0
        private set

    fun getOrLex(
        language: ScriptLanguage = ScriptLanguage.LSL,
        raw: String,
        keywordColor: Color,
        eventColor: Color,
        builtinColor: Color,
        stringColor: Color,
        commentColor: Color,
        keywordStyle: SpanStyle,
        eventStyle: SpanStyle,
        builtinStyle: SpanStyle,
        stringStyle: SpanStyle,
        commentStyle: SpanStyle,
    ): List<AnnotatedString.Range<SpanStyle>> {
        if (cachedLanguage == language &&
            cachedText == raw &&
            cachedKeywordColor == keywordColor &&
            cachedEventColor == eventColor &&
            cachedBuiltinColor == builtinColor &&
            cachedStringColor == stringColor &&
            cachedCommentColor == commentColor
        ) {
            return cachedSpans
        }
        lexCount++
        val spans = LslSyntaxTransformation.lexSyntaxSpans(
            language = language,
            raw = raw,
            keywordStyle = keywordStyle,
            eventStyle = eventStyle,
            builtinStyle = builtinStyle,
            stringStyle = stringStyle,
            commentStyle = commentStyle,
        )
        cachedLanguage = language
        cachedText = raw
        cachedKeywordColor = keywordColor
        cachedEventColor = eventColor
        cachedBuiltinColor = builtinColor
        cachedStringColor = stringColor
        cachedCommentColor = commentColor
        cachedSpans = spans
        return spans
    }
}

internal class LslSyntaxTransformation(
    private val language: ScriptLanguage = ScriptLanguage.LSL,
    internal val keywordColor: Color,
    internal val eventColor: Color,
    internal val builtinColor: Color,
    internal val stringColor: Color,
    internal val commentColor: Color,
    private val matchRanges: List<IntRange> = emptyList(),
    private val activeMatchIndex: Int = -1,
    internal val matchHighlightColor: Color = Color.Unspecified,
    internal val activeMatchHighlightColor: Color = Color.Unspecified,
    internal val matchTextColor: Color = Color.Unspecified,
    internal val activeMatchTextColor: Color = Color.Unspecified,
    private val syntaxCache: LslSyntaxSpanCache = LslSyntaxSpanCache(),
) : VisualTransformation {
    private val commentStyle = SpanStyle(color = commentColor)
    private val stringStyle = SpanStyle(color = stringColor)
    private val keywordStyle = SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold)
    private val eventStyle = SpanStyle(color = eventColor, fontWeight = FontWeight.SemiBold)
    private val builtinStyle = SpanStyle(color = builtinColor)
    private val matchHighlightStyle = if (matchHighlightColor != Color.Unspecified) {
        SpanStyle(color = matchTextColor, background = matchHighlightColor)
    } else {
        null
    }
    private val activeMatchHighlightStyle = if (activeMatchHighlightColor != Color.Unspecified) {
        SpanStyle(color = activeMatchTextColor, background = activeMatchHighlightColor)
    } else {
        null
    }

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val baseSpans = syntaxCache.getOrLex(
            language = language,
            raw = raw,
            keywordColor = keywordColor,
            eventColor = eventColor,
            builtinColor = builtinColor,
            stringColor = stringColor,
            commentColor = commentColor,
            keywordStyle = keywordStyle,
            eventStyle = eventStyle,
            builtinStyle = builtinStyle,
            stringStyle = stringStyle,
            commentStyle = commentStyle,
        )
        if (matchRanges.isEmpty() || (matchHighlightStyle == null && activeMatchHighlightStyle == null)) {
            return TransformedText(
                AnnotatedString(text = raw, spanStyles = baseSpans),
                OffsetMapping.Identity,
            )
        }
        val allSpans = ArrayList<AnnotatedString.Range<SpanStyle>>(baseSpans.size + matchRanges.size)
        allSpans.addAll(baseSpans)
        matchRanges.forEachIndexed { index, range ->
            val start = range.first.coerceIn(0, raw.length)
            val end = (range.last + 1).coerceIn(start, raw.length)
            if (start < end) {
                val style = if (index == activeMatchIndex && activeMatchHighlightStyle != null) {
                    activeMatchHighlightStyle
                } else {
                    matchHighlightStyle
                }
                if (style != null) {
                    allSpans.add(AnnotatedString.Range(item = style, start = start, end = end))
                }
            }
        }
        return TransformedText(
            AnnotatedString(text = raw, spanStyles = allSpans),
            OffsetMapping.Identity,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LslSyntaxTransformation) return false
        return language == other.language &&
            keywordColor == other.keywordColor &&
            eventColor == other.eventColor &&
            builtinColor == other.builtinColor &&
            stringColor == other.stringColor &&
            commentColor == other.commentColor &&
            matchRanges == other.matchRanges &&
            activeMatchIndex == other.activeMatchIndex &&
            matchHighlightColor == other.matchHighlightColor &&
            activeMatchHighlightColor == other.activeMatchHighlightColor &&
            matchTextColor == other.matchTextColor &&
            activeMatchTextColor == other.activeMatchTextColor
    }

    override fun hashCode(): Int {
        var result = language.hashCode()
        result = 31 * result + keywordColor.hashCode()
        result = 31 * result + eventColor.hashCode()
        result = 31 * result + builtinColor.hashCode()
        result = 31 * result + stringColor.hashCode()
        result = 31 * result + commentColor.hashCode()
        result = 31 * result + matchRanges.hashCode()
        result = 31 * result + activeMatchIndex
        result = 31 * result + matchHighlightColor.hashCode()
        result = 31 * result + activeMatchHighlightColor.hashCode()
        result = 31 * result + matchTextColor.hashCode()
        result = 31 * result + activeMatchTextColor.hashCode()
        return result
    }

    companion object {
        internal fun fromTheme(
            colorScheme: ColorScheme,
            linkpointColors: LinkpointColors,
            language: ScriptLanguage = ScriptLanguage.LSL,
            matchRanges: List<IntRange> = emptyList(),
            activeMatchIndex: Int = -1,
            syntaxCache: LslSyntaxSpanCache = LslSyntaxSpanCache(),
        ): LslSyntaxTransformation = LslSyntaxTransformation(
            language = language,
            keywordColor = colorScheme.primary,
            eventColor = colorScheme.secondary,
            builtinColor = colorScheme.tertiary,
            stringColor = linkpointColors.ok,
            commentColor = linkpointColors.mutedOnSurface,
            matchRanges = matchRanges,
            activeMatchIndex = activeMatchIndex,
            matchHighlightColor = colorScheme.secondaryContainer,
            activeMatchHighlightColor = colorScheme.primary,
            matchTextColor = colorScheme.onSecondaryContainer,
            activeMatchTextColor = colorScheme.onPrimary,
            syntaxCache = syntaxCache,
        )

        private const val MIN_KEYWORD_LEN = 2
        private const val MAX_KEYWORD_LEN = 8
        private const val MIN_EVENT_LEN = 5
        private const val MAX_EVENT_LEN = 20

        private val KEYWORDS: HashSet<String> = hashSetOf(
            "default",
            "state",
            "integer",
            "float",
            "string",
            "key",
            "vector",
            "rotation",
            "list",
            "if",
            "else",
            "for",
            "do",
            "while",
            "jump",
            "return",
            "TRUE",
            "FALSE",
            "NULL_KEY",
        )

        private val EVENTS: HashSet<String> = hashSetOf(
            "state_entry",
            "state_exit",
            "touch_start",
            "touch",
            "touch_end",
            "collision_start",
            "collision",
            "collision_end",
            "listen",
            "timer",
            "on_rez",
            "changed",
            "attach",
            "dataserver",
            "http_response",
            "link_message",
            "money",
            "run_time_permissions",
            "control",
            "sensor",
            "no_sensor",
            "moving_start",
            "moving_end",
            "object_rez",
        )

        private val SLUA_KEYWORDS: HashSet<String> = hashSetOf(
            "and",
            "break",
            "continue",
            "do",
            "else",
            "elseif",
            "end",
            "export",
            "false",
            "for",
            "function",
            "if",
            "in",
            "local",
            "nil",
            "not",
            "or",
            "repeat",
            "return",
            "then",
            "true",
            "type",
            "typeof",
            "until",
            "while",
        )

        private val SLUA_EVENTS: HashSet<String> = hashSetOf(
            "LLEvents",
            "LLTimers",
        )

        private val SLUA_BUILTINS: HashSet<String> = hashSetOf(
            "ll",
            "vector",
            "quaternion",
            "uuid",
            "number",
            "string",
            "boolean",
            "table",
            "any",
            "unknown",
            "never",
            "print",
            "pairs",
            "ipairs",
            "next",
            "pcall",
            "xpcall",
            "tostring",
            "tonumber",
            "math",
            "bit32",
            "utf8",
            "os",
            "coroutine",
            "NULL_KEY",
        )

        private fun isIdentifierStart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || ch == '_'

        private fun isIdentifierPart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '_'

        private fun scanLuauComment(raw: String, from: Int, len: Int): Int {
            if (from < len && raw[from] == '[') {
                val eqStart = from + 1
                var eqEnd = eqStart
                while (eqEnd < len && raw[eqEnd] == '=') eqEnd++
                if (eqEnd < len && raw[eqEnd] == '[') {
                    val closeSeq = "]" + "=".repeat(eqEnd - eqStart) + "]"
                    val closeIdx = raw.indexOf(closeSeq, startIndex = eqEnd + 1)
                    return if (closeIdx >= 0) closeIdx + closeSeq.length else len
                }
            }
            var j = from
            while (j < len && raw[j] != '\n') j++
            return j
        }

        private fun scanSluaQuotedString(
            raw: String,
            from: Int,
            len: Int,
            quote: Char,
            allowNewline: Boolean,
        ): Int {
            var j = from
            while (j < len) {
                val c = raw[j]
                when {
                    c == '\\' && j + 1 < len -> j += 2
                    c == quote -> return j + 1
                    c == '\n' && !allowNewline -> return j
                    else -> j++
                }
            }
            return j
        }

        internal fun lexSyntaxSpans(
            raw: String,
            keywordStyle: SpanStyle,
            eventStyle: SpanStyle,
            builtinStyle: SpanStyle,
            stringStyle: SpanStyle,
            commentStyle: SpanStyle,
            language: ScriptLanguage = ScriptLanguage.LSL,
        ): List<AnnotatedString.Range<SpanStyle>> = when (language) {
            ScriptLanguage.LSL -> lexLslSyntaxSpans(
                raw = raw,
                keywordStyle = keywordStyle,
                eventStyle = eventStyle,
                builtinStyle = builtinStyle,
                stringStyle = stringStyle,
                commentStyle = commentStyle,
            )

            ScriptLanguage.SLUA -> lexSluaSyntaxSpans(
                raw = raw,
                keywordStyle = keywordStyle,
                eventStyle = eventStyle,
                builtinStyle = builtinStyle,
                stringStyle = stringStyle,
                commentStyle = commentStyle,
            )
        }

        private fun lexLslSyntaxSpans(
            raw: String,
            keywordStyle: SpanStyle,
            eventStyle: SpanStyle,
            builtinStyle: SpanStyle,
            stringStyle: SpanStyle,
            commentStyle: SpanStyle,
        ): List<AnnotatedString.Range<SpanStyle>> {
            val len = raw.length
            if (len == 0) return emptyList()
            val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
            var i = 0
            while (i < len) {
                val ch = raw[i]
                when {
                    ch == '/' && i + 1 < len && raw[i + 1] == '/' -> {
                        var j = i + 2
                        while (j < len && raw[j] != '\n') {
                            j++
                        }
                        spans.add(AnnotatedString.Range(item = commentStyle, start = i, end = j))
                        i = j
                    }

                    ch == '/' && i + 1 < len && raw[i + 1] == '*' -> {
                        var j = i + 2
                        while (j + 1 < len && !(raw[j] == '*' && raw[j + 1] == '/')) {
                            j++
                        }
                        val end = if (j + 1 < len) j + 2 else len
                        spans.add(AnnotatedString.Range(item = commentStyle, start = i, end = end))
                        i = end
                    }

                    ch == '"' -> {
                        var j = i + 1
                        while (j < len) {
                            val c = raw[j]
                            if (c == '\\') {
                                j += 2
                            } else if (c == '"') {
                                j++
                                break
                            } else {
                                j++
                            }
                        }
                        val end = minOf(j, len)
                        spans.add(AnnotatedString.Range(item = stringStyle, start = i, end = end))
                        i = end
                    }

                    ch in '0'..'9' -> {
                        var j = i + 1
                        while (j < len && isIdentifierPart(raw[j])) {
                            j++
                        }
                        i = j
                    }

                    isIdentifierStart(ch) -> {
                        var j = i + 1
                        while (j < len && isIdentifierPart(raw[j])) {
                            j++
                        }
                        val tokenLen = j - i
                        val style = when {
                            tokenLen >= 3 &&
                                ((ch == 'l' && raw[i + 1] == 'l') || (ch == 'o' && raw[i + 1] == 's')) &&
                                raw[i + 2] in 'A'..'Z' -> builtinStyle

                            tokenLen in MIN_KEYWORD_LEN..MAX_EVENT_LEN -> {
                                val word = raw.substring(i, j)
                                when {
                                    tokenLen <= MAX_KEYWORD_LEN && word in KEYWORDS -> keywordStyle
                                    tokenLen >= MIN_EVENT_LEN && word in EVENTS -> eventStyle
                                    else -> null
                                }
                            }

                            else -> null
                        }
                        if (style != null) {
                            spans.add(AnnotatedString.Range(item = style, start = i, end = j))
                        }
                        i = j
                    }

                    else -> i++
                }
            }
            return spans
        }

        private fun lexSluaSyntaxSpans(
            raw: String,
            keywordStyle: SpanStyle,
            eventStyle: SpanStyle,
            builtinStyle: SpanStyle,
            stringStyle: SpanStyle,
            commentStyle: SpanStyle,
        ): List<AnnotatedString.Range<SpanStyle>> {
            val len = raw.length
            if (len == 0) return emptyList()
            val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
            var i = 0
            while (i < len) {
                val ch = raw[i]
                when {
                    ch == '-' && i + 1 < len && raw[i + 1] == '-' -> {
                        val end = scanLuauComment(raw, i + 2, len)
                        spans.add(AnnotatedString.Range(item = commentStyle, start = i, end = end))
                        i = end
                    }

                    ch == '"' || ch == '\'' || ch == '`' -> {
                        val end = scanSluaQuotedString(raw, i + 1, len, ch, allowNewline = ch == '`')
                        spans.add(AnnotatedString.Range(item = stringStyle, start = i, end = end))
                        i = end
                    }

                    ch in '0'..'9' -> {
                        var j = i + 1
                        while (j < len && isIdentifierPart(raw[j])) {
                            j++
                        }
                        i = j
                    }

                    isIdentifierStart(ch) -> {
                        var wordEnd = i + 1
                        while (wordEnd < len && isIdentifierPart(raw[wordEnd])) {
                            wordEnd++
                        }
                        val word = raw.substring(i, wordEnd)
                        if ((word == "ll" || word == "LLEvents" || word == "LLTimers") &&
                            wordEnd + 1 < len && raw[wordEnd] == '.' && isIdentifierStart(raw[wordEnd + 1])
                        ) {
                            var memberEnd = wordEnd + 2
                            while (memberEnd < len && isIdentifierPart(raw[memberEnd])) {
                                memberEnd++
                            }
                            val style = if (word == "ll") builtinStyle else eventStyle
                            spans.add(AnnotatedString.Range(item = style, start = i, end = memberEnd))
                            i = memberEnd
                        } else {
                            val style = when {
                                word in SLUA_KEYWORDS -> keywordStyle
                                word in SLUA_EVENTS -> eventStyle
                                word in SLUA_BUILTINS -> builtinStyle
                                else -> null
                            }
                            if (style != null) {
                                spans.add(AnnotatedString.Range(item = style, start = i, end = wordEnd))
                            }
                            i = wordEnd
                        }
                    }

                    else -> i++
                }
            }
            return spans
        }
    }
}

private fun resolveScriptDisplayFileName(context: Context, uri: Uri): String? = try {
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

internal fun formatScriptLintDiagnostic(
    context: Context,
    diagnostic: ScriptLintDiagnostic,
): String {
    val severityTag = when (diagnostic.severity) {
        ScriptLintSeverity.ERROR -> context.getString(R.string.world_lsl_script_editor_lint_severity_error)
        ScriptLintSeverity.WARNING -> context.getString(R.string.world_lsl_script_editor_lint_severity_warning)
    }
    val message = when (val reason = diagnostic.reason) {
        ScriptLintReason.UnterminatedLslBlockComment ->
            context.getString(R.string.world_lsl_script_editor_lint_unterminated_lsl_comment)

        ScriptLintReason.UnterminatedSluaBlockComment ->
            context.getString(R.string.world_lsl_script_editor_lint_unterminated_slua_comment)

        ScriptLintReason.UnterminatedMultiLineString ->
            context.getString(R.string.world_lsl_script_editor_lint_unterminated_multiline_string)

        ScriptLintReason.UnterminatedString ->
            context.getString(R.string.world_lsl_script_editor_lint_unterminated_string)

        is ScriptLintReason.UnexpectedClosingDelimiter ->
            context.getString(
                R.string.world_lsl_script_editor_lint_unexpected_closing_delimiter,
                reason.closer.toString(),
                reason.expectedOpener.toString(),
            )

        is ScriptLintReason.MismatchedClosingDelimiter ->
            context.getString(
                R.string.world_lsl_script_editor_lint_mismatched_closing_delimiter,
                reason.closer.toString(),
                reason.expectedCloser.toString(),
                reason.opener.toString(),
                reason.openerLine,
            )

        is ScriptLintReason.UnclosedDelimiter ->
            context.getString(
                R.string.world_lsl_script_editor_lint_unclosed_delimiter,
                reason.opener.toString(),
                reason.expectedCloser.toString(),
            )

        is ScriptLintReason.UnknownLslFunction ->
            context.getString(
                R.string.world_lsl_script_editor_lint_unknown_lsl_function,
                reason.functionName,
            )

        is ScriptLintReason.UnknownSluaFunction ->
            context.getString(
                R.string.world_lsl_script_editor_lint_unknown_slua_function,
                reason.functionName,
            )

        is ScriptLintReason.WrongArgCount ->
            context.resources.getQuantityString(
                R.plurals.world_lsl_script_editor_lint_wrong_arg_count,
                reason.expectedArgs,
                reason.functionName,
                reason.expectedArgs,
                reason.actualArgs,
                reason.signature,
            )

        ScriptLintReason.MissingSemicolon ->
            context.getString(R.string.world_lsl_script_editor_lint_missing_semicolon)

        ScriptLintReason.SluaUnexpectedUntil ->
            context.getString(R.string.world_lsl_script_editor_lint_slua_unexpected_until)

        ScriptLintReason.SluaUnexpectedEnd ->
            context.getString(R.string.world_lsl_script_editor_lint_slua_unexpected_end)

        is ScriptLintReason.SluaRepeatClosedWithEnd ->
            context.getString(
                R.string.world_lsl_script_editor_lint_slua_repeat_closed_with_end,
                reason.repeatLine,
            )

        is ScriptLintReason.SluaUnclosedBlock ->
            context.getString(
                R.string.world_lsl_script_editor_lint_slua_unclosed_block,
                reason.opener,
                reason.expectedCloser,
            )
    }
    return "(${diagnostic.line}, ${diagnostic.column}) : $severityTag : $message"
}

internal fun formatLslPreprocessorDiagnostic(
    context: Context,
    diagnostic: LslPreprocessorDiagnostic,
): String {
    val prefix = when (diagnostic.severity) {
        LslPreprocessorDiagnosticSeverity.ERROR ->
            context.getString(R.string.world_lsl_preproc_severity_error)

        LslPreprocessorDiagnosticSeverity.WARNING ->
            context.getString(R.string.world_lsl_preproc_severity_warning)
    }
    val arg0 = diagnostic.args.getOrNull(0).orEmpty()
    val arg1 = diagnostic.args.getOrNull(1).orEmpty()
    val arg2 = diagnostic.args.getOrNull(2).orEmpty()
    val message = when (diagnostic.code) {
        LslPreprocessorDiagnosticCode.UNTERMINATED_CONDITIONAL ->
            context.getString(R.string.world_lsl_preproc_diag_unterminated_conditional)

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFDEF ->
            context.getString(R.string.world_lsl_preproc_diag_expected_macro_name_after_ifdef)

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_IFNDEF ->
            context.getString(R.string.world_lsl_preproc_diag_expected_macro_name_after_ifndef)

        LslPreprocessorDiagnosticCode.UNEXPECTED_ELIF ->
            context.getString(R.string.world_lsl_preproc_diag_unexpected_elif)

        LslPreprocessorDiagnosticCode.ELIF_AFTER_ELSE ->
            context.getString(R.string.world_lsl_preproc_diag_elif_after_else)

        LslPreprocessorDiagnosticCode.UNEXPECTED_ELSE ->
            context.getString(R.string.world_lsl_preproc_diag_unexpected_else)

        LslPreprocessorDiagnosticCode.DUPLICATE_ELSE ->
            context.getString(R.string.world_lsl_preproc_diag_duplicate_else)

        LslPreprocessorDiagnosticCode.UNEXPECTED_ENDIF ->
            context.getString(R.string.world_lsl_preproc_diag_unexpected_endif)

        LslPreprocessorDiagnosticCode.EXPECTED_MACRO_NAME_AFTER_UNDEF ->
            context.getString(R.string.world_lsl_preproc_diag_expected_macro_name_after_undef)

        LslPreprocessorDiagnosticCode.WARNING_DIRECTIVE ->
            arg0.ifEmpty { context.getString(R.string.world_lsl_preproc_diag_warning_directive_empty) }

        LslPreprocessorDiagnosticCode.ERROR_DIRECTIVE ->
            arg0.ifEmpty { context.getString(R.string.world_lsl_preproc_diag_error_directive_empty) }

        LslPreprocessorDiagnosticCode.UNKNOWN_DIRECTIVE ->
            context.getString(R.string.world_lsl_preproc_diag_unknown_directive, arg0)

        LslPreprocessorDiagnosticCode.INVALID_DEFINE_DIRECTIVE ->
            context.getString(R.string.world_lsl_preproc_diag_invalid_define_directive)

        LslPreprocessorDiagnosticCode.UNTERMINATED_MACRO_PARAM_LIST ->
            context.getString(R.string.world_lsl_preproc_diag_unterminated_macro_param_list, arg0)

        LslPreprocessorDiagnosticCode.INVALID_MACRO_PARAM ->
            context.getString(R.string.world_lsl_preproc_diag_invalid_macro_param, arg0)

        LslPreprocessorDiagnosticCode.INVALID_INCLUDE_SYNTAX ->
            context.getString(R.string.world_lsl_preproc_diag_invalid_include_syntax)

        LslPreprocessorDiagnosticCode.CIRCULAR_INCLUDE ->
            context.getString(R.string.world_lsl_preproc_diag_circular_include, arg0)

        LslPreprocessorDiagnosticCode.MAX_INCLUDE_DEPTH_EXCEEDED ->
            context.getString(
                R.string.world_lsl_preproc_diag_max_include_depth_exceeded,
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND ->
            context.getString(R.string.world_lsl_preproc_diag_include_not_found, arg0)

        LslPreprocessorDiagnosticCode.INCLUDE_NOT_FOUND_WITH_LOCATIONS ->
            context.getString(
                R.string.world_lsl_preproc_diag_include_not_found_with_locations,
                arg0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.INCLUDE_LOAD_FAILED ->
            context.getString(
                R.string.world_lsl_preproc_diag_include_load_failed,
                arg0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.MACRO_ARG_COUNT_MISMATCH -> {
            val expectedCount = arg1.toIntOrNull() ?: 0
            val actualCount = arg2.toIntOrNull() ?: 0
            context.resources.getQuantityString(
                R.plurals.world_lsl_preproc_diag_macro_arg_count_mismatch,
                expectedCount,
                arg0,
                expectedCount,
                actualCount,
            )
        }

        LslPreprocessorDiagnosticCode.EMPTY_IF_EXPRESSION ->
            context.getString(R.string.world_lsl_preproc_diag_empty_if_expression)

        LslPreprocessorDiagnosticCode.IF_EXPR_UNEXPECTED_TOKEN ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_unexpected_token, arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_TERNARY_COLON ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_expected_ternary_colon)

        LslPreprocessorDiagnosticCode.IF_EXPR_DIVISION_BY_ZERO ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_division_by_zero)

        LslPreprocessorDiagnosticCode.IF_EXPR_MODULO_BY_ZERO ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_modulo_by_zero)

        LslPreprocessorDiagnosticCode.IF_EXPR_MISSING_CLOSING_PAREN ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_missing_closing_paren)

        LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_HEX_LITERAL ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_invalid_hex_literal, arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_INVALID_INT_LITERAL ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_invalid_int_literal, arg0)

        LslPreprocessorDiagnosticCode.IF_EXPR_EXPECTED_EXPRESSION ->
            context.getString(R.string.world_lsl_preproc_diag_if_expr_expected_expression)

        LslPreprocessorDiagnosticCode.EXPANSION_CHAR_BUDGET_EXCEEDED ->
            context.getString(
                R.string.world_lsl_preproc_diag_expansion_char_budget_exceeded,
                arg0.toLongOrNull() ?: 0L,
            )

        LslPreprocessorDiagnosticCode.MAX_MACRO_EXPANSIONS_EXCEEDED ->
            context.getString(
                R.string.world_lsl_preproc_diag_max_macro_expansions_exceeded,
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.MAX_INCLUDE_EXPANSIONS_EXCEEDED ->
            context.getString(
                R.string.world_lsl_preproc_diag_max_include_expansions_exceeded,
                arg0.toIntOrNull() ?: 0,
                arg1,
            )

        LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_EXPRESSION ->
            context.getString(R.string.world_lsl_preproc_diag_switch_unterminated_expression)

        LslPreprocessorDiagnosticCode.SWITCH_EXPECTED_OPEN_BRACE ->
            context.getString(R.string.world_lsl_preproc_diag_switch_expected_open_brace, arg0)

        LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_BLOCK ->
            context.getString(R.string.world_lsl_preproc_diag_switch_unterminated_block)

        LslPreprocessorDiagnosticCode.SWITCH_DUPLICATE_DEFAULT ->
            context.getString(R.string.world_lsl_preproc_diag_switch_duplicate_default, arg0)

        LslPreprocessorDiagnosticCode.OUTPUT_SIZE_LIMIT_EXCEEDED -> {
            val count = arg0.toIntOrNull() ?: 0
            val limit = arg1.toIntOrNull() ?: 0
            context.resources.getQuantityString(
                R.plurals.world_lsl_preproc_diag_output_size_limit_exceeded,
                count,
                count,
                limit,
            )
        }
    }
    val fileSuffix = diagnostic.file?.takeIf(String::isNotBlank)?.let { " [$it]" }.orEmpty()
    val line = diagnostic.line
    return if (line != null && line > 0) {
        val safeCol = (diagnostic.col ?: 1).coerceAtLeast(1)
        "($line, $safeCol) : $prefix$fileSuffix: $message"
    } else {
        "$prefix$fileSuffix: $message"
    }
}
