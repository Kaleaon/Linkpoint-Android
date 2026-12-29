package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.MeshAnomalyType
import app.linkpoint.core.diagnostics.MeshAssetSourceKind
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.CombatLogEventKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GridSearchLandType
import app.linkpoint.core.model.GridSearchPlaceCategory
import app.linkpoint.core.model.GridSearchSortOrder
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.MeanCollisionType
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.ParcelCategory
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.model.WearableCategory
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRailEasing
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.PoseJointSpec
import app.linkpoint.core.scene.ShapeSliderSpec
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.StudioLightPlacement
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearableTextureSlotSpec
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.LinkService
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.shortLabelRes
import app.linkpoint.viewer.world.GraphicsPreset

/**
 * Exhaustive `:app` string-resource mappers for pure-JVM `:core` enums.
 *
 * `:core` remains Android-free; every mapper uses an exhaustive `when (this)` without `else`
 * so adding a new enum entry fails compilation until localized.
 */

@StringRes
fun AbuseReportCategory.labelRes(): Int = when (this) {
    AbuseReportCategory.AGE_PLAY -> R.string.enum_abuse_report_category_age_play
    AbuseReportCategory.AGE_ADULT_ON_TEEN -> R.string.enum_abuse_report_category_age_adult_on_teen
    AbuseReportCategory.ASSAULT_COMBAT_SANDBOX -> R.string.enum_abuse_report_category_assault_combat_sandbox
    AbuseReportCategory.ASSAULT_SAFE_AREA -> R.string.enum_abuse_report_category_assault_safe_area
    AbuseReportCategory.ASSAULT_SHOOTING_PUSHING -> R.string.enum_abuse_report_category_assault_shooting_pushing
    AbuseReportCategory.DISCLOSURE_REAL_WORLD_INFO -> R.string.enum_abuse_report_category_disclosure_real_world_info
    AbuseReportCategory.DISCLOSURE_MONITORING_CONVERSATIONS -> R.string.enum_abuse_report_category_disclosure_monitoring_conversations
    AbuseReportCategory.DISCLOSURE_POSTED_LOGS -> R.string.enum_abuse_report_category_disclosure_posted_logs
    AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES -> R.string.enum_abuse_report_category_disturbing_peace_region_resources
    AbuseReportCategory.DISTURBING_PEACE_EXCESSIVE_SCRIPTS -> R.string.enum_abuse_report_category_disturbing_peace_excessive_scripts
    AbuseReportCategory.DISTURBING_PEACE_OBJECT_LITTERING -> R.string.enum_abuse_report_category_disturbing_peace_object_littering
    AbuseReportCategory.DISTURBING_PEACE_REPETITIVE_SPAM -> R.string.enum_abuse_report_category_disturbing_peace_repetitive_spam
    AbuseReportCategory.DISTURBING_PEACE_ADVERT_SPAM -> R.string.enum_abuse_report_category_disturbing_peace_advert_spam
    AbuseReportCategory.FRAUD_LINDEN_DOLLAR -> R.string.enum_abuse_report_category_fraud_linden_dollar
    AbuseReportCategory.FRAUD_LAND -> R.string.enum_abuse_report_category_fraud_land
    AbuseReportCategory.FRAUD_PYRAMID_SCHEME -> R.string.enum_abuse_report_category_fraud_pyramid_scheme
    AbuseReportCategory.FRAUD_US_DOLLAR -> R.string.enum_abuse_report_category_fraud_us_dollar
    AbuseReportCategory.HARASSMENT_AD_FARMS -> R.string.enum_abuse_report_category_harassment_ad_farms
    AbuseReportCategory.HARASSMENT_DEFAMATION -> R.string.enum_abuse_report_category_harassment_defamation
    AbuseReportCategory.HARASSMENT_IMPEDING_MOVEMENT -> R.string.enum_abuse_report_category_harassment_impeding_movement
    AbuseReportCategory.HARASSMENT_SEXUAL -> R.string.enum_abuse_report_category_harassment_sexual
    AbuseReportCategory.HARASSMENT_SOLICITATIONS -> R.string.enum_abuse_report_category_harassment_solicitations
    AbuseReportCategory.HARASSMENT_VERBAL_ABUSE -> R.string.enum_abuse_report_category_harassment_verbal_abuse
    AbuseReportCategory.INDECENCY_OFFENSIVE_CONTENT -> R.string.enum_abuse_report_category_indecency_offensive_content
    AbuseReportCategory.INDECENCY_AVATAR_NAME -> R.string.enum_abuse_report_category_indecency_avatar_name
    AbuseReportCategory.INDECENCY_MATURE_IN_PG -> R.string.enum_abuse_report_category_indecency_mature_in_pg
    AbuseReportCategory.INDECENCY_INAPPROPRIATE_IN_MATURE -> R.string.enum_abuse_report_category_indecency_inappropriate_in_mature
    AbuseReportCategory.IP_CONTENT_REMOVAL -> R.string.enum_abuse_report_category_ip_content_removal
    AbuseReportCategory.IP_COPYBOT -> R.string.enum_abuse_report_category_ip_copybot
    AbuseReportCategory.INTOLERANCE -> R.string.enum_abuse_report_category_intolerance
    AbuseReportCategory.LAND_ENCROACHMENT_OBJECTS -> R.string.enum_abuse_report_category_land_encroachment_objects
    AbuseReportCategory.LAND_ENCROACHMENT_PARTICLES -> R.string.enum_abuse_report_category_land_encroachment_particles
    AbuseReportCategory.LAND_ENCROACHMENT_TREES -> R.string.enum_abuse_report_category_land_encroachment_trees
    AbuseReportCategory.WAGERING_GAMBLING -> R.string.enum_abuse_report_category_wagering_gambling
    AbuseReportCategory.OTHER -> R.string.enum_abuse_report_category_other
}

@StringRes
fun AoSlot.labelRes(): Int = when (this) {
    AoSlot.STAND -> R.string.enum_ao_slot_stand
    AoSlot.WALK -> R.string.enum_ao_slot_walk
    AoSlot.RUN -> R.string.enum_ao_slot_run
    AoSlot.FLY -> R.string.enum_ao_slot_fly
    AoSlot.FLY_SLOW -> R.string.enum_ao_slot_fly_slow
    AoSlot.HOVER -> R.string.enum_ao_slot_hover
    AoSlot.FLY_UP -> R.string.enum_ao_slot_fly_up
    AoSlot.FLY_DOWN -> R.string.enum_ao_slot_fly_down
    AoSlot.SIT -> R.string.enum_ao_slot_sit
    AoSlot.GROUND_SIT -> R.string.enum_ao_slot_ground_sit
    AoSlot.PRE_JUMP -> R.string.enum_ao_slot_pre_jump
    AoSlot.JUMP -> R.string.enum_ao_slot_jump
    AoSlot.FALL -> R.string.enum_ao_slot_fall
    AoSlot.LAND -> R.string.enum_ao_slot_land
    AoSlot.SOFT_LAND -> R.string.enum_ao_slot_soft_land
    AoSlot.CROUCH -> R.string.enum_ao_slot_crouch
    AoSlot.CROUCH_WALK -> R.string.enum_ao_slot_crouch_walk
    AoSlot.TURN_LEFT -> R.string.enum_ao_slot_turn_left
    AoSlot.TURN_RIGHT -> R.string.enum_ao_slot_turn_right
    AoSlot.SWIM_IDLE -> R.string.enum_ao_slot_swim_idle
    AoSlot.SWIM_FORWARD -> R.string.enum_ao_slot_swim_forward
    AoSlot.SWIM_UP -> R.string.enum_ao_slot_swim_up
    AoSlot.SWIM_DOWN -> R.string.enum_ao_slot_swim_down
    AoSlot.TYPING -> R.string.enum_ao_slot_typing
}

@StringRes
fun AoSlot.shortLabelRes(): Int = when (this) {
    AoSlot.STAND -> R.string.enum_ao_slot_stand_short_label
    AoSlot.WALK -> R.string.enum_ao_slot_walk_short_label
    AoSlot.RUN -> R.string.enum_ao_slot_run_short_label
    AoSlot.FLY -> R.string.enum_ao_slot_fly_short_label
    AoSlot.FLY_SLOW -> R.string.enum_ao_slot_fly_slow_short_label
    AoSlot.HOVER -> R.string.enum_ao_slot_hover_short_label
    AoSlot.FLY_UP -> R.string.enum_ao_slot_fly_up_short_label
    AoSlot.FLY_DOWN -> R.string.enum_ao_slot_fly_down_short_label
    AoSlot.SIT -> R.string.enum_ao_slot_sit_short_label
    AoSlot.GROUND_SIT -> R.string.enum_ao_slot_ground_sit_short_label
    AoSlot.PRE_JUMP -> R.string.enum_ao_slot_pre_jump_short_label
    AoSlot.JUMP -> R.string.enum_ao_slot_jump_short_label
    AoSlot.FALL -> R.string.enum_ao_slot_fall_short_label
    AoSlot.LAND -> R.string.enum_ao_slot_land_short_label
    AoSlot.SOFT_LAND -> R.string.enum_ao_slot_soft_land_short_label
    AoSlot.CROUCH -> R.string.enum_ao_slot_crouch_short_label
    AoSlot.CROUCH_WALK -> R.string.enum_ao_slot_crouch_walk_short_label
    AoSlot.TURN_LEFT -> R.string.enum_ao_slot_turn_left_short_label
    AoSlot.TURN_RIGHT -> R.string.enum_ao_slot_turn_right_short_label
    AoSlot.SWIM_IDLE -> R.string.enum_ao_slot_swim_idle_short_label
    AoSlot.SWIM_FORWARD -> R.string.enum_ao_slot_swim_forward_short_label
    AoSlot.SWIM_UP -> R.string.enum_ao_slot_swim_up_short_label
    AoSlot.SWIM_DOWN -> R.string.enum_ao_slot_swim_down_short_label
    AoSlot.TYPING -> R.string.enum_ao_slot_typing_short_label
}

