package app.linkpoint.viewer.ui

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WorldHudCoordinatorPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun perClusterScalesEnforce48DpTouchTargetFloorsEvenAt75Percent() {
        val minScale = app.linkpoint.viewer.data.HudOverlayLayoutSettings.MIN_CLUSTER_SCALE
        assertEquals(HUD_MIN_TOUCH_TARGET, computeScaledTouchTargetDp(scale = minScale))
        assertEquals(HUD_MIN_TOUCH_TARGET, computeScaledTouchTargetDp(scale = 0.10f))
        assertTrue(
            "140% scale must grow touch target above 48dp",
            computeScaledTouchTargetDp(scale = app.linkpoint.viewer.data.HudOverlayLayoutSettings.MAX_CLUSTER_SCALE) > HUD_MIN_TOUCH_TARGET,
        )

        val viewports = listOf(360.dp to 800.dp, 720.dp to 360.dp, 1024.dp to 768.dp)
        for ((w, h) in viewports) {
            val joy = computeJoystickDiameter(
                viewportWidthDp = w,
                viewportHeightDp = h,
                scale = minScale,
                extraHorizontalInsetDp = 24.dp,
                extraBottomInsetDp = 24.dp,
            )
            assertTrue("Joystick diameter ($joy) must remain >= 48dp on ${w}x$h", joy >= HUD_MIN_TOUCH_TARGET)

            val dpadBtn = computeDpadButtonSizeDp(
                viewportWidthDp = w,
                viewportHeightDp = h,
                scale = minScale,
                extraHorizontalInsetDp = 24.dp,
                extraBottomInsetDp = 24.dp,
            )
            assertTrue("D-pad button ($dpadBtn) must remain >= 48dp on ${w}x$h", dpadBtn >= HUD_MIN_TOUCH_TARGET)
        }

        val (narrowW, narrowH) = computeMovementToolbarSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = true,
            isTabletViewport = true,
            scale = minScale,
        )
        assertTrue("2-col movement toolbar width ($narrowW) must fit two >=48dp buttons", narrowW >= 96f)
        assertTrue("2-row movement toolbar height ($narrowH) must fit two >=48dp buttons", narrowH >= 96f)
    }

    @Test
    fun perClusterScalesMaintainZeroOverlapAndInBoundsAcross75_100_And140PercentOnAllViewports() {
        val viewports = listOf(
            360f to 800f,
            720f to 360f,
            1024f to 768f,
        )
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val paddings = listOf(0f, 0.30f) // 0dp and 24dp extra edge insets

        for ((width, height) in viewports) {
            for (scale in scales) {
                for (padding in paddings) {
                    val layout = app.linkpoint.viewer.data.HudOverlayLayoutSettings(
                        horizontalPadding = padding,
                        topPadding = padding,
                        bottomPadding = padding,
                        topEssentialsScale = scale,
                        movementPadScale = scale,
                        actionClusterScale = scale,
                        chatBarScale = scale,
                        minimapScale = scale,
                        perfOverlayScale = scale,
                    ).normalized()

                    val bottom = WorldHudSlotLayout.solveBottomSlots(
                        viewportWidthDp = width,
                        viewportHeightDp = height,
                        placement = ThumbstickPlacement.LEFT,
                        useDpad = false,
                        movementPadRevealed = true,
                        isSeated = false,
                        hasWornHud = false,
                        chatBarVisible = true,
                        layoutSettings = layout,
                    )
                    val top = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = width,
                        viewportHeightDp = height,
                        zenMode = false,
                        mcpKillSwitchVisible = true,
                        mcpKillSwitchWidthDp = 112f,
                        bannerActive = false,
                        minimapVisible = true,
                        bottomReservedHeightDp = (height - bottom.actionClusterBounds.top).coerceAtLeast(0f),
                        layoutSettings = layout,
                    )

                    val label = "${width.toInt()}x${height.toInt()} scale=$scale pad=$padding"
                    val topStart = requireNotNull(top.topStartBounds)
                    val minimap = requireNotNull(top.minimapBounds)
                    val chatBar = requireNotNull(bottom.chatBarBounds)

                    // Zero collisions between neighboring slots
                    assertFalse("Top-start overlaps top-end ($label)", topStart.overlaps(top.topEndBounds))
                    assertFalse("Movement pad overlaps action cluster ($label)", bottom.movementPadBounds.overlaps(bottom.actionClusterBounds))
                    assertFalse("Movement pad overlaps chat bar ($label)", bottom.movementPadBounds.overlaps(chatBar))
                    assertFalse("Action cluster overlaps chat bar ($label)", bottom.actionClusterBounds.overlaps(chatBar))
                    assertFalse("Minimap overlaps top-start ($label)", minimap.overlaps(topStart))
                    assertFalse("Minimap overlaps top-end ($label)", minimap.overlaps(top.topEndBounds))

                    // Every slot stays within viewport bounds
                    for ((name, rect) in listOf(
                        "topStart" to topStart,
                        "topEnd" to top.topEndBounds,
                        "minimap" to minimap,
                        "movementPad" to bottom.movementPadBounds,
                        "actionCluster" to bottom.actionClusterBounds,
                        "chatBar" to chatBar,
                    )) {
                        assertTrue("$name left < 0 ($label): $rect", rect.left >= -0.01f)
                        assertTrue("$name top < 0 ($label): $rect", rect.top >= -0.01f)
                        assertTrue("$name right > $width ($label): $rect", rect.right <= width + 0.01f)
                        assertTrue("$name bottom > $height ($label): $rect", rect.bottom <= height + 0.01f)
                    }

                    // Short 720x360dp landscape falls back to 48dp minimap pill whenever bottom clusters stack
                    // or extra padding constrains vertical space; at 75% scale with 0dp padding, inline bottom
                    // placement frees 222dp (>= 212dp min expanded minimap) while keeping zero overlap.
                    if (height < HUD_SHORT_VIEWPORT_MAX_HEIGHT.value && (scale >= 1.0f || padding > 0f)) {
                        assertTrue(
                            "720x360dp must collapse minimap to 48dp pill ($label)",
                            top.minimapCollapsedToPill && minimap.height == HUD_MINIMAP_COLLAPSED_PILL_HEIGHT.value,
                        )
                    } else if (height < HUD_SHORT_VIEWPORT_MAX_HEIGHT.value) {
                        assertFalse("Minimap overlaps action cluster ($label)", minimap.overlaps(bottom.actionClusterBounds))
                        assertFalse("Minimap overlaps movement pad ($label)", minimap.overlaps(bottom.movementPadBounds))
                    }
                }
            }
        }
    }

    @Test
    fun defaultClusterPositionsPreserveThumbstickPlacementMirroringAndAutoHide() {
        val leftPad = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.MOVEMENT_PAD, ThumbstickPlacement.LEFT)
        val leftActions = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.ACTION_CLUSTER, ThumbstickPlacement.LEFT)
        assertEquals(0f, leftPad.x, 1e-4f)
        assertEquals(1f, leftActions.x, 1e-4f)

        val rightPad = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.MOVEMENT_PAD, ThumbstickPlacement.RIGHT)
        val rightActions = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.ACTION_CLUSTER, ThumbstickPlacement.RIGHT)
        assertEquals(1f, rightPad.x, 1e-4f)
        assertEquals(0f, rightActions.x, 1e-4f)

        val autoHideSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.AUTO_HIDE)
        assertTrue(autoHideSlots.autoHideWhenIdle)
        val autoHidePad = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.MOVEMENT_PAD, ThumbstickPlacement.AUTO_HIDE)
        assertEquals(0f, autoHidePad.x, 1e-4f)
    }

    @Test
    fun perClusterScalesProportionallyResizeEachClusterAndPreserveDefaultViewportGuardrail() {
        val small = app.linkpoint.viewer.data.HudOverlayLayoutSettings(
            movementPadScale = 0.75f,
            actionClusterScale = 0.75f,
            chatBarScale = 0.75f,
            minimapScale = 0.75f,
            perfOverlayScale = 0.75f,
        )
        val normal = app.linkpoint.viewer.data.HudOverlayLayoutSettings.DEFAULT
        val large = app.linkpoint.viewer.data.HudOverlayLayoutSettings(
            movementPadScale = 1.40f,
            actionClusterScale = 1.40f,
            chatBarScale = 1.40f,
            minimapScale = 1.40f,
            perfOverlayScale = 1.40f,
        )

        // Minimap scales smoothly on tablet 1024x768dp
        val mmSmall = computeMinimapBudget(1024.dp, 500.dp, scale = small.minimapScale)
        val mmNormal = computeMinimapBudget(1024.dp, 500.dp, scale = normal.minimapScale)
        val mmLarge = computeMinimapBudget(1024.dp, 500.dp, scale = large.minimapScale)
        assertTrue("Minimap width should grow with scale: $mmSmall < $mmNormal < $mmLarge", mmSmall.widthDp < mmNormal.widthDp && mmNormal.widthDp < mmLarge.widthDp)
        assertTrue("Minimap canvas should grow with scale: $mmSmall < $mmNormal < $mmLarge", mmSmall.canvasSizeDp < mmNormal.canvasSizeDp && mmNormal.canvasSizeDp < mmLarge.canvasSizeDp)

        // Joystick diameter scales smoothly on tablet 1024x768dp
        val joySmall = computeJoystickDiameter(1024.dp, 768.dp, scale = small.movementPadScale)
        val joyNormal = computeJoystickDiameter(1024.dp, 768.dp, scale = normal.movementPadScale)
        val joyLarge = computeJoystickDiameter(1024.dp, 768.dp, scale = large.movementPadScale)
        assertTrue("Joystick diameter should grow with scale: $joySmall < $joyNormal < $joyLarge", joySmall < joyNormal && joyNormal < joyLarge)

        // Chat bar max width scales smoothly on tablet 1024x768dp
        val chatSmall = computeChatBarMaxWidthDp(1024.dp, scale = small.chatBarScale)
        val chatNormal = computeChatBarMaxWidthDp(1024.dp, scale = normal.chatBarScale)
        val chatLarge = computeChatBarMaxWidthDp(1024.dp, scale = large.chatBarScale)
        assertTrue("Chat bar width should grow with scale: $chatSmall < $chatNormal < $chatLarge", chatSmall < chatNormal && chatNormal < chatLarge)

        // Perf overlay width scales smoothly on tablet 1024x768dp
        val perfSmall = computeTopStartAvailableWidth(1024.dp, topStartEndPadding = 120.dp, perfOverlayScale = small.perfOverlayScale)
        val perfNormal = computeTopStartAvailableWidth(1024.dp, topStartEndPadding = 120.dp, perfOverlayScale = normal.perfOverlayScale)
        val perfLarge = computeTopStartAvailableWidth(1024.dp, topStartEndPadding = 120.dp, perfOverlayScale = large.perfOverlayScale)
        assertTrue("Perf overlay width should grow with scale: $perfSmall < $perfNormal < $perfLarge", perfSmall < perfNormal && perfNormal < perfLarge)

        // Default 100% layout on 1024x768dp keeps >= 85% unobstructed 3D viewport when minimap is hidden (standard default chrome).
        // Note: topStartBounds represents the full reserved slot width; actual essentials chips (Region + Tools) occupy <= 240dp.
        val defaultTop = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            zenMode = false,
            minimapVisible = false,
            layoutSettings = normal,
        )
        val defaultBottom = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            chatBarVisible = true,
            layoutSettings = normal,
        )
        val topEssentialsWidth = defaultTop.topStartBounds?.width?.coerceAtMost(240f) ?: 0f
        val topArea = (topEssentialsWidth * (defaultTop.topStartBounds?.height ?: 0f)) +
            (defaultTop.topEndBounds.width * defaultTop.topEndBounds.height)
        val bottomArea = (defaultBottom.movementPadBounds.width * defaultBottom.movementPadBounds.height) +
            (defaultBottom.actionClusterBounds.width * defaultBottom.actionClusterBounds.height) +
            (defaultBottom.chatBarBounds?.let { it.width * it.height } ?: 0f)
        val totalViewportArea = 1024f * 768f
        val unobstructedRatio = 1f - ((topArea + bottomArea) / totalViewportArea)
        assertTrue(
            "Default 1.0f layout must preserve >= 85% unobstructed 3D viewport (got ${(unobstructedRatio * 100f)}%)",
            unobstructedRatio >= 0.85f,
        )
    }

    @Test
    fun bottomCenterBandCollapsesWhenBothBottomClustersAreHiddenOrMovedAway() {
        // Both bottom clusters hidden: collapses to hudBottomClearance even when minClusterHeight is non-zero.
        val bothHidden = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 0.dp,
            measuredActionClusterHeight = 0.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
            minClusterHeight = 208.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 152.dp,
            measuredActionClusterWidth = 166.dp,
            movementPadVisible = false,
            actionClusterVisible = false,
        )
        assertEquals(70.dp, bothHidden)

        // Moved clusters: absent or bottom-row positions remain at bottom; upper rows leave bottom row.
        assertTrue(isBottomClusterInBottomRow(null))
        assertTrue(isBottomClusterInBottomRow(Hud2dClusterPosition(0f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)))
        assertTrue(isBottomClusterInBottomRow(Hud2dClusterPosition(1f, 1f)))
        assertFalse(isBottomClusterInBottomRow(Hud2dClusterPosition(0f, 4f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)))
        assertFalse(isBottomClusterInBottomRow(Hud2dClusterPosition(0.5f, 0.5f)))
        assertFalse(isBottomClusterInBottomRow(Hud2dClusterPosition(1f, 0f)))

        val movedMovementPad = Hud2dClusterPosition(0f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
        val movedActionCluster = Hud2dClusterPosition(1f, 2f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
        val movementAtBottom = isBottomClusterInBottomRow(movedMovementPad)
        val actionAtBottom = isBottomClusterInBottomRow(movedActionCluster)
        val bothMoved = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 160.dp,
            measuredActionClusterHeight = 102.dp,
            isCompactPhone = true,
            bottomClustersVisible = movementAtBottom || actionAtBottom,
            minClusterHeight = 152.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 152.dp,
            measuredActionClusterWidth = 166.dp,
            movementPadVisible = movementAtBottom,
            actionClusterVisible = actionAtBottom,
        )
        assertEquals(70.dp, bothMoved)
    }

    @Test
    fun bottomCenterBandUsesOnlyVisibleBottomClusterHeightAndWidth() {
        // Compact phone with only Action Cluster visible: ignores hidden Movement Pad height (192dp)
        // and uses Action Cluster measured height (48dp) + 8dp gutter.
        val onlyActionCompact = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 192.dp,
            measuredActionClusterHeight = 48.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
            minClusterHeight = 48.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 152.dp,
            measuredActionClusterWidth = 156.dp,
            movementPadVisible = false,
            actionClusterVisible = true,
        )
        assertEquals(70.dp + 48.dp + HUD_SLOT_VERTICAL_GUTTER, onlyActionCompact)

        // Compact phone with only Action Cluster visible before measurement (0dp): uses minimum fallback (48dp).
        val onlyActionPreMeasure = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 0.dp,
            measuredActionClusterHeight = 0.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
            minClusterHeight = 48.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 152.dp,
            measuredActionClusterWidth = 156.dp,
            movementPadVisible = false,
            actionClusterVisible = true,
        )
        assertEquals(70.dp + 48.dp + HUD_SLOT_VERTICAL_GUTTER, onlyActionPreMeasure)

        // Compact phone with only Movement Pad visible: ignores hidden Action Cluster height (160dp).
        val onlyMovementCompact = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 104.dp,
            measuredActionClusterHeight = 160.dp,
            isCompactPhone = true,
            bottomClustersVisible = true,
            minClusterHeight = 48.dp,
            viewportWidthDp = 390.dp,
            measuredMovementPadWidth = 104.dp,
            measuredActionClusterWidth = 166.dp,
            movementPadVisible = true,
            actionClusterVisible = false,
        )
        assertEquals(70.dp + 104.dp + HUD_SLOT_VERTICAL_GUTTER, onlyMovementCompact)

        // 600dp viewport where wide Action Cluster (312dp) would crowd Stand button, but Action Cluster
        // is hidden or moved away: narrow Movement Pad (156dp) leaves ample horizontal clearance so Stand stays on bottom row.
        val wideOnlyMovement = computeBottomCenterBandBottomPadding(
            hudBottomClearance = 70.dp,
            measuredMovementPadHeight = 192.dp,
            measuredActionClusterHeight = 102.dp,
            isCompactPhone = false,
            bottomClustersVisible = true,
            viewportWidthDp = 600.dp,
            measuredMovementPadWidth = 156.dp,
            measuredActionClusterWidth = 312.dp,
            movementPadVisible = true,
            actionClusterVisible = false,
        )
        assertEquals(70.dp, wideOnlyMovement)
    }

    @Test
    fun movementPadFallbackScalesDpadAndPreservesTouchTargetFloorBelowOne() {
        // Below 1.0f scale (0.75f): preserves 48dp button floor -> 152dp D-pad + 48dp toolbar + 8dp spacing = 208dp.
        val (smallW, smallH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 0.75f,
        )
        assertEquals(152.dp, smallW)
        assertEquals(208.dp, smallH)

        // Default 1.0f scale: 152dp D-pad + 48dp toolbar + 8dp spacing = 208dp.
        val (defaultW, defaultH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 1.0f,
        )
        assertEquals(152.dp, defaultW)
        assertEquals(208.dp, defaultH)

        // Scaled up 1.25f: button = 60dp -> D-pad = 60 * 3 + 8 = 188dp, toolbar = 60dp, total = 60 + 8 + 188 = 256dp.
        val (scaledW, scaledH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 1.25f,
        )
        assertEquals(188.dp, scaledW)
        assertEquals(256.dp, scaledH)

        // Auto-hidden unrevealed reveal button also scales above 1.0f and keeps 48dp floor below 1.0f.
        val (hiddenSmallW, hiddenSmallH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 0.75f,
        )
        assertEquals(48.dp, hiddenSmallW)
        assertEquals(48.dp, hiddenSmallH)

        val (hiddenLargeW, hiddenLargeH) = computeMovementPadFallbackSizeDp(
            isNarrowToolbar = true,
            useDpad = true,
            autoHideWhenIdle = true,
            movementPadRevealed = false,
            joystickDiameterDp = HUD_COMPACT_JOYSTICK_DIAMETER,
            movementPadScale = 1.25f,
        )
        assertEquals(60.dp, hiddenLargeW)
        assertEquals(60.dp, hiddenLargeH)
    }

    @Test
    fun resolveDockedBottomCenterBandBottomPaddingGatesVisibilityPlacementAndScaledDpad() {
        val hudBottomClearance = 78.dp
        // Both hidden -> collapses directly to hudBottomClearance.
        assertEquals(
            hudBottomClearance,
            resolveDockedBottomCenterBandBottomPadding(
                showMovementPad = false,
                showActionCluster = false,
                hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
                isNarrowActionStack = true,
                useDpad = true,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                viewportWidthDp = 360.dp,
                isCompactPhone = true,
                imeVisible = false,
                isSeated = true,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                hudAdjustActive = false,
                actionChipMinHeight = 48.dp,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadWidth = Dp.Unspecified,
                measuredMovementPadHeight = 0.dp,
                measuredActionClusterWidth = Dp.Unspecified,
                measuredActionClusterHeight = 0.dp,
                extraHudPadH = 0.dp,
                trailingDrawerClearance = 0.dp,
            ),
        )

        // Only action cluster at bottom (movement pad hidden) -> uses actionChipMinHeight (48dp), not D-pad height.
        assertEquals(
            hudBottomClearance + 48.dp + HUD_SLOT_VERTICAL_GUTTER,
            resolveDockedBottomCenterBandBottomPadding(
                showMovementPad = false,
                showActionCluster = true,
                hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
                isNarrowActionStack = true,
                useDpad = true,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                viewportWidthDp = 360.dp,
                isCompactPhone = true,
                imeVisible = false,
                isSeated = true,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                hudAdjustActive = false,
                actionChipMinHeight = 48.dp,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadWidth = Dp.Unspecified,
                measuredMovementPadHeight = 0.dp,
                measuredActionClusterWidth = Dp.Unspecified,
                measuredActionClusterHeight = 0.dp,
                extraHudPadH = 0.dp,
                trailingDrawerClearance = 0.dp,
            ),
        )

        // Scaled D-pad (1.25f -> 256dp fallback) at bottom -> clears scaled fallback height.
        assertEquals(
            hudBottomClearance + 256.dp + HUD_SLOT_VERTICAL_GUTTER,
            resolveDockedBottomCenterBandBottomPadding(
                showMovementPad = true,
                showActionCluster = false,
                hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT.copy(movementPadScale = 1.25f),
                isNarrowActionStack = true,
                useDpad = true,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                viewportWidthDp = 360.dp,
                isCompactPhone = true,
                imeVisible = false,
                isSeated = true,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                hudAdjustActive = false,
                actionChipMinHeight = 48.dp,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadWidth = Dp.Unspecified,
                measuredMovementPadHeight = 0.dp,
                measuredActionClusterWidth = Dp.Unspecified,
                measuredActionClusterHeight = 0.dp,
                extraHudPadH = 0.dp,
                trailingDrawerClearance = 0.dp,
            ),
        )
    }

    @Test
    fun perfOverlayWidthCeilingAndTopStartAvailableWidthScaleUpTo140Percent() {
        assertEquals(270.dp, computePerfOverlayMaxWidthCeiling(0.75f))
        assertEquals(360.dp, computePerfOverlayMaxWidthCeiling(1.0f))
        assertEquals(504.dp, computePerfOverlayMaxWidthCeiling(1.40f))
        // Clamps out-of-range scales safely to 0.75x..1.40x.
        assertEquals(270.dp, computePerfOverlayMaxWidthCeiling(0.20f))
        assertEquals(504.dp, computePerfOverlayMaxWidthCeiling(2.50f))

        val wideSmall = computeTopStartAvailableWidth(
            viewportWidthDp = 1024.dp,
            topStartEndPadding = 120.dp,
            perfOverlayScale = 0.75f,
        )
        val wideNormal = computeTopStartAvailableWidth(
            viewportWidthDp = 1024.dp,
            topStartEndPadding = 120.dp,
            perfOverlayScale = 1.0f,
        )
        val wideLarge = computeTopStartAvailableWidth(
            viewportWidthDp = 1024.dp,
            topStartEndPadding = 120.dp,
            perfOverlayScale = 1.40f,
        )
        assertEquals(270.dp, wideSmall)
        assertEquals(360.dp, wideNormal)
        assertEquals(504.dp, wideLarge)
        assertTrue("1.40x perf overlay width ($wideLarge) must exceed 360.dp base cap", wideLarge > HUD_PERF_OVERLAY_MAX_WIDTH)

        // Viewport-capped 360dp phone still respects the remaining horizontal budget.
        val phoneLarge = computeTopStartAvailableWidth(
            viewportWidthDp = 360.dp,
            topStartEndPadding = 64.dp,
            perfOverlayScale = 1.40f,
        )
        assertEquals(288.dp, phoneLarge)
    }

    @Test
    fun computePerfOverlayMaxHeightDpBoundsHeightOnShortLandscapePhones() {
        // 720x360dp landscape phone: capped at 45% of 360dp = 162dp.
        val landscapeMaxHeight = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 64.dp,
            bottomClearanceDp = 70.dp,
        )
        assertEquals(162.dp, landscapeMaxHeight)

        // When bottom/top clearance leaves less than 45%, remaining clearance wins.
        val tightRemaining = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 110.dp,
            bottomClearanceDp = 140.dp,
        )
        assertEquals(102.dp, tightRemaining)

        // Extreme tightness preserves the 48dp minimum touch target floor.
        val extremeTight = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 160.dp,
            bottomClearanceDp = 190.dp,
        )
        assertEquals(HUD_MIN_TOUCH_TARGET, extremeTight)
    }

    @Test
    fun computePerfLagTopOffsetDpShiftsBelowTopEndControlsOnNarrow360dpPhoneWhenTopBarHidden() {
        // 360dp phone with Top Essentials hidden: WorldHudRestoreControls + Zen toggle take ~220dp -> end padding 228dp.
        val narrowEndPadding = computeHudTopStartEndPadding(measuredTopEndWidth = 220.dp)
        assertTrue(
            "360dp phone with hidden top bar and 220dp restore controls must offset PERF_LAG below row one",
            shouldOffsetPerfLagBelowTopEnd(
                showTopEssentialsBar = false,
                viewportWidthDp = 360.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )
        // Before first measurement (0dp), falls back to HUD_MIN_TOP_BAR_HEIGHT + extraHudPadTop + 6dp.
        assertEquals(
            HUD_MIN_TOP_BAR_HEIGHT + 6.dp,
            computePerfLagTopOffsetDp(
                showTopEssentialsBar = false,
                measuredTopEssentialsHeightDp = 0.dp,
                measuredTopEndHeightDp = 0.dp,
                viewportWidthDp = 360.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )
        // After measuring Top-End row at 64dp with 8dp extra top padding, clears it by 6dp.
        assertEquals(
            78.dp,
            computePerfLagTopOffsetDp(
                showTopEssentialsBar = false,
                measuredTopEssentialsHeightDp = 0.dp,
                measuredTopEndHeightDp = 72.dp,
                viewportWidthDp = 360.dp,
                topStartEndPadding = narrowEndPadding,
                extraHudPadTop = 8.dp,
            ),
        )

        // Wide 720dp landscape phone has ample row-one width (>= 148dp) beside Top-End controls.
        assertFalse(
            shouldOffsetPerfLagBelowTopEnd(
                showTopEssentialsBar = false,
                viewportWidthDp = 720.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )
        assertEquals(
            8.dp,
            computePerfLagTopOffsetDp(
                showTopEssentialsBar = false,
                measuredTopEssentialsHeightDp = 0.dp,
                measuredTopEndHeightDp = 64.dp,
                viewportWidthDp = 720.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )

        // When Top Essentials bar is visible, PERF_LAG sits below measuredTopEssentialsHeightDp + 6dp.
        assertEquals(
            62.dp,
            computePerfLagTopOffsetDp(
                showTopEssentialsBar = true,
                measuredTopEssentialsHeightDp = 56.dp,
                measuredTopEndHeightDp = 64.dp,
                viewportWidthDp = 360.dp,
                topStartEndPadding = narrowEndPadding,
            ),
        )
    }

    @Test
    fun dockedViewportDetentMathResolveDragOutcomeDismissesFromPeekAndSnapsFromExpandedOrCompact() {
        val viewportHeight = 891.dp

        // Downward fling from PEEK dismisses the active docked tool.
        assertEquals(
            DockedViewportDragOutcome.Dismiss,
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.PEEK,
                dragDeltaDp = 12.dp,
                velocityPxPerSec = DockedViewportDetentMath.FLING_VELOCITY_THRESHOLD_PX_PER_SEC,
                viewportHeight = viewportHeight,
            ),
        )

        // Deep downward drag past threshold from PEEK dismisses even at zero release velocity.
        assertEquals(
            DockedViewportDragOutcome.Dismiss,
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.PEEK,
                dragDeltaDp = DockedViewportDetentMath.DISMISS_DRAG_THRESHOLD_DP.dp,
                velocityPxPerSec = 0f,
                viewportHeight = viewportHeight,
            ),
        )

        // Small downward nudge below threshold from PEEK stays at PEEK.
        assertEquals(
            DockedViewportDragOutcome.Snap(DockedViewportDetent.PEEK),
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.PEEK,
                dragDeltaDp = 24.dp,
                velocityPxPerSec = 100f,
                viewportHeight = viewportHeight,
            ),
        )

        // Upward fling from PEEK expands to COMPACT instead of dismissing.
        assertEquals(
            DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.PEEK,
                dragDeltaDp = (-20).dp,
                velocityPxPerSec = -DockedViewportDetentMath.FLING_VELOCITY_THRESHOLD_PX_PER_SEC,
                viewportHeight = viewportHeight,
            ),
        )

        // Downward fling from EXPANDED snaps to COMPACT rather than dismissing.
        assertEquals(
            DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.EXPANDED,
                dragDeltaDp = 32.dp,
                velocityPxPerSec = 900f,
                viewportHeight = viewportHeight,
            ),
        )

        // Downward fling or deep drag from COMPACT snaps to PEEK rather than dismissing.
        assertEquals(
            DockedViewportDragOutcome.Snap(DockedViewportDetent.PEEK),
            DockedViewportDetentMath.resolveDragOutcome(
                startDetent = DockedViewportDetent.COMPACT,
                dragDeltaDp = 180.dp,
                velocityPxPerSec = 900f,
                viewportHeight = viewportHeight,
            ),
        )
    }

    @Test
    fun dockedViewportDetentMathScalesCompactLandscapeFloorsAndPreservesPortraitDetents() {
        // Portrait heights (>= 480dp) remain unchanged.
        assertEquals(112.dp, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, 891.dp))
        assertEquals(891.dp * 0.36f, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, 891.dp))
        assertEquals(891.dp * 0.56f, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, 891.dp))
        assertEquals(915.dp * 0.36f, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, 915.dp))
        assertEquals(915.dp * 0.56f, DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, 915.dp))

        // Compact landscape viewports (320dp, 360dp, 412dp) stay near 36% compact and 56% expanded.
        for (viewportHeight in listOf(320.dp, 360.dp, 412.dp)) {
            val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewportHeight)
            val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight)
            assertTrue(
                "COMPACT ($compactH) on $viewportHeight must stay near 36% (<= 40%)",
                compactH.value / viewportHeight.value <= 0.40f,
            )
            assertTrue(
                "COMPACT ($compactH) on $viewportHeight must preserve readable floor (>= 112dp)",
                compactH >= 112.dp,
            )
            assertEquals(
                "EXPANDED on $viewportHeight should match nominal 56% proportion",
                viewportHeight.value * 0.56f,
                expandedH.value,
                0.5f,
            )
        }

        // Strict ordering PEEK <= COMPACT <= EXPANDED <= viewportHeight on all positive viewports.
        for (viewportHeight in listOf(50.dp, 100.dp, 200.dp, 280.dp, 320.dp, 360.dp, 412.dp, 480.dp, 891.dp, 915.dp)) {
            val peekH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, viewportHeight)
            val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewportHeight)
            val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight)
            assertTrue("Expected PEEK ($peekH) <= COMPACT ($compactH) at $viewportHeight", peekH <= compactH)
            assertTrue("Expected COMPACT ($compactH) <= EXPANDED ($expandedH) at $viewportHeight", compactH <= expandedH)
            assertTrue("Expected EXPANDED ($expandedH) <= viewport ($viewportHeight)", expandedH <= viewportHeight)
        }

        // Compact landscape heights (280dp, 296dp, 360dp) keep PEEK < COMPACT < EXPANDED <= viewportHeight
        // with at least 32dp separation between adjacent detents and usable body height below the 48dp handle.
        for (viewportHeight in listOf(280.dp, 296.dp, 360.dp)) {
            val peekH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, viewportHeight)
            val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewportHeight)
            val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight)
            assertTrue("Expected PEEK ($peekH) < COMPACT ($compactH) at $viewportHeight", peekH < compactH)
            assertTrue("Expected COMPACT ($compactH) < EXPANDED ($expandedH) at $viewportHeight", compactH < expandedH)
            assertTrue("Expected EXPANDED ($expandedH) <= viewport ($viewportHeight)", expandedH <= viewportHeight)
            assertTrue(
                "Expected COMPACT - PEEK >= 32dp at $viewportHeight, got ${compactH - peekH}",
                compactH - peekH >= 32.dp,
            )
            assertTrue(
                "Expected EXPANDED - COMPACT >= 32dp at $viewportHeight, got ${expandedH - compactH}",
                expandedH - compactH >= 32.dp,
            )
            assertTrue(
                "Expected COMPACT ($compactH) to leave >= 60dp body height below 48dp handle at $viewportHeight",
                compactH - 48.dp >= 60.dp,
            )

            // Upward fling from PEEK snaps to COMPACT; upward fling from COMPACT snaps to EXPANDED.
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.PEEK,
                    dragDeltaDp = (-12).dp,
                    velocityPxPerSec = -900f,
                    viewportHeight = viewportHeight,
                ),
            )
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.EXPANDED),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.COMPACT,
                    dragDeltaDp = (-12).dp,
                    velocityPxPerSec = -900f,
                    viewportHeight = viewportHeight,
                ),
            )
            // Downward fling from EXPANDED snaps to COMPACT; downward fling from COMPACT snaps to PEEK.
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.EXPANDED,
                    dragDeltaDp = 12.dp,
                    velocityPxPerSec = 900f,
                    viewportHeight = viewportHeight,
                ),
            )
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.PEEK),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.COMPACT,
                    dragDeltaDp = 12.dp,
                    velocityPxPerSec = 900f,
                    viewportHeight = viewportHeight,
                ),
            )
        }
    }

    @Test
    fun dockedViewportDetentMathResolveDragOutcomeSupportsSingleSwipeDismissAndStepDownSnap() {
        for (viewportHeight in listOf(320.dp, 360.dp, 891.dp)) {
            val peekH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.PEEK, viewportHeight)
            val compactH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.COMPACT, viewportHeight)
            val expandedH = DockedViewportDetentMath.heightForDetent(DockedViewportDetent.EXPANDED, viewportHeight)

            // Dragging past PEEK by DISMISS_DRAG_THRESHOLD_DP dismisses in one gesture even at zero velocity.
            assertEquals(
                DockedViewportDragOutcome.Dismiss,
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.COMPACT,
                    dragDeltaDp = (compactH - peekH) + DockedViewportDetentMath.DISMISS_DRAG_THRESHOLD_DP.dp,
                    velocityPxPerSec = 0f,
                    viewportHeight = viewportHeight,
                ),
            )
            assertEquals(
                DockedViewportDragOutcome.Dismiss,
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.EXPANDED,
                    dragDeltaDp = (expandedH - peekH) + DockedViewportDetentMath.DISMISS_DRAG_THRESHOLD_DP.dp,
                    velocityPxPerSec = 0f,
                    viewportHeight = viewportHeight,
                ),
            )

            // Fast downward dismiss fling dismisses in one gesture from COMPACT or EXPANDED.
            assertEquals(
                DockedViewportDragOutcome.Dismiss,
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.COMPACT,
                    dragDeltaDp = 24.dp,
                    velocityPxPerSec = DockedViewportDetentMath.DISMISS_FLING_VELOCITY_THRESHOLD_PX_PER_SEC,
                    viewportHeight = viewportHeight,
                ),
            )
            assertEquals(
                DockedViewportDragOutcome.Dismiss,
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.EXPANDED,
                    dragDeltaDp = 24.dp,
                    velocityPxPerSec = DockedViewportDetentMath.DISMISS_FLING_VELOCITY_THRESHOLD_PX_PER_SEC,
                    viewportHeight = viewportHeight,
                ),
            )

            // Moderate downward fling from EXPANDED preserves step-down snap to COMPACT.
            assertEquals(
                DockedViewportDragOutcome.Snap(DockedViewportDetent.COMPACT),
                DockedViewportDetentMath.resolveDragOutcome(
                    startDetent = DockedViewportDetent.EXPANDED,
                    dragDeltaDp = 16.dp,
                    velocityPxPerSec = 900f,
                    viewportHeight = viewportHeight,
                ),
            )
        }
    }

    @Test
    fun oneHandedHudSettingsPersistModeSwapHandAndPreserveCustomClusterPositions() {
        val customPos = mapOf(
            Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0.15f, 0.80f),
            Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(0.10f, 0.05f),
        )
        val base = HudOverlayLayoutSettings.DEFAULT.copy(clusterPositions = customPos)
        assertEquals(OneHandedHudMode.OFF, base.oneHandedMode)

        val right = base.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
        assertEquals(OneHandedHudMode.RIGHT_THUMB, right.oneHandedMode)
        assertFalse("Non-OFF one-handed mode must not be considered default", right.isDefault)
        assertEquals("Enabling one-handed mode must preserve custom 2D clusterPositions", customPos, right.clusterPositions)

        val swappedLeft = right.withSwappedOneHandedHand()
        assertEquals(OneHandedHudMode.LEFT_THUMB, swappedLeft.oneHandedMode)
        assertEquals(customPos, swappedLeft.clusterPositions)

        val swappedBackRight = swappedLeft.withSwappedOneHandedHand()
        assertEquals(OneHandedHudMode.RIGHT_THUMB, swappedBackRight.oneHandedMode)

        val disabled = swappedBackRight.withOneHandedMode(OneHandedHudMode.OFF)
        assertEquals(OneHandedHudMode.OFF, disabled.oneHandedMode)
        assertEquals("Returning to OFF must preserve custom 2D clusterPositions", customPos, disabled.clusterPositions)

        assertEquals(OneHandedHudMode.OFF, OneHandedHudMode.OFF.swapped())
        assertEquals(OneHandedHudMode.OFF, OneHandedHudMode.fromKey("unknown_key"))
        assertEquals(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.fromKey("left_thumb"))
        assertEquals(OneHandedHudMode.RIGHT_THUMB, OneHandedHudMode.fromKey("right_thumb"))
    }

    @Test
    fun resolveEffectiveOneHandedHudModeActivatesOnlyOnCompactPortraitPhones() {
        val compactPortrait = classifyLinkpointWindowClass(widthDp = 390f, heightDp = 844f)
        val landscapePhone = classifyLinkpointWindowClass(widthDp = 844f, heightDp = 390f)
        val tabletPortrait = classifyLinkpointWindowClass(widthDp = 800f, heightDp = 1280f)
        val foldableBook = classifyLinkpointWindowClass(
            widthDp = 390f,
            heightDp = 844f,
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 500, top = 0, right = 520, bottom = 1200),
                isSeparating = true,
            ),
        )
        val foldableTabletop = classifyLinkpointWindowClass(
            widthDp = 390f,
            heightDp = 844f,
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 500, right = 1200, bottom = 520),
                isSeparating = true,
            ),
        )
        val desktopFloaters = classifyLinkpointWindowClass(
            widthDp = 1280f,
            heightDp = 800f,
            desktopFloatersEnabled = true,
        )

        assertEquals(
            OneHandedHudMode.RIGHT_THUMB,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, compactPortrait),
        )
        assertEquals(
            OneHandedHudMode.LEFT_THUMB,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.LEFT_THUMB, compactPortrait),
        )
        assertEquals(
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.OFF, compactPortrait),
        )
        assertEquals(
            "One-handed mode must suspend during 2D layout edit mode",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, compactPortrait, hud2dEditLayoutMode = true),
        )
        assertEquals(
            "One-handed mode must suspend on landscape phones",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, landscapePhone),
        )
        assertEquals(
            "One-handed mode must suspend on tablets",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, tabletPortrait),
        )
        assertEquals(
            "One-handed mode must suspend on foldable BOOK posture",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, foldableBook),
        )
        assertEquals(
            "One-handed mode must suspend on foldable TABLETOP posture",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, foldableTabletop),
        )
        assertEquals(
            "One-handed mode must suspend on desktop floaters",
            OneHandedHudMode.OFF,
            resolveEffectiveOneHandedHudMode(OneHandedHudMode.RIGHT_THUMB, desktopFloaters),
        )
    }

    @Test
    fun oneHandedSlotResolutionDocksMovementAndActionClusterOnActiveThumbSide() {
        for (placement in ThumbstickPlacement.entries) {
            val rightSlots = WorldHudSlotLayout.resolve(placement, OneHandedHudMode.RIGHT_THUMB)
            assertTrue(rightSlots.isOneHandedActive)
            assertEquals(androidx.compose.ui.Alignment.BottomEnd, rightSlots.movementPadAlignment)
            assertEquals(androidx.compose.ui.Alignment.End, rightSlots.movementPadHorizontalAlignment)
            assertEquals(androidx.compose.ui.Alignment.BottomEnd, rightSlots.camFlyAlignment)
            assertEquals(androidx.compose.ui.Alignment.End, rightSlots.camFlyHorizontalAlignment)

            val leftSlots = WorldHudSlotLayout.resolve(placement, OneHandedHudMode.LEFT_THUMB)
            assertTrue(leftSlots.isOneHandedActive)
            assertEquals(androidx.compose.ui.Alignment.BottomStart, leftSlots.movementPadAlignment)
            assertEquals(androidx.compose.ui.Alignment.Start, leftSlots.movementPadHorizontalAlignment)
            assertEquals(androidx.compose.ui.Alignment.BottomStart, leftSlots.camFlyAlignment)
            assertEquals(androidx.compose.ui.Alignment.Start, leftSlots.camFlyHorizontalAlignment)
        }
    }

    @Test
    fun solveOneHandedSlotsKeepsControlsOverlapFreeInLowerThumbZoneAndMirrorsCleanly() {
        val viewports = listOf(390f to 844f, 360f to 780f)
        for ((width, height) in viewports) {
            val rightSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
            val leftSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.LEFT_THUMB)

            val rightGeom = requireNotNull(
                WorldHudSlotLayout.solveOneHandedSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    layoutSettings = rightSettings,
                    hasWornHud = true,
                    chatBarVisible = true,
                    bannerActive = true,
                    bannerHeightDp = 56f,
                    mcpKillSwitchVisible = true,
                ),
            )
            val leftGeom = requireNotNull(
                WorldHudSlotLayout.solveOneHandedSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    layoutSettings = leftSettings,
                    hasWornHud = true,
                    chatBarVisible = true,
                    bannerActive = true,
                    bannerHeightDp = 56f,
                    mcpKillSwitchVisible = true,
                ),
            )

            for (geom in listOf(rightGeom, leftGeom)) {
                val label = "${width.toInt()}x${height.toInt()} ${geom.effectiveMode}"
                val pad = requireNotNull(geom.movementPadBounds)
                val action = requireNotNull(geom.actionClusterBounds)
                val rail = geom.utilityRailBounds
                val banner = requireNotNull(geom.bannerBounds)
                val chat = requireNotNull(geom.chatBarBounds)

                assertFalse("Action cluster must not overlap movement pad ($label)", action.overlaps(pad))
                assertTrue("Action cluster must stack >= 8dp above movement pad ($label)", action.verticalGapTo(pad) >= 8f)
                assertFalse("Utility rail must not overlap movement pad ($label)", rail.overlaps(pad))
                assertFalse("Utility rail must not overlap action cluster ($label)", rail.overlaps(action))
                assertFalse("Banner must not overlap movement pad ($label)", banner.overlaps(pad))
                assertFalse("Banner must not overlap action cluster ($label)", banner.overlaps(action))
                assertFalse("Banner must not overlap utility rail ($label)", banner.overlaps(rail))
                assertFalse("Movement pad must not overlap chat bar ($label)", pad.overlaps(chat))
                assertFalse("Utility rail must not overlap chat bar ($label)", rail.overlaps(chat))
                assertTrue("Banner must sit >= 8dp above thumb dock ($label)", banner.verticalGapTo(action) >= 8f)
                assertTrue("Banner must sit >= 8dp above utility rail ($label)", banner.verticalGapTo(rail) >= 8f)
                assertTrue("Utility rail must remain inside viewport horizontal bounds ($label)", rail.left >= 0f && rail.right <= width)
            }

            // Verify exact horizontal mirroring between RIGHT_THUMB and LEFT_THUMB.
            val rPad = requireNotNull(rightGeom.movementPadBounds)
            val lPad = requireNotNull(leftGeom.movementPadBounds)
            assertEquals("Mirrored movement pad left/right on ${width.toInt()}dp", width - rPad.right, lPad.left, 1e-2f)
            assertEquals("Mirrored utility rail left/right on ${width.toInt()}dp", width - rightGeom.utilityRailBounds.right, leftGeom.utilityRailBounds.left, 1e-2f)
        }

        // Suspended on landscape phone and 2D edit mode.
        assertEquals(
            null,
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 844f,
                viewportHeightDp = 390f,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB),
            ),
        )
        assertEquals(
            null,
            WorldHudSlotLayout.solveOneHandedSlots(
                viewportWidthDp = 390f,
                viewportHeightDp = 844f,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB),
                hud2dEditLayoutMode = true,
            ),
        )
    }

    @Test
    fun scaledForHudOverlayClampsToMinMetadataDpFloorAndPreservesUnclampedPacks() {
        val base12 = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)

        // Terminal pack floor (minMetadataDp = 12): 0.75x scale must not shrink below 12.sp / 16.sp.
        val terminalScaledDown = base12.scaledForHudOverlay(scale = 0.75f, minMetadataDp = 12)
        assertEquals(12f, terminalScaledDown.fontSize.value, 1e-3f)
        assertEquals(16f, terminalScaledDown.lineHeight.value, 1e-3f)

        // Default pack (minMetadataDp = 0): 0.75x scale preserves 9.sp / 12.sp.
        val defaultScaledDown = base12.scaledForHudOverlay(scale = 0.75f, minMetadataDp = 0)
        assertEquals(9f, defaultScaledDown.fontSize.value, 1e-3f)
        assertEquals(12f, defaultScaledDown.lineHeight.value, 1e-3f)

        // Default argument (minMetadataDp omitted) matches minMetadataDp = 0.
        val omittedFloor = base12.scaledForHudOverlay(scale = 0.75f)
        assertEquals(9f, omittedFloor.fontSize.value, 1e-3f)
        assertEquals(12f, omittedFloor.lineHeight.value, 1e-3f)

        // At 1.0x scale with minMetadataDp > 0, styles smaller than the floor must still clamp up.
        val subFloor = TextStyle(fontSize = 10.sp, lineHeight = 14.sp)
        val clampedAtOneX = subFloor.scaledForHudOverlay(scale = 1.0f, minMetadataDp = 12)
        assertEquals(12f, clampedAtOneX.fontSize.value, 1e-3f)
        assertEquals(16.8f, clampedAtOneX.lineHeight.value, 1e-3f)

        // Scaling above 1.0x still enlarges past the floor.
        val terminalScaledUp = base12.scaledForHudOverlay(scale = 1.25f, minMetadataDp = 12)
        assertEquals(15f, terminalScaledUp.fontSize.value, 1e-3f)
        assertEquals(20f, terminalScaledUp.lineHeight.value, 1e-3f)
    }

    @Test
    fun computeDefaultClusterBoundsMatchesLiveComposeClearancesAcrossPortraitAndLandscape() {
        val cases = listOf(
            // Portrait phone 360x740dp, left-handed thumbstick, no trailing drawer
            Triple(360f to 740f, ThumbstickPlacement.LEFT, 0f),
            // Landscape phone 740x320dp, right-handed thumbstick, with trailing drawer clearance
            Triple(740f to 320f, ThumbstickPlacement.RIGHT, 220f),
        )
        for ((viewport, thumbstick, trailingDrawer) in cases) {
            val (w, h) = viewport
            val extraH = 6f
            val extraTop = 4f
            val extraBottom = 8f
            val topStartEndPad = 96f
            val perfLagTopOffset = 74f
            val perfLagEndPad = maxOf(8f + extraH, trailingDrawer)
            val minimapTop = 112f
            val hudBottom = 76f

            val topEssentials = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 190f,
                clusterHeightDp = 48f,
                thumbstickPlacement = thumbstick,
                topStartEndPaddingDp = topStartEndPad,
                extraHudPadHDp = extraH,
                extraHudPadTopDp = extraTop,
            )
            assertEquals(8f + extraH, topEssentials.left, 1e-3f)
            assertEquals(8f + extraTop, topEssentials.top, 1e-3f)
            assertEquals(8f + extraH + 190f, topEssentials.right, 1e-3f)
            assertEquals(8f + extraTop + 48f, topEssentials.bottom, 1e-3f)

            val perfLag = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.PERF_LAG,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 180f,
                clusterHeightDp = 64f,
                thumbstickPlacement = thumbstick,
                perfLagTopOffsetDp = perfLagTopOffset,
                perfLagEndPaddingDp = perfLagEndPad,
                extraHudPadHDp = extraH,
            )
            assertEquals(8f + extraH, perfLag.left, 1e-3f)
            assertEquals(perfLagTopOffset, perfLag.top, 1e-3f)
            assertEquals(perfLagTopOffset + 64f, perfLag.bottom, 1e-3f)

            val minimap = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MINIMAP,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 128f,
                clusterHeightDp = 128f,
                thumbstickPlacement = thumbstick,
                minimapTopClearanceDp = minimapTop,
                extraHudPadHDp = extraH,
            )
            assertEquals(w - (10f + extraH), minimap.right, 1e-3f)
            assertEquals(minimap.right - 128f, minimap.left, 1e-3f)
            assertEquals(minimapTop, minimap.top, 1e-3f)
            assertEquals(minimapTop + 128f, minimap.bottom, 1e-3f)

            val movement = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 120f,
                clusterHeightDp = 120f,
                thumbstickPlacement = thumbstick,
                hudBottomClearanceDp = hudBottom,
                extraHudPadHDp = extraH,
                trailingDrawerClearanceDp = trailingDrawer,
            )
            assertEquals(h - hudBottom, movement.bottom, 1e-3f)
            assertEquals(movement.bottom - 120f, movement.top, 1e-3f)
            if (thumbstick == ThumbstickPlacement.LEFT) {
                assertEquals(12f + extraH, movement.left, 1e-3f)
                assertEquals(12f + extraH + 120f, movement.right, 1e-3f)
            } else {
                val expectedEndPad = maxOf(12f + extraH, trailingDrawer)
                assertEquals(w - expectedEndPad, movement.right, 1e-3f)
                assertEquals(movement.right - 120f, movement.left, 1e-3f)
            }

            val action = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 112f,
                clusterHeightDp = 96f,
                thumbstickPlacement = thumbstick,
                hudBottomClearanceDp = hudBottom,
                extraHudPadHDp = extraH,
                trailingDrawerClearanceDp = trailingDrawer,
            )
            assertEquals(h - hudBottom, action.bottom, 1e-3f)
            assertEquals(action.bottom - 96f, action.top, 1e-3f)
            if (thumbstick == ThumbstickPlacement.LEFT) {
                val expectedEndPad = maxOf(12f + extraH, trailingDrawer)
                assertEquals(w - expectedEndPad, action.right, 1e-3f)
                assertEquals(action.right - 112f, action.left, 1e-3f)
            } else {
                assertEquals(12f + extraH, action.left, 1e-3f)
                assertEquals(12f + extraH + 112f, action.right, 1e-3f)
            }

            val chatBar = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.CHAT_BAR,
                viewportWidthDp = w,
                viewportHeightDp = h,
                clusterWidthDp = 300f,
                clusterHeightDp = 52f,
                thumbstickPlacement = thumbstick,
                extraHudPadHDp = extraH,
                extraHudPadBottomDp = extraBottom,
            )
            assertEquals((w - 300f) * 0.5f, chatBar.left, 1e-3f)
            assertEquals((w + 300f) * 0.5f, chatBar.right, 1e-3f)
            assertEquals(h - (6f + extraBottom), chatBar.bottom, 1e-3f)
            assertEquals(chatBar.bottom - 52f, chatBar.top, 1e-3f)
        }
    }

    @Test
    fun shouldShowHudMacroStripAlignsGuardsWithBottomControlsAndSheets() {
        fun show(
            zenMode: Boolean = false,
            anyOverlayOpen: Boolean = false,
            hudLoupeActive: Boolean = false,
            hudMacroStripVisible: Boolean = true,
            hasMacros: Boolean = true,
            recordModeEnabled: Boolean = false,
            imeVisible: Boolean = false,
            hud2dEditLayoutMode: Boolean = false,
            effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
            showArPassthroughHud: Boolean = false,
            hasSelectedPick: Boolean = false,
            dockedBottomSheetActive: Boolean = false,
            hasQuickTouchBanner: Boolean = false,
            buildFaceDropperActive: Boolean = false,
            hasVerticalClearance: Boolean = true,
        ): Boolean = shouldShowHudMacroStrip(
            zenMode = zenMode,
            anyOverlayOpen = anyOverlayOpen,
            hudLoupeActive = hudLoupeActive,
            hudMacroStripVisible = hudMacroStripVisible,
            hasMacros = hasMacros,
            recordModeEnabled = recordModeEnabled,
            imeVisible = imeVisible,
            hud2dEditLayoutMode = hud2dEditLayoutMode,
            effectiveOneHandedMode = effectiveOneHandedMode,
            showArPassthroughHud = showArPassthroughHud,
            hasSelectedPick = hasSelectedPick,
            dockedBottomSheetActive = dockedBottomSheetActive,
            hasQuickTouchBanner = hasQuickTouchBanner,
            buildFaceDropperActive = buildFaceDropperActive,
            hasVerticalClearance = hasVerticalClearance,
        )

        assertTrue(show())
        assertTrue(show(hasMacros = false, recordModeEnabled = true))
        assertFalse(show(hasMacros = false, recordModeEnabled = false))
        assertFalse(show(hudMacroStripVisible = false))
        assertFalse(show(zenMode = true))
        assertFalse(show(anyOverlayOpen = true))
        assertFalse(show(hudLoupeActive = true))
        assertFalse(show(imeVisible = true))
        assertTrue(show(hud2dEditLayoutMode = true))
        assertFalse(show(effectiveOneHandedMode = OneHandedHudMode.LEFT_THUMB))
        assertFalse(show(effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB))
        assertFalse(show(showArPassthroughHud = true))
        assertFalse(show(hasSelectedPick = true))
        assertFalse(show(dockedBottomSheetActive = true))
        assertFalse(show(hasQuickTouchBanner = true))
        assertFalse(show(buildFaceDropperActive = true))
        assertFalse(show(hasVerticalClearance = false))
    }

    @Test
    fun resolveHudMacroStripBottomPaddingAddsSeatedClearanceOnlyWhenSeated() {
        val basePadding = 86.dp
        assertEquals(
            basePadding,
            resolveHudMacroStripBottomPadding(
                bottomCenterBandBottomPadding = basePadding,
                isSeated = false,
            ),
        )
        assertEquals(
            basePadding + HUD_SEATED_STAND_BUTTON_CLEARANCE,
            resolveHudMacroStripBottomPadding(
                bottomCenterBandBottomPadding = basePadding,
                isSeated = true,
            ),
        )
        assertEquals(
            HUD_SEATED_STAND_BUTTON_CLEARANCE,
            resolveHudMacroStripBottomPadding(
                bottomCenterBandBottomPadding = (-12).dp,
                isSeated = true,
            ),
        )
    }

    @Test
    fun hasHudMacroStripVerticalClearanceSuppressesWhenSeatedElevationCollidesWithTopChrome() {
        val topClearance = 66.dp
        val stripHeight = resolveHudMacroStripFallbackDimensions(macroStripScale = 1.40f).heightDp
        val seatedBottomPadding = resolveHudMacroStripBottomPadding(
            bottomCenterBandBottomPadding = 200.dp,
            isSeated = true,
        )

        // Short 320dp viewport: 320 - 66 - 256 = 0dp < 78.4dp -> must suppress.
        assertFalse(
            hasHudMacroStripVerticalClearance(
                viewportHeightDp = 320.dp,
                topClearanceDp = topClearance,
                macroStripBottomPaddingDp = seatedBottomPadding,
                macroStripHeightDp = stripHeight,
            ),
        )

        // Tall 800dp viewport: 800 - 66 - 256 = 478dp >= 78.4dp -> fits cleanly.
        assertTrue(
            hasHudMacroStripVerticalClearance(
                viewportHeightDp = 800.dp,
                topClearanceDp = topClearance,
                macroStripBottomPaddingDp = seatedBottomPadding,
                macroStripHeightDp = stripHeight,
            ),
        )
    }

    @Test
    fun shouldShowHudMacroStripDecouplesLiveContentFromEditModePlaceholder() {
        // Live macro strip stays hidden when toggled off or when no macros/record mode exist,
        // even during 2D layout editing.
        assertFalse(
            shouldShowHudMacroStrip(
                zenMode = false,
                anyOverlayOpen = false,
                hudLoupeActive = false,
                hudMacroStripVisible = false,
                hasMacros = true,
                recordModeEnabled = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )
        assertFalse(
            shouldShowHudMacroStrip(
                zenMode = false,
                anyOverlayOpen = false,
                hudLoupeActive = false,
                hudMacroStripVisible = true,
                hasMacros = false,
                recordModeEnabled = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )

        // Placeholder mounts in edit mode when suppression guards allow it.
        assertTrue(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = false,
                hud2dEditLayoutMode = false,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = true,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = true,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.LEFT_THUMB,
            ),
        )
        assertFalse(
            shouldShowHudMacroStripPlaceholder(
                zenMode = false,
                imeVisible = false,
                hud2dEditLayoutMode = true,
                effectiveOneHandedMode = OneHandedHudMode.OFF,
                activeToolPresentationMode = WorldToolPresentationMode.DOCKED_VIEWPORT,
            ),
        )
    }

    @Test
    fun isSecondary2dClusterActiveForLayoutRespectsEditModeEligibilityAndSuppression() {
        // Inactive secondary clusters stay active during edit mode when eligible.
        assertTrue(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                desktopCameraHudEditEligible = true,
            ),
        )
        assertFalse(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.DESKTOP_CAMERA_HUD,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                desktopCameraHudEditEligible = false,
            ),
        )
        assertTrue(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.MACRO_STRIP,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                imeVisible = false,
            ),
        )
        assertFalse(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.MACRO_STRIP,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                imeVisible = true,
            ),
        )
        assertTrue(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                voiceCaptionsSupported = true,
            ),
        )
        assertFalse(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                voiceCaptionsSupported = false,
            ),
        )
        assertFalse(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
                camControlsExpanded = true,
                voiceCaptionsSupported = true,
            ),
        )
        assertTrue(
            isSecondary2dClusterActiveForLayout(
                clusterId = Hud2dClusterId.HOP_ITINERARY,
                liveActive = false,
                hud2dEditLayoutMode = true,
                activeToolPresentationMode = WorldToolPresentationMode.NONE,
            ),
        )

        // DOCKED_VIEWPORT suppresses all secondary placeholders in edit mode.
        for (clusterId in listOf(
            Hud2dClusterId.DESKTOP_CAMERA_HUD,
            Hud2dClusterId.MACRO_STRIP,
            Hud2dClusterId.VOICE_CAPTIONS,
            Hud2dClusterId.HOP_ITINERARY,
        )) {
            assertFalse(
                "Expected $clusterId placeholder suppressed under DOCKED_VIEWPORT",
                isSecondary2dClusterActiveForLayout(
                    clusterId = clusterId,
                    liveActive = false,
                    hud2dEditLayoutMode = true,
                    activeToolPresentationMode = WorldToolPresentationMode.DOCKED_VIEWPORT,
                    desktopCameraHudEditEligible = true,
                    voiceCaptionsSupported = true,
                ),
            )
            assertFalse(
                "Expected $clusterId inactive outside edit mode",
                isSecondary2dClusterActiveForLayout(
                    clusterId = clusterId,
                    liveActive = false,
                    hud2dEditLayoutMode = false,
                    activeToolPresentationMode = WorldToolPresentationMode.NONE,
                    desktopCameraHudEditEligible = true,
                    voiceCaptionsSupported = true,
                ),
            )
        }
    }

    @Test
    fun resolveDockedBottomCenterBandBottomPaddingElevatesMacroStripAcrossCompactLandscapeAndTrailingDrawer() {
        val hudBottomClearance = 78.dp

        // Compact portrait phones (360dp and 412dp): elevates above movement pad + action cluster with >= 8dp gutter.
        for (width in listOf(360.dp, 412.dp)) {
            val padding = resolveDockedBottomCenterBandBottomPadding(
                showMovementPad = true,
                showActionCluster = true,
                hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
                isNarrowActionStack = true,
                useDpad = false,
                autoHideWhenIdle = false,
                movementPadRevealed = true,
                joystickDiameter = HUD_COMPACT_JOYSTICK_DIAMETER,
                viewportWidthDp = width,
                viewportHeightDp = 800.dp,
                isCompactPhone = true,
                imeVisible = false,
                isSeated = false,
                isGroundSitting = false,
                isFlying = false,
                hasWornHud = false,
                hudAdjustActive = false,
                actionChipMinHeight = 48.dp,
                hudBottomClearance = hudBottomClearance,
                measuredMovementPadWidth = 112.dp,
                measuredMovementPadHeight = 156.dp,
                measuredActionClusterWidth = 132.dp,
                measuredActionClusterHeight = 120.dp,
                extraHudPadH = 0.dp,
                trailingDrawerClearance = 0.dp,
                centerBandWidth = HUD_MACRO_STRIP_MAX_WIDTH,
            )
            assertEquals(hudBottomClearance + 156.dp + HUD_SLOT_VERTICAL_GUTTER, padding)
        }

        // Landscape phone (720dp wide): 380dp macro strip lacks horizontal span between clusters so it elevates.
        val landscapeMacroPadding = resolveDockedBottomCenterBandBottomPadding(
            showMovementPad = true,
            showActionCluster = true,
            hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameter = HUD_SHORT_JOYSTICK_DIAMETER,
            viewportWidthDp = 720.dp,
            viewportHeightDp = 412.dp,
            isCompactPhone = false,
            imeVisible = false,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            actionChipMinHeight = 48.dp,
            hudBottomClearance = hudBottomClearance,
            measuredMovementPadWidth = 120.dp,
            measuredMovementPadHeight = 148.dp,
            measuredActionClusterWidth = 156.dp,
            measuredActionClusterHeight = 104.dp,
            extraHudPadH = 0.dp,
            trailingDrawerClearance = 0.dp,
            centerBandWidth = HUD_MACRO_STRIP_MAX_WIDTH,
        )
        assertEquals(hudBottomClearance + 148.dp + HUD_SLOT_VERTICAL_GUTTER, landscapeMacroPadding)

        // Wide tablet (1024dp): sits inline at hudBottomClearance when no trailing drawer is open,
        // and elevates once a docked trailing drawer consumes trailingDrawerClearance.
        val tabletInlinePadding = resolveDockedBottomCenterBandBottomPadding(
            showMovementPad = true,
            showActionCluster = true,
            hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameter = HUD_STANDARD_JOYSTICK_DIAMETER,
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            isCompactPhone = false,
            imeVisible = false,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            actionChipMinHeight = 48.dp,
            hudBottomClearance = hudBottomClearance,
            measuredMovementPadWidth = 148.dp,
            measuredMovementPadHeight = 156.dp,
            measuredActionClusterWidth = 156.dp,
            measuredActionClusterHeight = 120.dp,
            extraHudPadH = 16.dp,
            trailingDrawerClearance = 0.dp,
            centerBandWidth = HUD_MACRO_STRIP_MAX_WIDTH,
        )
        assertEquals(hudBottomClearance, tabletInlinePadding)

        val tabletWithDrawerPadding = resolveDockedBottomCenterBandBottomPadding(
            showMovementPad = true,
            showActionCluster = true,
            hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameter = HUD_STANDARD_JOYSTICK_DIAMETER,
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            isCompactPhone = false,
            imeVisible = false,
            isSeated = true,
            isGroundSitting = false,
            isFlying = false,
            hasWornHud = false,
            hudAdjustActive = false,
            actionChipMinHeight = 48.dp,
            hudBottomClearance = hudBottomClearance,
            measuredMovementPadWidth = 148.dp,
            measuredMovementPadHeight = 196.dp,
            measuredActionClusterWidth = 156.dp,
            measuredActionClusterHeight = 120.dp,
            extraHudPadH = 16.dp,
            trailingDrawerClearance = 364.dp,
            centerBandWidth = HUD_MACRO_STRIP_MAX_WIDTH,
        )
        assertEquals(hudBottomClearance + 196.dp + HUD_SLOT_VERTICAL_GUTTER, tabletWithDrawerPadding)
    }

    @Test
    fun computeHudMacroStripBoundsRespectsInsetsAndClearsCustom2dClusterLayouts() {
        // Respects extraHudPadH on start edge and trailingDrawerClearance on end edge.
        val drawerBounds = computeHudMacroStripBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            bottomPaddingDp = 242.dp,
            extraHudPadH = 16.dp,
            trailingDrawerClearance = 364.dp,
            measuredWidthDp = 320.dp,
            measuredHeightDp = 56.dp,
        )
        assertTrue("Macro strip left must respect 12dp + extraHudPadH", drawerBounds.left >= 28f - 0.5f)
        assertTrue("Macro strip right must clear trailingDrawerClearance", drawerBounds.right <= 1024f - 364f + 0.5f)
        assertEquals(320f, drawerBounds.width, 0.5f)
        assertEquals(56f, drawerBounds.height, 0.5f)
        assertEquals(768f - 242f, drawerBounds.bottom, 0.5f)

        // When registered in fixedObstacles, a custom-positioned 2D cluster targeting the macro strip's
        // bottom-center region must resolve to non-overlapping bounds.
        val portraitMacroBounds = computeHudMacroStripBounds(
            viewportWidthDp = 412.dp,
            viewportHeightDp = 892.dp,
            bottomPaddingDp = 234.dp,
            extraHudPadH = 0.dp,
            trailingDrawerClearance = 0.dp,
        )
        val customMinimapPosition = Hud2dClusterPosition(x = 0.5f, y = 0.72f)
        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = 412f,
            viewportHeightDp = 892f,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = 168f,
                    heightDp = 168f,
                    customPosition = customMinimapPosition,
                ),
            ),
            fixedObstacles = listOf(portraitMacroBounds),
        )
        val minimapBounds = resolved.getValue(Hud2dClusterId.MINIMAP).bounds
        assertFalse(
            "Custom 2D cluster $minimapBounds must not overlap visible macro strip obstacle $portraitMacroBounds",
            minimapBounds.overlaps(portraitMacroBounds),
        )
    }
}
