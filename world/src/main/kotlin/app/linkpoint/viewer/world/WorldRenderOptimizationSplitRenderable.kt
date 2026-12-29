package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.WaterRenderLayers

internal fun resolveSplitRenderablePlanImpl(
    shaderPaths: Array<String>,
    isMirror: Boolean,
    hud: Boolean,
): WorldRenderOptimization.SplitRenderablePlan {
    if (hud) {
        return WorldRenderOptimization.SplitRenderablePlan(
            primaryFaceIndices = IntArray(shaderPaths.size) { it },
            blendFaceIndices = IntArray(0),
            isMixed = false,
            primaryPriority = FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD,
            primaryWaterLayerMaskValues = null,
            blendPriority = null,
            blendWaterLayerMaskValues = null,
        )
    }
    var blendCount = 0
    for (path in shaderPaths) {
        if (WorldRenderOptimization.isBlendShaderPath(path)) blendCount++
    }
    val opaqueCount = shaderPaths.size - blendCount
    return when {
        opaqueCount > 0 && blendCount > 0 -> {
            val opaqueIndices = IntArray(opaqueCount)
            val blendIndices = IntArray(blendCount)
            var oIdx = 0
            var bIdx = 0
            for (i in shaderPaths.indices) {
                if (WorldRenderOptimization.isBlendShaderPath(shaderPaths[i])) {
                    blendIndices[bIdx++] = i
                } else {
                    opaqueIndices[oIdx++] = i
                }
            }
            WorldRenderOptimization.SplitRenderablePlan(
                primaryFaceIndices = opaqueIndices,
                blendFaceIndices = blendIndices,
                isMixed = true,
                primaryPriority = FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD,
                primaryWaterLayerMaskValues = if (isMirror) null else WaterRenderLayers.CASTER_LAYER_VALUES,
                blendPriority = FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES,
                blendWaterLayerMaskValues = WaterRenderLayers.NON_CASTER_LAYER_VALUES,
            )
        }

        blendCount > 0 -> WorldRenderOptimization.SplitRenderablePlan(
            primaryFaceIndices = IntArray(shaderPaths.size) { it },
            blendFaceIndices = IntArray(0),
            isMixed = false,
            primaryPriority = FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES,
            primaryWaterLayerMaskValues = if (isMirror) null else WaterRenderLayers.NON_CASTER_LAYER_VALUES,
            blendPriority = null,
            blendWaterLayerMaskValues = null,
        )

        else -> WorldRenderOptimization.SplitRenderablePlan(
            primaryFaceIndices = IntArray(shaderPaths.size) { it },
            blendFaceIndices = IntArray(0),
            isMixed = false,
            primaryPriority = FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD,
            primaryWaterLayerMaskValues = if (isMirror) null else WaterRenderLayers.CASTER_LAYER_VALUES,
            blendPriority = null,
            blendWaterLayerMaskValues = null,
        )
    }
}
