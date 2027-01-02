package app.linkpoint.viewer.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.viewer.ParcelVenueLocation
import app.linkpoint.viewer.ParcelVenueUiState
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ParcelVenueKey
import app.linkpoint.viewer.data.ParcelVenueProfile
import app.linkpoint.viewer.data.ParcelVenueSnapshot
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

/**
 * Unit and source-contract tests for the slot-managed World HUD architecture:
 * - Unconditional safe-drawing insets
 * - 4-slot HUD layout with <= 15% default chrome on 390x844dp phones
 * - ThumbstickPlacement persistence & bottom-corner mirroring
 * - Single-item Top-Center priority banner queue
 * - Cam ModalBottomSheet and categorized World Tools ModalBottomSheet
 * - Duplicate control removal (Stand chip, Cam mode chip, QuickPrefs deduplication)
 */
class WorldHudSlotArchitectureTest {

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun thumbstickPlacementRoundTripsAndDefaultsToLeft() {
        assertEquals(ThumbstickPlacement.LEFT, ThumbstickPlacement.fromKey("left"))
        assertEquals(ThumbstickPlacement.RIGHT, ThumbstickPlacement.fromKey("right"))
        assertEquals(ThumbstickPlacement.AUTO_HIDE, ThumbstickPlacement.fromKey("auto_hide"))
        assertEquals(ThumbstickPlacement.LEFT, ThumbstickPlacement.fromKey(null))
        assertEquals(ThumbstickPlacement.LEFT, ThumbstickPlacement.fromKey("unknown"))
    }

    @Test
    fun slotLayoutMirrorsMovementPadAndCamFlyClusterAcrossBottomCorners() {
        val left = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT)
        assertEquals(Alignment.BottomStart, left.movementPadAlignment)
        assertEquals(Alignment.Start, left.movementPadHorizontalAlignment)
        assertEquals(Alignment.BottomEnd, left.camFlyAlignment)
        assertEquals(Alignment.End, left.camFlyHorizontalAlignment)
        assertFalse(left.autoHideWhenIdle)

        val right = WorldHudSlotLayout.resolve(ThumbstickPlacement.RIGHT)
        assertEquals(Alignment.BottomEnd, right.movementPadAlignment)
        assertEquals(Alignment.End, right.movementPadHorizontalAlignment)
        assertEquals(Alignment.BottomStart, right.camFlyAlignment)
        assertEquals(Alignment.Start, right.camFlyHorizontalAlignment)
        assertFalse(right.autoHideWhenIdle)

