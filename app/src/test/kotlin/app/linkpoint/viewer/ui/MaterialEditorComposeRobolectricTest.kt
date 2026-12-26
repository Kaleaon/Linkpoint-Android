package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MaterialEditorComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val materialsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000057")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")

    private val materialItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000057"),
        parentId = materialsFolderId,
        name = "Brushed Brass",
        assetType = InventoryActionLogic.ASSET_MATERIAL,
        invType = 26,
        description = "Metallic PBR material",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000057"),
        baseMask = InventoryItem.PERM_ALL,
        ownerMask = InventoryItem.PERM_ALL,
    )

    @Test
    fun primaryTapAndCapabilityLogicRouteMaterialItemsCorrectly() {
        val trashedMaterial = materialItem.copy(id = UUID.randomUUID(), parentId = trashId)
        val linkToMaterial = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootId,
            name = "Brass Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 26,
            description = "",
            assetId = materialItem.id,
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                materialsFolderId to InventoryFolder(materialsFolderId, rootId, "Materials", 57, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            ),
            items = mapOf(
                materialsFolderId to listOf(materialItem),
                trashId to listOf(trashedMaterial),
                rootId to listOf(linkToMaterial),
            ),
        )

        assertEquals(
            InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR,
            InventoryActionLogic.primaryTapDecision(materialItem),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR,
            InventoryActionLogic.primaryTapDecision(state, materialItem),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_MATERIAL_EDITOR,
            InventoryActionLogic.primaryTapDecision(state, linkToMaterial),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_ACTION_SHEET,
            InventoryActionLogic.primaryTapDecision(state, trashedMaterial),
        )

        assertFalse(InventoryActionLogic.hasUpdateMaterialCapability(emptyMap()))
        assertFalse(InventoryActionLogic.hasUpdateMaterialCapability(mapOf("UpdateMaterialAgentInventory" to "   ")))
        assertTrue(
            InventoryActionLogic.hasUpdateMaterialCapability(
                mapOf("UpdateMaterialAgentInventory" to "https://sim.test/cap/update-mat"),
            ),
        )
    }

    @Test
    fun createMenuShowsNewMaterialOnlyWhenCapabilityIsAvailable() {
        var canCreate by mutableStateOf(false)
        var createdInFolder: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryCreateMenuBottomSheet(
                    folderId = materialsFolderId,
                    folderName = "Materials",
                    initialPage = InventoryCreateMenuPage.ROOT,
                    onDismiss = {},
                    onNewFolder = {},
                    onNewNotecard = {},
                    onNewScript = {},
                    onCreateWearable = { _, _ -> },
                    onUploadLocalAsset = {},
                    onNewGesture = {},
                    canCreateMaterial = canCreate,
                    onNewMaterial = { createdInFolder = it },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_new_material").assertDoesNotExist()

        canCreate = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_new_material")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(materialsFolderId, createdInFolder)
    }

    @Test
    fun editorEditModeTracksDirtyStateAlphaCutoffUvTransformsAndDiscardConfirmation() {
        var draft by mutableStateOf(MaterialEditorDraft())
        val baseline = MaterialEditorDraft()
        var savedCount = 0
        var dismissedCount = 0
        var browsedSlot: MaterialEditorTextureSlot? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = draft,
                    baselineDraft = baseline,
                    onDraftChange = { draft = it },
                    readOnlyReason = null,
                    canSaveAs = true,
                    loading = false,
                    loadError = null,
                    onRetryLoad = {},
                    saving = false,
                    saveError = null,
                    textureNames = emptyMap(),
                    onBrowseTexture = { browsedSlot = it },
                    onSave = { savedCount++ },
                    onSaveAs = {},
                    onDismiss = { dismissedCount++ },
                )
            }
        }
        composeRule.waitForIdle()

        // Clean edit mode: Save disabled, no modified badge, no alpha cutoff slider in OPAQUE mode.
        composeRule.onNodeWithTag("material_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("material_editor_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("material_editor_modified_badge").assertDoesNotExist()
        composeRule.onNodeWithTag("material_editor_alpha_cutoff_slider").assertDoesNotExist()

        // Switch Alpha Mode to MASK -> reveals cutoff slider, marks Modified, enables Save.
        composeRule.onNodeWithTag("material_editor_alpha_mask")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(AlphaMode.MASK, draft.alphaMode)
        composeRule.onNodeWithTag("material_editor_alpha_cutoff_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("material_editor_modified_badge").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("material_editor_save").assertIsEnabled()

        // Toggle Double-Sided switch.
        composeRule.onNodeWithTag("material_editor_double_sided_switch")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(draft.doubleSided)

        // Browse Base Color texture slot.
        composeRule.onNodeWithTag("material_editor_browse_base_color")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(MaterialEditorTextureSlot.BASE_COLOR, browsedSlot)

        // Expand UV Transforms card and verify repeat/offset/rotation inputs appear.
        composeRule.onNodeWithTag("material_editor_uv_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("material_editor_uv_repeat_u").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("material_editor_uv_offset_u").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("material_editor_uv_rotation").performScrollTo().assertIsDisplayed()

        // Clicking Save invokes callback.
        composeRule.onNodeWithTag("material_editor_save").performClick()
        composeRule.waitForIdle()
        assertEquals(1, savedCount)

        // Closing while dirty shows Discard confirmation dialog; confirming dismisses.
        composeRule.onNodeWithTag("material_editor_close").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("material_editor_discard_dialog").assertIsDisplayed()
        assertEquals(0, dismissedCount)

        composeRule.onNodeWithTag("material_editor_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissedCount)
    }

    @Test
    fun doubleSidedSwitchEmitsOneToggleCueAndPreservesDisabledState() {
        var draft by mutableStateOf(MaterialEditorDraft())
        var readOnlyReason by mutableStateOf<MaterialReadOnlyReason?>(null)
        val captured = mutableListOf<UiInteractionSound>()
        var changes = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    MaterialEditorContent(
                        mode = MaterialEditMode.Edit(materialItem),
                        materialName = materialItem.name,
                        onMaterialNameChange = {},
                        draft = draft,
                        baselineDraft = MaterialEditorDraft(),
                        onDraftChange = {
                            changes++
                            draft = it
                        },
                        readOnlyReason = readOnlyReason,
                        canSaveAs = true,
                        loading = false,
                        loadError = null,
                        onRetryLoad = {},
                        saving = false,
                        saveError = null,
                        textureNames = emptyMap(),
                        onBrowseTexture = {},
                        onSave = {},
                        onSaveAs = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        captured.clear()
        val node = composeRule.onNodeWithTag("material_editor_double_sided_switch")
        val _ = node.performScrollTo().assertIsOff().performClick()
        val _ = node.assertIsOn()
        composeRule.waitForIdle()
        assertTrue(draft.doubleSided)
        assertEquals(1, changes)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), captured)

        captured.clear()
        val _ = node.performClick().assertIsOff()
        composeRule.waitForIdle()
        assertFalse(draft.doubleSided)
        assertEquals(2, changes)
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), captured)

        composeRule.runOnIdle { readOnlyReason = MaterialReadOnlyReason.NO_MODIFY }
        captured.clear()
        val _ = node.assertIsNotEnabled().assertIsOff().performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(2, changes)
        assertFalse(draft.doubleSided)
        assertTrue(captured.isEmpty())
    }

    @Test
    fun readOnlyModeShowsBannerDisablesSaveAndSupportsSaveAs() {
        var saveAsRequestedName: String? = null
        val baseTexId = UUID.randomUUID()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = MaterialEditorDraft(textures = mapOf(TextureSlot.BASE_COLOR to baseTexId)),
                    baselineDraft = MaterialEditorDraft(textures = mapOf(TextureSlot.BASE_COLOR to baseTexId)),
                    onDraftChange = {},
                    readOnlyReason = MaterialReadOnlyReason.NO_MODIFY,
                    canSaveAs = true,
                    loading = false,
                    loadError = null,
                    onRetryLoad = {},
                    saving = false,
                    saveError = null,
                    textureNames = mapOf(baseTexId to "Brass_Albedo.png"),
                    onBrowseTexture = {},
                    onSave = {},
                    onSaveAs = { saveAsRequestedName = it },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("material_editor_readonly_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("material_editor_readonly_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("material_editor_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("material_editor_save_as").assertIsEnabled()
        composeRule.onNodeWithText("Brass_Albedo.png").performScrollTo().assertIsDisplayed()

        // Open Save As dialog, enter a new name, and confirm.
        composeRule.onNodeWithTag("material_editor_save_as").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("material_editor_save_as_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("material_editor_save_as_name_input").performTextClearance()
        composeRule.onNodeWithTag("material_editor_save_as_name_input").performTextInput("Custom Brass")
        composeRule.onNodeWithTag("material_editor_save_as_confirm").performClick()
        composeRule.waitForIdle()

        assertEquals("Custom Brass", saveAsRequestedName)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun doubleSidedSwitchUsesThemedSwitchRowAndTogglesViaKeypadCenterKey() {
        var draft by mutableStateOf(MaterialEditorDraft(doubleSided = false))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = draft,
                    baselineDraft = MaterialEditorDraft(),
                    onDraftChange = { draft = it },
                    readOnlyReason = null,
                    canSaveAs = true,
                    loading = false,
                    loadError = null,
                    onRetryLoad = {},
                    saving = false,
                    saveError = null,
                    textureNames = emptyMap(),
                    onBrowseTexture = {},
                    onSave = {},
                    onSaveAs = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val switchRow = composeRule.onNodeWithTag("material_editor_double_sided_switch")
        switchRow.performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertIsOff()

        // ThemedSwitchRow merges title text into the Role.Switch focus stop.
        val mergedTexts = switchRow.fetchSemanticsNode().config
            .getOrElse(SemanticsProperties.Text) { emptyList() }
            .joinToString(" ") { it.text }
        assertTrue(
            "Expected ThemedSwitchRow to merge Double-Sided label into switch node, got: '$mergedTexts'",
            mergedTexts.isNotBlank(),
        )

        switchRow.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        switchRow.assertIsFocused()

        val _ = switchRow.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertTrue("Expected keypad DirectionCenter to toggle doubleSided on", draft.doubleSided)
        switchRow.assertIsOn()

        val _ = switchRow.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertFalse("Expected second DirectionCenter to toggle doubleSided off", draft.doubleSided)
        switchRow.assertIsOff()
    }
}
