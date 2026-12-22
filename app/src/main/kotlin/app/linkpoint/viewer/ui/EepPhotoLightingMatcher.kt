package app.linkpoint.viewer.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import app.linkpoint.viewer.BoundedBitmapDecoder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * On-device deterministic lighting extractor that converts a subsampled photo or still camera
 * frame into all 17 EEP [EepDraftState] Sky parameters without third-party ML models or network
 * calls. Water and Day Cycle fields from the caller's base draft are preserved verbatim.
 */
internal object EepPhotoLightingMatcher {

    /** Maximum image edge decoded for lighting analysis to keep memory and latency minimal. */
    const val MAX_ANALYSIS_EDGE_PX: Int = 256

    /**
     * Decodes [uri] via [BoundedBitmapDecoder.decodeUri] at [MAX_ANALYSIS_EDGE_PX], reads EXIF
     * orientation if available, extracts all 17 Sky parameters, and immediately recycles the
     * temporary bitmap. Must be called off the main thread.
     */
    fun matchFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        baseDraft: EepDraftState,
    ): EepDraftState? {
        val rotationDegrees = readExifRotationDegrees(contentResolver, uri)
        val bitmap = BoundedBitmapDecoder.decodeUri(
            contentResolver = contentResolver,
            uri = uri,
            maxEdgePx = MAX_ANALYSIS_EDGE_PX,
        ) ?: return null
        return try {
            extractSkyFromBitmap(
                bitmap = bitmap,
                baseDraft = baseDraft,
                rotationDegrees = rotationDegrees,
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    /**
     * Decodes JPEG [bytes] via [BoundedBitmapDecoder.decodeByteArray] at [MAX_ANALYSIS_EDGE_PX],
     * extracts all 17 Sky parameters accounting for [rotationDegrees], and immediately recycles the
     * temporary bitmap. Must be called off the main thread.
     */
    fun matchFromJpegBytes(
        bytes: ByteArray,
        rotationDegrees: Int,
        baseDraft: EepDraftState,
    ): EepDraftState? {
        val bitmap = BoundedBitmapDecoder.decodeByteArray(
            bytes = bytes,
            maxEdgePx = MAX_ANALYSIS_EDGE_PX,
        ) ?: return null
        return try {
            extractSkyFromBitmap(
                bitmap = bitmap,
                baseDraft = baseDraft,
                rotationDegrees = rotationDegrees,
            )
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    /**
     * Extracts all 17 Sky parameters from [bitmap] into a copy of [baseDraft], leaving Water and
     * Day Cycle parameters unchanged. Caller remains responsible for recycling [bitmap] if needed.
     */
    fun extractSkyFromBitmap(
        bitmap: Bitmap,
        baseDraft: EepDraftState,
        rotationDegrees: Int = 0,
    ): EepDraftState {
        if (bitmap.isRecycled) return baseDraft
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return baseDraft
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return extractSkyFromPixels(
            pixels = pixels,
            width = width,
            height = height,
            baseDraft = baseDraft,
            rotationDegrees = rotationDegrees,
        )
    }

    /**
     * Pure deterministic pixel-buffer extractor analyzing upper-sky (`y < 0.35`), horizon-band
     * (`0.35 <= y < 0.65`), and lower-ambient (`y >= 0.65`) regions to estimate all 17 EEP Sky
     * parameters clamped to [EepDraftState.fromEnvironment] bounds.
     */
    fun extractSkyFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        baseDraft: EepDraftState,
        rotationDegrees: Int = 0,
    ): EepDraftState {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return baseDraft
        }

        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        val effW = if (normalizedRot == 90 || normalizedRot == 270) height else width
        val effH = if (normalizedRot == 90 || normalizedRot == 270) width else height
        val invEffW = 1f / effW.toFloat()
        val invEffH = 1f / effH.toFloat()

        var upR = 0.0
        var upG = 0.0
        var upB = 0.0
        var upLumaSum = 0.0
        var upLumaSqSum = 0.0
        var upSatSum = 0.0
        var upCloudCount = 0
        var upCount = 0

        var horR = 0.0
        var horG = 0.0
        var horB = 0.0
        var horLumaSum = 0.0
        var horSatSum = 0.0
        var horCount = 0

        var lowR = 0.0
        var lowG = 0.0
        var lowB = 0.0
        var lowLumaSum = 0.0
        var lowCount = 0

        var maxSkyLuma = 0f
        var minLuma = 1f
        var maxLuma = 0f

        // Pass 1: regional band statistics and global dynamic range.
        for (sy in 0 until height) {
            val rowOffset = sy * width
            for (sx in 0 until width) {
                val argb = pixels[rowOffset + sx]
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val sat = if (maxC > 1e-4f) (maxC - minC) / maxC else 0f

                if (luma < minLuma) minLuma = luma
                if (luma > maxLuma) maxLuma = luma

                val ry = when (normalizedRot) {
                    90 -> sx
                    180 -> height - 1 - sy
                    270 -> width - 1 - sx
                    else -> sy
                }
                val ny = (ry + 0.5f) * invEffH

                if (ny < 0.75f && luma > maxSkyLuma) {
                    maxSkyLuma = luma
                }

                when {
                    ny < 0.35f -> {
                        upR += r
                        upG += g
                        upB += b
                        upLumaSum += luma
                        upLumaSqSum += luma * luma
                        upSatSum += sat
                        if (luma > 0.50f && sat < 0.24f) {
                            upCloudCount++
                        }
                        upCount++
                    }

                    ny < 0.65f -> {
                        horR += r
                        horG += g
                        horB += b
                        horLumaSum += luma
                        horSatSum += sat
                        horCount++
                    }

                    else -> {
                        lowR += r
                        lowG += g
                        lowB += b
                        lowLumaSum += luma
                        lowCount++
                    }
                }
            }
        }

        // Fall back to whole-frame stats if a degenerate 1px image leaves any band empty.
        val totalCount = width * height
        val fallbackR = ((upR + horR + lowR) / totalCount).toFloat()
        val fallbackG = ((upG + horG + lowG) / totalCount).toFloat()
        val fallbackB = ((upB + horB + lowB) / totalCount).toFloat()
        val fallbackLuma = ((upLumaSum + horLumaSum + lowLumaSum) / totalCount).toFloat()

        val meanUpR = if (upCount > 0) (upR / upCount).toFloat() else fallbackR
        val meanUpG = if (upCount > 0) (upG / upCount).toFloat() else fallbackG
        val meanUpB = if (upCount > 0) (upB / upCount).toFloat() else fallbackB
        val meanUpLuma = if (upCount > 0) (upLumaSum / upCount).toFloat() else fallbackLuma
        val upLumaVar = if (upCount > 0) {
            ((upLumaSqSum / upCount) - meanUpLuma.toDouble() * meanUpLuma.toDouble()).toFloat().coerceAtLeast(0f)
        } else {
            0f
        }
        val meanUpSat = if (upCount > 0) (upSatSum / upCount).toFloat() else 0f
        val upCloudFrac = if (upCount > 0) upCloudCount.toFloat() / upCount.toFloat() else 0f

        val meanHorR = if (horCount > 0) (horR / horCount).toFloat() else fallbackR
        val meanHorG = if (horCount > 0) (horG / horCount).toFloat() else fallbackG
        val meanHorB = if (horCount > 0) (horB / horCount).toFloat() else fallbackB
        val meanHorLuma = if (horCount > 0) (horLumaSum / horCount).toFloat() else fallbackLuma
        val meanHorSat = if (horCount > 0) (horSatSum / horCount).toFloat() else 0f

        val meanLowLuma = if (lowCount > 0) (lowLumaSum / lowCount).toFloat() else fallbackLuma

        // Pass 2: highlight centroid and peak sunlight tint in the upper 75% of the frame.
        val hiThreshold = max(0.18f, maxSkyLuma * 0.82f)
        var hiWeightSum = 0.0
        var hiXSum = 0.0
        var hiYSum = 0.0
        var hiRSum = 0.0
        var hiGSum = 0.0
        var hiBSum = 0.0

        for (sy in 0 until height) {
            val rowOffset = sy * width
            for (sx in 0 until width) {
                val ry = when (normalizedRot) {
                    90 -> sx
                    180 -> height - 1 - sy
                    270 -> width - 1 - sx
                    else -> sy
                }
                val ny = (ry + 0.5f) * invEffH
                if (ny >= 0.75f) continue

                val argb = pixels[rowOffset + sx]
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                if (luma < hiThreshold) continue

                val rx = when (normalizedRot) {
                    90 -> height - 1 - sy
                    180 -> width - 1 - sx
                    270 -> sy
                    else -> sx
                }
                val nx = (rx + 0.5f) * invEffW
                val delta = (luma - hiThreshold + 0.05f).toDouble()
                val weight = delta * delta
                hiWeightSum += weight
                hiXSum += nx * weight
                hiYSum += ny * weight
                hiRSum += r * weight
                hiGSum += g * weight
                hiBSum += b * weight
            }
        }

        val sunX = if (hiWeightSum > 1e-6) (hiXSum / hiWeightSum).toFloat().coerceIn(0f, 1f) else 0.5f
        val sunY = if (hiWeightSum > 1e-6) (hiYSum / hiWeightSum).toFloat().coerceIn(0f, 0.75f) else 0.35f
        val hiR = if (hiWeightSum > 1e-6) (hiRSum / hiWeightSum).toFloat() else meanHorR
        val hiG = if (hiWeightSum > 1e-6) (hiGSum / hiWeightSum).toFloat() else meanHorG
        val hiB = if (hiWeightSum > 1e-6) (hiBSum / hiWeightSum).toFloat() else meanHorB

        // Map extracted scene features to the 17 EEP Sky parameters.
        val skyLuma = (0.55f * meanUpLuma + 0.45f * meanHorLuma).coerceIn(0f, 1f)
        val nightFactor = ((0.24f - skyLuma) / 0.18f).coerceIn(0f, 1f)
        val twilightFactor = ((0.42f - skyLuma) / 0.32f).coerceIn(0f, 1f)
        val warmth = ((meanHorR - meanHorB) * 0.6f + (hiR - hiB) * 0.4f).coerceIn(-1f, 1f)

        val sunAzimuth = (((180f + (sunX - 0.5f) * 260f) % 360f) + 360f) % 360f
        val verticalElevation = (1f - (sunY / 0.75f).coerceIn(0f, 1f)) * 72f + 6f
        val warmPull = warmth.coerceAtLeast(0f) * 26f
        val dayElevation = (verticalElevation - warmPull + (skyLuma - 0.5f).coerceAtLeast(0f) * 14f).coerceIn(4f, 84f)
        val nightElevation = -34f + (skyLuma / 0.24f).coerceIn(0f, 1f) * 24f
        val sunElevation = lerp(dayElevation, nightElevation, nightFactor)

        val baseSunR = hiR * 0.65f + meanHorR * 0.25f + meanUpR * 0.10f
        val baseSunG = hiG * 0.65f + meanHorG * 0.25f + meanUpG * 0.10f
        val baseSunB = hiB * 0.65f + meanHorB * 0.25f + meanUpB * 0.10f
        val sunGain = lerp(0.55f + skyLuma * 0.85f, 0.28f, nightFactor)

        val sunlightR = (baseSunR * sunGain).finiteCoerceIn(0f, 1.5f, baseDraft.sunlightR)
        val sunlightG = (baseSunG * sunGain).finiteCoerceIn(0f, 1.5f, baseDraft.sunlightG)
        val sunlightB = (baseSunB * sunGain).finiteCoerceIn(0f, 1.5f, baseDraft.sunlightB)

        val ambientLevel = ((0.08f + meanLowLuma * 0.45f + skyLuma * 0.25f) * lerp(1f, 0.45f, nightFactor))
            .finiteCoerceIn(0f, 1f, baseDraft.ambientLevel)

        val horizonGain = lerp(1.05f, 0.75f, nightFactor)
        val blueHorizonR = (meanHorR * horizonGain).finiteCoerceIn(0f, 1.2f, baseDraft.blueHorizonR)
        val blueHorizonG = (meanHorG * horizonGain).finiteCoerceIn(0f, 1.2f, baseDraft.blueHorizonG)
        val blueHorizonB = (meanHorB * horizonGain).finiteCoerceIn(0f, 1.2f, baseDraft.blueHorizonB)

        val desatHorizon = (1f - meanHorSat).coerceIn(0f, 1f)
        val bandContrast = abs(meanHorLuma - meanUpLuma).coerceIn(0f, 1f)
        val mistiness = (desatHorizon * 0.6f + (1f - bandContrast) * 0.4f) * (1f - nightFactor * 0.5f)
        val hazeHorizon = (0.14f + mistiness * 0.75f + warmth.coerceAtLeast(0f) * 0.28f)
            .finiteCoerceIn(0f, 2f, baseDraft.hazeHorizon)
        val hazeDensity = (0.35f + mistiness * 1.45f + upCloudFrac * 0.45f)
            .finiteCoerceIn(0f, 3f, baseDraft.hazeDensity)

        val overcastSignal = ((1f - meanUpSat) * meanUpLuma).coerceIn(0f, 1f)
        val cloudShadow = ((0.12f + upCloudFrac * 0.55f + overcastSignal * 0.30f) * (1f - nightFactor * 0.6f))
            .finiteCoerceIn(0f, 1f, baseDraft.cloudShadow)
        val upStdDev = sqrt(upLumaVar)
        val cloudScale = (0.55f + upStdDev * 3.5f + upCloudFrac * 0.65f)
            .finiteCoerceIn(0.1f, 3f, baseDraft.cloudScale)

        val starBrightness = (twilightFactor * twilightFactor * 500f)
            .finiteCoerceIn(0f, 500f, baseDraft.starBrightness)
        val moonBrightness = (0.15f + nightFactor * 1.25f + twilightFactor * 0.25f)
            .finiteCoerceIn(0f, 2f, baseDraft.moonBrightness)

        val dynamicRange = (maxLuma - minLuma).coerceIn(0f, 1f)
        val gamma = (0.95f + (1f - dynamicRange) * 0.25f + nightFactor * 0.15f)
            .finiteCoerceIn(0.4f, 3f, baseDraft.gamma)

        val probeAmbiance = ((0.45f + meanLowLuma * 0.55f + skyLuma * 0.35f) * lerp(1f, 0.55f, nightFactor))
            .finiteCoerceIn(0f, 2f, baseDraft.probeAmbiance)

        return baseDraft.copy(
            sunAzimuth = sunAzimuth.finiteCoerceIn(0f, 360f, baseDraft.sunAzimuth),
            sunElevation = sunElevation.finiteCoerceIn(-45f, 88f, baseDraft.sunElevation),
            sunlightR = sunlightR,
            sunlightG = sunlightG,
            sunlightB = sunlightB,
            ambientLevel = ambientLevel,
            blueHorizonR = blueHorizonR,
            blueHorizonG = blueHorizonG,
            blueHorizonB = blueHorizonB,
            hazeHorizon = hazeHorizon,
            hazeDensity = hazeDensity,
            cloudShadow = cloudShadow,
            cloudScale = cloudScale,
            starBrightness = starBrightness,
            moonBrightness = moonBrightness,
            gamma = gamma,
            probeAmbiance = probeAmbiance,
        )
    }

    private fun readExifRotationDegrees(
        contentResolver: ContentResolver,
        uri: Uri,
    ): Int = runCatching {
        contentResolver.openInputStream(uri)?.use { stream ->
            when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
    }.getOrDefault(0)

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t.coerceIn(0f, 1f)

    private fun Float.finiteCoerceIn(minVal: Float, maxVal: Float, fallback: Float): Float {
        val safe = if (isFinite()) {
            this
        } else if (fallback.isFinite()) {
            fallback
        } else {
            minVal
        }
        return safe.coerceIn(minVal, maxVal)
    }
}
