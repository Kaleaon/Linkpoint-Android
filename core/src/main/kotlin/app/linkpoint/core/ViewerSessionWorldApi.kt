package app.linkpoint.core

import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginEventNotification
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.*
import app.linkpoint.core.model.ParcelOverlayGrid
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.scene.FollowCamParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.core.tools.AoLocomotionState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

interface ViewerSessionWorldApi {
    val inForeground: StateFlow<Boolean>

    /** True while `AgentPause` is active because the app has been backgrounded past the debounce window. */
    val agentPaused: StateFlow<Boolean>

    /** Alias of [agentPaused] for callers observing background pause state. */
    val isAgentPaused: StateFlow<Boolean>

    /** True while Pocket 3D-Off mode is active, decoupling 3D throttle clamping from OS background state. */
    val pocketModeEnabled: StateFlow<Boolean>

    /** True while biometric-locked Guest Handoff Mode is active, blocking all session mutations. */
    val guestHandoffActive: StateFlow<Boolean>

    /** User-selected foreground simulator UDP bandwidth cap in kbps (`500..10000`). */
    val maxBandwidthKbps: StateFlow<Int>

    /** Latest measured EventQueueGet poll latency in milliseconds, or `null` when unmeasured. */
    val eventQueueLatencyMs: Long?
    val state: StateFlow<ConnectionState>

    /** Directory events subscribed for grid-level notifications (seeded at login and updated on add/remove). */
    val subscribedEventNotifications: StateFlow<List<LoginEventNotification>>

    /** True when the active grid included `event_notifications` in its login response. */
    val eventNotificationsSupported: StateFlow<Boolean>

    /** Per-session unread incoming 1-to-1 IM counts keyed by IM session UUID. */
    val unreadImCounts: StateFlow<Map<UUID, Int>>
    val nearby: StateFlow<List<NearbyAvatar>>
    val region: StateFlow<RegionInfo?>

    /** Active region restart countdown state derived from simulator `AlertMessage` notifications. */
    val regionRestartState: StateFlow<RegionRestartState?>
    val agentPosition: StateFlow<Vec3?>

    /** Learned object -> owner (or group, when group-owned) UUIDs from `ObjectPropertiesFamily` / scene updates. */
    val objectOwners: StateFlow<Map<UUID, UUID>>
    val teleportSession: StateFlow<TeleportSessionState?>

    /** Session-scoped Teleport Back / Forward navigation stack. */
    val teleportHistory: StateFlow<TeleportHistoryState>

    /** Session-level Auto-Pilot walk-to or Follow-Avatar state. */
    val autoPilot: StateFlow<AutoPilotState>

    /** Decoded `ScriptTeleportRequest` (`Low 195` / `llMapDestination`) map requests after mute filtering. */
    val scriptTeleportRequests: SharedFlow<ScriptTeleportRequestEvent>

    /**
     * Emits wrapped Second Life yaw radians (East-zero CCW) whenever session-driven avatar heading
     * changes occur (login/teleport/region-crossing `LookAt`, RLVa `@setrot`, or AutoPilot
     * steering and completion).
     */
    val forcedYawEvents: SharedFlow<Float>
    val rawMessages: SharedFlow<Received>
    val parcel: StateFlow<ParcelInfo?>

    /** Monotonically incremented each time an authoritative `ParcelProperties` event arrives from the simulator. */
    val parcelPropertiesRevision: StateFlow<Long>

    /** Assembled 64x64 (4m cell) region parcel overlay from inbound `ParcelOverlay` (Low 196) packets. */
    val parcelOverlay: StateFlow<ParcelOverlayGrid>
    val inspectedParcel: StateFlow<ParcelInfo?>
    val inspectedParcelPropertiesRevision: StateFlow<Long>
    val parcelOverlayVersion: StateFlow<Int>

    /** Pending LSL llRequestPermissions prompts (ScriptQuestion Low 188). */
    val scriptPermissions: StateFlow<List<ScriptPermissionPrompt>>

    /** Bounded, region-scoped transcript and command history for the Region Debug Console (`SimConsoleAsync` / `SimConsole`). */
    val regionDebugConsoleState: StateFlow<RegionDebugConsoleState>

    /** Pending Second Life Experience permission requests (UDP `ScriptQuestion` with `Experience.ExperienceID`). */
    val experiencePermissions: StateFlow<List<ExperiencePermissionPrompt>>

    /**
     * Resident's allowed and blocked Second Life Experiences, synced lazily via `AgentExperiences`
     * and enriched through the shared session-scoped `GetExperienceInfo` metadata cache.
     */
    val agentExperiences: StateFlow<AgentExperiencesState>

    /**
     * Parcel-level Allowed and Blocked Second Life Experiences, synced via
     * `ParcelAccessListRequest`/`Reply` (`AL_ALLOW_EXPERIENCE` / `AL_BLOCK_EXPERIENCE`) and
     * enriched through the shared session-scoped `GetExperienceInfo` metadata cache.
     */
    val parcelExperiences: StateFlow<ParcelExperiencesState>

