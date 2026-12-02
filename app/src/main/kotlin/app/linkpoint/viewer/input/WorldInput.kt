package app.linkpoint.viewer.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** Logical action categories for the Controls & Keybindings settings screen. */
enum class ActionCategory(val label: String) {
    MOVEMENT("Movement"),
    CAMERA("Camera"),
    INTERACTION("Interaction"),
    INTERFACE("Interface"),
}

/** Every bindable 3D world action in Linkpoint. */
enum class WorldAction(
    val label: String,
    val category: ActionCategory,
    val isHold: Boolean = false,
) {
    MOVE_FORWARD("Move Forward", ActionCategory.MOVEMENT, isHold = true),
    MOVE_BACKWARD("Move Backward", ActionCategory.MOVEMENT, isHold = true),
    TURN_LEFT("Turn Left", ActionCategory.MOVEMENT, isHold = true),
    TURN_RIGHT("Turn Right", ActionCategory.MOVEMENT, isHold = true),
    STRAFE_LEFT("Strafe Left", ActionCategory.MOVEMENT, isHold = true),
    STRAFE_RIGHT("Strafe Right", ActionCategory.MOVEMENT, isHold = true),
    JUMP_FLY_UP("Jump / Fly Up", ActionCategory.MOVEMENT, isHold = true),
    CROUCH_FLY_DOWN("Crouch / Fly Down", ActionCategory.MOVEMENT, isHold = true),
    TOGGLE_FLY("Toggle Fly", ActionCategory.MOVEMENT),
    TOGGLE_RUN("Toggle Always Run", ActionCategory.MOVEMENT),

    TOGGLE_MOUSELOOK("Toggle Mouselook", ActionCategory.CAMERA),
    RESET_CAMERA("Reset Camera", ActionCategory.CAMERA),
    ZOOM_IN("Zoom In", ActionCategory.CAMERA, isHold = true),
    ZOOM_OUT("Zoom Out", ActionCategory.CAMERA, isHold = true),
    ORBIT_UP("Orbit Camera Up", ActionCategory.CAMERA, isHold = true),
    ORBIT_DOWN("Orbit Camera Down", ActionCategory.CAMERA, isHold = true),
    ORBIT_LEFT("Orbit Camera Left", ActionCategory.CAMERA, isHold = true),
    ORBIT_RIGHT("Orbit Camera Right", ActionCategory.CAMERA, isHold = true),

    INTERACT_RETICLE("Touch / Interact Target", ActionCategory.INTERACTION),
    SIT_OR_STAND("Sit / Stand", ActionCategory.INTERACTION),
    TOGGLE_VOICE_MUTE("Toggle Voice Mic", ActionCategory.INTERACTION),

    FOCUS_CHAT("Focus Local Chat", ActionCategory.INTERFACE),
    TOGGLE_ZEN_HUD("Hide / Show HUD", ActionCategory.INTERFACE),
    OPEN_QUICK_MENU("Open Quick Menu", ActionCategory.INTERFACE),
}

