package app.linkpoint.viewer.ui

import android.view.KeyEvent
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

/**
 * Single soft-key slot binding (label + callback) displayed in [SoftKeyBar].
 *
 * Set [legendOnly] to `true` for non-dispatchable hardware cues (such as the center D-pad
 * "Select" legend) so they render at full WCAG AA foreground contrast without intercepting
 * soft-key events.
 */
@Immutable
data class SoftKeyAction(
    val label: String,
    val enabled: Boolean = true,
    val legendOnly: Boolean = false,
    val sound: UiInteractionSound? = UiInteractionSound.BUTTON_TAP,
    val onInvoke: () -> Unit = {},
)

/**
 * Soft-key bar configuration pushed onto [SoftKeyHost] by a screen, sheet, or modal dialog.
 *
 * The top-most entry in [SoftKeyHost] owns hardware [KeyEvent.KEYCODE_SOFT_LEFT],
 * [KeyEvent.KEYCODE_SOFT_RIGHT], and [KeyEvent.KEYCODE_MENU] dispatch and drives [SoftKeyBar].
 */
@Immutable
data class SoftKeyEntry(
    val id: String,
    val left: SoftKeyAction? = null,
    val center: SoftKeyAction? = null,
    val right: SoftKeyAction? = null,
)

/**
 * LIFO registry coordinating context-aware soft-key hints and hardware soft-key dispatch
 * across primary screens, sheets, and modal dialogs.
 */
class SoftKeyHost(
    private val isInterceptBlocked: () -> Boolean = { false },
) {
    private val lock = Any()
    private val stack = ArrayDeque<SoftKeyEntry>()
    private val _activeEntry = MutableStateFlow<SoftKeyEntry?>(null)

    /** Currently active (top-of-stack) soft-key entry, or `null` when the stack is empty. */
    val activeEntry: StateFlow<SoftKeyEntry?> = _activeEntry.asStateFlow()

    /** Number of registered entries currently on the LIFO stack. */
    val depth: Int
        get() = synchronized(lock) { stack.size }

    /**
     * Pushes [entry] onto the top of the LIFO stack, or updates it in place if an entry with
     * the same [SoftKeyEntry.id] is already present so recompositions keep stack ordering intact.
     */
    fun pushOrUpdate(entry: SoftKeyEntry) {
        synchronized(lock) {
            val existingIndex = stack.indexOfFirst { it.id == entry.id }
            if (existingIndex >= 0) {
                stack[existingIndex] = entry
            } else {
                stack.addLast(entry)
            }
            _activeEntry.value = stack.lastOrNull()
        }
    }

    /** Removes the entry with [id] from the stack and restores the previous top entry. */
    fun pop(id: String) {
        synchronized(lock) {
            val existingIndex = stack.indexOfFirst { it.id == id }
            if (existingIndex >= 0) {
                stack.removeAt(existingIndex)
                _activeEntry.value = stack.lastOrNull()
            }
        }
    }

    /** Clears all registered entries. */
    fun clear() {
        synchronized(lock) {
            stack.clear()
            _activeEntry.value = null
        }
    }

    /**
     * Dispatches a hardware soft-key event (`KEYCODE_SOFT_LEFT`, `KEYCODE_SOFT_RIGHT`,
     * or `KEYCODE_MENU`) to the active top-of-stack entry.
     *
     * Returns `true` when a matching enabled action exists and handled/consumed the event.
     */
    fun dispatchKeyEvent(
        keyCode: Int,
        action: Int,
        repeatCount: Int = 0,
    ): Boolean {
        if (!isSoftKeyCode(keyCode)) return false
        if (isInterceptBlocked()) return false
        val targetAction = synchronized(lock) {
            val top = stack.lastOrNull() ?: return false
            when (keyCode) {
                KeyEvent.KEYCODE_SOFT_LEFT,
                KeyEvent.KEYCODE_MENU,
                -> top.left

                KeyEvent.KEYCODE_SOFT_RIGHT -> top.right

                else -> null
            }
        } ?: return false
        if (!targetAction.enabled || targetAction.legendOnly) return false
        return when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (repeatCount == 0) {
                    targetAction.onInvoke()
                }
                true
            }

            KeyEvent.ACTION_UP -> true

            else -> false
        }
    }

    /** Convenience overload for Compose `onPreviewKeyEvent` handlers inside Dialog/Sheet windows. */
    fun dispatchComposeKeyEvent(event: ComposeKeyEvent): Boolean {
        val native = event.nativeKeyEvent
        return dispatchKeyEvent(
            keyCode = native.keyCode,
            action = native.action,
            repeatCount = native.repeatCount,
        )
    }
}