    /**
     * Region/estate-level Key (`trusted`), Allowed, and Blocked Second Life Experiences,
     * synced via the `RegionExperiences` capability and enriched through the shared
     * session-scoped `GetExperienceInfo` metadata cache.
     */
    val regionExperiences: StateFlow<RegionExperiencesState>

    /**
     * Per-group Second Life Experiences owned by a group, synced lazily via the
     * `GroupExperiences` capability and enriched through the shared session-scoped
     * `GetExperienceInfo` metadata cache.
     */
    val groupExperiences: StateFlow<Map<UUID, GroupExperiencesState>>

    /** Aurora-style Do Not Disturb mode: suppresses non-caution popup banners while still queuing into the Notification Center. */
    val doNotDisturb: StateFlow<Boolean>
    val alwaysRun: StateFlow<Boolean>
    val isSeated: StateFlow<Boolean>

    /** True when the avatar is sitting on the ground (unparented with a ground-sit animation or pending ground sit). */
    val isGroundSitting: StateFlow<Boolean>

    /** Active sit camera offsets and mouselook flag from the latest approved `AvatarSitResponse`, or null when standing. */
    val sitCamera: StateFlow<SitCameraConfig?>

    /** Active scripted follow-camera parameter snapshot from `SetFollowCamProperties`, or null when inactive. */
    val followCam: StateFlow<FollowCamParams?>

    /** Active simulator camera collide plane `(nx, ny, nz, d)` from `CameraConstraint`, or null when unconstrained. */
    val cameraConstraintPlane: StateFlow<Vec4?>

    /** Authoritative avatar flight state reconciled with simulator `AvatarAnimation` packets. */
    val isFlying: StateFlow<Boolean>

    /** Advisory flag from the current parcel's `ParcelFlags.ALLOW_FLY` bit (`true` when unknown or allowed). */
    val parcelAllowsFly: StateFlow<Boolean>
    val parcelAllowsDamage: StateFlow<Boolean>
    val combatLog: StateFlow<List<CombatLogEntry>>
    val healthDrops: SharedFlow<HealthDropEvent>
    val regionCombatSettings: StateFlow<RegionCombatSettings>

    /** Live avatar locomotion snapshot (Walk/Run/Fly/Hover/Sit/Crouch/Turn) used by the client-side AO. */
    val locomotion: StateFlow<AoLocomotionState>

    /** Simulator-reported object metadata (`ObjectProperties` / `ObjectPropertiesFamily`), keyed by full UUID. */
    val objectProperties: StateFlow<Map<UUID, ObjectPropertiesInfo>>
    val parcelAllowedList: StateFlow<List<ParcelAccessEntry>>
    val parcelBannedList: StateFlow<List<ParcelAccessEntry>>
    val parcelObjectOwners: StateFlow<List<ParcelObjectOwner>>

    /** Local IDs of objects currently highlighted via `ParcelSelectObjects` / `ForceObjectSelect`. */
    val parcelHighlightedLocalIds: StateFlow<Set<Long>>

    /** Active About Land parcel object highlight metadata, or `null` when no highlight is active. */
    val parcelObjectHighlight: StateFlow<ParcelObjectHighlightState?>

    /** Reactive My Land overview state (personal parcels, tier allowance, and active group contributions). */
    val landHoldings: StateFlow<LandHoldingsState>

    /** Resident land tier allowance totals parsed from `MoneyBalanceReply` (`SquareMetersCredit` / `SquareMetersCommitted`). */
    val landTier: StateFlow<LandTierSummary>

    /** Contents of in-world objects (Task Inventory) fetched via `RequestTaskInventory` -> `ReplyTaskInventory` Xfer. */
    val taskInventories: StateFlow<Map<UUID, List<TaskInventoryItem>>>
    val estateCovenant: StateFlow<EstateCovenantInfo?>

    /** Reactive estate access lists (`setaccess`, `setmanagers`, `setallowedgroups`, `setbanned`). */
    val estateAccess: StateFlow<EstateAccessState>

    /** Reactive estate-level settings from incoming `estateupdateinfo` replies. */
    val estateSettings: StateFlow<EstateSettingsState>

    /** Reactive region Telehub state from incoming `TelehubInfo` (`Low 10`) replies. */
    val telehubState: StateFlow<TelehubState>

    /** Reactive Pathfinding capability availability, navmesh status, linksets, terrain walkability, and characters. */
    val pathfindingState: StateFlow<PathfindingState>

    /** Accumulated estate Top Scripts / Top Colliders report from `LandStatReply` (`Low 422`). */
    val landStatReport: StateFlow<LandStatReportState>

    /** Grid-advertised HTTP map tile server base URL from login (`map-server-url`), or null when none. */
    val mapServerUrl: StateFlow<String?>

    /** Monotonic terrain version updated whenever `LayerData` heightmap patches arrive or reset. */
    val terrainVersion: StateFlow<Int>

    /** The region's sky/water settings, or the built-in default until the region answers (W-6). */
    val environment: StateFlow<RegionEnvironment>

    /** The selected environment slot (REGION by default; LOCAL while a fixed sky is installed). */
    val environmentSelection: StateFlow<EnvironmentSelection>

