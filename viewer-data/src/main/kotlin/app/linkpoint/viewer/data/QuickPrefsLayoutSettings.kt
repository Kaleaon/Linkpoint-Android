package app.linkpoint.viewer.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Validated slider bounds for a pinned numeric control.
 */
data class QuickPrefsSliderBounds(
    val min: Float,
    val max: Float,
    val step: Float,
)

/**
 * Single user-pinned control inside `QuickPrefsDrawer`.
 *
 * [prefKey] must always reference a non-excluded, allowlisted [PrefsKeyRegistry] key.
 * Optional [customLabel] overrides the catalog default title; optional [customMin], [customMax],
 * and [customStep] narrow a numeric slider's range within its catalog-safe limits.
 */
data class QuickPrefsPinnedControl(
    val id: String,
    val prefKey: String,
    val customLabel: String? = null,
    val customMin: Float? = null,
    val customMax: Float? = null,
    val customStep: Float? = null,
) {
    /**
     * Resolves effective slider bounds clamped within `[defaultMin, defaultMax]`, falling back
     * safely to the catalog defaults whenever custom bounds are absent, non-finite, or inverted.
     */
    fun resolveSliderBounds(
        defaultMin: Float,
        defaultMax: Float,
        defaultStep: Float,
    ): QuickPrefsSliderBounds {
        val safeDefaultMin = if (defaultMin.isFinite()) defaultMin else 0f
        val safeDefaultMax = if (defaultMax.isFinite() && defaultMax > safeDefaultMin) {
            defaultMax
        } else {
            safeDefaultMin + 1f
        }
        val safeDefaultStep = if (defaultStep.isFinite() && defaultStep > 0f) {
            defaultStep.coerceAtMost(safeDefaultMax - safeDefaultMin)
        } else {
            1f
        }

        val candidateMin = customMin
            ?.takeIf { it.isFinite() }
            ?.coerceIn(safeDefaultMin, safeDefaultMax)
            ?: safeDefaultMin
        val candidateMax = customMax
            ?.takeIf { it.isFinite() }
            ?.coerceIn(safeDefaultMin, safeDefaultMax)
            ?: safeDefaultMax

        val (effectiveMin, effectiveMax) = if (candidateMin < candidateMax) {
            candidateMin to candidateMax
        } else {
            safeDefaultMin to safeDefaultMax
        }
        val span = effectiveMax - effectiveMin
        val effectiveStep = customStep
            ?.takeIf { it.isFinite() && it > 0f }
            ?.coerceAtMost(span)
            ?: safeDefaultStep.coerceAtMost(span)

        return QuickPrefsSliderBounds(
            min = effectiveMin,
            max = effectiveMax,
            step = effectiveStep,
        )
    }

    internal fun normalizedOrNull(validPrefKeys: Set<String>? = null): QuickPrefsPinnedControl? {
        val cleanKey = prefKey.trim()
        if (cleanKey.isEmpty()) return null
        if (PrefsKeyRegistry.isExcludedKey(cleanKey)) return null
        if (PrefsKeyRegistry.resolve(cleanKey) == null) return null
        if (validPrefKeys != null && cleanKey !in validPrefKeys) return null

        val cleanId = id.trim().ifEmpty { cleanKey }
        val cleanLabel = customLabel
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_CUSTOM_LABEL_LENGTH)

        val finiteMin = customMin?.takeIf { it.isFinite() }
        val finiteMax = customMax?.takeIf { it.isFinite() }
        val (validMin, validMax) = if (finiteMin != null && finiteMax != null && finiteMin >= finiteMax) {
            null to null
        } else {
            finiteMin to finiteMax
        }
        val validStep = customStep?.takeIf { it.isFinite() && it > 0f }

        return QuickPrefsPinnedControl(
            id = cleanId,
            prefKey = cleanKey,
            customLabel = cleanLabel,
            customMin = validMin,
            customMax = validMax,
            customStep = validStep,
        )
    }

    companion object {
        const val MAX_CUSTOM_LABEL_LENGTH: Int = 64
    }
}

/**
 * Immutable, self-normalizing layout preferences for `QuickPrefsDrawer`.
 *
 * Persists user-pinned catalog controls (order, optional custom label, and optional custom slider
 * bounds) alongside the order and visibility of the 13 built-in Quick-Prefs sections.
 */
