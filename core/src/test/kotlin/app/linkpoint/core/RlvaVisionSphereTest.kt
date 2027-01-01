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
    fun strictestBoundsRetainedWhenLooserSetSphereAndCamDrawRulesAddedAndRemoved() {
        val engine = RlvaEngine().apply { enabled = true }
        val hoodId = UUID.fromString("00000000-0000-0000-0000-000000000011")

        // Strict bounds first, then looser bounds: active sphere must not weaken.
        val _ = engine.processCommand(
            hoodId,
            "Hood",
            "@setsphere=n,setsphere_distmin:1.0=n,setsphere_distmax:2.0=n,setsphere_valuemin:0.6=n,setsphere_valuemax:0.9=n",
        )
        val _ = engine.processCommand(
            hoodId,
            "Hood",
            "@setsphere_distmin:3.0=n,setsphere_distmax:8.0=n,setsphere_valuemin:0.2=n,setsphere_valuemax:0.4=n",
        )
        val afterLooserAdd = engine.visionSphereState()
        assertTrue(afterLooserAdd.active)
        assertEquals(1.0f, afterLooserAdd.distMinMeters, 1e-5f)
        assertEquals(2.0f, afterLooserAdd.distMaxMeters, 1e-5f)
        assertEquals(0.6f, afterLooserAdd.valueMin, 1e-5f)
        assertEquals(0.9f, afterLooserAdd.valueMax, 1e-5f)

        // Removing the looser rules must keep the exact same strict bounds with no jump.
        val _ = engine.processCommand(
            hoodId,
            "Hood",
            "@setsphere_distmin:3.0=y,setsphere_distmax:8.0=y,setsphere_valuemin:0.2=y,setsphere_valuemax:0.4=y",
        )
        val afterLooserRemove = engine.visionSphereState()
        assertEquals(1.0f, afterLooserRemove.distMinMeters, 1e-5f)
        assertEquals(2.0f, afterLooserRemove.distMaxMeters, 1e-5f)
        assertEquals(0.6f, afterLooserRemove.valueMin, 1e-5f)
        assertEquals(0.9f, afterLooserRemove.valueMax, 1e-5f)

        // Inline @setsphere:min/max=n with looser values must not overwrite stricter active bounds.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere:4.0/12.0=n")
        val afterLooserInline = engine.visionSphereState()
        assertEquals(1.0f, afterLooserInline.distMinMeters, 1e-5f)
        assertEquals(2.0f, afterLooserInline.distMaxMeters, 1e-5f)

        // Stricter inline @setsphere:min/max=n tightens and is not weakened by a later looser inline command.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere:0.5/1.5=n")
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere:2.5/9.0=n")
        val afterStricterInline = engine.visionSphereState()
        assertEquals(0.5f, afterStricterInline.distMinMeters, 1e-5f)
        assertEquals(1.5f, afterStricterInline.distMaxMeters, 1e-5f)

        val _ = engine.processCommand(hoodId, "Hood", "@clear")
        assertFalse(engine.visionSphereState().active)

        // Legacy @camdraw* commands also retain strictest bounds when looser rules arrive and clear.
        val camId = UUID.fromString("00000000-0000-0000-0000-000000000012")
        val _ = engine.processCommand(
            camId,
            "CamBlindfold",
            "@camdrawmin:1.0=n,camdrawmax:3.0=n,camdrawalphamin:0.5=n,camdrawalphamax:0.8=n",
        )
        val _ = engine.processCommand(
            camId,
            "CamBlindfold",
            "@camdrawmin:4.0=n,camdrawmax:9.0=n,camdrawalphamin:0.1=n,camdrawalphamax:0.3=n",
        )
        val camAfterLooser = engine.visionSphereState()
        assertTrue(camAfterLooser.active)
        assertEquals(1.0f, camAfterLooser.distMinMeters, 1e-5f)
        assertEquals(3.0f, camAfterLooser.distMaxMeters, 1e-5f)
        assertEquals(0.5f, camAfterLooser.valueMin, 1e-5f)
        assertEquals(0.8f, camAfterLooser.valueMax, 1e-5f)

        val _ = engine.processCommand(
            camId,
            "CamBlindfold",
            "@camdrawmin:4.0=y,camdrawmax:9.0=y,camdrawalphamin:0.1=y,camdrawalphamax:0.3=y",
        )
        val camAfterRemove = engine.visionSphereState()
        assertEquals(1.0f, camAfterRemove.distMinMeters, 1e-5f)
        assertEquals(3.0f, camAfterRemove.distMaxMeters, 1e-5f)
        assertEquals(0.5f, camAfterRemove.valueMin, 1e-5f)
        assertEquals(0.8f, camAfterRemove.valueMax, 1e-5f)
    }

    @Test
    fun crossObjectModifiersMergeWithoutDefaultClobbering() {
        val engine = RlvaEngine().apply { enabled = true }
        val objA = UUID.fromString("00000000-0000-0000-0000-000000000021")
        val objB = UUID.fromString("00000000-0000-0000-0000-000000000022")

        // Secondary object with only modifiers and no activation key must stay inactive.
        val _ = engine.processCommand(
            objB,
            "TintRelay",
            "@setsphere_distmin:1.5=n,setsphere_valuemin:0.3=n,setsphere_valuemax:0.7=n,setsphere_tint:1/0/0=n",
        )
        assertFalse(engine.visionSphereState().active)

        // Primary object activates @setsphere=n with distmax=3; defaults on objA must not clobber objB's explicit bounds.
        val _ = engine.processCommand(objA, "PrimaryHood", "@setsphere=n,setsphere_distmax:3.0=n")
        val merged = engine.visionSphereState()
        assertTrue(merged.active)
        assertEquals(1.5f, merged.distMinMeters, 1e-5f)
        assertEquals(3.0f, merged.distMaxMeters, 1e-5f)
        assertEquals(0.3f, merged.valueMin, 1e-5f)
        assertEquals(0.7f, merged.valueMax, 1e-5f)
        assertEquals(1.0f, merged.tintRed, 1e-5f)
        assertEquals(0.0f, merged.tintGreen, 1e-5f)
        assertEquals(0.0f, merged.tintBlue, 1e-5f)

        // Secondary object adding a stricter distmax merges cleanly with objA.
        val _ = engine.processCommand(objB, "TintRelay", "@setsphere_distmax:2.0=n")
        assertEquals(2.0f, engine.visionSphereState().distMaxMeters, 1e-5f)

        // Releasing objA's activation deactivates the sphere even while objB still holds modifiers.
        val _ = engine.processCommand(objA, "PrimaryHood", "@setsphere=y")
        assertFalse(engine.visionSphereState().active)
    }

    @Test
    fun slashWrappedOptionsNormalizeForStoreAndStateAndForceDoesNotLeak() {
        val engine = RlvaEngine().apply { enabled = true }
        val activeObj = UUID.fromString("00000000-0000-0000-0000-000000000031")
        val untrackedObj = UUID.fromString("00000000-0000-0000-0000-000000000032")

        val _ = engine.processCommand(
            activeObj,
            "Hood",
            "@setsphere=n,setsphere_distmax:/2.5/=n,setsphere_valuemin:/0.4/=n,setsphere_tint:/0.2/0.5/0.8/=n",
        )
        val state = engine.visionSphereState()
        assertTrue(state.active)
        assertEquals(2.5f, state.distMaxMeters, 1e-5f)
        assertEquals(0.4f, state.valueMin, 1e-5f)
        assertEquals(0.2f, state.tintRed, 1e-5f)
        assertEquals(0.5f, state.tintGreen, 1e-5f)
        assertEquals(0.8f, state.tintBlue, 1e-5f)

        val statusReply = engine.processCommand(activeObj, "Hood", "@getstatus=77")
            .filterIsInstance<RlvaEffect.ReplyOnChannel>()
            .single()
        assertTrue("Expected normalized distmax in status: ${statusReply.message}", statusReply.message.contains("setsphere_distmax:2.5"))
        assertTrue("Expected normalized valuemin in status: ${statusReply.message}", statusReply.message.contains("setsphere_valuemin:0.4"))

        // Releasing with slash-wrapped option clears the normalized store key and falls back to default.
        val _ = engine.processCommand(activeObj, "Hood", "@setsphere_distmax:/2.5/=y")
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MAX, engine.visionSphereState().distMaxMeters, 1e-5f)

        // =force on an object with no sphere keys must not leak state or affect the active sphere.
        val _ = engine.processCommand(untrackedObj, "StrayPrim", "@setsphere_distmax:1.0=force,setsphere_tint:1/1/1=force")
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MAX, engine.visionSphereState().distMaxMeters, 1e-5f)
        assertEquals(0.2f, engine.visionSphereState().tintRed, 1e-5f)

        // =force on an existing active sphere object still updates its bounds using normalized options.
        val _ = engine.processCommand(activeObj, "Hood", "@setsphere_distmax:/1.5/=force")
        assertEquals(1.5f, engine.visionSphereState().distMaxMeters, 1e-5f)

        // Clearing activeObj and later activating @setsphere=n on untrackedObj confirms no leaked =force params exist.
        val _ = engine.processCommand(activeObj, "Hood", "@clear")
        assertFalse(engine.visionSphereState().active)
        val _ = engine.processCommand(untrackedObj, "StrayPrim", "@setsphere=n")
        val freshUntracked = engine.visionSphereState()
        assertTrue(freshUntracked.active)
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MAX, freshUntracked.distMaxMeters, 1e-5f)
        assertEquals(0.0f, freshUntracked.tintRed, 1e-5f)
        assertEquals(0.0f, freshUntracked.tintGreen, 1e-5f)
        assertEquals(0.0f, freshUntracked.tintBlue, 1e-5f)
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

    @Test
    fun bareSetSphereReassertionPreservesForcedDistanceBounds() {
        val engine = RlvaEngine().apply { enabled = true }
        val hoodId = UUID.fromString("00000000-0000-0000-0000-000000000041")

        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n")
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmin:1.25=force,setsphere_distmax:3.5=force")
        val afterForce = engine.visionSphereState()
        assertTrue(afterForce.active)
        assertEquals(1.25f, afterForce.distMinMeters, 1e-5f)
        assertEquals(3.5f, afterForce.distMaxMeters, 1e-5f)

        // Re-sending bare @setsphere=n and @setsphere=add must preserve active =force bounds.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n")
        val afterBareN = engine.visionSphereState()
        assertTrue(afterBareN.active)
        assertEquals(1.25f, afterBareN.distMinMeters, 1e-5f)
        assertEquals(3.5f, afterBareN.distMaxMeters, 1e-5f)

        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=add")
        val afterBareAdd = engine.visionSphereState()
        assertTrue(afterBareAdd.active)
        assertEquals(1.25f, afterBareAdd.distMinMeters, 1e-5f)
        assertEquals(3.5f, afterBareAdd.distMaxMeters, 1e-5f)

        // A second =force updates the forced bounds (both tightening and widening when no tighter =n lock exists).
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmin:0.5=force,setsphere_distmax:6.0=force")
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n")
        val afterSecondForce = engine.visionSphereState()
        assertEquals(0.5f, afterSecondForce.distMinMeters, 1e-5f)
        assertEquals(6.0f, afterSecondForce.distMaxMeters, 1e-5f)

        // Legacy camdrawmin/camdrawmax =force bounds also survive bare @setsphere=n.
        val _ = engine.processCommand(hoodId, "Hood", "@camdrawmin:0.75=force,camdrawmax:4.25=force")
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n")
        val afterCamForce = engine.visionSphereState()
        assertEquals(0.75f, afterCamForce.distMinMeters, 1e-5f)
        assertEquals(4.25f, afterCamForce.distMaxMeters, 1e-5f)
    }

    @Test
    fun tighterInlineAndLockBoundsWinOverLooserForcedBoundsAndReleaseCleanly() {
        val engine = RlvaEngine().apply { enabled = true }
        val hoodId = UUID.fromString("00000000-0000-0000-0000-000000000042")

        // Active =n lock at 2.0m must not be widened by a looser 5.0m =force.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n,setsphere_distmax:2.0=n")
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmax:5.0=force")
        assertEquals(2.0f, engine.visionSphereState().distMaxMeters, 1e-5f)

        // Bare @setsphere=n keeps the tighter 2.0m lock.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n")
        assertEquals(2.0f, engine.visionSphereState().distMaxMeters, 1e-5f)

        // Releasing the 2.0m =n lock falls back to the still-active 5.0m forced bound.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmax:2.0=y")
        assertEquals(5.0f, engine.visionSphereState().distMaxMeters, 1e-5f)

        // Tighter inline @setsphere:<min>/<max>=n wins over looser forced bounds.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmin:3.0=force")
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere:1.0/2.5=n")
        val afterInline = engine.visionSphereState()
        assertEquals(1.0f, afterInline.distMinMeters, 1e-5f)
        assertEquals(2.5f, afterInline.distMaxMeters, 1e-5f)

        // Releasing @setsphere_distmin=y and @setsphere_distmax=y clears forced bounds while keeping inline bounds.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmin=y,setsphere_distmax=y")
        val afterParamRelease = engine.visionSphereState()
        assertEquals(1.0f, afterParamRelease.distMinMeters, 1e-5f)
        assertEquals(2.5f, afterParamRelease.distMaxMeters, 1e-5f)

        // Releasing @setsphere=y removes all sphere state so a subsequent @setsphere=n restores defaults.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=y")
        assertFalse(engine.visionSphereState().active)

        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n")
        val afterFreshActivate = engine.visionSphereState()
        assertTrue(afterFreshActivate.active)
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MIN, afterFreshActivate.distMinMeters, 1e-5f)
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MAX, afterFreshActivate.distMaxMeters, 1e-5f)
    }

    @Test
    fun parameterReleaseAndObjectDetachClearForcedDistanceBounds() {
        val engine = RlvaEngine().apply { enabled = true }
        val hoodId = UUID.fromString("00000000-0000-0000-0000-000000000043")

        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n,setsphere_distmin:1.5=force,setsphere_distmax:4.0=force")
        assertEquals(1.5f, engine.visionSphereState().distMinMeters, 1e-5f)
        assertEquals(4.0f, engine.visionSphereState().distMaxMeters, 1e-5f)

        // Releasing parameter by matching option or bare =y restores defaults.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmax:4.0=y")
        assertEquals(1.5f, engine.visionSphereState().distMinMeters, 1e-5f)
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MAX, engine.visionSphereState().distMaxMeters, 1e-5f)

        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmin=rem")
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MIN, engine.visionSphereState().distMinMeters, 1e-5f)

        // Object detach (releaseObject) drops all forced bounds cleanly.
        val _ = engine.processCommand(hoodId, "Hood", "@setsphere_distmin:0.8=force,setsphere_distmax:2.2=force")
        assertEquals(0.8f, engine.visionSphereState().distMinMeters, 1e-5f)
        assertEquals(2.2f, engine.visionSphereState().distMaxMeters, 1e-5f)

        engine.releaseObject(hoodId)
        assertFalse(engine.visionSphereState().active)

        val _ = engine.processCommand(hoodId, "Hood", "@setsphere=n")
        val afterReattach = engine.visionSphereState()
        assertTrue(afterReattach.active)
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MIN, afterReattach.distMinMeters, 1e-5f)
        assertEquals(RlvaVisionSphereState.DEFAULT_DIST_MAX, afterReattach.distMaxMeters, 1e-5f)
    }
}
