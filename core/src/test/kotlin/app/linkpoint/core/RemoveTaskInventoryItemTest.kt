package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ScriptRunStatus
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class RemoveTaskInventoryItemTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val noHttp: Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun removeTaskInventoryItemRejectsMissingMismatchedOrNullObjectIdentityWithoutMutatingState() = runBlocking {
        FakeSim().use { sim ->
            val scheduler = TestCoroutineScheduler()
            val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
            val session = createTestViewerSession(http = noHttp, scope = scope)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 97,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "",
                    firstName = "Delete",
                    lastName = "Identity",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    inventorySkeleton = emptyList(),
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val _ = session.region.awaitState(what = "region connected") { it != null }

                val localId = 7101L
                val missingLocalId = 7102L
                val expectedObjectId = UUID.randomUUID()
                val reusedObjectId = UUID.randomUUID()
                val itemId = UUID.randomUUID()
                val scriptItem = TaskInventoryItem(
                    itemId = itemId,
                    parentId = expectedObjectId,
                    assetId = UUID.randomUUID(),
                    name = "DoorScript",
                    description = "",
                    assetType = 10,
                    invType = 10,
                    ownerId = sim.agent,
                    creatorId = sim.agent,
                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                    baseMask = ObjectPermissionsLogic.PERM_ALL,
                )
                val runStatus = ScriptRunStatus(
                    objectId = expectedObjectId,
                    itemId = itemId,
                    running = true,
                    mono = true,
                )
                val _ = session.taskInventoriesBacking.put(expectedObjectId, listOf(scriptItem))
                session._taskInventories.value = session.taskInventoriesBacking.toMap()
                session.putTaskInventoryState(expectedObjectId, TaskInventoryLoadState.Loaded(listOf(scriptItem)))
                synchronized(session.scriptRunningStatesLock) {
                    val _ = session.scriptRunningStatesBacking.put(expectedObjectId to itemId, runStatus)
                    session._scriptRunningStates.value = session.scriptRunningStatesBacking.toMap()
                }

                // 1. Missing scene object (unloaded/evicted localId) throws and leaves local state intact.
                sim.packets.clear()
                val missingErr = assertThrows(IllegalArgumentException::class.java) {
                    session.removeTaskInventoryItem(missingLocalId, expectedObjectId, itemId)
                }
                assertTrue(
                    "Expected refresh message for missing prim, got: ${missingErr.message}",
                    !missingErr.message.isNullOrBlank(),
                )

                // 2. Reused localId now belonging to a different prim UUID throws and leaves local state intact.
                session.scene.putForTest(
                    SimObject(localId = localId, fullId = reusedObjectId, ownerId = sim.agent),
                )
                val mismatchErr = assertThrows(IllegalArgumentException::class.java) {
                    session.removeTaskInventoryItem(localId, expectedObjectId, itemId)
                }
                assertTrue(
                    "Expected refresh message for mismatched prim, got: ${mismatchErr.message}",
                    !mismatchErr.message.isNullOrBlank(),
                )

                // 3. NULL_UUID objectId throws even if a scene object somehow has NULL_UUID.
                session.scene.putForTest(
                    SimObject(localId = localId, fullId = Messages.NULL_UUID, ownerId = sim.agent),
                )
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    session.removeTaskInventoryItem(localId, Messages.NULL_UUID, itemId)
                }

                scheduler.advanceTimeBy(TASK_INVENTORY_REFRESH_DELAY_MS + 100L)
                scheduler.runCurrent()
                assertTrue(
                    "Rejected deletes must send zero RemoveTaskInventory or RequestTaskInventory packets",
                    sim.packets.none { it.first == Msg.RemoveTaskInventory || it.first == Msg.RequestTaskInventory },
                )
                assertEquals(listOf(scriptItem), session.taskInventories.value[expectedObjectId])
                assertEquals(
                    TaskInventoryLoadState.Loaded(listOf(scriptItem)),
                    session.taskInventoryStates.value[expectedObjectId],
                )
                assertEquals(runStatus, session.scriptRunningStates.value[expectedObjectId to itemId])

                // 4. Matching scene identity sends RemoveTaskInventory and optimistically updates local state.
                session.scene.putForTest(
                    SimObject(localId = localId, fullId = expectedObjectId, ownerId = sim.agent),
                )
                session.removeTaskInventoryItem(localId, expectedObjectId, itemId)
                val _ = sim.awaitPacket(Msg.RemoveTaskInventory)
                assertEquals(1, sim.packets.count { it.first == Msg.RemoveTaskInventory })
                assertEquals(emptyList<TaskInventoryItem>(), session.taskInventories.value[expectedObjectId])
                assertEquals(
                    TaskInventoryLoadState.Loaded(emptyList()),
                    session.taskInventoryStates.value[expectedObjectId],
                )
                assertEquals(null, session.scriptRunningStates.value[expectedObjectId to itemId])
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
