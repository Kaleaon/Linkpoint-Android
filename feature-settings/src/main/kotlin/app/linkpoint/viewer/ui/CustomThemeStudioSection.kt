package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.CustomThemeCodec
import app.linkpoint.viewer.theme.EditableThemeToken
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.OledVoidTokens
import app.linkpoint.viewer.theme.ThemeContrastWarning
import app.linkpoint.viewer.theme.ThemeValidationError
import app.linkpoint.viewer.ui.components.AdaptiveTileGrid
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedStatusCard
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class QuickPickerSwatch(
    val hex: String,
    @param:StringRes val nameRes: Int,
)

private val QUICK_PICKER_SWATCHES = listOf(
    QuickPickerSwatch("#22FF88", ViewerResourceBridge.stringResByName("theme_studio_swatch_neon_green", "Neon green")),
    QuickPickerSwatch("#00E477", ViewerResourceBridge.stringResByName("theme_studio_swatch_emerald", "Emerald")),
    QuickPickerSwatch("#FFBD58", ViewerResourceBridge.stringResByName("theme_studio_swatch_amber", "Amber")),
    QuickPickerSwatch("#6EC1FF", ViewerResourceBridge.stringResByName("theme_studio_swatch_sky_blue", "Sky blue")),
    QuickPickerSwatch("#D278FF", ViewerResourceBridge.stringResByName("theme_studio_swatch_violet", "Violet")),
    QuickPickerSwatch("#FF6B7A", ViewerResourceBridge.stringResByName("theme_studio_swatch_coral_red", "Coral red")),
    QuickPickerSwatch("#DFE3E1", ViewerResourceBridge.stringResByName("theme_studio_swatch_soft_white", "Soft white")),
    QuickPickerSwatch("#0A0F0E", ViewerResourceBridge.stringResByName("theme_studio_swatch_obsidian", "Obsidian")),
)

@Composable
fun ThemeValidationError.formatLocalized(): String = when (this) {
    ThemeValidationError.EmptyInput ->
        viewerStringResource("theme_studio_error_empty_input", "File is empty or invalid content.")

    is ThemeValidationError.FileTooLarge ->
        viewerStringResource("theme_studio_error_file_too_large", "File size (%1\$d KB) exceeds the maximum limit of %2\$d KB.", sizeKb, maxKb)

    is ThemeValidationError.InvalidJsonSyntax ->
        viewerStringResource(
            "theme_studio_error_invalid_json",
            "Invalid JSON syntax: %1\$s",
            detail?.takeIf { it.isNotBlank() } ?: viewerStringResource("theme_studio_error_malformed_json", "malformed JSON"),
        )

    is ThemeValidationError.NonObjectRoot ->
        viewerStringResource("theme_studio_error_non_object_root", "Theme JSON payload must be a JSON object, got %1\$s.", actualType)

    is ThemeValidationError.UnsupportedVersion ->
        viewerStringResource("theme_studio_error_unsupported_version", "Unsupported theme version: %1\$s. Only version %2\$d is supported.", version, supportedVersion)

    ThemeValidationError.MissingColorsObject ->
        viewerStringResource("theme_studio_error_missing_colors", "Theme payload is missing a valid 'colors' object.")

    is ThemeValidationError.MissingRequiredToken ->
        viewerStringResource(
            "theme_studio_error_missing_required_token",
            "Missing required color token \"%1\$s\" (%2\$s).",
            tokenKey,
            stringResource(labelRes),
        )

    is ThemeValidationError.NonStringToken ->
        viewerStringResource("theme_studio_error_non_string_token", "Color token \"%1\$s\" must be a string, got %2\$s.", tokenKey, actualType)

    is ThemeValidationError.InvalidHexColor ->
        viewerStringResource("theme_studio_error_invalid_hex", "Invalid hex color format for token \"%1\$s\": \"%2\$s\". Expected #RGB or #RRGGBB.", tokenKey, rawValue)
}

/**
 * Scrollable body of the Customize tab inside [AppearanceBottomSheet].
 * Matches the approved Theme Studio layout: dismissible error alert, live WCAG AA
 * Low contrast banner, 48-character Theme name input, and 2-column grid of all 15
 * editable color token swatches.
 */
