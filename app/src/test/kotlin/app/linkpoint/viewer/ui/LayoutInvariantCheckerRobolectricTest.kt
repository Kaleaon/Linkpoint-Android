package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import app.linkpoint.core.TestTimeoutRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.file.Files

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutInvariantCheckerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun touchModeRejects32dpInteractiveControlAndAccepts48dp() {
        composeRule.setContent {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("touch_48dp_button"),
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("touch_32dp_button"),
                )
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "touch_target_test",
            surfaceDisplayName = "touch_target_test",
            configName = "touch_target_test",
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
        )

        val minTargetViolations = violations.filter { it.rule == LayoutInvariantRule.MIN_TOUCH_TARGET }
        assertTrue(
            "Expected 32dp button to fail default TOUCH mode (48dp), got: $minTargetViolations",
            minTargetViolations.any { it.nodeDescriptor == "tag='touch_32dp_button'" && it.detail.contains("48x48dp") },
        )
        assertTrue(
            "Expected 48dp button to pass default TOUCH mode, got: $minTargetViolations",
            minTargetViolations.none { it.nodeDescriptor == "tag='touch_48dp_button'" },
        )
    }

    @Test
    fun desktopPointerModeAccepts32dpInteractiveControlAndRejectsSub32dp() {
        composeRule.setContent {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("pointer_32dp_button"),
                )
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("pointer_24dp_button"),
                )
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "pointer_target_test",
            surfaceDisplayName = "pointer_target_test",
            configName = "pointer_target_test",
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            interactionMode = LayoutInteractionMode.DESKTOP_POINTER,
        )

        val minTargetViolations = violations.filter { it.rule == LayoutInvariantRule.MIN_TOUCH_TARGET }
        assertTrue(
            "Expected 32dp button to pass DESKTOP_POINTER mode, got: $minTargetViolations",
            minTargetViolations.none { it.nodeDescriptor == "tag='pointer_32dp_button'" },
        )
        assertTrue(
            "Expected 24dp button to fail DESKTOP_POINTER mode (32dp), got: $minTargetViolations",
            minTargetViolations.any { it.nodeDescriptor == "tag='pointer_24dp_button'" && it.detail.contains("32x32dp") },
        )
    }

    @Test
    fun popupRootAllowsClean32dpMenuRowsInDesktopPointerMode() {
        composeRule.setContent {
            Popup {
                Column(
                    modifier = Modifier
                        .width(216.dp)
                        .graphicsLayer(scaleX = 0.987f, scaleY = 0.987f),
                ) {
                    repeat(3) { index ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .clickable(role = Role.Checkbox, onClick = {})
                                .testTag("popup_menu_item_$index"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Menu Item $index",
                                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val popupRoot = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode()
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "popup_clean_test",
            surfaceDisplayName = "popup_clean_test",
            configName = "popup_clean_test",
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            rootNode = popupRoot,
            interactionMode = LayoutInteractionMode.DESKTOP_POINTER,
        )

        assertTrue(
            "Expected zero violations on clean 32dp Popup menu in DESKTOP_POINTER mode, got: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun popupRootStillFlagsHorizontallyClippedChild() {
        composeRule.setContent {
            Popup {
                Box(
                    modifier = Modifier
                        .width(160.dp)
                        .clipToBounds(),
                ) {
                    Box(
                        modifier = Modifier
                            .requiredWidth(240.dp)
                            .height(32.dp)
                            .clickable(role = Role.Button, onClick = {})
                            .testTag("clipped_popup_child"),
                    ) {
                        Text("Clipped Popup Row")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val popupRoot = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode()
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "popup_clipped_child_test",
            surfaceDisplayName = "popup_clipped_child_test",
            configName = "popup_clipped_child_test",
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            rootNode = popupRoot,
            interactionMode = LayoutInteractionMode.DESKTOP_POINTER,
        )

        val overflowViolations = violations.filter { it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW }
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW on clipped popup child, got: $violations",
            overflowViolations.any { it.nodeDescriptor == "tag='clipped_popup_child'" },
        )
    }

    @Test
    fun popupRootWiderThanViewportStillFlagsHorizontalOverflow() {
        composeRule.setContent {
            Popup {
                Box(
                    modifier = Modifier
                        .width(320.dp)
                        .height(48.dp)
                        .testTag("oversized_popup_body"),
                ) {
                    Text("Wide Popup")
                }
            }
        }
        composeRule.waitForIdle()

        val popupRoot = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode()
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "popup_wider_than_viewport_test",
            surfaceDisplayName = "popup_wider_than_viewport_test",
            configName = "popup_wider_than_viewport_test",
            viewportWidthDp = 200f,
            viewportHeightDp = 891f,
            rootNode = popupRoot,
            interactionMode = LayoutInteractionMode.DESKTOP_POINTER,
        )

        val overflowViolations = violations.filter { it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW }
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW when Popup root is wider than viewportWidthDp, got: $violations",
            overflowViolations.any { it.detail.contains("popup surface root wider than viewport") },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun overlayMatrixHostDetectsSiblingOverlapOnInlineOverlay() {
        composeRule.setContent {
            OverlayMatrixHost(
                surfaceId = "inline_overlap_regression",
                config = OverlayMatrixConfig(
                    name = "inline_overlap_regression",
                    viewportWidthDp = 360f,
                    viewportHeightDp = 800f,
                ),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .size(120.dp, 48.dp)
                            .clickable(role = Role.Button, onClick = {})
                            .testTag("inline_overlap_first"),
                    ) {
                        Text("Confirm")
                    }
                    Box(
                        modifier = Modifier
                            .offset(x = 24.dp)
                            .size(120.dp, 48.dp)
                            .clickable(role = Role.Button, onClick = {})
                            .testTag("inline_overlap_second"),
                    ) {
                        Text("Cancel")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "inline_overlap_regression",
            surfaceDisplayName = "Inline Overlap Regression",
            configName = "inline_overlap_regression",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )

        val overlapViolations = violations.filter { it.rule == LayoutInvariantRule.SIBLING_OVERLAP }
        assertTrue(
            "Expected SIBLING_OVERLAP inside OverlayMatrixHost inline overlay, got: $violations",
            overlapViolations.any {
                it.nodeDescriptor.contains("inline_overlap_first") &&
                    it.nodeDescriptor.contains("inline_overlap_second")
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun overlayMatrixHostDetectsPrimaryVerticalScrollCollapseOnInlineOverlay() {
        composeRule.setContent {
            OverlayMatrixHost(
                surfaceId = "inline_scroll_collapse_regression",
                config = OverlayMatrixConfig(
                    name = "inline_scroll_collapse_regression",
                    viewportWidthDp = 360f,
                    viewportHeightDp = 800f,
                ),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(760.dp)
                            .testTag("inline_oversized_header"),
                    ) {
                        Text("Oversized Header")
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("inline_collapsed_scroll_body"),
                    ) {
                        items(12) { idx ->
                            Text(
                                text = "Scrollable Row $idx",
                                modifier = Modifier.height(48.dp),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "inline_scroll_collapse_regression",
            surfaceDisplayName = "Inline Scroll Collapse Regression",
            configName = "inline_scroll_collapse_regression",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )

        val collapsedViolations = violations.filter { it.rule == LayoutInvariantRule.COLLAPSED_NODE }
        assertTrue(
            "Expected COLLAPSED_NODE for primary vertical scroll container inside OverlayMatrixHost, got: $violations",
            collapsedViolations.any { it.nodeDescriptor == "tag='inline_collapsed_scroll_body'" },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun standaloneDialogRootRespectsConfigCheckMidWordWrap() {
        composeRule.setContent {
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .testTag("standalone_dialog_narrow_box"),
                ) {
                    Text(
                        text = "Configuration",
                        style = TextStyle(fontSize = 18.sp, lineHeight = 22.sp),
                        modifier = Modifier.testTag("standalone_dialog_mid_word_text"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val config = FormFactorMatrixConfig(
            name = "standalone_dialog_mid_word_wrap_360dp_1.5x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 1.5f,
        )
        assertTrue(
            "Expected FormFactorMatrixConfig.checkMidWordWrap to default true at 360dp 1.5x",
            config.checkMidWordWrap,
        )

        val violations = LayoutInvariantChecker.collectViolationsForStandaloneRoot(
            composeRule = composeRule,
            screenId = "standalone_dialog_mid_word_wrap",
            screenDisplayName = "Standalone Dialog Mid-Word Wrap",
            config = config,
        )
        assertTrue(
            "Expected TEXT_MID_WORD_WRAP on standalone Dialog root when config.checkMidWordWrap=true, got: $violations",
            violations.any { it.rule == LayoutInvariantRule.TEXT_MID_WORD_WRAP },
        )
    }

    @Test
    fun overlayMatrixHostReportsSiblingOverlapAndPrimaryScrollCollapseOnInlineOverlays() {
        composeRule.setContent {
            OverlayMatrixHost(
                surfaceId = "inline_overlap_and_scroll_regression",
                config = OverlayMatrixConfig(
                    name = "inline_overlap_and_scroll_regression",
                    viewportWidthDp = 411f,
                    viewportHeightDp = 891f,
                ),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.fillMaxWidth().height(64.dp)) {
                        Box(
                            modifier = Modifier
                                .size(width = 140.dp, height = 48.dp)
                                .clickable(role = Role.Button, onClick = {})
                                .testTag("inline_overlap_button_a"),
                        ) {
                            Text("Action A")
                        }
                        Box(
                            modifier = Modifier
                                .offset(x = 40.dp)
                                .size(width = 140.dp, height = 48.dp)
                                .clickable(role = Role.Button, onClick = {})
                                .testTag("inline_overlap_button_b"),
                        ) {
                            Text("Action B")
                        }
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                            .testTag("inline_collapsed_scroll_list"),
                    ) {
                        items(10) { index ->
                            Text(
                                text = "Scrollable row $index",
                                modifier = Modifier.height(32.dp),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "inline_overlap_and_scroll_regression",
            surfaceDisplayName = "Inline Overlap Regression",
            configName = "inline_overlap_and_scroll_regression",
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
        )

        val overlapViolations = violations.filter { it.rule == LayoutInvariantRule.SIBLING_OVERLAP }
        assertTrue(
            "Expected SIBLING_OVERLAP on inline overlay inside OverlayMatrixHost, got: $violations",
            overlapViolations.any {
                it.nodeDescriptor.contains("inline_overlap_button_a") &&
                    it.nodeDescriptor.contains("inline_overlap_button_b")
            },
        )
        val scrollCollapseViolations = violations.filter {
            it.rule == LayoutInvariantRule.COLLAPSED_NODE &&
                it.nodeDescriptor == "tag='inline_collapsed_scroll_list'"
        }
        assertTrue(
            "Expected primary vertical scroll collapse violation inside OverlayMatrixHost, got: $violations",
            scrollCollapseViolations.isNotEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun collectSurfaceViolationsFlagsOverlayControlOccludedByImeBottomDp() {
        composeRule.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 16.dp, y = 24.dp)
                        .size(width = 160.dp, height = 48.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("ime_visible_button"),
                ) {
                    Text("Visible")
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 16.dp, y = 600.dp)
                        .size(width = 160.dp, height = 48.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("ime_occluded_button"),
                ) {
                    Text("Occluded")
                }
            }
        }
        composeRule.waitForIdle()

        val violationsWithoutIme = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "ime_bounds_test",
            surfaceDisplayName = "IME Bounds Test",
            configName = "ime_bounds_test",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            imeBottomDp = 0f,
        )
        assertTrue(
            "Expected no VERTICAL_CLIPPING when imeBottomDp=0, got: $violationsWithoutIme",
            violationsWithoutIme.none { it.rule == LayoutInvariantRule.VERTICAL_CLIPPING },
        )

        val violationsWithIme = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "ime_bounds_test",
            surfaceDisplayName = "IME Bounds Test",
            configName = "ime_bounds_test_ime_open",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            imeBottomDp = 280f,
        )
        val verticalClippings = violationsWithIme.filter { it.rule == LayoutInvariantRule.VERTICAL_CLIPPING }
        assertTrue(
            "Expected VERTICAL_CLIPPING for control at y=600dp inside 280dp IME zone (visible height 520dp), got: $violationsWithIme",
            verticalClippings.any { it.nodeDescriptor == "tag='ime_occluded_button'" },
        )
        assertTrue(
            "Expected control above 520dp visible height not to be flagged, got: $verticalClippings",
            verticalClippings.none { it.nodeDescriptor == "tag='ime_visible_button'" },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun collectSurfaceViolationsCatchesBookHingeCrossingAndIgnoresScrim() {
        composeRule.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("dialog_backdrop_scrim"),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = 240.dp, height = 160.dp)
                        .testTag("hinge_crossing_card"),
                ) {
                    Text("Crosses hinge")
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "book_hinge_test",
            surfaceDisplayName = "BOOK Hinge Test",
            configName = "foldable_book_600dp",
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            postureKind = DevicePostureKind.BOOK,
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW for card crossing 24dp BOOK hinge, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor == "tag='hinge_crossing_card'" &&
                    it.detail.contains("BOOK overlay surface intersects vertical hinge")
            },
        )
        assertTrue(
            "Expected backdrop scrim to be ignored by overlay hinge check, got: $violations",
            violations.none { it.nodeDescriptor == "tag='dialog_backdrop_scrim'" },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun collectSurfaceViolationsCatchesTabletopHingeCrossingAndAcceptsSafePane() {
        composeRule.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("modal_scrim"),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .size(width = 300.dp, height = 240.dp)
                        .testTag("hinge_safe_bottom_sheet_pane"),
                ) {
                    Text("Safe below tabletop hinge")
                }
            }
        }
        composeRule.waitForIdle()

        val safeViolations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "tabletop_safe_test",
            surfaceDisplayName = "TABLETOP Safe Test",
            configName = "foldable_tabletop_600dp",
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            postureKind = DevicePostureKind.TABLETOP,
        )
        assertTrue(
            "Expected no tabletop hinge violation for pane strictly below 24dp hinge, got: $safeViolations",
            safeViolations.isEmpty(),
        )
    }

    @Test
    fun overlayNamedContainerDoesNotExemptSiblingOverlapOrPrimaryVerticalScrollCrush() {
        composeRule.setContent {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("custom_panel_overlay"),
            ) {
                Box(modifier = Modifier.size(width = 240.dp, height = 64.dp)) {
                    Box(
                        modifier = Modifier
                            .size(width = 120.dp, height = 48.dp)
                            .clickable(role = Role.Button, onClick = {})
                            .testTag("overlay_overlap_btn_a"),
                    )
                    Box(
                        modifier = Modifier
                            .offset(x = 20.dp, y = 0.dp)
                            .size(width = 120.dp, height = 48.dp)
                            .clickable(role = Role.Button, onClick = {})
                            .testTag("overlay_overlap_btn_b"),
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .testTag("overlay_crushed_list"),
                ) {
                    items(5) { idx ->
                        Text("Row $idx")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "overlay_enforcement_test",
            surfaceDisplayName = "Overlay Enforcement Test",
            configName = "overlay_enforcement_test",
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
        )

        assertTrue(
            "Expected SIBLING_OVERLAP inside overlay-named container, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.SIBLING_OVERLAP &&
                    it.nodeDescriptor.contains("overlay_overlap_btn_a") &&
                    it.nodeDescriptor.contains("overlay_overlap_btn_b")
            },
        )
        assertTrue(
            "Expected COLLAPSED_NODE (primary vertical scroll crush) inside overlay-named container, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.COLLAPSED_NODE &&
                    it.nodeDescriptor == "tag='overlay_crushed_list'"
            },
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun verifyWideSplitInvariantsCatchesImeOccludedPanes() {
        composeRule.setContent {
            Row(modifier = Modifier.size(width = 1024.dp, height = 768.dp)) {
                Box(
                    modifier = Modifier
                        .width(512.dp)
                        .height(768.dp)
                        .testTag("wide_primary_pane"),
                )
                Box(
                    modifier = Modifier
                        .width(512.dp)
                        .height(480.dp)
                        .testTag("wide_secondary_pane"),
                )
            }
        }
        composeRule.waitForIdle()

        val recorded = mutableListOf<Triple<LayoutInvariantRule, String, String>>()
        LayoutInvariantChecker.verifyWideSplitInvariants(
            composeRule = composeRule,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            imeBottomDp = 280f,
            topInsetDp = 24f,
            bottomInsetDp = 24f,
            primaryPaneTag = "wide_primary_pane",
            secondaryPaneTag = "wide_secondary_pane",
            addViolation = { rule, desc, detail -> recorded += Triple(rule, desc, detail) },
        )

        assertTrue(
            "Expected VERTICAL_CLIPPING on primary pane occluded by 280dp IME, got: $recorded",
            recorded.any {
                it.first == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.second == "tag='wide_primary_pane'" &&
                    it.third.contains("imeBottomDp=280.0")
            },
        )
        assertTrue(
            "Expected secondary pane (480dp <= 488dp visibleHeight) to pass, got: $recorded",
            recorded.none { it.second == "tag='wide_secondary_pane'" },
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun verifyPortraitStackedSplitInvariantsCatchesImeOccludedSecondaryPane() {
        composeRule.setContent {
            Column(modifier = Modifier.size(width = 800.dp, height = 1280.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(600.dp)
                        .testTag("portrait_primary_pane"),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(680.dp)
                        .testTag("portrait_secondary_pane"),
                )
            }
        }
        composeRule.waitForIdle()

        val recorded = mutableListOf<Triple<LayoutInvariantRule, String, String>>()
        LayoutInvariantChecker.verifyPortraitStackedSplitInvariants(
            composeRule = composeRule,
            viewportHeightDp = 1280f,
            imeBottomDp = 280f,
            topInsetDp = 24f,
            bottomInsetDp = 24f,
            primaryPaneTag = "portrait_primary_pane",
            secondaryPaneTag = "portrait_secondary_pane",
            addViolation = { rule, desc, detail -> recorded += Triple(rule, desc, detail) },
        )

        assertTrue(
            "Expected VERTICAL_CLIPPING on secondary pane occluded by 280dp IME, got: $recorded",
            recorded.any {
                it.first == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.second == "tag='portrait_secondary_pane'" &&
                    it.third.contains("imeBottomDp=280.0")
            },
        )
        assertTrue(
            "Expected primary pane (600dp <= 1000dp visibleHeight) to pass, got: $recorded",
            recorded.none { it.second == "tag='portrait_primary_pane'" },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun collectViolationsForStandaloneRootUsesPhysicalAsymmetricHingeBoundsPx() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("standalone_book_root"),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 160.dp, y = 40.dp)
                        .size(width = 100.dp, height = 120.dp)
                        .testTag("asymmetric_hinge_crossing_card"),
                ) {
                    Text("Crosses off-center hinge")
                }
            }
        }
        composeRule.waitForIdle()

        val density = composeRule.density.density
        val asymmetricHingePx = HingeBoundsPx(
            left = (190f * density).toInt(),
            top = 0,
            right = (210f * density).toInt(),
            bottom = (900f * density).toInt(),
        )
        val violationsWithPhysicalHinge = LayoutInvariantChecker.collectViolationsForStandaloneRoot(
            composeRule = composeRule,
            screenId = "standalone_hinge_test",
            screenDisplayName = "Standalone Hinge Test",
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_asymmetric",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                hingeBoundsPx = asymmetricHingePx,
            ),
            rootTag = "standalone_book_root",
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW when card crosses physical asymmetric BOOK hinge [190..210]dp, got: $violationsWithPhysicalHinge",
            violationsWithPhysicalHinge.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor == "tag='asymmetric_hinge_crossing_card'" &&
                    it.detail.contains("BOOK overlay surface intersects vertical hinge")
            },
        )

        val violationsWithCenteredFallback = LayoutInvariantChecker.collectViolationsForStandaloneRoot(
            composeRule = composeRule,
            screenId = "standalone_hinge_test",
            screenDisplayName = "Standalone Hinge Test",
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_centered",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                hingeBoundsPx = null,
            ),
            rootTag = "standalone_book_root",
        )
        assertTrue(
            "Expected card at x=[160..260]dp to clear default centered 24dp BOOK hinge [288..312]dp, got: $violationsWithCenteredFallback",
            violationsWithCenteredFallback.none { it.detail.contains("intersects vertical hinge") },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun verifyBookHingeInvariantsChecksImeVisibleHeightAndCollapsedSidePane() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}book_ime_test"),
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .width(290.dp)
                            .height(750.dp)
                            .testTag("non_world_split_primary_pane"),
                    ) {
                        Text("Primary", modifier = Modifier.testTag("book_ime_primary_root"))
                    }
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(600.dp)
                            .testTag("posture_hinge_spacer"),
                    )
                    Box(
                        modifier = Modifier
                            .width(290.dp)
                            .height(750.dp)
                            .testTag("non_world_split_secondary_pane"),
                    ) {
                        Text("Secondary")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val entry = CatalogScreenEntry(
            id = "book_ime_test",
            displayName = "BOOK IME Test",
            tier = "core",
            composableName = "BookImeTest",
            primaryRootTag = "book_ime_primary_root",
            splitDestination = NavDestination.CHAT,
            content = {},
        )

        val imeViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_ime",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                useSplitHost = true,
                useShellChrome = false,
                sidePaneVisible = true,
                imeBottomDp = 280f,
            ),
        )
        assertTrue(
            "Expected VERTICAL_CLIPPING on BOOK primary pane extending past 620dp IME visible height, got: $imeViolations",
            imeViolations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor == "tag='non_world_split_primary_pane'" &&
                    it.detail.contains("BOOK primary pane overflows visible height")
            },
        )
        assertTrue(
            "Expected VERTICAL_CLIPPING on BOOK secondary pane extending past 620dp IME visible height, got: $imeViolations",
            imeViolations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor == "tag='non_world_split_secondary_pane'" &&
                    it.detail.contains("BOOK secondary pane overflows visible height")
            },
        )

        val collapsedViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_collapsed_unexpected_secondary",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                useSplitHost = true,
                useShellChrome = false,
                sidePaneVisible = false,
            ),
        )
        assertTrue(
            "Expected STRUCTURAL violation when collapsed BOOK posture still renders secondary pane, got: $collapsedViolations",
            collapsedViolations.any {
                it.rule == LayoutInvariantRule.STRUCTURAL &&
                    it.nodeDescriptor == "tag='non_world_split_secondary_pane'" &&
                    it.detail.contains("collapsed BOOK posture unexpectedly rendered")
            },
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun verifyPortraitStackedSplitInvariantsChecksImeVisibleHeight() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}stacked_ime_test"),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(450.dp)
                            .testTag("non_world_split_primary_pane"),
                    ) {
                        Text("Primary", modifier = Modifier.testTag("stacked_ime_primary_root"))
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(450.dp)
                            .testTag("non_world_split_secondary_pane"),
                    ) {
                        Text("Secondary")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val entry = CatalogScreenEntry(
            id = "stacked_ime_test",
            displayName = "Stacked IME Test",
            tier = "core",
            composableName = "StackedImeTest",
            primaryRootTag = "stacked_ime_primary_root",
            splitDestination = NavDestination.CHAT,
            content = {},
        )

        val noImeViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "unfolded_foldable_768dp_no_ime",
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
                postureKind = DevicePostureKind.FLAT,
                useSplitHost = true,
                useShellChrome = false,
                imeBottomDp = 0f,
            ),
        )
        assertTrue(
            "Expected no PORTRAIT_STACKED vertical clipping when imeBottomDp=0, got: $noImeViolations",
            noImeViolations.none { it.detail.contains("PORTRAIT_STACKED") },
        )

        val imeViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "unfolded_foldable_768dp_ime",
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
                postureKind = DevicePostureKind.FLAT,
                useSplitHost = true,
                useShellChrome = false,
                imeBottomDp = 220f,
            ),
        )
        assertTrue(
            "Expected VERTICAL_CLIPPING on PORTRAIT_STACKED secondary pane extending past 804dp IME visible height, got: $imeViolations",
            imeViolations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor == "tag='non_world_split_secondary_pane'" &&
                    it.detail.contains("PORTRAIT_STACKED secondary pane overflows inset-adjusted viewport")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun nonSplitBookScreenChecksShellChromeHingeClearanceIncludingNewTags() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}non_split_book_test"),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 240.dp, y = 0.dp)
                        .size(width = 120.dp, height = 48.dp)
                        .testTag("shell_psp_xmb_pivot_strip"),
                ) {
                    Text("Pivot Strip")
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 16.dp, y = 64.dp)
                        .size(width = 200.dp, height = 120.dp)
                        .testTag("non_split_primary_root"),
                ) {
                    Text("Non-split Screen")
                }
            }
        }
        composeRule.waitForIdle()

        val entry = CatalogScreenEntry(
            id = "non_split_book_test",
            displayName = "Non-split BOOK Test",
            tier = "android_only",
            composableName = "NonSplitBookTest",
            primaryRootTag = "non_split_primary_root",
            splitDestination = null,
            content = {},
        )

        val violations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_non_split",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW for non-split BOOK shell chrome crossing vertical hinge, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor == "tag='shell_psp_xmb_pivot_strip'" &&
                    it.detail.contains("BOOK shell chrome 'shell_psp_xmb_pivot_strip' intersects vertical hinge")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun collapsedBookAndTabletopShellChromeUseCustomHingeBoundsPxFallback() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}collapsed_custom_hinge_test"),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 140.dp, y = 200.dp)
                        .size(width = 80.dp, height = 80.dp)
                        .testTag("shell_winamp_titlebar"),
                ) {
                    Text("Titlebar")
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 16.dp, y = 16.dp)
                        .size(width = 100.dp, height = 100.dp)
                        .testTag("non_world_split_primary_pane"),
                ) {
                    Text("Primary", modifier = Modifier.testTag("collapsed_custom_hinge_primary_root"))
                }
            }
        }
        composeRule.waitForIdle()

        val entry = CatalogScreenEntry(
            id = "collapsed_custom_hinge_test",
            displayName = "Collapsed Custom Hinge Test",
            tier = "core",
            composableName = "CollapsedCustomHingeTest",
            primaryRootTag = "collapsed_custom_hinge_primary_root",
            splitDestination = NavDestination.CHAT,
            content = {},
        )
        val density = composeRule.density.density

        val bookCustomHinge = HingeBoundsPx(
            left = (170f * density).toInt(),
            top = 0,
            right = (190f * density).toInt(),
            bottom = (900f * density).toInt(),
        )
        val bookCustomViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_collapsed_custom_hinge",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = false,
                hingeBoundsPx = bookCustomHinge,
            ),
        )
        assertTrue(
            "Expected collapsed BOOK shell chrome to intersect custom hingeBoundsPx [170..190]dp, got: $bookCustomViolations",
            bookCustomViolations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor == "tag='shell_winamp_titlebar'" &&
                    it.detail.contains("BOOK shell chrome 'shell_winamp_titlebar' intersects vertical hinge")
            },
        )

        val bookCenteredViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_collapsed_centered_hinge",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = false,
                hingeBoundsPx = null,
            ),
        )
        assertTrue(
            "Expected collapsed BOOK shell chrome at x=[140..220]dp to clear centered fallback hinge [290..310]dp, got: $bookCenteredViolations",
            bookCenteredViolations.none { it.detail.contains("intersects vertical hinge") },
        )

        val tabletopCustomHinge = HingeBoundsPx(
            left = 0,
            top = (230f * density).toInt(),
            right = (600f * density).toInt(),
            bottom = (250f * density).toInt(),
        )
        val tabletopCustomViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp_non_split_custom_hinge",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.TABLETOP,
                useSplitHost = false,
                useShellChrome = true,
                hingeBoundsPx = tabletopCustomHinge,
            ),
        )
        assertTrue(
            "Expected non-split TABLETOP shell chrome to intersect custom hingeBoundsPx [230..250]dp, got: $tabletopCustomViolations",
            tabletopCustomViolations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor == "tag='shell_winamp_titlebar'" &&
                    it.detail.contains("TABLETOP shell chrome 'shell_winamp_titlebar' intersects horizontal hinge")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun collectSurfaceViolationsChecksNonDialogOverlayInsideOverlayMatrixHostForHingeOverlap() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${OverlayRegistry.HOST_ROOT_TAG_PREFIX}non_dialog_overlay_test"),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = 240.dp, height = 160.dp)
                        .testTag("non_dialog_overlay_sheet_body"),
                ) {
                    Text("Crosses BOOK hinge")
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "non_dialog_overlay_test",
            surfaceDisplayName = "Non-Dialog Overlay Test",
            configName = "overlay_matrix_foldable_book_600dp",
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            useDialogRootIfPresent = true,
            postureKind = DevicePostureKind.BOOK,
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW for non-dialog overlay inside OverlayMatrixHost crossing vertical hinge, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor == "tag='non_dialog_overlay_sheet_body'" &&
                    it.detail.contains("BOOK overlay surface intersects vertical hinge")
            },
        )
    }

    @Test
    fun collectSurfaceViolationsIgnoresViolationsInBackgroundStackedDialog() {
        composeRule.setContent {
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("background_dialog_small_button"),
                )
            }
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("foreground_dialog_valid_button"),
                )
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "stacked_dialog_background_only",
            surfaceDisplayName = "Stacked Dialog Background Only",
            configName = "stacked_dialog_background_only",
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            useDialogRootIfPresent = true,
        )
        assertTrue(
            "Expected topmost clean dialog to produce no MIN_TOUCH_TARGET violations, got: $violations",
            violations.none { it.rule == LayoutInvariantRule.MIN_TOUCH_TARGET },
        )
    }

    @Test
    fun collectSurfaceViolationsReportsViolationsInForegroundStackedDialog() {
        composeRule.setContent {
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("background_dialog_valid_button"),
                )
            }
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("foreground_dialog_small_button"),
                )
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "stacked_dialog_foreground_only",
            surfaceDisplayName = "Stacked Dialog Foreground Only",
            configName = "stacked_dialog_foreground_only",
            viewportWidthDp = 411f,
            viewportHeightDp = 891f,
            useDialogRootIfPresent = true,
        )
        assertTrue(
            "Expected MIN_TOUCH_TARGET violation for foreground stacked dialog button, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.MIN_TOUCH_TARGET &&
                    it.nodeDescriptor == "tag='foreground_dialog_small_button'"
            },
        )
    }

    @Test
    fun collectViolationsForStandaloneRootTargetsTopmostStackedDialog() {
        composeRule.setContent {
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("standalone_bg_dialog_small_button"),
                )
            }
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("standalone_fg_dialog_small_button"),
                )
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectViolationsForStandaloneRoot(
            composeRule = composeRule,
            screenId = "stacked_standalone_dialog",
            screenDisplayName = "Stacked Standalone Dialog",
            config = FormFactorMatrixConfig(
                name = "stacked_standalone_dialog",
                viewportWidthDp = 411f,
                viewportHeightDp = 891f,
            ),
        )
        assertTrue(
            "Expected standalone root check to flag foreground dialog button, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.MIN_TOUCH_TARGET &&
                    it.nodeDescriptor == "tag='standalone_fg_dialog_small_button'"
            },
        )
        assertTrue(
            "Expected standalone root check to ignore background dialog button, got: $violations",
            violations.none { it.nodeDescriptor == "tag='standalone_bg_dialog_small_button'" },
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun captureAndAssertSurfaceInvariantsTargetsTopmostStackedDialog() {
        composeRule.setContent {
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("snapshot_bg_dialog_small_button"),
                )
            }
            Dialog(onDismissRequest = {}) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("snapshot_fg_dialog_small_button"),
                )
            }
        }
        composeRule.waitForIdle()

        val tempSnapshot = Files.createTempFile("stacked_dialog_snapshot", ".png").toFile()
        try {
            val failures = mutableListOf<String>()
            VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
                composeRule = composeRule,
                surfaceId = "stacked_dialog_capture_test",
                configName = "stacked_dialog_capture_test",
                viewportWidthDp = 411f,
                viewportHeightDp = 891f,
                file = tempSnapshot,
                useDialogRootIfPresent = true,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
                baselineEntries = emptySet(),
                collectFailures = failures,
            )
            val combinedReport = failures.joinToString("\n")
            assertTrue(
                "Expected captureAndAssertSurfaceInvariants to flag foreground dialog button, got: $combinedReport",
                combinedReport.contains("snapshot_fg_dialog_small_button"),
            )
            assertTrue(
                "Expected captureAndAssertSurfaceInvariants to ignore background dialog button, got: $combinedReport",
                !combinedReport.contains("snapshot_bg_dialog_small_button"),
            )
        } finally {
            val _ = tempSnapshot.delete()
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureAndAssertSurfaceInvariantsForwardsImeBottomDpAndCheckMidWordWrap() {
        composeRule.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 16.dp, y = 24.dp)
                        .width(64.dp),
                ) {
                    Text(
                        text = "Configuration",
                        style = TextStyle(fontSize = 18.sp, lineHeight = 22.sp),
                        modifier = Modifier.testTag("snapshot_mid_word_text"),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 16.dp, y = 600.dp)
                        .size(width = 160.dp, height = 48.dp)
                        .clickable(role = Role.Button, onClick = {})
                        .testTag("snapshot_ime_occluded_button"),
                ) {
                    Text("Occluded")
                }
            }
        }
        composeRule.waitForIdle()

        val tempSnapshot = Files.createTempFile("forwarded_options_snapshot", ".png").toFile()
        try {
            val defaultFailures = mutableListOf<String>()
            VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
                composeRule = composeRule,
                surfaceId = "forwarded_options_default",
                configName = "forwarded_options_default",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                file = tempSnapshot,
                fontScale = 1.0f,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
                baselineEntries = emptySet(),
                collectFailures = defaultFailures,
            )
            val defaultReport = defaultFailures.joinToString("\n")
            assertTrue(
                "Expected default options (imeBottomDp=0, checkMidWordWrap=null at 360dp/1.0x) to report neither IME clipping nor mid-word wrap, got: $defaultReport",
                !defaultReport.contains("snapshot_ime_occluded_button") &&
                    !defaultReport.contains("snapshot_mid_word_text"),
            )

            val explicitFailures = mutableListOf<String>()
            VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
                composeRule = composeRule,
                surfaceId = "forwarded_options_explicit",
                configName = "forwarded_options_explicit",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                file = tempSnapshot,
                fontScale = 1.0f,
                checkMidWordWrap = true,
                imeBottomDp = 280f,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
                baselineEntries = emptySet(),
                collectFailures = explicitFailures,
            )
            val explicitReport = explicitFailures.joinToString("\n")
            assertTrue(
                "Expected forwarded imeBottomDp=280f to flag VERTICAL_CLIPPING for snapshot_ime_occluded_button, got: $explicitReport",
                explicitReport.contains("snapshot_ime_occluded_button") &&
                    explicitReport.contains(LayoutInvariantRule.VERTICAL_CLIPPING.id),
            )
            assertTrue(
                "Expected forwarded checkMidWordWrap=true to flag TEXT_MID_WORD_WRAP for snapshot_mid_word_text, got: $explicitReport",
                explicitReport.contains("snapshot_mid_word_text") &&
                    explicitReport.contains(LayoutInvariantRule.TEXT_MID_WORD_WRAP.id),
            )

            val suppressedMidWordFailures = mutableListOf<String>()
            VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
                composeRule = composeRule,
                surfaceId = "forwarded_options_suppressed_wrap",
                configName = "forwarded_options_suppressed_wrap",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                file = tempSnapshot,
                fontScale = 1.5f,
                checkMidWordWrap = false,
                imeBottomDp = 0f,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
                baselineEntries = emptySet(),
                collectFailures = suppressedMidWordFailures,
            )
            val suppressedReport = suppressedMidWordFailures.joinToString("\n")
            assertTrue(
                "Expected explicit checkMidWordWrap=false to suppress TEXT_MID_WORD_WRAP even at fontScale=1.5x, got: $suppressedReport",
                !suppressedReport.contains(LayoutInvariantRule.TEXT_MID_WORD_WRAP.id),
            )
        } finally {
            val _ = tempSnapshot.delete()
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun bookAndTabletopShellChromeChecksAllDuplicateNodesAndShellTopBarFrame() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}dup_chrome_test"),
            ) {
                // First node clears vertical BOOK hinge [290..310]dp.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 8.dp, y = 8.dp)
                        .size(width = 120.dp, height = 40.dp)
                        .testTag(SHELL_TOP_BAR_FRAME_TEST_TAG),
                ) {
                    Text("Safe top bar")
                }
                // Second node with the same tag crosses vertical BOOK hinge [290..310]dp.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 240.dp, y = 60.dp)
                        .size(width = 140.dp, height = 40.dp)
                        .testTag(SHELL_TOP_BAR_FRAME_TEST_TAG),
                ) {
                    Text("Hinge-crossing duplicate top bar")
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 8.dp, y = 120.dp)
                        .size(width = 100.dp, height = 60.dp)
                        .testTag("dup_chrome_primary_root"),
                ) {
                    Text("Primary")
                }
            }
        }
        composeRule.waitForIdle()

        val entry = CatalogScreenEntry(
            id = "dup_chrome_test",
            displayName = "Duplicate Chrome Test",
            tier = "android_only",
            composableName = "DupChromeTest",
            primaryRootTag = "dup_chrome_primary_root",
            splitDestination = null,
            content = {},
        )

        val violations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_dup_chrome",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW on second duplicate SHELL_TOP_BAR_FRAME_TEST_TAG crossing hinge, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor == "tag='$SHELL_TOP_BAR_FRAME_TEST_TAG'" &&
                    it.detail.contains("intersects vertical hinge")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun nonSplitBookAndTabletopFlagContentCrossingHinge() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}non_split_content_hinge_test"),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = 200.dp, height = 200.dp)
                        .testTag("non_split_content_card"),
                ) {
                    Text("Centered content crossing hinge")
                }
            }
        }
        composeRule.waitForIdle()

        val entry = CatalogScreenEntry(
            id = "non_split_content_hinge_test",
            displayName = "Non-Split Content Hinge Test",
            tier = "android_only",
            composableName = "NonSplitContentHingeTest",
            primaryRootTag = "non_split_content_card",
            splitDestination = null,
            content = {},
        )

        val bookViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_non_split_content",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.BOOK,
                useSplitHost = false,
                useShellChrome = false,
            ),
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW for non-split BOOK content crossing vertical hinge, got: $bookViolations",
            bookViolations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.detail.contains("Non-split BOOK content intersects vertical hinge")
            },
        )

        val tabletopViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp_non_split_content",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                useSplitHost = false,
                useShellChrome = false,
            ),
        )
        assertTrue(
            "Expected VERTICAL_CLIPPING for non-split TABLETOP content crossing horizontal hinge, got: $tabletopViolations",
            tabletopViolations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.detail.contains("Non-split TABLETOP content intersects horizontal hinge")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun collapsedBookAndTabletopFlagPrimaryPaneCrossingHingeAndImeOverflow() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}collapsed_primary_hinge_test"),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = 0.dp, y = 0.dp)
                        .size(width = 400.dp, height = 560.dp)
                        .testTag("non_world_split_primary_pane"),
                ) {
                    Text("Primary", modifier = Modifier.testTag("collapsed_primary_root"))
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .size(width = 600.dp, height = 48.dp)
                        .testTag("non_world_side_pane_toggle"),
                ) {
                    Text("Toggle")
                }
            }
        }
        composeRule.waitForIdle()

        val entry = CatalogScreenEntry(
            id = "collapsed_primary_hinge_test",
            displayName = "Collapsed Primary Hinge Test",
            tier = "core",
            composableName = "CollapsedPrimaryHingeTest",
            primaryRootTag = "collapsed_primary_root",
            splitDestination = NavDestination.CHAT,
            content = {},
        )

        val bookViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_book_600dp_collapsed_primary_hinge",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.BOOK,
                useSplitHost = true,
                useShellChrome = false,
                sidePaneVisible = false,
            ),
        )
        assertTrue(
            "Expected collapsed BOOK primary pane hinge intersection violation, got: $bookViolations",
            bookViolations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor == "tag='non_world_split_primary_pane'" &&
                    it.detail.contains("collapsed BOOK primary pane intersects hinge")
            },
        )

        val tabletopViolations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = entry,
            config = FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp_collapsed_primary_hinge_ime",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                useSplitHost = true,
                useShellChrome = false,
                sidePaneVisible = false,
                imeBottomDp = 280f,
            ),
        )
        assertTrue(
            "Expected collapsed TABLETOP primary pane hinge intersection violation, got: $tabletopViolations",
            tabletopViolations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor == "tag='non_world_split_primary_pane'" &&
                    it.detail.contains("collapsed TABLETOP primary pane intersects hinge")
            },
        )
        assertTrue(
            "Expected collapsed TABLETOP primary pane IME visible-height overflow violation, got: $tabletopViolations",
            tabletopViolations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor == "tag='non_world_split_primary_pane'" &&
                    it.detail.contains("overflows visible height")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun overlayHingeCheckInspectsUnframedSiblingAlongsideHingeSafePane() {
        composeRule.setContent {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("${OverlayRegistry.HOST_ROOT_TAG_PREFIX}sibling_overlay_hinge_test"),
            ) {
                // Framed hinge-safe pane stays cleanly on the left half [0..280]dp.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(width = 280.dp, height = 300.dp)
                        .testTag("hinge_safe_dialog_pane"),
                ) {
                    Text("Safe dialog pane")
                }
                // Unframed sibling overlay crosses the vertical hinge [288..312]dp.
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = 200.dp, height = 100.dp)
                        .testTag("unframed_sibling_overlay_card"),
                ) {
                    Text("Unframed sibling")
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "sibling_overlay_hinge_test",
            surfaceDisplayName = "Sibling Overlay Hinge Test",
            configName = "overlay_matrix_foldable_book_600dp",
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            useDialogRootIfPresent = true,
            postureKind = DevicePostureKind.BOOK,
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW for unframed sibling overlay alongside hinge_safe_dialog_pane, got: $violations",
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor == "tag='unframed_sibling_overlay_card'" &&
                    it.detail.contains("BOOK overlay surface intersects vertical hinge")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun collectSurfaceViolationsAppliesViewportOffsetsForIsPopupRootIntersectingHinge() {
        composeRule.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Popup(alignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(width = 200.dp, height = 160.dp)
                            .testTag("centered_popup_card"),
                    ) {
                        Text("Centered popup")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val popupRoot = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode()
        val density = composeRule.density.density
        val bookHingePx = CatalogScreenRegistry.buildPostureState(
            kind = DevicePostureKind.BOOK,
            viewportWidthPx = (600f * density).toInt(),
            viewportHeightPx = (900f * density).toInt(),
            hingeThicknessPx = (24f * density).toInt(),
        ).hingeBoundsPx
        val bookViolations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "popup_book_hinge_test",
            surfaceDisplayName = "Popup BOOK Hinge Test",
            configName = "overlay_matrix_foldable_book_600dp",
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            rootNode = popupRoot,
            postureKind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHingePx,
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW for centered IsPopup root crossing BOOK vertical hinge [288..312]dp with viewport offset [200..400]dp, got: $bookViolations",
            bookViolations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.detail.contains("BOOK overlay surface intersects vertical hinge") &&
                    it.detail.contains("bounds=[200.0..400.0]dp")
            },
        )

        val tabletopHingePx = CatalogScreenRegistry.buildPostureState(
            kind = DevicePostureKind.TABLETOP,
            viewportWidthPx = (600f * density).toInt(),
            viewportHeightPx = (900f * density).toInt(),
            hingeThicknessPx = (24f * density).toInt(),
        ).hingeBoundsPx
        val tabletopViolations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "popup_tabletop_hinge_test",
            surfaceDisplayName = "Popup TABLETOP Hinge Test",
            configName = "overlay_matrix_foldable_tabletop_600dp",
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            rootNode = popupRoot,
            postureKind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHingePx,
        )
        assertTrue(
            "Expected VERTICAL_CLIPPING for centered IsPopup root crossing TABLETOP horizontal hinge [438..462]dp with viewport offset [370..530]dp, got: $tabletopViolations",
            tabletopViolations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.detail.contains("TABLETOP overlay surface intersects horizontal hinge") &&
                    it.detail.contains("bounds=[370.0..530.0]dp")
            },
        )
    }
}
