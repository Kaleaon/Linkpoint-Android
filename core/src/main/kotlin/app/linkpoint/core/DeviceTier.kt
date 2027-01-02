package app.linkpoint.core

import app.linkpoint.core.audio.MicPcmCaptureBuffer
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.net.DisplayNameCache
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.GLOW_DEFAULT
import app.linkpoint.core.scene.OxpReadLimits
import app.linkpoint.core.scene.SHADOW_DETAIL_DEFAULT
import app.linkpoint.core.sim.IarReadLimits
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalGridServerConfig
import app.linkpoint.core.sim.OarReadLimits
import app.linkpoint.core.sim.PfsReadLimits
import java.util.Locale

/** Per-tier and Battery-Saver-scaled storage caps for neighboring simulator world payloads. */
data class NeighborStorageBudget(
    val maxActiveNeighborRegions: Int,
    val maxNeighborObjectsPerRegion: Int,
)

/**
 * Coarse hardware capability tier used to select safe first-launch fallback defaults
 * without persisting hardware-specific choices into user preferences.
 */
enum class DeviceTier {
    /** Low-RAM, Android Go, <= 4 GiB RAM, <= 192 MiB memory class, <= 256 MiB heap cap, or weak/legacy GPU devices. */
    CONSTRAINED,

    /** Mid-range Android devices with standard memory, heap, and GPU headroom. */
    STANDARD,

    /** Flagship Android devices with >= 8 GiB RAM or Media Performance Class >= 33. */
    HIGH_END,
}

/**
 * Pure-JVM snapshot of Android memory, performance-class, and GPU/API signals probed once at startup.
 */
data class DeviceHardwareProfile(
    val isLowRamDevice: Boolean = false,
    val totalRamBytes: Long = 0L,
    val memoryClassMb: Int = 0,
    val largeMemoryClassMb: Int = 0,
    val maxHeapBytes: Long = 0L,
    val mediaPerformanceClass: Int = 0,
    val glesMajor: Int = 0,
    val glesMinor: Int = 0,
    val vulkanSupported: Boolean = false,
    val vulkanMajor: Int = 0,
    val vulkanMinor: Int = 0,
    val gpuRenderer: String = "",
)

/**
 * Tier-specific fallback defaults for unset preference keys.
 *
 * These values are consulted only when a key is absent from `SharedPreferences`;
 * they are never written to `SharedPreferences` automatically, preserving clean
 * cross-device settings backup and restore.
 */
