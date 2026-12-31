package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatDisplayPrefs
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.setChatFontSize
import app.linkpoint.viewer.setChatTextColor
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose semantics tests verifying all 13 single-choice chip pickers
 * and both independent boolean toggle rows across `feature-build-studio` and `feature-settings`
 * satisfy WCAG 2.2 SC 1.3.1 (SelectableGroup) and SC 4.1.2 (Role.RadioButton + Selected /
 * Role.Checkbox + ToggleableState).
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioAndSettingsChipSemanticsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun hasSelectableGroupAncestor(node: SemanticsNode): Boolean {
        var current = node.parent
        while (current != null) {
            if (SemanticsProperties.SelectableGroup in current.config) {
                return true
            }
            current = current.parent
        }
        return false
    }

    private fun assertRadioChipInSelectableGroup(tag: String, expectedSelected: Boolean) {
        val interaction = composeRule.onNodeWithTag(tag)
        val _ = interaction
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        if (expectedSelected) {
            val _ = interaction.assertIsSelected()
        } else {
            val _ = interaction.assertIsNotSelected()
        }
        val node = interaction.fetchSemanticsNode()
        assertTrue(
            "Expected $tag to have a SelectableGroup ancestor",
            hasSelectableGroupAncestor(node),
        )
    }

    private fun assertToggleChipNotInSelectableGroup(tag: String, expectedChecked: Boolean) {
        val interaction = composeRule.onNodeWithTag(tag)
        val _ = interaction
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ToggleableState,
                    ToggleableState(expectedChecked),
                ),
            )
        if (expectedChecked) {
            val _ = interaction.assertIsOn()
        } else {
            val _ = interaction.assertIsOff()
        }
        val node = interaction.fetchSemanticsNode()
        assertFalse(
            "Independent checkbox toggle $tag must not be inside a SelectableGroup",
            hasSelectableGroupAncestor(node),
        )
    }

    @Test
    fun buildStudioFeatureCardsExposeSelectableGroupAndRadioButtonSemantics() {
        var selectedPathfinding by mutableStateOf(PathfindingLinksetUseType.WALKABLE)
        var selectedMaterial by mutableStateOf(PhysicalMaterial.WOOD)
        var probeIsBox by mutableStateOf(false)
        var probeUpdateMode by mutableStateOf(BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.STATIC)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioPathfindingLinksetCard(
                        hasPathfindingCaps = true,
                        isConnected = true,
                        isRootObject = true,
                        canModifyObject = true,
                        canModifyNavMesh = true,
                        canEdit = true,
                        currentType = selectedPathfinding,
                        onSelectType = { selectedPathfinding = it },
                    )
                    BuildStudioPhysicalMaterialSection(
                        selectedMaterial = selectedMaterial,
                        canEdit = true,
                        onSelectMaterial = { selectedMaterial = it },
                    )
                    BuildStudioReflectionProbeCard(
                        probeEnabled = true,
                        probeIsBox = probeIsBox,
                        probeUpdateMode = probeUpdateMode,
                        probeAmbiance = 0f,
                        probeNearClipText = "0.0",
                        probeClipError = false,
                        invalidNumberMsg = "Invalid",
                        canEditProbe = true,
                        isMeshObject = false,
                        host = null,
                        onToggleEnabled = {},
                        onSelectBox = { probeIsBox = it },
                        onSelectUpdateMode = { probeUpdateMode = it },
                        onAmbianceChange = {},
                        onAmbianceCommit = {},
                        onNearClipChange = {},
                        onApplyNearClip = {},
                    )
                }
            }
        }

        // 1. Pathfinding linkset use type
        for (useType in PathfindingLinksetUseType.EDITABLE_ENTRIES) {
            assertRadioChipInSelectableGroup(
                tag = "features_pathfinding_type_${useType.name.lowercase()}",
                expectedSelected = useType == PathfindingLinksetUseType.WALKABLE,
            )
        }

        // 2. Physical material
        assertRadioChipInSelectableGroup("features_physics_material_wood", expectedSelected = true)
        assertRadioChipInSelectableGroup("features_physics_material_stone", expectedSelected = false)

        // 3. Reflection probe volume type
        assertRadioChipInSelectableGroup("features_reflection_probe_volume_sphere", expectedSelected = true)
        assertRadioChipInSelectableGroup("features_reflection_probe_volume_box", expectedSelected = false)

        // 4. Reflection probe update mode
        assertRadioChipInSelectableGroup("features_reflection_probe_update_static", expectedSelected = true)
        assertRadioChipInSelectableGroup("features_reflection_probe_update_dynamic", expectedSelected = false)
        assertRadioChipInSelectableGroup("features_reflection_probe_update_mirror", expectedSelected = false)
        assertRadioChipInSelectableGroup("features_reflection_probe_update_dynamic_mirror", expectedSelected = false)
    }

    @Test
    fun buildStudioShapeTabPickersExposeSelectableGroupAndRadioButtonSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selected = SimObject(localId = 101L, fullId = UUID.randomUUID())
        var shapeParams by mutableStateOf(
            BuildStudioShapeLogic.applyPresetPreservingHollow(PrimParams(), PrimPreset.BOX),
        )
        var sculptInfo by mutableStateOf<SculptInfo?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioShapeTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        shapeParams = shapeParams,
                        onShapeParamsChange = { shapeParams = it },
                        sculptInfo = sculptInfo,
                        onSculptInfoChange = { sculptInfo = it },
                        isConnected = true,
                        canModifyObject = true,
                        host = app.host,
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        // 5. Prim type preset
        assertRadioChipInSelectableGroup("build_prim_preset_box", expectedSelected = true)
        assertRadioChipInSelectableGroup("build_prim_preset_sphere", expectedSelected = false)
        assertRadioChipInSelectableGroup("build_prim_preset_sculpted", expectedSelected = false)

        // 6. Hollow shape
        assertRadioChipInSelectableGroup(PrimHollowShape.DEFAULT.testTag, expectedSelected = true)
        assertRadioChipInSelectableGroup(PrimHollowShape.CIRCLE.testTag, expectedSelected = false)

        // 7. Sculpt stitching type (switch to Sculpted mode)
        val _ = composeRule.onNodeWithTag("build_prim_preset_sculpted").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertRadioChipInSelectableGroup("build_prim_preset_sculpted", expectedSelected = true)
        assertRadioChipInSelectableGroup(SculptStitchingType.SPHERE.testTag, expectedSelected = true)
        assertRadioChipInSelectableGroup(SculptStitchingType.TORUS.testTag, expectedSelected = false)
    }

    @Test
    fun buildStudioTargetFacePickerAndToggleRowsExposeExpectedSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objectUuid = UUID.randomUUID()
        val selected = SimObject(localId = 102L, fullId = objectUuid)
        val inspectInfo = ObjectInspectInfo(
            objectId = objectUuid,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            nextOwnerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
        )
        var faceIdx by mutableIntStateOf(-1)
        var livePreview by mutableStateOf(true)
        var uvTransform by mutableStateOf(UvTransformState())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTargetFaceSelector(
                        faceIdx = faceIdx,
                        faceCount = 3,
                        onFaceSelect = { faceIdx = it },
                    )
                    BuildStudioQuickPermissionsSection(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = inspectInfo,
                        isConnected = true,
                        host = app.host,
                        onSelectTab = {},
                        onStatus = { _, _ -> },
                    )
                    BuildStudioUvCanvasCard(
                        tagPrefix = "test_sem",
                        textureId = null,
                        uvTransform = uvTransform,
                        enabled = true,
                        materialEnv = BuildMaterialEnvironment.Offline(),
                        onTransformChange = { uvTransform = it },
                        showLivePreviewToggle = true,
                        livePreviewEnabled = livePreview,
                        onLivePreviewToggle = { livePreview = it },
                    )
                }
            }
        }

        // 8. Target face picker
        assertRadioChipInSelectableGroup("build_face_all", expectedSelected = true)
        assertRadioChipInSelectableGroup("build_face_0", expectedSelected = false)
        assertRadioChipInSelectableGroup("build_face_1", expectedSelected = false)

        // Toggle Row 1: Next Owner quick permissions (3 independent checkboxes)
        assertToggleChipNotInSelectableGroup("build_quick_perm_mod", expectedChecked = true)
        assertToggleChipNotInSelectableGroup("build_quick_perm_copy", expectedChecked = true)
        assertToggleChipNotInSelectableGroup("build_quick_perm_trans", expectedChecked = false)

        // Toggle Row 2: UV editor filter toggles (4 independent checkboxes)
        assertToggleChipNotInSelectableGroup("test_sem_uv_live_preview_chip", expectedChecked = true)
        assertToggleChipNotInSelectableGroup("test_sem_uv_lock_aspect_chip", expectedChecked = true)
        assertToggleChipNotInSelectableGroup("test_sem_uv_snap_rotation_chip", expectedChecked = false)
        assertToggleChipNotInSelectableGroup("test_sem_uv_snap_repeat_chip", expectedChecked = false)
    }

    @Test
    fun settingsNavigationAndChatDisplayPickersExposeSelectableGroupAndRadioButtonSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetNavigationLayoutSettings()
        host.setChatFontSize(ChatFontSize.MEDIUM)
        host.setChatTextColor(ChatColorSource.OWN, null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SettingsNavigationLayoutPanel(
                        host = host,
                        accentColor = Color.Cyan,
                        collapsible = false,
                        expanded = true,
                        onToggleExpanded = {},
                        collapseToggleTestTag = "test_nav_collapse",
                        chromeMode = RenderedNavChromeMode.COMPACT_BAR,
                    )
                    SettingsChatDisplaySection(host = host)
                }
            }
        }

        // 9. Compact Bar Slots
        val defaultSlots = NavigationLayoutSettings.DEFAULT.normalized().compactPrimarySlots
        val alternateSlots = if (defaultSlots == NavigationLayoutSettings.MIN_COMPACT_PRIMARY_SLOTS) {
            NavigationLayoutSettings.MAX_COMPACT_PRIMARY_SLOTS
        } else {
            NavigationLayoutSettings.MIN_COMPACT_PRIMARY_SLOTS
        }
        assertRadioChipInSelectableGroup("settings_nav_layout_compact_slots_$defaultSlots", expectedSelected = true)
        assertRadioChipInSelectableGroup("settings_nav_layout_compact_slots_$alternateSlots", expectedSelected = false)

        // 10. Workflow Presets
        assertRadioChipInSelectableGroup(
            "settings_nav_layout_preset_${NavigationLayoutPreset.DEFAULT.key}",
            expectedSelected = true,
        )
        assertRadioChipInSelectableGroup(
            "settings_nav_layout_preset_${NavigationLayoutPreset.EXPLORER.key}",
            expectedSelected = false,
        )

        // 11. Chat font size
        assertRadioChipInSelectableGroup(
            "settings_chat_font_size_${ChatFontSize.MEDIUM.storageKey}",
            expectedSelected = true,
        )
        assertRadioChipInSelectableGroup(
            "settings_chat_font_size_${ChatFontSize.LARGE.storageKey}",
            expectedSelected = false,
        )

        // 12. Chat text color presets (expand OWN row, verify Theme default chip + swatch Box items)
        val _ = composeRule
            .onNodeWithTag("settings_chat_color_source_${ChatColorSource.OWN.storageKey}")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertRadioChipInSelectableGroup(
            "settings_chat_color_preset_default_${ChatColorSource.OWN.storageKey}",
            expectedSelected = true,
        )
        assertRadioChipInSelectableGroup(
            "settings_chat_color_preset_${ChatColorSource.OWN.storageKey}_0",
            expectedSelected = false,
        )

        val _ = composeRule
            .onNodeWithTag("settings_chat_color_preset_${ChatColorSource.OWN.storageKey}_0")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertRadioChipInSelectableGroup(
            "settings_chat_color_preset_default_${ChatColorSource.OWN.storageKey}",
            expectedSelected = false,
        )
        assertRadioChipInSelectableGroup(
            "settings_chat_color_preset_${ChatColorSource.OWN.storageKey}_0",
            expectedSelected = true,
        )
        assertNotNull(ChatDisplayPrefs.PRESET_COLOR_ARGBS.firstOrNull())
    }

    @Test
    fun settingsRlvaOwnerVerificationPickerExposesSelectableGroupAndRadioButtonSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        host.openSettingsTargetKey.value = SETTINGS_ADVANCED_PANEL_KEY
        host.setRlvaEnabled(true)
        host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Filter to RLVa panel via search so the LazyColumn brings the advanced RLVa panel into view.
        composeRule.onNodeWithTag("settings_search_input").performTextInput("RLVa")
        composeRule.waitForIdle()

        // 13. RLVa command owner verification
        assertRadioChipInSelectableGroup("settings_rlva_mode_owner_only", expectedSelected = true)
        assertRadioChipInSelectableGroup("settings_rlva_mode_trusted_owners", expectedSelected = false)
        assertRadioChipInSelectableGroup("settings_rlva_mode_allow_all", expectedSelected = false)

        val _ = composeRule.onNodeWithTag("settings_rlva_mode_trusted_owners").performClick()
        composeRule.waitForIdle()
        assertRadioChipInSelectableGroup("settings_rlva_mode_owner_only", expectedSelected = false)
        assertRadioChipInSelectableGroup("settings_rlva_mode_trusted_owners", expectedSelected = true)
    }
}