/** CompositionLocal exposing the app-wide [SoftKeyHost] LIFO registry. */
val LocalSoftKeyRegistry = staticCompositionLocalOf<SoftKeyHost?> { null }

/** Returns true when [keyCode] is one of the hardware soft-key / menu codes handled by [SoftKeyHost]. */
internal fun isSoftKeyCode(keyCode: Int): Boolean = keyCode == KeyEvent.KEYCODE_SOFT_LEFT ||
    keyCode == KeyEvent.KEYCODE_SOFT_RIGHT ||
    keyCode == KeyEvent.KEYCODE_MENU

/**
 * Pure guard ensuring soft-key interception never steals events from active text fields,
 * IME composition, or key-rebind capture in [WorldInputController].
 */
internal fun shouldInterceptSoftKeyEvent(
    keyCode: Int,
    textInputFocused: Boolean,
    rebindCaptureActive: Boolean,
    isTextEditorFocused: Boolean,
): Boolean {
    if (!isSoftKeyCode(keyCode)) return false
    if (textInputFocused || rebindCaptureActive || isTextEditorFocused) return false
    return true
}

/**
 * Activity-level soft-key dispatch helper invoked from `MainActivity`'s `Window.Callback`.
 */
internal fun dispatchSoftKeyIfEligible(
    event: KeyEvent,
    softKeyHost: SoftKeyHost,
    worldInput: WorldInputController,
    currentFocus: View?,
): Boolean {
    val eligible = shouldInterceptSoftKeyEvent(
        keyCode = event.keyCode,
        textInputFocused = worldInput.textInputFocused,
        rebindCaptureActive = worldInput.captureListener != null,
        isTextEditorFocused = currentFocus?.onCheckIsTextEditor() == true,
    )
    if (!eligible) return false
    return softKeyHost.dispatchKeyEvent(
        keyCode = event.keyCode,
        action = event.action,
        repeatCount = event.repeatCount,
    )
}

/**
 * Registers a LIFO [SoftKeyEntry] with [LocalSoftKeyRegistry] while this composable is active
 * and [enabled] is true, automatically popping and restoring the previous entry on dispose.
 */
@Composable
fun RegisterSoftKeys(
    left: SoftKeyAction? = null,
    center: SoftKeyAction? = null,
    right: SoftKeyAction? = null,
    enabled: Boolean = true,
) {
    val registry = LocalSoftKeyRegistry.current ?: return
    val entryId = remember { UUID.randomUUID().toString() }
    val currentLeft by rememberUpdatedState(left)
    val currentCenter by rememberUpdatedState(center)
    val currentRight by rememberUpdatedState(right)
    val currentPerformUiAudio by rememberUpdatedState(rememberUiAudioPerformer())

    fun wrapAction(
        action: SoftKeyAction,
        latestProvider: () -> SoftKeyAction?,
    ): SoftKeyAction = SoftKeyAction(
        label = action.label,
        enabled = action.enabled,
        legendOnly = action.legendOnly,
        sound = action.sound,
        onInvoke = {
            val latest = latestProvider() ?: return@SoftKeyAction
            val cue = latest.sound
            if (cue != null) {
                currentPerformUiAudio(cue)
            }
            latest.onInvoke()
        },
    )

    fun buildEntry(): SoftKeyEntry = SoftKeyEntry(
        id = entryId,
        left = currentLeft?.let { action -> wrapAction(action) { currentLeft } },
        center = currentCenter?.let { action -> wrapAction(action) { currentCenter } },
        right = currentRight?.let { action -> wrapAction(action) { currentRight } },
    )

    DisposableEffect(registry, entryId, enabled) {
        if (enabled) {
            registry.pushOrUpdate(buildEntry())
        }
        onDispose {
            registry.pop(entryId)
        }
    }

    if (enabled) {
        SideEffect {
            registry.pushOrUpdate(buildEntry())
        }
    }
}

