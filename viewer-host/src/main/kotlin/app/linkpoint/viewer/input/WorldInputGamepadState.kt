package app.linkpoint.viewer.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent

/** Pure-Kotlin projection of [InputDevice.MotionRange] used for axis routing and hardware flat zones. */
data class StickAxisRange(
    val min: Float,
    val max: Float,
    val flat: Float = 0f,
) {
    /** True when the axis spans both negative and positive values (e.g. `-1f..1f` analog stick). */
    val isBipolar: Boolean get() = min < 0f && max > 0f
}

/** Resolved right-stick axis pair and their corresponding motion ranges, if available. */
data class ResolvedStickAxes(
    val xAxis: Int,
    val yAxis: Int,
    val xRange: StickAxisRange? = null,
    val yRange: StickAxisRange? = null,
)

/**
 * Resolve which axis pair drives right-stick camera look based on connected device motion ranges.
 *
 * - When [rangeProvider] is `null` (synthetic or virtual motion event with no [InputDevice]),
 *   falls back directly to `AXIS_Z`/`AXIS_RZ` without falling through to `AXIS_RX`/`AXIS_RY`.
 * - Otherwise selects `AXIS_Z`/`AXIS_RZ` when both report bipolar ranges, else `AXIS_RX`/`AXIS_RY`
 *   when both report bipolar ranges.
 * - Returns `null` when neither pair is bipolar so unipolar triggers never leak into camera look.
 */
fun resolveRightStickAxes(
    rangeProvider: ((axis: Int) -> StickAxisRange?)?,
): ResolvedStickAxes? {
    if (rangeProvider == null) {
        return ResolvedStickAxes(
            xAxis = MotionEvent.AXIS_Z,
            yAxis = MotionEvent.AXIS_RZ,
        )
    }
    val zRange = rangeProvider(MotionEvent.AXIS_Z)
    val rzRange = rangeProvider(MotionEvent.AXIS_RZ)
    if (zRange?.isBipolar == true && rzRange?.isBipolar == true) {
        return ResolvedStickAxes(
            xAxis = MotionEvent.AXIS_Z,
            yAxis = MotionEvent.AXIS_RZ,
            xRange = zRange,
            yRange = rzRange,
        )
    }
    val rxRange = rangeProvider(MotionEvent.AXIS_RX)
    val ryRange = rangeProvider(MotionEvent.AXIS_RY)
    if (rxRange?.isBipolar == true && ryRange?.isBipolar == true) {
        return ResolvedStickAxes(
            xAxis = MotionEvent.AXIS_RX,
            yAxis = MotionEvent.AXIS_RY,
            xRange = rxRange,
            yRange = ryRange,
        )
    }
    return null
}

/** Compute the effective radial deadzone honoring both user configuration and hardware flat zones. */
fun effectiveStickDeadzone(
    configuredDeadzone: Float,
    rangeX: StickAxisRange?,
    rangeY: StickAxisRange?,
): Float = maxOf(
    configuredDeadzone,
    (rangeX?.flat ?: 0f).coerceAtLeast(0f),
    (rangeY?.flat ?: 0f).coerceAtLeast(0f),
)

/** Per-frame continuous input axes sampled by the 3D World loop. */
data class InputAxesState(
    val moveForward: Float = 0f,
    val moveStrafe: Float = 0f,
    val moveUp: Float = 0f,
    val turnYaw: Float = 0f,
    val lookYaw: Float = 0f,
    val lookPitch: Float = 0f,
    val zoomDelta: Float = 0f,
    /** Same as [zoomDelta], suppressing `KEYCODE_BUTTON_R2` only when it holds the default [WorldAction.ZOOM_IN] binding. */
    val zoomDeltaWithoutRightTrigger: Float = 0f,
    val primaryFire: Boolean = false,
    /**
     * Contextual Mouselook / script button-capture primary-fire fallback for the default
     * `KEYCODE_BUTTON_R2` -> [WorldAction.ZOOM_IN] binding. Always `false` when R2 is unbound
     * or rebound to another action (explicit [WorldAction.PRIMARY_FIRE] bindings use [primaryFire]).
     */
    val rightTriggerPressed: Boolean = false,
    val hardwareActive: Boolean = false,
)

/** Captured input event used when the user is rebinding a control in Settings. */
sealed class CapturedInput {
    data class Keyboard(val chord: KeyChord) : CapturedInput()
    data class Gamepad(val buttonCode: Int) : CapturedInput()
}

/**
 * Activity-scoped hardware keyboard + game controller dispatcher for the 3D world viewport.
 * Automatically suppresses 3D bindings whenever a Compose text field has focus (`textInputFocused`)
 * or when the World viewport is not currently visible (`worldActive`).
 */
enum class InputModality {
    TOUCH,
    KEYBOARD,
    GAMEPAD,
}

/**
 * Hardware keypad keys that must never be consumed by 3D viewport movement/action bindings
 * so flip-phone and D-pad-only users without a Shift key can always escape viewport focus.
 */
