package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EmailValidator
import app.linkpoint.core.net.ProfileFeedUploadResult
import app.linkpoint.core.net.WebProfileSnapshotClient
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.ChromaKeyConfig
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.ReplayMicroVideoClip
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotOutfitCredit
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Optional test-only hook for counting top-level recompositions in Compose tests (null in production). */
internal val LocalRecompositionObserver = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** Optional test-only hook for observing preview bitmap framing and postcard badge runs (null in production). */
internal interface SnapshotPreviewRenderObserver {
    fun onFrameBitmap() {}

    fun onApplyPostcardBadge(metadata: SnapshotMetadata) {}
}

internal val LocalSnapshotPreviewRenderObserver = staticCompositionLocalOf<SnapshotPreviewRenderObserver?> { null }

/** Optional test-only hook for deterministic upload fee quotes in Robolectric Compose tests (null in production). */
internal val LocalSnapshotUploadQuoteProvider =
    staticCompositionLocalOf<(suspend (name: String, description: String) -> AssetUploadQuote)?> { null }

/** Optional test-only hook for deterministic Profile Feed uploads in Robolectric Compose tests (null in production). */
internal val LocalSnapshotProfileFeedUploader =
    staticCompositionLocalOf<(suspend (pngBytes: ByteArray, caption: String, includeLocation: Boolean) -> ProfileFeedUploadResult)?> { null }

/** Optional test-only hook for deterministic Postcard sends in Robolectric Compose tests (null in production). */
internal val LocalSnapshotPostcardSender =
    staticCompositionLocalOf<(suspend (jpegBytes: ByteArray, recipientEmail: String, senderName: String, subject: String, message: String) -> Unit)?> { null }

