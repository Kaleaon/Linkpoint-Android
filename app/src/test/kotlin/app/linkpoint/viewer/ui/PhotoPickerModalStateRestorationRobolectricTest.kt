package app.linkpoint.viewer.ui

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
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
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
        val folder = InventoryFolder(
            id = folderId,
            parentId = UUID(0L, 0L),
            name = "Textures",
            typeDefault = 0,
            version = 1,
        )
        setSessionInventory(
            app.host.session,
            InventoryState(rootId = folderId, folders = mapOf(folderId to folder)),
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
        }
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertEquals(InventoryTarget.Folder(folder), captured.changeThumbnailTargetState.value)
        assertTrue(captured.showAssetUploadState.value)
        assertTrue(captured.launchBulkPickerOnOpenState.value)
        assertEquals(folderId, captured.uploadTargetFolderIdState.value)

        // Deleting the folder before recreation clears changeThumbnailTarget cleanly
        setSessionInventory(app.host.session, InventoryState())
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertNull(captured.changeThumbnailTargetState.value)
        assertTrue(captured.showAssetUploadState.value)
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
}
