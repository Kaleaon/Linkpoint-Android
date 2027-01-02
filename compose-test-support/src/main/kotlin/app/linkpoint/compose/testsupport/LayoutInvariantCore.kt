package app.linkpoint.compose.testsupport

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import java.util.Locale
import kotlin.math.abs

/**
 * Shared Compose semantics-tree layout invariant engine with 8 independent rule passes:
 * structural presence, scoped horizontal bounds & clipping, scoped vertical scroll bounds &
 * clipping, minimum interactive touch-target sizing, collapsed-node detection, sibling overlap,
 * text visual overflow, and mid-word text wrapping.
 *
 * Independent of `:app` screen/overlay registries so both `:app` and `:wear` tests share the exact
 * same invariant engine.
 */
object LayoutInvariantCore {
    internal const val OVERFLOW_TOLERANCE_DP = 1.5f
    private const val HORIZONTAL_CLIP_TOLERANCE_DP = 1.5f
    private const val VERTICAL_CLIP_TOLERANCE_DP = 2.0f
    private const val MIN_TOUCH_TARGET_DP = 48.0f
    private const val TOUCH_TARGET_TOLERANCE_DP = 0.5f
    private const val SIBLING_OVERLAP_TOLERANCE_DP = 2.0f
    private const val TEXT_OVERFLOW_TOLERANCE_DP = 2.0f
    const val MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP = 72.0f

    private const val SPLIT_PRIMARY_PANE_TAG = "non_world_split_primary_pane"
    private const val SPLIT_SECONDARY_PANE_TAG = "non_world_split_secondary_pane"
    private const val WORLD_SPLIT_PRIMARY_PANE_TAG = "world_split_primary_pane"
    private const val WORLD_SPLIT_SECONDARY_PANE_TAG = "world_split_secondary_pane"
    private const val LOGIN_SPLIT_PRIMARY_PANE_TAG = "login_split_primary_pane"
    private const val LOGIN_SPLIT_SECONDARY_PANE_TAG = "login_split_secondary_pane"

    private val DEFAULT_HOST_ROOT_TAG_PREFIXES = listOf(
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

    internal data class FloatRangeDp(val start: Float, val end: Float) {
        val span: Float get() = end - start

        fun intersect(other: FloatRangeDp): FloatRangeDp = FloatRangeDp(maxOf(start, other.start), minOf(end, other.end))
    }

    internal data class TraversalScope(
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
        val applyRootTransformScale: Boolean = false,
        val hostRootTagPrefixes: List<String> = DEFAULT_HOST_ROOT_TAG_PREFIXES,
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
        postureKind: LayoutPostureKind = LayoutPostureKind.FLAT,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        interactionMode: LayoutInteractionMode = LayoutInteractionMode.TOUCH,
        checkMidWordWrap: Boolean = viewportWidthDp < 360f || fontScale >= 1.5f,
        imeBottomDp: Float = 0f,
        hingeBoundsPx: LayoutHingeBoundsPx? = null,
        applyRootTransformScale: Boolean = false,
        hostRootTagPrefixes: List<String> = DEFAULT_HOST_ROOT_TAG_PREFIXES,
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
            applyRootTransformScale = applyRootTransformScale,
            hostRootTagPrefixes = hostRootTagPrefixes,
        )

        if (postureKind == LayoutPostureKind.BOOK || postureKind == LayoutPostureKind.TABLETOP) {
            LayoutInvariantHingeAndSplitChecks.verifyOverlayHingeInvariants(
                targetRootNode = targetRootNode,
                postureKind = postureKind,
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                visibleHeightDp = visibleHeightDp,
                pxPerDp = pxPerDp,
                hingeBoundsPx = hingeBoundsPx,
                hostRootTagPrefixes = hostRootTagPrefixes,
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

    fun walkSurfaceSemanticsTree(
        rootNode: SemanticsNode,
        screenId: String,
        screenDisplayName: String,
        configName: String,
        cellLabel: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        visibleHeightDp: Float,
        pxPerDp: Float,
        primaryControlTags: Set<String> = emptySet(),
        interactionMode: LayoutInteractionMode = LayoutInteractionMode.TOUCH,
        checkMidWordWrap: Boolean = false,
        hostRootTagPrefixes: List<String> = DEFAULT_HOST_ROOT_TAG_PREFIXES,
        violations: MutableList<LayoutInvariantViolation>,
    ) {
        val rootScope = TraversalScope(
            cellLabel = cellLabel,
            screenId = screenId,
            screenDisplayName = screenDisplayName,
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            pxPerDp = pxPerDp,
            primaryControlTags = primaryControlTags,
            activeHorizontalBoundsDp = FloatRangeDp(0f, viewportWidthDp),
            activeVerticalBoundsDp = FloatRangeDp(0f, visibleHeightDp),
            horizontalScrollViewportDp = null,
            verticalScrollViewportDp = null,
            inHorizontalScroll = false,
            inVerticalScroll = false,
            inPannableViewport = false,
            inOverlayOptOut = false,
            hasSatisfiedClickableAncestor = false,
            minTouchTargetDp = interactionMode.minTargetDp,
            checkMidWordWrap = checkMidWordWrap,
            hostRootTagPrefixes = hostRootTagPrefixes,
        )
        walkSemanticsTree(
            node = rootNode,
            siblingIndex = 0,
            scope = rootScope,
            violations = violations,
        )
    }

    internal fun walkSemanticsTree(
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
            applyRootTransformScale = scope.isPopupRoot || scope.applyRootTransformScale,
            hostRootTagPrefixes = scope.hostRootTagPrefixes,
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
            applyRootTransformScale = scope.isPopupRoot || scope.applyRootTransformScale,
            hostRootTagPrefixes = scope.hostRootTagPrefixes,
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

    fun findMidWordWrapToken(result: TextLayoutResult): String? {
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
        hostRootTagPrefixes: List<String> = DEFAULT_HOST_ROOT_TAG_PREFIXES,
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

        var signedScaleX = 1f
        var signedScaleY = 1f
        if (applyRootTransformScale) {
            val coords = node.layoutInfo.coordinates
            if (coords.isAttached) {
                val origin = coords.localToRoot(Offset.Zero)
                val unitX = coords.localToRoot(Offset(100f, 0f))
                val unitY = coords.localToRoot(Offset(0f, 100f))
                val measuredDx = (unitX.x - origin.x) / 100f
                val measuredDy = (unitY.y - origin.y) / 100f
                if (abs(measuredDx) > 0f) signedScaleX = measuredDx
                if (abs(measuredDy) > 0f) signedScaleY = measuredDy
            }
        }
        val anchorX = node.positionInRoot.x / pxPerDp
        val anchorY = node.positionInRoot.y / pxPerDp
        val endX = anchorX + widthDp * signedScaleX
        val endY = anchorY + heightDp * signedScaleY
        val unclippedLeftDp = minOf(anchorX, endX)
        val unclippedRightDp = maxOf(anchorX, endX)
        val unclippedTopDp = minOf(anchorY, endY)
        val unclippedBottomDp = maxOf(anchorY, endY)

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
        val isHostRootNode = tagLower != null && hostRootTagPrefixes.any { tagLower.startsWith(it) }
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
    fun describeSemanticsNode(node: SemanticsNode, siblingIndex: Int = 0): String {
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

    internal fun formatDp(value: Float): String = String.format(Locale.US, "%.1f", value)
}
