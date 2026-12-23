package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LcarsSubViewBarVisibilityRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun lcarsLayout() = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

    private fun prim(localId: Long): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = 0L,
        position = Vec3(128f, 128f, 24f),
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        textures = TextureEntry(
            FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        ),
    )

    @Composable
    private fun makeLcarsState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
    ): ShellChromeState = ShellChromeState(
        title = "LCARS",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,000",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    private fun tabTagFor(screenKey: String, entryId: String): String = when (screenKey) {
        ScreenSubViewRegistry.SCREEN_CHAT -> when (entryId) {
            "local" -> "chat_tab_local"
            "im" -> "chat_tab_messages"
            else -> "chat_tab_groups"
        }

        ScreenSubViewRegistry.SCREEN_PEOPLE -> "people_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_RADAR -> "radar_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_MAP -> "map_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_INVENTORY -> "inventory_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_MUTE_LIST -> "blocked_filter_$entryId"

        ScreenSubViewRegistry.SCREEN_PARCEL -> "parcel_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_SEARCH -> "grid_search_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_PROFILE -> "profile_tab_$entryId"

        ScreenSubViewRegistry.SCREEN_OUTFITS -> when (entryId) {
            "outfits" -> "outfits_tab_outfits"
            "saved" -> "outfits_tab_saved"
            else -> "outfits_tab_appearance"
        }

        else -> "subview_tab_${screenKey.lowercase()}_$entryId"
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactLcarsRendersSubViewBarForAll19LiveShellScreensWithAccessibleTouchTargets() {
        val host = testHost()
        assertEquals(19, ScreenSubViewRegistry.LIVE_SHELL_SCREENS.size)

        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.LIVE_SHELL_SCREENS.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = false,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                        ),
                    ) {
                        Column(Modifier.fillMaxSize()) {
                            SubViewBarHost(
                                host = host,
                                screenKey = activeScreenKey,
                            )
                        }
                    }
                }
            }
        }

        for (screenKey in ScreenSubViewRegistry.LIVE_SHELL_SCREENS) {
            composeRule.runOnUiThread {
                activeScreenKey = screenKey
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("shell_lcars_rail").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()

            val entries = host.subViews.entriesFor(screenKey)
            assertTrue("Expected non-empty sub-views for $screenKey", entries.isNotEmpty())
            val firstTag = tabTagFor(screenKey, entries.first().id)
            val firstBounds = composeRule.onNodeWithTag(firstTag)
                .assertExists()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for $screenKey/$firstTag, was ${firstBounds.height}",
                firstBounds.height >= 48.dp,
            )

            if (entries.size > 1) {
                val secondEntry = entries[1]
                val secondTag = tabTagFor(screenKey, secondEntry.id)
                val _ = composeRule.onNodeWithTag(secondTag).performClick()
                composeRule.waitForIdle()
                assertEquals(
                    "Expected tapping $secondTag to select ${secondEntry.id} for $screenKey",
                    secondEntry.id,
                    host.subViews.activeSubViews.value[screenKey],
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsSuppressesBarOnlyWhenRailHostsMatchingScreenKey() {
        val host = testHost()
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var hostedScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_CHAT)
        var hideOnLcars by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = true,
                            selected = selectedDestination,
                            onSelect = { selectedDestination = it },
                        ),
                    ) {
                        Column(Modifier.fillMaxSize()) {
                            SubViewBarHost(
                                host = host,
                                screenKey = hostedScreenKey,
                                hideOnLcars = hideOnLcars,
                            )
                        }
                    }
                }
            }
        }

        // Wide LCARS with CHAT active: rail hosts CHAT, so SubViewBarHost suppresses duplicate bar.
        val _ = composeRule.onNodeWithTag("shell_lcars_rail").assertExists()
        val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
        composeRule.onNodeWithTag("themed_segmented_subview_bar").assertDoesNotExist()

        // Same wide LCARS rail hosting CHAT, but SubViewBarHost asks for INVENTORY (not hosted by rail): bar renders.
        composeRule.runOnUiThread {
            hostedScreenKey = ScreenSubViewRegistry.SCREEN_INVENTORY
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()

        // Wide LCARS with WORLD active: rail hosts no sub-views, so SubViewBarHost renders for any live screen key.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.WORLD
            hostedScreenKey = ScreenSubViewRegistry.SCREEN_CHAT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lcars_subview_group_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()

        // Wide LCARS with CHAT active and hideOnLcars = false (split-cockpit pane): bar stays visible.
        composeRule.runOnUiThread {
            selectedDestination = NavDestination.CHAT
            hostedScreenKey = ScreenSubViewRegistry.SCREEN_CHAT
            hideOnLcars = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lcars_subview_group_chat").assertExists()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun buildStudioRendersAll8TabsOnCompactLcars() {
        verifyBuildStudioTabsOnLcars(isWide = false, widthDp = 360, heightDp = 800)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun buildStudioRendersAll8TabsOnWideLcars() {
        verifyBuildStudioTabsOnLcars(isWide = true, widthDp = 1024, heightDp = 768)
    }

    private fun verifyBuildStudioTabsOnLcars(
        isWide: Boolean,
        widthDp: Int,
        heightDp: Int,
    ) {
        val host = testHost()
        val obj = prim(localId = 901L)
        host.session.scene.putForTest(obj)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = widthDp.dp, height = heightDp.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = isWide,
                            selected = NavDestination.WORLD,
                            onSelect = {},
                        ),
                    ) {
                        BuildStudioSheet(
                            host = host,
                            selectedObject = obj,
                            initialTab = BuildStudioTab.OBJECT,
                            onClose = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
        assertEquals(8, BuildStudioTab.entries.size)
        for (tab in BuildStudioTab.entries) {
            val tag = "build_tab_${tab.name.lowercase()}"
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val bounds = node.assertExists().getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for $tag, was ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun peopleHubRendersAll5TabsOnCompactLcars() {
        verifyPeopleHubTabsOnLcars(isWide = false, widthDp = 360, heightDp = 800)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun peopleHubRendersAll5TabsOnWideLcarsEvenWhenRailHostsPeopleSubViews() {
        verifyPeopleHubTabsOnLcars(isWide = true, widthDp = 1024, heightDp = 768)
    }

    private fun verifyPeopleHubTabsOnLcars(
        isWide: Boolean,
        widthDp: Int,
        heightDp: Int,
    ) {
        val host = testHost()
        host.activePeopleHubTab.value = PeopleHubTab.FRIENDS.name

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = widthDp.dp, height = heightDp.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = isWide,
                            selected = NavDestination.FRIENDS,
                            onSelect = {},
                        ),
                    ) {
                        PeopleHubScreen(host = host)
                    }
                }
            }
        }

        composeRule.waitForIdle()
        if (isWide) {
            composeRule.onNodeWithTag("lcars_subview_group_people").assertDoesNotExist()
        } else {
            composeRule.onNodeWithTag("shell_lcars_rail").assertDoesNotExist()
        }
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
        assertEquals(5, PeopleHubTab.entries.size)
        for (tab in PeopleHubTab.entries) {
            val tag = "people_hub_tab_${tab.name.lowercase()}"
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val bounds = node.assertExists().getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for $tag, was ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }
        val _ = composeRule.onNodeWithTag("people_subscreen_filter_strip_people").assertIsDisplayed()
        for (entryId in listOf("all", "online", "offline")) {
            val bounds = composeRule.onNodeWithTag("people_tab_$entryId").assertExists().getUnclippedBoundsInRoot()
            assertTrue(
                "Expected >= 48.dp touch target height for people_tab_$entryId, was ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideLcarsRailRendersLocalizedShortLabelsAndFullContentDescriptions() {
        RuntimeEnvironment.setQualifiers("+de")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = true,
                            selected = NavDestination.CHAT,
                            onSelect = {},
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val localTab = composeRule.onNodeWithTag("lcars_subview_chat_local").assertExists()
        val _ = localTab.assertTextContains("LOK")
        val _ = localTab.assertContentDescriptionEquals("Lokal")

        val imTab = composeRule.onNodeWithTag("lcars_subview_chat_im").assertExists()
        val _ = imTab.assertTextContains("NACHRICHT")
        val _ = imTab.assertContentDescriptionEquals("Nachrichten")

        val groupTab = composeRule.onNodeWithTag("lcars_subview_chat_group").assertExists()
        val _ = groupTab.assertTextContains("GRUP")
        val _ = groupTab.assertContentDescriptionEquals("Gruppen")
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun subViewBarHostRendersLocalizedFullLabelsForNonChatScreens() {
        RuntimeEnvironment.setQualifiers("+de")
        val host = testHost()
        var activeScreenKey by mutableStateOf(ScreenSubViewRegistry.SCREEN_PEOPLE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsLayout()) {
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LCARS_SPLIT_FRAME,
                        state = makeLcarsState(
                            isWide = false,
                            selected = NavDestination.FRIENDS,
                            onSelect = {},
                        ),
                    ) {
                        Column(Modifier.fillMaxSize()) {
                            SubViewBarHost(
                                host = host,
                                screenKey = activeScreenKey,
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("people_tab_all").assertExists().assertTextContains("ALLE FREUNDE")

        composeRule.runOnUiThread {
            activeScreenKey = ScreenSubViewRegistry.SCREEN_TRANSACTIONS
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("subview_tab_transactions_payments")
            .assertExists()
            .assertTextContains("ZAHLUNGEN")
        val _ = composeRule.onNodeWithTag("subview_tab_transactions_receipts")
            .assertExists()
            .assertTextContains("BELEGE")
    }
}
