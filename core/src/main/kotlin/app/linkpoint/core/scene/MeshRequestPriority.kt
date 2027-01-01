package app.linkpoint.core.scene

/**
 * Structured priority key for mesh HTTP Range downloads and background LOD decodes.
 *
 * Ordering is ascending (smaller values acquire permits first):
 * 1. Discrete [tier] (`SELF_AVATAR` -> `OTHER_AVATAR_OR_HUD` -> `WORLD_FOREGROUND` -> `WORLD_DISTANT`)
 * 2. Higher [screenRadiusScore] (`meshRadius / max(distanceMeters, 1f)`) first
 * 3. Shorter [distanceMeters] first
 */
data class MeshRequestPriority(
    val tier: Tier,
    val distanceMeters: Float = 0f,
    val meshRadiusMeters: Float = 1f,
    val fovZoomMultiplier: Float = 1f,
) : Comparable<MeshRequestPriority> {
    enum class Tier(val rank: Int) {
        SELF_AVATAR(0),
        OTHER_AVATAR_OR_HUD(1),
        WORLD_FOREGROUND(2),
        WORLD_DISTANT(3),
    }

    val safeDistanceMeters: Float =
        if (distanceMeters.isFinite() && distanceMeters >= 0f) distanceMeters else Float.MAX_VALUE

    val safeMeshRadiusMeters: Float =
        if (meshRadiusMeters.isFinite() && meshRadiusMeters > 0f) meshRadiusMeters else 0f

    val safeFovZoomMultiplier: Float =
        if (fovZoomMultiplier.isFinite() && fovZoomMultiplier > 0f) fovZoomMultiplier else 1f

    /** Projected screen-radius score: `(meshRadius * fovZoomMultiplier) / max(distance, 1f)`. Higher = visually larger. */
    val screenRadiusScore: Float =
        (safeMeshRadiusMeters * safeFovZoomMultiplier) / maxOf(safeDistanceMeters, 1f)

    /** True for avatar/HUD tiers eligible to use reserved high-priority permits. */
    val isHighPriority: Boolean
        get() = tier == Tier.SELF_AVATAR || tier == Tier.OTHER_AVATAR_OR_HUD

    override fun compareTo(other: MeshRequestPriority): Int {
        val tierCmp = tier.rank.compareTo(other.tier.rank)
        if (tierCmp != 0) return tierCmp
        val scoreCmp = other.screenRadiusScore.compareTo(screenRadiusScore)
        if (scoreCmp != 0) return scoreCmp
        return safeDistanceMeters.compareTo(other.safeDistanceMeters)
    }

    /** Returns the higher-urgency (smaller) priority between `this` and [other]. */
    fun maxUrgency(other: MeshRequestPriority): MeshRequestPriority = if (this <= other) this else other

    companion object {
        const val FOREGROUND_DISTANCE_METERS: Float = 48f

        val SELF_AVATAR_DEFAULT = MeshRequestPriority(
            tier = Tier.SELF_AVATAR,
            distanceMeters = 0f,
            meshRadiusMeters = 1f,
        )

        val OTHER_AVATAR_OR_HUD_DEFAULT = MeshRequestPriority(
            tier = Tier.OTHER_AVATAR_OR_HUD,
            distanceMeters = 0f,
            meshRadiusMeters = 1f,
        )

        val WORLD_FOREGROUND_DEFAULT = MeshRequestPriority(
            tier = Tier.WORLD_FOREGROUND,
            distanceMeters = 16f,
            meshRadiusMeters = 1f,
        )

        val WORLD_DISTANT_DEFAULT = MeshRequestPriority(
            tier = Tier.WORLD_DISTANT,
            distanceMeters = 128f,
            meshRadiusMeters = 1f,
        )

        /** Backward-compatible mapping for legacy `highPriority: Boolean` callers. */
        fun fromHighPriority(highPriority: Boolean): MeshRequestPriority = if (highPriority) OTHER_AVATAR_OR_HUD_DEFAULT else WORLD_DISTANT_DEFAULT

        /** Computes a continuous priority key from avatar ownership, distance, mesh radius, and camera FOV. */
        fun forSceneObject(
            isSelfAvatar: Boolean,
            isOtherAvatarOrHud: Boolean,
            distanceMeters: Float,
            meshRadiusMeters: Float,
            foregroundDistanceMeters: Float = FOREGROUND_DISTANCE_METERS,
            fovDegrees: Float = CameraRig.DEFAULT_FOV_DEGREES,
            maxFovZoomMultiplier: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER,
            allowForegroundPriorityBoost: Boolean = true,
        ): MeshRequestPriority {
            val safeDist = if (distanceMeters.isFinite() && distanceMeters >= 0f) distanceMeters else Float.MAX_VALUE
            val zoom = MeshLod.fovZoomMultiplier(fovDegrees, maxZoomMultiplier = maxFovZoomMultiplier)
            val foregroundZoomScale = if (allowForegroundPriorityBoost) maxOf(zoom, 1f) else 1f
            val effectiveForegroundDistance = foregroundDistanceMeters * foregroundZoomScale
            val tier = when {
                isSelfAvatar -> Tier.SELF_AVATAR
                isOtherAvatarOrHud -> Tier.OTHER_AVATAR_OR_HUD
                safeDist < effectiveForegroundDistance -> Tier.WORLD_FOREGROUND
                else -> Tier.WORLD_DISTANT
            }
            return MeshRequestPriority(
                tier = tier,
                distanceMeters = safeDist,
                meshRadiusMeters = meshRadiusMeters,
                fovZoomMultiplier = zoom,
            )
        }
    }
}
