package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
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
private fun InvalidObjectSaleReason.toSpec(): LocalizedStringSpec = when (this) {
    InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE ->
        LocalizedStringSpec(UiComponentsR.string.core_buy_object_invalid_sale)
}

fun InvalidObjectSaleReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun InvalidObjectSaleReason.formatLocalized(): String = toSpec().resolveComposable()

fun BuyObjectResult.InvalidSale.formatLocalized(context: Context): String = saleReason.formatLocalized(context)

@Composable
fun BuyObjectResult.InvalidSale.formatLocalized(): String = saleReason.formatLocalized()

private fun TerrainRawXferFailure.toSpec(): LocalizedMessageSpec = when (this) {
    TerrainRawXferFailure.DownloadInitiateTimeout ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_admin_terrain_xfer_download_init_timeout)

    TerrainRawXferFailure.DownloadPacketTimeout ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_admin_terrain_xfer_download_packet_timeout)

    TerrainRawXferFailure.UploadTimeout ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_admin_terrain_xfer_upload_timeout)

    is TerrainRawXferFailure.InvalidFileSize ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.settings_estate_admin_terrain_xfer_invalid_file_size,
            quantity = actualBytes,
            args = listOf(expectedBytes, actualBytes),
        )

    TerrainRawXferFailure.TruncatedHeaderPacket ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_admin_terrain_xfer_truncated_header_packet)

    is TerrainRawXferFailure.DownloadSizeExceeded -> {
        val bytes = declaredBytes
        if (bytes != null) {
            LocalizedPluralSpec(
                UiComponentsR.plurals.settings_estate_admin_terrain_xfer_download_size_exceeded_bytes,
                quantity = bytes,
                args = listOf(bytes),
            )
        } else {
            LocalizedStringSpec(UiComponentsR.string.settings_estate_admin_terrain_xfer_download_size_exceeded)
        }
    }

    is TerrainRawXferFailure.SimulatorAbortedDownload ->
        LocalizedStringSpec(
            UiComponentsR.string.settings_estate_admin_terrain_xfer_simulator_aborted_download,
            listOf(abortCode),
        )

    is TerrainRawXferFailure.SimulatorAbortedUpload ->
        LocalizedStringSpec(
            UiComponentsR.string.settings_estate_admin_terrain_xfer_simulator_aborted_upload,
            listOf(abortCode),
        )

    TerrainRawXferFailure.SessionDisconnected ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_admin_terrain_xfer_session_disconnected)

    is TerrainRawXferFailure.UploadPacketStalled ->
        LocalizedStringSpec(
            UiComponentsR.string.settings_estate_admin_terrain_xfer_upload_packet_stalled,
            listOf(packetNumber),
        )
}

fun TerrainRawXferFailure.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun TerrainRawXferFailure.formatLocalized(): String = toSpec().resolveComposable()

fun TerrainRawXferException.formatLocalized(context: Context): String = failure.formatLocalized(context)

@Composable
fun TerrainRawXferException.formatLocalized(): String = failure.formatLocalized()

private fun StudioPlanRezInterruptionReason.toSpec(): LocalizedMessageSpec = when (this) {
    is StudioPlanRezInterruptionReason.DisconnectedBeforeTextureUpload ->
        LocalizedStringSpec(
            UiComponentsR.string.world_build_rez_studio_plan_interrupted_before_texture_upload,
            listOf(textureIndex, totalTextures),
        )

    is StudioPlanRezInterruptionReason.DisconnectedBeforeMaterialUpload ->
        LocalizedStringSpec(
            UiComponentsR.string.world_build_rez_studio_plan_interrupted_before_material_upload,
            listOf(materialIndex, totalMaterials),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_interrupted_after_prims,
            totalPrims,
            listOf(rezzedCount, totalPrims),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate ->
        LocalizedStringSpec(
            UiComponentsR.string.world_build_rez_studio_plan_interrupted_awaiting_object_update,
            listOf(primName),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim ->
        LocalizedStringSpec(
            UiComponentsR.string.world_build_rez_studio_plan_interrupted_after_prim,
            listOf(primName),
        )

    is StudioPlanRezInterruptionReason.DisconnectedBeforeLinking ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_interrupted_before_linking,
            rezzedCount,
            listOf(rezzedCount),
        )

    StudioPlanRezInterruptionReason.ConnectionLost ->
        LocalizedStringSpec(UiComponentsR.string.world_build_rez_studio_plan_interrupted_connection_lost)
}

fun StudioPlanRezInterruptionReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun StudioPlanRezInterruptionReason.formatLocalized(): String = toSpec().resolveComposable()

fun StudioPlanRezOutcome.Interrupted.formatLocalized(context: Context): String = interruptionReason.formatLocalized(context)

@Composable
fun StudioPlanRezOutcome.Interrupted.formatLocalized(): String = interruptionReason.formatLocalized()

private fun StudioPlanCompatibilityWarning.toSpec(): LocalizedPluralSpec = when (kind) {
    StudioPlanCompatibilityWarningKind.HOVER_TEXT ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_hover_text,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.PARTICLES ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_particles,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.TEXTURE_ANIMATION ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_texture_anim,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.SCULPT_ASSET ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_sculpt,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.STAGED_CONTENTS ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_staged_contents,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.MISSING_MODIFY_MATERIAL_PARAMS_CAPABILITY ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_missing_pbr_cap,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.MISSING_RENDER_MATERIALS_CAPABILITY ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_missing_legacy_mat_cap,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )

    StudioPlanCompatibilityWarningKind.MISSING_OBJECT_MEDIA_CAPABILITY ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_missing_media_cap,
            affectedPrimCount,
            listOf(affectedPrimCount),
        )
}

