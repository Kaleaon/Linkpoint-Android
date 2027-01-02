package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.plus
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.Deflater

abstract class OutfitWearablesAndAttachmentTestBase {
    protected class LlsdBinBuilder {
        val out = ByteArrayOutputStream()
        fun raw(vararg b: Int) = apply { b.forEach { out.write(it) } }
        fun i32(v: Int) = apply { out.write(ByteBuffer.allocate(4).putInt(v).array()) }
        fun key(k: String) = apply {
            raw('k'.code).i32(k.length)
            out.write(k.toByteArray())
        }
        fun str(s: String) = apply {
            raw('s'.code).i32(s.length)
            out.write(s.toByteArray())
        }
        fun int(v: Int) = apply { raw('i'.code).i32(v) }
        fun real(v: Double) = apply {
            raw('r'.code)
            out.write(ByteBuffer.allocate(8).putDouble(v).array())
        }
        fun bin(b: ByteArray) = apply {
            raw('b'.code).i32(b.size)
            out.write(b)
        }
        fun map(n: Int) = raw('{'.code).i32(n)
        fun endMap() = raw('}'.code)
        fun arr(n: Int) = raw('['.code).i32(n)
        fun endArr() = raw(']'.code)
        fun bytes() = out.toByteArray()
    }

    protected fun u16Bytes(vararg v: Int): ByteArray {
        val o = ByteArrayOutputStream()
        for (x in v) {
            o.write(x and 0xFF)
            o.write((x ushr 8) and 0xFF)
        }
        return o.toByteArray()
    }

