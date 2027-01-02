package app.linkpoint.viewer.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class InventoryQuickRecentsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID(0L, 1L)
    private val objectsId = UUID(0L, 6L)

    private fun buildInventory(itemName: String, creationDate: Int): InventoryState {
        val item = InventoryItem(
            id = UUID(1L, creationDate.toLong()),
            parentId = objectsId,
            name = itemName,
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = InventoryActionLogic.ASSET_OBJECT,
            description = "",
            assetId = UUID(2L, creationDate.toLong()),
            creationDate = creationDate,
        )
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(objectsId to listOf(item)),
            loaded = setOf(rootId, objectsId),
        )
    }

    @Test
    fun knownNamesUpdatesDoNotRetriggerQuickRecentsAndTabLeaveClearsImmediately() {
        var inv by mutableStateOf(buildInventory("Initial Box", 1_765_000_500))
        var knownNames by mutableStateOf(mapOf(UUID(10L, 1L) to "Alice Resident"))
        var tab by mutableStateOf(InventoryTab.ALL)
        var isGlobalSearch by mutableStateOf(false)
        var isCrawling by mutableStateOf(false)
        val resolverCalls = AtomicInteger(0)
        var latestQuickRecents: List<InventoryItem> = emptyList()
        val secondWaveGate = CompletableDeferred<Unit>()
        var observedDuringSecondWave: List<InventoryItem> = emptyList()

        composeRule.setContent {
            // Read knownNames in the same composition scope to ensure knownNames updates recompose the host.
            val knownCount = knownNames.size
            val quickRecents = rememberQuickRecentItems(
                inv = inv,
                cutoffSec = 1_765_000_000,
                shouldShow = tab == InventoryTab.ALL && !isGlobalSearch,
                isCrawling = isCrawling,
                dispatcher = Dispatchers.Unconfined,
                resolver = { state, minCreationDateSec, limit, crawling, hasPreviousResult, dispatcher ->
                    val call = resolverCalls.incrementAndGet()
                    if (call == 2) {
                        secondWaveGate.await()
                    }
                    InventoryActionLogic.resolveQuickRecentItemsOffMainThread(
                        state = state,
                        minCreationDateSec = minCreationDateSec,
                        limit = limit,
                        isCrawling = false,
                        hasPreviousResult = hasPreviousResult && crawling,
                        dispatcher = dispatcher,
                    )
                },
            )
            latestQuickRecents = quickRecents
            Text("known=$knownCount quick=${quickRecents.size}")
        }

        composeRule.waitForIdle()
        assertEquals(1, resolverCalls.get())
        assertEquals(listOf("Initial Box"), latestQuickRecents.map { it.name })

        // Updating knownNames recomposes the host but must not re-trigger quick-recents resolution.
        composeRule.runOnIdle {
            knownNames = knownNames + (UUID(10L, 2L) to "Bob Resident")
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            knownNames = knownNames + (UUID(10L, 3L) to "Cara Resident")
        }
        composeRule.waitForIdle()
        assertEquals("Updating knownNames must not re-trigger quick-recents computation", 1, resolverCalls.get())
        assertEquals(listOf("Initial Box"), latestQuickRecents.map { it.name })

        // During a crawl wave update, the previous quick-recents list must remain visible until the new wave finishes.
        composeRule.runOnIdle {
            isCrawling = true
            inv = buildInventory("Second Wave Box", 1_765_000_600)
        }
        composeRule.waitForIdle()
        observedDuringSecondWave = latestQuickRecents
        assertEquals(
            "Previous quick-recents list must be retained while background update is in flight",
            listOf("Initial Box"),
            observedDuringSecondWave.map { it.name },
        )
        val _ = secondWaveGate.complete(Unit)
        composeRule.waitForIdle()
        assertEquals(2, resolverCalls.get())
        assertEquals(listOf("Second Wave Box"), latestQuickRecents.map { it.name })

        // Switching away from InventoryTab.ALL clears quick recents immediately.
        composeRule.runOnIdle {
            tab = InventoryTab.WORN
        }
        composeRule.waitForIdle()
        assertTrue("Leaving InventoryTab.ALL must clear quick recents immediately", latestQuickRecents.isEmpty())

        // Returning to ALL and entering global search clears quick recents immediately.
        composeRule.runOnIdle {
            tab = InventoryTab.ALL
        }
        composeRule.waitForIdle()
        assertEquals(listOf("Second Wave Box"), latestQuickRecents.map { it.name })

        composeRule.runOnIdle {
            isGlobalSearch = true
        }
        composeRule.waitForIdle()
        assertTrue("Entering global search must clear quick recents immediately", latestQuickRecents.isEmpty())
    }
}