/** A keyboard chord: Android KeyEvent keyCode + modifier flags. */
data class KeyChord(
    val keyCode: Int,
    val shift: Boolean = false,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
) {
    fun matches(eventKeyCode: Int, isShift: Boolean, isCtrl: Boolean, isAlt: Boolean): Boolean =
        keyCode == eventKeyCode && shift == isShift && ctrl == isCtrl && alt == isAlt

    fun displayLabel(): String {
        val parts = ArrayList<String>(4)
        if (ctrl) parts += "Ctrl"
        if (alt) parts += "Alt"
        if (shift) parts += "Shift"
        parts += keyCodeLabel(keyCode)
        return parts.joinToString("+")
    }

    fun serialize(): String = "$keyCode:${if (shift) 1 else 0}:${if (ctrl) 1 else 0}:${if (alt) 1 else 0}"

    companion object {
        fun parse(raw: String): KeyChord? {
            val parts = raw.split(':')
            if (parts.size != 4) return null
            val code = parts[0].toIntOrNull() ?: return null
            return KeyChord(
                keyCode = code,
                shift = parts[1] == "1",
                ctrl = parts[2] == "1",
                alt = parts[3] == "1",
            )
        }

        fun keyCodeLabel(code: Int): String = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> "Up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "Down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "Left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "Right"
            KeyEvent.KEYCODE_PAGE_UP -> "PgUp"
            KeyEvent.KEYCODE_PAGE_DOWN -> "PgDn"
            KeyEvent.KEYCODE_MOVE_HOME -> "Home"
            KeyEvent.KEYCODE_ESCAPE -> "Esc"
            KeyEvent.KEYCODE_SPACE -> "Space"
            KeyEvent.KEYCODE_ENTER -> "Enter"
            KeyEvent.KEYCODE_TAB -> "Tab"
            KeyEvent.KEYCODE_EQUALS -> "="
            KeyEvent.KEYCODE_MINUS -> "-"
            KeyEvent.KEYCODE_BUTTON_A -> "Pad A"
            KeyEvent.KEYCODE_BUTTON_B -> "Pad B"
            KeyEvent.KEYCODE_BUTTON_X -> "Pad X"
            KeyEvent.KEYCODE_BUTTON_Y -> "Pad Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "L1 / LB"
            KeyEvent.KEYCODE_BUTTON_R1 -> "R1 / RB"
            KeyEvent.KEYCODE_BUTTON_L2 -> "L2 / LT"
            KeyEvent.KEYCODE_BUTTON_R2 -> "R2 / RT"
            KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
            KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
            KeyEvent.KEYCODE_BUTTON_START -> "Start"
            KeyEvent.KEYCODE_BUTTON_SELECT -> "Select"
            else -> {
                val raw = runCatching { KeyEvent.keyCodeToString(code) }.getOrDefault("KEY_$code")
                raw.removePrefix("KEYCODE_").replace('_', ' ')
            }
        }
    }
}

/**
 * Full editable keyboard & controller configuration.
 * Defaults match **Standard Second Life Viewer keyboard controls** and standard twin-stick gamepad layout.
 */
