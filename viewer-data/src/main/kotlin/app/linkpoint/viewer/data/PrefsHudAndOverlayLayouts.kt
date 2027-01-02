package app.linkpoint.viewer.data

import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.MiniMapNavigation

/** World viewport overlays, movement controls, HUD layout/visibility, and minimap preference facade. */
interface PrefsHudAndOverlayLayouts {
    /** Show projected in-world `llSetText` object hover text labels over the 3D viewport. */
    var showHoverText: Boolean

    /** Show projected nearby avatar nameplates over the 3D viewport (still gated by RLVa `shownames`). */
    var showAvatarNameplates: Boolean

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

    /** Unified in-world Lag Meter pill and expandable Statistics HUD toggled from World Tools. */
    var showLagMeter: Boolean

    /** On-screen World movement pad mode (`DPAD` or `JOYSTICK`). */
    var movementControlStyle: MovementControlStyle

    /** Horizontal drag mapping for the on-screen touch joystick (`TURN` or `STRAFE`). */
    var joystickHorizontalMode: JoystickHorizontalMode

    /** Bottom-corner placement for the movement pad (`LEFT`, `RIGHT`, or `AUTO_HIDE`). */
    var thumbstickPlacement: ThumbstickPlacement

    /** 3D viewport double-tap land action (`NONE`, `AUTO_PILOT_WALK`, or `LOCAL_TELEPORT`). */
    var doubleTapLandAction: DoubleTapLandAction

    /** Automatically engage avatar flight on local and cross-region teleport arrivals when allowed. */
    var alwaysFlyAfterTeleport: Boolean

    /** Whether double-tapping an online region tile on the World Map immediately starts a teleport. */
    var worldMapDoubleTapTeleport: Boolean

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

    /** Persisted master visibility for the Performance Overlays cluster on WorldScreen (defaults to visible so sub-overlay toggles remain active). */
    var hudShowPerformanceOverlays: Boolean

    /** Unified persisted visibility snapshot across all 2D World HUD clusters and secondary overlays. */
    var hudClusterVisibilitySettings: HudClusterVisibilitySettings

    var miniMapVisible: Boolean
    var miniMapSpanMeters: Float
    var miniMapRotateWithCamera: Boolean
    var miniMapAutoCenter: Boolean
    var miniMapShowChatRings: Boolean
    var miniMapShowWhisperRing: Boolean
    var miniMapShowChatRing: Boolean
    var miniMapShowShoutRing: Boolean
    var miniMapShowObjects: Boolean
    var miniMapShowPropertyLines: Boolean
    var miniMapShowParcelsForSale: Boolean
}

