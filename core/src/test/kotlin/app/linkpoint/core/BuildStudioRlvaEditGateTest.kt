package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class BuildStudioRlvaEditGateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `blocked edit rpcs emit RlvaEditRestricted and send zero udp packets while exempted uuids succeed`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-edit-gate-test"),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                val pillarId = pillar.fullId!!
                val controllerId = UUID(0xBBBB_0099L, 1L)

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=n")

                val packetsBefore = grid.packetsReceived.size
                session.renameObject(pillar.localId, "Blocked Name", "Blocked Desc")
                session.editObjectTransform(pillar.localId, position = Vec3(130f, 130f, 26f))
                session.editObjectTransformsBatch(
                    listOf(Messages.ObjectTransformUpdate(pillar.localId, position = Vec3(131f, 131f, 26f))),
                )
                session.linkObjects(listOf(pillar.localId, 3L))
                session.delinkObjects(listOf(pillar.localId))
                session.updateObjectPermissions(pillar.localId, field = 4, set = true, mask = 0x4000L)
                session.setObjectPermissionMask(pillar.localId, field = 4, newMask = 0x4000L, previousMask = 0L)
                session.updateObjectClickAction(pillar.localId, 1)
                session.updateObjectMaterial(pillar.localId, 3)
                session.setObjectGroup(pillar.localId, UUID.randomUUID())
                session.deedObjectToGroup(pillar.localId, UUID.randomUUID())
                session.updateObjectFlags(pillar.localId, usePhysics = true, isTemporary = false, isPhantom = false, castShadows = false)
                session.updateObjectSale(pillar.localId, saleType = 2, salePrice = 10)
                session.updateObjectShape(pillar.localId, PrimParams())
                session.updateObjectTextureEntry(
                    pillar.localId,
                    TextureEntry(
                        default = FaceAppearance(
                            textureId = UUID(0L, 0L),
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = emptyMap(),
                    ),
                )
                session.updateObjectLight(pillar.localId, LightParams(colorR = 1f, colorG = 1f, colorB = 1f, intensity = 1f, radius = 5f, falloff = 1f, cutoff = 0.1f))
                session.updateObjectLightImage(pillar.localId, null)
                session.updateObjectSculpt(pillar.localId, null)
                session.updateObjectFlexible(pillar.localId, FlexibleParams())
                session.updateObjectReflectionProbe(pillar.localId, null)
                session.updateObjectAnimesh(pillar.localId, true)
                session.updateObjectPhysics(pillar.localId, ObjectPhysicsData())
                session.createTaskScript(pillar.localId, "BlockedScript")
                session.copyInventoryToTask(
                    pillar.localId,
                    InventoryItem(
                        id = UUID.randomUUID(),
                        parentId = UUID.randomUUID(),
                        name = "Card",
                        assetType = 7,
                        invType = 7,
                        description = "",
                        assetId = UUID.randomUUID(),
                    ),
                )
                val dummyTaskItem = TaskInventoryItem(
                    itemId = UUID.randomUUID(),
                    parentId = pillarId,
                    assetId = UUID.randomUUID(),
                    name = "Script",
                    description = "",
                    assetType = 10,
                    invType = 10,
                )
                session.updateTaskInventoryItemPermissions(pillar.localId, pillarId, dummyTaskItem, 0x8000L)
                session.removeTaskInventoryItem(pillar.localId, pillarId, dummyTaskItem.itemId)
                val saveResult = session.saveTaskScript(pillarId, dummyTaskItem.itemId, "default {}", ScriptTarget.MONO)
                assertFalse("saveTaskScript must fail when blocked by @edit=n", saveResult.success)
                val recompileResult = session.recompileTaskScripts(pillarId, listOf(dummyTaskItem), ScriptTarget.MONO)
                assertTrue("recompileTaskScripts must be cancelled when blocked by @edit=n", recompileResult.cancelled)

                yield()
                val backgroundPackets = setOf(
                    Msg.AgentUpdate,
                    Msg.CompletePingCheck,
                    Msg.PacketAck,
                    Msg.RequestMultipleObjects,
                )
                val unexpectedEditPackets = grid.packetsReceived.drop(packetsBefore).filterNot { it in backgroundPackets }
                assertTrue(
                    "Blocked edit RPCs must send zero edit UDP packets, got: $unexpectedEditPackets",
                    unexpectedEditPackets.isEmpty(),
                )
                val editNotices = notices.value
                    .filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason == SessionNoticeReason.RlvaEditRestricted }
                assertTrue("Blocked edit RPCs must emit RlvaEditRestricted notices", editNotices.size >= 25)

                // Exempting the object UUID via @edit:<uuid>=add permits editing.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit:$pillarId=add")
                val packetsBeforeExempt = grid.packetsReceived.size
                session.renameObject(pillar.localId, "Allowed Name", "Allowed Desc")
                val exemptEditPackets = grid.awaitState(what = "ObjectName/ObjectDescription after @edit:<uuid>=add") {
                    grid.packetsReceived.drop(packetsBeforeExempt)
                        .filter { it == Msg.ObjectName || it == Msg.ObjectDescription }
                        .takeIf { it.isNotEmpty() }
                }
                assertTrue("Exempted object edit must transmit ObjectName/ObjectDescription UDP packets", exemptEditPackets.isNotEmpty())

                // Per-object @editobj:<uuid>=n blocks again even when global @edit=n is cleared.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=y,editobj:$pillarId=n")
                val packetsBeforeEditObj = grid.packetsReceived.size
                session.updateObjectClickAction(pillar.localId, 2)
                yield()
                val unexpectedAfterEditObj = grid.packetsReceived.drop(packetsBeforeEditObj).filter { it == Msg.ObjectClickAction }
                assertTrue(
                    "@editobj:<uuid>=n must block ObjectClickAction UDP packets, got: $unexpectedAfterEditObj",
                    unexpectedAfterEditObj.isEmpty(),
                )

                // Disabling RLVa restores unrestricted editing.
                session.setRlvaEnabled(false)
                val packetsBeforeDisable = grid.packetsReceived.size
                session.updateObjectClickAction(pillar.localId, 2)
                val clickActionAfterDisable = grid.awaitState(what = "ObjectClickAction after disabling RLVa") {
                    grid.packetsReceived.drop(packetsBeforeDisable)
                        .filter { it == Msg.ObjectClickAction }
                        .takeIf { it.isNotEmpty() }
                }
                assertTrue(clickActionAfterDisable.isNotEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedModifiableObjectProperties(session: ViewerSession, vararg objectIds: UUID) {
        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        val flow = propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>
        val updated = flow.value.toMutableMap()
        val selfId = session.selfId!!
        for (id in objectIds) {
            updated[id] = ObjectPropertiesInfo(
                objectId = id,
                name = "Modifiable Prim",
                ownerId = selfId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            )
        }
        flow.value = updated
    }

    @Test
    fun `blocked derez delete return duplicate and script control rpcs return false send zero packets and leave local state untouched`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-edit-derez-script-block-test"),
                )
                session.connect(login)
                val selfId = session.selfId!!
                val rootId = UUID.fromString("aaaa1111-1111-4111-8111-111111111111")
                val childId = UUID.fromString("aaaa2222-2222-4222-8222-222222222222")
                val rootPrim = SimObject(localId = 9001L, fullId = rootId, ownerId = selfId)
                val childPrim = SimObject(localId = 9002L, fullId = childId, parentId = 9001L, ownerId = selfId)
                session.scene.putForTest(rootPrim)
                session.scene.putForTest(childPrim)
                seedModifiableObjectProperties(session, rootId, childId)

                val scriptId = UUID.fromString("bbbb3333-3333-4333-8333-333333333333")
                val controllerId = UUID(0xBBBB_009AL, 1L)
                val blockedPackets = setOf(
                    Msg.ObjectDelete,
                    Msg.DeRezObject,
                    Msg.ObjectDuplicate,
                    Msg.SetScriptRunning,
                    Msg.GetScriptRunning,
                    Msg.ScriptReset,
                )

                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=n")

                suspend fun assertAllEightBlocked(targetLocalId: Long, targetFullId: UUID, label: String) {
                    yield()
                    val noticesBefore = notices.value.count {
                        it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaEditRestricted
                    }
                    val packetsBefore = grid.packetsReceived.size
                    assertFalse("$label: deleteObject", session.deleteObject(targetLocalId))
                    assertFalse("$label: takeObject", session.takeObject(targetLocalId))
                    assertFalse("$label: takeCopyObject", session.takeCopyObject(targetLocalId))
                    assertFalse("$label: trashObject", session.trashObject(targetLocalId))
                    assertFalse("$label: returnObject", session.returnObject(targetLocalId))
                    assertFalse("$label: duplicateObject", session.duplicateObject(targetLocalId))
                    assertFalse("$label: setScriptRunning", session.setScriptRunning(targetFullId, scriptId, running = false))
                    assertFalse("$label: resetScript", session.resetScript(targetFullId, scriptId))

                    yield()
                    assertTrue("$label: pendingDeRezFolders must remain empty", session.pendingDeRezFolders.isEmpty())
                    assertTrue("$label: scriptRunningStates must remain empty", session.scriptRunningStates.value.isEmpty())
                    val unexpected = grid.packetsReceived.drop(packetsBefore).filter { it in blockedPackets }
                    assertTrue("$label: must send zero blocked packets, got $unexpected", unexpected.isEmpty())
                    val emitted = notices.value.count {
                        it is ViewerNotice.Error && it.typedReason == SessionNoticeReason.RlvaEditRestricted
                    } - noticesBefore
                    assertEquals("$label: must emit RlvaEditRestricted for all 8 actions", 8, emitted)
                }

                // Global @edit=n blocks all 8 actions on root and child.
                assertAllEightBlocked(rootPrim.localId, rootId, "@edit=n root")
                assertAllEightBlocked(childPrim.localId, childId, "@edit=n child")

                // Per-object @editobj:<rootId>=n blocks both root and its linked child prim.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=y,editobj:$rootId=n")
                assertAllEightBlocked(rootPrim.localId, rootId, "@editobj:root root")
                assertAllEightBlocked(childPrim.localId, childId, "@editobj:root child")

                // Per-object @editobj:<childId>=n blocks the child prim directly.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,editobj:$childId=n")
                assertAllEightBlocked(childPrim.localId, childId, "@editobj:child child")

                // Wait past setScriptRunning's 150ms follow-up window to ensure no delayed GetScriptRunning was scheduled.
                delay(200L)
                val lateGetScriptRunning = grid.packetsReceived.filter { it == Msg.GetScriptRunning }
                assertTrue("No delayed GetScriptRunning should be dispatched when blocked", lateGetScriptRunning.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `derez delete return duplicate and script control rpcs succeed when rlva disabled or exempted on prim or linkset root`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-edit-derez-script-allow-test"),
                )
                session.connect(login)
                val selfId = session.selfId!!
                val rootId = UUID.fromString("cccc1111-1111-4111-8111-111111111111")
                val childId = UUID.fromString("cccc2222-2222-4222-8222-222222222222")
                val rootPrim = SimObject(localId = 9101L, fullId = rootId, ownerId = selfId)
                val childPrim = SimObject(localId = 9102L, fullId = childId, parentId = 9101L, ownerId = selfId)
                session.scene.putForTest(rootPrim)
                session.scene.putForTest(childPrim)
                seedModifiableObjectProperties(session, rootId, childId)

                val scriptId = UUID.fromString("dddd3333-3333-4333-8333-333333333333")
                val controllerId = UUID(0xBBBB_009BL, 1L)

                suspend fun assertAllEightSucceed(targetLocalId: Long, targetFullId: UUID, label: String) {
                    val packetsBefore = grid.packetsReceived.size
                    assertTrue("$label: deleteObject", session.deleteObject(targetLocalId))
                    assertTrue("$label: takeObject", session.takeObject(targetLocalId))
                    assertTrue("$label: takeCopyObject", session.takeCopyObject(targetLocalId))
                    assertTrue("$label: trashObject", session.trashObject(targetLocalId))
                    assertTrue("$label: returnObject", session.returnObject(targetLocalId))
                    assertTrue("$label: duplicateObject", session.duplicateObject(targetLocalId))
                    assertTrue("$label: setScriptRunning", session.setScriptRunning(targetFullId, scriptId, running = true))
                    assertTrue("$label: resetScript", session.resetScript(targetFullId, scriptId))

                    val sent = grid.awaitState(what = "$label expected packets") {
                        val slice = grid.packetsReceived.drop(packetsBefore)
                        val hasDelete = slice.any { it == Msg.ObjectDelete }
                        val hasDeRez = slice.count { it == Msg.DeRezObject } >= 4
                        val hasDuplicate = slice.any { it == Msg.ObjectDuplicate }
                        val hasSetRunning = slice.any { it == Msg.SetScriptRunning }
                        val hasReset = slice.any { it == Msg.ScriptReset }
                        if (hasDelete && hasDeRez && hasDuplicate && hasSetRunning && hasReset) slice else null
                    }
                    assertTrue("$label: expected all 5 packet types", sent.isNotEmpty())
                }

                // 1. Exempting the linkset root via @edit:<rootId>=add allows all 8 actions on the child prim.
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=n,edit:$rootId=add")
                assertAllEightSucceed(childPrim.localId, childId, "@edit:root=add")

                // 2. Exempting the child prim itself via @edit:<childId>=add allows all 8 actions on the child prim.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,edit=n,edit:$childId=add")
                assertAllEightSucceed(childPrim.localId, childId, "@edit:child=add")

                // 3. Disabling RLVa restores all 8 actions even while @edit=n is active.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,edit=n")
                session.setRlvaEnabled(false)
                assertAllEightSucceed(rootPrim.localId, rootId, "RLVa disabled")
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `copyTaskInventoryToFolder enforces edit editobj showinv and edit exemption`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-copy-task-gate-test"),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                val pillarId = pillar.fullId!!
                val validFolderId = session.receivedItemsOrObjectsFolderId()
                val controllerId = UUID(0xBBBB_009AL, 1L)

                session.setRlvaEnabled(true)

                // 1. Global @edit=n blocks copyTaskInventoryToFolder with RlvaEditRestricted and zero MoveTaskInventory packets.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=n")
                val packetsBeforeEditBlock = grid.packetsReceived.size
                val noticesBeforeEditBlock = notices.value.size
                session.copyTaskInventoryToFolder(pillar.localId, validFolderId, UUID.randomUUID())
                yield()
                assertTrue(
                    "@edit=n must block MoveTaskInventory packets",
                    grid.packetsReceived.drop(packetsBeforeEditBlock).none { it == Msg.MoveTaskInventory },
                )
                assertTrue(
                    "@edit=n must emit RlvaEditRestricted notice",
                    notices.value.drop(noticesBeforeEditBlock)
                        .filterIsInstance<ViewerNotice.Error>()
                        .any { it.typedReason == SessionNoticeReason.RlvaEditRestricted },
                )

                // 2. @edit:<uuid>=add exemption permits copyTaskInventoryToFolder.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit:$pillarId=add")
                val packetsBeforeExempt = grid.packetsReceived.size
                session.copyTaskInventoryToFolder(pillar.localId, validFolderId, UUID.randomUUID())
                val exemptPackets = grid.awaitState(what = "MoveTaskInventory after @edit:<uuid>=add") {
                    grid.packetsReceived.drop(packetsBeforeExempt)
                        .filter { it == Msg.MoveTaskInventory }
                        .takeIf { it.isNotEmpty() }
                }
                assertTrue("Exempted object copy must transmit MoveTaskInventory", exemptPackets.isNotEmpty())

                // 3. Per-object @editobj:<uuid>=n blocks copyTaskInventoryToFolder even when global @edit=n is cleared.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@edit=y,editobj:$pillarId=n")
                val packetsBeforeEditObj = grid.packetsReceived.size
                val noticesBeforeEditObj = notices.value.size
                session.copyTaskInventoryToFolder(pillar.localId, validFolderId, UUID.randomUUID())
                yield()
                assertTrue(
                    "@editobj:<uuid>=n must block MoveTaskInventory packets",
                    grid.packetsReceived.drop(packetsBeforeEditObj).none { it == Msg.MoveTaskInventory },
                )
                assertTrue(
                    "@editobj:<uuid>=n must emit RlvaEditRestricted notice",
                    notices.value.drop(noticesBeforeEditObj)
                        .filterIsInstance<ViewerNotice.Error>()
                        .any { it.typedReason == SessionNoticeReason.RlvaEditRestricted },
                )

                // 4. @showinv=n blocks copyTaskInventoryToFolder with RlvaInventoryRestricted and zero MoveTaskInventory packets.
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,showinv=n")
                val packetsBeforeShowInv = grid.packetsReceived.size
                val noticesBeforeShowInv = notices.value.size
                session.copyTaskInventoryToFolder(pillar.localId, validFolderId, UUID.randomUUID())
                yield()
                assertTrue(
                    "@showinv=n must block MoveTaskInventory packets",
                    grid.packetsReceived.drop(packetsBeforeShowInv).none { it == Msg.MoveTaskInventory },
                )
                assertTrue(
                    "@showinv=n must emit RlvaInventoryRestricted notice",
                    notices.value.drop(noticesBeforeShowInv)
                        .filterIsInstance<ViewerNotice.Error>()
                        .any { it.typedReason == SessionNoticeReason.RlvaInventoryRestricted },
                )

                // 5. Disabling RLVa restores unrestricted copyTaskInventoryToFolder.
                session.setRlvaEnabled(false)
                val packetsBeforeDisable = grid.packetsReceived.size
                session.copyTaskInventoryToFolder(pillar.localId, validFolderId, UUID.randomUUID())
                val packetsAfterDisable = grid.awaitState(what = "MoveTaskInventory after disabling RLVa") {
                    grid.packetsReceived.drop(packetsBeforeDisable)
                        .filter { it == Msg.MoveTaskInventory }
                        .takeIf { it.isNotEmpty() }
                }
                assertTrue(packetsAfterDisable.isNotEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `copyInventoryToTask enforces RLVa folder locks on no-copy drops even when edit and rez are allowed`() = runBlocking {
        val rlvRootId = UUID(0, 811)
        val lockedId = UUID(0, 812)
        val unlockedId = UUID(0, 813)
        val externalTargetId = UUID(0, 814)

        val lockedNoCopyId = UUID(10, 811)
        val lockedCopyableId = UUID(10, 812)
        val unlockedNoCopyId = UUID(10, 813)
        val symlinkedNoCopyId = UUID(10, 814)
        val folderSymlinkId = UUID(10, 815)

        MockGrid().apply {
            extraSkeletonFolders += listOf(
                MockGrid.MockInventoryFolderSpec(rlvRootId, MockGrid.INV_ROOT, "#RLV", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(lockedId, rlvRootId, "Locked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(unlockedId, rlvRootId, "Unlocked", typeDefault = -1),
                MockGrid.MockInventoryFolderSpec(externalTargetId, MockGrid.INV_ROOT, "ExternalTarget", typeDefault = -1),
            )
            extraFolderItems[rlvRootId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = folderSymlinkId,
                    parentId = rlvRootId,
                    name = "LinkedLocked",
                    assetType = ViewerSession.AT_LINK_FOLDER,
                    invType = 0,
                    assetId = externalTargetId,
                ),
            )
            extraFolderItems[lockedId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = lockedNoCopyId,
                    parentId = lockedId,
                    name = "Locked NoCopy Item",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 811),
                ),
                MockGrid.MockInventoryItemSpec(
                    id = lockedCopyableId,
                    parentId = lockedId,
                    name = "Locked Copyable Item",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 812),
                ),
            )
            extraFolderItems[unlockedId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = unlockedNoCopyId,
                    parentId = unlockedId,
                    name = "Unlocked NoCopy Item",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 813),
                ),
            )
            extraFolderItems[externalTargetId] = listOf(
                MockGrid.MockInventoryItemSpec(
                    id = symlinkedNoCopyId,
                    parentId = externalTargetId,
                    name = "Symlinked NoCopy Item",
                    assetType = 6,
                    invType = 6,
                    assetId = UUID(11, 814),
                ),
            )
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            val notices = session.notices.recordIn(scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-task-drop-gate-test"),
                )
                session.connect(login)
                val selfId = session.selfId!!
                val primId = UUID.fromString("eeee1111-1111-4111-8111-111111111111")
                val primLocalId = 9201L
                session.scene.putForTest(SimObject(localId = primLocalId, fullId = primId, ownerId = selfId))
                seedModifiableObjectProperties(session, primId)

                session.setRlvaEnabled(true)
                session.fetchInventoryFolder(rlvRootId, force = true)
                session.fetchInventoryFolder(lockedId, force = true)
                session.fetchInventoryFolder(unlockedId, force = true)
                session.fetchInventoryFolder(externalTargetId, force = true)

                val noCopyMask = InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY
                val copyMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER or InventoryPermissions.PERM_MODIFY
                session.updateInventoryState { st, _ ->
                    val updatedLocked = st.items[lockedId].orEmpty().map { item ->
                        when (item.id) {
                            lockedNoCopyId -> item.copy(ownerMask = noCopyMask)
                            lockedCopyableId -> item.copy(ownerMask = copyMask)
                            else -> item
                        }
                    }
                    val updatedUnlocked = st.items[unlockedId].orEmpty().map { item ->
                        if (item.id == unlockedNoCopyId) item.copy(ownerMask = noCopyMask) else item
                    }
                    val updatedExternal = st.items[externalTargetId].orEmpty().map { item ->
                        if (item.id == symlinkedNoCopyId) item.copy(ownerMask = noCopyMask) else item
                    }
                    st.copy(
                        items = st.items +
                            (lockedId to updatedLocked) +
                            (unlockedId to updatedUnlocked) +
                            (externalTargetId to updatedExternal),
                    )
                }

                val controllerId = UUID(0xBBBB_009CL, 1L)
                val _ = session.rlva.processCommand(controllerId, "Collar", "@detach:Locked=n,detach:LinkedLocked=n")

                val lockedNoCopy = session.inventory.value.findItem(lockedNoCopyId)!!
                val lockedCopyable = session.inventory.value.findItem(lockedCopyableId)!!
                val unlockedNoCopy = session.inventory.value.findItem(unlockedNoCopyId)!!
                val symlinkedNoCopy = session.inventory.value.findItem(symlinkedNoCopyId)!!

                // 1. Direct and symlinked locked no-copy drops are blocked with RlvaInventoryRestricted and zero UpdateTaskInventory packets.
                val packetsBeforeBlocked = grid.packetsReceived.size
                for (blockedItem in listOf(lockedNoCopy, symlinkedNoCopy)) {
                    try {
                        session.copyInventoryToTask(primLocalId, blockedItem)
                        fail("Expected InventoryGuardException for ${blockedItem.name}")
                    } catch (e: InventoryGuardException) {
                        assertEquals(SessionNoticeReason.RlvaInventoryRestricted, e.noticeReason)
                    }
                }
                yield()
                assertTrue(
                    "Blocked no-copy drops must send zero UpdateTaskInventory packets",
                    grid.packetsReceived.drop(packetsBeforeBlocked).none { it == Msg.UpdateTaskInventory },
                )
                assertTrue(
                    "Blocked no-copy drops must emit RlvaInventoryRestricted notices",
                    notices.value.filterIsInstance<ViewerNotice.Error>()
                        .count { it.typedReason == SessionNoticeReason.RlvaInventoryRestricted } == 2,
                )

                // 2. Copyable drop from locked folder and no-copy drop from unlocked folder succeed.
                val packetsBeforeAllowed = grid.packetsReceived.size
                session.copyInventoryToTask(primLocalId, lockedCopyable)
                session.copyInventoryToTask(primLocalId, unlockedNoCopy)
                val allowedPackets = grid.awaitState(what = "two UpdateTaskInventory packets for allowed drops") {
                    grid.packetsReceived.drop(packetsBeforeAllowed)
                        .filter { it == Msg.UpdateTaskInventory }
                        .takeIf { it.size >= 2 }
                }
                assertEquals(2, allowedPackets.size)

                // 3. Disabling RLVa allows dropping the previously locked no-copy item.
                session.setRlvaEnabled(false)
                val packetsBeforeDisable = grid.packetsReceived.size
                session.copyInventoryToTask(primLocalId, lockedNoCopy)
                val disabledPackets = grid.awaitState(what = "UpdateTaskInventory after disabling RLVa") {
                    grid.packetsReceived.drop(packetsBeforeDisable)
                        .filter { it == Msg.UpdateTaskInventory }
                        .takeIf { it.isNotEmpty() }
                }
                assertTrue(disabledPackets.isNotEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `editworld and editworld_sec honor cross-scope edit exceptions with per-object ownership and editobj precedence`() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Test Resident", "pw", deviceId = "rlva-editworld-sec-test"),
                )
                session.connect(login)
                val pillar = session.scene.awaitObject(2L)
                val pillarId = pillar.fullId!!
                val controllerA = UUID(0xBBBB_00A1L, 1L)
                val controllerB = UUID(0xBBBB_00A2L, 1L)

                session.setRlvaEnabled(true)

                // 1. @editworld=n allows a whitelisted prop exempted via cross-scope @edit:<uuid>=add.
                val _ = session.rlva.processCommand(controllerA, "CollarA", "@editworld=n")
                val _ = session.rlva.processCommand(controllerB, "RelayB", "@edit:$pillarId=add")
                val packetsBeforeWorldExempt = grid.packetsReceived.size
                session.renameObject(pillar.localId, "World Exempt", "Allowed under @editworld=n")
                val worldExemptPackets = grid.awaitState(what = "ObjectName after @editworld=n + @edit:<uuid>=add") {
                    grid.packetsReceived.drop(packetsBeforeWorldExempt)
                        .filter { it == Msg.ObjectName || it == Msg.ObjectDescription }
                        .takeIf { it.isNotEmpty() }
                }
                assertTrue(worldExemptPackets.isNotEmpty())

                // 2. @editworld_sec=n rejects Controller B's @edit:<uuid>=add until Controller A grants it.
                val _ = session.rlva.processCommand(controllerA, "CollarA", "@clear,editworld_sec=n")
                val packetsBeforeSecBlock = grid.packetsReceived.size
                session.updateObjectClickAction(pillar.localId, 1)
                yield()
                assertTrue(
                    "@editworld_sec=n must reject cross-controller @edit:<uuid>=add",
                    grid.packetsReceived.drop(packetsBeforeSecBlock).none { it == Msg.ObjectClickAction },
                )

                val _ = session.rlva.processCommand(controllerA, "CollarA", "@edit:$pillarId=add")
                val packetsBeforeSecAllow = grid.packetsReceived.size
                session.updateObjectClickAction(pillar.localId, 2)
                val secAllowPackets = grid.awaitState(what = "ObjectClickAction after same-controller @edit:<uuid>=add") {
                    grid.packetsReceived.drop(packetsBeforeSecAllow)
                        .filter { it == Msg.ObjectClickAction }
                        .takeIf { it.isNotEmpty() }
                }
                assertTrue(secAllowPackets.isNotEmpty())

                // 3. @editobj:<uuid>=n overrides even same-controller exceptions.
                val _ = session.rlva.processCommand(controllerB, "DenierB", "@editobj:$pillarId=n")
                val packetsBeforeEditObj = grid.packetsReceived.size
                session.updateObjectClickAction(pillar.localId, 3)
                yield()
                assertTrue(
                    "@editobj:<uuid>=n must override @editworld_sec exceptions",
                    grid.packetsReceived.drop(packetsBeforeEditObj).none { it == Msg.ObjectClickAction },
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