fun StudioPlanCompatibilityWarning.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun StudioPlanCompatibilityWarning.formatLocalized(): String = toSpec().resolveComposable()

private fun StudioPlanRezFailureReason.toSpec(): LocalizedMessageSpec = when (this) {
    is StudioPlanRezFailureReason.MissingBundledAssetPayload -> {
        val missingCount = missingTextureIds.size + missingMaterialIds.size
        LocalizedPluralSpec(UiComponentsR.plurals.world_build_rez_studio_plan_failed_missing_asset_payload, missingCount)
    }

    is StudioPlanRezFailureReason.RezBlockedBySession ->
        LocalizedStringSpec(
            UiComponentsR.string.world_build_rez_studio_plan_failed_blocked_by_session,
            listOf(primName),
        )

    is StudioPlanRezFailureReason.ObjectUpdateTimedOut ->
        LocalizedStringSpec(
            UiComponentsR.string.world_build_rez_studio_plan_failed_object_update_timeout,
            listOf(primName),
        )

    StudioPlanRezFailureReason.UnexpectedError ->
        LocalizedStringSpec(UiComponentsR.string.world_build_rez_studio_plan_failed_unexpected)
}

fun StudioPlanRezFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun StudioPlanRezFailureReason.formatLocalized(): String = toSpec().resolveComposable()

fun StudioPlanRezOutcome.Failed.formatLocalized(context: Context): String {
    val err = cause
    return if (failureReason == StudioPlanRezFailureReason.UnexpectedError && err != null) {
        err.toUserFacingError(
            context = context,
            fallbackResId = UiComponentsR.string.world_build_rez_studio_plan_failed_unexpected,
            logTag = "StudioPlanRezzer",
        )
    } else {
        failureReason.formatLocalized(context)
    }
}

@Composable
fun StudioPlanRezOutcome.Failed.formatLocalized(): String {
    val err = cause
    return if (failureReason == StudioPlanRezFailureReason.UnexpectedError && err != null) {
        err.toUserFacingError(fallbackResId = UiComponentsR.string.world_build_rez_studio_plan_failed_unexpected)
    } else {
        failureReason.formatLocalized()
    }
}

@StringRes
fun GroupModerationFailureReason.toStringResId(): Int = when (this) {
    GroupModerationFailureReason.NOT_CONNECTED -> UiComponentsR.string.social_chat_group_moderation_not_connected
    GroupModerationFailureReason.INVALID_TARGET -> UiComponentsR.string.social_chat_group_moderation_invalid_target
    GroupModerationFailureReason.SELF_MUTE_NOT_ALLOWED -> UiComponentsR.string.social_chat_group_moderation_self_mute_not_allowed
    GroupModerationFailureReason.CAPABILITY_UNAVAILABLE -> UiComponentsR.string.social_chat_group_moderation_capability_unavailable
    GroupModerationFailureReason.SIMULATOR_REJECTED -> UiComponentsR.string.social_chat_group_moderation_simulator_rejected
}

fun GroupModerationFailureReason.formatLocalized(context: Context): String = context.getString(toStringResId())

@Composable
fun GroupModerationFailureReason.formatLocalized(): String = stringResource(toStringResId())
