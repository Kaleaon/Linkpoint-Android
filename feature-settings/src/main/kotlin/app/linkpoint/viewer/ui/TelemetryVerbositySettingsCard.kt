package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import kotlin.math.roundToInt

@Composable
fun TelemetryVerbositySettingsCard(
    telemetryVerbosity: TelemetryVerbosity,
    drawDistanceMeters: Float,
    previewPreset: GraphicsPreset,
    frameRateCap: FrameRateCap,
    onSelectVerbosity: (TelemetryVerbosity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val isSimple = telemetryVerbosity == TelemetryVerbosity.SIMPLE
    val roundedDistance = drawDistanceMeters.roundToInt()

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.panelShape,
        containerColor = cs.surfaceContainer,
        contentColor = cs.onSurface,
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_telemetry_verbosity_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                ThemedSectionTitle(viewerStringResource("settings_graphics_telemetry_verbosity_title", "Telemetry verbosity"))
                Text(
                    text = viewerStringResource("settings_graphics_telemetry_verbosity_summary", "Choose plain-language labels or raw protocol telemetry for world overlays."),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ThemedRadioRow(
                    title = viewerStringResource("settings_graphics_telemetry_verbosity_simple_title", "Simple (Friendly)"),
                    summary = viewerStringResource("settings_graphics_telemetry_verbosity_simple_summary", "Plain labels like View distance, Frame rate, and Smooth."),
                    selected = isSimple,
                    onClick = { onSelectVerbosity(TelemetryVerbosity.SIMPLE) },
                    modifier = Modifier.testTag("settings_telemetry_verbosity_simple"),
                )
                ThemedRadioRow(
                    title = viewerStringResource("settings_graphics_telemetry_verbosity_advanced_title", "Advanced (Technical)"),
                    summary = viewerStringResource("settings_graphics_telemetry_verbosity_advanced_summary", "Raw counters like draw distance, objs, VRAM, and ping ms."),
                    selected = !isSimple,
                    onClick = { onSelectVerbosity(TelemetryVerbosity.ADVANCED) },
                    modifier = Modifier.testTag("settings_telemetry_verbosity_advanced"),
                )
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_telemetry_verbosity_preview"),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = viewerStringResource("settings_graphics_telemetry_verbosity_preview_label", "World readout preview"),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )

                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.panelShape,
                    containerColor = contentCs.surfaceContainerLowest,
                    contentColor = contentCs.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = density.cardPadding,
                                vertical = density.rowVerticalPadding,
                            ),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        Text(
                            text = viewerStringResource("settings_graphics_telemetry_verbosity_preview_region", "Heliotrope (Center)"),
                            style = MaterialTheme.typography.labelLarge,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isSimple) {
                                viewerStringResource(
                                    "settings_graphics_telemetry_verbosity_preview_simple",
                                    "View distance %1\$d m · Smooth (34 fps)",
                                    roundedDistance,
                                )
                            } else {
                                viewerStringResource(
                                    "settings_graphics_telemetry_verbosity_preview_advanced",
                                    "DD %1\$dm · 1,420 objs · 412 MB VRAM · 48 ms",
                                    roundedDistance,
                                )
                            },
                            style = MaterialTheme.typography.bodySmall.withTelemetryTabularMono(),
                            color = contentCs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("settings_telemetry_verbosity_preview_line"),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    TelemetryPreviewTile(
                        label = stringResource(
                            if (isSimple) {
                                ViewerResourceBridge.stringResByName("world_inline_gfx_draw_label_simple", "VIEW DISTANCE")
                            } else {
                                ViewerResourceBridge.stringResByName("world_inline_gfx_draw_label", "DRAW")
                            },
                        ),
                        value = "$roundedDistance m",
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_telemetry_preview_tile_distance"),
                    )
                    TelemetryPreviewTile(
                        label = stringResource(
                            if (isSimple) {
                                ViewerResourceBridge.stringResByName("world_inline_gfx_quality_label_simple", "GRAPHICS")
                            } else {
                                ViewerResourceBridge.stringResByName("world_inline_gfx_quality_label", "QUALITY")
                            },
                        ),
                        value = stringResource(previewPreset.shortLabelRes),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_telemetry_preview_tile_quality"),
                    )
                    TelemetryPreviewTile(
                        label = stringResource(
                            if (isSimple) {
                                ViewerResourceBridge.stringResByName("world_inline_gfx_fps_label_simple", "FRAME RATE")
                            } else {
                                ViewerResourceBridge.stringResByName("world_inline_gfx_fps_label", "FPS")
                            },
                        ),
                        value = stringResource(frameRateCap.labelRes()),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_telemetry_preview_tile_fps"),
                    )
                }
            }
        }
    }
}