@StringRes
fun AoSitOverrideMode.labelRes(): Int = when (this) {
    AoSitOverrideMode.OFF -> R.string.world_ao_sit_mode_off
    AoSitOverrideMode.SMART -> R.string.world_ao_sit_mode_smart
    AoSitOverrideMode.ALWAYS -> R.string.world_ao_sit_mode_always
}

@StringRes
fun AoSitOverrideMode.summaryRes(): Int = when (this) {
    AoSitOverrideMode.OFF -> R.string.world_ao_sit_mode_off_summary
    AoSitOverrideMode.SMART -> R.string.world_ao_sit_mode_smart_summary
    AoSitOverrideMode.ALWAYS -> R.string.world_ao_sit_mode_always_summary
}

@StringRes
fun AssetBlacklistType.labelRes(): Int = when (this) {
    AssetBlacklistType.OBJECT -> R.string.enum_asset_blacklist_type_object
    AssetBlacklistType.AVATAR -> R.string.enum_asset_blacklist_type_avatar
    AssetBlacklistType.TEXTURE -> R.string.enum_asset_blacklist_type_texture
    AssetBlacklistType.SOUND -> R.string.enum_asset_blacklist_type_sound
}

@StringRes
fun BugReportSeverity.labelRes(): Int = when (this) {
    BugReportSeverity.FATAL_CRASH -> R.string.enum_bug_report_severity_fatal_crash
    BugReportSeverity.NATIVE_OR_ANR -> R.string.enum_bug_report_severity_native_or_anr
    BugReportSeverity.RENDERER_ERROR -> R.string.enum_bug_report_severity_renderer_error
    BugReportSeverity.NETWORK_ERROR -> R.string.enum_bug_report_severity_network_error
    BugReportSeverity.NON_FATAL_ERROR -> R.string.enum_bug_report_severity_non_fatal_error
    BugReportSeverity.USER_FEEDBACK -> R.string.enum_bug_report_severity_user_feedback
}

@StringRes
fun BugReportStatus.labelRes(): Int = when (this) {
    BugReportStatus.PENDING -> R.string.enum_bug_report_status_pending
    BugReportStatus.SENT -> R.string.enum_bug_report_status_sent
    BugReportStatus.FAILED -> R.string.enum_bug_report_status_failed
    BugReportStatus.DISMISSED -> R.string.enum_bug_report_status_dismissed
}

@StringRes
fun CacheBucket.labelRes(): Int = when (this) {
    CacheBucket.SOUNDS -> R.string.enum_cache_bucket_sounds
    CacheBucket.STREAMING -> R.string.enum_cache_bucket_streaming
    CacheBucket.TEXTURES -> R.string.enum_cache_bucket_textures
    CacheBucket.MESHES_ASSETS -> R.string.enum_cache_bucket_meshes_assets
    CacheBucket.GLTF_ASSETS -> R.string.enum_cache_bucket_gltf_assets
    CacheBucket.DOWNLOADS -> R.string.enum_cache_bucket_downloads
}

@StringRes
fun CacheBucket.descriptionRes(): Int = when (this) {
    CacheBucket.SOUNDS -> R.string.enum_cache_bucket_sounds_description
    CacheBucket.STREAMING -> R.string.enum_cache_bucket_streaming_description
    CacheBucket.TEXTURES -> R.string.enum_cache_bucket_textures_description
    CacheBucket.MESHES_ASSETS -> R.string.enum_cache_bucket_meshes_assets_description
    CacheBucket.GLTF_ASSETS -> R.string.enum_cache_bucket_gltf_assets_description
    CacheBucket.DOWNLOADS -> R.string.enum_cache_bucket_downloads_description
}

@StringRes
fun CameraMode.labelRes(): Int = when (this) {
    CameraMode.ORBIT -> R.string.enum_camera_mode_orbit
    CameraMode.MOUSELOOK -> R.string.enum_camera_mode_mouselook
    CameraMode.FOCUS -> R.string.enum_camera_mode_focus
    CameraMode.FREE_PAN -> R.string.enum_camera_mode_free_pan
}

@StringRes
fun CameraSnapPreset.labelRes(): Int = when (this) {
    CameraSnapPreset.BEHIND -> R.string.enum_camera_snap_preset_behind
    CameraSnapPreset.SHOULDER -> R.string.enum_camera_snap_preset_shoulder
    CameraSnapPreset.FRONT -> R.string.enum_camera_snap_preset_front
    CameraSnapPreset.LEFT -> R.string.enum_camera_snap_preset_left
    CameraSnapPreset.RIGHT -> R.string.enum_camera_snap_preset_right
    CameraSnapPreset.OVERHEAD -> R.string.enum_camera_snap_preset_overhead
}

@StringRes
fun CombatLogEventKind.labelRes(): Int = when (this) {
    CombatLogEventKind.DAMAGE -> R.string.world_combat_log_detail_damage
    CombatLogEventKind.HEAL -> R.string.world_combat_log_detail_heal
    CombatLogEventKind.COLLISION -> R.string.world_combat_log_detail_collision
    CombatLogEventKind.DEATH -> R.string.world_combat_log_detail_death
    CombatLogEventKind.RESET -> R.string.world_combat_log_detail_reset
}

@StringRes
fun ConnectionState.labelRes(): Int = when (this) {
    ConnectionState.DISCONNECTED -> R.string.service_status_disconnected
    ConnectionState.CONNECTING -> R.string.shell_login_connecting
    ConnectionState.CONNECTED -> R.string.service_status_connected
    ConnectionState.RECONNECTING -> R.string.shell_root_reconnecting
    ConnectionState.LOGGING_OUT -> R.string.shell_root_logging_out
}

@StringRes
fun GridSearchLandType.labelRes(): Int = when (this) {
    GridSearchLandType.ALL -> R.string.enum_grid_search_land_type_all
    GridSearchLandType.AUCTION -> R.string.enum_grid_search_land_type_auction
    GridSearchLandType.MAINLAND -> R.string.enum_grid_search_land_type_mainland
    GridSearchLandType.ESTATE -> R.string.enum_grid_search_land_type_estate
}

@StringRes
fun GridSearchPlaceCategory.labelRes(): Int = when (this) {
    GridSearchPlaceCategory.ANY -> R.string.enum_grid_search_place_category_any
    GridSearchPlaceCategory.LINDEN -> R.string.enum_grid_search_place_category_linden
    GridSearchPlaceCategory.ADULT -> R.string.enum_grid_search_place_category_adult
    GridSearchPlaceCategory.ARTS -> R.string.enum_grid_search_place_category_arts
    GridSearchPlaceCategory.BUSINESS -> R.string.enum_grid_search_place_category_business
    GridSearchPlaceCategory.EDUCATIONAL -> R.string.enum_grid_search_place_category_educational
    GridSearchPlaceCategory.GAMING -> R.string.enum_grid_search_place_category_gaming
    GridSearchPlaceCategory.HANGOUT -> R.string.enum_grid_search_place_category_hangout
    GridSearchPlaceCategory.NEWCOMER -> R.string.enum_grid_search_place_category_newcomer
    GridSearchPlaceCategory.PARK -> R.string.enum_grid_search_place_category_park
    GridSearchPlaceCategory.RESIDENTIAL -> R.string.enum_grid_search_place_category_residential
    GridSearchPlaceCategory.SHOPPING -> R.string.enum_grid_search_place_category_shopping
    GridSearchPlaceCategory.STAGE -> R.string.enum_grid_search_place_category_stage
    GridSearchPlaceCategory.OTHER -> R.string.enum_grid_search_place_category_other
    GridSearchPlaceCategory.RENTAL -> R.string.enum_grid_search_place_category_rental
}