    /** The settings asset the installed fixed sky came from, if any — the shell compares it against the known skies for the menu check-marks. */
    val fixedSkyAssetId: StateFlow<UUID?>

    /** The simulator's time from the last SimulatorViewerTimeMessage, or null before the first one. */
    val viewerTime: StateFlow<ViewerTime?>

    /** Live simulator and UDP circuit telemetry, throttled to at most 1 Hz to protect 3D frame pacing. */
    val simTelemetry: StateFlow<SimTelemetry>
    val capabilities: StateFlow<Map<String, String>>

    /**
     * `true` once the current region's capabilities have settled (either resolved and published
     * with pending group rejoins replayed, reused from existing caps, or skipped for a blank seed).
     * Resets to `false` on [connect], simulator transitions, and [teardown].
     */
    val capabilitiesSettled: StateFlow<Boolean>

    /** True while [teardown] is actively resetting session state before transitioning to [ConnectionState.DISCONNECTED]. */
    val isTearingDown: Boolean
    val sessionId: UUID
    val currentSessionId: UUID?

    /**
     * High-water marks and restored notice IDs published right before [connect] emits restored
     * reconnect snapshot flows, cleared on explicit logout, non-matching login, or teardown reset.
     */
    val reconnectRestoreWatermark: StateFlow<ReconnectRestoreWatermark>

    /**
     * Agent ID retained from the last established session while auto-reconnect continuity state
     * is active, or `null` once cleared on logout, kick, or reconnect exhaustion.
     */
    val retainedReconnectAgentId: UUID?
    val selfId: UUID?
    val selfName: String?
    val currentCircuit: Circuit?

    /** Epoch second when the current session logged in, or null when disconnected. */
    val loginTimestampSec: Long?

    /** True when the most recent session disconnect was triggered by a simulator `KickUser` packet. */
    val lastDisconnectWasKick: Boolean

    /** Unknown GenericStreamingMessage methods seen so far, each recorded once. */
    val unknownStreamingMethodsSeen: Set<Int>
    val hoverSyncRegionGeneration: StateFlow<Long>

    /** True when the connected simulator advertised the `ModifyRegion` capability for PBR terrain materials. */
    val hasModifyRegionCapability: Boolean

    /** Active outgoing LookAt privacy policy (`dontSendLookAtToOthers`, `dontSendAnyLookAt`). */
    val lookAtPrivacyPolicy: StateFlow<LookAtPrivacyPolicy>

    /** Bounded, expiration-pruned list of active incoming `EffectLookAt` targets per source avatar. */
    val lookAtTargets: StateFlow<List<LookAtTargetState>>

    /** Suppress outgoing `EffectPointAt` selection target hints (`PrivatePointAtTarget`). */
    val privatePointAtTarget: StateFlow<Boolean>

    /** Bounded, expiration-pruned list of active incoming and local `EffectPointAt` targets per source avatar. */
    val pointAtTargets: StateFlow<List<PointAtTargetState>>

    /** The way the avatar faces, in radians (0 faces east); the audio listener faces the same way. */
    val bodyYawRadians: Float

    /**
     * Throttled north-up integer compass heading (`0..359`, `0` = North, `90` = East), updated
     * only when the rounded degree changes and at most once per 100 ms.
     */
    val headingDegrees: StateFlow<Int?>

    /** Proactive region-border guard snapshot tracking edge proximity, double-edge corners, and void boundaries. */
    val regionBorderGuard: StateFlow<RegionBorderGuardState>

    /** Monotonic counter incremented whenever a region crossing handoff fails (`SessionNoticeReason.RegionCrossingFailed`). */
    val regionCrossingFailureCount: StateFlow<Long>

    /** Current configured foreground draw distance in meters (unclamped by background pause). */
    val configuredDrawDistanceMeters: Float
    val isMouselookActive: Boolean
    fun applyDeviceTier(newTier: DeviceTier, syncLocalMeshBudget: Boolean = true)

    /** Update whether Battery Saver is active so neighbor world storage caps scale immediately. */
    fun setBatterySaverEnabled(enabled: Boolean)

    /** Returns the active simulator console capability advertised by the current region. */
    fun activeSimConsoleCapability(): RegionDebugConsoleCapability

    /** True when the current region advertises `SimConsoleAsync` or legacy `SimConsole`. */
    fun hasSimConsoleCapability(): Boolean

    /** Sends a simulator console command via `SimConsoleAsync` (falling back to synchronous `SimConsole`). */
    suspend fun sendRegionDebugConsoleCommand(command: String): Boolean

    /** Clears the Region Debug Console transcript while preserving command history and region context. */
    fun clearRegionDebugConsole()
    fun trimNavigationCaches(tier: MemoryTrimTier)
    fun setFixedEnvironment(sky: Sky, water: Water, sourceAssetId: UUID? = null)
    fun clearFixedEnvironment(): Boolean
    suspend fun switchToActiveCallResult(): app.linkpoint.core.voice.VoiceActionResult

