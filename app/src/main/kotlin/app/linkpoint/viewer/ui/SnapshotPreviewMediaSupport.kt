package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.AssetUploadResult
import app.linkpoint.viewer.world.AnimatedWebpEncoder
import app.linkpoint.viewer.world.ChromaKeyConfig
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.ReplayMicroVideoClip
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotJ2kPayload
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotOutfitCredit
import app.linkpoint.viewer.world.SnapshotResolution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
    FLICKR,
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

/** Frozen capture-time location, outfit credits, and timestamp anchor captured once per snapshot frame. */
internal data class SnapshotCaptureAnchor(
    val regionName: String?,
    val parcelName: String?,
    val x: Int?,
    val y: Int?,
    val z: Int?,
    val gridX: Int? = null,
    val gridY: Int? = null,
    val capturedAt: Instant,
    val outfitCredits: List<SnapshotOutfitCredit> = emptyList(),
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
        outfitCredits = captureSnapshotOutfitCredits(session),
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

internal suspend fun saveSnapshotPreviewToDevice(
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

internal suspend fun prepareSnapshotPreviewForShare(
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
