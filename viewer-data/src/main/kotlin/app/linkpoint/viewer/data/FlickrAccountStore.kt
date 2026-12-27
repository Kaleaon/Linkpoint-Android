package app.linkpoint.viewer.data

import androidx.core.content.edit
import app.linkpoint.core.net.FlickrConsumerCredentials
import app.linkpoint.core.net.FlickrOAuthToken
import app.linkpoint.core.net.FlickrSafetyLevel

/** Saved Flickr account identity and encrypted OAuth 1.0a token pair. */
data class SavedFlickrAccount(
    val accessToken: String,
    val accessTokenSecret: String,
    val username: String,
    val userNsid: String? = null,
) {
    fun toOAuthToken(): FlickrOAuthToken = FlickrOAuthToken(
        accessToken = accessToken,
        accessTokenSecret = accessTokenSecret,
        username = username,
        userNsid = userNsid,
    )

    fun displayHandle(): String {
        val trimmed = username.trim()
        return if (trimmed.startsWith("@") || trimmed.isEmpty()) trimmed else "@$trimmed"
    }
}

/**
 * Persistence helpers for linked Flickr OAuth 1.0a credentials and snapshot upload defaults.
 *
 * Security invariant: OAuth access tokens, token secrets, and optional user-supplied Flickr API
 * consumer credentials are stored strictly in [Prefs.secrets] (`SecretStore`, Android Keystore
 * AES-GCM) with no plaintext fallback and are excluded from settings backups via
 * [PrefsKeyRegistry.EXCLUDED_EXACT_KEYS].
 */
object FlickrAccountStore {
    /** Keystore-encrypted Flickr OAuth 1.0a access token. Never stored in plaintext or exported. */
    const val KEY_ACCESS_TOKEN: String = "flickr_oauth_access_token"

    /** Keystore-encrypted Flickr OAuth 1.0a access token secret. Never stored in plaintext or exported. */
    const val KEY_ACCESS_TOKEN_SECRET: String = "flickr_oauth_access_token_secret"

    /** Keystore-encrypted user-supplied Flickr API consumer key. Never stored in plaintext or exported. */
    const val KEY_CONSUMER_KEY: String = "flickr_oauth_consumer_key"

    /** Keystore-encrypted user-supplied Flickr API consumer secret. Never stored in plaintext or exported. */
    const val KEY_CONSUMER_SECRET: String = "flickr_oauth_consumer_secret"

    /** Non-sensitive linked Flickr display handle. Excluded from settings backup exports. */
    const val KEY_USERNAME: String = "flickr_account_username"

    /** Non-sensitive linked Flickr NSID for photo permalink URLs. Excluded from settings backup exports. */
    const val KEY_USER_NSID: String = "flickr_account_nsid"

    /** User default Flickr safety level (`"1"` Safe, `"2"` Moderate, `"3"` Restricted). */
    const val KEY_DEFAULT_SAFETY_LEVEL: String = "flickr_default_safety_level"

    /** User default for appending location SLURL and machine tags on Flickr uploads. */
    const val KEY_DEFAULT_INCLUDE_LOCATION: String = "flickr_default_include_location"

    fun loadAccount(prefs: Prefs): SavedFlickrAccount? {
        val token = prefs.secrets.get(KEY_ACCESS_TOKEN).trim()
        val secret = prefs.secrets.get(KEY_ACCESS_TOKEN_SECRET).trim()
        if (token.isEmpty() || secret.isEmpty()) {
            return null
        }
        val username = prefs.sp.getString(KEY_USERNAME, null)?.trim().orEmpty().ifEmpty { "Flickr" }
        val userNsid = prefs.sp.getString(KEY_USER_NSID, null)?.trim()?.takeIf { it.isNotEmpty() }
        return SavedFlickrAccount(
            accessToken = token,
            accessTokenSecret = secret,
            username = username,
            userNsid = userNsid,
        )
    }

