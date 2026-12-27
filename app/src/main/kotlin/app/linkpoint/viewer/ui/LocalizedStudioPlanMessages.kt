package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.scene.StudioPlanParseException
import app.linkpoint.core.scene.StudioPlanParseFailure
import app.linkpoint.viewer.R

internal fun StudioPlanParseFailure.formatLocalized(context: Context): String = when (this) {
    StudioPlanParseFailure.EmptyFile ->
        context.getString(R.string.world_build_rez_studio_plan_parse_empty_file)

    StudioPlanParseFailure.InvalidJson ->
        context.getString(R.string.world_build_rez_studio_plan_parse_invalid_json)

    StudioPlanParseFailure.InvalidArchive ->
        context.getString(R.string.world_build_rez_studio_plan_parse_invalid_archive)

    is StudioPlanParseFailure.UnsupportedSchemaVersion ->
        context.getString(R.string.world_build_rez_studio_plan_parse_unsupported_version, version, expectedVersion)

    is StudioPlanParseFailure.RootIndexOutOfRange ->
        context.resources.getQuantityString(
            R.plurals.world_build_rez_studio_plan_parse_root_index_out_of_range,
            primCount,
            rootIndex,
            primCount,
        )

    is StudioPlanParseFailure.PrimLimitExceeded ->
        context.resources.getQuantityString(
            R.plurals.world_build_rez_studio_plan_parse_prim_limit_exceeded,
            primCount,
            primCount,
            maxPrims,
        )

    StudioPlanParseFailure.InvalidLocalTextureId ->
        context.getString(R.string.world_build_rez_studio_plan_parse_invalid_local_texture_id)
}

@Composable
internal fun StudioPlanParseFailure.formatLocalized(): String = when (this) {
    StudioPlanParseFailure.EmptyFile ->
        stringResource(R.string.world_build_rez_studio_plan_parse_empty_file)

    StudioPlanParseFailure.InvalidJson ->
        stringResource(R.string.world_build_rez_studio_plan_parse_invalid_json)

    StudioPlanParseFailure.InvalidArchive ->
        stringResource(R.string.world_build_rez_studio_plan_parse_invalid_archive)

    is StudioPlanParseFailure.UnsupportedSchemaVersion ->
        stringResource(R.string.world_build_rez_studio_plan_parse_unsupported_version, version, expectedVersion)

    is StudioPlanParseFailure.RootIndexOutOfRange ->
        pluralStringResource(
            R.plurals.world_build_rez_studio_plan_parse_root_index_out_of_range,
            primCount,
            rootIndex,
            primCount,
        )

    is StudioPlanParseFailure.PrimLimitExceeded ->
        pluralStringResource(R.plurals.world_build_rez_studio_plan_parse_prim_limit_exceeded, primCount, primCount, maxPrims)

    StudioPlanParseFailure.InvalidLocalTextureId ->
        stringResource(R.string.world_build_rez_studio_plan_parse_invalid_local_texture_id)
}

internal fun StudioPlanParseException.formatLocalized(context: Context): String = failure.formatLocalized(context)

@Composable
internal fun StudioPlanParseException.formatLocalized(): String = failure.formatLocalized()
