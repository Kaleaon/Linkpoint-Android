package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Formats an [OfflineBuildError] into a localized user-facing string using `:feature-build-studio`
 * string and plural resources.
 */
fun formatOfflineBuildError(
    context: Context,
    error: OfflineBuildError,
): String = formatOfflineBuildError(context.resources, error)

/**
 * Formats an [OfflineBuildError] using the provided Android [resources].
 */
fun formatOfflineBuildError(
    resources: Resources,
    error: OfflineBuildError,
): String = when (error) {
    OfflineBuildError.SimulatorOnly ->
        resources.getString(BuildStudioR.string.offline_build_error_simulator_only)

    OfflineBuildError.GroupDeedUnsupported ->
        resources.getString(BuildStudioR.string.offline_build_error_group_deed_unsupported)

    OfflineBuildError.ScriptExecutionUnsupported ->
        resources.getString(BuildStudioR.string.offline_build_error_script_execution_unsupported)

    OfflineBuildError.LockedObject ->
        resources.getString(BuildStudioR.string.offline_build_error_locked_object)

    OfflineBuildError.LocalTextureBaseMaterial ->
        resources.getString(BuildStudioR.string.offline_build_error_local_texture_base_material)

    is OfflineBuildError.MaxPrimsExceeded ->
        resources.getQuantityString(
            BuildStudioR.plurals.offline_build_error_max_prims_exceeded,
            error.primCount,
            error.primCount,
            error.maxPrims,
        )

    is OfflineBuildError.LinksetTooManyPrims ->
        resources.getQuantityString(
            BuildStudioR.plurals.offline_build_error_linkset_too_many_prims,
            error.primCount,
            error.primCount,
            error.maxPrims,
        )

    is OfflineBuildError.LinksetSpanExceeded -> {
        val spanLabel = error.spanMeters?.takeIf { it.isFinite() }?.let { LocaleFormatters.formatMeters(it) }
            ?: resources.getString(BuildStudioR.string.offline_build_error_linkset_span_non_finite)
        resources.getString(
            BuildStudioR.string.offline_build_error_linkset_span_exceeded,
            spanLabel,
            error.maxDistanceMeters,
        )
    }

    is OfflineBuildError.NotecardBodyTooLarge ->
        resources.getQuantityString(
            BuildStudioR.plurals.offline_build_error_notecard_body_too_large,
            error.byteCount,
            error.byteCount,
            error.maxBytes,
        )
}
