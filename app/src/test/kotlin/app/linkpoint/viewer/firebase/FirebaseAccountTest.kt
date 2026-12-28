package app.linkpoint.viewer.firebase

import android.content.Context
import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FirebaseAccountTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun validateCredentialsRejectsMalformedEmail() {
        val failure = FirebaseAccountPolicy.validateCredentials("not-an-email", "secret1")
        assertEquals(FirebaseAccountError.INVALID_EMAIL, failure?.error)
    }

    @Test
    fun validateCredentialsRejectsShortPassword() {
        val failure = FirebaseAccountPolicy.validateCredentials("joe@example.com", "short")
        assertEquals(FirebaseAccountError.WEAK_PASSWORD, failure?.error)
    }

    @Test
    fun validateCredentialsAcceptsWellFormedInput() {
        assertNull(FirebaseAccountPolicy.validateCredentials(" joe@example.com ", "secret1"))
    }

    @Test
    fun profileFieldsClampToFirestoreRulesLimits() {
        val user = FirebaseAccountUser(
            uid = "uid-1",
            email = "joe@example.com",
            displayName = "x".repeat(500),
            photoUrl = "https://example.com/" + "y".repeat(5000),
            providerIds = (1..20).map { "provider-$it" } + listOf("google.com", "password", "firebase", "google.com"),
        )
        val fields = FirebaseAccountPolicy.profileFields(user)
        assertEquals("uid-1", fields["uid"])
        assertEquals(
            FirebaseAccountPolicy.MAX_DISPLAY_NAME_LENGTH,
            (fields["displayName"] as String).length,
        )
        assertEquals(
            FirebaseAccountPolicy.MAX_PHOTO_URL_LENGTH,
            (fields["photoUrl"] as String).length,
        )
        assertEquals(listOf("google.com", "password", "firebase"), fields["providerIds"])
    }

    @Test
    fun profileSyncUsesServerTimeAndNeverRewritesExistingCreationTime() {
        val user = FirebaseAccountUser(
            uid = "fixture",
            email = null,
            displayName = null,
            photoUrl = null,
            providerIds = listOf("password", "unknown"),
        )
        val serverTimestamp = Any()
        val createFields = FirebaseAccountPolicy.profileSyncFields(user, false, serverTimestamp)
        val updateFields = FirebaseAccountPolicy.profileSyncFields(user, true, serverTimestamp)

        assertEquals(serverTimestamp, createFields["createdAt"])
        assertEquals(serverTimestamp, createFields["lastSignInAt"])
        assertEquals(serverTimestamp, updateFields["lastSignInAt"])
        assertTrue("Existing creation time must not be overwritten", "createdAt" !in updateFields)
        assertEquals(createFields - "createdAt", updateFields)
        assertEquals(listOf("password"), updateFields["providerIds"])
    }

    @Test
    fun fakeRepositoryDrivesSignInAndSignOutState() = runBlocking {
        val repository = FakeFirebaseAccountRepository()
        assertNull(repository.authStateValue())

        val result = repository.signInWithEmail("joe@example.com", "secret1")
        assertTrue(result is FirebaseAccountResult.Success)
        assertEquals("joe@example.com", repository.authStateValue()?.email)

        repository.signOut()
        assertNull(repository.authStateValue())
    }

    @Test
    fun fakeRepositorySurfacesValidationFailure() = runBlocking {
        val repository = FakeFirebaseAccountRepository()
        val result = repository.createAccountWithEmail("bad", "secret1")
        assertTrue(result is FirebaseAccountResult.Failure)
        assertEquals(
            FirebaseAccountError.INVALID_EMAIL,
            (result as FirebaseAccountResult.Failure).error,
        )
    }

    /** In-memory stand-in exercising the repository contract without Firebase. */
    private class FakeFirebaseAccountRepository : FirebaseAccountRepository {
        private val state = MutableStateFlow<FirebaseAccountUser?>(null)

        override val isConfigured: Boolean = true

        override fun authState(): Flow<FirebaseAccountUser?> = state

        fun authStateValue(): FirebaseAccountUser? = state.value

        override suspend fun signInWithEmail(
            email: String,
            password: String,
        ): FirebaseAccountResult {
            FirebaseAccountPolicy.validateCredentials(email, password)?.let { return it }
            val user = FirebaseAccountUser(
                uid = "fake-uid",
                email = email.trim(),
                displayName = null,
                photoUrl = null,
                providerIds = listOf("password"),
            )
            state.value = user
            return FirebaseAccountResult.Success(user)
        }

        override suspend fun createAccountWithEmail(
            email: String,
            password: String,
        ): FirebaseAccountResult = signInWithEmail(email, password)

        override suspend fun signInWithGoogle(
            activityContext: Context,
        ): FirebaseAccountResult = FirebaseAccountResult.Failure(FirebaseAccountError.CANCELLED)

        override suspend fun signOut() {
            state.value = null
        }
    }
}
