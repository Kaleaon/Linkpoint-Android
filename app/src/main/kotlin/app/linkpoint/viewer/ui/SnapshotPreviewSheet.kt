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

    val metadataState = rememberSnapshotPreviewMetadataState(
        host = host,
        rawBitmap = rawBitmap,
        avatarNames = avatarNames,
        knownNames = knownNames,
        snapshotDescription = snapshotDescription,
        includeLocationMetadata = effectiveIncludeLocationMetadata,
        includePhotographerAttribution = includePhotographerAttribution,
        includeOutfitCredits = includeOutfitCredits,
        showPostcardBadge = showPostcardBadge,
        is360Panorama = is360Panorama,
    )
    val snapshotMetadata = metadataState.snapshotMetadata
    val previewBadgeKey = metadataState.previewBadgeKey

    val effectiveCustomSize = remember(customSnapshotSize, deviceTier) {
        SnapshotCapture.clampCustomSizeForTier(customSnapshotSize, deviceTier)
    }

    val framedPreviewBitmap = rememberFramedSnapshotPreviewBitmap(
        rawBitmap = rawBitmap,
        effectiveResolution = effectiveResolution,
        effectiveCustomSize = effectiveCustomSize,
        framingMode = framingMode,
        showPostcardBadge = showPostcardBadge,
        previewBadgeKey = previewBadgeKey,
        snapshotMetadata = snapshotMetadata,
        is360Panorama = is360Panorama,
        deviceTier = deviceTier,
        activeChromaKeyConfig = activeChromaKeyConfig,
        activeStickerWebp = activeStickerWebp,
        previewRenderObserver = previewRenderObserver,
    )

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

    val (j2kW, j2kH, localW, localH) = rememberSnapshotPreviewDimensions(
        rawBitmap = rawBitmap,
        effectiveResolution = effectiveResolution,
        is360Panorama = is360Panorama,
        deviceTier = deviceTier,
        effectiveCustomSize = effectiveCustomSize,
    )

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
            SnapshotPreviewRetakeButton(
                enabled = !retaking && !isBusySubmitting && !savingToDevice,
                onClick = {
                    invalidateQuote()
                    inlineStatus = null
                    inlineStatusIsError = false
                    onRetake()
                },
            )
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
            SnapshotPreviewFramedImageSection(
                displayBmp = framedPreviewBitmap ?: rawBitmap,
                beforeBmp = if (splitCurtainEnabled) framedBeforeBitmap ?: beforeBitmap else beforeBitmap,
                beforeBmpKey = beforeBitmap,
                beforeLabel = beforeLabel,
                splitCurtainEnabled = splitCurtainEnabled,
                onSplitCurtainEnabledChange = { splitCurtainEnabled = it },
                retaking = retaking,
                framingMode = framingMode,
                isBusySubmitting = isBusySubmitting,
                is360Panorama = is360Panorama,
                snapshotName = snapshotName,
                activeMotionPhoto = activeMotionPhoto,
                activeAnimatedWebp = activeAnimatedWebp,
                activeTransparentCutout = activeTransparentCutout,
                activeStickerWebp = activeStickerWebp,
                effectiveLocalFormat = effectiveLocalFormat,
                j2kW = j2kW,
                j2kH = j2kH,
                localW = localW,
                localH = localH,
                onFramingModeChange = { mode ->
                    if (framingMode != mode) {
                        framingMode = mode
                        invalidateQuote()
                    }
                },
            )
        }

        val controlsContent: @Composable () -> Unit = {
            SnapshotPreviewControlsHost(
                host = host,
                ctx = ctx,
                scope = scope,
                performHaptic = performHaptic,
                rawBitmap = rawBitmap,
                selectedFormat = selectedFormat,
                selectedDestination = selectedDestination,
                onSelectDestination = { dest ->
                    if (selectedDestination != dest) {
                        selectedDestination = dest
                        inlineStatus = null
                        inlineStatusIsError = false
                    }
                },
                framingMode = framingMode,
                effectiveResolution = effectiveResolution,
                effectiveCustomSize = effectiveCustomSize,
                allowedResolutions = allowedResolutions,
                allowedFormats = allowedFormats,
                effectiveLocalFormat = effectiveLocalFormat,
                is360Panorama = is360Panorama,
                deviceTier = deviceTier,
                effectiveBatterySaver = effectiveBatterySaver,
                isSevereThermal = isSevereThermal,
                thermalProtectionActive = thermalProtectionActive,
                chromaKeyAvailable = chromaKeyAvailable,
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
                chromaKeyTolerance = chromaKeyTolerance,
                onChromaKeyToleranceChange = { chromaKeyTolerance = it },
                exportStickerWebp = exportStickerWebp,
                onExportStickerWebpChange = { exportStickerWebp = it },
                activeTransparentCutout = activeTransparentCutout,
                activeStickerWebp = activeStickerWebp,
                activeChromaKeyConfig = activeChromaKeyConfig,
                motionExportAvailable = motionExportAvailable,
                includeMotionPhoto = includeMotionPhoto,
                onIncludeMotionPhotoChange = { includeMotionPhoto = it },
                exportAnimatedWebp = exportAnimatedWebp,
                onExportAnimatedWebpChange = { exportAnimatedWebp = it },
                activeMotionPhoto = activeMotionPhoto,
                activeAnimatedWebp = activeAnimatedWebp,
                motionReplayClip = motionReplayClip,
                animatedWebpExporter = animatedWebpExporter,
                snapshotName = snapshotName,
                onSnapshotNameChange = { updated ->
                    val sanitized = sanitizeSnapshotName(updated)
                    if (sanitized != snapshotName) {
                        snapshotName = sanitized
                        invalidateQuote()
                    }
                },
                snapshotDescription = snapshotDescription,
                onSnapshotDescriptionChange = { updated ->
                    val sanitized = sanitizeSnapshotDescription(updated)
                    if (sanitized != snapshotDescription) {
                        snapshotDescription = sanitized
                        invalidateQuote()
                    }
                },
                snapshotMetadata = snapshotMetadata,
                profileCaption = profileCaption,
                onProfileCaptionChange = { updated ->
                    profileCaption = updated.take(WebProfileSnapshotClient.MAX_PROFILE_CAPTION_LENGTH)
                },
                postcardTo = postcardTo,
                onPostcardToChange = {
                    postcardTo = it
                    postcardToTouched = true
                },
                postcardToTouched = postcardToTouched,
                onMarkPostcardToTouched = { postcardToTouched = true },
                postcardSender = postcardSender,
                onPostcardSenderChange = { postcardSender = it.take(SNAPSHOT_MAX_NAME_LENGTH) },
                postcardSubject = postcardSubject,
                onPostcardSubjectChange = { postcardSubject = it.take(SNAPSHOT_MAX_POSTCARD_SUBJECT_LENGTH) },
                postcardMessage = postcardMessage,
                onPostcardMessageChange = { postcardMessage = it.take(SNAPSHOT_MAX_POSTCARD_MESSAGE_LENGTH) },
                showHudInSnapshot = showHudInSnapshot,
                onShowHudInSnapshotChange = onShowHudInSnapshotChange,
                showUiInSnapshot = showUiInSnapshot,
                onShowUiInSnapshotChange = onShowUiInSnapshotChange,
                freezeFrameEnabled = freezeFrameEnabled,
                onFreezeFrameEnabledChange = onFreezeFrameEnabledChange,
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
                includeOutfitCredits = includeOutfitCredits,
                onIncludeOutfitCreditsChange = { includeOutfitCredits = it },
                outfitCredits = metadataState.outfitCredits,
                onToggleCreditIncluded = metadataState.onToggleCreditIncluded,
                photoAlbumName = photoAlbumName,
                uploadState = uploadState,
                onUploadStateChange = { uploadState = it },
                hasUploadCap = hasUploadCap,
                hasProfileFeedSupport = hasProfileFeedSupport,
                hasSendPostcardCap = hasSendPostcardCap,
                hasValidBitmap = hasValidBitmap,
                isConnected = isConnected,
                retaking = retaking,
                isBusySubmitting = isBusySubmitting,
                savingToDevice = savingToDevice,
                onSavingToDeviceChange = { savingToDevice = it },
                sharingSnapshot = sharingSnapshot,
                onSharingSnapshotChange = { sharingSnapshot = it },
                postingToProfile = postingToProfile,
                onPostingToProfileChange = { postingToProfile = it },
                sendingPostcard = sendingPostcard,
                onSendingPostcardChange = { sendingPostcard = it },
                postingToFlickr = postingToFlickr,
                onPostingToFlickrChange = { postingToFlickr = it },
                inlineStatus = inlineStatus,
                inlineStatusIsError = inlineStatusIsError,
                onInlineStatus = { msg, isErr ->
                    inlineStatus = msg
                    inlineStatusIsError = isErr
                },
                onActiveUploadJobChange = { activeUploadJob = it },
                onSelectResolution = { res ->
                    onSelectResolution(res)
                    invalidateQuote()
                },
                onCustomSnapshotSizeChange = { updated ->
                    onCustomSnapshotSizeChange(updated)
                    invalidateQuote()
                },
                onSelectFormat = onSelectFormat,
                quoteProviderOverride = quoteProviderOverride,
                profileFeedUploaderOverride = profileFeedUploaderOverride,
                postcardSenderOverride = postcardSenderOverride,
                onStatusMessage = onStatusMessage,
            )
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

private data class SnapshotPreviewMetadataState(
    val snapshotMetadata: SnapshotMetadata,
    val previewBadgeKey: SnapshotPreviewBadgeKey?,
    val outfitCredits: List<SnapshotOutfitCredit>,
    val onToggleCreditIncluded: (Int, Boolean) -> Unit,
)

@Composable
private fun rememberSnapshotPreviewMetadataState(
    host: ViewerHost,
    rawBitmap: Bitmap?,
    avatarNames: Map<java.util.UUID, app.linkpoint.core.model.AvatarName>,
    knownNames: Map<java.util.UUID, String>,
    snapshotDescription: String,
    includeLocationMetadata: Boolean,
    includePhotographerAttribution: Boolean,
    includeOutfitCredits: Boolean,
    showPostcardBadge: Boolean,
    is360Panorama: Boolean,
): SnapshotPreviewMetadataState {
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
    val snapshotMetadata = remember(
        captureAnchor,
        host.session.selfName,
        snapshotDescription,
        includeLocationMetadata,
        includePhotographerAttribution,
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
            photographerName = host.session.selfName,
            description = snapshotDescription,
            includeLocation = includeLocationMetadata,
            includePhotographer = includePhotographerAttribution,
            includeOutfitCredits = includeOutfitCredits,
            outfitCredits = outfitCredits,
            capturedAt = captureAnchor.capturedAt,
        )
    }
    val previewBadgeKey = remember(showPostcardBadge, is360Panorama, snapshotMetadata) {
        snapshotPreviewBadgeKey(
            showPostcardBadge = showPostcardBadge,
            is360Panorama = is360Panorama,
            metadata = snapshotMetadata,
        )
    }
    return SnapshotPreviewMetadataState(
        snapshotMetadata = snapshotMetadata,
        previewBadgeKey = previewBadgeKey,
        outfitCredits = outfitCredits,
        onToggleCreditIncluded = { index, included ->
            outfitCredits = outfitCredits.mapIndexed { idx, entry ->
                if (idx == index) entry.copy(included = included) else entry
            }
        },
    )
}

