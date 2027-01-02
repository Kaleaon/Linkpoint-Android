package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.SharedSpatialPinEntry
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.SpatialPinCategory
import app.linkpoint.core.scene.SpatialPinColor
import app.linkpoint.core.scene.SpatialPinLimits
import app.linkpoint.viewer.PendingSpatialPinImport
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedBorder
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

const val SPATIAL_PIN_BADGE_FILL_ALPHA: Float = 0.18f

/**
 * Pure-JVM WCAG non-text contrast (`look.chromeFloor`: `3.0:1` standard, `4.5:1` High Contrast)
 * calibration for spatial pin category badges.
 *
 * Calibrates [pinColor] against [containerSurface] (falling back to [colorScheme]'s `surface`
 * when transparent), the peak Frutiger Aero gloss-composited surface when [look.surfaceTreatment]
 * is [SurfaceTreatment.GLOSS], the active [frostedEnvelope] when [look.surfaceTreatment] is
 * [SurfaceTreatment.FROSTED], and the 18% tinted badge fill composited over each surface.
 * Preserves dark-surface presets unchanged whenever the raw [SpatialPinColor] already meets
 * [ResolvedLook.chromeFloor].
 */
fun resolveSpatialPinBadgeAccentColor(
    pinColor: SpatialPinColor,
    containerSurface: Color,
    colorScheme: ColorScheme,
    look: ResolvedLook,
    frostedEnvelope: List<Color> = look.frostedCardEnvelope,
): Color {
    val baseSurface = if (containerSurface == Color.Transparent || containerSurface.alpha <= 0f) {
        colorScheme.surface.copy(alpha = 1f)
    } else {
        containerSurface.copy(alpha = 1f)
    }
    val containerSurfaces = look.contrastBackdropsFor(
        baseSurface = baseSurface,
        colorScheme = colorScheme,
        highContrast = look.highContrast,
        specularHighlight = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
            ColorContrast.specularHighlightFor(colorScheme)
        } else {
            look.specularHighlight
        },
        frostedBackdrops = frostedEnvelope,
    )
    val minRatio = look.chromeFloor
    val rawAccent = Color(pinColor.argb).copy(alpha = 1f)
    var resolved = rawAccent
    var targetRatio = minRatio
    repeat(12) {
        val tintedFills = containerSurfaces.map { surface ->
            ColorContrast.blend(surface, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
        }
        val candidate = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawAccent,
            backgrounds = containerSurfaces + tintedFills,
            minRatio = targetRatio,
        )
        val candidateFills = containerSurfaces.map { surface ->
            ColorContrast.blend(surface, candidate, SPATIAL_PIN_BADGE_FILL_ALPHA)
        }
        val passes = (containerSurfaces + candidateFills).all { bg ->
            ColorContrast.contrastRatio(candidate, bg) >= minRatio
        }
        if (passes) {
            return candidate
        }
        if (candidate == resolved) {
            targetRatio += 0.05
        }
        resolved = candidate
    }
    val finalFills = containerSurfaces.map { surface ->
        ColorContrast.blend(surface, resolved, SPATIAL_PIN_BADGE_FILL_ALPHA)
    }
    if ((containerSurfaces + finalFills).all { ColorContrast.contrastRatio(resolved, it) >= minRatio }) {
        return resolved
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = rawAccent,
        backgrounds = containerSurfaces + finalFills,
        minRatio = minRatio + 0.1,
    )
}

fun spatialPinCategoryIcon(category: SpatialPinCategory): ImageVector = when (category) {
    SpatialPinCategory.PHOTO_SPOT -> LinkpointIcons.Media.Camera
    SpatialPinCategory.BUILD_NOTE -> LinkpointIcons.World.BuildTools
    SpatialPinCategory.LANDMARK -> LinkpointIcons.World.Compass
    SpatialPinCategory.GENERAL -> LinkpointIcons.Inventory.Notecard
}

