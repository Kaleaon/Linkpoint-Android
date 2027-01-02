package app.linkpoint.viewer.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.AssetStreamingTier
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.OfflineBuildStudioController
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineBuildStudioComposeRobolectricPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp

    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
        host.savedAccounts.value = emptyList()
    }

    internal class FakeBlockingPfsSafProvider : ContentProvider() {
        var openStartedLatch: CountDownLatch? = null
        var releaseOpenLatch: CountDownLatch? = null

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String = "application/zip"

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            openStartedLatch?.countDown()
            val _ = releaseOpenLatch?.await(5L, TimeUnit.SECONDS)
            throw FileNotFoundException("Simulated .pfs read failure")
        }
    }

    internal class TestPfsDocumentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            val file = filesByPath[uri.path] ?: return null
            return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>(file.name, file.length()))
            }
        }

        override fun getType(uri: Uri): String = "application/zip"

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = filesByPath[uri.path] ?: throw FileNotFoundException("Missing test file for ${uri.path}")
            val pfdMode = if (mode.contains('w')) {
                ParcelFileDescriptor.MODE_WRITE_ONLY or
                    ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE
            } else {
                ParcelFileDescriptor.MODE_READ_ONLY
            }
            return ParcelFileDescriptor.open(file, pfdMode)
        }

        companion object {
            val filesByPath = java.util.concurrent.ConcurrentHashMap<String, File>()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun pfsRecoverBypassesConfirmationWhenSceneIsEmptyAndClean() {
        val tempDir = Files.createTempDirectory("offline-studio-recover-empty-ui-test").toFile()
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val controllerScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val assetStore = StudioLocalAssetStore(
                projectDir = File(tempDir, "studio_local_assets"),
                pngCodec = MinimalRgbaPngCodec,
                autoLoad = false,
            )
            val controller = OfflineBuildStudioController(
                filesDir = tempDir,
                studioLocalAssetStore = assetStore,
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = controllerScope,
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                autosaveDebounceMs = 60_000L,
            )
            val store = OfflineBuildStudioController.studioProjectStore(tempDir)
            val _ = store.saveAtomic(
                PrimforgeProject(
                    manifest = PfsManifest(projectName = "Empty Saved"),
                    prims = emptyList(),
                ),
                clearJournal = true,
            )
            store.tempFile.writeText("partial-temp")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    OfflineBuildStudioScreen(controller = controller)
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread { scheduler.runCurrent() }
            composeRule.waitForIdle()
            assertTrue(controller.persistenceState.value.isInitialized)
            assertTrue(controller.persistenceState.value.showRecoveryBanner)
            assertTrue(controller.state.primsSnapshot().isEmpty())

            // Empty and clean scene: clicking Recover bypasses confirmation and runs immediately.
            val recoverButton = composeRule.onNodeWithTag("offline_build_pfs_recover_button")
            val _ = recoverButton.performScrollTo()
            val _ = recoverButton.performClick()
            composeRule.onNodeWithTag("offline_build_pfs_overwrite_dialog").assertDoesNotExist()
            composeRule.waitForIdle()
            composeRule.runOnUiThread { scheduler.runCurrent() }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_build_status_banner")
                .performScrollTo()
                .assertIsDisplayed()
            assertFalse(controller.persistenceState.value.hasUnsavedChanges)
        } finally {
            controllerScope.cancel()
            composeRule.runOnUiThread { scheduler.runCurrent() }
            val _ = tempDir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun pfsRecoverRequiresConfirmationWhenSceneHasPrimsAndEdits() {
        val tempDir = Files.createTempDirectory("offline-studio-recover-dirty-ui-test").toFile()
        val scheduler = TestCoroutineScheduler()
        val dispatcher = StandardTestDispatcher(scheduler)
        val controllerScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val assetStore = StudioLocalAssetStore(
                projectDir = File(tempDir, "studio_local_assets"),
                pngCodec = MinimalRgbaPngCodec,
                autoLoad = false,
            )
            val controller = OfflineBuildStudioController(
                filesDir = tempDir,
                studioLocalAssetStore = assetStore,
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = controllerScope,
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                autosaveDebounceMs = 60_000L,
            )
            val store = OfflineBuildStudioController.studioProjectStore(tempDir)
            val _ = store.saveAtomic(
                PrimforgeProject(
                    manifest = PfsManifest(projectName = "Empty Saved"),
                    prims = emptyList(),
                ),
                clearJournal = true,
            )
            store.tempFile.writeText("partial-temp")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    OfflineBuildStudioScreen(controller = controller)
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread { scheduler.runCurrent() }
            composeRule.waitForIdle()
            assertTrue(controller.persistenceState.value.isInitialized)
            composeRule.runOnUiThread {
                val _ = controller.state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
            }
            composeRule.waitForIdle()
            assertEquals(1, controller.state.primsSnapshot().size)
            assertTrue(controller.persistenceState.value.hasUnsavedChanges)
            // Persist the pending journal entry without advancing the 60-second autosave.
            composeRule.runOnUiThread { scheduler.runCurrent() }
            val persistedJournalCount = store.inspectRecovery().journalEntryCount
            assertTrue(persistedJournalCount > 0)

            val recoverBtn = composeRule.onNodeWithTag("offline_build_pfs_recover_button")
            val _ = recoverBtn.performScrollTo()
            val _ = recoverBtn.performClick()
            composeRule.waitForIdle()

            // Confirmation dialog must appear; cancelling preserves the prim, journal, and dirty state.
            val _ = composeRule.onNodeWithTag("offline_build_pfs_overwrite_dialog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("offline_build_pfs_overwrite_cancel").performClick()
            composeRule.waitForIdle()
            assertEquals(1, controller.state.primsSnapshot().size)
            assertEquals(persistedJournalCount, store.inspectRecovery().journalEntryCount)
            assertTrue(controller.persistenceState.value.hasUnsavedChanges)

            // Confirming discards active session edits, restores the saved project, and shows recovered banner.
            val _ = recoverBtn.performScrollTo()
            val _ = recoverBtn.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_build_pfs_overwrite_confirm").performClick()
            composeRule.waitForIdle()
            composeRule.runOnUiThread { scheduler.runCurrent() }
            composeRule.waitForIdle()
            val expectedBanner = ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(R.string.shell_dest_pfs_recovered, 0, 0)
            val _ = composeRule.onNodeWithTag("offline_build_status_banner")
                .performScrollTo()
                .assertIsDisplayed()
                .assertTextContains(expectedBanner)
            assertEquals(0, controller.state.primsSnapshot().size)
            assertEquals(0, store.inspectRecovery().journalEntryCount)
            assertNull(controller.persistenceState.value.lastErrorMessage)
            assertFalse(controller.persistenceState.value.isWorking)
            assertFalse(controller.persistenceState.value.hasUnsavedChanges)
        } finally {
            controllerScope.cancel()
            composeRule.runOnUiThread { scheduler.runCurrent() }
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun pfsOpenShowsToolbarBusyIndicatorAndResetsWorkingStateAfterErrorAndCancellation() {
        val state = OfflineBuildStudioState()
        val authority = "app.linkpoint.test.pfs.busy"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeBlockingPfsSafProvider::class.java)
            .create(info)
            .get()
        val pfsUri = "content://$authority/document/blocked.pfs".toUri()

        var pendingRequestCode: Int? = null
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    pendingRequestCode = requestCode
                }
            }
        }

        var showScreen by mutableStateOf(true)
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    if (showScreen) {
                        OfflineBuildStudioScreen(state = state)
                    }
                }
            }
        }

        // Phase 1: block on IO, assert toolbar busy indicator & disabled buttons, then fail and assert reset.
        val started1 = CountDownLatch(1)
        val release1 = CountDownLatch(1)
        provider.openStartedLatch = started1
        provider.releaseOpenLatch = release1

        val openButton = composeRule.onNodeWithTag("offline_build_pfs_open_button")
        val _ = openButton.performScrollTo()
        val _ = openButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { pendingRequestCode != null }
        composeRule.runOnUiThread {
            val _ = registryOwner.activityResultRegistry.dispatchResult(requireNotNull(pendingRequestCode), pfsUri)
        }

        assertTrue("Expected provider.openFile to start", started1.await(5L, TimeUnit.SECONDS))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_build_toolbar_busy_indicator").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_build_toolbar_progress_bar").assertIsDisplayed()
        val _ = openButton.assertIsNotEnabled()

        release1.countDown()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_build_toolbar_busy_indicator").fetchSemanticsNodes().isEmpty()
        }
        val _ = openButton.assertIsEnabled()
        val _ = composeRule.onNodeWithTag("offline_build_status_banner").assertIsDisplayed()

        // Phase 2: start another blocked open and cancel its coroutine by disposing the screen.
        pendingRequestCode = null
        val started2 = CountDownLatch(1)
        val release2 = CountDownLatch(1)
        provider.openStartedLatch = started2
        provider.releaseOpenLatch = release2

        val _ = openButton.performScrollTo()
        val _ = openButton.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { pendingRequestCode != null }
        composeRule.runOnUiThread {
            val _ = registryOwner.activityResultRegistry.dispatchResult(requireNotNull(pendingRequestCode), pfsUri)
        }
        assertTrue("Expected second provider.openFile to start", started2.await(5L, TimeUnit.SECONDS))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_build_toolbar_busy_indicator").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.runOnUiThread {
            showScreen = false
        }
        release2.countDown()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("offline_build_toolbar_busy_indicator").assertDoesNotExist()
    }

    @Test
    fun lockedLinksetRootDisablesChildInspectorTabsBlocksDeleteAndRecoversOnUnlock() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child = state.createPrim(position = Vec3(102f, 100f, 25f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 100f, 25f), scale = Vec3(1f, 1f, 1f))
        val unlockedSolo = state.createPrim(position = Vec3(106f, 100f, 25f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})

        val lockedOwnerMask = ObjectPermissionsLogic.computeLockOwnerMask(
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
            locked = true,
        )
        assertTrue(
            backend.setObjectPermissionMask(
                localId = root.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = lockedOwnerMask,
                previousMask = InventoryPermissions.PERM_ALL,
            ),
        )

        // Select the child prim in Edit Linked mode (inherits lock from root).
        state.toggleEditLinked(true)
        state.selectPrim(child.localId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // Object tab shows locked notice for child prim inheriting root lock.
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_locked_notice").performScrollTo().assertIsDisplayed()

        // Shape tab shows read-only notice.
        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_shape_readonly_notice").performScrollTo().assertIsDisplayed()

        // Texture tab shows read-only notice and disables Apply.
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_texture_readonly_notice").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_apply_texture").performScrollTo().assertIsNotEnabled()

        // Features tab shows read-only status banner and disables Light toggle.
        val _ = composeRule.onNodeWithTag("offline_build_tab_features").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("features_status_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("features_light_toggle").performScrollTo().assertIsNotEnabled()

        // Contents tab shows read-only banner and disables New Script.
        val _ = composeRule.onNodeWithTag("offline_build_tab_contents").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("contents_read_only_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("contents_new_script").performScrollTo().assertIsNotEnabled()

        // Toolbar Delete on locked child blocks deletion and shows locked status banner.
        val _ = composeRule.onNodeWithTag("offline_build_delete_prim_button").performScrollTo().performClick()
        assertNotNull(state.scene.get(child.localId))
        val _ = composeRule.onNodeWithTag("offline_build_status_banner").performScrollTo().assertIsDisplayed()

        // Mixed-selection delete deletes only the unlocked solo prim and keeps the locked linkset.
        composeRule.runOnUiThread {
            state.toggleEditLinked(false)
            state.selectAll()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_delete_prim_button").performScrollTo().performClick()
        assertNotNull(state.scene.get(root.localId))
        assertNotNull(state.scene.get(child.localId))
        assertNull(state.scene.get(unlockedSolo.localId))
        val _ = composeRule.onNodeWithTag("offline_build_status_banner").performScrollTo().assertIsDisplayed()

        // Unlocking the root restores interactive controls immediately.
        composeRule.runOnUiThread {
            assertTrue(
                backend.setObjectPermissionMask(
                    localId = root.localId,
                    field = ObjectPermissionsLogic.FIELD_OWNER,
                    newMask = InventoryPermissions.PERM_ALL,
                    previousMask = lockedOwnerMask,
                ),
            )
            state.toggleEditLinked(true)
            state.selectPrim(child.localId)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.onNodeWithTag("build_texture_readonly_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("build_apply_texture").performScrollTo().assertIsEnabled()
    }

    @Test
    fun offlineObjectTabTransformClipboardPersistsAcrossTabSwitchesAndPastesOntoAnotherPrim() {
        val state = OfflineBuildStudioState()
        val sourcePrim = state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(111.5f, 122.25f, 33.75f),
            scale = Vec3(2.5f, 3.0f, 1.25f),
        )
        val targetPrim = state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(10.0f, 20.0f, 25.0f),
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        state.selectPrim(sourcePrim.localId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state, host = null)
            }
        }

        // Copy Position, Size, and Rotation on sourcePrim.
        val _ = composeRule.onNodeWithTag("build_copy_pos").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_copy_size").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_copy_rot").performScrollTo().performClick()

        // Switch away to Texture tab and back to Object tab.
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_legacy_texture_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()

        // Paste buttons remain enabled after returning from Texture tab.
        val _ = composeRule.onNodeWithTag("build_paste_pos").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("build_paste_size").performScrollTo().assertIsEnabled()
        val _ = composeRule.onNodeWithTag("build_paste_rot").performScrollTo().assertIsEnabled()

        // Switch to targetPrim, paste position and size, and apply transform.
        composeRule.runOnUiThread { state.selectPrim(targetPrim.localId) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_paste_pos").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_paste_size").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_apply_transform").performScrollTo().performClick()
        composeRule.waitForIdle()

        val updatedTarget = state.scene.get(targetPrim.localId)!!
        assertEquals(111.5f, updatedTarget.position.x, 1e-2f)
        assertEquals(122.25f, updatedTarget.position.y, 1e-2f)
        assertEquals(33.75f, updatedTarget.position.z, 1e-2f)
        assertEquals(2.5f, updatedTarget.scale.x, 1e-2f)
        assertEquals(3.0f, updatedTarget.scale.y, 1e-2f)
        assertEquals(1.25f, updatedTarget.scale.z, 1e-2f)
    }

    @Test
    fun unappliedMetadataAndTransformEditsPromptDiscardDialogOnTabPrimAndExit() {
        val state = OfflineBuildStudioState()
        val prim1 = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(10f, 20f, 25f))
        val prim2 = state.createPrim(preset = OfflinePrimShapePreset.SPHERE, position = Vec3(15f, 20f, 25f))
        state.selectPrim(prim1.localId)
        var exitCount = 0
        var registeredGuard: (() -> Boolean)? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDockedToolDismissGuardRegistrar provides { guard ->
                    registeredGuard = guard
                    {
                        if (registeredGuard === guard) {
                            registeredGuard = null
                        }
                    }
                },
            ) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    OfflineBuildStudioScreen(
                        state = state,
                        onRequestExit = { exitCount++ },
                    )
                }
            }
        }

        // 1. Unapplied numeric transform edit guards tab switch.
        val posX = composeRule.onNodeWithTag("build_pos_x")
        val _ = posX.performScrollTo()
        posX.performTextClearance()
        posX.performTextInput("42.5")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()

        // Cancelling keeps us on Object tab with our buffered edit intact.
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").assertIsSelected()
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("42.5")

        // Confirming discard switches to Texture tab and clears buffered edit.
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").assertIsSelected()

        // 2. Return to Object tab, type an unapplied name edit, and verify prim chip switch prompts.
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        val nameLabel = app.getString(R.string.world_build_studio_name)
        val nameField = composeRule.onNodeWithText(nameLabel)
        val _ = nameField.performScrollTo()
        nameField.performTextInput(" Draft")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_build_outliner_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_${prim2.localId}").performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(prim1.localId), state.selectedLocalIds)

        // 3. Studio exit via dismiss guard also prompts and executes onRequestExit on confirm.
        composeRule.runOnUiThread {
            assertFalse(requireNotNull(registeredGuard).invoke())
        }
        composeRule.waitForIdle()
        assertEquals(0, exitCount)
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, exitCount)
    }

    @Test
    fun textureTabFaceChipSelectionSyncsOfflineBuildStudioStateAndPersistsAcrossTabs() {
        val state = OfflineBuildStudioState()
        val box = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        assertEquals(OfflineBuildStudioState.ALL_FACES_INDEX, state.selectedFaceIndex)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // Open Texture tab and select Face 2.
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val face2Chip = composeRule.onNodeWithTag("build_face_2")
        val _ = face2Chip.performScrollTo()
        val _ = face2Chip.performClick()
        composeRule.waitForIdle()
        assertEquals(2, state.selectedFaceIndex)

        // Switch away to Object tab and return to Texture tab: Face 2 stays selected.
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_face_2").performScrollTo().assertIsSelected()
        assertEquals(2, state.selectedFaceIndex)

        // Shrinking face count (Box 6 faces -> Sphere 1 face) clamps back to ALL_FACES_INDEX.
        val backend = OfflineSceneBuildBackend(state)
        composeRule.runOnUiThread {
            assertTrue(
                backend.updateObjectShape(
                    localId = box.localId,
                    params = PrimParams(
                        pathCurve = OfflinePrimShapePreset.SPHERE.pathCurve,
                        profileCurve = OfflinePrimShapePreset.SPHERE.profileCurve,
                    ),
                    onError = {},
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(OfflineBuildStudioState.ALL_FACES_INDEX, state.selectedFaceIndex)
    }

    @Test
    fun controllerLessSavePfsPreservesRetainedPbrMaterialsPbrTexturesAndNonTextureAssets() {
        val state = OfflineBuildStudioState()
        val tempDir = Files.createTempDirectory("offline-pfs-fallback-export").toFile()
        val localAssetStore = StudioLocalAssetStore(
            projectDir = File(tempDir, "local-assets"),
            pngCodec = MinimalRgbaPngCodec,
        )
        val pbrMatId = UUID.randomUUID()
        val pbrTexId = UUID.randomUUID()
        val meshAssetId = UUID.randomUUID()
        val pngBytes = MinimalRgbaPngCodec.encodePng(ByteArray(2 * 2 * 4) { 0x7F }, 2, 2)
        val meshBytes = byteArrayOf(0x4C, 0x4C, 0x4D, 0x45, 0x53, 0x48)

        val seedState = OfflineBuildStudioState()
        val seedPrim = seedState.createPrim(preset = OfflinePrimShapePreset.BOX)
        seedState.scene.updateObjectLocal(seedPrim.localId) {
            it.copy(materialIds = listOf(pbrMatId))
        }
        val seedProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "ImportedWithPbr"),
            regionName = "ImportedWithPbr",
            prims = seedState.buildLocalScenePrims(),
            pbrMaterials = mapOf(
                pbrMatId to GltfMaterial(
                    metallicFactor = 0.65f,
                    textures = mapOf(TextureSlot.BASE_COLOR to pbrTexId),
                ),
            ),
            assets = mapOf(
                pbrTexId to PfsBundledAsset(
                    id = pbrTexId,
                    extension = "png",
                    bytes = pngBytes,
                    kind = PfsAssetKind.TEXTURE,
                ),
                meshAssetId to PfsBundledAsset(
                    id = meshAssetId,
                    extension = "llmesh",
                    bytes = meshBytes,
                    kind = PfsAssetKind.MESH,
                ),
            ),
        )
        val importFile = File(tempDir, "import.pfs")
        importFile.outputStream().use {
            val _ = PrimforgeProjectCodec.write(seedProject, it)
        }
        val exportFile = File(tempDir, "export.pfs")

        val authority = "app.linkpoint.test.pfsfallback"
        val providerInfo = ProviderInfo().apply {
            this.authority = authority
            exported = false
        }
        val _ = Robolectric.buildContentProvider(TestPfsDocumentProvider::class.java)
            .create(providerInfo)
        TestPfsDocumentProvider.filesByPath["/import.pfs"] = importFile
        TestPfsDocumentProvider.filesByPath["/export.pfs"] = exportFile
        val importUri = "content://$authority/import.pfs".toUri()
        val exportUri = "content://$authority/export.pfs".toUri()

        var nextUriToReturn: Uri = importUri
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    val _ = dispatchResult(requestCode, nextUriToReturn)
                }
            }
        }

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                        OfflineBuildStudioScreen(
                            controller = null,
                            state = state,
                            localAssetStore = localAssetStore,
                            textureStore = localAssetStore,
                        )
                    }
                }
            }

            // Import .pfs in controller-less mode to populate retained PBR materials & non-texture assets.
            nextUriToReturn = importUri
            val _ = composeRule.onNodeWithTag("offline_build_pfs_open_button").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                ShadowLooper.idleMainLooper()
                state.primsSnapshot().size == 1
            }

            // Export .pfs in controller-less mode and verify full parity with retained PBR, textures, and mesh.
            nextUriToReturn = exportUri
            val _ = composeRule.onNodeWithTag("offline_build_pfs_save_button").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                ShadowLooper.idleMainLooper()
                exportFile.exists() && exportFile.length() > 0L
            }

            val exported = exportFile.inputStream().use { PrimforgeProjectCodec.read(it) }.project
            assertEquals(1, exported.prims.size)
            assertTrue(exported.pbrMaterials.containsKey(pbrMatId))
            assertEquals(0.65f, exported.pbrMaterials[pbrMatId]!!.metallicFactor, 1e-4f)
            assertTrue(exported.assets.containsKey(pbrTexId))
            assertEquals(PfsAssetKind.TEXTURE, exported.assets[pbrTexId]?.kind)
            assertTrue(exported.assets.containsKey(meshAssetId))
            assertEquals(PfsAssetKind.MESH, exported.assets[meshAssetId]?.kind)
            assertTrue(exported.assets[meshAssetId]!!.bytes.contentEquals(meshBytes))
        } finally {
            val _ = TestPfsDocumentProvider.filesByPath.remove("/import.pfs")
            val _ = TestPfsDocumentProvider.filesByPath.remove("/export.pfs")
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun editLinkedBarIsHiddenForSinglePrimAndStepsThroughLinkedPartsForLinkset() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val solo = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(120f, 128f, 25f))
        val child1 = state.createPrim(OfflinePrimShapePreset.SPHERE, position = Vec3(122f, 128f, 25f))
        val child2 = state.createPrim(OfflinePrimShapePreset.CYLINDER, position = Vec3(124f, 128f, 25f))
        val root = state.createPrim(OfflinePrimShapePreset.TORUS, position = Vec3(120f, 130f, 25f))
        assertTrue(backend.linkObjects(listOf(child1.localId, child2.localId, root.localId)))
        state.selectPrim(solo.localId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // Single unlinked prim: Edit Linked bar is hidden.
        composeRule.onNodeWithTag("build_edit_linked_bar").assertDoesNotExist()

        // Selecting the 3-prim linkset root shows BuildStudioEditLinkedBar above sub-tabs.
        composeRule.runOnUiThread { state.selectPrim(root.localId) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_edit_linked_bar").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("build_edit_linked_next").assertDoesNotExist()

        // Toggling Edit Linked on enables part stepping through all 3 members.
        val _ = composeRule.onNodeWithTag("build_edit_linked_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(state.editLinkedEnabled)
        val _ = composeRule.onNodeWithTag("build_edit_linked_badge").performScrollTo().assertIsDisplayed()

        val expectedOrder = state.scene.linksetMembers(state.scene.get(root.localId)!!).map { it.localId }
        assertEquals(3, expectedOrder.size)
        assertEquals(expectedOrder[0], state.primarySelectedId)

        val _ = composeRule.onNodeWithTag("build_edit_linked_next").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(expectedOrder[1], state.primarySelectedId)

        val _ = composeRule.onNodeWithTag("build_edit_linked_next").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(expectedOrder[2], state.primarySelectedId)

        // Next wraps back to root; Previous wraps back to last child.
        val _ = composeRule.onNodeWithTag("build_edit_linked_next").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(expectedOrder[0], state.primarySelectedId)

        val _ = composeRule.onNodeWithTag("build_edit_linked_prev").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(expectedOrder[2], state.primarySelectedId)

        // Toggling Edit Linked off promotes child selection back to root.
        val _ = composeRule.onNodeWithTag("build_edit_linked_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(state.editLinkedEnabled)
        assertEquals(root.localId, state.primarySelectedId)
    }

    @Test
    fun outlinerRowTapsObeyEditLinkedAndMultiSelectModes() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val childA = state.createPrim(OfflinePrimShapePreset.SPHERE, position = Vec3(122f, 128f, 25f))
        val rootA = state.createPrim(OfflinePrimShapePreset.BOX, position = Vec3(120f, 128f, 25f))
        assertTrue(backend.linkObjects(listOf(childA.localId, rootA.localId)))

        val childB = state.createPrim(OfflinePrimShapePreset.CYLINDER, position = Vec3(132f, 128f, 25f))
        val rootB = state.createPrim(OfflinePrimShapePreset.TORUS, position = Vec3(130f, 128f, 25f))
        assertTrue(backend.linkObjects(listOf(childB.localId, rootB.localId)))
        state.selectPrim(rootB.localId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // Prim chips were replaced by the linkset outliner (collapsed by
        // default); expand it to reach the part rows.
        val _ = composeRule.onNodeWithTag("offline_build_outliner_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Edit Linked OFF: tapping a child row enables Edit Linked and
        // selects the child directly (resolveOutlinerSelectionAction).
        assertFalse(state.editLinkedEnabled)
        val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_${childA.localId}").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(state.editLinkedEnabled)
        assertEquals(listOf(childA.localId), state.selectedLocalIds)

        // Multi-Select ON (automatically clears Edit Linked & promotes childA -> rootA):
        // tapping the rootB row toggles rootB membership.
        composeRule.runOnUiThread { state.toggleMultiSelect(true) }
        composeRule.waitForIdle()
        assertEquals(listOf(rootA.localId), state.selectedLocalIds)

        val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_${rootB.localId}").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(rootA.localId, rootB.localId), state.selectedLocalIds)

        // Tapping the rootB row again removes rootB from multi-selection.
        val _ = composeRule.onNodeWithTag("build_linkset_outliner_row_${rootB.localId}").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(rootA.localId), state.selectedLocalIds)
    }

    @Test
    fun offlinePbrBaseMaterialDisablesBrowseAppliesBlankMaterialRejectsLocalUuidAndKeepsTextureSlotBrowseEnabled() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(OfflinePrimShapePreset.BOX)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // Navigate to Texture tab -> PBR mode
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_texture_mode_pbr").performScrollTo().performClick()
        composeRule.waitForIdle()

        // PBR Base Material Browse button is disabled offline
        val baseBrowse = composeRule.onNodeWithTag("build_pbr_base_browse")
        val _ = baseBrowse.performScrollTo()
        val _ = baseBrowse.assertIsNotEnabled()

        // One-tap Blank Material button applies BLANK_MATERIAL_ASSET_ID offline
        val blankBtn = composeRule.onNodeWithTag("build_pbr_apply_blank_material")
        val _ = blankBtn.performScrollTo()
        val _ = blankBtn.assertIsEnabled()
        val _ = blankBtn.assertHeightIsAtLeast(48.dp)
        val _ = blankBtn.performClick()
        composeRule.waitForIdle()

        assertEquals(BLANK_MATERIAL_ASSET_ID, state.scene.get(prim.localId)!!.materialIds[0])
        val _ = composeRule.onNodeWithTag("build_pbr_base_name")
            .performScrollTo()
            .assertTextContains(app.getString(R.string.world_build_studio_pbr_blank_material))

        // Pasting a synthetic local texture UUID into the manual field is rejected by OfflineSceneBuildBackend
        val syntheticLocalUuid = UUID.fromString("4c504c54-4c54-4123-8123-000000000001")
        assertTrue(LocalTextureRegistry.isLocalTextureId(syntheticLocalUuid))
        val _ = composeRule.onNodeWithTag("build_pbr_base_manual_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val uuidField = composeRule.onNodeWithTag("build_pbr_base_uuid")
        val _ = uuidField.performScrollTo()
        uuidField.performTextClearance()
        uuidField.performTextInput(syntheticLocalUuid.toString())
        val _ = composeRule.onNodeWithTag("build_pbr_apply_material").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(BLANK_MATERIAL_ASSET_ID, state.scene.get(prim.localId)!!.materialIds[0])
        val _ = composeRule.onNodeWithTag("offline_build_status_banner")
            .assertIsDisplayed()
            .assertTextContains(app.getString(BuildStudioR.string.offline_build_error_local_texture_base_material))

        // Applying a valid non-local material UUID succeeds and unlocks PBR surface overrides and texture slot Browse
        val validMaterialUuid = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val _ = uuidField.performScrollTo()
        uuidField.performTextClearance()
        uuidField.performTextInput(validMaterialUuid.toString())
        val _ = composeRule.onNodeWithTag("build_pbr_apply_material").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(validMaterialUuid, state.scene.get(prim.localId)!!.materialIds[0])
        val _ = composeRule.onNodeWithTag("build_pbr_double_sided").performScrollTo().assertIsEnabled()

        for (slotTag in listOf(
            "build_pbr_tex_base_browse",
            "build_pbr_tex_mr_browse",
            "build_pbr_tex_normal_browse",
            "build_pbr_tex_emissive_browse",
        )) {
            val _ = composeRule.onNodeWithTag(slotTag).performScrollTo().assertIsEnabled()
        }

        // Tapping a PBR texture slot Browse button opens LocalTexturePickerSheet
        val _ = composeRule.onNodeWithTag("build_pbr_tex_base_browse").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_texture_picker_sheet").assertIsDisplayed()
    }

    @Test
    fun offlineAssetPickerSheetHostRejectsNonTextureAssetTypeAndOpensOnlyForTextures() {
        assertTrue(isOfflineAssetPickerSupported(InventoryActionLogic.ASSET_TEXTURE))
        assertFalse(isOfflineAssetPickerSupported(InventoryActionLogic.ASSET_MATERIAL))

        val textureStore = StudioLocalAssetStore(java.io.File(app.cacheDir, "offline_asset_picker_test_${System.nanoTime()}"))
        val unsupportedMsg = app.getString(R.string.offline_build_asset_picker_textures_only)
        var currentRequest by mutableStateOf<OfflineAssetPickerRequest?>(
            OfflineAssetPickerRequest(
                assetType = InventoryActionLogic.ASSET_MATERIAL,
                title = "Material",
                primLocalId = 1L,
                faceIndex = 0,
                slot = OfflineAssetPickerSlot.PBR_BASE_COLOR,
            ),
        )
        val errors = mutableListOf<String>()
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineAssetPickerSheetHost(
                    request = currentRequest,
                    textureStore = textureStore,
                    unsupportedAssetTypeMessage = unsupportedMsg,
                    dependencies = LocalTexturePickerDependencies(),
                    onApplyPickedAsset = { _, _ -> true },
                    onSceneVersionChanged = {},
                    onError = { errors += it },
                    onDismiss = {
                        dismissCount++
                        currentRequest = null
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, composeRule.onAllNodesWithTag("local_texture_picker_sheet").fetchSemanticsNodes().size)
        assertEquals(listOf(unsupportedMsg), errors)
        assertEquals(1, dismissCount)
        assertNull(currentRequest)

        // Requesting ASSET_TEXTURE opens LocalTexturePickerSheet normally
        composeRule.runOnUiThread {
            currentRequest = OfflineAssetPickerRequest(
                assetType = InventoryActionLogic.ASSET_TEXTURE,
                title = "Texture",
                primLocalId = 1L,
                faceIndex = 0,
                slot = OfflineAssetPickerSlot.LEGACY_DIFFUSE,
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("local_texture_picker_sheet").assertIsDisplayed()
        assertEquals(1, errors.size)
    }

    @Test
    fun buildStudioPbrSectionEnablesBaseBrowseAndHidesBlankMaterialWhenServerInventoryIsSupported() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(OfflinePrimShapePreset.BOX)
        val offlineBackend = OfflineSceneBuildBackend(state)
        val liveCapableBackend = object : BuildMutationBackend by offlineBackend {
            override val supportsServerInventory: Boolean = true
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                Column {
                    BuildStudioPbrSection(
                        backend = liveCapableBackend,
                        liveObject = prim,
                        faceIdx = 0,
                        faceCount = 6,
                        sceneVersion = state.scene.version,
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        onStatus = { _, _ -> },
                        onSceneVersionRefresh = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_pbr_base_browse").assertIsEnabled()
        assertEquals(0, composeRule.onAllNodesWithTag("build_pbr_apply_blank_material").fetchSemanticsNodes().size)
    }

    @Test
    fun offlineColladaExportDialogFormatToggleDoesNotRedecodeMeshes() {
        val meshId = UUID.randomUUID()
        val localTexId = UUID.randomUUID()
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(OfflinePrimShapePreset.BOX).copy(
            sculpt = SculptInfo(assetId = meshId, type = 5),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = localTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )
        val meshDecodeCalls = AtomicInteger(0)
        val decodedMesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = PrimVolume.build(PrimParams()).faces,
            hasSkin = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineColladaExportDialog(
                    allPrims = listOf(prim),
                    selectedLocalIds = listOf(prim.localId),
                    isExporting = false,
                    meshBytesProvider = { null },
                    sculptBytesProvider = { null },
                    decodedMeshProvider = { id, _ ->
                        if (id == meshId) {
                            val _ = meshDecodeCalls.incrementAndGet()
                            decodedMesh
                        } else {
                            null
                        }
                    },
                    decodedSculptProvider = { null },
                    baseMaterialProvider = { null },
                    materialOverridesProvider = { null },
                    localTextureExists = { it == localTexId },
                    maxMeshInflatedBytes = AssetStreamingTier.STANDARD.meshMaxInflatedBytes,
                    maxSculptSourcePixels = AssetStreamingTier.STANDARD.sculptMaxSourcePixels,
                    onDismiss = {},
                    onConfirmExport = { _, _, _ -> },
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_build_collada_face_warning").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, meshDecodeCalls.get())
        val _ = composeRule.onNodeWithTag("offline_build_collada_face_warning").assertTextContains("Standalone .dae", substring = true)

        // Switching to LOD_ZIP_PACKAGE hides the standalone .dae local-texture warning without re-decoding meshes.
        val _ = composeRule.onNodeWithTag("offline_build_collada_format_lod_zip").performClick()
        composeRule.waitForIdle()
        assertEquals(1, meshDecodeCalls.get())
        assertEquals(0, composeRule.onAllNodesWithTag("offline_build_collada_face_warning").fetchSemanticsNodes().size)

        // Switching back to SINGLE_DAE restores the local-texture warning without re-decoding meshes.
        val _ = composeRule.onNodeWithTag("offline_build_collada_format_dae").performClick()
        composeRule.waitForIdle()
        assertEquals(1, meshDecodeCalls.get())
        val _ = composeRule.onNodeWithTag("offline_build_collada_face_warning").assertTextContains("Standalone .dae", substring = true)
    }

    @Test
    fun offlineCreateTabShowsMarqueeFiltersAndDefaultPermissionsAndPersistsViaHost() {
        host.updateDefaultCreationPermissions { DefaultCreationPermissions.DEFAULT }
        val state = OfflineBuildStudioState()
        val existingPrim = state.createPrim()
        val existingMaskBefore = state.inspectInfoFor(existingPrim.localId)!!.nextOwnerMask

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state, host = host)
            }
        }

        val createTab = composeRule.onNodeWithTag("offline_build_tab_create")
        val _ = createTab.performScrollTo()
        val _ = createTab.performClick()

        val ownedChip = composeRule.onNodeWithTag("build_filter_owned_only_chip")
        val _ = ownedChip.performScrollTo()
        val _ = ownedChip.assertIsDisplayed()
        val _ = ownedChip.assertHeightIsAtLeast(48.dp)

        val movableChip = composeRule.onNodeWithTag("build_filter_movable_only_chip")
        val _ = movableChip.performScrollTo()
        val _ = movableChip.assertIsDisplayed()
        val _ = movableChip.assertHeightIsAtLeast(48.dp)

        val limitDistChip = composeRule.onNodeWithTag("build_filter_limit_distance_chip")
        val _ = limitDistChip.performScrollTo()
        val _ = limitDistChip.assertIsDisplayed()
        val _ = limitDistChip.assertHeightIsAtLeast(48.dp)

        val defaultPermsChip = composeRule.onNodeWithTag("build_default_permissions_chip")
        val _ = defaultPermsChip.performScrollTo()
        val _ = defaultPermsChip.assertIsDisplayed()
        val _ = defaultPermsChip.assertHeightIsAtLeast(48.dp)

        // Toggle selection filter chips and confirm state.gridSettings updates immediately.
        assertFalse(state.gridSettings.selectOwnedOnly)
        assertFalse(state.gridSettings.selectMovableOnly)
        assertTrue(state.gridSettings.limitSelectDistance)

        val _ = ownedChip.performScrollTo().performClick()
        val _ = movableChip.performScrollTo().performClick()
        val _ = limitDistChip.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(state.gridSettings.selectOwnedOnly)
        assertTrue(state.gridSettings.selectMovableOnly)
        assertFalse(state.gridSettings.limitSelectDistance)

        // Open Default Permissions dialog, configure Copy-only + Share Group for Objects, and Save.
        val _ = defaultPermsChip.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("default_creation_permissions_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("default_perms_next_modify").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("default_perms_next_transfer").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("default_perms_share_group").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("default_perms_save").performClick()
        composeRule.waitForIdle()

        val savedHostObjects = host.defaultCreationPermissions.value.objects
        assertFalse(savedHostObjects.nextOwnerModify)
        assertTrue(savedHostObjects.nextOwnerCopy)
        assertFalse(savedHostObjects.nextOwnerTransfer)
        assertTrue(savedHostObjects.shareWithGroup)
        assertEquals(host.defaultCreationPermissions.value, state.defaultCreationPermissions)

        // Rez a new Box in offline Create tab and verify it receives the updated default permissions.
        val _ = composeRule.onNodeWithTag("build_rez_box").performScrollTo().performClick()
        composeRule.waitForIdle()

        val newPrim = state.primarySelectedPrim()!!
        assertTrue(newPrim.localId != existingPrim.localId)
        val newPrimInfo = state.inspectInfoFor(newPrim.localId)!!
        assertEquals(savedHostObjects.nextOwnerMask, newPrimInfo.nextOwnerMask)
        assertEquals(savedHostObjects.groupMask, newPrimInfo.groupMask)
        assertEquals(savedHostObjects.everyoneMask, newPrimInfo.everyoneMask)

        // Existing prim retains its original creation-time permissions.
        assertEquals(existingMaskBefore, state.inspectInfoFor(existingPrim.localId)!!.nextOwnerMask)
    }

    @Test
    fun offlineCreateTabDefaultPermissionsWorksWithNullHostFallback() {
        val state = OfflineBuildStudioState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state, host = null)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_tab_create").performScrollTo().performClick()
        val defaultPermsChip = composeRule.onNodeWithTag("build_default_permissions_chip")
        val _ = defaultPermsChip.performScrollTo().assertIsDisplayed().performClick()

        val _ = composeRule.onNodeWithTag("default_creation_permissions_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("default_perms_everyone_copy").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("default_perms_save").performClick()
        composeRule.waitForIdle()

        assertTrue(state.defaultCreationPermissions.objects.allowEveryoneCopy)

        val _ = composeRule.onNodeWithTag("build_rez_box").performScrollTo().performClick()
        composeRule.waitForIdle()

        val createdPrim = state.primarySelectedPrim()!!
        val createdInfo = state.inspectInfoFor(createdPrim.localId)!!
        assertEquals(ObjectPermissionsLogic.PERM_COPY, createdInfo.everyoneMask)
    }

    @Test
    fun formatOfflineBuildErrorLocalizesAllVariantsAcrossNonEnglishLocales() {
        val sampleErrors = listOf(
            OfflineBuildError.SimulatorOnly,
            OfflineBuildError.GroupDeedUnsupported,
            OfflineBuildError.ScriptExecutionUnsupported,
            OfflineBuildError.LockedObject,
            OfflineBuildError.LocalTextureBaseMaterial,
            OfflineBuildError.MaxPrimsExceeded(primCount = 1, maxPrims = 1000),
            OfflineBuildError.MaxPrimsExceeded(primCount = 4, maxPrims = 1000),
            OfflineBuildError.LinksetTooManyPrims(primCount = 260, maxPrims = 256),
            OfflineBuildError.LinksetSpanExceeded(spanMeters = 72.5f, maxDistanceMeters = 54),
            OfflineBuildError.LinksetSpanExceeded(spanMeters = null, maxDistanceMeters = 54),
            OfflineBuildError.NotecardBodyTooLarge(byteCount = 1, maxBytes = 65536),
            OfflineBuildError.NotecardBodyTooLarge(byteCount = 70000, maxBytes = 65536),
        )
        val englishMessages = sampleErrors.map { formatOfflineBuildError(app, it) }

        for (tag in listOf("es", "de", "ja", "ar")) {
            val localeConfig = android.content.res.Configuration(app.resources.configuration).apply {
                setLocale(java.util.Locale.forLanguageTag(tag))
            }
            val localizedContext = app.createConfigurationContext(localeConfig)
            val localizedMessages = sampleErrors.map { formatOfflineBuildError(localizedContext, it) }

            for (index in sampleErrors.indices) {
                val localized = localizedMessages[index]
                assertTrue(
                    "Expected non-blank localized message for ${sampleErrors[index]} in $tag",
                    localized.isNotBlank(),
                )
                assertTrue(
                    "Expected localized message for ${sampleErrors[index]} in $tag to differ from English (got '$localized')",
                    localized != englishMessages[index],
                )
            }
            // Non-finite linkset span must use the localized fallback rather than raw NaN/Infinity or English.
            val nonFiniteMsg = localizedMessages[9]
            assertFalse("Non-finite span must not contain NaN in $tag: $nonFiniteMsg", nonFiniteMsg.contains("NaN"))
            assertFalse("Non-finite span must not contain Infinity in $tag: $nonFiniteMsg", nonFiniteMsg.contains("Infinity"))
            assertFalse(
                "Non-finite span must not fall back to English in $tag: $nonFiniteMsg",
                nonFiniteMsg.contains("non-finite distance"),
            )
        }
    }

    @Test
    fun offlineBuildStudioBannersRenderLocalizedStringsUnderSpanishLocale() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrimFromPreset(PrimPreset.BOX)
        val inspectInfo = state.inspectInfoFor(prim.localId)
        val spanishConfig = android.content.res.Configuration(app.resources.configuration).apply {
            setLocale(java.util.Locale.forLanguageTag("es"))
        }
        val spanishContext = app.createConfigurationContext(spanishConfig)
        val backend = OfflineSceneBuildBackend(
            state = state,
            formatError = { error -> formatOfflineBuildError(spanishContext, error) },
        )

        composeRule.setContent {
            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalContext provides spanishContext,
                androidx.compose.ui.platform.LocalConfiguration provides spanishConfig,
            ) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    Column {
                        BuildStudioPermissionsTab(
                            backend = backend,
                            selectedObject = prim,
                            inspectInfo = inspectInfo,
                            groups = emptyList(),
                            knownNames = emptyMap(),
                            onOpenGroupPicker = {},
                            onOpenDeedConfirm = {},
                            onStatus = { _, _ -> },
                        )
                        BuildStudioContentsTab(
                            backend = backend,
                            selectedObject = prim,
                            inspectInfo = inspectInfo,
                            items = emptyList(),
                            loadState = null,
                            scriptStatusMap = emptyMap(),
                            onStatus = { _, _ -> },
                        )
                    }
                }
            }
        }

        // Permissions section displays localized group deed unsupported hint.
        val _ = composeRule.onNodeWithTag("build_perm_deed_hint")
            .assertTextContains(spanishContext.getString(BuildStudioR.string.offline_build_error_group_deed_unsupported))

        // Contents section displays localized script execution unsupported notice.
        val _ = composeRule.onNodeWithTag("contents_offline_notice")
            .assertTextContains(spanishContext.getString(BuildStudioR.string.offline_build_error_script_execution_unsupported))

        // Backend disconnectedMessage resolves to the Spanish localized simulator-only string.
        assertEquals(
            spanishContext.getString(BuildStudioR.string.offline_build_error_simulator_only),
            backend.disconnectedMessage,
        )
    }
}
