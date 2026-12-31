package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.*
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrameEvent
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.ObjectMediaPlayback.ParcelVideoFrameEvent
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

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
    fun submitParcelVideoFrame(
        mediaId: UUID,
        frame: MediaFrame,
        clearFirst: Boolean = false,
        backgroundColorArgb: Int = 0xFF000000.toInt(),
    ): Boolean
    fun drainParcelVideoFrames(): List<ParcelVideoFrameEvent>
    fun requestParcelVideoEviction(mediaId: UUID)
    fun drainParcelVideoEvictions(): Set<UUID>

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
