package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.GuestHandoffBlockedAction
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
import java.util.Locale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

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
            LocalizedStringSpec(UiComponentsR.string.core_login_mfa_challenge_detail, listOf(detail))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_login_mfa_challenge)
        }
    }

    LoginFailureReason.BadCredentials ->
        LocalizedStringSpec(UiComponentsR.string.core_login_bad_credentials)

    LoginFailureReason.AlreadyLoggedIn ->
        LocalizedStringSpec(UiComponentsR.string.core_login_already_logged_in)

    LoginFailureReason.TermsOfServiceRequired ->
        LocalizedStringSpec(UiComponentsR.string.core_login_tos_required)

    is LoginFailureReason.TermsOfServiceNotAccepted ->
        LocalizedStringSpec(UiComponentsR.string.core_login_tos_not_accepted, listOf(gridLabel))

    LoginFailureReason.UpdateRequired ->
        LocalizedStringSpec(UiComponentsR.string.core_login_update_required)

    is LoginFailureReason.CriticalMessage -> {
        val msg = gridMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (msg != null) {
            LocalizedStringSpec(UiComponentsR.string.core_login_critical_message_detail, listOf(msg))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_login_critical_message)
        }
    }

    LoginFailureReason.AccountDisabled ->
        LocalizedStringSpec(UiComponentsR.string.core_login_account_disabled)

    is LoginFailureReason.MfaFailed -> {
        val detail = gridDetail?.trim()?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(UiComponentsR.string.core_login_mfa_failed_detail, listOf(detail))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_login_mfa_failed)
        }
    }

    is LoginFailureReason.XmlRpcFault ->
        LocalizedStringSpec(UiComponentsR.string.core_login_xmlrpc_fault, listOf(detail))

    LoginFailureReason.TooManyRedirects ->
        LocalizedStringSpec(UiComponentsR.string.core_login_too_many_redirects)

    is LoginFailureReason.GridRefused -> {
        val msg = gridMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (msg != null) {
            LocalizedStringSpec(UiComponentsR.string.core_login_grid_refused_detail, listOf(msg))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_login_failed_generic)
        }
    }

    LoginFailureReason.MissingAvatarName ->
        LocalizedStringSpec(UiComponentsR.string.core_login_missing_avatar_name)

    LoginFailureReason.InvalidAvatarNameCharacters ->
        LocalizedStringSpec(UiComponentsR.string.core_login_invalid_avatar_name)

    LoginFailureReason.InvalidStartLocation ->
        LocalizedStringSpec(UiComponentsR.string.core_login_invalid_start_location)

    LoginFailureReason.MissingPassword ->
        LocalizedStringSpec(UiComponentsR.string.core_login_missing_password)

    LoginFailureReason.InvalidInput ->
        LocalizedStringSpec(UiComponentsR.string.core_login_invalid_input)

    LoginFailureReason.RedirectInvalidInitialUrl ->
        LocalizedStringSpec(UiComponentsR.string.core_login_redirect_invalid_initial_url)

    LoginFailureReason.RedirectInvalidTarget ->
        LocalizedStringSpec(UiComponentsR.string.core_login_redirect_invalid_target)

    LoginFailureReason.RedirectHttpsDowngrade ->
        LocalizedStringSpec(UiComponentsR.string.core_login_redirect_https_downgrade)

    is LoginFailureReason.RedirectCrossDomain ->
        LocalizedStringSpec(UiComponentsR.string.core_login_redirect_cross_domain, listOf(targetHost))

    is LoginFailureReason.RedirectDisallowedTarget ->
        LocalizedStringSpec(UiComponentsR.string.core_login_redirect_disallowed_target, listOf(targetHost))

    is LoginFailureReason.ResponseTooLarge ->
        LocalizedStringSpec(
            UiComponentsR.string.core_login_response_too_large,
            listOf(LocaleFormatters.formatByteSize(maxBytes, locale = locale)),
        )

    is LoginFailureReason.HttpStatus ->
        LocalizedStringSpec(UiComponentsR.string.core_login_http_status, listOf(statusCode))

    is LoginFailureReason.Timeout ->
        LocalizedStringSpec(UiComponentsR.string.core_login_timeout, listOf(timeoutSeconds))

    is LoginFailureReason.ConnectionError ->
        LocalizedStringSpec(UiComponentsR.string.core_login_connection_error, listOf(detail))

    is LoginFailureReason.LocalGridFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_login_local_grid_failed, listOf(detail))
}

fun LoginFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun LoginFailureReason.formatLocalized(): String = toSpec().resolveComposable()

