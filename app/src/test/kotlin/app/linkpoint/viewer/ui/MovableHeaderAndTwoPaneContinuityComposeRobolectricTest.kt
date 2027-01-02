package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.ChatNavigationStateStore
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.inspectDebugSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Compose Robolectric regression tests verifying that all seven migrated foldable header-list and
 * two-pane surfaces preserve search focus, cursor position, scroll offsets, and local state across
 * height (`480.dp` / `460.dp`) and width breakpoint transitions.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class MovableHeaderAndTwoPaneContinuityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDownSessionState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(session, "_inventory", InventoryState())
        setSessionFlow(session, "_avatarGroups", emptyMap<UUID, List<AvatarGroupEntry>>())
        setWornWearables(session, emptyMap())
        app.host.appearanceDraft.reset(selfId = session.selfId, appearance = null)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornWearables(session: ViewerSession, value: Map<WearableType, List<WornWearable>>) {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply { isAccessible = true }
        val store = storeField.get(session)
        val flowField = store.javaClass.getDeclaredField("_wornWearables").apply { isAccessible = true }
        val flow = flowField.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>
        flow.value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun buildSampleInventory(itemCount: Int = 30): InventoryState {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val rootFolder = InventoryFolder(
            id = rootId,
            parentId = UUID(0L, 0L),
            name = "My Inventory",
            typeDefault = 8,
            version = 1,
        )
        val items = (0 until itemCount).map { index ->
            InventoryItem(
                id = UUID.fromString("30000000-0000-4000-8000-${index.toString().padStart(12, '0')}"),
                parentId = rootId,
                name = "Continuity Item $index",
                assetType = InventoryActionLogic.ASSET_OBJECT,
                invType = 6,
                description = "Line 1\nLine 2\nLine 3\nLine 4\nLine 5\nLine 6\nLine 7\nLine 8\nLine 9\nLine 10\nLong description for inspector scroll testing item $index",
                assetId = null,
                ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
            )
        }
        return InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to rootFolder),
            items = mapOf(rootId to items),
            loaded = setOf(rootId),
        )
    }

    @Test
    fun settingsScreen_keepsSearchFocusAndCursorAcross480dpHeightToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        var containerHeight by mutableStateOf(600.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 640.dp, height = containerHeight)) {
                    SettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val searchNode = composeRule.onNodeWithTag("settings_search_input")
        val _ = searchNode.performClick()
        searchNode.performTextInput("audio")
        searchNode.performTextInputSelection(TextRange(2))
        composeRule.waitForIdle()
        val _ = searchNode.assertIsFocused()

        // Shrink below 480.dp to fold search header into LazyColumn.
        composeRule.runOnUiThread { containerHeight = 400.dp }
        composeRule.waitForIdle()

        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("audio")
        assertEquals(
            TextRange(2),
            searchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )

        // Expand back above 480.dp and verify search input remains displayed, focused, and keeps query.
        composeRule.runOnUiThread { containerHeight = 600.dp }
        composeRule.waitForIdle()
        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("audio")
    }

    @Test
    fun debugSettingsScreen_keepsSearchFocusCursorAndScrollAcross480dpHeightToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val entries = host.inspectDebugSettings()
        assertTrue("Expected at least 12 debug settings entries", entries.size >= 12)
        val targetKey = entries[10].key
        var containerHeight by mutableStateOf(600.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 640.dp, height = containerHeight)) {
                    DebugSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Verify search focus and cursor survive height toggle across 480.dp.
        val searchNode = composeRule.onNodeWithTag("debug_settings_search_input")
        val _ = searchNode.performClick()
        searchNode.performTextInput("debug")
        searchNode.performTextInputSelection(TextRange(3))
        composeRule.waitForIdle()
        val _ = searchNode.assertIsFocused()

        composeRule.runOnUiThread { containerHeight = 400.dp }
        composeRule.waitForIdle()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("debug")
        assertEquals(
            TextRange(3),
            searchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )

        // 2. Clear search, restore tall height, scroll down, and verify scroll position survives fold.
        val _ = composeRule.onNodeWithTag("debug_settings_search_clear").performClick()
        composeRule.runOnUiThread { containerHeight = 600.dp }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("debug_settings_list")
            .performScrollToNode(hasTestTag("debug_setting_row_$targetKey"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_setting_row_$targetKey").assertIsDisplayed()

        composeRule.runOnUiThread { containerHeight = 400.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("debug_setting_row_$targetKey").assertIsDisplayed()
    }

    @Test
    fun chatImInboxSection_keepsSearchFocusCursorAndScrollAcross480dpHeightToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val navState = ChatNavigationStateStore()
        val threads = (0 until 24).map { idx ->
            val peerId = UUID.fromString("40000000-0000-4000-8000-${idx.toString().padStart(12, '0')}")
            ImThreadSummary(
                peerId = peerId,
                peerName = "Resident $idx",
                preview = "Hello message $idx",
                lastTimestampMs = 1_700_000_000_000L - idx * 1000L,
            )
        }
        val targetPeerId = threads[14].peerId
        var containerHeight by mutableStateOf(600.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 640.dp, height = containerHeight)) {
                    val chatNavState by navState.state.collectAsStateWithLifecycle()
                    ChatImInboxSection(
                        host = host,
                        chatNavigationState = navState,
                        imInboxSearchQuery = chatNavState.imInboxSearchQuery,
                        conferenceInvites = emptyList(),
                        sortedConferences = emptyList(),
                        conferenceChat = emptyMap(),
                        unreadConferences = emptyMap(),
                        threads = threads,
                        imsBySession = emptyMap<UUID?, List<ChatEntry>>(),
                        unreadIms = emptyMap(),
                        me = null,
                        knownNames = emptyMap(),
                        friends = emptyList(),
                        mutedIds = emptySet(),
                        hideNames = false,
                        residentFallback = "Resident",
                        onComposeNewMessage = {},
                        onOpenImThread = { _, _ -> },
                        onCloseImThread = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Verify search focus and cursor survive height toggle across 480.dp.
        val searchNode = composeRule.onNodeWithTag("im_inbox_search_input")
        val _ = searchNode.performClick()
        searchNode.performTextInput("Resident")
        searchNode.performTextInputSelection(TextRange(4))
        composeRule.waitForIdle()
        val _ = searchNode.assertIsFocused()

        composeRule.runOnUiThread { containerHeight = 400.dp }
        composeRule.waitForIdle()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("Resident")
        assertEquals(
            TextRange(4),
            searchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )

        // 2. Clear search, scroll to thread 14, and verify scroll offset survives fold/unfold.
        val _ = composeRule.onNodeWithTag("im_inbox_search_clear").performClick()
        composeRule.runOnUiThread { containerHeight = 600.dp }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_inbox_list")
            .performScrollToNode(hasTestTag("im_thread_row_$targetPeerId"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_row_$targetPeerId").assertIsDisplayed()

        composeRule.runOnUiThread { containerHeight = 400.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_thread_row_$targetPeerId").assertIsDisplayed()
    }

    @Test
    fun inventoryScreen_keepsSearchFocusCursorAndScrollAcross460dpHeightToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, buildSampleInventory(itemCount = 30))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        var containerHeight by mutableStateOf(600.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 640.dp, height = containerHeight)) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val searchNode = composeRule.onNodeWithTag("inventory_search_input")
        val _ = searchNode.performClick()
        searchNode.performTextInput("Continuity")
        searchNode.performTextInputSelection(TextRange(5))
        composeRule.waitForIdle()
        val _ = searchNode.assertIsFocused()

        // Shrink below 460.dp to move stickyToolbar into leadingHeaderItems.
        composeRule.runOnUiThread { containerHeight = 400.dp }
        composeRule.waitForIdle()

        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("Continuity")
        assertEquals(
            TextRange(5),
            searchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )

        // Expand back above 460.dp and verify sticky toolbar returns with query intact.
        composeRule.runOnUiThread { containerHeight = 600.dp }
        composeRule.waitForIdle()
        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertTextContains("Continuity")
    }

    @Test
    fun uploadStudioResponsivePanes_keepsFocusAndScrollAcrossIsWideToggle() {
        var isWide by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 840.dp, height = 360.dp)) {
                    UploadStudioResponsivePanes(
                        isWide = isWide,
                        sourcePane = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                (0 until 12).forEach { idx ->
                                    Text(
                                        text = "Source row $idx",
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("upload_source_row_$idx"),
                                    )
                                }
                            }
                        },
                        metadataPane = {
                            var name by remember { mutableStateOf("") }
                            var description by remember { mutableStateOf("") }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                TextField(
                                    value = name,
                                    onValueChange = { name = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("upload_name_input"),
                                )
                                TextField(
                                    value = description,
                                    onValueChange = { description = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("upload_description_input"),
                                )
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val nameNode = composeRule.onNodeWithTag("upload_name_input")
        val descNode = composeRule.onNodeWithTag("upload_description_input")
        val _ = nameNode.performClick()
        nameNode.performTextInput("MeshChair")
        val _ = descNode.performClick()
        descNode.performTextInput("Oak finish")
        composeRule.waitForIdle()
        val _ = descNode.assertIsFocused()

        // Toggle isWide: true -> false -> true.
        composeRule.runOnUiThread { isWide = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("upload_studio_single_column_layout").assertIsDisplayed()
        val _ = nameNode.assertTextContains("MeshChair")
        val _ = descNode.assertTextContains("Oak finish")
        val _ = descNode.assertIsFocused()

        composeRule.runOnUiThread { isWide = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("upload_studio_two_pane_layout").assertIsDisplayed()
        val _ = nameNode.assertTextContains("MeshChair")
        val _ = descNode.assertTextContains("Oak finish")
        val _ = descNode.assertIsFocused()
    }

    @Test
    fun pipBoyInventoryTerminal_keepsInspectorScrollStateAcrossIsWidePipBoyToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionInventory(host.session, buildSampleInventory(itemCount = 6))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        var containerWidth by mutableStateOf(900.dp)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides WindowLayoutClass(
                    widthDp = containerWidth.value,
                    heightDp = 640f,
                    posture = WindowPostureState.FLAT,
                ),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PIP_BOY,
                ) {
                    Box(Modifier.requiredSize(width = containerWidth, height = 350.dp)) {
                        InventoryScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Wide Pip-Boy shows side inspector pane; focus first item and scroll inspector fields down.
        val _ = composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Continuity Item 0", substring = true).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_pipboy_field_desc").performScrollTo()
        composeRule.waitForIdle()

        val wideScrollPosition = composeRule.onNodeWithTag("inventory_pipboy_inspector_fields")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            ?.value
            ?.invoke() ?: 0f
        assertTrue("Expected inspector fields to scroll down in wide mode, got $wideScrollPosition", wideScrollPosition > 0f)

        // Collapse to compact width (dock mode) and expand dock if needed, then unfold back to wide.
        composeRule.runOnUiThread { containerWidth = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_pipboy_inspector_dock").assertIsDisplayed()

        composeRule.runOnUiThread { containerWidth = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_pipboy_inspector_pane").assertIsDisplayed()

        val restoredScrollPosition = composeRule.onNodeWithTag("inventory_pipboy_inspector_fields")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            ?.value
            ?.invoke() ?: 0f
        assertEquals(
            "Expected Pip-Boy inspector fields scroll position to survive isWidePipBoy toggle",
            wideScrollPosition,
            restoredScrollPosition,
            1f,
        )
    }

    @Test
    fun worldObjectDetailsSection_keepsLinksetPartsExpandedAndVisibleLimitAcrossUseTwoColumnsToggle() {
        val obj = SimObject(
            localId = 42,
            fullId = UUID.fromString("50000000-0000-4000-8000-000000000042"),
            position = Vec3(10f, 20f, 30f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val hit = PickHit(
            obj = obj,
            distance = 4.0f,
            worldPoint = Vec3(10f, 20f, 30f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = obj.fullId,
        )
        val parts = (1..32).map { index ->
            LinksetPartInspectorItem(
                linkIndex = index,
                localId = 100L + index,
                fullId = UUID.fromString("60000000-0000-4000-8000-${index.toString().padStart(12, '0')}"),
                isRoot = index == 1,
                name = "Part $index",
                description = "Part description $index",
                creatorId = null,
                creatorName = "Builder Resident",
                ownerId = null,
                ownerName = "Builder Resident",
                creationDate = 0L,
                isScripted = false,
                propertiesLoaded = true,
            )
        }
        var containerWidth by mutableStateOf(840.dp)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides WindowLayoutClass(
                    widthDp = containerWidth.value,
                    heightDp = 800f,
                    posture = WindowPostureState.FLAT,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Column(
                        Modifier
                            .requiredSize(width = containerWidth, height = 800.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        ObjectInspectorCategorizedGrid(
                            hit = hit,
                            props = null,
                            ownerName = "Builder Resident",
                            creatorName = "Builder Resident",
                            groupName = "Builders",
                            description = "Test linkset",
                            kind = "Object",
                            traits = "Physical",
                            effectiveCostState = null,
                            showWeightsBreakdown = false,
                            onToggleWeightsBreakdown = {},
                            onRefreshCost = {},
                            onEditPermissions = null,
                            compactSingleColumn = false,
                            primCount = parts.size,
                            scriptCount = 1,
                            mediaDetailsContent = null,
                            linksetParts = parts,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("object_inspector_grid_two_column").assertExists()

        // Expand linkset parts and increase visibleLimit by clicking "Show more".
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_parts_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_1").assertExists()
        composeRule.onNodeWithTag("object_inspector_linkset_part_30").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("object_inspector_linkset_parts_show_more")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_30").assertExists()

        // Collapse to single column and verify expanded + visibleLimit survive.
        composeRule.runOnUiThread { containerWidth = 360.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_inspector_grid_single_column").assertExists()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_30").assertExists()

        // Expand back to two columns and verify expanded + visibleLimit still survive.
        composeRule.runOnUiThread { containerWidth = 840.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("object_inspector_grid_two_column").assertExists()
        val _ = composeRule.onNodeWithTag("object_inspector_linkset_part_30").assertExists()
    }

    @Test
    fun bodyShapeStudio_keepsSearchFocusCursorWorldInputAndScrollAcrossWidthAndUnifiedScrollTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId ?: UUID.randomUUID()
        host.appearanceDraft.reset(
            selfId = host.session.selfId,
            appearance = AvatarAppearanceState(
                avatarId = selfId,
                visualParams = VisualParams.defaultParams(),
                revision = 1L,
            ),
        )
        var containerWidth by mutableStateOf(900.dp)
        var unifiedScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                BoxWithConstraints(Modifier.size(width = containerWidth, height = 800.dp)) {
                    val adaptiveSheetSpec = resolveAdaptiveSheetSpec(
                        windowWidthDp = maxWidth,
                        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                        windowHeightDp = maxHeight,
                    )
                    CompositionLocalProvider(
                        LocalAdaptiveSheetSpec provides adaptiveSheetSpec,
                        LocalCompactChromeUnifiedScroll provides unifiedScroll,
                    ) {
                        BodyShapeStudioContent(
                            host = host,
                            compactHeader = true,
                            manageAutoStandLifecycle = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("body_shape_two_column").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shape_studio_controls_column").assertIsDisplayed()

        val searchNode = composeRule.onNodeWithTag("shape_slider_search")
        val _ = searchNode.performClick()
        searchNode.performTextInput("Height")
        searchNode.performTextInputSelection(TextRange(3))
        composeRule.waitForIdle()
        val _ = searchNode.assertIsFocused()
        assertEquals(
            TextRange(3),
            searchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )
        assertTrue(
            "Expected worldInput.textInputFocused to remain active while shape_slider_search is focused",
            host.worldInput.textInputFocused,
        )

        // Collapse to single-column width and verify focus, cursor, query, and worldTextInputFocus survive.
        composeRule.runOnUiThread { containerWidth = 420.dp }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("body_shape_two_column").assertDoesNotExist()
        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("Height")
        assertEquals(
            TextRange(3),
            searchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )
        assertTrue(
            "Expected worldInput.textInputFocused to survive single-column width fold",
            host.worldInput.textInputFocused,
        )

        // Expand back to two-column width and verify search continuity.
        composeRule.runOnUiThread { containerWidth = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("body_shape_two_column").assertIsDisplayed()
        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("Height")
        assertTrue(
            "Expected worldInput.textInputFocused to survive unfolding back to two-column width",
            host.worldInput.textInputFocused,
        )

        // Toggle LocalCompactChromeUnifiedScroll on wide width (forces single-column) and back.
        composeRule.runOnUiThread { unifiedScroll = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("body_shape_two_column").assertDoesNotExist()
        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("Height")

        composeRule.runOnUiThread { unifiedScroll = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("body_shape_two_column").assertIsDisplayed()
        val _ = searchNode.assertIsFocused()

        // Clear search, scroll sliders list to a lower category, and verify scroll survives fold.
        val _ = composeRule.onNodeWithTag("shape_slider_search_clear").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shape_studio_list")
            .performScrollToNode(hasTestTag("shape_cat_accordion_Legs"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shape_cat_accordion_Legs").assertIsDisplayed()

        composeRule.runOnUiThread { containerWidth = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shape_cat_accordion_Legs").assertIsDisplayed()
    }

    @Test
    fun bomLayerManagerTab_keepsControlFocusAndStacksScrollAcrossWidthTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val seededWearables = listOf(
            WearableType.SKIN,
            WearableType.SHIRT,
            WearableType.PANTS,
            WearableType.SHOES,
            WearableType.SOCKS,
            WearableType.JACKET,
            WearableType.GLOVES,
            WearableType.TATTOO,
        ).associateWith { type ->
            listOf(
                WornWearable(
                    wearableType = type,
                    itemId = UUID.nameUUIDFromBytes("bom_${type.name}".toByteArray()),
                    name = "Continuity ${type.name}",
                ),
            )
        }
        setWornWearables(host.session, seededWearables)
        var containerWidth by mutableStateOf(900.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = containerWidth, height = 480.dp)) {
                    BomLayerManagerTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("bom_layer_manager_two_column").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("bom_layer_manager_controls_column").assertIsDisplayed()

        val alphaBodyMapButton = composeRule.onNodeWithTag("bom_open_alpha_body_map_button")
        val _ = alphaBodyMapButton.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = alphaBodyMapButton.assertIsFocused()

        // Collapse to single-column width and verify control focus survives.
        composeRule.runOnUiThread { containerWidth = 420.dp }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bom_layer_manager_two_column").assertDoesNotExist()
        val _ = alphaBodyMapButton.assertIsDisplayed()
        val _ = alphaBodyMapButton.assertIsFocused()

        // Expand back to two-column width and verify control focus survives.
        composeRule.runOnUiThread { containerWidth = 900.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bom_layer_manager_two_column").assertIsDisplayed()
        val _ = alphaBodyMapButton.assertIsDisplayed()
        val _ = alphaBodyMapButton.assertIsFocused()

        // Scroll stacks pane to the mesh attachments section and verify scroll position survives fold.
        val _ = composeRule.onNodeWithTag("bom_layer_manager_stacks_column")
            .performScrollToNode(hasTestTag("bom_add_attachment_button"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bom_add_attachment_button").assertIsDisplayed()

        composeRule.runOnUiThread { containerWidth = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("bom_add_attachment_button").assertIsDisplayed()
    }

    @Test
    fun assetUploadScreen_keepsTextFieldFocusAndCursorAcrossUnifiedScrollAndTabletopTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var unifiedScroll by mutableStateOf(false)
        var containerHeight by mutableStateOf(720.dp)
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalCompactChromeUnifiedScroll provides unifiedScroll,
                LocalWindowPosture provides posture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.size(width = 720.dp, height = containerHeight)) {
                        AssetUploadScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val nameInput = composeRule.onNodeWithTag("upload_name_input")
        val _ = nameInput.performScrollTo().performClick()
        nameInput.performTextInput("MeshCrate")
        nameInput.performTextInputSelection(TextRange(4))
        composeRule.waitForIdle()
        val _ = nameInput.assertIsFocused()

        // Transition into TABLETOP half-screen compact unified scroll.
        composeRule.runOnUiThread {
            unifiedScroll = true
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(0, 360, 720, 380),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = nameInput.assertIsFocused()
        val _ = nameInput.assertTextContains("MeshCrate")
        assertEquals(
            TextRange(4),
            nameInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )

        // Restore FLAT non-unified scroll and verify focus and cursor remain intact.
        composeRule.runOnUiThread {
            unifiedScroll = false
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()
        val _ = nameInput.assertIsFocused()
        val _ = nameInput.assertTextContains("MeshCrate")
        assertEquals(
            TextRange(4),
            nameInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )
    }

    @Test
    fun profileExtrasDialog_keepsQuickActionsFocusAndBodyScrollAcrossBookAndUnifiedScrollTransitions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val residentId = UUID.fromString("70000000-0000-4000-8000-000000000077")
        val groups = (1..18).map { index ->
            AvatarGroupEntry(
                groupId = UUID.fromString("71000000-0000-4000-8000-${index.toString().padStart(12, '0')}"),
                groupName = "Continuity Group $index",
                groupTitle = "Member $index",
                acceptNotices = true,
            )
        }
        val targetGroupTag = "profile_group_item_${groups.last().groupId}"
        setSessionFlow(host.session, "_avatarGroups", mapOf(residentId to groups))

        var unifiedScroll by mutableStateOf(false)
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalCompactChromeUnifiedScroll provides unifiedScroll,
                LocalWindowPosture provides posture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.size(width = 760.dp, height = 520.dp)) {
                        ProfileExtrasDialog(
                            host = host,
                            id = residentId,
                            name = "Continuity Resident",
                            initialTab = ProfileTab.GROUPS,
                            onSendIm = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Focus a QuickActionsBar button while pinned below the body, then fold into body via BOOK posture.
        val imButton = composeRule.onNodeWithTag("profile_im_btn")
        val _ = imButton.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = imButton.assertIsFocused()

        composeRule.runOnUiThread {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(370, 0, 390, 520),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = imButton.assertIsFocused()

        // Return to FLAT posture so QuickActionsBar un-folds back below the scrollable body.
        composeRule.runOnUiThread { posture = WindowPostureState.FLAT }
        composeRule.waitForIdle()
        val _ = imButton.assertIsFocused()

        // 2. Scroll the profile body to the last group and verify hoisted bodyScrollState survives unifiedScroll toggle.
        val _ = composeRule.onNodeWithTag(targetGroupTag).performScrollTo()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(targetGroupTag).assertIsDisplayed()

        composeRule.runOnUiThread { unifiedScroll = true }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { unifiedScroll = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(targetGroupTag).assertIsDisplayed()
    }

    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        setSessionFlow(session, "_inventory", state)
    }
}
