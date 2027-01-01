package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.UUID
import kotlin.math.roundToInt

/** Canonical proportional preset identifiers for Body Shape Studio. */
enum class BodyShapePresetId(val testTagSuffix: String) {
    REALISTIC("realistic"),
    PETITE("petite"),
    ATHLETIC("athletic"),
    TALL("tall"),
    STYLIZED("stylized"),
}

/**
 * Proportional body shape preset metadata.
 *
 * Preset values are resolved sex-aware via [BodyShapeEditorLogic.presetParams] and never alter
 * avatar sex (`IDX_MALE`) or non-shape wearable slots.
 */
data class BodyShapePreset(
    val id: BodyShapePresetId,
    val label: String,
)

/** Per-slider before/after preview entry for an XML shape import. */
data class ShapeSliderDiff(
    val spec: ShapeSliderSpec,
    val beforeNormalized: Float,
    val afterNormalized: Float,
    val importedFloat: Float,
) {
    val beforePercent: Int
        get() = (beforeNormalized * 100f).roundToInt().coerceIn(0, 100)

    val afterPercent: Int
        get() = (afterNormalized * 100f).roundToInt().coerceIn(0, 100)
}

/** Parsed diff summary rendered in the Import Shape Preview modal bottom sheet. */
data class ShapeImportDiffPreview(
    val fileName: String,
    val archetypeName: String?,
    val importedParams: Map<Int, Float>,
    val changedByCategory: Map<String, List<ShapeSliderDiff>>,
    val totalChangedCount: Int,
    val unchangedCount: Int,
    val skippedNonShapeCount: Int,
    val sexChanges: Boolean,
    val beforeIsMale: Boolean,
    val afterIsMale: Boolean,
    val wornShapeModifiable: Boolean,
)

/**
 * Pure-Kotlin state and decision helpers for [OutfitsAppearanceScreen]'s Body Shape editor.
 */
object BodyShapeEditorLogic {
    /** Ordered category chip list exposed in the Body Shape studio. */
    val categories: List<String> = VisualParams.SLIDER_CATEGORIES

    /** Filter [VisualParams.EDITABLE_SLIDERS] to the selected [category]. */
    fun slidersForCategory(category: String): List<ShapeSliderSpec> = VisualParams.slidersForCategory(category)

    /** Return sliders for [slot] filtered to match avatar sex [isMale]. */
    fun slidersForSlotAndSex(
        slot: WearableType,
        isMale: Boolean,
    ): List<ShapeSliderSpec> = VisualParams.filterSlidersForSex(VisualParams.slidersFor(slot), isMale)

    /** Group sliders for [slot] by display category, filtered to match avatar sex [isMale]. */
    fun groupedSlidersForSlot(
        slot: WearableType,
        isMale: Boolean,
    ): Map<String, List<ShapeSliderSpec>> = slidersForSlotAndSex(slot, isMale).groupBy { it.category }

    /**
     * Derive visible sliders from [slot], [selectedCategory], [query], and avatar sex [isMale].
     * Always incorporates [slot] so switching from Skin/Clothing back to Shape never returns stale
     * or empty results. Matches both canonical English and resolved localized labels/categories.
     */
    fun visibleSliders(
        slot: WearableType,
        selectedCategory: String,
        query: String,
        isMale: Boolean,
        labelResolver: (ShapeSliderSpec) -> String = { it.label },
        categoryResolver: (String) -> String = { it },
    ): List<ShapeSliderSpec> {
        val slotSliders = slidersForSlotAndSex(slot, isMale)
        val trimmed = query.trim()
        return when {
            trimmed.isNotEmpty() -> slotSliders.filter { spec ->
                spec.label.contains(trimmed, ignoreCase = true) ||
                    spec.category.contains(trimmed, ignoreCase = true) ||
                    labelResolver(spec).contains(trimmed, ignoreCase = true) ||
                    categoryResolver(spec.category).contains(trimmed, ignoreCase = true)
            }

            slot == WearableType.SHAPE -> slotSliders.filter { it.category == selectedCategory }

            else -> slotSliders
        }
    }

