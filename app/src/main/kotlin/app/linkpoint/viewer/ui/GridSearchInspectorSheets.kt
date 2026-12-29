package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.R
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus

@Composable
internal fun GridSearchScreenState.RegionAndPlaceInspectorSheets(
    isConnected: Boolean,
    searchState: GridSearchState,
    parcelFallbackLabel: String,
    teleportLabel: String,
) {
    if (regionDialogOpen) {
        ThemedDialog(
            title = stringResource(R.string.commerce_grid_search_region_dialog_title),
            subtitle = stringResource(R.string.commerce_grid_search_region_dialog_subtitle),
            onDismissRequest = { regionDialogOpen = false },
            maxWidth = 460.dp,
            modifier = Modifier.testTag("grid_search_region_dialog"),
        ) {
            ThemedTextField(
                value = regionDraft,
                onValueChange = { regionDraft = it },
                label = { Text(stringResource(R.string.commerce_grid_search_region_input_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        val nextRegion = regionDraft.trim()
                        regionFilter = nextRegion
                        regionDialogOpen = false
                        if (query.isNotBlank() || searchState.hasSearched) {
                            submitSearch(targetQueryStart = 0, region = nextRegion)
                        }
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("grid_search_region_input"),
            )
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) {
                ThemedButton(
                    onClick = {
                        regionDraft = ""
                        regionFilter = ""
                        regionDialogOpen = false
                        if (query.isNotBlank() || searchState.hasSearched) {
                            submitSearch(targetQueryStart = 0, region = "")
                        }
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_region_clear"),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_clear_action))
                }
                ThemedButton(
                    onClick = {
                        val nextRegion = regionDraft.trim()
                        regionFilter = nextRegion
                        regionDialogOpen = false
                        if (query.isNotBlank() || searchState.hasSearched) {
                            submitSearch(targetQueryStart = 0, region = nextRegion)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_region_apply"),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_region_apply))
                }
            }
        }
    }

    // Place Inspector Sheet (resolved via ParcelInfoRequest -> ParcelInfoReply)
    selectedPlace?.let { info ->
        GridSearchPlaceDetailDialog(
            info = info,
            parcelFallbackLabel = parcelFallbackLabel,
            isConnected = isConnected,
            onOpenOwnerProfile = {
                val ownerId = info.ownerId
                val ownerName = host.session.knownName(ownerId)
                    ?: ctx.getString(R.string.notif_fallback_resident)
                selectedPlace = null
                host.openProfile(ownerId, ownerName)
            },
            onShowOnMap = {
                val sim = info.simName
                val dest = SlurlDestination(
                    region = sim,
                    x = info.localX.toInt(),
                    y = info.localY.toInt(),
                    z = info.localZ.toInt(),
                )
                selectedPlace = null
                host.openLocationOnMap(dest)
            },
            onTeleport = {
                val label = "${info.name.ifBlank { info.simName }} (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})"
                val handle = info.regionHandle
                if (handle != 0L) {
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = {
                                statusIsError = true
                                statusMessage = it
                            },
                        ) {
                            host.session.teleportByRegionHandle(
                                regionHandle = handle,
                                x = info.localX,
                                y = info.localY,
                                z = info.localZ,
                                destinationLabel = label,
                            )
                        }
                    ) {
                        selectedPlace = null
                    }
                } else if (info.simName.isNotBlank()) {
                    if (isConnected) {
                        selectedPlace = null
                        host.teleportToLocation(info.simName, info.localX, info.localY, info.localZ)
                    } else {
                        statusIsError = true
                        statusMessage = disconnectedMsg
                    }
                } else {
                    selectedPlace = null
                    statusIsError = true
                    statusMessage = ctx.getString(
                        R.string.commerce_grid_search_destination_coords_unavailable,
                        LocaleFormatters.isolateBidi(info.name),
                    )
                }
            },
            onDismiss = { selectedPlace = null },
        )
    }
}

@Composable
internal fun GridSearchScreenState.GroupAndSecondarySheetsSection(
    isConnected: Boolean,
    myGroups: List<GroupInfo>,
    savedReminders: List<ScheduledEventReminder>,
    activeGridScope: String,
    teleportLabel: String,
) {
    // Group Inspector Sheet (resolved via GroupProfileRequest -> GroupProfileReply)
    selectedGroup?.let { profile ->
        val isMember = myGroups.any { it.id == profile.groupId }
        val needsFeeConfirmation = groupJoinController.isConfirmingFee(profile, isMember)
        val canSetGroup = rememberRlvaCanSetGroup(host)
        GridSearchGroupDetailDialog(
            profile = profile,
            isMember = isMember,
            needsFeeConfirmation = needsFeeConfirmation,
            isConnected = isConnected,
            canSetGroup = canSetGroup,
            groupJoinController = groupJoinController,
            onOpenFounderProfile = {
                val founderId = profile.founderId
                val founderName = host.session.knownName(founderId)
                    ?: ctx.getString(R.string.commerce_grid_search_fallback_founder)
                selectedGroup = null
                groupJoinController.cancelFeeConfirmation()
                host.openProfile(founderId, founderName)
            },
            onActivateTag = {
                var activated = false
                if (runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = {
                            statusIsError = true
                            statusMessage = it
                        },
                    ) {
                        activated = host.session.activateGroup(profile.groupId)
                    } && activated
                ) {
                    statusIsError = false
                    statusMessage = ctx.getString(
                        R.string.commerce_grid_search_activated_tag,
                        LocaleFormatters.isolateBidi(profile.name),
                    )
                }
            },
            onStartGroupChat = {
                if (runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = {
                            statusIsError = true
                            statusMessage = it
                        },
                    ) {
                        host.session.startGroupSession(profile.groupId)
                    }
                ) {
                    host.groupTarget.value = profile.groupId to profile.name
                    statusIsError = false
                    statusMessage = ctx.getString(
                        R.string.commerce_grid_search_group_chat_started,
                        LocaleFormatters.isolateBidi(profile.name),
                    )
                    selectedGroup = null
                }
            },
            onDispatchJoin = {
                executeGroupJoin(
                    scope = scope,
                    session = host.session,
                    context = ctx,
                    profile = profile,
                    disconnectedMessage = disconnectedMsg,
                    controller = groupJoinController,
                    onJoined = { message ->
                        statusIsError = false
                        statusMessage = message
                        selectedGroup = null
                    },
                    onFailed = { message ->
                        statusIsError = true
                        statusMessage = message
                    },
                )
            },
            onDismiss = {
                selectedGroup = null
                groupJoinController.cancelFeeConfirmation()
            },
        )
    }

    selectedClassified?.let { detail ->
        val lx = ((detail.posGlobalX % 256.0) + 256.0) % 256.0
        val ly = ((detail.posGlobalY % 256.0) + 256.0) % 256.0
        GridSearchClassifiedDetailDialog(
            detail = detail,
            isConnected = isConnected,
            onOpenCreatorProfile = {
                val creatorId = detail.creatorId
                val creatorName = host.session.knownName(creatorId)
                    ?: ctx.getString(R.string.notif_fallback_resident)
                selectedClassified = null
                host.openProfile(creatorId, creatorName)
            },
            onShowOnMap = {
                val dest = SlurlDestination(
                    region = detail.simName,
                    x = lx.toInt(),
                    y = ly.toInt(),
                    z = detail.posGlobalZ.toInt(),
                )
                selectedClassified = null
                host.openLocationOnMap(dest)
            },
            onTeleport = {
                if (isConnected) {
                    val sim = detail.simName
                    val tz = detail.posGlobalZ.toFloat()
                    selectedClassified = null
                    host.teleportToLocation(sim, lx.toFloat(), ly.toFloat(), tz)
                } else {
                    statusIsError = true
                    statusMessage = disconnectedMsg
                }
            },
            onDismiss = { selectedClassified = null },
        )
    }
}
