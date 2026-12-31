package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BuildStudioFeaturesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectingObjectShowsFeaturesTabAndSelectsViaSubViewRegistry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(localId = 42L, fullId = UUID.randomUUID())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = selected,
                    onClose = {},
                )
            }
        }

        val featuresTab = composeRule.onNodeWithTag("build_tab_features")
        val _ = featuresTab.assertExists()
        val _ = featuresTab.performScrollTo()
        val _ = featuresTab.performClick()
        composeRule.waitForIdle()

        assertEquals("features", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_BUILD))
        val _ = composeRule.onNodeWithTag("build_features_tab").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_card").assertExists()
        val _ = composeRule.onNodeWithTag("features_animesh_card").assertExists()
        val _ = composeRule.onNodeWithTag("features_light_card").assertExists()
        val _ = composeRule.onNodeWithTag("features_projector_card").assertExists()
        val _ = composeRule.onNodeWithTag("features_flexible_card").assertExists()
        val _ = composeRule.onNodeWithTag("features_physics_card").assertExists()
    }

    @Test
    fun disconnectedFeaturesTabDisablesMutationsAndShowsUnknownPhysicsFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(localId = 42L, fullId = UUID.randomUUID())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioFeaturesTab(
                    backend = LiveSessionBuildBackend(
                        session = app.host.session,
                        disconnectedMessage = "Disconnected",
                    ),
                    selectedObject = selected,
                    inspectInfo = null,
                    inventoryState = InventoryState(),
                    capabilities = emptyMap(),
                    isConnected = false,
                    host = app.host,
                    accordionState = BuildStudioAccordionState(
                        defaultExpandedIds = setOf(
                            BuildStudioAccordionSections.FEATURES_REFLECTION_PROBE,
                            BuildStudioAccordionSections.FEATURES_ANIMESH,
                            BuildStudioAccordionSections.FEATURES_POINT_LIGHT,
                            BuildStudioAccordionSections.FEATURES_LIGHT_PROJECTOR,
                            BuildStudioAccordionSections.FEATURES_FLEXIBLE_PATH,
                            BuildStudioAccordionSections.FEATURES_PHYSICS,
                        ),
                    ),
                    onOpenAssetPicker = { _, _, _ -> },
                    onStatus = { _, _ -> },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("features_status_banner").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_animesh_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_light_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_projector_pick").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_flexible_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_physics_material_wood").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_physics_apply").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_physics_current_shape")
            .assertTextContains(BuildStudioFeaturesLogic.UNKNOWN_VALUE, substring = true)
        val _ = composeRule.onNodeWithTag("features_physics_unavailable_note").assertExists()
    }

    @Test
    fun noModifyPermissionDisablesAllFeaturesMutationsEvenWhenConnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(localId = 55L, fullId = objId)
        val noModInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID.randomUUID(),
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioFeaturesTab(
                    backend = LiveSessionBuildBackend(
                        session = app.host.session,
                        disconnectedMessage = "Disconnected",
                    ),
                    selectedObject = selected,
                    inspectInfo = noModInfo,
                    inventoryState = InventoryState(),
                    capabilities = mapOf("GetObjectPhysicsData" to "https://sim.example.org/cap/physics"),
                    isConnected = true,
                    host = app.host,
                    accordionState = BuildStudioAccordionState(
                        defaultExpandedIds = setOf(
                            BuildStudioAccordionSections.FEATURES_REFLECTION_PROBE,
                            BuildStudioAccordionSections.FEATURES_ANIMESH,
                            BuildStudioAccordionSections.FEATURES_POINT_LIGHT,
                            BuildStudioAccordionSections.FEATURES_LIGHT_PROJECTOR,
                            BuildStudioAccordionSections.FEATURES_FLEXIBLE_PATH,
                            BuildStudioAccordionSections.FEATURES_PHYSICS,
                        ),
                    ),
                    onOpenAssetPicker = { _, _, _ -> },
                    onStatus = { _, _ -> },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("features_status_banner").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_animesh_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_light_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_projector_pick").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_flexible_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_physics_material_stone").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_physics_material_metal").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_physics_shape_convex").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_physics_apply").assertIsNotEnabled()
    }

    @Test
    fun meshObjectDisablesReflectionProbeAndChildPrimDisablesAnimesh() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(
            localId = 66L,
            fullId = objId,
            parentId = 10L,
            sculpt = SculptInfo(UUID.randomUUID(), 5),
        )
        val modifiableInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID.randomUUID(),
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
            everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioFeaturesTab(
                    backend = LiveSessionBuildBackend(
                        session = app.host.session,
                        disconnectedMessage = "Disconnected",
                    ),
                    selectedObject = selected,
                    inspectInfo = modifiableInfo,
                    inventoryState = InventoryState(),
                    capabilities = emptyMap(),
                    isConnected = true,
                    host = app.host,
                    onOpenAssetPicker = { _, _, _ -> },
                    onStatus = { _, _ -> },
                )
            }
        }

        expandFeatureAccordions(
            BuildStudioAccordionSections.FEATURES_REFLECTION_PROBE,
            BuildStudioAccordionSections.FEATURES_ANIMESH,
            scroll = false,
        )
        val _ = composeRule.onNodeWithTag("features_reflection_probe_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_mesh_note").assertExists()
        val _ = composeRule.onNodeWithTag("features_animesh_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("features_animesh_note").assertTextContains(
            app.getString(R.string.world_build_studio_features_animesh_child_disabled),
            substring = true,
        )
    }

    @Test
    fun reflectionProbeNearClipValidatesInputAndClearsErrorOnEdit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val invalidNumberMsg = app.getString(R.string.world_build_studio_features_invalid_number)
        val objId = UUID.randomUUID()
        val selected = SimObject(
            localId = 88L,
            fullId = objId,
            reflectionProbe = ReflectionProbeParams(
                ambiance = 0.35f,
                clipDistance = 0.25f,
                isBox = true,
                isDynamic = true,
                isMirror = false,
            ),
        )
        val modifiableInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID.randomUUID(),
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
            everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    BuildStudioFeaturesTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = modifiableInfo,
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
        composeRule.waitForIdle()
        expandFeatureAccordions(BuildStudioAccordionSections.FEATURES_REFLECTION_PROBE)

        val _ = composeRule.onNodeWithTag("features_reflection_probe_volume_sphere").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_volume_box").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_update_static").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_update_dynamic").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_update_mirror").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_update_dynamic_mirror").assertExists()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_ambiance").assertExists()

        val nearClipNode = composeRule.onNodeWithTag("features_reflection_probe_near_clip")
        val _ = nearClipNode.performScrollTo()
        nearClipNode.performTextReplacement("bad")
        val applyNode = composeRule.onNodeWithTag("features_reflection_probe_apply")
        val _ = applyNode.performScrollTo()
        val _ = applyNode.performClick()
        composeRule.waitForIdle()

        val hasInvalidError = SemanticsMatcher.expectValue(SemanticsProperties.Error, invalidNumberMsg)
        val hasNoError = SemanticsMatcher.keyNotDefined(SemanticsProperties.Error)
        val _ = nearClipNode.assert(hasInvalidError)

        nearClipNode.performTextReplacement("0.5")
        composeRule.waitForIdle()
        val _ = nearClipNode.assert(hasNoError)
    }

    @Test
    fun physicalMaterialChipsSelectUpdateBackendRecordSnapshotAndReplayUndo() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val offlineState = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(offlineState)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = offlineState.primarySelectedPrim()!!
        val recordedEdits = mutableListOf<Pair<BuildFeaturesSnapshot, BuildFeaturesSnapshot>>()
        val statuses = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    BuildStudioFeaturesTab(
                        backend = backend,
                        selectedObject = prim,
                        inspectInfo = offlineState.inspectInfoFor(prim.localId),
                        inventoryState = InventoryState(),
                        capabilities = emptyMap(),
                        isConnected = true,
                        host = app.host,
                        onOpenAssetPicker = { _, _, _ -> },
                        onStatus = { msg, err -> statuses += msg to err },
                        onRecordFeatureEdit = { before, after -> recordedEdits += before to after },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        expandFeatureAccordions(BuildStudioAccordionSections.FEATURES_PHYSICS)

        val _ = composeRule.onNodeWithTag("features_physics_material_wood").assertIsSelected()
        val _ = composeRule.onNodeWithTag("features_physics_current_material")
            .assertTextContains(app.getString(R.string.world_build_studio_features_physics_material_wood), substring = true)

        val metalChip = composeRule.onNodeWithTag("features_physics_material_metal")
        val _ = metalChip.performScrollTo()
        val _ = metalChip.performClick()
        composeRule.waitForIdle()

        assertEquals(PhysicalMaterial.METAL, offlineState.scene.get(prim.localId)?.physicalMaterial)
        val _ = metalChip.assertIsSelected()
        val _ = composeRule.onNodeWithTag("features_physics_material_wood").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("features_physics_current_material")
            .assertTextContains(app.getString(R.string.world_build_studio_features_physics_material_metal), substring = true)
        assertEquals(1, recordedEdits.size)
        assertEquals(PhysicalMaterial.WOOD, recordedEdits.single().first.physicalMaterial)
        assertEquals(PhysicalMaterial.METAL, recordedEdits.single().second.physicalMaterial)
        assertTrue(statuses.any { !it.second && it.first == app.getString(R.string.world_build_studio_features_physics_material_updated) })

        val baseSnapshot = BuildObjectSnapshot(
            position = prim.position,
            rotationEulerDeg = prim.rotation.toEulerDegrees(),
            scale = prim.scale,
            params = prim.params,
            texture = BuildTextureSnapshot.from(prim.textures),
            features = recordedEdits.single().second,
            flags = BuildObjectFlagsSnapshot.fromUpdateFlags(prim.updateFlags),
            sale = BuildSaleSnapshot(0, 0),
            kind = BuildEditKind.FEATURES,
        )
        val undoTarget = baseSnapshot.copy(features = recordedEdits.single().first)
        assertTrue(
            replayBuildSnapshotToSimulator(
                backend = backend,
                localId = prim.localId,
                replayKind = BuildEditKind.FEATURES,
                from = baseSnapshot,
                target = undoTarget,
                onDisconnected = {},
            ),
        )
        assertEquals(PhysicalMaterial.WOOD, offlineState.scene.get(prim.localId)?.physicalMaterial)
    }

    @Test
    fun unknownLegacyPhysicalMaterialShowsFallbackWithNoChipSelected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(
            localId = 91L,
            fullId = objId,
            physicalMaterial = 7, // Legacy LL_MCODE_LIGHT
        )
        val modifiableInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID.randomUUID(),
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
            everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    BuildStudioFeaturesTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = modifiableInfo,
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
        composeRule.waitForIdle()
        expandFeatureAccordions(BuildStudioAccordionSections.FEATURES_PHYSICS)

        val _ = composeRule.onNodeWithTag("features_physics_current_material")
            .assertTextContains(BuildStudioFeaturesLogic.UNKNOWN_VALUE, substring = true)
        for (tag in listOf(
            "features_physics_material_stone",
            "features_physics_material_metal",
            "features_physics_material_glass",
            "features_physics_material_wood",
            "features_physics_material_flesh",
            "features_physics_material_plastic",
            "features_physics_material_rubber",
        )) {
            val _ = composeRule.onNodeWithTag(tag).assertIsNotSelected()
        }
    }

    @Test
    fun numericFieldRowsRenderHorizontallyWhenWide() {
        setEditableFeaturesTab(containerWidth = 420.dp)

        assertHorizontalRow(
            listOf(
                "features_flexible_force_x",
                "features_flexible_force_y",
                "features_flexible_force_z",
            ),
            minGap = 4.dp,
        )
        assertHorizontalRow(
            listOf(
                "features_physics_density",
                "features_physics_friction",
            ),
            minGap = 6.dp,
        )
        assertHorizontalRow(
            listOf(
                "features_physics_restitution",
                "features_physics_gravity",
            ),
            minGap = 6.dp,
        )
    }

    @Test
    fun numericFieldRowsSplitAtIntermediateWidthBetween320And360Dp() {
        setEditableFeaturesTab(containerWidth = 370.dp)

        assertVerticalColumn(
            listOf(
                "features_flexible_force_x",
                "features_flexible_force_y",
                "features_flexible_force_z",
            ),
        )
        assertHorizontalRow(
            listOf(
                "features_physics_density",
                "features_physics_friction",
            ),
            minGap = 6.dp,
        )
        assertHorizontalRow(
            listOf(
                "features_physics_restitution",
                "features_physics_gravity",
            ),
            minGap = 6.dp,
        )
    }

    @Test
    fun numericFieldRowsStackVerticallyWhenNarrow() {
        setEditableFeaturesTab(containerWidth = 300.dp)

        assertVerticalColumn(
            listOf(
                "features_flexible_force_x",
                "features_flexible_force_y",
                "features_flexible_force_z",
            ),
        )
        assertVerticalColumn(
            listOf(
                "features_physics_density",
                "features_physics_friction",
            ),
        )
        assertVerticalColumn(
            listOf(
                "features_physics_restitution",
                "features_physics_gravity",
            ),
        )
    }

    @Test
    fun numericFieldRowsAndReflectionProbeNearClipStackAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(
            localId = 89L,
            fullId = objId,
            hasFlexible = true,
            flexible = FlexibleParams(),
            reflectionProbe = ReflectionProbeParams(
                ambiance = 0.35f,
                clipDistance = 0.25f,
                isBox = true,
                isDynamic = true,
                isMirror = false,
            ),
        )
        val modifiableInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID.randomUUID(),
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
            everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(420.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        BuildStudioFeaturesTab(
                            backend = LiveSessionBuildBackend(
                                session = app.host.session,
                                disconnectedMessage = "Disconnected",
                            ),
                            selectedObject = selected,
                            inspectInfo = modifiableInfo,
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
        }
        composeRule.waitForIdle()
        expandFeatureAccordions(
            BuildStudioAccordionSections.FEATURES_REFLECTION_PROBE,
            BuildStudioAccordionSections.FEATURES_FLEXIBLE_PATH,
            BuildStudioAccordionSections.FEATURES_PHYSICS,
        )

        assertVerticalColumn(
            listOf(
                "features_reflection_probe_near_clip",
                "features_reflection_probe_apply",
            ),
        )
        assertVerticalColumn(
            listOf(
                "features_flexible_force_x",
                "features_flexible_force_y",
                "features_flexible_force_z",
            ),
        )
        assertVerticalColumn(
            listOf(
                "features_physics_density",
                "features_physics_friction",
            ),
        )
        assertVerticalColumn(
            listOf(
                "features_physics_restitution",
                "features_physics_gravity",
            ),
        )
    }

    @Test
    fun numericFieldRowsAcceptDecimalUpdatesAndDisplayValidationErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val invalidNumberMsg = app.getString(R.string.world_build_studio_features_invalid_number)
        setEditableFeaturesTab(containerWidth = 420.dp)

        val updates = listOf(
            "features_flexible_force_x" to "1.25",
            "features_flexible_force_y" to "-2.5",
            "features_flexible_force_z" to "3.75",
            "features_physics_density" to "950.5",
            "features_physics_friction" to "0.45",
            "features_physics_restitution" to "0.35",
            "features_physics_gravity" to "1.15",
        )
        for ((tag, value) in updates) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            node.performTextReplacement(value)
            val _ = node.assertTextContains(value)
        }

        val flexibleTags = listOf(
            "features_flexible_force_x",
            "features_flexible_force_y",
            "features_flexible_force_z",
        )
        val flexX = composeRule.onNodeWithTag("features_flexible_force_x")
        val _ = flexX.performScrollTo()
        flexX.performTextReplacement("bad")
        val flexApply = composeRule.onNodeWithTag("features_flexible_apply")
        val _ = flexApply.performScrollTo()
        val _ = flexApply.performClick()
        composeRule.waitForIdle()

        val hasInvalidError = SemanticsMatcher.expectValue(SemanticsProperties.Error, invalidNumberMsg)
        val hasNoError = SemanticsMatcher.keyNotDefined(SemanticsProperties.Error)
        for (tag in flexibleTags) {
            val _ = composeRule.onNodeWithTag(tag).assert(hasInvalidError)
        }

        val _ = flexX.performScrollTo()
        flexX.performTextReplacement("0.5")
        composeRule.waitForIdle()
        for (tag in flexibleTags) {
            val _ = composeRule.onNodeWithTag(tag).assert(hasNoError)
        }

        val physicsTags = listOf(
            "features_physics_density",
            "features_physics_friction",
            "features_physics_restitution",
            "features_physics_gravity",
        )
        val densityNode = composeRule.onNodeWithTag("features_physics_density")
        val _ = densityNode.performScrollTo()
        densityNode.performTextReplacement("bad")
        val physicsApply = composeRule.onNodeWithTag("features_physics_apply")
        val _ = physicsApply.performScrollTo()
        val _ = physicsApply.performClick()
        composeRule.waitForIdle()

        for (tag in physicsTags) {
            val _ = composeRule.onNodeWithTag(tag).assert(hasInvalidError)
        }

        val _ = densityNode.performScrollTo()
        densityNode.performTextReplacement("1000")
        composeRule.waitForIdle()
        for (tag in physicsTags) {
            val _ = composeRule.onNodeWithTag(tag).assert(hasNoError)
        }
    }

    private fun setEditableFeaturesTab(containerWidth: Dp) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(
            localId = 77L,
            fullId = objId,
            hasFlexible = true,
            flexible = FlexibleParams(),
        )
        val modifiableInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID.randomUUID(),
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
            everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(containerWidth)
                        .verticalScroll(rememberScrollState()),
                ) {
                    BuildStudioFeaturesTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = modifiableInfo,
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
        composeRule.waitForIdle()
        expandFeatureAccordions(
            BuildStudioAccordionSections.FEATURES_FLEXIBLE_PATH,
            BuildStudioAccordionSections.FEATURES_PHYSICS,
        )
    }

    private fun expandFeatureAccordions(vararg sectionIds: String, scroll: Boolean = true) {
        for (sectionId in sectionIds) {
            val node = composeRule.onNodeWithTag(BuildStudioAccordionSections.headerTestTag(sectionId))
            val _ = if (scroll) node.performScrollTo().performClick() else node.performClick()
        }
        composeRule.waitForIdle()
    }

    private fun assertHorizontalRow(tags: List<String>, minGap: Dp) {
        val bounds = tags.map { tag ->
            composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        }
        val firstTop = bounds.first().top
        for (i in 1 until bounds.size) {
            val prev = bounds[i - 1]
            val curr = bounds[i]
            val topDiff = if (curr.top >= firstTop) curr.top - firstTop else firstTop - curr.top
            assertTrue(
                "Expected ${tags[i]} to align horizontally with ${tags.first()} (topDiff=$topDiff)",
                topDiff <= 2.dp,
            )
            assertTrue(
                "Expected ${tags[i]} left (${curr.left}) >= ${tags[i - 1]} right (${prev.right}) + $minGap",
                curr.left - prev.right >= minGap,
            )
        }
    }

    private fun assertVerticalColumn(tags: List<String>) {
        val bounds = tags.map { tag ->
            composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        }
        for (i in 1 until bounds.size) {
            val prev = bounds[i - 1]
            val curr = bounds[i]
            assertTrue(
                "Expected ${tags[i]} top (${curr.top}) to be below ${tags[i - 1]} bottom (${prev.bottom})",
                curr.top >= prev.bottom,
            )
        }
    }
}
