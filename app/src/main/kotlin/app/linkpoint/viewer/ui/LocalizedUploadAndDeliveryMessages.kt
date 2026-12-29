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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale

private fun LinkBulkOperationError.toSpec(unknownFolderLabel: String): LocalizedStringSpec {
    val folderLabel = folderName?.trim()?.takeIf { it.isNotEmpty() }
        ?: folderId?.toString()
        ?: unknownFolderLabel
    return when (kind) {
        LinkBulkFailureKind.PARTIAL_CREATE ->
            LocalizedStringSpec(R.string.link_manager_error_partial_create, listOf(folderLabel))

        LinkBulkFailureKind.CREATE_FAILED ->
            LocalizedStringSpec(R.string.link_manager_error_create_failed, listOf(folderLabel))

        LinkBulkFailureKind.PARTIAL_DELETE ->
            LocalizedStringSpec(R.string.link_manager_error_partial_delete, listOf(folderLabel))

        LinkBulkFailureKind.REMOVE_OLD_FAILED ->
            LocalizedStringSpec(R.string.link_manager_error_remove_old_failed, listOf(folderLabel))

        LinkBulkFailureKind.DELETE_FAILED ->
            LocalizedStringSpec(R.string.link_manager_error_delete_failed, listOf(folderLabel))

        LinkBulkFailureKind.UNEXPECTED_DELETE_FAILED ->
            LocalizedStringSpec(R.string.link_manager_error_unexpected_delete)

        LinkBulkFailureKind.UNEXPECTED_REPLACE_FAILED ->
            LocalizedStringSpec(R.string.link_manager_error_unexpected_replace)
    }
}

internal fun LinkBulkOperationError.formatLocalized(context: Context): String = toSpec(context.getString(R.string.link_manager_error_unknown_folder)).resolve(context)

@Composable
internal fun LinkBulkOperationError.formatLocalized(): String = toSpec(stringResource(R.string.link_manager_error_unknown_folder)).resolveComposable()

private fun DirectDeliveryError.toSpec(): LocalizedStringSpec = when (this) {
    is DirectDeliveryError.UnsupportedGrid ->
        LocalizedStringSpec(R.string.inventory_marketplace_error_unsupported_grid)

    DirectDeliveryError.MissingCapability ->
        LocalizedStringSpec(R.string.inventory_marketplace_error_missing_capability)

    is DirectDeliveryError.HttpFailure -> {
        val detail = serverDetail
            ?.trim()
            ?.take(DirectDeliveryClient.MAX_ERROR_SNIPPET_CHARS)
            ?.takeIf { it.isNotEmpty() }
        if (detail != null) {
            LocalizedStringSpec(
                R.string.inventory_marketplace_error_http_detail,
                listOf(statusCode, detail),
            )
        } else {
            LocalizedStringSpec(
                R.string.inventory_marketplace_error_http,
                listOf(statusCode),
            )
        }
    }

    DirectDeliveryError.InvalidResponse ->
        LocalizedStringSpec(R.string.inventory_marketplace_error_invalid_response)

    DirectDeliveryError.LoadFailed ->
        LocalizedStringSpec(R.string.inventory_marketplace_error_load_failed)

    DirectDeliveryError.MissingStockFolder ->
        LocalizedStringSpec(R.string.inventory_marketplace_error_missing_stock_folder)

    DirectDeliveryError.StockFolderFetchFailed ->
        LocalizedStringSpec(R.string.inventory_marketplace_error_stock_folder_fetch_failed)
}

internal fun DirectDeliveryError.toUiText(): UiText = toSpec().toUiText()

internal fun DirectDeliveryError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun DirectDeliveryError.formatLocalized(): String = toSpec().resolveComposable()

/**
 * Logs [this] exception internally and maps it to a locale-independent [UiText] for
 * `MarketplaceErrorBanner`, preserving typed [DirectDeliveryError] metadata when present and
 * never exposing raw `Exception.message` prose.
 */
internal fun Throwable.toDirectDeliveryErrorUiText(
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
        classifyUserFacingErrorResId(fallbackResId = R.string.inventory_marketplace_error_load_failed),
    )
}

internal fun Throwable.formatDirectDeliveryError(
    context: Context,
    logTag: String = "MarketplaceListings",
): String = toDirectDeliveryErrorUiText(logTag = logTag).asString(context)

private fun AutoReplaceImportFailureReason.toSpec(): LocalizedStringSpec = when (this) {
    AutoReplaceImportFailureReason.EmptyInput ->
        LocalizedStringSpec(R.string.settings_auto_replace_import_empty)

    AutoReplaceImportFailureReason.MalformedXml ->
        LocalizedStringSpec(R.string.settings_auto_replace_import_malformed_generic)

    AutoReplaceImportFailureReason.RootElementNotMap,
    AutoReplaceImportFailureReason.MissingExpectedKeys,
    -> LocalizedStringSpec(R.string.settings_auto_replace_import_invalid_schema)

    AutoReplaceImportFailureReason.NoValidLists ->
        LocalizedStringSpec(R.string.settings_auto_replace_import_no_lists)
}

internal fun AutoReplaceImportFailureReason.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun AutoReplaceImportFailureReason.formatLocalized(): String = toSpec().resolveComposable()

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

private fun SoundFormatDescriptor.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    SoundFormatDescriptor.OggVorbis ->
        LocalizedStringSpec(R.string.commerce_upload_format_ogg_vorbis)

    SoundFormatDescriptor.RiffWaveToOggVorbis ->
        LocalizedStringSpec(
            R.string.commerce_upload_format_wav_to_ogg,
            listOf(LocaleFormatters.directionalArrow(locale)),
        )

    SoundFormatDescriptor.RiffWave ->
        LocalizedStringSpec(R.string.commerce_upload_format_riff_wave)

    is SoundFormatDescriptor.Unknown ->
        LocalizedStringSpec(R.string.core_notice_generic_detail, listOf(fallbackLabel))
}

internal fun SoundFormatDescriptor.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun SoundFormatDescriptor.formatLocalized(): String = toSpec().resolveComposable()

private fun AnimationFormatDescriptor.toSpec(locale: Locale = Locale.getDefault()): LocalizedStringSpec = when (this) {
    AnimationFormatDescriptor.BvhToSlBinary ->
        LocalizedStringSpec(
            R.string.commerce_upload_format_bvh_to_sl_binary,
            listOf(LocaleFormatters.directionalArrow(locale)),
        )

    AnimationFormatDescriptor.BiovisionHierarchy ->
        LocalizedStringSpec(R.string.commerce_upload_format_bvh)

    is AnimationFormatDescriptor.SlBinary ->
        LocalizedStringSpec(R.string.commerce_upload_format_sl_binary, listOf(version, subVersion))

    AnimationFormatDescriptor.AnimationBinary ->
        LocalizedStringSpec(R.string.commerce_upload_format_animation_binary)

    AnimationFormatDescriptor.GenericAnimation ->
        LocalizedStringSpec(R.string.upload_kind_animation_short)

    is AnimationFormatDescriptor.Custom ->
        LocalizedStringSpec(R.string.core_notice_generic_detail, listOf(fallbackLabel))
}

internal fun AnimationFormatDescriptor.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
internal fun AnimationFormatDescriptor.formatLocalized(): String = toSpec().resolveComposable()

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
