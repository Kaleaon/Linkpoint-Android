package app.linkpoint.core

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.PARAMS_RENDER_MATERIAL
import app.linkpoint.core.scene.parseRenderMaterialParams
import app.linkpoint.core.scene.renderMaterialPayload
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/**
 * Byte-exact encoding of the object-edit builders (message_template.msg:
 * ObjectAdd Medium 1, ObjectExtraParams Low 99, ObjectDelete Low 89 — all
 * Zerocoded). These builders are what the live 0x80 probe drives; the layout
 * is pinned here so a field-order slip fails in the unit suite, not on the grid.
 */
class ObjectMessagesTest {
    private val agent = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val session = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
    private val nullUuid = UUID(0, 0)

    @Test fun objectAddDefaultsAreTheBuildFloatersBox() {
        val out = Messages.objectAdd(agent, session, rayEndX = 130f, rayEndY = 128f, rayEndZ = 25f)
        assertEquals(Msg.ObjectAdd, out.id)
        assertTrue(out.reliable)
        val r = WireReader(out.body)
        assertEquals(agent, r.uuid())
        assertEquals(session, r.uuid())
        assertEquals(nullUuid, r.uuid()) // GroupID
        assertEquals(9, r.u8()) // PCode: prim
        assertEquals(3, r.u8()) // Material: wood
        assertEquals(0L, r.u32()) // AddFlags
        assertEquals(16, r.u8()) // PathCurve: straight
        assertEquals(0, r.u8()) // ProfileCurve: square
        assertEquals(0, r.u16()) // PathBegin
        assertEquals(100, r.u16()) // PathEnd: full
        assertEquals(100, r.u8()) // PathScaleX
        assertEquals(100, r.u8()) // PathScaleY
        assertEquals(0, r.u8()) // PathShearX
        assertEquals(0, r.u8()) // PathShearY
        assertEquals(0, r.u8()) // PathTwist
        assertEquals(0, r.u8()) // PathTwistBegin
        assertEquals(0, r.u8()) // PathRadiusOffset
        assertEquals(0, r.u8()) // PathTaperX
        assertEquals(0, r.u8()) // PathTaperY
        assertEquals(67, r.u8()) // PathRevolutions: ~1.0 in 0.015 quanta
        assertEquals(0, r.u8()) // PathSkew
        assertEquals(0, r.u16()) // ProfileBegin
        assertEquals(100, r.u16()) // ProfileEnd: full
        assertEquals(0, r.u16()) // ProfileHollow
        assertEquals(1, r.u8()) // BypassRaycast
        assertEquals(0f, r.f32(), 0f)
        assertEquals(0f, r.f32(), 0f)
        assertEquals(0f, r.f32(), 0f) // RayStart
        assertEquals(130f, r.f32(), 0f)
        assertEquals(128f, r.f32(), 0f)
        assertEquals(25f, r.f32(), 0f) // RayEnd
        assertEquals(nullUuid, r.uuid()) // RayTargetID
        assertEquals(0, r.u8()) // RayEndIsIntersection
        assertEquals(0.5f, r.f32(), 0f)
        assertEquals(0.5f, r.f32(), 0f)
        assertEquals(0.5f, r.f32(), 0f) // Scale
        assertEquals(0f, r.f32(), 0f)
        assertEquals(0f, r.f32(), 0f)
        assertEquals(0f, r.f32(), 0f) // Rotation
        assertEquals(0, r.u8()) // State
        assertEquals(0, r.remaining)
    }

    @Test fun objectExtraParamsCarriesTheRenderMaterialPayload() {
        val material = UUID.fromString("12345678-1234-4123-8123-123456789abc")
        val payload = renderMaterialPayload(listOf(material, material))
        assertEquals(listOf(material, material), parseRenderMaterialParams(payload)) // encoder/decoder round-trip
        val out = Messages.objectExtraParams(agent, session, 42L, PARAMS_RENDER_MATERIAL, true, payload)
        assertEquals(Msg.ObjectExtraParams, out.id)
        assertTrue(out.reliable)
        val r = WireReader(out.body)
        assertEquals(agent, r.uuid())
        assertEquals(session, r.uuid())
        assertEquals(1, r.u8()) // one ObjectData block
        assertEquals(42L, r.u32()) // ObjectLocalID
        assertEquals(0x80, r.u16()) // ParamType: PARAMS_RENDER_MATERIAL
        assertTrue(r.bool()) // ParamInUse
        assertEquals(payload.size.toLong(), r.u32()) // ParamSize
        assertEquals(payload.size, r.u8()) // ParamData Variable 1 length
        assertArrayEquals(payload, r.bytes(payload.size))
        assertEquals(0, r.remaining)
    }

