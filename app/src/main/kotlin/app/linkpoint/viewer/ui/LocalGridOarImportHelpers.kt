package app.linkpoint.viewer.ui

import android.content.Context
import android.text.format.Formatter
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.OarExportResult
import app.linkpoint.core.sim.OarImportResult
import app.linkpoint.core.sim.OarLimitType
import app.linkpoint.core.sim.OarReadLimits
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.io.InputStream

internal fun formatOarExportNotice(context: Context, result: OarExportResult): String {
    val base = context.resources.getQuantityString(
        R.plurals.shell_dest_oar_exported,
        result.primCount,
        result.primCount,
        AssetCacheManager.formatBytes(result.bytesWritten),
    )
    if (!result.hasNormalizationWarnings) return base
    val details = buildList {
        if (result.flattenedPrimCount > 0) {
            add(
                context.resources.getQuantityString(
                    R.plurals.shell_dest_oar_export_flattened_warning,
                    result.flattenedPrimCount,
                    result.flattenedPrimCount,
                ),
            )
        }
        if (result.brokenCycleCount > 0) {
            add(
                context.resources.getQuantityString(
                    R.plurals.shell_dest_oar_export_cycle_warning,
                    result.brokenCycleCount,
                    result.brokenCycleCount,
                ),
            )
        }
    }
    if (details.isEmpty()) return base
    val suffix = context.getString(
        R.string.shell_dest_oar_export_normalized_suffix,
        details.joinToString(", "),
    )
    return "$base $suffix"
}

internal fun importOarFromStream(
    context: Context,
    input: InputStream,
    limits: OarReadLimits = LocalGridRuntime.resolveDeviceTierDefaults(context).oarReadLimits,
    importer: (InputStream, OarReadLimits) -> OarImportResult = LocalGridRuntime::importOar,
): OarImportResult = importer(input, limits)

internal fun formatOarImportNotice(context: Context, result: OarImportResult): String {
    val regionLabel = result.regionName?.takeIf { it.isNotBlank() } ?: LocalGridServer.REGION_NAME
    return if (result.skippedAssetCount > 0) {
        context.resources.getQuantityString(
            R.plurals.shell_dest_oar_imported_with_skipped,
            result.prims.size,
            result.prims.size,
            result.loadedAssetCount,
            result.skippedAssetCount,
            regionLabel,
        )
    } else {
        context.resources.getQuantityString(
            R.plurals.shell_dest_oar_imported,
            result.prims.size,
            result.prims.size,
            result.loadedAssetCount,
            regionLabel,
        )
    }
}

internal fun formatOarImportError(context: Context, error: Throwable): String {
    val limitEx = findOarLimitExceededException(error)
    val detail = if (limitEx != null) {
        when (limitEx.limitType) {
            OarLimitType.MAX_ENTRIES -> context.getString(
                R.string.shell_dest_oar_limit_entries,
                LocaleFormatters.formatInteger(limitEx.limitValue.toInt()),
            )

            OarLimitType.MAX_ENTRY_BYTES -> context.getString(
                R.string.shell_dest_oar_limit_entry_size,
                Formatter.formatShortFileSize(context, limitEx.limitValue),
            )

            OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES -> context.getString(
                R.string.shell_dest_oar_limit_total_size,
                Formatter.formatShortFileSize(context, limitEx.limitValue),
            )

            OarLimitType.MAX_PRIMS -> context.getString(
                R.string.shell_dest_oar_limit_prims,
                LocaleFormatters.formatInteger(limitEx.limitValue.toInt()),
            )
        }
    } else {
        error.toUserFacingError(
            context = context,
            fallbackResId = R.string.shell_dest_unknown_error,
            logTag = "LocalGridOar",
        )
    }
    return context.getString(R.string.shell_dest_oar_import_failed, detail)
}
