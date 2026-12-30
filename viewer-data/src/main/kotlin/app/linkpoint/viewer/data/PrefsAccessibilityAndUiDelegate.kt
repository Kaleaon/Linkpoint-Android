package app.linkpoint.viewer.data

import androidx.core.content.edit

/** Theme, layout pack, locale, accessibility, UI chrome, and telemetry presentation preferences. */
interface AccessibilityAndUiPrefs {
    var paletteKey: String
    var layoutKey: String
    var inventoryRecentsStripCollapsed: Boolean
    var inventorySortSystemFoldersToTop: Boolean
    var inventoryAlwaysSortFoldersByName: Boolean
    var inventoryEmptyFolderVisibility: String

    /** Persisted version 1 custom theme JSON, or empty string when using a built-in palette directly. */
    var customThemeJson: String

    /**
     * Persisted BCP-47 language tag, or empty string for System default.
     * Stored in the dedicated non-sensitive [Prefs.LOCALE_PREFS_NAME] SharedPreferences file so
     * Android Auto Backup and Device Transfer can restore language choice without backing up
     * [Prefs.PREFS_NAME].
     */
    var appLanguageTag: String

    /**
     * Whether in-world scripted objects (via `llGetAgentLanguage()`) may read the viewer's active
     * language. Matches Second Life's `LanguageIsPublic` setting (default `true`).
     */
    var shareLanguageWithObjects: Boolean

    /** Read-only legacy BCP-47 language tags key kept only for one-time migration and backup fallback. */
    val appLocaleTags: String

    /**
     * One-time sentinel recording whether any legacy stored language tag has already been
     * reconciled with platform [android.app.LocaleManager] on Android 13+ (API 33+).
     */
    var appLocaleMigratedToPlatform: Boolean

    /** Optional CRT scanline & subtle phosphor vignette overlay when Pip-Boy layout is active. */
    var crtEffectsEnabled: Boolean

    /** Optional Liquid Glass AGSL refractive shader, frosted blur, and wave atmosphere effects. */
    var glassEffectsEnabled: Boolean

    /** Semantic Large Type typography scale (18sp body / 14sp small labels across all layout packs). */
    var largeTypeEnabled: Boolean

    /** Active color-vision deficiency palette remapping mode key (`off`, `protanopia`, `deuteranopia`, `tritanopia`). */
    var colorVisionModeKey: String

    /** Dyslexia Reading Mode toggle switching long-form text to Atkinson Hyperlegible Next with expanded spacing. */
    var dyslexiaReadingModeEnabled: Boolean

    /** Compact Density Mode override applying tighter margins and list spacing across all layout packs while keeping 48dp touch targets. */
    var compactDensityEnabled: Boolean

    /**
     * Multi-window Desktop Floaters workspace on flat `>= 1440dp` displays. Defaults to enabled on
     * ChromeOS and desktop freeform environments, and opt-in on standard Android tablets.
     */
    var desktopFloatersEnabled: Boolean

    /** Master gestures toggle; when disabled, chat triggers and explicit playback are muted while active gestures remain preserved. */
    var gesturesEnabled: Boolean

    /** Unified in-world Lag Meter pill and expandable Statistics HUD toggled from World Tools. */
    var showLagMeter: Boolean

    /** Controls whether World 3D HUD overlays render plain-language labels or raw technical telemetry. */
    var telemetryVerbosity: TelemetryVerbosity

    /** Show the collapsible Favorites bar below the top header across main viewer tabs. */
    var showFavoritesBar: Boolean

    /** Explicit opt-in to also show the Favorites bar on the Chat destination (default off). */
    var showFavoritesBarOnChat: Boolean
}

