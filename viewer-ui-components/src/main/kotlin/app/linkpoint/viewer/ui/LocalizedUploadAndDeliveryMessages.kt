package app.linkpoint.viewer.ui

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.chat.AutoReplaceImportFailureReason
import app.linkpoint.core.inventory.DirectDeliveryClient
import app.linkpoint.core.inventory.DirectDeliveryError
import app.linkpoint.core.inventory.DirectDeliveryHttpException
import app.linkpoint.core.inventory.LinkBulkFailureKind
import app.linkpoint.core.inventory.LinkBulkOperationError
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerStringResource

private fun LinkBulkOperationError.toSpec(unknownFolderLabel: String): LocalizedStringSpec {
    val folderLabel = folderName?.trim()?.takeIf { it.isNotEmpty() }
        ?: folderId?.toString()
        ?: unknownFolderLabel
    return when (kind) {
        LinkBulkFailureKind.PARTIAL_CREATE ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("link_manager_error_partial_create", "Replacement link in %1\$s was created only partially."), listOf(folderLabel))

        LinkBulkFailureKind.CREATE_FAILED ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("link_manager_error_create_failed", "Could not create replacement link in %1\$s."), listOf(folderLabel))

        LinkBulkFailureKind.PARTIAL_DELETE ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("link_manager_error_partial_delete", "Old link in %1\$s was removed only partially."), listOf(folderLabel))

        LinkBulkFailureKind.REMOVE_OLD_FAILED ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("link_manager_error_remove_old_failed", "Could not remove old link in %1\$s."), listOf(folderLabel))

        LinkBulkFailureKind.DELETE_FAILED ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("link_manager_error_delete_failed", "Could not delete link in %1\$s."), listOf(folderLabel))

        LinkBulkFailureKind.UNEXPECTED_DELETE_FAILED ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("link_manager_error_unexpected_delete", "Unexpected error while deleting links."))

        LinkBulkFailureKind.UNEXPECTED_REPLACE_FAILED ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("link_manager_error_unexpected_replace", "Unexpected error while replacing links."))
    }
}

fun LinkBulkOperationError.formatLocalized(context: Context): String = toSpec(context.getString(ViewerResourceBridge.stringResByName("link_manager_error_unknown_folder", "unknown folder"))).resolve(context)

@Composable
fun LinkBulkOperationError.formatLocalized(): String = toSpec(viewerStringResource("link_manager_error_unknown_folder", "unknown folder")).resolveComposable()

private fun DirectDeliveryError.toSpec(): LocalizedStringSpec = when (this) {
    is DirectDeliveryError.UnsupportedGrid ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("inventory_marketplace_error_unsupported_grid", "Direct Delivery Marketplace is not supported on this grid."))

    DirectDeliveryError.MissingCapability ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("inventory_marketplace_error_missing_capability", "Direct Delivery is not available on this region."))

    is DirectDeliveryError.HttpFailure -> {
        val detail = serverDetail
            ?.trim()
            ?.take(DirectDeliveryClient.MAX_ERROR_SNIPPET_CHARS)
            ?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName("inventory_marketplace_error_http_detail", "Marketplace request failed (HTTP %1\$d): %2\$s"),
                listOf(statusCode, detail),
            )
        } else {
            LocalizedStringSpec(
                ViewerResourceBridge.stringResByName("inventory_marketplace_error_http", "Marketplace request failed (HTTP %1\$d)."),
                listOf(statusCode),
            )
        }
    }

    DirectDeliveryError.InvalidResponse ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("inventory_marketplace_error_invalid_response", "Received an invalid response from Marketplace."))

    DirectDeliveryError.LoadFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("inventory_marketplace_error_load_failed", "Failed to load Marketplace listings."))

    DirectDeliveryError.MissingStockFolder ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("inventory_marketplace_error_missing_stock_folder", "This listing has no Stock folder to sync."))

    DirectDeliveryError.StockFolderFetchFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("inventory_marketplace_error_stock_folder_fetch_failed", "Could not fetch the listing's Stock folder. Try again."))
}