/**
 * Dark Material 3 bottom sheet over the 3D viewport showing a frozen snapshot capture with
 * aspect-safe `Crop`/`Fit` framing, resolution preset chips, editable name & description,
 * local `Save to Device`, and two-step JPEG2000 Photo Album upload with explicit L$ confirmation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapshotPreviewSheet(
    host: ViewerHost,
    rawBitmap: Bitmap?,
    selectedFormat: SnapshotFormat,
    selectedResolution: SnapshotResolution,
    modifier: Modifier = Modifier,
    hideHudBeforeCapture: Boolean = false,
    retaking: Boolean,
    onSelectFormat: (SnapshotFormat) -> Unit,
    onSelectResolution: (SnapshotResolution) -> Unit,
    onHideHudBeforeCaptureChange: (Boolean) -> Unit = {},
    onRetake: () -> Unit,
    onDismiss: () -> Unit,
    showHudInSnapshot: Boolean = false,
    onShowHudInSnapshotChange: (Boolean) -> Unit = {},
    showUiInSnapshot: Boolean = false,
    onShowUiInSnapshotChange: (Boolean) -> Unit = {},
    customSnapshotSize: CustomSnapshotSize = CustomSnapshotSize(),
    onCustomSnapshotSizeChange: (CustomSnapshotSize) -> Unit = {},
    is360Panorama: Boolean = false,
    studioBackdropMode: StudioBackdropMode = StudioBackdropMode.WORLD,
    onStatusMessage: (String) -> Unit = {},
    freezeFrameEnabled: Boolean = false,
    onFreezeFrameEnabledChange: (Boolean) -> Unit = {},
    motionReplayClip: ReplayMicroVideoClip? = null,
    severeThermalActive: Boolean = false,
    animatedWebpExporter: (suspend (ReplayMicroVideoClip, Bitmap?) -> ByteArray?)? = null,
    beforeBitmap: Bitmap? = null,
    beforeLabel: String? = null,
    onCanDismissChange: (Boolean) -> Unit = {},
) {
    LocalRecompositionObserver.current?.invoke("SnapshotPreviewSheet")
    val previewRenderObserver = LocalSnapshotPreviewRenderObserver.current
    val quoteProviderOverride = LocalSnapshotUploadQuoteProvider.current
    val profileFeedUploaderOverride = LocalSnapshotProfileFeedUploader.current
    val postcardSenderOverride = LocalSnapshotPostcardSender.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()

    val connState by host.session.state.collectAsStateWithLifecycle()
    val caps by host.session.capabilities.collectAsStateWithLifecycle()
    val hasProfileFeedCreds by host.session.hasProfileFeedSupport.collectAsStateWithLifecycle()
    val locationRestrictedByRlva = rememberRlvaLocationRestricted(host)
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val avatarNames by host.session.avatarNames.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val batterySaverEnabled by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val powerTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaverEnabled,
        telemetry = powerTelemetry,
    )
    val isSevereThermal = severeThermalActive || powerTelemetry.powerState.isSevereThermal
    val thermalProtectionActive = isSevereThermal || powerTelemetry.powerState.isThermalProtectionActive
    val motionExportAvailable = remember(
        motionReplayClip,
        is360Panorama,
        deviceTier,
        effectiveBatterySaver,
        isSevereThermal,
    ) {
        motionReplayClip != null &&
            motionReplayClip.mp4Bytes.isNotEmpty() &&
            SnapshotCapture.isMotionExportSupported(
                is360Panorama = is360Panorama,
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                severeThermalActive = isSevereThermal,
            )
    }
    val allowedFormats = remember(deviceTier, effectiveBatterySaver, thermalProtectionActive) {
        SnapshotCapture.allowedFormats(
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalProtectionActive = thermalProtectionActive,
        )
    }
    val effectiveFormat = remember(selectedFormat, deviceTier, effectiveBatterySaver, thermalProtectionActive) {
        SnapshotCapture.clampFormatForDevice(
            format = selectedFormat,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalProtectionActive = thermalProtectionActive,
        )
    }
    val allowedResolutions = remember(deviceTier) {
        SnapshotCapture.allowedResolutions(deviceTier)
    }
    val effectiveResolution = remember(selectedResolution, deviceTier) {
        SnapshotCapture.clampResolutionForTier(selectedResolution, deviceTier)
    }

    val isConnected = connState == ConnectionState.CONNECTED
    val hasUploadCap = (isConnected && !caps["NewFileAgentInventory"].isNullOrBlank()) || quoteProviderOverride != null
    val hasProfileFeedSupport = (isConnected && hasProfileFeedCreds) || profileFeedUploaderOverride != null
    val hasSendPostcardCap = (isConnected && !caps["SendPostcard"].isNullOrBlank()) || postcardSenderOverride != null
    val defaultPhotoAlbumLabel = stringResource(R.string.snapshot_preview_default_folder)
    val photoAlbumName = remember(inventory, defaultPhotoAlbumLabel) {
        inventory.personalSystemFolder(PHOTO_ALBUM_TYPE_DEFAULT)?.name
            ?.takeIf { it.isNotBlank() }
            ?: defaultPhotoAlbumLabel
    }

    var selectedDestination by remember {
        mutableStateOf(
            if (quoteProviderOverride != null) SnapshotDestination.INVENTORY else SnapshotDestination.DEVICE,
        )
    }
    var framingMode by remember { mutableStateOf(SnapshotFramingMode.CROP) }
    var snapshotName by remember { mutableStateOf(SnapshotCapture.defaultSnapshotName()) }
    var snapshotDescription by remember { mutableStateOf("") }
    var profileCaption by remember { mutableStateOf("") }
    var postcardTo by remember { mutableStateOf("") }
    var postcardToTouched by remember { mutableStateOf(false) }
    var postcardSender by remember { mutableStateOf(host.session.selfName.orEmpty()) }
    var postcardSubject by remember { mutableStateOf("") }
    var postcardMessage by remember { mutableStateOf("") }
    var showPostcardBadge by remember { mutableStateOf(false) }
    var includeLocationMetadata by remember { mutableStateOf(true) }
    val effectiveIncludeLocationMetadata = includeLocationMetadata && !locationRestrictedByRlva
    var includePhotographerAttribution by remember { mutableStateOf(false) }
    var includeOutfitCredits by remember { mutableStateOf(false) }
    var includeMotionPhoto by remember(rawBitmap, motionExportAvailable) { mutableStateOf(motionExportAvailable) }
    var exportAnimatedWebp by remember(rawBitmap, motionExportAvailable) { mutableStateOf(false) }
    val chromaKeyAvailable = studioBackdropMode == StudioBackdropMode.CHROMA_GREEN && !is360Panorama
    var transparentCutoutEnabled by remember(rawBitmap, chromaKeyAvailable) { mutableStateOf(chromaKeyAvailable) }
    var chromaKeyTolerance by remember(rawBitmap, chromaKeyAvailable) {
        mutableFloatStateOf(SnapshotCapture.DEFAULT_CHROMA_KEY_TOLERANCE)
    }
    var exportStickerWebp by remember(rawBitmap, chromaKeyAvailable) { mutableStateOf(false) }
    val activeTransparentCutout = chromaKeyAvailable && transparentCutoutEnabled
    val activeStickerWebp = activeTransparentCutout && exportStickerWebp
    val effectiveLocalFormat = if (activeTransparentCutout) SnapshotFormat.PNG else effectiveFormat
    val activeChromaKeyConfig = remember(activeTransparentCutout, chromaKeyTolerance) {
        if (activeTransparentCutout) ChromaKeyConfig(tolerance = chromaKeyTolerance) else null
    }
    val activeMotionPhoto = motionExportAvailable &&
        includeMotionPhoto &&
        !exportAnimatedWebp &&
        !activeTransparentCutout &&
        effectiveLocalFormat != SnapshotFormat.PNG
    val activeAnimatedWebp = motionExportAvailable && exportAnimatedWebp && !activeTransparentCutout
    var uploadState by remember { mutableStateOf<SnapshotUploadState>(SnapshotUploadState.Idle) }
    var savingToDevice by remember { mutableStateOf(false) }
    var sharingSnapshot by remember { mutableStateOf(false) }
    var postingToProfile by remember { mutableStateOf(false) }
    var sendingPostcard by remember { mutableStateOf(false) }
    var postingToFlickr by remember { mutableStateOf(false) }
    var inlineStatus by remember { mutableStateOf<String?>(null) }
    var inlineStatusIsError by remember { mutableStateOf(false) }
    var activeUploadJob by remember { mutableStateOf<Job?>(null) }

    val captureAnchor = remember(rawBitmap) {
        captureSnapshotAnchor(host.session)
    }
    var outfitCredits by remember(captureAnchor) {
        mutableStateOf(captureAnchor.outfitCredits)
    }
    LaunchedEffect(avatarNames, knownNames, captureAnchor) {
        val refreshed = refreshCachedCreatorNames(
            credits = outfitCredits,
            avatarNames = avatarNames,
            knownNames = knownNames,
        )
        if (refreshed !== outfitCredits) {
            outfitCredits = refreshed
        }
    }
    val snapshotMetadata = rememberSnapshotPreviewMetadata(
        captureAnchor = captureAnchor,
        photographerName = host.session.selfName,
        description = snapshotDescription,
        includeLocation = effectiveIncludeLocationMetadata,
        includePhotographer = includePhotographerAttribution,
        includeOutfitCredits = includeOutfitCredits,
        outfitCredits = outfitCredits,
    )
    val previewBadgeKey = remember(showPostcardBadge, is360Panorama, snapshotMetadata) {
        snapshotPreviewBadgeKey(
            showPostcardBadge = showPostcardBadge,
            is360Panorama = is360Panorama,
            metadata = snapshotMetadata,
        )
    }

    val effectiveCustomSize = remember(customSnapshotSize, deviceTier) {
        SnapshotCapture.clampCustomSizeForTier(customSnapshotSize, deviceTier)
    }

    // Derived framed preview bitmap computed off the main thread whenever capture/framing/custom-size/cutout/badge inputs change.
    var framedPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(
        rawBitmap,
        effectiveResolution,
        effectiveCustomSize,
        framingMode,
        showPostcardBadge,
        previewBadgeKey,
        is360Panorama,
        deviceTier,
        activeChromaKeyConfig,
        activeStickerWebp,
    ) {
        framedPreviewBitmap = buildSnapshotPreviewBitmap(
            src = rawBitmap,
            effectiveResolution = effectiveResolution,
            effectiveCustomSize = effectiveCustomSize,
            framingMode = framingMode,
            showPostcardBadge = showPostcardBadge,
            snapshotMetadata = snapshotMetadata,
            is360Panorama = is360Panorama,
            deviceTier = deviceTier,
            chromaKeyConfig = activeChromaKeyConfig,
            stickerWebp = activeStickerWebp,
            previewRenderObserver = previewRenderObserver,
        )
    }
    DisposableEffect(framedPreviewBitmap, rawBitmap) {
        val current = framedPreviewBitmap
        onDispose {
            if (current != null && current !== rawBitmap && !current.isRecycled) {
                current.recycle()
            }
        }
    }

    var splitCurtainEnabled by remember(beforeBitmap) {
        mutableStateOf(beforeBitmap != null && !beforeBitmap.isRecycled)
    }
    val framedBeforeBitmap = rememberFramedSnapshotBeforeBitmap(
        beforeBitmap = beforeBitmap,
        enabled = splitCurtainEnabled,
        effectiveResolution,
        effectiveCustomSize,
        framingMode,
        showPostcardBadge,
        previewBadgeKey,
        is360Panorama,
        deviceTier,
        activeChromaKeyConfig,
        activeStickerWebp,
    ) { src ->
        buildSnapshotPreviewBitmap(
            src = src,
            effectiveResolution = effectiveResolution,
            effectiveCustomSize = effectiveCustomSize,
            framingMode = framingMode,
            showPostcardBadge = showPostcardBadge,
            snapshotMetadata = snapshotMetadata,
            is360Panorama = is360Panorama,
            deviceTier = deviceTier,
            chromaKeyConfig = activeChromaKeyConfig,
            stickerWebp = activeStickerWebp,
            previewRenderObserver = null,
        )
    }

    // Cancel any in-flight quote/upload job when the sheet leaves composition.
    DisposableEffect(Unit) {
        onDispose {
            activeUploadJob?.cancel()
            activeUploadJob = null
        }
    }

    fun invalidateQuote() {
        if (uploadState is SnapshotUploadState.Quoted ||
            uploadState is SnapshotUploadState.EncodingAndQuoting ||
            uploadState is SnapshotUploadState.Failed
        ) {
            activeUploadJob?.cancel()
            activeUploadJob = null
            uploadState = SnapshotUploadState.Idle
        }
    }

    // Invalidate stale quotes whenever a new frame is captured via Retake.
    LaunchedEffect(rawBitmap) {
        invalidateQuote()
        if (rawBitmap != null) {
            snapshotName = SnapshotCapture.defaultSnapshotName()
        }
    }

    val srcW = rawBitmap?.takeUnless { it.isRecycled }?.width ?: 1920
    val srcH = rawBitmap?.takeUnless { it.isRecycled }?.height ?: 1080
    val displayResolution = if (is360Panorama) SnapshotResolution.NATIVE else effectiveResolution
    val (j2kW, j2kH) = remember(srcW, srcH, displayResolution, deviceTier, effectiveCustomSize) {
        SnapshotCapture.computeJ2kUploadDimensions(
            srcWidth = srcW,
            srcHeight = srcH,
            resolution = displayResolution,
            deviceTier = deviceTier,
            customSize = effectiveCustomSize,
        )
    }
    val (localW, localH) = remember(srcW, srcH, displayResolution, deviceTier, effectiveCustomSize) {
        SnapshotCapture.computeTargetDimensions(
            srcWidth = srcW,
            srcHeight = srcH,
            resolution = displayResolution,
            deviceTier = deviceTier,
            customSize = effectiveCustomSize,
        )
    }

    val hasValidBitmap = rawBitmap != null && !rawBitmap.isRecycled
    val isUploadingOrQuoting = uploadState is SnapshotUploadState.EncodingAndQuoting ||
        uploadState is SnapshotUploadState.Uploading
    val isSubmittingSocial = postingToProfile || sendingPostcard || postingToFlickr
    val isBusySubmitting = isUploadingOrQuoting || isSubmittingSocial
    val canDismiss = uploadState !is SnapshotUploadState.Uploading && !isSubmittingSocial
    LaunchedEffect(canDismiss) {
        onCanDismissChange(canDismiss)
    }
    DisposableEffect(Unit) {
        onDispose {
            onCanDismissChange(true)
        }
    }

    val sheetTitle = stringResource(R.string.snapshot_preview_title)
    val headerFocusRequester = remember { FocusRequester() }
    val dismissSheet = {
        activeUploadJob?.cancel()
        activeUploadJob = null
        onDismiss()
    }

    ThemedBottomSheet(
        onDismissRequest = dismissSheet,
        title = sheetTitle,
        onClose = {
            if (canDismiss) {
                dismissSheet()
            }
        },
        closeTestTag = "snapshot_preview_close",
        closeContentDescription = stringResource(R.string.snapshot_preview_close_cd),
        headerActions = {
            val contentCs = MaterialTheme.colorScheme
            ThemedButton(
                onClick = {
                    invalidateQuote()
                    inlineStatus = null
                    inlineStatusIsError = false
                    onRetake()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("snapshot_preview_retake"),
                variant = ThemedButtonVariant.TONAL,
                enabled = !retaking && !isBusySubmitting && !savingToDevice,
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                    vertical = LocalLinkpointLook.current.densityTokens.controlVerticalPadding,
                ),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = contentCs.primary,
                )
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                Text(stringResource(R.string.snapshot_preview_retake))
            }
        },
        scrollableBody = false,
        playHeaderCloseSound = false,
        modifier = modifier,
        canDismiss = canDismiss,
        compactHeightScrollAdaptive = false,
        headerFocusRequester = headerFocusRequester,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        scrimTestTag = "snapshot_preview_backdrop",
    ) {
        val headerContent: @Composable () -> Unit = {}

        val previewImageContent: @Composable () -> Unit = {
            val previewLocalW = if (activeStickerWebp) SnapshotCapture.STICKER_MAX_DIMENSION else localW
            val previewLocalH = if (activeStickerWebp) SnapshotCapture.STICKER_MAX_DIMENSION else localH
            val previewFormatLabel = stringResource(
                if (activeStickerWebp) R.string.snapshot_preview_sticker_webp_format else effectiveLocalFormat.labelRes,
            )
            val activeBitmap = framedPreviewBitmap ?: rawBitmap
            SnapshotPreview360Host(
                is360Panorama = is360Panorama,
                retaking = retaking,
                activeBitmap = activeBitmap,
                snapshotName = snapshotName,
                localW = previewLocalW,
                localH = previewLocalH,
                formatLabel = previewFormatLabel,
            ) {
                SnapshotPreviewImageCard(
                    displayBmp = activeBitmap,
                    beforeBmp = if (splitCurtainEnabled) framedBeforeBitmap ?: beforeBitmap else beforeBitmap,
                    beforeBmpKey = beforeBitmap, beforeLabel = beforeLabel,
                    splitCurtainEnabled = splitCurtainEnabled, onSplitCurtainEnabledChange = { splitCurtainEnabled = it },
                    retaking = retaking, framingMode = framingMode, isUploadingOrQuoting = isBusySubmitting,
                    showMotionBadge = activeMotionPhoto || activeAnimatedWebp, isAnimatedLoop = activeAnimatedWebp,
                    showTransparencyCheckerboard = activeTransparentCutout,
                    j2kW = j2kW, j2kH = j2kH, localW = previewLocalW, localH = previewLocalH, formatLabel = previewFormatLabel,
                    onFramingModeChange = { mode ->
                        if (framingMode != mode) {
                            framingMode = mode
                            invalidateQuote()
                        }
                    },
                )
            }
        }

        val controlsContent: @Composable () -> Unit = {
            // 2. Destination Selector Chips (Profile Feed, Postcard, Inventory, Device)
            SnapshotPreviewDestinationRow(
                selectedDestination = selectedDestination,
                enabled = !isBusySubmitting && !savingToDevice && !sharingSnapshot,
                onSelectDestination = { dest ->
                    if (selectedDestination != dest) {
                        selectedDestination = dest
                        inlineStatus = null
                        inlineStatusIsError = false
                    }
                },
            )

            // 3. Destination-specific form & controls
            when (selectedDestination) {
                SnapshotDestination.PROFILE_FEED -> {
                    SnapshotPreviewProfileFeedSection(
                        host = host,
                        caption = profileCaption,
                        onCaptionChange = { updated ->
                            profileCaption = updated.take(WebProfileSnapshotClient.MAX_PROFILE_CAPTION_LENGTH)
                        },
                        includeLocation = effectiveIncludeLocationMetadata,
                        onIncludeLocationChange = { includeLocationMetadata = it },
                        locationRestrictedByRlva = locationRestrictedByRlva,
                        hasProfileFeedSupport = hasProfileFeedSupport,
                        isConnected = isConnected,
                        posting = postingToProfile,
                        enabled = hasValidBitmap && !retaking && !isBusySubmitting && !savingToDevice && !sharingSnapshot,
                        inlineStatus = inlineStatus,
                        inlineStatusIsError = inlineStatusIsError,
                        onPost = {
                            val bmp = rawBitmap ?: return@SnapshotPreviewProfileFeedSection
                            if (bmp.isRecycled || !hasProfileFeedSupport || isBusySubmitting) return@SnapshotPreviewProfileFeedSection
                            postingToProfile = true
                            inlineStatus = null
                            inlineStatusIsError = false
                            activeUploadJob = scope.launch {
                                try {
                                    val pngBytes = SnapshotCapture.encodeBitmapForSocialUpload(
                                        bitmap = bmp,
                                        resolution = effectiveResolution,
                                        framingMode = framingMode,
                                        compressFormat = Bitmap.CompressFormat.PNG,
                                        quality = 100,
                                        includePostcardBadge = showPostcardBadge && !is360Panorama,
                                        metadata = snapshotMetadata,
                                        is360Panorama = is360Panorama,
                                        deviceTier = deviceTier,
                                        customSize = effectiveCustomSize,
                                        maxDimension = 1920,
                                    )
                                    val _ = if (profileFeedUploaderOverride != null) {
                                        profileFeedUploaderOverride(pngBytes, profileCaption, effectiveIncludeLocationMetadata)
                                    } else {
                                        host.session.uploadSnapshotToProfileFeed(
                                            pngBytes = pngBytes,
                                            caption = profileCaption,
                                            includeLocation = effectiveIncludeLocationMetadata,
                                        )
                                    }
                                    val msg = ctx.getString(R.string.snapshot_preview_profile_posted_banner)
                                    performHaptic(HapticEffect.CONFIRM)
                                    inlineStatus = msg
                                    inlineStatusIsError = false
                                    onStatusMessage(msg)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    val reason = e.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.phototools_error_unknown,
                                        logTag = "SnapshotPreview",
                                    )
                                    val msg = ctx.getString(R.string.snapshot_preview_profile_failed, reason)
                                    performHaptic(HapticEffect.REJECT)
                                    inlineStatus = msg
                                    inlineStatusIsError = true
                                    onStatusMessage(msg)
                                } finally {
                                    postingToProfile = false
                                }
                            }
                        },
                    )
                }

                SnapshotDestination.POSTCARD -> {
                    SnapshotPreviewPostcardSection(
                        host = host,
                        recipientEmail = postcardTo,
                        onRecipientEmailChange = {
                            postcardTo = it
                            postcardToTouched = true
                        },
                        recipientEmailInvalid = postcardToTouched && !EmailValidator.isValidEmail(postcardTo),
                        senderName = postcardSender,
                        onSenderNameChange = { postcardSender = it.take(SNAPSHOT_MAX_NAME_LENGTH) },
                        subject = postcardSubject,
                        onSubjectChange = { postcardSubject = it.take(SNAPSHOT_MAX_POSTCARD_SUBJECT_LENGTH) },
                        message = postcardMessage,
                        onMessageChange = { postcardMessage = it.take(SNAPSHOT_MAX_POSTCARD_MESSAGE_LENGTH) },
                        hasSendPostcardCap = hasSendPostcardCap,
                        locationRestrictedByRlva = locationRestrictedByRlva,
                        isConnected = isConnected,
                        sending = sendingPostcard,
                        enabled = hasValidBitmap && !retaking && !isBusySubmitting && !savingToDevice && !sharingSnapshot,
                        inlineStatus = inlineStatus,
                        inlineStatusIsError = inlineStatusIsError,
                        onSend = {
                            if (locationRestrictedByRlva) {
                                performHaptic(HapticEffect.REJECT)
                                inlineStatus = ctx.getString(UiComponentsR.string.core_notice_rlva_location_restricted)
                                inlineStatusIsError = true
                                return@SnapshotPreviewPostcardSection
                            }
                            postcardToTouched = true
                            if (!EmailValidator.isValidEmail(postcardTo)) {
                                val msg = ctx.getString(R.string.snapshot_preview_postcard_to_invalid)
                                performHaptic(HapticEffect.REJECT)
                                inlineStatus = msg
                                inlineStatusIsError = true
                                return@SnapshotPreviewPostcardSection
                            }
                            val bmp = rawBitmap ?: return@SnapshotPreviewPostcardSection
                            if (bmp.isRecycled || !hasSendPostcardCap || isBusySubmitting) return@SnapshotPreviewPostcardSection
                            sendingPostcard = true
                            inlineStatus = null
                            inlineStatusIsError = false
                            activeUploadJob = scope.launch {
                                try {
                                    val jpegBytes = SnapshotCapture.encodeBitmapForSocialUpload(
                                        bitmap = bmp,
                                        resolution = effectiveResolution,
                                        framingMode = framingMode,
                                        compressFormat = Bitmap.CompressFormat.JPEG,
                                        quality = 85,
                                        includePostcardBadge = showPostcardBadge && !is360Panorama,
                                        metadata = snapshotMetadata,
                                        is360Panorama = is360Panorama,
                                        deviceTier = deviceTier,
                                        customSize = effectiveCustomSize,
                                        maxDimension = 1024,
                                    )
                                    if (postcardSenderOverride != null) {
                                        postcardSenderOverride(
                                            jpegBytes,
                                            postcardTo.trim(),
                                            postcardSender.trim(),
                                            postcardSubject.trim(),
                                            postcardMessage.trim(),
                                        )
                                    } else {
                                        host.session.sendSnapshotPostcard(
                                            jpegBytes = jpegBytes,
                                            recipientEmail = postcardTo.trim(),
                                            senderName = postcardSender.trim(),
                                            subject = postcardSubject.trim(),
                                            message = postcardMessage.trim(),
                                        )
                                    }
                                    val msg = ctx.getString(R.string.snapshot_preview_postcard_sent_banner)
                                    performHaptic(HapticEffect.CONFIRM)
                                    inlineStatus = msg
                                    inlineStatusIsError = false
                                    onStatusMessage(msg)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    val reason = e.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.phototools_error_unknown,
                                        logTag = "SnapshotPreview",
                                    )
                                    val msg = ctx.getString(R.string.snapshot_preview_postcard_failed, reason)
                                    performHaptic(HapticEffect.REJECT)
                                    inlineStatus = msg
                                    inlineStatusIsError = true
                                    onStatusMessage(msg)
                                } finally {
                                    sendingPostcard = false
                                }
                            }
                        },
                    )
                }

                SnapshotDestination.FLICKR -> SnapshotPreviewFlickrSection(
                    host = host, rawBitmap = rawBitmap, effectiveResolution = effectiveResolution,
                    effectiveCustomSize = effectiveCustomSize, framingMode = framingMode,
                    showPostcardBadge = showPostcardBadge, is360Panorama = is360Panorama,
                    deviceTier = deviceTier, snapshotMetadata = snapshotMetadata,
                    includeLocation = effectiveIncludeLocationMetadata, onIncludeLocationChange = { includeLocationMetadata = it },
                    locationRestrictedByRlva = locationRestrictedByRlva,
                    includeOutfitCredits = includeOutfitCredits, onIncludeOutfitCreditsChange = { includeOutfitCredits = it },
                    posting = postingToFlickr, onPostingChange = { postingToFlickr = it },
                    onActiveJobChange = { activeUploadJob = it },
                    enabled = hasValidBitmap && !retaking && !isBusySubmitting && !savingToDevice && !sharingSnapshot,
                    inlineStatus = inlineStatus, inlineStatusIsError = inlineStatusIsError,
                    onInlineStatus = { msg, isErr ->
                        inlineStatus = msg
                        inlineStatusIsError = isErr
                    },
                    onStatusMessage = onStatusMessage,
                )

                SnapshotDestination.DEVICE, SnapshotDestination.INVENTORY -> {
                    // Resolution Preset, Custom Dimensions & Local Format Chips
                    SnapshotPreviewResolutionAndFormatSection(
                        host = host,
                        deviceTier = deviceTier,
                        allowedResolutions = allowedResolutions,
                        effectiveResolution = effectiveResolution,
                        effectiveCustomSize = effectiveCustomSize,
                        is360Panorama = is360Panorama,
                        isUploadingOrQuoting = isBusySubmitting,
                        allowedFormats = allowedFormats,
                        effectiveFormat = effectiveLocalFormat,
                        savingToDevice = savingToDevice,
                        transparentCutoutActive = activeTransparentCutout,
                        stickerWebpActive = activeStickerWebp,
                        onSelectResolution = { res ->
                            onSelectResolution(res)
                            invalidateQuote()
                        },
                        onCustomSnapshotSizeChange = { updated ->
                            onCustomSnapshotSizeChange(updated)
                            invalidateQuote()
                        },
                        onSelectFormat = onSelectFormat,
                    )

                    if (chromaKeyAvailable) {
                        SnapshotPreviewCutoutSection(
                            transparentCutoutEnabled = transparentCutoutEnabled,
                            onTransparentCutoutEnabledChange = { enabled ->
                                transparentCutoutEnabled = enabled
                                if (enabled && selectedFormat != SnapshotFormat.PNG) {
                                    onSelectFormat(SnapshotFormat.PNG)
                                }
                                if (!enabled) {
                                    exportStickerWebp = false
                                }
                            },
                            exportStickerWebp = exportStickerWebp,
                            onExportStickerWebpChange = { exportStickerWebp = it },
                            tolerance = chromaKeyTolerance,
                            onToleranceChange = { chromaKeyTolerance = it },
                            enabled = !retaking && !savingToDevice && !sharingSnapshot,
                        )
                    }

                    // Snapshot Name & Description Inputs
                    SnapshotPreviewMetadataFieldsSection(
                        host = host,
                        snapshotName = snapshotName,
                        snapshotDescription = snapshotDescription,
                        enabled = !isBusySubmitting,
                        onSnapshotNameChange = { updated ->
                            val sanitized = sanitizeSnapshotName(updated)
                            if (sanitized != snapshotName) {
                                snapshotName = sanitized
                                invalidateQuote()
                            }
                        },
                        onSnapshotDescriptionChange = { updated ->
                            val sanitized = sanitizeSnapshotDescription(updated)
                            if (sanitized != snapshotDescription) {
                                snapshotDescription = sanitized
                                invalidateQuote()
                            }
                        },
                    )

                    SnapshotPreviewOptionsSection(
                        showHudInSnapshot = showHudInSnapshot,
                        onShowHudInSnapshotChange = onShowHudInSnapshotChange,
                        showUiInSnapshot = showUiInSnapshot,
                        onShowUiInSnapshotChange = onShowUiInSnapshotChange,
                        freezeFrameEnabled = freezeFrameEnabled,
                        onFreezeFrameEnabledChange = onFreezeFrameEnabledChange,
                        is360Panorama = is360Panorama,
                        showPostcardBadge = showPostcardBadge,
                        onShowPostcardBadgeChange = { enabled ->
                            showPostcardBadge = enabled
                            invalidateQuote()
                        },
                        includeLocationMetadata = effectiveIncludeLocationMetadata,
                        onIncludeLocationMetadataChange = { includeLocationMetadata = it },
                        locationRestrictedByRlva = locationRestrictedByRlva,
                        includePhotographerAttribution = includePhotographerAttribution,
                        onIncludePhotographerAttributionChange = { includePhotographerAttribution = it },
                        retaking = retaking,
                        isUploadingOrQuoting = isBusySubmitting,
                        savingToDevice = savingToDevice,
                        sharingSnapshot = sharingSnapshot,
                    )

                    SnapshotPreviewOutfitCreditsSection(
                        includeOutfitCredits = includeOutfitCredits,
                        onIncludeOutfitCreditsChange = { includeOutfitCredits = it },
                        outfitCredits = outfitCredits,
                        onToggleCreditIncluded = { idx, checked ->
                            if (idx in outfitCredits.indices) {
                                outfitCredits = outfitCredits.toMutableList().apply {
                                    this[idx] = this[idx].copy(included = checked)
                                }
                            }
                        },
                        enabled = !retaking && !savingToDevice && !sharingSnapshot,
                        onCopyStyleCardFeedback = { msg ->
                            inlineStatus = msg
                            inlineStatusIsError = false
                            onStatusMessage(msg)
                        },
                        performHaptic = performHaptic,
                    )

                    if (motionExportAvailable) {
                        SnapshotPreviewMotionSection(
                            includeMotionPhoto = includeMotionPhoto,
                            onIncludeMotionPhotoChange = { includeMotionPhoto = it },
                            exportAnimatedWebp = exportAnimatedWebp,
                            onExportAnimatedWebpChange = { exportAnimatedWebp = it },
                            effectiveFormat = effectiveLocalFormat,
                            enabled = !retaking && !savingToDevice && !sharingSnapshot && !activeTransparentCutout,
                        )
                    }

                    if (selectedDestination == SnapshotDestination.DEVICE) {
                        SnapshotPreviewDeviceSection(
                            hasValidBitmap = hasValidBitmap,
                            retaking = retaking,
                            savingToDevice = savingToDevice,
                            sharingSnapshot = sharingSnapshot,
                            isBusySubmitting = isBusySubmitting,
                            inlineStatus = inlineStatus,
                            inlineStatusIsError = inlineStatusIsError,
                            onSaveToDevice = {
                                val bmp = rawBitmap
                                if (bmp == null || bmp.isRecycled || savingToDevice || sharingSnapshot) return@SnapshotPreviewDeviceSection
                                savingToDevice = true
                                inlineStatus = null
                                inlineStatusIsError = false
                                scope.launch {
                                    try {
                                        val saved = saveSnapshotPreviewToDevice(
                                            context = ctx,
                                            bitmap = bmp,
                                            format = effectiveLocalFormat,
                                            resolution = effectiveResolution,
                                            customSize = effectiveCustomSize,
                                            framingMode = framingMode,
                                            fileNamePrefix = snapshotName,
                                            metadata = snapshotMetadata,
                                            includePostcardBadge = showPostcardBadge && !activeStickerWebp,
                                            is360Panorama = is360Panorama,
                                            deviceTier = deviceTier,
                                            batterySaverEnabled = effectiveBatterySaver,
                                            severeThermalActive = isSevereThermal,
                                            thermalProtectionActive = thermalProtectionActive,
                                            motionReplayClip = if (activeMotionPhoto) motionReplayClip else null,
                                            exportAnimatedWebp = activeAnimatedWebp,
                                            animatedWebpClip = motionReplayClip,
                                            animatedWebpExporter = animatedWebpExporter,
                                            chromaKeyConfig = activeChromaKeyConfig,
                                            exportStickerWebp = activeStickerWebp,
                                            journalStore = host.snapshotJournalStore,
                                            accountScope = host.activeAccountKey(),
                                        )
                                        if (saved != null) {
                                            val msg = ctx.getString(R.string.phototools_status_saved_2d, saved)
                                            performHaptic(HapticEffect.CONFIRM)
                                            inlineStatus = msg
                                            inlineStatusIsError = false
                                            onStatusMessage(msg)
                                        } else {
                                            val msg = ctx.getString(
                                                when {
                                                    activeStickerWebp -> R.string.snapshot_preview_sticker_webp_failed
                                                    activeAnimatedWebp -> R.string.snapshot_preview_animated_webp_failed
                                                    else -> R.string.phototools_status_snapshot_failed
                                                },
                                            )
                                            performHaptic(HapticEffect.REJECT)
                                            inlineStatus = msg
                                            inlineStatusIsError = true
                                            onStatusMessage(msg)
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        val msg = e.toUserFacingError(
                                            context = ctx,
                                            fallbackResId = R.string.phototools_status_snapshot_failed,
                                            logTag = "SnapshotPreview",
                                        )
                                        performHaptic(HapticEffect.REJECT)
                                        inlineStatus = msg
                                        inlineStatusIsError = true
                                        onStatusMessage(msg)
                                    } finally {
                                        savingToDevice = false
                                    }
                                }
                            },
                            onShare = {
                                val bmp = rawBitmap
                                if (bmp == null || bmp.isRecycled || sharingSnapshot || savingToDevice) return@SnapshotPreviewDeviceSection
                                sharingSnapshot = true
                                inlineStatus = null
                                inlineStatusIsError = false
                                val chooserTitle = ctx.getString(R.string.snapshot_preview_share_chooser_title)
                                scope.launch {
                                    try {
                                        val prepared = prepareSnapshotPreviewForShare(
                                            context = ctx,
                                            bitmap = bmp,
                                            format = effectiveLocalFormat,
                                            resolution = effectiveResolution,
                                            customSize = effectiveCustomSize,
                                            framingMode = framingMode,
                                            fileNamePrefix = snapshotName,
                                            metadata = snapshotMetadata,
                                            includePostcardBadge = showPostcardBadge && !activeStickerWebp,
                                            is360Panorama = is360Panorama,
                                            deviceTier = deviceTier,
                                            batterySaverEnabled = effectiveBatterySaver,
                                            severeThermalActive = isSevereThermal,
                                            thermalProtectionActive = thermalProtectionActive,
                                            motionReplayClip = if (activeMotionPhoto) motionReplayClip else null,
                                            exportAnimatedWebp = activeAnimatedWebp,
                                            animatedWebpClip = motionReplayClip,
                                            animatedWebpExporter = animatedWebpExporter,
                                            chromaKeyConfig = activeChromaKeyConfig,
                                            exportStickerWebp = activeStickerWebp,
                                        )
                                        if (prepared != null) {
                                            performHaptic(HapticEffect.CONFIRM)
                                            SnapshotCapture.launchShareIntent(ctx, prepared, chooserTitle)
                                        } else {
                                            val msg = ctx.getString(
                                                when {
                                                    activeStickerWebp -> R.string.snapshot_preview_sticker_webp_failed
                                                    activeAnimatedWebp -> R.string.snapshot_preview_animated_webp_failed
                                                    else -> R.string.snapshot_preview_share_failed
                                                },
                                            )
                                            performHaptic(HapticEffect.REJECT)
                                            inlineStatus = msg
                                            inlineStatusIsError = true
                                            onStatusMessage(msg)
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        val msg = e.toUserFacingError(
                                            context = ctx,
                                            fallbackResId = R.string.snapshot_preview_share_failed,
                                            logTag = "SnapshotPreview",
                                        )
                                        performHaptic(HapticEffect.REJECT)
                                        inlineStatus = msg
                                        inlineStatusIsError = true
                                        onStatusMessage(msg)
                                    } finally {
                                        sharingSnapshot = false
                                    }
                                }
                            },
                        )
                    } else {
                        SnapshotPreviewInventorySection(
                            host = host,
                            rawBitmap = rawBitmap,
                            photoAlbumName = photoAlbumName,
                            uploadState = uploadState,
                            onUploadStateChange = { uploadState = it },
                            hasUploadCap = hasUploadCap,
                            hasValidBitmap = hasValidBitmap,
                            isConnected = isConnected,
                            retaking = retaking,
                            isBusySubmitting = isBusySubmitting,
                            sharingSnapshot = sharingSnapshot,
                            inlineStatus = inlineStatus,
                            inlineStatusIsError = inlineStatusIsError,
                            snapshotName = snapshotName,
                            snapshotDescription = snapshotDescription,
                            showPostcardBadge = showPostcardBadge,
                            is360Panorama = is360Panorama,
                            effectiveResolution = effectiveResolution,
                            effectiveCustomSize = effectiveCustomSize,
                            framingMode = framingMode,
                            deviceTier = deviceTier,
                            snapshotMetadata = snapshotMetadata,
                            quoteProviderOverride = quoteProviderOverride,
                            onStartUploadJob = { activeUploadJob = it },
                            onInlineStatus = { msg, isError ->
                                inlineStatus = msg
                                inlineStatusIsError = isError
                            },
                            onStatusMessage = onStatusMessage,
                            performHaptic = performHaptic,
                        )
                    }
                }
            }
        }

        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        SnapshotPreviewStudioLayout(
            adaptiveSpec = adaptiveSpec,
            headerContent = headerContent,
            previewImageContent = previewImageContent,
            controlsContent = controlsContent,
        )
    }
}

@Composable
private fun rememberRlvaLocationRestricted(host: ViewerHost): Boolean {
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    return remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
}

@Composable
private fun rememberSnapshotPreviewMetadata(
    captureAnchor: SnapshotCaptureAnchor,
    photographerName: String?,
    description: String,
    includeLocation: Boolean,
    includePhotographer: Boolean,
    includeOutfitCredits: Boolean,
    outfitCredits: List<SnapshotOutfitCredit>,
): SnapshotMetadata = remember(
    captureAnchor,
    photographerName,
    description,
    includeLocation,
    includePhotographer,
    includeOutfitCredits,
    outfitCredits,
) {
    SnapshotMetadata(
        regionName = captureAnchor.regionName,
        parcelName = captureAnchor.parcelName,
        x = captureAnchor.x,
        y = captureAnchor.y,
        z = captureAnchor.z,
        gridX = captureAnchor.gridX,
        gridY = captureAnchor.gridY,
        photographerName = photographerName,
        description = description,
        includeLocation = includeLocation,
        includePhotographer = includePhotographer,
        includeOutfitCredits = includeOutfitCredits,
        outfitCredits = outfitCredits,
        capturedAt = captureAnchor.capturedAt,
    )
}
