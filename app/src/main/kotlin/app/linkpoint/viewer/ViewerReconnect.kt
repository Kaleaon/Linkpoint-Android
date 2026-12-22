package app.linkpoint.viewer

import app.linkpoint.core.login.LoginRetryClassifier
import app.linkpoint.core.mcp.AutomationContextSnapshot
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.ReconnectAttemptResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private sealed class ReconnectAttemptOutcome {
    data object Connected : ReconnectAttemptOutcome()
    data object NeedsMfa : ReconnectAttemptOutcome()
    data class PermanentFailure(val code: String?) : ReconnectAttemptOutcome()
    data object Retry : ReconnectAttemptOutcome()
    data object UserAborted : ReconnectAttemptOutcome()
}

internal suspend fun awaitReconnectAttempt(
    userWantsConnected: StateFlow<Boolean>,
    connectionState: StateFlow<ConnectionState>,
    loginUiState: StateFlow<LoginUi>,
    onNeedsMfa: () -> Unit,
    onPermanentFailure: (code: String?) -> Unit = { _ -> onNeedsMfa() },
    onTimeoutCleanup: suspend () -> Unit,
    timeoutMs: Long = 45_000L,
): ReconnectAttemptResult {
    var seenAttemptActivity = false
    val outcome = try {
        withTimeoutOrNull(timeoutMs) {
            combine(
                userWantsConnected,
                connectionState,
                loginUiState,
            ) { wantsConnected, state, ui ->
                Triple(wantsConnected, state, ui)
            }.mapNotNull { (wantsConnected, state, ui) ->
                when {
                    !wantsConnected -> ReconnectAttemptOutcome.UserAborted

                    state == ConnectionState.CONNECTED -> ReconnectAttemptOutcome.Connected

                    ui is LoginUi.NeedsMfa -> ReconnectAttemptOutcome.NeedsMfa

                    ui is LoginUi.Failed && state == ConnectionState.DISCONNECTED -> {
                        if (LoginRetryClassifier.classify(ui.code) == ReconnectAttemptResult.ABORT) {
                            ReconnectAttemptOutcome.PermanentFailure(ui.code)
                        } else {
                            ReconnectAttemptOutcome.Retry
                        }
                    }

                    state == ConnectionState.CONNECTING || ui is LoginUi.Working -> {
                        seenAttemptActivity = true
                        null
                    }

                    seenAttemptActivity && state == ConnectionState.DISCONNECTED && ui is LoginUi.Idle -> {
                        ReconnectAttemptOutcome.Retry
                    }

                    else -> null
                }
            }.first()
        }
    } catch (e: CancellationException) {
        if (connectionState.value != ConnectionState.CONNECTED) {
            withContext(NonCancellable) {
                onTimeoutCleanup()
            }
        }
        throw e
    }

    return when (outcome) {
        ReconnectAttemptOutcome.Connected -> ReconnectAttemptResult.CONNECTED

        ReconnectAttemptOutcome.NeedsMfa -> {
            onNeedsMfa()
            ReconnectAttemptResult.ABORT
        }

        is ReconnectAttemptOutcome.PermanentFailure -> {
            onPermanentFailure(outcome.code)
            ReconnectAttemptResult.ABORT
        }

        ReconnectAttemptOutcome.Retry -> ReconnectAttemptResult.RETRY

        ReconnectAttemptOutcome.UserAborted -> {
            onTimeoutCleanup()
            ReconnectAttemptResult.ABORT
        }

        null -> {
            if (!userWantsConnected.value) {
                onTimeoutCleanup()
                ReconnectAttemptResult.ABORT
            } else if (connectionState.value == ConnectionState.CONNECTED) {
                ReconnectAttemptResult.CONNECTED
            } else {
                onTimeoutCleanup()
                ReconnectAttemptResult.RETRY
            }
        }
    }
}

internal fun buildAutomationContextSnapshot(
    regionName: String? = null,
    regionHandle: Long? = null,
    parcelLocalId: Int? = null,
    parcelName: String? = null,
    powerState: app.linkpoint.viewer.world.DevicePowerState = app.linkpoint.viewer.world.DevicePowerState(),
    appInForeground: Boolean = true,
    gridScope: String? = null,
): AutomationContextSnapshot = AutomationContextSnapshot(
    regionName = regionName,
    regionHandle = regionHandle,
    parcelLocalId = parcelLocalId,
    parcelName = parcelName,
    batterySaverActive = powerState.effectiveBatterySaver,
    thermalThrottlingActive = powerState.isThermalProtectionActive,
    appInForeground = appInForeground,
    gridScope = gridScope,
)
