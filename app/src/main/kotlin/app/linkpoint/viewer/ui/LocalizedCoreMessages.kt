package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.RecoveryErrorCode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale

private data class LocalizedStringSpec(
    @param:StringRes val resId: Int,
    val args: List<Any> = emptyList(),
)

private fun LocalizedStringSpec.resolve(context: Context): String = if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args.toTypedArray())

@Composable
private fun LocalizedStringSpec.resolveComposable(): String = if (args.isEmpty()) stringResource(resId) else stringResource(resId, *args.toTypedArray())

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

private fun SessionNoticeReason.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    SessionNoticeReason.RlvaEnvironmentRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_environment_restricted)

    SessionNoticeReason.RlvaPublicChatRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_public_chat_restricted)

    SessionNoticeReason.RlvaTeleportLocationRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_location_restricted)

    SessionNoticeReason.RlvaTeleportHomeRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_home_restricted)

    SessionNoticeReason.RlvaTeleportSeatedRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_seated_restricted)

    SessionNoticeReason.RlvaTeleportLureRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_teleport_lure_restricted)

    SessionNoticeReason.RlvaFlyingRestricted ->
        LocalizedStringSpec(R.string.core_notice_rlva_flying_restricted)

    is SessionNoticeReason.RlvaTouchDistanceExceeded ->
        LocalizedStringSpec(
            R.string.core_notice_rlva_touch_distance_exceeded,
            listOf(LocaleFormatters.formatMeters(maxMeters, locale = locale)),
        )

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

    SessionNoticeReason.StandUpBeforeFlying ->
        LocalizedStringSpec(R.string.core_notice_stand_up_before_flying)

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

    is SessionNoticeReason.Generic ->
        LocalizedStringSpec(R.string.core_notice_generic_detail, listOf(detail))
}

internal fun SessionNoticeReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun SessionNoticeReason.formatLocalized(): String = toSpec().resolveComposable()

private fun UploadValidationIssue.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    is UploadValidationIssue.SoundUnsupportedSampleRate ->
        LocalizedStringSpec(
            R.string.upload_validation_sound_sample_rate,
            listOf(LocaleFormatters.formatInteger(sampleRateHz, locale = locale)),
        )

    UploadValidationIssue.SoundZeroDuration ->
        LocalizedStringSpec(R.string.upload_validation_sound_zero_duration)

    is UploadValidationIssue.SoundTooLong ->
        LocalizedStringSpec(
            R.string.upload_validation_sound_too_long,
            listOf(LocaleFormatters.formatDurationSeconds(durationSec, decimals = 1, locale = locale)),
        )

    is UploadValidationIssue.SoundInvalidOgg -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.upload_validation_sound_invalid_ogg_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.upload_validation_sound_invalid_ogg)
        }
    }

    is UploadValidationIssue.SoundNonPcmWav ->
        LocalizedStringSpec(R.string.upload_validation_sound_non_pcm_wav, listOf(audioFormat))

    UploadValidationIssue.SoundUnrecognizedHeader ->
        LocalizedStringSpec(R.string.upload_validation_sound_unrecognized_header)

    is UploadValidationIssue.AnimationBvhEncodeFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.upload_validation_anim_bvh_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.upload_validation_anim_bvh_failed)
        }
    }

    UploadValidationIssue.AnimationInvalidBinaryHeader ->
        LocalizedStringSpec(R.string.upload_validation_anim_invalid_binary)

    UploadValidationIssue.AnimationTooSmall ->
        LocalizedStringSpec(R.string.upload_validation_anim_too_small)

    is UploadValidationIssue.Custom ->
        LocalizedStringSpec(R.string.core_notice_generic_detail, listOf(detail))
}

internal fun UploadValidationIssue.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun UploadValidationIssue.formatLocalized(): String = toSpec().resolveComposable()

private fun UploadQuoteFailureReason.toSpec(): LocalizedStringSpec = when (this) {
    is UploadQuoteFailureReason.QuoteFetchFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.upload_quote_fetch_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.upload_quote_fetch_failed)
        }
    }

    is UploadQuoteFailureReason.QuoteExpired -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.upload_quote_expired_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.upload_quote_expired)
        }
    }

    is UploadQuoteFailureReason.UploadFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(R.string.upload_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(R.string.upload_failed_generic)
        }
    }
}

