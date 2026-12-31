package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying progressive-disclosure [ThemedAccordionSection]
 * contracts across Build Studio's Shape, Features, Texture (Legacy & PBR), and Create tabs.
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioAccordionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun shapeTabDefaultsCoreExpandedSecondaryCollapsedWithBadgesAndTalkBackSemantics() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        var currentParams by mutableStateOf(prim.params.copy(pathBegin = 0.25f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = backend,
                        selectedObject = prim,
                        shapeParams = currentParams,
                        onShapeParamsChange = { currentParams = it },
                        canModifyObject = true,
                        readOnlyMsg = "Read-only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordShapeEdit = { _, _ -> },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val coreHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.SHAPE_CORE))
        val _ = coreHeader.assertExists()
        val _ = coreHeader.assertHeightIsAtLeast(48.dp)
        val _ = coreHeader.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = coreHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        // Core Shape controls are visible by default
        val _ = composeRule.onNodeWithTag("build_prim_preset_box").assertExists()

        // Secondary sections are collapsed by default
        val pathCutHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.SHAPE_PATH_CUT))
        val _ = pathCutHeader.performScrollTo()
        val _ = pathCutHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        val _ = pathCutHeader.assertHeightIsAtLeast(48.dp)

        // Active override badge surfaces non-default pathBegin while collapsed
        val _ = composeRule
            .onNodeWithTag(
                BuildStudioAccordionSections.activeBadgeTestTag(BuildStudioAccordionSections.SHAPE_PATH_CUT),
                useUnmergedTree = true,
            )
            .assertExists()

        // Expanding toggles StateDescription to Expanded
        val _ = pathCutHeader.performClick()
        composeRule.waitForIdle()
        val _ = pathCutHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }

    @Test
    fun featuresTabDefaultsAllSectionsCollapsedAndSurfacesActiveOverrideBadge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(
            localId = 42L,
            fullId = UUID.randomUUID(),
            light = LightParams(
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                intensity = 1f,
                radius = 5f,
                falloff = 0.75f,
                cutoff = 0f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioFeaturesTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = null,
                        inventoryState = InventoryState(),
                        capabilities = emptyMap(),
                        isConnected = true,
                        host = app.host,
                        onOpenAssetPicker = { _, _, _ -> },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        // All feature sections start collapsed
        val lightHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.FEATURES_POINT_LIGHT))
        val _ = lightHeader.performScrollTo()
        val _ = lightHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        val _ = lightHeader.assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("features_light_toggle").assertDoesNotExist()

        // Active override dot badge is visible because point light is enabled
        val _ = composeRule
            .onNodeWithTag(
                BuildStudioAccordionSections.activeBadgeTestTag(BuildStudioAccordionSections.FEATURES_POINT_LIGHT),
                useUnmergedTree = true,
            )
            .assertExists()

        // Tapping header expands and reveals controls
        val _ = lightHeader.performClick()
        composeRule.waitForIdle()
        val _ = lightHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        val _ = composeRule.onNodeWithTag("features_light_toggle").assertExists()
    }

    @Test
    fun textureTabDefaultsBaseExpandedSecondaryCollapsedInLegacyAndPbrModes() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        val baseTe = prim.textures!!
        val glowingFace = baseTe.default.copy(glow = 0.5f, fullbright = true)
        val glowingPrim = prim.copy(textures = baseTe.copyWithDefault(glowingFace))
        val extendedFields = createBuildStudioExtendedFields(
            restoredSnapshot = null,
            baselineObject = glowingPrim,
            inspectInfo = null,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = backend,
                        selectedObject = glowingPrim,
                        effectiveSelectedIds = listOf(glowingPrim.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = -1,
                        extendedFields = extendedFields,
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = true,
                        readOnlyMsg = "Read-only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> },
                        onStatus = { _, _ -> },
                        onClose = {},
                    )
                }
            }
        }

        // Legacy Diffuse: Base Texture expanded; UV Offsets & Glow/Tint/Opacity collapsed
        val baseHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.TEXTURE_BASE))
        val _ = baseHeader.performScrollTo()
        val _ = baseHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        val uvHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.TEXTURE_UV_OFFSETS))
        val _ = uvHeader.performScrollTo()
        val _ = uvHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        composeRule.onNodeWithTag("build_repeat_u").assertDoesNotExist()

        val glowHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.TEXTURE_GLOW_OPACITY))
        val _ = glowHeader.performScrollTo()
        val _ = glowHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        val _ = composeRule
            .onNodeWithTag(
                BuildStudioAccordionSections.activeBadgeTestTag(BuildStudioAccordionSections.TEXTURE_GLOW_OPACITY),
                useUnmergedTree = true,
            )
            .assertExists()

        // Expanding UV Offsets reveals Repeat U/V controls
        val _ = uvHeader.performScrollTo()
        val _ = uvHeader.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_repeat_u").assertExists()

        // Switch to PBR mode: Base Material expanded, Surface Overrides / Alpha / PBR Textures collapsed
        val pbrToggle = composeRule.onNodeWithTag("build_texture_mode_pbr")
        val _ = pbrToggle.performScrollTo()
        val _ = pbrToggle.performClick()
        composeRule.waitForIdle()

        val pbrBaseHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.TEXTURE_PBR_BASE))
        val _ = pbrBaseHeader.performScrollTo()
        val _ = pbrBaseHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        val pbrSurfaceHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.TEXTURE_PBR_SURFACE_OVERRIDES))
        val _ = pbrSurfaceHeader.performScrollTo()
        val _ = pbrSurfaceHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        composeRule.onNodeWithTag("build_pbr_metallic").assertDoesNotExist()
    }

    @Test
    fun accordionStatePersistsAcrossTabSwitchesAndResetsWhenSheetCloses() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(localId = 77L, fullId = UUID.randomUUID(), params = PrimParams())
        var sheetOpen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (sheetOpen) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = selected,
                        onClose = { sheetOpen = false },
                    )
                }
            }
        }

        // Switch to Shape tab and expand Shear (collapsed by default)
        val shapeTab = composeRule.onNodeWithTag("build_tab_shape")
        val _ = shapeTab.performScrollTo()
        val _ = shapeTab.performClick()
        composeRule.waitForIdle()

        val shearHeader = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.SHAPE_SHEAR))
        val _ = shearHeader.performScrollTo()
        val _ = shearHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        val _ = shearHeader.performClick()
        composeRule.waitForIdle()
        val _ = shearHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        // Switch to Features tab and back to Shape tab -> Shear stays Expanded
        val featuresTab = composeRule.onNodeWithTag("build_tab_features")
        val _ = featuresTab.performScrollTo()
        val _ = featuresTab.performClick()
        composeRule.waitForIdle()

        val _ = shapeTab.performScrollTo()
        val _ = shapeTab.performClick()
        composeRule.waitForIdle()
        val _ = shearHeader.performScrollTo()
        val _ = shearHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        // Close and reopen BuildStudioSheet -> Shear resets to Collapsed
        sheetOpen = false
        composeRule.waitForIdle()
        sheetOpen = true
        composeRule.waitForIdle()

        val _ = shapeTab.performScrollTo()
        val _ = shapeTab.performClick()
        composeRule.waitForIdle()
        val _ = shearHeader.performScrollTo()
        val _ = shearHeader.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
    }
}
