package app.linkpoint.viewer.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.annotation.StringRes
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sign

/** Logical action categories for the Controls & Keybindings settings screen. */
enum class ActionCategory(val label: String, @param:StringRes val labelRes: Int) {
    MOVEMENT("Movement", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_MOVEMENT)),
    CAMERA("Camera", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_CAMERA)),
    INTERACTION("Interaction", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_INTERACTION)),
    INTERFACE("Interface", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_INTERFACE)),
}

/** Every bindable 3D world action in Linkpoint. */
enum class WorldAction(
    val label: String,
    val category: ActionCategory,
    val isHold: Boolean = false,
    @param:StringRes val labelRes: Int,
) {
    MOVE_FORWARD("Move Forward", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_MOVE_FORWARD)),
    MOVE_BACKWARD("Move Backward", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_MOVE_BACKWARD)),
    TURN_LEFT("Turn Left", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TURN_LEFT)),
    TURN_RIGHT("Turn Right", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TURN_RIGHT)),
    STRAFE_LEFT("Strafe Left", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_STRAFE_LEFT)),
    STRAFE_RIGHT("Strafe Right", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_STRAFE_RIGHT)),
    JUMP_FLY_UP("Jump / Fly Up", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_JUMP_FLY_UP)),
    CROUCH_FLY_DOWN("Crouch / Fly Down", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_CROUCH_FLY_DOWN)),
    TOGGLE_FLY("Toggle Fly", ActionCategory.MOVEMENT, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_FLY)),
    TOGGLE_RUN("Toggle Always Run", ActionCategory.MOVEMENT, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_RUN)),

    TOGGLE_MOUSELOOK("Toggle Mouselook", ActionCategory.CAMERA, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_MOUSELOOK)),
    RESET_CAMERA("Reset Camera", ActionCategory.CAMERA, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_RESET_CAMERA)),
    ZOOM_IN("Zoom In", ActionCategory.CAMERA, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ZOOM_IN)),
    ZOOM_OUT("Zoom Out", ActionCategory.CAMERA, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ZOOM_OUT)),
    ORBIT_UP("Orbit Camera Up", ActionCategory.CAMERA, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ORBIT_UP)),
    ORBIT_DOWN("Orbit Camera Down", ActionCategory.CAMERA, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ORBIT_DOWN)),
    ORBIT_LEFT("Orbit Camera Left", ActionCategory.CAMERA, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ORBIT_LEFT)),
    ORBIT_RIGHT("Orbit Camera Right", ActionCategory.CAMERA, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ORBIT_RIGHT)),

    INTERACT_RETICLE("Touch / Interact Target", ActionCategory.INTERACTION, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_INTERACT_RETICLE)),
    PRIMARY_FIRE("Primary Fire / Trigger", ActionCategory.INTERACTION, isHold = true, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_PRIMARY_FIRE)),
    RELEASE_CONTROLS("Release Script Controls", ActionCategory.INTERACTION, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_RELEASE_CONTROLS)),
    SIT_OR_STAND("Sit / Stand", ActionCategory.INTERACTION, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_SIT_OR_STAND)),
    SIT_ON_GROUND("Sit on Ground", ActionCategory.INTERACTION, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_SIT_ON_GROUND)),
    TOGGLE_VOICE_MUTE("Toggle Voice Mic", ActionCategory.INTERACTION, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_VOICE_MUTE)),

    FOCUS_CHAT("Focus Local Chat", ActionCategory.INTERFACE, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_FOCUS_CHAT)),
    TOGGLE_ZEN_HUD("Hide / Show HUD", ActionCategory.INTERFACE, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_ZEN_HUD)),
    OPEN_QUICK_MENU("Open Quick Menu", ActionCategory.INTERFACE, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_OPEN_QUICK_MENU)),
    TOGGLE_MASTER_MUTE("Mute / Unmute All Audio", ActionCategory.INTERFACE, labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_MASTER_MUTE)),
}

/** A keyboard chord: Android KeyEvent keyCode + modifier flags. */
data class KeyChord(
    val keyCode: Int,
    val shift: Boolean = false,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
) {
    fun matches(eventKeyCode: Int, isShift: Boolean, isCtrl: Boolean, isAlt: Boolean): Boolean = keyCode == eventKeyCode && shift == isShift && ctrl == isCtrl && alt == isAlt

    fun displayLabel(): String {
        val parts = ArrayList<String>(4)
        if (ctrl) parts += "Ctrl"
        if (alt) parts += "Alt"
        if (shift) parts += "Shift"
        parts += keyCodeLabel(keyCode)
        return parts.joinToString("+")
    }

    fun serialize(): String = "$keyCode:${if (shift) 1 else 0}:${if (ctrl) 1 else 0}:${if (alt) 1 else 0}"

    fun toAndroidMetaState(): Int {
        var meta = 0
        if (ctrl) meta = meta or KeyEvent.META_CTRL_ON
        if (shift) meta = meta or KeyEvent.META_SHIFT_ON
        if (alt) meta = meta or KeyEvent.META_ALT_ON
        return meta
    }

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
            KeyEvent.KEYCODE_DPAD_CENTER -> "Center"
            KeyEvent.KEYCODE_PAGE_UP -> "PgUp"
            KeyEvent.KEYCODE_PAGE_DOWN -> "PgDn"
            KeyEvent.KEYCODE_MOVE_HOME -> "Home"
            KeyEvent.KEYCODE_ESCAPE -> "Esc"
            KeyEvent.KEYCODE_SPACE -> "Space"
            KeyEvent.KEYCODE_ENTER -> "Enter"
            KeyEvent.KEYCODE_TAB -> "Tab"
            KeyEvent.KEYCODE_EQUALS -> "="
            KeyEvent.KEYCODE_MINUS -> "-"
            KeyEvent.KEYCODE_SLASH -> "/"
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> ('A' + (code - KeyEvent.KEYCODE_A)).toString()
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> ('0' + (code - KeyEvent.KEYCODE_0)).toString()
            KeyEvent.KEYCODE_BUTTON_A -> "A"
            KeyEvent.KEYCODE_BUTTON_B -> "B"
            KeyEvent.KEYCODE_BUTTON_X -> "X"
            KeyEvent.KEYCODE_BUTTON_Y -> "Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "L1 / LB"
            KeyEvent.KEYCODE_BUTTON_R1 -> "R1 / RB"
            KeyEvent.KEYCODE_BUTTON_L2 -> "L2 / LT"
            KeyEvent.KEYCODE_BUTTON_R2 -> "R2 / RT"
            KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3"
            KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3"
            KeyEvent.KEYCODE_BUTTON_START -> "Start"
            KeyEvent.KEYCODE_BUTTON_SELECT -> "Select"
            else -> formatFunctionOrFallbackKeyCodeLabel(code)
        }

        fun gamepadButtonLabel(code: Int): String = when (code) {
            0 -> "Unbound"
            KeyEvent.KEYCODE_DPAD_UP -> "D-Pad Up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "D-Pad Down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "D-Pad Left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "D-Pad Right"
            KeyEvent.KEYCODE_BUTTON_A -> "Pad A"
            KeyEvent.KEYCODE_BUTTON_B -> "Pad B"
            KeyEvent.KEYCODE_BUTTON_X -> "Pad X"
            KeyEvent.KEYCODE_BUTTON_Y -> "Pad Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "L1 / LB"
            KeyEvent.KEYCODE_BUTTON_R1 -> "R1 / RB"
            KeyEvent.KEYCODE_BUTTON_L2 -> "L2 / LT"
            KeyEvent.KEYCODE_BUTTON_R2 -> "R2 / RT"
            KeyEvent.KEYCODE_BUTTON_THUMBL -> "L3 (Left Stick)"
            KeyEvent.KEYCODE_BUTTON_THUMBR -> "R3 (Right Stick)"
            KeyEvent.KEYCODE_BUTTON_START -> "Start / Menu"
            KeyEvent.KEYCODE_BUTTON_SELECT -> "Select / View"
            else -> keyCodeLabel(code)
        }
    }
}

/** How the physical game controller's Left Analog Stick horizontal axis behaves. */
enum class LeftStickMode(val label: String, val summary: String, @param:StringRes val labelRes: Int, @param:StringRes val summaryRes: Int) {
    SL_STRAFE("Twin-Stick (Move & Strafe)", "Left stick moves & strafes; Right stick rotates camera", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_LEFT_STICK_MODE_SL_STRAFE), summaryRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_LEFT_STICK_MODE_SL_STRAFE_SUMMARY)),
    SL_TURN("SL Classic (Move & Turn)", "Left stick moves & turns like W/A/S/D; Right stick orbits camera", labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_LEFT_STICK_MODE_SL_TURN), summaryRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_LEFT_STICK_MODE_SL_TURN_SUMMARY)),
}

/** Visual layout zone on the interactive physical controller diagram. */
enum class GamepadZone {
    SHOULDERS,
    DPAD,
    FACE,
    CENTER,
    STICKS,
}

/** Metadata for a physical game controller button displayed in the Visual Mapping Interface. */
data class GamepadButtonSpec(
    val keyCode: Int,
    val shortGlyph: String,
    /** English button name for telemetry/tests; UI renders [fullNameRes] localized. */
    val fullName: String,
    val zone: GamepadZone,
    /** English SL-default hint for telemetry/tests; UI renders [secondLifeHintRes] localized. */
    val secondLifeHint: String,
    @param:StringRes val fullNameRes: Int,
    @param:StringRes val secondLifeHintRes: Int,
)