fun isViewportEscapeKeyCode(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_MENU ||
    keyCode == KeyEvent.KEYCODE_SOFT_LEFT ||
    keyCode == KeyEvent.KEYCODE_SOFT_RIGHT ||
    keyCode == KeyEvent.KEYCODE_BACK

/**
 * Keypad escape keys that directly request releasing 3D viewport focus to the HUD
 * (excluding [KeyEvent.KEYCODE_BACK], which flows through `PredictiveBackHandler` to preserve
 * overlay and decoupled-camera dismissal priority).
 */
fun isDirectViewportFocusEscapeKeyCode(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_MENU ||
    keyCode == KeyEvent.KEYCODE_SOFT_LEFT ||
    keyCode == KeyEvent.KEYCODE_SOFT_RIGHT

/**
 * Resolves an [InputDevice.MotionRange] for [axis] across [source], falling back to
 * [InputDevice.SOURCE_JOYSTICK] and single-argument [InputDevice.getMotionRange] so controllers
 * emitting `SOURCE_GAMEPAD` or combined source bitmasks still expose stick/trigger ranges.
 */
internal fun resolveGamepadMotionRange(
    axis: Int,
    source: Int,
    lookupBySource: (axis: Int, source: Int) -> StickAxisRange?,
    lookupAnySource: (axis: Int) -> StickAxisRange?,
): StickAxisRange? = lookupBySource(axis, source)
    ?: lookupBySource(axis, InputDevice.SOURCE_JOYSTICK)
    ?: lookupAnySource(axis)

internal fun resolveGamepadMotionRange(
    device: InputDevice,
    axis: Int,
    source: Int,
): StickAxisRange? = resolveGamepadMotionRange(
    axis = axis,
    source = source,
    lookupBySource = { a, s -> device.getMotionRange(a, s)?.toStickAxisRange() },
    lookupAnySource = { a -> device.getMotionRange(a)?.toStickAxisRange() },
)

internal fun InputDevice.MotionRange.toStickAxisRange(): StickAxisRange = StickAxisRange(min = min, max = max, flat = flat)

/** Per-device held gamepad state (sticks, triggers, virtual HAT/trigger holds, and digital holds). */
internal class PerDeviceGamepadState {
    val digitalHeldPadButtons = HashSet<Int>()
    val virtualHeldPadButtons = HashSet<Int>()
    var hatUpHeld = false
    var hatDownHeld = false
    var hatLeftHeld = false
    var hatRightHeld = false
    var l2AxisHeld = false
    var r2AxisHeld = false
    var leftStickX = 0f
    var leftStickY = 0f
    var rightStickX = 0f
    var rightStickY = 0f
    var leftTrigger = 0f
    var rightTrigger = 0f
    var rawLeftTrigger = 0f
    var rawRightTrigger = 0f

    fun hasShapedAnalog(): Boolean = leftStickX != 0f ||
        leftStickY != 0f ||
        rightStickX != 0f ||
        rightStickY != 0f ||
        leftTrigger != 0f ||
        rightTrigger != 0f

    fun hasVirtualActive(): Boolean = hatLeftHeld ||
        hatRightHeld ||
        hatUpHeld ||
        hatDownHeld ||
        l2AxisHeld ||
        r2AxisHeld

    fun syncVirtualAxisReleased(keyCode: Int) {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> hatLeftHeld = false
            KeyEvent.KEYCODE_DPAD_RIGHT -> hatRightHeld = false
            KeyEvent.KEYCODE_DPAD_UP -> hatUpHeld = false
            KeyEvent.KEYCODE_DPAD_DOWN -> hatDownHeld = false
            KeyEvent.KEYCODE_BUTTON_L2 -> l2AxisHeld = false
            KeyEvent.KEYCODE_BUTTON_R2 -> r2AxisHeld = false
        }
    }
}

/** Per-device analog trigger capability preserved across transient UI focus changes until disconnect. */
internal data class AnalogTriggerCapability(
    var hasLeftAnalog: Boolean = false,
    var hasRightAnalog: Boolean = false,
)

/** Aggregated analog stick, trigger, and right-trigger-press state across all connected gamepads. */
internal data class AggregatedGamepadAxes(
    val leftStickX: Float = 0f,
    val leftStickY: Float = 0f,
    val rightStickX: Float = 0f,
    val rightStickY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
    val anyR2AxisHeld: Boolean = false,
    val anyDigitalR2Held: Boolean = false,
)

internal fun aggregateGamepadStates(states: Collection<PerDeviceGamepadState>): AggregatedGamepadAxes {
    var leftStickX = 0f
    var leftStickY = 0f
    var rightStickX = 0f
    var rightStickY = 0f
    var leftTrigger = 0f
    var rightTrigger = 0f
    var anyR2AxisHeld = false
    var anyDigitalR2Held = false
    for (state in states) {
        leftStickX += state.leftStickX
        leftStickY += state.leftStickY
        rightStickX += state.rightStickX
        rightStickY += state.rightStickY
        if (state.leftTrigger > leftTrigger) leftTrigger = state.leftTrigger
        if (state.rightTrigger > rightTrigger) rightTrigger = state.rightTrigger
        if (state.r2AxisHeld) anyR2AxisHeld = true
        if (KeyEvent.KEYCODE_BUTTON_R2 in state.digitalHeldPadButtons) anyDigitalR2Held = true
    }
    return AggregatedGamepadAxes(
        leftStickX = leftStickX,
        leftStickY = leftStickY,
        rightStickX = rightStickX,
        rightStickY = rightStickY,
        leftTrigger = leftTrigger,
        rightTrigger = rightTrigger,
        anyR2AxisHeld = anyR2AxisHeld,
        anyDigitalR2Held = anyDigitalR2Held,
    )
}
