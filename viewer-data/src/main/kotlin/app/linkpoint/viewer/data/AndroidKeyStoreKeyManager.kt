package app.linkpoint.viewer.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.WeakHashMap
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

    private val aliasState = aliasStateFor(backend, alias)
    private val keyLock = aliasState
    private var cachedKey: SecretKey? = null
    private var cachedGeneration = Long.MIN_VALUE

    /**
     * Returns the cached [SecretKey], loads an existing key from [backend], or generates a new
     * AES-256-GCM key if absent. When [backend.loadKey] fails with a permanent key invalidation
     * error and [supportsAliasReset] is enabled, deletes the broken alias and regenerates the key.
     */
    fun getOrCreateKey(): KeyLoadResult {
        return synchronized(keyLock) {
            if (cachedGeneration == aliasState.generation) {
                cachedKey?.let { return@synchronized KeyLoadResult(key = it, aliasWasReset = false) }
            }
            cachedKey = null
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
            val active = loaded ?: backend.generateKey(alias).also { aliasState.generation++ }
            cachedKey = active
            cachedGeneration = aliasState.generation
            KeyLoadResult(key = active, aliasWasReset = false)
        }
    }

    /**
     * Deletes [alias] and generates a replacement AES-256-GCM key when [failedKey] is still the
     * active cached handle at the shared alias generation. Returns `null` if the failure is stale,
     * [supportsAliasReset] is disabled,
     * or if alias deletion / key regeneration fails (fail closed).
     */
    fun resetAndRegenerateKey(failedKey: SecretKey?): SecretKey? {
        if (!supportsAliasReset) {
            evictCachedKey()
            return null
        }
        return synchronized(keyLock) {
            val current = cachedKey
            if (current == null || failedKey !== current || cachedGeneration != aliasState.generation) {
                cachedKey = null
                return@synchronized null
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

    /** Commit ciphertext only while its in-process alias generation is still current. */
    fun <T> withCurrentKey(key: SecretKey, action: () -> T): T? = synchronized(keyLock) {
        if (cachedKey !== key || cachedGeneration != aliasState.generation) return@synchronized null
        action()
    }

    private fun resetAliasLocked(): SecretKey {
        cachedKey = null
        // Invalidate other managers even if deletion or generation subsequently fails.
        aliasState.generation++
        backend.deleteEntry(alias)
        val regenerated = backend.generateKey(alias)
        cachedKey = regenerated
        cachedGeneration = aliasState.generation
        return regenerated
    }

    private class AliasState(var generation: Long = 0L)

    companion object {
        private val aliases = WeakHashMap<KeyStoreKeyBackend, MutableMap<String, AliasState>>()

        private fun aliasStateFor(backend: KeyStoreKeyBackend, alias: String): AliasState = synchronized(aliases) {
            aliases.getOrPut(backend) { HashMap() }.getOrPut(alias) { AliasState() }
        }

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
                // Generic InvalidKey/UnrecoverableKey/Provider exceptions may wrap
                // transient KeyMint or hardware failures. Only an explicit permanent
                // invalidation authorizes irreversible alias deletion.
                if (isKeyInitialization && current is KeyPermanentlyInvalidatedException) {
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
