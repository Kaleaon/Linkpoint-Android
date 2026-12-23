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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.OxpArchive
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpBundledAsset
import app.linkpoint.core.scene.OxpExportSession
import app.linkpoint.core.scene.OxpImportSession
import app.linkpoint.core.scene.OxpInventoryItem
import app.linkpoint.core.scene.OxpPermissionsMetadata
import app.linkpoint.core.scene.OxpPrim
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class OxpBackupAndImportComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun backupDialogShowsFullPermissionAuditAndExportsArchive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val scriptItemId = UUID.randomUUID()
        val scriptAssetId = UUID.randomUUID()

        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 101L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )

        val fakeSession = FakeUiExportSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Skybridge Pavilion",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
            taskInventories = mapOf(
                rootFullId to listOf(
                    TaskInventoryItem(
                        itemId = scriptItemId,
                        parentId = rootFullId,
                        name = "LightController.lsl",
                        description = "",
                        assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        invType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        ownerId = selfId,
                        baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        assetId = scriptAssetId,
                    ),
                ),
            ),
            taskAssetBytes = mapOf(scriptItemId to "default { state_entry() {} }".toByteArray()),
        )

        val captured = ByteArrayOutputStream()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 101L,
                    fallbackName = "Skybridge Pavilion",
                    onDismiss = {},
                    exportSinkOverride = { captured },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_backup_export_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_backup_permission_badge")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_backup_badge_full))
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            captured.size() > 0
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_backup_outcome_banner").assertIsDisplayed()

        val decoded = OxpArchiveCodec.readBytes(captured.toByteArray())
        assertEquals("Skybridge Pavilion", decoded.name)
        assertEquals(1, decoded.linkset.size)
        assertEquals(1, decoded.linkset.first().contents.size)
    }

    @Test
    fun backupDialogShowsRestrictedItemsAndBlocksWhenNoPrimsPermitted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val otherCreator = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()

        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 202L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                    ),
                ),
            ),
        )

        val fakeSession = FakeUiExportSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Third Party Chair",
                    creatorId = otherCreator,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 202L,
                    fallbackName = "Third Party Chair",
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_backup_permission_badge")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_backup_badge_blocked))
        val _ = composeRule.onNodeWithTag("oxp_backup_blocked_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_backup_restricted_item_0")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_backup_deny_not_creator))
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button").assertIsNotEnabled()
    }

    @Test
    fun importDialogDisplaysSummaryPreflightQuoteAndRequiresExplicitFeeConfirmation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val texId = UUID.randomUUID()
        val matId = UUID.randomUUID()
        val scriptId = UUID.randomUUID()
        val notecardId = UUID.randomUUID()
        val soundId = UUID.randomUUID()

        val archive = OxpArchive(
            name = "Skybridge_Pavilion",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    position = Vec3(0f, 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptId,
                            name = "Main.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        ),
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = notecardId,
                            name = "Readme",
                            assetType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                            invType = OxpArchiveCodec.ASSET_TYPE_NOTECARD,
                        ),
                    ),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Pillar",
                    position = Vec3(1f, 0f, 0f),
                    scale = Vec3(0.5f, 0.5f, 2f),
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                ),
            ),
            assets = mapOf(
                texId to OxpBundledAsset(texId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "stone.j2c", bytes = byteArrayOf(1, 2)),
                matId to OxpBundledAsset(matId, OxpArchiveCodec.ASSET_TYPE_MATERIAL, "gold.gltf", bytes = "{\"asset\":{\"version\":\"2.0\"}}".toByteArray()),
                scriptId to OxpBundledAsset(scriptId, OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, "Main.lsl", bytes = "default{}".toByteArray()),
                notecardId to OxpBundledAsset(notecardId, OxpArchiveCodec.ASSET_TYPE_NOTECARD, "Readme", bytes = "Hello".toByteArray()),
                soundId to OxpBundledAsset(soundId, OxpArchiveCodec.ASSET_TYPE_SOUND, "Chime.wav", bytes = byteArrayOf(3, 4)),
            ),
        )

        val fakeSession = FakeUiImportSession(selfId = selfId, pricePerAsset = 10)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = archive,
                    initialFileName = "Skybridge_Pavilion.oxp",
                    rezObjectTimeoutMs = 2_000L,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fakeSession.quoteCallCount >= 5
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("oxp_import_wizard_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_import_archive_badge")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_import_badge_full_permitted))
        val _ = composeRule.onNodeWithTag("oxp_import_permission_status")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_import_permission_allowed))
        val _ = composeRule.onNodeWithTag("oxp_import_estimated_fee_value")
            .assertTextContains(app.getString(R.string.world_oxp_import_estimated_fee_value, 50))

        // Clicking Import & Rez must open explicit L$ fee confirmation dialog before any upload occurs.
        val _ = composeRule.onNodeWithTag("oxp_import_rez_button")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("oxp_import_confirm_fee_dialog").assertIsDisplayed()
        assertEquals("No assets may upload prior to explicit L$ confirmation", 0, fakeSession.uploadCallCount)

        // Confirming fee proceeds with upload, rez, content restore, and link.
        val _ = composeRule.onNodeWithTag("oxp_import_confirm_fee_accept").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fakeSession.linkedCalls.isNotEmpty()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("oxp_import_outcome_banner").assertIsDisplayed()
        assertEquals(5, fakeSession.uploadCallCount)
        assertEquals(2, fakeSession.linkedCalls.first().size)
    }

    @Test
    fun buildStudioCreateTabExposesImportOxpChipAndRespectsRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var importClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        onOpenImportOxp = { importClicked = true },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_import_oxp_linkset")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue(importClicked)
    }

    @Test
    fun aggressiveTrimMemoryEvictsIdleSelectedArchiveAndShowsReloadPrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val archive = OxpArchive(
            name = "Idle_Pavilion",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    position = Vec3(0f, 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                ),
            ),
            assets = emptyMap(),
        )
        val fakeSession = FakeUiImportSession(selfId = selfId, pricePerAsset = 0)
        val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = archive,
                    initialFileName = "Idle_Pavilion.oxp",
                    deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
                    trimMemoryEvent = trimFlow,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_archive_name").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_import_rez_button").assertIsEnabled()

        // Normal trim should keep the idle archive loaded.
        trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.NORMAL)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_archive_name").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_import_rez_button").assertIsEnabled()

        // Aggressive trim must evict idle selectedArchive and show the localized reload prompt.
        trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 2L, tier = MemoryTrimTier.AGGRESSIVE)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_memory_trimmed_banner")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_import_memory_trimmed_notice))
        val _ = composeRule.onNodeWithTag("oxp_import_rez_button").assertIsNotEnabled()
    }

    @Test
    fun importFilePickerRejectsOversizedOxpOnConstrainedTierWithoutOpeningStream() {
        val authority = "app.linkpoint.test.oxp.oversized"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeOxpSafProvider::class.java)
            .create(info)
            .get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(
                    arrayOf<Any?>(
                        "massive_build.oxp",
                        DeviceTierDefaults.CONSTRAINED.oxpReadLimits.maxTotalUncompressedBytes + 1L,
                    ),
                )
            }
        }
        val oversizedUri = "content://$authority/massive_build.oxp".toUri()
        val fakeSession = FakeUiImportSession(selfId = UUID.randomUUID(), pricePerAsset = 0)

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(oversizedUri)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OxpImportWizardDialog(
                        importSession = fakeSession,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("oxp_import_pick_file_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                composeRule.onNodeWithTag("oxp_import_load_error").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("oxp_import_load_error")
            .assertTextContains("16 MB", substring = true)
        assertEquals(0, provider.openFileCount)
    }

    @Test
    fun importFilePickerStreamsValidOxpArchiveDirectly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val archive = OxpArchive(
            name = "Streamed_Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    position = Vec3(0f, 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                ),
            ),
            assets = emptyMap(),
        )
        val tempFile = File.createTempFile("streamed_oxp_", ".oxp", app.cacheDir)
        try {
            tempFile.writeBytes(OxpArchiveCodec.writeToBytes(archive))
            val authority = "app.linkpoint.test.oxp.streamed"
            val info = ProviderInfo().apply { this.authority = authority }
            val provider = Robolectric.buildContentProvider(FakeOxpSafProvider::class.java)
                .create(info)
                .get()
            provider.queryBehavior = {
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                    addRow(arrayOf<Any?>("streamed_build.oxp", tempFile.length()))
                }
            }
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val uri = "content://$authority/streamed_build.oxp".toUri()
            val fakeSession = FakeUiImportSession(selfId = selfId, pricePerAsset = 0)

            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(uri)) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OxpImportWizardDialog(
                            importSession = fakeSession,
                            rlvaAllowsRez = true,
                            onDismiss = {},
                            deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
                        )
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("oxp_import_pick_file_button").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                runCatching {
                    composeRule.onNodeWithTag("oxp_import_archive_name").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            val _ = composeRule.onNodeWithTag("oxp_import_archive_name")
                .assertTextContains("streamed_build.oxp")
            assertEquals(1, provider.openFileCount)
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun viewerHostTrimMemoryEmitsMonotonicOxpBackupTrimEvent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialSeq = host.oxpBackupTrimEvent.value.sequence

        host.trimMemory(MemoryTrimTier.NORMAL)
        assertEquals(initialSeq + 1L, host.oxpBackupTrimEvent.value.sequence)
        assertEquals(MemoryTrimTier.NORMAL, host.oxpBackupTrimEvent.value.tier)

        host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(initialSeq + 2L, host.oxpBackupTrimEvent.value.sequence)
        assertEquals(MemoryTrimTier.AGGRESSIVE, host.oxpBackupTrimEvent.value.tier)
    }

    class FakeOxpSafProvider : ContentProvider() {
        var queryBehavior: () -> Cursor? = { null }
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }
        var openFileCount: Int = 0

        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = queryBehavior()

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            openFileCount++
            return openFileBehavior(uri, mode)
        }

        override fun getType(uri: Uri): String = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private fun fakePickerRegistryOwner(uriToReturn: Uri): ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                val _ = dispatchResult(requestCode, uriToReturn)
            }
        }
    }

    private class FakeUiExportSession(
        override val selfId: UUID?,
        override val scene: SceneStore,
        properties: Map<UUID, ObjectInspectInfo> = emptyMap(),
        taskInventories: Map<UUID, List<TaskInventoryItem>> = emptyMap(),
        private val taskAssetBytes: Map<UUID, ByteArray> = emptyMap(),
    ) : OxpExportSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val gridPlatform = GridPlatform.SECOND_LIFE
        override val gridName = "Second Life"
        override val objectProperties = MutableStateFlow(properties)
        override val taskInventories = MutableStateFlow(taskInventories)
        override val taskInventoryStates = MutableStateFlow(
            taskInventories.mapValues { (_, items) -> TaskInventoryLoadState.Loaded(items) as TaskInventoryLoadState },
        )
        override val inventory = MutableStateFlow(InventoryState())

        override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) = Unit
        override fun requestTaskInventory(localId: Long) = Unit
        override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? = null
        override suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray? = null
        override suspend fun fetchTaskAssetBytes(
            taskId: UUID,
            itemId: UUID,
            assetType: Int,
            ownerId: UUID?,
            assetId: UUID?,
        ): ByteArray? = taskAssetBytes[itemId]
    }

    private class FakeUiImportSession(
        override val selfId: UUID,
        private val pricePerAsset: Int,
    ) : OxpImportSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow<ParcelInfo?>(
            ParcelInfo(
                localId = 1,
                name = "Sandbox Island",
                description = "",
                ownerId = selfId,
                groupId = null,
                ownerIsGroup = false,
                areaSqm = 4096,
                musicUrl = "",
                mediaUrl = "",
                parcelFlags = ParcelFlags.CREATE_OBJECTS,
                maxPrims = 436,
                totalPrims = 24,
            ),
        )
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val activeGroupId = MutableStateFlow<UUID?>(null)
        override val groups = MutableStateFlow<List<GroupInfo>>(emptyList())
        override val rlvaAllowsRez = true
        override val scene = SceneStore()

        var quoteCallCount = 0
        var uploadCallCount = 0
        val linkedCalls = mutableListOf<List<Long>>()
        private var nextLocalId = 7000L

        private fun makeQuote(name: String, type: Int): AssetUploadQuote {
            quoteCallCount++
            return AssetUploadQuote(
                assetType = "asset",
                inventoryType = "asset",
                assetTypeCode = type,
                invTypeCode = type,
                folderId = UUID.randomUUID(),
                name = name,
                description = "",
                nextOwnerMask = 581632,
                uploaderUrl = "https://sim.example/upload/${UUID.randomUUID()}",
                uploadPrice = pricePerAsset,
            )
        }

        private fun makeResult(): UploadedAssetResult {
            uploadCallCount++
            return UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun requestTextureUploadQuote(name: String, description: String) = makeQuote(name, OxpArchiveCodec.ASSET_TYPE_TEXTURE)
        override suspend fun requestMaterialUploadQuote(name: String, description: String) = makeQuote(name, OxpArchiveCodec.ASSET_TYPE_MATERIAL)
        override suspend fun requestSoundUploadQuote(name: String, description: String) = makeQuote(name, OxpArchiveCodec.ASSET_TYPE_SOUND)
        override suspend fun requestAnimationUploadQuote(name: String, description: String) = makeQuote(name, OxpArchiveCodec.ASSET_TYPE_ANIMATION)
        override suspend fun requestNotecardUploadQuote(name: String, description: String) = makeQuote(name, OxpArchiveCodec.ASSET_TYPE_NOTECARD)
        override suspend fun requestScriptUploadQuote(name: String, description: String) = makeQuote(name, OxpArchiveCodec.ASSET_TYPE_LSL_TEXT)

        override suspend fun uploadTexture(name: String, imageBytes: ByteArray, description: String, quote: AssetUploadQuote?) = makeResult()
        override suspend fun uploadMaterialAsset(name: String, gltfMaterialBytes: ByteArray, description: String, quote: AssetUploadQuote?) = makeResult()
        override suspend fun uploadSoundAsset(name: String, soundBytes: ByteArray, description: String, quote: AssetUploadQuote?) = makeResult()
        override suspend fun uploadAnimationAsset(name: String, animBytes: ByteArray, description: String, quote: AssetUploadQuote?) = makeResult()
        override suspend fun uploadNotecardAsset(name: String, notecardBytes: ByteArray, description: String, quote: AssetUploadQuote?) = makeResult()
        override suspend fun uploadScriptAsset(name: String, scriptBytes: ByteArray, description: String, quote: AssetUploadQuote?) = makeResult()

        override fun rezPrim(preset: PrimPreset): Boolean {
            val id = nextLocalId++
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = id,
                            fullId = UUID.randomUUID(),
                            position = Vec3(128f, 128f, 25f),
                        ),
                    ),
                ),
            )
            return true
        }

        override fun updateObjectShape(localId: Long, params: PrimParams) = Unit
        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) = Unit
        override fun renameObject(localId: Long, name: String, description: String) = Unit
        override fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean) = Unit
        override fun updateObjectLight(localId: Long, params: LightParams?) = Unit
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = Unit
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = Unit
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = Unit
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = Unit
        override suspend fun commitFaceMaterialEdit(objectId: UUID, side: Int, material: GltfMaterial) = true
        override fun copyInventoryToTask(localId: Long, item: InventoryItem) = Unit
        override fun linkObjects(localIds: List<Long>) {
            linkedCalls.add(localIds)
        }
    }
}
