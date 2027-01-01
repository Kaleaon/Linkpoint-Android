package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import java.util.UUID
import kotlin.math.abs

/**
 * Canonical section identifiers mirroring `buildStudio.tabs[*].sections[*].id` in
 * `declutter-contracts.v1.json`.
 */
object BuildStudioSectionIds {
    // Create tab (4 sections)
    const val CREATE_REZ_PRIM = "create_rez_prim"
    const val CREATE_FOLIAGE = "create_foliage"
    const val CREATE_SELECTION_LINKING = "create_selection_linking"
    const val CREATE_SELECTED_ACTIONS = "create_selected_actions"

    // Object tab (2 sections)
    const val OBJECT_TRANSFORM = "object_transform"
    const val OBJECT_METADATA = "object_metadata"

    // Permissions tab (2 sections)
    const val PERMISSIONS_NEXT_OWNER = "permissions_next_owner"
    const val PERMISSIONS_SHARING = "permissions_sharing"

    // Shape tab (5 sections)
    const val SHAPE_CORE = "shape_core"
    const val SHAPE_CIRCULAR_PATH = "shape_circular_path"
    const val SHAPE_PATH_CUT = "shape_path_cut"
    const val SHAPE_TWIST_TAPER = "shape_twist_taper"
    const val SHAPE_SHEAR = "shape_shear"

    // Texture tab (5 sections)
    const val TEXTURE_BASE = "texture_base"
    const val TEXTURE_UV_OFFSETS = "texture_uv_offsets"
    const val TEXTURE_GLOW_OPACITY = "texture_glow_opacity"
    const val TEXTURE_LEGACY_MATERIAL = "texture_legacy_material"
    const val TEXTURE_PBR_PARAMETERS = "texture_pbr_parameters"

    // Contents tab (1 section)
    const val CONTENTS_INVENTORY = "contents_inventory"

    // Features tab (7 sections)
    const val FEATURES_REFLECTION_PROBE = "features_reflection_probe"
    const val FEATURES_ANIMESH = "features_animesh"
    const val FEATURES_POINT_LIGHT = "features_point_light"
    const val FEATURES_LIGHT_PROJECTOR = "features_light_projector"
    const val FEATURES_FLEXIBLE_PATH = "features_flexible_path"
    const val FEATURES_PHYSICS = "features_physics"
    const val FEATURES_PATHFINDING = "features_pathfinding"

    // Align tab (1 section)
    const val ALIGN_CONTROLS = "align_controls"
}

/** Deterministic test tags for Build Studio accordion headers and collapsed active badges. */
object BuildStudioSectionTestTags {
    fun section(sectionId: String): String = "build_section_$sectionId"

    fun badge(sectionId: String): String = "build_section_badge_$sectionId"
}

/**
 * Canonical descriptor for a single Build Studio collapsible section.
 * Mirrors `buildStudio.tabs[*].sections[*]` in `declutter-contracts.v1.json`.
 */
data class BuildStudioSectionDescriptor(
    val id: String,
    val label: String,
    val defaultExpanded: Boolean,
    val activeBadgeRule: String,
)

/**
 * Canonical descriptor for a single Build Studio tab's disclosure layout.
 * Mirrors `buildStudio.tabs[*]` in `declutter-contracts.v1.json`.
 */
data class BuildStudioTabDisclosureDescriptor(
    val id: String,
    val label: String,
    val defaultExpandedSectionId: String?,
    val sections: List<BuildStudioSectionDescriptor>,
)

/**
 * Top-level Build Studio accordion disclosure contract.
 * Mirrors `buildStudio` in `declutter-contracts.v1.json`.
 */
data class BuildStudioDisclosureContract(
    val maxDefaultExpandedSectionsPerTab: Int,
    val showActiveBadgeWhenCollapsed: Boolean,
    val preserveExpandedStateAcrossTabSwitches: Boolean,
    val resetExpandedStateOnSheetClose: Boolean,
    val tabs: List<BuildStudioTabDisclosureDescriptor>,
) {
    val defaultExpandedBySectionId: Map<String, Boolean> =
        tabs.flatMap { it.sections }.associate { it.id to it.defaultExpanded }
}