data class DeviceTierDefaults(
    val tier: DeviceTier,
    val shadowDetail: Int,
    val ssaoQualityKey: String,
    val glowOn: Boolean,
    val dynamicSkyIbl: Boolean,
    val drawDistanceMeters: Float,
    val maxDrawnObjects: Int,
    val vramBudgetMb: Int,
    val maxTextureDimension: Int = DEFAULT_MAX_TEXTURE_DIMENSION,
    val lodFactor: Float,
    val maxAvatarComplexity: Int,
    val avatarPhysicsDetail: Float = 0.75f,
    val antiAliasingModeKey: String = ANTI_ALIASING_FXAA_KEY,
    val shadowResolutionScale: Float,
    val frameRateCapKey: String,
    val predictiveTexturePreloading: Boolean,
    val keepWorldSceneInBackground: Boolean,
    val auroraGodRaysEnabled: Boolean = true,
    val auroraSkyEnabled: Boolean = true,
    val pbrMaterialsEnabled: Boolean = true,
    val crtEffectsEnabled: Boolean,
    val glassEffectsEnabled: Boolean,
    val cacheTotalLimitMb: Int,
    val recommendedGraphicsPresetKey: String,
    val chatLogMaxBytes: Long = DEFAULT_CHAT_LOG_MAX_BYTES,
    val maxChatEntries: Int = DEFAULT_MAX_CHAT_ENTRIES,
    val maxGroupChatEntriesPerSession: Int = DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
    val maxRetainedGroupChatSessions: Int = DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS,
    val maxRetainedConferenceChatSessions: Int = DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
    val maxTotalGroupAndConferenceChatEntries: Int = DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
    val serverDmInitialPrefetchThreads: Int = STANDARD_SERVER_DM_INITIAL_PREFETCH_THREADS,
    val serverDmPageLimit: Int = STANDARD_SERVER_DM_PAGE_LIMIT,
    val serverDmMaxRetainedPeers: Int = STANDARD_SERVER_DM_MAX_RETAINED_PEERS,
    val serverDmMaxMessagesPerPeer: Int = STANDARD_SERVER_DM_MAX_MESSAGES_PER_PEER,
    val serverDmMaxTotalMessages: Int = STANDARD_SERVER_DM_MAX_TOTAL_MESSAGES,
    val inventoryAutoCrawlAllFolders: Boolean,
    val inventoryMaxLoadedItems: Int,
    val inventoryMaxLoadedFolders: Int,
    val inventoryMaxKnownIds: Int,
    val maxFilamentLocalLights: Int = DEFAULT_STANDARD_FILAMENT_LOCAL_LIGHTS,
    val maxGlesLocalLights: Int = DEFAULT_STANDARD_GLES_LOCAL_LIGHTS,
    val maxParticles: Int = DEFAULT_STANDARD_MAX_PARTICLES,
    val maxWeatherDrops: Int = DEFAULT_STANDARD_MAX_WEATHER_DROPS,
    val mapBlocksCacheCap: Int = DEFAULT_MAP_BLOCKS_CACHE_CAP,
    val mapItemsCacheCap: Int = DEFAULT_MAP_ITEMS_CACHE_CAP,
    val taskInventoryCacheCap: Int = DEFAULT_TASK_INVENTORY_CACHE_CAP,
    val groupRosterCacheGroupsCap: Int = DEFAULT_GROUP_ROSTER_CACHE_GROUPS_CAP,
    val groupRosterMaxMembersPerGroup: Int = DEFAULT_GROUP_ROSTER_MAX_MEMBERS_PER_GROUP,
    val groupRosterInitialNameLookupCap: Int = DEFAULT_GROUP_ROSTER_INITIAL_NAME_LOOKUP_CAP,
    val groupSessionRosterGroupsCap: Int = DEFAULT_GROUP_SESSION_ROSTER_GROUPS_CAP,
    val groupSessionRosterMaxParticipantsPerGroup: Int = DEFAULT_GROUP_SESSION_ROSTER_MAX_PARTICIPANTS_PER_GROUP,
    val groupLandAccountingCacheGroupsCap: Int = DEFAULT_GROUP_LAND_ACCOUNTING_CACHE_GROUPS_CAP,
    val avatarGroupsCacheCap: Int = DEFAULT_AVATAR_GROUPS_CACHE_CAP,
    val experienceSummaryCacheCap: Int = DEFAULT_EXPERIENCE_SUMMARY_CACHE_CAP,
    val groupProfilesCacheCap: Int = DEFAULT_GROUP_PROFILES_CACHE_CAP,
    val groupTitlesCacheCap: Int = DEFAULT_GROUP_TITLES_CACHE_CAP,
    val groupNoticeSummariesCacheCap: Int = DEFAULT_GROUP_NOTICE_SUMMARIES_CACHE_CAP,
    val scriptRunningStatesCacheCap: Int = DEFAULT_SCRIPT_RUNNING_STATES_CACHE_CAP,
    val objectPropertiesCacheCap: Int = DEFAULT_OBJECT_PROPERTIES_CACHE_CAP,
    val objectOwnersCacheCap: Int = DEFAULT_OBJECT_OWNERS_CACHE_CAP,
    val groupOwnedObjectsCacheCap: Int = DEFAULT_GROUP_OWNED_OBJECTS_CACHE_CAP,
    val requestedObjectPropsCacheCap: Int = DEFAULT_REQUESTED_OBJECT_PROPS_CACHE_CAP,
    val landmarkAssetCacheCap: Int = DEFAULT_LANDMARK_ASSET_CACHE_CAP,
    val resolvedLandmarksCacheCap: Int = DEFAULT_RESOLVED_LANDMARKS_CACHE_CAP,
    val knownNamesCacheCap: Int = DEFAULT_KNOWN_NAMES_CACHE_CAP,
    val requestedNamesCacheCap: Int = DEFAULT_REQUESTED_NAMES_CACHE_CAP,
    val groupNamesCacheCap: Int = DEFAULT_GROUP_NAMES_CACHE_CAP,
    val requestedGroupNamesCacheCap: Int = DEFAULT_REQUESTED_GROUP_NAMES_CACHE_CAP,
    val displayNameCacheCap: Int = DEFAULT_DISPLAY_NAME_CACHE_CAP,
    val payPricesCacheCap: Int = DEFAULT_PAY_PRICES_CACHE_CAP,
    val seenOfflineImKeysCap: Int = DEFAULT_SEEN_OFFLINE_IM_KEYS_CAP,
    val confirmedMissingInventoryItemIdsCap: Int = DEFAULT_CONFIRMED_MISSING_INVENTORY_ITEM_IDS_CAP,
    val avatarAgeDaysCacheCap: Int = DEFAULT_AVATAR_AGE_DAYS_CACHE_CAP,
    val avatarAgeRequestedIdsCap: Int = DEFAULT_AVATAR_AGE_REQUESTED_IDS_CAP,
    val meanCollisionCooldownsCap: Int = DEFAULT_MEAN_COLLISION_COOLDOWNS_CAP,
    val lastFetchedMediaVersionCap: Int = DEFAULT_LAST_FETCHED_MEDIA_VERSION_CAP,
    val mediaFetchCooldownUntilCap: Int = DEFAULT_MEDIA_FETCH_COOLDOWN_UNTIL_CAP,
    val areaSearchPrefetchMaxRequests: Int = DEFAULT_AREA_SEARCH_PREFETCH_MAX_REQUESTS,
    val worldMapTileBitmapCacheEntries: Int = DEFAULT_WORLD_MAP_TILE_BITMAP_CACHE_ENTRIES,
    val worldMapRenderHalfSpan: Int = DEFAULT_WORLD_MAP_RENDER_HALF_SPAN,
    val maxWebViewProfiles: Int = STANDARD_MAX_WEBVIEW_PROFILES,
    val maxTranslationModels: Int = STANDARD_MAX_TRANSLATION_MODELS,
    val minFreeDiskForModelDownloadMb: Int = STANDARD_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB,
    val maxLiveTranslators: Int = STANDARD_MAX_LIVE_TRANSLATORS,
    val translationCacheMaxEntries: Int = STANDARD_TRANSLATION_CACHE_MAX_ENTRIES,
    val maxTranslationMessageStates: Int = DEFAULT_MAX_TRANSLATION_MESSAGE_STATES,
    val allowHiRes2kSnapshot: Boolean = true,
    val panoramaFaceSizePx: Int = DEFAULT_PANORAMA_FACE_SIZE_PX,
    val panoramaOutputWidth: Int = DEFAULT_PANORAMA_OUTPUT_WIDTH,
    val panoramaOutputHeight: Int = DEFAULT_PANORAMA_OUTPUT_HEIGHT,
    val maxVideoPresetKey: String = DEFAULT_MAX_VIDEO_PRESET_KEY,
    val videoMaxFps: Int = DEFAULT_VIDEO_MAX_FPS,
    val videoMaxDurationMs: Long = STANDARD_VIDEO_MAX_DURATION_MS,
    val videoMaxTempFileBytes: Long = STANDARD_VIDEO_MAX_TEMP_FILE_BYTES,
    val videoMinFreeDiskMb: Int = DEFAULT_VIDEO_MIN_FREE_DISK_MB,
    val maxMediaTextureDimension: Int = STANDARD_MAX_MEDIA_TEXTURE_DIMENSION,
    val mediaFrameQueueMaxBytes: Long = STANDARD_MEDIA_FRAME_QUEUE_MAX_BYTES,
    val mediaAutoPlayEnable: Boolean = true,
    val bugReportsMaxBytes: Long = DEFAULT_BUG_REPORTS_MAX_BYTES,
    val inboundShareBatchMaxBytes: Long = DEFAULT_INBOUND_SHARE_BATCH_MAX_BYTES,
    val bulkUploadMaxSpoolBytes: Long = DEFAULT_BULK_UPLOAD_MAX_SPOOL_BYTES,
    val bulkUploadMaxQueueItems: Int = DEFAULT_BULK_UPLOAD_MAX_QUEUE_ITEMS,
    val uploadMaxMeshBytes: Long = DEFAULT_UPLOAD_MAX_MESH_BYTES,
    val uploadMaxImageBytes: Long = DEFAULT_UPLOAD_MAX_IMAGE_BYTES,
    val uploadMaxAnimationBytes: Long = DEFAULT_UPLOAD_MAX_ANIMATION_BYTES,
    val uploadMaxSoundBytes: Long = DEFAULT_UPLOAD_MAX_SOUND_BYTES,
    val uploadMaxMaterialBytes: Long = DEFAULT_UPLOAD_MAX_MATERIAL_BYTES,
    val uploadMaxTextBytes: Long = DEFAULT_UPLOAD_MAX_TEXT_BYTES,
    val filamatCacheMaxBytes: Long = DEFAULT_FILAMAT_CACHE_MAX_BYTES,
    val outfitLookbookMaxBytes: Long = DEFAULT_OUTFIT_LOOKBOOK_MAX_BYTES,
    val outfitLookbookMaxFilesPerAccount: Int = DEFAULT_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
    val snapshotJournalMaxBytes: Long = DEFAULT_SNAPSHOT_JOURNAL_MAX_BYTES,
    val snapshotJournalMaxEntriesPerAccount: Int = DEFAULT_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
    val lindenLedgerMaxRecordsPerAccount: Int = DEFAULT_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT,
    val lindenLedgerMaxBytes: Long = DEFAULT_LINDEN_LEDGER_MAX_BYTES,
    val notecardDraftMaxDraftsPerAccount: Int = DEFAULT_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
    val notecardDraftMaxBytes: Long = DEFAULT_NOTECARD_DRAFT_MAX_BYTES,
    val scriptRevisionMaxRevisionsPerScript: Int = DEFAULT_SCRIPT_REVISION_MAX_REVISIONS_PER_SCRIPT,
    val scriptRevisionMaxBytes: Long = DEFAULT_SCRIPT_REVISION_MAX_BYTES,
    val merchantReplyTemplateMaxBytes: Long = DEFAULT_MERCHANT_REPLY_TEMPLATE_MAX_BYTES,
    val incidentEvidenceLockerMaxDossiersPerAccount: Int = DEFAULT_INCIDENT_EVIDENCE_LOCKER_MAX_DOSSIERS_PER_ACCOUNT,
    val incidentEvidenceLockerMaxBytes: Long = DEFAULT_INCIDENT_EVIDENCE_LOCKER_MAX_BYTES,
    val explorationPassportMaxEntriesPerAccount: Int = DEFAULT_EXPLORATION_PASSPORT_MAX_ENTRIES_PER_ACCOUNT,
    val explorationPassportMaxBytes: Long = DEFAULT_EXPLORATION_PASSPORT_MAX_BYTES,
    val groupTitleRegionRulesMaxBytes: Long = DEFAULT_GROUP_TITLE_REGION_RULES_MAX_BYTES,
    val imInboxTriageMaxBookmarksPerAccount: Int = DEFAULT_IM_INBOX_TRIAGE_MAX_BOOKMARKS_PER_ACCOUNT,
    val imInboxTriageMaxBytes: Long = DEFAULT_IM_INBOX_TRIAGE_MAX_BYTES,
    val safPendingActionMaxBytes: Long = DEFAULT_SAF_PENDING_ACTION_MAX_BYTES,
    val offlineOutboxMaxCachedPeersPerAccount: Int = DEFAULT_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
    val offlineOutboxMaxBytes: Long = DEFAULT_OFFLINE_OUTBOX_MAX_BYTES,
    val offlineOutboxStagedBuildsMaxBytes: Long = DEFAULT_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES,
    val offlineOutboxBuildsMaxBytes: Long = STANDARD_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
    val offlineOutboxBuildsMinFreeDiskBytes: Long = DEFAULT_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
    val studioBuildSyncManifestMaxBytes: Long = STANDARD_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES,
    val inventorySnapshotMaxBytesPerAccount: Long = DEFAULT_INVENTORY_SNAPSHOT_MAX_BYTES_PER_ACCOUNT,
    val inventorySnapshotMaxTotalBytes: Long = DEFAULT_INVENTORY_SNAPSHOT_MAX_TOTAL_BYTES,
    val inventorySnapshotMaxItemsPerAccount: Int = DEFAULT_INVENTORY_SNAPSHOT_MAX_ITEMS_PER_ACCOUNT,
    val chatLogGlobalMaxBytes: Long = DEFAULT_CHAT_LOG_GLOBAL_MAX_BYTES,
    val systemSearchIndexingEnabled: Boolean = true,
    val appSearchMaxLandmarks: Int = STANDARD_APPSEARCH_MAX_LANDMARKS,
    val appSearchMaxFriends: Int = STANDARD_APPSEARCH_MAX_FRIENDS,
    val chatAiNativeMlKitEnabled: Boolean = true,
    val chatAiMaxTrackedThreads: Int = STANDARD_CHAT_AI_MAX_TRACKED_THREADS,
    val buildStudioMaxBackups: Int = STANDARD_BUILD_STUDIO_MAX_BACKUPS,
    val buildStudioJournalMaxBytes: Long = STANDARD_BUILD_STUDIO_JOURNAL_MAX_BYTES,
    val buildStudioJournalMaxEntries: Int = STANDARD_BUILD_STUDIO_JOURNAL_MAX_ENTRIES,
    val buildStudioMaxTrackedUndoObjects: Int = STANDARD_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS,
    val pfsReadLimits: PfsReadLimits = STANDARD_PFS_READ_LIMITS,
    val oxpReadLimits: OxpReadLimits = STANDARD_OXP_READ_LIMITS,
    val oxpExportMaxBytes: Long = STANDARD_OXP_EXPORT_MAX_BYTES,
    val assetBatchConcurrency: Int = STANDARD_ASSET_BATCH_CONCURRENCY,
    val metadataBatchConcurrency: Int = STANDARD_METADATA_BATCH_CONCURRENCY,
    val oarReadLimits: OarReadLimits = STANDARD_OAR_READ_LIMITS,
    val iarReadLimits: IarReadLimits = STANDARD_IAR_READ_LIMITS,
    val localGridServerConfig: LocalGridServerConfig = STANDARD_LOCAL_GRID_SERVER_CONFIG,
    val environmentAcousticsEnabled: Boolean = true,
    val maxBinauralAudioSources: Int = STANDARD_MAX_BINAURAL_AUDIO_SOURCES,
    val voiceCaptionMaxStoredSegments: Int = STANDARD_VOICE_CAPTION_MAX_STORED_SEGMENTS,
    val voiceCaptionRingBufferBytes: Int = STANDARD_VOICE_CAPTION_RING_BUFFER_BYTES,
    val legacyBakeFetchConcurrency: Int = STANDARD_LEGACY_BAKE_FETCH_CONCURRENCY,
    val legacyBakeCompositeConcurrency: Int = STANDARD_LEGACY_BAKE_COMPOSITE_CONCURRENCY,
    val legacyBakeUploadConcurrency: Int = STANDARD_LEGACY_BAKE_UPLOAD_CONCURRENCY,
    val legacyBakeDecodeTargetPx: Int = DEFAULT_LEGACY_BAKE_DECODE_TARGET_PX,
    val legacyBakeStrictDecodeBound: Boolean = false,
    val maxCompanionSessions: Int = STANDARD_MAX_COMPANION_SESSIONS,
    val maxActiveNeighborRegions: Int = STANDARD_MAX_ACTIVE_NEIGHBOR_REGIONS,
    val maxNeighborObjectsPerRegion: Int = STANDARD_MAX_NEIGHBOR_OBJECTS_PER_REGION,
    val soundStudioMaxDurationSec: Float = DEFAULT_SOUND_STUDIO_MAX_DURATION_SEC,
) {
    /**
     * Resolve effective neighbor world storage limits for this device tier, applying Battery Saver
     * scaling aligned with `MultiRegionRenderPolicy.resolveCaps`.
     */
    fun resolveNeighborStorageBudget(batterySaverEnabled: Boolean = false): NeighborStorageBudget {
        if (!batterySaverEnabled) {
            return NeighborStorageBudget(
                maxActiveNeighborRegions = maxActiveNeighborRegions,
                maxNeighborObjectsPerRegion = maxNeighborObjectsPerRegion,
            )
        }
        val scaledRegions = if (tier == DeviceTier.CONSTRAINED) {
            minOf(maxActiveNeighborRegions, CONSTRAINED_BATTERY_SAVER_MAX_ACTIVE_NEIGHBOR_REGIONS)
        } else {
            minOf(maxActiveNeighborRegions, BATTERY_SAVER_MAX_ACTIVE_NEIGHBOR_REGIONS)
        }
        val scaledObjects = maxOf(
            MIN_NEIGHBOR_OBJECTS_PER_REGION,
            (maxNeighborObjectsPerRegion * BATTERY_SAVER_NEIGHBOR_OBJECT_SCALE).toInt(),
        )
        return NeighborStorageBudget(
            maxActiveNeighborRegions = scaledRegions,
            maxNeighborObjectsPerRegion = scaledObjects,
        )
    }

    companion object {
        private const val SSAO_OFF_KEY = "off"
        private const val SSAO_MEDIUM_KEY = "medium"
        private const val ANTI_ALIASING_NONE_KEY = "none"
        private const val ANTI_ALIASING_FXAA_KEY = "fxaa"
        private const val DEFAULT_DRAW_DISTANCE_METERS = 128f
        private const val DEFAULT_DRAWN_OBJECTS = 1000
        private const val DEFAULT_VRAM_BUDGET_MB = 256
        private const val DEFAULT_MAX_TEXTURE_DIMENSION = 512
        private const val CONSTRAINED_MAX_TEXTURE_DIMENSION = 256
        private const val DEFAULT_LOD_FACTOR = 1.25f
        private const val DEFAULT_SHADOW_RESOLUTION_SCALE = 1.0f
        private const val FRAME_RATE_CAP_30_KEY = "30"
        private const val FRAME_RATE_CAP_AUTO_KEY = "auto"
        private const val DEFAULT_CONSTRAINED_FILAMENT_LOCAL_LIGHTS = 6
        private const val DEFAULT_CONSTRAINED_GLES_LOCAL_LIGHTS = 4
        private const val DEFAULT_CONSTRAINED_MAX_PARTICLES = 256
        private const val DEFAULT_CONSTRAINED_MAX_WEATHER_DROPS = 256
        private const val DEFAULT_STANDARD_FILAMENT_LOCAL_LIGHTS = 16
        private const val DEFAULT_STANDARD_GLES_LOCAL_LIGHTS = 12
        private const val DEFAULT_STANDARD_MAX_PARTICLES = 1024
        private const val DEFAULT_STANDARD_MAX_WEATHER_DROPS = 640
        private const val DEFAULT_HIGH_END_FILAMENT_LOCAL_LIGHTS = 24
        private const val DEFAULT_HIGH_END_GLES_LOCAL_LIGHTS = 24
        private const val DEFAULT_HIGH_END_MAX_PARTICLES = 1536
        private const val DEFAULT_HIGH_END_MAX_WEATHER_DROPS = 1024
        const val DEFAULT_MAP_BLOCKS_CACHE_CAP = 512
        const val DEFAULT_MAP_ITEMS_CACHE_CAP = 128
        const val DEFAULT_TASK_INVENTORY_CACHE_CAP = 64
        const val CONSTRAINED_GROUP_ROSTER_CACHE_GROUPS_CAP = 2
        const val DEFAULT_GROUP_ROSTER_CACHE_GROUPS_CAP = 4
        const val HIGH_END_GROUP_ROSTER_CACHE_GROUPS_CAP = 8
        const val CONSTRAINED_GROUP_ROSTER_MAX_MEMBERS_PER_GROUP = 1_000
        const val DEFAULT_GROUP_ROSTER_MAX_MEMBERS_PER_GROUP = 2_500
        const val HIGH_END_GROUP_ROSTER_MAX_MEMBERS_PER_GROUP = 5_000
        const val DEFAULT_GROUP_ROSTER_INITIAL_NAME_LOOKUP_CAP = 50
        const val CONSTRAINED_GROUP_SESSION_ROSTER_GROUPS_CAP = 4
        const val DEFAULT_GROUP_SESSION_ROSTER_GROUPS_CAP = 8
        const val HIGH_END_GROUP_SESSION_ROSTER_GROUPS_CAP = 16
        const val CONSTRAINED_GROUP_SESSION_ROSTER_MAX_PARTICIPANTS_PER_GROUP = 250
        const val DEFAULT_GROUP_SESSION_ROSTER_MAX_PARTICIPANTS_PER_GROUP = 500
        const val HIGH_END_GROUP_SESSION_ROSTER_MAX_PARTICIPANTS_PER_GROUP = 1_000
        const val CONSTRAINED_GROUP_LAND_ACCOUNTING_CACHE_GROUPS_CAP = 2
        const val DEFAULT_GROUP_LAND_ACCOUNTING_CACHE_GROUPS_CAP = 4
        const val HIGH_END_GROUP_LAND_ACCOUNTING_CACHE_GROUPS_CAP = 8
        const val CONSTRAINED_AVATAR_GROUPS_CACHE_CAP = 32
        const val DEFAULT_AVATAR_GROUPS_CACHE_CAP = 64
        const val HIGH_END_AVATAR_GROUPS_CACHE_CAP = 128
        const val CONSTRAINED_EXPERIENCE_SUMMARY_CACHE_CAP = 32
        const val DEFAULT_EXPERIENCE_SUMMARY_CACHE_CAP = 64
        const val HIGH_END_EXPERIENCE_SUMMARY_CACHE_CAP = 128
        const val CONSTRAINED_GROUP_PROFILES_CACHE_CAP = 16
        const val DEFAULT_GROUP_PROFILES_CACHE_CAP = 32
        const val HIGH_END_GROUP_PROFILES_CACHE_CAP = 64
        const val CONSTRAINED_GROUP_TITLES_CACHE_CAP = 16
        const val DEFAULT_GROUP_TITLES_CACHE_CAP = 32
        const val HIGH_END_GROUP_TITLES_CACHE_CAP = 64
        const val CONSTRAINED_GROUP_NOTICE_SUMMARIES_CACHE_CAP = 8
        const val DEFAULT_GROUP_NOTICE_SUMMARIES_CACHE_CAP = 16
        const val HIGH_END_GROUP_NOTICE_SUMMARIES_CACHE_CAP = 32
        const val CONSTRAINED_SCRIPT_RUNNING_STATES_CACHE_CAP = 64
        const val DEFAULT_SCRIPT_RUNNING_STATES_CACHE_CAP = 128
        const val HIGH_END_SCRIPT_RUNNING_STATES_CACHE_CAP = 256
        const val CONSTRAINED_OBJECT_PROPERTIES_CACHE_CAP = 1_024
        const val DEFAULT_OBJECT_PROPERTIES_CACHE_CAP = 4_096
        const val CONSTRAINED_OBJECT_OWNERS_CACHE_CAP = 1_024
        const val DEFAULT_OBJECT_OWNERS_CACHE_CAP = 4_096
        const val CONSTRAINED_GROUP_OWNED_OBJECTS_CACHE_CAP = 1_024
        const val DEFAULT_GROUP_OWNED_OBJECTS_CACHE_CAP = 4_096
        const val CONSTRAINED_REQUESTED_OBJECT_PROPS_CACHE_CAP = 2_048
        const val DEFAULT_REQUESTED_OBJECT_PROPS_CACHE_CAP = 8_192
        const val CONSTRAINED_LANDMARK_ASSET_CACHE_CAP = 128
        const val DEFAULT_LANDMARK_ASSET_CACHE_CAP = 512
        const val CONSTRAINED_RESOLVED_LANDMARKS_CACHE_CAP = 256
        const val DEFAULT_RESOLVED_LANDMARKS_CACHE_CAP = 1_024
        const val CONSTRAINED_KNOWN_NAMES_CACHE_CAP = 2_048
        const val DEFAULT_KNOWN_NAMES_CACHE_CAP = 8_192
        const val CONSTRAINED_REQUESTED_NAMES_CACHE_CAP = 2_048
        const val DEFAULT_REQUESTED_NAMES_CACHE_CAP = 8_192
        const val CONSTRAINED_GROUP_NAMES_CACHE_CAP = 512
        const val DEFAULT_GROUP_NAMES_CACHE_CAP = 2_048
        const val CONSTRAINED_REQUESTED_GROUP_NAMES_CACHE_CAP = 512
        const val DEFAULT_REQUESTED_GROUP_NAMES_CACHE_CAP = 2_048
        const val CONSTRAINED_DISPLAY_NAME_CACHE_CAP = 1_024
        const val DEFAULT_DISPLAY_NAME_CACHE_CAP = DisplayNameCache.DEFAULT_MAX_ENTRIES
        const val CONSTRAINED_PAY_PRICES_CACHE_CAP = 128
        const val DEFAULT_PAY_PRICES_CACHE_CAP = 512
        const val CONSTRAINED_SEEN_OFFLINE_IM_KEYS_CAP = 512
        const val DEFAULT_SEEN_OFFLINE_IM_KEYS_CAP = 2_048
        const val CONSTRAINED_CONFIRMED_MISSING_INVENTORY_ITEM_IDS_CAP = 512
        const val DEFAULT_CONFIRMED_MISSING_INVENTORY_ITEM_IDS_CAP = 2_048
        const val CONSTRAINED_AVATAR_AGE_DAYS_CACHE_CAP = 512
        const val DEFAULT_AVATAR_AGE_DAYS_CACHE_CAP = 2_048
        const val CONSTRAINED_AVATAR_AGE_REQUESTED_IDS_CAP = 512
        const val DEFAULT_AVATAR_AGE_REQUESTED_IDS_CAP = 2_048
        const val CONSTRAINED_MEAN_COLLISION_COOLDOWNS_CAP = 128
        const val DEFAULT_MEAN_COLLISION_COOLDOWNS_CAP = 512
        const val CONSTRAINED_LAST_FETCHED_MEDIA_VERSION_CAP = 256
        const val DEFAULT_LAST_FETCHED_MEDIA_VERSION_CAP = 1_024
        const val CONSTRAINED_MEDIA_FETCH_COOLDOWN_UNTIL_CAP = 256
        const val DEFAULT_MEDIA_FETCH_COOLDOWN_UNTIL_CAP = 1_024
        const val DEFAULT_AREA_SEARCH_PREFETCH_MAX_REQUESTS = 160
        const val DEFAULT_WORLD_MAP_TILE_BITMAP_CACHE_ENTRIES = 64
        const val DEFAULT_WORLD_MAP_RENDER_HALF_SPAN = 12
        const val CONSTRAINED_CHAT_LOG_MAX_BYTES: Long = 1L * 1024L * 1024L
        const val DEFAULT_CHAT_LOG_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val CONSTRAINED_CHAT_LOG_GLOBAL_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val DEFAULT_CHAT_LOG_GLOBAL_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_BUG_REPORTS_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val DEFAULT_BUG_REPORTS_MAX_BYTES: Long = 20L * 1024L * 1024L
        const val CONSTRAINED_INBOUND_SHARE_BATCH_MAX_BYTES: Long = 40L * 1024L * 1024L
        const val DEFAULT_INBOUND_SHARE_BATCH_MAX_BYTES: Long = 100L * 1024L * 1024L
        const val CONSTRAINED_BULK_UPLOAD_MAX_SPOOL_BYTES: Long = CONSTRAINED_INBOUND_SHARE_BATCH_MAX_BYTES
        const val DEFAULT_BULK_UPLOAD_MAX_SPOOL_BYTES: Long = DEFAULT_INBOUND_SHARE_BATCH_MAX_BYTES
        const val CONSTRAINED_BULK_UPLOAD_MAX_QUEUE_ITEMS: Int = 25
        const val DEFAULT_BULK_UPLOAD_MAX_QUEUE_ITEMS: Int = 50
        const val CONSTRAINED_UPLOAD_MAX_MESH_BYTES: Long = 16L * 1024L * 1024L
        const val DEFAULT_UPLOAD_MAX_MESH_BYTES: Long = 50L * 1024L * 1024L
        const val CONSTRAINED_UPLOAD_MAX_IMAGE_BYTES: Long = 8L * 1024L * 1024L
        const val DEFAULT_UPLOAD_MAX_IMAGE_BYTES: Long = 20L * 1024L * 1024L
        const val CONSTRAINED_UPLOAD_MAX_ANIMATION_BYTES: Long = 4L * 1024L * 1024L
        const val DEFAULT_UPLOAD_MAX_ANIMATION_BYTES: Long = 10L * 1024L * 1024L
        const val CONSTRAINED_UPLOAD_MAX_SOUND_BYTES: Long = 8L * 1024L * 1024L
        const val DEFAULT_UPLOAD_MAX_SOUND_BYTES: Long = 20L * 1024L * 1024L
        const val CONSTRAINED_UPLOAD_MAX_MATERIAL_BYTES: Long = 1L * 1024L * 1024L
        const val DEFAULT_UPLOAD_MAX_MATERIAL_BYTES: Long = 2L * 1024L * 1024L
        const val CONSTRAINED_UPLOAD_MAX_TEXT_BYTES: Long = 1L * 1024L * 1024L
        const val DEFAULT_UPLOAD_MAX_TEXT_BYTES: Long = 2L * 1024L * 1024L
        const val CONSTRAINED_FILAMAT_CACHE_MAX_BYTES: Long = 6L * 1024L * 1024L
        const val DEFAULT_FILAMAT_CACHE_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_OUTFIT_LOOKBOOK_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val DEFAULT_OUTFIT_LOOKBOOK_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT: Int = 64
        const val DEFAULT_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT: Int = 128
        const val CONSTRAINED_SNAPSHOT_JOURNAL_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val DEFAULT_SNAPSHOT_JOURNAL_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT: Int = 50
        const val DEFAULT_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT: Int = 200
        const val CONSTRAINED_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT: Int = 1_000
        const val DEFAULT_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT: Int = 5_000
        const val CONSTRAINED_LINDEN_LEDGER_MAX_BYTES: Long = 1L * 1024L * 1024L
        const val DEFAULT_LINDEN_LEDGER_MAX_BYTES: Long = 8L * 1024L * 1024L
        const val CONSTRAINED_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT: Int = 16
        const val DEFAULT_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT: Int = 64
        const val CONSTRAINED_NOTECARD_DRAFT_MAX_BYTES: Long = 2L * 1024L * 1024L
        const val DEFAULT_NOTECARD_DRAFT_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_SCRIPT_REVISION_MAX_REVISIONS_PER_SCRIPT: Int = 8
        const val DEFAULT_SCRIPT_REVISION_MAX_REVISIONS_PER_SCRIPT: Int = 20
        const val CONSTRAINED_SCRIPT_REVISION_MAX_BYTES: Long = 2L * 1024L * 1024L
        const val DEFAULT_SCRIPT_REVISION_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_MERCHANT_REPLY_TEMPLATE_MAX_BYTES: Long = 256L * 1024L
        const val DEFAULT_MERCHANT_REPLY_TEMPLATE_MAX_BYTES: Long = 1L * 1024L * 1024L
        const val CONSTRAINED_INCIDENT_EVIDENCE_LOCKER_MAX_DOSSIERS_PER_ACCOUNT: Int = 8
        const val DEFAULT_INCIDENT_EVIDENCE_LOCKER_MAX_DOSSIERS_PER_ACCOUNT: Int = 20
        const val CONSTRAINED_INCIDENT_EVIDENCE_LOCKER_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val DEFAULT_INCIDENT_EVIDENCE_LOCKER_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_EXPLORATION_PASSPORT_MAX_ENTRIES_PER_ACCOUNT: Int = 500
        const val DEFAULT_EXPLORATION_PASSPORT_MAX_ENTRIES_PER_ACCOUNT: Int = 2_000
        const val CONSTRAINED_EXPLORATION_PASSPORT_MAX_BYTES: Long = 512L * 1024L
        const val DEFAULT_EXPLORATION_PASSPORT_MAX_BYTES: Long = 2L * 1024L * 1024L
        const val CONSTRAINED_GROUP_TITLE_REGION_RULES_MAX_BYTES: Long = 512L * 1024L
        const val DEFAULT_GROUP_TITLE_REGION_RULES_MAX_BYTES: Long = 2L * 1024L * 1024L
        const val CONSTRAINED_IM_INBOX_TRIAGE_MAX_BOOKMARKS_PER_ACCOUNT: Int = 150
        const val DEFAULT_IM_INBOX_TRIAGE_MAX_BOOKMARKS_PER_ACCOUNT: Int = 500
        const val CONSTRAINED_IM_INBOX_TRIAGE_MAX_BYTES: Long = 512L * 1024L
        const val DEFAULT_IM_INBOX_TRIAGE_MAX_BYTES: Long = 2L * 1024L * 1024L
        const val CONSTRAINED_SAF_PENDING_ACTION_MAX_BYTES: Long = 8L * 1024L * 1024L
        const val DEFAULT_SAF_PENDING_ACTION_MAX_BYTES: Long = 32L * 1024L * 1024L
        const val CONSTRAINED_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT: Int = 64
        const val DEFAULT_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT: Int = 200
        const val CONSTRAINED_OFFLINE_OUTBOX_MAX_BYTES: Long = 2L * 1024L * 1024L
        const val DEFAULT_OFFLINE_OUTBOX_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES: Long = 32L * 1024L * 1024L
        const val DEFAULT_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES: Long = 128L * 1024L * 1024L
        const val CONSTRAINED_OFFLINE_OUTBOX_BUILDS_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val STANDARD_OFFLINE_OUTBOX_BUILDS_MAX_BYTES: Long = 64L * 1024L * 1024L
        const val HIGH_END_OFFLINE_OUTBOX_BUILDS_MAX_BYTES: Long = 128L * 1024L * 1024L
        const val CONSTRAINED_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES: Long = 32L * 1024L * 1024L
        const val DEFAULT_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES: Long = 16L * 1024L * 1024L
        const val CONSTRAINED_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES: Long = 1L * 1024L * 1024L
        const val STANDARD_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val HIGH_END_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES: Long = 8L * 1024L * 1024L
        const val CONSTRAINED_INVENTORY_SNAPSHOT_MAX_BYTES_PER_ACCOUNT: Long = 2L * 1024L * 1024L
        const val DEFAULT_INVENTORY_SNAPSHOT_MAX_BYTES_PER_ACCOUNT: Long = 8L * 1024L * 1024L
        const val CONSTRAINED_INVENTORY_SNAPSHOT_MAX_TOTAL_BYTES: Long = 8L * 1024L * 1024L
        const val DEFAULT_INVENTORY_SNAPSHOT_MAX_TOTAL_BYTES: Long = 32L * 1024L * 1024L
        const val CONSTRAINED_INVENTORY_SNAPSHOT_MAX_ITEMS_PER_ACCOUNT: Int = 10_000
        const val DEFAULT_INVENTORY_SNAPSHOT_MAX_ITEMS_PER_ACCOUNT: Int = 25_000
        const val CONSTRAINED_MAX_CHAT_ENTRIES: Int = 300
        const val DEFAULT_MAX_CHAT_ENTRIES: Int = 1_000
        const val CONSTRAINED_MAX_GROUP_CHAT_ENTRIES_PER_SESSION: Int = 150
        const val DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION: Int = 500
        const val CONSTRAINED_MAX_RETAINED_GROUP_CHAT_SESSIONS: Int = 8
        const val DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS: Int = 16
        const val CONSTRAINED_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS: Int = 4
        const val DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS: Int = 8
        const val CONSTRAINED_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES: Int = 1_000
        const val DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES: Int = 4_000
        const val CONSTRAINED_SERVER_DM_INITIAL_PREFETCH_THREADS: Int = 4
        const val STANDARD_SERVER_DM_INITIAL_PREFETCH_THREADS: Int = 20
        const val HIGH_END_SERVER_DM_INITIAL_PREFETCH_THREADS: Int = 20
        const val CONSTRAINED_SERVER_DM_PAGE_LIMIT: Int = 30
        const val STANDARD_SERVER_DM_PAGE_LIMIT: Int = 100
        const val HIGH_END_SERVER_DM_PAGE_LIMIT: Int = 100
        const val CONSTRAINED_SERVER_DM_MAX_RETAINED_PEERS: Int = 8
        const val STANDARD_SERVER_DM_MAX_RETAINED_PEERS: Int = 24
        const val HIGH_END_SERVER_DM_MAX_RETAINED_PEERS: Int = 48
        const val CONSTRAINED_SERVER_DM_MAX_MESSAGES_PER_PEER: Int = 60
        const val STANDARD_SERVER_DM_MAX_MESSAGES_PER_PEER: Int = 200
        const val HIGH_END_SERVER_DM_MAX_MESSAGES_PER_PEER: Int = 400
        const val CONSTRAINED_SERVER_DM_MAX_TOTAL_MESSAGES: Int = 300
        const val STANDARD_SERVER_DM_MAX_TOTAL_MESSAGES: Int = 2_000
        const val HIGH_END_SERVER_DM_MAX_TOTAL_MESSAGES: Int = 4_000
        const val CONSTRAINED_INVENTORY_MAX_LOADED_ITEMS = 5_000
        const val CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS = 128
        const val CONSTRAINED_INVENTORY_MAX_KNOWN_IDS = 4_096
        const val STANDARD_INVENTORY_MAX_LOADED_ITEMS = 75_000
        const val STANDARD_INVENTORY_MAX_LOADED_FOLDERS = 10_000
        const val STANDARD_INVENTORY_MAX_KNOWN_IDS = 32_768
        const val HIGH_END_INVENTORY_MAX_LOADED_ITEMS = 200_000
        const val HIGH_END_INVENTORY_MAX_LOADED_FOLDERS = 25_000
        const val HIGH_END_INVENTORY_MAX_KNOWN_IDS = 65_536
        const val CONSTRAINED_MAX_WEBVIEW_PROFILES = 2
        const val STANDARD_MAX_WEBVIEW_PROFILES = 4
        const val HIGH_END_MAX_WEBVIEW_PROFILES = 8
        const val CONSTRAINED_MAX_TRANSLATION_MODELS = 3
        const val STANDARD_MAX_TRANSLATION_MODELS = 8
        const val HIGH_END_MAX_TRANSLATION_MODELS = 16
        const val CONSTRAINED_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB = 512
        const val STANDARD_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB = 256
        const val HIGH_END_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB = 128
        const val CONSTRAINED_MAX_LIVE_TRANSLATORS = 2
        const val STANDARD_MAX_LIVE_TRANSLATORS = 4
        const val HIGH_END_MAX_LIVE_TRANSLATORS = 6
        const val CONSTRAINED_TRANSLATION_CACHE_MAX_ENTRIES = 64
        const val STANDARD_TRANSLATION_CACHE_MAX_ENTRIES = 128
        const val HIGH_END_TRANSLATION_CACHE_MAX_ENTRIES = 256
        const val CONSTRAINED_MAX_TRANSLATION_MESSAGE_STATES = CONSTRAINED_MAX_CHAT_ENTRIES
        const val DEFAULT_MAX_TRANSLATION_MESSAGE_STATES = DEFAULT_MAX_CHAT_ENTRIES
        const val CONSTRAINED_PANORAMA_FACE_SIZE_PX = 256
        const val DEFAULT_PANORAMA_FACE_SIZE_PX = 512
        const val CONSTRAINED_PANORAMA_OUTPUT_WIDTH = 1024
        const val CONSTRAINED_PANORAMA_OUTPUT_HEIGHT = 512
        const val DEFAULT_PANORAMA_OUTPUT_WIDTH = 2048
        const val DEFAULT_PANORAMA_OUTPUT_HEIGHT = 1024
        const val CONSTRAINED_MAX_VIDEO_PRESET_KEY = "480p"
        const val DEFAULT_MAX_VIDEO_PRESET_KEY = "1080p"
        const val CONSTRAINED_VIDEO_MAX_FPS = 24
        const val DEFAULT_VIDEO_MAX_FPS = 30
        const val CONSTRAINED_VIDEO_MAX_DURATION_MS: Long = 60_000L
        const val STANDARD_VIDEO_MAX_DURATION_MS: Long = 180_000L
        const val HIGH_END_VIDEO_MAX_DURATION_MS: Long = 300_000L
        const val CONSTRAINED_VIDEO_MAX_TEMP_FILE_BYTES: Long = 64L * 1024L * 1024L
        const val STANDARD_VIDEO_MAX_TEMP_FILE_BYTES: Long = 256L * 1024L * 1024L
        const val HIGH_END_VIDEO_MAX_TEMP_FILE_BYTES: Long = 512L * 1024L * 1024L
        const val DEFAULT_VIDEO_MIN_FREE_DISK_MB = 256
        const val STANDARD_MAX_MEDIA_TEXTURE_DIMENSION = 1024
        const val HIGH_END_MAX_MEDIA_TEXTURE_DIMENSION = 2048
        const val CONSTRAINED_MEDIA_FRAME_QUEUE_MAX_BYTES: Long = 4L * 1024L * 1024L
        const val STANDARD_MEDIA_FRAME_QUEUE_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val HIGH_END_MEDIA_FRAME_QUEUE_MAX_BYTES: Long = 32L * 1024L * 1024L
        const val CONSTRAINED_APPSEARCH_MAX_LANDMARKS: Int = 64
        const val STANDARD_APPSEARCH_MAX_LANDMARKS: Int = 128
        const val HIGH_END_APPSEARCH_MAX_LANDMARKS: Int = 256
        const val CONSTRAINED_APPSEARCH_MAX_FRIENDS: Int = 64
        const val STANDARD_APPSEARCH_MAX_FRIENDS: Int = 256
        const val HIGH_END_APPSEARCH_MAX_FRIENDS: Int = 512
        const val CONSTRAINED_CHAT_AI_MAX_TRACKED_THREADS: Int = 8
        const val STANDARD_CHAT_AI_MAX_TRACKED_THREADS: Int = 24
        const val HIGH_END_CHAT_AI_MAX_TRACKED_THREADS: Int = 48
        const val CONSTRAINED_BUILD_STUDIO_MAX_BACKUPS: Int = 1
        const val STANDARD_BUILD_STUDIO_MAX_BACKUPS: Int = 2
        const val HIGH_END_BUILD_STUDIO_MAX_BACKUPS: Int = 3
        const val CONSTRAINED_BUILD_STUDIO_JOURNAL_MAX_BYTES: Long = 256L * 1024L
        const val STANDARD_BUILD_STUDIO_JOURNAL_MAX_BYTES: Long = 1024L * 1024L
        const val HIGH_END_BUILD_STUDIO_JOURNAL_MAX_BYTES: Long = 2L * 1024L * 1024L
        const val CONSTRAINED_BUILD_STUDIO_JOURNAL_MAX_ENTRIES: Int = 64
        const val STANDARD_BUILD_STUDIO_JOURNAL_MAX_ENTRIES: Int = 200
        const val HIGH_END_BUILD_STUDIO_JOURNAL_MAX_ENTRIES: Int = 500
        const val CONSTRAINED_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS: Int = 12
        const val STANDARD_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS: Int = 32
        const val HIGH_END_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS: Int = 64
        const val CONSTRAINED_MAX_BINAURAL_AUDIO_SOURCES: Int = 8
        const val STANDARD_MAX_BINAURAL_AUDIO_SOURCES: Int = 16
        const val HIGH_END_MAX_BINAURAL_AUDIO_SOURCES: Int = 16
        const val CONSTRAINED_VOICE_CAPTION_MAX_STORED_SEGMENTS: Int = 64
        const val STANDARD_VOICE_CAPTION_MAX_STORED_SEGMENTS: Int = 200
        const val HIGH_END_VOICE_CAPTION_MAX_STORED_SEGMENTS: Int = 200
        const val CONSTRAINED_VOICE_CAPTION_RING_BUFFER_BYTES: Int = 32 * 1024
        const val STANDARD_VOICE_CAPTION_RING_BUFFER_BYTES: Int = 64 * 1024
        const val HIGH_END_VOICE_CAPTION_RING_BUFFER_BYTES: Int = 64 * 1024
        const val CONSTRAINED_LEGACY_BAKE_FETCH_CONCURRENCY: Int = 2
        const val STANDARD_LEGACY_BAKE_FETCH_CONCURRENCY: Int = 6
        const val HIGH_END_LEGACY_BAKE_FETCH_CONCURRENCY: Int = 6
        const val CONSTRAINED_LEGACY_BAKE_COMPOSITE_CONCURRENCY: Int = 1
        const val STANDARD_LEGACY_BAKE_COMPOSITE_CONCURRENCY: Int = 4
        const val HIGH_END_LEGACY_BAKE_COMPOSITE_CONCURRENCY: Int = 4
        const val CONSTRAINED_LEGACY_BAKE_UPLOAD_CONCURRENCY: Int = 2
        const val STANDARD_LEGACY_BAKE_UPLOAD_CONCURRENCY: Int = 4
        const val HIGH_END_LEGACY_BAKE_UPLOAD_CONCURRENCY: Int = 4
        const val CONSTRAINED_LEGACY_BAKE_DECODE_TARGET_PX: Int = 512
        const val STANDARD_LEGACY_BAKE_DECODE_TARGET_PX: Int = 1024
        const val HIGH_END_LEGACY_BAKE_DECODE_TARGET_PX: Int = 1024
        const val DEFAULT_LEGACY_BAKE_DECODE_TARGET_PX: Int = STANDARD_LEGACY_BAKE_DECODE_TARGET_PX
        const val CONSTRAINED_MAX_COMPANION_SESSIONS: Int = 1
        const val STANDARD_MAX_COMPANION_SESSIONS: Int = 2
        const val HIGH_END_MAX_COMPANION_SESSIONS: Int = 2
        const val CONSTRAINED_MAX_ACTIVE_NEIGHBOR_REGIONS: Int = 3
        const val STANDARD_MAX_ACTIVE_NEIGHBOR_REGIONS: Int = 8
        const val HIGH_END_MAX_ACTIVE_NEIGHBOR_REGIONS: Int = 8
        const val CONSTRAINED_BATTERY_SAVER_MAX_ACTIVE_NEIGHBOR_REGIONS: Int = 2
        const val BATTERY_SAVER_MAX_ACTIVE_NEIGHBOR_REGIONS: Int = 3
        const val CONSTRAINED_MAX_NEIGHBOR_OBJECTS_PER_REGION: Int = 64
        const val STANDARD_MAX_NEIGHBOR_OBJECTS_PER_REGION: Int = 160
        const val HIGH_END_MAX_NEIGHBOR_OBJECTS_PER_REGION: Int = 320
        const val MIN_NEIGHBOR_OBJECTS_PER_REGION: Int = 16
        const val BATTERY_SAVER_NEIGHBOR_OBJECT_SCALE: Float = 0.5f
        const val CONSTRAINED_SOUND_STUDIO_MAX_DURATION_SEC: Float = 60.0f
        const val DEFAULT_SOUND_STUDIO_MAX_DURATION_SEC: Float = MicPcmCaptureBuffer.EXTENDED_MAX_DURATION_SEC
        val CONSTRAINED_PFS_READ_LIMITS: PfsReadLimits = PfsReadLimits(
            maxEntries = 2_048,
            maxEntryBytes = 4L * 1024L * 1024L,
            maxTotalUncompressedBytes = 16L * 1024L * 1024L,
            maxPrims = 4_096,
        )
        val STANDARD_PFS_READ_LIMITS: PfsReadLimits = PfsReadLimits(
            maxEntries = 5_000,
            maxEntryBytes = 8L * 1024L * 1024L,
            maxTotalUncompressedBytes = 32L * 1024L * 1024L,
            maxPrims = 8_192,
        )
        val HIGH_END_PFS_READ_LIMITS: PfsReadLimits = PfsReadLimits(
            maxEntries = 10_000,
            maxEntryBytes = 16L * 1024L * 1024L,
            maxTotalUncompressedBytes = 64L * 1024L * 1024L,
            maxPrims = 16_384,
        )
        val CONSTRAINED_OXP_READ_LIMITS: OxpReadLimits = OxpReadLimits(
            maxEntries = 2_048,
            maxEntryBytes = 4L * 1024L * 1024L,
            maxTotalUncompressedBytes = 16L * 1024L * 1024L,
            maxPrims = 4_096,
        )
        val STANDARD_OXP_READ_LIMITS: OxpReadLimits = OxpReadLimits(
            maxEntries = 5_000,
            maxEntryBytes = 8L * 1024L * 1024L,
            maxTotalUncompressedBytes = 32L * 1024L * 1024L,
            maxPrims = 8_192,
        )
        val HIGH_END_OXP_READ_LIMITS: OxpReadLimits = OxpReadLimits(
            maxEntries = 10_000,
            maxEntryBytes = 16L * 1024L * 1024L,
            maxTotalUncompressedBytes = 64L * 1024L * 1024L,
            maxPrims = 16_384,
        )
        const val CONSTRAINED_OXP_EXPORT_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val STANDARD_OXP_EXPORT_MAX_BYTES: Long = 32L * 1024L * 1024L
        const val HIGH_END_OXP_EXPORT_MAX_BYTES: Long = 64L * 1024L * 1024L
        const val CONSTRAINED_ASSET_BATCH_CONCURRENCY: Int = 2
        const val STANDARD_ASSET_BATCH_CONCURRENCY: Int = 4
        const val HIGH_END_ASSET_BATCH_CONCURRENCY: Int = 4
        const val CONSTRAINED_METADATA_BATCH_CONCURRENCY: Int = 2
        const val STANDARD_METADATA_BATCH_CONCURRENCY: Int = 4
        const val HIGH_END_METADATA_BATCH_CONCURRENCY: Int = 4
        val CONSTRAINED_OAR_READ_LIMITS: OarReadLimits = OarReadLimits(
            maxEntries = 2_048,
            maxEntryBytes = 4L * 1024L * 1024L,
            maxTotalDecompressedBytes = 16L * 1024L * 1024L,
            maxPrims = 1_024,
        )
        val STANDARD_OAR_READ_LIMITS: OarReadLimits = OarReadLimits(
            maxEntries = 5_000,
            maxEntryBytes = 8L * 1024L * 1024L,
            maxTotalDecompressedBytes = 32L * 1024L * 1024L,
            maxPrims = 2_048,
        )
        val HIGH_END_OAR_READ_LIMITS: OarReadLimits = OarReadLimits(
            maxEntries = 10_000,
            maxEntryBytes = 16L * 1024L * 1024L,
            maxTotalDecompressedBytes = 64L * 1024L * 1024L,
            maxPrims = 4_096,
        )
        val CONSTRAINED_IAR_READ_LIMITS: IarReadLimits = IarReadLimits(
            maxEntries = 2_048,
            maxEntryBytes = 4L * 1024L * 1024L,
            maxTotalDecompressedBytes = 16L * 1024L * 1024L,
            maxFolders = 512,
            maxItems = 2_048,
        )
        val STANDARD_IAR_READ_LIMITS: IarReadLimits = IarReadLimits(
            maxEntries = 5_000,
            maxEntryBytes = 8L * 1024L * 1024L,
            maxTotalDecompressedBytes = 32L * 1024L * 1024L,
            maxFolders = 1_024,
            maxItems = 4_096,
        )
        val HIGH_END_IAR_READ_LIMITS: IarReadLimits = IarReadLimits(
            maxEntries = 10_000,
            maxEntryBytes = 16L * 1024L * 1024L,
            maxTotalDecompressedBytes = 64L * 1024L * 1024L,
            maxFolders = 2_048,
            maxItems = 8_192,
        )
        val CONSTRAINED_LOCAL_GRID_SERVER_CONFIG: LocalGridServerConfig = LocalGridServerConfig(
            maxHttpWorkers = 4,
            maxHttpQueueCapacity = 8,
            maxHttpBodyBytes = 256 * 1024,
            udpSocketBufferBytes = 256 * 1024,
            maxImportedAssetBytes = 16L * 1024L * 1024L,
            maxImportedAssetCount = CONSTRAINED_IAR_READ_LIMITS.maxEntries,
            maxSavedLinksetSnapshots = 64,
        )
        val STANDARD_LOCAL_GRID_SERVER_CONFIG: LocalGridServerConfig = LocalGridServerConfig(
            maxHttpWorkers = 8,
            maxHttpQueueCapacity = 16,
            maxHttpBodyBytes = 512 * 1024,
            udpSocketBufferBytes = 512 * 1024,
            maxImportedAssetBytes = 32L * 1024L * 1024L,
            maxImportedAssetCount = STANDARD_IAR_READ_LIMITS.maxEntries,
            maxSavedLinksetSnapshots = 128,
        )
        val HIGH_END_LOCAL_GRID_SERVER_CONFIG: LocalGridServerConfig = LocalGridServerConfig(
            maxHttpWorkers = 16,
            maxHttpQueueCapacity = 32,
            maxHttpBodyBytes = 1 * 1024 * 1024,
            udpSocketBufferBytes = 1 * 1024 * 1024,
            maxImportedAssetBytes = 64L * 1024L * 1024L,
            maxImportedAssetCount = HIGH_END_IAR_READ_LIMITS.maxEntries,
            maxSavedLinksetSnapshots = LocalGridServer.MAX_SAVED_PRIM_SNAPSHOTS,
        )

        val CONSTRAINED: DeviceTierDefaults = DeviceTierDefaults(
            tier = DeviceTier.CONSTRAINED,
            shadowDetail = 0,
            ssaoQualityKey = SSAO_OFF_KEY,
            glowOn = false,
            dynamicSkyIbl = false,
            drawDistanceMeters = 64f,
            maxDrawnObjects = 350,
            vramBudgetMb = 64,
            maxTextureDimension = CONSTRAINED_MAX_TEXTURE_DIMENSION,
            lodFactor = 0.75f,
            maxAvatarComplexity = 35_000,
            avatarPhysicsDetail = 0.0f,
            antiAliasingModeKey = ANTI_ALIASING_NONE_KEY,
            shadowResolutionScale = 0.5f,
            frameRateCapKey = FRAME_RATE_CAP_30_KEY,
            predictiveTexturePreloading = false,
            keepWorldSceneInBackground = false,
            auroraGodRaysEnabled = false,
            auroraSkyEnabled = false,
            pbrMaterialsEnabled = false,
            crtEffectsEnabled = false,
            glassEffectsEnabled = false,
            cacheTotalLimitMb = 512,
            recommendedGraphicsPresetKey = "low",
            chatLogMaxBytes = CONSTRAINED_CHAT_LOG_MAX_BYTES,
            maxChatEntries = CONSTRAINED_MAX_CHAT_ENTRIES,
            maxGroupChatEntriesPerSession = CONSTRAINED_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
            maxRetainedGroupChatSessions = CONSTRAINED_MAX_RETAINED_GROUP_CHAT_SESSIONS,
            maxRetainedConferenceChatSessions = CONSTRAINED_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
            maxTotalGroupAndConferenceChatEntries = CONSTRAINED_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
            serverDmInitialPrefetchThreads = CONSTRAINED_SERVER_DM_INITIAL_PREFETCH_THREADS,
            serverDmPageLimit = CONSTRAINED_SERVER_DM_PAGE_LIMIT,
            serverDmMaxRetainedPeers = CONSTRAINED_SERVER_DM_MAX_RETAINED_PEERS,
            serverDmMaxMessagesPerPeer = CONSTRAINED_SERVER_DM_MAX_MESSAGES_PER_PEER,
            serverDmMaxTotalMessages = CONSTRAINED_SERVER_DM_MAX_TOTAL_MESSAGES,
            inventoryAutoCrawlAllFolders = false,
            inventoryMaxLoadedItems = CONSTRAINED_INVENTORY_MAX_LOADED_ITEMS,
            inventoryMaxLoadedFolders = CONSTRAINED_INVENTORY_MAX_LOADED_FOLDERS,
            inventoryMaxKnownIds = CONSTRAINED_INVENTORY_MAX_KNOWN_IDS,
            maxFilamentLocalLights = DEFAULT_CONSTRAINED_FILAMENT_LOCAL_LIGHTS,
            maxGlesLocalLights = DEFAULT_CONSTRAINED_GLES_LOCAL_LIGHTS,
            maxParticles = DEFAULT_CONSTRAINED_MAX_PARTICLES,
            maxWeatherDrops = DEFAULT_CONSTRAINED_MAX_WEATHER_DROPS,
            mapBlocksCacheCap = 128,
            mapItemsCacheCap = 32,
            taskInventoryCacheCap = 16,
            groupRosterCacheGroupsCap = CONSTRAINED_GROUP_ROSTER_CACHE_GROUPS_CAP,
            groupRosterMaxMembersPerGroup = CONSTRAINED_GROUP_ROSTER_MAX_MEMBERS_PER_GROUP,
            groupRosterInitialNameLookupCap = DEFAULT_GROUP_ROSTER_INITIAL_NAME_LOOKUP_CAP,
            groupSessionRosterGroupsCap = CONSTRAINED_GROUP_SESSION_ROSTER_GROUPS_CAP,
            groupSessionRosterMaxParticipantsPerGroup = CONSTRAINED_GROUP_SESSION_ROSTER_MAX_PARTICIPANTS_PER_GROUP,
            groupLandAccountingCacheGroupsCap = CONSTRAINED_GROUP_LAND_ACCOUNTING_CACHE_GROUPS_CAP,
            avatarGroupsCacheCap = CONSTRAINED_AVATAR_GROUPS_CACHE_CAP,
            experienceSummaryCacheCap = CONSTRAINED_EXPERIENCE_SUMMARY_CACHE_CAP,
            groupProfilesCacheCap = CONSTRAINED_GROUP_PROFILES_CACHE_CAP,
            groupTitlesCacheCap = CONSTRAINED_GROUP_TITLES_CACHE_CAP,
            groupNoticeSummariesCacheCap = CONSTRAINED_GROUP_NOTICE_SUMMARIES_CACHE_CAP,
            scriptRunningStatesCacheCap = CONSTRAINED_SCRIPT_RUNNING_STATES_CACHE_CAP,
            objectPropertiesCacheCap = CONSTRAINED_OBJECT_PROPERTIES_CACHE_CAP,
            objectOwnersCacheCap = CONSTRAINED_OBJECT_OWNERS_CACHE_CAP,
            groupOwnedObjectsCacheCap = CONSTRAINED_GROUP_OWNED_OBJECTS_CACHE_CAP,
            requestedObjectPropsCacheCap = CONSTRAINED_REQUESTED_OBJECT_PROPS_CACHE_CAP,
            landmarkAssetCacheCap = CONSTRAINED_LANDMARK_ASSET_CACHE_CAP,
            resolvedLandmarksCacheCap = CONSTRAINED_RESOLVED_LANDMARKS_CACHE_CAP,
            knownNamesCacheCap = CONSTRAINED_KNOWN_NAMES_CACHE_CAP,
            requestedNamesCacheCap = CONSTRAINED_REQUESTED_NAMES_CACHE_CAP,
            groupNamesCacheCap = CONSTRAINED_GROUP_NAMES_CACHE_CAP,
            requestedGroupNamesCacheCap = CONSTRAINED_REQUESTED_GROUP_NAMES_CACHE_CAP,
            displayNameCacheCap = CONSTRAINED_DISPLAY_NAME_CACHE_CAP,
            payPricesCacheCap = CONSTRAINED_PAY_PRICES_CACHE_CAP,
            seenOfflineImKeysCap = CONSTRAINED_SEEN_OFFLINE_IM_KEYS_CAP,
            confirmedMissingInventoryItemIdsCap = CONSTRAINED_CONFIRMED_MISSING_INVENTORY_ITEM_IDS_CAP,
            avatarAgeDaysCacheCap = CONSTRAINED_AVATAR_AGE_DAYS_CACHE_CAP,
            avatarAgeRequestedIdsCap = CONSTRAINED_AVATAR_AGE_REQUESTED_IDS_CAP,
            meanCollisionCooldownsCap = CONSTRAINED_MEAN_COLLISION_COOLDOWNS_CAP,
            lastFetchedMediaVersionCap = CONSTRAINED_LAST_FETCHED_MEDIA_VERSION_CAP,
            mediaFetchCooldownUntilCap = CONSTRAINED_MEDIA_FETCH_COOLDOWN_UNTIL_CAP,
            areaSearchPrefetchMaxRequests = 48,
            worldMapTileBitmapCacheEntries = 24,
            worldMapRenderHalfSpan = 6,
            maxWebViewProfiles = CONSTRAINED_MAX_WEBVIEW_PROFILES,
            maxTranslationModels = CONSTRAINED_MAX_TRANSLATION_MODELS,
            minFreeDiskForModelDownloadMb = CONSTRAINED_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB,
            maxLiveTranslators = CONSTRAINED_MAX_LIVE_TRANSLATORS,
            translationCacheMaxEntries = CONSTRAINED_TRANSLATION_CACHE_MAX_ENTRIES,
            maxTranslationMessageStates = CONSTRAINED_MAX_TRANSLATION_MESSAGE_STATES,
            allowHiRes2kSnapshot = false,
            panoramaFaceSizePx = CONSTRAINED_PANORAMA_FACE_SIZE_PX,
            panoramaOutputWidth = CONSTRAINED_PANORAMA_OUTPUT_WIDTH,
            panoramaOutputHeight = CONSTRAINED_PANORAMA_OUTPUT_HEIGHT,
            maxVideoPresetKey = CONSTRAINED_MAX_VIDEO_PRESET_KEY,
            videoMaxFps = CONSTRAINED_VIDEO_MAX_FPS,
            videoMaxDurationMs = CONSTRAINED_VIDEO_MAX_DURATION_MS,
            videoMaxTempFileBytes = CONSTRAINED_VIDEO_MAX_TEMP_FILE_BYTES,
            videoMinFreeDiskMb = DEFAULT_VIDEO_MIN_FREE_DISK_MB,
            maxMediaTextureDimension = CONSTRAINED_MAX_TEXTURE_DIMENSION,
            mediaFrameQueueMaxBytes = CONSTRAINED_MEDIA_FRAME_QUEUE_MAX_BYTES,
            mediaAutoPlayEnable = false,
            bugReportsMaxBytes = CONSTRAINED_BUG_REPORTS_MAX_BYTES,
            inboundShareBatchMaxBytes = CONSTRAINED_INBOUND_SHARE_BATCH_MAX_BYTES,
            bulkUploadMaxSpoolBytes = CONSTRAINED_BULK_UPLOAD_MAX_SPOOL_BYTES,
            bulkUploadMaxQueueItems = CONSTRAINED_BULK_UPLOAD_MAX_QUEUE_ITEMS,
            uploadMaxMeshBytes = CONSTRAINED_UPLOAD_MAX_MESH_BYTES,
            uploadMaxImageBytes = CONSTRAINED_UPLOAD_MAX_IMAGE_BYTES,
            uploadMaxAnimationBytes = CONSTRAINED_UPLOAD_MAX_ANIMATION_BYTES,
            uploadMaxSoundBytes = CONSTRAINED_UPLOAD_MAX_SOUND_BYTES,
            uploadMaxMaterialBytes = CONSTRAINED_UPLOAD_MAX_MATERIAL_BYTES,
            uploadMaxTextBytes = CONSTRAINED_UPLOAD_MAX_TEXT_BYTES,
            filamatCacheMaxBytes = CONSTRAINED_FILAMAT_CACHE_MAX_BYTES,
            outfitLookbookMaxBytes = CONSTRAINED_OUTFIT_LOOKBOOK_MAX_BYTES,
            outfitLookbookMaxFilesPerAccount = CONSTRAINED_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
            snapshotJournalMaxBytes = CONSTRAINED_SNAPSHOT_JOURNAL_MAX_BYTES,
            snapshotJournalMaxEntriesPerAccount = CONSTRAINED_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
            lindenLedgerMaxRecordsPerAccount = CONSTRAINED_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT,
            lindenLedgerMaxBytes = CONSTRAINED_LINDEN_LEDGER_MAX_BYTES,
            notecardDraftMaxDraftsPerAccount = CONSTRAINED_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
            notecardDraftMaxBytes = CONSTRAINED_NOTECARD_DRAFT_MAX_BYTES,
            scriptRevisionMaxRevisionsPerScript = CONSTRAINED_SCRIPT_REVISION_MAX_REVISIONS_PER_SCRIPT,
            scriptRevisionMaxBytes = CONSTRAINED_SCRIPT_REVISION_MAX_BYTES,
            merchantReplyTemplateMaxBytes = CONSTRAINED_MERCHANT_REPLY_TEMPLATE_MAX_BYTES,
            incidentEvidenceLockerMaxDossiersPerAccount = CONSTRAINED_INCIDENT_EVIDENCE_LOCKER_MAX_DOSSIERS_PER_ACCOUNT,
            incidentEvidenceLockerMaxBytes = CONSTRAINED_INCIDENT_EVIDENCE_LOCKER_MAX_BYTES,
            explorationPassportMaxEntriesPerAccount = CONSTRAINED_EXPLORATION_PASSPORT_MAX_ENTRIES_PER_ACCOUNT,
            explorationPassportMaxBytes = CONSTRAINED_EXPLORATION_PASSPORT_MAX_BYTES,
            groupTitleRegionRulesMaxBytes = CONSTRAINED_GROUP_TITLE_REGION_RULES_MAX_BYTES,
            imInboxTriageMaxBookmarksPerAccount = CONSTRAINED_IM_INBOX_TRIAGE_MAX_BOOKMARKS_PER_ACCOUNT,
            imInboxTriageMaxBytes = CONSTRAINED_IM_INBOX_TRIAGE_MAX_BYTES,
            safPendingActionMaxBytes = CONSTRAINED_SAF_PENDING_ACTION_MAX_BYTES,
            offlineOutboxMaxCachedPeersPerAccount = CONSTRAINED_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
            offlineOutboxMaxBytes = CONSTRAINED_OFFLINE_OUTBOX_MAX_BYTES,
            offlineOutboxStagedBuildsMaxBytes = CONSTRAINED_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES,
            offlineOutboxBuildsMaxBytes = CONSTRAINED_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
            offlineOutboxBuildsMinFreeDiskBytes = CONSTRAINED_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
            studioBuildSyncManifestMaxBytes = CONSTRAINED_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES,
            inventorySnapshotMaxBytesPerAccount = CONSTRAINED_INVENTORY_SNAPSHOT_MAX_BYTES_PER_ACCOUNT,
            inventorySnapshotMaxTotalBytes = CONSTRAINED_INVENTORY_SNAPSHOT_MAX_TOTAL_BYTES,
            inventorySnapshotMaxItemsPerAccount = CONSTRAINED_INVENTORY_SNAPSHOT_MAX_ITEMS_PER_ACCOUNT,
            chatLogGlobalMaxBytes = CONSTRAINED_CHAT_LOG_GLOBAL_MAX_BYTES,
            systemSearchIndexingEnabled = false,
            appSearchMaxLandmarks = CONSTRAINED_APPSEARCH_MAX_LANDMARKS,
            appSearchMaxFriends = CONSTRAINED_APPSEARCH_MAX_FRIENDS,
            chatAiNativeMlKitEnabled = false,
            chatAiMaxTrackedThreads = CONSTRAINED_CHAT_AI_MAX_TRACKED_THREADS,
            buildStudioMaxBackups = CONSTRAINED_BUILD_STUDIO_MAX_BACKUPS,
            buildStudioJournalMaxBytes = CONSTRAINED_BUILD_STUDIO_JOURNAL_MAX_BYTES,
            buildStudioJournalMaxEntries = CONSTRAINED_BUILD_STUDIO_JOURNAL_MAX_ENTRIES,
            buildStudioMaxTrackedUndoObjects = CONSTRAINED_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS,
            pfsReadLimits = CONSTRAINED_PFS_READ_LIMITS,
            oxpReadLimits = CONSTRAINED_OXP_READ_LIMITS,
            oxpExportMaxBytes = CONSTRAINED_OXP_EXPORT_MAX_BYTES,
            assetBatchConcurrency = CONSTRAINED_ASSET_BATCH_CONCURRENCY,
            metadataBatchConcurrency = CONSTRAINED_METADATA_BATCH_CONCURRENCY,
            oarReadLimits = CONSTRAINED_OAR_READ_LIMITS,
            iarReadLimits = CONSTRAINED_IAR_READ_LIMITS,
            localGridServerConfig = CONSTRAINED_LOCAL_GRID_SERVER_CONFIG,
            environmentAcousticsEnabled = false,
            maxBinauralAudioSources = CONSTRAINED_MAX_BINAURAL_AUDIO_SOURCES,
            voiceCaptionMaxStoredSegments = CONSTRAINED_VOICE_CAPTION_MAX_STORED_SEGMENTS,
            voiceCaptionRingBufferBytes = CONSTRAINED_VOICE_CAPTION_RING_BUFFER_BYTES,
            legacyBakeFetchConcurrency = CONSTRAINED_LEGACY_BAKE_FETCH_CONCURRENCY,
            legacyBakeCompositeConcurrency = CONSTRAINED_LEGACY_BAKE_COMPOSITE_CONCURRENCY,
            legacyBakeUploadConcurrency = CONSTRAINED_LEGACY_BAKE_UPLOAD_CONCURRENCY,
            legacyBakeDecodeTargetPx = CONSTRAINED_LEGACY_BAKE_DECODE_TARGET_PX,
            legacyBakeStrictDecodeBound = true,
            maxCompanionSessions = CONSTRAINED_MAX_COMPANION_SESSIONS,
            maxActiveNeighborRegions = CONSTRAINED_MAX_ACTIVE_NEIGHBOR_REGIONS,
            maxNeighborObjectsPerRegion = CONSTRAINED_MAX_NEIGHBOR_OBJECTS_PER_REGION,
            soundStudioMaxDurationSec = CONSTRAINED_SOUND_STUDIO_MAX_DURATION_SEC,
        )

        val STANDARD: DeviceTierDefaults = DeviceTierDefaults(
            tier = DeviceTier.STANDARD,
            shadowDetail = 1,
            ssaoQualityKey = SSAO_MEDIUM_KEY,
            glowOn = GLOW_DEFAULT,
            dynamicSkyIbl = true,
            drawDistanceMeters = DEFAULT_DRAW_DISTANCE_METERS,
            maxDrawnObjects = DEFAULT_DRAWN_OBJECTS,
            vramBudgetMb = DEFAULT_VRAM_BUDGET_MB,
            maxTextureDimension = DEFAULT_MAX_TEXTURE_DIMENSION,
            lodFactor = DEFAULT_LOD_FACTOR,
            maxAvatarComplexity = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
            avatarPhysicsDetail = 0.5f,
            shadowResolutionScale = 0.75f,
            frameRateCapKey = FRAME_RATE_CAP_AUTO_KEY,
            predictiveTexturePreloading = true,
            keepWorldSceneInBackground = true,
            pbrMaterialsEnabled = true,
            crtEffectsEnabled = true,
            glassEffectsEnabled = true,
            cacheTotalLimitMb = AssetCacheManager.DEFAULT_TOTAL_CACHE_MB,
            recommendedGraphicsPresetKey = "mid",
            chatLogMaxBytes = DEFAULT_CHAT_LOG_MAX_BYTES,
            maxChatEntries = DEFAULT_MAX_CHAT_ENTRIES,
            maxGroupChatEntriesPerSession = DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
            maxRetainedGroupChatSessions = DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS,
            maxRetainedConferenceChatSessions = DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
            maxTotalGroupAndConferenceChatEntries = DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
            serverDmInitialPrefetchThreads = STANDARD_SERVER_DM_INITIAL_PREFETCH_THREADS,
            serverDmPageLimit = STANDARD_SERVER_DM_PAGE_LIMIT,
            serverDmMaxRetainedPeers = STANDARD_SERVER_DM_MAX_RETAINED_PEERS,
            serverDmMaxMessagesPerPeer = STANDARD_SERVER_DM_MAX_MESSAGES_PER_PEER,
            serverDmMaxTotalMessages = STANDARD_SERVER_DM_MAX_TOTAL_MESSAGES,
            inventoryAutoCrawlAllFolders = true,
            inventoryMaxLoadedItems = STANDARD_INVENTORY_MAX_LOADED_ITEMS,
            inventoryMaxLoadedFolders = STANDARD_INVENTORY_MAX_LOADED_FOLDERS,
            inventoryMaxKnownIds = STANDARD_INVENTORY_MAX_KNOWN_IDS,
            maxFilamentLocalLights = DEFAULT_STANDARD_FILAMENT_LOCAL_LIGHTS,
            maxGlesLocalLights = DEFAULT_STANDARD_GLES_LOCAL_LIGHTS,
            maxParticles = DEFAULT_STANDARD_MAX_PARTICLES,
            maxWeatherDrops = DEFAULT_STANDARD_MAX_WEATHER_DROPS,
            mapBlocksCacheCap = DEFAULT_MAP_BLOCKS_CACHE_CAP,
            mapItemsCacheCap = DEFAULT_MAP_ITEMS_CACHE_CAP,
            taskInventoryCacheCap = DEFAULT_TASK_INVENTORY_CACHE_CAP,
            groupRosterCacheGroupsCap = DEFAULT_GROUP_ROSTER_CACHE_GROUPS_CAP,
            groupRosterMaxMembersPerGroup = DEFAULT_GROUP_ROSTER_MAX_MEMBERS_PER_GROUP,
            groupRosterInitialNameLookupCap = DEFAULT_GROUP_ROSTER_INITIAL_NAME_LOOKUP_CAP,
            groupSessionRosterGroupsCap = DEFAULT_GROUP_SESSION_ROSTER_GROUPS_CAP,
            groupSessionRosterMaxParticipantsPerGroup = DEFAULT_GROUP_SESSION_ROSTER_MAX_PARTICIPANTS_PER_GROUP,
            groupLandAccountingCacheGroupsCap = DEFAULT_GROUP_LAND_ACCOUNTING_CACHE_GROUPS_CAP,
            avatarGroupsCacheCap = DEFAULT_AVATAR_GROUPS_CACHE_CAP,
            experienceSummaryCacheCap = DEFAULT_EXPERIENCE_SUMMARY_CACHE_CAP,
            groupProfilesCacheCap = DEFAULT_GROUP_PROFILES_CACHE_CAP,
            groupTitlesCacheCap = DEFAULT_GROUP_TITLES_CACHE_CAP,
            groupNoticeSummariesCacheCap = DEFAULT_GROUP_NOTICE_SUMMARIES_CACHE_CAP,
            scriptRunningStatesCacheCap = DEFAULT_SCRIPT_RUNNING_STATES_CACHE_CAP,
            objectPropertiesCacheCap = DEFAULT_OBJECT_PROPERTIES_CACHE_CAP,
            objectOwnersCacheCap = DEFAULT_OBJECT_OWNERS_CACHE_CAP,
            groupOwnedObjectsCacheCap = DEFAULT_GROUP_OWNED_OBJECTS_CACHE_CAP,
            requestedObjectPropsCacheCap = DEFAULT_REQUESTED_OBJECT_PROPS_CACHE_CAP,
            landmarkAssetCacheCap = DEFAULT_LANDMARK_ASSET_CACHE_CAP,
            resolvedLandmarksCacheCap = DEFAULT_RESOLVED_LANDMARKS_CACHE_CAP,
            knownNamesCacheCap = DEFAULT_KNOWN_NAMES_CACHE_CAP,
            requestedNamesCacheCap = DEFAULT_REQUESTED_NAMES_CACHE_CAP,
            groupNamesCacheCap = DEFAULT_GROUP_NAMES_CACHE_CAP,
            requestedGroupNamesCacheCap = DEFAULT_REQUESTED_GROUP_NAMES_CACHE_CAP,
            displayNameCacheCap = DEFAULT_DISPLAY_NAME_CACHE_CAP,
            payPricesCacheCap = DEFAULT_PAY_PRICES_CACHE_CAP,
            seenOfflineImKeysCap = DEFAULT_SEEN_OFFLINE_IM_KEYS_CAP,
            confirmedMissingInventoryItemIdsCap = DEFAULT_CONFIRMED_MISSING_INVENTORY_ITEM_IDS_CAP,
            avatarAgeDaysCacheCap = DEFAULT_AVATAR_AGE_DAYS_CACHE_CAP,
            avatarAgeRequestedIdsCap = DEFAULT_AVATAR_AGE_REQUESTED_IDS_CAP,
            meanCollisionCooldownsCap = DEFAULT_MEAN_COLLISION_COOLDOWNS_CAP,
            lastFetchedMediaVersionCap = DEFAULT_LAST_FETCHED_MEDIA_VERSION_CAP,
            mediaFetchCooldownUntilCap = DEFAULT_MEDIA_FETCH_COOLDOWN_UNTIL_CAP,
            areaSearchPrefetchMaxRequests = DEFAULT_AREA_SEARCH_PREFETCH_MAX_REQUESTS,
            worldMapTileBitmapCacheEntries = DEFAULT_WORLD_MAP_TILE_BITMAP_CACHE_ENTRIES,
            worldMapRenderHalfSpan = DEFAULT_WORLD_MAP_RENDER_HALF_SPAN,
            maxWebViewProfiles = STANDARD_MAX_WEBVIEW_PROFILES,
            maxTranslationModels = STANDARD_MAX_TRANSLATION_MODELS,
            minFreeDiskForModelDownloadMb = STANDARD_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB,
            maxLiveTranslators = STANDARD_MAX_LIVE_TRANSLATORS,
            translationCacheMaxEntries = STANDARD_TRANSLATION_CACHE_MAX_ENTRIES,
            maxTranslationMessageStates = DEFAULT_MAX_TRANSLATION_MESSAGE_STATES,
            allowHiRes2kSnapshot = true,
            panoramaFaceSizePx = DEFAULT_PANORAMA_FACE_SIZE_PX,
            panoramaOutputWidth = DEFAULT_PANORAMA_OUTPUT_WIDTH,
            panoramaOutputHeight = DEFAULT_PANORAMA_OUTPUT_HEIGHT,
            maxVideoPresetKey = DEFAULT_MAX_VIDEO_PRESET_KEY,
            videoMaxFps = DEFAULT_VIDEO_MAX_FPS,
            videoMaxDurationMs = STANDARD_VIDEO_MAX_DURATION_MS,
            videoMaxTempFileBytes = STANDARD_VIDEO_MAX_TEMP_FILE_BYTES,
            videoMinFreeDiskMb = DEFAULT_VIDEO_MIN_FREE_DISK_MB,
            maxMediaTextureDimension = STANDARD_MAX_MEDIA_TEXTURE_DIMENSION,
            mediaFrameQueueMaxBytes = STANDARD_MEDIA_FRAME_QUEUE_MAX_BYTES,
            mediaAutoPlayEnable = true,
            bugReportsMaxBytes = DEFAULT_BUG_REPORTS_MAX_BYTES,
            inboundShareBatchMaxBytes = DEFAULT_INBOUND_SHARE_BATCH_MAX_BYTES,
            bulkUploadMaxSpoolBytes = DEFAULT_BULK_UPLOAD_MAX_SPOOL_BYTES,
            bulkUploadMaxQueueItems = DEFAULT_BULK_UPLOAD_MAX_QUEUE_ITEMS,
            uploadMaxMeshBytes = DEFAULT_UPLOAD_MAX_MESH_BYTES,
            uploadMaxImageBytes = DEFAULT_UPLOAD_MAX_IMAGE_BYTES,
            uploadMaxAnimationBytes = DEFAULT_UPLOAD_MAX_ANIMATION_BYTES,
            uploadMaxSoundBytes = DEFAULT_UPLOAD_MAX_SOUND_BYTES,
            uploadMaxMaterialBytes = DEFAULT_UPLOAD_MAX_MATERIAL_BYTES,
            uploadMaxTextBytes = DEFAULT_UPLOAD_MAX_TEXT_BYTES,
            filamatCacheMaxBytes = DEFAULT_FILAMAT_CACHE_MAX_BYTES,
            outfitLookbookMaxBytes = DEFAULT_OUTFIT_LOOKBOOK_MAX_BYTES,
            outfitLookbookMaxFilesPerAccount = DEFAULT_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
            snapshotJournalMaxBytes = DEFAULT_SNAPSHOT_JOURNAL_MAX_BYTES,
            snapshotJournalMaxEntriesPerAccount = DEFAULT_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
            lindenLedgerMaxRecordsPerAccount = DEFAULT_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT,
            lindenLedgerMaxBytes = DEFAULT_LINDEN_LEDGER_MAX_BYTES,
            notecardDraftMaxDraftsPerAccount = DEFAULT_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
            notecardDraftMaxBytes = DEFAULT_NOTECARD_DRAFT_MAX_BYTES,
            scriptRevisionMaxRevisionsPerScript = DEFAULT_SCRIPT_REVISION_MAX_REVISIONS_PER_SCRIPT,
            scriptRevisionMaxBytes = DEFAULT_SCRIPT_REVISION_MAX_BYTES,
            merchantReplyTemplateMaxBytes = DEFAULT_MERCHANT_REPLY_TEMPLATE_MAX_BYTES,
            incidentEvidenceLockerMaxDossiersPerAccount = DEFAULT_INCIDENT_EVIDENCE_LOCKER_MAX_DOSSIERS_PER_ACCOUNT,
            incidentEvidenceLockerMaxBytes = DEFAULT_INCIDENT_EVIDENCE_LOCKER_MAX_BYTES,
            explorationPassportMaxEntriesPerAccount = DEFAULT_EXPLORATION_PASSPORT_MAX_ENTRIES_PER_ACCOUNT,
            explorationPassportMaxBytes = DEFAULT_EXPLORATION_PASSPORT_MAX_BYTES,
            groupTitleRegionRulesMaxBytes = DEFAULT_GROUP_TITLE_REGION_RULES_MAX_BYTES,
            imInboxTriageMaxBookmarksPerAccount = DEFAULT_IM_INBOX_TRIAGE_MAX_BOOKMARKS_PER_ACCOUNT,
            imInboxTriageMaxBytes = DEFAULT_IM_INBOX_TRIAGE_MAX_BYTES,
            safPendingActionMaxBytes = DEFAULT_SAF_PENDING_ACTION_MAX_BYTES,
            offlineOutboxMaxCachedPeersPerAccount = DEFAULT_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
            offlineOutboxMaxBytes = DEFAULT_OFFLINE_OUTBOX_MAX_BYTES,
            offlineOutboxStagedBuildsMaxBytes = DEFAULT_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES,
            offlineOutboxBuildsMaxBytes = STANDARD_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
            offlineOutboxBuildsMinFreeDiskBytes = DEFAULT_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
            studioBuildSyncManifestMaxBytes = STANDARD_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES,
            inventorySnapshotMaxBytesPerAccount = DEFAULT_INVENTORY_SNAPSHOT_MAX_BYTES_PER_ACCOUNT,
            inventorySnapshotMaxTotalBytes = DEFAULT_INVENTORY_SNAPSHOT_MAX_TOTAL_BYTES,
            inventorySnapshotMaxItemsPerAccount = DEFAULT_INVENTORY_SNAPSHOT_MAX_ITEMS_PER_ACCOUNT,
            chatLogGlobalMaxBytes = DEFAULT_CHAT_LOG_GLOBAL_MAX_BYTES,
            systemSearchIndexingEnabled = true,
            appSearchMaxLandmarks = STANDARD_APPSEARCH_MAX_LANDMARKS,
            appSearchMaxFriends = STANDARD_APPSEARCH_MAX_FRIENDS,
            chatAiNativeMlKitEnabled = true,
            chatAiMaxTrackedThreads = STANDARD_CHAT_AI_MAX_TRACKED_THREADS,
            buildStudioMaxBackups = STANDARD_BUILD_STUDIO_MAX_BACKUPS,
            buildStudioJournalMaxBytes = STANDARD_BUILD_STUDIO_JOURNAL_MAX_BYTES,
            buildStudioJournalMaxEntries = STANDARD_BUILD_STUDIO_JOURNAL_MAX_ENTRIES,
            buildStudioMaxTrackedUndoObjects = STANDARD_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS,
            pfsReadLimits = STANDARD_PFS_READ_LIMITS,
            oxpReadLimits = STANDARD_OXP_READ_LIMITS,
            oxpExportMaxBytes = STANDARD_OXP_EXPORT_MAX_BYTES,
            assetBatchConcurrency = STANDARD_ASSET_BATCH_CONCURRENCY,
            metadataBatchConcurrency = STANDARD_METADATA_BATCH_CONCURRENCY,
            oarReadLimits = STANDARD_OAR_READ_LIMITS,
            iarReadLimits = STANDARD_IAR_READ_LIMITS,
            localGridServerConfig = STANDARD_LOCAL_GRID_SERVER_CONFIG,
            environmentAcousticsEnabled = true,
            maxBinauralAudioSources = STANDARD_MAX_BINAURAL_AUDIO_SOURCES,
            voiceCaptionMaxStoredSegments = STANDARD_VOICE_CAPTION_MAX_STORED_SEGMENTS,
            voiceCaptionRingBufferBytes = STANDARD_VOICE_CAPTION_RING_BUFFER_BYTES,
            legacyBakeFetchConcurrency = STANDARD_LEGACY_BAKE_FETCH_CONCURRENCY,
            legacyBakeCompositeConcurrency = STANDARD_LEGACY_BAKE_COMPOSITE_CONCURRENCY,
            legacyBakeUploadConcurrency = STANDARD_LEGACY_BAKE_UPLOAD_CONCURRENCY,
            legacyBakeDecodeTargetPx = STANDARD_LEGACY_BAKE_DECODE_TARGET_PX,
            legacyBakeStrictDecodeBound = false,
            maxCompanionSessions = STANDARD_MAX_COMPANION_SESSIONS,
            maxActiveNeighborRegions = STANDARD_MAX_ACTIVE_NEIGHBOR_REGIONS,
            maxNeighborObjectsPerRegion = STANDARD_MAX_NEIGHBOR_OBJECTS_PER_REGION,
            soundStudioMaxDurationSec = DEFAULT_SOUND_STUDIO_MAX_DURATION_SEC,
        )

        val HIGH_END: DeviceTierDefaults = DeviceTierDefaults(
            tier = DeviceTier.HIGH_END,
            shadowDetail = SHADOW_DETAIL_DEFAULT,
            ssaoQualityKey = SSAO_MEDIUM_KEY,
            glowOn = GLOW_DEFAULT,
            dynamicSkyIbl = true,
            drawDistanceMeters = DEFAULT_DRAW_DISTANCE_METERS,
            maxDrawnObjects = DEFAULT_DRAWN_OBJECTS,
            vramBudgetMb = DEFAULT_VRAM_BUDGET_MB,
            maxTextureDimension = DEFAULT_MAX_TEXTURE_DIMENSION,
            lodFactor = DEFAULT_LOD_FACTOR,
            maxAvatarComplexity = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
            avatarPhysicsDetail = 1.0f,
            shadowResolutionScale = DEFAULT_SHADOW_RESOLUTION_SCALE,
            frameRateCapKey = FRAME_RATE_CAP_AUTO_KEY,
            predictiveTexturePreloading = true,
            keepWorldSceneInBackground = true,
            pbrMaterialsEnabled = true,
            crtEffectsEnabled = true,
            glassEffectsEnabled = true,
            cacheTotalLimitMb = AssetCacheManager.DEFAULT_TOTAL_CACHE_MB,
            recommendedGraphicsPresetKey = "high",
            chatLogMaxBytes = DEFAULT_CHAT_LOG_MAX_BYTES,
            maxChatEntries = DEFAULT_MAX_CHAT_ENTRIES,
            maxGroupChatEntriesPerSession = DEFAULT_MAX_GROUP_CHAT_ENTRIES_PER_SESSION,
            maxRetainedGroupChatSessions = DEFAULT_MAX_RETAINED_GROUP_CHAT_SESSIONS,
            maxRetainedConferenceChatSessions = DEFAULT_MAX_RETAINED_CONFERENCE_CHAT_SESSIONS,
            maxTotalGroupAndConferenceChatEntries = DEFAULT_MAX_TOTAL_GROUP_AND_CONFERENCE_CHAT_ENTRIES,
            serverDmInitialPrefetchThreads = HIGH_END_SERVER_DM_INITIAL_PREFETCH_THREADS,
            serverDmPageLimit = HIGH_END_SERVER_DM_PAGE_LIMIT,
            serverDmMaxRetainedPeers = HIGH_END_SERVER_DM_MAX_RETAINED_PEERS,
            serverDmMaxMessagesPerPeer = HIGH_END_SERVER_DM_MAX_MESSAGES_PER_PEER,
            serverDmMaxTotalMessages = HIGH_END_SERVER_DM_MAX_TOTAL_MESSAGES,
            inventoryAutoCrawlAllFolders = true,
            inventoryMaxLoadedItems = HIGH_END_INVENTORY_MAX_LOADED_ITEMS,
            inventoryMaxLoadedFolders = HIGH_END_INVENTORY_MAX_LOADED_FOLDERS,
            inventoryMaxKnownIds = HIGH_END_INVENTORY_MAX_KNOWN_IDS,
            maxFilamentLocalLights = DEFAULT_HIGH_END_FILAMENT_LOCAL_LIGHTS,
            maxGlesLocalLights = DEFAULT_HIGH_END_GLES_LOCAL_LIGHTS,
            maxParticles = DEFAULT_HIGH_END_MAX_PARTICLES,
            maxWeatherDrops = DEFAULT_HIGH_END_MAX_WEATHER_DROPS,
            mapBlocksCacheCap = 1024,
            mapItemsCacheCap = 256,
            taskInventoryCacheCap = 128,
            groupRosterCacheGroupsCap = HIGH_END_GROUP_ROSTER_CACHE_GROUPS_CAP,
            groupRosterMaxMembersPerGroup = HIGH_END_GROUP_ROSTER_MAX_MEMBERS_PER_GROUP,
            groupRosterInitialNameLookupCap = DEFAULT_GROUP_ROSTER_INITIAL_NAME_LOOKUP_CAP,
            groupSessionRosterGroupsCap = HIGH_END_GROUP_SESSION_ROSTER_GROUPS_CAP,
            groupSessionRosterMaxParticipantsPerGroup = HIGH_END_GROUP_SESSION_ROSTER_MAX_PARTICIPANTS_PER_GROUP,
            groupLandAccountingCacheGroupsCap = HIGH_END_GROUP_LAND_ACCOUNTING_CACHE_GROUPS_CAP,
            avatarGroupsCacheCap = HIGH_END_AVATAR_GROUPS_CACHE_CAP,
            experienceSummaryCacheCap = HIGH_END_EXPERIENCE_SUMMARY_CACHE_CAP,
            groupProfilesCacheCap = HIGH_END_GROUP_PROFILES_CACHE_CAP,
            groupTitlesCacheCap = HIGH_END_GROUP_TITLES_CACHE_CAP,
            groupNoticeSummariesCacheCap = HIGH_END_GROUP_NOTICE_SUMMARIES_CACHE_CAP,
            scriptRunningStatesCacheCap = HIGH_END_SCRIPT_RUNNING_STATES_CACHE_CAP,
            objectPropertiesCacheCap = DEFAULT_OBJECT_PROPERTIES_CACHE_CAP,
            objectOwnersCacheCap = DEFAULT_OBJECT_OWNERS_CACHE_CAP,
            groupOwnedObjectsCacheCap = DEFAULT_GROUP_OWNED_OBJECTS_CACHE_CAP,
            requestedObjectPropsCacheCap = DEFAULT_REQUESTED_OBJECT_PROPS_CACHE_CAP,
            landmarkAssetCacheCap = DEFAULT_LANDMARK_ASSET_CACHE_CAP,
            resolvedLandmarksCacheCap = DEFAULT_RESOLVED_LANDMARKS_CACHE_CAP,
            knownNamesCacheCap = DEFAULT_KNOWN_NAMES_CACHE_CAP,
            requestedNamesCacheCap = DEFAULT_REQUESTED_NAMES_CACHE_CAP,
            groupNamesCacheCap = DEFAULT_GROUP_NAMES_CACHE_CAP,
            requestedGroupNamesCacheCap = DEFAULT_REQUESTED_GROUP_NAMES_CACHE_CAP,
            displayNameCacheCap = DEFAULT_DISPLAY_NAME_CACHE_CAP,
            payPricesCacheCap = DEFAULT_PAY_PRICES_CACHE_CAP,
            seenOfflineImKeysCap = DEFAULT_SEEN_OFFLINE_IM_KEYS_CAP,
            confirmedMissingInventoryItemIdsCap = DEFAULT_CONFIRMED_MISSING_INVENTORY_ITEM_IDS_CAP,
            avatarAgeDaysCacheCap = DEFAULT_AVATAR_AGE_DAYS_CACHE_CAP,
            avatarAgeRequestedIdsCap = DEFAULT_AVATAR_AGE_REQUESTED_IDS_CAP,
            meanCollisionCooldownsCap = DEFAULT_MEAN_COLLISION_COOLDOWNS_CAP,
            lastFetchedMediaVersionCap = DEFAULT_LAST_FETCHED_MEDIA_VERSION_CAP,
            mediaFetchCooldownUntilCap = DEFAULT_MEDIA_FETCH_COOLDOWN_UNTIL_CAP,
            areaSearchPrefetchMaxRequests = 320,
            worldMapTileBitmapCacheEntries = DEFAULT_WORLD_MAP_TILE_BITMAP_CACHE_ENTRIES,
            worldMapRenderHalfSpan = DEFAULT_WORLD_MAP_RENDER_HALF_SPAN,
            maxWebViewProfiles = HIGH_END_MAX_WEBVIEW_PROFILES,
            maxTranslationModels = HIGH_END_MAX_TRANSLATION_MODELS,
            minFreeDiskForModelDownloadMb = HIGH_END_MIN_FREE_DISK_FOR_MODEL_DOWNLOAD_MB,
            maxLiveTranslators = HIGH_END_MAX_LIVE_TRANSLATORS,
            translationCacheMaxEntries = HIGH_END_TRANSLATION_CACHE_MAX_ENTRIES,
            maxTranslationMessageStates = DEFAULT_MAX_TRANSLATION_MESSAGE_STATES,
            allowHiRes2kSnapshot = true,
            panoramaFaceSizePx = DEFAULT_PANORAMA_FACE_SIZE_PX,
            panoramaOutputWidth = DEFAULT_PANORAMA_OUTPUT_WIDTH,
            panoramaOutputHeight = DEFAULT_PANORAMA_OUTPUT_HEIGHT,
            maxVideoPresetKey = DEFAULT_MAX_VIDEO_PRESET_KEY,
            videoMaxFps = DEFAULT_VIDEO_MAX_FPS,
            videoMaxDurationMs = HIGH_END_VIDEO_MAX_DURATION_MS,
            videoMaxTempFileBytes = HIGH_END_VIDEO_MAX_TEMP_FILE_BYTES,
            videoMinFreeDiskMb = DEFAULT_VIDEO_MIN_FREE_DISK_MB,
            maxMediaTextureDimension = HIGH_END_MAX_MEDIA_TEXTURE_DIMENSION,
            mediaFrameQueueMaxBytes = HIGH_END_MEDIA_FRAME_QUEUE_MAX_BYTES,
            mediaAutoPlayEnable = true,
            bugReportsMaxBytes = DEFAULT_BUG_REPORTS_MAX_BYTES,
            inboundShareBatchMaxBytes = DEFAULT_INBOUND_SHARE_BATCH_MAX_BYTES,
            bulkUploadMaxSpoolBytes = DEFAULT_BULK_UPLOAD_MAX_SPOOL_BYTES,
            bulkUploadMaxQueueItems = DEFAULT_BULK_UPLOAD_MAX_QUEUE_ITEMS,
            uploadMaxMeshBytes = DEFAULT_UPLOAD_MAX_MESH_BYTES,
            uploadMaxImageBytes = DEFAULT_UPLOAD_MAX_IMAGE_BYTES,
            uploadMaxAnimationBytes = DEFAULT_UPLOAD_MAX_ANIMATION_BYTES,
            uploadMaxSoundBytes = DEFAULT_UPLOAD_MAX_SOUND_BYTES,
            uploadMaxMaterialBytes = DEFAULT_UPLOAD_MAX_MATERIAL_BYTES,
            uploadMaxTextBytes = DEFAULT_UPLOAD_MAX_TEXT_BYTES,
            filamatCacheMaxBytes = DEFAULT_FILAMAT_CACHE_MAX_BYTES,
            outfitLookbookMaxBytes = DEFAULT_OUTFIT_LOOKBOOK_MAX_BYTES,
            outfitLookbookMaxFilesPerAccount = DEFAULT_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
            snapshotJournalMaxBytes = DEFAULT_SNAPSHOT_JOURNAL_MAX_BYTES,
            snapshotJournalMaxEntriesPerAccount = DEFAULT_SNAPSHOT_JOURNAL_MAX_ENTRIES_PER_ACCOUNT,
            lindenLedgerMaxRecordsPerAccount = DEFAULT_LINDEN_LEDGER_MAX_RECORDS_PER_ACCOUNT,
            lindenLedgerMaxBytes = DEFAULT_LINDEN_LEDGER_MAX_BYTES,
            notecardDraftMaxDraftsPerAccount = DEFAULT_NOTECARD_DRAFT_MAX_DRAFTS_PER_ACCOUNT,
            notecardDraftMaxBytes = DEFAULT_NOTECARD_DRAFT_MAX_BYTES,
            scriptRevisionMaxRevisionsPerScript = DEFAULT_SCRIPT_REVISION_MAX_REVISIONS_PER_SCRIPT,
            scriptRevisionMaxBytes = DEFAULT_SCRIPT_REVISION_MAX_BYTES,
            merchantReplyTemplateMaxBytes = DEFAULT_MERCHANT_REPLY_TEMPLATE_MAX_BYTES,
            incidentEvidenceLockerMaxDossiersPerAccount = DEFAULT_INCIDENT_EVIDENCE_LOCKER_MAX_DOSSIERS_PER_ACCOUNT,
            incidentEvidenceLockerMaxBytes = DEFAULT_INCIDENT_EVIDENCE_LOCKER_MAX_BYTES,
            explorationPassportMaxEntriesPerAccount = DEFAULT_EXPLORATION_PASSPORT_MAX_ENTRIES_PER_ACCOUNT,
            explorationPassportMaxBytes = DEFAULT_EXPLORATION_PASSPORT_MAX_BYTES,
            groupTitleRegionRulesMaxBytes = DEFAULT_GROUP_TITLE_REGION_RULES_MAX_BYTES,
            imInboxTriageMaxBookmarksPerAccount = DEFAULT_IM_INBOX_TRIAGE_MAX_BOOKMARKS_PER_ACCOUNT,
            imInboxTriageMaxBytes = DEFAULT_IM_INBOX_TRIAGE_MAX_BYTES,
            safPendingActionMaxBytes = DEFAULT_SAF_PENDING_ACTION_MAX_BYTES,
            offlineOutboxMaxCachedPeersPerAccount = DEFAULT_OFFLINE_OUTBOX_MAX_CACHED_PEERS_PER_ACCOUNT,
            offlineOutboxMaxBytes = DEFAULT_OFFLINE_OUTBOX_MAX_BYTES,
            offlineOutboxStagedBuildsMaxBytes = DEFAULT_OFFLINE_OUTBOX_STAGED_BUILDS_MAX_BYTES,
            offlineOutboxBuildsMaxBytes = HIGH_END_OFFLINE_OUTBOX_BUILDS_MAX_BYTES,
            offlineOutboxBuildsMinFreeDiskBytes = DEFAULT_OFFLINE_OUTBOX_BUILDS_MIN_FREE_DISK_BYTES,
            studioBuildSyncManifestMaxBytes = HIGH_END_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES,
            inventorySnapshotMaxBytesPerAccount = DEFAULT_INVENTORY_SNAPSHOT_MAX_BYTES_PER_ACCOUNT,
            inventorySnapshotMaxTotalBytes = DEFAULT_INVENTORY_SNAPSHOT_MAX_TOTAL_BYTES,
            inventorySnapshotMaxItemsPerAccount = DEFAULT_INVENTORY_SNAPSHOT_MAX_ITEMS_PER_ACCOUNT,
            chatLogGlobalMaxBytes = DEFAULT_CHAT_LOG_GLOBAL_MAX_BYTES,
            systemSearchIndexingEnabled = true,
            appSearchMaxLandmarks = HIGH_END_APPSEARCH_MAX_LANDMARKS,
            appSearchMaxFriends = HIGH_END_APPSEARCH_MAX_FRIENDS,
            chatAiNativeMlKitEnabled = true,
            chatAiMaxTrackedThreads = HIGH_END_CHAT_AI_MAX_TRACKED_THREADS,
            buildStudioMaxBackups = HIGH_END_BUILD_STUDIO_MAX_BACKUPS,
            buildStudioJournalMaxBytes = HIGH_END_BUILD_STUDIO_JOURNAL_MAX_BYTES,
            buildStudioJournalMaxEntries = HIGH_END_BUILD_STUDIO_JOURNAL_MAX_ENTRIES,
            buildStudioMaxTrackedUndoObjects = HIGH_END_BUILD_STUDIO_MAX_TRACKED_UNDO_OBJECTS,
            pfsReadLimits = HIGH_END_PFS_READ_LIMITS,
            oxpReadLimits = HIGH_END_OXP_READ_LIMITS,
            oxpExportMaxBytes = HIGH_END_OXP_EXPORT_MAX_BYTES,
            assetBatchConcurrency = HIGH_END_ASSET_BATCH_CONCURRENCY,
            metadataBatchConcurrency = HIGH_END_METADATA_BATCH_CONCURRENCY,
            oarReadLimits = HIGH_END_OAR_READ_LIMITS,
            iarReadLimits = HIGH_END_IAR_READ_LIMITS,
            localGridServerConfig = HIGH_END_LOCAL_GRID_SERVER_CONFIG,
            environmentAcousticsEnabled = true,
            maxBinauralAudioSources = HIGH_END_MAX_BINAURAL_AUDIO_SOURCES,
            voiceCaptionMaxStoredSegments = HIGH_END_VOICE_CAPTION_MAX_STORED_SEGMENTS,
            voiceCaptionRingBufferBytes = HIGH_END_VOICE_CAPTION_RING_BUFFER_BYTES,
            legacyBakeFetchConcurrency = HIGH_END_LEGACY_BAKE_FETCH_CONCURRENCY,
            legacyBakeCompositeConcurrency = HIGH_END_LEGACY_BAKE_COMPOSITE_CONCURRENCY,
            legacyBakeUploadConcurrency = HIGH_END_LEGACY_BAKE_UPLOAD_CONCURRENCY,
            legacyBakeDecodeTargetPx = HIGH_END_LEGACY_BAKE_DECODE_TARGET_PX,
            legacyBakeStrictDecodeBound = false,
            maxCompanionSessions = HIGH_END_MAX_COMPANION_SESSIONS,
            maxActiveNeighborRegions = HIGH_END_MAX_ACTIVE_NEIGHBOR_REGIONS,
            maxNeighborObjectsPerRegion = HIGH_END_MAX_NEIGHBOR_OBJECTS_PER_REGION,
            soundStudioMaxDurationSec = DEFAULT_SOUND_STUDIO_MAX_DURATION_SEC,
        )

        fun forTier(tier: DeviceTier): DeviceTierDefaults = when (tier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED
            DeviceTier.STANDARD -> STANDARD
            DeviceTier.HIGH_END -> HIGH_END
        }
    }
}

