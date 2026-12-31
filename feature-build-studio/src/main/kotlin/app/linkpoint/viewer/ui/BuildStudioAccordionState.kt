package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlin.math.abs

/**
 * Canonical section IDs and default progressive-disclosure state for Build Studio tabs,
 * matching the `buildStudio` section of `docs/declutter-contracts.v1.json`.
 */
object BuildStudioAccordionSections {
    // Create tab
    const val CREATE_REZ_PRIM = "create_rez_prim"
    const val CREATE_FOLIAGE = "create_foliage"
    const val CREATE_SELECTION_LINKING = "create_selection_linking"
    const val CREATE_SELECTED_ACTIONS = "create_selected_actions"

    // Shape tab
    const val SHAPE_CORE = "shape_core"
    const val SHAPE_CIRCULAR_PATH = "shape_circular_path"
    const val SHAPE_PATH_CUT = "shape_path_cut"
    const val SHAPE_TWIST_TAPER = "shape_twist_taper"
    const val SHAPE_SHEAR = "shape_shear"

    // Texture tab (Legacy + PBR)
    const val TEXTURE_BASE = "texture_base"
    const val TEXTURE_UV_OFFSETS = "texture_uv_offsets"
    const val TEXTURE_GLOW_OPACITY = "texture_glow_opacity"
    const val TEXTURE_LEGACY_NORMAL_UV = "texture_legacy_normal_uv"
    const val TEXTURE_LEGACY_SPECULAR_UV = "texture_legacy_specular_uv"
    const val TEXTURE_LEGACY_REFLECTANCE = "texture_legacy_reflectance"
    const val TEXTURE_PBR_BASE = "texture_pbr_base"
    const val TEXTURE_PBR_SURFACE_OVERRIDES = "texture_pbr_surface_overrides"
    const val TEXTURE_PBR_ALPHA_RENDERING = "texture_pbr_alpha_rendering"
    const val TEXTURE_PBR_TEXTURES = "texture_pbr_textures"

    // Features tab (all 7 collapsed by default)
    const val FEATURES_REFLECTION_PROBE = "features_reflection_probe"
    const val FEATURES_ANIMESH = "features_animesh"
    const val FEATURES_POINT_LIGHT = "features_point_light"
    const val FEATURES_LIGHT_PROJECTOR = "features_light_projector"
    const val FEATURES_FLEXIBLE_PATH = "features_flexible_path"
    const val FEATURES_PHYSICS = "features_physics"
    const val FEATURES_PATHFINDING = "features_pathfinding"

    /**
     * At most one primary section is expanded per tab by default; all Features sections start
     * collapsed so the user scans compact headers with active-override badges first.
     */
    val DEFAULT_EXPANDED_IDS: Set<String> = setOf(
        CREATE_REZ_PRIM,
        SHAPE_CORE,
        TEXTURE_BASE,
        TEXTURE_PBR_BASE,
    )

    fun headerTestTag(sectionId: String): String = "build_accordion_$sectionId"

    fun activeBadgeTestTag(sectionId: String): String = "build_accordion_${sectionId}_active_badge"
}

/**
 * Session-scoped expand/collapse state for Build Studio [ThemedAccordionSection] blocks.
 *
 * Scoped to the `BuildStudioSheet` composition via `remember` (not `rememberSaveable`) so
 * expanded/collapsed sections persist across tab switches within the same Build Studio session
 * and reset cleanly to defaults whenever the sheet closes.
 */
@Stable
class BuildStudioAccordionState(
    defaultExpandedIds: Set<String> = BuildStudioAccordionSections.DEFAULT_EXPANDED_IDS,
) {
    private val defaultExpanded: Set<String> = defaultExpandedIds
    private val expandedMap = mutableStateMapOf<String, Boolean>().apply {
        for (id in defaultExpandedIds) {
            put(id, true)
        }
    }

    fun isExpanded(sectionId: String): Boolean = expandedMap[sectionId] ?: (sectionId in defaultExpanded)

    fun toggle(sectionId: String) {
        expandedMap[sectionId] = !isExpanded(sectionId)
    }

    fun setExpanded(
        sectionId: String,
        expanded: Boolean,
    ) {
        expandedMap[sectionId] = expanded
    }

    fun reset() {
        expandedMap.clear()
        for (id in defaultExpanded) {
            expandedMap[id] = true
        }
    }
}

@Composable
fun rememberBuildStudioAccordionState(): BuildStudioAccordionState = remember { BuildStudioAccordionState() }

/**
 * Pure-Kotlin active-override badge counters for Build Studio accordion headers so collapsed
 * sections surface non-default values or enabled features without requiring expansion.
 */
object BuildStudioAccordionBadgeLogic {
    private const val EPS = 0.005f

    fun circularPathActiveCount(params: PrimParams): Int {
        var count = 0
        if (abs(params.pathScaleX - 1.0f) > EPS) count += 1
        if (abs(params.pathScaleY - 0.25f) > EPS) count += 1
        if (abs(params.revolutions - 1.0f) > EPS) count += 1
        if (abs(params.radiusOffset) > EPS) count += 1
        if (abs(params.skew) > EPS) count += 1
        return count
    }

    fun pathCutActiveCount(params: PrimParams): Int {
        var count = 0
        if (params.pathBegin > EPS) count += 1
        if (params.pathEnd < 1.0f - EPS) count += 1
        if (params.profileBegin > EPS) count += 1
        if (params.profileEnd < 1.0f - EPS) count += 1
        return count
    }

    fun twistTaperActiveCount(params: PrimParams): Int {
        var count = 0
        if (abs(params.twist) > EPS) count += 1
        if (abs(params.twistBegin) > EPS) count += 1
        if (abs(params.taperX) > EPS) count += 1
        if (abs(params.taperY) > EPS) count += 1
        return count
    }

