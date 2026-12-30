package app.linkpoint.viewer.data

import app.linkpoint.core.parcel.BanLineMode

/** Privacy Shield, LookAt/PointAt, chat bubbles, world overlays, LSL bridge, media autoplay, and crash reporting preferences. */
interface PrivacyAndSafetyPrefs {
    /** Show projected in-world `llSetText` object hover text labels over the 3D viewport. */
    var showHoverText: Boolean

    /** Show fading in-world overhead chat bubbles above speaking avatars (separate from Android OS IM notification bubbles). */
    var showChatBubbles: Boolean

    /** Opacity (`0.40f..1.00f`) of translucent in-world overhead chat bubbles. */
    var chatBubbleOpacity: Float

    /** Display duration in seconds (`5`, `12`, or `20`) before an in-world overhead chat bubble fades out. */
    var chatBubbleFadeSeconds: Int

    /** Also show in-world overhead chat bubbles above speaking scripted objects when overhead chat bubbles are enabled. */
    var showObjectChatBubbles: Boolean

    /** Render 3D and minimap parcel property boundary lines (`ParcelOverlay` west/south flags). */
    var showPropertyLines: Boolean

    /** Tint 3D terrain and minimap parcels by land ownership category. */
    var showLandOwners: Boolean

    /** Visibility mode for 40m 3D parcel ban-line fences (`hide`, `collision`, `proximity`). */
    var banLineMode: BanLineMode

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

    var mediaAutoPlayEnable: Boolean
    var mediaTentativeAutoPlay: Boolean

    /** Enable Firestorm/Linkpoint LSL Client Bridge auto-connect (default true). */
    var lslBridgeEnabled: Boolean

    /** Enable high-altitude Flight Assist boost above 200m up to 4096m (default false). */
    var lslBridgeFlightAssistEnabled: Boolean

    /** Enable anti-push MoveLock anchoring over the LSL bridge (default false). */
    var lslBridgeMoveLockEnabled: Boolean

    /** Temporarily release MoveLock while intentional directional movement occurs (default true). */
    var lslBridgeMoveLockAutoRelease: Boolean

    fun loadLslBridgeConfig(): app.linkpoint.core.tools.LslBridgeConfig

    /**
     * ID of the latest unacknowledged fatal/native crash report awaiting user review on LoginScreen.
     * Written via [setUnacknowledgedCrashIdSync] (`commit = true`) inside `UncaughtExceptionHandler` so
     * it is guaranteed to flush before the OS terminates the crashing process.
     */
    val unacknowledgedCrashId: String?

    /**
     * Async update using `apply()` for normal UI and background-worker paths.
     * Reserve [setUnacknowledgedCrashIdSync] (`commit = true`) strictly for the dying
     * `UncaughtExceptionHandler` path so the UI thread never blocks on disk flushes.
     */
    fun setUnacknowledgedCrashId(reportId: String?)

    fun setUnacknowledgedCrashIdSync(reportId: String?)
}

