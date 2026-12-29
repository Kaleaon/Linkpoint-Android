package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.TerraformAction

@Composable
internal fun WorldScreenState.WorldTerrainSculptDockedPanelHost(
    modifier: Modifier = Modifier,
) {
    val terrainParcel = host.session.parcel.collectAsStateWithLifecycle().value
    val terrainRegion = host.session.region.collectAsStateWithLifecycle().value
    val terrainCanTerraform = host.session.canTerraformCurrentParcel(
        parcel = terrainParcel,
        region = terrainRegion,
    )
    TerrainSculptDockedPanel(
        action = terrainSculptAction,
        brushSize = terrainSculptBrushSize,
        radiusMeters = terrainSculptRadiusMeters,
        strengthFraction = terrainSculptStrength,
        cameraMode = terrainSculptCameraMode,
        sampleMode = terrainSculptSampleMode,
        lockedHeightMeters = terrainSculptLockedHeight,
        canTerraform = terrainCanTerraform,
        regionBlocksTerraform = terrainRegion?.blockTerraform == true,
        onSelectAction = { nextAction ->
            terrainSculptAction = nextAction
            if (nextAction != TerraformAction.FLATTEN) {
                terrainSculptSampleMode = false
            }
        },
        onSelectBrushSize = { nextSize ->
            terrainSculptBrushSize = nextSize.coerceIn(0, 2)
            terrainSculptRadiusMeters = terrainBrushSizeDefaultRadius(nextSize)
        },
        onRadiusChange = { terrainSculptRadiusMeters = it.coerceIn(2f, 12f) },
        onStrengthChange = { terrainSculptStrength = it.coerceIn(0.05f, 1.0f) },
        onCameraModeChange = { terrainSculptCameraMode = it },
        onToggleSampleMode = {
            terrainSculptSampleMode = !terrainSculptSampleMode
            if (terrainSculptSampleMode) {
                terrainSculptCameraMode = false
            }
        },
        onClearLockedHeight = { terrainSculptLockedHeight = null },
        onHaptic = performHaptic,
        onApplyCenterDab = {
            val _ = renderer.triggerTerrainReticleAction(sampleOverride = false)
        },
        onSampleCenterHeight = {
            val _ = renderer.triggerTerrainReticleAction(sampleOverride = true)
        },
        modifier = modifier,
    )
}
