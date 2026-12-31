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

/**
 * Exhaustive `:app` string-resource mappers for pure-JVM `:core` enums.
 *
 * `:core` remains Android-free; every mapper uses an exhaustive `when (this)` without `else`
 * so adding a new enum entry fails compilation until localized.
 */

@StringRes
fun AbuseReportCategory.labelRes(): Int = when (this) {
    AbuseReportCategory.AGE_PLAY -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_age_play", "Age > Age play")
    AbuseReportCategory.AGE_ADULT_ON_TEEN -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_age_adult_on_teen", "Age > Adult resident on Teen Second Life")
    AbuseReportCategory.ASSAULT_COMBAT_SANDBOX -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_assault_combat_sandbox", "Assault > Combat Sandbox / Unsafe Area")
    AbuseReportCategory.ASSAULT_SAFE_AREA -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_assault_safe_area", "Assault > Safe Area")
    AbuseReportCategory.ASSAULT_SHOOTING_PUSHING -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_assault_shooting_pushing", "Assault > Shooting, pushing, or shoving another Resident")
    AbuseReportCategory.DISCLOSURE_REAL_WORLD_INFO -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_disclosure_real_world_info", "Disclosure > Real world information")
    AbuseReportCategory.DISCLOSURE_MONITORING_CONVERSATIONS -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_disclosure_monitoring_conversations", "Disclosure > Remotely monitoring conversations")
    AbuseReportCategory.DISCLOSURE_POSTED_LOGS -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_disclosure_posted_logs", "Disclosure > Shared or posted conversation logs")
    AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_disturbing_peace_region_resources", "Disturbing the peace > Unfair use of region resources")
    AbuseReportCategory.DISTURBING_PEACE_EXCESSIVE_SCRIPTS -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_disturbing_peace_excessive_scripts", "Disturbing the peace > Excessive scripted objects")
    AbuseReportCategory.DISTURBING_PEACE_OBJECT_LITTERING -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_disturbing_peace_object_littering", "Disturbing the peace > Object littering")
    AbuseReportCategory.DISTURBING_PEACE_REPETITIVE_SPAM -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_disturbing_peace_repetitive_spam", "Disturbing the peace > Repetitive spam")
    AbuseReportCategory.DISTURBING_PEACE_ADVERT_SPAM -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_disturbing_peace_advert_spam", "Disturbing the peace > Unwanted advert spam")
    AbuseReportCategory.FRAUD_LINDEN_DOLLAR -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_fraud_linden_dollar", "Fraud > L\$")
    AbuseReportCategory.FRAUD_LAND -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_fraud_land", "Fraud > Land")
    AbuseReportCategory.FRAUD_PYRAMID_SCHEME -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_fraud_pyramid_scheme", "Fraud > Pyramid scheme or chain letter")
    AbuseReportCategory.FRAUD_US_DOLLAR -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_fraud_us_dollar", "Fraud > US\$")
    AbuseReportCategory.HARASSMENT_AD_FARMS -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_harassment_ad_farms", "Harassment > Advertising farms / visual spam")
    AbuseReportCategory.HARASSMENT_DEFAMATION -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_harassment_defamation", "Harassment > Defaming individuals or groups")
    AbuseReportCategory.HARASSMENT_IMPEDING_MOVEMENT -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_harassment_impeding_movement", "Harassment > Impeding movement")
    AbuseReportCategory.HARASSMENT_SEXUAL -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_harassment_sexual", "Harassment > Sexual harassment")
    AbuseReportCategory.HARASSMENT_SOLICITATIONS -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_harassment_solicitations", "Harassment > Solicitations / inciting others to violate ToS")
    AbuseReportCategory.HARASSMENT_VERBAL_ABUSE -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_harassment_verbal_abuse", "Harassment > Verbal abuse")
    AbuseReportCategory.INDECENCY_OFFENSIVE_CONTENT -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_indecency_offensive_content", "Indecency > Broadly offensive content or conduct")
    AbuseReportCategory.INDECENCY_AVATAR_NAME -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_indecency_avatar_name", "Indecency > Inappropriate avatar name")
    AbuseReportCategory.INDECENCY_MATURE_IN_PG -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_indecency_mature_in_pg", "Indecency > Mature content in PG region")
    AbuseReportCategory.INDECENCY_INAPPROPRIATE_IN_MATURE -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_indecency_inappropriate_in_mature", "Indecency > Inappropriate content in Mature region")
    AbuseReportCategory.IP_CONTENT_REMOVAL -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_ip_content_removal", "Intellectual property infringement > Content removal")
    AbuseReportCategory.IP_COPYBOT -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_ip_copybot", "Intellectual property infringement > CopyBot or permissions exploit")
    AbuseReportCategory.INTOLERANCE -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_intolerance", "Intolerance")
    AbuseReportCategory.LAND_ENCROACHMENT_OBJECTS -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_land_encroachment_objects", "Land > Encroachment > Objects/textures")
    AbuseReportCategory.LAND_ENCROACHMENT_PARTICLES -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_land_encroachment_particles", "Land > Encroachment > Particles")
    AbuseReportCategory.LAND_ENCROACHMENT_TREES -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_land_encroachment_trees", "Land > Encroachment > Trees/plants")
    AbuseReportCategory.WAGERING_GAMBLING -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_wagering_gambling", "Wagering / gambling")
    AbuseReportCategory.OTHER -> ViewerResourceBridge.stringResByName("enum_abuse_report_category_other", "Other")
}

@StringRes
fun AoSlot.labelRes(): Int = when (this) {
    AoSlot.STAND -> ViewerResourceBridge.stringResByName("enum_ao_slot_stand", "Standing")
    AoSlot.WALK -> ViewerResourceBridge.stringResByName("enum_ao_slot_walk", "Walking")
    AoSlot.RUN -> ViewerResourceBridge.stringResByName("enum_ao_slot_run", "Running")
    AoSlot.FLY -> ViewerResourceBridge.stringResByName("enum_ao_slot_fly", "Flying")
    AoSlot.FLY_SLOW -> ViewerResourceBridge.stringResByName("enum_ao_slot_fly_slow", "Flying Slow")
    AoSlot.HOVER -> ViewerResourceBridge.stringResByName("enum_ao_slot_hover", "Hovering")
    AoSlot.FLY_UP -> ViewerResourceBridge.stringResByName("enum_ao_slot_fly_up", "Flying Up")
    AoSlot.FLY_DOWN -> ViewerResourceBridge.stringResByName("enum_ao_slot_fly_down", "Flying Down")
    AoSlot.SIT -> ViewerResourceBridge.stringResByName("enum_ao_slot_sit", "Sitting")
    AoSlot.GROUND_SIT -> ViewerResourceBridge.stringResByName("enum_ao_slot_ground_sit", "Ground Sit")
    AoSlot.PRE_JUMP -> ViewerResourceBridge.stringResByName("enum_ao_slot_pre_jump", "Pre-Jumping")
    AoSlot.JUMP -> ViewerResourceBridge.stringResByName("enum_ao_slot_jump", "Jumping")
    AoSlot.FALL -> ViewerResourceBridge.stringResByName("enum_ao_slot_fall", "Falling")
    AoSlot.LAND -> ViewerResourceBridge.stringResByName("enum_ao_slot_land", "Landing")
    AoSlot.SOFT_LAND -> ViewerResourceBridge.stringResByName("enum_ao_slot_soft_land", "Soft Landing")
    AoSlot.CROUCH -> ViewerResourceBridge.stringResByName("enum_ao_slot_crouch", "Crouching")
    AoSlot.CROUCH_WALK -> ViewerResourceBridge.stringResByName("enum_ao_slot_crouch_walk", "Crouch Walking")
    AoSlot.TURN_LEFT -> ViewerResourceBridge.stringResByName("enum_ao_slot_turn_left", "Turning Left")
    AoSlot.TURN_RIGHT -> ViewerResourceBridge.stringResByName("enum_ao_slot_turn_right", "Turning Right")
    AoSlot.SWIM_IDLE -> ViewerResourceBridge.stringResByName("enum_ao_slot_swim_idle", "Floating")
    AoSlot.SWIM_FORWARD -> ViewerResourceBridge.stringResByName("enum_ao_slot_swim_forward", "Swimming Forward")
    AoSlot.SWIM_UP -> ViewerResourceBridge.stringResByName("enum_ao_slot_swim_up", "Swimming Up")
    AoSlot.SWIM_DOWN -> ViewerResourceBridge.stringResByName("enum_ao_slot_swim_down", "Swimming Down")
    AoSlot.TYPING -> ViewerResourceBridge.stringResByName("enum_ao_slot_typing", "Typing")
}

