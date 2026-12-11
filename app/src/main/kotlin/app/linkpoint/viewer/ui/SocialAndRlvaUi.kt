package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import kotlin.math.roundToInt

/**
 * Non-blocking banner shown when an in-world LSL script requests runtime permissions
 * (`llRequestPermissions` / `ScriptQuestion`). Adapts to all 6 Linkpoint Layout Packs.
 */
@Composable
fun ScriptPermissionBanner(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val prompts by host.session.scriptPermissions.collectAsState()
    val doNotDisturb by host.session.doNotDisturb.collectAsState()
    val cautionPrompt = prompts.firstOrNull { it.requiresCaution }
    if (cautionPrompt != null) {
        ScriptCautionModal(
            prompt = cautionPrompt,
            onDeny = { host.session.answerScriptPermission(cautionPrompt, grant = false) },
            onGrant = { host.session.answerScriptPermission(cautionPrompt, grant = true) },
        )
        return
    }
    if (doNotDisturb) return
    val prompt = prompts.firstOrNull() ?: return
    val cs = MaterialTheme.colorScheme

    val objectLabel = prompt.objectName.ifBlank { "Scripted Object" }
    val ownerLabel = prompt.objectOwner.ifBlank { "Unknown" }
    val permsLabel = prompt.permissionLabels.joinToString(", ")

    ThemedToolPanel(
        title = "Script Permission Request",
        subtitle = "$objectLabel · Owner: $ownerLabel",
        accentColor = cs.tertiary,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("script_permission_banner"),
    ) {
        Text(
            text = stringResource(R.string.social_social_and_rlva_requests, permsLabel),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = "Script permission request from $objectLabel, owner $ownerLabel. Requests: $permsLabel",
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            ThemedButton(
                onClick = { host.session.answerScriptPermission(prompt, grant = false) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = "Deny $permsLabel for $objectLabel (Owner: $ownerLabel)"
                    }
                    .testTag("script_permission_deny"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.social_social_and_rlva_deny))
            }
            ThemedButton(
                onClick = { host.session.answerScriptPermission(prompt, grant = true) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = "Grant $permsLabel to $objectLabel (Owner: $ownerLabel)"
                    }
                    .testTag("script_permission_grant"),
            ) {
                Text(stringResource(R.string.social_social_and_rlva_grant))
            }
        }
    }
}

/**
 * Audit panel showing active Firestorm-compatible RLVa restrictions grouped by issuing object,
 * with a one-tap emergency clear button. RLVa is strictly OFF by default in Settings.
 */
