package app.linkpoint.viewer.data

/** Maturity rating, privacy shield, LookAt/PointAt privacy, media autoplay, and world-map filter facade. */
interface PrefsMaturityAndPrivacy : PrefsGridScope {
    /** Last server-synced account maturity rating wire code (`PG`, `M`, `A`), or empty when unknown, scoped per grid. */
    var lastSyncedMaturityRating: String

    fun loadLastSyncedMaturityRating(gridScope: String = activeGridCacheKey): String

    fun saveLastSyncedMaturityRating(
        rating: String,
        gridScope: String = activeGridCacheKey,
    )

    /** Persisted manual toggle for the unified Privacy Shield (recording auto-activation is never persisted). */
    var privacyShieldManualEnabled: Boolean

    /** Persisted toggle for Pocket 3D-Off mode (unmounts 3D viewport and pauses scene downloads). */
    var pocketModeEnabled: Boolean

    /** Broadcast a neutral forward `(2.5, 0.0, 0.0)` LookAt target instead of live camera focus. */
    var hideLookAtFromOthers: Boolean

    /** Suppress all outgoing `ViewerEffect` `EffectLookAt` packets. */
    var dontSendAnyLookAt: Boolean

    /** Project nearby avatar LookAt targets as color-coded 2D crosshairs over the 3D viewport. */
    var showLookAtCrosshairs: Boolean

    /** Show resident names under projected LookAt crosshairs (gated by Privacy Shield and RLVa). */
    var showLookAtNames: Boolean

    /** Hide the resident's own LookAt crosshair reticle. */
    var hideOwnLookAtCrosshair: Boolean

    /** Draw faint dashed sightlines from source avatars to their projected LookAt crosshairs. */
    var showLookAtLines: Boolean

    /** Suppress outgoing `ViewerEffect` `EffectPointAt` selection target hints (`PrivatePointAtTarget`). */
    var privatePointAtTarget: Boolean

    /** Render projected selection beams when editing or grabbing objects (`ShowSelectionBeam`). */
    var showSelectionBeam: Boolean

    /** Privacy toggle controlling Android AppSearch indexing of landmarks, friends, and outfits. */
    var systemSearchIndexingEnabled: Boolean

    /** Whether dynamic landmarks and eligible Quick Routines are synced to Google Assistant. */
    var voiceShortcutsSyncEnabled: Boolean

    /** Whether voice-triggered Quick Routines open a confirmation dialog before running. */
    var voiceShortcutsConfirmRoutines: Boolean

    /**
     * Privacy toggle controlling whether allowlisted non-secret viewer settings are staged for
     * Android Auto Backup and Device-to-Device Transfer. Manual SAF export/restore is unaffected.
     */
    var autoBackupSettingsEnabled: Boolean

    /**
     * Opt-in toggle controlling whether bounded allowlisted resident data stores (within 20 MiB)
     * are staged for encrypted Android Auto Backup and Device-to-Device Transfer.
     */
    var autoBackupResidentStoresEnabled: Boolean

    var mediaAutoPlayEnable: Boolean
    var mediaTentativeAutoPlay: Boolean

    /** World Map overlay: show people dots (nearby avatars & remote AGENT_LOCATIONS, default on). */
    var worldMapShowPeople: Boolean

    /** World Map overlay: show Infohubs and Telehubs (default on). */
    var worldMapShowInfohubs: Boolean

    /** World Map overlay: show Land for Sale parcels (default on). */
    var worldMapShowLandForSale: Boolean

    /** World Map overlay: show General (PG) Events (default on). */
    var worldMapShowGeneralEvents: Boolean

    /** World Map overlay: show Moderate Events (default on). */
    var worldMapShowModerateEvents: Boolean

    /** World Map overlay: show Adult Events (default off until resident opts in). */
    var worldMapShowAdultEvents: Boolean

    /** World Map overlay: show Photo Memories pins from the local snapshot journal (default on). */
    var worldMapShowPhotoMemories: Boolean

    /** World Map overlay: show Exploration Passport visited-region heatmap shading (default on). */
    var worldMapShowVisitedRegions: Boolean

    /** World Map overlay: show active contiguous route polyline and waypoints (default on). */
    var worldMapShowActiveRoute: Boolean
}

