package app.linkpoint.viewer.data

import app.linkpoint.core.login.Grid

/**
 * Resolves the canonical account scope for the currently remembered login identity
 * (`<gridCacheKey>_<accountHash>`). Used as the default scope when callers access
 * per-account preference properties without passing an explicit active session scope.
 */
fun Prefs.defaultAccountScope(): String = canonicalAccountScope(
    gridKey = gridKey.ifBlank { Grid.AGNI.key },
    residentName = rememberedName.ifBlank { "resident" },
)

internal fun accountScopedStorageKey(prefix: String, accountScope: String): String = "$prefix${ChatLogStore.sanitizeKey(accountScope)}"

internal fun Prefs.readAccountScopedBoolean(
    prefix: String,
    legacyKey: String,
    accountScope: String,
    defaultValue: Boolean,
): Boolean {
    val scopedKey = accountScopedStorageKey(prefix, accountScope)
    if (sp.contains(scopedKey)) {
        return sp.getBoolean(scopedKey, defaultValue)
    }
    if (sp.contains(legacyKey)) {
        val legacyValue = sp.getBoolean(legacyKey, defaultValue)
        editPrefs {
            putBoolean(scopedKey, legacyValue)
            remove(legacyKey)
        }
        return legacyValue
    }
    return defaultValue
}

internal fun Prefs.writeAccountScopedBoolean(
    prefix: String,
    legacyKey: String,
    accountScope: String,
    value: Boolean,
) {
    val scopedKey = accountScopedStorageKey(prefix, accountScope)
    editPrefs {
        putBoolean(scopedKey, value)
        if (sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}

internal fun Prefs.readAccountScopedInt(
    prefix: String,
    legacyKey: String,
    accountScope: String,
    defaultValue: Int,
): Int {
    val scopedKey = accountScopedStorageKey(prefix, accountScope)
    if (sp.contains(scopedKey)) {
        return sp.getInt(scopedKey, defaultValue)
    }
    if (sp.contains(legacyKey)) {
        val legacyValue = sp.getInt(legacyKey, defaultValue)
        editPrefs {
            putInt(scopedKey, legacyValue)
            remove(legacyKey)
        }
        return legacyValue
    }
    return defaultValue
}

internal fun Prefs.writeAccountScopedInt(
    prefix: String,
    legacyKey: String,
    accountScope: String,
    value: Int,
) {
    val scopedKey = accountScopedStorageKey(prefix, accountScope)
    editPrefs {
        putInt(scopedKey, value)
        if (sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}

internal fun Prefs.readAccountScopedString(
    prefix: String,
    legacyKey: String,
    accountScope: String,
    defaultValue: String? = null,
): String? {
    val scopedKey = accountScopedStorageKey(prefix, accountScope)
    if (sp.contains(scopedKey)) {
        return sp.getString(scopedKey, defaultValue)
    }
    if (sp.contains(legacyKey)) {
        val legacyValue = sp.getString(legacyKey, defaultValue)
        editPrefs {
            if (legacyValue == null) {
                remove(scopedKey)
            } else {
                putString(scopedKey, legacyValue)
            }
            remove(legacyKey)
        }
        return legacyValue
    }
    return defaultValue
}

internal fun Prefs.writeAccountScopedString(
    prefix: String,
    legacyKey: String,
    accountScope: String,
    value: String?,
) {
    val scopedKey = accountScopedStorageKey(prefix, accountScope)
    editPrefs {
        if (value == null) {
            remove(scopedKey)
        } else {
            putString(scopedKey, value)
        }
        if (sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}