    /** Derive visible sliders grouped by category from [slot], [selectedCategory], [query], and [isMale]. */
    fun visibleGroupedSliders(
        slot: WearableType,
        selectedCategory: String,
        query: String,
        isMale: Boolean,
        labelResolver: (ShapeSliderSpec) -> String = { it.label },
        categoryResolver: (String) -> String = { it },
    ): Map<String, List<ShapeSliderSpec>> {
        val slotSliders = slidersForSlotAndSex(slot, isMale)
        val trimmed = query.trim()
        return when {
            trimmed.isNotEmpty() -> filterShapeSliders(
                sliders = slotSliders,
                query = trimmed,
                labelResolver = labelResolver,
                categoryResolver = categoryResolver,
            )

            slot == WearableType.SHAPE -> {
                val catSliders = slotSliders.filter { it.category == selectedCategory }
                if (catSliders.isEmpty()) emptyMap() else mapOf(selectedCategory to catSliders)
            }

            else -> slotSliders.groupBy { it.category }
        }
    }

    /**
     * Resolve the normalized `0f..1f` slider value for [spec] from [activeWearable], falling back
     * to [VisualParams.readSlider] on [params] when [activeWearable] is null or omits
     * [ShapeSliderSpec.wearableParamId].
     */
    fun resolveSliderNormalized(
        activeWearable: LLWearable?,
        params: ByteArray,
        spec: ShapeSliderSpec,
    ): Float = activeWearable?.readSliderNormalizedOrNull(spec) ?: VisualParams.readSlider(params, spec)

    /** True when the Appearance editor's in-place Save button should be enabled (blocks on load failure). */
    fun canSaveWearableInPlace(
        loadState: WearableLoadState?,
        isSlotDirty: Boolean,
        canModify: Boolean,
        hasRequiredCap: Boolean,
        saving: Boolean,
        syncActive: Boolean,
    ): Boolean = loadState is WearableLoadState.Loaded &&
        isSlotDirty &&
        canModify &&
        hasRequiredCap &&
        !saving &&
        !syncActive

    /** True when the Appearance editor's wearable parameter sliders and shape reset should be enabled. */
    fun canEditWearableSliders(
        loadState: WearableLoadState?,
        hasActiveWearable: Boolean,
        saving: Boolean,
        syncActive: Boolean,
    ): Boolean = loadState is WearableLoadState.Loaded &&
        hasActiveWearable &&
        !saving &&
        !syncActive

    /** True when the Appearance editor's Save As Copy / Save as New Shape button should be enabled. */
    fun canSaveWearableAsCopy(
        isConnected: Boolean,
        selectedSlot: WearableType,
        hasActiveWearable: Boolean,
        loading: Boolean,
        saving: Boolean,
        syncActive: Boolean,
    ): Boolean = isConnected &&
        !loading &&
        !saving &&
        !syncActive &&
        (selectedSlot == WearableType.SHAPE || hasActiveWearable)

    /** True when the Save As Copy confirmation dialog's confirm button should be enabled. */
    fun canConfirmWearableCopySave(
        isConnected: Boolean,
        hasActiveWearable: Boolean,
        saving: Boolean,
        syncActive: Boolean,
    ): Boolean = isConnected &&
        hasActiveWearable &&
        !saving &&
        !syncActive

    /** True when the Appearance editor's texture Pick button and texture dialog apply/clear actions should be enabled. */
    fun canEditWearableTextures(
        hasActiveWearable: Boolean,
        saving: Boolean,
        syncActive: Boolean,
    ): Boolean = hasActiveWearable &&
        !saving &&
        !syncActive

    /** True when Body Shape Studio's parameter sliders should be enabled. */
    fun canEditBodyShapeSliders(
        hydrated: Boolean,
        isSyncInProgress: Boolean,
    ): Boolean = hydrated && !isSyncInProgress

