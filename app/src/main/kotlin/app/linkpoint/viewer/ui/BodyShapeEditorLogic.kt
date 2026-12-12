package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.R

/** Pending navigation or reset action paused by the unsaved-changes confirmation dialog. */
sealed class PendingShapeLeaveAction {
    data class SwitchTab(
        val targetTab: Int,
    ) : PendingShapeLeaveAction()

    data object ResetNeutral : PendingShapeLeaveAction()
}

/**
 * Pure-Kotlin state and decision helpers for [OutfitsAppearanceScreen]'s Body Shape editor.
 */
object BodyShapeEditorLogic {
    /** Ordered category chip list exposed in the Body Shape studio. */
    val categories: List<String> = VisualParams.SLIDER_CATEGORIES

    /** Filter [VisualParams.EDITABLE_SLIDERS] to the selected [category]. */
    fun slidersForCategory(category: String): List<ShapeSliderSpec> = VisualParams.slidersForCategory(category)

    /** True when any editable slider byte differs between [current] and [savedBaseline]. */
    fun hasUnsavedChanges(
        current: ByteArray,
        savedBaseline: ByteArray,
    ): Boolean {
        for (spec in VisualParams.EDITABLE_SLIDERS) {
            val idx = spec.paramIndex
            val curByte = if (idx in current.indices) current[idx].toInt() and 0xFF else -1
            val baseByte = if (idx in savedBaseline.indices) savedBaseline[idx].toInt() and 0xFF else -1
            if (curByte != baseByte) return true
        }
        return false
    }

    /** True when the in-place Save button should be enabled. */
    fun canSaveInPlace(
        hasUnsavedChanges: Boolean,
        canModifyWornShape: Boolean,
        saving: Boolean,
    ): Boolean = hasUnsavedChanges && canModifyWornShape && !saving

    /** True when Save As should be visually emphasized (e.g. worn shape is no-modify). */
    fun shouldHighlightSaveAs(
        canModifyWornShape: Boolean,
        hasUnsavedChanges: Boolean,
    ): Boolean = !canModifyWornShape || !hasUnsavedChanges

    /** Build a default Save As shape name from the currently worn shape name. */
    fun defaultSaveAsName(currentShapeName: String?): String {
        val clean = currentShapeName?.trim().orEmpty()
        return if (clean.isEmpty()) "Custom Shape" else "${clean.take(56)} Copy"
    }

    /** Normalize a user-entered Save As name; returns null if blank. */
    fun sanitizeSaveAsName(raw: String): String? = raw.trim().take(63).takeIf { it.isNotEmpty() }

    /** Decide whether switching from [currentTab] to [targetTab] requires an unsaved-changes prompt. */
    fun shouldPromptOnTabSwitch(
        currentTab: Int,
        targetTab: Int,
        bodyShapeTabIndex: Int,
        hasUnsavedChanges: Boolean,
    ): Boolean = currentTab == bodyShapeTabIndex && targetTab != bodyShapeTabIndex && hasUnsavedChanges

    /** Resolve the localized `@StringRes` label for a [VisualParams.SLIDER_CATEGORIES] entry. */
    @StringRes
    fun categoryLabelRes(category: String): Int =
        when (category) {
            "Body" -> R.string.settings_outfits_appearance_shape_cat_body
            "Torso" -> R.string.settings_outfits_appearance_shape_cat_torso
            "Legs" -> R.string.settings_outfits_appearance_shape_cat_legs
            "Arms" -> R.string.settings_outfits_appearance_shape_cat_arms
            "Head" -> R.string.settings_outfits_appearance_shape_cat_head
            "Eyes" -> R.string.settings_outfits_appearance_shape_cat_eyes
            "Ears" -> R.string.settings_outfits_appearance_shape_cat_ears
            "Nose" -> R.string.settings_outfits_appearance_shape_cat_nose
            "Mouth" -> R.string.settings_outfits_appearance_shape_cat_mouth
            "Chin" -> R.string.settings_outfits_appearance_shape_cat_chin
            "Extremities" -> R.string.settings_outfits_appearance_shape_cat_extremities
            else -> R.string.settings_outfits_appearance_shape_cat_body
        }
}
