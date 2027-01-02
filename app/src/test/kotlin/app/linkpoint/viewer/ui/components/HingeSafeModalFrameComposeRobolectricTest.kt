package app.linkpoint.viewer.ui.components

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.AutoReplaceSettingsDialogHost
import app.linkpoint.viewer.ui.AutoReplaceSettingsScreen
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.GridSplashPanel
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.NotecardReaderBottomSheet
import app.linkpoint.viewer.ui.NotificationCenterDrawer
import app.linkpoint.viewer.ui.OfflineDressingRoomSheet
import app.linkpoint.viewer.ui.OfflineHubAccountOption
import app.linkpoint.viewer.ui.SystemDialogSheetHost
import app.linkpoint.viewer.ui.WindowPostureState
import app.linkpoint.viewer.ui.WorldModalToolSheet
import app.linkpoint.viewer.ui.safeAreaChromePadding
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedBottomSheet] (`DEFAULT`,
 * `CONTENT_READER`, `CREATIVE_STUDIO`), [ThemedDialog], [ThemedAlertDialog],
 * [SystemDialogSheetHost], [NotecardReaderBottomSheet], [AppearanceBottomSheet], and
 * [WorldModalToolSheet] render zero pixels inside `hingeBoundsPx` in `BOOK` and `TABLETOP`
 * foldable postures while preserving state across live posture transitions.
 */
