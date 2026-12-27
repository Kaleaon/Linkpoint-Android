package app.linkpoint.viewer.firebase

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import app.linkpoint.viewer.security.findActivity
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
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

    private val defaultApp: FirebaseApp?
        get() = try {
            FirebaseApp.getInstance()
        } catch (_: IllegalStateException) {
            null
        }

    override val isConfigured: Boolean
        get() = defaultApp != null

    private val auth: FirebaseAuth?
        get() = defaultApp?.let { FirebaseAuth.getInstance(it) }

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
            val activity = activityContext.findActivity()
                ?: return FirebaseAccountResult.Failure(FirebaseAccountError.UNKNOWN)
            val option = GetGoogleIdOption.Builder()
                .setServerClientId(serverClientId)
                .setFilterByAuthorizedAccounts(false)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(option)
                .build()
            val response = CredentialManager.create(activity)
                .getCredential(activity, request)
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
        } catch (_: NoCredentialException) {
            // No Google credential exists on this device to sign in with;
            // that is not a user cancellation, so it is not CANCELLED.
            return FirebaseAccountResult.Failure(
                FirebaseAccountError.UNKNOWN,
                "No Google credential is available on this device",
            )
        } catch (_: Exception) {
            return FirebaseAccountResult.Failure(FirebaseAccountError.UNKNOWN)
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
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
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
        } catch (_: Exception) {
            return FirebaseAccountResult.Failure(FirebaseAccountError.UNKNOWN)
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
        val app = defaultApp ?: return
        val firebaseAuth = FirebaseAuth.getInstance(app)
        if (firebaseAuth.currentUser?.uid != user.uid) return
        // Transactions require a server connection and are retried against the latest document;
        // a concurrent first login must never overwrite another transaction's createdAt.
        val _ = withTimeoutOrNull(PROFILE_SYNC_TIMEOUT_MS) {
            try {
                val firestore = memoryOnlyFirestore(app)
                val document = firestore.collection(USERS_COLLECTION).document(user.uid)
                firestore.runTransaction { transaction ->
                    if (firebaseAuth.currentUser?.uid != user.uid) return@runTransaction false
                    val exists = transaction.get(document).exists()
                    if (firebaseAuth.currentUser?.uid != user.uid) return@runTransaction false
                    val fields = FirebaseAccountPolicy.profileSyncFields(user, exists, FieldValue.serverTimestamp())
                    val _ = transaction.set(document, fields, SetOptions.merge())
                    true
                }.await()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Best effort: auth succeeded; profile sync retries next sign-in.
                false
            }
        }
    }

    private fun notConfigured(): FirebaseAccountResult = FirebaseAccountResult.Failure(FirebaseAccountError.NOT_CONFIGURED)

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
        private val firestoreSettingsLock = Any()
        private var configuredFirestore: FirebaseFirestore? = null

        /** This profile mirror has no offline reads; do not persist its account PII. */
        private fun memoryOnlyFirestore(app: FirebaseApp): FirebaseFirestore = synchronized(firestoreSettingsLock) {
            val firestore = FirebaseFirestore.getInstance(app)
            if (configuredFirestore !== firestore) {
                // Firestore permits changing cache settings only before the instance is used.
                // If configuration fails, skip mirroring rather than using the disk cache.
                firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                    .build()
                configuredFirestore = firestore
            }
            firestore
        }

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
