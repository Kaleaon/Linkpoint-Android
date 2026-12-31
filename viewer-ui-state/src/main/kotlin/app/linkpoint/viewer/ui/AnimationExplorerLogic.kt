package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/**
 * Filter tabs for the docked Animation Explorer panel.
 */
enum class AnimationExplorerTab {
    ACTIVE,
    RECENT,
}

/**
 * Resolved UI row model for one active or recent animation on the self avatar.
 */
data class AnimationExplorerRow(
    val key: String,
    val animationId: UUID,
    val sequenceId: Int,
    val sourceObjectId: UUID?,
    val sourceName: String,
    val hasKnownSource: Boolean,
    val ownerName: String?,
    val isOwnedBySelf: Boolean,
    val isSourceAvatar: Boolean,
    val priority: Int?,
    val active: Boolean,
    val startedAtMs: Long,
    val isPreviewing: Boolean,
    val isBlacklisted: Boolean,
    val canRevokeOrBlacklist: Boolean,
    val candidateSourceObjectIds: List<UUID> = sourceObjectId?.let(::listOf).orEmpty(),
    val candidateSourceNames: List<String> = emptyList(),
)

/**
 * Pure-Kotlin projection, ownership detection, priority lookup, and filtering helpers for the
 * docked Animation Explorer panel.
 */
object AnimationExplorerLogic {

    /**
     * Build display rows from [SceneStore.RecentAnimationEntry] history, resolving human-readable
     * source object names, owner/avatar names, ownership by [selfId], and decoded animation
     * [app.linkpoint.core.scene.KeyframeAnim.basePriority] when available.
     *
     * When [SceneStore.RecentAnimationEntry.sourceObjectId] is `null` because multiple objects
     * were present in `AnimationSourceList`, candidate source names are exposed without guessing
     * a single owner for revoke or blacklist actions.
     */
    fun buildRows(
        entries: List<SceneStore.RecentAnimationEntry>,
        selfId: UUID,
        scene: SceneStore,
        objectProperties: Map<UUID, ObjectPropertiesInfo>,
        objectOwners: Map<UUID, UUID>,
        avatarNames: Map<UUID, AvatarName>,
        activePreviewAnimId: UUID?,
        blacklistedIds: Set<UUID>,
        priorityLookup: (UUID) -> Int?,
        unknownSourceLabel: String,
    ): List<AnimationExplorerRow> {
        val selfLocalId = if (selfId != Messages.NULL_UUID) scene.findByFullId(selfId)?.localId else null

        fun resolveSingleSourceName(sourceId: UUID): String? {
            val props = objectProperties[sourceId]
            return props?.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: avatarNames[sourceId]?.preferredName()
        }

        fun isSingleSourceOwnedBySelf(sourceId: UUID): Boolean {
            if (selfId == Messages.NULL_UUID) return false
            if (sourceId == selfId) return true
            val sceneObj = scene.findByFullId(sourceId)
            val props = objectProperties[sourceId]
            val isAvatar = sceneObj?.isAvatar == true ||
                (sourceId in avatarNames && props == null && sceneObj == null)
            val ownerId = when {
                isAvatar -> sourceId

                else -> props?.ownerId?.takeIf { it != Messages.NULL_UUID }
                    ?: sceneObj?.ownerId?.takeIf { it != Messages.NULL_UUID }
                    ?: objectOwners[sourceId]?.takeIf { it != Messages.NULL_UUID }
            }
            val isWornBySelf = selfLocalId != null && sceneObj != null && sceneObj.parentId == selfLocalId
            return ownerId == selfId || isWornBySelf
        }

        return entries.map { entry ->
            val sourceId = entry.sourceObjectId?.takeIf { it != Messages.NULL_UUID }
            val candidateIds = entry.candidateSourceObjectIds
                .filter { it != Messages.NULL_UUID }
                .distinct()
                .ifEmpty { sourceId?.let(::listOf).orEmpty() }

            if (sourceId != null) {
                val sceneObj = scene.findByFullId(sourceId)
                val props = objectProperties[sourceId]
                val isSourceAvatar = sourceId == selfId ||
                    (sceneObj?.isAvatar == true) ||
                    (sourceId in avatarNames && props == null && sceneObj == null)

                val resolvedSourceName = resolveSingleSourceName(sourceId) ?: unknownSourceLabel
                val hasKnownSource = resolvedSourceName != unknownSourceLabel

                val resolvedOwnerId = when {
                    isSourceAvatar -> sourceId

                    else -> props?.ownerId?.takeIf { it != Messages.NULL_UUID }
                        ?: sceneObj?.ownerId?.takeIf { it != Messages.NULL_UUID }
                        ?: objectOwners[sourceId]?.takeIf { it != Messages.NULL_UUID }
                }
                val isWornBySelf = selfLocalId != null && sceneObj != null && sceneObj.parentId == selfLocalId
                val isOwnedBySelf = selfId != Messages.NULL_UUID && (
                    sourceId == selfId ||
                        resolvedOwnerId == selfId ||
                        isWornBySelf
                    )
                val ownerName = when {
                    resolvedOwnerId == null || resolvedOwnerId == selfId -> null
                    isSourceAvatar -> null
                    else -> avatarNames[resolvedOwnerId]?.preferredName()
                }

                val canRevokeOrBlacklist = sourceId != selfId
                val isBlacklisted = sourceId in blacklistedIds

                AnimationExplorerRow(
                    key = "${entry.animationId}_${entry.sequenceId}_${entry.startedAtMs}",
                    animationId = entry.animationId,
                    sequenceId = entry.sequenceId,
                    sourceObjectId = sourceId,
                    sourceName = resolvedSourceName,
                    hasKnownSource = hasKnownSource,
                    ownerName = ownerName,
                    isOwnedBySelf = isOwnedBySelf,
                    isSourceAvatar = isSourceAvatar,
                    priority = priorityLookup(entry.animationId),
                    active = entry.active,
                    startedAtMs = entry.startedAtMs,
                    isPreviewing = activePreviewAnimId == entry.animationId,
                    isBlacklisted = isBlacklisted,
                    canRevokeOrBlacklist = canRevokeOrBlacklist,
                    candidateSourceObjectIds = listOf(sourceId),
                    candidateSourceNames = if (hasKnownSource) listOf(resolvedSourceName) else emptyList(),
                )
            } else {
                val resolvedCandidateNames = candidateIds.mapNotNull(::resolveSingleSourceName).distinct()
                val hasKnownSource = resolvedCandidateNames.isNotEmpty()
                val resolvedSourceName = if (hasKnownSource) {
                    resolvedCandidateNames.joinToString(", ")
                } else {
                    unknownSourceLabel
                }
                val isOwnedBySelf = candidateIds.isNotEmpty() && candidateIds.all(::isSingleSourceOwnedBySelf)

                AnimationExplorerRow(
                    key = "${entry.animationId}_${entry.sequenceId}_${entry.startedAtMs}",
                    animationId = entry.animationId,
                    sequenceId = entry.sequenceId,
                    sourceObjectId = null,
                    sourceName = resolvedSourceName,
                    hasKnownSource = hasKnownSource,
                    ownerName = null,
                    isOwnedBySelf = isOwnedBySelf,
                    isSourceAvatar = false,
                    priority = priorityLookup(entry.animationId),
                    active = entry.active,
                    startedAtMs = entry.startedAtMs,
                    isPreviewing = activePreviewAnimId == entry.animationId,
                    isBlacklisted = false,
                    canRevokeOrBlacklist = false,
                    candidateSourceObjectIds = candidateIds,
                    candidateSourceNames = resolvedCandidateNames,
                )
            }
        }
    }

