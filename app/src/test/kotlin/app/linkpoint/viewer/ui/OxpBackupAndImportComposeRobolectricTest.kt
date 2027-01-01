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
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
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
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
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
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class OxpBackupAndImportComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

        val folderId = UUID.randomUUID()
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
            inventoryState = InventoryState(
                items = mapOf(
                    folderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = "LightController.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            description = "",
                            assetId = scriptAssetId,
                            creatorId = selfId,
                            ownerId = selfId,
                            ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ),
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
        val _ = composeRule.onNodeWithTag("oxp_backup_summary_counts")
            .assertIsDisplayed()
            .assertTextContains("1/1 prim · 0/0 assets · 1/1 content item permitted")
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            captured.size() > 0
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_backup_outcome_banner")
            .assertIsDisplayed()
            .assertTextContains("Saved 1 prim, 1 asset, and 1 content item to .oxp archive.")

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
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_backup_deny_not_creator))
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button").assertIsNotEnabled()
    }

    @Test
    fun backupDialogSurfacesTaskInventoryLoadFailureWarning() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()

        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 203L,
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
                    name = "Scripted Turret",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
            taskInventoryStatesOverride = mapOf(
                rootFullId to TaskInventoryLoadState.Failed("Simulator denied inventory"),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 203L,
                    fallbackName = "Scripted Turret",
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_backup_permission_badge")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_backup_badge_partial))
        val _ = composeRule.onNodeWithTag("oxp_backup_inventory_warning_banner")
            .assertIsDisplayed()
            .assertTextContains("Scripted Turret", substring = true)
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
                soundId to OxpBundledAsset(soundId, OxpArchiveCodec.ASSET_TYPE_SOUND, "Chime.ogg", bytes = minimalValidOggVorbisBytes()),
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
    fun importDialogShowsLegacyCoordinateRecoveryToggleAndComposesChildTransform() {
        val selfId = UUID.randomUUID()
        val rootRot = Quat.aroundZ((Math.PI / 2.0).toFloat())
        val legacyArchive = OxpArchive(
            name = "Legacy_Linkpoint_Build",
            client = OxpArchiveCodec.DEFAULT_CLIENT_NAME,
            coordinateSpace = null,
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    position = Vec3(128f, 128f, 30f),
                    rotation = rootRot,
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                ),
                OxpPrim(
                    linkNumber = 2,
                    isRoot = false,
                    name = "Child",
                    position = Vec3(2f, 0f, 1f),
                    rotation = Quat.IDENTITY,
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                ),
            ),
        )

        val fakeSession = FakeUiImportSession(selfId = selfId, pricePerAsset = 0)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = legacyArchive,
                    initialFileName = "Legacy_Linkpoint_Build.oxp",
                    rezObjectTimeoutMs = 2_000L,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_legacy_coords_banner")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_import_legacy_coords_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOn()

        // Toggle off and back on to verify user control.
        val _ = composeRule.onNodeWithTag("oxp_import_legacy_coords_toggle")
            .performClick()
            .assertIsOff()
            .performClick()
            .assertIsOn()

        val _ = composeRule.onNodeWithTag("oxp_import_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fakeSession.linkedCalls.isNotEmpty()
        }
        composeRule.waitForIdle()

        val linkedIds = fakeSession.linkedCalls.first()
        assertEquals(2, linkedIds.size)
        val rootPos = fakeSession.recordedPositions.getValue(linkedIds[0])
        val childPos = fakeSession.recordedPositions.getValue(linkedIds[1])
        val expectedChildPos = rootPos + rootRot.rotate(Vec3(2f, 0f, 1f))
        assertTrue((childPos - expectedChildPos).length() <= 0.01f)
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

    private fun measureOxpImportQuotePeakConcurrency(tierDefaults: DeviceTierDefaults): Int {
        val selfId = UUID.randomUUID()
        val assetIds = List(6) { UUID.randomUUID() }
        val archive = OxpArchive(
            name = "Concurrency_Import_${tierDefaults.tier}",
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
            assets = assetIds.associateWith { id ->
                OxpBundledAsset(
                    assetId = id,
                    assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                    bytes = byteArrayOf(1, 2, 3, 4),
                )
            },
        )
        val inFlight = AtomicInteger(0)
        val maxObserved = AtomicInteger(0)
        val completed = AtomicInteger(0)
        val fakeSession = FakeUiImportSession(
            selfId = selfId,
            pricePerAsset = 10,
            onQuoteRequest = {
                val current = inFlight.incrementAndGet()
                val _ = maxObserved.accumulateAndGet(current, ::maxOf)
                try {
                    delay(40L)
                    10
                } finally {
                    val _ = inFlight.decrementAndGet()
                    val _ = completed.incrementAndGet()
                }
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = archive,
                    initialFileName = "Concurrency.oxp",
                    deviceTierDefaults = tierDefaults,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) { completed.get() == assetIds.size }
        composeRule.waitForIdle()
        return maxObserved.get()
    }

    @Test
    fun oxpImportQuoteCapsAssetBatchConcurrencyAtTwoOnConstrainedTier() {
        assertEquals(2, measureOxpImportQuotePeakConcurrency(DeviceTierDefaults.CONSTRAINED))
    }

    @Test
    fun oxpImportQuoteUsesFourParallelAssetBatchRequestsOnStandardTier() {
        assertEquals(4, measureOxpImportQuotePeakConcurrency(DeviceTierDefaults.STANDARD))
    }

    private fun measureOxpExportPeakConcurrencies(tierDefaults: DeviceTierDefaults): Pair<Int, Int> {
        val selfId = UUID.randomUUID()
        val scene = SceneStore()
        val rootLocalId = 200L
        val rootFullId = UUID.randomUUID()
        val primIds = (0 until 6).map { index ->
            val localId = rootLocalId + index
            val fullId = if (index == 0) rootFullId else UUID.randomUUID()
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = localId,
                            fullId = fullId,
                            parent = if (index == 0) 0L else rootLocalId,
                            position = Vec3(128f + index, 128f, 25f),
                            scale = Vec3(1f, 1f, 1f),
                        ),
                    ),
                ),
            )
            localId to fullId
        }

        val properties = primIds.associate { (localId, fullId) ->
            fullId to ObjectInspectInfo(
                objectId = fullId,
                name = "Prim_$localId",
                creatorId = selfId,
                ownerId = selfId,
                baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
            )
        }
        val folderId = UUID.randomUUID()
        val scriptItemsByPrim = primIds.associate { (localId, fullId) ->
            val itemId = UUID.randomUUID()
            val assetId = UUID.randomUUID()
            fullId to listOf(
                TaskInventoryItem(
                    itemId = itemId,
                    parentId = fullId,
                    name = "Script_$localId.lsl",
                    description = "",
                    assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    invType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    assetId = assetId,
                ),
            )
        }
        val inventoryState = InventoryState(
            items = mapOf(
                folderId to scriptItemsByPrim.values.flatten().map { item ->
                    InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = folderId,
                        name = item.name,
                        assetType = item.assetType,
                        invType = item.invType,
                        description = item.description,
                        assetId = item.assetId ?: item.itemId,
                        creatorId = selfId,
                        ownerId = selfId,
                        ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    )
                },
            ),
        )
        val taskAssetBytes = scriptItemsByPrim.values.flatten().associate { item ->
            item.itemId to "default { state_entry() {} }".toByteArray()
        }

        val metadataInFlight = AtomicInteger(0)
        val maxMetadataObserved = AtomicInteger(0)
        val assetInFlight = AtomicInteger(0)
        val maxAssetObserved = AtomicInteger(0)
        val fullIdByLocalId = primIds.toMap()
        val pendingTaskInventoryLocalIds = java.util.concurrent.ConcurrentLinkedQueue<Long>()

        lateinit var fakeSession: FakeUiExportSession
        fakeSession = FakeUiExportSession(
            selfId = selfId,
            scene = scene,
            properties = properties,
            taskInventories = emptyMap(),
            taskInventoryStatesOverride = emptyMap(),
            inventoryState = inventoryState,
            taskAssetBytes = taskAssetBytes,
            onRequestTaskInventory = { localId ->
                val current = metadataInFlight.incrementAndGet()
                val _ = maxMetadataObserved.accumulateAndGet(current, ::maxOf)
                val _ = pendingTaskInventoryLocalIds.add(localId)
            },
            onFetchTaskAssetBytes = {
                val current = assetInFlight.incrementAndGet()
                val _ = maxAssetObserved.accumulateAndGet(current, ::maxOf)
                try {
                    delay(60L)
                } finally {
                    val _ = assetInFlight.decrementAndGet()
                }
            },
        )

        val sink = ByteArrayOutputStream()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = rootLocalId,
                    fallbackName = "Linkset",
                    onDismiss = {},
                    deviceTierDefaults = tierDefaults,
                    exportSinkOverride = { sink },
                )
            }
        }

        // Drain bounded task-inventory metadata batches deterministically without racing metadataTimeoutMs.
        var completedMetadata = 0
        var ticks = 0
        while (completedMetadata < primIds.size && ticks < 50) {
            composeRule.mainClock.advanceTimeBy(10L)
            composeRule.waitForIdle()
            val batch = mutableListOf<Long>()
            while (true) {
                val next = pendingTaskInventoryLocalIds.poll() ?: break
                batch += next
            }
            if (batch.isNotEmpty()) {
                val nextInventories = fakeSession.taskInventories.value.toMutableMap()
                val nextStates = fakeSession.taskInventoryStates.value.toMutableMap()
                for (localId in batch) {
                    val fullId = fullIdByLocalId.getValue(localId)
                    val items = scriptItemsByPrim[fullId].orEmpty()
                    nextInventories[fullId] = items
                    nextStates[fullId] = TaskInventoryLoadState.Loaded(items)
                    val _ = metadataInFlight.decrementAndGet()
                    completedMetadata++
                }
                fakeSession.taskInventories.value = nextInventories
                fakeSession.taskInventoryStates.value = nextStates
            }
            ticks++
        }
        assertEquals(primIds.size, completedMetadata)
        composeRule.mainClock.autoAdvance = true

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("oxp_backup_export_button").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("oxp_backup_outcome_banner").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        return maxMetadataObserved.get() to maxAssetObserved.get()
    }

    @Test
    fun objectBackupExportCapsMetadataAndAssetBatchConcurrencyAtTwoOnConstrainedTier() {
        assertEquals(2 to 2, measureOxpExportPeakConcurrencies(DeviceTierDefaults.CONSTRAINED))
    }

    @Test
    fun objectBackupExportUsesFourParallelMetadataAndAssetBatchesOnStandardTier() {
        assertEquals(4 to 4, measureOxpExportPeakConcurrencies(DeviceTierDefaults.STANDARD))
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

    @Test
    fun loadOxpArchiveFromUriLoadsValidArchiveWithinByteLimit() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val archive = OxpArchive(
            name = "BoundedBuild",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Bounded Root",
                ),
            ),
        )
        val file = File(app.cacheDir, "bounded-valid-${UUID.randomUUID()}.oxp")
        try {
            file.outputStream().use { out ->
                val _ = OxpArchiveCodec.write(archive, out)
            }
            val result = loadOxpArchiveFromUri(
                context = app,
                uri = Uri.fromFile(file),
            )
            assertTrue(result is OxpUriLoadResult.Success)
            val success = result as OxpUriLoadResult.Success
            assertEquals("BoundedBuild", success.archive.name)
            assertEquals(1, success.archive.linkset.size)
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun loadOxpArchiveFromUriRejectsFileExceedingByteLimit() = runTest {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val file = File(app.cacheDir, "bounded-oversized-${UUID.randomUUID()}.oxp")
        try {
            file.writeBytes(ByteArray(2048) { 0x5A })
            val result = loadOxpArchiveFromUri(
                context = app,
                uri = Uri.fromFile(file),
                maxBytes = 512L,
            )
            assertTrue(result is OxpUriLoadResult.Error)
            val error = result as OxpUriLoadResult.Error
            assertEquals(
                app.getString(
                    R.string.world_oxp_import_load_error,
                    app.getString(R.string.world_oxp_import_error_too_large, 1L),
                ),
                error.message,
            )
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun importDialogRejectsOversizedFileWithoutOomAndShowsLoadError() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val authority = "app.linkpoint.test.oxp.oversized.default"
        val _ = Robolectric.buildContentProvider(OversizedOxpContentProvider::class.java)
            .create(authority)
        val oversizedUri = Uri.parse("content://$authority/huge.oxp")

        val fakeRegistryOwner = fakePickerRegistryOwner(oversizedUri)

        val fakeSession = FakeUiImportSession(selfId = selfId, pricePerAsset = 10)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                    OxpImportWizardDialog(
                        importSession = fakeSession,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_pick_file_button")
            .assertIsDisplayed()
            .performClick()

        val resolvedMaxBytes = LocalGridRuntime.resolveDeviceTierDefaults(app)
            .oxpReadLimits
            .maxTotalUncompressedBytes
        val expectedMaxMb = (resolvedMaxBytes / (1024L * 1024L)).coerceAtLeast(1L)
        val expectedDetail = app.getString(R.string.world_oxp_import_error_too_large, expectedMaxMb)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("oxp_import_load_error").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("oxp_import_load_error")
            .assertIsDisplayed()
            .assertTextContains(expectedDetail, substring = true)
        val _ = composeRule.onNodeWithTag("oxp_import_rez_button").assertIsNotEnabled()
    }

    @Test
    fun backupDialogCatchesExportStreamIOExceptionAndSecurityExceptionAndReenablesDismissal() {
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 303L,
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
                    name = "Storage Failure Box",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
            taskInventories = mapOf(rootFullId to emptyList()),
        )

        var attempt = 0
        var dismissed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 303L,
                    fallbackName = "Storage Failure Box",
                    onDismiss = { dismissed = true },
                    exportSinkOverride = {
                        attempt++
                        if (attempt == 1) {
                            object : OutputStream() {
                                override fun write(b: Int): Unit = throw IOException("No space left on device")

                                override fun write(b: ByteArray, off: Int, len: Int): Unit = throw IOException("No space left on device")
                            }
                        } else {
                            throw SecurityException("SAF write permission revoked")
                        }
                    },
                )
            }
        }

        composeRule.waitForIdle()
        // Attempt 1: IOException during OutputStream.write
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button")
            .assertIsEnabled()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("oxp_backup_write_error").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("oxp_backup_close_button").assertIsDisplayed().assertIsEnabled()

        // Attempt 2: SecurityException during openStream
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button")
            .assertIsEnabled()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            attempt >= 2 &&
                runCatching {
                    val _ = composeRule.onNodeWithTag("oxp_backup_write_error").assertIsDisplayed()
                    true
                }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("oxp_backup_close_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        assertTrue("Dialog dismissal must be re-enabled after stream failure", dismissed)
    }

    @Test
    fun importDialogCancelsSlowManualQuoteOnToggleChangeAndIgnoresStaleResult() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val texId = UUID.randomUUID()
        val scriptId = UUID.randomUUID()

        val archive = OxpArchive(
            name = "ToggleRaceArchive",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root",
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                    contents = listOf(
                        OxpInventoryItem(
                            itemId = UUID.randomUUID(),
                            assetId = scriptId,
                            name = "Main.lsl",
                            assetType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                            invType = OxpArchiveCodec.ASSET_TYPE_LSL_TEXT,
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                texId to OxpBundledAsset(texId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "stone.j2c", bytes = byteArrayOf(1, 2)),
                scriptId to OxpBundledAsset(scriptId, OxpArchiveCodec.ASSET_TYPE_LSL_TEXT, "Main.lsl", bytes = "default{}".toByteArray()),
            ),
        )

        val slowQuoteGate = CompletableDeferred<Unit>()
        var slowQuoteStarted = false
        val fakeSession = FakeUiImportSession(
            selfId = selfId,
            pricePerAsset = 10,
            onQuoteRequest = { callIndex ->
                // Initial quote runs calls 1..2 (tex + script = 20 L$).
                // Manual refresh triggers call 3 which blocks on slowQuoteGate with a stale 500 L$ price.
                if (callIndex == 3) {
                    slowQuoteStarted = true
                    slowQuoteGate.await()
                    500
                } else {
                    10
                }
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = archive,
                    initialFileName = "ToggleRaceArchive.oxp",
                    rezObjectTimeoutMs = 2_000L,
                )
            }
        }

        // Wait for initial automatic quote (2 assets * 10 L$ = 20 L$).
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fakeSession.quoteCallCount >= 2
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_estimated_fee_value")
            .assertTextContains(app.getString(R.string.world_oxp_import_estimated_fee_value, 20))

        // Scroll the cross-grid section into view while idle (before CrystalLoader animates).
        val _ = composeRule.onNodeWithTag("oxp_import_refresh_quote_button")
            .performScrollTo()
            .assertIsEnabled()

        // Disable autoAdvance only while the in-flight slow quote renders CrystalLoader.
        composeRule.mainClock.autoAdvance = false
        try {
            val _ = composeRule.onNodeWithTag("oxp_import_refresh_quote_button").performClick()
            composeRule.mainClock.advanceTimeByFrame()
            assertTrue("Expected slow manual quote to start", slowQuoteStarted)

            // Toggle restoreScriptsAndNotecards off while manual refresh is in flight.
            // This must cancel the slow manual quote and re-quote only the texture (10 L$).
            val _ = composeRule.onNodeWithTag("oxp_import_restore_scripts_toggle").performClick()
            composeRule.mainClock.advanceTimeByFrame()

            // Release the slow quote gate so any uncancelled coroutine would attempt to overwrite quoteSummary.
            val _ = slowQuoteGate.complete(Unit)
            composeRule.mainClock.advanceTimeByFrame()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("oxp_import_estimated_fee_value")
                    .assertTextContains(app.getString(R.string.world_oxp_import_estimated_fee_value, 10))
                true
            }.getOrDefault(false)
        }
        composeRule.waitForIdle()

        // Stale 500 L$ quote must NOT overwrite quoteSummary or trigger unconfirmed upload.
        val _ = composeRule.onNodeWithTag("oxp_import_estimated_fee_value")
            .assertTextContains(app.getString(R.string.world_oxp_import_estimated_fee_value, 10))
        assertEquals(0, fakeSession.uploadCallCount)
    }

    @Test
    fun oxpPreflightBlockerMessageFormatsLinksetDistanceExceeded() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rendered = ""
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                rendered = oxpPreflightBlockerMessage(
                    app.linkpoint.core.scene.StudioPlanPreflightBlocker.LinksetDistanceExceeded(
                        maxDistanceMeters = 60.5f,
                        maxAllowedMeters = 54f,
                    ),
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(
            context.getString(R.string.world_build_rez_studio_plan_blocker_linkset_distance, 60.5f, 54f),
            rendered,
        )
    }

    @Test
    fun importWizardDisplaysOutcomeWarningsWhenRenderMaterialsUnavailable() {
        val selfId = UUID.randomUUID()
        val normTexId = UUID.randomUUID()
        val legacyMatId = UUID.randomUUID()
        val archive = OxpArchive(
            name = "Legacy_Warning_Build",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Root Prim",
                    position = Vec3(0f, 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = FaceAppearance.BLANK_ID,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                            materialId = legacyMatId,
                        ),
                        faces = emptyMap(),
                    ),
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                ),
            ),
            assets = mapOf(
                normTexId to OxpBundledAsset(
                    assetId = normTexId,
                    assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                    name = "NormalMap",
                    extension = "j2c",
                    bytes = byteArrayOf(1, 2, 3),
                ),
            ),
            legacyMaterials = mapOf(
                legacyMatId to LegacyMaterial(
                    diffuseAlphaMode = LegacyAlphaMode.MASK,
                    alphaMaskCutoff = 128,
                    normMap = normTexId,
                ),
            ),
        )
        val fakeSession = FakeUiImportSession(
            selfId = selfId,
            pricePerAsset = 10,
            supportsLegacyMaterials = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = archive,
                    initialFileName = "Legacy_Warning_Build.oxp",
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_rez_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("oxp_import_outcome_warnings").assertExists()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("oxp_import_outcome_warnings")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("RenderMaterials", substring = true)
        assertEquals(0, fakeSession.uploadCallCount)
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

    class OversizedOxpContentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            addRow(arrayOf<Any>("huge.oxp", OxpArchiveCodec.MAX_TOTAL_UNCOMPRESSED_BYTES + 1L))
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
        taskInventoryStatesOverride: Map<UUID, TaskInventoryLoadState>? = null,
        inventoryState: InventoryState = InventoryState(),
        private val taskAssetBytes: Map<UUID, ByteArray> = emptyMap(),
        private val onRequestTaskInventory: ((localId: Long) -> Unit)? = null,
        private val onFetchTaskAssetBytes: (suspend (itemId: UUID) -> Unit)? = null,
    ) : OxpExportSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val gridPlatform = GridPlatform.SECOND_LIFE
        override val gridName = "Second Life"
        override val objectProperties = MutableStateFlow(properties)
        override val taskInventories = MutableStateFlow(taskInventories)
        override val taskInventoryStates = MutableStateFlow(
            taskInventoryStatesOverride
                ?: taskInventories.mapValues { (_, items) -> TaskInventoryLoadState.Loaded(items) as TaskInventoryLoadState },
        )
        override val inventory = MutableStateFlow(inventoryState)

        override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) = Unit
        override fun requestTaskInventory(localId: Long) {
            onRequestTaskInventory?.invoke(localId)
        }
        override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? = null
        override suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray? = null
        override suspend fun fetchTaskAssetBytes(
            taskId: UUID,
            itemId: UUID,
            assetType: Int,
            ownerId: UUID?,
            assetId: UUID?,
        ): ByteArray? {
            onFetchTaskAssetBytes?.invoke(itemId)
            return taskAssetBytes[itemId]
        }
    }

    private class FakeUiImportSession(
        override val selfId: UUID,
        private val pricePerAsset: Int,
        private val onQuoteRequest: (suspend (callIndex: Int) -> Int)? = null,
        override val supportsLegacyMaterials: Boolean = true,
        private val commitLegacyMaterialsResult: Boolean = true,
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
        override val inventory = MutableStateFlow(InventoryState())
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        var quoteCallCount = 0
        var uploadCallCount = 0
        val linkedCalls = mutableListOf<List<Long>>()
        val recordedPositions = LinkedHashMap<Long, Vec3>()
        private var nextLocalId = 7000L

        private suspend fun makeQuote(name: String, type: Int): AssetUploadQuote {
            val callIndex = ++quoteCallCount
            val price = onQuoteRequest?.invoke(callIndex) ?: pricePerAsset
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
                uploadPrice = price,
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

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
            val id = nextLocalId++
            val target = agentPosition.value ?: Vec3(128f, 128f, 25f)
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = id,
                            fullId = UUID.randomUUID(),
                            position = target,
                            updateFlags = addFlags,
                            params = PrimParams(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                        ),
                    ),
                ),
            )
            scene.updateObjectLocal(id) {
                it.copy(
                    ownerId = selfId,
                    updateFlags = it.updateFlags or addFlags,
                    params = it.params.copy(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                )
            }
            return target
        }

        override fun inspectObject(localId: Long) = Unit
        override fun deselectObject(localId: Long) = Unit
        override fun updateObjectShape(localId: Long, params: PrimParams) = Unit
        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {
            if (position != null) recordedPositions[localId] = position
        }
        override fun renameObject(localId: Long, name: String, description: String) = Unit
        override fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean) = Unit
        override fun updateObjectClickAction(localId: Long, clickAction: Int) = Unit
        override fun updateObjectSculpt(localId: Long, sculpt: SculptInfo?) = Unit
        override fun updateObjectLight(localId: Long, params: LightParams?) = Unit
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) = Unit
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) = Unit
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) = Unit
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) = Unit
        override suspend fun commitLegacyFaceMaterials(
            localId: Long,
            faceIndices: Collection<Int>,
            material: LegacyMaterial?,
        ): Boolean = commitLegacyMaterialsResult
        override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = true
        override suspend fun flushMaterialUpdates(): Boolean = true
        override fun copyInventoryToTask(localId: Long, item: InventoryItem) = Unit
        override fun linkObjects(localIds: List<Long>) {
            linkedCalls.add(localIds)
        }
    }

    private fun minimalValidOggVorbisBytes(sampleRate: Int = 44_100, totalSamples: Long = 44_100L): ByteArray {
        val bytes = ByteArray(27 + 1 + 30)
        // OggS capture pattern
        bytes[0] = 'O'.code.toByte()
        bytes[1] = 'g'.code.toByte()
        bytes[2] = 'g'.code.toByte()
        bytes[3] = 'S'.code.toByte()
        // Granule position (little-endian 64-bit at offset 6)
        for (i in 0..7) {
            bytes[6 + i] = ((totalSamples ushr (i * 8)) and 0xFF).toByte()
        }
        // 1 segment of length 30
        bytes[26] = 1
        bytes[27] = 30
        // Vorbis identification header at offset 28
        val bodyAt = 28
        bytes[bodyAt] = 1
        "vorbis".toByteArray(Charsets.ISO_8859_1).copyInto(bytes, destinationOffset = bodyAt + 1)
        bytes[bodyAt + 11] = 1 // channels
        for (i in 0..3) {
            bytes[bodyAt + 12 + i] = ((sampleRate ushr (i * 8)) and 0xFF).toByte()
        }
        return bytes
    }
}
