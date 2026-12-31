package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BuildStudioAccordionStateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun defaultExpandedSectionsMatchProgressiveDisclosureContract() {
        val state = BuildStudioAccordionState()

        // Primary default-expanded sections (at most one per tab)
        assertTrue(state.isExpanded(BuildStudioAccordionSections.CREATE_REZ_PRIM))
        assertTrue(state.isExpanded(BuildStudioAccordionSections.SHAPE_CORE))
        assertTrue(state.isExpanded(BuildStudioAccordionSections.TEXTURE_BASE))
        assertTrue(state.isExpanded(BuildStudioAccordionSections.TEXTURE_PBR_BASE))

        // Secondary Create sections collapsed by default
        assertFalse(state.isExpanded(BuildStudioAccordionSections.CREATE_FOLIAGE))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.CREATE_SELECTION_LINKING))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.CREATE_SELECTED_ACTIONS))

        // Secondary Shape sections collapsed by default
        assertFalse(state.isExpanded(BuildStudioAccordionSections.SHAPE_CIRCULAR_PATH))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.SHAPE_PATH_CUT))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.SHAPE_TWIST_TAPER))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.SHAPE_SHEAR))

        // Secondary Texture / PBR / Legacy Material sections collapsed by default
        assertFalse(state.isExpanded(BuildStudioAccordionSections.TEXTURE_UV_OFFSETS))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.TEXTURE_GLOW_OPACITY))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.TEXTURE_LEGACY_NORMAL_UV))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.TEXTURE_LEGACY_SPECULAR_UV))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.TEXTURE_LEGACY_REFLECTANCE))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.TEXTURE_PBR_SURFACE_OVERRIDES))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.TEXTURE_PBR_ALPHA_RENDERING))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.TEXTURE_PBR_TEXTURES))

        // All 7 Features sections collapsed by default
        assertFalse(state.isExpanded(BuildStudioAccordionSections.FEATURES_REFLECTION_PROBE))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.FEATURES_ANIMESH))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.FEATURES_POINT_LIGHT))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.FEATURES_LIGHT_PROJECTOR))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.FEATURES_FLEXIBLE_PATH))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.FEATURES_PHYSICS))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.FEATURES_PATHFINDING))
    }

    @Test
    fun toggleAndResetManageSessionStateCleanly() {
        val state = BuildStudioAccordionState()

        state.toggle(BuildStudioAccordionSections.SHAPE_TWIST_TAPER)
        state.toggle(BuildStudioAccordionSections.SHAPE_CORE)
        state.setExpanded(BuildStudioAccordionSections.FEATURES_POINT_LIGHT, true)

        assertTrue(state.isExpanded(BuildStudioAccordionSections.SHAPE_TWIST_TAPER))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.SHAPE_CORE))
        assertTrue(state.isExpanded(BuildStudioAccordionSections.FEATURES_POINT_LIGHT))

        state.reset()

        assertFalse(state.isExpanded(BuildStudioAccordionSections.SHAPE_TWIST_TAPER))
        assertTrue(state.isExpanded(BuildStudioAccordionSections.SHAPE_CORE))
        assertFalse(state.isExpanded(BuildStudioAccordionSections.FEATURES_POINT_LIGHT))
    }

    @Test
    fun shapeBadgeCountersDetectNonDefaultValues() {
        val defaults = PrimParams()
        assertEquals(0, BuildStudioAccordionBadgeLogic.pathCutActiveCount(defaults))
        assertEquals(0, BuildStudioAccordionBadgeLogic.twistTaperActiveCount(defaults))
        assertEquals(0, BuildStudioAccordionBadgeLogic.shearActiveCount(defaults))

        val modified = defaults.copy(
            pathBegin = 0.25f,
            profileEnd = 0.5f,
            twist = 45f,
            taperX = 0.5f,
            shearY = -0.25f,
            revolutions = 2.0f,
            skew = 0.3f,
        )
        assertEquals(2, BuildStudioAccordionBadgeLogic.pathCutActiveCount(modified))
        assertEquals(2, BuildStudioAccordionBadgeLogic.twistTaperActiveCount(modified))
        assertEquals(1, BuildStudioAccordionBadgeLogic.shearActiveCount(modified))
        assertTrue(BuildStudioAccordionBadgeLogic.circularPathActiveCount(modified) >= 2)
    }

    @Test
    fun featuresBadgeHelpersDetectNonDefaultPhysicsAndPathfinding() {
        assertFalse(
            BuildStudioAccordionBadgeLogic.hasNonDefaultPhysics(
                physicalMaterial = PhysicalMaterial.WOOD,
                physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
                physicsData = ObjectPhysicsData(),
            ),
        )
        assertTrue(
            BuildStudioAccordionBadgeLogic.hasNonDefaultPhysics(
                physicalMaterial = PhysicalMaterial.METAL,
                physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
                physicsData = ObjectPhysicsData(),
            ),
        )
        assertTrue(
            BuildStudioAccordionBadgeLogic.hasNonDefaultPhysics(
                physicalMaterial = PhysicalMaterial.WOOD,
                physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
                physicsData = ObjectPhysicsData(),
            ),
        )
        assertTrue(
            BuildStudioAccordionBadgeLogic.hasNonDefaultPhysics(
                physicalMaterial = PhysicalMaterial.WOOD,
                physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM,
                physicsData = ObjectPhysicsData(friction = 0.9f),
            ),
        )

        assertFalse(BuildStudioAccordionBadgeLogic.hasNonDefaultPathfinding(null))
        assertFalse(BuildStudioAccordionBadgeLogic.hasNonDefaultPathfinding(PathfindingLinksetUseType.UNKNOWN))
        assertFalse(BuildStudioAccordionBadgeLogic.hasNonDefaultPathfinding(PathfindingLinksetUseType.DYNAMIC_OBSTACLE))
        assertTrue(BuildStudioAccordionBadgeLogic.hasNonDefaultPathfinding(PathfindingLinksetUseType.WALKABLE))
    }

    @Test
    fun textureAndPbrBadgeCountersDetectNonDefaultValues() {
        assertEquals(
            0,
            BuildStudioAccordionBadgeLogic.uvTransformActiveCount("1.00", "1.00", 0f, 0f, 0f, FaceAppearance.TEX_GEN_DEFAULT),
        )
        assertEquals(
            4,
            BuildStudioAccordionBadgeLogic.uvTransformActiveCount("2.00", "1.00", 0.25f, 0f, 45f, FaceAppearance.TEX_GEN_PLANAR),
        )

        assertEquals(
            0,
            BuildStudioAccordionBadgeLogic.diffuseAppearanceActiveCount(0f, 1f, 1f, 1f, 1f, LegacyAlphaMode.BLEND, false),
        )
        assertEquals(
            3,
            BuildStudioAccordionBadgeLogic.diffuseAppearanceActiveCount(0.5f, 1f, 0.2f, 1f, 1f, LegacyAlphaMode.BLEND, true),
        )

        assertEquals(0, BuildStudioAccordionBadgeLogic.legacyReflectanceActiveCount(51, 0, 1f, 1f, 1f))
        assertEquals(2, BuildStudioAccordionBadgeLogic.legacyReflectanceActiveCount(128, 32, 1f, 1f, 1f))

        assertEquals(0, BuildStudioAccordionBadgeLogic.pbrSurfaceOverridesActiveCount(1f, 1f, 0f, 1f, 1f, 1f, 0f, 0f, 0f))
        assertEquals(3, BuildStudioAccordionBadgeLogic.pbrSurfaceOverridesActiveCount(0.5f, 1f, 20f, 1f, 1f, 1f, 0.4f, 0f, 0f))

        assertEquals(0, BuildStudioAccordionBadgeLogic.pbrAlphaRenderingActiveCount(GltfMaterial(), 0.5f))
        assertEquals(
            2,
            BuildStudioAccordionBadgeLogic.pbrAlphaRenderingActiveCount(
                GltfMaterial(alphaMode = AlphaMode.MASK, doubleSided = true),
                0.5f,
            ),
        )

        assertEquals(0, BuildStudioAccordionBadgeLogic.pbrTexturesActiveCount("", "", "", ""))
        assertEquals(2, BuildStudioAccordionBadgeLogic.pbrTexturesActiveCount("uuid-1", "", "uuid-2", ""))
    }

    @Test
    fun createBadgeCountersDetectActiveModes() {
        assertEquals(0, BuildStudioAccordionBadgeLogic.createSelectionLinkingActiveCount(false, false, null, 1))
        assertEquals(
            4,
            BuildStudioAccordionBadgeLogic.createSelectionLinkingActiveCount(
                multiSelectEnabled = true,
                boxSelectEnabled = true,
                gridSettings = BuildGridSettings(selectOwnedOnly = true),
                effectiveSelectedCount = 3,
            ),
        )

        assertEquals(0, BuildStudioAccordionBadgeLogic.createSelectedActionsActiveCount(BuildStudioSelectionModes()))
        assertEquals(
            2,
            BuildStudioAccordionBadgeLogic.createSelectedActionsActiveCount(
                BuildStudioSelectionModes(copySelectionEnabled = true, copySelectionCenterCopy = false),
            ),
        )
    }
}
