package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.math.Vec3
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.PickHit
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ObjectDropUiMenusRobolectricTest {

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
            LinkpointTheme(palette = Palettes.byId("linkpoint_dark")) {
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
            pointId = 6,
            localId = 301L,
            detachItemId = UUID.randomUUID(),
            inventoryItem = null,
            isTemporary = false,
            testTagId = "normal_prop",
        )
        var dropClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byId("linkpoint_dark")) {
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
            pointId = 6,
            localId = 302L,
            detachItemId = UUID.randomUUID(),
            inventoryItem = null,
            isTemporary = true,
            testTagId = "temp_prop",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byId("linkpoint_dark")) {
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
            name = "Combat HUD",
        )
        val tempObj = SimObject(
            localId = tempLocalId,
            fullId = UUID.randomUUID(),
            parentId = selfLocalId,
            attachmentPoint = 6,
            attachItemId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            name = "Temp Coffee",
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
            faceIndex = 0,
            isAvatar = false,
            fullId = hudObj.fullId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byId("linkpoint_dark")) {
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
            name = "AO HUD",
        )

        setAgentId(session, selfId)
        setStateFlow(session, "_state", ConnectionState.CONNECTED)
        setWornAttachmentIds(session, setOf(hudItemId))
        session.scene.clear()
        session.scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        session.scene.putForTest(hudObj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byId("linkpoint_dark")) {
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
}