@Composable
fun spatialPinColorLabel(color: SpatialPinColor): String = when (color) {
    SpatialPinColor.CYAN -> stringResource(ViewerResourceBridge.stringResByName("spatial_pin_color_cyan", "Cyan"))
    SpatialPinColor.AMBER -> stringResource(FeatureWorldToolsR.string.spatial_pin_color_amber)
    SpatialPinColor.VIOLET -> stringResource(ViewerResourceBridge.stringResByName("spatial_pin_color_violet", "Violet"))
    SpatialPinColor.EMERALD -> stringResource(FeatureWorldToolsR.string.spatial_pin_color_emerald)
    SpatialPinColor.ROSE -> stringResource(ViewerResourceBridge.stringResByName("spatial_pin_color_coral", "Coral"))
}

/**
 * Inspection bottom sheet for a saved [SpatialPin], matching the approved 3D spatial pin
 * detail sheet layout: title + category badge, region coordinates, field note, and
 * Set Waypoint / Share Pin / Edit / Delete actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpatialPinDetailSheet(
    pin: SpatialPin,
    regionPinCount: Int,
    onSetWaypoint: (SpatialPin) -> Unit,
    onSharePin: (SpatialPin) -> Unit,
    onExportRegionPack: (() -> Unit)? = null,
    onEdit: (SpatialPin) -> Unit,
    onDelete: (SpatialPin) -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmDelete by remember(pin.id) { mutableStateOf(false) }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = pin.title,
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
        modifier = Modifier.testTag("spatial_pin_detail_sheet"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val glassEnabled = LocalGlassEffectsEnabled.current
        val frostedEnvelope = if (glassEnabled) look.frostedCardEnvelope else emptyList()
        val accent = remember(pin.color, contentCs, look, frostedEnvelope) {
            resolveSpatialPinBadgeAccentColor(
                pinColor = pin.color,
                containerSurface = contentCs.surfaceContainerHigh,
                colorScheme = contentCs,
                look = look,
                frostedEnvelope = frostedEnvelope,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = look.densityTokens.screenPadding + look.densityTokens.textButtonHorizontalPadding,
                    vertical = look.densityTokens.cardPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            val categoryLabelText = spatialPinCategoryLabel(pin.category)
            val categoryStateLabel = stringResource(FeatureWorldToolsR.string.spatial_pin_category_label)
            AdaptiveCompactEntityHeader(
                horizontalSpacing = look.densityTokens.listSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
                leading = {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(look.badgeShape)
                            .background(
                                contentCs.themedSurfaceTint(
                                    tint = accent,
                                    alpha = SPATIAL_PIN_BADGE_FILL_ALPHA,
                                    opaqueFallback = ColorContrast.blend(contentCs.surfaceContainerHigh, accent, SPATIAL_PIN_BADGE_FILL_ALPHA),
                                ),
                            )
                            .themedBorder(width = look.emphasisBorderWidth(1.5.dp), color = accent, shape = look.badgeShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = spatialPinCategoryIcon(pin.category),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                title = {
                    Text(
                        text = pin.title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = contentCs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .linkpointHeading()
                            .testTag("spatial_pin_detail_title"),
                    )
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.spatial_pin_coords_format,
                            pin.regionName,
                            pin.x.roundToInt(),
                            pin.y.roundToInt(),
                            pin.z.roundToInt(),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("spatial_pin_detail_coords"),
                    )
                },
                trailing = {
                    ThemedStatusBadge(
                        label = categoryLabelText,
                        stateDescriptionText = categoryStateLabel,
                        surface = contentCs.surfaceContainerHigh,
                        modifier = Modifier.testTag("spatial_pin_detail_category"),
                    )
                },
            )

            Text(
                text = pin.note.ifBlank { stringResource(FeatureWorldToolsR.string.spatial_pin_no_note) },
                style = MaterialTheme.typography.bodyMedium,
                color = if (pin.note.isBlank()) contentCs.onSurfaceVariant else contentCs.onSurface,
                modifier = Modifier.testTag("spatial_pin_detail_note"),
            )

            ThemedFlowActionRow(
                horizontalSpacing = look.densityTokens.textButtonHorizontalPadding,
                verticalSpacing = look.densityTokens.textButtonHorizontalPadding,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = { onSetWaypoint(pin) },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("spatial_pin_set_waypoint_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.Navigation,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(look.densityTokens.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.spatial_pin_set_waypoint))
                }
                ThemedButton(
                    onClick = { onSharePin(pin) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("spatial_pin_share_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(look.densityTokens.compactSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("spatial_pin_share_pin", "Share Pin")))
                }
                ThemedIconButton(
                    onClick = { onEdit(pin) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("spatial_pin_edit_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(FeatureWorldToolsR.string.spatial_pin_edit_cd),
                    )
                }
                ThemedIconButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("spatial_pin_delete_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Trash,
                        contentDescription = stringResource(FeatureWorldToolsR.string.spatial_pin_delete_cd),
                        tint = contentCs.error,
                    )
                }
            }

            if (onExportRegionPack != null && regionPinCount > 1) {
                ThemedButton(
                    onClick = onExportRegionPack,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("spatial_pin_export_pack_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Share,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(look.densityTokens.compactSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("spatial_pin_export_pack", "Export Region Pack")))
                }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.spatial_pin_delete_confirm_title),
            message = stringResource(FeatureWorldToolsR.string.spatial_pin_delete_confirm_body, pin.title),
            confirmLabel = stringResource(FeatureWorldToolsR.string.spatial_pin_delete_action),
            onConfirm = {
                confirmDelete = false
                onDelete(pin)
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/**
 * Create or edit bottom sheet for dropping a new 3D spatial pin or updating an existing one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpatialPinEditorSheet(
    existingPin: SpatialPin?,
    regionName: String,
    x: Float,
    y: Float,
    z: Float,
    gridKey: String,
    onSave: (SpatialPin) -> Unit,
    onDismiss: () -> Unit,
    archetype: AdaptiveSheetArchetype = AdaptiveSheetArchetype.CONTENT_READER,
) {
    val look = LocalLinkpointLook.current
    val sheetKey = existingPin?.id?.toString() ?: "$regionName:${x.roundToInt()}:${y.roundToInt()}:${z.roundToInt()}"
    var title by rememberSaveable(sheetKey) { mutableStateOf(existingPin?.title.orEmpty()) }
    var note by rememberSaveable(sheetKey) { mutableStateOf(existingPin?.note.orEmpty()) }
    var category by rememberSaveable(sheetKey) { mutableStateOf(existingPin?.category ?: SpatialPinCategory.PHOTO_SPOT) }
    var color by rememberSaveable(sheetKey) { mutableStateOf(existingPin?.color ?: SpatialPinColor.CYAN) }
    val trimmedTitle = title.trim()
    val editorPaneTitle = stringResource(
        if (existingPin != null) FeatureWorldToolsR.string.spatial_pin_edit_title else FeatureWorldToolsR.string.spatial_pin_create_title,
    )

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = editorPaneTitle,
        scrollableBody = true,
        archetype = archetype,
        modifier = Modifier.testTag("spatial_pin_editor_sheet"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = look.densityTokens.screenPadding + look.densityTokens.textButtonHorizontalPadding,
                    vertical = look.densityTokens.cardPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Text(
                text = editorPaneTitle,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = contentCs.onSurface,
                modifier = Modifier.linkpointHeading(),
            )
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.spatial_pin_coords_format,
                    regionName,
                    x.roundToInt(),
                    y.roundToInt(),
                    z.roundToInt(),
                ),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
            )

            ThemedTextField(
                value = title,
                onValueChange = { if (it.length <= SpatialPinLimits.MAX_TITLE_LENGTH) title = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.spatial_pin_title_label)) },
                placeholder = { Text(stringResource(FeatureWorldToolsR.string.spatial_pin_title_placeholder)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("spatial_pin_title_input"),
            )

            ThemedTextField(
                value = note,
                onValueChange = { if (it.length <= SpatialPinLimits.MAX_NOTE_LENGTH) note = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.spatial_pin_note_label)) },
                placeholder = { Text(stringResource(FeatureWorldToolsR.string.spatial_pin_note_placeholder)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("spatial_pin_note_input"),
            )

            Text(
                text = stringResource(FeatureWorldToolsR.string.spatial_pin_category_label),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.linkpointHeading(),
            )
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
            ) {
                for (option in SpatialPinCategory.entries) {
                    val optionLabel = spatialPinCategoryLabel(option)
                    ThemedChip(
                        label = { Text(optionLabel) },
                        selected = category == option,
                        onClick = { category = option },
                        modifier = Modifier.testTag("spatial_pin_category_${option.wireKey}"),
                    )
                }
            }

            Text(
                text = stringResource(FeatureWorldToolsR.string.spatial_pin_color_label),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.linkpointHeading(),
            )
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = look.densityTokens.cardPadding,
                verticalSpacing = look.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                for (swatch in SpatialPinColor.entries) {
                    val isSelected = color == swatch
                    val swatchCd = spatialPinColorLabel(swatch)
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .semantics {
                                contentDescription = swatchCd
                                selected = isSelected
                            }
                            .themedAudioClickable(drawBorder = false, role = Role.RadioButton) { color = swatch }
                            .testTag("spatial_pin_color_${swatch.wireKey}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (isSelected) 30.dp else 24.dp)
                                .clip(look.badgeShape)
                                .background(Color(swatch.argb))
                                .themedBorder(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) contentCs.onSurface else contentCs.outlineVariant,
                                    shape = look.badgeShape,
                                    allowOnTonal = true,
                                ),
                        )
                    }
                }
            }

            AdaptiveCompactActionRow(
                spacing = look.densityTokens.listSpacing,
                primaryAction = { buttonModifier ->
                    ThemedButton(
                        onClick = onDismiss,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = buttonModifier.testTag("spatial_pin_editor_cancel"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.spatial_pin_cancel))
                    }
                },
                secondaryAction = { buttonModifier ->
                    ThemedButton(
                        onClick = {
                            val now = System.currentTimeMillis()
                            val saved = if (existingPin != null) {
                                existingPin.copy(
                                    title = trimmedTitle.ifEmpty { regionName },
                                    note = note.trim(),
                                    category = category,
                                    color = color,
                                    updatedAtEpochMs = now,
                                ).sanitized()
                            } else {
                                SpatialPin(
                                    id = UUID.randomUUID(),
                                    gridScope = gridKey,
                                    regionName = regionName,
                                    x = x,
                                    y = y,
                                    z = z,
                                    title = trimmedTitle.ifEmpty { regionName },
                                    note = note.trim(),
                                    category = category,
                                    color = color,
                                    createdAtEpochMs = now,
                                    updatedAtEpochMs = now,
                                ).sanitized()
                            }
                            onSave(saved)
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = trimmedTitle.isNotEmpty(),
                        modifier = buttonModifier.testTag("spatial_pin_editor_save"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.spatial_pin_save))
                    }
                },
            )
        }
    }
}

/**
 * Root-level confirmation sheet host for incoming `secondlife:///app/pin/...` and `pinpack/...`
 * URIs. Always requires explicit user confirmation before writing imported pins to [SpatialPinStore].
 */
