package app.linkpoint.viewer.ui

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/** Typed reason a gesture cannot be edited, mapping directly to a localized string resource. */
enum class GestureReadOnlyReason(
    @param:StringRes val messageRes: Int,
) {
    LIBRARY_ITEM(FeatureInventoryR.string.world_gesture_editor_readonly_library),
    NO_MODIFY_PERMISSION(ViewerResourceBridge.stringResByName("world_gesture_editor_readonly_no_modify", "This gesture does not have Modify permission and cannot be edited.")),
}

/** Target for [GestureEditorLoaderDialog]: a loaded inventory item or an active gesture by ID. */
sealed interface GestureEditorTarget {
    val itemId: UUID
    val displayName: String

    data class Item(val item: InventoryItem) : GestureEditorTarget {
        override val itemId: UUID get() = item.id
        override val displayName: String get() = item.name
    }

    data class ActiveItem(
        override val itemId: UUID,
        override val displayName: String,
        val assetId: UUID? = null,
    ) : GestureEditorTarget
}

/** Mode for [GestureEditorDialog]: creating a new gesture or editing/inspecting an existing one. */
sealed interface GestureEditMode {
    data class Create(val folderId: UUID) : GestureEditMode

    data class Edit(
        val item: InventoryItem,
        val initialAsset: GestureAsset,
        val initiallyActive: Boolean,
        val readOnly: Boolean = false,
        val readOnlyReason: GestureReadOnlyReason? = null,
    ) : GestureEditMode
}

enum class GestureEditorDismissAction {
    BLOCK,
    CONFIRM_DISCARD,
    DISMISS,
}

enum class GestureStepKind {
    ANIMATION,
    SOUND,
    CHAT,
    WAIT,
}

data class GestureStepEditorRequest(
    val kind: GestureStepKind,
    val editIndex: Int? = null,
    val initialStep: GestureStep? = null,
)

enum class WaitSecondsValidationError(
    @param:PluralsRes val messageRes: Int,
) {
    EMPTY(FeatureInventoryR.plurals.world_gesture_editor_wait_error_empty),
    INVALID_NUMBER(FeatureInventoryR.plurals.world_gesture_editor_wait_error_invalid),
    OUT_OF_RANGE(FeatureInventoryR.plurals.world_gesture_editor_wait_error_range),
}

data class WaitSecondsValidation(
    val seconds: Float?,
    val error: WaitSecondsValidationError? = null,
) {
    val isValid: Boolean get() = seconds != null && error == null
}

data class DeletedGestureStep(
    val step: GestureStep,
    val index: Int,
)

data class AssetPickerLoadState(
    val loading: Boolean = false,
    val error: String? = null,
)

sealed interface GestureHotkeyConflict {
    data class ActiveGestureConflict(val gesture: ActiveGesture) : GestureHotkeyConflict

    data class WorldActionConflict(val action: WorldAction) : GestureHotkeyConflict
}

/**
 * Pure, testable state and validation rules for [GestureEditorDialog].
 */
object GestureEditorLogic {
    const val DEFAULT_NEW_GESTURE_NAME = "New Gesture"
    const val MAX_STEPS = GestureEngine.MAX_STEPS
    const val MAX_WAIT_SECONDS = GestureEngine.MAX_WAIT_SECONDS

    /**
     * Returns a typed read-only reason when [item] cannot be saved (Library or no-modify),
     * or `null` when the resident can edit and upload it.
     */
    fun resolveReadOnlyReason(item: InventoryItem, isLibraryItem: Boolean): GestureReadOnlyReason? = when {
        isLibraryItem -> GestureReadOnlyReason.LIBRARY_ITEM
        !item.canModify -> GestureReadOnlyReason.NO_MODIFY_PERMISSION
        else -> null
    }

    /**
     * Resolve the target inventory folder for newly created gestures: prefers the non-Library
     * Gestures system folder (`typeDefault == 21`), falling back to [InventoryState.rootFolderId].
     */
    fun resolveTargetGestureFolderId(inv: InventoryState): UUID? {
        val systemFolder = inv.folders.values.firstOrNull { folder ->
            folder.typeDefault == InventoryActionLogic.ASSET_GESTURE && !inv.isLibraryFolder(folder.id)
        }
        return systemFolder?.id ?: inv.rootId
    }

