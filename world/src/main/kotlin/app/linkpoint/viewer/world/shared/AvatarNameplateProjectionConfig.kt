package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateDefaults
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.core.scene.NameplateAccentKind
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import java.util.UUID

/** Resolved accent category and optional explicit ARGB tint for a single avatar nameplate. */
data class AvatarNameplateAccent(
    val kind: NameplateAccentKind = NameplateAccentKind.NONE,
    val colorArgb: Int? = null,
) {
    companion object {
        val NONE = AvatarNameplateAccent()
        val SELF = AvatarNameplateAccent(kind = NameplateAccentKind.SELF)
        val FRIEND = AvatarNameplateAccent(kind = NameplateAccentKind.FRIEND)
    }
}

/**
 * Atomic snapshot of avatar nameplate projection preferences passed from UI/host to the
 * backend-agnostic [SharedProjectedWorldLabelCoordinator] and [WorldLabelProjector].
 */
data class AvatarNameplateRenderConfig(
    val mode: AvatarNameplateMode = AvatarNameplateMode.ON,
    val briefDurationMs: Long = AvatarNameplateDefaults.DEFAULT_BRIEF_SECONDS * 1_000L,
    val groupTitleMode: AvatarGroupTitleMode = AvatarGroupTitleMode.ALL,
    val showOwnNameplate: Boolean = false,
    val highlightFriends: Boolean = true,
    val colorizeContactSets: Boolean = true,
    val accentResolver: (avatarId: UUID?, isSelf: Boolean) -> AvatarNameplateAccent = { _, isSelf ->
        if (isSelf) AvatarNameplateAccent.SELF else AvatarNameplateAccent.NONE
    },
    val nameVisibilityResolver: (avatarId: UUID?, isSelf: Boolean) -> Boolean = { _, _ -> true },
) {
    companion object {
        val DEFAULT = AvatarNameplateRenderConfig()

        /**
         * Resolves Contact Set, friend, or self accent styling for a resident while keeping
         * blocked/muted residents uncolored per [ContactSets] rules.
         */
        fun resolveResidentAccent(
            avatarId: UUID?,
            isSelf: Boolean,
            contactSetState: ContactSetState,
            friendIds: Set<UUID>,
            blockedIds: Set<UUID>,
            highlightFriends: Boolean,
            colorizeContactSets: Boolean,
        ): AvatarNameplateAccent {
            if (isSelf) return AvatarNameplateAccent.SELF
            if (avatarId == null) return AvatarNameplateAccent.NONE
            val isBlocked = avatarId in blockedIds
            if (isBlocked) return AvatarNameplateAccent.NONE
            if (colorizeContactSets) {
                val resolved = ContactSets.resolve(
                    state = contactSetState,
                    residentId = avatarId,
                    isBlocked = false,
                )
                val setColor = resolved.colorArgb
                if (setColor != null) {
                    return AvatarNameplateAccent(
                        kind = NameplateAccentKind.CONTACT_SET,
                        colorArgb = setColor.toInt(),
                    )
                }
            }
            if (highlightFriends && avatarId in friendIds) {
                return AvatarNameplateAccent.FRIEND
            }
            return AvatarNameplateAccent.NONE
        }
    }
}

/**
 * Computes the alpha (`0f..1f`) for an avatar nameplate in [AvatarNameplateMode.BRIEFLY] mode given
 * [elapsedMs] since its last reveal event and total [durationMs]. Holds full opacity before fading
 * smoothly over the final window.
 */
fun computeBriefNameplateAlpha(
    elapsedMs: Long,
    durationMs: Long,
): Float {
    if (durationMs <= 0L) return 0f
    if (elapsedMs < 0L) return 1f
    if (elapsedMs >= durationMs) return 0f
    val fadeWindowMs = minOf(1_500L, durationMs / 3L).coerceAtLeast(1L)
    val holdMs = (durationMs - fadeWindowMs).coerceAtLeast(0L)
    if (elapsedMs <= holdMs) return 1f
    return ((durationMs - elapsedMs).toFloat() / fadeWindowMs.toFloat()).coerceIn(0f, 1f)
}
