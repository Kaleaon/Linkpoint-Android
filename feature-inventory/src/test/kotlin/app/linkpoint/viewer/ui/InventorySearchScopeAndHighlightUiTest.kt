package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventoryState
import app.linkpoint.feature.inventory.TestFeatureInventoryApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InventorySearchScopeAndHighlightUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val folderId = UUID.fromString("00000000-0000-4000-8000-000000000010")
    private val starlightCreatorId = UUID.fromString("cccc1111-0000-4000-8000-000000000001")
    private val otherCreatorId = UUID.fromString("dddd2222-0000-4000-8000-000000000002")

    private val nameMatchItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = folderId,
        name = "Starlight Gown",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "Evening mesh dress",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
        creatorId = otherCreatorId,
        ownerMask = InventoryItem.PERM_COPY,
    )

    private val descMatchItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = folderId,
        name = "Gala Outfit Notes",
        assetType = InventoryActionLogic.ASSET_NOTECARD,
        invType = 7,
        description = "Dress code for starlight gala",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
        creatorId = otherCreatorId,
        ownerMask = InventoryItem.PERM_COPY,
    )

    private val creatorMatchItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = folderId,
        name = "Velvet Cloak",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "Winter cape",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000003"),
        creatorId = starlightCreatorId,
        ownerMask = InventoryItem.PERM_COPY,
    )

    private val uuidMatchItem = InventoryItem(
        id = UUID.fromString("deadbeef-0000-4000-8000-000000000004"),
        parentId = folderId,
        name = "Mystery Crate",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "Storage box",
        assetId = UUID.fromString("cafebabe-0000-4000-8000-000000000004"),
        creatorId = otherCreatorId,
        ownerMask = InventoryItem.PERM_COPY,
    )

    private val knownNames = mapOf(
        starlightCreatorId to "Starlight Atelier",
        otherCreatorId to "Plain Builder",
    )

    private fun sampleState(): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            folderId to InventoryFolder(folderId, rootId, "Starlight Gala", -1, 1),
        ),
        items = linkedMapOf(
            folderId to listOf(nameMatchItem, descMatchItem, creatorMatchItem, uuidMatchItem),
        ),
        loaded = setOf(rootId, folderId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionKnownNames(session: ViewerSession, names: Map<UUID, String>) {
        val field = ViewerSession::class.java.getDeclaredField("_knownNames").apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<Map<UUID, String>>).value = names
    }

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionState(host.session, ConnectionState.DISCONNECTED)
        setSessionInventory(host.session, InventoryState())
        setSessionKnownNames(host.session, emptyMap())
    }

    private fun setInventoryContent(state: InventoryState = sampleState()) {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        setSessionState(host.session, ConnectionState.CONNECTED)
        setSessionInventory(host.session, state)
        setSessionKnownNames(host.session, knownNames)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host, showInlineTabs = true)
            }
        }
    }

    @Test
    fun scopeChipStripShowsOnSearchFocusMeetsTouchTargetAndFiltersAllFiveScopes() {
        setInventoryContent()

        // Hidden while search bar is empty and unfocused.
        composeRule.onNodeWithTag("inventory_search_scope_strip").assertDoesNotExist()

        // Typing a query reveals the five scope chips, each >= 48dp tall.
        composeRule.onNodeWithTag("inventory_search_input").performTextReplacement("starlight")
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("Starlight Gown", substring = true),
            ).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("inventory_search_scope_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_search_scope_all").assertIsSelected()
        for (scope in InventorySearchScope.entries) {
            composeRule.onNodeWithTag("inventory_search_scope_${scope.name.lowercase()}")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        }

        // ALL scope shows name, description, and creator matches.
        composeRule.onNodeWithText("Starlight Gown", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Gala Outfit Notes", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Velvet Cloak", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Creator: Starlight Atelier", substring = true).assertIsDisplayed()

        // NAME scope shows only name matches.
        composeRule.onNodeWithTag("inventory_search_scope_name").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("Velvet Cloak", substring = true),
            ).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Starlight Gown", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Gala Outfit Notes", substring = true).assertDoesNotExist()

        // DESCRIPTION scope shows only description matches.
        composeRule.onNodeWithTag("inventory_search_scope_description").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("Gala Outfit Notes", substring = true),
            ).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(
                    androidx.compose.ui.test.hasText("Starlight Gown", substring = true),
                ).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Gala Outfit Notes", substring = true).assertIsDisplayed()

        // CREATOR scope shows only creator matches with creator cue in subtitle.
        composeRule.onNodeWithTag("inventory_search_scope_creator").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("Velvet Cloak", substring = true),
            ).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodes(
                    androidx.compose.ui.test.hasText("Gala Outfit Notes", substring = true),
                ).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithText("Velvet Cloak", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Creator: Starlight Atelier", substring = true).assertIsDisplayed()

        // UUID scope matches asset UUID and renders UUID cue in subtitle.
        composeRule.onNodeWithTag("inventory_search_scope_uuid").performScrollTo().performClick()
        composeRule.onNodeWithTag("inventory_search_input").performTextReplacement("cafebabe")
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("Mystery Crate", substring = true),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("UUID: cafebabe-0000-4000-8000-000000000004", substring = true).assertIsDisplayed()

        // Clearing search resets scope back to ALL.
        composeRule.onNodeWithTag("inventory_search_clear").performClick()
        composeRule.onNodeWithTag("inventory_search_input").performTextReplacement("starlight")
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasText("Starlight Gown", substring = true),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("inventory_search_scope_all").assertIsSelected()
    }

    @Test
    fun folderRowItemRowAndPipBoyItemRowEmitCaseInsensitiveHighlightSpans() {
        val state = sampleState()
        val folder = state.folders.getValue(folderId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                androidx.compose.foundation.layout.Column {
                    FolderRow(
                        folder = folder,
                        inv = state,
                        showLocation = true,
                        searchQuery = "STARLIGHT",
                        searchScope = InventorySearchScope.ALL,
                        onOpen = {},
                        onOpenActions = {},
                    )
                    ItemRow(
                        item = descMatchItem,
                        inv = state,
                        showLocation = true,
                        searchQuery = "STARLIGHT",
                        searchScope = InventorySearchScope.DESCRIPTION,
                        knownNames = knownNames,
                        onPrimaryTap = {},
                        onOpenActions = {},
                    )
                    val pipBoyLayout = LocalLinkpointLayout.current.copy(navChrome = NavChrome.PIP_BOY)
                    CompositionLocalProvider(LocalLinkpointLayout provides pipBoyLayout) {
                        ItemRow(
                            item = nameMatchItem,
                            inv = state,
                            showLocation = true,
                            searchQuery = "starlight",
                            searchScope = InventorySearchScope.NAME,
                            knownNames = knownNames,
                            onPrimaryTap = {},
                            onOpenActions = {},
                        )
                    }
                }
            }
        }

        val folderNode = composeRule.onNodeWithText("Starlight Gala").fetchSemanticsNode()
        val folderText = folderNode.config[SemanticsProperties.Text].first()
        assertEquals(1, folderText.spanStyles.size)
        assertEquals("Starlight", folderText.text.substring(folderText.spanStyles.first().start, folderText.spanStyles.first().end))

        val descSubtitleNode = composeRule.onNodeWithText("Dress code for starlight gala", substring = true).fetchSemanticsNode()
        val descSubtitleText = descSubtitleNode.config[SemanticsProperties.Text]
            .first { it.text.contains("Dress code for starlight gala") }
        assertEquals(1, descSubtitleText.spanStyles.size)
        assertEquals(
            "starlight",
            descSubtitleText.text.substring(descSubtitleText.spanStyles.first().start, descSubtitleText.spanStyles.first().end),
        )

        val pipBoyItemNode = composeRule.onNodeWithText("Starlight Gown").fetchSemanticsNode()
        val pipBoyItemText = pipBoyItemNode.config[SemanticsProperties.Text].first()
        assertEquals(1, pipBoyItemText.spanStyles.size)
        assertEquals(
            "Starlight",
            pipBoyItemText.text.substring(pipBoyItemText.spanStyles.first().start, pipBoyItemText.spanStyles.first().end),
        )
    }

    @Test
    fun hiddenFieldMatchCueResolvesOnlyWhenExpected() {
        assertNull(
            resolveInventoryHiddenFieldMatchCue(
                item = nameMatchItem,
                resolved = nameMatchItem,
                query = "starlight",
                scope = InventorySearchScope.ALL,
                knownNames = knownNames,
            ),
        )
        val creatorCue = resolveInventoryHiddenFieldMatchCue(
            item = creatorMatchItem,
            resolved = creatorMatchItem,
            query = "starlight",
            scope = InventorySearchScope.ALL,
            knownNames = knownNames,
        )
        assertEquals(InventoryHiddenFieldMatchCue.Creator("Starlight Atelier"), creatorCue)

        val uuidCue = resolveInventoryHiddenFieldMatchCue(
            item = uuidMatchItem,
            resolved = uuidMatchItem,
            query = "cafebabe",
            scope = InventorySearchScope.UUID,
            knownNames = knownNames,
        )
        assertNotNull(uuidCue)
        assertTrue(uuidCue is InventoryHiddenFieldMatchCue.Uuid)
    }
}
