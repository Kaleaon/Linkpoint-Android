package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OutfitColorPalette
import app.linkpoint.viewer.data.PresetColorSwatch
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedBorder
import java.util.Locale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private val EXTENDED_MANUAL_SWATCHES: List<Pair<String, Int>> = listOf(
    "emerald" to PresetColorSwatch.DEEP_EMERALD.argb,
    "crimson" to PresetColorSwatch.CRIMSON.argb,
    "cobalt" to PresetColorSwatch.COBALT.argb,
    "charcoal" to PresetColorSwatch.CHARCOAL.argb,
    "ivory" to PresetColorSwatch.IVORY.argb,
    "gold" to PresetColorSwatch.GOLD.argb,
    "rose" to 0xFFE06C9F.toInt(),
    "violet" to 0xFF7C5CFF.toInt(),
    "teal" to 0xFF008080.toInt(),
    "olive" to 0xFF6B8E23.toInt(),
    "terracotta" to 0xFFC85A32.toInt(),
    "navy" to 0xFF1B365D.toInt(),
)

@Composable
fun presetColorSwatchLabel(swatch: PresetColorSwatch): String = when (swatch) {
    PresetColorSwatch.DEEP_EMERALD -> stringResource(UiComponentsR.string.outfits_color_swatch_emerald)
    PresetColorSwatch.CRIMSON -> stringResource(UiComponentsR.string.outfits_color_swatch_crimson)
    PresetColorSwatch.COBALT -> stringResource(UiComponentsR.string.outfits_color_swatch_cobalt)
    PresetColorSwatch.CHARCOAL -> stringResource(UiComponentsR.string.outfits_color_swatch_charcoal)
    PresetColorSwatch.IVORY -> stringResource(UiComponentsR.string.outfits_color_swatch_ivory)
    PresetColorSwatch.GOLD -> stringResource(ViewerResourceBridge.stringResByName("outfits_color_swatch_gold", "Gold"))
}

/**
 * Horizontal color-matcher bar displaying an optional "Match Color" camera pill button followed
 * by preset hue swatches (and any active custom camera-sampled swatch).
 */
@Composable
fun OutfitColorSwatchFilterBar(
    selectedColorArgb: Int?,
    onSelectColorArgb: (Int?) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    onMatchColorClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val swatchShape = look.swatchShape
    val normalizedSelected = selectedColorArgb?.let(OutfitColorPalette::toOpaqueArgb)
    val isPresetSelected = normalizedSelected != null &&
        PresetColorSwatch.entries.any { OutfitColorPalette.toOpaqueArgb(it.argb) == normalizedSelected }

    LinkpointHorizontalScrollStrip(
        modifier = modifier
            .fillMaxWidth()
            .selectableGroup()
            .testTag("${testTagPrefix}_color_filter_bar"),
        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onMatchColorClick != null) {
            ThemedChip(
                label = stringResource(UiComponentsR.string.outfits_color_match_button),
                icon = LinkpointIcons.Media.Camera,
                checked = normalizedSelected != null && !isPresetSelected,
                accessibilityLabel = stringResource(UiComponentsR.string.outfits_color_match_button_cd),
                onClick = onMatchColorClick,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_match_color"),
            )
        }

        if (normalizedSelected != null && !isPresetSelected) {
            val hex = "#${(normalizedSelected and 0x00FFFFFF).toString(16).uppercase(Locale.ROOT).padStart(6, '0')}"
            ThemedChip(
                label = stringResource(UiComponentsR.string.outfits_color_swatch_sampled, hex),
                icon = LinkpointIcons.Action.Close,
                checked = true,
                accessibilityLabel = stringResource(UiComponentsR.string.outfits_color_swatch_clear_cd),
                onClick = { onSelectColorArgb(null) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_color_custom_clear"),
            )
        }

        for (preset in PresetColorSwatch.entries) {
            val presetOpaque = OutfitColorPalette.toOpaqueArgb(preset.argb)
            val isSelected = normalizedSelected == presetOpaque
            val label = presetColorSwatchLabel(preset)
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .semantics {
                        contentDescription = label
                        selected = isSelected
                    }
                    .linkpointBringIntoViewOnFocus()
                    .themedAudioClickable(
                        drawBorder = false,
                        role = Role.RadioButton,
                        onClickLabel = label,
                    ) {
                        onSelectColorArgb(if (isSelected) null else presetOpaque)
                    }
                    .testTag("${testTagPrefix}_color_swatch_${preset.key}"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isSelected) 36.dp else 32.dp)
                        .clip(swatchShape)
                        .then(
                            if (isSelected) {
                                Modifier
                                    .themedBorder(
                                        width = LocalLinkpointLook.current.emphasisBorderWidth(2.dp),
                                        color = cs.secondary,
                                        shape = swatchShape,
                                        allowOnTonal = true,
                                    )
                                    .padding(3.dp)
                            } else {
                                Modifier
                            },
                        )
                        .clip(swatchShape)
                        .background(Color(presetOpaque))
                        .themedBorder(
                            width = 1.dp,
                            color = cs.outlineVariant,
                            shape = swatchShape,
                            allowOnTonal = true,
                        ),
                )
            }
        }
    }
}