object DeviceTierThresholds {
    const val BYTES_PER_MIB: Long = 1024L * 1024L
    const val BYTES_PER_GIB: Long = 1024L * 1024L * 1024L
    const val CONSTRAINED_MAX_RAM_BYTES: Long = 4L * BYTES_PER_GIB
    const val CONSTRAINED_MAX_MEMORY_CLASS_MB: Int = 192
    const val CONSTRAINED_MAX_HEAP_BYTES: Long = 256L * BYTES_PER_MIB
    const val CONSTRAINED_MAX_GLES_MAJOR: Int = 2
    const val HIGH_END_MIN_RAM_BYTES: Long = 8L * BYTES_PER_GIB
    const val HIGH_END_MIN_MEDIA_PERFORMANCE_CLASS: Int = 33

    /**
     * Lowercase substrings identifying GPU drivers or software emulators known to exhibit Vulkan
     * swapchain stalls, missing extensions, or stability regressions in Auto mode.
     *
     * Kept separate from [WEAK_OR_SOFTWARE_GPU_TOKENS] so graphics performance tiering can classify
     * newer Vulkan-capable budget GPUs as [DeviceTier.CONSTRAINED] without forcing them off Vulkan
     * Auto mode.
     */
    val VULKAN_DRIVER_DENYLIST_TOKENS: List<String> = listOf(
        "swiftshader",
        "llvmpipe",
        "lavapipe",
        "android emulator",
        "goldfish",
        "ranchu",
        "powervr",
        "rogue",
        "ge8",
        "mali-t7",
        "mali-t8",
        "mali-g31",
        "mali-g51",
        "mali-g52",
        "mali-g71",
        "mali-g72",
        "adreno (tm) 3",
        "adreno (tm) 4",
        "adreno (tm) 5",
        "adreno (tm) 610",
        "adreno 3",
        "adreno 4",
        "adreno 5",
        "adreno 610",
    )

