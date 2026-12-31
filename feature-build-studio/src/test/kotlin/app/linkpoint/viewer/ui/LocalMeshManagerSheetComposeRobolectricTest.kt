package app.linkpoint.viewer.ui

import app.linkpoint.feature.buildstudio.R as BuildStudioR
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.LocalMeshBudgetExceededException
import app.linkpoint.core.scene.LocalMeshEntry
import app.linkpoint.core.scene.LocalMeshObjectBinding
import app.linkpoint.core.scene.LocalMeshObjectRestore
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalMeshManagerSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun syntheticId(seq: Long): UUID = UUID(
        0x4c504c4d_4c4d4000L or (seq and 0x0FFFL),
        0x8000000000000000UL.toLong() or seq,
    )

    private fun sampleEntry(
        seq: Long,
        name: String,
        rigged: Boolean,
        joints: Int,
        tris: Int,
    ): LocalMeshEntry = LocalMeshEntry(
        id = syntheticId(seq),
        displayName = name,
        sourceFileName = "$name.dae",
        sourceBytes = byteArrayOf(1, 2, 3),
        decodedLods = emptyMap(),
        lodTriangleCounts = mapOf(
            MeshLodTier.HIGH to tris,
            MeshLodTier.MEDIUM to tris / 2,
            MeshLodTier.LOW to tris / 4,
            MeshLodTier.LOWEST to tris / 8,
        ),
        isRigged = rigged,
        jointCount = joints,
        createdAtMs = 1L,
    )

    @Test
    fun rendersTabsCardsLodChipsActionsUndoAndEnforces48dpTargets() {
        val riggedEntry = sampleEntry(1L, "CyberJacket_v4", rigged = true, joints = 26, tris = 14220)
        val staticEntry = sampleEntry(2L, "NeonSign_LOD0", rigged = false, joints = 0, tris = 3840)

        var appliedTarget: Pair<Long, UUID>? = null
        var reloadedId: UUID? = null
        var pickedLod: Pair<UUID, MeshLodTier>? = null
        var promotedId: UUID? = null
        var rezzedId: UUID? = null
        var clearedTarget: Long? = null
        var removedId: UUID? = null
        var undoneId: UUID? = null
        var dismissed = false

        val prim = LocalMeshTargetOption(localId = 101L, displayName = "Test Prim")
        val attachment = LocalMeshTargetOption(localId = 202L, displayName = "Jacket Attachment", subtitle = "Chest")
        val bindings = mapOf(
            101L to LocalMeshObjectBinding(
                localId = 101L,
                localMeshId = riggedEntry.id,
                originalSculpt = null,
                originalScale = Vec3(1f, 1f, 1f),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalMeshManagerSheet(
                    entries = listOf(riggedEntry, staticEntry),
                    bindings = bindings,
                    selectedPrim = prim,
                    wornAttachments = listOf(attachment),
                    onAddMesh = { _, _, _, _, _ -> riggedEntry },
                    onReloadMesh = { _, _, _, _, _ -> riggedEntry },
                    onAssignLod = { _, _, _, _, _ -> riggedEntry },
                    onApplyMesh = { localId, meshId ->
                        appliedTarget = localId to meshId
                        true
                    },
                    onClearTargetOverride = { localId ->
                        clearedTarget = localId
                        true
                    },
                    onRezPlaceholder = { meshId ->
                        rezzedId = meshId
                        LocalMeshRegistry.PLACEHOLDER_LOCAL_ID_BASE + 1L
                    },
                    onRemoveMesh = { meshId ->
                        removedId = meshId
                        emptyList<LocalMeshObjectRestore>()
                    },
                    onUndoRemoveMesh = { entry, _ ->
                        undoneId = entry.id
                    },
                    onPromoteToUpload = { meshId -> promotedId = meshId },
                    onDismiss = { dismissed = true },
                    onRequestLodPickOverride = { meshId, tier -> pickedLod = meshId to tier },
                    onRequestReloadPickOverride = { entry -> reloadedId = entry.id },
                )
            }
        }

        // Title & target bar
        composeRule.onNodeWithTag("local_mesh_title").assertIsDisplayed()
        composeRule.onNodeWithTag("local_mesh_tab_selected_prim").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("local_mesh_tab_worn_attachment").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("local_mesh_add_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("local_mesh_auto_reload_switch").assertHeightIsAtLeast(48.dp)

        // Target caption shows Selected Prim initially, switches to Worn Attachment on tab click
        composeRule.onNodeWithTag("local_mesh_target_caption").assertTextContains("Test Prim", substring = true)
        composeRule.onNodeWithTag("local_mesh_tab_worn_attachment").performClick()
        composeRule.onNodeWithTag("local_mesh_target_caption").assertTextContains("Jacket Attachment", substring = true)

        // Apply rigged mesh to worn attachment
        composeRule.onNodeWithTag("local_mesh_apply_${riggedEntry.id}").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(202L to riggedEntry.id, appliedTarget)

        // Tap Medium LOD chip
        composeRule.onNodeWithTag("local_mesh_lod_${riggedEntry.id}_medium").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(riggedEntry.id to MeshLodTier.MEDIUM, pickedLod)

        // Tap Reload and Upload
        composeRule.onNodeWithTag("local_mesh_reload_${riggedEntry.id}").performClick()
        assertEquals(riggedEntry.id, reloadedId)
        composeRule.onNodeWithTag("local_mesh_upload_${riggedEntry.id}").performClick()
        assertEquals(riggedEntry.id, promotedId)

        // Tap Remove and Undo banner
        composeRule.onNodeWithTag("local_mesh_remove_${riggedEntry.id}").performClick()
        assertEquals(riggedEntry.id, removedId)
        composeRule.onNodeWithTag("local_mesh_undo_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("local_mesh_undo_button").assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals(riggedEntry.id, undoneId)

        // Switch back to Selected Prim and verify Clear + Rez Placeholder + Close
        composeRule.onNodeWithTag("local_mesh_tab_selected_prim").performClick()
        composeRule.onNodeWithTag("local_mesh_clear_button").assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(101L, clearedTarget)

        composeRule.onNodeWithTag("local_mesh_rez_placeholder_button").assertIsEnabled().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(riggedEntry.id, rezzedId)

        composeRule.onNodeWithText("CyberJacket_v4").assertIsDisplayed()
        composeRule.onNodeWithTag("local_mesh_close_button").assertHeightIsAtLeast(48.dp).performClick()
        assertTrue(dismissed)
    }

    @Test
    fun resolveLocalMeshMaxFileBytesUsesConstrainedTierBudgetAndCapsStandardAt32MiB() {
        assertEquals(
            LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
            resolveLocalMeshMaxFileBytes(LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES),
        )
        assertEquals(
            LOCAL_MESH_MAX_FILE_BYTES,
            resolveLocalMeshMaxFileBytes(LocalMeshRegistry.DEFAULT_MAX_TOTAL_BYTES),
        )
    }

    @Test
    fun readSafMeshBytesRejectsOversizedReportedSizeWithoutOpeningStream() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val authority = "app.linkpoint.test.localmesh.oversized"
        val provider = FakeSafMeshProvider(
            displayName = "too_big.glb",
            reportedSize = 20L * 1024L * 1024L,
            payloadFile = null,
        )
        val _ = Robolectric.buildContentProvider(FakeSafMeshProvider::class.java)
            .create(ProviderInfo().apply { this.authority = authority })
        FakeSafMeshProvider.registry[authority] = provider
        try {
            val uri = "content://$authority/document/too_big.glb".toUri()
            val result = readSafMeshBytes(ctx, uri, maxBytes = LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES)
            assertTrue(result is SafMeshReadResult.FileTooLarge)
            val tooLarge = result as SafMeshReadResult.FileTooLarge
            assertEquals(LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES, tooLarge.maxBytes)
            assertEquals(20L * 1024L * 1024L, tooLarge.reportedSizeBytes)
            assertFalse("Oversized SAF document must be rejected before openInputStream()", provider.openedStream)
        } finally {
            val _ = FakeSafMeshProvider.registry.remove(authority)
        }
    }

    @Test
    fun readSafMeshBytesPreSizesKnownLengthAndBoundsUnknownOrUnderReportedStreams() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File.createTempFile("local_mesh_saf_test", ".dae", ctx.cacheDir)
        try {
            val payload = ByteArray(1024) { idx -> (idx % 127).toByte() }
            tempFile.writeBytes(payload)

            // 1. Exact reported size succeeds with exact byte payload.
            val exactAuthority = "app.linkpoint.test.localmesh.exact"
            val exactProvider = FakeSafMeshProvider(
                displayName = "exact.dae",
                reportedSize = payload.size.toLong(),
                payloadFile = tempFile,
            )
            val _ = Robolectric.buildContentProvider(FakeSafMeshProvider::class.java)
                .create(ProviderInfo().apply { this.authority = exactAuthority })
            FakeSafMeshProvider.registry[exactAuthority] = exactProvider
            try {
                val res = readSafMeshBytes(ctx, "content://$exactAuthority/exact.dae".toUri(), maxBytes = 2048L)
                assertTrue(res is SafMeshReadResult.Success)
                val ok = res as SafMeshReadResult.Success
                assertEquals("exact.dae", ok.displayName)
                assertArrayEquals(payload, ok.bytes)
                assertTrue(exactProvider.openedStream)
            } finally {
                val _ = FakeSafMeshProvider.registry.remove(exactAuthority)
            }

            // 2. Unknown size (null OpenableColumns.SIZE) enforces bounded read limit.
            val unknownAuthority = "app.linkpoint.test.localmesh.unknown"
            val unknownProvider = FakeSafMeshProvider(
                displayName = "unknown.dae",
                reportedSize = null,
                payloadFile = tempFile,
            )
            val _ = Robolectric.buildContentProvider(FakeSafMeshProvider::class.java)
                .create(ProviderInfo().apply { this.authority = unknownAuthority })
            FakeSafMeshProvider.registry[unknownAuthority] = unknownProvider
            try {
                val res = readSafMeshBytes(ctx, "content://$unknownAuthority/unknown.dae".toUri(), maxBytes = 512L)
                assertTrue(res is SafMeshReadResult.FileTooLarge)
                assertEquals(512L, (res as SafMeshReadResult.FileTooLarge).maxBytes)
            } finally {
                val _ = FakeSafMeshProvider.registry.remove(unknownAuthority)
            }

            // 3. Under-reported size that actually streams more than maxBytes is rejected.
            val underAuthority = "app.linkpoint.test.localmesh.underreported"
            val underProvider = FakeSafMeshProvider(
                displayName = "under.dae",
                reportedSize = 256L,
                payloadFile = tempFile,
            )
            val _ = Robolectric.buildContentProvider(FakeSafMeshProvider::class.java)
                .create(ProviderInfo().apply { this.authority = underAuthority })
            FakeSafMeshProvider.registry[underAuthority] = underProvider
            try {
                val res = readSafMeshBytes(ctx, "content://$underAuthority/under.dae".toUri(), maxBytes = 512L)
                assertTrue(res is SafMeshReadResult.FileTooLarge)
                assertEquals(512L, (res as SafMeshReadResult.FileTooLarge).maxBytes)
            } finally {
                val _ = FakeSafMeshProvider.registry.remove(underAuthority)
            }
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun reloadDisplaysDedicatedLocalizedSizeLimitErrorInsteadOfParseFailed() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val authority = "app.linkpoint.test.localmesh.sheetreload"
        val provider = FakeSafMeshProvider(
            displayName = "giant.glb",
            reportedSize = 24L * 1024L * 1024L,
            payloadFile = null,
        )
        val _ = Robolectric.buildContentProvider(FakeSafMeshProvider::class.java)
            .create(ProviderInfo().apply { this.authority = authority })
        FakeSafMeshProvider.registry[authority] = provider
        try {
            val uriStr = "content://$authority/document/giant.glb"
            val entry = LocalMeshEntry(
                id = syntheticId(9L),
                displayName = "GiantMesh",
                sourceFileName = "giant.glb",
                sourceBytes = byteArrayOf(1, 2, 3),
                decodedLods = emptyMap(),
                lodTriangleCounts = mapOf(MeshLodTier.HIGH to 100),
                sourceUri = uriStr,
                createdAtMs = 1L,
            )
            var reloadCalled = false
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalMeshManagerSheet(
                        entries = listOf(entry),
                        bindings = emptyMap(),
                        selectedPrim = null,
                        wornAttachments = emptyList(),
                        onAddMesh = { _, _, _, _, _ -> throw LocalMeshBudgetExceededException(16L * 1024L * 1024L) },
                        onReloadMesh = { _, _, _, _, _ ->
                            reloadCalled = true
                            entry
                        },
                        onAssignLod = { _, _, _, _, _ -> entry },
                        onApplyMesh = { _, _ -> true },
                        onClearTargetOverride = { true },
                        onRezPlaceholder = { null },
                        onRemoveMesh = { emptyList() },
                        onUndoRemoveMesh = { _, _ -> },
                        onPromoteToUpload = {},
                        onDismiss = {},
                        maxFileBytesProvider = { LocalMeshRegistry.CONSTRAINED_MAX_TOTAL_BYTES },
                    )
                }
            }

            composeRule.onNodeWithTag("local_mesh_reload_${entry.id}").performClick()
            composeRule.waitForIdle()

            val expectedError = ctx.getString(BuildStudioR.string.world_local_mesh_file_too_large, 16L)
            composeRule.onNodeWithText(expectedError).assertIsDisplayed()
            assertFalse("Oversized SAF reload must not invoke onReloadMesh", reloadCalled)
            assertFalse("Oversized SAF reload must not open input stream", provider.openedStream)
        } finally {
            val _ = FakeSafMeshProvider.registry.remove(authority)
        }
    }

    internal class FakeSafMeshProvider(
        private val displayName: String = "mesh.dae",
        private val reportedSize: Long? = null,
        private val payloadFile: File? = null,
    ) : ContentProvider() {
        var openedStream: Boolean = false

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val delegate = registry[uri.authority] ?: this
            val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
            val cursor = MatrixCursor(cols)
            val row = Array<Any?>(cols.size) { idx ->
                when (cols[idx]) {
                    OpenableColumns.DISPLAY_NAME -> delegate.displayName
                    OpenableColumns.SIZE -> delegate.reportedSize
                    else -> null
                }
            }
            cursor.addRow(row)
            return cursor
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            val delegate = registry[uri.authority] ?: this
            delegate.openedStream = true
            val file = delegate.payloadFile ?: return null
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri): String = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        companion object {
            val registry = HashMap<String, FakeSafMeshProvider>()
        }
    }
}
