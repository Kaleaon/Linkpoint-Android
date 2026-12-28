package app.linkpoint.viewer.data

import androidx.core.content.edit

// Primary navigation layout preferences (order, hidden destinations, compact primary slots).
// Extracted into a same-package extension file to keep Prefs.kt within its line ceiling.
// All preference keys are registered in PrefsKeyRegistry under SettingsCategory.APPEARANCE_UI.

const val KEY_NAV_LAYOUT_ORDER: String = "nav_layout_order_v1"
const val KEY_NAV_LAYOUT_HIDDEN: String = "nav_layout_hidden_v1"
const val KEY_NAV_LAYOUT_COMPACT_SLOTS: String = "nav_layout_compact_slots_v1"

/**
 * Persisted primary navigation destination order, hidden keys, and compact bar primary slot count.
 * Always normalized on both read and write so corrupt or partial disk values recover cleanly.
 */
var Prefs.navigationLayoutSettings: NavigationLayoutSettings
    get() {
        val rawOrder = NavigationLayoutSettings.decodeKeyList(sp.getString(KEY_NAV_LAYOUT_ORDER, null))
        val rawHidden = NavigationLayoutSettings.decodeKeyList(sp.getString(KEY_NAV_LAYOUT_HIDDEN, null)).toSet()
        val compactSlots = sp.getInt(
            KEY_NAV_LAYOUT_COMPACT_SLOTS,
            NavigationLayoutSettings.DEFAULT_COMPACT_PRIMARY_SLOTS,
        )
        if (rawOrder.isEmpty()) {
            val legacySlot = NavigationLayoutSettings.normalizeKey(sp.getString(KEY_COMPACT_GROUPS_SLOT, null))
                ?.takeIf { it in NavigationLayoutSettings.COMPACT_SWAPPABLE_SLOT_KEYS }
            if (legacySlot != null) {
                val migrated = NavigationLayoutSettings(
                    destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
                    hiddenDestinationKeys = rawHidden,
                    compactPrimarySlots = compactSlots,
                ).swap(legacySlot, NavigationLayoutSettings.KEY_GROUPS)
                navigationLayoutSettings = migrated
                return migrated
            }
        }
        return NavigationLayoutSettings(
            destinationOrder = rawOrder,
            hiddenDestinationKeys = rawHidden,
            compactPrimarySlots = compactSlots,
        ).normalized()
    }
    set(v) {
        val normalized = v.normalized()
        val encodedOrder = NavigationLayoutSettings.encodeKeyList(normalized.destinationOrder)
        val encodedHidden = NavigationLayoutSettings.encodeKeyList(normalized.hiddenDestinationKeys)
        sp.edit {
            putString(KEY_NAV_LAYOUT_ORDER, encodedOrder)
            if (encodedHidden.isEmpty()) {
                remove(KEY_NAV_LAYOUT_HIDDEN)
            } else {
                putString(KEY_NAV_LAYOUT_HIDDEN, encodedHidden)
            }
            putInt(KEY_NAV_LAYOUT_COMPACT_SLOTS, normalized.compactPrimarySlots)
            remove(KEY_COMPACT_GROUPS_SLOT)
        }
    }
