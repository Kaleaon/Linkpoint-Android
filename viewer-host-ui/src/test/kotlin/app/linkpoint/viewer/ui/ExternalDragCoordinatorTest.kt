package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.InboundShareResult
import app.linkpoint.viewer.StagedShareImageBatchResult
import app.linkpoint.viewer.StagedShareImageResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

class ExternalDragCoordinatorTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")

    private fun testPickHit(
        localId: Long = 42L,
        fullId: UUID = UUID.randomUUID(),
        faceIndex: Int = 2,
        isAvatar: Boolean = false,
    ): PickHit = PickHit(
        obj = SimObject(
            localId = localId,
            fullId = fullId,
            pcode = if (isAvatar) 47 else 9,
        ),
        distance = 3.5f,
        worldPoint = Vec3(128f, 128f, 25f),
        localPoint = Vec3.ZERO,
        faceIndex = faceIndex,
        uv = Vec3.ZERO,
        isAvatar = isAvatar,
        fullId = fullId,
    )

    private fun testInspectInfo(
        ownerId: UUID = selfId,
        ownerMask: Long = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
    ): ObjectPropertiesInfo = ObjectPropertiesInfo(
        objectId = UUID.randomUUID(),
        ownerId = ownerId,
        ownerMask = ownerMask,
    )

    @Test
    fun classifyMimeTypesAcceptsSupportedExternalTypesAndIgnoresInternalInventory() {
        assertEquals(ExternalDragKind.IMAGE, ExternalDragCoordinator.classifyMimeTypes(setOf("image/png")))
        assertEquals(ExternalDragKind.IMAGE, ExternalDragCoordinator.classifyMimeTypes(setOf("IMAGE/JPEG")))
        assertEquals(ExternalDragKind.IMAGE, ExternalDragCoordinator.classifyMimeTypes(setOf("image/*")))
        assertEquals(ExternalDragKind.TEXT, ExternalDragCoordinator.classifyMimeTypes(setOf("text/plain")))
        assertEquals(ExternalDragKind.URI_LIST, ExternalDragCoordinator.classifyMimeTypes(setOf("text/uri-list")))
        assertEquals(
            ExternalDragKind.URI_LIST,
            ExternalDragCoordinator.classifyMimeTypes(setOf("text/plain", "text/uri-list")),
        )

        // Internal Linkpoint inventory drags must stay on InventoryDragPayload routing.
        assertNull(
            ExternalDragCoordinator.classifyMimeTypes(setOf(InventoryDragPayload.MIME_TYPE_INVENTORY_ITEM)),
        )
        assertNull(
            ExternalDragCoordinator.classifyMimeTypes(
                setOf(InventoryDragPayload.MIME_TYPE_INVENTORY_ITEM, "text/plain"),
            ),
        )

        // Out-of-scope MIME types (3D mesh, audio, video, binary) are rejected.
        assertNull(ExternalDragCoordinator.classifyMimeTypes(emptySet()))
        assertNull(ExternalDragCoordinator.classifyMimeTypes(setOf("audio/mpeg")))
        assertNull(ExternalDragCoordinator.classifyMimeTypes(setOf("model/gltf-binary")))
        assertNull(ExternalDragCoordinator.classifyMimeTypes(setOf("model/vnd.collada+xml")))
        assertNull(ExternalDragCoordinator.classifyMimeTypes(setOf("application/octet-stream")))
    }

    @Test
    fun sanitizeUriListTextStripsRfc2483CommentsAndBlankLines() {
        val raw = "# Link to sandbox\n\n  secondlife://Ahern/128/128/24  \n# trailing comment\n"
        assertEquals("secondlife://Ahern/128/128/24", ExternalDragCoordinator.sanitizeUriListText(raw))
    }

    @Test
    fun parseExternalTextDropRecognizesSlurlsPlainTextAndRejectsBlank() {
        val slurlResult = ExternalDragCoordinator.parseExternalTextDrop(
            rawText = "# Comment\nhttps://maps.secondlife.com/secondlife/Ahern/128/128/24",
            isUriList = true,
        )
        assertTrue(slurlResult is ExternalTextDropResult.Slurl)
        assertEquals(
            "https://maps.secondlife.com/secondlife/Ahern/128/128/24",
            (slurlResult as ExternalTextDropResult.Slurl).slurl,
        )

        val plainResult = ExternalDragCoordinator.parseExternalTextDrop(
            rawText = "  Meet me at the courtyard!  ",
            isUriList = false,
        )
        assertEquals(ExternalTextDropResult.PlainText("Meet me at the courtyard!"), plainResult)

        assertEquals(
            ExternalTextDropResult.EmptyOrUnsupported,
            ExternalDragCoordinator.parseExternalTextDrop(rawText = "# only comment\n   ", isUriList = true),
        )
        assertEquals(
            ExternalTextDropResult.EmptyOrUnsupported,
            ExternalDragCoordinator.parseExternalTextDrop(rawText = null, isUriList = false),
        )
    }

    @Test
    fun parseExternalImageDropEnforcesSchemeOwnPackageAndBatchCap() {
        val validSingle = ExternalDragCoordinator.parseExternalImageDrop(
            uriStrings = listOf("content://com.google.android.apps.photos.contentprovider/0/1/photo.png"),
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(validSingle is InboundShareResult.SharedImage)

        val ownPackageRejected = ExternalDragCoordinator.parseExternalImageDrop(
            uriStrings = listOf("content://app.linkpoint.viewer.fileprovider/cache/secret.png"),
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(ownPackageRejected is InboundShareResult.InvalidUri)

        val fileSchemeRejected = ExternalDragCoordinator.parseExternalImageDrop(
            uriStrings = listOf("file:///sdcard/DCIM/photo.png"),
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(fileSchemeRejected is InboundShareResult.InvalidUri)

        val twelveUris = (1..12).map { idx ->
            "content://com.example.gallery/media/$idx"
        }
        val batchParsed = ExternalDragCoordinator.parseExternalImageDrop(
            uriStrings = twelveUris,
            ownPackageName = "app.linkpoint.viewer",
        )
        assertTrue(batchParsed is InboundShareResult.SharedImageBatch)
        val batch = batchParsed as InboundShareResult.SharedImageBatch
        assertEquals(10, batch.uriStrings.size)
        assertEquals(2, batch.truncatedCount)
    }

    @Test
    fun stageExternalImageDropWithHooksAlwaysReleasesPermissionsAndCleansUpOnFailure() = runTest {
        val tempFile = Files.createTempFile("ext_drop_single", ".png").toFile()
        try {
            var released = 0
            val ready = ExternalDragCoordinator.stageExternalImageDropWithHooks(
                uriStrings = listOf("content://com.example.gallery/image/1"),
                ownPackageName = "app.linkpoint.viewer",
                releasePermissions = { released++ },
                stageSingle = {
                    StagedShareImageResult.Ready(
                        file = tempFile,
                        displayName = "stone_brick.png",
                        byteSize = 1024L,
                    )
                },
                stageBatch = { error("not used") },
            )
            assertEquals(1, released)
            assertTrue(ready is ExternalImageStageOutcome.SingleReady)
            assertTrue("Handed-off file should remain on disk", tempFile.exists())

            var releasedTooLarge = 0
            val tooLarge = ExternalDragCoordinator.stageExternalImageDropWithHooks(
                uriStrings = listOf("content://com.example.gallery/image/2"),
                ownPackageName = "app.linkpoint.viewer",
                releasePermissions = { releasedTooLarge++ },
                stageSingle = { StagedShareImageResult.TooLarge(maxBytes = 20L * 1024 * 1024) },
                stageBatch = { error("not used") },
            )
            assertEquals(1, releasedTooLarge)
            assertTrue(tooLarge is ExternalImageStageOutcome.TooLarge)

            var releasedInvalid = 0
            val invalid = ExternalDragCoordinator.stageExternalImageDropWithHooks(
                uriStrings = listOf("file:///etc/passwd"),
                ownPackageName = "app.linkpoint.viewer",
                releasePermissions = { releasedInvalid++ },
                stageSingle = { error("should not stage invalid URI") },
                stageBatch = { error("not used") },
            )
            assertEquals(1, releasedInvalid)
            assertTrue(invalid is ExternalImageStageOutcome.InvalidUri)

            // Batch with zero ready items cleans up batchDir and releases permissions.
            val batchDir = Files.createTempDirectory("ext_drop_batch").toFile()
            var releasedBatch = 0
            var deletedDir: String? = null
            val batchTooLarge = ExternalDragCoordinator.stageExternalImageDropWithHooks(
                uriStrings = listOf(
                    "content://com.example.gallery/image/1",
                    "content://com.example.gallery/image/2",
                ),
                ownPackageName = "app.linkpoint.viewer",
                releasePermissions = { releasedBatch++ },
                stageSingle = { error("not used") },
                stageBatch = {
                    StagedShareImageBatchResult(
                        batchDir = batchDir,
                        readyItems = emptyList(),
                        oversizedCount = 2,
                        errorCount = 0,
                    )
                },
                deleteBatchDir = { dir ->
                    deletedDir = dir
                    val _ = File(dir).deleteRecursively()
                },
            )
            assertEquals(1, releasedBatch)
            assertEquals(batchDir.absolutePath, deletedDir)
            assertFalse(batchDir.exists())
            assertTrue(batchTooLarge is ExternalImageStageOutcome.TooLarge)

            // Cancellation during staging still releases permissions.
            var releasedOnCancel = 0
            var caughtCancel = false
            try {
                val _ = ExternalDragCoordinator.stageExternalImageDropWithHooks(
                    uriStrings = listOf("content://com.example.gallery/image/3"),
                    ownPackageName = "app.linkpoint.viewer",
                    releasePermissions = { releasedOnCancel++ },
                    stageSingle = { throw CancellationException("drag aborted") },
                    stageBatch = { error("not used") },
                )
            } catch (_: CancellationException) {
                caughtCancel = true
            }
            assertTrue(caughtCancel)
            assertEquals(1, releasedOnCancel)

            // Successful batch handoff keeps batchDir intact and reports truncation.
            val okBatchDir = Files.createTempDirectory("ext_drop_ok_batch").toFile()
            val okFile = File(okBatchDir, "img_0.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            var releasedOkBatch = 0
            var deletedOkDir = false
            try {
                val okBatch = ExternalDragCoordinator.stageExternalImageDropWithHooks(
                    uriStrings = (1..11).map { "content://com.example.gallery/image/$it" },
                    ownPackageName = "app.linkpoint.viewer",
                    releasePermissions = { releasedOkBatch++ },
                    stageSingle = { error("not used") },
                    stageBatch = {
                        StagedShareImageBatchResult(
                            batchDir = okBatchDir,
                            readyItems = listOf(
                                StagedShareImageResult.Ready(
                                    file = okFile,
                                    displayName = "img_0.png",
                                    byteSize = 3L,
                                ),
                            ),
                            oversizedCount = 0,
                            errorCount = 0,
                        )
                    },
                    deleteBatchDir = { deletedOkDir = true },
                )
                assertEquals(1, releasedOkBatch)
                assertFalse(deletedOkDir)
                assertTrue(okBatch is ExternalImageStageOutcome.BatchReady)
                val readyBatch = okBatch as ExternalImageStageOutcome.BatchReady
                assertEquals(1, readyBatch.truncatedCount)
                assertEquals(1, readyBatch.items.size)
            } finally {
                val _ = okBatchDir.deleteRecursively()
            }
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun resolveExternalWorldDropPreviewMatchesPrimPermissionsRlvaAndConnection() {
        val hit = testPickHit(localId = 77L, faceIndex = 2)
        val modifiableInfo = testInspectInfo(ownerId = selfId)
        val unmodifiableInfo = testInspectInfo(
            ownerId = otherId,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )

        // Modifiable prim face -> UploadExternalTextureToPrim
        val primAction = CockpitDropRouter.resolveExternalWorldDropPreview(
            kind = ExternalDragKind.IMAGE,
            isConnected = true,
            hit = hit,
            hitTargetName = "Courtyard Wall",
            hitInspectInfo = modifiableInfo,
            selfId = selfId,
            activeGroupId = null,
            rlvaEnabled = false,
            rlvaAllowsEdit = true,
        )
        assertTrue(primAction is WorldDropAction.UploadExternalTextureToPrim)
        val primUpload = primAction as WorldDropAction.UploadExternalTextureToPrim
        assertEquals(77L, primUpload.targetLocalId)
        assertEquals(2, primUpload.faceIndex)

        // RLVa edit restriction -> fallback to Inventory upload
        val rlvaFallback = CockpitDropRouter.resolveExternalWorldDropPreview(
            kind = ExternalDragKind.IMAGE,
            isConnected = true,
            hit = hit,
            hitTargetName = "Courtyard Wall",
            hitInspectInfo = modifiableInfo,
            selfId = selfId,
            activeGroupId = null,
            rlvaEnabled = true,
            rlvaAllowsEdit = false,
        )
        assertTrue(rlvaFallback is WorldDropAction.UploadExternalTextureToInventory)

        // Unmodifiable prim -> fallback to Inventory upload
        val noModFallback = CockpitDropRouter.resolveExternalWorldDropPreview(
            kind = ExternalDragKind.IMAGE,
            isConnected = true,
            hit = hit,
            hitTargetName = "Someone Else's Wall",
            hitInspectInfo = unmodifiableInfo,
            selfId = selfId,
            activeGroupId = null,
            rlvaEnabled = false,
            rlvaAllowsEdit = true,
        )
        assertTrue(noModFallback is WorldDropAction.UploadExternalTextureToInventory)

        // Terrain / empty space (null hit) -> Inventory upload
        val terrainAction = CockpitDropRouter.resolveExternalWorldDropPreview(
            kind = ExternalDragKind.IMAGE,
            isConnected = true,
            hit = null,
            hitTargetName = null,
            hitInspectInfo = null,
            selfId = selfId,
            activeGroupId = null,
            rlvaEnabled = false,
            rlvaAllowsEdit = true,
        )
        assertTrue(terrainAction is WorldDropAction.UploadExternalTextureToInventory)

        // Disconnected -> Rejected
        val disconnectedAction = CockpitDropRouter.resolveExternalWorldDropPreview(
            kind = ExternalDragKind.IMAGE,
            isConnected = false,
            hit = hit,
            hitTargetName = "Courtyard Wall",
            hitInspectInfo = modifiableInfo,
            selfId = selfId,
            activeGroupId = null,
            rlvaEnabled = false,
            rlvaAllowsEdit = true,
        )
        assertTrue(disconnectedAction is WorldDropAction.Rejected)

        // Text / URI list -> TeleportExternalSlurl
        val slurlAction = CockpitDropRouter.resolveExternalWorldDropPreview(
            kind = ExternalDragKind.URI_LIST,
            isConnected = true,
            hit = null,
            hitTargetName = null,
            hitInspectInfo = null,
            selfId = selfId,
            activeGroupId = null,
            rlvaEnabled = false,
            rlvaAllowsEdit = true,
        )
        assertTrue(slurlAction is WorldDropAction.TeleportExternalSlurl)
    }

    @Test
    fun resolveExternalChatDropPreviewAndChannelLabelsWorkAcrossChannels() {
        val localLabel = CockpitDropRouter.resolveActiveChatTargetLabel(
            activeSubView = "local",
            openImRecipient = null,
            openConferenceTitle = null,
            openGroupName = null,
        )
        assertEquals(UiText.StringResource(UiComponentsR.string.chat_drop_channel_local), localLabel)

        val imLabel = CockpitDropRouter.resolveActiveChatTargetLabel(
            activeSubView = "im",
            openImRecipient = otherId to "Aria Linden",
            openConferenceTitle = null,
            openGroupName = null,
        )
        assertEquals(UiText.StringResource(UiComponentsR.string.chat_drop_channel_im_with, "Aria Linden"), imLabel)

        val groupLabel = CockpitDropRouter.resolveActiveChatTargetLabel(
            activeSubView = "group",
            openImRecipient = null,
            openConferenceTitle = null,
            openGroupName = "Builders Guild",
        )
        assertEquals(UiText.DynamicString("Builders Guild"), groupLabel)

        val textPreview = CockpitDropRouter.resolveExternalChatDropPreview(
            kind = ExternalDragKind.TEXT,
            targetChannelLabel = imLabel,
        )
        assertTrue(textPreview is ChatDropAction.InsertExternalText)

        val imagePreview = CockpitDropRouter.resolveExternalChatDropPreview(
            kind = ExternalDragKind.IMAGE,
            targetChannelLabel = localLabel,
        )
        assertTrue(imagePreview is ChatDropAction.UploadExternalImage)

        assertEquals(
            "Check this out secondlife://Ahern/128/128/24",
            CockpitDropRouter.appendTextToDraft("Check this out ", " secondlife://Ahern/128/128/24 "),
        )
    }
}
