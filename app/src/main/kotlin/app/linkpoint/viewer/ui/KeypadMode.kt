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
    val developerOverride: KeypadModeOverride = KeypadModeOverride.AUTO,
    val isTouchscreenWithNonKeypadKeyboard: Boolean = false,
) {
    /** Backward-compatible constructor mapping a boolean developer toggle to [KeypadModeOverride]. */
    constructor(
        hasNoTouchscreen: Boolean = false,
        hasDpadNavigation: Boolean = false,
        has12KeyKeyboard: Boolean = false,
        developerOverrideEnabled: Boolean,
    ) : this(
        hasNoTouchscreen = hasNoTouchscreen,
        hasDpadNavigation = hasDpadNavigation,
        has12KeyKeyboard = has12KeyKeyboard,
        developerOverride = if (developerOverrideEnabled) {
            KeypadModeOverride.FORCE_ON
        } else {
            KeypadModeOverride.AUTO
        },
    )

    /** Backward-compatible boolean view of [developerOverride] == [KeypadModeOverride.FORCE_ON]. */
    val developerOverrideEnabled: Boolean
        get() = developerOverride == KeypadModeOverride.FORCE_ON

    /**
     * True when Android hardware configuration reports a non-touch or 12-key handset, or D-pad
     * navigation without a standard finger touchscreen + non-keypad keyboard combination.
     */
    val hardwareDetected: Boolean
        get() = hasNoTouchscreen || has12KeyKeyboard || (hasDpadNavigation && !isTouchscreenWithNonKeypadKeyboard)

    /** Effective keypad mode after applying [developerOverride] over [hardwareDetected]. */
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
 *
 * [Configuration.NAVIGATION_DPAD] alone does not activate keypad mode when paired with a finger
 * touchscreen and a non-12-key keyboard (`KEYBOARD_NOKEYS` or `KEYBOARD_QWERTY`), which avoids
 * false positives on standard Android emulators and touch devices with auxiliary D-pad hardware.
 */
internal fun detectKeypadHardware(
    touchscreen: Int,
    navigation: Int,
    keyboard: Int,
    developerOverride: KeypadModeOverride = KeypadModeOverride.AUTO,
): KeypadModeState {
    val isTouchscreenWithNonKeypadKeyboard =
        touchscreen == Configuration.TOUCHSCREEN_FINGER &&
            (keyboard == Configuration.KEYBOARD_NOKEYS || keyboard == Configuration.KEYBOARD_QWERTY)
    return KeypadModeState(
        hasNoTouchscreen = touchscreen == Configuration.TOUCHSCREEN_NOTOUCH,
        hasDpadNavigation = navigation == Configuration.NAVIGATION_DPAD,
        has12KeyKeyboard = keyboard == Configuration.KEYBOARD_12KEY,
        developerOverride = developerOverride,
        isTouchscreenWithNonKeypadKeyboard = isTouchscreenWithNonKeypadKeyboard,
    )
}

/** Backward-compatible overload accepting a boolean developer toggle. */
internal fun detectKeypadHardware(
    touchscreen: Int,
    navigation: Int,
    keyboard: Int,
    developerOverrideEnabled: Boolean,
): KeypadModeState = detectKeypadHardware(
    touchscreen = touchscreen,
    navigation = navigation,
    keyboard = keyboard,
    developerOverride = if (developerOverrideEnabled) {
        KeypadModeOverride.FORCE_ON
    } else {
        KeypadModeOverride.AUTO
    },
)

/** Classifies an Android [Configuration] into a [KeypadModeState]. */
internal fun detectKeypadHardware(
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
internal fun resolveEffectiveNavChrome(
    requested: NavChrome,
    keypadActive: Boolean,
): NavChrome = if (keypadActive) NavChrome.COMPACT_DOCK else requested

/**
 * Observes [LocalConfiguration] and combines hardware keypad detection with the tri-state
 * [developerOverride].
 */
@Composable
internal fun rememberKeypadMode(developerOverride: KeypadModeOverride = KeypadModeOverride.AUTO): KeypadModeState {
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
