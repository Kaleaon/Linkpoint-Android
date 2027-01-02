package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BulkRezInventoryItemsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")

    private fun buildLogin(sim: FakeSim, seedUrl: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 88,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Rezzer",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun rezInventoryItemsResultPacesPacketsDeduplicatesAndReportsMixedOutcomes() = runBlocking {
        val sim = FakeSim()
        val firstObjId = UUID.fromString("aaaaaaaa-2222-4000-8000-000000000001")
        val secondObjId = UUID.fromString("aaaaaaaa-2222-4000-8000-000000000002")
        val thirdObjId = UUID.fromString("aaaaaaaa-2222-4000-8000-000000000003")
        val notecardId = UUID.fromString("aaaaaaaa-2222-4000-8000-000000000004")
        val trashedObjId = UUID.fromString("aaaaaaaa-2222-4000-8000-000000000005")
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch")).toByteArray(),
                )

                "https://sim.test/fetch" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "folders" to listOf(
                                mapOf(
                                    "folder_id" to objectsId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to firstObjId,
                                            "parent_id" to objectsId,
                                            "name" to "First Lantern",
                                            "desc" to "",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "asset_id" to UUID.fromString("bbbbbbbb-2222-4000-8000-000000000001"),
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x0008E000,
                                                "group_mask" to 0,
                                                "everyone_mask" to 0,
                                                "next_owner_mask" to 0x00082000,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to secondObjId,
                                            "parent_id" to objectsId,
                                            "name" to "Second Bench",
                                            "desc" to "",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "asset_id" to UUID.fromString("bbbbbbbb-2222-4000-8000-000000000002"),
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x00082000,
                                                "group_mask" to 0,
                                                "everyone_mask" to 0,
                                                "next_owner_mask" to 0x00082000,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to thirdObjId,
                                            "parent_id" to objectsId,
                                            "name" to "Third Fountain",
                                            "desc" to "",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "asset_id" to UUID.fromString("bbbbbbbb-2222-4000-8000-000000000003"),
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x0008E000,
                                                "group_mask" to 0,
                                                "everyone_mask" to 0,
                                                "next_owner_mask" to 0x00082000,
                                            ),
                                        ),
                                        mapOf(
                                            "item_id" to notecardId,
                                            "parent_id" to objectsId,
                                            "name" to "Readme Note",
                                            "desc" to "",
                                            "type" to 7,
                                            "inv_type" to 7,
                                            "asset_id" to UUID.fromString("bbbbbbbb-2222-4000-8000-000000000004"),
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x0008E000,
                                                "group_mask" to 0,
                                                "everyone_mask" to 0,
                                                "next_owner_mask" to 0x00082000,
                                            ),
                                        ),
                                    ),
                                ),
                                mapOf(
                                    "folder_id" to trashId,
                                    "categories" to emptyList<Any>(),
                                    "items" to listOf(
                                        mapOf(
                                            "item_id" to trashedObjId,
                                            "parent_id" to trashId,
                                            "name" to "Trashed Crate",
                                            "desc" to "",
                                            "type" to 6,
                                            "inv_type" to 6,
                                            "asset_id" to UUID.fromString("bbbbbbbb-2222-4000-8000-000000000005"),
                                            "permissions" to mapOf(
                                                "base_mask" to 0x7FFFFFFF,
                                                "owner_mask" to 0x0008E000,
                                                "group_mask" to 0,
                                                "everyone_mask" to 0,
                                                "next_owner_mask" to 0x00082000,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ).toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val scope = liveIoTestScope()
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 cap") { "FetchInventoryDescendents2" in it }
            session.fetchInventoryFolder(objectsId)
            session.fetchInventoryFolder(trashId)

            val firstObj = session.inventory.value.findItem(firstObjId)!!
            val secondObj = session.inventory.value.findItem(secondObjId)!!
            val thirdObj = session.inventory.value.findItem(thirdObjId)!!
            val notecard = session.inventory.value.findItem(notecardId)!!
            val trashedObj = session.inventory.value.findItem(trashedObjId)!!

            // 1. Deduplicates by ID and paces packets with UDP_BULK_THROTTLE_MS between sends
            sim.receivedPackets.clear()
            val progressEvents = mutableListOf<Pair<Int, Int>>()
            var elapsedVirtualMs = 0L
            lateinit var dedupResult: app.linkpoint.core.model.BulkInventoryResult
            runTest {
                val startVirtualTime = currentTime
                dedupResult = session.rezInventoryItemsResult(
                    items = listOf(firstObj, secondObj, firstObj, thirdObj),
                    onProgress = { done, total -> progressEvents.add(done to total) },
                )
                elapsedVirtualMs = currentTime - startVirtualTime
            }
            assertEquals(3, dedupResult.succeeded)
            assertEquals(0, dedupResult.failed)
            assertTrue(dedupResult.failedIds.isEmpty())
            assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progressEvents)
            assertEquals(2L * ViewerSession.UDP_BULK_THROTTLE_MS, elapsedVirtualMs)
            val sentPackets = sim.awaitState(what = "3 paced RezObject packets") { f ->
                val found = f.receivedPackets.filter { it.first == Msg.RezObject }
                if (found.size >= 3) found else null
            }
            assertEquals(3, sentPackets.size)

            // 2. Mixed outcomes: item 0 fails, item 1 succeeds, item 2 fails
            sim.receivedPackets.clear()
            val mixedProgress = mutableListOf<Pair<Int, Int>>()
            var mixedElapsedMs = 0L
            lateinit var mixedResult: app.linkpoint.core.model.BulkInventoryResult
            runTest {
                val mixedStartTime = currentTime
                mixedResult = session.rezInventoryItemsResult(
                    items = listOf(notecard, firstObj, trashedObj),
                    onProgress = { done, total -> mixedProgress.add(done to total) },
                )
                mixedElapsedMs = currentTime - mixedStartTime
            }
            assertEquals(1, mixedResult.succeeded)
            assertEquals(2, mixedResult.failed)
            assertEquals(setOf(notecardId, trashedObjId), mixedResult.failedIds)
            assertEquals(2, mixedResult.errors.size)
            assertEquals(2, mixedResult.outfitFailures.size)
            assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), mixedProgress)
            assertEquals(ViewerSession.UDP_BULK_THROTTLE_MS, mixedElapsedMs)
            val mixedPackets = sim.awaitState(what = "1 mixed RezObject packet") { f ->
                val found = f.receivedPackets.filter { it.first == Msg.RezObject }
                if (found.isNotEmpty()) found else null
            }
            assertEquals(1, mixedPackets.size)

            // 3. Disconnection mid-batch fails remaining items without sending further packets
            sim.receivedPackets.clear()
            val disconnectProgress = mutableListOf<Pair<Int, Int>>()
            val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }

            @Suppress("UNCHECKED_CAST")
            val stateFlow = stateField.get(session) as MutableStateFlow<ConnectionState>
            lateinit var midBatchResult: app.linkpoint.core.model.BulkInventoryResult
            runTest {
                midBatchResult = session.rezInventoryItemsResult(
                    items = listOf(firstObj, thirdObj, notecard),
                    onProgress = { done, total ->
                        disconnectProgress.add(done to total)
                        if (done == 1) {
                            stateFlow.value = ConnectionState.DISCONNECTED
                        }
                    },
                )
            }
            assertEquals(1, midBatchResult.succeeded)
            assertEquals(2, midBatchResult.failed)
            assertEquals(setOf(thirdObjId, notecardId), midBatchResult.failedIds)
            assertEquals(listOf(1 to 3, 3 to 3), disconnectProgress)
            assertTrue(midBatchResult.outfitFailures.contains(OutfitActionResult.NotConnected))
            val midBatchPackets = sim.awaitState(what = "1 pre-disconnect RezObject packet") { f ->
                val found = f.receivedPackets.filter { it.first == Msg.RezObject }
                if (found.isNotEmpty()) found else null
            }
            assertEquals(1, midBatchPackets.size)

            // 4. Disconnection before batch fails all unique items without sending any packet
            sim.receivedPackets.clear()
            val offlineResult = session.rezInventoryItemsResult(
                items = listOf(firstObj, thirdObj, firstObj),
            )
            assertEquals(0, offlineResult.succeeded)
            assertEquals(2, offlineResult.failed)
            assertEquals(setOf(firstObjId, thirdObjId), offlineResult.failedIds)
            assertEquals(listOf(OutfitActionResult.NotConnected), offlineResult.outfitFailures)
            assertTrue(sim.receivedPackets.none { it.first == Msg.RezObject })
        } finally {
            try {
                session.logout()
            } catch (_: Throwable) {
            }
            scope.cancel()
            sim.close()
        }
    }
}
