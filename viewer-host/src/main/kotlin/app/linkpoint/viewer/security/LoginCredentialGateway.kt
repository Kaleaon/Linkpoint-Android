package app.linkpoint.viewer.security

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPasswordOption
import androidx.credentials.PasswordCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialNoCreateOptionException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import kotlinx.coroutines.CancellationException
import java.util.Locale

/** One-shot request emitted after a successful remote login to offer saving credentials via Android Credential Manager. */
data class PendingCredentialSave(
    val id: String,
    val gridKey: String,
    val residentName: String,
    val password: String,
)

/** Parsed resident name and resolved grid key extracted from a Credential Manager password identifier. */
data class ResolvedCredentialIdentity(
    val residentName: String,
    val gridKey: String,
    val matchedKnownGrid: Boolean,
)

/** Typed failure category for Android Credential Manager operations. */
enum class CredentialFailureReason {
    PROVIDER_ERROR,
    UNEXPECTED,
}

/** Outcome of retrieving a saved password from Android Credential Manager. */
sealed interface CredentialGetResult {
    data class Success(val id: String, val password: String) : CredentialGetResult
    data object Cancelled : CredentialGetResult
    data object NoCredential : CredentialGetResult
    data object Unsupported : CredentialGetResult
    data class Failed(val reason: CredentialFailureReason = CredentialFailureReason.UNEXPECTED) : CredentialGetResult
}

/** Outcome of saving a password to Android Credential Manager. */
sealed interface CredentialSaveResult {
    data object Saved : CredentialSaveResult
    data object Cancelled : CredentialSaveResult
    data object Unsupported : CredentialSaveResult
    data class Failed(val reason: CredentialFailureReason = CredentialFailureReason.UNEXPECTED) : CredentialSaveResult
}

/**
 * Formats and parses grid-qualified Credential Manager identifiers (`<residentName>@<gridKey>`).
 * Plain legacy usernames without `@` and unknown custom grid keys fall back to the active grid.
 */
object LoginCredentialCodec {
    fun normalizeGridKey(gridKey: String): String = gridKey.trim().lowercase(Locale.US)

    fun formatIdentifier(residentName: String, gridKey: String): String {
        val cleanName = residentName.trim()
        val cleanGrid = normalizeGridKey(gridKey)
        return if (cleanGrid.isEmpty()) cleanName else "$cleanName@$cleanGrid"
    }

    fun parseIdentifier(
        rawId: String,
        fallbackGridKey: String,
        availableGrids: Iterable<Grid> = emptyList(),
    ): ResolvedCredentialIdentity {
        val trimmed = rawId.trim()
        val resolvedFallback = resolveKnownGridKey(fallbackGridKey, availableGrids) ?: Grid.AGNI.key
        val atIndex = trimmed.lastIndexOf('@')
        if (atIndex <= 0 || atIndex == trimmed.lastIndex) {
            return ResolvedCredentialIdentity(
                residentName = trimmed,
                gridKey = resolvedFallback,
                matchedKnownGrid = false,
            )
        }
        val residentName = trimmed.substring(0, atIndex).trim()
        val parsedGridKey = normalizeGridKey(trimmed.substring(atIndex + 1))
        if (residentName.isEmpty() || parsedGridKey.isEmpty()) {
            return ResolvedCredentialIdentity(
                residentName = trimmed,
                gridKey = resolvedFallback,
                matchedKnownGrid = false,
            )
        }
        val matchedGridKey = resolveKnownGridKey(parsedGridKey, availableGrids)
        return if (matchedGridKey != null) {
            ResolvedCredentialIdentity(
                residentName = residentName,
                gridKey = matchedGridKey,
                matchedKnownGrid = true,
            )
        } else {
            ResolvedCredentialIdentity(
                residentName = residentName,
                gridKey = resolvedFallback,
                matchedKnownGrid = false,
            )
        }
    }

    fun resolveKnownGridKey(
        rawGridKey: String,
        customGrids: Iterable<Grid> = emptyList(),
    ): String? {
        val normalized = normalizeGridKey(rawGridKey)
        if (normalized.isEmpty()) return null
        if (normalized == Grid.LEGACY_MOCK_KEY) return Grid.LOCAL.key
        val presetMatch = Grid.ALL.firstOrNull {
            it.kind == DestinationKind.LINDEN_GRID && it.key.equals(normalized, ignoreCase = true)
        }
        if (presetMatch != null) return presetMatch.key
        val customMatch = customGrids.firstOrNull {
            it.kind == DestinationKind.LINDEN_GRID && it.key.equals(normalized, ignoreCase = true)
        }
        return customMatch?.key
    }
}

/** Pure JVM-testable policy for Credential Manager prompts and save eligibility. */
object LoginCredentialPolicy {
    fun isLocalOrWorldGrid(gridKey: String): Boolean {
        val normalized = LoginCredentialCodec.normalizeGridKey(gridKey)
        return normalized == Grid.LOCAL.key ||
            normalized == Grid.LEGACY_MOCK_KEY ||
            normalized.startsWith("world:")
    }

