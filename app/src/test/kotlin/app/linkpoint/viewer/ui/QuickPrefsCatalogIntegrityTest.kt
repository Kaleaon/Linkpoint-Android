package app.linkpoint.viewer.ui

import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class QuickPrefsCatalogIntegrityTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun catalogEntriesPreserveExactPrefKeysCountCategoriesAndOrdering() {
        val expectedKeys = listOf(
            // Graphics & Phototools (37)
            "draw_distance_meters",
            "max_avatar_complexity",
            "max_non_impostor_avatars",
            "avatar_lod_factor",
            "avatar_pbr_materials_mode",
            "avatar_draw_distance_meters",
            "max_local_lights",
            "max_attachments_per_avatar",
            "show_hover_text",
            "show_avatar_nameplates",
            "mesh_lod_factor",
            "max_drawn_objects",
            "avatar_physics_detail",
            "glow_on",
            "render_friends_only",
            "always_show_friends",
            "battery_saver_enabled",
            "frame_rate_cap",
            "governor_degradation_priority",
            "anisotropy_level",
            "effects_budget_tier",
            "bounce_light_level",
            "terrain_triplanar_enabled",
            "volumetric_clouds_enabled",
            "soft_shadow_pcss_enabled",
            "dynamic_resolution_enabled",
            "pbr_materials_enabled",
            "render_attached_lights",
            "dynamic_sky_ibl",
            "ssr_enabled",
            "adaptive_exposure",
            "show_property_lines",
            "show_land_owners",
            "ban_line_mode",
            "show_chat_bubbles",
            "show_render_stats",
            "show_lag_meter",
            // Appearance & UI (9)
            Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED,
            Prefs.KEY_LOOKAT_HIDE_FROM_OTHERS,
            Prefs.KEY_LOOKAT_DONT_SEND_ANY,
            Prefs.KEY_SHOW_SELECTION_BEAM,
            Prefs.KEY_POINTAT_PRIVATE_TARGET,
            Prefs.KEY_COMPACT_DENSITY_ENABLED,
            "large_type_enabled",
            "reduce_motion_enabled",
            "show_favorites_bar",
            // Controls & Audio (16)
            "master_muted",
            "ui_sounds_on",
            "spoken_readout_enabled",
            "handheld_gyro_enabled",
            "disable_camera_constraints",
            "flycam_enabled",
            "flycam_speed_mps",
            "flycam_feathering",
            "thumbstick_placement",
            "joystick_horizontal_mode",
            "double_tap_land_action",
            "world_map_double_tap_teleport",
            Prefs.KEY_HUD_ONE_HANDED_MODE,
            "haptic_feedback_enabled",
            "quick_touch_enabled",
            Prefs.KEY_PLAY_TYPING_ANIMATION,
            // Grids & Navigation (3)
            "auto_reconnect",
            Prefs.KEY_KEEP_WIFI_ON,
            Prefs.KEY_MAX_BANDWIDTH_KBPS,
            // Social & AO (1)
            "chat_logs_enabled",
            // Advanced & Storage (2)
            "performance_monitor_enabled",
            "developer_mode_enabled",
        )

        assertEquals(68, expectedKeys.size)
        assertEquals(expectedKeys.size, QuickPrefsCatalog.entries.size)
        assertEquals(expectedKeys, QuickPrefsCatalog.entries.map { it.prefKey })
        assertEquals(expectedKeys.toSet(), QuickPrefsCatalog.validPrefKeys)

        for (entry in QuickPrefsCatalog.entries) {
            val resolved = PrefsKeyRegistry.resolve(entry.prefKey)
            assertNotNull("Catalog entry ${entry.prefKey} must resolve in PrefsKeyRegistry", resolved)
            assertEquals(
                "Catalog entry ${entry.prefKey} category must match PrefsKeyRegistry",
                resolved!!.category,
                entry.category,
            )
            assertTrue("Catalog entry ${entry.prefKey} must have non-zero titleRes", entry.titleRes != 0)
        }

        assertEquals(
            listOf(
                "show_render_stats",
                "show_lag_meter",
                "performance_monitor_enabled",
                "developer_mode_enabled",
            ),
            QuickPrefsCatalog.developerOnlyPrefKeys,
        )
    }
}