@StringRes
fun ParcelCategory.labelRes(): Int = when (this) {
    ParcelCategory.NONE -> R.string.enum_parcel_category_none
    ParcelCategory.LINDEN -> R.string.enum_parcel_category_linden
    ParcelCategory.ADULT -> R.string.enum_parcel_category_adult
    ParcelCategory.ARTS -> R.string.enum_parcel_category_arts
    ParcelCategory.BUSINESS -> R.string.enum_parcel_category_business
    ParcelCategory.EDUCATIONAL -> R.string.enum_parcel_category_educational
    ParcelCategory.GAMING -> R.string.enum_parcel_category_gaming
    ParcelCategory.HANGOUT -> R.string.enum_parcel_category_hangout
    ParcelCategory.NEWCOMER -> R.string.enum_parcel_category_newcomer
    ParcelCategory.PARK -> R.string.enum_parcel_category_park
    ParcelCategory.RESIDENTIAL -> R.string.enum_parcel_category_residential
    ParcelCategory.SHOPPING -> R.string.enum_parcel_category_shopping
    ParcelCategory.STAGE -> R.string.enum_parcel_category_stage
    ParcelCategory.OTHER -> R.string.enum_parcel_category_other
    ParcelCategory.RENTAL -> R.string.enum_parcel_category_rental
}

@StringRes
fun GridSearchSortOrder.labelRes(): Int = when (this) {
    GridSearchSortOrder.DEFAULT -> R.string.enum_grid_search_sort_order_default
    GridSearchSortOrder.PRICE_ASC -> R.string.enum_grid_search_sort_order_price_asc
    GridSearchSortOrder.PRICE_DESC -> R.string.enum_grid_search_sort_order_price_desc
    GridSearchSortOrder.PER_METER_ASC -> R.string.enum_grid_search_sort_order_per_meter_asc
    GridSearchSortOrder.AREA_DESC -> R.string.enum_grid_search_sort_order_area_desc
    GridSearchSortOrder.NAME_ASC -> R.string.enum_grid_search_sort_order_name_asc
    GridSearchSortOrder.DWELL_DESC -> R.string.enum_grid_search_sort_order_dwell_desc
}

@StringRes
fun GridSearchTab.labelRes(): Int = when (this) {
    GridSearchTab.PLACES -> R.string.enum_grid_search_tab_places
    GridSearchTab.LAND_SALES -> R.string.enum_grid_search_tab_land_sales
    GridSearchTab.EVENTS -> R.string.enum_grid_search_tab_events
    GridSearchTab.GROUPS -> R.string.enum_grid_search_tab_groups
    GridSearchTab.PEOPLE -> R.string.enum_grid_search_tab_people
    GridSearchTab.CLASSIFIEDS -> R.string.enum_grid_search_tab_classifieds
}

@StringRes
fun MaturityRating.labelRes(): Int = when (this) {
    MaturityRating.GENERAL -> R.string.enum_maturity_rating_general
    MaturityRating.MODERATE -> R.string.enum_maturity_rating_moderate
    MaturityRating.ADULT -> R.string.enum_maturity_rating_adult
}

@StringRes
fun McpAccessScope.labelRes(): Int = when (this) {
    McpAccessScope.LOOPBACK -> R.string.enum_mcp_access_scope_loopback
    McpAccessScope.LAN -> R.string.enum_mcp_access_scope_lan
    McpAccessScope.REMOTE_PUBLIC -> R.string.enum_mcp_access_scope_remote_public
    McpAccessScope.INTERNET_RELAY -> R.string.enum_mcp_access_scope_internet_relay
}

@StringRes
fun McpAccessScope.summaryRes(): Int = when (this) {
    McpAccessScope.LOOPBACK -> R.string.enum_mcp_access_scope_loopback_summary
    McpAccessScope.LAN -> R.string.enum_mcp_access_scope_lan_summary
    McpAccessScope.REMOTE_PUBLIC -> R.string.enum_mcp_access_scope_remote_public_summary
    McpAccessScope.INTERNET_RELAY -> R.string.enum_mcp_access_scope_internet_relay_summary
}

@StringRes
fun McpAuditDecision.labelRes(): Int = when (this) {
    McpAuditDecision.ALLOWED -> R.string.enum_mcp_audit_decision_allowed
    McpAuditDecision.APPROVED_ONCE -> R.string.enum_mcp_audit_decision_approved_once
    McpAuditDecision.APPROVED_SESSION -> R.string.enum_mcp_audit_decision_approved_session
    McpAuditDecision.DENIED_BY_POLICY -> R.string.enum_mcp_audit_decision_denied_by_policy
    McpAuditDecision.DENIED_BY_USER -> R.string.enum_mcp_audit_decision_denied_by_user
    McpAuditDecision.TIMED_OUT -> R.string.enum_mcp_audit_decision_timed_out
    McpAuditDecision.KILLED -> R.string.enum_mcp_audit_decision_killed
    McpAuditDecision.ERROR -> R.string.enum_mcp_audit_decision_error
}

@StringRes
fun McpPermissionProfile.labelRes(): Int = when (this) {
    McpPermissionProfile.SAFE_DEFAULT -> R.string.enum_mcp_permission_profile_safe_default
    McpPermissionProfile.INTERACTIVE_ASK -> R.string.enum_mcp_permission_profile_interactive_ask
    McpPermissionProfile.FULL_APP_TEST -> R.string.enum_mcp_permission_profile_full_app_test
    McpPermissionProfile.FULL_CONTROL -> R.string.enum_mcp_permission_profile_full_control
}

@StringRes
fun McpPermissionProfile.descriptionRes(): Int = when (this) {
    McpPermissionProfile.SAFE_DEFAULT -> R.string.enum_mcp_permission_profile_safe_default_description
    McpPermissionProfile.INTERACTIVE_ASK -> R.string.enum_mcp_permission_profile_interactive_ask_description
    McpPermissionProfile.FULL_APP_TEST -> R.string.enum_mcp_permission_profile_full_app_test_description
    McpPermissionProfile.FULL_CONTROL -> R.string.enum_mcp_permission_profile_full_control_description
}

@StringRes
fun McpToolCategory.labelRes(): Int = when (this) {
    McpToolCategory.READ_ONLY -> R.string.enum_mcp_tool_category_read_only
    McpToolCategory.APP_CONTROL -> R.string.enum_mcp_tool_category_app_control
    McpToolCategory.TESTING -> R.string.enum_mcp_tool_category_testing
    McpToolCategory.NAVIGATION -> R.string.enum_mcp_tool_category_navigation
    McpToolCategory.SOCIAL -> R.string.enum_mcp_tool_category_social
    McpToolCategory.CREATIVE -> R.string.enum_mcp_tool_category_creative
    McpToolCategory.WORLD_BUILD -> R.string.enum_mcp_tool_category_world_build
}

@StringRes
fun McpToolPermission.labelRes(): Int = when (this) {
    McpToolPermission.OFF -> R.string.enum_mcp_tool_permission_off
    McpToolPermission.ASK -> R.string.enum_mcp_tool_permission_ask
    McpToolPermission.ALLOW -> R.string.enum_mcp_tool_permission_allow
}

@StringRes
fun MeanCollisionType.descriptionRes(): Int = when (this) {
    MeanCollisionType.NONE -> R.string.enum_mean_collision_type_none_description
    MeanCollisionType.BUMP -> R.string.enum_mean_collision_type_bump_description
    MeanCollisionType.PUSH_OBJECT -> R.string.enum_mean_collision_type_push_object_description
    MeanCollisionType.SELECTED_OBJECT -> R.string.enum_mean_collision_type_selected_object_description
    MeanCollisionType.SCRIPTED_OBJECT -> R.string.enum_mean_collision_type_scripted_object_description
    MeanCollisionType.PHYSICAL_OBJECT -> R.string.enum_mean_collision_type_physical_object_description
    MeanCollisionType.UNKNOWN -> R.string.enum_mean_collision_type_unknown_description
}

@StringRes
fun MeshAnomalyType.labelRes(): Int = when (this) {
    MeshAnomalyType.REVERSED_NORMALS -> R.string.enum_mesh_anomaly_type_reversed_normals
    MeshAnomalyType.DEGENERATE_NORMALS -> R.string.enum_mesh_anomaly_type_degenerate_normals
    MeshAnomalyType.INVERTED_UV_COORDS -> R.string.enum_mesh_anomaly_type_inverted_uv_coords
    MeshAnomalyType.OUT_OF_RANGE_UVS -> R.string.enum_mesh_anomaly_type_out_of_range_uvs
    MeshAnomalyType.NEGATIVE_OBJECT_SCALE -> R.string.enum_mesh_anomaly_type_negative_object_scale
    MeshAnomalyType.NEGATIVE_BIND_SHAPE_DETERMINANT -> R.string.enum_mesh_anomaly_type_negative_bind_shape_determinant
    MeshAnomalyType.NEGATIVE_INVERSE_BIND_DETERMINANT -> R.string.enum_mesh_anomaly_type_negative_inverse_bind_determinant
    MeshAnomalyType.NEGATIVE_TEXTURE_ENTRY_REPEATS -> R.string.enum_mesh_anomaly_type_negative_texture_entry_repeats
}

