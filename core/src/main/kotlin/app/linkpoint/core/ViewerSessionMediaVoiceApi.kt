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

interface ViewerSessionMediaVoiceApi {
    val voice: app.linkpoint.core.voice.VoiceController

    /** Sounds the simulator asks us to play; object sounds that arrive inside object updates are in [scene] instead. */
    val soundEvents: SharedFlow<app.linkpoint.core.audio.SoundEvent>

    /** The media (stream, video or page) of the parcel we are on, or null when it has none. */
    val parcelMedia: StateFlow<ParcelMedia?>

    /** Play / pause / seek commands the simulator has sent for that media. */
    val mediaPlayback: StateFlow<MediaPlayback>

    /** Display label of the active multiagent voice call, or null when on spatial voice or idle. */
    val activeVoiceChannelLabel: StateFlow<String?>

    /** Active or recently joined multiagent call so the voice sheet can switch between call and Nearby Spatial. */
    val activeMultiagentCall: StateFlow<app.linkpoint.core.voice.ActiveVoiceCall?>

    /** Pending incoming group or direct voice call invitation from `ChatterBoxInvitation`. */
    val incomingVoiceCall: StateFlow<app.linkpoint.core.voice.IncomingVoiceCall?>

    /** The voice-processing settings (U-62): echo / AGC / noise-suppression level the engine applies. */
    val voiceProcessingSettings: StateFlow<app.linkpoint.core.voice.VoiceProcessingSettings>
    fun updateVoiceProcessingSettings(settings: app.linkpoint.core.voice.VoiceProcessingSettings)
    suspend fun startVoiceCallResult(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean = true,
        targetAgentId: UUID? = null,
    ): app.linkpoint.core.voice.VoiceActionResult
    suspend fun startVoiceCall(
        sessionId: UUID,
        label: String,
        isGroupCall: Boolean = true,
        targetAgentId: UUID? = null,
    ): Boolean
    suspend fun acceptVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): app.linkpoint.core.voice.VoiceActionResult

    /** Accept a pending incoming voice call invitation and join its multiagent WebRTC channel. */
    suspend fun acceptVoiceCall(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): Boolean
    suspend fun declineVoiceCallResult(
        call: app.linkpoint.core.voice.IncomingVoiceCall? = voice.incomingCall.value,
    ): app.linkpoint.core.voice.VoiceActionResult
    suspend fun switchToSpatialVoiceResult(): app.linkpoint.core.voice.VoiceActionResult

    /** Switch to Nearby Spatial voice while keeping any active multiagent call available to switch back to. */
    suspend fun switchToSpatialVoice(): Boolean
    suspend fun leaveVoice()
    suspend fun leaveVoiceResult(): app.linkpoint.core.voice.VoiceActionResult
    fun voiceModerationContext(): app.linkpoint.core.voice.VoiceModeration.Context?

    /** Whether the local resident is eligible to moderate nearby spatial voice right now. */
    fun isSpatialVoiceModerator(): Boolean

    /** The playback impl for one media face, or null when that face has no media. */
    fun mediaImplFor(objectId: UUID, faceIndex: Int): MediaImplState?

    /** Snapshot of the playback impls, for the future decoder to poll. */
    fun mediaImplsSnapshot(): List<MediaImplState>
    fun submitMediaFrame(objectId: UUID, faceIndex: Int, frame: MediaFrame): Boolean
    fun drainMediaFrames(): List<MediaFrameEvent>
    fun markMediaTextureCreated(objectId: UUID, faceIndex: Int)

    /** Play / pause / stop / seek on one media face (the LLViewerMediaImpl controls, design §6). */
    fun playObjectMedia(objectId: UUID, faceIndex: Int)
    fun pauseObjectMedia(objectId: UUID, faceIndex: Int)
    fun stopObjectMedia(objectId: UUID, faceIndex: Int)
    fun seekObjectMedia(objectId: UUID, faceIndex: Int, time: Float)
    fun focusObjectMedia(objectId: UUID, faceIndex: Int)
    fun mediaActorRelationFor(
        obj: SimObject,
        fullId: UUID? = obj.fullId,
        assumeWornHudOwner: Boolean = false,
    ): Pair<Boolean, Boolean>
    fun observeObjectMediaState(objectId: UUID, faceIndex: Int, fallbackObj: SimObject? = null, assumeWornHudOwner: Boolean = false): Flow<ObservedObjectMediaState>
    fun clearObjectMediaFocus()
    fun navigateObjectMedia(objectId: UUID, faceIndex: Int, url: String, contentType: String? = null)
    fun onMediaLocationChanged(objectId: UUID, faceIndex: Int, newUrl: String, isOwner: Boolean, isGroupMember: Boolean): MediaNavigateResult
    suspend fun updateObjectMedia(
        localId: Long,
        faceIndices: List<Int>,
        entry: MediaEntry?,
    ): Result<List<MediaEntry?>>
    suspend fun updateObjectMedia(
        localId: Long,
        faceEntries: Map<Int, MediaEntry?>,
    ): Result<List<MediaEntry?>>
    fun clearVoiceContinuity()
    suspend fun acceptIncomingVoiceCall(callId: String? = null): Boolean
    fun rejectIncomingVoiceCall(callId: String? = null): Boolean
    suspend fun remediateCurrentOutfitForHypergridAsync(
        targetGridHost: String,
    ): HypergridSuitcaseRemediationResult
    fun playSoundInWorld(soundId: UUID, gain: Float = 1.0f): Boolean
    fun recordMissedVoiceCall(call: app.linkpoint.core.voice.IncomingVoiceCall): NotificationRecord
    suspend fun requestSoundUploadQuote(
        name: String,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
    ): AssetUploadQuote
    suspend fun uploadSoundAsset(
        name: String,
        wavBytes: ByteArray,
        description: String = "Uploaded from Linkpoint",
        targetFolderId: UUID? = null,
        nextOwnerMask: Int? = null,
        quote: AssetUploadQuote? = null,
    ): UploadedAssetResult
}