data class InputConfig(
    /** Primary + optional secondary keyboard chords per action. */
    val keyBindings: Map<WorldAction, List<KeyChord>> = DEFAULT_SL_KEYS,
    /** Gamepad button KeyEvent code per action (0 = unbound). */
    val gamepadBindings: Map<WorldAction, Int> = DEFAULT_GAMEPAD_BUTTONS,
    val stickDeadzone: Float = 0.15f,
    val lookSensitivity: Float = 1.0f,
    val turnSpeedRadPerSec: Float = 2.1f,
    val invertLookY: Boolean = false,
    val invertLookX: Boolean = false,
    val keyboardEnabled: Boolean = true,
    val gamepadEnabled: Boolean = true,
) {
    /** Find any OTHER action already bound to [chord]. */
    fun findKeyConflict(action: WorldAction, chord: KeyChord): WorldAction? =
        keyBindings.entries.firstOrNull { (act, chords) -> act != action && chords.any { it == chord } }?.key

    /** Find any OTHER action already bound to gamepad [buttonCode]. */
    fun findGamepadConflict(action: WorldAction, buttonCode: Int): WorldAction? {
        if (buttonCode == 0) return null
        return gamepadBindings.entries.firstOrNull { (act, code) -> act != action && code == buttonCode }?.key
    }

    /** Return updated config with [action] bound to [chord] at [slot] (0 = primary, 1 = secondary). */
    fun withKeyBinding(action: WorldAction, chord: KeyChord?, slot: Int = 0, replaceConflict: Boolean = true): InputConfig {
        val updated = keyBindings.toMutableMap()
        if (chord != null && replaceConflict) {
            for ((act, list) in updated.entries.toList()) {
                if (act != action && list.any { it == chord }) {
                    updated[act] = list.filterNot { it == chord }
                }
            }
        }
        val cur = (updated[action] ?: emptyList()).toMutableList()
        if (chord == null) {
            if (slot in cur.indices) cur.removeAt(slot)
        } else {
            while (cur.size <= slot) cur.add(chord)
            cur[slot] = chord
            // Deduplicate while preserving order
            val dedup = cur.distinct()
            cur.clear(); cur.addAll(dedup)
        }
        updated[action] = cur
        return copy(keyBindings = updated)
    }

    fun withGamepadBinding(action: WorldAction, buttonCode: Int, replaceConflict: Boolean = true): InputConfig {
        val updated = gamepadBindings.toMutableMap()
        if (buttonCode != 0 && replaceConflict) {
            for ((act, code) in updated.entries.toList()) {
                if (act != action && code == buttonCode) updated[act] = 0
            }
        }
        updated[action] = buttonCode
        return copy(gamepadBindings = updated)
    }

    fun serialize(): String = buildString {
        appendLine("v=1")
        appendLine("deadzone=$stickDeadzone")
        appendLine("sensitivity=$lookSensitivity")
        appendLine("turnSpeed=$turnSpeedRadPerSec")
        appendLine("invertY=$invertLookY")
        appendLine("invertX=$invertLookX")
        appendLine("kb=$keyboardEnabled")
        appendLine("pad=$gamepadEnabled")
        for (a in WorldAction.entries) {
            val chords = keyBindings[a].orEmpty().joinToString(",") { it.serialize() }
            appendLine("k.${a.name}=$chords")
            val gp = gamepadBindings[a] ?: 0
            appendLine("g.${a.name}=$gp")
        }
    }

    companion object {
        /** Standard Second Life desktop viewer keyboard defaults. */
        val DEFAULT_SL_KEYS: Map<WorldAction, List<KeyChord>> = mapOf(
            WorldAction.MOVE_FORWARD to listOf(KeyChord(KeyEvent.KEYCODE_W), KeyChord(KeyEvent.KEYCODE_DPAD_UP)),
            WorldAction.MOVE_BACKWARD to listOf(KeyChord(KeyEvent.KEYCODE_S), KeyChord(KeyEvent.KEYCODE_DPAD_DOWN)),
            WorldAction.TURN_LEFT to listOf(KeyChord(KeyEvent.KEYCODE_A), KeyChord(KeyEvent.KEYCODE_DPAD_LEFT)),
            WorldAction.TURN_RIGHT to listOf(KeyChord(KeyEvent.KEYCODE_D), KeyChord(KeyEvent.KEYCODE_DPAD_RIGHT)),
            WorldAction.STRAFE_LEFT to listOf(
                KeyChord(KeyEvent.KEYCODE_A, shift = true),
                KeyChord(KeyEvent.KEYCODE_DPAD_LEFT, shift = true),
            ),
            WorldAction.STRAFE_RIGHT to listOf(
                KeyChord(KeyEvent.KEYCODE_D, shift = true),
                KeyChord(KeyEvent.KEYCODE_DPAD_RIGHT, shift = true),
            ),
            WorldAction.JUMP_FLY_UP to listOf(KeyChord(KeyEvent.KEYCODE_E), KeyChord(KeyEvent.KEYCODE_PAGE_UP)),
            WorldAction.CROUCH_FLY_DOWN to listOf(KeyChord(KeyEvent.KEYCODE_C), KeyChord(KeyEvent.KEYCODE_PAGE_DOWN)),
            WorldAction.TOGGLE_FLY to listOf(KeyChord(KeyEvent.KEYCODE_F), KeyChord(KeyEvent.KEYCODE_MOVE_HOME)),
            WorldAction.TOGGLE_RUN to listOf(KeyChord(KeyEvent.KEYCODE_R, ctrl = true)),
            WorldAction.TOGGLE_MOUSELOOK to listOf(KeyChord(KeyEvent.KEYCODE_M)),
            WorldAction.RESET_CAMERA to listOf(KeyChord(KeyEvent.KEYCODE_ESCAPE)),
            WorldAction.ZOOM_IN to listOf(KeyChord(KeyEvent.KEYCODE_EQUALS, ctrl = true)),
            WorldAction.ZOOM_OUT to listOf(KeyChord(KeyEvent.KEYCODE_MINUS, ctrl = true)),
            WorldAction.ORBIT_UP to listOf(KeyChord(KeyEvent.KEYCODE_DPAD_UP, alt = true)),
            WorldAction.ORBIT_DOWN to listOf(KeyChord(KeyEvent.KEYCODE_DPAD_DOWN, alt = true)),
            WorldAction.ORBIT_LEFT to listOf(KeyChord(KeyEvent.KEYCODE_DPAD_LEFT, alt = true)),
            WorldAction.ORBIT_RIGHT to listOf(KeyChord(KeyEvent.KEYCODE_DPAD_RIGHT, alt = true)),
            WorldAction.INTERACT_RETICLE to listOf(KeyChord(KeyEvent.KEYCODE_SPACE)),
            WorldAction.SIT_OR_STAND to listOf(KeyChord(KeyEvent.KEYCODE_S, shift = true, ctrl = true)),
            WorldAction.TOGGLE_VOICE_MUTE to listOf(KeyChord(KeyEvent.KEYCODE_V, alt = true)),
            WorldAction.FOCUS_CHAT to listOf(KeyChord(KeyEvent.KEYCODE_ENTER)),
            WorldAction.TOGGLE_ZEN_HUD to listOf(KeyChord(KeyEvent.KEYCODE_H, ctrl = true, alt = true)),
            WorldAction.OPEN_QUICK_MENU to listOf(KeyChord(KeyEvent.KEYCODE_F, ctrl = true)),
        )

        /** Standard twin-stick Bluetooth/USB gamepad button bindings. */
        val DEFAULT_GAMEPAD_BUTTONS: Map<WorldAction, Int> = mapOf(
            WorldAction.JUMP_FLY_UP to KeyEvent.KEYCODE_BUTTON_A,
            WorldAction.CROUCH_FLY_DOWN to KeyEvent.KEYCODE_BUTTON_B,
            WorldAction.INTERACT_RETICLE to KeyEvent.KEYCODE_BUTTON_X,
            WorldAction.TOGGLE_FLY to KeyEvent.KEYCODE_BUTTON_Y,
            WorldAction.TOGGLE_MOUSELOOK to KeyEvent.KEYCODE_BUTTON_R1,
            WorldAction.TOGGLE_RUN to KeyEvent.KEYCODE_BUTTON_THUMBL,
            WorldAction.RESET_CAMERA to KeyEvent.KEYCODE_BUTTON_THUMBR,
            WorldAction.TOGGLE_VOICE_MUTE to KeyEvent.KEYCODE_BUTTON_L1,
            WorldAction.OPEN_QUICK_MENU to KeyEvent.KEYCODE_BUTTON_START,
            WorldAction.TOGGLE_ZEN_HUD to KeyEvent.KEYCODE_BUTTON_SELECT,
            WorldAction.SIT_OR_STAND to KeyEvent.KEYCODE_DPAD_DOWN,
        )

        val DEFAULT = InputConfig()

        fun parse(raw: String?): InputConfig {
            if (raw.isNullOrBlank()) return DEFAULT
            var deadzone = DEFAULT.stickDeadzone
            var sensitivity = DEFAULT.lookSensitivity
            var turnSpeed = DEFAULT.turnSpeedRadPerSec
            var invertY = DEFAULT.invertLookY
            var invertX = DEFAULT.invertLookX
            var kb = DEFAULT.keyboardEnabled
            var pad = DEFAULT.gamepadEnabled
            val keys = DEFAULT_SL_KEYS.toMutableMap()
            val pads = DEFAULT_GAMEPAD_BUTTONS.toMutableMap()

            for (line in raw.lineSequence()) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val k = line.substring(0, eq).trim()
                val v = line.substring(eq + 1).trim()
                when {
                    k == "deadzone" -> deadzone = v.toFloatOrNull()?.coerceIn(0.02f, 0.5f) ?: deadzone
                    k == "sensitivity" -> sensitivity = v.toFloatOrNull()?.coerceIn(0.2f, 3.0f) ?: sensitivity
                    k == "turnSpeed" -> turnSpeed = v.toFloatOrNull()?.coerceIn(0.5f, 5.0f) ?: turnSpeed
                    k == "invertY" -> invertY = v.toBooleanStrictOrNull() ?: invertY
                    k == "invertX" -> invertX = v.toBooleanStrictOrNull() ?: invertX
                    k == "kb" -> kb = v.toBooleanStrictOrNull() ?: kb
                    k == "pad" -> pad = v.toBooleanStrictOrNull() ?: pad
                    k.startsWith("k.") -> {
                        val act = runCatching { WorldAction.valueOf(k.removePrefix("k.")) }.getOrNull() ?: continue
                        keys[act] = if (v.isEmpty()) emptyList() else v.split(',').mapNotNull { KeyChord.parse(it) }
                    }
                    k.startsWith("g.") -> {
                        val act = runCatching { WorldAction.valueOf(k.removePrefix("g.")) }.getOrNull() ?: continue
                        pads[act] = v.toIntOrNull() ?: 0
                    }
                }
            }
            return InputConfig(keys, pads, deadzone, sensitivity, turnSpeed, invertY, invertX, kb, pad)
        }

        /** Apply radial deadzone + quadratic smoothing to a raw [-1, 1] analog stick axis. */
        fun shapeAxis(raw: Float, deadzone: Float): Float {
            val a = abs(raw)
            if (a <= deadzone) return 0f
            val norm = ((a - deadzone) / (1f - deadzone).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            return sign(raw) * norm * norm
        }
    }
}