    /**
     * True when [AppearanceEditorTab]'s fetch effect can skip reloading [slot]/[itemId] because
     * the slot already has a loaded, active dirty draft. A dirty slot whose previous load was
     * cancelled (still [WearableLoadState.Loading]), failed, or lacks an active wearable must
     * still fetch so sliders and reset do not remain permanently locked.
     */
    fun shouldSkipWearableFetch(
        state: BodyShapeEditorState,
        slot: WearableType,
        itemId: UUID? = null,
    ): Boolean = state.isSlotDirty(slot, itemId) &&
        state.loadStateFor(slot, itemId) is WearableLoadState.Loaded &&
        state.activeWearableFor(slot, itemId) != null

    /** Localized caption indicating which sex-specific sliders are currently shown. */
    @StringRes
    fun sexFilterCaptionRes(isMale: Boolean): Int = if (isMale) {
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHOWING_MALE_SLIDERS)
    } else {
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHOWING_FEMALE_SLIDERS)
    }

    /**
     * Optional localized summary note for a wearable slider, or `null` when no extra note applies.
     *
     * Classic-morph-only shape sliders persist in `LLWearable` assets and 249-byte wire params,
     * but do not deform the local joint-skinned preview mesh.
     */
    @StringRes
    fun sliderSummaryRes(spec: ShapeSliderSpec): Int? = if (
        spec.wearableType == WearableType.SHAPE &&
        !spec.hasLocalVisualEffect
    ) {
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_CLASSIC_MORPH_NO_PREVIEW)
    } else {
        null
    }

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

    /** Check whether the currently worn shape can be overwritten in place on the grid. */
    fun isWornShapeModifiable(
        activeWearable: LLWearable?,
        sessionCanModify: Boolean,
    ): Boolean = sessionCanModify && (activeWearable?.permissions?.isModifiable != false)

    /** Build a safe default `.xml` export filename from the currently worn shape name. */
    fun defaultExportFileName(shapeName: String?): String {
        val sanitized = shapeName
            ?.trim()
            ?.replace(Regex("[^A-Za-z0-9._-]+"), "_")
            ?.trim('_', '.')
            ?.take(48)
            .orEmpty()
        val stem = sanitized.ifEmpty { "my_shape" }
        return if (stem.endsWith(".xml", ignoreCase = true)) stem else "$stem.xml"
    }

    /**
     * Build a structured before/after diff preview comparing [currentParams] against
     * [importedParams] grouped by canonical [VisualParams.SHAPE_CATEGORIES] order.
     *
     * On cross-sex imports, [ShapeImportDiffPreview.changedByCategory] retains changed sliders
     * matching either `beforeIsMale` or `afterIsMale` so [effectiveChangedByCategory] and
     * [filterImportedParamsByCategories] can reveal current-sex sliders if `Body` is unchecked,
     * while [ShapeImportDiffPreview.totalChangedCount] and [ShapeImportDiffPreview.unchangedCount]
     * continue to reflect the target sex (`afterIsMale`).
     */
    fun buildImportDiffPreview(
        fileName: String,
        archetypeName: String?,
        currentParams: ByteArray,
        importedParams: Map<Int, Float>,
        skippedNonShapeCount: Int = 0,
        wornShapeModifiable: Boolean = true,
    ): ShapeImportDiffPreview {
        val beforeIsMale = VisualParams.isMaleAvatar(currentParams)
        val maleParamId = VisualParams.EDITABLE_SLIDERS
            .firstOrNull { it.paramIndex == VisualParams.IDX_MALE }
            ?.id ?: 80
        val importedMale = importedParams[maleParamId]
        val afterIsMale = if (importedMale != null && importedMale.isFinite()) {
            importedMale >= 0.5f
        } else {
            beforeIsMale
        }

        val grouped = LinkedHashMap<String, MutableList<ShapeSliderDiff>>()
        var totalChanged = 0
        var unchanged = 0
        val slidersByCategory = VisualParams.EDITABLE_SLIDERS.groupBy { it.category }
        val orderedCategories = buildList {
            for (cat in VisualParams.SHAPE_CATEGORIES) {
                if (cat in slidersByCategory) add(cat)
            }
            for (cat in slidersByCategory.keys) {
                if (cat !in this) add(cat)
            }
        }

        for (category in orderedCategories) {
            val specs = slidersByCategory[category].orEmpty()
            for (spec in specs) {
                val matchesAfterSex = VisualParams.matchesAvatarSex(spec, afterIsMale)
                val matchesBeforeSex = VisualParams.matchesAvatarSex(spec, beforeIsMale)
                if (!matchesAfterSex && !matchesBeforeSex) continue
                val beforeNormalized = VisualParams.readSlider(currentParams, spec)
                val beforeByte = (beforeNormalized * 255f).roundToInt().coerceIn(0, 255)
                val importedFloat = importedParams[spec.id]
                if (importedFloat == null || !importedFloat.isFinite()) {
                    if (matchesAfterSex) unchanged++
                    continue
                }
                val clampedFloat = importedFloat.coerceIn(spec.valueMin, spec.valueMax)
                val afterNormalized = VisualParams.wearableFloatToNormalized(spec, clampedFloat)
                val afterByte = (afterNormalized * 255f).roundToInt().coerceIn(0, 255)
                if (beforeByte != afterByte) {
                    grouped.getOrPut(category) { ArrayList() }.add(
                        ShapeSliderDiff(
                            spec = spec,
                            beforeNormalized = beforeNormalized,
                            afterNormalized = afterNormalized,
                            importedFloat = clampedFloat,
                        ),
                    )
                    if (matchesAfterSex) totalChanged++
                } else if (matchesAfterSex) {
                    unchanged++
                }
            }
        }

        return ShapeImportDiffPreview(
            fileName = fileName.ifBlank { "shape.xml" },
            archetypeName = archetypeName,
            importedParams = importedParams,
            changedByCategory = grouped.mapValues { (_, list) -> list.toList() },
            totalChangedCount = totalChanged,
            unchangedCount = unchanged,
            skippedNonShapeCount = skippedNonShapeCount,
            sexChanges = beforeIsMale != afterIsMale,
            beforeIsMale = beforeIsMale,
            afterIsMale = afterIsMale,
            wornShapeModifiable = wornShapeModifiable,
        )
    }

    private const val DEFAULT_GENDER_CATEGORY = "Body"

    /** Canonical category containing the avatar gender slider ([VisualParams.IDX_MALE], `id=80`). */
    fun genderCategory(): String = VisualParams.EDITABLE_SLIDERS
        .firstOrNull { it.paramIndex == VisualParams.IDX_MALE }
        ?.category ?: DEFAULT_GENDER_CATEGORY

    /**
     * Resolve the effective post-import avatar sex (`true` = Male, `false` = Female) for
     * [selectedCategories]. When [preview] changes sex but the gender category (`"Body"`) is
     * unchecked, the avatar retains [ShapeImportDiffPreview.beforeIsMale].
     */
    fun effectiveIsMale(
        preview: ShapeImportDiffPreview,
        selectedCategories: Set<String>,
    ): Boolean = if (preview.sexChanges && genderCategory() !in selectedCategories) {
        preview.beforeIsMale
    } else {
        preview.afterIsMale
    }

    /** True when applying [selectedCategories] from [preview] will change the avatar's sex. */
    fun effectiveSexChanges(
        preview: ShapeImportDiffPreview,
        selectedCategories: Set<String>,
    ): Boolean = effectiveIsMale(preview, selectedCategories) != preview.beforeIsMale

    /**
     * Return [preview]'s changed diffs filtered to sliders matching the effective post-import
     * avatar sex for [selectedCategories], omitting categories whose effective diff list is empty.
     */
    fun effectiveChangedByCategory(
        preview: ShapeImportDiffPreview,
        selectedCategories: Set<String>,
    ): Map<String, List<ShapeSliderDiff>> {
        val targetIsMale = effectiveIsMale(preview, selectedCategories)
        val filtered = LinkedHashMap<String, List<ShapeSliderDiff>>()
        for ((category, diffs) in preview.changedByCategory) {
            val matching = diffs.filter { VisualParams.matchesAvatarSex(it.spec, targetIsMale) }
            if (matching.isNotEmpty()) {
                filtered[category] = matching
            }
        }
        return filtered
    }

    /**
     * Filter [preview]'s imported parameter map down to only the changed sliders belonging to
     * [selectedCategories] that match the effective post-import avatar sex. Unchecked categories
     * and opposite-sex sliders are omitted so they stay unchanged.
     */
    fun filterImportedParamsByCategories(
        preview: ShapeImportDiffPreview,
        selectedCategories: Set<String>,
    ): Map<Int, Float> {
        if (selectedCategories.isEmpty()) return emptyMap()
        val effectiveDiffs = effectiveChangedByCategory(preview, selectedCategories)
        val filtered = LinkedHashMap<Int, Float>()
        for ((category, diffs) in effectiveDiffs) {
            if (category !in selectedCategories) continue
            for (diff in diffs) {
                filtered[diff.spec.id] = diff.importedFloat
            }
        }
        return filtered
    }

    /** Resolve the localized `@StringRes` label for a [VisualParams.SLIDER_CATEGORIES] entry. */
    @StringRes
    fun categoryLabelRes(category: String): Int = when (category) {
        "Body" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_BODY)
        "Torso" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_TORSO)
        "Legs" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_LEGS)
        "Arms" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_ARMS)
        "Head" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_HEAD)
        "Eyes" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_EYES)
        "Ears" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_EARS)
        "Nose" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_NOSE)
        "Mouth" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_MOUTH)
        "Chin" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_CHIN)
        "Extremities" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_EXTREMITIES)
        else -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_BODY)
    }

    /** Ordered proportional presets exposed in Body Shape Studio. */
    val proportionalPresets: List<BodyShapePreset> = listOf(
        BodyShapePreset(BodyShapePresetId.REALISTIC, "Realistic"),
        BodyShapePreset(BodyShapePresetId.PETITE, "Petite"),
        BodyShapePreset(BodyShapePresetId.ATHLETIC, "Athletic"),
        BodyShapePreset(BodyShapePresetId.TALL, "Tall"),
        BodyShapePreset(BodyShapePresetId.STYLIZED, "Stylized"),
    )

    /**
     * Resolve sex-aware `WearableType.SHAPE` parameter floats (keyed by canonical `avatar_lad.xml`
     * parameter ID) for [presetId] without altering avatar sex (`id=80`) or non-shape wearables.
     */
    fun presetParams(
        presetId: BodyShapePresetId,
        isMale: Boolean,
    ): Map<Int, Float> {
        val normalizedByParamId: Map<Int, Float> = when (presetId) {
            BodyShapePresetId.REALISTIC -> if (isMale) {
                mapOf(
                    33 to 0.56f, // Height (~1.80 m)
                    34 to 0.42f, // Body Thickness
                    637 to 0.08f, // Body Fat
                    36 to 0.54f, // Shoulders
                    38 to 0.50f, // Torso Length
                    678 to 0.52f, // Torso Muscles (Male)
                    685 to 0.44f, // Pectorals
                    693 to 0.60f, // Arm Length
                    756 to 0.50f, // Neck Length
                    683 to 0.48f, // Neck Thickness
                    37 to 0.48f, // Hip Width
                    692 to 0.50f, // Leg Length
                    652 to 0.52f, // Leg Muscles
                    795 to 0.34f, // Butt Size
                    682 to 0.50f, // Head Size
                )
            } else {
                mapOf(
                    33 to 0.46f, // Height (~1.72 m)
                    34 to 0.36f, // Body Thickness
                    637 to 0.06f, // Body Fat
                    36 to 0.42f, // Shoulders
                    38 to 0.49f, // Torso Length
                    649 to 0.46f, // Torso Muscles (Female)
                    693 to 0.58f, // Arm Length
                    756 to 0.50f, // Neck Length
                    683 to 0.40f, // Neck Thickness
                    37 to 0.54f, // Hip Width
                    692 to 0.50f, // Leg Length
                    652 to 0.48f, // Leg Muscles
                    795 to 0.42f, // Butt Size
                    682 to 0.48f, // Head Size
                )
            }

            BodyShapePresetId.PETITE -> if (isMale) {
                mapOf(
                    33 to 0.36f, // Height (~1.64 m)
                    34 to 0.32f, // Body Thickness
                    637 to 0.04f, // Body Fat
                    36 to 0.44f, // Shoulders
                    38 to 0.46f, // Torso Length
                    678 to 0.44f, // Torso Muscles (Male)
                    685 to 0.36f, // Pectorals
                    693 to 0.52f, // Arm Length
                    756 to 0.48f, // Neck Length
                    683 to 0.42f, // Neck Thickness
                    37 to 0.44f, // Hip Width
                    692 to 0.45f, // Leg Length
                    652 to 0.46f, // Leg Muscles
                    795 to 0.30f, // Butt Size
                    682 to 0.46f, // Head Size
                )
            } else {
                mapOf(
                    33 to 0.28f, // Height (~1.57 m)
                    34 to 0.28f, // Body Thickness
                    637 to 0.04f, // Body Fat
                    36 to 0.36f, // Shoulders
                    38 to 0.45f, // Torso Length
                    649 to 0.40f, // Torso Muscles (Female)
                    693 to 0.50f, // Arm Length
                    756 to 0.48f, // Neck Length
                    683 to 0.36f, // Neck Thickness
                    37 to 0.48f, // Hip Width
                    692 to 0.44f, // Leg Length
                    652 to 0.44f, // Leg Muscles
                    795 to 0.36f, // Butt Size
                    682 to 0.45f, // Head Size
                )
            }

            BodyShapePresetId.ATHLETIC -> if (isMale) {
                mapOf(
                    33 to 0.62f, // Height (~1.85 m)
                    34 to 0.48f, // Body Thickness
                    637 to 0.02f, // Body Fat
                    36 to 0.68f, // Shoulders
                    38 to 0.52f, // Torso Length
                    678 to 0.72f, // Torso Muscles (Male)
                    685 to 0.62f, // Pectorals
                    693 to 0.64f, // Arm Length
                    756 to 0.52f, // Neck Length
                    683 to 0.56f, // Neck Thickness
                    37 to 0.46f, // Hip Width
                    692 to 0.54f, // Leg Length
                    652 to 0.68f, // Leg Muscles
                    795 to 0.38f, // Butt Size
                    682 to 0.50f, // Head Size
                )
            } else {
                mapOf(
                    33 to 0.52f, // Height (~1.77 m)
                    34 to 0.38f, // Body Thickness
                    637 to 0.02f, // Body Fat
                    36 to 0.52f, // Shoulders
                    38 to 0.50f, // Torso Length
                    649 to 0.66f, // Torso Muscles (Female)
                    693 to 0.60f, // Arm Length
                    756 to 0.52f, // Neck Length
                    683 to 0.44f, // Neck Thickness
                    37 to 0.52f, // Hip Width
                    692 to 0.54f, // Leg Length
                    652 to 0.64f, // Leg Muscles
                    795 to 0.44f, // Butt Size
                    682 to 0.48f, // Head Size
                )
            }

            BodyShapePresetId.TALL -> if (isMale) {
                mapOf(
                    33 to 0.76f, // Height (~1.97 m)
                    34 to 0.44f, // Body Thickness
                    637 to 0.05f, // Body Fat
                    36 to 0.58f, // Shoulders
                    38 to 0.56f, // Torso Length
                    678 to 0.56f, // Torso Muscles (Male)
                    685 to 0.48f, // Pectorals
                    693 to 0.68f, // Arm Length
                    756 to 0.56f, // Neck Length
                    683 to 0.48f, // Neck Thickness
                    37 to 0.48f, // Hip Width
                    692 to 0.62f, // Leg Length
                    652 to 0.56f, // Leg Muscles
                    795 to 0.36f, // Butt Size
                    682 to 0.52f, // Head Size
                )
            } else {
                mapOf(
                    33 to 0.66f, // Height (~1.89 m)
                    34 to 0.35f, // Body Thickness
                    637 to 0.04f, // Body Fat
                    36 to 0.46f, // Shoulders
                    38 to 0.54f, // Torso Length
                    649 to 0.48f, // Torso Muscles (Female)
                    693 to 0.64f, // Arm Length
                    756 to 0.55f, // Neck Length
                    683 to 0.40f, // Neck Thickness
                    37 to 0.54f, // Hip Width
                    692 to 0.62f, // Leg Length
                    652 to 0.52f, // Leg Muscles
                    795 to 0.42f, // Butt Size
                    682 to 0.50f, // Head Size
                )
            }

            BodyShapePresetId.STYLIZED -> if (isMale) {
                mapOf(
                    33 to 0.64f, // Height (~1.88 m)
                    34 to 0.36f, // Body Thickness
                    637 to 0.00f, // Body Fat
                    36 to 0.72f, // Shoulders
                    38 to 0.48f, // Torso Length
                    678 to 0.64f, // Torso Muscles (Male)
                    685 to 0.56f, // Pectorals
                    693 to 0.68f, // Arm Length
                    756 to 0.58f, // Neck Length
                    683 to 0.42f, // Neck Thickness
                    37 to 0.40f, // Hip Width
                    692 to 0.66f, // Leg Length
                    652 to 0.54f, // Leg Muscles
                    795 to 0.34f, // Butt Size
                    682 to 0.58f, // Head Size
                )
            } else {
                mapOf(
                    33 to 0.54f, // Height (~1.80 m)
                    34 to 0.28f, // Body Thickness
                    637 to 0.00f, // Body Fat
                    36 to 0.34f, // Shoulders
                    38 to 0.44f, // Torso Length
                    649 to 0.42f, // Torso Muscles (Female)
                    693 to 0.64f, // Arm Length
                    756 to 0.58f, // Neck Length
                    683 to 0.34f, // Neck Thickness
                    37 to 0.62f, // Hip Width
                    692 to 0.68f, // Leg Length
                    652 to 0.46f, // Leg Muscles
                    795 to 0.54f, // Butt Size
                    682 to 0.58f, // Head Size
                )
            }
        }
        val out = LinkedHashMap<Int, Float>(normalizedByParamId.size)
        for ((paramId, normalized) in normalizedByParamId) {
            val spec = VisualParams.sliderFor(WearableType.SHAPE, paramId) ?: continue
            if (!VisualParams.matchesAvatarSex(spec, isMale)) continue
            val clamped = normalized.coerceIn(0f, 1f)
            out[paramId] = spec.valueMin + clamped * (spec.valueMax - spec.valueMin)
        }
        return out
    }

    /**
     * Collect saved `WearableType.SHAPE` inventory items available as Morph Blender targets.
     *
     * Excludes inventory links whose targets are unresolved, items in Trash, items without a valid
     * non-null asset UUID, and optionally [excludeItemId] (the currently worn shape).
     */
    fun savedShapeInventoryItems(
        inventory: InventoryState,
        excludeItemId: UUID? = null,
    ): List<InventoryItem> {
        val trashFolderId = inventory.trashFolderId()
        fun isInTrash(folderId: UUID): Boolean {
            if (trashFolderId == null) return false
            var current: UUID? = folderId
            var hops = 0
            while (current != null && hops < 64) {
                if (current == trashFolderId) return true
                current = inventory.folders[current]?.parentId
                hops++
            }
            return false
        }

        val seenIds = HashSet<UUID>()
        val result = ArrayList<InventoryItem>()
        for ((folderId, folderItems) in inventory.items) {
            if (isInTrash(folderId)) continue
            for (raw in folderItems) {
                val resolved = inventory.resolveItem(raw)
                if (resolved.isLink) continue
                if (excludeItemId != null && resolved.id == excludeItemId) continue
                val assetId = resolved.assetId ?: continue
                if (assetId == NULL_UUID) continue
                if (inventory.resolveWearableType(resolved) != WearableType.SHAPE) continue
                if (seenIds.add(resolved.id)) {
                    result.add(resolved)
                }
            }
        }
        result.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        return result
    }

    private val NULL_UUID: UUID = UUID(0L, 0L)
}
