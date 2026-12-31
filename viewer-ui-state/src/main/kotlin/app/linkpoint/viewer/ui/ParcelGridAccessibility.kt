package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlin.math.ceil
import kotlin.math.floor

object ParcelGridAccessibility {
    const val KEYBOARD_PAN_STEP_METERS: Float = 16f
    const val KEYBOARD_SELECT_STEP_METERS: Float = ParcelSelectionBounds.GRID_STEP_METERS
    const val DEFAULT_KEYBOARD_SELECTION_SIZE_METERS: Float = 16f

    /**
     * Pan viewport center by ([deltaX], [deltaY]) meters on 4m grid boundaries, clamped within
     * the valid visible viewport bounds inside `0f..256f`.
     */
    fun panCenter(
        centerX: Float,
        centerY: Float,
        deltaX: Float,
        deltaY: Float,
        zoom: Float,
    ): Pair<Float, Float> {
        val clampedZoom = zoom.coerceIn(PARCEL_GRID_MIN_ZOOM, PARCEL_GRID_MAX_ZOOM)
        val visibleSpan = ParcelSelectionBounds.REGION_SIZE_METERS / clampedZoom
        val halfSpan = visibleSpan * 0.5f
        val step = ParcelSelectionBounds.GRID_STEP_METERS
        val minSnapped = ceil(halfSpan / step) * step
        val maxSnapped = floor((ParcelSelectionBounds.REGION_SIZE_METERS - halfSpan) / step) * step
        if (minSnapped > maxSnapped) {
            return (ParcelSelectionBounds.REGION_SIZE_METERS * 0.5f) to (ParcelSelectionBounds.REGION_SIZE_METERS * 0.5f)
        }
        val nextX = ParcelSelectionBounds.snapCoordinate(centerX + deltaX).coerceIn(minSnapped, maxSnapped)
        val nextY = ParcelSelectionBounds.snapCoordinate(centerY + deltaY).coerceIn(minSnapped, maxSnapped)
        return nextX to nextY
    }

    /** Create a 4m-snapped selection centered around ([centerX], [centerY]) clamped to `0f..256f`. */
    fun selectCenteredAt(
        centerX: Float,
        centerY: Float,
        sizeMeters: Float = DEFAULT_KEYBOARD_SELECTION_SIZE_METERS,
    ): ParcelSelectionBounds {
        val snappedSize = ParcelSelectionBounds.snapCoordinate(sizeMeters)
            .coerceAtLeast(ParcelSelectionBounds.GRID_STEP_METERS)
        val maxOrigin = (ParcelSelectionBounds.REGION_SIZE_METERS - snappedSize).coerceAtLeast(0f)
        val west = ParcelSelectionBounds.snapCoordinate(centerX - snappedSize * 0.5f).coerceIn(0f, maxOrigin)
        val south = ParcelSelectionBounds.snapCoordinate(centerY - snappedSize * 0.5f).coerceIn(0f, maxOrigin)
        return ParcelSelectionBounds(
            west = west,
            south = south,
            east = (west + snappedSize).coerceAtMost(ParcelSelectionBounds.REGION_SIZE_METERS),
            north = (south + snappedSize).coerceAtMost(ParcelSelectionBounds.REGION_SIZE_METERS),
        )
    }

