package app.linkpoint.viewer.data

import android.content.SharedPreferences
import androidx.core.content.edit
import app.linkpoint.core.chat.SupportedTranslationLanguages
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale

/**
 * Read-only view of a single allowlisted preference key for the Debug Settings screen.
 *
 * When [storedValue] is `null`, no override is persisted in SharedPreferences and the viewer
 * falls back to its built-in default (`"—"` is shown in the UI per FAKE_DATA_POLICY).
 */
data class DebugSettingEntry(
    val key: String,
    val category: SettingsCategory,
    val valueType: PrefValueType,
    val storedValue: TypedPrefValue?,
    val isDynamic: Boolean = false,
) {
    val isModified: Boolean
        get() = storedValue != null

    fun displayValue(): String = when (val value = storedValue) {
        null -> "—"
        is TypedPrefValue.StringVal -> value.value
        is TypedPrefValue.BooleanVal -> value.value.toString()
        is TypedPrefValue.IntVal -> value.value.toString()
        is TypedPrefValue.LongVal -> value.value.toString()
        is TypedPrefValue.FloatVal -> value.value.toString()
    }
}

/** Single-key in-memory snapshot captured prior to a Debug Settings edit or reset for Undo. */
data class DebugSettingRollback(
    val key: String,
    val category: SettingsCategory,
    val valueType: PrefValueType,
    val previousValue: TypedPrefValue?,
)

/** Fail-closed error codes returned by Debug Settings parsing, write, and reset operations. */
enum class DebugSettingWriteError {
    FORBIDDEN_OR_UNKNOWN_KEY,
    TYPE_MISMATCH,
    INVALID_NUMBER,
    NON_FINITE_FLOAT,
    DISALLOWED_BUG_ENDPOINT,
    INVALID_LOCALE,
    INVALID_TRANSLATION_LANGUAGE,
}

/** Result of parsing user text into a [TypedPrefValue] for a given [PrefValueType]. */
sealed class DebugSettingParseResult {
    data class Success(val value: TypedPrefValue) : DebugSettingParseResult()

    data class Failure(
        val error: DebugSettingWriteError,
        val detail: String,
    ) : DebugSettingParseResult()
}

/** Result of writing a single preference key via Debug Settings. */
sealed class DebugSettingWriteResult {
    data class Success(
        val key: String,
        val category: SettingsCategory,
        val valueType: PrefValueType,
        val appliedValue: TypedPrefValue,
        val rollback: DebugSettingRollback,
    ) : DebugSettingWriteResult()

    data class Failure(
        val error: DebugSettingWriteError,
        val detail: String,
    ) : DebugSettingWriteResult()
}

/** Result of resetting a single preference key to its default via Debug Settings. */
sealed class DebugSettingResetResult {
    data class Success(
        val key: String,
        val category: SettingsCategory,
        val valueType: PrefValueType,
        val rollback: DebugSettingRollback,
    ) : DebugSettingResetResult()

    data class Failure(
        val error: DebugSettingWriteError,
        val detail: String,
    ) : DebugSettingResetResult()
}

/** Strict type-aware parser for Debug Settings text input controls. */
object DebugSettingValueParser {
    private val NON_FINITE_FLOAT_LITERALS = setOf(
        "nan",
        "+nan",
        "-nan",
        "infinity",
        "+infinity",
        "-infinity",
    )

    fun parse(
        rawText: String,
        expectedType: PrefValueType,
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): DebugSettingParseResult = when (expectedType) {
        PrefValueType.STRING -> DebugSettingParseResult.Success(TypedPrefValue.StringVal(rawText))

        PrefValueType.BOOLEAN -> when (rawText.trim().lowercase()) {
            "true" -> DebugSettingParseResult.Success(TypedPrefValue.BooleanVal(true))

            "false" -> DebugSettingParseResult.Success(TypedPrefValue.BooleanVal(false))

            else -> DebugSettingParseResult.Failure(
                error = DebugSettingWriteError.TYPE_MISMATCH,
                detail = "Expected 'true' or 'false'",
            )
        }

        PrefValueType.INT -> {
            val parsed = rawText.trim().toIntOrNull()
            if (parsed != null) {
                DebugSettingParseResult.Success(TypedPrefValue.IntVal(parsed))
            } else {
                DebugSettingParseResult.Failure(
                    error = DebugSettingWriteError.INVALID_NUMBER,
                    detail = "Enter a valid 32-bit integer",
                )
            }
        }

        PrefValueType.LONG -> {
            val parsed = rawText.trim().toLongOrNull()
            if (parsed != null) {
                DebugSettingParseResult.Success(TypedPrefValue.LongVal(parsed))
            } else {
                DebugSettingParseResult.Failure(
                    error = DebugSettingWriteError.INVALID_NUMBER,
                    detail = "Enter a valid 64-bit integer",
                )
            }
        }

        PrefValueType.FLOAT -> {
            val trimmed = rawText.trim()
            if (trimmed.lowercase(Locale.ROOT) in NON_FINITE_FLOAT_LITERALS) {
                DebugSettingParseResult.Failure(
                    error = DebugSettingWriteError.NON_FINITE_FLOAT,
                    detail = "NaN and Infinity values are not allowed",
                )
            } else {
                val parsedDouble = LocaleFormatters.parseDecimalDouble(trimmed, locale)
                val parsedFloat = parsedDouble?.toFloat()
                when {
                    parsedFloat == null -> DebugSettingParseResult.Failure(
                        error = DebugSettingWriteError.INVALID_NUMBER,
                        detail = "Enter a valid decimal number",
                    )

                    !parsedFloat.isFinite() -> DebugSettingParseResult.Failure(
                        error = DebugSettingWriteError.NON_FINITE_FLOAT,
                        detail = "NaN and Infinity values are not allowed",
                    )

                    else -> DebugSettingParseResult.Success(TypedPrefValue.FloatVal(parsedFloat))
                }
            }
        }
    }
}

