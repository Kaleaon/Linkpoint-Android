package app.linkpoint.viewer.input

import android.view.KeyEvent
import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

enum class ActionCategory(val label: String, @param:StringRes val labelRes: Int) {
    MOVEMENT("Movement", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_MOVEMENT)),
    CAMERA("Camera", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_CAMERA)),
    INTERACTION("Interaction", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_INTERACTION)),
    INTERFACE("Interface", labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_CATEGORY_INTERFACE)),
}

/** Every bindable 3D world action in Linkpoint. */
enum class WorldAction(
    val label: String,
    val category: ActionCategory,
    val isHold: Boolean = false,
    @param:StringRes val labelRes: Int,
) {
    MOVE_FORWARD("Move Forward", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_MOVE_FORWARD)),
    MOVE_BACKWARD("Move Backward", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_MOVE_BACKWARD)),
    TURN_LEFT("Turn Left", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TURN_LEFT)),
    TURN_RIGHT("Turn Right", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TURN_RIGHT)),
    STRAFE_LEFT("Strafe Left", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_STRAFE_LEFT)),
    STRAFE_RIGHT("Strafe Right", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_STRAFE_RIGHT)),
    JUMP_FLY_UP("Jump / Fly Up", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_JUMP_FLY_UP)),
    CROUCH_FLY_DOWN("Crouch / Fly Down", ActionCategory.MOVEMENT, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_CROUCH_FLY_DOWN)),
    TOGGLE_FLY("Toggle Fly", ActionCategory.MOVEMENT, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_FLY)),
    TOGGLE_RUN("Toggle Always Run", ActionCategory.MOVEMENT, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_RUN)),

    TOGGLE_MOUSELOOK("Toggle Mouselook", ActionCategory.CAMERA, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_MOUSELOOK)),
    TOGGLE_FLYCAM("Toggle Flycam", ActionCategory.CAMERA, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_FLYCAM)),
    RESET_CAMERA("Reset Camera", ActionCategory.CAMERA, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_RESET_CAMERA)),
    ZOOM_IN("Zoom In", ActionCategory.CAMERA, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ZOOM_IN)),
    ZOOM_OUT("Zoom Out", ActionCategory.CAMERA, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ZOOM_OUT)),
    ORBIT_UP("Orbit Camera Up", ActionCategory.CAMERA, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ORBIT_UP)),
    ORBIT_DOWN("Orbit Camera Down", ActionCategory.CAMERA, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ORBIT_DOWN)),
    ORBIT_LEFT("Orbit Camera Left", ActionCategory.CAMERA, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ORBIT_LEFT)),
    ORBIT_RIGHT("Orbit Camera Right", ActionCategory.CAMERA, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_ORBIT_RIGHT)),

    INTERACT_RETICLE("Touch / Interact Target", ActionCategory.INTERACTION, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_INTERACT_RETICLE)),
    PRIMARY_FIRE("Primary Fire / Trigger", ActionCategory.INTERACTION, isHold = true, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_PRIMARY_FIRE)),
    RELEASE_CONTROLS("Release Script Controls", ActionCategory.INTERACTION, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_RELEASE_CONTROLS)),
    SIT_OR_STAND("Sit / Stand", ActionCategory.INTERACTION, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_SIT_OR_STAND)),
    SIT_ON_GROUND("Sit on Ground", ActionCategory.INTERACTION, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_SIT_ON_GROUND)),
    TOGGLE_VOICE_MUTE("Toggle Voice Mic", ActionCategory.INTERACTION, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_VOICE_MUTE)),

    FOCUS_CHAT("Focus Local Chat", ActionCategory.INTERFACE, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_FOCUS_CHAT)),
    TOGGLE_ZEN_HUD("Hide / Show HUD", ActionCategory.INTERFACE, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_ZEN_HUD)),
    OPEN_QUICK_MENU("Open Quick Menu", ActionCategory.INTERFACE, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_OPEN_QUICK_MENU)),
    OPEN_ACTION_WHEEL("Action Wheel", ActionCategory.INTERFACE, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_OPEN_ACTION_WHEEL)),
    TOGGLE_MASTER_MUTE("Mute / Unmute All Audio", ActionCategory.INTERFACE, labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_WORLD_ACTION_TOGGLE_MASTER_MUTE)),
}

/** How the gamepad Action Wheel button opens and confirms selections. */
enum class ActionWheelActivationMode(
    val label: String,
    val summary: String,
    @param:StringRes val labelRes: Int,
    @param:StringRes val summaryRes: Int,
) {
    HOLD(
        label = "Hold to Open",
        summary = "Hold the Action Wheel button, aim with Right Stick, and release to trigger",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_WHEEL_MODE_HOLD),
        summaryRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_WHEEL_MODE_HOLD_SUMMARY),
    ),
    TOGGLE(
        label = "Tap to Toggle",
        summary = "Tap to open the Action Wheel, confirm with A, or cancel with B",
        labelRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_WHEEL_MODE_TOGGLE),
        summaryRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.ENUM_ACTION_WHEEL_MODE_TOGGLE_SUMMARY),
    ),
}

/** Top-level 8-slice categories on the target-free gamepad Action Wheel. */
enum class ActionWheelCategory(
    val defaultLabel: String,
    val hasSubRing: Boolean,
) {
    GESTURES("Gestures", hasSubRing = true),
    OUTFITS("Outfits", hasSubRing = true),
    CAMERA_PRESETS("Camera", hasSubRing = true),
    LANDMARKS("Landmarks", hasSubRing = true),
    QUICK_TOOLS("Tools", hasSubRing = true),
    VOICE("Voice", hasSubRing = false),
    SIT_STAND("Sit / Stand", hasSubRing = false),
    AUDIO_MUTE("Audio", hasSubRing = false),
    ;

    companion object {
        val DEFAULT_SLOTS: List<ActionWheelCategory> = entries.toList()

        /** Normalize a saved slot list so it always contains all 8 unique categories in valid order. */
        fun normalizeSlots(raw: List<ActionWheelCategory>): List<ActionWheelCategory> {
            val distinct = raw.distinct()
            if (distinct.size == entries.size) return distinct
            val missing = entries.filterNot { it in distinct }
            return distinct + missing
        }
    }
}

/** Live UI/controller state for the target-free gamepad radial Action Wheel. */
data class ActionWheelState(
    val isOpen: Boolean = false,
    val highlightedSliceIndex: Int? = null,
    val activeCategoryIndex: Int? = null,
) {
    val isInSubRing: Boolean get() = activeCategoryIndex != null
}

/** One-shot confirmation or dismissal events emitted by [WorldInputController] for the Action Wheel. */
sealed interface ActionWheelEvent {
    data class Confirm(
        val categoryIndex: Int?,
        val sliceIndex: Int,
        val fromHoldRelease: Boolean = false,
    ) : ActionWheelEvent

    data object Dismissed : ActionWheelEvent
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
