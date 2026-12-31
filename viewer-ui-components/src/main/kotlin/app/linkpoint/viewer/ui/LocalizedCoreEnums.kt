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
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.shortLabelRes
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Exhaustive `:app` string-resource mappers for pure-JVM `:core` enums.
 *
 * `:core` remains Android-free; every mapper uses an exhaustive `when (this)` without `else`
 * so adding a new enum entry fails compilation until localized.
 */

@StringRes
fun AbuseReportCategory.labelRes(): Int = when (this) {
    AbuseReportCategory.AGE_PLAY -> UiComponentsR.string.enum_abuse_report_category_age_play
    AbuseReportCategory.AGE_ADULT_ON_TEEN -> UiComponentsR.string.enum_abuse_report_category_age_adult_on_teen
    AbuseReportCategory.ASSAULT_COMBAT_SANDBOX -> UiComponentsR.string.enum_abuse_report_category_assault_combat_sandbox
    AbuseReportCategory.ASSAULT_SAFE_AREA -> UiComponentsR.string.enum_abuse_report_category_assault_safe_area
    AbuseReportCategory.ASSAULT_SHOOTING_PUSHING -> UiComponentsR.string.enum_abuse_report_category_assault_shooting_pushing
    AbuseReportCategory.DISCLOSURE_REAL_WORLD_INFO -> UiComponentsR.string.enum_abuse_report_category_disclosure_real_world_info
    AbuseReportCategory.DISCLOSURE_MONITORING_CONVERSATIONS -> UiComponentsR.string.enum_abuse_report_category_disclosure_monitoring_conversations
    AbuseReportCategory.DISCLOSURE_POSTED_LOGS -> UiComponentsR.string.enum_abuse_report_category_disclosure_posted_logs
    AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES -> UiComponentsR.string.enum_abuse_report_category_disturbing_peace_region_resources
    AbuseReportCategory.DISTURBING_PEACE_EXCESSIVE_SCRIPTS -> UiComponentsR.string.enum_abuse_report_category_disturbing_peace_excessive_scripts
    AbuseReportCategory.DISTURBING_PEACE_OBJECT_LITTERING -> UiComponentsR.string.enum_abuse_report_category_disturbing_peace_object_littering
    AbuseReportCategory.DISTURBING_PEACE_REPETITIVE_SPAM -> UiComponentsR.string.enum_abuse_report_category_disturbing_peace_repetitive_spam
    AbuseReportCategory.DISTURBING_PEACE_ADVERT_SPAM -> UiComponentsR.string.enum_abuse_report_category_disturbing_peace_advert_spam
    AbuseReportCategory.FRAUD_LINDEN_DOLLAR -> UiComponentsR.string.enum_abuse_report_category_fraud_linden_dollar
    AbuseReportCategory.FRAUD_LAND -> UiComponentsR.string.enum_abuse_report_category_fraud_land
    AbuseReportCategory.FRAUD_PYRAMID_SCHEME -> UiComponentsR.string.enum_abuse_report_category_fraud_pyramid_scheme
    AbuseReportCategory.FRAUD_US_DOLLAR -> UiComponentsR.string.enum_abuse_report_category_fraud_us_dollar
    AbuseReportCategory.HARASSMENT_AD_FARMS -> UiComponentsR.string.enum_abuse_report_category_harassment_ad_farms
    AbuseReportCategory.HARASSMENT_DEFAMATION -> UiComponentsR.string.enum_abuse_report_category_harassment_defamation
    AbuseReportCategory.HARASSMENT_IMPEDING_MOVEMENT -> UiComponentsR.string.enum_abuse_report_category_harassment_impeding_movement
    AbuseReportCategory.HARASSMENT_SEXUAL -> UiComponentsR.string.enum_abuse_report_category_harassment_sexual
    AbuseReportCategory.HARASSMENT_SOLICITATIONS -> UiComponentsR.string.enum_abuse_report_category_harassment_solicitations
    AbuseReportCategory.HARASSMENT_VERBAL_ABUSE -> UiComponentsR.string.enum_abuse_report_category_harassment_verbal_abuse
    AbuseReportCategory.INDECENCY_OFFENSIVE_CONTENT -> UiComponentsR.string.enum_abuse_report_category_indecency_offensive_content
    AbuseReportCategory.INDECENCY_AVATAR_NAME -> UiComponentsR.string.enum_abuse_report_category_indecency_avatar_name
    AbuseReportCategory.INDECENCY_MATURE_IN_PG -> UiComponentsR.string.enum_abuse_report_category_indecency_mature_in_pg
    AbuseReportCategory.INDECENCY_INAPPROPRIATE_IN_MATURE -> UiComponentsR.string.enum_abuse_report_category_indecency_inappropriate_in_mature
    AbuseReportCategory.IP_CONTENT_REMOVAL -> UiComponentsR.string.enum_abuse_report_category_ip_content_removal
    AbuseReportCategory.IP_COPYBOT -> UiComponentsR.string.enum_abuse_report_category_ip_copybot
    AbuseReportCategory.INTOLERANCE -> UiComponentsR.string.enum_abuse_report_category_intolerance
    AbuseReportCategory.LAND_ENCROACHMENT_OBJECTS -> UiComponentsR.string.enum_abuse_report_category_land_encroachment_objects
    AbuseReportCategory.LAND_ENCROACHMENT_PARTICLES -> UiComponentsR.string.enum_abuse_report_category_land_encroachment_particles
    AbuseReportCategory.LAND_ENCROACHMENT_TREES -> UiComponentsR.string.enum_abuse_report_category_land_encroachment_trees
    AbuseReportCategory.WAGERING_GAMBLING -> UiComponentsR.string.enum_abuse_report_category_wagering_gambling
    AbuseReportCategory.OTHER -> UiComponentsR.string.enum_abuse_report_category_other
}

@StringRes
fun AoSlot.labelRes(): Int = when (this) {
    AoSlot.STAND -> UiComponentsR.string.enum_ao_slot_stand
    AoSlot.WALK -> UiComponentsR.string.enum_ao_slot_walk
    AoSlot.RUN -> UiComponentsR.string.enum_ao_slot_run
    AoSlot.FLY -> UiComponentsR.string.enum_ao_slot_fly
    AoSlot.FLY_SLOW -> UiComponentsR.string.enum_ao_slot_fly_slow
    AoSlot.HOVER -> UiComponentsR.string.enum_ao_slot_hover
    AoSlot.FLY_UP -> UiComponentsR.string.enum_ao_slot_fly_up
    AoSlot.FLY_DOWN -> UiComponentsR.string.enum_ao_slot_fly_down
    AoSlot.SIT -> UiComponentsR.string.enum_ao_slot_sit
    AoSlot.GROUND_SIT -> UiComponentsR.string.enum_ao_slot_ground_sit
    AoSlot.PRE_JUMP -> UiComponentsR.string.enum_ao_slot_pre_jump
    AoSlot.JUMP -> UiComponentsR.string.enum_ao_slot_jump
    AoSlot.FALL -> UiComponentsR.string.enum_ao_slot_fall
    AoSlot.LAND -> UiComponentsR.string.enum_ao_slot_land
    AoSlot.SOFT_LAND -> UiComponentsR.string.enum_ao_slot_soft_land
    AoSlot.CROUCH -> UiComponentsR.string.enum_ao_slot_crouch
    AoSlot.CROUCH_WALK -> UiComponentsR.string.enum_ao_slot_crouch_walk
    AoSlot.TURN_LEFT -> UiComponentsR.string.enum_ao_slot_turn_left
    AoSlot.TURN_RIGHT -> UiComponentsR.string.enum_ao_slot_turn_right
    AoSlot.SWIM_IDLE -> UiComponentsR.string.enum_ao_slot_swim_idle
    AoSlot.SWIM_FORWARD -> UiComponentsR.string.enum_ao_slot_swim_forward
    AoSlot.SWIM_UP -> UiComponentsR.string.enum_ao_slot_swim_up
    AoSlot.SWIM_DOWN -> UiComponentsR.string.enum_ao_slot_swim_down
    AoSlot.TYPING -> UiComponentsR.string.enum_ao_slot_typing
}

@StringRes
fun AoSlot.shortLabelRes(): Int = when (this) {
    AoSlot.STAND -> UiComponentsR.string.enum_ao_slot_stand_short_label
    AoSlot.WALK -> UiComponentsR.string.enum_ao_slot_walk_short_label
    AoSlot.RUN -> UiComponentsR.string.enum_ao_slot_run_short_label
    AoSlot.FLY -> UiComponentsR.string.enum_ao_slot_fly_short_label
    AoSlot.FLY_SLOW -> UiComponentsR.string.enum_ao_slot_fly_slow_short_label
    AoSlot.HOVER -> UiComponentsR.string.enum_ao_slot_hover_short_label
    AoSlot.FLY_UP -> UiComponentsR.string.enum_ao_slot_fly_up_short_label
    AoSlot.FLY_DOWN -> UiComponentsR.string.enum_ao_slot_fly_down_short_label
    AoSlot.SIT -> UiComponentsR.string.enum_ao_slot_sit_short_label
    AoSlot.GROUND_SIT -> UiComponentsR.string.enum_ao_slot_ground_sit_short_label
    AoSlot.PRE_JUMP -> UiComponentsR.string.enum_ao_slot_pre_jump_short_label
    AoSlot.JUMP -> UiComponentsR.string.enum_ao_slot_jump_short_label
    AoSlot.FALL -> UiComponentsR.string.enum_ao_slot_fall_short_label
    AoSlot.LAND -> ViewerResourceBridge.stringResByName("enum_ao_slot_land_short_label", "Land")
    AoSlot.SOFT_LAND -> UiComponentsR.string.enum_ao_slot_soft_land_short_label
    AoSlot.CROUCH -> UiComponentsR.string.enum_ao_slot_crouch_short_label
    AoSlot.CROUCH_WALK -> UiComponentsR.string.enum_ao_slot_crouch_walk_short_label
    AoSlot.TURN_LEFT -> UiComponentsR.string.enum_ao_slot_turn_left_short_label
    AoSlot.TURN_RIGHT -> UiComponentsR.string.enum_ao_slot_turn_right_short_label
    AoSlot.SWIM_IDLE -> UiComponentsR.string.enum_ao_slot_swim_idle_short_label
    AoSlot.SWIM_FORWARD -> UiComponentsR.string.enum_ao_slot_swim_forward_short_label
    AoSlot.SWIM_UP -> UiComponentsR.string.enum_ao_slot_swim_up_short_label
    AoSlot.SWIM_DOWN -> UiComponentsR.string.enum_ao_slot_swim_down_short_label
    AoSlot.TYPING -> UiComponentsR.string.enum_ao_slot_typing_short_label
}