private fun RecoveryErrorCode.toSpec(): LocalizedStringSpec = when (this) {
    is RecoveryErrorCode.RetriesExhausted ->
        LocalizedStringSpec(UiComponentsR.string.core_recovery_retries_exhausted, listOf(maxRetries))

    is RecoveryErrorCode.Custom ->
        LocalizedStringSpec(UiComponentsR.string.core_recovery_custom_error, listOf(code, maxRetries))
}

fun RecoveryErrorCode.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun RecoveryErrorCode.formatLocalized(): String = toSpec().resolveComposable()

private fun DisconnectReason.toBaseSpec(): LocalizedStringSpec = when (this) {
    DisconnectReason.SimulatorUnresponsive ->
        LocalizedStringSpec(UiComponentsR.string.core_disconnect_simulator_unresponsive)

    DisconnectReason.EventQueueExpired ->
        LocalizedStringSpec(UiComponentsR.string.core_disconnect_event_queue_expired)

    DisconnectReason.CapabilitiesExpired ->
        LocalizedStringSpec(UiComponentsR.string.core_disconnect_capabilities_expired)

    is DisconnectReason.CapabilitiesUnreachable -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_disconnect_capabilities_unreachable_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_disconnect_capabilities_unreachable)
        }
    }

    DisconnectReason.EventQueueUnresponsive ->
        LocalizedStringSpec(UiComponentsR.string.core_disconnect_event_queue_unresponsive)

    is DisconnectReason.KickedByGrid -> {
        val clean = gridMessage.trim()
        if (clean.isEmpty() || clean.equals("You were disconnected by the simulator", ignoreCase = true)) {
            LocalizedStringSpec(UiComponentsR.string.core_disconnect_kicked_generic)
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_disconnect_kicked_detail, listOf(clean))
        }
    }

    is DisconnectReason.Other -> {
        val clean = detail.trim()
        if (clean.isEmpty()) {
            LocalizedStringSpec(UiComponentsR.string.core_disconnect_simulator_unresponsive)
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_disconnect_other_detail, listOf(clean))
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
        context.getString(UiComponentsR.string.core_disconnect_in_region, base, cleanRegion)
    } else {
        context.getString(UiComponentsR.string.core_disconnect_sentence, base)
    }
}

@Composable
fun DisconnectReason.formatLocalized(regionName: String? = null): String {
    val base = toBaseSpec().resolveComposable().trimEnd('.')
    val cleanRegion = regionName?.trim()?.takeIf { it.isNotBlank() }
    return if (cleanRegion != null && !base.contains(cleanRegion, ignoreCase = true)) {
        stringResource(UiComponentsR.string.core_disconnect_in_region, base, cleanRegion)
    } else {
        stringResource(UiComponentsR.string.core_disconnect_sentence, base)
    }
}