@Composable
fun UriSpatialPinImportSheetHost(host: ViewerHost) {
    val pending by host.pendingSpatialPinImport.collectAsStateWithLifecycle()
    val importRequest = pending ?: return
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    UriSpatialPinImportSheet(
        pending = importRequest,
        onConfirmImport = {
            val count = host.confirmSpatialPinImport(importRequest)
            if (snackbarHostState != null) {
                val msg = if (count > 0) {
                    context.resources.getQuantityString(FeatureWorldToolsR.plurals.spatial_pin_import_success, count, count)
                } else {
                    context.getString(ViewerResourceBridge.stringResByName("async_state_error_default", "Something went wrong. Please try again."))
                }
                scope.launch {
                    val _ = snackbarHostState.showSnackbar(msg)
                }
            }
        },
        onDismiss = { host.dismissSpatialPinImport(importRequest) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UriSpatialPinImportSheet(
    pending: PendingSpatialPinImport,
    onConfirmImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val heading = pending.packTitle?.takeIf { it.isNotBlank() }
        ?: if (pending.pins.size == 1) {
            stringResource(FeatureWorldToolsR.string.spatial_pin_import_title_single)
        } else {
            pluralStringResource(
                ViewerResourceBridge.pluralResByName("spatial_pin_import_title_pack", "Import %1\$d Spatial Pin", "Import %1\$d Spatial Pins"),
                pending.pins.size,
                pending.pins.size,
            )
        }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = heading,
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("uri_spatial_pin_import_sheet"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = look.densityTokens.screenPadding + look.densityTokens.textButtonHorizontalPadding,
                    vertical = look.densityTokens.cardPadding,
                ),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Text(
                text = heading,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = contentCs.onSurface,
                modifier = Modifier
                    .linkpointHeading()
                    .testTag("uri_spatial_pin_import_title"),
            )
            pending.sourceLabel?.takeIf { it.isNotBlank() }?.let { src ->
                Text(
                    text = stringResource(FeatureWorldToolsR.string.spatial_pin_import_source, src),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                for (entry in pending.pins) {
                    SpatialPinImportPreviewRow(entry = entry)
                }
            }

            AdaptiveCompactActionRow(
                spacing = look.densityTokens.listSpacing,
                primaryAction = { buttonModifier ->
                    ThemedButton(
                        onClick = onDismiss,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = buttonModifier.testTag("uri_spatial_pin_import_cancel"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.spatial_pin_import_cancel))
                    }
                },
                secondaryAction = { buttonModifier ->
                    ThemedButton(
                        onClick = onConfirmImport,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = buttonModifier.testTag("uri_spatial_pin_import_confirm"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.spatial_pin_import_confirm))
                    }
                },
            )
        }
    }
}

