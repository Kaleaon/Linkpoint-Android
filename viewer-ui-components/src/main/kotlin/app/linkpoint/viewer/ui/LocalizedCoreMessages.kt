package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.model.CofSyncFailureKind
import app.linkpoint.core.model.CurrentOutfitItemAction
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.core.model.EditableInventoryItemIssue
import app.linkpoint.core.model.InventoryCreationKind
import app.linkpoint.core.model.InventoryMutationOp
import app.linkpoint.core.model.LibraryItemAction
import app.linkpoint.core.model.OutfitFolderAction
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TrashBlockedAction
import app.linkpoint.core.model.WorldObjectAction
import app.linkpoint.core.model.WornItemBlockedAction
import app.linkpoint.core.net.RecoveryErrorCode
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.Locale

fun LocalizedMessageSpec.toUiText(): UiText = when (this) {
    is LocalizedStringSpec -> UiText.StringResource(
        resId = resId,
        args = args.map { arg -> if (arg is LocalizedMessageSpec) arg.toUiText() else arg },
    )

    is LocalizedPluralSpec -> UiText.PluralResource(
        resId = resId,
        quantity = quantity,
        args = args.map { arg -> if (arg is LocalizedMessageSpec) arg.toUiText() else arg },
    )
}

private fun LoginFailureReason.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    is LoginFailureReason.MfaChallenge -> {
        val detail = gridDetail?.trim()?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_mfa_challenge_detail", "Multi-factor authentication required: %1\$s"), listOf(detail))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_mfa_challenge", "Enter the 6-digit code from your authenticator app."))
        }
    }

    LoginFailureReason.BadCredentials ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_bad_credentials", "Incorrect username or password"))

    LoginFailureReason.AlreadyLoggedIn ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_already_logged_in", "Account is still logging out from another session. Wait a moment and try again."))

    LoginFailureReason.TermsOfServiceRequired ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_tos_required", "You must accept the grid's Terms of Service before logging in"))

    is LoginFailureReason.TermsOfServiceNotAccepted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_tos_not_accepted", "Accept the Terms of Service for %1\$s before logging in"), listOf(gridLabel))

    LoginFailureReason.UpdateRequired ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_update_required", "This grid requires a newer viewer version"))

    is LoginFailureReason.CriticalMessage -> {
        val msg = gridMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (msg != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_critical_message_detail", "Grid notice: %1\$s"), listOf(msg))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_critical_message", "The grid posted a critical notice that requires attention before logging in."))
        }
    }

    LoginFailureReason.AccountDisabled ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_account_disabled", "Account is suspended or disabled"))

    is LoginFailureReason.MfaFailed -> {
        val detail = gridDetail?.trim()?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_mfa_failed_detail", "Verification code failed: %1\$s"), listOf(detail))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_mfa_failed", "Verification code was not accepted. Check your authenticator app and try again."))
        }
    }

    is LoginFailureReason.XmlRpcFault ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_xmlrpc_fault", "Login server XML-RPC fault: %1\$s"), listOf(detail))

    LoginFailureReason.TooManyRedirects ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_too_many_redirects", "Login server redirected too many times"))

    is LoginFailureReason.GridRefused -> {
        val msg = gridMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (msg != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_grid_refused_detail", "Grid refused login: %1\$s"), listOf(msg))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_failed_generic", "Login failed"))
        }
    }

    LoginFailureReason.MissingAvatarName ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_missing_avatar_name", "Enter your avatar name"))

    LoginFailureReason.InvalidAvatarNameCharacters ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_invalid_avatar_name", "Avatar name contains unsupported characters"))

    LoginFailureReason.InvalidStartLocation ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_invalid_start_location", "Enter a valid start region name or SLURL"))

    LoginFailureReason.MissingPassword ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_missing_password", "Enter your password"))

    LoginFailureReason.InvalidInput ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_invalid_input", "Please check your login details and try again"))

    LoginFailureReason.RedirectInvalidInitialUrl ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_redirect_invalid_initial_url", "The grid login URL is invalid"))

    LoginFailureReason.RedirectInvalidTarget ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_redirect_invalid_target", "Login server returned an invalid redirect address"))

    LoginFailureReason.RedirectHttpsDowngrade ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_redirect_https_downgrade", "Blocked insecure HTTPS-to-HTTP login redirect"))

    is LoginFailureReason.RedirectCrossDomain ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_redirect_cross_domain", "Blocked login redirect to an untrusted host (%1\$s)"), listOf(targetHost))

    is LoginFailureReason.RedirectDisallowedTarget ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_redirect_disallowed_target", "Blocked login redirect to a restricted network address (%1\$s)"), listOf(targetHost))

    is LoginFailureReason.ResponseTooLarge ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_login_response_too_large", "Login server response exceeded the %1\$s safety limit"),
            listOf(LocaleFormatters.formatByteSize(maxBytes, locale = locale)),
        )

    is LoginFailureReason.HttpStatus ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_http_status", "Login server returned HTTP %1\$d"), listOf(statusCode))

    is LoginFailureReason.Timeout ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_timeout", "Login timed out (limit: %1\$d s). Check your connection and try again."), listOf(timeoutSeconds))

    is LoginFailureReason.ConnectionError ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_connection_error", "Could not connect to login server: %1\$s"), listOf(detail))

    is LoginFailureReason.LocalGridFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_login_local_grid_failed", "Local grid server could not start: %1\$s"), listOf(detail))
}

fun LoginFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun LoginFailureReason.formatLocalized(): String = toSpec().resolveComposable()