@StringRes
fun MeshAssetSourceKind.labelRes(): Int = when (this) {
    MeshAssetSourceKind.LLMESH -> R.string.enum_mesh_asset_source_kind_llmesh
    MeshAssetSourceKind.SCULPT -> R.string.enum_mesh_asset_source_kind_sculpt
    MeshAssetSourceKind.PRIM_VOLUME -> R.string.enum_mesh_asset_source_kind_prim_volume
    MeshAssetSourceKind.AVATAR_BODY -> R.string.enum_mesh_asset_source_kind_avatar_body
}

@StringRes
fun MuteType.labelRes(): Int = when (this) {
    MuteType.BY_NAME -> R.string.enum_mute_type_by_name
    MuteType.AGENT -> R.string.enum_mute_type_agent
    MuteType.OBJECT -> R.string.enum_mute_type_object
    MuteType.GROUP -> R.string.enum_mute_type_group
    MuteType.EXTERNAL -> R.string.enum_mute_type_external
}

@StringRes
fun PhotoLookFilter.labelRes(): Int = when (this) {
    PhotoLookFilter.NEUTRAL -> R.string.enum_photo_look_filter_neutral
    PhotoLookFilter.GOLDEN_FILM -> R.string.enum_photo_look_filter_golden_film
    PhotoLookFilter.NOIR -> R.string.enum_photo_look_filter_noir
    PhotoLookFilter.CYBER_NEON -> R.string.enum_photo_look_filter_cyber_neon
    PhotoLookFilter.PASTEL_DREAM -> R.string.enum_photo_look_filter_pastel_dream
    PhotoLookFilter.ARCTIC_FROST -> R.string.enum_photo_look_filter_arctic_frost
}

@StringRes
fun PoseBoneGroup.labelRes(): Int = when (this) {
    PoseBoneGroup.HEAD_SPINE -> R.string.enum_pose_bone_group_head_spine
    PoseBoneGroup.FACE -> R.string.enum_pose_bone_group_face
    PoseBoneGroup.LEFT_ARM -> R.string.enum_pose_bone_group_left_arm
    PoseBoneGroup.RIGHT_ARM -> R.string.enum_pose_bone_group_right_arm
    PoseBoneGroup.LEGS -> R.string.enum_pose_bone_group_legs
    PoseBoneGroup.HANDS -> R.string.enum_pose_bone_group_hands
}

@StringRes
fun CameraRailEasing.labelRes(): Int = when (this) {
    CameraRailEasing.LINEAR -> R.string.enum_camera_rail_easing_linear
    CameraRailEasing.EASE_IN_OUT -> R.string.enum_camera_rail_easing_ease_in_out
    CameraRailEasing.EASE_IN -> R.string.enum_camera_rail_easing_ease_in
    CameraRailEasing.EASE_OUT -> R.string.enum_camera_rail_easing_ease_out
}

@StringRes
fun LinkService.labelRes(): Int = when (this) {
    LinkService.TELEGRAM -> R.string.enum_link_service_telegram
    LinkService.DISCORD -> R.string.enum_link_service_discord
    LinkService.WEB -> R.string.enum_link_service_web
}

@StringRes
fun PoseJointSpec.labelRes(): Int = when (boneName) {
    "mHead" -> R.string.enum_pose_joint_head
    "mNeck" -> R.string.enum_pose_joint_neck
    "mChest" -> R.string.enum_pose_joint_chest
    "mTorso" -> R.string.enum_pose_joint_torso
    "mPelvis" -> R.string.enum_pose_joint_pelvis
    "mFaceJaw" -> R.string.enum_pose_joint_face_jaw
    "mFaceLipCornerLeft" -> R.string.enum_pose_joint_face_lip_corner_left
    "mFaceLipCornerRight" -> R.string.enum_pose_joint_face_lip_corner_right
    "mFaceLipUpperCenter" -> R.string.enum_pose_joint_face_lip_upper_center
    "mFaceLipLowerCenter" -> R.string.enum_pose_joint_face_lip_lower_center
    "mFaceEyeLidUpperLeft" -> R.string.enum_pose_joint_face_eyelid_upper_left
    "mFaceEyeLidUpperRight" -> R.string.enum_pose_joint_face_eyelid_upper_right
    "mFaceEyeLidLowerLeft" -> R.string.enum_pose_joint_face_eyelid_lower_left
    "mFaceEyeLidLowerRight" -> R.string.enum_pose_joint_face_eyelid_lower_right
    "mFaceEyebrowInnerLeft" -> R.string.enum_pose_joint_face_eyebrow_inner_left
    "mFaceEyebrowInnerRight" -> R.string.enum_pose_joint_face_eyebrow_inner_right
    "mFaceEyebrowCenterLeft" -> R.string.enum_pose_joint_face_eyebrow_center_left
    "mFaceEyebrowCenterRight" -> R.string.enum_pose_joint_face_eyebrow_center_right
    "mFaceEyebrowOuterLeft" -> R.string.enum_pose_joint_face_eyebrow_outer_left
    "mFaceEyebrowOuterRight" -> R.string.enum_pose_joint_face_eyebrow_outer_right
    "mFaceCheekUpperLeft" -> R.string.enum_pose_joint_face_cheek_upper_left
    "mFaceCheekUpperRight" -> R.string.enum_pose_joint_face_cheek_upper_right
    "mFaceCheekLowerLeft" -> R.string.enum_pose_joint_face_cheek_lower_left
    "mFaceCheekLowerRight" -> R.string.enum_pose_joint_face_cheek_lower_right
    "mCollarLeft" -> R.string.enum_pose_joint_collar_left
    "mShoulderLeft" -> R.string.enum_pose_joint_shoulder_left
    "mElbowLeft" -> R.string.enum_pose_joint_elbow_left
    "mWristLeft" -> R.string.enum_pose_joint_wrist_left
    "mCollarRight" -> R.string.enum_pose_joint_collar_right
    "mShoulderRight" -> R.string.enum_pose_joint_shoulder_right
    "mElbowRight" -> R.string.enum_pose_joint_elbow_right
    "mWristRight" -> R.string.enum_pose_joint_wrist_right
    "mHipLeft" -> R.string.enum_pose_joint_hip_left
    "mKneeLeft" -> R.string.enum_pose_joint_knee_left
    "mAnkleLeft" -> R.string.enum_pose_joint_ankle_left
    "mHipRight" -> R.string.enum_pose_joint_hip_right
    "mKneeRight" -> R.string.enum_pose_joint_knee_right
    "mAnkleRight" -> R.string.enum_pose_joint_ankle_right
    "mHandIndex1Left" -> R.string.enum_pose_joint_hand_index_left
    "mHandThumb1Left" -> R.string.enum_pose_joint_hand_thumb_left
    "mHandIndex1Right" -> R.string.enum_pose_joint_hand_index_right
    "mHandThumb1Right" -> R.string.enum_pose_joint_hand_thumb_right
    else -> R.string.enum_pose_joint_head
}

@StringRes
fun PrimPreset.labelRes(): Int = when (this) {
    PrimPreset.BOX -> R.string.enum_prim_preset_box
    PrimPreset.CYLINDER -> R.string.enum_prim_preset_cylinder
    PrimPreset.PRISM -> R.string.enum_prim_preset_prism
    PrimPreset.SPHERE -> R.string.enum_prim_preset_sphere
    PrimPreset.TORUS -> R.string.enum_prim_preset_torus
    PrimPreset.TUBE -> R.string.enum_prim_preset_tube
    PrimPreset.RING -> R.string.enum_prim_preset_ring
}

@StringRes
fun StudioBackdropMode.labelRes(): Int = when (this) {
    StudioBackdropMode.WORLD -> R.string.enum_studio_backdrop_mode_world
    StudioBackdropMode.STUDIO_BLACK -> R.string.enum_studio_backdrop_mode_studio_black
    StudioBackdropMode.STUDIO_WHITE -> R.string.enum_studio_backdrop_mode_studio_white
    StudioBackdropMode.CHROMA_GREEN -> R.string.enum_studio_backdrop_mode_chroma_green
    StudioBackdropMode.SOFT_SLATE -> R.string.enum_studio_backdrop_mode_soft_slate
    StudioBackdropMode.CAMERA_PASSTHROUGH -> R.string.enum_studio_backdrop_mode_camera_passthrough
}

@StringRes
fun TurnaroundPreset.labelRes(): Int = when (this) {
    TurnaroundPreset.LOOKBOOK_4 -> R.string.phototools_turnaround_preset_4
    TurnaroundPreset.VENDOR_6 -> R.string.phototools_turnaround_preset_6
    TurnaroundPreset.ORBIT_360_8 -> R.string.phototools_turnaround_preset_8
}

@StringRes
fun StudioLightPlacement.labelRes(): Int = when (this) {
    StudioLightPlacement.KEY -> R.string.enum_studio_light_placement_key
    StudioLightPlacement.FILL -> R.string.enum_studio_light_placement_fill
    StudioLightPlacement.FRONT -> R.string.enum_studio_light_placement_front
    StudioLightPlacement.OVERHEAD -> R.string.enum_studio_light_placement_overhead
}

