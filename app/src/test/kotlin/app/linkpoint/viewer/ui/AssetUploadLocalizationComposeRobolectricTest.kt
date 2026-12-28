package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AssetUploadLocalizationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private enum class PreviewPanel {
        QUOTE_TRAY,
        PIPELINE_CARD,
        NON_MESH_INSPECTION,
    }

    private fun sampleQuote(uploadPrice: Int): AssetUploadQuote = AssetUploadQuote(
        assetType = "texture",
        inventoryType = "texture",
        assetTypeCode = 0,
        invTypeCode = 0,
        folderId = UUID.randomUUID(),
        name = "test_asset",
        description = "",
        nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
        uploaderUrl = "https://sim.example.test/upload/quote",
        uploadPrice = uploadPrice,
    )

    private fun assertUploadComposablesLocalizedForCurrentLocale() {
        val ctx = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var panel by mutableStateOf(PreviewPanel.QUOTE_TRAY)
        var quoteState by mutableStateOf<UploadQuoteState>(UploadQuoteState.Idle)
        var uploading by mutableStateOf(false)
        var stage by mutableStateOf(MeshConversionStage.NO_FILE)
        var inspection by mutableStateOf<AssetInspection>(
            AssetInspection.Sound(
                formatLabel = "RIFF WAVE → Ogg Vorbis",
                channels = 1,
                sampleRateHz = 44100,
                bitsPerSample = 16,
                durationSec = 4.2f,
                warning = null,
                byteSize = 16000,
                encodedVorbisBytes = ByteArray(8192),
                wasTranscoded = true,
                formatDescriptor = SoundFormatDescriptor.RiffWaveToOggVorbis,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("dark")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    when (panel) {
                        PreviewPanel.QUOTE_TRAY -> ServerFeeQuoteTray(
                            quoteState = quoteState,
                            balanceLinden = 50000,
                            payloadReadyForQuote = true,
                            canConfirmUpload = quoteState is UploadQuoteState.Quoted,
                            hasUploadCap = true,
                            uploading = uploading,
                            onRequestQuote = {},
                            onConfirmUpload = {},
                            onRefreshBalance = {},
                        )

                        PreviewPanel.PIPELINE_CARD -> ColladaToGltfPipelineCard(
                            fileName = "chair.dae",
                            rawByteSize = 4096,
                            stage = stage,
                            options = ColladaToGltfOptions(),
                            meshInspection = null,
                            onOptionsChanged = {},
                            onRunConversion = {},
                            onExportGlb = {},
                        )

                        PreviewPanel.NON_MESH_INSPECTION -> NonMeshAssetInspectionCard(
                            inspection = inspection,
                            imagePreviewBitmap = null,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. ServerFeeQuoteTray: all 4 CTA states
        val _ = composeRule
            .onNodeWithText(ctx.getString(R.string.commerce_upload_cta_get_fee_quote_first))
            .assertIsDisplayed()

        val paidPriceText = AssetUploadLogic.formatLindenOrPlaceholder(12500)
        quoteState = UploadQuoteState.Quoted(sampleQuote(uploadPrice = 12500))
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithText(ctx.getString(R.string.commerce_upload_cta_confirm_and_pay, paidPriceText))
            .assertIsDisplayed()

        quoteState = UploadQuoteState.Quoted(sampleQuote(uploadPrice = 0))
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithText(ctx.getString(R.string.commerce_upload_cta_confirm_free))
            .assertIsDisplayed()

        uploading = true
        quoteState = UploadQuoteState.Uploading(sampleQuote(uploadPrice = 10))
        composeRule.waitForIdle()
        val _ = composeRule
            .onAllNodesWithText(ctx.getString(R.string.upload_quote_badge_uploading))
            .assertCountEquals(2)

        // 2. PipelineStageBadge: all 6 conversion stages
        panel = PreviewPanel.PIPELINE_CARD
        val stageExpectations = listOf(
            MeshConversionStage.NO_FILE to R.string.commerce_upload_stage_idle,
            MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION to R.string.commerce_upload_stage_needs_gltf_convert,
            MeshConversionStage.CONVERTING_COLLADA_TO_GLTF to R.string.commerce_upload_stage_converting,
            MeshConversionStage.GLTF_READY to R.string.commerce_upload_stage_gltf_2_ready,
            MeshConversionStage.DIRECT_GLTF_READY to R.string.commerce_upload_stage_gltf_ready,
            MeshConversionStage.CONVERSION_FAILED to R.string.commerce_upload_stage_error,
        )
        for ((candidateStage, expectedRes) in stageExpectations) {
            stage = candidateStage
            composeRule.waitForIdle()
            val _ = composeRule
                .onNodeWithText(ctx.getString(expectedRes))
                .assertIsDisplayed()
        }

        // 3. NonMeshAssetInspectionCard: Sound, Animation, and Text (LSL / SLua / Notecard)
        panel = PreviewPanel.NON_MESH_INSPECTION
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_stat_format)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_stat_source_channels)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_audio_channels_mono)).assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(SoundFormatDescriptor.RiffWaveToOggVorbis.formatLocalized(ctx))
            .assertIsDisplayed()

        inspection = AssetInspection.Animation(
            formatLabel = "BVH → SL Binary (.anim)",
            jointCount = 24,
            frameCount = 60,
            durationSec = 2.5f,
            priority = 4,
            warning = null,
            byteSize = 2048,
            isBvhSource = true,
            loop = true,
            encodedAnimBytes = ByteArray(1024),
            formatDescriptor = AnimationFormatDescriptor.BvhToSlBinary,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_stat_skeleton_joints)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_stat_frames)).assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(AnimationFormatDescriptor.BvhToSlBinary.formatLocalized(ctx))
            .assertIsDisplayed()

        inspection = AssetInspection.Text(
            isLslScript = true,
            isSluaScript = false,
            lineCount = 12,
            charCount = 480,
            previewSnippet = "default { state_entry() {} }",
            byteSize = 512,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_detected_type_lsl)).assertIsDisplayed()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_stat_lines_characters)).assertIsDisplayed()

        inspection = AssetInspection.Text(
            isLslScript = false,
            isSluaScript = true,
            lineCount = 5,
            charCount = 120,
            previewSnippet = "ll.Say(0, 'hi')",
            byteSize = 512,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_detected_type_slua)).assertIsDisplayed()

        inspection = AssetInspection.Text(
            isLslScript = false,
            isSluaScript = false,
            lineCount = 3,
            charCount = 42,
            previewSnippet = "Hello world",
            byteSize = 256,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(ctx.getString(R.string.commerce_upload_detected_type_notecard)).assertIsDisplayed()
    }

    private fun assertBulkItemSubtitlesForCurrentLocale() {
        val ctx = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        val oggSoundItem = BulkUploadItem(
            id = 1,
            sourceUri = "content://test/beep.ogg",
            fileName = "beep.ogg",
            assetName = "beep",
            kind = UploadAssetKind.SOUND,
            status = BulkUploadItemStatus.READY,
            inspection = AssetInspection.Sound(
                formatLabel = "Ogg Vorbis (.ogg)",
                channels = 1,
                sampleRateHz = 44100,
                bitsPerSample = null,
                durationSec = 3.0f,
                warning = null,
                byteSize = 1000,
                encodedVorbisBytes = byteArrayOf(1, 2, 3),
                wasTranscoded = false,
                formatDescriptor = SoundFormatDescriptor.OggVorbis,
            ),
            payloadBytes = byteArrayOf(1, 2, 3),
        )
        val oggSubtitle = formatBulkItemSubtitle(ctx, oggSoundItem)
        val expectedDuration = LocaleFormatters.formatDurationSeconds(3.0f, decimals = 1)
        assertTrue(
            "Expected localized Ogg detail in subtitle: $oggSubtitle",
            oggSubtitle.contains(ctx.getString(R.string.upload_bulk_detail_sound_ogg_duration, expectedDuration)),
        )

        val notecardItem = BulkUploadItem(
            id = 2,
            sourceUri = "content://test/readme.txt",
            fileName = "readme.txt",
            assetName = "readme",
            kind = UploadAssetKind.TEXT,
            status = BulkUploadItemStatus.READY,
            inspection = AssetInspection.Text(
                isLslScript = false,
                isSluaScript = false,
                lineCount = 2,
                charCount = 20,
                previewSnippet = "hi",
                byteSize = 64,
            ),
            payloadBytes = byteArrayOf(1, 2, 3),
        )
        val notecardSubtitle = formatBulkItemSubtitle(ctx, notecardItem)
        assertTrue(
            "Expected localized notecard detail in subtitle: $notecardSubtitle",
            notecardSubtitle.contains(ctx.getString(R.string.upload_bulk_detail_text_notecard)),
        )

        val imageItem = BulkUploadItem(
            id = 3,
            sourceUri = "content://test/tile.png",
            fileName = "tile.png",
            assetName = "tile",
            kind = UploadAssetKind.IMAGE,
            status = BulkUploadItemStatus.READY,
            inspection = AssetInspection.Image(
                formatLabel = "PNG",
                widthPx = 512,
                heightPx = 512,
                byteSize = 4096,
                isPowerOfTwo = true,
            ),
            payloadBytes = byteArrayOf(1, 2, 3),
        )
        val imageSubtitle = formatBulkItemSubtitle(ctx, imageItem)
        assertTrue(
            "Expected localized image J2C detail in subtitle: $imageSubtitle",
            imageSubtitle.contains(ctx.getString(R.string.upload_bulk_detail_image_j2c, 512, 512)),
        )
    }

    @Test
    fun englishLocaleRendersLocalizedUploadQuoteTrayBadgesInspectionAndBulkSubtitles() {
        val ctx = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        // Verify exact English copy preservation on paid CTA
        assertEquals(
            "Confirm & Pay L$ 12,500",
            ctx.getString(
                R.string.commerce_upload_cta_confirm_and_pay,
                AssetUploadLogic.formatLindenOrPlaceholder(12500),
            ),
        )
        assertUploadComposablesLocalizedForCurrentLocale()
        assertBulkItemSubtitlesForCurrentLocale()
    }

    @Test
    @Config(qualifiers = "+es")
    fun spanishLocaleRendersLocalizedUploadQuoteTrayBadgesInspectionAndBulkSubtitles() {
        val ctx = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        // Confirm Spanish strings are actually loaded and distinct from English
        assertEquals("Subiendo…", ctx.getString(R.string.upload_quote_badge_uploading))
        assertEquals("Confirmar subida gratuita", ctx.getString(R.string.commerce_upload_cta_confirm_free))
        assertEquals("Obtener cotización primero", ctx.getString(R.string.commerce_upload_cta_get_fee_quote_first))
        assertEquals("Nota (.txt)", ctx.getString(R.string.commerce_upload_detected_type_notecard))
        assertEquals("Nota", ctx.getString(R.string.upload_bulk_detail_text_notecard))

        assertUploadComposablesLocalizedForCurrentLocale()
        assertBulkItemSubtitlesForCurrentLocale()
    }

    @Test
    fun inspectSoundAndAnimationPopulateTypedDescriptorsWhilePreservingFormatLabel() {
        val oggHeader = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0, 0, 0, 0)
        val sound = AssetUploadLogic.inspectSound(oggHeader, "chime.ogg")
        assertEquals("Ogg Vorbis (.ogg)", sound.formatLabel)
        assertEquals(SoundFormatDescriptor.OggVorbis, sound.formatDescriptor)

        val unknownSound = AssetUploadLogic.inspectSound(byteArrayOf(1, 2, 3, 4), "mystery.bin")
        assertEquals("BIN", unknownSound.formatLabel)
        assertEquals(SoundFormatDescriptor.Unknown("BIN"), unknownSound.formatDescriptor)

        val bvhBytes = "HIERARCHY\nROOT Hips\n{\n}\nMOTION\nFrames: 2\nFrame Time: 0.0333\n".toByteArray()
        val bvhAnim = AssetUploadLogic.inspectAnimation(bvhBytes, "wave.bvh")
        assertEquals("Biovision Hierarchy (.bvh)", bvhAnim.formatLabel)
        assertEquals(AnimationFormatDescriptor.BiovisionHierarchy, bvhAnim.formatDescriptor)

        // Valid SL binary animation header (version 1, subVersion 0, priority 4, duration 2.0f)
        val slAnimBytes = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            putShort(1)
            putShort(0)
            putInt(4)
            putFloat(2.0f)
        }.array()
        val slAnim = AssetUploadLogic.inspectAnimation(slAnimBytes, "dance.anim")
        assertEquals("Second Life Binary (.anim v1.0)", slAnim.formatLabel)
        assertEquals(AnimationFormatDescriptor.SlBinary(version = 1, subVersion = 0), slAnim.formatDescriptor)
    }
}
