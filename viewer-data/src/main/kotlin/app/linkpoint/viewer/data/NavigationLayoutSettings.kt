package app.linkpoint.viewer.data

/**
 * Workflow presets for primary navigation destination ordering and compact bar slots.
 */
enum class NavigationLayoutPreset(
    val key: String,
    val destinationOrder: List<String>,
    val hiddenDestinationKeys: Set<String> = emptySet(),
    val compactPrimarySlots: Int = NavigationLayoutSettings.DEFAULT_COMPACT_PRIMARY_SLOTS,
) {
    DEFAULT(
        key = "default",
        destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
    ),
    SOCIAL(
        key = "social",
        destinationOrder = listOf(
            NavigationLayoutSettings.KEY_CHAT,
            NavigationLayoutSettings.KEY_FRIENDS,
            NavigationLayoutSettings.KEY_GROUPS,
            NavigationLayoutSettings.KEY_WORLD,
            NavigationLayoutSettings.KEY_MAP,
            NavigationLayoutSettings.KEY_MORE,
            NavigationLayoutSettings.KEY_OUTFITS,
            NavigationLayoutSettings.KEY_INVENTORY,
            NavigationLayoutSettings.KEY_PARCEL,
            NavigationLayoutSettings.KEY_OBJECTS,
            NavigationLayoutSettings.KEY_TRANSACTIONS,
            NavigationLayoutSettings.KEY_MUTE_LIST,
        ),
    ),
    BUILDER(
        key = "builder",
        destinationOrder = listOf(
            NavigationLayoutSettings.KEY_WORLD,
            NavigationLayoutSettings.KEY_INVENTORY,
            NavigationLayoutSettings.KEY_OBJECTS,
            NavigationLayoutSettings.KEY_PARCEL,
            NavigationLayoutSettings.KEY_CHAT,
            NavigationLayoutSettings.KEY_MORE,
            NavigationLayoutSettings.KEY_MAP,
            NavigationLayoutSettings.KEY_OUTFITS,
            NavigationLayoutSettings.KEY_FRIENDS,
            NavigationLayoutSettings.KEY_GROUPS,
            NavigationLayoutSettings.KEY_TRANSACTIONS,
            NavigationLayoutSettings.KEY_MUTE_LIST,
        ),
    ),
    EXPLORER(
        key = "explorer",
        destinationOrder = listOf(
            NavigationLayoutSettings.KEY_WORLD,
            NavigationLayoutSettings.KEY_MAP,
            NavigationLayoutSettings.KEY_CHAT,
            NavigationLayoutSettings.KEY_INVENTORY,
            NavigationLayoutSettings.KEY_FRIENDS,
            NavigationLayoutSettings.KEY_MORE,
            NavigationLayoutSettings.KEY_GROUPS,
            NavigationLayoutSettings.KEY_PARCEL,
            NavigationLayoutSettings.KEY_OUTFITS,
            NavigationLayoutSettings.KEY_OBJECTS,
            NavigationLayoutSettings.KEY_TRANSACTIONS,
            NavigationLayoutSettings.KEY_MUTE_LIST,
        ),
    ),
    ;

    fun toSettings(): NavigationLayoutSettings = NavigationLayoutSettings(
        destinationOrder = destinationOrder,
        hiddenDestinationKeys = hiddenDestinationKeys,
        compactPrimarySlots = compactPrimarySlots,
    ).normalized()

    companion object {
        fun fromKey(raw: String?): NavigationLayoutPreset? = entries.firstOrNull {
            it.key.equals(raw?.trim(), ignoreCase = true) ||
                it.name.equals(raw?.trim(), ignoreCase = true)
        }
    }
}

/**
 * Immutable, self-normalizing primary navigation layout preferences.
 *
 * Stores the 13 canonical destination keys aligned with `NavDestination` in `NavigationModel.kt`,
 * optional hidden destination keys, and the compact primary bar slot count. Protected recovery
 * destinations ([KEY_WORLD] and [KEY_MORE], which hosts Settings) are always kept visible and
 * reachable across compact and wide form factors.
 */
