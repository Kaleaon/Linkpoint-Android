package app.linkpoint.viewer.world

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundAnglePose
import app.linkpoint.core.scene.TurnaroundPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

/** One captured angle tile in a turnaround contact sheet. */
data class ContactSheetTile(
    val index: Int,
    val label: String,
    val pose: TurnaroundAnglePose,
    val bitmap: Bitmap,
)

/** Composition and styling options for [ContactSheetComposer]. */
data class ContactSheetOptions(
    val preset: TurnaroundPreset = TurnaroundPreset.LOOKBOOK_4,
    val showAngleLabels: Boolean = true,
    val transparentCutout: Boolean = false,
    val includePostcardFooter: Boolean = true,
    val chromaKeyConfig: ChromaKeyConfig = ChromaKeyConfig.DEFAULT,
    val studioBackdrop: StudioBackdropMode = StudioBackdropMode.WORLD,
    val cellSpacingPx: Int = DEFAULT_CELL_SPACING_PX,
) {
    val effectiveChromaKeyConfig: ChromaKeyConfig?
        get() = if (transparentCutout && studioBackdrop == StudioBackdropMode.CHROMA_GREEN) {
            chromaKeyConfig
        } else {
            null
        }

    companion object {
        const val DEFAULT_CELL_SPACING_PX: Int = 2
    }
}

/**
 * Off-thread contact-sheet compositor, tile state helper, and batch exporter for Phototools
 * Turnaround mode.
 *
 * Recycles all intermediate bitmaps immediately after drawing so multi-angle composition remains
 * memory-safe on constrained devices.
 */
object ContactSheetComposer {
    const val DEFAULT_MAX_SHEET_LONG_EDGE_PX: Int = 2048
    const val CONSTRAINED_MAX_SHEET_LONG_EDGE_PX: Int = 1280
    private const val CELL_ASPECT_WIDTH_TO_HEIGHT: Float = 0.8f // 4:5 portrait lookbook cell

    /** Resolve the safe maximum output long edge for a composed contact sheet. */
    fun resolveMaxSheetLongEdgePx(
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean,
        thermalProtectionActive: Boolean,
    ): Int = if (deviceTier == DeviceTier.CONSTRAINED || batterySaverEnabled || thermalProtectionActive) {
        CONSTRAINED_MAX_SHEET_LONG_EDGE_PX
    } else {
        DEFAULT_MAX_SHEET_LONG_EDGE_PX
    }

    /** Swap two tiles' positions in [tiles], returning a new list without mutating bitmaps. */
    fun swapTiles(
        tiles: List<ContactSheetTile>,
        indexA: Int,
        indexB: Int,
    ): List<ContactSheetTile> {
        if (indexA == indexB || indexA !in tiles.indices || indexB !in tiles.indices) {
            return tiles
        }
        val mutable = tiles.toMutableList()
        val a = mutable[indexA]
        val b = mutable[indexB]
        mutable[indexA] = b.copy(index = indexA)
        mutable[indexB] = a.copy(index = indexB)
        return mutable
    }

    /**
     * Replace the bitmap of the tile at [tileIndex] with [newBitmap], keeping all other tiles
     * untouched. Optionally recycles the replaced bitmap when it differs from [newBitmap].
     */
    fun replaceTileBitmap(
        tiles: List<ContactSheetTile>,
        tileIndex: Int,
        newBitmap: Bitmap,
        recycleOld: Boolean = true,
    ): List<ContactSheetTile> {
        if (tileIndex !in tiles.indices) return tiles
        val oldTile = tiles[tileIndex]
        val updated = tiles.toMutableList()
        updated[tileIndex] = oldTile.copy(bitmap = newBitmap)
        if (recycleOld && oldTile.bitmap !== newBitmap && !oldTile.bitmap.isRecycled) {
            oldTile.bitmap.recycle()
        }
        return updated
    }

