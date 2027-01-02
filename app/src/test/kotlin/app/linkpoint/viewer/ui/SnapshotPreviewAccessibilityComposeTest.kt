package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotJ2kPayload
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnapshotPreviewAccessibilityComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun hasLiveRegion(expected: LiveRegionMode): SemanticsMatcher = SemanticsMatcher(
        description = "has LiveRegionMode.$expected",
    ) { node ->
        node.config.getOrNull(SemanticsProperties.LiveRegion) == expected
    }

    @Test
    fun deviceSectionAnnouncesSavingAndSharingProgressViaPoliteLiveRegion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var saving = true
        var sharing = false
        val recomposer = androidx.compose.runtime.mutableIntStateOf(0)

        composeRule.setContent {
            val _ = recomposer.intValue
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    SnapshotPreviewDeviceSection(
                        hasValidBitmap = true,
                        retaking = false,
                        savingToDevice = saving,
                        sharingSnapshot = sharing,
                        isBusySubmitting = false,
                        inlineStatus = null,
                        inlineStatusIsError = false,
                        onSaveToDevice = {},
                        onShare = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val savingLabel = app.getString(FeatureWorldToolsR.string.phototools_action_saving)
        val _ = composeRule.onNodeWithTag("snapshot_preview_loading")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assert(hasContentDescription(savingLabel))

        saving = false
        sharing = true
        recomposer.intValue++
        composeRule.waitForIdle()

        val sharingLabel = app.getString(R.string.snapshot_preview_sharing)
        val _ = composeRule.onNodeWithTag("snapshot_preview_loading")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assert(hasContentDescription(sharingLabel))
    }

    @Test
    fun inventorySectionAnnouncesQuotedFeeViaPoliteLiveRegion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val quote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "snapshot",
            assetTypeCode = 0,
            invTypeCode = 15,
            folderId = UUID.randomUUID(),
            name = "Harbor",
            description = "",
            nextOwnerMask = 581632,
            uploaderUrl = "https://sim.example/upload",
            uploadPrice = 10,
            state = "upload",
        )
        val quotedState = SnapshotUploadState.Quoted(
            quote = quote,
            payload = SnapshotJ2kPayload(byteArrayOf(0xFF.toByte(), 0x4F), 16, 16, false),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    SnapshotPreviewInventorySection(
                        host = app.host,
                        rawBitmap = null,
                        photoAlbumName = "Photo Album",
                        uploadState = quotedState,
                        onUploadStateChange = {},
                        hasUploadCap = true,
                        hasValidBitmap = true,
                        isConnected = true,
                        retaking = false,
                        isBusySubmitting = false,
                        sharingSnapshot = false,
                        inlineStatus = null,
                        inlineStatusIsError = false,
                        snapshotName = "Harbor",
                        snapshotDescription = "",
                        showPostcardBadge = false,
                        is360Panorama = false,
                        effectiveResolution = SnapshotResolution.NATIVE,
                        effectiveCustomSize = CustomSnapshotSize(),
                        framingMode = SnapshotFramingMode.CROP,
                        deviceTier = DeviceTier.STANDARD,
                        snapshotMetadata = SnapshotMetadata(),
                        quoteProviderOverride = null,
                        onStartUploadJob = {},
                        onInlineStatus = { _, _ -> },
                        onStatusMessage = {},
                        performHaptic = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val expectedFee = app.getString(R.string.snapshot_preview_fee_quoted, 10)
        val _ = composeRule.onNodeWithTag("snapshot_preview_fee")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assert(hasText(expectedFee))
    }

    @Test
    fun chipAndSegmentedGroupsExposeLocalizedHeadingsAndContentDescriptions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    SnapshotPreviewSheet(
                        host = app.host,
                        rawBitmap = bitmap,
                        selectedFormat = SnapshotFormat.JPEG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("snapshot_preview_destination_row")
                .assert(hasContentDescription(app.getString(R.string.snapshot_preview_destination_group_label)))

            val _ = composeRule.onNodeWithTag("snapshot_preview_framing_group")
                .assert(hasContentDescription(app.getString(R.string.snapshot_preview_framing_group_label)))

            val _ = composeRule.onNodeWithTag("snapshot_preview_resolution_heading")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(hasText(app.getString(R.string.snapshot_preview_resolution_group_label)))
            val _ = composeRule.onNodeWithTag("snapshot_preview_resolution_group")
                .assert(hasContentDescription(app.getString(R.string.snapshot_preview_resolution_group_label)))

            val _ = composeRule.onNodeWithTag("snapshot_preview_format_heading")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(hasText(app.getString(R.string.snapshot_preview_format_group_label)))
            val _ = composeRule.onNodeWithTag("snapshot_preview_format_group")
                .assert(hasContentDescription(app.getString(R.string.snapshot_preview_format_group_label)))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun resolutionAndFormatHeadingsRenderTerminalChromeWithUppercaseHeadingAndDecorativePrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bitmap = createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.TERMINAL,
                ) {
                    SnapshotPreviewSheet(
                        host = app.host,
                        rawBitmap = bitmap,
                        selectedFormat = SnapshotFormat.JPEG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val expectedHeadings = listOf(
                "snapshot_preview_resolution_heading" to
                    app.getString(R.string.snapshot_preview_resolution_group_label).uppercase(Locale.getDefault()),
                "snapshot_preview_format_heading" to
                    app.getString(R.string.snapshot_preview_format_group_label).uppercase(Locale.getDefault()),
            )

            for ((tag, expectedUpper) in expectedHeadings) {
                val mergedInteraction = composeRule.onNodeWithTag(tag)
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assert(hasText(expectedUpper))
                val mergedNode = mergedInteraction.fetchSemanticsNode()
                assertNotNull(
                    "Expected heading semantics on '$tag'",
                    mergedNode.config.getOrNull(SemanticsProperties.Heading),
                )
                val spokenTexts = mergedNode.config.getOrNull(SemanticsProperties.Text)
                    .orEmpty()
                    .map { it.text }
                assertEquals(listOf(expectedUpper), spokenTexts)
                assertFalse(
                    "Decorative Terminal prompt must not leak into TalkBack text for '$tag'",
                    spokenTexts.any { it.contains(">") },
                )

                val layouts = mutableListOf<TextLayoutResult>()
                val layoutAction = mergedNode.config[SemanticsActions.GetTextLayoutResult].action
                assertTrue("Expected GetTextLayoutResult on '$tag'", layoutAction?.invoke(layouts) == true)
                assertTrue("Expected TextLayoutResult on '$tag'", layouts.isNotEmpty())
                assertEquals(
                    "Terminal heading '$tag' must apply 1.2.sp letter spacing",
                    LayoutPacks.TERMINAL.headerLetterSpacing.sp,
                    layouts.first().layoutInput.style.letterSpacing,
                )

                val unmergedHeading = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                    .fetchSemanticsNode()
                val titleChild = unmergedHeading.children.firstOrNull { child ->
                    child.config.getOrNull(SemanticsProperties.Text)?.any { it.text == expectedUpper } == true
                }
                val promptChild = unmergedHeading.children.firstOrNull { child ->
                    child.config.getOrNull(SemanticsProperties.Text) == null &&
                        child.boundsInRoot.width > 0f &&
                        child.boundsInRoot.height > 0f
                }
                assertNotNull("Expected title text child inside ThemedSectionTitle for '$tag'", titleChild)
                assertNotNull("Expected decorative '>' prompt child inside ThemedSectionTitle for '$tag'", promptChild)
                assertTrue(
                    "Expected decorative '>' prompt to render before title text for '$tag'",
                    promptChild!!.boundsInRoot.right <= titleChild!!.boundsInRoot.left + 1f,
                )
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun motionSectionDisplaysDeterministicReasonWhenDisabledByPngOrAnimatedWebp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var exportAnimatedWebp = false
        var format = SnapshotFormat.PNG
        val recomposer = androidx.compose.runtime.mutableIntStateOf(0)

        composeRule.setContent {
            val _ = recomposer.intValue
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    SnapshotPreviewMotionSection(
                        includeMotionPhoto = true,
                        onIncludeMotionPhotoChange = {},
                        exportAnimatedWebp = exportAnimatedWebp,
                        onExportAnimatedWebpChange = {},
                        effectiveFormat = format,
                        enabled = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val pngReason = app.getString(R.string.snapshot_preview_motion_photo_disabled_png)
        val _ = composeRule.onNodeWithTag("snapshot_preview_motion_photo_toggle")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assert(hasText(pngReason, substring = true))

        exportAnimatedWebp = true
        format = SnapshotFormat.JPEG
        recomposer.intValue++
        composeRule.waitForIdle()

        val webpReason = app.getString(R.string.snapshot_preview_motion_photo_disabled_animated_webp)
        val _ = composeRule.onNodeWithTag("snapshot_preview_motion_photo_toggle")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assert(hasText(webpReason, substring = true))
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun saveShareAndConfirmUploadButtonsReflowCleanlyAt200PercentFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val quote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "snapshot",
            assetTypeCode = 0,
            invTypeCode = 15,
            folderId = UUID.randomUUID(),
            name = "Harbor",
            description = "",
            nextOwnerMask = 581632,
            uploaderUrl = "https://sim.example/upload",
            uploadPrice = 10,
            state = "upload",
        )
        val quotedState = SnapshotUploadState.Quoted(
            quote = quote,
            payload = SnapshotJ2kPayload(byteArrayOf(0xFF.toByte(), 0x4F), 16, 16, false),
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column {
                        SnapshotPreviewDeviceSection(
                            hasValidBitmap = true,
                            retaking = false,
                            savingToDevice = false,
                            sharingSnapshot = false,
                            isBusySubmitting = false,
                            inlineStatus = null,
                            inlineStatusIsError = false,
                            onSaveToDevice = {},
                            onShare = {},
                        )
                        SnapshotPreviewInventorySection(
                            host = app.host,
                            rawBitmap = null,
                            photoAlbumName = "Photo Album",
                            uploadState = quotedState,
                            onUploadStateChange = {},
                            hasUploadCap = true,
                            hasValidBitmap = true,
                            isConnected = true,
                            retaking = false,
                            isBusySubmitting = false,
                            sharingSnapshot = false,
                            inlineStatus = null,
                            inlineStatusIsError = false,
                            snapshotName = "Harbor",
                            snapshotDescription = "",
                            showPostcardBadge = false,
                            is360Panorama = false,
                            effectiveResolution = SnapshotResolution.NATIVE,
                            effectiveCustomSize = CustomSnapshotSize(),
                            framingMode = SnapshotFramingMode.CROP,
                            deviceTier = DeviceTier.STANDARD,
                            snapshotMetadata = SnapshotMetadata(),
                            quoteProviderOverride = null,
                            onStartUploadJob = {},
                            onInlineStatus = { _, _ -> },
                            onStatusMessage = {},
                            performHaptic = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val saveBounds = composeRule.onNodeWithTag("snapshot_preview_save_device").getUnclippedBoundsInRoot()
        val shareBounds = composeRule.onNodeWithTag("snapshot_preview_share").getUnclippedBoundsInRoot()
        val uploadBounds = composeRule.onNodeWithTag("snapshot_preview_upload_action").getUnclippedBoundsInRoot()

        assertTrue("Save button must preserve >= 48.dp touch height, got ${saveBounds.height}", saveBounds.height >= 48.dp)
        assertTrue("Share button must preserve >= 48.dp touch height, got ${shareBounds.height}", shareBounds.height >= 48.dp)
        assertTrue("Confirm Upload button must preserve >= 48.dp touch height, got ${uploadBounds.height}", uploadBounds.height >= 48.dp)
        assertTrue("Save button must fit within 320.dp viewport, got ${saveBounds.width}", saveBounds.width <= 320.dp)
        assertTrue("Share button must fit within 320.dp viewport, got ${shareBounds.width}", shareBounds.width <= 320.dp)
        assertTrue("Confirm Upload button must fit within 320.dp viewport, got ${uploadBounds.width}", uploadBounds.width <= 320.dp)
        // At 320dp width and 200% font scale, FlowRow wraps Share onto a second row below Save.
        assertEquals(
            "Expected Save and Share to reflow onto separate rows without overlapping at 320dp & 200% scale",
            true,
            shareBounds.top >= saveBounds.bottom || shareBounds.left >= saveBounds.right,
        )
    }
}
