package app.linkpoint.viewer.host

import androidx.annotation.DrawableRes
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.linkpoint.viewer.R
import app.linkpoint.feature.social.R as FeatureSocialR

internal object AppViewerHostResources {
    @StringRes
    fun resolveStringRes(key: ViewerHostStringKey): Int {
        val shellAndNav = resolveShellAndNavStringRes(key)
        if (shellAndNav != 0) return shellAndNav
        val settingsAndEnums = resolveSettingsAndEnumsStringRes(key)
        if (settingsAndEnums != 0) return settingsAndEnums
        val worldAndSocial = resolveWorldAndSocialStringRes(key)
        if (worldAndSocial != 0) return worldAndSocial
        val messagingAndInventory = resolveMessagingAndInventoryStringRes(key)
        if (messagingAndInventory != 0) return messagingAndInventory
        error("Unhandled ViewerHostStringKey: $key")
    }

    @PluralsRes
    fun resolvePluralRes(key: ViewerHostPluralKey): Int = when (key) {
        ViewerHostPluralKey.APP_FUNCTIONS_ERROR_ROUTINE_CANCELLED -> R.plurals.app_functions_error_routine_cancelled
        ViewerHostPluralKey.CHAT_AI_CATCHUP_QUESTIONS -> R.plurals.chat_ai_catchup_questions
        ViewerHostPluralKey.CHAT_AI_CATCHUP_SPEAKERS -> R.plurals.chat_ai_catchup_speakers
        ViewerHostPluralKey.CHAT_AI_CATCHUP_UNREAD -> R.plurals.chat_ai_catchup_unread
        ViewerHostPluralKey.CHAT_AI_DIGEST_MENTIONS_BADGE -> R.plurals.chat_ai_digest_mentions_badge
        ViewerHostPluralKey.CHAT_AI_DIGEST_SLURLS_BADGE -> R.plurals.chat_ai_digest_slurls_badge
        ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_LINK_MANY -> R.plurals.inventory_clipboard_pasted_link_many
        ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_LINK_PARTIAL -> R.plurals.inventory_clipboard_pasted_link_partial
        ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_MANY -> R.plurals.inventory_clipboard_pasted_many
        ViewerHostPluralKey.LOGIN_LOCAL_REGION_START_TIMEOUT -> R.plurals.login_local_region_start_timeout
        ViewerHostPluralKey.MCP_APPROVAL_NOTIF_QUEUED_BADGE -> R.plurals.mcp_approval_notif_queued_badge
        ViewerHostPluralKey.NOTIF_CONVERSATIONS_COUNT -> R.plurals.notif_conversations_count
        ViewerHostPluralKey.NOTIF_PENDING_ALERTS_COUNT -> R.plurals.notif_pending_alerts_count
        ViewerHostPluralKey.NOTIF_PENDING_OFFERS_COUNT -> R.plurals.notif_pending_offers_count
        ViewerHostPluralKey.NOTIF_UNREAD_MESSAGES_COUNT -> FeatureSocialR.plurals.notif_unread_messages_count
        ViewerHostPluralKey.NOTIF_UNREAD_NOTIFICATIONS_COUNT -> R.plurals.notif_unread_notifications_count
        ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_FAILED -> R.plurals.offline_outbox_sync_notice_failed
        ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_PARTIAL_FAILED -> R.plurals.offline_outbox_sync_notice_partial_failed
        ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_PARTIAL_SYNCED -> R.plurals.offline_outbox_sync_notice_partial_synced
        ViewerHostPluralKey.OFFLINE_OUTBOX_SYNC_NOTICE_SUCCEEDED -> R.plurals.offline_outbox_sync_notice_succeeded
        ViewerHostPluralKey.PERFORMANCE_DECK_TIP_COUNT -> R.plurals.performance_deck_tip_count
        ViewerHostPluralKey.QUICK_ROUTINE_STATUS_COMPLETED -> R.plurals.quick_routine_status_completed
        ViewerHostPluralKey.SERVICE_STATUS_COMPANION_ALTS_ONLINE -> R.plurals.service_status_companion_alts_online
        ViewerHostPluralKey.SETTINGS_CACHE_OPERATION_PURGED -> R.plurals.settings_cache_operation_purged
        ViewerHostPluralKey.SHELL_BUG_REPORT_SAVE_RESULT_SAVED_REPORTS -> R.plurals.shell_bug_report_save_result_saved_reports
        ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_FAILED_MANY -> R.plurals.shell_bug_report_upload_failed_many
        ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_SENT_MANY -> R.plurals.shell_bug_report_upload_sent_many
        ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_SENT_SOME_QUEUED -> R.plurals.shell_bug_report_upload_sent_some_queued
        ViewerHostPluralKey.SHELL_UPDATE_DOWNLOAD_DETAIL_EXCEEDED -> R.plurals.shell_update_download_detail_exceeded
        ViewerHostPluralKey.SHELL_UPDATE_DOWNLOAD_DETAIL_EXCEEDS -> R.plurals.shell_update_download_detail_exceeds
        ViewerHostPluralKey.SHELL_UPDATE_DOWNLOAD_DETAIL_INCOMPLETE -> R.plurals.shell_update_download_detail_incomplete
        ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_FAILED -> R.plurals.social_inventory_bulk_failed
        ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_PARTIAL -> R.plurals.social_inventory_bulk_partial
        ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_SUCCEEDED -> R.plurals.social_inventory_bulk_succeeded
        ViewerHostPluralKey.UNPACK_COPIED_AND_RETURNED -> R.plurals.unpack_copied_and_returned
        ViewerHostPluralKey.UNPACK_COPIED_INTO_FOLDER -> R.plurals.unpack_copied_into_folder
        ViewerHostPluralKey.UNPACK_COPYING_TO_INVENTORY -> R.plurals.unpack_copying_to_inventory
        ViewerHostPluralKey.UNPACK_CREATING_FOLDER_AND_COPYING -> R.plurals.unpack_creating_folder_and_copying
        ViewerHostPluralKey.UNPACK_ITEM_COUNT -> R.plurals.unpack_item_count
        ViewerHostPluralKey.UNPACK_MOVED_AND_RETURNED -> R.plurals.unpack_moved_and_returned
        ViewerHostPluralKey.UNPACK_MOVED_INTO_FOLDER -> R.plurals.unpack_moved_into_folder
        ViewerHostPluralKey.UNPACK_NO_ITEMS_ARRIVED -> R.plurals.unpack_no_items_arrived
        ViewerHostPluralKey.UNPACK_PARTIAL_TIMEOUT -> R.plurals.unpack_partial_timeout
        ViewerHostPluralKey.UNPACK_SKIPPED_ITEM_COUNT -> R.plurals.unpack_skipped_item_count
        ViewerHostPluralKey.UNPACK_UNCONFIRMED_TIMEOUT -> R.plurals.unpack_unconfirmed_timeout
        ViewerHostPluralKey.WORLD_BUILD_STUDIO_ALL_FACES_COUNT -> R.plurals.world_build_studio_all_faces_count
        ViewerHostPluralKey.SHELL_DEST_OAR_IMPORTED -> R.plurals.shell_dest_oar_imported
        ViewerHostPluralKey.SHELL_DEST_OAR_IMPORTED_WITH_SKIPPED -> R.plurals.shell_dest_oar_imported_with_skipped
        ViewerHostPluralKey.SOCIAL_ALT_MONITOR_LIMIT_REACHED -> R.plurals.social_alt_monitor_limit_reached
        ViewerHostPluralKey.SOCIAL_RADAR_AVATARS_NEARBY -> R.plurals.social_radar_avatars_nearby
        ViewerHostPluralKey.SOCIAL_RADAR_BLOCKED_COUNT -> R.plurals.social_radar_blocked_count
        ViewerHostPluralKey.SOCIAL_RADAR_FRIENDS_COUNT -> R.plurals.social_radar_friends_count
        ViewerHostPluralKey.SOCIAL_RADAR_METERS -> R.plurals.social_radar_meters
        ViewerHostPluralKey.SOCIAL_RADAR_OBJECTS_NEARBY -> R.plurals.social_radar_objects_nearby
        ViewerHostPluralKey.WORLD_BUILD_ALIGN_ALL_LOCKED -> R.plurals.world_build_align_all_locked
        ViewerHostPluralKey.WORLD_BUILD_ALIGN_ALREADY_ALIGNED_WITH_SKIPPED -> R.plurals.world_build_align_already_aligned_with_skipped
        ViewerHostPluralKey.WORLD_BUILD_ALIGN_REDO_APPLIED -> R.plurals.world_build_align_redo_applied
        ViewerHostPluralKey.WORLD_BUILD_ALIGN_UNDO_APPLIED -> R.plurals.world_build_align_undo_applied
        ViewerHostPluralKey.WORLD_INSPECTOR_STATUS_SCRIPTS_RESET -> R.plurals.world_inspector_status_scripts_reset
    }