    /** Switch back to the active/recent multiagent call if one exists. */
    suspend fun switchToActiveCall(): Boolean
    suspend fun connect(result: LoginResult, grid: Grid? = null, isAutoReconnect: Boolean = false)
    fun startTeleportSession(
        destination: String,
        presentationMode: TeleportPresentationMode = TeleportPresentationMode.BANNER_REMOTE,
    ): TeleportSessionState
    fun updateTeleportProgress(
        phase: TeleportPhase,
        stepPercent: Int,
        statusText: String,
        regionName: String? = null,
        requireActive: Boolean = false,
    )
    fun failTeleportSession(
        reason: String,
        attemptId: Long? = null,
        reasonCode: String? = null,
    )
    fun completeTeleportSession(regionName: String? = null)
    fun cancelTeleportAutoRetry()
    fun cancelTeleportSession()
    fun retryTeleport()

    /**
     * Rebinds the active root and child UDP [Circuit] sockets in place after a mobile network
     * handover (e.g. Wi-Fi <-> cellular) or transient signal drop without wiping [scene],
     * [heightmap], or [chat]. Re-sends `UseCircuitCode`, `AgentUpdate`, and `StartPingCheck`
     * across active circuits and restarts supervised region capabilities.
     */
    suspend fun rebindActiveTransport(): Boolean

    /**
     * Submits a transport recovery request to the single-owner [TransportRecoveryCoordinator].
     * Concurrent handover, watchdog, and manual triggers are serialized and coalesced onto a
     * session-owned coroutine worker so cancelling a caller (e.g. a debounced network handover
     * or Doze-exit probe) never strands the session in [ConnectionState.RECONNECTING].
     */
    suspend fun requestTransportRecovery(trigger: TransportRecoveryTrigger)
    fun requestTeleport(toId: UUID, message: String = "Could you send me a teleport?")
    fun setHomeHere(): Boolean
    fun requestNames(wanted: List<UUID>)
    fun canManageParcel(parcel: ParcelInfo? = this.parcel.value): Boolean

    /**
     * Returns true when the current agent is allowed to terraform [parcel] in [region].
     * Blocks edits when [RegionInfo.blockTerraform] is true and permits edits when
     * [canManageParcel] or [ParcelFlags.ALLOW_TERRAFORM] is true.
     */
    fun canTerraformCurrentParcel(
        parcel: ParcelInfo? = this.parcel.value,
        region: RegionInfo? = this.region.value,
    ): Boolean

    /**
     * Returns true when the current agent is an estate manager or region owner in [region],
     * matching `VoiceModeration.canManageEstate`.
     */
    fun canManageEstate(region: RegionInfo? = this.region.value): Boolean

    /**
     * Returns true when the current agent is authorized to freeze, unfreeze, eject, or
     * eject-and-ban residents on [parcel] (parcel owner, estate owner, estate manager,
     * or owning-group member with `GP_LAND_ADMIN`).
     */
    fun canModerateParcelAvatars(
        parcel: ParcelInfo? = this.parcel.value,
        region: RegionInfo? = this.region.value,
    ): Boolean
    fun canSetParcelSale(parcel: ParcelInfo? = this.parcel.value): Boolean
    fun canReleaseParcel(parcel: ParcelInfo? = this.parcel.value): Boolean
    fun canDivideOrJoinParcel(parcel: ParcelInfo? = this.parcel.value): Boolean
    fun updateParcelProperties(
        name: String,
        description: String,
        musicUrl: String,
        mediaUrl: String,
        parcelFlags: Long,
        salePrice: Int = this.parcel.value?.salePrice ?: 0,
        passPrice: Int = this.parcel.value?.passPrice ?: 0,
        passHours: Float = this.parcel.value?.passHours ?: 0f,
        updateFlags: Long = ParcelUpdateFlags.GENERAL or ParcelUpdateFlags.OPTIONS_FLAGS,
        userLocation: Vec3 = this.parcel.value?.userLocation ?: Vec3.ZERO,
        userLookAt: Vec3 = this.parcel.value?.userLookAt ?: Vec3(1f, 0f, 0f),
        landingType: Int = this.parcel.value?.landingType ?: 0,
        authBuyerId: UUID = this.parcel.value?.authBuyerId ?: Messages.NULL_UUID,
        obscureMusic: Boolean = this.parcel.value?.obscureMusic ?: false,
        obscureMedia: Boolean = this.parcel.value?.obscureMedia ?: false,
        mediaId: UUID = this.parcel.value?.media?.mediaId ?: Messages.NULL_UUID,
        mediaAutoScale: Boolean = this.parcel.value?.media?.autoScale ?: true,
        mediaType: String = this.parcel.value?.media?.type ?: "",
        mediaDescription: String = this.parcel.value?.media?.description ?: "",
        mediaWidth: Int = this.parcel.value?.media?.width ?: 0,
        mediaHeight: Int = this.parcel.value?.media?.height ?: 0,
        mediaLoop: Boolean = this.parcel.value?.media?.loop ?: false,
        category: Int = this.parcel.value?.category ?: 0,
        snapshotId: UUID = this.parcel.value?.snapshotId ?: Messages.NULL_UUID,
        seeAvatars: Boolean = this.parcel.value?.seeAvatars ?: true,
        anyAvSounds: Boolean = this.parcel.value?.anyAvSounds ?: true,
        groupAvSounds: Boolean = this.parcel.value?.groupAvSounds ?: true,
    ): Boolean
    fun setParcelForSale(forSale: Boolean, salePrice: Int, authBuyerId: UUID? = null): Boolean
    fun requestParcelAccessLists()
    fun updateParcelAccessList(isBanList: Boolean, entries: List<ParcelAccessEntry>): Boolean
    fun requestParcelExperienceLists()
    fun updateParcelExperienceList(blocked: Boolean, experienceIds: List<UUID>): Boolean
    fun returnParcelObjects(returnType: Long, ownerIds: List<UUID> = emptyList()): Boolean
    fun selectParcelObjects(
        returnType: Long,
        ownerIds: List<UUID> = emptyList(),
        label: String = "",
        primCount: Int? = null,
    ): Boolean
    fun clearParcelObjectHighlight()
    fun requestParcelObjectOwners()
    fun requestParcelDwell()
    fun setParcelAutoReturn(minutes: Int): Boolean