    /** Safely recycle all non-recycled tile bitmaps. */
    fun recycleTiles(tiles: List<ContactSheetTile>) {
        for (tile in tiles) {
            if (!tile.bitmap.isRecycled) {
                tile.bitmap.recycle()
            }
        }
    }

    /**
     * Compose [tiles] into a single grid contact-sheet [Bitmap] matching [options].
     *
     * Never mutates or recycles caller-owned tile bitmaps; recycles all intermediate bitmaps
     * (chroma-key cutouts and pre-postcard-badge canvas) immediately before returning.
     */
    fun composeContactSheet(
        tiles: List<ContactSheetTile>,
        options: ContactSheetOptions,
        metadata: SnapshotMetadata? = null,
        maxOutputLongEdgePx: Int = DEFAULT_MAX_SHEET_LONG_EDGE_PX,
    ): Bitmap? {
        val validTiles = tiles.filter { !it.bitmap.isRecycled && it.bitmap.width > 0 && it.bitmap.height > 0 }
        if (validTiles.isEmpty()) return null

        val cols = options.preset.columns.coerceAtLeast(1)
        val rows = options.preset.rows.coerceAtLeast(1)
        val spacing = options.cellSpacingPx.coerceIn(0, 16)
        val safeMaxEdge = maxOutputLongEdgePx.coerceIn(256, 4096)

        val firstTile = validTiles.first().bitmap
        val baseCellW = firstTile.width.coerceAtLeast(64)
        val baseCellH = (baseCellW / CELL_ASPECT_WIDTH_TO_HEIGHT).roundToInt().coerceAtLeast(64)

        val availW = (safeMaxEdge - (cols - 1) * spacing).coerceAtLeast(cols * 32)
        val availH = (safeMaxEdge - (rows - 1) * spacing).coerceAtLeast(rows * 32)
        val scale = minOf(
            1f,
            availW.toFloat() / (cols * baseCellW).toFloat(),
            availH.toFloat() / (rows * baseCellH).toFloat(),
        )
        val cellW = (baseCellW * scale).toInt().coerceAtLeast(32)
        val cellH = (baseCellH * scale).toInt().coerceAtLeast(32)
        val outW = (cols * cellW + (cols - 1) * spacing).coerceAtLeast(32)
        val outH = (rows * cellH + (rows - 1) * spacing).coerceAtLeast(32)

        val sheet = createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        sheet.setHasAlpha(true)
        val canvas = Canvas(sheet)

        val chromaKeyConfig = options.effectiveChromaKeyConfig
        if (chromaKeyConfig != null) {
            canvas.drawColor(Color.TRANSPARENT)
        } else {
            val bgColor = resolveBackdropFillColor(options.studioBackdrop)
            canvas.drawColor(bgColor)
        }

        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (chromaKeyConfig != null) 0x3394A3B8 else 0x333C494C
            style = Paint.Style.FILL
        }
        if (spacing > 0) {
            for (c in 1 until cols) {
                val x = c * cellW + (c - 1) * spacing
                canvas.drawRect(x.toFloat(), 0f, (x + spacing).toFloat(), outH.toFloat(), dividerPaint)
            }
            for (r in 1 until rows) {
                val y = r * cellH + (r - 1) * spacing
                canvas.drawRect(0f, y.toFloat(), outW.toFloat(), (y + spacing).toFloat(), dividerPaint)
            }
        }

        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val maxSlots = minOf(validTiles.size, cols * rows)
        for (slot in 0 until maxSlots) {
            val tile = validTiles[slot]
            val col = slot % cols
            val row = slot / cols
            val left = col * (cellW + spacing)
            val top = row * (cellH + spacing)
            val destRect = RectF(
                left.toFloat(),
                top.toFloat(),
                (left + cellW).toFloat(),
                (top + cellH).toFloat(),
            )

            val sourceToDraw = if (chromaKeyConfig != null) {
                SnapshotCapture.applyChromaKeyCutout(tile.bitmap, chromaKeyConfig)
            } else {
                tile.bitmap
            }
            try {
                val srcRect = computeCenterCropSrcRect(
                    srcWidth = sourceToDraw.width,
                    srcHeight = sourceToDraw.height,
                    dstWidth = cellW,
                    dstHeight = cellH,
                )
                canvas.drawBitmap(sourceToDraw, srcRect, destRect, drawPaint)
            } finally {
                if (sourceToDraw !== tile.bitmap && !sourceToDraw.isRecycled) {
                    sourceToDraw.recycle()
                }
            }

            if (options.showAngleLabels && tile.label.isNotBlank()) {
                val alignRight = col == cols - 1 && cols > 1
                drawAngleLabelBadge(
                    canvas = canvas,
                    label = tile.label,
                    cellRect = destRect,
                    alignRight = alignRight,
                )
            }
        }

