package app.linkpoint.viewer.lens

import app.linkpoint.core.chat.TranslationSkipReason
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.ViewerUriAction
import kotlin.math.roundToInt

/** Image source used for a Visual Lens recognition pass. */
enum class VisualLensSourceKind {
    /** Direct uncompressed RGBA8 prim-face texture decoded via `TextureFetcher.awaitTexture`. */
    PRIM_TEXTURE,

    /** Cropped RGBA viewport snapshot captured via `SnapshotCapture.captureSurfaceBitmap`. */
    VIEWPORT_CROP,
}

/** Reason a prim-face scan fell back to viewport snapshot capture instead of direct texture read. */
enum class VisualLensFallbackReason {
    NONE,
    NO_TEXTURE_ENTRY,
    BLANK_OR_NULL_TEXTURE,
    SHARED_MEDIA_FACE,
    NON_STANDARD_UV,
    TEXTURE_FETCH_FAILED,
}

/** Normalized crop rectangle in `[0f, 1f]` viewport coordinates (`left < right`, `top < bottom`). */
data class NormalizedCropRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    /** Returns a clamped copy guaranteed to stay within `[0f, 1f]` with at least [MIN_SPAN] size. */
    fun clamped(): NormalizedCropRect {
        val safeL = left.coerceIn(0f, 1f - MIN_SPAN)
        val safeT = top.coerceIn(0f, 1f - MIN_SPAN)
        val safeR = right.coerceIn(safeL + MIN_SPAN, 1f)
        val safeB = bottom.coerceIn(safeT + MIN_SPAN, 1f)
        return NormalizedCropRect(left = safeL, top = safeT, right = safeR, bottom = safeB)
    }

    /** Translates the rectangle by `(dx, dy)` while preserving its width and height inside `[0f, 1f]`. */
    fun translated(
        dx: Float,
        dy: Float,
    ): NormalizedCropRect {
        val w = width.coerceIn(MIN_SPAN, 1f)
        val h = height.coerceIn(MIN_SPAN, 1f)
        val newLeft = (left + dx).coerceIn(0f, 1f - w)
        val newTop = (top + dy).coerceIn(0f, 1f - h)
        return NormalizedCropRect(
            left = newLeft,
            top = newTop,
            right = (newLeft + w).coerceAtMost(1f),
            bottom = (newTop + h).coerceAtMost(1f),
        )
    }

    /** Converts normalized coordinates into pixel bounds `(left, top, width, height)` for an image. */
    fun toPixelBounds(
        imageWidth: Int,
        imageHeight: Int,
    ): PixelCropBounds {
        val w = imageWidth.coerceAtLeast(1)
        val h = imageHeight.coerceAtLeast(1)
        val norm = clamped()
        val pxLeft = (norm.left * w).roundToInt().coerceIn(0, w - 1)
        val pxTop = (norm.top * h).roundToInt().coerceIn(0, h - 1)
        val pxRight = (norm.right * w).roundToInt().coerceIn(pxLeft + 1, w)
        val pxBottom = (norm.bottom * h).roundToInt().coerceIn(pxTop + 1, h)
        return PixelCropBounds(
            left = pxLeft,
            top = pxTop,
            width = (pxRight - pxLeft).coerceAtLeast(1),
            height = (pxBottom - pxTop).coerceAtLeast(1),
        )
    }

    companion object {
        const val MIN_SPAN: Float = 0.08f
        val DEFAULT = NormalizedCropRect(left = 0.14f, top = 0.20f, right = 0.86f, bottom = 0.72f)

        /** Builds a crop frame centered around normalized `(centerX, centerY)`. */
        fun centeredAround(
            centerX: Float,
            centerY: Float,
            boxWidth: Float = 0.56f,
            boxHeight: Float = 0.44f,
        ): NormalizedCropRect {
            val w = boxWidth.coerceIn(MIN_SPAN, 1f)
            val h = boxHeight.coerceIn(MIN_SPAN, 1f)
            val cx = centerX.coerceIn(0f, 1f)
            val cy = centerY.coerceIn(0f, 1f)
            val left = (cx - w / 2f).coerceIn(0f, 1f - w)
            val top = (cy - h / 2f).coerceIn(0f, 1f - h)
            return NormalizedCropRect(
                left = left,
                top = top,
                right = (left + w).coerceAtMost(1f),
                bottom = (top + h).coerceAtMost(1f),
            )
        }
    }
}

/** Integer pixel crop bounds validated against a target image's dimensions. */
data class PixelCropBounds(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

/** Actionable link or QR item extracted by Visual Lens. */
sealed class VisualLensActionItem {
    /** A parsed Second Life URI (`secondlife://`, `sl://`, `hop://`) or `http(s)://` web link. */
    data class ViewerUri(
        val rawUri: String,
        val action: ViewerUriAction,
        val fromQr: Boolean,
    ) : VisualLensActionItem()

    /** A recognized `linkpoint://pair/...` QR pairing payload. */
    data class Pairing(
        val rawUri: String,
        val payload: PairingPayload,
    ) : VisualLensActionItem()

    /** A decoded QR code payload that is plain text rather than a recognized URI or pairing code. */
    data class PlainQr(
        val text: String,
    ) : VisualLensActionItem()
}

/** Merged result from concurrent on-device OCR and QR decoding. */
data class VisualLensScanResult(
    val extractedText: String,
    val qrPayloads: List<String>,
    val actionItems: List<VisualLensActionItem>,
    val sourceKind: VisualLensSourceKind,
    val fallbackReason: VisualLensFallbackReason = VisualLensFallbackReason.NONE,
) {
    val hasAnyContent: Boolean
        get() = extractedText.isNotBlank() || qrPayloads.isNotEmpty() || actionItems.isNotEmpty()
}

/** Translation state for extracted sign text inside the Visual Lens sheet. */
sealed class VisualLensTranslationState {
    data object Idle : VisualLensTranslationState()

    data object Translating : VisualLensTranslationState()

    data class Translated(
        val translatedText: String,
        val sourceLanguage: String,
        val targetLanguage: String,
        val showingOriginal: Boolean = false,
    ) : VisualLensTranslationState()

    data class ModelDownloadRequired(
        val sourceLanguage: String,
        val targetLanguage: String,
        val estimatedSizeMb: Int,
        val isMeteredConnection: Boolean,
        val wifiOnlyEnabled: Boolean,
        val isLowStorage: Boolean,
    ) : VisualLensTranslationState()

    data class Skipped(
        val reason: TranslationSkipReason,
    ) : VisualLensTranslationState()

    data class Error(
        val message: String,
    ) : VisualLensTranslationState()
}

/** Entry target that opened the Visual Lens session from the 3D world UI. */
sealed class VisualLensSessionTarget {
    /** Launched from `WorldActionSheet` -> "Scan Sign" on a tapped 3D prim face. */
    data class PrimSign(
        val hit: PickHit,
        val displayName: String,
        val faceIndex: Int,
    ) : VisualLensSessionTarget()

    /** Launched from `PhototoolsDrawer` -> Lens capture mode over the viewport. */
    data object ViewportLens : VisualLensSessionTarget()
}
