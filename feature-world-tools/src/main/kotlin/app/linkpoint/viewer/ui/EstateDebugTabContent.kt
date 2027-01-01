package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.viewer.ViewerHost
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun EstateDebugTabContent(
    host: ViewerHost,
    isConnected: Boolean,
    canManageEstate: Boolean,
    canEdit: Boolean,
    simConsoleCapability: app.linkpoint.core.model.RegionDebugConsoleCapability,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    disableScripts: Boolean,
    disableCollisions: Boolean,
    disablePhysics: Boolean,
    onDisableScriptsChange: (Boolean) -> Unit,
    onDisableCollisionsChange: (Boolean) -> Unit,
    onDisablePhysicsChange: (Boolean) -> Unit,
    onRequestDebugConfirm: (Triple<Boolean, Boolean, Boolean>) -> Unit,
    returnTargetInput: String,
    selectedReturnTarget: Pair<UUID, String>?,
    nearbyAvatars: List<app.linkpoint.core.model.NearbyAvatar>,
    knownNames: Map<UUID, String>,
    returnScriptedOnly: Boolean,
    returnOthersLandOnly: Boolean,
    returnAllEstateRegions: Boolean,
    onReturnTargetInputChange: (String) -> Unit,
    onChooseResident: () -> Unit,
    onReturnScriptedOnlyChange: (Boolean) -> Unit,
    onReturnOthersLandOnlyChange: (Boolean) -> Unit,
    onReturnAllEstateRegionsChange: (Boolean) -> Unit,
    onRequestObjectReturnConfirm: (PendingObjectReturn) -> Unit,
    onOpenRegionDebugConsole: () -> Unit,
) {
    val context = LocalContext.current
    val resolvedReturnTarget = remember(
        returnTargetInput,
        selectedReturnTarget,
        nearbyAvatars,
        knownNames,
    ) {
        resolveResidentTarget(
            raw = returnTargetInput,
            selected = selectedReturnTarget,
            nearbyAvatars = nearbyAvatars,
            knownNames = knownNames,
            lookupKnownName = host.session::knownName,
        )
    }
    EstateDebugSwitchesCard(
        disableScripts = disableScripts,
        disableCollisions = disableCollisions,
        disablePhysics = disablePhysics,
        canEdit = canEdit,
        onDisableScriptsChange = onDisableScriptsChange,
        onDisableCollisionsChange = onDisableCollisionsChange,
        onDisablePhysicsChange = onDisablePhysicsChange,
        onApply = {
            if (disableScripts || disablePhysics) {
                onRequestDebugConfirm(Triple(disableScripts, disableCollisions, disablePhysics))
            } else if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                    host.session.setRegionDebug(disableScripts, disableCollisions, disablePhysics)
                }
            ) {
                onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_applied_debug_switches))
            }
        },
    )
    EstateObjectReturnCard(
        targetInput = returnTargetInput,
        scriptedOnly = returnScriptedOnly,
        othersLandOnly = returnOthersLandOnly,
        allEstateRegions = returnAllEstateRegions,
        canEdit = canEdit,
        hasResolvedTarget = resolvedReturnTarget != null,
        worldInput = host.worldInput,
        onTargetInputChange = onReturnTargetInputChange,
        onChooseResident = onChooseResident,
        onScriptedOnlyChange = onReturnScriptedOnlyChange,
        onOthersLandOnlyChange = onReturnOthersLandOnlyChange,
        onAllEstateRegionsChange = onReturnAllEstateRegionsChange,
        onReturnClick = {
            val target = resolvedReturnTarget ?: return@EstateObjectReturnCard
            onRequestObjectReturnConfirm(
                PendingObjectReturn(
                    targetId = target.first,
                    label = target.second,
                    scriptedOnly = returnScriptedOnly,
                    othersLandOnly = returnOthersLandOnly,
                    allEstateRegions = returnAllEstateRegions,
                ),
            )
        },
    )
    EstateRegionDebugConsoleCard(
        isConnected = isConnected,
        canManageEstate = canManageEstate,
        simConsoleCapability = simConsoleCapability,
        onOpenConsole = onOpenRegionDebugConsole,
    )
}