@Composable
fun RlvaAuditSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val enabled by host.rlvaEnabled.collectAsState()
    val restrictions by host.session.rlvaRestrictions.collectAsState()
    val cs = MaterialTheme.colorScheme

    ThemedToolPanel(
        title = "RLVa Status & Audit",
        subtitle = if (!enabled) "RLVa is OFF (opt-in in Settings)" else "${restrictions.size} active restrictions",
        accentColor = if (restrictions.isNotEmpty()) cs.tertiary else cs.primary,
        onClose = onClose,
        modifier = modifier.testTag("rlva_audit_sheet"),
    ) {
        if (!enabled) {
            Text(
                text = stringResource(R.string.social_social_and_rlva_restrainedlove_api_rlva_is_disabled),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            return@ThemedToolPanel
        }

        if (restrictions.isEmpty()) {
            Text(
                text = stringResource(R.string.social_social_and_rlva_rlva_is_active_no_objects),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        } else {
            val rlva = host.session.rlva
            val activeFlags = buildList {
                if (!rlva.canFly()) add("Fly locked")
                if (!rlva.canOpenInventory()) add("Inventory locked")
                if (!rlva.canOpenWorldMap()) add("World Map locked")
                if (!rlva.canShowMinimap()) add("Mini-Map hidden")
                if (!rlva.canShowNames()) add("Names hidden")
                if (!rlva.canShowLocation()) add("Location hidden")
                if (!rlva.canAcceptTeleportLure()) add("TP lures blocked")
                if (!rlva.canSetEnvironment()) add("Env locked")
                rlva.maxTouchDistanceMeters()?.let { dist ->
                    add("Touch ≤ ${"%.1f".format(dist)}m")
                }
                rlva.minCameraDistanceMeters()?.let { floor ->
                    add("Cam ≥ ${"%.1f".format(floor)}m")
                }
                rlva.maxCameraDistanceMeters()?.let { cap ->
                    add("Cam ≤ ${"%.1f".format(cap)}m")
                }
                if (rlva.visionSphereState().active) add("Vision sphere")
            }
            if (activeFlags.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.social_social_and_rlva_active_rlva_3_4_guards, activeFlags.joinToString(" · ")),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.tertiary,
                    modifier = Modifier.testTag("rlva_active_guards_summary"),
                )
            }
            val grouped = restrictions.groupBy { it.objectId }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(grouped.entries.toList(), key = { it.key }) { (_, list) ->
                    val objName = list.firstOrNull()?.objectName?.ifBlank { "Object" } ?: "Object"
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ThemedSectionTitle(objName)
                        for (r in list) {
                            val label = if (r.option.isBlank()) "@${r.behaviour}=n" else "@${r.behaviour}:${r.option}=n"
                            Text(
                                text = "  $label",
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface,
                            )
                        }
                    }
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                }
            }

            ThemedHudChip(
                label = "Emergency Clear All Restrictions",
                icon = Icons.Filled.LockOpen,
                active = true,
                accent = cs.error,
                onClick = {
                    host.session.rlva.clearAll()
                    host.session.setRlvaEnabled(enabled)
                },
                modifier = Modifier.fillMaxWidth().testTag("rlva_emergency_clear"),
            )
        }

        ThemedHudChip(
            label = "Disable RLVa",
            icon = Icons.Filled.Shield,
            onClick = {
                host.setRlvaEnabled(false)
                onClose()
            },
            modifier = Modifier.fillMaxWidth().testTag("rlva_disable_button"),
        )
    }
}

/**
 * Full-screen locked state shown when an active RLVa restriction (such as `@showinv=n` or
 * `@showworldmap=n`) blocks a viewer screen, always keeping emergency release actions reachable.
 */
@Composable
fun RlvaLockedScreenPlaceholder(
    title: String,
    message: String,
    onEmergencyClear: () -> Unit,
    onDisableRlva: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        ThemedToolPanel(
            title = title,
            subtitle = "RLVa Restriction Active",
            accentColor = cs.tertiary,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Lock,
                    contentDescription = null,
                    tint = cs.tertiary,
                    modifier = Modifier.size(24.dp),
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
            }
            ThemedHudChip(
                label = "Emergency Clear All Restrictions",
                icon = Icons.Filled.LockOpen,
                active = true,
                accent = cs.error,
                onClick = onEmergencyClear,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rlva_locked_emergency_clear"),
            )
            ThemedHudChip(
                label = "Disable RLVa",
                icon = Icons.Filled.Shield,
                onClick = onDisableRlva,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rlva_locked_disable"),
            )
        }
    }
}

/**
 * Non-blocking consent banner shown when an unapproved in-world scripted object attempts to
 * control paired Lovense toys via the opt-in local bridge.
 */