@Composable
fun CustomThemeStudioTabContent(
    draftTheme: CustomTheme,
    fallbackColors: Map<String, String>,
    contrastWarnings: List<ThemeContrastWarning>,
    errorMessage: String?,
    statusMessage: String?,
    onDismissError: () -> Unit,
    onRenameTheme: (String) -> Unit,
    onSelectToken: (EditableThemeToken) -> Unit,
    modifier: Modifier = Modifier,
    adjustedContrastWarnings: List<ThemeContrastWarning> = emptyList(),
    useVoidBackground: Boolean = false,
    activeLayoutName: String = "",
    isLightPalette: Boolean = CustomThemeCodec.isLightPalette(draftTheme.colors, fallbackColors),
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()

    val metadataColumn: @Composable (Modifier) -> Unit = { colModifier ->
        Column(
            modifier = colModifier,
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            if (!errorMessage.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = errorMessage,
                    tone = StatusBadgeTone.ERROR,
                    icon = LinkpointIcons.Status.Warning,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("theme_studio_error_alert"),
                    trailingAction = {
                        ThemedIconButton(
                            onClick = onDismissError,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("theme_studio_error_dismiss"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = viewerStringResource("theme_studio_dismiss_error", "Dismiss error"),
                                tint = cs.error,
                            )
                        }
                    },
                )
            }

            if (!statusMessage.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = statusMessage,
                    tone = StatusBadgeTone.POSITIVE,
                    icon = LinkpointIcons.Status.Confirm,
                    textStyle = MaterialTheme.typography.labelMedium,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("theme_studio_status_banner"),
                )
            }

            if (useVoidBackground) {
                val resolvedLayoutName = activeLayoutName.ifBlank {
                    viewerStringResource("theme_studio_void_override_layout_fallback", "This layout")
                }
                val voidBannerMessage = if (isLightPalette) {
                    viewerStringResource("theme_studio_void_override_banner_light", "%1\$s applies OLED Void surfaces and light-palette text overrides. Your saved colors stay intact for other layouts.", resolvedLayoutName)
                } else {
                    viewerStringResource("theme_studio_void_override_banner_dark", "%1\$s applies OLED Void surfaces. Your saved surface colors stay intact for other layouts.", resolvedLayoutName)
                }
                ThemedInlineStatusBanner(
                    message = voidBannerMessage,
                    tone = StatusBadgeTone.PRIMARY,
                    icon = LinkpointIcons.Status.Info,
                    textStyle = MaterialTheme.typography.labelMedium,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("theme_studio_void_override_banner"),
                )
            }

            if (contrastWarnings.isNotEmpty() || adjustedContrastWarnings.isNotEmpty()) {
                val warningLook = LocalLinkpointLook.current
                ThemedStatusCard(
                    tone = StatusBadgeTone.WARNING,
                    role = ThemedSurfaceRole.TILE,
                    blendFraction = 0.12f,
                    borderWidth = warningLook.controlBorderWidth.coerceAtLeast(1.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(mergeDescendants = true)
                        .testTag("theme_studio_contrast_warning"),
                ) { colors ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(LocalLinkpointDensity.current.cardPadding),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Warning,
                            contentDescription = null,
                            tint = colors.iconTint,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(18.dp),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = viewerStringResource("theme_studio_low_contrast_title", "Low contrast"),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.titleAccentColor,
                            )
                            if (contrastWarnings.isNotEmpty()) {
                                val warningSummary = contrastWarnings.map { warning ->
                                    "${stringResource(warning.labelRes)}: ${LocaleFormatters.formatDecimal(warning.ratio, decimals = 1)}:1"
                                }.joinToString(" · ")
                                Text(
                                    text = warningSummary,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                    color = colors.secondaryTextColor,
                                )
                            }
                            if (adjustedContrastWarnings.isNotEmpty()) {
                                Text(
                                    text = viewerStringResource(
                                        "theme_studio_low_contrast_adjusted_note",
                                        "Linkpoint adjusts rendered colors to protect contrast.",
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.secondaryTextColor,
                                )
                                val adjustedSummary = adjustedContrastWarnings.map { warning ->
                                    "${stringResource(warning.labelRes)}: ${LocaleFormatters.formatDecimal(warning.ratio, decimals = 1)}:1"
                                }.joinToString(" · ")
                                Text(
                                    text = adjustedSummary,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                                    color = colors.secondaryTextColor,
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = viewerStringResource("theme_studio_name_label", "Theme name"),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = "${draftTheme.name.length}/${CustomThemeCodec.MAX_THEME_NAME_LENGTH}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("theme_studio_name_counter"),
                    )
                }
                ThemedTextField(
                    value = draftTheme.name,
                    onValueChange = { updated ->
                        onRenameTheme(updated.take(CustomThemeCodec.MAX_THEME_NAME_LENGTH))
                    },
                    singleLine = true,
                    placeholder = { Text(viewerStringResource("theme_studio_name_placeholder", "My Linkpoint theme")) },
                    accessibilityLabel = viewerStringResource("theme_studio_name_label", "Theme name"),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("theme_studio_name_input"),
                )
            }
        }
    }

    val swatchesColumn: @Composable (Modifier) -> Unit = { colModifier ->
        AdaptiveTileGrid(
            items = CustomThemeCodec.EDITABLE_THEME_TOKENS,
            minColumnWidth = 152.dp,
            maxColumns = 4,
            modifier = colModifier,
        ) { token, itemModifier ->
            val resolvedHex = (
                draftTheme.colors[token.key]
                    ?: fallbackColors[token.key]
                    ?: draftTheme.colors["ink"]
                    ?: "#FFFFFF"
                ).uppercase(Locale.ROOT)
            val swatchColor = CustomThemeCodec.parseHexToColor(resolvedHex) ?: cs.primary
            val voidOverrideHex = if (useVoidBackground) {
                OledVoidTokens.overrideHexForToken(token.key, isLightPalette)
            } else {
                null
            }
            val voidOverrideColor = if (useVoidBackground) {
                OledVoidTokens.overrideColorForToken(token.key, isLightPalette)
            } else {
                null
            }
            TokenSwatchTile(
                token = token,
                hex = resolvedHex,
                swatchColor = swatchColor,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    onSelectToken(token)
                },
                modifier = itemModifier,
                voidOverrideHex = voidOverrideHex,
                voidOverrideColor = voidOverrideColor,
            )
        }
    }

    val windowLayoutClass = LocalWindowLayoutClass.current
    val splitSelection = LocalNonWorldSplitSelection.current
    val inSplitCockpitPane = LocalInSplitCockpitPane.current
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val useTwoColumn = windowLayoutClass.canUseInternalTwoPaneSplit(
            containerWidthDp = maxWidth,
            splitSelection = splitSelection,
            inSplitCockpitPane = inSplitCockpitPane,
        )
        val sectionSpacing = LocalLinkpointLook.current.densityTokens.sectionSpacing
        MovableTwoPaneContainer(
            useTwoPane = useTwoColumn,
            layoutKey = useTwoColumn,
            twoPaneModifier = Modifier
                .fillMaxWidth()
                .testTag("theme_studio_two_column_layout"),
            stackedModifier = Modifier.fillMaxWidth(),
            primaryTwoPaneModifier = { Modifier.widthIn(min = 240.dp, max = 264.dp) },
            secondaryTwoPaneModifier = { Modifier.weight(1f) },
            horizontalArrangement = Arrangement.spacedBy(sectionSpacing),
            verticalAlignment = Alignment.Top,
            verticalArrangement = Arrangement.spacedBy(sectionSpacing),
            primaryContent = metadataColumn,
            secondaryContent = swatchesColumn,
        )
    }
}

