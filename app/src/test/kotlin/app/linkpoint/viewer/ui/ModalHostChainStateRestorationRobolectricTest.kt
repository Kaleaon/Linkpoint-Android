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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.SafPendingActionStore
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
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
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ModalHostChainStateRestorationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val allowAllSaverScope = SaverScope { true }

    private class FakeSafProvider : ContentProvider() {
        val deleteDocumentCalls = AtomicInteger(0)
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }

        override fun onCreate(): Boolean = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? = openFileBehavior(uri, mode)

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

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private class ControlledActivityResultRegistry : ActivityResultRegistry() {
        var lastRequestCode: Int? = null

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            lastRequestCode = requestCode
        }

        fun deliverResult(uri: Uri?) {
            val code = requireNotNull(lastRequestCode) { "Launcher was never launched" }
            val _ = dispatchResult(code, uri)
        }
    }

    private lateinit var app: TestLinkpointApp
    private lateinit var provider: FakeSafProvider
    private lateinit var registry: ControlledActivityResultRegistry
    private lateinit var registryOwner: ActivityResultRegistryOwner

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val _ = SafPendingActionStore.stageDir(app.cacheDir).deleteRecursively()
        val info = ProviderInfo().apply { authority = TEST_AUTHORITY }
        provider = Robolectric.buildContentProvider(FakeSafProvider::class.java)
            .create(info)
            .get()
        registry = ControlledActivityResultRegistry()
        registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry
                get() = registry
        }
    }

    @After
    fun tearDown() {
        val _ = SafPendingActionStore.stageDir(app.cacheDir).deleteRecursively()
        setSessionInventory(app.host.session, InventoryState())
        setSessionObjectProperties(app.host.session, emptyMap())
        setSessionConnectionState(app.host.session, ConnectionState.DISCONNECTED)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionObjectProperties(
        session: ViewerSession,
        props: Map<UUID, ObjectInspectInfo>,
    ) {
        val field = ViewerSession::class.java.getDeclaredField("_objectProperties")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Map<UUID, ObjectInspectInfo>>).value = props
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    private fun putScenePrim(
        localId: Long,
        fullId: UUID,
        parentId: Long = 0L,
        pCode: Int = PCode.PRIM,
        attachmentPoint: Int = 0,
    ): SimObject {
        app.host.session.scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = localId,
                        fullId = fullId,
                        parent = parentId,
                        pcode = pCode,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        if (attachmentPoint != 0) {
            app.host.session.scene.updateObjectLocal(localId) {
                it.copy(attachmentPoint = attachmentPoint)
            }
        }
        return requireNotNull(app.host.session.scene.get(localId))
    }

    private fun sampleTextureData(): TextureData {
        val rgba = byteArrayOf(
            0, 255.toByte(), 0, 255.toByte(), 0, 0, 255.toByte(), 128.toByte(),
            255.toByte(), 0, 0, 255.toByte(), 255.toByte(), 255.toByte(), 255.toByte(), 64,
        )
        return TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(rgba),
            isTopDown = false,
        )
    }

    // ── Saver & metadata round-trip tests ────────────────────────────────────

    @Test
    fun selectedPickSaverRoundTripsHitAndClearsMissingObjectOrMalformedPayload() {
        val fullId = UUID.fromString("11111111-1111-4111-8111-000000001001")
        val simObj = SimObject(
            localId = 901L,
            fullId = fullId,
            position = Vec3(10f, 20f, 30f),
        )
        var sceneMap = mapOf(simObj.localId to simObj)
        val saver = selectedPickSaver(
            resolveObject = { sceneMap[it] },
            resolveWorldPosition = { it.position },
        )
        val hit = PickHit(
            obj = simObj,
            distance = 6.5f,
            worldPoint = simObj.position,
            localPoint = Vec3.ZERO,
            faceIndex = 4,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = fullId,
        )

        val saved = with(saver) { allowAllSaverScope.save(hit) }
        assertNotNull(saved)
        val restored = saver.restore(saved!!)
        assertNotNull(restored)
        assertEquals(simObj.localId, restored!!.obj.localId)
        assertEquals(4, restored.faceIndex)
        assertEquals(fullId, restored.fullId)

        val savedNull = with(saver) { allowAllSaverScope.save(null) }
        assertNull(saver.restore(savedNull!!))

        // Object removed from scene -> restores cleanly to null
        sceneMap = emptyMap()
        assertNull(saver.restore(saved))

        // Malformed payloads return null cleanly
        assertNull(saver.restore("corrupt"))
        assertNull(saver.restore(listOf(true, "bad-id")))
        assertNull(saver.restore(listOf(true, 901L)))
    }

    @Test
    fun inspectAvatarAttachmentsTargetSaverRoundTripsAndRejectsMalformedPayloads() {
        val avatarId = UUID.fromString("22222222-2222-4222-8222-000000002002")
        val target = InspectAvatarAttachmentsTarget(
            avatarId = avatarId,
            avatarLocalId = 456L,
            fallbackDisplayName = "Aria Resident",
        )
        val saver = inspectAvatarAttachmentsTargetSaver()

        val saved = with(saver) { allowAllSaverScope.save(target) }
        assertNotNull(saved)
        assertEquals(target, saver.restore(saved!!))

        val savedNull = with(saver) { allowAllSaverScope.save(null) }
        assertNull(saver.restore(savedNull!!))

        assertNull(saver.restore("corrupt"))
        assertNull(saver.restore(listOf("not-a-uuid", 456L, "Aria")))
        assertNull(saver.restore(listOf(avatarId.toString(), "not-a-long", "Aria")))
        assertNull(saver.restore(listOf(avatarId.toString())))
    }

    @Test
    fun nullableLongListSaverRoundTripsAndRejectsMalformedPayloads() {
        val ids = listOf(101L, 202L, 303L)
        val saved = with(NullableLongListSaver) { allowAllSaverScope.save(ids) }
        assertNotNull(saved)
        assertEquals(ids, NullableLongListSaver.restore(saved!!))

        val savedEmpty = with(NullableLongListSaver) { allowAllSaverScope.save(emptyList()) }
        assertEquals(emptyList<Long>(), NullableLongListSaver.restore(savedEmpty!!))

        val savedNull = with(NullableLongListSaver) { allowAllSaverScope.save(null) }
        assertNull(NullableLongListSaver.restore(savedNull!!))

        assertNull(NullableLongListSaver.restore("not-a-list"))
        assertNull(NullableLongListSaver.restore(listOf(101L, "bad")))
    }

    @Test
    fun textureAndObjectBackupExportMetadataRoundTripAndRejectMalformedPayloads() {
        val assetId = UUID.fromString("22222222-2222-4222-8222-000000002099")
        val pngMeta = encodeTextureExportMetadata(assetId, TextureExportFormat.PNG)
        assertEquals(assetId to TextureExportFormat.PNG, decodeTextureExportMetadata(pngMeta))

        val tgaMeta = encodeTextureExportMetadata(assetId, TextureExportFormat.TGA)
        assertEquals(assetId to TextureExportFormat.TGA, decodeTextureExportMetadata(tgaMeta))

        assertNull(decodeTextureExportMetadata(null))
        assertNull(decodeTextureExportMetadata(""))
        assertNull(decodeTextureExportMetadata("not-a-uuid:PNG"))
        assertNull(decodeTextureExportMetadata("$assetId:INVALID_FORMAT"))

        val withContents = encodeObjectBackupExportMetadata(targetLocalId = 77_001L, includeContents = true)
        assertEquals(77_001L to true, decodeObjectBackupExportMetadata(withContents))

        val withoutContents = encodeObjectBackupExportMetadata(targetLocalId = 77_002L, includeContents = false)
        assertEquals(77_002L to false, decodeObjectBackupExportMetadata(withoutContents))

        assertNull(decodeObjectBackupExportMetadata(null))
        assertNull(decodeObjectBackupExportMetadata(""))
        assertNull(decodeObjectBackupExportMetadata("corrupt"))
        assertNull(decodeObjectBackupExportMetadata("not-a-long:true"))
        assertNull(decodeObjectBackupExportMetadata("77001:maybe"))
    }

    // ── Inventory previewingTextureState restoration ─────────────────────────

    @Test
    fun inventoryPreviewingTextureStateSurvivesRecreationAndClearsWhenItemDeleted() {
        val folderId = UUID.fromString("33333333-3333-4333-8333-000000003001")
        val itemId = UUID.fromString("33333333-3333-4333-8333-000000003002")
        val assetId = UUID.fromString("33333333-3333-4333-8333-000000003003")
        val folder = InventoryFolder(
            id = folderId,
            parentId = UUID(0L, 0L),
            name = "Textures",
            typeDefault = 0,
            version = 1,
        )
        val textureItem = InventoryItem(
            id = itemId,
            parentId = folderId,
            name = "Marble Tile",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setSessionInventory(
            app.host.session,
            InventoryState(
                rootId = folderId,
                folders = mapOf(folderId to folder),
                items = mapOf(folderId to listOf(textureItem)),
            ),
        )

        lateinit var captured: InventoryModalSaveableStates
        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            captured = rememberInventoryModalSaveableStates(app.host)
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            captured.previewingTextureState.value = textureItem
        }
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        assertEquals(textureItem, captured.previewingTextureState.value)

        // Removing the texture item clears previewingTextureState cleanly on restore.
        setSessionInventory(app.host.session, InventoryState())
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        assertNull(captured.previewingTextureState.value)
    }

    // ── Texture export SAF coordinator + orphan cleanup across recreation ────

    @Test
    fun texturePreviewDialogSafExportSurvivesRecreationAndWritesFullPng() {
        val backingFile = File.createTempFile("linkpoint_tex_export_", ".png")
        val folderId = UUID.fromString("44444444-4444-4444-8444-000000004001")
        val itemId = UUID.fromString("44444444-4444-4444-8444-000000004002")
        val assetId = UUID.fromString("44444444-4444-4444-8444-000000004003")
        val item = InventoryItem(
            id = itemId,
            parentId = folderId,
            name = "Oak Planks",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setSessionInventory(app.host.session, InventoryState(items = mapOf(folderId to listOf(item))))
        provider.openFileBehavior = { _, _ ->
            ParcelFileDescriptor.open(
                backingFile,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE,
            )
        }

        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        InventoryTexturePreviewDialog(
                            host = app.host,
                            item = item,
                            onDismiss = {},
                            loadTexture = { sampleTextureData() },
                            decodeDispatcher = Dispatchers.Main.immediate,
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("texture_preview_save_as")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            val _ = composeRule.onNodeWithTag("texture_preview_save_as")
                .assertIsEnabled()
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { registry.lastRequestCode != null }

            // Emulate Activity recreation while SAF CreateDocument picker is open.
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            // Deliver SAF URI after recreation.
            composeRule.runOnIdle {
                registry.deliverResult(TEST_DOCUMENT_URI)
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                backingFile.exists() && backingFile.length() > 8L
            }
            val bytes = backingFile.readBytes()
            // PNG magic header: 89 50 4E 47
            assertEquals(0x89.toByte(), bytes[0])
            assertEquals(0x50.toByte(), bytes[1])
            assertEquals(0x4E.toByte(), bytes[2])
            assertEquals(0x47.toByte(), bytes[3])
            assertEquals(0, provider.deleteDocumentCalls.get())
        } finally {
            val _ = backingFile.delete()
        }
    }

    @Test
    fun texturePreviewDialogDeletesOrphanDocumentWhenExportFailsAfterRecreation() {
        val backingFile = File.createTempFile("linkpoint_tex_orphan_", ".tga")
        val folderId = UUID.fromString("44444444-4444-4444-8444-000000004011")
        val itemId = UUID.fromString("44444444-4444-4444-8444-000000004012")
        val assetId = UUID.fromString("44444444-4444-4444-8444-000000004013")
        val item = InventoryItem(
            id = itemId,
            parentId = folderId,
            name = "Brick Wall",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = assetId,
            ownerMask = InventoryPermissions.PERM_CMT,
            baseMask = InventoryPermissions.PERM_CMT,
        )
        setSessionInventory(app.host.session, InventoryState(items = mapOf(folderId to listOf(item))))
        provider.openFileBehavior = { _, _ ->
            ParcelFileDescriptor.open(
                backingFile,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE,
            )
        }
        var shouldReturnTexture = true

        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        InventoryTexturePreviewDialog(
                            host = app.host,
                            item = item,
                            onDismiss = {},
                            loadTexture = { if (shouldReturnTexture) sampleTextureData() else null },
                            decodeDispatcher = Dispatchers.Main.immediate,
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("texture_preview_format_tga")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("texture_preview_format_tga").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("texture_preview_format_tga").assertIsSelected()

            val _ = composeRule.onNodeWithTag("texture_preview_save_as").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { registry.lastRequestCode != null }

            // Simulate texture becoming unavailable across recreation.
            shouldReturnTexture = false
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                registry.deliverResult(TEST_DOCUMENT_URI)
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

    // ── ObjectBackupExportDialog SAF coordinator + orphan cleanup ────────────

    @Test
    fun objectBackupExportDialogSafExportSurvivesRecreationAndWritesArchive() {
        val backingFile = File.createTempFile("linkpoint_oxp_export_", ".oxp")
        val targetLocalId = 88_100L
        val targetFullId = UUID.fromString("55555555-5555-4555-8555-000000005000")
        val selfId = UUID.fromString("55555555-5555-4555-8555-0000000050ff")
        val previousSelfId = app.host.session.selfId
        provider.openFileBehavior = { _, _ ->
            ParcelFileDescriptor.open(
                backingFile,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE,
            )
        }
        setSessionSelfId(app.host.session, selfId)
        val _ = putScenePrim(localId = targetLocalId, fullId = targetFullId)
        setSessionObjectProperties(
            app.host.session,
            mapOf(
                targetFullId to ObjectInspectInfo(
                    objectId = targetFullId,
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = InventoryPermissions.PERM_CMT,
                    ownerMask = InventoryPermissions.PERM_CMT,
                    name = "Test Chair",
                ),
            ),
        )

        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ObjectBackupExportDialog(
                            session = app.host.session,
                            targetLocalId = targetLocalId,
                            fallbackName = "Test Chair",
                            onDismiss = {},
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("oxp_backup_export_button").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }

            val _ = composeRule.onNodeWithTag("oxp_backup_export_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { registry.lastRequestCode != null }

            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                registry.deliverResult(TEST_DOCUMENT_URI)
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                backingFile.exists() && backingFile.length() > 4L
            }
            val bytes = backingFile.readBytes()
            // OXP is a ZIP archive starting with 'P', 'K'
            assertEquals('P'.code.toByte(), bytes[0])
            assertEquals('K'.code.toByte(), bytes[1])
            assertEquals(0, provider.deleteDocumentCalls.get())
        } finally {
            setSessionSelfId(app.host.session, previousSelfId)
            val _ = app.host.session.scene.removeObjectLocal(targetLocalId)
            val _ = backingFile.delete()
        }
    }

    @Test
    fun objectBackupExportDialogDeletesOrphanDocumentWhenExportFailsAfterRecreation() {
        val backingFile = File.createTempFile("linkpoint_oxp_orphan_", ".oxp")
        val targetLocalId = 88_101L
        val targetFullId = UUID.fromString("55555555-5555-4555-8555-000000005001")
        val selfId = UUID.fromString("55555555-5555-4555-8555-0000000050fe")
        val previousSelfId = app.host.session.selfId
        provider.openFileBehavior = { _, _ ->
            ParcelFileDescriptor.open(
                backingFile,
                ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE,
            )
        }
        setSessionSelfId(app.host.session, selfId)
        val _ = putScenePrim(localId = targetLocalId, fullId = targetFullId)
        setSessionObjectProperties(
            app.host.session,
            mapOf(
                targetFullId to ObjectInspectInfo(
                    objectId = targetFullId,
                    creatorId = selfId,
                    ownerId = selfId,
                    baseMask = InventoryPermissions.PERM_CMT,
                    ownerMask = InventoryPermissions.PERM_CMT,
                    name = "Test Chair",
                ),
            ),
        )

        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ObjectBackupExportDialog(
                            session = app.host.session,
                            targetLocalId = targetLocalId,
                            fallbackName = "Test Chair",
                            onDismiss = {},
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("oxp_backup_export_button").assertIsEnabled()
                    true
                }.getOrDefault(false)
            }

            val _ = composeRule.onNodeWithTag("oxp_backup_export_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) { registry.lastRequestCode != null }

            // Remove target object from scene while SAF picker is open so re-audit fails on restore.
            val _ = app.host.session.scene.removeObjectLocal(targetLocalId)
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                registry.deliverResult(TEST_DOCUMENT_URI)
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                provider.deleteDocumentCalls.get() > 0
            }
            assertEquals(1, provider.deleteDocumentCalls.get())
            assertEquals(0L, backingFile.length())
        } finally {
            setSessionSelfId(app.host.session, previousSelfId)
            val _ = app.host.session.scene.removeObjectLocal(targetLocalId)
            val _ = backingFile.delete()
        }
    }

    // ── BuildStudioSheet & BuildStudioShapeTab restoration ───────────────────

    @Test
    fun buildStudioCreateTabOxpImportWizardSurvivesRecreation() {
        setSessionConnectionState(app.host.session, ConnectionState.CONNECTED)
        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioSheet(
                    host = app.host,
                    selectedObject = null,
                    initialTab = BuildStudioTab.CREATE,
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("build_import_oxp_linkset")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("build_import_oxp_linkset").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_wizard_dialog").assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("oxp_import_wizard_dialog").assertIsDisplayed()
    }

    @Test
    fun buildStudioShapeTabLocalMeshManagerSurvivesRecreation() {
        val prim = putScenePrim(
            localId = 701L,
            fullId = UUID.fromString("77777777-7777-4777-8777-000000007001"),
        )
        try {
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BuildStudioSheet(
                        host = app.host,
                        selectedObject = prim,
                        initialTab = BuildStudioTab.SHAPE,
                        onClose = {},
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("build_shape_open_local_mesh_button")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("build_shape_open_local_mesh_button").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("local_mesh_manager_sheet").assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("local_mesh_manager_sheet").assertIsDisplayed()
        } finally {
            val _ = app.host.session.scene.removeObjectLocal(prim.localId)
        }
    }

    // ── WorldActionSheet & InspectAvatarAttachmentsSheet restoration ─────────

    @Test
    fun worldActionSheetBackupObjectDialogFlagSurvivesRecreationAndResetsOnTargetChange() {
        val simObjA = SimObject(
            localId = 801L,
            fullId = UUID.fromString("88888888-8888-4888-8888-000000008001"),
            position = Vec3(20f, 20f, 25f),
        )
        val simObjB = SimObject(
            localId = 802L,
            fullId = UUID.fromString("88888888-8888-4888-8888-000000008002"),
            position = Vec3(22f, 20f, 25f),
        )
        val hitA = PickHit(
            obj = simObjA,
            distance = 3f,
            worldPoint = simObjA.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = simObjA.fullId,
        )
        val hitB = hitA.copy(obj = simObjB, fullId = simObjB.fullId)
        var currentHit by mutableStateOf(hitA)
        lateinit var uiState: WorldActionSheetUiState

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            uiState = rememberWorldActionSheetUiState(
                hit = currentHit,
                propsName = "Table",
                propsDescription = "",
                displayName = "Table",
                initialTrackingUnpack = false,
            )
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            uiState.showBackupObjectDialog = true
        }
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        assertTrue(uiState.showBackupObjectDialog)

        // Switching selected hit resets object-scoped backup dialog flag.
        composeRule.runOnUiThread {
            currentHit = hitB
        }
        composeRule.waitForIdle()
        assertFalse(uiState.showBackupObjectDialog)
    }

    @Test
    fun inspectAvatarAttachmentsSheetLocalMeshManagerSurvivesRecreation() {
        val avatarId = UUID.fromString("99999999-9999-4999-8999-000000009001")
        val previousSelfId = app.host.session.selfId
        val avatarLocalId = 9_100L
        val attachmentLocalId = 9_101L
        val attachmentFullId = UUID.fromString("99999999-9999-4999-8999-000000009002")
        setSessionSelfId(app.host.session, avatarId)
        val _ = putScenePrim(
            localId = avatarLocalId,
            fullId = avatarId,
            pCode = PCode.AVATAR,
        )
        val _ = putScenePrim(
            localId = attachmentLocalId,
            fullId = attachmentFullId,
            parentId = avatarLocalId,
            attachmentPoint = 2,
        )

        try {
            val target = InspectAvatarAttachmentsTarget(
                avatarId = avatarId,
                avatarLocalId = avatarLocalId,
                fallbackDisplayName = "Test Avatar",
            )
            val restorationTester = StateRestorationTester(composeRule)
            restorationTester.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InspectAvatarAttachmentsSheet(
                        host = app.host,
                        target = target,
                        avatarComplexity = null,
                        onDismiss = {},
                    )
                }
            }

            val cardTag = "inspect_attachment_card_$attachmentLocalId"
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag(cardTag)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag(cardTag).performClick()
            composeRule.waitForIdle()

            val buttonTag = "inspect_attachment_local_mesh_$attachmentLocalId"
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag(buttonTag)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag(buttonTag).performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("local_mesh_manager_sheet").assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("local_mesh_manager_sheet").assertIsDisplayed()
        } finally {
            setSessionSelfId(app.host.session, previousSelfId)
            val _ = app.host.session.scene.removeObjectLocal(attachmentLocalId)
            val _ = app.host.session.scene.removeObjectLocal(avatarLocalId)
        }
    }

    // ── WorldScreenActiveContent hoisted rememberSaveable states ─────────────

    @Test
    fun worldScreenHoistedSaveableStatesSurviveRecreationAndClearDeletedPick() {
        val objFullId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-00000000a001")
        val avatarId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-00000000a002")
        val simObj = SimObject(
            localId = 1_001L,
            fullId = objFullId,
            position = Vec3(50f, 60f, 25f),
        )
        var sceneMap = mapOf(simObj.localId to simObj)
        lateinit var theaterCockpitTabState: MutableState<TouchCockpitTab>
        lateinit var selectedPickState: MutableState<PickHit?>
        lateinit var selectedPickPresentationState: MutableState<WorldPickPresentation>
        lateinit var inspectAvatarAttachmentsTargetState: MutableState<InspectAvatarAttachmentsTarget?>

        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            theaterCockpitTabState = rememberSaveable { mutableStateOf(TouchCockpitTab.CHAT) }
            selectedPickState = rememberSaveable(
                stateSaver = remember {
                    selectedPickSaver(
                        resolveObject = { sceneMap[it] },
                        resolveWorldPosition = { it.position },
                    )
                },
            ) { mutableStateOf<PickHit?>(null) }
            selectedPickPresentationState = rememberSaveable {
                mutableStateOf(WorldPickPresentation.ACTION_SHEET)
            }
            inspectAvatarAttachmentsTargetState = rememberSaveable(
                stateSaver = remember { inspectAvatarAttachmentsTargetSaver() },
            ) { mutableStateOf<InspectAvatarAttachmentsTarget?>(null) }
        }
        composeRule.waitForIdle()

        val hit = PickHit(
            obj = simObj,
            distance = 4f,
            worldPoint = simObj.position,
            localPoint = Vec3.ZERO,
            faceIndex = 1,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = objFullId,
        )
        val inspectTarget = InspectAvatarAttachmentsTarget(
            avatarId = avatarId,
            avatarLocalId = 1_002L,
            fallbackDisplayName = "Inspectee",
        )

        composeRule.runOnUiThread {
            theaterCockpitTabState.value = TouchCockpitTab.PHOTOTOOLS
            selectedPickState.value = hit
            selectedPickPresentationState.value = WorldPickPresentation.RADIAL_PIE
            inspectAvatarAttachmentsTargetState.value = inspectTarget
        }
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertEquals(TouchCockpitTab.PHOTOTOOLS, theaterCockpitTabState.value)
        assertEquals(simObj.localId, selectedPickState.value?.obj?.localId)
        assertEquals(WorldPickPresentation.RADIAL_PIE, selectedPickPresentationState.value)
        assertEquals(inspectTarget, inspectAvatarAttachmentsTargetState.value)

        // Removing the picked object clears selectedPick cleanly while keeping the other states.
        sceneMap = emptyMap()
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        assertNull(selectedPickState.value)
        assertEquals(TouchCockpitTab.PHOTOTOOLS, theaterCockpitTabState.value)
        assertEquals(inspectTarget, inspectAvatarAttachmentsTargetState.value)
    }

    // ── WorldChatBar composition + restoration smoke ─────────────────────────

    @Test
    fun worldChatBarSurvivesRecreation() {
        val restorationTester = StateRestorationTester(composeRule)
        restorationTester.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldChatBar(
                        host = app.host,
                        focusRequester = remember { FocusRequester() },
                        onOpenFullChat = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
    }

    companion object {
        private const val TEST_AUTHORITY = "app.linkpoint.test.modalhost.saf"
        private val TEST_DOCUMENT_URI: Uri =
            DocumentsContract.buildDocumentUri(TEST_AUTHORITY, "doc-1")
    }
}
