package app.linkpoint.viewer.data

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import java.util.UUID

interface PrefsHudAndControlsDomain : PrefsGridScope {
    /** Unified in-world Lag Meter pill and expandable Statistics HUD toggled from World Tools. */
    var showLagMeter: Boolean

    /** Controls whether World 3D HUD overlays render plain-language labels or raw technical telemetry. */
    var telemetryVerbosity: TelemetryVerbosity

    /** Controls self avatar and attachment visibility when camera is in Mouselook mode. */
    var mouselookSelfVisibility: MouselookSelfVisibility

    /** Legacy boolean accessor kept for backward compatibility; prefer [mouselookSelfVisibility]. */
    var hideSelfInMouselook: Boolean

    /** Controls whether worn HUD attachments remain visible and interactive while in Mouselook. */
    var showHudsInMouselook: Boolean

    /** Saved quick hover-height offset in meters (`-2.00..+2.00`) per avatar UUID, scoped per grid. */
    fun avatarHoverHeight(avatarId: UUID, gridScope: String = activeGridCacheKey): Float

    fun setAvatarHoverHeight(avatarId: UUID, zMeters: Float, gridScope: String = activeGridCacheKey)

    /** On-screen World movement pad mode (`DPAD` or `JOYSTICK`). */
    var movementControlStyle: MovementControlStyle

    /** Horizontal drag mapping for the on-screen touch joystick (`TURN` or `STRAFE`). */
    var joystickHorizontalMode: JoystickHorizontalMode

    /** Bottom-corner placement for the movement pad (`LEFT`, `RIGHT`, or `AUTO_HIDE`). */
    var thumbstickPlacement: ThumbstickPlacement

    /** 3D viewport double-tap land action (`NONE`, `AUTO_PILOT_WALK`, or `LOCAL_TELEPORT`). */
    var doubleTapLandAction: DoubleTapLandAction

    /** Global 3D HUD scale (0.50..1.75), viewport edge padding (0.00..0.30), per-cluster 2D HUD scale (0.75..1.40), and custom 2D cluster grid coordinates. */
    var hudOverlayLayoutSettings: HudOverlayLayoutSettings

    /** Per-cluster persisted visibility for the Top Essentials Bar on WorldScreen (defaults to visible). */
    var hudShowTopEssentialsBar: Boolean

    /** Per-cluster persisted visibility for the Movement Pad on WorldScreen (defaults to visible). */
    var hudShowMovementPad: Boolean

    /** Per-cluster persisted visibility for the Action Cluster (Fly/Cam/HUD) on WorldScreen (defaults to visible). */
    var hudShowActionCluster: Boolean

    /** Per-cluster persisted visibility for the Bottom Chat Bar on WorldScreen (defaults to visible). */
    var hudShowBottomChatBar: Boolean

    /** Persisted visibility for the floating desktop Camera Controls HUD on WorldScreen (defaults to visible). */
    var hudShowDesktopCameraHud: Boolean

    /** Persisted visibility for the Hop Itinerary HUD Pill on WorldScreen (defaults to visible when a tour is active). */
    var hudShowHopItinerary: Boolean

    /** Persisted opt-in visibility for the inline CAM/GFX overlay strip on WorldScreen (defaults to hidden). */
    var hudShowInlineCamGfxOverlay: Boolean

    /** Unified persisted visibility snapshot across all 2D World HUD clusters and secondary overlays. */
    var hudClusterVisibilitySettings: HudClusterVisibilitySettings
}

