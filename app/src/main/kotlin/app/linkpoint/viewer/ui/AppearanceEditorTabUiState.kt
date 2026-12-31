package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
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
internal class AppearanceEditorTabUiState(
    selectedSlotState: MutableState<WearableType>,
    selectedShapeCategoryState: MutableState<String>,
    shapeSearchQueryState: MutableState<String>,
    physicsSearchQueryState: MutableState<String>,
    expandedPhysicsGroupsState: MutableState<Set<String>>,
) {
    var selectedSlot by selectedSlotState
    var selectedShapeCategory by selectedShapeCategoryState
    var shapeSearchQuery by shapeSearchQueryState
    var physicsSearchQuery by physicsSearchQueryState
    var expandedPhysicsGroups by expandedPhysicsGroupsState

    var loadRetryNonce by mutableIntStateOf(0)
    var savingWearable by mutableStateOf(false)
    var statusMessage by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)
    var lastFailedWearableSave by mutableStateOf<FailedWearableSaveIntent?>(null)
    var showSaveCopyDialog by mutableStateOf(false)
    var showSaveAsDialog by mutableStateOf(false)
    var copyNameDraft by mutableStateOf("")
    var pickingTextureSlot by mutableStateOf<WearableTextureSlotSpec?>(null)
    var manualTextureUuid by mutableStateOf("")
    var showTintPickerDialog by mutableStateOf(false)
    var alphaBodyMapOpen by mutableStateOf(false)
    var selectedLayerIds by mutableStateOf<Map<WearableType, UUID>>(emptyMap())
}

@Composable
internal fun rememberAppearanceEditorTabUiState(
    defaultShapeCategory: String,
): AppearanceEditorTabUiState {
    val selectedSlotState = rememberSaveable { mutableStateOf(WearableType.SHAPE) }
    val selectedShapeCategoryState = rememberSaveable { mutableStateOf(defaultShapeCategory) }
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
    return remember(
        selectedSlotState,
        selectedShapeCategoryState,
        shapeSearchQueryState,
        physicsSearchQueryState,
        expandedPhysicsGroupsState,
    ) {
        AppearanceEditorTabUiState(
            selectedSlotState = selectedSlotState,
            selectedShapeCategoryState = selectedShapeCategoryState,
            shapeSearchQueryState = shapeSearchQueryState,
            physicsSearchQueryState = physicsSearchQueryState,
            expandedPhysicsGroupsState = expandedPhysicsGroupsState,
        )
    }
}
