package app.linkpoint.viewer.ui.components

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.InventoryActionLogic
import app.linkpoint.viewer.ui.InventoryLandmarkInspectorSheet
import app.linkpoint.viewer.ui.NotecardReaderBottomSheet
import app.linkpoint.viewer.ui.ScriptDebugConsoleSheet
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
class ReaderTypographyToggleRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun SemanticsNodeInteraction.renderedFontSize(): TextUnit {
        val results = mutableListOf<TextLayoutResult>()
        val action = fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertTrue("Expected GetTextLayoutResult semantics action on text node", action != null)
        val ok = action?.action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult to populate a TextLayoutResult", ok && results.isNotEmpty())
        return results.first().layoutInput.style.fontSize
    }

    private fun rectsOverlap(a: DpRect, b: DpRect): Boolean {
        val horizontalOverlap = a.left < b.right && b.left < a.right
        val verticalOverlap = a.top < b.bottom && b.top < a.bottom
        return horizontalOverlap && verticalOverlap
    }

    @Suppress("UNCHECKED_CAST")
    private fun setStateFlow(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Any?>).value = value
    }

    @Test
    fun readerTypographyToggleUpdatesStateSemanticsTouchTargetAndAudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val normalLabel = app.getString(UiComponentsR.string.shell_reader_typography_normal)
        val largeLabel = app.getString(UiComponentsR.string.shell_reader_typography_large)
        val normalState = app.getString(UiComponentsR.string.shell_reader_typography_state_normal)
        val largeState = app.getString(UiComponentsR.string.shell_reader_typography_state_large)
        val toggleCd = app.getString(R.string.shell_reader_typography_toggle_cd)

        var largeText by mutableStateOf(false)
        val capturedAudio = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedAudio += it }) {
                    ReaderTypographyToggle(
                        largeText = largeText,
                        onToggle = { largeText = it },
                    )
                }
            }
        }

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val _ = toggle
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals(normalLabel)
            .assertContentDescriptionEquals(toggleCd)
        assertEquals(
            ToggleableState.Off,
            toggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertEquals(
            normalState,
            toggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertTrue(largeText)
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), capturedAudio)
        val _ = toggle.assertTextEquals(largeLabel)
        assertEquals(
            ToggleableState.On,
            toggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertEquals(
            largeState,
            toggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        capturedAudio.clear()
        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertFalse(largeText)
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), capturedAudio)
        val _ = toggle.assertTextEquals(normalLabel)
        assertEquals(
            ToggleableState.Off,
            toggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertEquals(
            normalState,
            toggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun notecardReaderSheetTogglesBodyTypographyWithoutMutatingGlobalLargeType() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setLargeTypeEnabled(false)
        val pack = LayoutPacks.ALL.first()
        val expectedNormalBody = LayoutPacks.typographyFor(pack, false).bodyMedium.fontSize
        val expectedLargeBody = LayoutPacks.typographyFor(pack, true).bodyMedium.fontSize

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                NotecardReaderBottomSheet(
                    notecardKey = "bay-city-builders-guide",
                    title = "Bay City Builders Guide",
                    loading = false,
                    error = null,
                    body = "Welcome to Bay City Builders. Sandbox rez zones reset every 4 hours.",
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val _ = toggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val bodyNode = composeRule.onNodeWithTag("notecard_reader_body_text")
        assertEquals(expectedNormalBody, bodyNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertEquals(expectedLargeBody, bodyNode.renderedFontSize())
        assertFalse("Toggling reader text size must not mutate global Large Type", host.largeTypeEnabled.value)
    }

    @Test
    fun inventoryLandmarkInspectorSheetTogglesLandmarkDescriptionTypography() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        host.setLargeTypeEnabled(false)

        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val landmarksFolderId = UUID.fromString("00000000-0000-4000-8000-000000000902")
        val landmarkItemId = UUID.fromString("10000000-0000-4000-8000-000000000911")
        val landmarkAssetId = UUID.fromString("20000000-0000-4000-8000-000000000911")
        val descriptionText = "Main courtyard landing point and orientation plaza"
        val landmarkItem = InventoryItem(
            id = landmarkItemId,
            parentId = landmarksFolderId,
            name = "Caledon Oxbridge University",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = 3,
            description = descriptionText,
            assetId = landmarkAssetId,
        )
        val resolved = ResolvedLandmark(
            itemId = landmarkItemId,
            assetId = landmarkAssetId,
            name = landmarkItem.name,
            description = descriptionText,
            isFavorite = false,
            regionHandle = MapTiles.regionHandle(1000, 1001),
            regionName = "Caledon Oxbridge",
            gridX = 1000,
            gridY = 1001,
            localX = 128f,
            localY = 128f,
            localZ = 26f,
            status = ResolvedLandmark.Status.RESOLVED,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                landmarksFolderId to InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1),
            ),
            items = mapOf(landmarksFolderId to listOf(landmarkItem)),
            loaded = setOf(rootId, landmarksFolderId),
        )
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolved))

        val pack = LayoutPacks.ALL.first()
        val expectedNormalBody = LayoutPacks.typographyFor(pack, false).bodyMedium.fontSize
        val expectedLargeBody = LayoutPacks.typographyFor(pack, true).bodyMedium.fontSize

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                InventoryLandmarkInspectorSheet(
                    landmark = landmarkItem,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                )
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val _ = toggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val descriptionNode = composeRule.onNodeWithText(descriptionText)
        assertEquals(expectedNormalBody, descriptionNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertEquals(expectedLargeBody, descriptionNode.renderedFontSize())
        assertFalse(host.largeTypeEnabled.value)
    }

    @Test
    fun scriptDebugConsoleSheetTogglesMonospaceLogTypographyAndKeepsHeaderActionsReachable() {
        val doorId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val logMessage = "Script run-time error: Stack-Heap Collision"
        val entry = ScriptDebugEntry(
            id = 1L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            position = Vec3(128.2f, 144.4f, 24.1f),
            message = logMessage,
            timestampMs = 1_700_000_000_000L,
        )
        val state = ScriptDebugState(
            entries = listOf(entry),
            groups = listOf(
                ScriptDebugObjectGroup(
                    objectId = doorId,
                    objectName = "Door Controller",
                    ownerId = entry.ownerId,
                    position = entry.position,
                    entries = listOf(entry),
                    unreadCount = 1,
                    lastTimestampMs = entry.timestampMs,
                ),
            ),
            unreadCount = 1,
        )
        val pack = LayoutPacks.ALL.first()
        val expectedNormalCode = LayoutPacks.typographyFor(pack, false).bodySmall.fontSize
        val expectedLargeCode = LayoutPacks.typographyFor(pack, true).bodySmall.fontSize

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = false,
            ) {
                ScriptDebugConsoleSheet(
                    state = state,
                    selectedObjectId = null,
                    onSelectObjectTab = {},
                    canInspectObject = { true },
                    onInspectObject = {},
                    onMuteObject = { _, _ -> },
                    onClearObject = {},
                    onClearAll = {},
                    mirrorToLocalChat = false,
                    onToggleMirrorToLocalChat = {},
                    clearOnClose = false,
                    onToggleClearOnClose = {},
                    onClose = {},
                    onCopyText = {},
                )
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val clearAll = composeRule.onNodeWithTag("script_debug_clear_all_button")
        val collapse = composeRule.onNodeWithTag("script_debug_collapse_toggle")
        val close = composeRule.onNodeWithTag("script_debug_close_button")

        val _ = toggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = clearAll.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = collapse.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = close.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Toggle must appear ahead of caller-supplied headerActions (Clear All, Collapse)
        assertTrue(
            "Expected ReaderTypographyToggle to precede Clear All in headerActions",
            toggle.getUnclippedBoundsInRoot().right <= clearAll.getUnclippedBoundsInRoot().left + 1.dp,
        )

        val logNode = composeRule.onNodeWithText(logMessage)
        assertEquals(expectedNormalCode, logNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertEquals(expectedLargeCode, logNode.renderedFontSize())
    }

    @Test
    fun globalLargeTypeSeedsReaderToggleAndAllowsLocalScaleDownWithoutGlobalMutation() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val normalLabel = app.getString(UiComponentsR.string.shell_reader_typography_normal)
        val largeLabel = app.getString(UiComponentsR.string.shell_reader_typography_large)
        val pack = LayoutPacks.ALL.first()
        val expectedNormalBody = LayoutPacks.typographyFor(pack, false).bodyMedium.fontSize
        val expectedLargeBody = LayoutPacks.typographyFor(pack, true).bodyMedium.fontSize

        var outerLargeTypeObserved: Boolean? = null
        var innerLargeTypeObserved: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = pack,
                largeTypeEnabled = true,
            ) {
                outerLargeTypeObserved = LocalLargeTypeEnabled.current
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Seeded Reader",
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    enableReaderTypographyToggle = true,
                ) {
                    innerLargeTypeObserved = LocalLargeTypeEnabled.current
                    Text(
                        text = "Body copy seeded from global large type",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("seeded_reader_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
        val bodyNode = composeRule.onNodeWithTag("seeded_reader_body")
        val _ = toggle.assertIsDisplayed().assertTextEquals(largeLabel)
        assertEquals(
            ToggleableState.On,
            toggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertEquals(true, outerLargeTypeObserved)
        assertEquals(true, innerLargeTypeObserved)
        assertEquals(expectedLargeBody, bodyNode.renderedFontSize())

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        val _ = toggle.assertTextEquals(normalLabel)
        assertEquals(
            ToggleableState.Off,
            toggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertEquals(expectedNormalBody, bodyNode.renderedFontSize())
        assertEquals(false, innerLargeTypeObserved)
        assertEquals(true, outerLargeTypeObserved)
    }

    @Test
    fun nonReadingContentReaderSheetOmitsTypographyToggleByDefault() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Filter Picker",
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Text(
                        text = "Non-reading picker sheet content",
                        modifier = Modifier.testTag("picker_body"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("picker_body").assertIsDisplayed()
        composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun compact360dpHeaderLaysOutToggleCustomActionsAndCloseWithoutOverlapOrClipping() {
        val doorId = UUID.fromString("40000000-0000-4000-8000-000000000001")
        val entry = ScriptDebugEntry(
            id = 1L,
            objectId = doorId,
            objectName = "Door Controller",
            ownerId = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            position = Vec3(10f, 20f, 30f),
            message = "Compact header layout check",
            timestampMs = 1_700_000_000_000L,
        )
        val state = ScriptDebugState(
            entries = listOf(entry),
            groups = emptyList(),
            unreadCount = 1,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp)) {
                        ScriptDebugConsoleSheet(
                            state = state,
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
                            onCopyText = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val toggleBounds = composeRule.onNodeWithTag(READER_TYPOGRAPHY_TOGGLE_TEST_TAG)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val clearBounds = composeRule.onNodeWithTag("script_debug_clear_all_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val collapseBounds = composeRule.onNodeWithTag("script_debug_collapse_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("script_debug_close_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        val controls = listOf(
            "toggle" to toggleBounds,
            "clearAll" to clearBounds,
            "collapse" to collapseBounds,
            "close" to closeBounds,
        )
        controls.forEach { (name, bounds) ->
            assertTrue("$name left=${bounds.left} must be >= 0.dp", bounds.left >= (-1).dp)
            assertTrue("$name right=${bounds.right} must be <= 361.dp", bounds.right <= 361.dp)
        }
        for (i in controls.indices) {
            for (j in i + 1 until controls.size) {
                val (nameA, rectA) = controls[i]
                val (nameB, rectB) = controls[j]
                assertFalse(
                    "$nameA ($rectA) must not overlap $nameB ($rectB) on a 360dp 2.0x header",
                    rectsOverlap(rectA, rectB),
                )
            }
        }
    }
}