private data class SnapshotPreviewDimensions(
    val j2kW: Int,
    val j2kH: Int,
    val localW: Int,
    val localH: Int,
)

@Composable
private fun rememberSnapshotPreviewDimensions(
    rawBitmap: Bitmap?,
    effectiveResolution: SnapshotResolution,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    effectiveCustomSize: CustomSnapshotSize,
): SnapshotPreviewDimensions {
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
    return SnapshotPreviewDimensions(
        j2kW = j2kW,
        j2kH = j2kH,
        localW = localW,
        localH = localH,
    )
}

@Composable
private fun rememberFramedSnapshotPreviewBitmap(
    rawBitmap: Bitmap?,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    showPostcardBadge: Boolean,
    previewBadgeKey: SnapshotPreviewBadgeKey?,
    snapshotMetadata: SnapshotMetadata,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    activeChromaKeyConfig: ChromaKeyConfig?,
    activeStickerWebp: Boolean,
    previewRenderObserver: SnapshotPreviewRenderObserver?,
): Bitmap? {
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
    return framedPreviewBitmap
}

@Composable
private fun SnapshotPreviewRetakeButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    ThemedButton(
        onClick = onClick,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("snapshot_preview_retake"),
        variant = ThemedButtonVariant.TONAL,
        enabled = enabled,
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
}