internal fun softKeySlotColor(
    action: SoftKeyAction?,
    foregroundColor: Color,
    disabledColor: Color,
): Color = when {
    action == null -> foregroundColor
    action.legendOnly -> foregroundColor
    action.enabled -> foregroundColor
    else -> disabledColor
}

/**
 * Compact, theme-aware bottom soft-key legend bar for flip phones and keypad handsets.
 *
 * Keeps vertical footprint compact (`>= 32.dp`) for 320x533dp displays while expanding cleanly
 * at 2.0x font scale and guaranteeing WCAG 2.1 AA foreground contrast across all palettes via
 * [ColorContrast.bestOnColor].
 */
@Composable
internal fun SoftKeyBar(
    modifier: Modifier = Modifier,
    registry: SoftKeyHost? = LocalSoftKeyRegistry.current,
    applySystemBarPadding: Boolean = true,
    tagPrefix: String = "soft_key",
) {
    val entryState = registry?.activeEntry?.collectAsStateWithLifecycle()
    val activeEntry = entryState?.value
    val cs = MaterialTheme.colorScheme
    val containerColor = cs.surfaceContainerHigh
    val foregroundColor = remember(containerColor, cs.onSurface, cs.onBackground) {
        ColorContrast.bestOnColor(
            container = containerColor,
            preferred = cs.onSurface,
            alternate = cs.onBackground,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    }
    val disabledColor = foregroundColor.copy(alpha = 0.5f)
    val leftLabel = activeEntry?.left?.label.orEmpty()
    val centerLabel = activeEntry?.center?.label.orEmpty()
    val rightLabel = activeEntry?.right?.label.orEmpty()

    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_bar")
            .semantics {
                stateDescription = listOf(leftLabel, centerLabel, rightLabel)
                    .filter { it.isNotBlank() }
                    .joinToString(" | ")
            },
        role = ThemedSurfaceRole.PANEL,
        shape = RectangleShape,
        containerColor = containerColor,
        contentColor = foregroundColor,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        applySurfaceTreatment = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (applySystemBarPadding) Modifier.safeBottomBarPadding() else Modifier),
        ) {
            ThemedHorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = SOFT_KEY_BAR_HEIGHT_DP.dp)
                    .padding(horizontal = densityTokens.listSpacing, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = leftLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = softKeySlotColor(activeEntry?.left, foregroundColor, disabledColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${tagPrefix}_left"),
                )
                Text(
                    text = centerLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = softKeySlotColor(activeEntry?.center, foregroundColor, disabledColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${tagPrefix}_center"),
                )
                Text(
                    text = rightLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = softKeySlotColor(activeEntry?.right, foregroundColor, disabledColor),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${tagPrefix}_right"),
                )
            }
        }
    }
}

/**
 * In-modal [SoftKeyBar] rendered inside separate [androidx.compose.ui.window.Dialog] and
 * [androidx.compose.material3.ModalBottomSheet] windows when keypad mode is active and the
 * software IME is hidden, ensuring soft-key hints stay visible above the modal scrim.
 */
@Composable
internal fun ModalSoftKeyBar(
    modifier: Modifier = Modifier,
    registry: SoftKeyHost? = LocalSoftKeyRegistry.current,
    applySystemBarPadding: Boolean = true,
) {
    val keypadActive = LocalKeypadMode.current.isKeypadActive
    val imeVisible = rememberImeVisible()
    if (keypadActive && !imeVisible) {
        SoftKeyBar(
            modifier = modifier,
            registry = registry,
            applySystemBarPadding = applySystemBarPadding,
            tagPrefix = "modal_soft_key",
        )
    }
}

internal const val SOFT_KEY_BAR_HEIGHT_DP = 32