/** Standard physical game controller layout presets aligned with Second Life defaults. */
enum class GamepadPreset(
    val label: String,
    val summary: String,
    val bindings: Map<WorldAction, Int>,
    val leftStickMode: LeftStickMode,
    @param:StringRes val labelRes: Int,
    @param:StringRes val summaryRes: Int,
) {
    SL_STANDARD(
        label = "SL Standard",
        summary = "Twin-stick movement & camera rotation, A Jump, B Crouch, X Interact, Y Fly, LB Sit/Stand, LT/RT Zoom, D-Pad Move",
        bindings = mapOf(
            WorldAction.JUMP_FLY_UP to KeyEvent.KEYCODE_BUTTON_A,
            WorldAction.CROUCH_FLY_DOWN to KeyEvent.KEYCODE_BUTTON_B,
            WorldAction.INTERACT_RETICLE to KeyEvent.KEYCODE_BUTTON_X,
            WorldAction.TOGGLE_FLY to KeyEvent.KEYCODE_BUTTON_Y,
            WorldAction.SIT_OR_STAND to KeyEvent.KEYCODE_BUTTON_L1,
            WorldAction.TOGGLE_MOUSELOOK to KeyEvent.KEYCODE_BUTTON_R1,
            WorldAction.ZOOM_OUT to KeyEvent.KEYCODE_BUTTON_L2,
            WorldAction.ZOOM_IN to KeyEvent.KEYCODE_BUTTON_R2,
            WorldAction.TOGGLE_RUN to KeyEvent.KEYCODE_BUTTON_THUMBL,
            WorldAction.RESET_CAMERA to KeyEvent.KEYCODE_BUTTON_THUMBR,
            WorldAction.MOVE_FORWARD to KeyEvent.KEYCODE_DPAD_UP,
            WorldAction.MOVE_BACKWARD to KeyEvent.KEYCODE_DPAD_DOWN,
            WorldAction.TURN_LEFT to KeyEvent.KEYCODE_DPAD_LEFT,
            WorldAction.TURN_RIGHT to KeyEvent.KEYCODE_DPAD_RIGHT,
            WorldAction.OPEN_QUICK_MENU to KeyEvent.KEYCODE_BUTTON_START,
            WorldAction.TOGGLE_ZEN_HUD to KeyEvent.KEYCODE_BUTTON_SELECT,
        ),
        leftStickMode = LeftStickMode.SL_STRAFE,
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GAMEPAD_PRESET_SL_STANDARD),
        summaryRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GAMEPAD_PRESET_SL_STANDARD_SUMMARY),
    ),
    SL_CAMERA_ORBIT(
        label = "SL Camera & Flycam",
        summary = "Left stick Move & Turn, D-Pad Camera Orbit, LT/RT Zoom, LB Sit/Stand, RB Mouselook, R3 Reset Camera",
        bindings = mapOf(
            WorldAction.JUMP_FLY_UP to KeyEvent.KEYCODE_BUTTON_A,
            WorldAction.CROUCH_FLY_DOWN to KeyEvent.KEYCODE_BUTTON_B,
            WorldAction.INTERACT_RETICLE to KeyEvent.KEYCODE_BUTTON_X,
            WorldAction.TOGGLE_FLY to KeyEvent.KEYCODE_BUTTON_Y,
            WorldAction.SIT_OR_STAND to KeyEvent.KEYCODE_BUTTON_L1,
            WorldAction.TOGGLE_MOUSELOOK to KeyEvent.KEYCODE_BUTTON_R1,
            WorldAction.ZOOM_OUT to KeyEvent.KEYCODE_BUTTON_L2,
            WorldAction.ZOOM_IN to KeyEvent.KEYCODE_BUTTON_R2,
            WorldAction.TOGGLE_RUN to KeyEvent.KEYCODE_BUTTON_THUMBL,
            WorldAction.RESET_CAMERA to KeyEvent.KEYCODE_BUTTON_THUMBR,
            WorldAction.ORBIT_UP to KeyEvent.KEYCODE_DPAD_UP,
            WorldAction.ORBIT_DOWN to KeyEvent.KEYCODE_DPAD_DOWN,
            WorldAction.ORBIT_LEFT to KeyEvent.KEYCODE_DPAD_LEFT,
            WorldAction.ORBIT_RIGHT to KeyEvent.KEYCODE_DPAD_RIGHT,
            WorldAction.OPEN_QUICK_MENU to KeyEvent.KEYCODE_BUTTON_START,
            WorldAction.TOGGLE_ZEN_HUD to KeyEvent.KEYCODE_BUTTON_SELECT,
        ),
        leftStickMode = LeftStickMode.SL_TURN,
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GAMEPAD_PRESET_SL_CAMERA_ORBIT),
        summaryRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GAMEPAD_PRESET_SL_CAMERA_ORBIT_SUMMARY),
    ),
}

/** Ordered physical gamepad buttons rendered in Linkpoint's Visual Controller Mapper. */
object GamepadButtonCatalog {
    val ALL_BUTTONS: List<GamepadButtonSpec> = listOf(
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_L2,
            "LT",
            "Left Trigger (L2 / LT)",
            GamepadZone.SHOULDERS,
            "SL Zoom Out",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_L2),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_L2_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_L1,
            "LB",
            "Left Bumper (L1 / LB)",
            GamepadZone.SHOULDERS,
            "SL Sit / Stand",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_L1),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_L1_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_R1,
            "RB",
            "Right Bumper (R1 / RB)",
            GamepadZone.SHOULDERS,
            "SL Mouselook",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_R1),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_R1_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_R2,
            "RT",
            "Right Trigger (R2 / RT)",
            GamepadZone.SHOULDERS,
            "SL Zoom In",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_R2),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_R2_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_DPAD_UP,
            "▲",
            "D-Pad Up",
            GamepadZone.DPAD,
            "SL Move Forward",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_DPAD_UP),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_DPAD_UP_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_DPAD_DOWN,
            "▼",
            "D-Pad Down",
            GamepadZone.DPAD,
            "SL Move Back",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_DPAD_DOWN),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_DPAD_DOWN_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_DPAD_LEFT,
            "◀",
            "D-Pad Left",
            GamepadZone.DPAD,
            "SL Turn Left",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_DPAD_LEFT),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_DPAD_LEFT_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_DPAD_RIGHT,
            "▶",
            "D-Pad Right",
            GamepadZone.DPAD,
            "SL Turn Right",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_DPAD_RIGHT),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_DPAD_RIGHT_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_Y,
            "Y",
            "Y / Triangle",
            GamepadZone.FACE,
            "SL Toggle Fly",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_Y),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_Y_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_X,
            "X",
            "X / Square",
            GamepadZone.FACE,
            "SL Interact",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_X),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_X_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_B,
            "B",
            "B / Circle",
            GamepadZone.FACE,
            "SL Crouch / Fly Down",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_B),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_B_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_A,
            "A",
            "A / Cross",
            GamepadZone.FACE,
            "SL Jump / Fly Up",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_A),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_A_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_SELECT,
            "View",
            "Select / View",
            GamepadZone.CENTER,
            "SL Hide HUD",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_SELECT),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_SELECT_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_START,
            "Menu",
            "Start / Menu",
            GamepadZone.CENTER,
            "SL Quick Menu",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_START),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_START_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_THUMBL,
            "L3",
            "Left Stick Click (L3)",
            GamepadZone.STICKS,
            "SL Always Run",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_THUMBL),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_THUMBL_SL_HINT),
        ),
        GamepadButtonSpec(
            KeyEvent.KEYCODE_BUTTON_THUMBR,
            "R3",
            "Right Stick Click (R3)",
            GamepadZone.STICKS,
            "SL Reset Camera",
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_THUMBR),
            ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_CONTROLLER_BUTTON_THUMBR_SL_HINT),
        ),
    )

    fun byKeyCode(keyCode: Int): GamepadButtonSpec? = ALL_BUTTONS.firstOrNull { it.keyCode == keyCode }
}