    /**
     * Lowercase tokens identifying weak/entry-level mobile GPUs and software renderers that should
     * classify into [DeviceTier.CONSTRAINED] regardless of 6 GiB or 8 GiB RAM.
     *
     * Evolves independently of [VULKAN_DRIVER_DENYLIST_TOKENS].
     */
    val WEAK_OR_SOFTWARE_GPU_TOKENS: List<String> = listOf(
        "swiftshader",
        "llvmpipe",
        "lavapipe",
        "android emulator",
        "goldfish",
        "ranchu",
        "powervr",
        "rogue",
        "ge8",
        "img bxm",
        "img bxe",
        "mali-t7",
        "mali-t8",
        "mali-g31",
        "mali-g51",
        "mali-g52",
        "mali-g57 mc1",
        "mali-g71",
        "mali-g72",
        "adreno (tm) 3",
        "adreno (tm) 4",
        "adreno (tm) 5",
        "adreno (tm) 610",
        "adreno (tm) 612",
        "adreno (tm) 613",
        "adreno (tm) 702",
        "adreno 3",
        "adreno 4",
        "adreno 5",
        "adreno 610",
        "adreno 612",
        "adreno 613",
        "adreno 702",
    )

    internal val WEAK_GPU_SERIES_PREFIX_TOKENS: Set<String> = setOf(
        "ge8",
        "mali-t7",
        "mali-t8",
        "adreno (tm) 3",
        "adreno (tm) 4",
        "adreno (tm) 5",
        "adreno 3",
        "adreno 4",
        "adreno 5",
    )
}