    fun shearActiveCount(params: PrimParams): Int {
        var count = 0
        if (abs(params.shearX) > EPS) count += 1
        if (abs(params.shearY) > EPS) count += 1
        return count
    }

    fun hasNonDefaultPhysics(
        physicalMaterial: Int,
        physicsShapeType: Int,
        physicsData: ObjectPhysicsData?,
    ): Boolean {
        if ((physicalMaterial and PhysicalMaterial.MASK) != PhysicalMaterial.WOOD) return true
        if (physicsShapeType != ObjectPhysicsData.PHYSICS_SHAPE_PRIM) return true
        val defaults = ObjectPhysicsData()
        val data = physicsData ?: return false
        return abs(data.density - defaults.density) > 0.5f ||
            abs(data.friction - defaults.friction) > EPS ||
            abs(data.restitution - defaults.restitution) > EPS ||
            abs(data.gravityMultiplier - defaults.gravityMultiplier) > EPS
    }

    fun hasNonDefaultPathfinding(useType: PathfindingLinksetUseType?): Boolean = useType != null &&
        useType != PathfindingLinksetUseType.UNKNOWN &&
        useType != PathfindingLinksetUseType.DYNAMIC_OBSTACLE

    fun uvTransformActiveCount(
        repU: String,
        repV: String,
        offU: Float,
        offV: Float,
        rotDeg: Float,
        texGen: Int = FaceAppearance.TEX_GEN_DEFAULT,
    ): Int {
        var count = 0
        val parsedU = LocaleFormatters.parseDecimalFloat(repU)
        val parsedV = LocaleFormatters.parseDecimalFloat(repV)
        if (parsedU != null && abs(parsedU - 1f) > EPS) count += 1
        if (parsedV != null && abs(parsedV - 1f) > EPS) count += 1
        if (abs(offU) > EPS) count += 1
        if (abs(offV) > EPS) count += 1
        if (abs(rotDeg) > 0.5f) count += 1
        if ((texGen and FaceAppearance.TEM_TEX_GEN_MASK) != FaceAppearance.TEX_GEN_DEFAULT) count += 1
        return count
    }

    fun diffuseAppearanceActiveCount(
        glow: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
        alpha: Float,
        diffuseAlphaMode: LegacyAlphaMode,
        fullbright: Boolean,
    ): Int {
        var count = 0
        if (glow > EPS) count += 1
        if (abs(tintR - 1f) > EPS || abs(tintG - 1f) > EPS || abs(tintB - 1f) > EPS) count += 1
        if (alpha < 1f - EPS) count += 1
        if (diffuseAlphaMode != LegacyAlphaMode.BLEND) count += 1
        if (fullbright) count += 1
        return count
    }

    fun legacyReflectanceActiveCount(
        glossiness: Int,
        environmentIntensity: Int,
        specR: Float,
        specG: Float,
        specB: Float,
    ): Int {
        var count = 0
        if (glossiness != 51) count += 1
        if (environmentIntensity != 0) count += 1
        if (abs(specR - 1f) > EPS || abs(specG - 1f) > EPS || abs(specB - 1f) > EPS) count += 1
        return count
    }

    fun pbrSurfaceOverridesActiveCount(
        metallic: Float,
        roughness: Float,
        transparency: Float,
        baseR: Float,
        baseG: Float,
        baseB: Float,
        emissiveR: Float,
        emissiveG: Float,
        emissiveB: Float,
    ): Int {
        var count = 0
        if (abs(metallic - 1f) > EPS) count += 1
        if (abs(roughness - 1f) > EPS) count += 1
        if (transparency > 0.5f) count += 1
        if (abs(baseR - 1f) > EPS || abs(baseG - 1f) > EPS || abs(baseB - 1f) > EPS) count += 1
        if (emissiveR > EPS || emissiveG > EPS || emissiveB > EPS) count += 1
        return count
    }

    fun pbrAlphaRenderingActiveCount(
        material: GltfMaterial,
        alphaCutoff: Float,
    ): Int {
        var count = 0
        if (material.alphaMode != AlphaMode.OPAQUE) count += 1
        if (abs(alphaCutoff - 0.5f) > EPS) count += 1
        if (material.doubleSided) count += 1
        return count
    }

    fun pbrTexturesActiveCount(
        baseColorStr: String,
        metallicRoughnessStr: String,
        normalStr: String,
        emissiveStr: String,
    ): Int {
        var count = 0
        if (baseColorStr.isNotBlank()) count += 1
        if (metallicRoughnessStr.isNotBlank()) count += 1
        if (normalStr.isNotBlank()) count += 1
        if (emissiveStr.isNotBlank()) count += 1
        return count
    }

    fun createSelectionLinkingActiveCount(
        multiSelectEnabled: Boolean,
        boxSelectEnabled: Boolean,
        gridSettings: BuildGridSettings?,
        effectiveSelectedCount: Int,
    ): Int {
        var count = 0
        if (multiSelectEnabled) count += 1
        if (boxSelectEnabled) count += 1
        if (gridSettings?.selectOwnedOnly == true) count += 1
        if (gridSettings?.selectMovableOnly == true) count += 1
        if (gridSettings?.limitSelectDistance == false) count += 1
        if (effectiveSelectedCount > 1) count += 1
        return count
    }

    fun createSelectedActionsActiveCount(selectionModes: BuildStudioSelectionModes): Int {
        var count = 0
        if (selectionModes.copySelectionEnabled) count += 1
        if (selectionModes.copySelectionKeepTool) count += 1
        if (!selectionModes.copySelectionCenterCopy) count += 1
        if (!selectionModes.copySelectionRotateCopy) count += 1
        return count
    }
}
