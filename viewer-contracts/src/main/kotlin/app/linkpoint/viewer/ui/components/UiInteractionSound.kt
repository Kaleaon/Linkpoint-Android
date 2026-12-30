package app.linkpoint.viewer.ui.components

/**
 * Semantic UI interaction and layout transition audio cues dispatched via `LocalUiAudioFeedback`.
 *
 * Mirrors `HapticEffect` for shared controls, layout shells, and in-world tool drawers,
 * synthesized procedurally in `LocalUiSounds` without bundled assets.
 */
enum class UiInteractionSound {
    /** Standard button, action chip, or primary control tap. */
    BUTTON_TAP,

    /** Switch, checkbox, or mute control transitioned to ON / active. */
    TOGGLE_ON,

    /** Switch, checkbox, or mute control transitioned to OFF / inactive. */
    TOGGLE_OFF,

    /** Radio option, filter chip, or stateful HUD chip selected. */
    SELECTION_TICK,

    /** Discrete detent tick while scrubbing a stepped or continuous slider. */
    SLIDER_DETENT,

    /** Top-level tab or destination switch across any of the 21 layout shells. */
    TAB_SWITCH,

    /** In-world tool drawer opened or switched. */
    DRAWER_OPEN,

    /** In-world tool drawer dismissed. */
    DRAWER_CLOSE,

    /** Active layout pack changed in Appearance Studio or Quick Presets. */
    LAYOUT_SWITCH,
}
