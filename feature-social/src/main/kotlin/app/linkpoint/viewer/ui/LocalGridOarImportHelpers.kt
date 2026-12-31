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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.io.InputStream
import app.linkpoint.feature.social.R as FeatureSocialR

fun formatOarExportNotice(context: Context, result: OarExportResult): String {
    val base = context.resources.getQuantityString(
        FeatureSocialR.plurals.shell_dest_oar_exported,
        result.primCount,
        result.primCount,
        AssetCacheManager.formatBytes(result.bytesWritten),
    )
    if (!result.hasNormalizationWarnings) return base
    val details = buildList {
        if (result.flattenedPrimCount > 0) {
            add(
                context.resources.getQuantityString(
                    FeatureSocialR.plurals.shell_dest_oar_export_flattened_warning,
                    result.flattenedPrimCount,
                    result.flattenedPrimCount,
                ),
            )
        }
        if (result.brokenCycleCount > 0) {
            add(
                context.resources.getQuantityString(
                    FeatureSocialR.plurals.shell_dest_oar_export_cycle_warning,
                    result.brokenCycleCount,
                    result.brokenCycleCount,
                ),
            )
        }
    }
    if (details.isEmpty()) return base
    val suffix = context.getString(
        FeatureSocialR.string.shell_dest_oar_export_normalized_suffix,
        details.joinToString(", "),
    )
    return "$base $suffix"
}

fun importOarFromStream(
    context: Context,
    input: InputStream,
    limits: OarReadLimits = LocalGridRuntime.resolveDeviceTierDefaults(context).oarReadLimits,
    importer: (InputStream, OarReadLimits) -> OarImportResult = LocalGridRuntime::importOar,
): OarImportResult = importer(input, limits)

fun formatOarImportNotice(context: Context, result: OarImportResult): String {
    val regionLabel = result.regionName?.takeIf { it.isNotBlank() } ?: LocalGridServer.REGION_NAME
    return if (result.skippedAssetCount > 0) {
        context.resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("shell_dest_oar_imported_with_skipped", "Imported %1\$d prim (%2\$d assets loaded, %3\$d skipped) from %4\$s.", "Imported %1\$d prims (%2\$d assets loaded, %3\$d skipped) from %4\$s."),
            result.prims.size,
            result.prims.size,
            result.loadedAssetCount,
            result.skippedAssetCount,
            regionLabel,
        )
    } else {
        context.resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("shell_dest_oar_imported", "Imported %1\$d prim (%2\$d assets loaded) from %3\$s.", "Imported %1\$d prims (%2\$d assets loaded) from %3\$s."),
            result.prims.size,
            result.prims.size,
            result.loadedAssetCount,
            regionLabel,
        )
    }
}

fun formatOarImportError(context: Context, error: Throwable): String {
    val limitEx = findOarLimitExceededException(error)
    val detail = if (limitEx != null) {
        when (limitEx.limitType) {
            OarLimitType.MAX_ENTRIES -> context.getString(
                ViewerResourceBridge.stringResByName("shell_dest_oar_limit_entries", "Archive exceeds this device\\'s %1\$s entry limit."),
                LocaleFormatters.formatInteger(limitEx.limitValue.toInt()),
            )

            OarLimitType.MAX_ENTRY_BYTES -> context.getString(
                ViewerResourceBridge.stringResByName("shell_dest_oar_limit_entry_size", "An archive entry exceeds this device\\'s %1\$s file size limit."),
                Formatter.formatShortFileSize(context, limitEx.limitValue),
            )

            OarLimitType.MAX_TOTAL_DECOMPRESSED_BYTES -> context.getString(
                ViewerResourceBridge.stringResByName("shell_dest_oar_limit_total_size", "Archive exceeds this device\\'s %1\$s decompressed size limit."),
                Formatter.formatShortFileSize(context, limitEx.limitValue),
            )

            OarLimitType.MAX_PRIMS -> context.getString(
                ViewerResourceBridge.stringResByName("shell_dest_oar_limit_prims", "Archive exceeds this device\\'s %1\$s prim limit."),
                LocaleFormatters.formatInteger(limitEx.limitValue.toInt()),
            )
        }
    } else {
        error.toUserFacingError(
            context = context,
            fallbackResId = ViewerResourceBridge.stringResByName("shell_dest_unknown_error", "unknown error"),
            logTag = "LocalGridOar",
        )
    }
    return context.getString(ViewerResourceBridge.stringResByName("shell_dest_oar_import_failed", "OAR import failed: %1\$s"), detail)
}