        val autoHide = WorldHudSlotLayout.resolve(ThumbstickPlacement.AUTO_HIDE)
        assertEquals(Alignment.BottomStart, autoHide.movementPadAlignment)
        assertEquals(Alignment.BottomEnd, autoHide.camFlyAlignment)
        assertTrue(autoHide.autoHideWhenIdle)
    }

    @Test
    fun defaultMobileHudChromeCoverageStaysWithinBudgetAcrossPhoneProfiles() {
        val standardPhone = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
        )
        assertTrue(
            "Expected default HUD chrome coverage <= 15% on 390x844dp phone, got ${standardPhone * 100f}%",
            standardPhone <= 0.15f,
        )
        val standardCenterOpen = WorldHudSlotLayout.openVerticalCenterFraction(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
        )
        assertTrue(
            "Expected open vertical center > 60% on 390x844dp phone, got ${standardCenterOpen * 100f}%",
            standardCenterOpen > 0.60f,
        )

        val compactPhone = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 360f,
            viewportHeightDp = 640f,
        )
        assertTrue(
            "Expected default HUD chrome coverage <= 22% on 360x640dp phone, got ${compactPhone * 100f}%",
            compactPhone <= 0.22f,
        )

        val landscapePhone = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 720f,
            viewportHeightDp = 360f,
        )
        assertTrue(
            "Expected default HUD chrome coverage <= 26% on 720x360dp landscape phone, got ${landscapePhone * 100f}%",
            landscapePhone <= 0.26f,
        )
        val landscapeCenterOpen = WorldHudSlotLayout.openVerticalCenterFraction(
            viewportWidthDp = 720f,
            viewportHeightDp = 360f,
        )
        assertTrue(
            "Expected open vertical center > 25% on 720x360dp landscape phone, got ${landscapeCenterOpen * 100f}%",
            landscapeCenterOpen > 0.25f,
        )

        val landscape844 = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 844f,
            viewportHeightDp = 390f,
        )
        assertTrue(
            "Expected default HUD chrome coverage <= 15% on 844x390dp landscape phone, got ${landscape844 * 100f}%",
            landscape844 <= 0.15f,
        )
        val landscape844CenterOpen = WorldHudSlotLayout.openVerticalCenterFraction(
            viewportWidthDp = 844f,
            viewportHeightDp = 390f,
        )
        assertTrue(
            "Expected open vertical center >= 40% on 844x390dp landscape phone, got ${landscape844CenterOpen * 100f}%",
            landscape844CenterOpen >= 0.40f,
        )

        val landscape800 = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 800f,
            viewportHeightDp = 360f,
        )
        assertTrue(
            "Expected default HUD chrome coverage <= 17% on 800x360dp landscape phone, got ${landscape800 * 100f}%",
            landscape800 <= 0.17f,
        )
        val landscape800CenterOpen = WorldHudSlotLayout.openVerticalCenterFraction(
            viewportWidthDp = 800f,
            viewportHeightDp = 360f,
        )
        assertTrue(
            "Expected open vertical center >= 38% on 800x360dp landscape phone, got ${landscape800CenterOpen * 100f}%",
            landscape800CenterOpen >= 0.38f,
        )

        for ((width, height) in listOf(844f to 390f, 800f to 360f)) {
            for (placement in listOf(ThumbstickPlacement.LEFT, ThumbstickPlacement.RIGHT, ThumbstickPlacement.AUTO_HIDE)) {
                val bottom = WorldHudSlotLayout.solveBottomSlots(
                    viewportWidthDp = width,
                    viewportHeightDp = height,
                    placement = placement,
                )
                val chatBar = requireNotNull(bottom.chatBarBounds)
                val label = "${width.toInt()}x${height.toInt()} $placement"
                assertFalse("Movement pad must not overlap chat bar ($label)", bottom.movementPadBounds.overlaps(chatBar))
                assertFalse("Action cluster must not overlap chat bar ($label)", bottom.actionClusterBounds.overlaps(chatBar))
                assertFalse("Movement pad must not overlap action cluster ($label)", bottom.movementPadBounds.overlaps(bottom.actionClusterBounds))
                val (leftCluster, rightCluster) = if (bottom.movementPadBounds.left < bottom.actionClusterBounds.left) {
                    bottom.movementPadBounds to bottom.actionClusterBounds
                } else {
                    bottom.actionClusterBounds to bottom.movementPadBounds
                }
                assertTrue(
                    "Expected >= 8dp horizontal gutter between left cluster and chat bar ($label)",
                    leftCluster.horizontalGapTo(chatBar) >= HUD_SLOT_HORIZONTAL_GUTTER.value,
                )
                assertTrue(
                    "Expected >= 8dp horizontal gutter between chat bar and right cluster ($label)",
                    chatBar.horizontalGapTo(rightCluster) >= HUD_SLOT_HORIZONTAL_GUTTER.value,
                )
            }
        }
    }

    @Test
    fun heightAwareTabletGatingChatBarCapAndLandscapeFallbackWorkAcrossViewports() {
        // Short landscape phones (>= 800dp wide, < 480dp tall) must not qualify as tablets.
        assertFalse(isTabletHudViewport(844.dp, 390.dp))
        assertFalse(isTabletHudViewport(800.dp, 360.dp))
        assertFalse(isTabletHudViewport(720.dp, 360.dp))
        assertFalse(isTabletHudViewport(390.dp, 844.dp))

        // True tablet viewports (>= 800dp wide AND >= 480dp tall) qualify as tablets.
        assertTrue(isTabletHudViewport(840.dp, 1200.dp))
        assertTrue(isTabletHudViewport(1280.dp, 800.dp))

        // Short landscape viewports cap chat bar width at 360dp; non-desktop tablets and wide
        // desktop viewports preserve 680dp cap; 840dp desktop clamps to clear the taskbar toggle.
        assertEquals(HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH, computeChatBarMaxWidthDp(844.dp, 390.dp))
        assertEquals(HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH, computeChatBarMaxWidthDp(800.dp, 360.dp))
        assertEquals(HUD_CHAT_BAR_MAX_WIDTH, computeChatBarMaxWidthDp(800.dp, 1200.dp))
        val desktop840ChatMax = computeChatBarMaxWidthDp(840.dp, 1200.dp)
        val desktop840ChatRight = 840.dp / 2f + desktop840ChatMax / 2f
        val desktop840ToggleLeft = 840.dp - HUD_BOTTOM_CLUSTER_EDGE_PADDING - DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH
        assertTrue(
            "840x1200dp desktop chat bar must leave >= 8dp gap to taskbar toggle",
            desktop840ToggleLeft - desktop840ChatRight >= HUD_SLOT_HORIZONTAL_GUTTER,
        )
        assertEquals(HUD_CHAT_BAR_MAX_WIDTH, computeChatBarMaxWidthDp(1280.dp, 800.dp))

        // 720x360dp landscape (joystick and D-pad) falls back to stacked clearance with zero overlap.
        for (useDpad in listOf(false, true)) {
            for (placement in listOf(ThumbstickPlacement.LEFT, ThumbstickPlacement.RIGHT)) {
                val geom = WorldHudSlotLayout.solveBottomSlots(
                    viewportWidthDp = 720f,
                    viewportHeightDp = 360f,
                    placement = placement,
                    useDpad = useDpad,
                )
                val chatBar = requireNotNull(geom.chatBarBounds)
                assertEquals(HUD_SHORT_VIEWPORT_CHAT_BAR_MAX_WIDTH.value, chatBar.width, 1e-3f)
                assertFalse("720x360dp movement pad must not overlap chat bar (dpad=$useDpad, $placement)", geom.movementPadBounds.overlaps(chatBar))
                assertFalse("720x360dp action cluster must not overlap chat bar (dpad=$useDpad, $placement)", geom.actionClusterBounds.overlaps(chatBar))
                assertTrue(
                    "720x360dp clusters must stack above chat bar (dpad=$useDpad, $placement)",
                    geom.movementPadBounds.bottom <= chatBar.top && geom.actionClusterBounds.bottom <= chatBar.top,
                )
            }
        }

        // Crowded D-pad + worn HUD on 800x360dp also falls back to stacked clearance without overlap.
        val crowdedDpad800 = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 800f,
            viewportHeightDp = 360f,
            placement = ThumbstickPlacement.LEFT,
            useDpad = true,
            hasWornHud = true,
        )
        val crowdedChat800 = requireNotNull(crowdedDpad800.chatBarBounds)
        assertFalse(crowdedDpad800.movementPadBounds.overlaps(crowdedChat800))
        assertFalse(crowdedDpad800.actionClusterBounds.overlaps(crowdedChat800))
        assertTrue(crowdedDpad800.movementPadBounds.bottom <= crowdedChat800.top)

        // True tablets (840x1200dp, 1280x800dp) include the tablet-only SLT clock chip beyond compact phone essentials, 3-button toolbar, and 680dp chat bar.
        for ((w, h) in listOf(840f to 1200f, 1280f to 800f)) {
            val top = WorldHudSlotLayout.solveTopSlots(viewportWidthDp = w, viewportHeightDp = h)
            val phoneTop = WorldHudSlotLayout.solveTopSlots(viewportWidthDp = 844f, viewportHeightDp = 390f)
            assertTrue(
                "Tablet ${w.toInt()}x${h.toInt()} top-start essentials width (${top.topStartContentWidthDp}) must include tablet SLT_CLOCK chip beyond phone (${phoneTop.topStartContentWidthDp})",
                top.topStartContentWidthDp > phoneTop.topStartContentWidthDp,
            )
            val bottom = WorldHudSlotLayout.solveBottomSlots(viewportWidthDp = w, viewportHeightDp = h)
            val chatBar = requireNotNull(bottom.chatBarBounds)
            assertEquals(
                computeChatBarMaxWidthDp(viewportWidthDp = w.dp, viewportHeightDp = h.dp).value,
                chatBar.width,
                1e-3f,
            )
            if (w >= 1280f) {
                assertEquals(HUD_CHAT_BAR_MAX_WIDTH.value, chatBar.width, 1e-3f)
            }
            assertTrue(
                "Tablet ${w.toInt()}x${h.toInt()} movement pad must preserve 3-button toolbar width (>= 156dp)",
                bottom.movementPadBounds.width >= 156f,
            )
        }
    }

    @Test
    fun consolidatedDefaultSlotsRenderSingleRowChromeAndExpandOnFlightOrPostureToggle() {
        val top390 = WorldHudSlotLayout.solveTopSlots(viewportWidthDp = 390f, viewportHeightDp = 844f)
        val topStart390 = requireNotNull(top390.topStartBounds)
        assertEquals(
            "Default top-start essentials row on 390x844dp must stay single-row (48dp tall)",
            48f,
            topStart390.height,
            1e-3f,
        )

        val (phoneToolbarW, phoneToolbarH) = computeMovementToolbarSizeDp(
            isNarrowToolbar = true,
            useDpad = false,
            autoHideWhenIdle = false,
            isTabletViewport = false,
        )
        assertEquals("Phone default joystick toolbar must show only 1 style button (48dp wide)", 48f, phoneToolbarW, 1e-3f)
        assertEquals("Phone default joystick toolbar must be single-row (48dp tall)", 48f, phoneToolbarH, 1e-3f)

        val (tabletToolbarW, tabletToolbarH) = computeMovementToolbarSizeDp(
            isNarrowToolbar = false,
            useDpad = false,
            autoHideWhenIdle = false,
            isTabletViewport = true,
        )
        assertTrue("Tablet joystick toolbar must preserve full 3-button row", tabletToolbarW > phoneToolbarW)
        assertEquals(48f, tabletToolbarH, 1e-3f)

        val standingDefault = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
            isSeated = false,
            isFlying = false,
            postureExpanded = false,
        )
        assertEquals(
            "Default bottom-end action cluster on 390x844dp standing phone must be single-row (48dp tall)",
            48f,
            standingDefault.actionClusterBounds.height,
            1e-3f,
        )

        val flyingAutoExpanded = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
            isSeated = false,
            isFlying = true,
            postureExpanded = false,
        )
        assertTrue(
            "Flying must automatically expand Up/Down controls above the Cam/Fly row",
            flyingAutoExpanded.actionClusterBounds.height > standingDefault.actionClusterBounds.height,
        )

        val postureExpanded = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
            isSeated = false,
            isFlying = false,
            postureExpanded = true,
        )
        assertTrue(
            "Expanding posture trigger must reveal Jump/Crouch/Sit rows",
            postureExpanded.actionClusterBounds.height > standingDefault.actionClusterBounds.height,
        )
    }

    @Test
    fun topCenterBannerQueueSelectsSingleHighestPriorityBanner() {
        assertNull(WorldHudBannerQueue.selectHighestPriority())

        // Overlapping autopilot + render fallback + Lovense consent + MCP approval -> single MCP approval
        assertEquals(
            TopCenterBannerKind.MCP_APPROVAL,
            WorldHudBannerQueue.selectHighestPriority(
                mcpApprovalPending = true,
                lovenseConsentPending = true,
                renderFallbackVisible = true,
                autopilotActive = true,
                captureStatusVisible = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.HUD_ADJUST,
            WorldHudBannerQueue.selectHighestPriority(
                hudAdjustActive = true,
                diagnosticPickActive = true,
                mcpApprovalPending = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.DIAGNOSTIC_PICK,
            WorldHudBannerQueue.selectHighestPriority(
                diagnosticPickActive = true,
                mcpApprovalPending = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.LOVENSE_CONSENT,
            WorldHudBannerQueue.selectHighestPriority(
                lovenseConsentPending = true,
                renderFallbackVisible = true,
                autopilotActive = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.RENDER_FALLBACK,
            WorldHudBannerQueue.selectHighestPriority(
                renderFallbackVisible = true,
                autopilotActive = true,
                captureStatusVisible = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.AUTOPILOT,
            WorldHudBannerQueue.selectHighestPriority(
                autopilotActive = true,
                captureStatusVisible = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.CAPTURE_STATUS,
            WorldHudBannerQueue.selectHighestPriority(
                captureStatusVisible = true,
            ),
        )
    }

    @Test
    fun resolveActiveTopBannerSuppressesAllNonMcpBannersInZenModeIncludingWorldFrozen() {
        // Every non-MCP banner flag active simultaneously in Zen mode must resolve to null
        assertNull(
            resolveActiveTopBannerKind(
                zenMode = true,
                hudAdjustActive = true,
                hud2dLayoutEditActive = true,
                diagnosticPickActive = true,
                mcpApprovalPending = false,
                lovenseConsentPending = true,
                griefGuardBannerVisible = true,
                safeArrivalActive = true,
                regionBorderGuardVisible = true,
                crowdDietActive = true,
                friendsOnlyActive = true,
                parcelObjectHighlightActive = true,
                renderFallbackVisible = true,
                landQuotaBannerVisible = true,
                autopilotActive = true,
                captureStatusVisible = true,
                worldFrozen = true,
                tryOnSandboxActive = true,
                cameraDecoupled = true,
            ),
        )

        // Each of the 17 non-MCP flags individually resolves to its banner outside Zen mode and null in Zen mode
        val nonMcpCases: List<Pair<TopCenterBannerKind, (Boolean) -> TopCenterBannerKind?>> = listOf(
            TopCenterBannerKind.HUD_ADJUST to { zen -> resolveActiveTopBannerKind(zenMode = zen, hudAdjustActive = true) },
            TopCenterBannerKind.HUD_2D_LAYOUT_EDIT to { zen -> resolveActiveTopBannerKind(zenMode = zen, hud2dLayoutEditActive = true) },
            TopCenterBannerKind.DIAGNOSTIC_PICK to { zen -> resolveActiveTopBannerKind(zenMode = zen, diagnosticPickActive = true) },
            TopCenterBannerKind.LOVENSE_CONSENT to { zen -> resolveActiveTopBannerKind(zenMode = zen, lovenseConsentPending = true) },
            TopCenterBannerKind.GRIEF_GUARD to { zen -> resolveActiveTopBannerKind(zenMode = zen, griefGuardBannerVisible = true) },
            TopCenterBannerKind.SAFE_ARRIVAL to { zen -> resolveActiveTopBannerKind(zenMode = zen, safeArrivalActive = true) },
            TopCenterBannerKind.REGION_BORDER_GUARD to { zen -> resolveActiveTopBannerKind(zenMode = zen, regionBorderGuardVisible = true) },
            TopCenterBannerKind.CROWD_DIET to { zen -> resolveActiveTopBannerKind(zenMode = zen, crowdDietActive = true) },
            TopCenterBannerKind.FRIENDS_ONLY to { zen -> resolveActiveTopBannerKind(zenMode = zen, friendsOnlyActive = true) },
            TopCenterBannerKind.PARCEL_OBJECT_HIGHLIGHT to { zen -> resolveActiveTopBannerKind(zenMode = zen, parcelObjectHighlightActive = true) },
            TopCenterBannerKind.RENDER_FALLBACK to { zen -> resolveActiveTopBannerKind(zenMode = zen, renderFallbackVisible = true) },
            TopCenterBannerKind.LAND_WATCHDOG to { zen -> resolveActiveTopBannerKind(zenMode = zen, landQuotaBannerVisible = true) },
            TopCenterBannerKind.AUTOPILOT to { zen -> resolveActiveTopBannerKind(zenMode = zen, autopilotActive = true) },
            TopCenterBannerKind.CAPTURE_STATUS to { zen -> resolveActiveTopBannerKind(zenMode = zen, captureStatusVisible = true) },
            TopCenterBannerKind.WORLD_FROZEN to { zen -> resolveActiveTopBannerKind(zenMode = zen, worldFrozen = true) },
            TopCenterBannerKind.TRY_ON_SANDBOX to { zen -> resolveActiveTopBannerKind(zenMode = zen, tryOnSandboxActive = true) },
            TopCenterBannerKind.CAMERA_RESET to { zen -> resolveActiveTopBannerKind(zenMode = zen, cameraDecoupled = true) },
        )
        assertEquals(TopCenterBannerKind.entries.size - 1, nonMcpCases.size)
        for ((expectedKind, resolver) in nonMcpCases) {
            assertEquals("Expected $expectedKind outside Zen mode", expectedKind, resolver(false))
            assertNull("Expected $expectedKind to be suppressed in Zen mode", resolver(true))
        }
    }

    @Test
    fun resolveActiveTopBannerKeepsMcpApprovalInZenModeAndRestoresWorldFrozenOnExit() {
        // MCP approval remains exempt in Zen mode, even alongside worldFrozen and all other non-MCP flags
        assertEquals(
            TopCenterBannerKind.MCP_APPROVAL,
            resolveActiveTopBannerKind(
                zenMode = true,
                mcpApprovalPending = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.MCP_APPROVAL,
            resolveActiveTopBannerKind(
                zenMode = true,
                hudAdjustActive = true,
                mcpApprovalPending = true,
                worldFrozen = true,
                cameraDecoupled = true,
            ),
        )

        // World Frozen is visible before Zen mode, suppressed in Zen mode, and restored when exiting Zen mode
        assertEquals(
            TopCenterBannerKind.WORLD_FROZEN,
            resolveActiveTopBannerKind(
                zenMode = false,
                worldFrozen = true,
            ),
        )
        assertNull(
            resolveActiveTopBannerKind(
                zenMode = true,
                worldFrozen = true,
            ),
        )
        assertEquals(
            TopCenterBannerKind.WORLD_FROZEN,
            resolveActiveTopBannerKind(
                zenMode = false,
                worldFrozen = true,
            ),
        )
    }

    @Test
    fun worldScreenAppliesSafeDrawingInsetsUnconditionallyAndRemovesDuplicateControls() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "WorldScreen must apply WindowInsets.safeDrawing unconditionally to the HUD container",
            src.contains("WindowInsets.safeDrawing"),
        )
        assertFalse(
            "Duplicate top-row world_stand_up_chip must be removed; keep only world_stand_up_button",
            src.contains("world_stand_up_chip"),
        )
        assertTrue(
            "Bottom thumb-zone world_stand_up_button must be preserved",
            src.contains("world_stand_up_button"),
        )
        assertFalse(
            "Duplicate top-row world_camera_mode_chip must be removed; camera modes belong in Cam sheet",
            src.contains("world_camera_mode_chip"),
        )
        assertTrue(
            "Camera controls and hover height must live in the Cam ModalBottomSheet",
            src.contains("world_cam_bottom_sheet"),
        )
        assertTrue(
            "Categorized World Tools ModalBottomSheet must expose world_tools_drawer testTag",
            src.contains("world_tools_drawer"),
        )
        assertTrue(
            "Floating WorldMinimapHud must hide automatically while any bottom sheet is expanded",
            src.contains("showMinimap = !anyBottomSheetExpanded"),
        )
        for (destination in listOf("GESTURES", "AREA_SEARCH", "MCP_AGENT", "DIAGNOSTICS")) {
            assertTrue(
                "World Tools sheet must route $destination to canonical MoreScreen destination",
                src.contains("onOpenMoreDestination(\"$destination\")"),
            )
        }
    }

    @Test
    fun quickPrefsDrawerRemovesDuplicatedMovementFlightHoverAndCameraSectionsAndAddsThumbstickPlacement() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "QuickPrefsDrawer must expose Thumbstick Placement controls",
            src.contains("quick_prefs_thumbstick_"),
        )
        assertFalse(
            "QuickPrefsDrawer must not duplicate Movement Style",
            src.contains("quick_prefs_movement_style_"),
        )
        assertFalse(
            "QuickPrefsDrawer must not duplicate Hover Height",
            src.contains("quick_prefs_hover_height_slider"),
        )
        assertFalse(
            "QuickPrefsDrawer must not duplicate Camera Presets",
            src.contains("quick_prefs_camera_preset_"),
        )
        assertFalse(
            "QuickPrefsDrawer must not duplicate Flight Mode toggle",
            src.contains("quick_prefs_fly_toggle"),
        )
    }

    @Test
    fun thumbstickPlacementIsPersistedInPrefsAndViewerHost() {
        val prefsSrc = loadPackage("viewer-data", "app.linkpoint.viewer.data")
        val hostSrc = loadPackage("viewer-host", "app.linkpoint.viewer")
        val rootSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "Prefs must persist thumbstick_placement",
            prefsSrc.contains("thumbstick_placement"),
        )
        assertTrue(
            "ViewerHost must expose setThumbstickPlacement",
            hostSrc.contains("fun setThumbstickPlacement("),
        )
        assertTrue(
            "Root must wire onOpenMoreDestination from WorldScreen to MoreScreen with Return to World",
            rootSrc.contains("onOpenMoreDestination ="),
        )
    }

    @Test
    fun worldScreenExposesThumbZoneAlwaysRunAndJoystickHorizontalModeTogglesWithGuards() {
        val src = loadPackage("app", "app.linkpoint.viewer.ui")
        val padSection = src
            .substringAfter("Accessible >= 48dp Movement Pad")
            .substringBefore("internal fun shouldTriggerTapStepPulse(")

        // D-pad center slot replaces empty 48dp Spacer with Always Run toggle wired to session.
        assertTrue(
            "WorldScreen must collect host.session.alwaysRun",
            src.contains("host.session.alwaysRun.collectAsStateWithLifecycle()"),
        )
        assertTrue(
            "WorldScreen must wire AlwaysRunToggleButton to host.session.setAlwaysRun",
            padSection.contains("AlwaysRunToggleButton(") &&
                padSection.contains("host.session.setAlwaysRun("),
        )
        assertTrue(
            "AlwaysRunToggleButton must expose world_always_run_toggle testTag",
            src.contains(".testTag(\"world_always_run_toggle\")"),
        )
        assertFalse(
            "D-pad center must replace empty 48dp Spacer with AlwaysRunToggleButton",
            padSection.contains("Spacer(Modifier.size(48.dp))"),
        )

        // Joystick header row exposes Turn/Strafe toggle wired to host.setJoystickHorizontalMode.
        assertTrue(
            "Joystick header row must expose world_joystick_horizontal_mode_toggle wired to host.setJoystickHorizontalMode",
            padSection.contains(".testTag(\"world_joystick_horizontal_mode_toggle\")") &&
                padSection.contains("host.setJoystickHorizontalMode("),
        )

        // D-pad directional Row is locked to LTR so Turn Left stays physically left of Turn Right in RTL locales.
        val dpadSection = padSection.substringAfter("world_dpad")
        val ltrIdx = dpadSection.indexOf("CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr)")
        val turnLeftIdx = dpadSection.indexOf("world_turn_left")
        val turnRightIdx = dpadSection.indexOf("world_turn_right")
        assertTrue(
            "D-pad directional Row must be wrapped in CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr)",
            ltrIdx >= 0 && turnLeftIdx > ltrIdx && turnRightIdx > turnLeftIdx,
        )

        // Fly chip is hidden whenever isSeated is true.
        val flySection = src
            .substringAfter("world_sit_ground_chip")
            .substringBefore("world_hud_button")
        assertTrue(
            "world_fly_chip must be guarded by if (!isSeated)",
            flySection.contains("if (!isSeated) {") && flySection.contains(".testTag(\"world_fly_chip\")"),
        )
    }

    @Test
    fun progressiveDisclosureClustersExposeTwoTapAccessToSecondaryControls() {
        val quickPrefsSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val voiceSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        val worldSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "QuickPrefsDrawer must expose Joystick Horizontal Mode chips",
            "quick_prefs_joystick_horizontal_" in quickPrefsSrc &&
                "host.setJoystickHorizontalMode(" in quickPrefsSrc,
        )
        assertTrue(
            "QuickPrefsDrawer must expose Always Run toggle for 2-tap access from Quick chip",
            "quick_prefs_always_run" in quickPrefsSrc &&
                "host.session.setAlwaysRun(" in quickPrefsSrc,
        )
        assertTrue(
            "QuickPrefsDrawer must expose Master Audio Mute toggle for 2-tap access",
            "quick_prefs_audio_master_mute" in quickPrefsSrc,
        )
        assertFalse(
            "VoiceControlsSheet must not duplicate Master Audio Mute toggle (owned by UnifiedSoundSheet)",
            "voice_master_audio_mute" in voiceSrc,
        )
        assertTrue(
            "World Tools sheet must expose Live Face toggle chip for 2-tap access from Tools chip",
            "world_tools_live_face_chip" in worldSrc,
        )
        assertTrue(
            "WorldCamFlyActionCluster must expose world_posture_toggle expander for Jump/Crouch/Sit",
            "world_posture_toggle" in worldSrc,
        )
    }

    @Test
    fun desktopCameraHudCoordinationClearsBottomClustersChatBarDrawerAndTopEnd() {
        // 1. Desktop chat bar clamping guarantees >= 8dp separation from taskbar toggle on 840-940dp.
        for ((width, height) in listOf(840.dp to 480.dp, 940.dp to 600.dp, 1280.dp to 800.dp)) {
            val chatWidth = computeChatBarMaxWidthDp(viewportWidthDp = width, viewportHeightDp = height)
            val chatRight = width / 2f + chatWidth / 2f
            val toggleLeft = width - HUD_BOTTOM_CLUSTER_EDGE_PADDING - DESKTOP_TASKBAR_TOGGLE_RESERVED_WIDTH
            assertTrue(
                "Expected >= 8dp horizontal separation between chat bar and taskbar toggle on ${width}x$height",
                toggleLeft - chatRight >= HUD_SLOT_HORIZONTAL_GUTTER,
            )
        }
        assertEquals(HUD_CHAT_BAR_MAX_WIDTH, computeChatBarMaxWidthDp(1280.dp, 800.dp))
        assertEquals(HUD_CHAT_BAR_MAX_WIDTH, computeChatBarMaxWidthDp(800.dp, 600.dp))

        // 2. Vertical docking above bottom-end cluster + top-clearance clamping across desktop viewports.
        val viewports = listOf(840f to 480f, 900f to 600f, 1280f to 800f, 1920f to 1080f)
        val hudTopClearance = computeHudTopClearance(0.dp)
        val hudBottomClearance = computeHudBottomClearance(0.dp, bottomColumnVisible = true)
        for ((w, h) in viewports) {
            for (placement in listOf(ThumbstickPlacement.LEFT, ThumbstickPlacement.RIGHT)) {
                val bottom = WorldHudSlotLayout.solveBottomSlots(
                    viewportWidthDp = w,
                    viewportHeightDp = h,
                    placement = placement,
                )
                val bottomEndCluster = if (placement == ThumbstickPlacement.RIGHT) {
                    bottom.movementPadBounds
                } else {
                    bottom.actionClusterBounds
                }
                val resolved = computeDesktopCameraHudPlacement(
                    viewportWidthDp = w.dp,
                    viewportHeightDp = h.dp,
                    hudTopClearance = hudTopClearance,
                    hudBottomClearance = hudBottomClearance,
                    measuredBottomEndClusterHeight = bottomEndCluster.height.dp,
                    fallbackBottomEndClusterHeight = bottomEndCluster.height.dp,
                    measuredBottomEndClusterWidth = bottomEndCluster.width.dp,
                    fallbackBottomEndClusterWidth = bottomEndCluster.width.dp,
                )
                val panelRight = w - resolved.panelEndPaddingDp.value
                val panelLeft = panelRight - DESKTOP_CAMERA_HUD_WIDTH.value
                val panelBottom = h - resolved.panelBottomPaddingDp.value
                val panelTop = panelBottom - DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT.value
                val panelRect = HudRect(panelLeft, panelTop, panelRight, panelBottom)
                val label = "${w.toInt()}x${h.toInt()} $placement"

                assertFalse(
                    "DesktopCameraHud must not overlap bottom-end cluster ($label): panel=$panelRect cluster=$bottomEndCluster",
                    panelRect.overlaps(bottomEndCluster),
                )
                assertTrue(
                    "DesktopCameraHud must clamp below hudTopClearance ($label): top=$panelTop clearance=${hudTopClearance.value}",
                    panelTop >= hudTopClearance.value - 0.01f,
                )
                val chatBar = requireNotNull(bottom.chatBarBounds)
                assertFalse(
                    "DesktopCameraHud must not overlap chat bar ($label)",
                    panelRect.overlaps(chatBar),
                )
            }
        }

        // 3. Fallback height is used when measurement is zero.
        val fallbackPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            measuredBottomEndClusterHeight = 0.dp,
            fallbackBottomEndClusterHeight = 102.dp,
        )
        assertEquals(
            hudBottomClearance + 102.dp + HUD_SLOT_VERTICAL_GUTTER,
            fallbackPlacement.panelBottomPaddingDp,
        )

        // 4. Trailing drawer clearance is not double-counted against 12.dp + extraHudPadH.
        val dockedLayout = computeDockedToolHostLayout(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = hudTopClearance,
            extraHorizontalPadding = 16.dp,
        )
        val drawerPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1280.dp,
            viewportHeightDp = 800.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            extraHorizontalInsetDp = 16.dp,
            trailingDrawerClearance = dockedLayout.trailingReservedWidthDp,
        )
        assertEquals(dockedLayout.trailingReservedWidthDp, drawerPlacement.panelEndPaddingDp)
        assertEquals(dockedLayout.trailingReservedWidthDp, drawerPlacement.taskbarEndPaddingDp)

        // 5. defaultChromeCoverageFraction models desktop camera HUD + taskbar toggle on >= 840x480dp
        //    and leaves phone viewports below 840x480dp unaffected.
        val desktopVisibleCoverage = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 1280f,
            viewportHeightDp = 800f,
            desktopCameraHudVisible = true,
        )
        val desktopDismissedCoverage = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 1280f,
            viewportHeightDp = 800f,
            desktopCameraHudVisible = false,
        )
        val expectedPanelFraction = (DESKTOP_CAMERA_HUD_WIDTH.value * DESKTOP_CAMERA_HUD_DEFAULT_HEIGHT.value) / (1280f * 800f)
        assertEquals(expectedPanelFraction, desktopVisibleCoverage - desktopDismissedCoverage, 1e-4f)
        assertEquals(
            WorldHudSlotLayout.defaultChromeCoverageFraction(390f, 844f, desktopCameraHudVisible = true),
            WorldHudSlotLayout.defaultChromeCoverageFraction(390f, 844f, desktopCameraHudVisible = false),
            1e-6f,
        )

        // 6. hasDesktopTaskbar suppresses floating toggle horizontal/vertical clearance, obstacles, and area.
        val chatWidthWithoutTaskbar = computeChatBarMaxWidthDp(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            hasDesktopTaskbar = false,
        )
        val chatWidthWithTaskbar = computeChatBarMaxWidthDp(
            viewportWidthDp = 840.dp,
            viewportHeightDp = 480.dp,
            hasDesktopTaskbar = true,
        )
        assertEquals(HUD_CHAT_BAR_MAX_WIDTH, chatWidthWithTaskbar)
        assertTrue(
            "Chat bar must reclaim floating toggle horizontal reserve when DesktopTaskbar is active",
            chatWidthWithTaskbar > chatWidthWithoutTaskbar,
        )

        val placementWithoutTaskbar = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1440.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            bottomEndClusterVisible = false,
            hasDesktopTaskbar = false,
        )
        val placementWithTaskbar = computeDesktopCameraHudPlacement(
            viewportWidthDp = 1440.dp,
            viewportHeightDp = 900.dp,
            hudTopClearance = hudTopClearance,
            hudBottomClearance = hudBottomClearance,
            bottomEndClusterVisible = false,
            hasDesktopTaskbar = true,
        )
        assertEquals(6.dp + DESKTOP_TASKBAR_HEIGHT + HUD_SLOT_VERTICAL_GUTTER, placementWithoutTaskbar.panelBottomPaddingDp)
        assertEquals(HUD_HIDDEN_BOTTOM_CLEARANCE, placementWithTaskbar.panelBottomPaddingDp)

        val obstaclesWithoutTaskbar = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = 1440.dp,
            viewportHeightDp = 900.dp,
            placement = placementWithoutTaskbar,
            desktopCameraHudVisible = true,
            hasDesktopTaskbar = false,
        )
        val obstaclesWithTaskbar = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = 1440.dp,
            viewportHeightDp = 900.dp,
            placement = placementWithTaskbar,
            desktopCameraHudVisible = true,
            hasDesktopTaskbar = true,
        )
        assertEquals(2, obstaclesWithoutTaskbar.size)
        assertEquals(1, obstaclesWithTaskbar.size)

        val coverageWithoutTaskbar = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 1440f,
            viewportHeightDp = 900f,
            desktopCameraHudVisible = false,
            hasDesktopTaskbar = false,
        )
        val coverageWithTaskbar = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 1440f,
            viewportHeightDp = 900f,
            desktopCameraHudVisible = false,
            hasDesktopTaskbar = true,
        )
        val expectedToggleFraction = (DESKTOP_TASKBAR_TOGGLE_DEFAULT_WIDTH.value * DESKTOP_TASKBAR_HEIGHT.value) / (1440f * 900f)
        assertEquals(expectedToggleFraction, coverageWithoutTaskbar - coverageWithTaskbar, 1e-4f)
    }

    @Test
    fun inlineCamGfxOverlayUses336dpCenterBandClearanceAvoidsMacroStripAndModelsChromeBudget() {
        // 1. Default 390x844dp phone chrome stays <= 15% and open vertical center > 60% with inline strip off by default.
        val defaultPhoneCoverage = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
        )
        val optInPhoneCoverage = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
            inlineCamGfxOverlayVisible = true,
        )
        assertTrue(
            "Default 390x844dp chrome must stay <= 15%, got ${defaultPhoneCoverage * 100f}%",
            defaultPhoneCoverage <= 0.15f,
        )
        assertTrue(
            "Opt-in inline CAM/GFX strip must increase modeled chrome coverage",
            optInPhoneCoverage > defaultPhoneCoverage + 0.05f,
        )

        val defaultCenterOpen = WorldHudSlotLayout.openVerticalCenterFraction(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
        )
        val optInCenterOpen = WorldHudSlotLayout.openVerticalCenterFraction(
            viewportWidthDp = 390f,
            viewportHeightDp = 844f,
            inlineCamGfxOverlayVisible = true,
        )
        assertTrue(
            "Default 390x844dp open vertical center must stay > 60%, got ${defaultCenterOpen * 100f}%",
            defaultCenterOpen > 0.60f,
        )
        assertTrue(
            "Opt-in inline CAM/GFX strip must reduce modeled open vertical center",
            optInCenterOpen < defaultCenterOpen,
        )

        // 2. On 600x800dp foldables and medium tablets, passing centerBandWidth = WORLD_INLINE_STRIP_MAX_WIDTH (336dp)
        //    lifts the strip above ACTION_CLUSTER so there is zero horizontal or vertical overlap.
        for ((widthDp, heightDp) in listOf(600f to 800f, 700f to 900f)) {
            for (flying in listOf(false, true)) {
                val bottom = WorldHudSlotLayout.solveBottomSlots(
                    viewportWidthDp = widthDp,
                    viewportHeightDp = heightDp,
                    isFlying = flying,
                )
                val stackedClearance = requireNotNull(bottom.chatBarBounds).let {
                    heightDp - it.top + HUD_SLOT_VERTICAL_GUTTER.value
                }.dp
                val liftedBottomPadding = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = true,
                    showActionCluster = true,
                    hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT,
                    isNarrowActionStack = bottom.compactActionRows,
                    useDpad = false,
                    autoHideWhenIdle = false,
                    movementPadRevealed = true,
                    joystickDiameter = bottom.joystickDiameterDp.dp,
                    viewportWidthDp = widthDp.dp,
                    viewportHeightDp = heightDp.dp,
                    isCompactPhone = false,
                    imeVisible = false,
                    isSeated = false,
                    isGroundSitting = false,
                    isFlying = flying,
                    hasWornHud = flying,
                    hudAdjustActive = false,
                    actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
                    hudBottomClearance = stackedClearance,
                    measuredMovementPadWidth = bottom.movementPadBounds.width.dp,
                    measuredMovementPadHeight = bottom.movementPadBounds.height.dp,
                    measuredActionClusterWidth = bottom.actionClusterBounds.width.dp,
                    measuredActionClusterHeight = bottom.actionClusterBounds.height.dp,
                    extraHudPadH = 0.dp,
                    trailingDrawerClearance = 0.dp,
                    centerBandWidth = WORLD_INLINE_STRIP_MAX_WIDTH,
                )
                val stripBottomY = heightDp - liftedBottomPadding.value
                val stripRect = HudRect(
                    left = (widthDp - WORLD_INLINE_STRIP_MAX_WIDTH.value) * 0.5f,
                    top = (stripBottomY - WORLD_INLINE_CAM_HEIGHT.value).coerceAtLeast(0f),
                    right = (widthDp + WORLD_INLINE_STRIP_MAX_WIDTH.value) * 0.5f,
                    bottom = stripBottomY,
                )
                val label = "${widthDp.toInt()}x${heightDp.toInt()} flying=$flying"
                assertFalse(
                    "336dp inline strip must not overlap ACTION_CLUSTER ($label): strip=$stripRect action=${bottom.actionClusterBounds}",
                    stripRect.overlaps(bottom.actionClusterBounds),
                )
                assertFalse(
                    "336dp inline strip must not overlap MOVEMENT_PAD ($label): strip=$stripRect pad=${bottom.movementPadBounds}",
                    stripRect.overlaps(bottom.movementPadBounds),
                )
            }
        }

        // 3. HudMacroStripOverlay and WorldInlineSubViewOverlayHost never intersect vertically when both are enabled.
        val macroStripBottomPadding = 86.dp
        val macroStripTopFromBottom = macroStripBottomPadding + HUD_MACRO_STRIP_HEIGHT
        val inlineWithMacroBottomPadding = resolveWorldInlineSubViewBottomPadding(
            baseBottomCenterPadding = 78.dp,
            isSeated = false,
            hudMacroStripVisible = true,
            macroStripBottomPadding = macroStripBottomPadding,
        )
        assertTrue(
            "Inline strip bottom ($inlineWithMacroBottomPadding) must clear macro strip top ($macroStripTopFromBottom) + 8dp gutter",
            inlineWithMacroBottomPadding >= macroStripTopFromBottom + HUD_SLOT_VERTICAL_GUTTER,
        )
    }

    @Test
    fun sharedDefaultTopEssentialsChipRegistryDrivesSingleRowBarAndOpenCenterAcrossViewports() {
        val phoneChips = defaultTopEssentialsChips(isTabletViewport = false)
        assertEquals(
            listOf(
                DefaultTopEssentialsChip.SOUND,
                DefaultTopEssentialsChip.QUICK_PREFS,
                DefaultTopEssentialsChip.TOOLS_MENU,
            ),
            phoneChips,
        )
        assertEquals(
            phoneChips.map { it.estimatedWidthDp() },
            estimateDefaultTopStartChipWidthsDp(isTabletViewport = false),
        )

        val tabletChips = defaultTopEssentialsChips(isTabletViewport = true)
        assertEquals(
            listOf(
                DefaultTopEssentialsChip.SOUND,
                DefaultTopEssentialsChip.QUICK_PREFS,
                DefaultTopEssentialsChip.TOOLS_MENU,
                DefaultTopEssentialsChip.SLT_CLOCK,
            ),
            tabletChips,
        )
        assertEquals(
            tabletChips.map { it.estimatedWidthDp() },
            estimateDefaultTopStartChipWidthsDp(isTabletViewport = true),
        )

        val compactWidths = estimateDefaultTopStartChipWidthsDp(
            isTabletViewport = false,
            densityProfile = app.linkpoint.viewer.theme.DensityProfile.COMPACT,
        )
        val standardWidths = estimateDefaultTopStartChipWidthsDp(
            isTabletViewport = false,
            densityProfile = app.linkpoint.viewer.theme.DensityProfile.STANDARD,
        )
        val comfortableWidths = estimateDefaultTopStartChipWidthsDp(
            isTabletViewport = false,
            densityProfile = app.linkpoint.viewer.theme.DensityProfile.COMFORTABLE,
        )
        val scaledWidths = estimateDefaultTopStartChipWidthsDp(
            isTabletViewport = false,
            densityProfile = app.linkpoint.viewer.theme.DensityProfile.COMFORTABLE,
            fontScale = 1.3f,
        )
        for (i in compactWidths.indices) {
            assertTrue(compactWidths[i] < standardWidths[i])
            assertTrue(standardWidths[i] < comfortableWidths[i])
            assertTrue(comfortableWidths[i] < scaledWidths[i])
        }

        for (mode in ClockDisplayMode.entries) {
            assertEquals(
                tabletChips.map { it.estimatedWidthDp(clockDisplayMode = mode) },
                estimateDefaultTopStartChipWidthsDp(isTabletViewport = true, clockDisplayMode = mode),
            )
            for (profile in app.linkpoint.viewer.theme.DensityProfile.entries) {
                val portrait = WorldHudSlotLayout.defaultChromeCoverageFraction(
                    viewportWidthDp = 390f,
                    viewportHeightDp = 844f,
                    densityProfile = profile,
                    clockDisplayMode = mode,
                )
                assertTrue(
                    "Expected default HUD chrome coverage <= 15% on 390x844dp under $profile ($mode), got ${portrait * 100f}%",
                    portrait <= 0.15f,
                )
                val landscape = WorldHudSlotLayout.defaultChromeCoverageFraction(
                    viewportWidthDp = 844f,
                    viewportHeightDp = 390f,
                    densityProfile = profile,
                    clockDisplayMode = mode,
                )
                assertTrue(
                    "Expected default HUD chrome coverage <= 15% on 844x390dp under $profile ($mode), got ${landscape * 100f}%",
                    landscape <= 0.15f,
                )

                // Compact 360x640 phone top bar must have zero horizontal overflow at 1.0x font scale.
                val compact360 = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = 360f,
                    viewportHeightDp = 640f,
                    densityProfile = profile,
                    clockDisplayMode = mode,
                )
                val compact360Bounds = requireNotNull(compact360.topStartBounds)
                val modeledPhoneStripWidth = estimateDefaultTopEssentialsStripWidthDp(
                    isTabletViewport = false,
                    densityProfile = profile,
                    clockDisplayMode = mode,
                ).value
                assertTrue(
                    "Compact 360x640 phone top bar ($profile, $mode) must not overflow available width (${compact360Bounds.width}dp), got ${modeledPhoneStripWidth}dp",
                    modeledPhoneStripWidth <= compact360Bounds.width + 1e-3f,
                )

                // Constrained tablet top bar beside a 340dp docked side drawer must stay on one 48dp row.
                val constrainedTablet = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = 800f,
                    viewportHeightDp = 1280f,
                    trailingOcclusionWidthDp = 364f,
                    densityProfile = profile,
                    clockDisplayMode = mode,
                )
                val constrainedTabletBounds = requireNotNull(constrainedTablet.topStartBounds)
                assertEquals(
                    "Constrained 800x1280 tablet top bar ($profile, $mode) must stay on one 48dp row without wrapping to 102dp",
                    48f,
                    constrainedTabletBounds.height,
                    1e-3f,
                )
            }
        }

        val viewports = listOf(
            360f to 800f,
            390f to 844f,
            800f to 360f,
            844f to 390f,
            800f to 1280f,
            1280f to 800f,
        )
        for ((w, h) in viewports) {
            val top = WorldHudSlotLayout.solveTopSlots(viewportWidthDp = w, viewportHeightDp = h)
            val bounds = requireNotNull(top.topStartBounds)
            assertEquals(
                "Idle top-start essentials bar on ${w.toInt()}x${h.toInt()}dp must stay on one 48dp row",
                48f,
                bounds.height,
                1e-3f,
            )
        }

        val openCenter390 = WorldHudSlotLayout.openVerticalCenterFraction(390f, 844f)
        assertTrue(
            "Expected open vertical center >= 67% on 390x844dp phone, got ${openCenter390 * 100f}%",
            openCenter390 >= 0.67f,
        )
        val openCenter360 = WorldHudSlotLayout.openVerticalCenterFraction(360f, 800f)
        assertTrue(
            "Expected open vertical center >= 65% on 360x800dp phone, got ${openCenter360 * 100f}%",
            openCenter360 >= 0.65f,
        )
    }

    @Test
    fun desktopCameraHudScaleMatrixDrivesBottomSlotsAndChromeCoverageIndependentlyOfActionClusterScale() {
        val scales = listOf(0.75f, 1.0f, 1.40f)
        val chatWidths = mutableMapOf<Float, Float>()
        val coverageByScale = mutableMapOf<Float, Float>()

        for (desktopScale in scales) {
            val mismatchedActionScale = if (desktopScale > 1.0f) 0.75f else 1.40f
            val bottom = WorldHudSlotLayout.solveBottomSlots(
                viewportWidthDp = 840f,
                viewportHeightDp = 480f,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(
                    desktopCameraHudScale = desktopScale,
                    actionClusterScale = mismatchedActionScale,
                ),
                hasDesktopTaskbar = false,
            )
            val chatBar = requireNotNull(bottom.chatBarBounds)
            chatWidths[desktopScale] = chatBar.width

            val fallback = resolveDesktopCameraHudScaledFallbackDimensions(desktopScale)
            val toggleLeft = 840f - HUD_BOTTOM_CLUSTER_EDGE_PADDING.value - fallback.taskbarToggleWidthDp.value
            assertTrue(
                "solveBottomSlots chat bar must clear ${desktopScale}x taskbar toggle on 840x480dp " +
                    "(chatRight=${chatBar.right}, toggleLeft=$toggleLeft)",
                toggleLeft - chatBar.right >= HUD_SLOT_HORIZONTAL_GUTTER.value - 0.01f,
            )

            // Same layout with actionClusterScale = 1.0f must produce identical chat bar width.
            val bottomMatchedAction = WorldHudSlotLayout.solveBottomSlots(
                viewportWidthDp = 840f,
                viewportHeightDp = 480f,
                layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(
                    desktopCameraHudScale = desktopScale,
                    actionClusterScale = 1.0f,
                ),
                hasDesktopTaskbar = false,
            )
            assertEquals(
                "Chat bar width must depend on desktopCameraHudScale, not actionClusterScale ($desktopScale)",
                requireNotNull(bottomMatchedAction.chatBarBounds).width,
                chatBar.width,
                0.01f,
            )

            coverageByScale[desktopScale] = WorldHudSlotLayout.defaultChromeCoverageFraction(
                viewportWidthDp = 1024f,
                viewportHeightDp = 600f,
                desktopCameraHudVisible = true,
                hasDesktopTaskbar = false,
                desktopCameraHudScale = desktopScale,
            )
        }

        assertEquals(chatWidths.getValue(1.0f), chatWidths.getValue(0.75f), 0.01f)
        assertTrue(
            "1.40x desktopCameraHudScale must narrow 840x480dp bottom slot chat bar vs 1.0x",
            chatWidths.getValue(1.40f) < chatWidths.getValue(1.0f),
        )

        // Chrome coverage scales up at 1.40x and down at 0.75x on desktop viewports.
        assertTrue(
            "0.75x desktop chrome coverage (${coverageByScale.getValue(0.75f)}) must be < 1.0x (${coverageByScale.getValue(1.0f)})",
            coverageByScale.getValue(0.75f) < coverageByScale.getValue(1.0f),
        )
        assertTrue(
            "1.40x desktop chrome coverage (${coverageByScale.getValue(1.40f)}) must be > 1.0x (${coverageByScale.getValue(1.0f)})",
            coverageByScale.getValue(1.40f) > coverageByScale.getValue(1.0f),
        )

        // Default parameter preserves exact 1.0x chrome coverage.
        assertEquals(
            coverageByScale.getValue(1.0f),
            WorldHudSlotLayout.defaultChromeCoverageFraction(
                viewportWidthDp = 1024f,
                viewportHeightDp = 600f,
                desktopCameraHudVisible = true,
                hasDesktopTaskbar = false,
            ),
            1e-6f,
        )

        // With hasDesktopTaskbar = true, chrome coverage omits taskbar toggle area even at 1.40x.
        val coverageWithTaskbar140 = WorldHudSlotLayout.defaultChromeCoverageFraction(
            viewportWidthDp = 1024f,
            viewportHeightDp = 600f,
            desktopCameraHudVisible = true,
            hasDesktopTaskbar = true,
            desktopCameraHudScale = 1.40f,
        )
        assertTrue(
            "hasDesktopTaskbar=true must omit scaled taskbar toggle area at 1.40x",
            coverageWithTaskbar140 < coverageByScale.getValue(1.40f),
        )
    }

    @Test
    fun shouldShowVenueProfileHudChipGatesOnSavedAppliedOrActiveTool() {
        val parcelUuid = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val connectedLocation = ParcelVenueLocation(
            gridScope = "agni",
            regionHandle = 123_456L,
            regionName = "Mainstage",
            parcel = ParcelInfo(
                localId = 9,
                name = "Neon Pulse Club",
                description = "",
                areaSqm = 4096,
                ownerId = null,
                maxPrims = 1200,
                totalPrims = 500,
                musicUrl = "",
                mediaUrl = "",
                parcelId = parcelUuid,
            ),
            isConnected = true,
        )
        val unprofiledState = ParcelVenueUiState(currentLocation = connectedLocation)
        val savedProfile = ParcelVenueProfile(
            key = ParcelVenueKey(
                gridScope = "agni",
                parcelId = parcelUuid.toString(),
                regionHandle = 123_456L,
                parcelLocalId = 9,
            ),
            parcelName = "Neon Pulse Club",
            regionName = "Mainstage",
            snapshot = ParcelVenueSnapshot(),
            paused = false,
        )

        assertFalse(
            "Empty venue state with no active tool must hide chip",
            shouldShowVenueProfileHudChip(ParcelVenueUiState(), ActiveWorldTool.NONE),
        )
        assertFalse(
            "Connected unprofiled parcel must hide chip when venue tool is closed",
            shouldShowVenueProfileHudChip(unprofiledState, ActiveWorldTool.NONE),
        )
        assertFalse(
            "Connected unprofiled parcel must hide chip when an unrelated tool is open",
            shouldShowVenueProfileHudChip(unprofiledState, ActiveWorldTool.QUICK_PREFS),
        )
        assertTrue(
            "Saved active profile must show chip",
            shouldShowVenueProfileHudChip(
                unprofiledState.copy(savedProfile = savedProfile),
                ActiveWorldTool.NONE,
            ),
        )
        assertTrue(
            "Saved paused profile must keep chip visible for one-tap resume/inspection",
            shouldShowVenueProfileHudChip(
                unprofiledState.copy(savedProfile = savedProfile.copy(paused = true)),
                ActiveWorldTool.NONE,
            ),
        )
        assertTrue(
            "Applied profile state must show chip even without savedProfile",
            shouldShowVenueProfileHudChip(
                unprofiledState.copy(isProfileApplied = true),
                ActiveWorldTool.NONE,
            ),
        )
        assertTrue(
            "Open VENUE_PROFILE tool must show chip on an unprofiled parcel",
            shouldShowVenueProfileHudChip(unprofiledState, ActiveWorldTool.VENUE_PROFILE),
        )
        assertTrue(
            "Open VENUE_PROFILE tool must show chip even without a current location",
            shouldShowVenueProfileHudChip(ParcelVenueUiState(), ActiveWorldTool.VENUE_PROFILE),
        )
    }

    @Test
    fun worldViewportOverlaySectionsUnifiesOneHandedSolverAndPassesReleaseKeysVisible() {
        val sectionsSrc = KotlinPackageSourceLookup.readSymbolSource(
            moduleDir = "app",
            packageName = "app.linkpoint.viewer.ui",
            symbolName = "rememberWorldHudLayoutMetrics",
        )
        val solveCallCount = Regex("""solveOneHandedSlots\s*\(""").findAll(sectionsSrc).count()
        assertEquals(
            "WorldViewportOverlaySections.kt must call solveOneHandedSlots exactly once so state.metrics.oneHandedLayout is the single source of truth",
            1,
            solveCallCount,
        )

        val metricsBlock = KotlinPackageSourceLookup.readDeclarationBlock(
            moduleDir = "app",
            packageName = "app.linkpoint.viewer.ui",
            symbolName = "rememberWorldHudLayoutMetrics",
        )
        assertTrue(
            "rememberWorldHudLayoutMetrics must call WorldHudSlotLayout.solveOneHandedSlots",
            metricsBlock.contains("WorldHudSlotLayout.solveOneHandedSlots("),
        )
        assertTrue(
            "rememberWorldHudLayoutMetrics must pass releaseKeysVisible = shouldShowReleaseKeysChip(scriptControls) to solveOneHandedSlots",
            metricsBlock.contains("releaseKeysVisible = shouldShowReleaseKeysChip(scriptControls)"),
        )

        val radarBlock = KotlinPackageSourceLookup.readDeclarationBlock(
            moduleDir = "app",
            packageName = "app.linkpoint.viewer.ui",
            symbolName = "resolveSoundRadarObstacleRects",
        )
        assertFalse(
            "resolveSoundRadarObstacleRects must not recompute solveOneHandedSlots",
            radarBlock.contains("solveOneHandedSlots"),
        )
        assertTrue(
            "resolveSoundRadarObstacleRects must reuse state.metrics.oneHandedLayout for collectSoundRadarHudObstacles",
            radarBlock.contains("oneHandedGeometry = state.metrics.oneHandedLayout"),
        )
    }
}

