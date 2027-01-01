package app.linkpoint.viewer.data

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.locale.AppLanguages
import java.util.Locale

/** String keys referenced by `:viewer-data` and bound to `:app`'s localized `R.string.*` catalog. */
enum class ViewerDataStringKey(
    val fallbackText: String = "",
) {
    ENUM_DOUBLE_TAP_LAND_ACTION_AUTO_PILOT_WALK("Auto-pilot Walk"),
    ENUM_DOUBLE_TAP_LAND_ACTION_AUTO_PILOT_WALK_SHORT_LABEL("Walk"),
    ENUM_DOUBLE_TAP_LAND_ACTION_LOCAL_TELEPORT("Local Teleport"),
    ENUM_DOUBLE_TAP_LAND_ACTION_LOCAL_TELEPORT_SHORT_LABEL("Teleport"),
    ENUM_DOUBLE_TAP_LAND_ACTION_NONE("None"),
    ENUM_DOUBLE_TAP_LAND_ACTION_NONE_SHORT_LABEL("None"),
    ENUM_JOYSTICK_HORIZONTAL_MODE_STRAFE("Strafe Left / Right"),
    ENUM_JOYSTICK_HORIZONTAL_MODE_TURN("Turn Left / Right"),
    ENUM_MOVEMENT_CONTROL_STYLE_DPAD("D-Pad"),
    ENUM_MOVEMENT_CONTROL_STYLE_DPAD_SHORT_LABEL("D-Pad"),
    ENUM_MOVEMENT_CONTROL_STYLE_JOYSTICK("Touch Joystick"),
    ENUM_MOVEMENT_CONTROL_STYLE_JOYSTICK_SHORT_LABEL("Joystick"),
    ENUM_THUMBSTICK_PLACEMENT_AUTO_HIDE("Auto-Hide"),
    ENUM_THUMBSTICK_PLACEMENT_AUTO_HIDE_SHORT_LABEL("Auto"),
    ENUM_THUMBSTICK_PLACEMENT_LEFT("Left"),
    ENUM_THUMBSTICK_PLACEMENT_LEFT_SHORT_LABEL("Left"),
    ENUM_THUMBSTICK_PLACEMENT_RIGHT("Right"),
    ENUM_THUMBSTICK_PLACEMENT_RIGHT_SHORT_LABEL("Right"),
    PICKER_FILE_ERROR_COULD_NOT_BE_READ("Could not read the selected file"),
    PICKER_FILE_ERROR_INVALID_URI("Selected file URI is invalid"),
    PICKER_FILE_ERROR_NOT_FOUND_OFFLINE("Selected file was not found or is offline"),
    PICKER_FILE_ERROR_PERMISSION_DENIED("Permission denied reading the selected file"),
    PICKER_FILE_ERROR_READ_FAILED("Failed to read the selected file"),
    PICKER_FILE_ERROR_UNABLE_TO_OPEN("Unable to open the selected file"),
    SETTINGS_BACKUP_CAT_ADVANCED_STORAGE("Advanced & Storage"),
    SETTINGS_BACKUP_CAT_ADVANCED_STORAGE_SUMMARY("Caches, diagnostics, and advanced options"),
    SETTINGS_BACKUP_CAT_APPEARANCE_UI("Appearance & UI"),
    SETTINGS_BACKUP_CAT_APPEARANCE_UI_SUMMARY("Theme, layout, and interface preferences"),
    SETTINGS_BACKUP_CAT_CONTROLS_AUDIO("Controls & Audio"),
    SETTINGS_BACKUP_CAT_CONTROLS_AUDIO_SUMMARY("Movement, audio, and voice settings"),
    SETTINGS_BACKUP_CAT_GRAPHICS_PHOTOTOOLS("Graphics & Phototools"),
    SETTINGS_BACKUP_CAT_GRAPHICS_PHOTOTOOLS_SUMMARY("Rendering quality, camera, and presets"),
    SETTINGS_BACKUP_CAT_GRIDS_NAVIGATION("Grids & Navigation"),
    SETTINGS_BACKUP_CAT_GRIDS_NAVIGATION_SUMMARY("Grids, bookmarks, and navigation defaults"),
    SETTINGS_BACKUP_CAT_SOCIAL_AO("Social & AO"),
    SETTINGS_BACKUP_CAT_SOCIAL_AO_SUMMARY("Chat, presence, alerts, and Animation Overrider"),
    SHELL_SAF_OPEN_DESTINATION_FAILED("Unable to open destination file"),
    SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MESSAGE("I am currently unavailable and will reply soon."),
    SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_MUTED_MESSAGE("I am currently unavailable."),
    SOCIAL_PRESENCE_DEFAULT_AUTO_RESPONSE_NON_FRIENDS_MESSAGE("I am currently only responding to friends."),
    SOCIAL_PRESENCE_DEFAULT_AWAY_MESSAGE("I am away right now."),
    SOCIAL_PRESENCE_DEFAULT_BUSY_MESSAGE("I am busy right now."),
}

