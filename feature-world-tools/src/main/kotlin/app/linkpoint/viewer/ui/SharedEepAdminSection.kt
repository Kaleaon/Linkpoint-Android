package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Target scope for [SharedEepAdminSection] and scoped [EepEditorDialog] launches. */
enum class EepAdminScope {
    PARCEL,
    REGION,
}

internal enum class ActiveEnvironmentKind {
    PARCEL_OVERRIDE,
    REGION_CUSTOM,
    DEFAULT,
}

internal fun resolveActiveEnvironmentKind(
    scope: EepAdminScope,
    parcel: ParcelInfo?,
    environment: RegionEnvironment,
): ActiveEnvironmentKind {
    val hasParcelOverride = (parcel?.parcelEnvironmentVersion ?: -1) >= 0
    return when {
        scope == EepAdminScope.PARCEL && hasParcelOverride -> ActiveEnvironmentKind.PARCEL_OVERRIDE
        !environment.estimated -> ActiveEnvironmentKind.REGION_CUSTOM
        else -> ActiveEnvironmentKind.DEFAULT
    }
}

internal fun formatEepDayLengthHours(
    dayLengthSeconds: Double,
    locale: Locale = Locale.getDefault(),
): String {
    val hours = (dayLengthSeconds / 3600.0).coerceAtLeast(0.0)
    return "${LocaleFormatters.formatTrimmedDecimal(hours, maxDecimals = 1, locale = locale)}h"
}

