package app.linkpoint.viewer.firebase

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [FirebaseAccountRepository] backed by Firebase Authentication (email /
 * password and Google via Credential Manager) with the user profile mirrored
 * to Cloud Firestore at `users/{uid}`.
 *
 * [webClientId] is the OAuth 2.0 web client ID from `google-services.json`
 * (generated as the `default_web_client_id` string resource by the
 * google-services Gradle plugin); it is parameterized rather than hardcoded.
 * When Firebase is not initialized in this build every operation returns
 * [FirebaseAccountError.NOT_CONFIGURED] instead of crashing.
 */
class LinkpointFirebaseAccountRepository(
    private val appContext: Context,
    private val webClientId: String?,
) : FirebaseAccountRepository {

    override val isConfigured: Boolean
        get() = FirebaseApp.getApps(appContext).isNotEmpty()

    private val auth: FirebaseAuth?
        get() = if (isConfigured) FirebaseAuth.getInstance() else null

    override fun authState(): Flow<FirebaseAccountUser?> {
        val firebaseAuth = auth ?: return flowOf(null)
        return callbackFlow {
            val listener = FirebaseAuth.AuthStateListener { changed ->
                val _ = trySend(changed.currentUser?.toAccountUser())
            }
            firebaseAuth.addAuthStateListener(listener)
            awaitClose { firebaseAuth.removeAuthStateListener(listener) }
        }
    }

    override suspend fun signInWithEmail(
        email: String,
        password: String,
    ): FirebaseAccountResult {
        FirebaseAccountPolicy.validateCredentials(email, password)?.let { return it }
        val firebaseAuth = auth ?: return notConfigured()
        return runAuth {
            firebaseAuth.signInWithEmailAndPassword(email.trim(), password).await()
        }
    }

    override suspend fun createAccountWithEmail(
        email: String,
        password: String,
    ): FirebaseAccountResult {
        FirebaseAccountPolicy.validateCredentials(email, password)?.let { return it }
        val firebaseAuth = auth ?: return notConfigured()
        return runAuth {
            firebaseAuth.createUserWithEmailAndPassword(email.trim(), password).await()
        }
    }

    override suspend fun signInWithGoogle(activityContext: Context): FirebaseAccountResult {
        val firebaseAuth = auth ?: return notConfigured()
        val serverClientId = webClientId?.takeIf { it.isNotBlank() } ?: return notConfigured()
        val idToken = try {
            val option = GetGoogleIdOption.Builder()
                .setServerClientId(serverClientId)
                .setFilterByAuthorizedAccounts(false)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val response = CredentialManager.create(activityContext)
                .getCredential(activityContext, request)
            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                GoogleIdTokenCredential.createFrom(credential.data).idToken
            } else {
                return FirebaseAccountResult.Failure(FirebaseAccountError.UNKNOWN)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (cancelled: GetCredentialCancellationException) {
            return FirebaseAccountResult.Failure(FirebaseAccountError.CANCELLED)
        } catch (failure: GoogleIdTokenParsingException) {
            return FirebaseAccountResult.Failure(FirebaseAccountError.UNKNOWN, failure.message)
        } catch (failure: GetCredentialException) {
            return FirebaseAccountResult.Failure(
                FirebaseAccountError.UNKNOWN,
                failure.message,
            )
        }
        return runAuth {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            firebaseAuth.signInWithCredential(credential).await()
        }
    }

    override suspend fun signOut() {
        val firebaseAuth = auth ?: return
        firebaseAuth.signOut()
        try {
            CredentialManager.create(appContext).clearCredentialState(ClearCredentialStateRequest())
        } catch (_: ClearCredentialException) {
            // Local Firebase sign-out is complete even when the device's credential provider is unavailable.
        }
    }

    private suspend fun runAuth(
        block: suspend () -> com.google.firebase.auth.AuthResult,
    ): FirebaseAccountResult {
        val result = try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (weak: FirebaseAuthWeakPasswordException) {
            return FirebaseAccountResult.Failure(FirebaseAccountError.WEAK_PASSWORD)
        } catch (failure: Exception) {
            return FirebaseAccountResult.Failure(
                FirebaseAccountError.UNKNOWN,
                failure.message,
            )
        }
        val user = result.user?.toAccountUser()
            ?: return FirebaseAccountResult.Failure(FirebaseAccountError.UNKNOWN)
        syncProfile(user)
        return FirebaseAccountResult.Success(user)
    }

    /**
     * Mirror the profile to `users/{uid}`. A profile write failure must not
     * fail sign-in (the user is authenticated either way); the next sign-in
     * retries the sync. `createdAt` is only written when the document does
     * not exist yet, so the security rules can keep it immutable afterwards.
     */
    private suspend fun syncProfile(user: FirebaseAccountUser) {
        if (!isConfigured) return
        // Profile mirroring must not leave the sign-in UI waiting indefinitely when offline.
        val _ = withTimeoutOrNull(PROFILE_SYNC_TIMEOUT_MS) {
            try {
                val document = FirebaseFirestore.getInstance()
                    .collection(USERS_COLLECTION)
                    .document(user.uid)
                val fields = FirebaseAccountPolicy.profileFields(user).toMutableMap()
                fields["lastSignInAt"] = FieldValue.serverTimestamp()
                if (!document.get().await().exists()) {
                    fields["createdAt"] = FieldValue.serverTimestamp()
                }
                val _ = document.set(fields, SetOptions.merge()).await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                // Best effort: auth succeeded; profile sync retries next sign-in.
            }
        }
    }

    private fun notConfigured(): FirebaseAccountResult =
        FirebaseAccountResult.Failure(FirebaseAccountError.NOT_CONFIGURED)

    private fun FirebaseUser.toAccountUser(): FirebaseAccountUser = FirebaseAccountUser(
        uid = uid,
        email = email,
        displayName = displayName,
        photoUrl = photoUrl?.toString(),
        providerIds = providerData.map { it.providerId },
    )

    companion object {
        const val USERS_COLLECTION: String = "users"
        private const val PROFILE_SYNC_TIMEOUT_MS = 5_000L

        /**
         * Repository for this build, resolving the web client ID from the
         * `default_web_client_id` resource the google-services plugin
         * generates from `app/google-services.json`.
         */
        fun create(context: Context): LinkpointFirebaseAccountRepository {
            val appContext = context.applicationContext
            val resourceId = appContext.resources.getIdentifier(
                "default_web_client_id",
                "string",
                appContext.packageName,
            )
            val webClientId = if (resourceId != 0) {
                appContext.getString(resourceId)
            } else {
                null
            }
            return LinkpointFirebaseAccountRepository(appContext, webClientId)
        }
    }
}

/** Await a Play services [Task] without the coroutines-play-services artifact. */
private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { value -> continuation.resume(value) }
    addOnFailureListener { failure -> continuation.resumeWithException(failure) }
    addOnCanceledListener { continuation.cancel() }
}