fun SessionNoticeReason.toSpec(locale: Locale = Locale.getDefault()): LocalizedMessageSpec = when (this) {
    SessionNoticeReason.NotConnected ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_not_connected)

    SessionNoticeReason.RlvaEnvironmentRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_environment_restricted)

    SessionNoticeReason.RlvaPublicChatRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_public_chat_restricted)

    SessionNoticeReason.RlvaImRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_im_restricted", "RLVa restriction active: instant messages are blocked"))

    SessionNoticeReason.RlvaGestureRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_gesture_restricted)

    SessionNoticeReason.RlvaTeleportLocationRestricted,
    SessionNoticeReason.RlvaTeleportHomeRestricted,
    SessionNoticeReason.RlvaTeleportLandmarkRestricted,
    SessionNoticeReason.RlvaTeleportSeatedRestricted,
    SessionNoticeReason.RlvaTeleportLureRestricted,
    SessionNoticeReason.RlvaTeleportRequestRestricted,
    SessionNoticeReason.RlvaLocationRestricted,
    -> toRlvaTeleportOrLocationSpec()

    SessionNoticeReason.RlvaFlyingRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_flying_restricted)

    SessionNoticeReason.RlvaSittingRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_sitting_restricted)

    SessionNoticeReason.RlvaGroundSittingRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_ground_sitting_restricted)

    SessionNoticeReason.RlvaStandingUpRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_standing_up_restricted)

    SessionNoticeReason.RlvaAlwaysRunRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_always_run_restricted)

    SessionNoticeReason.RlvaOutfitRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_outfit_restricted)

    SessionNoticeReason.RlvaShapeRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_shape_restricted)

    is SessionNoticeReason.RlvaTouchDistanceExceeded -> LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_touch_distance_exceeded, listOf(LocaleFormatters.formatMeters(maxMeters, locale = locale)))

    SessionNoticeReason.RlvaTouchRestricted -> LocalizedStringSpec(ViewerResourceBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_TOUCH_RESTRICTED))

    SessionNoticeReason.RlvaEditRestricted -> LocalizedStringSpec(ViewerResourceBridge.stringRes(ViewerHostStringKey.CORE_NOTICE_RLVA_EDIT_RESTRICTED))

    SessionNoticeReason.RlvaInventoryRestricted -> LocalizedStringSpec(ViewerResourceBridge.stringRes(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE))

    is SessionNoticeReason.RlvaSitDistanceExceeded ->
        LocalizedStringSpec(
            UiComponentsR.string.core_notice_rlva_sit_distance_exceeded,
            listOf(LocaleFormatters.formatMeters(maxMeters, locale = locale)),
        )

    is SessionNoticeReason.RlvaRemoveWearableRestricted ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("core_notice_rlva_remove_wearable_restricted", "Removing %1\$s is blocked by RLVa restrictions."),
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )

    is SessionNoticeReason.RlvaReorderWearableRestricted ->
        LocalizedStringSpec(
            UiComponentsR.string.core_notice_rlva_reorder_wearable_restricted,
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )

    is SessionNoticeReason.RlvaAllClothingRestricted ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_notice_rlva_all_clothing_restricted, lockedCount, listOf(lockedCount))

    is SessionNoticeReason.RlvaAllOutfitItemsRestricted ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.core_notice_rlva_all_outfit_items_restricted,
            lockedCount,
            listOf(folderName, lockedCount),
        )

    is SessionNoticeReason.RlvaAllAttachmentsRestricted ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_notice_rlva_all_attachments_restricted, lockedCount, listOf(lockedCount))

    SessionNoticeReason.RlvaAttachDefaultPointRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_attach_default_point_restricted)

    SessionNoticeReason.RlvaAttachObjectsRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_attach_objects_restricted)

    is SessionNoticeReason.RlvaAttachPointRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_attach_point_restricted, listOf(pointLabel))

    SessionNoticeReason.RlvaReplaceAttachmentsRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_replace_attachments_restricted)

    is SessionNoticeReason.RlvaReplaceAttachmentOnPointRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_replace_point_restricted, listOf(pointLabel))

    is SessionNoticeReason.RlvaReplaceLockedAttachmentOnPointRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_replace_locked_point_restricted, listOf(pointLabel))

    SessionNoticeReason.RlvaReplaceDefaultPointRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_replace_default_point_restricted)

    SessionNoticeReason.RlvaDetachRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_detach_restricted)

    SessionNoticeReason.RlvaDetachLockedAttachmentRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_detach_locked_restricted", "This attachment is locked by RLVa restrictions and cannot be detached."))

    is SessionNoticeReason.RlvaDetachPointRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_detach_point_restricted, listOf(pointLabel))

    is SessionNoticeReason.RlvaAttachSharedFolderRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_attach_shared_folder_restricted, listOf(folderPath))

    is SessionNoticeReason.RlvaDetachSharedFolderRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_detach_shared_folder_restricted, listOf(folderPath))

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

    SessionNoticeReason.RlvaViewTextureRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_viewtexture_restricted", "Viewing or exporting textures is blocked by RLVa restrictions."))

    SessionNoticeReason.RlvaSetGroupRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_setgroup_restricted", "Changing your active group or title is blocked by RLVa restrictions."))

    SessionNoticeReason.TemporaryAttachmentCannotBeDropped ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_temp_attachment_cannot_drop)

    is SessionNoticeReason.AttachmentLimitReached ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_attachment_limit_reached, listOf(currentCount, maxCount))

    SessionNoticeReason.TeleportTimedOut ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_teleport_timed_out)

    is SessionNoticeReason.TeleportFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_teleport_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_teleport_failed)
        }
    }

    SessionNoticeReason.CircuitRequestUnanswered ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_circuit_unanswered)

    SessionNoticeReason.EventQueueGone ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_event_queue_gone)

    is SessionNoticeReason.EventQueueError ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_event_queue_error, listOf(detail))

    SessionNoticeReason.CapabilitiesExpiredRestoring ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_capabilities_expired_restoring)

    is SessionNoticeReason.CapabilitiesUnreachable -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_disconnect_capabilities_unreachable_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_disconnect_capabilities_unreachable)
        }
    }

    is SessionNoticeReason.RegionCrossingFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_region_crossing_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_region_crossing_failed)
        }
    }

    is SessionNoticeReason.RegionRestartCancelled -> {
        val cleanRegion = regionName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanRegion != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_region_restart_cancelled_region, listOf(cleanRegion))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_region_restart_cancelled)
        }
    }

    SessionNoticeReason.StandUpBeforeFlying ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_stand_up_before_flying)

    SessionNoticeReason.StandUpBeforeMoving ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_stand_up_before_moving)

    SessionNoticeReason.UnableToSitOnObject ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_unable_to_sit)

    SessionNoticeReason.ResidentNotInRegion ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_resident_not_in_region)

    SessionNoticeReason.ResidentNotNearbyToFollow ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_resident_not_nearby)

    SessionNoticeReason.ParcelDetailsUnavailableForTeleport ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_parcel_details_unavailable)

    is SessionNoticeReason.DestinationCoordinatesUnavailable ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_destination_coords_unavailable, listOf(destinationName))

    SessionNoticeReason.GroupEjectFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_group_eject_failed)

    SessionNoticeReason.GroupJoinFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_group_join_failed)

    SessionNoticeReason.GroupLeaveFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_group_leave_failed)

    is SessionNoticeReason.GroupBanRequestHttpFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_group_ban_http_failed, listOf(statusCode))

    is SessionNoticeReason.GroupBanRequestFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_group_ban_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_group_ban_failed)
        }
    }

    is SessionNoticeReason.GroupServerMessage ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_generic_detail, listOf(message))

    SessionNoticeReason.GroupLandContributionNegative ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_group_land_contribution_negative)

    is SessionNoticeReason.PaymentFailed -> {
        val clean = serverDetail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_payment_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_payment_failed)
        }
    }

    is SessionNoticeReason.InsufficientLindenBalance ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_notice_insufficient_balance, requiredAmount, listOf(requiredAmount, currentBalance))

    is SessionNoticeReason.CannotTargetAvatar -> LocalizedStringSpec(
        when (action) {
            WorldObjectAction.DELETE -> UiComponentsR.string.core_notice_cannot_target_avatar_delete
            WorldObjectAction.TAKE -> UiComponentsR.string.core_notice_cannot_target_avatar_take
            WorldObjectAction.TAKE_COPY -> UiComponentsR.string.core_notice_cannot_target_avatar_take_copy
            WorldObjectAction.RETURN -> UiComponentsR.string.core_notice_cannot_target_avatar_return
            WorldObjectAction.TRASH -> UiComponentsR.string.core_notice_cannot_target_avatar_trash
            WorldObjectAction.ATTACH -> UiComponentsR.string.core_notice_cannot_target_avatar_attach
        },
    )

    is SessionNoticeReason.CannotTargetWornAttachment -> LocalizedStringSpec(
        when (action) {
            WorldObjectAction.DELETE -> UiComponentsR.string.core_notice_cannot_target_attachment_delete
            WorldObjectAction.TAKE -> UiComponentsR.string.core_notice_cannot_target_attachment_take
            WorldObjectAction.TAKE_COPY -> UiComponentsR.string.core_notice_cannot_target_attachment_take_copy
            WorldObjectAction.RETURN -> UiComponentsR.string.core_notice_cannot_target_attachment_return
            WorldObjectAction.TRASH -> UiComponentsR.string.core_notice_cannot_target_attachment_trash
            WorldObjectAction.ATTACH -> UiComponentsR.string.core_notice_cannot_target_attachment_attach
        },
    )

    SessionNoticeReason.NoModifyPermissionForObject ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_no_modify_object", "You do not have permission to modify this object."))

    SessionNoticeReason.NoModifyPermissionForScript ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_no_modify_script)

    is SessionNoticeReason.LibraryFolderReadOnly -> {
        val clean = folderName?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_library_folder_read_only_named, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_library_folder_read_only)
        }
    }

    is SessionNoticeReason.LibraryFolderCannotEmpty ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_library_folder_cannot_empty, listOf(folderName))

    is SessionNoticeReason.SystemFolderProtected ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_system_folder_protected, listOf(folderName))

    is SessionNoticeReason.SystemFolderCannotEmpty ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_system_folder_cannot_empty, listOf(folderName))

    is SessionNoticeReason.UserFolderProtected ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_user_folder_protected, listOf(folderName))

    is SessionNoticeReason.FolderInsideProtectedAncestor ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_folder_inside_protected_ancestor, listOf(folderName, protectedAncestorName))

    is SessionNoticeReason.ItemInsideProtectedFolder ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_item_inside_protected_folder, listOf(itemName, protectedFolderName))

    is SessionNoticeReason.AncestorContainsProtectedFolder ->
        LocalizedStringSpec(
            UiComponentsR.string.core_notice_ancestor_contains_protected_folder,
            listOf(folderName, protectedChildName),
        )

    is SessionNoticeReason.WornItemCannotTrash -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_trash, listOf(name))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_trash_generic)
        }
    }

    is SessionNoticeReason.WornItemCannotDelete -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_delete, listOf(name))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_delete_generic)
        }
    }

    is SessionNoticeReason.WornItemCannotShare -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_share, listOf(name))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_share_generic)
        }
    }

    is SessionNoticeReason.WornItemCannotAddToObject -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_add_object, listOf(name))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_add_object_generic)
        }
    }

    is SessionNoticeReason.WornItemCannotRez -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_rez, listOf(name))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_worn_item_cannot_rez_generic)
        }
    }

    is SessionNoticeReason.AncestorContainsWornItem -> {
        val resId = when (action) {
            WornItemBlockedAction.TRASH -> UiComponentsR.string.core_notice_ancestor_contains_worn_item
            WornItemBlockedAction.DELETE -> UiComponentsR.string.core_notice_ancestor_contains_worn_item_delete
            WornItemBlockedAction.EMPTY -> UiComponentsR.string.core_notice_ancestor_contains_worn_item_empty
            WornItemBlockedAction.SHARE -> UiComponentsR.string.core_notice_ancestor_contains_worn_item_share
            WornItemBlockedAction.ADD_TO_OBJECT -> UiComponentsR.string.core_notice_ancestor_contains_worn_item_add_object
            WornItemBlockedAction.REZ -> UiComponentsR.string.core_notice_ancestor_contains_worn_item_rez
        }
        LocalizedStringSpec(
            resId,
            listOf(folderName, wornItemName),
        )
    }

    is SessionNoticeReason.UserFolderCannotEmpty ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_user_folder_cannot_empty, listOf(folderName))

    SessionNoticeReason.CurrentOutfitFoldersProtected ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_cof_folders_protected)

    is SessionNoticeReason.CannotCreateInLibrary -> LocalizedStringSpec(
        when (kind) {
            InventoryCreationKind.FOLDER -> UiComponentsR.string.core_notice_cannot_create_in_library_folder
            InventoryCreationKind.NOTECARD -> UiComponentsR.string.core_notice_cannot_create_in_library_notecard
            InventoryCreationKind.SCRIPT -> UiComponentsR.string.core_notice_cannot_create_in_library_script
            InventoryCreationKind.WEARABLE -> UiComponentsR.string.core_notice_cannot_create_in_library_wearable
            InventoryCreationKind.GESTURE -> UiComponentsR.string.core_notice_cannot_create_in_library_gesture
            InventoryCreationKind.MATERIAL -> UiComponentsR.string.core_notice_cannot_create_in_library_material
            InventoryCreationKind.UPLOAD -> UiComponentsR.string.core_notice_cannot_create_in_library_upload
            InventoryCreationKind.LANDMARK -> UiComponentsR.string.core_notice_cannot_create_in_library_landmark
        },
    )

    SessionNoticeReason.CannotCreateInCurrentOutfit ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_cof", "Cannot create items inside Current Outfit."))

    is SessionNoticeReason.CannotCreateInTrash -> LocalizedStringSpec(
        when (kind) {
            InventoryCreationKind.SCRIPT -> UiComponentsR.string.core_notice_cannot_create_in_trash_script
            InventoryCreationKind.WEARABLE -> UiComponentsR.string.core_notice_cannot_create_in_trash_wearable
            else -> UiComponentsR.string.core_notice_cannot_create_in_trash_generic
        },
    )

    is SessionNoticeReason.LibraryItemReadOnly -> LocalizedStringSpec(
        when (action) {
            LibraryItemAction.MODIFY -> UiComponentsR.string.core_notice_library_item_modify
            LibraryItemAction.RENAME -> UiComponentsR.string.core_notice_library_item_rename
            LibraryItemAction.SHARE -> UiComponentsR.string.core_notice_library_item_share
            LibraryItemAction.MOVE -> UiComponentsR.string.core_notice_library_item_move
            LibraryItemAction.MOVE_TO_TRASH -> UiComponentsR.string.core_notice_library_item_move_trash
            LibraryItemAction.DELETE -> UiComponentsR.string.core_notice_library_item_delete
            LibraryItemAction.ADD_TO_OBJECT -> UiComponentsR.string.core_notice_library_item_add_object
            LibraryItemAction.CREATE_LINK -> UiComponentsR.string.core_notice_library_item_create_link
        },
    )

    is SessionNoticeReason.CurrentOutfitItemProtected -> LocalizedStringSpec(
        when (action) {
            CurrentOutfitItemAction.RENAME -> UiComponentsR.string.core_notice_cof_item_rename
            CurrentOutfitItemAction.MOVE -> UiComponentsR.string.core_notice_cof_item_move
            CurrentOutfitItemAction.MOVE_TO_TRASH -> UiComponentsR.string.core_notice_cof_item_move_trash
            CurrentOutfitItemAction.COPY -> UiComponentsR.string.core_notice_cof_item_copy
            CurrentOutfitItemAction.CREATE_LINK -> UiComponentsR.string.core_notice_cof_item_create_link
            CurrentOutfitItemAction.DELETE -> UiComponentsR.string.core_notice_cof_item_delete
            CurrentOutfitItemAction.ADD_TO_OBJECT -> UiComponentsR.string.core_notice_cof_item_add_object
        },
    )

    is SessionNoticeReason.EditableInventoryItemError -> LocalizedStringSpec(
        when (issue) {
            EditableInventoryItemIssue.LINK_TARGET_NOT_LOADED -> UiComponentsR.string.core_notice_editable_link_not_loaded
            EditableInventoryItemIssue.LIBRARY_READ_ONLY -> UiComponentsR.string.core_notice_editable_library_read_only
            EditableInventoryItemIssue.IN_TRASH -> UiComponentsR.string.core_notice_editable_in_trash
            EditableInventoryItemIssue.NO_MODIFY -> UiComponentsR.string.core_notice_editable_no_modify
        },
    )

    SessionNoticeReason.DestinationFolderNotFound ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_destination_folder_not_found)

    SessionNoticeReason.CannotPlaceInLibrary ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_cannot_place_in_library)

    SessionNoticeReason.CannotPlaceInCurrentOutfit ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_cannot_place_in_cof)

    SessionNoticeReason.UseMoveToTrashForTrash ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_use_move_to_trash)

    is SessionNoticeReason.CannotMoveFolderIntoSelf -> {
        val clean = folderName?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.core_notice_cannot_move_folder_into_self_named, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_cannot_move_folder_into_self)
        }
    }

    is SessionNoticeReason.ItemInTrashBeforeAction -> LocalizedStringSpec(
        when (action) {
            TrashBlockedAction.COPY -> UiComponentsR.string.core_notice_item_in_trash_copy
            TrashBlockedAction.CREATE_LINK -> UiComponentsR.string.core_notice_item_in_trash_link
            TrashBlockedAction.WEAR -> UiComponentsR.string.core_notice_item_in_trash_wear
            TrashBlockedAction.ATTACH -> ViewerResourceBridge.stringResByName("core_notice_item_in_trash_attach", "Cannot attach %1\$s while it is in Trash.")
            TrashBlockedAction.REZ -> UiComponentsR.string.core_notice_item_in_trash_rez
            TrashBlockedAction.ACTIVATE_GESTURE -> UiComponentsR.string.core_notice_item_in_trash_activate_gesture
            TrashBlockedAction.PLAY_GESTURE -> UiComponentsR.string.core_notice_item_in_trash_play_gesture
        },
        listOf(itemName),
    )

    is SessionNoticeReason.CannotCopyInventoryLink ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_cannot_copy_link, listOf(itemName))

    is SessionNoticeReason.NoCopyPermission ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_no_copy_permission, listOf(itemName))

    is SessionNoticeReason.NoTransferPermissionForObjectDrop ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_no_transfer_object_drop, listOf(itemName))

    is SessionNoticeReason.InventoryMutationFailed -> LocalizedStringSpec(
        when (operation) {
            InventoryMutationOp.PIN_FAVORITE -> UiComponentsR.string.core_notice_inv_pin_favorite_failed
            InventoryMutationOp.UNPIN_FAVORITE -> UiComponentsR.string.core_notice_inv_unpin_favorite_failed
            InventoryMutationOp.CREATE_FOLDER -> ViewerResourceBridge.stringResByName("core_notice_inv_create_folder_failed", "Could not create inventory folder.")
            InventoryMutationOp.RENAME_FOLDER -> UiComponentsR.string.core_notice_inv_rename_folder_failed
            InventoryMutationOp.MOVE_FOLDER -> ViewerResourceBridge.stringResByName("core_notice_inv_move_folder_failed", "Could not move inventory folder.")
            InventoryMutationOp.DELETE_FOLDER -> UiComponentsR.string.core_notice_inv_delete_folder_failed
            InventoryMutationOp.RENAME_ITEM -> UiComponentsR.string.core_notice_inv_rename_item_failed
            InventoryMutationOp.MOVE_ITEM -> UiComponentsR.string.core_notice_inv_move_item_failed
            InventoryMutationOp.COPY_ITEM -> UiComponentsR.string.core_notice_inv_copy_item_failed
            InventoryMutationOp.DELETE_ITEM -> UiComponentsR.string.core_notice_inv_delete_item_failed
            InventoryMutationOp.EMPTY_FOLDER -> UiComponentsR.string.core_notice_inv_empty_folder_failed
            InventoryMutationOp.REMOVE_OUTFIT_ITEM -> UiComponentsR.string.core_notice_inv_remove_outfit_item_failed
            InventoryMutationOp.UPDATE_ITEM_PERMISSIONS -> UiComponentsR.string.core_notice_inv_update_item_permissions_failed
        },
    )

    SessionNoticeReason.PersonalInventoryNotReady ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_personal_inventory_not_ready)

    SessionNoticeReason.InventoryRootUnavailable ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_inventory_root_unavailable)

    is SessionNoticeReason.CopyToMyInventoryFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_copy_to_my_inventory_failed, listOf(itemName))

    is SessionNoticeReason.CopySkippedItems ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_notice_copy_skipped_items, count, listOf(count, sourceName))

    is SessionNoticeReason.CreatePersonalFolderFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_create_personal_folder_failed, listOf(folderName))

    is SessionNoticeReason.ItemCannotBeRezzed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_item_cannot_be_rezzed, listOf(itemName))

    is SessionNoticeReason.RezLinkOpenOriginalFolderFirst ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rez_link_open_original, listOf(itemName))

    is SessionNoticeReason.ItemAlreadyBeingRezzed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_item_already_rezzing, listOf(itemName))

    is SessionNoticeReason.RestoreToWorldNoCopyBlocked ->
        LocalizedStringSpec(UiComponentsR.string.world_inventory_restore_no_copy_blocked, listOf(itemName))

    SessionNoticeReason.OutfitOperationInProgress ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_outfit_op_in_progress", "Another outfit change is already in progress."))

    is SessionNoticeReason.BrokenOutfitLinksSkipped ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_broken_outfit_links_skipped", "Skipped %1\$d broken link in outfit.", "Skipped %1\$d broken links in outfit."), count, listOf(count))

    is SessionNoticeReason.LibraryOutfitItemsSkipped ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_library_outfit_items_skipped", "Skipped %1\$d Library item that cannot be linked in an outfit.", "Skipped %1\$d Library items that cannot be linked in an outfit."), count, listOf(count))

    is SessionNoticeReason.LinkedItemLoadFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_linked_item_load_failed, listOf(itemName))

    SessionNoticeReason.WearablesSyncingFromServer ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_wearables_syncing)

    is SessionNoticeReason.MaxWornWearablesExceeded ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_max_worn_wearables, listOf(maxWearables))

    is SessionNoticeReason.CannotRemoveRequiredBodyPart -> {
        val type = wearableType
        if (type != null) {
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName("core_notice_cannot_remove_required_body_part_named", "Cannot remove required body part: %1\$s."),
                listOf(LocalizedStringSpec(type.labelRes())),
            )
        } else {
            LocalizedStringSpec(UiComponentsR.string.core_notice_cannot_remove_required_body_part)
        }
    }

    is SessionNoticeReason.CurrentOutfitFolderActionDisallowed ->
        LocalizedStringSpec(action.toCofDisallowedStringRes())

    is SessionNoticeReason.FolderInTrashBeforeOutfitAction ->
        LocalizedStringSpec(action.toTrashDisallowedStringRes())

    is SessionNoticeReason.OutfitFolderLoadFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_outfit_folder_load_failed)

    SessionNoticeReason.CofLoadFailedBeforeSave ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_cof_load_before_save_failed)

    SessionNoticeReason.CofLoadFailedBeforeUpdate ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_cof_load_before_update_failed)

    is SessionNoticeReason.CreateOutfitFolderFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_create_outfit_folder_failed, listOf(outfitName))

    is SessionNoticeReason.SaveOutfitAllLinksFailed ->
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("core_notice_save_outfit_all_links_failed", "Could not save outfit %1\$s: all %2\$d link failed.", "Could not save outfit %1\$s: all %2\$d links failed."), linkCount, listOf(outfitName, linkCount))

    is SessionNoticeReason.SaveOutfitPartiallySaved ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_notice_save_outfit_partial, savedCount, listOf(outfitName, savedCount, failedCount))

    is SessionNoticeReason.UpdateOutfitPartiallyUpdated ->
        LocalizedPluralSpec(UiComponentsR.plurals.core_notice_update_outfit_partial, savedCount, listOf(savedCount, failedCount))

    is SessionNoticeReason.UpdateOutfitLinksFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_update_outfit_links_failed)

    is SessionNoticeReason.UpdateOutfitLayerOrderFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_update_outfit_layer_order_failed)

    is SessionNoticeReason.RemoveStaleOutfitLinksFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_remove_stale_outfit_links_failed)

    SessionNoticeReason.SomeStaleOutfitLinksNotRemoved ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_some_stale_outfit_links_failed)

    is SessionNoticeReason.OutfitUpdatedRefreshFailed ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_outfit_updated_refresh_failed, listOf(folderName))

    is SessionNoticeReason.SaveShapeFailed -> LocalizedStringSpec(
        if (isNewShape) UiComponentsR.string.core_notice_save_new_shape_failed else UiComponentsR.string.core_notice_save_shape_failed,
    )

    is SessionNoticeReason.CofSyncFailed ->
        LocalizedStringSpec(kind.toFailureStringRes())

    SessionNoticeReason.GesturesDisabled ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_gestures_disabled)

    is SessionNoticeReason.GuestHandoffBlocked ->
        LocalizedStringSpec(action.toBlockedStringRes())

    is SessionNoticeReason.Generic ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_generic_detail, listOf(detail))
}