private val EXACT_ALLOWLIST_KEY_SET: Set<String> = PrefsKeyRegistry.EXACT_KEYS.mapTo(HashSet()) { it.key }

/**
 * Lists all allowlisted fixed keys from [PrefsKeyRegistry.EXACT_KEYS] and all currently stored
 * allowlisted dynamic keys matching [PrefsKeyRegistry.PREFIX_KEYS], sorted by key name.
 *
 * Strictly fail-closed: keys failing [PrefsKeyRegistry.resolve] or matching
 * [PrefsKeyRegistry.isExcludedKey] are never returned.
 */
fun Prefs.inspectDebugSettings(): List<DebugSettingEntry> {
    val allEntries = sp.all
    val entries = ArrayList<DebugSettingEntry>(PrefsKeyRegistry.EXACT_KEYS.size + 16)
    val seenKeys = HashSet<String>(PrefsKeyRegistry.EXACT_KEYS.size + 16)

    for (spec in PrefsKeyRegistry.EXACT_KEYS) {
        if (PrefsKeyRegistry.isExcludedKey(spec.key)) continue
        val resolved = PrefsKeyRegistry.resolve(spec.key) ?: continue
        seenKeys += resolved.key
        entries += DebugSettingEntry(
            key = resolved.key,
            category = resolved.category,
            valueType = resolved.valueType,
            storedValue = readStoredDebugValue(resolved, allEntries),
            isDynamic = false,
        )
    }

    for ((storedKey, rawValue) in allEntries) {
        if (storedKey in seenKeys || PrefsKeyRegistry.isExcludedKey(storedKey)) continue
        val resolved = PrefsKeyRegistry.resolve(storedKey) ?: continue
        seenKeys += resolved.key
        entries += DebugSettingEntry(
            key = resolved.key,
            category = resolved.category,
            valueType = resolved.valueType,
            storedValue = TypedPrefValue.fromRaw(rawValue, resolved.valueType),
            isDynamic = true,
        )
    }

    entries.sortBy { it.key }
    return entries
}

/**
 * Inspects a single allowlisted preference [key]. Returns `null` if [key] is excluded or unknown.
 */
fun Prefs.inspectDebugSetting(key: String): DebugSettingEntry? {
    if (PrefsKeyRegistry.isExcludedKey(key)) return null
    val resolved = PrefsKeyRegistry.resolve(key) ?: return null
    val allEntries = sp.all
    return DebugSettingEntry(
        key = resolved.key,
        category = resolved.category,
        valueType = resolved.valueType,
        storedValue = readStoredDebugValue(resolved, allEntries),
        isDynamic = resolved.key !in EXACT_ALLOWLIST_KEY_SET,
    )
}

/**
 * Writes a single validated [value] to [key] in SharedPreferences (routing `app_language_tag`
 * through [Prefs.localeSp] when separate from [Prefs.sp]) and returns a [DebugSettingRollback]
 * snapshot on success.
 *
 * Strictly fail-closed: rejects excluded/unknown keys, type mismatches, non-finite floats,
 * disallowed `bug_upload_endpoint` values, and invalid locale or translation language codes
 * before any write occurs.
 */
