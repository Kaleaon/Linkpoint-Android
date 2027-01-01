package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import java.util.Locale
import kotlin.math.abs

/**
 * Interaction density mode for [LayoutInvariantChecker] minimum interactive target sizing.
 *
 * - [TOUCH]: Standard mobile/tablet touch-first 48dp minimum interactive target (default).
 * - [DESKTOP_POINTER]: Compact desktop mouse/keyboard pointer density with a 32dp minimum target.
 */
enum class LayoutInteractionMode(val minTargetDp: Float) {
    TOUCH(48.0f),
    DESKTOP_POINTER(32.0f),
}

/**
 * Independent layout invariant rules enforced by [LayoutInvariantChecker].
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
 * Structured layout violation emitted by [LayoutInvariantChecker] and keyed deterministically
 * for the checked-in baseline ratchet in [LayoutInvariantBaseline].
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

/**
 * Modular scoped-bounds layout invariant engine with independent rule passes:
 * 1. Scoped horizontal bounds & clipping (tightened to `non_world_split_primary_pane` and
 *    `non_world_split_secondary_pane` in `BOOK` and `WIDE_HORIZONTAL` splits).
 * 2. Scoped vertical scroll bounds & inner clipping (propagating the nearest vertical scroll
 *    container's visible viewport rather than disabling vertical checks across scrollable subtrees).
 * 3. Collapsed and fully clipped-out node detection separated from the visibility guard.
 * 4. Sibling bounding-box overlap detection with explicit tag-based opt-outs for intentional
 *    overlay containers (badges, HUD layers, floating overlays).
 * 5. Text visual overflow detection via [SemanticsActions.GetTextLayoutResult], distinguishing
 *    unexpected clipping from explicitly opt-in [TextOverflow.Ellipsis] labels.
 * 6. Minimum 48dp interactive touch-target enforcement.
 */
object LayoutInvariantChecker {

    private const val OVERFLOW_TOLERANCE_DP = 1.5f
    private const val HORIZONTAL_CLIP_TOLERANCE_DP = 1.5f
    private const val VERTICAL_CLIP_TOLERANCE_DP = 2.0f
    private const val MIN_TOUCH_TARGET_DP = 48.0f
    private const val TOUCH_TARGET_TOLERANCE_DP = 0.5f
    private const val SIBLING_OVERLAP_TOLERANCE_DP = 2.0f
    private const val TEXT_OVERFLOW_TOLERANCE_DP = 2.0f
    internal const val MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP = 72.0f

    private const val SPLIT_PRIMARY_PANE_TAG = "non_world_split_primary_pane"
    private const val SPLIT_SECONDARY_PANE_TAG = "non_world_split_secondary_pane"
    private const val WORLD_SPLIT_PRIMARY_PANE_TAG = "world_split_primary_pane"
    private const val WORLD_SPLIT_SECONDARY_PANE_TAG = "world_split_secondary_pane"
    private const val LOGIN_SPLIT_PRIMARY_PANE_TAG = "login_split_primary_pane"
    private const val LOGIN_SPLIT_SECONDARY_PANE_TAG = "login_split_secondary_pane"

    private val HOST_ROOT_TAG_PREFIXES = listOf(
        OverlayRegistry.HOST_ROOT_TAG_PREFIX,
        CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX,
        "overlay_matrix_root_",
    )

    private val OVERLAY_OPT_OUT_SUBSTRINGS = listOf(
        "allow_overlap",
        "allow_sibling_overlap",
        "pipboy_crt_scanline_overlay",
        "world_lookat_crosshair_overlay",
        "world_projected_label_overlay",
        "world_hud_loupe_overlay",
        "viewport_gizmo_overlay",
        "viewport_look_compare_overlay",
        "snapshot_preview_split_overlay",
        "world_ar_passthrough_overlay",
        "world_chat_fading_overlay",
        "badge",
        "floating",
        "fab",
        "world_viewport",
        "world_canvas",
        "world_surface_view",
        "minimap",
        "dpad",
        "joystick",
        "world_radial_cancel_hub",
        "map_tile_",
        "pip_",
        "tooltip",
        "snackbar",
        "scrim",
        "backdrop",
        "map_inspector_handle",
        "adaptive_rail_overflow",
    )

    private val TEXT_OVERFLOW_OPT_OUT_SUBSTRINGS = listOf(
        "allow_text_overflow",
        "allow_mid_word_wrap",
        "ellipsized",
    )

    private val UUID_TOKEN_REGEX = Regex(
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$",
    )

    private data class FloatRangeDp(val start: Float, val end: Float) {
        val span: Float get() = end - start

        fun intersect(other: FloatRangeDp): FloatRangeDp = FloatRangeDp(maxOf(start, other.start), minOf(end, other.end))
    }

    private data class TraversalScope(
        val cellLabel: String,
        val screenId: String,
        val screenDisplayName: String,
        val configName: String,
        val viewportWidthDp: Float,
        val viewportHeightDp: Float,
        val pxPerDp: Float,
        val primaryControlTags: Set<String>,
        val activeHorizontalBoundsDp: FloatRangeDp,
        val activeVerticalBoundsDp: FloatRangeDp,
        val horizontalScrollViewportDp: FloatRangeDp?,
        val verticalScrollViewportDp: FloatRangeDp?,
        val inHorizontalScroll: Boolean,
        val inVerticalScroll: Boolean,
        val inPannableViewport: Boolean,
        val inOverlayOptOut: Boolean,
        val hasSatisfiedClickableAncestor: Boolean,
        val minTouchTargetDp: Float = MIN_TOUCH_TARGET_DP,
        val isPopupRoot: Boolean = false,
        val inCriticalControl: Boolean = false,
        val checkMidWordWrap: Boolean = false,
    )

    private data class NodeMetrics(
        val node: SemanticsNode,
        val tag: String?,
        val descriptor: String,
        val widthDp: Float,
        val heightDp: Float,
        val effectiveTouchWidthDp: Float,
        val effectiveTouchHeightDp: Float,
        val unclippedLeftDp: Float,
        val unclippedTopDp: Float,
        val unclippedRightDp: Float,
        val unclippedBottomDp: Float,
        val visibleLeftDp: Float,
        val visibleTopDp: Float,
        val visibleRightDp: Float,
        val visibleBottomDp: Float,
        val visibleWidthDp: Float,
        val visibleHeightDp: Float,
        val isInteractive: Boolean,
        val hasNonBlankText: Boolean,
        val hasEditableText: Boolean,
        val isPrimaryControl: Boolean,
        val isLeafOrContentControl: Boolean,
        val meetsMinTouchTarget: Boolean,
        val isVisible: Boolean,
        val isOverlayOptOutNode: Boolean,
    )

    /**
     * Resolves the topmost (foreground) [isDialog] interaction when one or more dialogs are open,
     * falling back to `composeRule.onRoot(...)` when no dialog is present.
     */
    fun resolveTopmostDialogOrRootInteraction(
        composeRule: ComposeContentTestRule,
        useUnmergedTree: Boolean = false,
    ): SemanticsNodeInteraction {
        val dialogs = composeRule.onAllNodes(isDialog(), useUnmergedTree = useUnmergedTree).fetchSemanticsNodes()
        return if (dialogs.isNotEmpty()) {
            composeRule.onAllNodes(isDialog(), useUnmergedTree = useUnmergedTree)[dialogs.lastIndex]
        } else {
            composeRule.onRoot(useUnmergedTree = useUnmergedTree)
        }
    }

    /**
     * Resolves the topmost (foreground) [isDialog] semantics node when one or more dialogs are
     * open, falling back to `composeRule.onRoot(...)` when no dialog is present.
     */
    fun resolveTopmostDialogOrRootNode(
        composeRule: ComposeContentTestRule,
        useUnmergedTree: Boolean = true,
    ): SemanticsNode {
        val dialogs = composeRule.onAllNodes(isDialog(), useUnmergedTree = useUnmergedTree).fetchSemanticsNodes()
        return if (dialogs.isNotEmpty()) {
            dialogs.last()
        } else {
            composeRule.onRoot(useUnmergedTree = useUnmergedTree).fetchSemanticsNode()
        }
    }

    fun collectSurfaceViolations(
        composeRule: ComposeContentTestRule,
        surfaceId: String,
        surfaceDisplayName: String,
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        rootNode: SemanticsNode? = null,
        useDialogRootIfPresent: Boolean = false,
        fontScale: Float = 1.0f,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        interactionMode: LayoutInteractionMode = LayoutInteractionMode.TOUCH,
        checkMidWordWrap: Boolean = viewportWidthDp < 360f || fontScale >= 1.5f,
        imeBottomDp: Float = 0f,
        hingeBoundsPx: HingeBoundsPx? = null,
    ): List<LayoutInvariantViolation> {
        val violations = mutableListOf<LayoutInvariantViolation>()
        val cellLabel = "[screen=$surfaceId ($surfaceDisplayName), config=$configName, " +
            "viewport=${viewportWidthDp.toInt()}x${viewportHeightDp.toInt()}dp, " +
            "posture=$postureKind, fontScale=${fontScale}x, dir=$layoutDirection]"

        fun addViolation(
            rule: LayoutInvariantRule,
            nodeDescriptor: String,
            detail: String,
        ) {
            violations += LayoutInvariantViolation(
                screenId = surfaceId,
                screenDisplayName = surfaceDisplayName,
                configName = configName,
                rule = rule,
                nodeDescriptor = nodeDescriptor,
                detail = detail,
                cellLabel = cellLabel,
            )
        }

        val targetRootNode = rootNode ?: if (useDialogRootIfPresent) {
            resolveTopmostDialogOrRootNode(composeRule, useUnmergedTree = true)
        } else {
            composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
        }

        val pxPerDp = composeRule.density.density.takeIf { it > 0f } ?: 1f
        val rootWidthDp = targetRootNode.size.width / pxPerDp
        val rootHeightDp = targetRootNode.size.height / pxPerDp
        val rootDescriptor = describeSemanticsNode(targetRootNode, siblingIndex = 0)
        if (rootWidthDp <= 0f || rootHeightDp <= 0f) {
            addViolation(
                rule = LayoutInvariantRule.COLLAPSED_NODE,
                nodeDescriptor = rootDescriptor,
                detail = "surface root has zero bounds (${formatDp(rootWidthDp)}x${formatDp(rootHeightDp)}dp)",
            )
        }
        val isPopupRoot = targetRootNode.config.contains(SemanticsProperties.IsPopup)
        val rootLeftDp = targetRootNode.positionInRoot.x / pxPerDp
        val rootRightDp = rootLeftDp + rootWidthDp
        val rootHorizontalBoundsDp = if (isPopupRoot && rootWidthDp > 0f) {
            if (rootWidthDp > viewportWidthDp + OVERFLOW_TOLERANCE_DP) {
                addViolation(
                    rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                    nodeDescriptor = rootDescriptor,
                    detail = "popup surface root wider than viewport " +
                        "(width=${formatDp(rootWidthDp)}dp, viewportWidthDp=$viewportWidthDp)",
                )
            }
            FloatRangeDp(rootLeftDp, rootRightDp)
        } else {
            if (rootLeftDp < -OVERFLOW_TOLERANCE_DP || rootRightDp > viewportWidthDp + OVERFLOW_TOLERANCE_DP) {
                addViolation(
                    rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                    nodeDescriptor = rootDescriptor,
                    detail = "surface root horizontally overflows viewport " +
                        "(unclipped=[${formatDp(rootLeftDp)}..${formatDp(rootRightDp)}]dp, " +
                        "viewportWidthDp=$viewportWidthDp)",
                )
            }
            FloatRangeDp(0f, viewportWidthDp)
        }

        val visibleHeightDp = (viewportHeightDp - imeBottomDp).coerceAtLeast(0f)
        val rootScope = TraversalScope(
            cellLabel = cellLabel,
            screenId = surfaceId,
            screenDisplayName = surfaceDisplayName,
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            pxPerDp = pxPerDp,
            primaryControlTags = emptySet(),
            activeHorizontalBoundsDp = rootHorizontalBoundsDp,
            activeVerticalBoundsDp = FloatRangeDp(0f, visibleHeightDp),
            horizontalScrollViewportDp = null,
            verticalScrollViewportDp = null,
            inHorizontalScroll = false,
            inVerticalScroll = false,
            inPannableViewport = false,
            inOverlayOptOut = false,
            hasSatisfiedClickableAncestor = false,
            minTouchTargetDp = interactionMode.minTargetDp,
            isPopupRoot = isPopupRoot,
            checkMidWordWrap = checkMidWordWrap,
        )

        if (postureKind == DevicePostureKind.BOOK || postureKind == DevicePostureKind.TABLETOP) {
            verifyOverlayHingeInvariants(
                targetRootNode = targetRootNode,
                postureKind = postureKind,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                visibleHeightDp = visibleHeightDp,
                pxPerDp = pxPerDp,
                hingeBoundsPx = hingeBoundsPx,
                addViolation = ::addViolation,
            )
        }

        walkSemanticsTree(
            node = targetRootNode,
            siblingIndex = 0,
            scope = rootScope,
            violations = violations,
        )

        return violations
    }