internal fun HudRect.verticalGapTo(below: HudRect): Float = below.top - bottom

internal fun HudRect.horizontalGapTo(rightward: HudRect): Float = rightward.left - right

/**
 * Computes actual default HUD chrome coverage ratio from real slot geometry produced by
 * [WorldHudSlotLayout.solveTopSlots], [WorldHudSlotLayout.solveBottomSlots], and
 * [computeMovementToolbarSizeDp], including desktop camera HUD and taskbar toggle chrome on
 * qualifying desktop viewports (`>= 840.dp x 480.dp`).
 */
private fun WorldHudSlotLayout.defaultChromeCoverageFraction(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    joystickDiameterDp: Float? = null,
    desktopCameraHudVisible: Boolean = true,
    hasDesktopTaskbar: Boolean = false,
    inlineCamGfxOverlayVisible: Boolean = false,
    densityProfile: DensityProfile = DensityProfile.STANDARD,
    fontScale: Float = 1f,
    desktopCameraHudScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    clockDisplayMode: ClockDisplayMode = ClockDisplayMode.LOCAL,
): Float {
    if (viewportWidthDp <= 0f || viewportHeightDp <= 0f) return 1f
    val viewportArea = viewportWidthDp * viewportHeightDp
    val top = solveTopSlots(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        densityProfile = densityProfile,
        fontScale = fontScale,
        clockDisplayMode = clockDisplayMode,
    )
    val bottom = solveBottomSlots(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        layoutSettings = HudOverlayLayoutSettings(
            desktopCameraHudScale = desktopCameraHudScale,
        ),
        hasDesktopTaskbar = hasDesktopTaskbar,
    )
    val topStartArea = top.topStartBounds?.let { top.topStartContentWidthDp * it.height } ?: 0f
    val topEndArea = top.topEndBounds.width * top.topEndBounds.height
    val resolvedJoystickDiameter = joystickDiameterDp ?: bottom.joystickDiameterDp
    val joystickRadius = resolvedJoystickDiameter * 0.5f
    val joystickArea = (PI * joystickRadius * joystickRadius).toFloat()
    val (toolbarWidth, toolbarHeight) = computeMovementToolbarSizeDp(
        isNarrowToolbar = bottom.compactActionRows,
        useDpad = false,
        autoHideWhenIdle = false,
        isTabletViewport = classifyLinkpointWindowClass(
            widthDp = viewportWidthDp,
            heightDp = viewportHeightDp,
        ).useTabletHud,
    )
    val toolbarArea = toolbarWidth * toolbarHeight
    val actionClusterArea = bottom.actionClusterBounds.width * bottom.actionClusterBounds.height
    val chatBarArea = bottom.chatBarBounds?.let { it.width * it.height } ?: 0f
    val desktopChromeArea = if (isDesktopHudViewport(viewportWidthDp.dp, viewportHeightDp.dp)) {
        val desktopCameraHudFallback = resolveDesktopCameraHudScaledFallbackDimensions(
            desktopCameraHudScale = desktopCameraHudScale,
        )
        val toggleArea = if (hasDesktopTaskbar) {
            0f
        } else {
            desktopCameraHudFallback.taskbarToggleWidthDp.value * desktopCameraHudFallback.taskbarToggleHeightDp.value
        }
        val panelArea = if (desktopCameraHudVisible) {
            desktopCameraHudFallback.panelWidthDp.value * desktopCameraHudFallback.panelHeightDp.value
        } else {
            0f
        }
        toggleArea + panelArea
    } else {
        0f
    }
    val inlineCamGfxArea = if (inlineCamGfxOverlayVisible) {
        val maxStripWidth = minOf(
            WORLD_INLINE_STRIP_MAX_WIDTH.value,
            (viewportWidthDp - 24f).coerceAtLeast(0f),
        )
        val pillArea = minOf(WORLD_INLINE_CAM_PILL_WIDTH_DP, maxStripWidth) * WORLD_INLINE_CAM_PILL_HEIGHT_DP
        val rowArea = minOf(WORLD_INLINE_CAM_ROW_WIDTH_DP, maxStripWidth) * WORLD_INLINE_CAM_ROW_HEIGHT_DP
        pillArea + rowArea
    } else {
        0f
    }
    val totalChromeArea = topStartArea +
        topEndArea +
        joystickArea +
        toolbarArea +
        actionClusterArea +
        chatBarArea +
        desktopChromeArea +
        inlineCamGfxArea
    return (totalChromeArea / viewportArea).coerceIn(0f, 1f)
}

