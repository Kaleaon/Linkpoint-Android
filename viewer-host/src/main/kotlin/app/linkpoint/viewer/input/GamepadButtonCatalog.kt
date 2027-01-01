package app.linkpoint.viewer.input

import android.view.KeyEvent
import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey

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
