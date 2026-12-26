package app.linkpoint.viewer.ui.components

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState

internal fun buildThemedButtonStateSemantics(
    checked: Boolean? = null,
    selected: Boolean? = null,
    stateDescription: String? = null,
    semanticsRole: Role? = null,
): (SemanticsPropertyReceiver.() -> Unit)? {
    require(checked == null || selected == null) {
        "ThemedButton cannot specify both checked and selected state semantics."
    }
    if (checked == null && selected == null && stateDescription == null && semanticsRole == null) {
        return null
    }
    return {
        if (checked != null) {
            toggleableState = ToggleableState(checked)
        }
        if (selected != null) {
            this.selected = selected
        }
        if (semanticsRole != null) {
            role = semanticsRole
        }
        if (stateDescription != null) {
            this.stateDescription = stateDescription
        }
    }
}