@StringRes
fun AoSitOverrideMode.labelRes(): Int = when (this) {
    AoSitOverrideMode.OFF -> UiComponentsR.string.world_ao_sit_mode_off
    AoSitOverrideMode.SMART -> UiComponentsR.string.world_ao_sit_mode_smart
    AoSitOverrideMode.ALWAYS -> UiComponentsR.string.world_ao_sit_mode_always
}

@StringRes
fun AoSitOverrideMode.summaryRes(): Int = when (this) {
    AoSitOverrideMode.OFF -> UiComponentsR.string.world_ao_sit_mode_off_summary
    AoSitOverrideMode.SMART -> UiComponentsR.string.world_ao_sit_mode_smart_summary
    AoSitOverrideMode.ALWAYS -> UiComponentsR.string.world_ao_sit_mode_always_summary
}

@StringRes
fun AssetBlacklistType.labelRes(): Int = when (this) {
    AssetBlacklistType.OBJECT -> UiComponentsR.string.enum_asset_blacklist_type_object
    AssetBlacklistType.AVATAR -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ASSET_BLACKLIST_TYPE_AVATAR)
    AssetBlacklistType.TEXTURE -> ViewerResourceBridge.stringResByName("enum_asset_blacklist_type_texture", "Texture")
    AssetBlacklistType.SOUND -> UiComponentsR.string.enum_asset_blacklist_type_sound
}

@StringRes
fun BugReportSeverity.labelRes(): Int = when (this) {
    BugReportSeverity.FATAL_CRASH -> UiComponentsR.string.enum_bug_report_severity_fatal_crash
    BugReportSeverity.NATIVE_OR_ANR -> UiComponentsR.string.enum_bug_report_severity_native_or_anr
    BugReportSeverity.RENDERER_ERROR -> ViewerResourceBridge.stringResByName("enum_bug_report_severity_renderer_error", "Renderer / Shader")
    BugReportSeverity.NETWORK_ERROR -> UiComponentsR.string.enum_bug_report_severity_network_error
    BugReportSeverity.NON_FATAL_ERROR -> UiComponentsR.string.enum_bug_report_severity_non_fatal_error
    BugReportSeverity.USER_FEEDBACK -> UiComponentsR.string.enum_bug_report_severity_user_feedback
}

@StringRes
fun BugReportStatus.labelRes(): Int = when (this) {
    BugReportStatus.PENDING -> UiComponentsR.string.enum_bug_report_status_pending
    BugReportStatus.SENT -> UiComponentsR.string.enum_bug_report_status_sent
    BugReportStatus.FAILED -> UiComponentsR.string.enum_bug_report_status_failed
    BugReportStatus.DISMISSED -> UiComponentsR.string.enum_bug_report_status_dismissed
}

@StringRes
fun CacheBucket.labelRes(): Int = when (this) {
    CacheBucket.SOUNDS -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_SOUNDS)
    CacheBucket.STREAMING -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_STREAMING)
    CacheBucket.TEXTURES -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_TEXTURES)
    CacheBucket.MESHES_ASSETS -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_MESHES_ASSETS)
    CacheBucket.GLTF_ASSETS -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_GLTF_ASSETS)
    CacheBucket.DOWNLOADS -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_CACHE_BUCKET_DOWNLOADS)
}

@StringRes
fun CacheBucket.descriptionRes(): Int = when (this) {
    CacheBucket.SOUNDS -> UiComponentsR.string.enum_cache_bucket_sounds_description
    CacheBucket.STREAMING -> UiComponentsR.string.enum_cache_bucket_streaming_description
    CacheBucket.TEXTURES -> UiComponentsR.string.enum_cache_bucket_textures_description
    CacheBucket.MESHES_ASSETS -> UiComponentsR.string.enum_cache_bucket_meshes_assets_description
    CacheBucket.GLTF_ASSETS -> UiComponentsR.string.enum_cache_bucket_gltf_assets_description
    CacheBucket.DOWNLOADS -> UiComponentsR.string.enum_cache_bucket_downloads_description
}

@StringRes
fun CameraMode.labelRes(): Int = when (this) {
    CameraMode.ORBIT -> UiComponentsR.string.enum_camera_mode_orbit
    CameraMode.MOUSELOOK -> UiComponentsR.string.enum_camera_mode_mouselook
    CameraMode.FOCUS -> UiComponentsR.string.enum_camera_mode_focus
    CameraMode.FREE_PAN -> UiComponentsR.string.enum_camera_mode_free_pan
    CameraMode.FLYCAM -> ViewerResourceBridge.stringResByName("enum_camera_mode_flycam", "Flycam")
}

@StringRes
fun CameraSnapPreset.labelRes(): Int = when (this) {
    CameraSnapPreset.BEHIND -> UiComponentsR.string.enum_camera_snap_preset_behind
    CameraSnapPreset.SHOULDER -> UiComponentsR.string.enum_camera_snap_preset_shoulder
    CameraSnapPreset.FRONT -> UiComponentsR.string.enum_camera_snap_preset_front
    CameraSnapPreset.LEFT -> UiComponentsR.string.enum_camera_snap_preset_left
    CameraSnapPreset.RIGHT -> UiComponentsR.string.enum_camera_snap_preset_right
    CameraSnapPreset.OVERHEAD -> UiComponentsR.string.enum_camera_snap_preset_overhead
}

@StringRes
fun CombatLogEventKind.labelRes(): Int = when (this) {
    CombatLogEventKind.DAMAGE -> ViewerResourceBridge.stringResByName("world_combat_log_detail_damage", "Damage")
    CombatLogEventKind.HEAL -> ViewerResourceBridge.stringResByName("world_combat_log_detail_heal", "Health Regen")
    CombatLogEventKind.COLLISION -> ViewerResourceBridge.stringResByName("world_combat_log_detail_collision", "Collision")
    CombatLogEventKind.DEATH -> ViewerResourceBridge.stringResByName("world_combat_log_detail_death", "Incapacitated")
    CombatLogEventKind.RESET -> ViewerResourceBridge.stringResByName("world_combat_log_detail_reset", "Region Reset")
}

@StringRes
fun ConnectionState.labelRes(): Int = when (this) {
    ConnectionState.DISCONNECTED -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_DISCONNECTED)
    ConnectionState.CONNECTING -> ViewerResourceBridge.stringResByName("shell_login_connecting", "Connecting…")
    ConnectionState.CONNECTED -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_CONNECTED)
    ConnectionState.RECONNECTING -> ViewerResourceBridge.stringResByName("shell_root_reconnecting", "Reconnecting…")
    ConnectionState.LOGGING_OUT -> ViewerResourceBridge.stringResByName("shell_root_logging_out", "Logging out…")
}

@StringRes
fun GridSearchLandType.labelRes(): Int = when (this) {
    GridSearchLandType.ALL -> UiComponentsR.string.enum_grid_search_land_type_all
    GridSearchLandType.AUCTION -> UiComponentsR.string.enum_grid_search_land_type_auction
    GridSearchLandType.MAINLAND -> UiComponentsR.string.enum_grid_search_land_type_mainland
    GridSearchLandType.ESTATE -> UiComponentsR.string.enum_grid_search_land_type_estate
}

@StringRes
fun GridSearchPlaceCategory.labelRes(): Int = when (this) {
    GridSearchPlaceCategory.ANY -> UiComponentsR.string.enum_grid_search_place_category_any
    GridSearchPlaceCategory.LINDEN -> UiComponentsR.string.enum_grid_search_place_category_linden
    GridSearchPlaceCategory.ADULT -> UiComponentsR.string.enum_grid_search_place_category_adult
    GridSearchPlaceCategory.ARTS -> UiComponentsR.string.enum_grid_search_place_category_arts
    GridSearchPlaceCategory.BUSINESS -> UiComponentsR.string.enum_grid_search_place_category_business
    GridSearchPlaceCategory.EDUCATIONAL -> UiComponentsR.string.enum_grid_search_place_category_educational
    GridSearchPlaceCategory.GAMING -> UiComponentsR.string.enum_grid_search_place_category_gaming
    GridSearchPlaceCategory.HANGOUT -> UiComponentsR.string.enum_grid_search_place_category_hangout
    GridSearchPlaceCategory.NEWCOMER -> UiComponentsR.string.enum_grid_search_place_category_newcomer
    GridSearchPlaceCategory.PARK -> UiComponentsR.string.enum_grid_search_place_category_park
    GridSearchPlaceCategory.RESIDENTIAL -> UiComponentsR.string.enum_grid_search_place_category_residential
    GridSearchPlaceCategory.SHOPPING -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_shopping", "Shopping")
    GridSearchPlaceCategory.STAGE -> UiComponentsR.string.enum_grid_search_place_category_stage
    GridSearchPlaceCategory.OTHER -> UiComponentsR.string.enum_grid_search_place_category_other
    GridSearchPlaceCategory.RENTAL -> UiComponentsR.string.enum_grid_search_place_category_rental
}