    protected fun deflateBytes(b: ByteArray): ByteArray {
        val d = Deflater()
        d.setInput(b)
        d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    protected val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")

    protected val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")

    protected val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")

    protected val casualOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000050")

    protected val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000051")

    protected val shapeTargetId = UUID.fromString("10000000-0000-4000-8000-000000000010")

    protected val shapeAssetId = UUID.fromString("20000000-0000-4000-8000-000000000010")

    protected val skinTargetId = UUID.fromString("10000000-0000-4000-8000-000000000011")

    protected val skinAssetId = UUID.fromString("20000000-0000-4000-8000-000000000011")

    protected val tattooTargetId = UUID.fromString("10000000-0000-4000-8000-000000000012")

    protected val tattooAssetId = UUID.fromString("20000000-0000-4000-8000-000000000012")

    protected val oldHudTargetId = UUID.fromString("10000000-0000-4000-8000-000000000013")

    protected val newRingTargetId = UUID.fromString("10000000-0000-4000-8000-000000000014")

    protected val cofTattooLinkId = UUID.fromString("30000000-0000-4000-8000-000000000012")

    protected val cofOldHudLinkId = UUID.fromString("30000000-0000-4000-8000-000000000013")

    protected val cofShapeLinkId = UUID.fromString("30000000-0000-4000-8000-000000000010")

    protected val cofRingLinkId = UUID.fromString("30000000-0000-4000-8000-000000000014")

    protected val cofBaseOutfitLinkId = UUID.fromString("30000000-0000-4000-8000-000000000050")

    protected val outfitTattooLinkId = UUID.fromString("30000000-0000-4000-8000-000000000022")

    protected val outfitRingLinkId = UUID.fromString("30000000-0000-4000-8000-000000000024")

    protected suspend fun syncEmptyInitialWearables(sim: FakeSim, session: ViewerSession) {
        val _ = sim.awaitPacket(Msg.AgentWearablesRequest)
        val w = WireWriter().uuid(sim.agent).uuid(UUID.randomUUID()).u32(1L).u8(0)
        sim.inject(Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), true))
        val _ = session.wearablesSynced.awaitState(what = "wearables synced") { it }
    }

    protected fun skeletonFolders() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
        InventoryFolder(casualOutfitId, myOutfitsId, "Casual Outfit", -1, 1),
        InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
    )

    protected fun testHttp(sim: FakeSim): Http = object : Http {
        private var cofFetchCount = 0

        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs)

        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs)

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
                Llsd.toXml(mapOf("FetchInventoryDescendents2" to "https://sim.test/inv")).toByteArray(),
            )

            "https://sim.test/inv" -> {
                val req = Llsd.parseXml(body ?: ByteArray(0)) as Map<*, *>
                val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                val items = when (folderId) {
                    cofId -> {
                        cofFetchCount++
                        if (cofFetchCount == 1) {
                            listOf(
                                mapOf(
                                    "item_id" to cofShapeLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Classic Shape",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to 0,
                                    "asset_id" to shapeTargetId,
                                ),
                                mapOf(
                                    "item_id" to cofOldHudLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Old AO HUD",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to oldHudTargetId,
                                ),
                                mapOf(
                                    "item_id" to cofTattooLinkId,
                                    "parent_id" to cofId,
                                    "name" to "BoM Tattoo",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to 14,
                                    "asset_id" to tattooTargetId,
                                ),
                            )
                        } else {
                            val baseLink = if (cofFetchCount >= 3) {
                                sim.awaitState(what = "base outfit link in COF") { f ->
                                    f.packets
                                        .filter { it.first == Msg.LinkInventoryItem }
                                        .mapNotNull { (_, payload) ->
                                            val r = WireReader(payload)
                                            r.uuid()
                                            r.uuid()
                                            r.u32()
                                            val targetFolder = r.uuid()
                                            r.uuid()
                                            val oldItem = r.uuid()
                                            val aType = r.s8()
                                            r.s8()
                                            val linkName = r.str1()
                                            if (targetFolder == cofId && aType == 25 && oldItem != casualOutfitId) {
                                                oldItem to linkName
                                            } else {
                                                null
                                            }
                                        }
                                        .lastOrNull()
                                }
                            } else {
                                null
                            }
                            listOf(
                                mapOf(
                                    "item_id" to cofShapeLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Classic Shape",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to 0,
                                    "asset_id" to shapeTargetId,
                                ),
                                mapOf(
                                    "item_id" to cofTattooLinkId,
                                    "parent_id" to cofId,
                                    "name" to "BoM Tattoo",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to 14,
                                    "asset_id" to tattooTargetId,
                                ),
                                mapOf(
                                    "item_id" to cofRingLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Gold Ring",
                                    "type" to 24,
                                    "inv_type" to 6,
                                    "flags" to 0,
                                    "asset_id" to newRingTargetId,
                                ),
                                mapOf(
                                    "item_id" to if (baseLink == null) cofBaseOutfitLinkId else UUID.randomUUID(),
                                    "parent_id" to cofId,
                                    "name" to (baseLink?.second ?: "Casual Outfit"),
                                    "type" to 25,
                                    "inv_type" to 8,
                                    "flags" to 0,
                                    "asset_id" to (baseLink?.first ?: casualOutfitId),
                                ),
                            )
                        }
                    }

                    casualOutfitId -> listOf(
                        mapOf(
                            "item_id" to outfitTattooLinkId,
                            "parent_id" to casualOutfitId,
                            "name" to "BoM Tattoo",
                            "type" to 24,
                            "inv_type" to 18,
                            "flags" to 14,
                            "asset_id" to tattooTargetId,
                        ),
                        mapOf(
                            "item_id" to outfitRingLinkId,
                            "parent_id" to casualOutfitId,
                            "name" to "Gold Ring",
                            "type" to 24,
                            "inv_type" to 6,
                            "flags" to 0,
                            "asset_id" to newRingTargetId,
                        ),
                    )

                    else -> emptyList()
                }
                val categories = skeletonFolders()
                    .filter { it.parentId == folderId }
                    .map {
                        mapOf(
                            "category_id" to it.id,
                            "parent_id" to folderId,
                            "name" to it.name,
                            "type_default" to it.typeDefault,
                            "version" to 1,
                        )
                    }
                val resp = mapOf(
                    "folders" to listOf(
                        mapOf(
                            "folder_id" to folderId,
                            "owner_id" to UUID(0, 1),
                            "version" to 1,
                            "descendents" to categories.size + items.size,
                            "categories" to categories,
                            "items" to items,
                        ),
                    ),
                )
                HttpResponse(200, Llsd.toXml(resp).toByteArray())
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    protected fun buildLogin(sim: FakeSim) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = skeletonFolders(),
        mfaHash = null,
        raw = emptyMap(),
    )

    protected fun buildAgentWearablesUpdatePacket(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        wearables: List<Triple<UUID, UUID, Int>>,
    ): Outgoing {
        val w = WireWriter()
        w.uuid(agentId).uuid(sessionId).u32(serialNum)
        w.u8(wearables.size)
        for ((itemId, assetId, wearableType) in wearables) {
            w.uuid(itemId).uuid(assetId).u8(wearableType)
        }
        return Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), reliable = true)
    }

    /**
     * Deliver the simulator's initial `AgentWearablesUpdate` (shape only) and wait until it is
     * applied. `ViewerSession.wearItem` refuses to run before this sync (it would transmit
     * `AgentIsNowWearing` without knowing the mandatory body parts), and FakeSim does not
     * answer `AgentWearablesRequest`, so tests that wear items must seed it.
     */
    protected suspend fun syncInitialWearables(sim: FakeSim, session: ViewerSession) {
        sim.inject(
            buildAgentWearablesUpdatePacket(
                agentId = sim.agent,
                sessionId = UUID.randomUUID(),
                serialNum = 1L,
                wearables = listOf(Triple(shapeTargetId, shapeAssetId, WearableType.SHAPE.code)),
            ),
        )
        val _ = session.wornWearables.awaitState(what = "SHAPE worn") { WearableType.SHAPE in it }
    }

    protected fun decodeAgentIsNowWearing(body: ByteArray): List<Pair<UUID, Int>> {
        val r = WireReader(body)
        r.uuid() // agentId
        r.uuid() // sessionId
        val count = r.u8()
        return List(count) { r.uuid() to r.u8() }
    }

    protected fun decodeAgentWearablesUpdate(body: ByteArray): List<Triple<UUID, UUID, Int>> {
        val r = WireReader(body)
        r.uuid() // agentId
        r.uuid() // sessionId
        r.u32() // serialNum
        val count = r.u8()
        return List(count) { Triple(r.uuid(), r.uuid(), r.u8()) }
    }

    protected fun decodeRezAttachment(body: ByteArray): Pair<UUID, Int> {
        val r = WireReader(body)
        r.uuid() // agentId
        r.uuid() // sessionId
        val itemId = r.uuid()
        r.uuid() // ownerId
        val attachPt = r.u8()
        return itemId to attachPt
    }

    protected fun decodeRemoveInventoryItem(body: ByteArray): List<UUID> {
        val r = WireReader(body)
        r.uuid() // agentId
        r.uuid() // sessionId
        val count = r.u8()
        return List(count) { r.uuid() }
    }

    protected fun gestureAssetPayload(trigger: String): ByteArray = "2\n0\n0\n$trigger\n\n0\n".toByteArray(Charsets.UTF_8)

    protected fun decodeChatFromViewerMessages(sim: FakeSim): List<Pair<Int, String>> = sim.packets
        .filter { (msgId, _) -> msgId == Msg.ChatFromViewer }
        .map { (_, body) ->
            val r = WireReader(body)
            val _ = r.uuid()
            val _ = r.uuid()
            val msg = r.str2()
            val _ = r.u8()
            val channel = r.s32()
            channel to msg
        }

    protected fun decodeRezMultipleAttachments(body: ByteArray): List<UUID> {
        val r = WireReader(body)
        val _ = r.uuid()
        val _ = r.uuid()
        val _ = r.uuid()
        val _ = r.u8()
        val _ = r.bool()
        val count = r.u8()
        return List(count) {
            val itemId = r.uuid()
            val _ = r.uuid()
            val _ = r.u8()
            val _ = r.u32()
            val _ = r.u32()
            val _ = r.u32()
            val _ = r.u32()
            val _ = r.str1()
            val _ = r.str1()
            itemId
        }
    }

    protected fun decodeLinkInventoryItemTarget(body: ByteArray): UUID {
        val r = WireReader(body)
        val _ = r.uuid()
        val _ = r.uuid()
        val _ = r.u32()
        val _ = r.uuid()
        val _ = r.uuid()
        return r.uuid()
    }

    protected fun assertArrayEquals(message: String, expected: IntArray, actual: IntArray) {
        assertTrue("$message: expected=${expected.contentToString()} actual=${actual.contentToString()}", expected.contentEquals(actual))
    }
}
