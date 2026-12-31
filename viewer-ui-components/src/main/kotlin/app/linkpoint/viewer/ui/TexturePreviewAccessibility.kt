package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction

object TexturePreviewAccessibility {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 4f
    const val PAN_LIMIT = 360f
    const val PAN_STEP = 48f
    const val ZOOM_STEP = 0.5f

    fun clampZoom(zoom: Float): Float = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

    fun clampPan(pan: Offset, zoom: Float): Offset = if (zoom <= 1.01f) {
        Offset.Zero
    } else {
        Offset(
            x = pan.x.coerceIn(-PAN_LIMIT, PAN_LIMIT),
            y = pan.y.coerceIn(-PAN_LIMIT, PAN_LIMIT),
        )
    }

    fun stepZoom(currentZoom: Float, delta: Float): Float = clampZoom(currentZoom + delta)

    fun stepPan(currentPan: Offset, dx: Float, dy: Float, zoom: Float): Offset = clampPan(Offset(currentPan.x + dx, currentPan.y + dy), zoom)

    fun formatZoomState(zoom: Float, pan: Offset): UiText {
        val zoomMult = AccessibleControlsDefaults.formatMultiplier(clampZoom(zoom))
        return if (zoom > 1.01f && (pan.x != 0f || pan.y != 0f)) {
            UiText.StringResource(ViewerResourceBridge.stringResByName("commerce_inv_texture_zoom_panned_state", "Zoom %1\$s, panned"), zoomMult)
        } else {
            UiText.StringResource(ViewerResourceBridge.stringResByName("commerce_inv_texture_zoom_state", "Zoom %1\$s"), zoomMult)
        }
    }

    data class PreviewSemanticsLabels(
        val zoomIn: String,
        val zoomOut: String,
        val panLeft: String,
        val panRight: String,
        val panUp: String,
        val panDown: String,
        val resetView: String,
    )

    fun buildPreviewSemantics(
        itemName: String,
        zoom: Float,
        pan: Offset,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onPan: (dx: Float, dy: Float) -> Unit,
        onReset: () -> Unit,
        previewDescription: String,
        zoomStateDescription: String,
        labels: PreviewSemanticsLabels,
        performUiAudio: (UiInteractionSound) -> Unit = {},
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = previewDescription
        stateDescription = zoomStateDescription
        customActions = buildList {
            if (zoom < MAX_ZOOM - 0.01f) {
                add(
                    audioCustomAccessibilityAction(labels.zoomIn, performUiAudio) {
                        onZoomIn()
                        true
                    },
                )
            }
            if (zoom > MIN_ZOOM + 0.01f) {
                add(
                    audioCustomAccessibilityAction(labels.zoomOut, performUiAudio) {
                        onZoomOut()
                        true
                    },
                )
            }
            if (zoom > 1.01f) {
                add(
                    audioCustomAccessibilityAction(labels.panLeft, performUiAudio) {
                        onPan(PAN_STEP, 0f)
                        true
                    },
                )
                add(
                    audioCustomAccessibilityAction(labels.panRight, performUiAudio) {
                        onPan(-PAN_STEP, 0f)
                        true
                    },
                )
                add(
                    audioCustomAccessibilityAction(labels.panUp, performUiAudio) {
                        onPan(0f, PAN_STEP)
                        true
                    },
                )
                add(
                    audioCustomAccessibilityAction(labels.panDown, performUiAudio) {
                        onPan(0f, -PAN_STEP)
                        true
                    },
                )
                add(
                    audioCustomAccessibilityAction(labels.resetView, performUiAudio) {
                        onReset()
                        true
                    },
                )
            }
        }
    }

    fun handlePreviewKeyEvent(
        key: Key,
        type: KeyEventType,
        zoom: Float,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onPan: (dx: Float, dy: Float) -> Unit,
        onReset: () -> Unit,
        isCaptured: Boolean = true,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        when (classifyKeypadZoomKey(key, type)) {
            KeypadZoomAction.ZOOM_IN -> {
                onZoomIn()
                return true
            }

            KeypadZoomAction.ZOOM_OUT -> {
                onZoomOut()
                return true
            }

            null -> Unit
        }
        return when (key) {
            Key.Zero, Key.R -> {
                onReset()
                true
            }

            Key.DirectionLeft -> if (isCaptured && zoom > 1.01f) {
                onPan(PAN_STEP, 0f)
                true
            } else {
                false
            }

            Key.DirectionRight -> if (isCaptured && zoom > 1.01f) {
                onPan(-PAN_STEP, 0f)
                true
            } else {
                false
            }

            Key.DirectionUp -> if (isCaptured && zoom > 1.01f) {
                onPan(0f, PAN_STEP)
                true
            } else {
                false
            }

            Key.DirectionDown -> if (isCaptured && zoom > 1.01f) {
                onPan(0f, -PAN_STEP)
                true
            } else {
                false
            }

            else -> false
        }
    }
}
