package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EmailValidator
import app.linkpoint.core.net.ProfileFeedUploadResult
import app.linkpoint.core.net.WebProfileSnapshotClient
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.AnimatedWebpEncoder
import app.linkpoint.viewer.world.ChromaKeyConfig
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.ReplayMicroVideoClip
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotJ2kPayload
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.math.roundToInt

internal const val SNAPSHOT_MAX_NAME_LENGTH = 63
internal const val SNAPSHOT_MAX_DESCRIPTION_LENGTH = 127
internal const val SNAPSHOT_MAX_POSTCARD_SUBJECT_LENGTH = 255
internal const val SNAPSHOT_MAX_POSTCARD_MESSAGE_LENGTH = 1024
internal const val PHOTO_ALBUM_TYPE_DEFAULT = 15

/** Export / sharing destination active in [SnapshotPreviewSheet]. */
enum class SnapshotDestination {
    PROFILE_FEED,
    POSTCARD,
    INVENTORY,
    DEVICE,
}

/** Two-step upload state for [SnapshotPreviewSheet], ensuring zero L$ charges before confirmation. */
internal sealed class SnapshotUploadState {
    data object Idle : SnapshotUploadState()
    data object EncodingAndQuoting : SnapshotUploadState()
    data class Quoted(
        val quote: AssetUploadQuote,
        val payload: SnapshotJ2kPayload,
    ) : SnapshotUploadState()
    data object Uploading : SnapshotUploadState()
    data class Uploaded(val result: AssetUploadResult) : SnapshotUploadState()
    data class Failed(val message: String) : SnapshotUploadState()
}

internal fun sanitizeSnapshotName(raw: String): String = raw.take(SNAPSHOT_MAX_NAME_LENGTH)

internal fun sanitizeSnapshotDescription(raw: String): String = raw.take(SNAPSHOT_MAX_DESCRIPTION_LENGTH)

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

/** Frozen capture-time location and timestamp anchor captured once per snapshot frame. */
internal data class SnapshotCaptureAnchor(
    val regionName: String?,
    val parcelName: String?,
    val x: Int?,
    val y: Int?,
    val z: Int?,
    val gridX: Int? = null,
    val gridY: Int? = null,
    val capturedAt: Instant,
)

internal fun captureSnapshotAnchor(
    session: ViewerSession,
    now: () -> Instant = Instant::now,
): SnapshotCaptureAnchor {
    val region = session.region.value
    val pos = session.agentPosition.value
    return SnapshotCaptureAnchor(
        regionName = region?.name,
        parcelName = session.parcel.value?.name,
        x = pos?.x?.roundToInt(),
        y = pos?.y?.roundToInt(),
        z = pos?.z?.roundToInt(),
        gridX = region?.gridX,
        gridY = region?.gridY,
        capturedAt = now(),
    )
}

/** Subset of [SnapshotMetadata] fields actually rendered by [SnapshotCapture.applyPostcardBadge]. */
internal data class SnapshotPreviewBadgeKey(
    val regionName: String?,
    val parcelName: String?,
    val slurl: String?,
    val photographerName: String?,
)

internal fun snapshotPreviewBadgeKey(
    showPostcardBadge: Boolean,
    is360Panorama: Boolean,
    metadata: SnapshotMetadata,
): SnapshotPreviewBadgeKey? = if (showPostcardBadge && !is360Panorama) {
    SnapshotPreviewBadgeKey(
        regionName = metadata.effectiveRegionName(),
        parcelName = metadata.effectiveParcelName(),
        slurl = metadata.effectiveSlurl(),
        photographerName = metadata.effectivePhotographerName(),
    )
} else {
    null
}

/**
 * Step 1 of interactive snapshot upload: encode the framed snapshot to `.j2c` and request a
 * server fee quote via `NewFileAgentInventory` (`inventory_type = "snapshot"`, Photo Album).
 * Never calls `confirmAssetUpload` and never deducts L$.
 */
internal suspend fun requestSnapshotQuoteAndEncode(
    name: String,
    description: String,
    encodeJ2k: suspend () -> SnapshotJ2kPayload,
    requestQuote: suspend (cleanName: String, cleanDescription: String) -> AssetUploadQuote,
    unknownError: String,
    mapError: (Throwable) -> String = { unknownError },
): SnapshotUploadState = try {
    val cleanName = sanitizeSnapshotName(name.trim()).ifBlank { SnapshotCapture.defaultSnapshotName() }
    val cleanDesc = sanitizeSnapshotDescription(description.trim())
    val payload = encodeJ2k()
    val quote = requestQuote(cleanName, cleanDesc)
    SnapshotUploadState.Quoted(quote = quote, payload = payload)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    SnapshotUploadState.Failed(mapError(e))
}

/**
 * Step 2 of interactive snapshot upload: transmit the encoded `.j2c` codestream to the server's
 * one-time uploader URL after the resident explicitly taps Confirm Upload.
 */