@StringRes
fun AoSlot.shortLabelRes(): Int = when (this) {
    AoSlot.STAND -> ViewerResourceBridge.stringResByName("enum_ao_slot_stand_short_label", "Stand")
    AoSlot.WALK -> ViewerResourceBridge.stringResByName("enum_ao_slot_walk_short_label", "Walk")
    AoSlot.RUN -> ViewerResourceBridge.stringResByName("enum_ao_slot_run_short_label", "Run")
    AoSlot.FLY -> ViewerResourceBridge.stringResByName("enum_ao_slot_fly_short_label", "Fly")
    AoSlot.FLY_SLOW -> ViewerResourceBridge.stringResByName("enum_ao_slot_fly_slow_short_label", "Fly Slow")
    AoSlot.HOVER -> ViewerResourceBridge.stringResByName("enum_ao_slot_hover_short_label", "Hover")
    AoSlot.FLY_UP -> ViewerResourceBridge.stringResByName("enum_ao_slot_fly_up_short_label", "Fly Up")
    AoSlot.FLY_DOWN -> ViewerResourceBridge.stringResByName("enum_ao_slot_fly_down_short_label", "Fly Down")
    AoSlot.SIT -> ViewerResourceBridge.stringResByName("enum_ao_slot_sit_short_label", "Sit")
    AoSlot.GROUND_SIT -> ViewerResourceBridge.stringResByName("enum_ao_slot_ground_sit_short_label", "Ground Sit")
    AoSlot.PRE_JUMP -> ViewerResourceBridge.stringResByName("enum_ao_slot_pre_jump_short_label", "Pre-Jump")
    AoSlot.JUMP -> ViewerResourceBridge.stringResByName("enum_ao_slot_jump_short_label", "Jump")
    AoSlot.FALL -> ViewerResourceBridge.stringResByName("enum_ao_slot_fall_short_label", "Fall")
    AoSlot.LAND -> ViewerResourceBridge.stringResByName("enum_ao_slot_land_short_label", "Land")
    AoSlot.SOFT_LAND -> ViewerResourceBridge.stringResByName("enum_ao_slot_soft_land_short_label", "Soft Land")
    AoSlot.CROUCH -> ViewerResourceBridge.stringResByName("enum_ao_slot_crouch_short_label", "Crouch")
    AoSlot.CROUCH_WALK -> ViewerResourceBridge.stringResByName("enum_ao_slot_crouch_walk_short_label", "Crouch Walk")
    AoSlot.TURN_LEFT -> ViewerResourceBridge.stringResByName("enum_ao_slot_turn_left_short_label", "Turn L")
    AoSlot.TURN_RIGHT -> ViewerResourceBridge.stringResByName("enum_ao_slot_turn_right_short_label", "Turn R")
    AoSlot.SWIM_IDLE -> ViewerResourceBridge.stringResByName("enum_ao_slot_swim_idle_short_label", "Float")
    AoSlot.SWIM_FORWARD -> ViewerResourceBridge.stringResByName("enum_ao_slot_swim_forward_short_label", "Swim Fwd")
    AoSlot.SWIM_UP -> ViewerResourceBridge.stringResByName("enum_ao_slot_swim_up_short_label", "Swim Up")
    AoSlot.SWIM_DOWN -> ViewerResourceBridge.stringResByName("enum_ao_slot_swim_down_short_label", "Swim Down")
    AoSlot.TYPING -> ViewerResourceBridge.stringResByName("enum_ao_slot_typing_short_label", "Typing")
}

@StringRes
fun AoSitOverrideMode.labelRes(): Int = when (this) {
    AoSitOverrideMode.OFF -> ViewerResourceBridge.stringResByName("world_ao_sit_mode_off", "Off")
    AoSitOverrideMode.SMART -> ViewerResourceBridge.stringResByName("world_ao_sit_mode_smart", "Smart")
    AoSitOverrideMode.ALWAYS -> ViewerResourceBridge.stringResByName("world_ao_sit_mode_always", "Always")
}

@StringRes
fun AoSitOverrideMode.summaryRes(): Int = when (this) {
    AoSitOverrideMode.OFF -> ViewerResourceBridge.stringResByName("world_ao_sit_mode_off_summary", "Never overrides furniture sits; pauses AO when seated")
    AoSitOverrideMode.SMART -> ViewerResourceBridge.stringResByName("world_ao_sit_mode_smart_summary", "Uses AO sit on unscripted seats; yields to scripted furniture")
    AoSitOverrideMode.ALWAYS -> ViewerResourceBridge.stringResByName("world_ao_sit_mode_always_summary", "Always plays AO sit, even on scripted furniture and poseballs")
}

@StringRes
fun AssetBlacklistType.labelRes(): Int = when (this) {
    AssetBlacklistType.OBJECT -> ViewerResourceBridge.stringResByName("enum_asset_blacklist_type_object", "Object")
    AssetBlacklistType.AVATAR -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ASSET_BLACKLIST_TYPE_AVATAR)
    AssetBlacklistType.TEXTURE -> ViewerResourceBridge.stringResByName("enum_asset_blacklist_type_texture", "Texture")
    AssetBlacklistType.SOUND -> ViewerResourceBridge.stringResByName("enum_asset_blacklist_type_sound", "Sound")
}

@StringRes
fun BugReportSeverity.labelRes(): Int = when (this) {
    BugReportSeverity.FATAL_CRASH -> ViewerResourceBridge.stringResByName("enum_bug_report_severity_fatal_crash", "Fatal Crash")
    BugReportSeverity.NATIVE_OR_ANR -> ViewerResourceBridge.stringResByName("enum_bug_report_severity_native_or_anr", "Native / ANR")
    BugReportSeverity.RENDERER_ERROR -> ViewerResourceBridge.stringResByName("enum_bug_report_severity_renderer_error", "Renderer / Shader")
    BugReportSeverity.NETWORK_ERROR -> ViewerResourceBridge.stringResByName("enum_bug_report_severity_network_error", "Network / Grid")
    BugReportSeverity.NON_FATAL_ERROR -> ViewerResourceBridge.stringResByName("enum_bug_report_severity_non_fatal_error", "Non-Fatal Error")
    BugReportSeverity.USER_FEEDBACK -> ViewerResourceBridge.stringResByName("enum_bug_report_severity_user_feedback", "User Report")
}

@StringRes
fun BugReportStatus.labelRes(): Int = when (this) {
    BugReportStatus.PENDING -> ViewerResourceBridge.stringResByName("enum_bug_report_status_pending", "Pending")
    BugReportStatus.SENT -> ViewerResourceBridge.stringResByName("enum_bug_report_status_sent", "Sent")
    BugReportStatus.FAILED -> ViewerResourceBridge.stringResByName("enum_bug_report_status_failed", "Send Failed")
    BugReportStatus.DISMISSED -> ViewerResourceBridge.stringResByName("enum_bug_report_status_dismissed", "Dismissed")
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
    CacheBucket.SOUNDS -> ViewerResourceBridge.stringResByName("enum_cache_bucket_sounds_description", "Ogg Vorbis 3D object, gesture, trigger & ambient loop sounds")
    CacheBucket.STREAMING -> ViewerResourceBridge.stringResByName("enum_cache_bucket_streaming_description", "Media3 parcel audio/video streams, HLS segments & media buffers")
    CacheBucket.TEXTURES -> ViewerResourceBridge.stringResByName("enum_cache_bucket_textures_description", "Compressed J2C/JP2 scene, avatar, sky & UI textures")
    CacheBucket.MESHES_ASSETS -> ViewerResourceBridge.stringResByName("enum_cache_bucket_meshes_assets_description", "Rigged meshes, sculpt maps, animations, notecards & gestures")
    CacheBucket.GLTF_ASSETS -> ViewerResourceBridge.stringResByName("enum_cache_bucket_gltf_assets_description", "glTF 2.0 PBR materials, converted .glb/.gltf models & avatar PBR data")
    CacheBucket.DOWNLOADS -> ViewerResourceBridge.stringResByName("enum_cache_bucket_downloads_description", "Map tiles, playlists, web images & general HTTP asset downloads")
}

@StringRes
fun CameraMode.labelRes(): Int = when (this) {
    CameraMode.ORBIT -> ViewerResourceBridge.stringResByName("enum_camera_mode_orbit", "Follow")
    CameraMode.MOUSELOOK -> ViewerResourceBridge.stringResByName("enum_camera_mode_mouselook", "Mouselook")
    CameraMode.FOCUS -> ViewerResourceBridge.stringResByName("enum_camera_mode_focus", "Free Orbit")
    CameraMode.FREE_PAN -> ViewerResourceBridge.stringResByName("enum_camera_mode_free_pan", "Camera Pan")
    CameraMode.FLYCAM -> ViewerResourceBridge.stringResByName("enum_camera_mode_flycam", "Flycam")
}

@StringRes
fun CameraSnapPreset.labelRes(): Int = when (this) {
    CameraSnapPreset.BEHIND -> ViewerResourceBridge.stringResByName("enum_camera_snap_preset_behind", "Behind")
    CameraSnapPreset.SHOULDER -> ViewerResourceBridge.stringResByName("enum_camera_snap_preset_shoulder", "Shoulder")
    CameraSnapPreset.FRONT -> ViewerResourceBridge.stringResByName("enum_camera_snap_preset_front", "Front")
    CameraSnapPreset.LEFT -> ViewerResourceBridge.stringResByName("enum_camera_snap_preset_left", "Left")
    CameraSnapPreset.RIGHT -> ViewerResourceBridge.stringResByName("enum_camera_snap_preset_right", "Right")
    CameraSnapPreset.OVERHEAD -> ViewerResourceBridge.stringResByName("enum_camera_snap_preset_overhead", "Overhead")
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
    GridSearchLandType.ALL -> ViewerResourceBridge.stringResByName("enum_grid_search_land_type_all", "All")
    GridSearchLandType.AUCTION -> ViewerResourceBridge.stringResByName("enum_grid_search_land_type_auction", "Auction")
    GridSearchLandType.MAINLAND -> ViewerResourceBridge.stringResByName("enum_grid_search_land_type_mainland", "Mainland")
    GridSearchLandType.ESTATE -> ViewerResourceBridge.stringResByName("enum_grid_search_land_type_estate", "Estate")
}

@StringRes
fun GridSearchPlaceCategory.labelRes(): Int = when (this) {
    GridSearchPlaceCategory.ANY -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_any", "Any")
    GridSearchPlaceCategory.LINDEN -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_linden", "Linden Location")
    GridSearchPlaceCategory.ADULT -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_adult", "Adult")
    GridSearchPlaceCategory.ARTS -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_arts", "Arts & Culture")
    GridSearchPlaceCategory.BUSINESS -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_business", "Business")
    GridSearchPlaceCategory.EDUCATIONAL -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_educational", "Educational")
    GridSearchPlaceCategory.GAMING -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_gaming", "Gaming")
    GridSearchPlaceCategory.HANGOUT -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_hangout", "Hangout")
    GridSearchPlaceCategory.NEWCOMER -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_newcomer", "Newcomer Friendly")
    GridSearchPlaceCategory.PARK -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_park", "Parks & Nature")
    GridSearchPlaceCategory.RESIDENTIAL -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_residential", "Residential")
    GridSearchPlaceCategory.SHOPPING -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_shopping", "Shopping")
    GridSearchPlaceCategory.STAGE -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_stage", "Stage")
    GridSearchPlaceCategory.OTHER -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_other", "Other")
    GridSearchPlaceCategory.RENTAL -> ViewerResourceBridge.stringResByName("enum_grid_search_place_category_rental", "Rental")
}

