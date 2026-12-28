package app.linkpoint.viewer.data

import android.content.SharedPreferences
import androidx.core.content.edit
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.io.encoding.Base64

/**
 * Credentials (the MFA hash) encrypted with an AES-GCM key held in the Android Keystore.
 * There is no plaintext fallback: if the keystore fails the secret is not kept and the user
 * is asked for a code again.
 */
class SecretStore internal constructor(
    private val sp: SharedPreferences,
    private val keyManager: AndroidKeyStoreKeyManager,
) {
    internal constructor(
        sp: SharedPreferences,
        alias: String = DEFAULT_KEY_ALIAS,
        keyBackend: KeyStoreKeyBackend,
    ) : this(
        sp = sp,
        keyManager = AndroidKeyStoreKeyManager(alias = alias, backend = keyBackend),
    )

    constructor(
        sp: SharedPreferences,
        alias: String,
        keyProvider: (String) -> SecretKey,
    ) : this(
        sp = sp,
        keyManager = AndroidKeyStoreKeyManager.fromKeyProvider(alias = alias, keyProvider = keyProvider),
    )

    constructor(sp: SharedPreferences, alias: String = DEFAULT_KEY_ALIAS) : this(
        sp = sp,
        keyManager = AndroidKeyStoreKeyManager(alias = alias),
    )

    fun get(key: String): String {
        val stored = sp.getString(key, null) ?: return ""
        val blob = try {
            Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(stored)
        } catch (_: Exception) {
            keyManager.evictCachedKey()
            removeIfUnchanged(key, stored)
            return ""
        }
        if (blob.size <= IV) {
            keyManager.evictCachedKey()
            removeIfUnchanged(key, stored)
            return ""
        }
        val loadResult = try {
            keyManager.getOrCreateKey()
        } catch (_: Exception) {
            keyManager.evictCachedKey()
            return ""
        }
        if (loadResult.aliasWasReset) return ""
        val cipher = try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, loadResult.key, GCMParameterSpec(GCM_TAG_BITS, blob, 0, IV))
            }
        } catch (e: Exception) {
            if (AndroidKeyStoreKeyManager.isPermanentKeyFailure(e, isKeyInitialization = true)) {
                val _ = keyManager.resetAndRegenerateKey(loadResult.key)
            } else {
                keyManager.evictCachedKey()
            }
            return ""
        }
        return try {
            val plaintext = String(cipher.doFinal(blob, IV, blob.size - IV), Charsets.UTF_8)
            keyManager.withCurrentKey(loadResult.key) { plaintext }.orEmpty()
        } catch (_: Exception) {
            // Authentication failure can also mean the alias was changed externally.
            // Keep ciphertext for recovery rather than erasing a possibly valid credential.
            keyManager.evictCachedKey()
            ""
        }
    }

    fun put(key: String, value: String) {
        if (value.isEmpty()) {
            remove(key)
            return
        }
        val plaintext = value.toByteArray(Charsets.UTF_8)
        val loadResult = try {
            keyManager.getOrCreateKey()
        } catch (_: Exception) {
            keyManager.evictCachedKey()
            return
        }
        var activeKey = loadResult.key
        var canRetryAfterReset = !loadResult.aliasWasReset && keyManager.supportsAliasReset
        repeat(2) {
            try {
                val c = Cipher.getInstance(TRANSFORMATION)
                c.init(Cipher.ENCRYPT_MODE, activeKey)
                val blob = c.iv + c.doFinal(plaintext)
                // The previous ciphertext remains intact if this handle was superseded.
                val _ = keyManager.withCurrentKey(activeKey) {
                    synchronized(sp) { sp.edit { putString(key, Base64.Default.encode(blob)) } }
                }
                return
            } catch (e: Exception) {
                if (canRetryAfterReset &&
                    AndroidKeyStoreKeyManager.isPermanentKeyFailure(e, isKeyInitialization = true)
                ) {
                    canRetryAfterReset = false
                    val regenerated = keyManager.resetAndRegenerateKey(activeKey)
                    if (regenerated != null) {
                        activeKey = regenerated
                        return@repeat
                    }
                }
                keyManager.evictCachedKey()
                return
            }
        }
    }

    private fun removeIfUnchanged(key: String, stored: String) {
        synchronized(sp) {
            if (sp.getString(key, null) == stored) sp.edit { remove(key) }
        }
    }

    fun contains(key: String): Boolean = sp.contains(key)

    fun remove(key: String) = synchronized(sp) { sp.edit { remove(key) } }

    fun removeWithPrefix(prefix: String) {
        val matchingKeys = sp.all.keys.filter { it.startsWith(prefix) }
        if (matchingKeys.isEmpty()) return
        sp.edit {
            for (storedKey in matchingKeys) {
                remove(storedKey)
            }
        }
    }

    fun countWithPrefix(prefix: String): Int = sp.all.keys.count { it.startsWith(prefix) }

    private companion object {
        const val DEFAULT_KEY_ALIAS = "linkpoint_secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV = 12
        const val GCM_TAG_BITS = 128
    }
}
