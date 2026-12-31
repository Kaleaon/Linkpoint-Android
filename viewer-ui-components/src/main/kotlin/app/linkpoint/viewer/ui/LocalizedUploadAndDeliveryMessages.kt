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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private fun LinkBulkOperationError.toSpec(unknownFolderLabel: String): LocalizedStringSpec {
    val folderLabel = folderName?.trim()?.takeIf { it.isNotEmpty() }
        ?: folderId?.toString()
        ?: unknownFolderLabel
    return when (kind) {
        LinkBulkFailureKind.PARTIAL_CREATE ->
            LocalizedStringSpec(UiComponentsR.string.link_manager_error_partial_create, listOf(folderLabel))

        LinkBulkFailureKind.CREATE_FAILED ->
            LocalizedStringSpec(UiComponentsR.string.link_manager_error_create_failed, listOf(folderLabel))

        LinkBulkFailureKind.PARTIAL_DELETE ->
            LocalizedStringSpec(UiComponentsR.string.link_manager_error_partial_delete, listOf(folderLabel))

        LinkBulkFailureKind.REMOVE_OLD_FAILED ->
            LocalizedStringSpec(UiComponentsR.string.link_manager_error_remove_old_failed, listOf(folderLabel))

        LinkBulkFailureKind.DELETE_FAILED ->
            LocalizedStringSpec(UiComponentsR.string.link_manager_error_delete_failed, listOf(folderLabel))

        LinkBulkFailureKind.UNEXPECTED_DELETE_FAILED ->
            LocalizedStringSpec(UiComponentsR.string.link_manager_error_unexpected_delete)

        LinkBulkFailureKind.UNEXPECTED_REPLACE_FAILED ->
            LocalizedStringSpec(UiComponentsR.string.link_manager_error_unexpected_replace)
    }
}

fun LinkBulkOperationError.formatLocalized(context: Context): String = toSpec(context.getString(UiComponentsR.string.link_manager_error_unknown_folder)).resolve(context)

@Composable
fun LinkBulkOperationError.formatLocalized(): String = toSpec(stringResource(UiComponentsR.string.link_manager_error_unknown_folder)).resolveComposable()

private fun DirectDeliveryError.toSpec(): LocalizedStringSpec = when (this) {
    is DirectDeliveryError.UnsupportedGrid ->
        LocalizedStringSpec(UiComponentsR.string.inventory_marketplace_error_unsupported_grid)

    DirectDeliveryError.MissingCapability ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("inventory_marketplace_error_missing_capability", "Direct Delivery is not available on this region."))

    is DirectDeliveryError.HttpFailure -> {
        val detail = serverDetail
            ?.trim()
            ?.take(DirectDeliveryClient.MAX_ERROR_SNIPPET_CHARS)
            ?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(
                UiComponentsR.string.inventory_marketplace_error_http_detail,
                listOf(statusCode, detail),
            )
        } else {
            LocalizedStringSpec(
                UiComponentsR.string.inventory_marketplace_error_http,
                listOf(statusCode),
            )
        }
    }

    DirectDeliveryError.InvalidResponse ->
        LocalizedStringSpec(UiComponentsR.string.inventory_marketplace_error_invalid_response)

    DirectDeliveryError.LoadFailed ->
        LocalizedStringSpec(UiComponentsR.string.inventory_marketplace_error_load_failed)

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
        classifyUserFacingErrorResId(fallbackResId = UiComponentsR.string.inventory_marketplace_error_load_failed),
    )
}

fun Throwable.formatDirectDeliveryError(
    context: Context,
    logTag: String = "MarketplaceListings",
): String = toDirectDeliveryErrorUiText(logTag = logTag).asString(context)

private fun AutoReplaceImportFailureReason.toSpec(): LocalizedStringSpec = when (this) {
    AutoReplaceImportFailureReason.EmptyInput ->
        LocalizedStringSpec(UiComponentsR.string.settings_auto_replace_import_empty)

    AutoReplaceImportFailureReason.MalformedXml ->
        LocalizedStringSpec(UiComponentsR.string.settings_auto_replace_import_malformed_generic)

    AutoReplaceImportFailureReason.RootElementNotMap,
    AutoReplaceImportFailureReason.MissingExpectedKeys,
    -> LocalizedStringSpec(UiComponentsR.string.settings_auto_replace_import_invalid_schema)

    AutoReplaceImportFailureReason.NoValidLists ->
        LocalizedStringSpec(UiComponentsR.string.settings_auto_replace_import_no_lists)
}

fun AutoReplaceImportFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun AutoReplaceImportFailureReason.formatLocalized(): String = toSpec().resolveComposable()

private fun UploadValidationIssue.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    is UploadValidationIssue.SoundUnsupportedSampleRate ->
        LocalizedStringSpec(
            UiComponentsR.string.upload_validation_sound_sample_rate,
            listOf(LocaleFormatters.formatInteger(sampleRateHz, locale = locale)),
        )

    UploadValidationIssue.SoundZeroDuration ->
        LocalizedStringSpec(UiComponentsR.string.upload_validation_sound_zero_duration)

    is UploadValidationIssue.SoundTooLong ->
        LocalizedStringSpec(
            UiComponentsR.string.upload_validation_sound_too_long,
            listOf(LocaleFormatters.formatDurationSeconds(durationSec, decimals = 1, locale = locale)),
        )

    is UploadValidationIssue.SoundInvalidOgg -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.upload_validation_sound_invalid_ogg_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.upload_validation_sound_invalid_ogg)
        }
    }

    is UploadValidationIssue.SoundNonPcmWav ->
        LocalizedStringSpec(UiComponentsR.string.upload_validation_sound_non_pcm_wav, listOf(audioFormat))

    UploadValidationIssue.SoundUnrecognizedHeader ->
        LocalizedStringSpec(UiComponentsR.string.upload_validation_sound_unrecognized_header)

    is UploadValidationIssue.AnimationBvhEncodeFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.upload_validation_anim_bvh_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.upload_validation_anim_bvh_failed)
        }
    }

    UploadValidationIssue.AnimationInvalidBinaryHeader ->
        LocalizedStringSpec(UiComponentsR.string.upload_validation_anim_invalid_binary)

    UploadValidationIssue.AnimationTooSmall ->
        LocalizedStringSpec(UiComponentsR.string.upload_validation_anim_too_small)

    is UploadValidationIssue.Custom ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_generic_detail, listOf(detail))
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
        LocalizedStringSpec(UiComponentsR.string.core_notice_generic_detail, listOf(fallbackLabel))
}

