package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.net.FlickrConsumerCredentials
import app.linkpoint.core.net.FlickrOAuthToken
import app.linkpoint.core.net.FlickrSafetyLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class FlickrAccountStoreTest {

    private fun testPrefs(): Prefs {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val sp = ctx.getSharedPreferences("flickr_prefs_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val secretSp = ctx.getSharedPreferences("flickr_secrets_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(secretSp, alias = "test_flickr_key") { key }
        return Prefs(sp = sp, secrets = secrets)
    }

    @Test
    fun saveLoadAndDisconnectEncryptsTokensInSecretStoreOnly() {
        val prefs = testPrefs()
        assertNull(FlickrAccountStore.loadAccount(prefs))

        val saved = FlickrAccountStore.saveAccount(
            prefs = prefs,
            token = FlickrOAuthToken(
                accessToken = "flickr-tok-secret-value-123",
                accessTokenSecret = "flickr-sec-secret-value-456",
                username = "AriaLens",
                userNsid = "12345678@N00",
            ),
        )
        assertEquals("@AriaLens", saved.displayHandle())

        val loaded = FlickrAccountStore.loadAccount(prefs)
        assertNotNull(loaded)
        assertEquals("flickr-tok-secret-value-123", loaded?.accessToken)
        assertEquals("flickr-sec-secret-value-456", loaded?.accessTokenSecret)
        assertEquals("AriaLens", loaded?.username)
        assertEquals("12345678@N00", loaded?.userNsid)

        // Plaintext SharedPreferences must NEVER contain access token or token secret
        assertFalse(prefs.sp.contains(FlickrAccountStore.KEY_ACCESS_TOKEN))
        assertFalse(prefs.sp.contains(FlickrAccountStore.KEY_ACCESS_TOKEN_SECRET))
        assertTrue(prefs.sp.all.values.none { it.toString().contains("flickr-tok-secret-value-123") })
        assertTrue(prefs.sp.all.values.none { it.toString().contains("flickr-sec-secret-value-456") })
        assertTrue(prefs.secrets.contains(FlickrAccountStore.KEY_ACCESS_TOKEN))
        assertTrue(prefs.secrets.contains(FlickrAccountStore.KEY_ACCESS_TOKEN_SECRET))

        // Disconnect removes all stored token credentials and account metadata
        FlickrAccountStore.disconnect(prefs)
        assertNull(FlickrAccountStore.loadAccount(prefs))
        assertFalse(prefs.secrets.contains(FlickrAccountStore.KEY_ACCESS_TOKEN))
        assertFalse(prefs.secrets.contains(FlickrAccountStore.KEY_ACCESS_TOKEN_SECRET))
        assertFalse(prefs.sp.contains(FlickrAccountStore.KEY_USERNAME))
        assertFalse(prefs.sp.contains(FlickrAccountStore.KEY_USER_NSID))
    }

    @Test
    fun customConsumerCredentialsAndUploadDefaultsPersistCleanly() {
        val prefs = testPrefs()
        assertEquals(FlickrSafetyLevel.SAFE, FlickrAccountStore.loadDefaultSafetyLevel(prefs))
        assertTrue(FlickrAccountStore.loadDefaultIncludeLocation(prefs))

        FlickrAccountStore.saveDefaultSafetyLevel(prefs, FlickrSafetyLevel.RESTRICTED)
        FlickrAccountStore.saveDefaultIncludeLocation(prefs, false)
        assertEquals(FlickrSafetyLevel.RESTRICTED, FlickrAccountStore.loadDefaultSafetyLevel(prefs))
        assertFalse(FlickrAccountStore.loadDefaultIncludeLocation(prefs))

        FlickrAccountStore.saveCustomConsumerCredentials(
            prefs,
            FlickrConsumerCredentials(consumerKey = "custom-key-1", consumerSecret = "custom-sec-2"),
        )
        val resolved = FlickrAccountStore.resolveConsumerCredentials(
            prefs = prefs,
            buildConsumerKey = "build-key",
            buildConsumerSecret = "build-sec",
        )
        assertEquals("custom-key-1", resolved.consumerKey)
        assertEquals("custom-sec-2", resolved.consumerSecret)
        assertTrue(prefs.sp.all.values.none { it.toString().contains("custom-sec-2") })

        FlickrAccountStore.clearCustomConsumerCredentials(prefs)
        val fallback = FlickrAccountStore.resolveConsumerCredentials(
            prefs = prefs,
            buildConsumerKey = "build-key",
            buildConsumerSecret = "build-sec",
        )
        assertEquals("build-key", fallback.consumerKey)
        assertEquals("build-sec", fallback.consumerSecret)
    }

    @Test
    fun settingsBackupExcludesFlickrSecretsAndIncludesNonSecretDefaults() {
        val excluded = listOf(
            FlickrAccountStore.KEY_ACCESS_TOKEN,
            FlickrAccountStore.KEY_ACCESS_TOKEN_SECRET,
            FlickrAccountStore.KEY_CONSUMER_KEY,
            FlickrAccountStore.KEY_CONSUMER_SECRET,
            FlickrAccountStore.KEY_USERNAME,
            FlickrAccountStore.KEY_USER_NSID,
        )
        for (key in excluded) {
            assertTrue("Expected $key to be excluded from settings backup", PrefsKeyRegistry.isExcludedKey(key))
            assertNull("Expected $key not to resolve for backup", PrefsKeyRegistry.resolve(key))
        }

        assertNotNull(PrefsKeyRegistry.resolve(FlickrAccountStore.KEY_DEFAULT_SAFETY_LEVEL))
        assertNotNull(PrefsKeyRegistry.resolve(FlickrAccountStore.KEY_DEFAULT_INCLUDE_LOCATION))
    }
}