internal class PrefsAccessibilityAndUiDelegate(
    private val storage: PrefsStorageHost,
) : AccessibilityAndUiPrefs {
    override var paletteKey: String
        get() = storage.migrationState.readPaletteKey()
        set(v) = storage.editPrefs { LayoutPackPrefsMigration.putPaletteKey(this, v) }

    override var layoutKey: String
        get() = storage.migrationState.readLayoutKey()
        set(v) = storage.editPrefs { LayoutPackPrefsMigration.putLayoutKey(this, v) }

    override var inventoryRecentsStripCollapsed: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_INVENTORY_RECENTS_STRIP_COLLAPSED, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_INVENTORY_RECENTS_STRIP_COLLAPSED, v) }

    override var inventorySortSystemFoldersToTop: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_INVENTORY_SORT_SYSTEM_FOLDERS_TO_TOP, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_INVENTORY_SORT_SYSTEM_FOLDERS_TO_TOP, v) }

    override var inventoryAlwaysSortFoldersByName: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_INVENTORY_ALWAYS_SORT_FOLDERS_BY_NAME, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_INVENTORY_ALWAYS_SORT_FOLDERS_BY_NAME, v) }

    override var inventoryEmptyFolderVisibility: String
        get() = storage.sp.getString(
            Prefs.KEY_INVENTORY_EMPTY_FOLDER_VISIBILITY,
            Prefs.DEFAULT_INVENTORY_EMPTY_FOLDER_VISIBILITY,
        ) ?: Prefs.DEFAULT_INVENTORY_EMPTY_FOLDER_VISIBILITY
        set(v) = storage.editPrefs { putString(Prefs.KEY_INVENTORY_EMPTY_FOLDER_VISIBILITY, v) }

    override var customThemeJson: String
        get() = storage.sp.getString(Prefs.KEY_CUSTOM_THEME_JSON, "") ?: ""
        set(v) = storage.editPrefs {
            if (v.isBlank()) remove(Prefs.KEY_CUSTOM_THEME_JSON) else putString(Prefs.KEY_CUSTOM_THEME_JSON, v)
        }

    override var appLanguageTag: String
        get() = readAndMigrateLocaleTagInternal(storage.localeSp, storage.sp)
        set(v) {
            storage.localeSp.edit { putString(Prefs.KEY_APP_LANGUAGE_TAG, v) }
            storage.editPrefs {
                if (storage.localeSp !== storage.sp) {
                    remove(Prefs.KEY_APP_LANGUAGE_TAG)
                }
                remove(Prefs.KEY_APP_LOCALE_TAGS)
            }
        }

    override var shareLanguageWithObjects: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_SHARE_LANGUAGE_WITH_OBJECTS, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_SHARE_LANGUAGE_WITH_OBJECTS, v) }

    override val appLocaleTags: String
        get() = storage.sp.getString(Prefs.KEY_APP_LOCALE_TAGS, "") ?: ""

    override var appLocaleMigratedToPlatform: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_APP_LOCALE_MIGRATED_TO_PLATFORM, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_APP_LOCALE_MIGRATED_TO_PLATFORM, v) }

    override var crtEffectsEnabled: Boolean
        get() = storage.sp.getBoolean(
            "crt_effects_enabled",
            storage.deviceTierDefaults.crtEffectsEnabled && storage.defaultUiEffectsEnabled,
        )
        set(v) = storage.editPrefs { putBoolean("crt_effects_enabled", v) }

    override var glassEffectsEnabled: Boolean
        get() = storage.sp.getBoolean(
            "glass_effects_enabled",
            storage.deviceTierDefaults.glassEffectsEnabled && storage.defaultUiEffectsEnabled,
        )
        set(v) = storage.editPrefs { putBoolean("glass_effects_enabled", v) }

    override var largeTypeEnabled: Boolean
        get() = storage.sp.getBoolean("large_type_enabled", false)
        set(v) = storage.editPrefs { putBoolean("large_type_enabled", v) }

    override var colorVisionModeKey: String
        get() = storage.sp.getString("color_vision_mode", "off") ?: "off"
        set(v) = storage.editPrefs { putString("color_vision_mode", v) }

    override var dyslexiaReadingModeEnabled: Boolean
        get() = storage.sp.getBoolean("dyslexia_reading_mode_enabled", false)
        set(v) = storage.editPrefs { putBoolean("dyslexia_reading_mode_enabled", v) }

    override var compactDensityEnabled: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_COMPACT_DENSITY_ENABLED, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_COMPACT_DENSITY_ENABLED, v) }

    override var desktopFloatersEnabled: Boolean
        get() = storage.sp.getBoolean(
            Prefs.KEY_DESKTOP_FLOATERS_ENABLED,
            storage.defaultContext?.let { ViewerDataHostBridge.isDesktopFreeformEnvironment(it) } ?: false,
        )
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_DESKTOP_FLOATERS_ENABLED, v) }

    override var gesturesEnabled: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_GESTURES_ENABLED, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_GESTURES_ENABLED, v) }

    override var showLagMeter: Boolean
        get() = storage.sp.getBoolean("show_lag_meter", false)
        set(v) = storage.editPrefs { putBoolean("show_lag_meter", v) }

    override var telemetryVerbosity: TelemetryVerbosity
        get() = TelemetryVerbosity.fromKey(
            storage.sp.getString(Prefs.KEY_TELEMETRY_VERBOSITY, TelemetryVerbosity.SIMPLE.storageKey),
        )
        set(v) = storage.editPrefs { putString(Prefs.KEY_TELEMETRY_VERBOSITY, v.storageKey) }

    override var showFavoritesBar: Boolean
        get() = storage.sp.getBoolean("show_favorites_bar", true)
        set(v) = storage.editPrefs { putBoolean("show_favorites_bar", v) }

    override var showFavoritesBarOnChat: Boolean
        get() = storage.sp.getBoolean("show_favorites_bar_on_chat", false)
        set(v) = storage.editPrefs { putBoolean("show_favorites_bar_on_chat", v) }
}