    /** Unit forward look direction derived from the avatar's current body yaw. */
    fun currentAvatarLookAt(): Vec3
    fun terraformLand(
        action: TerraformAction,
        brushSize: Int = 1,
        seconds: Float = 0.25f,
        radiusMeters: Float = 4f,
        target: Vec3? = null,
        height: Float? = null,
    ): Boolean

    /**
     * Apply a terraform [action] across a selected land rectangle [bounds] (`ModifyLand`, Low 124).
     * Clamps coordinates to the active region bounds, validates non-inverted finite coordinates,
     * and gates on RLVa, [canTerraformCurrentParcel], and an active simulator connection.
     */
    fun terraformLandSelection(
        action: TerraformAction,
        bounds: ParcelSelectionBounds,
        brushSize: Int = 1,
        seconds: Float = 0.25f,
        height: Float? = null,
        parcel: ParcelInfo? = null,
    ): Boolean

    /** Request the simulator to undo the agent's last terrain brush stroke (`UndoLand`, Low 77). */
    fun undoTerraform()
    fun sitOn(targetId: UUID, offset: Vec3 = Vec3.ZERO): Boolean

    /** Request to sit on the ground. Respects RLVa `@sit=n`, `@sitground=n`, and `@unsit=n` while seated. */
    fun sitOnGround(): Boolean
    fun standUp(): Boolean
    fun ensureNamesRequested(ids: List<UUID>)
    fun knownObjectOwnerName(objectId: UUID, fallbackOwnerId: UUID? = null): String?
    fun takeCopyObject(localId: Long): Boolean
    fun returnObject(localId: Long): Boolean
    fun inspectObject(localId: Long)
    suspend fun buyObjectAsync(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        objectName: String = "",
        objectId: UUID? = null,
    ): BuyObjectResult
    fun removeAllClothesResult(): OutfitActionResult
    fun updateMemberRoles(
        groupId: UUID,
        memberId: UUID,
        addRoleIds: Set<UUID>,
        removeRoleIds: Set<UUID>,
        ownerRoleId: UUID = Messages.NULL_UUID,
        targetIsOwner: Boolean = false,
    ): Boolean
    fun updateMembersRoles(
        groupId: UUID,
        memberIds: List<UUID>,
        addRoleIds: Set<UUID>,
        removeRoleIds: Set<UUID>,
        ownerRoleId: UUID = Messages.NULL_UUID,
        protectedOwnerIds: Set<UUID> = emptySet(),
    ): app.linkpoint.core.group.GroupAdminController.BatchRoleUpdateResult

    /** Request personal owned parcels (`PlacesQuery`, Low 29 with `DFQ_AGENT_OWNED = 0x08`) and refresh `MoneyBalanceRequest`. */
    fun requestMyLand(): UUID

    /** Record an offline or UI-layer dispatch error on the personal holdings state. */
    fun recordMyLandError(message: String)
    fun dropSceneObject(localId: Long): Boolean
    fun recordUserActivity()
    fun answerScriptPermission(prompt: ScriptPermissionPrompt, grant: Boolean)
    fun ignoreScriptPermission(prompt: ScriptPermissionPrompt)
    suspend fun answerExperiencePermission(
        prompt: ExperiencePermissionPrompt,
        decision: ExperiencePermissionDecision,
    ): Result<Unit>
    suspend fun refreshAgentExperiences(force: Boolean = false): Result<Unit>
    suspend fun updateAgentExperience(
        experienceId: UUID,
        action: AgentExperienceAction,
    ): Result<Unit>
    suspend fun requestExperienceSummary(experienceId: UUID): ExperienceSummary?
    suspend fun refreshRegionExperiences(force: Boolean = false): Result<Unit>
    suspend fun refreshGroupExperiences(groupId: UUID, force: Boolean = false): Result<Unit>
    suspend fun updateRegionExperiences(
        keyIds: List<UUID>,
        allowedIds: List<UUID>,
        blockedIds: List<UUID>,
    ): Result<Unit>
    suspend fun findExperiencesByName(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): Result<List<ExperienceSummary>>
    suspend fun fetchCreatorExperiences(): Result<List<ExperienceSummary>>

