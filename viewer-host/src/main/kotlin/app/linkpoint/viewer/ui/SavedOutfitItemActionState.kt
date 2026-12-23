package app.linkpoint.viewer.ui

import app.linkpoint.core.model.WornWearable

enum class SavedOutfitItemPrimaryAction {
    ADD,
    WEAR,
    TAKE_OFF,
    DETACH,
    NONE,
}

data class SavedOutfitItemActionState(
    val resolvedName: String,
    val typeLabel: String,
    val isWorn: Boolean,
    val isAttachment: Boolean,
    val isWearable: Boolean,
    val isMandatoryBodyPart: Boolean,
    val supportsLayering: Boolean,
    val primaryAction: SavedOutfitItemPrimaryAction,
    val canAdd: Boolean,
    val canWearReplace: Boolean,
    val canTakeOffOrDetach: Boolean,
    val canRemoveFromOutfit: Boolean,
    val isTargetInTrash: Boolean = false,
    val canEditWearable: Boolean = false,
    val wornWearable: WornWearable? = null,
) {
    val hasOverflowActions: Boolean
        get() = canAdd || canWearReplace || isWorn || canEditWearable || canRemoveFromOutfit
}
