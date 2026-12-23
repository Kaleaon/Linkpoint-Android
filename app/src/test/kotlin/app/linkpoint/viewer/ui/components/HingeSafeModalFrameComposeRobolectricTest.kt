package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AppearanceBottomSheet
import app.linkpoint.viewer.ui.AutoReplaceSettingsScreen
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.NotecardReaderBottomSheet
import app.linkpoint.viewer.ui.NotificationCenterDrawer
import app.linkpoint.viewer.ui.SystemDialogSheetHost
import app.linkpoint.viewer.ui.WindowPostureState
import app.linkpoint.viewer.ui.WorldModalToolSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
                        var count by rememberSaveable { mutableStateOf(0) }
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

        // BOOK + CREATIVE_STUDIO
        composeRule.runOnUiThread { archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "ThemedBottomSheet CREATIVE_STUDIO BOOK",
            composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot(),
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

        // TABLETOP + CONTENT_READER
        composeRule.runOnUiThread { archetype = AdaptiveSheetArchetype.CONTENT_READER }
        composeRule.waitForIdle()
        assertDisjointFromHinge(
            "ThemedBottomSheet CONTENT_READER TABLETOP",
            composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot(),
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
        var mode by mutableStateOf(0)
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

        // AppearanceBottomSheet (CREATIVE_STUDIO)
        composeRule.runOnUiThread { mode = 1 }
        composeRule.waitForIdle()
        val appearanceBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("AppearanceBottomSheet 600dp BOOK", appearanceBounds, density, bookHinge, DevicePostureKind.BOOK)

        // WorldModalToolSheet (DEFAULT)
        composeRule.runOnUiThread { mode = 2 }
        composeRule.waitForIdle()
        val toolSheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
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
}
