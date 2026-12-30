package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import app.linkpoint.core.scene.StudioPlanParseException
import app.linkpoint.core.scene.StudioPlanParseFailure
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
fun StudioPlanParseFailure.formatLocalized(context: Context): String = when (this) {
    StudioPlanParseFailure.EmptyFile ->
        context.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_parse_empty_file", "Studio plan file is empty."))

    StudioPlanParseFailure.InvalidJson ->
        context.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_parse_invalid_json", "Invalid .pfs studio plan JSON."))

    StudioPlanParseFailure.InvalidArchive ->
        context.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_parse_invalid_archive", "Invalid or unreadable .pfs studio project archive."))

    is StudioPlanParseFailure.UnsupportedSchemaVersion ->
        context.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_parse_unsupported_version", "Unsupported .pfs schema version %1\$d (expected %2\$d)."), version, expectedVersion)

    is StudioPlanParseFailure.RootIndexOutOfRange ->
        context.resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_parse_root_index_out_of_range", "Root prim index %1\$d is out of range for %2\$d prim.", "Root prim index %1\$d is out of range for %2\$d prims."),
            primCount,
            rootIndex,
            primCount,
        )

    is StudioPlanParseFailure.PrimLimitExceeded ->
        context.resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_parse_prim_limit_exceeded", "Studio plan contains %1\$d prim, exceeding the maximum allowed limit of %2\$d prims.", "Studio plan contains %1\$d prims, exceeding the maximum allowed limit of %2\$d prims."),
            primCount,
            primCount,
            maxPrims,
        )

    StudioPlanParseFailure.InvalidLocalTextureId ->
        context.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_parse_invalid_local_texture_id", "A local texture entry is missing a valid localTextureId UUID."))
}

@Composable
fun StudioPlanParseFailure.formatLocalized(): String = when (this) {
    StudioPlanParseFailure.EmptyFile ->
        viewerStringResource("world_build_rez_studio_plan_parse_empty_file", "Studio plan file is empty.")

    StudioPlanParseFailure.InvalidJson ->
        viewerStringResource("world_build_rez_studio_plan_parse_invalid_json", "Invalid .pfs studio plan JSON.")

    StudioPlanParseFailure.InvalidArchive ->
        viewerStringResource("world_build_rez_studio_plan_parse_invalid_archive", "Invalid or unreadable .pfs studio project archive.")

    is StudioPlanParseFailure.UnsupportedSchemaVersion ->
        viewerStringResource("world_build_rez_studio_plan_parse_unsupported_version", "Unsupported .pfs schema version %1\$d (expected %2\$d).", version, expectedVersion)

    is StudioPlanParseFailure.RootIndexOutOfRange ->
        viewerPluralStringResource(
            "world_build_rez_studio_plan_parse_root_index_out_of_range",
            "Root prim index %1\$d is out of range for %2\$d prim.",
            "Root prim index %1\$d is out of range for %2\$d prims.",
            primCount,
            rootIndex,
            primCount,
        )

    is StudioPlanParseFailure.PrimLimitExceeded ->
        viewerPluralStringResource("world_build_rez_studio_plan_parse_prim_limit_exceeded", "Studio plan contains %1\$d prim, exceeding the maximum allowed limit of %2\$d prims.", "Studio plan contains %1\$d prims, exceeding the maximum allowed limit of %2\$d prims.", primCount, primCount, maxPrims)

    StudioPlanParseFailure.InvalidLocalTextureId ->
        viewerStringResource("world_build_rez_studio_plan_parse_invalid_local_texture_id", "A local texture entry is missing a valid localTextureId UUID.")
}

fun StudioPlanParseException.formatLocalized(context: Context): String = failure.formatLocalized(context)

@Composable
fun StudioPlanParseException.formatLocalized(): String = failure.formatLocalized()
