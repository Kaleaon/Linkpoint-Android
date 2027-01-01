package app.linkpoint.viewer.locale

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.text.TextUtils
import app.linkpoint.viewer.LocaleRefreshCoordinator
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import java.util.Locale

/**
 * Outcome of applying an app locale on API 26–37, indicating whether system surface refreshes
 * should wait for [LinkpointApp.onConfigurationChanged] or run immediately.
 */
enum class LocaleRefreshMode {
    /** API 33+: platform `LocaleManager` will dispatch `onConfigurationChanged` with the new locale. */
    DEFER_UNTIL_CONFIG_CHANGED,

    /** API 33+: effective configuration locale will not change, so refresh immediately with a target-locale context. */
    IMMEDIATE_WITH_TARGET_CONTEXT,

    /** API 26–32 (or no `LocaleManager`): refresh immediately against the app context. */
    IMMEDIATE_LEGACY,
}

/** Result of startup locale reconciliation between `Prefs` and platform `LocaleManager`. */
data class StartupLocaleReconciliation(
    val effectiveTag: String,
    val shouldWritePlatformLocale: Boolean,
    val markMigrated: Boolean,
)

/**
 * Single canonical controller for per-app locale state across API 26–37:
 * - Persists exclusively to [Prefs.KEY_APP_LANGUAGE_TAG], treating [Prefs.KEY_APP_LOCALE_TAGS]
 *   only as a read-only legacy fallback.
 * - API 33+: performs a one-time migration from stored preferences into platform [LocaleManager]
 *   guarded by [Prefs.appLocaleMigratedToPlatform]. Once migrated, `LocaleManager.applicationLocales`
 *   is authoritative (including empty lists for System default) and syncs back into [Prefs] and
 *   `ViewerHost.appLanguageTag`.
 * - API 26–32: updates [Locale.setDefault] and wraps Activity/Service/Widget/Tile contexts via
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

    fun resolveSystemLocaleInternal(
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

    @Volatile
    private var pendingConfigRefresh: Boolean = false

    /**
     * Normalizes either a single BCP-47 tag or a legacy comma-separated tag list into a canonical
     * [AppLanguages] tag (or empty string for System default).
     */
    fun normalizeStoredTag(raw: String?): String {
        val firstTag = raw
            ?.split(',')
            ?.map { it.trim() }
            ?.firstOrNull { it.isNotEmpty() }
            .orEmpty()
        return AppLanguages.normalizeTag(firstTag)
    }

    /** Reads the canonical stored language tag from [prefs], falling back to legacy `app_locale_tags`. */
    fun readStoredTag(prefs: Prefs): String {
        val canonical = normalizeStoredTag(prefs.appLanguageTag)
        if (canonical.isNotEmpty()) return canonical
        return normalizeStoredTag(prefs.appLocaleTags)
    }

    /** Reads the canonical stored language tag from SharedPreferences for [context]. */
    fun readStoredTag(context: Context): String = runCatching {
        Prefs.readAppLanguageTag(context.applicationContext ?: context)
    }.getOrDefault("")

    /** Persists [languageTag] to [Prefs.KEY_APP_LANGUAGE_TAG] and clears any legacy `app_locale_tags`. */
    fun writeStoredTag(
        prefs: Prefs,
        languageTag: String,
    ): String {
        val normalized = normalizeStoredTag(languageTag)
        prefs.appLanguageTag = normalized
        return normalized
    }

    /** Persists [languageTag] to [Prefs.KEY_APP_LANGUAGE_TAG] for [context]. */
    fun writeStoredTag(
        context: Context,
        languageTag: String,
    ): String {
        val normalized = normalizeStoredTag(languageTag)
        val _ = runCatching {
            Prefs(context.applicationContext ?: context).appLanguageTag = normalized
        }
        return normalized
    }

    /**
     * Reconciles stored preferences with platform [LocaleManager] on API 33+ startup using the
     * one-time [Prefs.appLocaleMigratedToPlatform] sentinel.
     *
     * On API 26–32 (or when [LocaleManager] is unavailable), returns the normalized stored tag.
     */
    fun readInitialTag(
        context: Context,
        prefs: Prefs,
        onImmediateRefreshRequired: () -> Unit = {},
    ): String {
        val storedTag = readStoredTag(prefs)
        val sdkInt = currentSdkInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            val manager = runCatching { context.getSystemService(LocaleManager::class.java) }.getOrNull()
            if (manager != null) {
                val platformTag = readAndMigratePlatformTag(manager)
                val decision = reconcileStartupTagInternal(
                    sdkInt = sdkInt,
                    alreadyMigrated = prefs.appLocaleMigratedToPlatform,
                    platformTag = platformTag,
                    storedTag = storedTag,
                )
                var immediateRefreshRequired = false
                if (decision.shouldWritePlatformLocale) {
                    val refreshMode = resolvePlatformRefreshMode(context, manager, decision.effectiveTag)
                    val migratedOk = runCatching {
                        manager.applicationLocales = LocaleList.forLanguageTags(decision.effectiveTag)
                    }.isSuccess
                    if (migratedOk) {
                        if (decision.markMigrated) {
                            prefs.appLocaleMigratedToPlatform = true
                        }
                        when (refreshMode) {
                            LocaleRefreshMode.DEFER_UNTIL_CONFIG_CHANGED -> {
                                pendingConfigRefresh = true
                            }

                            LocaleRefreshMode.IMMEDIATE_WITH_TARGET_CONTEXT -> {
                                pendingConfigRefresh = false
                                immediateRefreshRequired = true
                            }

                            LocaleRefreshMode.IMMEDIATE_LEGACY -> {
                                pendingConfigRefresh = false
                            }
                        }
                    }
                } else if (decision.markMigrated) {
                    prefs.appLocaleMigratedToPlatform = true
                }
                val _ = writeStoredTag(prefs, decision.effectiveTag)
                if (immediateRefreshRequired) {
                    onImmediateRefreshRequired()
                }
                return decision.effectiveTag
            }
        }
        if (prefs.appLocaleTags.isNotBlank()) {
            val _ = writeStoredTag(prefs, storedTag)
        }
        return storedTag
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

    /**
     * Resolves the effective [Locale] for non-Compose voice, speech recognition, and TTS surfaces:
     * returns the active per-app locale when selected, or falls back to [resolveSystemLocale].
     */
    fun resolveEffectiveLocale(context: Context): Locale {
        val appContext = context.applicationContext ?: context
        return resolveEffectiveLocaleInternal(
            activeTag = readActiveTag(appContext),
            resolveSystemLocale = { resolveSystemLocale(appContext) },
        )
    }

    /**
     * Resolves the effective BCP-47 language tag for non-Compose voice, speech recognition, and
     * TTS surfaces: returns the active per-app tag when selected, or falls back to
     * [resolveSystemLocale]'s language tag.
     */
    fun resolveEffectiveLanguageTag(context: Context): String {
        val appContext = context.applicationContext ?: context
        val activeTag = readActiveTag(appContext)
        return activeTag.ifEmpty { resolveSystemLocale(appContext).toLanguageTag() }
    }

    fun resolveEffectiveLocaleInternal(
        activeTag: String,
        resolveSystemLocale: () -> Locale,
    ): Locale {
        val normalized = normalizeStoredTag(activeTag)
        return if (normalized.isNotEmpty()) {
            AppLanguages.toLocale(normalized)
        } else {
            resolveSystemLocale()
        }
    }

    fun readInitialTagInternal(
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
                        val normalizedStored = normalizeStoredTag(storedTag)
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
                    val normalized = normalizeStoredTag(platformTag)
                    if (normalized.isNotEmpty() && !platformTag.equals(normalized, ignoreCase = true)) {
                        // Migrate legacy tags (e.g. pt, zh-Hans) to canonical region-qualified tags.
                        val _ = writePlatformTag(normalized)
                    }
                    normalized
                }
            }
        }
        return normalizeStoredTag(storedTag)
    }

    fun reconcileStartupTagInternal(
        sdkInt: Int,
        alreadyMigrated: Boolean,
        platformTag: String,
        storedTag: String,
    ): StartupLocaleReconciliation {
        val normalizedStored = normalizeStoredTag(storedTag)
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) {
            return StartupLocaleReconciliation(
                effectiveTag = normalizedStored,
                shouldWritePlatformLocale = false,
                markMigrated = false,
            )
        }
        val normalizedPlatform = normalizeStoredTag(platformTag)
        if (alreadyMigrated) {
            return StartupLocaleReconciliation(
                effectiveTag = normalizedPlatform,
                shouldWritePlatformLocale = false,
                markMigrated = false,
            )
        }
        if (normalizedPlatform.isNotEmpty()) {
            return StartupLocaleReconciliation(
                effectiveTag = normalizedPlatform,
                shouldWritePlatformLocale = false,
                markMigrated = true,
            )
        }
        if (normalizedStored.isNotEmpty()) {
            return StartupLocaleReconciliation(
                effectiveTag = normalizedStored,
                shouldWritePlatformLocale = true,
                markMigrated = true,
            )
        }
        return StartupLocaleReconciliation(
            effectiveTag = "",
            shouldWritePlatformLocale = false,
            markMigrated = true,
        )
    }

    /**
     * Reads the authoritative platform locale tag on API 33+ (or stored tag on API 26–32) and
     * syncs it back into [prefs]. On API 26–32, also restores [Locale.setDefault] so configuration
     * changes do not revert the JVM default locale to the system language. Used by
     * [LinkpointApp.onConfigurationChanged].
     */
    fun syncFromPlatform(
        context: Context,
        prefs: Prefs,
    ): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = runCatching { context.getSystemService(LocaleManager::class.java) }.getOrNull()
            if (manager != null) {
                val platformTag = readAndMigratePlatformTag(manager)
                if (!prefs.appLocaleMigratedToPlatform) {
                    prefs.appLocaleMigratedToPlatform = true
                }
                val _ = writeStoredTag(prefs, platformTag)
                return platformTag
            }
        }
        val storedTag = readStoredTag(prefs)
        val targetLocale = if (storedTag.isEmpty()) {
            resolveSystemLocale(context)
        } else {
            AppLanguages.toLocale(storedTag)
        }
        Locale.setDefault(targetLocale)
        return storedTag
    }

    private fun readAndMigratePlatformTag(manager: LocaleManager): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return ""
        val appLocales = manager.applicationLocales
        if (appLocales.isEmpty) return ""
        val rawTag = appLocales[0]?.toLanguageTag().orEmpty()
        val normalized = normalizeStoredTag(rawTag)
        if (normalized.isNotEmpty() && !rawTag.equals(normalized, ignoreCase = true)) {
            // Migrate legacy tags (e.g. pt, zh-Hans) to canonical region-qualified tags.
            val _ = runCatching {
                manager.applicationLocales = LocaleList.forLanguageTags(normalized)
            }
        }
        return normalized
    }

    fun readActiveTagInternal(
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
        val _ = applyAppLocaleInternal(context, languageTag)
    }

    /**
     * Applies [languageTag] and coordinates [LocaleRefreshCoordinator.refresh]:
     * - On API 33+, defers refresh until [LinkpointApp.onConfigurationChanged] observes the new
     *   configuration whenever the effective configuration locale will change; otherwise refreshes
     *   immediately using a target-locale configuration context.
     * - On API 26–32, refreshes immediately using a target-locale configuration context.
     */
    fun applyAppLocaleAndRefresh(
        context: Context,
        languageTag: String,
        onRefresh: (Context) -> Unit = LocaleRefreshCoordinator::refresh,
    ) {
        val normalized = normalizeStoredTag(languageTag)
        when (applyAppLocaleInternal(context, normalized)) {
            LocaleRefreshMode.DEFER_UNTIL_CONFIG_CHANGED -> {
                pendingConfigRefresh = true
            }

            LocaleRefreshMode.IMMEDIATE_WITH_TARGET_CONTEXT,
            LocaleRefreshMode.IMMEDIATE_LEGACY,
            -> {
                pendingConfigRefresh = false
                onRefresh(createTargetLocaleContext(context, normalized))
            }
        }
    }

    /**
     * Persists [languageTag] to [Prefs.KEY_APP_LANGUAGE_TAG], updates [LinkpointApp.host] if
     * initialized, applies the locale, and coordinates system surface refresh.
     */
    fun setAppLocale(
        context: Context,
        languageTag: String?,
    ) {
        val normalized = normalizeStoredTag(languageTag)
        val appContext = context.applicationContext ?: context
        val host = ViewerHostBridge.hostOrNull(appContext)
        if (host != null) {
            host.setAppLanguage(normalized)
            return
        }
        val _ = writeStoredTag(appContext, normalized)
        applyAppLocaleAndRefresh(
            context = appContext,
            languageTag = normalized,
            onRefresh = { ctx -> if (!ViewerHostBridge.enqueueLocaleRefresh(ctx)) LocaleRefreshCoordinator.refresh(ctx) },
        )
    }

    fun consumePendingConfigRefresh(): Boolean {
        val wasPending = pendingConfigRefresh
        pendingConfigRefresh = false
        return wasPending
    }

    fun clearPendingConfigRefreshForTest() {
        pendingConfigRefresh = false
    }

    fun applyAppLocaleInternal(
        context: Context,
        languageTag: String,
    ): LocaleRefreshMode {
        val normalized = normalizeStoredTag(languageTag)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = runCatching { context.getSystemService(LocaleManager::class.java) }.getOrNull()
            if (manager != null) {
                val targetList = if (normalized.isEmpty()) {
                    LocaleList.getEmptyLocaleList()
                } else {
                    LocaleList.forLanguageTags(normalized)
                }
                val refreshMode = resolvePlatformRefreshMode(context, manager, normalized)
                val _ = runCatching { manager.applicationLocales = targetList }
                return refreshMode
            }
        }
        val targetLocale = if (normalized.isEmpty()) {
            resolveSystemLocale(context)
        } else {
            AppLanguages.toLocale(normalized)
        }
        Locale.setDefault(targetLocale)
        return LocaleRefreshMode.IMMEDIATE_LEGACY
    }

    private fun resolvePlatformRefreshMode(
        context: Context,
        manager: LocaleManager,
        normalizedTag: String,
    ): LocaleRefreshMode {
        val currentConfigLocale = runCatching {
            val locales = context.resources?.configuration?.locales
            if (locales != null && !locales.isEmpty) locales[0] else null
        }.getOrNull()
        val targetEffectiveLocale = resolveTargetEffectiveLocale(manager, normalizedTag)
        val willConfigChange = shouldDeferRefreshForConfigChange(
            sdkInt = Build.VERSION.SDK_INT,
            currentConfigLocale = currentConfigLocale,
            targetEffectiveLocale = targetEffectiveLocale,
        )
        return if (willConfigChange) {
            LocaleRefreshMode.DEFER_UNTIL_CONFIG_CHANGED
        } else {
            LocaleRefreshMode.IMMEDIATE_WITH_TARGET_CONTEXT
        }
    }

    fun shouldDeferRefreshForConfigChange(
        sdkInt: Int,
        currentConfigLocale: Locale?,
        targetEffectiveLocale: Locale?,
    ): Boolean {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) return false
        if (currentConfigLocale == null || targetEffectiveLocale == null) return false
        val currentTag = currentConfigLocale.toLanguageTag()
        val targetTag = targetEffectiveLocale.toLanguageTag()
        if (currentTag.equals(targetTag, ignoreCase = true)) return false
        val currentNormalized = normalizeStoredTag(currentTag)
        val targetNormalized = normalizeStoredTag(targetTag)
        if (currentNormalized.isNotEmpty() && currentNormalized == targetNormalized) {
            return false
        }
        return true
    }

    private fun resolveTargetEffectiveLocale(
        manager: LocaleManager,
        normalizedTag: String,
    ): Locale {
        if (normalizedTag.isNotEmpty()) {
            return AppLanguages.toLocale(normalizedTag)
        }
        val systemLocale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val sys = manager.systemLocales
                if (!sys.isEmpty) sys[0] else null
            }.getOrNull()
        } else {
            null
        }
        return systemLocale ?: readSystemResourcesLocale() ?: Locale.getDefault()
    }

    @Volatile
    @androidx.annotation.VisibleForTesting
    var sdkIntOverrideForTest: Int? = null

    private fun currentSdkInt(): Int = sdkIntOverrideForTest ?: Build.VERSION.SDK_INT

    /**
     * Wraps an Activity, Service, Widget, or Tile [Context] using the stored canonical language
     * tag on API 26–32. On API 33+, returns [base] unchanged because [LocaleManager] propagates
     * per-app locales natively.
     */
    fun wrapContext(base: Context): Context {
        if (currentSdkInt() >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        val languageTag = readStoredTag(base)
        return createLocalizedContext(base, languageTag)
    }

    /**
     * Wraps an Activity base [Context] with the chosen locale and layout direction on API 26–32.
     * On API 33+, returns [base] unchanged because [LocaleManager] manages configuration natively.
     */
    fun wrapContext(
        base: Context,
        languageTag: String,
    ): Context {
        if (currentSdkInt() >= Build.VERSION_CODES.TIRAMISU) {
            return base
        }
        return createLocalizedContext(base, languageTag)
    }

    /**
     * Returns a [Context] configured for [languageTag], or [base] when [languageTag] is blank.
     */
    // Language splitting is disabled in app/build.gradle.kts (`bundle.language.enableSplit = false`).
    @SuppressLint("AppBundleLocaleChanges")
    fun createLocalizedContext(
        base: Context,
        languageTag: String,
    ): Context {
        val normalized = normalizeStoredTag(languageTag)
        if (normalized.isEmpty()) return base
        val locale = AppLanguages.toLocale(normalized)
        Locale.setDefault(locale)
        val baseConfig = base.resources?.configuration ?: return base
        val currentLocale = baseConfig.locales.takeIf { !it.isEmpty }?.get(0)
        if (currentLocale != null &&
            currentLocale.toLanguageTag().equals(locale.toLanguageTag(), ignoreCase = true) &&
            baseConfig.layoutDirection == TextUtils.getLayoutDirectionFromLocale(locale)
        ) {
            return base
        }
        val config = Configuration(baseConfig)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config) ?: base
    }

    /**
     * Creates a [Context] configured for [languageTag] (or the active system locale when blank),
     * used on API 33+ when refreshing system surfaces without a configuration change callback.
     */
    // Language splitting is disabled in app/build.gradle.kts (`bundle.language.enableSplit = false`).
    @SuppressLint("AppBundleLocaleChanges")
    fun createTargetLocaleContext(
        base: Context,
        languageTag: String,
    ): Context {
        val normalized = normalizeStoredTag(languageTag)
        if (normalized.isNotEmpty()) {
            val locale = AppLanguages.toLocale(normalized)
            val baseConfig = base.resources?.configuration ?: return base
            val config = Configuration(baseConfig)
            config.setLocale(locale)
            config.setLayoutDirection(locale)
            return base.createConfigurationContext(config) ?: base
        }
        val systemLocale = resolveSystemLocale(base)
        val baseConfig = base.resources?.configuration ?: return base
        val config = Configuration(baseConfig)
        config.setLocale(systemLocale)
        config.setLayoutDirection(systemLocale)
        return base.createConfigurationContext(config) ?: base
    }

    /**
     * Resolves the active locale tag string for [context] (used for locale-change detection and
     * notification channel re-registration).
     */
    fun activeLocaleTag(context: Context): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val managerTags = runCatching {
                val lm = context.getSystemService(LocaleManager::class.java)
                lm?.applicationLocales?.toLanguageTags().orEmpty()
            }.getOrDefault("")
            if (managerTags.isNotBlank()) return managerTags
        } else {
            val stored = readStoredTag(context)
            if (stored.isNotEmpty()) return stored
        }
        val configTags = runCatching {
            context.resources?.configuration?.locales?.toLanguageTags().orEmpty()
        }.getOrDefault("")
        if (configTags.isNotBlank()) return configTags
        return Locale.getDefault().toLanguageTag().ifBlank { "und" }
    }
}
