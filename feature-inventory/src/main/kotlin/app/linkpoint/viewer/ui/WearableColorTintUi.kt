package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import app.linkpoint.feature.inventory.R as FeatureInventoryR

private data class TintQuickSwatch(
    val key: String,
    val red: Float,
    val green: Float,
    val blue: Float,
)

private val WEARABLE_TINT_QUICK_SWATCHES: List<TintQuickSwatch> = listOf(
    TintQuickSwatch("white", 1.0f, 1.0f, 1.0f),
    TintQuickSwatch("silver", 0.75f, 0.75f, 0.75f),
    TintQuickSwatch("charcoal", 0.20f, 0.20f, 0.20f),
    TintQuickSwatch("black", 0.0f, 0.0f, 0.0f),
    TintQuickSwatch("crimson", 0.85f, 0.15f, 0.20f),
    TintQuickSwatch("amber", 0.95f, 0.65f, 0.15f),
    TintQuickSwatch("emerald", 0.15f, 0.65f, 0.35f),
    TintQuickSwatch("cobalt", 0.15f, 0.40f, 0.85f),
)

fun wearableTintToHex(red: Float, green: Float, blue: Float): String {
    val r = (red.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val g = (green.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    val b = (blue.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return String.format(Locale.ROOT, "#%02X%02X%02X", r, g, b)
}

fun parseWearableTintHex(raw: String): Triple<Float, Float, Float>? {
    val trimmed = raw.trim().removePrefix("#")
    val expanded = when (trimmed.length) {
        3 -> buildString(6) {
            for (ch in trimmed) {
                append(ch)
                append(ch)
            }
        }

        6 -> trimmed

        else -> return null
    }
    val rgb = expanded.toIntOrNull(16) ?: return null
    val r = ((rgb shr 16) and 0xFF) / 255f
    val g = ((rgb shr 8) and 0xFF) / 255f
    val b = (rgb and 0xFF) / 255f
    return Triple(r, g, b)
}

fun wearableTintsMatch(
    first: Triple<Float, Float, Float>,
    second: Triple<Float, Float, Float>,
): Boolean {
    fun toByte(value: Float): Int = (value.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
    return toByte(first.first) == toByte(second.first) &&
        toByte(first.second) == toByte(second.second) &&
        toByte(first.third) == toByte(second.third)
}

fun wearableRgbToHsv(red: Float, green: Float, blue: Float): Triple<Float, Float, Float> {
    val r = red.coerceIn(0f, 1f)
    val g = green.coerceIn(0f, 1f)
    val b = blue.coerceIn(0f, 1f)
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val hue = when {
        delta <= 1e-6f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val sat = if (max <= 1e-6f) 0f else (delta / max).coerceIn(0f, 1f)
    return Triple(hue, sat, max)
}

fun wearableHsvToRgb(hue: Float, sat: Float, value: Float): Triple<Float, Float, Float> {
    val h = ((hue % 360f) + 360f) % 360f
    val s = sat.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (rp, gp, bp) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Triple(
        (rp + m).coerceIn(0f, 1f),
        (gp + m).coerceIn(0f, 1f),
        (bp + m).coerceIn(0f, 1f),
    )
}

/**
 * Unified Color Tint card shown in `AppearanceEditorTab` for all 11 tintable clothing and Bakes
 * on Mesh wearable types.
 */
@Composable
fun WearableColorTintCard(
    tint: Triple<Float, Float, Float>,
    enabled: Boolean,
    canReset: Boolean,
    onPickColor: () -> Unit,
    onResetTint: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val swatchShape = look.swatchShape
    val hexText = remember(tint) { wearableTintToHex(tint.first, tint.second, tint.third) }
    val previewColor = Color(
        red = tint.first.coerceIn(0f, 1f),
        green = tint.second.coerceIn(0f, 1f),
        blue = tint.third.coerceIn(0f, 1f),
        alpha = 1f,
    )
    val swatchCd = stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_swatch_cd, hexText)

    ThemedSurface(
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .testTag("appearance_tint_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = density.screenPadding,
                    ),
                    vertical = density.rowVerticalPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .themedEnabledState(enabled)
                        .semantics { contentDescription = swatchCd }
                        .themedAudioClickable(
                            drawBorder = false,
                            enabled = enabled,
                            role = Role.Button,
                            onClickLabel = swatchCd,
                            onClick = onPickColor,
                        )
                        .testTag("appearance_tint_swatch"),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        shape = swatchShape,
                        containerColor = previewColor,
                        applySurfaceTreatment = false,
                        modifier = Modifier.size(40.dp),
                    ) {}
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_section),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = hexText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = look.monoFontFamily,
                        ),
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("appearance_tint_hex"),
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalSpacing = look.densityTokens.listSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
            ) {
                ThemedButton(
                    variant = ThemedButtonVariant.OUTLINED,
                    enabled = enabled,
                    onClick = onPickColor,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("appearance_tint_pick_button"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_pick))
                }
                ThemedButton(
                    variant = ThemedButtonVariant.TEXT,
                    enabled = enabled && canReset,
                    onClick = onResetTint,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("appearance_tint_reset_button"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_reset))
                }
            }
        }
    }
}