/** Provider mapping [ViewerDataStringKey] to Android `@StringRes` IDs owned by `:app`. */
fun interface ViewerDataStringResourceProvider {
    @StringRes
    fun resId(key: ViewerDataStringKey): Int
}

/**
 * Process-wide bridge allowing `:viewer-data` to invoke `:app`-owned localized strings,
 * `LocalizedContextProvider`, `LinkpointApp.deviceTierDefaults`, `AppVersion`,
 * `NotificationChannelSoundReconciler`, and `AutoBugReporter` validation without depending on `:app`.
 */
object ViewerDataHostBridge {
    private const val FALLBACK_RES_ID_BASE: Int = 0x7F980000

    @Volatile
    private var appBridgeDiscoveryAttempted: Boolean = false

    @Volatile
    private var installed: Boolean = false

    @Volatile
    private var stringProviderImpl: ViewerDataStringResourceProvider? = null

    @Volatile
    private var wrapLocalizedContextImpl: (Context) -> Context = { it }

    @Volatile
    private var deviceTierDefaultsProviderImpl: (Context) -> DeviceTierDefaults? = { null }

    @Volatile
    private var appVersionNameProviderImpl: (Context) -> String = { "" }

    @Volatile
    private var reconcileNotificationChannelSoundsImpl: (Context, Prefs) -> Unit = { _, _ -> }

    @Volatile
    private var bugReportEndpointValidatorImpl: (String, EndpointPolicy) -> Boolean = ::defaultIsValidBugReportEndpoint

    @Volatile
    private var defaultBugReportEndpointProviderImpl: () -> String = { "" }

    @Volatile
    private var isDesktopFreeformEnvironmentImpl: (Context) -> Boolean = { false }

    @Volatile
    private var normalizeStoredLanguageTagImpl: (String) -> String = ::defaultNormalizeStoredLanguageTag

    @Volatile
    private var resolveEffectiveLocaleImpl: (Context) -> Locale = { Locale.getDefault() }

