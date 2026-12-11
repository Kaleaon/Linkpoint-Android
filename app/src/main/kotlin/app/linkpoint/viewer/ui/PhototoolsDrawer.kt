package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PanoramaPhotosphere
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.viewer.PhototoolsSection
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * **Phototools Studio** floating/docked drawer offering a 3-section studio workflow
 * (`Camera`, `Look & Grade`, `Sky`) with persistent camera bookmarks and look presets,
 * live EEP sky presets and sun angles preserved across drawer closes / Hide HUD,
 * wide FOV (`10°..150°`), camera roll (`-180°..+180°`), Filament 3-way color grading,
 * 2D JPEG/PNG snapshots, direct SL Inventory snapshot upload, and 360-degree equirectangular
 * panoramic snapshots (`GPano` XMP). Adapts to all Linkpoint Layout Packs.
 */
@Composable
fun PhototoolsDrawer(
    host: ViewerHost,
    cameraRig: CameraRig?,
    capturing: Boolean = false,
    captureStatus: String? = null,
    selectedFormat: SnapshotFormat = SnapshotFormat.JPEG,
    selectedResolution: SnapshotResolution = SnapshotResolution.NATIVE,
    onSelectFormat: (SnapshotFormat) -> Unit = {},
    onSelectResolution: (SnapshotResolution) -> Unit = {},
    onCapture2d: () -> Unit = {},
    onUploadSnapshotToSl: () -> Unit = {},
    onCapture360: () -> Unit = {},
    onOpenEepEditor: () -> Unit = {},
    onHideHud: () -> Unit = {},
    onCameraChanged: () -> Unit = {},
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val bookmarks by host.cameraBookmarks.collectAsState()
    val savedLookPresets by host.savedLookPresets.collectAsState()
    val phototoolsSky by host.phototoolsSkyState.collectAsState()
    val auroraSettings by host.auroraSettings.collectAsState()
    val weatherSettings by host.weatherSettings.collectAsState()
    val cinematicLook by host.cinematicLook.collectAsState()
    val glowOn by host.glowOn.collectAsState()
    val renderBackendStatus by host.renderBackendStatus.collectAsState()
    val rlvaEnabled by host.rlvaEnabled.collectAsState()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsState()
    val envLockedByRlva =
        remember(rlvaEnabled, rlvaRestrictions) {
            rlvaEnabled && !host.session.rlva.canSetEnvironment()
        }
    val cs = MaterialTheme.colorScheme

    val isGlesActive = renderBackendStatus.activeBackend == RenderEngineBackend.OPENGL_ES
    val activeSection = phototoolsSky.activeSection
    val activePreset = phototoolsSky.activePreset
    val sunAzimuthDeg = phototoolsSky.sunAzimuthDeg
    val sunElevationDeg = phototoolsSky.sunElevationDeg

    var fovDeg by remember(cameraRig) { mutableFloatStateOf(cameraRig?.fovDegrees ?: CameraRig.DEFAULT_FOV_DEGREES) }
    var rollDeg by remember(cameraRig) { mutableFloatStateOf(cameraRig?.rollDegrees ?: 0f) }
    var camMode by remember(cameraRig) { mutableStateOf(cameraRig?.mode ?: CameraMode.ORBIT) }
    var savingLookInline by remember { mutableStateOf(false) }
    var newLookName by remember { mutableStateOf("") }

    fun applyCustomSun(
        azimuthDeg: Float,
        elevationDeg: Float,
        base: Sky = Env.DEFAULT_SKY,
    ) {
        val sky =
            buildPhototoolsSky(
                base = base,
                azimuthDeg = azimuthDeg.toDouble(),
                elevationDeg = elevationDeg.toDouble(),
            )
        host.session.setFixedEnvironment(sky, Env.DEFAULT_WATER)
    }

    ThemedToolPanel(
        title = "Phototools Studio",
        subtitle = captureStatus ?: "EEP Lighting · Camera Rig · 2D & 360° Snapshots",
        accentColor = cs.secondary,
        onClose = onClose,
        modifier = modifier.testTag("phototools_drawer"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 3-section segmented bar (Camera | Look & Grade | Sky)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = cs.onSurface.copy(alpha = 0.06f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(4.dp)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (section in PhototoolsSection.entries) {
                        val selected = activeSection == section
                        Box(
                            modifier =
                            Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 44.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    if (selected) cs.primaryContainer else cs.surface.copy(alpha = 0f),
                                ).selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    onClick = { host.setPhototoolsSection(section) },
                                ).testTag("phototools_tab_${section.name.lowercase()}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = section.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            if (!captureStatus.isNullOrBlank()) {
                Text(
                    text = captureStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }

            // Scrollable section controls
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 370.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (activeSection) {
                    PhototoolsSection.CAMERA -> {
                        if (cameraRig != null) {
                            ThemedSectionTitle("Camera Framing & Presets")
                            Row(
                                modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (m in CameraMode.entries) {
                                    FilterChip(
                                        selected = camMode == m,
                                        onClick = {
                                            camMode = m
                                            cameraRig.mode = m
                                            onCameraChanged()
                                        },
                                        label = { Text(m.label) },
                                        modifier = Modifier.testTag("phototools_cam_${m.name.lowercase()}"),
                                    )
                                }
                            }

                            ThemedLabeledSlider(
                                label = "Field of View",
                                value = fovDeg,
                                onValueChange = {
                                    val clamped = CameraRig.clampFovDegrees(it)
                                    fovDeg = clamped
                                    cameraRig.fovDegrees = clamped
                                    onCameraChanged()
                                },
                                valueRange = CameraRig.MIN_FOV_DEGREES..CameraRig.MAX_FOV_DEGREES,
                                unit = SliderValueUnit.DEGREES,
                                sliderModifier = Modifier.testTag("phototools_fov_slider"),
                            )

                            ThemedLabeledSlider(
                                label = "Camera Roll",
                                value = rollDeg,
                                onValueChange = {
                                    val clamped = CameraRig.clampRollDegrees(it)
                                    rollDeg = clamped
                                    cameraRig.rollDegrees = clamped
                                    onCameraChanged()
                                },
                                valueRange = CameraRig.MIN_ROLL_DEGREES..CameraRig.MAX_ROLL_DEGREES,
                                unit = SliderValueUnit.DEGREES,
                                valueFormatter = { v -> formatSignedDegrees(v) },
                                sliderModifier = Modifier.testTag("phototools_roll_slider"),
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                ThemedHudChip(
                                    label = "Save Preset",
                                    icon = Icons.Filled.BookmarkAdd,
                                    onClick = {
                                        val idx = bookmarks.size + 1
                                        val fovLabel = "${fovDeg.roundToInt()}°"
                                        val rollLabel = formatSignedDegrees(rollDeg)
                                        host.addCameraBookmark(
                                            CameraBookmark(
                                                id = UUID.randomUUID().toString(),
                                                name = "Shot #$idx ($fovLabel, $rollLabel)",
                                                yaw = cameraRig.yaw,
                                                pitch = cameraRig.pitch,
                                                distance = cameraRig.distance,
                                                fovDegrees = cameraRig.fovDegrees,
                                                mode = cameraRig.mode,
                                                focusTarget = cameraRig.focusTarget,
                                                freeOffset = cameraRig.freeOffset,
                                                rollDegrees = cameraRig.rollDegrees,
                                            ),
                                        )
                                    },
                                    modifier = Modifier.weight(1f).testTag("phototools_save_bookmark"),
                                )
                                ThemedHudChip(
                                    label = "Reset Cam",
                                    icon = Icons.Filled.RestartAlt,
                                    onClick = {
                                        cameraRig.resetToDefault(host.session.bodyYawRadians)
                                        cameraRig.fovDegrees = CameraRig.DEFAULT_FOV_DEGREES
                                        cameraRig.rollDegrees = 0f
                                        fovDeg = CameraRig.DEFAULT_FOV_DEGREES
                                        rollDeg = 0f
                                        camMode = cameraRig.mode
                                        onCameraChanged()
                                    },
                                    modifier = Modifier.weight(1f).testTag("phototools_reset_cam"),
                                )
                            }

                            if (bookmarks.isNotEmpty()) {
                                ThemedSectionTitle("Saved Camera Presets")
                                for (b in bookmarks) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = cs.onSurface.copy(alpha = 0.05f),
                                        border = BorderStroke(1.dp, cs.onSurface.copy(alpha = 0.08f)),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .padding(start = 12.dp, end = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(
                                                modifier =
                                                Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .clickable {
                                                        cameraRig.applyBookmark(b)
                                                        fovDeg = cameraRig.fovDegrees
                                                        rollDeg = cameraRig.rollDegrees
                                                        camMode = cameraRig.mode
                                                        onCameraChanged()
                                                    },
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Bookmark,
                                                    contentDescription = null,
                                                    tint = cs.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Text(
                                                    text = b.name,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = cs.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            IconButton(
                                                onClick = { host.removeCameraBookmark(b.name) },
                                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Delete,
                                                    contentDescription = "Delete ${b.name}",
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                        }

                        // Export & 360° Capture Options
                        ThemedSectionTitle("Capture & Export")
                        Row(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SnapshotFormat.entries.forEach { fmt ->
                                    FilterChip(
                                        selected = selectedFormat == fmt,
                                        onClick = { onSelectFormat(fmt) },
                                        label = { Text(fmt.label) },
                                        modifier = Modifier.testTag("phototools_fmt_${fmt.name.lowercase()}"),
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                SnapshotResolution.entries.forEach { res ->
                                    FilterChip(
                                        selected = selectedResolution == res,
                                        onClick = { onSelectResolution(res) },
                                        label = { Text(res.label) },
                                        modifier = Modifier.testTag("phototools_res_${res.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedHudChip(
                                label = if (capturing) "Stitching…" else "360° Pano",
                                icon = Icons.Filled.PanoramaPhotosphere,
                                active = true,
                                accent = cs.tertiary,
                                onClick = { if (!capturing) onCapture360() },
                                modifier = Modifier.weight(1f).testTag("phototools_capture_360"),
                            )
                            ThemedHudChip(
                                label = if (capturing) "Uploading…" else "Upload to SL",
                                icon = Icons.Filled.CloudUpload,
                                onClick = { if (!capturing) onUploadSnapshotToSl() },
                                modifier = Modifier.weight(1f).testTag("phototools_upload_sl"),
                            )
                        }
                    }

                    PhototoolsSection.LOOK_GRADE -> {
                        if (isGlesActive) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = cs.tertiaryContainer.copy(alpha = 0.22f),
                                border = BorderStroke(1.dp, cs.tertiary.copy(alpha = 0.45f)),
                                modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .testTag("phototools_gles_notice"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Info,
                                        contentDescription = null,
                                        tint = cs.tertiary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = stringResource(R.string.world_phototools_gles_notice),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurface,
                                    )
                                }
                            }
                        }

                        ThemedSectionTitle("Saved Look Presets")
                        Row(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.selectableGroup(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                for (filter in PhotoLookFilter.entries) {
                                    FilterChip(
                                        selected = cinematicLook.lookFilter == filter,
                                        onClick = { host.updateCinematicLook(cinematicLook.copy(lookFilter = filter)) },
                                        label = { Text(filter.label) },
                                        modifier = Modifier.testTag("phototools_look_${filter.name.lowercase()}"),
                                    )
                                }
                                for (preset in savedLookPresets) {
                                    FilterChip(
                                        selected = cinematicLook == preset.settings,
                                        onClick = { host.applyLookPreset(preset) },
                                        label = { Text(preset.name) },
                                        trailingIcon = {
                                            Icon(
                                                imageVector = Icons.Filled.Close,
                                                contentDescription = "Delete ${preset.name}",
                                                modifier =
                                                Modifier
                                                    .size(16.dp)
                                                    .clickable { host.removeLookPreset(preset.id) },
                                            )
                                        },
                                        modifier = Modifier.testTag("phototools_saved_look_${preset.id}"),
                                    )
                                }
                            }
                            ThemedHudChip(
                                label = "Save Look",
                                icon = Icons.Filled.Add,
                                onClick = {
                                    if (!savingLookInline) {
                                        newLookName = "My Look #${savedLookPresets.size + 1}"
                                        savingLookInline = true
                                    } else {
                                        savingLookInline = false
                                    }
                                },
                                modifier = Modifier.testTag("phototools_save_look"),
                            )
                            ThemedHudChip(
                                label = "Reset Look",
                                icon = Icons.Filled.RestartAlt,
                                onClick = { host.resetCinematicLook() },
                                modifier = Modifier.testTag("phototools_reset_cinematic"),
                            )
                        }

                        if (savingLookInline) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = newLookName,
                                    onValueChange = { newLookName = it.take(48) },
                                    singleLine = true,
                                    label = { Text(stringResource(R.string.world_phototools_look_preset_name)) },
                                    modifier =
                                    Modifier
                                        .weight(1f)
                                        .worldTextInputFocus(host.worldInput)
                                        .testTag("phototools_save_look_input"),
                                )
                                ThemedHudChip(
                                    label = "Save",
                                    active = true,
                                    onClick = {
                                        if (newLookName.isNotBlank()) {
                                            host.saveLookPreset(newLookName, cinematicLook)
                                            savingLookInline = false
                                        }
                                    },
                                    modifier = Modifier.testTag("phototools_save_look_confirm"),
                                )
                            }
                        }

                        ThemedLabeledSlider(
                            label = "Temperature",
                            value = cinematicLook.temperature,
                            onValueChange = { host.updateCinematicLook(cinematicLook.copy(temperature = it)) },
                            valueRange = -1f..1f,
                            valueFormatter = { v -> formatSignedTwoDecimals(v) },
                            sliderModifier = Modifier.testTag("phototools_temperature"),
                        )
                        ThemedLabeledSlider(
                            label = "Tint",
                            value = cinematicLook.tint,
                            onValueChange = { host.updateCinematicLook(cinematicLook.copy(tint = it)) },
                            valueRange = -1f..1f,
                            valueFormatter = { v -> formatSignedTwoDecimals(v) },
                            sliderModifier = Modifier.testTag("phototools_tint"),
                        )

                        // 3-Way Color Balance Group
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = cs.onSurface.copy(alpha = 0.04f),
                            border = BorderStroke(1.dp, cs.onSurface.copy(alpha = 0.08f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.world_phototools_three_way_color_balance),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                                ThemedLabeledSlider(
                                    label = "Shadows",
                                    value = cinematicLook.shadowsBalance,
                                    onValueChange = {
                                        host.updateCinematicLook(
                                            cinematicLook.copy(shadowsBalance = it),
                                        )
                                    },
                                    valueRange = -1f..1f,
                                    valueFormatter = { v -> formatSignedTwoDecimals(v) },
                                    sliderModifier = Modifier.testTag("phototools_shadows_balance"),
                                )
                                ThemedLabeledSlider(
                                    label = "Midtones",
                                    value = cinematicLook.midtonesBalance,
                                    onValueChange = {
                                        host.updateCinematicLook(
                                            cinematicLook.copy(midtonesBalance = it),
                                        )
                                    },
                                    valueRange = -1f..1f,
                                    valueFormatter = { v -> formatSignedTwoDecimals(v) },
                                    sliderModifier = Modifier.testTag("phototools_midtones_balance"),
                                )
                                ThemedLabeledSlider(
                                    label = "Highlights",
                                    value = cinematicLook.highlightsBalance,
                                    onValueChange = {
                                        host.updateCinematicLook(
                                            cinematicLook.copy(highlightsBalance = it),
                                        )
                                    },
                                    valueRange = -1f..1f,
                                    valueFormatter = { v -> formatSignedTwoDecimals(v) },
                                    sliderModifier = Modifier.testTag("phototools_highlights_balance"),
                                )
                            }
                        }

                        Row(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (tm in ToneMapperCurve.entries) {
                                FilterChip(
                                    selected = cinematicLook.toneMapper == tm,
                                    onClick = { host.updateCinematicLook(cinematicLook.copy(toneMapper = tm)) },
                                    label = { Text(stringResource(R.string.world_phototools_tone, tm.label)) },
                                    modifier = Modifier.testTag("phototools_tone_${tm.name.lowercase()}"),
                                )
                            }
                        }
                        ThemedLabeledSlider(
                            label = "Exposure",
                            value = cinematicLook.exposureEv,
                            onValueChange = { host.updateCinematicLook(cinematicLook.copy(exposureEv = it)) },
                            valueRange = -2.0f..2.0f,
                            valueFormatter = { v -> String.format(Locale.US, "%+.2f EV", v) },
                            sliderModifier = Modifier.testTag("phototools_exposure"),
                        )
                        ThemedLabeledSlider(
                            label = "Contrast",
                            value = cinematicLook.contrast,
                            onValueChange = { host.updateCinematicLook(cinematicLook.copy(contrast = it)) },
                            valueRange = 0.5f..1.6f,
                            unit = SliderValueUnit.MULTIPLIER,
                            sliderModifier = Modifier.testTag("phototools_contrast"),
                        )
                        ThemedLabeledSlider(
                            label = "Saturation",
                            value = cinematicLook.saturation,
                            onValueChange = { host.updateCinematicLook(cinematicLook.copy(saturation = it)) },
                            valueRange = 0f..1.8f,
                            unit = SliderValueUnit.MULTIPLIER,
                            sliderModifier = Modifier.testTag("phototools_saturation"),
                        )
                        ThemedSwitchRow(
                            title = "Depth of Field (Bokeh)",
                            summary =
                            if (isGlesActive) {
                                "Requires Filament renderer"
                            } else {
                                "Real-time Filament lens blur for portraits"
                            },
                            checked = cinematicLook.dofEnabled,
                            onCheckedChange = { host.updateCinematicLook(cinematicLook.copy(dofEnabled = it)) },
                            modifier = Modifier.testTag("phototools_dof_switch"),
                        )
                        if (cinematicLook.dofEnabled) {
                            ThemedLabeledSlider(
                                label = "Focus Distance",
                                value = cinematicLook.dofFocusDistanceMeters,
                                onValueChange = {
                                    host.updateCinematicLook(
                                        cinematicLook.copy(dofFocusDistanceMeters = it),
                                    )
                                },
                                valueRange = 0.8f..40f,
                                unit = SliderValueUnit.METERS,
                                sliderModifier = Modifier.testTag("phototools_dof_focus"),
                            )
                            ThemedLabeledSlider(
                                label = "Aperture (f-stop)",
                                value = cinematicLook.dofApertureFStop,
                                onValueChange = { host.updateCinematicLook(cinematicLook.copy(dofApertureFStop = it)) },
                                valueRange = 1.4f..11f,
                                valueFormatter = { v -> String.format(Locale.US, "f/%.1f", v) },
                                sliderModifier = Modifier.testTag("phototools_dof_aperture"),
                            )
                        }
                        ThemedSwitchRow(
                            title = "Isolate Self Avatar Only",
                            summary = "Hide other avatars for clean studio portraits",
                            checked = cinematicLook.isolateSelfOnly,
                            onCheckedChange = { host.updateCinematicLook(cinematicLook.copy(isolateSelfOnly = it)) },
                            modifier = Modifier.testTag("phototools_isolate_self"),
                        )
                        Row(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (backdrop in StudioBackdropMode.entries) {
                                FilterChip(
                                    selected = cinematicLook.studioBackdrop == backdrop,
                                    onClick = {
                                        host.updateCinematicLook(
                                            cinematicLook.copy(studioBackdrop = backdrop),
                                        )
                                    },
                                    label = { Text(backdrop.label) },
                                    modifier = Modifier.testTag("phototools_backdrop_${backdrop.name.lowercase()}"),
                                )
                            }
                        }
                    }

                    PhototoolsSection.SKY -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedSectionTitle("EEP Sky & Lighting")
                            ThemedHudChip(
                                label = if (envLockedByRlva) "Locked (RLVa)" else "Full EEP Studio",
                                icon = Icons.Filled.Tune,
                                active = !envLockedByRlva,
                                onClick = { if (!envLockedByRlva) onOpenEepEditor() },
                                modifier = Modifier.testTag("phototools_open_eep_studio"),
                            )
                        }
                        if (envLockedByRlva) {
                            Text(
                                text = stringResource(R.string.world_phototools_rlva_env_locked),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.tertiary,
                                modifier = Modifier.testTag("phototools_rlva_env_locked"),
                            )
                        }
                        Row(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (preset in listOf("Region", "Midday", "Golden Hour", "Sunset", "Midnight")) {
                                FilterChip(
                                    selected = activePreset == preset,
                                    enabled = !envLockedByRlva,
                                    onClick = {
                                        if (envLockedByRlva) return@FilterChip
                                        when (preset) {
                                            "Region" -> {
                                                host.setPhototoolsSkyPreset("Region")
                                                host.session.clearFixedEnvironment()
                                            }

                                            "Midday" -> {
                                                host.setPhototoolsSkyPreset(
                                                    "Midday",
                                                    azimuthDeg = 20f,
                                                    elevationDeg = 76f,
                                                )
                                                host.session.setFixedEnvironment(middaySky(), Env.DEFAULT_WATER)
                                            }

                                            "Golden Hour" -> {
                                                host.setPhototoolsSkyPreset(
                                                    "Golden Hour",
                                                    azimuthDeg = 245f,
                                                    elevationDeg = 18f,
                                                )
                                                host.session.setFixedEnvironment(goldenHourSky(), Env.DEFAULT_WATER)
                                            }

                                            "Sunset" -> {
                                                host.setPhototoolsSkyPreset(
                                                    "Sunset",
                                                    azimuthDeg = 265f,
                                                    elevationDeg = 6f,
                                                )
                                                host.session.setFixedEnvironment(sunsetSky(), Env.DEFAULT_WATER)
                                            }

                                            "Midnight" -> {
                                                host.setPhototoolsSkyPreset(
                                                    "Midnight",
                                                    azimuthDeg = 180f,
                                                    elevationDeg = -28f,
                                                )
                                                host.session.setFixedEnvironment(midnightSky(), Env.DEFAULT_WATER)
                                            }
                                        }
                                    },
                                    label = { Text(preset) },
                                    modifier =
                                    Modifier.testTag(
                                        "phototools_eep_${preset.lowercase().replace(' ', '_')}",
                                    ),
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            ThemedLabeledSlider(
                                label = "Sun Azimuth",
                                value = sunAzimuthDeg,
                                onValueChange = {
                                    if (envLockedByRlva) return@ThemedLabeledSlider
                                    host.setPhototoolsCustomSun(it, sunElevationDeg)
                                    applyCustomSun(it, sunElevationDeg)
                                },
                                valueRange = 0f..360f,
                                unit = SliderValueUnit.DEGREES,
                                sliderModifier = Modifier.testTag("phototools_sun_azimuth"),
                            )
                            ThemedLabeledSlider(
                                label = "Sun Elevation",
                                value = sunElevationDeg,
                                onValueChange = {
                                    if (envLockedByRlva) return@ThemedLabeledSlider
                                    host.setPhototoolsCustomSun(sunAzimuthDeg, it)
                                    applyCustomSun(sunAzimuthDeg, it)
                                },
                                valueRange = -35f..88f,
                                unit = SliderValueUnit.DEGREES,
                                sliderModifier = Modifier.testTag("phototools_sun_elevation"),
                            )
                        }

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                        ThemedSectionTitle("Atmosphere & Aurora")
                        FilterChip(
                            selected = auroraSettings.skyAuroraForcePreview,
                            onClick = { host.setAuroraSkyForcePreview(!auroraSettings.skyAuroraForcePreview) },
                            label = { Text(stringResource(R.string.world_phototools_force_sky_aurora_preview)) },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("phototools_aurora_preview"),
                        )
                        ThemedLabeledSlider(
                            label = "God Rays",
                            value = auroraSettings.godRaysIntensity,
                            onValueChange = {
                                if (!auroraSettings.godRaysEnabled && it > 0.01f) {
                                    host.setAuroraGodRaysEnabled(true)
                                }
                                host.setAuroraGodRaysIntensity(it)
                            },
                            valueRange = 0f..1f,
                            unit = SliderValueUnit.PERCENT,
                            sliderModifier = Modifier.testTag("phototools_god_rays_slider"),
                        )
                        ThemedLabeledSlider(
                            label = "Sky Aurora",
                            value = auroraSettings.skyAuroraIntensity,
                            onValueChange = {
                                if (!auroraSettings.skyAuroraEnabled && it > 0.01f) {
                                    host.setAuroraSkyEnabled(true)
                                }
                                host.setAuroraSkyIntensity(it)
                            },
                            valueRange = 0f..1f,
                            unit = SliderValueUnit.PERCENT,
                            sliderModifier = Modifier.testTag("phototools_aurora_intensity"),
                        )
                        ThemedLabeledSlider(
                            label = "Fog Density",
                            value = auroraSettings.fogDensityMultiplier,
                            onValueChange = host::setAuroraFogDensityMultiplier,
                            valueRange = 0f..2f,
                            unit = SliderValueUnit.MULTIPLIER,
                            sliderModifier = Modifier.testTag("phototools_fog_density"),
                        )
                        ThemedLabeledSlider(
                            label = "Bloom Strength",
                            value = auroraSettings.bloomStrength,
                            onValueChange = host::setAuroraBloomStrength,
                            valueRange = 0f..1.5f,
                            enabled = glowOn,
                            unit = SliderValueUnit.MULTIPLIER,
                            sliderModifier = Modifier.testTag("phototools_bloom_strength"),
                        )

                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
                        ThemedSectionTitle("Aurora Dynamic Weather")
                        Row(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (preset in WeatherPreset.entries) {
                                FilterChip(
                                    selected = weatherSettings.preset == preset,
                                    onClick = { host.setWeatherPreset(preset) },
                                    label = { Text(preset.label) },
                                    modifier = Modifier.testTag("phototools_weather_${preset.name.lowercase()}"),
                                )
                            }
                        }
                        if (weatherSettings.preset != WeatherPreset.CLEAR) {
                            ThemedLabeledSlider(
                                label = "Precipitation Intensity",
                                value = weatherSettings.intensity,
                                onValueChange = { host.updateWeatherSettings(weatherSettings.copy(intensity = it)) },
                                valueRange = 0f..1f,
                                unit = SliderValueUnit.PERCENT,
                                sliderModifier = Modifier.testTag("phototools_weather_intensity"),
                            )
                            ThemedLabeledSlider(
                                label = "Wind Strength",
                                value = weatherSettings.windSpeed,
                                onValueChange = { host.updateWeatherSettings(weatherSettings.copy(windSpeed = it)) },
                                valueRange = 0f..1f,
                                unit = SliderValueUnit.PERCENT,
                                sliderModifier = Modifier.testTag("phototools_weather_wind"),
                            )
                            ThemedLabeledSlider(
                                label = "Lightning Activity",
                                value = weatherSettings.lightningFrequency,
                                onValueChange = {
                                    host.updateWeatherSettings(
                                        weatherSettings.copy(lightningFrequency = it),
                                    )
                                },
                                valueRange = 0f..1f,
                                unit = SliderValueUnit.PERCENT,
                                sliderModifier = Modifier.testTag("phototools_weather_lightning"),
                            )
                            ThemedSwitchRow(
                                title = "Indoor Roof Shelter Culling",
                                summary = "Hide precipitation under solid ceilings and underwater",
                                checked = weatherSettings.shelterCullingEnabled,
                                onCheckedChange = {
                                    host.updateWeatherSettings(weatherSettings.copy(shelterCullingEnabled = it))
                                },
                                modifier = Modifier.testTag("phototools_weather_shelter"),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
            }

            // Compact bottom capture footer (2D Photo + Hide HUD)
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedHudChip(
                    label = if (capturing) "Saving…" else "2D Photo",
                    icon = Icons.Filled.CameraAlt,
                    active = true,
                    onClick = { if (!capturing) onCapture2d() },
                    modifier = Modifier.weight(1f).testTag("phototools_capture_2d"),
                )
                ThemedHudChip(
                    label = "Hide HUD",
                    icon = Icons.Filled.VisibilityOff,
                    onClick = onHideHud,
                    modifier = Modifier.testTag("phototools_hide_hud"),
                )
            }
        }
    }
}

private fun formatSignedTwoDecimals(value: Float): String {
    val clean = if (kotlin.math.abs(value) < 0.005f) 0f else value
    return if (clean > 0f) {
        String.format(Locale.US, "+%.2f", clean)
    } else {
        String.format(Locale.US, "%.2f", clean)
    }
}

private fun formatSignedDegrees(value: Float): String {
    val rounded = value.roundToInt()
    return when {
        rounded > 0 -> "+$rounded°"
        else -> "$rounded°"
    }
}

internal fun buildPhototoolsSky(
    base: Sky,
    azimuthDeg: Double,
    elevationDeg: Double,
    sunlight: DoubleArray = base.sunlightColor,
    ambient: DoubleArray = base.ambient,
    blueHorizon: DoubleArray = base.blueHorizon,
    blueDensity: DoubleArray = base.blueDensity,
    hazeHorizon: Double = base.hazeHorizon,
    starBrightness: Double = base.starBrightness,
): Sky {
    val sunQ = Env.convertAzimuthAltitudeToQuat(Math.toRadians(azimuthDeg), Math.toRadians(elevationDeg))
    val moonQ = Env.convertAzimuthAltitudeToQuat(Math.toRadians(azimuthDeg + 180.0), Math.toRadians(-elevationDeg))
    return Sky(
        sunlightColor = sunlight,
        ambient = ambient,
        blueHorizon = blueHorizon,
        blueDensity = blueDensity,
        hazeHorizon = hazeHorizon,
        hazeDensity = base.hazeDensity,
        densityMultiplier = base.densityMultiplier,
        distanceMultiplier = base.distanceMultiplier,
        maxY = base.maxY,
        glow = base.glow,
        cloudShadow = base.cloudShadow,
        gamma = base.gamma,
        sunRotation = sunQ,
        moonRotation = moonQ,
        moonBrightness = base.moonBrightness,
        starBrightness = starBrightness,
        sunScale = base.sunScale,
        moonScale = base.moonScale,
        cloudColor = base.cloudColor,
        cloudPosDensity1 = base.cloudPosDensity1,
        cloudPosDensity2 = base.cloudPosDensity2,
        cloudScale = base.cloudScale,
        cloudScrollRate = base.cloudScrollRate,
        cloudVariance = base.cloudVariance,
        cloudId = base.cloudId,
        bloomId = base.bloomId,
        sunId = base.sunId,
        moonId = base.moonId,
        moistureLevel = base.moistureLevel,
        dropletRadius = base.dropletRadius,
        iceLevel = base.iceLevel,
        rainbowId = base.rainbowId,
        haloId = base.haloId,
        reflectionProbeAmbiance = base.reflectionProbeAmbiance,
    )
}

private fun middaySky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 20.0,
    elevationDeg = 76.0,
    sunlight = doubleArrayOf(0.95, 0.96, 1.0),
    ambient = doubleArrayOf(0.32, 0.34, 0.38),
    blueHorizon = doubleArrayOf(0.45, 0.56, 0.78),
    blueDensity = doubleArrayOf(0.22, 0.48, 0.84),
    hazeHorizon = 0.14,
    starBrightness = 0.0,
)

private fun goldenHourSky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 245.0,
    elevationDeg = 18.0,
    sunlight = doubleArrayOf(1.0, 0.72, 0.42),
    ambient = doubleArrayOf(0.28, 0.22, 0.20),
    blueHorizon = doubleArrayOf(0.88, 0.55, 0.34),
    blueDensity = doubleArrayOf(0.32, 0.42, 0.64),
    hazeHorizon = 0.34,
    starBrightness = 20.0,
)

private fun sunsetSky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 265.0,
    elevationDeg = 6.0,
    sunlight = doubleArrayOf(0.98, 0.44, 0.24),
    ambient = doubleArrayOf(0.22, 0.16, 0.22),
    blueHorizon = doubleArrayOf(0.84, 0.34, 0.28),
    blueDensity = doubleArrayOf(0.22, 0.24, 0.48),
    hazeHorizon = 0.46,
    starBrightness = 120.0,
)

private fun midnightSky(): Sky = buildPhototoolsSky(
    base = Env.DEFAULT_SKY,
    azimuthDeg = 180.0,
    elevationDeg = -28.0,
    sunlight = doubleArrayOf(0.08, 0.10, 0.16),
    ambient = doubleArrayOf(0.08, 0.10, 0.16),
    blueHorizon = doubleArrayOf(0.06, 0.09, 0.18),
    blueDensity = doubleArrayOf(0.04, 0.07, 0.16),
    hazeHorizon = 0.20,
    starBrightness = 500.0,
)