internal suspend fun confirmSnapshotUpload(
    quoted: SnapshotUploadState.Quoted,
    confirmUpload: suspend (AssetUploadQuote, ByteArray) -> AssetUploadResult,
    unknownError: String,
    mapError: (Throwable) -> String = { unknownError },
): SnapshotUploadState = try {
    val result = confirmUpload(quoted.quote, quoted.payload.bytes)
    SnapshotUploadState.Uploaded(result)
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    SnapshotUploadState.Failed(mapError(e))
}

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
    hideHudBeforeCapture: Boolean,
    retaking: Boolean,
    onSelectFormat: (SnapshotFormat) -> Unit,
    onSelectResolution: (SnapshotResolution) -> Unit,
    onHideHudBeforeCaptureChange: (Boolean) -> Unit,
    onRetake: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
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
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()

    val connState by host.session.state.collectAsStateWithLifecycle()
    val caps by host.session.capabilities.collectAsStateWithLifecycle()
    val hasProfileFeedCreds by host.session.hasProfileFeedSupport.collectAsStateWithLifecycle()
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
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
    var includePhotographerAttribution by remember { mutableStateOf(false) }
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
    var inlineStatus by remember { mutableStateOf<String?>(null) }
    var inlineStatusIsError by remember { mutableStateOf(false) }
    var activeUploadJob by remember { mutableStateOf<Job?>(null) }

    val captureAnchor = remember(rawBitmap) {
        captureSnapshotAnchor(host.session)
    }
    val snapshotMetadata = remember(
        captureAnchor,
        host.session.selfName,
        snapshotDescription,
        includeLocationMetadata,
        includePhotographerAttribution,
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
    val isSubmittingSocial = postingToProfile || sendingPostcard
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
        paneTitleText = sheetTitle,
        modifier = modifier,
        canDismiss = canDismiss,
        delegateHeaderFocus = true,
        compactHeightScrollAdaptive = false,
        headerFocusRequester = headerFocusRequester,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        scrimTestTag = "snapshot_preview_backdrop",
    ) {
        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        val isBottomSheet = adaptiveSpec.presentation == AdaptiveSheetPresentation.BOTTOM_SHEET
        val twoColumn = adaptiveSpec.twoColumn
        val sectionSpacing = LocalLinkpointDensity.current.sectionSpacing
        val cardPadding = LocalLinkpointDensity.current.cardPadding
        val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing

        val headerContent: @Composable () -> Unit = {
            // Header: title + Retake + Close
            SnapshotPreviewHeader(
                sheetTitle = sheetTitle,
                headerFocusRequester = headerFocusRequester,
                retakeEnabled = !retaking && !isBusySubmitting && !savingToDevice,
                canDismiss = canDismiss,
                onRetake = {
                    invalidateQuote()
                    inlineStatus = null
                    inlineStatusIsError = false
                    onRetake()
                },
                onDismiss = {
                    if (canDismiss) {
                        dismissSheet()
                    }
                },
            )
        }

        val previewImageContent: @Composable () -> Unit = {
            // 1. Framed Preview Image + Crop/Fit corner toggle + resolution caption
            val previewLocalW = if (activeStickerWebp) SnapshotCapture.STICKER_MAX_DIMENSION else localW
            val previewLocalH = if (activeStickerWebp) SnapshotCapture.STICKER_MAX_DIMENSION else localH
            val previewFormatLabel = if (activeStickerWebp) {
                stringResource(R.string.snapshot_preview_sticker_webp_format)
            } else {
                stringResource(effectiveLocalFormat.labelRes)
            }
            SnapshotPreviewImageCard(
                displayBmp = framedPreviewBitmap ?: rawBitmap,
                beforeBmp = if (splitCurtainEnabled) framedBeforeBitmap ?: beforeBitmap else beforeBitmap,
                beforeBmpKey = beforeBitmap,
                beforeLabel = beforeLabel,
                splitCurtainEnabled = splitCurtainEnabled,
                onSplitCurtainEnabledChange = { splitCurtainEnabled = it },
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
                onFramingModeChange = { mode ->
                    if (framingMode != mode) {
                        framingMode = mode
                        invalidateQuote()
                    }
                },
            )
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
                        includeLocation = includeLocationMetadata,
                        onIncludeLocationChange = { includeLocationMetadata = it },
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
                        isConnected = isConnected,
                        sending = sendingPostcard,
                        enabled = hasValidBitmap && !retaking && !isBusySubmitting && !savingToDevice && !sharingSnapshot,
                        inlineStatus = inlineStatus,
                        inlineStatusIsError = inlineStatusIsError,
                        onSend = {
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
                        hideHudBeforeCapture = hideHudBeforeCapture,
                        onHideHudBeforeCaptureChange = onHideHudBeforeCaptureChange,
                        freezeFrameEnabled = freezeFrameEnabled,
                        onFreezeFrameEnabledChange = onFreezeFrameEnabledChange,
                        is360Panorama = is360Panorama,
                        showPostcardBadge = showPostcardBadge,
                        onShowPostcardBadgeChange = { enabled ->
                            showPostcardBadge = enabled
                            invalidateQuote()
                        },
                        includeLocationMetadata = includeLocationMetadata,
                        onIncludeLocationMetadataChange = { includeLocationMetadata = it },
                        includePhotographerAttribution = includePhotographerAttribution,
                        onIncludePhotographerAttributionChange = { includePhotographerAttribution = it },
                        retaking = retaking,
                        isUploadingOrQuoting = isBusySubmitting,
                        savingToDevice = savingToDevice,
                        sharingSnapshot = sharingSnapshot,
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

        val sheetContainerModifier = Modifier
            .fillMaxWidth()
            .then(
                if (isBottomSheet) {
                    Modifier.safeAreaChromePadding(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                } else {
                    Modifier
                },
            )
            .testTag("snapshot_preview_sheet")

        if (twoColumn) {
            Column(
                modifier = sheetContainerModifier
                    .padding(horizontal = sectionSpacing, vertical = cardPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                headerContent()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .testTag("snapshot_preview_two_column_row"),
                    horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .testTag("snapshot_preview_preview_pane"),
                        verticalArrangement = Arrangement.spacedBy(listSpacing),
                    ) {
                        previewImageContent()
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .testTag("snapshot_preview_controls_pane"),
                        verticalArrangement = Arrangement.spacedBy(listSpacing),
                    ) {
                        controlsContent()
                    }
                }
            }
        } else {
            Column(
                modifier = sheetContainerModifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = sectionSpacing, vertical = cardPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                headerContent()
                previewImageContent()
                controlsContent()
            }
        }
    }
}

@Composable
private fun SnapshotPreviewInventorySection(
    host: ViewerHost,
    rawBitmap: Bitmap?,
    photoAlbumName: String,
    uploadState: SnapshotUploadState,
    onUploadStateChange: (SnapshotUploadState) -> Unit,
    hasUploadCap: Boolean,
    hasValidBitmap: Boolean,
    isConnected: Boolean,
    retaking: Boolean,
    isBusySubmitting: Boolean,
    sharingSnapshot: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    snapshotName: String,
    snapshotDescription: String,
    showPostcardBadge: Boolean,
    is360Panorama: Boolean,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    deviceTier: app.linkpoint.core.DeviceTier,
    snapshotMetadata: SnapshotMetadata,
    quoteProviderOverride: (suspend (String, String) -> AssetUploadQuote)?,
    onStartUploadJob: (Job) -> Unit,
    onInlineStatus: (String?, Boolean) -> Unit,
    onStatusMessage: (String) -> Unit,
    performHaptic: (HapticEffect) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    SnapshotPreviewFeeAndStatusSection(
        photoAlbumName = photoAlbumName,
        uploadState = uploadState,
        hasUploadCap = hasUploadCap,
        isConnected = isConnected,
        inlineStatus = inlineStatus,
        inlineStatusIsError = inlineStatusIsError,
    )

    val uploadButtonText = when (uploadState) {
        SnapshotUploadState.EncodingAndQuoting -> stringResource(R.string.snapshot_preview_quoting)

        SnapshotUploadState.Uploading -> stringResource(R.string.phototools_action_uploading)

        is SnapshotUploadState.Quoted -> if (uploadState.quote.uploadPrice > 0) {
            stringResource(R.string.snapshot_preview_confirm_upload_fee, uploadState.quote.uploadPrice)
        } else {
            stringResource(R.string.snapshot_preview_confirm_upload_free)
        }

        else -> stringResource(R.string.snapshot_preview_upload_sl)
    }
    val uploadButtonEnabled = hasUploadCap &&
        hasValidBitmap &&
        !retaking &&
        !isBusySubmitting &&
        !sharingSnapshot

    ThemedButton(
        onClick = {
            val bmp = rawBitmap ?: return@ThemedButton
            if (bmp.isRecycled || !hasUploadCap || isBusySubmitting) return@ThemedButton
            val unknownError = ctx.getString(R.string.phototools_error_unknown)
            when (uploadState) {
                is SnapshotUploadState.Quoted -> {
                    onUploadStateChange(SnapshotUploadState.Uploading)
                    onInlineStatus(null, false)
                    onStartUploadJob(
                        scope.launch {
                            val next = confirmSnapshotUpload(
                                quoted = uploadState,
                                confirmUpload = { q, bytes -> host.session.confirmAssetUpload(q, bytes) },
                                unknownError = unknownError,
                                mapError = { err ->
                                    err.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.phototools_error_unknown,
                                        logTag = "SnapshotPreview",
                                    )
                                },
                            )
                            onUploadStateChange(next)
                            when (next) {
                                is SnapshotUploadState.Uploaded -> {
                                    val shortId = next.result.assetId.toString().take(8)
                                    val msg = ctx.getString(
                                        R.string.snapshot_preview_uploaded_banner,
                                        photoAlbumName,
                                        shortId,
                                    )
                                    performHaptic(HapticEffect.CONFIRM)
                                    onInlineStatus(msg, false)
                                    onStatusMessage(msg)
                                }

                                is SnapshotUploadState.Failed -> {
                                    val msg = ctx.getString(
                                        R.string.phototools_status_upload_failed,
                                        next.message,
                                    )
                                    performHaptic(HapticEffect.REJECT)
                                    onInlineStatus(msg, true)
                                    onStatusMessage(msg)
                                }

                                else -> Unit
                            }
                        },
                    )
                }

                else -> {
                    onUploadStateChange(SnapshotUploadState.EncodingAndQuoting)
                    onInlineStatus(null, false)
                    onStartUploadJob(
                        scope.launch {
                            val next = requestSnapshotQuoteAndEncode(
                                name = snapshotName,
                                description = snapshotDescription,
                                encodeJ2k = {
                                    val uploadSource = if (showPostcardBadge && !is360Panorama) {
                                        val framed = SnapshotCapture.frameBitmap(
                                            source = bmp,
                                            resolution = effectiveResolution,
                                            framingMode = framingMode,
                                            deviceTier = deviceTier,
                                            customSize = effectiveCustomSize,
                                        )
                                        val badged = SnapshotCapture.applyPostcardBadge(framed, snapshotMetadata)
                                        if (badged !== framed && framed !== bmp && !framed.isRecycled) {
                                            framed.recycle()
                                        }
                                        badged
                                    } else {
                                        bmp
                                    }
                                    try {
                                        SnapshotCapture.encodeBitmapToJ2c(
                                            bitmap = uploadSource,
                                            resolution = if (uploadSource !== bmp) SnapshotResolution.NATIVE else effectiveResolution,
                                            framingMode = framingMode,
                                            deviceTier = deviceTier,
                                            customSize = if (uploadSource !== bmp) null else effectiveCustomSize,
                                        )
                                    } finally {
                                        if (uploadSource !== bmp && !uploadSource.isRecycled) {
                                            uploadSource.recycle()
                                        }
                                    }
                                },
                                requestQuote = { cleanName, cleanDesc ->
                                    if (quoteProviderOverride != null) {
                                        quoteProviderOverride(cleanName, cleanDesc)
                                    } else {
                                        host.session.requestSnapshotUploadQuote(
                                            name = cleanName,
                                            description = cleanDesc,
                                        )
                                    }
                                },
                                unknownError = unknownError,
                                mapError = { err ->
                                    err.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.phototools_error_unknown,
                                        logTag = "SnapshotPreview",
                                    )
                                },
                            )
                            onUploadStateChange(next)
                            if (next is SnapshotUploadState.Failed) {
                                val msg = ctx.getString(
                                    R.string.phototools_status_upload_failed,
                                    next.message,
                                )
                                performHaptic(HapticEffect.REJECT)
                                onInlineStatus(msg, true)
                                onStatusMessage(msg)
                            }
                        },
                    )
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("snapshot_preview_upload_action"),
        variant = ThemedButtonVariant.PRIMARY,
        enabled = uploadButtonEnabled,
    ) {
        Text(
            text = uploadButtonText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SnapshotPreviewDestinationRow(
    selectedDestination: SnapshotDestination,
    enabled: Boolean,
    onSelectDestination: (SnapshotDestination) -> Unit,
) {
    FocusableHorizontalStrip(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .testTag("snapshot_preview_destination_row"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SnapshotDestination.entries.forEach { dest ->
            val labelRes = when (dest) {
                SnapshotDestination.PROFILE_FEED -> R.string.snapshot_preview_dest_profile_feed
                SnapshotDestination.POSTCARD -> R.string.snapshot_preview_dest_postcard
                SnapshotDestination.INVENTORY -> R.string.snapshot_preview_dest_inventory
                SnapshotDestination.DEVICE -> R.string.snapshot_preview_dest_device
            }
            ThemedChip(
                onClick = { onSelectDestination(dest) },
                label = { Text(stringResource(labelRes)) },
                modifier = Modifier
                    .stripFocusableItem()
                    .testTag("snapshot_preview_dest_${dest.name.lowercase()}"),
                selected = selectedDestination == dest,
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun SnapshotPreviewDeviceSection(
    hasValidBitmap: Boolean,
    retaking: Boolean,
    savingToDevice: Boolean,
    sharingSnapshot: Boolean,
    isBusySubmitting: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    onSaveToDevice: () -> Unit,
    onShare: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(
                R.string.snapshot_preview_destination,
                stringResource(R.string.snapshot_preview_dest_device_name),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.snapshot_preview_fee_free),
            style = MaterialTheme.typography.labelLarge,
            color = cs.secondary,
            modifier = Modifier.testTag("snapshot_preview_fee"),
        )
    }

    SnapshotPreviewStatusBanner(inlineStatus = inlineStatus, isError = inlineStatusIsError)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedButton(
            onClick = onSaveToDevice,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_save_device"),
            variant = ThemedButtonVariant.PRIMARY,
            enabled = hasValidBitmap && !retaking && !savingToDevice && !sharingSnapshot && !isBusySubmitting,
        ) {
            Text(
                text = stringResource(
                    if (savingToDevice) R.string.phototools_action_saving else R.string.snapshot_preview_save_device,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        ThemedButton(
            onClick = onShare,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_share"),
            variant = ThemedButtonVariant.TONAL,
            enabled = hasValidBitmap && !retaking && !sharingSnapshot && !savingToDevice && !isBusySubmitting,
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Share,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(
                    if (sharingSnapshot) R.string.snapshot_preview_sharing else R.string.snapshot_preview_share,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SnapshotPreviewProfileFeedSection(
    host: ViewerHost,
    caption: String,
    onCaptionChange: (String) -> Unit,
    includeLocation: Boolean,
    onIncludeLocationChange: (Boolean) -> Unit,
    hasProfileFeedSupport: Boolean,
    isConnected: Boolean,
    posting: Boolean,
    enabled: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    onPost: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_profile_feed_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedTextField(
            value = caption,
            onValueChange = onCaptionChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_profile_caption"),
            enabled = enabled,
            label = { Text(stringResource(R.string.snapshot_preview_profile_caption_label)) },
            placeholder = { Text(stringResource(R.string.snapshot_preview_profile_caption_placeholder)) },
            supportingText = { Text("${caption.length}/${WebProfileSnapshotClient.MAX_PROFILE_CAPTION_LENGTH}") },
            minLines = 2,
            maxLines = 4,
        )

        ThemedSwitchRow(
            title = stringResource(R.string.snapshot_preview_include_location_label),
            checked = includeLocation,
            onCheckedChange = onIncludeLocationChange,
            modifier = Modifier.testTag("snapshot_preview_profile_include_location"),
            summary = stringResource(R.string.snapshot_preview_profile_include_location_summary),
            enabled = enabled,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.snapshot_preview_destination,
                    stringResource(R.string.snapshot_preview_dest_profile_feed_name),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.snapshot_preview_fee_free),
                style = MaterialTheme.typography.labelLarge,
                color = cs.secondary,
                modifier = Modifier.testTag("snapshot_preview_fee"),
            )
        }

        if (!hasProfileFeedSupport) {
            Text(
                text = stringResource(
                    if (!isConnected) {
                        R.string.snapshot_preview_profile_unavailable_disconnected
                    } else {
                        R.string.snapshot_preview_profile_unavailable_grid
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("snapshot_preview_profile_unavailable"),
            )
        }

        if (posting) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_profile_posting),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        SnapshotPreviewStatusBanner(inlineStatus = inlineStatus, isError = inlineStatusIsError)

        ThemedButton(
            onClick = onPost,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_post_profile"),
            variant = ThemedButtonVariant.PRIMARY,
            enabled = enabled && hasProfileFeedSupport && !posting,
        ) {
            Text(
                text = stringResource(
                    if (posting) R.string.snapshot_preview_profile_posting else R.string.snapshot_preview_profile_post_action,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SnapshotPreviewPostcardSection(
    host: ViewerHost,
    recipientEmail: String,
    onRecipientEmailChange: (String) -> Unit,
    recipientEmailInvalid: Boolean,
    senderName: String,
    onSenderNameChange: (String) -> Unit,
    subject: String,
    onSubjectChange: (String) -> Unit,
    message: String,
    onMessageChange: (String) -> Unit,
    hasSendPostcardCap: Boolean,
    isConnected: Boolean,
    sending: Boolean,
    enabled: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    onSend: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_postcard_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedTextField(
            value = recipientEmail,
            onValueChange = onRecipientEmailChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_postcard_to"),
            enabled = enabled,
            isError = recipientEmailInvalid,
            errorMessage = if (recipientEmailInvalid) {
                stringResource(R.string.snapshot_preview_postcard_to_invalid)
            } else {
                null
            },
            label = { Text(stringResource(R.string.snapshot_preview_postcard_to_label)) },
            placeholder = { Text(stringResource(R.string.snapshot_preview_postcard_to_placeholder)) },
            supportingText = if (recipientEmailInvalid) {
                { Text(stringResource(R.string.snapshot_preview_postcard_to_invalid)) }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            singleLine = true,
        )

        ThemedTextField(
            value = senderName,
            onValueChange = onSenderNameChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_postcard_sender"),
            enabled = enabled,
            label = { Text(stringResource(R.string.snapshot_preview_postcard_sender_label)) },
            singleLine = true,
        )

        ThemedTextField(
            value = subject,
            onValueChange = onSubjectChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_postcard_subject"),
            enabled = enabled,
            label = { Text(stringResource(R.string.snapshot_preview_postcard_subject_label)) },
            placeholder = { Text(stringResource(R.string.snapshot_preview_postcard_subject_placeholder)) },
            singleLine = true,
        )

        ThemedTextField(
            value = message,
            onValueChange = onMessageChange,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("snapshot_preview_postcard_message"),
            enabled = enabled,
            label = { Text(stringResource(R.string.snapshot_preview_postcard_message_label)) },
            placeholder = { Text(stringResource(R.string.snapshot_preview_postcard_message_placeholder)) },
            minLines = 2,
            maxLines = 4,
        )

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    R.string.snapshot_preview_destination,
                    stringResource(R.string.snapshot_preview_dest_postcard_name),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.snapshot_preview_fee_free),
                style = MaterialTheme.typography.labelLarge,
                color = cs.secondary,
                modifier = Modifier.testTag("snapshot_preview_fee"),
            )
        }

        if (!hasSendPostcardCap) {
            Text(
                text = stringResource(
                    if (!isConnected) {
                        R.string.snapshot_preview_postcard_unavailable_disconnected
                    } else {
                        R.string.snapshot_preview_postcard_unavailable_region
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = cs.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("snapshot_preview_postcard_unavailable"),
            )
        }

        if (sending) {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_postcard_sending),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        SnapshotPreviewStatusBanner(inlineStatus = inlineStatus, isError = inlineStatusIsError)

        ThemedButton(
            onClick = onSend,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_send_postcard"),
            variant = ThemedButtonVariant.PRIMARY,
            enabled = enabled && hasSendPostcardCap && !sending,
        ) {
            Text(
                text = stringResource(
                    if (sending) R.string.snapshot_preview_postcard_sending else R.string.snapshot_preview_postcard_send_action,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SnapshotPreviewStatusBanner(
    inlineStatus: String?,
    isError: Boolean,
) {
    if (inlineStatus.isNullOrBlank()) return
    val cs = MaterialTheme.colorScheme
    val bannerColors = cs.opaqueContainerColors(
        if (isError) ContainerTone.ERROR else ContainerTone.PRIMARY,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        modifier = Modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("snapshot_preview_status"),
        containerColor = bannerColors.container,
        contentColor = bannerColors.content,
        useDefaultBorder = false,
    ) {
        Text(
            text = inlineStatus,
            style = MaterialTheme.typography.bodySmall,
            color = bannerColors.content,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        )
    }
}

@Composable
private fun SnapshotPreviewHeader(
    sheetTitle: String,
    headerFocusRequester: androidx.compose.ui.focus.FocusRequester,
    retakeEnabled: Boolean,
    canDismiss: Boolean,
    onRetake: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Text(
            text = sheetTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .linkpointFocusableHeader(headerFocusRequester),
        )
        ThemedButton(
            onClick = onRetake,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("snapshot_preview_retake"),
            variant = ThemedButtonVariant.TONAL,
            enabled = retakeEnabled,
            contentPadding = PaddingValues(
                horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                vertical = LocalLinkpointLook.current.densityTokens.controlVerticalPadding,
            ),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Refresh,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = cs.primary,
            )
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.snapshot_preview_retake))
        }
        ThemedIconButton(
            onClick = onDismiss,
            enabled = canDismiss,
            modifier = Modifier
                .size(48.dp)
                .testTag("snapshot_preview_close"),
            playInteractionSound = false,
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = stringResource(R.string.snapshot_preview_close_cd),
                tint = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SnapshotPreviewOptionsSection(
    hideHudBeforeCapture: Boolean,
    onHideHudBeforeCaptureChange: (Boolean) -> Unit,
    freezeFrameEnabled: Boolean,
    onFreezeFrameEnabledChange: (Boolean) -> Unit,
    is360Panorama: Boolean,
    showPostcardBadge: Boolean,
    onShowPostcardBadgeChange: (Boolean) -> Unit,
    includeLocationMetadata: Boolean,
    onIncludeLocationMetadataChange: (Boolean) -> Unit,
    includePhotographerAttribution: Boolean,
    onIncludePhotographerAttributionChange: (Boolean) -> Unit,
    retaking: Boolean,
    isUploadingOrQuoting: Boolean,
    savingToDevice: Boolean,
    sharingSnapshot: Boolean,
) {
    // Hide HUD before capture toggle
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_hide_hud_label),
        checked = hideHudBeforeCapture,
        onCheckedChange = onHideHudBeforeCaptureChange,
        modifier = Modifier.testTag("snapshot_preview_hide_hud_toggle"),
        summary = stringResource(R.string.snapshot_preview_hide_hud_summary),
        enabled = !retaking && !isUploadingOrQuoting,
    )

    // Freeze Frame toggle (Firestorm / SL Viewer Freeze Frame parity)
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_freeze_frame_label),
        checked = freezeFrameEnabled,
        onCheckedChange = onFreezeFrameEnabledChange,
        modifier = Modifier.testTag("snapshot_preview_freeze_frame_toggle"),
        summary = stringResource(R.string.snapshot_preview_freeze_frame_summary),
        enabled = !retaking && !isUploadingOrQuoting,
    )

    // Postcard attribution footer toggle (2D snapshots)
    if (!is360Panorama) {
        ThemedSwitchRow(
            title = stringResource(R.string.snapshot_preview_postcard_label),
            checked = showPostcardBadge,
            onCheckedChange = onShowPostcardBadgeChange,
            modifier = Modifier.testTag("snapshot_preview_postcard_toggle"),
            summary = stringResource(R.string.snapshot_preview_postcard_summary),
            enabled = !retaking && !isUploadingOrQuoting && !savingToDevice && !sharingSnapshot,
        )
    }

    // Privacy toggle: include region, parcel, and SLURL in metadata & share caption
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_include_location_label),
        checked = includeLocationMetadata,
        onCheckedChange = onIncludeLocationMetadataChange,
        modifier = Modifier.testTag("snapshot_preview_include_location_toggle"),
        summary = stringResource(R.string.snapshot_preview_include_location_summary),
        enabled = !retaking && !savingToDevice && !sharingSnapshot,
    )

    // Opt-in photographer name attribution
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_include_photographer_label),
        checked = includePhotographerAttribution,
        onCheckedChange = onIncludePhotographerAttributionChange,
        modifier = Modifier.testTag("snapshot_preview_include_photographer_toggle"),
        summary = stringResource(R.string.snapshot_preview_include_photographer_summary),
        enabled = !retaking && !savingToDevice && !sharingSnapshot,
    )
}

@Composable
private fun SnapshotPreviewResolutionAndFormatSection(
    host: ViewerHost,
    deviceTier: app.linkpoint.core.DeviceTier,
    allowedResolutions: List<SnapshotResolution>,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    is360Panorama: Boolean,
    isUploadingOrQuoting: Boolean,
    allowedFormats: List<SnapshotFormat>,
    effectiveFormat: SnapshotFormat,
    savingToDevice: Boolean,
    transparentCutoutActive: Boolean,
    stickerWebpActive: Boolean,
    onSelectResolution: (SnapshotResolution) -> Unit,
    onCustomSnapshotSizeChange: (CustomSnapshotSize) -> Unit,
    onSelectFormat: (SnapshotFormat) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            allowedResolutions.forEach { res ->
                ThemedChip(
                    onClick = {
                        if (effectiveResolution != res) {
                            onSelectResolution(res)
                        }
                    },
                    label = { Text(stringResource(res.labelRes)) },
                    modifier = Modifier.testTag("snapshot_preview_res_${res.name.lowercase()}"),
                    selected = effectiveResolution == res,
                    enabled = !isUploadingOrQuoting && !stickerWebpActive,
                )
            }
        }
        if (effectiveResolution == SnapshotResolution.CUSTOM && !is360Panorama) {
            CustomSnapshotDimensionsRow(
                customSize = effectiveCustomSize,
                deviceTier = deviceTier,
                enabled = !isUploadingOrQuoting && !stickerWebpActive,
                onCustomSizeChange = onCustomSnapshotSizeChange,
                testTagPrefix = "snapshot_preview",
                host = host,
            )
        }
        SnapshotPreviewFormatChips(
            allowedFormats = allowedFormats,
            effectiveFormat = effectiveFormat,
            savingToDevice = savingToDevice,
            transparentCutoutActive = transparentCutoutActive,
            stickerWebpActive = stickerWebpActive,
            onSelectFormat = onSelectFormat,
        )
    }
}

@Composable
private fun SnapshotPreviewMetadataFieldsSection(
    host: ViewerHost,
    snapshotName: String,
    snapshotDescription: String,
    enabled: Boolean,
    onSnapshotNameChange: (String) -> Unit,
    onSnapshotDescriptionChange: (String) -> Unit,
) {
    ThemedTextField(
        value = snapshotName,
        onValueChange = onSnapshotNameChange,
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("snapshot_preview_name"),
        enabled = enabled,
        label = { Text(stringResource(R.string.snapshot_preview_name_label)) },
        supportingText = { Text("${snapshotName.length}/$SNAPSHOT_MAX_NAME_LENGTH") },
        singleLine = true,
    )

    ThemedTextField(
        value = snapshotDescription,
        onValueChange = onSnapshotDescriptionChange,
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("snapshot_preview_description"),
        enabled = enabled,
        label = { Text(stringResource(R.string.snapshot_preview_description_label)) },
        supportingText = { Text("${snapshotDescription.length}/$SNAPSHOT_MAX_DESCRIPTION_LENGTH") },
        singleLine = true,
    )
}

@Composable
private fun SnapshotPreviewFormatChips(
    allowedFormats: List<SnapshotFormat>,
    effectiveFormat: SnapshotFormat,
    savingToDevice: Boolean,
    transparentCutoutActive: Boolean = false,
    stickerWebpActive: Boolean = false,
    onSelectFormat: (SnapshotFormat) -> Unit,
) {
    ThemedFlowActionRow(
        modifier = Modifier.selectableGroup(),
        horizontalSpacing = 6.dp,
    ) {
        allowedFormats.forEach { fmt ->
            val compatibleWithCutout = !transparentCutoutActive || fmt == SnapshotFormat.PNG
            ThemedChip(
                onClick = { onSelectFormat(fmt) },
                label = { Text(stringResource(fmt.labelRes)) },
                modifier = Modifier.testTag("snapshot_preview_fmt_${fmt.name.lowercase()}"),
                selected = !stickerWebpActive && effectiveFormat == fmt,
                enabled = !savingToDevice && compatibleWithCutout && !stickerWebpActive,
            )
        }
    }
}

@Composable
private fun SnapshotPreviewCutoutSection(
    transparentCutoutEnabled: Boolean,
    onTransparentCutoutEnabledChange: (Boolean) -> Unit,
    exportStickerWebp: Boolean,
    onExportStickerWebpChange: (Boolean) -> Unit,
    tolerance: Float,
    onToleranceChange: (Float) -> Unit,
    enabled: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snapshot_preview_cutout_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedSwitchRow(
            title = stringResource(R.string.snapshot_preview_cutout_label),
            checked = transparentCutoutEnabled,
            onCheckedChange = onTransparentCutoutEnabledChange,
            modifier = Modifier.testTag("snapshot_preview_cutout_toggle"),
            summary = stringResource(R.string.snapshot_preview_cutout_summary),
            enabled = enabled,
        )
        if (transparentCutoutEnabled) {
            ThemedSwitchRow(
                title = stringResource(R.string.snapshot_preview_sticker_webp_label),
                checked = exportStickerWebp,
                onCheckedChange = onExportStickerWebpChange,
                modifier = Modifier.testTag("snapshot_preview_sticker_webp_toggle"),
                summary = stringResource(R.string.snapshot_preview_sticker_webp_summary),
                enabled = enabled,
            )
            ThemedLabeledSlider(
                label = stringResource(R.string.snapshot_preview_cutout_tolerance_label),
                value = tolerance,
                onValueChange = onToleranceChange,
                valueRange = SnapshotCapture.MIN_CHROMA_KEY_TOLERANCE..SnapshotCapture.MAX_CHROMA_KEY_TOLERANCE,
                enabled = enabled,
                summary = stringResource(R.string.snapshot_preview_cutout_tolerance_summary),
                defaultValue = SnapshotCapture.DEFAULT_CHROMA_KEY_TOLERANCE,
                sliderModifier = Modifier.testTag("snapshot_preview_cutout_tolerance_slider"),
            )
        }
    }
}

@Composable
private fun SnapshotPreviewFeeAndStatusSection(
    photoAlbumName: String,
    uploadState: SnapshotUploadState,
    hasUploadCap: Boolean,
    isConnected: Boolean,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.snapshot_preview_destination, photoAlbumName),
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val feeText = when (uploadState) {
            is SnapshotUploadState.Quoted -> if (uploadState.quote.uploadPrice > 0) {
                stringResource(R.string.snapshot_preview_fee_quoted, uploadState.quote.uploadPrice)
            } else {
                stringResource(R.string.snapshot_preview_fee_free)
            }

            is SnapshotUploadState.Uploaded -> stringResource(
                R.string.snapshot_preview_fee_paid,
                uploadState.result.uploadPrice,
            )

            else -> stringResource(R.string.snapshot_preview_fee_pending)
        }
        Text(
            text = feeText,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = cs.secondary,
            modifier = Modifier.testTag("snapshot_preview_fee"),
        )
    }

    if (!hasUploadCap) {
        Text(
            text = stringResource(
                if (!isConnected) {
                    R.string.snapshot_preview_unavailable_disconnected
                } else {
                    R.string.snapshot_preview_unavailable_region
                },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = cs.error,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("snapshot_preview_upload_unavailable"),
        )
    }

    when (uploadState) {
        SnapshotUploadState.EncodingAndQuoting -> {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_encoding_quote),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        SnapshotUploadState.Uploading -> {
            LinkpointLoadingState(
                layout = LinkpointLoadingLayout.Inline,
                label = stringResource(R.string.snapshot_preview_uploading),
                modifier = Modifier.testTag("snapshot_preview_loading"),
            )
        }

        else -> Unit
    }

    if (!inlineStatus.isNullOrBlank()) {
        val bannerColors = cs.opaqueContainerColors(
            if (inlineStatusIsError) ContainerTone.ERROR else ContainerTone.PRIMARY,
        )
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            modifier = Modifier
                .fillMaxWidth()
                .linkpointPoliteStatus()
                .testTag("snapshot_preview_status"),
            containerColor = bannerColors.container,
            contentColor = bannerColors.content,
            useDefaultBorder = false,
        ) {
            Text(
                text = inlineStatus,
                style = MaterialTheme.typography.bodySmall,
                color = bannerColors.content,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            )
        }
    }
}

@Composable
private fun SnapshotPreviewImageCard(
    displayBmp: Bitmap?,
    beforeBmp: Bitmap? = null,
    beforeBmpKey: Any? = beforeBmp,
    beforeLabel: String? = null,
    splitCurtainEnabled: Boolean = beforeBmp != null && !beforeBmp.isRecycled,
    onSplitCurtainEnabledChange: (Boolean) -> Unit = {},
    retaking: Boolean,
    framingMode: SnapshotFramingMode,
    isUploadingOrQuoting: Boolean,
    showMotionBadge: Boolean,
    isAnimatedLoop: Boolean,
    showTransparencyCheckerboard: Boolean,
    j2kW: Int,
    j2kH: Int,
    localW: Int,
    localH: Int,
    formatLabel: String,
    onFramingModeChange: (SnapshotFramingMode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val validBeforeBmp = beforeBmp?.takeUnless { it.isRecycled }
    var splitRatio by remember(beforeBmpKey) {
        mutableFloatStateOf(CinematicLook.DEFAULT_SPLIT_WIPE_RATIO)
    }
    val splitCurtainActive =
        !retaking && displayBmp != null && !displayBmp.isRecycled && validBeforeBmp != null && splitCurtainEnabled
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(MaterialTheme.shapes.medium)
                .background(cs.surfaceContainerLowest)
                .themedBorder(color = cs.outlineVariant, shape = MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            if (showTransparencyCheckerboard) {
                val tileLight = cs.surfaceContainerHighest
                val tileDark = cs.surfaceContainerLowest
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("snapshot_preview_checkerboard"),
                ) {
                    val tilePx = 10.dp.toPx().coerceAtLeast(8f)
                    var row = 0
                    var y = 0f
                    while (y < size.height) {
                        var col = 0
                        var x = 0f
                        while (x < size.width) {
                            drawRect(
                                color = if ((row + col) % 2 == 0) tileLight else tileDark,
                                topLeft = Offset(x, y),
                                size = Size(tilePx, tilePx),
                            )
                            x += tilePx
                            col++
                        }
                        y += tilePx
                        row++
                    }
                }
            }
            if (retaking || displayBmp == null || displayBmp.isRecycled) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    label = stringResource(R.string.snapshot_preview_capturing),
                )
            } else {
                SnapshotPreviewBeforeAfterImage(
                    displayBmp = displayBmp,
                    beforeBmp = beforeBmp,
                    beforeLabel = beforeLabel,
                    retaking = retaking,
                    framingMode = framingMode,
                    splitCurtainEnabled = splitCurtainEnabled,
                    splitRatio = splitRatio,
                    onSplitCurtainEnabledChange = onSplitCurtainEnabledChange,
                    onSplitRatioChange = { splitRatio = it },
                )
            }

            if (showMotionBadge) {
                SnapshotPreviewMotionBadge(
                    isAnimatedLoop = isAnimatedLoop,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        // guardrail-allow-literal-padding: split-curtain header bar clearance
                        .padding(
                            start = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            top = if (splitCurtainActive) {
                                40.dp
                            } else {
                                LocalLinkpointDensity.current.menuItemVerticalPadding
                            },
                            end = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                            bottom = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                )
            }

            // Segmented Crop / Fit toggle in bottom-right corner. Hidden while
            // capturing / before a bitmap exists: there is no frame to crop yet,
            // and the toggle overlapped the centered capturing label.
            if (!retaking && displayBmp != null && !displayBmp.isRecycled) {
                val framingOptions = SnapshotFramingMode.entries.map { mode ->
                    ThemedSegmentedOption(
                        value = mode,
                        label = stringResource(mode.labelRes),
                        enabled = !isUploadingOrQuoting,
                        testTag = "snapshot_preview_frame_${mode.name.lowercase()}",
                    )
                }
                ThemedSegmentedSelector(
                    options = framingOptions,
                    selectedValue = framingMode,
                    onSelect = onFramingModeChange,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                    role = Role.RadioButton,
                    fillMaxWidth = false,
                    scrollable = false,
                    compact = true,
                    useHudScrim = true,
                    minTouchTargetHeight = 48.dp,
                )
            }
        }

        Text(
            text = stringResource(
                R.string.snapshot_preview_dimensions_summary,
                j2kW,
                j2kH,
                localW,
                localH,
                formatLabel,
            ),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = cs.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 2.dp)
                .testTag("snapshot_preview_resolution_caption"),
        )
    }
}

@Composable
private fun SnapshotPreviewMotionBadge(
    isAnimatedLoop: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val shape = LocalLinkpointLook.current.segShape
    Box(
        modifier = modifier
            .clip(shape)
            .background(cs.opaqueContainerColors(ContainerTone.PRIMARY).container)
            .themedBorder(color = cs.outlineVariant, shape = shape)
            .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp)
            .testTag("snapshot_preview_motion_badge"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(
                if (isAnimatedLoop) {
                    R.string.snapshot_preview_loop_badge
                } else {
                    R.string.snapshot_preview_motion_badge
                },
            ),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.onPrimaryContainer,
        )
    }
}

@Composable
private fun SnapshotPreviewMotionSection(
    includeMotionPhoto: Boolean,
    onIncludeMotionPhotoChange: (Boolean) -> Unit,
    exportAnimatedWebp: Boolean,
    onExportAnimatedWebpChange: (Boolean) -> Unit,
    effectiveFormat: SnapshotFormat,
    enabled: Boolean,
) {
    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_motion_photo_label),
        checked = includeMotionPhoto && !exportAnimatedWebp && effectiveFormat != SnapshotFormat.PNG,
        onCheckedChange = onIncludeMotionPhotoChange,
        modifier = Modifier.testTag("snapshot_preview_motion_photo_toggle"),
        summary = stringResource(R.string.snapshot_preview_motion_photo_summary),
        enabled = enabled && !exportAnimatedWebp && effectiveFormat != SnapshotFormat.PNG,
    )

    ThemedSwitchRow(
        title = stringResource(R.string.snapshot_preview_animated_webp_label),
        checked = exportAnimatedWebp,
        onCheckedChange = onExportAnimatedWebpChange,
        modifier = Modifier.testTag("snapshot_preview_animated_webp_toggle"),
        summary = stringResource(R.string.snapshot_preview_animated_webp_summary),
        enabled = enabled,
    )
}

internal const val SNAPSHOT_PREVIEW_MAX_LONG_EDGE_CONSTRAINED_PX = 1080

internal fun resolveSnapshotPreviewTargetDimensions(
    srcWidth: Int,
    srcHeight: Int,
    resolution: SnapshotResolution,
    deviceTier: app.linkpoint.core.DeviceTier,
    customSize: CustomSnapshotSize,
): Pair<Int, Int> {
    val (targetW, targetH) = SnapshotCapture.computeTargetDimensions(
        srcWidth = srcWidth,
        srcHeight = srcHeight,
        resolution = resolution,
        deviceTier = deviceTier,
        customSize = customSize,
    )
    if (deviceTier != app.linkpoint.core.DeviceTier.CONSTRAINED) {
        return targetW to targetH
    }
    val longEdge = maxOf(targetW, targetH)
    if (longEdge <= SNAPSHOT_PREVIEW_MAX_LONG_EDGE_CONSTRAINED_PX) {
        return targetW to targetH
    }
    val scale = SNAPSHOT_PREVIEW_MAX_LONG_EDGE_CONSTRAINED_PX.toDouble() / longEdge.toDouble()
    val boundedW = (targetW * scale).roundToInt().coerceAtLeast(1)
    val boundedH = (targetH * scale).roundToInt().coerceAtLeast(1)
    return boundedW to boundedH
}

internal suspend fun buildSnapshotPreviewBitmap(
    src: Bitmap?,
    effectiveResolution: SnapshotResolution,
    effectiveCustomSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    showPostcardBadge: Boolean,
    snapshotMetadata: SnapshotMetadata,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    chromaKeyConfig: ChromaKeyConfig?,
    stickerWebp: Boolean,
    previewRenderObserver: SnapshotPreviewRenderObserver?,
): Bitmap? {
    if (src == null || src.isRecycled) return null
    return withContext(Dispatchers.Default) {
        if (src.isRecycled) return@withContext null
        try {
            val transparent = chromaKeyConfig != null && !is360Panorama
            val framed = when {
                is360Panorama -> src

                stickerWebp -> {
                    previewRenderObserver?.onFrameBitmap()
                    SnapshotCapture.frameBitmapToDimensions(
                        source = src,
                        targetWidth = SnapshotCapture.STICKER_MAX_DIMENSION,
                        targetHeight = SnapshotCapture.STICKER_MAX_DIMENSION,
                        framingMode = framingMode,
                        transparentLetterbox = transparent,
                    )
                }

                else -> {
                    previewRenderObserver?.onFrameBitmap()
                    val (previewW, previewH) = resolveSnapshotPreviewTargetDimensions(
                        srcWidth = src.width,
                        srcHeight = src.height,
                        resolution = effectiveResolution,
                        deviceTier = deviceTier,
                        customSize = effectiveCustomSize,
                    )
                    SnapshotCapture.frameBitmapToDimensions(
                        source = src,
                        targetWidth = previewW,
                        targetHeight = previewH,
                        framingMode = framingMode,
                        transparentLetterbox = transparent,
                    )
                }
            }
            if (src.isRecycled || framed.isRecycled) {
                if (framed !== src && !framed.isRecycled) framed.recycle()
                return@withContext null
            }
            val keyed = if (chromaKeyConfig != null && !is360Panorama) {
                val out = SnapshotCapture.applyChromaKeyCutout(framed, chromaKeyConfig)
                if (out !== framed && framed !== src && !framed.isRecycled) {
                    framed.recycle()
                }
                out
            } else {
                framed
            }
            if (src.isRecycled || keyed.isRecycled) {
                if (keyed !== src && !keyed.isRecycled) keyed.recycle()
                return@withContext null
            }
            if (showPostcardBadge && !is360Panorama && !stickerWebp) {
                previewRenderObserver?.onApplyPostcardBadge(snapshotMetadata)
                val badged = SnapshotCapture.applyPostcardBadge(keyed, snapshotMetadata)
                if (badged !== keyed && keyed !== src && !keyed.isRecycled) {
                    keyed.recycle()
                }
                badged
            } else {
                keyed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            if (src.isRecycled) null else throw e
        }
    }
}

private suspend fun saveSnapshotPreviewToDevice(
    context: android.content.Context,
    bitmap: Bitmap,
    format: SnapshotFormat,
    resolution: SnapshotResolution,
    customSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    fileNamePrefix: String,
    metadata: SnapshotMetadata,
    includePostcardBadge: Boolean,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    batterySaverEnabled: Boolean,
    severeThermalActive: Boolean,
    motionReplayClip: ReplayMicroVideoClip?,
    exportAnimatedWebp: Boolean,
    animatedWebpClip: ReplayMicroVideoClip?,
    animatedWebpExporter: (suspend (ReplayMicroVideoClip, Bitmap?) -> ByteArray?)?,
    chromaKeyConfig: ChromaKeyConfig? = null,
    exportStickerWebp: Boolean = false,
    journalStore: app.linkpoint.viewer.data.SnapshotJournalStore? = null,
    accountScope: String? = null,
    thermalProtectionActive: Boolean = false,
): String? {
    if (exportStickerWebp) {
        return SnapshotCapture.saveStickerWebpToDevice(
            context = context,
            bitmap = bitmap,
            framingMode = framingMode,
            chromaKeyConfig = chromaKeyConfig,
            fileNamePrefix = fileNamePrefix,
        )
    }
    if (exportAnimatedWebp && animatedWebpClip != null) {
        val webpBytes = if (animatedWebpExporter != null) {
            animatedWebpExporter(animatedWebpClip, bitmap)
        } else {
            AnimatedWebpEncoder.exportFromReplayMp4(
                mp4Bytes = animatedWebpClip.mp4Bytes,
                cacheDir = context.cacheDir,
                fallbackBitmap = bitmap,
            )
        } ?: return null
        return SnapshotCapture.saveAnimatedWebpToDevice(
            context = context,
            webpBytes = webpBytes,
            fileNamePrefix = fileNamePrefix,
        )
    }
    return SnapshotCapture.saveBitmapToDevice(
        context = context,
        bitmap = bitmap,
        format = format,
        resolution = resolution,
        framingMode = framingMode,
        fileNamePrefix = fileNamePrefix,
        metadata = metadata,
        includePostcardBadge = includePostcardBadge,
        is360Panorama = is360Panorama,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        motionPhotoClip = motionReplayClip,
        severeThermalActive = severeThermalActive,
        customSize = customSize,
        chromaKeyConfig = chromaKeyConfig,
        journalStore = journalStore,
        accountScope = accountScope,
        thermalProtectionActive = thermalProtectionActive || severeThermalActive,
    )
}

private suspend fun prepareSnapshotPreviewForShare(
    context: android.content.Context,
    bitmap: Bitmap,
    format: SnapshotFormat,
    resolution: SnapshotResolution,
    customSize: CustomSnapshotSize,
    framingMode: SnapshotFramingMode,
    fileNamePrefix: String,
    metadata: SnapshotMetadata,
    includePostcardBadge: Boolean,
    is360Panorama: Boolean,
    deviceTier: app.linkpoint.core.DeviceTier,
    batterySaverEnabled: Boolean,
    severeThermalActive: Boolean,
    motionReplayClip: ReplayMicroVideoClip?,
    exportAnimatedWebp: Boolean,
    animatedWebpClip: ReplayMicroVideoClip?,
    animatedWebpExporter: (suspend (ReplayMicroVideoClip, Bitmap?) -> ByteArray?)?,
    chromaKeyConfig: ChromaKeyConfig? = null,
    exportStickerWebp: Boolean = false,
    thermalProtectionActive: Boolean = false,
): app.linkpoint.viewer.world.PreparedShareSnapshot? {
    if (exportStickerWebp) {
        return SnapshotCapture.prepareShareStickerWebpFile(
            context = context,
            bitmap = bitmap,
            framingMode = framingMode,
            chromaKeyConfig = chromaKeyConfig,
            fileNamePrefix = fileNamePrefix,
            metadata = metadata,
        )
    }
    if (exportAnimatedWebp && animatedWebpClip != null) {
        val webpBytes = if (animatedWebpExporter != null) {
            animatedWebpExporter(animatedWebpClip, bitmap)
        } else {
            AnimatedWebpEncoder.exportFromReplayMp4(
                mp4Bytes = animatedWebpClip.mp4Bytes,
                cacheDir = context.cacheDir,
                fallbackBitmap = bitmap,
            )
        } ?: return null
        return SnapshotCapture.prepareShareAnimatedWebpFile(
            context = context,
            webpBytes = webpBytes,
            fileNamePrefix = fileNamePrefix,
            metadata = metadata,
        )
    }
    return SnapshotCapture.prepareShareSnapshotFile(
        context = context,
        bitmap = bitmap,
        format = format,
        resolution = resolution,
        framingMode = framingMode,
        fileNamePrefix = fileNamePrefix,
        metadata = metadata,
        includePostcardBadge = includePostcardBadge,
        is360Panorama = is360Panorama,
        deviceTier = deviceTier,
        batterySaverEnabled = batterySaverEnabled,
        motionPhotoClip = motionReplayClip,
        severeThermalActive = severeThermalActive,
        customSize = customSize,
        chromaKeyConfig = chromaKeyConfig,
        thermalProtectionActive = thermalProtectionActive || severeThermalActive,
    )
}
