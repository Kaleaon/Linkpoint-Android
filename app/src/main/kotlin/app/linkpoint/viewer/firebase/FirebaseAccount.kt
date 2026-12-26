package app.linkpoint.viewer.firebase

import android.content.Context
import kotlinx.coroutines.flow.Flow

/**
 * Linkpoint account backed by Firebase Authentication and Cloud Firestore.
 *
 * This is the app's own cloud account (email/password or Google), separate
 * from Second Life / OpenSim grid logins. On sign-in the profile is mirrored
 * to the Firestore document `users/{uid}`; Firestore security rules restrict
 * that document to its owner (see `firestore.rules` at the repo root).
 */
data class FirebaseAccountUser(
    val uid: String,
    val email: String?,
    val displayName: String?,
    val photoUrl: String?,
    val providerIds: List<String>,
)

/** Why a Firebase account operation did not complete. */
enum class FirebaseAccountError {
    /** Firebase is not configured or initialized in this build. */
    NOT_CONFIGURED,

    /** The email address is not well formed. */
    INVALID_EMAIL,

    /** The password is shorter than Firebase's minimum. */
    WEAK_PASSWORD,

    /** The user dismissed the sign-in flow. */
    CANCELLED,

    /** Anything else; [FirebaseAccountResult.Failure.message] carries detail. */
    UNKNOWN,
}

/** Outcome of a Firebase account operation. */
sealed interface FirebaseAccountResult {
    data class Success(val user: FirebaseAccountUser) : FirebaseAccountResult

    data class Failure(
        val error: FirebaseAccountError,
        val message: String? = null,
    ) : FirebaseAccountResult
}

/**
 * Pure validation and profile-mapping rules for the Firebase account, kept
 * free of Firebase types so they can be unit tested with fakes.
 */
object FirebaseAccountPolicy {
    /** Firebase Authentication's minimum password length. */
    const val MIN_PASSWORD_LENGTH: Int = 6

    const val MAX_EMAIL_LENGTH: Int = 254
    const val MAX_DISPLAY_NAME_LENGTH: Int = 120
    const val MAX_PHOTO_URL_LENGTH: Int = 2048
    const val MAX_PROVIDER_IDS: Int = 8

    private val SUPPORTED_PROVIDER_IDS = setOf("firebase", "password", "google.com")

    private val EMAIL_PATTERN = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

    /** Returns the failure for [email]/[password], or null when acceptable. */
    fun validateCredentials(email: String, password: String): FirebaseAccountResult.Failure? {
        val trimmed = email.trim()
        if (trimmed.length > MAX_EMAIL_LENGTH || !EMAIL_PATTERN.matches(trimmed)) {
            return FirebaseAccountResult.Failure(FirebaseAccountError.INVALID_EMAIL)
        }
        if (password.length < MIN_PASSWORD_LENGTH) {
            return FirebaseAccountResult.Failure(FirebaseAccountError.WEAK_PASSWORD)
        }
        return null
    }

    /**
     * Firestore fields for `users/{uid}` (without timestamps, which the
     * repository adds as server timestamps). Values are clamped to the same
     * limits `firestore.rules` enforces, so a long display name or photo URL
     * can never make the profile write fail validation.
     */
    fun profileFields(user: FirebaseAccountUser): Map<String, Any?> = mapOf(
        "uid" to user.uid,
        "email" to user.email?.trim()?.take(MAX_EMAIL_LENGTH),
        "displayName" to user.displayName?.trim()?.take(MAX_DISPLAY_NAME_LENGTH),
        "photoUrl" to user.photoUrl?.trim()?.take(MAX_PHOTO_URL_LENGTH),
        "providerIds" to user.providerIds.filter { it in SUPPORTED_PROVIDER_IDS }.distinct().take(MAX_PROVIDER_IDS),
    )

    /** Only a newly created profile receives createdAt; every mirror uses a server timestamp. */
    internal fun profileSyncFields(
        user: FirebaseAccountUser,
        documentExists: Boolean,
        serverTimestamp: Any,
    ): Map<String, Any?> = profileFields(user).toMutableMap().apply {
        put("lastSignInAt", serverTimestamp)
        if (!documentExists) put("createdAt", serverTimestamp)
    }
}

/**
 * Firebase account operations used by the UI. Implementations must never
 * throw for ordinary sign-in failures; they return
 * [FirebaseAccountResult.Failure] instead.
 */
interface FirebaseAccountRepository {
    /** True when Firebase is initialized in this build. */
    val isConfigured: Boolean

    /** The signed-in user, or null. Emits on every auth state change. */
    fun authState(): Flow<FirebaseAccountUser?>

    suspend fun signInWithEmail(email: String, password: String): FirebaseAccountResult

    suspend fun createAccountWithEmail(email: String, password: String): FirebaseAccountResult

    /**
     * Sign in with Google via Credential Manager. [activityContext] must be
     * an Activity context so the account picker can be shown.
     */
    suspend fun signInWithGoogle(activityContext: Context): FirebaseAccountResult

    suspend fun signOut()
}
