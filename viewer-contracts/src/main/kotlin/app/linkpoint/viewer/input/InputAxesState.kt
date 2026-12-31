package app.linkpoint.viewer.input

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
    val transientSprint: Boolean = false,
)
