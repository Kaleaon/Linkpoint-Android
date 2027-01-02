package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewBarWidthPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.inventoryLayoutMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_FOOTER_ACTION_ROW_TAG
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
class PressChromeAlignmentRobolectricPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun makePressShellState(
        host: ViewerHost,
        isWide: Boolean,
        selected: NavDestination,
        subscreenHeader: ShellSubscreenHeader? = null,
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        subscreenHeader = subscreenHeader,
    )

    private fun extractFontFamilies(node: SemanticsNode): List<FontFamily?> {
        val getTextLayoutResult = node.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }
            ?.action ?: return emptyList()
        val results = mutableListOf<TextLayoutResult>()
        val _ = getTextLayoutResult(results)
        return results.map { it.layoutInput.style.fontFamily }
    }

    private fun extractTextLayoutResults(node: SemanticsNode): List<TextLayoutResult> {
        val getTextLayoutResult = node.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }
            ?.action ?: return emptyList()
        val results = mutableListOf<TextLayoutResult>()
        val _ = getTextLayoutResult(results)
        return results
    }

    private fun setPressContent(content: @Composable () -> Unit) {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
            ) {
                content()
            }
        }
        composeRule.waitForIdle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun assertHorizontallyCenteredWithinMeasure(
        bounds: DpRect,
        rootBounds: DpRect,
        label: String,
        maxMeasureDp: Float = 520f,
    ) {
        val width = bounds.width.value
        assertTrue(
            "Expected $label width ($width dp) to be > 0 and <= $maxMeasureDp dp",
            width > 0f && width <= maxMeasureDp + 1f,
        )
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val nodeCenterX = (bounds.left.value + bounds.right.value) / 2f
        assertTrue(
            "Expected $label center ($nodeCenterX dp) to be centered on root ($rootCenterX dp)",
            abs(nodeCenterX - rootCenterX) <= 4f,
        )
    }

    private fun assertWithinCenteredColumn(
        bounds: DpRect,
        rootBounds: DpRect,
        label: String,
        measureDp: Float = 520f,
    ) {
        val rootCenterX = (rootBounds.left.value + rootBounds.right.value) / 2f
        val columnLeft = rootCenterX - measureDp / 2f
        val columnRight = rootCenterX + measureDp / 2f
        assertTrue(
            "Expected $label left (${bounds.left.value} dp) >= column left ($columnLeft dp)",
            bounds.left.value >= columnLeft - 2f,
        )
        assertTrue(
            "Expected $label right (${bounds.right.value} dp) <= column right ($columnRight dp)",
            bounds.right.value <= columnRight + 2f,
        )
    }

    private fun seededInventoryState(): InventoryState {
        val rootId = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val clothingId = UUID.fromString("10000000-0000-0000-0000-000000000002")
        return InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1, 0),
            ),
            items = linkedMapOf(
                rootId to emptyList(),
                clothingId to emptyList(),
            ),
            loaded = setOf(rootId, clothingId),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostKeepsWideGridAndWorkspaceScreensFullWidth() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousGridKey = host.activeGrid.value.key
        host.subViews.reset()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", seededInventoryState())
        setSessionFlow(host.session, "_parcel", null)
        host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
        host.inventoryNavigation.selectTab("all", recordHistory = false)

        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_MAP)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    Box(Modifier.fillMaxSize()) {
                        SubViewBarHost(
                            host = host,
                            screenKey = activeScreenKey,
                            hideOnLcars = false,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()

            fun assertFullWidth(label: String) {
                val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Expected $label width (${barBounds.width.value} dp) to exceed 520dp and stay full width (>= ${rootBounds.width.value - 24f} dp)",
                    barBounds.width.value > 520f && barBounds.width.value >= rootBounds.width.value - 24f,
                )
            }

            fun assertCenteredReading(label: String) {
                val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertHorizontallyCenteredWithinMeasure(barBounds, rootBounds, label)
            }

            // SCREEN_MAP stays full width.
            assertFullWidth("Press SubViewBarHost(MAP)")

            // SCREEN_PARCEL: "media" and "general" center within 520dp; "terraform" is full width only
            // when a parcel is loaded and parcel bounds mode is active.
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "media")
                activeScreenKey = ScreenSubViewRegistry.SCREEN_PARCEL
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PARCEL media)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PARCEL general)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "terraform")
                host.subViews.setParcelTerraformBoundsActive(true)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PARCEL terraform with null parcel)")

            composeRule.runOnIdle {
                setSessionFlow(
                    host.session,
                    "_parcel",
                    ParcelInfo(
                        localId = 7,
                        name = "Sandbox Parcel",
                        description = "Test parcel for SubViewBar width policy.",
                        areaSqm = 1024,
                        ownerId = UUID(0L, 7L),
                        maxPrims = 351,
                        totalPrims = 12,
                        musicUrl = "",
                        mediaUrl = "",
                    ),
                )
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(PARCEL terraform bounds active)")

            composeRule.runOnIdle {
                host.subViews.setParcelTerraformBoundsActive(false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PARCEL terraform brush mode)")

            // SCREEN_SEARCH: "places" centers within 520dp; "destinations" is full width only when
            // the active grid provides a non-blank destinations URL.
            composeRule.runOnIdle {
                host.selectActiveGrid(Grid.AGNI.key)
                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "places")
                activeScreenKey = ScreenSubViewRegistry.SCREEN_SEARCH
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(SEARCH places)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_SEARCH, "destinations")
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(SEARCH destinations with URL)")

            composeRule.runOnIdle {
                host.selectActiveGrid(Grid.LOCAL.key)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(SEARCH destinations with blank URL)")

            // SCREEN_OUTFITS: "saved" and "starters" follow grid vs list mode; "outfits" centers within 520dp.
            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
                activeScreenKey = ScreenSubViewRegistry.SCREEN_OUTFITS
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(OUTFITS saved grid)")

            composeRule.runOnIdle {
                host.subViews.setOutfitsGridMode("saved", false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(OUTFITS saved list)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "starters")
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(OUTFITS starters grid)")

            composeRule.runOnIdle {
                host.subViews.setOutfitsGridMode("starters", false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(OUTFITS starters list)")

            composeRule.runOnIdle {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(OUTFITS outfits)")

            // SCREEN_INVENTORY: non-empty non-marketplace grid mode is full width; list, empty, and marketplace center.
            composeRule.runOnIdle {
                activeScreenKey = ScreenSubViewRegistry.SCREEN_INVENTORY
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(INVENTORY grid non-empty)")

            composeRule.runOnIdle {
                host.inventoryNavigation.selectTab("marketplace", recordHistory = false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(INVENTORY marketplace)")

            composeRule.runOnIdle {
                host.inventoryNavigation.selectTab("all", recordHistory = false)
                host.prefs.inventoryLayoutMode = InventoryLayoutMode.LIST.prefValue
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(INVENTORY list)")

            composeRule.runOnIdle {
                host.prefs.inventoryLayoutMode = InventoryLayoutMode.GRID.prefValue
                setSessionFlow(host.session, "_inventory", InventoryState())
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(INVENTORY grid empty)")

            // SCREEN_RADAR: follows two-pane active state.
            composeRule.runOnIdle {
                host.subViews.setRadarTwoPaneActive(false)
                activeScreenKey = ScreenSubViewRegistry.SCREEN_RADAR
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(RADAR single-pane)")

            composeRule.runOnIdle {
                host.subViews.setRadarTwoPaneActive(true)
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(RADAR two-pane)")

            composeRule.runOnIdle {
                host.subViews.setRadarTwoPaneActive(false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(RADAR single-pane after reset)")

            // SCREEN_PEOPLE: follows Friends two-pane active state.
            composeRule.runOnIdle {
                host.subViews.setFriendsTwoPaneActive(false)
                activeScreenKey = ScreenSubViewRegistry.SCREEN_PEOPLE
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PEOPLE single-pane)")

            composeRule.runOnIdle {
                host.subViews.setFriendsTwoPaneActive(true)
            }
            composeRule.waitForIdle()
            assertFullWidth("Press SubViewBarHost(PEOPLE two-pane)")

            composeRule.runOnIdle {
                host.subViews.setFriendsTwoPaneActive(false)
            }
            composeRule.waitForIdle()
            assertCenteredReading("Press SubViewBarHost(PEOPLE single-pane after reset)")
        } finally {
            setSessionFlow(host.session, "_parcel", null)
            host.selectActiveGrid(previousGridKey)
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostAlignsWithRadarAndFriendsTwoPaneAndResetsOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val friendId = UUID(0L, 42L)
        var activeScreen by mutableStateOf<String?>(ScreenSubViewRegistry.SCREEN_RADAR)
        var containerWidthDp by mutableStateOf(1024.dp)
        var layoutClass by mutableStateOf(classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT))

        try {
            host.subViews.reset()
            setSessionFlow(
                host.session,
                "_friends",
                listOf(
                    Friend(
                        id = friendId,
                        name = "Alice Example",
                        online = true,
                        rightsGiven = FriendRights.ONLINE,
                        rightsHas = FriendRights.ONLINE,
                    ),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Column(Modifier.size(containerWidthDp, 768.dp)) {
                            activeScreen?.let { screenKey ->
                                SubViewBarHost(
                                    host = host,
                                    screenKey = screenKey,
                                    hideOnLcars = false,
                                )
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                when (activeScreen) {
                                    ScreenSubViewRegistry.SCREEN_RADAR -> RadarScreen(
                                        host = host,
                                        showSubViewFilterBar = true,
                                    )

                                    ScreenSubViewRegistry.SCREEN_PEOPLE -> FriendsScreen(
                                        host = host,
                                        showSubViewFilterBar = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Radar at 1024dp: two-pane active -> SubViewBarHost spans full width.
            assertTrue("Expected radarTwoPaneActive=true at 1024dp", host.subViews.radarTwoPaneActive.value)
            val radarWideBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(RADAR two-pane) width (${radarWideBar.width}) >= 900dp",
                radarWideBar.width >= 900.dp,
            )

            // Narrowing Radar to 500dp switches to single-pane -> radarTwoPaneActive resets to false.
            composeRule.runOnIdle {
                containerWidthDp = 500.dp
                layoutClass = classifyWindowLayout(500f, 768f, WindowPostureState.FLAT)
            }
            composeRule.waitForIdle()
            assertFalse("Expected radarTwoPaneActive=false at 500dp", host.subViews.radarTwoPaneActive.value)

            // Restore 1024dp and switch to Friends: Radar disposes cleanly, Friends starts single-pane.
            composeRule.runOnIdle {
                containerWidthDp = 1024.dp
                layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
                activeScreen = ScreenSubViewRegistry.SCREEN_PEOPLE
            }
            composeRule.waitForIdle()
            assertFalse("Expected radarTwoPaneActive=false after leaving Radar", host.subViews.radarTwoPaneActive.value)
            assertFalse("Expected friendsTwoPaneActive=false with no selected friend", host.subViews.friendsTwoPaneActive.value)
            val friendsSingleBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(PEOPLE single-pane) width (${friendsSingleBar.width}) <= 524dp",
                friendsSingleBar.width <= 524.dp,
            )

            // Selecting a friend on 1024dp opens two-pane detail -> SubViewBarHost expands to full width.
            val _ = composeRule.onNodeWithText("Alice Example").performClick()
            composeRule.waitForIdle()
            assertTrue("Expected friendsTwoPaneActive=true when friend detail pane is open", host.subViews.friendsTwoPaneActive.value)
            val friendsTwoPaneBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(PEOPLE two-pane) width (${friendsTwoPaneBar.width}) >= 900dp",
                friendsTwoPaneBar.width >= 900.dp,
            )

            // Leaving Friends resets friendsTwoPaneActive cleanly on disposal.
            composeRule.runOnIdle {
                activeScreen = null
            }
            composeRule.waitForIdle()
            assertFalse("Expected friendsTwoPaneActive=false after leaving Friends", host.subViews.friendsTwoPaneActive.value)
        } finally {
            setSessionFlow(host.session, "_friends", emptyList<Friend>())
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostHonorsReportedWidthPolicyOverridePrecedence() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_CHAT)

        try {
            host.subViews.reset()
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    Box(Modifier.fillMaxSize()) {
                        SubViewBarHost(
                            host = host,
                            screenKey = activeScreenKey,
                            hideOnLcars = false,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()

            // Without an override, SCREEN_CHAT falls back to READING width.
            val initialBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertHorizontallyCenteredWithinMeasure(initialBounds, rootBounds, "Press SubViewBarHost(CHAT fallback)")

            // Reporting FULL_WORKSPACE overrides the fallback and expands to full width.
            composeRule.runOnIdle {
                host.subViews.setActiveWidthPolicy(
                    ScreenSubViewRegistry.SCREEN_CHAT,
                    SubViewBarWidthPolicy.FULL_WORKSPACE,
                )
            }
            composeRule.waitForIdle()
            val expandedBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected overridden Press SubViewBarHost(CHAT) width (${expandedBounds.width}) >= 900dp",
                expandedBounds.width >= 900.dp,
            )

            // Reporting READING on SCREEN_MAP overrides its FULL_WORKSPACE fallback.
            composeRule.runOnIdle {
                host.subViews.setActiveWidthPolicy(
                    ScreenSubViewRegistry.SCREEN_MAP,
                    SubViewBarWidthPolicy.READING,
                )
                activeScreenKey = ScreenSubViewRegistry.SCREEN_MAP
            }
            composeRule.waitForIdle()
            val narrowedMapBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertHorizontallyCenteredWithinMeasure(narrowedMapBounds, rootBounds, "Press SubViewBarHost(MAP READING override)")

            // Clearing the override restores the SCREEN_MAP FULL_WORKSPACE fallback.
            composeRule.runOnIdle {
                host.subViews.clearActiveWidthPolicy(ScreenSubViewRegistry.SCREEN_MAP)
            }
            composeRule.waitForIdle()
            val restoredMapBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected cleared Press SubViewBarHost(MAP) width (${restoredMapBounds.width}) >= 900dp",
                restoredMapBounds.width >= 900.dp,
            )
        } finally {
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostAlignsWithOutfitsBomLayerManagerAndClearsOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var showOutfits by mutableStateOf(true)

        try {
            host.subViews.reset()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    Column(Modifier.size(1024.dp, 768.dp)) {
                        SubViewBarHost(
                            host = host,
                            screenKey = ScreenSubViewRegistry.SCREEN_OUTFITS,
                            hideOnLcars = false,
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            if (showOutfits) {
                                OutfitsAppearanceScreen(host = host)
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Initial Worn tab uses READING width.
            assertEquals(
                SubViewBarWidthPolicy.READING,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
            val wornBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(OUTFITS worn) width (${wornBar.width}) <= 524dp",
                wornBar.width <= 524.dp,
            )

            // Opening the BoM Layer Manager widens SubViewBarHost to WIDE_GRID.
            val _ = composeRule.onNodeWithTag("outfits_tab_layers").performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
            val bomBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(OUTFITS BoM Layer Manager) width (${bomBar.width}) >= 900dp",
                bomBar.width >= 900.dp,
            )

            // Closing the BoM Layer Manager restores READING width.
            val _ = composeRule.onNodeWithTag("bom_back_to_outfits_button").performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.READING,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
            val restoredBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(OUTFITS worn restored) width (${restoredBar.width}) <= 524dp",
                restoredBar.width <= 524.dp,
            )

            // Disposing OutfitsAppearanceScreen clears the reported override.
            composeRule.runOnIdle {
                showOutfits = false
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected OUTFITS width policy override to clear on disposal",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
        } finally {
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostAlignsWithGroupsChatTwoPaneAndGuardsSecondaryHosts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID(0L, 99L)
        val groupName = "Builders Guild"
        var containerWidthDp by mutableStateOf(1024.dp)
        var layoutClass by mutableStateOf(classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT))
        var showMainGroupsChat by mutableStateOf(true)
        var showBubbleGroupsChat by mutableStateOf(false)
        var showFloaterOutfits by mutableStateOf(false)
        var showSplitCockpitOutfits by mutableStateOf(false)

        try {
            host.subViews.reset()
            host.chatNavigationState.clearAll()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
            setSessionFlow(
                host.session,
                "_groups",
                listOf(GroupInfo(id = groupId, name = groupName, acceptNotices = true)),
            )
            host.chatNavigationState.openGroup(groupId, groupName)
            val bubbleNavState = ChatNavigationStateStore().apply {
                openGroup(groupId, groupName)
            }

            composeRule.setContent {
                CompositionLocalProvider(LocalWindowLayoutClass provides layoutClass) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                        Column(Modifier.size(containerWidthDp, 768.dp)) {
                            SubViewBarHost(
                                host = host,
                                screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                                hideOnLcars = false,
                            )
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if (showMainGroupsChat) {
                                    GroupsChat(
                                        host = host,
                                        groupTarget = null,
                                        isConnected = true,
                                    )
                                }
                                if (showBubbleGroupsChat) {
                                    GroupsChat(
                                        host = host,
                                        groupTarget = groupId to groupName,
                                        isConnected = true,
                                        chatNavigationState = bubbleNavState,
                                        consumeHostTargets = false,
                                        clearNotificationOnOpen = false,
                                    )
                                }
                                if (showFloaterOutfits) {
                                    CompositionLocalProvider(LocalEmbeddedInFloater provides true) {
                                        OutfitsAppearanceScreen(host = host)
                                    }
                                }
                                if (showSplitCockpitOutfits) {
                                    CompositionLocalProvider(LocalInSplitCockpitPane provides true) {
                                        OutfitsAppearanceScreen(host = host)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Main-shell GroupsChat on 1024dp tablet starts with roster closed, so all chrome stays at READING width.
            assertNull(
                "Expected CHAT width policy override to remain null while roster is closed",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val closedRosterBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT roster closed) width (${closedRosterBar.width}) <= 524dp",
                closedRosterBar.width <= 524.dp,
            )
            val closedRosterHeader = composeRule.onNodeWithTag("group_thread_header", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press GroupSessionHeader(roster closed) width (${closedRosterHeader.width}) <= 524dp",
                closedRosterHeader.width <= 524.dp,
            )
            val closedRosterComposerInput = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val closedRosterComposerSend = composeRule.onNodeWithTag("chat_composer_send", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val closedRosterComposerSpan = closedRosterComposerSend.right - closedRosterComposerInput.left
            assertTrue(
                "Expected Press GroupChat Composer(roster closed) span ($closedRosterComposerSpan) <= 524dp",
                closedRosterComposerSpan <= 524.dp,
            )

            // Opening the roster pane on 1024dp activates two-pane mode and expands all Group Chat chrome to FULL_WORKSPACE.
            val _ = composeRule.onNodeWithTag("group_roster_toggle", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.FULL_WORKSPACE,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val wideChatBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT two-pane) width (${wideChatBar.width}) >= 900dp",
                wideChatBar.width >= 900.dp,
            )
            val wideHeader = composeRule.onNodeWithTag("group_thread_header", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press GroupSessionHeader(roster open) width (${wideHeader.width}) >= 900dp",
                wideHeader.width >= 900.dp,
            )
            val wideComposerInput = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val wideComposerSend = composeRule.onNodeWithTag("chat_composer_send", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val wideComposerSpan = wideComposerSend.right - wideComposerInput.left
            assertTrue(
                "Expected Press GroupChat Composer(roster open) span ($wideComposerSpan) >= 700dp",
                wideComposerSpan >= 700.dp,
            )

            // Narrowing viewport to single-pane width while roster is open clears the override and restores READING width.
            composeRule.runOnIdle {
                containerWidthDp = 500.dp
                layoutClass = classifyWindowLayout(500f, 768f, WindowPostureState.FLAT)
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected CHAT width policy override to clear at narrow viewport",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )

            // Restoring 1024dp with roster still open re-applies FULL_WORKSPACE; closing the roster restores READING width.
            composeRule.runOnIdle {
                containerWidthDp = 1024.dp
                layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.FULL_WORKSPACE,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )

            val _ = composeRule.onNodeWithTag("group_roster_toggle", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            assertNull(
                "Expected CHAT width policy override to clear when closing roster",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val reclosedRosterBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT roster re-closed) width (${reclosedRosterBar.width}) <= 524dp",
                reclosedRosterBar.width <= 524.dp,
            )
            val reclosedRosterHeader = composeRule.onNodeWithTag("group_thread_header", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press GroupSessionHeader(roster re-closed) width (${reclosedRosterHeader.width}) <= 524dp",
                reclosedRosterHeader.width <= 524.dp,
            )
            val reclosedComposerInput = composeRule.onNodeWithTag("chat_composer_input", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val reclosedComposerSend = composeRule.onNodeWithTag("chat_composer_send", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val reclosedComposerSpan = reclosedComposerSend.right - reclosedComposerInput.left
            assertTrue(
                "Expected Press GroupChat Composer(roster re-closed) span ($reclosedComposerSpan) <= 524dp",
                reclosedComposerSpan <= 524.dp,
            )

            // Re-opening the roster and closing the group thread clears the override and restores READING width.
            val _ = composeRule.onNodeWithTag("group_roster_toggle", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.FULL_WORKSPACE,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )

            composeRule.runOnIdle {
                host.chatNavigationState.clearActiveGroup()
            }
            composeRule.waitForIdle()
            assertNull(
                "Expected CHAT width policy override to clear when closing group thread",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val closedThreadBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected Press SubViewBarHost(CHAT thread closed) width (${closedThreadBar.width}) <= 524dp",
                closedThreadBar.width <= 524.dp,
            )

            // Opening bubble chat (consumeHostTargets = false) on a wide viewport, even with roster open, must NOT widen main shell bar.
            composeRule.runOnIdle {
                showMainGroupsChat = false
                showBubbleGroupsChat = true
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("group_roster_toggle", useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            assertNull(
                "Expected bubble GroupsChat (consumeHostTargets=false) not to overwrite main shell CHAT width policy",
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_CHAT),
            )
            val bubbleBar = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected main shell SubViewBarHost to stay <= 524dp while bubble chat is open (was ${bubbleBar.width})",
                bubbleBar.width <= 524.dp,
            )

            // Secondary hosts (desktop floater & split-cockpit pane) must not overwrite or clear main-shell OUTFITS policy.
            composeRule.runOnIdle {
                host.subViews.setActiveWidthPolicy(
                    ScreenSubViewRegistry.SCREEN_OUTFITS,
                    SubViewBarWidthPolicy.WIDE_GRID,
                )
                showBubbleGroupsChat = false
                showFloaterOutfits = true
                showSplitCockpitOutfits = true
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )

            // Disposing secondary hosts must not clear the main-shell OUTFITS policy.
            composeRule.runOnIdle {
                showFloaterOutfits = false
                showSplitCockpitOutfits = false
            }
            composeRule.waitForIdle()
            assertEquals(
                SubViewBarWidthPolicy.WIDE_GRID,
                host.subViews.activeWidthPolicy(ScreenSubViewRegistry.SCREEN_OUTFITS),
            )
        } finally {
            host.chatNavigationState.clearAll()
            setSessionFlow(host.session, "_groups", emptyList<GroupInfo>())
            host.subViews.reset()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressSubViewBarHostRespectsBookMaxWidthDpOuterCap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.imTarget.value = null
        host.conferenceTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                Box(Modifier.fillMaxSize()) {
                    SubViewBarHost(
                        host = host,
                        screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                        hideOnLcars = false,
                        bookMaxWidthDp = 352.dp,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val barBounds = composeRule.onNodeWithTag("themed_segmented_subview_bar", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected BOOK-clamped Press SubViewBarHost width (${barBounds.width.value} dp) <= 352 dp",
            barBounds.width.value <= 352f + 1f,
        )
        assertTrue(
            "Expected BOOK-clamped Press SubViewBarHost right edge (${barBounds.right.value} dp) <= 352 dp",
            barBounds.right.value <= 352f + 1f,
        )
        val trailingBounds = composeRule.onNodeWithTag(
            "themed_segmented_subview_bar_trailing",
            useUnmergedTree = true,
        ).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "Expected BOOK-clamped ChatSubViewTrailingActions right edge (${trailingBounds.right.value} dp) <= 352 dp",
            trailingBounds.right.value <= 352f + 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressAutoReplaceDialogHostClampsTo520dpAndRendersEditorialMastheadOn1024dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            AutoReplaceSettingsDialogHost(
                host = app.host,
                onDismiss = {},
            )
        }

        val paneBounds = composeRule.onNodeWithTag("hinge_safe_auto_replace_settings_pane")
            .getUnclippedBoundsInRoot()
        val frameBounds = composeRule.onNodeWithTag("auto_replace_settings_modal_frame")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(frameBounds, paneBounds, "Press AutoReplaceSettingsDialogHost 1024dp")

        val _ = composeRule.onNodeWithTag("auto_replace_editorial_divider", useUnmergedTree = true).assertExists()
        val titleNode = composeRule.onNodeWithText("Auto-Replace Settings").assertIsDisplayed().fetchSemanticsNode()
        val families = extractFontFamilies(titleNode)
        assertTrue(
            "Expected AutoReplaceSettingsDialogHost title under Press to use serif bodyFontFamily (${LayoutPacks.PRESS.bodyFontFamily}), got $families",
            families.contains(LayoutPacks.PRESS.bodyFontFamily),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressAutoReplaceDialogHostClampsTo520dpOn1280dpDesktop() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            AutoReplaceSettingsDialogHost(
                host = app.host,
                onDismiss = {},
            )
        }

        val paneBounds = composeRule.onNodeWithTag("hinge_safe_auto_replace_settings_pane")
            .getUnclippedBoundsInRoot()
        val frameBounds = composeRule.onNodeWithTag("auto_replace_settings_modal_frame")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(frameBounds, paneBounds, "Press AutoReplaceSettingsDialogHost 1280dp")
        val _ = composeRule.onNodeWithTag("auto_replace_editorial_divider", useUnmergedTree = true).assertExists()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressAutoReplaceScreenAlignsTopBarWithReadingColumnAndRendersDoubleEditorialDivider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                AutoReplaceSettingsScreen(
                    host = app.host,
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("auto_replace_top_bar_content", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onNodeWithTag("auto_replace_editorial_divider", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        val switchBounds = composeRule.onNodeWithTag("auto_replace_master_switch")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertHorizontallyCenteredWithinMeasure(topBarBounds, rootBounds, "Press AutoReplace top bar content")
        assertHorizontallyCenteredWithinMeasure(dividerBounds, rootBounds, "Press AutoReplace editorial divider")
        assertWithinCenteredColumn(switchBounds, rootBounds, "Press AutoReplace master switch")

        composeRule.runOnIdle { activeLayout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("auto_replace_editorial_divider", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun pressAutoReplaceDialogHostRemainsFullScreenOn360dpCompactPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setPressContent {
            AutoReplaceSettingsDialogHost(
                host = app.host,
                onDismiss = {},
            )
        }

        val _ = composeRule.onNodeWithTag("auto_replace_settings_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("auto_replace_back_button").assertIsDisplayed()
        composeRule.onNodeWithTag("auto_replace_settings_modal_frame").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressEditorialShellWrapsLongSubtitleWithin46ChCapAndHidesInCompactHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val longSubtitle =
            "Caledon Oxbridge University · Victorian Reading Room, Broadsheet Plaza & Grand Municipal Conservatory · 128,128"
        var compactHeight by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = true,
                        selected = NavDestination.CHAT,
                    ).copy(
                        subtitle = longSubtitle,
                        isCompactHeight = compactHeight,
                    ),
                ) {
                    Text("Body")
                }
            }
        }
        composeRule.waitForIdle()

        val subtitleNode = composeRule.onNodeWithText(longSubtitle)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val layoutResults = extractTextLayoutResults(subtitleNode)
        assertTrue("Expected subtitle text layout results", layoutResults.isNotEmpty())
        val layout = layoutResults.first()
        assertTrue(
            "PressEditorialShell subtitle must wrap across multiple lines, got lineCount=${layout.lineCount}",
            layout.lineCount >= 2,
        )
        assertEquals(12.sp, layout.layoutInput.style.fontSize)
        assertEquals(0.sp, layout.layoutInput.style.letterSpacing)

        val subtitleBounds = composeRule.onNodeWithText(longSubtitle).getUnclippedBoundsInRoot()
        assertTrue(
            "PressEditorialShell subtitle width (${subtitleBounds.width}) must stay within 46ch-equivalent cap (<= 305.dp)",
            subtitleBounds.width <= 305.dp,
        )

        composeRule.runOnIdle { compactHeight = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(longSubtitle).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressCompactTranscriptListClampsTo520dpAndUsesZeroDpStackSpacing() {
        val sampleMessages = listOf(
            TranscriptMessage(
                id = 1L,
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
                senderHeader = "Ada Lovelace",
                bodyText = "First compact transcript message in Press editorial measure.",
                senderId = UUID.fromString("00000000-0000-0000-0000-000000000101"),
                actionSenderName = "Ada Lovelace",
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 2L,
                timestampMs = 1_700_000_060_000L,
                outgoing = false,
                senderHeader = "Grace Hopper",
                bodyText = "Second compact transcript message verifying 0dp hairline stack spacing.",
                senderId = UUID.fromString("00000000-0000-0000-0000-000000000102"),
                actionSenderName = "Grace Hopper",
                isObject = false,
                isHistorical = false,
            ),
        )

        setPressContent {
            CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides true) {
                Box(modifier = Modifier.fillMaxSize()) {
                    TranscriptList(
                        messages = sampleMessages,
                        emptyMessage = "No messages",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "compact_msg_",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("chat_transcript_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(
            bounds = listBounds,
            rootBounds = rootBounds,
            label = "Press compact TranscriptList",
        )

        val row1Bounds = composeRule.onNodeWithTag("compact_msg_1", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val row2HeaderBounds = composeRule.onNodeWithTag("compact_msg_actions_2", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val gapDp = row2HeaderBounds.top.value - row1Bounds.bottom.value
        assertTrue(
            "Expected adjacent Press compact TranscriptList items to have 0dp gap, got $gapDp dp",
            abs(gapDp) <= 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressUnboundedAndEmptyTranscriptListClampTo520dpCentered() {
        val sampleMessages = listOf(
            TranscriptMessage(
                id = 11L,
                timestampMs = 1_700_000_000_000L,
                outgoing = false,
                senderHeader = "Alan Turing",
                bodyText = "Unbounded-height transcript row inside verticalScroll parent.",
                senderId = UUID.fromString("00000000-0000-0000-0000-000000000103"),
                actionSenderName = "Alan Turing",
                isObject = false,
                isHistorical = false,
            ),
        )
        var showEmpty by mutableStateOf(false)

        setPressContent {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                TranscriptList(
                    messages = if (showEmpty) emptyList() else sampleMessages,
                    emptyMessage = "No transcript messages yet",
                    clipboardLabel = "Chat",
                    rowTestTagPrefix = "unbounded_msg_",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        val rootBounds = composeRule.onRoot().getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("chat_transcript_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertHorizontallyCenteredWithinMeasure(
            bounds = listBounds,
            rootBounds = rootBounds,
            label = "Press unbounded TranscriptList",
        )

        composeRule.runOnIdle { showEmpty = true }
        composeRule.waitForIdle()

        val emptyTextBounds = composeRule.onNodeWithText("No transcript messages yet")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertWithinCenteredColumn(
            bounds = emptyTextBounds,
            rootBounds = rootBounds,
            label = "Press empty TranscriptList state",
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun pressDesktopModalOverlayDialogClampsReadingModeTo520dpAndAllowsWideOptOut() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        var activeLayout by mutableStateOf(LayoutPacks.PRESS)
        var applyReadingMeasure by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    DesktopModalOverlayDialog(
                        title = "Settings",
                        onDismissRequest = {},
                        applyReadingMeasure = applyReadingMeasure,
                    ) {
                        Text(
                            text = "Desktop modal body",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val pressReadingBounds = composeRule.onNodeWithTag("desktop_modal_overlay_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Press reading-mode DesktopModalOverlayDialog width (${pressReadingBounds.width.value} dp) <= 520 dp",
            pressReadingBounds.width.value in 480f..521f,
        )

        composeRule.runOnIdle { applyReadingMeasure = false }
        composeRule.waitForIdle()

        val pressWideOptOutBounds = composeRule.onNodeWithTag("desktop_modal_overlay_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Press wide opt-out DesktopModalOverlayDialog width (${pressWideOptOutBounds.width.value} dp) > 520 dp and <= 720 dp",
            pressWideOptOutBounds.width.value > 520f + 1f && pressWideOptOutBounds.width.value <= 720f + 1f,
        )

        composeRule.runOnIdle {
            activeLayout = LayoutPacks.DEFAULT
            applyReadingMeasure = true
        }
        composeRule.waitForIdle()

        val nonPressBounds = composeRule.onNodeWithTag("desktop_modal_overlay_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected non-Press DesktopModalOverlayDialog width (${nonPressBounds.width.value} dp) > 520 dp and <= 720 dp",
            nonPressBounds.width.value > 520f + 1f && nonPressBounds.width.value <= 720f + 1f,
        )
    }

    @Test
    fun resolveDesktopMoreModalApplyReadingMeasureRespectsReadingAndWideTools() {
        assertTrue(resolveDesktopMoreModalApplyReadingMeasure(null))
        assertTrue(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.SETTINGS))
        assertTrue(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.PROFILE))
        assertTrue(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.DIAGNOSTICS))
        assertFalse(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.INVENTORY))
        assertFalse(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.OUTFITS))
        assertFalse(resolveDesktopMoreModalApplyReadingMeasure(MoreScreen.PERFORMANCE_DECK))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun pressShellHeaderRendersHairlineReturnToTabActionAndNavigatesBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var returnedTo: NavDestination? = null
        var returnDestination by mutableStateOf<NavDestination?>(NavDestination.WORLD)

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            val moreHeaderHostCallback: (ShellSubscreenHeader?) -> Unit = remember(controller) {
                { header -> controller.set("more_subscreen", header) }
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                    LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_EDITORIAL,
                            state = makePressShellState(
                                host = host,
                                isWide = false,
                                selected = NavDestination.MORE,
                                subscreenHeader = controller.activeHeader,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                MoreScreen(
                                    host = host,
                                    returnDestination = returnDestination,
                                    onReturnToDestination = { returnedTo = it },
                                )
                            }
                        }
                    }
                }
            }
        }

        try {
            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
            val chipBounds = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val titleSlotBounds = composeRule.onNodeWithTag("shell_header_title_slot")
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Press shell return-to-tab chip width (${chipBounds.width}) must stay within 176.dp cap",
                chipBounds.width <= 176.dp + 1.dp,
            )
            assertTrue(
                "Press shell return-to-tab chip (${chipBounds.left}) must not overlap title slot (${titleSlotBounds.right})",
                titleSlotBounds.right <= chipBounds.left + 1.dp,
            )
            assertTrue(
                "Press shell return-to-tab chip (${chipBounds.right}) must stay within 360.dp viewport",
                chipBounds.right <= 361.dp,
            )

            val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.WORLD, returnedTo)

            composeRule.runOnUiThread {
                returnDestination = null
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun pressInlineSubscreenHeaderRendersHairlineReturnToTabActionAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var returnedTo: NavDestination? = null
        var returnDestination by mutableStateOf<NavDestination?>(NavDestination.INVENTORY)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        MoreScreen(
                            host = host,
                            returnDestination = returnDestination,
                            onReturnToDestination = { returnedTo = it },
                        )
                    }
                }
            }
        }

        try {
            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.AVATAR_RENDER_SETTINGS.name)
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
            val titleBounds = composeRule.onNodeWithTag("more_subscreen_title")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val chipBounds = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Press inline return-to-tab chip width (${chipBounds.width}) must stay within 176.dp cap",
                chipBounds.width <= 176.dp + 1.dp,
            )
            assertTrue(
                "Press inline return-to-tab chip (${chipBounds.left}) must not overlap title (${titleBounds.right})",
                titleBounds.right <= chipBounds.left + 1.dp,
            )
            assertTrue(
                "Press inline return-to-tab chip (${chipBounds.right}) must stay within 360.dp viewport",
                chipBounds.right <= 361.dp,
            )

            val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
            composeRule.waitForIdle()
            assertEquals(NavDestination.INVENTORY, returnedTo)

            composeRule.runOnUiThread {
                returnDestination = null
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.AVATAR_RENDER_SETTINGS.name)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("more_return_tab_chip").assertDoesNotExist()
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    private fun extractNodeBackgroundColors(layoutInfo: LayoutInfo): List<Color> = layoutInfo.getModifierInfo().mapNotNull { info ->
        val modifier = info.modifier
        if (modifier.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
        val colorField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
            .firstOrNull()
        colorField?.let { field ->
            field.isAccessible = true
            when (val raw = field.get(modifier)) {
                is Color -> raw
                is Long -> Color(raw.toULong())
                else -> null
            }
        }
    }

    @Test
    fun pressDialogFooterRendersDoubleEditorialDividerOverTransparentActionRowInStandardAndHighContrast() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = highContrast,
            ) {
                ThemedDialog(
                    onDismissRequest = {},
                    title = "Confirm Action",
                    confirmButton = {
                        ThemedButton(onClick = {}) {
                            Text("Confirm")
                        }
                    },
                    dismissButton = {
                        ThemedButton(onClick = {}) {
                            Text("Cancel")
                        }
                    },
                ) {
                    Text("Press editorial dialog body")
                }
            }
        }

        composeRule.waitForIdle()
        val standardDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard Press dialog footer divider must render double editorial height >= 3.5.dp, got ${standardDividerBounds.height}",
            standardDividerBounds.height >= 3.5.dp,
        )
        val standardFooterNode = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val standardFooterBackgrounds = extractNodeBackgroundColors(standardFooterNode.layoutInfo)
        assertTrue(
            "Standard Press dialog footer action row must stay transparent, got $standardFooterBackgrounds",
            standardFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )

        highContrast = true
        composeRule.waitForIdle()
        val hcDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Press dialog footer divider (${hcDividerBounds.height}) must be thicker than standard (${standardDividerBounds.height})",
            hcDividerBounds.height > standardDividerBounds.height,
        )
        val hcFooterNode = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val hcFooterBackgrounds = extractNodeBackgroundColors(hcFooterNode.layoutInfo)
        assertTrue(
            "High-contrast Press dialog footer action row must stay transparent, got $hcFooterBackgrounds",
            hcFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun pressUntitledBottomSheetFooterRendersDoubleEditorialDividerInStandardAndHighContrast() {
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = highContrast,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(modifier = Modifier.fillMaxSize()) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Press Untitled Sheet",
                        sheetState = sheetState,
                        playTransitionSound = false,
                        footer = {
                            Text("Close")
                        },
                    ) {
                        Text("Untitled sheet body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val standardBounds = composeRule
            .onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard Press untitled sheet footer divider must render double editorial height >= 3.5.dp, got ${standardBounds.height}",
            standardBounds.height >= 3.5.dp,
        )

        highContrast = true
        composeRule.waitForIdle()
        val hcBounds = composeRule
            .onNodeWithTag("bottom_sheet_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Press untitled sheet footer divider (${hcBounds.height}) must be thicker than standard (${standardBounds.height})",
            hcBounds.height > standardBounds.height,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun pressTitledBottomSheetAndToolPanelFootersRenderDoubleEditorialDividerInStandardAndHighContrast() {
        var highContrast by mutableStateOf(false)
        var showSheet by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.PRESS,
                highContrastOverride = highContrast,
            ) {
                if (showSheet) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    Surface(modifier = Modifier.fillMaxSize()) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            title = "Press Titled Sheet",
                            sheetState = sheetState,
                            playTransitionSound = false,
                            footer = {
                                Text("Sheet Footer")
                            },
                        ) {
                            Text("Titled sheet body")
                        }
                    }
                } else {
                    ThemedToolPanel(
                        title = "Press Tool Panel",
                        embeddedInSheet = false,
                        modifier = Modifier.fillMaxWidth(),
                        footer = {
                            Text("Panel Footer")
                        },
                    ) {
                        Text("Tool panel body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val panelStandardBounds = composeRule
            .onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard Press tool panel footer divider must render double editorial height >= 3.5.dp, got ${panelStandardBounds.height}",
            panelStandardBounds.height >= 3.5.dp,
        )

        highContrast = true
        composeRule.waitForIdle()
        val panelHcBounds = composeRule
            .onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Press tool panel footer divider (${panelHcBounds.height}) must be thicker than standard (${panelStandardBounds.height})",
            panelHcBounds.height > panelStandardBounds.height,
        )

        highContrast = false
        showSheet = true
        composeRule.waitForIdle()
        val sheetStandardBounds = composeRule
            .onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Standard Press titled sheet footer divider must render double editorial height >= 3.5.dp, got ${sheetStandardBounds.height}",
            sheetStandardBounds.height >= 3.5.dp,
        )

        highContrast = true
        composeRule.waitForIdle()
        val sheetHcBounds = composeRule
            .onNodeWithTag("tool_panel_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "High-contrast Press titled sheet footer divider (${sheetHcBounds.height}) must be thicker than standard (${sheetStandardBounds.height})",
            sheetHcBounds.height > sheetStandardBounds.height,
        )
    }

    private fun assertPressMastheadRuleClearsAudioButtonAndCeiling(
        viewportWidthDp: Dp,
        fontScale: Float = 1.0f,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.networkMonitor.setOnlineStatus(true)
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var highContrast by mutableStateOf(false)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PRESS,
                    highContrastOverride = highContrast,
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_EDITORIAL,
                        state = ShellChromeState(
                            title = "Local Chat",
                            subtitle = "Welcome Island · 128,128",
                            balance = "L$1,250",
                            isWide = false,
                            isCompactHeight = false,
                            viewportWidthDp = viewportWidthDp,
                            snack = remember { SnackbarHostState() },
                            host = host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.CHAT,
                            onSelectDestination = {},
                            layout = LocalLinkpointLayout.current,
                            look = LocalLinkpointLook.current,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            Text("Body")
                        }
                    }
                }
            }
        }

        for (isHighContrast in listOf(false, true)) {
            highContrast = isHighContrast
            composeRule.waitForIdle()

            val modeLabel = if (isHighContrast) "High Contrast" else "Standard"
            val soundBounds = composeRule
                .onNodeWithTag("topbar_sound_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val ruleBounds = composeRule
                .onNodeWithTag("shell_press_masthead_rule")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val topBarBounds = composeRule
                .onNodeWithTag(SHELL_TOP_BAR_FRAME_TEST_TAG)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Press ($modeLabel, width=$viewportWidthDp, fontScale=$fontScale) DOUBLE_EDITORIAL rule top (${ruleBounds.top}) " +
                    "must sit at or below topbar_sound_button bottom (${soundBounds.bottom})",
                ruleBounds.top >= soundBounds.bottom - 0.5.dp,
            )
            assertTrue(
                "Press ($modeLabel, width=$viewportWidthDp, fontScale=$fontScale) top bar height (${topBarBounds.height}) " +
                    "must stay at or below 76.dp",
                topBarBounds.height <= 76.dp,
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressMastheadDoubleEditorialRuleClearsAudioButtonOn320dpPortrait() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp")
        try {
            assertPressMastheadRuleClearsAudioButtonAndCeiling(viewportWidthDp = 320.dp)
        } finally {
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.5f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressMastheadDoubleEditorialRuleClearsAudioButtonAt1_5xFontScale() {
        assertPressMastheadRuleClearsAudioButtonAndCeiling(viewportWidthDp = 360.dp, fontScale = 1.5f)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 2.0f)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun pressMastheadDoubleEditorialRuleClearsAudioButtonAt2_0xFontScale() {
        assertPressMastheadRuleClearsAudioButtonAndCeiling(viewportWidthDp = 360.dp, fontScale = 2.0f)
    }
}