/** Canonical Build Studio accordion disclosure contract shared across UI and parity tests. */
val BUILD_STUDIO_DISCLOSURE_CONTRACT = BuildStudioDisclosureContract(
    maxDefaultExpandedSectionsPerTab = 1,
    showActiveBadgeWhenCollapsed = true,
    preserveExpandedStateAcrossTabSwitches = true,
    resetExpandedStateOnSheetClose = true,
    tabs = listOf(
        BuildStudioTabDisclosureDescriptor(
            id = "create",
            label = "Create",
            defaultExpandedSectionId = BuildStudioSectionIds.CREATE_REZ_PRIM,
            sections = listOf(
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.CREATE_REZ_PRIM,
                    label = "Rez Primitives",
                    defaultExpanded = true,
                    activeBadgeRule = "none",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.CREATE_FOLIAGE,
                    label = "Foliage Rezzer",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultFoliageSelection",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.CREATE_SELECTION_LINKING,
                    label = "Multi-Select & Linking",
                    defaultExpanded = false,
                    activeBadgeRule = "activeSelectionOrFilterCount",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.CREATE_SELECTED_ACTIONS,
                    label = "Selected Object Actions",
                    defaultExpanded = false,
                    activeBadgeRule = "activeCopyModeCount",
                ),
            ),
        ),
        BuildStudioTabDisclosureDescriptor(
            id = "object",
            label = "Object",
            defaultExpandedSectionId = BuildStudioSectionIds.OBJECT_TRANSFORM,
            sections = listOf(
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.OBJECT_TRANSFORM,
                    label = "Position, Size & Rotation",
                    defaultExpanded = true,
                    activeBadgeRule = "none",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.OBJECT_METADATA,
                    label = "Name, Description & Flags",
                    defaultExpanded = false,
                    activeBadgeRule = "hasNonDefaultFlags",
                ),
            ),
        ),
        BuildStudioTabDisclosureDescriptor(
            id = "permissions",
            label = "Permissions",
            defaultExpandedSectionId = BuildStudioSectionIds.PERMISSIONS_NEXT_OWNER,
            sections = listOf(
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.PERMISSIONS_NEXT_OWNER,
                    label = "Next Owner Permissions",
                    defaultExpanded = true,
                    activeBadgeRule = "none",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.PERMISSIONS_SHARING,
                    label = "Group & Everyone Access",
                    defaultExpanded = false,
                    activeBadgeRule = "hasSharedPermissions",
                ),
            ),
        ),
        BuildStudioTabDisclosureDescriptor(
            id = "shape",
            label = "Shape",
            defaultExpandedSectionId = BuildStudioSectionIds.SHAPE_CORE,
            sections = listOf(
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.SHAPE_CORE,
                    label = "Core Shape",
                    defaultExpanded = true,
                    activeBadgeRule = "nonDefaultHollowCount",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.SHAPE_CIRCULAR_PATH,
                    label = "Circular Path",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultCircularPathSliderCount",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.SHAPE_PATH_CUT,
                    label = "Path Cut",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultCutSliderCount",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.SHAPE_TWIST_TAPER,
                    label = "Twist & Taper",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultTwistTaperSliderCount",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.SHAPE_SHEAR,
                    label = "Shear",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultShearSliderCount",
                ),
            ),
        ),
        BuildStudioTabDisclosureDescriptor(
            id = "texture",
            label = "Texture",
            defaultExpandedSectionId = BuildStudioSectionIds.TEXTURE_BASE,
            sections = listOf(
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.TEXTURE_BASE,
                    label = "Base Texture",
                    defaultExpanded = true,
                    activeBadgeRule = "hasCustomTextureOrMaterial",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.TEXTURE_UV_OFFSETS,
                    label = "UV Offsets & Mapping",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultUvTransformCount",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.TEXTURE_GLOW_OPACITY,
                    label = "Glow, Tint & Opacity",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultGlowOpacityCount",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL,
                    label = "Legacy Material",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultLegacyMaterialCount",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.TEXTURE_PBR_PARAMETERS,
                    label = "PBR Parameters",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultPbrParameterCount",
                ),
            ),
        ),
        BuildStudioTabDisclosureDescriptor(
            id = "contents",
            label = "Contents",
            defaultExpandedSectionId = BuildStudioSectionIds.CONTENTS_INVENTORY,
            sections = listOf(
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.CONTENTS_INVENTORY,
                    label = "Object Contents",
                    defaultExpanded = true,
                    activeBadgeRule = "itemCount",
                ),
            ),
        ),
        BuildStudioTabDisclosureDescriptor(
            id = "features",
            label = "Features",
            defaultExpandedSectionId = null,
            sections = listOf(
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.FEATURES_REFLECTION_PROBE,
                    label = "Reflection Probe",
                    defaultExpanded = false,
                    activeBadgeRule = "whenEnabled",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.FEATURES_ANIMESH,
                    label = "Animated Mesh",
                    defaultExpanded = false,
                    activeBadgeRule = "whenEnabled",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.FEATURES_POINT_LIGHT,
                    label = "Point Light",
                    defaultExpanded = false,
                    activeBadgeRule = "whenEnabled",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.FEATURES_LIGHT_PROJECTOR,
                    label = "Light Projector",
                    defaultExpanded = false,
                    activeBadgeRule = "whenTextureAssigned",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.FEATURES_FLEXIBLE_PATH,
                    label = "Flexible Path",
                    defaultExpanded = false,
                    activeBadgeRule = "whenEnabled",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.FEATURES_PHYSICS,
                    label = "Physics",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultPhysicsSettings",
                ),
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.FEATURES_PATHFINDING,
                    label = "Pathfinding",
                    defaultExpanded = false,
                    activeBadgeRule = "nonDefaultPathfindingType",
                ),
            ),
        ),
        BuildStudioTabDisclosureDescriptor(
            id = "align",
            label = "Align",
            defaultExpandedSectionId = BuildStudioSectionIds.ALIGN_CONTROLS,
            sections = listOf(
                BuildStudioSectionDescriptor(
                    id = BuildStudioSectionIds.ALIGN_CONTROLS,
                    label = "Alignment & Distribution",
                    defaultExpanded = true,
                    activeBadgeRule = "none",
                ),
            ),
        ),
    ),
)