internal class PrefsHudAndControlsDelegate(
    private val host: PrefsStorageHost,
) : PrefsHudAndControlsDomain {
    override val activeGridCacheKey: String
        get() = host.prefs.activeGridCacheKey

    override var showLagMeter: Boolean
        get() = host.sp.getBoolean("show_lag_meter", false)
        set(v) = host.editPrefs { putBoolean("show_lag_meter", v) }

    override var telemetryVerbosity: TelemetryVerbosity
        get() = TelemetryVerbosity.fromKey(host.sp.getString(Prefs.KEY_TELEMETRY_VERBOSITY, TelemetryVerbosity.SIMPLE.storageKey))
        set(v) = host.editPrefs { putString(Prefs.KEY_TELEMETRY_VERBOSITY, v.storageKey) }

    override var mouselookSelfVisibility: MouselookSelfVisibility
        get() {
            val raw = host.sp.getString("mouselook_self_visibility", null)
            if (raw != null) return MouselookSelfVisibility.fromKey(raw)
            if (host.sp.contains("hide_self_in_mouselook")) {
                return if (host.sp.getBoolean("hide_self_in_mouselook", true)) {
                    MouselookSelfVisibility.HIDE_ALL
                } else {
                    MouselookSelfVisibility.SHOW_ALL
                }
            }
            return MouselookSelfVisibility.HIDE_ALL
        }
        set(v) = host.editPrefs {
            putString("mouselook_self_visibility", v.storageKey)
            putBoolean("hide_self_in_mouselook", v != MouselookSelfVisibility.SHOW_ALL)
        }

    override var hideSelfInMouselook: Boolean
        get() = mouselookSelfVisibility != MouselookSelfVisibility.SHOW_ALL
        set(v) {
            mouselookSelfVisibility = if (v) MouselookSelfVisibility.HIDE_ALL else MouselookSelfVisibility.SHOW_ALL
        }

    override var showHudsInMouselook: Boolean
        get() = host.sp.getBoolean("show_huds_in_mouselook", false)
        set(v) = host.editPrefs { putBoolean("show_huds_in_mouselook", v) }

    override fun avatarHoverHeight(avatarId: UUID, gridScope: String): Float {
        val scope = host.prefs.resolveGridScope(gridScope)
        val canonicalKey = "avatar_hover_z_${scope}_$avatarId"
        if (host.sp.contains(canonicalKey)) {
            return host.sp.getFloat(canonicalKey, 0f).coerceIn(-2.0f, 2.0f)
        }
        val legacyKey = "avatar_hover_z_$avatarId"
        if (host.sp.contains(legacyKey)) {
            val migrated = host.sp.getFloat(legacyKey, 0f).coerceIn(-2.0f, 2.0f)
            host.editPrefs {
                putFloat(canonicalKey, migrated)
                remove(legacyKey)
            }
            return migrated
        }
        return 0f
    }

    override fun setAvatarHoverHeight(avatarId: UUID, zMeters: Float, gridScope: String) {
        val scope = host.prefs.resolveGridScope(gridScope)
        val canonicalKey = "avatar_hover_z_${scope}_$avatarId"
        val legacyKey = "avatar_hover_z_$avatarId"
        val clamped = if (zMeters.isFinite()) zMeters.coerceIn(-2.0f, 2.0f) else 0f
        host.editPrefs {
            putFloat(canonicalKey, clamped)
            if (host.sp.contains(legacyKey)) {
                remove(legacyKey)
            }
        }
    }

    override var movementControlStyle: MovementControlStyle
        get() = MovementControlStyle.fromKey(host.sp.getString("movement_control_style", null))
        set(v) = host.editPrefs { putString("movement_control_style", v.name) }

    override var joystickHorizontalMode: JoystickHorizontalMode
        get() = JoystickHorizontalMode.fromKey(host.sp.getString("joystick_horizontal_mode", null))
        set(v) = host.editPrefs { putString("joystick_horizontal_mode", v.name) }

    override var thumbstickPlacement: ThumbstickPlacement
        get() = ThumbstickPlacement.fromKey(host.sp.getString("thumbstick_placement", null))
        set(v) = host.editPrefs { putString("thumbstick_placement", v.name) }

    override var doubleTapLandAction: DoubleTapLandAction
        get() = DoubleTapLandAction.fromKey(host.sp.getString("double_tap_land_action", null))
        set(v) = host.editPrefs { putString("double_tap_land_action", v.name) }

    override var hudOverlayLayoutSettings: HudOverlayLayoutSettings
        get() = HudOverlayLayoutSettings(
            globalScale = host.sp.getFloat("hud_global_scale", HudOverlayLayoutSettings.DEFAULT_GLOBAL_SCALE),
            horizontalPadding = host.sp.getFloat("hud_padding_horizontal", HudOverlayLayoutSettings.DEFAULT_PADDING),
            topPadding = host.sp.getFloat("hud_padding_top", HudOverlayLayoutSettings.DEFAULT_PADDING),
            bottomPadding = host.sp.getFloat("hud_padding_bottom", HudOverlayLayoutSettings.DEFAULT_PADDING),
            clusterPositions = HudOverlayLayoutSettings.decodeClusterPositions(
                host.sp.getString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS, null),
            ),
            landscapeClusterPositions = HudOverlayLayoutSettings.decodeClusterPositions(
                host.sp.getString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE, null),
            ),
            topEssentialsScale = host.sp.getFloat("hud_scale_top_essentials", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            movementPadScale = host.sp.getFloat("hud_scale_movement_pad", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            actionClusterScale = host.sp.getFloat("hud_scale_action_cluster", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            chatBarScale = host.sp.getFloat("hud_scale_chat_bar", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            minimapScale = host.sp.getFloat("hud_scale_minimap", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            perfOverlayScale = host.sp.getFloat("hud_scale_perf_overlay", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            desktopCameraHudScale = host.sp.getFloat("hud_scale_desktop_camera_hud", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            macroStripScale = host.sp.getFloat("hud_scale_macro_strip", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            voiceCaptionsScale = host.sp.getFloat("hud_scale_voice_captions", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            hopItineraryScale = host.sp.getFloat("hud_scale_hop_itinerary", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            soundRadarScale = host.sp.getFloat("hud_scale_sound_radar", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            sideToolbarScale = host.sp.getFloat("hud_scale_side_toolbar", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            oneHandedMode = OneHandedHudMode.fromKey(host.sp.getString(Prefs.KEY_HUD_ONE_HANDED_MODE, null)),
        ).normalized()
        set(v) {
            val normalized = v.normalized()
            val encodedPositions = HudOverlayLayoutSettings.encodeClusterPositions(normalized.clusterPositions)
            val encodedLandscapePositions = HudOverlayLayoutSettings.encodeClusterPositions(normalized.landscapeClusterPositions)
            host.editPrefs {
                putFloat("hud_global_scale", normalized.globalScale)
                putFloat("hud_padding_horizontal", normalized.horizontalPadding)
                putFloat("hud_padding_top", normalized.topPadding)
                putFloat("hud_padding_bottom", normalized.bottomPadding)
                if (encodedPositions.isEmpty()) {
                    remove(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS)
                } else {
                    putString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS, encodedPositions)
                }
                if (encodedLandscapePositions.isEmpty()) {
                    remove(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE)
                } else {
                    putString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE, encodedLandscapePositions)
                }
                putFloat("hud_scale_top_essentials", normalized.topEssentialsScale)
                putFloat("hud_scale_movement_pad", normalized.movementPadScale)
                putFloat("hud_scale_action_cluster", normalized.actionClusterScale)
                putFloat("hud_scale_chat_bar", normalized.chatBarScale)
                putFloat("hud_scale_minimap", normalized.minimapScale)
                putFloat("hud_scale_perf_overlay", normalized.perfOverlayScale)
                putFloat("hud_scale_desktop_camera_hud", normalized.desktopCameraHudScale)
                putFloat("hud_scale_macro_strip", normalized.macroStripScale)
                putFloat("hud_scale_voice_captions", normalized.voiceCaptionsScale)
                putFloat("hud_scale_hop_itinerary", normalized.hopItineraryScale)
                putFloat("hud_scale_sound_radar", normalized.soundRadarScale)
                putFloat("hud_scale_side_toolbar", normalized.sideToolbarScale)
                putString(Prefs.KEY_HUD_ONE_HANDED_MODE, normalized.oneHandedMode.key)
            }
        }

    override var hudShowTopEssentialsBar: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, HudClusterVisibilitySettings.DEFAULT_SHOW_TOP_ESSENTIALS_BAR)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, v) }

    override var hudShowMovementPad: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_HUD_SHOW_MOVEMENT_PAD, HudClusterVisibilitySettings.DEFAULT_SHOW_MOVEMENT_PAD)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_MOVEMENT_PAD, v) }

    override var hudShowActionCluster: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_HUD_SHOW_ACTION_CLUSTER, HudClusterVisibilitySettings.DEFAULT_SHOW_ACTION_CLUSTER)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_ACTION_CLUSTER, v) }

    override var hudShowBottomChatBar: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_HUD_SHOW_BOTTOM_CHAT_BAR, HudClusterVisibilitySettings.DEFAULT_SHOW_BOTTOM_CHAT_BAR)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_BOTTOM_CHAT_BAR, v) }

    override var hudShowDesktopCameraHud: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, HudClusterVisibilitySettings.DEFAULT_SHOW_DESKTOP_CAMERA_HUD)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, v) }

    override var hudShowHopItinerary: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_HUD_SHOW_HOP_ITINERARY, HudClusterVisibilitySettings.DEFAULT_SHOW_HOP_ITINERARY)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_HOP_ITINERARY, v) }

    override var hudShowInlineCamGfxOverlay: Boolean
        get() = host.sp.getBoolean(
            Prefs.KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY,
            HudClusterVisibilitySettings.DEFAULT_SHOW_INLINE_CAM_GFX_OVERLAY,
        )
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY, v) }

    override var hudClusterVisibilitySettings: HudClusterVisibilitySettings
        get() = HudClusterVisibilitySettings(
            showTopEssentialsBar = hudShowTopEssentialsBar,
            showMovementPad = hudShowMovementPad,
            showActionCluster = hudShowActionCluster,
            showBottomChatBar = hudShowBottomChatBar,
            showMiniMap = host.prefs.miniMapVisible,
            performanceMonitorEnabled = host.prefs.performanceMonitorEnabled,
            showRenderStats = host.prefs.showRenderStats,
            showLagMeter = showLagMeter,
            showInlineCamGfxOverlay = hudShowInlineCamGfxOverlay,
            showDesktopCameraHud = hudShowDesktopCameraHud,
            showMacroStrip = host.prefs.hudMacroStripVisible,
            showVoiceCaptions = host.prefs.voiceLiveCaptionsEnabled,
            showHopItinerary = hudShowHopItinerary,
            soundRadarMode = host.prefs.soundRadarMode,
        )
        set(v) {
            host.editPrefs {
                putBoolean(Prefs.KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, v.showTopEssentialsBar)
                putBoolean(Prefs.KEY_HUD_SHOW_MOVEMENT_PAD, v.showMovementPad)
                putBoolean(Prefs.KEY_HUD_SHOW_ACTION_CLUSTER, v.showActionCluster)
                putBoolean(Prefs.KEY_HUD_SHOW_BOTTOM_CHAT_BAR, v.showBottomChatBar)
                putBoolean("minimap_visible", v.showMiniMap)
                putBoolean("performance_monitor_enabled", v.performanceMonitorEnabled)
                putBoolean("show_render_stats", v.showRenderStats)
                putBoolean("show_lag_meter", v.showLagMeter)
                putBoolean(Prefs.KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY, v.showInlineCamGfxOverlay)
                putBoolean(Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, v.showDesktopCameraHud)
                putBoolean("hud_macro_strip_visible", v.showMacroStrip)
                putBoolean("voice_live_captions_enabled", v.showVoiceCaptions)
                putBoolean(Prefs.KEY_HUD_SHOW_HOP_ITINERARY, v.showHopItinerary)
                putString("sound_radar_mode", v.soundRadarMode.key)
            }
        }
}
