package app.linkpoint.viewer

import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoseTimelineState
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.AvatarSpatialOffset
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.BonePositionOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.CompiledPoseAnim
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceRetargetOptions
import app.linkpoint.core.scene.FaceRetargetResult
import app.linkpoint.core.scene.GroupPosePreset
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.MocapProcessResult
import app.linkpoint.core.scene.MultiAvatarPoseState
import app.linkpoint.core.scene.PoseAnimExportOptions
import app.linkpoint.core.scene.PosePreset
import app.linkpoint.core.scene.PoseRetargetOptions
import app.linkpoint.core.scene.PoseRetargetResult
import app.linkpoint.core.scene.PoseTimelineKeyframe
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.DanceBarInterval
import app.linkpoint.core.tools.DanceDeckState
import app.linkpoint.core.tools.SyncedGroupDanceState
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/** Hoisted Phototools / Quick-Prefs EEP sky preset and sun orientation state. */
data class PhototoolsSkyState(
    val activePreset: String = "Region",
    val sunAzimuthDeg: Float = 45f,
    val sunElevationDeg: Float = 55f,
    val activeAssetId: UUID? = null,
    val activeWaterPreset: String = "Region",
)

/**
 * Narrow domain facade for the Black Dragon–inspired Avatar Poser Studio, multi-avatar
 * alignment, keyframe timeline, mocap retargeting, and pose animation publishing.
 */
interface AvatarPoserFacade {
    val avatarPoseState: StateFlow<AvatarPoseState>
    val avatarPoseTimelineState: StateFlow<AvatarPoseTimelineState>
    val multiAvatarPoseState: StateFlow<MultiAvatarPoseState>
    val customPosePresets: StateFlow<List<PosePreset>>
    val customGroupPosePresets: StateFlow<List<GroupPosePreset>>
    val canUndo: StateFlow<Boolean>
    val canRedo: StateFlow<Boolean>
    val groundedFeet: StateFlow<Set<IkLimb>>