/**
 * Sheet-scoped expansion state for Build Studio's 27 contract accordion sections.
 *
 * - Stores only user-toggled overrides keyed by canonical section ID so untouched sections fall
 *   back to [BUILD_STUDIO_DISCLOSURE_CONTRACT] defaults.
 * - Preserves toggled states across tab switches while the sheet remains open.
 * - Clears all overrides via [reset] when the sheet closes.
 */
@Stable
class BuildStudioSectionState(
    private val defaultExpandedBySectionId: Map<String, Boolean> =
        BUILD_STUDIO_DISCLOSURE_CONTRACT.defaultExpandedBySectionId,
) {
    private val overrides = mutableStateMapOf<String, Boolean>()

    val overrideCount: Int
        get() = overrides.size

    fun isExpanded(sectionId: String): Boolean = overrides[sectionId] ?: defaultExpandedBySectionId[sectionId] ?: false

    fun setExpanded(sectionId: String, expanded: Boolean) {
        overrides[sectionId] = expanded
    }

    fun toggle(sectionId: String) {
        overrides[sectionId] = !isExpanded(sectionId)
    }

    fun reset() {
        overrides.clear()
    }
}

@Composable
fun rememberBuildStudioSectionState(): BuildStudioSectionState = remember { BuildStudioSectionState() }

/**
 * Pure Kotlin helpers that compute live active badge counts and flags for every
 * `activeBadgeRule` in [BUILD_STUDIO_DISCLOSURE_CONTRACT].
 */
object BuildStudioSectionBadges {
    private const val EPS = 0.001f

    fun hasNonDefaultFoliageSelection(selection: FoliageRezzerSelectionState): Boolean = selection.isGrassMode ||
        selection.selectedTreeSpeciesId != FoliageRezzerSelectionState.DEFAULT_SELECTED_TREE_SPECIES_ID ||
        selection.selectedGrassSpeciesId != FoliageRezzerSelectionState.DEFAULT_SELECTED_GRASS_SPECIES_ID

