package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.compose.testsupport.LayoutHingeBoundsPx
import app.linkpoint.compose.testsupport.LayoutInvariantCore
import app.linkpoint.compose.testsupport.LayoutInvariantHingeAndSplitChecks
import app.linkpoint.compose.testsupport.LayoutPostureKind

typealias LayoutInteractionMode = app.linkpoint.compose.testsupport.LayoutInteractionMode
typealias LayoutInvariantRule = app.linkpoint.compose.testsupport.LayoutInvariantRule
typealias LayoutInvariantViolation = app.linkpoint.compose.testsupport.LayoutInvariantViolation

/**
 * Thin `:app` adapter around [LayoutInvariantCore] binding [CatalogScreenRegistry],
 * [OverlayRegistry], [DevicePostureKind], and [HingeBoundsPx] to the shared Compose layout
 * invariant engine in `:compose-test-support`.
 */
object LayoutInvariantChecker {

    private const val OVERFLOW_TOLERANCE_DP = 1.5f
    internal const val MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP =
        LayoutInvariantCore.MIN_PRIMARY_SCROLL_VIEWPORT_HEIGHT_DP

    private const val SPLIT_PRIMARY_PANE_TAG = "non_world_split_primary_pane"
    private const val SPLIT_SECONDARY_PANE_TAG = "non_world_split_secondary_pane"
    private const val WORLD_SPLIT_PRIMARY_PANE_TAG = "world_split_primary_pane"
    private const val WORLD_SPLIT_SECONDARY_PANE_TAG = "world_split_secondary_pane"
    private const val LOGIN_SPLIT_PRIMARY_PANE_TAG = "login_split_primary_pane"
    private const val LOGIN_SPLIT_SECONDARY_PANE_TAG = "login_split_secondary_pane"

    private val APP_HOST_ROOT_TAG_PREFIXES = listOf(
        OverlayRegistry.HOST_ROOT_TAG_PREFIX,
        CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX,
        "overlay_matrix_root_",
    )

    private fun DevicePostureKind.toCorePosture(): LayoutPostureKind = when (this) {
        DevicePostureKind.FLAT -> LayoutPostureKind.FLAT
        DevicePostureKind.BOOK -> LayoutPostureKind.BOOK
        DevicePostureKind.TABLETOP -> LayoutPostureKind.TABLETOP
    }

    private fun HingeBoundsPx.toCoreHinge(): LayoutHingeBoundsPx = LayoutHingeBoundsPx(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
    )

    fun resolveTopmostDialogOrRootInteraction(
        composeRule: ComposeContentTestRule,
        useUnmergedTree: Boolean = false,
    ): SemanticsNodeInteraction = LayoutInvariantCore.resolveTopmostDialogOrRootInteraction(
        composeRule = composeRule,
        useUnmergedTree = useUnmergedTree,
    )