    @DrawableRes
    fun resolveDrawableRes(key: ViewerHostDrawableKey): Int = when (key) {
        ViewerHostDrawableKey.IC_QS_POCKET_MODE -> R.drawable.ic_qs_pocket_mode
        ViewerHostDrawableKey.IC_QS_PRESENCE_AWAY -> R.drawable.ic_qs_presence_away
        ViewerHostDrawableKey.IC_QS_PRESENCE_ONLINE -> R.drawable.ic_qs_presence_online
        ViewerHostDrawableKey.IC_QS_PRIVACY_SHIELD -> R.drawable.ic_qs_privacy_shield
        ViewerHostDrawableKey.IC_QS_VOICE_MIC -> R.drawable.ic_qs_voice_mic
        ViewerHostDrawableKey.IC_QS_VOICE_MIC_OFF -> R.drawable.ic_qs_voice_mic_off
        ViewerHostDrawableKey.IC_SHORTCUT_ACCOUNT -> R.drawable.ic_shortcut_account
        ViewerHostDrawableKey.IC_SHORTCUT_FRIENDS -> R.drawable.ic_shortcut_friends
        ViewerHostDrawableKey.IC_SHORTCUT_LANDMARK -> R.drawable.ic_shortcut_landmark
        ViewerHostDrawableKey.IC_SHORTCUT_MIC_OFF -> R.drawable.ic_shortcut_mic_off
        ViewerHostDrawableKey.IC_SHORTCUT_ROUTINE -> R.drawable.ic_shortcut_routine
    }

    @DrawableRes
    fun resolveMipmapRes(key: ViewerHostMipmapKey): Int = when (key) {
        ViewerHostMipmapKey.IC_LAUNCHER -> R.mipmap.ic_launcher
    }
}
