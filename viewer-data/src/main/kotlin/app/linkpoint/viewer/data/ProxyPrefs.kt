package app.linkpoint.viewer.data

import androidx.core.content.edit
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5AuthMode

/**
 * Persistence helpers for [ProxyConfig] backed by [Prefs.sp] (non-secret settings) and
 * [Prefs.secrets] (`SecretStore`, Android Keystore AES-GCM) for proxy passwords.
 *
 * Security invariant: proxy passwords are NEVER stored in plaintext [Prefs.sp] keys and
 * [KEY_PROXY_SOCKS5_PASSWORD] is strictly listed in [PrefsKeyRegistry.EXCLUDED_EXACT_KEYS]
 * so settings backup exports never include credentials.
 */
object ProxyPrefs {
    const val KEY_PROXY_HTTP_ENABLED: String = "proxy_http_enabled"
    const val KEY_PROXY_HTTP_HOST: String = "proxy_http_host"
    const val KEY_PROXY_HTTP_PORT: String = "proxy_http_port"
    const val KEY_PROXY_SOCKS5_ENABLED: String = "proxy_socks5_enabled"
    const val KEY_PROXY_SOCKS5_HOST: String = "proxy_socks5_host"
    const val KEY_PROXY_SOCKS5_PORT: String = "proxy_socks5_port"
    const val KEY_PROXY_SOCKS5_AUTH_MODE: String = "proxy_socks5_auth_mode"
    const val KEY_PROXY_SOCKS5_USERNAME: String = "proxy_socks5_username"
    const val KEY_PROXY_OTHER_HTTP_MODE: String = "proxy_other_http_mode"

    /** Stored exclusively in [SecretStore] (Android Keystore AES-GCM). Never exported in backups. */
    const val KEY_PROXY_SOCKS5_PASSWORD: String = "proxy_socks5_password"

    fun load(prefs: Prefs): ProxyConfig {
        val sp = prefs.sp
        val authMode = Socks5AuthMode.fromKey(sp.getString(KEY_PROXY_SOCKS5_AUTH_MODE, Socks5AuthMode.NONE.storageKey))
        val password = if (authMode == Socks5AuthMode.USERNAME_PASSWORD) {
            prefs.secrets.get(KEY_PROXY_SOCKS5_PASSWORD)
        } else {
            ""
        }
        return ProxyConfig(
            httpEnabled = sp.getBoolean(KEY_PROXY_HTTP_ENABLED, false),
            httpHost = sp.getString(KEY_PROXY_HTTP_HOST, "").orEmpty().trim(),
            httpPort = sp.getInt(KEY_PROXY_HTTP_PORT, ProxyConfig.DEFAULT_HTTP_PORT)
                .coerceIn(ProxyConfig.MIN_PORT, ProxyConfig.MAX_PORT),
            socks5Enabled = sp.getBoolean(KEY_PROXY_SOCKS5_ENABLED, false),
            socks5Host = sp.getString(KEY_PROXY_SOCKS5_HOST, "").orEmpty().trim(),
            socks5Port = sp.getInt(KEY_PROXY_SOCKS5_PORT, ProxyConfig.DEFAULT_SOCKS5_PORT)
                .coerceIn(ProxyConfig.MIN_PORT, ProxyConfig.MAX_PORT),
            socks5AuthMode = authMode,
            socks5Username = sp.getString(KEY_PROXY_SOCKS5_USERNAME, "").orEmpty(),
            socks5Password = password,
            otherHttpMode = OtherHttpProxyMode.fromKey(
                sp.getString(KEY_PROXY_OTHER_HTTP_MODE, OtherHttpProxyMode.DIRECT.storageKey),
            ),
        )
    }

    fun save(prefs: Prefs, config: ProxyConfig): ProxyConfig {
        val normalizedHttpHost = ProxyConfig.normalizeHost(config.httpHost)
        val normalizedSocks5Host = ProxyConfig.normalizeHost(config.socks5Host)
        val clampedHttpPort = config.httpPort.coerceIn(ProxyConfig.MIN_PORT, ProxyConfig.MAX_PORT)
        val clampedSocks5Port = config.socks5Port.coerceIn(ProxyConfig.MIN_PORT, ProxyConfig.MAX_PORT)
        prefs.sp.edit {
            putBoolean(KEY_PROXY_HTTP_ENABLED, config.httpEnabled)
            putString(KEY_PROXY_HTTP_HOST, normalizedHttpHost)
            putInt(KEY_PROXY_HTTP_PORT, clampedHttpPort)
            putBoolean(KEY_PROXY_SOCKS5_ENABLED, config.socks5Enabled)
            putString(KEY_PROXY_SOCKS5_HOST, normalizedSocks5Host)
            putInt(KEY_PROXY_SOCKS5_PORT, clampedSocks5Port)
            putString(KEY_PROXY_SOCKS5_AUTH_MODE, config.socks5AuthMode.storageKey)
            putString(KEY_PROXY_SOCKS5_USERNAME, config.socks5Username)
            putString(KEY_PROXY_OTHER_HTTP_MODE, config.otherHttpMode.storageKey)
        }
        if (config.socks5AuthMode == Socks5AuthMode.USERNAME_PASSWORD && config.socks5Password.isNotEmpty()) {
            prefs.secrets.put(KEY_PROXY_SOCKS5_PASSWORD, config.socks5Password)
        } else {
            prefs.secrets.remove(KEY_PROXY_SOCKS5_PASSWORD)
        }
        return config.copy(
            httpHost = normalizedHttpHost,
            httpPort = clampedHttpPort,
            socks5Host = normalizedSocks5Host,
            socks5Port = clampedSocks5Port,
            socks5Password = if (config.socks5AuthMode == Socks5AuthMode.USERNAME_PASSWORD) config.socks5Password else "",
        )
    }
}

fun Prefs.loadProxyConfig(): ProxyConfig = ProxyPrefs.load(this)

fun Prefs.saveProxyConfig(config: ProxyConfig): ProxyConfig = ProxyPrefs.save(this, config)