    fun hasUnsavedEdits(
        mode: GestureEditMode,
        name: String,
        description: String,
        trigger: String,
        replaceWith: String,
        steps: List<GestureStep>,
        active: Boolean,
        defaultNewGestureName: String = DEFAULT_NEW_GESTURE_NAME,
        key: Int = (mode as? GestureEditMode.Edit)?.initialAsset?.key ?: GestureEngine.KEY_NONE,
        mask: Int = (mode as? GestureEditMode.Edit)?.initialAsset?.mask ?: GestureEngine.MASK_NONE,
    ): Boolean = when (mode) {
        is GestureEditMode.Edit -> {
            if (mode.readOnly) {
                false
            } else {
                description != mode.item.description ||
                    trigger != mode.initialAsset.trigger ||
                    replaceWith != mode.initialAsset.replaceWith ||
                    steps != mode.initialAsset.steps ||
                    active != mode.initiallyActive ||
                    key != mode.initialAsset.key ||
                    mask != mode.initialAsset.mask
            }
        }

        is GestureEditMode.Create -> {
            name.trim() != defaultNewGestureName.trim() ||
                description.isNotBlank() ||
                trigger.isNotBlank() ||
                replaceWith.isNotBlank() ||
                steps.isNotEmpty() ||
                active ||
                key != GestureEngine.KEY_NONE ||
                mask != GestureEngine.MASK_NONE
        }
    }

    fun canSave(
        mode: GestureEditMode,
        name: String,
        hasUnsavedEdits: Boolean,
        saving: Boolean,
        steps: List<GestureStep>,
    ): Boolean {
        if (saving) return false
        if (steps.size > MAX_STEPS) return false
        return when (mode) {
            is GestureEditMode.Create -> name.trim().isNotEmpty()
            is GestureEditMode.Edit -> !mode.readOnly && hasUnsavedEdits
        }
    }

    fun dismissAction(
        saving: Boolean,
        hasUnsavedEdits: Boolean,
    ): GestureEditorDismissAction = when {
        saving -> GestureEditorDismissAction.BLOCK
        hasUnsavedEdits -> GestureEditorDismissAction.CONFIRM_DISCARD
        else -> GestureEditorDismissAction.DISMISS
    }

    fun addStep(steps: List<GestureStep>, step: GestureStep): List<GestureStep> {
        if (steps.size >= MAX_STEPS) return steps
        return steps + sanitizeStep(step)
    }

    fun updateStep(steps: List<GestureStep>, index: Int, step: GestureStep): List<GestureStep> {
        if (index !in steps.indices) return steps
        return steps.toMutableList().apply { set(index, sanitizeStep(step)) }
    }

    fun removeStep(steps: List<GestureStep>, index: Int): List<GestureStep> {
        if (index !in steps.indices) return steps
        return steps.toMutableList().apply { val _ = removeAt(index) }
    }

    fun restoreStep(steps: List<GestureStep>, deleted: DeletedGestureStep): List<GestureStep> {
        if (steps.size >= MAX_STEPS) return steps
        val targetIndex = deleted.index.coerceIn(0, steps.size)
        return steps.toMutableList().apply { add(targetIndex, sanitizeStep(deleted.step)) }
    }

