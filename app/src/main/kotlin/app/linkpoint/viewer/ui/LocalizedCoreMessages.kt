package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale

internal fun LocalizedMessageSpec.toUiText(): UiText = when (this) {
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
            LocalizedStringSpec(R.string.core_login_mfa_challenge_detail, listOf(detail))
        } else {
            LocalizedStringSpec(R.string.core_login_mfa_challenge)
        }
    }

    LoginFailureReason.BadCredentials ->
        LocalizedStringSpec(R.string.core_login_bad_credentials)

    LoginFailureReason.AlreadyLoggedIn ->
        LocalizedStringSpec(R.string.core_login_already_logged_in)

    LoginFailureReason.TermsOfServiceRequired ->
        LocalizedStringSpec(R.string.core_login_tos_required)

    is LoginFailureReason.TermsOfServiceNotAccepted ->
        LocalizedStringSpec(R.string.core_login_tos_not_accepted, listOf(gridLabel))

    LoginFailureReason.UpdateRequired ->
        LocalizedStringSpec(R.string.core_login_update_required)

    is LoginFailureReason.CriticalMessage -> {
        val msg = gridMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (msg != null) {
            LocalizedStringSpec(R.string.core_login_critical_message_detail, listOf(msg))
        } else {
            LocalizedStringSpec(R.string.core_login_critical_message)
        }
    }

    LoginFailureReason.AccountDisabled ->
        LocalizedStringSpec(R.string.core_login_account_disabled)

    is LoginFailureReason.MfaFailed -> {
        val detail = gridDetail?.trim()?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(R.string.core_login_mfa_failed_detail, listOf(detail))
        } else {
            LocalizedStringSpec(R.string.core_login_mfa_failed)
        }
    }

    is LoginFailureReason.XmlRpcFault ->
        LocalizedStringSpec(R.string.core_login_xmlrpc_fault, listOf(detail))

    LoginFailureReason.TooManyRedirects ->
        LocalizedStringSpec(R.string.core_login_too_many_redirects)

    is LoginFailureReason.GridRefused -> {
        val msg = gridMessage?.trim()?.takeIf { it.isNotEmpty() }
        if (msg != null) {
            LocalizedStringSpec(R.string.core_login_grid_refused_detail, listOf(msg))
        } else {
            LocalizedStringSpec(R.string.core_login_failed_generic)
        }
    }

    LoginFailureReason.MissingAvatarName ->
        LocalizedStringSpec(R.string.core_login_missing_avatar_name)

    LoginFailureReason.InvalidAvatarNameCharacters ->
        LocalizedStringSpec(R.string.core_login_invalid_avatar_name)

    LoginFailureReason.InvalidStartLocation ->
        LocalizedStringSpec(R.string.core_login_invalid_start_location)

    LoginFailureReason.MissingPassword ->
        LocalizedStringSpec(R.string.core_login_missing_password)

    LoginFailureReason.InvalidInput ->
        LocalizedStringSpec(R.string.core_login_invalid_input)

    LoginFailureReason.RedirectInvalidInitialUrl ->
        LocalizedStringSpec(R.string.core_login_redirect_invalid_initial_url)

    LoginFailureReason.RedirectInvalidTarget ->
        LocalizedStringSpec(R.string.core_login_redirect_invalid_target)

    LoginFailureReason.RedirectHttpsDowngrade ->
        LocalizedStringSpec(R.string.core_login_redirect_https_downgrade)

    is LoginFailureReason.RedirectCrossDomain ->
        LocalizedStringSpec(R.string.core_login_redirect_cross_domain, listOf(targetHost))

    is LoginFailureReason.RedirectDisallowedTarget ->
        LocalizedStringSpec(R.string.core_login_redirect_disallowed_target, listOf(targetHost))

    is LoginFailureReason.ResponseTooLarge ->
        LocalizedStringSpec(
            R.string.core_login_response_too_large,
            listOf(LocaleFormatters.formatByteSize(maxBytes, locale = locale)),
        )

    is LoginFailureReason.HttpStatus ->
        LocalizedStringSpec(R.string.core_login_http_status, listOf(statusCode))

    is LoginFailureReason.Timeout ->
        LocalizedStringSpec(R.string.core_login_timeout, listOf(timeoutSeconds))

    is LoginFailureReason.ConnectionError ->
        LocalizedStringSpec(R.string.core_login_connection_error, listOf(detail))

    is LoginFailureReason.LocalGridFailed ->
        LocalizedStringSpec(R.string.core_login_local_grid_failed, listOf(detail))
}

internal fun LoginFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun LoginFailureReason.formatLocalized(): String = toSpec().resolveComposable()

