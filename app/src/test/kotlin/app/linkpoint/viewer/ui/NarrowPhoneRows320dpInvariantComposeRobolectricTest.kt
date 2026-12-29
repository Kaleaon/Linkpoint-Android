package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupBanListState
import app.linkpoint.core.model.GroupContributionResult
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitCategoryFolderNode
import app.linkpoint.core.script.ScriptLintDiagnostic
import app.linkpoint.core.script.ScriptLintReason
import app.linkpoint.core.script.ScriptLintSeverity
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.QuickPrefsPinnedControl
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveActionBarDefaults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Verifies narrow-phone (`320dp`) layout invariants at `1.0x` and `2.0x` font scales across all
 * 11 refactored phone rows and [OutfitsBreadcrumbBar] minimum touch targets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h533dp")
class NarrowPhoneRows320dpInvariantComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val viewportWidth: Dp = 320.dp
    private val testedFontScales = listOf(1.0f, 2.0f)

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    private fun assertWithinViewport(
        label: String,
        bounds: DpRect,
        fontScale: Float,
    ) {
        assertTrue(
            "Expected $label left >= 0.dp at fontScale=$fontScale, actual=${bounds.left} ($bounds)",
            bounds.left >= -1.dp,
        )
        assertTrue(
            "Expected $label right <= $viewportWidth at fontScale=$fontScale, actual=${bounds.right} ($bounds)",
            bounds.right <= viewportWidth + 1.dp,
        )
    }

    private fun assertReadableWidth(
        label: String,
        bounds: DpRect,
        minWidth: Dp,
        fontScale: Float,
    ) {
        assertTrue(
            "Expected $label width >= $minWidth at fontScale=$fontScale, actual=${bounds.width} ($bounds)",
            bounds.width >= minWidth,
        )
    }

    private fun withInventoryState(
        session: ViewerSession,
        state: InventoryState,
        block: () -> Unit,
    ) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        val previous = flow.value
        try {
            flow.value = state
            block()
        } finally {
            flow.value = previous
        }
    }

    @Test
    fun hudToolbarToyboxStyleChipsStayUnclippedAt320dp1xAnd2x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val labelText = app.getString(R.string.hud_toolbar_button_style_label)
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        HudToolbarToyboxSheetBody(
                            layout = HudToolbarLayoutSettings(),
                            selectedEdge = HudToolbarDockEdge.BOTTOM,
                            onSelectEdge = {},
                            searchQuery = "",
                            onSearchQueryChange = {},
                            onSelectDisplayMode = {},
                            onMoveUp = {},
                            onMoveDown = {},
                            onRemove = {},
                            onAdd = {},
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val labelBounds = composeRule.onNodeWithText(labelText)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val iconsAndLabelsBounds = composeRule.onNodeWithTag("hud_toolbar_style_icons_and_labels")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val iconsOnlyBounds = composeRule.onNodeWithTag("hud_toolbar_style_icons_only")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertReadableWidth("hud_toolbar_button_style_label", labelBounds, 1.dp, scale)
            assertWithinViewport("hud_toolbar_button_style_label", labelBounds, scale)
            assertWithinViewport("hud_toolbar_style_icons_and_labels", iconsAndLabelsBounds, scale)
            assertWithinViewport("hud_toolbar_style_icons_only", iconsOnlyBounds, scale)
            assertFalse(
                "Expected style chips not to overlap at fontScale=$scale ($iconsAndLabelsBounds vs $iconsOnlyBounds)",
                rectsOverlap(iconsAndLabelsBounds, iconsOnlyBounds),
            )
            assertTrue(
                "Expected style chips to stack below Button Style label at 320dp fontScale=$scale",
                iconsAndLabelsBounds.top >= labelBounds.bottom - 1.dp,
            )
        }
    }

    @Test
    fun voiceMicrophoneInputCardStacksLabelAboveMicCheckAt320dp1xAnd2x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val inputLevelText = app.getString(R.string.social_voice_mic_input_level_label)
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        VoiceMicrophoneInputCard(host = app.host)
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val labelBounds = composeRule.onNodeWithText(inputLevelText)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val buttonBounds = composeRule.onNodeWithTag("voice_mic_check_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .assertWidthIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertReadableWidth("voice_mic_input_level_label", labelBounds, 1.dp, scale)
            assertWithinViewport("voice_mic_input_level_label", labelBounds, scale)
            assertWithinViewport("voice_mic_check_toggle", buttonBounds, scale)
            assertTrue(
                "Expected Mic Check button (${buttonBounds.top}) to stack below Input Level (${labelBounds.bottom}) at fontScale=$scale",
                buttonBounds.top >= labelBounds.bottom - 1.dp,
            )
        }
    }

    @Test
    fun moneyThresholdCardStacksSummaryAboveStepperAt320dp1xAnd2x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val titleText = app.getString(R.string.sound_ui_money_threshold_title)
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        MoneyThresholdCard(threshold = 25, onChangeThreshold = {})
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val titleBounds = composeRule.onNodeWithText(titleText)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val decreaseBounds = composeRule.onNodeWithTag("sound_ui_money_threshold_decrease")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val valueBounds = composeRule.onNodeWithTag("sound_ui_money_threshold_value")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val increaseBounds = composeRule.onNodeWithTag("sound_ui_money_threshold_increase")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertReadableWidth("money_threshold_title", titleBounds, 1.dp, scale)
            assertWithinViewport("money_threshold_title", titleBounds, scale)
            assertWithinViewport("money_threshold_decrease", decreaseBounds, scale)
            assertWithinViewport("money_threshold_value", valueBounds, scale)
            assertWithinViewport("money_threshold_increase", increaseBounds, scale)
            assertTrue(
                "Expected stepper (${decreaseBounds.top}) to stack below title (${titleBounds.bottom}) at fontScale=$scale",
                decreaseBounds.top >= titleBounds.bottom - 1.dp,
            )
        }
    }

    @Test
    fun uiSoundInventoryPickerDialogKeepsSoundNameReadableAt320dp1x() {
        verifyUiSoundInventoryPickerDialogAt(fontScale = 1.0f)
    }

    @Test
    fun uiSoundInventoryPickerDialogKeepsSoundNameReadableAt320dp2x() {
        verifyUiSoundInventoryPickerDialogAt(fontScale = 2.0f)
    }

    private fun verifyUiSoundInventoryPickerDialogAt(fontScale: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val soundFolderId = UUID.fromString("00000000-0000-4000-8000-000000009101")
        val itemId = UUID.fromString("00000000-0000-4000-8000-000000009102")
        val assetId = UUID.fromString("00000000-0000-4000-8000-000000009103")
        val soundName = "Crystal Bell Notification"
        val soundState = InventoryState(
            folders = mapOf(
                soundFolderId to InventoryFolder(
                    id = soundFolderId,
                    parentId = UUID(0, 0),
                    name = "Sounds",
                    typeDefault = InventoryActionLogic.ASSET_SOUND,
                    version = 1,
                ),
            ),
            items = mapOf(
                soundFolderId to listOf(
                    InventoryItem(
                        id = itemId,
                        parentId = soundFolderId,
                        name = soundName,
                        assetType = InventoryActionLogic.ASSET_SOUND,
                        invType = 1,
                        description = "",
                        assetId = assetId,
                    ),
                ),
            ),
            loaded = setOf(soundFolderId),
        )

        RuntimeEnvironment.setFontScale(fontScale)
        withInventoryState(app.host.session, soundState) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    UiSoundInventoryPickerDialog(
                        host = app.host,
                        effect = UiSoundEffect.ALERT,
                        onSelectSound = {},
                        onDismiss = {},
                        filterDispatcher = Dispatchers.Unconfined,
                    )
                }
            }
            composeRule.waitForIdle()

            val nameBounds = composeRule.onNodeWithText(soundName)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val previewBounds = composeRule.onNodeWithTag("sound_ui_picker_preview_$assetId")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val selectBounds = composeRule.onNodeWithTag("sound_ui_picker_select_$assetId")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertReadableWidth("sound_picker_item_name", nameBounds, 1.dp, fontScale)
            assertTrue(
                "Expected preview (${previewBounds.top}) to stack below sound name (${nameBounds.bottom}) at fontScale=$fontScale",
                previewBounds.top >= nameBounds.bottom - 1.dp,
            )
            assertFalse(
                "Expected preview and select actions not to overlap at fontScale=$fontScale",
                rectsOverlap(previewBounds, selectBounds),
            )
        }
    }

    @Test
    fun gestureInventoryRowStacksTitleAboveActionButtonsAt320dp1xAnd2x() {
        val itemId = UUID.fromString("00000000-0000-4000-8000-000000009201")
        val gestureItem = InventoryItem(
            id = itemId,
            parentId = UUID(0, 0),
            name = "Victory Cheer Wave",
            assetType = 21,
            invType = 21,
            description = "/cheer",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000009202"),
        )
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        InventoryGestureRow(
                            item = gestureItem,
                            isActive = true,
                            gesturesEnabled = true,
                            selectionMode = false,
                            isSelected = false,
                            onToggleSelection = {},
                            onLongPressSelect = {},
                            onPlay = {},
                            onEdit = {},
                            onActivate = {},
                            onDeactivate = {},
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val rowBounds = composeRule.onNodeWithTag("gesture_inv_row_$itemId")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val playBounds = composeRule.onNodeWithTag("gesture_inv_play_$itemId")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val editBounds = composeRule.onNodeWithTag("gesture_inv_edit_$itemId")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertReadableWidth("gesture_inv_row", rowBounds, 150.dp, scale)
            assertWithinViewport("gesture_inv_row", rowBounds, scale)
            assertWithinViewport("gesture_inv_play", playBounds, scale)
            assertWithinViewport("gesture_inv_edit", editBounds, scale)
            assertTrue(
                "Expected gesture actions (${playBounds.top}) to stack below label (${rowBounds.bottom}) at fontScale=$scale",
                playBounds.top >= rowBounds.bottom - 1.dp,
            )
        }
    }

    @Test
    fun lslScriptDiagnosticsListStacksUploadAnywayBelowLintTitleAt320dp1xAnd2x() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val diagnostics = listOf(
            ScriptLintDiagnostic(
                line = 4,
                column = 12,
                severity = ScriptLintSeverity.ERROR,
                reason = ScriptLintReason.UnterminatedString,
            ),
        )
        val bannerTitle = app.resources.getQuantityString(
            R.plurals.world_lsl_script_editor_local_lint_banner_title,
            diagnostics.size,
            diagnostics.size,
        )
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        LslScriptDiagnosticsList(
                            showingLocalLint = true,
                            lintDiagnostics = diagnostics,
                            displayedErrors = emptyList(),
                            pendingUploadConfirm = true,
                            readOnly = false,
                            isConnected = true,
                            canSave = true,
                            source = "default {\n  state_entry() {\n    llSay(0, \"oops);\n  }\n}",
                            onPerformSimulatorSave = {},
                            onJumpToOffset = {},
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val titleBounds = composeRule.onNodeWithText(bannerTitle)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val uploadBounds = composeRule.onNodeWithTag("lsl_upload_anyway_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertReadableWidth("lsl_lint_banner_title", titleBounds, 1.dp, scale)
            assertWithinViewport("lsl_lint_banner_title", titleBounds, scale)
            assertWithinViewport("lsl_upload_anyway_button", uploadBounds, scale)
            assertTrue(
                "Expected Upload Anyway (${uploadBounds.top}) to stack below lint banner (${titleBounds.bottom}) at fontScale=$scale",
                uploadBounds.top >= titleBounds.bottom - 1.dp,
            )
        }
    }

    @Test
    fun groupBansActionRowWrapsCleanlyAt320dp1xAnd2x() {
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000009301")
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LazyColumn(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        groupBansTabContent(
                            banListState = GroupBanListState(groupId = groupId),
                            canBanAccess = true,
                            knownNames = emptyMap(),
                            actionError = null,
                            onRefresh = {},
                            onAddBan = {},
                            onUnban = {},
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val banBounds = composeRule.onNodeWithTag("group_ban_resident_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val refreshBounds = composeRule.onNodeWithTag("group_bans_refresh_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertReadableWidth("group_ban_resident_button", banBounds, AdaptiveActionBarDefaults.MIN_TOUCH_TARGET, scale)
            assertWithinViewport("group_ban_resident_button", banBounds, scale)
            assertWithinViewport("group_bans_refresh_button", refreshBounds, scale)
            assertFalse(
                "Expected Ban Resident and Refresh controls not to overlap at fontScale=$scale",
                rectsOverlap(banBounds, refreshBounds),
            )
        }
    }

    @Test
    fun groupRoleEditorStacksRoleFieldsAndSearchRowAt320dp1x() {
        verifyGroupRoleEditorAt(fontScale = 1.0f)
    }

    @Test
    fun groupRoleEditorStacksRoleFieldsAndSearchRowAt320dp2x() {
        verifyGroupRoleEditorAt(fontScale = 2.0f)
    }

    private fun verifyGroupRoleEditorAt(fontScale: Float) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000009401")
        val role = GroupRoleData(
            roleId = UUID.fromString("00000000-0000-4000-8000-000000009402"),
            name = "Moderators",
            title = "Group Moderator",
            description = "Manages chat and notices",
            powers = GroupPowers.MEMBER_INVITE,
            memberCount = 3,
        )

        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RoleEditorDialog(
                    host = app.host,
                    groupId = groupId,
                    existingRole = role,
                    isOwnersRole = false,
                    effectivePowers = GroupPowers.ROLE_PROPERTIES or GroupPowers.ROLE_CHANGE_ACTIONS,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithTag("group_role_title_input").performScrollTo()
        val nameBounds = composeRule.onNodeWithTag("group_role_name_input")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val titleBounds = titleNode
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertReadableWidth("group_role_name_input", nameBounds, 140.dp, fontScale)
        assertReadableWidth("group_role_title_input", titleBounds, 140.dp, fontScale)
        assertTrue(
            "Expected Role Title (${titleBounds.top}) to stack below Role Name (${nameBounds.bottom}) at fontScale=$fontScale",
            titleBounds.top >= nameBounds.bottom - 1.dp,
        )

        val enabledOnlyNode = composeRule.onNodeWithTag("group_role_abilities_enabled_only_chip").performScrollTo()
        val searchBounds = composeRule.onNodeWithTag("group_role_abilities_search_input")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val enabledOnlyBounds = enabledOnlyNode
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            .getUnclippedBoundsInRoot()

        assertReadableWidth("group_role_abilities_search_input", searchBounds, 140.dp, fontScale)
        assertTrue(
            "Expected Enabled Only chip (${enabledOnlyBounds.top}) to stack below search input (${searchBounds.bottom}) at fontScale=$fontScale",
            enabledOnlyBounds.top >= searchBounds.bottom - 1.dp,
        )
    }

    @Test
    fun localMeshTargetChipsStackCleanlyAt320dp1x() {
        verifyLocalMeshTargetChipsAt(fontScale = 1.0f)
    }

    @Test
    fun localMeshTargetChipsStackCleanlyAt320dp2x() {
        verifyLocalMeshTargetChipsAt(fontScale = 2.0f)
    }

    private fun verifyLocalMeshTargetChipsAt(fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalMeshManagerSheet(
                    entries = emptyList(),
                    bindings = emptyMap(),
                    selectedPrim = LocalMeshTargetOption(localId = 101L, displayName = "Wooden Crate"),
                    wornAttachments = listOf(
                        LocalMeshTargetOption(localId = 202L, displayName = "Cyber Visor"),
                    ),
                    onAddMesh = { _, _, _, _, _ -> error("unused") },
                    onReloadMesh = { _, _, _, _, _ -> null },
                    onAssignLod = { _, _, _, _, _ -> null },
                    onApplyMesh = { _, _ -> false },
                    onClearTargetOverride = { false },
                    onRezPlaceholder = { null },
                    onRemoveMesh = { emptyList() },
                    onUndoRemoveMesh = { _, _ -> },
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val primBounds = composeRule.onNodeWithTag("local_mesh_tab_selected_prim")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            .getUnclippedBoundsInRoot()
        val attachBounds = composeRule.onNodeWithTag("local_mesh_tab_worn_attachment")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
            .getUnclippedBoundsInRoot()

        assertReadableWidth("local_mesh_tab_selected_prim", primBounds, 140.dp, fontScale)
        assertReadableWidth("local_mesh_tab_worn_attachment", attachBounds, 140.dp, fontScale)
        assertWithinViewport("local_mesh_tab_selected_prim", primBounds, fontScale)
        assertWithinViewport("local_mesh_tab_worn_attachment", attachBounds, fontScale)
        assertTrue(
            "Expected Worn Attachment (${attachBounds.top}) to stack below Selected Prim (${primBounds.bottom}) at fontScale=$fontScale",
            attachBounds.top >= primBounds.bottom - 1.dp,
        )
    }

    @Test
    fun groupLandTierMetricsStackVerticallyAt320dp1xAnd2x() {
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000009501")
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        GroupLandTierContributionCard(
                            groupId = groupId,
                            personalContribution = 512,
                            totalLandInUse = 1024,
                            totalContributed = 2048,
                            onApplyContribution = { GroupContributionResult.Submitted },
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val inUseBounds = composeRule.onNodeWithTag("group_land_metric_in_use")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val contributedBounds = composeRule.onNodeWithTag("group_land_metric_contributed")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val availableBounds = composeRule.onNodeWithTag("group_land_metric_available")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertReadableWidth("group_land_metric_in_use", inUseBounds, 160.dp, scale)
            assertWithinViewport("group_land_metric_in_use", inUseBounds, scale)
            assertWithinViewport("group_land_metric_contributed", contributedBounds, scale)
            assertWithinViewport("group_land_metric_available", availableBounds, scale)
            assertTrue(
                "Expected Contributed (${contributedBounds.top}) below In Use (${inUseBounds.bottom}) at fontScale=$scale",
                contributedBounds.top >= inUseBounds.bottom - 1.dp,
            )
            assertTrue(
                "Expected Available (${availableBounds.top}) below Contributed (${contributedBounds.bottom}) at fontScale=$scale",
                availableBounds.top >= contributedBounds.bottom - 1.dp,
            )
        }
    }

    @Test
    fun quickPrefsBoundsFieldsStackAt320dp1x() {
        verifyQuickPrefsBoundsFieldsAt(fontScale = 1.0f)
    }

    @Test
    fun quickPrefsBoundsFieldsStackAt320dp2x() {
        verifyQuickPrefsBoundsFieldsAt(fontScale = 2.0f)
    }

    private fun verifyQuickPrefsBoundsFieldsAt(fontScale: Float) {
        val sliderEntry = requireNotNull(QuickPrefsCatalog.findByPrefKey("mesh_lod_factor"))
        val pinned = QuickPrefsPinnedControl(
            id = "pin-mesh-lod",
            prefKey = sliderEntry.prefKey,
        )

        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickPrefsEditPinnedDialog(
                    pinned = pinned,
                    entry = sliderEntry,
                    onDismiss = {},
                    onSave = { _, _, _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val minBounds = composeRule.onNodeWithTag("quick_prefs_bounds_min_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val maxBounds = composeRule.onNodeWithTag("quick_prefs_bounds_max_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertReadableWidth("quick_prefs_bounds_min_input", minBounds, 140.dp, fontScale)
        assertReadableWidth("quick_prefs_bounds_max_input", maxBounds, 140.dp, fontScale)
        assertTrue(
            "Expected Max input (${maxBounds.top}) to stack below Min input (${minBounds.bottom}) at fontScale=$fontScale",
            maxBounds.top >= minBounds.bottom - 1.dp,
        )
    }

    @Test
    fun scheduleWindowEditorStacksStartAndEndInputsAt320dp1xAnd2x() {
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                        ScheduleWindowEditor(
                            matchValue = "20:00-02:00@1,3,5",
                            onMatchValueChange = {},
                            tagPrefix = "schedule_test",
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val startBounds = composeRule.onNodeWithTag("schedule_test_start_input")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val endBounds = composeRule.onNodeWithTag("schedule_test_end_input")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertReadableWidth("schedule_test_start_input", startBounds, 160.dp, scale)
            assertReadableWidth("schedule_test_end_input", endBounds, 160.dp, scale)
            assertWithinViewport("schedule_test_start_input", startBounds, scale)
            assertWithinViewport("schedule_test_end_input", endBounds, scale)
            assertTrue(
                "Expected End input (${endBounds.top}) to stack below Start input (${startBounds.bottom}) at fontScale=$scale",
                endBounds.top >= startBounds.bottom - 1.dp,
            )
        }
    }

    @Test
    fun outfitsBreadcrumbBarEnforces48dpMinWidthAndHeightOnShortClickableSegments() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000009600")
        val rpId = UUID.fromString("00000000-0000-4000-8000-000000009601")
        val slId = UUID.fromString("00000000-0000-4000-8000-000000009602")
        val currentId = UUID.fromString("00000000-0000-4000-8000-000000009603")
        val trail = listOf(
            OutfitCategoryFolderNode(
                folder = InventoryFolder(id = rpId, parentId = rootId, name = "RP", typeDefault = -1, version = 1),
                parentId = rootId,
                relativePath = "RP",
            ),
            OutfitCategoryFolderNode(
                folder = InventoryFolder(id = slId, parentId = rpId, name = "SL", typeDefault = -1, version = 1),
                parentId = rpId,
                relativePath = "RP/SL",
            ),
            OutfitCategoryFolderNode(
                folder = InventoryFolder(id = currentId, parentId = slId, name = "Current", typeDefault = -1, version = 1),
                parentId = slId,
                relativePath = "RP/SL/Current",
            ),
        )
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                        OutfitsBreadcrumbBar(
                            breadcrumbTrail = trail,
                            onNavigateRoot = {},
                            onNavigateUp = {},
                            onNavigateToCategory = {},
                            testTagPrefix = "outfits_test",
                        )
                    }
                }
            }
        }

        for (scale in testedFontScales) {
            composeRule.runOnIdle { activeFontScale = scale }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onNodeWithTag("outfits_test_breadcrumb_root")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val rpBounds = composeRule.onNodeWithTag("outfits_test_breadcrumb_segment_$rpId")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val slBounds = composeRule.onNodeWithTag("outfits_test_breadcrumb_segment_$slId")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .assertHeightIsAtLeast(AdaptiveActionBarDefaults.MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected root breadcrumb >= 48dp x 48dp at fontScale=$scale, actual=${rootBounds.width}x${rootBounds.height}",
                rootBounds.width >= 48.dp && rootBounds.height >= 48.dp,
            )
            assertTrue(
                "Expected 'RP' ancestor breadcrumb >= 48dp x 48dp at fontScale=$scale, actual=${rpBounds.width}x${rpBounds.height}",
                rpBounds.width >= 48.dp && rpBounds.height >= 48.dp,
            )
            assertTrue(
                "Expected 'SL' ancestor breadcrumb >= 48dp x 48dp at fontScale=$scale, actual=${slBounds.width}x${slBounds.height}",
                slBounds.width >= 48.dp && slBounds.height >= 48.dp,
            )
        }
    }
}