    fun saveAccount(prefs: Prefs, token: FlickrOAuthToken): SavedFlickrAccount {
        val cleanToken = token.accessToken.trim()
        val cleanSecret = token.accessTokenSecret.trim()
        val cleanUsername = token.username.trim().ifEmpty { "Flickr" }
        val cleanNsid = token.userNsid?.trim()?.takeIf { it.isNotEmpty() }
        prefs.secrets.put(KEY_ACCESS_TOKEN, cleanToken)
        prefs.secrets.put(KEY_ACCESS_TOKEN_SECRET, cleanSecret)
        prefs.sp.edit {
            putString(KEY_USERNAME, cleanUsername)
            if (cleanNsid != null) {
                putString(KEY_USER_NSID, cleanNsid)
            } else {
                remove(KEY_USER_NSID)
            }
        }
        return SavedFlickrAccount(
            accessToken = cleanToken,
            accessTokenSecret = cleanSecret,
            username = cleanUsername,
            userNsid = cleanNsid,
        )
    }

    fun disconnect(prefs: Prefs) {
        prefs.secrets.remove(KEY_ACCESS_TOKEN)
        prefs.secrets.remove(KEY_ACCESS_TOKEN_SECRET)
        prefs.sp.edit {
            remove(KEY_USERNAME)
            remove(KEY_USER_NSID)
        }
    }

    fun loadCustomConsumerCredentials(prefs: Prefs): FlickrConsumerCredentials? {
        val key = prefs.secrets.get(KEY_CONSUMER_KEY).trim()
        val secret = prefs.secrets.get(KEY_CONSUMER_SECRET).trim()
        if (key.isEmpty() || secret.isEmpty()) return null
        return FlickrConsumerCredentials(consumerKey = key, consumerSecret = secret)
    }

    fun saveCustomConsumerCredentials(prefs: Prefs, credentials: FlickrConsumerCredentials) {
        val key = credentials.consumerKey.trim()
        val secret = credentials.consumerSecret.trim()
        if (key.isEmpty() || secret.isEmpty()) {
            clearCustomConsumerCredentials(prefs)
            return
        }
        prefs.secrets.put(KEY_CONSUMER_KEY, key)
        prefs.secrets.put(KEY_CONSUMER_SECRET, secret)
    }

    fun clearCustomConsumerCredentials(prefs: Prefs) {
        prefs.secrets.remove(KEY_CONSUMER_KEY)
        prefs.secrets.remove(KEY_CONSUMER_SECRET)
    }

    fun resolveConsumerCredentials(
        prefs: Prefs,
        buildConsumerKey: String,
        buildConsumerSecret: String,
    ): FlickrConsumerCredentials {
        val custom = loadCustomConsumerCredentials(prefs)
        if (custom != null && custom.isConfigured) return custom
        return FlickrConsumerCredentials(
            consumerKey = buildConsumerKey.trim(),
            consumerSecret = buildConsumerSecret.trim(),
        )
    }

    fun loadDefaultSafetyLevel(prefs: Prefs): FlickrSafetyLevel = FlickrSafetyLevel.fromApiValue(
        prefs.sp.getString(KEY_DEFAULT_SAFETY_LEVEL, FlickrSafetyLevel.SAFE.apiValue),
    )

    fun saveDefaultSafetyLevel(prefs: Prefs, level: FlickrSafetyLevel) {
        prefs.sp.edit { putString(KEY_DEFAULT_SAFETY_LEVEL, level.apiValue) }
    }

    fun loadDefaultIncludeLocation(prefs: Prefs): Boolean = prefs.sp.getBoolean(KEY_DEFAULT_INCLUDE_LOCATION, true)

    fun saveDefaultIncludeLocation(prefs: Prefs, includeLocation: Boolean) {
        prefs.sp.edit { putBoolean(KEY_DEFAULT_INCLUDE_LOCATION, includeLocation) }
    }
}
