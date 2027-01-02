package app.linkpoint.core.model

import app.linkpoint.core.lsl.LslPreprocessorDiagnostic
import app.linkpoint.core.util.LocaleCollation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * A script dialog an object is showing us (llDialog), or a text box (llTextBox) when one of
 * the button labels is [TEXT_BOX_MARKER] — the behaviour follows the official viewer's
 * dialog handling, as in React-Linkpoint's interactions layer: the typed text is sent back
 * as the label of the marker button. Nothing here is invented: an instance exists only
 * because the simulator sent the ScriptDialog message.
 */
data class ScriptDialog(
    val objectId: UUID,
    val objectName: String,
    /** The object owner's name, first and last joined as the simulator sent them. */
    val ownerName: String,
    val message: String,
    /** The chat channel the script listens on; the reply is addressed to it. */
    val channel: Int,
    val imageId: UUID,
    /** Button labels in wire order, including the text-box marker when present. */
    val buttons: List<String>,
    /** The owner's agent id when the simulator sent the OwnerData block, else null. */
    val ownerId: UUID? = null,
    val receivedAt: Long = 0,
    /** True when the dialog originated from an object worn on one of the local avatar's HUD slots. */
    val isFromWornHud: Boolean = false,
    /** True when this prompt was reopened from the session dialog history buffer. */
    val isReopenedFromHistory: Boolean = false,
) {
    /** Index of the text-box marker button, or -1 for an ordinary button dialog. */
    val textBoxIndex: Int get() = buttons.indexOf(TEXT_BOX_MARKER)
    val isTextBox: Boolean get() = textBoxIndex >= 0

    /**
     * Effective button labels in wire order: falls back to a single [DEFAULT_OK_BUTTON] at wire
     * index 0 when a non-textbox `llDialog` has an empty [buttons] list.
     */
    val effectiveButtons: List<String> get() =
        if (buttons.isEmpty()) listOf(DEFAULT_OK_BUTTON) else buttons

    /** Labels offered as buttons; the text-box marker is a prompt for typed text, not a choice. */
    val visibleButtons: List<String> get() =
        if (isTextBox) buttons.filterIndexed { i, _ -> i != textBoxIndex } else effectiveButtons

    companion object {
        /** Fallback button label for an `llDialog` that arrives with an empty button list. */
        const val DEFAULT_OK_BUTTON = "OK"

        /** The button label a script uses (llTextBox) to ask for typed text instead of a choice. */
        const val TEXT_BOX_MARKER = "!!llTextBox!!"

        /**
         * Longest reply label in UTF-8 bytes: a ScriptDialogReply label is a Variable 1
         * field, and the wire writer adds a NUL terminator inside the same 255-byte budget.
         */
        const val MAX_REPLY_BYTES = 254

        /** Typical LSL script listen timeout after which reopened dialogs may no longer respond. */
        const val LISTENER_EXPIRY_HINT_MS = 60_000L
    }
}

/** How a [ScriptDialog] left the active queue before being archived in session history. */
enum class ScriptDialogHistoryOutcome {
    SELECTED,
    REPLIED,
    DISMISSED,
    SUPERSEDED,
}

/**
 * Immutable snapshot of a [ScriptDialog] captured on answer, text reply, dismissal, or
 * in-place replacement by `objectId`.
 */
data class ScriptDialogHistoryEntry(
    val referenceId: String,
    val objectId: UUID,
    val objectName: String,
    val ownerId: UUID?,
    val ownerName: String,
    val channel: Int,
    val imageId: UUID,
    val message: String,
    val buttons: List<String>,
    val isTextBox: Boolean,
    val isFromWornHud: Boolean,
    val receivedAt: Long,
    val archivedAt: Long,
    val outcome: ScriptDialogHistoryOutcome,
    val selectedResponse: String? = null,
) {
    fun toScriptDialog(reopenedFromHistory: Boolean = true): ScriptDialog = ScriptDialog(
        objectId = objectId,
        objectName = objectName,
        ownerName = ownerName,
        message = message,
        channel = channel,
        imageId = imageId,
        buttons = buttons,
        ownerId = ownerId,
        receivedAt = receivedAt,
        isFromWornHud = isFromWornHud,
        isReopenedFromHistory = reopenedFromHistory,
    )

    fun isPotentiallyStale(
        nowMs: Long,
        expiryMs: Long = ScriptDialog.LISTENER_EXPIRY_HINT_MS,
    ): Boolean = (nowMs - receivedAt) >= expiryMs
}

/** Step type inside a recorded `llDialog` / `llTextBox` macro sequence. */
enum class ScriptDialogMacroStepKind(val wireKey: String) {
    BUTTON("btn"),
    TEXT("txt"),
    ;

    companion object {
        fun fromWireKey(raw: String): ScriptDialogMacroStepKind = when (raw.trim().lowercase()) {
            "txt", "text" -> TEXT
            else -> BUTTON
        }
    }
}

/** A single ordered step in a scripted object dialog macro. */
data class ScriptDialogMacroStep(
    val kind: ScriptDialogMacroStepKind,
    val value: String,
)

/** Live state of the script dialog macro recorder for a single scripted object. */
sealed class ScriptDialogRecordingState {
    data object Idle : ScriptDialogRecordingState()

    data class Recording(
        val objectId: UUID,
        val objectName: String,
        val ownerId: UUID?,
        val steps: List<ScriptDialogMacroStep> = emptyList(),
    ) : ScriptDialogRecordingState()
}

/** Why sequential script dialog macro replay stopped before completion. */
enum class ScriptDialogMacroHaltReason {
    MISSING_BUTTON,
    TEXT_BOX_MISMATCH,
    TIMEOUT,
    DISCONNECTED,
    DIFFERENT_OBJECT,
    MUTED,
    REPLY_FAILED,
    CANCELLED,
}

/** Live state of the sequential script dialog macro replay controller. */
sealed class ScriptDialogMacroReplayState {
    data object Idle : ScriptDialogMacroReplayState()

    data class Running(
        val macroName: String,
        val objectId: UUID,
        val steps: List<ScriptDialogMacroStep>,
        val currentStepIndex: Int,
        val waitingForNextDialog: Boolean,
        val stepStartedAtMs: Long,
    ) : ScriptDialogMacroReplayState() {
        val totalSteps: Int get() = steps.size
        val displayStepNumber: Int get() = (currentStepIndex + 1).coerceAtMost(steps.size.coerceAtLeast(1))
    }

    data class Completed(
        val macroName: String,
        val stepsExecuted: Int,
    ) : ScriptDialogMacroReplayState()

    data class Halted(
        val macroName: String,
        val reason: ScriptDialogMacroHaltReason,
        val stepIndex: Int,
        val expectedValue: String? = null,
    ) : ScriptDialogMacroReplayState()
}

/** A decoded `ScriptTeleportRequest` (`Low 195` / `llMapDestination`) event emitted for the World Map. */
data class ScriptTeleportRequestEvent(
    val objectName: String,
    val simName: String,
    val x: Int,
    val y: Int,
    val z: Int,
    val lookAtX: Float = 0f,
    val lookAtY: Float = 0f,
    val lookAtZ: Float = 0f,
) {
    fun toSlurlDestination(): app.linkpoint.core.tools.SlurlDestination = app.linkpoint.core.tools.SlurlDestination(
        region = simName,
        x = x,
        y = y,
        z = z,
    )
}

