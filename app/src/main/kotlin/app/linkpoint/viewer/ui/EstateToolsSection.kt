package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedTextField

/**
 * Land Ownership (Buy / Reclaim / Deed to Group) & Estate Administration (Covenant, Broadcast,
 * Top Scripts/Colliders, Region Restart) controls displayed inside ParcelAdminScreen.
 */
@Composable
fun EstateToolsSection(
    host: ViewerHost,
    parcel: ParcelInfo,
    onStatus: (String) -> Unit,
) {
    val covenant by host.session.estateCovenant.collectAsState()
    val groups by host.session.groups.collectAsState()
    val activeGroupId by host.session.activeGroupId.collectAsState()
    var broadcastMsg by remember { mutableStateOf("") }
    var selectedDeedGroup by remember(groups, activeGroupId) {
        mutableStateOf(
            activeGroupId ?: parcel.groupId?.takeIf { it != UUID(0L, 0L) } ?: groups.firstOrNull()?.id,
        )
    }
    var groupMenuOpen by remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { host.session.requestEstateCovenant() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ThemedSectionTitle("Parcel Ownership & Deed")
        val isForSale = (parcel.parcelFlags and ParcelFlags.FOR_SALE) != 0L || parcel.salePrice > 0
        Text(
            text = if (isForSale) "For Sale: L$${parcel.salePrice} (${parcel.areaSqm} m²)"
            else "Area: ${parcel.areaSqm} m² · Not currently marked for sale",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(
                onClick = { confirmAction = "BUY" },
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("parcel_buy_btn"),
            ) {
                Icon(Icons.Filled.ShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_estate_tools_buy_land))
            }
            ThemedButton(
                onClick = { confirmAction = "RECLAIM" },
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("parcel_reclaim_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.settings_estate_tools_reclaim))
            }
        }

        if (groups.isNotEmpty()) {
            Box {
                val chosenName = groups.firstOrNull { it.id == selectedDeedGroup }?.name ?: "Choose Group"
                ThemedButton(
                    onClick = { groupMenuOpen = true },
                    modifier = Modifier.fillMaxWidth(),
                    variant = ThemedButtonVariant.OUTLINED,
                ) { Text(stringResource(R.string.settings_estate_tools_deed_group, chosenName)) }
                DropdownMenu(expanded = groupMenuOpen, onDismissRequest = { groupMenuOpen = false }) {
                    for (g in groups) {
                        DropdownMenuItem(
                            text = { Text(g.name) },
                            onClick = { selectedDeedGroup = g.id; groupMenuOpen = false },
                        )
                    }
                }
            }
            ThemedButton(
                onClick = { confirmAction = "DEED" },
                enabled = selectedDeedGroup != null,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("parcel_deed_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(Icons.Filled.Gavel, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_estate_tools_deed_parcel_to_group))
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ThemedSectionTitle("Region Estate & Covenant")
        val cov = covenant
        if (cov != null) {
            Text(stringResource(R.string.settings_estate_tools_estate, cov.estateName.ifBlank { "Unnamed Estate" }), style = MaterialTheme.typography.bodyMedium)
            val ownerLabel = host.session.knownName(cov.estateOwnerId) ?: cov.estateOwnerId.toString()
            Text(stringResource(R.string.settings_estate_tools_estate_owner, ownerLabel), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (cov.timestamp > 0L) {
                val dateStr = DateFormat.getDateTimeInstance().format(Date(cov.timestamp * 1000L))
                Text(stringResource(R.string.settings_estate_tools_covenant_updated, dateStr), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(stringResource(R.string.settings_estate_tools_covenant_notecard_uuid, cov.covenantId), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(stringResource(R.string.settings_estate_tools_fetching_estate_covenant), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ThemedButton(
            onClick = {
                host.session.requestEstateCovenant()
                onStatus("Requested estate covenant.")
            },
            modifier = Modifier.fillMaxWidth().testTag("estate_refresh_covenant_btn"),
            variant = ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(R.string.settings_estate_tools_refresh_estate_covenant)) }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ThemedSectionTitle("Estate Manager Actions")
        ThemedTextField(
            value = broadcastMsg,
            onValueChange = { broadcastMsg = it.take(254) },
            label = { Text(stringResource(R.string.settings_estate_tools_broadcast_region_notice_message)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                .testTag("estate_broadcast_input"),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(
                onClick = {
                    val sender = host.session.selfId?.let { host.session.knownName(it) } ?: "Estate Manager"
                    host.session.sendEstateOwnerMessage("simulatormessage", listOf(sender, broadcastMsg.trim()))
                    onStatus("Sent estate region broadcast.")
                    broadcastMsg = ""
                },
                enabled = broadcastMsg.isNotBlank(),
                modifier = Modifier.weight(1f).testTag("estate_broadcast_btn"),
            ) {
                Icon(Icons.Filled.Campaign, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_estate_tools_broadcast))
            }
            ThemedButton(
                onClick = {
                    host.session.sendEstateOwnerMessage("gettopscripts")
                    onStatus("Requested Top Scripts report.")
                },
                modifier = Modifier.weight(1f),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(R.string.settings_estate_tools_top_scripts)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(
                onClick = { confirmAction = "RESTART" },
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("estate_restart_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_estate_tools_restart_2m))
            }
            ThemedButton(
                onClick = {
                    host.session.sendEstateOwnerMessage("restart", listOf("-1"))
                    onStatus("Requested region restart cancellation.")
                },
                modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("estate_cancel_restart_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(R.string.settings_estate_tools_cancel_restart)) }
        }
    }

    confirmAction?.let { act ->
        val (title, body) = when (act) {
            "BUY" -> "Purchase Parcel?" to "Send ParcelBuy request for \"${parcel.name.ifBlank { "Parcel" }}\" (L$${parcel.salePrice})?"
            "RECLAIM" -> "Reclaim Parcel?" to "Reclaim parcel \"${parcel.name.ifBlank { "Parcel" }}\" as Estate Owner?"
            "DEED" -> "Deed Parcel to Group?" to "Transfer ownership of \"${parcel.name.ifBlank { "Parcel" }}\" to the selected group?"
            else -> "Restart Region?" to "Schedule a simulator restart in 120 seconds for all residents in this region?"
        }
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        when (act) {
                            "BUY" -> { host.session.buyCurrentParcel(); onStatus("Sent parcel purchase request.") }
                            "RECLAIM" -> { host.session.reclaimCurrentParcel(); onStatus("Sent parcel reclaim request.") }
                            "DEED" -> {
                                selectedDeedGroup?.let { gid ->
                                    host.session.deedCurrentParcelToGroup(gid)
                                    onStatus("Deeded parcel to group.")
                                }
                            }
                            "RESTART" -> {
                                host.session.sendEstateOwnerMessage("restart", listOf("120"))
                                onStatus("Scheduled 120s region restart.")
                            }
                        }
                        confirmAction = null
                    },
                ) { Text(stringResource(R.string.settings_estate_tools_confirm)) }
            },
            dismissButton = {
                ThemedButton(onClick = { confirmAction = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(R.string.settings_cache_settings_cancel)) }
            },
        )
    }
}