private fun RecoveryErrorCode.toSpec(): LocalizedStringSpec = when (this) {
    is RecoveryErrorCode.RetriesExhausted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_recovery_retries_exhausted", "Operation failed after reaching the retry limit (%1\$d)"), listOf(maxRetries))

    is RecoveryErrorCode.Custom ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_recovery_custom_error", "Recovery error (%1\$s) after reaching the retry limit (%2\$d)"), listOf(code, maxRetries))
}

fun RecoveryErrorCode.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun RecoveryErrorCode.formatLocalized(): String = toSpec().resolveComposable()

private fun DisconnectReason.toBaseSpec(): LocalizedStringSpec = when (this) {
    DisconnectReason.SimulatorUnresponsive ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_simulator_unresponsive", "Lost connection to simulator (no response)"))

    DisconnectReason.EventQueueExpired ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_event_queue_expired", "Region event queue expired (HTTP 404/410)"))

    DisconnectReason.CapabilitiesExpired ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_capabilities_expired", "Region session expired — capabilities endpoint returned HTTP 404/410"))

    is DisconnectReason.CapabilitiesUnreachable -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_capabilities_unreachable_detail", "Region capabilities are unreachable (%1\$s)"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_capabilities_unreachable", "Region capabilities are unreachable"))
        }
    }

    DisconnectReason.EventQueueUnresponsive ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_event_queue_unresponsive", "Region event queue stopped responding"))

    is DisconnectReason.KickedByGrid -> {
        val clean = gridMessage.trim()
        if (clean.isEmpty() || clean.equals("You were disconnected by the simulator", ignoreCase = true)) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_kicked_generic", "You were disconnected by the simulator"))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_kicked_detail", "Disconnected by simulator: %1\$s"), listOf(clean))
        }
    }

    is DisconnectReason.Other -> {
        val clean = detail.trim()
        if (clean.isEmpty()) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_simulator_unresponsive", "Lost connection to simulator (no response)"))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_other_detail", "%1\$s"), listOf(clean))
        }
    }
}

fun DisconnectReason.formatLocalized(
    context: Context,
    regionName: String? = null,
): String {
    val base = toBaseSpec().resolve(context).trimEnd('.')
    val cleanRegion = regionName?.trim()?.takeIf { it.isNotBlank() }
    return if (cleanRegion != null && !base.contains(cleanRegion, ignoreCase = true)) {
        context.getString(ViewerResourceBridge.stringResByName("core_disconnect_in_region", "%1\$s in %2\$s."), base, cleanRegion)
    } else {
        context.getString(ViewerResourceBridge.stringResByName("core_disconnect_sentence", "%1\$s."), base)
    }
}

@Composable
fun DisconnectReason.formatLocalized(regionName: String? = null): String {
    val base = toBaseSpec().resolveComposable().trimEnd('.')
    val cleanRegion = regionName?.trim()?.takeIf { it.isNotBlank() }
    return if (cleanRegion != null && !base.contains(cleanRegion, ignoreCase = true)) {
        viewerStringResource("core_disconnect_in_region", "%1\$s in %2\$s.", base, cleanRegion)
    } else {
        viewerStringResource("core_disconnect_sentence", "%1\$s.", base)
    }
}

