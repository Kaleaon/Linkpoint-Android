package app.linkpoint.core

import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaVisionSphereState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RlvaVisionSphereTest {

    @Test
    fun setSphereOriginParsesClampsAndReportsInGetStatus() {
        val engine = RlvaEngine().apply { enabled = true }
        val objId = UUID.fromString("00000000-0000-0000-0000-000000000001")

        val _ = engine.processCommand(objId, "Blindfold", "@setsphere=n,setsphere_origin:1=n")
        assertTrue(engine.visionSphereState().active)
        assertEquals(RlvaVisionSphereState.ORIGIN_CAMERA, engine.visionSphereState().origin)

        val effects = engine.processCommand(objId, "Blindfold", "@getstatus=42")
        val reply = effects.filterIsInstance<RlvaEffect.ReplyOnChannel>().single()
        assertEquals(42, reply.channel)
        assertTrue("Expected setsphere in status: ${reply.message}", reply.message.contains("setsphere"))
        assertTrue("Expected setsphere_origin:1 in status: ${reply.message}", reply.message.contains("setsphere_origin:1"))

        // Out-of-range values clamp cleanly into [0, 1].
        val _ = engine.processCommand(objId, "Blindfold", "@setsphere_origin:99=force")
        assertEquals(RlvaVisionSphereState.ORIGIN_CAMERA, engine.visionSphereState().origin)
        val _ = engine.processCommand(objId, "Blindfold", "@setsphere_origin:-5=force")
        assertEquals(RlvaVisionSphereState.ORIGIN_AVATAR, engine.visionSphereState().origin)

        // Clearing releases the sphere and resets origin to default (avatar head).
        val _ = engine.processCommand(objId, "Blindfold", "@clear")
        assertFalse(engine.visionSphereState().active)
        assertEquals(RlvaVisionSphereState.ORIGIN_AVATAR, engine.visionSphereState().origin)
    }

    @Test
    fun multiObjectVisionSphereOriginMergesDeterministicallyByUuid() {
        val engine = RlvaEngine().apply { enabled = true }
        val objA = UUID.fromString("00000000-0000-0000-0000-00000000000a")
        val objB = UUID.fromString("00000000-0000-0000-0000-00000000000b")

        // Apply in reverse UUID order: sorted UUID merge applies objA then objB so objB's explicit origin wins.
        val _ = engine.processCommand(objB, "HoodB", "@setsphere=n,setsphere_origin:1=force")
        val _ = engine.processCommand(objA, "HoodA", "@setsphere=n,setsphere_origin:0=force")
        assertEquals(RlvaVisionSphereState.ORIGIN_CAMERA, engine.visionSphereState().origin)

        // Removing objB falls back deterministically to objA's explicit origin (0).
        val _ = engine.processCommand(objB, "HoodB", "@clear")
        assertTrue(engine.visionSphereState().active)
        assertEquals(RlvaVisionSphereState.ORIGIN_AVATAR, engine.visionSphereState().origin)
    }

    @Test
    fun evaluateDepthAlphaHandlesEdgeCasesAndFullOpacityWithoutCaps() {
        val totalBlindfold = RlvaVisionSphereState(
            active = true,
            distMinMeters = 0f,
            distMaxMeters = 0f,
            valueMin = 0f,
            valueMax = 1.0f,
        )
        assertEquals(1.0f, totalBlindfold.evaluateDepthAlpha(0f), 1e-5f)
        assertEquals(1.0f, totalBlindfold.evaluateDepthAlpha(5f), 1e-5f)
        assertEquals(1.0f, totalBlindfold.evaluateDepthAlpha(Float.NaN), 1e-5f)
        assertEquals(1.0f, totalBlindfold.evaluateDepthAlpha(Float.POSITIVE_INFINITY), 1e-5f)

        val stepSphere = RlvaVisionSphereState(
            active = true,
            distMinMeters = 2.0f,
            distMaxMeters = 2.0f,
            valueMin = 0.2f,
            valueMax = 1.0f,
        )
        assertEquals(0.2f, stepSphere.evaluateDepthAlpha(1.5f), 1e-5f)
        assertEquals(1.0f, stepSphere.evaluateDepthAlpha(2.0f), 1e-5f)
        assertEquals(1.0f, stepSphere.evaluateDepthAlpha(10.0f), 1e-5f)

        val rampSphere = RlvaVisionSphereState(
            active = true,
            distMinMeters = 1.0f,
            distMaxMeters = 5.0f,
            valueMin = 0.0f,
            valueMax = 1.0f,
        )
        assertEquals(0.0f, rampSphere.evaluateDepthAlpha(0.5f), 1e-5f)
        assertEquals(0.5f, rampSphere.evaluateDepthAlpha(3.0f), 1e-5f)
        // Must reach full 1.0f with no 0.94f cap.
        assertEquals(1.0f, rampSphere.evaluateDepthAlpha(5.0f), 1e-5f)
        assertEquals(1.0f, rampSphere.evaluateDepthAlpha(25.0f), 1e-5f)
    }

    @Test
    fun computeOverlayAlphaEnforcesFullValueMaxInMouselook() {
        val sphere = RlvaVisionSphereState(
            active = true,
            distMinMeters = 2.0f,
            distMaxMeters = 8.0f,
            valueMin = 0.0f,
            valueMax = 1.0f,
        )
        // In orbit at 0.5m, below distMin -> 0f.
        assertEquals(0.0f, sphere.computeOverlayAlpha(0.5f, isMouselook = false), 1e-5f)
        // In Mouselook (camera eye at 0m from avatar head), fallback enforces full valueMax (1.0f).
        assertEquals(1.0f, sphere.computeOverlayAlpha(0.0f, isMouselook = true), 1e-5f)
        // Inactive sphere remains 0f even in Mouselook.
        assertEquals(0.0f, RlvaVisionSphereState.INACTIVE.computeOverlayAlpha(0.0f, isMouselook = true), 1e-5f)
    }

    @Test
    fun visionSphereCommandsEmitNotifyOnlyWhenStateChanges() {
        val engine = RlvaEngine(enabled = true)
        val relayId = UUID.randomUUID()
        val hoodId = UUID.randomUUID()

        val _ = engine.processCommand(relayId, "Relay", "@notify:7100=add")

        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(7100, "/setsphere=n")),
            engine.processCommand(hoodId, "Hood", "@setsphere=n"),
        )
        assertTrue(
            "Repeated identical @setsphere=n must not emit duplicate @notify",
            engine.processCommand(hoodId, "Hood", "@setsphere=n").isEmpty(),
        )

        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(7100, "/setsphere:2/8=n")),
            engine.processCommand(hoodId, "Hood", "@setsphere:2/8=n"),
        )
        assertTrue(
            "Repeated identical @setsphere:2/8=n must not emit duplicate @notify",
            engine.processCommand(hoodId, "Hood", "@setsphere:2/8=n").isEmpty(),
        )

        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(7100, "/setsphere_distmax:4=n")),
            engine.processCommand(hoodId, "Hood", "@setsphere_distmax:4=n"),
        )
        assertTrue(
            "Repeated identical @setsphere_distmax:4=n must not emit duplicate @notify",
            engine.processCommand(hoodId, "Hood", "@setsphere_distmax:4=n").isEmpty(),
        )

        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(7100, "/setsphere_distmax:4=y")),
            engine.processCommand(hoodId, "Hood", "@setsphere_distmax:4=y"),
        )
        assertTrue(
            "Repeated @setsphere_distmax:4=y on unchanged state must not emit duplicate @notify",
            engine.processCommand(hoodId, "Hood", "@setsphere_distmax:4=y").isEmpty(),
        )

        assertEquals(
            listOf(RlvaEffect.ReplyOnChannel(7100, "/setsphere=y")),
            engine.processCommand(hoodId, "Hood", "@setsphere=y"),
        )
        assertTrue(
            "Repeated @setsphere=y when already inactive must not emit duplicate @notify",
            engine.processCommand(hoodId, "Hood", "@setsphere=y").isEmpty(),
        )
    }
}