internal fun UploadQuoteFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun UploadQuoteFailureReason.formatLocalized(): String = toSpec().resolveComposable()

@StringRes
internal fun UploadAssetKind.shortLabelRes(): Int = when (this) {
    UploadAssetKind.MESH -> R.string.upload_kind_mesh_short
    UploadAssetKind.IMAGE -> R.string.upload_kind_image_short
    UploadAssetKind.ANIMATION -> R.string.upload_kind_animation_short
    UploadAssetKind.SOUND -> R.string.upload_kind_sound_short
    UploadAssetKind.MATERIAL -> R.string.upload_kind_material_short
    UploadAssetKind.TEXT -> R.string.upload_kind_text_short
}

@StringRes
internal fun UploadAssetKind.titleRes(): Int = when (this) {
    UploadAssetKind.MESH -> R.string.upload_kind_mesh_title
    UploadAssetKind.IMAGE -> R.string.upload_kind_image_title
    UploadAssetKind.ANIMATION -> R.string.upload_kind_animation_title
    UploadAssetKind.SOUND -> R.string.upload_kind_sound_title
    UploadAssetKind.MATERIAL -> R.string.upload_kind_material_title
    UploadAssetKind.TEXT -> R.string.upload_kind_text_title
}

@StringRes
internal fun UploadAssetKind.hintRes(): Int = when (this) {
    UploadAssetKind.MESH -> R.string.upload_kind_mesh_hint
    UploadAssetKind.IMAGE -> R.string.upload_kind_image_hint
    UploadAssetKind.ANIMATION -> R.string.upload_kind_animation_hint
    UploadAssetKind.SOUND -> R.string.upload_kind_sound_hint
    UploadAssetKind.MATERIAL -> R.string.upload_kind_material_hint
    UploadAssetKind.TEXT -> R.string.upload_kind_text_hint
}

@StringRes
internal fun UploadAssetKind.defaultFolderLabelRes(): Int = when (this) {
    UploadAssetKind.MESH -> R.string.upload_kind_mesh_folder
    UploadAssetKind.IMAGE -> R.string.upload_kind_image_folder
    UploadAssetKind.ANIMATION -> R.string.upload_kind_animation_folder
    UploadAssetKind.SOUND -> R.string.upload_kind_sound_folder
    UploadAssetKind.MATERIAL -> R.string.upload_kind_material_folder
    UploadAssetKind.TEXT -> R.string.upload_kind_text_folder
}

internal fun UploadAssetKind.shortLabelLocalized(context: Context): String = context.getString(shortLabelRes())

@Composable
internal fun UploadAssetKind.shortLabelLocalized(): String = stringResource(shortLabelRes())

internal fun UploadAssetKind.titleLocalized(context: Context): String = context.getString(titleRes())

@Composable
internal fun UploadAssetKind.titleLocalized(): String = stringResource(titleRes())

internal fun UploadAssetKind.hintLocalized(context: Context): String = context.getString(hintRes())

@Composable
internal fun UploadAssetKind.hintLocalized(): String = stringResource(hintRes())

internal fun UploadAssetKind.defaultFolderLabelLocalized(context: Context): String = context.getString(defaultFolderLabelRes())

@Composable
internal fun UploadAssetKind.defaultFolderLabelLocalized(): String = stringResource(defaultFolderLabelRes())

internal fun AutoReconnectState.formatStatusLocalized(context: Context): String? = when (this) {
    is AutoReconnectState.WaitingForNetwork ->
        context.getString(R.string.error_recovery_waiting_network)

    is AutoReconnectState.Scheduled ->
        context.getString(R.string.error_recovery_reconnecting_attempt, attempt, maxAttempts)

    is AutoReconnectState.Attempting ->
        context.getString(R.string.error_recovery_reconnecting_attempt, attempt, maxAttempts)

    AutoReconnectState.Idle, is AutoReconnectState.Exhausted -> null
}