fun Prefs.writeDebugSetting(
    key: String,
    value: TypedPrefValue,
    syncActiveGridCacheKey: Boolean = true,
    commit: Boolean = false,
): DebugSettingWriteResult {
    if (PrefsKeyRegistry.isExcludedKey(key)) {
        return DebugSettingWriteResult.Failure(
            error = DebugSettingWriteError.FORBIDDEN_OR_UNKNOWN_KEY,
            detail = "Key '$key' is excluded from Debug Settings",
        )
    }
    val resolved = PrefsKeyRegistry.resolve(key)
        ?: return DebugSettingWriteResult.Failure(
            error = DebugSettingWriteError.FORBIDDEN_OR_UNKNOWN_KEY,
            detail = "Key '$key' is not in PrefsKeyRegistry",
        )
    if (value.type != resolved.valueType) {
        return DebugSettingWriteResult.Failure(
            error = DebugSettingWriteError.TYPE_MISMATCH,
            detail = "Key '$key' expects ${resolved.valueType.wireName}, got ${value.type.wireName}",
        )
    }
    if (value is TypedPrefValue.FloatVal && !value.value.isFinite()) {
        return DebugSettingWriteResult.Failure(
            error = DebugSettingWriteError.NON_FINITE_FLOAT,
            detail = "Key '$key' cannot store NaN or Infinity",
        )
    }

    var normalizedValue = value
    if (key == Prefs.KEY_BUG_UPLOAD_ENDPOINT) {
        val rawEndpoint = (value as TypedPrefValue.StringVal).value.trim()
        if (
            rawEndpoint.isNotEmpty() &&
            !ViewerDataHostBridge.isValidBugReportEndpoint(rawEndpoint, EndpointPolicy.PUBLIC_ONLY)
        ) {
            return DebugSettingWriteResult.Failure(
                error = DebugSettingWriteError.DISALLOWED_BUG_ENDPOINT,
                detail = "Disallowed bug_upload_endpoint under public-only policy",
            )
        }
        normalizedValue = TypedPrefValue.StringVal(rawEndpoint)
    } else if (key == Prefs.KEY_APP_LANGUAGE_TAG || key == Prefs.KEY_APP_LOCALE_TAGS) {
        val rawLocale = (value as TypedPrefValue.StringVal).value.trim()
        if (rawLocale.isEmpty()) {
            normalizedValue = TypedPrefValue.StringVal("")
        } else {
            val canonicalTag = ViewerDataHostBridge.normalizeStoredLanguageTag(rawLocale)
            if (canonicalTag.isEmpty()) {
                return DebugSettingWriteResult.Failure(
                    error = DebugSettingWriteError.INVALID_LOCALE,
                    detail = "Unsupported or invalid locale tag '$rawLocale'",
                )
            }
            normalizedValue = TypedPrefValue.StringVal(canonicalTag)
        }
    } else if (key == Prefs.KEY_CHAT_TRANSLATION_TARGET_LANG) {
        val rawLang = (value as TypedPrefValue.StringVal).value.trim()
        if (rawLang.isEmpty()) {
            normalizedValue = TypedPrefValue.StringVal("")
        } else {
            val normalizedLang = SupportedTranslationLanguages.normalizeCode(rawLang)
                ?: return DebugSettingWriteResult.Failure(
                    error = DebugSettingWriteError.INVALID_TRANSLATION_LANGUAGE,
                    detail = "Unsupported translation language '$rawLang'",
                )
            normalizedValue = TypedPrefValue.StringVal(normalizedLang)
        }
    }

    val previousValue = readStoredDebugValue(resolved, sp.all)
    val rollback = DebugSettingRollback(
        key = resolved.key,
        category = resolved.category,
        valueType = resolved.valueType,
        previousValue = previousValue,
    )

    if (resolved.key == Prefs.KEY_APP_LANGUAGE_TAG && localeSp !== sp) {
        val localeVal = (normalizedValue as TypedPrefValue.StringVal).value
        localeSp.edit(commit = commit) { putString(Prefs.KEY_APP_LANGUAGE_TAG, localeVal) }
        sp.edit(commit = commit) {
            remove(Prefs.KEY_APP_LANGUAGE_TAG)
            remove(Prefs.KEY_APP_LOCALE_TAGS)
        }
    } else {
        sp.edit(commit = commit) {
            writeDebugTypedPref(resolved.key, normalizedValue)
            if (resolved.key == Prefs.KEY_APP_LANGUAGE_TAG) {
                remove(Prefs.KEY_APP_LOCALE_TAGS)
            }
        }
    }

    if (syncActiveGridCacheKey && resolved.category == SettingsCategory.GRIDS_NAVIGATION && resolved.key == "grid") {
        activeGridCacheKey = canonicalGridCacheKey(gridKey)
    }

    return DebugSettingWriteResult.Success(
        key = resolved.key,
        category = resolved.category,
        valueType = resolved.valueType,
        appliedValue = normalizedValue,
        rollback = rollback,
    )
}