/**
 * Interactive HSV + Hex + Quick Swatch color picker dialog for tintable wearables.
 * Commits all three RGB channels atomically when the resident taps Apply.
 */
@Composable
fun WearableColorTintPickerDialog(
    slotLabel: String,
    initialTint: Triple<Float, Float, Float>,
    onConfirm: (Float, Float, Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    textInputModifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val swatchShape = look.swatchShape
    val initialHsv = remember(initialTint) {
        wearableRgbToHsv(initialTint.first, initialTint.second, initialTint.third)
    }
    var hue by remember(initialTint) { mutableFloatStateOf(initialHsv.first) }
    var sat by remember(initialTint) { mutableFloatStateOf(initialHsv.second) }
    var value by remember(initialTint) { mutableFloatStateOf(initialHsv.third) }
    var hexText by remember(initialTint) {
        mutableStateOf(wearableTintToHex(initialTint.first, initialTint.second, initialTint.third))
    }
    var hexInvalid by remember(initialTint) { mutableStateOf(false) }

    val (curR, curG, curB) = wearableHsvToRgb(hue, sat, value)
    val currentTint = Triple(curR, curG, curB)

    fun applyRgb(r: Float, g: Float, b: Float) {
        val hsv = wearableRgbToHsv(r, g, b)
        hue = hsv.first
        sat = hsv.second
        value = hsv.third
        hexText = wearableTintToHex(r, g, b)
        hexInvalid = false
    }

    ThemedDialog(
        title = stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_picker_title, slotLabel),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("appearance_tint_picker_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { onConfirm(curR, curG, curB) },
                enabled = !hexInvalid,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("appearance_tint_picker_confirm"),
            ) {
                Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_apply))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("appearance_tint_picker_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                val previewColor = Color(curR, curG, curB, 1f)
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = swatchShape,
                    containerColor = previewColor,
                    applySurfaceTreatment = false,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("appearance_tint_picker_preview"),
                ) {}
                ThemedTextField(
                    value = hexText,
                    onValueChange = { raw ->
                        hexText = raw
                        val parsed = parseWearableTintHex(raw)
                        if (parsed != null) {
                            val hsv = wearableRgbToHsv(parsed.first, parsed.second, parsed.third)
                            hue = hsv.first
                            sat = hsv.second
                            value = hsv.third
                            hexInvalid = false
                        } else {
                            hexInvalid = true
                        }
                    },
                    label = { Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_hex_label)) },
                    placeholder = { Text(stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_hex_hint)) },
                    isError = hexInvalid,
                    errorMessage = if (hexInvalid) {
                        stringResource(FeatureInventoryR.string.settings_outfits_appearance_tint_hex_invalid)
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .then(textInputModifier)
                        .testTag("appearance_tint_hex_input"),
                )
            }

            ThemedLabeledSlider(
                label = stringResource(ViewerResourceBridge.stringResByName("theme_studio_color_picker_hue", "Hue")),
                value = hue,
                onValueChange = {
                    hue = it
                    val (r, g, b) = wearableHsvToRgb(hue, sat, value)
                    hexText = wearableTintToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..360f,
                valueFormatter = { "${it.roundToInt()}°" },
                sliderModifier = Modifier.testTag("appearance_tint_hue_slider"),
            )
            ThemedLabeledSlider(
                label = stringResource(ViewerResourceBridge.stringResByName("theme_studio_color_picker_saturation", "Saturation")),
                value = sat,
                onValueChange = {
                    sat = it
                    val (r, g, b) = wearableHsvToRgb(hue, sat, value)
                    hexText = wearableTintToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..1f,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
                sliderModifier = Modifier.testTag("appearance_tint_sat_slider"),
            )
            ThemedLabeledSlider(
                label = stringResource(ViewerResourceBridge.stringResByName("theme_studio_color_picker_brightness", "Brightness")),
                value = value,
                onValueChange = {
                    value = it
                    val (r, g, b) = wearableHsvToRgb(hue, sat, value)
                    hexText = wearableTintToHex(r, g, b)
                    hexInvalid = false
                },
                valueRange = 0f..1f,
                valueFormatter = { "${(it * 100f).roundToInt()}%" },
                sliderModifier = Modifier.testTag("appearance_tint_val_slider"),
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                for (preset in WEARABLE_TINT_QUICK_SWATCHES) {
                    val presetTint = Triple(preset.red, preset.green, preset.blue)
                    val isSelected = wearableTintsMatch(currentTint, presetTint)
                    val presetHex = wearableTintToHex(preset.red, preset.green, preset.blue)
                    val presetColor = Color(preset.red, preset.green, preset.blue, 1f)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics {
                                contentDescription = presetHex
                                selected = isSelected
                            }
                            .themedAudioClickable(
                                drawBorder = false,
                                role = Role.Button,
                                onClickLabel = presetHex,
                            ) {
                                applyRgb(preset.red, preset.green, preset.blue)
                            }
                            .testTag("appearance_tint_preset_${preset.key}"),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(swatchShape)
                                .then(
                                    if (isSelected) {
                                        Modifier
                                            .themedBorder(
                                                width = look.emphasisBorderWidth(2.dp),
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
                                .background(presetColor)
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
        }
    }
}