/**
 * Compact row showing up to 5 dominant color dots extracted from an outfit thumbnail alongside an
 * optional perceptual match percentage when a color filter is active.
 */
@Composable
fun OutfitDominantPaletteRow(
    dominantColors: List<Int>,
    targetColorArgb: Int?,
    modifier: Modifier = Modifier,
    maxDots: Int = 5,
) {
    if (dominantColors.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val swatchShape = look.swatchShape
    val matchPercent = remember(dominantColors, targetColorArgb) {
        targetColorArgb?.let { target ->
            OutfitColorPalette.minCieLabDistance(target, dominantColors)
                ?.let(OutfitColorPalette::matchPercentageForDistance)
        }
    }
    val dotsDescription = stringResource(UiComponentsR.string.outfits_color_dominant_dots_cd)

    AdaptiveCompactEntityHeader(
        modifier = modifier,
        title = {
            Row(
                modifier = Modifier.semantics { contentDescription = dotsDescription },
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (argb in dominantColors.take(maxDots)) {
                    Box(
                        modifier =
                        Modifier
                            .size(10.dp)
                            .clip(swatchShape)
                            .background(Color(OutfitColorPalette.toOpaqueArgb(argb)))
                            .themedBorder(
                                width = 0.5.dp,
                                color = cs.outlineVariant,
                                shape = swatchShape,
                                allowOnTonal = true,
                            ),
                    )
                }
            }
        },
        trailing =
        if (matchPercent != null) {
            {
                Text(
                    text = stringResource(UiComponentsR.string.outfits_color_match_percent, matchPercent),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.secondary,
                )
            }
        } else {
            null
        },
    )
}

/**
 * Fallback manual color swatch picker dialog shown when camera hardware is unavailable or camera
 * permission is denied.
 */
@Composable
fun ManualColorSwatchPickerDialog(
    selectedColorArgb: Int?,
    onColorSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val swatchShape = look.swatchShape
    val normalizedSelected = selectedColorArgb?.let(OutfitColorPalette::toOpaqueArgb)

    ThemedDialog(
        title = stringResource(UiComponentsR.string.outfits_color_manual_picker_title),
        onDismissRequest = onDismiss,
        maxWidth = 420.dp,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("manual_swatch_picker_cancel"),
            ) {
                Text(stringResource(UiComponentsR.string.outfits_hygiene_cancel))
            }
        },
        confirmButton = {},
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("manual_swatch_picker_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(UiComponentsR.string.outfits_color_manual_picker_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                for ((key, argb) in EXTENDED_MANUAL_SWATCHES) {
                    val opaque = OutfitColorPalette.toOpaqueArgb(argb)
                    val isSelected = normalizedSelected == opaque
                    val hex = "#${(opaque and 0x00FFFFFF).toString(16).uppercase(Locale.ROOT).padStart(6, '0')}"
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics {
                                contentDescription = hex
                                selected = isSelected
                            }
                            .themedAudioClickable(
                                drawBorder = false,
                                role = Role.Button,
                                onClickLabel = hex,
                            ) {
                                onColorSelected(opaque)
                            }
                            .testTag("manual_swatch_option_$key"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(swatchShape)
                                .then(
                                    if (isSelected) {
                                        Modifier
                                            .themedBorder(
                                                width = LocalLinkpointLook.current.emphasisBorderWidth(2.dp),
                                                color = contentCs.primary,
                                                shape = swatchShape,
                                                allowOnTonal = true,
                                            )
                                            .padding(3.dp)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clip(swatchShape)
                                .background(Color(opaque))
                                .themedBorder(
                                    width = 1.dp,
                                    color = contentCs.outlineVariant,
                                    shape = swatchShape,
                                    allowOnTonal = true,
                                ),
                        )
                    }
                }
            }
            Spacer(Modifier.width(1.dp))
        }
    }
}

