package app.linkpoint.viewer.data

import java.io.File
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val OUTBOX_TRANSFORMATION = "AES/GCM/NoPadding"
internal const val OUTBOX_IV_LENGTH_BYTES = 12
private const val OUTBOX_GCM_TAG_BITS = 128

internal sealed interface EncryptResult {
    data class Ok(
        val ciphertext: ByteArray,
        val activeKey: SecretKey,
    ) : EncryptResult

    data object Failed : EncryptResult
}

internal sealed interface DecryptResult {
    data class Ok(
        val plaintext: ByteArray,
        val verifiedKey: SecretKey,
    ) : DecryptResult

    data object Failed : DecryptResult
}

internal fun encryptBytesWithRecovery(
    keyManager: AndroidKeyStoreKeyManager,
    plaintext: ByteArray,
): EncryptResult {
    val loadResult = try {
        keyManager.getOrCreateKey()
    } catch (_: Exception) {
        keyManager.evictCachedKey()
        return EncryptResult.Failed
    }
    var activeKey = loadResult.key
    var canRetryAfterReset = !loadResult.aliasWasReset && keyManager.supportsAliasReset
    repeat(2) {
        try {
            val cipher = Cipher.getInstance(OUTBOX_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, activeKey)
            val iv = cipher.iv
            if (iv == null || iv.size != OUTBOX_IV_LENGTH_BYTES) {
                keyManager.evictCachedKey()
                return EncryptResult.Failed
            }
            val encrypted = cipher.doFinal(plaintext)
            val combined = ByteArray(OUTBOX_IV_LENGTH_BYTES + encrypted.size).apply {
                System.arraycopy(iv, 0, this, 0, OUTBOX_IV_LENGTH_BYTES)
                System.arraycopy(encrypted, 0, this, OUTBOX_IV_LENGTH_BYTES, encrypted.size)
            }
            return EncryptResult.Ok(
                ciphertext = combined,
                activeKey = activeKey,
            )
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
            return EncryptResult.Failed
        }
    }
    return EncryptResult.Failed
}

internal fun decryptBytesWithRecovery(
    keyManager: AndroidKeyStoreKeyManager,
    blob: ByteArray,
    onDecrypt: (() -> Unit)? = null,
): DecryptResult {
    if (blob.size <= OUTBOX_IV_LENGTH_BYTES) return DecryptResult.Failed
    val loadResult = try {
        keyManager.getOrCreateKey()
    } catch (_: Exception) {
        keyManager.evictCachedKey()
        return DecryptResult.Failed
    }
    if (loadResult.aliasWasReset) return DecryptResult.Failed
    val cipher = try {
        Cipher.getInstance(OUTBOX_TRANSFORMATION).apply {
            init(
                Cipher.DECRYPT_MODE,
                loadResult.key,
                GCMParameterSpec(OUTBOX_GCM_TAG_BITS, blob, 0, OUTBOX_IV_LENGTH_BYTES),
            )
        }
    } catch (e: Exception) {
        if (AndroidKeyStoreKeyManager.isPermanentKeyFailure(e, isKeyInitialization = true)) {
            val _ = keyManager.resetAndRegenerateKey(loadResult.key)
        }
        keyManager.evictCachedKey()
        return DecryptResult.Failed
    }
    return try {
        onDecrypt?.invoke()
        val plaintext = cipher.doFinal(blob, OUTBOX_IV_LENGTH_BYTES, blob.size - OUTBOX_IV_LENGTH_BYTES)
        keyManager.withCurrentKey(loadResult.key) {
            DecryptResult.Ok(
                plaintext = plaintext,
                verifiedKey = loadResult.key,
            )
        } ?: DecryptResult.Failed
    } catch (_: Exception) {
        keyManager.evictCachedKey()
        DecryptResult.Failed
    }
}

internal fun canDecryptEnvelopeWithKey(
    key: SecretKey,
    file: File,
    onDecrypt: (() -> Unit)? = null,
): Boolean {
    val blob = runCatching { file.readBytes() }.getOrNull() ?: return false
    if (blob.isEmpty()) return true
    if (blob.size <= OUTBOX_IV_LENGTH_BYTES) return false
    return try {
        val cipher = Cipher.getInstance(OUTBOX_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            GCMParameterSpec(OUTBOX_GCM_TAG_BITS, blob, 0, OUTBOX_IV_LENGTH_BYTES),
        )
        onDecrypt?.invoke()
        val _ = cipher.doFinal(blob, OUTBOX_IV_LENGTH_BYTES, blob.size - OUTBOX_IV_LENGTH_BYTES)
        true
    } catch (_: Exception) {
        false
    }
}