        if (!options.includePostcardFooter) {
            return sheet
        }

        val badged = SnapshotCapture.applyPostcardBadge(sheet, metadata)
        if (badged !== sheet && !sheet.isRecycled) {
            sheet.recycle()
        }
        return badged
    }

    /**
     * Compose and save the contact sheet to `Pictures/Linkpoint` via MediaStore.
     * Always recycles the composed bitmap before returning.
     */
    suspend fun saveContactSheetToDevice(
        context: Context,
        tiles: List<ContactSheetTile>,
        options: ContactSheetOptions,
        format: SnapshotFormat,
        fileNamePrefix: String,
        metadata: SnapshotMetadata?,
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean,
        thermalProtectionActive: Boolean,
        journalStore: WorldSnapshotJournalSink? = null,
        accountScope: String? = null,
    ): String? {
        val maxEdge = resolveMaxSheetLongEdgePx(
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
            thermalProtectionActive = thermalProtectionActive,
        )
        val composed = withContext(Dispatchers.Default) {
            composeContactSheet(
                tiles = tiles,
                options = options,
                metadata = metadata,
                maxOutputLongEdgePx = maxEdge,
            )
        } ?: return null

        val exportFormat = if (options.effectiveChromaKeyConfig != null) {
            SnapshotFormat.PNG
        } else {
            format
        }
        return try {
            SnapshotCapture.saveBitmapToDevice(
                context = context,
                bitmap = composed,
                format = exportFormat,
                resolution = SnapshotResolution.NATIVE,
                framingMode = SnapshotFramingMode.FIT,
                fileNamePrefix = fileNamePrefix,
                metadata = metadata,
                includePostcardBadge = false, // Already applied during contact-sheet composition
                is360Panorama = false,
                deviceTier = deviceTier,
                batterySaverEnabled = batterySaverEnabled,
                chromaKeyConfig = null, // Already applied uniformly per tile
                journalStore = journalStore,
                accountScope = accountScope,
                thermalProtectionActive = thermalProtectionActive,
            )
        } finally {
            if (!composed.isRecycled) {
                composed.recycle()
            }
        }
    }

    /**
     * Save every captured turnaround tile as an individual image in `Pictures/Linkpoint`, applying
     * uniform chroma-key cutout when enabled. Returns the list of saved file names.
     */
    suspend fun saveAllFramesToDevice(
        context: Context,
        tiles: List<ContactSheetTile>,
        options: ContactSheetOptions,
        format: SnapshotFormat,
        fileNamePrefix: String,
        metadata: SnapshotMetadata?,
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean,
        thermalProtectionActive: Boolean,
        journalStore: WorldSnapshotJournalSink? = null,
        accountScope: String? = null,
    ): List<String> {
        val saved = ArrayList<String>(tiles.size)
        val chromaKeyConfig = options.effectiveChromaKeyConfig
        val exportFormat = if (chromaKeyConfig != null) SnapshotFormat.PNG else format
        for ((idx, tile) in tiles.withIndex()) {
            if (tile.bitmap.isRecycled) continue
            val angleSlug = tile.label
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifEmpty { "angle_${idx + 1}" }
            val framePrefix = "${fileNamePrefix}_${(idx + 1).toString().padStart(2, '0')}_$angleSlug"
            val fileName = SnapshotCapture.saveBitmapToDevice(
                context = context,
                bitmap = tile.bitmap,
                format = exportFormat,
                resolution = SnapshotResolution.NATIVE,
                framingMode = SnapshotFramingMode.FIT,
                fileNamePrefix = framePrefix,
                metadata = metadata,
                includePostcardBadge = false,
                is360Panorama = false,
                deviceTier = deviceTier,
                batterySaverEnabled = batterySaverEnabled,
                chromaKeyConfig = chromaKeyConfig,
                journalStore = journalStore,
                accountScope = accountScope,
                thermalProtectionActive = thermalProtectionActive,
            )
            if (fileName != null) {
                val _ = saved.add(fileName)
            }
        }
        return saved
    }

    internal fun computeCenterCropSrcRect(
        srcWidth: Int,
        srcHeight: Int,
        dstWidth: Int,
        dstHeight: Int,
    ): Rect {
        val srcAspect = srcWidth.toFloat() / srcHeight.toFloat()
        val dstAspect = dstWidth.toFloat() / dstHeight.toFloat()
        return if (srcAspect > dstAspect) {
            val cropW = (srcHeight * dstAspect).roundToInt().coerceIn(1, srcWidth)
            val left = (srcWidth - cropW) / 2
            Rect(left, 0, left + cropW, srcHeight)
        } else {
            val cropH = (srcWidth / dstAspect).roundToInt().coerceIn(1, srcHeight)
            val top = (srcHeight - cropH) / 2
            Rect(0, top, srcWidth, top + cropH)
        }
    }

    private fun resolveBackdropFillColor(backdrop: StudioBackdropMode): Int = when (backdrop) {
        StudioBackdropMode.STUDIO_WHITE -> Color.rgb(245, 245, 250)
        StudioBackdropMode.STUDIO_BLACK -> Color.rgb(5, 5, 8)
        StudioBackdropMode.SOFT_SLATE -> Color.rgb(36, 43, 56)
        StudioBackdropMode.CHROMA_GREEN -> Color.rgb(5, 199, 36)
        StudioBackdropMode.WORLD, StudioBackdropMode.CAMERA_PASSTHROUGH -> Color.rgb(15, 20, 27)
    }

    private fun drawAngleLabelBadge(
        canvas: Canvas,
        label: String,
        cellRect: RectF,
        alignRight: Boolean,
    ) {
        val minDim = minOf(cellRect.width(), cellRect.height())
        val textSize = (minDim * 0.055f).coerceIn(11f, 26f)
        val padH = (textSize * 0.55f).coerceAtLeast(6f)
        val padV = (textSize * 0.30f).coerceAtLeast(3f)
        val margin = (minDim * 0.04f).coerceIn(6f, 20f)
        val cornerRadius = (textSize * 0.35f).coerceAtLeast(4f)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFDEE2ED.toInt()
            this.textSize = textSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xBF090E15.toInt()
            style = Paint.Style.FILL
        }

        val textWidth = textPaint.measureText(label)
        val fontMetrics = textPaint.fontMetrics
        val textHeight = fontMetrics.descent - fontMetrics.ascent
        val pillW = textWidth + padH * 2f
        val pillH = textHeight + padV * 2f

        val pillLeft = if (alignRight) {
            (cellRect.right - margin - pillW).coerceAtLeast(cellRect.left + margin)
        } else {
            cellRect.left + margin
        }
        val pillTop = cellRect.top + margin
        val pillRect = RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillPaint)

        val textX = pillLeft + padH
        val textY = pillTop + padV - fontMetrics.ascent
        canvas.drawText(label, textX, textY, textPaint)
    }
}
