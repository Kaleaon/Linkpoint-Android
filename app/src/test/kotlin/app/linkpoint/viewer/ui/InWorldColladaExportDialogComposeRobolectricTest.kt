package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpExportSession
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
class InWorldColladaExportDialogComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeColladaUiSession(
        override val selfId: UUID?,
        override val scene: SceneStore,
        override val gridPlatform: GridPlatform = GridPlatform.SECOND_LIFE,
        override val gridName: String = "Second Life",
        properties: Map<UUID, ObjectInspectInfo> = emptyMap(),
        inventoryState: InventoryState = InventoryState(),
        private val rawTextures: Map<UUID, ByteArray> = emptyMap(),
        private val onFetchTexture: (suspend (UUID) -> ByteArray?)? = null,
    ) : OxpExportSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val objectProperties = MutableStateFlow(properties)
        override val taskInventories = MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap())
        override val taskInventoryStates = MutableStateFlow<Map<UUID, TaskInventoryLoadState>>(
            properties.keys.associateWith { TaskInventoryLoadState.Loaded(emptyList()) },
        )
        override val inventory = MutableStateFlow(inventoryState)

        override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) = Unit
        override fun requestTaskInventory(localId: Long) = Unit

        override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? = onFetchTexture?.invoke(textureId) ?: rawTextures[textureId]

        override suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray? = null

        override suspend fun fetchTaskAssetBytes(
            taskId: UUID,
            itemId: UUID,
            assetType: Int,
            ownerId: UUID?,
            assetId: UUID?,
        ): ByteArray? = null
    }

    private fun sampleJ2kBytes(): ByteArray {
        val w = 4
        val h = 4
        val rgb = ByteArray(w * h * 3) { i -> ((i * 23) and 0xFF).toByte() }
        return J2kEncoder.encode(width = w, height = h, components = 3, pixels = rgb).bytes
    }

    private fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                out[entry.name] = zis.readBytes()
                zis.closeEntry()
            }
        }
        return out
    }

    @Test
    fun switchingToColladaTabShowsSummaryOptionsAndExportsZipWithPermittedTexturesOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val blockedChildFullId = UUID.randomUUID()
        val permittedTexId = UUID.randomUUID()
        val restrictedTexId = UUID.randomUUID()

        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 101L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(2f, 2f, 1f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(101L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(permittedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = mapOf(1 to FaceAppearance(restrictedTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
                ),
            )
        }
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 102L,
                        fullId = blockedChildFullId,
                        position = Vec3(1f, 0f, 0f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(102L) { it.copy(parentId = 101L) }

        val folderId = UUID.randomUUID()
        val fakeSession = FakeColladaUiSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Modern Gazebo Linkset",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
                blockedChildFullId to ObjectInspectInfo(
                    objectId = blockedChildFullId,
                    name = "Lantern Glass Prim",
                    creatorId = otherId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
            inventoryState = InventoryState(
                items = mapOf(
                    folderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = "Gazebo Stone",
                            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            invType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            description = "",
                            assetId = permittedTexId,
                            creatorId = selfId,
                            ownerId = selfId,
                            ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ),
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = "Wood Trim Texture",
                            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            invType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            description = "",
                            assetId = restrictedTexId,
                            creatorId = otherId,
                            ownerId = selfId,
                            ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ),
                    ),
                ),
            ),
            rawTextures = mapOf(
                permittedTexId to sampleJ2kBytes(),
                restrictedTexId to sampleJ2kBytes(),
            ),
        )

        val captured = ByteArrayOutputStream()
        var suggestedName = ""
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 101L,
                    fallbackName = "Modern Gazebo Linkset",
                    onDismiss = {},
                    exportSinkOverride = { name ->
                        suggestedName = name
                        captured
                    },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_export_tab_oxp").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_export_tab_dae").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("collada_export_summary_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_backup_permission_badge")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.world_oxp_backup_badge_partial))
        val _ = composeRule.onNodeWithTag("collada_export_summary_counts")
            .assertIsDisplayed()
            .assertTextContains("1/2 prims", substring = true)
            .assertTextContains("1/2 textures", substring = true)

        val _ = composeRule.onNodeWithTag("collada_export_options_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_format_single_dae").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_format_lod_zip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_policy_split").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_policy_remap").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_policy_fail").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_center_at_root_toggle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_include_textures_toggle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_backup_restricted_list").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_backup_restricted_item_0")
            .performScrollTo()
            .assertTextContains("Lantern Glass Prim", substring = true)

        val _ = composeRule.onNodeWithTag("oxp_backup_export_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertTextContains(app.getString(R.string.world_collada_export_button))
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            captured.size() > 0
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("collada_export_outcome_banner").assertIsDisplayed()

        assertTrue("Expected .zip filename, got $suggestedName", suggestedName.endsWith(".zip"))
        val entries = readZipEntries(captured.toByteArray())
        assertTrue("Expected Modern_Gazebo_Linkset.dae in ${entries.keys}", "Modern_Gazebo_Linkset.dae" in entries)
        val permittedPath = "textures/$permittedTexId.png"
        assertTrue("Expected permitted texture $permittedPath", permittedPath in entries)
        assertFalse("Restricted texture must not be included", "textures/$restrictedTexId.png" in entries)

        val decodedPng = MinimalRgbaPngCodec.decodePng(entries.getValue(permittedPath), maxDimension = 16)
        assertNotNull(decodedPng)
        val daeXml = entries.getValue("Modern_Gazebo_Linkset.dae").toString(Charsets.UTF_8)
        assertTrue(daeXml.contains("Modern Gazebo Linkset"))
        assertFalse(daeXml.contains("Lantern Glass Prim"))
    }

    @Test
    fun colladaTabExportsStandaloneDaeWhenIncludeTexturesToggledOff() {
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 201L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                    ),
                ),
            ),
        )
        val fakeSession = FakeColladaUiSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Simple Box",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
        )

        val captured = ByteArrayOutputStream()
        var suggestedName = ""
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 201L,
                    fallbackName = "Simple Box",
                    onDismiss = {},
                    exportSinkOverride = { name ->
                        suggestedName = name
                        captured
                    },
                    initialTab = ObjectExportFormatTab.COLLADA_DAE,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("collada_export_include_textures_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("oxp_backup_export_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            captured.size() > 0
        }
        composeRule.waitForIdle()

        assertEquals("Simple_Box.dae", suggestedName)
        val validation = PrimToColladaExporter.validateCollada(captured.toByteArray(), assetName = "Simple_Box")
        assertTrue(validation.totalTriangles > 0)
    }

    @Test
    fun colladaTabDisablesExportButtonWhenZeroPrimsPermitted() {
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 301L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                    ),
                ),
            ),
        )
        val fakeSession = FakeColladaUiSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Blocked Sculpture",
                    creatorId = otherId,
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
                    targetLocalId = 301L,
                    fallbackName = "Blocked Sculpture",
                    onDismiss = {},
                    initialTab = ObjectExportFormatTab.COLLADA_DAE,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_backup_blocked_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button").assertIsNotEnabled()
    }

    @Test
    fun cancellingActiveColladaExportStopsBackgroundWorkCleanly() {
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val texId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 401L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(401L) {
            it.copy(
                textures = TextureEntry(
                    default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
            )
        }
        val folderId = UUID.randomUUID()
        val fetchStarted = CompletableDeferred<Unit>()
        val neverFinishes = CompletableDeferred<ByteArray?>()
        val fakeSession = FakeColladaUiSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Slow Texture Prim",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
            inventoryState = InventoryState(
                items = mapOf(
                    folderId to listOf(
                        InventoryItem(
                            id = UUID.randomUUID(),
                            parentId = folderId,
                            name = "Slow Texture",
                            assetType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            invType = OxpArchiveCodec.ASSET_TYPE_TEXTURE,
                            description = "",
                            assetId = texId,
                            creatorId = selfId,
                            ownerId = selfId,
                            ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ),
                    ),
                ),
            ),
            onFetchTexture = {
                val _ = fetchStarted.complete(Unit)
                neverFinishes.await()
            },
        )

        val captured = ByteArrayOutputStream()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 401L,
                    fallbackName = "Slow Texture Prim",
                    onDismiss = {},
                    exportSinkOverride = { captured },
                    initialTab = ObjectExportFormatTab.COLLADA_DAE,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            fetchStarted.isCompleted
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("collada_export_progress_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_backup_cancel_button").assertIsDisplayed().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("oxp_backup_close_button").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        assertEquals(0, captured.size())
    }
}
