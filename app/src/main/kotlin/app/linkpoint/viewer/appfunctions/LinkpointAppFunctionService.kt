package app.linkpoint.viewer.appfunctions

import android.app.appfunctions.AppFunctionException
import android.app.appfunctions.AppFunctionService
import android.app.appfunctions.ExecuteAppFunctionRequest
import android.app.appfunctions.ExecuteAppFunctionResponse
import android.content.pm.SigningInfo
import android.os.Build
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import app.linkpoint.viewer.LocalizedContextProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android 17 (API 36+) platform [AppFunctionService] exposing Linkpoint's safe `McpCatalog`
 * tools and saved `QuickRoutine` workflows directly to on-device system agents (e.g. Gemini)
 * without starting `McpBridgeService` or binding local HTTP sockets.
 */
@RequiresApi(Build.VERSION_CODES.BAKLAVA)
class LinkpointAppFunctionService : AppFunctionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onExecuteFunction(
        request: ExecuteAppFunctionRequest,
        callingPackage: String,
        signingInfo: SigningInfo,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<ExecuteAppFunctionResponse, AppFunctionException>,
    ) {
        val job = serviceScope.launch {
            val localizedContext = LocalizedContextProvider.wrap(applicationContext)
            try {
                val execContext = AppFunctionsDispatcher.resolveExecutionContext(applicationContext)
                if (execContext == null) {
                    callback.onError(
                        AppFunctionException(
                            AppFunctionException.ERROR_SYSTEM_ERROR,
                            AppFunctionErrorReason.RuntimeUnavailable.formatLocalized(localizedContext),
                        ),
                    )
                    return@launch
                }

                val schema = AppFunctionsDispatcher.schemaForFunctionId(request.functionIdentifier)
                val jsonArgs = Api36AppFunctionsMarshaler.genericDocumentToJsonObject(
                    document = request.parameters,
                    inputSchema = schema,
                )

                when (
                    val result = AppFunctionsDispatcher.dispatch(
                        functionIdentifier = request.functionIdentifier,
                        arguments = jsonArgs,
                        callingPackage = callingPackage,
                        execContext = execContext,
                    )
                ) {
                    is AppFunctionDispatchResult.Success -> {
                        callback.onResult(Api36AppFunctionsMarshaler.encodeResponse(result.executionResult))
                    }

                    is AppFunctionDispatchResult.Error -> {
                        callback.onError(
                            AppFunctionException(
                                mapErrorCode(result.kind),
                                result.formatMessage(localizedContext),
                            ),
                        )
                    }
                }
            } catch (_: CancellationException) {
                callback.onError(
                    AppFunctionException(
                        AppFunctionException.ERROR_CANCELLED,
                        AppFunctionErrorReason.Cancelled.formatLocalized(localizedContext),
                    ),
                )
            } catch (t: Throwable) {
                callback.onError(
                    AppFunctionException(
                        AppFunctionException.ERROR_APP_UNKNOWN_ERROR,
                        AppFunctionErrorReason.Unexpected(t.message).formatLocalized(localizedContext),
                    ),
                )
            }
        }

        cancellationSignal.setOnCancelListener {
            job.cancel()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun mapErrorCode(kind: AppFunctionErrorKind): Int = when (kind) {
        AppFunctionErrorKind.DISABLED -> AppFunctionException.ERROR_DISABLED
        AppFunctionErrorKind.DENIED -> AppFunctionException.ERROR_DENIED
        AppFunctionErrorKind.FUNCTION_NOT_FOUND -> AppFunctionException.ERROR_FUNCTION_NOT_FOUND
        AppFunctionErrorKind.INVALID_ARGUMENT -> AppFunctionException.ERROR_INVALID_ARGUMENT
        AppFunctionErrorKind.APP_ERROR -> AppFunctionException.ERROR_APP_UNKNOWN_ERROR
    }
}
