package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.DocumentAudioDocument
import app.linkpoint.viewer.audio.DocumentAudioSourceKind
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishedGlassShellOverlayComposeRobolectricPart4Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean = false,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp = 411.dp,
        selected: NavDestination = NavDestination.WORLD,
        snack: SnackbarHostState = remember { SnackbarHostState() },
        destinationBadges: Map<NavDestination, Int> = emptyMap(),
        compactItems: List<NavDestination> = NavDestination.COMPACT_ITEMS,
        subscreenHeader: ShellSubscreenHeader? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = snack,
        host = testHost(),
        destinationBadges = destinationBadges,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        compactItems = compactItems,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
        subscreenHeader = subscreenHeader,
    )

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
        imeBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFlowValue(session: ViewerSession, fieldName: String, value: Any?) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        (field.get(owner) as MutableStateFlow<Any?>).value = value
    }

    @Test
    fun groupDetailFoldedActionsClearFloatingDockWithoutDoublePaddingWhenUnfoldedOrDockHidden() {
        val host = testHost()
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000007777")
        val group = GroupInfo(
            id = groupId,
            name = "Linkpoint Builders Guild",
            acceptNotices = true,
            powers = 0L,
            listInProfile = true,
        )
        val notices = (1..15).map { idx ->
            GroupNoticeSummary(
                groupId = groupId,
                noticeId = UUID.fromString("00000000-0000-4000-8000-0000000078%02d".format(idx)),
                timestamp = 1_700_000_000L - idx * 60L,
                fromName = "Builder $idx",
                subject = "Notice $idx",
                hasAttachment = false,
                assetType = 0,
            )
        }
        val lastNoticeTag = "group_notice_row_${notices.last().noticeId}"

        var viewportWidth by mutableStateOf(411.dp)
        var viewportHeight by mutableStateOf(300.dp)
        var isCompactHeight by mutableStateOf(true)
        var baselineScreenBottomPadding = 0.dp

        composeRule.setContent {
            val uiScope = rememberCoroutineScope()
            val ctx = LocalContext.current
            val modals = remember { GroupsModalState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                baselineScreenBottomPadding = LocalLinkpointLook.current.densityTokens.screenContentPadding.calculateBottomPadding()
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = false,
                            isCompactHeight = isCompactHeight,
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.MORE,
                        ),
                    ) {
                        GroupDetailView(
                            host = host,
                            current = group,
                            activeGroupId = null,
                            profiles = emptyMap(),
                            titlesMap = emptyMap(),
                            rolesMap = emptyMap(),
                            roleMembersMap = emptyMap(),
                            membersMap = emptyMap(),
                            banListsMap = emptyMap(),
                            parcelsMap = emptyMap(),
                            accountingMap = emptyMap(),
                            knownNames = emptyMap(),
                            friendIds = emptySet(),
                            noticesMap = mapOf(groupId to notices),
                            liveNotices = emptyList(),
                            isConnected = false,
                            disconnectedMsg = "Disconnected",
                            titleUpdateFailedMsg = "Failed",
                            prefUpdateFailedMsg = "Failed",
                            roleTitleLoadFailedMsg = "Failed",
                            roleTitleLoadTimeoutMsg = "Timeout",
                            rolesLoadFailedMsg = "Failed",
                            rolesLoadTimeoutMsg = "Timeout",
                            runGroupInlineSessionAction = { _, _ -> },
                            showMemberSnackbar = {},
                            uiScope = uiScope,
                            ctx = ctx,
                            modals = modals,
                            initialTab = GroupDetailTab.NOTICES,
                            onBack = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Folded mode (< 280dp content height, < 560dp width): dock stays visible and folded footer buttons clear dock.
        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag("group_open_chat_$groupId"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag("group_activate_tag"))
        composeRule.waitForIdle()

        val foldedDockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val foldedChatBounds = composeRule.onNodeWithTag("group_open_chat_$groupId").getUnclippedBoundsInRoot()
        val foldedTagBounds = composeRule.onNodeWithTag("group_activate_tag").getUnclippedBoundsInRoot()
        assertTrue(
            "Folded Group Chat button bottom (${foldedChatBounds.bottom}) must clear floating dock top (${foldedDockBounds.top})",
            foldedChatBounds.bottom.value <= foldedDockBounds.top.value + 1.0f,
        )
        assertTrue(
            "Folded Activate Tag button bottom (${foldedTagBounds.bottom}) must clear floating dock top (${foldedDockBounds.top})",
            foldedTagBounds.bottom.value <= foldedDockBounds.top.value + 1.0f,
        )

        // 2. Unfolded mode (411x800dp portrait): pinned bottomActionsBar clears dock and LazyColumn adds NO duplicate dock padding.
        composeRule.runOnUiThread {
            viewportWidth = 411.dp
            viewportHeight = 800.dp
            isCompactHeight = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag(lastNoticeTag))
        composeRule.waitForIdle()

        val portraitDockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()
        val pinnedChatBounds = composeRule.onNodeWithTag("group_open_chat_$groupId").getUnclippedBoundsInRoot()
        val pinnedTagBounds = composeRule.onNodeWithTag("group_activate_tag").getUnclippedBoundsInRoot()
        assertTrue(
            "Pinned Group Chat button bottom (${pinnedChatBounds.bottom}) must clear floating dock top (${portraitDockBounds.top})",
            pinnedChatBounds.bottom.value <= portraitDockBounds.top.value + 1.0f,
        )
        assertTrue(
            "Pinned Activate Tag button bottom (${pinnedTagBounds.bottom}) must clear floating dock top (${portraitDockBounds.top})",
            pinnedTagBounds.bottom.value <= portraitDockBounds.top.value + 1.0f,
        )

        val unfoldedListBounds = composeRule.onNodeWithTag("group_detail_list").getUnclippedBoundsInRoot()
        val lastNoticeBounds = composeRule.onNodeWithTag(lastNoticeTag).getUnclippedBoundsInRoot()
        val unfoldedBottomGap = unfoldedListBounds.bottom - lastNoticeBounds.bottom
        assertEquals(
            "Unfolded GroupDetailView LazyColumn must keep baseline bottom padding ($baselineScreenBottomPadding) with zero duplicate dock padding",
            baselineScreenBottomPadding.value,
            unfoldedBottomGap.value,
            2.0f,
        )

        // 3. Dock hidden in compact-height landscape (640x260dp): rail hides dock and folded list keeps baseline padding.
        composeRule.runOnUiThread {
            viewportWidth = 640.dp
            viewportHeight = 260.dp
            isCompactHeight = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("group_detail_list")
            .performScrollToNode(hasTestTag("group_activate_tag"))
        composeRule.waitForIdle()

        val landscapeListBounds = composeRule.onNodeWithTag("group_detail_list").getUnclippedBoundsInRoot()
        val landscapeTagBounds = composeRule.onNodeWithTag("group_activate_tag").getUnclippedBoundsInRoot()
        val landscapeBottomGap = landscapeListBounds.bottom - landscapeTagBounds.bottom
        assertTrue(
            "Compact-height landscape folded actions must not include extra dock inset (gap=$landscapeBottomGap)",
            landscapeBottomGap < 48.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun polishedDockOuterTabsClearCapsuleEndcapsAcrossAllDensitiesAndFontScales() {
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        var activeDensity by mutableStateOf(DensityProfile.COMPACT)
        var activeFontScale by mutableFloatStateOf(1.0f)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val layout = polishedPack.copy(densityProfile = activeDensity)
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                snack = remember { SnackbarHostState() },
                                host = testHost(),
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                compactItems = listOf(
                                    NavDestination.CHAT,
                                    NavDestination.FRIENDS,
                                    NavDestination.MAP,
                                    NavDestination.WORLD,
                                    NavDestination.INVENTORY,
                                    NavDestination.MORE,
                                ),
                                layout = layout,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        for (densityProfile in DensityProfile.entries) {
            for (fontScale in listOf(1.5f, 2.0f)) {
                val label = "$densityProfile/${fontScale}x"
                composeRule.runOnIdle {
                    activeDensity = densityProfile
                    activeFontScale = fontScale
                    selectedDestination = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
                val expectedClearance = 6.dp

                val chatBounds = composeRule.onNodeWithTag("nav_tab_chat").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: CHAT tab left (${chatBounds.left}) must honor 6.dp dock inset (${dockBounds.left} + $expectedClearance)",
                    chatBounds.left - dockBounds.left >= expectedClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: CHAT tab touch target must preserve >= 48dp size (width=${chatBounds.width}, height=${chatBounds.height})",
                    chatBounds.width >= 47.5.dp && chatBounds.height >= 47.5.dp,
                )

                val endChevronBounds = composeRule
                    .onNodeWithTag("adaptive_nav_overflow_end_chevron")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: end overflow chevron (${dockBounds.right - endChevronBounds.right}) must honor 6.dp dock inset ($expectedClearance)",
                    dockBounds.right - endChevronBounds.right >= expectedClearance - 0.5.dp,
                )

                composeRule.runOnIdle {
                    selectedDestination = NavDestination.MORE
                }
                composeRule.waitForIdle()

                val moreBounds = composeRule.onNodeWithTag("nav_tab_more").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: MORE tab right (${moreBounds.right}) must honor 6.dp dock inset (${dockBounds.right} - $expectedClearance)",
                    dockBounds.right - moreBounds.right >= expectedClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: MORE tab touch target must preserve >= 48dp size (width=${moreBounds.width}, height=${moreBounds.height})",
                    moreBounds.width >= 47.5.dp && moreBounds.height >= 47.5.dp,
                )

                val startChevronBounds = composeRule
                    .onNodeWithTag("adaptive_nav_overflow_start_chevron")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$label: start overflow chevron (${startChevronBounds.left - dockBounds.left}) must honor 6.dp dock inset ($expectedClearance)",
                    startChevronBounds.left - dockBounds.left >= expectedClearance - 0.5.dp,
                )
            }
        }
    }

    @Test
    fun polishedDockOverflowChevronsAndTabsClearCapsuleRimInBookPostureAndRtl() {
        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var activeFontScale by mutableFloatStateOf(1.0f)
        var activeDirection by mutableStateOf(LayoutDirection.Ltr)
        var isBookPosture by mutableStateOf(false)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        RuntimeEnvironment.setQualifiers("w600dp-h800dp-port")
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val bookPosture = if (isBookPosture) {
                val hingeLeftPx = with(baseDensity) { 290.dp.roundToPx() }
                val hingeRightPx = with(baseDensity) { 310.dp.roundToPx() }
                val heightPx = with(baseDensity) { viewportHeight.roundToPx() }
                WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                )
            } else {
                WindowPostureState()
            }
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalLayoutDirection provides activeDirection,
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                snack = remember { SnackbarHostState() },
                                host = testHost(),
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                layout = polishedPack,
                                splitMode = if (isBookPosture) SplitCockpitMode.BOOK else SplitCockpitMode.NONE,
                                isSplitCockpitOpen = isBookPosture,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        data class OverflowCase(
            val label: String,
            val width: Dp,
            val height: Dp,
            val fontScale: Float,
            val direction: LayoutDirection,
            val book: Boolean,
        )
        val cases = listOf(
            OverflowCase("360dp_rtl_2.0x", 360.dp, 800.dp, 2.0f, LayoutDirection.Rtl, false),
            OverflowCase("600dp_foldable_book_1.0x", 600.dp, 700.dp, 1.0f, LayoutDirection.Ltr, true),
            OverflowCase("600dp_foldable_book_1.5x", 600.dp, 700.dp, 1.5f, LayoutDirection.Ltr, true),
        )
        for (case in cases) {
            composeRule.runOnIdle {
                viewportWidth = case.width
                viewportHeight = case.height
                activeFontScale = case.fontScale
                activeDirection = case.direction
                isBookPosture = case.book
                selectedDestination = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
            val expectedClearance = 6.dp
            val endChevronBounds = composeRule
                .onNodeWithTag("adaptive_nav_overflow_end_chevron")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val endChevronInset = if (case.direction == LayoutDirection.Rtl) {
                endChevronBounds.left - dockBounds.left
            } else {
                dockBounds.right - endChevronBounds.right
            }
            assertTrue(
                "${case.label}: end overflow chevron inset ($endChevronInset) must clear capsule rim ($expectedClearance)",
                endChevronInset >= expectedClearance - 0.5.dp,
            )

            composeRule.runOnIdle {
                selectedDestination = NavDestination.MORE
            }
            composeRule.waitForIdle()

            val startChevronBounds = composeRule
                .onNodeWithTag("adaptive_nav_overflow_start_chevron")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val startChevronInset = if (case.direction == LayoutDirection.Rtl) {
                dockBounds.right - startChevronBounds.right
            } else {
                startChevronBounds.left - dockBounds.left
            }
            assertTrue(
                "${case.label}: start overflow chevron inset ($startChevronInset) must clear capsule rim ($expectedClearance)",
                startChevronInset >= expectedClearance - 0.5.dp,
            )
        }
    }

    @Test
    fun polishedDockReservesStableOverflowGuttersWithoutFirstPixelJumpOrDoubleInset() {
        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(800.dp)
        var activeFontScale by mutableFloatStateOf(1.5f)
        var isBookPosture by mutableStateOf(false)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var measuredDensity by mutableStateOf(Density(1f))

        RuntimeEnvironment.setQualifiers("w600dp-h800dp-port")
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            measuredDensity = baseDensity
            val bookPosture = if (isBookPosture) {
                val hingeLeftPx = with(baseDensity) { 290.dp.roundToPx() }
                val hingeRightPx = with(baseDensity) { 310.dp.roundToPx() }
                val heightPx = with(baseDensity) { viewportHeight.roundToPx() }
                WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                )
            } else {
                WindowPostureState()
            }
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = ShellChromeState(
                                title = "Chat",
                                subtitle = "Ahern (128, 128, 24)",
                                balance = "L$ 4,250",
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                snack = remember { SnackbarHostState() },
                                host = testHost(),
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                selectedDestination = selectedDestination,
                                onSelectDestination = { selectedDestination = it },
                                compactItems = listOf(
                                    NavDestination.CHAT,
                                    NavDestination.FRIENDS,
                                    NavDestination.MAP,
                                    NavDestination.WORLD,
                                    NavDestination.INVENTORY,
                                    NavDestination.MORE,
                                ),
                                layout = polishedPack,
                                splitMode = if (isBookPosture) SplitCockpitMode.BOOK else SplitCockpitMode.NONE,
                                isSplitCockpitOpen = isBookPosture,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        data class DockCase(
            val label: String,
            val width: Dp,
            val height: Dp,
            val fontScale: Float,
            val book: Boolean,
        )
        val cases = listOf(
            DockCase("360dp_phone_1.5x", 360.dp, 800.dp, 1.5f, false),
            DockCase("600dp_book_1.0x", 600.dp, 700.dp, 1.0f, true),
        )
        val scrollMatcher = hasAnyAncestor(hasTestTag("shell_polished_dock")) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)

        for (case in cases) {
            composeRule.runOnIdle {
                viewportWidth = case.width
                viewportHeight = case.height
                activeFontScale = case.fontScale
                isBookPosture = case.book
                selectedDestination = NavDestination.CHAT
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
            val expectedClearance = 6.dp
            val endGutterBounds = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed().getUnclippedBoundsInRoot()
            val reservedGutterWidth = endGutterBounds.width
            composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()

            val scrollViewportAtStart = composeRule.onNode(scrollMatcher).getUnclippedBoundsInRoot()
            val firstTabAtStart = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
            val startTabInset = firstTabAtStart.left - dockBounds.left
            assertTrue(
                "${case.label}: start tab inset ($startTabInset) must match single reserved gutter ($reservedGutterWidth) without double-insetting",
                abs(startTabInset.value - reservedGutterWidth.value) <= 1.0f,
            )
            assertTrue(
                "${case.label}: start tab inset ($startTabInset) must clear capsule rim ($expectedClearance)",
                startTabInset >= expectedClearance - 0.5.dp,
            )

            // Scroll by 1px to trigger start overflow gutter and verify 0dp tab-strip jump and constant viewport width.
            var scrolled = false
            composeRule.runOnUiThread {
                val scrollNode = composeRule.onNode(scrollMatcher).fetchSemanticsNode()
                scrolled = scrollNode.config[SemanticsActions.ScrollBy].action?.invoke(1f, 0f) == true
            }
            assertTrue("${case.label}: expected 1px horizontal scroll to succeed", scrolled)
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()
            val scrollViewportMidScroll = composeRule.onNode(scrollMatcher).getUnclippedBoundsInRoot()
            val firstTabAfterOnePx = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
            val onePxDp = with(measuredDensity) { 1f.toDp() }
            val expectedFirstTabLeft = firstTabAtStart.left - onePxDp
            assertTrue(
                "${case.label}: first scroll pixel must not jump tab strip (before=${firstTabAtStart.left}, after=${firstTabAfterOnePx.left}, expected=$expectedFirstTabLeft)",
                abs(firstTabAfterOnePx.left.value - expectedFirstTabLeft.value) <= 1.0f,
            )
            assertTrue(
                "${case.label}: scroll viewport width must stay constant mid-scroll (start=${scrollViewportAtStart.width}, mid=${scrollViewportMidScroll.width})",
                abs(scrollViewportMidScroll.width.value - scrollViewportAtStart.width.value) <= 0.5f,
            )
            assertTrue(
                "${case.label}: scroll viewport left edge must stay constant mid-scroll (start=${scrollViewportAtStart.left}, mid=${scrollViewportMidScroll.left})",
                abs(scrollViewportMidScroll.left.value - scrollViewportAtStart.left.value) <= 0.5f,
            )

            // Select last destination so dock scrolls to end; verify constant viewport width and no double-insetting at end.
            composeRule.runOnIdle {
                selectedDestination = NavDestination.MORE
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertIsDisplayed()
            composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
            val scrollViewportAtEnd = composeRule.onNode(scrollMatcher).getUnclippedBoundsInRoot()
            val lastTabAtEnd = composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").getUnclippedBoundsInRoot()
            val endTabInset = dockBounds.right - lastTabAtEnd.right
            assertTrue(
                "${case.label}: scroll viewport width must stay constant at scroll end (start=${scrollViewportAtStart.width}, end=${scrollViewportAtEnd.width})",
                abs(scrollViewportAtEnd.width.value - scrollViewportAtStart.width.value) <= 0.5f,
            )
            assertTrue(
                "${case.label}: end tab inset ($endTabInset) must match single reserved gutter ($reservedGutterWidth) without double-insetting",
                abs(endTabInset.value - reservedGutterWidth.value) <= 1.0f,
            )
            assertTrue(
                "${case.label}: end tab inset ($endTabInset) must clear capsule rim ($expectedClearance)",
                endTabInset >= expectedClearance - 0.5.dp,
            )
        }
    }

    @Test
    fun compactActiveAudioMiniPlayerClearsPolishedDockAndNavBarWithInteractive48DpControls() {
        val host = testHost()
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-polished-compact",
                title = "Polished Compact Audio Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "First paragraph.\n\nSecond paragraph.\n\nThird paragraph.",
            ),
        )
        try {
            lateinit var hostView: View
            val viewportWidth = 411.dp
            val viewportHeight = 800.dp
            var bottomChromeHeightDp = 0.dp

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = viewportWidth),
                        ) {
                            bottomChromeHeightDp = LocalShellBottomChromeHeightDp.current
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()

            val density = hostView.resources.displayMetrics.density
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (48f * density).toInt(),
                    imeBottom = 0,
                )
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val miniPlayerBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertFalse(
                "Polished dock ($dockBounds) and mini-player ($miniPlayerBounds) must not intersect",
                rectsIntersect(dockBounds, miniPlayerBounds),
            )
            assertTrue(
                "Polished dock bottom (${dockBounds.bottom}) must sit above mini-player top (${miniPlayerBounds.top})",
                dockBounds.bottom <= miniPlayerBounds.top + 1.dp,
            )
            assertTrue(
                "Mini-player bottom (${miniPlayerBounds.bottom}) must clear 48.dp navBar (max=${viewportHeight - 48.dp})",
                miniPlayerBounds.bottom <= viewportHeight - 48.dp + 1.dp,
            )
            assertTrue(
                "LocalShellBottomChromeHeightDp ($bottomChromeHeightDp) must stay positive while mini-player is active",
                bottomChromeHeightDp > 0.dp,
            )

            val _ = composeRule.onNodeWithTag("document_audio_mini_play_pause")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertTrue(
                "Play/Pause tap must toggle playback state to paused",
                host.documentAudioReader.state.value.isPaused,
            )

            val _ = composeRule.onNodeWithTag("document_audio_mini_next")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Next paragraph tap must advance paragraph index",
                1,
                host.documentAudioReader.state.value.currentParagraphIndex,
            )

            val _ = composeRule.onNodeWithTag("document_audio_mini_close")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                !host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()
            assertEquals(
                "LocalShellBottomChromeHeightDp must return to 0.dp once audio stops",
                0.dp,
                bottomChromeHeightDp,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun snackbarClearsPolishedDockAndActiveMiniPlayerWithoutDoubleNavPadding() {
        val host = testHost()
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-polished-snack",
                title = "Snackbar Audio Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph one.\n\nParagraph two.",
            ),
        )
        try {
            lateinit var hostView: View
            val viewportWidth = 411.dp
            val viewportHeight = 800.dp

            composeRule.setContent {
                hostView = LocalView.current
                val snack = remember { SnackbarHostState() }
                LaunchedEffect(snack) {
                    val _ = snack.showSnackbar(
                        message = "Audio active snackbar",
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = viewportWidth, snack = snack),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()

            val density = hostView.resources.displayMetrics.density
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (48f * density).toInt(),
                    imeBottom = 0,
                )
            }
            composeRule.waitForIdle()

            val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val miniPlayerBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertFalse(
                "Snackbar ($snackbarBounds) must not intersect floating dock ($dockBounds)",
                rectsIntersect(snackbarBounds, dockBounds),
            )
            assertFalse(
                "Snackbar ($snackbarBounds) must not intersect mini-player ($miniPlayerBounds)",
                rectsIntersect(snackbarBounds, miniPlayerBounds),
            )
            assertTrue(
                "Snackbar bottom (${snackbarBounds.bottom}) must sit above floating dock top (${dockBounds.top})",
                snackbarBounds.bottom <= dockBounds.top + 1.dp,
            )
            val gapAboveDock = dockBounds.top - snackbarBounds.bottom
            assertTrue(
                "Snackbar gap above floating dock ($gapAboveDock) must not double-pad 48.dp navBar",
                gapAboveDock <= 24.dp,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun wideStartRailPolishedGlassMiniPlayerClearsNavBarWhenSoftKeyBarHidden() {
        val host = testHost()
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-polished-wide-rail",
                title = "Wide Rail Audio Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph one.\n\nParagraph two.",
            ),
        )
        try {
            lateinit var hostView: View
            val viewportWidth = 840.dp
            val viewportHeight = 600.dp

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = true,
                                viewportWidthDp = viewportWidth,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()

            val density = hostView.resources.displayMetrics.density
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (48f * density).toInt(),
                    imeBottom = 0,
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("shell_polished_rail").assertIsDisplayed()
            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val miniPlayerBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Wide start-rail mini-player bottom (${miniPlayerBounds.bottom}) must clear 48.dp navBar (max=${viewportHeight - 48.dp})",
                miniPlayerBounds.bottom <= viewportHeight - 48.dp + 1.dp,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun bookPosturePolishedDockAndActiveMiniPlayerStayClampedToLeadingPaneWithoutOverlap() {
        RuntimeEnvironment.setQualifiers("w720dp-h800dp-port")
        val host = testHost()
        host.documentAudioReader.playDocument(
            DocumentAudioDocument(
                id = "nc-polished-book",
                title = "Book Posture Audio Guide",
                sourceKind = DocumentAudioSourceKind.NOTECARD,
                rawText = "Paragraph one.\n\nParagraph two.",
            ),
        )
        try {
            var activeDirection by mutableStateOf(LayoutDirection.Ltr)
            var densityScale = 1f
            val viewportWidth = 720.dp
            val viewportHeight = 800.dp

            composeRule.setContent {
                densityScale = LocalDensity.current.density
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = (350f * densityScale).toInt(),
                        top = 0,
                        right = (370f * densityScale).toInt(),
                        bottom = (800f * densityScale).toInt(),
                    ),
                )
                CompositionLocalProvider(
                    LocalWindowPosture provides bookPosture,
                    LocalLayoutDirection provides activeDirection,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                        Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.BOTTOM_DOCK,
                                state = makeState(
                                    isWide = false,
                                    viewportWidthDp = viewportWidth,
                                ),
                            ) {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                host.documentAudioReader.state.value.isActive
            }
            composeRule.waitForIdle()

            // LTR: both dock and mini-player stay in leading pane [0..350dp] and do not overlap.
            val ltrDockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val ltrMiniBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertFalse(
                "BOOK LTR dock ($ltrDockBounds) and mini-player ($ltrMiniBounds) must not intersect",
                rectsIntersect(ltrDockBounds, ltrMiniBounds),
            )
            assertTrue(
                "BOOK LTR dock ($ltrDockBounds) must stay <= 350dp hinge",
                ltrDockBounds.right.value <= 351.5f,
            )
            assertTrue(
                "BOOK LTR mini-player ($ltrMiniBounds) must stay <= 350dp hinge",
                ltrMiniBounds.right.value <= 351.5f,
            )

            // RTL: both mirror to leading pane [370..720dp] and do not overlap.
            composeRule.runOnUiThread {
                activeDirection = LayoutDirection.Rtl
            }
            composeRule.waitForIdle()
            val rtlDockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val rtlMiniBounds = composeRule.onNodeWithTag("document_audio_mini_player_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertFalse(
                "BOOK RTL dock ($rtlDockBounds) and mini-player ($rtlMiniBounds) must not intersect",
                rectsIntersect(rtlDockBounds, rtlMiniBounds),
            )
            assertTrue(
                "BOOK RTL dock ($rtlDockBounds) must stay >= 370dp hinge",
                rtlDockBounds.left.value >= 368.5f,
            )
            assertTrue(
                "BOOK RTL mini-player ($rtlMiniBounds) must stay >= 370dp hinge",
                rtlMiniBounds.left.value >= 368.5f,
            )
        } finally {
            host.documentAudioReader.stop()
        }
    }

    @Test
    fun radialPieMenuClearsFloatingPolishedDockAndRemainsClickable() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        val selectedActions = mutableListOf<RadialPieAction>()
        var moreActionsClicks = 0
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            val density = LocalDensity.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(viewportWidthDp = viewportWidth),
                    ) {
                        WorldRadialPieMenuContent(
                            targetName = "Dockside Lamp",
                            anchorXPx = with(density) { (viewportWidth * 0.5f).toPx() },
                            anchorYPx = with(density) { (viewportHeight - 16.dp).toPx() },
                            slices = slices,
                            onSelectAction = { selectedActions += it },
                            onMoreActions = { moreActionsClicks++ },
                            onDismiss = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").assertIsDisplayed().getUnclippedBoundsInRoot()
        val scrimBounds = composeRule.onNodeWithTag("world_radial_scrim").getUnclippedBoundsInRoot()
        assertEquals(0f, scrimBounds.left.value, 1.0f)
        assertEquals(viewportWidth.value, scrimBounds.right.value, 1.0f)
        assertEquals(viewportHeight.value, scrimBounds.bottom.value, 1.0f)
        assertTrue(
            "Radial scrim bottom (${scrimBounds.bottom}) must extend behind floating dock top (${dockBounds.top})",
            scrimBounds.bottom > dockBounds.top,
        )

        val ringBounds = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed().getUnclippedBoundsInRoot()
        val moreBounds = composeRule.onNodeWithTag("world_radial_more_actions").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertFalse(
            "Radial ring ($ringBounds) must not overlap shell_polished_dock ($dockBounds)",
            rectsIntersect(ringBounds, dockBounds),
        )
        assertTrue(
            "Radial ring bottom (${ringBounds.bottom}) must stay above shell_polished_dock top (${dockBounds.top})",
            ringBounds.bottom <= dockBounds.top + 1.dp,
        )
        assertFalse(
            "More Actions pill ($moreBounds) must not overlap shell_polished_dock ($dockBounds)",
            rectsIntersect(moreBounds, dockBounds),
        )
        assertTrue(
            "More Actions pill bottom (${moreBounds.bottom}) must stay above radial ring top (${ringBounds.top})",
            moreBounds.bottom <= ringBounds.top + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("world_radial_more_actions").assertIsEnabled().performClick()
        val _ = composeRule.onNodeWithTag("world_radial_slice_inspect").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, moreActionsClicks)
        assertEquals(listOf(RadialPieAction.INSPECT), selectedActions)
    }

    @Test
    fun systemDialogSheetAndMacroReplayBannerClearFloatingDockWhenImeClosed() {
        val host = testHost()
        val session = host.session
        val alert = NotificationRecord(
            id = "alert:polished-dock:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            subtitle = "Estate",
            body = "Parcel access rules updated for this region.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )
        val runningMacro = ScriptDialogMacroReplayState.Running(
            macroName = "Dock Clearance Macro",
            objectId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
            steps = listOf(
                ScriptDialogMacroStep(kind = ScriptDialogMacroStepKind.BUTTON, value = "Next"),
                ScriptDialogMacroStep(kind = ScriptDialogMacroStepKind.BUTTON, value = "Confirm"),
            ),
            currentStepIndex = 0,
            waitingForNextDialog = true,
            stepStartedAtMs = 1_700_000_000_000L,
        )

        setSessionFlowValue(session, "_notifications", listOf(alert))
        setSessionFlowValue(session, "_scriptDialogMacroReplay", runningMacro)
        lateinit var hostView: View
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp

        try {
            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(viewportWidthDp = viewportWidth),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                SystemDialogSheetHost(
                                    host = host,
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                )
                            }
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
                    imeBottom = 0,
                )
            }
            composeRule.waitForIdle()

            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val sheetBounds = composeRule.onNodeWithTag("simulator_alert_sheet")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val dismissBounds = composeRule.onNodeWithTag("simulator_alert_dismiss")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "System dialog sheet bottom (${sheetBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                sheetBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "System dialog dismiss action bottom (${dismissBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                dismissBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "System dialog dismiss action ($dismissBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(dismissBounds, dockBounds),
            )

            // Dismissing the active dialog reveals the running ScriptDialogMacroReplayBanner,
            // whose Stop button must also sit cleanly above shell_polished_dock.
            setSessionFlowValue(session, "_notifications", emptyList<NotificationRecord>())
            composeRule.waitForIdle()

            val bannerBounds = composeRule.onNodeWithTag("script_dialog_macro_replay_status")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val stopBounds = composeRule.onNodeWithTag("script_dialog_macro_stop")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Macro replay banner bottom (${bannerBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                bannerBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertTrue(
                "Macro replay stop button bottom (${stopBounds.bottom}) must clear shell_polished_dock top (${dockBounds.top})",
                stopBounds.bottom <= dockBounds.top + 1.dp,
            )
            assertFalse(
                "Macro replay stop button ($stopBounds) must not intersect shell_polished_dock ($dockBounds)",
                rectsIntersect(stopBounds, dockBounds),
            )
        } finally {
            setSessionFlowValue(session, "_notifications", emptyList<NotificationRecord>())
            setSessionFlowValue(session, "_scriptDialogMacroReplay", ScriptDialogMacroReplayState.Idle)
        }
    }

    @Test
    fun systemDialogSheetClearsImeWithoutDoublePaddingAndHonorsWideRail() {
        val host = testHost()
        val session = host.session
        val alert = NotificationRecord(
            id = "alert:polished-ime-wide:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            subtitle = "Estate",
            body = "Testing IME and wide-rail clearance.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )
        setSessionFlowValue(session, "_notifications", listOf(alert))
        lateinit var hostView: View
        var isWide by mutableStateOf(false)
        val viewportHeight = 800.dp

        try {
            composeRule.setContent {
                hostView = LocalView.current
                val viewportWidth = if (isWide) 840.dp else 411.dp
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = isWide,
                                viewportWidthDp = viewportWidth,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                SystemDialogSheetHost(
                                    host = host,
                                    modifier = Modifier.align(Alignment.BottomCenter),
                                )
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // IME open hides shell_polished_dock and resets LocalShellOverlayInsets bottom to 0.dp,
            // so the sheet sits flush above the 260dp IME without double-counting dock height.
            val density = hostView.resources.displayMetrics.density
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (48f * density).toInt(),
                    imeBottom = (260f * density).toInt(),
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val sheetImeBounds = composeRule.onNodeWithTag("simulator_alert_sheet")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val expectedImeTop = viewportHeight - 260.dp
            assertTrue(
                "Sheet bottom with IME open (${sheetImeBounds.bottom}) must clear 260dp IME ($expectedImeTop)",
                sheetImeBounds.bottom <= expectedImeTop + 1.dp,
            )
            assertTrue(
                "Sheet bottom with IME open (${sheetImeBounds.bottom}) must not double-pad dock above IME ($expectedImeTop)",
                sheetImeBounds.bottom >= expectedImeTop - 16.dp,
            )

            // Wide mode (useStartRail = true) with IME closed hides dock and reserves only the 48dp nav bar.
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

            val _ = composeRule.onNodeWithTag("shell_polished_rail").assertIsDisplayed()
            composeRule.onNodeWithTag("shell_polished_dock").assertDoesNotExist()
            val sheetWideBounds = composeRule.onNodeWithTag("simulator_alert_sheet")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val expectedNavTop = viewportHeight - 48.dp
            assertTrue(
                "Wide-rail sheet bottom (${sheetWideBounds.bottom}) must clear 48dp nav bar ($expectedNavTop)",
                sheetWideBounds.bottom <= expectedNavTop + 1.dp,
            )
            assertTrue(
                "Wide-rail sheet bottom (${sheetWideBounds.bottom}) must not add floating dock padding above nav bar ($expectedNavTop)",
                sheetWideBounds.bottom >= expectedNavTop - 16.dp,
            )
        } finally {
            setSessionFlowValue(session, "_notifications", emptyList<NotificationRecord>())
        }
    }

    @Test
    fun systemDialogSheetInBookPostureWithLeadingPaneDockDoesNotOverPadTrailingPane() {
        RuntimeEnvironment.setQualifiers("w720dp-h800dp-port")
        val host = testHost()
        val session = host.session
        val alert = NotificationRecord(
            id = "alert:polished-book:${UUID.randomUUID()}",
            category = NotificationCategory.ALERTS,
            kind = NotificationKind.SIMULATOR_ALERT,
            title = "Simulator Alert",
            subtitle = "Estate",
            body = "Testing BOOK posture trailing-pane placement.",
            timestampMs = 1_000L,
            status = NotificationStatus.UNREAD,
            modal = true,
        )
        setSessionFlowValue(session, "_notifications", listOf(alert))
        val viewportWidth = 720.dp
        val viewportHeight = 800.dp
        var leadingPaneDockOnly = false

        try {
            composeRule.setContent {
                val densityScale = LocalDensity.current.density
                val bookPosture = WindowPostureState(
                    kind = DevicePostureKind.BOOK,
                    isSeparating = true,
                    occlusionType = FoldingFeature.OcclusionType.FULL,
                    foldState = FoldingFeature.State.HALF_OPENED,
                    hingeBoundsPx = HingeBoundsPx(
                        left = (350f * densityScale).toInt(),
                        top = 0,
                        right = (370f * densityScale).toInt(),
                        bottom = (800f * densityScale).toInt(),
                    ),
                )
                CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                        Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.BOTTOM_DOCK,
                                state = makeState(
                                    isWide = false,
                                    viewportWidthDp = viewportWidth,
                                ),
                            ) {
                                leadingPaneDockOnly = LocalShellLeadingPaneBottomDock.current
                                Box(Modifier.fillMaxSize()) {
                                    SystemDialogSheetHost(
                                        host = host,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            assertTrue(
                "BOOK posture PolishedGlassShell must publish LocalShellLeadingPaneBottomDock = true",
                leadingPaneDockOnly,
            )
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val sheetBounds = composeRule.onNodeWithTag("simulator_alert_sheet")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "BOOK LTR dock ($dockBounds) must stay in leading pane (<= 350dp)",
                dockBounds.right.value <= 351.5f,
            )
            assertTrue(
                "BOOK LTR system dialog sheet ($sheetBounds) must stay in trailing pane (>= 370dp)",
                sheetBounds.left.value >= 368.5f,
            )
            assertTrue(
                "Trailing-pane sheet bottom (${sheetBounds.bottom}) must not reserve leading-pane dock padding (dock top=${dockBounds.top})",
                sheetBounds.bottom > dockBounds.top,
            )
        } finally {
            setSessionFlowValue(session, "_notifications", emptyList<NotificationRecord>())
        }
    }

    private fun rectsIntersect(a: DpRect, b: DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
}
