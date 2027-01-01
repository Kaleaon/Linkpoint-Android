package app.linkpoint.viewer.theme

/**
 * Canonical adaptive split-cockpit sizing contract tokens synchronized with
 * `app/src/main/design-tokens/skin-contracts.v2.json` (`adaptiveLayouts.adaptiveSplitCockpit`)
 * and `linkpoint-design/docs/form-factor-tokens.v1.json` (`desktopAndSpatial.adaptiveSplitCockpit`).
 */
object AdaptiveSplitCockpitTokens {
    /** Minimum post-rail viewport width (dp) for `WIDE_HORIZONTAL` two-pane splits. */
    const val WIDE_LAYOUT_MIN_WIDTH_DP: Float = 840f

    /** Minimum secondary split pane width (dp) when unobstructed span permits. */
    const val MIN_PANE_WIDTH_DP: Float = 320f

    /** Maximum secondary split pane width (dp) on wide landscape tablets. */
    const val MAX_PANE_WIDTH_DP: Float = 420f

    /** Preferred secondary split pane fraction of the unobstructed post-rail span. */
    const val PREFERRED_PANE_FRACTION: Float = 0.36f

    /** Maximum secondary split pane fraction of the unobstructed post-rail span. */
    const val MAX_VIEWPORT_FRACTION: Float = 0.50f
}
