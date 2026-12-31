package app.linkpoint.viewer.ui

import androidx.compose.runtime.*
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun GridSearchScreenState.GroupAndSecondarySheetsSection(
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
                    ?: ctx.getString(FeatureWorldToolsR.string.commerce_grid_search_fallback_founder)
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
                        FeatureWorldToolsR.string.commerce_grid_search_activated_tag,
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
                        ViewerResourceBridge.stringResByName("commerce_grid_search_group_chat_started", "Group chat started for %1\$s"),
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
                    ?: ctx.getString(ViewerResourceBridge.stringResByName("notif_fallback_resident", "Resident"))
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
