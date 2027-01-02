package app.linkpoint.viewer.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.desktopSkeuomorphTactileBevelChrome
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.usesRetroBevelChrome
import app.linkpoint.viewer.ui.components.usesSkeuomorphTactileBevel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

private val DESKTOP_OVERFLOW_SCROLL_STEP = 144.dp
private val DESKTOP_OVERFLOW_WHEEL_STEP = 64.dp

fun Modifier.desktopHorizontalWheelScroll(
    scrollState: ScrollState,
): Modifier = pointerInput(scrollState) {
    coroutineScope {
        val wheelStepPx = DESKTOP_OVERFLOW_WHEEL_STEP.toPx()
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.type != PointerEventType.Scroll || scrollState.maxValue <= 0) continue
                val totalDelta = event.changes.fold(Offset.Zero) { acc, change -> acc + change.scrollDelta }
                if (totalDelta.y != 0f && abs(totalDelta.y) > abs(totalDelta.x)) {
                    event.changes.forEach { it.consume() }
                    val deltaPx = totalDelta.y * wheelStepPx
                    val _ = launch {
                        val _ = scrollState.scrollBy(deltaPx)
                    }
                }
            }
        }
    }
}

@Composable
fun DesktopOverflowChevronButton(
    isStart: Boolean,
    isRtl: Boolean,
    scrollState: ScrollState,
    tint: Color,
    useFlatWireframeOverflowChrome: Boolean,
    ruleWidth: Dp,
    surfaceBackground: Color,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current || look.highContrast
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val useRetroBevelChrome = look.usesRetroBevelChrome()
    val useSkeuomorphOverflowChrome = !useFlatWireframeOverflowChrome && look.usesSkeuomorphTactileBevel()
    val interactionSource = remember { MutableInteractionSource() }
    val bevelPolarity = rememberRetroBevelPolarity(
        look = look,
        interactionSource = interactionSource,
    )
    val coroutineScope = rememberCoroutineScope()
    val stepPx = with(LocalDensity.current) { DESKTOP_OVERFLOW_SCROLL_STEP.roundToPx() }
    val contentDescription = stringResource(
        if (isStart) ViewerResourceBridge.stringResByName("shell_desktop_strip_scroll_start", "Scroll strip backward") else ViewerResourceBridge.stringResByName("shell_desktop_strip_scroll_end", "Scroll strip forward"),
    )
    val icon = when {
        isStart && isRtl -> LinkpointIcons.Nav.ChevronRight
        isStart -> LinkpointIcons.Nav.ChevronLeft
        isRtl -> LinkpointIcons.Nav.ChevronLeft
        else -> LinkpointIcons.Nav.ChevronRight
    }

    Box(
        modifier = modifier
            .then(
                if (useFlatWireframeOverflowChrome) {
                    Modifier
                        .padding(
                            start = if (isStart) ruleWidth else 0.dp,
                            end = if (isStart) 0.dp else ruleWidth,
                        )
                        .background(surfaceBackground.copy(alpha = 1f))
                } else if (useRetroBevelChrome) {
                    Modifier.background(surfaceBackground.copy(alpha = 1f))
                } else if (useSkeuomorphOverflowChrome) {
                    Modifier
                        .clip(look.navIndicatorShape)
                        .background(surfaceBackground.copy(alpha = 1f))
                } else {
                    Modifier
                },
            )
            .widthIn(min = DESKTOP_MIN_TARGET_SIZE)
            .linkpointFocusRingIndicator(
                interactionSource = interactionSource,
                shape = look.navIndicatorShape,
            )
            .then(
                if (!useFlatWireframeOverflowChrome && useRetroBevelChrome) {
                    Modifier.retroBevelChrome(
                        look = look,
                        polarity = bevelPolarity,
                    )
                } else {
                    Modifier
                },
            )
            .then(
                if (useSkeuomorphOverflowChrome) {
                    Modifier.desktopSkeuomorphTactileBevelChrome(
                        look = look,
                        interactionSource = interactionSource,
                        shape = look.navIndicatorShape,
                        clipToShape = false,
                        highContrast = highContrast,
                    )
                } else {
                    Modifier
                },
            )
            .themedInteractiveState(
                interactionSource = interactionSource,
                enabled = true,
                shape = look.navIndicatorShape,
                pointerIcon = PointerIcon.Hand,
                drawBorder = false,
            )
            .audioClickable(
                interactionSource = interactionSource,
                indication = if (useRetroBevelChrome) null else ripple(),
                role = Role.Button,
            ) {
                val target = (scrollState.value + if (isStart) -stepPx else stepPx)
                    .coerceIn(0, scrollState.maxValue)
                val _ = coroutineScope.launch {
                    if (reducedMotion) {
                        val _ = scrollState.scrollTo(target)
                    } else {
                        scrollState.animateScrollTo(target)
                    }
                }
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
fun desktopTaskbarFloaterTitle(floater: DesktopFloaterEntry): String {
    val secondaryNumber = LpLayoutModel.inventoryInstanceNumber(floater.id)?.takeIf { it >= 2 }
    return if (secondaryNumber != null) {
        stringResource(ViewerResourceBridge.stringResByName("inventory_window_numbered_title", "Inventory #%1\$d"), secondaryNumber)
    } else {
        stringResource(floater.titleRes)
    }
}