@StringRes
fun TerraformAction.labelRes(): Int = when (this) {
    TerraformAction.FLATTEN -> R.string.enum_terraform_action_flatten
    TerraformAction.RAISE -> R.string.enum_terraform_action_raise
    TerraformAction.LOWER -> R.string.enum_terraform_action_lower
    TerraformAction.SMOOTH -> R.string.enum_terraform_action_smooth
    TerraformAction.NOISE -> R.string.enum_terraform_action_noise
    TerraformAction.REVERT -> R.string.enum_terraform_action_revert
}

@StringRes
fun ToneMapperCurve.labelRes(): Int = when (this) {
    ToneMapperCurve.NEUTRAL -> R.string.enum_tone_mapper_curve_neutral
    ToneMapperCurve.ACES -> R.string.enum_tone_mapper_curve_aces
    ToneMapperCurve.FILMIC -> R.string.enum_tone_mapper_curve_filmic
    ToneMapperCurve.AGX -> R.string.enum_tone_mapper_curve_agx
    ToneMapperCurve.AGX_PUNCHY -> R.string.enum_tone_mapper_curve_agx_punchy
    ToneMapperCurve.AGX_GOLDEN -> R.string.enum_tone_mapper_curve_agx_golden
    ToneMapperCurve.PBR_NEUTRAL -> R.string.enum_tone_mapper_curve_pbr_neutral
    ToneMapperCurve.LINEAR -> R.string.enum_tone_mapper_curve_linear
}

@StringRes
fun WearableCategory.labelRes(): Int = when (this) {
    WearableCategory.BODY_PART -> R.string.enum_wearable_category_body_part
    WearableCategory.CLOTHING -> R.string.enum_wearable_category_clothing
    WearableCategory.BOM_COMPOSITE -> R.string.enum_wearable_category_bom_composite
}

@StringRes
fun WearableType.labelRes(): Int = when (this) {
    WearableType.SHAPE -> R.string.enum_wearable_type_shape
    WearableType.SKIN -> R.string.enum_wearable_type_skin
    WearableType.HAIR -> R.string.enum_wearable_type_hair
    WearableType.EYES -> R.string.enum_wearable_type_eyes
    WearableType.SHIRT -> R.string.enum_wearable_type_shirt
    WearableType.PANTS -> R.string.enum_wearable_type_pants
    WearableType.SHOES -> R.string.enum_wearable_type_shoes
    WearableType.SOCKS -> R.string.enum_wearable_type_socks
    WearableType.JACKET -> R.string.enum_wearable_type_jacket
    WearableType.GLOVES -> R.string.enum_wearable_type_gloves
    WearableType.UNDERSHIRT -> R.string.enum_wearable_type_undershirt
    WearableType.UNDERPANTS -> R.string.enum_wearable_type_underpants
    WearableType.SKIRT -> R.string.enum_wearable_type_skirt
    WearableType.ALPHA -> R.string.enum_wearable_type_alpha
    WearableType.TATTOO -> R.string.enum_wearable_type_tattoo
    WearableType.PHYSICS -> R.string.enum_wearable_type_physics
    WearableType.UNIVERSAL -> R.string.enum_wearable_type_universal
}

@StringRes
fun WeatherPreset.labelRes(): Int = when (this) {
    WeatherPreset.CLEAR -> R.string.enum_weather_preset_clear
    WeatherPreset.LIGHT_RAIN -> R.string.enum_weather_preset_light_rain
    WeatherPreset.THUNDERSTORM -> R.string.enum_weather_preset_thunderstorm
    WeatherPreset.GENTLE_SNOW -> R.string.enum_weather_preset_gentle_snow
    WeatherPreset.BLIZZARD -> R.string.enum_weather_preset_blizzard
    WeatherPreset.MISTY_FOG -> R.string.enum_weather_preset_misty_fog
    WeatherPreset.NORTHERN_LIGHTS -> R.string.enum_weather_preset_northern_lights
}

/**
 * Centralized `@StringRes` display-label mappers for canonical sky preset keys and routine
 * step parameter keys. Canonical internal keys (e.g. `"Golden Hour"`, `"light_rain"`) remain
 * unchanged in persisted state, host APIs, MCP payloads, and Compose test tags.
 */
@StringRes
fun skyPresetLabelResOrNull(presetKey: String): Int? = when (presetKey.trim().lowercase()) {
    "region" -> R.string.world_quick_prefs_sky_preset_region
    "sunrise" -> R.string.world_quick_prefs_sky_preset_sunrise
    "midday" -> R.string.world_quick_prefs_sky_preset_midday
    "golden hour", "golden_hour" -> R.string.world_quick_prefs_sky_preset_golden_hour
    "portrait" -> R.string.world_quick_prefs_sky_preset_portrait
    "sunset" -> R.string.world_quick_prefs_sky_preset_sunset
    "midnight" -> R.string.world_quick_prefs_sky_preset_midnight
    "custom" -> R.string.world_quick_prefs_sky_preset_custom
    else -> null
}

@StringRes
fun skyPresetLabelRes(presetKey: String): Int = skyPresetLabelResOrNull(presetKey) ?: R.string.world_quick_prefs_sky_preset_region

fun routinePresenceStatusOrNull(presetKey: String): PresenceStatus? = when (presetKey.trim().lowercase()) {
    "online" -> PresenceStatus.ONLINE
    "away" -> PresenceStatus.AWAY
    "busy" -> PresenceStatus.BUSY
    else -> null
}

@StringRes
fun routinePresenceLabelRes(presetKey: String): Int = (routinePresenceStatusOrNull(presetKey) ?: PresenceStatus.ONLINE).shortLabelRes()

@StringRes
fun routineCameraPresetLabelResOrNull(presetKey: String): Int? = when (presetKey.trim().lowercase()) {
    "behind" -> CameraSnapPreset.BEHIND.labelRes()
    "shoulder" -> CameraSnapPreset.SHOULDER.labelRes()
    "front" -> CameraSnapPreset.FRONT.labelRes()
    "left" -> CameraSnapPreset.LEFT.labelRes()
    "right" -> CameraSnapPreset.RIGHT.labelRes()
    "overhead" -> CameraSnapPreset.OVERHEAD.labelRes()
    "reset" -> R.string.automation_camera_preset_reset
    else -> null
}

@StringRes
fun routineCameraPresetLabelRes(presetKey: String): Int = routineCameraPresetLabelResOrNull(presetKey) ?: CameraSnapPreset.BEHIND.labelRes()

@StringRes
fun routineWeatherPresetLabelResOrNull(presetKey: String): Int? = when (presetKey.trim().lowercase()) {
    "clear" -> WeatherPreset.CLEAR.labelRes()
    "light_rain" -> WeatherPreset.LIGHT_RAIN.labelRes()
    "thunderstorm" -> WeatherPreset.THUNDERSTORM.labelRes()
    "gentle_snow" -> WeatherPreset.GENTLE_SNOW.labelRes()
    "blizzard" -> WeatherPreset.BLIZZARD.labelRes()
    "misty_fog" -> WeatherPreset.MISTY_FOG.labelRes()
    "northern_lights" -> WeatherPreset.NORTHERN_LIGHTS.labelRes()
    else -> null
}

@StringRes
fun routineWeatherPresetLabelRes(presetKey: String): Int = routineWeatherPresetLabelResOrNull(presetKey) ?: WeatherPreset.CLEAR.labelRes()

@StringRes
fun routineGraphicsPresetLabelResOrNull(presetKey: String): Int? = when (presetKey.trim().lowercase()) {
    "low" -> GraphicsPreset.LOW.labelRes
    "low_mid" -> GraphicsPreset.LOW_MID.labelRes
    "mid", "medium" -> GraphicsPreset.MID.labelRes
    "mid_high" -> GraphicsPreset.MID_HIGH.labelRes
    "high" -> GraphicsPreset.HIGH.labelRes
    "high_ultra" -> GraphicsPreset.HIGH_ULTRA.labelRes
    "ultra" -> GraphicsPreset.ULTRA.labelRes
    else -> null
}

@StringRes
fun routineGraphicsPresetLabelRes(presetKey: String): Int = routineGraphicsPresetLabelResOrNull(presetKey) ?: GraphicsPreset.MID.labelRes

/**
 * Maps standard Second Life attachment point IDs (`1..55`, matching `AttachmentPoints.ALL`) to
 * localized `@StringRes` display labels, or returns `null` for non-positive or unknown point IDs.
 */