fun DirectDeliveryError.toUiText(): UiText = toSpec().toUiText()

fun DirectDeliveryError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun DirectDeliveryError.formatLocalized(): String = toSpec().resolveComposable()

/**
 * Logs [this] exception internally and maps it to a locale-independent [UiText] for
 * `MarketplaceErrorBanner`, preserving typed [DirectDeliveryError] metadata when present and
 * never exposing raw `Exception.message` prose.
 */
fun Throwable.toDirectDeliveryErrorUiText(
    logTag: String = "MarketplaceListings",
): UiText {
    try {
        val _ = Log.w(logTag, "Marketplace action error (${this::class.java.simpleName}): ${message.orEmpty()}", this)
    } catch (_: Throwable) {
        // Non-Android unit tests without android.util.Log stubbing.
    }
    val visited = HashSet<Throwable>()
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        if (current is DirectDeliveryHttpException) {
            return current.error.toUiText()
        }
        current = current.cause
        depth++
    }
    return UiText.StringResource(
        classifyUserFacingErrorResId(fallbackResId = ViewerResourceBridge.stringResByName("inventory_marketplace_error_load_failed", "Failed to load Marketplace listings.")),
    )
}

fun Throwable.formatDirectDeliveryError(
    context: Context,
    logTag: String = "MarketplaceListings",
): String = toDirectDeliveryErrorUiText(logTag = logTag).asString(context)

private fun AutoReplaceImportFailureReason.toSpec(): LocalizedStringSpec = when (this) {
    AutoReplaceImportFailureReason.EmptyInput ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_auto_replace_import_empty", "Selected file is empty."))

    AutoReplaceImportFailureReason.MalformedXml ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_auto_replace_import_malformed_generic", "The auto-replace file is not valid XML."))

    AutoReplaceImportFailureReason.RootElementNotMap,
    AutoReplaceImportFailureReason.MissingExpectedKeys,
    -> LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_auto_replace_import_invalid_schema", "File is not a valid Firestorm autoreplace.xml LLSD document."))

    AutoReplaceImportFailureReason.NoValidLists ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_auto_replace_import_no_lists", "No valid replacement lists were found in the selected file."))
}

fun AutoReplaceImportFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun AutoReplaceImportFailureReason.formatLocalized(): String = toSpec().resolveComposable()

private fun UploadValidationIssue.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    is UploadValidationIssue.SoundUnsupportedSampleRate ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("upload_validation_sound_sample_rate", "Unsupported sample rate (%1\$s Hz; grid audio requires 44,100 Hz)"),
            listOf(LocaleFormatters.formatInteger(sampleRateHz, locale = locale)),
        )

    UploadValidationIssue.SoundZeroDuration ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_sound_zero_duration", "Audio clip has zero duration"))

    is UploadValidationIssue.SoundTooLong ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("upload_validation_sound_too_long", "Sound clip is %1\$s long (maximum allowed is 30.0 s)"),
            listOf(LocaleFormatters.formatDurationSeconds(durationSec, decimals = 1, locale = locale)),
        )

    is UploadValidationIssue.SoundInvalidOgg -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_sound_invalid_ogg_detail", "Invalid Ogg Vorbis audio: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_sound_invalid_ogg", "File is not a valid Ogg Vorbis audio clip"))
        }
    }

    is UploadValidationIssue.SoundNonPcmWav ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_sound_non_pcm_wav", "Unsupported WAV encoding (format tag %1\$d; only uncompressed PCM is supported)"), listOf(audioFormat))

    UploadValidationIssue.SoundUnrecognizedHeader ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_sound_unrecognized_header", "Unrecognized audio header (expected WAV or Ogg Vorbis)"))

    is UploadValidationIssue.AnimationBvhEncodeFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_anim_bvh_failed_detail", "BVH encoding failed: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_anim_bvh_failed", "Could not encode BVH animation"))
        }
    }

    UploadValidationIssue.AnimationInvalidBinaryHeader ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_anim_invalid_binary", "Unrecognized binary .anim header (expected version 1.0)"))

    UploadValidationIssue.AnimationTooSmall ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_validation_anim_too_small", "File is too small to be a valid animation"))

    is UploadValidationIssue.Custom ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_generic_detail", "%1\$s"), listOf(detail))
}

