package app.linkpoint.viewer.ui.components

/**
 * Semantic tactile feedback cues used across Linkpoint's 3D viewport, HUD controls,
 * and Settings screens. All cues dispatch through Android's system [View.performHapticFeedback]
 * pipeline so no `VIBRATE` permission is required and OS-level touch-feedback accessibility
 * settings are automatically respected.
 */
enum class HapticEffect {
    /** Switch or checkbox transitioned to ON. */
    TOGGLE_ON,

    /** Switch or checkbox transitioned to OFF. */
    TOGGLE_OFF,

    /** Radio option, preset pill, or segmented tab selected. */
    SELECTION_TICK,

    /** Discrete detent tick while scrubbing a stepped or continuous slider. */
    SLIDER_STEP,

    /** Compact HUD cockpit chip or toolbar pill tap. */
    CHIP_TAP,

    /** 3D viewport raycast picked an in-world object or avatar to inspect. */
    VIEWPORT_PICK,

    /** 3D viewport Quick-Touch dispatched directly to a scripted object face. */
    VIEWPORT_QUICK_TOUCH,

    /** Worn 3D HUD prim tapped inside the viewport. */
    HUD_TAP,

    /** D-pad movement, vertical flight, or single-pointer camera zoom tap/press. */
    MOVEMENT_PRESS,

    /** Two-finger pinch-zoom gesture engaged in the 3D viewport. */
    GESTURE_START,

    /** Explicit confirmation (snapshot saved, camera/HUD reset, preset saved). */
    CONFIRM,

    /** Rejected or failed action (snapshot failed, invalid input). */
    REJECT,
}
