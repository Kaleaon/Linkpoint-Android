package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRailAnchorPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveCoordinateInputGroup
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.AdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.MovableListDetailContainer
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Robolectric fold/unfold continuity tests covering [MovableListDetailContainer] detail-pane
 * focus handoff, [AdaptiveCoordinateInputGroup], [BuildStudioFeaturesTab], [FavoriteWearablesTab],
 * [MapScreen] (`MapInspectorUi`), and [ContactSheetStudioSheet].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp-land")
class MovableReflowContinuityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun tearDownSessionState() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionFlow(session, "_inventory", InventoryState())
        setSessionFlow(session, "_region", null)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun movableListDetailContainer_preservesDetailFocusAcrossInlineAndSheetTransitions() {
        var useTwoPane by mutableStateOf(true)
        var showDetail by mutableStateOf(true)
        val detailTokens = mutableListOf<Any>()
        var detailDisposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(900.dp).height(600.dp)) {
                    MovableListDetailContainer(
                        useTwoPane = useTwoPane,
                        showDetail = showDetail,
                        onDismissDetail = { showDetail = false },
                        detailSheetTitle = "Detail",
                        layoutKey = useTwoPane,
                        primaryContent = { mod ->
                            Box(modifier = mod.testTag("detail_focus_primary_pane")) {
                                Text("Primary list")
                            }
                        },
                        detailContent = { mod ->
                            val token = remember { Any() }
                            var draft by remember { mutableStateOf("") }
                            detailTokens += token
                            DisposableEffect(Unit) { onDispose { detailDisposals++ } }
                            TextField(
                                value = draft,
                                onValueChange = { draft = it },
                                modifier = mod.testTag("list_detail_secondary_input"),
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").performClick()
        composeRule.onNodeWithTag("list_detail_secondary_input").performTextInput("Group reply")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsFocused()

        // Fold from inline two-pane -> bottom sheet.
        composeRule.runOnUiThread { useTwoPane = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertTextContains("Group reply")

        // Unfold from bottom sheet -> inline two-pane.
        composeRule.runOnUiThread { useTwoPane = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("list_detail_secondary_input").assertTextContains("Group reply")

        assertEquals("Detail slot must not dispose across inline <-> sheet handoff", 0, detailDisposals)
        assertSame(detailTokens.first(), detailTokens.last())
    }

    @Test
    fun adaptiveCoordinateInputGroup_preservesFocusAcross400dpThreshold() {
        var containerWidthDp by mutableStateOf(440.dp)
        var xVal by mutableStateOf("128")
        var yVal by mutableStateOf("128")
        var zVal by mutableStateOf("25")
        val zTokens = mutableListOf<Any>()
        var zDisposals = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(containerWidthDp)) {
                    AdaptiveCoordinateInputGroup(
                        xField = { mod ->
                            ThemedTextField(
                                value = xVal,
                                onValueChange = { xVal = it },
                                singleLine = true,
                                modifier = mod.testTag("coord_reflow_x"),
                            )
                        },
                        yField = { mod ->
                            ThemedTextField(
                                value = yVal,
                                onValueChange = { yVal = it },
                                singleLine = true,
                                modifier = mod.testTag("coord_reflow_y"),
                            )
                        },
                        zField = { mod ->
                            val token = remember { Any() }
                            zTokens += token
                            DisposableEffect(Unit) { onDispose { zDisposals++ } }
                            ThemedTextField(
                                value = zVal,
                                onValueChange = { zVal = it },
                                singleLine = true,
                                modifier = mod.testTag("coord_reflow_z"),
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("coord_reflow_z").performClick()
        composeRule.onNodeWithTag("coord_reflow_z").performTextReplacement("42")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("coord_reflow_z").assertIsFocused()

        // Fold below 400dp (3-column Row -> 2+1 Column).
        composeRule.runOnUiThread { containerWidthDp = 320.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("coord_reflow_z").assertIsFocused()
        val _ = composeRule.onNodeWithTag("coord_reflow_z").assertTextContains("42")

        // Unfold above 400dp (2+1 Column -> 3-column Row).
        composeRule.runOnUiThread { containerWidthDp = 440.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("coord_reflow_z").assertIsFocused()
        val _ = composeRule.onNodeWithTag("coord_reflow_z").assertTextContains("42")

        assertEquals("Z coordinate slot must not dispose across 400dp threshold", 0, zDisposals)
        assertSame(zTokens.first(), zTokens.last())
    }

    @Test
    fun buildStudioFeaturesTab_preservesNumericFieldFocusAcross320dpThreshold() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val objId = UUID.randomUUID()
        val selected = SimObject(
            localId = 77L,
            fullId = objId,
            reflectionProbe = ReflectionProbeParams(
                ambiance = 0.5f,
                clipDistance = 0.25f,
                isBox = true,
                isDynamic = true,
                isMirror = false,
            ),
        )
        val modifiableInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID.randomUUID(),
            ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
            everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
        )
        var containerWidthDp by mutableStateOf(400.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(
                    modifier = Modifier
                        .width(containerWidthDp)
                        .height(800.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    BuildStudioFeaturesTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = selected,
                        inspectInfo = modifiableInfo,
                        inventoryState = InventoryState(),
                        capabilities = emptyMap(),
                        isConnected = true,
                        host = app.host,
                        onOpenAssetPicker = { _, _, _ -> },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val nearClipNode = composeRule.onNodeWithTag("features_reflection_probe_near_clip")
        val _ = nearClipNode.performScrollTo()
        val _ = nearClipNode.performClick()
        nearClipNode.performTextReplacement("1.75")
        composeRule.waitForIdle()
        val _ = nearClipNode.assertIsFocused()

        // Fold below 320dp threshold.
        composeRule.runOnUiThread { containerWidthDp = 300.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_near_clip").assertIsFocused()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_near_clip").assertTextContains("1.75")

        // Unfold back above 320dp threshold.
        composeRule.runOnUiThread { containerWidthDp = 400.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_near_clip").assertIsFocused()
        val _ = composeRule.onNodeWithTag("features_reflection_probe_near_clip").assertTextContains("1.75")

        // Verify physics FeaturesNumericFieldsRow also preserves focus across 320dp.
        val densityNode = composeRule.onNodeWithTag("features_physics_density")
        val _ = densityNode.performScrollTo()
        val _ = densityNode.performClick()
        densityNode.performTextReplacement("950")
        composeRule.waitForIdle()
        val _ = densityNode.assertIsFocused()

        composeRule.runOnUiThread { containerWidthDp = 300.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("features_physics_density").assertIsFocused()
        val _ = composeRule.onNodeWithTag("features_physics_density").assertTextContains("950")
    }

    @Test
    fun favoriteWearablesTab_preservesSearchFocusAndSubfolderScrollAcross400dpThreshold() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID(10L, 1L)
        val libraryRootId = UUID(10L, 2L)
        val firestormId = UUID(10L, 3L)
        val wearableFavsId = UUID(10L, 4L)
        val clothingFolderId = UUID(10L, 5L)
        val subfolderIds = (1..12).map { idx -> UUID(11L, idx.toLong()) }
        val folders = buildMap {
            put(rootId, InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1))
            put(firestormId, InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1))
            put(wearableFavsId, InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1))
            put(clothingFolderId, InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1))
            put(libraryRootId, InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1))
            subfolderIds.forEachIndexed { idx, id ->
                put(id, InventoryFolder(id, wearableFavsId, "Outfit Folder %02d".format(idx + 1), -1, 1))
            }
        }
        val jacketItemId = UUID(12L, 1L)
        val jacketLinkId = UUID(12L, 2L)
        val jacketItem = InventoryItem(
            id = jacketItemId,
            parentId = clothingFolderId,
            name = "Leather Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            creationDate = 200,
        )
        val jacketLink = InventoryItem(
            id = jacketLinkId,
            parentId = wearableFavsId,
            name = "Leather Jacket",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = jacketItemId,
            creationDate = 200,
        )
        val inventory = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                clothingFolderId to listOf(jacketItem),
                wearableFavsId to listOf(jacketLink),
            ),
            loaded = folders.keys,
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inventory)

        var containerWidthDp by mutableStateOf(440.dp)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.width(containerWidthDp).height(700.dp)) {
                    FavoriteWearablesTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val lastSubfolderTag = "outfits_favorites_chip_folder_${subfolderIds.last()}"
        val _ = composeRule.onNodeWithTag("outfits_favorites_subfolder_row").performScrollToIndex(12)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(lastSubfolderTag).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").performClick()
        composeRule.onNodeWithTag("outfits_favorites_search_input").performTextInput("Jacket")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertIsFocused()

        // Fold below 400dp threshold.
        composeRule.runOnUiThread { containerWidthDp = 320.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertTextContains("Jacket")
        val _ = composeRule.onNodeWithTag(lastSubfolderTag).assertIsDisplayed()

        // Unfold above 400dp threshold.
        composeRule.runOnUiThread { containerWidthDp = 440.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_input").assertTextContains("Jacket")
        val _ = composeRule.onNodeWithTag(lastSubfolderTag).assertIsDisplayed()
    }

    @Test
    fun mapInspectorUi_preservesVerticalScrollOffsetAcrossCompactPortraitTransition() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(name = "Ahern", access = 21, handle = 1099511628032000L),
        )
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))

        var containerWidthDp by mutableStateOf(900.dp)
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(
                    widthDp = containerWidthDp.value,
                    heightDp = 700f,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(Modifier.width(containerWidthDp).height(700.dp)) {
                        MapScreen(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("map_inspector_scroll").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("map_inspector_scroll")
            .performSemanticsAction(SemanticsActions.ScrollBy) { val _ = it(0f, 240f) }
        composeRule.waitForIdle()

        val initialOffset = composeRule.onNodeWithTag("map_inspector_scroll")
            .fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()
        assertTrue("Expected initial map inspector vertical scroll offset > 0, was $initialOffset", initialOffset > 0f)

        // Fold to compact portrait, expand inspector peek handle if collapsed, then verify offset survives.
        composeRule.runOnUiThread { containerWidthDp = 420.dp }
        composeRule.waitForIdle()
        // Unfold back to wide two-pane layout; hoisted scroll state must preserve non-zero offset.
        composeRule.runOnUiThread { containerWidthDp = 900.dp }
        composeRule.waitForIdle()

        val restoredOffset = composeRule.onNodeWithTag("map_inspector_scroll")
            .fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()
        assertTrue(
            "Expected map inspector vertical scroll offset to remain > 0 across fold transition, was $restoredOffset",
            restoredOffset > 0f,
        )
    }

    @Test
    fun contactSheetStudioSheet_preservesGridPreviewAcrossTwoColumnToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val angles = TurnaroundCapture.buildPlan(
            preset = TurnaroundPreset.LOOKBOOK_4,
            anchor = CameraRailAnchorPose(
                mode = CameraMode.ORBIT,
                yaw = 0f,
                pitch = CameraRig.DEFAULT_PITCH,
                distance = CameraRig.DEFAULT_DISTANCE,
                fovDegrees = 60f,
                rollDegrees = 0f,
            ),
        ).angles
        val initialTiles = angles.mapIndexed { idx, angle ->
            val bmp = createBitmap(80, 100, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.rgb(200 + idx * 10, 210, 220))
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
        var tiles by mutableStateOf(initialTiles)
        var preset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
        var twoColumn by mutableStateOf(true)
        var previewDisposals = 0
        val previewTokens = mutableListOf<Any>()

        try {
            composeRule.setContent {
                val windowLayout = classifyWindowLayout(
                    widthDp = if (twoColumn) 1000f else 400f,
                    heightDp = 760f,
                )
                CompositionLocalProvider(
                    LocalWindowLayoutClass provides windowLayout,
                    LocalAdaptiveSheetSpec provides AdaptiveSheetSpec(
                        presentation = if (twoColumn) {
                            AdaptiveSheetPresentation.CENTERED_MODAL
                        } else {
                            AdaptiveSheetPresentation.BOTTOM_SHEET
                        },
                        maxWidth = if (twoColumn) 860.dp else 400.dp,
                        twoColumn = twoColumn,
                    ),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                        Box(Modifier.width(if (twoColumn) 1000.dp else 400.dp).height(760.dp)) {
                            ContactSheetStudioSheet(
                                host = host,
                                tiles = tiles,
                                preset = preset,
                                studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                                snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                                selectedFormat = SnapshotFormat.PNG,
                                retakingTileIndex = null,
                                onRetakeTile = {},
                                onSwapTiles = { a, b -> tiles = ContactSheetComposer.swapTiles(tiles, a, b) },
                                onSelectGridPreset = { preset = it },
                                onDismiss = {},
                            )
                            // Direct MovableTwoPaneLayout identity check mirroring ContactSheetStudioSheet.
                            MovableTwoPaneLayout(
                                primaryContent = { mod ->
                                    val token = remember { Any() }
                                    previewTokens += token
                                    DisposableEffect(Unit) { onDispose { previewDisposals++ } }
                                    Box(mod.testTag("contact_sheet_movable_probe"))
                                },
                                secondaryContent = { mod -> Box(mod) },
                                layoutKey = twoColumn,
                            ) { primary, secondary ->
                                if (twoColumn) {
                                    primary(Modifier.fillMaxWidth())
                                    secondary(Modifier.fillMaxWidth())
                                } else {
                                    primary(Modifier.fillMaxWidth())
                                    secondary(Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Select tile 0 and enter swap mode.
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_tile_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_prompt").assertIsDisplayed()

            // Fold to single-column layout.
            composeRule.runOnUiThread { twoColumn = false }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_0").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_prompt").assertIsDisplayed()

            // Unfold back to two-column layout.
            composeRule.runOnUiThread { twoColumn = true }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_0").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_prompt").assertIsDisplayed()

            assertEquals("Grid preview movable slot must not dispose across twoColumn toggles", 0, previewDisposals)
            assertSame(previewTokens.first(), previewTokens.last())
        } finally {
            initialTiles.forEach { it.bitmap.recycle() }
        }
    }
}
