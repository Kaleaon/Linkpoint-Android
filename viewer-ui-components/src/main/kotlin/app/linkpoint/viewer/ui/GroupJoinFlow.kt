package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Stable
class GroupJoinController {
    var confirmFeeGroupId by mutableStateOf<UUID?>(null)
    var joining by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)

    fun isConfirmingFee(
        profile: GroupProfile,
        isMember: Boolean,
    ): Boolean = !isMember &&
        profile.openEnrollment &&
        profile.membershipFee > 0 &&
        confirmFeeGroupId == profile.groupId

    fun requestFeeConfirmation(groupId: UUID) {
        errorMessage = null
        confirmFeeGroupId = groupId
    }

    fun cancelFeeConfirmation() {
        confirmFeeGroupId = null
        errorMessage = null
    }

    fun reset() {
        confirmFeeGroupId = null
        joining = false
        errorMessage = null
    }
}

@Composable
fun rememberGroupJoinController(key: Any? = Unit): GroupJoinController = remember(key) { GroupJoinController() }

fun executeGroupJoin(
    scope: CoroutineScope,
    session: ViewerSession,
    context: Context,
    profile: GroupProfile,
    disconnectedMessage: String,
    controller: GroupJoinController,
    onJoined: (successMessage: String) -> Unit,
    onFailed: (errorMessage: String) -> Unit = {},
    joinGroup: suspend (UUID) -> Boolean = { session.joinGroup(it) },
) {
    val _ = scope.launch {
        controller.joining = true
        controller.errorMessage = null
        try {
            val groupName = profile.name.ifBlank {
                context.getString(UiComponentsR.string.commerce_grid_search_fallback_group)
            }
            val isolatedName = LocaleFormatters.isolateBidi(groupName)
            val couldNotJoinMessage = context.getString(
                UiComponentsR.string.commerce_grid_search_could_not_join_group,
                isolatedName,
            )
            var joined = false
            var unexpectedFailure: Throwable? = null
            val dispatched = runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMessage,
                onDisconnected = { message ->
                    controller.errorMessage = message
                    onFailed(message)
                },
            ) {
                val result = runCatching { joinGroup(profile.groupId) }
                val failure = result.exceptionOrNull()
                if (failure is CancellationException) throw failure
                if (failure is IllegalStateException) throw failure
                if (failure != null) {
                    unexpectedFailure = failure
                } else {
                    joined = result.getOrDefault(false)
                }
            }
            if (dispatched) {
                val failure = unexpectedFailure
                when {
                    failure != null -> {
                        val message = failure.toUserFacingError(
                            context = context,
                            fallbackMessage = couldNotJoinMessage,
                            logTag = "GroupJoinFlow",
                        )
                        controller.errorMessage = message
                        onFailed(message)
                    }

                    joined -> {
                        val successMessage = context.getString(
                            UiComponentsR.string.commerce_grid_search_joined_group,
                            isolatedName,
                        )
                        controller.confirmFeeGroupId = null
                        controller.errorMessage = null
                        onJoined(successMessage)
                    }

                    else -> {
                        controller.errorMessage = couldNotJoinMessage
                        onFailed(couldNotJoinMessage)
                    }
                }
            }
        } finally {
            controller.joining = false
        }
    }
}

@Composable
fun GroupJoinFeeConfirmationNotice(
    profile: GroupProfile,
    modifier: Modifier = Modifier,
) {
    val fallbackGroupName = stringResource(UiComponentsR.string.commerce_grid_search_fallback_group)
    val groupName = profile.name.ifBlank { fallbackGroupName }
    Text(
        text = stringResource(
            UiComponentsR.string.commerce_grid_search_joining_has_a_membership_fee,
            LocaleFormatters.isolateBidi(groupName),
            LocaleFormatters.formatInteger(profile.membershipFee),
        ),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.tertiary,
        modifier = modifier,
    )
}

@Composable
fun GroupJoinCancelButton(
    controller: GroupJoinController,
    modifier: Modifier = Modifier,
    testTag: String? = null,
) {
    val buttonModifier = if (testTag != null) {
        modifier.defaultMinSize(minHeight = 48.dp).testTag(testTag)
    } else {
        modifier.defaultMinSize(minHeight = 48.dp)
    }
    ThemedButton(
        onClick = { controller.cancelFeeConfirmation() },
        enabled = !controller.joining,
        modifier = buttonModifier,
        variant = ThemedButtonVariant.OUTLINED,
    ) {
        Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_cancel", "Cancel")))
    }
}

