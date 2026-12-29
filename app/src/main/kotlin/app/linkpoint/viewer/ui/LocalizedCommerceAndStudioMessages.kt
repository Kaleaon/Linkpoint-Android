package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.AccountMaturityError
import app.linkpoint.core.model.BuyObjectResult
import app.linkpoint.core.model.GroupModerationFailureReason
import app.linkpoint.core.model.InvalidObjectSaleReason
import app.linkpoint.core.net.TerrainRawXferException
import app.linkpoint.core.net.TerrainRawXferFailure
import app.linkpoint.core.scene.StudioPlanCompatibilityWarning
import app.linkpoint.core.scene.StudioPlanCompatibilityWarningKind
import app.linkpoint.core.scene.StudioPlanRezFailureReason
import app.linkpoint.core.scene.StudioPlanRezInterruptionReason
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.tools.LovenseError
import app.linkpoint.viewer.R

private fun InvalidObjectSaleReason.toSpec(): LocalizedStringSpec = when (this) {
    InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE ->
        LocalizedStringSpec(R.string.core_buy_object_invalid_sale)
}

internal fun InvalidObjectSaleReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun InvalidObjectSaleReason.formatLocalized(): String = toSpec().resolveComposable()

internal fun BuyObjectResult.InvalidSale.formatLocalized(context: Context): String = saleReason.formatLocalized(context)

@Composable
internal fun BuyObjectResult.InvalidSale.formatLocalized(): String = saleReason.formatLocalized()

private fun TerrainRawXferFailure.toSpec(): LocalizedMessageSpec = when (this) {
    TerrainRawXferFailure.DownloadInitiateTimeout ->
        LocalizedStringSpec(R.string.settings_estate_admin_terrain_xfer_download_init_timeout)

    TerrainRawXferFailure.DownloadPacketTimeout ->
        LocalizedStringSpec(R.string.settings_estate_admin_terrain_xfer_download_packet_timeout)

    TerrainRawXferFailure.UploadTimeout ->
        LocalizedStringSpec(R.string.settings_estate_admin_terrain_xfer_upload_timeout)

    is TerrainRawXferFailure.InvalidFileSize ->
        LocalizedPluralSpec(
            R.plurals.settings_estate_admin_terrain_xfer_invalid_file_size,
            quantity = actualBytes,
            args = listOf(expectedBytes, actualBytes),
        )

    TerrainRawXferFailure.TruncatedHeaderPacket ->
        LocalizedStringSpec(R.string.settings_estate_admin_terrain_xfer_truncated_header_packet)

    is TerrainRawXferFailure.DownloadSizeExceeded -> {
        val bytes = declaredBytes
        if (bytes != null) {
            LocalizedPluralSpec(
                R.plurals.settings_estate_admin_terrain_xfer_download_size_exceeded_bytes,
                quantity = bytes,
                args = listOf(bytes),
            )
        } else {
            LocalizedStringSpec(R.string.settings_estate_admin_terrain_xfer_download_size_exceeded)
        }
    }

    is TerrainRawXferFailure.SimulatorAbortedDownload ->
        LocalizedStringSpec(
            R.string.settings_estate_admin_terrain_xfer_simulator_aborted_download,
            listOf(abortCode),
        )

    is TerrainRawXferFailure.SimulatorAbortedUpload ->
        LocalizedStringSpec(
            R.string.settings_estate_admin_terrain_xfer_simulator_aborted_upload,
            listOf(abortCode),
        )

    TerrainRawXferFailure.SessionDisconnected ->
        LocalizedStringSpec(R.string.settings_estate_admin_terrain_xfer_session_disconnected)

    is TerrainRawXferFailure.UploadPacketStalled ->
        LocalizedStringSpec(
            R.string.settings_estate_admin_terrain_xfer_upload_packet_stalled,
            listOf(packetNumber),
        )
}

internal fun TerrainRawXferFailure.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun TerrainRawXferFailure.formatLocalized(): String = toSpec().resolveComposable()

internal fun TerrainRawXferException.formatLocalized(context: Context): String = failure.formatLocalized(context)