@StringRes
fun ParcelCategory.labelRes(): Int = when (this) {
    ParcelCategory.NONE -> UiComponentsR.string.enum_parcel_category_none
    ParcelCategory.LINDEN -> UiComponentsR.string.enum_parcel_category_linden
    ParcelCategory.ADULT -> UiComponentsR.string.enum_parcel_category_adult
    ParcelCategory.ARTS -> UiComponentsR.string.enum_parcel_category_arts
    ParcelCategory.BUSINESS -> UiComponentsR.string.enum_parcel_category_business
    ParcelCategory.EDUCATIONAL -> UiComponentsR.string.enum_parcel_category_educational
    ParcelCategory.GAMING -> UiComponentsR.string.enum_parcel_category_gaming
    ParcelCategory.HANGOUT -> UiComponentsR.string.enum_parcel_category_hangout
    ParcelCategory.NEWCOMER -> UiComponentsR.string.enum_parcel_category_newcomer
    ParcelCategory.PARK -> UiComponentsR.string.enum_parcel_category_park
    ParcelCategory.RESIDENTIAL -> UiComponentsR.string.enum_parcel_category_residential
    ParcelCategory.SHOPPING -> ViewerResourceBridge.stringResByName("enum_parcel_category_shopping", "Shopping")
    ParcelCategory.STAGE -> UiComponentsR.string.enum_parcel_category_stage
    ParcelCategory.OTHER -> UiComponentsR.string.enum_parcel_category_other
    ParcelCategory.RENTAL -> UiComponentsR.string.enum_parcel_category_rental
}

@StringRes
fun GridSearchSortOrder.labelRes(): Int = when (this) {
    GridSearchSortOrder.DEFAULT -> UiComponentsR.string.enum_grid_search_sort_order_default
    GridSearchSortOrder.PRICE_ASC -> UiComponentsR.string.enum_grid_search_sort_order_price_asc
    GridSearchSortOrder.PRICE_DESC -> UiComponentsR.string.enum_grid_search_sort_order_price_desc
    GridSearchSortOrder.PER_METER_ASC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_per_meter_asc", "L\$/m² ↑")
    GridSearchSortOrder.AREA_DESC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_area_desc", "Area ↓")
    GridSearchSortOrder.NAME_ASC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_name_asc", "Name A-Z")
    GridSearchSortOrder.DWELL_DESC -> UiComponentsR.string.enum_grid_search_sort_order_dwell_desc
}

@StringRes
fun GridSearchTab.labelRes(): Int = when (this) {
    GridSearchTab.PLACES -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_PLACES)
    GridSearchTab.LAND_SALES -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_LAND_SALES)
    GridSearchTab.EVENTS -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_EVENTS)
    GridSearchTab.GROUPS -> UiComponentsR.string.enum_grid_search_tab_groups
    GridSearchTab.PEOPLE -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_PEOPLE)
    GridSearchTab.CLASSIFIEDS -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_CLASSIFIEDS)
}

@StringRes
fun MaturityRating.labelRes(): Int = when (this) {
    MaturityRating.GENERAL -> ViewerResourceBridge.stringResByName("enum_maturity_rating_general", "General")
    MaturityRating.MODERATE -> UiComponentsR.string.enum_maturity_rating_moderate
    MaturityRating.ADULT -> UiComponentsR.string.enum_maturity_rating_adult
}

@StringRes
fun McpAccessScope.labelRes(): Int = when (this) {
    McpAccessScope.LOOPBACK -> UiComponentsR.string.enum_mcp_access_scope_loopback
    McpAccessScope.LAN -> UiComponentsR.string.enum_mcp_access_scope_lan
    McpAccessScope.REMOTE_PUBLIC -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_remote_public", "Public / Tunnel Direct")
    McpAccessScope.INTERNET_RELAY -> UiComponentsR.string.enum_mcp_access_scope_internet_relay
}

@StringRes
fun McpAccessScope.summaryRes(): Int = when (this) {
    McpAccessScope.LOOPBACK -> UiComponentsR.string.enum_mcp_access_scope_loopback_summary
    McpAccessScope.LAN -> UiComponentsR.string.enum_mcp_access_scope_lan_summary
    McpAccessScope.REMOTE_PUBLIC -> UiComponentsR.string.enum_mcp_access_scope_remote_public_summary
    McpAccessScope.INTERNET_RELAY -> UiComponentsR.string.enum_mcp_access_scope_internet_relay_summary
}

@StringRes
fun McpAuditDecision.labelRes(): Int = when (this) {
    McpAuditDecision.ALLOWED -> UiComponentsR.string.enum_mcp_audit_decision_allowed
    McpAuditDecision.APPROVED_ONCE -> UiComponentsR.string.enum_mcp_audit_decision_approved_once
    McpAuditDecision.APPROVED_SESSION -> UiComponentsR.string.enum_mcp_audit_decision_approved_session
    McpAuditDecision.DENIED_BY_POLICY -> UiComponentsR.string.enum_mcp_audit_decision_denied_by_policy
    McpAuditDecision.DENIED_BY_USER -> UiComponentsR.string.enum_mcp_audit_decision_denied_by_user
    McpAuditDecision.TIMED_OUT -> UiComponentsR.string.enum_mcp_audit_decision_timed_out
    McpAuditDecision.KILLED -> UiComponentsR.string.enum_mcp_audit_decision_killed
    McpAuditDecision.ERROR -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_error", "Error")
}

@StringRes
fun McpPermissionProfile.labelRes(): Int = when (this) {
    McpPermissionProfile.SAFE_DEFAULT -> UiComponentsR.string.enum_mcp_permission_profile_safe_default
    McpPermissionProfile.INTERACTIVE_ASK -> UiComponentsR.string.enum_mcp_permission_profile_interactive_ask
    McpPermissionProfile.FULL_APP_TEST -> UiComponentsR.string.enum_mcp_permission_profile_full_app_test
    McpPermissionProfile.FULL_CONTROL -> UiComponentsR.string.enum_mcp_permission_profile_full_control
}

@StringRes
fun McpPermissionProfile.descriptionRes(): Int = when (this) {
    McpPermissionProfile.SAFE_DEFAULT -> UiComponentsR.string.enum_mcp_permission_profile_safe_default_description
    McpPermissionProfile.INTERACTIVE_ASK -> UiComponentsR.string.enum_mcp_permission_profile_interactive_ask_description
    McpPermissionProfile.FULL_APP_TEST -> UiComponentsR.string.enum_mcp_permission_profile_full_app_test_description
    McpPermissionProfile.FULL_CONTROL -> UiComponentsR.string.enum_mcp_permission_profile_full_control_description
}

@StringRes
fun McpToolCategory.labelRes(): Int = when (this) {
    McpToolCategory.READ_ONLY -> UiComponentsR.string.enum_mcp_tool_category_read_only
    McpToolCategory.APP_CONTROL -> UiComponentsR.string.enum_mcp_tool_category_app_control
    McpToolCategory.TESTING -> UiComponentsR.string.enum_mcp_tool_category_testing
    McpToolCategory.NAVIGATION -> UiComponentsR.string.enum_mcp_tool_category_navigation
    McpToolCategory.SOCIAL -> UiComponentsR.string.enum_mcp_tool_category_social
    McpToolCategory.CREATIVE -> UiComponentsR.string.enum_mcp_tool_category_creative
    McpToolCategory.WORLD_BUILD -> UiComponentsR.string.enum_mcp_tool_category_world_build
}

@StringRes
fun McpToolPermission.labelRes(): Int = when (this) {
    McpToolPermission.OFF -> UiComponentsR.string.enum_mcp_tool_permission_off
    McpToolPermission.ASK -> UiComponentsR.string.enum_mcp_tool_permission_ask
    McpToolPermission.ALLOW -> UiComponentsR.string.enum_mcp_tool_permission_allow
}

@StringRes
fun MeanCollisionType.descriptionRes(): Int = when (this) {
    MeanCollisionType.NONE -> UiComponentsR.string.enum_mean_collision_type_none_description
    MeanCollisionType.BUMP -> UiComponentsR.string.enum_mean_collision_type_bump_description
    MeanCollisionType.PUSH_OBJECT -> UiComponentsR.string.enum_mean_collision_type_push_object_description
    MeanCollisionType.SELECTED_OBJECT -> UiComponentsR.string.enum_mean_collision_type_selected_object_description
    MeanCollisionType.SCRIPTED_OBJECT -> UiComponentsR.string.enum_mean_collision_type_scripted_object_description
    MeanCollisionType.PHYSICAL_OBJECT -> UiComponentsR.string.enum_mean_collision_type_physical_object_description
    MeanCollisionType.UNKNOWN -> UiComponentsR.string.enum_mean_collision_type_unknown_description
}

@StringRes
fun MeshAnomalyType.labelRes(): Int = when (this) {
    MeshAnomalyType.REVERSED_NORMALS -> UiComponentsR.string.enum_mesh_anomaly_type_reversed_normals
    MeshAnomalyType.DEGENERATE_NORMALS -> UiComponentsR.string.enum_mesh_anomaly_type_degenerate_normals
    MeshAnomalyType.INVERTED_UV_COORDS -> UiComponentsR.string.enum_mesh_anomaly_type_inverted_uv_coords
    MeshAnomalyType.OUT_OF_RANGE_UVS -> UiComponentsR.string.enum_mesh_anomaly_type_out_of_range_uvs
    MeshAnomalyType.NEGATIVE_OBJECT_SCALE -> UiComponentsR.string.enum_mesh_anomaly_type_negative_object_scale
    MeshAnomalyType.NEGATIVE_BIND_SHAPE_DETERMINANT -> UiComponentsR.string.enum_mesh_anomaly_type_negative_bind_shape_determinant
    MeshAnomalyType.NEGATIVE_INVERSE_BIND_DETERMINANT -> UiComponentsR.string.enum_mesh_anomaly_type_negative_inverse_bind_determinant
    MeshAnomalyType.NEGATIVE_TEXTURE_ENTRY_REPEATS -> UiComponentsR.string.enum_mesh_anomaly_type_negative_texture_entry_repeats
}

