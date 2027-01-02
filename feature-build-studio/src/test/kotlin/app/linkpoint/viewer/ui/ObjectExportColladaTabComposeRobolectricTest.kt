package app.linkpoint.viewer.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.J2kEncoder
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
import app.linkpoint.core.scene.InWorldColladaExportOptions
import app.linkpoint.core.scene.InWorldColladaOutputFormat
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpExportSession
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
class ObjectExportColladaTabComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun switchingToColladaTabReusesSingleAuditAndExportsSingleDae() {
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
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

        val propertyRequests = AtomicInteger(0)
        val fakeSession = FakeColladaUiExportSession(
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
            ),
            onRequestProperties = { val _ = propertyRequests.incrementAndGet() },
        )

        val captured = ByteArrayOutputStream()
        var capturedSuggestedName: String? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 101L,
                    fallbackName = "Modern Gazebo Linkset",
                    onDismiss = {},
                    exportSinkOverride = { suggestedName ->
                        capturedSuggestedName = suggestedName
                        captured
                    },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_export_format_tabs").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("oxp_backup_export_button").assertIsDisplayed().assertIsEnabled()

        val initialRequests = propertyRequests.get()
        val _ = composeRule.onNodeWithTag("object_export_tab_dae").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals("Switching tabs must reuse the single permission audit", initialRequests, propertyRequests.get())
        val _ = composeRule.onNodeWithTag("collada_export_summary_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_options_card").assertIsDisplayed()

        // Turn off Include permitted textures to export standalone .dae.
        val _ = composeRule.onNodeWithTag("collada_export_include_textures_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("collada_export_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            captured.size() > 0
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("collada_export_outcome_banner").assertIsDisplayed()

        assertTrue(
            "Expected .dae filename, got $capturedSuggestedName",
            capturedSuggestedName?.endsWith(".dae") == true,
        )
        val xml = captured.toString(Charsets.UTF_8.name())
        assertTrue(xml.contains("<COLLADA"))
        assertTrue(xml.contains("Modern Gazebo Linkset"))
    }

    @Test
    fun colladaTabShowsPartialExportBlockedListAndExcludesRestrictedItemsFromZip() {
        val selfId = UUID.randomUUID()
        val otherCreator = UUID.randomUUID()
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
                        localId = 201L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                    ),
                ),
            ),
        )
        scene.updateObjectLocal(201L) {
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
                        localId = 202L,
                        parent = 201L,
                        fullId = blockedChildFullId,
                        position = Vec3(0f, 0f, 1.5f),
                    ),
                ),
            ),
        )

        val folderId = UUID.randomUUID()
        val j2kBytes = J2kEncoder.encode(
            width = 4,
            height = 4,
            components = 4,
            pixels = ByteArray(4 * 4 * 4) { 0xFF.toByte() },
        ).bytes
        val fakeSession = FakeColladaUiExportSession(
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
                    creatorId = otherCreator,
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
                            name = "Permitted Stone",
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
                            creatorId = otherCreator,
                            ownerId = selfId,
                            ownerMask = ObjectPermissionsLogic.PERM_COPY,
                        ),
                    ),
                ),
            ),
            rawTextures = mapOf(
                permittedTexId to j2kBytes,
                restrictedTexId to j2kBytes,
            ),
        )

        val captured = ByteArrayOutputStream()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 201L,
                    fallbackName = "Modern Gazebo Linkset",
                    onDismiss = {},
                    exportSinkOverride = { captured },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_export_tab_dae").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("collada_export_permission_badge")
            .assertIsDisplayed()
            .assertTextContains("Partial Export", substring = true)
        val _ = composeRule.onNodeWithTag("collada_export_summary_counts")
            .assertIsDisplayed()
            .assertTextContains("1/2", substring = true)
        val _ = composeRule.onNodeWithTag("collada_export_restricted_list").performScrollTo().assertIsDisplayed()

        // Switch to 4-LOD + Physics .zip and export.
        val _ = composeRule.onNodeWithTag("collada_export_format_lod_zip").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("collada_export_button").assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            captured.size() > 0
        }
        composeRule.waitForIdle()

        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(captured.toByteArray())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entries[entry.name] = zis.readBytes()
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        assertTrue(entries.containsKey("high_lod.dae"))
        assertTrue(entries.containsKey("physics_convex.dae"))
        assertTrue(entries.containsKey("textures/$permittedTexId.png"))
        assertFalse(entries.containsKey("textures/$restrictedTexId.png"))
        val highDae = entries.getValue("high_lod.dae").toString(Charsets.UTF_8)
        assertFalse("Blocked prim must not be in high_lod.dae", highDae.contains("Lantern Glass Prim"))
    }

    @Test
    fun colladaExportButtonDisabledWhenZeroPrimsPermitted() {
        val selfId = UUID.randomUUID()
        val otherCreator = UUID.randomUUID()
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
        val fakeSession = FakeColladaUiExportSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "No-Export Sculpture",
                    creatorId = otherCreator,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_COPY,
                    ownerMask = ObjectPermissionsLogic.PERM_COPY,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 301L,
                    fallbackName = "No-Export Sculpture",
                    onDismiss = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_export_tab_dae").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("collada_export_blocked_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_export_button").assertIsDisplayed().assertIsNotEnabled()
    }

    @Test
    fun cancellingActiveColladaExportReturnsToIdleCleanly() {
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
        val blockFetch = CompletableDeferred<Unit>()
        val fakeSession = FakeColladaUiExportSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Slow Export Build",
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
                            name = "Slow Tex",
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
                blockFetch.await()
                null
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 401L,
                    fallbackName = "Slow Export Build",
                    onDismiss = {},
                    exportSinkOverride = { ByteArrayOutputStream() },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_export_tab_dae").performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false
        val _ = composeRule.onNodeWithTag("collada_export_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.onAllNodesWithTag("oxp_backup_cancel_button").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("oxp_backup_cancel_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.onAllNodesWithTag("oxp_backup_close_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.mainClock.autoAdvance = true
        val _ = composeRule.onNodeWithTag("oxp_backup_close_button").assertIsDisplayed()
    }

    private class FakeColladaSafProvider : ContentProvider() {
        val deleteDocumentCalls = AtomicInteger(0)
        val openedModes = mutableListOf<String>()
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }

        override fun onCreate(): Boolean = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            val _ = openedModes.add(mode)
            return openFileBehavior(uri, mode)
        }

        override fun call(
            method: String,
            arg: String?,
            extras: Bundle?,
        ): Bundle? {
            if (method == "android:deleteDocument") {
                val _ = deleteDocumentCalls.incrementAndGet()
                return Bundle()
            }
            return super.call(method, arg, extras)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = "application/xml"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Test
    fun colladaBackupExportMetadataRoundTripsAndRejectsMalformedPayloads() {
        val daeOptions = InWorldColladaExportOptions(
            outputFormat = InWorldColladaOutputFormat.SINGLE_DAE,
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
            centerLinksetAtRoot = true,
            includePermittedTextures = false,
        )
        val encodedDae = encodeColladaBackupExportMetadata(targetLocalId = 77_100L, options = daeOptions)
        assertEquals(77_100L to daeOptions, decodeColladaBackupExportMetadata(encodedDae))

        val zipOptions = InWorldColladaExportOptions(
            outputFormat = InWorldColladaOutputFormat.LOD_ZIP_PACKAGE,
            faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
            centerLinksetAtRoot = false,
            includePermittedTextures = true,
        )
        val encodedZip = encodeColladaBackupExportMetadata(targetLocalId = 77_101L, options = zipOptions)
        assertEquals(77_101L to zipOptions, decodeColladaBackupExportMetadata(encodedZip))

        assertNull(decodeColladaBackupExportMetadata(null))
        assertNull(decodeColladaBackupExportMetadata(""))
        assertNull(decodeColladaBackupExportMetadata("corrupt"))
        assertNull(decodeColladaBackupExportMetadata("not-a-long:SINGLE_DAE:SPLIT_MESHES:true:false"))
        assertNull(decodeColladaBackupExportMetadata("77100:UNKNOWN:SPLIT_MESHES:true:false"))
        assertNull(decodeColladaBackupExportMetadata("77100:SINGLE_DAE:UNKNOWN:true:false"))
        assertNull(decodeColladaBackupExportMetadata("77100:SINGLE_DAE:SPLIT_MESHES:maybe:false"))
    }

    @Test
    fun colladaSafExportSurvivesRecreationReAuditsAndWritesTruncatedDae() {
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 501L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        val fakeSession = FakeColladaUiExportSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Recreated Gazebo",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
        )

        val authority = "app.linkpoint.test.collada.saf.recreate"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeColladaSafProvider::class.java)
            .create(info)
            .get()
        val backingFile = File.createTempFile("collada_recreate_", ".dae")
        backingFile.writeBytes(ByteArray(64 * 1024) { 0x41 })
        provider.openFileBehavior = { _, mode ->
            val flags = if (mode == SafDocumentWriter.WRITE_TRUNCATE_MODE) {
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE
            } else {
                ParcelFileDescriptor.parseMode(mode)
            }
            ParcelFileDescriptor.open(backingFile, flags)
        }

        var lastRequestCode: Int? = null
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                lastRequestCode = requestCode
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        val documentUri = DocumentsContract.buildDocumentUri(authority, "recreated.dae")

        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ObjectBackupExportDialog(
                            exportSession = fakeSession,
                            targetLocalId = 501L,
                            fallbackName = "Recreated Gazebo",
                            onDismiss = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("object_export_tab_dae").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("collada_export_include_textures_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("collada_export_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { lastRequestCode != null }

            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                val _ = registry.dispatchResult(requireNotNull(lastRequestCode), documentUri)
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                backingFile.exists() && backingFile.readText().contains("<COLLADA")
            }
            assertEquals(listOf(SafDocumentWriter.WRITE_TRUNCATE_MODE), provider.openedModes)
            assertEquals(0, provider.deleteDocumentCalls.get())
            assertTrue(backingFile.readText().contains("Recreated Gazebo"))
        } finally {
            val _ = backingFile.delete()
        }
    }

    @Test
    fun colladaSafExportDeletesOrphanDocumentWhenOpenOutputStreamReturnsNull() {
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 502L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        val fakeSession = FakeColladaUiExportSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Null Stream Gazebo",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
        )

        val authority = "app.linkpoint.test.collada.saf.nullstream"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeColladaSafProvider::class.java)
            .create(info)
            .get()
        provider.openFileBehavior = { _, _ -> null }

        val documentUri = DocumentsContract.buildDocumentUri(authority, "null_stream.dae")
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    val _ = dispatchResult(requestCode, documentUri)
                }
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ObjectBackupExportDialog(
                        exportSession = fakeSession,
                        targetLocalId = 502L,
                        fallbackName = "Null Stream Gazebo",
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_export_tab_dae").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("collada_export_include_textures_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("collada_export_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            provider.deleteDocumentCalls.get() > 0
        }
        assertEquals(1, provider.deleteDocumentCalls.get())
    }

    @Test
    fun colladaSafExportDeletesOrphanDocumentWhenReAuditFailsAfterRecreation() {
        val selfId = UUID.randomUUID()
        val rootFullId = UUID.randomUUID()
        val scene = SceneStore()
        scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 503L,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        val fakeSession = FakeColladaUiExportSession(
            selfId = selfId,
            scene = scene,
            properties = mapOf(
                rootFullId to ObjectInspectInfo(
                    objectId = rootFullId,
                    name = "Vanishing Gazebo",
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                ),
            ),
        )

        val authority = "app.linkpoint.test.collada.saf.reauditfail"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeColladaSafProvider::class.java)
            .create(info)
            .get()
        val backingFile = File.createTempFile("collada_reaudit_fail_", ".dae")
        provider.openFileBehavior = { _, _ ->
            ParcelFileDescriptor.open(
                backingFile,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE,
            )
        }

        var lastRequestCode: Int? = null
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                lastRequestCode = requestCode
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        val documentUri = DocumentsContract.buildDocumentUri(authority, "vanished.dae")

        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ObjectBackupExportDialog(
                            exportSession = fakeSession,
                            targetLocalId = 503L,
                            fallbackName = "Vanishing Gazebo",
                            onDismiss = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("object_export_tab_dae").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("collada_export_include_textures_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("collada_export_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { lastRequestCode != null }

            // Remove target object from scene while SAF picker is open so re-audit finds nothing exportable.
            val _ = scene.removeObjectLocal(503L)
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                val _ = registry.dispatchResult(requireNotNull(lastRequestCode), documentUri)
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                provider.deleteDocumentCalls.get() > 0
            }
            assertEquals(1, provider.deleteDocumentCalls.get())
            assertEquals(0L, backingFile.length())
        } finally {
            val _ = backingFile.delete()
        }
    }

    private class FakeColladaUiExportSession(
        override val selfId: UUID?,
        override val gridPlatform: GridPlatform = GridPlatform.SECOND_LIFE,
        override val gridName: String = "Second Life",
        override val scene: SceneStore,
        properties: Map<UUID, ObjectInspectInfo> = emptyMap(),
        inventoryState: InventoryState = InventoryState(),
        private val rawTextures: Map<UUID, ByteArray> = emptyMap(),
        private val onRequestProperties: () -> Unit = {},
        private val onFetchTexture: (suspend (UUID) -> ByteArray?)? = null,
    ) : OxpExportSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val objectProperties = MutableStateFlow(properties)
        override val taskInventories = MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>(emptyMap())
        override val taskInventoryStates = MutableStateFlow<Map<UUID, TaskInventoryLoadState>>(emptyMap())
        override val inventory = MutableStateFlow(inventoryState)

        override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) {
            onRequestProperties()
        }

        override fun requestTaskInventory(localId: Long) {
            val fullId = scene.get(localId)?.fullId ?: return
            if (fullId !in taskInventoryStates.value) {
                taskInventoryStates.value =
                    taskInventoryStates.value + (fullId to TaskInventoryLoadState.Loaded(emptyList()))
            }
        }

        override suspend fun fetchRawTextureBytes(textureId: UUID): ByteArray? {
            onFetchTexture?.let { return it(textureId) }
            return rawTextures[textureId]
        }

        override suspend fun fetchRawAssetBytes(assetId: UUID, assetType: Int): ByteArray? = null

        override suspend fun fetchTaskAssetBytes(
            taskId: UUID,
            itemId: UUID,
            assetType: Int,
            ownerId: UUID?,
            assetId: UUID?,
        ): ByteArray? = null
    }
}
