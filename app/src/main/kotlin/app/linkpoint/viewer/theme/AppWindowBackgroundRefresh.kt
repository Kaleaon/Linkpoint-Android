package app.linkpoint.viewer.theme

import androidx.activity.ComponentActivity
import androidx.core.graphics.drawable.toDrawable
import app.linkpoint.viewer.R

/**
 * Re-resolves `android:windowBackground` after a handled configuration change.
 * MainActivity and BubbleChatActivity declare `uiMode` in `android:configChanges`,
 * so a system dark/light flip does not recreate them and the window background
 * resolved from the theme at creation (values/ vs values-night/ window_background)
 * would otherwise stay in the old mode behind the Compose UI. Reading the color
 * again here resolves it against the new configuration.
 */
internal fun ComponentActivity.refreshWindowBackgroundForConfigChange() {
    window.setBackgroundDrawable(
        getColor(R.color.window_background).toDrawable(),
    )
}