fun SoundFormatDescriptor.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun SoundFormatDescriptor.formatLocalized(): String = toSpec().resolveComposable()

private fun AnimationFormatDescriptor.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    AnimationFormatDescriptor.BvhToSlBinary ->
        LocalizedStringSpec(
            UiComponentsR.string.commerce_upload_format_bvh_to_sl_binary,
            listOf(LocaleFormatters.directionalArrow(locale)),
        )

    AnimationFormatDescriptor.BiovisionHierarchy ->
        LocalizedStringSpec(UiComponentsR.string.commerce_upload_format_bvh)

    is AnimationFormatDescriptor.SlBinary ->
        LocalizedStringSpec(UiComponentsR.string.commerce_upload_format_sl_binary, listOf(version, subVersion))

    AnimationFormatDescriptor.AnimationBinary ->
        LocalizedStringSpec(UiComponentsR.string.commerce_upload_format_animation_binary)

    AnimationFormatDescriptor.GenericAnimation ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("upload_kind_animation_short", "Animation"))

    is AnimationFormatDescriptor.Custom ->
        LocalizedStringSpec(UiComponentsR.string.core_notice_generic_detail, listOf(fallbackLabel))
}

fun AnimationFormatDescriptor.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun AnimationFormatDescriptor.formatLocalized(): String = toSpec().resolveComposable()

private fun UploadQuoteFailureReason.toSpec(): LocalizedStringSpec = when (this) {
    is UploadQuoteFailureReason.QuoteFetchFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.upload_quote_fetch_failed_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.upload_quote_fetch_failed)
        }
    }

    is UploadQuoteFailureReason.QuoteExpired -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.upload_quote_expired_detail, listOf(clean))
        } else {
            LocalizedStringSpec(UiComponentsR.string.upload_quote_expired)
        }
    }

    is UploadQuoteFailureReason.UploadFailed -> {
        val clean = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null) {
            LocalizedStringSpec(UiComponentsR.string.upload_failed_detail, listOf(clean))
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
    UploadAssetKind.MESH -> UiComponentsR.string.upload_kind_mesh_short
    UploadAssetKind.IMAGE -> ViewerResourceBridge.stringResByName("upload_kind_image_short", "Image")
    UploadAssetKind.ANIMATION -> ViewerResourceBridge.stringResByName("upload_kind_animation_short", "Animation")
    UploadAssetKind.SOUND -> UiComponentsR.string.upload_kind_sound_short
    UploadAssetKind.MATERIAL -> UiComponentsR.string.upload_kind_material_short
    UploadAssetKind.TEXT -> UiComponentsR.string.upload_kind_text_short
}

@StringRes
fun UploadAssetKind.titleRes(): Int = when (this) {
    UploadAssetKind.MESH -> UiComponentsR.string.upload_kind_mesh_title
    UploadAssetKind.IMAGE -> UiComponentsR.string.upload_kind_image_title
    UploadAssetKind.ANIMATION -> UiComponentsR.string.upload_kind_animation_title
    UploadAssetKind.SOUND -> UiComponentsR.string.upload_kind_sound_title
    UploadAssetKind.MATERIAL -> UiComponentsR.string.upload_kind_material_title
    UploadAssetKind.TEXT -> UiComponentsR.string.upload_kind_text_title
}

@StringRes
fun UploadAssetKind.hintRes(): Int = when (this) {
    UploadAssetKind.MESH -> UiComponentsR.string.upload_kind_mesh_hint
    UploadAssetKind.IMAGE -> UiComponentsR.string.upload_kind_image_hint
    UploadAssetKind.ANIMATION -> UiComponentsR.string.upload_kind_animation_hint
    UploadAssetKind.SOUND -> UiComponentsR.string.upload_kind_sound_hint
    UploadAssetKind.MATERIAL -> UiComponentsR.string.upload_kind_material_hint
    UploadAssetKind.TEXT -> UiComponentsR.string.upload_kind_text_hint
}

@StringRes
fun UploadAssetKind.defaultFolderLabelRes(): Int = when (this) {
    UploadAssetKind.MESH -> UiComponentsR.string.upload_kind_mesh_folder
    UploadAssetKind.IMAGE -> ViewerResourceBridge.stringResByName("upload_kind_image_folder", "Textures")
    UploadAssetKind.ANIMATION -> ViewerResourceBridge.stringResByName("upload_kind_animation_folder", "Animations")
    UploadAssetKind.SOUND -> UiComponentsR.string.upload_kind_sound_folder
    UploadAssetKind.MATERIAL -> UiComponentsR.string.upload_kind_material_folder
    UploadAssetKind.TEXT -> UiComponentsR.string.upload_kind_text_folder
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
