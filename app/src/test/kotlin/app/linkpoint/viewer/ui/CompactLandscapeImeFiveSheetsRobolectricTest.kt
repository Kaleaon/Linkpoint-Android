package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.BrokenLinkScope
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Compact landscape phone (`w640dp-h360dp-land`) Robolectric regression suite with simulated soft
 * keyboard (IME) insets verifying that all five phone modal sheets migrated to adaptive sheet
 * height and `compactHeightScrollAdaptive = true` render positive visible list/form bounds,
 * keep focused inputs unoccluded, and scroll cleanly without throwing `IllegalStateException`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w640dp-h360dp-land")
class CompactLandscapeImeFiveSheetsRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun dispatchImeInsets(view: View, imeBottomPx: Int) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Composable
    private fun CompactLandscapeHost(
        onRootView: (View) -> Unit,
        content: @Composable () -> Unit,
    ) {
        CompositionLocalProvider(LocalReduceMotionPreference provides true) {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val view = LocalView.current
                onRootView(view)
                Box(modifier = Modifier.size(width = 640.dp, height = 360.dp)) {
                    content()
                }
            }
        }
    }

    private fun sampleLinkManagerInventory(itemCount: Int = 6): Pair<InventoryState, InventoryItem> {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val outfitsId = UUID.fromString("00000000-0000-4000-8000-000000000003")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000004")
        val unloadedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")

        val sourceItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000100"),
            parentId = objectsId,
            name = "Cyber Jacket",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 0,
            description = "Source jacket",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000000200"),
        )
        val extraItems = (1..itemCount).map { idx ->
            InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-%012d".format(1000 + idx)),
                parentId = objectsId,
                name = "Picker Item $idx",
                assetType = InventoryActionLogic.ASSET_OBJECT,
                invType = 0,
                description = "Item $idx",
                assetId = UUID.fromString("00000000-0000-4000-8000-%012d".format(2000 + idx)),
            )
        }
        val validLinks = (1..3).map { idx ->
            InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-%012d".format(3000 + idx)),
                parentId = outfitsId,
                name = "Cyber Jacket Link $idx",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 0,
                description = "",
                assetId = sourceItem.id,
            )
        }
        val brokenLinks = (1..3).map { idx ->
            InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-%012d".format(4000 + idx)),
                parentId = outfitsId,
                name = "Missing Boots Link $idx",
                assetType = InventoryActionLogic.ASSET_LINK,
                invType = 0,
                description = "",
                assetId = UUID.fromString("00000000-0000-4000-8000-%012d".format(9000 + idx)),
            )
        }

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                outfitsId to InventoryFolder(outfitsId, rootId, "My Outfits", 48, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                unloadedFolderId to InventoryFolder(unloadedFolderId, rootId, "Archive", -1, 1),
            ),
            items = mapOf(
                objectsId to listOf(sourceItem) + extraItems,
                outfitsId to validLinks + brokenLinks,
            ),
            loaded = setOf(rootId, libRootId, outfitsId, objectsId),
        )
        return state to sourceItem
    }

    @Test
    fun languagePickerSheet_compactLandscapeWithIme_rendersSearchAndScrollableLanguagesWithPositiveBounds() {
        val host = createHost("compact_ime_language_picker")
        var rootView: View? = null

        composeRule.setContent {
            CompactLandscapeHost(onRootView = { rootView = it }) {
                LanguagePickerSheet(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, imeBottomPx = 185) }
        }
        composeRule.waitForIdle()

        val searchNode = composeRule.onNodeWithTag("language_sheet_search")
        val _ = searchNode.assertIsDisplayed()
        assertTrue(
            "Expected positive search field height under compact landscape + IME",
            searchNode.getUnclippedBoundsInRoot().height > 0.dp,
        )

        val systemRow = composeRule.onNodeWithTag("language_option_system")
        val _ = systemRow.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected positive language row height under compact landscape + IME",
            systemRow.getUnclippedBoundsInRoot().height > 0.dp,
        )

        searchNode.performTextInput("fr")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("language_option_fr").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun appearanceBottomSheet_compactLandscapeWithIme_customizeInputPalettesAndLayoutsRenderAndScroll() {
        val host = createHost("compact_ime_appearance_sheet")
        var rootView: View? = null

        composeRule.setContent {
            CompactLandscapeHost(onRootView = { rootView = it }) {
                AppearanceBottomSheet(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, imeBottomPx = 185) }
        }
        composeRule.waitForIdle()

        val bodyNode = composeRule.onNodeWithTag("appearance_sheet_body")
        val _ = bodyNode.assertIsDisplayed()
        assertTrue(
            "Expected positive appearance sheet body height under compact landscape + IME",
            bodyNode.getUnclippedBoundsInRoot().height > 0.dp,
        )

        val nameInput = composeRule.onNodeWithTag("theme_studio_name_input")
        val _ = nameInput.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected positive unoccluded theme name input height under compact landscape + IME",
            nameInput.getUnclippedBoundsInRoot().height > 0.dp,
        )
        nameInput.performTextClearance()
        nameInput.performTextInput("Compact Neon")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("theme_studio_save").performScrollTo().assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("appearance_tab_palettes").performScrollTo().performClick()
        composeRule.waitForIdle()
        val palettesList = composeRule.onNodeWithTag("appearance_palettes_list")
        val _ = palettesList.assertIsDisplayed()
        assertTrue(
            "Expected positive palettes list height under compact landscape + IME",
            palettesList.getUnclippedBoundsInRoot().height > 0.dp,
        )

        val _ = composeRule.onNodeWithTag("appearance_tab_layouts").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_sheet_body").assertIsDisplayed()
    }

    @Test
    fun inventoryLinkManagerSheet_compactLandscapeWithIme_findLinksAndBrokenLinksTabsRenderAndScroll() {
        val host = createHost("compact_ime_link_manager")
        val (inv, sourceItem) = sampleLinkManagerInventory()
        setInventory(host, inv)
        var rootView: View? = null

        composeRule.setContent {
            CompactLandscapeHost(onRootView = { rootView = it }) {
                InventoryLinkManagerSheet(
                    host = host,
                    request = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.FIND_LINKS,
                        source = linkManagerSourceForItem(inv, sourceItem),
                    ),
                    onJumpToLink = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, imeBottomPx = 185) }
        }
        composeRule.waitForIdle()

        val contentNode = composeRule.onNodeWithTag("link_manager_content")
        val _ = contentNode.assertIsDisplayed()
        assertTrue(
            "Expected positive link manager content height under compact landscape + IME",
            contentNode.getUnclippedBoundsInRoot().height > 0.dp,
        )
        val firstLinkRow = composeRule.onNodeWithText("Cyber Jacket Link 1", substring = true)
        val _ = firstLinkRow.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected positive link row height under compact landscape + IME",
            firstLinkRow.getUnclippedBoundsInRoot().height > 0.dp,
        )
    }

    @Test
    fun inventoryLinkManagerSheet_compactLandscapeWithIme_brokenLinksScopeChipsAndFooterScrollCleanly() {
        val host = createHost("compact_ime_link_manager_broken")
        val (inv, _) = sampleLinkManagerInventory()
        setInventory(host, inv)
        var rootView: View? = null

        composeRule.setContent {
            CompactLandscapeHost(onRootView = { rootView = it }) {
                InventoryLinkManagerSheet(
                    host = host,
                    request = LinkManagerLaunchRequest(
                        initialTab = LinkManagerTab.BROKEN_LINKS,
                        initialBrokenScope = BrokenLinkScope.MY_OUTFITS,
                    ),
                    onJumpToLink = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, imeBottomPx = 185) }
        }
        composeRule.waitForIdle()

        val outfitsChip = composeRule.onNodeWithTag("link_manager_scope_my_outfits")
        val _ = outfitsChip.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected positive scope chip height under compact landscape + IME",
            outfitsChip.getUnclippedBoundsInRoot().height > 0.dp,
        )
        val _ = composeRule.onNodeWithTag("link_manager_scope_all_inventory").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("link_manager_broken_delete_cta").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun linkManagerItemPickerSheet_compactLandscapeWithIme_smallAndLargeListsRenderAndScroll() {
        val (smallInv, _) = sampleLinkManagerInventory(itemCount = 10)
        var rootView: View? = null

        composeRule.setContent {
            CompactLandscapeHost(onRootView = { rootView = it }) {
                LinkManagerItemPickerSheet(
                    inv = smallInv,
                    title = "Choose item",
                    allowLinks = false,
                    excludeItemId = null,
                    scanDispatcher = UnconfinedTestDispatcher(),
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, imeBottomPx = 185) }
        }
        composeRule.waitForIdle()

        val searchNode = composeRule.onNodeWithTag("link_manager_picker_search")
        val _ = searchNode.assertIsDisplayed()
        assertTrue(
            "Expected positive picker search height under compact landscape + IME",
            searchNode.getUnclippedBoundsInRoot().height > 0.dp,
        )
        val firstPickerItemId = UUID.fromString("00000000-0000-4000-8000-000000001001")
        val firstRow = composeRule.onNodeWithTag("link_manager_picker_item_$firstPickerItemId")
        val _ = firstRow.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected positive picker row height under compact landscape + IME",
            firstRow.getUnclippedBoundsInRoot().height > 0.dp,
        )
    }

    @Test
    fun linkManagerItemPickerSheet_compactLandscapeWithIme_overCapFallsBackToBoundedLazyList() {
        val (largeInv, _) = sampleLinkManagerInventory(itemCount = 95)
        var rootView: View? = null

        composeRule.setContent {
            CompactLandscapeHost(onRootView = { rootView = it }) {
                LinkManagerItemPickerSheet(
                    inv = largeInv,
                    title = "Choose item",
                    allowLinks = false,
                    excludeItemId = null,
                    scanDispatcher = UnconfinedTestDispatcher(),
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, imeBottomPx = 185) }
        }
        composeRule.waitForIdle()

        val searchNode = composeRule.onNodeWithTag("link_manager_picker_search")
        val _ = searchNode.assertIsDisplayed()
        assertTrue(
            "Expected positive picker search height with >80 items under compact landscape + IME",
            searchNode.getUnclippedBoundsInRoot().height > 0.dp,
        )
        val firstPickerItemId = UUID.fromString("00000000-0000-4000-8000-000000001001")
        val _ = composeRule.onNodeWithTag("link_manager_picker_item_$firstPickerItemId").assertIsDisplayed()
    }

    @Test
    fun worldCommandPaletteSheet_compactLandscapeWithIme_withKillSwitchBanner_rendersAndScrolls() {
        val host = createHost("compact_ime_command_palette")
        host.triggerMcpKillSwitch(app.linkpoint.core.mcp.McpKillSwitchSource.USER)
        var rootView: View? = null

        composeRule.setContent {
            CompactLandscapeHost(onRootView = { rootView = it }) {
                WorldCommandPaletteSheet(
                    host = host,
                    playTransitionSound = false,
                    onDismiss = {},
                    onDispatchShortcutAction = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            rootView?.let { dispatchImeInsets(it, imeBottomPx = 185) }
        }
        composeRule.waitForIdle()

        val searchInput = composeRule.onNodeWithTag("command_palette_search_input")
        val _ = searchInput.assertIsDisplayed()
        assertTrue(
            "Expected positive command palette search input height under compact landscape + IME",
            searchInput.getUnclippedBoundsInRoot().height > 0.dp,
        )

        val killSwitchBanner = composeRule.onNodeWithTag("command_palette_kill_switch_banner")
        val _ = killSwitchBanner.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected positive kill-switch banner height under compact landscape + IME",
            killSwitchBanner.getUnclippedBoundsInRoot().height > 0.dp,
        )

        val resultsList = composeRule.onNodeWithTag("command_palette_results_list")
        val _ = resultsList.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected positive command palette results height under compact landscape + IME",
            resultsList.getUnclippedBoundsInRoot().height > 0.dp,
        )
    }
}
