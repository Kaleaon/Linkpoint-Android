package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import app.linkpoint.core.worlds.MoveInput

internal data class PlanetPadDescriptor(
    val glyph: String,
    val contentDescription: String,
    val tag: String,
)

/**
 * Pure, JVM-testable accessibility semantics and keyboard movement helper for [PlanetScreen]
 * (WCAG 2.2 SC 1.1.1, SC 1.4.4, SC 2.1.1, SC 2.4.7, SC 4.1.2).
 */
internal object PlanetScreenAccessibility {
    const val TURN_YAW_RATE_RAD_PER_SEC: Double = 1.8
    const val LOOK_PITCH_RATE_RAD_PER_SEC: Double = 1.2
    const val FLY_LABEL: String = "Fly"
    const val FLY_STATE_ON: String = "Flying on"
    const val FLY_STATE_OFF: String = "Flying off"

    val TURN_LEFT_PAD = PlanetPadDescriptor("⟲", "Turn left", "planet_turn_left")
    val TURN_RIGHT_PAD = PlanetPadDescriptor("⟳", "Turn right", "planet_turn_right")
    val LOOK_UP_PAD = PlanetPadDescriptor("Look ↑", "Look up", "planet_look_up")
    val LOOK_DOWN_PAD = PlanetPadDescriptor("Look ↓", "Look down", "planet_look_down")
    val STRAFE_LEFT_PAD = PlanetPadDescriptor("◀", "Strafe left", "planet_strafe_left")
    val STRAFE_RIGHT_PAD = PlanetPadDescriptor("▶", "Strafe right", "planet_strafe_right")
    val MOVE_FORWARD_PAD = PlanetPadDescriptor("▲", "Move forward", "planet_forward")
    val MOVE_BACKWARD_PAD = PlanetPadDescriptor("▼", "Move backward", "planet_back")

    val MOVEMENT_PADS: List<PlanetPadDescriptor> = listOf(
        TURN_LEFT_PAD,
        TURN_RIGHT_PAD,
        LOOK_UP_PAD,
        LOOK_DOWN_PAD,
        STRAFE_LEFT_PAD,
        STRAFE_RIGHT_PAD,
        MOVE_FORWARD_PAD,
        MOVE_BACKWARD_PAD,
    )

    private val PASSTHROUGH_KEYS: Set<Key> = setOf(
        Key.Tab,
        Key.Escape,
        Key.Enter,
        Key.NumPadEnter,
        Key.DirectionCenter,
    )

    private val MOVEMENT_KEYS: Set<Key> = setOf(
        Key.W,
        Key.S,
        Key.A,
        Key.D,
        Key.DirectionUp,
        Key.DirectionDown,
        Key.DirectionLeft,
        Key.DirectionRight,
        Key.Spacebar,
    )

    fun viewportContentDescription(planetName: String): String {
        val trimmed = planetName.trim()
        return if (trimmed.isNotEmpty()) {
            "3D planet viewport: $trimmed"
        } else {
            "3D planet viewport"
        }
    }

    fun flyStateDescription(flying: Boolean): String = if (flying) FLY_STATE_ON else FLY_STATE_OFF

    fun buildFlyToggleSemantics(flying: Boolean): SemanticsPropertyReceiver.() -> Unit = {
        role = Role.Switch
        contentDescription = FLY_LABEL
        stateDescription = flyStateDescription(flying)
        toggleableState = ToggleableState(flying)
    }

    fun releaseHeldAxes(input: MoveInput): MoveInput = input.copy(
        strafe = 0.0,
        forward = 0.0,
        yawRate = 0.0,
        pitchRate = 0.0,
        jump = false,
        descend = false,
    )

    private fun applyPressedKeys(current: MoveInput, pressedKeys: Set<Key>): MoveInput {
        val forwardPressed = Key.W in pressedKeys || Key.DirectionUp in pressedKeys
        val backwardPressed = Key.S in pressedKeys || Key.DirectionDown in pressedKeys
        val forward = when {
            forwardPressed && !backwardPressed -> 1.0
            backwardPressed && !forwardPressed -> -1.0
            else -> 0.0
        }

        val strafeLeftPressed = Key.A in pressedKeys
        val strafeRightPressed = Key.D in pressedKeys
        val strafe = when {
            strafeRightPressed && !strafeLeftPressed -> 1.0
            strafeLeftPressed && !strafeRightPressed -> -1.0
            else -> 0.0
        }

        val turnLeftPressed = Key.DirectionLeft in pressedKeys
        val turnRightPressed = Key.DirectionRight in pressedKeys
        val yawRate = when {
            turnLeftPressed && !turnRightPressed -> TURN_YAW_RATE_RAD_PER_SEC
            turnRightPressed && !turnLeftPressed -> -TURN_YAW_RATE_RAD_PER_SEC
            else -> 0.0
        }

        val jump = Key.Spacebar in pressedKeys
        return current.copy(
            strafe = strafe,
            forward = forward,
            yawRate = yawRate,
            jump = jump,
        )
    }

    /**
     * Handles hardware keyboard movement on [PlanetScreen]:
     * - Maps `W`/`A`/`S`/`D`, arrow keys, `Space`, and `F` on key down/up into [MoveInput].
     * - Passes `Tab` (including `Shift+Tab`), `Escape`, modifier chords, and focused-button
     *   activation keys (`Enter`, `NumPadEnter`, `DirectionCenter`, and `Spacebar` when
     *   [childControlFocused] is `true`) through unchanged (`false`).
     */
    fun handleKeyEvent(
        key: Key,
        type: KeyEventType,
        pressedKeys: MutableSet<Key>,
        currentInput: MoveInput,
        childControlFocused: Boolean = false,
        hasSystemModifier: Boolean = false,
        onInputUpdated: (MoveInput) -> Unit,
        onFlyToggled: (Boolean) -> Unit,
    ): Boolean {
        if (hasSystemModifier || key in PASSTHROUGH_KEYS) {
            return false
        }
        if (key == Key.Spacebar && childControlFocused && Key.Spacebar !in pressedKeys) {
            return false
        }

        if (key == Key.F) {
            return when (type) {
                KeyEventType.KeyDown -> {
                    if (Key.F !in pressedKeys) {
                        pressedKeys += Key.F
                        val nextFly = !currentInput.fly
                        onFlyToggled(nextFly)
                        onInputUpdated(
                            currentInput.copy(
                                fly = nextFly,
                                descend = if (nextFly) currentInput.descend else false,
                            ),
                        )
                    }
                    true
                }

                KeyEventType.KeyUp -> {
                    val wasPressed = Key.F in pressedKeys
                    pressedKeys -= Key.F
                    wasPressed
                }

                else -> false
            }
        }

        if (key !in MOVEMENT_KEYS) {
            return false
        }

        return when (type) {
            KeyEventType.KeyDown -> {
                pressedKeys += key
                onInputUpdated(applyPressedKeys(currentInput, pressedKeys))
                true
            }

            KeyEventType.KeyUp -> {
                if (key !in pressedKeys) {
                    false
                } else {
                    pressedKeys -= key
                    onInputUpdated(applyPressedKeys(currentInput, pressedKeys))
                    true
                }
            }

            else -> false
        }
    }
}