internal class PrefsMaturityAndPrivacyDelegate(
    private val host: PrefsStorageHost,
) : PrefsMaturityAndPrivacy {
    override var activeGridCacheKey: String
        get() = host.owner.activeGridCacheKey
        set(value) {
            host.owner.activeGridCacheKey = value
        }

    override var lastSyncedMaturityRating: String
        get() = loadLastSyncedMaturityRating()
        set(v) = saveLastSyncedMaturityRating(v)

    override fun loadLastSyncedMaturityRating(gridScope: String): String {
        val scope = host.owner.resolveGridScope(gridScope)
        val canonicalKey = "${Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope"
        if (host.sp.contains(canonicalKey)) {
            return host.sp.getString(canonicalKey, "") ?: ""
        }
        if (host.sp.contains(Prefs.KEY_ACCOUNT_MATURITY_RATING)) {
            val legacyValue = host.sp.getString(Prefs.KEY_ACCOUNT_MATURITY_RATING, "") ?: ""
            host.editPrefs {
                if (legacyValue.isNotBlank()) {
                    putString(canonicalKey, legacyValue)
                }
                remove(Prefs.KEY_ACCOUNT_MATURITY_RATING)
            }
            return legacyValue
        }
        return ""
    }

    override fun saveLastSyncedMaturityRating(
        rating: String,
        gridScope: String,
    ) {
        val scope = host.owner.resolveGridScope(gridScope)
        val canonicalKey = "${Prefs.KEY_ACCOUNT_MATURITY_RATING_V2_PREFIX}$scope"
        host.editPrefs {
            putString(canonicalKey, rating)
            if (host.sp.contains(Prefs.KEY_ACCOUNT_MATURITY_RATING)) {
                remove(Prefs.KEY_ACCOUNT_MATURITY_RATING)
            }
        }
    }

    override var privacyShieldManualEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, v) }

    override var pocketModeEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_POCKET_MODE_ENABLED, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_POCKET_MODE_ENABLED, v) }

    override var hideLookAtFromOthers: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS, v) }

    override var dontSendAnyLookAt: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_DONT_SEND_ANY, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_DONT_SEND_ANY, v) }

    override var showLookAtCrosshairs: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_CROSSHAIRS, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_CROSSHAIRS, v) }

    override var showLookAtNames: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_NAMES, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_NAMES, v) }

    override var hideOwnLookAtCrosshair: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_HIDE_OWN, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_HIDE_OWN, v) }

    override var showLookAtLines: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_LINES, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_LINES, v) }

    override var privatePointAtTarget: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_POINTAT_PRIVATE_TARGET, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_POINTAT_PRIVATE_TARGET, v) }

    override var showSelectionBeam: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_SHOW_SELECTION_BEAM, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_SHOW_SELECTION_BEAM, v) }

    override var systemSearchIndexingEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED, host.deviceTierDefaults.systemSearchIndexingEnabled)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED, v) }

    override var voiceShortcutsSyncEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_VOICE_SHORTCUTS_SYNC_ENABLED, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_VOICE_SHORTCUTS_SYNC_ENABLED, v) }

    override var voiceShortcutsConfirmRoutines: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_VOICE_SHORTCUTS_CONFIRM_ROUTINES, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_VOICE_SHORTCUTS_CONFIRM_ROUTINES, v) }

    override var autoBackupSettingsEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_AUTO_BACKUP_SETTINGS_ENABLED, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_AUTO_BACKUP_SETTINGS_ENABLED, v) }

    override var autoBackupResidentStoresEnabled: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_AUTO_BACKUP_RESIDENT_STORES_ENABLED, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_AUTO_BACKUP_RESIDENT_STORES_ENABLED, v) }

    override var mediaAutoPlayEnable: Boolean
        get() = host.sp.getBoolean("media_auto_play_enable", host.deviceTierDefaults.mediaAutoPlayEnable)
        set(v) = host.editPrefs { putBoolean("media_auto_play_enable", v) }

    override var mediaTentativeAutoPlay: Boolean
        get() = host.sp.getBoolean("media_tentative_auto_play", true)
        set(v) = host.editPrefs { putBoolean("media_tentative_auto_play", v) }

    override var worldMapShowPeople: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_PEOPLE, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_PEOPLE, v) }

    override var worldMapShowInfohubs: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_INFOHUBS, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_INFOHUBS, v) }

    override var worldMapShowLandForSale: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, v) }

    override var worldMapShowGeneralEvents: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, v) }

    override var worldMapShowModerateEvents: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, v) }

    override var worldMapShowAdultEvents: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_ADULT_EVENTS, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_ADULT_EVENTS, v) }

    override var worldMapShowPhotoMemories: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES, v) }

    override var worldMapShowVisitedRegions: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_VISITED_REGIONS, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_VISITED_REGIONS, v) }

    override var worldMapShowActiveRoute: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_ACTIVE_ROUTE, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_ACTIVE_ROUTE, v) }
}
