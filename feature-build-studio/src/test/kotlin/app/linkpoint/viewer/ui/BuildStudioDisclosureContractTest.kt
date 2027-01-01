package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BuildStudioDisclosureContractTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun contractDefinesEightTabsAndTwentySevenUniqueSections() {
        val contract = BUILD_STUDIO_DISCLOSURE_CONTRACT
        assertEquals(1, contract.maxDefaultExpandedSectionsPerTab)
        assertTrue(contract.showActiveBadgeWhenCollapsed)
        assertTrue(contract.preserveExpandedStateAcrossTabSwitches)
        assertTrue(contract.resetExpandedStateOnSheetClose)

        assertEquals(8, contract.tabs.size)
        val allSections = contract.tabs.flatMap { it.sections }
        assertEquals(27, allSections.size)
        assertEquals(27, allSections.map { it.id }.toSet().size)

        contract.tabs.forEach { tab ->
            val defaultExpanded = tab.sections.filter { it.defaultExpanded }
            assertTrue(
                "Tab '${tab.id}' must have at most ${contract.maxDefaultExpandedSectionsPerTab} default-expanded section",
                defaultExpanded.size <= contract.maxDefaultExpandedSectionsPerTab,
            )
            assertEquals(
                "Tab '${tab.id}' defaultExpandedSectionId must match its sole default-expanded section",
                tab.defaultExpandedSectionId,
                defaultExpanded.singleOrNull()?.id,
            )
        }

        val featuresTab = contract.tabs.single { it.id == "features" }
        assertNull(featuresTab.defaultExpandedSectionId)
        assertTrue(featuresTab.sections.none { it.defaultExpanded })
    }

    @Test
    fun sectionStateDefaultsToggleAndResetCleanly() {
        val state = BuildStudioSectionState()

        assertTrue(state.isExpanded(BuildStudioSectionIds.CREATE_REZ_PRIM))
        assertFalse(state.isExpanded(BuildStudioSectionIds.CREATE_FOLIAGE))
        assertFalse(state.isExpanded(BuildStudioSectionIds.FEATURES_POINT_LIGHT))
        assertEquals(0, state.overrideCount)

        state.toggle(BuildStudioSectionIds.CREATE_REZ_PRIM)
        state.toggle(BuildStudioSectionIds.CREATE_FOLIAGE)
        state.setExpanded(BuildStudioSectionIds.FEATURES_POINT_LIGHT, true)

        assertFalse(state.isExpanded(BuildStudioSectionIds.CREATE_REZ_PRIM))
        assertTrue(state.isExpanded(BuildStudioSectionIds.CREATE_FOLIAGE))
        assertTrue(state.isExpanded(BuildStudioSectionIds.FEATURES_POINT_LIGHT))
        assertEquals(3, state.overrideCount)

        state.reset()
        assertEquals(0, state.overrideCount)
        assertTrue(state.isExpanded(BuildStudioSectionIds.CREATE_REZ_PRIM))
        assertFalse(state.isExpanded(BuildStudioSectionIds.CREATE_FOLIAGE))
        assertFalse(state.isExpanded(BuildStudioSectionIds.FEATURES_POINT_LIGHT))
    }

    @Test
    fun badgeHelpersReportZeroForDefaultsAndCountsForOverrides() {
        assertFalse(BuildStudioSectionBadges.hasNonDefaultFoliageSelection(FoliageRezzerSelectionState()))
        assertTrue(
            BuildStudioSectionBadges.hasNonDefaultFoliageSelection(
                FoliageRezzerSelectionState(initialIsGrassMode = true),
            ),
        )

        assertEquals(
            0,
            BuildStudioSectionBadges.activeSelectionOrFilterCount(
                multiSelectEnabled = false,
                boxSelectEnabled = false,
                effectiveSelectedCount = 1,
                gridSettings = BuildGridSettings(),
            ),
        )
        assertEquals(
            4,
            BuildStudioSectionBadges.activeSelectionOrFilterCount(
                multiSelectEnabled = true,
                boxSelectEnabled = false,
                effectiveSelectedCount = 3,
                gridSettings = BuildGridSettings(selectOwnedOnly = true, limitSelectDistance = false),
            ),
        )

        assertEquals(0, BuildStudioSectionBadges.activeCopyModeCount(BuildStudioSelectionModes()))
        assertEquals(
            2,
            BuildStudioSectionBadges.activeCopyModeCount(
                BuildStudioSelectionModes(copySelectionEnabled = true, copySelectionKeepTool = true),
            ),
        )

        assertFalse(
            BuildStudioSectionBadges.hasNonDefaultObjectFlags(
                physics = false,
                phantom = false,
                temporary = false,
                castShadows = false,
                isObjectLocked = false,
                clickAction = ClickAction.TOUCH,
                saleType = 0,
            ),
        )
        assertTrue(
            BuildStudioSectionBadges.hasNonDefaultObjectFlags(
                physics = true,
                phantom = false,
                temporary = false,
                castShadows = false,
                isObjectLocked = false,
                clickAction = ClickAction.TOUCH,
                saleType = 0,
            ),
        )

        assertFalse(BuildStudioSectionBadges.hasSharedPermissions(false, false, false))
        assertTrue(BuildStudioSectionBadges.hasSharedPermissions(true, false, false))

        val defaultPrim = PrimParams()
        assertEquals(0, BuildStudioSectionBadges.nonDefaultHollowCount(defaultPrim))
        assertEquals(0, BuildStudioSectionBadges.nonDefaultCutSliderCount(defaultPrim))
        assertEquals(0, BuildStudioSectionBadges.nonDefaultTwistTaperSliderCount(defaultPrim))
        assertEquals(0, BuildStudioSectionBadges.nonDefaultShearSliderCount(defaultPrim))

        val customizedPrim = defaultPrim.copy(
            profileHollow = 0.25f,
            pathBegin = 0.1f,
            twist = 0.5f,
            shearX = 0.2f,
            revolutions = 2.0f,
        )
        assertEquals(1, BuildStudioSectionBadges.nonDefaultHollowCount(customizedPrim))
        assertEquals(1, BuildStudioSectionBadges.nonDefaultCutSliderCount(customizedPrim))
        assertEquals(1, BuildStudioSectionBadges.nonDefaultTwistTaperSliderCount(customizedPrim))
        assertEquals(1, BuildStudioSectionBadges.nonDefaultShearSliderCount(customizedPrim))
        assertTrue(BuildStudioSectionBadges.nonDefaultCircularPathSliderCount(customizedPrim) >= 1)

        assertFalse(BuildStudioSectionBadges.hasCustomLegacyTexture(null))
        assertFalse(BuildStudioSectionBadges.hasCustomLegacyTexture(Llsd.NIL_UUID))
        assertFalse(BuildStudioSectionBadges.hasCustomLegacyTexture(FaceAppearance.NULL_ID))
        assertFalse(BuildStudioSectionBadges.hasCustomLegacyTexture(FaceAppearance.BLANK_ID))
        assertTrue(BuildStudioSectionBadges.hasCustomLegacyTexture(UUID.randomUUID()))

        assertFalse(BuildStudioSectionBadges.hasCustomPbrMaterial(null))
        assertFalse(BuildStudioSectionBadges.hasCustomPbrMaterial(Llsd.NIL_UUID))
        assertFalse(BuildStudioSectionBadges.hasCustomPbrMaterial(BLANK_MATERIAL_ASSET_ID))
        assertTrue(BuildStudioSectionBadges.hasCustomPbrMaterial(UUID.randomUUID()))

        assertEquals(
            0,
            BuildStudioSectionBadges.nonDefaultUvTransformCount(
                repeatU = 1f,
                repeatV = 1f,
                offsetU = 0f,
                offsetV = 0f,
                rotationDeg = 0f,
                texGen = 0,
            ),
        )
        assertEquals(
            2,
            BuildStudioSectionBadges.nonDefaultUvTransformCount(
                repeatU = 2f,
                repeatV = 1f,
                offsetU = 0.5f,
                offsetV = 0f,
                rotationDeg = 0f,
                texGen = 0,
            ),
        )

        assertEquals(
            0,
            BuildStudioSectionBadges.nonDefaultGlowOpacityCount(
                glow = 0f,
                tintR = 1f,
                tintG = 1f,
                tintB = 1f,
                alpha = 1f,
                alphaMode = LegacyAlphaMode.NONE,
                fullbright = false,
            ),
        )
        assertEquals(
            3,
            BuildStudioSectionBadges.nonDefaultGlowOpacityCount(
                glow = 0.2f,
                tintR = 0.5f,
                tintG = 1f,
                tintB = 1f,
                alpha = 1f,
                alphaMode = LegacyAlphaMode.NONE,
                fullbright = true,
            ),
        )

        assertEquals(
            0,
            BuildStudioSectionBadges.nonDefaultLegacyMaterialCount(
                normMapUuidStr = "",
                specMapUuidStr = "",
                bumpiness = 0,
                shininess = 0,
                glossiness = 51,
                environment = 0,
            ),
        )
        assertEquals(
            2,
            BuildStudioSectionBadges.nonDefaultLegacyMaterialCount(
                normMapUuidStr = UUID.randomUUID().toString(),
                specMapUuidStr = "",
                bumpiness = 1,
                shininess = 0,
                glossiness = 51,
                environment = 0,
            ),
        )

        assertEquals(
            0,
            BuildStudioSectionBadges.nonDefaultPbrParameterCount(
                metallic = 1f,
                roughness = 1f,
                transparency = 0f,
                baseR = 1f,
                baseG = 1f,
                baseB = 1f,
                emissiveR = 0f,
                emissiveG = 0f,
                emissiveB = 0f,
                alphaMode = AlphaMode.OPAQUE,
                alphaCutoff = 0.5f,
                doubleSided = false,
                assignedTextureCount = 0,
            ),
        )
        assertEquals(
            3,
            BuildStudioSectionBadges.nonDefaultPbrParameterCount(
                metallic = 0.5f,
                roughness = 1f,
                transparency = 0f,
                baseR = 1f,
                baseG = 1f,
                baseB = 1f,
                emissiveR = 0f,
                emissiveG = 0f,
                emissiveB = 0f,
                alphaMode = AlphaMode.BLEND,
                alphaCutoff = 0.5f,
                doubleSided = true,
                assignedTextureCount = 0,
            ),
        )

        assertEquals(0, BuildStudioSectionBadges.contentsItemCount(null))
        assertEquals(2, BuildStudioSectionBadges.contentsItemCount(listOf("a", "b")))

        assertFalse(
            BuildStudioSectionBadges.hasNonDefaultPhysicsSettings(
                physicsData = ObjectPhysicsData.DEFAULT,
                physicalMaterial = PhysicalMaterial.WOOD,
            ),
        )
        assertTrue(
            BuildStudioSectionBadges.hasNonDefaultPhysicsSettings(
                physicsData = ObjectPhysicsData.DEFAULT.copy(friction = 0.9f),
                physicalMaterial = PhysicalMaterial.WOOD,
            ),
        )

        assertFalse(BuildStudioSectionBadges.hasNonDefaultPathfindingType(null))
        assertFalse(BuildStudioSectionBadges.hasNonDefaultPathfindingType(PathfindingLinksetUseType.STATIC_OBSTACLE))
        assertTrue(BuildStudioSectionBadges.hasNonDefaultPathfindingType(PathfindingLinksetUseType.WALKABLE))
    }
}