    /** Run full one-tap avatar recovery: stop animations, revoke permissions, reset skeleton, refresh attachments, and rebake. */
    fun fullAvatarReset(onResetSkeleton: () -> Unit = {}): AvatarHealthActionResult

    /** Run Character Test avatar reset: replace Current Outfit Folder with a clean Library starter avatar, reset skeleton, and rebake. */
    suspend fun runCharacterTest(
        gender: CharacterTestGender,
        saveBackup: Boolean = true,
        onResetSkeleton: () -> Unit = {},
    ): AvatarHealthActionResult
    fun setDoNotDisturb(enabled: Boolean)
    fun markWebLinkOpened(id: String)
    fun scriptPermissionRefId(prompt: ScriptPermissionPrompt): String
    fun experiencePermissionRefId(prompt: ExperiencePermissionPrompt): String
    fun setAlwaysRun(enabled: Boolean)
    suspend fun saveSettingsAsset(
        name: String,
        settingsXml: String,
        targetFolderId: UUID? = null,
    ): UploadedAssetResult
    fun setPreviewDayCycle(
        dayCycle: Map<String, Any?>,
        dayLength: Double = 14400.0,
        scrubFraction: Double = 0.5,
        dayOffset: Double = 0.0,
        trackAltitudes: List<Double> = RegionEnvironment.DEFAULT_TRACK_ALTITUDES,
        previewTrack: Int = 1,
    )
    suspend fun applyEnvironmentToGrid(
        sky: Sky,
        water: Water,
        parcelLocalId: Int? = null,
        dayLength: Double = 14400.0,
        dayCycleOverride: Map<String, Any?>? = null,
        dayOffset: Double = 0.0,
        trackAltitudes: List<Double> = RegionEnvironment.DEFAULT_TRACK_ALTITUDES,
    ): Boolean
    suspend fun applySettingsAssetLocally(assetId: UUID): ParsedEnvironmentSettings?
    suspend fun applySettingsAssetToGrid(
        assetId: UUID,
        parcelLocalId: Int? = null,
    ): ParsedEnvironmentSettings?
    suspend fun resetEnvironmentOnGrid(parcelLocalId: Int? = null): Boolean
    suspend fun resolveParcelIdForLandResources(parcel: ParcelInfo? = this.parcel.value): UUID?
    suspend fun requestLandResources(parcelId: UUID): CapabilityResourceResult<LandResourcesReport>
    suspend fun requestCurrentParcelLandResources(): CapabilityResourceResult<LandResourcesReport>
    suspend fun fetchAssetText(assetId: UUID, assetType: Int): String
    suspend fun fetchRawTextureBytesForExport(textureId: UUID): ByteArray?
    suspend fun fetchRawMeshBytesForExport(meshId: UUID): ByteArray?
    suspend fun fetchRawAssetBytesForExport(assetId: UUID, assetType: Int): ByteArray?
    suspend fun fetchTaskAssetBytes(
        taskId: UUID,
        itemId: UUID,
        assetType: Int = 10,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): ByteArray
    suspend fun fetchTaskAssetText(
        taskId: UUID,
        itemId: UUID,
        assetType: Int = 10,
        ownerId: UUID? = null,
        assetId: UUID? = null,
    ): String
    suspend fun resolveRemoteParcelId(
        localX: Float,
        localY: Float,
        localZ: Float,
        regionId: UUID? = null,
        regionHandle: Long? = null,
    ): UUID?
    suspend fun requestParcelInfo(parcelId: UUID): ParcelDirectoryInfo?
    suspend fun teleportToParcel(parcelId: UUID): Boolean
    suspend fun teleportToParcel(parcel: GroupParcelInfo): Boolean
    suspend fun requestEventInfo(eventId: Long): EventDirectoryInfo?
    fun subscribeEventNotification(
        eventId: Long,
        eventName: String = "",
        eventDateUtc: Long = 0L,
        eventDate: String = "",
    ): Boolean
    fun unsubscribeEventNotification(eventId: Long): Boolean
    fun createLandmarkForEvent(
        eventId: Long,
        name: String,
        targetFolderId: UUID? = null,
    ): Boolean
    suspend fun resolveRegionNameByGridCoords(gridX: Int, gridY: Int, timeoutMs: Long = 3_000L): String?

    /**
     * Immediately publish any coalesced World Map state (`mapBlocks`, `mapItems`).
     * Invoked automatically on the coalescing window; also callable from deterministic unit tests.
     */
    fun flushPendingMapState()
    suspend fun requestAvatarNotes(avatarId: UUID): String?
    fun updateAvatarNotes(avatarId: UUID, notes: String)
    fun requestEstateCovenant()
    fun requestLandStat(
        reportType: LandStatReportType,
        requestFlags: Long = LandStatRequestFlags.NONE,
        filter: String = "",
        parcelLocalId: Int = 0,
    )
    fun returnLandStatTask(
        taskId: UUID,
        taskLocalId: Long = 0L,
        parcelLocalId: Int = this.parcel.value?.localId ?: 0,
    ): Boolean
    fun sendEstateOwnerMessage(method: String, params: List<String> = emptyList())
    fun freezeParcelUser(targetId: UUID, unfreeze: Boolean = false): Boolean
    fun ejectParcelUser(targetId: UUID, banFromParcel: Boolean = false): Boolean
    fun requestRegionInfo()
    fun requestEstateInfo()