@StringRes
fun ParcelCategory.labelRes(): Int = when (this) {
    ParcelCategory.NONE -> ViewerResourceBridge.stringResByName("enum_parcel_category_none", "None")
    ParcelCategory.LINDEN -> ViewerResourceBridge.stringResByName("enum_parcel_category_linden", "Linden Location")
    ParcelCategory.ADULT -> ViewerResourceBridge.stringResByName("enum_parcel_category_adult", "Adult")
    ParcelCategory.ARTS -> ViewerResourceBridge.stringResByName("enum_parcel_category_arts", "Arts & Culture")
    ParcelCategory.BUSINESS -> ViewerResourceBridge.stringResByName("enum_parcel_category_business", "Business")
    ParcelCategory.EDUCATIONAL -> ViewerResourceBridge.stringResByName("enum_parcel_category_educational", "Educational")
    ParcelCategory.GAMING -> ViewerResourceBridge.stringResByName("enum_parcel_category_gaming", "Gaming")
    ParcelCategory.HANGOUT -> ViewerResourceBridge.stringResByName("enum_parcel_category_hangout", "Hangout")
    ParcelCategory.NEWCOMER -> ViewerResourceBridge.stringResByName("enum_parcel_category_newcomer", "Newcomer Friendly")
    ParcelCategory.PARK -> ViewerResourceBridge.stringResByName("enum_parcel_category_park", "Parks & Nature")
    ParcelCategory.RESIDENTIAL -> ViewerResourceBridge.stringResByName("enum_parcel_category_residential", "Residential")
    ParcelCategory.SHOPPING -> ViewerResourceBridge.stringResByName("enum_parcel_category_shopping", "Shopping")
    ParcelCategory.STAGE -> ViewerResourceBridge.stringResByName("enum_parcel_category_stage", "Stage")
    ParcelCategory.OTHER -> ViewerResourceBridge.stringResByName("enum_parcel_category_other", "Other")
    ParcelCategory.RENTAL -> ViewerResourceBridge.stringResByName("enum_parcel_category_rental", "Rental")
}

@StringRes
fun GridSearchSortOrder.labelRes(): Int = when (this) {
    GridSearchSortOrder.DEFAULT -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_default", "Default")
    GridSearchSortOrder.PRICE_ASC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_price_asc", "Price ↑")
    GridSearchSortOrder.PRICE_DESC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_price_desc", "Price ↓")
    GridSearchSortOrder.PER_METER_ASC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_per_meter_asc", "L\$/m² ↑")
    GridSearchSortOrder.AREA_DESC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_area_desc", "Area ↓")
    GridSearchSortOrder.NAME_ASC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_name_asc", "Name A-Z")
    GridSearchSortOrder.DWELL_DESC -> ViewerResourceBridge.stringResByName("enum_grid_search_sort_order_dwell_desc", "Traffic ↓")
}

@StringRes
fun GridSearchTab.labelRes(): Int = when (this) {
    GridSearchTab.PLACES -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_PLACES)
    GridSearchTab.LAND_SALES -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_LAND_SALES)
    GridSearchTab.EVENTS -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_EVENTS)
    GridSearchTab.GROUPS -> ViewerResourceBridge.stringResByName("enum_grid_search_tab_groups", "Groups")
    GridSearchTab.PEOPLE -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_PEOPLE)
    GridSearchTab.CLASSIFIEDS -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_GRID_SEARCH_TAB_CLASSIFIEDS)
}

@StringRes
fun MaturityRating.labelRes(): Int = when (this) {
    MaturityRating.GENERAL -> ViewerResourceBridge.stringResByName("enum_maturity_rating_general", "General")
    MaturityRating.MODERATE -> ViewerResourceBridge.stringResByName("enum_maturity_rating_moderate", "Moderate")
    MaturityRating.ADULT -> ViewerResourceBridge.stringResByName("enum_maturity_rating_adult", "Adult")
}

@StringRes
fun McpAccessScope.labelRes(): Int = when (this) {
    McpAccessScope.LOOPBACK -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_loopback", "Device Only (127.0.0.1)")
    McpAccessScope.LAN -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_lan", "Private Wi-Fi / LAN")
    McpAccessScope.REMOTE_PUBLIC -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_remote_public", "Public / Tunnel Direct")
    McpAccessScope.INTERNET_RELAY -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_internet_relay", "Internet WSS Relay")
}

@StringRes
fun McpAccessScope.summaryRes(): Int = when (this) {
    McpAccessScope.LOOPBACK -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_loopback_summary", "Reachable only on this Android device or over ADB USB port forwarding.")
    McpAccessScope.LAN -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_lan_summary", "Binds strictly to your Wi-Fi IPv4 address over TLS (https://) with Bearer auth and SHA-256 certificate pinning.")
    McpAccessScope.REMOTE_PUBLIC -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_remote_public_summary", "Binds locally to 127.0.0.1 so external traffic must traverse your HTTPS tunnel, VPN, or reverse proxy.")
    McpAccessScope.INTERNET_RELAY -> ViewerResourceBridge.stringResByName("enum_mcp_access_scope_internet_relay_summary", "Connects outbound over encrypted TLS WebSocket (wss://) so remote MCP clients work behind cellular CGNAT or firewalls.")
}

@StringRes
fun McpAuditDecision.labelRes(): Int = when (this) {
    McpAuditDecision.ALLOWED -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_allowed", "Allowed")
    McpAuditDecision.APPROVED_ONCE -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_approved_once", "Approved Once")
    McpAuditDecision.APPROVED_SESSION -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_approved_session", "Approved (Session)")
    McpAuditDecision.DENIED_BY_POLICY -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_denied_by_policy", "Blocked (Off)")
    McpAuditDecision.DENIED_BY_USER -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_denied_by_user", "Denied")
    McpAuditDecision.TIMED_OUT -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_timed_out", "Timed Out")
    McpAuditDecision.KILLED -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_killed", "Kill Switch")
    McpAuditDecision.ERROR -> ViewerResourceBridge.stringResByName("enum_mcp_audit_decision_error", "Error")
}

@StringRes
fun McpPermissionProfile.labelRes(): Int = when (this) {
    McpPermissionProfile.SAFE_DEFAULT -> ViewerResourceBridge.stringResByName("enum_mcp_permission_profile_safe_default", "Safe Default")
    McpPermissionProfile.INTERACTIVE_ASK -> ViewerResourceBridge.stringResByName("enum_mcp_permission_profile_interactive_ask", "Guided (Ask)")
    McpPermissionProfile.FULL_APP_TEST -> ViewerResourceBridge.stringResByName("enum_mcp_permission_profile_full_app_test", "Full App & Test Mode")
    McpPermissionProfile.FULL_CONTROL -> ViewerResourceBridge.stringResByName("enum_mcp_permission_profile_full_control", "Full Control")
}

@StringRes
fun McpPermissionProfile.descriptionRes(): Int = when (this) {
    McpPermissionProfile.SAFE_DEFAULT -> ViewerResourceBridge.stringResByName("enum_mcp_permission_profile_safe_default_description", "Read-only inspection allowed; movement, social, app control, and tests ask first; world-building off.")
    McpPermissionProfile.INTERACTIVE_ASK -> ViewerResourceBridge.stringResByName("enum_mcp_permission_profile_interactive_ask_description", "Read-only & diagnostics allowed; all mutating and navigation tools require live tap confirmation.")
    McpPermissionProfile.FULL_APP_TEST -> ViewerResourceBridge.stringResByName("enum_mcp_permission_profile_full_app_test_description", "Allows MCP to drive UI navigation, graphics/settings, avatar controls, and full in-app test suites; world-building still asks.")
    McpPermissionProfile.FULL_CONTROL -> ViewerResourceBridge.stringResByName("enum_mcp_permission_profile_full_control_description", "Every MCP tool allowed, including world-building and full UI capture/interaction. Token auth, Emergency Kill Switch, and audit still apply; ends on any manual permission, profile, or session change.")
}

@StringRes
fun McpToolCategory.labelRes(): Int = when (this) {
    McpToolCategory.READ_ONLY -> ViewerResourceBridge.stringResByName("enum_mcp_tool_category_read_only", "Read-Only Inspection")
    McpToolCategory.APP_CONTROL -> ViewerResourceBridge.stringResByName("enum_mcp_tool_category_app_control", "App Control & Navigation")
    McpToolCategory.TESTING -> ViewerResourceBridge.stringResByName("enum_mcp_tool_category_testing", "App Testing & QA")
    McpToolCategory.NAVIGATION -> ViewerResourceBridge.stringResByName("enum_mcp_tool_category_navigation", "Navigation & Camera")
    McpToolCategory.SOCIAL -> ViewerResourceBridge.stringResByName("enum_mcp_tool_category_social", "Social & Avatar")
    McpToolCategory.CREATIVE -> ViewerResourceBridge.stringResByName("enum_mcp_tool_category_creative", "Weather & Photography")
    McpToolCategory.WORLD_BUILD -> ViewerResourceBridge.stringResByName("enum_mcp_tool_category_world_build", "World Building")
}

@StringRes
fun McpToolPermission.labelRes(): Int = when (this) {
    McpToolPermission.OFF -> ViewerResourceBridge.stringResByName("enum_mcp_tool_permission_off", "Off")
    McpToolPermission.ASK -> ViewerResourceBridge.stringResByName("enum_mcp_tool_permission_ask", "Ask")
    McpToolPermission.ALLOW -> ViewerResourceBridge.stringResByName("enum_mcp_tool_permission_allow", "Allow")
}

@StringRes
fun MeanCollisionType.descriptionRes(): Int = when (this) {
    MeanCollisionType.NONE -> ViewerResourceBridge.stringResByName("enum_mean_collision_type_none_description", "collided with you")
    MeanCollisionType.BUMP -> ViewerResourceBridge.stringResByName("enum_mean_collision_type_bump_description", "bumped into you")
    MeanCollisionType.PUSH_OBJECT -> ViewerResourceBridge.stringResByName("enum_mean_collision_type_push_object_description", "pushed you with llPushObject")
    MeanCollisionType.SELECTED_OBJECT -> ViewerResourceBridge.stringResByName("enum_mean_collision_type_selected_object_description", "hit you with a selected object")
    MeanCollisionType.SCRIPTED_OBJECT -> ViewerResourceBridge.stringResByName("enum_mean_collision_type_scripted_object_description", "hit you with a scripted object")
    MeanCollisionType.PHYSICAL_OBJECT -> ViewerResourceBridge.stringResByName("enum_mean_collision_type_physical_object_description", "hit you with a physical object")
    MeanCollisionType.UNKNOWN -> ViewerResourceBridge.stringResByName("enum_mean_collision_type_unknown_description", "collided with you")
}

@StringRes
fun MeshAnomalyType.labelRes(): Int = when (this) {
    MeshAnomalyType.REVERSED_NORMALS -> ViewerResourceBridge.stringResByName("enum_mesh_anomaly_type_reversed_normals", "Reversed Normals / Winding")
    MeshAnomalyType.DEGENERATE_NORMALS -> ViewerResourceBridge.stringResByName("enum_mesh_anomaly_type_degenerate_normals", "Zero or Non-Finite Normals")
    MeshAnomalyType.INVERTED_UV_COORDS -> ViewerResourceBridge.stringResByName("enum_mesh_anomaly_type_inverted_uv_coords", "Inverted UV Winding (Mirrored UVs)")
    MeshAnomalyType.OUT_OF_RANGE_UVS -> ViewerResourceBridge.stringResByName("enum_mesh_anomaly_type_out_of_range_uvs", "Non-Finite or Extreme UV Coordinates")
    MeshAnomalyType.NEGATIVE_OBJECT_SCALE -> ViewerResourceBridge.stringResByName("enum_mesh_anomaly_type_negative_object_scale", "Negative Object Scale")
    MeshAnomalyType.NEGATIVE_BIND_SHAPE_DETERMINANT -> ViewerResourceBridge.stringResByName("enum_mesh_anomaly_type_negative_bind_shape_determinant", "Negative Bind-Shape Matrix Scale")
    MeshAnomalyType.NEGATIVE_INVERSE_BIND_DETERMINANT -> ViewerResourceBridge.stringResByName("enum_mesh_anomaly_type_negative_inverse_bind_determinant", "Negative Joint Inverse-Bind Scale")
    MeshAnomalyType.NEGATIVE_TEXTURE_ENTRY_REPEATS -> ViewerResourceBridge.stringResByName("enum_mesh_anomaly_type_negative_texture_entry_repeats", "Inverted TextureEntry UV Repeats")
}

@StringRes
fun MeshAssetSourceKind.labelRes(): Int = when (this) {
    MeshAssetSourceKind.LLMESH -> ViewerResourceBridge.stringResByName("enum_mesh_asset_source_kind_llmesh", "LLMesh Asset")
    MeshAssetSourceKind.SCULPT -> ViewerResourceBridge.stringResByName("enum_mesh_asset_source_kind_sculpt", "Sculpt Map")
    MeshAssetSourceKind.PRIM_VOLUME -> ViewerResourceBridge.stringResByName("enum_mesh_asset_source_kind_prim_volume", "Procedural Prim")
    MeshAssetSourceKind.AVATAR_BODY -> ViewerResourceBridge.stringResByName("enum_mesh_asset_source_kind_avatar_body", "Avatar Body Rig")
}

@StringRes
fun MuteType.labelRes(): Int = when (this) {
    MuteType.BY_NAME -> ViewerResourceBridge.stringResByName("enum_mute_type_by_name", "By name")
    MuteType.AGENT -> ViewerResourceBridge.stringResByName("enum_mute_type_agent", "Resident")
    MuteType.OBJECT -> ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_MUTE_TYPE_OBJECT)
    MuteType.GROUP -> ViewerResourceBridge.stringResByName("enum_mute_type_group", "Group")
    MuteType.EXTERNAL -> ViewerResourceBridge.stringResByName("enum_mute_type_external", "External")
}