/** Per-frame continuous input axes sampled by the 3D World loop. */
data class InputAxesState(
    val moveForward: Float = 0f,
    val moveStrafe: Float = 0f,
    val moveUp: Float = 0f,
    val turnYaw: Float = 0f,
    val lookYaw: Float = 0f,
    val lookPitch: Float = 0f,
    val zoomDelta: Float = 0f,
    val hardwareActive: Boolean = false,
) {
    val hasMotion: Boolean
        get() = abs(moveForward) > 0.01f || abs(moveStrafe) > 0.01f ||
            abs(moveUp) > 0.01f || abs(turnYaw) > 0.01f ||
            abs(lookYaw) > 0.01f || abs(lookPitch) > 0.01f || abs(zoomDelta) > 0.01f
}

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
class WorldInputController(initialConfig: InputConfig = InputConfig.DEFAULT) {
    private val _config = MutableStateFlow(initialConfig)
    val config: StateFlow<InputConfig> = _config.asStateFlow()

    private val _axes = MutableStateFlow(InputAxesState())
    val axes: StateFlow<InputAxesState> = _axes.asStateFlow()

    private val _actions = MutableSharedFlow<WorldAction>(extraBufferCapacity = 32)
    /** One-shot discrete actions (Toggle Fly, Toggle Mouselook, Interact, Reset Camera, etc.). */
    val actions: SharedFlow<WorldAction> = _actions.asSharedFlow()