@StringRes
fun MeshAssetSourceKind.labelRes(): Int = when (this) {
    MeshAssetSourceKind.LLMESH -> UiComponentsR.string.enum_mesh_asset_source_kind_llmesh
    MeshAssetSourceKind.SCULPT -> ViewerResourceBridge.stringResByName("enum_mesh_asset_source_kind_sculpt", "Sculpt Map")
    MeshAssetSourceKind.PRIM_VOLUME -> UiComponentsR.string.enum_mesh_asset_source_kind_prim_volume
    MeshAssetSourceKind.AVATAR_BODY -> UiComponentsR.string.enum_mesh_asset_source_kind_avatar_body
}

@StringRes
fun MuteType.labelRes(): Int = when (this) {
    MuteType.BY_NAME -> UiComponentsR.string.enum_mute_type_by_name
    MuteType.AGENT -> UiComponentsR.string.enum_mute_type_agent
    MuteType.OBJECT -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_MUTE_TYPE_OBJECT)
    MuteType.GROUP -> UiComponentsR.string.enum_mute_type_group
    MuteType.EXTERNAL -> UiComponentsR.string.enum_mute_type_external
}

@StringRes
fun PhotoLookFilter.labelRes(): Int = when (this) {
    PhotoLookFilter.NEUTRAL -> ViewerResourceBridge.stringResByName("enum_photo_look_filter_neutral", "Neutral")
    PhotoLookFilter.GOLDEN_FILM -> UiComponentsR.string.enum_photo_look_filter_golden_film
    PhotoLookFilter.NOIR -> UiComponentsR.string.enum_photo_look_filter_noir
    PhotoLookFilter.CYBER_NEON -> UiComponentsR.string.enum_photo_look_filter_cyber_neon
    PhotoLookFilter.PASTEL_DREAM -> UiComponentsR.string.enum_photo_look_filter_pastel_dream
    PhotoLookFilter.ARCTIC_FROST -> UiComponentsR.string.enum_photo_look_filter_arctic_frost
}

@StringRes
fun PoseBoneGroup.labelRes(): Int = when (this) {
    PoseBoneGroup.HEAD_SPINE -> UiComponentsR.string.enum_pose_bone_group_head_spine
    PoseBoneGroup.FACE -> UiComponentsR.string.enum_pose_bone_group_face
    PoseBoneGroup.LEFT_ARM -> UiComponentsR.string.enum_pose_bone_group_left_arm
    PoseBoneGroup.RIGHT_ARM -> UiComponentsR.string.enum_pose_bone_group_right_arm
    PoseBoneGroup.LEGS -> UiComponentsR.string.enum_pose_bone_group_legs
    PoseBoneGroup.HANDS -> UiComponentsR.string.enum_pose_bone_group_hands
}

@StringRes
fun CameraRailEasing.labelRes(): Int = when (this) {
    CameraRailEasing.LINEAR -> UiComponentsR.string.enum_camera_rail_easing_linear
    CameraRailEasing.EASE_IN_OUT -> UiComponentsR.string.enum_camera_rail_easing_ease_in_out
    CameraRailEasing.EASE_IN -> UiComponentsR.string.enum_camera_rail_easing_ease_in
    CameraRailEasing.EASE_OUT -> UiComponentsR.string.enum_camera_rail_easing_ease_out
}

@StringRes
fun LinkService.labelRes(): Int = when (this) {
    LinkService.TELEGRAM -> UiComponentsR.string.enum_link_service_telegram
    LinkService.DISCORD -> UiComponentsR.string.enum_link_service_discord
    LinkService.WEB -> UiComponentsR.string.enum_link_service_web
}

@StringRes
fun PoseJointSpec.labelRes(): Int = when (boneName) {
    "mHead" -> UiComponentsR.string.enum_pose_joint_head
    "mNeck" -> UiComponentsR.string.enum_pose_joint_neck
    "mChest" -> UiComponentsR.string.enum_pose_joint_chest
    "mTorso" -> UiComponentsR.string.enum_pose_joint_torso
    "mPelvis" -> UiComponentsR.string.enum_pose_joint_pelvis
    "mFaceJaw" -> UiComponentsR.string.enum_pose_joint_face_jaw
    "mFaceLipCornerLeft" -> UiComponentsR.string.enum_pose_joint_face_lip_corner_left
    "mFaceLipCornerRight" -> UiComponentsR.string.enum_pose_joint_face_lip_corner_right
    "mFaceLipUpperCenter" -> UiComponentsR.string.enum_pose_joint_face_lip_upper_center
    "mFaceLipLowerCenter" -> UiComponentsR.string.enum_pose_joint_face_lip_lower_center
    "mFaceEyeLidUpperLeft" -> UiComponentsR.string.enum_pose_joint_face_eyelid_upper_left
    "mFaceEyeLidUpperRight" -> UiComponentsR.string.enum_pose_joint_face_eyelid_upper_right
    "mFaceEyeLidLowerLeft" -> UiComponentsR.string.enum_pose_joint_face_eyelid_lower_left
    "mFaceEyeLidLowerRight" -> UiComponentsR.string.enum_pose_joint_face_eyelid_lower_right
    "mFaceEyebrowInnerLeft" -> UiComponentsR.string.enum_pose_joint_face_eyebrow_inner_left
    "mFaceEyebrowInnerRight" -> UiComponentsR.string.enum_pose_joint_face_eyebrow_inner_right
    "mFaceEyebrowCenterLeft" -> UiComponentsR.string.enum_pose_joint_face_eyebrow_center_left
    "mFaceEyebrowCenterRight" -> UiComponentsR.string.enum_pose_joint_face_eyebrow_center_right
    "mFaceEyebrowOuterLeft" -> UiComponentsR.string.enum_pose_joint_face_eyebrow_outer_left
    "mFaceEyebrowOuterRight" -> UiComponentsR.string.enum_pose_joint_face_eyebrow_outer_right
    "mFaceCheekUpperLeft" -> UiComponentsR.string.enum_pose_joint_face_cheek_upper_left
    "mFaceCheekUpperRight" -> UiComponentsR.string.enum_pose_joint_face_cheek_upper_right
    "mFaceCheekLowerLeft" -> UiComponentsR.string.enum_pose_joint_face_cheek_lower_left
    "mFaceCheekLowerRight" -> UiComponentsR.string.enum_pose_joint_face_cheek_lower_right
    "mCollarLeft" -> UiComponentsR.string.enum_pose_joint_collar_left
    "mShoulderLeft" -> UiComponentsR.string.enum_pose_joint_shoulder_left
    "mElbowLeft" -> UiComponentsR.string.enum_pose_joint_elbow_left
    "mWristLeft" -> UiComponentsR.string.enum_pose_joint_wrist_left
    "mCollarRight" -> UiComponentsR.string.enum_pose_joint_collar_right
    "mShoulderRight" -> UiComponentsR.string.enum_pose_joint_shoulder_right
    "mElbowRight" -> UiComponentsR.string.enum_pose_joint_elbow_right
    "mWristRight" -> UiComponentsR.string.enum_pose_joint_wrist_right
    "mHipLeft" -> UiComponentsR.string.enum_pose_joint_hip_left
    "mKneeLeft" -> UiComponentsR.string.enum_pose_joint_knee_left
    "mAnkleLeft" -> UiComponentsR.string.enum_pose_joint_ankle_left
    "mHipRight" -> UiComponentsR.string.enum_pose_joint_hip_right
    "mKneeRight" -> UiComponentsR.string.enum_pose_joint_knee_right
    "mAnkleRight" -> UiComponentsR.string.enum_pose_joint_ankle_right
    "mHandThumb1Left" -> UiComponentsR.string.enum_pose_joint_hand_thumb_left
    "mHandThumb2Left" -> UiComponentsR.string.enum_pose_joint_hand_thumb2_left
    "mHandThumb3Left" -> UiComponentsR.string.enum_pose_joint_hand_thumb3_left
    "mHandIndex1Left" -> UiComponentsR.string.enum_pose_joint_hand_index_left
    "mHandIndex2Left" -> UiComponentsR.string.enum_pose_joint_hand_index2_left
    "mHandIndex3Left" -> UiComponentsR.string.enum_pose_joint_hand_index3_left
    "mHandMiddle1Left" -> UiComponentsR.string.enum_pose_joint_hand_middle1_left
    "mHandMiddle2Left" -> UiComponentsR.string.enum_pose_joint_hand_middle2_left
    "mHandMiddle3Left" -> UiComponentsR.string.enum_pose_joint_hand_middle3_left
    "mHandRing1Left" -> UiComponentsR.string.enum_pose_joint_hand_ring1_left
    "mHandRing2Left" -> UiComponentsR.string.enum_pose_joint_hand_ring2_left
    "mHandRing3Left" -> UiComponentsR.string.enum_pose_joint_hand_ring3_left
    "mHandPinky1Left" -> UiComponentsR.string.enum_pose_joint_hand_pinky1_left
    "mHandPinky2Left" -> UiComponentsR.string.enum_pose_joint_hand_pinky2_left
    "mHandPinky3Left" -> UiComponentsR.string.enum_pose_joint_hand_pinky3_left
    "mHandThumb1Right" -> UiComponentsR.string.enum_pose_joint_hand_thumb_right
    "mHandThumb2Right" -> UiComponentsR.string.enum_pose_joint_hand_thumb2_right
    "mHandThumb3Right" -> UiComponentsR.string.enum_pose_joint_hand_thumb3_right
    "mHandIndex1Right" -> UiComponentsR.string.enum_pose_joint_hand_index_right
    "mHandIndex2Right" -> UiComponentsR.string.enum_pose_joint_hand_index2_right
    "mHandIndex3Right" -> UiComponentsR.string.enum_pose_joint_hand_index3_right
    "mHandMiddle1Right" -> UiComponentsR.string.enum_pose_joint_hand_middle1_right
    "mHandMiddle2Right" -> UiComponentsR.string.enum_pose_joint_hand_middle2_right
    "mHandMiddle3Right" -> UiComponentsR.string.enum_pose_joint_hand_middle3_right
    "mHandRing1Right" -> UiComponentsR.string.enum_pose_joint_hand_ring1_right
    "mHandRing2Right" -> UiComponentsR.string.enum_pose_joint_hand_ring2_right
    "mHandRing3Right" -> UiComponentsR.string.enum_pose_joint_hand_ring3_right
    "mHandPinky1Right" -> UiComponentsR.string.enum_pose_joint_hand_pinky1_right
    "mHandPinky2Right" -> UiComponentsR.string.enum_pose_joint_hand_pinky2_right
    "mHandPinky3Right" -> UiComponentsR.string.enum_pose_joint_hand_pinky3_right
    else -> UiComponentsR.string.enum_pose_joint_head
}

