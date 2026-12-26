package app.linkpoint.core.model

import java.util.UUID

/**
 * Creator next-owner permission policy presets for auditing product boxes in Build Studio.
 */
enum class BoxPermissionPreset(
    val targetNextOwnerMask: Long,
    val allowsCopyTransfer: Boolean = false,
) {
    COPY_NO_TRANSFER(
        targetNextOwnerMask = ObjectPermissionsLogic.PERM_COPY,
    ),
    MOD_COPY_NO_TRANSFER(
        targetNextOwnerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
    ),
    NO_COPY_TRANSFER(
        targetNextOwnerMask = ObjectPermissionsLogic.PERM_TRANSFER,
    ),
    MOD_NO_COPY_TRANSFER(
        targetNextOwnerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_TRANSFER,
    ),
    FULL_PERM(
        targetNextOwnerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
        allowsCopyTransfer = true,
    ),
}

/** Packaging readiness checks for an in-world product box container. */
enum class BoxPackagingWarning {
    DEFAULT_OR_BLANK_NAME,
    MISSING_UNPACKER_SCRIPT,
    MISSING_LANDMARK,
    MISSING_NOTECARD,
}

/** Per-item audit severity used to highlight Copy+Transfer leaks and preset mismatches. */
enum class BoxItemAuditSeverity {
    OK,
    WARNING,
    CRITICAL,
}

/** Per-item preflight evaluation result for one [TaskInventoryItem] inside a box. */
data class BoxItemAuditResult(
    val item: TaskInventoryItem,
    val nextOwnerModify: Boolean,
    val nextOwnerCopy: Boolean,
    val nextOwnerTransfer: Boolean,
    val hasCopyTransferLeak: Boolean,
    val matchesPreset: Boolean,
    val canModifyItem: Boolean,
    val sanitizedFixMask: Long,
    val isFixable: Boolean,
    val severity: BoxItemAuditSeverity,
)

/** Aggregate preflight audit report for an in-world product box and its task inventory. */
data class BoxPreflightAuditReport(
    val preset: BoxPermissionPreset,
    val itemResults: List<BoxItemAuditResult>,
    val packagingWarnings: List<BoxPackagingWarning>,
) {
    val leakCount: Int get() = itemResults.count { it.hasCopyTransferLeak }
    val mismatchCount: Int get() = itemResults.count { !it.matchesPreset }
    val fixableItems: List<BoxItemAuditResult> get() = itemResults.filter { it.isFixable }
    val hasCriticalLeak: Boolean get() = leakCount > 0
    val isClean: Boolean get() = leakCount == 0 && mismatchCount == 0 && packagingWarnings.isEmpty()
}

/**
 * Pure-JVM product box preflight auditor that evaluates an in-world container prim's
 * [ObjectInspectInfo] and [TaskInventoryItem] contents against a creator [BoxPermissionPreset].
 */
object BoxPreflightAuditor {
    private const val DEFAULT_OBJECT_NAME = "Object"

    /**
     * Audit [inspectInfo] and [items] against [preset], flagging Copy+Transfer leaks (unless
     * [BoxPermissionPreset.FULL_PERM] is selected), preset mismatches, packaging readiness gaps,
     * and per-item fix eligibility gated by [ObjectPermissionsLogic.canModifyTaskItem] and
     * [ObjectPermissionsLogic.sanitizeNextOwnerMask].
     */
    fun audit(
        inspectInfo: ObjectInspectInfo?,
        items: List<TaskInventoryItem>,
        preset: BoxPermissionPreset,
        agentId: UUID? = null,
        activeGroupId: UUID? = null,
    ): BoxPreflightAuditReport {
        val itemResults = items.map { item ->
            val currentMct = item.nextOwnerMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS
            val nextMod = (currentMct and ObjectPermissionsLogic.PERM_MODIFY) != 0L
            val nextCopy = (currentMct and ObjectPermissionsLogic.PERM_COPY) != 0L
            val nextTrans = (currentMct and ObjectPermissionsLogic.PERM_TRANSFER) != 0L
            val hasLeak = nextCopy && nextTrans && !preset.allowsCopyTransfer
            val matchesPreset = currentMct == preset.targetNextOwnerMask
            val canModifyItem = ObjectPermissionsLogic.canModifyTaskItem(
                inspectInfo = inspectInfo,
                item = item,
                agentId = agentId,
                activeGroupId = activeGroupId,
            )
            val desiredNextOwnerMask =
                (item.nextOwnerMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS.inv()) or
                    preset.targetNextOwnerMask
            val sanitizedFixMask = ObjectPermissionsLogic.sanitizeNextOwnerMask(
                ownerMask = item.ownerMask,
                desiredNextOwnerMask = desiredNextOwnerMask,
            )
            val sanitizedMct = sanitizedFixMask and ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS
            val isFixable = !matchesPreset && canModifyItem && sanitizedMct != currentMct
            val severity = when {
                hasLeak -> BoxItemAuditSeverity.CRITICAL
                !matchesPreset -> BoxItemAuditSeverity.WARNING
                else -> BoxItemAuditSeverity.OK
            }
            BoxItemAuditResult(
                item = item,
                nextOwnerModify = nextMod,
                nextOwnerCopy = nextCopy,
                nextOwnerTransfer = nextTrans,
                hasCopyTransferLeak = hasLeak,
                matchesPreset = matchesPreset,
                canModifyItem = canModifyItem,
                sanitizedFixMask = sanitizedFixMask,
                isFixable = isFixable,
                severity = severity,
            )
        }

        val packagingWarnings = buildList {
            val trimmedName = inspectInfo?.name?.trim().orEmpty()
            if (trimmedName.isEmpty() || trimmedName.equals(DEFAULT_OBJECT_NAME, ignoreCase = true)) {
                add(BoxPackagingWarning.DEFAULT_OR_BLANK_NAME)
            }
            if (items.none { it.isScript }) {
                add(BoxPackagingWarning.MISSING_UNPACKER_SCRIPT)
            }
            if (items.none { it.isLandmark }) {
                add(BoxPackagingWarning.MISSING_LANDMARK)
            }
            if (items.none { it.isNotecard }) {
                add(BoxPackagingWarning.MISSING_NOTECARD)
            }
        }

        return BoxPreflightAuditReport(
            preset = preset,
            itemResults = itemResults,
            packagingWarnings = packagingWarnings,
        )
    }
}