@StringRes
fun attachmentPointLabelResOrNull(pointId: Int): Int? = when (pointId) {
    1 -> R.string.enum_attachment_point_chest
    2 -> R.string.enum_attachment_point_skull
    3 -> R.string.enum_attachment_point_left_shoulder
    4 -> R.string.enum_attachment_point_right_shoulder
    5 -> R.string.enum_attachment_point_left_hand
    6 -> R.string.enum_attachment_point_right_hand
    7 -> R.string.enum_attachment_point_left_foot
    8 -> R.string.enum_attachment_point_right_foot
    9 -> R.string.enum_attachment_point_spine
    10 -> R.string.enum_attachment_point_pelvis
    11 -> R.string.enum_attachment_point_mouth
    12 -> R.string.enum_attachment_point_chin
    13 -> R.string.enum_attachment_point_left_ear
    14 -> R.string.enum_attachment_point_right_ear
    15 -> R.string.enum_attachment_point_left_eyeball
    16 -> R.string.enum_attachment_point_right_eyeball
    17 -> R.string.enum_attachment_point_nose
    18 -> R.string.enum_attachment_point_right_upper_arm
    19 -> R.string.enum_attachment_point_right_forearm
    20 -> R.string.enum_attachment_point_left_upper_arm
    21 -> R.string.enum_attachment_point_left_forearm
    22 -> R.string.enum_attachment_point_right_hip
    23 -> R.string.enum_attachment_point_right_upper_leg
    24 -> R.string.enum_attachment_point_right_lower_leg
    25 -> R.string.enum_attachment_point_left_hip
    26 -> R.string.enum_attachment_point_left_upper_leg
    27 -> R.string.enum_attachment_point_left_lower_leg
    28 -> R.string.enum_attachment_point_stomach
    29 -> R.string.enum_attachment_point_left_pec
    30 -> R.string.enum_attachment_point_right_pec
    31 -> R.string.enum_attachment_point_hud_center_2
    32 -> R.string.enum_attachment_point_hud_top_right
    33 -> R.string.enum_attachment_point_hud_top
    34 -> R.string.enum_attachment_point_hud_top_left
    35 -> R.string.enum_attachment_point_hud_center
    36 -> R.string.enum_attachment_point_hud_bottom_left
    37 -> R.string.enum_attachment_point_hud_bottom
    38 -> R.string.enum_attachment_point_hud_bottom_right
    39 -> R.string.enum_attachment_point_neck
    40 -> R.string.enum_attachment_point_avatar_center
    41 -> R.string.enum_attachment_point_left_ring_finger
    42 -> R.string.enum_attachment_point_right_ring_finger
    43 -> R.string.enum_attachment_point_tail_base
    44 -> R.string.enum_attachment_point_tail_tip
    45 -> R.string.enum_attachment_point_left_wing
    46 -> R.string.enum_attachment_point_right_wing
    47 -> R.string.enum_attachment_point_jaw
    48 -> R.string.enum_attachment_point_alt_left_ear
    49 -> R.string.enum_attachment_point_alt_right_ear
    50 -> R.string.enum_attachment_point_alt_left_eye
    51 -> R.string.enum_attachment_point_alt_right_eye
    52 -> R.string.enum_attachment_point_tongue
    53 -> R.string.enum_attachment_point_groin
    54 -> R.string.enum_attachment_point_left_hind_foot
    55 -> R.string.enum_attachment_point_right_hind_foot
    else -> null
}

/**
 * Resolves a localized [UiText] display label for any Second Life attachment point ID, falling
 * back to a localized generic label for non-positive IDs (`<= 0`) and a localized numbered label
 * for unknown positive IDs (`> 55`).
 */
fun attachmentPointLabelUiText(pointId: Int): UiText {
    if (pointId <= 0) {
        return UiText.StringResource(R.string.enum_attachment_point_generic)
    }
    val resId = attachmentPointLabelResOrNull(pointId)
    return if (resId != null) {
        UiText.StringResource(resId)
    } else {
        UiText.StringResource(R.string.enum_attachment_point_numbered, pointId)
    }
}

/**
 * Resolves a localized display label for [pointId] when [context] is available, falling back to
 * the canonical [AttachmentPoints.ALL] label for pure-JVM unit tests without an Android runtime.
 */
fun attachmentPointLabel(context: Context?, pointId: Int): String = if (context != null) {
    attachmentPointLabelUiText(pointId).asString(context)
} else {
    AttachmentPoints.ALL.firstOrNull { it.first == pointId }?.second ?: pointId.toString()
}

/**
 * Maps all 11 official Second Life / OpenSim Bakes on Mesh composite channel baked-slot IDs
 * (`AvatarTextureSlots.BOM_CHANNELS`) to localized full `@StringRes` titles.
 */
@StringRes
fun bomChannelLabelResOrNull(bakedSlot: Int): Int? = when (bakedSlot) {
    AvatarTextureSlots.HEAD_BAKED -> R.string.enum_bom_channel_head
    AvatarTextureSlots.UPPER_BAKED -> R.string.enum_bom_channel_upper_body
    AvatarTextureSlots.LOWER_BAKED -> R.string.enum_bom_channel_lower_body
    AvatarTextureSlots.EYES_BAKED -> R.string.enum_bom_channel_eyes
    AvatarTextureSlots.SKIRT_BAKED -> R.string.enum_bom_channel_skirt
    AvatarTextureSlots.HAIR_BAKED -> R.string.enum_bom_channel_hair
    AvatarTextureSlots.LEFTARM_BAKED -> R.string.enum_bom_channel_left_arm
    AvatarTextureSlots.LEFTLEG_BAKED -> R.string.enum_bom_channel_left_leg
    AvatarTextureSlots.AUX1_BAKED -> R.string.enum_bom_channel_aux1
    AvatarTextureSlots.AUX2_BAKED -> R.string.enum_bom_channel_aux2
    AvatarTextureSlots.AUX3_BAKED -> R.string.enum_bom_channel_aux3
    else -> null
}

/**
 * Maps all 11 official Second Life / OpenSim Bakes on Mesh composite channel baked-slot IDs
 * (`AvatarTextureSlots.BOM_CHANNELS`) to localized compact chip `@StringRes` labels.
 */
@StringRes
fun bomChannelShortLabelResOrNull(bakedSlot: Int): Int? = when (bakedSlot) {
    AvatarTextureSlots.HEAD_BAKED -> R.string.enum_bom_channel_short_head
    AvatarTextureSlots.UPPER_BAKED -> R.string.enum_bom_channel_short_upper_body
    AvatarTextureSlots.LOWER_BAKED -> R.string.enum_bom_channel_short_lower_body
    AvatarTextureSlots.EYES_BAKED -> R.string.enum_bom_channel_short_eyes
    AvatarTextureSlots.SKIRT_BAKED -> R.string.enum_bom_channel_short_skirt
    AvatarTextureSlots.HAIR_BAKED -> R.string.enum_bom_channel_short_hair
    AvatarTextureSlots.LEFTARM_BAKED -> R.string.enum_bom_channel_short_left_arm
    AvatarTextureSlots.LEFTLEG_BAKED -> R.string.enum_bom_channel_short_left_leg
    AvatarTextureSlots.AUX1_BAKED -> R.string.enum_bom_channel_short_aux1
    AvatarTextureSlots.AUX2_BAKED -> R.string.enum_bom_channel_short_aux2
    AvatarTextureSlots.AUX3_BAKED -> R.string.enum_bom_channel_short_aux3
    else -> null
}

@StringRes
fun AvatarTextureSlots.BomChannelSpec.labelRes(): Int = bomChannelLabelResOrNull(bakedSlot) ?: R.string.bom_layer_this_channel

@StringRes
fun AvatarTextureSlots.BomChannelSpec.shortLabelRes(): Int = bomChannelShortLabelResOrNull(bakedSlot) ?: R.string.bom_layer_this_channel

/**
 * Resolves the localized short label for a BoM baked slot when [context] is available, falling back
 * to the canonical [AvatarTextureSlots.BOM_CHANNELS] short label for pure-JVM unit tests.
 */
fun bomChannelShortLabel(context: Context?, bakedSlot: Int): String? = if (context != null) {
    bomChannelShortLabelResOrNull(bakedSlot)?.let(context::getString)
} else {
    AvatarTextureSlots.BOM_CHANNELS.firstOrNull { it.bakedSlot == bakedSlot }?.shortLabel
}

@StringRes
fun VideoPolicyBlockReason.labelRes(): Int = when (this) {
    VideoPolicyBlockReason.CONSTRAINED_DEVICE -> R.string.phototools_video_block_constrained_device
    VideoPolicyBlockReason.LOW_GRAPHICS_PRESET -> R.string.phototools_video_block_low_graphics_preset
    VideoPolicyBlockReason.BATTERY_SAVER -> R.string.phototools_video_block_battery_saver
    VideoPolicyBlockReason.THERMAL_THROTTLING -> R.string.phototools_video_block_thermal_throttling
    VideoPolicyBlockReason.CONSERVE_BUDGET -> R.string.phototools_video_block_conserve_budget
    VideoPolicyBlockReason.GPU_OVERLOADED -> R.string.phototools_video_block_gpu_overloaded
    VideoPolicyBlockReason.INSUFFICIENT_STORAGE -> R.string.phototools_video_block_insufficient_storage
}

/**
 * Maps all 169 official Second Life / OpenSim visual parameter sliders (`VisualParams.ALL_SLIDERS`)
 * to localized `@StringRes` labels. Reuses `R.string.appearance_wearable_shape_hover_label` for
 * `VisualParams.PARAM_ID_HOVER` so Body Shape Studio and Appearance Editor stay consistent.
 */
