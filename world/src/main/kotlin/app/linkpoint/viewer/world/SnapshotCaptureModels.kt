package app.linkpoint.viewer.world

import android.net.Uri
import androidx.annotation.StringRes
import app.linkpoint.core.scene.StudioBackdropMode
import java.io.File

enum class SnapshotResolution(val label: String, val width: Int, val height: Int, @param:StringRes val labelRes: Int) {
    NATIVE("Screen", 0, 0, labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_NATIVE)),
    HD_1080P("1080p", 1920, 1080, labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_HD_1080P)),
    SQUARE_1080("1:1 Square", 1080, 1080, labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_SQUARE_1080)),
    PORTRAIT_4_5("4:5 Portrait", 1080, 1350, labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_PORTRAIT_4_5)),
    VERTICAL_9_16("9:16 Story", 1080, 1920, labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_VERTICAL_9_16)),
    HI_RES_2K("Hi-Res 2K", 2048, 2048, labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_HI_RES_2K)),
    CUSTOM("Custom", 0, 0, labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_RESOLUTION_CUSTOM)),
}

data class CustomSnapshotSize(
    val width: Int = SnapshotCapture.DEFAULT_CUSTOM_WIDTH_PX,
    val height: Int = SnapshotCapture.DEFAULT_CUSTOM_HEIGHT_PX,
    val lockAspectRatio: Boolean = true,
)

enum class SnapshotFramingMode(val label: String, @param:StringRes val labelRes: Int) {
    CROP("Crop", labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_FRAMING_MODE_CROP)),
    FIT("Fit", labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_SNAPSHOT_FRAMING_MODE_FIT)),
}

data class CropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

data class FitPlacement(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

data class SnapshotJ2kPayload(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val wasResizedForPot: Boolean,
)

enum class SnapshotSource {
    VIEWPORT_SNAPSHOT,
    LIVE_VIEWPORT,
    ATTACHED_IMAGE,
}

@StringRes
fun SnapshotSource.labelRes(): Int = when (this) {
    SnapshotSource.VIEWPORT_SNAPSHOT -> WorldHostBridge.stringRes(WorldStringKey.SHELL_BUG_REPORT_SNAPSHOT_SOURCE_VIEWPORT)
    SnapshotSource.LIVE_VIEWPORT -> WorldHostBridge.stringRes(WorldStringKey.SHELL_BUG_REPORT_SNAPSHOT_SOURCE_LIVE_VIEWPORT)
    SnapshotSource.ATTACHED_IMAGE -> WorldHostBridge.stringRes(WorldStringKey.SHELL_BUG_REPORT_SNAPSHOT_SOURCE_ATTACHED_IMAGE)
}

data class CapturedSnapshot(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val thumbnailDataUri: String,
    val mimeType: String = "image/jpeg",
    val source: SnapshotSource = SnapshotSource.VIEWPORT_SNAPSHOT,
)

/** Result of writing a rendered snapshot to the FileProvider `shared/` cache directory. */
data class PreparedShareSnapshot(
    val file: File,
    val uri: Uri,
    val mimeType: String,
    val caption: String?,
)

/**
 * Pure-Kotlin chroma-key matting and green-spill suppression parameters for converting opaque
 * [StudioBackdropMode.CHROMA_GREEN] studio captures into transparent RGBA cutouts and stickers.
 */
data class ChromaKeyConfig(
    val keyR: Float = StudioBackdropMode.CHROMA_GREEN.clearR,
    val keyG: Float = StudioBackdropMode.CHROMA_GREEN.clearG,
    val keyB: Float = StudioBackdropMode.CHROMA_GREEN.clearB,
    val tolerance: Float = SnapshotCapture.DEFAULT_CHROMA_KEY_TOLERANCE,
    val softness: Float = SnapshotCapture.DEFAULT_CHROMA_KEY_SOFTNESS,
    val despillStrength: Float = SnapshotCapture.DEFAULT_CHROMA_KEY_DESPILL,
) {
    /** Return a copy with all numeric parameters finite and clamped to safe matting ranges. */
    fun sanitized(): ChromaKeyConfig = ChromaKeyConfig(
        keyR = keyR.finiteOr(StudioBackdropMode.CHROMA_GREEN.clearR).coerceIn(0f, 1f),
        keyG = keyG.finiteOr(StudioBackdropMode.CHROMA_GREEN.clearG).coerceIn(0f, 1f),
        keyB = keyB.finiteOr(StudioBackdropMode.CHROMA_GREEN.clearB).coerceIn(0f, 1f),
        tolerance = tolerance.finiteOr(SnapshotCapture.DEFAULT_CHROMA_KEY_TOLERANCE)
            .coerceIn(SnapshotCapture.MIN_CHROMA_KEY_TOLERANCE, SnapshotCapture.MAX_CHROMA_KEY_TOLERANCE),
        softness = softness.finiteOr(SnapshotCapture.DEFAULT_CHROMA_KEY_SOFTNESS)
            .coerceIn(SnapshotCapture.MIN_CHROMA_KEY_SOFTNESS, SnapshotCapture.MAX_CHROMA_KEY_SOFTNESS),
        despillStrength = despillStrength.finiteOr(SnapshotCapture.DEFAULT_CHROMA_KEY_DESPILL)
            .coerceIn(0f, 1f),
    )

    companion object {
        val DEFAULT = ChromaKeyConfig()

        private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback
    }
}
