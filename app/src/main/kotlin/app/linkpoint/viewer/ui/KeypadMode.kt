package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import app.linkpoint.viewer.theme.NavChrome

/**
 * Hardware keypad and flip-phone capability state exposed through [LocalKeypadMode].
 *
 * Mirrors the [LocalWindowPosture] pattern so shell chrome, navigation overrides, and
 * [SoftKeyBar] react dynamically to Android [Configuration] changes or the developer toggle.
 */
@Immutable
data class KeypadModeState(
    val hasNoTouchscreen: Boolean = false,
    val hasDpadNavigation: Boolean = false,
    val has12KeyKeyboard: Boolean = false,
    val developerOverrideEnabled: Boolean = false,
) {
    /**
     * True when Android hardware configuration reports a non-touch or 12-key keypad handset.
     * Touchscreen devices that also expose `NAVIGATION_DPAD` (such as Android emulators or
     * touch laptops with arrow keys) do not activate keypad mode unless they lack a touchscreen
     * or have a 12-key hardware keypad.
     */
    val hardwareDetected: Boolean
        get() = hasNoTouchscreen || has12KeyKeyboard

    /** True when either keypad hardware is present or the developer preview toggle is enabled. */
    val isKeypadActive: Boolean
        get() = hardwareDetected || developerOverrideEnabled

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
internal fun detectKeypadHardware(
    touchscreen: Int,
    navigation: Int,
    keyboard: Int,
    developerOverrideEnabled: Boolean = false,
): KeypadModeState = KeypadModeState(
    hasNoTouchscreen = touchscreen == Configuration.TOUCHSCREEN_NOTOUCH,
    hasDpadNavigation = navigation == Configuration.NAVIGATION_DPAD,
    has12KeyKeyboard = keyboard == Configuration.KEYBOARD_12KEY,
    developerOverrideEnabled = developerOverrideEnabled,
)

/** Classifies an Android [Configuration] into a [KeypadModeState]. */
internal fun detectKeypadHardware(
    configuration: Configuration,
    developerOverrideEnabled: Boolean = false,
): KeypadModeState = detectKeypadHardware(
    touchscreen = configuration.touchscreen,
    navigation = configuration.navigation,
    keyboard = configuration.keyboard,
    developerOverrideEnabled = developerOverrideEnabled,
)

/**
 * Resolves the effective [NavChrome] for [LinkpointNavChromeShell].
 *
 * When [keypadActive] is true, all 21 layout packs resolve to compact bottom-tab navigation
 * ([NavChrome.COMPACT_DOCK]) while keeping their active palette and [app.linkpoint.viewer.theme.ResolvedLook]
 * tokens from [app.linkpoint.viewer.theme.LinkpointTheme].
 */
internal fun resolveEffectiveNavChrome(
    requested: NavChrome,
    keypadActive: Boolean,
): NavChrome = if (keypadActive) NavChrome.COMPACT_DOCK else requested

/**
 * Observes [LocalConfiguration] and combines hardware keypad detection with the optional
 * [developerOverrideEnabled] preview toggle.
 */
@Composable
internal fun rememberKeypadMode(developerOverrideEnabled: Boolean = false): KeypadModeState {
    val configuration = LocalConfiguration.current
    return remember(
        configuration.touchscreen,
        configuration.navigation,
        configuration.keyboard,
        developerOverrideEnabled,
    ) {
        detectKeypadHardware(
            configuration = configuration,
            developerOverrideEnabled = developerOverrideEnabled,
        )
    }
}