    fun collectViolations(
        composeRule: ComposeContentTestRule,
        entry: CatalogScreenEntry,
        config: FormFactorMatrixConfig,
    ): List<LayoutInvariantViolation> {
        val violations = mutableListOf<LayoutInvariantViolation>()
        val cellLabel = "[screen=${entry.id} (${entry.displayName}), config=${config.name}, " +
            "viewport=${config.viewportWidthDp.toInt()}x${config.viewportHeightDp.toInt()}dp, " +
            "posture=${config.postureKind}, fontScale=${config.fontScale}x]"

        fun addViolation(
            rule: LayoutInvariantRule,
            nodeDescriptor: String,
            detail: String,
        ) {
            violations += LayoutInvariantViolation(
                screenId = entry.id,
                screenDisplayName = entry.displayName,
                configName = config.name,
                rule = rule,
                nodeDescriptor = nodeDescriptor,
                detail = detail,
                cellLabel = cellLabel,
            )
        }

        val hostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${entry.id}"
        val hostNodes = composeRule.onAllNodesWithTag(hostTag, useUnmergedTree = true).fetchSemanticsNodes()
        if (hostNodes.isEmpty()) {
            addViolation(
                rule = LayoutInvariantRule.STRUCTURAL,
                nodeDescriptor = "tag='$hostTag'",
                detail = "missing host root node '$hostTag'",
            )
            return violations
        }
        val hostBounds = composeRule.onNodeWithTag(hostTag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        if (hostBounds.width.value <= 0f || hostBounds.height.value <= 0f) {
            addViolation(
                rule = LayoutInvariantRule.COLLAPSED_NODE,
                nodeDescriptor = "tag='$hostTag'",
                detail = "host root has zero bounds ($hostBounds)",
            )
        }
        if (hostBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
            hostBounds.right.value > config.viewportWidthDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                nodeDescriptor = "tag='$hostTag'",
                detail = "host root horizontally overflows viewport " +
                    "(bounds=$hostBounds, viewportWidthDp=${config.viewportWidthDp})",
            )
        }

        val primaryNodes = composeRule
            .onAllNodesWithTag(entry.primaryRootTag, useUnmergedTree = true)
            .fetchSemanticsNodes()
        if (primaryNodes.isEmpty()) {
            addViolation(
                rule = LayoutInvariantRule.STRUCTURAL,
                nodeDescriptor = "tag='${entry.primaryRootTag}'",
                detail = "primary root tag '${entry.primaryRootTag}' not found in semantics tree",
            )
        } else {
            val primaryBounds = composeRule
                .onAllNodesWithTag(entry.primaryRootTag, useUnmergedTree = true)
                .onFirst()
                .getUnclippedBoundsInRoot()
            if (primaryBounds.width.value <= 0f || primaryBounds.height.value <= 0f) {
                addViolation(
                    rule = LayoutInvariantRule.COLLAPSED_NODE,
                    nodeDescriptor = "tag='${entry.primaryRootTag}'",
                    detail = "primary root '${entry.primaryRootTag}' has zero bounds ($primaryBounds)",
                )
            }
            if (primaryBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
                primaryBounds.right.value > config.viewportWidthDp + OVERFLOW_TOLERANCE_DP
            ) {
                addViolation(
                    rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                    nodeDescriptor = "tag='${entry.primaryRootTag}'",
                    detail = "primary root '${entry.primaryRootTag}' horizontally overflows viewport " +
                        "(bounds=$primaryBounds, viewportWidthDp=${config.viewportWidthDp})",
                )
            }
        }

        for (controlTag in entry.primaryControlTags) {
            val controlNodes = composeRule
                .onAllNodesWithTag(controlTag, useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (controlNodes.isEmpty()) {
                addViolation(
                    rule = LayoutInvariantRule.STRUCTURAL,
                    nodeDescriptor = "tag='$controlTag'",
                    detail = "primary control tag '$controlTag' not found in semantics tree",
                )
            } else {
                val controlBounds = composeRule
                    .onAllNodesWithTag(controlTag, useUnmergedTree = true)
                    .onFirst()
                    .getUnclippedBoundsInRoot()
                if (controlBounds.width.value <= 0f || controlBounds.height.value <= 0f) {
                    addViolation(
                        rule = LayoutInvariantRule.COLLAPSED_NODE,
                        nodeDescriptor = "tag='$controlTag'",
                        detail = "primary control '$controlTag' has zero bounds ($controlBounds)",
                    )
                }
                if (controlBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
                    controlBounds.right.value > config.viewportWidthDp + OVERFLOW_TOLERANCE_DP
                ) {
                    addViolation(
                        rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                        nodeDescriptor = "tag='$controlTag'",
                        detail = "primary control '$controlTag' horizontally overflows viewport " +
                            "(bounds=$controlBounds, viewportWidthDp=${config.viewportWidthDp})",
                    )
                }
            }
        }

        val hostNode = hostNodes.first()
        val pxPerDp = if (hostBounds.width.value > 0f && hostNode.size.width > 0) {
            hostNode.size.width / hostBounds.width.value
        } else {
            1f
        }

        val isWorldSplitHost = config.useSplitHost && entry.id == "world"
        val isNonWorldSplitHost = config.useSplitHost && entry.splitDestination != null
        val isLoginSplitHost = entry.id == "login" &&
            (config.postureKind == DevicePostureKind.BOOK || config.postureKind == DevicePostureKind.TABLETOP)
        val usesSplit = isNonWorldSplitHost || isWorldSplitHost || isLoginSplitHost
        val primaryPaneTag = when {
            isWorldSplitHost -> WORLD_SPLIT_PRIMARY_PANE_TAG
            isLoginSplitHost -> LOGIN_SPLIT_PRIMARY_PANE_TAG
            else -> SPLIT_PRIMARY_PANE_TAG
        }
        val secondaryPaneTag = when {
            isWorldSplitHost -> WORLD_SPLIT_SECONDARY_PANE_TAG
            isLoginSplitHost -> LOGIN_SPLIT_SECONDARY_PANE_TAG
            else -> SPLIT_SECONDARY_PANE_TAG
        }
        val flatSplitMode = if (usesSplit && config.postureKind == DevicePostureKind.FLAT) {
            resolveNonWorldSplitMode(
                availWidthDp = config.viewportWidthDp,
                posture = WindowPostureState.FLAT,
                availHeightDp = config.viewportHeightDp,
            )
        } else {
            SplitCockpitMode.NONE
        }
        if (usesSplit && config.postureKind == DevicePostureKind.BOOK) {
            val isCollapsedWorldBook = isWorldSplitHost && !config.sidePaneVisible
            val bookPrimaryPaneTag = if (isCollapsedWorldBook) entry.primaryRootTag else primaryPaneTag
            verifyBookHingeInvariants(
                composeRule = composeRule,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                sidePaneVisible = if (isLoginSplitHost) true else config.sidePaneVisible,
                useShellChrome = if (isLoginSplitHost) false else config.useShellChrome,
                primaryPaneTag = bookPrimaryPaneTag,
                secondaryPaneTag = secondaryPaneTag,
                hingeBoundsPx = config.hingeBoundsPx,
                pxPerDp = pxPerDp,
                addViolation = ::addViolation,
            )
        } else if (usesSplit && config.postureKind == DevicePostureKind.TABLETOP) {
            // LoginScreen swaps panes in tabletop posture (splash panel on top, login form on bottom),
            // except during tabletop IME auto-collapse when FoldableTwoPaneScaffold promotes the primary
            // login form above the hinge and collapses the splash panel.
            val isCollapsedWorldTabletop = isWorldSplitHost && !config.sidePaneVisible
            val isTabletopImeAutoCollapse = config.imeBottomDp > 0f && run {
                val (_, fallbackHingeBottomDp) = resolveFallbackTabletopHingeRangeDp(
                    viewportHeightDp = config.viewportHeightDp,
                    hingeBoundsPx = config.hingeBoundsPx,
                    pxPerDp = pxPerDp,
                )
                ((config.viewportHeightDp - config.imeBottomDp).coerceAtLeast(0f) - fallbackHingeBottomDp) < 120f
            }
            val tabletopTopPaneTag = when {
                isLoginSplitHost && !isTabletopImeAutoCollapse -> secondaryPaneTag
                isCollapsedWorldTabletop -> entry.primaryRootTag
                else -> primaryPaneTag
            }
            val tabletopBottomPaneTag = if (isLoginSplitHost && !isTabletopImeAutoCollapse) primaryPaneTag else secondaryPaneTag
            verifyTabletopHingeInvariants(
                composeRule = composeRule,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                sidePaneVisible = if (isLoginSplitHost) true else config.sidePaneVisible,
                useShellChrome = if (isLoginSplitHost) false else config.useShellChrome,
                primaryPaneTag = tabletopTopPaneTag,
                secondaryPaneTag = tabletopBottomPaneTag,
                expectToggleBar = !isWorldSplitHost && !isLoginSplitHost,
                hingeBoundsPx = config.hingeBoundsPx,
                pxPerDp = pxPerDp,
                addViolation = ::addViolation,
            )
        } else if (!usesSplit && config.postureKind == DevicePostureKind.BOOK) {
            verifyNonSplitBookHingeInvariants(
                composeRule = composeRule,
                hostNode = hostNode,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                useShellChrome = config.useShellChrome,
                hingeBoundsPx = config.hingeBoundsPx,
                pxPerDp = pxPerDp,
                addViolation = ::addViolation,
            )
        } else if (!usesSplit && config.postureKind == DevicePostureKind.TABLETOP) {
            verifyNonSplitTabletopHingeInvariants(
                composeRule = composeRule,
                hostNode = hostNode,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                useShellChrome = config.useShellChrome,
                hingeBoundsPx = config.hingeBoundsPx,
                pxPerDp = pxPerDp,
                addViolation = ::addViolation,
            )
        } else if (flatSplitMode == SplitCockpitMode.WIDE_HORIZONTAL) {
            verifyWideSplitInvariants(
                composeRule = composeRule,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                topInsetDp = config.activeTopInsetDp,
                bottomInsetDp = config.navigationBarBottomDp,
                primaryPaneTag = primaryPaneTag,
                secondaryPaneTag = secondaryPaneTag,
                addViolation = ::addViolation,
            )
        } else if (flatSplitMode == SplitCockpitMode.PORTRAIT_STACKED) {
            verifyPortraitStackedSplitInvariants(
                composeRule = composeRule,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                topInsetDp = config.activeTopInsetDp,
                bottomInsetDp = config.navigationBarBottomDp,
                primaryPaneTag = primaryPaneTag,
                secondaryPaneTag = secondaryPaneTag,
                addViolation = ::addViolation,
            )
        } else if (config.postureKind == DevicePostureKind.FLAT &&
            config.viewportHeightDp < COMPACT_HEIGHT_MIN_DP
        ) {
            val toggleRailNodes = composeRule
                .onAllNodesWithTag("non_world_side_pane_toggle", useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (toggleRailNodes.isNotEmpty()) {
                addViolation(
                    rule = LayoutInvariantRule.STRUCTURAL,
                    nodeDescriptor = "tag='non_world_side_pane_toggle'",
                    detail = "compact-height landscape phone unexpectedly mounted 'non_world_side_pane_toggle'",
                )
            }
        }

        val visibleHeightDp = (config.viewportHeightDp - config.imeBottomDp).coerceAtLeast(0f)
        val rootScope = TraversalScope(
            cellLabel = cellLabel,
            screenId = entry.id,
            screenDisplayName = entry.displayName,
            configName = config.name,
            viewportWidthDp = config.viewportWidthDp,
            viewportHeightDp = config.viewportHeightDp,
            pxPerDp = pxPerDp,
            primaryControlTags = entry.primaryControlTags.toSet(),
            activeHorizontalBoundsDp = FloatRangeDp(0f, config.viewportWidthDp),
            activeVerticalBoundsDp = FloatRangeDp(0f, visibleHeightDp),
            horizontalScrollViewportDp = null,
            verticalScrollViewportDp = null,
            inHorizontalScroll = false,
            inVerticalScroll = false,
            inPannableViewport = false,
            inOverlayOptOut = false,
            hasSatisfiedClickableAncestor = false,
            checkMidWordWrap = config.checkMidWordWrap,
        )

        walkSemanticsTree(
            node = hostNode,
            siblingIndex = 0,
            scope = rootScope,
            violations = violations,
        )

        return violations
    }

    /**
     * Collects layout invariant violations for a standalone surface or modal bottom sheet identified
     * by [rootTag] (or the active semantics root when [rootTag] is null).
     */
    fun collectViolationsForStandaloneRoot(
        composeRule: ComposeContentTestRule,
        screenId: String,
        screenDisplayName: String,
        config: FormFactorMatrixConfig,
        rootTag: String? = null,
        primaryControlTags: List<String> = emptyList(),
    ): List<LayoutInvariantViolation> {
        val violations = mutableListOf<LayoutInvariantViolation>()
        val cellLabel = "[screen=$screenId ($screenDisplayName), config=${config.name}, " +
            "viewport=${config.viewportWidthDp.toInt()}x${config.viewportHeightDp.toInt()}dp, " +
            "posture=${config.postureKind}, fontScale=${config.fontScale}x]"

        val (rootNode, rootBounds) = if (rootTag != null) {
            val taggedNodes = composeRule.onAllNodesWithTag(rootTag, useUnmergedTree = true).fetchSemanticsNodes()
            if (taggedNodes.isEmpty()) {
                violations += LayoutInvariantViolation(
                    screenId = screenId,
                    screenDisplayName = screenDisplayName,
                    configName = config.name,
                    rule = LayoutInvariantRule.STRUCTURAL,
                    nodeDescriptor = "tag='$rootTag'",
                    detail = "missing standalone root node '$rootTag'",
                    cellLabel = cellLabel,
                )
                return violations
            }
            taggedNodes.first() to composeRule
                .onAllNodesWithTag(rootTag, useUnmergedTree = true)
                .onFirst()
                .getUnclippedBoundsInRoot()
        } else {
            val rootInteraction = resolveTopmostDialogOrRootInteraction(composeRule, useUnmergedTree = true)
            rootInteraction.fetchSemanticsNode() to rootInteraction.getUnclippedBoundsInRoot()
        }
        val pxPerDp = if (rootBounds.width.value > 0f && rootNode.size.width > 0) {
            rootNode.size.width / rootBounds.width.value
        } else {
            1f
        }
        if (rootBounds.width.value <= 0f || rootBounds.height.value <= 0f) {
            violations += LayoutInvariantViolation(
                screenId = screenId,
                screenDisplayName = screenDisplayName,
                configName = config.name,
                rule = LayoutInvariantRule.COLLAPSED_NODE,
                nodeDescriptor = "tag='${rootTag ?: screenId}'",
                detail = "standalone root has zero bounds ($rootBounds)",
                cellLabel = cellLabel,
            )
        }
        if (rootBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
            rootBounds.right.value > config.viewportWidthDp + OVERFLOW_TOLERANCE_DP
        ) {
            violations += LayoutInvariantViolation(
                screenId = screenId,
                screenDisplayName = screenDisplayName,
                configName = config.name,
                rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                nodeDescriptor = "tag='${rootTag ?: screenId}'",
                detail = "standalone root horizontally overflows viewport " +
                    "(bounds=$rootBounds, viewportWidthDp=${config.viewportWidthDp})",
                cellLabel = cellLabel,
            )
        }

        val visibleHeightDp = (config.viewportHeightDp - config.imeBottomDp).coerceAtLeast(0f)
        val rootScope = TraversalScope(
            cellLabel = cellLabel,
            screenId = screenId,
            screenDisplayName = screenDisplayName,
            configName = config.name,
            viewportWidthDp = config.viewportWidthDp,
            viewportHeightDp = config.viewportHeightDp,
            pxPerDp = pxPerDp,
            primaryControlTags = primaryControlTags.toSet(),
            activeHorizontalBoundsDp = FloatRangeDp(0f, config.viewportWidthDp),
            activeVerticalBoundsDp = FloatRangeDp(0f, visibleHeightDp),
            horizontalScrollViewportDp = null,
            verticalScrollViewportDp = null,
            inHorizontalScroll = false,
            inVerticalScroll = false,
            inPannableViewport = false,
            inOverlayOptOut = false,
            hasSatisfiedClickableAncestor = false,
            checkMidWordWrap = config.checkMidWordWrap,
        )

        if (config.postureKind == DevicePostureKind.BOOK || config.postureKind == DevicePostureKind.TABLETOP) {
            verifyOverlayHingeInvariants(
                targetRootNode = rootNode,
                postureKind = config.postureKind,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                pxPerDp = pxPerDp,
                hingeBoundsPx = config.hingeBoundsPx,
                addViolation = { rule, nodeDescriptor, detail ->
                    violations += LayoutInvariantViolation(
                        screenId = screenId,
                        screenDisplayName = screenDisplayName,
                        configName = config.name,
                        rule = rule,
                        nodeDescriptor = nodeDescriptor,
                        detail = detail,
                        cellLabel = cellLabel,
                    )
                },
            )
        }

        walkSemanticsTree(
            node = rootNode,
            siblingIndex = 0,
            scope = rootScope,
            violations = violations,
        )

        return violations
    }

    private fun walkSemanticsTree(
        node: SemanticsNode,
        siblingIndex: Int,
        scope: TraversalScope,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        val nodeConfig = node.config
        val nodeTag = nodeConfig.getOrNull(SemanticsProperties.TestTag)
        val isPannable = scope.inPannableViewport ||
            (nodeTag != null && nodeTag.startsWith("map_tile_"))
        val nodeHasHScroll = nodeConfig.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
        val nodeHasVerticalScrollAxis = nodeConfig.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null
        val nodeHasCollectionInfo = nodeConfig.getOrNull(SemanticsProperties.CollectionInfo) != null
        val nodeHasVScroll = nodeHasVerticalScrollAxis || nodeHasCollectionInfo
        val hasHScroll = scope.inHorizontalScroll || isPannable || nodeHasHScroll
        val hasVScroll = scope.inVerticalScroll || isPannable || nodeHasVScroll

        val metrics = computeNodeMetrics(
            node = node,
            siblingIndex = siblingIndex,
            pxPerDp = scope.pxPerDp,
            primaryControlTags = scope.primaryControlTags,
            minTouchTargetDp = scope.minTouchTargetDp,
            applyRootTransformScale = scope.isPopupRoot,
        )
        val isPrimaryVerticalScrollContainer = nodeHasVerticalScrollAxis &&
            nodeHasCollectionInfo &&
            !metrics.hasEditableText &&
            !isPannable &&
            !scope.inVerticalScroll &&
            !scope.inHorizontalScroll &&
            !scope.inOverlayOptOut

        val nodeRole = nodeConfig.getOrNull(SemanticsProperties.Role)
        val isCriticalControlNode = (metrics.isPrimaryControl && !metrics.hasEditableText) ||
            nodeRole == Role.Switch
        val currentScope = scope.copy(
            inHorizontalScroll = hasHScroll,
            inVerticalScroll = hasVScroll,
            inPannableViewport = isPannable,
            inOverlayOptOut = scope.inOverlayOptOut || metrics.isOverlayOptOutNode,
            inCriticalControl = (scope.inCriticalControl && !metrics.hasEditableText) || isCriticalControlNode,
        )

        if (node.parent != null) {
            checkCollapsedNodeRule(
                metrics = metrics,
                scope = currentScope,
                isPrimaryVerticalScrollContainer = isPrimaryVerticalScrollContainer,
                violations = violations,
            )
            if (metrics.isVisible) {
                checkHorizontalBoundsRule(metrics, currentScope, violations)
                checkVerticalClippingRule(metrics, currentScope, violations)
                checkMinTouchTargetRule(metrics, currentScope, violations)
                checkTextVisualOverflowRule(metrics, currentScope, violations)
                if (currentScope.checkMidWordWrap) {
                    checkTextMidWordWrapRule(metrics, currentScope, violations)
                }
            }
        }

        // Propagate narrowed horizontal and vertical bounds for split-pane containers.
        val isSplitPane = nodeTag == SPLIT_PRIMARY_PANE_TAG ||
            nodeTag == SPLIT_SECONDARY_PANE_TAG ||
            nodeTag == WORLD_SPLIT_PRIMARY_PANE_TAG ||
            nodeTag == WORLD_SPLIT_SECONDARY_PANE_TAG ||
            nodeTag == LOGIN_SPLIT_PRIMARY_PANE_TAG ||
            nodeTag == LOGIN_SPLIT_SECONDARY_PANE_TAG
        var childHorizontalBounds = currentScope.activeHorizontalBoundsDp
        var childVerticalBounds = currentScope.activeVerticalBoundsDp
        if (isSplitPane) {
            if (metrics.widthDp > 0f) {
                val paneRange = FloatRangeDp(metrics.unclippedLeftDp, metrics.unclippedRightDp)
                val narrowed = childHorizontalBounds.intersect(paneRange)
                if (narrowed.span > 0f) {
                    childHorizontalBounds = narrowed
                }
            }
            if (metrics.heightDp > 0f) {
                val paneVerticalRange = FloatRangeDp(metrics.unclippedTopDp, metrics.unclippedBottomDp)
                val narrowedVertical = childVerticalBounds.intersect(paneVerticalRange)
                if (narrowedVertical.span > 0f) {
                    childVerticalBounds = narrowedVertical
                }
            }
        }

        // Propagate horizontal scroll viewport when this node is a horizontal scroll container.
        var childHScrollViewport = currentScope.horizontalScrollViewportDp
        if (nodeHasHScroll && metrics.visibleWidthDp > 0f) {
            val hRange = FloatRangeDp(metrics.visibleLeftDp, metrics.visibleRightDp)
            childHScrollViewport = childHScrollViewport?.intersect(hRange) ?: hRange
        }

        // Propagate vertical scroll viewport when this node is a vertical scroll container.
        var childVScrollViewport = currentScope.verticalScrollViewportDp
        if (nodeHasVScroll && !isPannable && metrics.visibleHeightDp > 0f) {
            val vRange = FloatRangeDp(metrics.visibleTopDp, metrics.visibleBottomDp)
            childVScrollViewport = childVScrollViewport?.intersect(vRange) ?: vRange
        }

        val childScope = currentScope.copy(
            activeHorizontalBoundsDp = childHorizontalBounds,
            activeVerticalBoundsDp = childVerticalBounds,
            horizontalScrollViewportDp = childHScrollViewport,
            verticalScrollViewportDp = childVScrollViewport,
            hasSatisfiedClickableAncestor = currentScope.hasSatisfiedClickableAncestor ||
                (metrics.isInteractive && metrics.meetsMinTouchTarget),
        )

        val children = node.children
        if (children.size > 1 && !childScope.inOverlayOptOut && !childScope.inPannableViewport) {
            checkSiblingOverlapRule(
                children = children,
                scope = childScope,
                violations = violations,
            )
        }

        children.forEachIndexed { index, child ->
            walkSemanticsTree(
                node = child,
                siblingIndex = index,
                scope = childScope,
                violations = violations,
            )
        }
    }

    /**
     * Rule: Collapsed & fully clipped-out node detection, separated from the visibility guard.
     * Flags interactive controls, non-blank text nodes, and primary controls that measure 0dp
     * in either dimension or clip completely outside their container while not belonging to an
     * off-screen scroll region.
     */
    private fun checkCollapsedNodeRule(
        metrics: NodeMetrics,
        scope: TraversalScope,
        isPrimaryVerticalScrollContainer: Boolean,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        if (scope.inPannableViewport) return
        if (isPrimaryVerticalScrollContainer &&
            scope.viewportHeightDp >= 300f &&
            (metrics.heightDp <= 0f || metrics.visibleHeightDp < MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP)
        ) {
            violations += makeViolation(
                scope = scope,
                rule = LayoutInvariantRule.COLLAPSED_NODE,
                nodeDescriptor = metrics.descriptor,
                detail = "crushed primary vertical scroll viewport on ${metrics.descriptor} " +
                    "(height=${formatDp(metrics.heightDp)}dp, " +
                    "visibleHeight=${formatDp(metrics.visibleHeightDp)}dp, " +
                    "minRequired=${formatDp(MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP)}dp)",
            )
            return
        }
        val isTrackedControl = metrics.isInteractive ||
            metrics.hasNonBlankText ||
            metrics.hasEditableText ||
            metrics.isPrimaryControl
        if (!isTrackedControl) return

        if (metrics.widthDp <= 0f || metrics.heightDp <= 0f) {
            violations += makeViolation(
                scope = scope,
                rule = LayoutInvariantRule.COLLAPSED_NODE,
                nodeDescriptor = metrics.descriptor,
                detail = "collapsed zero-size node on ${metrics.descriptor} " +
                    "(size=${formatDp(metrics.widthDp)}x${formatDp(metrics.heightDp)}dp)",
            )
            return
        }

        if (metrics.visibleWidthDp <= 0f || metrics.visibleHeightDp <= 0f) {
            if (isOffScreenInScrollRegion(metrics, scope)) return
            violations += makeViolation(
                scope = scope,
                rule = LayoutInvariantRule.COLLAPSED_NODE,
                nodeDescriptor = metrics.descriptor,
                detail = "fully clipped-out node on ${metrics.descriptor} " +
                    "(unclipped=[${formatDp(metrics.unclippedLeftDp)}..${formatDp(metrics.unclippedRightDp)}]x" +
                    "[${formatDp(metrics.unclippedTopDp)}..${formatDp(metrics.unclippedBottomDp)}]dp, " +
                    "visible=${formatDp(metrics.visibleWidthDp)}x${formatDp(metrics.visibleHeightDp)}dp)",
            )
        }
    }

    private fun isOffScreenInScrollRegion(
        metrics: NodeMetrics,
        scope: TraversalScope,
    ): Boolean {
        val vViewport = scope.verticalScrollViewportDp
        if (vViewport != null &&
            (
                metrics.unclippedBottomDp <= vViewport.start + OVERFLOW_TOLERANCE_DP ||
                    metrics.unclippedTopDp >= vViewport.end - OVERFLOW_TOLERANCE_DP
                )
        ) {
            return true
        }
        val hViewport = scope.horizontalScrollViewportDp
        if (hViewport != null &&
            (
                metrics.unclippedRightDp <= hViewport.start + OVERFLOW_TOLERANCE_DP ||
                    metrics.unclippedLeftDp >= hViewport.end - OVERFLOW_TOLERANCE_DP
                )
        ) {
            return true
        }
        return false
    }

    /**
     * Rule: Scoped horizontal overflow and horizontal clipping against active container bounds
     * (viewport width or enclosing split pane width), plus inner horizontal clipping inside
     * horizontal scroll containers.
     */
    private fun checkHorizontalBoundsRule(
        metrics: NodeMetrics,
        scope: TraversalScope,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        if (scope.inPannableViewport) return
        val hScrollViewport = scope.horizontalScrollViewportDp
        if (scope.inHorizontalScroll) {
            if (hScrollViewport == null || !metrics.isLeafOrContentControl) return
            val expectedVisibleLeftDp = maxOf(metrics.unclippedLeftDp, hScrollViewport.start)
            val expectedVisibleRightDp = minOf(metrics.unclippedRightDp, hScrollViewport.end)
            if (expectedVisibleRightDp <= expectedVisibleLeftDp) return

            val innerClippedLeftDp = (metrics.visibleLeftDp - expectedVisibleLeftDp).coerceAtLeast(0f)
            val innerClippedRightDp = (expectedVisibleRightDp - metrics.visibleRightDp).coerceAtLeast(0f)
            if (innerClippedLeftDp > HORIZONTAL_CLIP_TOLERANCE_DP ||
                innerClippedRightDp > HORIZONTAL_CLIP_TOLERANCE_DP
            ) {
                violations += makeViolation(
                    scope = scope,
                    rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                    nodeDescriptor = metrics.descriptor,
                    detail = "inner horizontal clipping inside scroll viewport on ${metrics.descriptor} " +
                        "(unclipped=[${formatDp(metrics.unclippedLeftDp)}..${formatDp(metrics.unclippedRightDp)}]dp, " +
                        "visible=[${formatDp(metrics.visibleLeftDp)}..${formatDp(metrics.visibleRightDp)}]dp, " +
                        "scrollViewport=[${formatDp(hScrollViewport.start)}..${formatDp(hScrollViewport.end)}]dp)",
                )
            }
            return
        }
        val bounds = scope.activeHorizontalBoundsDp
        val overflowsLeft = metrics.unclippedLeftDp < bounds.start - OVERFLOW_TOLERANCE_DP
        val overflowsRight = metrics.unclippedRightDp > bounds.end + OVERFLOW_TOLERANCE_DP
        if (overflowsLeft || overflowsRight) {
            violations += makeViolation(
                scope = scope,
                rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                nodeDescriptor = metrics.descriptor,
                detail = "child horizontal overflow on ${metrics.descriptor} " +
                    "(unclipped=[${formatDp(metrics.unclippedLeftDp)}..${formatDp(metrics.unclippedRightDp)}]dp, " +
                    "container=[${formatDp(bounds.start)}..${formatDp(bounds.end)}]dp, " +
                    "viewportWidth=${scope.viewportWidthDp.toInt()}dp)",
            )
            return
        }

        if (metrics.isLeafOrContentControl) {
            val clippedLeftDp = (metrics.visibleLeftDp - metrics.unclippedLeftDp).coerceAtLeast(0f)
            val clippedRightDp = (metrics.unclippedRightDp - metrics.visibleRightDp).coerceAtLeast(0f)
            if (clippedLeftDp > HORIZONTAL_CLIP_TOLERANCE_DP ||
                clippedRightDp > HORIZONTAL_CLIP_TOLERANCE_DP
            ) {
                violations += makeViolation(
                    scope = scope,
                    rule = LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                    nodeDescriptor = metrics.descriptor,
                    detail = "horizontal clipping on ${metrics.descriptor} " +
                        "(unclipped=[${formatDp(metrics.unclippedLeftDp)}..${formatDp(metrics.unclippedRightDp)}]dp, " +
                        "visible=[${formatDp(metrics.visibleLeftDp)}..${formatDp(metrics.visibleRightDp)}]dp, " +
                        "container=[${formatDp(bounds.start)}..${formatDp(bounds.end)}]dp)",
                )
            }
        }
    }

    /**
     * Rule: Scoped vertical clipping. Outside vertical scroll containers, checks against the full
     * viewport height and visible bounds. Inside vertical scroll containers, checks whether an
     * inner parent clips the node beyond what the enclosing scroll viewport explains.
     */
    private fun checkVerticalClippingRule(
        metrics: NodeMetrics,
        scope: TraversalScope,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        if (scope.inPannableViewport ||
            !metrics.isLeafOrContentControl ||
            metrics.tag == "posture_hinge_spacer" ||
            metrics.tag == "ime_keyboard_scrim" ||
            metrics.tag == "ar_spatial_inspector_fallback_canvas" ||
            metrics.tag == "psp_xmb_wave_backdrop" ||
            metrics.tag == "snapshot_preview_backdrop" ||
            metrics.tag == "contact_sheet_backdrop" ||
            metrics.tag?.endsWith("_scrim") == true ||
            (metrics.isOverlayOptOutNode && metrics.tag?.contains("scrim", ignoreCase = true) == true)
        ) {
            return
        }
        val scrollViewport = scope.verticalScrollViewportDp
        if (scrollViewport == null) {
            if (scope.inVerticalScroll) return
            val vBounds = scope.activeVerticalBoundsDp
            val clippedTopDp = (metrics.visibleTopDp - metrics.unclippedTopDp).coerceAtLeast(0f)
            val clippedBottomDp = (metrics.unclippedBottomDp - metrics.visibleBottomDp).coerceAtLeast(0f)
            if (metrics.unclippedTopDp < vBounds.start - OVERFLOW_TOLERANCE_DP ||
                metrics.unclippedBottomDp > vBounds.end + OVERFLOW_TOLERANCE_DP ||
                clippedTopDp > VERTICAL_CLIP_TOLERANCE_DP ||
                clippedBottomDp > VERTICAL_CLIP_TOLERANCE_DP
            ) {
                violations += makeViolation(
                    scope = scope,
                    rule = LayoutInvariantRule.VERTICAL_CLIPPING,
                    nodeDescriptor = metrics.descriptor,
                    detail = "vertical clipping on non-scrollable ${metrics.descriptor} " +
                        "(unclipped=[${formatDp(metrics.unclippedTopDp)}..${formatDp(metrics.unclippedBottomDp)}]dp, " +
                        "visible=[${formatDp(metrics.visibleTopDp)}..${formatDp(metrics.visibleBottomDp)}]dp, " +
                        "container=[${formatDp(vBounds.start)}..${formatDp(vBounds.end)}]dp, " +
                        "viewportHeight=${scope.viewportHeightDp.toInt()}dp)",
                )
            }
            return
        }

        // Inside a vertical scroll container: compute the portion of this node that lies inside
        // the scroll viewport. Any clipping beyond that expected visible span is caused by an
        // inner container clipping its child.
        val expectedVisibleTopDp = maxOf(metrics.unclippedTopDp, scrollViewport.start)
        val expectedVisibleBottomDp = minOf(metrics.unclippedBottomDp, scrollViewport.end)
        if (expectedVisibleBottomDp <= expectedVisibleTopDp) return

        val innerClippedTopDp = (metrics.visibleTopDp - expectedVisibleTopDp).coerceAtLeast(0f)
        val innerClippedBottomDp = (expectedVisibleBottomDp - metrics.visibleBottomDp).coerceAtLeast(0f)
        if (innerClippedTopDp > VERTICAL_CLIP_TOLERANCE_DP ||
            innerClippedBottomDp > VERTICAL_CLIP_TOLERANCE_DP
        ) {
            violations += makeViolation(
                scope = scope,
                rule = LayoutInvariantRule.VERTICAL_CLIPPING,
                nodeDescriptor = metrics.descriptor,
                detail = "inner vertical clipping inside scroll viewport on ${metrics.descriptor} " +
                    "(unclipped=[${formatDp(metrics.unclippedTopDp)}..${formatDp(metrics.unclippedBottomDp)}]dp, " +
                    "visible=[${formatDp(metrics.visibleTopDp)}..${formatDp(metrics.visibleBottomDp)}]dp, " +
                    "scrollViewport=[${formatDp(scrollViewport.start)}..${formatDp(scrollViewport.end)}]dp)",
            )
        }
    }

    /**
     * Rule: Minimum interactive target size on interactive controls without a qualifying clickable
     * ancestor (48dp in [LayoutInteractionMode.TOUCH], 32dp in [LayoutInteractionMode.DESKTOP_POINTER]).
     */
    private fun checkMinTouchTargetRule(
        metrics: NodeMetrics,
        scope: TraversalScope,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        if (metrics.isInteractive &&
            !scope.hasSatisfiedClickableAncestor &&
            !metrics.meetsMinTouchTarget
        ) {
            val minDp = scope.minTouchTargetDp
            val minDpLabel = if (minDp == minDp.toInt().toFloat()) "${minDp.toInt()}" else formatDp(minDp)
            violations += makeViolation(
                scope = scope,
                rule = LayoutInvariantRule.MIN_TOUCH_TARGET,
                nodeDescriptor = metrics.descriptor,
                detail = "interactive node smaller than ${minDpLabel}dp on ${metrics.descriptor} " +
                    "(touchSize=${formatDp(metrics.effectiveTouchWidthDp)}x" +
                    "${formatDp(metrics.effectiveTouchHeightDp)}dp, min=${minDpLabel}x${minDpLabel}dp)",
            )
        }
    }

    /**
     * Rule: Sibling and cross-container (cousin) bounding-box overlap detection among visible
     * interactive controls and non-blank text nodes in distinct sibling subtrees.
     */
    private fun checkSiblingOverlapRule(
        children: List<SemanticsNode>,
        scope: TraversalScope,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        val branchCandidates = children.mapIndexedNotNull { index, child ->
            val collected = mutableListOf<NodeMetrics>()
            collectBranchOverlapCandidates(
                node = child,
                siblingIndex = index,
                scope = scope,
                out = collected,
            )
            collected.takeIf { it.isNotEmpty() }
        }
        if (branchCandidates.size < 2) return

        val reportedPairs = hashSetOf<String>()
        for (i in 0 until branchCandidates.size) {
            val branchA = branchCandidates[i]
            for (j in i + 1 until branchCandidates.size) {
                val branchB = branchCandidates[j]
                for (a in branchA) {
                    for (b in branchB) {
                        val overlapWidthDp = minOf(a.visibleRightDp, b.visibleRightDp) -
                            maxOf(a.visibleLeftDp, b.visibleLeftDp)
                        val overlapHeightDp = minOf(a.visibleBottomDp, b.visibleBottomDp) -
                            maxOf(a.visibleTopDp, b.visibleTopDp)
                        if (overlapWidthDp > SIBLING_OVERLAP_TOLERANCE_DP &&
                            overlapHeightDp > SIBLING_OVERLAP_TOLERANCE_DP
                        ) {
                            // The jump pill floats over the scrollable transcript by design. Keep
                            // checking its bounds, touch target and collisions with other chrome.
                            if (a.isJumpPillOverTranscript(b) || b.isJumpPillOverTranscript(a)) continue
                            // The floating polished/liquid-glass pill dock overlays scrollable body
                            // content by design (providing LocalShellOverlayInsets bottom clearance).
                            if (a.isFloatingPolishedDockOverBody(b) || b.isFloatingPolishedDockOverBody(a)) continue
                            val (first, second) = if (a.descriptor <= b.descriptor) a to b else b to a
                            val pairDescriptor = "${first.descriptor} <-> ${second.descriptor}"
                            if (reportedPairs.add(pairDescriptor)) {
                                violations += makeViolation(
                                    scope = scope,
                                    rule = LayoutInvariantRule.SIBLING_OVERLAP,
                                    nodeDescriptor = pairDescriptor,
                                    detail = "sibling overlap between ${first.descriptor} and ${second.descriptor} " +
                                        "(overlap=${formatDp(overlapWidthDp)}x${formatDp(overlapHeightDp)}dp)",
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun NodeMetrics.isJumpPillOverTranscript(other: NodeMetrics): Boolean {
        if (tag != "transcript_jump_to_bottom_pill") return false
        return generateSequence(other.node) { it.parent }.any {
            it.config.getOrNull(SemanticsProperties.TestTag) == "chat_transcript_list"
        }
    }

    private fun NodeMetrics.isFloatingPolishedDockOverBody(other: NodeMetrics): Boolean {
        val selfInPolishedDock = generateSequence(node) { it.parent }.any {
            val ancestorTag = it.config.getOrNull(SemanticsProperties.TestTag)
            ancestorTag == "shell_polished_dock" || ancestorTag == "shell_liquid_glass_dock"
        }
        if (!selfInPolishedDock) return false
        val otherInPolishedDock = generateSequence(other.node) { it.parent }.any {
            val ancestorTag = it.config.getOrNull(SemanticsProperties.TestTag)
            ancestorTag == "shell_polished_dock" || ancestorTag == "shell_liquid_glass_dock"
        }
        return !otherInPolishedDock
    }

    private fun collectBranchOverlapCandidates(
        node: SemanticsNode,
        siblingIndex: Int,
        scope: TraversalScope,
        out: MutableList<NodeMetrics>,
        depth: Int = 0,
        maxScrollBranchDepth: Int? = null,
    ) {
        val m = computeNodeMetrics(
            node = node,
            siblingIndex = siblingIndex,
            pxPerDp = scope.pxPerDp,
            primaryControlTags = scope.primaryControlTags,
            minTouchTargetDp = scope.minTouchTargetDp,
            applyRootTransformScale = scope.isPopupRoot,
        )
        if (!m.isVisible || m.isOverlayOptOutNode) return
        val cfg = node.config
        val isScrollOrCollectionBranch = cfg.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null ||
            cfg.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null ||
            cfg.getOrNull(SemanticsProperties.CollectionInfo) != null
        // Preserve the former two-level cross-branch checks for scroll/collection branches.
        // Non-scroll branches still descend without the former depth limit.
        val depthLimit = if (isScrollOrCollectionBranch) 2 else maxScrollBranchDepth
        if (depthLimit != null && depth > depthLimit) return
        if (m.isInteractive || m.hasNonBlankText || m.hasEditableText) {
            out += m
            return
        }
        node.children.forEachIndexed { idx, child ->
            collectBranchOverlapCandidates(
                node = child,
                siblingIndex = idx,
                scope = scope,
                out = out,
                depth = depth + 1,
                maxScrollBranchDepth = depthLimit,
            )
        }
    }

    /**
     * Rule: Text visual overflow via [SemanticsActions.GetTextLayoutResult]. Distinguishes
     * unexpected clipping from explicitly opt-in [TextOverflow.Ellipsis] labels, while still
     * flagging ellipsized text on critical controls (primary controls and button/tab labels).
     */
    private fun checkTextVisualOverflowRule(
        metrics: NodeMetrics,
        scope: TraversalScope,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        val tagLower = metrics.tag?.lowercase(Locale.US)
        if (tagLower != null && TEXT_OVERFLOW_OPT_OUT_SUBSTRINGS.any { tagLower.contains(it) }) {
            return
        }
        val parentTagLower = metrics.node.parent?.config
            ?.getOrNull(SemanticsProperties.TestTag)
            ?.lowercase(Locale.US)
        if (parentTagLower != null && TEXT_OVERFLOW_OPT_OUT_SUBSTRINGS.any { parentTagLower.contains(it) }) {
            return
        }
        val getTextLayoutAction = metrics.node.config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action ?: return
        val results = mutableListOf<TextLayoutResult>()
        val populated = getTextLayoutAction.invoke(results)
        if (!populated || results.isEmpty()) return

        val isCriticalControl = isCriticalControlTextNode(metrics, scope)
        for (result in results) {
            val isEllipsis = result.layoutInput.overflow == TextOverflow.Ellipsis
            if (isEllipsis && isCriticalControl) {
                val ellipsized = (0 until result.lineCount).any { line -> result.isLineEllipsized(line) }
                if (ellipsized) {
                    violations += makeViolation(
                        scope = scope,
                        rule = LayoutInvariantRule.TEXT_VISUAL_OVERFLOW,
                        nodeDescriptor = metrics.descriptor,
                        detail = "critical control text ellipsized on ${metrics.descriptor} " +
                            "(overflow=${result.layoutInput.overflow}, lineCount=${result.lineCount})",
                    )
                    return
                }
            }
            if (!result.hasVisualOverflow) continue

            val maxLineRightPx = (0 until result.lineCount)
                .maxOfOrNull { line -> result.getLineRight(line) } ?: 0f
            val horizontalOverflowDp = ((maxLineRightPx - result.size.width) / scope.pxPerDp)
                .coerceAtLeast(0f)
            val verticalOverflowDp = ((result.multiParagraph.height - result.size.height) / scope.pxPerDp)
                .coerceAtLeast(0f)
            val significantWidthOverflow = !isEllipsis &&
                result.didOverflowWidth &&
                horizontalOverflowDp > TEXT_OVERFLOW_TOLERANCE_DP
            val nodeRole = metrics.node.config.getOrNull(SemanticsProperties.Role)
            val labelText = result.layoutInput.text.text
            val isShortCriticalLabel = labelText.isNotBlank() &&
                labelText.length <= 24 &&
                !labelText.contains('\n') &&
                !isExemptLongTechnicalToken(labelText)
            val isCompactActionButton = nodeRole == Role.Button &&
                results.size == 1 &&
                isShortCriticalLabel &&
                (tagLower == null || listOf("card", "row", "item", "tile", "entry", "list").none { tagLower.contains(it) })
            val criticalControlEllipsisClip = isEllipsis &&
                !metrics.hasEditableText &&
                isShortCriticalLabel &&
                (metrics.isPrimaryControl || scope.inCriticalControl || isCompactActionButton) &&
                (0 until result.lineCount).any { line -> result.isLineEllipsized(line) }
            val hasVerticalHeightOverflow = if (isEllipsis) {
                result.didOverflowHeight && verticalOverflowDp > TEXT_OVERFLOW_TOLERANCE_DP
            } else {
                result.didOverflowHeight
            }
            if (!hasVerticalHeightOverflow && !significantWidthOverflow && !criticalControlEllipsisClip) continue

            violations += makeViolation(
                scope = scope,
                rule = LayoutInvariantRule.TEXT_VISUAL_OVERFLOW,
                nodeDescriptor = metrics.descriptor,
                detail = "text visual overflow on ${metrics.descriptor} " +
                    "(overflow=${result.layoutInput.overflow}, " +
                    "didOverflowWidth=${result.didOverflowWidth}, " +
                    "horizontalOverflowDp=${formatDp(horizontalOverflowDp)}, " +
                    "didOverflowHeight=${result.didOverflowHeight}, " +
                    "verticalOverflowDp=${formatDp(verticalOverflowDp)}, " +
                    "lineCount=${result.lineCount})",
            )
            return
        }
    }

    private fun isCriticalControlTextNode(
        metrics: NodeMetrics,
        scope: TraversalScope,
    ): Boolean {
        val node = metrics.node
        if (metrics.hasEditableText || node.parent?.config?.contains(SemanticsProperties.EditableText) == true) {
            return false
        }
        val rawText = node.config.getOrNull(SemanticsProperties.Text)
            ?.joinToString(" ") { it.text }
            ?.trim()
            .orEmpty()
        if (rawText.isEmpty() ||
            UUID_TOKEN_REGEX.matches(rawText) ||
            rawText.startsWith("http://") ||
            rawText.startsWith("https://") ||
            rawText.contains(" · ") ||
            rawText.contains(" (")
        ) {
            return false
        }
        if (metrics.isPrimaryControl) return true
        val ancestors = generateSequence(node.parent) { it.parent }.take(3).toList()
        if (ancestors.any { it.config.contains(SemanticsProperties.EditableText) }) return false
        for (ancestor in ancestors) {
            val ancestorTag = ancestor.config.getOrNull(SemanticsProperties.TestTag)
            if (ancestorTag != null && ancestorTag in scope.primaryControlTags) {
                return true
            }
        }
        val ownRole = node.config.getOrNull(SemanticsProperties.Role)
        if (ownRole == Role.Tab || ownRole == Role.Button) return true
        for (ancestor in ancestors) {
            val ancestorRole = ancestor.config.getOrNull(SemanticsProperties.Role)
            if (ancestorRole == Role.Tab) return true
            if (ancestorRole == Role.Button) {
                // Flag single-label buttons, but allow multi-text clickable cards/list rows
                // (e.g., title + secondary description subtitle) to ellipsize descriptions.
                val textChildCount = ancestor.children.count { child ->
                    !child.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty()
                }
                return textChildCount <= 1
            }
        }
        return false
    }

    /**
     * Rule: Mid-word line breaks via [SemanticsActions.GetTextLayoutResult].
     * Flags wrapped lines where a line ends and the following line begins with non-hyphen word
     * characters, while exempting intentional long technical tokens (URLs, SLURLs, UUIDs, paths).
     */
    private fun checkTextMidWordWrapRule(
        metrics: NodeMetrics,
        scope: TraversalScope,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        val tagLower = metrics.tag?.lowercase(Locale.US)
        if (tagLower != null && TEXT_OVERFLOW_OPT_OUT_SUBSTRINGS.any { tagLower.contains(it) }) {
            return
        }
        val getTextLayoutAction = metrics.node.config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action ?: return
        val results = mutableListOf<TextLayoutResult>()
        val populated = getTextLayoutAction.invoke(results)
        if (!populated || results.isEmpty()) return

        for (result in results) {
            val brokenToken = findMidWordWrapToken(result) ?: continue
            violations += makeViolation(
                scope = scope,
                rule = LayoutInvariantRule.TEXT_MID_WORD_WRAP,
                nodeDescriptor = metrics.descriptor,
                detail = "mid-word text wrap on ${metrics.descriptor} " +
                    "(token='$brokenToken', lineCount=${result.lineCount})",
            )
            return
        }
    }

    internal fun findMidWordWrapToken(result: TextLayoutResult): String? {
        if (result.lineCount < 2) return null
        val text = result.layoutInput.text.text
        if (text.length < 2) return null
        for (line in 0 until result.lineCount - 1) {
            val nextLineStart = result.getLineStart(line + 1)
            if (nextLineStart <= 0 || nextLineStart >= text.length) continue
            val prevChar = text[nextLineStart - 1]
            val nextChar = text[nextLineStart]
            if (!isNonHyphenWordChar(prevChar) || !isNonHyphenWordChar(nextChar)) continue
            val token = extractTokenAround(text, nextLineStart)
            if (isExemptLongTechnicalToken(token)) continue
            return token
        }
        return null
    }

    private fun isNonHyphenWordChar(ch: Char): Boolean = ch != '-' && ch.isLetterOrDigit()

    private fun extractTokenAround(text: String, index: Int): String {
        var start = index
        while (start > 0 && !text[start - 1].isWhitespace()) start--
        var end = index
        while (end < text.length && !text[end].isWhitespace()) end++
        return text.substring(start, end)
    }

    private fun isExemptLongTechnicalToken(token: String): Boolean {
        if (token.isEmpty()) return false
        val stripped = token.trim('(', ')', '[', ']', '<', '>', ',', ';', '"', '\'')
        if (stripped.contains("://")) return true
        if (UUID_TOKEN_REGEX.matches(stripped)) return true
        if (stripped.contains('/') || stripped.contains('\\') || stripped.contains('@') || stripped.contains('_')) {
            return true
        }
        if (stripped.length >= 16 && stripped.any { it.isDigit() } && stripped.any { it == '.' || it == ':' || it == '-' }) {
            return true
        }
        return false
    }

    private fun computeNodeMetrics(
        node: SemanticsNode,
        siblingIndex: Int,
        pxPerDp: Float,
        primaryControlTags: Set<String>,
        minTouchTargetDp: Float = MIN_TOUCH_TARGET_DP,
        applyRootTransformScale: Boolean = false,
    ): NodeMetrics {
        val nodeConfig = node.config
        val nodeTag = nodeConfig.getOrNull(SemanticsProperties.TestTag)
        val widthDp = node.size.width / pxPerDp
        val heightDp = node.size.height / pxPerDp
        val layoutWidthDp = node.layoutInfo.width / pxPerDp
        val layoutHeightDp = node.layoutInfo.height / pxPerDp
        val effectiveTouchWidthDp = maxOf(widthDp, layoutWidthDp)
        val effectiveTouchHeightDp = maxOf(heightDp, layoutHeightDp)

        val isClickable = nodeConfig.contains(SemanticsActions.OnClick)
        val role = nodeConfig.getOrNull(SemanticsProperties.Role)
        val isInteractiveRole = role == Role.Button ||
            role == Role.Checkbox ||
            role == Role.RadioButton ||
            role == Role.Switch ||
            role == Role.Tab
        val isInlineTextLink = node.parent?.config?.getOrNull(SemanticsProperties.Text) != null &&
            role == null &&
            nodeTag == null
        val isInteractive = (isClickable || isInteractiveRole) &&
            !isInlineTextLink &&
            !nodeConfig.contains(SemanticsProperties.Disabled)
        val meetsMinTouchTarget = effectiveTouchWidthDp >= minTouchTargetDp - TOUCH_TARGET_TOLERANCE_DP &&
            effectiveTouchHeightDp >= minTouchTargetDp - TOUCH_TARGET_TOLERANCE_DP

        val textEntries = nodeConfig.getOrNull(SemanticsProperties.Text)
        val hasNonBlankText = textEntries?.any { it.text.isNotBlank() } == true
        val hasEditableText = nodeConfig.getOrNull(SemanticsProperties.EditableText) != null
        val isPrimaryControl = nodeTag != null && nodeTag in primaryControlTags
        val isLeafOrContentControl = node.children.isEmpty() ||
            isInteractive ||
            textEntries != null ||
            hasEditableText

        var rootScaleX = 1f
        var rootScaleY = 1f
        if (applyRootTransformScale) {
            val coords = node.layoutInfo.coordinates
            if (coords.isAttached) {
                val origin = coords.localToRoot(Offset.Zero)
                val unitX = coords.localToRoot(Offset(100f, 0f))
                val unitY = coords.localToRoot(Offset(0f, 100f))
                val measuredScaleX = abs(unitX.x - origin.x) / 100f
                val measuredScaleY = abs(unitY.y - origin.y) / 100f
                if (measuredScaleX > 0f) rootScaleX = measuredScaleX
                if (measuredScaleY > 0f) rootScaleY = measuredScaleY
            }
        }
        val unclippedLeftDp = node.positionInRoot.x / pxPerDp
        val unclippedTopDp = node.positionInRoot.y / pxPerDp
        val unclippedRightDp = unclippedLeftDp + widthDp * rootScaleX
        val unclippedBottomDp = unclippedTopDp + heightDp * rootScaleY

        val visibleBounds = node.boundsInRoot
        val visibleLeftDp = visibleBounds.left / pxPerDp
        val visibleTopDp = visibleBounds.top / pxPerDp
        val visibleRightDp = visibleBounds.right / pxPerDp
        val visibleBottomDp = visibleBounds.bottom / pxPerDp
        val visibleWidthDp = visibleBounds.width / pxPerDp
        val visibleHeightDp = visibleBounds.height / pxPerDp
        val isVisible = widthDp > 0f && heightDp > 0f &&
            visibleBounds.width > 0f && visibleBounds.height > 0f

        val tagLower = nodeTag?.lowercase(Locale.US)
        val isHostRootNode = tagLower != null && HOST_ROOT_TAG_PREFIXES.any { tagLower.startsWith(it) }
        val contentDescs = nodeConfig.getOrNull(SemanticsProperties.ContentDescription)
        val isModalScrim = contentDescs?.any { it.equals("Close sheet", ignoreCase = true) } == true
        val isOverlayOptOutNode = !isHostRootNode && (
            isModalScrim ||
                (tagLower != null && OVERLAY_OPT_OUT_SUBSTRINGS.any { tagLower.contains(it) })
            )

        return NodeMetrics(
            node = node,
            tag = nodeTag,
            descriptor = describeSemanticsNode(node, siblingIndex),
            widthDp = widthDp,
            heightDp = heightDp,
            effectiveTouchWidthDp = effectiveTouchWidthDp,
            effectiveTouchHeightDp = effectiveTouchHeightDp,
            unclippedLeftDp = unclippedLeftDp,
            unclippedTopDp = unclippedTopDp,
            unclippedRightDp = unclippedRightDp,
            unclippedBottomDp = unclippedBottomDp,
            visibleLeftDp = visibleLeftDp,
            visibleTopDp = visibleTopDp,
            visibleRightDp = visibleRightDp,
            visibleBottomDp = visibleBottomDp,
            visibleWidthDp = visibleWidthDp,
            visibleHeightDp = visibleHeightDp,
            isInteractive = isInteractive,
            hasNonBlankText = hasNonBlankText,
            hasEditableText = hasEditableText,
            isPrimaryControl = isPrimaryControl,
            isLeafOrContentControl = isLeafOrContentControl,
            meetsMinTouchTarget = meetsMinTouchTarget,
            isVisible = isVisible,
            isOverlayOptOutNode = isOverlayOptOutNode,
        )
    }

    private fun makeViolation(
        scope: TraversalScope,
        rule: LayoutInvariantRule,
        nodeDescriptor: String,
        detail: String,
    ): LayoutInvariantViolation = LayoutInvariantViolation(
        screenId = scope.screenId,
        screenDisplayName = scope.screenDisplayName,
        configName = scope.configName,
        rule = rule,
        nodeDescriptor = nodeDescriptor,
        detail = detail,
        cellLabel = scope.cellLabel,
    )

    /**
     * Produces a deterministic, human-readable node descriptor suitable for both diagnostic
     * failure messages and checked-in baseline keys (avoiding volatile `SemanticsNode.id` values).
     */
    internal fun describeSemanticsNode(node: SemanticsNode, siblingIndex: Int = 0): String {
        val cfg = node.config
        val tag = cfg.getOrNull(SemanticsProperties.TestTag)?.let(::sanitizeDescriptorToken)
        if (!tag.isNullOrBlank()) return "tag='$tag'"
        val desc = cfg.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString(separator = ", ")
            ?.let(::sanitizeDescriptorToken)
        if (!desc.isNullOrBlank()) return "desc='${desc.take(40)}'"
        val text = cfg.getOrNull(SemanticsProperties.Text)
            ?.joinToString(separator = " ") { it.text }
            ?.let(::sanitizeDescriptorToken)
        if (!text.isNullOrBlank()) return "text='${text.take(40)}'"
        val childDesc = node.children
            .firstNotNullOfOrNull { child ->
                child.config.getOrNull(SemanticsProperties.TestTag)
                    ?.let(::sanitizeDescriptorToken)
                    ?.takeIf { it.isNotBlank() }
                    ?: child.config.getOrNull(SemanticsProperties.ContentDescription)
                        ?.joinToString(", ")
                        ?.let(::sanitizeDescriptorToken)
                        ?.takeIf { it.isNotBlank() }
                    ?: child.config.getOrNull(SemanticsProperties.Text)
                        ?.joinToString(" ") { it.text }
                        ?.let(::sanitizeDescriptorToken)
                        ?.takeIf { it.isNotBlank() }
            }
        var ancestor = node.parent
        var ancestorTag: String? = null
        while (ancestor != null && ancestorTag == null) {
            ancestorTag = ancestor.config.getOrNull(SemanticsProperties.TestTag)
                ?.let(::sanitizeDescriptorToken)
                ?.takeIf { it.isNotBlank() }
            ancestor = ancestor.parent
        }
        val role = cfg.getOrNull(SemanticsProperties.Role)
        val details = buildList {
            if (!childDesc.isNullOrBlank()) add("child='${childDesc.take(40)}'")
            if (!ancestorTag.isNullOrBlank()) add("ancestor='$ancestorTag'")
        }.joinToString(", ")
        val suffix = if (details.isNotEmpty()) " ($details)" else ""
        if (role != null) return "role=$role#$siblingIndex$suffix"
        return "node#$siblingIndex$suffix"
    }

    private fun sanitizeDescriptorToken(raw: String): String = raw.replace('\n', ' ')
        .replace('\r', ' ')
        .replace('|', '/')
        .trim()

    private fun formatDp(value: Float): String = String.format(Locale.US, "%.1f", value)

    private val SHELL_CHROME_HINGE_TAGS = listOf(
        // BOTTOM_DOCK (Polished Glass)
        "shell_polished_rail",
        "shell_polished_dock",
        // BOTTOM_TERMINAL (Terminal)
        "shell_terminal_rail",
        "shell_terminal_bar",
        // LCARS_SPLIT_FRAME (LCARS)
        "shell_lcars_rail",
        "shell_lcars_bar",
        "shell_lcars_elbow_header",
        "shell_lcars_top_bar_frame",
        "shell_lcars_world_header",
        // TOP_PIVOT (Metro)
        "shell_metro_rail",
        "shell_metro_pivot",
        "shell_metro_appbar",
        // LEFT_RAIL (Rule Rail)
        "shell_rule_rail_rail",
        "shell_rule_rail_header_row",
        "shell_rule_rail_bar",
        // BOTTOM_EDITORIAL (Press)
        "shell_press_rail",
        "shell_press_bar",
        // ORBITAL_HUD (Orbital)
        "shell_orbital_rail",
        "shell_orbital_canopy",
        "shell_orbital_dock",
        // COMPACT_DOCK (Compact)
        "shell_compact_rail",
        "shell_compact_topbar",
        "shell_compact_bar",
        // PIP_BOY (Pip-Boy)
        "shell_pipboy_rail",
        "shell_pipboy_rail_telemetry",
        "shell_pipboy_bottom_dock",
        "shell_pipboy_bottom_subview_bar",
        "shell_pipboy_telemetry_bar",
        // STARGATE_COMMAND (Stargate)
        "shell_stargate_rail",
        "shell_stargate_header",
        "shell_stargate_dock",
        // LIQUID_GLASS (Liquid Glass)
        "shell_liquid_glass_rail",
        "shell_liquid_glass_topbar",
        "shell_liquid_glass_dock",
        // M3_EXPRESSIVE (Material 3 Expressive)
        "shell_m3_expressive_rail",
        "shell_m3_expressive_top_bar",
        "shell_m3_expressive_dock",
        // WINAMP_CLASSIC (Winamp)
        "shell_winamp_rail",
        "shell_winamp_titlebar",
        "shell_winamp_desktop_menu_bar",
        "shell_winamp_top_bar",
        "shell_winamp_dock",
        // WIN95_CLASSIC (Win95)
        "shell_win95_compact_rail",
        "shell_win95_top_bar",
        "shell_win95_taskbar",
        // FRUTIGER_AERO (Frutiger Aero)
        "shell_frutiger_aero_rail",
        "shell_frutiger_aero_topbar",
        "shell_frutiger_aero_dock",
        // PSP_XMB (PSP XMB)
        "shell_psp_xmb_rail",
        "shell_psp_xmb_pivot_strip",
        "shell_psp_xmb_crossbar",
        // MAC_AQUA (Mac Aqua)
        "shell_mac_aqua_rail",
        "shell_mac_aqua_dock",
        // SWISS_GRID (Swiss Grid)
        "shell_swiss_rail",
        "shell_swiss_bar",
        // BRUTALIST (Brutalist)
        "shell_brutalist_rail",
        "shell_brutalist_bar",
        // SKEUOMORPH (Skeuomorph)
        "shell_skeuomorph_rail",
        "shell_skeuomorph_dock",
        // CYBERPUNK (Cyberpunk)
        "shell_cyberpunk_rail",
        "shell_cyberpunk_rail_telemetry",
        "shell_cyberpunk_bar",
        // Shared top-bar frame, bottom audio, and soft-key bars
        SHELL_TOP_BAR_FRAME_TEST_TAG,
        "document_audio_mini_player_bar",
        "soft_key_bar",
        "modal_soft_key_bar",
    )

    private val SHELL_CHROME_HINGE_TAG_SET: Set<String> = SHELL_CHROME_HINGE_TAGS.toSet()

    private fun resolveFallbackBookHingeRangeDp(
        viewportWidthDp: Float,
        hingeBoundsPx: HingeBoundsPx?,
        pxPerDp: Float,
    ): Pair<Float, Float> = if (hingeBoundsPx != null && pxPerDp > 0f) {
        hingeBoundsPx.left / pxPerDp to hingeBoundsPx.right / pxPerDp
    } else {
        val expectedHingeMidDp = viewportWidthDp * 0.5f
        (expectedHingeMidDp - 10f) to (expectedHingeMidDp + 10f)
    }

    private fun resolveFallbackTabletopHingeRangeDp(
        viewportHeightDp: Float,
        hingeBoundsPx: HingeBoundsPx?,
        pxPerDp: Float,
    ): Pair<Float, Float> = if (hingeBoundsPx != null && pxPerDp > 0f) {
        hingeBoundsPx.top / pxPerDp to hingeBoundsPx.bottom / pxPerDp
    } else {
        val expectedHingeMidDp = viewportHeightDp * 0.5f
        (expectedHingeMidDp - 10f) to (expectedHingeMidDp + 10f)
    }

    private fun verifyBookShellChromeHingeInvariants(
        composeRule: ComposeContentTestRule,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        imeBottomDp: Float,
        hingeLeftDp: Float,
        hingeRightDp: Float,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val visibleHeightDp = (viewportHeightDp - imeBottomDp).coerceAtLeast(0f)
        for (tag in SHELL_CHROME_HINGE_TAGS) {
            val allNodes = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            val nodes = allNodes.fetchSemanticsNodes()
            if (nodes.isEmpty()) continue
            for (index in nodes.indices) {
                val chromeBounds = allNodes[index].getUnclippedBoundsInRoot()
                val horizontalOverlap = minOf(chromeBounds.right.value, hingeRightDp) -
                    maxOf(chromeBounds.left.value, hingeLeftDp)
                val chromeIntersectsHinge = horizontalOverlap > OVERFLOW_TOLERANCE_DP
                if (chromeIntersectsHinge) {
                    addViolation(
                        LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                        "tag='$tag'",
                        "BOOK shell chrome '$tag' intersects vertical hinge (chrome=$chromeBounds, hinge=[$hingeLeftDp..$hingeRightDp])",
                    )
                }
                if (chromeBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
                    chromeBounds.right.value > viewportWidthDp + OVERFLOW_TOLERANCE_DP
                ) {
                    addViolation(
                        LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                        "tag='$tag'",
                        "BOOK shell chrome '$tag' overflows viewport (chrome=$chromeBounds, viewportWidthDp=$viewportWidthDp)",
                    )
                }
                if (chromeBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
                    chromeBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
                ) {
                    addViolation(
                        LayoutInvariantRule.VERTICAL_CLIPPING,
                        "tag='$tag'",
                        "BOOK shell chrome '$tag' overflows visible height (chrome=$chromeBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, imeBottomDp=$imeBottomDp)",
                    )
                }
            }
        }
    }

    private fun verifyTabletopShellChromeHingeInvariants(
        composeRule: ComposeContentTestRule,
        viewportHeightDp: Float,
        imeBottomDp: Float,
        hingeTopDp: Float,
        hingeBottomDp: Float,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val visibleHeightDp = (viewportHeightDp - imeBottomDp).coerceAtLeast(0f)
        for (tag in SHELL_CHROME_HINGE_TAGS) {
            val allNodes = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            val nodes = allNodes.fetchSemanticsNodes()
            if (nodes.isEmpty()) continue
            for (index in nodes.indices) {
                val chromeBounds = allNodes[index].getUnclippedBoundsInRoot()
                val chromeIntersectsHinge = minOf(chromeBounds.bottom.value, hingeBottomDp) -
                    maxOf(chromeBounds.top.value, hingeTopDp) > OVERFLOW_TOLERANCE_DP
                if (chromeIntersectsHinge) {
                    addViolation(
                        LayoutInvariantRule.VERTICAL_CLIPPING,
                        "tag='$tag'",
                        "TABLETOP shell chrome '$tag' intersects horizontal hinge " +
                            "(chrome=$chromeBounds, hinge=[$hingeTopDp..$hingeBottomDp])",
                    )
                }
                if (chromeBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
                    chromeBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
                ) {
                    addViolation(
                        LayoutInvariantRule.VERTICAL_CLIPPING,
                        "tag='$tag'",
                        "TABLETOP shell chrome '$tag' overflows viewport (chrome=$chromeBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, imeBottomDp=$imeBottomDp)",
                    )
                }
            }
        }
    }

    private fun verifyNonSplitBookHingeInvariants(
        composeRule: ComposeContentTestRule,
        hostNode: SemanticsNode,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        imeBottomDp: Float,
        useShellChrome: Boolean,
        hingeBoundsPx: HingeBoundsPx?,
        pxPerDp: Float,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val hingeNodes = composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true).fetchSemanticsNodes()
        val (hingeLeftDp, hingeRightDp) = if (hingeNodes.isNotEmpty()) {
            val hingeBounds = composeRule
                .onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            if (hingeBounds.width.value < COMPACT_MIN_CREASE_GAP_DP - 1f) {
                addViolation(
                    LayoutInvariantRule.STRUCTURAL,
                    "tag='posture_hinge_spacer'",
                    "BOOK hinge spacer narrower than minimum crease gap ($hingeBounds)",
                )
            }
            hingeBounds.left.value to hingeBounds.right.value
        } else {
            resolveFallbackBookHingeRangeDp(viewportWidthDp, hingeBoundsPx, pxPerDp)
        }
        val visibleHeightDp = (viewportHeightDp - imeBottomDp).coerceAtLeast(0f)
        val contentNodes = resolveOverlayHingeTargetNodes(
            rootNode = hostNode,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = visibleHeightDp,
            pxPerDp = pxPerDp,
            excludedTags = if (useShellChrome) SHELL_CHROME_HINGE_TAG_SET else emptySet(),
        )
        for ((idx, node) in contentNodes.withIndex()) {
            val bounds = node.boundsInRoot
            val leftDp = bounds.left / pxPerDp
            val rightDp = bounds.right / pxPerDp
            val topDp = bounds.top / pxPerDp
            val bottomDp = bounds.bottom / pxPerDp
            if (rightDp - leftDp <= 0f || bottomDp - topDp <= 0f) continue
            val overlap = minOf(rightDp, hingeRightDp) - maxOf(leftDp, hingeLeftDp)
            if (overlap > OVERFLOW_TOLERANCE_DP) {
                val descriptor = describeSemanticsNode(node, siblingIndex = idx)
                addViolation(
                    LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                    descriptor,
                    "Non-split BOOK content intersects vertical hinge " +
                        "(bounds=[${formatDp(leftDp)}..${formatDp(rightDp)}]dp, " +
                        "hinge=[${formatDp(hingeLeftDp)}..${formatDp(hingeRightDp)}]dp)",
                )
            }
        }
        if (useShellChrome) {
            verifyBookShellChromeHingeInvariants(
                composeRule = composeRule,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                imeBottomDp = imeBottomDp,
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                addViolation = addViolation,
            )
        }
    }

    private fun verifyNonSplitTabletopHingeInvariants(
        composeRule: ComposeContentTestRule,
        hostNode: SemanticsNode,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        imeBottomDp: Float,
        useShellChrome: Boolean,
        hingeBoundsPx: HingeBoundsPx?,
        pxPerDp: Float,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val hingeNodes = composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true).fetchSemanticsNodes()
        val (hingeTopDp, hingeBottomDp) = if (hingeNodes.isNotEmpty()) {
            val hingeBounds = composeRule
                .onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            if (hingeBounds.height.value < COMPACT_MIN_CREASE_GAP_DP - 1f) {
                addViolation(
                    LayoutInvariantRule.STRUCTURAL,
                    "tag='posture_hinge_spacer'",
                    "TABLETOP hinge spacer shorter than minimum crease gap ($hingeBounds)",
                )
            }
            hingeBounds.top.value to hingeBounds.bottom.value
        } else {
            resolveFallbackTabletopHingeRangeDp(viewportHeightDp, hingeBoundsPx, pxPerDp)
        }
        val visibleHeightDp = (viewportHeightDp - imeBottomDp).coerceAtLeast(0f)
        val contentNodes = resolveOverlayHingeTargetNodes(
            rootNode = hostNode,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = visibleHeightDp,
            pxPerDp = pxPerDp,
            excludedTags = if (useShellChrome) SHELL_CHROME_HINGE_TAG_SET else emptySet(),
        )
        for ((idx, node) in contentNodes.withIndex()) {
            val bounds = node.boundsInRoot
            val leftDp = bounds.left / pxPerDp
            val rightDp = bounds.right / pxPerDp
            val topDp = bounds.top / pxPerDp
            val bottomDp = bounds.bottom / pxPerDp
            if (rightDp - leftDp <= 0f || bottomDp - topDp <= 0f) continue
            val overlap = minOf(bottomDp, hingeBottomDp) - maxOf(topDp, hingeTopDp)
            if (overlap > OVERFLOW_TOLERANCE_DP) {
                val descriptor = describeSemanticsNode(node, siblingIndex = idx)
                addViolation(
                    LayoutInvariantRule.VERTICAL_CLIPPING,
                    descriptor,
                    "Non-split TABLETOP content intersects horizontal hinge " +
                        "(bounds=[${formatDp(topDp)}..${formatDp(bottomDp)}]dp, " +
                        "hinge=[${formatDp(hingeTopDp)}..${formatDp(hingeBottomDp)}]dp)",
                )
            }
        }
        if (useShellChrome) {
            verifyTabletopShellChromeHingeInvariants(
                composeRule = composeRule,
                viewportHeightDp = viewportHeightDp,
                imeBottomDp = imeBottomDp,
                hingeTopDp = hingeTopDp,
                hingeBottomDp = hingeBottomDp,
                addViolation = addViolation,
            )
        }
    }

    private fun verifyBookHingeInvariants(
        composeRule: ComposeContentTestRule,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        imeBottomDp: Float = 0f,
        sidePaneVisible: Boolean = true,
        useShellChrome: Boolean,
        primaryPaneTag: String,
        secondaryPaneTag: String,
        hingeBoundsPx: HingeBoundsPx? = null,
        pxPerDp: Float = 1f,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val visibleHeightDp = (viewportHeightDp - imeBottomDp).coerceAtLeast(0f)
        val primaryNodes = composeRule.onAllNodesWithTag(primaryPaneTag, useUnmergedTree = true).fetchSemanticsNodes()
        if (primaryNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='$primaryPaneTag'",
                "BOOK posture missing '$primaryPaneTag'",
            )
            return
        }
        val primaryBounds = composeRule
            .onNodeWithTag(primaryPaneTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        if (primaryBounds.width.value <= 0f || primaryBounds.height.value <= 0f) {
            addViolation(
                LayoutInvariantRule.COLLAPSED_NODE,
                "tag='$primaryPaneTag'",
                "BOOK primary pane has zero bounds ($primaryBounds)",
            )
        }
        if (primaryBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
            primaryBounds.right.value > viewportWidthDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$primaryPaneTag'",
                "BOOK primary pane overflows viewport (primary=$primaryBounds, viewportWidthDp=$viewportWidthDp)",
            )
        }
        if (primaryBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
            primaryBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$primaryPaneTag'",
                "BOOK primary pane overflows visible height (primary=$primaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, imeBottomDp=$imeBottomDp)",
            )
        }

        val hingeNodes = composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true).fetchSemanticsNodes()
        val secondaryNodes = composeRule.onAllNodesWithTag(secondaryPaneTag, useUnmergedTree = true).fetchSemanticsNodes()

        fun verifyBookShellChrome(hingeLeftDp: Float, hingeRightDp: Float) {
            if (!useShellChrome) return
            verifyBookShellChromeHingeInvariants(
                composeRule = composeRule,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                imeBottomDp = imeBottomDp,
                hingeLeftDp = hingeLeftDp,
                hingeRightDp = hingeRightDp,
                addViolation = addViolation,
            )
        }

        if (!sidePaneVisible) {
            if (secondaryNodes.isNotEmpty()) {
                addViolation(
                    LayoutInvariantRule.STRUCTURAL,
                    "tag='$secondaryPaneTag'",
                    "collapsed BOOK posture unexpectedly rendered '$secondaryPaneTag'",
                )
            }
            if (hingeNodes.isNotEmpty()) {
                val hingeBounds = composeRule
                    .onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                if (hingeBounds.width.value < COMPACT_MIN_CREASE_GAP_DP - 1f) {
                    addViolation(
                        LayoutInvariantRule.STRUCTURAL,
                        "tag='posture_hinge_spacer'",
                        "BOOK hinge spacer narrower than minimum crease gap ($hingeBounds)",
                    )
                }
                val primaryIntersectsHinge = minOf(primaryBounds.right.value, hingeBounds.right.value) -
                    maxOf(primaryBounds.left.value, hingeBounds.left.value) > OVERFLOW_TOLERANCE_DP
                if (primaryIntersectsHinge) {
                    addViolation(
                        LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                        "tag='$primaryPaneTag'",
                        "collapsed BOOK primary pane intersects hinge (primary=$primaryBounds, hinge=$hingeBounds)",
                    )
                }
                verifyBookShellChrome(
                    hingeLeftDp = hingeBounds.left.value,
                    hingeRightDp = hingeBounds.right.value,
                )
            } else {
                val (hingeLeftDp, hingeRightDp) = resolveFallbackBookHingeRangeDp(
                    viewportWidthDp = viewportWidthDp,
                    hingeBoundsPx = hingeBoundsPx,
                    pxPerDp = pxPerDp,
                )
                val primaryIntersectsHinge = minOf(primaryBounds.right.value, hingeRightDp) -
                    maxOf(primaryBounds.left.value, hingeLeftDp) > OVERFLOW_TOLERANCE_DP
                if (primaryIntersectsHinge) {
                    addViolation(
                        LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                        "tag='$primaryPaneTag'",
                        "collapsed BOOK primary pane intersects hinge (primary=$primaryBounds, hinge=[$hingeLeftDp..$hingeRightDp])",
                    )
                }
                verifyBookShellChrome(
                    hingeLeftDp = hingeLeftDp,
                    hingeRightDp = hingeRightDp,
                )
            }
            return
        }

        if (hingeNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='posture_hinge_spacer'",
                "BOOK posture missing 'posture_hinge_spacer'",
            )
            return
        }
        if (secondaryNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='$secondaryPaneTag'",
                "BOOK posture missing '$secondaryPaneTag'",
            )
            return
        }
        val hingeBounds = composeRule
            .onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule
            .onNodeWithTag(secondaryPaneTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        if (hingeBounds.width.value < COMPACT_MIN_CREASE_GAP_DP - 1f) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='posture_hinge_spacer'",
                "BOOK hinge spacer narrower than minimum crease gap ($hingeBounds)",
            )
        }
        val primaryIntersectsHinge = minOf(primaryBounds.right.value, hingeBounds.right.value) -
            maxOf(primaryBounds.left.value, hingeBounds.left.value) > OVERFLOW_TOLERANCE_DP
        if (primaryIntersectsHinge) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$primaryPaneTag'",
                "BOOK primary pane intersects hinge (primary=$primaryBounds, hinge=$hingeBounds)",
            )
        }
        val secondaryIntersectsHinge = minOf(secondaryBounds.right.value, hingeBounds.right.value) -
            maxOf(secondaryBounds.left.value, hingeBounds.left.value) > OVERFLOW_TOLERANCE_DP
        if (secondaryIntersectsHinge) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$secondaryPaneTag'",
                "BOOK secondary pane intersects hinge (secondary=$secondaryBounds, hinge=$hingeBounds)",
            )
        }
        if (secondaryBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.right.value > viewportWidthDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$secondaryPaneTag'",
                "BOOK secondary pane overflows viewport (secondary=$secondaryBounds, viewportWidthDp=$viewportWidthDp)",
            )
        }
        if (secondaryBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$secondaryPaneTag'",
                "BOOK secondary pane overflows visible height (secondary=$secondaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, imeBottomDp=$imeBottomDp)",
            )
        }
        verifyBookShellChrome(
            hingeLeftDp = hingeBounds.left.value,
            hingeRightDp = hingeBounds.right.value,
        )
    }

    private const val OVERLAY_HINGE_HALF_THICKNESS_DP: Float = 12f

    private fun verifyOverlayHingeInvariants(
        targetRootNode: SemanticsNode,
        postureKind: DevicePostureKind,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        pxPerDp: Float,
        visibleHeightDp: Float = viewportHeightDp,
        hingeBoundsPx: HingeBoundsPx? = null,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val (hingeStartDp, hingeEndDp) = when (postureKind) {
            DevicePostureKind.BOOK -> {
                if (hingeBoundsPx != null) {
                    hingeBoundsPx.left / pxPerDp to hingeBoundsPx.right / pxPerDp
                } else {
                    val start = viewportWidthDp * 0.5f - OVERLAY_HINGE_HALF_THICKNESS_DP
                    start to (start + OVERLAY_HINGE_HALF_THICKNESS_DP * 2f)
                }
            }

            DevicePostureKind.TABLETOP -> {
                if (hingeBoundsPx != null) {
                    hingeBoundsPx.top / pxPerDp to hingeBoundsPx.bottom / pxPerDp
                } else {
                    val start = viewportHeightDp * 0.5f - OVERLAY_HINGE_HALF_THICKNESS_DP
                    start to (start + OVERLAY_HINGE_HALF_THICKNESS_DP * 2f)
                }
            }

            DevicePostureKind.FLAT -> return
        }

        val rootWidthDp = targetRootNode.size.width / pxPerDp
        val rootHeightDp = targetRootNode.size.height / pxPerDp
        val isDialogOrPopupRoot = targetRootNode.config.contains(SemanticsProperties.IsDialog) ||
            targetRootNode.config.contains(SemanticsProperties.IsPopup)
        val viewportOffsetXDp = if (isDialogOrPopupRoot && rootWidthDp > 0f && rootWidthDp < viewportWidthDp - OVERFLOW_TOLERANCE_DP) {
            (viewportWidthDp - rootWidthDp) * 0.5f
        } else {
            0f
        }
        val viewportOffsetYDp = if (isDialogOrPopupRoot && rootHeightDp > 0f && rootHeightDp < viewportHeightDp - OVERFLOW_TOLERANCE_DP) {
            (viewportHeightDp - rootHeightDp) * 0.5f
        } else {
            0f
        }

        val targetNodes = resolveOverlayHingeTargetNodes(
            rootNode = targetRootNode,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = visibleHeightDp,
            pxPerDp = pxPerDp,
        )
        for ((idx, node) in targetNodes.withIndex()) {
            val bounds = node.boundsInRoot
            val leftDp = bounds.left / pxPerDp + viewportOffsetXDp
            val rightDp = bounds.right / pxPerDp + viewportOffsetXDp
            val topDp = bounds.top / pxPerDp + viewportOffsetYDp
            val bottomDp = bounds.bottom / pxPerDp + viewportOffsetYDp
            if (rightDp - leftDp <= 0f || bottomDp - topDp <= 0f) continue
            val descriptor = describeSemanticsNode(node, siblingIndex = idx)
            when (postureKind) {
                DevicePostureKind.BOOK -> {
                    val overlap = minOf(rightDp, hingeEndDp) - maxOf(leftDp, hingeStartDp)
                    if (overlap > OVERFLOW_TOLERANCE_DP) {
                        addViolation(
                            LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                            descriptor,
                            "BOOK overlay surface intersects vertical hinge " +
                                "(bounds=[${formatDp(leftDp)}..${formatDp(rightDp)}]dp, " +
                                "hinge=[${formatDp(hingeStartDp)}..${formatDp(hingeEndDp)}]dp)",
                        )
                    }
                }

                DevicePostureKind.TABLETOP -> {
                    val overlap = minOf(bottomDp, hingeEndDp) - maxOf(topDp, hingeStartDp)
                    if (overlap > OVERFLOW_TOLERANCE_DP) {
                        addViolation(
                            LayoutInvariantRule.VERTICAL_CLIPPING,
                            descriptor,
                            "TABLETOP overlay surface intersects horizontal hinge " +
                                "(bounds=[${formatDp(topDp)}..${formatDp(bottomDp)}]dp, " +
                                "hinge=[${formatDp(hingeStartDp)}..${formatDp(hingeEndDp)}]dp)",
                        )
                    }
                }

                DevicePostureKind.FLAT -> Unit
            }
        }
    }

    private fun resolveOverlayHingeTargetNodes(
        rootNode: SemanticsNode,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        pxPerDp: Float,
        excludedTags: Set<String> = emptySet(),
    ): List<SemanticsNode> {
        fun isHingeSafePane(node: SemanticsNode): Boolean {
            val tag = node.config.getOrNull(SemanticsProperties.TestTag) ?: return false
            return (tag.startsWith("hinge_safe_") && tag.endsWith("_pane")) || tag.endsWith("_hinge_pane")
        }

        fun hasHingeSafePaneDescendant(node: SemanticsNode): Boolean = node.children.any { child ->
            isHingeSafePane(child) || hasHingeSafePaneDescendant(child)
        }

        fun isFullViewportNode(node: SemanticsNode): Boolean {
            val widthDp = node.size.width / pxPerDp
            val heightDp = node.size.height / pxPerDp
            return widthDp >= viewportWidthDp - OVERFLOW_TOLERANCE_DP &&
                heightDp >= viewportHeightDp - OVERFLOW_TOLERANCE_DP
        }

        fun hasNonBlankText(node: SemanticsNode): Boolean {
            val texts = node.config.getOrNull(SemanticsProperties.Text)
            if (texts?.any { it.text.isNotBlank() } == true) return true
            val editable = node.config.getOrNull(SemanticsProperties.EditableText)
            return editable?.text?.isNotBlank() == true
        }

        fun isScrimOrBackdrop(node: SemanticsNode): Boolean {
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            if (tag == "ime_keyboard_scrim" ||
                tag == "posture_hinge_spacer" ||
                tag == "world_surface_view" ||
                tag.endsWith("_scrim") ||
                tag.contains("scrim", ignoreCase = true) ||
                tag.contains("backdrop", ignoreCase = true)
            ) {
                return true
            }
            return node.children.isEmpty() && isFullViewportNode(node) && !hasNonBlankText(node)
        }

        fun collectContentRoots(node: SemanticsNode): List<SemanticsNode> {
            val tag = node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
            if (tag.isNotEmpty() && tag in excludedTags) return emptyList()
            if (isScrimOrBackdrop(node)) return emptyList()
            if (isHingeSafePane(node)) return listOf(node)
            val isHostWrapper = tag.startsWith(OverlayRegistry.HOST_ROOT_TAG_PREFIX) ||
                tag.startsWith(CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX) ||
                tag == "non_world_split_host" ||
                tag == "shell_m3_expressive_body_sheet"
            if ((isHostWrapper || isFullViewportNode(node) || hasHingeSafePaneDescendant(node)) &&
                node.children.isNotEmpty() &&
                !hasNonBlankText(node)
            ) {
                val childTargets = node.children.flatMap { child -> collectContentRoots(child) }
                if (childTargets.isNotEmpty()) return childTargets
            }
            return listOf(node)
        }

        return collectContentRoots(rootNode)
    }

    private fun verifyTabletopHingeInvariants(
        composeRule: ComposeContentTestRule,
        viewportHeightDp: Float,
        imeBottomDp: Float = 0f,
        sidePaneVisible: Boolean,
        useShellChrome: Boolean,
        primaryPaneTag: String,
        secondaryPaneTag: String,
        expectToggleBar: Boolean,
        hingeBoundsPx: HingeBoundsPx? = null,
        pxPerDp: Float = 1f,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val visibleHeightDp = (viewportHeightDp - imeBottomDp).coerceAtLeast(0f)
        val primaryNodes = composeRule
            .onAllNodesWithTag(primaryPaneTag, useUnmergedTree = true)
            .fetchSemanticsNodes()
        if (primaryNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='$primaryPaneTag'",
                "TABLETOP posture missing '$primaryPaneTag'",
            )
            return
        }
        val primaryBounds = composeRule
            .onNodeWithTag(primaryPaneTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        if (primaryBounds.height.value <= 0f) {
            addViolation(
                LayoutInvariantRule.COLLAPSED_NODE,
                "tag='$primaryPaneTag'",
                "TABLETOP primary pane has zero height ($primaryBounds)",
            )
        }
        if (primaryBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
            primaryBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$primaryPaneTag'",
                "TABLETOP primary pane overflows visible height (primary=$primaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, imeBottomDp=$imeBottomDp)",
            )
        }

        val (fallbackHingeTopDp, fallbackHingeBottomDp) = resolveFallbackTabletopHingeRangeDp(
            viewportHeightDp = viewportHeightDp,
            hingeBoundsPx = hingeBoundsPx,
            pxPerDp = pxPerDp,
        )
        val isAutoCollapsedForTabletopIme = sidePaneVisible &&
            imeBottomDp > 0f &&
            (visibleHeightDp - fallbackHingeBottomDp) < 120f

        val toggleBounds = if (expectToggleBar && !isAutoCollapsedForTabletopIme) {
            val toggleNodes = composeRule
                .onAllNodesWithTag("non_world_side_pane_toggle", useUnmergedTree = true)
                .fetchSemanticsNodes()
            if (toggleNodes.isEmpty()) {
                addViolation(
                    LayoutInvariantRule.STRUCTURAL,
                    "tag='non_world_side_pane_toggle'",
                    "TABLETOP posture missing 'non_world_side_pane_toggle'",
                )
                return
            }
            val bounds = composeRule
                .onNodeWithTag("non_world_side_pane_toggle", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            if (bounds.height.value < 48f - 1f) {
                addViolation(
                    LayoutInvariantRule.MIN_TOUCH_TARGET,
                    "tag='non_world_side_pane_toggle'",
                    "TABLETOP toggle bar shorter than 48dp minimum ($bounds)",
                )
            }
            if (bounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP) {
                addViolation(
                    LayoutInvariantRule.VERTICAL_CLIPPING,
                    "tag='non_world_side_pane_toggle'",
                    "TABLETOP toggle bar overflows viewport (toggle=$bounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, imeBottomDp=$imeBottomDp)",
                )
            }
            bounds
        } else {
            null
        }

        val hingeNodes = composeRule.onAllNodesWithTag("posture_hinge_spacer", useUnmergedTree = true).fetchSemanticsNodes()
        val secondaryNodes = composeRule
            .onAllNodesWithTag(secondaryPaneTag, useUnmergedTree = true)
            .fetchSemanticsNodes()

        fun verifyTabletopShellChrome(hingeTopDp: Float, hingeBottomDp: Float) {
            if (!useShellChrome) return
            verifyTabletopShellChromeHingeInvariants(
                composeRule = composeRule,
                viewportHeightDp = viewportHeightDp,
                imeBottomDp = imeBottomDp,
                hingeTopDp = hingeTopDp,
                hingeBottomDp = hingeBottomDp,
                addViolation = addViolation,
            )
        }

        if (!sidePaneVisible || isAutoCollapsedForTabletopIme) {
            if (hingeNodes.isNotEmpty()) {
                addViolation(
                    LayoutInvariantRule.STRUCTURAL,
                    "tag='posture_hinge_spacer'",
                    "collapsed TABLETOP posture unexpectedly rendered 'posture_hinge_spacer'",
                )
            }
            if (!sidePaneVisible && secondaryNodes.isNotEmpty()) {
                addViolation(
                    LayoutInvariantRule.STRUCTURAL,
                    "tag='$secondaryPaneTag'",
                    "collapsed TABLETOP posture unexpectedly rendered '$secondaryPaneTag'",
                )
            } else if (isAutoCollapsedForTabletopIme && secondaryNodes.isNotEmpty()) {
                val secondaryBounds = composeRule
                    .onNodeWithTag(secondaryPaneTag, useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                if (secondaryBounds.height.value > OVERFLOW_TOLERANCE_DP) {
                    addViolation(
                        LayoutInvariantRule.STRUCTURAL,
                        "tag='$secondaryPaneTag'",
                        "TABLETOP IME auto-collapse failed to collapse '$secondaryPaneTag' (secondary=$secondaryBounds)",
                    )
                }
            }
            if (toggleBounds != null && primaryBounds.bottom.value > toggleBounds.top.value + OVERFLOW_TOLERANCE_DP) {
                addViolation(
                    LayoutInvariantRule.SIBLING_OVERLAP,
                    "tag='$primaryPaneTag'",
                    "collapsed TABLETOP primary pane overlaps toggle bar (primary=$primaryBounds, toggle=$toggleBounds)",
                )
            }
            val primaryIntersectsHinge = minOf(primaryBounds.bottom.value, fallbackHingeBottomDp) -
                maxOf(primaryBounds.top.value, fallbackHingeTopDp) > OVERFLOW_TOLERANCE_DP
            if (primaryIntersectsHinge) {
                addViolation(
                    LayoutInvariantRule.VERTICAL_CLIPPING,
                    "tag='$primaryPaneTag'",
                    "collapsed TABLETOP primary pane intersects hinge (primary=$primaryBounds, hinge=[$fallbackHingeTopDp..$fallbackHingeBottomDp])",
                )
            }
            verifyTabletopShellChrome(
                hingeTopDp = fallbackHingeTopDp,
                hingeBottomDp = fallbackHingeBottomDp,
            )
            return
        }

        if (hingeNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='posture_hinge_spacer'",
                "TABLETOP posture missing 'posture_hinge_spacer'",
            )
            return
        }
        val hingeBounds = composeRule
            .onNodeWithTag("posture_hinge_spacer", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        verifyTabletopShellChrome(
            hingeTopDp = hingeBounds.top.value,
            hingeBottomDp = hingeBounds.bottom.value,
        )

        if (hingeBounds.height.value < COMPACT_MIN_CREASE_GAP_DP - 1f) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='posture_hinge_spacer'",
                "TABLETOP hinge spacer shorter than minimum crease gap ($hingeBounds)",
            )
        }
        if (primaryBounds.bottom.value > hingeBounds.top.value + OVERFLOW_TOLERANCE_DP) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$primaryPaneTag'",
                "TABLETOP primary pane intersects hinge (primary=$primaryBounds, hinge=$hingeBounds)",
            )
        }
        if (toggleBounds != null && toggleBounds.top.value < hingeBounds.bottom.value - OVERFLOW_TOLERANCE_DP) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='non_world_side_pane_toggle'",
                "TABLETOP toggle bar intersects hinge (toggle=$toggleBounds, hinge=$hingeBounds)",
            )
        }

        if (secondaryNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='$secondaryPaneTag'",
                "expanded TABLETOP posture missing '$secondaryPaneTag'",
            )
            return
        }
        val secondaryBounds = composeRule
            .onNodeWithTag(secondaryPaneTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        if (secondaryBounds.height.value <= 0f) {
            addViolation(
                LayoutInvariantRule.COLLAPSED_NODE,
                "tag='$secondaryPaneTag'",
                "TABLETOP secondary pane has zero height ($secondaryBounds)",
            )
        }
        if (secondaryBounds.top.value < hingeBounds.bottom.value - OVERFLOW_TOLERANCE_DP) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$secondaryPaneTag'",
                "TABLETOP secondary pane intersects hinge (secondary=$secondaryBounds, hinge=$hingeBounds)",
            )
        }
        if (toggleBounds != null &&
            (
                toggleBounds.top.value < secondaryBounds.top.value - OVERFLOW_TOLERANCE_DP ||
                    toggleBounds.bottom.value > secondaryBounds.bottom.value + OVERFLOW_TOLERANCE_DP
                )
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='non_world_side_pane_toggle'",
                "TABLETOP expanded collapse button outside secondary pane (secondary=$secondaryBounds, toggle=$toggleBounds)",
            )
        }
        if (secondaryBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$secondaryPaneTag'",
                "TABLETOP secondary pane overflows viewport (secondary=$secondaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, imeBottomDp=$imeBottomDp)",
            )
        }
    }

    internal fun verifyWideSplitInvariants(
        composeRule: ComposeContentTestRule,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        imeBottomDp: Float = 0f,
        topInsetDp: Float = 0f,
        bottomInsetDp: Float = 0f,
        primaryPaneTag: String,
        secondaryPaneTag: String,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val primaryNodes = composeRule.onAllNodesWithTag(primaryPaneTag, useUnmergedTree = true).fetchSemanticsNodes()
        if (primaryNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='$primaryPaneTag'",
                "wide split missing '$primaryPaneTag'",
            )
            return
        }
        val secondaryNodes = composeRule.onAllNodesWithTag(secondaryPaneTag, useUnmergedTree = true).fetchSemanticsNodes()
        if (secondaryNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='$secondaryPaneTag'",
                "wide split missing '$secondaryPaneTag'",
            )
            return
        }
        val primaryBounds = composeRule
            .onNodeWithTag(primaryPaneTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule
            .onNodeWithTag(secondaryPaneTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        val activeBottomInsetDp = maxOf(imeBottomDp, bottomInsetDp).coerceAtLeast(0f)
        val visibleHeightDp = (viewportHeightDp - activeBottomInsetDp).coerceAtLeast(0f)
        val safeTopDp = topInsetDp.coerceAtLeast(0f)

        if (primaryBounds.width.value <= 0f || secondaryBounds.width.value <= 0f ||
            primaryBounds.height.value <= 0f || secondaryBounds.height.value <= 0f
        ) {
            addViolation(
                LayoutInvariantRule.COLLAPSED_NODE,
                "tag='$primaryPaneTag'",
                "wide split panes have zero dimension (primary=$primaryBounds, secondary=$secondaryBounds)",
            )
        }
        val horizontalOverlapDp = minOf(primaryBounds.right.value, secondaryBounds.right.value) -
            maxOf(primaryBounds.left.value, secondaryBounds.left.value)
        if (horizontalOverlapDp > 2.5f) {
            addViolation(
                LayoutInvariantRule.SIBLING_OVERLAP,
                "tag='$primaryPaneTag'",
                "wide split panes overlap (primary=$primaryBounds, secondary=$secondaryBounds)",
            )
        }
        if (primaryBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
            primaryBounds.right.value > viewportWidthDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$primaryPaneTag'",
                "wide split primary pane overflows viewport (primary=$primaryBounds, viewportWidthDp=$viewportWidthDp)",
            )
        }
        if (secondaryBounds.left.value < -OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.right.value > viewportWidthDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$secondaryPaneTag'",
                "wide split secondary pane overflows viewport (secondary=$secondaryBounds, viewportWidthDp=$viewportWidthDp)",
            )
        }
        if (primaryBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
            primaryBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$primaryPaneTag'",
                "wide split primary pane overflows vertical inset-adjusted viewport " +
                    "(primary=$primaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, " +
                    "imeBottomDp=$imeBottomDp, topInsetDp=$safeTopDp, bottomInsetDp=$bottomInsetDp)",
            )
        }
        if (secondaryBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$secondaryPaneTag'",
                "wide split secondary pane overflows vertical inset-adjusted viewport " +
                    "(secondary=$secondaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, " +
                    "imeBottomDp=$imeBottomDp, topInsetDp=$safeTopDp, bottomInsetDp=$bottomInsetDp)",
            )
        }
    }

    internal fun verifyPortraitStackedSplitInvariants(
        composeRule: ComposeContentTestRule,
        viewportHeightDp: Float,
        imeBottomDp: Float = 0f,
        topInsetDp: Float = 0f,
        bottomInsetDp: Float = 0f,
        primaryPaneTag: String,
        secondaryPaneTag: String,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val primaryNodes = composeRule.onAllNodesWithTag(primaryPaneTag, useUnmergedTree = true).fetchSemanticsNodes()
        if (primaryNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='$primaryPaneTag'",
                "PORTRAIT_STACKED split missing '$primaryPaneTag'",
            )
            return
        }
        val secondaryNodes = composeRule.onAllNodesWithTag(secondaryPaneTag, useUnmergedTree = true).fetchSemanticsNodes()
        if (secondaryNodes.isEmpty()) {
            addViolation(
                LayoutInvariantRule.STRUCTURAL,
                "tag='$secondaryPaneTag'",
                "PORTRAIT_STACKED split missing '$secondaryPaneTag'",
            )
            return
        }
        val primaryBounds = composeRule
            .onNodeWithTag(primaryPaneTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondaryBounds = composeRule
            .onNodeWithTag(secondaryPaneTag, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        val activeBottomInsetDp = maxOf(imeBottomDp, bottomInsetDp).coerceAtLeast(0f)
        val visibleHeightDp = (viewportHeightDp - activeBottomInsetDp).coerceAtLeast(0f)
        val safeTopDp = topInsetDp.coerceAtLeast(0f)

        if (primaryBounds.height.value <= 0f || secondaryBounds.height.value <= 0f) {
            addViolation(
                LayoutInvariantRule.COLLAPSED_NODE,
                "tag='$primaryPaneTag'",
                "PORTRAIT_STACKED split panes have zero height (primary=$primaryBounds, secondary=$secondaryBounds)",
            )
        }
        val verticalOverlapDp = minOf(primaryBounds.bottom.value, secondaryBounds.bottom.value) -
            maxOf(primaryBounds.top.value, secondaryBounds.top.value)
        if (verticalOverlapDp > 2.5f) {
            addViolation(
                LayoutInvariantRule.SIBLING_OVERLAP,
                "tag='$primaryPaneTag'",
                "PORTRAIT_STACKED split panes overlap vertically (primary=$primaryBounds, secondary=$secondaryBounds)",
            )
        }
        if (primaryBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
            primaryBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$primaryPaneTag'",
                "PORTRAIT_STACKED primary pane overflows inset-adjusted viewport " +
                    "(primary=$primaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, " +
                    "imeBottomDp=$imeBottomDp, topInsetDp=$safeTopDp, bottomInsetDp=$bottomInsetDp)",
            )
        }
        if (secondaryBounds.top.value < -OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.bottom.value > visibleHeightDp + OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$secondaryPaneTag'",
                "PORTRAIT_STACKED secondary pane overflows inset-adjusted viewport " +
                    "(secondary=$secondaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, " +
                    "imeBottomDp=$imeBottomDp, topInsetDp=$safeTopDp, bottomInsetDp=$bottomInsetDp)",
            )
        }
    }
}
