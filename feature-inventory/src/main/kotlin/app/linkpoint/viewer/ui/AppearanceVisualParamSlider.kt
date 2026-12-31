package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import app.linkpoint.core.appearance.AvatarLayerCompositor
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.SliderNumericInputConfig
import app.linkpoint.viewer.ui.components.SliderNumericInputMode
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import java.util.UUID
import kotlin.math.abs

@Composable
fun AppearanceVisualParamSlider(
    host: ViewerHost,
    selfId: UUID?,
    selectedSlot: WearableType,
    wornItemId: UUID?,
    editorState: BodyShapeEditorState,
    activeWearable: LLWearable?,
    params: ByteArray,
    spec: ShapeSliderSpec,
    enabled: Boolean,
    label: String = visualParamLabel(spec),
    resetStatusLabel: String = label,
    summary: String? = null,
    isWearableHover: Boolean = false,
    onStatusChanged: (String?) -> Unit,
    onErrorCleared: () -> Unit,
) {
    val ctx = LocalContext.current
    val value = BodyShapeEditorLogic.resolveSliderNormalized(activeWearable, params, spec)
    val isModified = editorState.isSliderModifiedFromBaseline(spec, wornItemId)

    fun applyAtomicSliderPreview(nextState: BodyShapeEditorState) {
        applyShapePreviewToScene(
            host = host,
            selfId = selfId,
            nextParams = nextState.previewParams,
            editedSpec = spec,
            authoritative = false,
        )
        if (AvatarLayerCompositor.isWearableTintParam(selectedSlot, spec.id)) {
            host.appearanceBomPreview.previewWearableChannels(
                wearableType = selectedSlot,
                debounceMs = AppearanceBomPreviewCoordinator.TINT_PREVIEW_DEBOUNCE_MS,
            )
        }
    }

    ThemedLabeledSlider(
        label = label,
        value = value,
        onValueChange = { nextVal ->
            val nextState = host.appearanceDraft.onSliderChanged(spec, nextVal, wornItemId)
            onStatusChanged(null)
            onErrorCleared()
            applyAtomicSliderPreview(nextState)
        },
        onValueChangeFinished = {
            host.appearanceDraft.onSliderDragFinished()
        },
        valueRange = 0f..1f,
        enabled = enabled,
        unit = if (isWearableHover) SliderValueUnit.METERS else SliderValueUnit.PERCENT,
        valueFormatter =
        if (isWearableHover) {
            { normalized ->
                val meters = (-2.0f + normalized * 4.0f).let { if (abs(it) < 0.016f) 0f else it }
                AccessibleControlsDefaults.formatSignedMeters(meters)
            }
        } else {
            null
        },
        summary = summary,
        sliderModifier = Modifier.testTag("appearance_slider_${spec.id}"),
        numericInputConfig = SliderNumericInputConfig(
            mode = if (isWearableHover) {
                SliderNumericInputMode.SIGNED_METERS_2M
            } else {
                SliderNumericInputMode.INTEGER_0_TO_100
            },
            worldInput = host.worldInput,
            onNumericCommit = { committedVal ->
                val nextState = host.appearanceDraft.onSliderCommitted(spec, committedVal, wornItemId)
                onStatusChanged(null)
                onErrorCleared()
                applyAtomicSliderPreview(nextState)
            },
        ),
        onResetToBaseline = if (isModified) {
            {
                val nextState = host.appearanceDraft.onResetSliderToBaseline(spec, wornItemId)
                onErrorCleared()
                onStatusChanged(
                    ctx.getString(
                        ViewerResourceBridge.stringResByName("settings_outfits_appearance_reset_slider_status", "Reset %1\$s to baseline"),
                        resetStatusLabel,
                    ),
                )
                applyAtomicSliderPreview(nextState)
            }
        } else {
            null
        },
        valueChipTestTag = "appearance_value_chip_${spec.id}",
        numericFieldTestTag = "appearance_numeric_input_${spec.id}",
        resetButtonTestTag = "appearance_slider_reset_${spec.id}",
    )
}
