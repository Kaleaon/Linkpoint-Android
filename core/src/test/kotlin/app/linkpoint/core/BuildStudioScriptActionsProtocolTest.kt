package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.lsl.LslPreprocessorConfig
import app.linkpoint.core.lsl.LslUnprocessedBlockCodec
import app.linkpoint.core.model.BulkScriptRecompileItemState
import app.linkpoint.core.model.BulkScriptRecompileProgress
import app.linkpoint.core.model.BulkScriptRecompileSkipReason
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class BuildStudioScriptActionsProtocolTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class ScriptTaskFakeSim(
        private val taskId: UUID,
        private val taskInventoryText: String,
        private val scriptRunningByItem: Map<UUID, Pair<Boolean, Boolean>> = emptyMap(),
        val agentId: UUID = UUID.randomUUID(),
        private val onTransferRequest: ((ScriptTaskFakeSim, UUID, Int, Int, ByteArray) -> Unit)? = null,
    ) : Closeable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 50 }
        val getScriptRunningCalls = CopyOnWriteArrayList<Pair<UUID, UUID>>()
        val setScriptRunningCalls = CopyOnWriteArrayList<Triple<UUID, UUID, Boolean>>()
        val resetScriptCalls = CopyOnWriteArrayList<Pair<UUID, UUID>>()
        val activityVersion = MutableStateFlow(0)

        @Volatile
        private var running = true

        @Volatile
        private var client: SocketAddress? = null
        private var seq = 0

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                client = dp.socketAddress
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter().uuid(agentId).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 30f).vec3(1f, 0f, 0f)
                                    .u64((1000L * 256L shl 32) or (1001L * 256L)).u32(0).u16(0).toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                        send(
                            Outgoing(
                                Msg.RegionHandshake,
                                WireWriter().u32(0).u8(13).str1("ScriptSandbox").uuid(UUID.randomUUID())
                                    .bool(false).f32(20f).f32(1f).uuid(UUID.randomUUID())
                                    .also { w ->
                                        repeat(4) { w.uuid(UUID(0, 0)) }
                                        repeat(4) { w.uuid(UUID(9, it.toLong())) }
                                        repeat(4) { w.f32(10f + it) }
                                        repeat(4) { w.f32(40f) }
                                    }.toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.RequestTaskInventory -> {
                        send(
                            Outgoing(
                                Msg.ReplyTaskInventory,
                                WireWriter().uuid(taskId).s16(1).str1("inv_$taskId.txt").toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.RequestXfer -> {
                        val r = WireReader(p.body)
                        val xferId = r.u64()
                        val rawBytes = taskInventoryText.toByteArray(Charsets.UTF_8)
                        val payload = WireWriter().s32(rawBytes.size).toByteArray() + rawBytes
                        val chunkSize = 900
                        val totalChunks = ((payload.size + chunkSize - 1) / chunkSize).coerceAtLeast(1)
                        for (idx in 0 until totalChunks) {
                            val start = idx * chunkSize
                            val end = minOf(payload.size, start + chunkSize)
                            val chunk = payload.copyOfRange(start, end)
                            val isLast = idx == totalChunks - 1
                            val packetField = if (isLast) (idx.toLong() or 0x8000_0000L) else idx.toLong()
                            send(
                                Outgoing(
                                    Msg.SendXferPacket,
                                    WireWriter().u64(xferId).u32(packetField).bin2(chunk).toByteArray(),
                                    true,
                                ),
                            )
                        }
                    }

                    Msg.GetScriptRunning -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val objId = r.uuid()
                        val itemId = r.uuid()
                        getScriptRunningCalls += (objId to itemId)
                        scriptRunningByItem[itemId]?.let { (isRunning, isMono) ->
                            send(
                                Outgoing(
                                    Msg.ScriptRunningReply,
                                    WireWriter().uuid(objId).uuid(itemId).bool(isRunning).bool(isMono).toByteArray(),
                                    true,
                                ),
                            )
                        }
                        activityVersion.value++
                    }

                    Msg.SetScriptRunning -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val objId = r.uuid()
                        val itemId = r.uuid()
                        val isRunning = r.bool()
                        setScriptRunningCalls += Triple(objId, itemId, isRunning)
                        activityVersion.value++
                    }

                    Msg.ScriptReset -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val objId = r.uuid()
                        val itemId = r.uuid()
                        resetScriptCalls += (objId to itemId)
                        activityVersion.value++
                    }

                    Msg.TransferRequest -> {
                        val r = WireReader(p.body)
                        val transferId = r.uuid()
                        val channelType = r.s32()
                        val sourceType = r.s32()
                        val _ = r.f32() // priority
                        val params = r.bin2()
                        onTransferRequest?.invoke(this, transferId, channelType, sourceType, params)
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agentId).uuid(UUID.randomUUID()).u8(0).toByteArray(),
                                true,
                            ),
                        )
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        @Synchronized
        fun send(out: Outgoing, zero: Boolean = false) {
            val dest = client ?: return
            val flags = if (out.reliable) PacketFlags.RELIABLE else 0
            val s = ++seq
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, out.id, out.body)
            } else {
                PacketCodec.encode(s, flags, out.id, out.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, dest))
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(1000)
        }
    }

    private fun loginResult(sim: ScriptTaskFakeSim, seedCapability: String = "") = LoginResult(
        agentId = sim.agentId.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 142,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCapability,
        firstName = "Script",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildTaskInventoryText(
        taskId: UUID,
        ownerId: UUID,
        entries: List<Triple<UUID, String, Boolean>>,
    ): String = buildString {
        appendLine("inv_object\t0")
        appendLine("{")
        appendLine("\tobj_id\t$taskId")
        appendLine("}")
        for ((itemId, name, isScript) in entries) {
            appendLine("inv_item\t0")
            appendLine("{")
            appendLine("\titem_id\t$itemId")
            appendLine("\tparent_id\t$taskId")
            appendLine("\tpermissions 0")
            appendLine("\t{")
            appendLine("\t\tbase_mask\t7fffffff")
            appendLine("\t\towner_mask\t7fffffff")
            appendLine("\t\tcreator_id\t$ownerId")
            appendLine("\t\towner_id\t$ownerId")
            appendLine("\t}")
            appendLine("\tasset_id\t${UUID.randomUUID()}")
            appendLine("\ttype\t${if (isScript) "lsltext" else "notecard"}")
            appendLine("\tinv_type\t${if (isScript) "lsl" else "notecard"}")
            appendLine("\tflags\t00000000")
            appendLine("\tname\t$name|")
            appendLine("\tdesc\tTest item|")
            appendLine("\tcreation_date\t1700000000")
            appendLine("}")
        }
    }

    @Test
    fun loadingTaskInventoryAutomaticallyQueriesScriptRunningStatesAndUpdatesStateFlow() = runBlocking {
        val taskId = UUID.randomUUID()
        val scriptA = UUID.randomUUID()
        val scriptB = UUID.randomUUID()
        val notecard = UUID.randomUUID()
        val raw = buildTaskInventoryText(
            taskId = taskId,
            ownerId = UUID.randomUUID(),
            entries = listOf(
                Triple(scriptA, "Main Controller", true),
                Triple(scriptB, "Backup Timer", true),
                Triple(notecard, "Readme", false),
            ),
        )
        val replies = mapOf(
            scriptA to (true to true),
            scriptB to (false to true),
        )
        ScriptTaskFakeSim(taskId, raw, replies).use { sim ->
            val sc = liveIoTestScope()
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim))
                session.requestTaskInventory(localId = 77L)

                val loaded = session.taskInventoryStates.awaitStateValue(what = "loaded task inventory") { states ->
                    states[taskId] as? TaskInventoryLoadState.Loaded
                }
                assertEquals(3, loaded.items.size)

                val runningStates = session.scriptRunningStates.awaitStateValue(what = "both script running states") { map ->
                    if ((taskId to scriptA) in map && (taskId to scriptB) in map) map else null
                }
                assertEquals(true, runningStates[taskId to scriptA]?.running)
                assertEquals(false, runningStates[taskId to scriptB]?.running)

                val queriedIds = sim.getScriptRunningCalls.map { it.second }.toSet()
                assertEquals(setOf(scriptA, scriptB), queriedIds)
                assertFalse("Notecards must not be queried with GetScriptRunning", notecard in queriedIds)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun singleBatchScriptRunningQueryCompletesWithoutUncaughtExceptionsOrJobLeak() = runBlocking {
        val taskId = UUID.randomUUID()
        val scriptId = UUID.randomUUID()
        val raw = buildTaskInventoryText(
            taskId = taskId,
            ownerId = UUID.randomUUID(),
            entries = listOf(Triple(scriptId, "SingleScript", true)),
        )
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val handler = CoroutineExceptionHandler { _, throwable -> uncaught += throwable }

        ScriptTaskFakeSim(taskId, raw, mapOf(scriptId to (true to true))).use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + handler)
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, sc).apply {
                scriptRunningQueryBatchDelayMs = 0L
            }
            try {
                session.connect(loginResult(sim))
                session.requestTaskInventory(localId = 89L)

                val states = session.scriptRunningStates.awaitStateValue(what = "single script running reply") { map ->
                    if ((taskId to scriptId) in map) map else null
                }
                assertTrue(states[taskId to scriptId]?.running == true)
                assertTrue("Expected no uncaught coroutine exceptions, got: $uncaught", uncaught.isEmpty())
                assertEquals(0, session.activeScriptRunningQueryCountForTest())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun scheduleScriptRunningQueriesExitsEarlyWithoutUncaughtExceptionsOrJobLeakWhenCircuitNullOrDisconnected() = runBlocking {
        val scheduleMethod = ViewerSession::class.java.getDeclaredMethod(
            "scheduleScriptRunningQueries",
            UUID::class.java,
            List::class.java,
        ).apply { isAccessible = true }
        val taskId = UUID.randomUUID()
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = taskId,
            assetId = UUID.randomUUID(),
            name = "EarlyExitScript",
            description = "",
            assetType = 10,
            invType = 10,
        )

        for (dispatcher in listOf(Dispatchers.Unconfined, Dispatchers.Default)) {
            val uncaught = CopyOnWriteArrayList<Throwable>()
            val handler = CoroutineExceptionHandler { _, throwable -> uncaught += throwable }
            val sc = CoroutineScope(SupervisorJob() + dispatcher + handler)
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, sc).apply {
                scriptRunningQueryBatchDelayMs = 0L
            }
            try {
                session._state.value = ConnectionState.CONNECTED
                session.circuit = null
                val beforeNullCircuit = sc.coroutineContext[Job]?.children?.toSet().orEmpty()
                val _ = scheduleMethod.invoke(session, taskId, listOf(scriptItem))
                val nullCircuitJobs = sc.coroutineContext[Job]?.children?.filter { it !in beforeNullCircuit }?.toList().orEmpty()

                withTimeout(5_000) {
                    nullCircuitJobs.forEach { it.join() }
                }
                assertTrue("Expected no uncaught coroutine exceptions for $dispatcher, got: $uncaught", uncaught.isEmpty())
                assertEquals(0, session.activeScriptRunningQueryCountForTest())

                session._state.value = ConnectionState.DISCONNECTED
                val beforeDisconnected = sc.coroutineContext[Job]?.children?.toSet().orEmpty()
                val _ = scheduleMethod.invoke(session, taskId, listOf(scriptItem))
                val disconnectedJobs = sc.coroutineContext[Job]?.children?.filter { it !in beforeDisconnected }?.toList().orEmpty()

                withTimeout(5_000) {
                    disconnectedJobs.forEach { it.join() }
                }
                assertTrue("Expected no launched jobs when disconnected for $dispatcher", disconnectedJobs.isEmpty())
                assertTrue("Expected no uncaught coroutine exceptions when disconnected for $dispatcher, got: $uncaught", uncaught.isEmpty())
                assertEquals(0, session.activeScriptRunningQueryCountForTest())
            } finally {
                sc.cancel()
            }
        }
    }

    @Test
    fun automaticScriptRunningQueriesAreBoundedAndPacedForLargeScriptObjects() = runBlocking {
        val taskId = UUID.randomUUID()
        val scripts = (1..10).map { idx -> Triple(UUID.randomUUID(), "Script $idx", true) }
        val raw = buildTaskInventoryText(taskId = taskId, ownerId = UUID.randomUUID(), entries = scripts)
        val replies = scripts.associate { (id, _, _) -> id to (true to true) }

        ScriptTaskFakeSim(taskId, raw, replies).use { sim ->
            val sc = liveIoTestScope()
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, sc).apply {
                maxAutoScriptRunningQueries = 5
                scriptRunningQueryBatchSize = 2
                scriptRunningQueryBatchDelayMs = 5L
            }
            try {
                session.connect(loginResult(sim))
                session.requestTaskInventory(localId = 88L)

                val loaded = session.taskInventoryStates.awaitStateValue(what = "loaded 10-script inventory") { states ->
                    states[taskId] as? TaskInventoryLoadState.Loaded
                }
                assertEquals(10, loaded.items.size)

                val states = session.scriptRunningStates.awaitStateValue(what = "bounded 5 script running replies") { map ->
                    val count = map.keys.count { it.first == taskId }
                    if (count >= 5) map else null
                }
                assertEquals(5, states.keys.count { it.first == taskId })
                assertEquals(5, sim.getScriptRunningCalls.size)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkResetAndSetScriptRunningEmitExpectedUdpPacketsAndUpdateState() = runBlocking {
        val taskId = UUID.randomUUID()
        val scriptA = UUID.randomUUID()
        val scriptB = UUID.randomUUID()
        val raw = buildTaskInventoryText(
            taskId = taskId,
            ownerId = UUID.randomUUID(),
            entries = listOf(
                Triple(scriptA, "Alpha", true),
                Triple(scriptB, "Beta", true),
            ),
        )
        ScriptTaskFakeSim(taskId, raw).use { sim ->
            val sc = liveIoTestScope()
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim))

                session.setScriptRunning(taskId, scriptA, running = true)
                session.setScriptRunning(taskId, scriptB, running = false)
                session.resetScript(taskId, scriptA)
                session.resetScript(taskId, scriptB)

                val setCalls = sim.activityVersion.awaitStateValue(what = "2 SetScriptRunning packets") {
                    sim.setScriptRunningCalls.takeIf { it.size >= 2 }?.toList()
                }
                val resetCalls = sim.activityVersion.awaitStateValue(what = "2 ScriptReset packets") {
                    sim.resetScriptCalls.takeIf { it.size >= 2 }?.toList()
                }

                assertEquals(
                    listOf(
                        Triple(taskId, scriptA, true),
                        Triple(taskId, scriptB, false),
                    ),
                    setCalls,
                )
                assertEquals(
                    listOf(taskId to scriptA, taskId to scriptB),
                    resetCalls,
                )
                val statusA = session.scriptRunningStates.value[taskId to scriptA]
                val statusB = session.scriptRunningStates.value[taskId to scriptB]
                assertNotNull(statusA)
                assertNotNull(statusB)
                assertTrue(statusA!!.running)
                assertFalse(statusB!!.running)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    private fun buildObjectPropertiesBody(
        objectId: UUID,
        ownerId: UUID,
        ownerMask: Long,
        groupId: UUID = Messages.NULL_UUID,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
        name: String = "Test Prim",
    ): ByteArray = WireWriter()
        .u8(1)
        .uuid(objectId)
        .uuid(ownerId) // creator
        .uuid(ownerId) // owner
        .uuid(groupId) // group
        .u64(0L) // creation date
        .u32(ownerMask) // baseMask
        .u32(ownerMask) // ownerMask
        .u32(groupMask) // groupMask
        .u32(everyoneMask) // everyoneMask
        .u32(0L) // nextOwnerMask
        .s32(0) // ownershipCost
        .u8(0) // saleType
        .s32(0) // salePrice
        .u8(0)
        .u8(0)
        .u8(0)
        .u32(0L) // category
        .s16(0) // inventorySerial
        .uuid(Messages.NULL_UUID)
        .uuid(Messages.NULL_UUID)
        .uuid(Messages.NULL_UUID)
        .uuid(Messages.NULL_UUID) // lastOwnerId
        .str1(name)
        .str1("")
        .str1("")
        .str1("")
        .bin1(ByteArray(0))
        .toByteArray()

    @Test
    fun nonModifiablePrimRejectsScriptControlAndSaveWithoutPacketsOrStateMutation() = runBlocking {
        val taskId = UUID.randomUUID()
        val scriptId = UUID.randomUUID()
        val otherOwnerId = UUID.randomUUID()
        val raw = buildTaskInventoryText(
            taskId = taskId,
            ownerId = otherOwnerId,
            entries = listOf(Triple(scriptId, "Foreign Script", true)),
        )
        val httpCalls = AtomicInteger(0)
        ScriptTaskFakeSim(taskId, raw).use { sim ->
            val sc = liveIoTestScope()
            val http = FakeHttp { _, _ ->
                httpCalls.incrementAndGet()
                HttpResponse(200, ByteArray(0))
            }
            val session = createTestViewerSession(http, sc)
            val errorNoticesDeferred = sc.async(start = CoroutineStart.UNDISPATCHED) {
                session.notices.filterIsInstance<ViewerNotice.Error>().take(3).toList()
            }
            try {
                session.connect(loginResult(sim))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = otherOwnerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            name = "Foreign Prim",
                        ),
                        true,
                    ),
                )
                val _ = session.objectProperties.awaitStateValue(what = "foreign object properties") { map ->
                    map[taskId]?.takeIf { it.ownerId == otherOwnerId }
                }

                val _ = assertThrows(IllegalArgumentException::class.java) {
                    session.setScriptRunning(taskId, scriptId, running = true)
                }
                val _ = assertThrows(IllegalArgumentException::class.java) {
                    session.resetScript(taskId, scriptId)
                }
                val saveErr = runCatching {
                    session.saveTaskScript(taskId, scriptId, "default { state_entry() {} }")
                }.exceptionOrNull()
                assertTrue("Expected IllegalArgumentException from saveTaskScript", saveErr is IllegalArgumentException)

                assertEquals(0, sim.setScriptRunningCalls.size)
                assertEquals(0, sim.resetScriptCalls.size)
                assertEquals(0, httpCalls.get())
                assertTrue(
                    "Unauthorized setScriptRunning must not mutate scriptRunningStates",
                    session.scriptRunningStates.value.isEmpty(),
                )
                val errorNotices = withTimeout(2_000L) { errorNoticesDeferred.await() }
                assertEquals(
                    "Expected ViewerNotice.Error emissions for all 3 rejected script actions",
                    3,
                    errorNotices.size,
                )
            } finally {
                errorNoticesDeferred.cancel()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun ownedModifiablePrimWithNoModifyScriptAllowsControlButRejectsSaveTaskScript() = runBlocking {
        val taskId = UUID.randomUUID()
        val scriptId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val httpCalls = AtomicInteger(0)
        val raw = buildString {
            appendLine("inv_object\t0")
            appendLine("{")
            appendLine("\tobj_id\t$taskId")
            appendLine("}")
            appendLine("inv_item\t0")
            appendLine("{")
            appendLine("\titem_id\t$scriptId")
            appendLine("\tparent_id\t$taskId")
            appendLine("\tpermissions 0")
            appendLine("\t{")
            appendLine("\t\tbase_mask\t00008000")
            appendLine("\t\towner_mask\t00008000")
            appendLine("\t\towner_id\t$ownerId")
            appendLine("\t}")
            appendLine("\tasset_id\t${UUID.randomUUID()}")
            appendLine("\ttype\tlsltext")
            appendLine("\tinv_type\tlsl")
            appendLine("\tname\tCommercial NoMod Script|")
            appendLine("}")
        }
        ScriptTaskFakeSim(taskId, raw, agentId = ownerId).use { ownedSim ->
            val sc = liveIoTestScope()
            val http = FakeHttp { _, _ ->
                httpCalls.incrementAndGet()
                HttpResponse(200, ByteArray(0))
            }
            val session = createTestViewerSession(http, sc)
            val errorNoticeDeferred = sc.async(start = CoroutineStart.UNDISPATCHED) {
                session.notices.filterIsInstance<ViewerNotice.Error>().first()
            }
            try {
                session.connect(loginResult(ownedSim))
                ownedSim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            name = "Owned Prim",
                        ),
                        true,
                    ),
                )
                val _ = session.objectProperties.awaitStateValue(what = "owned prim properties") { map ->
                    map[taskId]?.takeIf { it.ownerId == ownerId }
                }
                session.requestTaskInventory(localId = 91L)
                val _ = session.taskInventoryStates.awaitStateValue(what = "loaded no-mod script") { states ->
                    states[taskId] as? TaskInventoryLoadState.Loaded
                }

                // Execution controls succeed because the prim is modifiable.
                session.setScriptRunning(taskId, scriptId, running = false)
                session.resetScript(taskId, scriptId)
                val _ = ownedSim.activityVersion.awaitStateValue(what = "control packets sent") {
                    if (ownedSim.setScriptRunningCalls.isNotEmpty() && ownedSim.resetScriptCalls.isNotEmpty()) true else null
                }

                // Saving source is rejected because the script item itself lacks PERM_MODIFY.
                val saveErr = runCatching {
                    session.saveTaskScript(taskId, scriptId, "default { state_entry() {} }")
                }.exceptionOrNull()
                assertTrue("Expected IllegalArgumentException from saveTaskScript", saveErr is IllegalArgumentException)
                assertEquals(0, httpCalls.get())
                val errorNotice = withTimeout(2_000L) { errorNoticeDeferred.await() }
                assertTrue(errorNotice.text.isNotBlank())
            } finally {
                errorNoticeDeferred.cancel()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun setScriptRunningReconcilesAuthoritativeStateViaFollowUpQuery() = runBlocking {
        val taskId = UUID.randomUUID()
        val scriptId = UUID.randomUUID()
        val raw = buildTaskInventoryText(
            taskId = taskId,
            ownerId = UUID.randomUUID(),
            entries = listOf(Triple(scriptId, "Authoritative Script", true)),
        )
        // Simulator authoritatively reports running = false even after client asks for running = true.
        val replies = mapOf(scriptId to (false to true))
        ScriptTaskFakeSim(taskId, raw, replies).use { sim ->
            val sc = liveIoTestScope()
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim))
                session.setScriptRunning(taskId, scriptId, running = true)

                val _ = sim.activityVersion.awaitStateValue(what = "follow-up GetScriptRunning query") {
                    sim.getScriptRunningCalls.firstOrNull { it == (taskId to scriptId) }
                }
                val reconciled = session.scriptRunningStates.awaitStateValue(what = "reconciled running=false state") { map ->
                    map[taskId to scriptId]?.takeIf { !it.running }
                }
                assertFalse(reconciled.running)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun recompileTaskScriptsHandlesMixedPermissionsPreservesRunningStateAndSkipsReadOnly() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val scriptRunning = UUID.randomUUID()
        val scriptStopped = UUID.randomUUID()
        val scriptReadOnly = UUID.randomUUID()
        val assetRunning = UUID.randomUUID()
        val assetStopped = UUID.randomUUID()
        val assetReadOnly = UUID.randomUUID()

        val scripts = listOf(
            TaskInventoryItem(
                itemId = scriptRunning,
                parentId = taskId,
                assetId = assetRunning,
                name = "MainController.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = scriptReadOnly,
                parentId = taskId,
                assetId = assetReadOnly,
                name = "ProtectedCore.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = 0x00008000L, // no modify
            ),
            TaskInventoryItem(
                itemId = scriptStopped,
                parentId = taskId,
                assetId = assetStopped,
                name = "BackupTimer.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )
        val raw = buildTaskInventoryText(taskId, ownerId, emptyList())
        val replies = mapOf(
            scriptRunning to (true to true),
            scriptStopped to (false to true),
        )
        val updateRequests = CopyOnWriteArrayList<Triple<UUID, String, Int>>()
        val seedUrl = "https://sim.example.test/seed"
        val viewerAssetUrl = "https://sim.example.test/cap/asset"
        val updateScriptUrl = "https://sim.example.test/cap/update-script"

        ScriptTaskFakeSim(taskId, raw, replies, agentId = ownerId).use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val http = FakeHttp { reqUrl, reqBody ->
                when {
                    reqUrl == seedUrl -> {
                        val body = Llsd.toXml(
                            mapOf(
                                "ViewerAsset" to viewerAssetUrl,
                                "UpdateScriptTask" to updateScriptUrl,
                            ),
                        ).toByteArray(Charsets.UTF_8)
                        HttpResponse(200, body)
                    }

                    reqUrl.startsWith(viewerAssetUrl) -> {
                        val source = "default { state_entry() { llOwnerSay(\"ok\"); } }"
                        HttpResponse(200, source.toByteArray(Charsets.UTF_8))
                    }

                    reqUrl == updateScriptUrl -> {
                        val parsed = Llsd.parseXml(reqBody).asLlsdMap()!!
                        val itemId = parsed["item_id"] as UUID
                        val target = parsed["target"].toString()
                        val isRunning = (parsed["is_script_running"] as Number).toInt()
                        updateRequests += Triple(itemId, target, isRunning)
                        val body = Llsd.toXml(
                            mapOf("uploader" to "https://sim.example.test/upload/$itemId"),
                        ).toByteArray(Charsets.UTF_8)
                        HttpResponse(200, body)
                    }

                    reqUrl.startsWith("https://sim.example.test/upload/") -> {
                        val body = Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "new_asset" to UUID.randomUUID(),
                            ),
                        ).toByteArray(Charsets.UTF_8)
                        HttpResponse(200, body)
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            name = "Workshop Console",
                        ),
                        true,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "script capabilities") { caps ->
                    if ("ViewerAsset" in caps && "UpdateScriptTask" in caps) caps else null
                }
                val _ = session.objectProperties.awaitStateValue(what = "workshop properties") { it[taskId] }
                session.queryScriptRunning(taskId, scriptRunning)
                session.queryScriptRunning(taskId, scriptStopped)
                val _ = session.scriptRunningStates.awaitStateValue(what = "initial running states") { map ->
                    if ((taskId to scriptRunning) in map && (taskId to scriptStopped) in map) map else null
                }

                val progressSnapshots = mutableListOf<BulkScriptRecompileProgress>()
                val finalProgress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = scripts,
                    target = ScriptTarget.MONO,
                    onProgress = { progressSnapshots += it },
                )

                assertFalse(finalProgress.cancelled)
                assertEquals(3, finalProgress.totalCount)
                assertEquals(3, finalProgress.completedCount)
                assertEquals(2, finalProgress.compiledCount)
                assertEquals(1, finalProgress.skippedCount)
                assertEquals(0, finalProgress.failedCount)
                assertEquals(BulkScriptRecompileItemState.COMPILED, finalProgress.results[0].state)
                assertEquals(BulkScriptRecompileItemState.SKIPPED, finalProgress.results[1].state)
                assertEquals(BulkScriptRecompileSkipReason.NO_MODIFY_PERMISSION, finalProgress.results[1].skipReason)
                assertEquals(BulkScriptRecompileItemState.COMPILED, finalProgress.results[2].state)
                assertEquals(2, updateRequests.size)
                assertEquals(
                    setOf(
                        Triple(scriptRunning, "mono", 1),
                        Triple(scriptStopped, "mono", 0),
                    ),
                    updateRequests.toSet(),
                )
                assertTrue("Expected multiple progress emissions", progressSnapshots.size >= 4)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun recompileTaskScriptsFallsBackToUdpTransferForMaskedAssetsAndSkipsInsufficientPermissions() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val okScriptId = UUID.randomUUID()
        val deniedScriptId = UUID.randomUUID()
        val scripts = listOf(
            TaskInventoryItem(
                itemId = deniedScriptId,
                parentId = taskId,
                assetId = Messages.NULL_UUID,
                name = "DeniedTransfer.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = okScriptId,
                parentId = taskId,
                assetId = null,
                name = "MaskedSource.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )
        val raw = buildTaskInventoryText(taskId, ownerId, emptyList())
        val seedUrl = "https://sim.example.test/seed"
        val updateScriptUrl = "https://sim.example.test/cap/update-script"
        val uploadedSources = CopyOnWriteArrayList<Pair<String, String>>()
        val lslSource = "default { state_entry() { llSay(0, \"udp\"); } }"

        ScriptTaskFakeSim(
            taskId = taskId,
            taskInventoryText = raw,
            agentId = ownerId,
            onTransferRequest = { sim, transferId, channelType, _, params ->
                val pr = WireReader(params)
                val _ = pr.uuid() // agentId
                val _ = pr.uuid() // sessionId
                val _ = pr.uuid() // ownerId
                val _ = pr.uuid() // taskId
                val reqItem = pr.uuid()
                if (reqItem == deniedScriptId) {
                    sim.send(
                        Messages.transferInfo(
                            transferId = transferId,
                            channelType = channelType,
                            status = Messages.TRANSFER_STATUS_INSUFFICIENT_PERMISSIONS,
                            size = 0,
                        ),
                        zero = true,
                    )
                } else {
                    val bytes = lslSource.toByteArray(Charsets.UTF_8)
                    sim.send(
                        Messages.transferInfo(
                            transferId = transferId,
                            channelType = channelType,
                            status = Messages.TRANSFER_STATUS_OK,
                            size = bytes.size,
                        ),
                        zero = true,
                    )
                    sim.send(
                        Messages.transferPacket(
                            transferId = transferId,
                            channelType = channelType,
                            packet = 0,
                            status = Messages.TRANSFER_STATUS_DONE,
                            data = bytes,
                        ),
                    )
                }
            },
        ).use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val http = FakeHttp { reqUrl, reqBody ->
                when {
                    reqUrl == seedUrl -> {
                        HttpResponse(200, Llsd.toXml(mapOf("UpdateScriptTask" to updateScriptUrl)).toByteArray(Charsets.UTF_8))
                    }

                    reqUrl == updateScriptUrl -> {
                        val parsed = Llsd.parseXml(reqBody).asLlsdMap()!!
                        val target = parsed["target"].toString()
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to "https://sim.example.test/upload/$target")).toByteArray(Charsets.UTF_8),
                        )
                    }

                    reqUrl.startsWith("https://sim.example.test/upload/") -> {
                        val target = reqUrl.substringAfterLast('/')
                        uploadedSources += (target to reqBody)
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "compiled" to true, "new_asset" to UUID.randomUUID())).toByteArray(Charsets.UTF_8),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        ),
                        true,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "update script capability") { caps ->
                    if ("UpdateScriptTask" in caps) caps else null
                }
                val _ = session.objectProperties.awaitStateValue(what = "prim properties") { it[taskId] }

                val finalProgress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = scripts,
                    target = ScriptTarget.LSL2,
                )

                assertEquals(1, finalProgress.skippedCount)
                assertEquals(1, finalProgress.compiledCount)
                assertEquals(0, finalProgress.failedCount)
                assertEquals(BulkScriptRecompileSkipReason.INSUFFICIENT_PERMISSIONS, finalProgress.results[0].skipReason)
                assertEquals(BulkScriptRecompileItemState.COMPILED, finalProgress.results[1].state)
                assertEquals(listOf("lsl2" to lslSource), uploadedSources.toList())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun recompileTaskScriptsReportsCompilerErrorsAndSkipsLanguageMismatches() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val brokenId = UUID.randomUUID()
        val sluaId = UUID.randomUUID()
        val goodId = UUID.randomUUID()
        val brokenAsset = UUID.randomUUID()
        val sluaAsset = UUID.randomUUID()
        val goodAsset = UUID.randomUUID()

        val scripts = listOf(
            TaskInventoryItem(
                itemId = brokenId,
                parentId = taskId,
                assetId = brokenAsset,
                name = "DoorHinge.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = sluaId,
                parentId = taskId,
                assetId = sluaAsset,
                name = "LuauHelper.luau",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = goodId,
                parentId = taskId,
                assetId = goodAsset,
                name = "ValidScript.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )
        val raw = buildTaskInventoryText(taskId, ownerId, emptyList())
        val seedUrl = "https://sim.example.test/seed"
        val viewerAssetUrl = "https://sim.example.test/cap/asset"
        val updateScriptUrl = "https://sim.example.test/cap/update-script"

        ScriptTaskFakeSim(taskId, raw, agentId = ownerId).use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val http = FakeHttp { reqUrl, reqBody ->
                when {
                    reqUrl == seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "ViewerAsset" to viewerAssetUrl,
                                "UpdateScriptTask" to updateScriptUrl,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    reqUrl.contains(brokenAsset.toString()) -> HttpResponse(
                        200,
                        "default { state_entry() { llSetLinkAlpha( } }".toByteArray(Charsets.UTF_8),
                    )

                    reqUrl.contains(sluaAsset.toString()) -> HttpResponse(
                        200,
                        "local function greet()\n    ll.OwnerSay(\"hi\")\nend\n".toByteArray(Charsets.UTF_8),
                    )

                    reqUrl.contains(goodAsset.toString()) -> HttpResponse(
                        200,
                        "default { state_entry() { llOwnerSay(\"good\"); } }".toByteArray(Charsets.UTF_8),
                    )

                    reqUrl == updateScriptUrl -> {
                        val parsed = Llsd.parseXml(reqBody).asLlsdMap()!!
                        val itemId = parsed["item_id"] as UUID
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to "https://sim.example.test/upload/$itemId")).toByteArray(Charsets.UTF_8),
                        )
                    }

                    reqUrl == "https://sim.example.test/upload/$brokenId" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to false,
                                "errors" to listOf("Line 42: Syntax error near 'llSetLinkAlpha'"),
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    reqUrl == "https://sim.example.test/upload/$goodId" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "new_asset" to UUID.randomUUID(),
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        ),
                        true,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "script capabilities") { caps ->
                    if ("ViewerAsset" in caps && "UpdateScriptTask" in caps) caps else null
                }
                val _ = session.objectProperties.awaitStateValue(what = "prim properties") { it[taskId] }

                val finalProgress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = scripts,
                    target = ScriptTarget.MONO,
                )

                assertEquals(1, finalProgress.failedCount)
                assertEquals(1, finalProgress.skippedCount)
                assertEquals(1, finalProgress.compiledCount)
                assertEquals(BulkScriptRecompileItemState.FAILED, finalProgress.results[0].state)
                assertEquals(listOf("Line 42: Syntax error near 'llSetLinkAlpha'"), finalProgress.results[0].errors)
                assertEquals(BulkScriptRecompileItemState.SKIPPED, finalProgress.results[1].state)
                assertEquals(BulkScriptRecompileSkipReason.LANGUAGE_MISMATCH, finalProgress.results[1].skipReason)
                assertEquals(BulkScriptRecompileItemState.COMPILED, finalProgress.results[2].state)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun recompileTaskScriptsMidQueueCancellationReportsCompiledCount() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val s1 = UUID.randomUUID()
        val s2 = UUID.randomUUID()
        val s3 = UUID.randomUUID()
        val a1 = UUID.randomUUID()
        val a2 = UUID.randomUUID()
        val a3 = UUID.randomUUID()
        val scripts = listOf(
            TaskInventoryItem(s1, taskId, a1, "First.lsl", "", 10, 10, ownerId = ownerId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
            TaskInventoryItem(s2, taskId, a2, "Second.lsl", "", 10, 10, ownerId = ownerId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
            TaskInventoryItem(s3, taskId, a3, "Third.lsl", "", 10, 10, ownerId = ownerId, ownerMask = ObjectPermissionsLogic.PERM_ALL),
        )
        val raw = buildTaskInventoryText(taskId, ownerId, emptyList())
        val seedUrl = "https://sim.example.test/seed"
        val viewerAssetUrl = "https://sim.example.test/cap/asset"
        val updateScriptUrl = "https://sim.example.test/cap/update-script"
        val enteredSecondScript = CompletableDeferred<Unit>()
        val blockSecondScript = CompletableDeferred<Unit>()
        val uploadedIds = CopyOnWriteArrayList<UUID>()

        ScriptTaskFakeSim(taskId, raw, agentId = ownerId).use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val http = FakeHttp { reqUrl, reqBody ->
                when {
                    reqUrl == seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "ViewerAsset" to viewerAssetUrl,
                                "UpdateScriptTask" to updateScriptUrl,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    reqUrl.startsWith(viewerAssetUrl) -> {
                        if (reqUrl.contains(a2.toString())) {
                            val _ = enteredSecondScript.complete(Unit)
                            blockSecondScript.await()
                        }
                        HttpResponse(200, "default { state_entry() {} }".toByteArray(Charsets.UTF_8))
                    }

                    reqUrl == updateScriptUrl -> {
                        val parsed = Llsd.parseXml(reqBody).asLlsdMap()!!
                        val itemId = parsed["item_id"] as UUID
                        uploadedIds += itemId
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to "https://sim.example.test/upload/$itemId")).toByteArray(Charsets.UTF_8),
                        )
                    }

                    reqUrl.startsWith("https://sim.example.test/upload/") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "complete", "compiled" to true, "new_asset" to UUID.randomUUID())).toByteArray(Charsets.UTF_8),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        ),
                        true,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "script capabilities") { caps ->
                    if ("ViewerAsset" in caps && "UpdateScriptTask" in caps) caps else null
                }
                val _ = session.objectProperties.awaitStateValue(what = "prim properties") { it[taskId] }

                val snapshots = CopyOnWriteArrayList<BulkScriptRecompileProgress>()
                val job = sc.async {
                    session.recompileTaskScripts(
                        taskId = taskId,
                        scripts = scripts,
                        target = ScriptTarget.MONO,
                        maxConcurrency = 1,
                        onProgress = { snapshots += it },
                    )
                }

                withTimeout(5_000L) { enteredSecondScript.await() }
                job.cancel()
                val err = runCatching { job.await() }.exceptionOrNull()
                assertTrue("Expected CancellationException, got: $err", err is CancellationException)
                val last = snapshots.last()
                assertTrue("Expected cancelled=true in last progress snapshot", last.cancelled)
                assertEquals(1, last.compiledCount)
                assertEquals(1, last.completedCount)
                assertEquals(listOf(s1), uploadedIds.toList())
            } finally {
                val _ = blockSecondScript.complete(Unit)
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun `recompileTaskScripts decodes and re-preprocesses LSL scripts and leaves SLua untouched`() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val lslItemId = UUID.randomUUID()
        val sluaItemId = UUID.randomUUID()
        val lslAssetId = UUID.randomUUID()
        val sluaAssetId = UUID.randomUUID()
        val seedUrl = "https://sim.example.test/seed-preproc"
        val viewerAssetUrl = "https://sim.example.test/asset-preproc"
        val updateScriptUrl = "https://sim.example.test/update-script-task-preproc"

        val originalUnprocessed = """
            #define MSG "Hello Preprocessed"
            integer gState = 0;
            default {
                state_entry() {
                    switch (gState) {
                        case 0:
                            llSay(0, MSG);
                            break;
                    }
                }
            }
        """.trimIndent()
        val previouslyWrapped = LslUnprocessedBlockCodec.encode(
            unprocessedSource = originalUnprocessed,
            preprocessedCode = "default { state_entry() { llSay(0, \"Stale\"); } }",
        )
        val sluaSource = """
            -- SLua script with #define comment should stay untouched
            local msg = "#define NOT_A_MACRO"
            LLTimers:once(1, function() ll.Say(0, msg) end)
        """.trimIndent()

        val lslScript = TaskInventoryItem(
            itemId = lslItemId,
            parentId = taskId,
            name = "DoorController.lsl",
            description = "",
            assetType = 10,
            invType = 10,
            assetId = lslAssetId,
            ownerId = ownerId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        val sluaScript = TaskInventoryItem(
            itemId = sluaItemId,
            parentId = taskId,
            name = "DoorController.luau",
            description = "",
            assetType = 10,
            invType = 10,
            assetId = sluaAssetId,
            ownerId = ownerId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )

        val uploadedByItem = LinkedHashMap<UUID, String>()
        ScriptTaskFakeSim(taskId, "", agentId = ownerId).use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val http = FakeHttp { reqUrl, reqBody ->
                when {
                    reqUrl == seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "ViewerAsset" to viewerAssetUrl,
                                "UpdateScriptTask" to updateScriptUrl,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    reqUrl.startsWith(viewerAssetUrl) && reqUrl.contains(lslAssetId.toString()) ->
                        HttpResponse(200, previouslyWrapped.toByteArray(Charsets.UTF_8))

                    reqUrl.startsWith(viewerAssetUrl) && reqUrl.contains(sluaAssetId.toString()) ->
                        HttpResponse(200, sluaSource.toByteArray(Charsets.UTF_8))

                    reqUrl == updateScriptUrl -> {
                        val parsed = Llsd.parseXml(reqBody).asLlsdMap()!!
                        val itemId = parsed["item_id"] as UUID
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to "https://sim.example.test/upload-preproc/$itemId")).toByteArray(Charsets.UTF_8),
                        )
                    }

                    reqUrl.startsWith("https://sim.example.test/upload-preproc/") -> {
                        val itemId = UUID.fromString(reqUrl.substringAfterLast('/'))
                        uploadedByItem[itemId] = reqBody
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "compiled" to true, "new_asset" to UUID.randomUUID())).toByteArray(Charsets.UTF_8),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            session.lslPreprocessorConfigProvider = {
                LslPreprocessorConfig(
                    enabled = true,
                    switchStatementEnabled = true,
                )
            }
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        ),
                        true,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "script capabilities") { caps ->
                    if ("ViewerAsset" in caps && "UpdateScriptTask" in caps) caps else null
                }
                val _ = session.objectProperties.awaitStateValue(what = "prim properties") { it[taskId] }

                val lslProgress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = listOf(lslScript, sluaScript),
                    target = ScriptTarget.MONO,
                )
                assertEquals(1, lslProgress.compiledCount)
                assertEquals(1, lslProgress.skippedCount)
                val uploadedLsl = uploadedByItem[lslItemId]
                assertNotNull(uploadedLsl)
                assertTrue(uploadedLsl!!.contains("//start_unprocessed_text"))
                assertTrue(uploadedLsl.contains("llSay(0, \"Hello Preprocessed\");"))
                assertTrue(uploadedLsl.contains("list __lsl_sw_val_0 = [(gState)];"))
                assertTrue(uploadedLsl.contains("if (llListFindList(__lsl_sw_val_0, [(0)]) != -1)"))
                assertEquals(originalUnprocessed, LslUnprocessedBlockCodec.decode(uploadedLsl).unprocessedSource)

                val sluaProgress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = listOf(sluaScript),
                    target = ScriptTarget.SLUA,
                )
                assertEquals(1, sluaProgress.compiledCount)
                assertEquals(sluaSource, uploadedByItem[sluaItemId])
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun recompileTaskScriptsPreservesFirestormWrappedScriptWhenPreprocessorDisabled() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val lslItemId = UUID.randomUUID()
        val lslAssetId = UUID.randomUUID()
        val seedUrl = "https://sim.example.test/seed-preproc-disabled"
        val viewerAssetUrl = "https://sim.example.test/asset-preproc-disabled"
        val updateScriptUrl = "https://sim.example.test/update-script-task-preproc-disabled"

        val originalUnprocessed = """
            #define MSG "Hello Wrapped"
            default {
                state_entry() {
                    llSay(0, MSG);
                }
            }
        """.trimIndent()
        val previouslyWrapped = LslUnprocessedBlockCodec.encode(
            unprocessedSource = originalUnprocessed,
            preprocessedCode = "default { state_entry() { llSay(0, \"Hello Wrapped\"); } }",
        )
        val lslScript = TaskInventoryItem(
            itemId = lslItemId,
            parentId = taskId,
            name = "WrappedScript.lsl",
            description = "",
            assetType = 10,
            invType = 10,
            assetId = lslAssetId,
            ownerId = ownerId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )

        val uploadedByItem = LinkedHashMap<UUID, String>()
        ScriptTaskFakeSim(taskId, "", agentId = ownerId).use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val http = FakeHttp { reqUrl, reqBody ->
                when {
                    reqUrl == seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "ViewerAsset" to viewerAssetUrl,
                                "UpdateScriptTask" to updateScriptUrl,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    reqUrl.startsWith(viewerAssetUrl) && reqUrl.contains(lslAssetId.toString()) ->
                        HttpResponse(200, previouslyWrapped.toByteArray(Charsets.UTF_8))

                    reqUrl == updateScriptUrl -> {
                        val parsed = Llsd.parseXml(reqBody).asLlsdMap()!!
                        val itemId = parsed["item_id"] as UUID
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to "https://sim.example.test/upload-preproc-disabled/$itemId")).toByteArray(Charsets.UTF_8),
                        )
                    }

                    reqUrl.startsWith("https://sim.example.test/upload-preproc-disabled/") -> {
                        val itemId = UUID.fromString(reqUrl.substringAfterLast('/'))
                        uploadedByItem[itemId] = reqBody
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("state" to "complete", "compiled" to true, "new_asset" to UUID.randomUUID())).toByteArray(Charsets.UTF_8),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            // Default config has LslPreprocessorConfig(enabled = false)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        ),
                        true,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "script capabilities") { caps ->
                    if ("ViewerAsset" in caps && "UpdateScriptTask" in caps) caps else null
                }
                val _ = session.objectProperties.awaitStateValue(what = "prim properties") { it[taskId] }

                val progress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = listOf(lslScript),
                    target = ScriptTarget.MONO,
                )
                assertEquals(1, progress.compiledCount)
                assertEquals(previouslyWrapped, uploadedByItem[lslItemId])
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun recompileTaskScriptsRunsBoundedParallelFasterThanSerialAndPreservesOrder() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val scriptCount = 8
        val serialScripts = (0 until scriptCount).map { idx ->
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = taskId,
                assetId = UUID.randomUUID(),
                name = "SerialScript$idx.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            )
        }
        val parallelScripts = (0 until scriptCount).map { idx ->
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = taskId,
                assetId = UUID.randomUUID(),
                name = "ParallelScript$idx.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            )
        }
        val raw = buildTaskInventoryText(taskId, ownerId, emptyList())
        val seedUrl = "https://sim.example.test/seed-parallel"
        val viewerAssetUrl = "https://sim.example.test/cap/asset-parallel"
        val updateScriptUrl = "https://sim.example.test/cap/update-script-parallel"
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        var parallelFetchGate: CompletableDeferred<Unit>? = null

        ScriptTaskFakeSim(taskId, raw, agentId = ownerId).use { sim ->
            val sc = liveIoTestScope()
            val http = FakeHttp { reqUrl, reqBody ->
                when {
                    reqUrl == seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "ViewerAsset" to viewerAssetUrl,
                                "UpdateScriptTask" to updateScriptUrl,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    reqUrl.startsWith(viewerAssetUrl) -> {
                        val active = inFlight.incrementAndGet()
                        val _ = maxInFlight.accumulateAndGet(active, Math::max)
                        try {
                            parallelFetchGate?.let { gate ->
                                if (active >= 4) {
                                    val _ = gate.complete(Unit)
                                }
                                gate.await()
                            }
                            HttpResponse(200, "default { state_entry() {} }".toByteArray(Charsets.UTF_8))
                        } finally {
                            val _ = inFlight.decrementAndGet()
                        }
                    }

                    reqUrl == updateScriptUrl -> {
                        val parsed = Llsd.parseXml(reqBody).asLlsdMap()!!
                        val itemId = parsed["item_id"] as UUID
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to "https://sim.example.test/upload-parallel/$itemId")).toByteArray(Charsets.UTF_8),
                        )
                    }

                    reqUrl.startsWith("https://sim.example.test/upload-parallel/") -> {
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "state" to "complete",
                                    "compiled" to true,
                                    "new_asset" to UUID.randomUUID(),
                                ),
                            ).toByteArray(Charsets.UTF_8),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        ),
                        true,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "parallel script capabilities") { caps ->
                    if ("ViewerAsset" in caps && "UpdateScriptTask" in caps) caps else null
                }
                val _ = session.objectProperties.awaitStateValue(what = "parallel prim properties") { it[taskId] }

                val serialProgress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = serialScripts,
                    target = ScriptTarget.MONO,
                    maxConcurrency = 1,
                )
                assertEquals(1, maxInFlight.get())
                assertEquals(scriptCount, serialProgress.compiledCount)

                maxInFlight.set(0)
                parallelFetchGate = CompletableDeferred()
                val parallelSnapshots = mutableListOf<BulkScriptRecompileProgress>()
                val parallelProgress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = parallelScripts,
                    target = ScriptTarget.MONO,
                    maxConcurrency = 4,
                    onProgress = { parallelSnapshots += it },
                )

                assertFalse(parallelProgress.cancelled)
                assertEquals(scriptCount, parallelProgress.compiledCount)
                assertEquals(scriptCount, parallelProgress.completedCount)
                assertTrue(
                    "Expected at least 2 scripts overlapping in flight, got ${maxInFlight.get()}",
                    maxInFlight.get() >= 2,
                )
                assertEquals(
                    "Expected bounded parallelism to saturate maxConcurrency=4 without exceeding it",
                    4,
                    maxInFlight.get(),
                )

                val expectedOrder = parallelScripts.map { it.itemId }
                assertEquals(expectedOrder, parallelProgress.results.map { it.itemId })
                var previousCompleted = 0
                for (snapshot in parallelSnapshots) {
                    assertEquals(expectedOrder, snapshot.results.map { it.itemId })
                    assertTrue(
                        "Expected monotonic completedCount (${snapshot.completedCount} >= $previousCompleted)",
                        snapshot.completedCount >= previousCompleted,
                    )
                    previousCompleted = snapshot.completedCount
                }
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun recompileTaskScriptsRejectsNonPositiveMaxConcurrency() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val raw = buildTaskInventoryText(taskId, ownerId, emptyList())
        val seedUrl = "https://sim.example.test/seed-validate"

        ScriptTaskFakeSim(taskId, raw, agentId = ownerId).use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val http = FakeHttp { reqUrl, _ ->
                if (reqUrl == seedUrl) {
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                for (invalid in listOf(0, -1)) {
                    val err = runCatching {
                        session.recompileTaskScripts(
                            taskId = taskId,
                            scripts = emptyList(),
                            target = ScriptTarget.MONO,
                            maxConcurrency = invalid,
                        )
                    }.exceptionOrNull()
                    assertTrue("Expected IllegalArgumentException for maxConcurrency=$invalid, got $err", err is IllegalArgumentException)
                }
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun recompileTaskScriptsSimulatorDisconnectMidFlightCancelsSiblingsAndResetsCompilingToPending() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val scripts = (0 until 6).map { idx ->
            TaskInventoryItem(
                itemId = UUID.randomUUID(),
                parentId = taskId,
                assetId = UUID.randomUUID(),
                name = "DisconnectScript$idx.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            )
        }
        val raw = buildTaskInventoryText(taskId, ownerId, emptyList())
        val seedUrl = "https://sim.example.test/seed-disconnect"
        val viewerAssetUrl = "https://sim.example.test/cap/asset-disconnect"
        val updateScriptUrl = "https://sim.example.test/cap/update-script-disconnect"
        val enteredCount = AtomicInteger(0)
        val twoInFlight = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<Unit>()
        val uploadedCount = AtomicInteger(0)

        ScriptTaskFakeSim(taskId, raw, agentId = ownerId).use { sim ->
            val sc = liveIoTestScope()
            val http = FakeHttp { reqUrl, _ ->
                when {
                    reqUrl == seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "ViewerAsset" to viewerAssetUrl,
                                "UpdateScriptTask" to updateScriptUrl,
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    reqUrl.startsWith(viewerAssetUrl) -> {
                        if (enteredCount.incrementAndGet() >= 2) {
                            val _ = twoInFlight.complete(Unit)
                        }
                        releaseFetch.await()
                        throw java.io.IOException("Simulated disconnect")
                    }

                    reqUrl == updateScriptUrl -> {
                        val _ = uploadedCount.incrementAndGet()
                        HttpResponse(500, ByteArray(0))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                sim.send(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                        ),
                        true,
                    ),
                )
                val _ = session.capabilities.awaitStateValue(what = "disconnect script capabilities") { caps ->
                    if ("ViewerAsset" in caps && "UpdateScriptTask" in caps) caps else null
                }
                val _ = session.objectProperties.awaitStateValue(what = "disconnect prim properties") { it[taskId] }

                val snapshots = CopyOnWriteArrayList<BulkScriptRecompileProgress>()
                val job = sc.async {
                    session.recompileTaskScripts(
                        taskId = taskId,
                        scripts = scripts,
                        target = ScriptTarget.MONO,
                        maxConcurrency = 4,
                        onProgress = { snapshots += it },
                    )
                }

                withTimeout(5_000L) { twoInFlight.await() }
                session.logout()
                val _ = releaseFetch.complete(Unit)

                val finalProgress = withTimeout(5_000L) { job.await() }
                assertTrue("Expected cancelled=true on mid-flight disconnect", finalProgress.cancelled)
                assertTrue(
                    "Expected all COMPILING rows reset to PENDING after disconnect",
                    finalProgress.results.none { it.state == BulkScriptRecompileItemState.COMPILING },
                )
                assertEquals(0, uploadedCount.get())
                assertTrue("Expected final snapshot to report cancelled=true", snapshots.last().cancelled)
            } finally {
                val _ = releaseFetch.complete(Unit)
                session.logout()
                sc.cancel()
            }
        }
    }
}