    /** Filter [rows] by selected [tab] and [hideOwned] toggle. */
    fun filterRows(
        rows: List<AnimationExplorerRow>,
        tab: AnimationExplorerTab,
        hideOwned: Boolean,
    ): List<AnimationExplorerRow> = rows.filter { row ->
        val matchesTab = when (tab) {
            AnimationExplorerTab.ACTIVE -> row.active
            AnimationExplorerTab.RECENT -> true
        }
        val matchesOwnership = !hideOwned || !row.isOwnedBySelf
        matchesTab && matchesOwnership
    }

    /**
     * Fan out [request] for every UUID in [missingIds] before awaiting each non-null [Deferred]
     * concurrently in child coroutines, invoking [onDecoded] incrementally as each animation
     * succeeds while isolating per-item errors and preserving structured cancellation semantics.
     */
    suspend fun <T> fetchMissingAnimations(
        missingIds: List<UUID>,
        request: (UUID) -> Deferred<Result<T>>?,
        onDecoded: () -> Unit,
    ) {
        if (missingIds.isEmpty()) return
        val pending = missingIds.mapNotNull { animId -> request(animId) }
        if (pending.isEmpty()) return
        coroutineScope {
            for (deferred in pending) {
                val _ = launch {
                    val result = try {
                        deferred.await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (result?.isSuccess == true) {
                        onDecoded()
                    }
                }
            }
        }
    }

    /** Format a compact localized relative age label such as `"Just now"`, `"2m ago"`, `"1h ago"`, or `"—"`. */
    fun formatRelativeAge(
        startedAtMs: Long,
        nowMs: Long,
        context: Context,
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): String {
        if (startedAtMs <= 0L) return "—"
        val deltaSec = ((nowMs - startedAtMs) / 1_000L).coerceAtLeast(0L)
        return LocaleFormatters.formatRelativeAgeSeconds(
            elapsedSeconds = deltaSec,
            justNowLabel = context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_JUST_NOW)),
            minutesTemplate = context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_MINUTES_AGO)),
            hoursTemplate = context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_HOURS_AGO)),
            daysTemplate = context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.RELATIVE_AGE_DAYS_AGO)),
            monthsTemplate = null,
            locale = locale,
        )
    }

    private fun AvatarName.preferredName(): String? = displayName.trim().takeIf { it.isNotEmpty() }
        ?: legacyFullName.trim().takeIf { it.isNotEmpty() }
        ?: canonicalUsername.trim().takeIf { it.isNotEmpty() }
}
