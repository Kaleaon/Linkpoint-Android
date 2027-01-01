package app.linkpoint.viewer.input

import android.view.KeyEvent
import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey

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
            WorldAction.OPEN_ACTION_WHEEL to KeyEvent.KEYCODE_BUTTON_SELECT,
        ),
        leftStickMode = LeftStickMode.SL_STRAFE,
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GAMEPAD_PRESET_SL_STANDARD),
        summaryRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GAMEPAD_PRESET_SL_STANDARD_SUMMARY),
    ),
    SL_CAMERA_ORBIT(
        label = "SL Camera & Flycam",
        summary = "Left stick Move & Turn / Flycam dolly & truck, Right stick look, D-Pad Orbit, LT/RT Zoom, LB Sit/Stand, RB Mouselook, L3 Toggle Flycam, R3 Reset Camera",
        bindings = mapOf(
            WorldAction.JUMP_FLY_UP to KeyEvent.KEYCODE_BUTTON_A,
            WorldAction.CROUCH_FLY_DOWN to KeyEvent.KEYCODE_BUTTON_B,
            WorldAction.INTERACT_RETICLE to KeyEvent.KEYCODE_BUTTON_X,
            WorldAction.TOGGLE_FLY to KeyEvent.KEYCODE_BUTTON_Y,
            WorldAction.SIT_OR_STAND to KeyEvent.KEYCODE_BUTTON_L1,
            WorldAction.TOGGLE_MOUSELOOK to KeyEvent.KEYCODE_BUTTON_R1,
            WorldAction.ZOOM_OUT to KeyEvent.KEYCODE_BUTTON_L2,
            WorldAction.ZOOM_IN to KeyEvent.KEYCODE_BUTTON_R2,
            WorldAction.TOGGLE_FLYCAM to KeyEvent.KEYCODE_BUTTON_THUMBL,
            WorldAction.RESET_CAMERA to KeyEvent.KEYCODE_BUTTON_THUMBR,
            WorldAction.ORBIT_UP to KeyEvent.KEYCODE_DPAD_UP,
            WorldAction.ORBIT_DOWN to KeyEvent.KEYCODE_DPAD_DOWN,
            WorldAction.ORBIT_LEFT to KeyEvent.KEYCODE_DPAD_LEFT,
            WorldAction.ORBIT_RIGHT to KeyEvent.KEYCODE_DPAD_RIGHT,
            WorldAction.OPEN_QUICK_MENU to KeyEvent.KEYCODE_BUTTON_START,
            WorldAction.OPEN_ACTION_WHEEL to KeyEvent.KEYCODE_BUTTON_SELECT,
        ),
        leftStickMode = LeftStickMode.SL_TURN,
        labelRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GAMEPAD_PRESET_SL_CAMERA_ORBIT),
        summaryRes = ViewerHostBridge.stringRes(ViewerHostStringKey.ENUM_GAMEPAD_PRESET_SL_CAMERA_ORBIT_SUMMARY),
    ),
}