@Composable
internal fun TerrainRawXferException.formatLocalized(): String = failure.formatLocalized()

private fun StudioPlanRezInterruptionReason.toSpec(): LocalizedMessageSpec = when (this) {
    is StudioPlanRezInterruptionReason.DisconnectedBeforeTextureUpload ->
        LocalizedStringSpec(
            R.string.world_build_rez_studio_plan_interrupted_before_texture_upload,
            listOf(textureIndex, totalTextures),
        )

    is StudioPlanRezInterruptionReason.DisconnectedBeforeMaterialUpload ->
        LocalizedStringSpec(
            R.string.world_build_rez_studio_plan_interrupted_before_material_upload,
            listOf(materialIndex, totalMaterials),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_interrupted_after_prims,
            totalPrims,
            listOf(rezzedCount, totalPrims),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate ->
        LocalizedStringSpec(
            R.string.world_build_rez_studio_plan_interrupted_awaiting_object_update,
            listOf(primName),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim ->
        LocalizedStringSpec(
            R.string.world_build_rez_studio_plan_interrupted_after_prim,
            listOf(primName),
        )

    is StudioPlanRezInterruptionReason.DisconnectedBeforeLinking ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_interrupted_before_linking,
            rezzedCount,
            listOf(rezzedCount),
        )

    StudioPlanRezInterruptionReason.ConnectionLost ->
        LocalizedStringSpec(R.string.world_build_rez_studio_plan_interrupted_connection_lost)
}

internal fun StudioPlanRezInterruptionReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun StudioPlanRezInterruptionReason.formatLocalized(): String = toSpec().resolveComposable()

internal fun StudioPlanRezOutcome.Interrupted.formatLocalized(context: Context): String = interruptionReason.formatLocalized(context)

@Composable
internal fun StudioPlanRezOutcome.Interrupted.formatLocalized(): String = interruptionReason.formatLocalized()

private fun StudioPlanCompatibilityWarning.toSpec(): LocalizedPluralSpec = when (kind) {
    StudioPlanCompatibilityWarningKind.HOVER_TEXT ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_compat_hover_text,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.PARTICLES ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_compat_particles,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.TEXTURE_ANIMATION ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_compat_texture_anim,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.SCULPT_ASSET ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_compat_sculpt,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.STAGED_CONTENTS ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_compat_staged_contents,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.MISSING_MODIFY_MATERIAL_PARAMS_CAPABILITY ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_compat_missing_pbr_cap,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.MISSING_RENDER_MATERIALS_CAPABILITY ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_compat_missing_legacy_mat_cap,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.MISSING_OBJECT_MEDIA_CAPABILITY ->
        LocalizedPluralSpec(
            R.plurals.world_build_rez_studio_plan_compat_missing_media_cap,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )
}

internal fun StudioPlanCompatibilityWarning.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun StudioPlanCompatibilityWarning.formatLocalized(): String = toSpec().resolveComposable()

private fun StudioPlanRezFailureReason.toSpec(): LocalizedMessageSpec = when (this) {
    is StudioPlanRezFailureReason.MissingBundledAssetPayload -> {
        val missingCount = missingTextureIds.size + missingMaterialIds.size
        LocalizedPluralSpec(R.plurals.world_build_rez_studio_plan_failed_missing_asset_payload, missingCount)
    }

    is StudioPlanRezFailureReason.RezBlockedBySession ->
        LocalizedStringSpec(
            R.string.world_build_rez_studio_plan_failed_blocked_by_session,
            listOf(primName),
        )

    is StudioPlanRezFailureReason.ObjectUpdateTimedOut ->
        LocalizedStringSpec(
            R.string.world_build_rez_studio_plan_failed_object_update_timeout,
            listOf(primName),
        )

    StudioPlanRezFailureReason.UnexpectedError ->
        LocalizedStringSpec(R.string.world_build_rez_studio_plan_failed_unexpected)
}

internal fun StudioPlanRezFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun StudioPlanRezFailureReason.formatLocalized(): String = toSpec().resolveComposable()

internal fun StudioPlanRezOutcome.Failed.formatLocalized(context: Context): String {
    val err = cause
    return if (failureReason == StudioPlanRezFailureReason.UnexpectedError && err != null) {
        err.toUserFacingError(
            context = context,
            fallbackResId = R.string.world_build_rez_studio_plan_failed_unexpected,
            logTag = "StudioPlanRezzer",
        )
    } else {
        failureReason.formatLocalized(context)
    }
}

@Composable
internal fun StudioPlanRezOutcome.Failed.formatLocalized(): String {
    val err = cause
    return if (failureReason == StudioPlanRezFailureReason.UnexpectedError && err != null) {
        err.toUserFacingError(fallbackResId = R.string.world_build_rez_studio_plan_failed_unexpected)
    } else {
        failureReason.formatLocalized()
    }
}

@StringRes
internal fun GroupModerationFailureReason.toStringResId(): Int = when (this) {
    GroupModerationFailureReason.NOT_CONNECTED -> R.string.social_chat_group_moderation_not_connected
    GroupModerationFailureReason.INVALID_TARGET -> R.string.social_chat_group_moderation_invalid_target
    GroupModerationFailureReason.SELF_MUTE_NOT_ALLOWED -> R.string.social_chat_group_moderation_self_mute_not_allowed
    GroupModerationFailureReason.CAPABILITY_UNAVAILABLE -> R.string.social_chat_group_moderation_capability_unavailable
    GroupModerationFailureReason.SIMULATOR_REJECTED -> R.string.social_chat_group_moderation_simulator_rejected
}

internal fun GroupModerationFailureReason.formatLocalized(context: Context): String = context.getString(toStringResId())

@Composable
internal fun GroupModerationFailureReason.formatLocalized(): String = stringResource(toStringResId())

private fun AccountMaturityError.toSpec(): LocalizedStringSpec = when (this) {
    AccountMaturityError.Disconnected ->
        LocalizedStringSpec(R.string.settings_maturity_error_disconnected)

    AccountMaturityError.MissingGridLimit ->
        LocalizedStringSpec(R.string.settings_maturity_error_missing_grid_limit)

    is AccountMaturityError.ExceedsEligibility ->
        LocalizedStringSpec(
            R.string.settings_maturity_error_exceeds_eligibility,
            listOf(
                LocalizedStringSpec(requested.labelRes()),
                LocalizedStringSpec(maxAllowed.labelRes()),
            ),
        )

    AccountMaturityError.UnsupportedCapabilities ->
        LocalizedStringSpec(R.string.settings_maturity_error_unsupported_capabilities)

    is AccountMaturityError.HttpRejected ->
        LocalizedStringSpec(R.string.settings_maturity_error_http_rejected, listOf(statusCode))

    is AccountMaturityError.UpdateFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_maturity_error_update_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_maturity_error_update_failed)
        }
    }
}

internal fun AccountMaturityError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun AccountMaturityError.formatLocalized(): String = toSpec().resolveComposable()

private fun LovenseError.toSpec(): LocalizedStringSpec = when (this) {
    LovenseError.Disabled ->
        LocalizedStringSpec(R.string.settings_lovense_error_disabled)

    is LovenseError.CompanionUnreachable -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_lovense_error_companion_unreachable_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_lovense_error_companion_unreachable)
        }
    }

    is LovenseError.HttpStatus ->
        LocalizedStringSpec(R.string.settings_lovense_error_http_status, listOf(statusCode))

    is LovenseError.ApiError -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_lovense_error_api_code_detail, listOf(code, cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_lovense_error_api_code, listOf(code))
        }
    }

    is LovenseError.TestPulseFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_lovense_error_test_pulse_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_lovense_error_test_pulse_failed)
        }
    }

    is LovenseError.CommandFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(R.string.settings_lovense_error_command_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(R.string.settings_lovense_error_command_failed)
        }
    }
}

internal fun LovenseError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun LovenseError.formatLocalized(): String = toSpec().resolveComposable()