private fun SessionNoticeReason.toRlvaTeleportOrLocationSpec(): LocalizedMessageSpec = when (this) {
    SessionNoticeReason.RlvaTeleportLocationRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_teleport_location_restricted)

    SessionNoticeReason.RlvaTeleportHomeRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_teleport_home_restricted)

    SessionNoticeReason.RlvaTeleportLandmarkRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_teleport_landmark_restricted)

    SessionNoticeReason.RlvaTeleportSeatedRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_teleport_seated_restricted)

    SessionNoticeReason.RlvaTeleportLureRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_teleport_lure_restricted)

    SessionNoticeReason.RlvaTeleportRequestRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_teleport_request_restricted)

    SessionNoticeReason.RlvaLocationRestricted ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_rlva_location_restricted)

    else -> error("Unexpected non-teleport/location RLVa notice reason: $this")
}

private fun OutfitFolderAction.toCofDisallowedStringRes(): Int = when (this) {
    OutfitFolderAction.WEAR -> UiComponentsR.string.core_notice_cof_folder_cannot_wear
    OutfitFolderAction.REMOVE -> UiComponentsR.string.core_notice_cof_folder_cannot_remove
    OutfitFolderAction.UPDATE -> UiComponentsR.string.core_notice_cof_folder_cannot_update
}