@StringRes
fun visualParamLabelResOrNull(paramId: Int): Int? = when (paramId) {
    33 -> R.string.appearance_param_shape_height
    34 -> R.string.appearance_param_shape_body_thickness
    80 -> R.string.appearance_param_shape_gender_male
    637 -> R.string.appearance_param_shape_body_fat
    VisualParams.PARAM_ID_HOVER -> R.string.appearance_wearable_shape_hover_label
    36 -> R.string.appearance_param_shape_shoulders
    38 -> R.string.appearance_param_shape_torso_length
    105 -> R.string.appearance_param_shape_breast_size
    157 -> R.string.appearance_param_shape_belly_size
    507 -> R.string.appearance_param_shape_breast_buoyancy
    649 -> R.string.appearance_param_shape_torso_muscles_female
    675 -> R.string.appearance_param_shape_hand_size
    676 -> R.string.appearance_param_shape_love_handles
    678 -> R.string.appearance_param_shape_torso_muscles_male
    683 -> R.string.appearance_param_shape_neck_thickness
    684 -> R.string.appearance_param_shape_breast_cleavage
    685 -> R.string.appearance_param_shape_pectorals
    693 -> R.string.appearance_param_shape_arm_length
    756 -> R.string.appearance_param_shape_neck_length
    37 -> R.string.appearance_param_shape_hip_width
    515 -> R.string.appearance_param_shape_foot_size
    652 -> R.string.appearance_param_shape_leg_muscles
    692 -> R.string.appearance_param_shape_leg_length
    753 -> R.string.appearance_param_shape_saddle_bags
    795 -> R.string.appearance_param_shape_butt_size
    841 -> R.string.appearance_param_shape_knee_angle
    842 -> R.string.appearance_param_shape_hip_length
    879 -> R.string.appearance_param_shape_package
    1 -> R.string.appearance_param_shape_brow_size
    10 -> R.string.appearance_param_shape_lower_cheeks
    14 -> R.string.appearance_param_shape_cheek_bones
    18 -> R.string.appearance_param_shape_upper_cheeks
    193 -> R.string.appearance_param_shape_head_shape
    629 -> R.string.appearance_param_shape_forehead_angle
    646 -> R.string.appearance_param_shape_egg_head
    647 -> R.string.appearance_param_shape_head_stretch
    662 -> R.string.appearance_param_shape_face_shear
    682 -> R.string.appearance_param_shape_head_size
    773 -> R.string.appearance_param_shape_head_length
    21 -> R.string.appearance_param_shape_upper_eyelid_fold
    23 -> R.string.appearance_param_shape_eye_bags
    24 -> R.string.appearance_param_shape_eye_opening
    196 -> R.string.appearance_param_shape_eye_spacing
    518 -> R.string.appearance_param_shape_eyelash_length
    650 -> R.string.appearance_param_shape_outer_eye_corner
    664 -> R.string.appearance_param_shape_eye_pop
    690 -> R.string.appearance_param_shape_eye_size
    765 -> R.string.appearance_param_shape_puffy_eyelids
    769 -> R.string.appearance_param_shape_eye_depth
    880 -> R.string.appearance_param_shape_inner_eye_corner
    15 -> R.string.appearance_param_shape_ear_angle
    22 -> R.string.appearance_param_shape_attached_earlobes
    35 -> R.string.appearance_param_shape_ear_size
    796 -> R.string.appearance_param_shape_ear_tips
    2 -> R.string.appearance_param_shape_nose_size
    4 -> R.string.appearance_param_shape_nostril_width
    6 -> R.string.appearance_param_shape_nose_tip_shape
    11 -> R.string.appearance_param_shape_upper_bridge
    19 -> R.string.appearance_param_shape_nose_tip_angle
    20 -> R.string.appearance_param_shape_nose_thickness
    27 -> R.string.appearance_param_shape_bridge_width
    517 -> R.string.appearance_param_shape_nose_width
    656 -> R.string.appearance_param_shape_crooked_nose
    758 -> R.string.appearance_param_shape_lower_bridge
    759 -> R.string.appearance_param_shape_nostril_division
    25 -> R.string.appearance_param_shape_lip_cleft
    155 -> R.string.appearance_param_shape_lip_width
    505 -> R.string.appearance_param_shape_lip_thickness
    506 -> R.string.appearance_param_shape_mouth_position
    653 -> R.string.appearance_param_shape_lip_fullness
    659 -> R.string.appearance_param_shape_mouth_corner
    663 -> R.string.appearance_param_shape_shift_mouth
    764 -> R.string.appearance_param_shape_lip_cleft_depth
    799 -> R.string.appearance_param_shape_lip_ratio
    5 -> R.string.appearance_param_shape_chin_cleft
    7 -> R.string.appearance_param_shape_chin_angle
    8 -> R.string.appearance_param_shape_chin_neck
    12 -> R.string.appearance_param_shape_jowls
    13 -> R.string.appearance_param_shape_upper_chin_cleft
    17 -> R.string.appearance_param_shape_jaw_shape
    185 -> R.string.appearance_param_shape_chin_depth
    665 -> R.string.appearance_param_shape_jaw_jut
    760 -> R.string.appearance_param_shape_jaw_angle
    110 -> R.string.appearance_param_skin_color
    111 -> R.string.appearance_param_skin_pigment
    108 -> R.string.appearance_param_skin_tone_hue
    116 -> R.string.appearance_param_skin_rosy_complexion
    117 -> R.string.appearance_param_skin_lip_pinkness
    165 -> R.string.appearance_param_skin_freckles
    775 -> R.string.appearance_param_skin_body_freckles
    701 -> R.string.appearance_param_skin_lipstick
    702 -> R.string.appearance_param_skin_lipgloss
    703 -> R.string.appearance_param_skin_eyeliner
    704 -> R.string.appearance_param_skin_blush
    113 -> R.string.appearance_param_hair_red
    114 -> R.string.appearance_param_hair_blonde
    115 -> R.string.appearance_param_hair_white
    763 -> R.string.appearance_param_hair_volume
    130 -> R.string.appearance_param_hair_front_fringe
    131 -> R.string.appearance_param_hair_side_fringe
    132 -> R.string.appearance_param_hair_back_fringe
    133 -> R.string.appearance_param_hair_front
    134 -> R.string.appearance_param_hair_sides
    750 -> R.string.appearance_param_hair_eyebrow_density
    98 -> R.string.appearance_param_eyes_lightness
    99 -> R.string.appearance_param_eyes_color
    800 -> R.string.appearance_param_shirt_sleeve_length
    801 -> R.string.appearance_param_shirt_bottom_length
    802 -> R.string.appearance_param_shirt_collar_front
    781 -> R.string.appearance_param_shirt_collar_back
    828 -> R.string.appearance_param_shirt_fit
    815 -> R.string.appearance_param_pants_length
    814 -> R.string.appearance_param_pants_waist_height
    816 -> R.string.appearance_param_pants_fit
    654 -> R.string.appearance_param_shoes_toe_thickness
    616 -> R.string.appearance_param_shoes_height
    198 -> R.string.appearance_param_shoes_heel_height
    503 -> R.string.appearance_param_shoes_platform_height
    617 -> R.string.appearance_param_socks_length
    606 -> R.string.appearance_param_jacket_sleeve_length
    607 -> R.string.appearance_param_jacket_collar_front
    608 -> R.string.appearance_param_jacket_length
    609 -> R.string.appearance_param_jacket_open_front
    780 -> R.string.appearance_param_jacket_collar_back
    93 -> R.string.appearance_param_gloves_length
    844 -> R.string.appearance_param_gloves_finger_length
    603 -> R.string.appearance_param_undershirt_sleeve_length
    604 -> R.string.appearance_param_undershirt_bottom_length
    605 -> R.string.appearance_param_undershirt_collar_front
    779 -> R.string.appearance_param_undershirt_collar_back
    619 -> R.string.appearance_param_underpants_length
    624 -> R.string.appearance_param_underpants_waist_height
    858 -> R.string.appearance_param_skirt_length
    859 -> R.string.appearance_param_skirt_slit_front
    860 -> R.string.appearance_param_skirt_slit_back
    848 -> R.string.appearance_param_skirt_poofiness
    10000 -> R.string.appearance_param_physics_breast_mass
    10001 -> R.string.appearance_param_physics_breast_gravity
    10002 -> R.string.appearance_param_physics_breast_drag
    10003 -> R.string.appearance_param_physics_breast_bounce
    10004 -> R.string.appearance_param_physics_breast_spring
    10005 -> R.string.appearance_param_physics_breast_gain
    10006 -> R.string.appearance_param_physics_breast_damping
    10007 -> R.string.appearance_param_physics_breast_cleavage
    10008 -> R.string.appearance_param_physics_breast_cleavage_spring
    10009 -> R.string.appearance_param_physics_breast_cleavage_gain
    10010 -> R.string.appearance_param_physics_breast_cleavage_damping
    10029 -> R.string.appearance_param_physics_breast_sway
    10030 -> R.string.appearance_param_physics_breast_sway_spring
    10031 -> R.string.appearance_param_physics_breast_sway_gain
    10032 -> R.string.appearance_param_physics_breast_sway_damping
    10011 -> R.string.appearance_param_physics_belly_mass
    10012 -> R.string.appearance_param_physics_belly_gravity
    10013 -> R.string.appearance_param_physics_belly_drag
    10014 -> R.string.appearance_param_physics_belly_bounce
    10015 -> R.string.appearance_param_physics_belly_spring
    10016 -> R.string.appearance_param_physics_belly_gain
    10017 -> R.string.appearance_param_physics_belly_damping
    10018 -> R.string.appearance_param_physics_butt_mass
    10019 -> R.string.appearance_param_physics_butt_gravity
    10020 -> R.string.appearance_param_physics_butt_drag
    10021 -> R.string.appearance_param_physics_butt_bounce
    10022 -> R.string.appearance_param_physics_butt_bounce_spring
    10023 -> R.string.appearance_param_physics_butt_bounce_gain
    10024 -> R.string.appearance_param_physics_butt_bounce_damping
    10025 -> R.string.appearance_param_physics_butt_sway
    10026 -> R.string.appearance_param_physics_butt_sway_spring
    10027 -> R.string.appearance_param_physics_butt_sway_gain
    10028 -> R.string.appearance_param_physics_butt_sway_damping
    else -> null
}