/**
 * Coordinates CameraX color sampling via [CameraColorEyedropperDialog] with runtime permission
 * checks and graceful fallback to [ManualColorSwatchPickerDialog] when camera hardware is missing
 * or permission is denied.
 */
@Composable
fun OutfitCameraColorMatcherHost(
    host: ViewerHost,
    visible: Boolean,
    selectedColorArgb: Int?,
    onColorSelected: (Int) -> Unit,
    onDismiss: () -> Unit,
    hasCameraHardwareOverride: Boolean? = null,
    cameraSessionBinder: CameraColorSessionBinder? = null,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hasCamera = hasCameraHardwareOverride ?: remember(ctx) { hasCameraHardware(ctx) }
    var cameraPermissionGranted by remember(ctx) { mutableStateOf(hasCameraPermission(ctx)) }
    var cameraPermissionDenied by remember { mutableStateOf(false) }
    var cameraPermissionPermanentlyDenied by remember { mutableStateOf(false) }
    var showManualPicker by remember { mutableStateOf(false) }

    val cameraPermissionRequester = rememberCameraPermissionRequester(
        reason = CameraPermissionReason.COLOR_EYEDROPPER,
        hasRequestedPermission = host::hasRequestedCameraPermission,
        markPermissionRequested = host::markCameraPermissionRequested,
        onGranted = {
            cameraPermissionGranted = true
            cameraPermissionDenied = false
            cameraPermissionPermanentlyDenied = false
        },
        onDenied = {
            cameraPermissionGranted = false
            cameraPermissionDenied = true
            cameraPermissionPermanentlyDenied = isRuntimePermissionPermanentlyDenied(
                granted = false,
                shouldShowRationale = shouldShowCameraRationale(ctx),
            )
        },
    )

    DisposableEffect(lifecycleOwner, ctx) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val grantedNow = hasCameraPermission(ctx)
                cameraPermissionGranted = grantedNow
                if (grantedNow) {
                    cameraPermissionDenied = false
                    cameraPermissionPermanentlyDenied = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (!visible) {
        if (showManualPicker) {
            showManualPicker = false
        }
        if (cameraPermissionPermanentlyDenied) {
            cameraPermissionPermanentlyDenied = false
        }
        return
    }

    if (showManualPicker) {
        ManualColorSwatchPickerDialog(
            selectedColorArgb = selectedColorArgb,
            onColorSelected = { argb ->
                showManualPicker = false
                onColorSelected(argb)
            },
            onDismiss = {
                showManualPicker = false
                onDismiss()
            },
        )
        return
    }

    CameraColorEyedropperDialog(
        hasCameraHardware = hasCamera,
        cameraPermissionGranted = cameraPermissionGranted,
        cameraPermissionDenied = cameraPermissionDenied,
        onRequestCameraPermission = {
            cameraPermissionRequester.request()
        },
        onColorSelected = { sampled ->
            onColorSelected(sampled.toArgbInt())
        },
        onDismiss = onDismiss,
        onFallbackToManualPicker = {
            showManualPicker = true
        },
        cameraSessionBinder = cameraSessionBinder,
        isCameraPermissionPermanentlyDenied = cameraPermissionPermanentlyDenied,
        onOpenAppSettings = {
            val _ = launchAppDetailsSettings(ctx)
        },
    )
}
