package app.linkpoint.viewer

import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarPoser
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.PosePreset
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Cohesive feature controller for the Black Dragon–inspired Avatar Poser Studio,
 * delegated from [ViewerHost].
 */
internal class ViewerHostAvatarPoserController(
    private val host: ViewerHost,
) {
    fun setAvatarPoserEnabled(enabled: Boolean) {
        host.avatarPoseState.update { it.copy(enabled = enabled) }
    }

    fun setAvatarPoserMirror(mirror: Boolean) {
        host.avatarPoseState.update { it.copy(mirrorSymmetry = mirror) }
    }

    fun setAvatarPoseBone(boneName: String, rotation: BoneRotationDeg) {
        host.avatarPoseState.update { AvatarPoser.withBoneRotation(it, boneName, rotation) }
    }

    fun resetAvatarPoseBone(boneName: String) {
        host.avatarPoseState.update { AvatarPoser.resetBone(it, boneName) }
    }

    fun applyPosePreset(preset: PosePreset) {
        host.avatarPoseState.value = AvatarPoser.applyPreset(
            preset,
            mirrorSymmetry = host.avatarPoseState.value.mirrorSymmetry,
        )
    }

    fun resetAvatarPose() {
        host.avatarPoseState.value = AvatarPoseState.INACTIVE
    }

    fun restoreAvatarPose(state: AvatarPoseState) {
        host.avatarPoseState.value = state
    }

    fun saveCurrentPosePreset(name: String) {
        val clean = name.trim().take(32)
        val current = host.avatarPoseState.value
        if (clean.isEmpty() || current.rotations.isEmpty()) return
        val newPreset = PosePreset(
            id = UUID.randomUUID().toString().take(8),
            name = clean,
            rotations = current.rotations,
            builtIn = false,
        )
        val updated = (
            host.customPosePresets.value.filterNot { it.name.equals(clean, ignoreCase = true) } + newPreset
            ).takeLast(16)
        host.customPosePresets.value = updated
        host.prefs.savedPosePresetsJson = AvatarPoser.serializePresets(updated)
    }

    fun deleteCustomPosePreset(id: String) {
        val updated = host.customPosePresets.value.filterNot { it.id == id }
        host.customPosePresets.value = updated
        host.prefs.savedPosePresetsJson = AvatarPoser.serializePresets(updated)
    }
}
