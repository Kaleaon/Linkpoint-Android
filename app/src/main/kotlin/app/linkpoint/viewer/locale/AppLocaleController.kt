package app.linkpoint.viewer.locale

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import app.linkpoint.viewer.data.Prefs
import java.util.Locale

/**
 * Applies the user's chosen app language across API 26–37:
 * - API 33+: delegates to Android's platform [LocaleManager] (`applicationLocales`).
 * - API 26–32: updates [Locale.setDefault] and wraps [MainActivity]'s base context via
 *   [wrapContext] using [Context.createConfigurationContext].
 */
object AppLocaleController {
    /**
     * Resolves the live OS system [Locale] independently of any per-app locale override.
     * - API 33+: reads the first entry of [LocaleManager.getSystemLocales] (ignoring
     *   `applicationLocales`), falling back to [Resources.getSystem] if unavailable or empty.
     * - API 26–32: reads the first entry of [Resources.getSystem] configuration locales.
     * - Falls back to [Locale.getDefault] only when system locale sources are empty or unavailable.
     */
    fun resolveSystemLocale(context: Context): Locale = resolveSystemLocaleInternal(
        sdkInt = Build.VERSION.SDK_INT,
        readPlatformSystemLocale = { readPlatformSystemLocale(context) },
        readSystemResourcesLocale = { readSystemResourcesLocale() },
        fallbackLocale = { Locale.getDefault() },
    )

    internal fun resolveSystemLocaleInternal(
        sdkInt: Int,
        readPlatformSystemLocale: () -> Locale?,
        readSystemResourcesLocale: () -> Locale?,
        fallbackLocale: () -> Locale = { Locale.getDefault() },
    ): Locale {
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            readPlatformSystemLocale()?.let { return it }
        }
        return readSystemResourcesLocale() ?: fallbackLocale()
    }

    /**
     * Reconciles the stored preference tag with platform [LocaleManager] on API 33+.
     * Performs a one-time migration from [storedTag] into `LocaleManager.applicationLocales`
     * when [migratedToPlatform] is `false`, then treats `LocaleManager` as authoritative so
     * system-default resets in Android Settings persist across cold launches.
     * On API 26–32 (or JVM unit tests), returns [AppLanguages.normalizeTag] of [storedTag].
     */
    fun readInitialTag(
        context: Context,
        storedTag: String,
        migratedToPlatform: Boolean = false,
        onMigratedToPlatform: () -> Unit = {},
    ): String = readInitialTagInternal(
        sdkInt = Build.VERSION.SDK_INT,
        storedTag = storedTag,
        migratedToPlatform = migratedToPlatform,
        readPlatformTag = { readPlatformLocaleTag(context) },
        writePlatformTag = { tag -> writePlatformLocaleTag(context, tag) },
        markMigrated = onMigratedToPlatform,
    )

    /**
     * Read-only lookup of the active app language tag.
     * On API 33+, reads platform [LocaleManager.getApplicationLocales] (returning `""` when empty
     * for System default); falls back to [Prefs.readAppLanguageTag] on API 26–32 or when
     * [LocaleManager] is unavailable.
     */
    fun readActiveTag(context: Context): String = readActiveTagInternal(
        sdkInt = Build.VERSION.SDK_INT,
        readPlatformTag = { readPlatformLocaleTag(context) },
        readStoredTag = { Prefs.readAppLanguageTag(context) },
    )

    internal fun readInitialTagInternal(
        sdkInt: Int,
        storedTag: String,
        migratedToPlatform: Boolean,
        readPlatformTag: () -> String?,
        writePlatformTag: (String) -> Boolean,
        markMigrated: () -> Unit,
    ): String {
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            val platformTag = readPlatformTag()
            if (platformTag != null) {
                return if (platformTag.isEmpty()) {
                    if (migratedToPlatform) {
                        ""
                    } else {
                        val normalizedStored = AppLanguages.normalizeTag(storedTag)
                        if (normalizedStored.isNotEmpty()) {
                            if (writePlatformTag(normalizedStored)) {
                                markMigrated()
                            }
                        } else {
                            markMigrated()
                        }
                        normalizedStored
                    }
                } else {
                    if (!migratedToPlatform) {
                        markMigrated()
                    }
                    val normalized = AppLanguages.normalizeTag(platformTag)
                    if (normalized.isNotEmpty() && !platformTag.equals(normalized, ignoreCase = true)) {
                        // Migrate legacy tags (e.g. pt, zh-Hans) to canonical region-qualified tags.
                        val _ = writePlatformTag(normalized)
                    }
                    normalized
                }
            }
        }
        return AppLanguages.normalizeTag(storedTag)
    }

    internal fun readActiveTagInternal(
        sdkInt: Int,
        readPlatformTag: () -> String?,
        readStoredTag: () -> String,
    ): String {
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            val platformTag = readPlatformTag()
            if (platformTag != null) {
                return AppLanguages.normalizeTag(platformTag)
            }
        }
        return AppLanguages.normalizeTag(readStoredTag())
    }

    private fun readPlatformSystemLocale(context: Context): Locale? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return null
            val systemLocales = manager.systemLocales
            if (systemLocales.isEmpty) null else systemLocales[0]
        }.getOrNull()
    }

    private fun readSystemResourcesLocale(): Locale? = runCatching {
        val locales = Resources.getSystem().configuration.locales
        if (locales.isEmpty) null else locales[0]
    }.getOrNull()

    private fun readPlatformLocaleTag(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        return runCatching {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return null
            val appLocales = manager.applicationLocales
            if (appLocales.isEmpty) "" else appLocales[0]?.toLanguageTag().orEmpty()
        }.getOrNull()
    }

    private fun writePlatformLocaleTag(
        context: Context,
        languageTag: String,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return runCatching {
            val manager = context.getSystemService(LocaleManager::class.java) ?: return false
            manager.applicationLocales = LocaleList.forLanguageTags(languageTag)
            true
        }.getOrDefault(false)
    }

    /**
     * Applies [languageTag] (or empty string for System default) immediately.
     */
    fun applyAppLocale(
        context: Context,
        languageTag: String,
    ) {
        val normalized = AppLanguages.normalizeTag(languageTag)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = runCatching { context.getSystemService(LocaleManager::class.java) }.getOrNull()
            if (manager != null) {
                val targetList = if (normalized.isEmpty()) {
                    LocaleList.getEmptyLocaleList()
                } else {
                    LocaleList.forLanguageTags(normalized)
                }
                val _ = runCatching { manager.applicationLocales = targetList }
                return
            }
        }
        val targetLocale = if (normalized.isEmpty()) {
            resolveSystemLocale(context)
        } else {
            AppLanguages.toLocale(normalized)
        }
        Locale.setDefault(targetLocale)
    }

    /**
     * Wraps an Activity base [Context] with the chosen locale and layout direction on API 26–32.
     * On API 33+, returns [base] unchanged because [LocaleManager] manages configuration natively.
     */
    fun wrapContext(
        base: Context,
        languageTag: String,
    ): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        return createLocalizedContext(base, languageTag)
    }

    /**
     * Returns a [Context] configured for [languageTag], or [base] when [languageTag] is blank.
     */
    fun createLocalizedContext(
        base: Context,
        languageTag: String,
    ): Context {
        val normalized = AppLanguages.normalizeTag(languageTag)
        if (normalized.isEmpty()) return base
        val locale = AppLanguages.toLocale(normalized)
        Locale.setDefault(locale)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }
}