@StringRes
fun PhotoLookFilter.labelRes(): Int = when (this) {
    PhotoLookFilter.NEUTRAL -> ViewerResourceBridge.stringResByName("enum_photo_look_filter_neutral", "Neutral")
    PhotoLookFilter.GOLDEN_FILM -> ViewerResourceBridge.stringResByName("enum_photo_look_filter_golden_film", "Golden Film")
    PhotoLookFilter.NOIR -> ViewerResourceBridge.stringResByName("enum_photo_look_filter_noir", "Noir B&W")
    PhotoLookFilter.CYBER_NEON -> ViewerResourceBridge.stringResByName("enum_photo_look_filter_cyber_neon", "Cyber Neon")
    PhotoLookFilter.PASTEL_DREAM -> ViewerResourceBridge.stringResByName("enum_photo_look_filter_pastel_dream", "Pastel Dream")
    PhotoLookFilter.ARCTIC_FROST -> ViewerResourceBridge.stringResByName("enum_photo_look_filter_arctic_frost", "Arctic Frost")
}

@StringRes
fun PoseBoneGroup.labelRes(): Int = when (this) {
    PoseBoneGroup.HEAD_SPINE -> ViewerResourceBridge.stringResByName("enum_pose_bone_group_head_spine", "Head & Spine")
    PoseBoneGroup.FACE -> ViewerResourceBridge.stringResByName("enum_pose_bone_group_face", "Bento Face")
    PoseBoneGroup.LEFT_ARM -> ViewerResourceBridge.stringResByName("enum_pose_bone_group_left_arm", "Left Arm")
    PoseBoneGroup.RIGHT_ARM -> ViewerResourceBridge.stringResByName("enum_pose_bone_group_right_arm", "Right Arm")
    PoseBoneGroup.LEGS -> ViewerResourceBridge.stringResByName("enum_pose_bone_group_legs", "Legs")
    PoseBoneGroup.HANDS -> ViewerResourceBridge.stringResByName("enum_pose_bone_group_hands", "Bento Hands")
}

@StringRes
fun CameraRailEasing.labelRes(): Int = when (this) {
    CameraRailEasing.LINEAR -> ViewerResourceBridge.stringResByName("enum_camera_rail_easing_linear", "Linear")
    CameraRailEasing.EASE_IN_OUT -> ViewerResourceBridge.stringResByName("enum_camera_rail_easing_ease_in_out", "Ease In/Out")
    CameraRailEasing.EASE_IN -> ViewerResourceBridge.stringResByName("enum_camera_rail_easing_ease_in", "Ease In")
    CameraRailEasing.EASE_OUT -> ViewerResourceBridge.stringResByName("enum_camera_rail_easing_ease_out", "Ease Out")
}

@StringRes
fun LinkService.labelRes(): Int = when (this) {
    LinkService.TELEGRAM -> ViewerResourceBridge.stringResByName("enum_link_service_telegram", "Telegram")
    LinkService.DISCORD -> ViewerResourceBridge.stringResByName("enum_link_service_discord", "Discord")
    LinkService.WEB -> ViewerResourceBridge.stringResByName("enum_link_service_web", "Web")
}

@StringRes
fun PoseJointSpec.labelRes(): Int = when (boneName) {
    "mHead" -> ViewerResourceBridge.stringResByName("enum_pose_joint_head", "Head")
    "mNeck" -> ViewerResourceBridge.stringResByName("enum_pose_joint_neck", "Neck")
    "mChest" -> ViewerResourceBridge.stringResByName("enum_pose_joint_chest", "Chest")
    "mTorso" -> ViewerResourceBridge.stringResByName("enum_pose_joint_torso", "Torso")
    "mPelvis" -> ViewerResourceBridge.stringResByName("enum_pose_joint_pelvis", "Pelvis")
    "mFaceJaw" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_jaw", "Jaw")
    "mFaceLipCornerLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_lip_corner_left", "Left Lip Corner")
    "mFaceLipCornerRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_lip_corner_right", "Right Lip Corner")
    "mFaceLipUpperCenter" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_lip_upper_center", "Upper Lip")
    "mFaceLipLowerCenter" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_lip_lower_center", "Lower Lip")
    "mFaceEyeLidUpperLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyelid_upper_left", "Left Upper Lid")
    "mFaceEyeLidUpperRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyelid_upper_right", "Right Upper Lid")
    "mFaceEyeLidLowerLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyelid_lower_left", "Left Lower Lid")
    "mFaceEyeLidLowerRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyelid_lower_right", "Right Lower Lid")
    "mFaceEyebrowInnerLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyebrow_inner_left", "Left Brow Inner")
    "mFaceEyebrowInnerRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyebrow_inner_right", "Right Brow Inner")
    "mFaceEyebrowCenterLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyebrow_center_left", "Left Brow Center")
    "mFaceEyebrowCenterRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyebrow_center_right", "Right Brow Center")
    "mFaceEyebrowOuterLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyebrow_outer_left", "Left Brow Outer")
    "mFaceEyebrowOuterRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_eyebrow_outer_right", "Right Brow Outer")
    "mFaceCheekUpperLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_cheek_upper_left", "Left Cheek Upper")
    "mFaceCheekUpperRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_cheek_upper_right", "Right Cheek Upper")
    "mFaceCheekLowerLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_cheek_lower_left", "Left Cheek Lower")
    "mFaceCheekLowerRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_face_cheek_lower_right", "Right Cheek Lower")
    "mCollarLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_collar_left", "Left Collar")
    "mShoulderLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_shoulder_left", "Left Shoulder")
    "mElbowLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_elbow_left", "Left Elbow")
    "mWristLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_wrist_left", "Left Wrist")
    "mCollarRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_collar_right", "Right Collar")
    "mShoulderRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_shoulder_right", "Right Shoulder")
    "mElbowRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_elbow_right", "Right Elbow")
    "mWristRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_wrist_right", "Right Wrist")
    "mHipLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_hip_left", "Left Hip")
    "mKneeLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_knee_left", "Left Knee")
    "mAnkleLeft" -> ViewerResourceBridge.stringResByName("enum_pose_joint_ankle_left", "Left Ankle")
    "mHipRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_hip_right", "Right Hip")
    "mKneeRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_knee_right", "Right Knee")
    "mAnkleRight" -> ViewerResourceBridge.stringResByName("enum_pose_joint_ankle_right", "Right Ankle")
    "mHandIndex1Left" -> ViewerResourceBridge.stringResByName("enum_pose_joint_hand_index_left", "Left Index")
    "mHandThumb1Left" -> ViewerResourceBridge.stringResByName("enum_pose_joint_hand_thumb_left", "Left Thumb")
    "mHandIndex1Right" -> ViewerResourceBridge.stringResByName("enum_pose_joint_hand_index_right", "Right Index")
    "mHandThumb1Right" -> ViewerResourceBridge.stringResByName("enum_pose_joint_hand_thumb_right", "Right Thumb")
    else -> ViewerResourceBridge.stringResByName("enum_pose_joint_head", "Head")
}

