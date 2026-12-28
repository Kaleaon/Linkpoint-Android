package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Compose Robolectric tests verifying that in BOOK posture:
 * - [SubViewBarHost] (top and Pip-Boy bottom bars) clamps to the leading book pane minus any
 *   active start rail in both LTR and RTL, keeping every tab clear of the vertical hinge and
 *   enabling horizontal scrolling when tabs exceed the clamped pane width.
 * - Expanded [PipBoyTelemetryStrip] in [PipBoyConsoleShell] aligns to the leading pane and stops
 *   at or before the vertical hinge on 600–839dp book foldables.
 * - [OrbitalHudShell] wide World canopy stays clamped clear of the vertical hinge even when the
 *   split cockpit is collapsed (`isSplitCockpitOpen = false`, `splitMode = SplitCockpitMode.NONE`).
 * - Flat layouts remain unclamped with zero regressions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w720dp-h900dp-port")
class BookPostureSubViewAndShellChromeClampingRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testApp(): TestLinkpointApp = ApplicationProvider.getApplicationContext()

    private fun buildCenteredBookPosture(
        viewportWidthDp: Int,
        viewportHeightDp: Int,
        density: Float,
        hingeWidthDp: Float = 16f,
    ): WindowPostureState {
        val hingeLeftPx = ((viewportWidthDp * 0.5f - hingeWidthDp * 0.5f) * density).toInt()
        val hingeRightPx = ((viewportWidthDp * 0.5f + hingeWidthDp * 0.5f) * density).toInt()
        val heightPx = (viewportHeightDp * density).toInt()
        return WindowPostureState(
            kind = DevicePostureKind.BOOK,
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
            hingeBoundsPx = HingeBoundsPx(
                left = hingeLeftPx,
                top = 0,
                right = hingeRightPx,
                bottom = heightPx,
            ),
        )
    }

    private fun assertDisjointFromHinge(
        label: String,
        bounds: DpRect,
        hingeLeftDp: Float,
        hingeRightDp: Float,
        layoutDirection: LayoutDirection,
    ) {
        if (layoutDirection == LayoutDirection.Ltr) {
            assertTrue(
                "$label ($bounds) in LTR must stop at or before hinge left (${hingeLeftDp}dp)",
                bounds.right.value <= hingeLeftDp + 1.5f,
            )
        } else {
            assertTrue(
                "$label ($bounds) in RTL must start at or after hinge right (${hingeRightDp}dp)",
                bounds.left.value >= hingeRightDp - 1.5f,
            )
        }
    }

    @Composable
    private fun makeShellState(
        pack: LayoutPack,
        isWide: Boolean,
        viewportWidthDp: Dp,
        selected: NavDestination,
        splitMode: SplitCockpitMode = SplitCockpitMode.NONE,
        isSplitCockpitOpen: Boolean = false,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = false,
        viewportWidthDp = viewportWidthDp,
        splitMode = splitMode,
        isSplitCockpitOpen = isSplitCockpitOpen,
        snack = remember { SnackbarHostState() },
        host = testApp().host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
    )

    @Test
    fun bookPosture720dp_subViewBarHost_clampedToLeadingPane_ltrAndRtl() {
        val host = testApp().host
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var screenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_CHAT)

        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(720, 900, density)
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("midnight_slate"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    var leadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                    ) {
                        val bookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(
                            useStartRail = false,
                            leadingOffsetDp = leadingOffsetDp,
                        )
                        Column(Modifier.fillMaxSize()) {
                            SubViewBarHost(
                                host = host,
                                screenKey = screenKey,
                                bookMaxWidthDp = bookMaxWidthDp,
                            )
                        }
                    }
                }
            }
        }

        val destinationsToVerify = listOf(
            ScreenSubViewRegistry.SCREEN_CHAT to listOf("chat_tab_local", "chat_tab_messages", "chat_tab_groups"),
            ScreenSubViewRegistry.SCREEN_INVENTORY to listOf("inventory_tab_all", "inventory_tab_recent"),
            ScreenSubViewRegistry.SCREEN_PARCEL to listOf("parcel_tab_general", "parcel_tab_objects"),
        )

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            for ((key, tabTags) in destinationsToVerify) {
                composeRule.runOnUiThread {
                    direction = dir
                    screenKey = key
                }
                composeRule.waitForIdle()

                val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").getUnclippedBoundsInRoot()
                assertDisjointFromHinge("SubViewBarHost($key)", barBounds, 352f, 368f, dir)
                assertTrue(
                    "SubViewBarHost($key) width (${barBounds.width}) must not exceed leading pane 352dp",
                    barBounds.width.value <= 352f + 1.5f,
                )
                tabTags.forEach { tag ->
                    val tabBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                    assertDisjointFromHinge("Tab($tag)", tabBounds, 352f, 368f, dir)
                }
            }
        }

        // Inventory has 4 tabs on a 352dp clamped book pane — horizontal scrolling must be enabled.
        composeRule.runOnUiThread {
            direction = LayoutDirection.Ltr
            screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY
        }
        composeRule.waitForIdle()
        val hasHorizontalScroll = composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy))
            .fetchSemanticsNodes()
            .isNotEmpty()
        assertTrue(
            "Clamped SubViewBarHost on 352dp leading pane must enable horizontal scrolling",
            hasHorizontalScroll,
        )
    }

    @Test
    fun bookPosture840dpWithStartRail_subViewBarHost_subtractsStartRailWidth_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w840dp-h600dp-land")
        val host = testApp().host
        var direction by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(840, 600, density)
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("midnight_slate"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Row(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .width(84.dp)
                                .fillMaxHeight()
                                .testTag("test_start_rail"),
                        )
                        var leadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                        ) {
                            val bookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(
                                useStartRail = true,
                                leadingOffsetDp = leadingOffsetDp,
                            )
                            Column(Modifier.fillMaxSize()) {
                                SubViewBarHost(
                                    host = host,
                                    screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                                    bookMaxWidthDp = bookMaxWidthDp,
                                )
                            }
                        }
                    }
                }
            }
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { direction = dir }
            composeRule.waitForIdle()

            val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").getUnclippedBoundsInRoot()
            assertDisjointFromHinge("Wide SubViewBarHost", barBounds, 412f, 428f, dir)
            assertTrue(
                "Wide SubViewBarHost width (${barBounds.width}) must fit inside 412dp - 84dp = 328dp",
                barBounds.width.value <= 328f + 1.5f,
            )
        }
    }

    @Test
    fun bookPosture720dp_pipBoyBottomSubViewBar_clampedToLeadingPane() {
        val host = testApp().host
        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(720, 900, density)
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy_green"),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    val state = makeShellState(
                        pack = LayoutPacks.PIP_BOY,
                        isWide = false,
                        viewportWidthDp = 720.dp,
                        selected = NavDestination.CHAT,
                    )
                    PipBoyConsoleShell(state = state) {
                        var leadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                        ) {
                            val bookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(
                                useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
                                leadingOffsetDp = leadingOffsetDp,
                            )
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f).fillMaxWidth())
                                Box(
                                    modifier = (bookMaxWidthDp?.let { Modifier.widthIn(max = it) } ?: Modifier)
                                        .fillMaxWidth()
                                        .testTag("shell_pipboy_bottom_subview_bar"),
                                ) {
                                    SubViewBarHost(
                                        host = host,
                                        screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                                        bookMaxWidthDp = bookMaxWidthDp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bottomBarBounds = composeRule.onNodeWithTag("shell_pipboy_bottom_subview_bar").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("PipBoy bottom sub-view bar", bottomBarBounds, 352f, 368f, LayoutDirection.Ltr)
        val segmentedBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("PipBoy bottom segmented bar", segmentedBounds, 352f, 368f, LayoutDirection.Ltr)
    }

    @Test
    fun bookPosture720dp_pipBoyCompactWorldExpandedTelemetryStrip_clampedToLeadingPane_ltrAndRtl() {
        val showTelemetryDesc = testApp().getString(R.string.shell_pipboy_telemetry_show)
        var direction by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(720, 900, density)
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy_green"),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    val state = makeShellState(
                        pack = LayoutPacks.PIP_BOY,
                        isWide = false,
                        viewportWidthDp = 720.dp,
                        selected = NavDestination.WORLD,
                        splitMode = SplitCockpitMode.BOOK,
                        isSplitCockpitOpen = true,
                    )
                    PipBoyConsoleShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Expand the floating Pip-Boy telemetry strip in compact World mode.
        val _ = composeRule.onNodeWithContentDescription(showTelemetryDesc).performClick()
        composeRule.waitForIdle()

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { direction = dir }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").assertIsDisplayed()
            val telemetryBounds = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
            assertDisjointFromHinge("Expanded PipBoyTelemetryStrip", telemetryBounds, 352f, 368f, dir)
            assertTrue(
                "Expanded PipBoyTelemetryStrip width (${telemetryBounds.width}) must fit inside 352dp leading pane",
                telemetryBounds.width.value <= 352f + 1.5f,
            )
        }
    }

    @Test
    fun bookPosture840dp_orbitalHudShellWideCanopy_clampedWhenSplitCockpitCollapsed() {
        RuntimeEnvironment.setQualifiers("w840dp-h600dp-land")
        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(840, 600, density)
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(
                    palette = Palettes.byKey("midnight_slate"),
                    layout = LayoutPacks.ORBITAL,
                ) {
                    val state = makeShellState(
                        pack = LayoutPacks.ORBITAL,
                        isWide = true,
                        viewportWidthDp = 840.dp,
                        selected = NavDestination.WORLD,
                        splitMode = SplitCockpitMode.NONE,
                        isSplitCockpitOpen = false,
                    )
                    OrbitalHudShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("Collapsed Orbital wide canopy", canopyBounds, 412f, 428f, LayoutDirection.Ltr)
    }

    @Test
    fun flatPosture720dp_subViewBarAndPipBoyTelemetryStrip_remainUnclamped() {
        val host = testApp().host
        val showTelemetryDesc = testApp().getString(R.string.shell_pipboy_telemetry_show)
        var observedBookMaxWidth: Dp? = 1.dp

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                LinkpointTheme(
                    palette = Palettes.byKey("pipboy_green"),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    val state = makeShellState(
                        pack = LayoutPacks.PIP_BOY,
                        isWide = false,
                        viewportWidthDp = 720.dp,
                        selected = NavDestination.WORLD,
                    )
                    PipBoyConsoleShell(state = state) {
                        observedBookMaxWidth = rememberSubViewBarBookMaxWidthDp(useStartRail = false)
                        Column(Modifier.fillMaxSize()) {
                            SubViewBarHost(
                                host = host,
                                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                                bookMaxWidthDp = observedBookMaxWidth,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNull("Flat posture must return null book clamp width", observedBookMaxWidth)
        val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Flat SubViewBarHost width (${barBounds.width}) should span full 720dp viewport",
            barBounds.width.value >= 680f,
        )

        val _ = composeRule.onNodeWithContentDescription(showTelemetryDesc).performClick()
        composeRule.waitForIdle()
        val telemetryBounds = composeRule.onNodeWithTag("shell_pipboy_telemetry_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Flat PipBoyTelemetryStrip width (${telemetryBounds.width}) should span full 720dp viewport",
            telemetryBounds.width.value >= 680f,
        )
    }

    private fun seedGlobalBarsAndParcelAudio(host: app.linkpoint.viewer.ViewerHost) {
        host.session.lovense.setEnabled(true)
        val intercepted = host.session.lovense.handleOwnerSay(
            objectId = UUID.randomUUID(),
            objectName = "Interactive Sofa",
            ownerId = UUID.randomUUID(),
            ownerName = "Club Host",
            rawMessage = """{"command":"Function","action":"Vibrate:12","timeSec":4}""",
        )
        assertTrue("Expected Lovense OwnerSay prompt to be intercepted", intercepted)
        host.parcelAudio.setCustomMusicUrl("https://stream.example.test/non-world-book.mp3")
    }

    @Test
    fun bookPosture720dp_globalTopBarsAndNonWorldParcelAudioBar_clampedToLeadingPane_ltrAndRtl() {
        val host = testApp().host
        seedGlobalBarsAndParcelAudio(host)
        var direction by mutableStateOf(LayoutDirection.Ltr)

        try {
            composeRule.setContent {
                val density = LocalDensity.current.density
                val posture = buildCenteredBookPosture(720, 900, density)
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalLayoutDirection provides direction,
                ) {
                    LinkpointTheme(
                        palette = Palettes.byKey("midnight_slate"),
                        layout = LayoutPacks.M3_EXPRESSIVE,
                    ) {
                        var leadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                        ) {
                            val bookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(
                                useStartRail = false,
                                leadingOffsetDp = leadingOffsetDp,
                            )
                            val bookBarModifier = bookMaxWidthDp?.let { Modifier.widthIn(max = it) } ?: Modifier
                            Column(Modifier.fillMaxSize()) {
                                FavoritesBar(host = host, modifier = bookBarModifier)
                                LovenseConsentBanner(host = host, modifier = bookBarModifier)
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    ShellBodyWithOverlayInsets(
                                        host = host,
                                        destination = NavDestination.CHAT,
                                        shellHeight = 900.dp,
                                    ) {
                                        Box(Modifier.fillMaxSize())
                                    }
                                }
                            }
                        }
                    }
                }
            }

            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread { direction = dir }
                composeRule.waitForIdle()

                for (tag in listOf("favorites_bar", "lovense_consent_banner", "parcel_audio_bar")) {
                    val bounds = composeRule.onNodeWithTag(tag)
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertDisjointFromHinge("720dp $tag", bounds, 352f, 368f, dir)
                    assertTrue(
                        "720dp $tag width (${bounds.width}) must not exceed leading pane 352dp",
                        bounds.width.value <= 352f + 1.5f,
                    )
                }
            }
        } finally {
            host.session.lovense.setEnabled(false)
        }
    }

    @Test
    fun bookPosture840dpWithStartRail_globalTopBarsAndNonWorldParcelAudioBar_subtractStartRail_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w840dp-h600dp-land")
        val host = testApp().host
        seedGlobalBarsAndParcelAudio(host)
        var direction by mutableStateOf(LayoutDirection.Ltr)

        try {
            composeRule.setContent {
                val density = LocalDensity.current.density
                val posture = buildCenteredBookPosture(840, 600, density)
                val railPolicy = ShellCompactHeightPolicy(
                    isCompactHeight = false,
                    useStartRail = true,
                    hideBottomBar = true,
                    collapseHeaderToSingleLine = false,
                    mergeHeaderIntoRail = false,
                )
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalLayoutDirection provides direction,
                    LocalShellCompactHeightPolicy provides railPolicy,
                ) {
                    LinkpointTheme(
                        palette = Palettes.byKey("midnight_slate"),
                        layout = LayoutPacks.M3_EXPRESSIVE,
                    ) {
                        Row(Modifier.fillMaxSize()) {
                            Box(
                                Modifier
                                    .width(84.dp)
                                    .fillMaxHeight()
                                    .testTag("test_start_rail"),
                            )
                            var leadingOffsetDp by remember { mutableStateOf<Dp?>(null) }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .trackLeadingWindowOffset { if (leadingOffsetDp != it) leadingOffsetDp = it },
                            ) {
                                val bookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(
                                    useStartRail = true,
                                    leadingOffsetDp = leadingOffsetDp,
                                )
                                val bookBarModifier = bookMaxWidthDp?.let { Modifier.widthIn(max = it) } ?: Modifier
                                Column(Modifier.fillMaxSize()) {
                                    FavoritesBar(host = host, modifier = bookBarModifier)
                                    LovenseConsentBanner(host = host, modifier = bookBarModifier)
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        ShellBodyWithOverlayInsets(
                                            host = host,
                                            destination = NavDestination.CHAT,
                                            shellHeight = 600.dp,
                                        ) {
                                            Box(Modifier.fillMaxSize())
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread { direction = dir }
                composeRule.waitForIdle()

                for (tag in listOf("favorites_bar", "lovense_consent_banner", "parcel_audio_bar")) {
                    val bounds = composeRule.onNodeWithTag(tag)
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertDisjointFromHinge("840dp rail $tag", bounds, 412f, 428f, dir)
                    assertTrue(
                        "840dp rail $tag width (${bounds.width}) must fit inside 412dp - 84dp = 328dp",
                        bounds.width.value <= 328f + 1.5f,
                    )
                }
            }
        } finally {
            host.session.lovense.setEnabled(false)
        }
    }

    @Test
    fun bookPosture840dpWithFloatingOverlayStartInset_nonWorldParcelAudioBar_clampedToLeadingPane_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w840dp-h600dp-land")
        val host = testApp().host
        host.parcelAudio.setCustomMusicUrl("https://stream.example.test/non-world-overlay-book.mp3")
        var direction by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(840, 600, density)
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
                LocalShellOverlayInsets provides PaddingValues(start = 88.dp),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("midnight_slate"),
                    layout = LayoutPacks.LIQUID_GLASS,
                ) {
                    ShellBodyWithOverlayInsets(
                        host = host,
                        destination = NavDestination.CHAT,
                        shellHeight = 600.dp,
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { direction = dir }
            composeRule.waitForIdle()

            val bounds = composeRule.onNodeWithTag("parcel_audio_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertDisjointFromHinge("840dp floating-overlay parcel_audio_bar", bounds, 412f, 428f, dir)
            assertTrue(
                "840dp floating-overlay parcel_audio_bar width (${bounds.width}) must fit inside 412dp - 88dp = 324dp",
                bounds.width.value <= 324f + 1.5f,
            )
        }
    }

    @Test
    fun flatPosture720dp_globalTopBarsAndNonWorldParcelAudioBar_remainUnclamped() {
        val host = testApp().host
        seedGlobalBarsAndParcelAudio(host)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWindowPosture provides WindowPostureState.FLAT) {
                    LinkpointTheme(
                        palette = Palettes.byKey("midnight_slate"),
                        layout = LayoutPacks.M3_EXPRESSIVE,
                    ) {
                        val bookMaxWidthDp = rememberSubViewBarBookMaxWidthDp(useStartRail = false)
                        val bookBarModifier = bookMaxWidthDp?.let { Modifier.widthIn(max = it) } ?: Modifier
                        Column(Modifier.fillMaxSize()) {
                            FavoritesBar(host = host, modifier = bookBarModifier)
                            LovenseConsentBanner(host = host, modifier = bookBarModifier)
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                ShellBodyWithOverlayInsets(
                                    host = host,
                                    destination = NavDestination.CHAT,
                                    shellHeight = 900.dp,
                                ) {
                                    Box(Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            for (tag in listOf("favorites_bar", "lovense_consent_banner", "parcel_audio_bar")) {
                val bounds = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Flat $tag width (${bounds.width}) should span full 720dp viewport",
                    bounds.width.value >= 680f,
                )
            }
        } finally {
            host.session.lovense.setEnabled(false)
        }
    }

    private fun dispatchWindowInsets(
        view: View,
        statusTopPx: Int = 0,
        cutoutLeftPx: Int = 0,
        cutoutRightPx: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTopPx, 0, 0))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeftPx, 0, cutoutRightPx, 0),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    fun bookPosture960dpWithStartRail_shellTopBarFrame_clampsTo392dpAndPublishesLocalMaxWidth_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w960dp-h700dp-land")
        val host = testApp().host
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var publishedMaxWidthDp: Dp? = null

        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(
                viewportWidthDp = 960,
                viewportHeightDp = 700,
                density = density,
                hingeWidthDp = 0f,
            )
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 960.dp,
                posture = posture,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
                LocalShellCompactHeightPolicy provides compactPolicy,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("midnight_slate"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Row(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .width(88.dp)
                                .fillMaxHeight()
                                .testTag("wide_book_start_rail"),
                        )
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            ShellTopBarFrame(
                                host = host,
                                modifier = Modifier.testTag("wide_book_top_bar_frame"),
                            ) {
                                publishedMaxWidthDp = LocalShellTopBarMaxWidthDp.current
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("wide_book_top_bar_content"),
                                )
                            }
                        }
                    }
                }
            }
        }

        for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnUiThread { direction = dir }
            composeRule.waitForIdle()

            val frameBounds = composeRule.onNodeWithTag("wide_book_top_bar_frame").getUnclippedBoundsInRoot()
            assertDisjointFromHinge("ShellTopBarFrame($dir)", frameBounds, 472f, 488f, dir)
            assertEquals(
                "ShellTopBarFrame width in $dir must equal 472dp - 88dp = 384dp",
                384f,
                frameBounds.width.value,
                1.5f,
            )
            assertEquals(
                "LocalShellTopBarMaxWidthDp in $dir must publish 384dp",
                384f,
                publishedMaxWidthDp?.value ?: -1f,
                1.5f,
            )
        }
    }

    @Test
    fun bookPosture960dp_shellTopBarFrame_omitsTrailingSafeAreaPaddingAgainstHinge_withAndWithoutStartRail() {
        RuntimeEnvironment.setQualifiers("w960dp-h700dp-land")
        val host = testApp().host
        var useStartRail by mutableStateOf(true)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(
                viewportWidthDp = 960,
                viewportHeightDp = 700,
                density = density,
            )
            val compactPolicy = ShellCompactHeightPolicy(
                isCompactHeight = false,
                useStartRail = useStartRail,
                hideBottomBar = useStartRail,
                collapseHeaderToSingleLine = false,
                mergeHeaderIntoRail = false,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalShellCompactHeightPolicy provides compactPolicy,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("midnight_slate"),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Row(Modifier.fillMaxSize()) {
                        if (useStartRail) {
                            Box(
                                Modifier
                                    .width(88.dp)
                                    .fillMaxHeight(),
                            )
                        }
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            ShellTopBarFrame(
                                host = host,
                                modifier = Modifier.testTag("inset_book_top_bar_frame"),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("inset_book_top_bar_content"),
                                )
                            }
                        }
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTopPx = (24f * density).toInt(),
                cutoutLeftPx = (36f * density).toInt(),
                cutoutRightPx = (32f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        // With start rail: Top applied, Start omitted (already consumed by rail), End omitted beside hinge.
        val railContentBounds = composeRule.onNodeWithTag("inset_book_top_bar_content").getUnclippedBoundsInRoot()
        assertTrue(
            "Top bar content top (${railContentBounds.top}) must clear 24dp status bar",
            railContentBounds.top >= 23.dp,
        )
        assertEquals(
            "With start rail, top bar content left must start immediately after 88dp rail without start cutout",
            88f,
            railContentBounds.left.value,
            1.5f,
        )
        assertEquals(
            "With start rail, top bar content right must reach 472dp hinge edge with zero trailing safe-area padding",
            472f,
            railContentBounds.right.value,
            1.5f,
        )

        // Without start rail: Top + Start applied, End still omitted beside hinge.
        composeRule.runOnUiThread { useStartRail = false }
        composeRule.waitForIdle()
        val noRailContentBounds = composeRule.onNodeWithTag("inset_book_top_bar_content").getUnclippedBoundsInRoot()
        assertTrue(
            "Without start rail, top bar content top (${noRailContentBounds.top}) must clear 24dp status bar",
            noRailContentBounds.top >= 23.dp,
        )
        assertTrue(
            "Without start rail, top bar content left (${noRailContentBounds.left}) must clear 36dp start cutout",
            noRailContentBounds.left >= 35.dp,
        )
        assertEquals(
            "Without start rail, top bar content right must reach 472dp hinge edge with zero trailing safe-area padding",
            472f,
            noRailContentBounds.right.value,
            1.5f,
        )
    }

    @Test
    fun bookPosture960dp_orbitalHudShellNonWorld_keepsBalancePillVisibleWithoutDoubleSubtraction() {
        RuntimeEnvironment.setQualifiers("w960dp-h700dp-land")
        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(
                viewportWidthDp = 960,
                viewportHeightDp = 700,
                density = density,
                hingeWidthDp = 0f,
            )
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 960.dp,
                posture = posture,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalShellCompactHeightPolicy provides compactPolicy,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("midnight_slate"),
                    layout = LayoutPacks.ORBITAL,
                ) {
                    val state = makeShellState(
                        pack = LayoutPacks.ORBITAL,
                        isWide = true,
                        viewportWidthDp = 960.dp,
                        selected = NavDestination.CHAT,
                    )
                    OrbitalHudShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("Orbital non-world canopy", canopyBounds, 480f, 480f, LayoutDirection.Ltr)
        val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertIsDisplayed()
    }

    @Test
    fun bookPosture960dp_lcarsSplitFrameShell_keepsBalancePillVisibleWithoutDoubleSubtraction() {
        RuntimeEnvironment.setQualifiers("w960dp-h700dp-land")
        composeRule.setContent {
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(
                viewportWidthDp = 960,
                viewportHeightDp = 700,
                density = density,
                hingeWidthDp = 0f,
            )
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 960.dp,
                posture = posture,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalShellCompactHeightPolicy provides compactPolicy,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("lcars_classic"),
                    layout = LayoutPacks.LCARS,
                ) {
                    val state = makeShellState(
                        pack = LayoutPacks.LCARS,
                        isWide = true,
                        viewportWidthDp = 960.dp,
                        selected = NavDestination.CHAT,
                    )
                    LcarsSplitFrameShell(state = state, host = state.host) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val lcarsBarBounds = composeRule.onNodeWithTag("shell_lcars_top_bar_frame").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("LCARS top bar frame", lcarsBarBounds, 480f, 480f, LayoutDirection.Ltr)
        val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertIsDisplayed()
    }

    @Test
    fun bookPosture840dp_lcarsSplitFrameShell_clampsTopBarTo420dpOnFrameOneWithoutRailJump() {
        RuntimeEnvironment.setQualifiers("w840dp-h700dp-land")
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                val density = LocalDensity.current.density
                val posture = buildCenteredBookPosture(
                    viewportWidthDp = 840,
                    viewportHeightDp = 700,
                    density = density,
                    hingeWidthDp = 0f,
                )
                val compactPolicy = resolveShellCompactHeightPolicy(
                    isWide = true,
                    isCompactHeight = false,
                    windowWidthDp = 840.dp,
                    posture = posture,
                )
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalShellCompactHeightPolicy provides compactPolicy,
                ) {
                    LinkpointTheme(
                        palette = Palettes.byKey("lcars_classic"),
                        layout = LayoutPacks.LCARS,
                    ) {
                        val state = makeShellState(
                            pack = LayoutPacks.LCARS,
                            isWide = true,
                            viewportWidthDp = 840.dp,
                            selected = NavDestination.CHAT,
                        )
                        LcarsSplitFrameShell(state = state, host = state.host) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.mainClock.advanceTimeByFrame()

            val frameOneBounds = composeRule.onNodeWithTag("shell_lcars_top_bar_frame").getUnclippedBoundsInRoot()
            assertDisjointFromHinge("LCARS top bar frame (frame 1)", frameOneBounds, 420f, 420f, LayoutDirection.Ltr)
            assertEquals(
                "LCARS top bar frame on 840dp Book foldable must be 420dp on frame 1 without fallback rail subtraction",
                420f,
                frameOneBounds.width.value,
                1.5f,
            )
            val _ = composeRule.onNodeWithTag("topbar_sound_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("topbar_notifications_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()

            composeRule.mainClock.autoAdvance = true
            composeRule.waitForIdle()
            val settledBounds = composeRule.onNodeWithTag("shell_lcars_top_bar_frame").getUnclippedBoundsInRoot()
            assertEquals(
                "LCARS top bar frame width must not jump after frame 1",
                frameOneBounds.width.value,
                settledBounds.width.value,
                1.5f,
            )
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun bookPosture600dp_lcarsSplitFrameShell_publishesClampedMaxWidthAndCompactsHeaderActions() {
        RuntimeEnvironment.setQualifiers("w600dp-h700dp-land")
        val host = testApp().host
        val pocketModeLabel = testApp().getString(R.string.pocket_mode_topbar_pill_label)
        host.setPocketModeEnabled(true)
        try {
            composeRule.setContent {
                val density = LocalDensity.current.density
                val posture = buildCenteredBookPosture(
                    viewportWidthDp = 600,
                    viewportHeightDp = 700,
                    density = density,
                    hingeWidthDp = 0f,
                )
                val compactPolicy = resolveShellCompactHeightPolicy(
                    isWide = false,
                    isCompactHeight = false,
                    windowWidthDp = 600.dp,
                    posture = posture,
                )
                CompositionLocalProvider(
                    LocalWindowPosture provides posture,
                    LocalShellCompactHeightPolicy provides compactPolicy,
                ) {
                    LinkpointTheme(
                        palette = Palettes.byKey("lcars_classic"),
                        layout = LayoutPacks.LCARS,
                    ) {
                        val state = makeShellState(
                            pack = LayoutPacks.LCARS,
                            isWide = false,
                            viewportWidthDp = 600.dp,
                            selected = NavDestination.CHAT,
                        )
                        LcarsSplitFrameShell(state = state, host = state.host) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val lcarsBarBounds = composeRule.onNodeWithTag("shell_lcars_top_bar_frame").getUnclippedBoundsInRoot()
            assertDisjointFromHinge("LCARS narrow 600dp top bar frame", lcarsBarBounds, 300f, 300f, LayoutDirection.Ltr)
            assertEquals(
                "LCARS top bar frame on 600dp Book foldable must clamp to 300dp leading pane",
                300f,
                lcarsBarBounds.width.value,
                1.5f,
            )
            val pocketPillBounds = composeRule
                .onNodeWithTag("topbar_pocket_mode_pill")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertDisjointFromHinge("LCARS narrow 600dp pocket pill", pocketPillBounds, 300f, 300f, LayoutDirection.Ltr)
            composeRule.onNodeWithText(pocketModeLabel, useUnmergedTree = true).assertDoesNotExist()
            val accountBounds = composeRule
                .onNodeWithTag("topbar_account_hub_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertDisjointFromHinge("LCARS narrow 600dp account hub", accountBounds, 300f, 300f, LayoutDirection.Ltr)
        } finally {
            host.setPocketModeEnabled(false)
        }
    }

    @Test
    fun bookPosture840dp_lcarsSplitFrameShell_subtractsStartDisplayCutoutInset_ltrAndRtl() {
        RuntimeEnvironment.setQualifiers("w840dp-h700dp-land")
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current.density
            val posture = buildCenteredBookPosture(
                viewportWidthDp = 840,
                viewportHeightDp = 700,
                density = density,
                hingeWidthDp = 0f,
            )
            val compactPolicy = resolveShellCompactHeightPolicy(
                isWide = true,
                isCompactHeight = false,
                windowWidthDp = 840.dp,
                posture = posture,
            )
            CompositionLocalProvider(
                LocalWindowPosture provides posture,
                LocalLayoutDirection provides direction,
                LocalShellCompactHeightPolicy provides compactPolicy,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("lcars_classic"),
                    layout = LayoutPacks.LCARS,
                ) {
                    val state = makeShellState(
                        pack = LayoutPacks.LCARS,
                        isWide = true,
                        viewportWidthDp = 840.dp,
                        selected = NavDestination.CHAT,
                    )
                    LcarsSplitFrameShell(state = state, host = state.host) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val density = hostView.resources.displayMetrics.density
        composeRule.runOnUiThread {
            dispatchWindowInsets(
                view = hostView,
                statusTopPx = (24f * density).toInt(),
                cutoutLeftPx = (36f * density).toInt(),
                cutoutRightPx = (28f * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val ltrBounds = composeRule.onNodeWithTag("shell_lcars_top_bar_frame").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("LCARS top bar frame (LTR cutout)", ltrBounds, 420f, 420f, LayoutDirection.Ltr)
        assertEquals(
            "LCARS LTR top bar frame width must equal 420dp - 36dp = 384dp",
            384f,
            ltrBounds.width.value,
            1.5f,
        )

        composeRule.runOnUiThread { direction = LayoutDirection.Rtl }
        composeRule.waitForIdle()

        val rtlBounds = composeRule.onNodeWithTag("shell_lcars_top_bar_frame").getUnclippedBoundsInRoot()
        assertDisjointFromHinge("LCARS top bar frame (RTL cutout)", rtlBounds, 420f, 420f, LayoutDirection.Rtl)
        assertEquals(
            "LCARS RTL top bar frame width must equal 420dp - 28dp = 392dp",
            392f,
            rtlBounds.width.value,
            1.5f,
        )
    }
}
