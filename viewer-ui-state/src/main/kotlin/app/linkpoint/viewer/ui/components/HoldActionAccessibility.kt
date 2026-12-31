package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import app.linkpoint.viewer.theme.ColorContrast

/**
 * Pure, JVM-testable accessibility and keyboard-hold helper for [ThemedHoldActionButton]
 * (WCAG 2.2 SC 2.1.1 Keyboard, SC 2.4.7 Focus Visible, SC 4.1.2 Name, Role, Value).
 */
object HoldActionAccessibility {
    val ACTIVATION_KEYS: Set<Key> = setOf(
        Key.Enter,
        Key.NumPadEnter,
        Key.Spacebar,
        Key.DirectionCenter,
    )

    fun isActivationKey(key: Key): Boolean = key in ACTIVATION_KEYS

    /**
     * Handles press-and-hold key events on a focused hold-action control.
     * - Consumes `KeyDown` for activation keys, invoking [onHoldStart] on the initial press (ignoring repeats).
     * - Consumes `KeyUp` for activation keys, invoking [onHoldEnd] when [active] is `true`.
     * - Returns `false` for non-activation keys so focus navigation (Tab, arrows, Escape) works normally.
     */
    fun handleHoldKeyEvent(
        key: Key,
        type: KeyEventType,
        active: Boolean,
        onHoldStart: () -> Unit,
        onHoldEnd: () -> Unit,
    ): Boolean {
        if (!isActivationKey(key)) return false
        return when (type) {
            KeyEventType.KeyDown -> {
                if (!active) {
                    onHoldStart()
                }
                true
            }

            KeyEventType.KeyUp -> {
                if (active) {
                    onHoldEnd()
                }
                true
            }

            else -> false
        }
    }

    /**
     * Releases any keyboard-held action immediately when the control loses focus so active states
     * never stick across focus transfers or dialog openings.
     */
    fun handleFocusChanged(
        isFocused: Boolean,
        keyboardHeld: Boolean,
        onRelease: () -> Unit,
    ) {
        if (!isFocused && keyboardHeld) {
            onRelease()
        }
    }

    /**
     * Builds programmatic button semantics (`Role.Button`, `contentDescription`, `stateDescription`,
     * and TalkBack/Switch `onClick` fallback) for [ThemedHoldActionButton].
     */
    fun buildHoldActionSemantics(
        contentDescription: String,
        stateDescription: String,
        onAccessibleActivate: () -> Unit,
        clickLabel: String = contentDescription,
    ): SemanticsPropertyReceiver.() -> Unit = {
        role = Role.Button
        this.contentDescription = contentDescription
        this.stateDescription = stateDescription
        onClick(label = clickLabel) {
            onAccessibleActivate()
            true
        }
    }

    /**
     * Resolves a WCAG 2.2 AA (`>= 3.0:1`) contrast-verified focus indicator color against the
     * surrounding [surface] (paired with a surface-colored separation halo per WCAG 2.2 G195).
     */
    fun resolveFocusIndicatorColor(
        preferredFocusColor: Color,
        surface: Color,
        chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
    ): Color = ColorContrast.ensureMinContrast(
        fg = preferredFocusColor.copy(alpha = 1f),
        bg = surface.copy(alpha = 1f),
        minRatio = chromeFloor,
    )
}