@Composable
private fun SnapshotPreviewFramedImageSection(
    displayBmp: Bitmap?,
    beforeBmp: Bitmap?,
    beforeBmpKey: Any?,
    beforeLabel: String?,
    splitCurtainEnabled: Boolean,
    onSplitCurtainEnabledChange: (Boolean) -> Unit,
    retaking: Boolean,
    framingMode: SnapshotFramingMode,
    isBusySubmitting: Boolean,
    is360Panorama: Boolean,
    snapshotName: String,
    activeMotionPhoto: Boolean,
    activeAnimatedWebp: Boolean,
    activeTransparentCutout: Boolean,
    activeStickerWebp: Boolean,
    effectiveLocalFormat: SnapshotFormat,
    j2kW: Int,
    j2kH: Int,
    localW: Int,
    localH: Int,
    onFramingModeChange: (SnapshotFramingMode) -> Unit,
) {
    val previewLocalW = if (activeStickerWebp) SnapshotCapture.STICKER_MAX_DIMENSION else localW
    val previewLocalH = if (activeStickerWebp) SnapshotCapture.STICKER_MAX_DIMENSION else localH
    val previewFormatLabel = if (activeStickerWebp) {
        stringResource(R.string.snapshot_preview_sticker_webp_format)
    } else {
        stringResource(effectiveLocalFormat.labelRes)
    }
    SnapshotPreview360Host(
        is360Panorama = is360Panorama,
        retaking = retaking,
        activeBitmap = displayBmp,
        snapshotName = snapshotName,
        localW = previewLocalW,
        localH = previewLocalH,
        formatLabel = previewFormatLabel,
    ) {
        SnapshotPreviewImageCard(
            displayBmp = displayBmp,
            beforeBmp = beforeBmp,
            beforeBmpKey = beforeBmpKey,
            beforeLabel = beforeLabel,
            splitCurtainEnabled = splitCurtainEnabled,
            onSplitCurtainEnabledChange = onSplitCurtainEnabledChange,
            retaking = retaking,
            framingMode = framingMode,
            isUploadingOrQuoting = isBusySubmitting,
            showMotionBadge = activeMotionPhoto || activeAnimatedWebp,
            isAnimatedLoop = activeAnimatedWebp,
            showTransparencyCheckerboard = activeTransparentCutout,
            j2kW = j2kW,
            j2kH = j2kH,
            localW = previewLocalW,
            localH = previewLocalH,
            formatLabel = previewFormatLabel,
            onFramingModeChange = onFramingModeChange,
        )
    }
}

