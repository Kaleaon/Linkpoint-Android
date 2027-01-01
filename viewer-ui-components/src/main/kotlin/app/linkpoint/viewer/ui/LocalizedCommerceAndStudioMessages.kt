package app.linkpoint.viewer.ui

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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
private fun InvalidObjectSaleReason.toSpec(): LocalizedStringSpec = when (this) {
    InvalidObjectSaleReason.NOT_VALIDLY_LISTED_FOR_SALE ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_buy_object_invalid_sale", "This object is not validly listed for sale."))
}

fun InvalidObjectSaleReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun InvalidObjectSaleReason.formatLocalized(): String = toSpec().resolveComposable()

fun BuyObjectResult.InvalidSale.formatLocalized(context: Context): String = saleReason.formatLocalized(context)

@Composable
fun BuyObjectResult.InvalidSale.formatLocalized(): String = saleReason.formatLocalized()

private fun TerrainRawXferFailure.toSpec(): LocalizedMessageSpec = when (this) {
    TerrainRawXferFailure.DownloadInitiateTimeout ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_download_init_timeout", "Timed out waiting for the simulator to start the RAW terrain download."))

    TerrainRawXferFailure.DownloadPacketTimeout ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_download_packet_timeout", "Timed out receiving RAW terrain transfer packets from the simulator."))

    TerrainRawXferFailure.UploadTimeout ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_upload_timeout", "Timed out uploading the RAW terrain file to the simulator."))

    is TerrainRawXferFailure.InvalidFileSize ->
        LocalizedPluralSpec(
            ViewerResourceBridge.pluralResByName("settings_estate_admin_terrain_xfer_invalid_file_size", "RAW terrain file must be exactly %1\$d bytes (got %2\$d byte).", "RAW terrain file must be exactly %1\$d bytes (got %2\$d bytes)."),
            quantity = actualBytes,
            args = listOf(expectedBytes, actualBytes),
        )

    TerrainRawXferFailure.TruncatedHeaderPacket ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_truncated_header_packet", "RAW terrain transfer header packet was truncated."))

    is TerrainRawXferFailure.DownloadSizeExceeded -> {
        val bytes = declaredBytes
        if (bytes != null) {
            LocalizedPluralSpec(
                ViewerResourceBridge.pluralResByName("settings_estate_admin_terrain_xfer_download_size_exceeded_bytes", "RAW terrain download exceeded the maximum allowed size (%1\$d byte).", "RAW terrain download exceeded the maximum allowed size (%1\$d bytes)."),
                quantity = bytes,
                args = listOf(bytes),
            )
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_download_size_exceeded", "RAW terrain download exceeded the maximum allowed size."))
        }
    }

    is TerrainRawXferFailure.SimulatorAbortedDownload ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_simulator_aborted_download", "Simulator aborted the RAW terrain download (code %1\$d)."),
            listOf(abortCode),
        )

    is TerrainRawXferFailure.SimulatorAbortedUpload ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_simulator_aborted_upload", "Simulator aborted the RAW terrain upload (code %1\$d)."),
            listOf(abortCode),
        )

    TerrainRawXferFailure.SessionDisconnected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_session_disconnected", "Session disconnected during the RAW terrain transfer."))

    is TerrainRawXferFailure.UploadPacketStalled ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("settings_estate_admin_terrain_xfer_upload_packet_stalled", "RAW terrain upload stalled waiting for confirmation of packet %1\$d."),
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
            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_interrupted_before_texture_upload", "Disconnected before texture upload %1\$d of %2\$d."),
            listOf(textureIndex, totalTextures),
        )

    is StudioPlanRezInterruptionReason.DisconnectedBeforeMaterialUpload ->
        LocalizedStringSpec(
            UiComponentsR.string.world_build_rez_studio_plan_interrupted_before_material_upload,
            listOf(materialIndex, totalMaterials),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims ->
        LocalizedPluralSpec(
            ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_interrupted_after_prims", "Disconnected after rezzing %1\$d of %2\$d prim.", "Disconnected after rezzing %1\$d of %2\$d prims."),
            totalPrims,
            listOf(rezzedCount, totalPrims),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_interrupted_awaiting_object_update", "Disconnected while waiting for simulator ObjectUpdate for \"%1\$s\"."),
            listOf(primName),
        )

    is StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_interrupted_after_prim", "Disconnected after rezzing prim \"%1\$s\"."),
            listOf(primName),
        )

    is StudioPlanRezInterruptionReason.DisconnectedBeforeLinking ->
        LocalizedPluralSpec(
            ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_interrupted_before_linking", "Disconnected before linking %1\$d rezzed prim.", "Disconnected before linking %1\$d rezzed prims."),
            rezzedCount,
            listOf(rezzedCount),
        )

    StudioPlanRezInterruptionReason.ConnectionLost ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_interrupted_connection_lost", "Connection lost during rez."))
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

    StudioPlanCompatibilityWarningKind.FOLIAGE_UNSUPPORTED_PROPERTIES ->
        LocalizedPluralSpec(
            UiComponentsR.plurals.world_build_rez_studio_plan_compat_foliage_unsupported_props,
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
        LocalizedPluralSpec(ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_failed_missing_asset_payload", "Rez stopped before any upload or prim: %1\$d referenced bundled asset payload is missing. Re-export the plan with its assets, or turn off bundled-asset upload.", "Rez stopped before any upload or prim: %1\$d referenced bundled asset payloads are missing. Re-export the plan with its assets, or turn off bundled-asset upload."), missingCount)
    }

    is StudioPlanRezFailureReason.RezBlockedBySession ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_failed_blocked_by_session", "Rezzing prim \"%1\$s\" was blocked by the viewer session."),
            listOf(primName),
        )

    is StudioPlanRezFailureReason.ObjectUpdateTimedOut ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_failed_object_update_timeout", "Timed out waiting for simulator ObjectUpdate for \"%1\$s\"."),
            listOf(primName),
        )

    StudioPlanRezFailureReason.UnexpectedError ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_failed_unexpected", "Failed to rez the studio plan."))
}

fun StudioPlanRezFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun StudioPlanRezFailureReason.formatLocalized(): String = toSpec().resolveComposable()

fun StudioPlanRezOutcome.Failed.formatLocalized(context: Context): String {
    val err = cause
    return if (failureReason == StudioPlanRezFailureReason.UnexpectedError && err != null) {
        err.toUserFacingError(
            context = context,
            fallbackResId = ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_failed_unexpected", "Failed to rez the studio plan."),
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
        err.toUserFacingError(fallbackResId = ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_failed_unexpected", "Failed to rez the studio plan."))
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