    fun resolveTopmostDialogOrRootNode(
        composeRule: ComposeContentTestRule,
        useUnmergedTree: Boolean = true,
    ): SemanticsNode = LayoutInvariantCore.resolveTopmostDialogOrRootNode(
        composeRule = composeRule,
        useUnmergedTree = useUnmergedTree,
    )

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
    ): List<LayoutInvariantViolation> = LayoutInvariantCore.collectSurfaceViolations(
        composeRule = composeRule,
        surfaceId = surfaceId,
        surfaceDisplayName = surfaceDisplayName,
        configName = configName,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        rootNode = rootNode,
        useDialogRootIfPresent = useDialogRootIfPresent,
        fontScale = fontScale,
        postureKind = postureKind.toCorePosture(),
        layoutDirection = layoutDirection,
        interactionMode = interactionMode,
        checkMidWordWrap = checkMidWordWrap,
        imeBottomDp = imeBottomDp,
        hingeBoundsPx = hingeBoundsPx?.toCoreHinge(),
        hostRootTagPrefixes = APP_HOST_ROOT_TAG_PREFIXES,
    )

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
        val coreHinge = config.hingeBoundsPx?.toCoreHinge()
        if (usesSplit && config.postureKind == DevicePostureKind.BOOK) {
            val isCollapsedWorldBook = isWorldSplitHost && !config.sidePaneVisible
            val bookPrimaryPaneTag = if (isCollapsedWorldBook) entry.primaryRootTag else primaryPaneTag
            LayoutInvariantHingeAndSplitChecks.verifyBookHingeInvariants(
                composeRule = composeRule,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                sidePaneVisible = if (isLoginSplitHost) true else config.sidePaneVisible,
                useShellChrome = if (isLoginSplitHost) false else config.useShellChrome,
                primaryPaneTag = bookPrimaryPaneTag,
                secondaryPaneTag = secondaryPaneTag,
                hingeBoundsPx = coreHinge,
                pxPerDp = pxPerDp,
                addViolation = ::addViolation,
            )
        } else if (usesSplit && config.postureKind == DevicePostureKind.TABLETOP) {
            val isCollapsedWorldTabletop = isWorldSplitHost && !config.sidePaneVisible
            val isTabletopImeAutoCollapse = config.imeBottomDp > 0f && run {
                val (_, fallbackHingeBottomDp) = LayoutInvariantHingeAndSplitChecks.resolveFallbackTabletopHingeRangeDp(
                    viewportHeightDp = config.viewportHeightDp,
                    hingeBoundsPx = coreHinge,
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
            LayoutInvariantHingeAndSplitChecks.verifyTabletopHingeInvariants(
                composeRule = composeRule,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                sidePaneVisible = if (isLoginSplitHost) true else config.sidePaneVisible,
                useShellChrome = if (isLoginSplitHost) false else config.useShellChrome,
                primaryPaneTag = tabletopTopPaneTag,
                secondaryPaneTag = tabletopBottomPaneTag,
                expectToggleBar = !isWorldSplitHost && !isLoginSplitHost,
                hingeBoundsPx = coreHinge,
                pxPerDp = pxPerDp,
                addViolation = ::addViolation,
            )
        } else if (!usesSplit && config.postureKind == DevicePostureKind.BOOK) {
            LayoutInvariantHingeAndSplitChecks.verifyNonSplitBookHingeInvariants(
                composeRule = composeRule,
                hostNode = hostNode,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                useShellChrome = config.useShellChrome,
                hingeBoundsPx = coreHinge,
                pxPerDp = pxPerDp,
                hostRootTagPrefixes = APP_HOST_ROOT_TAG_PREFIXES,
                addViolation = ::addViolation,
            )
        } else if (!usesSplit && config.postureKind == DevicePostureKind.TABLETOP) {
            LayoutInvariantHingeAndSplitChecks.verifyNonSplitTabletopHingeInvariants(
                composeRule = composeRule,
                hostNode = hostNode,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                imeBottomDp = config.imeBottomDp,
                useShellChrome = config.useShellChrome,
                hingeBoundsPx = coreHinge,
                pxPerDp = pxPerDp,
                hostRootTagPrefixes = APP_HOST_ROOT_TAG_PREFIXES,
                addViolation = ::addViolation,
            )
        } else if (flatSplitMode == SplitCockpitMode.WIDE_HORIZONTAL) {
            LayoutInvariantHingeAndSplitChecks.verifyWideSplitInvariants(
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
            LayoutInvariantHingeAndSplitChecks.verifyPortraitStackedSplitInvariants(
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
        LayoutInvariantCore.walkSurfaceSemanticsTree(
            rootNode = hostNode,
            screenId = entry.id,
            screenDisplayName = entry.displayName,
            configName = config.name,
            cellLabel = cellLabel,
            viewportWidthDp = config.viewportWidthDp,
            viewportHeightDp = config.viewportHeightDp,
            visibleHeightDp = visibleHeightDp,
            pxPerDp = pxPerDp,
            primaryControlTags = entry.primaryControlTags.toSet(),
            checkMidWordWrap = config.checkMidWordWrap,
            hostRootTagPrefixes = APP_HOST_ROOT_TAG_PREFIXES,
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
        if (config.postureKind == DevicePostureKind.BOOK || config.postureKind == DevicePostureKind.TABLETOP) {
            LayoutInvariantHingeAndSplitChecks.verifyOverlayHingeInvariants(
                targetRootNode = rootNode,
                postureKind = config.postureKind.toCorePosture(),
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                pxPerDp = pxPerDp,
                hingeBoundsPx = config.hingeBoundsPx?.toCoreHinge(),
                hostRootTagPrefixes = APP_HOST_ROOT_TAG_PREFIXES,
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

        LayoutInvariantCore.walkSurfaceSemanticsTree(
            rootNode = rootNode,
            screenId = screenId,
            screenDisplayName = screenDisplayName,
            configName = config.name,
            cellLabel = cellLabel,
            viewportWidthDp = config.viewportWidthDp,
            viewportHeightDp = config.viewportHeightDp,
            visibleHeightDp = visibleHeightDp,
            pxPerDp = pxPerDp,
            primaryControlTags = primaryControlTags.toSet(),
            checkMidWordWrap = config.checkMidWordWrap,
            hostRootTagPrefixes = APP_HOST_ROOT_TAG_PREFIXES,
            violations = violations,
        )

        return violations
    }

    internal fun findMidWordWrapToken(result: TextLayoutResult): String? = LayoutInvariantCore.findMidWordWrapToken(result)

    internal fun describeSemanticsNode(node: SemanticsNode, siblingIndex: Int = 0): String = LayoutInvariantCore.describeSemanticsNode(node, siblingIndex)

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
    ) = LayoutInvariantHingeAndSplitChecks.verifyWideSplitInvariants(
        composeRule = composeRule,
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        imeBottomDp = imeBottomDp,
        topInsetDp = topInsetDp,
        bottomInsetDp = bottomInsetDp,
        primaryPaneTag = primaryPaneTag,
        secondaryPaneTag = secondaryPaneTag,
        addViolation = addViolation,
    )

    internal fun verifyPortraitStackedSplitInvariants(
        composeRule: ComposeContentTestRule,
        viewportHeightDp: Float,
        imeBottomDp: Float = 0f,
        topInsetDp: Float = 0f,
        bottomInsetDp: Float = 0f,
        primaryPaneTag: String,
        secondaryPaneTag: String,
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) = LayoutInvariantHingeAndSplitChecks.verifyPortraitStackedSplitInvariants(
        composeRule = composeRule,
        viewportHeightDp = viewportHeightDp,
        imeBottomDp = imeBottomDp,
        topInsetDp = topInsetDp,
        bottomInsetDp = bottomInsetDp,
        primaryPaneTag = primaryPaneTag,
        secondaryPaneTag = secondaryPaneTag,
        addViolation = addViolation,
    )
}