@Composable
fun GroupJoinConfirmButton(
    profile: GroupProfile,
    controller: GroupJoinController,
    enabled: Boolean,
    onConfirmJoin: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    loaderTestTag: String? = null,
) {
    val buttonModifier = if (testTag != null) {
        modifier.defaultMinSize(minHeight = 48.dp).testTag(testTag)
    } else {
        modifier.defaultMinSize(minHeight = 48.dp)
    }
    ThemedButton(
        enabled = enabled && !controller.joining,
        onClick = onConfirmJoin,
        modifier = buttonModifier,
        variant = ThemedButtonVariant.PRIMARY,
    ) {
        if (controller.joining) {
            GroupJoinInlineLoaderContent(loaderTestTag = loaderTestTag)
        } else {
            Text(
                stringResource(
                    UiComponentsR.string.commerce_grid_search_confirm_join_l,
                    LocaleFormatters.formatInteger(profile.membershipFee),
                ),
            )
        }
    }
}

@Composable
fun GroupJoinPrimaryButton(
    profile: GroupProfile,
    controller: GroupJoinController,
    enabled: Boolean,
    joinFreeLabel: String,
    joinWithFeeLabel: String,
    onJoinFree: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    loaderTestTag: String? = null,
) {
    val buttonModifier = if (testTag != null) {
        modifier.defaultMinSize(minHeight = 48.dp).testTag(testTag)
    } else {
        modifier.defaultMinSize(minHeight = 48.dp)
    }
    ThemedButton(
        enabled = enabled && !controller.joining,
        onClick = {
            if (profile.membershipFee > 0) {
                controller.requestFeeConfirmation(profile.groupId)
            } else {
                onJoinFree()
            }
        },
        modifier = buttonModifier,
        variant = ThemedButtonVariant.PRIMARY,
    ) {
        if (controller.joining) {
            GroupJoinInlineLoaderContent(loaderTestTag = loaderTestTag)
        } else {
            Text(if (profile.membershipFee > 0) joinWithFeeLabel else joinFreeLabel)
        }
    }
}

@Composable
fun GroupJoinActionButtons(
    profile: GroupProfile,
    isMember: Boolean,
    isConnected: Boolean,
    controller: GroupJoinController,
    onDispatchJoin: () -> Unit,
    joinTestTag: String,
    confirmTestTag: String,
    cancelTestTag: String? = null,
    loaderTestTag: String? = null,
    joinFreeLabel: String = stringResource(UiComponentsR.string.commerce_grid_search_join_group),
    joinWithFeeLabel: String = stringResource(
        UiComponentsR.string.commerce_grid_search_join_with_fee,
        LocaleFormatters.formatLinden(profile.membershipFee, template = "L$%s"),
    ),
    requireConnectedToEnable: Boolean = true,
) {
    val buttonsEnabled = if (requireConnectedToEnable) isConnected else true
    if (controller.isConfirmingFee(profile, isMember)) {
        GroupJoinCancelButton(
            controller = controller,
            testTag = cancelTestTag,
        )
        GroupJoinConfirmButton(
            profile = profile,
            controller = controller,
            enabled = buttonsEnabled,
            onConfirmJoin = onDispatchJoin,
            testTag = confirmTestTag,
            loaderTestTag = loaderTestTag,
        )
    } else {
        GroupJoinPrimaryButton(
            profile = profile,
            controller = controller,
            enabled = buttonsEnabled,
            joinFreeLabel = joinFreeLabel,
            joinWithFeeLabel = joinWithFeeLabel,
            onJoinFree = onDispatchJoin,
            testTag = joinTestTag,
            loaderTestTag = loaderTestTag,
        )
    }
}

@Composable
private fun GroupJoinInlineLoaderContent(
    loaderTestTag: String? = null,
) {
    val loaderModifier = if (loaderTestTag != null) {
        Modifier.testTag(loaderTestTag)
    } else {
        Modifier
    }
    CrystalLoader(
        size = 16.dp,
        variant = CrystalLoaderVariant.Inline,
        contentDescription = null,
        modifier = loaderModifier,
    )
    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
    Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_joining_group", "Joining…")))
}
