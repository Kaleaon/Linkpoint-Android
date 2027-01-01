package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ObjectBuyPreviewStateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleItem(name: String): TaskInventoryItem = TaskInventoryItem(
        itemId = UUID.randomUUID(),
        parentId = UUID.randomUUID(),
        name = name,
        description = "",
        assetType = 6,
        invType = 6,
        assetId = UUID.randomUUID(),
        nextOwnerMask = 0x00008000L,
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionBalance(session: ViewerSession, balance: Int?) {
        val field = ViewerSession::class.java.getDeclaredField("_balance")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Int?>).value = balance
    }

    @Suppress("UNCHECKED_CAST")
    private fun taskInventoryStatesFlow(session: ViewerSession): MutableStateFlow<Map<UUID, TaskInventoryLoadState>> {
        val field = ViewerSession::class.java.getDeclaredField("_taskInventoryStates")
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<Map<UUID, TaskInventoryLoadState>>
    }

    @Suppress("UNCHECKED_CAST")
    private fun taskInventoriesFlow(session: ViewerSession): MutableStateFlow<Map<UUID, List<TaskInventoryItem>>> {
        val field = ViewerSession::class.java.getDeclaredField("_taskInventories")
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun awaitFreshTaskInventoryStateIgnoresStaleCachedLoadedAndSurfacesFailuresImmediately() = runTest {
        val targetId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val staleItem = sampleItem("Stale Old Shirt")
        val freshItem = sampleItem("Fresh New Jacket")
        val states = MutableStateFlow<Map<UUID, TaskInventoryLoadState>>(
            mapOf(targetId to TaskInventoryLoadState.Loaded(listOf(staleItem))),
        )

        // 1. Cached Loaded state must not resolve immediately; waits for fresh Loaded transition
        val refreshDeferred = async {
            ObjectBuySheetLogic.awaitFreshTaskInventoryState(
                taskInventoryStates = states,
                targetId = targetId,
                timeoutMs = ObjectBuySheetLogic.LOAD_TIMEOUT_MS,
            ) {
                states.value = mapOf(targetId to TaskInventoryLoadState.Loading)
            }
        }
        testScheduler.runCurrent()
        assertFalse("Must stay suspended while Loading after stale cache", refreshDeferred.isCompleted)

        states.value = mapOf(targetId to TaskInventoryLoadState.Loaded(listOf(freshItem)))
        val loaded = refreshDeferred.await() as TaskInventoryLoadState.Loaded
        assertEquals(listOf(freshItem), loaded.items)

        // 2. AbortXfer / truncated / oversized / timeout Failed states return immediately without 10s stall
        for (reason in listOf(
            "Simulator aborted task inventory transfer (code -1).",
            "Task inventory transfer packet 0 was truncated.",
            "Task inventory transfer exceeded maximum allowed size.",
            "Task inventory transfer timed out.",
        )) {
            val failDeferred = async {
                ObjectBuySheetLogic.awaitFreshTaskInventoryState(
                    taskInventoryStates = states,
                    targetId = targetId,
                    timeoutMs = ObjectBuySheetLogic.LOAD_TIMEOUT_MS,
                ) {
                    states.value = mapOf(targetId to TaskInventoryLoadState.Loading)
                }
            }
            testScheduler.runCurrent()
            assertFalse(failDeferred.isCompleted)
            states.value = mapOf(targetId to TaskInventoryLoadState.Failed(reason))
            val failed = failDeferred.await() as TaskInventoryLoadState.Failed
            assertEquals(reason, failed.reason)
            assertEquals(0L, testScheduler.currentTime)
        }

        // 3. No reply before timeout returns null
        val timeoutDeferred = async {
            ObjectBuySheetLogic.awaitFreshTaskInventoryState(
                taskInventoryStates = states,
                targetId = targetId,
                timeoutMs = 500L,
            ) {
                states.value = mapOf(targetId to TaskInventoryLoadState.Loading)
            }
        }
        testScheduler.advanceTimeBy(501L)
        assertNull(timeoutDeferred.await())
    }

    @Test
    fun objectBuySheetResolvesLinksetRootIgnoresStaleCacheAndUnlocksOnFreshLoad() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionBalance(session, 1_000)

        val rootId = UUID.fromString("22222222-2222-4222-8222-222222222221")
        val childId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val rootObj = SimObject(localId = 8101L, fullId = rootId, pcode = PCode.PRIM)
        val childObj = SimObject(localId = 8102L, fullId = childId, parentId = rootObj.localId, pcode = PCode.PRIM)
        session.scene.putForTest(rootObj)
        session.scene.putForTest(childObj)

        val staleItem = sampleItem("Stale Cached Item")
        val freshItem = sampleItem("Fresh Vendor Outfit")
        taskInventoriesFlow(session).value = mapOf(rootId to listOf(staleItem))
        taskInventoryStatesFlow(session).value = mapOf(rootId to TaskInventoryLoadState.Loaded(listOf(staleItem)))

        val requestedLocalIds = mutableListOf<Long>()
        val childHit = PickHit(
            obj = childObj,
            distance = 2f,
            worldPoint = Vec3.ZERO,
            localPoint = Vec3.ZERO,
            faceIndex = 1,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = childId,
        )
        val rootProps = ObjectInspectInfo(
            objectId = rootId,
            name = "Linkset Vendor",
            saleType = ObjectBuySheetLogic.SALE_TYPE_CONTENTS,
            salePrice = 100,
        )
        val childProps = ObjectInspectInfo(
            objectId = childId,
            name = "Vendor Child Prim",
            saleType = 0,
            salePrice = 0,
        )
        val rootHit = resolveLinksetRootHit(session.scene, childHit, childObj)
        val resolvedTarget = resolveEffectiveBuyTarget(
            tappedHit = childHit,
            rootHit = rootHit,
            tappedProps = childProps,
            propsMap = mapOf(rootId to rootProps, childId to childProps),
            session = session,
        )
        assertEquals(rootObj.localId, resolvedTarget.hit.obj.localId)
        assertEquals(rootId, resolvedTarget.props?.objectId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBuySheet(
                    host = app.host,
                    hit = resolvedTarget.hit,
                    props = requireNotNull(resolvedTarget.props),
                    displayName = "Linkset Vendor",
                    onDismiss = {},
                    onPurchased = {},
                    requestTaskInventory = { localId ->
                        requestedLocalIds += localId
                        taskInventoryStatesFlow(session).value = mapOf(rootId to TaskInventoryLoadState.Loading)
                    },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(rootObj.localId), requestedLocalIds)
        // Stale cached entry must NOT unlock Contents confirmation
        val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithText("Stale Cached Item").assertDoesNotExist()

        // Fresh Loaded state unlocks confirmation and displays fresh contents
        taskInventoryStatesFlow(session).value = mapOf(rootId to TaskInventoryLoadState.Loaded(listOf(freshItem)))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Fresh Vendor Outfit").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsEnabled()
    }

    @Test
    fun objectBuySheetSupportsForSaleChildPrimWhenLinksetRootIsNotForSale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionBalance(session, 1_000)

        val rootId = UUID.fromString("44444444-4444-4444-8444-444444444441")
        val childId = UUID.fromString("44444444-4444-4444-8444-444444444442")
        val rootObj = SimObject(localId = 8301L, fullId = rootId, pcode = PCode.PRIM)
        val childObj = SimObject(localId = 8302L, fullId = childId, parentId = rootObj.localId, pcode = PCode.PRIM)
        session.scene.putForTest(rootObj)
        session.scene.putForTest(childObj)
        taskInventoryStatesFlow(session).value = emptyMap()

        val childHit = PickHit(
            obj = childObj,
            distance = 2f,
            worldPoint = Vec3.ZERO,
            localPoint = Vec3.ZERO,
            faceIndex = 2,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = childId,
        )
        val rootProps = ObjectInspectInfo(
            objectId = rootId,
            name = "Display Stand",
            saleType = 0,
            salePrice = 0,
        )
        val childProps = ObjectInspectInfo(
            objectId = childId,
            name = "Child Vendor Box",
            saleType = ObjectBuySheetLogic.SALE_TYPE_CONTENTS,
            salePrice = 75,
        )
        val rootHit = resolveLinksetRootHit(session.scene, childHit, childObj)
        val resolvedTarget = resolveEffectiveBuyTarget(
            tappedHit = childHit,
            rootHit = rootHit,
            tappedProps = childProps,
            propsMap = mapOf(rootId to rootProps, childId to childProps),
            session = session,
        )
        assertEquals(childObj.localId, resolvedTarget.hit.obj.localId)
        assertEquals(childId, resolvedTarget.props?.objectId)

        val requestedLocalIds = mutableListOf<Long>()
        val childItem = sampleItem("Child Prim Prize")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBuySheet(
                    host = app.host,
                    hit = resolvedTarget.hit,
                    props = requireNotNull(resolvedTarget.props),
                    displayName = "Child Vendor Box",
                    onDismiss = {},
                    onPurchased = {},
                    requestTaskInventory = { localId ->
                        requestedLocalIds += localId
                        taskInventoryStatesFlow(session).value = mapOf(childId to TaskInventoryLoadState.Loading)
                    },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(listOf(childObj.localId), requestedLocalIds)
        val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsNotEnabled()

        taskInventoryStatesFlow(session).value = mapOf(childId to TaskInventoryLoadState.Loaded(listOf(childItem)))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Child Prim Prize").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsEnabled()
    }

    @Test
    fun objectBuySheetRejectsMismatchedHitAndSalePropertiesUuid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionBalance(session, 1_000)

        val rootId = UUID.fromString("55555555-5555-4555-8555-555555555551")
        val childId = UUID.fromString("55555555-5555-4555-8555-555555555552")
        val rootObj = SimObject(localId = 8401L, fullId = rootId, pcode = PCode.PRIM)
        val childObj = SimObject(localId = 8402L, fullId = childId, parentId = rootObj.localId, pcode = PCode.PRIM)
        session.scene.putForTest(rootObj)
        session.scene.putForTest(childObj)
        taskInventoryStatesFlow(session).value = emptyMap()

        val rootHit = PickHit(
            obj = rootObj,
            distance = 2f,
            worldPoint = Vec3.ZERO,
            localPoint = Vec3.ZERO,
            faceIndex = -1,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = rootId,
        )
        val childProps = ObjectInspectInfo(
            objectId = childId,
            name = "Mismatched Child Sale",
            saleType = ObjectBuySheetLogic.SALE_TYPE_CONTENTS,
            salePrice = 50,
        )
        val requestedLocalIds = mutableListOf<Long>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBuySheet(
                    host = app.host,
                    hit = rootHit,
                    props = childProps,
                    displayName = "Mismatched Child Sale",
                    onDismiss = {},
                    onPurchased = {},
                    requestTaskInventory = { localId ->
                        requestedLocalIds += localId
                    },
                )
            }
        }

        composeRule.waitForIdle()
        assertTrue("Mismatched UUID must not request task inventory", requestedLocalIds.isEmpty())
        val _ = composeRule.onNodeWithTag("object_buy_contents_error")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun objectBuySheetSurfacesTaskInventoryFailureImmediatelyAndRetriesCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionBalance(session, 1_000)

        val rootId = UUID.fromString("33333333-3333-4333-8333-333333333331")
        val rootObj = SimObject(localId = 8201L, fullId = rootId, pcode = PCode.PRIM)
        session.scene.putForTest(rootObj)
        taskInventoryStatesFlow(session).value = emptyMap()

        val requestedLocalIds = mutableListOf<Long>()
        val hit = PickHit(
            obj = rootObj,
            distance = 2f,
            worldPoint = Vec3.ZERO,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = rootId,
        )
        val props = ObjectInspectInfo(
            objectId = rootId,
            name = "Aborted Vendor",
            saleType = ObjectBuySheetLogic.SALE_TYPE_CONTENTS,
            salePrice = 50,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBuySheet(
                    host = app.host,
                    hit = hit,
                    props = props,
                    displayName = "Aborted Vendor",
                    onDismiss = {},
                    onPurchased = {},
                    requestTaskInventory = { localId ->
                        requestedLocalIds += localId
                        taskInventoryStatesFlow(session).value = mapOf(rootId to TaskInventoryLoadState.Loading)
                    },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, requestedLocalIds.size)

        // Emit Failed immediately -> error card & retry appear, confirm remains disabled
        val abortReason = "Simulator aborted task inventory transfer (code -1)."
        taskInventoryStatesFlow(session).value = mapOf(rootId to TaskInventoryLoadState.Failed(abortReason))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("object_buy_contents_error")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(abortReason, substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsNotEnabled()

        // Clicking Retry issues a fresh request and unlocks confirmation once Loaded arrives
        val _ = composeRule.onNodeWithTag("object_buy_contents_retry").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(2, requestedLocalIds.size)

        val recoveredItem = sampleItem("Recovered Item")
        taskInventoryStatesFlow(session).value = mapOf(rootId to TaskInventoryLoadState.Loaded(listOf(recoveredItem)))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Recovered Item").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsEnabled()
        assertTrue(requestedLocalIds.all { it == rootObj.localId })
    }
}