    fun activeSelectionOrFilterCount(
        multiSelectEnabled: Boolean,
        boxSelectEnabled: Boolean,
        effectiveSelectedCount: Int,
        gridSettings: BuildGridSettings?,
    ): Int {
        var count = 0
        if (multiSelectEnabled) count += 1
        if (boxSelectEnabled) count += 1
        if (effectiveSelectedCount > 1) count += 1
        if (gridSettings != null) {
            if (gridSettings.selectOwnedOnly) count += 1
            if (gridSettings.selectMovableOnly) count += 1
            if (!gridSettings.limitSelectDistance) count += 1
        }
        return count
    }

    fun activeCopyModeCount(selectionModes: BuildStudioSelectionModes): Int {
        if (!selectionModes.copySelectionEnabled) return 0
        var count = 1
        if (selectionModes.copySelectionKeepTool) count += 1
        if (!selectionModes.copySelectionCenterCopy) count += 1
        if (!selectionModes.copySelectionRotateCopy) count += 1
        return count
    }

    fun hasNonDefaultObjectFlags(
        physics: Boolean,
        phantom: Boolean,
        temporary: Boolean,
        castShadows: Boolean,
        isObjectLocked: Boolean,
        clickAction: Int,
        saleType: Int,
    ): Boolean = physics ||
        phantom ||
        temporary ||
        castShadows ||
        isObjectLocked ||
        clickAction != ClickAction.TOUCH ||
        saleType != 0

    fun hasSharedPermissions(
        shareWithGroup: Boolean,
        everyoneCopy: Boolean,
        everyoneMove: Boolean,
    ): Boolean = shareWithGroup || everyoneCopy || everyoneMove

    fun nonDefaultHollowCount(params: PrimParams): Int {
        var count = 0
        if (abs(params.profileHollow) > EPS) count += 1
        if ((params.profileCurve and BuildStudioShapeLogic.HOLLOW_SHAPE_MASK) != PrimHollowShape.DEFAULT.bits) count += 1
        return count
    }

    fun nonDefaultCircularPathSliderCount(params: PrimParams): Int {
        var count = 0
        if (abs(params.pathScaleX - 1.0f) > EPS) count += 1
        if (abs(params.pathScaleY - 0.25f) > EPS) count += 1
        if (abs(params.revolutions - 1.0f) > EPS) count += 1
        if (abs(params.radiusOffset) > EPS) count += 1
        if (abs(params.skew) > EPS) count += 1
        return count
    }

    fun nonDefaultCutSliderCount(params: PrimParams): Int {
        var count = 0
        if (abs(params.pathBegin) > EPS) count += 1
        if (abs(params.pathEnd - 1.0f) > EPS) count += 1
        if (abs(params.profileBegin) > EPS) count += 1
        if (abs(params.profileEnd - 1.0f) > EPS) count += 1
        return count
    }

    fun nonDefaultTwistTaperSliderCount(params: PrimParams): Int {
        var count = 0
        if (abs(params.twist) > EPS) count += 1
        if (abs(params.twistBegin) > EPS) count += 1
        if (abs(params.taperX) > EPS) count += 1
        if (abs(params.taperY) > EPS) count += 1
        return count
    }

    fun nonDefaultShearSliderCount(params: PrimParams): Int {
        var count = 0
        if (abs(params.shearX) > EPS) count += 1
        if (abs(params.shearY) > EPS) count += 1
        return count
    }

    fun hasCustomLegacyTexture(textureId: UUID?): Boolean = textureId != null &&
        textureId != Llsd.NIL_UUID &&
        textureId != FaceAppearance.NULL_ID &&
        textureId != FaceAppearance.BLANK_ID

    fun hasCustomPbrMaterial(materialId: UUID?): Boolean = materialId != null &&
        materialId != Llsd.NIL_UUID &&
        materialId != BLANK_MATERIAL_ASSET_ID