fun UploadValidationIssue.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun UploadValidationIssue.formatLocalized(): String = toSpec().resolveComposable()

private fun SoundFormatDescriptor.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    SoundFormatDescriptor.OggVorbis ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("commerce_upload_format_ogg_vorbis", "Ogg Vorbis (.ogg)"))

    SoundFormatDescriptor.RiffWaveToOggVorbis ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("commerce_upload_format_wav_to_ogg", "RIFF WAVE %1\$s Ogg Vorbis"),
            listOf(LocaleFormatters.directionalArrow(locale)),
        )

    SoundFormatDescriptor.RiffWave ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("commerce_upload_format_riff_wave", "RIFF WAVE (.wav)"))

    is SoundFormatDescriptor.Unknown ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_generic_detail", "%1\$s"), listOf(fallbackLabel))
}

fun SoundFormatDescriptor.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun SoundFormatDescriptor.formatLocalized(): String = toSpec().resolveComposable()

private fun AnimationFormatDescriptor.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    AnimationFormatDescriptor.BvhToSlBinary ->
        LocalizedStringSpec(
            ViewerResourceBridge.stringResByName("commerce_upload_format_bvh_to_sl_binary", "BVH %1\$s SL Binary (.anim v1.0)"),
            listOf(LocaleFormatters.directionalArrow(locale)),
        )

    AnimationFormatDescriptor.BiovisionHierarchy ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("commerce_upload_format_bvh", "Biovision Hierarchy (.bvh)"))

    is AnimationFormatDescriptor.SlBinary ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("commerce_upload_format_sl_binary", "Second Life Binary (.anim v%1\$d.%2\$d)"), listOf(version, subVersion))

    AnimationFormatDescriptor.AnimationBinary ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("commerce_upload_format_animation_binary", "Animation Binary"))

    AnimationFormatDescriptor.GenericAnimation ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_kind_animation_short", "Animation"))

    is AnimationFormatDescriptor.Custom ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_generic_detail", "%1\$s"), listOf(fallbackLabel))
}

fun AnimationFormatDescriptor.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun AnimationFormatDescriptor.formatLocalized(): String = toSpec().resolveComposable()

private fun UploadQuoteFailureReason.toSpec(): LocalizedStringSpec = when (this) {
    is UploadQuoteFailureReason.QuoteFetchFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_quote_fetch_failed_detail", "Could not obtain upload fee quote: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_quote_fetch_failed", "Could not obtain upload fee quote from grid"))
        }
    }

    is UploadQuoteFailureReason.QuoteExpired -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_quote_expired_detail", "Upload quote expired: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_quote_expired", "Upload quote expired — request a fresh quote to continue"))
        }
    }

    is UploadQuoteFailureReason.UploadFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_failed_detail", "Asset upload failed: %1\$s"), listOf(clean))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_failed_generic", "Asset upload failed"))
        }
    }
}

fun UploadQuoteFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun UploadQuoteFailureReason.formatLocalized(): String = toSpec().resolveComposable()

@StringRes
fun UploadAssetKind.shortLabelRes(): Int = when (this) {
    UploadAssetKind.MESH -> ViewerResourceBridge.stringResByName("upload_kind_mesh_short", "Mesh")
    UploadAssetKind.IMAGE -> ViewerResourceBridge.stringResByName("upload_kind_image_short", "Image")
    UploadAssetKind.ANIMATION -> ViewerResourceBridge.stringResByName("upload_kind_animation_short", "Animation")
    UploadAssetKind.SOUND -> ViewerResourceBridge.stringResByName("upload_kind_sound_short", "Sound")
    UploadAssetKind.MATERIAL -> ViewerResourceBridge.stringResByName("upload_kind_material_short", "Material")
    UploadAssetKind.TEXT -> ViewerResourceBridge.stringResByName("upload_kind_text_short", "Text / LSL")
}