@StringRes
fun PrimPreset.labelRes(): Int = when (this) {
    PrimPreset.BOX -> ViewerResourceBridge.stringResByName("enum_prim_preset_box", "Box")
    PrimPreset.CYLINDER -> ViewerResourceBridge.stringResByName("enum_prim_preset_cylinder", "Cylinder")
    PrimPreset.PRISM -> ViewerResourceBridge.stringResByName("enum_prim_preset_prism", "Prism")
    PrimPreset.SPHERE -> ViewerResourceBridge.stringResByName("enum_prim_preset_sphere", "Sphere")
    PrimPreset.TORUS -> ViewerResourceBridge.stringResByName("enum_prim_preset_torus", "Torus")
    PrimPreset.TUBE -> ViewerResourceBridge.stringResByName("enum_prim_preset_tube", "Tube")
    PrimPreset.RING -> ViewerResourceBridge.stringResByName("enum_prim_preset_ring", "Ring")
}

@StringRes
fun StudioBackdropMode.labelRes(): Int = when (this) {
    StudioBackdropMode.WORLD -> ViewerResourceBridge.stringResByName("enum_studio_backdrop_mode_world", "World Sky")
    StudioBackdropMode.STUDIO_BLACK -> ViewerResourceBridge.stringResByName("enum_studio_backdrop_mode_studio_black", "Studio Black")
    StudioBackdropMode.STUDIO_WHITE -> ViewerResourceBridge.stringResByName("enum_studio_backdrop_mode_studio_white", "Studio White")
    StudioBackdropMode.CHROMA_GREEN -> ViewerResourceBridge.stringResByName("enum_studio_backdrop_mode_chroma_green", "Chroma Green")
    StudioBackdropMode.SOFT_SLATE -> ViewerResourceBridge.stringResByName("enum_studio_backdrop_mode_soft_slate", "Soft Slate")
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
    StudioLightPlacement.KEY -> ViewerResourceBridge.stringResByName("enum_studio_light_placement_key", "Key")
    StudioLightPlacement.FILL -> ViewerResourceBridge.stringResByName("enum_studio_light_placement_fill", "Fill")
    StudioLightPlacement.FRONT -> ViewerResourceBridge.stringResByName("enum_studio_light_placement_front", "Front")
    StudioLightPlacement.OVERHEAD -> ViewerResourceBridge.stringResByName("enum_studio_light_placement_overhead", "Overhead")
}

@StringRes
fun TerraformAction.labelRes(): Int = when (this) {
    TerraformAction.FLATTEN -> ViewerResourceBridge.stringResByName("enum_terraform_action_flatten", "Flatten")
    TerraformAction.RAISE -> ViewerResourceBridge.stringResByName("enum_terraform_action_raise", "Raise")
    TerraformAction.LOWER -> ViewerResourceBridge.stringResByName("enum_terraform_action_lower", "Lower")
    TerraformAction.SMOOTH -> ViewerResourceBridge.stringResByName("enum_terraform_action_smooth", "Smooth")
    TerraformAction.NOISE -> ViewerResourceBridge.stringResByName("enum_terraform_action_noise", "Roughen")
    TerraformAction.REVERT -> ViewerResourceBridge.stringResByName("enum_terraform_action_revert", "Revert")
}

@StringRes
fun ToneMapperCurve.labelRes(): Int = when (this) {
    ToneMapperCurve.NEUTRAL -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_neutral", "Neutral")
    ToneMapperCurve.ACES -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_aces", "ACES")
    ToneMapperCurve.FILMIC -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_filmic", "Filmic")
    ToneMapperCurve.AGX -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_agx", "AgX")
    ToneMapperCurve.AGX_PUNCHY -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_agx_punchy", "AgX Punchy")
    ToneMapperCurve.AGX_GOLDEN -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_agx_golden", "AgX Golden")
    ToneMapperCurve.PBR_NEUTRAL -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_pbr_neutral", "PBR Neutral")
    ToneMapperCurve.LINEAR -> ViewerResourceBridge.stringResByName("enum_tone_mapper_curve_linear", "Linear")
}

@StringRes
fun WearableCategory.labelRes(): Int = when (this) {
    WearableCategory.BODY_PART -> ViewerResourceBridge.stringResByName("enum_wearable_category_body_part", "Body Part")
    WearableCategory.CLOTHING -> ViewerResourceBridge.stringResByName("enum_wearable_category_clothing", "Clothing")
    WearableCategory.BOM_COMPOSITE -> ViewerResourceBridge.stringResByName("enum_wearable_category_bom_composite", "Bakes on Mesh")
}

@StringRes
fun WearableType.labelRes(): Int = when (this) {
    WearableType.SHAPE -> ViewerResourceBridge.stringResByName("enum_wearable_type_shape", "Shape")
    WearableType.SKIN -> ViewerResourceBridge.stringResByName("enum_wearable_type_skin", "Skin")
    WearableType.HAIR -> ViewerResourceBridge.stringResByName("enum_wearable_type_hair", "Hair")
    WearableType.EYES -> ViewerResourceBridge.stringResByName("enum_wearable_type_eyes", "Eyes")
    WearableType.SHIRT -> ViewerResourceBridge.stringResByName("enum_wearable_type_shirt", "Shirt")
    WearableType.PANTS -> ViewerResourceBridge.stringResByName("enum_wearable_type_pants", "Pants")
    WearableType.SHOES -> ViewerResourceBridge.stringResByName("enum_wearable_type_shoes", "Shoes")
    WearableType.SOCKS -> ViewerResourceBridge.stringResByName("enum_wearable_type_socks", "Socks")
    WearableType.JACKET -> ViewerResourceBridge.stringResByName("enum_wearable_type_jacket", "Jacket")
    WearableType.GLOVES -> ViewerResourceBridge.stringResByName("enum_wearable_type_gloves", "Gloves")
    WearableType.UNDERSHIRT -> ViewerResourceBridge.stringResByName("enum_wearable_type_undershirt", "Undershirt")
    WearableType.UNDERPANTS -> ViewerResourceBridge.stringResByName("enum_wearable_type_underpants", "Underpants")
    WearableType.SKIRT -> ViewerResourceBridge.stringResByName("enum_wearable_type_skirt", "Skirt")
    WearableType.ALPHA -> ViewerResourceBridge.stringResByName("enum_wearable_type_alpha", "Alpha Mask")
    WearableType.TATTOO -> ViewerResourceBridge.stringResByName("enum_wearable_type_tattoo", "Tattoo")
    WearableType.PHYSICS -> ViewerResourceBridge.stringResByName("enum_wearable_type_physics", "Physics")
    WearableType.UNIVERSAL -> ViewerResourceBridge.stringResByName("enum_wearable_type_universal", "Universal BoM")
}

