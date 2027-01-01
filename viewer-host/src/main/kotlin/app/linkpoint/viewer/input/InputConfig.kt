package app.linkpoint.viewer.input

import android.view.KeyEvent
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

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
    val leftStickMode: LeftStickMode = LeftStickMode.SL_STRAFE,
    val automaticFly: Boolean = true,
    val tapTapHoldRun: Boolean = true,
    val actionWheelMode: ActionWheelActivationMode = ActionWheelActivationMode.HOLD,
    val actionWheelSlots: List<ActionWheelCategory> = ActionWheelCategory.DEFAULT_SLOTS,
) {
    /** Find any OTHER action already bound to [chord]. */
    fun findKeyConflict(action: WorldAction, chord: KeyChord): WorldAction? = keyBindings.entries.firstOrNull { (act, chords) -> act != action && chords.any { it == chord } }?.key

    /** Find any OTHER action already bound to gamepad [buttonCode]. */
    fun findGamepadConflict(action: WorldAction, buttonCode: Int): WorldAction? {
        if (buttonCode == 0) return null
        return gamepadBindings.entries.firstOrNull { (act, code) -> act != action && code == buttonCode }?.key
    }

    /** Reverse lookup: return which [WorldAction] is currently bound to physical gamepad [buttonCode], or null. */
    fun actionForGamepadButton(buttonCode: Int): WorldAction? {
        if (buttonCode == 0) return null
        return gamepadBindings.entries.firstOrNull { it.value == buttonCode }?.key
    }

    /** Return which [GamepadPreset] exactly matches the current gamepad bindings + stick mode, if any. */
    fun matchingGamepadPreset(): GamepadPreset? = GamepadPreset.entries.firstOrNull { preset ->
        leftStickMode == preset.leftStickMode &&
            WorldAction.entries.all { act -> (gamepadBindings[act] ?: 0) == (preset.bindings[act] ?: 0) }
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
            cur.clear()
            cur.addAll(dedup)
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

    /** Bind physical [buttonCode] to [newAction], clearing any previous binding on [buttonCode]. */
    fun withGamepadButtonMapped(buttonCode: Int, newAction: WorldAction?): InputConfig {
        if (buttonCode == 0) return this
        val updated = gamepadBindings.toMutableMap()
        for ((act, code) in updated.entries.toList()) {
            if (code == buttonCode) updated[act] = 0
        }
        if (newAction != null) {
            updated[newAction] = buttonCode
        }
        return copy(gamepadBindings = updated)
    }

    /** Apply a built-in Second Life [GamepadPreset] while keeping keyboard bindings and axis tuning intact. */
    fun withGamepadPreset(preset: GamepadPreset): InputConfig = copy(
        gamepadBindings = preset.bindings,
        leftStickMode = preset.leftStickMode,
    )

    /** Return updated config with normalized 8-slot Action Wheel ordering. */
    fun withActionWheelSlots(slots: List<ActionWheelCategory>): InputConfig = copy(
        actionWheelSlots = ActionWheelCategory.normalizeSlots(slots),
    )

    /** Swap two slots on the 8-slice Action Wheel. */
    fun swapActionWheelSlots(fromIndex: Int, toIndex: Int): InputConfig {
        val current = ActionWheelCategory.normalizeSlots(actionWheelSlots).toMutableList()
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return this
        val tmp = current[fromIndex]
        current[fromIndex] = current[toIndex]
        current[toIndex] = tmp
        return copy(actionWheelSlots = current)
    }

    fun serialize(): String = buildString {
        appendLine("v=$CURRENT_CONFIG_VERSION")
        appendLine("deadzone=$stickDeadzone")
        appendLine("sensitivity=$lookSensitivity")
        appendLine("turnSpeed=$turnSpeedRadPerSec")
        appendLine("invertY=$invertLookY")
        appendLine("invertX=$invertLookX")
        appendLine("kb=$keyboardEnabled")
        appendLine("pad=$gamepadEnabled")
        appendLine("leftStickMode=${leftStickMode.name}")
        appendLine("automaticFly=$automaticFly")
        appendLine("tapTapHoldRun=$tapTapHoldRun")
        appendLine("actionWheelMode=${actionWheelMode.name}")
        appendLine("actionWheelSlots=${ActionWheelCategory.normalizeSlots(actionWheelSlots).joinToString(",") { it.name }}")
        for (a in WorldAction.entries) {
            val chords = keyBindings[a].orEmpty().joinToString(",") { it.serialize() }
            appendLine("k.${a.name}=$chords")
            val gp = gamepadBindings[a] ?: 0
            appendLine("g.${a.name}=$gp")
        }
    }

    companion object {
        const val CURRENT_CONFIG_VERSION: Int = 5

        private val LEGACY_V2_SIT_OR_STAND_KEYS: List<KeyChord> = listOf(
            KeyChord(KeyEvent.KEYCODE_S, shift = true, ctrl = true),
        )
        private val LEGACY_V2_SIT_ON_GROUND_KEYS: List<KeyChord> = listOf(
            KeyChord(KeyEvent.KEYCODE_S, shift = true, alt = true),
        )
        private val LEGACY_V2_OPEN_QUICK_MENU_KEYS: List<KeyChord> = listOf(
            KeyChord(KeyEvent.KEYCODE_F, ctrl = true),
        )
        private val LEGACY_V3_INTERACT_RETICLE_KEYS: List<KeyChord> = listOf(
            KeyChord(KeyEvent.KEYCODE_T),
        )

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
            WorldAction.TOGGLE_FLYCAM to listOf(KeyChord(KeyEvent.KEYCODE_F, alt = true)),
            WorldAction.RESET_CAMERA to listOf(KeyChord(KeyEvent.KEYCODE_ESCAPE)),
            WorldAction.ZOOM_IN to listOf(KeyChord(KeyEvent.KEYCODE_EQUALS, ctrl = true)),
            WorldAction.ZOOM_OUT to listOf(KeyChord(KeyEvent.KEYCODE_MINUS, ctrl = true)),
            WorldAction.ORBIT_UP to listOf(KeyChord(KeyEvent.KEYCODE_DPAD_UP, alt = true)),
            WorldAction.ORBIT_DOWN to listOf(KeyChord(KeyEvent.KEYCODE_DPAD_DOWN, alt = true)),
            WorldAction.ORBIT_LEFT to listOf(KeyChord(KeyEvent.KEYCODE_DPAD_LEFT, alt = true)),
            WorldAction.ORBIT_RIGHT to listOf(KeyChord(KeyEvent.KEYCODE_DPAD_RIGHT, alt = true)),
            WorldAction.INTERACT_RETICLE to listOf(
                KeyChord(KeyEvent.KEYCODE_T),
                KeyChord(KeyEvent.KEYCODE_DPAD_CENTER),
            ),
            WorldAction.PRIMARY_FIRE to listOf(KeyChord(KeyEvent.KEYCODE_SPACE)),
            WorldAction.RELEASE_CONTROLS to listOf(KeyChord(KeyEvent.KEYCODE_ESCAPE, shift = true)),
            WorldAction.SIT_OR_STAND to listOf(KeyChord(KeyEvent.KEYCODE_S, shift = true, alt = true)),
            WorldAction.SIT_ON_GROUND to emptyList(),
            WorldAction.TOGGLE_VOICE_MUTE to listOf(KeyChord(KeyEvent.KEYCODE_V, alt = true)),
            WorldAction.FOCUS_CHAT to listOf(KeyChord(KeyEvent.KEYCODE_ENTER)),
            WorldAction.TOGGLE_ZEN_HUD to listOf(KeyChord(KeyEvent.KEYCODE_H, ctrl = true, alt = true)),
            WorldAction.OPEN_QUICK_MENU to emptyList(),
            WorldAction.OPEN_ACTION_WHEEL to emptyList(),
            WorldAction.TOGGLE_MASTER_MUTE to listOf(KeyChord(KeyEvent.KEYCODE_M, alt = true)),
        )

        /** Standard twin-stick Bluetooth/USB gamepad defaults matching Second Life controls. */
        val DEFAULT_GAMEPAD_BUTTONS: Map<WorldAction, Int> = GamepadPreset.SL_STANDARD.bindings

        val DEFAULT = InputConfig()

        fun parse(raw: String?): InputConfig {
            if (raw.isNullOrBlank()) return DEFAULT
            var version = 2
            var deadzone = DEFAULT.stickDeadzone
            var sensitivity = DEFAULT.lookSensitivity
            var turnSpeed = DEFAULT.turnSpeedRadPerSec
            var invertY = DEFAULT.invertLookY
            var invertX = DEFAULT.invertLookX
            var kb = DEFAULT.keyboardEnabled
            var pad = DEFAULT.gamepadEnabled
            var leftStick = DEFAULT.leftStickMode
            var automaticFly = DEFAULT.automaticFly
            var tapTapHoldRun = DEFAULT.tapTapHoldRun
            var actionWheelMode = DEFAULT.actionWheelMode
            var actionWheelSlots = DEFAULT.actionWheelSlots
            var sawOpenActionWheelGamepad = false
            val keys = DEFAULT_SL_KEYS.toMutableMap()
            val pads = DEFAULT_GAMEPAD_BUTTONS.toMutableMap()

            for (line in raw.lineSequence()) {
                val eq = line.indexOf('=')
                if (eq <= 0) continue
                val k = line.substring(0, eq).trim()
                val v = line.substring(eq + 1).trim()
                when {
                    k == "v" -> version = v.toIntOrNull() ?: version

                    k == "deadzone" -> deadzone = v.toFloatOrNull()?.coerceIn(0.02f, 0.5f) ?: deadzone

                    k == "sensitivity" -> sensitivity = v.toFloatOrNull()?.coerceIn(0.2f, 3.0f) ?: sensitivity

                    k == "turnSpeed" -> turnSpeed = v.toFloatOrNull()?.coerceIn(0.5f, 5.0f) ?: turnSpeed

                    k == "invertY" -> invertY = v.toBooleanStrictOrNull() ?: invertY

                    k == "invertX" -> invertX = v.toBooleanStrictOrNull() ?: invertX

                    k == "kb" -> kb = v.toBooleanStrictOrNull() ?: kb

                    k == "pad" -> pad = v.toBooleanStrictOrNull() ?: pad

                    k == "leftStickMode" -> leftStick = runCatching { LeftStickMode.valueOf(v) }.getOrDefault(leftStick)

                    k == "automaticFly" -> automaticFly = v.toBooleanStrictOrNull() ?: automaticFly

                    k == "tapTapHoldRun" -> tapTapHoldRun = v.toBooleanStrictOrNull() ?: tapTapHoldRun

                    k == "actionWheelMode" -> actionWheelMode = runCatching { ActionWheelActivationMode.valueOf(v) }.getOrDefault(actionWheelMode)

                    k == "actionWheelSlots" -> {
                        val parsedSlots = v.split(',').mapNotNull { token ->
                            runCatching { ActionWheelCategory.valueOf(token.trim()) }.getOrNull()
                        }
                        if (parsedSlots.isNotEmpty()) {
                            actionWheelSlots = ActionWheelCategory.normalizeSlots(parsedSlots)
                        }
                    }

                    k.startsWith("k.") -> {
                        val act = runCatching { WorldAction.valueOf(k.removePrefix("k.")) }.getOrNull() ?: continue
                        keys[act] = if (v.isEmpty()) emptyList() else v.split(',').mapNotNull { KeyChord.parse(it) }
                    }

                    k.startsWith("g.") -> {
                        val act = runCatching { WorldAction.valueOf(k.removePrefix("g.")) }.getOrNull() ?: continue
                        if (act == WorldAction.OPEN_ACTION_WHEEL) sawOpenActionWheelGamepad = true
                        pads[act] = v.toIntOrNull() ?: 0
                    }
                }
            }
            if (version < 3) {
                if (keys[WorldAction.SIT_ON_GROUND] == LEGACY_V2_SIT_ON_GROUND_KEYS) {
                    keys[WorldAction.SIT_ON_GROUND] = DEFAULT_SL_KEYS[WorldAction.SIT_ON_GROUND].orEmpty()
                }
                if (keys[WorldAction.SIT_OR_STAND] == LEGACY_V2_SIT_OR_STAND_KEYS) {
                    keys[WorldAction.SIT_OR_STAND] = DEFAULT_SL_KEYS[WorldAction.SIT_OR_STAND].orEmpty()
                }
                if (keys[WorldAction.OPEN_QUICK_MENU] == LEGACY_V2_OPEN_QUICK_MENU_KEYS) {
                    keys[WorldAction.OPEN_QUICK_MENU] = DEFAULT_SL_KEYS[WorldAction.OPEN_QUICK_MENU].orEmpty()
                }
            }
            if (version < 4) {
                if (keys[WorldAction.INTERACT_RETICLE] == LEGACY_V3_INTERACT_RETICLE_KEYS) {
                    keys[WorldAction.INTERACT_RETICLE] = DEFAULT_SL_KEYS[WorldAction.INTERACT_RETICLE].orEmpty()
                }
            }
            if (version < 5) {
                if (!sawOpenActionWheelGamepad && pads[WorldAction.TOGGLE_ZEN_HUD] == KeyEvent.KEYCODE_BUTTON_SELECT) {
                    pads[WorldAction.TOGGLE_ZEN_HUD] = 0
                }
            }
            return InputConfig(
                keyBindings = keys,
                gamepadBindings = pads,
                stickDeadzone = deadzone,
                lookSensitivity = sensitivity,
                turnSpeedRadPerSec = turnSpeed,
                invertLookY = invertY,
                invertLookX = invertX,
                keyboardEnabled = kb,
                gamepadEnabled = pad,
                leftStickMode = leftStick,
                automaticFly = automaticFly,
                tapTapHoldRun = tapTapHoldRun,
                actionWheelMode = actionWheelMode,
                actionWheelSlots = actionWheelSlots,
            )
        }

        /** Apply 1D deadzone + quadratic smoothing to a raw single-axis input (e.g. analog triggers). */
        fun shapeAxis(raw: Float, deadzone: Float): Float {
            val a = abs(raw)
            if (a <= deadzone) return 0f
            val norm = ((a - deadzone) / (1f - deadzone).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            return sign(raw) * norm * norm
        }

        /**
         * Apply a 2D circular radial deadzone to an analog stick vector ([rawX], [rawY]),
         * rescaling `[deadzone, 1f]` into `[0f, 1f]` while preserving stick direction.
         *
         * Clamps input magnitude to `1f` so square-gate controllers reporting `(1f, 1f)`
         * on diagonals do not exceed unit magnitude. When [quadratic] is `true`, applies
         * quadratic radial smoothing (`norm * norm`) for fine camera-look control; otherwise
         * uses linear radial rescaling.
         */
        fun shapeStick(
            rawX: Float,
            rawY: Float,
            deadzone: Float,
            quadratic: Boolean = false,
        ): Pair<Float, Float> {
            val dz = deadzone.coerceAtLeast(0f)
            val mag = hypot(rawX, rawY)
            if (!mag.isFinite() || mag <= dz || mag <= 0f) return 0f to 0f
            val clampedMag = mag.coerceAtMost(1f)
            if (clampedMag <= dz) return 0f to 0f
            val norm = ((clampedMag - dz) / (1f - dz).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            val shapedMag = if (quadratic) norm * norm else norm
            val scale = shapedMag / mag
            return (rawX * scale) to (rawY * scale)
        }
    }
}
