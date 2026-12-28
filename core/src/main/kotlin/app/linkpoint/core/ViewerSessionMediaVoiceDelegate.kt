package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.chat.ChatOutboundOptions
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.SettingsAssetFetcher
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.group.GroupLandAccountingController
import app.linkpoint.core.image.PromotionDispatchStatus
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslPreprocessorResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FollowCamParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.core.scene.WaterPrimSettings
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.GestureAsset
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseEngine
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.LslClientBridgeController
import app.linkpoint.core.tools.LureReplyEvent
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceNoticeFormatter
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaAuditEntry
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaVisionSphereState
import app.linkpoint.core.tools.SlurlDestination
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import app.linkpoint.core.parcel.ParcelOverlayGrid as ParcelOverlayRenderGrid

internal class ViewerSessionMediaVoiceDelegate(
    private val runtime: ViewerSessionDelegateRuntime,
) : ViewerSessionMediaVoiceApi {
    private inline val session: ViewerSession
        get() = runtime.session

    override val voice: app.linkpoint.core.voice.VoiceController get() = session.voice
    override val soundEvents: SharedFlow<app.linkpoint.core.audio.SoundEvent> get() = with(session) { _soundEvents }
    override val parcelMedia: StateFlow<ParcelMedia?> get() = with(session) { _parcelMedia }
    override val mediaPlayback: StateFlow<MediaPlayback> get() = with(session) { _mediaPlayback }
    override val activeVoiceChannelLabel: StateFlow<String?> get() = with(session) { _activeVoiceChannelLabel }
    override val activeMultiagentCall: StateFlow<app.linkpoint.core.voice.ActiveVoiceCall?> get() = with(session) { _activeMultiagentCall }
    override val incomingVoiceCall: StateFlow<app.linkpoint.core.voice.IncomingVoiceCall?> get() = with(session) { voice.incomingCall }
    override val voiceProcessingSettings: StateFlow<app.linkpoint.core.voice.VoiceProcessingSettings> get() = with(session) { _voiceProcessingSettings }
    override fun updateVoiceProcessingSettings(settings: app.linkpoint.core.voice.VoiceProcessingSettings) = with(session) { updateVoiceProcessingSettingsImpl(settings) }
    override suspend fun startVoiceCallResult(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean,
        targetAgentId: UUID?,
    ): app.linkpoint.core.voice.VoiceActionResult = with(session) { startVoiceCallResultImpl(sessionId, label, isGroupCall, targetAgentId) }
    override suspend fun startVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean,
        targetAgentId: UUID?,
    ): Boolean = with(session) { startVoiceCallImpl(sessionId, label, isGroupCall, targetAgentId) }
    override suspend fun acceptVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall?,
    ): app.linkpoint.core.voice.VoiceActionResult = with(session) { acceptVoiceCallResultImpl(call) }
    override suspend fun acceptVoiceCall(
        call: app.linkpoint.core.voice.IncomingVoiceCall?,
    ): Boolean = with(session) { acceptVoiceCallResult(call).isSuccess }
    override suspend fun declineVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall?,
    ): app.linkpoint.core.voice.VoiceActionResult = with(session) { declineVoiceCallResultImpl(call) }
    override suspend fun switchToSpatialVoiceResult(): app.linkpoint.core.voice.VoiceActionResult = with(session) { switchToSpatialVoiceResultImpl() }
    override suspend fun switchToSpatialVoice(): Boolean = with(session) { switchToSpatialVoiceResult().isSuccess }
    override suspend fun leaveVoice() = with(session) { leaveVoiceImpl() }
    override suspend fun leaveVoiceResult(): app.linkpoint.core.voice.VoiceActionResult = with(session) { leaveVoiceResultImpl() }
    override fun voiceModerationContext(): app.linkpoint.core.voice.VoiceModeration.Context? = with(session) { voiceModerationContextImpl() }
    override fun isSpatialVoiceModerator(): Boolean = with(session) { voiceModerationContext()?.let(app.linkpoint.core.voice.VoiceModeration::isNearbyChatModerator) == true }
    override fun mediaImplFor(objectId: UUID, faceIndex: Int): MediaImplState? = with(session) { mediaImpls[objectId to faceIndex] }
    override fun mediaImplsSnapshot(): List<MediaImplState> = with(session) { mediaImpls.values.toList() }
    override fun submitMediaFrame(objectId: UUID, faceIndex: Int, frame: MediaFrame): Boolean = with(session) { submitMediaFrameImpl(objectId, faceIndex, frame) }
    override fun drainMediaFrames(): List<MediaFrameEvent> = with(session) { drainMediaFramesImpl() }
    override fun markMediaTextureCreated(objectId: UUID, faceIndex: Int) = with(session) { markMediaTextureCreatedImpl(objectId, faceIndex) }
    override fun playObjectMedia(objectId: UUID, faceIndex: Int) = with(session) { updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::play) }
    override fun pauseObjectMedia(objectId: UUID, faceIndex: Int) = with(session) { updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::pause) }
    override fun stopObjectMedia(objectId: UUID, faceIndex: Int) = with(session) { updateMediaImpl(objectId, faceIndex, ObjectMediaPlayback::stop) }
    override fun seekObjectMedia(objectId: UUID, faceIndex: Int, time: Float) = with(session) { seekObjectMediaImpl(objectId, faceIndex, time) }
    override fun focusObjectMedia(objectId: UUID, faceIndex: Int) = with(session) { focusObjectMediaImpl(objectId, faceIndex) }
    override fun mediaActorRelationFor(
        obj: SimObject,
        fullId: UUID?,
        assumeWornHudOwner: Boolean,
    ): Pair<Boolean, Boolean> = with(session) { mediaActorRelationForImpl(obj, fullId, assumeWornHudOwner) }
    override fun observeObjectMediaState(objectId: UUID, faceIndex: Int, fallbackObj: SimObject?, assumeWornHudOwner: Boolean): Flow<ObservedObjectMediaState> = with(session) { observeObjectMediaStateImpl(objectId, faceIndex, fallbackObj, assumeWornHudOwner) }
    override fun clearObjectMediaFocus() = with(session) { clearObjectMediaFocusImpl() }
    override fun navigateObjectMedia(objectId: UUID, faceIndex: Int, url: String, contentType: String?) = with(session) { navigateObjectMediaImpl(objectId, faceIndex, url, contentType) }
    override fun onMediaLocationChanged(objectId: UUID, faceIndex: Int, newUrl: String, isOwner: Boolean, isGroupMember: Boolean): MediaNavigateResult = with(session) { onMediaLocationChangedImpl(objectId, faceIndex, newUrl, isOwner, isGroupMember) }
    override suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>> = with(session) { updateObjectMediaImpl(localId, faceIndices, entry) }
    override suspend fun updateObjectMedia(
        localId: Long,
        faceEntries: Map<Int, MediaEntry?>,
    ): Result<List<MediaEntry?>> = with(session) { updateObjectMediaImpl(localId, faceEntries) }
    override fun clearVoiceContinuity() = with(session) { clearVoiceContinuityImpl() }
    override suspend fun acceptIncomingVoiceCall(callId: String?): Boolean = with(session) { acceptIncomingVoiceCallImpl(callId) }
    override fun rejectIncomingVoiceCall(callId: String?): Boolean = with(session) { rejectIncomingVoiceCallImpl(callId) }
    override suspend fun remediateCurrentOutfitForHypergridAsync(
        targetGridHost: String,
    ): HypergridSuitcaseRemediationResult = with(session) { remediateCurrentOutfitForHypergridAsyncImpl(targetGridHost) }
    override fun playSoundInWorld(soundId: UUID, gain: Float): Boolean = with(session) { playSoundInWorldImpl(soundId, gain) }
    override fun recordMissedVoiceCall(call: app.linkpoint.core.voice.IncomingVoiceCall): NotificationRecord = with(session) { recordMissedVoiceCallImpl(call) }
    override suspend fun requestSoundUploadQuote(
        name: String,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
    ): AssetUploadQuote = with(session) { requestSoundUploadQuoteImpl(name, description, targetFolderId, nextOwnerMask) }
    override suspend fun uploadSoundAsset(
        name: String,
        wavBytes: ByteArray,
        description: String,
        targetFolderId: UUID?,
        nextOwnerMask: Int?,
        quote: AssetUploadQuote?,
    ): UploadedAssetResult = with(session) { uploadSoundAssetImpl(name, wavBytes, description, targetFolderId, nextOwnerMask, quote) }
}
