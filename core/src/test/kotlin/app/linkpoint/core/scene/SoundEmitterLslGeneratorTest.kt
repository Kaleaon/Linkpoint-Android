package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class SoundEmitterLslGeneratorTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val sampleUuid = UUID.fromString("12345678-1234-4321-8765-123456789abc")

    @Test
    fun generatesLoopSoundWithRadiusAndStateEntry() {
        val params = SoundEmitterParams(
            soundId = sampleUuid,
            gain = 0.75f,
            radius = 12.5f,
            mode = SoundEmitterMode.LOOP,
            triggerCondition = SoundTriggerCondition.STATE_ENTRY,
        )
        val script = SoundEmitterLslGenerator.generate(params)
        assertTrue(script.contains("default\n{"))
        assertTrue(script.contains("state_entry()"))
        assertTrue(script.contains("llSetSoundRadius(12.5);"))
        assertTrue(script.contains("llLoopSound(\"$sampleUuid\", 0.75);"))
    }

    @Test
    fun generatesAllFourPlaybackModes() {
        val loopScript = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = sampleUuid, mode = SoundEmitterMode.LOOP, gain = 0.5f, radius = 10f),
        )
        assertTrue(loopScript.contains("llLoopSound(\"$sampleUuid\", 0.5);"))

        val masterScript = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = sampleUuid, mode = SoundEmitterMode.SYNC_MASTER, gain = 0.9f, radius = 20f),
        )
        assertTrue(masterScript.contains("llLoopSoundMaster(\"$sampleUuid\", 0.9);"))

        val slaveScript = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = sampleUuid, mode = SoundEmitterMode.SYNC_SLAVE, gain = 0.8f, radius = 20f),
        )
        assertTrue(slaveScript.contains("llLoopSoundSlave(\"$sampleUuid\", 0.8);"))

        val triggerLimitedScript = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = sampleUuid, mode = SoundEmitterMode.TRIGGER_LIMITED, gain = 0.6f, radius = 8f),
        )
        assertTrue(triggerLimitedScript.contains("vector pos = llGetPos();"))
        assertTrue(triggerLimitedScript.contains("vector half = <8.0, 8.0, 8.0>;"))
        assertTrue(
            triggerLimitedScript.contains(
                "llTriggerSoundLimited(\"$sampleUuid\", 0.6, pos + half, pos - half);",
            ),
        )
    }

    @Test
    fun generatesAllFourTriggerConditions() {
        val touchScript = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = sampleUuid, triggerCondition = SoundTriggerCondition.TOUCH_START),
        )
        assertTrue(touchScript.contains("touch_start(integer total_number)"))

        val collisionScript = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = sampleUuid, triggerCondition = SoundTriggerCondition.COLLISION_START),
        )
        assertTrue(collisionScript.contains("collision_start(integer total_number)"))

        val rezScript = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = sampleUuid, triggerCondition = SoundTriggerCondition.ON_REZ),
        )
        assertTrue(rezScript.contains("on_rez(integer start_param)"))
    }

    @Test
    fun clampsGainAndValidatesNonNegativeRadius() {
        val outOfRange = SoundEmitterParams(
            soundId = sampleUuid,
            gain = 2.5f,
            radius = -10f,
            mode = SoundEmitterMode.LOOP,
        ).sanitized()
        assertEquals(1.0f, outOfRange.gain, 1e-6f)
        assertEquals(0.0f, outOfRange.radius, 1e-6f)

        val nanValues = SoundEmitterParams(
            soundId = sampleUuid,
            gain = Float.NaN,
            radius = Float.POSITIVE_INFINITY,
            mode = SoundEmitterMode.LOOP,
        ).sanitized()
        assertEquals(0.0f, nanValues.gain, 1e-6f)
        assertEquals(0.0f, nanValues.radius, 1e-6f)

        val script = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = sampleUuid, gain = -0.4f, radius = -3f),
        )
        assertTrue(script.contains("llSetSoundRadius(0.0);"))
        assertTrue(script.contains("llLoopSound(\"$sampleUuid\", 0.0);"))
    }

    @Test
    fun zeroUuidResolvesFirstInventorySoundAndTriggerLimitedUsesFallbackExtent() {
        val zeroUuidScript = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(soundId = SoundEmitterParams.ZERO_UUID, gain = 0.5f, radius = 10f),
        )
        assertTrue(zeroUuidScript.contains("llGetInventoryName(INVENTORY_SOUND, 0)"))

        val unlimitedTrigger = SoundEmitterLslGenerator.generate(
            SoundEmitterParams(
                soundId = sampleUuid,
                mode = SoundEmitterMode.TRIGGER_LIMITED,
                radius = 0f,
                gain = 0.7f,
            ),
        )
        assertTrue(unlimitedTrigger.contains("llTriggerSoundLimited(\"$sampleUuid\", 0.7, pos + half, pos - half);"))
    }

    @Test
    fun roundTripsFromObjectSoundPreservingGainFlagsAndRadius() {
        val masterSound = ObjectSound(
            soundId = sampleUuid,
            gain = 0.85f,
            flags = SoundFlags.LOOP or SoundFlags.SYNC_MASTER,
            radius = 18.5f,
        )
        val parsed = SoundEmitterParams.fromObjectSound(masterSound)
        assertEquals(sampleUuid, parsed.soundId)
        assertEquals(0.85f, parsed.gain, 1e-5f)
        assertEquals(18.5f, parsed.radius, 1e-5f)
        assertEquals(SoundEmitterMode.SYNC_MASTER, parsed.mode)
        assertEquals(SoundFlags.LOOP or SoundFlags.SYNC_MASTER, parsed.toSoundFlags())
        assertEquals(masterSound, parsed.toObjectSound())

        val slaveSound = ObjectSound(
            soundId = sampleUuid,
            gain = 0.4f,
            flags = SoundFlags.LOOP or SoundFlags.SYNC_SLAVE,
            radius = 5f,
        )
        assertEquals(SoundEmitterMode.SYNC_SLAVE, SoundEmitterParams.fromObjectSound(slaveSound).mode)
    }
}