@StringRes
fun PrimPreset.labelRes(): Int = when (this) {
    PrimPreset.BOX -> UiComponentsR.string.enum_prim_preset_box
    PrimPreset.CYLINDER -> UiComponentsR.string.enum_prim_preset_cylinder
    PrimPreset.PRISM -> UiComponentsR.string.enum_prim_preset_prism
    PrimPreset.SPHERE -> UiComponentsR.string.enum_prim_preset_sphere
    PrimPreset.TORUS -> ViewerResourceBridge.stringResByName("enum_prim_preset_torus", "Torus")
    PrimPreset.TUBE -> ViewerResourceBridge.stringResByName("enum_prim_preset_tube", "Tube")
    PrimPreset.RING -> ViewerResourceBridge.stringResByName("enum_prim_preset_ring", "Ring")
}

@StringRes
fun StudioBackdropMode.labelRes(): Int = when (this) {
    StudioBackdropMode.WORLD -> UiComponentsR.string.enum_studio_backdrop_mode_world
    StudioBackdropMode.STUDIO_BLACK -> UiComponentsR.string.enum_studio_backdrop_mode_studio_black
    StudioBackdropMode.STUDIO_WHITE -> UiComponentsR.string.enum_studio_backdrop_mode_studio_white
    StudioBackdropMode.CHROMA_GREEN -> UiComponentsR.string.enum_studio_backdrop_mode_chroma_green
    StudioBackdropMode.SOFT_SLATE -> UiComponentsR.string.enum_studio_backdrop_mode_soft_slate
    StudioBackdropMode.CAMERA_PASSTHROUGH -> ViewerResourceBridge.stringResByName("enum_studio_backdrop_mode_camera_passthrough", "Camera Passthrough")
}

@StringRes
fun TurnaroundPreset.labelRes(): Int = when (this) {
    TurnaroundPreset.LOOKBOOK_4 -> ViewerResourceBridge.stringResByName("phototools_turnaround_preset_4", "4-Angle Lookbook (2x2)")
    TurnaroundPreset.VENDOR_6 -> ViewerResourceBridge.stringResByName("phototools_turnaround_preset_6", "6-Angle Vendor (3x2)")
    TurnaroundPreset.ORBIT_360_8 -> ViewerResourceBridge.stringResByName("phototools_turnaround_preset_8", "8-Angle 360° (4x2)")
}

@StringRes
fun StudioLightPlacement.labelRes(): Int = when (this) {
    StudioLightPlacement.KEY -> UiComponentsR.string.enum_studio_light_placement_key
    StudioLightPlacement.FILL -> UiComponentsR.string.enum_studio_light_placement_fill
    StudioLightPlacement.FRONT -> UiComponentsR.string.enum_studio_light_placement_front
    StudioLightPlacement.OVERHEAD -> UiComponentsR.string.enum_studio_light_placement_overhead
}

@StringRes
fun TerraformAction.labelRes(): Int = when (this) {
    TerraformAction.FLATTEN -> UiComponentsR.string.enum_terraform_action_flatten
    TerraformAction.RAISE -> UiComponentsR.string.enum_terraform_action_raise
    TerraformAction.LOWER -> UiComponentsR.string.enum_terraform_action_lower
    TerraformAction.SMOOTH -> UiComponentsR.string.enum_terraform_action_smooth
    TerraformAction.NOISE -> UiComponentsR.string.enum_terraform_action_noise
    TerraformAction.REVERT -> UiComponentsR.string.enum_terraform_action_revert
}

@StringRes
fun ToneMapperCurve.labelRes(): Int = when (this) {
    ToneMapperCurve.NEUTRAL -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_neutral", "Neutral")
    ToneMapperCurve.ACES -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_aces", "ACES")
    ToneMapperCurve.FILMIC -> UiComponentsR.string.enum_tone_mapper_curve_filmic
    ToneMapperCurve.AGX -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_agx", "AgX")
    ToneMapperCurve.AGX_PUNCHY -> UiComponentsR.string.enum_tone_mapper_curve_agx_punchy
    ToneMapperCurve.AGX_GOLDEN -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_agx_golden", "AgX Golden")
    ToneMapperCurve.PBR_NEUTRAL -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_pbr_neutral", "PBR Neutral")
    ToneMapperCurve.LINEAR -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_linear", "Linear")
}

@StringRes
fun WearableCategory.labelRes(): Int = when (this) {
    WearableCategory.BODY_PART -> UiComponentsR.string.enum_wearable_category_body_part
    WearableCategory.CLOTHING -> UiComponentsR.string.enum_wearable_category_clothing
    WearableCategory.BOM_COMPOSITE -> ViewerResourceBridge.stringResByName("enum_wearable_category_bom_composite", "Bakes on Mesh")
}

@StringRes
fun WearableType.labelRes(): Int = when (this) {
    WearableType.SHAPE -> ViewerResourceBridge.stringResByName("enum_wearable_type_shape", "Shape")
    WearableType.SKIN -> UiComponentsR.string.enum_wearable_type_skin
    WearableType.HAIR -> UiComponentsR.string.enum_wearable_type_hair
    WearableType.EYES -> UiComponentsR.string.enum_wearable_type_eyes
    WearableType.SHIRT -> UiComponentsR.string.enum_wearable_type_shirt
    WearableType.PANTS -> UiComponentsR.string.enum_wearable_type_pants
    WearableType.SHOES -> UiComponentsR.string.enum_wearable_type_shoes
    WearableType.SOCKS -> UiComponentsR.string.enum_wearable_type_socks
    WearableType.JACKET -> UiComponentsR.string.enum_wearable_type_jacket
    WearableType.GLOVES -> UiComponentsR.string.enum_wearable_type_gloves
    WearableType.UNDERSHIRT -> UiComponentsR.string.enum_wearable_type_undershirt
    WearableType.UNDERPANTS -> UiComponentsR.string.enum_wearable_type_underpants
    WearableType.SKIRT -> UiComponentsR.string.enum_wearable_type_skirt
    WearableType.ALPHA -> ViewerResourceBridge.stringResByName("enum_wearable_type_alpha", "Alpha Mask")
    WearableType.TATTOO -> ViewerResourceBridge.stringResByName("enum_wearable_type_tattoo", "Tattoo")
    WearableType.PHYSICS -> UiComponentsR.string.enum_wearable_type_physics
    WearableType.UNIVERSAL -> UiComponentsR.string.enum_wearable_type_universal
}

@StringRes
fun WeatherPreset.labelRes(): Int = when (this) {
    WeatherPreset.CLEAR -> UiComponentsR.string.enum_weather_preset_clear
    WeatherPreset.LIGHT_RAIN -> UiComponentsR.string.enum_weather_preset_light_rain
    WeatherPreset.THUNDERSTORM -> UiComponentsR.string.enum_weather_preset_thunderstorm
    WeatherPreset.GENTLE_SNOW -> UiComponentsR.string.enum_weather_preset_gentle_snow
    WeatherPreset.BLIZZARD -> ViewerResourceBridge.stringResByName("enum_weather_preset_blizzard", "Blizzard")
    WeatherPreset.MISTY_FOG -> UiComponentsR.string.enum_weather_preset_misty_fog
    WeatherPreset.NORTHERN_LIGHTS -> UiComponentsR.string.enum_weather_preset_northern_lights
}

/**
 * Centralized `@StringRes` display-label mappers for canonical sky preset keys and routine
 * step parameter keys. Canonical internal keys (e.g. `"Golden Hour"`, `"light_rain"`) remain
 * unchanged in persisted state, host APIs, MCP payloads, and Compose test tags.
 */
@StringRes
fun skyPresetLabelResOrNull(presetKey: String): Int? = when (presetKey.trim().lowercase()) {
    "region" -> ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_region", "Region")
    "sunrise" -> ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_sunrise", "Sunrise")
    "midday" -> ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_midday", "Midday")
    "golden hour", "golden_hour" -> ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_golden_hour", "Golden Hour")
    "portrait" -> ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_portrait", "Portrait")
    "sunset" -> ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_sunset", "Sunset")
    "midnight" -> ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_midnight", "Midnight")
    "custom" -> ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_custom", "Custom")
    else -> null
}

