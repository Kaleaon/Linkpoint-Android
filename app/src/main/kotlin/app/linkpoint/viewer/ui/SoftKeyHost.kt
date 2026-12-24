package app.linkpoint.viewer.ui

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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import java.util.UUID
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent

/** Convenience overload for Compose `onPreviewKeyEvent` handlers inside Dialog/Sheet windows. */
fun SoftKeyHost.dispatchComposeKeyEvent(event: ComposeKeyEvent): Boolean {
    val native = event.nativeKeyEvent
    return dispatchKeyEvent(
        keyCode = native.keyCode,
        action = native.action,
        repeatCount = native.repeatCount,
    )
}

/** CompositionLocal exposing the app-wide [SoftKeyHost] LIFO registry. */
val LocalSoftKeyRegistry = staticCompositionLocalOf<SoftKeyHost?> { null }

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

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_bar")
            .semantics {
                stateDescription = listOf(leftLabel, centerLabel, rightLabel)
                    .filter { it.isNotBlank() }
                    .joinToString(" | ")
            },
        containerColor = containerColor,
        contentColor = foregroundColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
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
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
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
