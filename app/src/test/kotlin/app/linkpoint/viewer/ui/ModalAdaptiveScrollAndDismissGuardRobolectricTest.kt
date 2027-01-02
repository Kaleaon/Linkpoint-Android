package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventorySaleType
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.resolveEffectiveCompactMinBodyHeight
import app.linkpoint.viewer.ui.poser.PoseCaptureActionMode
import app.linkpoint.viewer.ui.poser.PoseCaptureDialog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@OptIn(ExperimentalTestApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModalAdaptiveScrollAndDismissGuardRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val headsId = UUID.fromString("00000000-0000-4000-8000-000000000004")
    private val protectedFolderIds = (1..5).map { idx ->
        UUID.fromString("00000000-0000-4000-8000-00000000001$idx")
    }

    private fun sampleEditableItem(): InventoryItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000099"),
        parentId = objectsId,
        name = "Test Jacket",
        assetType = 5,
        invType = 5,
        description = "Starter jacket description",
        assetId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
        creatorId = UUID.fromString("30000000-0000-4000-8000-000000000001"),
        ownerId = UUID.fromString("30000000-0000-4000-8000-000000000001"),
        baseMask = InventoryPermissions.PERM_ALL,
        ownerMask = InventoryPermissions.PERM_ALL,
        nextOwnerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        saleType = InventorySaleType.COPY,
        salePrice = 50,
    )

    private fun sampleInventoryState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf<UUID, InventoryFolder>(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            headsId to InventoryFolder(headsId, rootId, "Protected Head Folder", -1, 1),
        ).apply {
            protectedFolderIds.forEachIndexed { idx, folderId ->
                put(folderId, InventoryFolder(folderId, rootId, "Protected Archive ${idx + 1}", -1, 1))
            }
        },
        items = linkedMapOf(
            texturesId to (1..6).map { idx ->
                InventoryItem(
                    id = UUID(0x2000L, idx.toLong()),
                    parentId = texturesId,
                    name = "Portrait Texture $idx",
                    assetType = 0,
                    invType = 0,
                    description = "Sample texture $idx",
                    assetId = UUID(0x3000L, idx.toLong()),
                    creatorId = rootId,
                    ownerId = rootId,
                )
            },
        ),
        loaded = linkedSetOf(rootId, objectsId, texturesId, headsId).apply { addAll(protectedFolderIds) },
        userProtectedFolderIds = linkedSetOf(headsId).apply { addAll(protectedFolderIds) },
    )

    @Suppress("UNCHECKED_CAST")
    private fun setInventoryFlow(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun inventoryPropertiesSheet_keepsDescriptionAndSalePriceReachableAt640x360WithImeAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dismissCount = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalHostImeVisible provides true,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryPropertiesSheet(
                        item = sampleEditableItem(),
                        inv = sampleInventoryState(),
                        host = app.host,
                        saving = false,
                        onDismiss = { dismissCount++ },
                        onSave = {},
                        readOnly = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val descBounds = composeRule.onNodeWithTag("inventory_properties_description_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected description field to remain visible at 640x360dp IME + 2.0x text scale, got ${descBounds.height}",
            descBounds.height > 0.dp,
        )

        val salePriceBounds = composeRule.onNodeWithTag("inventory_properties_sale_price_input")
            .performScrollTo()
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected sale price field to remain visible at 640x360dp IME + 2.0x text scale, got ${salePriceBounds.height}",
            salePriceBounds.height > 0.dp,
        )

        val _ = composeRule.onNodeWithTag("inventory_properties_save")
            .assertIsDisplayed()

        // Dirty edits still trigger discard confirmation instead of silent dismissal.
        composeRule.onNodeWithTag("inventory_properties_description_input")
            .performScrollTo()
            .performTextInput(" updated")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Cancel")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("Dirty InventoryPropertiesSheet must not silently dismiss", 0, dismissCount)
        val _ = composeRule.onNodeWithTag("inventory_properties_discard_confirm").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun poseCaptureDialog_blocksSilentDismissWhileRecording_andRequiresDiscardConfirmation() {
        var dismissCount = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PoseCaptureDialog(
                        onLandmarksCaptured = { _, _ -> },
                        onMocapClipCaptured = {},
                        onDismiss = { dismissCount++ },
                        initialActionMode = PoseCaptureActionMode.RECORD,
                        hasCameraHardwareOverride = true,
                        cameraPermissionGrantedOverride = true,
                        liveCameraPreviewOverride = { _, _ -> Box(Modifier.size(80.dp)) },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Enter live camera mode and start recording.
        val _ = composeRule.onNodeWithTag("poser_capture_live_camera_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_record_start_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_record_stop_button").assertIsDisplayed()

        // Escape / Back press during recording must open discard confirmation rather than dismiss.
        val _ = composeRule.onNodeWithTag("poser_capture_dialog_body").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertEquals("Escape must not silently dismiss active mocap recording", 0, dismissCount)
        val _ = composeRule.onNodeWithTag("poser_capture_discard_confirm").assertIsDisplayed()

        // Choosing Keep Editing closes the confirmation and preserves the active recording.
        val _ = composeRule.onNodeWithTag("poser_capture_discard_keep_editing").performClick()
        composeRule.waitForIdle()
        assertEquals("Keep Editing must not dismiss PoseCaptureDialog", 0, dismissCount)
        val _ = composeRule.onNodeWithTag("poser_capture_record_stop_button").assertIsDisplayed()

        // Tapping Cancel during recording also prompts for confirmation, and confirming discards cleanly.
        val _ = composeRule.onNodeWithTag("poser_capture_cancel_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Cancel must prompt before discarding active mocap recording", 0, dismissCount)
        val _ = composeRule.onNodeWithTag("poser_capture_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals("Confirming discard must dismiss PoseCaptureDialog", 1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun poseCaptureDialog_blocksDismissWhileProcessingPhoto_andAllowsDismissWhenIdle() {
        var dismissCount = 0
        val pendingDetection = CompletableDeferred<Result<Map<BodyLandmarkType, BodyLandmark3D>>>()
        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    val _ = dispatchResult(requestCode, Uri.parse("content://linkpoint/test-pose.jpg"))
                }
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalActivityResultRegistryOwner provides fakeRegistryOwner,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    PoseCaptureDialog(
                        onLandmarksCaptured = { _, _ -> },
                        onDismiss = { dismissCount++ },
                        hasCameraHardwareOverride = false,
                        photoPoseDetector = { pendingDetection.await() },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("poser_capture_pick_photo_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // While photo detection is in flight, Cancel is disabled and Escape/Back cannot dismiss.
        val _ = composeRule.onNodeWithTag("poser_capture_processing_indicator").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("poser_capture_cancel_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("poser_capture_dialog_body").performKeyInput {
            pressKey(Key.Escape)
            pressKey(Key.Back)
        }
        composeRule.waitForIdle()
        assertEquals("PoseCaptureDialog must not dismiss while processing photo", 0, dismissCount)
        composeRule.onNodeWithTag("poser_capture_discard_confirm").assertDoesNotExist()

        // Complete processing -> Cancel becomes enabled and dismisses immediately when idle.
        val _ = pendingDetection.complete(Result.success(emptyMap()))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("poser_capture_cancel_button")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("PoseCaptureDialog must dismiss cleanly once idle", 1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun protectedFoldersAndTexturePicker_stayInStandardListLayoutAt360x800Portrait2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val invState = sampleInventoryState()
        setInventoryFlow(app.host.session, invState)

        // Verify linear (non-quadratic) threshold math for 220.dp reserve at 2.0x text scale.
        assertEquals(
            584.dp,
            resolveEffectiveCompactMinBodyHeight(
                compactBodyHeaderReserve = 220.dp,
                fontScale = 2.0f,
            ),
        )

        var showTexturePicker = false
        val showTexturePickerState = androidx.compose.runtime.mutableStateOf(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (!showTexturePickerState.value) {
                        ProtectedFoldersSheet(
                            inv = invState,
                            onOpenFolder = {},
                            onUnprotectFolder = {},
                            onDismiss = {},
                        )
                    } else {
                        InventoryTexturePickerDialog(
                            host = app.host,
                            slot = ProfilePortraitSlot.SECOND_LIFE,
                            onSelectTexture = {},
                            onDismiss = {},
                            filterDispatcher = UnconfinedTestDispatcher(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val protectedListBounds = composeRule.onNodeWithTag("protected_folders_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ProtectedFoldersSheet list to stay in standard layout with ample height at 360x800dp 2.0x text, got ${protectedListBounds.height}",
            protectedListBounds.height > 100.dp,
        )

        composeRule.runOnUiThread {
            showTexturePicker = true
            showTexturePickerState.value = showTexturePicker
        }
        composeRule.waitForIdle()

        val textureListBounds = composeRule.onNodeWithTag("profile_texture_picker_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ProfileInventoryTexturePicker list to stay in standard layout with ample height at 360x800dp 2.0x text, got ${textureListBounds.height}",
            textureListBounds.height > 100.dp,
        )
    }
}
