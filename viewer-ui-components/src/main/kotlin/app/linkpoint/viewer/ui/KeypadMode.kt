package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import app.linkpoint.viewer.data.KeypadModeOverride
import app.linkpoint.viewer.theme.NavChrome

/**
 * Hardware keypad and flip-phone capability state exposed through [LocalKeypadMode].
 *
 * Mirrors the [LocalWindowPosture] pattern so shell chrome, navigation overrides, and
 * [SoftKeyBar] react dynamically to Android [Configuration] changes or the developer override.
 */
@Immutable
data class KeypadModeState(
    val hasNoTouchscreen: Boolean = false,
    val hasDpadNavigation: Boolean = false,
    val has12KeyKeyboard: Boolean = false,
    val hasTouchscreen: Boolean = false,
    val developerOverride: KeypadModeOverride = KeypadModeOverride.AUTO,
) {
    /**
     * True when Android hardware configuration reports a non-touch or 12-key keypad handset,
     * or a D-pad navigation device without a finger or stylus touchscreen.
     *
     * Touchscreens (`Configuration.TOUCHSCREEN_FINGER` or `Configuration.TOUCHSCREEN_STYLUS`)
     * that also advertise `NAVIGATION_DPAD` with `KEYBOARD_NOKEYS` or `KEYBOARD_QWERTY`
     * (such as standard Android emulators and gaming/handheld touch devices) do not activate
     * keypad mode automatically.
     */
    val hardwareDetected: Boolean
        get() = hasNoTouchscreen || has12KeyKeyboard || (hasDpadNavigation && !hasTouchscreen)

    /** True when keypad mode is active via hardware detection or [developerOverride]. */
    val isKeypadActive: Boolean
        get() = when (developerOverride) {
            KeypadModeOverride.AUTO -> hardwareDetected
            KeypadModeOverride.FORCE_ON -> true
            KeypadModeOverride.FORCE_OFF -> false
        }

    companion object {
        val INACTIVE = KeypadModeState()
    }
}

/** CompositionLocal supplying the current [KeypadModeState] across the Compose hierarchy. */
val LocalKeypadMode = compositionLocalOf { KeypadModeState.INACTIVE }

/**
 * Pure capability classifier inspecting [Configuration.touchscreen], [Configuration.navigation],
 * and [Configuration.keyboard] flags for non-touch flip-phone and hardware keypad form factors.
 */
fun detectKeypadHardware(
    touchscreen: Int,
    navigation: Int,
    keyboard: Int,
    developerOverride: KeypadModeOverride = KeypadModeOverride.AUTO,
): KeypadModeState {
    @Suppress("DEPRECATION") // Stylus touchscreens still report Configuration.TOUCHSCREEN_STYLUS on Android devices.
    val isStylusTouchscreen = touchscreen == Configuration.TOUCHSCREEN_STYLUS
    return KeypadModeState(
        hasNoTouchscreen = touchscreen == Configuration.TOUCHSCREEN_NOTOUCH,
        hasDpadNavigation = navigation == Configuration.NAVIGATION_DPAD,
        has12KeyKeyboard = keyboard == Configuration.KEYBOARD_12KEY,
        hasTouchscreen = touchscreen == Configuration.TOUCHSCREEN_FINGER || isStylusTouchscreen,
        developerOverride = developerOverride,
    )
}

/** Classifies an Android [Configuration] into a [KeypadModeState]. */
fun detectKeypadHardware(
    configuration: Configuration,
    developerOverride: KeypadModeOverride = KeypadModeOverride.AUTO,
): KeypadModeState = detectKeypadHardware(
    touchscreen = configuration.touchscreen,
    navigation = configuration.navigation,
    keyboard = configuration.keyboard,
    developerOverride = developerOverride,
)

/**
 * Resolves the effective [NavChrome] for [LinkpointNavChromeShell].
 *
 * When [keypadActive] is true, all 21 layout packs resolve to compact bottom-tab navigation
 * ([NavChrome.COMPACT_DOCK]) while keeping their active palette and [app.linkpoint.viewer.theme.ResolvedLook]
 * tokens from [app.linkpoint.viewer.theme.LinkpointTheme].
 */
fun resolveEffectiveNavChrome(
    requested: NavChrome,
    keypadActive: Boolean,
): NavChrome = if (keypadActive) NavChrome.COMPACT_DOCK else requested

/**
 * Observes [LocalConfiguration] and combines hardware keypad detection with the optional
 * tri-state [developerOverride].
 */
@Composable
fun rememberKeypadMode(
    developerOverride: KeypadModeOverride = KeypadModeOverride.AUTO,
): KeypadModeState {
    val configuration = LocalConfiguration.current
    return remember(
        configuration.touchscreen,
        configuration.navigation,
        configuration.keyboard,
        developerOverride,
    ) {
        detectKeypadHardware(
            configuration = configuration,
            developerOverride = developerOverride,
        )
    }
}
