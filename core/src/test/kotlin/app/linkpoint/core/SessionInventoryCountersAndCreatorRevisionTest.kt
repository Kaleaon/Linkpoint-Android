package app.linkpoint.core

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class SessionInventoryCountersAndCreatorRevisionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun fakeHttp() = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun sampleItem(
        folderId: UUID,
        name: String,
        creatorId: UUID = Messages.NULL_UUID,
    ): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = folderId,
        name = name,
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.randomUUID(),
        creatorId = creatorId,
    )

    @Test
    fun receivedItemsCountUpdatesOnlyWhenInboxCountChangesAndResetsOnTeardown() = runTest {
        val scope = liveIoTestScope()
        try {
            val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val emissions = mutableListOf<Int>()
            val collectorJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                val _ = session.receivedItemsCount.toList(emissions)
            }

            assertEquals(listOf(0), emissions)

            val rootId = UUID.randomUUID()
            val objectsId = UUID.randomUUID()
            val inboxId = UUID.randomUUID()
            val folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                inboxId to InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
            )

            // Unrelated folder crawl wave should not emit a new inbox count.
            session.updateInventoryState { _, _ ->
                InventoryState(
                    rootId = rootId,
                    folders = folders,
                    items = mapOf(objectsId to listOf(sampleItem(objectsId, "Chair"))),
                    loaded = setOf(rootId, objectsId),
                )
            }
            assertEquals(0, session.receivedItemsCount.value)
            assertEquals(listOf(0), emissions)

            // Delivering 2 items into Received Items updates the counter once.
            val inboxItem1 = sampleItem(inboxId, "Gift Box 1")
            val inboxItem2 = sampleItem(inboxId, "Gift Box 2")
            session.updateInventoryState { st, _ ->
                st.copy(
                    items = st.items + (inboxId to listOf(inboxItem1, inboxItem2)),
                    loaded = st.loaded + inboxId,
                )
            }
            assertEquals(2, session.receivedItemsCount.value)
            assertEquals(listOf(0, 2), emissions)

            // Subsequent unrelated crawl waves do not re-emit receivedItemsCount.
            session.updateInventoryState { st, _ ->
                st.copy(
                    items = st.items + (objectsId to listOf(sampleItem(objectsId, "Chair"), sampleItem(objectsId, "Table"))),
                )
            }
            assertEquals(2, session.receivedItemsCount.value)
            assertEquals(listOf(0, 2), emissions)

            // Removing one item from Received Items updates the counter to 1.
            session.updateInventoryState { st, _ ->
                st.copy(items = st.items + (inboxId to listOf(inboxItem1)))
            }
            assertEquals(1, session.receivedItemsCount.value)
            assertEquals(listOf(0, 2, 1), emissions)

            // Teardown resets receivedItemsCount cleanly to 0.
            session.resetSessionState()
            assertEquals(0, session.receivedItemsCount.value)
            assertEquals(listOf(0, 2, 1, 0), emissions)

            collectorJob.cancel()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun creatorNamesRevisionIgnoresBystandersAdvancesForLoadedCreatorsAndResetsOnTeardown() = runTest {
        val scope = liveIoTestScope()
        try {
            val session = createTestViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val rootId = UUID.randomUUID()
            val objectsId = UUID.randomUUID()
            val creatorA = UUID.randomUUID()
            val creatorB = UUID.randomUUID()
            val bystander1 = UUID.randomUUID()
            val bystander2 = UUID.randomUUID()

            val emissions = mutableListOf<Long>()
            val collectorJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                val _ = session.inventoryCreatorNamesRevision.toList(emissions)
            }
            assertEquals(listOf(0L), emissions)

            // Load inventory containing items by creatorA only.
            session.updateInventoryState { _, _ ->
                InventoryState(
                    rootId = rootId,
                    folders = mapOf(
                        rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                        objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                    ),
                    items = mapOf(
                        objectsId to listOf(
                            sampleItem(objectsId, "Sculpted Chair", creatorId = creatorA),
                            sampleItem(objectsId, "Zero Creator Box", creatorId = Messages.NULL_UUID),
                        ),
                    ),
                    loaded = setOf(rootId, objectsId),
                )
            }
            assertEquals(0L, session.inventoryCreatorNamesRevision.value)

            // Adding bystander UUIDs to knownNames must not advance the creator revision.
            session._knownNames.value = mapOf(bystander1 to "Bystander One")
            session._knownNames.value = mapOf(
                bystander1 to "Bystander One",
                bystander2 to "Bystander Two",
            )
            assertEquals(0L, session.inventoryCreatorNamesRevision.value)
            assertEquals(listOf(0L), emissions)

            // Resolving creatorA advances the revision once.
            session._knownNames.value = session._knownNames.value + (creatorA to "Alice Maker")
            assertEquals(1L, session.inventoryCreatorNamesRevision.value)
            assertEquals(listOf(0L, 1L), emissions)

            // Another bystander update still does not advance the revision.
            session._knownNames.value = session._knownNames.value + (creatorB to "Bob Unloaded")
            assertEquals(1L, session.inventoryCreatorNamesRevision.value)
            assertEquals(listOf(0L, 1L), emissions)

            // Updating creatorA's formatted display name advances the revision again.
            session._knownNames.value = session._knownNames.value + (creatorA to "Alice (alice.maker)")
            assertEquals(2L, session.inventoryCreatorNamesRevision.value)
            assertEquals(listOf(0L, 1L, 2L), emissions)

            // Evicting/removing creatorA's item stops tracking creatorA.
            session.updateInventoryState { st, _ ->
                st.copy(items = mapOf(objectsId to emptyList()))
            }
            session._knownNames.value = session._knownNames.value + (creatorA to "Alice Renamed After Evict")
            assertEquals(2L, session.inventoryCreatorNamesRevision.value)
            assertEquals(listOf(0L, 1L, 2L), emissions)

            // Teardown resets revision to 0L.
            session.resetSessionState()
            assertEquals(0L, session.inventoryCreatorNamesRevision.value)
            assertTrue(emissions.last() == 0L)

            collectorJob.cancel()
        } finally {
            scope.cancel()
        }
    }
}
