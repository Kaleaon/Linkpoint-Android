package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AppearanceBakeStage
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AppearanceSyncSuccessReason
import app.linkpoint.core.model.AppearanceUploadStage
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BodyShapeStudioPart3Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionStateFlow(session: ViewerSession, fieldName: String, value: T) {
        if (fieldName == "_wornWearables") {
            val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply { isAccessible = true }
            val store = storeField.get(session)
            val field = store.javaClass.getDeclaredField("_wornWearables").apply { isAccessible = true }
            val flow = field.get(store) as MutableStateFlow<T>
            flow.value = value
            return
        }
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun composeCopySaveAndTexturePickRespectOfflineAndBusyGuards() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shirtItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222201")
        val shirtTexId = UUID.fromString("ffffffff-2222-4222-8222-222222222202")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Test Shirt")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Test Shirt")
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId)
            // Keep SHIRT loaded + dirty so offline Robolectric does not replace the draft via fetchWornWearable.
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                baseShirt.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId),
                host.appearanceDraft.state.value.params,
                shirtItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            // Switch to SHIRT while connected and idle: Save As Copy and texture Pick are enabled.
            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled()

            val pickTag = "appearance_pick_texture_${AvatarTextureSlots.UPPER_SHIRT}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(pickTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(pickTag).assertIsEnabled()

            // Active Uploading sync disables texture Pick button.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingWearable(WearableType.SKIN)),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag(pickTag).assertIsNotEnabled()

            // Returning to Idle re-enables texture Pick button.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(pickTag).assertIsEnabled()

            // Scroll back to Save As Copy, open dialog, and verify disconnecting disables confirm & copy buttons.
            val _ = composeRule.onNodeWithTag("appearance_editor_list")
                .performScrollToNode(hasTestTag("appearance_save_as_copy"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled()

            setSessionStateFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsNotEnabled()

            val _ = composeRule.onNodeWithText("Cancel").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsNotEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun appearanceEditor_defaultAndNullTextureSlots_displayAsUnsetAndOpenEmptyPicker() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222211")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Test Skin")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Test Skin")
            val editedSkin = baseSkin
                .withTexture(AvatarTextureSlots.HEAD_BODYPAINT, AvatarTextureSlots.IMG_DEFAULT_AVATAR)
                .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, FaceAppearance.NULL_ID)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                editedSkin,
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()

            val headPickTag = "appearance_pick_texture_${AvatarTextureSlots.HEAD_BODYPAINT}"
            val upperPickTag = "appearance_pick_texture_${AvatarTextureSlots.UPPER_BODYPAINT}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(headPickTag))
            composeRule.waitForIdle()

            // Neither IMG_DEFAULT_AVATAR nor NULL_ID should render as a short UUID; both display as "—".
            val _ = composeRule.onAllNodesWithText(AvatarTextureSlots.IMG_DEFAULT_AVATAR.toString().take(8))
                .assertCountEquals(0)
            val _ = composeRule.onAllNodesWithText(FaceAppearance.NULL_ID.toString().take(8))
                .assertCountEquals(0)
            assertTrue(
                "Expected unset texture placeholder '—' to be displayed",
                composeRule.onAllNodesWithText("—").fetchSemanticsNodes().size >= 2,
            )

            val cancelLabel = app.getString(FeatureWorldToolsR.string.settings_cache_settings_cancel)

            // Opening Pick for IMG_DEFAULT_AVATAR slot must leave the UUID field empty behind disclosure.
            val _ = composeRule.onNodeWithTag(headPickTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle").performClick()
            composeRule.waitForIdle()
            val headFieldText = composeRule.onNodeWithTag("appearance_texture_uuid_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text
            assertEquals("", headFieldText)
            val _ = composeRule.onNodeWithText(cancelLabel).performClick()
            composeRule.waitForIdle()

            // Opening Pick for FaceAppearance.NULL_ID slot must also leave the UUID field empty behind disclosure.
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(upperPickTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(upperPickTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle").performClick()
            composeRule.waitForIdle()
            val upperFieldText = composeRule.onNodeWithTag("appearance_texture_uuid_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text
            assertEquals("", upperFieldText)
            val _ = composeRule.onNodeWithText(cancelLabel).performClick()
            composeRule.waitForIdle()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun appearanceEditor_clearTexture_writesImgDefaultAvatarAndDisplaysUnset() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val shirtItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222221")
        val customTexId = UUID.fromString("12345678-2222-4222-8222-222222222222")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Test Shirt")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Test Shirt")
            host.appearanceDraft.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHIRT,
                baseShirt.withTexture(AvatarTextureSlots.UPPER_SHIRT, customTexId),
                host.appearanceDraft.state.value.params,
                shirtItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_shirt").performClick()
            composeRule.waitForIdle()

            val pickTag = "appearance_pick_texture_${AvatarTextureSlots.UPPER_SHIRT}"
            val _ = composeRule.onNodeWithTag("appearance_editor_list").performScrollToNode(hasTestTag(pickTag))
            composeRule.waitForIdle()

            // Assigned custom texture displays its short UUID and pre-fills the picker UUID input behind disclosure.
            val _ = composeRule.onNodeWithText(customTexId.toString().take(8)).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag(pickTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle").performClick()
            composeRule.waitForIdle()
            val prefilledText = composeRule.onNodeWithTag("appearance_texture_uuid_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text
            assertEquals(customTexId.toString(), prefilledText)

            // Tapping Clear Texture writes IMG_DEFAULT_AVATAR into the wearable draft and displays "—".
            val clearLabel = app.getString(R.string.settings_outfits_appearance_clear_texture)
            val _ = composeRule.onNodeWithText(clearLabel).performClick()
            composeRule.waitForIdle()

            val updatedWearable = host.appearanceDraft.state.value.activeWearableFor(WearableType.SHIRT, shirtItemId)
            assertEquals(
                AvatarTextureSlots.IMG_DEFAULT_AVATAR,
                updatedWearable?.textures?.get(AvatarTextureSlots.UPPER_SHIRT),
            )
            val _ = composeRule.onAllNodesWithText(customTexId.toString().take(8)).assertCountEquals(0)
            val _ = composeRule.onAllNodesWithText(AvatarTextureSlots.IMG_DEFAULT_AVATAR.toString().take(8))
                .assertCountEquals(0)
            val _ = composeRule.onNodeWithText("—").assertIsDisplayed()

            // Re-opening Pick after clearing leaves the UUID field empty behind disclosure.
            val _ = composeRule.onNodeWithTag(pickTag).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_texture_uuid_input").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("appearance_texture_manual_uuid_toggle").performClick()
            composeRule.waitForIdle()
            val clearedFieldText = composeRule.onNodeWithTag("appearance_texture_uuid_input")
                .fetchSemanticsNode()
                .config[SemanticsProperties.EditableText]
                .text
            assertEquals("", clearedFieldText)
            val cancelLabel = app.getString(FeatureWorldToolsR.string.settings_cache_settings_cancel)
            val _ = composeRule.onNodeWithText(cancelLabel).performClick()
            composeRule.waitForIdle()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioSlidersDisableDuringActiveSyncAndReEnableWhenIdle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val sliderTag = "shape_slider_${heightSpec.id}"

        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shape_studio_list").performScrollToNode(hasTestTag(sliderTag))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(sliderTag).assertIsEnabled()

            // Active Baking sync disables BodyShapeStudio sliders.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Baking(AppearanceBakeStage.BAKING_APPEARANCE),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag(sliderTag).assertIsNotEnabled()

            // Returning to Idle re-enables sliders.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(sliderTag).assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeBodyShapeStudioContentRendersSingleUndoAndRedoControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = 1L,
                ),
            )
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.80f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shape_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_redo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_sheet_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_sheet_redo_button").assertDoesNotExist()
            val _ = composeRule.onAllNodesWithTag("shape_undo").assertCountEquals(1)
            val _ = composeRule.onAllNodesWithTag("shape_redo").assertCountEquals(1)
            val _ = composeRule
                .onAllNodesWithText(app.getString(R.string.settings_outfits_appearance_undo))
                .assertCountEquals(1)
            val _ = composeRule
                .onAllNodesWithText(app.getString(R.string.settings_outfits_appearance_redo))
                .assertCountEquals(1)
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeBodyShapeStudioSheetRendersSingleUndoRedoAndRunsHandlers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val baseline = VisualParams.defaultParams().also { it[VisualParams.IDX_HEIGHT] = 100.toByte() }

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = baseline,
                    revision = 1L,
                ),
            )
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 0.80f)
            val editedByte = host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT]
            assertTrue(
                "Seeded height edit must be undoable before composing",
                host.appearanceDraft.state.value.canUndo,
            )
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Idle,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioSheet(host = host, onClose = {})
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shape_sheet_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_sheet_redo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("shape_redo_button").assertDoesNotExist()
            val _ = composeRule.onAllNodesWithTag("shape_undo").assertCountEquals(1)
            val _ = composeRule.onAllNodesWithTag("shape_redo").assertCountEquals(1)
            val _ = composeRule
                .onAllNodesWithText(app.getString(R.string.settings_outfits_appearance_undo))
                .assertCountEquals(1)
            val _ = composeRule
                .onAllNodesWithText(app.getString(R.string.settings_outfits_appearance_redo))
                .assertCountEquals(1)

            // Tapping Undo in BodyShapeHistoryBar runs handleUndo() and updates localStatus.
            val _ = composeRule.onNodeWithTag("shape_undo").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(100.toByte(), host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])
            val _ = composeRule
                .onNodeWithText(app.getString(R.string.settings_outfits_appearance_undid_edit))
                .assertExists()

            // Tapping Redo in BodyShapeHistoryBar runs handleRedo() and updates localStatus.
            val _ = composeRule.onNodeWithTag("shape_redo").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(editedByte, host.appearanceDraft.state.value.params[VisualParams.IDX_HEIGHT])
            val _ = composeRule
                .onNodeWithText(app.getString(R.string.settings_outfits_appearance_redid_edit))
                .assertExists()
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeBodyShapeStudioSaveAsNewOpensDialogAndRespectsGuards() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId

        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            // Unhydrated and disconnected -> Save as New Shape exists inside overflow menu with >= 48dp target and is disabled.
            val _ = composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
            composeRule.waitForIdle()
            val saveAsNode = composeRule.onNodeWithTag("shape_save_as_new")
            val _ = saveAsNode.assertExists()
            val _ = saveAsNode.assertHeightIsAtLeast(48.dp)
            val _ = saveAsNode.assertIsNotEnabled()

            // Hydrated but disconnected -> still disabled.
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsNotEnabled()

            // Hydrated and connected while idle -> enabled.
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled()

            // Active sync -> disabled.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsNotEnabled()

            // Returning to Idle re-enables Save as New Shape and tapping opens SaveShapeAsDialog.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("save_shape_name_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("save_shape_confirm").assertIsDisplayed()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun composeBodyShapeStudioSheetAllowsCloseDuringActiveSyncWithoutDiscardPrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId

        val previousSync = host.session.appearanceSyncState.value
        var closeCount = 0
        var closeAudioCount = 0
        try {
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            // Make shape dirty so a non-saving close would normally prompt to discard.
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onSliderChanged(heightSpec, 0.85f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(
                        LocalModalTransitionCloseAudio provides { closeAudioCount += 1 },
                    ) {
                        BodyShapeStudioSheet(
                            host = host,
                            onClose = { closeCount += 1 },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Active Uploading sync -> close button stays enabled and closes cleanly without discard prompt.
            composeRule.mainClock.autoAdvance = false
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_sheet_close").assertIsEnabled().performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals("Active save close must invoke onClose cleanly", 1, closeCount)
            assertEquals("Active save close must emit modal close audio", 1, closeAudioCount)
            composeRule.onAllNodesWithTag("shape_sheet_discard_confirm").assertCountEquals(0)

            // Active Baking sync -> close button remains enabled.
            setSessionStateFlow<AppearanceSyncState>(
                host.session,
                "_appearanceSyncState",
                AppearanceSyncState.Baking(AppearanceBakeStage.SYNCING_BODY_SHAPE),
            )
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_sheet_close").assertIsEnabled().performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertEquals(2, closeCount)
            composeRule.onAllNodesWithTag("shape_sheet_discard_confirm").assertCountEquals(0)

            // Returning to Idle with dirty edits still shows the discard guard on close.
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_sheet_close").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals("Dirty Idle close must prompt instead of closing immediately", 2, closeCount)
            val _ = composeRule.onNodeWithTag("shape_sheet_discard_confirm").assertIsDisplayed()
        } finally {
            composeRule.mainClock.autoAdvance = true
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
        }
    }

    @Test
    fun syncStateIdleClearsSyncPendingAndSaveAsNewPendingWhilePreservingDirty() {
        val avatarId = UUID.fromString("11111111-2222-3333-4444-555555555599")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        var state = BodyShapeEditorState.initial(
            AvatarAppearanceState(
                avatarId = avatarId,
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )
        state = state.onSliderChanged(heightSpec, 0.85f)
        state = state.onSyncStarted(saveAsNew = true)
        assertTrue(state.syncPending)
        assertTrue(state.syncSaveAsNewPending)
        assertTrue(state.dirty)

        state = state.onSyncStateChanged(AppearanceSyncState.Uploading())
        assertTrue(state.syncPending)
        assertTrue(state.syncSaveAsNewPending)

        state = state.onSyncStateChanged(AppearanceSyncState.Idle)
        assertFalse("Idle transition must clear syncPending", state.syncPending)
        assertFalse("Idle transition must clear syncSaveAsNewPending", state.syncSaveAsNewPending)
        assertTrue("Idle transition after cancellation must keep unsaved edits dirty", state.dirty)
    }

    @Test
    fun composeBodyShapeStudioDismissDuringSaveCompletesInSessionScopeAndUnlocksOnReopen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        val saveStarted = CompletableDeferred<Unit>()
        val releaseSave = CompletableDeferred<Unit>()
        var cancelled = false
        var completed = false
        var sheetOpen by mutableStateOf(true)

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onSliderChanged(heightSpec, 0.80f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (sheetOpen) {
                        BodyShapeStudioContent(
                            host = host,
                            saveAndSyncShapeAction = { _, _, _ ->
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
                                )
                                val _ = saveStarted.complete(Unit)
                                try {
                                    releaseSave.await()
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedAndSyncedShape),
                                    )
                                    completed = true
                                    true
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    cancelled = true
                                    throw e
                                }
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Start save, verify button disables while active.
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { saveStarted.isCompleted }
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsNotEnabled()

            // Simulate Back dismissal removing BodyShapeStudioSheet from composition.
            sheetOpen = false
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            assertFalse("Dismissing sheet must not cancel the session-scoped save", cancelled)

            // Allow background save to complete while sheet is closed.
            val _ = releaseSave.complete(Unit)
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                completed && !host.session.appearanceSaveActive.value && !host.appearanceDraft.state.value.dirty
            }
            assertFalse("Session-scoped save must not be cancelled", cancelled)
            assertFalse("Draft syncPending must be cleared after background completion", host.appearanceDraft.state.value.syncPending)

            // Reopen editor -> controls are unlocked and ready.
            sheetOpen = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            val _ = releaseSave.complete(Unit)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeAppearanceEditorTabSwitchDuringWearableSavesCompletesAndUnlocksOnReturn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.randomUUID()
        val skinAssetId = UUID.randomUUID()
        val copyItemId = UUID.randomUUID()
        val copyAssetId = UUID.randomUUID()
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "Editable Skin")
            .withSliderNormalized(skinSpec, 80f / 255f)

        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        val previousWorn = host.session.wornWearables.value

        val inPlaceStarted = CompletableDeferred<Unit>()
        val inPlaceRelease = CompletableDeferred<Unit>()
        var inPlaceCancelled = false

        val copyStarted = CompletableDeferred<Unit>()
        val copyRelease = CompletableDeferred<Unit>()
        var copyCancelled = false

        var tabVisible by mutableStateOf(true)

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(
                    WearableType.SKIN to listOf(
                        WornWearable(
                            wearableType = WearableType.SKIN,
                            itemId = skinItemId,
                            assetId = skinAssetId,
                            name = "Editable Skin",
                        ),
                    ),
                ),
            )
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams().also { it[skinSpec.paramIndex] = 80.toByte() },
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val editedSkin = baseSkin.withSliderNormalized(skinSpec, 0.90f)
            val editedParams = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 0.90f)
            val _ = host.appearanceDraft.onWearableEdited(
                slot = WearableType.SKIN,
                nextWearable = editedSkin,
                nextParams = editedParams,
                itemId = skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (tabVisible) {
                        AppearanceEditorTab(
                            host = host,
                            canModifyWearableOverride = { _, _ -> true },
                            canSaveWearableInPlaceOverride = { _, _ -> true },
                            saveWearableInPlaceAction = { _, _, _, _ ->
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingWearable(WearableType.SKIN)),
                                )
                                val _ = inPlaceStarted.complete(Unit)
                                try {
                                    inPlaceRelease.await()
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearable(WearableType.SKIN, "My Skin")),
                                    )
                                    UUID.randomUUID()
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    inPlaceCancelled = true
                                    throw e
                                }
                            },
                            saveWearableAsCopyAction = { slot, _, newName, _, _ ->
                                setSessionStateFlow<AppearanceSyncState>(
                                    host.session,
                                    "_appearanceSyncState",
                                    AppearanceSyncState.Uploading(AppearanceUploadStage.SavingNewWearable(WearableType.SKIN)),
                                )
                                val _ = copyStarted.complete(Unit)
                                try {
                                    copyRelease.await()
                                    val worn = WornWearable(
                                        wearableType = slot,
                                        itemId = copyItemId,
                                        assetId = copyAssetId,
                                        name = newName,
                                    )
                                    setSessionStateFlow(
                                        host.session,
                                        "_wornWearables",
                                        mapOf(WearableType.SKIN to listOf(worn)),
                                    )
                                    setSessionStateFlow<AppearanceSyncState>(
                                        host.session,
                                        "_appearanceSyncState",
                                        AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.SavedWearableCopyBaked("Saved copy")),
                                    )
                                    worn
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    copyCancelled = true
                                    throw e
                                }
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Select SKIN slot and trigger in-place save.
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { inPlaceStarted.isCompleted }
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsNotEnabled()

            // Switch away from AppearanceEditorTab while in-place save is in flight.
            tabVisible = false
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            assertFalse("Tab switch must not cancel in-place wearable save", inPlaceCancelled)

            // Finish in-place save in background and verify draft clears SKIN dirty state.
            val _ = inPlaceRelease.complete(Unit)
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                !host.session.appearanceSaveActive.value &&
                    !host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId)
            }
            assertFalse(inPlaceCancelled)

            // Return to tab -> controls are unlocked; make a new SKIN edit and start a copy save, then switch tabs again.
            val _ = host.appearanceDraft.onWearableEdited(
                slot = WearableType.SKIN,
                nextWearable = editedSkin,
                nextParams = editedParams,
                itemId = skinItemId,
            )
            tabVisible = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { copyStarted.isCompleted }
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()

            tabVisible = false
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            assertFalse("Tab switch must not cancel wearable copy save", copyCancelled)

            val _ = copyRelease.complete(Unit)
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                !host.session.appearanceSaveActive.value &&
                    host.appearanceDraft.state.value.activeWearableFor(WearableType.SKIN, copyItemId) != null
            }
            assertFalse(copyCancelled)

            // Return to tab -> Save As Copy control is unlocked again on the newly equipped copy.
            val savedCopyWearable = host.appearanceDraft.state.value.activeWearableFor(WearableType.SKIN, copyItemId)!!
            val _ = host.appearanceDraft.onWearableEdited(
                slot = WearableType.SKIN,
                nextWearable = savedCopyWearable,
                nextParams = editedParams,
                itemId = copyItemId,
            )
            tabVisible = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            val _ = inPlaceRelease.complete(Unit)
            val _ = copyRelease.complete(Unit)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeForcedSessionCancellationResetsSyncStateClearsPendingAndUnlocksControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        val saveStarted = CompletableDeferred<Unit>()
        val neverComplete = CompletableDeferred<Unit>()

        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onSliderChanged(heightSpec, 0.75f)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(
                        host = host,
                        saveAndSyncShapeAction = { _, _, _ ->
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Uploading(AppearanceUploadStage.UploadingShape),
                            )
                            val _ = saveStarted.complete(Unit)
                            neverComplete.await()
                            true
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { saveStarted.isCompleted }
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsNotEnabled()
            assertTrue(host.appearanceDraft.state.value.syncPending)

            // Forced session cancellation via logout resets sync state to Idle, clears pending flags,
            // and triggers the draft reset collector.
            runBlocking { host.session.logout() }
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                host.session.appearanceSyncState.value is AppearanceSyncState.Idle &&
                    !host.session.appearanceSaveActive.value &&
                    !host.appearanceDraft.state.value.syncPending &&
                    !host.appearanceDraft.state.value.hydrated
            }
            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()

            // Reconnect and re-hydrate appearance -> editor controls are automatically unlocked.
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            host.appearanceDraft.onAppearanceUpdate(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = host.session.selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 2L,
                ),
            )
            composeRule.waitUntil(timeoutMillis = 3_000L) { host.appearanceDraft.state.value.hydrated }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled()
        } finally {
            composeRule.mainClock.autoAdvance = true
            neverComplete.cancel()
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioBlankSyncFailureUsesLocalizedFallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId

        val previousState = host.session.state.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(
                        host = host,
                        saveAndSyncShapeAction = { _, _, _ ->
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(AppearanceSyncFailureReason.ShapeSyncFailed()),
                            )
                            false
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shape_sync_grid").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            val expectedFallback = app.getString(R.string.core_appearance_failed_shape_sync)
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(expectedFallback).assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun onSyncStateChangedPostUploadRebakeFailurePromotesNewShapeCopyAndClearsDirty() {
        val ownerId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
        val oldShapeId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000002")
        val newShapeId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000003")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val readOnlyShape = LLWearable.createDefault(WearableType.SHAPE, "Locked Shape").copy(
            permissions = WearablePermissions(
                baseMask = WearablePermissions.PERM_COPY,
                ownerMask = WearablePermissions.PERM_COPY,
                groupMask = 0L,
                everyoneMask = 0L,
                nextOwnerMask = WearablePermissions.PERM_COPY,
                creatorId = UUID.randomUUID(),
                ownerId = ownerId,
            ),
        )
        assertFalse(readOnlyShape.permissions.isModifiable)

        var state = BodyShapeEditorState.initial(null).onWearableLoaded(
            slot = WearableType.SHAPE,
            wearable = readOnlyShape,
            itemId = oldShapeId,
        )
        val editedParams = VisualParams.writeSlider(state.params, heightSpec, 0.85f)
        state = state.onWearableEdited(
            slot = WearableType.SHAPE,
            nextWearable = readOnlyShape.withSliderNormalized(heightSpec, 0.85f),
            nextParams = editedParams,
            itemId = oldShapeId,
        )
        assertTrue(state.dirty)
        assertTrue(state.isSlotDirty(WearableType.SHAPE, oldShapeId))

        state = state.onSyncStarted(saveAsNew = true)
        state = state.onSyncStateChanged(
            syncState = AppearanceSyncState.Failed(
                failureReason = AppearanceSyncFailureReason.ShapeUploadedBakeFailed,
                retryable = true,
                persisted = true,
            ),
            shapeItemId = newShapeId,
            shapeName = "My Editable Shape",
            ownerId = ownerId,
        )

        assertFalse("Post-upload rebake failure must clear syncPending", state.syncPending)
        assertFalse("Post-upload rebake failure must clear dirty state", state.dirty)
        assertFalse("Post-upload rebake failure must clear shape dirty slot", state.isSlotDirty(WearableType.SHAPE, newShapeId))
        val promoted = state.activeWearableFor(WearableType.SHAPE, newShapeId)
        assertNotNull("Expected promoted shape wearable for new itemId", promoted)
        assertTrue("Promoted new shape copy must be modifiable", promoted!!.permissions.isModifiable)
        assertEquals("My Editable Shape", promoted.name)
    }

    @Test
    fun onWearableLoadedDoesNotCopyStaleReadOnlyDraftOntoNewlyWornItemId() {
        val ownerId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001")
        val oldShapeId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000002")
        val newShapeId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000003")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val readOnlyShape = LLWearable.createDefault(WearableType.SHAPE, "Locked Shape").copy(
            permissions = WearablePermissions(
                baseMask = WearablePermissions.PERM_COPY,
                ownerMask = WearablePermissions.PERM_COPY,
                groupMask = 0L,
                everyoneMask = 0L,
                nextOwnerMask = WearablePermissions.PERM_COPY,
                creatorId = UUID.randomUUID(),
                ownerId = ownerId,
            ),
        )
        val editableNewShape = LLWearable.createDefault(WearableType.SHAPE, "Editable Copy").copy(
            permissions = WearablePermissions.forNewOwnedCopy(ownerId = ownerId),
        )
        assertFalse(readOnlyShape.permissions.isModifiable)
        assertTrue(editableNewShape.permissions.isModifiable)

        var state = BodyShapeEditorState.initial(null).onWearableLoaded(
            slot = WearableType.SHAPE,
            wearable = readOnlyShape,
            itemId = oldShapeId,
        )
        state = state.onWearableEdited(
            slot = WearableType.SHAPE,
            nextWearable = readOnlyShape.withSliderNormalized(heightSpec, 0.8f),
            nextParams = VisualParams.writeSlider(state.params, heightSpec, 0.8f),
            itemId = oldShapeId,
        )
        assertTrue(state.isSlotDirty(WearableType.SHAPE, oldShapeId))

        state = state.onWearableLoaded(
            slot = WearableType.SHAPE,
            wearable = editableNewShape,
            itemId = newShapeId,
        )

        val active = state.activeWearableFor(WearableType.SHAPE, newShapeId)
        assertNotNull(active)
        assertTrue(
            "Newly worn shape with different itemId must retain modifiable permissions",
            active!!.permissions.isModifiable,
        )
        assertEquals("Editable Copy", active.name)
        assertFalse("Stale dirty flag from old itemId must not carry over to new itemId", state.isSlotDirty(WearableType.SHAPE, newShapeId))
        assertFalse(state.dirty)
    }

    @Test
    fun composeNonShapeInPlaceRebakeFailureClearsDirtyAndRetryClearsBannerOnRecovery() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val skinItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val skinAssetId = UUID.fromString("cccccccc-1111-4111-8111-111111111102")
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, skinAssetId, "My Skin")),
        )
        val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
        val rebakeErrorMsg = "Wearable uploaded, but the grid bake request failed. Tap Retry to rebake."
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SKIN,
                baseSkin.withTexture(AvatarTextureSlots.HEAD_BODYPAINT, UUID.randomUUID()),
                host.appearanceDraft.state.value.params,
                skinItemId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        saveWearableInPlaceAction = { _, _, _, _ ->
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.GridBakeRequestFailed(rebakeErrorMsg),
                                    retryable = true,
                                    persisted = true,
                                ),
                            )
                            UUID.randomUUID()
                        },
                        rebakeAction = {
                            rebakeCalls++
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.BakedOnGrid),
                            )
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertFalse(
                "In-place save with post-upload rebake failure must clear dirtySlots",
                host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId),
            )
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals("Retry must trigger rebakeAvatarTextures once", 1, rebakeCalls)
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
            composeRule.onNodeWithText(rebakeErrorMsg).assertDoesNotExist()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioPostUploadRebakeFailureRetryRebakesWithoutReuploading() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.fromString("dddddddd-1111-4111-8111-111111111100")
        val oldShapeId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val newShapeId = UUID.fromString("dddddddd-1111-4111-8111-111111111102")
        val rebakeErrorMsg = "Shape uploaded, but the grid bake request failed. Tap Retry to rebake."
        val readOnlyShape = LLWearable.createDefault(WearableType.SHAPE, "Locked Shape").copy(
            permissions = WearablePermissions(
                baseMask = WearablePermissions.PERM_COPY,
                ownerMask = WearablePermissions.PERM_COPY,
                groupMask = 0L,
                everyoneMask = 0L,
                nextOwnerMask = WearablePermissions.PERM_COPY,
                creatorId = UUID.randomUUID(),
                ownerId = selfId,
            ),
        )
        var uploadCalls = 0
        var rebakeCalls = 0

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        try {
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(
                host.session,
                "_wornWearables",
                mapOf(WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, oldShapeId, UUID.randomUUID(), "Locked Shape"))),
            )
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)
            host.appearanceDraft.reset(
                selfId = host.session.selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId,
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, readOnlyShape, oldShapeId)
            val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
            val _ = host.appearanceDraft.onWearableEdited(
                WearableType.SHAPE,
                readOnlyShape.withSliderNormalized(heightSpec, 0.8f),
                VisualParams.writeSlider(host.appearanceDraft.state.value.params, heightSpec, 0.8f),
                oldShapeId,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(
                        host = host,
                        saveAndSyncShapeAction = { _, _, newName ->
                            uploadCalls++
                            setSessionStateFlow(
                                host.session,
                                "_wornWearables",
                                mapOf(
                                    WearableType.SHAPE to listOf(
                                        WornWearable(
                                            WearableType.SHAPE,
                                            newShapeId,
                                            UUID.randomUUID(),
                                            newName ?: "Locked Shape (Edited)",
                                        ),
                                    ),
                                ),
                            )
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.GridBakeRequestFailed(rebakeErrorMsg),
                                    retryable = true,
                                    persisted = true,
                                ),
                            )
                            false
                        },
                        rebakeAction = {
                            rebakeCalls++
                            setSessionStateFlow<AppearanceSyncState>(
                                host.session,
                                "_appearanceSyncState",
                                AppearanceSyncState.Succeeded(AppearanceSyncSuccessReason.BakedOnGrid),
                            )
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("shape_save_as_new").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("save_shape_confirm").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals(1, uploadCalls)
            assertFalse("Post-upload rebake failure must clear dirty state", host.appearanceDraft.state.value.dirty)
            assertTrue(
                "Newly saved shape copy must be modifiable even after rebake failure",
                host.appearanceDraft.state.value.activeWearableFor(WearableType.SHAPE, newShapeId)?.permissions?.isModifiable == true,
            )
            val _ = composeRule.onNodeWithTag("shape_sync_error_banner").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("shape_sync_retry_button").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertEquals("Retry on post-upload rebake failure must not re-upload", 1, uploadCalls)
            assertEquals("Retry on post-upload rebake failure must invoke rebakeAction", 1, rebakeCalls)
            composeRule.onNodeWithTag("shape_sync_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("shape_sync_success_banner").assertIsDisplayed()
        } finally {
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = host.session.selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioShowsNoPreviewNoteOnlyOnClassicMorphSliders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val noPreviewNote = app.getString(R.string.settings_outfits_appearance_classic_morph_no_preview)

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            // Default Body category contains only active sliders -> no classic-morph note.
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)

            // Searching for a classic facial vertex morph slider no longer displays the no-preview note.
            composeRule.onNodeWithTag("shape_slider_search").performTextReplacement("Eyelash Length")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Eyelash Length (Eyes)").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)

            // Searching for an active slider keeps the note absent.
            composeRule.onNodeWithTag("shape_slider_search").performTextReplacement("Height")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Height (Body)").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeBodyShapeStudioSingleColumnSearchScrollsToFirstMatchingCategoryAccordion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val query = "Length"

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )

            val isMale = host.appearanceDraft.state.value.isMale
            val matchingGroups = BodyShapeEditorLogic.visibleGroupedSliders(
                slot = WearableType.SHAPE,
                selectedCategory = "Body",
                query = query,
                isMale = isMale,
                labelResolver = { visualParamLabel(app, it) },
                categoryResolver = { appearanceCategoryLabel(app, it) },
            )
            assertTrue(
                "Expected query '$query' to match multiple categories, got ${matchingGroups.keys}",
                matchingGroups.size > 1,
            )
            val firstCategory = matchingGroups.keys.first()
            val firstSlider = matchingGroups.getValue(firstCategory).first()

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BodyShapeStudioContent(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shape_slider_search").performTextReplacement(query)
            composeRule.waitForIdle()

            // Single-column search must scroll to index 3 (the first matching category accordion),
            // keeping both the first matching accordion and its first slider visible without manual scrolling.
            val _ = composeRule.onNodeWithTag("shape_cat_accordion_$firstCategory").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("shape_slider_${firstSlider.id}").assertIsDisplayed()
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeAppearanceEditorTabShowsNoPreviewNoteOnlyOnClassicMorphSlidersAndPreservesHoverSummary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        val noPreviewNote = app.getString(R.string.settings_outfits_appearance_classic_morph_no_preview)
        val hoverSummary = app.getString(R.string.appearance_wearable_shape_hover_summary)

        try {
            host.appearanceDraft.reset(
                selfId = selfId,
                appearance = AvatarAppearanceState(
                    avatarId = selfId ?: UUID.randomUUID(),
                    visualParams = VisualParams.defaultParams(),
                    revision = 1L,
                ),
            )
            val baselineWearable = LLWearable.createDefault(WearableType.SHAPE, "Test Shape")
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baselineWearable)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val listNode = composeRule.onNodeWithTag("appearance_editor_list")

            // Default Body category: Hover preserves its summary and no classic-morph note appears.
            val _ = listNode.performScrollToNode(hasTestTag("appearance_slider_${VisualParams.PARAM_ID_HOVER}"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText(hoverSummary).assertIsDisplayed()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)

            // Switch to Eyes category: classic vertex morph sliders (Eyelash Length, Eye Pop) no longer show the note.
            val _ = listNode.performScrollToNode(hasTestTag("appearance_shape_category_row"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_shape_category_row")
                .performScrollToNode(hasTestTag("appearance_shape_cat_chip_Eyes"))
            val _ = composeRule.onNodeWithTag("appearance_shape_cat_chip_Eyes").performClick()
            composeRule.waitForIdle()
            val _ = listNode.performScrollToNode(hasTestTag("appearance_slider_518"))
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)

            // Switch back to Body category: note disappears on active sliders.
            val _ = listNode.performScrollToNode(hasTestTag("appearance_shape_category_row"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_shape_category_row")
                .performScrollToNode(hasTestTag("appearance_shape_cat_chip_Body"))
            val _ = composeRule.onNodeWithTag("appearance_shape_cat_chip_Body").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onAllNodesWithText(noPreviewNote).assertCountEquals(0)
        } finally {
            host.appearanceDraft.reset(selfId = selfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun composeSkinSaveAndCopyOmitCombinedParamsAndKeepDirtyShapePreviewInScene() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = host.session.selfId ?: UUID.fromString("ffffffff-2222-4222-8222-222222222200")
        val shapeItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222201")
        val skinItemId = UUID.fromString("ffffffff-2222-4222-8222-222222222202")
        val copiedSkinId = UUID.fromString("ffffffff-2222-4222-8222-222222222203")
        val heightSpec = VisualParams.EDITABLE_SLIDERS.first { it.paramIndex == VisualParams.IDX_HEIGHT }
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val wornMap = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shapeItemId, UUID.randomUUID(), "My Shape")),
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "My Skin")),
        )

        val previousState = host.session.state.value
        val previousWorn = host.session.wornWearables.value
        val previousSync = host.session.appearanceSyncState.value
        val selfIdField = host.session.javaClass.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        val previousSelfId = selfIdField.get(host.session) as UUID?
        try {
            selfIdField.set(host.session, avatarId)
            setSessionStateFlow(host.session, "_state", ConnectionState.CONNECTED)
            setSessionStateFlow(host.session, "_wornWearables", wornMap)
            setSessionStateFlow<AppearanceSyncState>(host.session, "_appearanceSyncState", AppearanceSyncState.Idle)

            val persistedBaseline = VisualParams.defaultParams().also {
                it[VisualParams.IDX_HEIGHT] = 100.toByte()
                it[skinSpec.paramIndex] = 60.toByte()
            }
            val _ = host.session.scene.applyAvatarAppearance(
                avatarId = avatarId,
                textureEntryBytes = ByteArray(0),
                visualParams = persistedBaseline,
                appearanceVersion = 1,
                cofVersion = 2,
                hoverHeight = Vec3.ZERO,
                authoritative = true,
            )
            host.appearanceDraft.reset(
                selfId = avatarId,
                appearance = host.session.scene.avatarAppearance(avatarId),
            )
            val baseShape = LLWearable.createDefault(WearableType.SHAPE, "My Shape")
                .withSliderNormalized(heightSpec, 100f / 255f)
            val baseSkin = LLWearable.createDefault(WearableType.SKIN, "My Skin")
                .withSliderNormalized(skinSpec, 60f / 255f)
            host.appearanceDraft.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
            host.appearanceDraft.onWearableLoaded(WearableType.SKIN, baseSkin, skinItemId)

            // Dirty SHAPE height -> 220 and SKIN -> 195.
            val _ = host.appearanceDraft.onSliderCommitted(heightSpec, 220f / 255f, itemId = shapeItemId)
            val editedSkin = baseSkin.withSliderNormalized(skinSpec, 195f / 255f)
            val combinedDraft = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 195f / 255f)
            val _ = host.appearanceDraft.onWearableEdited(WearableType.SKIN, editedSkin, combinedDraft, skinItemId)
            applyShapePreviewToScene(host = host, selfId = avatarId, nextParams = combinedDraft, authoritative = false)

            var inPlaceRecordedParams: ByteArray? = ByteArray(1)
            var copyRecordedParams: ByteArray? = ByteArray(1)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AppearanceEditorTab(
                        host = host,
                        canModifyWearableOverride = { _, _ -> true },
                        canSaveWearableInPlaceOverride = { _, _ -> true },
                        saveWearableInPlaceAction = { _, wearable, visualParams, _ ->
                            inPlaceRecordedParams = visualParams
                            val persistedNext = wearable.applyToVisualParams(
                                host.session.scene.avatarAppearance(avatarId)!!.persistedVisualParams,
                            )
                            host.session.scene.commitPersistedVisualParams(
                                avatarId = avatarId,
                                persistedVisualParams = persistedNext,
                                previewVisualParams = persistedNext,
                            )
                            UUID.randomUUID()
                        },
                        saveWearableAsCopyAction = { _, wearable, newName, visualParams, _ ->
                            copyRecordedParams = visualParams
                            val persistedNext = wearable.applyToVisualParams(
                                host.session.scene.avatarAppearance(avatarId)!!.persistedVisualParams,
                            )
                            host.session.scene.commitPersistedVisualParams(
                                avatarId = avatarId,
                                persistedVisualParams = persistedNext,
                                previewVisualParams = persistedNext,
                            )
                            WornWearable(WearableType.SKIN, copiedSkinId, UUID.randomUUID(), newName)
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            // Switch to SKIN and tap Save.
            val _ = composeRule.onNodeWithTag("appearance_slot_skin").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_save").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertNull("Save must not pass combined editorState.params", inPlaceRecordedParams)
            assertFalse("SKIN dirty state must clear after save", host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, skinItemId))
            assertTrue("SHAPE must remain dirty after SKIN save", host.appearanceDraft.state.value.isSlotDirty(WearableType.SHAPE, shapeItemId))
            val sceneAfterSave = host.session.scene.avatarAppearance(avatarId)!!
            assertEquals("Local 3D preview must keep dirty SHAPE height", 220, sceneAfterSave.visualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Persisted baseline must keep original SHAPE height", 100, sceneAfterSave.persistedVisualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Persisted baseline must reflect saved SKIN", 195, sceneAfterSave.persistedVisualParams[skinSpec.paramIndex].toInt() and 0xFF)

            // Edit SKIN again and Save As Copy while SHAPE stays dirty.
            val editedSkin2 = editedSkin.withSliderNormalized(skinSpec, 211f / 255f)
            val combinedDraft2 = VisualParams.writeSlider(host.appearanceDraft.state.value.params, skinSpec, 211f / 255f)
            val _ = host.appearanceDraft.onWearableEdited(WearableType.SKIN, editedSkin2, combinedDraft2, skinItemId)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("appearance_save_as_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_confirm_save_copy").assertIsEnabled().performClick()
            composeRule.waitForIdle()

            assertNull("Save As Copy must not pass combined editorState.params", copyRecordedParams)
            assertFalse("Copied SKIN must be clean", host.appearanceDraft.state.value.isSlotDirty(WearableType.SKIN, copiedSkinId))
            assertTrue("SHAPE must remain dirty after SKIN copy", host.appearanceDraft.state.value.isSlotDirty(WearableType.SHAPE, shapeItemId))
            val sceneAfterCopy = host.session.scene.avatarAppearance(avatarId)!!
            assertEquals("Local 3D preview must still keep dirty SHAPE height after copy", 220, sceneAfterCopy.visualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Persisted baseline must still keep original SHAPE height after copy", 100, sceneAfterCopy.persistedVisualParams[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Persisted baseline must reflect copied SKIN", 211, sceneAfterCopy.persistedVisualParams[skinSpec.paramIndex].toInt() and 0xFF)
        } finally {
            selfIdField.set(host.session, previousSelfId)
            setSessionStateFlow(host.session, "_state", previousState)
            setSessionStateFlow(host.session, "_wornWearables", previousWorn)
            setSessionStateFlow(host.session, "_appearanceSyncState", previousSync)
            host.appearanceDraft.reset(selfId = previousSelfId, appearance = null)
            ShadowLooper.idleMainLooper()
        }
    }
}
