package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.SoundSourceOverrides
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.viewer.QuickReplySendResult
import app.linkpoint.viewer.QuickReplyToastCandidate
import app.linkpoint.viewer.QuickReplyToastContext
import app.linkpoint.viewer.QuickReplyToastController
import app.linkpoint.viewer.QuickReplyToastItem
import app.linkpoint.viewer.QuickReplyToastKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.QuickReplyToastHost
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.UUID
import app.linkpoint.feature.worldtools.R as WorldToolsR

@RunWith(RobolectricTestRunner::class)
class SafeAreaInsetsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        captionTop: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
        imeBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, captionTop, 0, 0))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    fun shellTopBarFrameClearsDesktopCaptionBarAndSideDisplayCutouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 300.dp)) {
                    ShellTopBarFrame(
                        host = app.host,
                        modifier = Modifier
                            .background(Color.Black)
                            .testTag("top_bar_frame"),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("top_bar_action_row"),
                        ) {
                            Text("Header Action")
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        val captionPx = (44f * density).toInt()
        val leftCutoutPx = (36f * density).toInt()
        val rightCutoutPx = (24f * density).toInt()

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (20f * density).toInt(),
                captionTop = captionPx,
                cutoutLeft = leftCutoutPx,
                cutoutRight = rightCutoutPx,
            )
        }
        composeRule.waitForIdle()

        val frameBounds = composeRule.onNodeWithTag("top_bar_frame").getUnclippedBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("top_bar_action_row").getUnclippedBoundsInRoot()

        // Full-bleed top bar background starts at (0, 0) while interactive content clears captionBar and cutouts.
        assertEquals(0f, frameBounds.top.value, 1f)
        assertTrue(
            "Top bar content top (${contentBounds.top}) must clear desktop captionBar (44.dp)",
            contentBounds.top >= 43.dp,
        )
        assertTrue(
            "Top bar content left (${contentBounds.left}) must clear start display cutout (36.dp)",
            contentBounds.left >= 35.dp,
        )
        assertTrue(
            "Top bar content right (${contentBounds.right}) must clear end display cutout (24.dp from 400.dp)",
            contentBounds.right <= 377.dp,
        )
    }

    @Test
    fun scrollableShellRailClearsStartCutoutCaptionBarAndMirrorsInRtl() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(width = 400.dp, height = 300.dp)) {
                        Row(Modifier.fillMaxSize()) {
                            ScrollableShellRail(
                                baseWidth = 88.dp,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .background(Color.DarkGray)
                                    .testTag("rtl_rail_root"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("rtl_rail_item"),
                                ) {
                                    Text("Tab")
                                }
                            }
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                captionTop = (40f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutRight = (48f * density).toInt(), // Start edge in RTL
            )
        }
        composeRule.waitForIdle()

        val itemBounds = composeRule.onNodeWithTag("rtl_rail_item").getUnclippedBoundsInRoot()
        assertTrue(
            "RTL rail item top (${itemBounds.top}) must clear captionBar (40.dp)",
            itemBounds.top >= 39.dp,
        )
        assertTrue(
            "RTL rail item right (${itemBounds.right}) must clear RTL start cutout (48.dp from 400.dp)",
            itemBounds.right <= 353.dp,
        )
        val itemWidth = itemBounds.right - itemBounds.left
        assertTrue(
            "Rail item width ($itemWidth) must retain full adaptive width instead of being squished by cutout",
            itemWidth >= 87.dp,
        )
    }

    @Test
    fun shellScaffoldFramePreventsDoublePaddingOnNestedSafeDrawingHudAndLiftsForIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        val state = ShellChromeState(
            title = "Test Region",
            subtitle = "128, 128, 25",
            balance = "L$ 0",
            isWide = false,
            snack = SnackbarHostState(),
            host = app.host,
            onOpenBalance = {},
            onOpenMyProfile = {},
            onOpenAppearance = {},
            onLogout = {},
            selectedDestination = NavDestination.WORLD,
            onSelectDestination = {},
        )

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    ShellScaffoldFrame(
                        state = state,
                        topBar = {
                            ShellTopBarFrame(
                                host = app.host,
                                modifier = Modifier.testTag("scaffold_top_bar"),
                            ) {
                                Box(Modifier.fillMaxWidth().height(48.dp))
                            }
                        },
                    ) {
                        // Simulates WorldScreen's nested WindowInsets.safeDrawing HUD container.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .testTag("nested_world_hud"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .size(48.dp)
                                    .testTag("hud_top_start_control"),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("chat_composer_box"),
                            )
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                captionTop = (40f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (32f * density).toInt(),
                cutoutRight = (20f * density).toInt(),
                imeBottom = (200f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val topBarBounds = composeRule.onNodeWithTag("scaffold_top_bar").getUnclippedBoundsInRoot()
        val hudControlBounds = composeRule.onNodeWithTag("hud_top_start_control").getUnclippedBoundsInRoot()
        val composerBounds = composeRule.onNodeWithTag("chat_composer_box").getUnclippedBoundsInRoot()

        // Top bar includes captionTop (40.dp) + 48.dp action content (plus ErrorRecoveryBanner if offline).
        assertTrue(
            "Top bar bottom (${topBarBounds.bottom}) must include captionTop (40.dp) + content (48.dp)",
            topBarBounds.bottom >= 87.dp,
        )
        // Nested WindowInsets.safeDrawing HUD starts directly below topBar with ZERO double top padding.
        assertEquals(topBarBounds.bottom.value, hudControlBounds.top.value, 2f)
        // Single start offset: cutoutLeft (32.dp) (NOT 64.dp from double padding).
        assertEquals(32f, hudControlBounds.left.value, 2f)
        // Composer bottom sits at 600 - 200 (IME) = 400.dp (NOT double-padded by navBottom + IME).
        assertEquals(400f, composerBounds.bottom.value, 2f)
    }

    @Test
    fun notificationCenterDrawerClearsDisplayCutoutsAndCaptionBars() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    NotificationCenterDrawer(
                        host = app.host,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val closeBounds = composeRule.onNodeWithTag("notification_drawer_close").getUnclippedBoundsInRoot()
        assertTrue(
            "NotificationCenterDrawer close button top (${closeBounds.top}) must clear captionBar (44.dp)",
            closeBounds.top >= 43.dp,
        )
        assertTrue(
            "NotificationCenterDrawer close button right (${closeBounds.right}) must clear end cutout (36.dp from ${dialogWidthDp}dp)",
            closeBounds.right <= (dialogWidthDp - 35f).dp,
        )
        val drawerBounds = composeRule.onNodeWithTag("notification_center_drawer").getUnclippedBoundsInRoot()
        assertTrue(
            "NotificationCenterDrawer bottom (${drawerBounds.bottom}) must clear navBar (24.dp from ${dialogHeightDp}dp)",
            drawerBounds.bottom <= (dialogHeightDp - 23f).dp,
        )
    }

    @Test
    fun placesDrawerClearsDisplayCutoutsCaptionBarAndIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    PlacesDrawer(
                        host = app.host,
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
                imeBottom = (180f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val closeBounds = composeRule.onNodeWithContentDescription("Close Places").getUnclippedBoundsInRoot()
        assertTrue(
            "PlacesDrawer close button top (${closeBounds.top}) must clear captionBar (44.dp)",
            closeBounds.top >= 43.dp,
        )
        assertTrue(
            "PlacesDrawer close button right (${closeBounds.right}) must clear end cutout (36.dp from ${dialogWidthDp}dp)",
            closeBounds.right <= (dialogWidthDp - 35f).dp,
        )
        val drawerBounds = composeRule.onNodeWithTag("places_drawer").getUnclippedBoundsInRoot()
        assertTrue(
            "PlacesDrawer bottom (${drawerBounds.bottom}) must clear IME (180.dp from ${dialogHeightDp}dp)",
            drawerBounds.bottom <= (dialogHeightDp - 179f).dp,
        )
    }

    @Test
    fun shellBottomBarClearsLandscapeDisplayCutoutsAndNavBarInLtr() {
        verifyShellBottomBarSafeArea(LayoutDirection.Ltr)
    }

    @Test
    fun shellBottomBarClearsLandscapeDisplayCutoutsAndNavBarInRtl() {
        verifyShellBottomBarSafeArea(LayoutDirection.Rtl)
    }

    private fun verifyShellBottomBarSafeArea(layoutDirection: LayoutDirection) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        val state = ShellChromeState(
            title = "Test Region",
            subtitle = "128, 128, 25",
            balance = "L$ 0",
            isWide = false,
            snack = SnackbarHostState(),
            host = app.host,
            onOpenBalance = {},
            onOpenMyProfile = {},
            onOpenAppearance = {},
            onLogout = {},
            selectedDestination = NavDestination.WORLD,
            onSelectDestination = {},
        )

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                        SwissGridShell(state = state) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                navBottom = (24f * density).toInt(),
                cutoutLeft = (40f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("shell_swiss_root").getUnclippedBoundsInRoot()
        val barBounds = composeRule.onNodeWithTag("shell_swiss_bar").getUnclippedBoundsInRoot()
        val firstTabBounds = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.COMPACT_ITEMS.first().testTagKey}")
            .getUnclippedBoundsInRoot()
        val lastTabBounds = composeRule
            .onNodeWithTag("nav_tab_${NavDestination.COMPACT_ITEMS.last().testTagKey}")
            .getUnclippedBoundsInRoot()

        // Outer shell spans full edge-to-edge viewport while inner safeBottomBarPadding clears cutouts and nav bar.
        assertEquals(0f, rootBounds.left.value, 1f)
        assertEquals(400f, rootBounds.right.value, 1f)
        assertEquals(600f, rootBounds.bottom.value, 1f)
        assertEquals(40f, barBounds.left.value, 2f)
        assertEquals(372f, barBounds.right.value, 2f)
        assertEquals(576f, barBounds.bottom.value, 2f)

        val minTabLeft = minOf(firstTabBounds.left.value, lastTabBounds.left.value)
        val maxTabRight = maxOf(firstTabBounds.right.value, lastTabBounds.right.value)
        val maxTabBottom = maxOf(firstTabBounds.bottom.value, lastTabBounds.bottom.value)

        // Tabs clear left cutout (40.dp), right cutout (28.dp), and nav bar (24.dp) without double padding.
        assertEquals(40f, minTabLeft, 2f)
        assertEquals(372f, maxTabRight, 2f)
        assertEquals(576f, maxTabBottom, 2f)
    }

    @Test
    fun themedDockedSheetSurfaceClearsLandscapeCutoutsNavBarAndImeInLtr() {
        verifyThemedDockedSheetSafeArea(LayoutDirection.Ltr)
    }

    @Test
    fun themedDockedSheetSurfaceClearsLandscapeCutoutsNavBarAndImeInRtl() {
        verifyThemedDockedSheetSafeArea(LayoutDirection.Rtl)
    }

    private fun verifyThemedDockedSheetSafeArea(layoutDirection: LayoutDirection) {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                    Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                        ThemedDockedSheetSurface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .testTag("docked_sheet_surface"),
                            applyNavigationBarsPadding = true,
                            applyImePadding = true,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("docked_sheet_body"),
                            ) {
                                Text("Sheet Body")
                            }
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                navBottom = (24f * density).toInt(),
                cutoutLeft = (40f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val surfaceBounds = composeRule.onNodeWithTag("docked_sheet_surface").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("docked_sheet_body").getUnclippedBoundsInRoot()

        // Full-bleed sheet surface extends to edges while body clears horizontal cutouts and nav bar.
        assertEquals(0f, surfaceBounds.left.value, 1f)
        assertEquals(400f, surfaceBounds.right.value, 1f)
        assertEquals(600f, surfaceBounds.bottom.value, 1f)
        assertEquals(40f, bodyBounds.left.value, 2f)
        assertEquals(372f, bodyBounds.right.value, 2f)
        assertEquals(576f, bodyBounds.bottom.value, 2f)

        // Dispatch IME insets and verify body lifts above IME without double-counting navBar + IME.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                navBottom = (24f * density).toInt(),
                cutoutLeft = (40f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
                imeBottom = (180f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val imeBodyBounds = composeRule.onNodeWithTag("docked_sheet_body").getUnclippedBoundsInRoot()
        assertEquals(40f, imeBodyBounds.left.value, 2f)
        assertEquals(372f, imeBodyBounds.right.value, 2f)
        assertEquals(420f, imeBodyBounds.bottom.value, 2f)
    }

    @Test
    fun snapshotPreviewSheetClearsSystemBarsCutoutsCaptionBarAndIme() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        val previewBitmap = createBitmap(64, 36)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    SnapshotPreviewSheet(
                        host = app.host,
                        rawBitmap = previewBitmap,
                        selectedFormat = SnapshotFormat.PNG,
                        selectedResolution = SnapshotResolution.NATIVE,
                        hideHudBeforeCapture = false,
                        retaking = false,
                        onSelectFormat = {},
                        onSelectResolution = {},
                        onHideHudBeforeCaptureChange = {},
                        onRetake = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        // First verify clearance with status bar, caption bar, side display cutouts, and navigation bar.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("snapshot_preview_sheet").getUnclippedBoundsInRoot()
        val retakeBounds = composeRule.onNodeWithTag("snapshot_preview_retake").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("snapshot_preview_close").getUnclippedBoundsInRoot()

        assertTrue(
            "SnapshotPreviewSheet top (${sheetBounds.top}) must clear captionBar (44.dp)",
            sheetBounds.top >= 43.dp,
        )
        assertTrue(
            "SnapshotPreviewSheet left (${sheetBounds.left}) must clear start cutout (28.dp)",
            sheetBounds.left >= 27.dp,
        )
        assertTrue(
            "SnapshotPreviewSheet right (${sheetBounds.right}) must clear end cutout (36.dp from ${dialogWidthDp}dp)",
            sheetBounds.right <= (dialogWidthDp - 35f).dp,
        )
        assertTrue(
            "SnapshotPreviewSheet bottom (${sheetBounds.bottom}) must clear navBar (24.dp from ${dialogHeightDp}dp)",
            sheetBounds.bottom <= (dialogHeightDp - 23f).dp,
        )
        assertTrue(
            "SnapshotPreviewSheet Retake button top (${retakeBounds.top}) must clear captionBar (44.dp)",
            retakeBounds.top >= 43.dp,
        )
        assertTrue(
            "SnapshotPreviewSheet Close button top (${closeBounds.top}) must clear captionBar (44.dp)",
            closeBounds.top >= 43.dp,
        )
        assertTrue(
            "SnapshotPreviewSheet Close button right (${closeBounds.right}) must clear end cutout (36.dp from ${dialogWidthDp}dp)",
            closeBounds.right <= (dialogWidthDp - 35f).dp,
        )

        // Next verify clearance when soft keyboard (IME) is also open.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
                imeBottom = (180f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val sheetBoundsWithIme = composeRule.onNodeWithTag("snapshot_preview_sheet").getUnclippedBoundsInRoot()
        val retakeBoundsWithIme = composeRule.onNodeWithTag("snapshot_preview_retake").getUnclippedBoundsInRoot()
        val closeBoundsWithIme = composeRule.onNodeWithTag("snapshot_preview_close").getUnclippedBoundsInRoot()

        assertTrue(
            "SnapshotPreviewSheet bottom (${sheetBoundsWithIme.bottom}) must clear IME (180.dp from ${dialogHeightDp}dp)",
            sheetBoundsWithIme.bottom <= (dialogHeightDp - 179f).dp,
        )
        assertTrue(
            "SnapshotPreviewSheet Retake button top (${retakeBoundsWithIme.top}) must clear captionBar with IME open (44.dp)",
            retakeBoundsWithIme.top >= 43.dp,
        )
        assertTrue(
            "SnapshotPreviewSheet Close button top (${closeBoundsWithIme.top}) must clear captionBar with IME open (44.dp)",
            closeBoundsWithIme.top >= 43.dp,
        )
        assertTrue(
            "SnapshotPreviewSheet Close button right (${closeBoundsWithIme.right}) must clear end cutout with IME open (36.dp from ${dialogWidthDp}dp)",
            closeBoundsWithIme.right <= (dialogWidthDp - 35f).dp,
        )
    }

    @Test
    fun defaultThemedDialogClearsSystemBarsCutoutsCaptionBarAndIme() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    ThemedDialog(
                        title = "Safe Area Dialog",
                        onDismissRequest = {},
                        widthFraction = 1f,
                        fillMaxHeight = true,
                        closeTestTag = "default_themed_dialog_close",
                        confirmButton = {
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.testTag("default_themed_dialog_confirm"),
                            ) {
                                Text("Confirm")
                            }
                        },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .testTag("default_themed_dialog_body"),
                        ) {
                            Text("Dialog Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val closeBounds = composeRule.onNodeWithTag("default_themed_dialog_close").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("default_themed_dialog_body").getUnclippedBoundsInRoot()
        val confirmBounds = composeRule.onNodeWithTag("default_themed_dialog_confirm").getUnclippedBoundsInRoot()

        assertTrue(
            "ThemedDialog close button top (${closeBounds.top}) must clear captionBar (44.dp)",
            closeBounds.top >= 43.dp,
        )
        assertTrue(
            "ThemedDialog close button right (${closeBounds.right}) must clear end cutout (36.dp from ${dialogWidthDp}dp)",
            closeBounds.right <= (dialogWidthDp - 35f).dp,
        )
        assertTrue(
            "ThemedDialog body left (${bodyBounds.left}) must clear start cutout (28.dp)",
            bodyBounds.left >= 27.dp,
        )
        assertTrue(
            "ThemedDialog confirm button bottom (${confirmBounds.bottom}) must clear navBar (24.dp from ${dialogHeightDp}dp)",
            confirmBounds.bottom <= (dialogHeightDp - 23f).dp,
        )

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
                imeBottom = (180f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val closeBoundsWithIme = composeRule.onNodeWithTag("default_themed_dialog_close").getUnclippedBoundsInRoot()
        val confirmBoundsWithIme = composeRule.onNodeWithTag("default_themed_dialog_confirm").getUnclippedBoundsInRoot()

        assertTrue(
            "ThemedDialog confirm button bottom (${confirmBoundsWithIme.bottom}) must clear IME (180.dp from ${dialogHeightDp}dp)",
            confirmBoundsWithIme.bottom <= (dialogHeightDp - 179f).dp,
        )
        assertTrue(
            "ThemedDialog close button top (${closeBoundsWithIme.top}) must clear captionBar with IME open (44.dp)",
            closeBoundsWithIme.top >= 43.dp,
        )
        assertTrue(
            "ThemedDialog close button right (${closeBoundsWithIme.right}) must clear end cutout with IME open (36.dp from ${dialogWidthDp}dp)",
            closeBoundsWithIme.right <= (dialogWidthDp - 35f).dp,
        )
    }

    @Test
    fun customDecorFitsThemedDialogStillClearsSafeAreaInsets() {
        lateinit var dialogView: View

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    ThemedDialog(
                        title = "Custom Props Dialog",
                        onDismissRequest = {},
                        widthFraction = 1f,
                        fillMaxHeight = true,
                        properties = DialogProperties(
                            usePlatformDefaultWidth = false,
                            decorFitsSystemWindows = true,
                        ),
                        closeTestTag = "custom_props_dialog_close",
                    ) {
                        dialogView = LocalView.current
                        Box(Modifier.fillMaxWidth().height(80.dp))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = dialogView.resources.displayMetrics.density
        val dialogWidthDp = dialogView.width / density

        // Simulate Android 15+ enforced edge-to-edge delivering unconsumed insets into a
        // Dialog whose caller explicitly passed decorFitsSystemWindows = true.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val closeBounds = composeRule.onNodeWithTag("custom_props_dialog_close").getUnclippedBoundsInRoot()
        assertTrue(
            "Custom DialogProperties ThemedDialog close button top (${closeBounds.top}) must clear captionBar (44.dp)",
            closeBounds.top >= 43.dp,
        )
        assertTrue(
            "Custom DialogProperties ThemedDialog close button right (${closeBounds.right}) must clear end cutout (36.dp from ${dialogWidthDp}dp)",
            closeBounds.right <= (dialogWidthDp - 35f).dp,
        )
    }

    @Test
    fun defaultThemedAlertDialogClearsSystemBarsCutoutsCaptionBarAndIme() {
        RuntimeEnvironment.setQualifiers("w400dp-h600dp")
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    ThemedAlertDialog(
                        onDismissRequest = {},
                        title = {
                            Text(
                                text = "Safe Area Alert",
                                modifier = Modifier.testTag("default_alert_title"),
                            )
                        },
                        text = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(520.dp)
                                    .testTag("default_alert_body"),
                            ) {
                                Text("Alert Body")
                            }
                        },
                        confirmButton = {
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.testTag("default_alert_confirm"),
                            ) {
                                Text("OK")
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithTag("default_alert_title").getUnclippedBoundsInRoot()
        val confirmBounds = composeRule.onNodeWithTag("default_alert_confirm").getUnclippedBoundsInRoot()

        assertTrue(
            "ThemedAlertDialog title top (${titleBounds.top}) must clear captionBar (44.dp)",
            titleBounds.top >= 43.dp,
        )
        assertTrue(
            "ThemedAlertDialog title left (${titleBounds.left}) must clear start cutout (28.dp)",
            titleBounds.left >= 27.dp,
        )
        assertTrue(
            "ThemedAlertDialog confirm button right (${confirmBounds.right}) must clear end cutout (36.dp from ${dialogWidthDp}dp)",
            confirmBounds.right <= (dialogWidthDp - 35f).dp,
        )
        assertTrue(
            "ThemedAlertDialog confirm button bottom (${confirmBounds.bottom}) must clear navBar (24.dp from ${dialogHeightDp}dp)",
            confirmBounds.bottom <= (dialogHeightDp - 23f).dp,
        )

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
                imeBottom = (180f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val titleBoundsWithIme = composeRule.onNodeWithTag("default_alert_title").getUnclippedBoundsInRoot()
        val confirmBoundsWithIme = composeRule.onNodeWithTag("default_alert_confirm").getUnclippedBoundsInRoot()

        assertTrue(
            "ThemedAlertDialog confirm button bottom (${confirmBoundsWithIme.bottom}) must clear IME (180.dp from ${dialogHeightDp}dp)",
            confirmBoundsWithIme.bottom <= (dialogHeightDp - 179f).dp,
        )
        assertTrue(
            "ThemedAlertDialog title top (${titleBoundsWithIme.top}) must clear captionBar with IME open (44.dp)",
            titleBoundsWithIme.top >= 43.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun themedBottomSheetTrailingSideSheetClearsTopCaptionCutoutsNavBarAndIme() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Trailing Reader",
                    closeTestTag = "trailing_sheet_close",
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("trailing_sheet_footer"),
                        ) {
                            Text("Footer Action")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                cutoutTop = (36f * density).toInt(),
                cutoutRight = (32f * density).toInt(),
                navBottom = (24f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("trailing_sheet_close").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("trailing_sheet_footer").getUnclippedBoundsInRoot()

        // Full-height side sheet chrome stays flush with the top edge while header/close/footer clear insets.
        assertEquals(0f, sheetBounds.top.value, 1f)
        assertTrue(
            "TRAILING_SIDE_SHEET close button top (${closeBounds.top}) must clear captionBar/top cutout (44.dp)",
            closeBounds.top >= 43.dp,
        )
        assertTrue(
            "TRAILING_SIDE_SHEET close button right (${closeBounds.right}) must clear end cutout (32.dp from ${dialogWidthDp}dp)",
            closeBounds.right <= (dialogWidthDp - 31f).dp,
        )
        assertTrue(
            "TRAILING_SIDE_SHEET footer bottom (${footerBounds.bottom}) must clear navBar (24.dp from ${dialogHeightDp}dp)",
            footerBounds.bottom <= (dialogHeightDp - 23f).dp,
        )

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                cutoutTop = (36f * density).toInt(),
                cutoutRight = (32f * density).toInt(),
                navBottom = (24f * density).toInt(),
                imeBottom = (220f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val closeBoundsWithIme = composeRule.onNodeWithTag("trailing_sheet_close").getUnclippedBoundsInRoot()
        val footerBoundsWithIme = composeRule.onNodeWithTag("trailing_sheet_footer").getUnclippedBoundsInRoot()

        assertTrue(
            "TRAILING_SIDE_SHEET footer bottom (${footerBoundsWithIme.bottom}) must clear IME (220.dp from ${dialogHeightDp}dp)",
            footerBoundsWithIme.bottom <= (dialogHeightDp - 219f).dp,
        )
        assertTrue(
            "TRAILING_SIDE_SHEET close button top (${closeBoundsWithIme.top}) must clear captionBar with IME open (44.dp)",
            closeBoundsWithIme.top >= 43.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun themedBottomSheetCenteredModalClearsAllSafeAreaInsets() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Centered Reader",
                    closeTestTag = "centered_modal_close",
                    scrollableBody = true,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(720.dp)
                            .testTag("centered_modal_body"),
                    ) {
                        Text("Tall Centered Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (28f * density).toInt(),
                cutoutLeft = (40f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("centered_modal_close").getUnclippedBoundsInRoot()

        assertTrue(
            "CENTERED_MODAL top (${modalBounds.top}) must clear captionBar (44.dp) + 24.dp outer padding",
            modalBounds.top >= 67.dp,
        )
        assertTrue(
            "CENTERED_MODAL bottom (${modalBounds.bottom}) must clear navBar (28.dp) + 24.dp outer padding from ${dialogHeightDp}dp",
            modalBounds.bottom <= (dialogHeightDp - 51f).dp,
        )
        assertTrue(
            "CENTERED_MODAL left (${modalBounds.left}) must clear start cutout (40.dp) + 24.dp outer padding",
            modalBounds.left >= 63.dp,
        )
        assertTrue(
            "CENTERED_MODAL right (${modalBounds.right}) must clear end cutout (36.dp) + 24.dp outer padding from ${dialogWidthDp}dp",
            modalBounds.right <= (dialogWidthDp - 59f).dp,
        )
        assertTrue(
            "CENTERED_MODAL close button top (${closeBounds.top}) must clear captionBar (44.dp) + 24.dp outer padding",
            closeBounds.top >= 67.dp,
        )
        assertTrue(
            "CENTERED_MODAL close button right (${closeBounds.right}) must clear end cutout (36.dp) + 24.dp outer padding from ${dialogWidthDp}dp",
            closeBounds.right <= (dialogWidthDp - 59f).dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetNonFoldableExtendsBehindNavBarAndClearsTopChromeWithAndWithoutIme() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Tall Sheet",
                    closeTestTag = "bottom_sheet_close",
                    scrollableBody = true,
                    archetype = AdaptiveSheetArchetype.DEFAULT,
                    footer = {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("bottom_sheet_footer"),
                        ) {
                            Text("Footer Action")
                        }
                    },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1200.dp)
                            .testTag("bottom_sheet_tall_body"),
                    ) {
                        Text("Tall Sheet Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                cutoutTop = (36f * density).toInt(),
                navBottom = (32f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("bottom_sheet_close").getUnclippedBoundsInRoot()
        val footerBounds = composeRule.onNodeWithTag("bottom_sheet_footer").getUnclippedBoundsInRoot()

        assertEquals(
            "Non-foldable BOTTOM_SHEET surface must extend edge-to-edge behind navBar without a scrim gap",
            dialogHeightDp,
            sheetBounds.bottom.value,
            1f,
        )
        assertTrue(
            "Non-foldable tall BOTTOM_SHEET top (${sheetBounds.top}) must clear captionBar/statusBar/cutout (44.dp)",
            sheetBounds.top >= 43.dp,
        )
        assertTrue(
            "Non-foldable tall BOTTOM_SHEET close button top (${closeBounds.top}) must clear captionBar (44.dp)",
            closeBounds.top >= 43.dp,
        )
        assertTrue(
            "Non-foldable BOTTOM_SHEET footer bottom (${footerBounds.bottom}) must clear navBar (32.dp from ${dialogHeightDp}dp)",
            footerBounds.bottom <= (dialogHeightDp - 31f).dp,
        )

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                cutoutTop = (36f * density).toInt(),
                navBottom = (32f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val sheetBoundsWithIme = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        val closeBoundsWithIme = composeRule.onNodeWithTag("bottom_sheet_close").getUnclippedBoundsInRoot()
        val footerBoundsWithIme = composeRule.onNodeWithTag("bottom_sheet_footer").getUnclippedBoundsInRoot()

        assertTrue(
            "Non-foldable tall BOTTOM_SHEET top (${sheetBoundsWithIme.top}) must still clear captionBar (44.dp) with IME open",
            sheetBoundsWithIme.top >= 43.dp,
        )
        assertTrue(
            "Non-foldable tall BOTTOM_SHEET close button top (${closeBoundsWithIme.top}) must clear captionBar (44.dp) with IME open",
            closeBoundsWithIme.top >= 43.dp,
        )
        assertTrue(
            "Non-foldable BOTTOM_SHEET footer bottom (${footerBoundsWithIme.bottom}) must clear IME (260.dp from ${dialogHeightDp}dp)",
            footerBoundsWithIme.bottom <= (dialogHeightDp - 259f).dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetShortNonFoldableKeepsCompactHeightAndExtendsBehindNavBar() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Compact Sheet",
                    archetype = AdaptiveSheetArchetype.DEFAULT,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(80.dp)
                            .testTag("short_sheet_body"),
                    ) {
                        Text("Compact Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (32f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("short_sheet_body").getUnclippedBoundsInRoot()

        assertEquals(
            "Short BOTTOM_SHEET surface must extend edge-to-edge behind navBar",
            dialogHeightDp,
            sheetBounds.bottom.value,
            1f,
        )
        assertTrue(
            "Short BOTTOM_SHEET must keep compact height (${sheetBounds.bottom - sheetBounds.top}) instead of expanding",
            (sheetBounds.bottom - sheetBounds.top) < (dialogHeightDp * 0.6f).dp,
        )
        assertTrue(
            "Short BOTTOM_SHEET body bottom (${bodyBounds.bottom}) must clear navBar (32.dp from ${dialogHeightDp}dp)",
            bodyBounds.bottom <= (dialogHeightDp - 31f).dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetFoldableBookAndTabletopRespectTopSafeAreaInsets() {
        RuntimeEnvironment.setQualifiers("w720dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val initialDensity = app.resources.displayMetrics.density
        val initialWidthPx = (720f * initialDensity).toInt()
        val initialHeightPx = (900f * initialDensity).toInt()
        lateinit var hostView: View
        var posture by mutableStateOf(
            WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = (initialWidthPx / 2) - (8f * initialDensity).toInt(),
                    top = 0,
                    right = (initialWidthPx / 2) + (8f * initialDensity).toInt(),
                    bottom = initialHeightPx,
                ),
                isSeparating = true,
            ),
        )

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Foldable Sheet",
                        scrollableBody = true,
                        archetype = AdaptiveSheetArchetype.DEFAULT,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1200.dp)
                                .testTag("foldable_sheet_body"),
                        ) {
                            Text("Tall Foldable Sheet")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthPx = dialogDecorView.width
        val dialogHeightPx = dialogDecorView.height
        val dialogHeightDp = dialogHeightPx / density

        // 1. BOOK posture (topPx == 0f): tall sheet must clear top safe-area insets (44.dp).
        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                cutoutTop = (36f * density).toInt(),
                navBottom = (24f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val bookSheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "Foldable BOOK tall BOTTOM_SHEET top (${bookSheetBounds.top}) must clear captionBar/statusBar/cutout (44.dp)",
            bookSheetBounds.top >= 43.dp,
        )
        assertEquals(
            "Foldable BOOK BOTTOM_SHEET bottom must reach bottom edge",
            dialogHeightDp,
            bookSheetBounds.bottom.value,
            1f,
        )

        // 2. TABLETOP lower pane (topPx below hinge): remaining top clearance resolves to 0.dp so lower pane keeps full height.
        val hingeTopPx = (dialogHeightPx / 2) - (8f * density).toInt()
        val hingeBottomPx = (dialogHeightPx / 2) + (8f * density).toInt()
        val hingeBottomDp = hingeBottomPx / density
        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = hingeTopPx,
                    right = dialogWidthPx,
                    bottom = hingeBottomPx,
                ),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()

        val tabletopLowerBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        assertEquals(
            "Foldable TABLETOP lower-pane BOTTOM_SHEET must keep full lower-pane height with top at hingeBottom",
            hingeBottomDp,
            tabletopLowerBounds.top.value,
            2f,
        )
        assertEquals(
            "Foldable TABLETOP lower-pane BOTTOM_SHEET bottom must reach bottom edge",
            dialogHeightDp,
            tabletopLowerBounds.bottom.value,
            1f,
        )

        // 3. TABLETOP relocated upper pane (IME forces relocation above hinge, topPx == 0f): must clear top safe-area insets.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                cutoutTop = (36f * density).toInt(),
                navBottom = (24f * density).toInt(),
                imeBottom = (340f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val tabletopRelocatedBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getUnclippedBoundsInRoot()
        val hingeTopDp = hingeTopPx / density
        assertTrue(
            "Foldable relocated TABLETOP tall BOTTOM_SHEET top (${tabletopRelocatedBounds.top}) must clear captionBar (44.dp)",
            tabletopRelocatedBounds.top >= 43.dp,
        )
        assertTrue(
            "Foldable relocated TABLETOP BOTTOM_SHEET bottom (${tabletopRelocatedBounds.bottom}) must stay above hinge ($hingeTopDp.dp)",
            tabletopRelocatedBounds.bottom <= (hingeTopDp + 1f).dp,
        )
    }

    @Test
    fun privacyShieldScreenshotBannerClearsStatusBarCaptionBarAndHorizontalCutouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val bannerTitle = app.getString(WorldToolsR.string.privacy_shield_screenshot_banner_title)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    PrivacyShieldScreenshotBanner(
                        onEnablePrivacyShield = {},
                        onDismiss = {},
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                cutoutLeft = (36f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithText(bannerTitle).getUnclippedBoundsInRoot()
        val enableBounds = composeRule.onNodeWithTag("privacy_shield_screenshot_banner_enable").getUnclippedBoundsInRoot()
        val dismissBounds = composeRule.onNodeWithTag("privacy_shield_screenshot_banner_dismiss").getUnclippedBoundsInRoot()

        assertTrue(
            "PrivacyShieldScreenshotBanner title top (${titleBounds.top}) must clear desktop captionBar (44.dp) + 12.dp vertical padding",
            titleBounds.top >= 55.dp,
        )
        assertTrue(
            "PrivacyShieldScreenshotBanner title left (${titleBounds.left}) must clear start cutout (36.dp) + 16.dp horizontal padding",
            titleBounds.left >= 51.dp,
        )
        assertTrue(
            "PrivacyShieldScreenshotBanner enable button top (${enableBounds.top}) must clear desktop captionBar (44.dp) + 12.dp vertical padding",
            enableBounds.top >= 55.dp,
        )
        assertTrue(
            "PrivacyShieldScreenshotBanner dismiss button top (${dismissBounds.top}) must clear desktop captionBar (44.dp) + 12.dp vertical padding",
            dismissBounds.top >= 55.dp,
        )
        assertTrue(
            "PrivacyShieldScreenshotBanner dismiss button right (${dismissBounds.right}) must clear end cutout (28.dp) + 16.dp horizontal padding from 400.dp",
            dismissBounds.right <= 357.dp,
        )
    }

    @Test
    fun topOverlayStackClearsSafeAreaAndImeInsetsAndScrollsOverflowingQuickReplies() {
        RuntimeEnvironment.setQualifiers("w520dp-h360dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wasDoNotDisturb = host.session.doNotDisturb.value
        host.session.setDoNotDisturb(false)
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.notificationPresentation.reset()
        host.quickReplyToasts.clear()

        val toastId = "safe-area-ime-alert-toast"
        val peerOne = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val peerTwo = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val secondKey = "im:$peerTwo"
        lateinit var hostView: View

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
                    Box(Modifier.size(width = 520.dp, height = 360.dp)) {
                        TopOverlayStack(
                            host = host,
                            privacyShield = privacyShield,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val nowMs = System.currentTimeMillis()
            host.notificationPresentation.onLiveNotification(
                NotificationRecord(
                    id = toastId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.FRIEND_PRESENCE,
                    title = "Alice Resident is online",
                    subtitle = "Friend",
                    body = "Alice Resident signed in",
                    timestampMs = nowMs,
                    modal = false,
                ),
            )
            val _ = host.quickReplyToasts.offer(
                candidate = QuickReplyToastCandidate(
                    kind = QuickReplyToastKind.PRIVATE_IM,
                    conversationKey = "im:$peerOne",
                    senderId = peerOne.toString(),
                    messageTimestampMs = nowMs,
                ),
                title = "Ada Resident",
                text = "First quick reply message to push the stack height",
                context = QuickReplyToastContext(
                    nowMs = nowMs,
                    appInForeground = true,
                    doNotDisturb = false,
                ),
                replyTargetId = peerOne,
            )
            val _ = host.quickReplyToasts.offer(
                candidate = QuickReplyToastCandidate(
                    kind = QuickReplyToastKind.PRIVATE_IM,
                    conversationKey = secondKey,
                    senderId = peerTwo.toString(),
                    messageTimestampMs = nowMs + 1L,
                ),
                title = "Grace Resident",
                text = "Second quick reply message that overflows when the keyboard opens",
                context = QuickReplyToastContext(
                    nowMs = nowMs + 1L,
                    appInForeground = true,
                    doNotDisturb = false,
                ),
                replyTargetId = peerTwo,
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithTag("top_overlay_stack").fetchSemanticsNodes().isNotEmpty()
            }

            val density = hostView.resources.displayMetrics.density
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (24f * density).toInt(),
                    cutoutLeft = (36f * density).toInt(),
                    cutoutRight = (28f * density).toInt(),
                    imeBottom = (160f * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            val stackBounds = composeRule.onNodeWithTag("top_overlay_stack").getBoundsInRoot()
            assertTrue(
                "top_overlay_stack top (${stackBounds.top}) must clear statusBars (24.dp)",
                stackBounds.top >= 23.dp,
            )
            assertTrue(
                "top_overlay_stack left (${stackBounds.left}) must clear start cutout (36.dp)",
                stackBounds.left >= 35.dp,
            )
            assertTrue(
                "top_overlay_stack right (${stackBounds.right}) must clear end cutout (28.dp from 520.dp)",
                stackBounds.right <= 493.dp,
            )
            assertTrue(
                "top_overlay_stack bottom (${stackBounds.bottom}) must stay above IME (160.dp from 360.dp = 200.dp)",
                stackBounds.bottom <= 201.dp,
            )
            // Verify navBottom (24.dp) was consumed before imePadding() and not double-counted (360 - 184 = 176.dp).
            assertTrue(
                "top_overlay_stack bottom (${stackBounds.bottom}) must not double-count navBottom + IME",
                stackBounds.bottom >= 195.dp,
            )

            // Scroll to the second quick-reply card's input and Open action and verify reachability above IME.
            val _ = composeRule.onNodeWithTag("quick_reply_field_$secondKey")
                .performScrollTo()
                .assertIsDisplayed()
            composeRule.onNodeWithTag("quick_reply_field_$secondKey").performTextInput("On my way")
            composeRule.waitForIdle()

            val fieldBounds = composeRule.onNodeWithTag("quick_reply_field_$secondKey").getBoundsInRoot()
            assertTrue(
                "Scrolled quick-reply field bottom (${fieldBounds.bottom}) must stay above IME (200.dp)",
                fieldBounds.bottom <= 201.dp,
            )

            val _ = composeRule.onNodeWithTag("quick_reply_open_$secondKey")
                .performScrollTo()
                .assertIsDisplayed()
            val openBounds = composeRule.onNodeWithTag("quick_reply_open_$secondKey").getBoundsInRoot()
            assertTrue(
                "Scrolled quick-reply Open button bottom (${openBounds.bottom}) must stay above IME (200.dp)",
                openBounds.bottom <= 201.dp,
            )
        } finally {
            host.quickReplyToasts.clear()
            host.dismissAlertToast(toastId)
            host.dismissPrivacyShieldScreenshotNotice()
            host.session.setDoNotDisturb(wasDoNotDisturb)
        }
    }

    @Test
    fun standaloneQuickReplyToastHostClearsImeInsetsAndScrollsStackedActions() {
        RuntimeEnvironment.setQualifiers("w420dp-h360dp-land")
        val controller = QuickReplyToastController()
        val peerOne = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val peerTwo = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val secondKey = "im:$peerTwo"
        val nowMs = System.currentTimeMillis()
        val _ = controller.offer(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = "im:$peerOne",
                senderId = peerOne.toString(),
                messageTimestampMs = nowMs,
            ),
            title = "Ada Resident",
            text = "First standalone quick-reply toast",
            context = QuickReplyToastContext(
                nowMs = nowMs,
                appInForeground = true,
                doNotDisturb = false,
            ),
            replyTargetId = peerOne,
        )
        val _ = controller.offer(
            candidate = QuickReplyToastCandidate(
                kind = QuickReplyToastKind.PRIVATE_IM,
                conversationKey = secondKey,
                senderId = peerTwo.toString(),
                messageTimestampMs = nowMs + 1L,
            ),
            title = "Grace Resident",
            text = "Second standalone quick-reply toast with stacked actions below 360dp",
            context = QuickReplyToastContext(
                nowMs = nowMs + 1L,
                appInForeground = true,
                doNotDisturb = false,
            ),
            replyTargetId = peerTwo,
        )

        var sentMessage: Pair<QuickReplyToastItem, String>? = null
        var openedItem: QuickReplyToastItem? = null
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                // Narrow width (< 360dp after cutouts) forces Open and Send buttons to stack vertically.
                Box(Modifier.size(width = 420.dp, height = 360.dp)) {
                    QuickReplyToastHost(
                        controller = controller,
                        onSend = { item, text ->
                            sentMessage = item to text
                            QuickReplySendResult.Sent
                        },
                        onOpen = { item -> openedItem = item },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .testTag("standalone_quick_reply_host"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (24f * density).toInt(),
                cutoutLeft = (40f * density).toInt(),
                cutoutRight = (40f * density).toInt(),
                imeBottom = (160f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val firstKey = "im:$peerOne"
        val firstCardBounds = composeRule.onNodeWithTag("quick_reply_toast_$firstKey").getBoundsInRoot()
        assertTrue(
            "Standalone QuickReplyToastHost card top (${firstCardBounds.top}) must clear statusBars (24.dp)",
            firstCardBounds.top >= 23.dp,
        )
        assertTrue(
            "Standalone QuickReplyToastHost card left (${firstCardBounds.left}) must clear start cutout (40.dp)",
            firstCardBounds.left >= 39.dp,
        )
        assertTrue(
            "Standalone QuickReplyToastHost card right (${firstCardBounds.right}) must clear end cutout (40.dp from 420.dp)",
            firstCardBounds.right <= 381.dp,
        )
        assertTrue(
            "Standalone QuickReplyToastHost card bottom (${firstCardBounds.bottom}) must stay clipped above IME (160.dp from 360.dp = 200.dp)",
            firstCardBounds.bottom <= 201.dp,
        )

        val _ = composeRule.onNodeWithTag("quick_reply_field_$secondKey")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("quick_reply_field_$secondKey").performTextInput("See you soon")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("quick_reply_open_$secondKey")
            .performScrollTo()
            .assertIsDisplayed()
        val openBounds = composeRule.onNodeWithTag("quick_reply_open_$secondKey").getBoundsInRoot()
        assertTrue(
            "Standalone Open button bottom (${openBounds.bottom}) must stay above IME (200.dp)",
            openBounds.bottom <= 201.dp,
        )
        val _ = composeRule.onNodeWithTag("quick_reply_open_$secondKey").performClick()
        composeRule.waitForIdle()
        assertEquals(peerTwo, openedItem?.replyTargetId)

        val _ = composeRule.onNodeWithTag("quick_reply_send_$secondKey")
            .performScrollTo()
            .assertIsDisplayed()
        val sendBounds = composeRule.onNodeWithTag("quick_reply_send_$secondKey").getBoundsInRoot()
        assertTrue(
            "Standalone Send button bottom (${sendBounds.bottom}) must stay above IME (200.dp)",
            sendBounds.bottom <= 201.dp,
        )
        val _ = composeRule.onNodeWithTag("quick_reply_send_$secondKey").performClick()
        composeRule.waitForIdle()
        assertEquals("See you soon", sentMessage?.second)
    }

    @Test
    fun offlineDressingRoomSheetClearsAllSafeAreaInsets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val account = OfflineHubAccountOption(
            gridKey = "agni",
            gridLabel = "Second Life",
            residentName = "Alice Resident",
            canonicalScope = "agni:alice resident",
            legacyAccountKey = "alice resident",
        )
        val entry = OfflineOutfitEntry(
            folderId = UUID.fromString("00000000-0000-0000-0000-000000000042"),
            name = "Midnight Couture",
            itemCount = 4,
            isPinned = false,
            hasThumbnail = false,
            hasAppearanceSnapshot = false,
        )
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineDressingRoomSheet(
                    host = app.host,
                    account = account,
                    entry = entry,
                    fallbackTitle = "Outfit",
                    isQueuedForNextLogin = false,
                    onQueueForNextLogin = {},
                    onThumbnailSaved = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (28f * density).toInt(),
                cutoutLeft = (40f * density).toInt(),
                cutoutRight = (36f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_dressing_room_sheet").assertIsDisplayed()
        val sheetBounds = composeRule.onNodeWithTag("offline_dressing_room_sheet").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("offline_dressing_room_close").getUnclippedBoundsInRoot()

        assertTrue(
            "OfflineDressingRoomSheet top (${sheetBounds.top}) must clear captionBar (44.dp) + 16.dp outer padding",
            sheetBounds.top >= 59.dp,
        )
        assertTrue(
            "OfflineDressingRoomSheet bottom (${sheetBounds.bottom}) must clear navBar (28.dp) + 16.dp outer padding from ${dialogHeightDp}dp",
            sheetBounds.bottom <= (dialogHeightDp - 43f).dp,
        )
        assertTrue(
            "OfflineDressingRoomSheet left (${sheetBounds.left}) must clear start cutout (40.dp) + 12.dp outer padding",
            sheetBounds.left >= 51.dp,
        )
        assertTrue(
            "OfflineDressingRoomSheet right (${sheetBounds.right}) must clear end cutout (36.dp) + 12.dp outer padding from ${dialogWidthDp}dp",
            sheetBounds.right <= (dialogWidthDp - 47f).dp,
        )
        assertTrue(
            "OfflineDressingRoomSheet close button top (${closeBounds.top}) must clear captionBar (44.dp) + 16.dp outer padding",
            closeBounds.top >= 59.dp,
        )
        assertTrue(
            "OfflineDressingRoomSheet close button right (${closeBounds.right}) must clear end cutout (36.dp) + 12.dp outer padding from ${dialogWidthDp}dp",
            closeBounds.right <= (dialogWidthDp - 47f).dp,
        )
    }

    @Test
    fun linkpointSnackbarHostClearsNavBarCutoutsAndImeInFullBleedZenScaffold() {
        lateinit var hostView: View
        val snack = SnackbarHostState()

        composeRule.setContent {
            hostView = LocalView.current
            LaunchedEffect(Unit) {
                val _ = snack.showSnackbar(
                    message = "Teleported to Welcome Island",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    Scaffold(
                        snackbarHost = { LinkpointSnackbarHost(snack) },
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    ) { _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("zen_world_viewport"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (24f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        val worldBounds = composeRule.onNodeWithTag("zen_world_viewport").getUnclippedBoundsInRoot()
        val navSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertEquals("Zen viewport top must remain full-bleed", 0f, worldBounds.top.value, 1f)
        assertEquals("Zen viewport bottom must remain full-bleed", 600f, worldBounds.bottom.value, 1f)
        assertTrue(
            "Zen snackbar bottom (${navSnackbarBounds.bottom}) must clear 48.dp navBar + 12.dp margin",
            navSnackbarBounds.bottom <= 541.dp,
        )
        assertTrue(
            "Zen snackbar bottom (${navSnackbarBounds.bottom}) must not double-pad above navBar",
            navSnackbarBounds.bottom >= 537.dp,
        )
        assertTrue(
            "Zen snackbar left (${navSnackbarBounds.left}) must clear 28.dp start cutout + 12.dp margin",
            navSnackbarBounds.left >= 39.dp,
        )
        assertTrue(
            "Zen snackbar right (${navSnackbarBounds.right}) must clear 24.dp end cutout + 12.dp margin",
            navSnackbarBounds.right <= 365.dp,
        )

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (28f * density).toInt(),
                cutoutRight = (24f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val imeSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Zen snackbar bottom (${imeSnackbarBounds.bottom}) must clear 260.dp IME + 12.dp margin",
            imeSnackbarBounds.bottom <= 329.dp,
        )
        assertTrue(
            "Zen snackbar bottom (${imeSnackbarBounds.bottom}) must not double-pad above IME",
            imeSnackbarBounds.bottom >= 325.dp,
        )
    }

    @Test
    fun lcarsSplitFrameShellPositionsSnackbarAboveCompactDockAndClearsImeAndWideNavBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        val snack = SnackbarHostState()
        var isWide by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            LaunchedEffect(Unit) {
                val _ = snack.showSnackbar(
                    message = "LCARS telemetry updated",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    val state = ShellChromeState(
                        title = "LCARS",
                        subtitle = "128, 128, 25",
                        balance = "L$ 0",
                        isWide = isWide,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = state,
                    ) {
                        Box(Modifier.fillMaxSize().testTag("lcars_test_body"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density

        // 1. Compact LCARS, keyboard closed: snackbar sits cleanly above shell_lcars_bar without overlap or double padding.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (20f * density).toInt(),
                cutoutRight = (20f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        val lcarsBarBounds = composeRule.onNodeWithTag("shell_lcars_bar").getUnclippedBoundsInRoot()
        val compactSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact LCARS bar bottom (${lcarsBarBounds.bottom}) must clear 48.dp navBar",
            lcarsBarBounds.bottom <= 553.dp,
        )
        assertTrue(
            "Compact LCARS snackbar bottom (${compactSnackbarBounds.bottom}) must not overlap shell_lcars_bar top (${lcarsBarBounds.top})",
            compactSnackbarBounds.bottom <= lcarsBarBounds.top,
        )
        val gapAboveDock = lcarsBarBounds.top - compactSnackbarBounds.bottom
        assertTrue(
            "Compact LCARS snackbar gap above dock ($gapAboveDock) must not double-pad navBar",
            gapAboveDock <= 16.dp,
        )
        assertTrue(
            "Compact LCARS snackbar left (${compactSnackbarBounds.left}) must clear 20.dp start cutout + 12.dp margin",
            compactSnackbarBounds.left >= 31.dp,
        )
        assertTrue(
            "Compact LCARS snackbar right (${compactSnackbarBounds.right}) must clear 20.dp end cutout + 12.dp margin",
            compactSnackbarBounds.right <= 369.dp,
        )

        // 2. Compact LCARS, keyboard open: shell_lcars_bar hides and snackbar rises above IME.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (20f * density).toInt(),
                cutoutRight = (20f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_lcars_bar").assertDoesNotExist()
        val compactImeSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact LCARS IME snackbar bottom (${compactImeSnackbarBounds.bottom}) must clear 260.dp IME + 12.dp margin",
            compactImeSnackbarBounds.bottom <= 329.dp,
        )
        assertTrue(
            "Compact LCARS IME snackbar bottom (${compactImeSnackbarBounds.bottom}) must not double-pad above IME",
            compactImeSnackbarBounds.bottom >= 325.dp,
        )

        // 3. Wide LCARS, keyboard closed: snackbar clears navBar without double padding.
        composeRule.runOnUiThread {
            isWide = true
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_lcars_bar").assertDoesNotExist()
        val wideNavSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Wide LCARS snackbar bottom (${wideNavSnackbarBounds.bottom}) must clear 48.dp navBar + 12.dp margin",
            wideNavSnackbarBounds.bottom <= 541.dp,
        )
        assertTrue(
            "Wide LCARS snackbar bottom (${wideNavSnackbarBounds.bottom}) must not double-pad above navBar",
            wideNavSnackbarBounds.bottom >= 537.dp,
        )

        // 4. Wide LCARS, keyboard open: snackbar clears IME without double padding.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val wideImeSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Wide LCARS IME snackbar bottom (${wideImeSnackbarBounds.bottom}) must clear 260.dp IME + 12.dp margin",
            wideImeSnackbarBounds.bottom <= 329.dp,
        )
        assertTrue(
            "Wide LCARS IME snackbar bottom (${wideImeSnackbarBounds.bottom}) must not double-pad above IME",
            wideImeSnackbarBounds.bottom >= 325.dp,
        )
    }

    @Test
    fun shellScaffoldFramePositionsSnackbarAboveBottomBarWideNavBarAndImeWithoutDoublePadding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        val snack = SnackbarHostState()
        var isWide by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            LaunchedEffect(Unit) {
                val _ = snack.showSnackbar(
                    message = "Outfit saved",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    val state = ShellChromeState(
                        title = "Test Region",
                        subtitle = "128, 128, 25",
                        balance = "L$ 0",
                        isWide = isWide,
                        snack = snack,
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                    )
                    ShellScaffoldFrame(
                        state = state,
                        bottomBar = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .safeBottomBarPadding()
                                    .height(56.dp)
                                    .testTag("test_shell_bottom_bar"),
                            )
                        },
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density

        // 1. Compact with visible bottomBar, keyboard closed: snackbar sits directly above bottomBar without double padding.
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        val bottomBarBounds = composeRule.onNodeWithTag("test_shell_bottom_bar").getUnclippedBoundsInRoot()
        val compactSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "ShellScaffoldFrame snackbar bottom (${compactSnackbarBounds.bottom}) must sit above bottomBar top (${bottomBarBounds.top})",
            compactSnackbarBounds.bottom <= bottomBarBounds.top,
        )
        val gapAboveBar = bottomBarBounds.top - compactSnackbarBounds.bottom
        assertTrue(
            "ShellScaffoldFrame snackbar gap above bottomBar ($gapAboveBar) must not double-pad",
            gapAboveBar <= 16.dp,
        )

        // 2. Wide (bottomBar hidden), keyboard closed: snackbar clears navBar without double padding.
        composeRule.runOnUiThread {
            isWide = true
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("test_shell_bottom_bar").assertDoesNotExist()
        val wideSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "ShellScaffoldFrame wide snackbar bottom (${wideSnackbarBounds.bottom}) must clear 48.dp navBar + 12.dp margin",
            wideSnackbarBounds.bottom <= 541.dp,
        )
        assertTrue(
            "ShellScaffoldFrame wide snackbar bottom (${wideSnackbarBounds.bottom}) must not double-pad",
            wideSnackbarBounds.bottom >= 537.dp,
        )

        // 3. Keyboard open (bottomBar hidden): snackbar rises flush above IME without double padding.
        composeRule.runOnUiThread {
            isWide = false
            dispatchInsets(
                view = hostView,
                statusTop = (24f * density).toInt(),
                navBottom = (48f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("test_shell_bottom_bar").assertDoesNotExist()
        val imeSnackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "ShellScaffoldFrame IME snackbar bottom (${imeSnackbarBounds.bottom}) must clear 260.dp IME + 12.dp margin",
            imeSnackbarBounds.bottom <= 329.dp,
        )
        assertTrue(
            "ShellScaffoldFrame IME snackbar bottom (${imeSnackbarBounds.bottom}) must not double-pad above IME",
            imeSnackbarBounds.bottom >= 325.dp,
        )
    }

    @Test
    fun standaloneOverlaySnackbarHostClearsNavBarAndIme() {
        lateinit var hostView: View
        val snack = SnackbarHostState()

        composeRule.setContent {
            hostView = LocalView.current
            LaunchedEffect(Unit) {
                val _ = snack.showSnackbar(
                    message = "Landmark saved",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    LinkpointSnackbarHost(
                        hostState = snack,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                navBottom = (48f * density).toInt(),
                imeBottom = 0,
            )
        }
        composeRule.waitForIdle()

        val navBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Overlay snackbar bottom (${navBounds.bottom}) must clear 48.dp navBar + 12.dp margin",
            navBounds.bottom <= 541.dp,
        )
        assertTrue(
            "Overlay snackbar bottom (${navBounds.bottom}) must not double-pad",
            navBounds.bottom >= 537.dp,
        )

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                navBottom = (48f * density).toInt(),
                imeBottom = (260f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val imeBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Overlay snackbar bottom (${imeBounds.bottom}) must clear 260.dp IME + 12.dp margin",
            imeBounds.bottom <= 329.dp,
        )
        assertTrue(
            "Overlay snackbar bottom (${imeBounds.bottom}) must not double-pad above IME",
            imeBounds.bottom >= 325.dp,
        )
    }

    private fun makeDesktopSafeAreaState(
        app: TestLinkpointApp,
        isWide: Boolean = true,
        isCompactHeight: Boolean = false,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "128, 128, 25",
        balance = "L$ 2,500",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        snack = SnackbarHostState(),
        host = app.host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
        desktopChrome = DesktopChromeState(
            enabled = true,
            clockText = "14:25",
            floaters = defaultDesktopFloaters(),
        ),
        splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
    )

    @Test
    fun desktopMenuBarClearsCaptionBarStatusBarAndSideCutoutsDirectlyAndInDesktopWorkspaceShell() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var useShell by mutableStateOf(false)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    val state = makeDesktopSafeAreaState(app)
                    if (useShell) {
                        DesktopWorkspaceShell(state = state) {
                            Text("Desktop Workspace")
                        }
                    } else {
                        DesktopMenuBar(state = state)
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        for (renderInShell in listOf(false, true)) {
            composeRule.runOnUiThread {
                useShell = renderInShell
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (20f * density).toInt(),
                    captionTop = (44f * density).toInt(),
                    cutoutLeft = (36f * density).toInt(),
                    cutoutRight = (24f * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            val modeLabel = if (renderInShell) "DesktopWorkspaceShell" else "DesktopMenuBar"
            val barBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
            val fileHeaderBounds = composeRule.onNodeWithTag("desktop_menu_header_file").getUnclippedBoundsInRoot()
            val statusBounds = composeRule.onNodeWithTag("desktop_menu_status_strip").getUnclippedBoundsInRoot()

            assertEquals("$modeLabel outer bar must stay full-bleed at top=0", 0f, barBounds.top.value, 1f)
            assertTrue(
                "$modeLabel menu trigger top (${fileHeaderBounds.top}) must clear captionBar (44.dp)",
                fileHeaderBounds.top >= 43.dp,
            )
            assertTrue(
                "$modeLabel menu trigger left (${fileHeaderBounds.left}) must clear start cutout (36.dp)",
                fileHeaderBounds.left >= 35.dp,
            )
            assertTrue(
                "$modeLabel status strip right (${statusBounds.right}) must clear end cutout (24.dp from 400.dp)",
                statusBounds.right <= 377.dp,
            )
        }
    }

    @Test
    fun desktopTaskbarClearsNavBarCutoutsAndImeWithoutStackingDirectlyAndInDesktopShells() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        var mode by mutableStateOf("direct")

        composeRule.setContent {
            hostView = LocalView.current
            val (palette, layout) = when (mode) {
                "winamp" -> Palettes.byKey("winamp_classic") to LayoutPacks.WINAMP
                "win95" -> Palettes.byKey("win95_classic") to LayoutPacks.WIN95
                else -> Palettes.ALL.first() to LayoutPacks.DEFAULT
            }
            LinkpointTheme(palette = palette, layout = layout) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    val state = makeDesktopSafeAreaState(app)
                    when (mode) {
                        "direct" -> Box(Modifier.fillMaxSize()) {
                            DesktopTaskbar(
                                state = state,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }

                        "workspace" -> DesktopWorkspaceShell(state = state) {
                            Text("Desktop Workspace")
                        }

                        "winamp" -> LinkpointNavChromeShell(
                            navChrome = NavChrome.WINAMP_CLASSIC,
                            state = state,
                        ) {
                            Text("Winamp Desktop")
                        }

                        "win95" -> LinkpointNavChromeShell(
                            navChrome = NavChrome.WIN95_CLASSIC,
                            state = state,
                        ) {
                            Text("Win95 Desktop")
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        for (targetMode in listOf("direct", "workspace", "winamp", "win95")) {
            composeRule.runOnUiThread {
                mode = targetMode
            }
            composeRule.waitForIdle()

            // 1. Navigation bar + side cutouts, IME closed
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    navBottom = (48f * density).toInt(),
                    cutoutLeft = (32f * density).toInt(),
                    cutoutRight = (24f * density).toInt(),
                    imeBottom = 0,
                )
            }
            composeRule.waitForIdle()

            val taskbarNavBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
            val chatNavBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_input").getUnclippedBoundsInRoot()
            val dockNavBounds = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getUnclippedBoundsInRoot()

            assertEquals("$targetMode outer taskbar must remain full-bleed at bottom=600", 600f, taskbarNavBounds.bottom.value, 1f)
            assertTrue(
                "$targetMode chat input bottom (${chatNavBounds.bottom}) must clear 48.dp navBar",
                chatNavBounds.bottom <= 553.dp,
            )
            assertTrue(
                "$targetMode chat input left (${chatNavBounds.left}) must clear 32.dp start cutout",
                chatNavBounds.left >= 31.dp,
            )
            assertTrue(
                "$targetMode dock buttons right (${dockNavBounds.right}) must clear 24.dp end cutout",
                dockNavBounds.right <= 377.dp,
            )

            // 2. Navigation bar + IME open: controls lift above 220.dp IME without double-stacking 48.dp navBar
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    navBottom = (48f * density).toInt(),
                    cutoutLeft = (32f * density).toInt(),
                    cutoutRight = (24f * density).toInt(),
                    imeBottom = (220f * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            val chatImeBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_input").getUnclippedBoundsInRoot()
            assertTrue(
                "$targetMode chat input bottom (${chatImeBounds.bottom}) must clear 220.dp IME",
                chatImeBounds.bottom <= 381.dp,
            )
            assertTrue(
                "$targetMode chat input bottom (${chatImeBounds.bottom}) must not double-stack navBar (48.dp) + IME (220.dp)",
                chatImeBounds.bottom >= 355.dp,
            )
        }
    }

    @Test
    fun soundRadarQuickMutePopoverClearsSafeAreaInsetsAndScrollsInCompactLandscape() {
        val boomboxId = UUID.randomUUID()
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = boomboxId.toString(),
                    kind = SoundRadarBlipKind.OBJECT_SOUND,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 5f,
                    intensity = 0.8f,
                    label = "Gesture Boombox",
                    sourceId = boomboxId,
                    mixerSourceKey = boomboxId,
                    looping = true,
                ),
            ),
        )
        val overridesFlow = MutableStateFlow(SoundSourceOverrides())
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 40.dp,
                        hudBottomClearance = 40.dp,
                        sourceOverridesFlow = overridesFlow,
                        onSetSourceGain = { _, _ -> },
                        onToggleSessionMute = {},
                        onOpenMixer = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sound_radar_blip_hit_$boomboxId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG).assertIsDisplayed()

        val dialogDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = dialogDecorView.resources.displayMetrics.density
        val dialogWidthDp = dialogDecorView.width / density
        val dialogHeightDp = dialogDecorView.height / density

        // 1. Safe-area bars & side cutouts
        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (36f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val popoverBounds = composeRule
            .onNodeWithTag(SOUND_RADAR_QUICK_MUTE_POPOVER_TEST_TAG)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "SoundRadarQuickMutePopover top (${popoverBounds.top}) must clear captionBar (44.dp)",
            popoverBounds.top >= 43.dp,
        )
        assertTrue(
            "SoundRadarQuickMutePopover left (${popoverBounds.left}) must clear start cutout (36.dp)",
            popoverBounds.left >= 35.dp,
        )
        assertTrue(
            "SoundRadarQuickMutePopover right (${popoverBounds.right}) must clear end cutout (28.dp from ${dialogWidthDp}dp)",
            popoverBounds.right <= (dialogWidthDp - 27f).dp,
        )
        assertTrue(
            "SoundRadarQuickMutePopover bottom (${popoverBounds.bottom}) must clear navBar (48.dp from ${dialogHeightDp}dp)",
            popoverBounds.bottom <= (dialogHeightDp - 47f).dp,
        )

        // 2. Short vertical budget (simulating compact landscape / open IME): Mute and Open Mixer scroll into view
        val tightImeDp = (dialogHeightDp - 220f).coerceAtLeast(180f)
        composeRule.runOnUiThread {
            dispatchInsets(
                view = dialogDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (36f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
                imeBottom = (tightImeDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag(SOUND_RADAR_QUICK_MUTE_BUTTON_TEST_TAG)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag(SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG)
            .performScrollTo()
            .assertIsDisplayed()
        val openMixerBounds = composeRule
            .onNodeWithTag(SOUND_RADAR_QUICK_MUTE_OPEN_MIXER_TEST_TAG)
            .getBoundsInRoot()
        assertTrue(
            "Open Mixer button bottom (${openMixerBounds.bottom}) must clear IME (${tightImeDp}dp from ${dialogHeightDp}dp)",
            openMixerBounds.bottom <= (dialogHeightDp - tightImeDp + 2f).dp,
        )
    }

    @Test
    fun scriptDebugChannelAndMacroDialogsClearSafeAreaAndImeInsetsAndScroll() {
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    ScriptDebugConsoleSheet(
                        state = ScriptDebugState(),
                        selectedObjectId = null,
                        onSelectObjectTab = {},
                        canInspectObject = { false },
                        onInspectObject = {},
                        onMuteObject = { _, _ -> },
                        onClearObject = {},
                        onClearAll = {},
                        mirrorToLocalChat = false,
                        onToggleMirrorToLocalChat = {},
                        clearOnClose = false,
                        onToggleClearOnClose = {},
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Channel dialog
        val _ = composeRule.onNodeWithTag("script_debug_channel_pill").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("script_debug_channel_dialog").assertIsDisplayed()

        val channelDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density = channelDecorView.resources.displayMetrics.density
        val dialogWidthDp = channelDecorView.width / density
        val dialogHeightDp = channelDecorView.height / density

        composeRule.runOnUiThread {
            dispatchInsets(
                view = channelDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (36f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val channelInputNavBounds = composeRule
            .onNodeWithTag("script_debug_channel_input")
            .getUnclippedBoundsInRoot()
        val channelApplyNavBounds = composeRule
            .onNodeWithTag("script_debug_channel_apply")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Channel input left (${channelInputNavBounds.left}) must clear start cutout (36.dp)",
            channelInputNavBounds.left >= 35.dp,
        )
        assertTrue(
            "Channel input right (${channelInputNavBounds.right}) must clear end cutout (28.dp from ${dialogWidthDp}dp)",
            channelInputNavBounds.right <= (dialogWidthDp - 27f).dp,
        )
        assertTrue(
            "Channel apply bottom (${channelApplyNavBounds.bottom}) must clear navBar (48.dp from ${dialogHeightDp}dp)",
            channelApplyNavBounds.bottom <= (dialogHeightDp - 47f).dp,
        )

        val channelImeDp = (dialogHeightDp - 220f).coerceAtLeast(200f)
        composeRule.runOnUiThread {
            dispatchInsets(
                view = channelDecorView,
                statusTop = (24f * density).toInt(),
                captionTop = (44f * density).toInt(),
                navBottom = (48f * density).toInt(),
                cutoutLeft = (36f * density).toInt(),
                cutoutRight = (28f * density).toInt(),
                imeBottom = (channelImeDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("script_debug_channel_input")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("script_debug_channel_apply")
            .assertIsDisplayed()
        val channelApplyImeBounds = composeRule
            .onNodeWithTag("script_debug_channel_apply")
            .getBoundsInRoot()
        assertTrue(
            "Channel apply bottom (${channelApplyImeBounds.bottom}) must clear IME (${channelImeDp}dp from ${dialogHeightDp}dp)",
            channelApplyImeBounds.bottom <= (dialogHeightDp - channelImeDp + 2f).dp,
        )

        val _ = composeRule.onNodeWithTag("script_debug_channel_cancel").performClick()
        composeRule.waitForIdle()

        // 2. Save Macro dialog
        val _ = composeRule.onNodeWithTag("script_debug_macro_save_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("script_debug_macro_dialog").assertIsDisplayed()

        val macroDecorView = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val macroDensity = macroDecorView.resources.displayMetrics.density
        val macroWidthDp = macroDecorView.width / macroDensity
        val macroHeightDp = macroDecorView.height / macroDensity
        val macroImeDp = (macroHeightDp - 220f).coerceAtLeast(200f)

        composeRule.runOnUiThread {
            dispatchInsets(
                view = macroDecorView,
                statusTop = (24f * macroDensity).toInt(),
                captionTop = (44f * macroDensity).toInt(),
                navBottom = (48f * macroDensity).toInt(),
                cutoutLeft = (36f * macroDensity).toInt(),
                cutoutRight = (28f * macroDensity).toInt(),
                imeBottom = (macroImeDp * macroDensity).toInt(),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("script_debug_macro_label_input")
            .performScrollTo()
            .assertIsDisplayed()
        val macroLabelBounds = composeRule
            .onNodeWithTag("script_debug_macro_label_input")
            .getBoundsInRoot()
        assertTrue(
            "Macro label input top (${macroLabelBounds.top}) must clear captionBar (44.dp)",
            macroLabelBounds.top >= 43.dp,
        )
        assertTrue(
            "Macro label input left (${macroLabelBounds.left}) must clear start cutout (36.dp)",
            macroLabelBounds.left >= 35.dp,
        )
        assertTrue(
            "Macro label input right (${macroLabelBounds.right}) must clear end cutout (28.dp from ${macroWidthDp}dp)",
            macroLabelBounds.right <= (macroWidthDp - 27f).dp,
        )

        val _ = composeRule
            .onNodeWithTag("script_debug_macro_payload_input")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("script_debug_macro_confirm_save")
            .assertIsDisplayed()
        val macroConfirmBounds = composeRule
            .onNodeWithTag("script_debug_macro_confirm_save")
            .getBoundsInRoot()
        assertTrue(
            "Macro confirm button bottom (${macroConfirmBounds.bottom}) must clear IME (${macroImeDp}dp from ${macroHeightDp}dp)",
            macroConfirmBounds.bottom <= (macroHeightDp - macroImeDp + 2f).dp,
        )
    }

    @Test
    fun modalHostsPreserveDefaultCleanCallerBehaviorAndAvoidSoftKeyDoublePadding() {
        lateinit var hostView: View
        var mode by mutableStateOf("accessible_default")
        val keypadSoftKeyHost = SoftKeyHost()

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                when (mode) {
                    "accessible_default" -> AccessibleModalOverlayHost(
                        paneTitle = "Clean Caller Overlay",
                        onDismiss = {},
                    ) { _, _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("clean_accessible_content"),
                        )
                    }

                    "themed_modal_default" -> ThemedModalDialog(
                        onDismissRequest = {},
                        paneTitle = "Clean Caller Modal",
                    ) { _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("clean_themed_modal_content"),
                        )
                    }

                    "themed_modal_safe_area_ime" -> ThemedModalDialog(
                        onDismissRequest = {},
                        paneTitle = "Opt-In Safe Area Modal",
                        applySafeAreaInsets = true,
                        applyImePadding = true,
                    ) { _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("opt_in_themed_modal_content"),
                        )
                    }

                    "accessible_keypad_safe_area" -> {
                        CompositionLocalProvider(
                            LocalKeypadMode provides KeypadModeState(developerOverride = KeypadModeOverride.FORCE_ON),
                            LocalSoftKeyRegistry provides keypadSoftKeyHost,
                        ) {
                            AccessibleModalOverlayHost(
                                paneTitle = "Keypad Safe Area Overlay",
                                onDismiss = {},
                                applySafeAreaPadding = true,
                            ) { _, _ ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("keypad_safe_area_content"),
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Default AccessibleModalOverlayHost (applySafeAreaPadding = false) does not pad clean sibling callers.
        val accessibleDecor = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density1 = accessibleDecor.resources.displayMetrics.density
        val width1 = accessibleDecor.width / density1
        val height1 = accessibleDecor.height / density1
        composeRule.runOnUiThread {
            dispatchInsets(
                view = accessibleDecor,
                captionTop = (44f * density1).toInt(),
                navBottom = (48f * density1).toInt(),
                cutoutLeft = (36f * density1).toInt(),
                cutoutRight = (28f * density1).toInt(),
            )
        }
        composeRule.waitForIdle()

        val cleanAccessibleBounds = composeRule
            .onNodeWithTag("clean_accessible_content")
            .getUnclippedBoundsInRoot()
        assertEquals(0f, cleanAccessibleBounds.top.value, 1f)
        assertEquals(0f, cleanAccessibleBounds.left.value, 1f)
        assertEquals(width1, cleanAccessibleBounds.right.value, 1f)
        assertEquals(height1, cleanAccessibleBounds.bottom.value, 1f)

        // 2. Default ThemedModalDialog (applySafeAreaInsets = false, applyImePadding = false) stays full-bleed.
        composeRule.runOnUiThread { mode = "themed_modal_default" }
        composeRule.waitForIdle()
        val themedDecor = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density2 = themedDecor.resources.displayMetrics.density
        val width2 = themedDecor.width / density2
        val height2 = themedDecor.height / density2
        composeRule.runOnUiThread {
            dispatchInsets(
                view = themedDecor,
                captionTop = (44f * density2).toInt(),
                navBottom = (48f * density2).toInt(),
                cutoutLeft = (36f * density2).toInt(),
                cutoutRight = (28f * density2).toInt(),
                imeBottom = (180f * density2).toInt(),
            )
        }
        composeRule.waitForIdle()

        val cleanThemedBounds = composeRule
            .onNodeWithTag("clean_themed_modal_content")
            .getUnclippedBoundsInRoot()
        assertEquals(0f, cleanThemedBounds.top.value, 1f)
        assertEquals(0f, cleanThemedBounds.left.value, 1f)
        assertEquals(width2, cleanThemedBounds.right.value, 1f)
        assertEquals(height2, cleanThemedBounds.bottom.value, 1f)

        // 2b. Opt-in ThemedModalDialog (applySafeAreaInsets = true, applyImePadding = true) clears cutouts, captionBar, and IME without double-counting navBar.
        composeRule.runOnUiThread { mode = "themed_modal_safe_area_ime" }
        composeRule.waitForIdle()
        val optInThemedDecor = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density2b = optInThemedDecor.resources.displayMetrics.density
        val width2b = optInThemedDecor.width / density2b
        val height2b = optInThemedDecor.height / density2b
        composeRule.runOnUiThread {
            dispatchInsets(
                view = optInThemedDecor,
                captionTop = (44f * density2b).toInt(),
                navBottom = (48f * density2b).toInt(),
                cutoutLeft = (36f * density2b).toInt(),
                cutoutRight = (28f * density2b).toInt(),
                imeBottom = (180f * density2b).toInt(),
            )
        }
        composeRule.waitForIdle()

        val optInThemedBounds = composeRule
            .onNodeWithTag("opt_in_themed_modal_content")
            .getUnclippedBoundsInRoot()
        assertEquals(44f, optInThemedBounds.top.value, 2f)
        assertEquals(36f, optInThemedBounds.left.value, 2f)
        assertEquals(width2b - 28f, optInThemedBounds.right.value, 2f)
        assertEquals(height2b - 180f, optInThemedBounds.bottom.value, 2f)

        // 3. Keypad mode with ModalSoftKeyBar does not double-stack bottom navBar inset.
        composeRule.runOnUiThread { mode = "accessible_keypad_safe_area" }
        composeRule.waitForIdle()
        val keypadDecor = ShadowDialog.getLatestDialog()?.window?.decorView ?: hostView
        val density3 = keypadDecor.resources.displayMetrics.density
        val width3 = keypadDecor.width / density3
        composeRule.runOnUiThread {
            dispatchInsets(
                view = keypadDecor,
                captionTop = (44f * density3).toInt(),
                navBottom = (48f * density3).toInt(),
                cutoutLeft = (36f * density3).toInt(),
                cutoutRight = (28f * density3).toInt(),
            )
        }
        composeRule.waitForIdle()

        val keypadContentBounds = composeRule
            .onNodeWithTag("keypad_safe_area_content")
            .getUnclippedBoundsInRoot()
        val softKeyBarBounds = composeRule
            .onNodeWithTag("modal_soft_key_bar")
            .getUnclippedBoundsInRoot()
        assertEquals(44f, keypadContentBounds.top.value, 2f)
        assertEquals(36f, keypadContentBounds.left.value, 2f)
        assertEquals(width3 - 28f, keypadContentBounds.right.value, 2f)
        assertEquals(
            "Content bottom (${keypadContentBounds.bottom}) must meet ModalSoftKeyBar top (${softKeyBarBounds.top}) without double-stacking navBar",
            softKeyBarBounds.top.value,
            keypadContentBounds.bottom.value,
            2f,
        )
    }
}