    fun selectTargetAvatar(avatarId: UUID?)
    fun activeTargetPoseState(): AvatarPoseState
    fun activeTargetSpatialOffset(): AvatarSpatialOffset
    fun setAvatarPoserEnabled(enabled: Boolean, avatarId: UUID? = null)
    fun setAvatarPoserMirror(mirror: Boolean, avatarId: UUID? = null)
    fun setAvatarPoseBone(boneName: String, rotation: BoneRotationDeg, avatarId: UUID? = null)
    fun setAvatarPoseBones(
        rotations: Map<String, BoneRotationDeg>,
        avatarId: UUID? = null,
        applyMirror: Boolean? = null,
    )
    fun setAvatarPoseBonePosition(boneName: String, offset: BonePositionOffset, avatarId: UUID? = null)
    fun setFootGrounded(
        limb: IkLimb,
        grounded: Boolean,
        avatarHeightMeters: Float = AvatarRig.REST_HEIGHT,
        avatarId: UUID? = null,
    )
    fun setAvatarSpatialOffset(offset: AvatarSpatialOffset, avatarId: UUID? = null)
    fun nudgeAvatarSpatialOffset(
        deltaX: Float = 0f,
        deltaY: Float = 0f,
        deltaZ: Float = 0f,
        deltaYawDeg: Float = 0f,
        avatarId: UUID? = null,
    )
    fun faceTargetAvatar(
        sourcePos: Vec3,
        sourceBaseRot: Quat,
        targetPos: Vec3,
        avatarId: UUID? = null,
    )
    fun matchTargetHeight(
        sourcePos: Vec3,
        targetPos: Vec3,
        avatarId: UUID? = null,
    )
    fun commitAvatarPoseEdit()
    fun flipAvatarPose(avatarId: UUID? = null)
    fun flipAvatarPoseBone(boneName: String, avatarId: UUID? = null)
    fun symmetrizeAvatarPose(leftToRight: Boolean, avatarId: UUID? = null)
    fun importAvatarPose(
        rotations: Map<String, BoneRotationDeg>,
        positions: Map<String, BonePositionOffset> = emptyMap(),
        presetName: String? = null,
        avatarId: UUID? = null,
    )
    fun resetAvatarPoseBone(boneName: String, avatarId: UUID? = null)
    fun applyPosePreset(preset: PosePreset, avatarId: UUID? = null)
    fun resetTargetAvatar(avatarId: UUID? = null)
    fun resetAllAvatars()
    fun resetAvatarPose()
    fun restoreAvatarPose(
        state: AvatarPoseState,
        timelineState: AvatarPoseTimelineState? = null,
    )
    fun restoreMultiAvatarPoseState(
        multiState: MultiAvatarPoseState,
        selfPose: AvatarPoseState,
        timelineState: AvatarPoseTimelineState? = null,
    )
    fun undoAvatarPose(): Boolean
    fun redoAvatarPose(): Boolean
    fun saveCurrentGroupPosePreset(
        name: String,
        participantOrder: List<UUID>? = null,
    ): GroupPosePreset?
    fun applyGroupPosePreset(
        preset: GroupPosePreset,
        slotAssignments: List<UUID>,
    )
    fun deleteCustomGroupPosePreset(id: String)
    fun saveCurrentPosePreset(name: String)
    fun deleteCustomPosePreset(id: String)
    fun compileCurrentPoseAnim(
        options: PoseAnimExportOptions = PoseAnimExportOptions(),
    ): CompiledPoseAnim
    fun applyCapturedPoseLandmarks(
        landmarks: Map<BodyLandmarkType, BodyLandmark3D>,
        options: PoseRetargetOptions = PoseRetargetOptions(),
    ): PoseRetargetResult
    fun applyCapturedFaceFrame(
        frame: FaceCaptureFrame,
        options: FaceRetargetOptions = FaceRetargetOptions(),
    ): FaceRetargetResult
    fun addTimelineKeyframe(
        timeSec: Float? = null,
        label: String? = null,
    ): PoseTimelineKeyframe
    fun duplicateSelectedTimelineKeyframe(
        offsetSec: Float = AvatarPoseTimelineState.DEFAULT_KEYFRAME_STEP_SEC,
    ): PoseTimelineKeyframe?
    fun moveTimelineKeyframe(keyframeId: String, newTimeSec: Float)
    fun deleteTimelineKeyframe(keyframeId: String)
    fun selectTimelineKeyframe(keyframeId: String)
    fun scrubTimeline(timeSec: Float)
    fun setTimelinePlaying(playing: Boolean)
    fun stepTimelinePlayback(deltaSec: Float)
    fun setTimelineLoopEnabled(enabled: Boolean)
    fun setTimelineSeamlessLoopBlend(enabled: Boolean)
    fun setTimelineLoopBounds(loopInSec: Float, loopOutSec: Float)
    fun clearTimeline()
    fun applyProcessedMocapClip(result: MocapProcessResult)
    fun finishPublishedPoseUpload(assetId: UUID, playInWorld: Boolean)
}

/**
 * Narrow domain facade for Aurora sky/weather effects, EEP environment editor handoff,
 * phototools sky presets, and cinematic look presets.
 */
interface AuroraWeatherFacade {
    val auroraSettings: StateFlow<AuroraRenderSettings>
    val weatherSettings: StateFlow<WeatherSettings>
    val phototoolsSkyState: StateFlow<PhototoolsSkyState>
    val cinematicLook: StateFlow<CinematicLookSettings>
    val savedLookPresets: StateFlow<List<SavedLookPreset>>
    val unifiedVisualPresets: StateFlow<List<UnifiedVisualPreset>>
    val activeUnifiedPresetId: StateFlow<String?>
    val lastUnifiedPresetApplyResult: StateFlow<UnifiedPresetApplyResult?>
    val pendingEepEditorSettingsItem: StateFlow<InventoryItem?>
    val pendingOpenEepEditor: StateFlow<Boolean>