data class NavigationLayoutSettings(
    val destinationOrder: List<String> = CANONICAL_DESTINATION_ORDER,
    val hiddenDestinationKeys: Set<String> = emptySet(),
    val compactPrimarySlots: Int = DEFAULT_COMPACT_PRIMARY_SLOTS,
) {
    /**
     * Returns a validated copy where unknown keys are dropped, duplicates collapse preserving
     * first occurrence, missing canonical destinations append in canonical order, protected
     * recovery destinations ([KEY_WORLD] and [KEY_MORE]) are never hidden, and
     * [compactPrimarySlots] is clamped to [MIN_COMPACT_PRIMARY_SLOTS]..[MAX_COMPACT_PRIMARY_SLOTS].
     */
    fun normalized(): NavigationLayoutSettings {
        val seen = LinkedHashSet<String>(CANONICAL_DESTINATION_ORDER.size)
        for (rawKey in destinationOrder) {
            val canonical = normalizeKey(rawKey) ?: continue
            val _ = seen.add(canonical)
        }
        for (canonical in CANONICAL_DESTINATION_ORDER) {
            val _ = seen.add(canonical)
        }
        val cleanedHidden = LinkedHashSet<String>()
        for (rawKey in hiddenDestinationKeys) {
            val canonical = normalizeKey(rawKey) ?: continue
            if (canonical !in PROTECTED_DESTINATION_KEYS) {
                val _ = cleanedHidden.add(canonical)
            }
        }
        return NavigationLayoutSettings(
            destinationOrder = seen.toList(),
            hiddenDestinationKeys = cleanedHidden.toSet(),
            compactPrimarySlots = compactPrimarySlots.coerceIn(
                MIN_COMPACT_PRIMARY_SLOTS,
                MAX_COMPACT_PRIMARY_SLOTS,
            ),
        )
    }

    val isDefault: Boolean
        get() = normalized() == DEFAULT

    fun isHidden(key: String): Boolean {
        val canonical = normalizeKey(key) ?: return false
        if (canonical in PROTECTED_DESTINATION_KEYS) return false
        return canonical in normalized().hiddenDestinationKeys
    }

    fun canHide(key: String): Boolean {
        val canonical = normalizeKey(key) ?: return false
        return canonical !in PROTECTED_DESTINATION_KEYS
    }

    /** Returns all non-hidden destination keys in configured display order. */
    fun visibleDestinationOrder(): List<String> {
        val n = normalized()
        return n.destinationOrder.filter { it !in n.hiddenDestinationKeys }
    }

    /**
     * Returns the wide navigation-rail destination slice of size up to [WIDE_PRIMARY_SLOTS],
     * guaranteeing that protected recovery destinations ([KEY_WORLD] and [KEY_MORE]) remain
     * reachable while preserving their relative [destinationOrder] even when moved later in
     * [destinationOrder].
     */
    fun wideDestinationOrder(): List<String> = sliceDestinationOrder(WIDE_PRIMARY_SLOTS)

    /**
     * Returns the compact bottom-bar destination slice of size up to [compactPrimarySlots],
     * guaranteeing that protected recovery destinations ([KEY_WORLD] and [KEY_MORE]) remain
     * reachable while preserving their relative [destinationOrder] even when moved later in
     * [destinationOrder].
     */
    fun compactDestinationOrder(): List<String> = sliceDestinationOrder(normalized().compactPrimarySlots)

    private fun sliceDestinationOrder(maxSlots: Int): List<String> {
        val visible = visibleDestinationOrder()
        if (visible.size <= maxSlots) return visible
        val selected = visible.take(maxSlots).toMutableList()
        val missingProtected = PROTECTED_RECOVERY_ORDER.filter { it !in selected }
        if (missingProtected.isEmpty()) return selected
        repeat(missingProtected.size) {
            val dropIndex = selected.indexOfLast { it !in PROTECTED_DESTINATION_KEYS }
            if (dropIndex >= 0) {
                val _ = selected.removeAt(dropIndex)
            }
        }
        val selectedSet = (selected + missingProtected).toHashSet()
        return visible.filter { it in selectedSet }
    }

    /** Moves [key] one slot earlier in [destinationOrder], returning a normalized copy. */
    fun moveUp(key: String): NavigationLayoutSettings {
        val n = normalized()
        val canonical = normalizeKey(key) ?: return n
        val index = n.destinationOrder.indexOf(canonical)
        if (index <= 0) return n
        val mutable = n.destinationOrder.toMutableList()
        val previous = mutable[index - 1]
        mutable[index - 1] = canonical
        mutable[index] = previous
        return n.copy(destinationOrder = mutable).normalized()
    }

    /** Moves [key] one slot later in [destinationOrder], returning a normalized copy. */
    fun moveDown(key: String): NavigationLayoutSettings {
        val n = normalized()
        val canonical = normalizeKey(key) ?: return n
        val index = n.destinationOrder.indexOf(canonical)
        if (index < 0 || index >= n.destinationOrder.lastIndex) return n
        val mutable = n.destinationOrder.toMutableList()
        val next = mutable[index + 1]
        mutable[index + 1] = canonical
        mutable[index] = next
        return n.copy(destinationOrder = mutable).normalized()
    }

    /** Swaps the positions of [firstKey] and [secondKey] in [destinationOrder]. */
    fun swap(
        firstKey: String,
        secondKey: String,
    ): NavigationLayoutSettings {
        val n = normalized()
        val first = normalizeKey(firstKey) ?: return n
        val second = normalizeKey(secondKey) ?: return n
        if (first == second) return n
        val firstIdx = n.destinationOrder.indexOf(first)
        val secondIdx = n.destinationOrder.indexOf(second)
        if (firstIdx < 0 || secondIdx < 0) return n
        val mutable = n.destinationOrder.toMutableList()
        mutable[firstIdx] = second
        mutable[secondIdx] = first
        return n.copy(destinationOrder = mutable).normalized()
    }

    /** Sets whether [key] is hidden (no-op for protected recovery destinations). */
    fun withHidden(
        key: String,
        hidden: Boolean,
    ): NavigationLayoutSettings {
        val n = normalized()
        val canonical = normalizeKey(key) ?: return n
        if (canonical in PROTECTED_DESTINATION_KEYS) return n
        val updated = LinkedHashSet(n.hiddenDestinationKeys)
        if (hidden) {
            val _ = updated.add(canonical)
        } else {
            val _ = updated.remove(canonical)
        }
        return n.copy(hiddenDestinationKeys = updated).normalized()
    }

    /** Toggles visibility for [key] (no-op for protected recovery destinations). */
    fun toggleHidden(key: String): NavigationLayoutSettings = withHidden(key, !isHidden(key))

    /** Updates [compactPrimarySlots], clamped to valid bounds. */
    fun withCompactPrimarySlots(slots: Int): NavigationLayoutSettings = normalized().copy(
        compactPrimarySlots = slots,
    ).normalized()

    /** Applies [preset], replacing destination order, hidden set, and compact primary slots. */
    fun withPreset(preset: NavigationLayoutPreset): NavigationLayoutSettings = preset.toSettings()

    /**
     * Returns the effective normalized layout after applying an optional legacy
     * [compactGroupsSlot] override. When this layout is still at [DEFAULT] and
     * [compactGroupsSlot] resolves to a swappable slot in [COMPACT_SWAPPABLE_SLOT_KEYS],
     * [KEY_GROUPS] is swapped into that slot; otherwise returns [normalized].
     */
    fun withLegacyCompactGroupsSlot(compactGroupsSlot: String?): NavigationLayoutSettings {
        val n = normalized()
        if (!n.isDefault || compactGroupsSlot.isNullOrBlank()) return n
        val legacySlot = normalizeKey(compactGroupsSlot)
            ?.takeIf { it in COMPACT_SWAPPABLE_SLOT_KEYS }
            ?: return n
        return n.swap(legacySlot, KEY_GROUPS)
    }

    /** Returns the matching [NavigationLayoutPreset], or `null` when custom edits are active. */
    fun matchingPreset(): NavigationLayoutPreset? {
        val n = normalized()
        return NavigationLayoutPreset.entries.firstOrNull { it.toSettings() == n }
    }

    companion object {
        const val KEY_CHAT = "chat"
        const val KEY_FRIENDS = "friends"
        const val KEY_RADAR = "radar"
        const val KEY_GROUPS = "groups"
        const val KEY_MAP = "map"
        const val KEY_WORLD = "world"
        const val KEY_INVENTORY = "inventory"
        const val KEY_OUTFITS = "outfits"
        const val KEY_OBJECTS = "objects"
        const val KEY_PARCEL = "parcel"
        const val KEY_TRANSACTIONS = "transactions"
        const val KEY_MUTE_LIST = "mute_list"
        const val KEY_MORE = "more"

        const val WIDE_PRIMARY_SLOTS = 5
        const val MIN_COMPACT_PRIMARY_SLOTS = 4
        const val DEFAULT_COMPACT_PRIMARY_SLOTS = 5
        const val MAX_COMPACT_PRIMARY_SLOTS = 6

        /**
         * Canonical 12-destination order aligned with `NavDestination.ALL_ITEMS` and the 5-slot
         * `NavDestination.COMPACT_ITEMS` / `NavDestination.PRIMARY_ITEMS`
         * (`[chat, friends, map, world, more]`) in
         * `viewer-ui-state/src/main/kotlin/app/linkpoint/viewer/ui/NavigationModel.kt`.
         */
        val CANONICAL_DESTINATION_ORDER: List<String> = listOf(
            KEY_CHAT,
            KEY_FRIENDS,
            KEY_MAP,
            KEY_WORLD,
            KEY_INVENTORY,
            KEY_GROUPS,
            KEY_OUTFITS,
            KEY_OBJECTS,
            KEY_PARCEL,
            KEY_TRANSACTIONS,
            KEY_MUTE_LIST,
            KEY_MORE,
        )

        /** Compact bar slots that legacy `KEY_COMPACT_GROUPS_SLOT` could swap with [KEY_GROUPS]. */
        val COMPACT_SWAPPABLE_SLOT_KEYS: Set<String> = setOf(
            KEY_CHAT,
            KEY_FRIENDS,
            KEY_MAP,
            KEY_INVENTORY,
        )

        /**
         * Protected recovery destinations that cannot be hidden:
         * - [KEY_WORLD]: 3D World viewport recovery.
         * - [KEY_MORE]: Overflow hub hosting Settings recovery.
         */
        val PROTECTED_DESTINATION_KEYS: Set<String> = setOf(
            KEY_WORLD,
            KEY_MORE,
        )

        private val PROTECTED_RECOVERY_ORDER: List<String> = listOf(
            KEY_WORLD,
            KEY_MORE,
        )

        private val CANONICAL_KEY_SET: Set<String> = CANONICAL_DESTINATION_ORDER.toSet()

        val DEFAULT: NavigationLayoutSettings = NavigationLayoutSettings().normalized()

        fun isProtectedDestination(key: String): Boolean {
            val canonical = normalizeKey(key) ?: return false
            return canonical in PROTECTED_DESTINATION_KEYS
        }

        /** Normalizes a raw destination key or legacy alias into one of the 13 canonical keys. */
        fun normalizeKey(raw: String?): String? {
            val trimmed = raw?.trim()?.lowercase() ?: return null
            if (trimmed.isEmpty()) return null
            return when (trimmed) {
                "people", "friends" -> KEY_FRIENDS
                "groups" -> KEY_GROUPS
                "blocked", "muted", "mute_list" -> KEY_MUTE_LIST
                "area_search", "objects" -> KEY_OBJECTS
                "l$", "wallet", "transactions" -> KEY_TRANSACTIONS
                "settings", "more" -> KEY_MORE
                else -> trimmed.takeIf { it in CANONICAL_KEY_SET }
            }
        }

        fun encodeKeyList(keys: Collection<String>): String = keys.mapNotNull { normalizeKey(it) }
            .distinct()
            .joinToString(separator = ",")

        fun decodeKeyList(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            val decoded = LinkedHashSet<String>()
            for (token in raw.split(',')) {
                val canonical = normalizeKey(token) ?: continue
                val _ = decoded.add(canonical)
            }
            return decoded.toList()
        }
    }
}