    private val _connectedGamepads = MutableStateFlow<List<String>>(emptyList())
    val connectedGamepads: StateFlow<List<String>> = _connectedGamepads.asStateFlow()

    /** True while the 3D World screen is active and eligible for hardware input. */
    @Volatile private var _worldActive: Boolean = false
    var worldActive: Boolean
        get() = _worldActive
        set(value) {
            val prev = _worldActive
            _worldActive = value
            if (prev && !value) clearHeld()
        }

    /** True while any TextField / IME editor is focused; prevents WASD from moving while typing. */
    @Volatile private var _textInputFocused: Boolean = false
    var textInputFocused: Boolean
        get() = _textInputFocused
        set(value) {
            val prev = _textInputFocused
            _textInputFocused = value
            if (!prev && value) clearHeld()
        }

    /**
     * True while the 3D viewport (`WorldSurfaceView`) holds keyboard focus rather than Compose
     * HUD chips, drawers, or app navigation controls. Losing 3D viewport focus clears held axes.
     */
    @Volatile private var _viewportFocused: Boolean = true
    var viewportFocused: Boolean
        get() = _viewportFocused
        set(value) {
            val prev = _viewportFocused
            _viewportFocused = value
            if (prev && !value) clearHeld()
        }

    /**
     * True while any overlay, drawer, dropdown, or modal dialog is open on `WorldScreen`.
     * Opening an overlay suppresses 3D bindings and clears any held movement axes.
     */
    @Volatile private var _overlayOpen: Boolean = false
    var overlayOpen: Boolean
        get() = _overlayOpen
        set(value) {
            val prev = _overlayOpen
            _overlayOpen = value
            if (!prev && value) clearHeld()
        }