@Composable
fun LovenseConsentBanner(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val status by host.session.lovenseStatus.collectAsState()
    val doNotDisturb by host.session.doNotDisturb.collectAsState()
    if (doNotDisturb || !status.enabled) return
    val prompt = status.pendingPrompts.firstOrNull() ?: return
    val cs = MaterialTheme.colorScheme
    val objLabel = prompt.objectName.ifBlank { "Scripted Object" }
    val ownerLabel = prompt.ownerName.ifBlank { "Resident" }

    ThemedToolPanel(
        title = "Lovense Control Request",
        subtitle = "$objLabel · Owner: $ownerLabel",
        accentColor = cs.tertiary,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("lovense_consent_banner"),
    ) {
        Text(
            text = stringResource(R.string.social_social_and_rlva_requests, prompt.commandSummary),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = "Lovense control request from $objLabel by $ownerLabel: ${prompt.commandSummary}",
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            ThemedButton(
                onClick = { host.denyLovensePrompt(prompt.objectId) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("lovense_consent_deny"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.social_social_and_rlva_deny))
            }
            ThemedButton(
                onClick = {
                    host.approveLovensePrompt(
                        objectId = prompt.objectId,
                        approveOwnerForSession = true,
                        trustOwnerPermanently = false,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("lovense_consent_session"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.social_social_and_rlva_grant))
            }
            ThemedButton(
                onClick = {
                    host.approveLovensePrompt(
                        objectId = prompt.objectId,
                        approveOwnerForSession = true,
                        trustOwnerPermanently = true,
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("lovense_consent_trust_owner"),
            ) {
                Text(stringResource(R.string.social_social_and_rlva_grant))
            }
        }
    }
}

/**
 * World HUD sheet for monitoring connected Lovense toys, active scripted controllers, intensity
 * cap, and 1-tap Panic Stop / Resume controls.
 */
@Composable
fun LovenseControlSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val config by host.lovenseConfig.collectAsState()
    val status by host.session.lovenseStatus.collectAsState()
    val cs = MaterialTheme.colorScheme

    ThemedToolPanel(
        title = "Lovense Bridge Control",
        subtitle = when {
            !config.enabled -> "Disabled (opt-in in Settings)"
            status.panicStopped -> "Paused — Panic Stop engaged"
            status.activeSessions.isNotEmpty() -> "${status.activeSessions.size} active controller(s) · Cap ${config.intensityCap}/20"
            else -> "${status.toys.size} toy(s) · Cap ${config.intensityCap}/20"
        },
        accentColor = if (status.panicStopped) cs.error else cs.tertiary,
        onClose = onClose,
        modifier = modifier.testTag("lovense_control_sheet"),
    ) {
        if (status.panicStopped) {
            ThemedHudChip(
                label = "Resume Output",
                icon = Icons.Filled.PlayArrow,
                active = true,
                accent = cs.primary,
                onClick = { host.resumeLovense() },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("lovense_resume_button"),
            )
        }
        ThemedHudChip(
            label = "Panic Stop All Toys",
            icon = Icons.Filled.Stop,
            active = true,
            accent = cs.error,
            onClick = { host.panicStopLovense() },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("lovense_panic_stop_button"),
        )
        ThemedLabeledSlider(
            label = "Intensity Cap",
            value = config.intensityCap.toFloat(),
            onValueChange = { v ->
                host.updateLovenseConfig(config.copy(intensityCap = v.roundToInt()))
            },
            valueRange = LovenseConfig.MIN_INTENSITY_CAP.toFloat()..LovenseConfig.MAX_INTENSITY_CAP.toFloat(),
            unit = SliderValueUnit.INTEGER,
            sliderModifier = Modifier.testTag("lovense_sheet_intensity_cap"),
        )
        if (status.toys.isNotEmpty()) {
            ThemedSectionTitle("Discovered Toys (${status.toys.size})")
            for (toy in status.toys) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Vibration, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                    Text(
                        text = buildString {
                            append(toy.displayName)
                            if (toy.battery >= 0) append(" · ${toy.battery}%")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        if (status.activeSessions.isNotEmpty()) {
            ThemedSectionTitle("Active Script Controllers (${status.activeSessions.size})")
            for (sess in status.activeSessions) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sess.objectName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text(sess.lastCommand, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                    ThemedButton(
                        onClick = { host.session.lovense.revokeObject(sess.objectId) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.social_social_and_rlva_deny))
                    }
                }
            }
        }
    }
}

