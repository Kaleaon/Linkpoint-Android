package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.InventoryItem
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
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BuildStudioRlvaEditGateTest {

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
}