    /** Optional live listener set by ControlsSettingsScreen while waiting for the user to press a key/button. */
    @Volatile var captureListener: ((CapturedInput) -> Unit)? = null

    /** Optional callback invoked when `Escape` or `Back` cancels key-rebind capture without overwriting bindings. */
    @Volatile var captureCancelListener: (() -> Unit)? = null

    /** True while keyboard focus sits on a button inside the rebind dialog (e.g. "Clear Binding" or "Cancel"). */
    @Volatile var captureDialogButtonFocused: Boolean = false

    private val heldActions = HashSet<WorldAction>()
    private var leftStickX = 0f
    private var leftStickY = 0f
    private var rightStickX = 0f
    private var rightStickY = 0f
    private var leftTrigger = 0f
    private var rightTrigger = 0f
    @Volatile private var lastHardwareMs = 0L

    fun updateConfig(newConfig: InputConfig) {
        _config.value = newConfig
        heldActions.clear()
        recomputeAxes()
    }

    fun refreshConnectedGamepads() {
        val names = ArrayList<String>()
        val ids = runCatching { InputDevice.getDeviceIds() }.getOrNull() ?: IntArray(0)
        for (id in ids) {
            val dev = InputDevice.getDevice(id) ?: continue
            val src = dev.sources
            val isPad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
            if (isPad && !dev.isVirtual) {
                names += dev.name.orEmpty().ifBlank { "Controller #$id" }
            }
        }
        _connectedGamepads.value = names.distinct()
    }

