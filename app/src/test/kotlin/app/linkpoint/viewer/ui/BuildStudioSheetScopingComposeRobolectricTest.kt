package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral Compose Robolectric regression tests verifying that [BuildStudioSheet] scopes
 * session/scene collectors to active tabs and dialogs, projects selected-object state with
 * `distinctUntilChanged`, and lazily builds/caches the inventory asset display name index
 * only on expanded SHAPE, TEXTURE, and FEATURES tabs.
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioSheetScopingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun prim(
        localId: Long,
        parentId: Long = 0L,
        position: Vec3 = Vec3(128.4f, 64.2f, 22.8f),
        textureId: UUID = FaceAppearance.BLANK_ID,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = parentId,
        position = position,
        scale = Vec3(1f, 1f, 1f),
        rotation = Quat.IDENTITY,
        textures = TextureEntry(
            FaceAppearance(textureId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        ),
    )

    private fun inventoryWithTexture(
        assetId: UUID,
        name: String,
    ): InventoryState {
        val rootId = UUID(1L, 1L)
        val texturesFolderId = UUID(1L, 2L)
        val item = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesFolderId,
            name = name,
            assetType = 0,
            invType = 0,
            description = "",
            assetId = assetId,
        )
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 1),
                texturesFolderId to InventoryFolder(id = texturesFolderId, parentId = rootId, name = "Textures", typeDefault = 0, version = 1),
            ),
            items = mapOf(texturesFolderId to listOf(item)),
            loaded = setOf(rootId, texturesFolderId),
        )
    }

    @Test
    fun unrelatedSceneAndSessionUpdatesCauseZeroRecompositionsOnObjectTab() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            val session = app.host.session
            setSessionFlow(session, "_state", ConnectionState.CONNECTED)

            val selected = prim(localId = 1001L)
            session.scene.putForTest(selected)

            val rootCount = AtomicInteger(0)
            val objectTabCount = AtomicInteger(0)
            val assetBuildCount = AtomicInteger(0)

            composeRule.setContent {
                CompositionLocalProvider(
                    LocalBuildStudioRecompositionObserver provides BuildStudioRecompositionObserver(
                        onRootComposition = { rootCount.incrementAndGet() },
                        onActiveTabComposition = { tab ->
                            if (tab == BuildStudioTab.OBJECT) {
                                objectTabCount.incrementAndGet()
                            }
                        },
                    ),
                    LocalBuildStudioAssetDisplayNameBuilder provides { state ->
                        assetBuildCount.incrementAndGet()
                        BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
                            state = state,
                            dispatcher = liveIoTestDispatcher(),
                        )
                    },
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        BuildStudioSheet(
                            host = app.host,
                            selectedObject = selected,
                            initialTab = BuildStudioTab.OBJECT,
                            onClose = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val baselineRoot = rootCount.get()
            val baselineObjectTab = objectTabCount.get()
            assertEquals("Off-tab OBJECT must not scan inventory", 0, assetBuildCount.get())

            // Emit unrelated region structural updates and unrelated session flows.
            session.scene.putForTest(prim(localId = 2001L, position = Vec3(10f, 20f, 30f)))
            session.scene.putForTest(prim(localId = 2002L, position = Vec3(11f, 21f, 31f)))
            setSessionFlow(
                session,
                "_groups",
                listOf(GroupInfo(id = UUID.randomUUID(), name = "Builders", acceptNotices = true)),
            )
            setSessionFlow(session, "_knownNames", mapOf(UUID.randomUUID() to "Nearby Resident"))
            val otherObjId = UUID(0L, 9999L)
            setSessionFlow(
                session,
                "_taskInventories",
                mapOf(otherObjId to emptyList<TaskInventoryItem>()),
            )
            setSessionFlow(
                session,
                "_taskInventoryStates",
                mapOf(otherObjId to TaskInventoryLoadState.Loaded(emptyList())),
            )
            @Suppress("UNCHECKED_CAST")
            (session.scriptRunningStates as MutableStateFlow<Map<Pair<UUID, UUID>, ScriptRunStatus>>).value =
                mapOf(
                    (otherObjId to UUID.randomUUID()) to ScriptRunStatus(
                        objectId = otherObjId,
                        itemId = UUID.randomUUID(),
                        running = true,
                        mono = true,
                    ),
                )
            setSessionFlow(session, "_capabilities", mapOf("UploadBakedTexture" to "https://cap.example/upload"))
            setSessionFlow(session, "_inventory", inventoryWithTexture(UUID.randomUUID(), "Wood Plank"))
            setSessionFlow(session, "_inventoryCrawlProgress", InventoryCrawlProgress(isCrawling = true, loadedFolders = 2, totalFolders = 5))

            composeRule.waitForIdle()

            assertEquals("Root must not recompose on unrelated scene/session emissions", baselineRoot, rootCount.get())
            assertEquals("Active OBJECT tab must not recompose on unrelated emissions", baselineObjectTab, objectTabCount.get())
            assertEquals("Inventory emissions on OBJECT tab must trigger zero asset index builds", 0, assetBuildCount.get())
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun unrelatedObjectPropertiesAndSessionUpdatesCauseZeroRecompositionsOnPermissionsAndAlignTabs() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            val session = app.host.session
            setSessionFlow(session, "_state", ConnectionState.CONNECTED)

            val selected = prim(localId = 1101L)
            session.scene.putForTest(selected)

            val rootCount = AtomicInteger(0)
            val permsTabCount = AtomicInteger(0)
            val alignTabCount = AtomicInteger(0)
            val assetBuildCount = AtomicInteger(0)

            composeRule.setContent {
                CompositionLocalProvider(
                    LocalBuildStudioRecompositionObserver provides BuildStudioRecompositionObserver(
                        onRootComposition = { rootCount.incrementAndGet() },
                        onActiveTabComposition = { tab ->
                            when (tab) {
                                BuildStudioTab.PERMISSIONS -> permsTabCount.incrementAndGet()
                                BuildStudioTab.ALIGN -> alignTabCount.incrementAndGet()
                                else -> Unit
                            }
                        },
                    ),
                    LocalBuildStudioAssetDisplayNameBuilder provides { state ->
                        assetBuildCount.incrementAndGet()
                        BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
                            state = state,
                            dispatcher = liveIoTestDispatcher(),
                        )
                    },
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        BuildStudioSheet(
                            host = app.host,
                            selectedObject = selected,
                            initialTab = BuildStudioTab.PERMISSIONS,
                            onClose = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val permsBaselineRoot = rootCount.get()
            val permsBaselineTab = permsTabCount.get()

            val unrelatedObjId = UUID(0L, 8888L)
            setSessionFlow(
                session,
                "_objectProperties",
                mapOf(unrelatedObjId to ObjectInspectInfo(objectId = unrelatedObjId, name = "Other Object")),
            )
            session.scene.putForTest(prim(localId = 2101L))
            setSessionFlow(session, "_taskInventories", mapOf(unrelatedObjId to emptyList<TaskInventoryItem>()))
            setSessionFlow(session, "_capabilities", mapOf("FetchInventory2" to "https://cap.example/inv"))
            setSessionFlow(session, "_inventory", inventoryWithTexture(UUID.randomUUID(), "Brick"))

            composeRule.waitForIdle()

            assertEquals("Root must not recompose on PERMISSIONS for unrelated emissions", permsBaselineRoot, rootCount.get())
            assertEquals("PERMISSIONS tab must not recompose for unrelated emissions", permsBaselineTab, permsTabCount.get())
            assertEquals("PERMISSIONS tab must not build asset index", 0, assetBuildCount.get())

            // Switch to ALIGN tab and verify groups/knownNames/objectProperties/unrelated scene updates cause 0 recompositions.
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.ALIGN.name.lowercase())
            composeRule.waitForIdle()

            val alignBaselineRoot = rootCount.get()
            val alignBaselineTab = alignTabCount.get()
            assertTrue("ALIGN tab should have composed", alignBaselineTab > 0)

            setSessionFlow(
                session,
                "_groups",
                listOf(GroupInfo(id = UUID.randomUUID(), name = "Architects", acceptNotices = false)),
            )
            setSessionFlow(session, "_knownNames", mapOf(UUID.randomUUID() to "Builder Avatar"))
            setSessionFlow(
                session,
                "_objectProperties",
                mapOf(unrelatedObjId to ObjectInspectInfo(objectId = unrelatedObjId, name = "Updated Other")),
            )
            session.scene.putForTest(prim(localId = 2102L))
            setSessionFlow(session, "_inventory", inventoryWithTexture(UUID.randomUUID(), "Stone"))

            composeRule.waitForIdle()

            assertEquals("Root must not recompose on ALIGN for unrelated emissions", alignBaselineRoot, rootCount.get())
            assertEquals("ALIGN tab must not recompose for unrelated emissions", alignBaselineTab, alignTabCount.get())
            assertEquals("ALIGN tab must not build asset index", 0, assetBuildCount.get())
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun collapsedModePausesTabCollectorsAndScansWhileUpdatingHeaderAndUnsavedGuard() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            val session = app.host.session
            setSessionFlow(session, "_state", ConnectionState.CONNECTED)

            val selected = prim(localId = 1201L, position = Vec3(10.0f, 20.0f, 30.0f))
            val selectedFullId = requireNotNull(selected.fullId)
            session.scene.putForTest(selected)
            setSessionFlow(
                session,
                "_objectProperties",
                mapOf(selectedFullId to ObjectInspectInfo(objectId = selectedFullId, name = "Initial Prim")),
            )

            var collapsed by mutableStateOf(true)
            val rootCount = AtomicInteger(0)
            val assetBuildCount = AtomicInteger(0)

            composeRule.setContent {
                CompositionLocalProvider(
                    LocalBuildStudioRecompositionObserver provides BuildStudioRecompositionObserver(
                        onRootComposition = { rootCount.incrementAndGet() },
                    ),
                    LocalBuildStudioAssetDisplayNameBuilder provides { state ->
                        assetBuildCount.incrementAndGet()
                        BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
                            state = state,
                            dispatcher = liveIoTestDispatcher(),
                        )
                    },
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        BuildStudioSheet(
                            host = app.host,
                            selectedObject = selected,
                            initialTab = BuildStudioTab.TEXTURE,
                            collapsedOverride = collapsed,
                            onToggleCollapsedOverride = { collapsed = !collapsed },
                            onClose = {},
                        )
                    }
                }
            }

            composeRule.waitForIdle()
            val collapsedRootBaseline = rootCount.get()
            assertEquals("Collapsed sheet on TEXTURE must not scan inventory", 0, assetBuildCount.get())
            val _ = composeRule.onNodeWithText("Initial Prim").assertIsDisplayed()

            // Emit unrelated flows while collapsed -> zero recompositions and zero inventory scans.
            val otherId = UUID(0L, 7777L)
            setSessionFlow(
                session,
                "_objectProperties",
                mapOf(
                    selectedFullId to ObjectInspectInfo(objectId = selectedFullId, name = "Initial Prim"),
                    otherId to ObjectInspectInfo(objectId = otherId, name = "Unrelated"),
                ),
            )
            session.scene.putForTest(prim(localId = 2201L))
            setSessionFlow(session, "_knownNames", mapOf(UUID.randomUUID() to "Observer"))
            setSessionFlow(session, "_inventory", inventoryWithTexture(UUID.randomUUID(), "Marble"))

            composeRule.waitForIdle()
            assertEquals("Collapsed root must not recompose on unrelated emissions", collapsedRootBaseline, rootCount.get())
            assertEquals("Collapsed sheet must not scan inventory on emissions", 0, assetBuildCount.get())

            // Update selected object's name and position -> collapsed header must update.
            setSessionFlow(
                session,
                "_objectProperties",
                mapOf(selectedFullId to ObjectInspectInfo(objectId = selectedFullId, name = "Renamed Prim")),
            )
            session.scene.putForTest(selected.copy(position = Vec3(45.5f, 55.5f, 65.5f)))
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("Renamed Prim").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Region Pos 45.5, 55.5, 65.5").assertIsDisplayed()

            // Expand to OBJECT tab, buffer a transform edit, collapse again, and verify unsaved badge stays visible.
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.OBJECT.name.lowercase())
            collapsed = false
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("build_pos_x").performTextReplacement("99.0")
            composeRule.waitForIdle()

            collapsed = true
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_studio_unsaved_indicator").assertIsDisplayed()
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun lazyAssetIndexSkipsOffTabAndNoSelectionRunsOnceOnAssetTabsAndReusesCacheOnRoundTrip() {
        val previousLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            val session = app.host.session
            setSessionFlow(session, "_state", ConnectionState.CONNECTED)

            val texUuid = UUID.fromString("11111111-2222-3333-4444-555555555555")
            val selected = prim(localId = 1301L, textureId = texUuid)
            val selectedFullId = requireNotNull(selected.fullId)
            session.scene.putForTest(selected)
            setSessionFlow(
                session,
                "_taskInventoryStates",
                mapOf(selectedFullId to TaskInventoryLoadState.Loading),
            )
            setSessionFlow(session, "_inventory", inventoryWithTexture(texUuid, "Cedar Bark"))

            var currentSelected by mutableStateOf<SimObject?>(null)
            val assetBuildCount = AtomicInteger(0)

            composeRule.setContent {
                CompositionLocalProvider(
                    LocalBuildStudioAssetDisplayNameBuilder provides { state ->
                        assetBuildCount.incrementAndGet()
                        BuildStudioTextureLogic.buildAssetDisplayNameMapOffMainThread(
                            state = state,
                            dispatcher = liveIoTestDispatcher(),
                        )
                    },
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        BuildStudioSheet(
                            host = app.host,
                            selectedObject = currentSelected,
                            initialTab = BuildStudioTab.OBJECT,
                            onClose = {},
                        )
                    }
                }
            }

            // No selection -> 0 scans even on inventory emission.
            composeRule.waitForIdle()
            assertEquals("No selection must trigger zero asset scans", 0, assetBuildCount.get())

            // Select object and visit all non-asset tabs -> still 0 scans.
            currentSelected = selected
            composeRule.waitForIdle()
            for (tab in listOf(
                BuildStudioTab.CREATE,
                BuildStudioTab.OBJECT,
                BuildStudioTab.PERMISSIONS,
                BuildStudioTab.CONTENTS,
                BuildStudioTab.ALIGN,
            )) {
                app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, tab.name.lowercase())
                composeRule.waitForIdle()
            }
            assertEquals("Non-asset tabs must trigger zero asset scans", 0, assetBuildCount.get())

            // Enter TEXTURE tab -> runs once and displays resolved name.
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.TEXTURE.name.lowercase())
            composeRule.waitUntil(timeoutMillis = 5_000L) { assetBuildCount.get() == 1 }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText("Cedar Bark", substring = true).fetchSemanticsNodes().isNotEmpty()
            }

            // Round-trip away to OBJECT and back to TEXTURE, SHAPE, FEATURES with unchanged inventory -> 0 rescans.
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.OBJECT.name.lowercase())
            composeRule.waitForIdle()
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.SHAPE.name.lowercase())
            composeRule.waitForIdle()
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.FEATURES.name.lowercase())
            composeRule.waitForIdle()
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.TEXTURE.name.lowercase())
            composeRule.waitForIdle()
            assertEquals("Unchanged inventory across tab round-trips must reuse cached map", 1, assetBuildCount.get())

            // Switch off-tab to OBJECT and emit new inventory -> 0 off-tab scans.
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.OBJECT.name.lowercase())
            composeRule.waitForIdle()
            setSessionFlow(session, "_inventory", inventoryWithTexture(texUuid, "Polished Cedar"))
            composeRule.waitForIdle()
            assertEquals("Inventory update while on OBJECT must not trigger scan", 1, assetBuildCount.get())

            // Return to TEXTURE -> rescans once and displays updated name.
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_BUILD, BuildStudioTab.TEXTURE.name.lowercase())
            composeRule.waitUntil(timeoutMillis = 5_000L) { assetBuildCount.get() == 2 }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText("Polished Cedar", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun assetDisplayNameCacheCoalescesCrawlEmissionsAndSkipsIdenticalState() = runTest {
        val assetId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val initial = inventoryWithTexture(assetId, "First Name")
        val inventoryFlow = MutableStateFlow(initial)
        var isCrawling = false
        var buildCalls = 0

        val cache = BuildStudioAssetDisplayNameCache(
            buildMap = { state ->
                buildCalls += 1
                BuildStudioTextureLogic.buildAssetDisplayNameMap(state)
            },
        )

        val job = launch {
            cache.syncFromInventory(
                inventoryFlow = inventoryFlow,
                isCrawlingProvider = { isCrawling },
            )
        }
        runCurrent()
        assertEquals(1, buildCalls)
        assertEquals("First Name", cache.assetDisplayNames[assetId])

        // Re-entering sync with identical state skips rescan.
        job.cancel()
        val job2 = launch {
            cache.syncFromInventory(
                inventoryFlow = inventoryFlow,
                isCrawlingProvider = { isCrawling },
            )
        }
        runCurrent()
        assertEquals("Identical InventoryState must skip rescan", 1, buildCalls)

        // Rapid crawl updates coalesce via queryCoalescingDelayMs (100ms).
        isCrawling = true
        inventoryFlow.value = inventoryWithTexture(assetId, "Crawl 1")
        runCurrent()
        advanceTimeBy(40L)
        inventoryFlow.value = inventoryWithTexture(assetId, "Crawl 2")
        runCurrent()
        advanceTimeBy(40L)
        inventoryFlow.value = inventoryWithTexture(assetId, "Crawl Final")
        runCurrent()
        assertEquals("Coalesced crawl burst must not build before delay elapses", 1, buildCalls)

        advanceTimeBy(120L)
        runCurrent()
        assertEquals("Coalesced crawl burst must build once with latest state", 2, buildCalls)
        assertEquals("Crawl Final", cache.assetDisplayNames[assetId])
        job2.cancel()
    }
}