/** A script runtime permission request (llRequestPermissions / ScriptQuestion Low 188). */
data class ScriptPermissionPrompt(
    val taskId: UUID,
    val itemId: UUID,
    val objectName: String,
    val objectOwner: String,
    val questions: Int,
    val receivedAt: Long = 0L,
) {
    /** True when the script requests a high-risk financial/elevated permission (`0x0002` or `0x80000`). */
    val requiresCaution: Boolean get() = (questions and CAUTION_PERMISSIONS) != 0

    /** True when the script specifically requests `PERMISSION_DEBIT` (`0x0002`) to take L$ from the account. */
    val isDebitRequest: Boolean get() = (questions and PERM_DEBIT) != 0

    /** Human-readable list of requested LSL permission flags matching `llscriptruntimeperms.h`. */
    val permissionLabels: List<String> get() {
        val out = ArrayList<String>()
        if (questions and PERM_DEBIT != 0) out += "Debit L$"
        if (questions and PERM_TAKE_CONTROLS != 0) out += "Take Controls"
        if (questions and PERM_REMAP_CONTROLS != 0) out += "Remap Controls"
        if (questions and PERM_TRIGGER_ANIMATION != 0) out += "Animate Avatar"
        if (questions and PERM_ATTACH != 0) out += "Attach to Avatar"
        if (questions and PERM_RELEASE_OWNERSHIP != 0) out += "Release Ownership"
        if (questions and PERM_CHANGE_LINKS != 0) out += "Change Links"
        if (questions and PERM_CHANGE_JOINTS != 0) out += "Change Joints"
        if (questions and PERM_CHANGE_PERMISSIONS != 0) out += "Change Permissions"
        if (questions and PERM_TRACK_CAMERA != 0) out += "Track Camera"
        if (questions and PERM_CONTROL_CAMERA != 0) out += "Control Camera"
        if (questions and PERM_TELEPORT != 0) out += "Teleport"
        if (questions and PERM_EXPERIENCE != 0) out += "Experience"
        if (questions and PERM_SILENT_ESTATE_MANAGEMENT != 0) out += "Manage Estate"
        if (questions and PERM_OVERRIDE_ANIMATIONS != 0) out += "Override Animations"
        if (questions and PERM_RETURN_OBJECTS != 0) out += "Return Objects"
        if (questions and PERM_FORCE_SIT_AVATAR != 0) out += "Force Sit Avatar"
        if (questions and PERM_CHANGE_ENV != 0) out += "Change Environment"
        if (questions and PERM_PRIVILEGED_DEBIT != 0) out += "Transfer L$ (Elevated)"
        if (out.isEmpty()) out += "Script Permission (0x${questions.toString(16)})"
        return out
    }

    companion object {
        const val PERM_DEBIT = 0x0002
        const val PERM_TAKE_CONTROLS = 0x0004
        const val PERM_REMAP_CONTROLS = 0x0008
        const val PERM_TRIGGER_ANIMATION = 0x0010
        const val PERM_ATTACH = 0x0020
        const val PERM_RELEASE_OWNERSHIP = 0x0040
        const val PERM_CHANGE_LINKS = 0x0080
        const val PERM_CHANGE_JOINTS = 0x0100
        const val PERM_CHANGE_PERMISSIONS = 0x0200
        const val PERM_TRACK_CAMERA = 0x0400
        const val PERM_CONTROL_CAMERA = 0x0800
        const val PERM_TELEPORT = 0x1000
        const val PERM_EXPERIENCE = 0x2000
        const val PERM_SILENT_ESTATE_MANAGEMENT = 0x4000
        const val PERM_OVERRIDE_ANIMATIONS = 0x8000
        const val PERM_RETURN_OBJECTS = 0x10000
        const val PERM_FORCE_SIT_AVATAR = 0x20000
        const val PERM_CHANGE_ENV = 0x40000
        const val PERM_PRIVILEGED_DEBIT = 0x80000

        /** Caution bitmask: financial debit (`0x0002`) and elevated transfer (`0x80000`). */
        const val CAUTION_PERMISSIONS = PERM_DEBIT or PERM_PRIVILEGED_DEBIT

        /** Combined bitmask of all revocable LSL runtime permissions for `RevokePermissions`. */
        const val ALL_REVOCABLE_PERMISSIONS =
            PERM_DEBIT or
                PERM_TAKE_CONTROLS or
                PERM_REMAP_CONTROLS or
                PERM_TRIGGER_ANIMATION or
                PERM_ATTACH or
                PERM_RELEASE_OWNERSHIP or
                PERM_CHANGE_LINKS or
                PERM_CHANGE_JOINTS or
                PERM_CHANGE_PERMISSIONS or
                PERM_TRACK_CAMERA or
                PERM_CONTROL_CAMERA or
                PERM_TELEPORT or
                PERM_EXPERIENCE or
                PERM_SILENT_ESTATE_MANAGEMENT or
                PERM_OVERRIDE_ANIMATIONS or
                PERM_RETURN_OBJECTS or
                PERM_FORCE_SIT_AVATAR or
                PERM_CHANGE_ENV or
                PERM_PRIVILEGED_DEBIT
    }
}

/** Resident decision for an incoming Second Life Experience permission prompt. */
enum class ExperiencePermissionDecision {
    ALLOW,
    IGNORE,
    BLOCK,
}

/** Management action submitted to the `ExperiencePreferences` capability. */
enum class AgentExperienceAction {
    ALLOW,
    BLOCK,
    FORGET,
}

/**
 * Metadata summary for a Second Life Experience fetched from the `GetExperienceInfo` capability.
 */
data class ExperienceSummary(
    val experienceId: UUID,
    val name: String,
    val description: String = "",
    val ownerId: UUID? = null,
    val ownerName: String = "",
    val groupId: UUID? = null,
    val logoId: UUID? = null,
    val maturity: Int = 0,
    val properties: Int = 0,
    val slurl: String = "",
) {
    /** Human-readable maturity rating label derived from Second Life sim access codes (13/21/42). */
    val maturityLabel: String
        get() = when (maturity) {
            13 -> "General"
            21 -> "Moderate"
            42 -> "Adult"
            else -> "—"
        }
}

/**
 * Bitmask flags used in Second Life `ParcelAccessListRequest`, `ParcelAccessListReply`,
 * and `ParcelAccessListUpdate` UDP messages (`llparcel.h`).
 */
object ParcelAccessFlags {
    const val ACCESS: Long = 1L // AL_ACCESS (1 << 0)
    const val BAN: Long = 2L // AL_BAN (1 << 1)
    const val ALLOW_EXPERIENCE: Long = 8L // AL_ALLOW_EXPERIENCE (1 << 3)
    const val BLOCK_EXPERIENCE: Long = 16L // AL_BLOCK_EXPERIENCE (1 << 4)
}

/**
 * Session-scoped state for a resident's allowed and blocked Second Life Experiences,
 * synced lazily via `AgentExperiences` and enriched via cached `GetExperienceInfo` lookups.
 */
