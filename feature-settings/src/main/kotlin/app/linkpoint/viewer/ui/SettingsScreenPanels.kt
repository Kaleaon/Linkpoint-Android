package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.DisplayNameFormat
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseError
import app.linkpoint.core.tools.LovenseLocalTlsPolicy
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.resetRlvaSettingsForActiveAccount
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AccountScopeBanner
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionHeaderRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.resolveEffectiveTelemetryPaused
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
internal fun SettingsDisplayAccessibilityPanel(
    host: ViewerHost,
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
) {
    val compactDensityEnabled by host.compactDensityEnabled.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val desktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val telemetryPausedOverride by host.telemetryPausedOverride.collectAsStateWithLifecycle()
    val systemReducedMotion = rememberReducedMotionEnabled()
    val effectiveReducedMotion = reduceMotionEnabled || systemReducedMotion
    val telemetryPaused = resolveEffectiveTelemetryPaused(
        override = telemetryPausedOverride,
        reducedMotionEnabled = effectiveReducedMotion,
    )
    val pausedByReducedMotionDefault = telemetryPausedOverride == null && effectiveReducedMotion
    val colorVisionModeKey by host.colorVisionModeKey.collectAsStateWithLifecycle()
    val dyslexiaReadingModeEnabled by host.dyslexiaReadingModeEnabled.collectAsStateWithLifecycle()
    val colorVisionMode = ColorVisionMode.fromStorageKey(colorVisionModeKey)

    ThemedToolPanel(
        title = viewerStringResource("settings_display_accessibility_panel_title", "Display & Accessibility"),
        subtitle = settingsDisplayAccessibilitySubtitle(
            compactDensityEnabled = compactDensityEnabled,
            largeTypeEnabled = largeTypeEnabled,
            desktopFloatersEnabled = desktopFloatersEnabled,
            reduceMotionEnabled = reduceMotionEnabled,
            colorVisionMode = colorVisionMode,
            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
            telemetryPaused = telemetryPaused,
        ),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag(SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY),
    ) {
        ThemedSwitchRow(
            title = viewerStringResource("settings_compact_density_title", "Compact density mode"),
            summary =
            stringResource(
                if (compactDensityEnabled) {
                    ViewerResourceBridge.stringResByName("settings_compact_density_summary_on", "Enabled — tighter margins and list spacing across all layouts while keeping 48dp touch targets")
                } else {
                    ViewerResourceBridge.stringResByName("settings_compact_density_summary_off", "Layout default spacing — turn on for tighter margins and list spacing across all layouts")
                },
            ),
            checked = compactDensityEnabled,
            onCheckedChange = { enabled -> host.setCompactDensityEnabled(enabled) },
            modifier = Modifier.testTag("settings_compact_density_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_large_type_title", "Large type"),
            summary =
            stringResource(
                if (largeTypeEnabled) {
                    ViewerResourceBridge.stringResByName("settings_large_type_summary_on", "Enabled — scales body text to 18sp and raises small labels to 14sp across all layout packs")
                } else {
                    ViewerResourceBridge.stringResByName("settings_large_type_summary_off", "Default type scale — turn on for larger 18sp body text and 14sp small labels across all layout packs")
                },
            ),
            checked = largeTypeEnabled,
            onCheckedChange = { enabled -> host.setLargeTypeEnabled(enabled) },
            modifier = Modifier.testTag("settings_large_type_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_desktop_floaters_title", "Desktop floaters"),
            summary =
            stringResource(
                if (desktopFloatersEnabled) {
                    ViewerResourceBridge.stringResByName("settings_desktop_floaters_summary_on", "Show overlapping floating tool windows over the 3D world on 1440dp and wider screens")
                } else {
                    ViewerResourceBridge.stringResByName("settings_desktop_floaters_summary_off", "Use the two-pane split cockpit on 1440dp and wider screens")
                },
            ),
            checked = desktopFloatersEnabled,
            onCheckedChange = { enabled -> host.setDesktopFloatersEnabled(enabled) },
            modifier = Modifier.testTag("settings_desktop_floaters_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_reduce_motion", "Reduce motion"),
            summary =
            stringResource(
                if (reduceMotionEnabled) {
                    ViewerResourceBridge.stringResByName("settings_reduce_motion_enabled_summary", "Enabled — decorative branding and recovery animations snap to static frames immediately")
                } else {
                    ViewerResourceBridge.stringResByName("settings_reduce_motion_disabled_summary", "Follows Android Remove Animations setting; turn on to disable non-essential motion in Linkpoint")
                },
            ),
            checked = reduceMotionEnabled,
            onCheckedChange = { enabled -> host.setReduceMotionEnabled(enabled) },
            modifier = Modifier.testTag("settings_reduce_motion_toggle"),
        )
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_pause_live_telemetry_title),
            summary = stringResource(
                when {
                    pausedByReducedMotionDefault -> FeatureSettingsR.string.settings_pause_live_telemetry_summary_reduced_motion
                    telemetryPaused -> FeatureSettingsR.string.settings_pause_live_telemetry_summary_on
                    else -> FeatureSettingsR.string.settings_pause_live_telemetry_summary_off
                },
            ),
            checked = telemetryPaused,
            onCheckedChange = { paused -> host.setTelemetryPausedOverride(paused) },
            modifier = Modifier.testTag("settings_pause_live_telemetry_toggle"),
        )
        DisplayAccessibilityColorVisionSection(
            colorVisionMode = colorVisionMode,
            onSelectMode = { mode -> host.setColorVisionModeKey(mode.storageKey) },
        )
        DisplayAccessibilityDyslexiaSection(
            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
            onToggle = { enabled -> host.setDyslexiaReadingModeEnabled(enabled) },
        )
        FeatureSettingsHostBridge.host.VisualComfortSettingsSection(host = host)
    }
}