@StringRes
fun WeatherPreset.labelRes(): Int = when (this) {
    WeatherPreset.CLEAR -> ViewerResourceBridge.stringResByName("enum_weather_preset_clear", "Clear")
    WeatherPreset.LIGHT_RAIN -> ViewerResourceBridge.stringResByName("enum_weather_preset_light_rain", "Light Rain")
    WeatherPreset.THUNDERSTORM -> ViewerResourceBridge.stringResByName("enum_weather_preset_thunderstorm", "Thunderstorm")
    WeatherPreset.GENTLE_SNOW -> ViewerResourceBridge.stringResByName("enum_weather_preset_gentle_snow", "Gentle Snow")
    WeatherPreset.BLIZZARD -> ViewerResourceBridge.stringResByName("enum_weather_preset_blizzard", "Blizzard")
    WeatherPreset.MISTY_FOG -> ViewerResourceBridge.stringResByName("enum_weather_preset_misty_fog", "Misty Fog")
    WeatherPreset.NORTHERN_LIGHTS -> ViewerResourceBridge.stringResByName("enum_weather_preset_northern_lights", "Northern Lights")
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
    1 -> ViewerResourceBridge.stringResByName("enum_attachment_point_chest", "Chest")
    2 -> ViewerResourceBridge.stringResByName("enum_attachment_point_skull", "Skull")
    3 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_shoulder", "Left Shoulder")
    4 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_shoulder", "Right Shoulder")
    5 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_hand", "Left Hand")
    6 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_hand", "Right Hand")
    7 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_foot", "Left Foot")
    8 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_foot", "Right Foot")
    9 -> ViewerResourceBridge.stringResByName("enum_attachment_point_spine", "Spine")
    10 -> ViewerResourceBridge.stringResByName("enum_attachment_point_pelvis", "Pelvis")
    11 -> ViewerResourceBridge.stringResByName("enum_attachment_point_mouth", "Mouth")
    12 -> ViewerResourceBridge.stringResByName("enum_attachment_point_chin", "Chin")
    13 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_ear", "Left Ear")
    14 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_ear", "Right Ear")
    15 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_eyeball", "Left Eyeball")
    16 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_eyeball", "Right Eyeball")
    17 -> ViewerResourceBridge.stringResByName("enum_attachment_point_nose", "Nose")
    18 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_upper_arm", "Right Upper Arm")
    19 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_forearm", "Right Forearm")
    20 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_upper_arm", "Left Upper Arm")
    21 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_forearm", "Left Forearm")
    22 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_hip", "Right Hip")
    23 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_upper_leg", "Right Upper Leg")
    24 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_lower_leg", "Right Lower Leg")
    25 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_hip", "Left Hip")
    26 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_upper_leg", "Left Upper Leg")
    27 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_lower_leg", "Left Lower Leg")
    28 -> ViewerResourceBridge.stringResByName("enum_attachment_point_stomach", "Stomach")
    29 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_pec", "Left Pec")
    30 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_pec", "Right Pec")
    31 -> ViewerResourceBridge.stringResByName("enum_attachment_point_hud_center_2", "HUD Center 2")
    32 -> ViewerResourceBridge.stringResByName("enum_attachment_point_hud_top_right", "HUD Top Right")
    33 -> ViewerResourceBridge.stringResByName("enum_attachment_point_hud_top", "HUD Top")
    34 -> ViewerResourceBridge.stringResByName("enum_attachment_point_hud_top_left", "HUD Top Left")
    35 -> ViewerResourceBridge.stringResByName("enum_attachment_point_hud_center", "HUD Center")
    36 -> ViewerResourceBridge.stringResByName("enum_attachment_point_hud_bottom_left", "HUD Bottom Left")
    37 -> ViewerResourceBridge.stringResByName("enum_attachment_point_hud_bottom", "HUD Bottom")
    38 -> ViewerResourceBridge.stringResByName("enum_attachment_point_hud_bottom_right", "HUD Bottom Right")
    39 -> ViewerResourceBridge.stringResByName("enum_attachment_point_neck", "Neck")
    40 -> ViewerResourceBridge.stringResByName("enum_attachment_point_avatar_center", "Avatar Center")
    41 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_ring_finger", "Left Ring Finger")
    42 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_ring_finger", "Right Ring Finger")
    43 -> ViewerResourceBridge.stringResByName("enum_attachment_point_tail_base", "Tail Base")
    44 -> ViewerResourceBridge.stringResByName("enum_attachment_point_tail_tip", "Tail Tip")
    45 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_wing", "Left Wing")
    46 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_wing", "Right Wing")
    47 -> ViewerResourceBridge.stringResByName("enum_attachment_point_jaw", "Jaw")
    48 -> ViewerResourceBridge.stringResByName("enum_attachment_point_alt_left_ear", "Alt Left Ear")
    49 -> ViewerResourceBridge.stringResByName("enum_attachment_point_alt_right_ear", "Alt Right Ear")
    50 -> ViewerResourceBridge.stringResByName("enum_attachment_point_alt_left_eye", "Alt Left Eye")
    51 -> ViewerResourceBridge.stringResByName("enum_attachment_point_alt_right_eye", "Alt Right Eye")
    52 -> ViewerResourceBridge.stringResByName("enum_attachment_point_tongue", "Tongue")
    53 -> ViewerResourceBridge.stringResByName("enum_attachment_point_groin", "Groin")
    54 -> ViewerResourceBridge.stringResByName("enum_attachment_point_left_hind_foot", "Left Hind Foot")
    55 -> ViewerResourceBridge.stringResByName("enum_attachment_point_right_hind_foot", "Right Hind Foot")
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
    AvatarTextureSlots.HEAD_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_head", "Head")
    AvatarTextureSlots.UPPER_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_upper_body", "Upper Body")
    AvatarTextureSlots.LOWER_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_lower_body", "Lower Body")
    AvatarTextureSlots.EYES_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_eyes", "Eyes")
    AvatarTextureSlots.SKIRT_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_skirt", "Skirt")
    AvatarTextureSlots.HAIR_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_hair", "Hair")
    AvatarTextureSlots.LEFTARM_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_left_arm", "Left Arm")
    AvatarTextureSlots.LEFTLEG_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_left_leg", "Left Leg")
    AvatarTextureSlots.AUX1_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_aux1", "Aux 1")
    AvatarTextureSlots.AUX2_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_aux2", "Aux 2")
    AvatarTextureSlots.AUX3_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_aux3", "Aux 3")
    else -> null
}

/**
 * Maps all 11 official Second Life / OpenSim Bakes on Mesh composite channel baked-slot IDs
 * (`AvatarTextureSlots.BOM_CHANNELS`) to localized compact chip `@StringRes` labels.
 */