@Composable
private fun SnapshotPreviewControlsHost(
    host: ViewerHost,
    ctx: android.content.Context,
    scope: kotlinx.coroutines.CoroutineScope,
    performHaptic: (HapticEffect) -> Unit,
    rawBitmap: Bitmap?,
    selectedFormat: SnapshotFormat,
    selectedDestination: SnapshotDestination,
    onSelectDestination: (SnapshotDestination) -> Unit,
    framingMode: SnapshotFramingMode,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    allowedResolutions: List<SnapshotResolution>,
    allowedFormats: List<SnapshotFormat>,
    effectiveLocalFormat: SnapshotFormat,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    effectiveBatterySaver: Boolean,
    isSevereThermal: Boolean,
    thermalProtectionActive: Boolean,
    chromaKeyAvailable: Boolean,
    transparentCutoutEnabled: Boolean,
    onTransparentCutoutEnabledChange: (Boolean) -> Unit,
    chromaKeyTolerance: Float,
    onChromaKeyToleranceChange: (Float) -> Unit,
    exportStickerWebp: Boolean,
    onExportStickerWebpChange: (Boolean) -> Unit,
    activeTransparentCutout: Boolean,
    activeStickerWebp: Boolean,
    activeChromaKeyConfig: ChromaKeyConfig?,
    motionExportAvailable: Boolean,
    includeMotionPhoto: Boolean,
    onIncludeMotionPhotoChange: (Boolean) -> Unit,
    exportAnimatedWebp: Boolean,
    onExportAnimatedWebpChange: (Boolean) -> Unit,
    activeMotionPhoto: Boolean,
    activeAnimatedWebp: Boolean,
    motionReplayClip: ReplayMicroVideoClip?,
    animatedWebpExporter: (suspend (ReplayMicroVideoClip, Bitmap?) -> ByteArray?)?,
    snapshotName: String,
    onSnapshotNameChange: (String) -> Unit,
    snapshotDescription: String,
    onSnapshotDescriptionChange: (String) -> Unit,
    snapshotMetadata: SnapshotMetadata,
    profileCaption: String,
    onProfileCaptionChange: (String) -> Unit,
    postcardTo: String,
    onPostcardToChange: (String) -> Unit,
    postcardToTouched: Boolean,
    onMarkPostcardToTouched: () -> Unit,
    postcardSender: String,
    onPostcardSenderChange: (String) -> Unit,
    postcardSubject: String,
    onPostcardSubjectChange: (String) -> Unit,
    postcardMessage: String,
    onPostcardMessageChange: (String) -> Unit,
    showHudInSnapshot: Boolean,
    onShowHudInSnapshotChange: (Boolean) -> Unit,
    showUiInSnapshot: Boolean,
    onShowUiInSnapshotChange: (Boolean) -> Unit,
    freezeFrameEnabled: Boolean,
    onFreezeFrameEnabledChange: (Boolean) -> Unit,
    showPostcardBadge: Boolean,
    onShowPostcardBadgeChange: (Boolean) -> Unit,
    includeLocationMetadata: Boolean,
    onIncludeLocationMetadataChange: (Boolean) -> Unit,
    locationRestrictedByRlva: Boolean,
    includePhotographerAttribution: Boolean,
    onIncludePhotographerAttributionChange: (Boolean) -> Unit,
    includeOutfitCredits: Boolean,
    onIncludeOutfitCreditsChange: (Boolean) -> Unit,
    outfitCredits: List<SnapshotOutfitCredit>,
    onToggleCreditIncluded: (Int, Boolean) -> Unit,
    photoAlbumName: String,
    uploadState: SnapshotUploadState,
    onUploadStateChange: (SnapshotUploadState) -> Unit,
    hasUploadCap: Boolean,
    hasProfileFeedSupport: Boolean,
    hasSendPostcardCap: Boolean,
    hasValidBitmap: Boolean,
    isConnected: Boolean,
    retaking: Boolean,
    isBusySubmitting: Boolean,
    savingToDevice: Boolean,
    onSavingToDeviceChange: (Boolean) -> Unit,
    sharingSnapshot: Boolean,
    onSharingSnapshotChange: (Boolean) -> Unit,
    postingToProfile: Boolean,
    onPostingToProfileChange: (Boolean) -> Unit,
    sendingPostcard: Boolean,
    onSendingPostcardChange: (Boolean) -> Unit,
    postingToFlickr: Boolean,
    onPostingToFlickrChange: (Boolean) -> Unit,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    onInlineStatus: (String?, Boolean) -> Unit,
    onActiveUploadJobChange: (Job?) -> Unit,
    onSelectResolution: (SnapshotResolution) -> Unit,
    onCustomSnapshotSizeChange: (CustomSnapshotSize) -> Unit,
    onSelectFormat: (SnapshotFormat) -> Unit,
    quoteProviderOverride: (suspend (name: String, description: String) -> AssetUploadQuote)?,
    profileFeedUploaderOverride: (suspend (pngBytes: ByteArray, caption: String, includeLocation: Boolean) -> ProfileFeedUploadResult)?,
    postcardSenderOverride: (suspend (jpegBytes: ByteArray, recipientEmail: String, senderName: String, subject: String, message: String) -> Unit)?,
    onStatusMessage: (String) -> Unit,
) {
    val _ = selectedFormat
    // 2. Destination Selector Chips (Profile Feed, Postcard, Inventory, Device)
    SnapshotPreviewDestinationRow(
        selectedDestination = selectedDestination,
        enabled = !isBusySubmitting && !savingToDevice && !sharingSnapshot,
        onSelectDestination = onSelectDestination,
    )

    // 3. Destination-specific form & controls
    when (selectedDestination) {
        SnapshotDestination.PROFILE_FEED -> {
            SnapshotPreviewProfileFeedSection(
                host = host,
                caption = profileCaption,
                onCaptionChange = onProfileCaptionChange,
                includeLocation = includeLocationMetadata,
                onIncludeLocationChange = onIncludeLocationMetadataChange,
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
                    onPostingToProfileChange(true)
                    onInlineStatus(null, false)
                    onActiveUploadJobChange(
                        launchSnapshotProfileFeedUpload(
                            scope = scope,
                            ctx = ctx,
                            host = host,
                            bitmap = bmp,
                            effectiveResolution = effectiveResolution,
                            framingMode = framingMode,
                            showPostcardBadge = showPostcardBadge,
                            snapshotMetadata = snapshotMetadata,
                            is360Panorama = is360Panorama,
                            deviceTier = deviceTier,
                            effectiveCustomSize = effectiveCustomSize,
                            profileCaption = profileCaption,
                            includeLocationMetadata = includeLocationMetadata,
                            profileFeedUploaderOverride = profileFeedUploaderOverride,
                            performHaptic = performHaptic,
                            onInlineStatus = onInlineStatus,
                            onStatusMessage = onStatusMessage,
                            onFinished = { onPostingToProfileChange(false) },
                        ),
                    )
                },
            )
        }

        SnapshotDestination.POSTCARD -> {
            SnapshotPreviewPostcardSection(
                host = host,
                recipientEmail = postcardTo,
                onRecipientEmailChange = onPostcardToChange,
                recipientEmailInvalid = postcardToTouched && !EmailValidator.isValidEmail(postcardTo),
                senderName = postcardSender,
                onSenderNameChange = onPostcardSenderChange,
                subject = postcardSubject,
                onSubjectChange = onPostcardSubjectChange,
                message = postcardMessage,
                onMessageChange = onPostcardMessageChange,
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
                        onInlineStatus(ctx.getString(UiComponentsR.string.core_notice_rlva_location_restricted), true)
                        return@SnapshotPreviewPostcardSection
                    }
                    onMarkPostcardToTouched()
                    if (!EmailValidator.isValidEmail(postcardTo)) {
                        val msg = ctx.getString(R.string.snapshot_preview_postcard_to_invalid)
                        performHaptic(HapticEffect.REJECT)
                        onInlineStatus(msg, true)
                        return@SnapshotPreviewPostcardSection
                    }
                    val bmp = rawBitmap ?: return@SnapshotPreviewPostcardSection
                    if (bmp.isRecycled || !hasSendPostcardCap || isBusySubmitting) return@SnapshotPreviewPostcardSection
                    onSendingPostcardChange(true)
                    onInlineStatus(null, false)
                    onActiveUploadJobChange(
                        launchSnapshotPostcardSend(
                            scope = scope,
                            ctx = ctx,
                            host = host,
                            bitmap = bmp,
                            effectiveResolution = effectiveResolution,
                            framingMode = framingMode,
                            showPostcardBadge = showPostcardBadge,
                            snapshotMetadata = snapshotMetadata,
                            is360Panorama = is360Panorama,
                            deviceTier = deviceTier,
                            effectiveCustomSize = effectiveCustomSize,
                            recipientEmail = postcardTo.trim(),
                            senderName = postcardSender.trim(),
                            subject = postcardSubject.trim(),
                            message = postcardMessage.trim(),
                            postcardSenderOverride = postcardSenderOverride,
                            performHaptic = performHaptic,
                            onInlineStatus = onInlineStatus,
                            onStatusMessage = onStatusMessage,
                            onFinished = { onSendingPostcardChange(false) },
                        ),
                    )
                },
            )
        }

        SnapshotDestination.FLICKR -> SnapshotPreviewFlickrSection(
            host = host, rawBitmap = rawBitmap, effectiveResolution = effectiveResolution,
            effectiveCustomSize = effectiveCustomSize, framingMode = framingMode,
            showPostcardBadge = showPostcardBadge, is360Panorama = is360Panorama,
            deviceTier = deviceTier, snapshotMetadata = snapshotMetadata,
            includeLocation = includeLocationMetadata, onIncludeLocationChange = onIncludeLocationMetadataChange,
            locationRestrictedByRlva = locationRestrictedByRlva,
            includeOutfitCredits = includeOutfitCredits, onIncludeOutfitCreditsChange = onIncludeOutfitCreditsChange,
            posting = postingToFlickr, onPostingChange = onPostingToFlickrChange,
            onActiveJobChange = onActiveUploadJobChange,
            enabled = hasValidBitmap && !retaking && !isBusySubmitting && !savingToDevice && !sharingSnapshot,
            inlineStatus = inlineStatus, inlineStatusIsError = inlineStatusIsError,
            onInlineStatus = onInlineStatus,
            onStatusMessage = onStatusMessage,
        )

        SnapshotDestination.DEVICE, SnapshotDestination.INVENTORY -> {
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
                onSelectResolution = onSelectResolution,
                onCustomSnapshotSizeChange = onCustomSnapshotSizeChange,
                onSelectFormat = onSelectFormat,
            )

            if (chromaKeyAvailable) {
                SnapshotPreviewCutoutSection(
                    transparentCutoutEnabled = transparentCutoutEnabled,
                    onTransparentCutoutEnabledChange = onTransparentCutoutEnabledChange,
                    exportStickerWebp = exportStickerWebp,
                    onExportStickerWebpChange = onExportStickerWebpChange,
                    tolerance = chromaKeyTolerance,
                    onToleranceChange = onChromaKeyToleranceChange,
                    enabled = !retaking && !savingToDevice && !sharingSnapshot,
                )
            }

            SnapshotPreviewMetadataFieldsSection(
                host = host,
                snapshotName = snapshotName,
                snapshotDescription = snapshotDescription,
                enabled = !isBusySubmitting,
                onSnapshotNameChange = onSnapshotNameChange,
                onSnapshotDescriptionChange = onSnapshotDescriptionChange,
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
                onShowPostcardBadgeChange = onShowPostcardBadgeChange,
                includeLocationMetadata = includeLocationMetadata,
                onIncludeLocationMetadataChange = onIncludeLocationMetadataChange,
                locationRestrictedByRlva = locationRestrictedByRlva,
                includePhotographerAttribution = includePhotographerAttribution,
                onIncludePhotographerAttributionChange = onIncludePhotographerAttributionChange,
                retaking = retaking,
                isUploadingOrQuoting = isBusySubmitting,
                savingToDevice = savingToDevice,
                sharingSnapshot = sharingSnapshot,
            )

            SnapshotPreviewOutfitCreditsSection(
                includeOutfitCredits = includeOutfitCredits,
                onIncludeOutfitCreditsChange = onIncludeOutfitCreditsChange,
                outfitCredits = outfitCredits,
                onToggleCreditIncluded = onToggleCreditIncluded,
                enabled = !retaking && !savingToDevice && !sharingSnapshot,
                onCopyStyleCardFeedback = { msg ->
                    onInlineStatus(msg, false)
                    onStatusMessage(msg)
                },
                performHaptic = performHaptic,
            )

            if (motionExportAvailable) {
                SnapshotPreviewMotionSection(
                    includeMotionPhoto = includeMotionPhoto,
                    onIncludeMotionPhotoChange = onIncludeMotionPhotoChange,
                    exportAnimatedWebp = exportAnimatedWebp,
                    onExportAnimatedWebpChange = onExportAnimatedWebpChange,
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
                        onSavingToDeviceChange(true)
                        onInlineStatus(null, false)
                        launchSnapshotSaveToDevice(
                            scope = scope,
                            ctx = ctx,
                            host = host,
                            bitmap = bmp,
                            effectiveLocalFormat = effectiveLocalFormat,
                            effectiveResolution = effectiveResolution,
                            effectiveCustomSize = effectiveCustomSize,
                            framingMode = framingMode,
                            snapshotName = snapshotName,
                            snapshotMetadata = snapshotMetadata,
                            showPostcardBadge = showPostcardBadge,
                            is360Panorama = is360Panorama,
                            deviceTier = deviceTier,
                            effectiveBatterySaver = effectiveBatterySaver,
                            isSevereThermal = isSevereThermal,
                            thermalProtectionActive = thermalProtectionActive,
                            activeMotionPhoto = activeMotionPhoto,
                            activeAnimatedWebp = activeAnimatedWebp,
                            motionReplayClip = motionReplayClip,
                            animatedWebpExporter = animatedWebpExporter,
                            activeChromaKeyConfig = activeChromaKeyConfig,
                            activeStickerWebp = activeStickerWebp,
                            performHaptic = performHaptic,
                            onInlineStatus = onInlineStatus,
                            onStatusMessage = onStatusMessage,
                            onFinished = { onSavingToDeviceChange(false) },
                        )
                    },
                    onShare = {
                        val bmp = rawBitmap
                        if (bmp == null || bmp.isRecycled || sharingSnapshot || savingToDevice) return@SnapshotPreviewDeviceSection
                        onSharingSnapshotChange(true)
                        onInlineStatus(null, false)
                        launchSnapshotShare(
                            scope = scope,
                            ctx = ctx,
                            bitmap = bmp,
                            effectiveLocalFormat = effectiveLocalFormat,
                            effectiveResolution = effectiveResolution,
                            effectiveCustomSize = effectiveCustomSize,
                            framingMode = framingMode,
                            snapshotName = snapshotName,
                            snapshotMetadata = snapshotMetadata,
                            showPostcardBadge = showPostcardBadge,
                            is360Panorama = is360Panorama,
                            deviceTier = deviceTier,
                            effectiveBatterySaver = effectiveBatterySaver,
                            isSevereThermal = isSevereThermal,
                            thermalProtectionActive = thermalProtectionActive,
                            activeMotionPhoto = activeMotionPhoto,
                            activeAnimatedWebp = activeAnimatedWebp,
                            motionReplayClip = motionReplayClip,
                            animatedWebpExporter = animatedWebpExporter,
                            activeChromaKeyConfig = activeChromaKeyConfig,
                            activeStickerWebp = activeStickerWebp,
                            performHaptic = performHaptic,
                            onInlineStatus = onInlineStatus,
                            onStatusMessage = onStatusMessage,
                            onFinished = { onSharingSnapshotChange(false) },
                        )
                    },
                )
            } else {
                SnapshotPreviewInventorySection(
                    host = host,
                    rawBitmap = rawBitmap,
                    photoAlbumName = photoAlbumName,
                    uploadState = uploadState,
                    onUploadStateChange = onUploadStateChange,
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
                    onStartUploadJob = onActiveUploadJobChange,
                    onInlineStatus = onInlineStatus,
                    onStatusMessage = onStatusMessage,
                    performHaptic = performHaptic,
                )
            }
        }
    }
}

