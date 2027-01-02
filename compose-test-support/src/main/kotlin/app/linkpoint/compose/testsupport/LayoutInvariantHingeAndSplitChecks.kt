package app.linkpoint.compose.testsupport

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width

/**
 * Foldable hinge and split-pane layout invariant checks shared by [LayoutInvariantCore] and
 * `:app` form-factor matrix adapters.
 */
object LayoutInvariantHingeAndSplitChecks {
    private const val COMPACT_MIN_CREASE_GAP_DP = 8f
    private const val SHELL_TOP_BAR_FRAME_TEST_TAG = "shell_top_bar_frame"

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
        hingeBoundsPx: LayoutHingeBoundsPx?,
        pxPerDp: Float,
    ): Pair<Float, Float> = if (hingeBoundsPx != null && pxPerDp > 0f) {
        hingeBoundsPx.left / pxPerDp to hingeBoundsPx.right / pxPerDp
    } else {
        val expectedHingeMidDp = viewportWidthDp * 0.5f
        (expectedHingeMidDp - 10f) to (expectedHingeMidDp + 10f)
    }

    fun resolveFallbackTabletopHingeRangeDp(
        viewportHeightDp: Float,
        hingeBoundsPx: LayoutHingeBoundsPx?,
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
                val chromeIntersectsHinge = horizontalOverlap > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
                if (chromeIntersectsHinge) {
                    addViolation(
                        LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                        "tag='$tag'",
                        "BOOK shell chrome '$tag' intersects vertical hinge (chrome=$chromeBounds, hinge=[$hingeLeftDp..$hingeRightDp])",
                    )
                }
                if (chromeBounds.left.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
                    chromeBounds.right.value > viewportWidthDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
                ) {
                    addViolation(
                        LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                        "tag='$tag'",
                        "BOOK shell chrome '$tag' overflows viewport (chrome=$chromeBounds, viewportWidthDp=$viewportWidthDp)",
                    )
                }
                if (chromeBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
                    chromeBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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
                    maxOf(chromeBounds.top.value, hingeTopDp) > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
                if (chromeIntersectsHinge) {
                    addViolation(
                        LayoutInvariantRule.VERTICAL_CLIPPING,
                        "tag='$tag'",
                        "TABLETOP shell chrome '$tag' intersects horizontal hinge " +
                            "(chrome=$chromeBounds, hinge=[$hingeTopDp..$hingeBottomDp])",
                    )
                }
                if (chromeBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
                    chromeBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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

    fun verifyNonSplitBookHingeInvariants(
        composeRule: ComposeContentTestRule,
        hostNode: SemanticsNode,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        imeBottomDp: Float,
        useShellChrome: Boolean,
        hingeBoundsPx: LayoutHingeBoundsPx?,
        pxPerDp: Float,
        hostRootTagPrefixes: List<String> = emptyList(),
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
            hostRootTagPrefixes = hostRootTagPrefixes,
        )
        for ((idx, node) in contentNodes.withIndex()) {
            val bounds = node.boundsInRoot
            val leftDp = bounds.left / pxPerDp
            val rightDp = bounds.right / pxPerDp
            val topDp = bounds.top / pxPerDp
            val bottomDp = bounds.bottom / pxPerDp
            if (rightDp - leftDp <= 0f || bottomDp - topDp <= 0f) continue
            val overlap = minOf(rightDp, hingeRightDp) - maxOf(leftDp, hingeLeftDp)
            if (overlap > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
                val descriptor = LayoutInvariantCore.describeSemanticsNode(node, siblingIndex = idx)
                addViolation(
                    LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                    descriptor,
                    "Non-split BOOK content intersects vertical hinge " +
                        "(bounds=[${LayoutInvariantCore.formatDp(leftDp)}..${LayoutInvariantCore.formatDp(rightDp)}]dp, " +
                        "hinge=[${LayoutInvariantCore.formatDp(hingeLeftDp)}..${LayoutInvariantCore.formatDp(hingeRightDp)}]dp)",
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

    fun verifyNonSplitTabletopHingeInvariants(
        composeRule: ComposeContentTestRule,
        hostNode: SemanticsNode,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        imeBottomDp: Float,
        useShellChrome: Boolean,
        hingeBoundsPx: LayoutHingeBoundsPx?,
        pxPerDp: Float,
        hostRootTagPrefixes: List<String> = emptyList(),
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
            hostRootTagPrefixes = hostRootTagPrefixes,
        )
        for ((idx, node) in contentNodes.withIndex()) {
            val bounds = node.boundsInRoot
            val leftDp = bounds.left / pxPerDp
            val rightDp = bounds.right / pxPerDp
            val topDp = bounds.top / pxPerDp
            val bottomDp = bounds.bottom / pxPerDp
            if (rightDp - leftDp <= 0f || bottomDp - topDp <= 0f) continue
            val overlap = minOf(bottomDp, hingeBottomDp) - maxOf(topDp, hingeTopDp)
            if (overlap > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
                val descriptor = LayoutInvariantCore.describeSemanticsNode(node, siblingIndex = idx)
                addViolation(
                    LayoutInvariantRule.VERTICAL_CLIPPING,
                    descriptor,
                    "Non-split TABLETOP content intersects horizontal hinge " +
                        "(bounds=[${LayoutInvariantCore.formatDp(topDp)}..${LayoutInvariantCore.formatDp(bottomDp)}]dp, " +
                        "hinge=[${LayoutInvariantCore.formatDp(hingeTopDp)}..${LayoutInvariantCore.formatDp(hingeBottomDp)}]dp)",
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

    fun verifyBookHingeInvariants(
        composeRule: ComposeContentTestRule,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        imeBottomDp: Float = 0f,
        sidePaneVisible: Boolean = true,
        useShellChrome: Boolean,
        primaryPaneTag: String,
        secondaryPaneTag: String,
        hingeBoundsPx: LayoutHingeBoundsPx? = null,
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
        if (primaryBounds.left.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            primaryBounds.right.value > viewportWidthDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$primaryPaneTag'",
                "BOOK primary pane overflows viewport (primary=$primaryBounds, viewportWidthDp=$viewportWidthDp)",
            )
        }
        if (primaryBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            primaryBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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
                    maxOf(primaryBounds.left.value, hingeBounds.left.value) > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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
                    maxOf(primaryBounds.left.value, hingeLeftDp) > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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
            maxOf(primaryBounds.left.value, hingeBounds.left.value) > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
        if (primaryIntersectsHinge) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$primaryPaneTag'",
                "BOOK primary pane intersects hinge (primary=$primaryBounds, hinge=$hingeBounds)",
            )
        }
        val secondaryIntersectsHinge = minOf(secondaryBounds.right.value, hingeBounds.right.value) -
            maxOf(secondaryBounds.left.value, hingeBounds.left.value) > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
        if (secondaryIntersectsHinge) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$secondaryPaneTag'",
                "BOOK secondary pane intersects hinge (secondary=$secondaryBounds, hinge=$hingeBounds)",
            )
        }
        if (secondaryBounds.left.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.right.value > viewportWidthDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$secondaryPaneTag'",
                "BOOK secondary pane overflows viewport (secondary=$secondaryBounds, viewportWidthDp=$viewportWidthDp)",
            )
        }
        if (secondaryBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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

    fun verifyOverlayHingeInvariants(
        targetRootNode: SemanticsNode,
        postureKind: LayoutPostureKind,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        pxPerDp: Float,
        visibleHeightDp: Float = viewportHeightDp,
        hingeBoundsPx: LayoutHingeBoundsPx? = null,
        hostRootTagPrefixes: List<String> = emptyList(),
        addViolation: (LayoutInvariantRule, String, String) -> Unit,
    ) {
        val (hingeStartDp, hingeEndDp) = when (postureKind) {
            LayoutPostureKind.BOOK -> {
                if (hingeBoundsPx != null) {
                    hingeBoundsPx.left / pxPerDp to hingeBoundsPx.right / pxPerDp
                } else {
                    val start = viewportWidthDp * 0.5f - OVERLAY_HINGE_HALF_THICKNESS_DP
                    start to (start + OVERLAY_HINGE_HALF_THICKNESS_DP * 2f)
                }
            }

            LayoutPostureKind.TABLETOP -> {
                if (hingeBoundsPx != null) {
                    hingeBoundsPx.top / pxPerDp to hingeBoundsPx.bottom / pxPerDp
                } else {
                    val start = viewportHeightDp * 0.5f - OVERLAY_HINGE_HALF_THICKNESS_DP
                    start to (start + OVERLAY_HINGE_HALF_THICKNESS_DP * 2f)
                }
            }

            LayoutPostureKind.FLAT -> return
        }

        val rootWidthDp = targetRootNode.size.width / pxPerDp
        val rootHeightDp = targetRootNode.size.height / pxPerDp
        val isDialogOrPopupRoot = targetRootNode.config.contains(SemanticsProperties.IsDialog) ||
            targetRootNode.config.contains(SemanticsProperties.IsPopup)
        val viewportOffsetXDp = if (isDialogOrPopupRoot && rootWidthDp > 0f && rootWidthDp < viewportWidthDp - LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
            (viewportWidthDp - rootWidthDp) * 0.5f
        } else {
            0f
        }
        val viewportOffsetYDp = if (isDialogOrPopupRoot && rootHeightDp > 0f && rootHeightDp < viewportHeightDp - LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
            (viewportHeightDp - rootHeightDp) * 0.5f
        } else {
            0f
        }

        val targetNodes = resolveOverlayHingeTargetNodes(
            rootNode = targetRootNode,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = visibleHeightDp,
            pxPerDp = pxPerDp,
            hostRootTagPrefixes = hostRootTagPrefixes,
        )
        for ((idx, node) in targetNodes.withIndex()) {
            val bounds = node.boundsInRoot
            val leftDp = bounds.left / pxPerDp + viewportOffsetXDp
            val rightDp = bounds.right / pxPerDp + viewportOffsetXDp
            val topDp = bounds.top / pxPerDp + viewportOffsetYDp
            val bottomDp = bounds.bottom / pxPerDp + viewportOffsetYDp
            if (rightDp - leftDp <= 0f || bottomDp - topDp <= 0f) continue
            val descriptor = LayoutInvariantCore.describeSemanticsNode(node, siblingIndex = idx)
            when (postureKind) {
                LayoutPostureKind.BOOK -> {
                    val overlap = minOf(rightDp, hingeEndDp) - maxOf(leftDp, hingeStartDp)
                    if (overlap > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
                        addViolation(
                            LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                            descriptor,
                            "BOOK overlay surface intersects vertical hinge " +
                                "(bounds=[${LayoutInvariantCore.formatDp(leftDp)}..${LayoutInvariantCore.formatDp(rightDp)}]dp, " +
                                "hinge=[${LayoutInvariantCore.formatDp(hingeStartDp)}..${LayoutInvariantCore.formatDp(hingeEndDp)}]dp)",
                        )
                    }
                }

                LayoutPostureKind.TABLETOP -> {
                    val overlap = minOf(bottomDp, hingeEndDp) - maxOf(topDp, hingeStartDp)
                    if (overlap > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
                        addViolation(
                            LayoutInvariantRule.VERTICAL_CLIPPING,
                            descriptor,
                            "TABLETOP overlay surface intersects horizontal hinge " +
                                "(bounds=[${LayoutInvariantCore.formatDp(topDp)}..${LayoutInvariantCore.formatDp(bottomDp)}]dp, " +
                                "hinge=[${LayoutInvariantCore.formatDp(hingeStartDp)}..${LayoutInvariantCore.formatDp(hingeEndDp)}]dp)",
                        )
                    }
                }

                LayoutPostureKind.FLAT -> Unit
            }
        }
    }

    private fun resolveOverlayHingeTargetNodes(
        rootNode: SemanticsNode,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        pxPerDp: Float,
        excludedTags: Set<String> = emptySet(),
        hostRootTagPrefixes: List<String> = emptyList(),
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
            return widthDp >= viewportWidthDp - LayoutInvariantCore.OVERFLOW_TOLERANCE_DP &&
                heightDp >= viewportHeightDp - LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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
            val isHostWrapper = hostRootTagPrefixes.any { tag.startsWith(it) } ||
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

    fun verifyTabletopHingeInvariants(
        composeRule: ComposeContentTestRule,
        viewportHeightDp: Float,
        imeBottomDp: Float = 0f,
        sidePaneVisible: Boolean,
        useShellChrome: Boolean,
        primaryPaneTag: String,
        secondaryPaneTag: String,
        expectToggleBar: Boolean,
        hingeBoundsPx: LayoutHingeBoundsPx? = null,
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
        if (primaryBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            primaryBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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
            if (bounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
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
                if (secondaryBounds.height.value > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
                    addViolation(
                        LayoutInvariantRule.STRUCTURAL,
                        "tag='$secondaryPaneTag'",
                        "TABLETOP IME auto-collapse failed to collapse '$secondaryPaneTag' (secondary=$secondaryBounds)",
                    )
                }
            }
            if (toggleBounds != null && primaryBounds.bottom.value > toggleBounds.top.value + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
                addViolation(
                    LayoutInvariantRule.SIBLING_OVERLAP,
                    "tag='$primaryPaneTag'",
                    "collapsed TABLETOP primary pane overlaps toggle bar (primary=$primaryBounds, toggle=$toggleBounds)",
                )
            }
            val primaryIntersectsHinge = minOf(primaryBounds.bottom.value, fallbackHingeBottomDp) -
                maxOf(primaryBounds.top.value, fallbackHingeTopDp) > LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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
        if (primaryBounds.bottom.value > hingeBounds.top.value + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$primaryPaneTag'",
                "TABLETOP primary pane intersects hinge (primary=$primaryBounds, hinge=$hingeBounds)",
            )
        }
        if (toggleBounds != null && toggleBounds.top.value < hingeBounds.bottom.value - LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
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
        if (secondaryBounds.top.value < hingeBounds.bottom.value - LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$secondaryPaneTag'",
                "TABLETOP secondary pane intersects hinge (secondary=$secondaryBounds, hinge=$hingeBounds)",
            )
        }
        if (toggleBounds != null &&
            (
                toggleBounds.top.value < secondaryBounds.top.value - LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
                    toggleBounds.bottom.value > secondaryBounds.bottom.value + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
                )
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='non_world_side_pane_toggle'",
                "TABLETOP expanded collapse button outside secondary pane (secondary=$secondaryBounds, toggle=$toggleBounds)",
            )
        }
        if (secondaryBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$secondaryPaneTag'",
                "TABLETOP secondary pane overflows viewport (secondary=$secondaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, imeBottomDp=$imeBottomDp)",
            )
        }
    }

    fun verifyWideSplitInvariants(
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
        if (primaryBounds.left.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            primaryBounds.right.value > viewportWidthDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$primaryPaneTag'",
                "wide split primary pane overflows viewport (primary=$primaryBounds, viewportWidthDp=$viewportWidthDp)",
            )
        }
        if (secondaryBounds.left.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.right.value > viewportWidthDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.HORIZONTAL_OVERFLOW,
                "tag='$secondaryPaneTag'",
                "wide split secondary pane overflows viewport (secondary=$secondaryBounds, viewportWidthDp=$viewportWidthDp)",
            )
        }
        if (primaryBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            primaryBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$primaryPaneTag'",
                "wide split primary pane overflows vertical inset-adjusted viewport " +
                    "(primary=$primaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, " +
                    "imeBottomDp=$imeBottomDp, topInsetDp=$safeTopDp, bottomInsetDp=$bottomInsetDp)",
            )
        }
        if (secondaryBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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

    fun verifyPortraitStackedSplitInvariants(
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
        if (primaryBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            primaryBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
        ) {
            addViolation(
                LayoutInvariantRule.VERTICAL_CLIPPING,
                "tag='$primaryPaneTag'",
                "PORTRAIT_STACKED primary pane overflows inset-adjusted viewport " +
                    "(primary=$primaryBounds, visibleHeightDp=$visibleHeightDp, viewportHeightDp=$viewportHeightDp, " +
                    "imeBottomDp=$imeBottomDp, topInsetDp=$safeTopDp, bottomInsetDp=$bottomInsetDp)",
            )
        }
        if (secondaryBounds.top.value < -LayoutInvariantCore.OVERFLOW_TOLERANCE_DP ||
            secondaryBounds.bottom.value > visibleHeightDp + LayoutInvariantCore.OVERFLOW_TOLERANCE_DP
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