private val GPU_WHITESPACE_REGEX = Regex("\\s+")

private val FLAGSHIP_GPU_REGEXES: List<Regex> = listOf(
    // Qualcomm Adreno flagship classes: 640 (SD855), 650-699 (SD865/870/888/8cx),
    // 725 (SD7+ Gen 2), 730-799 (SD8 Gen 1/2/3), and 800-899 (SD8 Elite+).
    Regex("""(?<![a-z0-9])adreno (?:\(tm\) )?(?:640|6[5-9]\d|725|7[3-9]\d|8\d{2})(?![a-z0-9])"""),
    // ARM Mali / Immortalis flagship classes (excludes mid-range G57/G68/G610/G615).
    Regex("""(?<![a-z0-9])mali-g(?:76|77|78|710|715|720|925)(?![a-z0-9])"""),
    Regex("""(?<![a-z0-9])immortalis(?:-g\d+)?(?![a-z0-9])"""),
    // Samsung Xclipse flagship classes (9xx series; excludes mid-range 5xx).
    Regex("""(?<![a-z0-9])xclipse 9\d{2}(?![a-z0-9])"""),
    // Huawei Maleoon flagship classes (9xx series).
    Regex("""(?<![a-z0-9])maleoon 9\d{2}(?![a-z0-9])"""),
)