    @Volatile
    private var readStoredLanguageTagImpl: (Prefs) -> String = { prefs ->
        val canonical = defaultNormalizeStoredLanguageTag(
            prefs.localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, "").orEmpty(),
        )
        if (canonical.isNotEmpty()) {
            canonical
        } else {
            defaultNormalizeStoredLanguageTag(
                prefs.localeSp.getString("app_locale_tags", "").orEmpty(),
            )
        }
    }

    @Volatile
    private var languageTagToLocaleImpl: (String) -> Locale = { tag ->
        Locale.forLanguageTag(tag.trim())
    }

    fun install(
        stringProvider: ViewerDataStringResourceProvider,
        wrapLocalizedContext: (Context) -> Context = { it },
        deviceTierDefaultsProvider: (Context) -> DeviceTierDefaults? = { null },
        appVersionNameProvider: (Context) -> String = { "" },
        reconcileNotificationChannelSounds: (Context, Prefs) -> Unit = { _, _ -> },
        bugReportEndpointValidator: (String, EndpointPolicy) -> Boolean = ::defaultIsValidBugReportEndpoint,
        defaultBugReportEndpointProvider: () -> String = { "" },
        isDesktopFreeformEnvironment: (Context) -> Boolean = { false },
        normalizeStoredLanguageTag: (String) -> String = ::defaultNormalizeStoredLanguageTag,
        resolveEffectiveLocale: (Context) -> Locale = { Locale.getDefault() },
        readStoredLanguageTag: (Prefs) -> String = { prefs ->
            prefs.localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, "")?.trim().orEmpty()
        },
        languageTagToLocale: (String) -> Locale = { tag -> Locale.forLanguageTag(tag.trim()) },
    ) {
        stringProviderImpl = stringProvider
        wrapLocalizedContextImpl = wrapLocalizedContext
        deviceTierDefaultsProviderImpl = deviceTierDefaultsProvider
        appVersionNameProviderImpl = appVersionNameProvider
        reconcileNotificationChannelSoundsImpl = reconcileNotificationChannelSounds
        bugReportEndpointValidatorImpl = bugReportEndpointValidator
        defaultBugReportEndpointProviderImpl = defaultBugReportEndpointProvider
        isDesktopFreeformEnvironmentImpl = isDesktopFreeformEnvironment
        normalizeStoredLanguageTagImpl = normalizeStoredLanguageTag
        resolveEffectiveLocaleImpl = resolveEffectiveLocale
        readStoredLanguageTagImpl = readStoredLanguageTag
        languageTagToLocaleImpl = languageTagToLocale
        installed = true
        appBridgeDiscoveryAttempted = true
    }

    private fun ensureDiscovered() {
        if (installed || appBridgeDiscoveryAttempted) return
        synchronized(this) {
            if (installed || appBridgeDiscoveryAttempted) return
            appBridgeDiscoveryAttempted = true
            val _ =
                runCatching {
                    val clazz = Class.forName("app.linkpoint.viewer.data.AppViewerDataHostBridge")
                    val method = clazz.getMethod("installIfNeeded")
                    val _ = method.invoke(null)
                }
        }
    }

    fun wrapLocalizedContext(context: Context): Context {
        ensureDiscovered()
        return runCatching { wrapLocalizedContextImpl(context) }.getOrDefault(context)
    }

    fun resolveDeviceTierDefaults(context: Context): DeviceTierDefaults? {
        ensureDiscovered()
        return runCatching { deviceTierDefaultsProviderImpl(context) }.getOrNull()
    }

    fun resolveAppVersionName(context: Context): String {
        ensureDiscovered()
        return runCatching { appVersionNameProviderImpl(context) }.getOrDefault("")
    }

    fun reconcileNotificationChannelSounds(
        context: Context,
        prefs: Prefs,
    ) {
        ensureDiscovered()
        reconcileNotificationChannelSoundsImpl(context, prefs)
    }

    fun isValidBugReportEndpoint(
        rawEndpoint: String,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    ): Boolean {
        ensureDiscovered()
        return bugReportEndpointValidatorImpl(rawEndpoint, endpointPolicy)
    }

    fun defaultBugReportEndpoint(): String {
        ensureDiscovered()
        return runCatching { defaultBugReportEndpointProviderImpl() }.getOrDefault("")
    }

    fun isDesktopFreeformEnvironment(context: Context): Boolean {
        ensureDiscovered()
        return runCatching { isDesktopFreeformEnvironmentImpl(context) }.getOrDefault(false)
    }

    fun normalizeStoredLanguageTag(rawTag: String): String {
        ensureDiscovered()
        return normalizeStoredLanguageTagImpl(rawTag)
    }

    fun resolveEffectiveLocale(context: Context): Locale {
        ensureDiscovered()
        return runCatching { resolveEffectiveLocaleImpl(context) }.getOrDefault(Locale.getDefault())
    }

    fun readStoredLanguageTag(prefs: Prefs): String {
        ensureDiscovered()
        return readStoredLanguageTagImpl(prefs)
    }

    fun languageTagToLocale(tag: String): Locale {
        ensureDiscovered()
        return languageTagToLocaleImpl(tag)
    }

    @StringRes
    fun stringRes(key: ViewerDataStringKey): Int {
        ensureDiscovered()
        return stringProviderImpl?.resId(key) ?: (FALLBACK_RES_ID_BASE + key.ordinal)
    }

    fun getString(
        context: Context,
        key: ViewerDataStringKey,
        vararg args: Any,
    ): String {
        ensureDiscovered()
        val provider = stringProviderImpl
        if (provider != null) {
            val id = provider.resId(key)
            val localizedContext = wrapLocalizedContext(context)
            val resolved =
                runCatching {
                    if (args.isEmpty()) localizedContext.getString(id) else localizedContext.getString(id, *args)
                }.getOrNull()
            if (resolved != null) return resolved
        }
        val template = key.fallbackText.ifEmpty { key.name }
        return if (args.isEmpty()) {
            template
        } else {
            runCatching { String.format(Locale.getDefault(), template, *args) }.getOrDefault(template)
        }
    }

    private fun defaultNormalizeStoredLanguageTag(raw: String): String {
        val firstTag = raw
            .split(',')
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
        return AppLanguages.normalizeTag(firstTag)
    }

    private fun defaultIsValidBugReportEndpoint(
        raw: String,
        endpointPolicy: EndpointPolicy,
    ): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val uri = runCatching { EndpointPolicy.parseHttpUri(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
        val schemeAllowed =
            when (scheme) {
                "https" -> host.contains('.') || host.startsWith("[") || (endpointPolicy.allowsLocal && EndpointPolicy.isLoopbackHost(host))
                "http" -> endpointPolicy.allowsLocal && EndpointPolicy.isLoopbackHost(host)
                else -> false
            }
        if (!schemeAllowed) return false
        return runCatching { endpointPolicy.validateHostLiteral(host) }.isSuccess
    }
}