/**
 * Removes a single allowlisted preference [key] so its getter falls back to its built-in default,
 * returning a [DebugSettingRollback] snapshot for Undo.
 *
 * Strictly fail-closed: refuses excluded or unknown keys.
 */
fun Prefs.resetDebugSetting(
    key: String,
    syncActiveGridCacheKey: Boolean = true,
    commit: Boolean = false,
): DebugSettingResetResult {
    if (PrefsKeyRegistry.isExcludedKey(key)) {
        return DebugSettingResetResult.Failure(
            error = DebugSettingWriteError.FORBIDDEN_OR_UNKNOWN_KEY,
            detail = "Key '$key' is excluded from Debug Settings",
        )
    }
    val resolved = PrefsKeyRegistry.resolve(key)
        ?: return DebugSettingResetResult.Failure(
            error = DebugSettingWriteError.FORBIDDEN_OR_UNKNOWN_KEY,
            detail = "Key '$key' is not in PrefsKeyRegistry",
        )
    val previousValue = readStoredDebugValue(resolved, sp.all)
    val rollback = DebugSettingRollback(
        key = resolved.key,
        category = resolved.category,
        valueType = resolved.valueType,
        previousValue = previousValue,
    )

    if (resolved.key == Prefs.KEY_APP_LANGUAGE_TAG && localeSp !== sp) {
        localeSp.edit(commit = commit) { remove(Prefs.KEY_APP_LANGUAGE_TAG) }
    }
    sp.edit(commit = commit) {
        remove(resolved.key)
    }

    if (syncActiveGridCacheKey && resolved.category == SettingsCategory.GRIDS_NAVIGATION && resolved.key == "grid") {
        activeGridCacheKey = canonicalGridCacheKey(gridKey)
    }

    return DebugSettingResetResult.Success(
        key = resolved.key,
        category = resolved.category,
        valueType = resolved.valueType,
        rollback = rollback,
    )
}

/**
 * Restores the single-key state captured in [rollback]. Returns `true` if applied, or `false` if
 * the key is excluded, unknown, or mismatched in type.
 */
fun Prefs.restoreDebugSettingRollback(
    rollback: DebugSettingRollback,
    syncActiveGridCacheKey: Boolean = true,
    commit: Boolean = false,
): Boolean {
    if (PrefsKeyRegistry.isExcludedKey(rollback.key)) return false
    val resolved = PrefsKeyRegistry.resolve(rollback.key) ?: return false
    val previous = rollback.previousValue
    if (previous != null) {
        if (previous.type != resolved.valueType) return false
        if (previous is TypedPrefValue.FloatVal && !previous.value.isFinite()) return false
    }

    if (resolved.key == Prefs.KEY_APP_LANGUAGE_TAG && localeSp !== sp) {
        localeSp.edit(commit = commit) {
            if (previous is TypedPrefValue.StringVal) {
                putString(Prefs.KEY_APP_LANGUAGE_TAG, previous.value)
            } else {
                remove(Prefs.KEY_APP_LANGUAGE_TAG)
            }
        }
        sp.edit(commit = commit) { remove(Prefs.KEY_APP_LANGUAGE_TAG) }
    } else {
        sp.edit(commit = commit) {
            if (previous != null) {
                writeDebugTypedPref(resolved.key, previous)
            } else {
                remove(resolved.key)
            }
        }
    }

    if (syncActiveGridCacheKey && resolved.category == SettingsCategory.GRIDS_NAVIGATION && resolved.key == "grid") {
        activeGridCacheKey = canonicalGridCacheKey(gridKey)
    }
    return true
}

private fun Prefs.readStoredDebugValue(
    resolved: ResolvedPrefKey,
    allSpEntries: Map<String, *>,
): TypedPrefValue? {
    if (resolved.key == Prefs.KEY_APP_LANGUAGE_TAG && localeSp !== sp) {
        if (!localeSp.contains(Prefs.KEY_APP_LANGUAGE_TAG)) return null
        val tag = localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, "") ?: ""
        return TypedPrefValue.StringVal(tag)
    }
    if (!allSpEntries.containsKey(resolved.key)) return null
    return TypedPrefValue.fromRaw(allSpEntries[resolved.key], resolved.valueType)
}

private fun SharedPreferences.Editor.writeDebugTypedPref(key: String, typed: TypedPrefValue) {
    when (typed) {
        is TypedPrefValue.StringVal -> putString(key, typed.value)
        is TypedPrefValue.BooleanVal -> putBoolean(key, typed.value)
        is TypedPrefValue.IntVal -> putInt(key, typed.value)
        is TypedPrefValue.LongVal -> putLong(key, typed.value)
        is TypedPrefValue.FloatVal -> putFloat(key, typed.value)
    }
}