    /** Called by MainActivity's Window.Callback.dispatchKeyEvent. Returns true when consumed. */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val isGamepadKey = isGamepadSource(event.source) || isGamepadButtonCode(keyCode)
        return handleKeyEvent(
            keyCode = keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            shift = event.isShiftPressed,
            ctrl = event.isCtrlPressed,
            alt = event.isAltPressed,
            isGamepad = isGamepadKey,
        )
    }

    /** Called by MainActivity.dispatchGenericMotionEvent for analog sticks & triggers. */
    fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (!_worldActive || _overlayOpen || !_config.value.gamepadEnabled) return false
        val isJoystick = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (event.source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (!isJoystick || event.action != MotionEvent.ACTION_MOVE) return false

        val dz = _config.value.stickDeadzone
        leftStickX = InputConfig.shapeAxis(event.getAxisValue(MotionEvent.AXIS_X), dz)
        leftStickY = InputConfig.shapeAxis(event.getAxisValue(MotionEvent.AXIS_Y), dz)
        rightStickX = InputConfig.shapeAxis(
            event.getAxisValue(MotionEvent.AXIS_Z).takeIf { it != 0f } ?: event.getAxisValue(MotionEvent.AXIS_RX),
            dz,
        )
        rightStickY = InputConfig.shapeAxis(
            event.getAxisValue(MotionEvent.AXIS_RZ).takeIf { it != 0f } ?: event.getAxisValue(MotionEvent.AXIS_RY),
            dz,
        )
        leftTrigger = InputConfig.shapeAxis(
            maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE)),
            dz,
        )
        rightTrigger = InputConfig.shapeAxis(
            maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS)),
            dz,
        )
        lastHardwareMs = System.currentTimeMillis()
        recomputeAxes()
        return true
    }

    /** Pure-Kotlin helper used by unit tests & programmatic input; shares exact logic with [onKeyEvent]. */
    fun dispatchKeyDirect(
        keyCode: Int,
        down: Boolean,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        isGamepad: Boolean = false,
    ): Boolean = handleKeyEvent(
        keyCode = keyCode,
        action = if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
        repeatCount = 0,
        shift = shift,
        ctrl = ctrl,
        alt = alt,
        isGamepad = isGamepad || isGamepadButtonCode(keyCode),
    )

    private fun handleKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
        isGamepad: Boolean,
    ): Boolean {
        // Live rebind capture mode in Settings takes priority, while exempting Esc/Back and Tab.
        val capture = captureListener
        if (capture != null) {
            if (isModifierOnly(keyCode)) return false
            if (!isGamepad && (keyCode == KeyEvent.KEYCODE_ESCAPE || keyCode == KeyEvent.KEYCODE_BACK)) {
                if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                    val cancel = captureCancelListener
                    if (cancel != null) {
                        captureListener = null
                        cancel()
                        return true
                    }
                }
                return false
            }
            if (!isGamepad && keyCode == KeyEvent.KEYCODE_TAB) {
                // Allow Tab / Shift+Tab to move focus between "Clear Binding", "Cancel", etc.
                return false
            }
            if (!isGamepad && captureDialogButtonFocused && isDialogActivationKey(keyCode)) {
                // Let Enter / Space activate the focused dialog button ("Clear Binding" / "Cancel").
                return false
            }
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0) {
                if (isGamepad) {
                    capture(CapturedInput.Gamepad(keyCode))
                } else {
                    capture(
                        CapturedInput.Keyboard(
                            KeyChord(
                                keyCode = keyCode,
                                shift = shift,
                                ctrl = ctrl,
                                alt = alt,
                            ),
                        ),
                    )
                }
                return true
            }
            return action == KeyEvent.ACTION_UP
        }

        if (!_worldActive || _textInputFocused || _overlayOpen) return false
        if (!isGamepad && !_viewportFocused) return false

        val cfg = _config.value
        if (isGamepad && !cfg.gamepadEnabled) return false
        if (!isGamepad && !cfg.keyboardEnabled) return false

        // Always allow Shift+Tab to leave the 3D viewport even if bare Tab was explicitly bound.
        if (!isGamepad && keyCode == KeyEvent.KEYCODE_TAB && shift && !ctrl && !alt) return false

        val matchedAction = if (isGamepad) {
            resolveGamepadAction(cfg, keyCode)
        } else {
            resolveKeyboardAction(cfg, keyCode, shift, ctrl, alt)
        } ?: return false

        lastHardwareMs = System.currentTimeMillis()
        when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (matchedAction.isHold) {
                    heldActions.add(matchedAction)
                    recomputeAxes()
                } else if (repeatCount == 0) {
                    _actions.tryEmit(matchedAction)
                }
            }
            KeyEvent.ACTION_UP -> {
                if (matchedAction.isHold) {
                    heldActions.remove(matchedAction)
                    recomputeAxes()
                } else if (!isGamepad) {
                    // Release any other hold action sharing this physical key when modifiers changed
                    releaseAllHoldingKey(cfg, keyCode)
                }
            }
        }
        return true
    }

    fun clearHeld() {
        heldActions.clear()
        leftStickX = 0f; leftStickY = 0f; rightStickX = 0f; rightStickY = 0f
        leftTrigger = 0f; rightTrigger = 0f
        recomputeAxes()
    }

    private fun releaseAllHoldingKey(cfg: InputConfig, keyCode: Int) {
        var changed = false
        for (act in heldActions.toList()) {
            if (cfg.keyBindings[act]?.any { it.keyCode == keyCode } == true) {
                heldActions.remove(act)
                changed = true
            }
        }
        if (changed) recomputeAxes()
    }

    private fun resolveKeyboardAction(
        cfg: InputConfig,
        keyCode: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
    ): WorldAction? {
        // Prefer exact chord match with modifiers first (so Shift+A matches STRAFE_LEFT before A matches TURN_LEFT).
        for ((action, chords) in cfg.keyBindings) {
            if (chords.any { it.matches(keyCode, shift, ctrl, alt) }) return action
        }
        return null
    }

    private fun resolveGamepadAction(cfg: InputConfig, keyCode: Int): WorldAction? =
        cfg.gamepadBindings.entries.firstOrNull { it.value == keyCode }?.key

    private fun recomputeAxes() {
        val cfg = _config.value
        var fwd = -leftStickY // Up on left stick is negative Y in Android MotionEvent
        var strafe = -leftStickX // Positive strafe = left in SL
        var up = 0f
        var turn = 0f
        var lookYaw = rightStickX * (if (cfg.invertLookX) -1f else 1f) * cfg.lookSensitivity
        var lookPitch = -rightStickY * (if (cfg.invertLookY) -1f else 1f) * cfg.lookSensitivity
        var zoom = rightTrigger - leftTrigger

        if (WorldAction.MOVE_FORWARD in heldActions) fwd += 1f
        if (WorldAction.MOVE_BACKWARD in heldActions) fwd -= 1f
        if (WorldAction.STRAFE_LEFT in heldActions) strafe += 1f
        if (WorldAction.STRAFE_RIGHT in heldActions) strafe -= 1f
        if (WorldAction.TURN_LEFT in heldActions) turn += 1f
        if (WorldAction.TURN_RIGHT in heldActions) turn -= 1f
        if (WorldAction.JUMP_FLY_UP in heldActions) up += 1f
        if (WorldAction.CROUCH_FLY_DOWN in heldActions) up -= 1f
        if (WorldAction.ORBIT_LEFT in heldActions) lookYaw -= 1f * cfg.lookSensitivity
        if (WorldAction.ORBIT_RIGHT in heldActions) lookYaw += 1f * cfg.lookSensitivity
        if (WorldAction.ORBIT_UP in heldActions) lookPitch += 1f * cfg.lookSensitivity
        if (WorldAction.ORBIT_DOWN in heldActions) lookPitch -= 1f * cfg.lookSensitivity
        if (WorldAction.ZOOM_IN in heldActions) zoom += 1f
        if (WorldAction.ZOOM_OUT in heldActions) zoom -= 1f

        val recentHw = (System.currentTimeMillis() - lastHardwareMs) < 10_000L
        _axes.value = InputAxesState(
            moveForward = fwd.coerceIn(-1f, 1f),
            moveStrafe = strafe.coerceIn(-1f, 1f),
            moveUp = up.coerceIn(-1f, 1f),
            turnYaw = turn.coerceIn(-1f, 1f),
            lookYaw = lookYaw.coerceIn(-3f, 3f),
            lookPitch = lookPitch.coerceIn(-3f, 3f),
            zoomDelta = zoom.coerceIn(-1f, 1f),
            hardwareActive = recentHw || _connectedGamepads.value.isNotEmpty(),
        )
    }

    private fun isGamepadSource(source: Int): Boolean =
        (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    private fun isGamepadButtonCode(code: Int): Boolean =
        code in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE

    private fun isDialogActivationKey(code: Int): Boolean = code in setOf(
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_SPACE,
    )

    private fun isModifierOnly(code: Int): Boolean = code in setOf(
        KeyEvent.KEYCODE_SHIFT_LEFT,
        KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT,
        KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT,
        KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_META_LEFT,
        KeyEvent.KEYCODE_META_RIGHT,
    )
}