/**
 * Shared EEP Environment management section used by both About Land (`ParcelAdminScreen`)
 * and Region / Estate (`EstateAdminTabs`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedEepAdminSection(
    host: ViewerHost,
    scope: EepAdminScope,
    isConnected: Boolean,
    canManage: Boolean,
    modifier: Modifier = Modifier,
    parcel: ParcelInfo? = null,
    region: RegionInfo? = null,
    onStatus: (String) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val environment by host.session.environment.collectAsStateWithLifecycle()
    val environmentSelection by host.session.environmentSelection.collectAsStateWithLifecycle()
    val liveRegion by host.session.region.collectAsStateWithLifecycle()
    val liveParcel by host.session.parcel.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()

    val effectiveRegion = region ?: liveRegion
    val effectiveParcel = parcel ?: liveParcel
    val hasExtEnvironmentCap = !capabilities["ExtEnvironment"].isNullOrBlank()
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val regionAllowsParcelOverride = effectiveRegion?.allowEnvironmentOverride ?: false
    val targetParcelLocalId = if (scope == EepAdminScope.PARCEL) effectiveParcel?.localId else null

    var working by remember { mutableStateOf(false) }
    var showInventoryPicker by remember { mutableStateOf(false) }
    var showEepEditor by rememberSaveable { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val disabledReason: String? = when {
        !isConnected -> stringResource(FeatureWorldToolsR.string.eep_admin_disabled_disconnected)
        envLockedByRlva -> stringResource(FeatureWorldToolsR.string.eep_admin_disabled_rlva)
        !hasExtEnvironmentCap -> stringResource(FeatureWorldToolsR.string.eep_admin_disabled_no_capability)
        scope == EepAdminScope.PARCEL && !canManage -> stringResource(FeatureWorldToolsR.string.eep_admin_disabled_parcel_permission)
        scope == EepAdminScope.PARCEL && !regionAllowsParcelOverride -> stringResource(FeatureWorldToolsR.string.eep_admin_disabled_region_disallows_override)
        else -> null
    }
    val canApplyOrReset = isConnected &&
        canManage &&
        hasExtEnvironmentCap &&
        !envLockedByRlva &&
        (scope == EepAdminScope.REGION || (regionAllowsParcelOverride && targetParcelLocalId != null && targetParcelLocalId >= 0)) &&
        !working

    val activeKind = resolveActiveEnvironmentKind(scope, effectiveParcel, environment)
    val statusKindLabel = when (activeKind) {
        ActiveEnvironmentKind.PARCEL_OVERRIDE -> stringResource(FeatureWorldToolsR.string.eep_admin_status_parcel_override)
        ActiveEnvironmentKind.REGION_CUSTOM -> stringResource(FeatureWorldToolsR.string.eep_admin_status_region_custom)
        ActiveEnvironmentKind.DEFAULT -> stringResource(FeatureWorldToolsR.string.eep_admin_status_default)
    }
    val rawCycleName = (environment.dayCycleMap()?.get("name") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    val activeEnvName = when (activeKind) {
        ActiveEnvironmentKind.PARCEL_OVERRIDE -> rawCycleName ?: stringResource(FeatureWorldToolsR.string.eep_admin_parcel_name_fallback)
        ActiveEnvironmentKind.REGION_CUSTOM -> rawCycleName ?: stringResource(FeatureWorldToolsR.string.eep_admin_region_name_fallback)
        ActiveEnvironmentKind.DEFAULT -> stringResource(FeatureWorldToolsR.string.eep_admin_default_name)
    }
    val activeMetaLine = if (activeKind == ActiveEnvironmentKind.DEFAULT) {
        stringResource(FeatureWorldToolsR.string.eep_admin_meta_default_source)
    } else {
        stringResource(
            FeatureWorldToolsR.string.eep_admin_meta_day_length_ext,
            formatEepDayLengthHours(environment.dayLength),
        )
    }

    val testPrefix = if (scope == EepAdminScope.PARCEL) "parcel_env" else "estate_env"

    Column(
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${testPrefix}_section"),
    ) {
        if (disabledReason != null) {
            ThemedInlineStatusBanner(
                message = disabledReason,
                tone = if (envLockedByRlva) StatusBadgeTone.ERROR else StatusBadgeTone.WARNING,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testPrefix}_disabled_banner"),
            )
        }

        errorMessage?.let { err ->
            ThemedInlineStatusBanner(
                message = err,
                tone = StatusBadgeTone.ERROR,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testPrefix}_error_banner"),
            )
        }

        statusMessage?.let { msg ->
            ThemedInlineStatusBanner(
                message = msg,
                tone = StatusBadgeTone.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testPrefix}_status_banner"),
            )
        }

        // Card 1: Active Environment
        SharedEepActiveEnvironmentCard(
            testPrefix = testPrefix,
            statusKindLabel = statusKindLabel,
            activeEnvName = activeEnvName,
            activeMetaLine = activeMetaLine,
            isLocalOverride = environmentSelection == EnvironmentSelection.LOCAL,
        )

        // Card 2 (Estate / Region only): Parcel Overrides toggle
        if (scope == EepAdminScope.REGION) {
            val toggleLabel = stringResource(FeatureWorldToolsR.string.eep_admin_allow_parcel_override_label)
            val toggleEnabled = isConnected && canManage && !working
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = cs.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("estate_env_overrides_card"),
            ) {
                val cardCs = MaterialTheme.colorScheme
                Column(
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.sectionSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.eep_admin_parcel_overrides_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = cardCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = densityTokens.listSpacing),
                        ) {
                            Text(
                                text = toggleLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = cardCs.onSurface,
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.eep_admin_allow_parcel_override_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = cardCs.onSurfaceVariant,
                            )
                        }
                        ThemedSwitch(
                            checked = regionAllowsParcelOverride,
                            onCheckedChange = { checked ->
                                working = true
                                errorMessage = null
                                statusMessage = null
                                coroutineScope.launch {
                                    try {
                                        val ok = host.session.setRegionAllowEnvironmentOverride(checked)
                                        if (ok) {
                                            val msg = context.getString(
                                                if (checked) {
                                                    FeatureWorldToolsR.string.eep_admin_status_override_enabled
                                                } else {
                                                    FeatureWorldToolsR.string.eep_admin_status_override_disabled
                                                },
                                            )
                                            statusMessage = msg
                                            onStatus(msg)
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        errorMessage = e.toUserFacingError(
                                            context,
                                            FeatureWorldToolsR.string.eep_admin_error_override_failed,
                                            logTag = "SharedEepAdminSection",
                                        )
                                    } finally {
                                        working = false
                                    }
                                }
                            },
                            enabled = toggleEnabled,
                            modifier = Modifier
                                .semantics { contentDescription = toggleLabel }
                                .testTag("estate_env_allow_override_switch"),
                        )
                    }
                }
            }
        }

        // Card 3: Apply Environment + Reset
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${testPrefix}_apply_card"),
        ) {
            val cardCs = MaterialTheme.colorScheme
            Column(
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.sectionSpacing),
            ) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.eep_admin_apply_environment_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = cardCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Column(verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing)) {
                    ThemedButton(
                        onClick = { showInventoryPicker = true },
                        enabled = canApplyOrReset,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${testPrefix}_use_inventory_btn"),
                        playInteractionSound = false,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Package,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(densityTokens.compactSpacing))
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.eep_admin_action_use_inventory),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    ThemedButton(
                        onClick = { showEepEditor = true },
                        enabled = canApplyOrReset,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${testPrefix}_customize_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Sliders,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(densityTokens.compactSpacing))
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.eep_admin_action_customize_eep),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                SharedEepResetSection(
                    scope = scope,
                    canApplyOrReset = canApplyOrReset,
                    testPrefix = testPrefix,
                    onRequestReset = { showResetConfirm = true },
                )
            }
        }
    }

    if (showInventoryPicker) {
        MyEnvironmentsPickerSheet(
            host = host,
            onDismiss = { showInventoryPicker = false },
            onSelectItem = { item ->
                showInventoryPicker = false
                val assetId = item.assetId
                if (assetId == null) {
                    errorMessage = context.getString(FeatureWorldToolsR.string.my_environments_missing_asset_id)
                    return@MyEnvironmentsPickerSheet
                }
                working = true
                errorMessage = null
                statusMessage = null
                try {
                    val applied = host.session.applySettingsAssetToGrid(
                        assetId = assetId,
                        parcelLocalId = targetParcelLocalId,
                    )
                    if (applied != null) {
                        val msg = context.getString(
                            if (scope == EepAdminScope.PARCEL) {
                                FeatureWorldToolsR.string.eep_admin_status_applied_inventory_parcel
                            } else {
                                FeatureWorldToolsR.string.eep_admin_status_applied_inventory_region
                            },
                            item.name,
                        )
                        statusMessage = msg
                        onStatus(msg)
                    } else {
                        errorMessage = context.getString(FeatureWorldToolsR.string.eep_admin_disabled_rlva)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errorMessage = e.toUserFacingError(
                        context,
                        FeatureWorldToolsR.string.eep_admin_error_apply_failed,
                        logTag = "SharedEepAdminSection",
                    )
                } finally {
                    working = false
                }
            },
            showUseSharedButton = false,
        )
    }

    if (showEepEditor) {
        var eepDismissGuard by remember { mutableStateOf<(() -> Boolean)?>(null) }
        var eepCanDismiss by remember { mutableStateOf(true) }
        var eepWorking by remember { mutableStateOf(false) }
        val registerEepDismissGuard: (() -> Boolean) -> () -> Unit = remember {
            { guard ->
                eepDismissGuard = guard
                {
                    if (eepDismissGuard === guard) {
                        eepDismissGuard = null
                    }
                }
            }
        }
        val closeSoftKeyLabel = viewerStringResource("shell_soft_key_close", "Close")
        ThemedBottomSheet(
            onDismissRequest = {
                if (eepDismissGuard?.invoke() != false) {
                    showEepEditor = false
                }
            },
            paneTitleText = stringResource(FeatureWorldToolsR.string.world_eep_editor_eep_environment_studio),
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            delegateHeaderFocus = true,
            scrollableBody = false,
            canDismiss = eepCanDismiss,
            onDismissBlocked = {
                val _ = eepDismissGuard?.invoke()
            },
            modifier = Modifier.testTag("${testPrefix}_eep_editor_modal"),
        ) {
            RegisterSoftKeys(
                right = SoftKeyAction(
                    label = closeSoftKeyLabel,
                    // ui-audio-quiet: closing modal soft-key emits modal close transition audio
                    sound = null,
                    allowDuringTextInput = true,
                    onInvoke = {
                        val _ = eepDismissGuard?.invoke()
                    },
                ),
                enabled = !eepWorking && !eepCanDismiss,
                priority = SoftKeyPriority.MODAL,
            )
            CompositionLocalProvider(LocalDockedToolDismissGuardRegistrar provides registerEepDismissGuard) {
                EepEditorDialog(
                    host = host,
                    onDismiss = { showEepEditor = false },
                    embeddedInSheet = true,
                    scopedApplyTarget = scope,
                    onDismissGuardStateChange = { canDismiss, isWorking ->
                        eepCanDismiss = canDismiss
                        eepWorking = isWorking
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (showResetConfirm) {
        ConfirmDestructiveDialog(
            title = stringResource(
                if (scope == EepAdminScope.PARCEL) {
                    FeatureWorldToolsR.string.eep_admin_confirm_reset_parcel_title
                } else {
                    FeatureWorldToolsR.string.eep_admin_confirm_reset_region_title
                },
            ),
            message = stringResource(
                if (scope == EepAdminScope.PARCEL) {
                    FeatureWorldToolsR.string.eep_admin_confirm_reset_parcel_body
                } else {
                    FeatureWorldToolsR.string.eep_admin_confirm_reset_region_body
                },
            ),
            confirmLabel = stringResource(
                if (scope == EepAdminScope.PARCEL) {
                    FeatureWorldToolsR.string.eep_admin_action_use_region_env
                } else {
                    FeatureWorldToolsR.string.eep_admin_action_use_default
                },
            ),
            confirmTestTag = "${testPrefix}_reset_confirm_btn",
            onConfirm = {
                showResetConfirm = false
                working = true
                errorMessage = null
                statusMessage = null
                coroutineScope.launch {
                    try {
                        val resetOk = host.session.resetEnvironmentOnGrid(parcelLocalId = targetParcelLocalId)
                        if (resetOk) {
                            val msg = context.getString(
                                if (scope == EepAdminScope.PARCEL) {
                                    FeatureWorldToolsR.string.eep_admin_status_reset_parcel
                                } else {
                                    FeatureWorldToolsR.string.eep_admin_status_reset_region
                                },
                            )
                            statusMessage = msg
                            onStatus(msg)
                        } else {
                            errorMessage = context.getString(FeatureWorldToolsR.string.eep_admin_disabled_rlva)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        errorMessage = e.toUserFacingError(
                            context,
                            FeatureWorldToolsR.string.eep_admin_error_reset_failed,
                            logTag = "SharedEepAdminSection",
                        )
                    } finally {
                        working = false
                    }
                }
            },
            onDismiss = { showResetConfirm = false },
        )
    }
}

@Composable
private fun SharedEepActiveEnvironmentCard(
    testPrefix: String,
    statusKindLabel: String,
    activeEnvName: String,
    activeMetaLine: String,
    isLocalOverride: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("${testPrefix}_active_card"),
    ) {
        val cardCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.sectionSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.eep_admin_active_environment_title),
                style = MaterialTheme.typography.titleMedium,
                color = cardCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Column(verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing)) {
                Text(
                    text = statusKindLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = cardCs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("${testPrefix}_active_status_label"),
                )
                Text(
                    text = activeEnvName,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = cardCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("${testPrefix}_active_name"),
                )
                Text(
                    text = activeMetaLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = cardCs.onSurfaceVariant,
                )
                if (isLocalOverride) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.eep_admin_meta_local_override_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = cardCs.tertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun SharedEepResetSection(
    scope: EepAdminScope,
    canApplyOrReset: Boolean,
    testPrefix: String,
    onRequestReset: () -> Unit,
) {
    val cardCs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    Column(
        verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth(),
    ) {
        val resetLabel = stringResource(
            if (scope == EepAdminScope.PARCEL) {
                FeatureWorldToolsR.string.eep_admin_action_use_region_env
            } else {
                FeatureWorldToolsR.string.eep_admin_action_use_default
            },
        )
        ThemedButton(
            onClick = onRequestReset,
            enabled = canApplyOrReset,
            variant = ThemedButtonVariant.OUTLINED,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = cardCs.error),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("${testPrefix}_reset_btn"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Restart,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(densityTokens.compactSpacing))
            Text(
                text = resetLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = stringResource(
                if (scope == EepAdminScope.PARCEL) {
                    FeatureWorldToolsR.string.eep_admin_reset_parcel_caption
                } else {
                    FeatureWorldToolsR.string.eep_admin_reset_region_caption
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = cardCs.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
