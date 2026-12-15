package app.linkpoint.viewer.data

/**
 * Pure-Kotlin one-time migration from legacy `notify_im_group` into separate
 * `notify_private_im` and `notify_group_chat` preferences.
 *
 * Idempotent: once `notify_im_group_migrated` is written, subsequent calls are a no-op
 * and any explicit per-channel preference changes are preserved.
 */
internal fun migrateLegacyNotificationPrefs(
    contains: (String) -> Boolean,
    getBoolean: (String, Boolean) -> Boolean,
    writeAll: (Map<String, Boolean>) -> Unit,
): Boolean {
    if (contains(Prefs.KEY_NOTIFY_IM_GROUP_MIGRATED)) return false
    val updates = LinkedHashMap<String, Boolean>()
    if (contains(Prefs.KEY_NOTIFY_IM_GROUP_LEGACY)) {
        val legacyValue = getBoolean(Prefs.KEY_NOTIFY_IM_GROUP_LEGACY, true)
        if (!contains(Prefs.KEY_NOTIFY_PRIVATE_IM)) {
            updates[Prefs.KEY_NOTIFY_PRIVATE_IM] = legacyValue
        }
        if (!contains(Prefs.KEY_NOTIFY_GROUP_CHAT)) {
            updates[Prefs.KEY_NOTIFY_GROUP_CHAT] = legacyValue
        }
    }
    updates[Prefs.KEY_NOTIFY_IM_GROUP_MIGRATED] = true
    writeAll(updates)
    return true
}