/**
 * Computes the unobstructed full-width vertical center fraction between the bottom edge of the
 * top HUD bar and the highest edge of the bottom HUD clusters (including the opt-in inline
 * CAM/GFX overlay when [inlineCamGfxOverlayVisible] is `true`).
 */
private fun WorldHudSlotLayout.openVerticalCenterFraction(
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    inlineCamGfxOverlayVisible: Boolean = false,
): Float {
    if (viewportWidthDp <= 0f || viewportHeightDp <= 0f) return 0f
    val top = solveTopSlots(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    )
    val bottom = solveBottomSlots(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
    )
    val topBottomEdge = maxOf(top.topStartBounds?.bottom ?: 0f, top.topEndBounds.bottom)
    var bottomTopEdge = minOf(bottom.movementPadBounds.top, bottom.actionClusterBounds.top)
    if (inlineCamGfxOverlayVisible) {
        val stackedBottomClearance = bottom.chatBarBounds?.let {
            (viewportHeightDp - it.top + HUD_SLOT_VERTICAL_GUTTER.value).coerceAtLeast(0f)
        } ?: HUD_HIDDEN_BOTTOM_CLEARANCE.value
        val inlineBottomPadding = computeBottomCenterBandBottomPadding(
            hudBottomClearance = stackedBottomClearance.dp,
            measuredMovementPadHeight = bottom.movementPadBounds.height.dp,
            measuredActionClusterHeight = bottom.actionClusterBounds.height.dp,
            isCompactPhone = classifyLinkpointWindowClass(
                widthDp = viewportWidthDp,
                heightDp = viewportHeightDp,
            ).isCompactPhone,
            bottomClustersVisible = true,
            viewportWidthDp = viewportWidthDp.dp,
            measuredMovementPadWidth = bottom.movementPadBounds.width.dp,
            measuredActionClusterWidth = bottom.actionClusterBounds.width.dp,
            centerBandWidth = WORLD_INLINE_STRIP_MAX_WIDTH,
        ).value
        val inlineTopEdge = (viewportHeightDp - inlineBottomPadding - WORLD_INLINE_CAM_HEIGHT.value)
            .coerceAtLeast(0f)
        bottomTopEdge = minOf(bottomTopEdge, inlineTopEdge)
    }
    return ((bottomTopEdge - topBottomEdge).coerceAtLeast(0f) / viewportHeightDp).coerceIn(0f, 1f)
}
