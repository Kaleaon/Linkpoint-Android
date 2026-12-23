package app.linkpoint.viewer.voice

/**
 * Spatial presentation mode for live voice captions, independent of [VoiceCaptionDisplayMode]
 * translation formatting.
 */
enum class VoiceCaptionLayoutMode {
    BAR_ONLY,
    SPATIAL_AND_EDGE,
    BOTH,
    ;

    val showsSpatialBubbles: Boolean
        get() = this == SPATIAL_AND_EDGE || this == BOTH

    val showsEdgePills: Boolean
        get() = this == SPATIAL_AND_EDGE || this == BOTH

    val showsCaptionBarLines: Boolean
        get() = this == BAR_ONLY || this == BOTH

    fun next(): VoiceCaptionLayoutMode = when (this) {
        SPATIAL_AND_EDGE -> BOTH
        BOTH -> BAR_ONLY
        BAR_ONLY -> SPATIAL_AND_EDGE
    }
}