@Composable
internal fun SettingsLanguagePanel(
    host: ViewerHost,
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
) {
    val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
    val shareLanguageWithObjects by host.shareLanguageWithObjects.collectAsStateWithLifecycle()
    var showLanguagePicker by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val systemLocale = remember(context, configuration) {
        AppLocaleController.resolveSystemLocale(context)
    }
    val activeLanguageSummary = if (appLanguageTag.isBlank()) {
        viewerStringResource(
            "settings_language_system_default_summary",
            "System default (%1\$s)",
            AppLanguages.systemDefaultNativeName(systemLocale),
        )
    } else {
        AppLanguages.resolveActive(appLanguageTag, systemLocale).nativeName
    }
    ThemedToolPanel(
        title = viewerStringResource("settings_language_title", "Language"),
        subtitle = activeLanguageSummary,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_language_panel"),
    ) {
        ThemedButton(
            onClick = { showLanguagePicker = true },
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("settings_language_picker_button"),
            playInteractionSound = false,
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Language,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("settings_language_change_action", "Change language"))
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = viewerStringResource("settings_language_share_with_objects_title", "Share language with scripted objects"),
            summary = viewerStringResource("settings_language_share_with_objects_summary", "In-world HUDs and scripted objects can read your active language."),
            checked = shareLanguageWithObjects,
            onCheckedChange = { host.setShareLanguageWithObjects(it) },
            modifier = Modifier.testTag("settings_language_share_with_objects_toggle"),
        )
    }
    if (showLanguagePicker) {
        LanguagePickerSheet(host = host, onDismiss = { showLanguagePicker = false })
    }
}

@Composable
internal fun SettingsDisplayNamePanel(
    host: ViewerHost,
    accentColor: Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
) {
    val displayNameFormat by host.session.displayNameFormat.collectAsStateWithLifecycle()
    val currentFormatLabel =
        stringResource(
            when (displayNameFormat) {
                DisplayNameFormat.DISPLAY_NAME_ONLY -> {
                    ViewerResourceBridge.stringResByName("social_display_name_format_display_only", "Display Name only")
                }

                DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME -> {
                    ViewerResourceBridge.stringResByName("social_display_name_format_display_and_username", "Display Name (username)")
                }

                DisplayNameFormat.LEGACY_ONLY -> {
                    ViewerResourceBridge.stringResByName("social_display_name_format_legacy_only", "Legacy username only")
                }
            },
        )
    ThemedToolPanel(
        title = viewerStringResource("social_display_name_format_title", "Display Name Format"),
        subtitle = currentFormatLabel,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_display_name_panel"),
    ) {
        val options =
            listOf(
                DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME to
                    ViewerResourceBridge.stringResByName("social_display_name_format_display_and_username", "Display Name (username)"),
                DisplayNameFormat.DISPLAY_NAME_ONLY to ViewerResourceBridge.stringResByName("social_display_name_format_display_only", "Display Name only"),
                DisplayNameFormat.LEGACY_ONLY to ViewerResourceBridge.stringResByName("social_display_name_format_legacy_only", "Legacy username only"),
            )
        for ((fmt, labelRes) in options) {
            ThemedRadioRow(
                title = stringResource(labelRes),
                selected = displayNameFormat == fmt,
                onClick = { host.setDisplayNameFormat(fmt) },
                modifier = Modifier.testTag("settings_display_name_format_${fmt.name.lowercase()}"),
            )
        }
    }
}

