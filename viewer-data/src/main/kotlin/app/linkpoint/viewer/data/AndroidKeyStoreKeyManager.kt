package app.linkpoint.viewer.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Abstraction over `AndroidKeyStore` operations so [AndroidKeyStoreKeyManager] can be tested
 * deterministically on the JVM without requiring hardware-backed Keystore state.
 */
internal interface KeyStoreKeyBackend {
    fun loadKey(alias: String): SecretKey?

    fun generateKey(alias: String): SecretKey

    fun deleteEntry(alias: String)
}

/**
 * Production [KeyStoreKeyBackend] backed by the platform `AndroidKeyStore` provider.
 */
internal object AndroidKeyStoreBackend : KeyStoreKeyBackend {
    private const val ANDROID_KEY_STORE = "AndroidKeyStore"

    override fun loadKey(alias: String): SecretKey? {
        val ks = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        return ks.getKey(alias, null) as? SecretKey
    }

    override fun generateKey(alias: String): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    override fun deleteEntry(alias: String) {
        val ks = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        ks.deleteEntry(alias)
    }
}

/**
 * Shared internal manager for `AndroidKeyStore` AES-256-GCM keys used by [SecretStore] and
 * [OfflineOutboxStore].
 *
 * Owns thread-safe key caching behind a leaf-level [keyLock], distinguishes permanent key
 * invalidation from single-entry ciphertext corruption, and recovers broken aliases by calling
 * [KeyStoreKeyBackend.deleteEntry] followed by [KeyStoreKeyBackend.generateKey].
 */
internal class AndroidKeyStoreKeyManager(
    private val alias: String,
    private val backend: KeyStoreKeyBackend = AndroidKeyStoreBackend,
    val supportsAliasReset: Boolean = true,
) {
    data class KeyLoadResult(
        val key: SecretKey,
        val aliasWasReset: Boolean,
    )

    @Volatile
    private var cachedKey: SecretKey? = null
    private val keyLock = Any()

    /**
     * Returns the cached [SecretKey], loads an existing key from [backend], or generates a new
     * AES-256-GCM key if absent. When [backend.loadKey] fails with a permanent key invalidation
     * error and [supportsAliasReset] is enabled, deletes the broken alias and regenerates the key.
     */
    fun getOrCreateKey(): KeyLoadResult {
        cachedKey?.let { return KeyLoadResult(key = it, aliasWasReset = false) }
        return synchronized(keyLock) {
            cachedKey?.let { return@synchronized KeyLoadResult(key = it, aliasWasReset = false) }
            val loaded = try {
                backend.loadKey(alias)
            } catch (e: Exception) {
                if (supportsAliasReset && isPermanentKeyFailure(e, isKeyInitialization = true)) {
                    val regenerated = resetAliasLocked()
                    return@synchronized KeyLoadResult(key = regenerated, aliasWasReset = true)
                }
                cachedKey = null
                throw e
            }
            val active = loaded ?: backend.generateKey(alias)
            cachedKey = active
            KeyLoadResult(key = active, aliasWasReset = false)
        }
    }

    /**
     * Deletes [alias] and generates a replacement AES-256-GCM key when [failedKey] is still the
     * active cached handle (or cache is empty). Returns `null` if [supportsAliasReset] is disabled
     * or if alias deletion / key regeneration fails (fail closed).
     */
    fun resetAndRegenerateKey(failedKey: SecretKey?): SecretKey? {
        if (!supportsAliasReset) {
            evictCachedKey()
            return null
        }
        return synchronized(keyLock) {
            val current = cachedKey
            if (current != null && failedKey != null && current !== failedKey) {
                return@synchronized current
            }
            try {
                resetAliasLocked()
            } catch (_: Exception) {
                cachedKey = null
                null
            }
        }
    }

    /**
     * Evicts the in-memory cached key handle without deleting the underlying Keystore alias.
     */
    fun evictCachedKey() {
        synchronized(keyLock) {
            cachedKey = null
        }
    }

    private fun resetAliasLocked(): SecretKey {
        cachedKey = null
        backend.deleteEntry(alias)
        val regenerated = backend.generateKey(alias)
        cachedKey = regenerated
        return regenerated
    }

    companion object {
        fun loadOrCreateDefaultKey(alias: String): SecretKey = AndroidKeyStoreBackend.loadKey(alias) ?: AndroidKeyStoreBackend.generateKey(alias)

        /**
         * Wraps a legacy `(String) -> SecretKey` provider lambda for source-compatible callers
         * and tests. Legacy lambdas do not expose alias deletion, so [supportsAliasReset] is
         * disabled and failures only evict the in-memory cache.
         */
        fun fromKeyProvider(
            alias: String,
            keyProvider: (String) -> SecretKey,
        ): AndroidKeyStoreKeyManager = AndroidKeyStoreKeyManager(
            alias = alias,
            backend = object : KeyStoreKeyBackend {
                override fun loadKey(alias: String): SecretKey = keyProvider(alias)

                override fun generateKey(alias: String): SecretKey = keyProvider(alias)

                override fun deleteEntry(alias: String) = Unit
            },
            supportsAliasReset = false,
        )

        /**
         * Returns `true` when [error] (or a cause in its chain) indicates a permanently broken or
         * invalidated Keystore key rather than single-entry ciphertext corruption or Keystore
         * hardware unavailability.
         */
        fun isPermanentKeyFailure(
            error: Throwable,
            isKeyInitialization: Boolean,
        ): Boolean {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 16) {
                if (current is AEADBadTagException) {
                    return false
                }
                if (current is UnrecoverableKeyException ||
                    current is KeyPermanentlyInvalidatedException ||
                    current is InvalidKeyException
                ) {
                    return true
                }
                if (isKeyInitialization && current is ProviderException) {
                    return true
                }
                val next = current.cause
                if (next === current) break
                current = next
                depth++
            }
            return false
        }
    }
}