private fun normalizeGpuRenderer(gpuRenderer: String): String = gpuRenderer
    .trim()
    .lowercase(Locale.ROOT)
    .replace("(tm)", " (tm) ")
    .replace(GPU_WHITESPACE_REGEX, " ")
    .trim()

private fun containsGpuToken(
    normalized: String,
    token: String,
    allowDigitSuffix: Boolean,
): Boolean {
    var searchFrom = 0
    while (searchFrom <= normalized.length - token.length) {
        val start = normalized.indexOf(token, startIndex = searchFrom)
        if (start < 0) return false
        val end = start + token.length
        val leadingOk = start == 0 || !normalized[start - 1].isLetterOrDigit()
        val trailingOk = if (allowDigitSuffix) {
            end == normalized.length ||
                normalized[end].isDigit() ||
                !normalized[end].isLetterOrDigit()
        } else {
            end == normalized.length || !normalized[end].isLetterOrDigit()
        }
        if (leadingOk && trailingOk) return true
        searchFrom = start + 1
    }
    return false
}

private fun matchesAnyGpuToken(normalized: String, tokens: List<String>): Boolean = tokens.any { token ->
    containsGpuToken(
        normalized = normalized,
        token = token,
        allowDigitSuffix = token in DeviceTierThresholds.WEAK_GPU_SERIES_PREFIX_TOKENS,
    )
}