private fun RecoveryErrorCode.toSpec(): LocalizedStringSpec = when (this) {
    is RecoveryErrorCode.RetriesExhausted ->
        LocalizedStringSpec(R.string.core_recovery_retries_exhausted, listOf(maxRetries))

    is RecoveryErrorCode.Custom ->
        LocalizedStringSpec(R.string.core_recovery_custom_error, listOf(code, maxRetries))
}

internal fun RecoveryErrorCode.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun RecoveryErrorCode.formatLocalized(): String = toSpec().resolveComposable()

private fun DisconnectReason.toBaseSpec(): LocalizedStringSpec = when (this) {
    DisconnectReason.SimulatorUnresponsive ->
        LocalizedStringSpec(R.string.core_disconnect_simulator_unresponsive)

    DisconnectReason.EventQueueExpired ->
        LocalizedStringSpec(R.string.core_disconnect_event_queue_expired)

    DisconnectReason.CapabilitiesExpired ->
        LocalizedStringSpec(R.string.core_disconnect_capabilities_expired)

    is DisconnectReason.CapabilitiesUnreachable -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.core_disconnect_capabilities_unreachable_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.core_disconnect_capabilities_unreachable)
        }
    }

    DisconnectReason.EventQueueUnresponsive ->
        LocalizedStringSpec(R.string.core_disconnect_event_queue_unresponsive)

    is DisconnectReason.KickedByGrid -> {
        val clean = gridMessage.trim()
        if (clean.isEmpty() || clean.equals("You were disconnected by the simulator", ignoreCase = true)) {
            LocalizedStringSpec(R.string.core_disconnect_kicked_generic)
        } else {
            LocalizedStringSpec(R.string.core_disconnect_kicked_detail, listOf(clean))
        }
    }

    is DisconnectReason.Other -> {
        val clean = detail.trim()
        if (clean.isEmpty()) {
            LocalizedStringSpec(R.string.core_disconnect_simulator_unresponsive)
        } else {
            LocalizedStringSpec(R.string.core_disconnect_other_detail, listOf(clean))
        }
    }
}

internal fun DisconnectReason.formatLocalized(
    context: Context,
    regionName: String? = null,
): String {
    val base = toBaseSpec().resolve(context).trimEnd('.')
    val cleanRegion = regionName?.trim()?.takeIf { it.isNotBlank() }
    return if (cleanRegion != null && !base.contains(cleanRegion, ignoreCase = true)) {
        context.getString(R.string.core_disconnect_in_region, base, cleanRegion)
    } else {
        context.getString(R.string.core_disconnect_sentence, base)
    }
}

@Composable
internal fun DisconnectReason.formatLocalized(regionName: String? = null): String {
    val base = toBaseSpec().resolveComposable().trimEnd('.')
    val cleanRegion = regionName?.trim()?.takeIf { it.isNotBlank() }
    return if (cleanRegion != null && !base.contains(cleanRegion, ignoreCase = true)) {
        stringResource(R.string.core_disconnect_in_region, base, cleanRegion)
    } else {
        stringResource(R.string.core_disconnect_sentence, base)
    }
}

