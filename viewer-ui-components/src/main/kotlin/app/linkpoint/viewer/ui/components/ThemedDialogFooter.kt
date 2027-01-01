package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.DialogFooterDividerKind
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.ResolvedLook

@Composable
internal fun ThemedDialogFooter(
    resolvedLook: ResolvedLook,
    colorScheme: ColorScheme,
    accentColor: Color,
    opaqueSurfaceRef: Color,
    equalWidthButtons: Boolean,
    dialogPad: Dp,
    onFooterHeightChanged: (Int) -> Unit,
    dismissButton: (@Composable RowScope.() -> Unit)?,
    confirmButton: (@Composable RowScope.() -> Unit)?,
) {
    val lp = LocalLinkpoint.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { onFooterHeightChanged(it.height) },
    ) {
        val footerChrome = resolveThemedDialogFooterChrome(
            tokens = resolvedLook.dialogFooterChrome,
            colorScheme = colorScheme,
            chromeProfile = resolvedLook.chromeProfile,
        )
        if (footerChrome.showDivider) {
            when (resolvedLook.dialogFooterChrome.dividerKind) {
                DialogFooterDividerKind.EDITORIAL -> {
                    val footerRule = resolveThemedDividerStyle(
                        look = resolvedLook,
                        style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                        surfaceColor = opaqueSurfaceRef,
                        highContrast = resolvedLook.highContrast,
                    )
                    ThemedHorizontalDivider(
                        modifier = footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                        thickness = footerRule.thickness,
                        color = footerRule.color,
                        style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                        surfaceColor = opaqueSurfaceRef,
                    )
                }

                DialogFooterDividerKind.ART_DECO_RULE -> {
                    ArtDecoRuleHeaderDivider(
                        modifier = footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                        metallic = lp.metallic,
                        fallbackAccent = accentColor,
                        showSteppedTicks = true,
                        surfaceBackground = opaqueSurfaceRef,
                    )
                }

                DialogFooterDividerKind.CYBERPUNK_RULE -> {
                    CyberpunkTelemetryHeaderRule(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .then(footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier),
                        accentColor = accentColor,
                        surfaceBackground = opaqueSurfaceRef,
                    )
                }

                DialogFooterDividerKind.STARGATE_RULE -> {
                    StargateTacticalFooterRule(
                        modifier = footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                        accentColor = accentColor,
                        surfaceBackground = opaqueSurfaceRef,
                        highContrast = resolvedLook.highContrast,
                    )
                }

                else -> {
                    val footerRule = resolveThemedDividerStyle(
                        look = resolvedLook,
                        style = ThemedDividerStyle.SINGLE,
                        surfaceColor = opaqueSurfaceRef,
                        highContrast = resolvedLook.highContrast,
                    )
                    ThemedHorizontalDivider(
                        modifier = footerChrome.dividerTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                        thickness = footerRule.thickness,
                        color = footerRule.color,
                    )
                }
            }
        }
        val footerSpacing = if (equalWidthButtons) 10.dp else 8.dp
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
                .then(
                    if (footerChrome.backgroundColor != Color.Transparent) {
                        Modifier.background(footerChrome.backgroundColor)
                    } else {
                        Modifier
                    },
                )
                .padding(
                    PaddingValues(
                        start = dialogPad + footerChrome.horizontalInsetOffset,
                        end = dialogPad + footerChrome.horizontalInsetOffset,
                        top = (dialogPad * 0.5f).coerceAtLeast(LocalLinkpointDensity.current.compactSpacing),
                        bottom = dialogPad,
                    ),
                ),
            horizontalSpacing = footerSpacing,
            verticalSpacing = 8.dp,
            horizontalArrangement = Arrangement.spacedBy(footerSpacing, Alignment.End),
        ) {
            dismissButton?.invoke(this)
            confirmButton?.invoke(this)
        }
    }
}
