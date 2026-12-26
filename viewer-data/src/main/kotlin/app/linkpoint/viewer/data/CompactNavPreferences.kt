package app.linkpoint.viewer.data

import androidx.core.content.edit

/**
 * Shared preference key storing the compact bottom-bar slot replaced by `NavDestination.GROUPS`
 * (empty string = off / default 6-item compact bottom bar).
 */
const val KEY_COMPACT_GROUPS_SLOT = "compact_groups_slot"

/**
 * Optional compact bottom-bar slot replaced by `NavDestination.GROUPS` (e.g. `"MAP"`, `"FRIENDS"`,
 * `"INVENTORY"`, `"CHAT"`), or `""` when disabled so default compact bars stay unchanged.
 */
var Prefs.compactGroupsSlot: String
    get() = sp.getString(KEY_COMPACT_GROUPS_SLOT, "") ?: ""
    set(v) = sp.edit { putString(KEY_COMPACT_GROUPS_SLOT, v.trim().uppercase()) }