internal class PrefsPrivacyAndSafetyDelegate(
    private val storage: PrefsStorageHost,
) : PrivacyAndSafetyPrefs {
    override var showHoverText: Boolean
        get() = storage.sp.getBoolean("show_hover_text", true)
        set(v) = storage.editPrefs { putBoolean("show_hover_text", v) }

    override var showChatBubbles: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_SHOW_CHAT_BUBBLES, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_SHOW_CHAT_BUBBLES, v) }

    override var chatBubbleOpacity: Float
        get() = storage.sp.getFloat(Prefs.KEY_CHAT_BUBBLE_OPACITY, Prefs.DEFAULT_CHAT_BUBBLE_OPACITY)
            .coerceIn(Prefs.MIN_CHAT_BUBBLE_OPACITY, Prefs.MAX_CHAT_BUBBLE_OPACITY)
        set(v) = storage.editPrefs {
            putFloat(
                Prefs.KEY_CHAT_BUBBLE_OPACITY,
                v.coerceIn(Prefs.MIN_CHAT_BUBBLE_OPACITY, Prefs.MAX_CHAT_BUBBLE_OPACITY),
            )
        }

    override var chatBubbleFadeSeconds: Int
        get() = Prefs.sanitizeChatBubbleFadeSeconds(
            storage.sp.getInt(Prefs.KEY_CHAT_BUBBLE_FADE_SECONDS, Prefs.DEFAULT_CHAT_BUBBLE_FADE_SECONDS),
        )
        set(v) = storage.editPrefs {
            putInt(Prefs.KEY_CHAT_BUBBLE_FADE_SECONDS, Prefs.sanitizeChatBubbleFadeSeconds(v))
        }

    override var showObjectChatBubbles: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_SHOW_OBJECT_CHAT_BUBBLES, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_SHOW_OBJECT_CHAT_BUBBLES, v) }

    override var showPropertyLines: Boolean
        get() = storage.sp.getBoolean("show_property_lines", false)
        set(v) = storage.editPrefs { putBoolean("show_property_lines", v) }

    override var showLandOwners: Boolean
        get() = storage.sp.getBoolean("show_land_owners", false)
        set(v) = storage.editPrefs { putBoolean("show_land_owners", v) }

    override var banLineMode: BanLineMode
        get() = BanLineMode.byKey(storage.sp.getString("ban_line_mode", BanLineMode.HIDE.key))
        set(v) = storage.editPrefs { putString("ban_line_mode", v.key) }

    override var privacyShieldManualEnabled: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, v) }

    override var pocketModeEnabled: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_POCKET_MODE_ENABLED, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_POCKET_MODE_ENABLED, v) }

    override var hideLookAtFromOthers: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS, v) }

    override var dontSendAnyLookAt: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_LOOKAT_DONT_SEND_ANY, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_LOOKAT_DONT_SEND_ANY, v) }

    override var showLookAtCrosshairs: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_CROSSHAIRS, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_CROSSHAIRS, v) }

    override var showLookAtNames: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_NAMES, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_NAMES, v) }

    override var hideOwnLookAtCrosshair: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_LOOKAT_HIDE_OWN, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_LOOKAT_HIDE_OWN, v) }

    override var showLookAtLines: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_LOOKAT_SHOW_LINES, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_LOOKAT_SHOW_LINES, v) }

    override var privatePointAtTarget: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_POINTAT_PRIVATE_TARGET, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_POINTAT_PRIVATE_TARGET, v) }

    override var showSelectionBeam: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_SHOW_SELECTION_BEAM, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_SHOW_SELECTION_BEAM, v) }

    override var systemSearchIndexingEnabled: Boolean
        get() = storage.sp.getBoolean(
            Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED,
            storage.deviceTierDefaults.systemSearchIndexingEnabled,
        )
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_SYSTEM_SEARCH_INDEXING_ENABLED, v) }

    override var voiceShortcutsSyncEnabled: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_VOICE_SHORTCUTS_SYNC_ENABLED, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_VOICE_SHORTCUTS_SYNC_ENABLED, v) }

    override var voiceShortcutsConfirmRoutines: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_VOICE_SHORTCUTS_CONFIRM_ROUTINES, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_VOICE_SHORTCUTS_CONFIRM_ROUTINES, v) }

    override var autoBackupSettingsEnabled: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_AUTO_BACKUP_SETTINGS_ENABLED, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_AUTO_BACKUP_SETTINGS_ENABLED, v) }

    override var mediaAutoPlayEnable: Boolean
        get() = storage.sp.getBoolean("media_auto_play_enable", true)
        set(v) = storage.editPrefs { putBoolean("media_auto_play_enable", v) }

    override var mediaTentativeAutoPlay: Boolean
        get() = storage.sp.getBoolean("media_tentative_auto_play", true)
        set(v) = storage.editPrefs { putBoolean("media_tentative_auto_play", v) }

    override var lslBridgeEnabled: Boolean
        get() = storage.sp.getBoolean("lsl_bridge_enabled", true)
        set(v) = storage.editPrefs { putBoolean("lsl_bridge_enabled", v) }

    override var lslBridgeFlightAssistEnabled: Boolean
        get() = storage.sp.getBoolean("lsl_bridge_flight_assist_enabled", false)
        set(v) = storage.editPrefs { putBoolean("lsl_bridge_flight_assist_enabled", v) }

    override var lslBridgeMoveLockEnabled: Boolean
        get() = storage.sp.getBoolean("lsl_bridge_movelock_enabled", false)
        set(v) = storage.editPrefs { putBoolean("lsl_bridge_movelock_enabled", v) }

    override var lslBridgeMoveLockAutoRelease: Boolean
        get() = storage.sp.getBoolean("lsl_bridge_movelock_auto_release", true)
        set(v) = storage.editPrefs { putBoolean("lsl_bridge_movelock_auto_release", v) }

    override fun loadLslBridgeConfig(): app.linkpoint.core.tools.LslBridgeConfig = app.linkpoint.core.tools.LslBridgeConfig(
        enabled = lslBridgeEnabled,
        flightAssistEnabled = lslBridgeFlightAssistEnabled,
        moveLockEnabled = lslBridgeMoveLockEnabled,
        moveLockAutoRelease = lslBridgeMoveLockAutoRelease,
    ).normalized()

    override val unacknowledgedCrashId: String?
        get() = storage.sp.getString("bug_unacknowledged_crash_id", null)?.takeIf { it.isNotBlank() }

    override fun setUnacknowledgedCrashId(reportId: String?) {
        val normalized = reportId?.takeIf { it.isNotBlank() }
        if (normalized == unacknowledgedCrashId) return
        storage.editPrefs {
            if (normalized == null) {
                remove("bug_unacknowledged_crash_id")
            } else {
                putString("bug_unacknowledged_crash_id", normalized)
            }
        }
    }

    @android.annotation.SuppressLint("ApplySharedPref")
    override fun setUnacknowledgedCrashIdSync(reportId: String?) {
        storage.editPrefs(commit = true) {
            if (reportId.isNullOrBlank()) {
                remove("bug_unacknowledged_crash_id")
            } else {
                putString("bug_unacknowledged_crash_id", reportId)
            }
        }
    }
}
