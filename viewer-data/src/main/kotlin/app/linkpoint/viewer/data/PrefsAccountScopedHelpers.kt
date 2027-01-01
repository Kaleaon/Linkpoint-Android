package app.linkpoint.viewer.data

import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid

internal const val SYNTHETIC_RESIDENT_NAME: String = "resident"

/**
 * Resolves the canonical account scope for the currently remembered login identity
 * (`<gridCacheKey>_<accountHash>`). Used as the default scope when callers access
 * per-account preference properties without passing an explicit active session scope.
 */
fun Prefs.defaultAccountScope(): String = canonicalAccountScope(
    gridKey = gridKey.ifBlank { Grid.AGNI.key },
    residentName = rememberedName.ifBlank { SYNTHETIC_RESIDENT_NAME },
)

/**
 * Returns `true` when [accountScope] represents a synthetic pre-login fallback identity
 * (blank scope, bare `"resident"`, or `<gridCacheKey>_<AccountKey.of(gridCacheKey, "resident")>`)
 * rather than a real authenticated or remembered account.
 *
 * Destructive one-time migration of legacy global/grid keys must never run against a synthetic
 * scope so upgrading users with Remember me disabled retain their legacy settings until login
 * resolves their real account.
 */
fun isSyntheticAccountScope(accountScope: String): Boolean {
    val cleanScope = accountScope.trim()
    if (cleanScope.isEmpty() || cleanScope.equals(SYNTHETIC_RESIDENT_NAME, ignoreCase = true)) {
        return true
    }
    val separatorIndex = cleanScope.lastIndexOf('_')
    if (separatorIndex > 0 && separatorIndex < cleanScope.lastIndex) {
        val gridCacheKey = cleanScope.substring(0, separatorIndex)
        val accountHash = cleanScope.substring(separatorIndex + 1)
        if (accountHash.equals(AccountKey.of(gridCacheKey, SYNTHETIC_RESIDENT_NAME), ignoreCase = true)) {
            return true
        }
    }
    return false
}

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
        if (!isSyntheticAccountScope(accountScope)) {
            editPrefs {
                putBoolean(scopedKey, legacyValue)
                remove(legacyKey)
            }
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
    val allowLegacyCleanup = !isSyntheticAccountScope(accountScope)
    editPrefs {
        putBoolean(scopedKey, value)
        if (allowLegacyCleanup && sp.contains(legacyKey)) {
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
        if (!isSyntheticAccountScope(accountScope)) {
            editPrefs {
                putInt(scopedKey, legacyValue)
                remove(legacyKey)
            }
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
    val allowLegacyCleanup = !isSyntheticAccountScope(accountScope)
    editPrefs {
        putInt(scopedKey, value)
        if (allowLegacyCleanup && sp.contains(legacyKey)) {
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
        if (!isSyntheticAccountScope(accountScope)) {
            editPrefs {
                if (legacyValue == null) {
                    remove(scopedKey)
                } else {
                    putString(scopedKey, legacyValue)
                }
                remove(legacyKey)
            }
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
    val allowLegacyCleanup = !isSyntheticAccountScope(accountScope)
    editPrefs {
        if (value == null) {
            remove(scopedKey)
        } else {
            putString(scopedKey, value)
        }
        if (allowLegacyCleanup && sp.contains(legacyKey)) {
            remove(legacyKey)
        }
    }
}
