package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle

@Composable
internal fun BuildStudioShapeTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    shapeParams: PrimParams,
    onShapeParamsChange: (PrimParams) -> Unit,
    isConnected: Boolean = backend.canMutate,
    host: ViewerHost? = null,
    onRecordShapeEdit: ((PrimParams) -> Unit)? = null,
    onStatus: (String, Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    ThemedSectionTitle(stringResource(R.string.world_build_section_prim_type_preset))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        for (preset in PrimPreset.entries) {
            ThemedChip(
                selected =
                shapeParams.pathCurve == preset.pathCurve &&
                    (shapeParams.profileCurve and 0x0F) == preset.profileCurve,
                enabled = isConnected,
                onClick = {
                    val nextParams =
                        shapeParams.copy(
                            pathCurve = preset.pathCurve,
                            profileCurve = preset.profileCurve,
                            pathScaleX = (200 - preset.pathScaleX) * 0.01f,
                            pathScaleY = (200 - preset.pathScaleY) * 0.01f,
                        )
                    if (backend.updateObjectShape(selectedObject.localId, nextParams, onError = { onStatus(it, true) })) {
                        onRecordShapeEdit?.invoke(nextParams)
                        onShapeParamsChange(nextParams)
                        onStatus(resources.getString(R.string.world_build_studio_status_changed_shape, preset.label), false)
                    }
                },
                label = { Text(stringResource(preset.labelRes())) },
            )
        }
    }
    ShapeSlider(stringResource(R.string.world_build_studio_hollow), shapeParams.profileHollow, 0f..0.95f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(profileHollow = it))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_path_cut_begin), shapeParams.pathBegin, 0f..0.95f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(pathBegin = minOf(it, shapeParams.pathEnd - 0.02f)))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_path_cut_end), shapeParams.pathEnd, 0.05f..1f, defaultValue = 1f, host = host) {
        onShapeParamsChange(shapeParams.copy(pathEnd = maxOf(it, shapeParams.pathBegin + 0.02f)))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_profile_cut_begin), shapeParams.profileBegin, 0f..0.95f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(profileBegin = minOf(it, shapeParams.profileEnd - 0.02f)))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_profile_cut_end), shapeParams.profileEnd, 0.05f..1f, defaultValue = 1f, host = host) {
        onShapeParamsChange(shapeParams.copy(profileEnd = maxOf(it, shapeParams.profileBegin + 0.02f)))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_twist), shapeParams.twist, -1f..1f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(twist = it))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_twist_begin), shapeParams.twistBegin, -1f..1f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(twistBegin = it))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_taper_x), shapeParams.taperX, -1f..1f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(taperX = it))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_taper_y), shapeParams.taperY, -1f..1f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(taperY = it))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_top_shear_x), shapeParams.shearX, -0.5f..0.5f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(shearX = it))
    }
    ShapeSlider(stringResource(R.string.world_build_studio_top_shear_y), shapeParams.shearY, -0.5f..0.5f, defaultValue = 0f, host = host) {
        onShapeParamsChange(shapeParams.copy(shearY = it))
    }
    ThemedButton(
        enabled = isConnected,
        onClick = {
            if (backend.updateObjectShape(selectedObject.localId, shapeParams, onError = { onStatus(it, true) })) {
                onRecordShapeEdit?.invoke(shapeParams)
                onStatus(resources.getString(R.string.world_build_studio_status_sent_shape_update), false)
            }
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_apply_shape"),
    ) { Text(stringResource(R.string.world_build_studio_apply_shape_parameters)) }
}
