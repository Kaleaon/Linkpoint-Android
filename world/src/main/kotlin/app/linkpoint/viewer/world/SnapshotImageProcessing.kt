package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.image.J2kEncodeOptions
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.viewer.BoundedBitmapDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

internal object SnapshotImageProcessing {

    private const val ASPECT_EPSILON = 1e-3
    private const val CHROMA_KEY_GREEN_GATE_LOW: Float = 0.015f
    private const val CHROMA_KEY_GREEN_GATE_HIGH: Float = 0.065f
    private const val CHROMA_KEY_DESPILL_MARGIN: Float = 0.10f
    private const val CHROMA_KEY_STRIP_ROWS: Int = 64

    private fun createCompatibleBitmap(
        width: Int,
        height: Int,
        source: Bitmap,
    ): Bitmap {
        val cs = source.colorSpace
        return if (cs != null) {
            createBitmap(width, height, Bitmap.Config.ARGB_8888, hasAlpha = true, colorSpace = cs)
        } else {
            createBitmap(width, height)
        }
    }

    /**
     * Composite a subtle postcard attribution footer (region, parcel, SLURL, and optional
     * photographer credit) onto a copy of [source]. Preserves Display P3 [ColorSpace] and, when
     * an Ultra HDR [Gainmap] is attached on API 34+, clamps the postcard footer region to neutral
     * 1.0x SDR luminance so text stays legible without HDR blowout. Never mutates [source];
     * callers must recycle the returned bitmap if `result !== source`.
     */
    fun applyPostcardBadge(
        source: Bitmap,
        metadata: SnapshotMetadata?,
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
        val width = source.width
        val height = source.height
        val out = createCompatibleBitmap(width, height, source)
        val canvas = Canvas(out)
        canvas.drawBitmap(source, 0f, 0f, null)

        val region = metadata?.effectiveRegionName()
        val parcel = metadata?.effectiveParcelName()
        val slurl = metadata?.effectiveSlurl()
        val photographer = metadata?.effectivePhotographerName()

        val primaryText = when {
            parcel != null && region != null && !parcel.equals(region, ignoreCase = true) -> "$parcel · $region"
            region != null -> region
            parcel != null -> parcel
            photographer != null -> photographer
            else -> SnapshotMetadataPackager.EXIF_SOFTWARE_NAME
        }
        val secondaryText = buildString {
            if (slurl != null) {
                append(slurl.removePrefix("https://"))
            }
            if (photographer != null && (region != null || parcel != null)) {
                if (isNotEmpty()) append("  ·  ")
                append(photographer)
            }
        }

        val barHeight = (height * 0.14f).coerceIn(36f, 168f).coerceAtMost(height * 0.35f)
        val barTop = height - barHeight
        val padH = (width * 0.028f).coerceIn(12f, 44f)
        val padBottom = (barHeight * 0.16f).coerceIn(6f, 24f)

        // Smooth translucent dark gradient backdrop for legibility on bright or dark scenes
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                barTop,
                0f,
                height.toFloat(),
                intArrayOf(0x000B1018, 0xB80B1018.toInt(), 0xE60B1018.toInt()),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, barTop, width.toFloat(), height.toFloat(), scrimPaint)