private fun launchSnapshotProfileFeedUpload(
    scope: kotlinx.coroutines.CoroutineScope,
    ctx: android.content.Context,
    host: ViewerHost,
    bitmap: Bitmap,
    effectiveResolution: SnapshotResolution,
    framingMode: SnapshotFramingMode,
    showPostcardBadge: Boolean,
    snapshotMetadata: SnapshotMetadata,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    effectiveCustomSize: CustomSnapshotSize,
    profileCaption: String,
    includeLocationMetadata: Boolean,
    profileFeedUploaderOverride: (suspend (pngBytes: ByteArray, caption: String, includeLocation: Boolean) -> ProfileFeedUploadResult)?,
    performHaptic: (HapticEffect) -> Unit,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
    onFinished: () -> Unit,
): Job = scope.launch {
    try {
        val pngBytes = SnapshotCapture.encodeBitmapForSocialUpload(
            bitmap = bitmap,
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
            profileFeedUploaderOverride(pngBytes, profileCaption, includeLocationMetadata)
        } else {
            host.session.uploadSnapshotToProfileFeed(
                pngBytes = pngBytes,
                caption = profileCaption,
                includeLocation = includeLocationMetadata,
            )
        }
        val msg = ctx.getString(R.string.snapshot_preview_profile_posted_banner)
        performHaptic(HapticEffect.CONFIRM)
        onInlineStatus(msg, false)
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
        onInlineStatus(msg, true)
        onStatusMessage(msg)
    } finally {
        onFinished()
    }
}