@StringRes
fun bomChannelShortLabelResOrNull(bakedSlot: Int): Int? = when (bakedSlot) {
    AvatarTextureSlots.HEAD_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_head", "Head")
    AvatarTextureSlots.UPPER_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_upper_body", "Upper")
    AvatarTextureSlots.LOWER_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_lower_body", "Lower")
    AvatarTextureSlots.EYES_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_eyes", "Eyes")
    AvatarTextureSlots.SKIRT_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_skirt", "Skirt")
    AvatarTextureSlots.HAIR_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_hair", "Hair")
    AvatarTextureSlots.LEFTARM_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_left_arm", "L. Arm")
    AvatarTextureSlots.LEFTLEG_BAKED -> ViewerResourceBridge.stringResByName("enum_bom_channel_short_left_leg", "L. Leg")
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
    33 -> ViewerResourceBridge.stringResByName("appearance_param_shape_height", "Height")
    34 -> ViewerResourceBridge.stringResByName("appearance_param_shape_body_thickness", "Body Thickness")
    80 -> ViewerResourceBridge.stringResByName("appearance_param_shape_gender_male", "Gender (Male)")
    637 -> ViewerResourceBridge.stringResByName("appearance_param_shape_body_fat", "Body Fat")
    VisualParams.PARAM_ID_HOVER -> ViewerResourceBridge.stringResByName("appearance_wearable_shape_hover_label", "Wearable Shape Hover")
    36 -> ViewerResourceBridge.stringResByName("appearance_param_shape_shoulders", "Shoulders")
    38 -> ViewerResourceBridge.stringResByName("appearance_param_shape_torso_length", "Torso Length")
    105 -> ViewerResourceBridge.stringResByName("appearance_param_shape_breast_size", "Breast Size")
    157 -> ViewerResourceBridge.stringResByName("appearance_param_shape_belly_size", "Belly Size")
    507 -> ViewerResourceBridge.stringResByName("appearance_param_shape_breast_buoyancy", "Breast Buoyancy")
    649 -> ViewerResourceBridge.stringResByName("appearance_param_shape_torso_muscles_female", "Torso Muscles (Female)")
    675 -> ViewerResourceBridge.stringResByName("appearance_param_shape_hand_size", "Hand Size")
    676 -> ViewerResourceBridge.stringResByName("appearance_param_shape_love_handles", "Love Handles")
    678 -> ViewerResourceBridge.stringResByName("appearance_param_shape_torso_muscles_male", "Torso Muscles (Male)")
    683 -> ViewerResourceBridge.stringResByName("appearance_param_shape_neck_thickness", "Neck Thickness")
    684 -> ViewerResourceBridge.stringResByName("appearance_param_shape_breast_cleavage", "Breast Cleavage")
    685 -> ViewerResourceBridge.stringResByName("appearance_param_shape_pectorals", "Pectorals")
    693 -> ViewerResourceBridge.stringResByName("appearance_param_shape_arm_length", "Arm Length")
    756 -> ViewerResourceBridge.stringResByName("appearance_param_shape_neck_length", "Neck Length")
    37 -> ViewerResourceBridge.stringResByName("appearance_param_shape_hip_width", "Hip Width")
    515 -> ViewerResourceBridge.stringResByName("appearance_param_shape_foot_size", "Foot Size")
    652 -> ViewerResourceBridge.stringResByName("appearance_param_shape_leg_muscles", "Leg Muscles")
    692 -> ViewerResourceBridge.stringResByName("appearance_param_shape_leg_length", "Leg Length")
    753 -> ViewerResourceBridge.stringResByName("appearance_param_shape_saddle_bags", "Saddle Bags")
    795 -> ViewerResourceBridge.stringResByName("appearance_param_shape_butt_size", "Butt Size")
    841 -> ViewerResourceBridge.stringResByName("appearance_param_shape_knee_angle", "Knee Angle")
    842 -> ViewerResourceBridge.stringResByName("appearance_param_shape_hip_length", "Hip Length")
    879 -> ViewerResourceBridge.stringResByName("appearance_param_shape_package", "Package")
    1 -> ViewerResourceBridge.stringResByName("appearance_param_shape_brow_size", "Brow Size")
    10 -> ViewerResourceBridge.stringResByName("appearance_param_shape_lower_cheeks", "Lower Cheeks")
    14 -> ViewerResourceBridge.stringResByName("appearance_param_shape_cheek_bones", "Cheek Bones")
    18 -> ViewerResourceBridge.stringResByName("appearance_param_shape_upper_cheeks", "Upper Cheeks")
    193 -> ViewerResourceBridge.stringResByName("appearance_param_shape_head_shape", "Head Shape")
    629 -> ViewerResourceBridge.stringResByName("appearance_param_shape_forehead_angle", "Forehead Angle")
    646 -> ViewerResourceBridge.stringResByName("appearance_param_shape_egg_head", "Egg Head")
    647 -> ViewerResourceBridge.stringResByName("appearance_param_shape_head_stretch", "Head Stretch")
    662 -> ViewerResourceBridge.stringResByName("appearance_param_shape_face_shear", "Face Shear")
    682 -> ViewerResourceBridge.stringResByName("appearance_param_shape_head_size", "Head Size")
    773 -> ViewerResourceBridge.stringResByName("appearance_param_shape_head_length", "Head Length")
    21 -> ViewerResourceBridge.stringResByName("appearance_param_shape_upper_eyelid_fold", "Upper Eyelid Fold")
    23 -> ViewerResourceBridge.stringResByName("appearance_param_shape_eye_bags", "Eye Bags")
    24 -> ViewerResourceBridge.stringResByName("appearance_param_shape_eye_opening", "Eye Opening")
    196 -> ViewerResourceBridge.stringResByName("appearance_param_shape_eye_spacing", "Eye Spacing")
    518 -> ViewerResourceBridge.stringResByName("appearance_param_shape_eyelash_length", "Eyelash Length")
    650 -> ViewerResourceBridge.stringResByName("appearance_param_shape_outer_eye_corner", "Outer Eye Corner")
    664 -> ViewerResourceBridge.stringResByName("appearance_param_shape_eye_pop", "Eye Pop")
    690 -> ViewerResourceBridge.stringResByName("appearance_param_shape_eye_size", "Eye Size")
    765 -> ViewerResourceBridge.stringResByName("appearance_param_shape_puffy_eyelids", "Puffy Eyelids")
    769 -> ViewerResourceBridge.stringResByName("appearance_param_shape_eye_depth", "Eye Depth")
    880 -> ViewerResourceBridge.stringResByName("appearance_param_shape_inner_eye_corner", "Inner Eye Corner")
    15 -> ViewerResourceBridge.stringResByName("appearance_param_shape_ear_angle", "Ear Angle")
    22 -> ViewerResourceBridge.stringResByName("appearance_param_shape_attached_earlobes", "Attached Earlobes")
    35 -> ViewerResourceBridge.stringResByName("appearance_param_shape_ear_size", "Ear Size")
    796 -> ViewerResourceBridge.stringResByName("appearance_param_shape_ear_tips", "Ear Tips")
    2 -> ViewerResourceBridge.stringResByName("appearance_param_shape_nose_size", "Nose Size")
    4 -> ViewerResourceBridge.stringResByName("appearance_param_shape_nostril_width", "Nostril Width")
    6 -> ViewerResourceBridge.stringResByName("appearance_param_shape_nose_tip_shape", "Nose Tip Shape")
    11 -> ViewerResourceBridge.stringResByName("appearance_param_shape_upper_bridge", "Upper Bridge")
    19 -> ViewerResourceBridge.stringResByName("appearance_param_shape_nose_tip_angle", "Nose Tip Angle")
    20 -> ViewerResourceBridge.stringResByName("appearance_param_shape_nose_thickness", "Nose Thickness")
    27 -> ViewerResourceBridge.stringResByName("appearance_param_shape_bridge_width", "Bridge Width")
    517 -> ViewerResourceBridge.stringResByName("appearance_param_shape_nose_width", "Nose Width")
    656 -> ViewerResourceBridge.stringResByName("appearance_param_shape_crooked_nose", "Crooked Nose")
    758 -> ViewerResourceBridge.stringResByName("appearance_param_shape_lower_bridge", "Lower Bridge")
    759 -> ViewerResourceBridge.stringResByName("appearance_param_shape_nostril_division", "Nostril Division")
    25 -> ViewerResourceBridge.stringResByName("appearance_param_shape_lip_cleft", "Lip Cleft")
    155 -> ViewerResourceBridge.stringResByName("appearance_param_shape_lip_width", "Lip Width")
    505 -> ViewerResourceBridge.stringResByName("appearance_param_shape_lip_thickness", "Lip Thickness")
    506 -> ViewerResourceBridge.stringResByName("appearance_param_shape_mouth_position", "Mouth Position")
    653 -> ViewerResourceBridge.stringResByName("appearance_param_shape_lip_fullness", "Lip Fullness")
    659 -> ViewerResourceBridge.stringResByName("appearance_param_shape_mouth_corner", "Mouth Corner")
    663 -> ViewerResourceBridge.stringResByName("appearance_param_shape_shift_mouth", "Shift Mouth")
    764 -> ViewerResourceBridge.stringResByName("appearance_param_shape_lip_cleft_depth", "Lip Cleft Depth")
    799 -> ViewerResourceBridge.stringResByName("appearance_param_shape_lip_ratio", "Lip Ratio")
    5 -> ViewerResourceBridge.stringResByName("appearance_param_shape_chin_cleft", "Chin Cleft")
    7 -> ViewerResourceBridge.stringResByName("appearance_param_shape_chin_angle", "Chin Angle")
    8 -> ViewerResourceBridge.stringResByName("appearance_param_shape_chin_neck", "Chin-Neck")
    12 -> ViewerResourceBridge.stringResByName("appearance_param_shape_jowls", "Jowls")
    13 -> ViewerResourceBridge.stringResByName("appearance_param_shape_upper_chin_cleft", "Upper Chin Cleft")
    17 -> ViewerResourceBridge.stringResByName("appearance_param_shape_jaw_shape", "Jaw Shape")
    185 -> ViewerResourceBridge.stringResByName("appearance_param_shape_chin_depth", "Chin Depth")
    665 -> ViewerResourceBridge.stringResByName("appearance_param_shape_jaw_jut", "Jaw Jut")
    760 -> ViewerResourceBridge.stringResByName("appearance_param_shape_jaw_angle", "Jaw Angle")
    110 -> ViewerResourceBridge.stringResByName("appearance_param_skin_color", "Skin Color")
    111 -> ViewerResourceBridge.stringResByName("appearance_param_skin_pigment", "Pigment")
    108 -> ViewerResourceBridge.stringResByName("appearance_param_skin_tone_hue", "Skin Tone Hue")
    116 -> ViewerResourceBridge.stringResByName("appearance_param_skin_rosy_complexion", "Rosy Complexion")
    117 -> ViewerResourceBridge.stringResByName("appearance_param_skin_lip_pinkness", "Lip Pinkness")
    165 -> ViewerResourceBridge.stringResByName("appearance_param_skin_freckles", "Freckles")
    775 -> ViewerResourceBridge.stringResByName("appearance_param_skin_body_freckles", "Body Freckles")
    701 -> ViewerResourceBridge.stringResByName("appearance_param_skin_lipstick", "Lipstick")
    702 -> ViewerResourceBridge.stringResByName("appearance_param_skin_lipgloss", "Lipgloss")
    703 -> ViewerResourceBridge.stringResByName("appearance_param_skin_eyeliner", "Eyeliner")
    704 -> ViewerResourceBridge.stringResByName("appearance_param_skin_blush", "Blush")
    113 -> ViewerResourceBridge.stringResByName("appearance_param_hair_red", "Red Hair")
    114 -> ViewerResourceBridge.stringResByName("appearance_param_hair_blonde", "Blonde Hair")
    115 -> ViewerResourceBridge.stringResByName("appearance_param_hair_white", "White Hair")
    763 -> ViewerResourceBridge.stringResByName("appearance_param_hair_volume", "Hair Volume")
    130 -> ViewerResourceBridge.stringResByName("appearance_param_hair_front_fringe", "Front Fringe")
    131 -> ViewerResourceBridge.stringResByName("appearance_param_hair_side_fringe", "Side Fringe")
    132 -> ViewerResourceBridge.stringResByName("appearance_param_hair_back_fringe", "Back Fringe")
    133 -> ViewerResourceBridge.stringResByName("appearance_param_hair_front", "Hair Front")
    134 -> ViewerResourceBridge.stringResByName("appearance_param_hair_sides", "Hair Sides")
    750 -> ViewerResourceBridge.stringResByName("appearance_param_hair_eyebrow_density", "Eyebrow Density")
    98 -> ViewerResourceBridge.stringResByName("appearance_param_eyes_lightness", "Eye Lightness")
    99 -> ViewerResourceBridge.stringResByName("appearance_param_eyes_color", "Eye Color")
    800 -> ViewerResourceBridge.stringResByName("appearance_param_shirt_sleeve_length", "Sleeve Length")
    801 -> ViewerResourceBridge.stringResByName("appearance_param_shirt_bottom_length", "Bottom Length")
    802 -> ViewerResourceBridge.stringResByName("appearance_param_shirt_collar_front", "Collar Front")
    781 -> ViewerResourceBridge.stringResByName("appearance_param_shirt_collar_back", "Collar Back")
    828 -> ViewerResourceBridge.stringResByName("appearance_param_shirt_fit", "Shirt Fit")
    815 -> ViewerResourceBridge.stringResByName("appearance_param_pants_length", "Pants Length")
    814 -> ViewerResourceBridge.stringResByName("appearance_param_pants_waist_height", "Waist Height")
    816 -> ViewerResourceBridge.stringResByName("appearance_param_pants_fit", "Pants Fit")
    654 -> ViewerResourceBridge.stringResByName("appearance_param_shoes_toe_thickness", "Toe Thickness")
    616 -> ViewerResourceBridge.stringResByName("appearance_param_shoes_height", "Shoe Height")
    198 -> ViewerResourceBridge.stringResByName("appearance_param_shoes_heel_height", "Heel Height")
    503 -> ViewerResourceBridge.stringResByName("appearance_param_shoes_platform_height", "Platform Height")
    617 -> ViewerResourceBridge.stringResByName("appearance_param_socks_length", "Socks Length")
    606 -> ViewerResourceBridge.stringResByName("appearance_param_jacket_sleeve_length", "Sleeve Length")
    607 -> ViewerResourceBridge.stringResByName("appearance_param_jacket_collar_front", "Collar Front")
    608 -> ViewerResourceBridge.stringResByName("appearance_param_jacket_length", "Jacket Length")
    609 -> ViewerResourceBridge.stringResByName("appearance_param_jacket_open_front", "Open Front")
    780 -> ViewerResourceBridge.stringResByName("appearance_param_jacket_collar_back", "Collar Back")
    93 -> ViewerResourceBridge.stringResByName("appearance_param_gloves_length", "Glove Length")
    844 -> ViewerResourceBridge.stringResByName("appearance_param_gloves_finger_length", "Finger Length")
    603 -> ViewerResourceBridge.stringResByName("appearance_param_undershirt_sleeve_length", "Sleeve Length")
    604 -> ViewerResourceBridge.stringResByName("appearance_param_undershirt_bottom_length", "Bottom Length")
    605 -> ViewerResourceBridge.stringResByName("appearance_param_undershirt_collar_front", "Collar Front")
    779 -> ViewerResourceBridge.stringResByName("appearance_param_undershirt_collar_back", "Collar Back")
    619 -> ViewerResourceBridge.stringResByName("appearance_param_underpants_length", "Underpants Length")
    624 -> ViewerResourceBridge.stringResByName("appearance_param_underpants_waist_height", "Waist Height")
    858 -> ViewerResourceBridge.stringResByName("appearance_param_skirt_length", "Skirt Length")
    859 -> ViewerResourceBridge.stringResByName("appearance_param_skirt_slit_front", "Slit Front")
    860 -> ViewerResourceBridge.stringResByName("appearance_param_skirt_slit_back", "Slit Back")
    848 -> ViewerResourceBridge.stringResByName("appearance_param_skirt_poofiness", "Poofiness")
    10000 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_mass", "Breast Mass")
    10001 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_gravity", "Breast Gravity")
    10002 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_drag", "Breast Drag")
    10003 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_bounce", "Breast Bounce")
    10004 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_spring", "Breast Spring")
    10005 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_gain", "Breast Gain")
    10006 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_damping", "Breast Damping")
    10007 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_cleavage", "Breast Cleavage")
    10008 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_cleavage_spring", "Breast Cleavage Spring")
    10009 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_cleavage_gain", "Breast Cleavage Gain")
    10010 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_cleavage_damping", "Breast Cleavage Damping")
    10029 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_sway", "Breast Sway")
    10030 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_sway_spring", "Breast Sway Spring")
    10031 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_sway_gain", "Breast Sway Gain")
    10032 -> ViewerResourceBridge.stringResByName("appearance_param_physics_breast_sway_damping", "Breast Sway Damping")
    10011 -> ViewerResourceBridge.stringResByName("appearance_param_physics_belly_mass", "Belly Mass")
    10012 -> ViewerResourceBridge.stringResByName("appearance_param_physics_belly_gravity", "Belly Gravity")
    10013 -> ViewerResourceBridge.stringResByName("appearance_param_physics_belly_drag", "Belly Drag")
    10014 -> ViewerResourceBridge.stringResByName("appearance_param_physics_belly_bounce", "Belly Bounce")
    10015 -> ViewerResourceBridge.stringResByName("appearance_param_physics_belly_spring", "Belly Spring")
    10016 -> ViewerResourceBridge.stringResByName("appearance_param_physics_belly_gain", "Belly Gain")
    10017 -> ViewerResourceBridge.stringResByName("appearance_param_physics_belly_damping", "Belly Damping")
    10018 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_mass", "Butt Mass")
    10019 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_gravity", "Butt Gravity")
    10020 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_drag", "Butt Drag")
    10021 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_bounce", "Butt Bounce")
    10022 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_bounce_spring", "Butt Bounce Spring")
    10023 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_bounce_gain", "Butt Bounce Gain")
    10024 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_bounce_damping", "Butt Bounce Damping")
    10025 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_sway", "Butt Sway")
    10026 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_sway_spring", "Butt Sway Spring")
    10027 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_sway_gain", "Butt Sway Gain")
    10028 -> ViewerResourceBridge.stringResByName("appearance_param_physics_butt_sway_damping", "Butt Sway Damping")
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
    AvatarTextureSlots.HEAD_BODYPAINT -> ViewerResourceBridge.stringResByName("appearance_texture_slot_head_bodypaint", "Head Texture")
    AvatarTextureSlots.UPPER_BODYPAINT -> ViewerResourceBridge.stringResByName("appearance_texture_slot_upper_bodypaint", "Upper Body Texture")
    AvatarTextureSlots.LOWER_BODYPAINT -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_bodypaint", "Lower Body Texture")
    AvatarTextureSlots.HAIR -> ViewerResourceBridge.stringResByName("appearance_texture_slot_hair", "Hair Texture")
    AvatarTextureSlots.EYES_IRIS -> ViewerResourceBridge.stringResByName("appearance_texture_slot_eyes_iris", "Iris Texture")
    AvatarTextureSlots.UPPER_SHIRT -> ViewerResourceBridge.stringResByName("appearance_texture_slot_upper_shirt", "Shirt Fabric")
    AvatarTextureSlots.LOWER_PANTS -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_pants", "Pants Fabric")
    AvatarTextureSlots.LOWER_SHOES -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_shoes", "Shoes Fabric")
    AvatarTextureSlots.LOWER_SOCKS -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_socks", "Socks Fabric")
    AvatarTextureSlots.UPPER_JACKET -> ViewerResourceBridge.stringResByName("appearance_texture_slot_upper_jacket", "Upper Jacket Fabric")
    AvatarTextureSlots.LOWER_JACKET -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_jacket", "Lower Jacket Fabric")
    AvatarTextureSlots.UPPER_GLOVES -> ViewerResourceBridge.stringResByName("appearance_texture_slot_upper_gloves", "Gloves Fabric")
    AvatarTextureSlots.UPPER_UNDERSHIRT -> ViewerResourceBridge.stringResByName("appearance_texture_slot_upper_undershirt", "Undershirt Fabric")
    AvatarTextureSlots.LOWER_UNDERPANTS -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_underpants", "Underpants Fabric")
    AvatarTextureSlots.SKIRT -> ViewerResourceBridge.stringResByName("appearance_texture_slot_skirt", "Skirt Fabric")
    AvatarTextureSlots.HEAD_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_head_tattoo", "Head Tattoo")
    AvatarTextureSlots.UPPER_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_upper_tattoo", "Upper Body Tattoo")
    AvatarTextureSlots.LOWER_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_tattoo", "Lower Body Tattoo")
    AvatarTextureSlots.HEAD_ALPHA -> ViewerResourceBridge.stringResByName("appearance_texture_slot_head_alpha", "Head Alpha")
    AvatarTextureSlots.UPPER_ALPHA -> ViewerResourceBridge.stringResByName("appearance_texture_slot_upper_alpha", "Upper Body Alpha")
    AvatarTextureSlots.LOWER_ALPHA -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_alpha", "Lower Body Alpha")
    AvatarTextureSlots.EYES_ALPHA -> ViewerResourceBridge.stringResByName("appearance_texture_slot_eyes_alpha", "Eye Alpha")
    AvatarTextureSlots.HAIR_ALPHA -> ViewerResourceBridge.stringResByName("appearance_texture_slot_hair_alpha", "Hair Alpha")
    AvatarTextureSlots.HEAD_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_head_universal_tattoo", "Head Universal")
    AvatarTextureSlots.UPPER_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_upper_universal_tattoo", "Upper Body Universal")
    AvatarTextureSlots.LOWER_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_lower_universal_tattoo", "Lower Body Universal")
    AvatarTextureSlots.SKIRT_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_skirt_universal_tattoo", "Skirt Universal")
    AvatarTextureSlots.HAIR_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_hair_universal_tattoo", "Hair Universal")
    AvatarTextureSlots.EYES_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_eyes_universal_tattoo", "Eyes Universal")
    AvatarTextureSlots.LEFT_ARM_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_left_arm_universal_tattoo", "Left Arm Universal")
    AvatarTextureSlots.LEFT_LEG_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_left_leg_universal_tattoo", "Left Leg Universal")
    AvatarTextureSlots.AUX1_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_aux1_universal_tattoo", "Aux 1 Universal")
    AvatarTextureSlots.AUX2_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_aux2_universal_tattoo", "Aux 2 Universal")
    AvatarTextureSlots.AUX3_UNIVERSAL_TATTOO -> ViewerResourceBridge.stringResByName("appearance_texture_slot_aux3_universal_tattoo", "Aux 3 Universal")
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
    VisualParams.PHYSICS_CAT_BREAST_BOUNCE -> ViewerResourceBridge.stringResByName("settings_outfits_appearance_physics_cat_breast_bounce", "Breast Bounce")
    VisualParams.PHYSICS_CAT_BREAST_CLEAVAGE_SWAY -> ViewerResourceBridge.stringResByName("settings_outfits_appearance_physics_cat_breast_cleavage_sway", "Breast Cleavage & Sway")
    VisualParams.PHYSICS_CAT_BELLY_BOUNCE -> ViewerResourceBridge.stringResByName("settings_outfits_appearance_physics_cat_belly_bounce", "Belly Bounce")
    VisualParams.PHYSICS_CAT_BUTT_BOUNCE_SWAY -> ViewerResourceBridge.stringResByName("settings_outfits_appearance_physics_cat_butt_bounce_sway", "Butt Bounce & Sway")
    "Skin Pigment" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_skin_pigment", "Skin Pigment")
    "Facial Detail" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_facial_detail", "Facial Detail")
    "Hair Color" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_hair_color", "Hair Color")
    "Hair Style" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_hair_style", "Hair Style")
    "Eyebrows" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_eyebrows", "Eyebrows")
    "Eye Pigment" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_eye_pigment", "Eye Pigment")
    "Shirt Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_shirt_fit", "Shirt Fit")
    "Pants Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_pants_fit", "Pants Fit")
    "Shoes Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_shoes_fit", "Shoes Fit")
    "Socks Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_socks_fit", "Socks Fit")
    "Jacket Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_jacket_fit", "Jacket Fit")
    "Gloves Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_gloves_fit", "Gloves Fit")
    "Undershirt Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_undershirt_fit", "Undershirt Fit")
    "Underpants Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_underpants_fit", "Underpants Fit")
    "Skirt Fit" -> ViewerResourceBridge.stringResByName("appearance_wearable_category_skirt_fit", "Skirt Fit")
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
