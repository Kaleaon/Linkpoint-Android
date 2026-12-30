package app.linkpoint.viewer.data

/** 2D World HUD overlay layouts, cluster visibility toggles, minimap, and world map overlay preferences. */
interface HudOverlayPrefs {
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

    var miniMapVisible: Boolean
    var miniMapAutoCenter: Boolean
    var miniMapShowChatRings: Boolean
    var miniMapShowWhisperRing: Boolean
    var miniMapShowChatRing: Boolean
    var miniMapShowShoutRing: Boolean
    var miniMapShowObjects: Boolean
    var miniMapShowPropertyLines: Boolean
    var miniMapShowParcelsForSale: Boolean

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
}

internal class PrefsHudOverlayDelegate(
    private val storage: PrefsStorageHost,
) : HudOverlayPrefs {
    override var hudOverlayLayoutSettings: HudOverlayLayoutSettings
        get() = HudOverlayLayoutSettings(
            globalScale = storage.sp.getFloat("hud_global_scale", HudOverlayLayoutSettings.DEFAULT_GLOBAL_SCALE),
            horizontalPadding = storage.sp.getFloat("hud_padding_horizontal", HudOverlayLayoutSettings.DEFAULT_PADDING),
            topPadding = storage.sp.getFloat("hud_padding_top", HudOverlayLayoutSettings.DEFAULT_PADDING),
            bottomPadding = storage.sp.getFloat("hud_padding_bottom", HudOverlayLayoutSettings.DEFAULT_PADDING),
            clusterPositions = HudOverlayLayoutSettings.decodeClusterPositions(
                storage.sp.getString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS, null),
            ),
            landscapeClusterPositions = HudOverlayLayoutSettings.decodeClusterPositions(
                storage.sp.getString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE, null),
            ),
            topEssentialsScale = storage.sp.getFloat("hud_scale_top_essentials", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            movementPadScale = storage.sp.getFloat("hud_scale_movement_pad", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            actionClusterScale = storage.sp.getFloat("hud_scale_action_cluster", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            chatBarScale = storage.sp.getFloat("hud_scale_chat_bar", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            minimapScale = storage.sp.getFloat("hud_scale_minimap", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            perfOverlayScale = storage.sp.getFloat("hud_scale_perf_overlay", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            desktopCameraHudScale = storage.sp.getFloat("hud_scale_desktop_camera_hud", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            macroStripScale = storage.sp.getFloat("hud_scale_macro_strip", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            voiceCaptionsScale = storage.sp.getFloat("hud_scale_voice_captions", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            hopItineraryScale = storage.sp.getFloat("hud_scale_hop_itinerary", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            soundRadarScale = storage.sp.getFloat("hud_scale_sound_radar", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            sideToolbarScale = storage.sp.getFloat("hud_scale_side_toolbar", HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE),
            oneHandedMode = OneHandedHudMode.fromKey(storage.sp.getString(Prefs.KEY_HUD_ONE_HANDED_MODE, null)),
        ).normalized()
        set(v) {
            val normalized = v.normalized()
            val encodedPositions = HudOverlayLayoutSettings.encodeClusterPositions(normalized.clusterPositions)
            val encodedLandscapePositions = HudOverlayLayoutSettings.encodeClusterPositions(normalized.landscapeClusterPositions)
            storage.editPrefs {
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
        get() = storage.sp.getBoolean(Prefs.KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, HudClusterVisibilitySettings.DEFAULT_SHOW_TOP_ESSENTIALS_BAR)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_TOP_ESSENTIALS_BAR, v) }

    override var hudShowMovementPad: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_HUD_SHOW_MOVEMENT_PAD, HudClusterVisibilitySettings.DEFAULT_SHOW_MOVEMENT_PAD)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_MOVEMENT_PAD, v) }

    override var hudShowActionCluster: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_HUD_SHOW_ACTION_CLUSTER, HudClusterVisibilitySettings.DEFAULT_SHOW_ACTION_CLUSTER)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_ACTION_CLUSTER, v) }

    override var hudShowBottomChatBar: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_HUD_SHOW_BOTTOM_CHAT_BAR, HudClusterVisibilitySettings.DEFAULT_SHOW_BOTTOM_CHAT_BAR)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_BOTTOM_CHAT_BAR, v) }

    override var hudShowDesktopCameraHud: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, HudClusterVisibilitySettings.DEFAULT_SHOW_DESKTOP_CAMERA_HUD)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_DESKTOP_CAMERA_HUD, v) }

    override var hudShowHopItinerary: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_HUD_SHOW_HOP_ITINERARY, HudClusterVisibilitySettings.DEFAULT_SHOW_HOP_ITINERARY)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_HOP_ITINERARY, v) }

    override var hudShowInlineCamGfxOverlay: Boolean
        get() = storage.sp.getBoolean(
            Prefs.KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY,
            HudClusterVisibilitySettings.DEFAULT_SHOW_INLINE_CAM_GFX_OVERLAY,
        )
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_HUD_SHOW_INLINE_CAM_GFX_OVERLAY, v) }

    override var hudClusterVisibilitySettings: HudClusterVisibilitySettings
        get() = HudClusterVisibilitySettings(
            showTopEssentialsBar = hudShowTopEssentialsBar,
            showMovementPad = hudShowMovementPad,
            showActionCluster = hudShowActionCluster,
            showBottomChatBar = hudShowBottomChatBar,
            showMiniMap = miniMapVisible,
            performanceMonitorEnabled = storage.sp.getBoolean("performance_monitor_enabled", false),
            showRenderStats = storage.sp.getBoolean("show_render_stats", false),
            showLagMeter = storage.sp.getBoolean("show_lag_meter", false),
            showInlineCamGfxOverlay = hudShowInlineCamGfxOverlay,
            showDesktopCameraHud = hudShowDesktopCameraHud,
            showMacroStrip = storage.sp.getBoolean("hud_macro_strip_visible", true),
            showVoiceCaptions = storage.sp.getBoolean("voice_live_captions_enabled", false),
            showHopItinerary = hudShowHopItinerary,
            soundRadarMode = app.linkpoint.viewer.audio.SoundRadarMode.fromKey(
                storage.sp.getString("sound_radar_mode", app.linkpoint.viewer.audio.SoundRadarMode.AUTO_WHEN_MUTED.key),
            ),
        )
        set(v) {
            storage.editPrefs {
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

    override var miniMapVisible: Boolean
        get() = storage.sp.getBoolean("minimap_visible", false)
        set(v) = storage.editPrefs { putBoolean("minimap_visible", v) }

    override var miniMapAutoCenter: Boolean
        get() = storage.sp.getBoolean("minimap_auto_center", true)
        set(v) = storage.editPrefs { putBoolean("minimap_auto_center", v) }

    override var miniMapShowChatRings: Boolean
        get() = storage.sp.getBoolean("minimap_show_chat_rings", true)
        set(v) = storage.editPrefs { putBoolean("minimap_show_chat_rings", v) }

    override var miniMapShowWhisperRing: Boolean
        get() = storage.sp.getBoolean("minimap_show_whisper_ring", true)
        set(v) = storage.editPrefs { putBoolean("minimap_show_whisper_ring", v) }

    override var miniMapShowChatRing: Boolean
        get() = storage.sp.getBoolean("minimap_show_chat_ring", true)
        set(v) = storage.editPrefs { putBoolean("minimap_show_chat_ring", v) }

    override var miniMapShowShoutRing: Boolean
        get() = storage.sp.getBoolean("minimap_show_shout_ring", true)
        set(v) = storage.editPrefs { putBoolean("minimap_show_shout_ring", v) }

    override var miniMapShowObjects: Boolean
        get() = storage.sp.getBoolean("minimap_show_objects", false)
        set(v) = storage.editPrefs { putBoolean("minimap_show_objects", v) }

    override var miniMapShowPropertyLines: Boolean
        get() = storage.sp.getBoolean("minimap_show_property_lines", true)
        set(v) = storage.editPrefs { putBoolean("minimap_show_property_lines", v) }

    override var miniMapShowParcelsForSale: Boolean
        get() = storage.sp.getBoolean("minimap_show_parcels_for_sale", false)
        set(v) = storage.editPrefs { putBoolean("minimap_show_parcels_for_sale", v) }

    override var worldMapShowPeople: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_PEOPLE, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_PEOPLE, v) }

    override var worldMapShowInfohubs: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_INFOHUBS, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_INFOHUBS, v) }

    override var worldMapShowLandForSale: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_LAND_FOR_SALE, v) }

    override var worldMapShowGeneralEvents: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_GENERAL_EVENTS, v) }

    override var worldMapShowModerateEvents: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_MODERATE_EVENTS, v) }

    override var worldMapShowAdultEvents: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_ADULT_EVENTS, false)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_ADULT_EVENTS, v) }

    override var worldMapShowPhotoMemories: Boolean
        get() = storage.sp.getBoolean(Prefs.KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES, true)
        set(v) = storage.editPrefs { putBoolean(Prefs.KEY_WORLD_MAP_SHOW_PHOTO_MEMORIES, v) }
}
