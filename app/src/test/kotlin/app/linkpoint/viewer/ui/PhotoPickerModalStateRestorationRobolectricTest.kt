package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class PhotoPickerModalStateRestorationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val allowAllSaverScope = SaverScope { true }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionTaskInventories(
        session: ViewerSession,
        inventories: Map<UUID, List<TaskInventoryItem>>,
    ) {
        val field = ViewerSession::class.java.getDeclaredField("_taskInventories")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>).value = inventories
    }

    @Test
    fun inventoryTargetSaverRoundTripsFolderAndItemAndClearsMissingTargets() {
        val folderId = UUID.fromString("11111111-1111-4111-8111-000000000101")
        val itemId = UUID.fromString("22222222-2222-4222-8222-000000000202")
        val folder = InventoryFolder(
            id = folderId,
            parentId = UUID(0L, 0L),
            name = "Outfits",
            typeDefault = 48,
            version = 1,
        )
        val item = InventoryItem(
            id = itemId,
            parentId = folderId,
            assetId = UUID.fromString("33333333-3333-4333-8333-000000000303"),
            name = "Photo",
            description = "",
            assetType = 0,
            invType = 0,
        )
        var folders = mapOf(folderId to folder)
        var items = mapOf(itemId to item)
        val saver = inventoryTargetSaver(
            findFolder = { folders[it] },
            findItem = { items[it] },
        )

        val savedFolder = with(saver) { allowAllSaverScope.save(InventoryTarget.Folder(folder)) }
        assertNotNull(savedFolder)
        assertEquals(InventoryTarget.Folder(folder), saver.restore(savedFolder!!))

        val savedItem = with(saver) { allowAllSaverScope.save(InventoryTarget.Item(item)) }
        assertNotNull(savedItem)
        assertEquals(InventoryTarget.Item(item), saver.restore(savedItem!!))

        val savedNull = with(saver) { allowAllSaverScope.save(null) }
        assertNull(saver.restore(savedNull!!))

        // Deleted targets return null cleanly
        folders = emptyMap()
        items = emptyMap()
        assertNull(saver.restore(savedFolder))
        assertNull(saver.restore(savedItem))

        // Malformed payloads return null cleanly
        assertNull(saver.restore("corrupt"))
        assertNull(saver.restore(listOf("unknown", folderId.toString())))
        assertNull(saver.restore(listOf("folder", "not-a-uuid")))
    }

    @Test
    fun nullableUuidSaverRoundTripsValidUuidAndRejectsInvalidValues() {
        val id = UUID.fromString("44444444-4444-4444-8444-000000000404")
        val saved = with(NullableUuidSaver) { allowAllSaverScope.save(id) }
        assertEquals(id, NullableUuidSaver.restore(saved!!))

        val savedNull = with(NullableUuidSaver) { allowAllSaverScope.save(null) }
        assertNull(NullableUuidSaver.restore(savedNull!!))
        assertNull(NullableUuidSaver.restore(""))
        assertNull(NullableUuidSaver.restore("not-a-uuid"))
        assertNull(NullableUuidSaver.restore(123))
    }

    @Test
    fun offlineAssetPickerRequestSaverRoundTripsEverySlotAndRejectsCorruptPayloads() {
        for (slot in OfflineAssetPickerSlot.entries) {
            val req = OfflineAssetPickerRequest(
                assetType = InventoryActionLogic.ASSET_TEXTURE,
                title = "Pick ${slot.name}",
                primLocalId = 42L,
                faceIndex = 3,
                slot = slot,
            )
            val saved = with(OfflineAssetPickerRequestSaver) { allowAllSaverScope.save(req) }
            assertNotNull(saved)
            assertEquals(req, OfflineAssetPickerRequestSaver.restore(saved!!))
        }

        val savedNull = with(OfflineAssetPickerRequestSaver) { allowAllSaverScope.save(null) }
        assertNull(OfflineAssetPickerRequestSaver.restore(savedNull!!))
        assertNull(OfflineAssetPickerRequestSaver.restore(listOf(0, "OnlyTwo")))
        assertNull(OfflineAssetPickerRequestSaver.restore(listOf(0, "Title", 1L, 0, "NO_SUCH_SLOT")))
    }

    @Test
    fun buildStudioTargetSaverRoundTripsHitAndTabAndClearsDeletedPrim() {
        val fullId = UUID.fromString("55555555-5555-4555-8555-000000000505")
        val simObj = SimObject(
            localId = 77L,
            fullId = fullId,
            position = Vec3(12f, 34f, 56f),
        )
        var sceneMap = mapOf(simObj.localId to simObj)
        val saver = buildStudioTargetSaver(
            resolveObject = { sceneMap[it] },
            resolveWorldPosition = { it.position },
        )

        val hit = PickHit(
            obj = simObj,
            distance = 4f,
            worldPoint = simObj.position,
            localPoint = Vec3.ZERO,
            faceIndex = 2,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = fullId,
        )
        val savedWithHit = with(saver) { allowAllSaverScope.save(hit to BuildStudioTab.TEXTURE) }
        val restoredWithHit = saver.restore(savedWithHit!!)
        assertNotNull(restoredWithHit)
        assertEquals(BuildStudioTab.TEXTURE, restoredWithHit!!.second)
        assertEquals(simObj.localId, restoredWithHit.first?.obj?.localId)
        assertEquals(2, restoredWithHit.first?.faceIndex)

        val savedTabOnly = with(saver) { allowAllSaverScope.save(null to BuildStudioTab.CREATE) }
        val restoredTabOnly = saver.restore(savedTabOnly!!)
        assertNotNull(restoredTabOnly)
        assertNull(restoredTabOnly!!.first)
        assertEquals(BuildStudioTab.CREATE, restoredTabOnly.second)

        // Prim removed from scene -> restores cleanly to null
        sceneMap = emptyMap()
        assertNull(saver.restore(savedWithHit))
        assertNull(saver.restore(listOf(true, "INVALID_TAB", 77L, 0)))
    }

    @Test
    fun applyOfflineAssetPickerSelectionUpdatesTargetSlotsAndHandlesMissingPrim() {
        val studioState = OfflineBuildStudioState()
        val prim = studioState.createPrim(OfflinePrimShapePreset.BOX)
        val backend = OfflineSceneBuildBackend(studioState)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val diffuseId = UUID.fromString("66666666-6666-4666-8666-000000000601")
            val sculptId = UUID.fromString("66666666-6666-4666-8666-000000000602")
            val projectorId = UUID.fromString("66666666-6666-4666-8666-000000000603")
            var sceneVersionChanges = 0

            val diffuseApplied = applyOfflineAssetPickerSelection(
                state = studioState,
                backend = backend,
                request = OfflineAssetPickerRequest(
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Diffuse",
                    primLocalId = prim.localId,
                    faceIndex = 1,
                    slot = OfflineAssetPickerSlot.LEGACY_DIFFUSE,
                ),
                assetId = diffuseId,
                scope = scope,
                peekBaseMaterial = { null },
                onSceneVersionChanged = { sceneVersionChanges++ },
                onError = {},
            )
            assertTrue(diffuseApplied)
            assertEquals(diffuseId, studioState.scene.get(prim.localId)?.textures?.face(1)?.textureId)

            val sculptApplied = applyOfflineAssetPickerSelection(
                state = studioState,
                backend = backend,
                request = OfflineAssetPickerRequest(
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Sculpt",
                    primLocalId = prim.localId,
                    faceIndex = -1,
                    slot = OfflineAssetPickerSlot.SCULPT_MAP,
                ),
                assetId = sculptId,
                scope = scope,
                peekBaseMaterial = { null },
                onSceneVersionChanged = { sceneVersionChanges++ },
                onError = {},
            )
            assertTrue(sculptApplied)
            assertEquals(sculptId, studioState.scene.get(prim.localId)?.sculpt?.assetId)

            val projectorApplied = applyOfflineAssetPickerSelection(
                state = studioState,
                backend = backend,
                request = OfflineAssetPickerRequest(
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Projector",
                    primLocalId = prim.localId,
                    faceIndex = -1,
                    slot = OfflineAssetPickerSlot.LIGHT_PROJECTOR,
                ),
                assetId = projectorId,
                scope = scope,
                peekBaseMaterial = { null },
                onSceneVersionChanged = { sceneVersionChanges++ },
                onError = {},
            )
            assertTrue(projectorApplied)
            assertEquals(projectorId, studioState.scene.get(prim.localId)?.lightImage?.texture)
            assertEquals(3, sceneVersionChanges)

            val missingApplied = applyOfflineAssetPickerSelection(
                state = studioState,
                backend = backend,
                request = OfflineAssetPickerRequest(
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Missing",
                    primLocalId = 999_999L,
                    faceIndex = 0,
                    slot = OfflineAssetPickerSlot.LEGACY_DIFFUSE,
                ),
                assetId = diffuseId,
                scope = scope,
                peekBaseMaterial = { null },
                onSceneVersionChanged = { sceneVersionChanges++ },
                onError = {},
            )
            assertFalse(missingApplied)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun inventoryModalSaveableStatesSurviveRecreationAndClearDeletedTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val folderId = UUID.fromString("77777777-7777-4777-8777-000000000701")
        val scriptId = UUID.fromString("77777777-7777-4777-8777-000000000702")
        val folder = InventoryFolder(
            id = folderId,
            parentId = UUID(0L, 0L),
            name = "Textures",
            typeDefault = 0,
            version = 1,
        )
        val scriptItem = InventoryItem(
            id = scriptId,
            parentId = folderId,
            name = "DoorController.lsl",
            assetType = 10,
            invType = 10,
            description = "",
            assetId = null,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        )
        setSessionInventory(
            app.host.session,
            InventoryState(
                rootId = folderId,
                folders = mapOf(folderId to folder),
                items = mapOf(folderId to listOf(scriptItem)),
            ),
        )

        lateinit var captured: InventoryModalSaveableStates
        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            captured = rememberInventoryModalSaveableStates(app.host)
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            captured.changeThumbnailTargetState.value = InventoryTarget.Folder(folder)
            captured.showAssetUploadState.value = true
            captured.launchBulkPickerOnOpenState.value = true
            captured.uploadTargetFolderIdState.value = folderId
            captured.editingScriptState.value = scriptItem
            captured.editingScriptIsNewState.value = true
        }
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertEquals(InventoryTarget.Folder(folder), captured.changeThumbnailTargetState.value)
        assertTrue(captured.showAssetUploadState.value)
        assertTrue(captured.launchBulkPickerOnOpenState.value)
        assertEquals(folderId, captured.uploadTargetFolderIdState.value)
        assertEquals(scriptItem, captured.editingScriptState.value)
        assertTrue(captured.editingScriptIsNewState.value)

        // Deleting the folder and script before recreation clears targets cleanly
        setSessionInventory(app.host.session, InventoryState())
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertNull(captured.changeThumbnailTargetState.value)
        assertNull(captured.editingScriptState.value)
        assertTrue(captured.showAssetUploadState.value)
    }

    @Test
    fun inventoryItemSaverRoundTripsItemAndClearsMissingOrMalformedPayloads() {
        val folderId = UUID.fromString("77777777-7777-4777-8777-000000000710")
        val scriptId = UUID.fromString("77777777-7777-4777-8777-000000000711")
        val scriptItem = InventoryItem(
            id = scriptId,
            parentId = folderId,
            name = "Helper.lsl",
            assetType = 10,
            invType = 10,
            description = "",
            assetId = null,
        )
        var items = mapOf(scriptId to scriptItem)
        val saver = inventoryItemSaver { items[it] }

        val saved = with(saver) { allowAllSaverScope.save(scriptItem) }
        assertEquals(scriptId.toString(), saved)
        assertEquals(scriptItem, saver.restore(saved!!))

        val savedNull = with(saver) { allowAllSaverScope.save(null) }
        assertNull(saver.restore(savedNull!!))

        items = emptyMap()
        assertNull(saver.restore(saved))
        assertNull(saver.restore("not-a-uuid"))
        assertNull(saver.restore(123))
    }

    @Test
    fun offlineAssetPickerSheetHostSurvivesRecreationAndDismissesWhenPrimDeleted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val textureStore = StudioLocalAssetStore(projectDir = File(app.cacheDir, "studio_test_${UUID.randomUUID()}"))
        val studioState = OfflineBuildStudioState()
        val prim = studioState.createPrim(OfflinePrimShapePreset.BOX)
        val backend = OfflineSceneBuildBackend(studioState)
        var primPresent = true
        var dismissCount = 0

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.byKey(app.host.palette.value)) {
                val scope = rememberCoroutineScope()
                var activeRequest by rememberSaveable(stateSaver = OfflineAssetPickerRequestSaver) {
                    mutableStateOf<OfflineAssetPickerRequest?>(
                        OfflineAssetPickerRequest(
                            assetType = InventoryActionLogic.ASSET_TEXTURE,
                            title = "Texture",
                            primLocalId = prim.localId,
                            faceIndex = 0,
                            slot = OfflineAssetPickerSlot.LEGACY_DIFFUSE,
                        ),
                    )
                }
                OfflineAssetPickerSheetHost(
                    request = activeRequest,
                    textureStore = textureStore,
                    unsupportedAssetTypeMessage = "Textures only",
                    dependencies = LocalTexturePickerDependencies(),
                    primExists = { primPresent && studioState.scene.get(it) != null },
                    onApplyPickedAsset = { req, entry ->
                        applyOfflineAssetPickerSelection(
                            state = studioState,
                            backend = backend,
                            request = req,
                            assetId = entry.id,
                            scope = scope,
                            peekBaseMaterial = { null },
                            onSceneVersionChanged = { studioState.notifySceneVersionChanged() },
                            onError = {},
                        )
                    },
                    onSceneVersionChanged = { studioState.notifySceneVersionChanged() },
                    onError = {},
                    onDismiss = {
                        dismissCount++
                        activeRequest = null
                    },
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_texture_picker_sheet").assertIsDisplayed()

        // Emulate Activity recreation while picker is open
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_texture_picker_sheet").assertIsDisplayed()
        assertEquals(0, dismissCount)

        // Prim removed before recreation -> sheet dismisses cleanly without crashing
        primPresent = false
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("local_texture_picker_sheet").fetchSemanticsNodes().size)
        assertEquals(1, dismissCount)
    }

    @Test
    fun buildStudioTextureTabLocalTexturePickerSurvivesRecreation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val studioState = OfflineBuildStudioState()
        val prim = studioState.createPrim(OfflinePrimShapePreset.BOX)
        val backend = OfflineSceneBuildBackend(studioState)
        val textureStore = StudioLocalAssetStore(projectDir = File(app.cacheDir, "studio_test_${UUID.randomUUID()}"))

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.byKey(app.host.palette.value)) {
                val extendedFields = remember(prim.localId) {
                    createBuildStudioExtendedFields(
                        restoredSnapshot = null,
                        baselineObject = prim,
                        inspectInfo = null,
                    )
                }
                val materialEnv = remember(textureStore) {
                    BuildMaterialEnvironment.Offline(
                        localTextureStore = textureStore,
                        onApplyLocalTextureOverride = { localId, faceIdx, texId ->
                            studioState.updateFaceAppearance(localId, faceIdx) { it.copy(textureId = texId) } != null
                        },
                        onClearLocalTextureOverride = { localId, faceIdx ->
                            val _ = studioState.updateFaceAppearance(localId, faceIdx) {
                                it.copy(textureId = FaceAppearance.BLANK_ID)
                            }
                        },
                    )
                }
                BuildStudioTextureTab(
                    backend = backend,
                    selectedObject = prim,
                    effectiveSelectedIds = listOf(prim.localId),
                    isTextureTabActive = true,
                    initialFaceIndex = 0,
                    extendedFields = extendedFields,
                    historyRevision = 0,
                    copiedFace = null,
                    onCopiedFaceChange = {},
                    capabilities = emptyMap(),
                    assetDisplayNames = emptyMap(),
                    canModifyObject = true,
                    readOnlyMsg = "Read only",
                    onOpenAssetPicker = { _, _, _ -> },
                    onRecordTextureEdit = { _, _ -> },
                    onStatus = { _, _ -> },
                    onClose = {},
                    materialEnv = materialEnv,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_legacy_tex_local")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_texture_picker_sheet").assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_texture_picker_sheet").assertIsDisplayed()
    }

    @Test
    fun worldActiveToolAndBuildStudioTargetSurviveRecreationAndClearMissingPrim() {
        val fullId = UUID.fromString("88888888-8888-4888-8888-000000000808")
        val simObj = SimObject(
            localId = 88L,
            fullId = fullId,
            position = Vec3(1f, 2f, 3f),
        )
        var sceneMap = mapOf(simObj.localId to simObj)
        lateinit var activeToolState: MutableState<ActiveWorldTool>
        lateinit var buildStudioTargetState: MutableState<Pair<PickHit?, BuildStudioTab>?>

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            activeToolState = rememberSaveable { mutableStateOf(ActiveWorldTool.NONE) }
            val saver = remember {
                buildStudioTargetSaver(
                    resolveObject = { sceneMap[it] },
                    resolveWorldPosition = { it.position },
                )
            }
            buildStudioTargetState = rememberSaveable(stateSaver = saver) {
                mutableStateOf<Pair<PickHit?, BuildStudioTab>?>(null)
            }
        }
        composeRule.waitForIdle()

        val hit = PickHit(
            obj = simObj,
            distance = 3f,
            worldPoint = simObj.position,
            localPoint = Vec3.ZERO,
            faceIndex = 4,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = fullId,
        )
        composeRule.runOnUiThread {
            activeToolState.value = ActiveWorldTool.BUILD_STUDIO
            buildStudioTargetState.value = hit to BuildStudioTab.TEXTURE
        }
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertEquals(ActiveWorldTool.BUILD_STUDIO, activeToolState.value)
        assertEquals(BuildStudioTab.TEXTURE, buildStudioTargetState.value?.second)
        assertEquals(simObj.localId, buildStudioTargetState.value?.first?.obj?.localId)
        assertEquals(4, buildStudioTargetState.value?.first?.faceIndex)

        // Prim removed before recreation -> buildStudioTarget clears cleanly while activeTool restores
        sceneMap = emptyMap()
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertEquals(ActiveWorldTool.BUILD_STUDIO, activeToolState.value)
        assertNull(buildStudioTargetState.value)
    }

    @Test
    fun buildStudioSheetTaskScriptEditorSurvivesRecreationAndClearsWhenRemoved() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objAId = UUID.fromString("99999999-9999-4999-8999-000000000901")
        val objA = SimObject(
            localId = 901L,
            fullId = objAId,
            position = Vec3(10f, 20f, 30f),
        )
        val objB = SimObject(
            localId = 902L,
            fullId = UUID.fromString("99999999-9999-4999-8999-000000000902"),
            position = Vec3(12f, 22f, 32f),
        )
        val scriptItem = TaskInventoryItem(
            itemId = UUID.fromString("99999999-9999-4999-8999-000000000911"),
            parentId = objAId,
            assetId = UUID.fromString("99999999-9999-4999-8999-000000000912"),
            name = "PrimScript.lsl",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        )
        setSessionTaskInventories(app.host.session, mapOf(objAId to listOf(scriptItem)))
        var selectedObject by mutableStateOf<SimObject?>(objA)

        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                LinkpointTheme(palette = Palettes.byKey(app.host.palette.value)) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = selectedObject,
                        initialTab = BuildStudioTab.CONTENTS,
                        onClose = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("contents_edit_script")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lsl_running_toggle").assertIsDisplayed()

            // Emulate Activity recreation: task script editor remains mounted.
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lsl_running_toggle").assertIsDisplayed()

            // Switching selected object clears editingScriptId keyed by objId.
            composeRule.runOnUiThread { selectedObject = objB }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("lsl_running_toggle").assertDoesNotExist()

            // Re-select objA, reopen script, then remove it before recreation: editor closes cleanly.
            composeRule.runOnUiThread { selectedObject = objA }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contents_edit_script")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lsl_running_toggle").assertIsDisplayed()

            setSessionTaskInventories(app.host.session, mapOf(objAId to emptyList()))
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("lsl_running_toggle").assertDoesNotExist()
        } finally {
            setSessionTaskInventories(app.host.session, emptyMap())
        }
    }

    @Test
    fun lslScriptEditorPreprocessedSafExportRecomputesAfterRecreation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previousConfig = app.host.lslPreprocessorConfig.value
        val exportFile = File(app.cacheDir, "preproc_export_${UUID.randomUUID()}.lsl")
        val exportUri = Uri.fromFile(exportFile)
        var pendingRequestCode: Int? = null
        val deferredRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode = requestCode
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = deferredRegistry
        }
        val scriptItem = InventoryItem(
            id = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-000000000a01"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            name = "ExportMacro.lsl",
            assetType = 10,
            invType = 10,
            description = "",
            assetId = null,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        )

        app.host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(enabled = true)
        }
        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LslScriptEditorDialog(
                            host = app.host,
                            inventoryItem = scriptItem,
                            onDismiss = {},
                            readOnly = false,
                            isNewScript = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
            sourceInput.performTextClearance()
            sourceInput.performTextInput(
                "#define EXPORT_CHANNEL 777\n" +
                    "default { state_entry() { llSay(EXPORT_CHANNEL, \"ok\"); } }\n",
            )
            composeRule.waitForIdle()

            // Wait until initial preprocessing enables the Save Preprocessed action.
            composeRule.waitUntil(timeoutMillis = 5_000) {
                val _ = composeRule.onNodeWithTag("lsl_file_menu_button").performClick()
                composeRule.waitForIdle()
                val enabled = runCatching {
                    val _ = composeRule.onNodeWithTag("lsl_file_save_preprocessed_item").assertIsEnabled()
                    true
                }.getOrDefault(false)
                if (!enabled) {
                    // Dismiss menu before retrying
                    val _ = composeRule.onNodeWithTag("lsl_file_menu_button").performClick()
                    composeRule.waitForIdle()
                }
                enabled
            }

            val _ = composeRule.onNodeWithTag("lsl_file_save_preprocessed_item").performClick()
            composeRule.waitForIdle()
            val capturedRequestCode = requireNotNull(pendingRequestCode) {
                "Expected CreateDocument launcher to capture a request code"
            }

            // Emulate Activity recreation while SAF CreateDocument picker is open;
            // preprocResult resets to null while pendingExportKind & source restore.
            restorationTester.emulateSavedInstanceStateRestore()

            // Deliver SAF destination URI immediately after recreation.
            composeRule.runOnUiThread {
                val _ = deferredRegistry.dispatchResult(capturedRequestCode, exportUri)
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                exportFile.exists() && exportFile.length() > 0L
            }
            val written = exportFile.readText()
            assertTrue("Expected expanded macro value in exported file, got:\n$written", written.contains("777"))
            assertFalse("Expected #define macro to be expanded, got:\n$written", written.contains("#define EXPORT_CHANNEL"))
        } finally {
            app.host.updateLslPreprocessorConfig { previousConfig }
            val _ = exportFile.delete()
        }
    }

    @Test
    fun lslScriptEditorPreprocessedSafExportReportsErrorWhenRecomputeFailsAfterRecreation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previousConfig = app.host.lslPreprocessorConfig.value
        val exportFile = File(app.cacheDir, "preproc_export_err_${UUID.randomUUID()}.lsl")
        val exportUri = Uri.fromFile(exportFile)
        var pendingRequestCode: Int? = null
        val deferredRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                pendingRequestCode = requestCode
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = deferredRegistry
        }
        val scriptItem = InventoryItem(
            id = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-000000000a02"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
            name = "BrokenMacro.lsl",
            assetType = 10,
            invType = 10,
            description = "",
            assetId = null,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        )

        app.host.updateLslPreprocessorConfig {
            LslPreprocessorConfig(enabled = true)
        }
        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LslScriptEditorDialog(
                            host = app.host,
                            inventoryItem = scriptItem,
                            onDismiss = {},
                            readOnly = false,
                            isNewScript = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
            sourceInput.performTextClearance()
            sourceInput.performTextInput(
                "#define\n" +
                    "default { state_entry() { llSay(0, \"err\"); } }\n",
            )
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                val _ = composeRule.onNodeWithTag("lsl_file_menu_button").performClick()
                composeRule.waitForIdle()
                val enabled = runCatching {
                    val _ = composeRule.onNodeWithTag("lsl_file_save_preprocessed_item").assertIsEnabled()
                    true
                }.getOrDefault(false)
                if (!enabled) {
                    val _ = composeRule.onNodeWithTag("lsl_file_menu_button").performClick()
                    composeRule.waitForIdle()
                }
                enabled
            }

            val _ = composeRule.onNodeWithTag("lsl_file_save_preprocessed_item").performClick()
            composeRule.waitForIdle()
            val capturedRequestCode = requireNotNull(pendingRequestCode)

            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.runOnUiThread {
                val _ = deferredRegistry.dispatchResult(capturedRequestCode, exportUri)
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("lsl_status_banner").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertFalse("Failed recompute should not write output file", exportFile.exists() && exportFile.length() > 0L)
        } finally {
            app.host.updateLslPreprocessorConfig { previousConfig }
            val _ = exportFile.delete()
        }
    }
}