data class QuickPrefsLayoutSettings(
    val version: Int = CURRENT_VERSION,
    val pinnedControls: List<QuickPrefsPinnedControl> = emptyList(),
    val sectionOrder: List<String> = CANONICAL_SECTION_ORDER,
    val hiddenSectionIds: Set<String> = emptySet(),
) {
    /**
     * Returns a validated copy where excluded/unregistered preference keys are dropped, duplicate
     * pinned IDs or preference keys collapse preserving first occurrence, invalid slider bounds
     * fall back safely, unknown section IDs are dropped, and missing built-in sections append in
     * canonical usage-frequency order.
     */
    fun normalized(validPrefKeys: Set<String>? = null): QuickPrefsLayoutSettings {
        val seenIds = LinkedHashSet<String>()
        val seenKeys = LinkedHashSet<String>()
        val cleanedPinned = ArrayList<QuickPrefsPinnedControl>(pinnedControls.size)
        for (raw in pinnedControls) {
            val clean = raw.normalizedOrNull(validPrefKeys) ?: continue
            if (clean.id in seenIds || clean.prefKey in seenKeys) continue
            val _ = seenIds.add(clean.id)
            val _ = seenKeys.add(clean.prefKey)
            val _ = cleanedPinned.add(clean)
            if (cleanedPinned.size >= MAX_PINNED_CONTROLS) break
        }

        val seenSections = LinkedHashSet<String>(CANONICAL_SECTION_ORDER.size)
        for (rawSection in sectionOrder) {
            val canonical = normalizeSectionId(rawSection) ?: continue
            val _ = seenSections.add(canonical)
        }
        for (canonical in CANONICAL_SECTION_ORDER) {
            val _ = seenSections.add(canonical)
        }

        val cleanedHidden = LinkedHashSet<String>()
        for (rawSection in hiddenSectionIds) {
            val canonical = normalizeSectionId(rawSection) ?: continue
            val _ = cleanedHidden.add(canonical)
        }

        return QuickPrefsLayoutSettings(
            version = CURRENT_VERSION,
            pinnedControls = cleanedPinned,
            sectionOrder = seenSections.toList(),
            hiddenSectionIds = cleanedHidden.toSet(),
        )
    }

    val isDefault: Boolean
        get() = normalized() == DEFAULT

    fun isPinned(prefKey: String): Boolean {
        val clean = prefKey.trim()
        return clean.isNotEmpty() && normalized().pinnedControls.any { it.prefKey == clean }
    }

    fun isSectionHidden(sectionId: String): Boolean {
        val canonical = normalizeSectionId(sectionId) ?: return false
        return canonical in normalized().hiddenSectionIds
    }

    fun visibleSectionOrder(): List<String> {
        val n = normalized()
        return n.sectionOrder.filter { it !in n.hiddenSectionIds }
    }

    fun pinControl(
        prefKey: String,
        customLabel: String? = null,
        customMin: Float? = null,
        customMax: Float? = null,
        customStep: Float? = null,
    ): QuickPrefsLayoutSettings {
        val n = normalized()
        val candidate = QuickPrefsPinnedControl(
            id = prefKey.trim(),
            prefKey = prefKey.trim(),
            customLabel = customLabel,
            customMin = customMin,
            customMax = customMax,
            customStep = customStep,
        ).normalizedOrNull() ?: return n
        if (n.pinnedControls.any { it.prefKey == candidate.prefKey }) return n
        return n.copy(pinnedControls = n.pinnedControls + candidate).normalized()
    }

    fun unpinControl(idOrPrefKey: String): QuickPrefsLayoutSettings {
        val n = normalized()
        val target = idOrPrefKey.trim()
        if (target.isEmpty()) return n
        val updated = n.pinnedControls.filterNot { it.id == target || it.prefKey == target }
        return n.copy(pinnedControls = updated).normalized()
    }

    fun renamePinnedControl(
        idOrPrefKey: String,
        newLabel: String?,
    ): QuickPrefsLayoutSettings {
        val n = normalized()
        val target = idOrPrefKey.trim()
        if (target.isEmpty()) return n
        val updated = n.pinnedControls.map { item ->
            if (item.id == target || item.prefKey == target) {
                item.copy(customLabel = newLabel)
            } else {
                item
            }
        }
        return n.copy(pinnedControls = updated).normalized()
    }

    fun updatePinnedControl(
        idOrPrefKey: String,
        customLabel: String?,
        customMin: Float?,
        customMax: Float?,
        customStep: Float?,
    ): QuickPrefsLayoutSettings {
        val n = normalized()
        val target = idOrPrefKey.trim()
        if (target.isEmpty()) return n
        val updated = n.pinnedControls.map { item ->
            if (item.id == target || item.prefKey == target) {
                item.copy(
                    customLabel = customLabel,
                    customMin = customMin,
                    customMax = customMax,
                    customStep = customStep,
                )
            } else {
                item
            }
        }
        return n.copy(pinnedControls = updated).normalized()
    }

    fun movePinnedUp(idOrPrefKey: String): QuickPrefsLayoutSettings {
        val n = normalized()
        val target = idOrPrefKey.trim()
        val index = n.pinnedControls.indexOfFirst { it.id == target || it.prefKey == target }
        if (index <= 0) return n
        val mutable = n.pinnedControls.toMutableList()
        val previous = mutable[index - 1]
        mutable[index - 1] = mutable[index]
        mutable[index] = previous
        return n.copy(pinnedControls = mutable).normalized()
    }

    fun movePinnedDown(idOrPrefKey: String): QuickPrefsLayoutSettings {
        val n = normalized()
        val target = idOrPrefKey.trim()
        val index = n.pinnedControls.indexOfFirst { it.id == target || it.prefKey == target }
        if (index < 0 || index >= n.pinnedControls.lastIndex) return n
        val mutable = n.pinnedControls.toMutableList()
        val next = mutable[index + 1]
        mutable[index + 1] = mutable[index]
        mutable[index] = next
        return n.copy(pinnedControls = mutable).normalized()
    }

    fun moveSectionUp(sectionId: String): QuickPrefsLayoutSettings {
        val n = normalized()
        val canonical = normalizeSectionId(sectionId) ?: return n
        val index = n.sectionOrder.indexOf(canonical)
        if (index <= 0) return n
        val mutable = n.sectionOrder.toMutableList()
        val previous = mutable[index - 1]
        mutable[index - 1] = canonical
        mutable[index] = previous
        return n.copy(sectionOrder = mutable).normalized()
    }

    fun moveSectionDown(sectionId: String): QuickPrefsLayoutSettings {
        val n = normalized()
        val canonical = normalizeSectionId(sectionId) ?: return n
        val index = n.sectionOrder.indexOf(canonical)
        if (index < 0 || index >= n.sectionOrder.lastIndex) return n
        val mutable = n.sectionOrder.toMutableList()
        val next = mutable[index + 1]
        mutable[index + 1] = canonical
        mutable[index] = next
        return n.copy(sectionOrder = mutable).normalized()
    }

    fun withSectionHidden(
        sectionId: String,
        hidden: Boolean,
    ): QuickPrefsLayoutSettings {
        val n = normalized()
        val canonical = normalizeSectionId(sectionId) ?: return n
        val updated = LinkedHashSet(n.hiddenSectionIds)
        if (hidden) {
            val _ = updated.add(canonical)
        } else {
            val _ = updated.remove(canonical)
        }
        return n.copy(hiddenSectionIds = updated).normalized()
    }

    fun toggleSectionHidden(sectionId: String): QuickPrefsLayoutSettings = withSectionHidden(sectionId, !isSectionHidden(sectionId))

    /** Serializes this normalized layout to a versioned JSON payload for SharedPreferences. */
    fun encodeJson(): String {
        val n = normalized()
        val root = buildJsonObject {
            put("version", n.version)
            put(
                "pinned",
                buildJsonArray {
                    for (item in n.pinnedControls) {
                        add(
                            buildJsonObject {
                                put("id", item.id)
                                put("prefKey", item.prefKey)
                                item.customLabel?.let { put("customLabel", it) }
                                item.customMin?.let { put("customMin", it) }
                                item.customMax?.let { put("customMax", it) }
                                item.customStep?.let { put("customStep", it) }
                            },
                        )
                    }
                },
            )
            put(
                "sectionOrder",
                buildJsonArray {
                    for (sectionId in n.sectionOrder) {
                        add(JsonPrimitive(sectionId))
                    }
                },
            )
            put(
                "hiddenSections",
                buildJsonArray {
                    for (sectionId in n.hiddenSectionIds) {
                        add(JsonPrimitive(sectionId))
                    }
                },
            )
        }
        return CODEC_JSON.encodeToString(JsonObject.serializer(), root)
    }

    companion object {
        const val CURRENT_VERSION: Int = 1
        const val MAX_PINNED_CONTROLS: Int = 32

        const val SECTION_QUICK_ROUTINES: String = "quick_routines"
        const val SECTION_POSE_STAND: String = "pose_stand"
        const val SECTION_PRIVACY: String = "privacy"
        const val SECTION_PRESENCE: String = "presence"
        const val SECTION_AUDIO: String = "audio"
        const val SECTION_SKY_LIGHTING: String = "sky_lighting"
        const val SECTION_GRAPHICS_PERF: String = "graphics_perf"
        const val SECTION_CAMERA_MOTION: String = "camera_motion"
        const val SECTION_TOUCH_INPUT: String = "touch_input"
        const val SECTION_LABELS: String = "labels"
        const val SECTION_PARCEL: String = "parcel"
        const val SECTION_BEACONS: String = "beacons"
        const val SECTION_HUD_LAYOUT: String = "hud_layout"

        /** Default usage-frequency ordering matching the 13 built-in Quick-Prefs sections. */
        val CANONICAL_SECTION_ORDER: List<String> = listOf(
            SECTION_QUICK_ROUTINES,
            SECTION_POSE_STAND,
            SECTION_PRIVACY,
            SECTION_PRESENCE,
            SECTION_AUDIO,
            SECTION_SKY_LIGHTING,
            SECTION_GRAPHICS_PERF,
            SECTION_CAMERA_MOTION,
            SECTION_TOUCH_INPUT,
            SECTION_LABELS,
            SECTION_PARCEL,
            SECTION_BEACONS,
            SECTION_HUD_LAYOUT,
        )

        private val CANONICAL_SECTION_SET: Set<String> = CANONICAL_SECTION_ORDER.toSet()

        val DEFAULT: QuickPrefsLayoutSettings = QuickPrefsLayoutSettings().normalized()

        private val CODEC_JSON: Json = Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

        fun normalizeSectionId(raw: String?): String? {
            val cleaned = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return cleaned.takeIf { it in CANONICAL_SECTION_SET }
        }

        /**
         * Decodes a persisted versioned JSON payload, recovering safely to [DEFAULT] on corrupt,
         * blank, or unsupported JSON while stripping any unknown or excluded preference keys.
         */
        fun decodeJson(raw: String?): QuickPrefsLayoutSettings {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return DEFAULT
            val root = runCatching { CODEC_JSON.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                ?: return DEFAULT
            val version = root["version"]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
                ?: CURRENT_VERSION
            if (version < 1) return DEFAULT

            val pinned = ArrayList<QuickPrefsPinnedControl>()
            val pinnedArray = root["pinned"] as? JsonArray
            if (pinnedArray != null) {
                for (element in pinnedArray) {
                    val obj = element as? JsonObject ?: continue
                    val prefKey = obj.stringField("prefKey") ?: continue
                    val id = obj.stringField("id") ?: prefKey
                    val _ = pinned.add(
                        QuickPrefsPinnedControl(
                            id = id,
                            prefKey = prefKey,
                            customLabel = obj.stringField("customLabel"),
                            customMin = obj.floatField("customMin"),
                            customMax = obj.floatField("customMax"),
                            customStep = obj.floatField("customStep"),
                        ),
                    )
                }
            }

            val order = ArrayList<String>()
            val orderArray = root["sectionOrder"] as? JsonArray
            if (orderArray != null) {
                for (element in orderArray) {
                    val value = (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                    val _ = order.add(value)
                }
            }

            val hidden = LinkedHashSet<String>()
            val hiddenArray = root["hiddenSections"] as? JsonArray
            if (hiddenArray != null) {
                for (element in hiddenArray) {
                    val value = (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                    val _ = hidden.add(value)
                }
            }

            return QuickPrefsLayoutSettings(
                version = CURRENT_VERSION,
                pinnedControls = pinned,
                sectionOrder = order,
                hiddenSectionIds = hidden,
            ).normalized()
        }

        private fun JsonObject.stringField(name: String): String? {
            val primitive = this[name] as? JsonPrimitive ?: return null
            if (!primitive.isString) return null
            return primitive.content
        }

        private fun JsonObject.floatField(name: String): Float? {
            val primitive = this[name] as? JsonPrimitive ?: return null
            if (primitive.isString) return null
            return primitive.floatOrNull?.takeIf { it.isFinite() }
        }
    }
}