@StringRes
fun skyPresetLabelRes(presetKey: String): Int = skyPresetLabelResOrNull(presetKey) ?: ViewerResourceBridge.stringResByName("world_quick_prefs_sky_preset_region", "Region")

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
    "reset" -> ViewerResourceBridge.stringResByName("automation_camera_preset_reset", "Reset")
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
    1 -> UiComponentsR.string.enum_attachment_point_chest
    2 -> ViewerResourceBridge.stringResByName("enum_attachment_point_skull", "Skull")
    3 -> UiComponentsR.string.enum_attachment_point_left_shoulder
    4 -> UiComponentsR.string.enum_attachment_point_right_shoulder
    5 -> UiComponentsR.string.enum_attachment_point_left_hand
    6 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_hand", "Right Hand")
    7 -> UiComponentsR.string.enum_attachment_point_left_foot
    8 -> UiComponentsR.string.enum_attachment_point_right_foot
    9 -> UiComponentsR.string.enum_attachment_point_spine
    10 -> ViewerResourceBridge.stringResByName("enum_attachment_point_pelvis", "Pelvis")
    11 -> UiComponentsR.string.enum_attachment_point_mouth
    12 -> UiComponentsR.string.enum_attachment_point_chin
    13 -> UiComponentsR.string.enum_attachment_point_left_ear
    14 -> UiComponentsR.string.enum_attachment_point_right_ear
    15 -> UiComponentsR.string.enum_attachment_point_left_eyeball
    16 -> UiComponentsR.string.enum_attachment_point_right_eyeball
    17 -> UiComponentsR.string.enum_attachment_point_nose
    18 -> UiComponentsR.string.enum_attachment_point_right_upper_arm
    19 -> UiComponentsR.string.enum_attachment_point_right_forearm
    20 -> UiComponentsR.string.enum_attachment_point_left_upper_arm
    21 -> UiComponentsR.string.enum_attachment_point_left_forearm
    22 -> UiComponentsR.string.enum_attachment_point_right_hip
    23 -> UiComponentsR.string.enum_attachment_point_right_upper_leg
    24 -> UiComponentsR.string.enum_attachment_point_right_lower_leg
    25 -> UiComponentsR.string.enum_attachment_point_left_hip
    26 -> UiComponentsR.string.enum_attachment_point_left_upper_leg
    27 -> UiComponentsR.string.enum_attachment_point_left_lower_leg
    28 -> UiComponentsR.string.enum_attachment_point_stomach
    29 -> UiComponentsR.string.enum_attachment_point_left_pec
    30 -> UiComponentsR.string.enum_attachment_point_right_pec
    31 -> UiComponentsR.string.enum_attachment_point_hud_center_2
    32 -> UiComponentsR.string.enum_attachment_point_hud_top_right
    33 -> UiComponentsR.string.enum_attachment_point_hud_top
    34 -> UiComponentsR.string.enum_attachment_point_hud_top_left
    35 -> UiComponentsR.string.enum_attachment_point_hud_center
    36 -> UiComponentsR.string.enum_attachment_point_hud_bottom_left
    37 -> UiComponentsR.string.enum_attachment_point_hud_bottom
    38 -> UiComponentsR.string.enum_attachment_point_hud_bottom_right
    39 -> UiComponentsR.string.enum_attachment_point_neck
    40 -> UiComponentsR.string.enum_attachment_point_avatar_center
    41 -> UiComponentsR.string.enum_attachment_point_left_ring_finger
    42 -> UiComponentsR.string.enum_attachment_point_right_ring_finger
    43 -> UiComponentsR.string.enum_attachment_point_tail_base
    44 -> UiComponentsR.string.enum_attachment_point_tail_tip
    45 -> UiComponentsR.string.enum_attachment_point_left_wing
    46 -> UiComponentsR.string.enum_attachment_point_right_wing
    47 -> UiComponentsR.string.enum_attachment_point_jaw
    48 -> UiComponentsR.string.enum_attachment_point_alt_left_ear
    49 -> UiComponentsR.string.enum_attachment_point_alt_right_ear
    50 -> UiComponentsR.string.enum_attachment_point_alt_left_eye
    51 -> UiComponentsR.string.enum_attachment_point_alt_right_eye
    52 -> UiComponentsR.string.enum_attachment_point_tongue
    53 -> UiComponentsR.string.enum_attachment_point_groin
    54 -> UiComponentsR.string.enum_attachment_point_left_hind_foot
    55 -> UiComponentsR.string.enum_attachment_point_right_hind_foot
    else -> null
}

/**
 * Resolves a localized [UiText] display label for any Second Life attachment point ID, falling
 * back to a localized generic label for non-positive IDs (`<= 0`) and a localized numbered label
 * for unknown positive IDs (`> 55`).
 */
fun attachmentPointLabelUiText(pointId: Int): UiText {
    if (pointId <= 0) {
        return UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ATTACHMENT_POINT_GENERIC))
    }
    val resId = attachmentPointLabelResOrNull(pointId)
    return if (resId != null) {
        UiText.StringResource(resId)
    } else {
        UiText.StringResource(ViewerResourceBridge.stringResByName("enum_attachment_point_numbered", "Point #%1\$d"), pointId)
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
    AvatarTextureSlots.HEAD_BAKED -> UiComponentsR.string.enum_bom_channel_head
    AvatarTextureSlots.UPPER_BAKED -> UiComponentsR.string.enum_bom_channel_upper_body
    AvatarTextureSlots.LOWER_BAKED -> UiComponentsR.string.enum_bom_channel_lower_body
    AvatarTextureSlots.EYES_BAKED -> UiComponentsR.string.enum_bom_channel_eyes
    AvatarTextureSlots.SKIRT_BAKED -> UiComponentsR.string.enum_bom_channel_skirt
    AvatarTextureSlots.HAIR_BAKED -> UiComponentsR.string.enum_bom_channel_hair
    AvatarTextureSlots.LEFTARM_BAKED -> UiComponentsR.string.enum_bom_channel_left_arm
    AvatarTextureSlots.LEFTLEG_BAKED -> UiComponentsR.string.enum_bom_channel_left_leg
    AvatarTextureSlots.AUX1_BAKED -> UiComponentsR.string.enum_bom_channel_aux1
    AvatarTextureSlots.AUX2_BAKED -> UiComponentsR.string.enum_bom_channel_aux2
    AvatarTextureSlots.AUX3_BAKED -> UiComponentsR.string.enum_bom_channel_aux3
    else -> null
}

/**
 * Maps all 11 official Second Life / OpenSim Bakes on Mesh composite channel baked-slot IDs
 * (`AvatarTextureSlots.BOM_CHANNELS`) to localized compact chip `@StringRes` labels.
 */
@StringRes
fun bomChannelShortLabelResOrNull(bakedSlot: Int): Int? = when (bakedSlot) {
    AvatarTextureSlots.HEAD_BAKED -> UiComponentsR.string.enum_bom_channel_short_head
    AvatarTextureSlots.UPPER_BAKED -> UiComponentsR.string.enum_bom_channel_short_upper_body
    AvatarTextureSlots.LOWER_BAKED -> UiComponentsR.string.enum_bom_channel_short_lower_body
    AvatarTextureSlots.EYES_BAKED -> UiComponentsR.string.enum_bom_channel_short_eyes
    AvatarTextureSlots.SKIRT_BAKED -> UiComponentsR.string.enum_bom_channel_short_skirt
    AvatarTextureSlots.HAIR_BAKED -> UiComponentsR.string.enum_bom_channel_short_hair
    AvatarTextureSlots.LEFTARM_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_left_arm", "L. Arm")
    AvatarTextureSlots.LEFTLEG_BAKED -> UiComponentsR.string.enum_bom_channel_short_left_leg
    AvatarTextureSlots.AUX1_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_aux1", "Aux 1")
    AvatarTextureSlots.AUX2_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_aux2", "Aux 2")
    AvatarTextureSlots.AUX3_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_aux3", "Aux 3")
    else -> null
}

@StringRes
fun AvatarTextureSlots.BomChannelSpec.labelRes(): Int = bomChannelLabelResOrNull(bakedSlot) ?: ViewerResourceBridge.stringResByName("bom_layer_this_channel", "this channel")

@StringRes
fun AvatarTextureSlots.BomChannelSpec.shortLabelRes(): Int = bomChannelShortLabelResOrNull(bakedSlot) ?: ViewerResourceBridge.stringResByName("bom_layer_this_channel", "this channel")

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
    VideoPolicyBlockReason.CONSTRAINED_DEVICE -> ViewerResourceBridge.stringResByName("phototools_video_block_constrained_device", "Video recording is disabled on constrained devices")
    VideoPolicyBlockReason.LOW_GRAPHICS_PRESET -> ViewerResourceBridge.stringResByName("phototools_video_block_low_graphics_preset", "Video recording is disabled on the Low graphics preset")
    VideoPolicyBlockReason.BATTERY_SAVER -> ViewerResourceBridge.stringResByName("phototools_video_block_battery_saver", "Video recording is disabled while Battery Saver is active")
    VideoPolicyBlockReason.THERMAL_THROTTLING -> ViewerResourceBridge.stringResByName("phototools_video_block_thermal_throttling", "Video recording is disabled while the device is thermally throttling")
    VideoPolicyBlockReason.CONSERVE_BUDGET -> ViewerResourceBridge.stringResByName("phototools_video_block_conserve_budget", "Video recording is disabled while the renderer is in Conserve mode")
    VideoPolicyBlockReason.GPU_OVERLOADED -> ViewerResourceBridge.stringResByName("phototools_video_block_gpu_overloaded", "Video recording is disabled while the GPU is overloaded")
    VideoPolicyBlockReason.INSUFFICIENT_STORAGE -> ViewerResourceBridge.stringResByName("phototools_video_block_insufficient_storage", "Not enough free cache storage to start video recording")
}