    fun nonDefaultUvTransformCount(
        repeatU: Float,
        repeatV: Float,
        offsetU: Float,
        offsetV: Float,
        rotationDeg: Float,
        texGen: Int,
    ): Int {
        var count = 0
        if (abs(repeatU - 1f) > EPS) count += 1
        if (abs(repeatV - 1f) > EPS) count += 1
        if (abs(offsetU) > EPS) count += 1
        if (abs(offsetV) > EPS) count += 1
        if (abs(rotationDeg) > EPS) count += 1
        if ((texGen and FaceAppearance.TEM_TEX_GEN_MASK) != 0) count += 1
        return count
    }

    fun nonDefaultGlowOpacityCount(
        glow: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
        alpha: Float,
        alphaMode: LegacyAlphaMode,
        fullbright: Boolean,
    ): Int {
        var count = 0
        if (abs(glow) > EPS) count += 1
        if (abs(tintR - 1f) > EPS || abs(tintG - 1f) > EPS || abs(tintB - 1f) > EPS) count += 1
        if (abs(alpha - 1f) > EPS) count += 1
        if (alphaMode != LegacyAlphaMode.NONE) count += 1
        if (fullbright) count += 1
        return count
    }

    fun nonDefaultLegacyMaterialCount(
        normMapUuidStr: String,
        specMapUuidStr: String,
        bumpiness: Int,
        shininess: Int,
        glossiness: Int,
        environment: Int,
    ): Int {
        var count = 0
        if (normMapUuidStr.isNotBlank()) count += 1
        if (specMapUuidStr.isNotBlank()) count += 1
        if (bumpiness != 0) count += 1
        if (shininess != 0) count += 1
        if (glossiness != 51) count += 1
        if (environment != 0) count += 1
        return count
    }

    fun nonDefaultPbrParameterCount(
        metallic: Float,
        roughness: Float,
        transparency: Float,
        baseR: Float,
        baseG: Float,
        baseB: Float,
        emissiveR: Float,
        emissiveG: Float,
        emissiveB: Float,
        alphaMode: AlphaMode,
        alphaCutoff: Float,
        doubleSided: Boolean,
        assignedTextureCount: Int,
    ): Int {
        var count = 0
        if (abs(metallic - 1f) > EPS) count += 1
        if (abs(roughness - 1f) > EPS) count += 1
        if (abs(transparency) > EPS) count += 1
        if (abs(baseR - 1f) > EPS || abs(baseG - 1f) > EPS || abs(baseB - 1f) > EPS) count += 1
        if (abs(emissiveR) > EPS || abs(emissiveG) > EPS || abs(emissiveB) > EPS) count += 1
        if (alphaMode != AlphaMode.OPAQUE) count += 1
        if (abs(alphaCutoff - 0.5f) > EPS) count += 1
        if (doubleSided) count += 1
        count += assignedTextureCount.coerceAtLeast(0)
        return count
    }

    fun contentsItemCount(items: List<*>?): Int = items?.size ?: 0

    fun hasNonDefaultPhysicsSettings(
        physicsData: ObjectPhysicsData?,
        physicalMaterial: Int,
    ): Boolean {
        val data = physicsData ?: ObjectPhysicsData.DEFAULT
        val normalizedMaterial = physicalMaterial and PhysicalMaterial.MASK
        return data.physicsShapeType != ObjectPhysicsData.PHYSICS_SHAPE_PRIM ||
            abs(data.density - ObjectPhysicsData.DEFAULT_DENSITY) > EPS ||
            abs(data.friction - ObjectPhysicsData.DEFAULT_FRICTION) > EPS ||
            abs(data.restitution - ObjectPhysicsData.DEFAULT_RESTITUTION) > EPS ||
            abs(data.gravityMultiplier - ObjectPhysicsData.DEFAULT_GRAVITY_MULTIPLIER) > EPS ||
            normalizedMaterial != PhysicalMaterial.WOOD
    }

    fun hasNonDefaultPathfindingType(useType: PathfindingLinksetUseType?): Boolean = useType != null &&
        useType != PathfindingLinksetUseType.UNKNOWN &&
        useType != PathfindingLinksetUseType.STATIC_OBSTACLE
}