    /** Request live `TelehubInfo` (`Low 10`) status via `EstateOwnerMessage("telehub", ["info ui"])`. */
    fun requestTelehubInfo()

    /** Connect an in-world object as the region's Telehub via `EstateOwnerMessage("telehub", ["connect", objectId])`. */
    fun connectTelehub(objectId: UUID)

    /** Disconnect the region's active Telehub via `EstateOwnerMessage("telehub", ["delete"])`. */
    fun disconnectTelehub()

    /** Add a Telehub spawnpoint from an in-world object via `EstateOwnerMessage("telehub", ["spawnpoint add", objectId])`. */
    fun addTelehubSpawnPoint(objectId: UUID)

    /** Remove a Telehub spawnpoint by 0-based index via `EstateOwnerMessage("telehub", ["spawnpoint remove", index])`. */
    fun removeTelehubSpawnPoint(index: Int)
    fun updateEstateAccess(flags: Int, targetId: UUID)
    fun setRegionInfo(
        blockTerraform: Boolean,
        blockFly: Boolean,
        allowDamage: Boolean,
        allowLandResell: Boolean,
        agentLimit: Int,
        objectBonus: Float,
        simAccess: Int,
        restrictPushObject: Boolean,
        allowParcelChanges: Boolean,
        allowEnvironmentOverride: Boolean? = null,
    )
    suspend fun setRegionAllowEnvironmentOverride(allow: Boolean): Boolean
    fun setRegionDebug(
        disableScripts: Boolean,
        disableCollisions: Boolean,
        disablePhysics: Boolean,
    )
    suspend fun requestRegionCombatSettings()
    suspend fun updateRegionCombatSettings(settings: RegionCombatSettings): Boolean
    fun setTerrainDetailTextures(textureIds: List<UUID>)
    fun setTerrainElevationRanges(
        startHeights: FloatArray,
        heightRanges: FloatArray,
    )
    fun commitTerrainTextures()
    fun hasModifyRegionCapability(): Boolean
    fun setRegionTerrainTextures(textureIds: List<UUID>)
    fun setRegionTerrainHeights(startHeights: FloatArray, heightRanges: FloatArray)
    fun commitRegionTerrainTextures()
    fun applyRegionTerrainTexturesAndHeights(
        textureIds: List<UUID>,
        startHeights: FloatArray,
        heightRanges: FloatArray,
    )
    fun setRegionTerrain(waterHeight: Float, terrainRaiseLimit: Float, terrainLowerLimit: Float)
    suspend fun downloadRawTerrain(filename: String, onProgress: (Float) -> Unit = {}): Result<ByteArray>
    fun returnEstateObjects(
        targetId: UUID,
        scriptedOnly: Boolean = false,
        othersLandOnly: Boolean = false,
        allEstateRegions: Boolean = false,
    )

    /** Kick a resident from the estate via `kickuser`. */
    fun kickEstateUser(targetId: UUID)

    /** Teleport a single resident home via `teleporthomeuser`. */
    fun teleportHomeUser(targetId: UUID)

    /** Teleport all residents in the estate home via `teleporthomeallusers`. */
    fun teleportHomeAllUsers()
    fun changeEstateCovenant(assetId: UUID)

    /** Send an estate-wide instant message to residents across all regions in the estate. */
    fun sendEstateMessage(senderName: String, message: String)
    suspend fun updateEstateInfo(
        estateName: String,
        estateFlags: Long,
        sunHour: Float = this.estateSettings.value.sunHour,
        invoice: UUID = UUID.randomUUID(),
    ): Boolean

    /** Refreshes Pathfinding agent state, navmesh status, region linksets, terrain walkability, and characters. */
    suspend fun refreshPathfinding(): Result<PathfindingState>

    /** Queries `AgentState` to update `can_modify_navmesh` permission. */
    suspend fun fetchPathfindingAgentState(): Boolean

    /** Fetches `ObjectNavMeshProperties` for a single object UUID. */
    suspend fun fetchObjectPathfindingProperties(objectId: UUID): PathfindingLinkset?

    /** Updates a linkset's Pathfinding type and optional walkability percentages via `PUT ObjectNavMeshProperties`. */
    suspend fun updatePathfindingLinkset(
        objectId: UUID,
        useType: PathfindingLinksetUseType,
        walkability: PathfindingWalkability? = null,
    ): Result<Unit>

    /** Updates region terrain walkability percentages via `PUT TerrainNavMeshProperties`. */
    suspend fun updateTerrainWalkability(walkability: PathfindingWalkability): Result<Unit>

