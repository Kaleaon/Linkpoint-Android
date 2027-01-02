package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugMessageKind
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.LslChannelMacro
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpPackGeometry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScriptDebugConsoleSheetRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleState(doorId: UUID, kioskId: UUID): ScriptDebugState {
        val e1 = ScriptDebugEntry(
            id = 1L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = UUID.randomUUID(),
            position = Vec3(128.2f, 144.4f, 24.1f),
            message = "Script run-time error: Stack-Heap Collision",
            timestampMs = 1_700_000_000_000L,
        )
        val e2 = ScriptDebugEntry(
            id = 2L,
            objectId = kioskId,
            objectName = "Vendor Kiosk",
            ownerId = UUID.randomUUID(),
            position = Vec3(64.0f, 92.0f, 22.0f),
            message = "Missing texture asset",
            timestampMs = 1_700_000_005_000L,
        )
        val g1 = ScriptDebugObjectGroup(
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = e1.ownerId,
            position = e1.position,
            entries = listOf(e1),
            unreadCount = 1,
            lastTimestampMs = e1.timestampMs,
        )
        val g2 = ScriptDebugObjectGroup(
            objectId = kioskId,
            objectName = "Vendor Kiosk",
            ownerId = e2.ownerId,
            position = e2.position,
            entries = listOf(e2),
            unreadCount = 1,
            lastTimestampMs = e2.timestampMs,
        )
        return ScriptDebugState(
            entries = listOf(e1, e2),
            groups = listOf(g2, g1),
            unreadCount = 2,
        )
    }

    @Test
    fun tabsFilterEntriesInspectRespectsScenePresenceAndActionsDispatch() {
        val doorId = UUID.randomUUID()
        val kioskId = UUID.randomUUID()
        val state = sampleState(doorId, kioskId)

        var selectedTab by mutableStateOf<UUID?>(null)
        var inspectedId: UUID? = null
        var mutedPair: Pair<UUID, String>? = null
        var clearedObjectId: UUID? = null
        var clearedAll = false
        var copiedPayload: String? = null
        var mirrorEnabled by mutableStateOf(false)
        var clearOnCloseEnabled by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDebugConsoleSheet(
                    state = state,
                    selectedObjectId = selectedTab,
                    onSelectObjectTab = { selectedTab = it },
                    canInspectObject = { it == doorId },
                    onInspectObject = { inspectedId = it },
                    onMuteObject = { id, name -> mutedPair = id to name },
                    onClearObject = { clearedObjectId = it },
                    onClearAll = { clearedAll = true },
                    mirrorToLocalChat = mirrorEnabled,
                    onToggleMirrorToLocalChat = { mirrorEnabled = it },
                    clearOnClose = clearOnCloseEnabled,
                    onToggleClearOnClose = { clearOnCloseEnabled = it },
                    onClose = {},
                    onCopyText = { copiedPayload = it },
                )
            }
        }

        // All tab shows both entries
        composeRule.onNodeWithTag("script_debug_tab_all").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("script_debug_entry_1").assertIsDisplayed()
        composeRule.onNodeWithTag("script_debug_entry_2").assertIsDisplayed()

        // Switch to Door Controller tab (in scene -> Inspect enabled)
        composeRule.onNodeWithTag("script_debug_tab_$doorId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("(128, 144, 24)").assertIsDisplayed()
        composeRule.onNodeWithTag("script_debug_action_inspect")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(doorId, inspectedId)

        composeRule.onNodeWithTag("script_debug_action_mute")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(doorId to "Door Controller", mutedPair)

        composeRule.onNodeWithTag("script_debug_action_copy")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(copiedPayload.orEmpty().contains("Stack-Heap Collision"))

        composeRule.onNodeWithTag("script_debug_action_clear_tab")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(doorId, clearedObjectId)

        // Switch to Vendor Kiosk tab (not in scene -> Inspect disabled, Mute & Copy still active)
        composeRule.onNodeWithTag("script_debug_tab_$kioskId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_action_inspect").assertIsNotEnabled()
        composeRule.onNodeWithTag("script_debug_action_mute").assertIsEnabled()
        composeRule.onNodeWithTag("script_debug_action_copy").assertIsEnabled()
        composeRule.onNodeWithTag("script_debug_out_of_scene_hint").assertIsDisplayed()

        // Footer toggles and Clear All
        composeRule.onNodeWithTag("script_debug_log_list")
            .performScrollToKey("script_debug_footer_prefs")
        composeRule.onNodeWithTag("script_debug_mirror_local_chat_toggle")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(mirrorEnabled)

        composeRule.onNodeWithTag("script_debug_clear_on_close_toggle")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(clearOnCloseEnabled)

        composeRule.onNodeWithTag("script_debug_clear_all_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(clearedAll)
    }

    @Test
    fun projectedScriptErrorOverlayDispatchesSelectedObjectIdOnTap() {
        val doorId = UUID.randomUUID()
        val badgesFlow = MutableStateFlow(
            listOf(
                ProjectedScriptErrorBadge(
                    objectId = doorId,
                    objectName = "Door Controller",
                    errorCount = 2,
                    screenX = 180f,
                    screenY = 220f,
                    distanceMeters = 8f,
                ),
            ),
        )
        var tappedId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ProjectedScriptErrorOverlay(
                    badgesFlow = badgesFlow,
                    visible = true,
                    onSelectObject = { tappedId = it },
                )
            }
        }

        composeRule.onNodeWithTag("world_script_error_badge_$doorId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(doorId, tappedId)
    }

    @Test
    fun terminalPackProvidesPackGeometryAndEnforcesMinMetadataFloorInConsoleSheet() {
        val doorId = UUID.randomUUID()
        val kioskId = UUID.randomUUID()
        val state = sampleState(doorId, kioskId)

        var activeLayout by mutableStateOf(LayoutPacks.TERMINAL)
        var capturedGeometry: LpPackGeometry? = null
        var capturedLabelSmallSize: TextUnit = TextUnit.Unspecified
        var capturedCaptionSize: TextUnit = TextUnit.Unspecified
        var capturedCaptionLineHeight: TextUnit = TextUnit.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activeLayout,
            ) {
                capturedGeometry = LocalLinkpointPackGeometry.current
                capturedLabelSmallSize = MaterialTheme.typography.labelSmall.fontSize
                capturedCaptionSize = metadataFontSize(11.sp)
                capturedCaptionLineHeight = metadataLineHeight(11.sp, 15.sp)
                ScriptDebugConsoleSheet(
                    state = state,
                    selectedObjectId = null,
                    onSelectObjectTab = {},
                    canInspectObject = { true },
                    onInspectObject = {},
                    onMuteObject = { _, _ -> },
                    onClearObject = {},
                    onClearAll = {},
                    mirrorToLocalChat = false,
                    onToggleMirrorToLocalChat = {},
                    clearOnClose = false,
                    onToggleClearOnClose = {},
                    onClose = {},
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(LpLayoutModel.geometryFor("terminal"), capturedGeometry)
        assertEquals(12, capturedGeometry?.minMetadataDp)
        assertEquals(12.sp, capturedLabelSmallSize)
        assertEquals(12.sp, capturedCaptionSize)
        assertEquals(15f * (12f / 11f), capturedCaptionLineHeight.value, 0.0001f)
        composeRule.onNodeWithTag("script_debug_tab_all").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("script_debug_tab_$doorId").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("script_debug_entry_1").assertIsDisplayed()

        // Switching to Polished restores minMetadataDp = 0 and 11.sp defaults.
        composeRule.runOnUiThread { activeLayout = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        assertEquals(LpLayoutModel.geometryFor("polished"), capturedGeometry)
        assertEquals(0, capturedGeometry?.minMetadataDp)
        assertEquals(11.sp, capturedLabelSmallSize)
        assertEquals(11.sp, capturedCaptionSize)
        assertEquals(15.sp, capturedCaptionLineHeight)
    }

    @Test
    fun kindFiltersCommandComposerChannelHistoryAndMacrosWorkEndToEnd() {
        val doorId = UUID.randomUUID()
        val errEntry = ScriptDebugEntry(
            id = 10L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = UUID.randomUUID(),
            position = Vec3(128f, 144f, 24f),
            message = "Stack-Heap Collision",
            timestampMs = 1_700_000_000_000L,
            kind = ScriptDebugMessageKind.DEBUG_ERROR,
            chatType = ChatType.DEBUG_MSG,
        )
        val ownerEntry = ScriptDebugEntry(
            id = 11L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = errEntry.ownerId,
            position = errEntry.position,
            message = "Calibration complete",
            timestampMs = 1_700_000_001_000L,
            kind = ScriptDebugMessageKind.OWNER_SAY,
            chatType = ChatType.OWNER,
        )
        val objectEntry = ScriptDebugEntry(
            id = 12L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = errEntry.ownerId,
            position = errEntry.position,
            message = "Door opened",
            timestampMs = 1_700_000_002_000L,
            kind = ScriptDebugMessageKind.OBJECT_CHAT,
            chatType = ChatType.NORMAL,
        )
        val sentEntry = ScriptDebugEntry(
            id = 13L,
            objectId = UUID(0L, 0L),
            objectName = "You",
            ownerId = null,
            position = Vec3(0f, 0f, 0f),
            message = "status",
            timestampMs = 1_700_000_003_000L,
            kind = ScriptDebugMessageKind.OUTBOUND_COMMAND,
            channel = -420,
            chatType = ChatType.NORMAL,
        )
        val group = ScriptDebugObjectGroup(
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = errEntry.ownerId,
            position = errEntry.position,
            entries = listOf(errEntry, ownerEntry, objectEntry),
            unreadCount = 3,
            lastTimestampMs = objectEntry.timestampMs,
        )
        val state = ScriptDebugState(
            entries = listOf(errEntry, ownerEntry, objectEntry, sentEntry),
            groups = listOf(group),
            unreadCount = 3,
            commandHistoryByChannel = mapOf(-420 to listOf("status", "reset")),
        )

        var mirrorObjectChat by mutableStateOf(true)
        var macros by mutableStateOf(
            listOf(
                LslChannelMacro(
                    id = "m_reset",
                    label = "Reset Door",
                    channel = 42,
                    payload = "reset",
                    chatType = ChatType.NORMAL,
                ),
            ),
        )
        val sentCommands = mutableListOf<Triple<Int, String, Int>>()
        var removedMacroId: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDebugConsoleSheet(
                    state = state,
                    selectedObjectId = null,
                    onSelectObjectTab = {},
                    canInspectObject = { true },
                    onInspectObject = {},
                    onMuteObject = { _, _ -> },
                    onClearObject = {},
                    onClearAll = {},
                    mirrorToLocalChat = false,
                    onToggleMirrorToLocalChat = {},
                    clearOnClose = false,
                    onToggleClearOnClose = {},
                    onClose = {},
                    mirrorObjectChatToLocalChat = mirrorObjectChat,
                    onToggleMirrorObjectChatToLocalChat = { mirrorObjectChat = it },
                    macros = macros,
                    onAddMacro = { label, ch, payload, type ->
                        macros = macros + LslChannelMacro(
                            id = "m_${macros.size + 1}",
                            label = label,
                            channel = ch,
                            payload = payload,
                            chatType = type,
                        )
                    },
                    onRemoveMacro = { id ->
                        removedMacroId = id
                        macros = macros.filterNot { it.id == id }
                    },
                    onSendCommand = { ch, payload, type ->
                        sentCommands += Triple(ch, payload, type)
                        true
                    },
                )
            }
        }

        // Kind filters narrow the visible log entries
        composeRule.onNodeWithTag("script_debug_filter_errors").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_entry_10").assertIsDisplayed()
        composeRule.onNodeWithTag("script_debug_entry_11").assertDoesNotExist()

        composeRule.onNodeWithTag("script_debug_filter_owner_say").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_entry_11").assertIsDisplayed()
        composeRule.onNodeWithTag("script_debug_entry_10").assertDoesNotExist()

        composeRule.onNodeWithTag("script_debug_filter_objects").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_entry_12").assertIsDisplayed()

        composeRule.onNodeWithTag("script_debug_filter_sent").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_entry_13").assertIsDisplayed()

        composeRule.onNodeWithTag("script_debug_filter_all").performClick()
        composeRule.waitForIdle()

        // Toggle mirror object chat to local chat
        composeRule.onNodeWithTag("script_debug_log_list")
            .performScrollToKey("script_debug_footer_prefs")
        composeRule.onNodeWithTag("script_debug_mirror_object_chat_toggle").performClick()
        assertEquals(false, mirrorObjectChat)

        // Open channel pill dialog and set negative channel -420
        composeRule.onNodeWithTag("script_debug_channel_pill").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_channel_input").performTextClearance()
        composeRule.onNodeWithTag("script_debug_channel_input").performTextInput("-420")
        composeRule.onNodeWithTag("script_debug_channel_apply").performClick()
        composeRule.waitForIdle()

        // Recall per-channel command history with Up/Down buttons
        composeRule.onNodeWithTag("script_debug_history_prev").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_command_input").assertTextContains("reset")
        composeRule.onNodeWithTag("script_debug_history_prev").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_command_input").assertTextContains("status")
        composeRule.onNodeWithTag("script_debug_history_next").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_command_input").assertTextContains("reset")

        // Cycle chat type Say -> Shout and send
        composeRule.onNodeWithTag("script_debug_chat_type_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_send_button").performClick()
        composeRule.waitForIdle()
        assertEquals(Triple(-420, "reset", ChatType.SHOUT), sentCommands.last())

        // Tap saved macro to send immediately
        composeRule.onNodeWithTag("script_debug_macro_m_reset").performClick()
        composeRule.waitForIdle()
        assertEquals(Triple(42, "reset", ChatType.NORMAL), sentCommands.last())

        // Create a new macro via + Save dialog
        composeRule.onNodeWithTag("script_debug_macro_save_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_macro_label_input").performTextClearance()
        composeRule.onNodeWithTag("script_debug_macro_label_input").performTextInput("HUD Ping")
        composeRule.onNodeWithTag("script_debug_macro_payload_input").performTextClearance()
        composeRule.onNodeWithTag("script_debug_macro_payload_input").performTextInput("ping")
        composeRule.onNodeWithTag("script_debug_macro_confirm_save").performClick()
        composeRule.waitForIdle()
        assertEquals(2, macros.size)
        assertEquals("HUD Ping", macros.last().label)
        assertEquals(-420, macros.last().channel)

        // Long-press existing macro to delete it
        composeRule.onNodeWithTag("script_debug_macro_m_reset").performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals("m_reset", removedMacroId)
        assertEquals(1, macros.size)
    }

    @Test
    fun channelAndSaveMacroDialogsStayReachableUnderCompactViewportAndLargeFontScale() {
        RuntimeEnvironment.setQualifiers("w360dp-h533dp-port")
        val doorId = UUID.randomUUID()
        val state = ScriptDebugState(
            entries = listOf(
                ScriptDebugEntry(
                    id = 10L,
                    objectId = doorId,
                    objectName = "HUD Controller",
                    ownerId = UUID.randomUUID(),
                    position = Vec3(10f, 10f, 20f),
                    message = "Ready",
                    timestampMs = 1_700_000_000_000L,
                    kind = ScriptDebugMessageKind.DEBUG_ERROR,
                ),
            ),
            groups = emptyList(),
            unreadCount = 1,
        )
        var macros by mutableStateOf<List<LslChannelMacro>>(emptyList())
        val sentCommands = mutableListOf<Triple<Int, String, Int>>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ScriptDebugConsoleSheet(
                        state = state,
                        selectedObjectId = null,
                        onSelectObjectTab = {},
                        canInspectObject = { false },
                        onInspectObject = {},
                        onMuteObject = { _, _ -> },
                        onClearObject = {},
                        onClearAll = {},
                        onCopyText = {},
                        mirrorToLocalChat = true,
                        onToggleMirrorToLocalChat = {},
                        clearOnClose = false,
                        onToggleClearOnClose = {},
                        onClose = {},
                        macros = macros,
                        onSendCommand = { ch, msg, type ->
                            sentCommands += Triple(ch, msg, type)
                            true
                        },
                        onAddMacro = { label, ch, payload, type ->
                            macros = macros + LslChannelMacro(
                                id = "m_${macros.size + 1}",
                                label = label,
                                channel = ch,
                                payload = payload,
                                chatType = type,
                            )
                        },
                        onRemoveMacro = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Open channel dialog at 200% font scale on a compact 360x533dp viewport
        val _ = composeRule.onNodeWithTag("script_debug_channel_pill").performClick()
        composeRule.waitForIdle()

        val channelDialog = composeRule.onNodeWithTag("script_debug_channel_dialog")
        val _ = channelDialog.assertIsDisplayed()
        val channelInput = composeRule.onNodeWithTag("script_debug_channel_input")
        val _ = channelInput.performScrollTo()
        val _ = channelInput.assertIsDisplayed()
        val _ = channelInput.assertHeightIsAtLeast(48.dp)
        val channelCancel = composeRule.onNodeWithTag("script_debug_channel_cancel")
        val channelApply = composeRule.onNodeWithTag("script_debug_channel_apply")
        val _ = channelCancel.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = channelApply.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val channelDialogBounds = channelDialog.getUnclippedBoundsInRoot()
        val channelApplyBounds = channelApply.getUnclippedBoundsInRoot()
        assertTrue(
            "Channel dialog Apply button must remain inside dialog bounds " +
                "(dialog=$channelDialogBounds, apply=$channelApplyBounds)",
            channelApplyBounds.bottom <= channelDialogBounds.bottom + 1.dp,
        )

        channelInput.performTextClearance()
        channelInput.performTextInput("-99")
        val _ = channelApply.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_channel_dialog").assertDoesNotExist()

        // Open save macro dialog at 200% font scale on the same compact viewport
        val _ = composeRule.onNodeWithTag("script_debug_macro_save_button").performClick()
        composeRule.waitForIdle()

        val macroDialog = composeRule.onNodeWithTag("script_debug_macro_dialog")
        val _ = macroDialog.assertIsDisplayed()
        val labelInput = composeRule.onNodeWithTag("script_debug_macro_label_input")
        val _ = labelInput.performScrollTo()
        val _ = labelInput.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        labelInput.performTextClearance()
        labelInput.performTextInput("Compact Ping")

        val payloadInput = composeRule.onNodeWithTag("script_debug_macro_payload_input")
        val _ = payloadInput.performScrollTo()
        val _ = payloadInput.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        payloadInput.performTextClearance()
        payloadInput.performTextInput("ping_compact")

        val macroCancel = composeRule.onNodeWithTag("script_debug_macro_cancel_save")
        val macroConfirm = composeRule.onNodeWithTag("script_debug_macro_confirm_save")
        val _ = macroCancel.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = macroConfirm.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsEnabled()

        val macroDialogBounds = macroDialog.getUnclippedBoundsInRoot()
        val macroConfirmBounds = macroConfirm.getUnclippedBoundsInRoot()
        assertTrue(
            "Macro dialog Save button must remain inside dialog bounds " +
                "(dialog=$macroDialogBounds, confirm=$macroConfirmBounds)",
            macroConfirmBounds.bottom <= macroDialogBounds.bottom + 1.dp,
        )

        val _ = macroConfirm.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("script_debug_macro_dialog").assertDoesNotExist()

        assertEquals(1, macros.size)
        assertEquals("Compact Ping", macros.single().label)
        assertEquals("ping_compact", macros.single().payload)
        assertEquals(-99, macros.single().channel)
    }

    @Test
    fun logRowsRenderRuntimeErrorTagMergeMetadataSemanticsAndExposeDistinctCopyLabels() {
        val doorId = UUID.randomUUID()
        val kioskId = UUID.randomUUID()
        val runtimeErrorEntry = ScriptDebugEntry(
            id = 101L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = UUID.randomUUID(),
            position = Vec3(128.2f, 144.4f, 24.1f),
            message = "Script run-time error: Stack-Heap Collision",
            timestampMs = 1_700_000_000_000L,
            kind = ScriptDebugMessageKind.DEBUG_ERROR,
            chatType = ChatType.DEBUG_MSG,
        )
        val nonRuntimeErrorEntry = ScriptDebugEntry(
            id = 102L,
            objectId = kioskId,
            objectName = "Vendor Kiosk",
            ownerId = UUID.randomUUID(),
            position = Vec3(64.0f, 92.0f, 22.0f),
            message = "Missing texture asset",
            timestampMs = 1_700_000_005_000L,
            kind = ScriptDebugMessageKind.DEBUG_ERROR,
            chatType = ChatType.DEBUG_MSG,
        )
        val ownerSayEntry = ScriptDebugEntry(
            id = 103L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = runtimeErrorEntry.ownerId,
            position = runtimeErrorEntry.position,
            message = "Calibration complete",
            timestampMs = 1_700_000_010_000L,
            kind = ScriptDebugMessageKind.OWNER_SAY,
            chatType = ChatType.OWNER,
        )
        val objectChatEntry = ScriptDebugEntry(
            id = 104L,
            objectId = kioskId,
            objectName = "Vendor Kiosk",
            ownerId = nonRuntimeErrorEntry.ownerId,
            position = nonRuntimeErrorEntry.position,
            message = "Welcome traveler",
            timestampMs = 1_700_000_015_000L,
            kind = ScriptDebugMessageKind.OBJECT_CHAT,
            chatType = ChatType.NORMAL,
        )
        val outboundEntry = ScriptDebugEntry(
            id = 105L,
            objectId = UUID(0L, 0L),
            objectName = "You",
            ownerId = null,
            position = Vec3(0f, 0f, 0f),
            message = "reset",
            timestampMs = 1_700_000_020_000L,
            kind = ScriptDebugMessageKind.OUTBOUND_COMMAND,
            channel = -420,
            chatType = ChatType.NORMAL,
        )
        val unnamedErrorEntry = ScriptDebugEntry(
            id = 106L,
            objectId = UUID.randomUUID(),
            objectName = "   ",
            ownerId = null,
            position = Vec3(10.0f, 20.0f, 30.0f),
            message = "Link message overflow",
            timestampMs = 1_700_000_025_000L,
            kind = ScriptDebugMessageKind.DEBUG_ERROR,
            chatType = ChatType.DEBUG_MSG,
        )

        val entries = listOf(
            runtimeErrorEntry,
            nonRuntimeErrorEntry,
            ownerSayEntry,
            objectChatEntry,
            outboundEntry,
            unnamedErrorEntry,
        )
        val state = ScriptDebugState(
            entries = entries,
            groups = emptyList(),
            unreadCount = entries.size,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ScriptDebugConsoleSheet(
                    state = state,
                    selectedObjectId = null,
                    onSelectObjectTab = {},
                    canInspectObject = { false },
                    onInspectObject = {},
                    onMuteObject = { _, _ -> },
                    onClearObject = {},
                    onClearAll = {},
                    mirrorToLocalChat = false,
                    onToggleMirrorToLocalChat = {},
                    clearOnClose = false,
                    onToggleClearOnClose = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Runtime error renders [Runtime Error] and merges all row metadata into one semantic group.
        val runtimeTs = formatScriptDebugTimestamp(runtimeErrorEntry.timestampMs)
        composeRule.onNodeWithTag("script_debug_log_list").performScrollToKey(runtimeErrorEntry.id)
        composeRule.waitForIdle()
        val runtimeContentNode = composeRule
            .onNodeWithTag("script_debug_entry_content_${runtimeErrorEntry.id}")
            .fetchSemanticsNode()
        val runtimeTexts = runtimeContentNode.config.getOrNull(SemanticsProperties.Text)
            .orEmpty()
            .map { it.text }
        assertTrue(
            "Expected merged runtime error node to have no unmerged child nodes, got ${runtimeContentNode.children.size}",
            runtimeContentNode.children.isEmpty(),
        )
        assertTrue("Expected timestamp in merged node: $runtimeTexts", runtimeTs in runtimeTexts)
        assertTrue("Expected [Runtime Error] tag in merged node: $runtimeTexts", "[Runtime Error]" in runtimeTexts)
        assertTrue("Expected object name in merged node: $runtimeTexts", "Door Controller" in runtimeTexts)
        assertTrue("Expected coordinates in merged node: $runtimeTexts", "(128, 144, 24)" in runtimeTexts)
        assertTrue(
            "Expected message in merged node: $runtimeTexts",
            runtimeErrorEntry.message in runtimeTexts,
        )

        // 2. Non-runtime DEBUG_ERROR retains [Error] (not [Runtime Error]) and merges its metadata.
        val nonRuntimeTs = formatScriptDebugTimestamp(nonRuntimeErrorEntry.timestampMs)
        composeRule.onNodeWithTag("script_debug_log_list").performScrollToKey(nonRuntimeErrorEntry.id)
        composeRule.waitForIdle()
        val nonRuntimeContentNode = composeRule
            .onNodeWithTag("script_debug_entry_content_${nonRuntimeErrorEntry.id}")
            .fetchSemanticsNode()
        val nonRuntimeTexts = nonRuntimeContentNode.config.getOrNull(SemanticsProperties.Text)
            .orEmpty()
            .map { it.text }
        assertTrue(nonRuntimeContentNode.children.isEmpty())
        assertTrue("Expected [Error] tag in merged node: $nonRuntimeTexts", "[Error]" in nonRuntimeTexts)
        assertTrue("Non-runtime error must not render [Runtime Error]: $nonRuntimeTexts", "[Runtime Error]" !in nonRuntimeTexts)
        assertTrue("Expected message in merged node: $nonRuntimeTexts", nonRuntimeErrorEntry.message in nonRuntimeTexts)

        // 3. Copy buttons stay separate siblings with 48dp targets and distinct localized labels across all kinds.
        val expectedCopyLabels = linkedMapOf(
            runtimeErrorEntry.id to "Copy [Runtime Error] from Door Controller at $runtimeTs",
            nonRuntimeErrorEntry.id to "Copy [Error] from Vendor Kiosk at $nonRuntimeTs",
            ownerSayEntry.id to "Copy [OwnerSay] from Door Controller at ${formatScriptDebugTimestamp(ownerSayEntry.timestampMs)}",
            objectChatEntry.id to "Copy [Object] from Vendor Kiosk at ${formatScriptDebugTimestamp(objectChatEntry.timestampMs)}",
            outboundEntry.id to "Copy outbound command on channel -420 at ${formatScriptDebugTimestamp(outboundEntry.timestampMs)}",
            unnamedErrorEntry.id to "Copy [Error] at ${formatScriptDebugTimestamp(unnamedErrorEntry.timestampMs)}",
        )
        assertEquals(expectedCopyLabels.size, expectedCopyLabels.values.toSet().size)

        for ((entryId, expectedCd) in expectedCopyLabels) {
            composeRule.onNodeWithTag("script_debug_log_list").performScrollToKey(entryId)
            composeRule.waitForIdle()
            val copyNode = composeRule.onNodeWithTag("script_debug_copy_entry_$entryId")
            val _ = copyNode
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assertContentDescriptionEquals(expectedCd)
            // Verify copy button is outside the merged content node.
            val rowNode = composeRule.onNodeWithTag("script_debug_entry_$entryId").fetchSemanticsNode()
            assertEquals(
                "Row $entryId should expose merged content and copy button as two distinct semantic children",
                2,
                rowNode.children.size,
            )
        }
    }
}
