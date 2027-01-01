package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.ScriptCompileOutcome
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModalScrollAndDismissContractsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun scrollToIfPossible(tag: String) {
        val _ = runCatching { composeRule.onNodeWithTag(tag).performScrollTo() }
    }

    private fun sampleRevisions(): List<ScriptRevision> = List(5) { idx ->
        ScriptRevision(
            id = "rev_$idx",
            scriptKey = "script_1",
            timestampMs = 1_700_000_000_000L + idx * 1000L,
            kind = ScriptRevisionKind.PRE_SAVE,
            compileOutcome = ScriptCompileOutcome.SUCCESS,
            target = "mono",
            source = "default {\n    state_entry() {\n        llSay(0, \"Rev $idx\");\n    }\n}",
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun lslScriptRevisionHistoryDialog_visibleInteractiveRowsAt640x360Landscape() {
        var rolledBackId: String? = null
        val revisions = sampleRevisions()
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LslScriptRevisionHistoryDialog(
                        scriptName = "DoorController.lsl",
                        revisions = revisions,
                        currentSource = "default {\n    state_entry() {\n        llSay(0, \"Current\");\n    }\n}",
                        baselineSource = "default {\n    state_entry() {\n        llSay(0, \"Live\");\n    }\n}",
                        readOnly = false,
                        onRollback = { rolledBackId = it.id },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val listBounds = composeRule.onNodeWithTag("lsl_revision_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected LslScriptRevisionHistoryDialog revision list to stay >= 48dp on 640x360dp landscape, got ${listBounds.height}",
            listBounds.height.value >= 48f,
        )
        scrollToIfPossible("lsl_revision_live_diff_item")
        val _ = composeRule.onNodeWithTag("lsl_revision_live_diff_item").assertIsDisplayed()
        scrollToIfPossible("lsl_revision_rollback_button")
        val _ = composeRule.onNodeWithTag("lsl_revision_rollback_button").assertIsDisplayed().performClick()
        assertEquals("rev_0", rolledBackId)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun lslScriptRevisionHistoryDialog_visibleInteractiveRowsAt320x533Compact() {
        val revisions = sampleRevisions()
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LslScriptRevisionHistoryDialog(
                        scriptName = "DoorController.lsl",
                        revisions = revisions,
                        currentSource = "default {\n    state_entry() {\n        llSay(0, \"Current\");\n    }\n}",
                        baselineSource = "default {\n    state_entry() {\n        llSay(0, \"Live\");\n    }\n}",
                        readOnly = false,
                        onRollback = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val listBounds = composeRule.onNodeWithTag("lsl_revision_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected LslScriptRevisionHistoryDialog revision list to stay >= 72dp on 320x533dp, got ${listBounds.height}",
            listBounds.height.value >= 72f,
        )
        scrollToIfPossible("lsl_revision_diff_preview")
        val _ = composeRule.onNodeWithTag("lsl_revision_diff_preview").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun terrainMaterialPickerDialog_visibleInteractiveRowsAt640x360Landscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            val rootId = UUID.fromString("00000000-0000-4000-8000-000000002001")
            val libRootId = UUID.fromString("00000000-0000-4000-8000-000000002002")
            val materialsFolderId = UUID.fromString("00000000-0000-4000-8000-000000002003")
            val firstItemId = UUID.fromString("00000000-0000-4000-8000-000000002010")
            val firstAssetId = UUID.fromString("10000000-0000-4000-8000-000000002010")
            val items = listOf(
                InventoryItem(
                    id = firstItemId,
                    parentId = materialsFolderId,
                    name = "Basalt Cliff PBR",
                    description = "Terrain material",
                    assetType = InventoryActionLogic.ASSET_MATERIAL,
                    invType = 0,
                    flags = 0,
                    assetId = firstAssetId,
                ),
            )
            setSessionFlow(
                host.session,
                "_inventory",
                InventoryState(
                    rootId = rootId,
                    libraryRootId = libRootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                        libRootId to InventoryFolder(libRootId, UUID(0, 0), "Library", 8, 1),
                        materialsFolderId to InventoryFolder(
                            materialsFolderId,
                            rootId,
                            "Materials",
                            InventoryActionLogic.ASSET_MATERIAL,
                            1,
                        ),
                    ),
                    items = mapOf(materialsFolderId to items),
                    loaded = setOf(rootId, libRootId, materialsFolderId),
                ),
            )
            var selectedAsset: UUID? = null
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        InventoryMaterialPickerDialog(
                            host = host,
                            title = "Select Terrain Material",
                            onSelectMaterial = { selectedAsset = it },
                            onDismiss = {},
                            onFetchFolder = { _, _ -> },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("terrain_material_picker_item_$firstItemId")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            assertEquals(firstAssetId, selectedAsset)
        } finally {
            host.close()
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun uiSoundInventoryPickerDialog_visibleInteractiveRowsAt640x360Landscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            val rootId = UUID.fromString("00000000-0000-4000-8000-000000003001")
            val soundsFolderId = UUID.fromString("00000000-0000-4000-8000-000000003002")
            val soundAssetId = UUID.fromString("10000000-0000-4000-8000-000000003010")
            val soundItem = InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-000000003010"),
                parentId = soundsFolderId,
                name = "Soft Chime",
                description = "",
                assetType = InventoryActionLogic.ASSET_SOUND,
                invType = 1,
                flags = 0,
                assetId = soundAssetId,
            )
            setSessionFlow(
                host.session,
                "_inventory",
                InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                        soundsFolderId to InventoryFolder(
                            soundsFolderId,
                            rootId,
                            "Sounds",
                            InventoryActionLogic.ASSET_SOUND,
                            1,
                        ),
                    ),
                    items = mapOf(soundsFolderId to listOf(soundItem)),
                    loaded = setOf(rootId, soundsFolderId),
                ),
            )
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        UiSoundInventoryPickerDialog(
                            host = host,
                            effect = UiSoundEffect.ALERT,
                            onSelectSound = {},
                            onDismiss = {},
                            filterDispatcher = Dispatchers.Unconfined,
                            onFetchFolders = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val listBounds = composeRule.onNodeWithTag("sound_ui_picker_list").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected UiSoundInventoryPickerDialog list to stay >= 48dp on 640x360dp landscape, got ${listBounds.height}",
                listBounds.height.value >= 48f,
            )
            val _ = composeRule.onNodeWithTag("sound_ui_picker_item_$soundAssetId")
                .performScrollTo()
                .assertIsDisplayed()
        } finally {
            host.close()
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun personaOptionPickerDialog_visibleInteractiveRowsAt640x360Landscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            val options = List(6) { idx -> "opt_$idx" to "Persona Option $idx" }
            var selected: String? = null
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        PersonaOptionPickerDialog(
                            title = "Select Outfit",
                            options = options,
                            selectedId = null,
                            worldInput = host.worldInput,
                            dialogTestTag = "persona_picker_dialog",
                            searchTestTag = "persona_picker_search",
                            listTestTag = "persona_picker_list",
                            noneOptionTestTag = "persona_picker_none",
                            emptySearchTestTag = "persona_picker_empty",
                            optionTestTagPrefix = "persona_picker_option_",
                            onSelect = { id, _ -> selected = id },
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val listBounds = composeRule.onNodeWithTag("persona_picker_list").getUnclippedBoundsInRoot()
            assertTrue(
                "Expected PersonaOptionPickerDialog list to stay >= 72dp on 640x360dp landscape, got ${listBounds.height}",
                listBounds.height.value >= 72f,
            )
            val _ = composeRule.onNodeWithTag("persona_picker_option_opt_0")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            assertEquals("opt_0", selected)
        } finally {
            host.close()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun changeThumbnailSheet_disablesCloseButtonWhileQuoting() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        val pendingQuote = CompletableDeferred<AssetUploadQuote>()
        var dismissed = false
        try {
            val target = ChangeThumbnailTarget.GeneralFolder(
                folder = InventoryFolder(
                    id = UUID.fromString("00000000-0000-4000-8000-000000004001"),
                    parentId = UUID.fromString("00000000-0000-4000-8000-000000004000"),
                    name = "Test Folder",
                    typeDefault = 0,
                    version = 1,
                ),
            )
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ChangeThumbnailSheet(
                            host = host,
                            target = target,
                            onDismiss = { dismissed = true },
                            onStatusMessage = { _, _ -> },
                            aisSupportedOverride = true,
                            onCaptureViewportBitmap = {
                                Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                            },
                            onRequestUploadQuote = { pendingQuote.await() },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            scrollToIfPossible("change_thumbnail_capture_upload")
            val _ = composeRule.onNodeWithTag("change_thumbnail_capture_upload").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("change_thumbnail_source_viewport").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("change_thumbnail_close").assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("change_thumbnail_close").performClick()
            composeRule.waitForIdle()
            assertFalse("Expected busy ChangeThumbnailSheet to block dismiss while quoting", dismissed)
        } finally {
            pendingQuote.cancel()
            host.close()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun proxySettingsSheet_rendersAndUsesGuardedDismissContract() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = ViewerHost(app)
        try {
            host.updateProxyConfig(ProxyConfig.DISABLED)
            var dismissed = false
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ProxySettingsSheet(
                            host = host,
                            onDismiss = { dismissed = true },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("proxy_settings_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("proxy_settings_close_button").performClick()
            composeRule.waitForIdle()
            assertTrue("Expected idle ProxySettingsSheet to allow close", dismissed)
        } finally {
            host.close()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun offlineGridAssetUploadFeeDialog_blocksDismissWhileBusy() {
        var dismissed = false
        val pending = PendingStagedAssetUpload(
            asset = StagedOfflineAsset(
                id = UUID.fromString("00000000-0000-4000-8000-000000005001"),
                title = "Neon Sign",
                assetType = "texture",
                sizeBytes = 4096L,
            ),
            quote = AssetUploadQuote(
                assetType = "texture",
                inventoryType = "texture",
                assetTypeCode = 0,
                invTypeCode = 0,
                folderId = UUID.fromString("00000000-0000-4000-8000-000000005002"),
                name = "Neon Sign",
                description = "Staged upload",
                nextOwnerMask = 0x7FFFFFFF,
                uploaderUrl = "https://sim.example/upload",
                uploadPrice = 10,
            ),
            payload = byteArrayOf(1, 2, 3),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineGridAssetUploadFeeDialog(
                        pending = pending,
                        balanceLinden = 500,
                        busy = true,
                        onDismiss = { dismissed = true },
                        onConfirm = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_grid_asset_fee_cancel").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_asset_fee_confirm").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("offline_grid_asset_fee_cancel").performClick()
        composeRule.waitForIdle()
        assertFalse("Expected busy OfflineGridAssetUploadFeeDialog to block dismiss", dismissed)
    }
}