/**
 * Maps all 169 official Second Life / OpenSim visual parameter sliders (`VisualParams.ALL_SLIDERS`)
 * to localized `@StringRes` labels. Reuses `ViewerResourceBridge.stringResByName("appearance_wearable_shape_hover_label", "Wearable Shape Hover")` for
 * `VisualParams.PARAM_ID_HOVER` so Body Shape Studio and Appearance Editor stay consistent.
 */
@StringRes
fun visualParamLabelResOrNull(paramId: Int): Int? = when (paramId) {
    33 -> UiComponentsR.string.appearance_param_shape_height
    34 -> UiComponentsR.string.appearance_param_shape_body_thickness
    80 -> UiComponentsR.string.appearance_param_shape_gender_male
    637 -> UiComponentsR.string.appearance_param_shape_body_fat
    VisualParams.PARAM_ID_HOVER -> ViewerResourceBridge.stringResByName("appearance_wearable_shape_hover_label", "Wearable Shape Hover")
    36 -> UiComponentsR.string.appearance_param_shape_shoulders
    38 -> UiComponentsR.string.appearance_param_shape_torso_length
    105 -> UiComponentsR.string.appearance_param_shape_breast_size
    157 -> UiComponentsR.string.appearance_param_shape_belly_size
    507 -> UiComponentsR.string.appearance_param_shape_breast_buoyancy
    649 -> UiComponentsR.string.appearance_param_shape_torso_muscles_female
    675 -> UiComponentsR.string.appearance_param_shape_hand_size
    676 -> UiComponentsR.string.appearance_param_shape_love_handles
    678 -> UiComponentsR.string.appearance_param_shape_torso_muscles_male
    683 -> UiComponentsR.string.appearance_param_shape_neck_thickness
    684 -> UiComponentsR.string.appearance_param_shape_breast_cleavage
    685 -> UiComponentsR.string.appearance_param_shape_pectorals
    693 -> UiComponentsR.string.appearance_param_shape_arm_length
    756 -> UiComponentsR.string.appearance_param_shape_neck_length
    37 -> UiComponentsR.string.appearance_param_shape_hip_width
    515 -> UiComponentsR.string.appearance_param_shape_foot_size
    652 -> UiComponentsR.string.appearance_param_shape_leg_muscles
    692 -> UiComponentsR.string.appearance_param_shape_leg_length
    753 -> UiComponentsR.string.appearance_param_shape_saddle_bags
    795 -> UiComponentsR.string.appearance_param_shape_butt_size
    841 -> UiComponentsR.string.appearance_param_shape_knee_angle
    842 -> UiComponentsR.string.appearance_param_shape_hip_length
    879 -> UiComponentsR.string.appearance_param_shape_package
    1 -> UiComponentsR.string.appearance_param_shape_brow_size
    10 -> UiComponentsR.string.appearance_param_shape_lower_cheeks
    14 -> UiComponentsR.string.appearance_param_shape_cheek_bones
    18 -> UiComponentsR.string.appearance_param_shape_upper_cheeks
    193 -> UiComponentsR.string.appearance_param_shape_head_shape
    629 -> UiComponentsR.string.appearance_param_shape_forehead_angle
    646 -> UiComponentsR.string.appearance_param_shape_egg_head
    647 -> UiComponentsR.string.appearance_param_shape_head_stretch
    662 -> UiComponentsR.string.appearance_param_shape_face_shear
    682 -> UiComponentsR.string.appearance_param_shape_head_size
    773 -> UiComponentsR.string.appearance_param_shape_head_length
    21 -> UiComponentsR.string.appearance_param_shape_upper_eyelid_fold
    23 -> UiComponentsR.string.appearance_param_shape_eye_bags
    24 -> UiComponentsR.string.appearance_param_shape_eye_opening
    196 -> UiComponentsR.string.appearance_param_shape_eye_spacing
    518 -> UiComponentsR.string.appearance_param_shape_eyelash_length
    650 -> UiComponentsR.string.appearance_param_shape_outer_eye_corner
    664 -> UiComponentsR.string.appearance_param_shape_eye_pop
    690 -> UiComponentsR.string.appearance_param_shape_eye_size
    765 -> UiComponentsR.string.appearance_param_shape_puffy_eyelids
    769 -> UiComponentsR.string.appearance_param_shape_eye_depth
    880 -> UiComponentsR.string.appearance_param_shape_inner_eye_corner
    15 -> UiComponentsR.string.appearance_param_shape_ear_angle
    22 -> UiComponentsR.string.appearance_param_shape_attached_earlobes
    35 -> UiComponentsR.string.appearance_param_shape_ear_size
    796 -> UiComponentsR.string.appearance_param_shape_ear_tips
    2 -> UiComponentsR.string.appearance_param_shape_nose_size
    4 -> UiComponentsR.string.appearance_param_shape_nostril_width
    6 -> UiComponentsR.string.appearance_param_shape_nose_tip_shape
    11 -> UiComponentsR.string.appearance_param_shape_upper_bridge
    19 -> UiComponentsR.string.appearance_param_shape_nose_tip_angle
    20 -> UiComponentsR.string.appearance_param_shape_nose_thickness
    27 -> UiComponentsR.string.appearance_param_shape_bridge_width
    517 -> UiComponentsR.string.appearance_param_shape_nose_width
    656 -> UiComponentsR.string.appearance_param_shape_crooked_nose
    758 -> UiComponentsR.string.appearance_param_shape_lower_bridge
    759 -> UiComponentsR.string.appearance_param_shape_nostril_division
    25 -> UiComponentsR.string.appearance_param_shape_lip_cleft
    155 -> UiComponentsR.string.appearance_param_shape_lip_width
    505 -> UiComponentsR.string.appearance_param_shape_lip_thickness
    506 -> UiComponentsR.string.appearance_param_shape_mouth_position
    653 -> UiComponentsR.string.appearance_param_shape_lip_fullness
    659 -> UiComponentsR.string.appearance_param_shape_mouth_corner
    663 -> UiComponentsR.string.appearance_param_shape_shift_mouth
    764 -> UiComponentsR.string.appearance_param_shape_lip_cleft_depth
    799 -> UiComponentsR.string.appearance_param_shape_lip_ratio
    5 -> UiComponentsR.string.appearance_param_shape_chin_cleft
    7 -> UiComponentsR.string.appearance_param_shape_chin_angle
    8 -> UiComponentsR.string.appearance_param_shape_chin_neck
    12 -> UiComponentsR.string.appearance_param_shape_jowls
    13 -> UiComponentsR.string.appearance_param_shape_upper_chin_cleft
    17 -> UiComponentsR.string.appearance_param_shape_jaw_shape
    185 -> UiComponentsR.string.appearance_param_shape_chin_depth
    665 -> UiComponentsR.string.appearance_param_shape_jaw_jut
    760 -> UiComponentsR.string.appearance_param_shape_jaw_angle
    110 -> UiComponentsR.string.appearance_param_skin_color
    111 -> UiComponentsR.string.appearance_param_skin_pigment
    108 -> UiComponentsR.string.appearance_param_skin_tone_hue
    116 -> UiComponentsR.string.appearance_param_skin_rosy_complexion
    117 -> UiComponentsR.string.appearance_param_skin_lip_pinkness
    165 -> UiComponentsR.string.appearance_param_skin_freckles
    775 -> UiComponentsR.string.appearance_param_skin_body_freckles
    701 -> UiComponentsR.string.appearance_param_skin_lipstick
    702 -> UiComponentsR.string.appearance_param_skin_lipgloss
    703 -> UiComponentsR.string.appearance_param_skin_eyeliner
    704 -> UiComponentsR.string.appearance_param_skin_blush
    113 -> UiComponentsR.string.appearance_param_hair_red
    114 -> UiComponentsR.string.appearance_param_hair_blonde
    115 -> UiComponentsR.string.appearance_param_hair_white
    763 -> UiComponentsR.string.appearance_param_hair_volume
    130 -> UiComponentsR.string.appearance_param_hair_front_fringe
    131 -> UiComponentsR.string.appearance_param_hair_side_fringe
    132 -> UiComponentsR.string.appearance_param_hair_back_fringe
    133 -> UiComponentsR.string.appearance_param_hair_front
    134 -> UiComponentsR.string.appearance_param_hair_sides
    750 -> UiComponentsR.string.appearance_param_hair_eyebrow_density
    98 -> UiComponentsR.string.appearance_param_eyes_lightness
    99 -> UiComponentsR.string.appearance_param_eyes_color
    800 -> UiComponentsR.string.appearance_param_shirt_sleeve_length
    801 -> UiComponentsR.string.appearance_param_shirt_bottom_length
    802 -> UiComponentsR.string.appearance_param_shirt_collar_front
    781 -> UiComponentsR.string.appearance_param_shirt_collar_back
    828 -> UiComponentsR.string.appearance_param_shirt_fit
    815 -> UiComponentsR.string.appearance_param_pants_length
    814 -> UiComponentsR.string.appearance_param_pants_waist_height
    816 -> UiComponentsR.string.appearance_param_pants_fit
    654 -> UiComponentsR.string.appearance_param_shoes_toe_thickness
    616 -> UiComponentsR.string.appearance_param_shoes_height
    198 -> UiComponentsR.string.appearance_param_shoes_heel_height
    503 -> UiComponentsR.string.appearance_param_shoes_platform_height
    617 -> UiComponentsR.string.appearance_param_socks_length
    606 -> UiComponentsR.string.appearance_param_jacket_sleeve_length
    607 -> UiComponentsR.string.appearance_param_jacket_collar_front
    608 -> UiComponentsR.string.appearance_param_jacket_length
    609 -> UiComponentsR.string.appearance_param_jacket_open_front
    780 -> UiComponentsR.string.appearance_param_jacket_collar_back
    93 -> UiComponentsR.string.appearance_param_gloves_length
    844 -> UiComponentsR.string.appearance_param_gloves_finger_length
    603 -> UiComponentsR.string.appearance_param_undershirt_sleeve_length
    604 -> UiComponentsR.string.appearance_param_undershirt_bottom_length
    605 -> UiComponentsR.string.appearance_param_undershirt_collar_front
    779 -> UiComponentsR.string.appearance_param_undershirt_collar_back
    619 -> UiComponentsR.string.appearance_param_underpants_length
    624 -> UiComponentsR.string.appearance_param_underpants_waist_height
    858 -> UiComponentsR.string.appearance_param_skirt_length
    859 -> UiComponentsR.string.appearance_param_skirt_slit_front
    860 -> UiComponentsR.string.appearance_param_skirt_slit_back
    848 -> UiComponentsR.string.appearance_param_skirt_poofiness
    10000 -> UiComponentsR.string.appearance_param_physics_breast_mass
    10001 -> UiComponentsR.string.appearance_param_physics_breast_gravity
    10002 -> UiComponentsR.string.appearance_param_physics_breast_drag
    10003 -> UiComponentsR.string.appearance_param_physics_breast_bounce
    10004 -> UiComponentsR.string.appearance_param_physics_breast_spring
    10005 -> UiComponentsR.string.appearance_param_physics_breast_gain
    10006 -> UiComponentsR.string.appearance_param_physics_breast_damping
    10007 -> UiComponentsR.string.appearance_param_physics_breast_cleavage
    10008 -> UiComponentsR.string.appearance_param_physics_breast_cleavage_spring
    10009 -> UiComponentsR.string.appearance_param_physics_breast_cleavage_gain
    10010 -> UiComponentsR.string.appearance_param_physics_breast_cleavage_damping
    10029 -> UiComponentsR.string.appearance_param_physics_breast_sway
    10030 -> UiComponentsR.string.appearance_param_physics_breast_sway_spring
    10031 -> UiComponentsR.string.appearance_param_physics_breast_sway_gain
    10032 -> UiComponentsR.string.appearance_param_physics_breast_sway_damping
    10011 -> UiComponentsR.string.appearance_param_physics_belly_mass
    10012 -> UiComponentsR.string.appearance_param_physics_belly_gravity
    10013 -> UiComponentsR.string.appearance_param_physics_belly_drag
    10014 -> UiComponentsR.string.appearance_param_physics_belly_bounce
    10015 -> UiComponentsR.string.appearance_param_physics_belly_spring
    10016 -> UiComponentsR.string.appearance_param_physics_belly_gain
    10017 -> UiComponentsR.string.appearance_param_physics_belly_damping
    10018 -> UiComponentsR.string.appearance_param_physics_butt_mass
    10019 -> UiComponentsR.string.appearance_param_physics_butt_gravity
    10020 -> UiComponentsR.string.appearance_param_physics_butt_drag
    10021 -> UiComponentsR.string.appearance_param_physics_butt_bounce
    10022 -> UiComponentsR.string.appearance_param_physics_butt_bounce_spring
    10023 -> UiComponentsR.string.appearance_param_physics_butt_bounce_gain
    10024 -> UiComponentsR.string.appearance_param_physics_butt_bounce_damping
    10025 -> UiComponentsR.string.appearance_param_physics_butt_sway
    10026 -> UiComponentsR.string.appearance_param_physics_butt_sway_spring
    10027 -> UiComponentsR.string.appearance_param_physics_butt_sway_gain
    10028 -> UiComponentsR.string.appearance_param_physics_butt_sway_damping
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
    AvatarTextureSlots.HEAD_BODYPAINT -> UiComponentsR.string.appearance_texture_slot_head_bodypaint
    AvatarTextureSlots.UPPER_BODYPAINT -> UiComponentsR.string.appearance_texture_slot_upper_bodypaint
    AvatarTextureSlots.LOWER_BODYPAINT -> UiComponentsR.string.appearance_texture_slot_lower_bodypaint
    AvatarTextureSlots.HAIR -> UiComponentsR.string.appearance_texture_slot_hair
    AvatarTextureSlots.EYES_IRIS -> UiComponentsR.string.appearance_texture_slot_eyes_iris
    AvatarTextureSlots.UPPER_SHIRT -> UiComponentsR.string.appearance_texture_slot_upper_shirt
    AvatarTextureSlots.LOWER_PANTS -> UiComponentsR.string.appearance_texture_slot_lower_pants
    AvatarTextureSlots.LOWER_SHOES -> UiComponentsR.string.appearance_texture_slot_lower_shoes
    AvatarTextureSlots.LOWER_SOCKS -> UiComponentsR.string.appearance_texture_slot_lower_socks
    AvatarTextureSlots.UPPER_JACKET -> UiComponentsR.string.appearance_texture_slot_upper_jacket
    AvatarTextureSlots.LOWER_JACKET -> UiComponentsR.string.appearance_texture_slot_lower_jacket
    AvatarTextureSlots.UPPER_GLOVES -> UiComponentsR.string.appearance_texture_slot_upper_gloves
    AvatarTextureSlots.UPPER_UNDERSHIRT -> UiComponentsR.string.appearance_texture_slot_upper_undershirt
    AvatarTextureSlots.LOWER_UNDERPANTS -> UiComponentsR.string.appearance_texture_slot_lower_underpants
    AvatarTextureSlots.SKIRT -> UiComponentsR.string.appearance_texture_slot_skirt
    AvatarTextureSlots.HEAD_TATTOO -> UiComponentsR.string.appearance_texture_slot_head_tattoo
    AvatarTextureSlots.UPPER_TATTOO -> UiComponentsR.string.appearance_texture_slot_upper_tattoo
    AvatarTextureSlots.LOWER_TATTOO -> UiComponentsR.string.appearance_texture_slot_lower_tattoo
    AvatarTextureSlots.HEAD_ALPHA -> UiComponentsR.string.appearance_texture_slot_head_alpha
    AvatarTextureSlots.UPPER_ALPHA -> UiComponentsR.string.appearance_texture_slot_upper_alpha
    AvatarTextureSlots.LOWER_ALPHA -> UiComponentsR.string.appearance_texture_slot_lower_alpha
    AvatarTextureSlots.EYES_ALPHA -> UiComponentsR.string.appearance_texture_slot_eyes_alpha
    AvatarTextureSlots.HAIR_ALPHA -> UiComponentsR.string.appearance_texture_slot_hair_alpha
    AvatarTextureSlots.HEAD_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_head_universal_tattoo
    AvatarTextureSlots.UPPER_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_upper_universal_tattoo
    AvatarTextureSlots.LOWER_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_lower_universal_tattoo
    AvatarTextureSlots.SKIRT_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_skirt_universal_tattoo
    AvatarTextureSlots.HAIR_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_hair_universal_tattoo
    AvatarTextureSlots.EYES_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_eyes_universal_tattoo
    AvatarTextureSlots.LEFT_ARM_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_left_arm_universal_tattoo
    AvatarTextureSlots.LEFT_LEG_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_left_leg_universal_tattoo
    AvatarTextureSlots.AUX1_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_aux1_universal_tattoo
    AvatarTextureSlots.AUX2_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_aux2_universal_tattoo
    AvatarTextureSlots.AUX3_UNIVERSAL_TATTOO -> UiComponentsR.string.appearance_texture_slot_aux3_universal_tattoo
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
    "Arms" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_ARMS)
    "Body" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_BODY)
    "Chin" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_CHIN)
    "Ears" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_EARS)
    "Extremities" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_EXTREMITIES)
    "Eyes" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_EYES)
    "Head" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_HEAD)
    "Legs" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_LEGS)
    "Mouth" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_MOUTH)
    "Nose" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_NOSE)
    "Torso" -> ViewerResourceBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_APPEARANCE_SHAPE_CATEGORY_TORSO)
    VisualParams.PHYSICS_CAT_BREAST_BOUNCE -> UiComponentsR.string.settings_outfits_appearance_physics_cat_breast_bounce
    VisualParams.PHYSICS_CAT_BREAST_CLEAVAGE_SWAY -> UiComponentsR.string.settings_outfits_appearance_physics_cat_breast_cleavage_sway
    VisualParams.PHYSICS_CAT_BELLY_BOUNCE -> UiComponentsR.string.settings_outfits_appearance_physics_cat_belly_bounce
    VisualParams.PHYSICS_CAT_BUTT_BOUNCE_SWAY -> UiComponentsR.string.settings_outfits_appearance_physics_cat_butt_bounce_sway
    "Skin Pigment" -> UiComponentsR.string.appearance_wearable_category_skin_pigment
    "Facial Detail" -> UiComponentsR.string.appearance_wearable_category_facial_detail
    "Hair Color" -> UiComponentsR.string.appearance_wearable_category_hair_color
    "Hair Style" -> UiComponentsR.string.appearance_wearable_category_hair_style
    "Eyebrows" -> UiComponentsR.string.appearance_wearable_category_eyebrows
    "Eye Pigment" -> UiComponentsR.string.appearance_wearable_category_eye_pigment
    "Shirt Fit" -> UiComponentsR.string.appearance_wearable_category_shirt_fit
    "Pants Fit" -> UiComponentsR.string.appearance_wearable_category_pants_fit
    "Shoes Fit" -> UiComponentsR.string.appearance_wearable_category_shoes_fit
    "Socks Fit" -> UiComponentsR.string.appearance_wearable_category_socks_fit
    "Jacket Fit" -> UiComponentsR.string.appearance_wearable_category_jacket_fit
    "Gloves Fit" -> UiComponentsR.string.appearance_wearable_category_gloves_fit
    "Undershirt Fit" -> UiComponentsR.string.appearance_wearable_category_undershirt_fit
    "Underpants Fit" -> UiComponentsR.string.appearance_wearable_category_underpants_fit
    "Skirt Fit" -> UiComponentsR.string.appearance_wearable_category_skirt_fit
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
