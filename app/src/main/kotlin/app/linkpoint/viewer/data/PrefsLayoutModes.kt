package app.linkpoint.viewer.data

import androidx.core.content.edit

var Prefs.inventoryLayoutMode: String
    get() = sp.getString(Prefs.KEY_INVENTORY_LAYOUT_MODE, "list") ?: "list"
    set(v) = sp.edit { putString(Prefs.KEY_INVENTORY_LAYOUT_MODE, v) }

/**
 * Returns the persisted [Prefs.KEY_INVENTORY_LAYOUT_MODE] value only when the user has explicitly
 * saved one, or `null` when unset so callers can resolve a layout-pack default.
 */
val Prefs.inventoryLayoutModeOverride: String?
    get() = if (hasPersistedKey(Prefs.KEY_INVENTORY_LAYOUT_MODE)) {
        sp.getString(Prefs.KEY_INVENTORY_LAYOUT_MODE, null)
    } else {
        null
    }

var Prefs.placesLayoutMode: String
    get() = sp.getString(Prefs.KEY_PLACES_LAYOUT_MODE, "list") ?: "list"
    set(v) = sp.edit { putString(Prefs.KEY_PLACES_LAYOUT_MODE, v) }

/**
 * Returns the persisted [Prefs.KEY_PLACES_LAYOUT_MODE] value only when the user has explicitly
 * saved one, or `null` when unset so Places can apply a layout-pack default.
 */
val Prefs.placesLayoutModeOverride: String?
    get() = if (hasPersistedKey(Prefs.KEY_PLACES_LAYOUT_MODE)) {
        sp.getString(Prefs.KEY_PLACES_LAYOUT_MODE, null)
    } else {
        null
    }
