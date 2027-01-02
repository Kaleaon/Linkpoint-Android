package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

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

    ThemedAccordionBodyContainer(
        shape = look.panelShape,
        containerColor = cs.surfaceContainer,
        boxedContentPadding = PaddingValues(density.cardPadding),
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_telemetry_verbosity_card"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_title))
                Text(
                    text = stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_summary),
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
                    title = stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_simple_title),
                    summary = stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_simple_summary),
                    selected = isSimple,
                    onClick = { onSelectVerbosity(TelemetryVerbosity.SIMPLE) },
                    modifier = Modifier.testTag("settings_telemetry_verbosity_simple"),
                )
                ThemedRadioRow(
                    title = stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_advanced_title),
                    summary = stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_advanced_summary),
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
                    text = stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_preview_label),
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
                            text = stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_preview_region),
                            style = MaterialTheme.typography.labelLarge,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isSimple) {
                                stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_preview_simple, roundedDistance)
                            } else {
                                stringResource(FeatureSettingsR.string.settings_graphics_telemetry_verbosity_preview_advanced, roundedDistance)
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
