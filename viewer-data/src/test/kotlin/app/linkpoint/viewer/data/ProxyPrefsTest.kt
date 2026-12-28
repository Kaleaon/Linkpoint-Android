package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5AuthMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class ProxyPrefsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun testPrefs(): Prefs {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val sp = ctx.getSharedPreferences("proxy_prefs_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val secretSp = ctx.getSharedPreferences("proxy_secrets_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(secretSp, alias = "test_proxy_key") { key }
        return Prefs(sp = sp, secrets = secrets)
    }

    @Test
    fun roundTripsProxySettingsAndEncryptsPasswordInSecretStoreOnly() {
        val prefs = testPrefs()
        val config = ProxyConfig(
            httpEnabled = true,
            httpHost = "proxy.example.com",
            httpPort = 3128,
            socks5Enabled = true,
            socks5Host = "socks.campus.edu",
            socks5Port = 1080,
            socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
            socks5Username = "alex.resident",
            socks5Password = "my-ultra-secret-password",
            otherHttpMode = OtherHttpProxyMode.USE_SOCKS5_PROXY,
        )

        val _ = prefs.saveProxyConfig(config)
        val loaded = prefs.loadProxyConfig()

        assertEquals(true, loaded.httpEnabled)
        assertEquals("proxy.example.com", loaded.httpHost)
        assertEquals(3128, loaded.httpPort)
        assertEquals(true, loaded.socks5Enabled)
        assertEquals("socks.campus.edu", loaded.socks5Host)
        assertEquals(1080, loaded.socks5Port)
        assertEquals(Socks5AuthMode.USERNAME_PASSWORD, loaded.socks5AuthMode)
        assertEquals("alex.resident", loaded.socks5Username)
        assertEquals("my-ultra-secret-password", loaded.socks5Password)
        assertEquals(OtherHttpProxyMode.USE_SOCKS5_PROXY, loaded.otherHttpMode)

        // Password must NEVER appear in plaintext SharedPreferences
        assertFalse(prefs.sp.contains(ProxyPrefs.KEY_PROXY_SOCKS5_PASSWORD))
        assertTrue(prefs.sp.all.values.none { it.toString().contains("my-ultra-secret-password") })

        // Switching auth mode to NONE clears the encrypted password from SecretStore
        val _ = prefs.saveProxyConfig(loaded.copy(socks5AuthMode = Socks5AuthMode.NONE))
        assertFalse(prefs.secrets.contains(ProxyPrefs.KEY_PROXY_SOCKS5_PASSWORD))
        assertEquals("", prefs.loadProxyConfig().socks5Password)
    }

    @Test
    fun settingsBackupIncludesNonSecretProxyKeysAndStrictlyExcludesPassword() {
        assertTrue(PrefsKeyRegistry.isExcludedKey(ProxyPrefs.KEY_PROXY_SOCKS5_PASSWORD))
        assertNull(PrefsKeyRegistry.resolve(ProxyPrefs.KEY_PROXY_SOCKS5_PASSWORD))

        val nonSecretKeys = listOf(
            ProxyPrefs.KEY_PROXY_HTTP_ENABLED,
            ProxyPrefs.KEY_PROXY_HTTP_HOST,
            ProxyPrefs.KEY_PROXY_HTTP_PORT,
            ProxyPrefs.KEY_PROXY_SOCKS5_ENABLED,
            ProxyPrefs.KEY_PROXY_SOCKS5_HOST,
            ProxyPrefs.KEY_PROXY_SOCKS5_PORT,
            ProxyPrefs.KEY_PROXY_SOCKS5_AUTH_MODE,
            ProxyPrefs.KEY_PROXY_SOCKS5_USERNAME,
            ProxyPrefs.KEY_PROXY_OTHER_HTTP_MODE,
        )
        for (key in nonSecretKeys) {
            assertFalse("Non-secret key '$key' should not be excluded", PrefsKeyRegistry.isExcludedKey(key))
            assertNotNull("Non-secret key '$key' must be allowlisted in PrefsKeyRegistry", PrefsKeyRegistry.resolve(key))
        }

        val prefs = testPrefs()
        val _ = prefs.saveProxyConfig(
            ProxyConfig(
                socks5Enabled = true,
                socks5Host = "socks.campus.edu",
                socks5Port = 1080,
                socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
                socks5Username = "alex.resident",
                socks5Password = "never-export-this",
                otherHttpMode = OtherHttpProxyMode.USE_SOCKS5_PROXY,
            ),
        )

        val backup = prefs.exportSettingsBackup(
            appVersion = "1.0.0-test",
            categories = SettingsCategory.entries.toSet(),
        )
        val json = SettingsBackupCodec.encode(backup)
        assertFalse("Exported backup JSON must never contain proxy password", json.contains("never-export-this"))
        assertFalse("Exported backup JSON must never contain password key", json.contains(ProxyPrefs.KEY_PROXY_SOCKS5_PASSWORD))
        assertTrue("Exported backup JSON should preserve non-secret host", json.contains("socks.campus.edu"))
    }
}