        // Subtle hairline accent at top of footer
        val hairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x33FFFFFF
            strokeWidth = (height / 720f).coerceIn(1f, 2.5f)
        }
        canvas.drawLine(padH, barTop + (barHeight * 0.18f), width - padH, barTop + (barHeight * 0.18f), hairlinePaint)

        val titleSize = (barHeight * 0.29f).coerceIn(11f, 38f)
        val subtitleSize = (barHeight * 0.20f).coerceIn(9f, 24f)
        val brandSize = (barHeight * 0.19f).coerceIn(9f, 22f)

        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB3E2E8F0.toInt()
            textSize = brandSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
            textAlign = Paint.Align.RIGHT
        }
        val brandText = "LINKPOINT"
        val brandWidth = brandPaint.measureText(brandText)
        val maxTextWidth = (width - padH * 2f - brandWidth - padH * 0.75f).coerceAtLeast(width * 0.45f)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFF8FAFC.toInt()
            textSize = titleSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(2f, 0f, 1f, 0x80000000.toInt())
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD9CBD5E1.toInt()
            textSize = subtitleSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            setShadowLayer(2f, 0f, 1f, 0x80000000.toInt())
        }

        val clippedTitle = ellipsizeToWidth(primaryText, titlePaint, maxTextWidth)
        val clippedSubtitle = if (secondaryText.isNotEmpty()) {
            ellipsizeToWidth(secondaryText, subtitlePaint, maxTextWidth)
        } else {
            ""
        }

        if (clippedSubtitle.isNotEmpty()) {
            val subBaseline = height - padBottom
            val titleBaseline = subBaseline - subtitleSize * 1.38f
            canvas.drawText(clippedTitle, padH, titleBaseline, titlePaint)
            canvas.drawText(clippedSubtitle, padH, subBaseline, subtitlePaint)
            canvas.drawText(brandText, width - padH, subBaseline, brandPaint)
        } else {
            val titleBaseline = height - padBottom - (barHeight * 0.10f)
            canvas.drawText(clippedTitle, padH, titleBaseline, titlePaint)
            canvas.drawText(brandText, width - padH, titleBaseline, brandPaint)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            attachPostcardNeutralizedGainmap(source, out, barTop, height)
        }
        return out
    }

    private fun ellipsizeToWidth(text: String, paint: Paint, maxWidth: Float): String {
        if (maxWidth <= 0f || paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + ellipsis) > maxWidth) {
            end--
        }
        return text.substring(0, end).trimEnd() + ellipsis
    }

    /**
     * Pure-Kotlin chroma-key matting and green-spill suppression over unpremultiplied ARGB pixels.
     *
     * Uses BT.601 Cb/Cr chroma distance from the key color (robust against luminance shifts from
     * ACES/Filmic tone mapping or exposure) gated by positive green excess (`g - max(r, b)`) so
     * neutral gray, white, black, and skin tones always retain full opacity (`alpha = 255`) and
     * experience zero color shift under despill.
     */
    fun keyChromaGreenPixels(
        pixels: IntArray,
        config: ChromaKeyConfig = ChromaKeyConfig.DEFAULT,
    ): IntArray {
        val out = pixels.copyOf()
        keyChromaGreenPixelsInPlace(out, out.size, config)
        return out
    }

    internal fun keyChromaGreenPixelsInPlace(
        pixels: IntArray,
        count: Int = pixels.size,
        config: ChromaKeyConfig = ChromaKeyConfig.DEFAULT,
    ) {
        val safeCount = count.coerceIn(0, pixels.size)
        val safe = config.sanitized()
        val keyCb = -0.168736f * safe.keyR - 0.331264f * safe.keyG + 0.500000f * safe.keyB
        val keyCr = 0.500000f * safe.keyR - 0.418688f * safe.keyG - 0.081312f * safe.keyB
        val innerDist = safe.tolerance * 0.48f
        val outerDist = innerDist + safe.softness
        val invSoftRange = 1f / (outerDist - innerDist).coerceAtLeast(1e-4f)
        val invGreenGateRange = 1f / (CHROMA_KEY_GREEN_GATE_HIGH - CHROMA_KEY_GREEN_GATE_LOW)
        val invDespillMargin = 1f / CHROMA_KEY_DESPILL_MARGIN
        val inv255 = 1f / 255f

        for (i in 0 until safeCount) {
            val px = pixels[i]
            val srcA = (px ushr 24) and 0xFF
            if (srcA == 0) {
                pixels[i] = 0
                continue
            }
            val r = ((px ushr 16) and 0xFF) * inv255
            val g = ((px ushr 8) and 0xFF) * inv255
            val b = (px and 0xFF) * inv255

            val rbMax = max(r, b)
            val greenExcess = g - rbMax
            if (greenExcess <= CHROMA_KEY_GREEN_GATE_LOW) {
                continue
            }

            val cb = -0.168736f * r - 0.331264f * g + 0.500000f * b
            val cr = 0.500000f * r - 0.418688f * g - 0.081312f * b
            val dist = hypot(cb - keyCb, cr - keyCr)

            val greenGate = smoothstep01((greenExcess - CHROMA_KEY_GREEN_GATE_LOW) * invGreenGateRange)
            val keyAlpha = if (dist <= innerDist) {
                0f
            } else if (dist >= outerDist) {
                1f
            } else {
                smoothstep01((dist - innerDist) * invSoftRange)
            }
            val combinedAlpha = (1f - greenGate * (1f - keyAlpha)).coerceIn(0f, 1f)
            val outA = ((srcA * combinedAlpha).roundToInt()).coerceIn(0, 255)

            if (outA == 0) {
                pixels[i] = 0
                continue
            }

            // Suppress green spill along anti-aliased silhouette edges and near-key bounce pixels.
            val edgeDespillWeight = if (combinedAlpha < 1f) {
                1f
            } else if (dist < outerDist + CHROMA_KEY_DESPILL_MARGIN) {
                1f - smoothstep01((dist - outerDist) * invDespillMargin)
            } else {
                0f
            }
            val effectiveDespill = (safe.despillStrength * edgeDespillWeight).coerceIn(0f, 1f)
            val despilledG = if (effectiveDespill > 0f && g > rbMax) {
                (g - (g - rbMax) * effectiveDespill).coerceIn(0f, 1f)
            } else {
                g
            }

            val outR = (r * 255f).roundToInt().coerceIn(0, 255)
            val outG = (despilledG * 255f).roundToInt().coerceIn(0, 255)
            val outB = (b * 255f).roundToInt().coerceIn(0, 255)
            pixels[i] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
        }
    }

    private fun smoothstep01(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * Convert an opaque `ARGB_8888` studio capture taken against [StudioBackdropMode.CHROMA_GREEN]
     * into a transparent RGBA [Bitmap] with smooth edge alpha and green-spill suppression.
     * Never mutates [source]; callers must recycle the returned bitmap if `result !== source`.
     */
    fun applyChromaKeyCutout(
        source: Bitmap,
        config: ChromaKeyConfig = ChromaKeyConfig.DEFAULT,
    ): Bitmap {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return source
        val w = source.width
        val h = source.height
        val stripHeight = minOf(h, CHROMA_KEY_STRIP_ROWS)
        val stripBuffer = IntArray(w * stripHeight)
        val out = createCompatibleBitmap(w, h, source)
        out.setHasAlpha(true)
        var y = 0
        while (y < h) {
            val rows = minOf(stripHeight, h - y)
            source.getPixels(stripBuffer, 0, w, 0, y, w, rows)
            keyChromaGreenPixelsInPlace(stripBuffer, w * rows, config)
            out.setPixels(stripBuffer, 0, w, 0, y, w, rows)
            y += rows
        }
        return out
    }

    /**
     * Resolve the Android [Bitmap.CompressFormat] for static transparent WebP sticker encoding:
     * `WEBP_LOSSLESS` on Android 11+ (API 30+) and legacy `WEBP` on Android 10 (API 29).
     */
    fun resolveStaticWebpCompressFormat(
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): Bitmap.CompressFormat = if (sdkInt >= Build.VERSION_CODES.R &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    ) {
        Bitmap.CompressFormat.WEBP_LOSSLESS
    } else {
        legacyWebpCompressFormat()
    }

    @Suppress("DEPRECATION")
    private fun legacyWebpCompressFormat(): Bitmap.CompressFormat = Bitmap.CompressFormat.WEBP

    /** Compress [encodeBitmap] into static transparent WebP bytes using the API-appropriate format. */
    fun compressStaticWebpBitmap(
        encodeBitmap: Bitmap,
        quality: Int = 100,
        sdkInt: Int = Build.VERSION.SDK_INT,
        compressor: (Bitmap, Bitmap.CompressFormat, Int, ByteArrayOutputStream) -> Boolean = { bmp, fmt, q, out ->
            bmp.compress(fmt, q, out)
        },
    ): ByteArray? {
        if (encodeBitmap.isRecycled || encodeBitmap.width <= 0 || encodeBitmap.height <= 0) return null
        val format = resolveStaticWebpCompressFormat(sdkInt)
        val out = ByteArrayOutputStream()
        val ok = compressor(encodeBitmap, format, quality.coerceIn(0, 100), out)
        return if (ok) out.toByteArray().takeIf { it.isNotEmpty() } else null
    }

    /**
     * Render [bitmap] into a static transparent WebP sticker sized to at most [maxDimension] x
     * [maxDimension] pixels (default `512 x 512`), applying [chromaKeyConfig] when non-null.
     * Runs on [Dispatchers.Default] and recycles all intermediate bitmaps deterministically.
     */
    suspend fun renderStickerWebpBytes(
        bitmap: Bitmap,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.FIT,
        chromaKeyConfig: ChromaKeyConfig? = ChromaKeyConfig.DEFAULT,
        maxDimension: Int = SnapshotCapture.STICKER_MAX_DIMENSION,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): ByteArray? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val clampedDim = maxDimension.coerceIn(16, SnapshotCapture.STICKER_MAX_DIMENSION)
        return withContext(Dispatchers.Default) {
            val framed = frameBitmapToDimensions(
                source = bitmap,
                targetWidth = clampedDim,
                targetHeight = clampedDim,
                framingMode = framingMode,
                transparentLetterbox = chromaKeyConfig != null,
            )
            val keyed = if (chromaKeyConfig != null) {
                applyChromaKeyCutout(framed, chromaKeyConfig)
            } else {
                framed
            }
            try {
                compressStaticWebpBitmap(
                    encodeBitmap = keyed,
                    quality = 100,
                    sdkInt = sdkInt,
                )
            } finally {
                if (keyed !== framed && keyed !== bitmap && !keyed.isRecycled) {
                    keyed.recycle()
                }
                if (framed !== bitmap && !framed.isRecycled) {
                    framed.recycle()
                }
            }
        }
    }

    /**
     * Render [bitmap] into encoded JPEG, Ultra HDR JPEG, or PNG bytes with optional aspect-safe
     * framing, chroma-key transparent cutout, postcard attribution footer, and EXIF/XMP SLURL
     * (or 360° GPano) metadata. Does NOT recycle [bitmap].
     */
    suspend fun renderSnapshotBytes(
        bitmap: Bitmap,
        format: SnapshotFormat = SnapshotFormat.JPEG,
        resolution: SnapshotResolution = SnapshotResolution.NATIVE,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        metadata: SnapshotMetadata? = null,
        includePostcardBadge: Boolean = false,
        is360Panorama: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        motionPhotoClip: ReplayMicroVideoClip? = null,
        severeThermalActive: Boolean = false,
        customSize: CustomSnapshotSize? = null,
        chromaKeyConfig: ChromaKeyConfig? = null,
        thermalProtectionActive: Boolean = false,
    ): ByteArray? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val effectiveResolution = clampResolutionForTier(resolution, deviceTier)
        val effectiveThermalProtection = thermalProtectionActive || severeThermalActive
        val useChromaKey = chromaKeyConfig != null && !is360Panorama
        val effectiveFormat = when {
            is360Panorama -> SnapshotFormat.JPEG

            useChromaKey -> SnapshotFormat.PNG

            else -> clampFormatForDevice(
                format = format,
                deviceTier = deviceTier,
                batterySaverEnabled = batterySaverEnabled,
                thermalProtectionActive = effectiveThermalProtection,
            )
        }
        val attachMotionPhoto = !useChromaKey &&
            motionPhotoClip != null &&
            motionPhotoClip.mp4Bytes.isNotEmpty() &&
            (effectiveFormat == SnapshotFormat.JPEG || effectiveFormat == SnapshotFormat.ULTRA_HDR) &&
            isMotionExportSupported(
                is360Panorama = is360Panorama,
                deviceTier = deviceTier,
                batterySaverEnabled = batterySaverEnabled,
                severeThermalActive = severeThermalActive,
            )
        return withContext(Dispatchers.Default) {
            val framed = if (is360Panorama) {
                bitmap
            } else {
                frameBitmap(
                    source = bitmap,
                    resolution = effectiveResolution,
                    framingMode = framingMode,
                    deviceTier = deviceTier,
                    customSize = customSize,
                    transparentLetterbox = useChromaKey,
                )
            }
            val keyed = if (useChromaKey) {
                applyChromaKeyCutout(framed, chromaKeyConfig)
            } else {
                framed
            }
            val rendered = if (includePostcardBadge && !is360Panorama) {
                applyPostcardBadge(keyed, metadata)
            } else {
                keyed
            }
            val encodeBitmap = if (
                effectiveFormat == SnapshotFormat.JPEG &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                hasGainmapCompat(rendered)
            ) {
                copyWithoutGainmap(rendered)
            } else {
                rendered
            }
            try {
                val rawBytes = compressSnapshotBitmap(
                    encodeBitmap = encodeBitmap,
                    effectiveFormat = effectiveFormat,
                    quality = if (is360Panorama) 92 else 95,
                    compressor = snapshotBitmapCompressorOverrideForTesting ?: { bmp, fmt, q, out ->
                        bmp.compress(fmt, q, out)
                    },
                ) ?: return@withContext null
                if (effectiveFormat == SnapshotFormat.JPEG || effectiveFormat == SnapshotFormat.ULTRA_HDR) {
                    if (attachMotionPhoto) {
                        SnapshotMetadataPackager.packageMotionPhotoJpeg(
                            jpegBytes = rawBytes,
                            mp4Bytes = motionPhotoClip.mp4Bytes,
                            presentationTimestampUs = motionPhotoClip.presentationTimestampUs,
                            metadata = metadata,
                        )
                    } else {
                        SnapshotMetadataPackager.injectJpegMetadata(
                            jpegBytes = rawBytes,
                            metadata = metadata,
                            gpanoWidth = if (is360Panorama) encodeBitmap.width else null,
                            gpanoHeight = if (is360Panorama) encodeBitmap.height else null,
                        )
                    }
                } else {
                    rawBytes
                }
            } finally {
                if (encodeBitmap !== rendered && encodeBitmap !== keyed && encodeBitmap !== framed && encodeBitmap !== bitmap && !encodeBitmap.isRecycled) {
                    encodeBitmap.recycle()
                }
                if (rendered !== keyed && rendered !== framed && rendered !== bitmap && !rendered.isRecycled) {
                    rendered.recycle()
                }
                if (keyed !== framed && keyed !== bitmap && !keyed.isRecycled) {
                    keyed.recycle()
                }
                if (framed !== bitmap && !framed.isRecycled) {
                    framed.recycle()
                }
            }
        }
    }

    /** Returns true when Ultra HDR gainmap capture and export are supported for the device tier, OS, and power/thermal state. */
    fun isUltraHdrSupported(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        sdkInt: Int = Build.VERSION.SDK_INT,
        thermalProtectionActive: Boolean = false,
    ): Boolean = sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        deviceTier != DeviceTier.CONSTRAINED &&
        !batterySaverEnabled &&
        !thermalProtectionActive

    /**
     * Returns true when Motion Photo and Animated WebP loop export are allowed.
     * Disabled cleanly on 360-degree equirectangular panoramas, severely constrained memory tiers,
     * Battery Saver, and severe thermal throttling states.
     */
    fun isMotionExportSupported(
        is360Panorama: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        severeThermalActive: Boolean = false,
    ): Boolean = !is360Panorama &&
        deviceTier != DeviceTier.CONSTRAINED &&
        !batterySaverEnabled &&
        !severeThermalActive

    /** Returns the snapshot formats allowed for [deviceTier], [batterySaverEnabled], [sdkInt], and [thermalProtectionActive]. */
    fun allowedFormats(
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        sdkInt: Int = Build.VERSION.SDK_INT,
        thermalProtectionActive: Boolean = false,
    ): List<SnapshotFormat> = if (isUltraHdrSupported(deviceTier, batterySaverEnabled, sdkInt, thermalProtectionActive)) {
        SnapshotFormat.entries
    } else {
        SnapshotFormat.entries.filter { it != SnapshotFormat.ULTRA_HDR }
    }

    /** Defensively clamps [SnapshotFormat.ULTRA_HDR] to [SnapshotFormat.JPEG] when unsupported. */
    fun clampFormatForDevice(
        format: SnapshotFormat,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        sdkInt: Int = Build.VERSION.SDK_INT,
        thermalProtectionActive: Boolean = false,
    ): SnapshotFormat = if (
        format == SnapshotFormat.ULTRA_HDR &&
        !isUltraHdrSupported(deviceTier, batterySaverEnabled, sdkInt, thermalProtectionActive)
    ) {
        SnapshotFormat.JPEG
    } else {
        format
    }

    /**
     * Compute an exact per-pixel log2 luminance [Gainmap] from [hdrFrame] (`RGBA16F` linear) and
     * [sdrBitmap] (tone-mapped Display P3 or sRGB) and attach it to [sdrBitmap] on Android 14+.
     * Returns `true` when a [Gainmap] was attached, or `false` on pre-API 34 or invalid input.
     */
    fun attachUltraHdrGainmap(
        sdrBitmap: Bitmap,
        hdrFrame: HdrLinearFrame,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
        if (sdrBitmap.isRecycled || sdrBitmap.width <= 0 || sdrBitmap.height <= 0) return false
        return attachUltraHdrGainmapApi34(sdrBitmap, hdrFrame)
    }

    fun extractSdrArgbPixelsForGainmap(sdrBitmap: Bitmap): Pair<IntArray, Boolean> {
        val w = sdrBitmap.width
        val h = sdrBitmap.height
        val count = w * h
        val sdrPixels = IntArray(count)
        val isDisplayP3 = sdrBitmap.colorSpace == ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        if (isDisplayP3 && sdrBitmap.config == Bitmap.Config.ARGB_8888) {
            val rawBuffer = ByteBuffer.allocate(count * 4)
            sdrBitmap.copyPixelsToBuffer(rawBuffer)
            val bytes = rawBuffer.array()
            val premultiplied = sdrBitmap.isPremultiplied
            var src = 0
            for (i in 0 until count) {
                var r = bytes[src++].toInt() and 0xFF
                var g = bytes[src++].toInt() and 0xFF
                var b = bytes[src++].toInt() and 0xFF
                val a = bytes[src++].toInt() and 0xFF
                if (premultiplied && a in 1..254) {
                    val halfA = a ushr 1
                    r = ((r * 255 + halfA) / a).coerceIn(0, 255)
                    g = ((g * 255 + halfA) / a).coerceIn(0, 255)
                    b = ((b * 255 + halfA) / a).coerceIn(0, 255)
                } else if (premultiplied && a == 0) {
                    r = 0
                    g = 0
                    b = 0
                }
                sdrPixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
            return sdrPixels to true
        }
        sdrBitmap.getPixels(sdrPixels, 0, w, 0, 0, w, h)
        return sdrPixels to false
    }

    @VisibleForTesting(otherwise = VisibleForTesting.PACKAGE_PRIVATE)
    @Volatile
    var snapshotBitmapCompressorOverrideForTesting: ((Bitmap, Bitmap.CompressFormat, Int, ByteArrayOutputStream) -> Boolean)? = null

    fun compressSnapshotBitmap(
        encodeBitmap: Bitmap,
        effectiveFormat: SnapshotFormat,
        quality: Int,
        compressor: (Bitmap, Bitmap.CompressFormat, Int, ByteArrayOutputStream) -> Boolean = { bmp, fmt, q, out ->
            bmp.compress(fmt, q, out)
        },
    ): ByteArray? {
        val compressFormat = when (effectiveFormat) {
            SnapshotFormat.JPEG, SnapshotFormat.ULTRA_HDR -> Bitmap.CompressFormat.JPEG
            SnapshotFormat.PNG -> Bitmap.CompressFormat.PNG
        }
        val baos = ByteArrayOutputStream()
        val compressed = compressor(encodeBitmap, compressFormat, quality, baos)
        val rawBytes = if (compressed) baos.toByteArray() else ByteArray(0)
        if (rawBytes.isNotEmpty()) return rawBytes

        if (
            effectiveFormat == SnapshotFormat.ULTRA_HDR &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            hasGainmapCompat(encodeBitmap)
        ) {
            val sdrFallback = copyWithoutGainmap(encodeBitmap)
            try {
                val fallbackBaos = ByteArrayOutputStream()
                val fallbackOk = compressor(sdrFallback, Bitmap.CompressFormat.JPEG, quality, fallbackBaos)
                val fallbackBytes = if (fallbackOk) fallbackBaos.toByteArray() else ByteArray(0)
                if (fallbackBytes.isNotEmpty()) return fallbackBytes
            } finally {
                if (!sdrFallback.isRecycled) {
                    sdrFallback.recycle()
                }
            }
        }
        return null
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun attachUltraHdrGainmapApi34(
        sdrBitmap: Bitmap,
        hdrFrame: HdrLinearFrame,
    ): Boolean {
        val w = sdrBitmap.width
        val h = sdrBitmap.height
        val (sdrPixels, sdrIsDisplayP3) = extractSdrArgbPixelsForGainmap(sdrBitmap)
        val computed = UltraHdrGainmapMath.computeLuminanceGainmap(
            sdrArgbPixels = sdrPixels,
            sdrWidth = w,
            sdrHeight = h,
            sdrIsDisplayP3 = sdrIsDisplayP3,
            hdrFrame = hdrFrame,
        )
        if (!computed.hasHdrHeadroom || computed.displayRatioForFullHdr <= computed.minDisplayRatioForHdrTransition) {
            return false
        }
        val gainmapBitmap = createBitmap(computed.width, computed.height, Bitmap.Config.ALPHA_8)
        gainmapBitmap.copyPixelsFromBuffer(ByteBuffer.wrap(computed.alphaBytes))
        val gainmap = Gainmap(gainmapBitmap).apply {
            setRatioMin(computed.ratioMin, computed.ratioMin, computed.ratioMin)
            setRatioMax(computed.ratioMax, computed.ratioMax, computed.ratioMax)
            setGamma(computed.gamma, computed.gamma, computed.gamma)
            setEpsilonSdr(computed.epsilonSdr, computed.epsilonSdr, computed.epsilonSdr)
            setEpsilonHdr(computed.epsilonHdr, computed.epsilonHdr, computed.epsilonHdr)
            minDisplayRatioForHdrTransition = computed.minDisplayRatioForHdrTransition
            displayRatioForFullHdr = computed.displayRatioForFullHdr
        }
        sdrBitmap.gainmap = gainmap
        return true
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun hasGainmapCompat(bitmap: Bitmap): Boolean = !bitmap.isRecycled && bitmap.hasGainmap()

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun cloneGainmapWithContents(srcGainmap: Gainmap, contents: Bitmap): Gainmap = Gainmap(contents).apply {
        val rMin = srcGainmap.ratioMin
        val rMax = srcGainmap.ratioMax
        val g = srcGainmap.gamma
        val eSdr = srcGainmap.epsilonSdr
        val eHdr = srcGainmap.epsilonHdr
        setRatioMin(rMin[0], rMin[1], rMin[2])
        setRatioMax(rMax[0], rMax[1], rMax[2])
        setGamma(g[0], g[1], g[2])
        setEpsilonSdr(eSdr[0], eSdr[1], eSdr[2])
        setEpsilonHdr(eHdr[0], eHdr[1], eHdr[2])
        minDisplayRatioForHdrTransition = srcGainmap.minDisplayRatioForHdrTransition
        displayRatioForFullHdr = srcGainmap.displayRatioForFullHdr
    }

    private fun copyWithoutGainmap(source: Bitmap): Bitmap {
        val out = createCompatibleBitmap(source.width, source.height, source)
        val canvas = Canvas(out)
        canvas.drawBitmap(source, 0f, 0f, null)
        return out
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun attachPostcardNeutralizedGainmap(
        source: Bitmap,
        target: Bitmap,
        barTopPx: Float,
        fullHeightPx: Int,
    ) {
        if (source.isRecycled || target.isRecycled || !source.hasGainmap()) return
        val srcGainmap = source.gainmap ?: return
        val srcGmBmp = srcGainmap.gainmapContents
        if (srcGmBmp.isRecycled || srcGmBmp.width <= 0 || srcGmBmp.height <= 0) return

        val gmConfig = srcGmBmp.config ?: Bitmap.Config.ALPHA_8
        val gmCopy = srcGmBmp.copy(gmConfig, true) ?: return
        val neutralByte = UltraHdrGainmapMath.neutralGainByte(
            ratioMin = srcGainmap.ratioMin[0],
            ratioMax = srcGainmap.ratioMax[0],
            gamma = srcGainmap.gamma[0],
        )
        val gmBarTop = ((barTopPx / fullHeightPx.coerceAtLeast(1)) * gmCopy.height)
            .coerceIn(0f, gmCopy.height.toFloat())
        val canvas = Canvas(gmCopy)
        val neutralColor = if (gmConfig == Bitmap.Config.ALPHA_8) {
            Color.argb(neutralByte, 0, 0, 0)
        } else {
            Color.argb(255, neutralByte, neutralByte, neutralByte)
        }
        val neutralPaint = Paint().apply {
            color = neutralColor
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
        canvas.drawRect(0f, gmBarTop, gmCopy.width.toFloat(), gmCopy.height.toFloat(), neutralPaint)
        target.gainmap = cloneGainmapWithContents(srcGainmap, gmCopy)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun attachCroppedScaledGainmap(
        source: Bitmap,
        target: Bitmap,
        crop: CropRect,
        srcW: Int,
        srcH: Int,
        targetWidth: Int,
        targetHeight: Int,
    ) {
        if (source.isRecycled || target.isRecycled || !source.hasGainmap()) return
        val srcGainmap = source.gainmap ?: return
        val srcGmBmp = srcGainmap.gainmapContents
        if (srcGmBmp.isRecycled || srcGmBmp.width <= 0 || srcGmBmp.height <= 0) return

        val gmConfig = srcGmBmp.config ?: Bitmap.Config.ALPHA_8
        val gmSrcW = srcGmBmp.width
        val gmSrcH = srcGmBmp.height
        val gmLeft = ((crop.left.toLong() * gmSrcW) / srcW).toInt().coerceIn(0, gmSrcW - 1)
        val gmTop = ((crop.top.toLong() * gmSrcH) / srcH).toInt().coerceIn(0, gmSrcH - 1)
        val gmCropW = ((crop.width.toLong() * gmSrcW) / srcW).toInt().coerceIn(1, gmSrcW - gmLeft)
        val gmCropH = ((crop.height.toLong() * gmSrcH) / srcH).toInt().coerceIn(1, gmSrcH - gmTop)
        val gmTargetW = ((targetWidth.toLong() * gmSrcW) / srcW).toInt().coerceAtLeast(1)
            .coerceAtMost(targetWidth)
        val gmTargetH = ((targetHeight.toLong() * gmSrcH) / srcH).toInt().coerceAtLeast(1)
            .coerceAtMost(targetHeight)

        val finalGm = createBitmap(gmTargetW, gmTargetH, gmConfig)
        val canvas = Canvas(finalGm)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
        canvas.drawBitmap(
            srcGmBmp,
            Rect(gmLeft, gmTop, gmLeft + gmCropW, gmTop + gmCropH),
            Rect(0, 0, gmTargetW, gmTargetH),
            paint,
        )
        target.gainmap = cloneGainmapWithContents(srcGainmap, finalGm)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun attachFittedGainmap(
        source: Bitmap,
        target: Bitmap,
        fit: FitPlacement,
        srcW: Int,
        srcH: Int,
        targetWidth: Int,
        targetHeight: Int,
    ) {
        if (source.isRecycled || target.isRecycled || !source.hasGainmap()) return
        val srcGainmap = source.gainmap ?: return
        val srcGmBmp = srcGainmap.gainmapContents
        if (srcGmBmp.isRecycled || srcGmBmp.width <= 0 || srcGmBmp.height <= 0) return

        val gmConfig = srcGmBmp.config ?: Bitmap.Config.ALPHA_8
        val gmTargetW = ((targetWidth.toLong() * srcGmBmp.width) / srcW).toInt().coerceAtLeast(1)
            .coerceAtMost(targetWidth)
        val gmTargetH = ((targetHeight.toLong() * srcGmBmp.height) / srcH).toInt().coerceAtLeast(1)
            .coerceAtMost(targetHeight)
        val gmFitW = ((fit.width.toLong() * gmTargetW) / targetWidth).toInt().coerceIn(1, gmTargetW)
        val gmFitH = ((fit.height.toLong() * gmTargetH) / targetHeight).toInt().coerceIn(1, gmTargetH)
        val gmFitLeft = ((fit.left.toLong() * gmTargetW) / targetWidth).toInt().coerceIn(0, gmTargetW - gmFitW)
        val gmFitTop = ((fit.top.toLong() * gmTargetH) / targetHeight).toInt().coerceIn(0, gmTargetH - gmFitH)

        val outGm = createBitmap(gmTargetW, gmTargetH, gmConfig)
        val neutralByte = UltraHdrGainmapMath.neutralGainByte(
            ratioMin = srcGainmap.ratioMin[0],
            ratioMax = srcGainmap.ratioMax[0],
            gamma = srcGainmap.gamma[0],
        )
        val neutralColor = if (gmConfig == Bitmap.Config.ALPHA_8) {
            Color.argb(neutralByte, 0, 0, 0)
        } else {
            Color.argb(255, neutralByte, neutralByte, neutralByte)
        }
        outGm.eraseColor(neutralColor)
        val canvas = Canvas(outGm)
        val srcPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
        canvas.drawBitmap(
            srcGmBmp,
            Rect(0, 0, srcGmBmp.width, srcGmBmp.height),
            Rect(gmFitLeft, gmFitTop, gmFitLeft + gmFitW, gmFitTop + gmFitH),
            srcPaint,
        )
        target.gainmap = cloneGainmapWithContents(srcGainmap, outGm)
    }

    /** Returns the snapshot resolution presets allowed for [deviceTier]. */
    fun allowedResolutions(deviceTier: DeviceTier): List<SnapshotResolution> = if (DeviceTierDefaults.forTier(deviceTier).allowHiRes2kSnapshot) {
        SnapshotResolution.entries
    } else {
        SnapshotResolution.entries.filter { it != SnapshotResolution.HI_RES_2K }
    }

    /** Defensively clamps [SnapshotResolution.HI_RES_2K] to [SnapshotResolution.HD_1080P] on constrained devices. */
    fun clampResolutionForTier(
        resolution: SnapshotResolution,
        deviceTier: DeviceTier,
    ): SnapshotResolution = if (!DeviceTierDefaults.forTier(deviceTier).allowHiRes2kSnapshot && resolution == SnapshotResolution.HI_RES_2K) {
        SnapshotResolution.HD_1080P
    } else {
        resolution
    }

    /** Maximum allowed custom snapshot edge (in pixels) for [deviceTier]. */
    fun maxCustomDimensionForTier(deviceTier: DeviceTier): Int = if (DeviceTierDefaults.forTier(deviceTier).allowHiRes2kSnapshot) {
        SnapshotCapture.MAX_CUSTOM_DIMENSION_STANDARD_PX
    } else {
        SnapshotCapture.MAX_CUSTOM_DIMENSION_CONSTRAINED_PX
    }

    /** Clamp both axes of [customSize] to the safe bounds for [deviceTier]. */
    fun clampCustomSizeForTier(
        customSize: CustomSnapshotSize,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): CustomSnapshotSize {
        val maxDim = maxCustomDimensionForTier(deviceTier)
        return customSize.copy(
            width = customSize.width.coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim),
            height = customSize.height.coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim),
        )
    }

    /**
     * Apply a user edit to [editedWidth] or [editedHeight] on [current], preserving aspect ratio
     * when [CustomSnapshotSize.lockAspectRatio] is true and clamping both axes to `[64, 4096]` on
     * standard/high-end devices or `[64, 1920]` on constrained tiers.
     */
    fun constrainCustomDimension(
        current: CustomSnapshotSize,
        editedWidth: Int? = null,
        editedHeight: Int? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): CustomSnapshotSize {
        val maxDim = maxCustomDimensionForTier(deviceTier)
        val baseW = current.width.coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim)
        val baseH = current.height.coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim)
        val aspectRatio = baseW.toDouble() / baseH.toDouble()
        return when {
            editedWidth != null -> {
                val newW = editedWidth.coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim)
                val newH = if (current.lockAspectRatio) {
                    (newW / aspectRatio).roundToInt().coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim)
                } else {
                    baseH
                }
                current.copy(width = newW, height = newH)
            }

            editedHeight != null -> {
                val newH = editedHeight.coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim)
                val newW = if (current.lockAspectRatio) {
                    (newH * aspectRatio).roundToInt().coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim)
                } else {
                    baseW
                }
                current.copy(width = newW, height = newH)
            }

            else -> current.copy(width = baseW, height = baseH)
        }
    }

    /** Swap width and height on [current] and clamp both axes to [deviceTier] bounds. */
    fun swapCustomOrientation(
        current: CustomSnapshotSize,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): CustomSnapshotSize {
        val maxDim = maxCustomDimensionForTier(deviceTier)
        return current.copy(
            width = current.height.coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim),
            height = current.width.coerceIn(SnapshotCapture.MIN_CUSTOM_DIMENSION_PX, maxDim),
        )
    }

    /** Resolve the pixel dimensions for [resolution] given a source viewport size. */
    fun computeTargetDimensions(
        srcWidth: Int,
        srcHeight: Int,
        resolution: SnapshotResolution,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
    ): Pair<Int, Int> {
        val safeW = srcWidth.coerceAtLeast(1)
        val safeH = srcHeight.coerceAtLeast(1)
        val effectiveResolution = clampResolutionForTier(resolution, deviceTier)
        return when {
            effectiveResolution == SnapshotResolution.CUSTOM -> {
                if (customSize != null) {
                    val clamped = clampCustomSizeForTier(customSize, deviceTier)
                    clamped.width to clamped.height
                } else {
                    safeW to safeH
                }
            }

            effectiveResolution == SnapshotResolution.NATIVE ||
                effectiveResolution.width <= 0 ||
                effectiveResolution.height <= 0 -> safeW to safeH

            else -> effectiveResolution.width to effectiveResolution.height
        }
    }

    /**
     * Compute the power-of-two `.j2c` dimensions that Second Life will receive for a snapshot at
     * [resolution], clamping proportionally to [maxDimension] before snapping to power-of-two so
     * wide or tall presets retain their aspect ratio.
     */
    fun computeJ2kUploadDimensions(
        srcWidth: Int,
        srcHeight: Int,
        resolution: SnapshotResolution,
        maxDimension: Int = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
    ): Pair<Int, Int> {
        val (targetW, targetH) = computeTargetDimensions(srcWidth, srcHeight, resolution, deviceTier, customSize)
        val clampedMax = maxDimension.coerceIn(4, J2kEncoder.SL_MAX_TEXTURE_DIMENSION)
        val longest = max(targetW, targetH)
        val (scaledW, scaledH) = if (longest > clampedMax) {
            val scale = clampedMax.toDouble() / longest.toDouble()
            (targetW * scale).roundToInt().coerceIn(1, clampedMax) to
                (targetH * scale).roundToInt().coerceIn(1, clampedMax)
        } else {
            targetW to targetH
        }
        return J2kEncoder.computeTargetDimensions(
            width = scaledW,
            height = scaledH,
            maxDimension = clampedMax,
            resizeToPowerOfTwo = true,
        )
    }

    /**
     * Compute the largest centered crop rectangle inside `[srcWidth] x [srcHeight]` whose aspect
     * ratio matches `[targetWidth] x [targetHeight]` without stretching.
     */
    fun computeCenterCropRect(
        srcWidth: Int,
        srcHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): CropRect {
        require(srcWidth > 0 && srcHeight > 0) { "Source dimensions must be positive (${srcWidth}x$srcHeight)" }
        require(targetWidth > 0 && targetHeight > 0) { "Target dimensions must be positive (${targetWidth}x$targetHeight)" }
        val srcRatio = srcWidth.toDouble() / srcHeight.toDouble()
        val targetRatio = targetWidth.toDouble() / targetHeight.toDouble()
        if (abs(srcRatio - targetRatio) <= ASPECT_EPSILON) {
            return CropRect(left = 0, top = 0, width = srcWidth, height = srcHeight)
        }
        return if (srcRatio > targetRatio) {
            val cropW = (srcHeight * targetRatio).roundToInt().coerceIn(1, srcWidth)
            val left = ((srcWidth - cropW) / 2).coerceAtLeast(0)
            CropRect(left = left, top = 0, width = cropW, height = srcHeight)
        } else {
            val cropH = (srcWidth / targetRatio).roundToInt().coerceIn(1, srcHeight)
            val top = ((srcHeight - cropH) / 2).coerceAtLeast(0)
            CropRect(left = 0, top = top, width = srcWidth, height = cropH)
        }
    }

    /**
     * Compute the centered aspect-preserving placement for fitting `[srcWidth] x [srcHeight]`
     * inside `[targetWidth] x [targetHeight]` with letterboxing/pillarboxing.
     */
    fun computeFitPlacement(
        srcWidth: Int,
        srcHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): FitPlacement {
        require(srcWidth > 0 && srcHeight > 0) { "Source dimensions must be positive (${srcWidth}x$srcHeight)" }
        require(targetWidth > 0 && targetHeight > 0) { "Target dimensions must be positive (${targetWidth}x$targetHeight)" }
        val srcRatio = srcWidth.toDouble() / srcHeight.toDouble()
        val targetRatio = targetWidth.toDouble() / targetHeight.toDouble()
        val (fitW, fitH) = if (srcRatio > targetRatio) {
            targetWidth to (targetWidth / srcRatio).roundToInt().coerceIn(1, targetHeight)
        } else {
            (targetHeight * srcRatio).roundToInt().coerceIn(1, targetWidth) to targetHeight
        }
        val left = ((targetWidth - fitW) / 2).coerceAtLeast(0)
        val top = ((targetHeight - fitH) / 2).coerceAtLeast(0)
        return FitPlacement(left = left, top = top, width = fitW, height = fitH)
    }

    /**
     * Frame [source] into [resolution] using aspect-preserving [framingMode] (`Crop` or `Fit`).
     * Returns [source] directly when dimensions already match; callers must only recycle the
     * returned bitmap if `result !== source`.
     */
    fun frameBitmap(
        source: Bitmap,
        resolution: SnapshotResolution,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
        transparentLetterbox: Boolean = false,
    ): Bitmap {
        val (targetW, targetH) = computeTargetDimensions(source.width, source.height, resolution, deviceTier, customSize)
        return frameBitmapToDimensions(source, targetW, targetH, framingMode, transparentLetterbox)
    }

    /**
     * Frame [source] to `[targetWidth] x [targetHeight]` using aspect-preserving [framingMode].
     * Recycles any intermediate cropped/scaled bitmap it allocates.
     */
    fun frameBitmapToDimensions(
        source: Bitmap,
        targetWidth: Int,
        targetHeight: Int,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        transparentLetterbox: Boolean = false,
    ): Bitmap {
        val srcW = source.width
        val srcH = source.height
        if (targetWidth <= 0 || targetHeight <= 0 || (targetWidth == srcW && targetHeight == srcH)) {
            return source
        }
        return when (framingMode) {
            SnapshotFramingMode.CROP -> {
                val crop = computeCenterCropRect(srcW, srcH, targetWidth, targetHeight)
                val out = createCompatibleBitmap(targetWidth, targetHeight, source)
                val canvas = Canvas(out)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(
                    source,
                    Rect(crop.left, crop.top, crop.left + crop.width, crop.top + crop.height),
                    Rect(0, 0, targetWidth, targetHeight),
                    paint,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    attachCroppedScaledGainmap(source, out, crop, srcW, srcH, targetWidth, targetHeight)
                }
                out
            }

            SnapshotFramingMode.FIT -> {
                val fit = computeFitPlacement(srcW, srcH, targetWidth, targetHeight)
                val out = createCompatibleBitmap(targetWidth, targetHeight, source)
                val canvas = Canvas(out)
                if (transparentLetterbox) {
                    out.setHasAlpha(true)
                    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                } else {
                    canvas.drawColor(Color.BLACK)
                }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(
                    source,
                    Rect(0, 0, srcW, srcH),
                    Rect(fit.left, fit.top, fit.left + fit.width, fit.top + fit.height),
                    paint,
                )
                if (!transparentLetterbox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    attachFittedGainmap(source, out, fit, srcW, srcH, targetWidth, targetHeight)
                }
                out
            }
        }
    }

    /**
     * Pure-JVM helper that encodes ARGB [pixels] into a power-of-two ISO 15444-1 JPEG2000 (`.j2c`)
     * codestream via [J2kEncoder.encode].
     */
    fun encodeArgbPixelsToJ2c(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxDimension: Int = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
    ): SnapshotJ2kPayload {
        require(width > 0 && height > 0) { "Dimensions must be positive (${width}x$height)" }
        require(pixels.size >= width * height) { "Pixel array too small: ${pixels.size} < ${width * height}" }
        val rgb = ByteArray(width * height * 3)
        var dst = 0
        val count = width * height
        for (i in 0 until count) {
            val px = pixels[i]
            rgb[dst++] = ((px ushr 16) and 0xFF).toByte()
            rgb[dst++] = ((px ushr 8) and 0xFF).toByte()
            rgb[dst++] = (px and 0xFF).toByte()
        }
        val encoded = J2kEncoder.encode(
            width = width,
            height = height,
            components = 3,
            pixels = rgb,
            options = J2kEncodeOptions(
                maxDimension = maxDimension.coerceIn(4, J2kEncoder.SL_MAX_TEXTURE_DIMENSION),
                resizeToPowerOfTwo = true,
            ),
        )
        return SnapshotJ2kPayload(
            bytes = encoded.bytes,
            width = encoded.width,
            height = encoded.height,
            wasResizedForPot = encoded.resized || encoded.width != width || encoded.height != height,
        )
    }

    /**
     * Frame [bitmap] with [resolution] and [framingMode], clamp proportionally within
     * [maxDimension], and encode into a power-of-two `.j2c` codestream on [Dispatchers.Default].
     */
    suspend fun encodeBitmapToJ2c(
        bitmap: Bitmap,
        resolution: SnapshotResolution,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        maxDimension: Int = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
    ): SnapshotJ2kPayload = withContext(Dispatchers.Default) {
        require(!bitmap.isRecycled) { "Snapshot bitmap has already been recycled" }
        val (targetW, targetH) = computeTargetDimensions(bitmap.width, bitmap.height, resolution, deviceTier, customSize)
        val clampedMax = maxDimension.coerceIn(4, J2kEncoder.SL_MAX_TEXTURE_DIMENSION)
        val longest = max(targetW, targetH)
        val (uploadFrameW, uploadFrameH) = if (longest > clampedMax) {
            val scale = clampedMax.toDouble() / longest.toDouble()
            (targetW * scale).roundToInt().coerceIn(1, clampedMax) to
                (targetH * scale).roundToInt().coerceIn(1, clampedMax)
        } else {
            targetW to targetH
        }
        val framed = frameBitmapToDimensions(bitmap, uploadFrameW, uploadFrameH, framingMode)
        try {
            val w = framed.width
            val h = framed.height
            val pixels = IntArray(w * h)
            framed.getPixels(pixels, 0, w, 0, 0, w, h)
            encodeArgbPixelsToJ2c(pixels = pixels, width = w, height = h, maxDimension = clampedMax)
        } finally {
            if (framed !== bitmap && !framed.isRecycled) {
                framed.recycle()
            }
        }
    }

    /**
     * Frame [bitmap] with [resolution] and [framingMode], optionally apply the visual location
     * overlay badge, clamp to [maxDimension], and compress to PNG (Profile Feed) or JPEG (Postcard)
     * off the main thread on [Dispatchers.Default].
     */
    suspend fun encodeBitmapForSocialUpload(
        bitmap: Bitmap,
        resolution: SnapshotResolution,
        framingMode: SnapshotFramingMode = SnapshotFramingMode.CROP,
        compressFormat: Bitmap.CompressFormat,
        quality: Int = 90,
        includePostcardBadge: Boolean = false,
        metadata: SnapshotMetadata? = null,
        is360Panorama: Boolean = false,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        customSize: CustomSnapshotSize? = null,
        maxDimension: Int = 1920,
    ): ByteArray = withContext(Dispatchers.Default) {
        require(!bitmap.isRecycled) { "Snapshot bitmap has already been recycled" }
        val (targetW, targetH) = computeTargetDimensions(
            bitmap.width,
            bitmap.height,
            if (is360Panorama) SnapshotResolution.NATIVE else resolution,
            deviceTier,
            customSize,
        )
        val clampedMax = maxDimension.coerceAtLeast(64)
        val longest = max(targetW, targetH)
        val (outW, outH) = if (longest > clampedMax) {
            val scale = clampedMax.toDouble() / longest.toDouble()
            (targetW * scale).roundToInt().coerceIn(1, clampedMax) to
                (targetH * scale).roundToInt().coerceIn(1, clampedMax)
        } else {
            targetW to targetH
        }
        val framed = frameBitmapToDimensions(bitmap, outW, outH, framingMode)
        val badged = if (includePostcardBadge && !is360Panorama && metadata != null) {
            applyPostcardBadge(framed, metadata)
        } else {
            framed
        }
        try {
            val out = ByteArrayOutputStream()
            val ok = badged.compress(compressFormat, quality.coerceIn(1, 100), out)
            if (!ok || out.size() == 0) {
                throw IOException("Failed to encode snapshot image")
            }
            out.toByteArray()
        } finally {
            if (badged !== framed && badged !== bitmap && !badged.isRecycled) {
                badged.recycle()
            }
            if (framed !== bitmap && !framed.isRecycled) {
                framed.recycle()
            }
        }
    }

    /**
     * Decode an existing [CapturedSnapshot.jpegBytes] buffer and encode it into a power-of-two
     * `.j2c` codestream via [encodeBitmapToJ2c] and [J2kEncoder], reusing the canonical snapshot
     * encoding pipeline without introducing a duplicate capture path.
     */
    suspend fun encodeJpegBytesToJ2c(
        jpegBytes: ByteArray,
        maxDimension: Int = 512,
    ): SnapshotJ2kPayload? = withContext(Dispatchers.Default) {
        if (jpegBytes.isEmpty()) return@withContext null
        val bmp = BoundedBitmapDecoder.decodeByteArray(
            bytes = jpegBytes,
            maxEdgePx = maxDimension.coerceAtLeast(1),
            preferredConfig = Bitmap.Config.ARGB_8888,
            preserveMinimumResolution = true,
        ) ?: return@withContext null
        try {
            encodeBitmapToJ2c(
                bitmap = bmp,
                resolution = SnapshotResolution.NATIVE,
                framingMode = SnapshotFramingMode.FIT,
                maxDimension = maxDimension,
            )
        } finally {
            if (!bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }
}