/** Live controller button & stick telemetry used by the Visual Controller Mapper in Settings. */
data class GamepadLiveState(
    val pressedButtons: Set<Int> = emptySet(),
    val leftStickX: Float = 0f,
    val leftStickY: Float = 0f,
    val rightStickX: Float = 0f,
    val rightStickY: Float = 0f,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
    val lastButtonCode: Int? = null,
)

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
        for (a in WorldAction.entries) {
            val chords = keyBindings[a].orEmpty().joinToString(",") { it.serialize() }
            appendLine("k.${a.name}=$chords")
            val gp = gamepadBindings[a] ?: 0
            appendLine("g.${a.name}=$gp")
        }
    }

    companion object {
        const val CURRENT_CONFIG_VERSION: Int = 4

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
            if (version < CURRENT_CONFIG_VERSION) {
                if (keys[WorldAction.INTERACT_RETICLE] == LEGACY_V3_INTERACT_RETICLE_KEYS) {
                    keys[WorldAction.INTERACT_RETICLE] = DEFAULT_SL_KEYS[WorldAction.INTERACT_RETICLE].orEmpty()
                }
            }
            return InputConfig(keys, pads, deadzone, sensitivity, turnSpeed, invertY, invertX, kb, pad, leftStick)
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

class WorldInputController(
    initialConfig: InputConfig = InputConfig.DEFAULT,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val expiryScope: CoroutineScope? = null,
    private val connectedGamepadsProvider: () -> List<String> = ::querySystemConnectedGamepads,
    private val connectedGamepadIdsProvider: () -> List<Int> = ::querySystemConnectedGamepadIds,
) {
    companion object {
        const val HARDWARE_ACTIVE_TIMEOUT_MS: Long = 10_000L
        private const val FALLBACK_GAMEPAD_DEVICE_KEY: Int = 0

        /** Camera zoom distance change in meters per vertical mouse scroll tick (`AXIS_VSCROLL = 1.0`). */
        const val MOUSE_SCROLL_ZOOM_METERS_PER_TICK: Float = 0.8f

        private fun querySystemConnectedGamepads(): List<String> {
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
            return names.distinct()
        }

        private fun querySystemConnectedGamepadIds(): List<Int> {
            val padIds = ArrayList<Int>()
            val ids = runCatching { InputDevice.getDeviceIds() }.getOrNull() ?: IntArray(0)
            for (id in ids) {
                val dev = InputDevice.getDevice(id) ?: continue
                val src = dev.sources
                val isPad = (src and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                    (src and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                if (isPad && !dev.isVirtual) {
                    padIds += id
                }
            }
            return padIds
        }
    }
    private val _config = MutableStateFlow(initialConfig)
    val config: StateFlow<InputConfig> = _config.asStateFlow()

    private val _axes = MutableStateFlow(InputAxesState())
    val axes: StateFlow<InputAxesState> = _axes.asStateFlow()

    private val _hardwareActive = MutableStateFlow(false)
    val hardwareActive: StateFlow<Boolean> = _hardwareActive.asStateFlow()

    private val _actions = MutableSharedFlow<WorldAction>(extraBufferCapacity = 32)

    /** One-shot discrete actions (Toggle Fly, Toggle Mouselook, Interact, Reset Camera, etc.). */
    val actions: SharedFlow<WorldAction> = _actions.asSharedFlow()

    private val _viewportFocusEscapeRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 8)

    /**
     * One-shot requests emitted when a hardware keypad escape key (`Menu`, `Soft Left`, `Soft Right`)
     * is pressed while the 3D viewport holds focus with no overlay or text input active.
     */
    val viewportFocusEscapeRequests: SharedFlow<Unit> = _viewportFocusEscapeRequests.asSharedFlow()

    private val _movementPulses = MutableSharedFlow<WorldAction>(extraBufferCapacity = 32)

    /**
     * One-shot key-down pulses for holdable movement/camera actions so rapid nav-key taps
     * (where ACTION_DOWN and ACTION_UP arrive between frame ticks) still register a clean step.
     */
    val movementPulses: SharedFlow<WorldAction> = _movementPulses.asSharedFlow()

    private val _mouseScrollZoom = MutableSharedFlow<Float>(extraBufferCapacity = 32)

    /**
     * Camera zoom deltas in meters emitted from physical mouse `ACTION_SCROLL` (`AXIS_VSCROLL`) events.
     * Negative values zoom in (scroll up); positive values zoom out (scroll down).
     */
    val mouseScrollZoom: SharedFlow<Float> = _mouseScrollZoom.asSharedFlow()

    private val _windowHasFocus = MutableStateFlow(true)

    /** True while the hosting activity window currently holds OS window focus. */
    val windowHasFocus: StateFlow<Boolean> = _windowHasFocus.asStateFlow()

    private val _pointerCaptured = MutableStateFlow(false)

    /** True while Android hardware pointer capture is currently active on the 3D viewport. */
    val pointerCaptured: StateFlow<Boolean> = _pointerCaptured.asStateFlow()

    private val _textInputFocusedState = MutableStateFlow(false)

    /** Observable state mirror of [textInputFocused] for Compose effects such as pointer-capture gating. */
    val textInputFocusedState: StateFlow<Boolean> = _textInputFocusedState.asStateFlow()

    private val _overlayOpenState = MutableStateFlow(false)

    /** Observable state mirror of [overlayOpen] for Compose consumers such as shell shortcut gating. */
    val overlayOpenState: StateFlow<Boolean> = _overlayOpenState.asStateFlow()

    private val _connectedGamepads = MutableStateFlow<List<String>>(emptyList())
    val connectedGamepads: StateFlow<List<String>> = _connectedGamepads.asStateFlow()

    private val _activeGamepadDeviceId = MutableStateFlow<Int?>(null)

    /** Most recently active physical (non-virtual) gamepad `InputDevice` ID, or `null` when none is active. */
    val activeGamepadDeviceId: StateFlow<Int?> = _activeGamepadDeviceId.asStateFlow()

    private val _activeInputModality = MutableStateFlow(InputModality.TOUCH)

    /** Most recently used input modality (touchscreen, hardware keyboard, or physical gamepad). */
    val activeInputModality: StateFlow<InputModality> = _activeInputModality.asStateFlow()

    private val _gamepadLive = MutableStateFlow(GamepadLiveState())

    /** Live controller buttons + sticks state for visual diagnostics in the Settings mapper. */
    val gamepadLive: StateFlow<GamepadLiveState> = _gamepadLive.asStateFlow()

    /** True while the 3D World screen is active and eligible for hardware input. */
    @Volatile private var _worldActive: Boolean = false
    var worldActive: Boolean
        get() = _worldActive
        set(value) {
            val prev = _worldActive
            _worldActive = value
            if (prev != value) clearHeld()
        }

    /**
     * Idempotent focus lease representing a single focused text input registered with a
     * [WorldInputController]. Calling [release] (or [close]) more than once is a safe no-op.
     */
    class TextInputFocusLease internal constructor(
        private val controller: WorldInputController,
        private val token: Any,
    ) : AutoCloseable {
        private val released = AtomicBoolean(false)

        val isActive: Boolean
            get() = !released.get()

        fun release() {
            if (released.compareAndSet(false, true)) {
                controller.releaseTextInputFocus(token)
            }
        }

        override fun close() {
            release()
        }
    }

    private val textInputFocusLock = Any()
    private val activeTextInputFocusTokens = HashSet<Any>()

    /** True while any TextField / IME editor holds an active focus lease; prevents WASD from moving while typing. */
    @Volatile private var _textInputFocused: Boolean = false
    val textInputFocused: Boolean
        get() = _textInputFocused

    /** Number of currently active text-input focus leases held on this controller. */
    val activeTextInputFocusCount: Int
        get() = synchronized(textInputFocusLock) { activeTextInputFocusTokens.size }

    /**
     * Acquires an idempotent text-input focus lease. While at least one lease is active,
     * [textInputFocused] and [textInputFocusedState] remain `true`. Transitioning from 0 to 1
     * active leases clears any held 3D movement inputs via [clearHeld].
     */
    fun acquireTextInputFocus(): TextInputFocusLease {
        val token = Any()
        var transitionedToFocused = false
        synchronized(textInputFocusLock) {
            val wasEmpty = activeTextInputFocusTokens.isEmpty()
            activeTextInputFocusTokens.add(token)
            if (wasEmpty) {
                _textInputFocused = true
                _textInputFocusedState.value = true
                transitionedToFocused = true
            }
        }
        if (transitionedToFocused) {
            clearHeld()
        }
        return TextInputFocusLease(controller = this, token = token)
    }

    private fun releaseTextInputFocus(token: Any) {
        var transitionedToUnfocused = false
        synchronized(textInputFocusLock) {
            if (!activeTextInputFocusTokens.remove(token)) return
            if (activeTextInputFocusTokens.isEmpty()) {
                _textInputFocused = false
                _textInputFocusedState.value = false
                transitionedToUnfocused = true
            }
        }
        if (transitionedToUnfocused) {
            clearHeld()
        }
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
            _overlayOpenState.value = value
            if (prev != value) clearHeld()
        }

    /**
     * True while the Visual Controller Mapper UI is mounted in Settings so physical controller
     * presses/sticks update [_gamepadLive] without affecting the 3D world.
     */
    @Volatile var visualMapperActive: Boolean = false
        set(value) {
            val prev = field
            field = value
            if (!value) {
                _gamepadLive.value = GamepadLiveState()
                if (prev) clearHeld()
            }
        }

    /** Optional live listener set by ControlsSettingsScreen while waiting for the user to press a key/button. */
    @Volatile var captureListener: ((CapturedInput) -> Unit)? = null

    /** Optional callback invoked when `Escape` or `Back` cancels key-rebind capture without overwriting bindings. */
    @Volatile var captureCancelListener: (() -> Unit)? = null

    /** True while keyboard focus sits on a button inside the rebind dialog (e.g. "Clear Binding" or "Cancel"). */
    @Volatile var captureDialogButtonFocused: Boolean = false

    /** True while the active rebind capture dialog targets a gamepad slot, letting keyboard/Switch Access navigation reach Compose. */
    @Volatile var captureGamepadOnly: Boolean = false

    private sealed interface HeldInputSource {
        data class Keyboard(val chord: KeyChord) : HeldInputSource

        data class Gamepad(val deviceKey: Int, val buttonCode: Int) : HeldInputSource
    }

    private val heldSources = HashMap<WorldAction, MutableSet<HeldInputSource>>()
    private val activeGestureHotkeyCodes = HashSet<Int>()
    private val digitalPadButtonsSeen = HashMap<Int, MutableSet<Int>>()
    private val gamepadStates = HashMap<Int, PerDeviceGamepadState>()
    private val analogTriggerCapabilities = HashMap<Int, AnalogTriggerCapability>()

    private val hardwareActiveLock = Any()
    private val expiryJobLock = Any()
    private var expiryJob: Job? = null

    @Volatile private var lastKeyboardHardwareMs = 0L

    @Volatile private var lastGamepadHardwareMs = 0L

    val lastHardwareEventMs: Long
        get() = maxOf(lastKeyboardHardwareMs, lastGamepadHardwareMs)

    /**
     * Records a touchscreen interaction so world haptics immediately route back to the phone
     * instead of staying pinned to an idle Bluetooth gamepad. Ignores non-touchscreen motion
     * sources (such as joystick, gamepad, or mouse hover) so controller input never clears
     * gamepad modality.
     */
    fun onTouchInteraction(source: Int = InputDevice.SOURCE_TOUCHSCREEN) {
        if ((source and InputDevice.SOURCE_TOUCHSCREEN) != InputDevice.SOURCE_TOUCHSCREEN) return
        _activeInputModality.value = InputModality.TOUCH
    }

    /**
     * Returns the active physical gamepad `InputDevice` ID for world haptic routing only when
     * the player's active input modality is [InputModality.GAMEPAD] and physical gamepad input
     * occurred within [HARDWARE_ACTIVE_TIMEOUT_MS].
     */
    fun activeGamepadIdForHaptics(nowMs: Long = clockMs()): Int? {
        val deviceId = _activeGamepadDeviceId.value ?: return null
        if (_activeInputModality.value != InputModality.GAMEPAD) return null
        val lastGamepadMs = lastGamepadHardwareMs
        if (lastGamepadMs <= 0L) return null
        return if ((nowMs - lastGamepadMs) < HARDWARE_ACTIVE_TIMEOUT_MS) deviceId else null
    }

    fun updateConfig(newConfig: InputConfig) {
        _config.value = newConfig
        clearHeld()
    }

    /** Synchronize OS window focus transitions from `MainActivity.onWindowFocusChanged`. */
    fun setWindowHasFocus(hasFocus: Boolean) {
        _windowHasFocus.value = hasFocus
        if (!hasFocus) {
            _pointerCaptured.value = false
            clearHeld()
        }
    }

    private fun canControlWorld(requireViewportFocus: Boolean = true): Boolean = _windowHasFocus.value &&
        _worldActive &&
        !_textInputFocused &&
        !_overlayOpen &&
        (!requireViewportFocus || _viewportFocused)

    /** Optional callback invoked synchronously whenever [setPointerCaptured] updates pointer capture state. */
    var onPointerCaptureChangedListener: ((hasCapture: Boolean) -> Unit)? = null

    /** Synchronize Android pointer capture state from `Window.Callback.onPointerCaptureChanged` or `WorldSurfaceView`. */
    fun setPointerCaptured(captured: Boolean) {
        _pointerCaptured.value = captured
        onPointerCaptureChangedListener?.invoke(captured)
    }

    fun refreshConnectedGamepads() {
        val connected = connectedGamepadsProvider().distinct()
        _connectedGamepads.value = connected
        val currentActive = _activeGamepadDeviceId.value
        if (currentActive != null) {
            val connectedIds = connectedGamepadIdsProvider()
            if (connected.isEmpty() || (connectedIds.isNotEmpty() && currentActive !in connectedIds)) {
                _activeGamepadDeviceId.value = null
            }
        }
        refreshHardwareActive()
    }

    fun onHardwareDeviceRemoved(removedDeviceId: Int? = null) {
        val connected = connectedGamepadsProvider().distinct()
        _connectedGamepads.value = connected
        val currentActive = _activeGamepadDeviceId.value
        if (connected.isEmpty()) {
            _activeGamepadDeviceId.value = null
            lastGamepadHardwareMs = 0L
            if (!isRecentHardware(clockMs())) {
                cancelHardwareExpiry()
            }
            analogTriggerCapabilities.clear()
            clearHeld()
            return
        }
        if (removedDeviceId == null) {
            if (currentActive != null) {
                val connectedIds = connectedGamepadIdsProvider()
                if (connectedIds.isNotEmpty() && currentActive !in connectedIds) {
                    _activeGamepadDeviceId.value = null
                }
            }
            analogTriggerCapabilities.clear()
            clearHeld()
            return
        }
        if (currentActive == removedDeviceId) {
            _activeGamepadDeviceId.value = null
        } else if (currentActive != null) {
            val connectedIds = connectedGamepadIdsProvider()
            if (connectedIds.isNotEmpty() && currentActive !in connectedIds) {
                _activeGamepadDeviceId.value = null
            }
        }
        clearDeviceState(digitalPadDeviceKey(removedDeviceId))
    }

    private fun clearDeviceState(deviceKey: Int) {
        val _ = gamepadStates.remove(deviceKey)
        val _ = digitalPadButtonsSeen.remove(deviceKey)
        val _ = analogTriggerCapabilities.remove(deviceKey)
        val iterator = heldSources.entries.iterator()
        while (iterator.hasNext()) {
            val (_, sources) = iterator.next()
            val _ = sources.removeAll { source -> source is HeldInputSource.Gamepad && source.deviceKey == deviceKey }
            if (sources.isEmpty()) {
                iterator.remove()
            }
        }
        recomputeAxes()
    }

    fun refreshHardwareActive() {
        synchronized(hardwareActiveLock) {
            val isHardwareActive = computeHardwareActive()
            if (_hardwareActive.value != isHardwareActive) {
                _hardwareActive.value = isHardwareActive
            }
            _axes.update { current ->
                if (current.hardwareActive == isHardwareActive) {
                    current
                } else {
                    current.copy(hardwareActive = isHardwareActive)
                }
            }
        }
    }

    private fun isRecentHardware(nowMs: Long): Boolean {
        val lastEventMs = lastHardwareEventMs
        return lastEventMs > 0L && (nowMs - lastEventMs) < HARDWARE_ACTIVE_TIMEOUT_MS
    }

    private fun computeHardwareActive(nowMs: Long = clockMs()): Boolean = isRecentHardware(nowMs) || _connectedGamepads.value.isNotEmpty()

    private fun scheduleHardwareExpiry() {
        val scope = expiryScope ?: return
        synchronized(expiryJobLock) {
            if (expiryJob?.isActive == true) return
            expiryJob = scope.launch {
                try {
                    while (true) {
                        val lastEventMs = lastHardwareEventMs
                        if (lastEventMs <= 0L) break
                        val elapsedMs = (clockMs() - lastEventMs).coerceAtLeast(0L)
                        val remainingMs = HARDWARE_ACTIVE_TIMEOUT_MS - elapsedMs
                        if (remainingMs <= 0L) break
                        delay(remainingMs)
                    }
                } finally {
                    synchronized(expiryJobLock) {
                        if (expiryJob == coroutineContext[Job]) {
                            expiryJob = null
                        }
                    }
                }
                refreshHardwareActive()
                if (isRecentHardware(clockMs())) {
                    scheduleHardwareExpiry()
                }
            }
        }
    }

    private fun cancelHardwareExpiry() {
        synchronized(expiryJobLock) {
            expiryJob?.cancel()
            expiryJob = null
        }
    }

    /** Called by MainActivity's Window.Callback.dispatchKeyEvent. Returns true when consumed. */
    fun onKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val device = event.device
        val isGamepadKey = isGamepadKeyEvent(keyCode, event.source, device?.sources ?: 0)
        val physicalGamepadId = if (isGamepadKey && event.deviceId > 0 && device?.isVirtual != true) {
            event.deviceId
        } else {
            null
        }
        return handleKeyEvent(
            keyCode = keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            shift = event.isShiftPressed,
            ctrl = event.isCtrlPressed,
            alt = event.isAltPressed,
            isGamepad = isGamepadKey,
            gamepadDeviceId = physicalGamepadId,
        )
    }

    /**
     * Global keyboard shortcut fallback invoked by `MainActivity` when [onKeyEvent] did not consume
     * the event (for example on `LoginScreen`, non-World tabs, overlays, or unfocused 3D viewport).
     * Never fires while key rebind capture is active or when a bare key is typed inside a text field.
     */
    fun tryConsumeGlobalAction(
        event: KeyEvent,
        targetAction: WorldAction,
        onTriggered: () -> Unit,
    ): Boolean {
        val keyCode = event.keyCode
        if (isGamepadKeyEvent(keyCode, event.source, event.device?.sources ?: 0)) return false
        return dispatchGlobalActionDirect(
            keyCode = keyCode,
            down = event.action == KeyEvent.ACTION_DOWN,
            repeatCount = event.repeatCount,
            shift = event.isShiftPressed,
            ctrl = event.isCtrlPressed,
            alt = event.isAltPressed,
            targetAction = targetAction,
            onTriggered = onTriggered,
        )
    }

    /** Pure-Kotlin global shortcut helper shared with JVM unit tests. */
    fun dispatchGlobalActionDirect(
        keyCode: Int,
        down: Boolean,
        repeatCount: Int = 0,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        targetAction: WorldAction,
        onTriggered: () -> Unit,
    ): Boolean {
        if (captureListener != null) return false
        val cfg = _config.value
        if (!cfg.keyboardEnabled) return false
        // Avoid hijacking unmodified typing inside text fields if the user rebounds a global action to a bare key.
        if (_textInputFocused && !alt && !ctrl) return false
        val matched = resolveKeyboardBinding(cfg, keyCode, shift, ctrl, alt)?.first
        if (matched != targetAction) return false
        if (down && repeatCount == 0) {
            onTriggered()
        }
        return true
    }

    /**
     * Checks active Second Life gesture hotkeys (`F2`..`F12` + modifiers) when [onKeyEvent] did not
     * consume the key event for a [WorldAction] binding.
     *
     * Only triggers on non-repeat `ACTION_DOWN` while the 3D world is active, the viewport is
     * focused, keyboard input is enabled, and no text input, modal overlay, or key-rebind capture
     * is active. Matching `ACTION_UP` events are consumed cleanly so they do not leak.
     */
    fun tryConsumeGestureHotkey(
        event: KeyEvent,
        activeGestures: List<ActiveGesture>,
        onTriggered: (ActiveGesture) -> Unit,
    ): Boolean {
        val keyCode = event.keyCode
        if (isGamepadKeyEvent(keyCode, event.source, event.device?.sources ?: 0)) return false
        return dispatchGestureHotkeyDirect(
            keyCode = keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            shift = event.isShiftPressed,
            ctrl = event.isCtrlPressed,
            alt = event.isAltPressed,
            activeGestures = activeGestures,
            onTriggered = onTriggered,
        )
    }

    /** Pure-Kotlin active gesture hotkey dispatcher shared with JVM unit tests. */
    fun dispatchGestureHotkeyDirect(
        keyCode: Int,
        action: Int,
        repeatCount: Int = 0,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        activeGestures: List<ActiveGesture>,
        onTriggered: (ActiveGesture) -> Unit,
    ): Boolean {
        if (captureListener != null) return false
        if (!canControlWorld()) return false
        val cfg = _config.value
        if (!cfg.keyboardEnabled) return false
        // Existing WorldAction bindings always take priority over gesture hotkeys.
        if (resolveKeyboardBinding(cfg, keyCode, shift, ctrl, alt, allowShiftFallback = true) != null) {
            return false
        }
        val matched = GestureEngine.matchHotkey(
            androidKeyCode = keyCode,
            shift = shift,
            ctrl = ctrl,
            alt = alt,
            activeGestures = activeGestures,
        )
        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (matched == null) {
                    repeatCount > 0 && keyCode in activeGestureHotkeyCodes
                } else {
                    if (repeatCount == 0) {
                        val _ = activeGestureHotkeyCodes.add(keyCode)
                        lastKeyboardHardwareMs = clockMs()
                        _activeInputModality.value = InputModality.KEYBOARD
                        refreshHardwareActive()
                        scheduleHardwareExpiry()
                        onTriggered(matched)
                    }
                    true
                }
            }

            KeyEvent.ACTION_UP -> {
                val wasTracked = activeGestureHotkeyCodes.remove(keyCode)
                if (wasTracked || matched != null) {
                    lastKeyboardHardwareMs = clockMs()
                    _activeInputModality.value = InputModality.KEYBOARD
                    refreshHardwareActive()
                    scheduleHardwareExpiry()
                    true
                } else {
                    false
                }
            }

            else -> false
        }
    }

    /** Called by MainActivity.dispatchGenericMotionEvent for analog controller axes. */
    fun onGenericMotionEvent(event: MotionEvent): Boolean = dispatchGenericMotionEventDirect(
        source = event.source,
        action = event.action,
        deviceId = event.deviceId,
        device = event.device,
        axisValue = event::getAxisValue,
    )

    /**
     * Pure-Kotlin generic motion dispatcher shared with JVM unit tests.
     *
     * Handles analog gamepad/joystick `ACTION_MOVE` globally while leaving uncaptured mouse
     * `ACTION_SCROLL` events to flow through the Android/Compose view hierarchy to docked HUD
     * panels and `WorldSurfaceView`.
     */
    fun dispatchGenericMotionEventDirect(
        source: Int,
        action: Int,
        deviceId: Int = 0,
        device: InputDevice? = null,
        axisValue: (Int) -> Float = { 0f },
        motionRangeLookup: ((axis: Int, source: Int?) -> StickAxisRange?)? = null,
    ): Boolean {
        val isJoystick = (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
            (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
        if (!isJoystick || action != MotionEvent.ACTION_MOVE) return false

        val physicalGamepadId = if (deviceId > 0 && device?.isVirtual != true) deviceId else null
        val rangeProvider: ((Int) -> StickAxisRange?)? = when {
            motionRangeLookup != null -> { axis ->
                resolveGamepadMotionRange(
                    axis = axis,
                    source = source,
                    lookupBySource = { a, s -> motionRangeLookup(a, s) },
                    lookupAnySource = { a -> motionRangeLookup(a, null) },
                )
            }

            device != null -> { axis -> resolveGamepadMotionRange(device, axis, source) }

            else -> null
        }
        if (rangeProvider != null) {
            val hasLeftTriggerRange = rangeProvider(MotionEvent.AXIS_LTRIGGER) != null ||
                rangeProvider(MotionEvent.AXIS_BRAKE) != null
            val hasRightTriggerRange = rangeProvider(MotionEvent.AXIS_RTRIGGER) != null ||
                rangeProvider(MotionEvent.AXIS_GAS) != null
            if (hasLeftTriggerRange || hasRightTriggerRange) {
                recordAnalogTriggerCapability(physicalGamepadId, hasLeftTriggerRange, hasRightTriggerRange)
            }
        }
        val rightAxes = resolveRightStickAxes(rangeProvider)
        return dispatchMotionDirect(
            rawLeftX = axisValue(MotionEvent.AXIS_X),
            rawLeftY = axisValue(MotionEvent.AXIS_Y),
            rawRightX = rightAxes?.let { axisValue(it.xAxis) } ?: 0f,
            rawRightY = rightAxes?.let { axisValue(it.yAxis) } ?: 0f,
            rawLeftTrigger = maxOf(axisValue(MotionEvent.AXIS_LTRIGGER), axisValue(MotionEvent.AXIS_BRAKE)),
            rawRightTrigger = maxOf(axisValue(MotionEvent.AXIS_RTRIGGER), axisValue(MotionEvent.AXIS_GAS)),
            hatX = axisValue(MotionEvent.AXIS_HAT_X),
            hatY = axisValue(MotionEvent.AXIS_HAT_Y),
            leftXRange = rangeProvider?.invoke(MotionEvent.AXIS_X),
            leftYRange = rangeProvider?.invoke(MotionEvent.AXIS_Y),
            rightXRange = rightAxes?.xRange,
            rightYRange = rightAxes?.yRange,
            hasRightStick = rightAxes != null,
            gamepadDeviceId = physicalGamepadId,
        )
    }

    /**
     * Pure-Kotlin helper used by `WorldSurfaceView` (uncaptured and captured-pointer scroll) and
     * JVM unit tests to convert `AXIS_VSCROLL` into a camera zoom delta in meters.
     */
    fun dispatchMouseScrollDirect(vscroll: Float): Boolean {
        if (!vscroll.isFinite() || vscroll == 0f) return false
        if (captureListener != null) return false
        if (!canControlWorld(requireViewportFocus = false)) return false
        val deltaMeters = -vscroll * MOUSE_SCROLL_ZOOM_METERS_PER_TICK
        val _ = _mouseScrollZoom.tryEmit(deltaMeters)
        return true
    }

    /** Pure-Kotlin helper used by unit tests & [onGenericMotionEvent] for analog sticks, triggers, & D-pad HAT axes. */
    fun dispatchMotionDirect(
        rawLeftX: Float = 0f,
        rawLeftY: Float = 0f,
        rawRightX: Float = 0f,
        rawRightY: Float = 0f,
        rawLeftTrigger: Float = 0f,
        rawRightTrigger: Float = 0f,
        hatX: Float = 0f,
        hatY: Float = 0f,
        leftXRange: StickAxisRange? = null,
        leftYRange: StickAxisRange? = null,
        rightXRange: StickAxisRange? = null,
        rightYRange: StickAxisRange? = null,
        hasRightStick: Boolean = true,
        gamepadDeviceId: Int? = null,
    ): Boolean {
        val canCapture = captureListener != null
        val canPreview = visualMapperActive
        val canControlWorld = canControlWorld() && _config.value.gamepadEnabled
        if (!canCapture && !canPreview && !canControlWorld) return false

        val dz = _config.value.stickDeadzone
        val leftDz = effectiveStickDeadzone(
            configuredDeadzone = dz,
            rangeX = leftXRange,
            rangeY = leftYRange,
        )
        val (lx, ly) = InputConfig.shapeStick(
            rawX = rawLeftX,
            rawY = rawLeftY,
            deadzone = leftDz,
            quadratic = false,
        )
        val (rx, ry) = if (hasRightStick) {
            val rightDz = effectiveStickDeadzone(
                configuredDeadzone = dz,
                rangeX = rightXRange,
                rangeY = rightYRange,
            )
            InputConfig.shapeStick(
                rawX = rawRightX,
                rawY = rawRightY,
                deadzone = rightDz,
                quadratic = true,
            )
        } else {
            0f to 0f
        }
        val clampedRawLeftTrigger = rawLeftTrigger.coerceAtLeast(0f)
        val clampedRawRightTrigger = rawRightTrigger.coerceAtLeast(0f)
        if (clampedRawLeftTrigger > 0f || clampedRawRightTrigger > 0f) {
            recordAnalogTriggerCapability(
                gamepadDeviceId = gamepadDeviceId,
                hasLeftAnalog = clampedRawLeftTrigger > 0f,
                hasRightAnalog = clampedRawRightTrigger > 0f,
            )
        }
        val lt = InputConfig.shapeAxis(rawLeftTrigger, dz)
        val rt = InputConfig.shapeAxis(rawRightTrigger, dz)

        if (canPreview || canCapture) {
            _gamepadLive.value = _gamepadLive.value.copy(
                leftStickX = lx,
                leftStickY = ly,
                rightStickX = rx,
                rightStickY = ry,
                leftTrigger = lt,
                rightTrigger = rt,
            )
        }

        val deviceKey = digitalPadDeviceKey(gamepadDeviceId)
        val state = gamepadState(deviceKey)
        val prevHatLeft = state.hatLeftHeld
        val prevHatRight = state.hatRightHeld
        val prevHatUp = state.hatUpHeld
        val prevHatDown = state.hatDownHeld
        val prevL2 = state.l2AxisHeld
        val prevR2 = state.r2AxisHeld

        // Convert D-Pad HAT axes & analog L2/R2 triggers cleanly into virtual gamepad button events.
        val canDispatchVirtual = canControlWorld || canCapture || canPreview
        state.hatLeftHeld = updateVirtualPadButton(state, deviceKey, state.hatLeftHeld, hatX < -0.5f, KeyEvent.KEYCODE_DPAD_LEFT, canDispatchVirtual, gamepadDeviceId)
        state.hatRightHeld = updateVirtualPadButton(state, deviceKey, state.hatRightHeld, hatX > 0.5f, KeyEvent.KEYCODE_DPAD_RIGHT, canDispatchVirtual, gamepadDeviceId)
        state.hatUpHeld = updateVirtualPadButton(state, deviceKey, state.hatUpHeld, hatY < -0.5f, KeyEvent.KEYCODE_DPAD_UP, canDispatchVirtual, gamepadDeviceId)
        state.hatDownHeld = updateVirtualPadButton(state, deviceKey, state.hatDownHeld, hatY > 0.5f, KeyEvent.KEYCODE_DPAD_DOWN, canDispatchVirtual, gamepadDeviceId)
        state.l2AxisHeld = updateVirtualPadButton(state, deviceKey, state.l2AxisHeld, if (state.l2AxisHeld) rawLeftTrigger >= 0.40f else rawLeftTrigger >= 0.55f, KeyEvent.KEYCODE_BUTTON_L2, canDispatchVirtual, gamepadDeviceId)
        state.r2AxisHeld = updateVirtualPadButton(state, deviceKey, state.r2AxisHeld, if (state.r2AxisHeld) rawRightTrigger >= 0.40f else rawRightTrigger >= 0.55f, KeyEvent.KEYCODE_BUTTON_R2, canDispatchVirtual, gamepadDeviceId)

        if (!canControlWorld) {
            return canCapture
        }

        val virtualChanged = state.hatLeftHeld != prevHatLeft ||
            state.hatRightHeld != prevHatRight ||
            state.hatUpHeld != prevHatUp ||
            state.hatDownHeld != prevHatDown ||
            state.l2AxisHeld != prevL2 ||
            state.r2AxisHeld != prevR2
        val virtualActive = state.hasVirtualActive()

        val hadAnalog = state.hasShapedAnalog()
        val hasAnalog = lx != 0f || ly != 0f ||
            rx != 0f || ry != 0f ||
            lt != 0f || rt != 0f
        val rawTriggerChanged = state.rawLeftTrigger != clampedRawLeftTrigger || state.rawRightTrigger != clampedRawRightTrigger
        state.rawLeftTrigger = clampedRawLeftTrigger
        state.rawRightTrigger = clampedRawRightTrigger

        if (!hasAnalog && !hadAnalog && !virtualActive && !virtualChanged) {
            if (rawTriggerChanged &&
                (KeyEvent.KEYCODE_BUTTON_L2 in state.digitalHeldPadButtons || KeyEvent.KEYCODE_BUTTON_R2 in state.digitalHeldPadButtons)
            ) {
                recomputeAxes()
            }
            return false
        }

        if (gamepadDeviceId != null && gamepadDeviceId > 0 && (hasAnalog || virtualActive)) {
            _activeGamepadDeviceId.value = gamepadDeviceId
        }
        applyAnalogAxesForDevice(
            deviceKey = deviceKey,
            lx = lx,
            ly = ly,
            rx = rx,
            ry = ry,
            lt = lt,
            rt = rt,
            rawLt = clampedRawLeftTrigger,
            rawRt = clampedRawRightTrigger,
        )
        return true
    }

    /** Pure-Kotlin helper used by [dispatchMotionDirect] and JVM unit tests to apply shaped analog stick/trigger axes. */
    fun applyAnalogAxes(
        lx: Float,
        ly: Float,
        rx: Float = 0f,
        ry: Float = 0f,
        lt: Float = 0f,
        rt: Float = 0f,
    ) {
        applyAnalogAxesForDevice(
            deviceKey = FALLBACK_GAMEPAD_DEVICE_KEY,
            lx = lx,
            ly = ly,
            rx = rx,
            ry = ry,
            lt = lt,
            rt = rt,
            rawLt = lt.coerceAtLeast(0f),
            rawRt = rt.coerceAtLeast(0f),
        )
    }

    private fun applyAnalogAxesForDevice(
        deviceKey: Int,
        lx: Float,
        ly: Float,
        rx: Float,
        ry: Float,
        lt: Float,
        rt: Float,
        rawLt: Float,
        rawRt: Float,
    ) {
        val state = gamepadState(deviceKey)
        state.leftStickX = lx
        state.leftStickY = ly
        state.rightStickX = rx
        state.rightStickY = ry
        state.leftTrigger = lt
        state.rightTrigger = rt
        state.rawLeftTrigger = rawLt
        state.rawRightTrigger = rawRt
        lastGamepadHardwareMs = clockMs()
        _activeInputModality.value = InputModality.GAMEPAD
        recomputeAxes()
        scheduleHardwareExpiry()
    }

    private fun digitalPadDeviceKey(gamepadDeviceId: Int?): Int = gamepadDeviceId?.takeIf { it > 0 } ?: FALLBACK_GAMEPAD_DEVICE_KEY

    private fun gamepadState(deviceKey: Int): PerDeviceGamepadState = gamepadStates.getOrPut(deviceKey) { PerDeviceGamepadState() }

    private fun recordAnalogTriggerCapability(
        gamepadDeviceId: Int?,
        hasLeftAnalog: Boolean,
        hasRightAnalog: Boolean,
    ) {
        val capability = analogTriggerCapabilities.getOrPut(digitalPadDeviceKey(gamepadDeviceId)) { AnalogTriggerCapability() }
        if (hasLeftAnalog) capability.hasLeftAnalog = true
        if (hasRightAnalog) capability.hasRightAnalog = true
    }

    private fun updateVirtualPadButton(
        state: PerDeviceGamepadState,
        deviceKey: Int,
        wasHeld: Boolean,
        nowHeld: Boolean,
        buttonCode: Int,
        dispatch: Boolean,
        gamepadDeviceId: Int?,
    ): Boolean {
        // Once this controller emits digital KeyEvents for this button code, suppress virtual dispatch
        // and synchronize release state so lingering analog values never trigger phantom repeats.
        if (buttonCode in state.digitalHeldPadButtons || digitalPadButtonsSeen[deviceKey]?.contains(buttonCode) == true) {
            val _ = state.virtualHeldPadButtons.remove(buttonCode)
            return false
        }
        if (!dispatch || wasHeld == nowHeld) return wasHeld
        if (nowHeld) {
            val _ = state.virtualHeldPadButtons.add(buttonCode)
        } else {
            val _ = state.virtualHeldPadButtons.remove(buttonCode)
        }
        val _ = handleKeyEvent(
            keyCode = buttonCode,
            action = if (nowHeld) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
            repeatCount = 0,
            shift = false,
            ctrl = false,
            alt = false,
            isGamepad = true,
            fromVirtualHatOrTrigger = true,
            gamepadDeviceId = gamepadDeviceId,
        )
        return nowHeld
    }

    /** Pure-Kotlin helper used by unit tests & programmatic input; shares exact logic with [onKeyEvent]. */
    fun dispatchKeyDirect(
        keyCode: Int,
        down: Boolean,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        isGamepad: Boolean = false,
        gamepadDeviceId: Int? = null,
        repeatCount: Int = 0,
    ): Boolean = handleKeyEvent(
        keyCode = keyCode,
        action = if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP,
        repeatCount = repeatCount,
        shift = shift,
        ctrl = ctrl,
        alt = alt,
        isGamepad = isGamepad || isGamepadButtonCode(keyCode),
        gamepadDeviceId = gamepadDeviceId,
    )

    private fun updateLiveButtonState(
        keyCode: Int,
        action: Int,
        fromVirtualHatOrTrigger: Boolean,
        gamepadDeviceId: Int?,
        canTrackHeldButton: Boolean,
    ) {
        if (!fromVirtualHatOrTrigger) {
            val deviceKey = digitalPadDeviceKey(gamepadDeviceId)
            val _ = digitalPadButtonsSeen.getOrPut(deviceKey) { HashSet() }.add(keyCode)
            if (action == KeyEvent.ACTION_DOWN) {
                if (canTrackHeldButton) {
                    val _ = gamepadState(deviceKey).digitalHeldPadButtons.add(keyCode)
                }
            } else if (action == KeyEvent.ACTION_UP) {
                val state = gamepadStates[deviceKey]
                if (state != null) {
                    val _ = state.digitalHeldPadButtons.remove(keyCode)
                    val _ = state.virtualHeldPadButtons.remove(keyCode)
                    state.syncVirtualAxisReleased(keyCode)
                }
            }
        }
        if (visualMapperActive || captureListener != null) {
            val cur = _gamepadLive.value
            val updated = when (action) {
                KeyEvent.ACTION_DOWN -> cur.pressedButtons + keyCode
                KeyEvent.ACTION_UP -> cur.pressedButtons - keyCode
                else -> cur.pressedButtons
            }
            _gamepadLive.value = cur.copy(
                pressedButtons = updated,
                lastButtonCode = if (action == KeyEvent.ACTION_DOWN) keyCode else cur.lastButtonCode,
            )
        }
    }

    private fun handleKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
        isGamepad: Boolean,
        fromVirtualHatOrTrigger: Boolean = false,
        gamepadDeviceId: Int? = null,
    ): Boolean {
        val gamepadDeviceKey = if (isGamepad) digitalPadDeviceKey(gamepadDeviceId) else FALLBACK_GAMEPAD_DEVICE_KEY
        if (isGamepad) {
            if (gamepadDeviceId != null && gamepadDeviceId > 0) {
                _activeGamepadDeviceId.value = gamepadDeviceId
            }
            val canTrackHeldButton = captureListener == null && canControlWorld() && _config.value.gamepadEnabled
            updateLiveButtonState(keyCode, action, fromVirtualHatOrTrigger, gamepadDeviceId, canTrackHeldButton)
            // If an analog/HAT virtual press already fired for this button, adopt it into digital
            // ownership on the matching hardware ACTION_DOWN without double-firing actions or capture.
            val state = gamepadStates[gamepadDeviceKey]
            if (!fromVirtualHatOrTrigger && action == KeyEvent.ACTION_DOWN && state?.virtualHeldPadButtons?.remove(keyCode) == true) {
                state.syncVirtualAxisReleased(keyCode)
                val consumed = captureListener != null || (canControlWorld() && _config.value.gamepadEnabled)
                if (consumed && captureListener == null) {
                    lastGamepadHardwareMs = clockMs()
                    _activeInputModality.value = InputModality.GAMEPAD
                }
                return consumed
            }
        }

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
            if (!isGamepad && captureGamepadOnly) {
                // Gamepad-slot capture only binds controller buttons; pass keyboard/Switch Access
                // navigation and activation keys through to Compose.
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

        // In the visual controller mapper (when not in 3D world), observe live highlights without eating Compose navigation.
        if (!canControlWorld()) return false

        val cfg = _config.value
        if (isGamepad && !cfg.gamepadEnabled) return false
        if (!isGamepad && !cfg.keyboardEnabled) return false

        // Always allow Shift+Tab to leave the 3D viewport even if bare Tab was explicitly bound.
        if (!isGamepad && keyCode == KeyEvent.KEYCODE_TAB && shift && !ctrl && !alt) return false

        // Always bypass keypad escape keys (Menu, Soft Keys, and Back) while the 3D viewport holds
        // focus so D-pad-only / flip-phone users without a Shift key can exit to HUD controls.
        if (!isGamepad && !shift && !ctrl && !alt && isViewportEscapeKeyCode(keyCode)) {
            if (action == KeyEvent.ACTION_DOWN && repeatCount == 0 && isDirectViewportFocusEscapeKeyCode(keyCode)) {
                clearHeld()
                val _ = _viewportFocusEscapeRequests.tryEmit(Unit)
            }
            return false
        }

        val matchedAction: WorldAction
        val heldSource: HeldInputSource
        if (isGamepad) {
            matchedAction = resolveGamepadAction(cfg, keyCode) ?: return false
            heldSource = HeldInputSource.Gamepad(gamepadDeviceKey, keyCode)
        } else {
            val matchedKeyboard = resolveKeyboardBinding(cfg, keyCode, shift, ctrl, alt, allowShiftFallback = true)
            if (matchedKeyboard == null) {
                if (isChordModifierKey(keyCode)) {
                    return reconcileHeldKeyboardChordsForModifier(cfg, keyCode, action, shift, ctrl, alt)
                }
                // If a holdable key lifted while a chord was held under different modifiers,
                // release any held keyboard source bound to this physical key.
                if (action == KeyEvent.ACTION_UP && releaseAllHoldingKey(keyCode, shift, ctrl, alt)) {
                    return true
                }
                return false
            }
            matchedAction = matchedKeyboard.first
            heldSource = HeldInputSource.Keyboard(matchedKeyboard.second)
        }

        val nowMs = clockMs()
        if (isGamepad) {
            lastGamepadHardwareMs = nowMs
            _activeInputModality.value = InputModality.GAMEPAD
        } else {
            lastKeyboardHardwareMs = nowMs
            _activeInputModality.value = InputModality.KEYBOARD
        }
        var axesRecomputed = false
        when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (matchedAction.isHold) {
                    if (heldSource is HeldInputSource.Keyboard) {
                        removeConflictingKeyboardSourcesForKey(keyCode, matchedAction, heldSource)
                    }
                    val newlyPressed = addHeldSource(matchedAction, heldSource)
                    if (newlyPressed && repeatCount == 0) {
                        _movementPulses.tryEmit(matchedAction)
                    }
                    recomputeAxes()
                    axesRecomputed = true
                } else if (repeatCount == 0) {
                    _actions.tryEmit(matchedAction)
                }
            }

            KeyEvent.ACTION_UP -> {
                if (matchedAction.isHold) {
                    val removed = removeHeldSource(matchedAction, heldSource)
                    val releasedOthers = if (!isGamepad) releaseAllHoldingKey(keyCode, shift, ctrl, alt) else false
                    if (removed && !releasedOthers) {
                        recomputeAxes()
                        axesRecomputed = true
                    } else if (releasedOthers) {
                        axesRecomputed = true
                    }
                } else if (!isGamepad) {
                    // Release any other hold source sharing this physical key when modifiers changed
                    axesRecomputed = releaseAllHoldingKey(keyCode, shift, ctrl, alt)
                }
            }
        }
        if (!axesRecomputed) {
            refreshHardwareActive()
        }
        scheduleHardwareExpiry()
        return true
    }

    fun clearHeld() {
        heldSources.clear()
        activeGestureHotkeyCodes.clear()
        digitalPadButtonsSeen.clear()
        gamepadStates.clear()
        recomputeAxes()
    }

    private fun isActionHeld(action: WorldAction): Boolean = heldSources[action]?.isNotEmpty() == true

    private fun addHeldSource(action: WorldAction, source: HeldInputSource): Boolean {
        val sources = heldSources.getOrPut(action) { HashSet() }
        val wasEmpty = sources.isEmpty()
        sources.add(source)
        return wasEmpty
    }

    private fun removeHeldSource(action: WorldAction, source: HeldInputSource): Boolean {
        val sources = heldSources[action] ?: return false
        val removed = sources.remove(source)
        if (sources.isEmpty()) {
            heldSources.remove(action)
        }
        return removed
    }

    private fun removeConflictingKeyboardSourcesForKey(
        keyCode: Int,
        keepAction: WorldAction,
        keepSource: HeldInputSource.Keyboard,
    ) {
        val iterator = heldSources.entries.iterator()
        while (iterator.hasNext()) {
            val (heldAction, sources) = iterator.next()
            val removed = sources.removeAll { source ->
                source is HeldInputSource.Keyboard &&
                    source.chord.keyCode == keyCode &&
                    (heldAction != keepAction || source != keepSource)
            }
            if (removed && sources.isEmpty()) {
                iterator.remove()
            }
        }
    }

    private fun reconcileHeldKeyboardChordsForModifier(
        cfg: InputConfig,
        keyCode: Int,
        action: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
    ): Boolean {
        if (!isChordModifierKey(keyCode)) return false
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false

        val heldKeyboardEntries = ArrayList<Pair<WorldAction, HeldInputSource.Keyboard>>()
        for ((heldAction, sources) in heldSources) {
            for (source in sources) {
                if (source is HeldInputSource.Keyboard) {
                    heldKeyboardEntries += heldAction to source
                }
            }
        }
        if (heldKeyboardEntries.isEmpty()) return false

        val isShiftKey = keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT
        val isCtrlKey = keyCode == KeyEvent.KEYCODE_CTRL_LEFT || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT
        val isAltKey = keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT

        val effectiveShift = if (action == KeyEvent.ACTION_DOWN) shift || isShiftKey else shift
        val effectiveCtrl = if (action == KeyEvent.ACTION_DOWN) ctrl || isCtrlKey else ctrl
        val effectiveAlt = if (action == KeyEvent.ACTION_DOWN) alt || isAltKey else alt

        val releasedShift = action == KeyEvent.ACTION_UP && isShiftKey && !effectiveShift
        val releasedCtrl = action == KeyEvent.ACTION_UP && isCtrlKey && !effectiveCtrl
        val releasedAlt = action == KeyEvent.ACTION_UP && isAltKey && !effectiveAlt

        var changed = false
        for ((currentAction, currentSource) in heldKeyboardEntries) {
            val currentChord = currentSource.chord
            val replacement = resolveKeyboardBinding(
                cfg = cfg,
                keyCode = currentChord.keyCode,
                shift = effectiveShift,
                ctrl = effectiveCtrl,
                alt = effectiveAlt,
                allowShiftFallback = true,
            )?.takeIf { it.first.isHold }

            if (replacement != null) {
                val nextAction = replacement.first
                val nextSource = HeldInputSource.Keyboard(replacement.second)
                if (nextAction != currentAction || nextSource != currentSource) {
                    val _ = removeHeldSource(currentAction, currentSource)
                    val _ = addHeldSource(nextAction, nextSource)
                    changed = true
                }
            } else if (
                (releasedShift && currentChord.shift) ||
                (releasedCtrl && currentChord.ctrl) ||
                (releasedAlt && currentChord.alt)
            ) {
                if (removeHeldSource(currentAction, currentSource)) {
                    changed = true
                }
            }
        }

        if (!changed) return false
        lastKeyboardHardwareMs = clockMs()
        _activeInputModality.value = InputModality.KEYBOARD
        recomputeAxes()
        scheduleHardwareExpiry()
        return true
    }

    private fun releaseAllHoldingKey(
        keyCode: Int,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
    ): Boolean {
        val releasedShift = (keyCode == KeyEvent.KEYCODE_SHIFT_LEFT || keyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) && !shift
        val releasedCtrl = (keyCode == KeyEvent.KEYCODE_CTRL_LEFT || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT) && !ctrl
        val releasedAlt = (keyCode == KeyEvent.KEYCODE_ALT_LEFT || keyCode == KeyEvent.KEYCODE_ALT_RIGHT) && !alt
        var changed = false
        val iterator = heldSources.entries.iterator()
        while (iterator.hasNext()) {
            val (_, sources) = iterator.next()
            val removed = sources.removeAll { source ->
                source is HeldInputSource.Keyboard && (
                    source.chord.keyCode == keyCode ||
                        (releasedShift && source.chord.shift) ||
                        (releasedCtrl && source.chord.ctrl) ||
                        (releasedAlt && source.chord.alt)
                    )
            }
            if (removed) {
                changed = true
                if (sources.isEmpty()) {
                    iterator.remove()
                }
            }
        }
        if (changed) recomputeAxes()
        return changed
    }

    private fun resolveKeyboardBinding(
        cfg: InputConfig,
        keyCode: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
        allowShiftFallback: Boolean = false,
    ): Pair<WorldAction, KeyChord>? {
        // Prefer exact chord match with modifiers first (so Shift+A matches STRAFE_LEFT before A matches TURN_LEFT).
        for ((action, chords) in cfg.keyBindings) {
            val matched = chords.firstOrNull { it.matches(keyCode, shift, ctrl, alt) }
            if (matched != null) return action to matched
        }
        // While Shift is held (e.g. for Shift+A/D strafing), allow unmodified holdable movement keys
        // (W/S/Up/Down/E/C/PgUp/PgDn) to fall back to their base movement action so users can strafe diagonally
        // or ascend/descend while strafing. Never fall back when Ctrl or Alt is also pressed.
        if (allowShiftFallback && shift && !ctrl && !alt) {
            for ((action, chords) in cfg.keyBindings) {
                if (action.category != ActionCategory.MOVEMENT || !action.isHold) continue
                val matched = chords.firstOrNull { it.matches(keyCode, isShift = false, isCtrl = false, isAlt = false) }
                if (matched != null) return action to matched
            }
        }
        return null
    }

    private fun resolveGamepadAction(cfg: InputConfig, keyCode: Int): WorldAction? = cfg.gamepadBindings.entries.firstOrNull { it.value == keyCode }?.key

    private fun recomputeAxes() {
        val cfg = _config.value
        val aggregated = aggregateGamepadStates(gamepadStates.values)
        val fwd = -aggregated.leftStickY +
            (if (isActionHeld(WorldAction.MOVE_FORWARD)) 1f else 0f) -
            (if (isActionHeld(WorldAction.MOVE_BACKWARD)) 1f else 0f)
        var strafe = if (cfg.leftStickMode == LeftStickMode.SL_STRAFE) -aggregated.leftStickX else 0f
        var up = 0f
        var turn = if (cfg.leftStickMode == LeftStickMode.SL_TURN) -aggregated.leftStickX else 0f
        val lookXSign = if (cfg.invertLookX) -1f else 1f
        val lookYSign = if (cfg.invertLookY) -1f else 1f
        var lookYaw = aggregated.rightStickX * lookXSign * cfg.lookSensitivity
        var lookPitch = -aggregated.rightStickY * lookYSign * cfg.lookSensitivity

        val l2Action = cfg.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_L2)
        val r2Action = cfg.actionForGamepadButton(KeyEvent.KEYCODE_BUTTON_R2)
        val suppressRightTrigger = r2Action == WorldAction.ZOOM_IN
        val leftTriggerZoom = analogTriggerZoomDelta(l2Action, aggregated.leftTrigger)
        val rightTriggerZoom = analogTriggerZoomDelta(r2Action, aggregated.rightTrigger)
        var zoom = leftTriggerZoom + rightTriggerZoom
        var zoomWithoutRightTrigger = leftTriggerZoom + if (suppressRightTrigger) 0f else rightTriggerZoom

        if (isActionHeld(WorldAction.STRAFE_LEFT)) strafe += 1f
        if (isActionHeld(WorldAction.STRAFE_RIGHT)) strafe -= 1f
        if (isActionHeld(WorldAction.TURN_LEFT)) turn += 1f
        if (isActionHeld(WorldAction.TURN_RIGHT)) turn -= 1f
        if (isActionHeld(WorldAction.JUMP_FLY_UP)) up += 1f
        if (isActionHeld(WorldAction.CROUCH_FLY_DOWN)) up -= 1f
        if (isActionHeld(WorldAction.ORBIT_LEFT)) lookYaw -= 1f * lookXSign * cfg.lookSensitivity
        if (isActionHeld(WorldAction.ORBIT_RIGHT)) lookYaw += 1f * lookXSign * cfg.lookSensitivity
        if (isActionHeld(WorldAction.ORBIT_UP)) lookPitch += 1f * lookYSign * cfg.lookSensitivity
        if (isActionHeld(WorldAction.ORBIT_DOWN)) lookPitch -= 1f * lookYSign * cfg.lookSensitivity
        if (hasDigitalZoomFallback(WorldAction.ZOOM_IN, l2Action, r2Action, suppressR2 = false)) zoom += 1f
        if (hasDigitalZoomFallback(WorldAction.ZOOM_IN, l2Action, r2Action, suppressR2 = suppressRightTrigger)) zoomWithoutRightTrigger += 1f
        if (hasDigitalZoomFallback(WorldAction.ZOOM_OUT, l2Action, r2Action, suppressR2 = false)) zoom -= 1f
        if (hasDigitalZoomFallback(WorldAction.ZOOM_OUT, l2Action, r2Action, suppressR2 = suppressRightTrigger)) zoomWithoutRightTrigger -= 1f

        val primaryFire = isActionHeld(WorldAction.PRIMARY_FIRE)
        val rightTriggerPressed = cfg.gamepadEnabled &&
            r2Action == WorldAction.ZOOM_IN &&
            (aggregated.anyR2AxisHeld || aggregated.anyDigitalR2Held || aggregated.rightTrigger >= 0.55f)
        synchronized(hardwareActiveLock) {
            val isHardwareActive = computeHardwareActive()
            _hardwareActive.value = isHardwareActive
            _axes.value = InputAxesState(
                moveForward = fwd.coerceIn(-1f, 1f),
                moveStrafe = strafe.coerceIn(-1f, 1f),
                moveUp = up.coerceIn(-1f, 1f),
                turnYaw = turn.coerceIn(-1f, 1f),
                lookYaw = lookYaw.coerceIn(-3f, 3f),
                lookPitch = lookPitch.coerceIn(-3f, 3f),
                zoomDelta = zoom.coerceIn(-1f, 1f),
                zoomDeltaWithoutRightTrigger = zoomWithoutRightTrigger.coerceIn(-1f, 1f),
                primaryFire = primaryFire,
                rightTriggerPressed = rightTriggerPressed,
                hardwareActive = isHardwareActive,
            )
        }
    }

    private fun analogTriggerZoomDelta(action: WorldAction?, trigger: Float): Float = when (action) {
        WorldAction.ZOOM_IN -> trigger
        WorldAction.ZOOM_OUT -> -trigger
        else -> 0f
    }

    private fun hasDigitalZoomFallback(action: WorldAction, l2Action: WorldAction?, r2Action: WorldAction?, suppressR2: Boolean): Boolean = heldSources[action]?.any { source ->
        when (source) {
            is HeldInputSource.Gamepad -> when (source.buttonCode) {
                KeyEvent.KEYCODE_BUTTON_L2 ->
                    l2Action != action || isDigitalTriggerFallbackAllowed(source.deviceKey, isRightTrigger = false)

                KeyEvent.KEYCODE_BUTTON_R2 ->
                    !suppressR2 && (r2Action != action || isDigitalTriggerFallbackAllowed(source.deviceKey, isRightTrigger = true))

                else -> true
            }

            else -> true
        }
    } == true

    private fun isDigitalTriggerFallbackAllowed(deviceKey: Int, isRightTrigger: Boolean): Boolean {
        val state = gamepadStates[deviceKey] ?: return false
        val capability = analogTriggerCapabilities[deviceKey]
        return if (isRightTrigger) {
            KeyEvent.KEYCODE_BUTTON_R2 in state.digitalHeldPadButtons &&
                state.rawRightTrigger <= 0f &&
                capability?.hasRightAnalog != true
        } else {
            KeyEvent.KEYCODE_BUTTON_L2 in state.digitalHeldPadButtons &&
                state.rawLeftTrigger <= 0f &&
                capability?.hasLeftAnalog != true
        }
    }

    fun isGamepadKeyEvent(keyCode: Int, eventSource: Int, deviceSources: Int): Boolean = isGamepadButtonCode(keyCode) ||
        isGamepadSource(eventSource) ||
        ((isDpadKeyCode(keyCode) || isDpadSource(eventSource)) && isGamepadSource(deviceSources))

    private fun isGamepadSource(source: Int): Boolean = (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
        (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    private fun isDpadSource(source: Int): Boolean = (source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD

    private fun isDpadKeyCode(code: Int): Boolean = code == KeyEvent.KEYCODE_DPAD_UP ||
        code == KeyEvent.KEYCODE_DPAD_DOWN ||
        code == KeyEvent.KEYCODE_DPAD_LEFT ||
        code == KeyEvent.KEYCODE_DPAD_RIGHT ||
        code == KeyEvent.KEYCODE_DPAD_CENTER

    private fun isGamepadButtonCode(code: Int): Boolean = code in KeyEvent.KEYCODE_BUTTON_A..KeyEvent.KEYCODE_BUTTON_MODE

    private fun isDialogActivationKey(code: Int): Boolean = code in setOf(
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_SPACE,
    )

    private fun isChordModifierKey(code: Int): Boolean = code == KeyEvent.KEYCODE_SHIFT_LEFT ||
        code == KeyEvent.KEYCODE_SHIFT_RIGHT ||
        code == KeyEvent.KEYCODE_CTRL_LEFT ||
        code == KeyEvent.KEYCODE_CTRL_RIGHT ||
        code == KeyEvent.KEYCODE_ALT_LEFT ||
        code == KeyEvent.KEYCODE_ALT_RIGHT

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
