package app.linkpoint.viewer.ui

import androidx.compose.runtime.saveable.Saver
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import java.util.UUID

internal fun buildStudioTargetSaver(
    resolveObject: (Long) -> SimObject?,
    resolveWorldPosition: (SimObject) -> Vec3 = { it.position },
): Saver<Pair<PickHit?, BuildStudioTab>?, Any> = Saver(
    save = { target ->
        if (target == null) {
            emptyList<Any>()
        } else {
            val (hit, tab) = target
            if (hit == null) {
                listOf(false, tab.name)
            } else {
                listOf(true, tab.name, hit.obj.localId, hit.faceIndex)
            }
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        if (list.size < 2) return@Saver null
        val hasHit = list[0] as? Boolean ?: return@Saver null
        val tabName = list[1] as? String ?: return@Saver null
        val tab = runCatching { BuildStudioTab.valueOf(tabName) }.getOrNull() ?: return@Saver null
        if (!hasHit) {
            null to tab
        } else {
            if (list.size < 4) return@Saver null
            val localId = (list[2] as? Number)?.toLong() ?: return@Saver null
            val faceIndex = (list[3] as? Number)?.toInt() ?: -1
            val obj = resolveObject(localId) ?: return@Saver null
            val worldPos = resolveWorldPosition(obj)
            PickHit(
                obj = obj,
                distance = 0f,
                worldPoint = worldPos,
                localPoint = Vec3.ZERO,
                faceIndex = faceIndex,
                uv = Vec3.ZERO,
                isAvatar = false,
                fullId = obj.fullId,
            ) to tab
        }
    },
)

internal fun selectedPickSaver(
    resolveObject: (Long) -> SimObject?,
    resolveWorldPosition: (SimObject) -> Vec3 = { it.position },
): Saver<PickHit?, Any> = Saver(
    save = { hit ->
        if (hit == null) {
            emptyList<Any>()
        } else {
            listOf(
                hit.obj.localId,
                hit.faceIndex,
                hit.isAvatar,
                hit.fullId?.toString().orEmpty(),
                hit.wearingAvatar?.localId ?: -1L,
                hit.sourceAttachmentHit?.obj?.localId ?: -1L,
                hit.sourceAttachmentHit?.faceIndex ?: -1,
            )
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        if (list.size < 3) return@Saver null
        val localId = (list[0] as? Number)?.toLong() ?: return@Saver null
        val faceIndex = (list[1] as? Number)?.toInt() ?: return@Saver null
        val isAvatar = list[2] as? Boolean ?: return@Saver null
        val fullIdRaw = list.getOrNull(3) as? String
        val parsedFullId = if (!fullIdRaw.isNullOrEmpty()) {
            runCatching { UUID.fromString(fullIdRaw) }.getOrNull() ?: return@Saver null
        } else {
            null
        }
        val obj = resolveObject(localId) ?: return@Saver null
        val wearingAvatarLocalId = (list.getOrNull(4) as? Number)?.toLong() ?: -1L
        val wearingAvatar = if (wearingAvatarLocalId >= 0L) resolveObject(wearingAvatarLocalId) else null
        val sourceAttachmentLocalId = (list.getOrNull(5) as? Number)?.toLong() ?: -1L
        val sourceAttachmentFaceIndex = (list.getOrNull(6) as? Number)?.toInt() ?: -1
        val sourceAttachmentHit = if (sourceAttachmentLocalId >= 0L) {
            resolveObject(sourceAttachmentLocalId)?.let { srcObj ->
                PickHit(
                    obj = srcObj,
                    distance = 0f,
                    worldPoint = resolveWorldPosition(srcObj),
                    localPoint = Vec3.ZERO,
                    faceIndex = sourceAttachmentFaceIndex,
                    uv = Vec3.ZERO,
                    isAvatar = false,
                    fullId = srcObj.fullId,
                )
            }
        } else {
            null
        }
        PickHit(
            obj = obj,
            distance = 0f,
            worldPoint = resolveWorldPosition(obj),
            localPoint = Vec3.ZERO,
            faceIndex = faceIndex,
            uv = Vec3.ZERO,
            isAvatar = isAvatar,
            fullId = parsedFullId ?: obj.fullId,
            sourceAttachmentHit = sourceAttachmentHit,
            wearingAvatar = wearingAvatar,
        )
    },
)

internal fun inspectAvatarAttachmentsTargetSaver(
    isTargetAvailable: (UUID, Long) -> Boolean = { _, _ -> true },
): Saver<InspectAvatarAttachmentsTarget?, Any> = Saver(
    save = { target ->
        if (target == null) {
            emptyList<Any>()
        } else {
            listOf(target.avatarId.toString(), target.avatarLocalId, target.fallbackDisplayName)
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        if (list.size < 3) return@Saver null
        val avatarIdStr = list[0] as? String ?: return@Saver null
        val avatarId = runCatching { UUID.fromString(avatarIdStr) }.getOrNull() ?: return@Saver null
        val avatarLocalId = (list[1] as? Number)?.toLong() ?: return@Saver null
        val fallbackDisplayName = list[2] as? String ?: return@Saver null
        if (!isTargetAvailable(avatarId, avatarLocalId)) return@Saver null
        InspectAvatarAttachmentsTarget(
            avatarId = avatarId,
            avatarLocalId = avatarLocalId,
            fallbackDisplayName = fallbackDisplayName,
        )
    },
)
