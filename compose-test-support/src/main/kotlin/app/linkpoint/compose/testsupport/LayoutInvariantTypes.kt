package app.linkpoint.compose.testsupport

/**
 * Interaction density mode for [LayoutInvariantCore] minimum interactive target sizing.
 *
 * - [TOUCH]: Standard mobile/tablet/wear touch-first 48dp minimum interactive target (default).
 * - [DESKTOP_POINTER]: Compact desktop mouse/keyboard pointer density with a 32dp minimum target.
 */
enum class LayoutInteractionMode(val minTargetDp: Float) {
    TOUCH(48.0f),
    DESKTOP_POINTER(32.0f),
}

/**
 * Independent layout invariant rules enforced by [LayoutInvariantCore].
 */
enum class LayoutInvariantRule(val id: String) {
    STRUCTURAL("structural"),
    HORIZONTAL_OVERFLOW("horizontal_overflow"),
    VERTICAL_CLIPPING("vertical_clipping"),
    MIN_TOUCH_TARGET("min_touch_target"),
    COLLAPSED_NODE("collapsed_node"),
    SIBLING_OVERLAP("sibling_overlap"),
    TEXT_VISUAL_OVERFLOW("text_visual_overflow"),
    TEXT_MID_WORD_WRAP("text_mid_word_wrap"),
}

/**
 * Form-factor posture evaluated by [LayoutInvariantCore] hinge checks without depending on `:app`
 * or `:viewer-ui-state` types.
 */
enum class LayoutPostureKind {
    FLAT,
    BOOK,
    TABLETOP,
}

/**
 * Pixel bounds of a foldable hinge or fold crease used by [LayoutInvariantCore] hinge checks.
 */
data class LayoutHingeBoundsPx(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = width <= 0 || height <= 0
}

/**
 * Structured layout violation emitted by [LayoutInvariantCore] and keyed deterministically
 * for layout invariant assertions and baseline ratchets.
 */
data class LayoutInvariantViolation(
    val screenId: String,
    val screenDisplayName: String,
    val configName: String,
    val rule: LayoutInvariantRule,
    val nodeDescriptor: String,
    val detail: String,
    val cellLabel: String,
) {
    val baselineKey: String
        get() = "$screenId|$configName|${rule.id}|$nodeDescriptor"

    fun formatMessage(): String = "$cellLabel: [${rule.id}] $detail"
}