/**
 * Resolves the localized display label for [spec] when [context] is available, falling back to
 * canonical English [ShapeSliderSpec.label] for pure-JVM unit tests without an Android runtime.
 */
fun visualParamLabel(context: Context?, spec: ShapeSliderSpec): String = if (context != null) {
    visualParamLabelResOrNull(spec.id)?.let(context::getString) ?: spec.label
} else {
    spec.label
}

/**
 * Maps all 34 official wearable texture slots (`AvatarTextureSlots.WEARABLE_SLOTS`) to localized
 * `@StringRes` labels.
 */
@StringRes
fun wearableTextureSlotLabelResOrNull(teIndex: Int): Int? = when (teIndex) {
    AvatarTextureSlots.HEAD_BODYPAINT -> R.string.appearance_texture_slot_head_bodypaint
    AvatarTextureSlots.UPPER_BODYPAINT -> R.string.appearance_texture_slot_upper_bodypaint
    AvatarTextureSlots.LOWER_BODYPAINT -> R.string.appearance_texture_slot_lower_bodypaint
    AvatarTextureSlots.HAIR -> R.string.appearance_texture_slot_hair
    AvatarTextureSlots.EYES_IRIS -> R.string.appearance_texture_slot_eyes_iris
    AvatarTextureSlots.UPPER_SHIRT -> R.string.appearance_texture_slot_upper_shirt
    AvatarTextureSlots.LOWER_PANTS -> R.string.appearance_texture_slot_lower_pants
    AvatarTextureSlots.LOWER_SHOES -> R.string.appearance_texture_slot_lower_shoes
    AvatarTextureSlots.LOWER_SOCKS -> R.string.appearance_texture_slot_lower_socks
    AvatarTextureSlots.UPPER_JACKET -> R.string.appearance_texture_slot_upper_jacket
    AvatarTextureSlots.LOWER_JACKET -> R.string.appearance_texture_slot_lower_jacket
    AvatarTextureSlots.UPPER_GLOVES -> R.string.appearance_texture_slot_upper_gloves
    AvatarTextureSlots.UPPER_UNDERSHIRT -> R.string.appearance_texture_slot_upper_undershirt
    AvatarTextureSlots.LOWER_UNDERPANTS -> R.string.appearance_texture_slot_lower_underpants
    AvatarTextureSlots.SKIRT -> R.string.appearance_texture_slot_skirt
    AvatarTextureSlots.HEAD_TATTOO -> R.string.appearance_texture_slot_head_tattoo
    AvatarTextureSlots.UPPER_TATTOO -> R.string.appearance_texture_slot_upper_tattoo
    AvatarTextureSlots.LOWER_TATTOO -> R.string.appearance_texture_slot_lower_tattoo
    AvatarTextureSlots.HEAD_ALPHA -> R.string.appearance_texture_slot_head_alpha
    AvatarTextureSlots.UPPER_ALPHA -> R.string.appearance_texture_slot_upper_alpha
    AvatarTextureSlots.LOWER_ALPHA -> R.string.appearance_texture_slot_lower_alpha
    AvatarTextureSlots.EYES_ALPHA -> R.string.appearance_texture_slot_eyes_alpha
    AvatarTextureSlots.HAIR_ALPHA -> R.string.appearance_texture_slot_hair_alpha
    AvatarTextureSlots.HEAD_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_head_universal_tattoo
    AvatarTextureSlots.UPPER_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_upper_universal_tattoo
    AvatarTextureSlots.LOWER_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_lower_universal_tattoo
    AvatarTextureSlots.SKIRT_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_skirt_universal_tattoo
    AvatarTextureSlots.HAIR_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_hair_universal_tattoo
    AvatarTextureSlots.EYES_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_eyes_universal_tattoo
    AvatarTextureSlots.LEFT_ARM_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_left_arm_universal_tattoo
    AvatarTextureSlots.LEFT_LEG_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_left_leg_universal_tattoo
    AvatarTextureSlots.AUX1_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_aux1_universal_tattoo
    AvatarTextureSlots.AUX2_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_aux2_universal_tattoo
    AvatarTextureSlots.AUX3_UNIVERSAL_TATTOO -> R.string.appearance_texture_slot_aux3_universal_tattoo
    else -> null
}

/**
 * Resolves the localized display label for [slot] when [context] is available, falling back to
 * canonical English [WearableTextureSlotSpec.label] for pure-JVM unit tests.
 */
fun wearableTextureSlotLabel(context: Context?, slot: WearableTextureSlotSpec): String = if (context != null) {
    wearableTextureSlotLabelResOrNull(slot.teIndex)?.let(context::getString) ?: slot.label
} else {
    slot.label
}

/**
 * Maps all 30 appearance slider categories (11 shape, 4 physics, and 15 non-physics wearable
 * categories) to localized `@StringRes` labels.
 */
@StringRes
fun appearanceCategoryLabelResOrNull(category: String): Int? = when (category) {
    "Arms" -> R.string.settings_outfits_appearance_shape_category_arms
    "Body" -> R.string.settings_outfits_appearance_shape_category_body
    "Chin" -> R.string.settings_outfits_appearance_shape_category_chin
    "Ears" -> R.string.settings_outfits_appearance_shape_category_ears
    "Extremities" -> R.string.settings_outfits_appearance_shape_category_extremities
    "Eyes" -> R.string.settings_outfits_appearance_shape_category_eyes
    "Head" -> R.string.settings_outfits_appearance_shape_category_head
    "Legs" -> R.string.settings_outfits_appearance_shape_category_legs
    "Mouth" -> R.string.settings_outfits_appearance_shape_category_mouth
    "Nose" -> R.string.settings_outfits_appearance_shape_category_nose
    "Torso" -> R.string.settings_outfits_appearance_shape_category_torso
    VisualParams.PHYSICS_CAT_BREAST_BOUNCE -> R.string.settings_outfits_appearance_physics_cat_breast_bounce
    VisualParams.PHYSICS_CAT_BREAST_CLEAVAGE_SWAY -> R.string.settings_outfits_appearance_physics_cat_breast_cleavage_sway
    VisualParams.PHYSICS_CAT_BELLY_BOUNCE -> R.string.settings_outfits_appearance_physics_cat_belly_bounce
    VisualParams.PHYSICS_CAT_BUTT_BOUNCE_SWAY -> R.string.settings_outfits_appearance_physics_cat_butt_bounce_sway
    "Skin Pigment" -> R.string.appearance_wearable_category_skin_pigment
    "Facial Detail" -> R.string.appearance_wearable_category_facial_detail
    "Hair Color" -> R.string.appearance_wearable_category_hair_color
    "Hair Style" -> R.string.appearance_wearable_category_hair_style
    "Eyebrows" -> R.string.appearance_wearable_category_eyebrows
    "Eye Pigment" -> R.string.appearance_wearable_category_eye_pigment
    "Shirt Fit" -> R.string.appearance_wearable_category_shirt_fit
    "Pants Fit" -> R.string.appearance_wearable_category_pants_fit
    "Shoes Fit" -> R.string.appearance_wearable_category_shoes_fit
    "Socks Fit" -> R.string.appearance_wearable_category_socks_fit
    "Jacket Fit" -> R.string.appearance_wearable_category_jacket_fit
    "Gloves Fit" -> R.string.appearance_wearable_category_gloves_fit
    "Undershirt Fit" -> R.string.appearance_wearable_category_undershirt_fit
    "Underpants Fit" -> R.string.appearance_wearable_category_underpants_fit
    "Skirt Fit" -> R.string.appearance_wearable_category_skirt_fit
    else -> null
}

/**
 * Resolves the localized display label for an appearance [category] when [context] is available,
 * falling back to the canonical English [category] string for pure-JVM unit tests.
 */
fun appearanceCategoryLabel(context: Context?, category: String): String = if (context != null) {
    appearanceCategoryLabelResOrNull(category)?.let(context::getString) ?: category
} else {
    category
}
