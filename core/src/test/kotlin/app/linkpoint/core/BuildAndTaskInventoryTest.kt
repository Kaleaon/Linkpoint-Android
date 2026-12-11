package app.linkpoint.core

import app.linkpoint.core.model.TaskInventoryParser
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildAndTaskInventoryTest {
    @Test
    fun textureEntrySerializeRoundTripsDefaultAndPerFaceOverrides() {
        val texDefault = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val texFace2 = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val defFace = FaceAppearance(
            textureId = texDefault,
            color = floatArrayOf(0.8f, 0.5f, 0.2f, 1.0f),
            repeatU = 2.5f,
            repeatV = 1.25f,
            glow = 0.2f,
            offsetU = 0.1f,
            offsetV = -0.25f,
            rotation = 0.5f,
            fullbright = false,
        )
        val face2 = FaceAppearance(
            textureId = texFace2,
            color = floatArrayOf(0.2f, 0.9f, 0.4f, 0.7f),
            repeatU = 4.0f,
            repeatV = 3.0f,
            glow = 0.75f,
            offsetU = -0.5f,
            offsetV = 0.5f,
            rotation = 1.5f,
            fullbright = true,
        )
        val te = TextureEntry(defFace, mapOf(2 to face2))
        val encoded = te.serialize()
        val parsed = TextureEntry.parse(encoded)
        assertNotNull(parsed)
        parsed!!

        assertEquals(texDefault, parsed.default.textureId)
        assertEquals(2.5f, parsed.default.repeatU, 1e-4f)
        assertEquals(1.25f, parsed.default.repeatV, 1e-4f)
        assertEquals(0.2f, parsed.default.glow, 0.01f)
        assertEquals(0.1f, parsed.default.offsetU, 1e-3f)
        assertEquals(-0.25f, parsed.default.offsetV, 1e-3f)
        assertFalse(parsed.default.fullbright)

        val parsedFace2 = parsed.face(2)
        assertEquals(texFace2, parsedFace2.textureId)
        assertEquals(4.0f, parsedFace2.repeatU, 1e-4f)
        assertEquals(3.0f, parsedFace2.repeatV, 1e-4f)
        assertEquals(0.75f, parsedFace2.glow, 0.01f)
        assertEquals(-0.5f, parsedFace2.offsetU, 1e-3f)
        assertEquals(0.5f, parsedFace2.offsetV, 1e-3f)
        assertTrue(parsedFace2.fullbright)
        assertEquals(0.2f, parsedFace2.color[0], 0.01f)
        assertEquals(0.9f, parsedFace2.color[1], 0.01f)
        assertEquals(0.4f, parsedFace2.color[2], 0.01f)
        assertEquals(0.7f, parsedFace2.color[3], 0.01f)
    }

    @Test
    fun textureEntrySerializeRoundTripsHighBakedFaceIndices40To44() {
        val defaultFace = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val highFaceTextures = mapOf(
            40 to UUID.fromString("40404040-0000-0000-0000-000000000040"),
            41 to UUID.fromString("41414141-0000-0000-0000-000000000041"),
            42 to UUID.fromString("42424242-0000-0000-0000-000000000042"),
            43 to UUID.fromString("43434343-0000-0000-0000-000000000043"),
            44 to UUID.fromString("44444444-0000-0000-0000-000000000044"),
            62 to UUID.fromString("62626262-0000-0000-0000-000000000062"),
        )
        val te = TextureEntry(
            defaultFace,
            highFaceTextures.mapValues { (_, texId) ->
                FaceAppearance(
                    textureId = texId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                )
            },
        )
        val encoded = te.serialize()
        val parsed = TextureEntry.parse(encoded)
        assertNotNull(parsed)
        parsed!!

        assertEquals(FaceAppearance.BLANK_ID, parsed.default.textureId)
        assertEquals(highFaceTextures.keys, parsed.explicitFaces)
        for ((faceIdx, expectedTex) in highFaceTextures) {
            assertEquals("Round-trip mismatch for face $faceIdx", expectedTex, parsed.face(faceIdx).textureId)
        }
    }

    @Test
    fun taskInventoryParserParsesScriptsNotecardsAndPermissions() {
        val scriptId = UUID.fromString("12345678-1234-1234-1234-1234567890ab")
        val noteId = UUID.fromString("abcdef01-2345-6789-abcd-ef0123456789")
        val assetId = UUID.fromString("99999999-8888-7777-6666-555555555555")
        val raw = """
            inv_object	0
            {
            	obj_id	00000000-0000-0000-0000-000000000001
            }
            inv_item	0
            {
            	item_id	$noteId
            	parent_id	00000000-0000-0000-0000-000000000001
            	type	notecard
            	inv_type	notecard
            	flags	00000000
            	name	Welcome Guide|
            	desc	Read me first|
            	asset_id	$assetId
            	owner_mask	7fffffff
            	next_mask	00008000
            }
            inv_item	0
            {
            	item_id	$scriptId
            	parent_id	00000000-0000-0000-0000-000000000001
            	type	lsltext
            	inv_type	lsl
            	flags	00000001
            	name	Alpha Script|
            	desc	Auto spin|
            	asset_id	00000000-0000-0000-0000-000000000000
            	owner_mask	7fffffff
            	next_mask	0000c000
            }
        """.trimIndent()

        val items = TaskInventoryParser.parse(raw)
        assertEquals(2, items.size)
        // Scripts sort ahead of non-scripts
        assertTrue(items[0].isScript)
        assertEquals("Alpha Script", items[0].name)
        assertEquals(10, items[0].assetType)
        assertEquals(null, items[0].assetId)
        assertEquals(0x0000c000L, items[0].nextOwnerMask)

        assertTrue(items[1].isNotecard)
        assertEquals("Welcome Guide", items[1].name)
        assertEquals("Read me first", items[1].description)
        assertEquals(assetId, items[1].assetId)
    }

    @Test
    fun objectBuildAndTaskInventoryMessagesEncodeAndDecode() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val objId = UUID.randomUUID()
        val itemId = UUID.randomUUID()

        val shapeOut = Messages.objectShape(agentId, sessionId, 42L, PrimParams(pathCurve = 32, profileCurve = 5, profileHollow = 0.5f))
        assertEquals(Msg.ObjectShape, shapeOut.id)
        val sr = WireReader(shapeOut.body)
        assertEquals(agentId, sr.uuid())
        assertEquals(sessionId, sr.uuid())
        assertEquals(1, sr.u8())
        assertEquals(42L, sr.u32())
        assertEquals(32, sr.u8())
        assertEquals(5, sr.u8())

        val flagOut = Messages.objectFlagUpdate(agentId, sessionId, 42L, usePhysics = true, isTemporary = false, isPhantom = true, castShadows = true)
        assertEquals(Msg.ObjectFlagUpdate, flagOut.id)
        val fr = WireReader(flagOut.body)
        fr.uuid(); fr.uuid()
        assertEquals(42L, fr.u32())
        assertTrue(fr.bool())
        assertFalse(fr.bool())
        assertTrue(fr.bool())
        assertTrue(fr.bool())

        val teBytes = TextureEntry(
            FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            emptyMap(),
        ).serialize()
        val imgOut = Messages.objectImage(agentId, sessionId, 42L, teBytes, "https://example.org")
        assertEquals(Msg.ObjectImage, imgOut.id)
        val ir = WireReader(imgOut.body)
        ir.uuid(); ir.uuid()
        assertEquals(1, ir.u8())
        assertEquals(42L, ir.u32())
        assertEquals("https://example.org", ir.str1())
        assertArrayEquals(teBytes, ir.bin2())

        val dupOut = Messages.objectDuplicate(agentId, sessionId, listOf(42L), Vec3(1f, 0f, 0f))
        assertEquals(Msg.ObjectDuplicate, dupOut.id)

        val replyTaskBytes = app.linkpoint.core.net.WireWriter()
            .uuid(objId).s16(7).str1("inv_test.txt").toByteArray()
        val replyTask = Messages.parse(Msg.ReplyTaskInventory, replyTaskBytes) as Incoming.ReplyTaskInventory
        assertEquals(objId, replyTask.taskId)
        assertEquals(7, replyTask.serial)
        assertEquals("inv_test.txt", replyTask.filename)

        val scriptReplyBytes = app.linkpoint.core.net.WireWriter()
            .uuid(objId).uuid(itemId).bool(true).bool(true).toByteArray()
        val scriptReply = Messages.parse(Msg.ScriptRunningReply, scriptReplyBytes) as Incoming.ScriptRunningReply
        assertEquals(objId, scriptReply.objectId)
        assertEquals(itemId, scriptReply.itemId)
        assertTrue(scriptReply.running)
        assertTrue(scriptReply.mono)
    }
}