    /**
     * Initialize a 4m-snapped selection at ([centerX], [centerY]) if [current] is null, or nudge
     * [current] by ([deltaX], [deltaY]) meters while keeping all edges 4m-snapped inside `0f..256f`.
     */
    fun nudgeOrInitSelection(
        current: ParcelSelectionBounds?,
        centerX: Float,
        centerY: Float,
        deltaX: Float,
        deltaY: Float,
    ): ParcelSelectionBounds {
        if (current == null) {
            return selectCenteredAt(centerX, centerY)
        }
        val width = ParcelSelectionBounds.snapCoordinate(current.widthMeters)
            .coerceAtLeast(ParcelSelectionBounds.GRID_STEP_METERS)
        val height = ParcelSelectionBounds.snapCoordinate(current.heightMeters)
            .coerceAtLeast(ParcelSelectionBounds.GRID_STEP_METERS)
        val maxWest = (ParcelSelectionBounds.REGION_SIZE_METERS - width).coerceAtLeast(0f)
        val maxSouth = (ParcelSelectionBounds.REGION_SIZE_METERS - height).coerceAtLeast(0f)
        val newWest = ParcelSelectionBounds.snapCoordinate(current.west + deltaX).coerceIn(0f, maxWest)
        val newSouth = ParcelSelectionBounds.snapCoordinate(current.south + deltaY).coerceIn(0f, maxSouth)
        return ParcelSelectionBounds(
            west = newWest,
            south = newSouth,
            east = (newWest + width).coerceAtMost(ParcelSelectionBounds.REGION_SIZE_METERS),
            north = (newSouth + height).coerceAtMost(ParcelSelectionBounds.REGION_SIZE_METERS),
        )
    }

    /** Build TalkBack semantics and custom accessibility actions for the parcel grid canvas. */
    fun buildParcelGridCanvasSemantics(
        canvasDescription: String,
        canvasState: String,
        panNorthLabel: String,
        panSouthLabel: String,
        panEastLabel: String,
        panWestLabel: String,
        zoomInLabel: String,
        zoomOutLabel: String,
        selectLabel: String,
        resetLabel: String,
        onPanNorth: () -> Unit,
        onPanSouth: () -> Unit,
        onPanEast: () -> Unit,
        onPanWest: () -> Unit,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onSelect: () -> Unit,
        onReset: () -> Unit,
        performUiAudio: (UiInteractionSound) -> Unit = {},
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = canvasDescription
        stateDescription = canvasState
        customActions = listOf(
            parcelAudioAccessibilityAction(panNorthLabel, performUiAudio) {
                onPanNorth()
                true
            },
            parcelAudioAccessibilityAction(panSouthLabel, performUiAudio) {
                onPanSouth()
                true
            },
            parcelAudioAccessibilityAction(panEastLabel, performUiAudio) {
                onPanEast()
                true
            },
            parcelAudioAccessibilityAction(panWestLabel, performUiAudio) {
                onPanWest()
                true
            },
            parcelAudioAccessibilityAction(zoomInLabel, performUiAudio) {
                onZoomIn()
                true
            },
            parcelAudioAccessibilityAction(zoomOutLabel, performUiAudio) {
                onZoomOut()
                true
            },
            parcelAudioAccessibilityAction(selectLabel, performUiAudio) {
                onSelect()
                true
            },
            parcelAudioAccessibilityAction(resetLabel, performUiAudio) {
                onReset()
                true
            },
        )
    }

    private fun parcelAudioAccessibilityAction(
        label: String,
        performUiAudio: (UiInteractionSound) -> Unit,
        action: () -> Boolean,
    ): CustomAccessibilityAction {
        // ui-audio-primitive: parcelAudioAccessibilityAction delegates to CustomAccessibilityAction with UI audio
        return CustomAccessibilityAction(label = label) {
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            action()
        }
    }

    /** Handle keyboard/D-pad events on the parcel grid canvas (ignores non-KeyDown events). */
    fun handleParcelGridKeyEvent(
        key: Key,
        type: KeyEventType,
        onMoveNorth: () -> Unit,
        onMoveSouth: () -> Unit,
        onMoveEast: () -> Unit,
        onMoveWest: () -> Unit,
        onZoomIn: () -> Unit,
        onZoomOut: () -> Unit,
        onConfirm: () -> Unit,
        onReset: () -> Unit,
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
            Key.DirectionUp -> {
                onMoveNorth()
                true
            }

            Key.DirectionDown -> {
                onMoveSouth()
                true
            }

            Key.DirectionRight -> {
                onMoveEast()
                true
            }

            Key.DirectionLeft -> {
                onMoveWest()
                true
            }

            Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter -> {
                onConfirm()
                true
            }

            Key.R, Key.Escape, Key.Zero, Key.NumPad0 -> {
                onReset()
                true
            }

            else -> false
        }
    }
}