@Composable
internal fun SettingsControlsPanel(
    host: ViewerHost,
    accentColor: Color,
    buttonShape: Shape,
    onOpenControls: () -> Unit,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
) {
    val settingsView = LocalView.current
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val worldHapticsEnabled by host.worldHapticsEnabled.collectAsStateWithLifecycle()
    val gamepadRumbleEnabled by host.gamepadRumbleEnabled.collectAsStateWithLifecycle()
    val worldHapticsIntensity by host.worldHapticsIntensity.collectAsStateWithLifecycle()
    val worldHapticsQuietMode by host.worldHapticsQuietMode.collectAsStateWithLifecycle()
    val inputCfg by host.worldInput.config.collectAsStateWithLifecycle()
    val connectedPads by host.worldInput.connectedGamepads.collectAsStateWithLifecycle()
    val presetName = stringResource(
        remember(inputCfg) { inputCfg.matchingGamepadPreset()?.labelRes }
            ?: ViewerResourceBridge.stringResByName("settings_graphics_game_mode_custom", "Custom"),
    )
    val jumpPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.JUMP_FLY_UP] ?: 0)
    val flyPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.TOGGLE_FLY] ?: 0)

    ThemedToolPanel(
        title = viewerStringResource("settings_controls_panel_title", "Controls & Input"),
        subtitle =
        if (connectedPads.isNotEmpty()) {
            viewerStringResource("settings_controls_subtitle_gamepad", "%1\$s · %2\$s Gamepad", connectedPads.first(), presetName)
        } else if (hapticsEnabled) {
            viewerStringResource("settings_controls_subtitle_haptics_active", "Tactile haptics active · %1\$s SL Controls", presetName)
        } else {
            viewerStringResource("settings_controls_subtitle_haptics_off", "Tactile haptics off · %1\$s SL Controls", presetName)
        },
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_controls_panel"),
    ) {
        ThemedSwitchRow(
            title = viewerStringResource("settings_tactile_haptic_feedback", "Tactile Haptic Feedback"),
            summary = stringResource(
                if (hapticsEnabled) {
                    ViewerResourceBridge.stringResByName("settings_tactile_haptics_enabled_summary", "Enabled — crisp touch feedback for 3D object picks, HUD taps, movement controls, and settings toggles (follows system haptic settings)")
                } else {
                    ViewerResourceBridge.stringResByName("settings_tactile_haptics_disabled_summary", "Disabled — no vibration feedback for 3D viewport or settings controls")
                },
            ),
            checked = hapticsEnabled,
            onCheckedChange = { enabled ->
                host.haptics.setHapticFeedbackEnabled(enabled)
                if (enabled) {
                    LinkpointHaptics.performToggle(settingsView, checked = true, enabled = true)
                }
            },
            modifier = Modifier.testTag("settings_haptics_toggle"),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_world_haptics_title", "World Event Haptics"),
            summary =
            stringResource(
                if (worldHapticsEnabled) {
                    ViewerResourceBridge.stringResByName("settings_world_haptics_summary_on", "Enabled — textured vibrations for collisions, teleports, L\$ payments, sitting, and landings")
                } else {
                    ViewerResourceBridge.stringResByName("settings_world_haptics_summary_off", "Disabled — in-world events will not trigger phone or controller vibrations")
                },
            ),
            checked = worldHapticsEnabled,
            onCheckedChange = { enabled -> host.haptics.setWorldHapticsEnabled(enabled) },
            enabled = hapticsEnabled,
            modifier = Modifier.testTag("settings_world_haptics_toggle"),
        )
        WorldAndBeatHapticsSettingsControls(
            haptics = host.haptics,
            hapticsEnabled = hapticsEnabled,
            worldHapticsEnabled = worldHapticsEnabled,
            gamepadRumbleEnabled = gamepadRumbleEnabled,
            worldHapticsIntensity = worldHapticsIntensity,
            worldHapticsQuietMode = worldHapticsQuietMode,
        )
        Text(
            text = viewerStringResource("shell_more_controller_l_stick_move_r", "Controller: L-Stick Move · R-Stick Camera · Jump %1\$s · Fly %2\$s", jumpPad, flyPad),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedButton(
            onClick = onOpenControls,
            shape = buttonShape,
            modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("settings_open_controls"),
            variant = ThemedButtonVariant.TONAL,
        ) {
            Icon(LinkpointIcons.System.Gamepad, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            Text(viewerStringResource("shell_more_visual_game_controller_key_mapping", "Visual Game Controller & Key Mapping (SL Defaults)"))
        }
    }
}

@Composable
internal fun SettingsLovensePanel(
    host: ViewerHost,
    state: SettingsScreenState,
    lovenseConfig: LovenseConfig,
    lovenseStatus: LovenseStatusSnapshot,
    lovenseSubtitle: String,
    accentColor: Color,
    buttonShape: Shape,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val lovenseScope = rememberCoroutineScope()

    ThemedToolPanel(
        title = viewerStringResource("settings_lovense_panel_title", "Lovense Haptics (Standard API)"),
        subtitle = lovenseSubtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_lovense_panel"),
    ) {
        ThemedSwitchRow(
            title = viewerStringResource("settings_lovense_enable_title", "Enable Lovense Standard API"),
            summary =
            if (lovenseConfig.enabled) {
                viewerStringResource("settings_lovense_enable_summary_on", "Relays consented OwnerSay haptic commands to Lovense Remote / Connect on your phone or LAN")
            } else {
                viewerStringResource("settings_lovense_enable_summary_off", "Off by default — no local network traffic and no Bluetooth permissions required")
            },
            checked = lovenseConfig.enabled,
            onCheckedChange = { host.setLovenseEnabled(it) },
            modifier = Modifier.testTag("settings_lovense_toggle"),
        )
        if (lovenseConfig.enabled) {
            ThemedTextField(
                value = state.lovenseHostText,
                onValueChange = { state.lovenseHostText = it },
                label = { Text(viewerStringResource("settings_lovense_host_label", "Companion Host (127.0.0.1 or LAN IP)")) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    capitalization = KeyboardCapitalization.None,
                ),
                modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("settings_lovense_host_field"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = state.lovenseHttpPortText,
                    onValueChange = { state.lovenseHttpPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text(viewerStringResource("settings_lovense_http_port_label", "HTTP Port")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier =
                    Modifier
                        .weight(1f)
                        .testTag("settings_lovense_http_port_field"),
                )
                ThemedTextField(
                    value = state.lovenseHttpsPortText,
                    onValueChange = { state.lovenseHttpsPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text(viewerStringResource("settings_lovense_https_port_label", "HTTPS Port")) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier =
                    Modifier
                        .weight(1f)
                        .testTag("settings_lovense_https_port_field"),
                )
            }
            ThemedSwitchRow(
                title = viewerStringResource("settings_lovense_https_title", "Use local .lovense.club HTTPS"),
                summary = viewerStringResource("settings_lovense_https_summary", "Uses scoped TLS only for loopback and private LAN *.lovense.club endpoints"),
                checked = lovenseConfig.useHttps,
                onCheckedChange = { useHttps ->
                    host.updateLovenseEndpoint(
                        host = state.lovenseHostText,
                        httpPort = state.lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                        httpsPort = state.lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                        useHttps = useHttps,
                    )
                },
                modifier = Modifier.testTag("settings_lovense_https_toggle"),
            )
            ThemedButton(
                onClick = {
                    val candidateHost = state.lovenseHostText.trim().ifBlank { LovenseConfig.DEFAULT_HOST }
                    if (!LovenseLocalTlsPolicy.isAllowedLocalEndpointHost(candidateHost)) {
                        state.lovenseFeedback =
                            ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_endpoint_host_invalid", "Host must be 127.0.0.1, localhost, or a private LAN IP / .lovense.club host."))
                    } else {
                        host.updateLovenseEndpoint(
                            host = candidateHost,
                            httpPort = state.lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                            httpsPort = state.lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                            useHttps = lovenseConfig.useHttps,
                        )
                        state.lovenseFeedback =
                            ctx.getString(
                                ViewerResourceBridge.stringResByName("settings_lovense_endpoint_saved", "Saved endpoint: %1\$s"),
                                LovenseLocalTlsPolicy.buildCommandUrl(
                                    host.lovenseConfig.value,
                                ),
                            )
                    }
                },
                shape = buttonShape,
                variant = ThemedButtonVariant.OUTLINED,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_lovense_save_endpoint_button"),
            ) {
                Text(viewerStringResource("settings_lovense_save_endpoint", "Save Endpoint"))
            }
            ThemedLabeledSlider(
                label = viewerStringResource("settings_lovense_intensity_cap_label", "Intensity Cap"),
                value = lovenseConfig.intensityCap.toFloat(),
                onValueChange = { host.setLovenseIntensityCap(it.roundToInt()) },
                sliderModifier = Modifier.testTag("settings_lovense_intensity_slider"),
                valueRange =
                LovenseConfig.MIN_INTENSITY_CAP.toFloat()..LovenseConfig.MAX_INTENSITY_CAP.toFloat(),
                steps = LovenseConfig.MAX_INTENSITY_CAP - LovenseConfig.MIN_INTENSITY_CAP - 1,
                unit = SliderValueUnit.INTEGER,
                valueFormatter = { v -> "${v.roundToInt()} / 20 (${v.roundToInt() * 5}%)" },
                summary = viewerStringResource("settings_lovense_intensity_cap_summary", "Clamps all scripted Function and Pattern motor levels to this ceiling"),
            )
            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    enabled = !state.lovenseBusy,
                    onClick = {
                        state.lovenseBusy = true
                        state.lovenseFeedback = ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_discovering", "Discovering toys…"))
                        lovenseScope.launch {
                            try {
                                val res = host.discoverLovenseToys()
                                state.lovenseFeedback = if (res.ok) {
                                    if (res.toys.isEmpty()) {
                                        ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_connected_no_toys", "Connected — no paired toys reported"))
                                    } else {
                                        ctx.resources.getQuantityString(
                                            ViewerResourceBridge.pluralResByName("settings_lovense_found_toys", "Found %1\$d toy: %2\$s", "Found %1\$d toys: %2\$s"),
                                            res.toys.size,
                                            res.toys.size,
                                            res.toys.joinToString { it.displayName },
                                        )
                                    }
                                } else {
                                    val reason = (res.error ?: LovenseError.CompanionUnreachable())
                                        .formatLocalized(ctx)
                                    ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_discovery_failed", "Discovery failed: %1\$s"), reason)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                state.lovenseFeedback = formatLovenseError(ctx, ViewerResourceBridge.stringResByName("settings_lovense_discovery_error", "Discovery error: %1\$s"), e)
                            } finally {
                                state.lovenseBusy = false
                            }
                        }
                    },
                    shape = buttonShape,
                    variant = ThemedButtonVariant.TONAL,
                    modifier =
                    itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_lovense_discover_button"),
                ) {
                    Text(viewerStringResource("settings_lovense_discover_toys", "Discover Toys"))
                }
                ThemedButton(
                    enabled = !state.lovenseBusy,
                    onClick = {
                        state.lovenseBusy = true
                        state.lovenseFeedback = ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_sending_pulse", "Sending test pulse…"))
                        lovenseScope.launch {
                            try {
                                val res = host.sendLovenseTestPulse()
                                state.lovenseFeedback = formatLovensePulseFeedback(ctx, res.ok, res.error)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                state.lovenseFeedback = formatLovenseError(ctx, ViewerResourceBridge.stringResByName("settings_lovense_pulse_error", "Test pulse error: %1\$s"), e)
                            } finally {
                                state.lovenseBusy = false
                            }
                        }
                    },
                    shape = buttonShape,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier =
                    itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_lovense_test_pulse_button"),
                ) {
                    Text(viewerStringResource("settings_lovense_test_pulse", "Test Pulse"))
                }
            }
            val statusLine = state.lovenseFeedback ?: lovenseStatus.lastErrorReason?.let { err ->
                viewerStringResource("settings_lovense_error_status", "Error: %1\$s", err.formatLocalized())
            }
            if (!statusLine.isNullOrBlank()) {
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (lovenseStatus.lastErrorReason != null) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
            if (lovenseStatus.toys.isNotEmpty()) {
                ThemedSectionTitle(
                    viewerStringResource(
                        "settings_lovense_discovered_toys_header",
                        "Discovered Toys (%1\$d)",
                        lovenseStatus.toys.size,
                    ),
                )
                for (toy in lovenseStatus.toys) {
                    val bat = if (toy.battery >= 0) "${toy.battery}%" else "—"
                    val stateLabel =
                        if (toy.connected) {
                            viewerStringResource("settings_lovense_status_online", "Online")
                        } else {
                            viewerStringResource("settings_lovense_status_offline", "Offline")
                        }
                    Text(
                        text =
                        viewerStringResource(
                            "settings_lovense_toy_item",
                            "• %1\$s (%2\$s, Battery: %3\$s)",
                            toy.displayName,
                            stateLabel,
                            bat,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface,
                    )
                }
            }
            val lovenseKnownNames by host.session.knownNames.collectAsStateWithLifecycle()
            val lovenseFriends by host.session.friends.collectAsStateWithLifecycle()
            val lovenseHostSnack = LocalSnackbarHostState.current
            val lovenseFallbackSnack = remember { SnackbarHostState() }
            val lovenseSnack = lovenseHostSnack ?: lovenseFallbackSnack
            LaunchedEffect(lovenseConfig.trustedOwners, lovenseKnownNames) {
                val missing = lovenseConfig.trustedOwners.filter { lovenseKnownNames[it].isNullOrBlank() }
                if (missing.isNotEmpty()) {
                    try {
                        host.session.requestAvatarNames(missing)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Keep loading placeholder until name replies arrive
                    }
                }
            }
            if (lovenseConfig.trustedOwners.isNotEmpty()) {
                val lovenseFriendNames = remember(lovenseFriends) {
                    lovenseFriends.associate { it.id to it.name }
                }
                val sortedLovenseOwners = remember(lovenseConfig.trustedOwners, lovenseKnownNames, lovenseFriendNames, ctx) {
                    val nameComparator = LocaleCollation.stringComparator()
                    lovenseConfig.trustedOwners
                        .map { ownerId ->
                            ownerId to resolveResidentDisplayName(
                                primary = lovenseKnownNames[ownerId],
                                fallback = lovenseFriendNames[ownerId],
                                context = ctx,
                            )
                        }
                        .sortedWith(
                            compareBy<Pair<UUID, String>, String>(nameComparator) { it.second }
                                .thenBy { it.first.toString() },
                        )
                }
                ThemedSectionTitle(
                    stringResource(
                        FeatureSettingsR.string.settings_lovense_trusted_owners_header,
                        lovenseConfig.trustedOwners.size,
                    ),
                )
                for ((ownerId, label) in sortedLovenseOwners) {
                    ThemedSectionHeaderRow(
                        titleContent = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingAction = {
                            ThemedButton(
                                onClick = {
                                    host.revokeLovenseOwner(ownerId)
                                    val undoMsg = ctx.getString(
                                        FeatureSettingsR.string.settings_lovense_trusted_owner_removed_snackbar,
                                        label,
                                    )
                                    lovenseScope.launch {
                                        val _ = showUndoSnackbar(
                                            hostState = lovenseSnack,
                                            message = undoMsg,
                                            onUndo = { val _ = host.addLovenseTrustedOwner(ownerId) },
                                        )
                                    }
                                },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("settings_lovense_trusted_owner_revoke_$ownerId"),
                            ) {
                                Text(viewerStringResource("settings_lovense_revoke", "Revoke"))
                            }
                        },
                    )
                }
            }
            if (lovenseHostSnack == null) {
                LinkpointSnackbarHost(hostState = lovenseFallbackSnack)
            }
            ThemedButton(
                onClick = { state.showLovenseControl = !state.showLovenseControl },
                shape = buttonShape,
                variant = ThemedButtonVariant.OUTLINED,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_lovense_control_button"),
            ) {
                Text(
                    if (state.showLovenseControl) {
                        viewerStringResource("settings_lovense_hide_control_sheet", "Hide Control & Panic Stop")
                    } else {
                        viewerStringResource("settings_lovense_open_control_sheet", "Open Control & Panic Stop Sheet")
                    },
                )
            }
            if (state.showLovenseControl) {
                FeatureSettingsHostBridge.host.LovenseControlSheet(host = host, onClose = { state.showLovenseControl = false })
            }
        }
    }
}

@Composable
internal fun SettingsAdvancedRlvaPanel(
    host: ViewerHost,
    state: SettingsScreenState,
    rlvaEnabled: Boolean,
    rlvaRestrictions: List<RlvaRestriction>,
    advancedSubtitle: String,
    accentColor: Color,
    buttonShape: Shape,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val activeGrid by host.activeGrid.collectAsStateWithLifecycle()
    val (_, activeResidentName) = host.activeGridAndResident()
    val ctx = LocalContext.current
    val rlvaScope = rememberCoroutineScope()
    val rlvaHostSnack = LocalSnackbarHostState.current
    val rlvaFallbackSnack = remember { SnackbarHostState() }
    val rlvaSnack = rlvaHostSnack ?: rlvaFallbackSnack
    val rlvaOwnerVerificationMode by host.rlvaOwnerVerificationMode.collectAsStateWithLifecycle()
    val rlvaTrustedOwners by host.rlvaTrustedOwners.collectAsStateWithLifecycle()
    val rlvaTrustPolicy by host.rlvaTrustPolicy.collectAsStateWithLifecycle()
    val lslBridgeConfig by host.lslBridgeConfig.collectAsStateWithLifecycle()
    val lslBridgeStatus by host.lslBridgeStatus.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()

    LaunchedEffect(rlvaTrustedOwners, knownNames) {
        val missing = rlvaTrustedOwners.filter { knownNames[it].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            try {
                host.session.requestAvatarNames(missing)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep loading placeholder until name replies arrive
            }
        }
    }

    LaunchedEffect(rlvaEnabled, rlvaOwnerVerificationMode, state.rlvaTrustedOwnerInput) {
        if (!rlvaEnabled || rlvaOwnerVerificationMode != RlvaOwnerVerificationMode.TRUSTED_OWNERS) {
            return@LaunchedEffect
        }
        val trimmed = state.rlvaTrustedOwnerInput.trim()
        if (trimmed.length >= 2 && parseFallbackUuid(trimmed) == null) {
            delay(250L)
            try {
                host.session.searchPeople(trimmed)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Directory search unavailable; nearby/friends/UUID fallback remain usable
            }
        }
    }

    ThemedToolPanel(
        title = viewerStringResource("settings_advanced_rlva_panel_title", "Advanced & RLVa"),
        subtitle = advancedSubtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_advanced_panel"),
    ) {
        val rlvaBannerResident = activeResidentName.trim().ifBlank { "Resident" }
        val rlvaBannerGrid = activeGrid.label.trim().ifBlank { "Second Life" }
        AccountScopeBanner(
            residentName = activeResidentName,
            gridLabel = activeGrid.label,
            onResetForAccount = { host.resetRlvaSettingsForActiveAccount() },
            modifier = Modifier.testTag("rlva_account_scope_banner"),
            resetButtonTestTag = "rlva_account_scope_reset",
            confirmResetTitle = stringResource(FeatureSettingsR.string.settings_rlva_reset_confirm_title),
            confirmResetMessage = stringResource(
                FeatureSettingsR.string.settings_rlva_reset_confirm_message,
                rlvaBannerResident,
                rlvaBannerGrid,
            ),
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_enable_rlva_title", "Enable RLVa (RestrainedLove API)"),
            summary = if (rlvaEnabled) {
                viewerPluralStringResource("settings_rlva_enabled_summary", "Active (%1\$d restriction) — objects you wear can issue @commands", "Active (%1\$d restrictions) — objects you wear can issue @commands", rlvaRestrictions.size, rlvaRestrictions.size)
            } else {
                viewerStringResource("settings_rlva_disabled_summary", "Off by default — all scripted viewer restrictions are ignored")
            },
            checked = rlvaEnabled,
            onCheckedChange = { host.setRlvaEnabled(it) },
            modifier = Modifier.testTag("settings_rlva_toggle"),
        )
        if (rlvaEnabled) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(viewerStringResource("settings_rlva_owner_verification_title", "Command Owner Verification"))
            ThemedRadioChipGroup(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
            ) {
                RadioChip(
                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.OWNER_ONLY,
                    onClick = { host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY) },
                    label = { Text(viewerStringResource("settings_rlva_mode_owner_only", "Owner Only")) },
                    modifier = Modifier.testTag("settings_rlva_mode_owner_only"),
                )
                RadioChip(
                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.TRUSTED_OWNERS,
                    onClick = {
                        host.setRlvaOwnerVerificationMode(
                            RlvaOwnerVerificationMode.TRUSTED_OWNERS,
                        )
                    },
                    label = { Text(viewerStringResource("settings_rlva_mode_trusted_owners", "Trusted Owners")) },
                    modifier = Modifier.testTag("settings_rlva_mode_trusted_owners"),
                )
                RadioChip(
                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.ALLOW_ALL,
                    onClick = { host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.ALLOW_ALL) },
                    label = { Text(viewerStringResource("settings_rlva_mode_allow_all", "Allow All")) },
                    modifier = Modifier.testTag("settings_rlva_mode_allow_all"),
                )
            }
            Text(
                text = when (rlvaOwnerVerificationMode) {
                    RlvaOwnerVerificationMode.OWNER_ONLY ->
                        viewerStringResource("settings_rlva_mode_owner_only_desc", "Only objects owned by your avatar can execute RLVa @commands.")

                    RlvaOwnerVerificationMode.TRUSTED_OWNERS ->
                        stringResource(FeatureSettingsR.string.settings_rlva_mode_trusted_owners_desc)

                    RlvaOwnerVerificationMode.ALLOW_ALL ->
                        viewerStringResource("settings_rlva_mode_allow_all_desc", "Warning: owner check disabled — any object in range can issue RLVa @commands.")
                },
                style = MaterialTheme.typography.bodySmall,
                color =
                if (rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.ALLOW_ALL) {
                    cs.error
                } else {
                    cs.onSurfaceVariant
                },
            )
            if (rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.TRUSTED_OWNERS) {
                Text(
                    text =
                    stringResource(
                        FeatureSettingsR.string.settings_rlva_trusted_owners_header,
                        rlvaTrustedOwners.size,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                )
                val rlvaFontScale = currentEffectiveFontScale()
                val rlvaSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                val residentSourceLabels = residentSuggestionSourceLabels()
                val residentSuggestions = remember(
                    state.rlvaTrustedOwnerInput,
                    gridSearch.people,
                    nearby,
                    friends,
                    knownNames,
                    host.session.selfId,
                    residentSourceLabels,
                    rlvaTrustedOwners,
                ) {
                    val merged = buildResidentSuggestions(
                        query = state.rlvaTrustedOwnerInput,
                        directoryPeople = gridSearch.people,
                        nearbyAvatars = nearby,
                        friends = friends,
                        knownNames = knownNames,
                        selfId = host.session.selfId,
                        sourceLabels = residentSourceLabels,
                    )
                    filterResidentSuggestionsExcluding(merged, rlvaTrustedOwners).take(6)
                }
                val rlvaAddButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                    ThemedButton(
                        onClick = {
                            val parsed = parseFallbackUuid(state.rlvaTrustedOwnerInput)
                            if (parsed != null && host.addRlvaTrustedOwner(parsed)) {
                                state.rlvaTrustedOwnerInput = ""
                                state.rlvaTrustedOwnerInvalid = false
                            } else {
                                state.rlvaTrustedOwnerInvalid = true
                            }
                        },
                        shape = buttonShape,
                        modifier =
                        buttonModifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("settings_rlva_trusted_owner_add"),
                    ) {
                        Text(viewerStringResource("settings_rlva_trusted_owner_add", "Add"))
                    }
                }
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stackInputAndButton = rlvaFontScale >= 1.5f || maxWidth < COMPACT_ACTION_ROW_STACK_MIN_WIDTH
                    MovableReflowRowOrColumn(
                        useRow = !stackInputAndButton,
                        modifier = Modifier.fillMaxWidth(),
                        horizontalSpacing = rlvaSpacing,
                        verticalSpacing = rlvaSpacing,
                        rowVerticalAlignment = Alignment.CenterVertically,
                        secondaryColumnModifier = { Modifier },
                        primaryContent = { fieldModifier ->
                            ThemedTextField(
                                value = state.rlvaTrustedOwnerInput,
                                onValueChange = {
                                    state.rlvaTrustedOwnerInput = it
                                    state.rlvaTrustedOwnerInvalid = false
                                },
                                label = { Text(stringResource(FeatureSettingsR.string.settings_rlva_trusted_owner_uuid_label)) },
                                singleLine = true,
                                isError = state.rlvaTrustedOwnerInvalid,
                                errorMessage =
                                if (state.rlvaTrustedOwnerInvalid) {
                                    stringResource(FeatureSettingsR.string.settings_rlva_trusted_owner_invalid)
                                } else {
                                    null
                                },
                                modifier = fieldModifier.testTag("settings_rlva_trusted_owner_input"),
                            )
                        },
                        secondaryContent = { buttonModifier ->
                            rlvaAddButton(buttonModifier)
                        },
                    )
                }
                if (residentSuggestions.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        for (suggestion in residentSuggestions) {
                            ThemedClickableSurface(
                                onClick = {
                                    if (host.addRlvaTrustedOwner(suggestion.agentId)) {
                                        state.rlvaTrustedOwnerInput = ""
                                        state.rlvaTrustedOwnerInvalid = false
                                    }
                                },
                                role = ThemedSurfaceRole.TILE,
                                contentPadding = PaddingValues(
                                    horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("settings_rlva_trusted_owner_suggestion_${suggestion.agentId}"),
                            ) {
                                val contentCs = MaterialTheme.colorScheme
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(rlvaSpacing),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = suggestion.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = contentCs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = suggestion.source,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = contentCs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Add,
                                        contentDescription = null,
                                        tint = contentCs.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (rlvaTrustedOwners.isEmpty()) {
                    Text(
                        text = stringResource(FeatureSettingsR.string.settings_rlva_trusted_owner_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    val rlvaFriendNames = remember(friends) {
                        friends.associate { it.id to it.name }
                    }
                    val sortedOwners =
                        remember(rlvaTrustedOwners, knownNames, rlvaFriendNames, ctx) {
                            val nameComparator = LocaleCollation.stringComparator()
                            rlvaTrustedOwners
                                .map { ownerId ->
                                    ownerId to resolveResidentDisplayName(
                                        primary = knownNames[ownerId],
                                        fallback = rlvaFriendNames[ownerId],
                                        context = ctx,
                                    )
                                }
                                .sortedWith(
                                    compareBy<Pair<UUID, String>, String>(nameComparator) { it.second }
                                        .thenBy { it.first.toString() },
                                )
                        }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        for ((ownerId, displayName) in sortedOwners) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = displayName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                ThemedIconButton(
                                    onClick = {
                                        host.removeRlvaTrustedOwner(ownerId)
                                        val undoMsg = ctx.getString(
                                            FeatureSettingsR.string.settings_rlva_trusted_owner_removed_snackbar,
                                            displayName,
                                        )
                                        rlvaScope.launch {
                                            val _ = showUndoSnackbar(
                                                hostState = rlvaSnack,
                                                message = undoMsg,
                                                onUndo = { val _ = host.addRlvaTrustedOwner(ownerId) },
                                            )
                                        }
                                    },
                                    modifier =
                                    Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("settings_rlva_trusted_owner_remove_$ownerId"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Trash,
                                        contentDescription =
                                        stringResource(
                                            FeatureSettingsR.string.settings_rlva_remove_trusted_owner_cd,
                                            displayName,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (rlvaHostSnack == null) {
                LinkpointSnackbarHost(hostState = rlvaFallbackSnack)
            }
            Text(
                text = viewerStringResource(
                    "settings_rlva_trust_policy_summary",
                    "Trust policy: %1\$s",
                    rlvaPresetDisplayName(rlvaTrustPolicy.preset),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("settings_rlva_trust_policy_summary"),
            )
            ThemedButton(
                onClick = { state.showRlvaAudit = !state.showRlvaAudit },
                shape = buttonShape,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_rlva_audit_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(
                    if (state.showRlvaAudit) {
                        viewerStringResource("settings_rlva_hide_safety_hub", "Hide RLVa Safety Hub")
                    } else {
                        viewerPluralStringResource(
                            "settings_rlva_open_safety_hub",
                            "Open RLVa Safety Hub (%1\$d active)",
                            "Open RLVa Safety Hub (%1\$d active)",
                            rlvaRestrictions.size,
                            rlvaRestrictions.size,
                        )
                    },
                )
            }
        }
        if (state.showRlvaAudit) {
            FeatureSettingsHostBridge.host.RlvaAuditSheet(host = host, onClose = { state.showRlvaAudit = false })
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSectionTitle(viewerStringResource("lsl_bridge_section_title", "LSL Client Bridge (Firestorm-Compatible)"))
        FeatureSettingsHostBridge.host.LslBridgeControlsContent(
            config = lslBridgeConfig,
            status = lslBridgeStatus,
            rlvaCanFly = !rlvaEnabled || (rlvaRestrictions.isEmpty() || host.session.rlva.canFly()),
            showEnableToggle = true,
            onSetEnabled = host::setLslBridgeEnabled,
            onSetFlightAssist = host::setLslBridgeFlightAssist,
            onSetMoveLock = host::setLslBridgeMoveLock,
            onSetMoveLockAutoRelease = host::setLslBridgeMoveLockAutoRelease,
            onReconnect = {
                val _ = host.reconnectLslBridge()
            },
            modifier = Modifier.testTag("settings_lsl_bridge_section"),
        )
    }
}

private fun formatLovenseError(
    ctx: Context,
    @StringRes errorRes: Int,
    err: Exception,
): String = ctx.getString(
    errorRes,
    err.toUserFacingError(
        ctx,
        fallbackResId = ViewerResourceBridge.stringResByName("settings_lovense_unreachable", "unreachable"),
        logTag = "SettingsScreenPanels",
    ),
)

private fun formatLovensePulseFeedback(
    ctx: Context,
    ok: Boolean,
    error: LovenseError?,
): String = if (ok) {
    ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_test_pulse_sent", "Test pulse sent!"))
} else {
    val reason = (error ?: LovenseError.TestPulseFailed()).formatLocalized(ctx)
    ctx.getString(ViewerResourceBridge.stringResByName("settings_lovense_test_pulse_failed", "Test pulse failed: %1\$s"), reason)
}