data class AgentExperiencesState(
    val allowedIds: List<UUID> = emptyList(),
    val blockedIds: List<UUID> = emptyList(),
    val summaries: Map<UUID, ExperienceSummary> = emptyMap(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val capabilitiesAvailable: Boolean = false,
    val canManage: Boolean = false,
)

/**
 * Session-scoped state for parcel-level Allowed and Blocked Second Life Experiences,
 * synced via `ParcelAccessListRequest`/`Reply` (`AL_ALLOW_EXPERIENCE` / `AL_BLOCK_EXPERIENCE`)
 * and enriched through the shared `GetExperienceInfo` cache.
 */
data class ParcelExperiencesState(
    val parcelLocalId: Int = -1,
    val allowedIds: List<UUID> = emptyList(),
    val blockedIds: List<UUID> = emptyList(),
    val summaries: Map<UUID, ExperienceSummary> = emptyMap(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val capabilitiesAvailable: Boolean = false,
    val findByNameAvailable: Boolean = false,
)

/**
 * Session-scoped state for region/estate-level Key (`trusted`), Allowed, and Blocked Second Life
 * Experiences, synced via the `RegionExperiences` HTTP capability and enriched through the shared
 * `GetExperienceInfo` cache.
 */
data class RegionExperiencesState(
    val keyIds: List<UUID> = emptyList(),
    val allowedIds: List<UUID> = emptyList(),
    val blockedIds: List<UUID> = emptyList(),
    val summaries: Map<UUID, ExperienceSummary> = emptyMap(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val capabilitiesAvailable: Boolean = false,
    val findByNameAvailable: Boolean = false,
)

/**
 * Session-scoped state for Second Life Experiences owned by a group,
 * synced lazily via the `GroupExperiences` HTTP capability and enriched
 * through the shared `GetExperienceInfo` cache.
 */
data class GroupExperiencesState(
    val groupId: UUID,
    val experienceIds: List<UUID> = emptyList(),
    val summaries: Map<UUID, ExperienceSummary> = emptyMap(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val capabilitiesAvailable: Boolean = false,
)

/**
 * Incoming Second Life Experience permission request delivered via UDP `ScriptQuestion`
 * (Low 188, trailing `Experience.ExperienceID`), optionally enriched asynchronously via
 * `GetExperienceInfo`.
 */
data class ExperiencePermissionPrompt(
    val experienceId: UUID,
    val objectId: UUID? = null,
    val objectName: String = "",
    val ownerId: UUID? = null,
    val ownerName: String = "",
    val experienceName: String = "",
    val description: String = "",
    val permissionMessage: String = "",
    val summary: ExperienceSummary? = null,
    val receivedAt: Long = System.currentTimeMillis(),
    val taskId: UUID? = objectId,
    val itemId: UUID? = null,
    val questions: Int = 0,
) {
    /** Resolved Experience title, falling back to the raw object name or Experience UUID. */
    val displayTitle: String
        get() = summary?.name?.takeIf { it.isNotBlank() }
            ?: experienceName.takeIf { it.isNotBlank() }
            ?: objectName.takeIf { it.isNotBlank() }
            ?: experienceId.toString()

    /** Resolved Experience owner name, or "—" when unknown. */
    val displayOwner: String
        get() = summary?.ownerName?.takeIf { it.isNotBlank() }
            ?: ownerName.takeIf { it.isNotBlank() }
            ?: "—"

    /** Resolved Experience description or simulator-supplied permission explanation. */
    val displayDescription: String
        get() = summary?.description?.takeIf { it.isNotBlank() }
            ?: description.takeIf { it.isNotBlank() }
            ?: permissionMessage.takeIf { it.isNotBlank() }
            ?: ""

    /** Requesting scripted object name when provided by the simulator. */
    val displayObjectName: String
        get() = objectName.takeIf { it.isNotBlank() } ?: ""
}

/**
 * Active script control capture state updated from simulator `ScriptControlChange` (Low 189) packets.
 *
 * [capturedMask] records all `AgentControl` bit flags currently held by scripts. [passOnMask] is the
 * subset of [capturedMask] where `PassToAgent` is true (normal avatar movement still applies alongside
 * script control events); controls in [blockedMask] have normal local locomotion suppressed.
 */
data class ScriptControlState(
    val capturedMask: Long = 0L,
    val passOnMask: Long = 0L,
) {
    /** True when one or more scripts currently hold any avatar controls. */
    val hasCapturedControls: Boolean get() = capturedMask != 0L

    /** Bitmask of captured controls whose normal avatar locomotion is suppressed (`PassToAgent = false`). */
    val blockedMask: Long get() = capturedMask and passOnMask.inv()

    /** True when all captured controls pass through to the agent (or when no controls are captured). */
    val passOn: Boolean get() = blockedMask == 0L

    /** True when any primary-fire / mouse button control (`LBUTTON` or `ML_LBUTTON`) is captured. */
    val hasButtonCapture: Boolean get() = (capturedMask and BUTTON_CAPTURE_MASK) != 0L

    /** True when any vertical movement control (`UP_POS` or `UP_NEG`) is captured. */
    val hasVerticalCapture: Boolean get() = (capturedMask and VERTICAL_CAPTURE_MASK) != 0L

    /** True when [controlBit] is captured by a script with `PassToAgent = false`. */
    fun isBlocked(controlBit: Long): Boolean = (blockedMask and controlBit) != 0L

    companion object {
        val NONE = ScriptControlState()

        /** Bitmask covering `UP_POS` and `UP_NEG` (bits 4–5). */
        const val VERTICAL_CAPTURE_MASK: Long = 0x10L or 0x20L

        /** Bitmask covering `LBUTTON_DOWN`, `LBUTTON_UP`, `ML_LBUTTON_DOWN`, and `ML_LBUTTON_UP` (bits 28–31). */
        const val BUTTON_CAPTURE_MASK: Long =
            0x10000000L or 0x20000000L or 0x40000000L or 0x80000000L
    }
}

/**
 * Per-bit reference counter for active script control holds across all 32 unsigned `AgentControl`
 * bits (`0..31`).
 *
 * `ScriptControlChange` (Low 193) packets carry no script ID, so overlapping scripts holding the
 * same control bits must be reference-counted per bit:
 * - A bit is present in [ScriptControlState.capturedMask] whenever its taken count is greater than `0`.
 * - A bit is present in [ScriptControlState.passOnMask] only when every holder of that bit passed
 *   controls through to the agent (`passedOnCount[bit] == takenCount[bit]`).
 *
 * Not thread-safe on its own; callers must synchronize access externally.
 */
class ScriptControlTracker {
    private val takenCount = IntArray(CONTROL_BIT_COUNT)
    private val passedOnCount = IntArray(CONTROL_BIT_COUNT)

    /** Apply one `ScriptControlChange` entry, updating per-bit take and pass-on counts. */
    fun apply(takeControls: Boolean, controls: Long, passToAgent: Boolean) {
        if (controls == 0L) return
        for (bit in 0 until CONTROL_BIT_COUNT) {
            val flag = 1L shl bit
            if ((controls and flag) == 0L) continue
            if (takeControls) {
                if (takenCount[bit] < Int.MAX_VALUE) {
                    takenCount[bit]++
                }
                if (passToAgent && passedOnCount[bit] < takenCount[bit]) {
                    passedOnCount[bit]++
                }
            } else {
                if (takenCount[bit] > 0) {
                    takenCount[bit]--
                }
                if (passToAgent && passedOnCount[bit] > 0) {
                    passedOnCount[bit]--
                }
                if (passedOnCount[bit] > takenCount[bit]) {
                    passedOnCount[bit] = takenCount[bit]
                }
            }
        }
    }

    /** Derive the current [ScriptControlState] bitmasks from the per-bit reference counts. */
    fun toState(): ScriptControlState {
        var captured = 0L
        var passOn = 0L
        for (bit in 0 until CONTROL_BIT_COUNT) {
            val taken = takenCount[bit]
            if (taken > 0) {
                val flag = 1L shl bit
                captured = captured or flag
                if (passedOnCount[bit] == taken) {
                    passOn = passOn or flag
                }
            }
        }
        return if (captured == 0L) {
            ScriptControlState.NONE
        } else {
            ScriptControlState(capturedMask = captured, passOnMask = passOn)
        }
    }

    /** Reset all per-bit take and pass-on counts to zero. */
    fun reset() {
        takenCount.fill(0)
        passedOnCount.fill(0)
    }

    /** Current total holder count for [bit] (`0..31`), or `0` if out of range. */
    fun takenCountForBit(bit: Int): Int = if (bit in 0 until CONTROL_BIT_COUNT) takenCount[bit] else 0

    /** Current pass-on holder count for [bit] (`0..31`), or `0` if out of range. */
    fun passedOnCountForBit(bit: Int): Int = if (bit in 0 until CONTROL_BIT_COUNT) passedOnCount[bit] else 0

    companion object {
        const val CONTROL_BIT_COUNT: Int = 32
    }
}

/**
 * Scripted object pay-price configuration from `PayPriceReply` (Low 162, `llSetPayPrice`),
 * matching Official Viewer `llfloaterpay.cpp` / `llpayinfo.h`.
 */
data class ObjectPayPrice(
    val objectId: UUID,
    val defaultPayPrice: Int,
    val rawButtons: List<Int>,
) {
    /** True unless `DefaultPayPrice == PAY_HIDE` (-1). */
    val allowCustomAmount: Boolean get() = defaultPayPrice != PAY_HIDE

    /** Pre-filled positive custom amount when `DefaultPayPrice > 0`, else null. */
    val suggestedCustomAmount: Int? get() = defaultPayPrice.takeIf { it > 0 }

    /**
     * Resolved quick-pay preset amounts in wire order (`llfloaterpay.cpp` `processPayPriceReply`):
     * slots marked [PAY_HIDE] (-1) or non-positive are omitted; slots marked [PAY_DEFAULT] (-2)
     * resolve to [DEFAULT_BUTTONS] at the same index.
     */
    val visiblePresetButtons: List<Int>
        get() =
            rawButtons.take(MAX_PAY_BUTTONS).mapIndexedNotNull { index, raw ->
                when {
                    raw == PAY_HIDE -> null
                    raw == PAY_DEFAULT -> DEFAULT_BUTTONS.getOrNull(index)
                    raw > 0 -> raw
                    else -> null
                }
            }

    /** True when at least one preset button or custom amount entry is available. */
    val isPayable: Boolean get() = allowCustomAmount || visiblePresetButtons.isNotEmpty()

    companion object {
        const val PAY_HIDE = -1
        const val PAY_DEFAULT = -2
        const val MAX_PAY_BUTTONS = 4
        val DEFAULT_BUTTONS: List<Int> = listOf(1, 5, 10, 20)
    }
}

/** Local pre-flight validation result for an L$ transfer before enabling confirmation or sending packets. */
sealed class PaymentValidationResult {
    data class Valid(
        val amount: Int,
    ) : PaymentValidationResult()

    data object EmptyAmount : PaymentValidationResult()

    data object InvalidAmount : PaymentValidationResult()

    data object BalanceUnavailable : PaymentValidationResult()

    data class InsufficientBalance(
        val available: Int,
        val requested: Int,
    ) : PaymentValidationResult()

    data object SelfTransferNotAllowed : PaymentValidationResult()

    data object CustomAmountHidden : PaymentValidationResult()

    data object ObjectNotPayable : PaymentValidationResult()
}

object PaymentValidator {
    /** Official Viewer `MoneyTransferRequest` transaction types (`lltransactiontypes.h`). */
    const val TRANS_GIFT = 5001
    const val TRANS_PAY_OBJECT = 5008

    /** Variable 1 UTF-8 budget excluding the trailing NUL byte written by `WireWriter.str1`. */
    const val MAX_DESCRIPTION_BYTES = 254

    /** Parse a strictly positive integer L$ amount (`>= 1`), rejecting zero, negatives, decimals, and overflow. */
    fun parsePositiveAmount(raw: String): Int? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.all(Char::isDigit)) return null
        val value = trimmed.toIntOrNull() ?: return null
        return value.takeIf { it >= 1 }
    }

    /** Validate a proposed L$ payment against the current session balance and optional `PayPriceReply` rules. */
    fun validate(
        amount: Int?,
        rawInputEmpty: Boolean = amount == null,
        currentBalance: Int?,
        isResident: Boolean,
        targetId: UUID,
        selfId: UUID?,
        payPrice: ObjectPayPrice? = null,
        usingCustomInput: Boolean = false,
    ): PaymentValidationResult {
        if (isResident && selfId != null && targetId == selfId) {
            return PaymentValidationResult.SelfTransferNotAllowed
        }
        if (!isResident && payPrice != null) {
            if (!payPrice.isPayable) return PaymentValidationResult.ObjectNotPayable
            if (usingCustomInput && !payPrice.allowCustomAmount) return PaymentValidationResult.CustomAmountHidden
        }
        if (amount == null) {
            return if (rawInputEmpty) PaymentValidationResult.EmptyAmount else PaymentValidationResult.InvalidAmount
        }
        if (amount < 1) return PaymentValidationResult.InvalidAmount
        if (currentBalance == null) return PaymentValidationResult.BalanceUnavailable
        if (amount > currentBalance) return PaymentValidationResult.InsufficientBalance(currentBalance, amount)
        return PaymentValidationResult.Valid(amount)
    }

    /** Truncate a UTF-8 description cleanly on code-point/character boundaries within [maxBytes]. */
    fun sanitizeDescription(
        description: String,
        maxBytes: Int = MAX_DESCRIPTION_BYTES,
    ): String {
        val trimmed = description.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.toByteArray(Charsets.UTF_8).size <= maxBytes) return trimmed
        val sb = StringBuilder()
        var used = 0
        var i = 0
        while (i < trimmed.length) {
            val cp = trimmed.codePointAt(i)
            val charCount = Character.charCount(cp)
            val chunk = trimmed.substring(i, i + charCount)
            val chunkBytes = chunk.toByteArray(Charsets.UTF_8).size
            if (used + chunkBytes > maxBytes) break
            sb.append(chunk)
            used += chunkBytes
            i += charCount
        }
        return sb.toString()
    }
}

enum class PaymentDirection { OUTGOING, INCOMING, SYSTEM }

enum class PaymentStatus { SENT, CONFIRMED, RECEIVED, FAILED }

/** Session-scoped record of an L$ transfer or simulator `MoneyBalanceReply` payment notice. */
data class PaymentNotice(
    val id: Long,
    val direction: PaymentDirection,
    val status: PaymentStatus,
    val targetId: UUID?,
    val targetName: String,
    val isResident: Boolean,
    val ownerName: String? = null,
    val amount: Int,
    val description: String = "",
    val simulatorMessage: String = "",
    val balanceAfter: Int? = null,
    val timestampMs: Long,
    val categoryOverride: SpendCategory? = null,
    val eventSessionId: String? = null,
)

/** Outcome of `ViewerSession.submitConfirmedPayment`. */
sealed class PaymentSubmissionResult {
    data class Sent(
        val notice: PaymentNotice,
    ) : PaymentSubmissionResult()

    data class Rejected(
        val reason: PaymentValidationResult,
    ) : PaymentSubmissionResult()

    data class BlockedByRlva(
        val typedReason: SessionNoticeReason,
    ) : PaymentSubmissionResult()

    data object BlockedByGuestHandoff : PaymentSubmissionResult()

    data object Disconnected : PaymentSubmissionResult()
}

/** Raised when a one-time simulator `uploader` capability URL has expired and a fresh quote is required. */
class UploadQuoteExpiredException(
    message: String,
) : java.io.IOException(message)

/** Standard Second Life `SimStats` (`LLStatID`) indices. */
object SimStatId {
    const val TIME_DILATION = 0
    const val SIM_FPS = 1
    const val PHYSICS_FPS = 2
    const val AGENT_UPDATES = 3
    const val FRAME_MS = 4
    const val NET_TIME = 5
    const val SIM_OTHER_TIME = 6
    const val PHYSICS_TIME = 7
    const val AGENT_TIME = 8
    const val IMAGE_TIME = 9
    const val SCRIPTS_TIME = 10
    const val SIM_OBJECTS = 11
    const val SIM_ACTIVE_OBJECTS = 12
    const val AGENTS = 13
    const val ACTIVE_SCRIPTS = 15
    const val SIM_SCRIPT_IPS = 16
    const val SIM_IN_PPS = 17
    const val SIM_OUT_PPS = 18
    const val SIM_SPARE_MS = 32
    const val SIM_SLEEP_MS = 33
    const val MIN_TELEMETRY_INTERVAL_MS = 1_000L
}

/**
 * Live simulator and circuit health snapshot combining `SimStats` UDP metrics with
 * `Circuit.lastPingRttMs` and `Circuit.packetLossRatio`.
 */
data class SimTelemetry(
    val simFps: Float? = null,
    val timeDilation: Float? = null,
    val physicsFps: Float? = null,
    val pingRttMs: Long? = null,
    val packetLossRatio: Float = 0f,
    val activeAgents: Int? = null,
    val activeScripts: Int? = null,
    val updatedAtMs: Long = 0L,
    val frameTimeMs: Float? = null,
    val netTimeMs: Float? = null,
    val physicsTimeMs: Float? = null,
    val scriptsTimeMs: Float? = null,
    val agentTimeMs: Float? = null,
    val imageTimeMs: Float? = null,
    val simObjects: Int? = null,
    val activeObjects: Int? = null,
    val spareTimeMs: Float? = null,
    val sleepTimeMs: Float? = null,
    val scriptIps: Float? = null,
    val inPps: Float? = null,
    val outPps: Float? = null,
) {
    val hasLiveSample: Boolean get() = updatedAtMs > 0L

    /** C.17 freshness: live only within [LIVE_MAX_AGE_MS]; future timestamps are stale. */
    fun freshness(nowMs: Long): SimStatsFreshness = when {
        updatedAtMs <= 0L -> SimStatsFreshness.NO_SAMPLE
        nowMs < updatedAtMs -> SimStatsFreshness.STALE
        nowMs - updatedAtMs <= LIVE_MAX_AGE_MS -> SimStatsFreshness.LIVE
        else -> SimStatsFreshness.STALE
    }

    /** Age of the sample, or null when there is no sample or the timestamp is in the future. */
    fun ageMs(nowMs: Long): Long? = if (updatedAtMs > 0L && nowMs >= updatedAtMs) nowMs - updatedAtMs else null

    /** "updated Ns/Nm/Nh/Nd ago" (floored); unknown age is stated, never invented. */
    fun ageLabel(nowMs: Long): String {
        val age = ageMs(nowMs) ?: return "age unknown"
        val sec = age / 1_000L
        return when {
            sec < 60L -> "updated ${sec}s ago"
            sec < 3_600L -> "updated ${sec / 60L}m ago"
            sec < 86_400L -> "updated ${sec / 3_600L}h ago"
            else -> "updated ${sec / 86_400L}d ago"
        }
    }

    /** Last-update wall time `yyyy-MM-dd HH:mm:ss` local, or null without a sample. */
    fun lastUpdateLabel(): String? = if (updatedAtMs > 0L) {
        LAST_UPDATE_FORMATTER.format(Instant.ofEpochMilli(updatedAtMs).atZone(ZoneId.systemDefault()))
    } else {
        null
    }

    fun formatSnapshot(regionName: String? = null): String {
        val fpsText = simFps?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "—"
        val dilationText = timeDilation?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "—"
        val pingText = pingRttMs?.takeIf { it >= 0L }?.let { "$it ms" } ?: "—"
        val lossText = String.format(java.util.Locale.US, "%.1f%%", (packetLossRatio * 100f).coerceIn(0f, 100f))
        val regionLabel = regionName?.takeIf { it.isNotBlank() } ?: "—"
        return "Region: $regionLabel | Sim FPS: $fpsText | Time Dilation: $dilationText | Ping RTT: $pingText | Packet Loss: $lossText"
    }

    /**
     * Snapshot with C.17 freshness suffix, so a paste cannot pass stale figures
     * off as current: live carries age+source, stale carries last-update
     * date+source+last-known, no-sample says so.
     */
    fun formatSnapshotWithFreshness(regionName: String? = null, nowMs: Long): String {
        val source = regionName?.takeIf { it.isNotBlank() }
            ?.let { "source: SimStats from $it" } ?: "source: unknown"
        val suffix = when (freshness(nowMs)) {
            SimStatsFreshness.LIVE -> "SIMSTATS·LIVE | ${ageLabel(nowMs)} | $source"

            SimStatsFreshness.STALE ->
                "SIMSTATS·STALE (last-known) | last update ${lastUpdateLabel() ?: "unknown"} | ${ageLabel(nowMs)} | $source"

            SimStatsFreshness.NO_SAMPLE -> "SIMSTATS·NO SAMPLE | $source"
        }
        return formatSnapshot(regionName) + " | " + suffix
    }

    companion object {
        /** Live window pinned by mirror cycle 578 / design C.17. */
        const val LIVE_MAX_AGE_MS: Long = 2_500L

        private val LAST_UPDATE_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
    }
}

/** C.17 SimStats freshness states; stale never reads as live. */
enum class SimStatsFreshness { NO_SAMPLE, LIVE, STALE }

/** Quick pre-modal availability check for enabling/disabling the Buy Land entry button. */
sealed class ParcelBuyAvailability {
    data object Available : ParcelBuyAvailability()

    data object NotForSale : ParcelBuyAvailability()

    data class RestrictedToAnotherBuyer(
        val authorizedBuyerId: UUID,
    ) : ParcelBuyAvailability()
}

/** Local validation outcome before transmitting `ParcelBuy` or `ParcelBuyPass`. */
sealed class ParcelPurchaseValidationResult {
    data class Valid(
        val price: Int,
    ) : ParcelPurchaseValidationResult()

    data object NoParcelSelected : ParcelPurchaseValidationResult()

    data object NotForSale : ParcelPurchaseValidationResult()

    data object InvalidPrice : ParcelPurchaseValidationResult()

    data class RestrictedToAnotherBuyer(
        val authorizedBuyerId: UUID,
    ) : ParcelPurchaseValidationResult()

    data object BalanceUnavailable : ParcelPurchaseValidationResult()

    data class InsufficientBalance(
        val available: Int,
        val required: Int,
    ) : ParcelPurchaseValidationResult() {
        val shortfall: Int get() = (required - available).coerceAtLeast(0)
    }

    data object CovenantNotLoaded : ParcelPurchaseValidationResult()

    data object CovenantNotAccepted : ParcelPurchaseValidationResult()

    data object NoEligibleGroupSelected : ParcelPurchaseValidationResult()

    data class MissingGroupLandDeedPower(
        val groupName: String,
    ) : ParcelPurchaseValidationResult()

    data object PassNotEnabled : ParcelPurchaseValidationResult()

    data object PreflightPending : ParcelPurchaseValidationResult()

    data class PreflightFailed(
        val message: String,
    ) : ParcelPurchaseValidationResult()

    data object MembershipUpgradeRequired : ParcelPurchaseValidationResult()

    data object TierIncreaseNotAccepted : ParcelPurchaseValidationResult()
}

/** Membership upgrade requirement parsed from `buyLandPrep` (`membership` struct). */
data class LandMembershipUpgradeInfo(
    val upgradeRequired: Boolean = false,
    val action: String = "",
    val planLabels: List<String> = emptyList(),
    val upgradeUrl: String = "",
)

/** Monthly land-use fee impact parsed from `buyLandPrep` (`landUse` struct). */
data class LandUseImpactInfo(
    val upgradeRequired: Boolean = false,
    val action: String = "",
)

/** Successful `buyLandPrep` preflight outcome matching `llfloaterbuyland.cpp`. */
data class LandPreflightResult(
    val membership: LandMembershipUpgradeInfo = LandMembershipUpgradeInfo(),
    val landUse: LandUseImpactInfo = LandUseImpactInfo(),
)

/** Lifecycle state of the XML-RPC `buyLandPrep` preflight check. */
sealed class LandPreflightState {
    /** Active grid publishes no `helperUri` economy endpoint (e.g., OpenSim or local grid). */
    data object NotApplicable : LandPreflightState()

    /** XML-RPC `buyLandPrep` request is currently in flight. */
    data object Loading : LandPreflightState()

    /** `buyLandPrep` succeeded with parsed membership and monthly land-use fee details. */
    data class Ready(
        val result: LandPreflightResult,
    ) : LandPreflightState()

    /** `buyLandPrep` timed out, failed transport/security validation, or returned a server fault/error. */
    data class Error(
        val message: String,
        val errorUrl: String = "",
    ) : LandPreflightState()
}

/** Outcome of `ViewerSession.buyCurrentParcel` or `ViewerSession.buyParcelPass`. */
sealed class ParcelPurchaseSubmissionResult {
    data class Sent(
        val notice: PaymentNotice,
    ) : ParcelPurchaseSubmissionResult()

    data class Rejected(
        val reason: ParcelPurchaseValidationResult,
    ) : ParcelPurchaseSubmissionResult()

    data class BlockedByRlva(
        val reason: SessionNoticeReason,
    ) : ParcelPurchaseSubmissionResult()

    data object Disconnected : ParcelPurchaseSubmissionResult()
}

/**
 * Pure local validator for `ParcelBuy` (Low 213) and `ParcelBuyPass` (Low 206), mirroring the
 * Official Second Life Viewer (`llfloaterbuyland.cpp`) guardrails.
 */
object ParcelPurchaseValidator {
    private val ZERO_UUID = UUID(0L, 0L)

    /** True when the estate covenant UUID is non-zero and requires display + explicit acceptance. */
    fun requiresCovenantAcceptance(covenantId: UUID?): Boolean = covenantId != null && covenantId != ZERO_UUID

    /** Determine whether the Buy Land button should be enabled for [parcel] and [selfId]. */
    fun checkAvailability(
        parcel: ParcelInfo,
        selfId: UUID?,
    ): ParcelBuyAvailability {
        if ((parcel.parcelFlags and ParcelFlags.FOR_SALE) == 0L) {
            return ParcelBuyAvailability.NotForSale
        }
        val authBuyer = parcel.authBuyerId?.takeIf { it != ZERO_UUID }
        if (authBuyer != null && authBuyer != selfId) {
            return ParcelBuyAvailability.RestrictedToAnotherBuyer(authBuyer)
        }
        return ParcelBuyAvailability.Available
    }

    /** Validate a personal or group land purchase prior to transmitting `ParcelBuy`. */
    fun validatePurchase(
        parcel: ParcelInfo?,
        selfId: UUID?,
        currentBalance: Int?,
        buyForGroup: Boolean = false,
        selectedGroup: GroupInfo? = null,
        covenantId: UUID? = null,
        covenantLoaded: Boolean = false,
        covenantAccepted: Boolean = false,
        preflightState: LandPreflightState = LandPreflightState.NotApplicable,
        tierIncreaseAccepted: Boolean = false,
    ): ParcelPurchaseValidationResult {
        if (parcel == null || parcel.localId < 0) {
            return ParcelPurchaseValidationResult.NoParcelSelected
        }
        if ((parcel.parcelFlags and ParcelFlags.FOR_SALE) == 0L) {
            return ParcelPurchaseValidationResult.NotForSale
        }
        if (parcel.salePrice < 0) {
            return ParcelPurchaseValidationResult.InvalidPrice
        }
        val authBuyer = parcel.authBuyerId?.takeIf { it != ZERO_UUID }
        if (authBuyer != null && authBuyer != selfId) {
            return ParcelPurchaseValidationResult.RestrictedToAnotherBuyer(authBuyer)
        }
        if (buyForGroup) {
            if (selectedGroup == null || selectedGroup.id == ZERO_UUID) {
                return ParcelPurchaseValidationResult.NoEligibleGroupSelected
            }
            if (!selectedGroup.canBuyLandForGroup) {
                return ParcelPurchaseValidationResult.MissingGroupLandDeedPower(selectedGroup.name)
            }
        }
        when (preflightState) {
            LandPreflightState.NotApplicable -> Unit

            LandPreflightState.Loading -> return ParcelPurchaseValidationResult.PreflightPending

            is LandPreflightState.Error -> return ParcelPurchaseValidationResult.PreflightFailed(preflightState.message)

            is LandPreflightState.Ready -> {
                if (preflightState.result.membership.upgradeRequired) {
                    return ParcelPurchaseValidationResult.MembershipUpgradeRequired
                }
                if (preflightState.result.landUse.upgradeRequired && !tierIncreaseAccepted) {
                    return ParcelPurchaseValidationResult.TierIncreaseNotAccepted
                }
            }
        }
        if (requiresCovenantAcceptance(covenantId)) {
            if (!covenantLoaded) return ParcelPurchaseValidationResult.CovenantNotLoaded
            if (!covenantAccepted) return ParcelPurchaseValidationResult.CovenantNotAccepted
        }
        if (parcel.salePrice > 0) {
            if (currentBalance == null) return ParcelPurchaseValidationResult.BalanceUnavailable
            if (currentBalance < parcel.salePrice) {
                return ParcelPurchaseValidationResult.InsufficientBalance(currentBalance, parcel.salePrice)
            }
        }
        return ParcelPurchaseValidationResult.Valid(parcel.salePrice)
    }

    /** Validate a timed parcel access pass purchase prior to transmitting `ParcelBuyPass`. */
    fun validatePassPurchase(
        parcel: ParcelInfo?,
        currentBalance: Int?,
    ): ParcelPurchaseValidationResult {
        if (parcel == null || parcel.localId < 0) {
            return ParcelPurchaseValidationResult.NoParcelSelected
        }
        if ((parcel.parcelFlags and ParcelFlags.USE_PASS_LIST) == 0L || parcel.passPrice <= 0) {
            return ParcelPurchaseValidationResult.PassNotEnabled
        }
        if (currentBalance == null) {
            return ParcelPurchaseValidationResult.BalanceUnavailable
        }
        if (currentBalance < parcel.passPrice) {
            return ParcelPurchaseValidationResult.InsufficientBalance(currentBalance, parcel.passPrice)
        }
        return ParcelPurchaseValidationResult.Valid(parcel.passPrice)
    }
}

/** Validation outcome for listing, updating, or canceling a parcel sale via `ParcelPropertiesUpdate`. */
sealed class ParcelSaleValidationResult {
    data class Valid(
        val salePrice: Int,
        val authBuyerId: UUID?,
        val isFreePublicSale: Boolean,
    ) : ParcelSaleValidationResult()

    data object NoParcelSelected : ParcelSaleValidationResult()

    data object NotAuthorized : ParcelSaleValidationResult()

    data object InvalidPrice : ParcelSaleValidationResult()

    data object MissingAuthorizedBuyer : ParcelSaleValidationResult()
}

/** Pure local validator for `SellLandModal` and `ViewerSession.setParcelForSale`. */
object ParcelSaleValidator {
    private val ZERO_UUID = UUID(0L, 0L)

    /** Parse a user-entered non-negative L$ sale price (allowing commas/spaces), or null if invalid. */
    fun parseSalePrice(raw: String): Int? {
        val cleaned = raw.trim().replace(",", "").replace(" ", "")
        if (cleaned.isEmpty()) return null
        val parsed = cleaned.toIntOrNull() ?: return null
        return parsed.takeIf { it >= 0 }
    }

    /** True when listing a parcel for L$ 0 to Anyone, which requires an inline warning before submission. */
    fun isFreeSaleToAnyone(
        salePrice: Int,
        authBuyerId: UUID?,
    ): Boolean = salePrice == 0 && (authBuyerId == null || authBuyerId == ZERO_UUID)

    /** Validate a parcel sale listing or sale cancellation request. */
    fun validateSale(
        parcel: ParcelInfo?,
        selfId: UUID?,
        groups: List<GroupInfo>,
        forSale: Boolean,
        salePrice: Int?,
        specificBuyer: Boolean = false,
        authBuyerId: UUID? = null,
        isGodlike: Boolean = false,
    ): ParcelSaleValidationResult {
        if (parcel == null || parcel.localId < 0) {
            return ParcelSaleValidationResult.NoParcelSelected
        }
        if (!canSetParcelSale(parcel = parcel, selfId = selfId, groups = groups, isGodlike = isGodlike)) {
            return ParcelSaleValidationResult.NotAuthorized
        }
        if (!forSale) {
            return ParcelSaleValidationResult.Valid(
                salePrice = 0,
                authBuyerId = null,
                isFreePublicSale = false,
            )
        }
        if (salePrice == null || salePrice < 0) {
            return ParcelSaleValidationResult.InvalidPrice
        }
        val normalizedBuyer = authBuyerId?.takeIf { it != ZERO_UUID }
        if (specificBuyer && normalizedBuyer == null) {
            return ParcelSaleValidationResult.MissingAuthorizedBuyer
        }
        val effectiveBuyer = if (specificBuyer) normalizedBuyer else null
        return ParcelSaleValidationResult.Valid(
            salePrice = salePrice,
            authBuyerId = effectiveBuyer,
            isFreePublicSale = isFreeSaleToAnyone(salePrice, effectiveBuyer),
        )
    }
}

/**
 * Simulator-reported metadata, permissions, and sale details for an in-world object
 * (`ObjectProperties` Medium 9 / `ObjectPropertiesFamily` Medium 10).
 * Nothing here is invented; fields absent in `ObjectPropertiesFamily` stay empty or null
 * until full `ObjectProperties` arrives.
 */
data class ObjectInspectInfo(
    val objectId: UUID,
    val creatorId: UUID? = null,
    val ownerId: UUID? = null,
    val groupId: UUID? = null,
    val lastOwnerId: UUID? = null,
    val baseMask: Long = 0L,
    val ownerMask: Long = 0L,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val nextOwnerMask: Long = 0L,
    val saleType: Int = 0,
    val salePrice: Int = 0,
    val name: String = "",
    val description: String = "",
    val touchName: String = "",
    val sitName: String = "",
    val creationDate: Long = 0L,
) {
    val isForSale: Boolean get() = saleType in 1..3 && salePrice >= 0
    val saleTypeLabel: String get() =
        when (saleType) {
            1 -> "Original"
            2 -> "Copy"
            3 -> "Contents"
            else -> "Not for sale"
        }
}

typealias ObjectPropertiesInfo = ObjectInspectInfo

/** Standard SL prim presets for the Build Studio rezzer and shape converter. */
enum class PrimPreset(
    val label: String,
    val pathCurve: Int,
    val profileCurve: Int,
    val pathScaleX: Int = 100,
    val pathScaleY: Int = 100,
) {
    BOX("Box", pathCurve = 16, profileCurve = 1),
    CYLINDER("Cylinder", pathCurve = 16, profileCurve = 0),
    PRISM("Prism", pathCurve = 16, profileCurve = 2),
    SPHERE("Sphere", pathCurve = 32, profileCurve = 5),
    TORUS("Torus", pathCurve = 32, profileCurve = 0, pathScaleX = 100, pathScaleY = 175),
    TUBE("Tube", pathCurve = 32, profileCurve = 1, pathScaleX = 100, pathScaleY = 175),
    RING("Ring", pathCurve = 32, profileCurve = 2, pathScaleX = 100, pathScaleY = 175),
}

/** One item inside an in-world object's contents (Task Inventory). */
data class TaskInventoryItem(
    val itemId: UUID,
    val parentId: UUID,
    val assetId: UUID?,
    val name: String,
    val description: String,
    val assetType: Int,
    val invType: Int,
    val flags: Long = 0L,
    val ownerMask: Long = 0L,
    val nextOwnerMask: Long = 0L,
    val ownerId: UUID? = null,
    val baseMask: Long = 0L,
    val groupMask: Long = 0L,
    val everyoneMask: Long = 0L,
    val groupId: UUID? = null,
    val creatorId: UUID? = null,
    val lastOwnerId: UUID? = null,
    val saleType: Int = 0,
    val salePrice: Int = 0,
    val creationDate: Int = 0,
    val groupOwned: Boolean = false,
) {
    val isScript: Boolean get() = assetType == 10
    val isNotecard: Boolean get() = assetType == 7
    val isLandmark: Boolean get() = assetType == 3

    /** True when the owner permission mask grants modify (`PERM_MODIFY = 0x4000L`). */
    val canModify: Boolean get() = (ownerMask and InventoryPermissions.PERM_MODIFY) != 0L

    /** True when the owner permission mask grants copy (`PERM_COPY = 0x8000L`). */
    val canCopy: Boolean get() = (ownerMask and InventoryPermissions.PERM_COPY) != 0L
    val typeLabel: String get() =
        when (assetType) {
            0 -> "Texture"
            1 -> "Sound"
            2 -> "Calling Card"
            3 -> "Landmark"
            4 -> "Legacy Script"
            5 -> "Clothing"
            6 -> "Object"
            7 -> "Notecard"
            8 -> "Folder"
            10 -> "LSL Script"
            11 -> "LSL Bytecode"
            12 -> "Texture (TGA)"
            13 -> "Body Part"
            15 -> "Snapshot"
            17 -> "Sound (WAV)"
            18 -> "Image (TGA)"
            19 -> "Image (JPEG)"
            20 -> "Animation"
            21 -> "Gesture"
            22 -> "Simstate"
            24 -> "Link"
            25 -> "Folder Link"
            49 -> "Mesh"
            56 -> "Settings"
            57 -> "Material"
            else -> "Asset ($assetType)"
        }
}

/** High-level scripting language family supported by the mobile script studio. */
enum class ScriptLanguage {
    LSL,
    SLUA,
}

/**
 * Compiler/runtime target serialized in `UpdateScriptTask` and `UpdateScriptAgent` LLSD payloads.
 *
 * `SLUA` serializes as `"luau"` by default (or `"slua"` when explicitly advertised by the
 * simulator's `SimulatorFeatures`), while `MONO` and `LSL2` preserve legacy `"mono"` and `"lsl2"`.
 */
enum class ScriptTarget(
    val wireValue: String,
    val language: ScriptLanguage,
) {
    MONO(wireValue = "mono", language = ScriptLanguage.LSL),
    LSL2(wireValue = "lsl2", language = ScriptLanguage.LSL),
    SLUA(wireValue = "luau", language = ScriptLanguage.SLUA),
    ;

    val isMono: Boolean get() = this == MONO
    val isSlua: Boolean get() = this == SLUA

    /** Resolve the exact `target` wire string for a region's advertised SLua target name. */
    fun wireValueFor(sluaWireOverride: String? = null): String = when (this) {
        MONO -> "mono"
        LSL2 -> "lsl2"
        SLUA -> sluaWireOverride?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: wireValue
    }

    companion object {
        fun fromMonoFlag(isMono: Boolean): ScriptTarget = if (isMono) MONO else LSL2

        fun fromWireValue(raw: String?): ScriptTarget = when (raw?.trim()?.lowercase()) {
            "lsl2", "lso" -> LSL2
            "luau", "slua" -> SLUA
            else -> MONO
        }
    }
}

/** Runtime status of a script inside an object (`ScriptRunningReply` and `UpdateScriptTask`). */
data class ScriptRunStatus(
    val objectId: UUID,
    val itemId: UUID,
    val running: Boolean,
    val mono: Boolean,
    val target: ScriptTarget = ScriptTarget.fromMonoFlag(mono),
)

/** Outcome of compiling/saving an LSL script via `UpdateScriptTask` capability. */
data class ScriptCompileResult(
    val success: Boolean,
    val compiled: Boolean,
    val running: Boolean,
    val errors: List<String> = emptyList(),
    val newAssetId: UUID? = null,
    val preprocessorDiagnostics: List<LslPreprocessorDiagnostic> = emptyList(),
)

/** Load lifecycle for an in-world object's task inventory Xfer. */
sealed class TaskInventoryLoadState {
    data object Loading : TaskInventoryLoadState()

    data class Loaded(
        val items: List<TaskInventoryItem>,
    ) : TaskInventoryLoadState()

    data class Failed(
        val reason: String,
    ) : TaskInventoryLoadState()
}

/**
 * Parser for Second Life's ASCII `taskinventory` Xfer file (`inv_item\t0 { ... }` blocks)
 * produced by `ReplyTaskInventory`.
 */
object TaskInventoryParser {
    private val assetTypeMap =
        mapOf(
            "texture" to 0,
            "sound" to 1,
            "callcard" to 2,
            "landmark" to 3,
            "lndmrk" to 3,
            "script" to 4,
            "clothing" to 5,
            "object" to 6,
            "notecard" to 7,
            "category" to 8,
            "lsltext" to 10,
            "lslbyte" to 11,
            "txtr_tga" to 12,
            "bodypart" to 13,
            "snapshot" to 15,
            "snd_wav" to 17,
            "img_tga" to 18,
            "jpeg" to 19,
            "animatn" to 20,
            "animation" to 20,
            "gesture" to 21,
            "simstate" to 22,
            "link" to 24,
            "link_f" to 25,
            "mesh" to 49,
            "settings" to 56,
            "material" to 57,
        )

    private val invTypeMap =
        mapOf(
            "texture" to 0,
            "sound" to 1,
            "callcard" to 2,
            "landmark" to 3,
            "lndmrk" to 3,
            "clothing" to 18,
            "wearable" to 18,
            "bodypart" to 18,
            "object" to 6,
            "notecard" to 7,
            "category" to 8,
            "root" to 9,
            "lsl" to 10,
            "script" to 10,
            "snapshot" to 15,
            "attach" to 17,
            "attachment" to 17,
            "animatn" to 19,
            "animation" to 19,
            "gesture" to 20,
            "mesh" to 22,
            "settings" to 25,
            "material" to 26,
        )

    fun parse(rawText: String): List<TaskInventoryItem> {
        if (rawText.isBlank()) return emptyList()
        val items = ArrayList<TaskInventoryItem>()
        var inItem = false
        var braceDepth = 0
        var itemId: UUID? = null
        var parentId = UUID(0, 0)
        var assetId: UUID? = null
        var name = ""
        var desc = ""
        var assetType = -1
        var invType = -1
        var flags = 0L
        var baseMask = 0L
        var ownerMask = 0L
        var groupMask = 0L
        var everyoneMask = 0L
        var nextMask = 0L
        var ownerId: UUID? = null
        var groupId: UUID? = null
        var creatorId: UUID? = null
        var lastOwnerId: UUID? = null
        var saleType = 0
        var salePrice = 0
        var creationDate = 0
        var explicitGroupOwned: Boolean? = null

        fun parseSaleType(rawValue: String): Int = when (rawValue.trim().lowercase()) {
            "not", "none", "0" -> 0
            "orig", "original", "1" -> 1
            "copy", "2" -> 2
            "cntn", "contents", "3" -> 3
            else -> rawValue.trim().toIntOrNull() ?: 0
        }

        fun flush() {
            val id = itemId ?: return
            val resolvedOwnerId = ownerId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
            val resolvedGroupId = groupId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
            val resolvedCreatorId = creatorId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
            val resolvedLastOwnerId = lastOwnerId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
            val resolvedGroupOwned = explicitGroupOwned ?: ObjectPermissionsLogic.isGroupOwned(resolvedOwnerId, resolvedGroupId)
            items += TaskInventoryItem(
                itemId = id,
                parentId = parentId,
                assetId = assetId?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
                name = name.ifBlank { "Unnamed Item" },
                description = desc,
                assetType = assetType,
                invType = invType,
                flags = flags,
                ownerMask = ownerMask,
                nextOwnerMask = nextMask,
                ownerId = resolvedOwnerId,
                baseMask = baseMask,
                groupMask = groupMask,
                everyoneMask = everyoneMask,
                groupId = resolvedGroupId,
                creatorId = resolvedCreatorId,
                lastOwnerId = resolvedLastOwnerId,
                saleType = saleType,
                salePrice = salePrice,
                creationDate = creationDate,
                groupOwned = resolvedGroupOwned,
            )
            itemId = null
            parentId = UUID(0, 0)
            assetId = null
            name = ""
            desc = ""
            assetType = -1
            invType = -1
            flags = 0L
            baseMask = 0L
            ownerMask = 0L
            groupMask = 0L
            everyoneMask = 0L
            nextMask = 0L
            ownerId = null
            groupId = null
            creatorId = null
            lastOwnerId = null
            saleType = 0
            salePrice = 0
            creationDate = 0
            explicitGroupOwned = null
        }

        for (raw in rawText.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("inv_item") -> {
                    if (inItem) flush()
                    inItem = true
                    braceDepth = if (line.endsWith("{")) 1 else 0
                }

                inItem && line == "{" -> {
                    braceDepth++
                }

                inItem && line == "}" -> {
                    braceDepth--
                    if (braceDepth <= 0) {
                        flush()
                        inItem = false
                        braceDepth = 0
                    }
                }

                inItem && line.endsWith("{") -> {
                    braceDepth++
                }

                inItem -> {
                    val sep = line.indexOfFirst { it == ' ' || it == '\t' }
                    if (sep <= 0) continue
                    val key = line.substring(0, sep).trim()
                    val value = line.substring(sep + 1).trim()
                    when (key) {
                        "item_id" -> itemId = runCatching { UUID.fromString(value) }.getOrNull()
                        "parent_id" -> parentId = runCatching { UUID.fromString(value) }.getOrDefault(UUID(0, 0))
                        "asset_id" -> assetId = runCatching { UUID.fromString(value) }.getOrNull()
                        "name" -> name = value.removeSuffix("|")
                        "desc" -> desc = value.removeSuffix("|")
                        "type" -> assetType = value.toIntOrNull() ?: (assetTypeMap[value.lowercase()] ?: -1)
                        "inv_type" -> invType = value.toIntOrNull() ?: (invTypeMap[value.lowercase()] ?: -1)
                        "flags" -> flags = value.toLongOrNull(16) ?: value.toLongOrNull() ?: 0L
                        "base_mask" -> baseMask = value.toLongOrNull(16) ?: value.toLongOrNull() ?: 0L
                        "owner_mask" -> ownerMask = value.toLongOrNull(16) ?: value.toLongOrNull() ?: 0L
                        "group_mask" -> groupMask = value.toLongOrNull(16) ?: value.toLongOrNull() ?: 0L
                        "everyone_mask" -> everyoneMask = value.toLongOrNull(16) ?: value.toLongOrNull() ?: 0L
                        "next_owner_mask", "next_mask" -> nextMask = value.toLongOrNull(16) ?: value.toLongOrNull() ?: 0L
                        "owner_id" -> ownerId = runCatching { UUID.fromString(value) }.getOrNull()
                        "group_id" -> groupId = runCatching { UUID.fromString(value) }.getOrNull()
                        "creator_id" -> creatorId = runCatching { UUID.fromString(value) }.getOrNull()
                        "last_owner_id" -> lastOwnerId = runCatching { UUID.fromString(value) }.getOrNull()
                        "sale_type" -> saleType = parseSaleType(value)
                        "sale_price" -> salePrice = value.toIntOrNull() ?: 0
                        "creation_date" -> creationDate = value.toIntOrNull() ?: 0
                        "is_owner_group" -> explicitGroupOwned = value == "1" || value.equals("true", ignoreCase = true)
                    }
                }
            }
        }
        if (inItem) flush()
        val nameComparator = LocaleCollation.stringComparator()
        return items.sortedWith(compareByDescending<TaskInventoryItem> { it.isScript }.thenBy(nameComparator) { it.name })
    }
}
