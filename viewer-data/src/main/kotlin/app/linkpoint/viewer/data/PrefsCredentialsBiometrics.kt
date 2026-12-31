package app.linkpoint.viewer.data

import app.linkpoint.core.login.AccountKey

// Saved credentials, MFA hashes, ToS acceptance, biometric confirmation, and spend guardrail preferences.

fun Prefs.mfaHash(grid: String, name: String): String = secrets.get(AccountKey.mfaStorageKey(grid, name))
fun Prefs.saveMfaHash(grid: String, name: String, hash: String) = secrets.put(AccountKey.mfaStorageKey(grid, name), hash)
fun Prefs.clearMfaHash(grid: String, name: String) {
    if (grid.isBlank() || name.isBlank()) return
    secrets.remove(AccountKey.mfaStorageKey(grid, name))
}

var Prefs.savePasswordEnabled: Boolean
    get() = sp.getBoolean("save_password", false)
    set(v) = editPrefs { putBoolean("save_password", v) }

/**
 * Per-grid Terms of Service acceptance (TPV compliance): true only after the user has
 * been shown that grid's ToS on the login screen and explicitly accepted it. Login may
 * assert `agree_to_tos` for a grid only while this is set for that grid.
 */
fun Prefs.tosAccepted(gridKey: String): Boolean = gridKey.isNotBlank() && sp.getBoolean("tos_accepted_$gridKey", false)

fun Prefs.setTosAccepted(gridKey: String, accepted: Boolean) {
    if (gridKey.isBlank()) return
    editPrefs { putBoolean("tos_accepted_$gridKey", accepted) }
}

fun Prefs.hasSavedPassword(grid: String, name: String): Boolean {
    if (grid.isBlank() || name.isBlank()) return false
    return secrets.contains(AccountKey.passwordStorageKey(grid, name))
}

fun Prefs.savedPassword(grid: String, name: String): String {
    if (grid.isBlank() || name.isBlank()) return ""
    return secrets.get(AccountKey.passwordStorageKey(grid, name))
}

fun Prefs.savePassword(grid: String, name: String, password: String) {
    if (grid.isBlank() || name.isBlank()) return
    secrets.put(AccountKey.passwordStorageKey(grid, name), password)
}

fun Prefs.clearSavedPassword(grid: String, name: String) {
    if (grid.isBlank() || name.isBlank()) return
    secrets.remove(AccountKey.passwordStorageKey(grid, name))
}

fun Prefs.clearAllSavedPasswords() = secrets.removeWithPrefix(AccountKey.PASSWORD_KEY_PREFIX)

fun Prefs.savedPasswordCount(): Int = secrets.countWithPrefix(AccountKey.PASSWORD_KEY_PREFIX)

/** Opt-in biometric/device credential confirmation before sending L$ payments. */
var Prefs.biometricPaymentConfirmEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_BIOMETRIC_PAYMENT_CONFIRM, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_BIOMETRIC_PAYMENT_CONFIRM, v) }

/** Minimum L$ transfer amount requiring biometric confirmation (0 = every L$ transfer). */
var Prefs.biometricPaymentThresholdLinden: Int
    get() = sp.getInt(Prefs.KEY_BIOMETRIC_PAYMENT_THRESHOLD, Prefs.DEFAULT_BIOMETRIC_PAYMENT_THRESHOLD_LINDEN)
        .coerceIn(Prefs.MIN_BIOMETRIC_PAYMENT_THRESHOLD_LINDEN, Prefs.MAX_BIOMETRIC_PAYMENT_THRESHOLD_LINDEN)
    set(v) = editPrefs {
        putInt(
            Prefs.KEY_BIOMETRIC_PAYMENT_THRESHOLD,
            v.coerceIn(Prefs.MIN_BIOMETRIC_PAYMENT_THRESHOLD_LINDEN, Prefs.MAX_BIOMETRIC_PAYMENT_THRESHOLD_LINDEN),
        )
    }

/** Opt-in biometric/device credential unlock before auto-filling or signing into saved accounts. */
var Prefs.biometricSavedAccountUnlockEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_BIOMETRIC_SAVED_ACCOUNT_UNLOCK, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_BIOMETRIC_SAVED_ACCOUNT_UNLOCK, v) }

/** Opt-in Android lock-task screen pinning when entering Guest Handoff Mode. */
var Prefs.guestHandoffScreenPinningEnabled: Boolean
    get() = sp.getBoolean(Prefs.KEY_GUEST_HANDOFF_SCREEN_PINNING, false)
    set(v) = editPrefs { putBoolean(Prefs.KEY_GUEST_HANDOFF_SCREEN_PINNING, v) }

/** Loads per-account L$ spend guardrail configuration for [accountKey]. */
fun Prefs.loadLindenSpendGuardrails(accountKey: String): LindenSpendGuardrailConfig {
    val clean = accountKey.trim()
    if (clean.isEmpty()) return LindenSpendGuardrailConfig()
    return LindenSpendGuardrailConfig.fromJson(
        sp.getString("${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$clean", null),
    )
}

/** Persists per-account L$ spend guardrail configuration for [accountKey]. */
fun Prefs.saveLindenSpendGuardrails(
    accountKey: String,
    config: LindenSpendGuardrailConfig,
) {
    val clean = accountKey.trim()
    if (clean.isEmpty()) return
    editPrefs {
        putString("${Prefs.KEY_LINDEN_SPEND_GUARDRAILS_V1_PREFIX}$clean", config.clamped().toJson())
    }
}