internal fun SessionNoticeReason.toSpec(locale: Locale = Locale.getDefault()): LocalizedMessageSpec = when (this) {
    SessionNoticeReason.NotConnected ->
        LocalizedStringSpec(R.string.core_notice_not_connected)

    SessionNoticeReason.RlvaEnvironmentRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_environment_restricted)

    SessionNoticeReason.RlvaPublicChatRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_public_chat_restricted)

    SessionNoticeReason.RlvaImRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_im_restricted)

    SessionNoticeReason.RlvaGestureRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_gesture_restricted)

    SessionNoticeReason.RlvaTeleportLocationRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_location_restricted)

    SessionNoticeReason.RlvaTeleportHomeRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_home_restricted)

    SessionNoticeReason.RlvaTeleportLandmarkRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_landmark_restricted)

    SessionNoticeReason.RlvaTeleportSeatedRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_seated_restricted)

    SessionNoticeReason.RlvaTeleportLureRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_lure_restricted)

    SessionNoticeReason.RlvaTeleportRequestRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_request_restricted)

    SessionNoticeReason.RlvaFlyingRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_flying_restricted)

    SessionNoticeReason.RlvaSittingRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_sitting_restricted)

    SessionNoticeReason.RlvaGroundSittingRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_ground_sitting_restricted)

    SessionNoticeReason.RlvaStandingUpRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_standing_up_restricted)

    SessionNoticeReason.RlvaAlwaysRunRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_always_run_restricted)

    SessionNoticeReason.RlvaOutfitRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_outfit_restricted)

    SessionNoticeReason.RlvaShapeRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_shape_restricted)

    is SessionNoticeReason.RlvaTouchDistanceExceeded -> LocalizedStringSpec(R.string.core_notice_rlva_touch_distance_exceeded, listOf(LocaleFormatters.formatMeters(maxMeters, locale = locale)))

    SessionNoticeReason.RlvaTouchRestricted -> LocalizedStringSpec(R.string.core_notice_rlva_touch_restricted)

    SessionNoticeReason.RlvaEditRestricted -> LocalizedStringSpec(R.string.core_notice_rlva_edit_restricted)

    SessionNoticeReason.RlvaInventoryRestricted -> LocalizedStringSpec(R.string.world_rlva_inventory_locked_message)

    is SessionNoticeReason.RlvaSitDistanceExceeded ->
        LocalizedStringSpec(
            R.string.core_notice_rlva_sit_distance_exceeded,
            listOf(LocaleFormatters.formatMeters(maxMeters, locale = locale)),
        )

    is SessionNoticeReason.RlvaRemoveWearableRestricted ->
        LocalizedStringSpec(
            R.string.core_notice_rlva_remove_wearable_restricted,
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )

    is SessionNoticeReason.RlvaReorderWearableRestricted ->
        LocalizedStringSpec(
            R.string.core_notice_rlva_reorder_wearable_restricted,
            listOf(LocalizedStringSpec(wearableType.labelRes())),
        )

    is SessionNoticeReason.RlvaAllClothingRestricted ->
        LocalizedPluralSpec(R.plurals.core_notice_rlva_all_clothing_restricted, lockedCount, listOf(lockedCount))

    is SessionNoticeReason.RlvaAllOutfitItemsRestricted ->
        LocalizedPluralSpec(
            R.plurals.core_notice_rlva_all_outfit_items_restricted,
            lockedCount,
            listOf(folderName, lockedCount),
        )

    is SessionNoticeReason.RlvaAllAttachmentsRestricted ->
        LocalizedPluralSpec(R.plurals.core_notice_rlva_all_attachments_restricted, lockedCount, listOf(lockedCount))

    SessionNoticeReason.RlvaAttachDefaultPointRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_attach_default_point_restricted)

    SessionNoticeReason.RlvaAttachObjectsRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_attach_objects_restricted)

    is SessionNoticeReason.RlvaAttachPointRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_attach_point_restricted, listOf(pointLabel))

    SessionNoticeReason.RlvaReplaceAttachmentsRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_replace_attachments_restricted)

    is SessionNoticeReason.RlvaReplaceAttachmentOnPointRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_replace_point_restricted, listOf(pointLabel))

    is SessionNoticeReason.RlvaReplaceLockedAttachmentOnPointRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_replace_locked_point_restricted, listOf(pointLabel))

    SessionNoticeReason.RlvaReplaceDefaultPointRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_replace_default_point_restricted)

    SessionNoticeReason.RlvaDetachRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_detach_restricted)

    SessionNoticeReason.RlvaDetachLockedAttachmentRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_detach_locked_restricted)

    is SessionNoticeReason.RlvaDetachPointRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_detach_point_restricted, listOf(pointLabel))

    is SessionNoticeReason.RlvaAttachSharedFolderRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_attach_shared_folder_restricted, listOf(folderPath))

    is SessionNoticeReason.RlvaDetachSharedFolderRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_detach_shared_folder_restricted, listOf(folderPath))

    SessionNoticeReason.RlvaRezRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_rez_restricted)

    SessionNoticeReason.RlvaShareRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_share_restricted)

    SessionNoticeReason.RlvaPayRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_pay_restricted)

    SessionNoticeReason.RlvaBuyRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_buy_restricted)

    SessionNoticeReason.RlvaInteractRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_interact_restricted)

    SessionNoticeReason.RlvaViewNoteRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_viewnote_restricted)

    SessionNoticeReason.RlvaViewScriptRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_viewscript_restricted)

    SessionNoticeReason.RlvaSetGroupRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_setgroup_restricted)

    SessionNoticeReason.TemporaryAttachmentCannotBeDropped ->
        LocalizedStringSpec(R.string.core_notice_temp_attachment_cannot_drop)

    is SessionNoticeReason.AttachmentLimitReached ->
        LocalizedStringSpec(R.string.core_notice_attachment_limit_reached, listOf(currentCount, maxCount))

    SessionNoticeReason.TeleportTimedOut ->
        LocalizedStringSpec(R.string.core_notice_teleport_timed_out)

    is SessionNoticeReason.TeleportFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.core_notice_teleport_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.core_notice_teleport_failed)
        }
    }

    SessionNoticeReason.CircuitRequestUnanswered ->
        LocalizedStringSpec(R.string.core_notice_circuit_unanswered)

    SessionNoticeReason.EventQueueGone ->
        LocalizedStringSpec(R.string.core_notice_event_queue_gone)

    is SessionNoticeReason.EventQueueError ->
        LocalizedStringSpec(R.string.core_notice_event_queue_error, listOf(detail))

    SessionNoticeReason.CapabilitiesExpiredRestoring ->
        LocalizedStringSpec(R.string.core_notice_capabilities_expired_restoring)

    is SessionNoticeReason.CapabilitiesUnreachable -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.core_disconnect_capabilities_unreachable_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.core_disconnect_capabilities_unreachable)
        }
    }

    is SessionNoticeReason.RegionCrossingFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.core_notice_region_crossing_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.core_notice_region_crossing_failed)
        }
    }

    is SessionNoticeReason.RegionRestartCancelled -> {
        val cleanRegion = regionName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanRegion != null) {
            LocalizedStringSpec(R.string.core_notice_region_restart_cancelled_region, listOf(cleanRegion))
        } else {
            LocalizedStringSpec(R.string.core_notice_region_restart_cancelled)
        }
    }

    SessionNoticeReason.StandUpBeforeFlying ->
        LocalizedStringSpec(R.string.core_notice_stand_up_before_flying)

    SessionNoticeReason.StandUpBeforeMoving ->
        LocalizedStringSpec(R.string.core_notice_stand_up_before_moving)

    SessionNoticeReason.UnableToSitOnObject ->
        LocalizedStringSpec(R.string.core_notice_unable_to_sit)

    SessionNoticeReason.ResidentNotInRegion ->
        LocalizedStringSpec(R.string.core_notice_resident_not_in_region)

    SessionNoticeReason.ResidentNotNearbyToFollow ->
        LocalizedStringSpec(R.string.core_notice_resident_not_nearby)

    SessionNoticeReason.ParcelDetailsUnavailableForTeleport ->
        LocalizedStringSpec(R.string.core_notice_parcel_details_unavailable)

    is SessionNoticeReason.DestinationCoordinatesUnavailable ->
        LocalizedStringSpec(R.string.core_notice_destination_coords_unavailable, listOf(destinationName))

    SessionNoticeReason.GroupEjectFailed ->
        LocalizedStringSpec(R.string.core_notice_group_eject_failed)

    SessionNoticeReason.GroupJoinFailed ->
        LocalizedStringSpec(R.string.core_notice_group_join_failed)

    SessionNoticeReason.GroupLeaveFailed ->
        LocalizedStringSpec(R.string.core_notice_group_leave_failed)

    is SessionNoticeReason.GroupBanRequestHttpFailed ->
        LocalizedStringSpec(R.string.core_notice_group_ban_http_failed, listOf(statusCode))

    is SessionNoticeReason.GroupBanRequestFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.core_notice_group_ban_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.core_notice_group_ban_failed)
        }
    }

    is SessionNoticeReason.GroupServerMessage ->
        LocalizedStringSpec(R.string.core_notice_generic_detail, listOf(message))

    SessionNoticeReason.GroupLandContributionNegative ->
        LocalizedStringSpec(R.string.core_notice_group_land_contribution_negative)

    is SessionNoticeReason.PaymentFailed -> {
        val clean = serverDetail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.core_notice_payment_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.core_notice_payment_failed)
        }
    }

    is SessionNoticeReason.InsufficientLindenBalance ->
        LocalizedPluralSpec(R.plurals.core_notice_insufficient_balance, requiredAmount, listOf(requiredAmount, currentBalance))

    is SessionNoticeReason.CannotTargetAvatar -> LocalizedStringSpec(
        when (action) {
            WorldObjectAction.DELETE -> R.string.core_notice_cannot_target_avatar_delete
            WorldObjectAction.TAKE -> R.string.core_notice_cannot_target_avatar_take
            WorldObjectAction.TAKE_COPY -> R.string.core_notice_cannot_target_avatar_take_copy
            WorldObjectAction.RETURN -> R.string.core_notice_cannot_target_avatar_return
            WorldObjectAction.TRASH -> R.string.core_notice_cannot_target_avatar_trash
            WorldObjectAction.ATTACH -> R.string.core_notice_cannot_target_avatar_attach
        },
    )

    is SessionNoticeReason.CannotTargetWornAttachment -> LocalizedStringSpec(
        when (action) {
            WorldObjectAction.DELETE -> R.string.core_notice_cannot_target_attachment_delete
            WorldObjectAction.TAKE -> R.string.core_notice_cannot_target_attachment_take
            WorldObjectAction.TAKE_COPY -> R.string.core_notice_cannot_target_attachment_take_copy
            WorldObjectAction.RETURN -> R.string.core_notice_cannot_target_attachment_return
            WorldObjectAction.TRASH -> R.string.core_notice_cannot_target_attachment_trash
            WorldObjectAction.ATTACH -> R.string.core_notice_cannot_target_attachment_attach
        },
    )

    SessionNoticeReason.NoModifyPermissionForObject ->
        LocalizedStringSpec(R.string.core_notice_no_modify_object)

    SessionNoticeReason.NoModifyPermissionForScript ->
        LocalizedStringSpec(R.string.core_notice_no_modify_script)

    is SessionNoticeReason.LibraryFolderReadOnly -> {
        val clean = folderName?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.core_notice_library_folder_read_only_named, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.core_notice_library_folder_read_only)
        }
    }

    is SessionNoticeReason.LibraryFolderCannotEmpty ->
        LocalizedStringSpec(R.string.core_notice_library_folder_cannot_empty, listOf(folderName))

    is SessionNoticeReason.SystemFolderProtected ->
        LocalizedStringSpec(R.string.core_notice_system_folder_protected, listOf(folderName))

    is SessionNoticeReason.SystemFolderCannotEmpty ->
        LocalizedStringSpec(R.string.core_notice_system_folder_cannot_empty, listOf(folderName))

    is SessionNoticeReason.UserFolderProtected ->
        LocalizedStringSpec(R.string.core_notice_user_folder_protected, listOf(folderName))

    is SessionNoticeReason.FolderInsideProtectedAncestor ->
        LocalizedStringSpec(R.string.core_notice_folder_inside_protected_ancestor, listOf(folderName, protectedAncestorName))

    is SessionNoticeReason.ItemInsideProtectedFolder ->
        LocalizedStringSpec(R.string.core_notice_item_inside_protected_folder, listOf(itemName, protectedFolderName))

    is SessionNoticeReason.AncestorContainsProtectedFolder ->
        LocalizedStringSpec(
            R.string.core_notice_ancestor_contains_protected_folder,
            listOf(folderName, protectedChildName),
        )

    is SessionNoticeReason.WornItemCannotTrash -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(R.string.core_notice_worn_item_cannot_trash, listOf(name))
        } else {
            LocalizedStringSpec(R.string.core_notice_worn_item_cannot_trash_generic)
        }
    }

    is SessionNoticeReason.WornItemCannotDelete -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(R.string.core_notice_worn_item_cannot_delete, listOf(name))
        } else {
            LocalizedStringSpec(R.string.core_notice_worn_item_cannot_delete_generic)
        }
    }

    is SessionNoticeReason.WornItemCannotShare -> {
        val name = itemName?.takeIf { it.isNotBlank() }
        if (name != null) {
            LocalizedStringSpec(R.string.core_notice_worn_item_cannot_share, listOf(name))
        } else {
            LocalizedStringSpec(R.string.core_notice_worn_item_cannot_share_generic)
        }
    }

    is SessionNoticeReason.AncestorContainsWornItem -> {
        val resId = when (action) {
            WornItemBlockedAction.TRASH -> R.string.core_notice_ancestor_contains_worn_item
            WornItemBlockedAction.DELETE -> R.string.core_notice_ancestor_contains_worn_item_delete
            WornItemBlockedAction.EMPTY -> R.string.core_notice_ancestor_contains_worn_item_empty
            WornItemBlockedAction.SHARE -> R.string.core_notice_ancestor_contains_worn_item_share
        }
        LocalizedStringSpec(
            resId,
            listOf(folderName, wornItemName),
        )
    }

    is SessionNoticeReason.UserFolderCannotEmpty ->
        LocalizedStringSpec(R.string.core_notice_user_folder_cannot_empty, listOf(folderName))

    SessionNoticeReason.CurrentOutfitFoldersProtected ->
        LocalizedStringSpec(R.string.core_notice_cof_folders_protected)

    is SessionNoticeReason.CannotCreateInLibrary -> LocalizedStringSpec(
        when (kind) {
            InventoryCreationKind.FOLDER -> R.string.core_notice_cannot_create_in_library_folder
            InventoryCreationKind.NOTECARD -> R.string.core_notice_cannot_create_in_library_notecard
            InventoryCreationKind.SCRIPT -> R.string.core_notice_cannot_create_in_library_script
            InventoryCreationKind.WEARABLE -> R.string.core_notice_cannot_create_in_library_wearable
            InventoryCreationKind.GESTURE -> R.string.core_notice_cannot_create_in_library_gesture
            InventoryCreationKind.MATERIAL -> R.string.core_notice_cannot_create_in_library_material
            InventoryCreationKind.UPLOAD -> R.string.core_notice_cannot_create_in_library_upload
            InventoryCreationKind.LANDMARK -> R.string.core_notice_cannot_create_in_library_landmark
        },
    )

    SessionNoticeReason.CannotCreateInCurrentOutfit ->
        LocalizedStringSpec(R.string.core_notice_cannot_create_in_cof)

    is SessionNoticeReason.CannotCreateInTrash -> LocalizedStringSpec(
        when (kind) {
            InventoryCreationKind.SCRIPT -> R.string.core_notice_cannot_create_in_trash_script
            InventoryCreationKind.WEARABLE -> R.string.core_notice_cannot_create_in_trash_wearable
            else -> R.string.core_notice_cannot_create_in_trash_generic
        },
    )

    is SessionNoticeReason.LibraryItemReadOnly -> LocalizedStringSpec(
        when (action) {
            LibraryItemAction.MODIFY -> R.string.core_notice_library_item_modify
            LibraryItemAction.RENAME -> R.string.core_notice_library_item_rename
            LibraryItemAction.SHARE -> R.string.core_notice_library_item_share
            LibraryItemAction.MOVE -> R.string.core_notice_library_item_move
            LibraryItemAction.MOVE_TO_TRASH -> R.string.core_notice_library_item_move_trash
            LibraryItemAction.DELETE -> R.string.core_notice_library_item_delete
            LibraryItemAction.ADD_TO_OBJECT -> R.string.core_notice_library_item_add_object
            LibraryItemAction.CREATE_LINK -> R.string.core_notice_library_item_create_link
        },
    )

    is SessionNoticeReason.CurrentOutfitItemProtected -> LocalizedStringSpec(
        when (action) {
            CurrentOutfitItemAction.RENAME -> R.string.core_notice_cof_item_rename
            CurrentOutfitItemAction.MOVE -> R.string.core_notice_cof_item_move
            CurrentOutfitItemAction.MOVE_TO_TRASH -> R.string.core_notice_cof_item_move_trash
            CurrentOutfitItemAction.COPY -> R.string.core_notice_cof_item_copy
            CurrentOutfitItemAction.CREATE_LINK -> R.string.core_notice_cof_item_create_link
            CurrentOutfitItemAction.DELETE -> R.string.core_notice_cof_item_delete
        },
    )

    is SessionNoticeReason.EditableInventoryItemError -> LocalizedStringSpec(
        when (issue) {
            EditableInventoryItemIssue.LINK_TARGET_NOT_LOADED -> R.string.core_notice_editable_link_not_loaded
            EditableInventoryItemIssue.LIBRARY_READ_ONLY -> R.string.core_notice_editable_library_read_only
            EditableInventoryItemIssue.IN_TRASH -> R.string.core_notice_editable_in_trash
            EditableInventoryItemIssue.NO_MODIFY -> R.string.core_notice_editable_no_modify
        },
    )

    SessionNoticeReason.DestinationFolderNotFound ->
        LocalizedStringSpec(R.string.core_notice_destination_folder_not_found)

    SessionNoticeReason.CannotPlaceInLibrary ->
        LocalizedStringSpec(R.string.core_notice_cannot_place_in_library)

    SessionNoticeReason.CannotPlaceInCurrentOutfit ->
        LocalizedStringSpec(R.string.core_notice_cannot_place_in_cof)

    SessionNoticeReason.UseMoveToTrashForTrash ->
        LocalizedStringSpec(R.string.core_notice_use_move_to_trash)

    is SessionNoticeReason.CannotMoveFolderIntoSelf -> {
        val clean = folderName?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.core_notice_cannot_move_folder_into_self_named, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.core_notice_cannot_move_folder_into_self)
        }
    }

    is SessionNoticeReason.ItemInTrashBeforeAction -> LocalizedStringSpec(
        when (action) {
            TrashBlockedAction.COPY -> R.string.core_notice_item_in_trash_copy
            TrashBlockedAction.CREATE_LINK -> R.string.core_notice_item_in_trash_link
            TrashBlockedAction.WEAR -> R.string.core_notice_item_in_trash_wear
            TrashBlockedAction.ATTACH -> R.string.core_notice_item_in_trash_attach
            TrashBlockedAction.REZ -> R.string.core_notice_item_in_trash_rez
            TrashBlockedAction.ACTIVATE_GESTURE -> R.string.core_notice_item_in_trash_activate_gesture
            TrashBlockedAction.PLAY_GESTURE -> R.string.core_notice_item_in_trash_play_gesture
        },
        listOf(itemName),
    )

    is SessionNoticeReason.CannotCopyInventoryLink ->
        LocalizedStringSpec(R.string.core_notice_cannot_copy_link, listOf(itemName))

    is SessionNoticeReason.NoCopyPermission ->
        LocalizedStringSpec(R.string.core_notice_no_copy_permission, listOf(itemName))

    is SessionNoticeReason.NoTransferPermissionForObjectDrop ->
        LocalizedStringSpec(R.string.core_notice_no_transfer_object_drop, listOf(itemName))

    is SessionNoticeReason.InventoryMutationFailed -> LocalizedStringSpec(
        when (operation) {
            InventoryMutationOp.PIN_FAVORITE -> R.string.core_notice_inv_pin_favorite_failed
            InventoryMutationOp.UNPIN_FAVORITE -> R.string.core_notice_inv_unpin_favorite_failed
            InventoryMutationOp.CREATE_FOLDER -> R.string.core_notice_inv_create_folder_failed
            InventoryMutationOp.RENAME_FOLDER -> R.string.core_notice_inv_rename_folder_failed
            InventoryMutationOp.MOVE_FOLDER -> R.string.core_notice_inv_move_folder_failed
            InventoryMutationOp.DELETE_FOLDER -> R.string.core_notice_inv_delete_folder_failed
            InventoryMutationOp.RENAME_ITEM -> R.string.core_notice_inv_rename_item_failed
            InventoryMutationOp.MOVE_ITEM -> R.string.core_notice_inv_move_item_failed
            InventoryMutationOp.COPY_ITEM -> R.string.core_notice_inv_copy_item_failed
            InventoryMutationOp.DELETE_ITEM -> R.string.core_notice_inv_delete_item_failed
            InventoryMutationOp.EMPTY_FOLDER -> R.string.core_notice_inv_empty_folder_failed
            InventoryMutationOp.REMOVE_OUTFIT_ITEM -> R.string.core_notice_inv_remove_outfit_item_failed
            InventoryMutationOp.UPDATE_ITEM_PERMISSIONS -> R.string.core_notice_inv_update_item_permissions_failed
        },
    )

    SessionNoticeReason.PersonalInventoryNotReady ->
        LocalizedStringSpec(R.string.core_notice_personal_inventory_not_ready)

    SessionNoticeReason.InventoryRootUnavailable ->
        LocalizedStringSpec(R.string.core_notice_inventory_root_unavailable)

    is SessionNoticeReason.CopyToMyInventoryFailed ->
        LocalizedStringSpec(R.string.core_notice_copy_to_my_inventory_failed, listOf(itemName))

    is SessionNoticeReason.CopySkippedItems ->
        LocalizedPluralSpec(R.plurals.core_notice_copy_skipped_items, count, listOf(count, sourceName))

    is SessionNoticeReason.CreatePersonalFolderFailed ->
        LocalizedStringSpec(R.string.core_notice_create_personal_folder_failed, listOf(folderName))

    is SessionNoticeReason.ItemCannotBeRezzed ->
        LocalizedStringSpec(R.string.core_notice_item_cannot_be_rezzed, listOf(itemName))

    is SessionNoticeReason.RezLinkOpenOriginalFolderFirst ->
        LocalizedStringSpec(R.string.core_notice_rez_link_open_original, listOf(itemName))

    is SessionNoticeReason.ItemAlreadyBeingRezzed ->
        LocalizedStringSpec(R.string.core_notice_item_already_rezzing, listOf(itemName))

    is SessionNoticeReason.RestoreToWorldNoCopyBlocked ->
        LocalizedStringSpec(R.string.world_inventory_restore_no_copy_blocked, listOf(itemName))

    SessionNoticeReason.OutfitOperationInProgress ->
        LocalizedStringSpec(R.string.core_notice_outfit_op_in_progress)

    is SessionNoticeReason.BrokenOutfitLinksSkipped ->
        LocalizedPluralSpec(R.plurals.core_notice_broken_outfit_links_skipped, count, listOf(count))

    is SessionNoticeReason.LibraryOutfitItemsSkipped ->
        LocalizedPluralSpec(R.plurals.core_notice_library_outfit_items_skipped, count, listOf(count))

    is SessionNoticeReason.LinkedItemLoadFailed ->
        LocalizedStringSpec(R.string.core_notice_linked_item_load_failed, listOf(itemName))

    SessionNoticeReason.WearablesSyncingFromServer ->
        LocalizedStringSpec(R.string.core_notice_wearables_syncing)

    is SessionNoticeReason.MaxWornWearablesExceeded ->
        LocalizedStringSpec(R.string.core_notice_max_worn_wearables, listOf(maxWearables))

    is SessionNoticeReason.CannotRemoveRequiredBodyPart -> {
        val type = wearableType
        if (type != null) {
            LocalizedStringSpec(
                R.string.core_notice_cannot_remove_required_body_part_named,
                listOf(LocalizedStringSpec(type.labelRes())),
            )
        } else {
            LocalizedStringSpec(R.string.core_notice_cannot_remove_required_body_part)
        }
    }

    is SessionNoticeReason.CurrentOutfitFolderActionDisallowed -> LocalizedStringSpec(
        when (action) {
            OutfitFolderAction.WEAR -> R.string.core_notice_cof_folder_cannot_wear
            OutfitFolderAction.REMOVE -> R.string.core_notice_cof_folder_cannot_remove
            OutfitFolderAction.UPDATE -> R.string.core_notice_cof_folder_cannot_update
        },
    )

    is SessionNoticeReason.FolderInTrashBeforeOutfitAction -> LocalizedStringSpec(
        when (action) {
            OutfitFolderAction.WEAR -> R.string.core_notice_trash_folder_cannot_wear
            OutfitFolderAction.REMOVE -> R.string.core_notice_trash_folder_cannot_remove
            OutfitFolderAction.UPDATE -> R.string.core_notice_trash_folder_cannot_update
        },
    )

    is SessionNoticeReason.OutfitFolderLoadFailed ->
        LocalizedStringSpec(R.string.core_notice_outfit_folder_load_failed)

    SessionNoticeReason.CofLoadFailedBeforeSave ->
        LocalizedStringSpec(R.string.core_notice_cof_load_before_save_failed)

    SessionNoticeReason.CofLoadFailedBeforeUpdate ->
        LocalizedStringSpec(R.string.core_notice_cof_load_before_update_failed)

    is SessionNoticeReason.CreateOutfitFolderFailed ->
        LocalizedStringSpec(R.string.core_notice_create_outfit_folder_failed, listOf(outfitName))

    is SessionNoticeReason.SaveOutfitAllLinksFailed ->
        LocalizedPluralSpec(R.plurals.core_notice_save_outfit_all_links_failed, linkCount, listOf(outfitName, linkCount))

    is SessionNoticeReason.SaveOutfitPartiallySaved ->
        LocalizedPluralSpec(R.plurals.core_notice_save_outfit_partial, savedCount, listOf(outfitName, savedCount, failedCount))

    is SessionNoticeReason.UpdateOutfitPartiallyUpdated ->
        LocalizedPluralSpec(R.plurals.core_notice_update_outfit_partial, savedCount, listOf(savedCount, failedCount))

    is SessionNoticeReason.UpdateOutfitLinksFailed ->
        LocalizedStringSpec(R.string.core_notice_update_outfit_links_failed)

    is SessionNoticeReason.UpdateOutfitLayerOrderFailed ->
        LocalizedStringSpec(R.string.core_notice_update_outfit_layer_order_failed)

    is SessionNoticeReason.RemoveStaleOutfitLinksFailed ->
        LocalizedStringSpec(R.string.core_notice_remove_stale_outfit_links_failed)

    SessionNoticeReason.SomeStaleOutfitLinksNotRemoved ->
        LocalizedStringSpec(R.string.core_notice_some_stale_outfit_links_failed)

    is SessionNoticeReason.OutfitUpdatedRefreshFailed ->
        LocalizedStringSpec(R.string.core_notice_outfit_updated_refresh_failed, listOf(folderName))

    is SessionNoticeReason.SaveShapeFailed -> LocalizedStringSpec(
        if (isNewShape) R.string.core_notice_save_new_shape_failed else R.string.core_notice_save_shape_failed,
    )

    is SessionNoticeReason.CofSyncFailed -> LocalizedStringSpec(
        when (kind) {
            CofSyncFailureKind.SAVE_LINK -> R.string.core_notice_cof_sync_save_link_failed
            CofSyncFailureKind.REFRESH_AFTER_CREATE -> R.string.core_notice_cof_sync_refresh_failed
            CofSyncFailureKind.SAVE_LAYER_ORDER -> R.string.core_notice_cof_sync_layer_order_failed
            CofSyncFailureKind.LOAD_BEFORE_UPDATE -> R.string.core_notice_cof_sync_load_failed
            CofSyncFailureKind.DELETE_LINK -> R.string.core_notice_cof_sync_delete_link_failed
        },
    )

    SessionNoticeReason.GesturesDisabled ->
        LocalizedStringSpec(R.string.core_notice_gestures_disabled)

    is SessionNoticeReason.Generic ->
        LocalizedStringSpec(R.string.core_notice_generic_detail, listOf(detail))
}

internal fun SessionNoticeReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun SessionNoticeReason.formatLocalized(): String = toSpec().resolveComposable()