    /** Clears cached Pathfinding state (invoked on region change or disconnect). */
    fun resetPathfindingState()
    suspend fun preflightLandPurchase(
        billableArea: Int,
        currencyBuy: Int = 0,
        language: String = "en",
        grid: app.linkpoint.core.login.Grid? = null,
    ): LandPreflightState
    fun buyCurrentParcel(
        buyForGroup: Boolean = false,
        groupId: UUID? = null,
        covenantLoaded: Boolean = false,
        covenantAccepted: Boolean = false,
        preflightState: LandPreflightState = LandPreflightState.NotApplicable,
        tierIncreaseAccepted: Boolean = false,
    ): ParcelPurchaseSubmissionResult
    fun buyParcelPass(): ParcelPurchaseSubmissionResult
    fun reclaimCurrentParcel()
    fun abandonCurrentParcel(): Boolean
    fun requestParcelProperties(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
        snapSelection: Boolean = false,
        intent: ParcelPropertiesRequestIntent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
    ): Boolean
    fun divideParcel(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
    ): ParcelBoundaryOpResult
    fun joinParcel(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
    ): ParcelBoundaryOpResult
    fun markImSessionRead(sessionId: UUID)
    fun markAllImsRead()
    fun isTouchGrabActive(localId: Long): Boolean
    fun beginTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean
    fun updateTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean
    fun endTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ): Boolean
    fun touchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3 = Vec3.ZERO,
        binormal: Vec3 = Vec3.ZERO,
    ): Boolean
    fun requestAgentName(id: UUID)
    fun requestObjectProperties(localId: Long, fullId: UUID? = null, force: Boolean = false)
    fun objectPropertiesFor(localId: Long, fullId: UUID? = null): ObjectPropertiesInfo?

    /**
     * Immediately publish any coalesced object metadata (`objectProperties`, `knownNames`,
     * `avatarNames`, `objectOwners`, `groupOwnedObjects`) and dispatch batched owner/group
     * name lookups. Invoked automatically on the coalescing window and on session logout;
     * also callable from deterministic unit tests.
     */
    fun flushPendingObjectMetadata()
    fun isSameRegionDestination(regionName: String): Boolean
    fun teleportLocal(x: Float, y: Float, z: Float, recordHistory: Boolean = true): Boolean
    fun teleportByRegionHandle(
        regionHandle: Long,
        x: Float,
        y: Float,
        z: Float,
        destinationLabel: String = "Map Destination",
        recordHistory: Boolean = true,
    ): Boolean
    fun teleportToAvatar(targetId: UUID): Boolean
    fun teleportBack(): Boolean
    fun teleportForward(): Boolean
    fun teleportToHistoryEntry(entry: TeleportHistoryEntry): Boolean
    suspend fun teleport(regionName: String, x: Float = 128f, y: Float = 128f, z: Float = 30f)
    fun teleportHome()
    fun startFollowAvatar(targetId: UUID, targetName: String? = null, stopDistanceMeters: Float = 2.5f): Boolean
    fun startAutoPilotTo(
        x: Float,
        y: Float,
        z: Float? = null,
        label: String? = null,
        stopDistanceMeters: Float = 2.0f,
        announce: Boolean = true,
    ): Boolean
    fun stopAutoPilot(reason: String? = null)
    suspend fun cancelConnection(preserveReconnectState: Boolean = false)
    suspend fun logout()
    fun setLookAtPrivacyPolicy(policy: LookAtPrivacyPolicy)
    fun setPrivatePointAtTarget(enabled: Boolean)
    fun setPointAtTarget(
        targetId: UUID,
        targetOffset: Vec3 = Vec3.ZERO,
        pointAtType: Int = app.linkpoint.core.net.PointAtTargetType.SELECT,
        force: Boolean = false,
    ): Boolean
    fun clearPointAtTarget(force: Boolean = false): Boolean
    fun updateDrawDistance(meters: Float)
    fun setFlying(enabled: Boolean)
    fun setAlwaysFlyAfterTeleport(enabled: Boolean)
    fun setMouselook(active: Boolean)
    fun haltMovement()
    fun setMovement(
        forward: Int,
        strafe: Int,
        up: Int = 0,
        yaw: Float = bodyYawRadians,
        fly: Boolean = false,
        fast: Boolean = false,
        turn: Int = 0,
        mouselook: Boolean = false,
        fromAutoPilot: Boolean = false,
        primaryFire: Boolean = false,
        cameraHeadingOnly: Boolean = false,
    )
    fun setPocketModeEnabled(enabled: Boolean)
    fun setGuestHandoffActive(active: Boolean)
    fun onBackgroundHeartbeat()
    suspend fun onBackgroundHeartbeatAndFlush(
        timeoutMs: Long = ViewerSession.DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS,
    )

    /**
     * Updates the foreground simulator UDP bandwidth cap in kbps (clamped to
     * [Messages.MIN_MAX_BANDWIDTH_KBPS]..[Messages.MAX_MAX_BANDWIDTH_KBPS]). When connected in
     * [BackgroundPowerProfile.FOREGROUND], immediately transmits the scaled `AgentThrottle` to
     * the root and child circuits; background-paused and Pocket Mode profiles remain pinned to
     * [Messages.BACKGROUND_THROTTLE].
     */
    fun setMaxBandwidthKbps(kbps: Int)
    fun setForeground(inForeground: Boolean)

    /** Alias of [setForeground] for foreground visibility trackers. */
    fun setAppForeground(inForeground: Boolean)
    fun completePendingBackgroundPause()
    fun appendSystemMessage(text: String)
}
