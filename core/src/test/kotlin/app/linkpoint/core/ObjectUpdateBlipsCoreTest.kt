package app.linkpoint.core

import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.ObjectUpdateBlip
import app.linkpoint.core.scene.ObjectUpdateBlipBuffer
import app.linkpoint.core.scene.ObjectUpdateBlipKind
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.parseOverridePayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Behavioral tests for [ObjectUpdateBlip], [ObjectUpdateBlipBuffer], and [SceneStore]
 * object update blip capture (Show Object Updates diagnostic overlay).
 */
class ObjectUpdateBlipsCoreTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun cachedPacket(
        localId: Long,
        crc: Long = 0L,
        flags: Long = 0L,
    ): ByteArray = WireWriter()
        .u64(0)
        .u16(0)
        .u8(1)
        .u32(localId)
        .u32(crc)
        .u32(flags)
        .toByteArray()

    @Test
    fun disabledCaptureRecordsZeroBlipsAcrossAllPacketTypesAndOverrides() {
        val store = SceneStore()
        // captureObjectUpdateBlips defaults to false.
        val fullId = UUID(1L, 100L)
        val _ = store.process(
            Received(Msg.ObjectUpdate, ObjectPackets.full(ObjectSpec(100L, fullId = fullId, position = Vec3(10f, 20f, 30f)))),
        )
        val _ = store.process(
            Received(Msg.ImprovedTerseObjectUpdate, ObjectPackets.terse(100L, Vec3(11f, 21f, 31f))),
        )
        val _ = store.process(Received(Msg.ObjectUpdateCached, cachedPacket(100L, crc = 42L)))
        store.applyOverride(parseOverridePayload("{'id':i100,'te':[i0],'od':[{'r':r0.5}]}".toByteArray(Charsets.UTF_8)))
        val _ = store.process(Received(Msg.KillObject, ObjectPackets.kill(listOf(100L))))

        val active = mutableListOf<ObjectUpdateBlip>()
        val _ = store.collectActiveObjectUpdateBlips(System.nanoTime(), active)
        assertTrue("Expected zero blips while captureObjectUpdateBlips is false", active.isEmpty())
    }

    @Test
    fun enabledCaptureMapsPacketsAndOverridesToExpectedKindsAndWorldPositions() {
        val store = SceneStore()
        store.captureObjectUpdateBlips = true
        val fullId = UUID(2L, 200L)

        // 1. ObjectUpdate -> FULL (red) at object position.
        val _ = store.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(200L, fullId = fullId, position = Vec3(10f, 20f, 30f))),
            ),
        )
        // 2. ImprovedTerseObjectUpdate -> TERSE (blue) at updated position.
        val _ = store.process(
            Received(Msg.ImprovedTerseObjectUpdate, ObjectPackets.terse(200L, Vec3(15f, 25f, 35f))),
        )
        // 3. ObjectUpdateCached (NeedsFull) for known object -> FULL (red) at current world position.
        val _ = store.process(Received(Msg.ObjectUpdateCached, cachedPacket(200L, crc = 99L)))
        // 4. PBR material override -> MATERIAL_OVERRIDE (cyan) at current world position.
        store.applyOverride(parseOverridePayload("{'id':i200,'te':[i0],'od':[{'r':r0.3}]}".toByteArray(Charsets.UTF_8)))
        // 5. KillObject for known object -> KILL (green) at last known world position before removal.
        //    KillObject for unknown localId (9999L) -> ignored.
        val _ = store.process(Received(Msg.KillObject, ObjectPackets.kill(listOf(200L, 9999L))))

        val active = mutableListOf<ObjectUpdateBlip>()
        val _ = store.collectActiveObjectUpdateBlips(System.nanoTime(), active)
        assertEquals(5, active.size)

        assertEquals(ObjectUpdateBlipKind.FULL, active[0].kind)
        assertEquals(10f, active[0].x, 0.05f)
        assertEquals(20f, active[0].y, 0.05f)
        assertEquals(30f, active[0].z, 0.05f)

        assertEquals(ObjectUpdateBlipKind.TERSE, active[1].kind)
        assertEquals(15f, active[1].x, 0.05f)
        assertEquals(25f, active[1].y, 0.05f)
        assertEquals(35f, active[1].z, 0.05f)

        assertEquals(ObjectUpdateBlipKind.FULL, active[2].kind)
        assertEquals(15f, active[2].x, 0.05f)
        assertEquals(25f, active[2].y, 0.05f)
        assertEquals(35f, active[2].z, 0.05f)

        assertEquals(ObjectUpdateBlipKind.MATERIAL_OVERRIDE, active[3].kind)
        assertEquals(15f, active[3].x, 0.05f)
        assertEquals(25f, active[3].y, 0.05f)
        assertEquals(35f, active[3].z, 0.05f)

        assertEquals(ObjectUpdateBlipKind.KILL, active[4].kind)
        assertEquals(15f, active[4].x, 0.05f)
        assertEquals(25f, active[4].y, 0.05f)
        assertEquals(35f, active[4].z, 0.05f)

        // clearObjectUpdateBlips empties the buffer.
        store.clearObjectUpdateBlips()
        val _ = store.collectActiveObjectUpdateBlips(System.nanoTime(), active)
        assertTrue(active.isEmpty())
    }

    @Test
    fun sceneStoreClearAlsoClearsObjectUpdateBlips() {
        val store = SceneStore()
        store.captureObjectUpdateBlips = true
        val _ = store.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(ObjectSpec(300L, fullId = UUID(3L, 300L), position = Vec3(1f, 2f, 3f))),
            ),
        )
        val active = mutableListOf<ObjectUpdateBlip>()
        val _ = store.collectActiveObjectUpdateBlips(System.nanoTime(), active)
        assertEquals(1, active.size)

        store.clear()
        val _ = store.collectActiveObjectUpdateBlips(System.nanoTime(), active)
        assertTrue(active.isEmpty())
    }

    @Test
    fun blipRisesAtTwoMetersPerSecondFadesOutAndExpiresAfterTwoSeconds() {
        val t0 = 1_000_000_000L
        val buffer = ObjectUpdateBlipBuffer(capacity = 16)
        buffer.record(
            x = 12f,
            y = 34f,
            z = 50f,
            kind = ObjectUpdateBlipKind.TERSE,
            nowNanos = t0,
        )

        val out = mutableListOf<ObjectUpdateBlip>()
        // At t = 0.0s: z = 50m, full alpha = 0.95f.
        val _ = buffer.collectActive(t0, out)
        assertEquals(1, out.size)
        assertEquals(50f, out[0].resolveWorldZ(t0), 1e-4f)
        assertEquals(0.95f, out[0].resolveAlpha(t0), 1e-4f)

        // At t = 1.0s: rises by 2.0m -> z = 52m, still full alpha before 75% fade start.
        val t1s = t0 + 1_000_000_000L
        val _ = buffer.collectActive(t1s, out)
        assertEquals(1, out.size)
        assertEquals(52f, out[0].resolveWorldZ(t1s), 1e-4f)
        assertEquals(0.95f, out[0].resolveAlpha(t1s), 1e-4f)

        // At t = 1.75s: rises by 3.5m -> z = 53.5m, halfway through final 25% fade -> half alpha.
        val tFadeMid = t0 + 1_750_000_000L
        val _ = buffer.collectActive(tFadeMid, out)
        assertEquals(1, out.size)
        assertEquals(53.5f, out[0].resolveWorldZ(tFadeMid), 1e-4f)
        assertEquals(0.95f * 0.5f, out[0].resolveAlpha(tFadeMid), 1e-4f)

        // At t = 2.0s: expired and pruned from active results.
        val t2s = t0 + ObjectUpdateBlip.LIFETIME_NANOS
        val _ = buffer.collectActive(t2s, out)
        assertTrue("Blip must expire at exactly 2.0 seconds", out.isEmpty())
    }

    @Test
    fun ringBufferDropsOldestEntriesWhenBurstExceeds512Cap() {
        val t0 = 5_000_000_000L
        val buffer = ObjectUpdateBlipBuffer(capacity = ObjectUpdateBlip.MAX_ACTIVE_BLIPS)
        for (i in 1..600) {
            buffer.record(
                x = i.toFloat(),
                y = 0f,
                z = 25f,
                kind = ObjectUpdateBlipKind.entries[i % ObjectUpdateBlipKind.entries.size],
                nowNanos = t0 + i.toLong(),
            )
        }

        val out = mutableListOf<ObjectUpdateBlip>()
        val _ = buffer.collectActive(t0 + 1000L, out)
        assertEquals(ObjectUpdateBlip.MAX_ACTIVE_BLIPS, out.size)
        // Oldest 88 entries (1..88) were overwritten; remaining are 89..600 in chronological order.
        assertEquals(89f, out.first().x, 1e-4f)
        assertEquals(600f, out.last().x, 1e-4f)
    }
}