    /**
     * Validate user-entered Wait step seconds against `[0, MAX_WAIT_SECONDS]` without silent clamping.
     */
    fun validateWaitSeconds(
        input: String,
        locale: Locale = Locale.getDefault(),
    ): WaitSecondsValidation {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) {
            return WaitSecondsValidation(
                seconds = null,
                error = WaitSecondsValidationError.EMPTY,
            )
        }
        val parsed = LocaleFormatters.parseDecimalFloat(trimmed, locale = locale)
        if (parsed == null || !parsed.isFinite()) {
            return WaitSecondsValidation(
                seconds = null,
                error = WaitSecondsValidationError.INVALID_NUMBER,
            )
        }
        if (parsed < 0f || parsed > MAX_WAIT_SECONDS) {
            return WaitSecondsValidation(
                seconds = null,
                error = WaitSecondsValidationError.OUT_OF_RANGE,
            )
        }
        return WaitSecondsValidation(seconds = parsed, error = null)
    }

    fun moveStep(steps: List<GestureStep>, fromIndex: Int, toIndex: Int): List<GestureStep> {
        if (fromIndex !in steps.indices || toIndex !in steps.indices || fromIndex == toIndex) return steps
        return steps.toMutableList().apply {
            val moved = removeAt(fromIndex)
            add(toIndex, moved)
        }
    }

    fun sanitizeStep(step: GestureStep): GestureStep = when (step) {
        is GestureStep.Animation -> step.copy(name = GestureEngine.sanitizeSingleLine(step.name))

        is GestureStep.Sound -> step.copy(name = GestureEngine.sanitizeSingleLine(step.name))

        is GestureStep.Chat -> step.copy(text = GestureEngine.sanitizeSingleLine(step.text))

        is GestureStep.Wait -> {
            val safeSeconds = if (step.waitSeconds.isFinite()) step.waitSeconds.coerceIn(0f, MAX_WAIT_SECONDS) else 0f
            step.copy(waitSeconds = safeSeconds)
        }
    }

    /**
     * Build the uploadable [GestureAsset] from editor fields, preserving existing `key` and `mask`
     * shortcut header values in [GestureEditMode.Edit] when unchanged, sanitizing single-line text,
     * clamping waits, and capping steps at [MAX_STEPS].
     */
    fun buildAsset(
        mode: GestureEditMode,
        trigger: String,
        replaceWith: String,
        steps: List<GestureStep>,
        key: Int = (mode as? GestureEditMode.Edit)?.initialAsset?.key ?: GestureEngine.KEY_NONE,
        mask: Int = (mode as? GestureEditMode.Edit)?.initialAsset?.mask ?: GestureEngine.MASK_NONE,
    ): GestureAsset {
        val effectiveMask = if (key == GestureEngine.KEY_NONE) GestureEngine.MASK_NONE else mask
        return GestureAsset(
            version = GestureEngine.VERSION,
            key = key,
            mask = effectiveMask,
            trigger = GestureEngine.sanitizeSingleLine(trigger),
            replaceWith = GestureEngine.sanitizeSingleLine(replaceWith),
            steps = steps.map(::sanitizeStep).take(MAX_STEPS),
        )
    }

    /**
     * Detect non-blocking hotkey conflicts against other [activeGestures] (excluding [editingItemId])
     * and configured [WorldAction] keyboard bindings in [keyBindings].
     */
    fun findHotkeyConflicts(
        key: Int,
        mask: Int,
        editingItemId: UUID?,
        activeGestures: List<ActiveGesture>,
        keyBindings: Map<WorldAction, List<KeyChord>>,
    ): List<GestureHotkeyConflict> {
        val androidKeyCode = GestureEngine.slKeyToAndroidKeyCode(key) ?: return emptyList()
        val normalizedMask = GestureEngine.normalizeSlMask(mask)
        val ctrl = (normalizedMask and GestureEngine.MASK_CONTROL) != 0
        val alt = (normalizedMask and GestureEngine.MASK_ALT) != 0
        val shift = (normalizedMask and GestureEngine.MASK_SHIFT) != 0

        val conflicts = ArrayList<GestureHotkeyConflict>()
        for (gesture in activeGestures) {
            if (editingItemId != null && gesture.itemId == editingItemId) continue
            if (gesture.key == key && GestureEngine.normalizeSlMask(gesture.mask) == normalizedMask) {
                val _ = conflicts.add(GestureHotkeyConflict.ActiveGestureConflict(gesture))
            }
        }
        for ((action, chords) in keyBindings) {
            if (chords.any { it.matches(androidKeyCode, isShift = shift, isCtrl = ctrl, isAlt = alt) }) {
                val _ = conflicts.add(GestureHotkeyConflict.WorldActionConflict(action))
            }
        }
        return conflicts
    }

    /** Format a modifier mask for the editor modifier selector (`Ctrl`, `Alt`, `Shift`, or `null` when none). */
    fun formatModifierLabel(slMask: Int): String? {
        val normalized = GestureEngine.normalizeSlMask(slMask)
        if (normalized == GestureEngine.MASK_NONE) return null
        val parts = ArrayList<String>(3)
        if ((normalized and GestureEngine.MASK_CONTROL) != 0) {
            val _ = parts.add("Ctrl")
        }
        if ((normalized and GestureEngine.MASK_ALT) != 0) {
            val _ = parts.add("Alt")
        }
        if ((normalized and GestureEngine.MASK_SHIFT) != 0) {
            val _ = parts.add("Shift")
        }
        return parts.joinToString("+")
    }

    /**
     * Filter inventory items to [assetType] (`ASSET_ANIMATION` or `ASSET_SOUND`) with a non-null
     * asset UUID and optional case-insensitive substring [query] on name or description, sorted
     * using locale collation order.
     */
    fun filterPickerItems(
        items: Collection<InventoryItem>,
        assetType: Int,
        query: String,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> {
        val q = query.trim()
        val collator = Collator.getInstance(locale)
        return items.asSequence()
            .filter { it.assetType == assetType && it.assetId != null && it.assetId != Messages.NULL_UUID }
            .filter { item ->
                q.isEmpty() ||
                    item.name.contains(q, ignoreCase = true) ||
                    item.description.contains(q, ignoreCase = true)
            }
            .sortedWith { a, b -> collator.compare(a.name, b.name) }
            .toList()
    }

    /** Runs [filterPickerItems] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun filterPickerItemsOffMainThread(
        items: Collection<InventoryItem>,
        assetType: Int,
        query: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
    ): List<InventoryItem> = withContext(dispatcher) {
        filterPickerItems(
            items = items,
            assetType = assetType,
            query = query,
            locale = locale,
        )
    }

    @StringRes
    fun stepTypeLabelRes(step: GestureStep): Int = when (step) {
        is GestureStep.Animation -> if (step.stop) {
            ViewerResourceBridge.stringResByName("world_gesture_editor_step_stop_animation", "Stop Animation")
        } else {
            ViewerResourceBridge.stringResByName("world_gesture_editor_step_start_animation", "Start Animation")
        }

        is GestureStep.Sound -> ViewerResourceBridge.stringResByName("world_gesture_editor_step_sound", "Sound")

        is GestureStep.Chat -> ViewerResourceBridge.stringResByName("world_gesture_editor_step_chat", "Chat")

        is GestureStep.Wait -> ViewerResourceBridge.stringResByName("world_gesture_editor_step_wait", "Wait")
    }

    fun stepSummary(
        step: GestureStep,
        secondsTemplate: String = "%1\$ss",
        untilAnimationsLabel: String = "Until animations finish",
        waitCombinerTemplate: String = "%1\$s + %2\$s",
        locale: Locale = Locale.getDefault(),
    ): String = when (step) {
        is GestureStep.Animation -> step.name.ifBlank { step.assetId.toString().take(8) }

        is GestureStep.Sound -> step.name.ifBlank { step.assetId.toString().take(8) }

        is GestureStep.Chat -> step.text.ifBlank { "—" }

        is GestureStep.Wait -> {
            val timePart = if (step.waitForTime) {
                val formatted = LocaleFormatters.formatTrimmedDecimal(
                    value = step.waitSeconds.coerceIn(0f, MAX_WAIT_SECONDS).toDouble(),
                    maxDecimals = 1,
                    locale = locale,
                )
                String.format(locale, secondsTemplate, formatted)
            } else {
                null
            }
            val animPart = if (step.waitForAnimations) untilAnimationsLabel else null
            when {
                timePart != null && animPart != null -> String.format(locale, waitCombinerTemplate, timePart, animPart)

                timePart != null -> timePart

                animPart != null -> animPart

                else -> String.format(
                    locale,
                    secondsTemplate,
                    LocaleFormatters.formatTrimmedDecimal(0.0, maxDecimals = 1, locale = locale),
                )
            }
        }
    }
}
