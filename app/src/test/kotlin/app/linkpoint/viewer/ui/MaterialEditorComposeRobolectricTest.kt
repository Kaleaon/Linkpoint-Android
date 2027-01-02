package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveActionBarDefaults
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaterialEditorComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
            val inputModeManager = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) {
                inputModeManager.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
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

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLayoutsAt1xFontScaleStayWithinViewport() {
        assertEditorLayoutsWithinViewport(
            viewportWidth = 360.dp,
            fontScale = 1.0f,
            expectStackedHeaderActions = false,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLayoutsAt1_5xFontScaleStayWithinViewport() {
        assertEditorLayoutsWithinViewport(
            viewportWidth = 360.dp,
            fontScale = 1.5f,
            expectStackedHeaderActions = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLayoutsAt2xFontScaleStayWithinViewport() {
        assertEditorLayoutsWithinViewport(
            viewportWidth = 360.dp,
            fontScale = 2.0f,
            expectStackedHeaderActions = true,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun ultraCompact320dpLayoutsAt1xFontScaleStayWithinViewport() {
        assertEditorLayoutsWithinViewport(
            viewportWidth = 320.dp,
            fontScale = 1.0f,
            expectStackedHeaderActions = true,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun ultraCompact320dpLayoutsAt1_5xFontScaleStayWithinViewport() {
        assertEditorLayoutsWithinViewport(
            viewportWidth = 320.dp,
            fontScale = 1.5f,
            expectStackedHeaderActions = true,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun ultraCompact320dpLayoutsAt2xFontScaleStayWithinViewport() {
        assertEditorLayoutsWithinViewport(
            viewportWidth = 320.dp,
            fontScale = 2.0f,
            expectStackedHeaderActions = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun safeAreaAndImeInsetsClearSystemBarsAndKeyboardWithoutDoubleCounting() {
        var loadError by mutableStateOf<String?>(null)
        var capturedDensity by mutableFloatStateOf(1f)

        composeRule.setContent {
            capturedDensity = LocalDensity.current.density
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = MaterialEditorDraft(),
                    baselineDraft = MaterialEditorDraft(),
                    onDraftChange = {},
                    readOnlyReason = null,
                    canSaveAs = true,
                    loading = false,
                    loadError = loadError,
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

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView
        assertNotNull("Expected MaterialEditorContent dialog window decorView", dialogDecorView)
        val decorView = dialogDecorView!!

        val statusTopDp = 36.dp
        val navBottomDp = 48.dp
        val imeBottomDp = 280.dp
        val statusTopPx = (statusTopDp.value * capturedDensity).roundToInt()
        val navBottomPx = (navBottomDp.value * capturedDensity).roundToInt()
        val imeBottomPx = (imeBottomDp.value * capturedDensity).roundToInt()

        // 1. Status bar + navigation bar insets without keyboard
        composeRule.runOnIdle {
            val systemInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(decorView, systemInsets)
        }
        composeRule.waitForIdle()

        val dialogBoundsNav = composeRule.onNodeWithTag("material_editor_dialog").getUnclippedBoundsInRoot()
        val contentBoundsNav = composeRule.onNodeWithTag("material_editor_content").getUnclippedBoundsInRoot()
        val closeBoundsNav = composeRule.onNodeWithTag("material_editor_close").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected content top >= $statusTopDp to clear status bar, actual=${contentBoundsNav.top}",
            contentBoundsNav.top >= statusTopDp - 1.dp,
        )
        assertTrue(
            "Expected Close button top >= $statusTopDp to clear status bar, actual=${closeBoundsNav.top}",
            closeBoundsNav.top >= statusTopDp - 1.dp,
        )
        val bottomInsetWithNav = dialogBoundsNav.bottom - contentBoundsNav.bottom
        assertTrue(
            "Expected bottom inset >= $navBottomDp to clear navigation bar, actual=$bottomInsetWithNav",
            bottomInsetWithNav >= navBottomDp - 1.dp,
        )

        // 2. Status bar + navigation bar + soft keyboard (IME) — must clear keyboard without double-counting nav bar
        composeRule.runOnIdle {
            val imeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(decorView, imeInsets)
        }
        composeRule.waitForIdle()

        val dialogBoundsIme = composeRule.onNodeWithTag("material_editor_dialog").getUnclippedBoundsInRoot()
        val contentBoundsIme = composeRule.onNodeWithTag("material_editor_content").getUnclippedBoundsInRoot()
        val bottomInsetWithIme = dialogBoundsIme.bottom - contentBoundsIme.bottom

        assertTrue(
            "Expected bottom inset >= $imeBottomDp to clear IME, actual=$bottomInsetWithIme",
            bottomInsetWithIme >= imeBottomDp - 2.dp,
        )
        assertTrue(
            "Expected IME + nav bar not to double-count (${navBottomDp + imeBottomDp}), actual=$bottomInsetWithIme",
            bottomInsetWithIme <= imeBottomDp + 2.dp,
        )

        // 3. Load error state stays inside the inset-padded content root
        composeRule.runOnIdle { loadError = "Failed to load material asset" }
        composeRule.waitForIdle()

        val retryNode = composeRule.onNodeWithTag("material_editor_retry_load")
        retryNode.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
        val retryBounds = retryNode.getUnclippedBoundsInRoot()
        val errorContentBounds = composeRule.onNodeWithTag("material_editor_content").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Retry button top >= content top (${errorContentBounds.top}), actual=${retryBounds.top}",
            retryBounds.top >= errorContentBounds.top - 1.dp,
        )
        assertTrue(
            "Expected Retry button bottom <= content bottom (${errorContentBounds.bottom}), actual=${retryBounds.bottom}",
            retryBounds.bottom <= errorContentBounds.bottom + 1.dp,
        )
    }

    private fun assertEditorLayoutsWithinViewport(
        viewportWidth: Dp,
        fontScale: Float,
        expectStackedHeaderActions: Boolean,
    ) {
        val baseTexId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        var draft by mutableStateOf(
            MaterialEditorDraft(
                textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
            ),
        )

        RuntimeEnvironment.setFontScale(fontScale)
        try {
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
                        textureNames = mapOf(baseTexId to "Brushed_Brass_Albedo_2048.png"),
                        onBrowseTexture = {},
                        onSave = {},
                        onSaveAs = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Expand UV Transforms so its channel chips are checked at this font scale.
            composeRule.onNodeWithTag("material_editor_uv_toggle")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            // Header controls & title visibility
            val closeNode = composeRule.onNodeWithTag("material_editor_close")
            val titleNode = composeRule.onNodeWithTag("material_editor_title")
            val subtitleNode = composeRule.onNodeWithTag("material_editor_subtitle")
            val saveAsNode = composeRule.onNodeWithTag("material_editor_save_as")
            val saveNode = composeRule.onNodeWithTag("material_editor_save")

            closeNode.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            titleNode.assertIsDisplayed()
            subtitleNode.assertIsDisplayed()
            saveAsNode.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            saveNode.assertIsDisplayed().assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)

            val closeBounds = closeNode.getUnclippedBoundsInRoot()
            val titleBounds = titleNode.getUnclippedBoundsInRoot()
            val subtitleBounds = subtitleNode.getUnclippedBoundsInRoot()
            val saveAsBounds = saveAsNode.getUnclippedBoundsInRoot()
            val saveBounds = saveNode.getUnclippedBoundsInRoot()

            assertTrue(
                "Expected positive title width at width=$viewportWidth fontScale=$fontScale, actual=${titleBounds.width}",
                titleBounds.width > 0.dp,
            )
            assertTrue(
                "Expected positive subtitle width at width=$viewportWidth fontScale=$fontScale, actual=${subtitleBounds.width}",
                subtitleBounds.width > 0.dp,
            )
            assertWithinViewport("material_editor_close", closeBounds, viewportWidth, fontScale)
            assertWithinViewport("material_editor_title", titleBounds, viewportWidth, fontScale)
            assertWithinViewport("material_editor_subtitle", subtitleBounds, viewportWidth, fontScale)
            assertWithinViewport("material_editor_save_as", saveAsBounds, viewportWidth, fontScale)
            assertWithinViewport("material_editor_save", saveBounds, viewportWidth, fontScale)
            assertFalse(
                "Expected Save As and Save not to overlap at width=$viewportWidth fontScale=$fontScale " +
                    "(saveAs=$saveAsBounds, save=$saveBounds)",
                rectsOverlap(saveAsBounds, saveBounds),
            )
            assertFalse(
                "Expected title and Save As not to overlap at width=$viewportWidth fontScale=$fontScale " +
                    "(title=$titleBounds, saveAs=$saveAsBounds)",
                rectsOverlap(titleBounds, saveAsBounds),
            )
            if (expectStackedHeaderActions) {
                assertTrue(
                    "Expected Save As and Save to stack vertically at width=$viewportWidth fontScale=$fontScale " +
                        "(saveAs=$saveAsBounds, save=$saveBounds)",
                    saveBounds.top >= saveAsBounds.bottom - 1.dp,
                )
            }

            // Color swatches (Base Color & Emissive)
            val baseSwatchNode = composeRule.onNodeWithTag("material_editor_base_color_swatch")
            val emissiveSwatchNode = composeRule.onNodeWithTag("material_editor_emissive_swatch")
            baseSwatchNode.performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            emissiveSwatchNode.performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            val baseSwatchBounds = baseSwatchNode.getUnclippedBoundsInRoot()
            val emissiveSwatchBounds = emissiveSwatchNode.getUnclippedBoundsInRoot()
            assertWithinViewport("material_editor_base_color_swatch", baseSwatchBounds, viewportWidth, fontScale)
            assertWithinViewport("material_editor_emissive_swatch", emissiveSwatchBounds, viewportWidth, fontScale)
            assertFalse(
                "Expected Base Color and Emissive swatches not to overlap at width=$viewportWidth fontScale=$fontScale",
                rectsOverlap(baseSwatchBounds, emissiveSwatchBounds),
            )

            // Alpha mode chips
            val alphaTags = listOf(
                "material_editor_alpha_opaque",
                "material_editor_alpha_mask",
                "material_editor_alpha_blend",
            )
            alphaTags.forEach { tag ->
                composeRule.onNodeWithTag(tag)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            }
            val alphaBounds = alphaTags.map { tag ->
                tag to composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot().also { bounds ->
                    assertWithinViewport(tag, bounds, viewportWidth, fontScale)
                }
            }
            assertPairwiseNonOverlapping(alphaBounds, viewportWidth, fontScale)

            // Texture slot rows (including Clear + Browse on Base Color)
            val baseTexNameNode = composeRule.onNodeWithTag("material_editor_texture_name_base_color")
            val baseTexClearNode = composeRule.onNodeWithTag("material_editor_clear_base_color")
            val baseTexBrowseNode = composeRule.onNodeWithTag("material_editor_browse_base_color")
            baseTexNameNode.performScrollTo().assertIsDisplayed()
            baseTexClearNode.performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            baseTexBrowseNode.performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            val baseTexNameBounds = baseTexNameNode.getUnclippedBoundsInRoot()
            val baseTexClearBounds = baseTexClearNode.getUnclippedBoundsInRoot()
            val baseTexBrowseBounds = baseTexBrowseNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected positive texture name width at width=$viewportWidth fontScale=$fontScale, actual=${baseTexNameBounds.width}",
                baseTexNameBounds.width > 0.dp,
            )
            assertWithinViewport("material_editor_texture_name_base_color", baseTexNameBounds, viewportWidth, fontScale)
            assertWithinViewport("material_editor_clear_base_color", baseTexClearBounds, viewportWidth, fontScale)
            assertWithinViewport("material_editor_browse_base_color", baseTexBrowseBounds, viewportWidth, fontScale)
            assertFalse(
                "Expected texture Clear and Browse buttons not to overlap at width=$viewportWidth fontScale=$fontScale",
                rectsOverlap(baseTexClearBounds, baseTexBrowseBounds),
            )

            // UV channel selector chips
            val uvTags = MaterialEditorTextureSlot.entries.map { "material_editor_uv_slot_${it.tagKey}" }
            uvTags.forEach { tag ->
                composeRule.onNodeWithTag(tag)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            }
            val uvBounds = uvTags.map { tag ->
                tag to composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot().also { bounds ->
                    assertWithinViewport(tag, bounds, viewportWidth, fontScale)
                }
            }
            assertPairwiseNonOverlapping(uvBounds, viewportWidth, fontScale)
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right - 0.5.dp && b.left < a.right - 0.5.dp
        val verticalOverlap = a.top < b.bottom - 0.5.dp && b.top < a.bottom - 0.5.dp
        return horizontalOverlap && verticalOverlap
    }

    private fun assertWithinViewport(
        label: String,
        bounds: DpRect,
        viewportWidth: Dp,
        fontScale: Float,
    ) {
        assertTrue(
            "Expected $label left >= 0.dp at width=$viewportWidth fontScale=$fontScale, actual=${bounds.left} ($bounds)",
            bounds.left >= -1.dp,
        )
        assertTrue(
            "Expected $label right <= $viewportWidth at width=$viewportWidth fontScale=$fontScale, actual=${bounds.right} ($bounds)",
            bounds.right <= viewportWidth + 1.dp,
        )
    }

    private fun assertPairwiseNonOverlapping(
        items: List<Pair<String, DpRect>>,
        viewportWidth: Dp,
        fontScale: Float,
    ) {
        for (i in items.indices) {
            for (j in i + 1 until items.size) {
                val (labelA, boundsA) = items[i]
                val (labelB, boundsB) = items[j]
                assertFalse(
                    "Expected $labelA and $labelB not to overlap at width=$viewportWidth fontScale=$fontScale " +
                        "($labelA=$boundsA, $labelB=$boundsB)",
                    rectsOverlap(boundsA, boundsB),
                )
            }
        }
    }

    @Test
    fun uvTransformInputsFormatAndParseLocalizedDecimalsInGermanyAndUsLocales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val initialTransform = TextureTransform(
            scaleU = 1.5f,
            scaleV = 2.25f,
            offsetU = 0.25f,
            offsetV = -0.5f,
            rotation = 0f,
        )
        var draft by mutableStateOf(
            MaterialEditorDraft().withTransform(TextureSlot.BASE_COLOR, initialTransform),
        )
        var activeConfig by mutableStateOf(
            Configuration(app.resources.configuration).apply { setLocale(Locale.GERMANY) },
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides activeConfig) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MaterialEditorContent(
                        mode = MaterialEditMode.Edit(materialItem),
                        materialName = materialItem.name,
                        onMaterialNameChange = {},
                        draft = draft,
                        baselineDraft = draft,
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
        }
        composeRule.waitForIdle()

        // Expand UV Transforms section.
        val _ = composeRule.onNodeWithTag("material_editor_uv_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // German locale initializes fractional UV fields with commas.
        val _ = composeRule.onNodeWithTag("material_editor_uv_repeat_u")
            .performScrollTo()
            .assertTextContains("1,5", substring = true)
        val _ = composeRule.onNodeWithTag("material_editor_uv_repeat_v")
            .performScrollTo()
            .assertTextContains("2,25", substring = true)
        val _ = composeRule.onNodeWithTag("material_editor_uv_offset_u")
            .performScrollTo()
            .assertTextContains("0,25", substring = true)
        val _ = composeRule.onNodeWithTag("material_editor_uv_offset_v")
            .performScrollTo()
            .assertTextContains("-0,5", substring = true)

        // Comma-decimal edits immediately update the material draft across all five UV inputs.
        composeRule.onNodeWithTag("material_editor_uv_repeat_u").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("material_editor_uv_repeat_u").performTextInput("2,5")
        composeRule.onNodeWithTag("material_editor_uv_repeat_v").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("material_editor_uv_repeat_v").performTextInput("1,75")
        composeRule.onNodeWithTag("material_editor_uv_offset_u").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("material_editor_uv_offset_u").performTextInput("0,5")
        composeRule.onNodeWithTag("material_editor_uv_offset_v").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("material_editor_uv_offset_v").performTextInput("-0,25")
        composeRule.onNodeWithTag("material_editor_uv_rotation").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("material_editor_uv_rotation").performTextInput("45,5")
        composeRule.waitForIdle()

        val updatedDe = draft.transformFor(TextureSlot.BASE_COLOR)
        assertEquals(2.5f, updatedDe.scaleU, 1e-4f)
        assertEquals(1.75f, updatedDe.scaleV, 1e-4f)
        assertEquals(0.5f, updatedDe.offsetU, 1e-4f)
        assertEquals(-0.25f, updatedDe.offsetV, 1e-4f)
        assertEquals((45.5 * PI / 180.0).toFloat(), updatedDe.rotation, 1e-4f)

        // Switching to US English formats with periods and accepts period-decimal edits.
        activeConfig = Configuration(app.resources.configuration).apply { setLocale(Locale.US) }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("material_editor_uv_repeat_u")
            .performScrollTo()
            .assertTextContains("2.5", substring = true)
        val _ = composeRule.onNodeWithTag("material_editor_uv_repeat_v")
            .performScrollTo()
            .assertTextContains("1.75", substring = true)
        val _ = composeRule.onNodeWithTag("material_editor_uv_offset_u")
            .performScrollTo()
            .assertTextContains("0.5", substring = true)
        val _ = composeRule.onNodeWithTag("material_editor_uv_offset_v")
            .performScrollTo()
            .assertTextContains("-0.25", substring = true)

        composeRule.onNodeWithTag("material_editor_uv_repeat_u").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("material_editor_uv_repeat_u").performTextInput("3.25")
        composeRule.waitForIdle()

        assertEquals(3.25f, draft.transformFor(TextureSlot.BASE_COLOR).scaleU, 1e-4f)
    }

    @Test
    fun pbrUvFlipTogglesNegateScaleAndUpdateSelectionState() {
        var draft by mutableStateOf(
            MaterialEditorDraft().withTransform(
                TextureSlot.BASE_COLOR,
                TextureTransform(
                    scaleU = 2f,
                    scaleV = 1.5f,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MaterialEditorContent(
                    mode = MaterialEditMode.Edit(materialItem),
                    materialName = materialItem.name,
                    onMaterialNameChange = {},
                    draft = draft,
                    baselineDraft = draft,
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

        val _ = composeRule.onNodeWithTag("material_editor_uv_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val flipH = composeRule.onNodeWithTag("material_editor_uv_flip_h")
        val flipV = composeRule.onNodeWithTag("material_editor_uv_flip_v")
        val _ = flipH.performScrollTo().assertIsDisplayed().assertIsOff()
        val _ = flipV.assertIsDisplayed().assertIsOff()

        // Tap Flip H -> scaleU becomes -2f and chip becomes toggled on
        val _ = flipH.performClick()
        composeRule.waitForIdle()
        val _ = flipH.assertIsOn()
        assertEquals(-2f, draft.transformFor(TextureSlot.BASE_COLOR).scaleU, 1e-4f)
        val _ = composeRule.onNodeWithTag("material_editor_uv_repeat_u")
            .performScrollTo()
            .assertTextContains("-2", substring = true)

        // Tap Flip V -> scaleV becomes -1.5f and chip becomes toggled on
        val _ = flipV.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = flipV.assertIsOn()
        assertEquals(-1.5f, draft.transformFor(TextureSlot.BASE_COLOR).scaleV, 1e-4f)

        // Tap Flip H again -> scaleU becomes +2f and chip toggles off
        val _ = flipH.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = flipH.assertIsOff()
        assertEquals(2f, draft.transformFor(TextureSlot.BASE_COLOR).scaleU, 1e-4f)
    }
}
