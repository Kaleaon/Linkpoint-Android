package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * Offline Robolectric Compose UI tests verifying:
 * 1. `AssetUploadScreen` exposes `Capture Camera` under the Image tab and `Record Mic` under the
 *    Sound tab with accessible `>= 48.dp` touch targets.
 * 2. Promoting a session Local Texture pre-fills `AssetUploadScreen` and displays the promotion banner.
 * 3. `LocalTexturePickerSheet` displays zero-permission Photo Picker, on-demand Capture Camera, and
 *    active session Local Texture entries with Apply, Upload Texture, and Remove controls.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class CameraMicLocalTextureComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun uploadStudioShowsCaptureCameraAndRecordMicButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AssetUploadScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Switch to Image tab -> Capture Camera button appears alongside Photo Picker & Files
        composeRule.onNodeWithTag("upload_kind_image").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("upload_capture_camera_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("upload_pick_photo_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Switch to Sound tab -> Record Mic button appears alongside File Picker
        composeRule.onNodeWithTag("upload_kind_sound").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("upload_record_mic_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("upload_pick_file_btn")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun uploadStudioPreFillsLocalTexturePromotionBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val pngBytes = LocalTextureBitmapHelper.encodeBitmapToPngBytes(
            android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888),
        )
        val (entry, _) = host.session.localTextures.register(
            displayName = "Mossy Stone",
            width = 16,
            height = 16,
            rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x55 },
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        try {
            host.promoteLocalTextureToUpload(entry.id)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AssetUploadScreen(host = host)
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("upload_local_texture_promoted_banner").assertIsDisplayed()
        } finally {
            host.clearAllLocalTextures()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun localTexturePickerSheetRendersActionsAndHandlesApplyAndUpload() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val pngBytes = LocalTextureBitmapHelper.encodeBitmapToPngBytes(
            android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888),
        )
        val (entry, _) = host.session.localTextures.register(
            displayName = "Wood Plank",
            width = 16,
            height = 16,
            rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x77 },
            hasAlpha = false,
            pngBytes = pngBytes,
        )
        var appliedEntry: LocalTextureEntry? = null
        var promotedId: UUID? = null
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LocalTexturePickerSheet(
                        host = host,
                        onApplyLocalTexture = { appliedEntry = it },
                        onPromoteToUpload = { promotedId = it },
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("local_texture_pick_photo_btn")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("local_texture_capture_camera_btn")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            composeRule.onNodeWithTag("local_texture_apply_btn").performClick()
            composeRule.waitForIdle()
            assertEquals(entry.id, appliedEntry?.id)

            composeRule.onNodeWithTag("local_texture_upload_btn").performClick()
            composeRule.waitForIdle()
            assertEquals(entry.id, promotedId)
        } finally {
            host.clearAllLocalTextures()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun constrainedRegisterBitmapCapsTo256WithoutResidentPngAndPromotesLazily() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val constrainedRegistry = LocalTextureRegistry.forDeviceTier(DeviceTier.CONSTRAINED)
        val source1024 = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        try {
            val (entry, _) = LocalTextureBitmapHelper.registerBitmap(
                registry = constrainedRegistry,
                bitmap = source1024,
                displayName = "Constrained Photo",
            )
            assertEquals(256, entry.width)
            assertEquals(256, entry.height)
            assertEquals(0, entry.pngBytes.size)
            assertTrue(constrainedRegistry.totalResidentBytes <= LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES)

            // Thumbnail rasterizes from RGBA8 mip chain sized to 44dp target without needing pngBytes.
            val thumb = LocalTextureBitmapHelper.createThumbnailBitmap(entry, targetSizePx = 88)
            assertNotNull(thumb)
            assertTrue(thumb!!.width <= 88 && thumb.height <= 88)
            thumb.recycle()

            // Lazy PNG encoding supplies valid PNG bytes for Upload Studio promotion.
            val lazyPng = LocalTextureBitmapHelper.encodeTextureDataToPngBytes(entry.textureData)
            assertTrue("Lazy PNG bytes must be non-empty", lazyPng.isNotEmpty())

            // Promote an entry with empty pngBytes into Upload Studio and verify the promotion banner renders.
            val (sessionEntry, _) = host.session.localTextures.register(
                displayName = "Lazy Upload",
                width = 16,
                height = 16,
                rgbaBottomUp = ByteArray(16 * 16 * 4) { 0x66 },
                hasAlpha = false,
                pngBytes = ByteArray(0),
            )
            assertEquals(0, sessionEntry.pngBytes.size)
            host.promoteLocalTextureToUpload(sessionEntry.id)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AssetUploadScreen(host = host)
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("upload_local_texture_promoted_banner").assertIsDisplayed()
        } finally {
            if (!source1024.isRecycled) source1024.recycle()
            host.clearAllLocalTextures()
        }
    }

    @Test
    fun registerUriEnforcesStreamByteCapAndSubsamplesAgainstTierMaxDimension() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val constrainedRegistry = LocalTextureRegistry.forDeviceTier(DeviceTier.CONSTRAINED)

        // Subsample calculation targets tier maxDimension (256) rather than hardcoded 2048.
        assertEquals(4, LocalTextureBitmapHelper.computeSubsampleSize(1024, 1024, constrainedRegistry.maxDimension))
        assertEquals(8, LocalTextureBitmapHelper.computeSubsampleSize(2048, 2048, constrainedRegistry.maxDimension))
        assertEquals(1, LocalTextureBitmapHelper.computeSubsampleSize(1024, 1024, LocalTextureRegistry.MAX_DIMENSION))

        val tempFile = File.createTempFile("local-tex-uri-test", ".png", app.cacheDir)
        try {
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            tempFile.writeBytes(LocalTextureBitmapHelper.encodeBitmapToPngBytes(bmp))
            bmp.recycle()
            val uri = Uri.fromFile(tempFile)

            // Reject when file exceeds maxInputBytes.
            val rejected = LocalTextureBitmapHelper.registerUri(
                context = app,
                registry = constrainedRegistry,
                uri = uri,
                displayName = "Too Big",
                maxInputBytes = 16L,
            )
            assertNull("Oversized URI stream must be rejected", rejected)

            // Succeed when within maxInputBytes.
            val accepted = LocalTextureBitmapHelper.registerUri(
                context = app,
                registry = constrainedRegistry,
                uri = uri,
                displayName = "Valid File",
                maxInputBytes = 1024L * 1024L,
            )
            assertNotNull("Valid URI within byte cap must register", accepted)
            assertEquals(0, accepted!!.first.pngBytes.size)
        } finally {
            val _ = tempFile.delete()
        }
    }

    @Test
    fun viewerHostTrimMemoryTrimsLocalTexturesAndRestoresBoundFaces() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalServerTex = UUID.fromString("12345678-1234-1234-1234-123456789abc")
        val primLocalId = 9001L
        try {
            host.clearAllLocalTextures()
            val te = TextureEntry(
                default = FaceAppearance(originalServerTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                faces = mapOf(0 to FaceAppearance(originalServerTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
            )
            host.session.scene.putForTest(
                SimObject(
                    localId = primLocalId,
                    fullId = UUID.randomUUID(),
                    parentId = 0L,
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(1f, 1f, 1f),
                    textures = te,
                ),
            )
            val targetCount = (host.session.localTextures.maxEntries / 2) + 2
            val registered = (0 until targetCount).map { idx ->
                val (e, _) = host.session.localTextures.register(
                    displayName = "Trim $idx",
                    width = 32,
                    height = 32,
                    rgbaBottomUp = ByteArray(32 * 32 * 4) { 0x44 },
                    hasAlpha = false,
                )
                e
            }
            assertTrue(host.session.localTextures.bindFace(primLocalId, 0, registered.last().id, originalServerTex))
            host.session.scene.updateObjectLocal(primLocalId) { obj ->
                val cur = obj.textures!!
                obj.copy(textures = cur.withFace(0, cur.face(0).copy(textureId = registered.last().id)))
            }

            // NORMAL trim halves entry count.
            host.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(host.session.localTextures.maxEntries / 2, host.session.localTextures.size)

            // AGGRESSIVE trim clears all local textures and restores bound prim face locally.
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0, host.session.localTextures.size)
            assertEquals(originalServerTex, host.session.scene.get(primLocalId)!!.textures!!.face(0).textureId)
        } finally {
            host.clearAllLocalTextures()
        }
    }
}
