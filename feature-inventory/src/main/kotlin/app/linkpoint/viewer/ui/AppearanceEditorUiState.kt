package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearableTextureSlotSpec
import java.util.UUID

@Stable
internal class AppearanceEditorUiState(
    selectedSlotState: MutableState<WearableType>,
    selectedShapeCategoryState: MutableState<String>,
    shapeSearchQueryState: MutableState<String>,
    physicsSearchQueryState: MutableState<String>,
    expandedPhysicsGroupsState: MutableState<Set<String>>,
    loadRetryNonceState: MutableIntState,
    savingWearableState: MutableState<Boolean>,
    statusMessageState: MutableState<String?>,
    errorMessageState: MutableState<String?>,
    lastFailedWearableSaveState: MutableState<FailedWearableSaveIntent?>,
    showSaveCopyDialogState: MutableState<Boolean>,
    showSaveAsDialogState: MutableState<Boolean>,
    copyNameDraftState: MutableState<String>,
    pickingTextureSlotState: MutableState<WearableTextureSlotSpec?>,
    manualTextureUuidState: MutableState<String>,
    showTintPickerDialogState: MutableState<Boolean>,
    alphaBodyMapOpenState: MutableState<Boolean>,
    selectedLayerIdsState: MutableState<Map<WearableType, UUID>>,
    manualAccordionOverridesState: MutableState<Map<String, Boolean>>,
    hoverHeightManualOverrideState: MutableState<Boolean?>,
    utilitiesExpandedState: MutableState<Boolean>,
) {
    var selectedSlot: WearableType by selectedSlotState
    var selectedShapeCategory: String by selectedShapeCategoryState
    var shapeSearchQuery: String by shapeSearchQueryState
    var physicsSearchQuery: String by physicsSearchQueryState
    var expandedPhysicsGroups: Set<String> by expandedPhysicsGroupsState
    var loadRetryNonce: Int by loadRetryNonceState
    var savingWearable: Boolean by savingWearableState
    var statusMessage: String? by statusMessageState
    var errorMessage: String? by errorMessageState
    var lastFailedWearableSave: FailedWearableSaveIntent? by lastFailedWearableSaveState
    var showSaveCopyDialog: Boolean by showSaveCopyDialogState
    var showSaveAsDialog: Boolean by showSaveAsDialogState
    var copyNameDraft: String by copyNameDraftState
    var pickingTextureSlot: WearableTextureSlotSpec? by pickingTextureSlotState
    var manualTextureUuid: String by manualTextureUuidState
    var showTintPickerDialog: Boolean by showTintPickerDialogState
    var alphaBodyMapOpen: Boolean by alphaBodyMapOpenState
    var selectedLayerIds: Map<WearableType, UUID> by selectedLayerIdsState
    var manualAccordionOverrides: Map<String, Boolean> by manualAccordionOverridesState
    var hoverHeightManualOverride: Boolean? by hoverHeightManualOverrideState
    var utilitiesExpanded: Boolean by utilitiesExpandedState
}

@Composable
internal fun rememberAppearanceEditorUiState(shapeCategories: List<String>): AppearanceEditorUiState {
    val selectedSlotState = rememberSaveable { mutableStateOf(WearableType.SHAPE) }
    val selectedShapeCategoryState = rememberSaveable { mutableStateOf(shapeCategories.first()) }
    val shapeSearchQueryState = rememberSaveable { mutableStateOf("") }
    val physicsSearchQueryState = rememberSaveable { mutableStateOf("") }
    val expandedPhysicsGroupsState = rememberSaveable {
        mutableStateOf(
            setOf(
                VisualParams.PHYSICS_CAT_BREAST_BOUNCE,
                VisualParams.PHYSICS_CAT_BELLY_BOUNCE,
            ),
        )
    }
    val loadRetryNonceState = remember { mutableIntStateOf(0) }
    val savingWearableState = remember { mutableStateOf(false) }
    val statusMessageState = remember { mutableStateOf<String?>(null) }
    val errorMessageState = remember { mutableStateOf<String?>(null) }
    val lastFailedWearableSaveState = remember { mutableStateOf<FailedWearableSaveIntent?>(null) }
    val showSaveCopyDialogState = remember { mutableStateOf(false) }
    val showSaveAsDialogState = remember { mutableStateOf(false) }
    val copyNameDraftState = remember { mutableStateOf("") }
    val pickingTextureSlotState = remember { mutableStateOf<WearableTextureSlotSpec?>(null) }
    val manualTextureUuidState = remember { mutableStateOf("") }
    val showTintPickerDialogState = remember { mutableStateOf(false) }
    val alphaBodyMapOpenState = remember { mutableStateOf(false) }
    val selectedLayerIdsState = remember { mutableStateOf<Map<WearableType, UUID>>(emptyMap()) }
    val manualAccordionOverridesState = remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    val hoverHeightManualOverrideState = remember { mutableStateOf<Boolean?>(null) }
    val utilitiesExpandedState = rememberSaveable {
        mutableStateOf(AppearanceDisclosureLogic.isSecondarySectionExpanded("utilities"))
    }
    return remember(
        selectedSlotState,
        selectedShapeCategoryState,
        shapeSearchQueryState,
        physicsSearchQueryState,
        expandedPhysicsGroupsState,
    ) {
        AppearanceEditorUiState(
            selectedSlotState = selectedSlotState,
            selectedShapeCategoryState = selectedShapeCategoryState,
            shapeSearchQueryState = shapeSearchQueryState,
            physicsSearchQueryState = physicsSearchQueryState,
            expandedPhysicsGroupsState = expandedPhysicsGroupsState,
            loadRetryNonceState = loadRetryNonceState,
            savingWearableState = savingWearableState,
            statusMessageState = statusMessageState,
            errorMessageState = errorMessageState,
            lastFailedWearableSaveState = lastFailedWearableSaveState,
            showSaveCopyDialogState = showSaveCopyDialogState,
            showSaveAsDialogState = showSaveAsDialogState,
            copyNameDraftState = copyNameDraftState,
            pickingTextureSlotState = pickingTextureSlotState,
            manualTextureUuidState = manualTextureUuidState,
            showTintPickerDialogState = showTintPickerDialogState,
            alphaBodyMapOpenState = alphaBodyMapOpenState,
            selectedLayerIdsState = selectedLayerIdsState,
            manualAccordionOverridesState = manualAccordionOverridesState,
            hoverHeightManualOverrideState = hoverHeightManualOverrideState,
            utilitiesExpandedState = utilitiesExpandedState,
        )
    }
}
