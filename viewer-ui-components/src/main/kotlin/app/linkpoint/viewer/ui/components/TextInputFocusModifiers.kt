package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import app.linkpoint.viewer.input.TextInputFocusController

/**
 * Tracks focus on a Compose text input and updates [TextInputFocusController.textInputFocused] so
 * typing never triggers 3D movement keys (WASD / Space / E / C), while guaranteeing cleanup via
 * [Modifier.Node.onDetach] if the field leaves composition while focused and guarding multi-field
 * focus handoffs with a reference counter.
 */
fun Modifier.worldTextInputFocus(worldInput: TextInputFocusController): Modifier = this then WorldTextInputFocusElement(worldInput = worldInput)

/**
 * Automatically tracks focus on a Compose text input against [LocalWorldInputController] and
 * [app.linkpoint.viewer.ui.LocalSoftKeyRegistry] so soft-key interception and 3D movement keys
 * are blocked whenever the field holds focus.
 */
@Composable
fun Modifier.autoWorldTextInputFocus(): Modifier {
    val worldInput = LocalWorldInputController.current
    val softKeyHost = app.linkpoint.viewer.ui.LocalSoftKeyRegistry.current
    var resolved = this
    if (worldInput != null) {
        resolved = resolved.worldTextInputFocus(worldInput)
    }
    if (softKeyHost != null) {
        resolved = resolved then SoftKeyTextInputFocusElement(softKeyHost = softKeyHost)
    }
    return resolved
}

private data class SoftKeyTextInputFocusElement(
    val softKeyHost: app.linkpoint.viewer.ui.SoftKeyHost,
) : ModifierNodeElement<SoftKeyTextInputFocusNode>() {

    override fun create(): SoftKeyTextInputFocusNode = SoftKeyTextInputFocusNode(softKeyHost = softKeyHost)

    override fun update(node: SoftKeyTextInputFocusNode) {
        node.update(softKeyHost = softKeyHost)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "softKeyTextInputFocus"
        properties["softKeyHost"] = softKeyHost
    }
}

private class SoftKeyTextInputFocusNode(
    private var softKeyHost: app.linkpoint.viewer.ui.SoftKeyHost,
) : Modifier.Node(),
    FocusEventModifierNode {

    private var focused: Boolean = false

    fun update(softKeyHost: app.linkpoint.viewer.ui.SoftKeyHost) {
        if (this.softKeyHost !== softKeyHost) {
            if (focused) {
                this.softKeyHost.releaseTextInputFocus()
                softKeyHost.acquireTextInputFocus()
            }
            this.softKeyHost = softKeyHost
        }
    }

    override fun onFocusEvent(focusState: FocusState) {
        // hasFocus (not isFocused): this modifier may sit on a container whose
        // descendant text field holds the actual focus target.
        val nextFocused = focusState.hasFocus
        if (nextFocused == focused) return
        focused = nextFocused
        if (nextFocused) {
            softKeyHost.acquireTextInputFocus()
        } else {
            softKeyHost.releaseTextInputFocus()
        }
    }

    override fun onDetach() {
        if (!focused) return
        focused = false
        softKeyHost.releaseTextInputFocus()
    }
}

private data class WorldTextInputFocusElement(
    val worldInput: TextInputFocusController,
) : ModifierNodeElement<WorldTextInputFocusNode>() {

    override fun create(): WorldTextInputFocusNode = WorldTextInputFocusNode(worldInput = worldInput)

    override fun update(node: WorldTextInputFocusNode) {
        node.update(worldInput = worldInput)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "worldTextInputFocus"
        properties["worldInput"] = worldInput
    }
}

private class WorldTextInputFocusNode(
    private var worldInput: TextInputFocusController,
) : Modifier.Node(),
    FocusEventModifierNode {

    private var handle: WorldTextInputFocusHandle = WorldTextInputFocusHandle(worldInput)
    private var lastFocused: Boolean = false

    fun update(worldInput: TextInputFocusController) {
        if (this.worldInput !== worldInput) {
            val wasFocused = lastFocused
            handle.onDispose()
            this.worldInput = worldInput
            handle = WorldTextInputFocusHandle(worldInput)
            if (wasFocused && isAttached) {
                handle.onFocusChanged(true)
            }
        }
    }

    override fun onFocusEvent(focusState: FocusState) {
        // hasFocus (not isFocused): this modifier may sit on a container whose
        // descendant text field holds the actual focus target.
        lastFocused = focusState.hasFocus
        handle.onFocusChanged(focusState.hasFocus)
    }

    override fun onDetach() {
        lastFocused = false
        handle.onDispose()
    }
}