fun isWeakOrSoftwareGpuRenderer(gpuRenderer: String): Boolean {
    val normalized = normalizeGpuRenderer(gpuRenderer)
    if (normalized.isEmpty()) return false
    return matchesAnyGpuToken(normalized, DeviceTierThresholds.WEAK_OR_SOFTWARE_GPU_TOKENS)
}

/**
 * Returns true when any non-blank hardware identity field ([gpuRenderer], [deviceModel], or
 * [board]) matches a token in [DeviceTierThresholds.VULKAN_DRIVER_DENYLIST_TOKENS] after GPU
 * string normalization and alphanumeric word-boundary checks.
 *
 * Each field is normalized and matched independently so tokens cannot match across field
 * boundaries.
 */
fun isVulkanDriverDenylistedHardware(
    gpuRenderer: String,
    deviceModel: String = "",
    board: String = "",
): Boolean = listOf(gpuRenderer, deviceModel, board).any { field ->
    val normalized = normalizeGpuRenderer(field)
    normalized.isNotEmpty() && matchesAnyGpuToken(normalized, DeviceTierThresholds.VULKAN_DRIVER_DENYLIST_TOKENS)
}

/**
 * Returns true when [gpuRenderer] matches a verified flagship-capable mobile GPU class eligible
 * for [DeviceTier.HIGH_END] promotion alongside 8 GiB RAM.
 */
