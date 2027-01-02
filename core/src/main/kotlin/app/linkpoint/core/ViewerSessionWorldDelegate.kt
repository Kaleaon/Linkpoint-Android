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

internal class ViewerSessionWorldDelegate(
    private val runtime: ViewerSessionDelegateRuntime,
) : ViewerSessionWorldApi {
    private inline val session: ViewerSession
        get() = runtime.session

    override val inForeground: StateFlow<Boolean> get() = with(session) { _inForeground }
    override val agentPaused: StateFlow<Boolean> get() = with(session) { _agentPaused }
    override val isAgentPaused: StateFlow<Boolean> get() = with(session) { _agentPaused }
    override val pocketModeEnabled: StateFlow<Boolean> get() = with(session) { _pocketModeEnabled }
    override val guestHandoffActive: StateFlow<Boolean> get() = with(session) { _guestHandoffActive }
    override fun setGuestHandoffActive(active: Boolean) = with(session) { setGuestHandoffActiveImpl(active) }
    override val maxBandwidthKbps: StateFlow<Int> get() = with(session) { _maxBandwidthKbps }
    override val eventQueueLatencyMs: Long? get() = with(session) { eventQueueTelemetry.lastLatencyMs }
    override val state: StateFlow<ConnectionState> get() = with(session) { _state }
    override val subscribedEventNotifications: StateFlow<List<LoginEventNotification>> get() = with(session) { _subscribedEventNotifications.asStateFlow() }
    override val eventNotificationsSupported: StateFlow<Boolean> get() = with(session) { _eventNotificationsSupported.asStateFlow() }
    override val unreadImCounts: StateFlow<Map<UUID, Int>> get() = with(session) { _unreadImCounts }
    override val nearby: StateFlow<List<NearbyAvatar>> get() = with(session) { _nearby }
    override val region: StateFlow<RegionInfo?> get() = with(session) { _region }
    override val regionRestartState: StateFlow<RegionRestartState?> get() = with(session) { _regionRestartState }
    override val agentPosition: StateFlow<Vec3?> get() = with(session) { _agentPosition }
    override val objectOwners: StateFlow<Map<UUID, UUID>> get() = with(session) { _objectOwners }
    override val teleportSession: StateFlow<TeleportSessionState?> get() = with(session) { _teleportSession }
    override val teleportHistory: StateFlow<TeleportHistoryState> get() = with(session) { _teleportHistory }
    override val autoPilot: StateFlow<AutoPilotState> get() = with(session) { _autoPilot }
    override val scriptTeleportRequests: SharedFlow<ScriptTeleportRequestEvent> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _scriptTeleportRequests.asSharedFlow() } }
    override val forcedYawEvents: SharedFlow<Float> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _forcedYawEvents.asSharedFlow() } }
    override val rawMessages: SharedFlow<Received> get() = with(session) { _raw }
    override val parcel: StateFlow<ParcelInfo?> get() = with(session) { _parcel }
    override val parcelPropertiesRevision: StateFlow<Long> get() = with(session) { _parcelPropertiesRevision }
    override val parcelOverlay: StateFlow<ParcelOverlayGrid> get() = with(session) { _parcelOverlay }
    override val inspectedParcel: StateFlow<ParcelInfo?> get() = with(session) { parcelPropertiesState.inspectedParcel }
    override val inspectedParcelPropertiesRevision: StateFlow<Long> get() = with(session) { parcelPropertiesState.inspectedParcelPropertiesRevision }
    override val parcelOverlayVersion: StateFlow<Int> get() = with(session) { _parcelOverlayVersion }
    override val scriptPermissions: StateFlow<List<ScriptPermissionPrompt>> get() = with(session) { _scriptPermissions }
    override val regionDebugConsoleState: StateFlow<RegionDebugConsoleState> get() = with(session) { _regionDebugConsoleState }
    override val experiencePermissions: StateFlow<List<ExperiencePermissionPrompt>> get() = with(session) { _experiencePermissions }
    override val agentExperiences: StateFlow<AgentExperiencesState> get() = with(session) { _agentExperiences }
    override val parcelExperiences: StateFlow<ParcelExperiencesState> get() = with(session) { _parcelExperiences }
    override val regionExperiences: StateFlow<RegionExperiencesState> get() = with(session) { _regionExperiences }
    override val groupExperiences: StateFlow<Map<UUID, GroupExperiencesState>> get() = with(session) { _groupExperiences }
    override val doNotDisturb: StateFlow<Boolean> get() = with(session) { _doNotDisturb }
    override val alwaysRun: StateFlow<Boolean> get() = with(session) { _alwaysRun }
    override val isSeated: StateFlow<Boolean> get() = with(session) { _isSeated }
    override val isGroundSitting: StateFlow<Boolean> get() = with(session) { _isGroundSitting }
    override val sitCamera: StateFlow<SitCameraConfig?> get() = with(session) { _sitCamera }
    override val followCam: StateFlow<FollowCamParams?> get() = with(session) { _followCam }
    override val cameraConstraintPlane: StateFlow<Vec4?> get() = with(session) { _cameraConstraintPlane }
    override val isFlying: StateFlow<Boolean> get() = with(session) { _isFlying }
    override val parcelAllowsFly: StateFlow<Boolean> get() = with(session) { _parcelAllowsFly }
    override val parcelAllowsDamage: StateFlow<Boolean> get() = with(session) { _parcelAllowsDamage }
    override val combatLog: StateFlow<List<CombatLogEntry>> get() = with(session) { _combatLog }
    override val healthDrops: SharedFlow<HealthDropEvent> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _healthDrops.asSharedFlow() } }
    override val regionCombatSettings: StateFlow<RegionCombatSettings> get() = with(session) { _regionCombatSettings }
    override val locomotion: StateFlow<AoLocomotionState> get() = with(session) { _locomotion }
    override val objectProperties: StateFlow<Map<UUID, ObjectPropertiesInfo>> get() = with(session) { _objectProperties }
    override val parcelAllowedList: StateFlow<List<ParcelAccessEntry>> get() = with(session) { _parcelAllowedList }
    override val parcelBannedList: StateFlow<List<ParcelAccessEntry>> get() = with(session) { _parcelBannedList }
    override val parcelObjectOwners: StateFlow<List<ParcelObjectOwner>> get() = with(session) { _parcelObjectOwners }
    override val parcelHighlightedLocalIds: StateFlow<Set<Long>> get() = with(session) { _parcelHighlightedLocalIds }
    override val parcelObjectHighlight: StateFlow<ParcelObjectHighlightState?> get() = with(session) { _parcelObjectHighlight }
    override val landHoldings: StateFlow<LandHoldingsState> get() = with(session) { landHoldingsController.state }
    override val landTier: StateFlow<LandTierSummary> get() = with(session) { landHoldingsController.tier }
    override val taskInventories: StateFlow<Map<UUID, List<TaskInventoryItem>>> get() = with(session) { _taskInventories }
    override val estateCovenant: StateFlow<EstateCovenantInfo?> get() = with(session) { _estateCovenant }
    override val estateAccess: StateFlow<EstateAccessState> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _estateAccess.asStateFlow() } }
    override val estateSettings: StateFlow<EstateSettingsState> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _estateSettings.asStateFlow() } }
    override val telehubState: StateFlow<TelehubState> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _telehubState.asStateFlow() } }
    override val pathfindingState: StateFlow<PathfindingState> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _pathfindingState.asStateFlow() } }
    override val landStatReport: StateFlow<LandStatReportState> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _landStatReport.asStateFlow() } }
    override val mapServerUrl: StateFlow<String?> get() = with(session) { _mapServerUrl }
    override val terrainVersion: StateFlow<Int> get() = with(session) { _terrainVersion }
    override val environment: StateFlow<RegionEnvironment> get() = with(session) { _environment }
    override val environmentSelection: StateFlow<EnvironmentSelection> get() = with(session) { _environmentSelection }
    override val fixedSkyAssetId: StateFlow<UUID?> get() = with(session) { _fixedSkyAssetId }
    override val viewerTime: StateFlow<ViewerTime?> get() = with(session) { _viewerTime }
    override val simTelemetry: StateFlow<SimTelemetry> get() = with(session) { _simTelemetry }
    override val capabilities: StateFlow<Map<String, String>> get() = with(session) { _capabilities }
    override val capabilitiesSettled: StateFlow<Boolean> get() = with(session) { _capabilitiesSettled }
    override val isTearingDown: Boolean get() = with(session) { teardownDepth.get() > 0 }
    override val sessionId: UUID get() = with(session) { checkNotNull(sessionIdBacking) { "sessionId accessed while disconnected" } }
    override val currentSessionId: UUID? get() = with(session) { sessionIdBacking }
    override val reconnectRestoreWatermark: StateFlow<ReconnectRestoreWatermark> get() = with(session) { _reconnectRestoreWatermark }
    override val retainedReconnectAgentId: UUID? get() = with(session) { synchronized(reconnectSnapshotLock) { reconnectSnapshot?.agentId } }
    override val selfId: UUID? get() = with(session) { agentIdBacking }
    override val selfName: String? get() = with(session) { login?.fullName }
    override val currentCircuit: Circuit? get() = with(session) { circuit }
    override val loginTimestampSec: Long? get() = with(session) { loginTimestampSecBacking }
    override val lastDisconnectWasKick: Boolean get() = with(session) { lastDisconnectWasKickBacking }
    override val unknownStreamingMethodsSeen: Set<Int> get() = with(session) { unknownStreamingMethods.toSet() }
    override val hoverSyncRegionGeneration: StateFlow<Long> get() = with(session) { hoverHeightSync.regionGeneration }
    override val hasModifyRegionCapability: Boolean get() = with(session) { !_capabilities.value["ModifyRegion"].isNullOrBlank() }
    override val lookAtPrivacyPolicy: StateFlow<LookAtPrivacyPolicy> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _lookAtPrivacyPolicy.asStateFlow() } }
    override val lookAtTargets: StateFlow<List<LookAtTargetState>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _lookAtTargets.asStateFlow() } }
    override val privatePointAtTarget: StateFlow<Boolean> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _privatePointAtTarget.asStateFlow() } }
    override val pointAtTargets: StateFlow<List<PointAtTargetState>> by lazy(LazyThreadSafetyMode.PUBLICATION) { with(session) { _pointAtTargets.asStateFlow() } }
    override val bodyYawRadians: Float get() = with(session) { bodyYaw }
    override val headingDegrees: StateFlow<Int?> get() = with(session) { headingTracker.headingDegrees }
    override val regionBorderGuard: StateFlow<RegionBorderGuardState> get() = with(session) { regionBorderMonitor.state }
    override val regionCrossingFailureCount: StateFlow<Long> get() = with(session) { _regionCrossingFailureCount.asStateFlow() }
    override val configuredDrawDistanceMeters: Float get() = with(session) { agentUpdateCoordinator.drawDistanceMeters }
    override val isMouselookActive: Boolean get() = with(session) { (controlFlags and AgentControl.MOUSELOOK) != 0L }
    override fun applyDeviceTier(newTier: DeviceTier, syncLocalMeshBudget: Boolean) = with(session) { applyDeviceTierImpl(newTier, syncLocalMeshBudget) }
    override fun setBatterySaverEnabled(enabled: Boolean) = with(session) { setBatterySaverEnabledImpl(enabled) }
    override fun activeSimConsoleCapability(): RegionDebugConsoleCapability = with(session) { activeSimConsoleCapabilityInternal() }
    override fun hasSimConsoleCapability(): Boolean = with(session) { activeSimConsoleCapability() != RegionDebugConsoleCapability.NONE }
    override suspend fun sendRegionDebugConsoleCommand(command: String): Boolean = with(session) { sendRegionDebugConsoleCommandInternal(command) }
    override fun clearRegionDebugConsole() = with(session) { clearRegionDebugConsoleImpl() }
    override fun trimNavigationCaches(tier: MemoryTrimTier) = with(session) { trimNavigationCachesImpl(tier) }
    override fun setFixedEnvironment(sky: Sky, water: Water, sourceAssetId: UUID?) = with(session) { setFixedEnvironmentImpl(sky, water, sourceAssetId) }
    override fun clearFixedEnvironment(): Boolean = with(session) { clearFixedEnvironmentImpl() }
    override suspend fun switchToActiveCallResult(): app.linkpoint.core.voice.VoiceActionResult = with(session) { switchToActiveCallResultImpl() }
    override suspend fun switchToActiveCall(): Boolean = with(session) { switchToActiveCallResult().isSuccess }
    override suspend fun connect(result: LoginResult, grid: Grid?, isAutoReconnect: Boolean) = with(session) { connectImpl(result, grid, isAutoReconnect) }
    override fun startTeleportSession(
        destination: String,
        presentationMode: TeleportPresentationMode,
    ): TeleportSessionState = with(session) { startTeleportSessionImpl(destination, presentationMode) }
    override fun updateTeleportProgress(
        phase: TeleportPhase,
        stepPercent: Int,
        statusText: String,
        regionName: String?,
        requireActive: Boolean,
    ) = with(session) { updateTeleportProgressImpl(phase, stepPercent, statusText, regionName, requireActive) }
    override fun failTeleportSession(
        reason: String,
        attemptId: Long?,
        reasonCode: String?,
    ) = with(session) { failTeleportSessionImpl(reason, attemptId, reasonCode) }
    override fun completeTeleportSession(regionName: String?) = with(session) { completeTeleportSessionImpl(regionName) }
    override fun cancelTeleportAutoRetry() = with(session) { cancelTeleportAutoRetryImpl() }
    override fun cancelTeleportSession() = with(session) { cancelTeleportSessionImpl() }
    override fun retryTeleport() = with(session) { retryTeleportImpl() }
    override suspend fun rebindActiveTransport(): Boolean = with(session) { rebindActiveTransportCircuit() != null }
    override suspend fun requestTransportRecovery(trigger: TransportRecoveryTrigger) = with(session) { requestTransportRecoveryImpl(trigger) }
    override fun requestTeleport(toId: UUID, message: String) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with
        requestTeleportImpl(toId, message)
    }
    override fun setHomeHere(): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        setHomeHereImpl()
    }
    override fun requestNames(wanted: List<UUID>) = with(session) { requestNamesImpl(wanted) }
    override fun canManageParcel(parcel: ParcelInfo?): Boolean = with(session) { canManageParcelImpl(parcel) }
    override fun canTerraformCurrentParcel(
        parcel: ParcelInfo?,
        region: RegionInfo?,
    ): Boolean = with(session) { canTerraformCurrentParcelImpl(parcel, region) }
    override fun canManageEstate(region: RegionInfo?): Boolean = with(session) {
        region?.isEstateManager == true ||
            (region?.simOwner != null && region.simOwner == selfId)
    }
    override fun canModerateParcelAvatars(
        parcel: ParcelInfo?,
        region: RegionInfo?,
    ): Boolean = with(session) { canModerateParcelAvatarsImpl(parcel, region) }
    override fun canSetParcelSale(parcel: ParcelInfo?): Boolean = with(session) { canSetParcelSaleImpl(parcel) }
    override fun canReleaseParcel(parcel: ParcelInfo?): Boolean = with(session) { canReleaseParcelImpl(parcel) }
    override fun canDivideOrJoinParcel(parcel: ParcelInfo?): Boolean = with(session) { canDivideOrJoinParcelImpl(parcel) }
    override fun updateParcelProperties(
        name: String,
        description: String,
        musicUrl: String,
        mediaUrl: String,
        parcelFlags: Long,
        salePrice: Int,
        passPrice: Int,
        passHours: Float,
        updateFlags: Long,
        userLocation: Vec3,
        userLookAt: Vec3,
        landingType: Int,
        authBuyerId: UUID,
        obscureMusic: Boolean,
        obscureMedia: Boolean,
        mediaId: UUID,
        mediaAutoScale: Boolean,
        mediaType: String,
        mediaDescription: String,
        mediaWidth: Int,
        mediaHeight: Int,
        mediaLoop: Boolean,
        category: Int,
        snapshotId: UUID,
        seeAvatars: Boolean,
        anyAvSounds: Boolean,
        groupAvSounds: Boolean,
    ): Boolean = with(session) {
        updateParcelPropertiesInternal(
            name = name,
            description = description,
            musicUrl = musicUrl,
            mediaUrl = mediaUrl,
            parcelFlags = parcelFlags,
            salePrice = salePrice,
            passPrice = passPrice,
            passHours = passHours,
            updateFlags = updateFlags,
            userLocation = userLocation,
            userLookAt = userLookAt,
            landingType = landingType,
            authBuyerId = authBuyerId,
            obscureMusic = obscureMusic,
            obscureMedia = obscureMedia,
            mediaId = mediaId,
            mediaAutoScale = mediaAutoScale,
            mediaType = mediaType,
            mediaDescription = mediaDescription,
            mediaWidth = mediaWidth,
            mediaHeight = mediaHeight,
            mediaLoop = mediaLoop,
            category = category,
            snapshotId = snapshotId,
            seeAvatars = seeAvatars,
            anyAvSounds = anyAvSounds,
            groupAvSounds = groupAvSounds,
        )
    }
    override fun setParcelForSale(forSale: Boolean, salePrice: Int, authBuyerId: UUID?): Boolean = with(session) { setParcelForSaleImpl(forSale, salePrice, authBuyerId) }
    override fun requestParcelAccessLists() = with(session) { requestParcelAccessListsImpl() }
    override fun updateParcelAccessList(isBanList: Boolean, entries: List<ParcelAccessEntry>): Boolean = with(session) { updateParcelAccessListImpl(isBanList, entries) }
    override fun requestParcelExperienceLists() = with(session) { requestParcelExperienceListsImpl() }
    override fun updateParcelExperienceList(blocked: Boolean, experienceIds: List<UUID>): Boolean = with(session) { updateParcelExperienceListImpl(blocked, experienceIds) }
    override fun returnParcelObjects(returnType: Long, ownerIds: List<UUID>): Boolean = with(session) { returnParcelObjectsImpl(returnType, ownerIds) }
    override fun selectParcelObjects(
        returnType: Long,
        ownerIds: List<UUID>,
        label: String,
        primCount: Int?,
    ): Boolean = with(session) { selectParcelObjectsImpl(returnType, ownerIds, label, primCount) }
    override fun clearParcelObjectHighlight() = with(session) { clearParcelObjectHighlightImpl() }
    override fun requestParcelObjectOwners() = with(session) { requestParcelObjectOwnersImpl() }
    override fun requestParcelDwell() = with(session) { requestParcelDwellImpl() }
    override fun setParcelAutoReturn(minutes: Int): Boolean = with(session) { setParcelAutoReturnImpl(minutes) }
    override fun currentAvatarLookAt(): Vec3 = with(session) { Vec3(kotlin.math.cos(bodyYaw), kotlin.math.sin(bodyYaw), 0f) }
    override fun terraformLand(
        action: TerraformAction,
        brushSize: Int,
        seconds: Float,
        radiusMeters: Float,
        target: Vec3?,
        height: Float?,
    ): Boolean = with(session) {
        terraformLandImpl(
            action = action,
            brushSize = brushSize,
            seconds = seconds,
            radiusMeters = radiusMeters,
            target = target,
            height = height,
        )
    }
    override fun terraformLandSelection(
        action: TerraformAction,
        bounds: ParcelSelectionBounds,
        brushSize: Int,
        seconds: Float,
        height: Float?,
        parcel: ParcelInfo?,
    ): Boolean = with(session) {
        terraformLandSelectionImpl(
            action = action,
            bounds = bounds,
            brushSize = brushSize,
            seconds = seconds,
            height = height,
            parcel = parcel,
        )
    }
    override fun undoTerraform() = with(session) { undoTerraformImpl() }
    override fun sitOn(targetId: UUID, offset: Vec3): Boolean = with(session) { sitOnImpl(targetId, offset) }
    override fun sitOnGround(): Boolean = with(session) { sitOnGroundInternal(rlvaForced = false) }
    override fun standUp(): Boolean = with(session) { standUpImpl() }
    override fun ensureNamesRequested(ids: List<UUID>) = with(session) { ensureNamesRequestedImpl(ids) }
    override fun knownObjectOwnerName(objectId: UUID, fallbackOwnerId: UUID?): String? = with(session) { knownObjectOwnerNameImpl(objectId, fallbackOwnerId) }
    override fun takeCopyObject(localId: Long): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with false
        takeCopyObjectImpl(localId)
    }
    override fun returnObject(localId: Long): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.INVENTORY_MUTATION)) return@with false
        returnObjectImpl(localId)
    }
    override fun inspectObject(localId: Long) = with(session) { inspectObjectImpl(localId) }
    override suspend fun buyObjectAsync(
        localId: Long,
        saleType: Int,
        salePrice: Int,
        objectName: String,
        objectId: UUID?,
    ): BuyObjectResult = with(session) { buyObjectAsyncImpl(localId, saleType, salePrice, objectName, objectId) }
    override fun removeAllClothesResult(): OutfitActionResult = with(session) { removeAllClothesResultImpl() }
    override fun updateMemberRoles(
        groupId: UUID,
        memberId: UUID,
        addRoleIds: Set<UUID>,
        removeRoleIds: Set<UUID>,
        ownerRoleId: UUID,
        targetIsOwner: Boolean,
    ): Boolean = with(session) { updateMemberRolesImpl(groupId, memberId, addRoleIds, removeRoleIds, ownerRoleId, targetIsOwner) }
    override fun updateMembersRoles(
        groupId: UUID,
        memberIds: List<UUID>,
        addRoleIds: Set<UUID>,
        removeRoleIds: Set<UUID>,
        ownerRoleId: UUID,
        protectedOwnerIds: Set<UUID>,
    ): app.linkpoint.core.group.GroupAdminController.BatchRoleUpdateResult = with(session) {
        updateMembersRolesImpl(groupId, memberIds, addRoleIds, removeRoleIds, ownerRoleId, protectedOwnerIds)
    }
    override fun requestMyLand(): UUID = with(session) { landHoldingsController.requestMyLand() }
    override fun recordMyLandError(message: String) = with(session) { landHoldingsController.recordError(message) }
    override fun dropSceneObject(localId: Long): Boolean = with(session) { dropSceneObjectImpl(localId) }
    override fun recordUserActivity() = with(session) { recordUserActivityImpl() }
    override fun answerScriptPermission(prompt: ScriptPermissionPrompt, grant: Boolean) = with(session) { answerScriptPermissionImpl(prompt, grant) }
    override fun ignoreScriptPermission(prompt: ScriptPermissionPrompt) = with(session) { ignoreScriptPermissionImpl(prompt) }
    override suspend fun answerExperiencePermission(
        prompt: ExperiencePermissionPrompt,
        decision: ExperiencePermissionDecision,
    ): Result<Unit> = with(session) { answerExperiencePermissionImpl(prompt, decision) }
    override suspend fun refreshAgentExperiences(force: Boolean): Result<Unit> = with(session) { refreshAgentExperiencesImpl(force) }
    override suspend fun updateAgentExperience(
        experienceId: UUID,
        action: AgentExperienceAction,
    ): Result<Unit> = with(session) { updateAgentExperienceImpl(experienceId, action) }
    override suspend fun requestExperienceSummary(experienceId: UUID): ExperienceSummary? = with(session) { requestExperienceSummaryImpl(experienceId) }
    override suspend fun refreshRegionExperiences(force: Boolean): Result<Unit> = with(session) { refreshRegionExperiencesImpl(force) }
    override suspend fun refreshGroupExperiences(groupId: UUID, force: Boolean): Result<Unit> = with(session) { refreshGroupExperiencesImpl(groupId, force) }
    override suspend fun updateRegionExperiences(
        keyIds: List<UUID>,
        allowedIds: List<UUID>,
        blockedIds: List<UUID>,
    ): Result<Unit> = with(session) { updateRegionExperiencesImpl(keyIds, allowedIds, blockedIds) }
    override suspend fun findExperiencesByName(
        query: String,
        page: Int,
        pageSize: Int,
    ): Result<List<ExperienceSummary>> = with(session) { findExperiencesByNameImpl(query, page, pageSize) }
    override suspend fun fetchCreatorExperiences(): Result<List<ExperienceSummary>> = with(session) { fetchCreatorExperiencesImpl() }
    override fun fullAvatarReset(onResetSkeleton: () -> Unit): AvatarHealthActionResult = with(session) { avatarHealthCoordinator.fullAvatarReset(onResetSkeleton) }
    override suspend fun runCharacterTest(
        gender: CharacterTestGender,
        saveBackup: Boolean,
        onResetSkeleton: () -> Unit,
    ): AvatarHealthActionResult = with(session) {
        avatarHealthCoordinator.runCharacterTest(
            gender = gender,
            saveBackup = saveBackup,
            onResetSkeleton = onResetSkeleton,
        )
    }
    override fun setDoNotDisturb(enabled: Boolean) = with(session) { setDoNotDisturbImpl(enabled) }
    override fun markWebLinkOpened(id: String) = with(session) { markWebLinkOpenedImpl(id) }
    override fun scriptPermissionRefId(prompt: ScriptPermissionPrompt): String = with(session) { "perm:${prompt.taskId}:${prompt.itemId}:${prompt.questions}" }
    override fun experiencePermissionRefId(prompt: ExperiencePermissionPrompt): String = with(session) { "exp_perm:${prompt.experienceId}" }
    override fun setAlwaysRun(enabled: Boolean) = with(session) { setAlwaysRunImpl(enabled) }
    override suspend fun saveSettingsAsset(
        name: String,
        settingsXml: String,
        targetFolderId: UUID?,
    ): UploadedAssetResult = with(session) { saveSettingsAssetImpl(name, settingsXml, targetFolderId) }
    override fun setPreviewDayCycle(
        dayCycle: Map<String, Any?>,
        dayLength: Double,
        scrubFraction: Double,
        dayOffset: Double,
        trackAltitudes: List<Double>,
        previewTrack: Int,
    ) = with(session) { setPreviewDayCycleImpl(dayCycle, dayLength, scrubFraction, dayOffset, trackAltitudes, previewTrack) }
    override suspend fun applyEnvironmentToGrid(
        sky: Sky,
        water: Water,
        parcelLocalId: Int?,
        dayLength: Double,
        dayCycleOverride: Map<String, Any?>?,
        dayOffset: Double,
        trackAltitudes: List<Double>,
    ): Boolean = with(session) { applyEnvironmentToGridImpl(sky, water, parcelLocalId, dayLength, dayCycleOverride, dayOffset, trackAltitudes) }
    override suspend fun applySettingsAssetLocally(assetId: UUID): ParsedEnvironmentSettings? = with(session) { applySettingsAssetLocallyImpl(assetId) }
    override suspend fun applySettingsAssetToGrid(
        assetId: UUID,
        parcelLocalId: Int?,
    ): ParsedEnvironmentSettings? = with(session) { applySettingsAssetToGridImpl(assetId, parcelLocalId) }
    override suspend fun resetEnvironmentOnGrid(parcelLocalId: Int?): Boolean = with(session) { resetEnvironmentOnGridImpl(parcelLocalId) }
    override suspend fun resolveParcelIdForLandResources(parcel: ParcelInfo?): UUID? = with(session) { resolveParcelIdForLandResourcesImpl(parcel) }
    override suspend fun requestLandResources(parcelId: UUID): CapabilityResourceResult<LandResourcesReport> = with(session) { requestLandResourcesImpl(parcelId) }
    override suspend fun requestCurrentParcelLandResources(): CapabilityResourceResult<LandResourcesReport> = with(session) { requestCurrentParcelLandResourcesImpl() }
    override suspend fun fetchAssetText(assetId: UUID, assetType: Int): String = with(session) { fetchAssetTextImpl(assetId, assetType) }
    override suspend fun fetchRawTextureBytesForExport(textureId: UUID): ByteArray? = with(session) { fetchRawTextureBytesForExportImpl(textureId) }
    override suspend fun fetchRawMeshBytesForExport(meshId: UUID): ByteArray? = with(session) { fetchRawMeshBytesForExportImpl(meshId) }
    override suspend fun fetchRawAssetBytesForExport(assetId: UUID, assetType: Int): ByteArray? = with(session) { fetchRawAssetBytesForExportImpl(assetId, assetType) }
    override suspend fun fetchTaskAssetBytes(
        taskId: UUID,
        itemId: UUID,
        assetType: Int,
        ownerId: UUID?,
        assetId: UUID?,
    ): ByteArray = with(session) { fetchTaskAssetBytesImpl(taskId, itemId, assetType, ownerId, assetId) }
    override suspend fun fetchTaskAssetText(
        taskId: UUID,
        itemId: UUID,
        assetType: Int,
        ownerId: UUID?,
        assetId: UUID?,
    ): String = with(session) { fetchTaskAssetTextImpl(taskId, itemId, assetType, ownerId, assetId) }
    override suspend fun resolveRemoteParcelId(
        localX: Float,
        localY: Float,
        localZ: Float,
        regionId: UUID?,
        regionHandle: Long?,
    ): UUID? = with(session) { resolveRemoteParcelIdImpl(localX, localY, localZ, regionId, regionHandle) }
    override suspend fun requestParcelInfo(parcelId: UUID): ParcelDirectoryInfo? = with(session) { requestParcelInfoImpl(parcelId) }
    override suspend fun teleportToParcel(parcelId: UUID): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        teleportToParcelImpl(parcelId)
    }
    override suspend fun teleportToParcel(parcel: GroupParcelInfo): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        teleportToParcelImpl(parcel)
    }
    override suspend fun requestEventInfo(eventId: Long): EventDirectoryInfo? = with(session) { requestEventInfoImpl(eventId) }
    override fun subscribeEventNotification(
        eventId: Long,
        eventName: String,
        eventDateUtc: Long,
        eventDate: String,
    ): Boolean = with(session) { subscribeEventNotificationImpl(eventId, eventName, eventDateUtc, eventDate) }
    override fun unsubscribeEventNotification(eventId: Long): Boolean = with(session) { unsubscribeEventNotificationImpl(eventId) }
    override fun createLandmarkForEvent(
        eventId: Long,
        name: String,
        targetFolderId: UUID?,
    ): Boolean = with(session) { createLandmarkForEventImpl(eventId, name, targetFolderId) }
    override suspend fun resolveRegionNameByGridCoords(gridX: Int, gridY: Int, timeoutMs: Long): String? = with(session) { resolveRegionNameByGridCoordsImpl(gridX, gridY, timeoutMs) }
    override fun flushPendingMapState() = with(session) { flushPendingMapStateImpl() }
    override suspend fun requestAvatarNotes(avatarId: UUID): String? = with(session) { requestAvatarNotesImpl(avatarId) }
    override fun updateAvatarNotes(avatarId: UUID, notes: String) = with(session) { updateAvatarNotesImpl(avatarId, notes) }
    override fun requestEstateCovenant() = with(session) { requestEstateCovenantImpl() }
    override fun requestLandStat(
        reportType: LandStatReportType,
        requestFlags: Long,
        filter: String,
        parcelLocalId: Int,
    ) = with(session) { requestLandStatImpl(reportType, requestFlags, filter, parcelLocalId) }
    override fun returnLandStatTask(
        taskId: UUID,
        taskLocalId: Long,
        parcelLocalId: Int,
    ): Boolean = with(session) { returnLandStatTaskImpl(taskId, taskLocalId, parcelLocalId) }
    override fun sendEstateOwnerMessage(method: String, params: List<String>) = with(session) { sendEstateOwnerMessageImpl(method, params) }
    override fun freezeParcelUser(targetId: UUID, unfreeze: Boolean): Boolean = with(session) { freezeParcelUserImpl(targetId, unfreeze) }
    override fun ejectParcelUser(targetId: UUID, banFromParcel: Boolean): Boolean = with(session) { ejectParcelUserImpl(targetId, banFromParcel) }
    override fun requestRegionInfo() = with(session) { requestRegionInfoImpl() }
    override fun requestEstateInfo() = with(session) { requestEstateInfoImpl() }
    override fun requestTelehubInfo() = with(session) { requestTelehubInfoInternal() }
    override fun connectTelehub(objectId: UUID) = with(session) { connectTelehubInternal(objectId) }
    override fun disconnectTelehub() = with(session) { disconnectTelehubInternal() }
    override fun addTelehubSpawnPoint(objectId: UUID) = with(session) { addTelehubSpawnPointInternal(objectId) }
    override fun removeTelehubSpawnPoint(index: Int) = with(session) { removeTelehubSpawnPointInternal(index) }
    override fun updateEstateAccess(flags: Int, targetId: UUID) = with(session) { updateEstateAccessImpl(flags, targetId) }
    override fun setRegionInfo(
        blockTerraform: Boolean,
        blockFly: Boolean,
        allowDamage: Boolean,
        allowLandResell: Boolean,
        agentLimit: Int,
        objectBonus: Float,
        simAccess: Int,
        restrictPushObject: Boolean,
        allowParcelChanges: Boolean,
        allowEnvironmentOverride: Boolean?,
    ) = with(session) {
        setRegionInfoImpl(
            blockTerraform,
            blockFly,
            allowDamage,
            allowLandResell,
            agentLimit,
            objectBonus,
            simAccess,
            restrictPushObject,
            allowParcelChanges,
            allowEnvironmentOverride,
        )
    }
    override suspend fun setRegionAllowEnvironmentOverride(allow: Boolean): Boolean = with(session) { setRegionAllowEnvironmentOverrideImpl(allow) }
    override fun setRegionDebug(
        disableScripts: Boolean,
        disableCollisions: Boolean,
        disablePhysics: Boolean,
    ) = with(session) { setRegionDebugImpl(disableScripts, disableCollisions, disablePhysics) }
    override suspend fun requestRegionCombatSettings() = with(session) { requestRegionCombatSettingsInternal() }
    override suspend fun updateRegionCombatSettings(settings: RegionCombatSettings): Boolean = with(session) { updateRegionCombatSettingsInternal(settings) }
    override fun setTerrainDetailTextures(textureIds: List<UUID>) = with(session) { setTerrainDetailTexturesImpl(textureIds) }
    override fun setTerrainElevationRanges(
        startHeights: FloatArray,
        heightRanges: FloatArray,
    ) = with(session) { setTerrainElevationRangesImpl(startHeights, heightRanges) }
    override fun commitTerrainTextures() = with(session) { commitTerrainTexturesImpl() }
    override fun hasModifyRegionCapability(): Boolean = with(session) { !_capabilities.value["ModifyRegion"].isNullOrBlank() }
    override fun setRegionTerrainTextures(textureIds: List<UUID>) = with(session) { setRegionTerrainTexturesInternal(textureIds) }
    override fun setRegionTerrainHeights(startHeights: FloatArray, heightRanges: FloatArray) = with(session) { setRegionTerrainHeightsInternal(startHeights, heightRanges) }
    override fun commitRegionTerrainTextures() = with(session) { sendEstateOwnerMessage(method = "texturecommit", params = emptyList()) }
    override fun applyRegionTerrainTexturesAndHeights(
        textureIds: List<UUID>,
        startHeights: FloatArray,
        heightRanges: FloatArray,
    ) = with(session) { applyRegionTerrainTexturesAndHeightsImpl(textureIds, startHeights, heightRanges) }
    override fun setRegionTerrain(waterHeight: Float, terrainRaiseLimit: Float, terrainLowerLimit: Float) = with(session) { setRegionTerrainInternal(waterHeight, terrainRaiseLimit, terrainLowerLimit) }
    override suspend fun downloadRawTerrain(filename: String, onProgress: (Float) -> Unit): Result<ByteArray> = with(session) { downloadRawTerrainInternal(filename, onProgress) }
    override fun returnEstateObjects(
        targetId: UUID,
        scriptedOnly: Boolean,
        othersLandOnly: Boolean,
        allEstateRegions: Boolean,
    ) = with(session) { returnEstateObjectsInternal(targetId, scriptedOnly, othersLandOnly, allEstateRegions) }
    override fun kickEstateUser(targetId: UUID) = with(session) { kickEstateUserImpl(targetId) }
    override fun teleportHomeUser(targetId: UUID) = with(session) { teleportHomeUserImpl(targetId) }
    override fun teleportHomeAllUsers() = with(session) { teleportHomeAllUsersImpl() }
    override fun changeEstateCovenant(assetId: UUID) = with(session) { changeEstateCovenantImpl(assetId) }
    override fun sendEstateMessage(senderName: String, message: String) = with(session) { sendEstateMessageImpl(senderName, message) }
    override suspend fun updateEstateInfo(
        estateName: String,
        estateFlags: Long,
        sunHour: Float,
        invoice: UUID,
    ): Boolean = with(session) { updateEstateInfoInternal(estateName, estateFlags, sunHour, invoice) }
    override suspend fun refreshPathfinding(): Result<PathfindingState> = with(session) { pathfindingHandler.refreshRegionPathfinding() }
    override suspend fun fetchPathfindingAgentState(): Boolean = with(session) { pathfindingHandler.fetchAgentState() }
    override suspend fun fetchObjectPathfindingProperties(objectId: UUID): PathfindingLinkset? = with(session) { pathfindingHandler.fetchObjectNavMeshProperties(objectId) }
    override suspend fun updatePathfindingLinkset(
        objectId: UUID,
        useType: PathfindingLinksetUseType,
        walkability: PathfindingWalkability?,
    ): Result<Unit> = with(session) { pathfindingHandler.updateLinksetProperties(objectId, useType, walkability) }
    override suspend fun updateTerrainWalkability(walkability: PathfindingWalkability): Result<Unit> = with(session) { pathfindingHandler.updateTerrainWalkability(walkability) }
    override fun resetPathfindingState() = with(session) { pathfindingHandler.reset() }
    override suspend fun preflightLandPurchase(
        billableArea: Int,
        currencyBuy: Int,
        language: String,
        grid: app.linkpoint.core.login.Grid?,
    ): LandPreflightState = with(session) { preflightLandPurchaseImpl(billableArea, currencyBuy, language, grid) }
    override fun buyCurrentParcel(
        buyForGroup: Boolean,
        groupId: UUID?,
        covenantLoaded: Boolean,
        covenantAccepted: Boolean,
        preflightState: LandPreflightState,
        tierIncreaseAccepted: Boolean,
    ): ParcelPurchaseSubmissionResult = with(session) {
        buyCurrentParcelImpl(
            buyForGroup = buyForGroup,
            groupId = groupId,
            covenantLoaded = covenantLoaded,
            covenantAccepted = covenantAccepted,
            preflightState = preflightState,
            tierIncreaseAccepted = tierIncreaseAccepted,
        )
    }
    override fun buyParcelPass(): ParcelPurchaseSubmissionResult = with(session) { buyParcelPassImpl() }
    override fun reclaimCurrentParcel() = with(session) { reclaimCurrentParcelImpl() }
    override fun abandonCurrentParcel(): Boolean = with(session) { abandonCurrentParcelImpl() }
    override fun requestParcelProperties(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
        snapSelection: Boolean,
        intent: ParcelPropertiesRequestIntent,
    ): Boolean = with(session) { requestParcelPropertiesImpl(west, south, east, north, snapSelection, intent) }
    override fun divideParcel(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
    ): ParcelBoundaryOpResult = with(session) { divideParcelImpl(west, south, east, north) }
    override fun joinParcel(
        west: Float,
        south: Float,
        east: Float,
        north: Float,
    ): ParcelBoundaryOpResult = with(session) { joinParcelImpl(west, south, east, north) }
    override fun markImSessionRead(sessionId: UUID) = with(session) { markImSessionReadImpl(sessionId) }
    override fun markAllImsRead() = with(session) { markAllImsReadImpl() }
    override fun isTouchGrabActive(localId: Long): Boolean = with(session) {
        synchronized(touchGrabLock) {
            activeTouchGrab?.localId == localId
        }
    }
    override fun beginTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3,
        binormal: Vec3,
        nowMs: Long,
    ): Boolean = with(session) { beginTouchObjectImpl(localId, faceIndex, position, uv, st, normal, binormal, nowMs) }
    override fun updateTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3,
        binormal: Vec3,
        nowMs: Long,
    ): Boolean = with(session) { updateTouchObjectImpl(localId, faceIndex, position, uv, st, normal, binormal, nowMs) }
    override fun endTouchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3,
        binormal: Vec3,
    ): Boolean = with(session) { endTouchObjectImpl(localId, faceIndex, position, uv, st, normal, binormal) }
    override fun touchObject(
        localId: Long,
        faceIndex: Int,
        position: Vec3,
        uv: Vec3,
        st: Vec3,
        normal: Vec3,
        binormal: Vec3,
    ): Boolean = with(session) { touchObjectImpl(localId, faceIndex, position, uv, st, normal, binormal) }
    override fun requestAgentName(id: UUID) = with(session) { requestAgentNameImpl(id) }
    override fun requestObjectProperties(localId: Long, fullId: UUID?, force: Boolean) = with(session) { requestObjectPropertiesImpl(localId, fullId, force) }
    override fun objectPropertiesFor(localId: Long, fullId: UUID?): ObjectPropertiesInfo? = with(session) { objectPropertiesForImpl(localId, fullId) }
    override fun flushPendingObjectMetadata() = with(session) { flushPendingObjectMetadataImpl() }
    override fun isSameRegionDestination(regionName: String): Boolean = with(session) { isSameRegionDestinationImpl(regionName) }
    override fun teleportLocal(x: Float, y: Float, z: Float, recordHistory: Boolean): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        teleportLocalImpl(x, y, z, recordHistory)
    }
    override fun teleportByRegionHandle(
        regionHandle: Long,
        x: Float,
        y: Float,
        z: Float,
        destinationLabel: String,
        recordHistory: Boolean,
    ): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        teleportByRegionHandleImpl(regionHandle, x, y, z, destinationLabel, recordHistory)
    }
    override fun teleportToAvatar(targetId: UUID): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        teleportToAvatarImpl(targetId)
    }
    override fun teleportBack(): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        teleportBackImpl()
    }
    override fun teleportForward(): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        teleportForwardImpl()
    }
    override fun teleportToHistoryEntry(entry: TeleportHistoryEntry): Boolean = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with false
        teleportToHistoryEntryImpl(entry)
    }
    override suspend fun teleport(regionName: String, x: Float, y: Float, z: Float) = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with
        teleportImpl(regionName, x, y, z)
    }
    override fun teleportHome() = with(session) {
        if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return@with
        teleportHomeImpl()
    }
    override fun startFollowAvatar(targetId: UUID, targetName: String?, stopDistanceMeters: Float): Boolean = with(session) { startFollowAvatarImpl(targetId, targetName, stopDistanceMeters) }
    override fun startAutoPilotTo(
        x: Float,
        y: Float,
        z: Float?,
        label: String?,
        stopDistanceMeters: Float,
        announce: Boolean,
    ): Boolean = with(session) { startAutoPilotToImpl(x, y, z, label, stopDistanceMeters, announce) }
    override fun stopAutoPilot(reason: String?) = with(session) { stopAutoPilotImpl(reason) }
    override suspend fun cancelConnection(preserveReconnectState: Boolean) = with(session) { cancelConnectionImpl(preserveReconnectState) }
    override suspend fun logout() = with(session) { logoutImpl() }
    override fun setLookAtPrivacyPolicy(policy: LookAtPrivacyPolicy) = with(session) { setLookAtPrivacyPolicyImpl(policy) }
    override fun setPrivatePointAtTarget(enabled: Boolean) = with(session) { setPrivatePointAtTargetImpl(enabled) }
    override fun setPointAtTarget(
        targetId: UUID,
        targetOffset: Vec3,
        pointAtType: Int,
        force: Boolean,
    ): Boolean = with(session) { setPointAtTargetImpl(targetId, targetOffset, pointAtType, force) }
    override fun clearPointAtTarget(force: Boolean): Boolean = with(session) { clearPointAtTargetImpl(force) }
    override fun updateDrawDistance(meters: Float) = with(session) { updateDrawDistanceImpl(meters) }
    override fun setFlying(enabled: Boolean) = with(session) { setFlyingImpl(enabled) }
    override fun setAlwaysFlyAfterTeleport(enabled: Boolean) = with(session) { setAlwaysFlyAfterTeleportImpl(enabled) }
    override fun setMouselook(active: Boolean) = with(session) { setMouselookImpl(active) }
    override fun haltMovement() = with(session) { haltMovementImpl() }
    override fun setMovement(
        forward: Int,
        strafe: Int,
        up: Int,
        yaw: Float,
        fly: Boolean,
        fast: Boolean,
        turn: Int,
        mouselook: Boolean,
        fromAutoPilot: Boolean,
        primaryFire: Boolean,
        cameraHeadingOnly: Boolean,
    ) = with(session) { setMovementImpl(forward, strafe, up, yaw, fly, fast, turn, mouselook, fromAutoPilot, primaryFire, cameraHeadingOnly) }
    override fun setPocketModeEnabled(enabled: Boolean) = with(session) { setPocketModeEnabledImpl(enabled) }
    override fun onBackgroundHeartbeat() = with(session) { onBackgroundHeartbeatImpl() }
    override suspend fun onBackgroundHeartbeatAndFlush(
        timeoutMs: Long,
    ) = with(session) { onBackgroundHeartbeatAndFlushImpl(timeoutMs) }
    override fun setMaxBandwidthKbps(kbps: Int) = with(session) { setMaxBandwidthKbpsImpl(kbps) }
    override fun setForeground(inForeground: Boolean) = with(session) { setForegroundImpl(inForeground) }
    override fun setAppForeground(inForeground: Boolean) = with(session) { setForeground(inForeground) }
    override fun completePendingBackgroundPause() = with(session) { completePendingBackgroundPauseImpl() }
    override fun appendSystemMessage(text: String) = with(session) { appendSystemMessageImpl(text) }
}