@RunWith(RobolectricTestRunner::class)
class HingeSafeModalFrameComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun assertDisjointFromHinge(
        label: String,
        boundsDp: DpRect,
        density: Density,
        hingeBoundsPx: HingeBoundsPx,
        postureKind: DevicePostureKind,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        val leftPx = with(density) { boundsDp.left.toPx() }
        val topPx = with(density) { boundsDp.top.toPx() }
        val rightPx = with(density) { boundsDp.right.toPx() }
        val bottomPx = with(density) { boundsDp.bottom.toPx() }

        assertTrue("$label must have positive width (got ${rightPx - leftPx}px)", rightPx > leftPx)
        assertTrue("$label must have positive height (got ${bottomPx - topPx}px)", bottomPx > topPx)

        val overlapsX = leftPx < hingeBoundsPx.right && rightPx > hingeBoundsPx.left
        val overlapsY = topPx < hingeBoundsPx.bottom && bottomPx > hingeBoundsPx.top
        assertTrue(
            "$label bounds [$leftPx, $topPx, $rightPx, $bottomPx] overlap hinge " +
                "[${hingeBoundsPx.left}, ${hingeBoundsPx.top}, ${hingeBoundsPx.right}, ${hingeBoundsPx.bottom}]",
            !(overlapsX && overlapsY),
        )

        when (postureKind) {
            DevicePostureKind.BOOK -> {
                if (layoutDirection == LayoutDirection.Rtl) {
                    assertTrue(
                        "$label in BOOK RTL must stay left of hinge (rightPx=$rightPx, hingeLeft=${hingeBoundsPx.left})",
                        rightPx <= hingeBoundsPx.left + 1f,
                    )
                } else {
                    assertTrue(
                        "$label in BOOK LTR must stay right of hinge (leftPx=$leftPx, hingeRight=${hingeBoundsPx.right})",
                        leftPx >= hingeBoundsPx.right - 1f,
                    )
                }
            }

            DevicePostureKind.TABLETOP -> {
                assertTrue(
                    "$label in TABLETOP must stay below hinge (topPx=$topPx, hingeBottom=${hingeBoundsPx.bottom})",
                    topPx >= hingeBoundsPx.bottom - 1f,
                )
            }

            DevicePostureKind.FLAT -> Unit
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedDialogAndAlertDialogAvoidVerticalHingeInBookPostureLtrAndRtl() {
        val hinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = hinge,
            isSeparating = true,
        )
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var showAlert by mutableStateOf(false)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (!showAlert) {
                        ThemedDialog(
                            title = "Book Posture Dialog",
                            onDismissRequest = {},
                            playTransitionSound = false,
                            modifier = Modifier.testTag("test_book_dialog"),
                        ) {
                            Text("Dialog body text")
                        }
                    } else {
                        ThemedAlertDialog(
                            onDismissRequest = {},
                            title = { Text("Book Alert") },
                            text = { Text("Alert body text") },
                            confirmButton = {
                                ThemedButton(onClick = {}) { Text("OK") }
                            },
                            playTransitionSound = false,
                            modifier = Modifier.testTag("test_book_alert"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrBounds = composeRule.onNodeWithTag("test_book_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedDialog LTR", ltrBounds, density, hinge, DevicePostureKind.BOOK, LayoutDirection.Ltr)

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlBounds = composeRule.onNodeWithTag("test_book_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedDialog RTL", rtlBounds, density, hinge, DevicePostureKind.BOOK, LayoutDirection.Rtl)

        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            showAlert = true
        }
        composeRule.waitForIdle()
        val alertBounds = composeRule.onNodeWithTag("test_book_alert").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedAlertDialog BOOK", alertBounds, density, hinge, DevicePostureKind.BOOK, LayoutDirection.Ltr)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun themedDialogAvoidsHorizontalHingeInTabletopAndPreservesStateAcrossPostureChanges() {
        val hinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = hinge,
            isSeparating = true,
        )
        var posture by mutableStateOf(WindowPostureState.FLAT)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedDialog(
                        title = "Stateful Dialog",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        modifier = Modifier.testTag("test_stateful_dialog"),
                    ) {
                        var count by rememberSaveable { mutableIntStateOf(0) }
                        ThemedButton(
                            onClick = { count++ },
                            modifier = Modifier.testTag("increment_dialog_state"),
                        ) {
                            Text("Count=$count")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("increment_dialog_state").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Count=1").assertIsDisplayed()

        // Fold into TABLETOP while dialog is open: state must survive and bounds must clear hinge
        composeRule.runOnUiThread { posture = tabletopPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Count=1").assertIsDisplayed()
        val tabletopBounds = composeRule.onNodeWithTag("test_stateful_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedDialog TABLETOP", tabletopBounds, density, hinge, DevicePostureKind.TABLETOP)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedBottomSheetArchetypesAvoidHingeInBookAndTabletopPostures() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = bookHinge,
                isSeparating = true,
            ),
        )
        var archetype by mutableStateOf(AdaptiveSheetArchetype.DEFAULT)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        title = "Adaptive Sheet",
                        onDismissRequest = {},
                        archetype = archetype,
                        playTransitionSound = false,
                    ) {
                        Text("Adaptive sheet content")
                    }
                }
            }
        }

        // BOOK + DEFAULT
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "ThemedBottomSheet DEFAULT BOOK",
            composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )

        // BOOK + CONTENT_READER
        composeRule.runOnUiThread { archetype = AdaptiveSheetArchetype.CONTENT_READER }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "ThemedBottomSheet CONTENT_READER BOOK",
            composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )

        // BOOK + CREATIVE_STUDIO (600..839dp renders as CENTERED_MODAL clamped to safe pane)
        composeRule.runOnUiThread { archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "ThemedBottomSheet CREATIVE_STUDIO BOOK",
            composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )

        // TABLETOP + DEFAULT
        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = tabletopHinge,
                isSeparating = true,
            )
            archetype = AdaptiveSheetArchetype.DEFAULT
        }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "ThemedBottomSheet DEFAULT TABLETOP",
            composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot(),
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )

        // TABLETOP + CONTENT_READER (440dp lower safe pane < 480dp -> falls back to BOTTOM_SHEET)
        composeRule.runOnUiThread { archetype = AdaptiveSheetArchetype.CONTENT_READER }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "ThemedBottomSheet CONTENT_READER TABLETOP",
            composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot(),
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun systemDialogSheetHostAnchorsInSafePaneInBookAndCapsHeightInTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val alert = NotificationRecord(
            id = "hinge-alert-1",
            kind = NotificationKind.SIMULATOR_ALERT,
            category = NotificationCategory.ALERTS,
            title = "Region Notice",
            body = "Simulator alert body verifying hinge-safe placement across postures.",
            timestampMs = 1_700_000_000_000L,
            status = NotificationStatus.UNREAD,
        )
        app.host.session.restoreClearedNotifications(listOf(alert))

        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = bookHinge,
                isSeparating = true,
            ),
        )
        lateinit var density: Density

        try {
            composeRule.setContent {
                density = LocalDensity.current
                CompositionLocalProvider(LocalWindowPosture provides posture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            SystemDialogSheetHost(
                                host = app.host,
                                modifier = Modifier.fillMaxSize(),
                                isZen = false,
                                renderPaymentModal = {},
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            assertDisjointFromHinge(
                "SystemDialogSheetHost BOOK",
                composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot(),
                density,
                bookHinge,
                DevicePostureKind.BOOK,
            )

            composeRule.runOnUiThread {
                posture = WindowPostureState(
                    kind = DevicePostureKind.TABLETOP,
                    hingeBoundsPx = tabletopHinge,
                    isSeparating = true,
                )
            }
            composeRule.waitForIdle()
            val tabletopBounds = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()
            assertDisjointFromHinge(
                "SystemDialogSheetHost TABLETOP",
                tabletopBounds,
                density,
                tabletopHinge,
                DevicePostureKind.TABLETOP,
            )
            val sheetHeightPx = with(density) { (tabletopBounds.bottom - tabletopBounds.top).toPx() }
            assertTrue(
                "SystemDialogSheetHost height ($sheetHeightPx px) must fit inside lower tabletop pane (440px)",
                sheetHeightPx <= 440f + 1f,
            )
        } finally {
            app.host.session.dismissNotification(alert.id)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun notecardAppearanceAndWorldModalToolSheetFitCleanlyIn600dpFoldableHalfPane() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 292, top = 0, right = 308, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        var mode by mutableIntStateOf(0)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    when (mode) {
                        0 -> NotecardReaderBottomSheet(
                            notecardKey = "note-fold",
                            title = "Foldable Notecard",
                            loading = false,
                            error = null,
                            body = "Readable notecard content inside trailing foldable half-pane.",
                            embeddedItems = emptyList(),
                            canEdit = false,
                            onDismiss = {},
                            onRetryLoad = {},
                            onEdit = {},
                            onTeleportSlurl = {},
                            onCopyItem = {},
                        )

                        1 -> AppearanceBottomSheet(
                            host = app.host,
                            onDismiss = {},
                        )

                        else -> WorldModalToolSheet(
                            onDismissRequest = {},
                            isToolsMenu = true,
                            paneTitleText = "World Tools",
                            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                            accentColor = Color.Cyan,
                            closeTestTag = "world_tools_close_button",
                            playTransitionSound = false,
                            headerFocusRequester = FocusRequester(),
                            modifier = Modifier.testTag("world_tools_drawer"),
                        ) {
                            Text("World Tool Entry")
                        }
                    }
                }
            }
        }

        // NotecardReaderBottomSheet (CONTENT_READER)
        composeRule.waitForIdle()
        val notecardBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("NotecardReaderBottomSheet 600dp BOOK", notecardBounds, density, bookHinge, DevicePostureKind.BOOK)

        // AppearanceBottomSheet (CREATIVE_STUDIO -> CENTERED_MODAL at 600dp)
        composeRule.runOnUiThread { mode = 1 }
        composeRule.waitForIdle()
        val appearanceBounds = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("AppearanceBottomSheet 600dp BOOK", appearanceBounds, density, bookHinge, DevicePostureKind.BOOK)

        // WorldModalToolSheet (WORLD_HUD_DRAWER -> TRAILING_SIDE_SHEET at 600dp)
        composeRule.runOnUiThread { mode = 2 }
        composeRule.waitForIdle()
        val toolSheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("WorldModalToolSheet 600dp BOOK", toolSheetBounds, density, bookHinge, DevicePostureKind.BOOK)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun accessibleModalOverlayHostAvoidsVerticalHingePreservesFlatAlignmentAndScrimDismissal() {
        val hinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = hinge,
            isSeparating = true,
        )
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var dismissCount by mutableIntStateOf(0)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Drawer Overlay",
                        onDismiss = { dismissCount++ },
                        scrimTestTag = "test_overlay_scrim",
                        playTransitionSound = false,
                    ) { _, _ ->
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .widthIn(max = 420.dp)
                                .fillMaxWidth(0.88f)
                                .testTag("test_overlay_panel"),
                        ) {
                            Text("Overlay drawer content")
                        }
                    }
                }
            }
        }

        // FLAT posture: CenterEnd-aligned drawer stays docked to the right window edge
        composeRule.waitForIdle()
        val flatBounds = composeRule.onNodeWithTag("test_overlay_panel").getUnclippedBoundsInRoot()
        val flatRightPx = with(density) { flatBounds.right.toPx() }
        val windowRightPx = with(density) { 720.dp.toPx() }
        assertTrue(
            "FLAT drawer must stay docked to right edge (rightPx=$flatRightPx, windowRightPx=$windowRightPx)",
            flatRightPx >= windowRightPx - 2f,
        )

        // BOOK LTR: panel stays right of hinge while scrim covers full window
        composeRule.runOnUiThread { posture = bookPosture }
        composeRule.waitForIdle()
        val ltrBounds = composeRule.onNodeWithTag("test_overlay_panel").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("AccessibleModalOverlayHost BOOK LTR", ltrBounds, density, hinge, DevicePostureKind.BOOK, LayoutDirection.Ltr)

        val scrimBounds = composeRule.onNodeWithTag("test_overlay_scrim").getUnclippedBoundsInRoot()
        assertTrue(
            "Scrim must span full window width",
            with(density) { scrimBounds.left.toPx() } <= 1f &&
                with(density) { scrimBounds.right.toPx() } >= windowRightPx - 2f,
        )

        // Tapping scrim in the leading half-pane dismisses the overlay
        val _ = composeRule.onNodeWithTag("test_overlay_scrim").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(x = 40f, y = centerY))
        }
        composeRule.waitForIdle()
        assertEquals("Backdrop scrim tap must invoke onDismiss", 1, dismissCount)

        // BOOK RTL: panel stays left of hinge
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val rtlBounds = composeRule.onNodeWithTag("test_overlay_panel").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("AccessibleModalOverlayHost BOOK RTL", rtlBounds, density, hinge, DevicePostureKind.BOOK, LayoutDirection.Rtl)
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun accessibleModalOverlayHostAvoidsHorizontalHingeInTabletopAndPreservesState() {
        val hinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = hinge,
            isSeparating = true,
        )
        var posture by mutableStateOf(WindowPostureState.FLAT)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Stateful Overlay",
                        onDismiss = {},
                        contentAlignment = Alignment.BottomCenter,
                        playTransitionSound = false,
                    ) { _, _ ->
                        var count by rememberSaveable { mutableIntStateOf(0) }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("test_stateful_overlay_panel"),
                        ) {
                            ThemedButton(
                                onClick = { count++ },
                                modifier = Modifier.testTag("increment_overlay_state"),
                            ) {
                                Text("OverlayCount=$count")
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("increment_overlay_state").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("OverlayCount=1").assertIsDisplayed()

        composeRule.runOnUiThread { posture = tabletopPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("OverlayCount=1").assertIsDisplayed()
        val tabletopBounds = composeRule.onNodeWithTag("test_stateful_overlay_panel").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("AccessibleModalOverlayHost TABLETOP", tabletopBounds, density, hinge, DevicePostureKind.TABLETOP)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedModalDialogAvoidsHingeByDefaultPreservesStateAndSupportsOptOut() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
        )
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var hingeSafe by mutableStateOf(true)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedModalDialog(
                        onDismissRequest = {},
                        paneTitle = "Hinge safe modal",
                        properties = DialogProperties(
                            usePlatformDefaultWidth = false,
                            decorFitsSystemWindows = false,
                        ),
                        playTransitionSound = false,
                        hingeSafe = hingeSafe,
                        paneTestTag = "themed_modal_hinge_pane",
                    ) { _ ->
                        var count by rememberSaveable { mutableIntStateOf(0) }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("test_modal_dialog_content"),
                        ) {
                            ThemedButton(
                                onClick = { count++ },
                                modifier = Modifier.testTag("increment_modal_state"),
                            ) {
                                Text("ModalCount=$count")
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("increment_modal_state").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("ModalCount=1").assertIsDisplayed()

        // BOOK LTR: state preserved and bounds clear vertical hinge
        composeRule.runOnUiThread { posture = bookPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("ModalCount=1").assertIsDisplayed()
        assertDisjointFromHinge(
            "ThemedModalDialog BOOK LTR",
            composeRule.onNodeWithTag("test_modal_dialog_content").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
            LayoutDirection.Ltr,
        )

        // BOOK RTL: bounds stay left of vertical hinge
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "ThemedModalDialog BOOK RTL",
            composeRule.onNodeWithTag("test_modal_dialog_content").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
            LayoutDirection.Rtl,
        )

        // TABLETOP: state preserved and bounds stay below horizontal hinge
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("ModalCount=1").assertIsDisplayed()
        assertDisjointFromHinge(
            "ThemedModalDialog TABLETOP",
            composeRule.onNodeWithTag("test_modal_dialog_content").getUnclippedBoundsInRoot(),
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )

        // Opt-out (hingeSafe = false): content is unconstrained and spans across hinge
        composeRule.runOnUiThread {
            posture = bookPosture
            hingeSafe = false
        }
        composeRule.waitForIdle()
        val optOutBounds = composeRule.onNodeWithTag("test_modal_dialog_content").getUnclippedBoundsInRoot()
        val optOutLeftPx = with(density) { optOutBounds.left.toPx() }
        val optOutRightPx = with(density) { optOutBounds.right.toPx() }
        assertTrue(
            "Opt-out ThemedModalDialog should span full width across hinge (left=$optOutLeftPx, right=$optOutRightPx)",
            optOutLeftPx < bookHinge.left && optOutRightPx > bookHinge.right,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun notificationCenterDrawerAndAutoReplaceModalAvoidHingeInBookAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = bookHinge,
                isSeparating = true,
            ),
        )
        var showAutoReplace by mutableStateOf(false)
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (!showAutoReplace) {
                        NotificationCenterDrawer(
                            host = app.host,
                            onDismiss = {},
                        )
                    } else {
                        ThemedModalDialog(
                            onDismissRequest = {},
                            paneTitle = "Auto-replace",
                            properties = DialogProperties(
                                usePlatformDefaultWidth = false,
                                decorFitsSystemWindows = false,
                            ),
                            playTransitionSound = false,
                        ) { dismiss ->
                            AutoReplaceSettingsScreen(
                                host = app.host,
                                onBack = dismiss,
                                modifier = Modifier.testTag("auto_replace_modal_surface"),
                            )
                        }
                    }
                }
            }
        }

        // NotificationCenterDrawer in BOOK
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "NotificationCenterDrawer BOOK",
            composeRule.onNodeWithTag("notification_center_drawer").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )

        // NotificationCenterDrawer in TABLETOP
        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = tabletopHinge,
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "NotificationCenterDrawer TABLETOP",
            composeRule.onNodeWithTag("notification_center_drawer").getUnclippedBoundsInRoot(),
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )

        // AutoReplaceSettingsScreen inside ThemedModalDialog in TABLETOP
        composeRule.runOnUiThread { showAutoReplace = true }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "AutoReplaceSettingsScreen TABLETOP",
            composeRule.onNodeWithTag("auto_replace_modal_surface").getUnclippedBoundsInRoot(),
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )

        // AutoReplaceSettingsScreen inside ThemedModalDialog in BOOK
        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = bookHinge,
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "AutoReplaceSettingsScreen BOOK",
            composeRule.onNodeWithTag("auto_replace_modal_surface").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun systemDialogSheetHostStaysClearOfHingeInInset600dpTabletopContainerAndRelocatesOnIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val alert = NotificationRecord(
            id = "hinge-inset-alert-1",
            kind = NotificationKind.SIMULATOR_ALERT,
            category = NotificationCategory.ALERTS,
            title = "Inset Region Notice",
            body = "Long simulator notice verifying container-local hinge clearance inside an inset scaffold body.",
            timestampMs = 1_700_000_000_000L,
            status = NotificationStatus.UNREAD,
        )
        app.host.session.restoreClearedNotifications(listOf(alert))

        val tabletopHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var hostView: View? = null

        try {
            composeRule.setContent {
                density = LocalDensity.current
                hostView = LocalView.current
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        // Mimic 600-719dp LinkpointNavChromeShell with top bar (64dp) and bottom nav bar (80dp)
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                SystemDialogSheetHost(
                                    host = app.host,
                                    modifier = Modifier.fillMaxSize(),
                                    isZen = false,
                                    renderPaymentModal = {},
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(80.dp),
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val closedBounds = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()
            assertDisjointFromHinge(
                "SystemDialogSheetHost inset TABLETOP (IME closed)",
                closedBounds,
                density,
                tabletopHinge,
                DevicePostureKind.TABLETOP,
            )

            val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
            val imeHeightPx = with(density) { 300.dp.roundToPx() }
            composeRule.runOnUiThread {
                val imeInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
            }
            composeRule.waitForIdle()

            val relocatedBounds = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()
            val relocatedTopPx = with(density) { relocatedBounds.top.toPx() }
            val relocatedBottomPx = with(density) { relocatedBounds.bottom.toPx() }
            val relocatedHeightDp = relocatedBounds.bottom - relocatedBounds.top
            assertTrue(
                "Relocated inset SystemDialogSheetHost must stay above hinge top (${tabletopHinge.top}, got bottom=$relocatedBottomPx)",
                relocatedBottomPx <= tabletopHinge.top + 1f,
            )
            assertTrue(
                "Relocated inset SystemDialogSheetHost must remain below top bar (got top=$relocatedTopPx)",
                relocatedTopPx >= with(density) { 64.dp.toPx() } - 1f,
            )
            assertTrue(
                "Relocated inset SystemDialogSheetHost must keep usable height (got $relocatedHeightDp)",
                relocatedHeightDp >= 120.dp,
            )
        } finally {
            app.host.session.dismissNotification(alert.id)
        }
    }

    @Test
    fun systemDialogSheetHostKeepsFullUpperPaneHeightOn720dpTabletopBelowHingeIme() {
        RuntimeEnvironment.setQualifiers("w600dp-h720dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tallBody = (1..36).joinToString(separator = "\n") { line ->
            "Simulator notice line $line: verifying full upper-pane height when IME sits below the hinge."
        }
        val alert = NotificationRecord(
            id = "hinge-720dp-tabletop-ime-alert",
            kind = NotificationKind.SIMULATOR_ALERT,
            category = NotificationCategory.ALERTS,
            title = "Tall Tabletop Notice",
            body = tallBody,
            timestampMs = 1_700_000_000_000L,
            status = NotificationStatus.UNREAD,
        )
        app.host.session.restoreClearedNotifications(listOf(alert))

        lateinit var density: Density
        var hostView: View? = null

        try {
            composeRule.setContent {
                density = LocalDensity.current
                hostView = LocalView.current
                val hingeTopPx = with(density) { 352.dp.roundToPx() }
                val hingeBottomPx = with(density) { 368.dp.roundToPx() }
                val hingeRightPx = with(density) { 600.dp.roundToPx() }
                val tabletopPosture = WindowPostureState(
                    kind = DevicePostureKind.TABLETOP,
                    hingeBoundsPx = HingeBoundsPx(
                        left = 0,
                        top = hingeTopPx,
                        right = hingeRightPx,
                        bottom = hingeBottomPx,
                    ),
                    isSeparating = true,
                )
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        SystemDialogSheetHost(
                            host = app.host,
                            modifier = Modifier.fillMaxSize(),
                            isZen = false,
                            renderPaymentModal = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
            val statusBarHeightPx = with(density) { 24.dp.roundToPx() }
            val imeHeightPx = with(density) { 340.dp.roundToPx() }
            composeRule.runOnUiThread {
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarHeightPx, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
            }
            composeRule.waitForIdle()

            val sheetBounds = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()
            val sheetHeightDp = sheetBounds.bottom - sheetBounds.top
            val bodyBounds = composeRule.onNodeWithTag("simulator_alert_sheet").getUnclippedBoundsInRoot()
            val bodyHeightDp = bodyBounds.bottom - bodyBounds.top

            assertTrue(
                "Relocated 720dp tabletop sheet must clear 24dp status bar (got top=${sheetBounds.top})",
                sheetBounds.top >= 24.dp - 1.dp,
            )
            assertTrue(
                "Relocated 720dp tabletop sheet must stay above 352dp hinge (got bottom=${sheetBounds.bottom})",
                sheetBounds.bottom <= 352.dp + 1.dp,
            )
            assertTrue(
                "Relocated 720dp tabletop body must not be compressed to 240dp by below-hinge IME (got bodyHeight=$bodyHeightDp, sheetHeight=$sheetHeightDp)",
                bodyHeightDp >= 270.dp,
            )
            assertTrue(
                "Relocated 720dp tabletop sheet must stay within 328dp usable upper pane (got sheetHeight=$sheetHeightDp)",
                sheetHeightDp <= 328.dp + 1.dp,
            )
        } finally {
            app.host.session.dismissNotification(alert.id)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun systemDialogSheetHostClears48dpStatusBarOn800dpEdgeToEdgeTabletopRelocation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val tallBody = (1..40).joinToString(separator = "\n") { line ->
            "Edge-to-edge alert line $line: verifying relocated sheet stops below 48dp status bar."
        }
        val alert = NotificationRecord(
            id = "hinge-800dp-edge-to-edge-top-inset-alert",
            kind = NotificationKind.SIMULATOR_ALERT,
            category = NotificationCategory.ALERTS,
            title = "Edge-to-Edge Tabletop Alert",
            body = tallBody,
            timestampMs = 1_700_000_000_000L,
            status = NotificationStatus.UNREAD,
        )
        app.host.session.restoreClearedNotifications(listOf(alert))

        lateinit var density: Density
        var hostView: View? = null

        try {
            composeRule.setContent {
                density = LocalDensity.current
                hostView = LocalView.current
                val hingeTopPx = with(density) { 390.dp.roundToPx() }
                val hingeBottomPx = with(density) { 410.dp.roundToPx() }
                val hingeRightPx = with(density) { 600.dp.roundToPx() }
                val tabletopPosture = WindowPostureState(
                    kind = DevicePostureKind.TABLETOP,
                    hingeBoundsPx = HingeBoundsPx(
                        left = 0,
                        top = hingeTopPx,
                        right = hingeRightPx,
                        bottom = hingeBottomPx,
                    ),
                    isSeparating = true,
                )
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        SystemDialogSheetHost(
                            host = app.host,
                            modifier = Modifier.fillMaxSize(),
                            isZen = false,
                            renderPaymentModal = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
            val statusBarHeightPx = with(density) { 48.dp.roundToPx() }
            val imeHeightPx = with(density) { 220.dp.roundToPx() }
            composeRule.runOnUiThread {
                val insets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarHeightPx, 0, 0))
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
            }
            composeRule.waitForIdle()

            val sheetBounds = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()
            val sheetHeightDp = sheetBounds.bottom - sheetBounds.top

            assertTrue(
                "Relocated 800dp edge-to-edge sheet must clear 48dp status bar (got top=${sheetBounds.top})",
                sheetBounds.top >= 48.dp - 1.dp,
            )
            assertTrue(
                "Relocated 800dp edge-to-edge sheet must stay above 390dp hinge (got bottom=${sheetBounds.bottom})",
                sheetBounds.bottom <= 390.dp + 1.dp,
            )
            assertTrue(
                "Relocated 800dp edge-to-edge sheet must stay within 342dp usable upper pane (got sheetHeight=$sheetHeightDp)",
                sheetHeightDp <= 342.dp + 1.dp,
            )
        } finally {
            app.host.session.dismissNotification(alert.id)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun themedDialogRelocatesAboveHingeOnImeAndPreservesTextAndFocus() {
        val tabletopHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var dialogView: View? = null
        val focusRequester = FocusRequester()
        var textFieldFocused by mutableStateOf(false)

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedDialog(
                        title = "Script Prompt",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        modifier = Modifier.testTag("test_ime_tabletop_dialog"),
                    ) {
                        dialogView = LocalView.current
                        var draft by rememberSaveable { mutableStateOf("") }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .focusRequester(focusRequester)
                                .onFocusChanged { textFieldFocused = it.isFocused }
                                .testTag("dialog_ime_text_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        // Initially sits in lower half-pane below horizontal hinge
        val initialBounds = composeRule.onNodeWithTag("test_ime_tabletop_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedDialog TABLETOP (IME closed)", initialBounds, density, tabletopHinge, DevicePostureKind.TABLETOP)

        // Focus text field and enter text
        composeRule.runOnUiThread { focusRequester.requestFocus() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_ime_text_input").performTextInput("llSay(0, \"hi\")")
        composeRule.waitForIdle()
        assertTrue("Text field should be focused before keyboard open", textFieldFocused)
        val _ = composeRule.onNodeWithTag("dialog_ime_text_input").assertTextContains("llSay(0, \"hi\")")

        // Open keyboard (280dp) -> relocates above hinge, preserves text & focus, keeps usable height
        val view = checkNotNull(dialogView) { "Expected dialog ComposeView to be attached" }
        val imeHeightPx = with(density) { 280.dp.roundToPx() }
        composeRule.runOnUiThread {
            val imeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
        }
        composeRule.waitForIdle()

        val relocatedBounds = composeRule.onNodeWithTag("test_ime_tabletop_dialog").getUnclippedBoundsInRoot()
        val relocatedBottomPx = with(density) { relocatedBounds.bottom.toPx() }
        val relocatedHeightDp = relocatedBounds.bottom - relocatedBounds.top
        assertTrue(
            "ThemedDialog must relocate above hinge top (${tabletopHinge.top}, got bottom=$relocatedBottomPx)",
            relocatedBottomPx <= tabletopHinge.top + 1f,
        )
        assertTrue(
            "Relocated ThemedDialog must retain usable height without double IME shrinking (got $relocatedHeightDp)",
            relocatedHeightDp >= 180.dp,
        )
        assertTrue("Text field must retain focus after tabletop IME relocation", textFieldFocused)
        val _ = composeRule.onNodeWithTag("dialog_ime_text_input").assertTextContains("llSay(0, \"hi\")")

        // Close keyboard -> returns to lower half-pane while preserving text and focus
        composeRule.runOnUiThread {
            val closedInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, closedInsets)
        }
        composeRule.waitForIdle()

        val returnedBounds = composeRule.onNodeWithTag("test_ime_tabletop_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedDialog TABLETOP (IME closed again)", returnedBounds, density, tabletopHinge, DevicePostureKind.TABLETOP)
        assertTrue("Text field must retain focus after closing keyboard", textFieldFocused)
        val _ = composeRule.onNodeWithTag("dialog_ime_text_input").assertTextContains("llSay(0, \"hi\")")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedBottomSheetRelocatesAboveHingeOnImeAndKeepsUsableHeight() {
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var sheetDialogView: View? = null

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        title = "Tabletop Input Sheet",
                        onDismissRequest = {},
                        archetype = AdaptiveSheetArchetype.DEFAULT,
                        playTransitionSound = false,
                    ) {
                        sheetDialogView = LocalView.current
                        var value by rememberSaveable { mutableStateOf("Initial draft") }
                        BasicTextField(
                            value = value,
                            onValueChange = { value = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .testTag("sheet_ime_text_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedBottomSheet TABLETOP (IME closed)", initialBounds, density, tabletopHinge, DevicePostureKind.TABLETOP)

        val view = checkNotNull(sheetDialogView) { "Expected bottom sheet dialog ComposeView to be attached" }
        val imeHeightPx = with(density) { 300.dp.roundToPx() }
        composeRule.runOnUiThread {
            val imeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
        }
        composeRule.waitForIdle()

        val relocatedBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        val relocatedBottomPx = with(density) { relocatedBounds.bottom.toPx() }
        val relocatedHeightDp = relocatedBounds.bottom - relocatedBounds.top
        assertTrue(
            "ThemedBottomSheet must relocate above hinge top (${tabletopHinge.top}, got bottom=$relocatedBottomPx)",
            relocatedBottomPx <= tabletopHinge.top + 1f,
        )
        assertTrue(
            "Relocated ThemedBottomSheet must retain usable height without double IME shrinking (got $relocatedHeightDp)",
            relocatedHeightDp >= 180.dp,
        )
        val _ = composeRule.onNodeWithTag("sheet_ime_text_input").assertTextContains("Initial draft")
    }

    private fun assertFullWindowScrim(
        label: String,
        scrimBoundsDp: DpRect,
        expectedWidthDp: Dp,
        expectedHeightDp: Dp,
    ) {
        assertTrue(
            "$label scrim left (${scrimBoundsDp.left}) must start at window leading edge",
            scrimBoundsDp.left <= 1.dp,
        )
        assertTrue(
            "$label scrim top (${scrimBoundsDp.top}) must start at window top edge",
            scrimBoundsDp.top <= 1.dp,
        )
        assertTrue(
            "$label scrim width (${scrimBoundsDp.width}) must cover full window ($expectedWidthDp)",
            scrimBoundsDp.width >= expectedWidthDp - 2.dp,
        )
        assertTrue(
            "$label scrim height (${scrimBoundsDp.height}) must cover full window ($expectedHeightDp)",
            scrimBoundsDp.height >= expectedHeightDp - 2.dp,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun accessibleModalOverlayHostRelocatesAboveHingeOnImeAndKeepsFullWindowScrim() {
        val tabletopHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var dialogView: View? = null
        var observedMetrics: HingeSafeModalPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Tabletop Drawer Overlay",
                        onDismiss = {},
                        overlayTestTag = "accessible_overlay_ime_root",
                        scrimTestTag = "accessible_overlay_ime_scrim",
                        playTransitionSound = false,
                    ) { _, _ ->
                        dialogView = LocalView.current
                        observedMetrics = LocalHingeSafeModalPaneMetrics.current
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .widthIn(max = 420.dp)
                                .fillMaxWidth(0.88f)
                                .testTag("accessible_overlay_ime_panel"),
                        ) {
                            var query by rememberSaveable { mutableStateOf("Search places") }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(120.dp)
                                    .testTag("accessible_overlay_ime_input"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialBounds = composeRule.onNodeWithTag("accessible_overlay_ime_panel").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "AccessibleModalOverlayHost TABLETOP (IME closed)",
            initialBounds,
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )
        assertFullWindowScrim(
            "AccessibleModalOverlayHost TABLETOP (IME closed)",
            composeRule.onNodeWithTag("accessible_overlay_ime_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 600.dp,
            expectedHeightDp = 800.dp,
        )

        val view = checkNotNull(dialogView) { "Expected AccessibleModalOverlayHost dialog ComposeView to be attached" }
        val imeHeightPx = with(density) { 280.dp.roundToPx() }
        composeRule.runOnUiThread {
            val imeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
        }
        composeRule.waitForIdle()

        val relocatedBounds = composeRule.onNodeWithTag("accessible_overlay_ime_panel").getUnclippedBoundsInRoot()
        val relocatedBottomPx = with(density) { relocatedBounds.bottom.toPx() }
        val relocatedHeightDp = relocatedBounds.height
        assertTrue(
            "AccessibleModalOverlayHost panel must relocate above hinge top (${tabletopHinge.top}, got bottom=$relocatedBottomPx)",
            relocatedBottomPx <= tabletopHinge.top + 1f,
        )
        assertTrue(
            "Relocated AccessibleModalOverlayHost panel must retain usable height (got $relocatedHeightDp)",
            relocatedHeightDp >= 180.dp,
        )
        assertTrue(
            "LocalHingeSafeModalPaneMetrics should report relocation above hinge",
            observedMetrics?.isRelocatedAboveHinge == true,
        )
        assertFullWindowScrim(
            "AccessibleModalOverlayHost TABLETOP (IME open)",
            composeRule.onNodeWithTag("accessible_overlay_ime_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 600.dp,
            expectedHeightDp = 800.dp,
        )
        val _ = composeRule.onNodeWithTag("accessible_overlay_ime_input").assertTextContains("Search places")

        composeRule.runOnUiThread {
            val closedInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, closedInsets)
        }
        composeRule.waitForIdle()

        val returnedBounds = composeRule.onNodeWithTag("accessible_overlay_ime_panel").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "AccessibleModalOverlayHost TABLETOP (IME closed again)",
            returnedBounds,
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )
        assertFalse(
            "LocalHingeSafeModalPaneMetrics should clear relocation flag once IME closes",
            observedMetrics?.isRelocatedAboveHinge == true,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun autoReplaceSettingsDialogHostAvoidsHingeWithFullWindowScrimInBookAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = bookHinge,
                isSeparating = true,
            ),
        )
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    AutoReplaceSettingsDialogHost(
                        host = app.host,
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val bookSurfaceBounds = composeRule.onNodeWithTag("auto_replace_settings_modal_frame").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "AutoReplaceSettingsDialogHost BOOK",
            bookSurfaceBounds,
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )
        val bookPaneBounds = composeRule.onNodeWithTag("hinge_safe_auto_replace_settings_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "AutoReplaceSettingsDialogHost BOOK pane must stay constrained to trailing half-pane (width=${bookPaneBounds.width})",
            bookPaneBounds.width <= 360.dp,
        )
        assertFullWindowScrim(
            "AutoReplaceSettingsDialogHost BOOK",
            composeRule.onNodeWithTag("auto_replace_settings_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 720.dp,
            expectedHeightDp = 900.dp,
        )

        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = tabletopHinge,
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val tabletopSurfaceBounds = composeRule.onNodeWithTag("auto_replace_settings_modal_frame").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "AutoReplaceSettingsDialogHost TABLETOP",
            tabletopSurfaceBounds,
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )
        val tabletopPaneBounds = composeRule.onNodeWithTag("hinge_safe_auto_replace_settings_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "AutoReplaceSettingsDialogHost TABLETOP pane must stay constrained to lower half-pane (height=${tabletopPaneBounds.height})",
            tabletopPaneBounds.height <= 450.dp,
        )
        assertFullWindowScrim(
            "AutoReplaceSettingsDialogHost TABLETOP",
            composeRule.onNodeWithTag("auto_replace_settings_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 720.dp,
            expectedHeightDp = 900.dp,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun offlineDressingRoomSheetAvoidsHingeWithFullWindowScrimInBookAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val account = OfflineHubAccountOption(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Test Resident",
            canonicalScope = "agni:test resident",
            legacyAccountKey = "test resident",
        )
        val entry = OfflineOutfitEntry(
            folderId = UUID.fromString("00000000-0000-0000-0000-000000000042"),
            name = "Evening Gala",
            itemCount = 4,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = false,
        )
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = bookHinge,
                isSeparating = true,
            ),
        )
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    OfflineDressingRoomSheet(
                        host = app.host,
                        account = account,
                        entry = entry,
                        fallbackTitle = "Evening Gala",
                        isQueuedForNextLogin = false,
                        onQueueForNextLogin = {},
                        onThumbnailSaved = {},
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val bookSurfaceBounds = composeRule.onNodeWithTag("offline_dressing_room_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "OfflineDressingRoomSheet BOOK",
            bookSurfaceBounds,
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )
        val bookPaneBounds = composeRule.onNodeWithTag("hinge_safe_offline_dressing_room_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "OfflineDressingRoomSheet BOOK pane must stay constrained to trailing half-pane (width=${bookPaneBounds.width})",
            bookPaneBounds.width <= 360.dp,
        )
        assertFullWindowScrim(
            "OfflineDressingRoomSheet BOOK",
            composeRule.onNodeWithTag("offline_dressing_room_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 720.dp,
            expectedHeightDp = 900.dp,
        )

        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = tabletopHinge,
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val tabletopSurfaceBounds = composeRule.onNodeWithTag("offline_dressing_room_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "OfflineDressingRoomSheet TABLETOP",
            tabletopSurfaceBounds,
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )
        val tabletopPaneBounds = composeRule.onNodeWithTag("hinge_safe_offline_dressing_room_pane").getUnclippedBoundsInRoot()
        assertTrue(
            "OfflineDressingRoomSheet TABLETOP pane must stay constrained to lower half-pane (height=${tabletopPaneBounds.height})",
            tabletopPaneBounds.height <= 450.dp,
        )
        assertFullWindowScrim(
            "OfflineDressingRoomSheet TABLETOP",
            composeRule.onNodeWithTag("offline_dressing_room_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 720.dp,
            expectedHeightDp = 900.dp,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun gridSplashWebDialogAvoidsHingeWithFullWindowScrimInBookAndTabletop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = bookHinge,
                isSeparating = true,
            ),
        )
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    GridSplashPanel(
                        host = app.host,
                        grid = Grid.AGNI,
                        selectedDestination = null,
                        onSelectDestination = {},
                        onClearDestination = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("grid_splash_open_button").performClick()
        composeRule.waitForIdle()

        val bookDialogBounds = composeRule.onNodeWithTag("grid_splash_web_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "GridSplashPanel web dialog BOOK",
            bookDialogBounds,
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )
        assertTrue(
            "GridSplashPanel web dialog BOOK width must clamp to constrained half-pane (width=${bookDialogBounds.width})",
            bookDialogBounds.width <= 350.dp,
        )
        assertFullWindowScrim(
            "GridSplashPanel web dialog BOOK",
            composeRule.onNodeWithTag("grid_splash_web_dialog_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 720.dp,
            expectedHeightDp = 900.dp,
        )

        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = tabletopHinge,
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()

        val tabletopDialogBounds = composeRule.onNodeWithTag("grid_splash_web_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "GridSplashPanel web dialog TABLETOP",
            tabletopDialogBounds,
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )
        assertTrue(
            "GridSplashPanel web dialog TABLETOP height must clamp to constrained lower half-pane (height=${tabletopDialogBounds.height})",
            tabletopDialogBounds.height <= 440.dp,
        )
        assertFullWindowScrim(
            "GridSplashPanel web dialog TABLETOP",
            composeRule.onNodeWithTag("grid_splash_web_dialog_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 720.dp,
            expectedHeightDp = 900.dp,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedModalDialogDefaultPropertiesClearsVerticalHingeInBookPosture() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        lateinit var density: Density

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedModalDialog(
                        onDismissRequest = {},
                        paneTitle = "Default properties modal",
                        playTransitionSound = false,
                    ) { _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("default_props_modal_content"),
                        ) {
                            Text("Default properties body")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag("default_props_modal_content").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "ThemedModalDialog default properties BOOK",
            bounds,
            density,
            bookHinge,
            DevicePostureKind.BOOK,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun nestedHingeSafeModalFrameReusesAncestorMetricsWithoutDoubleOffsetInBookAndTabletop() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = bookHinge,
                isSeparating = true,
            ),
        )
        lateinit var density: Density
        var outerMetrics: HingeSafeModalPaneMetrics? = null
        var innerMetrics: HingeSafeModalPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    HingeSafeModalFrame(
                        paneContentAlignment = Alignment.Center,
                        fillWindowWhenUnconstrained = true,
                        scrimColor = Color.Black.copy(alpha = 0.5f),
                        scrimTestTag = "outer_nested_guard_scrim",
                        paneTestTag = "outer_nested_guard_pane",
                    ) { outer ->
                        outerMetrics = outer
                        HingeSafeModalFrame(
                            paneContentAlignment = Alignment.Center,
                            fillWindowWhenUnconstrained = false,
                            scrimColor = Color.Red.copy(alpha = 0.5f),
                            onScrimClick = {},
                            paneTestTag = "inner_nested_guard_pane",
                        ) { inner ->
                            innerMetrics = inner
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("nested_guard_content"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val bookOuter = checkNotNull(outerMetrics)
        val bookInner = checkNotNull(innerMetrics)
        assertNotNull(bookOuter)
        assertTrue("Inner HingeSafeModalFrame must preserve isConstrained == true in BOOK", bookInner.isConstrained)
        assertEquals(bookOuter.paneWidthDp, bookInner.paneWidthDp)
        assertEquals(bookOuter.paneHeightDp, bookInner.paneHeightDp)
        val bookOuterPaneBounds = composeRule.onNodeWithTag("outer_nested_guard_pane").getUnclippedBoundsInRoot()
        val bookNestedBounds = composeRule.onNodeWithTag("nested_guard_content").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("Nested HingeSafeModalFrame BOOK", bookNestedBounds, density, bookHinge, DevicePostureKind.BOOK)
        assertTrue(
            "Nested frame must not double-offset in BOOK (outerLeft=${bookOuterPaneBounds.left}, innerLeft=${bookNestedBounds.left})",
            kotlin.math.abs((bookNestedBounds.left - bookOuterPaneBounds.left).value) <= 1f,
        )
        assertFullWindowScrim(
            "Nested HingeSafeModalFrame BOOK",
            composeRule.onNodeWithTag("outer_nested_guard_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 720.dp,
            expectedHeightDp = 900.dp,
        )

        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = tabletopHinge,
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val tabletopOuter = checkNotNull(outerMetrics)
        val tabletopInner = checkNotNull(innerMetrics)
        assertTrue("Inner HingeSafeModalFrame must preserve isConstrained == true in TABLETOP", tabletopInner.isConstrained)
        assertEquals(tabletopOuter.paneWidthDp, tabletopInner.paneWidthDp)
        assertEquals(tabletopOuter.paneHeightDp, tabletopInner.paneHeightDp)
        val tabletopOuterPaneBounds = composeRule.onNodeWithTag("outer_nested_guard_pane").getUnclippedBoundsInRoot()
        val tabletopNestedBounds = composeRule.onNodeWithTag("nested_guard_content").getUnclippedBoundsInRoot()
        assertDisjointFromHinge(
            "Nested HingeSafeModalFrame TABLETOP",
            tabletopNestedBounds,
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )
        assertTrue(
            "Nested frame must not double-offset in TABLETOP (outerTop=${tabletopOuterPaneBounds.top}, innerTop=${tabletopNestedBounds.top})",
            kotlin.math.abs((tabletopNestedBounds.top - tabletopOuterPaneBounds.top).value) <= 1f,
        )
        assertFullWindowScrim(
            "Nested HingeSafeModalFrame TABLETOP",
            composeRule.onNodeWithTag("outer_nested_guard_scrim").getUnclippedBoundsInRoot(),
            expectedWidthDp = 720.dp,
            expectedHeightDp = 900.dp,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun systemDialogSheetHostStaysClearOfVerticalHingeInBookPostureOnIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val alert = NotificationRecord(
            id = "hinge-book-ime-alert-1",
            kind = NotificationKind.SIMULATOR_ALERT,
            category = NotificationCategory.ALERTS,
            title = "Book Posture Region Notice",
            body = "Simulator notice verifying vertical hinge clearance in BOOK posture when the soft keyboard opens.",
            timestampMs = 1_700_000_000_000L,
            status = NotificationStatus.UNREAD,
        )
        app.host.session.restoreClearedNotifications(listOf(alert))

        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var hostView: View? = null

        try {
            composeRule.setContent {
                density = LocalDensity.current
                hostView = LocalView.current
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(64.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                SystemDialogSheetHost(
                                    host = app.host,
                                    modifier = Modifier.fillMaxSize(),
                                    isZen = false,
                                    renderPaymentModal = {},
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(80.dp),
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            val closedBounds = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()
            assertDisjointFromHinge(
                "SystemDialogSheetHost BOOK (IME closed)",
                closedBounds,
                density,
                bookHinge,
                DevicePostureKind.BOOK,
            )

            val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
            val imeHeightPx = with(density) { 300.dp.roundToPx() }
            composeRule.runOnUiThread {
                val imeInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                    .build()
                val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
            }
            composeRule.waitForIdle()

            val imeBounds = composeRule.onNodeWithTag("system_dialog_sheet_host").getUnclippedBoundsInRoot()
            assertDisjointFromHinge(
                "SystemDialogSheetHost BOOK (IME open)",
                imeBounds,
                density,
                bookHinge,
                DevicePostureKind.BOOK,
            )
            val imeHeightDp = imeBounds.bottom - imeBounds.top
            assertTrue(
                "SystemDialogSheetHost in BOOK posture must retain usable height with IME open (got $imeHeightDp)",
                imeHeightDp >= 120.dp,
            )
        } finally {
            app.host.session.dismissNotification(alert.id)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedDialogStaysClearOfVerticalHingeInBookPostureOnImeAndPreservesTextAndFocus() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var dialogView: View? = null
        val focusRequester = FocusRequester()
        var textFieldFocused by mutableStateOf(false)

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedDialog(
                        title = "Book Script Prompt",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        modifier = Modifier.testTag("test_ime_book_dialog"),
                    ) {
                        dialogView = LocalView.current
                        var draft by rememberSaveable { mutableStateOf("") }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .focusRequester(focusRequester)
                                .onFocusChanged { textFieldFocused = it.isFocused }
                                .testTag("dialog_book_ime_text_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialBounds = composeRule.onNodeWithTag("test_ime_book_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedDialog BOOK (IME closed)", initialBounds, density, bookHinge, DevicePostureKind.BOOK)

        composeRule.runOnUiThread { focusRequester.requestFocus() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("dialog_book_ime_text_input").performTextInput("llWhisper(0, \"book\")")
        composeRule.waitForIdle()
        assertTrue("Text field should be focused before keyboard open", textFieldFocused)
        val _ = composeRule.onNodeWithTag("dialog_book_ime_text_input").assertTextContains("llWhisper(0, \"book\")")

        val view = checkNotNull(dialogView) { "Expected dialog ComposeView to be attached" }
        val imeHeightPx = with(density) { 280.dp.roundToPx() }
        composeRule.runOnUiThread {
            val imeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
        }
        composeRule.waitForIdle()

        val imeBounds = composeRule.onNodeWithTag("test_ime_book_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedDialog BOOK (IME open)", imeBounds, density, bookHinge, DevicePostureKind.BOOK)
        val imeHeightDp = imeBounds.bottom - imeBounds.top
        assertTrue(
            "ThemedDialog in BOOK posture must retain usable height with IME open (got $imeHeightDp)",
            imeHeightDp >= 180.dp,
        )
        assertTrue("Text field must retain focus after BOOK IME open", textFieldFocused)
        val _ = composeRule.onNodeWithTag("dialog_book_ime_text_input").assertTextContains("llWhisper(0, \"book\")")

        composeRule.runOnUiThread {
            val closedInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, closedInsets)
        }
        composeRule.waitForIdle()

        val returnedBounds = composeRule.onNodeWithTag("test_ime_book_dialog").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedDialog BOOK (IME closed again)", returnedBounds, density, bookHinge, DevicePostureKind.BOOK)
        assertTrue("Text field must retain focus after closing keyboard", textFieldFocused)
        val _ = composeRule.onNodeWithTag("dialog_book_ime_text_input").assertTextContains("llWhisper(0, \"book\")")
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedBottomSheetStaysClearOfVerticalHingeInBookPostureOnImeAndKeepsUsableHeight() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var sheetDialogView: View? = null

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        title = "Book Input Sheet",
                        onDismissRequest = {},
                        archetype = AdaptiveSheetArchetype.DEFAULT,
                        playTransitionSound = false,
                    ) {
                        sheetDialogView = LocalView.current
                        var value by rememberSaveable { mutableStateOf("Book draft") }
                        BasicTextField(
                            value = value,
                            onValueChange = { value = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .testTag("sheet_book_ime_text_input"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedBottomSheet BOOK (IME closed)", initialBounds, density, bookHinge, DevicePostureKind.BOOK)

        val view = checkNotNull(sheetDialogView) { "Expected bottom sheet dialog ComposeView to be attached" }
        val imeHeightPx = with(density) { 300.dp.roundToPx() }
        composeRule.runOnUiThread {
            val imeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, imeInsets)
        }
        composeRule.waitForIdle()

        val imeBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("ThemedBottomSheet BOOK (IME open)", imeBounds, density, bookHinge, DevicePostureKind.BOOK)
        val imeHeightDp = imeBounds.bottom - imeBounds.top
        assertTrue(
            "ThemedBottomSheet in BOOK posture must retain usable height with IME open (got $imeHeightDp)",
            imeHeightDp >= 180.dp,
        )
        val _ = composeRule.onNodeWithTag("sheet_book_ime_text_input").assertTextContains("Book draft")
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun tabletopLowerPaneConsumesHingeFacingTopInsetsWhilePreservingOuterEdges() {
        val tabletopHinge = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeModalPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                HingeSafeModalFrame(
                    fillWindowWhenUnconstrained = true,
                    paneTestTag = "tabletop_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("tabletop_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 48.dp.roundToPx() }
        val navBottomPx = with(density) { 36.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 16.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val metrics = checkNotNull(observedMetrics)
        assertTrue("Tabletop lower pane must report consumedTopInsetPx > 0", metrics.consumedTopInsetPx > 0)
        assertEquals(0, metrics.consumedLeftInsetPx)
        assertEquals(0, metrics.consumedRightInsetPx)
        assertEquals(0, metrics.consumedBottomInsetPx)

        val paneBounds = composeRule.onNodeWithTag("tabletop_inset_pane").getUnclippedBoundsInRoot()
        val childBounds = composeRule.onNodeWithTag("tabletop_inset_child").getUnclippedBoundsInRoot()

        assertEquals(
            "Hinge-facing top inset must be consumed in TABLETOP lower pane",
            with(density) { paneBounds.top.toPx() },
            with(density) { childBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer bottom navigation bar inset must be preserved in TABLETOP lower pane",
            with(density) { paneBounds.bottom.toPx() } - navBottomPx,
            with(density) { childBounds.bottom.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer left cutout inset must be preserved in TABLETOP lower pane",
            with(density) { paneBounds.left.toPx() } + cutoutLeftPx,
            with(density) { childBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer right cutout inset must be preserved in TABLETOP lower pane",
            with(density) { paneBounds.right.toPx() } - cutoutRightPx,
            with(density) { childBounds.right.toPx() },
            1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun bookLtrTrailingPaneConsumesPhysicalLeftHingeInsetsWhilePreservingOuterEdges() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeModalPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                HingeSafeModalFrame(
                    fillWindowWhenUnconstrained = true,
                    paneTestTag = "book_ltr_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("book_ltr_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 32.dp.roundToPx() }
        val navBottomPx = with(density) { 24.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 28.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val metrics = checkNotNull(observedMetrics)
        assertTrue("BOOK LTR trailing pane must report consumedLeftInsetPx > 0", metrics.consumedLeftInsetPx > 0)
        assertEquals(0, metrics.consumedTopInsetPx)
        assertEquals(0, metrics.consumedRightInsetPx)
        assertEquals(0, metrics.consumedBottomInsetPx)

        val paneBounds = composeRule.onNodeWithTag("book_ltr_inset_pane").getUnclippedBoundsInRoot()
        val childBounds = composeRule.onNodeWithTag("book_ltr_inset_child").getUnclippedBoundsInRoot()

        assertEquals(
            "Hinge-facing physical left inset must be consumed in BOOK LTR",
            with(density) { paneBounds.left.toPx() },
            with(density) { childBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer physical right cutout inset must be preserved in BOOK LTR",
            with(density) { paneBounds.right.toPx() } - cutoutRightPx,
            with(density) { childBounds.right.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer top status bar inset must be preserved in BOOK LTR",
            with(density) { paneBounds.top.toPx() } + statusTopPx,
            with(density) { childBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer bottom navigation bar inset must be preserved in BOOK LTR",
            with(density) { paneBounds.bottom.toPx() } - navBottomPx,
            with(density) { childBounds.bottom.toPx() },
            1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun bookRtlTrailingPaneConsumesPhysicalRightHingeInsetsWhilePreservingOuterEdges() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeModalPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                HingeSafeModalFrame(
                    fillWindowWhenUnconstrained = true,
                    paneTestTag = "book_rtl_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("book_rtl_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 32.dp.roundToPx() }
        val navBottomPx = with(density) { 24.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 28.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val metrics = checkNotNull(observedMetrics)
        assertTrue("BOOK RTL trailing pane must report consumedRightInsetPx > 0", metrics.consumedRightInsetPx > 0)
        assertEquals(0, metrics.consumedLeftInsetPx)
        assertEquals(0, metrics.consumedTopInsetPx)
        assertEquals(0, metrics.consumedBottomInsetPx)

        val paneBounds = composeRule.onNodeWithTag("book_rtl_inset_pane").getUnclippedBoundsInRoot()
        val childBounds = composeRule.onNodeWithTag("book_rtl_inset_child").getUnclippedBoundsInRoot()

        assertEquals(
            "Hinge-facing physical right inset must be consumed in BOOK RTL",
            with(density) { paneBounds.right.toPx() },
            with(density) { childBounds.right.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer physical left cutout inset must be preserved in BOOK RTL",
            with(density) { paneBounds.left.toPx() } + cutoutLeftPx,
            with(density) { childBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer top status bar inset must be preserved in BOOK RTL",
            with(density) { paneBounds.top.toPx() } + statusTopPx,
            with(density) { childBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            "Outer bottom navigation bar inset must be preserved in BOOK RTL",
            with(density) { paneBounds.bottom.toPx() } - navBottomPx,
            with(density) { childBounds.bottom.toPx() },
            1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun flatPosturePreservesAllFourSafeAreaChromeInsets() {
        lateinit var density: Density
        var hostView: View? = null
        var observedMetrics: HingeSafeModalPaneMetrics? = null

        composeRule.setContent {
            density = LocalDensity.current
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                HingeSafeModalFrame(
                    fillWindowWhenUnconstrained = true,
                    paneTestTag = "flat_inset_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeAreaChromePadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("flat_inset_child"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val view = checkNotNull(hostView) { "Expected host ComposeView to be attached" }
        val statusTopPx = with(density) { 48.dp.roundToPx() }
        val navBottomPx = with(density) { 36.dp.roundToPx() }
        val cutoutLeftPx = with(density) { 16.dp.roundToPx() }
        val cutoutRightPx = with(density) { 20.dp.roundToPx() }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottomPx))
                .setInsets(
                    WindowInsetsCompat.Type.displayCutout(),
                    Insets.of(cutoutLeftPx, statusTopPx, cutoutRightPx, 0),
                )
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val metrics = checkNotNull(observedMetrics)
        assertFalse(metrics.hasConsumedInsets)
        assertEquals(0, metrics.consumedLeftInsetPx)
        assertEquals(0, metrics.consumedTopInsetPx)
        assertEquals(0, metrics.consumedRightInsetPx)
        assertEquals(0, metrics.consumedBottomInsetPx)

        val paneBounds = composeRule.onNodeWithTag("flat_inset_pane").getUnclippedBoundsInRoot()
        val childBounds = composeRule.onNodeWithTag("flat_inset_child").getUnclippedBoundsInRoot()

        assertEquals(
            with(density) { paneBounds.left.toPx() } + cutoutLeftPx,
            with(density) { childBounds.left.toPx() },
            1.5f,
        )
        assertEquals(
            with(density) { paneBounds.top.toPx() } + statusTopPx,
            with(density) { childBounds.top.toPx() },
            1.5f,
        )
        assertEquals(
            with(density) { paneBounds.right.toPx() } - cutoutRightPx,
            with(density) { childBounds.right.toPx() },
            1.5f,
        )
        assertEquals(
            with(density) { paneBounds.bottom.toPx() } - navBottomPx,
            with(density) { childBounds.bottom.toPx() },
            1.5f,
        )
    }

    private class DynamicWindowInfo(
        override val containerSize: IntSize,
    ) : WindowInfo {
        override val isWindowFocused: Boolean = true
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedBottomSheetPreservesStateDraftAndScrollAcrossLivePostureTransitions() {
        val bookHinge = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900)
        val tabletopHinge = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopHinge,
            isSeparating = true,
        )
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var density: Density
        var observedScrollOffset = -1

        composeRule.setContent {
            density = LocalDensity.current
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        title = "Persona Editor",
                        onDismissRequest = {},
                        archetype = AdaptiveSheetArchetype.DEFAULT,
                        scrollableBody = false,
                        playTransitionSound = false,
                    ) {
                        var count by remember { mutableIntStateOf(0) }
                        var draft by remember { mutableStateOf("") }
                        val listScrollState = rememberScrollState()
                        val scope = rememberCoroutineScope()
                        observedScrollOffset = listScrollState.value

                        ThemedButton(
                            onClick = { count++ },
                            modifier = Modifier.testTag("sheet_increment_state"),
                        ) {
                            Text("SheetCount=$count")
                        }
                        ThemedButton(
                            onClick = {
                                val _ = scope.launch { listScrollState.scrollTo(120) }
                            },
                            modifier = Modifier.testTag("sheet_scroll_down"),
                        ) {
                            Text("ScrollDown")
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("sheet_posture_draft_input"),
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .verticalScroll(listScrollState)
                                .testTag("sheet_posture_scroll_list"),
                        ) {
                            repeat(20) { index ->
                                Text(
                                    text = "Persona Field $index",
                                    modifier = Modifier.height(36.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // FLAT (Material 3 ModalBottomSheet): mutate non-saveable remember counter, draft, and scroll offset
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sheet_increment_state").performClick()
        val _ = composeRule.onNodeWithTag("sheet_scroll_down").performClick()
        composeRule.onNodeWithTag("sheet_posture_draft_input").performTextInput("Unsaved persona")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("SheetCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sheet_posture_draft_input").assertTextContains("Unsaved persona")
        assertEquals("Initial scroll offset should be 120", 120, observedScrollOffset)

        // FLAT -> BOOK LTR (ModalBottomSheet -> hinge-safe ThemedModalDialog)
        composeRule.runOnUiThread { posture = bookPosture }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("SheetCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sheet_posture_draft_input").assertTextContains("Unsaved persona")
        assertEquals("Scroll offset must survive FLAT -> BOOK LTR", 120, observedScrollOffset)
        assertDisjointFromHinge(
            "ThemedBottomSheet BOOK LTR",
            composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
            LayoutDirection.Ltr,
        )

        // BOOK LTR -> BOOK RTL
        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("SheetCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sheet_posture_draft_input").assertTextContains("Unsaved persona")
        assertEquals("Scroll offset must survive BOOK LTR -> BOOK RTL", 120, observedScrollOffset)
        assertDisjointFromHinge(
            "ThemedBottomSheet BOOK RTL",
            composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot(),
            density,
            bookHinge,
            DevicePostureKind.BOOK,
            LayoutDirection.Rtl,
        )

        // BOOK RTL -> TABLETOP
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            posture = tabletopPosture
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("SheetCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sheet_posture_draft_input").assertTextContains("Unsaved persona")
        assertEquals("Scroll offset must survive BOOK -> TABLETOP", 120, observedScrollOffset)
        assertDisjointFromHinge(
            "ThemedBottomSheet TABLETOP",
            composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot(),
            density,
            tabletopHinge,
            DevicePostureKind.TABLETOP,
        )

        // TABLETOP -> FLAT (hinge-safe ThemedModalDialog -> Material 3 ModalBottomSheet)
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("SheetCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sheet_posture_draft_input").assertTextContains("Unsaved persona")
        assertEquals("Scroll offset must survive TABLETOP -> FLAT", 120, observedScrollOffset)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedBottomSheetPreservesStateDraftAndScrollAcrossWidthAndCompactHeightBreakpoints() {
        var windowSizeDp by mutableStateOf(500.dp to 800.dp)
        var observedScrollOffset = -1

        composeRule.setContent {
            val density = LocalDensity.current
            val containerSizePx = with(density) {
                IntSize(
                    width = windowSizeDp.first.roundToPx(),
                    height = windowSizeDp.second.roundToPx(),
                )
            }
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalWindowInfo provides DynamicWindowInfo(containerSizePx),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        title = "Adaptive Reader",
                        onDismissRequest = {},
                        archetype = AdaptiveSheetArchetype.CONTENT_READER,
                        scrollableBody = false,
                        playTransitionSound = false,
                    ) {
                        var count by remember { mutableIntStateOf(0) }
                        var query by remember { mutableStateOf("") }
                        val bodyScrollState = rememberScrollState()
                        val scope = rememberCoroutineScope()
                        observedScrollOffset = bodyScrollState.value

                        ThemedButton(
                            onClick = { count++ },
                            modifier = Modifier.testTag("breakpoint_increment_state"),
                        ) {
                            Text("BreakpointCount=$count")
                        }
                        ThemedButton(
                            onClick = {
                                val _ = scope.launch { bodyScrollState.scrollTo(96) }
                            },
                            modifier = Modifier.testTag("breakpoint_scroll_down"),
                        ) {
                            Text("ScrollList")
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("breakpoint_query_input"),
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(100.dp)
                                .verticalScroll(bodyScrollState),
                        ) {
                            repeat(16) { index ->
                                Text(
                                    text = "Result $index",
                                    modifier = Modifier.height(32.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // < 600dp -> BOTTOM_SHEET (ModalBottomSheet)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("breakpoint_increment_state").performClick()
        val _ = composeRule.onNodeWithTag("breakpoint_scroll_down").performClick()
        composeRule.onNodeWithTag("breakpoint_query_input").performTextInput("teleport")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("BreakpointCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("breakpoint_query_input").assertTextContains("teleport")
        assertEquals(96, observedScrollOffset)

        // 600..1023dp -> TRAILING_SIDE_SHEET (ThemedModalDialog)
        composeRule.runOnUiThread { windowSizeDp = 720.dp to 800.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("BreakpointCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("breakpoint_query_input").assertTextContains("teleport")
        assertEquals("Scroll offset must survive <600dp -> 600..1023dp", 96, observedScrollOffset)

        // >= 1024dp -> CENTERED_MODAL (unified ThemedModalDialog)
        composeRule.runOnUiThread { windowSizeDp = 1120.dp to 800.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("BreakpointCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("breakpoint_query_input").assertTextContains("teleport")
        assertEquals("Scroll offset must survive 600..1023dp -> >=1024dp", 96, observedScrollOffset)

        // Compact height (< 480dp) -> BOTTOM_SHEET (ModalBottomSheet)
        composeRule.runOnUiThread { windowSizeDp = 1120.dp to 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("BreakpointCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("breakpoint_query_input").assertTextContains("teleport")
        assertEquals("Scroll offset must survive >=1024dp -> compact-height", 96, observedScrollOffset)

        // Back to >= 1024dp normal height -> CENTERED_MODAL
        composeRule.runOnUiThread { windowSizeDp = 1120.dp to 800.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("BreakpointCount=1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("breakpoint_query_input").assertTextContains("teleport")
        assertEquals("Scroll offset must survive compact-height -> >=1024dp", 96, observedScrollOffset)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun themedBottomSheetCreativeStudioWithoutTitlePreservesStateAndScrollWhenReadingMeasureToggles() {
        val measurePack = LayoutPacks.ALL.first { it.look.measure != null }
        val bookHinge = HingeBoundsPx(left = 410, top = 0, right = 430, bottom = 1200)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookHinge,
            isSeparating = true,
        )
        var posture by mutableStateOf(WindowPostureState.FLAT)
        var observedTwoColumn: Boolean? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = measurePack,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Creative Studio Preview",
                        scrollableBody = true,
                        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                        playTransitionSound = false,
                    ) {
                        observedTwoColumn = LocalAdaptiveSheetSpec.current.twoColumn
                        var count by remember { mutableIntStateOf(0) }
                        ThemedButton(
                            onClick = { count++ },
                            modifier = Modifier.testTag("creative_increment_state"),
                        ) {
                            Text("CreativeCount=$count")
                        }
                        repeat(30) { index ->
                            Text(
                                text = "Preview Control $index",
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("creative_item_$index"),
                            )
                        }
                    }
                }
            }
        }

        // FLAT at 840dp: CREATIVE_STUDIO has twoColumn = true -> applyReadingMeasure = false (maxMeasure == null)
        composeRule.waitForIdle()
        assertEquals("Expected twoColumn=true in FLAT 840dp", true, observedTwoColumn)
        val _ = composeRule.onNodeWithTag("creative_increment_state").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("CreativeCount=1").assertIsDisplayed()

        // Scroll ThemedBottomSheet's own hoisted bodyScrollState down to item 25
        val _ = composeRule.onNodeWithTag("creative_item_25").performScrollTo()
        composeRule.waitForIdle()
        val item25TopBefore = composeRule.onNodeWithTag("creative_item_25").getUnclippedBoundsInRoot().top
        val item0TopBefore = composeRule.onNodeWithTag("creative_item_0").getUnclippedBoundsInRoot().top
        assertTrue(
            "Expected item 0 to be scrolled above viewport before toggle (item0Top=$item0TopBefore, item25Top=$item25TopBefore)",
            item0TopBefore < 0.dp,
        )

        // BOOK posture narrows safe pane to 350dp (< 600dp): twoColumn flips false -> applyReadingMeasure flips true (maxMeasure = 520dp)
        composeRule.runOnUiThread { posture = bookPosture }
        composeRule.waitForIdle()
        assertEquals("Expected twoColumn=false in BOOK narrow pane", false, observedTwoColumn)
        val _ = composeRule.onNodeWithTag("creative_item_25").assertIsDisplayed()
        val item0TopInBook = composeRule.onNodeWithTag("creative_item_0").getUnclippedBoundsInRoot().top
        assertTrue(
            "Hoisted bodyScrollState must not reset when applyReadingMeasure toggles true (item0Top=$item0TopInBook)",
            item0TopInBook < 0.dp,
        )

        // Scroll back to top and verify non-saveable remember counter survived
        val _ = composeRule.onNodeWithTag("creative_increment_state").performScrollTo()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("CreativeCount=1").assertIsDisplayed()

        // Scroll down again and return to FLAT (twoColumn flips true -> applyReadingMeasure flips false)
        val _ = composeRule.onNodeWithTag("creative_item_25").performScrollTo()
        composeRule.waitForIdle()
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        assertEquals("Expected twoColumn=true back in FLAT", true, observedTwoColumn)
        val _ = composeRule.onNodeWithTag("creative_item_25").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("creative_increment_state").performScrollTo()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("CreativeCount=1").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun bookPostureUsesCompactCreaseGapForFlexibleCreaseAndDefaultGapForOccludingHinge() {
        val zeroWidthCrease = HingeBoundsPx(left = 300, top = 0, right = 300, bottom = 900)
        val flexibleCreasePosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = zeroWidthCrease,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.NONE,
        )
        val occludingHingePosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = zeroWidthCrease,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
        )
        var posture by mutableStateOf(flexibleCreasePosture)
        var observedMetrics: HingeSafeModalPaneMetrics? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides LayoutDirection.Ltr,
            ) {
                HingeSafeModalFrame(
                    fillWindowWhenUnconstrained = true,
                    paneTestTag = "modal_crease_gap_pane",
                ) { metrics ->
                    observedMetrics = metrics
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }

        // Non-occluding flexible crease uses COMPACT_MIN_CREASE_GAP_DP (8dp) -> 296dp pane at 600dp width
        composeRule.waitForIdle()
        val flexibleMetrics = checkNotNull(observedMetrics)
        assertTrue(flexibleMetrics.isConstrained)
        assertEquals(296f, flexibleMetrics.paneWidthDp.value, 0.5f)
        val flexibleBounds = composeRule.onNodeWithTag("modal_crease_gap_pane").getUnclippedBoundsInRoot()
        assertEquals(304f, flexibleBounds.left.value, 1f)
        assertEquals(296f, flexibleBounds.width.value, 1f)

        // Occluding hinge preserves DEFAULT_MIN_CREASE_GAP_DP (16dp) -> 292dp pane at 600dp width
        composeRule.runOnUiThread { posture = occludingHingePosture }
        composeRule.waitForIdle()
        val occludingMetrics = checkNotNull(observedMetrics)
        assertTrue(occludingMetrics.isConstrained)
        assertEquals(292f, occludingMetrics.paneWidthDp.value, 0.5f)
        val occludingBounds = composeRule.onNodeWithTag("modal_crease_gap_pane").getUnclippedBoundsInRoot()
        assertEquals(308f, occludingBounds.left.value, 1f)
        assertEquals(292f, occludingBounds.width.value, 1f)
    }
}