fun SessionNoticeReason.toSpec(locale: Locale = Locale.getDefault()): LocalizedMessageSpec = when (this) {
    SessionNoticeReason.NotConnected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_not_connected", "Not connected to a simulator."))

    SessionNoticeReason.RlvaEnvironmentRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_environment_restricted", "RLVa restriction active: environment settings cannot be changed"))

    SessionNoticeReason.RlvaPublicChatRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_public_chat_restricted", "RLVa restriction active: public chat is blocked"))

    SessionNoticeReason.RlvaImRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_im_restricted", "RLVa restriction active: instant messages are blocked"))

    SessionNoticeReason.RlvaGestureRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_gesture_restricted", "Playing gestures is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaTeleportLocationRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_teleport_location_restricted", "RLVa restriction active: teleporting to locations is blocked"))

    SessionNoticeReason.RlvaTeleportHomeRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_teleport_home_restricted", "RLVa restriction active: teleporting home is blocked"))

    SessionNoticeReason.RlvaTeleportLandmarkRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_teleport_landmark_restricted", "Teleporting to landmarks is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaTeleportSeatedRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_teleport_seated_restricted", "RLVa restriction active: cannot teleport while seated"))

    SessionNoticeReason.RlvaTeleportLureRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_teleport_lure_restricted", "RLVa restriction active: teleport lures are blocked"))

    SessionNoticeReason.RlvaTeleportRequestRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_teleport_request_restricted", "RLVa restriction active: teleport requests are blocked"))

    SessionNoticeReason.RlvaFlyingRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_flying_restricted", "RLVa restriction active: flying is disabled"))

    SessionNoticeReason.RlvaSittingRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_sitting_restricted", "Sitting is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaGroundSittingRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_ground_sitting_restricted", "Sitting on the ground is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaStandingUpRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_standing_up_restricted", "Standing up is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaAlwaysRunRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_always_run_restricted", "Always Run is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaOutfitRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_outfit_restricted", "Changing outfits is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaShapeRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_shape_restricted", "Editing your shape is blocked by RLVa restrictions."))

    is SessionNoticeReason.RlvaTouchDistanceExceeded -> LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_touch_distance_exceeded", "RLVa restriction active: object is beyond the %1\$s touch range"), listOf(LocaleFormatters.formatMeters(maxMeters, locale = locale)))

    SessionNoticeReason.RlvaTouchRestricted -> LocalizedStringSpec(ViewerResourceBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_TOUCH_RESTRICTED))

    SessionNoticeReason.RlvaEditRestricted -> LocalizedStringSpec(ViewerResourceBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED))

    SessionNoticeReason.RlvaInventoryRestricted -> LocalizedStringSpec(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE))

    is SessionNoticeReason.RlvaSitDistanceExceeded ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_notice_rlva_sit_distance_exceeded", "Too far to sit (RLVa limit: %1\$s)."),
            listOf(LocaleFormatters.formatMeters(maxMeters, locale = locale)),
        )

    is SessionNoticeReason.RlvaRemoveWearableRestricted ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_notice_rlva_remove_wearable_restricted", "Removing %1\$s is blocked by RLVa restrictions."),
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )

    is SessionNoticeReason.RlvaReorderWearableRestricted ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_notice_rlva_reorder_wearable_restricted", "Reordering %1\$s layers is blocked by RLVa restrictions."),
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )

    is SessionNoticeReason.RlvaAllClothingRestricted ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_rlva_all_clothing_restricted", "All %1\$d clothing item is locked by RLVa restrictions.", "All %1\$d clothing items are locked by RLVa restrictions."), lockedCount, listOf(lockedCount))

    is SessionNoticeReason.RlvaAllOutfitItemsRestricted ->
        LocalizedPluralSpec(
            ViewerResourceBridge.pluralResByName("core_notice_rlva_all_outfit_items_restricted", "All %2\$d item in %1\$s is locked by RLVa restrictions.", "All %2\$d items in %1\$s are locked by RLVa restrictions."),
            lockedCount,
            listOf(folderName, lockedCount),
        )

    is SessionNoticeReason.RlvaAllAttachmentsRestricted ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_rlva_all_attachments_restricted", "All %1\$d attachment is locked by RLVa restrictions.", "All %1\$d attachments are locked by RLVa restrictions."), lockedCount, listOf(lockedCount))

    SessionNoticeReason.RlvaAttachDefaultPointRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_attach_default_point_restricted", "Attaching to the default point is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaAttachObjectsRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_attach_objects_restricted", "Attaching objects is blocked by RLVa restrictions."))

    is SessionNoticeReason.RlvaAttachPointRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_attach_point_restricted", "Attaching to %1\$s is blocked by RLVa restrictions."), listOf(pointLabel))

    SessionNoticeReason.RlvaReplaceAttachmentsRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_replace_attachments_restricted", "Replacing attachments is blocked by RLVa restrictions."))

    is SessionNoticeReason.RlvaReplaceAttachmentOnPointRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_replace_point_restricted", "Replacing attachments on %1\$s is blocked by RLVa restrictions."), listOf(pointLabel))

    is SessionNoticeReason.RlvaReplaceLockedAttachmentOnPointRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_replace_locked_point_restricted", "Cannot replace locked attachment on %1\$s due to RLVa restrictions."), listOf(pointLabel))

    SessionNoticeReason.RlvaReplaceDefaultPointRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_replace_default_point_restricted", "Replacing the attachment at the default point is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaDetachRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_detach_restricted", "Detaching objects is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaDetachLockedAttachmentRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_detach_locked_restricted", "This attachment is locked by RLVa restrictions and cannot be detached."))

    is SessionNoticeReason.RlvaDetachPointRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_detach_point_restricted", "Detaching from %1\$s is blocked by RLVa restrictions."), listOf(pointLabel))

    is SessionNoticeReason.RlvaAttachSharedFolderRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_attach_shared_folder_restricted", "Attaching shared folder %1\$s is blocked by RLVa restrictions."), listOf(folderPath))

    is SessionNoticeReason.RlvaDetachSharedFolderRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_detach_shared_folder_restricted", "Detaching shared folder %1\$s is blocked by RLVa restrictions."), listOf(folderPath))

    SessionNoticeReason.RlvaRezRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_REZ_RESTRICTED))

    SessionNoticeReason.RlvaShareRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_SHARE_RESTRICTED))

    SessionNoticeReason.RlvaPayRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_pay_restricted", "Paying objects or residents is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaBuyRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_buy_restricted", "Buying objects is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaInteractRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_interact_restricted", "World interaction is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaViewNoteRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted", "Viewing or editing notecards is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaViewScriptRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_viewscript_restricted", "Viewing or editing scripts is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaSetGroupRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_setgroup_restricted", "Changing your active group or title is blocked by RLVa restrictions."))

    SessionNoticeReason.TemporaryAttachmentCannotBeDropped ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_temp_attachment_cannot_drop", "Temporary attachments cannot be dropped onto land."))

    is SessionNoticeReason.AttachmentLimitReached ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_attachment_limit_reached", "Attachment limit reached (%1\$d / %2\$d). Detach an item before adding another."), listOf(currentCount, maxCount))

    SessionNoticeReason.TeleportTimedOut ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_teleport_timed_out", "Teleport timed out"))

    is SessionNoticeReason.TeleportFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_teleport_failed_detail", "Teleport failed: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_teleport_failed", "Teleport failed"))
        }
    }

    SessionNoticeReason.CircuitRequestUnanswered ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_circuit_unanswered", "Simulator did not answer circuit request"))

    SessionNoticeReason.EventQueueGone ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_event_queue_gone", "Region event queue is no longer available"))

    is SessionNoticeReason.EventQueueError ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_event_queue_error", "Event queue error: %1\$s"), listOf(detail))

    SessionNoticeReason.CapabilitiesExpiredRestoring ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_capabilities_expired_restoring", "Session capabilities expired. Restoring connection…"))

    is SessionNoticeReason.CapabilitiesUnreachable -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_capabilities_unreachable_detail", "Region capabilities are unreachable (%1\$s)"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_disconnect_capabilities_unreachable", "Region capabilities are unreachable"))
        }
    }

    is SessionNoticeReason.RegionCrossingFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_region_crossing_failed_detail", "Region crossing failed: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_region_crossing_failed", "Region crossing failed"))
        }
    }

    is SessionNoticeReason.RegionRestartCancelled -> {
        val cleanRegion = regionName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanRegion != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_region_restart_cancelled_region", "Region restart for %1\$s was cancelled."), listOf(cleanRegion))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_region_restart_cancelled", "Region restart was cancelled."))
        }
    }

    SessionNoticeReason.StandUpBeforeFlying ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_stand_up_before_flying", "Stand up before flying"))

    SessionNoticeReason.StandUpBeforeMoving ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_stand_up_before_moving", "Stand up before moving"))

    SessionNoticeReason.UnableToSitOnObject ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_unable_to_sit", "Unable to sit on this object."))

    SessionNoticeReason.ResidentNotInRegion ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_resident_not_in_region", "That resident is not in this region"))

    SessionNoticeReason.ResidentNotNearbyToFollow ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_resident_not_nearby", "Resident is not nearby to follow"))

    SessionNoticeReason.ParcelDetailsUnavailableForTeleport ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_parcel_details_unavailable", "Parcel details are unavailable for teleport"))

    is SessionNoticeReason.DestinationCoordinatesUnavailable ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_destination_coords_unavailable", "Could not resolve coordinates for %1\$s"), listOf(destinationName))

    SessionNoticeReason.GroupEjectFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_group_eject_failed", "Could not eject member from group"))

    SessionNoticeReason.GroupJoinFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_group_join_failed", "Could not join group"))

    SessionNoticeReason.GroupLeaveFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_group_leave_failed", "Could not leave group"))

    is SessionNoticeReason.GroupBanRequestHttpFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_group_ban_http_failed", "Group ban request failed (HTTP %1\$d)."), listOf(statusCode))

    is SessionNoticeReason.GroupBanRequestFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_group_ban_failed_detail", "Could not update the group ban list: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_group_ban_failed", "Could not update the group ban list."))
        }
    }

    is SessionNoticeReason.GroupServerMessage ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_generic_detail", "%1\$s"), listOf(message))

    SessionNoticeReason.GroupLandContributionNegative ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_group_land_contribution_negative", "Land contribution cannot be negative."))

    is SessionNoticeReason.PaymentFailed -> {
        val clean = serverDetail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_payment_failed_detail", "Payment failed: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_payment_failed", "Payment failed."))
        }
    }

    is SessionNoticeReason.InsufficientLindenBalance ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_insufficient_balance", "Insufficient balance: L\$%1\$d required, L\$%2\$d available.", "Insufficient balance: L\$%1\$d required, L\$%2\$d available."), requiredAmount, listOf(requiredAmount, currentBalance))

    is SessionNoticeReason.CannotTargetAvatar -> LocalizedStringSpec(
        when (action) {
            WorldObjectAction.DELETE -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_avatar_delete", "Cannot delete an avatar.")
            WorldObjectAction.TAKE -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_avatar_take", "Cannot take an avatar.")
            WorldObjectAction.TAKE_COPY -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_avatar_take_copy", "Cannot take a copy of an avatar.")
            WorldObjectAction.RETURN -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_avatar_return", "Cannot return an avatar.")
            WorldObjectAction.TRASH -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_avatar_trash", "Cannot move an avatar to Trash.")
            WorldObjectAction.ATTACH -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_avatar_attach", "Cannot attach an avatar.")
        },
    )

    is SessionNoticeReason.CannotTargetWornAttachment -> LocalizedStringSpec(
        when (action) {
            WorldObjectAction.DELETE -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_attachment_delete", "Cannot delete a worn attachment. Detach it first.")
            WorldObjectAction.TAKE -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_attachment_take", "Cannot take a worn attachment. Detach it instead.")
            WorldObjectAction.TAKE_COPY -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_attachment_take_copy", "Cannot take a copy of a worn attachment.")
            WorldObjectAction.RETURN -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_attachment_return", "Cannot return a worn attachment.")
            WorldObjectAction.TRASH -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_attachment_trash", "Cannot move a worn attachment to Trash. Detach it first.")
            WorldObjectAction.ATTACH -> ViewerResourceBridge.stringResByName("core_notice_cannot_target_attachment_attach", "Cannot attach an object that is already worn as an attachment.")
        },
    )

    SessionNoticeReason.NoModifyPermissionForObject ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_no_modify_object", "You do not have permission to modify this object."))

    SessionNoticeReason.NoModifyPermissionForScript ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_no_modify_script", "You do not have permission to modify this script."))

    is SessionNoticeReason.LibraryFolderReadOnly -> {
        val clean = folderName?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_library_folder_read_only_named", "Library folder %1\$s is read-only."), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_library_folder_read_only", "Library folders are read-only."))
        }
    }

    is SessionNoticeReason.LibraryFolderCannotEmpty ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_library_folder_cannot_empty", "Cannot empty Library folder %1\$s."), listOf(folderName))

    is SessionNoticeReason.SystemFolderProtected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_system_folder_protected", "System folder %1\$s cannot be modified."), listOf(folderName))

    is SessionNoticeReason.SystemFolderCannotEmpty ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_system_folder_cannot_empty", "Cannot empty system folder %1\$s."), listOf(folderName))

    is SessionNoticeReason.UserFolderProtected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_user_folder_protected", "Protected folder %1\$s cannot be modified. Unprotect it first."), listOf(folderName))

    is SessionNoticeReason.FolderInsideProtectedAncestor ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_folder_inside_protected_ancestor", "Folder %1\$s is inside protected folder %2\$s and cannot be modified."), listOf(folderName, protectedAncestorName))

    is SessionNoticeReason.ItemInsideProtectedFolder ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_item_inside_protected_folder", "Item %1\$s is inside protected folder %2\$s and cannot be moved or deleted."), listOf(itemName, protectedFolderName))

    is SessionNoticeReason.AncestorContainsProtectedFolder ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_notice_ancestor_contains_protected_folder", "Folder %1\$s contains protected folder %2\$s and cannot be modified."),
            listOf(folderName, protectedChildName),
        )

    is SessionNoticeReason.WornItemCannotTrash -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_trash", "%1\$s is currently worn and cannot be moved to Trash. Take off or detach it first."), listOf(name))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_trash_generic", "Worn items cannot be moved to Trash. Take off or detach the worn item first."))
        }
    }

    is SessionNoticeReason.WornItemCannotDelete -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_delete", "%1\$s is currently worn and cannot be deleted. Take off or detach it first."), listOf(name))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_delete_generic", "Worn items cannot be deleted. Take off or detach the worn item first."))
        }
    }

    is SessionNoticeReason.WornItemCannotShare -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_share", "%1\$s is currently worn and cannot be shared without copy permission. Take off or detach it first."), listOf(name))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_share_generic", "Worn no-copy items cannot be shared. Take off or detach the worn item first."))
        }
    }

    is SessionNoticeReason.WornItemCannotAddToObject -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_add_object", "%1\$s is currently worn and cannot be added to an object without copy permission. Take off or detach it first."), listOf(name))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_add_object_generic", "Worn no-copy items cannot be added to an object. Take off or detach the worn item first."))
        }
    }

    is SessionNoticeReason.WornItemCannotRez -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_rez", "%1\$s is currently worn and cannot be rezzed without copy permission. Take off or detach it first."), listOf(name))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_worn_item_cannot_rez_generic", "Worn no-copy items cannot be rezzed. Take off or detach the worn item first."))
        }
    }

    is SessionNoticeReason.AncestorContainsWornItem -> {
        val resId = when (action) {
            WornItemBlockedAction.TRASH -> ViewerResourceBridge.stringResByName("core_notice_ancestor_contains_worn_item", "Folder %1\$s contains worn item %2\$s and cannot be moved to Trash. Take off or detach it first.")
            WornItemBlockedAction.DELETE -> ViewerResourceBridge.stringResByName("core_notice_ancestor_contains_worn_item_delete", "Folder %1\$s contains worn item %2\$s and cannot be deleted. Take off or detach it first.")
            WornItemBlockedAction.EMPTY -> ViewerResourceBridge.stringResByName("core_notice_ancestor_contains_worn_item_empty", "Folder %1\$s contains worn item %2\$s and cannot be emptied. Take off or detach it first.")
            WornItemBlockedAction.SHARE -> ViewerResourceBridge.stringResByName("core_notice_ancestor_contains_worn_item_share", "Folder %1\$s contains worn no-copy item %2\$s and cannot be shared. Take off or detach it first.")
            WornItemBlockedAction.ADD_TO_OBJECT -> ViewerResourceBridge.stringResByName("core_notice_ancestor_contains_worn_item_add_object", "Folder %1\$s contains worn no-copy item %2\$s and cannot be added to an object. Take off or detach it first.")
            WornItemBlockedAction.REZ -> ViewerResourceBridge.stringResByName("core_notice_ancestor_contains_worn_item_rez", "Folder %1\$s contains worn no-copy item %2\$s and cannot be rezzed. Take off or detach it first.")
        }
        LocalizedStringSpec(
            resId,
            listOf(folderName, wornItemName),
        )
    }

    is SessionNoticeReason.UserFolderCannotEmpty ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_user_folder_cannot_empty", "Protected folder %1\$s cannot be emptied. Unprotect it first."), listOf(folderName))

    SessionNoticeReason.CurrentOutfitFoldersProtected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cof_folders_protected", "Current Outfit folders are managed automatically and cannot be modified."))

    is SessionNoticeReason.CannotCreateInLibrary -> LocalizedStringSpec(
        when (kind) {
            InventoryCreationKind.FOLDER -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_library_folder", "Cannot create folders in Library.")
            InventoryCreationKind.NOTECARD -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_library_notecard", "Cannot create notecards in Library.")
            InventoryCreationKind.SCRIPT -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_library_script", "Cannot create scripts in Library.")
            InventoryCreationKind.WEARABLE -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_library_wearable", "Cannot create wearables in Library.")
            InventoryCreationKind.GESTURE -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_library_gesture", "Cannot create gestures in Library.")
            InventoryCreationKind.MATERIAL -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_library_material", "Cannot create materials in Library.")
            InventoryCreationKind.UPLOAD -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_library_upload", "Cannot upload items into Library.")
            InventoryCreationKind.LANDMARK -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_library_landmark", "Cannot save landmarks in Library.")
        },
    )

    SessionNoticeReason.CannotCreateInCurrentOutfit ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_cof", "Cannot create items inside Current Outfit."))

    is SessionNoticeReason.CannotCreateInTrash -> LocalizedStringSpec(
        when (kind) {
            InventoryCreationKind.SCRIPT -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_trash_script", "Cannot create scripts inside Trash.")
            InventoryCreationKind.WEARABLE -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_trash_wearable", "Cannot create wearables inside Trash.")
            else -> ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_trash_generic", "Cannot create items inside Trash.")
        },
    )

    is SessionNoticeReason.LibraryItemReadOnly -> LocalizedStringSpec(
        when (action) {
            LibraryItemAction.MODIFY -> ViewerResourceBridge.stringResByName("core_notice_library_item_modify", "Cannot modify items in Library.")
            LibraryItemAction.RENAME -> ViewerResourceBridge.stringResByName("core_notice_library_item_rename", "Cannot rename items in Library.")
            LibraryItemAction.SHARE -> ViewerResourceBridge.stringResByName("core_notice_library_item_share", "Cannot share items directly from Library.")
            LibraryItemAction.MOVE -> ViewerResourceBridge.stringResByName("core_notice_library_item_move", "Cannot move items out of Library.")
            LibraryItemAction.MOVE_TO_TRASH -> ViewerResourceBridge.stringResByName("core_notice_library_item_move_trash", "Cannot move Library items to Trash.")
            LibraryItemAction.DELETE -> ViewerResourceBridge.stringResByName("core_notice_library_item_delete", "Cannot delete items from Library.")
            LibraryItemAction.ADD_TO_OBJECT -> ViewerResourceBridge.stringResByName("core_notice_library_item_add_object", "Cannot add Library items directly to an object. Copy to your inventory first.")
            LibraryItemAction.CREATE_LINK -> ViewerResourceBridge.stringResByName("core_notice_library_item_create_link", "Cannot create links to Library items.")
        },
    )

    is SessionNoticeReason.CurrentOutfitItemProtected -> LocalizedStringSpec(
        when (action) {
            CurrentOutfitItemAction.RENAME -> ViewerResourceBridge.stringResByName("core_notice_cof_item_rename", "Cannot rename items in Current Outfit.")
            CurrentOutfitItemAction.MOVE -> ViewerResourceBridge.stringResByName("core_notice_cof_item_move", "Cannot move items out of Current Outfit.")
            CurrentOutfitItemAction.MOVE_TO_TRASH -> ViewerResourceBridge.stringResByName("core_notice_cof_item_move_trash", "Cannot move items from Current Outfit to Trash.")
            CurrentOutfitItemAction.COPY -> ViewerResourceBridge.stringResByName("core_notice_cof_item_copy", "Cannot copy items from Current Outfit.")
            CurrentOutfitItemAction.CREATE_LINK -> ViewerResourceBridge.stringResByName("core_notice_cof_item_create_link", "Cannot create links from items in Current Outfit.")
            CurrentOutfitItemAction.DELETE -> ViewerResourceBridge.stringResByName("core_notice_cof_item_delete", "Cannot delete items directly from Current Outfit.")
            CurrentOutfitItemAction.ADD_TO_OBJECT -> ViewerResourceBridge.stringResByName("core_notice_cof_item_add_object", "Cannot add items directly from Current Outfit to an object.")
        },
    )

    is SessionNoticeReason.EditableInventoryItemError -> LocalizedStringSpec(
        when (issue) {
            EditableInventoryItemIssue.LINK_TARGET_NOT_LOADED -> ViewerResourceBridge.stringResByName("core_notice_editable_link_not_loaded", "The original item for this link has not loaded yet.")
            EditableInventoryItemIssue.LIBRARY_READ_ONLY -> ViewerResourceBridge.stringResByName("core_notice_editable_library_read_only", "Library items are read-only and cannot be edited.")
            EditableInventoryItemIssue.IN_TRASH -> ViewerResourceBridge.stringResByName("core_notice_editable_in_trash", "Cannot edit an item while it is in Trash.")
            EditableInventoryItemIssue.NO_MODIFY -> ViewerResourceBridge.stringResByName("core_notice_editable_no_modify", "You do not have permission to modify this item.")
        },
    )

    SessionNoticeReason.DestinationFolderNotFound ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_destination_folder_not_found", "Destination folder was not found."))

    SessionNoticeReason.CannotPlaceInLibrary ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_place_in_library", "Cannot move or copy items into Library."))

    SessionNoticeReason.CannotPlaceInCurrentOutfit ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_place_in_cof", "Cannot move or copy items into Current Outfit."))

    SessionNoticeReason.UseMoveToTrashForTrash ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_use_move_to_trash", "Use Move to Trash to place items in Trash."))

    is SessionNoticeReason.CannotMoveFolderIntoSelf -> {
        val clean = folderName?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_move_folder_into_self_named", "Cannot move %1\$s into itself or one of its subfolders."), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_move_folder_into_self", "Cannot move a folder into itself or one of its subfolders."))
        }
    }

    is SessionNoticeReason.ItemInTrashBeforeAction -> LocalizedStringSpec(
        when (action) {
            TrashBlockedAction.COPY -> ViewerResourceBridge.stringResByName("core_notice_item_in_trash_copy", "Cannot copy %1\$s while it is in Trash.")
            TrashBlockedAction.CREATE_LINK -> ViewerResourceBridge.stringResByName("core_notice_item_in_trash_link", "Cannot create a link to %1\$s while it is in Trash.")
            TrashBlockedAction.WEAR -> ViewerResourceBridge.stringResByName("core_notice_item_in_trash_wear", "Cannot wear %1\$s while it is in Trash.")
            TrashBlockedAction.ATTACH -> ViewerResourceBridge.stringResByName("core_notice_item_in_trash_attach", "Cannot attach %1\$s while it is in Trash.")
            TrashBlockedAction.REZ -> ViewerResourceBridge.stringResByName("core_notice_item_in_trash_rez", "Cannot rez %1\$s while it is in Trash.")
            TrashBlockedAction.ACTIVATE_GESTURE -> ViewerResourceBridge.stringResByName("core_notice_item_in_trash_activate_gesture", "Cannot activate gesture %1\$s while it is in Trash.")
            TrashBlockedAction.PLAY_GESTURE -> ViewerResourceBridge.stringResByName("core_notice_item_in_trash_play_gesture", "Cannot play gesture %1\$s while it is in Trash.")
        },
        listOf(itemName),
    )

    is SessionNoticeReason.CannotCopyInventoryLink ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_copy_link", "Cannot copy link %1\$s. Copy the original item instead."), listOf(itemName))

    is SessionNoticeReason.NoCopyPermission ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_no_copy_permission", "Cannot copy %1\$s because it is no-copy."), listOf(itemName))

    is SessionNoticeReason.NoTransferPermissionForObjectDrop ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_no_transfer_object_drop", "Cannot add %1\$s to an object you do not own because it is no-transfer."), listOf(itemName))

    is SessionNoticeReason.InventoryMutationFailed -> LocalizedStringSpec(
        when (operation) {
            InventoryMutationOp.PIN_FAVORITE -> ViewerResourceBridge.stringResByName("core_notice_inv_pin_favorite_failed", "Could not pin favorite landmark.")
            InventoryMutationOp.UNPIN_FAVORITE -> ViewerResourceBridge.stringResByName("core_notice_inv_unpin_favorite_failed", "Could not unpin favorite landmark.")
            InventoryMutationOp.CREATE_FOLDER -> ViewerResourceBridge.stringResByName("core_notice_inv_create_folder_failed", "Could not create inventory folder.")
            InventoryMutationOp.RENAME_FOLDER -> ViewerResourceBridge.stringResByName("core_notice_inv_rename_folder_failed", "Could not rename inventory folder.")
            InventoryMutationOp.MOVE_FOLDER -> ViewerResourceBridge.stringResByName("core_notice_inv_move_folder_failed", "Could not move inventory folder.")
            InventoryMutationOp.DELETE_FOLDER -> ViewerResourceBridge.stringResByName("core_notice_inv_delete_folder_failed", "Could not delete inventory folder.")
            InventoryMutationOp.RENAME_ITEM -> ViewerResourceBridge.stringResByName("core_notice_inv_rename_item_failed", "Could not rename inventory item.")
            InventoryMutationOp.MOVE_ITEM -> ViewerResourceBridge.stringResByName("core_notice_inv_move_item_failed", "Could not move inventory item.")
            InventoryMutationOp.COPY_ITEM -> ViewerResourceBridge.stringResByName("core_notice_inv_copy_item_failed", "Could not copy inventory item.")
            InventoryMutationOp.DELETE_ITEM -> ViewerResourceBridge.stringResByName("core_notice_inv_delete_item_failed", "Could not delete inventory item.")
            InventoryMutationOp.EMPTY_FOLDER -> ViewerResourceBridge.stringResByName("core_notice_inv_empty_folder_failed", "Could not empty folder.")
            InventoryMutationOp.REMOVE_OUTFIT_ITEM -> ViewerResourceBridge.stringResByName("core_notice_inv_remove_outfit_item_failed", "Could not remove item from outfit.")
            InventoryMutationOp.UPDATE_ITEM_PERMISSIONS -> ViewerResourceBridge.stringResByName("core_notice_inv_update_item_permissions_failed", "Could not apply default sharing permissions to the new inventory item.")
        },
    )

    SessionNoticeReason.PersonalInventoryNotReady ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_personal_inventory_not_ready", "Personal inventory is not ready yet."))

    SessionNoticeReason.InventoryRootUnavailable ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_inventory_root_unavailable", "Inventory root folder is not available yet."))

    is SessionNoticeReason.CopyToMyInventoryFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_copy_to_my_inventory_failed", "Could not copy %1\$s to your inventory."), listOf(itemName))

    is SessionNoticeReason.CopySkippedItems ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_copy_skipped_items", "Skipped %1\$d item in %2\$s because it could not be copied.", "Skipped %1\$d items in %2\$s because they could not be copied."), count, listOf(count, sourceName))

    is SessionNoticeReason.CreatePersonalFolderFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_create_personal_folder_failed", "Could not create folder %1\$s in your inventory."), listOf(folderName))

    is SessionNoticeReason.ItemCannotBeRezzed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_item_cannot_be_rezzed", "%1\$s cannot be rezzed in-world."), listOf(itemName))

    is SessionNoticeReason.RezLinkOpenOriginalFolderFirst ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rez_link_open_original", "Open the original folder for %1\$s before rezzing it."), listOf(itemName))

    is SessionNoticeReason.ItemAlreadyBeingRezzed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_item_already_rezzing", "%1\$s is already being rezzed."), listOf(itemName))

    is SessionNoticeReason.RestoreToWorldNoCopyBlocked ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("world_inventory_restore_no_copy_blocked", "Restoring no-copy item \"%1\$s\" to its last position is blocked on Second Life to prevent permanent item loss. Use Rez in World instead."), listOf(itemName))

    SessionNoticeReason.OutfitOperationInProgress ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_outfit_op_in_progress", "Another outfit change is already in progress."))

    is SessionNoticeReason.BrokenOutfitLinksSkipped ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_broken_outfit_links_skipped", "Skipped %1\$d broken link in outfit.", "Skipped %1\$d broken links in outfit."), count, listOf(count))

    is SessionNoticeReason.LibraryOutfitItemsSkipped ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_library_outfit_items_skipped", "Skipped %1\$d Library item that cannot be linked in an outfit.", "Skipped %1\$d Library items that cannot be linked in an outfit."), count, listOf(count))

    is SessionNoticeReason.LinkedItemLoadFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_linked_item_load_failed", "Could not load linked item %1\$s."), listOf(itemName))

    SessionNoticeReason.WearablesSyncingFromServer ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_wearables_syncing", "Wearables are still syncing from the server. Try again in a moment."))

    is SessionNoticeReason.MaxWornWearablesExceeded ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_max_worn_wearables", "Maximum worn wearables limit (%1\$d) reached."), listOf(maxWearables))

    is SessionNoticeReason.CannotRemoveRequiredBodyPart -> {
        val type = wearableType
        if (type != null) {
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName("core_notice_cannot_remove_required_body_part_named", "Cannot remove required body part: %1\$s."),
                listOf(LocalizedStringSpec(type.labelRes())),
            )
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_remove_required_body_part", "Cannot remove a required body part."))
        }
    }

    is SessionNoticeReason.CurrentOutfitFolderActionDisallowed -> LocalizedStringSpec(
        when (action) {
            OutfitFolderAction.WEAR -> ViewerResourceBridge.stringResByName("core_notice_cof_folder_cannot_wear", "Cannot wear the Current Outfit folder directly.")
            OutfitFolderAction.REMOVE -> ViewerResourceBridge.stringResByName("core_notice_cof_folder_cannot_remove", "Cannot remove the Current Outfit folder.")
            OutfitFolderAction.UPDATE -> ViewerResourceBridge.stringResByName("core_notice_cof_folder_cannot_update", "Cannot update the Current Outfit folder directly.")
        },
    )

    is SessionNoticeReason.FolderInTrashBeforeOutfitAction -> LocalizedStringSpec(
        when (action) {
            OutfitFolderAction.WEAR -> ViewerResourceBridge.stringResByName("core_notice_trash_folder_cannot_wear", "Cannot wear an outfit while it is in Trash.")
            OutfitFolderAction.REMOVE -> ViewerResourceBridge.stringResByName("core_notice_trash_folder_cannot_remove", "Cannot remove outfits while they are in Trash.")
            OutfitFolderAction.UPDATE -> ViewerResourceBridge.stringResByName("core_notice_trash_folder_cannot_update", "Cannot update an outfit while it is in Trash.")
        },
    )

    is SessionNoticeReason.OutfitFolderLoadFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_outfit_folder_load_failed", "Could not load outfit folder."))

    SessionNoticeReason.CofLoadFailedBeforeSave ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cof_load_before_save_failed", "Could not load Current Outfit before saving."))

    SessionNoticeReason.CofLoadFailedBeforeUpdate ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cof_load_before_update_failed", "Could not load Current Outfit before updating."))

    is SessionNoticeReason.CreateOutfitFolderFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_create_outfit_folder_failed", "Could not create outfit folder %1\$s."), listOf(outfitName))

    is SessionNoticeReason.SaveOutfitAllLinksFailed ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_save_outfit_all_links_failed", "Could not save outfit %1\$s: all %2\$d link failed.", "Could not save outfit %1\$s: all %2\$d links failed."), linkCount, listOf(outfitName, linkCount))

    is SessionNoticeReason.SaveOutfitPartiallySaved ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_save_outfit_partial", "Saved %1\$s partially (%2\$d saved, %3\$d failed).", "Saved %1\$s partially (%2\$d saved, %3\$d failed)."), savedCount, listOf(outfitName, savedCount, failedCount))

    is SessionNoticeReason.UpdateOutfitPartiallyUpdated ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_update_outfit_partial", "Outfit updated partially (%1\$d saved, %2\$d failed).", "Outfit updated partially (%1\$d saved, %2\$d failed)."), savedCount, listOf(savedCount, failedCount))

    is SessionNoticeReason.UpdateOutfitLinksFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_update_outfit_links_failed", "Could not update outfit links."))

    is SessionNoticeReason.UpdateOutfitLayerOrderFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_update_outfit_layer_order_failed", "Could not save outfit layer order."))

    is SessionNoticeReason.RemoveStaleOutfitLinksFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_remove_stale_outfit_links_failed", "Could not remove old outfit links."))

    SessionNoticeReason.SomeStaleOutfitLinksNotRemoved ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_some_stale_outfit_links_failed", "Some old outfit links could not be removed."))

    is SessionNoticeReason.OutfitUpdatedRefreshFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_outfit_updated_refresh_failed", "Outfit %1\$s was updated, but its folder could not be refreshed."), listOf(folderName))

    is SessionNoticeReason.SaveShapeFailed -> LocalizedStringSpec(
        if (isNewShape) ViewerResourceBridge.stringResByName("core_notice_save_new_shape_failed", "Could not save new shape.") else ViewerResourceBridge.stringResByName("core_notice_save_shape_failed", "Could not save shape."),
    )

    is SessionNoticeReason.CofSyncFailed -> LocalizedStringSpec(
        when (kind) {
            CofSyncFailureKind.SAVE_LINK -> ViewerResourceBridge.stringResByName("core_notice_cof_sync_save_link_failed", "Could not save outfit link to Current Outfit.")
            CofSyncFailureKind.REFRESH_AFTER_CREATE -> ViewerResourceBridge.stringResByName("core_notice_cof_sync_refresh_failed", "Could not refresh Current Outfit after updating.")
            CofSyncFailureKind.SAVE_LAYER_ORDER -> ViewerResourceBridge.stringResByName("core_notice_cof_sync_layer_order_failed", "Could not save wearable layer order to Current Outfit.")
            CofSyncFailureKind.LOAD_BEFORE_UPDATE -> ViewerResourceBridge.stringResByName("core_notice_cof_sync_load_failed", "Could not load Current Outfit before syncing.")
            CofSyncFailureKind.DELETE_LINK -> ViewerResourceBridge.stringResByName("core_notice_cof_sync_delete_link_failed", "Could not remove outfit link from Current Outfit.")
        },
    )

    SessionNoticeReason.GesturesDisabled ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_gestures_disabled", "Gestures are currently disabled. Enable them in Gestures to play."))

    is SessionNoticeReason.Generic ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_generic_detail", "%1\$s"), listOf(detail))
}

fun SessionNoticeReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun SessionNoticeReason.formatLocalized(): String = toSpec().resolveComposable()
