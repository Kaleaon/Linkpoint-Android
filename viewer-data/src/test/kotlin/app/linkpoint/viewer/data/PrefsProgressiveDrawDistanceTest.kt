package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsProgressiveDrawDistanceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun defaultsToDisabledAndTwentySecondInterval() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())

        assertFalse(prefs.progressiveDrawDistanceEnabled)
        assertEquals(
            RenderSettingBounds.DEFAULT_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
            prefs.progressiveDrawDistanceIntervalSeconds,
        )
    }

    @Test
    fun persistsToggleAndClampsStepIntervalToBounds() {
        val prefs = Prefs(ApplicationProvider.getApplicationContext<Context>())

        prefs.progressiveDrawDistanceEnabled = true
        assertTrue(prefs.progressiveDrawDistanceEnabled)

        prefs.progressiveDrawDistanceIntervalSeconds = 1
        assertEquals(
            RenderSettingBounds.MIN_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
            prefs.progressiveDrawDistanceIntervalSeconds,
        )

        prefs.progressiveDrawDistanceIntervalSeconds = 99
        assertEquals(
            RenderSettingBounds.MAX_PROGRESSIVE_DRAW_DISTANCE_INTERVAL_SECONDS,
            prefs.progressiveDrawDistanceIntervalSeconds,
        )

        prefs.progressiveDrawDistanceIntervalSeconds = 15
        assertEquals(15, prefs.progressiveDrawDistanceIntervalSeconds)

        prefs.progressiveDrawDistanceEnabled = false
        assertFalse(prefs.progressiveDrawDistanceEnabled)
    }

    @Test
    fun progressiveDrawDistanceKeysAreRegisteredUnderGraphicsPhototools() {
        val keys = listOf(
            "progressive_draw_distance_enabled",
            "progressive_draw_distance_interval_seconds",
        )
        for (key in keys) {
            assertEquals(
                "Expected $key to map to GRAPHICS_PHOTOTOOLS",
                SettingsCategory.GRAPHICS_PHOTOTOOLS,
                PrefsKeyRegistry.resolve(key)?.category,
            )
        }
    }
}