@Composable
private fun TokenSwatchTile(
    token: EditableThemeToken,
    hex: String,
    swatchColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    voidOverrideHex: String? = null,
    voidOverrideColor: Color? = null,
) {
    val cs = MaterialTheme.colorScheme
    val shape = LocalLinkpointLook.current.tileShape

    ThemedSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainer,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .semantics { role = Role.Button }
            .testTag("theme_token_${token.key}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val swatchShape = LocalLinkpointLook.current.swatchShape
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(swatchShape)
                    .background(swatchColor)
                    .themedBorder(
                        color = contentCs.outlineVariant,
                        shape = swatchShape,
                        allowOnTonal = true,
                    ),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(token.labelRes),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = hex,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (voidOverrideHex != null && voidOverrideColor != null) {
                    Row(
                        modifier = Modifier
                            .padding(top = LocalLinkpointLook.current.densityTokens.microSpacing)
                            .testTag("theme_token_${token.key}_void_override"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(swatchShape)
                                .background(voidOverrideColor)
                                .themedBorder(
                                    color = contentCs.outlineVariant,
                                    shape = swatchShape,
                                    allowOnTonal = true,
                                )
                                .testTag("theme_token_${token.key}_void_swatch"),
                        )
                        Text(
                            text = viewerStringResource("theme_studio_void_override_badge", "Void: %1\$s", voidOverrideHex),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                            color = contentCs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Pinned bottom action bar for the Customize tab: full-width Save to device primary CTA
 * above a four-action secondary row (Share link, Export JSON, Import, Reset), all meeting
 * the 48 dp minimum touch target height.
 */
@Composable
fun CustomThemeStudioFooter(
    onSave: () -> Unit,
    onShareLink: () -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()
    val buttonShape = MaterialTheme.shapes.small
    val isCompactViewport = rememberIsCompactViewport()
    var overflowExpanded by remember { mutableStateOf(false) }

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        containerColor = cs.surfaceContainerLow,
        useDefaultBorder = false,
        modifier = modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedHorizontalDivider()
            if (isCompactViewport) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = LocalLinkpointDensity.current.sectionSpacing,
                            vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                        ),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onSave()
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        shape = buttonShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = contentCs.primary,
                            contentColor = contentCs.onPrimary,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("theme_studio_save"),
                    ) {
                        Text(
                            text = viewerStringResource("theme_studio_action_save", "Save to device"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box {
                        ThemedIconButton(
                            onClick = {
                                performHaptic(HapticEffect.CHIP_TAP)
                                overflowExpanded = true
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("theme_studio_more_actions"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.MoreVertical,
                                contentDescription = viewerStringResource("inventory_preview_more_actions", "More actions"),
                                tint = contentCs.onSurface,
                            )
                        }
                        ThemedDropdownMenu(
                            expanded = overflowExpanded,
                            onDismissRequest = { overflowExpanded = false },
                        ) {
                            ThemedDropdownMenuItem(
                                text = { Text(viewerStringResource("theme_studio_action_share_link", "Share link")) },
                                onClick = {
                                    overflowExpanded = false
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onShareLink()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("theme_studio_share"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(viewerStringResource("theme_studio_action_export_json", "Export JSON")) },
                                onClick = {
                                    overflowExpanded = false
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onExportJson()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("theme_studio_export"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(viewerStringResource("theme_studio_action_import", "Import")) },
                                onClick = {
                                    overflowExpanded = false
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onImportJson()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("theme_studio_import"),
                            )
                            ThemedDropdownMenuItem(
                                text = { Text(viewerStringResource("theme_studio_action_reset", "Reset")) },
                                onClick = {
                                    overflowExpanded = false
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onReset()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("theme_studio_reset"),
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = LocalLinkpointDensity.current.sectionSpacing,
                            vertical = LocalLinkpointDensity.current.cardPadding,
                        ),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedButton(
                        onClick = {
                            performHaptic(HapticEffect.CHIP_TAP)
                            onSave()
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        shape = buttonShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = contentCs.primary,
                            contentColor = contentCs.onPrimary,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("theme_studio_save"),
                    ) {
                        Text(
                            text = viewerStringResource("theme_studio_action_save", "Save to device"),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            StudioSecondaryFooterButton(
                                label = viewerStringResource("theme_studio_action_share_link", "Share link"),
                                tag = "theme_studio_share",
                                onClick = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onShareLink()
                                },
                                modifier = Modifier.weight(1f),
                            )
                            StudioSecondaryFooterButton(
                                label = viewerStringResource("theme_studio_action_export_json", "Export JSON"),
                                tag = "theme_studio_export",
                                onClick = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onExportJson()
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            StudioSecondaryFooterButton(
                                label = viewerStringResource("theme_studio_action_import", "Import"),
                                tag = "theme_studio_import",
                                onClick = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onImportJson()
                                },
                                modifier = Modifier.weight(1f),
                            )
                            StudioSecondaryFooterButton(
                                label = viewerStringResource("theme_studio_action_reset", "Reset"),
                                tag = "theme_studio_reset",
                                onClick = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    onReset()
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioSecondaryFooterButton(
    label: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val shape = LocalLinkpointLook.current.tileShape

    ThemedSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainer,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .semantics { role = Role.Button }
            .testTag(tag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * In-sheet color picker dialog with HSV sliders, quick preset swatches, and direct
 * `#RGB` / `#RRGGBB` hex editing. Emits live updates immediately on valid changes
 * and reverts to [initialHex] when cancelled or dismissed without tapping Done.
 */
@Composable
fun TokenColorPickerDialog(
    token: EditableThemeToken,
    initialHex: String,
    onColorChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onCancel: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val originalHex = remember(token.key) { CustomThemeCodec.normalizeHexColor(initialHex) }
    val initialColor = remember(originalHex, cs.surface) {
        CustomThemeCodec.parseHexToColor(originalHex) ?: cs.surface
    }
    val initialHsv = remember(initialColor) { colorToHsv(initialColor) }
    var hue by remember(token.key) { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember(token.key) { mutableFloatStateOf(initialHsv[1]) }
    var value by remember(token.key) { mutableFloatStateOf(initialHsv[2]) }
    var hexText by remember(token.key) { mutableStateOf(originalHex) }
    var hexInvalid by remember(token.key) { mutableStateOf(false) }

    val currentColor = hsvToColor(hue, saturation, value)

    val handleCancel: () -> Unit = {
        if (onCancel != null) {
            onCancel()
        } else {
            onColorChange(originalHex)
            onDismiss()
        }
    }

    fun applyHsv(nextH: Float, nextS: Float, nextV: Float) {
        hue = nextH
        saturation = nextS
        value = nextV
        val nextHex = CustomThemeCodec.colorToHex(hsvToColor(nextH, nextS, nextV))
        hexText = nextHex
        hexInvalid = false
        onColorChange(nextHex)
    }

    ThemedAlertDialog(
        onDismissRequest = handleCancel,
        title = {
            val contentCs = MaterialTheme.colorScheme
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val swatchShape = LocalLinkpointLook.current.swatchShape
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(swatchShape)
                        .background(currentColor)
                        .themedBorder(
                            color = contentCs.outlineVariant,
                            shape = swatchShape,
                            allowOnTonal = true,
                        ),
                )
                Column {
                    Text(
                        text = stringResource(token.labelRes),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = token.key,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            val frostedCs = MaterialTheme.colorScheme
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = hexText,
                    onValueChange = { input ->
                        hexText = input
                        val trimmed = input.trim()
                        if (CustomThemeCodec.isValidHexColor(trimmed)) {
                            val normalized = CustomThemeCodec.normalizeHexColor(trimmed)
                            val parsed = CustomThemeCodec.parseHexToColor(normalized)
                            if (parsed != null) {
                                val hsv = colorToHsv(parsed)
                                hue = hsv[0]
                                saturation = hsv[1]
                                value = hsv[2]
                                hexInvalid = false
                                onColorChange(normalized)
                            }
                        } else {
                            hexInvalid = true
                        }
                    },
                    label = { Text(viewerStringResource("theme_studio_color_picker_hex_label", "Hex color")) },
                    singleLine = true,
                    isError = hexInvalid,
                    errorMessage = if (hexInvalid) viewerStringResource("theme_studio_color_picker_hex_error", "Use #RGB or #RRGGBB") else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("color_picker_hex_input"),
                )

                ColorChannelSlider(
                    label = viewerStringResource("theme_studio_color_picker_hue", "Hue"),
                    valueText = "${hue.roundToInt()}°",
                    value = hue,
                    valueRange = 0f..360f,
                    onValueChange = { applyHsv(it, saturation, value) },
                )
                ColorChannelSlider(
                    label = viewerStringResource("theme_studio_color_picker_saturation", "Saturation"),
                    valueText = "${(saturation * 100f).roundToInt()}%",
                    value = saturation,
                    valueRange = 0f..1f,
                    onValueChange = { applyHsv(hue, it, value) },
                )
                ColorChannelSlider(
                    label = viewerStringResource("theme_studio_color_picker_brightness", "Brightness"),
                    valueText = "${(value * 100f).roundToInt()}%",
                    value = value,
                    valueRange = 0f..1f,
                    onValueChange = { applyHsv(hue, saturation, it) },
                )

                val normalizedCurrentHex = CustomThemeCodec.colorToHex(currentColor)
                val swatchShape = LocalLinkpointLook.current.swatchShape
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    for (rowSwatches in QUICK_PICKER_SWATCHES.chunked(4)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            for (swatch in rowSwatches) {
                                val presetColor = CustomThemeCodec.parseHexToColor(swatch.hex) ?: frostedCs.surface
                                val swatchDescription = viewerStringResource(
                                    "theme_studio_swatch_cd",
                                    "Select %1\$s (%2\$s)",
                                    stringResource(swatch.nameRes),
                                    swatch.hex,
                                )
                                val isSelected = normalizedCurrentHex.equals(swatch.hex, ignoreCase = true)
                                val swatchInteractionSource = remember { MutableInteractionSource() }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .widthIn(min = 48.dp)
                                        .heightIn(min = 48.dp)
                                        .clip(swatchShape)
                                        .themedInteractiveState(
                                            interactionSource = swatchInteractionSource,
                                            shape = swatchShape,
                                        )
                                        .semantics {
                                            contentDescription = swatchDescription
                                            selected = isSelected
                                        }
                                        .audioClickable(
                                            interactionSource = swatchInteractionSource,
                                            indication = LocalIndication.current,
                                            role = Role.Button,
                                            sound = UiInteractionSound.SELECTION_TICK,
                                        ) {
                                            val hsv = colorToHsv(presetColor)
                                            applyHsv(hsv[0], hsv[1], hsv[2])
                                        }
                                        .testTag("color_picker_swatch_${swatch.hex.removePrefix("#").lowercase(Locale.ROOT)}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val look = LocalLinkpointLook.current
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(32.dp)
                                            .clip(swatchShape)
                                            .background(presetColor)
                                            .themedBorder(
                                                color = if (isSelected) frostedCs.primary else frostedCs.outlineVariant,
                                                width = if (isSelected) look.emphasisBorderWidth(2.dp) else look.controlBorderWidth,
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
        },
        dismissButton = {
            ThemedButton(
                onClick = handleCancel,
                variant = ThemedButtonVariant.TEXT,
                contentPadding = LocalLinkpointDensity.current.rowContentPadding,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("color_picker_cancel"),
            ) {
                Text(viewerStringResource("theme_studio_color_picker_cancel", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                contentPadding = LocalLinkpointDensity.current.rowContentPadding,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("color_picker_done"),
            ) {
                Text(viewerStringResource("theme_studio_color_picker_done", "Done"))
            }
        },
    )
}

@Composable
private fun ColorChannelSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    ThemedLabeledSlider(
        label = label,
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        valueFormatter = { valueText },
    )
}

private fun colorToHsv(color: Color): FloatArray {
    val r = color.red.coerceIn(0f, 1f)
    val g = color.green.coerceIn(0f, 1f)
    val b = color.blue.coerceIn(0f, 1f)
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC

    val h = when {
        delta <= 1e-6f -> 0f
        maxC == r -> (60f * (((g - b) / delta) % 6f) + 360f) % 360f
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }
    val s = if (maxC <= 1e-6f) 0f else delta / maxC
    return floatArrayOf(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), maxC.coerceIn(0f, 1f))
}

private fun hsvToColor(h: Float, s: Float, v: Float): Color {
    val hue = ((h % 360f) + 360f) % 360f
    val sat = s.coerceIn(0f, 1f)
    val valComp = v.coerceIn(0f, 1f)
    val c = valComp * sat
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = valComp - c
    val (r1, g1, b1) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f,
    )
}
