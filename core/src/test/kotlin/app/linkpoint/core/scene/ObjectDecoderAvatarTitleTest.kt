package app.linkpoint.core.scene

import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class ObjectDecoderAvatarTitleTest {

    @Test
    fun `parseAvatarTitle extracts multi-word Title and ignores blank or unrelated NameValues`() {
        val payload = "FirstName STRING RW SV Maya\nTitle STRING RW SV Linkpoint Builders\nAttachItemID STRING RW SV 11111111-1111-1111-1111-111111111111\u0000"
        assertEquals("Linkpoint Builders", ObjectDecoder.parseAvatarTitle(payload))
        assertEquals("Linkpoint Builders", ObjectDecoder.parseAvatarTitle(payload.toByteArray(Charsets.UTF_8)))
        assertNull(ObjectDecoder.parseAvatarTitle("Title STRING RW SV   \n"))
        assertNull(ObjectDecoder.parseAvatarTitle("TitleExtra STRING RW SV Ignored"))
    }

    @Test
    fun `ObjectUpdate populates avatarGroupTitle for avatars and ignores non-avatar Title`() {
        val avatarId = UUID(1L, 10L)
        val primId = UUID(2L, 20L)
        val avatarPacket = buildObjectUpdate(
            localId = 501L,
            fullId = avatarId,
            pcode = PCode.AVATAR,
            nameValue = "Title STRING RW SV VIP Circle\u0000",
        )
        val primPacket = buildObjectUpdate(
            localId = 502L,
            fullId = primId,
            pcode = PCode.PRIM,
            nameValue = "Title STRING RW SV Not An Avatar\u0000",
        )

        val avatarObj = (ObjectDecoder.decode(Msg.ObjectUpdate, avatarPacket).single() as ObjectChange.Full).obj
        val primObj = (ObjectDecoder.decode(Msg.ObjectUpdate, primPacket).single() as ObjectChange.Full).obj

        assertTrue(avatarObj.isAvatar)
        assertEquals("VIP Circle", avatarObj.avatarGroupTitle)
        assertNull(primObj.avatarGroupTitle)
    }

    @Test
    fun `ObjectUpdateCompressed populates avatarGroupTitle for avatars and ignores non-avatar Title`() {
        val avatarPacket = buildObjectUpdateCompressed(
            localId = 601L,
            fullId = UUID(3L, 30L),
            pcode = PCode.AVATAR,
            nameValue = "Title STRING RW SV Neon Club Host",
        )
        val primPacket = buildObjectUpdateCompressed(
            localId = 602L,
            fullId = UUID(4L, 40L),
            pcode = PCode.PRIM,
            nameValue = "Title STRING RW SV Chair Title",
        )

        val avatarObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, avatarPacket).single() as ObjectChange.Full).obj
        val primObj = (ObjectDecoder.decode(Msg.ObjectUpdateCompressed, primPacket).single() as ObjectChange.Full).obj

        assertEquals("Neon Club Host", avatarObj.avatarGroupTitle)
        assertNull(primObj.avatarGroupTitle)
    }

    @Test
    fun `SceneStore preserves avatarGroupTitle across partial ObjectUpdate without NameValue`() {
        val store = SceneStore()
        val avatarId = UUID(5L, 50L)

        val initial = buildObjectUpdate(
            localId = 701L,
            fullId = avatarId,
            pcode = PCode.AVATAR,
            nameValue = "Title STRING RW SV VIP Circle\u0000",
        )
        val _ = store.process(Received(Msg.ObjectUpdate, initial))
        assertEquals("VIP Circle", store.get(701L)?.avatarGroupTitle)

        // Subsequent partial ObjectUpdate omits NameValue bytes.
        val partial = buildObjectUpdate(
            localId = 701L,
            fullId = avatarId,
            pcode = PCode.AVATAR,
            nameValue = "",
        )
        val _ = store.process(Received(Msg.ObjectUpdate, partial))
        assertEquals("VIP Circle", store.get(701L)?.avatarGroupTitle)

        // Explicit new Title replaces the preserved title.
        val updated = buildObjectUpdate(
            localId = 701L,
            fullId = avatarId,
            pcode = PCode.AVATAR,
            nameValue = "Title STRING RW SV Club DJ\u0000",
        )
        val _ = store.process(Received(Msg.ObjectUpdate, updated))
        assertEquals("Club DJ", store.get(701L)?.avatarGroupTitle)
    }

    @Test
    fun `ObjectUpdate populates ownerId from non-nil soundOwner and normalizes nil UUID`() {
        val objId = UUID(6L, 60L)
        val ownerId = UUID(7L, 70L)
        val withOwner = buildObjectUpdate(
            localId = 801L,
            fullId = objId,
            pcode = PCode.PRIM,
            nameValue = "",
            soundOwner = ownerId,
        )
        val withNilOwner = buildObjectUpdate(
            localId = 802L,
            fullId = UUID(6L, 61L),
            pcode = PCode.PRIM,
            nameValue = "",
            soundOwner = UUID(0L, 0L),
        )

        val ownedObj = (ObjectDecoder.decode(Msg.ObjectUpdate, withOwner).single() as ObjectChange.Full).obj
        val unownedObj = (ObjectDecoder.decode(Msg.ObjectUpdate, withNilOwner).single() as ObjectChange.Full).obj

        assertEquals(ownerId, ownedObj.ownerId)
        assertNull(unownedObj.ownerId)
    }

    @Test
    fun `SceneStore preserves ownerId across ObjectChange Full without ownerId`() {
        val store = SceneStore()
        val objId = UUID(8L, 80L)
        val owner1 = UUID(9L, 90L)
        val owner2 = UUID(9L, 91L)

        val initial = buildObjectUpdate(
            localId = 901L,
            fullId = objId,
            pcode = PCode.PRIM,
            nameValue = "",
            soundOwner = owner1,
        )
        val _ = store.process(Received(Msg.ObjectUpdate, initial))
        assertEquals(owner1, store.get(901L)?.ownerId)

        // Subsequent full update for same fullId omits owner (nil UUID): owner1 must be preserved.
        val replacementWithoutOwner = buildObjectUpdate(
            localId = 901L,
            fullId = objId,
            pcode = PCode.PRIM,
            nameValue = "",
            soundOwner = UUID(0L, 0L),
        )
        val _ = store.process(Received(Msg.ObjectUpdate, replacementWithoutOwner))
        assertEquals(owner1, store.get(901L)?.ownerId)

        // Subsequent full update with a new explicit owner replaces the preserved owner.
        val replacementWithNewOwner = buildObjectUpdate(
            localId = 901L,
            fullId = objId,
            pcode = PCode.PRIM,
            nameValue = "",
            soundOwner = owner2,
        )
        val _ = store.process(Received(Msg.ObjectUpdate, replacementWithNewOwner))
        assertEquals(owner2, store.get(901L)?.ownerId)
    }

    private fun buildObjectUpdate(
        localId: Long,
        fullId: UUID,
        pcode: Int,
        nameValue: String,
        soundId: UUID = UUID(0L, 0L),
        soundOwner: UUID = UUID(0L, 0L),
    ): ByteArray {
        val w = WireWriter()
        w.u64(0L) // regionHandle
        w.u16(0) // timeDilation
        w.u8(1) // object count
        w.u32(localId)
        w.u8(0) // state
        w.uuid(fullId)
        w.u32(1L) // crc
        w.u8(pcode)
        w.u8(PhysicalMaterial.WOOD)
        w.u8(ClickAction.TOUCH)
        w.vec3(0.5f, 0.5f, 1.8f) // scale
        w.bin1(ByteArray(0)) // motion
        w.u32(0L) // parent
        w.u32(0L) // flags
        w.u8(0) // pathCurve
        w.u8(0) // profileCurve
        w.u16(0) // pathBegin
        w.u16(0) // pathEnd
        w.u8(0) // pathScaleX
        w.u8(0) // pathScaleY
        w.u8(0) // shearX
        w.u8(0) // shearY
        w.u8(0) // twist
        w.u8(0) // twistBegin
        w.u8(0) // radius
        w.u8(0) // taperX
        w.u8(0) // taperY
        w.u8(0) // revolutions
        w.u8(0) // skew
        w.u16(0) // profileBegin
        w.u16(0) // profileEnd
        w.u16(0) // hollow
        w.bin2(ByteArray(0)) // te
        w.bin1(ByteArray(0)) // ta
        w.bin2(nameValue.toByteArray(Charsets.UTF_8)) // nameValue
        w.bin2(ByteArray(0)) // data
        w.str1("") // text
        w.bytes(byteArrayOf(0, 0, 0, 0)) // textColor
        w.str1("") // mediaUrl
        w.bin1(ByteArray(0)) // ps
        w.bin1(ByteArray(0)) // extra
        w.uuid(soundId) // soundId
        w.uuid(soundOwner) // soundOwner
        w.f32(0f) // soundGain
        w.u8(0) // soundFlags
        w.f32(0f) // soundRadius
        w.u8(0) // jointType
        w.vec3(0f, 0f, 0f)
        w.vec3(0f, 0f, 0f)
        return w.toByteArray()
    }

    private fun buildObjectUpdateCompressed(
        localId: Long,
        fullId: UUID,
        pcode: Int,
        nameValue: String,
    ): ByteArray {
        val nvBytes = nameValue.toByteArray(Charsets.UTF_8)
        val payloadBuf = ByteBuffer.allocate(256 + nvBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        // UUID is big-endian in SL wire format
        payloadBuf.order(ByteOrder.BIG_ENDIAN)
        payloadBuf.putLong(fullId.mostSignificantBits)
        payloadBuf.putLong(fullId.leastSignificantBits)
        payloadBuf.order(ByteOrder.LITTLE_ENDIAN)
        payloadBuf.putInt(localId.toInt())
        payloadBuf.put(pcode.toByte())
        payloadBuf.put(0) // state
        payloadBuf.putInt(1) // crc
        payloadBuf.put(PhysicalMaterial.WOOD.toByte())
        payloadBuf.put(ClickAction.TOUCH.toByte())
        payloadBuf.putFloat(0.5f)
        payloadBuf.putFloat(0.5f)
        payloadBuf.putFloat(1.8f) // scale
        payloadBuf.putFloat(10f)
        payloadBuf.putFloat(10f)
        payloadBuf.putFloat(25f) // pos
        payloadBuf.putFloat(0f)
        payloadBuf.putFloat(0f)
        payloadBuf.putFloat(0f) // rot
        payloadBuf.putInt(0x100) // flags: has NameValue
        // ownerId (16 bytes)
        payloadBuf.putLong(0L)
        payloadBuf.putLong(0L)
        // extraParams count = 0
        payloadBuf.put(0)
        // cstring NameValue
        payloadBuf.put(nvBytes)
        payloadBuf.put(0)
        // prim geometry fields
        payloadBuf.put(0) // pathCurve
        payloadBuf.putShort(0) // pathBegin
        payloadBuf.putShort(0) // pathEnd
        payloadBuf.put(0) // sx
        payloadBuf.put(0) // sy
        payloadBuf.put(0) // shx
        payloadBuf.put(0) // shy
        payloadBuf.put(0) // tw
        payloadBuf.put(0) // twb
        payloadBuf.put(0) // ro
        payloadBuf.put(0) // tx
        payloadBuf.put(0) // ty
        payloadBuf.put(0) // rev
        payloadBuf.put(0) // sk
        payloadBuf.put(0) // profileCurve
        payloadBuf.putShort(0) // pb
        payloadBuf.putShort(0) // pe
        payloadBuf.putShort(0) // ph
        payloadBuf.putInt(0) // teLen
        val data = ByteArray(payloadBuf.position())
        payloadBuf.flip()
        payloadBuf.get(data)

        val w = WireWriter()
        w.u64(0L) // regionHandle
        w.u16(0) // timeDilation
        w.u8(1) // count
        w.u32(0L) // updateFlags
        w.bin2(data)
        return w.toByteArray()
    }
}