    fun setAuroraSkyEnabled(enabled: Boolean)
    fun setAuroraSkyIntensity(intensity: Float)
    fun setWeatherPreset(preset: WeatherPreset)
    fun updateWeatherSettings(next: WeatherSettings)
    fun openEepEditorWithSettingsItem(item: InventoryItem)
    fun consumePendingEepEditorSettingsItem(): InventoryItem?
    fun consumePendingOpenEepEditor(): Boolean
    fun setPhototoolsSkyPreset(
        preset: String,
        azimuthDeg: Float? = null,
        elevationDeg: Float? = null,
        activeAssetId: UUID? = null,
    )
    fun setPhototoolsWaterPreset(preset: String)
    suspend fun applyInventorySettingsLocally(item: InventoryItem): ParsedEnvironmentSettings?
    fun useSharedEnvironment(): Boolean
    fun updateCinematicLook(next: CinematicLookSettings)
    fun resetCinematicLook()
    fun saveCurrentLookPreset(name: String)
    fun applySavedLookPreset(preset: SavedLookPreset)
    fun deleteSavedLookPreset(id: String)
    fun saveUnifiedVisualPreset(
        name: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: CameraRig? = null,
    ): UnifiedVisualPreset?
    fun overwriteUnifiedVisualPreset(
        id: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: CameraRig? = null,
    ): UnifiedVisualPreset?
    fun renameUnifiedVisualPreset(
        id: String,
        newName: String,
    ): Boolean
    fun deleteUnifiedVisualPreset(id: String)
    suspend fun applyUnifiedVisualPreset(
        preset: UnifiedVisualPreset,
        domains: Set<UnifiedPresetDomain> = preset.includedDomains,
        cameraRig: CameraRig? = null,
        onCameraChanged: () -> Unit = {},
    ): UnifiedPresetApplyResult
    fun clearUnifiedPresetNotice()
}

/**
 * Narrow domain facade for world-event, gamepad rumble, and beat-reactive parcel music haptics.
 */
interface HapticsFacade {
    val hapticFeedbackEnabled: StateFlow<Boolean>
    val worldHapticsEnabled: StateFlow<Boolean>
    val gamepadRumbleEnabled: StateFlow<Boolean>
    val worldHapticsIntensity: StateFlow<Float>
    val worldHapticsQuietMode: StateFlow<Boolean>
    val musicBeatHapticsEnabled: StateFlow<Boolean>
    val musicBeatHapticsIntensity: StateFlow<Float>
    val wayfindingHapticsEnabled: StateFlow<Boolean>
    val wayfindingHapticsIntensity: StateFlow<Float>
    val wayfindingGuidanceState: StateFlow<WayfindingGuidanceState>

    fun setHapticFeedbackEnabled(enabled: Boolean)
    fun setWorldHapticsEnabled(enabled: Boolean)
    fun setGamepadRumbleEnabled(enabled: Boolean)
    fun setWorldHapticsIntensity(intensity: Float)
    fun setWorldHapticsQuietMode(enabled: Boolean)
    fun setMusicBeatHapticsEnabled(enabled: Boolean)
    fun setMusicBeatHapticsIntensity(intensity: Float)
    fun setWayfindingHapticsEnabled(enabled: Boolean)
    fun setWayfindingHapticsIntensity(intensity: Float)
}

/**
 * Narrow domain facade for the beat-locked Dance Deck and opt-in Synced Group Dance coordinator.
 */
interface DanceDeckFacade {
    val danceDeckState: StateFlow<DanceDeckState>
    val syncedGroupDanceState: StateFlow<SyncedGroupDanceState>

    fun setDanceDeckVisible(visible: Boolean)
    fun addDance(item: InventoryItem)
    fun removeDance(assetId: UUID)
    fun moveDance(fromIndex: Int, toIndex: Int)
    fun setBarInterval(interval: DanceBarInterval)
    fun playDanceNow(assetId: UUID)
    fun togglePlayback()
    fun recordTapTempo()
    fun clearManualTempo()
    fun startSyncedGroupDance()
    fun inviteNearbyToSyncedDance(peerId: UUID, peerName: String)
    fun acceptSyncedDanceInvite()
    fun declineSyncedDanceInvite()
    fun leaveSyncedGroupDance()
}
