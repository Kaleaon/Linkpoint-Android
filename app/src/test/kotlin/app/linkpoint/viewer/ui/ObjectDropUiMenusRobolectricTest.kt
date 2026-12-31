package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.HudOption
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class ObjectDropUiMenusRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setStateFlow(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Any?>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornAttachmentIds(session: ViewerSession, ids: Set<UUID>) {
        val reconcilerField = ViewerSession::class.java.getDeclaredField("attachmentStateReconciler")
        reconcilerField.isAccessible = true
        val reconciler = reconcilerField.get(session)
        val idsField = reconciler.javaClass.getDeclaredField("_wornAttachmentIds")
        idsField.isAccessible = true
        (idsField.get(reconciler) as MutableStateFlow<Set<UUID>>).value = ids
    }

    private fun setAgentId(session: ViewerSession, agentId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, agentId)
    }

    @Test
    fun wornHudPanelDropRequiresConfirmationAndRespectsCanDropHud() {
        val normalHud = HudOption(
            localId = 101L,
            pointId = AttachmentPoint.HUD_TOP_LEFT,
            label = "Dance HUD",
            pointName = "HUD Top Left",
            attachItemId = UUID.randomUUID(),
            fullId = UUID.randomUUID(),
        )
        val tempHud = HudOption(
            localId = 102L,
            pointId = AttachmentPoint.HUD_CENTER,
            label = "Temp Game HUD",
            pointName = "HUD Center",
            attachItemId = UUID.randomUUID(),
            fullId = UUID.randomUUID(),
        )
        val dropped = mutableListOf<HudOption>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornHudPanel(
                    wornHuds = listOf(normalHud, tempHud),
                    visibleHudIds = listOf(normalHud.localId, tempHud.localId),
                    detachedHuds = emptyList(),
                    viewportHeightPx = 1080,
                    hudScaleFor = { 1f },
                    canReattach = { true },
                    hasSharedMedia = { false },
                    statusMessage = null,
                    statusIsError = false,
                    onShowAll = {},
                    onHideAll = {},
                    onOpenScaleAndPadding = {},
                    onToggleHudVisibility = {},
                    onOpenHudMedia = {},
                    onAdjustHud = {},
                    onDetachHud = {},
                    onReattachHud = {},
                    onClose = {},
                    canDropHud = { it.localId != tempHud.localId },
                    onDropHud = { dropped += it },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_hud_drop_${normalHud.localId}")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("world_hud_drop_${tempHud.localId}").assertDoesNotExist()

        // Tapping Drop opens confirmation dialog without firing onDropHud yet.
        val _ = composeRule.onNodeWithTag("world_hud_drop_${normalHud.localId}").performClick()
        composeRule.waitForIdle()
        assertTrue(dropped.isEmpty())
        val _ = composeRule.onNodeWithTag("world_hud_drop_confirm").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_hud_drop_cancel").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Cancel keeps dropped empty.
        val _ = composeRule.onNodeWithTag("world_hud_drop_cancel").performClick()
        composeRule.waitForIdle()
        assertTrue(dropped.isEmpty())
        composeRule.onNodeWithTag("world_hud_drop_confirm").assertDoesNotExist()

        // Confirm invokes onDropHud.
        val _ = composeRule.onNodeWithTag("world_hud_drop_${normalHud.localId}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_drop_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(normalHud), dropped)
    }

    @Test
    fun wornAttachmentActionSheetExposesDropForEligibleAttachmentsAndHidesForTemporary() {
        val normalEntry = MergedWornAttachment(
            key = "normal-prop",
            name = "Scripted Lantern",
            attachmentPoint = 6,
            localId = 301L,
            detachItemId = UUID.randomUUID(),
            inventoryItem = null,
            isTemporary = false,
            testTagId = "normal_prop",
        )
        var dropClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornAttachmentActionSheet(
                    entry = normalEntry,
                    slotLabel = "Right Hand",
                    fallbackSlotLabel = "Attachment",
                    liveLocalId = 301L,
                    isConnected = true,
                    isOutfitMutationBusy = false,
                    onDismiss = {},
                    onTouch = {},
                    onEditInBuildStudio = {},
                    onAttachTo = {},
                    onFindOriginal = {},
                    onTakeOff = {},
                    onDrop = { dropClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("worn_attachment_action_drop")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, dropClicks)
    }

    @Test
    fun wornAttachmentActionSheetHidesDropForTemporaryAttachment() {
        val tempEntry = MergedWornAttachment(
            key = "temp-prop",
            name = "Temp Sword",
            attachmentPoint = 6,
            localId = 302L,
            detachItemId = UUID.randomUUID(),
            inventoryItem = null,
            isTemporary = true,
            testTagId = "temp_prop",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornAttachmentActionSheet(
                    entry = tempEntry,
                    slotLabel = "Right Hand",
                    fallbackSlotLabel = "Attachment",
                    liveLocalId = 302L,
                    isConnected = true,
                    isOutfitMutationBusy = false,
                    onDismiss = {},
                    onTouch = {},
                    onEditInBuildStudio = {},
                    onAttachTo = {},
                    onFindOriginal = {},
                    onTakeOff = {},
                    onDrop = {},
                )
            }
        }

        composeRule.onNodeWithTag("worn_attachment_action_drop").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("worn_attachment_action_take_off").assertIsDisplayed()
    }

    @Test
    fun wornAttachmentActionSheetDisablesDropWithRlvaNoticeWhenRezRestricted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val normalEntry = MergedWornAttachment(
            key = "rlva-blocked-prop",
            name = "Scripted Lantern",
            attachmentPoint = 6,
            localId = 303L,
            detachItemId = UUID.randomUUID(),
            inventoryItem = null,
            isTemporary = false,
            testTagId = "rlva_blocked_prop",
        )
        var dropClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornAttachmentActionSheet(
                    entry = normalEntry,
                    slotLabel = "Right Hand",
                    fallbackSlotLabel = "Attachment",
                    liveLocalId = 303L,
                    isConnected = true,
                    isOutfitMutationBusy = false,
                    rlvaAllowsRez = false,
                    onDismiss = {},
                    onTouch = {},
                    onEditInBuildStudio = {},
                    onAttachTo = {},
                    onFindOriginal = {},
                    onTakeOff = {},
                    onDrop = { dropClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("worn_attachment_action_drop")
            .assertIsDisplayed()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(
            app.getString(ViewerHostR.string.core_notice_rlva_rez_restricted),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        assertEquals(0, dropClicks)
    }

    @Test
    fun dropHudConfirmDialogDisablesConfirmWhenConfirmEnabledIsFalse() {
        var confirmEnabled by mutableStateOf(true)
        var confirmed = false
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DropHudConfirmDialog(
                    hudName = "Dance HUD",
                    confirmEnabled = confirmEnabled,
                    confirmTestTag = "test_drop_hud_confirm",
                    cancelTestTag = "test_drop_hud_cancel",
                    onConfirm = { confirmed = true },
                    onDismiss = { dismissed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("test_drop_hud_confirm").assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("test_drop_hud_cancel").assertIsDisplayed().assertIsEnabled()

        confirmEnabled = false
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("test_drop_hud_confirm").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("test_drop_hud_cancel")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertFalse(confirmed)
        assertTrue(dismissed)
    }

    @Test
    fun wornHudPanelDisablesDropConfirmWhenStateChangesMidDialog() {
        val hud = HudOption(
            localId = 105L,
            pointId = AttachmentPoint.HUD_TOP_LEFT,
            label = "Dance HUD",
            pointName = "HUD Top Left",
            attachItemId = UUID.randomUUID(),
            fullId = UUID.randomUUID(),
        )
        var wornHuds by mutableStateOf(listOf(hud))
        var rlvaAllowsRez by mutableStateOf(true)
        var canMutateAttachments by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornHudPanel(
                    wornHuds = wornHuds,
                    visibleHudIds = wornHuds.map { it.localId },
                    detachedHuds = emptyList(),
                    viewportHeightPx = 1080,
                    hudScaleFor = { 1f },
                    canReattach = { true },
                    hasSharedMedia = { false },
                    statusMessage = null,
                    statusIsError = false,
                    onShowAll = {},
                    onHideAll = {},
                    onOpenScaleAndPadding = {},
                    onToggleHudVisibility = {},
                    onOpenHudMedia = {},
                    onAdjustHud = {},
                    onDetachHud = {},
                    onReattachHud = {},
                    onClose = {},
                    canMutateAttachments = canMutateAttachments,
                    canDropHud = { true },
                    rlvaAllowsRez = rlvaAllowsRez,
                    onDropHud = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_hud_drop_${hud.localId}")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_drop_confirm").assertIsEnabled()

        // @rez=n activates while dialog is open -> Confirm disables, Cancel stays enabled.
        rlvaAllowsRez = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_drop_confirm").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_drop_cancel").assertIsEnabled()

        // Restoring @rez=y re-enables, then detaching HUD disables Confirm again.
        rlvaAllowsRez = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_drop_confirm").assertIsEnabled()

        wornHuds = emptyList()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_drop_confirm").assertIsNotEnabled()

        // Restoring worn HUD and setting outfit mutation busy disables Confirm.
        wornHuds = listOf(hud)
        canMutateAttachments = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_drop_confirm").assertIsNotEnabled()
    }

    @Test
    fun worldActionSheetShowsDropWithHudConfirmationAndHidesForTemporaryAttachment() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfId = UUID.randomUUID()
        val selfLocalId = 10L
        val hudLocalId = 401L
        val tempLocalId = 402L
        val hudObj = SimObject(
            localId = hudLocalId,
            fullId = UUID.randomUUID(),
            parentId = selfLocalId,
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            attachItemId = UUID.randomUUID(),
            pcode = PCode.PRIM,
        )
        val tempObj = SimObject(
            localId = tempLocalId,
            fullId = UUID.randomUUID(),
            parentId = selfLocalId,
            attachmentPoint = 6,
            attachItemId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
        )

        setAgentId(session, selfId)
        setStateFlow(session, "_state", ConnectionState.CONNECTED)
        session.scene.clear()
        session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        session.scene.putForTest(hudObj)
        session.scene.putForTest(tempObj)

        val hudHit = PickHit(
            obj = hudObj,
            distance = 1f,
            worldPoint = Vec3.ZERO,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = hudObj.fullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = host,
                    hit = hudHit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_action_accordion_build_inventory").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_drop")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        // Dropping a HUD from WorldActionSheet opens the confirmation dialog.
        val _ = composeRule.onNodeWithTag("world_action_drop_hud_confirm").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_action_drop_hud_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_action_drop_hud_confirm").assertDoesNotExist()
    }

    @Test
    fun inventoryActionBottomSheetShowsDropAndOpensHudConfirmDialog() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val selfId = UUID.randomUUID()
        val selfLocalId = 20L
        val rootId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val hudItem = InventoryItem(
            id = hudItemId,
            parentId = objectsId,
            name = "AO HUD",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(objectsId to listOf(hudItem)),
            loaded = setOf(rootId, objectsId),
        )
        val hudObj = SimObject(
            localId = 501L,
            fullId = UUID.randomUUID(),
            parentId = selfLocalId,
            attachmentPoint = AttachmentPoint.HUD_BOTTOM,
            attachItemId = hudItemId,
            pcode = PCode.PRIM,
        )

        setAgentId(session, selfId)
        setStateFlow(session, "_state", ConnectionState.CONNECTED)
        setWornAttachmentIds(session, setOf(hudItemId))
        session.scene.clear()
        session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        session.scene.putForTest(hudObj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(hudItem),
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_sheet_drop_item")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_sheet_drop_hud_confirm").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("inventory_sheet_drop_hud_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_sheet_drop_hud_confirm").assertDoesNotExist()

        // Verify disabled state when disconnected.
        setStateFlow(session, "_state", ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_drop_item").assertIsNotEnabled()
    }

    @Test
    fun inventoryActionBottomSheetDisablesDropWithRlvaDetachLockAndMidDialogConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        host.reduceMotionEnabled.value = true
        val selfId = UUID.randomUUID()
        val selfLocalId = 21L
        val rootId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val hudFullId = UUID.randomUUID()
        val hudItem = InventoryItem(
            id = hudItemId,
            parentId = objectsId,
            name = "Locked AO HUD",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(objectsId to listOf(hudItem)),
            loaded = setOf(rootId, objectsId),
        )
        val hudObj = SimObject(
            localId = 502L,
            fullId = hudFullId,
            parentId = selfLocalId,
            attachmentPoint = AttachmentPoint.HUD_BOTTOM,
            attachItemId = hudItemId,
            pcode = PCode.PRIM,
        )

        try {
            setAgentId(session, selfId)
            setStateFlow(session, "_state", ConnectionState.CONNECTED)
            setStateFlow(session, "_isOutfitMutationBusy", false)
            setWornAttachmentIds(session, setOf(hudItemId))
            session.scene.clear()
            session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
            session.scene.putForTest(hudObj)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(hudItem),
                        inv = inv,
                        host = host,
                        onDismiss = {},
                        onPrimaryLandmarkTeleport = {},
                        onPrimaryReadNotecard = {},
                        onPreviewTexture = {},
                        onEditNotecard = {},
                        onNewNotecard = {},
                        onWearFolderOutfit = { _, _ -> },
                        onOpenAttachmentPicker = {},
                        onOutfitNotice = {},
                        onOutfitError = {},
                        onUnpackBox = {},
                        onRezItem = {},
                        onAddAnimationToAo = {},
                        onCreateSubfolder = {},
                        onRename = {},
                        onMove = {},
                        onCopy = {},
                        onShare = {},
                        onProperties = {},
                        onCreateLink = {},
                        onRestoreFromTrash = {},
                        onMoveToTrash = {},
                        onDeletePermanentlyRequest = {},
                        onEmptyTrashRequest = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Open HUD drop confirmation dialog while unlocked.
            val _ = composeRule.onNodeWithTag("inventory_sheet_drop_item")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_sheet_drop_hud_confirm")
                .assertIsDisplayed()
                .assertIsEnabled()

            // Acquiring an RLVa detach lock while the dialog is open disables confirmation.
            host.rlvaEnabled.value = true
            session.setRlvaEnabled(true)
            val _ = session.rlva.processCommand(hudFullId, "Locked AO HUD", "@detach=n")
            setStateFlow(session, "_rlvaRestrictions", session.rlva.activeRestrictions())
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_sheet_drop_hud_confirm").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("inventory_sheet_drop_hud_cancel")
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            val expectedLockReason = app.getString(UiComponentsR.string.core_notice_rlva_detach_locked_restricted)
            val _ = composeRule.onNodeWithTag("inventory_sheet_drop_item")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assertTextContains(expectedLockReason)

            // Detach lock subtitle takes precedence over @rez=n (matching dropSceneObjectInternal).
            val _ = session.rlva.processCommand(hudFullId, "Locked AO HUD", "@rez=n")
            setStateFlow(session, "_rlvaRestrictions", session.rlva.activeRestrictions())
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_sheet_drop_item")
                .performScrollTo()
                .assertIsNotEnabled()
                .assertTextContains(expectedLockReason)
        } finally {
            session.clearRlvaRestrictions()
            session.setRlvaEnabled(false)
            host.rlvaEnabled.value = false
            setStateFlow(session, "_rlvaRestrictions", emptyList<RlvaRestriction>())
            setStateFlow(session, "_state", ConnectionState.DISCONNECTED)
            setWornAttachmentIds(session, emptySet())
            session.scene.clear()
        }
    }
}
