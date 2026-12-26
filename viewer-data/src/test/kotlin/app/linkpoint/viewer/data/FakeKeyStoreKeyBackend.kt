package app.linkpoint.viewer.data

import java.security.InvalidKeyException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * In-memory [KeyStoreKeyBackend] for deterministic JVM unit tests of alias invalidation,
 * `deleteEntry` recovery, key regeneration, and hardware-unavailable fail-closed behavior.
 */
internal class FakeKeyStoreKeyBackend : KeyStoreKeyBackend {
    private val keys = HashMap<String, SecretKey>()
    private val unrecoverableAliases = HashSet<String>()

    val deletedAliases = CopyOnWriteArrayList<String>()
    val loadCalls = AtomicInteger(0)
    val generateCalls = AtomicInteger(0)

    var loadFailure: ((String) -> Throwable?)? = null
    var deleteFailure: ((String) -> Throwable?)? = null
    var generateFailure: ((String) -> Throwable?)? = null
    var generatedKeyFactory: (String) -> SecretKey = { newAes256Key() }

    @Synchronized
    override fun loadKey(alias: String): SecretKey? {
        val _ = loadCalls.incrementAndGet()
        loadFailure?.invoke(alias)?.let { throw it }
        if (alias in unrecoverableAliases) {
            throw UnrecoverableKeyException("Simulated unrecoverable keystore alias '$alias'")
        }
        return keys[alias]
    }

    @Synchronized
    override fun generateKey(alias: String): SecretKey {
        val _ = generateCalls.incrementAndGet()
        generateFailure?.invoke(alias)?.let { throw it }
        val _ = unrecoverableAliases.remove(alias)
        return generatedKeyFactory(alias).also { keys[alias] = it }
    }

    @Synchronized
    override fun deleteEntry(alias: String) {
        val _ = deletedAliases.add(alias)
        deleteFailure?.invoke(alias)?.let { throw it }
        val _ = unrecoverableAliases.remove(alias)
        val _ = keys.remove(alias)
    }

    @Synchronized
    fun markUnrecoverable(alias: String) {
        val _ = keys.remove(alias)
        val _ = unrecoverableAliases.add(alias)
    }

    @Synchronized
    fun setKey(alias: String, key: SecretKey) {
        val _ = unrecoverableAliases.remove(alias)
        keys[alias] = key
    }

    companion object {
        fun newAes256Key(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        /** Returns an AES key with an invalid 3-byte length so `Cipher.init` throws [InvalidKeyException]. */
        fun invalidLengthAesKey(): SecretKey = SecretKeySpec(byteArrayOf(1, 2, 3), "AES")

        /** Returns a [SecretKey] whose `encoded` getter throws [ProviderException] during `Cipher.init`. */
        fun providerExceptionOnInitKey(message: String = "Simulated KeyMint init failure"): SecretKey = object : SecretKey {
            override fun getAlgorithm(): String = "AES"

            override fun getFormat(): String = "RAW"

            override fun getEncoded(): ByteArray = throw ProviderException(message)
        }
    }
}