internal class PrefsHudAndOverlayLayoutsDelegate(
    private val host: PrefsStorageHost,
) : PrefsHudAndOverlayLayouts {
    override var showHoverText: Boolean
        get() = host.sp.getBoolean("show_hover_text", true)
        set(v) = host.editPrefs { putBoolean("show_hover_text", v) }

    override var showAvatarNameplates: Boolean
        get() = host.owner.avatarNameplateMode.isEnabled
        set(v) = host.owner.setLegacyShowAvatarNameplates(v)

    override var showChatBubbles: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_SHOW_CHAT_BUBBLES, true)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_SHOW_CHAT_BUBBLES, v) }

    override var chatBubbleOpacity: Float
        get() = host.sp.getFloat(Prefs.KEY_CHAT_BUBBLE_OPACITY, Prefs.DEFAULT_CHAT_BUBBLE_OPACITY)
            .coerceIn(Prefs.MIN_CHAT_BUBBLE_OPACITY, Prefs.MAX_CHAT_BUBBLE_OPACITY)
        set(v) = host.editPrefs {
            putFloat(
                Prefs.KEY_CHAT_BUBBLE_OPACITY,
                v.coerceIn(Prefs.MIN_CHAT_BUBBLE_OPACITY, Prefs.MAX_CHAT_BUBBLE_OPACITY),
            )
        }

    override var chatBubbleFadeSeconds: Int
        get() = Prefs.sanitizeChatBubbleFadeSeconds(
            host.sp.getInt(Prefs.KEY_CHAT_BUBBLE_FADE_SECONDS, Prefs.DEFAULT_CHAT_BUBBLE_FADE_SECONDS),
        )
        set(v) = host.editPrefs {
            putInt(Prefs.KEY_CHAT_BUBBLE_FADE_SECONDS, Prefs.sanitizeChatBubbleFadeSeconds(v))
        }

    override var showObjectChatBubbles: Boolean
        get() = host.sp.getBoolean(Prefs.KEY_SHOW_OBJECT_CHAT_BUBBLES, false)
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_SHOW_OBJECT_CHAT_BUBBLES, v) }

    override var showPropertyLines: Boolean
        get() = host.sp.getBoolean("show_property_lines", false)
        set(v) = host.editPrefs { putBoolean("show_property_lines", v) }

    override var showLandOwners: Boolean
        get() = host.sp.getBoolean("show_land_owners", false)
        set(v) = host.editPrefs { putBoolean("show_land_owners", v) }

    override var banLineMode: BanLineMode
        get() = BanLineMode.byKey(host.sp.getString("ban_line_mode", BanLineMode.HIDE.key))
        set(v) = host.editPrefs { putString("ban_line_mode", v.key) }

    override var showLagMeter: Boolean
        get() = host.sp.getBoolean("show_lag_meter", false)
        set(v) = host.editPrefs { putBoolean("show_lag_meter", v) }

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

    override var alwaysFlyAfterTeleport: Boolean
        get() = host.sp.getBoolean("always_fly_after_teleport", false)
        set(v) = host.editPrefs { putBoolean("always_fly_after_teleport", v) }

    override var worldMapDoubleTapTeleport: Boolean
        get() = host.sp.getBoolean("world_map_double_tap_teleport", true)
        set(v) = host.editPrefs { putBoolean("world_map_double_tap_teleport", v) }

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
            gridDensity = Hud2dGridDensity.fromKey(host.sp.getString(Prefs.KEY_HUD_2D_GRID_DENSITY, null)),
            snapToGrid = host.sp.getBoolean(Prefs.KEY_HUD_2D_SNAP_TO_GRID, HudOverlayLayoutSettings.DEFAULT_SNAP_TO_GRID),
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
                putString(Prefs.KEY_HUD_2D_GRID_DENSITY, normalized.gridDensity.key)
                putBoolean(Prefs.KEY_HUD_2D_SNAP_TO_GRID, normalized.snapToGrid)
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

    override var hudShowPerformanceOverlays: Boolean
        get() = host.sp.getBoolean(
            Prefs.KEY_HUD_SHOW_PERFORMANCE_OVERLAYS,
            HudClusterVisibilitySettings.DEFAULT_PERFORMANCE_OVERLAYS_MASTER_VISIBLE,
        )
        set(v) = host.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_PERFORMANCE_OVERLAYS, v) }

    override var hudClusterVisibilitySettings: HudClusterVisibilitySettings
        get() = HudClusterVisibilitySettings(
            showTopEssentialsBar = hudShowTopEssentialsBar,
            showMovementPad = hudShowMovementPad,
            showActionCluster = hudShowActionCluster,
            showBottomChatBar = hudShowBottomChatBar,
            showMiniMap = miniMapVisible,
            performanceOverlaysMasterVisible = hudShowPerformanceOverlays,
            performanceMonitorEnabled = host.owner.performanceMonitorEnabled,
            showRenderStats = host.owner.showRenderStats,
            showLagMeter = showLagMeter,
            showInlineCamGfxOverlay = hudShowInlineCamGfxOverlay,
            showDesktopCameraHud = hudShowDesktopCameraHud,
            showMacroStrip = host.owner.hudMacroStripVisible,
            showVoiceCaptions = host.owner.voiceLiveCaptionsEnabled,
            showHopItinerary = hudShowHopItinerary,
            soundRadarMode = host.owner.soundRadarMode,
        )
        set(v) {
            host.editPrefs {
                putBoolean(Prefs.KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, v.showTopEssentialsBar)
                putBoolean(Prefs.KEY_HUD_SHOW_MOVEMENT_PAD, v.showMovementPad)
                putBoolean(Prefs.KEY_HUD_SHOW_ACTION_CLUSTER, v.showActionCluster)
                putBoolean(Prefs.KEY_HUD_SHOW_BOTTOM_CHAT_BAR, v.showBottomChatBar)
                putBoolean("minimap_visible", v.showMiniMap)
                putBoolean(Prefs.KEY_HUD_SHOW_PERFORMANCE_OVERLAYS, v.performanceOverlaysMasterVisible)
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

    override var miniMapVisible: Boolean
        get() = host.sp.getBoolean("minimap_visible", false)
        set(v) = host.editPrefs { putBoolean("minimap_visible", v) }

    override var miniMapSpanMeters: Float
        get() = MiniMapNavigation.clampSpanMeters(
            host.sp.getFloat("minimap_span_meters", MiniMapNavigation.DEFAULT_SPAN_METERS),
        )
        set(v) = host.editPrefs {
            putFloat("minimap_span_meters", MiniMapNavigation.clampSpanMeters(v))
        }

    override var miniMapRotateWithCamera: Boolean
        get() = host.sp.getBoolean("minimap_rotate_with_camera", true)
        set(v) = host.editPrefs { putBoolean("minimap_rotate_with_camera", v) }

    override var miniMapAutoCenter: Boolean
        get() = host.sp.getBoolean("minimap_auto_center", true)
        set(v) = host.editPrefs { putBoolean("minimap_auto_center", v) }

    override var miniMapShowChatRings: Boolean
        get() = host.sp.getBoolean("minimap_show_chat_rings", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_chat_rings", v) }

    override var miniMapShowWhisperRing: Boolean
        get() = host.sp.getBoolean("minimap_show_whisper_ring", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_whisper_ring", v) }

    override var miniMapShowChatRing: Boolean
        get() = host.sp.getBoolean("minimap_show_chat_ring", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_chat_ring", v) }

    override var miniMapShowShoutRing: Boolean
        get() = host.sp.getBoolean("minimap_show_shout_ring", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_shout_ring", v) }

    override var miniMapShowObjects: Boolean
        get() = host.sp.getBoolean("minimap_show_objects", false)
        set(v) = host.editPrefs { putBoolean("minimap_show_objects", v) }

    override var miniMapShowPropertyLines: Boolean
        get() = host.sp.getBoolean("minimap_show_property_lines", true)
        set(v) = host.editPrefs { putBoolean("minimap_show_property_lines", v) }

    override var miniMapShowParcelsForSale: Boolean
        get() = host.sp.getBoolean("minimap_show_parcels_for_sale", false)
        set(v) = host.editPrefs { putBoolean("minimap_show_parcels_for_sale", v) }
}
