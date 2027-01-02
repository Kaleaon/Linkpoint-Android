package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.offlineBuildStudio
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.security.KeyStoreException
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@RunWith(RobolectricTestRunner::class)
class OfflineStudioOutboxQueueComposeRobolectricTest {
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
        host.offlineBuildStudio.state.replaceSceneObjects(
            prims = emptyList(),
            clearHistory = true,
            notifyMutation = false,
        )
    }

    @Test
    fun offlineBuildStudioQueuesFromToolbarUpdatesHubOutboxBadgeAndStagesPfs() {
        val alice = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident", lastLoginMs = 200L)
        val _ = host.prefs.upsertSavedAccount(alice)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")

        val created = host.offlineBuildStudio.state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val (localTexture, _) = host.studioLocalAssetStore.register(
            displayName = "BrickWall",
            width = 2,
            height = 2,
            rgbaBottomUp = ByteArray(16) { 0x7F.toByte() },
            hasAlpha = false,
        )
        val _ = host.offlineBuildStudio.state.updateFaceAppearance(created.localId, 0) {
            it.copy(textureId = localTexture.id)
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = Grid.AGNI.key,
                    currentResidentName = "Alice Resident",
                    onConnectAndTeleport = { _, _ -> },
                    initialTab = OfflineHubTab.BUILD_STUDIO,
                )
            }
        }

        val queueBtn = composeRule.onNodeWithTag("offline_build_queue_outbox_button")
        val _ = queueBtn.performScrollTo()
        val _ = queueBtn.assertIsDisplayed()
        val _ = queueBtn.assertIsEnabled()
        val _ = queueBtn.assertHeightIsAtLeast(48.dp)
        val _ = queueBtn.performClick()

        val _ = composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertIsDisplayed()
        val nameInput = composeRule.onNodeWithTag("offline_studio_outbox_project_name_input")
        nameInput.performTextClearance()
        nameInput.performTextInput("Sky Platform")

        val regionInput = composeRule.onNodeWithTag("offline_studio_outbox_target_region_input")
        regionInput.performTextInput("Ahern")

        val skipChip = composeRule.onNodeWithTag("offline_studio_outbox_conflict_skip_conflicts")
        val _ = skipChip.assertHeightIsAtLeast(48.dp)
        val _ = skipChip.performClick()

        val inPlaceSwitch = composeRule.onNodeWithTag("offline_studio_outbox_allow_in_place_updates_switch")
        val _ = inPlaceSwitch.performScrollTo()
        val _ = inPlaceSwitch.assertIsDisplayed()
        val _ = inPlaceSwitch.performClick()

        val confirmBtn = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button")
        val _ = confirmBtn.assertHeightIsAtLeast(48.dp)
        val _ = confirmBtn.performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_build_status_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_build_status_banner")
            .performScrollTo()
            .assertTextContains("Sky Platform", substring = true)

        val items = host.offlineOutboxStore.loadItems(aliceScope)
        assertEquals(1, items.size)
        val payload = items.single().payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("Sky Platform", payload.projectName)
        assertEquals("Ahern", payload.targetRegionName)
        assertTrue(payload.uploadBundledAssets)
        assertTrue(payload.allowInPlaceUpdates)
        assertNull(
            "Offline queueing must never pre-approve upload fees",
            payload.approvedUploadFeeLinden,
        )
        assertEquals(StudioBuildConflictResolution.SKIP_CONFLICTS, payload.conflictResolution)

        val stagedFile = File(payload.pfsFilePath)
        assertTrue("Staged .pfs file must exist on disk", stagedFile.isFile)
        val parsed = stagedFile.inputStream().use { PrimforgeProjectCodec.read(it) }
        assertEquals(1, parsed.project.prims.size)
        assertTrue(
            "Referenced local texture must be bundled in staged .pfs",
            localTexture.id in parsed.project.assets,
        )

        val outboxTab = composeRule.onNodeWithTag("offline_hub_tab_outbox")
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = outboxTab.assertTextContains("1", substring = true)
                true
            }.getOrDefault(false)
        }
        val _ = outboxTab.performClick()
        val _ = composeRule.onNodeWithTag("offline_hub_outbox_tab").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_outbox_item_${items.single().id}").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_outbox_item_${items.single().id}").assertIsDisplayed()
    }

    @Test
    fun offlineBuildStudioQueuesFromCreateTab() {
        val alice = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident", lastLoginMs = 200L)
        val _ = host.prefs.upsertSavedAccount(alice)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")

        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.SPHERE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_tab_create").performScrollTo().performClick()
        val createQueueChip = composeRule.onNodeWithTag("build_queue_offline_outbox")
        val _ = createQueueChip.performScrollTo()
        val _ = createQueueChip.assertIsDisplayed()
        val _ = createQueueChip.assertIsEnabled()
        val _ = createQueueChip.assertHeightIsAtLeast(48.dp)
        val _ = createQueueChip.performClick()

        val _ = composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.offlineOutboxStore.loadItems(aliceScope).size == 1
        }
        val payload = host.offlineOutboxStore.loadItems(aliceScope).single().payload
            as OfflineOutboxPayload.DeferredStudioBuildSync
        assertTrue(File(payload.pfsFilePath).isFile)
        assertNull(payload.approvedUploadFeeLinden)
    }

    @Test
    fun offlineBuildStudioDisablesQueueAndShowsNoticeWhenNoAccountSelected() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = null,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_outbox_no_account_notice")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button")
            .performScrollTo()
            .assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("offline_build_tab_create").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_queue_offline_outbox")
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun offlineBuildStudioShowsErrorWhenSceneIsEmpty() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val state = OfflineBuildStudioState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_build_status_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(
                app.getString(R.string.offline_build_outbox_error_empty_scene),
                substring = true,
            )
        assertTrue(host.offlineOutboxStore.loadItems(aliceScope).isEmpty())
    }

    @Test
    fun offlineBuildStudioDeletesStagedPfsAndShowsErrorWhenOutboxRejects() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val brokenDir = Files.createTempDirectory("broken_outbox_store").toFile()
        val failingStore = OfflineOutboxStore(
            rootDir = brokenDir,
            keyProvider = { throw KeyStoreException("Keystore unavailable") },
        )
        val stagedRoot = File(app.filesDir, "offline_outbox_builds")
        val _ = stagedRoot.deleteRecursively()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                    outboxStore = failingStore,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button")
            .performScrollTo()
            .performClick()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_build_status_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_build_status_banner")
            .performScrollTo()
            .assertTextContains(
                app.getString(R.string.offline_outbox_encryption_unavailable),
                substring = true,
            )

        val remainingPfs = stagedRoot.walkTopDown().filter { it.isFile && it.extension == "pfs" }.toList()
        assertTrue("Staged .pfs must be deleted when outbox enqueue fails, found: $remainingPfs", remainingPfs.isEmpty())
    }

    @Test
    fun offlineBuildStudioRejectsStagingOnInsufficientFreeSpaceAndTierQuota() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)

        // 1. Insufficient free disk space -> shows localized free-space error, queues nothing.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                    outboxStagingFreeSpaceBytesProvider = { 1024L },
                    outboxTierDefaults = DeviceTierDefaults.STANDARD.copy(
                        offlineOutboxBuildsMinFreeDiskBytes = 10L * 1024L * 1024L,
                    ),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_build_status_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_build_status_banner")
            .performScrollTo()
            .assertTextContains(
                app.getString(R.string.world_build_rez_studio_plan_queue_insufficient_space),
                substring = true,
            )
        assertTrue(host.offlineOutboxStore.loadItems(aliceScope).isEmpty())
    }

    @Test
    fun offlineBuildStudioRejectsStagingWhenTierQuotaExceeded() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                    outboxStagingFreeSpaceBytesProvider = { 512L * 1024L * 1024L },
                    outboxTierDefaults = DeviceTierDefaults.STANDARD.copy(
                        offlineOutboxStagedBuildsMaxBytes = 16L,
                        offlineOutboxBuildsMinFreeDiskBytes = 1024L,
                    ),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("offline_build_status_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("offline_build_status_banner")
            .performScrollTo()
            .assertTextContains(
                app.getString(R.string.world_build_rez_studio_plan_queue_quota_exceeded),
                substring = true,
            )
        assertTrue(host.offlineOutboxStore.loadItems(aliceScope).isEmpty())
    }

    @Test
    fun offlineBuildStudioStandaloneBundlesPbrMaterialsAndRefreshesPendingOutboxItems() {
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val aliceScope = host.activeAccountKey()
        host.pendingOutboxItems.value = emptyList()

        val state = OfflineBuildStudioState()
        val created = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val (localTex, _) = host.studioLocalAssetStore.register(
            displayName = "PbrAlbedo",
            width = 2,
            height = 2,
            rgbaBottomUp = ByteArray(16) { 0x55.toByte() },
            hasAlpha = false,
        )
        val materialId = UUID.randomUUID()
        val material = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.2f, 0.2f, 1.0f),
            textures = mapOf(TextureSlot.BASE_COLOR to localTex.id),
        )
        state.replaceSceneObjects(
            prims = listOf(created.copy(materialIds = listOf(materialId))),
            clearHistory = false,
            notifyMutation = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                    offlineBaseMaterialLookup = { id -> if (id == materialId) material else null },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.pendingOutboxItems.value.size == 1
        }
        val queuedItem = host.pendingOutboxItems.value.single()
        val payload = queuedItem.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        val parsed = File(payload.pfsFilePath).inputStream().use { PrimforgeProjectCodec.read(it) }
        assertTrue("Standalone staging must bundle referenced pbrMaterials", materialId in parsed.project.pbrMaterials)
        assertTrue(
            "Textures referenced inside pbrMaterials must be bundled in staged .pfs",
            localTex.id in parsed.project.assets,
        )
    }

    @Test
    fun liveBuildStudioCreateTabKeepsStudioPlanVisibleWhenDisconnectedAndHidesOxpImport() {
        var studioPlanOpened = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = LiveSessionBuildBackend(
                            session = host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = null,
                        isConnected = false,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        onOpenRezStudioPlan = { studioPlanOpened = true },
                        onOpenImportOxp = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val studioPlanChip = composeRule.onNodeWithTag("build_rez_studio_plan_here")
        val _ = studioPlanChip.performScrollTo()
        val _ = studioPlanChip.assertIsDisplayed()
        val _ = studioPlanChip.assertIsEnabled()
        val _ = studioPlanChip.assertHeightIsAtLeast(48.dp)
        val _ = studioPlanChip.performClick()
        assertTrue("Disconnected live Create tab must open Rez Studio Plan wizard", studioPlanOpened)

        composeRule.onNodeWithTag("build_import_oxp_linkset").assertDoesNotExist()
    }

    @Test
    fun offlineBuildStudioQueueDialogBlocksOversizedLinksetOver255Prims() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val state = OfflineBuildStudioState()
        val oversizedPrims = buildList {
            for (idx in 1..256) {
                add(
                    SimObject(
                        localId = idx.toLong(),
                        fullId = UUID(0L, idx.toLong()),
                        parentId = if (idx == 1) 0L else 1L,
                        position = Vec3(0f, 0f, 0f),
                        scale = Vec3(0.5f, 0.5f, 0.5f),
                    ),
                )
            }
        }
        state.replaceSceneObjects(
            prims = oversizedPrims,
            clearHistory = true,
            notifyMutation = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button")
            .performScrollTo()
            .performClick()

        val _ = composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_structural_blocker_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(
                app.getString(BuildStudioR.string.world_build_rez_studio_plan_blocker_linkset_limit, 256, 255),
                substring = true,
            )
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button")
            .assertIsNotEnabled()
        assertTrue(host.offlineOutboxStore.loadItems(aliceScope).isEmpty())
    }

    @Test
    fun offlineBuildStudioQueueDialogBlocksOverSpanLinksetOver54Meters() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val state = OfflineBuildStudioState()
        state.replaceSceneObjects(
            prims = listOf(
                SimObject(
                    localId = 1L,
                    fullId = UUID(0L, 1L),
                    parentId = 0L,
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(1f, 1f, 1f),
                ),
                SimObject(
                    localId = 2L,
                    fullId = UUID(0L, 2L),
                    parentId = 1L,
                    position = Vec3(60f, 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                ),
            ),
            clearHistory = true,
            notifyMutation = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button")
            .performScrollTo()
            .performClick()

        val _ = composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_structural_blocker_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(
                app.getString(R.string.world_build_rez_studio_plan_blocker_linkset_distance, 60.0f, 54f),
                substring = true,
            )
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button")
            .assertIsNotEnabled()
        assertTrue(host.offlineOutboxStore.loadItems(aliceScope).isEmpty())
    }

    @Test
    fun offlineBuildStudioQueueDialogAllowsValidLinkedBuild() {
        val aliceScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val state = OfflineBuildStudioState()
        state.replaceSceneObjects(
            prims = listOf(
                SimObject(
                    localId = 1L,
                    fullId = UUID(0L, 1L),
                    parentId = 0L,
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(1f, 1f, 1f),
                ),
                SimObject(
                    localId = 2L,
                    fullId = UUID(0L, 2L),
                    parentId = 1L,
                    position = Vec3(10f, 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                ),
            ),
            clearHistory = true,
            notifyMutation = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    accountScope = aliceScope,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_queue_outbox_button")
            .performScrollTo()
            .performClick()

        val _ = composeRule.onNodeWithTag("offline_studio_outbox_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_studio_outbox_structural_blocker_0").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_studio_outbox_confirm_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.offlineOutboxStore.loadItems(aliceScope).size == 1
        }
        assertEquals(1, host.offlineOutboxStore.loadItems(aliceScope).size)
    }
}
