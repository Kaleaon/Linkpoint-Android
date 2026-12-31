package app.linkpoint.viewer.data

import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class FlycamBookmarkAndPrefsTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(15)

    @Test
    fun cameraBookmarkCodecRoundTripsFlycamEyePosition() {
        val eye = Vec3(144.25f, 96.5f, 42.75f)
        val flycamBookmark = CameraBookmark(
            id = "flycam-1",
            name = "Skyline",
            yaw = 0.75f,
            pitch = -0.15f,
            distance = 4.0f,
            fovDegrees = 52f,
            mode = CameraMode.FLYCAM,
            rollDegrees = -4.5f,
            flycamEyePosition = eye,
        )
        val orbitBookmark = CameraBookmark(
            id = "orbit-1",
            name = "Standard",
            yaw = 0.25f,
            pitch = 0.2f,
            distance = 5.0f,
            fovDegrees = 60f,
            mode = CameraMode.ORBIT,
        )

        val encoded = CameraBookmarkCodec.encode(listOf(flycamBookmark, orbitBookmark))
        val decoded = CameraBookmarkCodec.decode(encoded)
        assertEquals(2, decoded.size)

        val restoredFlycam = decoded[0]
        assertEquals(CameraMode.FLYCAM, restoredFlycam.mode)
        val restoredEye = requireNotNull(restoredFlycam.flycamEyePosition)
        assertEquals(eye.x, restoredEye.x, 1e-3f)
        assertEquals(eye.y, restoredEye.y, 1e-3f)
        assertEquals(eye.z, restoredEye.z, 1e-3f)

        val restoredOrbit = decoded[1]
        assertEquals(CameraMode.ORBIT, restoredOrbit.mode)
        assertNull(restoredOrbit.flycamEyePosition)
    }

    @Test
    fun flycamPrefKeysRegisteredUnderControlsAudioAndNotExcluded() {
        val keys = listOf(
            "flycam_enabled",
            "flycam_speed_mps",
            "flycam_feathering",
            "flycam_auto_leveling",
        )
        for (key in keys) {
            assertFalse("Key $key must not be excluded", PrefsKeyRegistry.isExcludedKey(key))
            assertEquals(
                "Key $key must resolve to CONTROLS_AUDIO",
                SettingsCategory.CONTROLS_AUDIO,
                PrefsKeyRegistry.resolve(key)?.category,
            )
        }
    }
}