private fun launchSnapshotPostcardSend(
    scope: kotlinx.coroutines.CoroutineScope,
    ctx: android.content.Context,
    host: ViewerHost,
    bitmap: Bitmap,
    effectiveResolution: SnapshotResolution,
    framingMode: SnapshotFramingMode,
    showPostcardBadge: Boolean,
    snapshotMetadata: SnapshotMetadata,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    effectiveCustomSize: CustomSnapshotSize,
    recipientEmail: String,
    senderName: String,
    subject: String,
    message: String,
    postcardSenderOverride: (suspend (jpegBytes: ByteArray, recipientEmail: String, senderName: String, subject: String, message: String) -> Unit)?,
    performHaptic: (HapticEffect) -> Unit,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
    onFinished: () -> Unit,
): Job = scope.launch {
    try {
        val jpegBytes = SnapshotCapture.encodeBitmapForSocialUpload(
            bitmap = bitmap,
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
            postcardSenderOverride(jpegBytes, recipientEmail, senderName, subject, message)
        } else {
            host.session.sendSnapshotPostcard(
                jpegBytes = jpegBytes,
                recipientEmail = recipientEmail,
                senderName = senderName,
                subject = subject,
                message = message,
            )
        }
        val msg = ctx.getString(R.string.snapshot_preview_postcard_sent_banner)
        performHaptic(HapticEffect.CONFIRM)
        onInlineStatus(msg, false)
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
        onInlineStatus(msg, true)
        onStatusMessage(msg)
    } finally {
        onFinished()
    }
}

