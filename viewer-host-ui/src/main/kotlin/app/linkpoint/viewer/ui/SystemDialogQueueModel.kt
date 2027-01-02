package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.RegionRestartAlertParser
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.data.IgnoredAlertRecord

/**
 * Pure detector identifying region restart / simulator shutdown estate alerts from
 * [NotificationKind.SIMULATOR_ALERT] records so evacuation actions (`TELEPORT HOME`, `STAY`,
 * `DISMISS`) can be surfaced immediately.
 */
object RegionRestartAlertDetector {
    fun isRegionRestartAlert(record: NotificationRecord): Boolean {
        if (record.kind != NotificationKind.SIMULATOR_ALERT) return false
        return isRegionRestartMessage(record.title, record.body)
    }

    fun isRegionRestartMessage(title: String, body: String): Boolean = RegionRestartAlertParser.isRestartMessage(title, body)
}

/**
 * Unified representation of all six Second Life system moments managed by [SystemDialogSheetHost],
 * ordered by deterministic [priority] (lower value = higher urgency).
 */
sealed class SystemDialogMoment(val priority: Int) {
    /** Priority 0: High-risk `PERMISSION_DEBIT` / elevated script permission (bypasses DND). */
    data class CautionScriptPermission(val prompt: ScriptPermissionPrompt) : SystemDialogMoment(0)

    /** Priority 1: Region restart / estate evacuation alert (bypasses DND). */
    data class RegionRestartAlert(val record: NotificationRecord) : SystemDialogMoment(1)

    /** Priority 2: Incoming teleport lure or teleport request. */
    data class TeleportOffer(val offer: PendingOffer) : SystemDialogMoment(2)

    /** Priority 3: Confirmed L$ payment prompt (`PayPriceReply` + two-step `MoneyTransferRequest`). */
    data class PaymentPrompt(val target: PaymentTarget) : SystemDialogMoment(3)

    /** Priority 4: Inventory offer, friendship offer, or group invitation. */
    data class InventoryOrSocialOffer(val offer: PendingOffer) : SystemDialogMoment(4)

    /** Priority 5: Standard script runtime permission (`llRequestPermissions`). */
    data class ScriptPermission(val prompt: ScriptPermissionPrompt) : SystemDialogMoment(5)

    /** Priority 5: Second Life Experience permission request (UDP `ScriptQuestion` with `ExperienceID`). */
    data class ExperiencePermission(val prompt: ExperiencePermissionPrompt) : SystemDialogMoment(5)

    /** Priority 6: General simulator / estate alert (`NotificationKind.SIMULATOR_ALERT`). */
    data class SimulatorAlert(val record: NotificationRecord) : SystemDialogMoment(6)

    /** Priority 7: Scripted object dialog (`llDialog` / `llTextBox`). */
    data class ScriptDialogPrompt(val dialog: ScriptDialog) : SystemDialogMoment(7)
}

/**
 * Pure deterministic queue builder for [SystemDialogSheetHost].
 * Prioritizes:
 * 1. Caution script permissions (`requiresCaution`) — always surfaced even under DND/zen.
 * 2. Region restart alerts (`NotificationKind.SIMULATOR_ALERT` matching restart detector) — always surfaced.
 * 3. Teleport lures & teleport requests.
 * 4. L$ payment prompts.
 * 5. Inventory & social offers.
 * 6. Standard script permissions.
 * 7. General simulator alerts.
 * 8. `llDialog` / `llTextBox` prompts.
 */
object SystemDialogQueueBuilder {
    fun buildQueue(
        scriptPermissions: List<ScriptPermissionPrompt>,
        notifications: List<NotificationRecord>,
        offers: List<PendingOffer>,
        paymentTarget: PaymentTarget?,
        dialogs: List<ScriptDialog>,
        doNotDisturb: Boolean,
        isZen: Boolean = false,
        experiencePermissions: List<ExperiencePermissionPrompt> = emptyList(),
        suppressedAlertKeys: Set<String> = emptySet(),
    ): List<SystemDialogMoment> {
        val moments = mutableListOf<SystemDialogMoment>()

        // 0. Caution script permissions always bypass DND and Zen mode for account safety.
        scriptPermissions.filter { it.requiresCaution }.forEach {
            moments += SystemDialogMoment.CautionScriptPermission(it)
        }

        // 1. Region restart alerts always bypass DND so residents can evacuate before shutdown.
        val unreadAlerts = notifications.filter {
            it.kind == NotificationKind.SIMULATOR_ALERT && it.status == NotificationStatus.UNREAD
        }
        val (restartAlerts, generalAlerts) = unreadAlerts.partition {
            RegionRestartAlertDetector.isRegionRestartAlert(it)
        }
        restartAlerts.forEach { moments += SystemDialogMoment.RegionRestartAlert(it) }

        // 3. User-initiated payment target always surfaces regardless of DND.
        if (paymentTarget != null) {
            moments += SystemDialogMoment.PaymentPrompt(paymentTarget)
        }

        if (!doNotDisturb && !isZen) {
            // 2. Teleport lures & teleport requests
            val (teleportOffers, otherOffers) = offers.partition {
                it is PendingOffer.Lure || it is PendingOffer.TeleportRequest
            }
            teleportOffers.forEach { moments += SystemDialogMoment.TeleportOffer(it) }

            // 4. Inventory offers, group invitations, friend requests
            otherOffers.forEach { moments += SystemDialogMoment.InventoryOrSocialOffer(it) }

            // 5. Standard (non-caution) script permissions & Experience permission prompts
            scriptPermissions.filterNot { it.requiresCaution }.forEach {
                moments += SystemDialogMoment.ScriptPermission(it)
            }
            experiencePermissions.forEach {
                moments += SystemDialogMoment.ExperiencePermission(it)
            }

            // 6. General simulator alerts (filtered against suppressed alert keys; restarts & caution alerts are never suppressed)
            generalAlerts
                .filterNot { alert ->
                    suppressedAlertKeys.isNotEmpty() &&
                        IgnoredAlertRecord.canSuppress(alert) &&
                        IgnoredAlertRecord.alertKeyFor(alert) in suppressedAlertKeys
                }
                .forEach { moments += SystemDialogMoment.SimulatorAlert(it) }

            // 7. Script dialogs (llDialog / llTextBox)
            dialogs.forEach { moments += SystemDialogMoment.ScriptDialogPrompt(it) }
        } else {
            // Worn HUD dialogs bypass DND and Zen mode so residents can still operate AO/outfit/pose HUDs.
            dialogs.filter { it.isFromWornHud }.forEach {
                moments += SystemDialogMoment.ScriptDialogPrompt(it)
            }
        }

        return moments.sortedBy { it.priority }
    }
}