private fun OutfitFolderAction.toTrashDisallowedStringRes(): Int = when (this) {
    OutfitFolderAction.WEAR -> UiComponentsR.string.core_notice_trash_folder_cannot_wear
    OutfitFolderAction.REMOVE -> UiComponentsR.string.core_notice_trash_folder_cannot_remove
    OutfitFolderAction.UPDATE -> UiComponentsR.string.core_notice_trash_folder_cannot_update
}

private fun CofSyncFailureKind.toFailureStringRes(): Int = when (this) {
    CofSyncFailureKind.SAVE_LINK -> UiComponentsR.string.core_notice_cof_sync_save_link_failed
    CofSyncFailureKind.REFRESH_AFTER_CREATE -> UiComponentsR.string.core_notice_cof_sync_refresh_failed
    CofSyncFailureKind.SAVE_LAYER_ORDER -> UiComponentsR.string.core_notice_cof_sync_layer_order_failed
    CofSyncFailureKind.LOAD_BEFORE_UPDATE -> UiComponentsR.string.core_notice_cof_sync_load_failed
    CofSyncFailureKind.DELETE_LINK -> UiComponentsR.string.core_notice_cof_sync_delete_link_failed
}

private fun GuestHandoffBlockedAction.toBlockedStringRes(): Int = when (this) {
    GuestHandoffBlockedAction.PAYMENT -> UiComponentsR.string.core_notice_guest_handoff_blocked_payment
    GuestHandoffBlockedAction.LOCAL_CHAT -> UiComponentsR.string.core_notice_guest_handoff_blocked_local_chat
    GuestHandoffBlockedAction.INSTANT_MESSAGE -> UiComponentsR.string.core_notice_guest_handoff_blocked_instant_message
    GuestHandoffBlockedAction.GROUP_CHAT -> UiComponentsR.string.core_notice_guest_handoff_blocked_group_chat
    GuestHandoffBlockedAction.CONFERENCE_CHAT -> UiComponentsR.string.core_notice_guest_handoff_blocked_conference_chat
    GuestHandoffBlockedAction.INVENTORY_MUTATION -> UiComponentsR.string.core_notice_guest_handoff_blocked_inventory_mutation
    GuestHandoffBlockedAction.SOCIAL_MUTATION -> UiComponentsR.string.core_notice_guest_handoff_blocked_social_mutation
    GuestHandoffBlockedAction.TELEPORT -> UiComponentsR.string.core_notice_guest_handoff_blocked_teleport
    GuestHandoffBlockedAction.BUILD_MUTATION -> UiComponentsR.string.core_notice_guest_handoff_blocked_build_mutation
}

fun SessionNoticeReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun SessionNoticeReason.formatLocalized(): String = toSpec().resolveComposable()
