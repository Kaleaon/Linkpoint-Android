package app.linkpoint.viewer.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthReductionAudioTest {

    @Test
    fun healthReductionEffectBelongsToWorldEventsAndSynthesizesAudio() {
        assertEquals(UiSoundCategory.WORLD_EVENTS, UiSoundEffect.HEALTH_REDUCTION.category)
        assertEquals(UiSoundCooldownBucket.WORLD_EVENTS, UiSoundCooldownBucket.defaultFor(UiSoundEffect.HEALTH_REDUCTION))
        val pcm = LocalUiSounds.synthesize(UiSoundEffect.HEALTH_REDUCTION)
        assertTrue("Expected non-empty synthesized PCM for HEALTH_REDUCTION", pcm.isNotEmpty())
        assertTrue("Expected non-zero peak amplitude for HEALTH_REDUCTION", pcm.any { it != 0.toShort() })
    }

    @Test
    fun shouldPlayHealthReductionAlertRespectsThresholdAndMuteFlags() {
        val enabled = AudioSettings(
            uiSoundsOn = true,
            worldEventSoundsOn = true,
            damageAlertSoundOn = true,
            healthReductionThreshold = 10f,
        )
        assertTrue(enabled.shouldPlayHealthReductionAlert(10f))
        assertTrue(enabled.shouldPlayHealthReductionAlert(25f))
        assertFalse(enabled.shouldPlayHealthReductionAlert(9.9f))
        assertFalse(enabled.shouldPlayHealthReductionAlert(0f))
        assertFalse(enabled.shouldPlayHealthReductionAlert(-5f))
        assertFalse(enabled.shouldPlayHealthReductionAlert(Float.NaN))

        // Disabled via damage alert toggle
        assertFalse(enabled.copy(damageAlertSoundOn = false).shouldPlayHealthReductionAlert(25f))

        // Disabled via WORLD_EVENTS category mute
        assertFalse(enabled.copy(worldEventSoundsOn = false).shouldPlayHealthReductionAlert(25f))

        // Disabled via global UI sounds mute
        assertFalse(enabled.copy(uiSoundsOn = false).shouldPlayHealthReductionAlert(25f))

        // Custom higher threshold
        val highThreshold = enabled.copy(healthReductionThreshold = 25f)
        assertFalse(highThreshold.shouldPlayHealthReductionAlert(18f))
        assertTrue(highThreshold.shouldPlayHealthReductionAlert(25f))
    }
}