private fun launchSnapshotSaveToDevice(
    scope: kotlinx.coroutines.CoroutineScope,
    ctx: android.content.Context,
    host: ViewerHost,
    bitmap: Bitmap,
    effectiveLocalFormat: SnapshotFormat,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    snapshotName: String,
    snapshotMetadata: SnapshotMetadata,
    showPostcardBadge: Boolean,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    effectiveBatterySaver: Boolean,
    isSevereThermal: Boolean,
    thermalProtectionActive: Boolean,
    activeMotionPhoto: Boolean,
    activeAnimatedWebp: Boolean,
    motionReplayClip: ReplayMicroVideoClip?,
    animatedWebpExporter: (suspend (ReplayMicroVideoClip, Bitmap?) -> ByteArray?)?,
    activeChromaKeyConfig: ChromaKeyConfig?,
    activeStickerWebp: Boolean,
    performHaptic: (HapticEffect) -> Unit,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
    onFinished: () -> Unit,
) {
    val _ = scope.launch {
        try {
            val saved = saveSnapshotPreviewToDevice(
                context = ctx,
                bitmap = bitmap,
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
                onInlineStatus(msg, false)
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
                onInlineStatus(msg, true)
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
            onInlineStatus(msg, true)
            onStatusMessage(msg)
        } finally {
            onFinished()
        }
    }
}

private fun launchSnapshotShare(
    scope: kotlinx.coroutines.CoroutineScope,
    ctx: android.content.Context,
    bitmap: Bitmap,
    effectiveLocalFormat: SnapshotFormat,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    snapshotName: String,
    snapshotMetadata: SnapshotMetadata,
    showPostcardBadge: Boolean,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    effectiveBatterySaver: Boolean,
    isSevereThermal: Boolean,
    thermalProtectionActive: Boolean,
    activeMotionPhoto: Boolean,
    activeAnimatedWebp: Boolean,
    motionReplayClip: ReplayMicroVideoClip?,
    animatedWebpExporter: (suspend (ReplayMicroVideoClip, Bitmap?) -> ByteArray?)?,
    activeChromaKeyConfig: ChromaKeyConfig?,
    activeStickerWebp: Boolean,
    performHaptic: (HapticEffect) -> Unit,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
    onFinished: () -> Unit,
) {
    val chooserTitle = ctx.getString(R.string.snapshot_preview_share_chooser_title)
    val _ = scope.launch {
        try {
            val prepared = prepareSnapshotPreviewForShare(
                context = ctx,
                bitmap = bitmap,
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
                onInlineStatus(msg, true)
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
            onInlineStatus(msg, true)
            onStatusMessage(msg)
        } finally {
            onFinished()
        }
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