    @Test fun objectDeleteListsLocalIds() {
        val out = Messages.objectDelete(agent, session, listOf(7L, 8L))
        assertEquals(Msg.ObjectDelete, out.id)
        assertTrue(out.reliable)
        val r = WireReader(out.body)
        assertEquals(agent, r.uuid())
        assertEquals(session, r.uuid())
        assertFalse(r.bool()) // Force
        assertEquals(2, r.u8())
        assertEquals(7L, r.u32())
        assertEquals(8L, r.u32())
        assertEquals(0, r.remaining)
    }

    @Test fun rezRestoreToWorldWireLayoutMatchesLow425Unencoded() {
        val itemId = UUID.fromString("aaaaaaaa-1111-4222-8333-444444444444")
        val folderId = UUID.fromString("bbbbbbbb-1111-4222-8333-444444444444")
        val assetId = UUID.fromString("cccccccc-1111-4222-8333-444444444444")
        val itemGroupId = UUID.fromString("dddddddd-1111-4222-8333-444444444444")
        val creatorId = UUID.fromString("eeeeeeee-1111-4222-8333-444444444444")
        val ownerId = UUID.fromString("ffffffff-1111-4222-8333-444444444444")
        val lastOwnerId = UUID.fromString("12121212-1111-4222-8333-444444444444")
        val txId = UUID.fromString("34343434-1111-4222-8333-444444444444")
        val baseMask = 0x7FFFFFFFL
        val ownerMask = 0x0008E000L
        val groupMask = 0x00004000L
        val everyoneMask = 0x00000000L
        val nextOwnerMask = 0x00082000L
        val flags = 0x00000002
        val saleType = 2
        val salePrice = 150
        val creationDate = 1712345678
        val name = "Skybridge Courtyard Gazebo"
        val description = "Auto-returned build"

        val out = Messages.rezRestoreToWorld(
            agentId = agent,
            sessionId = session,
            itemId = itemId,
            folderId = folderId,
            assetId = assetId,
            invType = 6,
            assetType = 6,
            name = name,
            description = description,
            itemGroupId = itemGroupId,
            creatorId = creatorId,
            ownerId = ownerId,
            lastOwnerId = lastOwnerId,
            baseMask = baseMask,
            ownerMask = ownerMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
            nextOwnerMask = nextOwnerMask,
            groupOwned = true,
            flags = flags,
            saleType = saleType,
            salePrice = salePrice,
            creationDate = creationDate,
            transactionId = txId,
        )

        // Msg.RezRestoreToWorld = low(425) = 0xFFFF01A9, reliable, unencoded (zeroCoded = false)
        assertEquals(Msg.RezRestoreToWorld, out.id)
        assertEquals(0xFFFF0000.toInt() or 425, out.id)
        assertTrue(out.reliable)
        assertFalse("RezRestoreToWorld is Unencoded in message_template.msg", out.zeroCoded)

        val expectedCrc = InventoryItem.computeCrc32(
            itemId = itemId,
            parentId = folderId,
            creatorId = creatorId,
            ownerId = ownerId,
            lastOwnerId = lastOwnerId,
            groupId = itemGroupId,
            baseMask = baseMask,
            ownerMask = ownerMask,
            everyoneMask = everyoneMask,
            groupMask = groupMask,
            nextOwnerMask = nextOwnerMask,
            assetId = assetId,
            assetType = 6,
            invType = 6,
            flags = flags,
            salePrice = salePrice,
            saleType = saleType,
            creationDate = creationDate,
        )

        val r = WireReader(out.body)
        // AgentData: AgentID + SessionID only (no GroupID, no RezData)
        assertEquals(agent, r.uuid())
        assertEquals(session, r.uuid())
        // InventoryData: 21 fields in exact message_template.msg order
        assertEquals(itemId, r.uuid()) // 1. ItemID
        assertEquals(folderId, r.uuid()) // 2. FolderID
        assertEquals(creatorId, r.uuid()) // 3. CreatorID
        assertEquals(ownerId, r.uuid()) // 4. OwnerID
        assertEquals(itemGroupId, r.uuid()) // 5. GroupID
        assertEquals(baseMask, r.u32()) // 6. BaseMask
        assertEquals(ownerMask, r.u32()) // 7. OwnerMask
        assertEquals(groupMask, r.u32()) // 8. GroupMask
        assertEquals(everyoneMask, r.u32()) // 9. EveryoneMask
        assertEquals(nextOwnerMask, r.u32()) // 10. NextOwnerMask
        assertTrue(r.bool()) // 11. GroupOwned
        assertEquals(txId, r.uuid()) // 12. TransactionID
        assertEquals(6, r.u8()) // 13. Type
        assertEquals(6, r.u8()) // 14. InvType
        assertEquals(flags.toLong(), r.u32()) // 15. Flags
        assertEquals(saleType, r.u8()) // 16. SaleType
        assertEquals(salePrice, r.s32()) // 17. SalePrice
        assertEquals(name, r.str1()) // 18. Name
        assertEquals(description, r.str1()) // 19. Description
        assertEquals(creationDate, r.s32()) // 20. CreationDate
        assertEquals(expectedCrc, r.u32()) // 21. CRC
        assertEquals(0, r.remaining)
    }
}