@Composable
private fun SpatialPinImportPreviewRow(entry: SharedSpatialPinEntry) {
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        val contentCs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val glassEnabled = LocalGlassEffectsEnabled.current
        val cardSurface = if (look.cardSurface == Color.Transparent) contentCs.surface else look.cardSurface
        val frostedEnvelope = if (glassEnabled) look.frostedCardEnvelope else emptyList()
        val accent = remember(entry.color, cardSurface, contentCs, look, frostedEnvelope) {
            resolveSpatialPinBadgeAccentColor(
                pinColor = entry.color,
                containerSurface = cardSurface,
                colorScheme = contentCs,
                look = look,
                frostedEnvelope = frostedEnvelope,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(look.badgeShape)
                    .background(
                        contentCs.themedSurfaceTint(
                            tint = accent,
                            alpha = SPATIAL_PIN_BADGE_FILL_ALPHA,
                            opaqueFallback = ColorContrast.blend(cardSurface, accent, SPATIAL_PIN_BADGE_FILL_ALPHA),
                        ),
                    )
                    .themedBorder(width = look.emphasisBorderWidth(1.5.dp), color = accent, shape = look.badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = spatialPinCategoryIcon(entry.category),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.spatial_pin_coords_format,
                        entry.regionName,
                        entry.x.roundToInt(),
                        entry.y.roundToInt(),
                        entry.z.roundToInt(),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.note.isNotBlank()) {
                    Text(
                        text = entry.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

fun shareSpatialPinSlurl(
    context: android.content.Context,
    slurl: String,
    chooserTitle: String,
    launchShareIntent: ((Intent) -> Unit)? = null,
) {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, slurl)
    }
    if (launchShareIntent != null) {
        launchShareIntent(sendIntent)
    } else {
        val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val _ = runCatching { context.startActivity(chooser) }
    }
}

suspend fun copySpatialPinSlurlToClipboard(
    clipboard: androidx.compose.ui.platform.Clipboard,
    label: String,
    slurl: String,
) {
    clipboard.setClipEntry(ClipData.newPlainText(label, slurl).toClipEntry())
}