    fun shouldOfferSave(
        gridKey: String,
        residentName: String,
        password: String,
        passwordEditedManually: Boolean,
        isAutoReconnect: Boolean = false,
    ): Boolean {
        if (isAutoReconnect) return false
        if (isLocalOrWorldGrid(gridKey)) return false
        if (residentName.isBlank() || password.isEmpty()) return false
        return passwordEditedManually
    }

    fun shouldAutoPromptOnLaunch(
        savedAccountsEmpty: Boolean,
        passwordBlank: Boolean,
        isWorking: Boolean,
        isLindenGrid: Boolean,
        alreadyAttemptedThisSession: Boolean,
        dismissedThisSession: Boolean,
    ): Boolean = savedAccountsEmpty &&
        passwordBlank &&
        !isWorking &&
        isLindenGrid &&
        !alreadyAttemptedThisSession &&
        !dismissedThisSession

    fun mapGetCredentialException(exception: GetCredentialException): CredentialGetResult = when (exception) {
        is GetCredentialCancellationException -> CredentialGetResult.Cancelled

        is NoCredentialException -> CredentialGetResult.NoCredential

        is GetCredentialUnsupportedException -> CredentialGetResult.Unsupported

        else -> {
            val _ = runCatching {
                Log.w(
                    "LoginCredentialGateway",
                    "Credential retrieval failed (${exception::class.java.simpleName}): ${exception.errorMessage ?: exception.message}",
                    exception,
                )
            }
            CredentialGetResult.Failed(CredentialFailureReason.PROVIDER_ERROR)
        }
    }

    fun mapCreateCredentialException(exception: CreateCredentialException): CredentialSaveResult = when (exception) {
        is CreateCredentialCancellationException -> CredentialSaveResult.Cancelled

        is CreateCredentialUnsupportedException,
        is CreateCredentialNoCreateOptionException,
        -> CredentialSaveResult.Unsupported

        else -> {
            val _ = runCatching {
                Log.w(
                    "LoginCredentialGateway",
                    "Credential save failed (${exception::class.java.simpleName}): ${exception.errorMessage ?: exception.message}",
                    exception,
                )
            }
            CredentialSaveResult.Failed(CredentialFailureReason.PROVIDER_ERROR)
        }
    }
}

/**
 * Testable gateway wrapping Jetpack [CredentialManager].
 * Always accepts an [Activity] (never an [android.app.Application] context) so OS bottom sheets render reliably.
 */
interface LoginCredentialGateway {
    suspend fun getPasswordCredential(activity: Activity): CredentialGetResult
    suspend fun savePasswordCredential(activity: Activity, id: String, password: String): CredentialSaveResult
}

/** Production [LoginCredentialGateway] backed by Jetpack [CredentialManager]. */
class AndroidLoginCredentialGateway(
    private val credentialManagerFactory: (Activity) -> CredentialManager = { CredentialManager.create(it) },
) : LoginCredentialGateway {
    override suspend fun getPasswordCredential(activity: Activity): CredentialGetResult = try {
        val manager = credentialManagerFactory(activity)
        val request = GetCredentialRequest(
            credentialOptions = listOf(GetPasswordOption()),
        )
        val response = manager.getCredential(context = activity, request = request)
        val passwordCredential = response.credential as? PasswordCredential
        if (passwordCredential != null) {
            CredentialGetResult.Success(
                id = passwordCredential.id,
                password = passwordCredential.password,
            )
        } else {
            CredentialGetResult.NoCredential
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: GetCredentialException) {
        LoginCredentialPolicy.mapGetCredentialException(e)
    } catch (e: Exception) {
        val _ = runCatching {
            Log.w("LoginCredentialGateway", "Unexpected credential retrieval error (${e::class.java.simpleName}): ${e.message}", e)
        }
        CredentialGetResult.Failed(CredentialFailureReason.UNEXPECTED)
    }

    override suspend fun savePasswordCredential(
        activity: Activity,
        id: String,
        password: String,
    ): CredentialSaveResult = try {
        val manager = credentialManagerFactory(activity)
        val request = CreatePasswordRequest(id = id, password = password)
        val _ = manager.createCredential(context = activity, request = request)
        CredentialSaveResult.Saved
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: CreateCredentialException) {
        LoginCredentialPolicy.mapCreateCredentialException(e)
    } catch (e: Exception) {
        val _ = runCatching {
            Log.w("LoginCredentialGateway", "Unexpected credential save error (${e::class.java.simpleName}): ${e.message}", e)
        }
        CredentialSaveResult.Failed(CredentialFailureReason.UNEXPECTED)
    }
}

/** Unwraps [ContextWrapper] chains to find the hosting [Activity], or null when only an Application context is present. */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