fun isFlagshipGpuRenderer(gpuRenderer: String): Boolean {
    val normalized = normalizeGpuRenderer(gpuRenderer)
    if (normalized.isEmpty()) return false
    return FLAGSHIP_GPU_REGEXES.any { regex -> regex.containsMatchIn(normalized) }
}

/**
 * Deterministic pure-JVM classifier mapping a [DeviceHardwareProfile] to a [DeviceTier].
 *
 * Precedence:
 * 1. Hard constrained signals (`isLowRamDevice`, positive `totalRamBytes <= 4 GiB`, positive
 *    `memoryClassMb <= 192`, positive `maxHeapBytes <= 256 MiB`, `glesMajor in 1..2`, or a
 *    `gpuRenderer` matching [DeviceTierThresholds.WEAK_OR_SOFTWARE_GPU_TOKENS]) always win so
 *    heap-capped, Android Go, 4 GiB, or weak/entry-level GPU devices never get promoted to higher tiers.
 * 2. High-end signals (`mediaPerformanceClass >= 33`, or `totalRamBytes >= 8 GiB` paired with a
 *    verified flagship GPU matching [isFlagshipGpuRenderer]) classify non-constrained devices as
 *    [DeviceTier.HIGH_END].
 * 3. Non-high-end devices with probed GLES telemetry (`glesMajor > 0`) and no Vulkan support
 *    (`!vulkanSupported`) classify as [DeviceTier.CONSTRAINED].
 * 4. Everything else (including unknown/zero metrics and 8 GiB non-flagship mid-range GPUs)
 *    classifies as [DeviceTier.STANDARD].
 */
fun classifyDeviceTier(profile: DeviceHardwareProfile): DeviceTier {
    val isConstrainedRam =
        profile.totalRamBytes in 1L..DeviceTierThresholds.CONSTRAINED_MAX_RAM_BYTES
    val isConstrainedMemoryClass =
        profile.memoryClassMb in 1..DeviceTierThresholds.CONSTRAINED_MAX_MEMORY_CLASS_MB
    val isConstrainedHeap =
        profile.maxHeapBytes in 1L..DeviceTierThresholds.CONSTRAINED_MAX_HEAP_BYTES
    val isConstrainedGles =
        profile.glesMajor in 1..DeviceTierThresholds.CONSTRAINED_MAX_GLES_MAJOR
    val isWeakGpu = isWeakOrSoftwareGpuRenderer(profile.gpuRenderer)
    if (
        profile.isLowRamDevice ||
        isConstrainedRam ||
        isConstrainedMemoryClass ||
        isConstrainedHeap ||
        isConstrainedGles ||
        isWeakGpu
    ) {
        return DeviceTier.CONSTRAINED
    }
    val isHighEndRam = profile.totalRamBytes >= DeviceTierThresholds.HIGH_END_MIN_RAM_BYTES
    val isHighEndPerformanceClass =
        profile.mediaPerformanceClass >= DeviceTierThresholds.HIGH_END_MIN_MEDIA_PERFORMANCE_CLASS
    if (isHighEndPerformanceClass || (isHighEndRam && isFlagshipGpuRenderer(profile.gpuRenderer))) {
        return DeviceTier.HIGH_END
    }
    val hasGlesTelemetry = profile.glesMajor > 0
    if (hasGlesTelemetry && !profile.vulkanSupported) {
        return DeviceTier.CONSTRAINED
    }
    return DeviceTier.STANDARD
}
