package app.linkpoint.viewer.layout

/**
 * Pure desktop floater geometry constants and clamping helpers shared between
 * `:viewer-ui-components` and `:viewer-host` without pulling `LayoutPackStateController`
 * into shared Compose UI modules.
 */
object FloaterGeometryHelpers {
    /** Default portrait phone viewport in dp before runtime layout measurement. */
    val DEFAULT_PHONE_VIEWPORT: LpViewport = LpViewport(widthDp = 412, heightDp = 915)

    /** Minimum floating window width in dp (Desktop window-manager contract). */
    const val MIN_FLOATER_WIDTH_DP: Int = LpLayoutModel.MIN_FLOATER_WIDTH_DP

    /** Minimum floating window height in dp (Desktop window-manager contract). */
    const val MIN_FLOATER_HEIGHT_DP: Int = LpLayoutModel.MIN_FLOATER_HEIGHT_DP

    /** Default shaded title bar height in dp (matches `DesktopAdaptation.DEFAULT`). */
    const val DEFAULT_SHADED_HEADER_HEIGHT_DP: Int = LpLayoutModel.DEFAULT_SHADED_HEADER_HEIGHT_DP

    /**
     * Enforces minimum floater dimensions ([MIN_FLOATER_WIDTH_DP] x [MIN_FLOATER_HEIGHT_DP],
     * capped by the live [viewport]) and clamps the resulting rectangle inside [viewport]
     * using [LpLayoutModel.clampFloatRect]. When [shaded] is true, vertical clamping uses
     * [headerHeightDp] while preserving the unshaded `heightDp`.
     */
    fun enforceFloaterRect(
        rect: LpRect,
        viewport: LpViewport,
        shaded: Boolean = false,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpRect = LpLayoutModel.enforceFloaterRect(
        rect = rect,
        viewport = viewport,
        shaded = shaded,
        headerHeightDp = headerHeightDp,
    )
}