@StringRes
fun UploadAssetKind.titleRes(): Int = when (this) {
    UploadAssetKind.MESH -> ViewerResourceBridge.stringResByName("upload_kind_mesh_title", "3D Mesh Upload")
    UploadAssetKind.IMAGE -> ViewerResourceBridge.stringResByName("upload_kind_image_title", "Image / Texture Upload")
    UploadAssetKind.ANIMATION -> ViewerResourceBridge.stringResByName("upload_kind_animation_title", "Animation Upload")
    UploadAssetKind.SOUND -> ViewerResourceBridge.stringResByName("upload_kind_sound_title", "Sound Upload")
    UploadAssetKind.MATERIAL -> ViewerResourceBridge.stringResByName("upload_kind_material_title", "PBR Material Upload")
    UploadAssetKind.TEXT -> ViewerResourceBridge.stringResByName("upload_kind_text_title", "Notecard / Script Upload")
}

@StringRes
fun UploadAssetKind.hintRes(): Int = when (this) {
    UploadAssetKind.MESH -> ViewerResourceBridge.stringResByName("upload_kind_mesh_hint", "Import COLLADA (.dae) or glTF 2.0 (.glb / .gltf) 3D models")
    UploadAssetKind.IMAGE -> ViewerResourceBridge.stringResByName("upload_kind_image_hint", "Pick images to encode to JPEG2000 textures on-device")
    UploadAssetKind.ANIMATION -> ViewerResourceBridge.stringResByName("upload_kind_animation_hint", "Import BVH motion capture or binary Linden .anim files")
    UploadAssetKind.SOUND -> ViewerResourceBridge.stringResByName("upload_kind_sound_hint", "Import PCM WAV (auto-transcoded) or Ogg Vorbis audio clips up to 30 s")
    UploadAssetKind.MATERIAL -> ViewerResourceBridge.stringResByName("upload_kind_material_hint", "Import glTF PBR material definitions (.gltf, .glb)")
    UploadAssetKind.TEXT -> ViewerResourceBridge.stringResByName("upload_kind_text_hint", "Import plain-text notecards (.txt) or LSL scripts (.lsl)")
}

@StringRes
fun UploadAssetKind.defaultFolderLabelRes(): Int = when (this) {
    UploadAssetKind.MESH -> ViewerResourceBridge.stringResByName("upload_kind_mesh_folder", "Objects")
    UploadAssetKind.IMAGE -> ViewerResourceBridge.stringResByName("upload_kind_image_folder", "Textures")
    UploadAssetKind.ANIMATION -> ViewerResourceBridge.stringResByName("upload_kind_animation_folder", "Animations")
    UploadAssetKind.SOUND -> ViewerResourceBridge.stringResByName("upload_kind_sound_folder", "Sounds")
    UploadAssetKind.MATERIAL -> ViewerResourceBridge.stringResByName("upload_kind_material_folder", "Materials")
    UploadAssetKind.TEXT -> ViewerResourceBridge.stringResByName("upload_kind_text_folder", "Notecards")
}

fun UploadAssetKind.shortLabelLocalized(context: Context): String = context.getString(shortLabelRes())

@Composable
fun UploadAssetKind.shortLabelLocalized(): String = stringResource(shortLabelRes())

fun UploadAssetKind.titleLocalized(context: Context): String = context.getString(titleRes())

@Composable
fun UploadAssetKind.titleLocalized(): String = stringResource(titleRes())

fun UploadAssetKind.hintLocalized(context: Context): String = context.getString(hintRes())

@Composable
fun UploadAssetKind.hintLocalized(): String = stringResource(hintRes())

fun UploadAssetKind.defaultFolderLabelLocalized(context: Context): String = context.getString(defaultFolderLabelRes())

@Composable
fun UploadAssetKind.defaultFolderLabelLocalized(): String = stringResource(defaultFolderLabelRes())
