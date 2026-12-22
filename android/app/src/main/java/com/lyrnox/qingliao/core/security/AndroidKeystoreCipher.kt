package com.lyrnox.qingliao.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android Keystore AES-256-GCM 实现（DATA-CONTRACT §5.5）。
 *
 * - 密钥保存在 AndroidKeyStore（alias [KEY_ALIAS]），不导出、不硬编码、不落日志；
 * - 每次加密生成随机 12 字节 IV，128-bit 认证标签；
 * - 密文格式：`v1:<base64url(iv || ciphertext || tag)>`（无 padding）；
 * - [encrypt] 失败抛 [CredentialCipherException]；[decrypt] 任何失败返回 `null`，不崩溃；
 * - 线程安全：密钥缓存与首次创建受锁保护，每次加解密使用独立 [Cipher] 实例。
 *
 * 构造函数保留 `Context` 参数以符合跨任务签名契约；AndroidKeyStore 本身按别名访问，不依赖 Context。
 */
class AndroidKeystoreCipher(
    @Suppress("UNUSED_PARAMETER") context: Context,
) : CredentialCipher {

    private val keyLock = Any()
    private val secureRandom = SecureRandom()

    @Volatile
    private var cachedKey: SecretKey? = null

    override fun encrypt(plaintext: String): String {
        try {
            val key = getOrCreateKey()
            val iv = ByteArray(IV_SIZE_BYTES).also { secureRandom.nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, iv))
            val sealed = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val payload = ByteArray(iv.size + sealed.size)
            System.arraycopy(iv, 0, payload, 0, iv.size)
            System.arraycopy(sealed, 0, payload, iv.size, sealed.size)
            val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
            return VERSION_PREFIX + encoded
        } catch (e: CredentialCipherException) {
            throw e
        } catch (e: Exception) {
            throw CredentialCipherException("credential_encrypt_failed", e)
        }
    }

    override fun decrypt(ciphertext: String): String? {
        if (!ciphertext.startsWith(VERSION_PREFIX)) return null
        val body = ciphertext.substring(VERSION_PREFIX.length)
        if (body.isEmpty()) return null
        return try {
            val payload = Base64.getUrlDecoder().decode(body)
            if (payload.size < IV_SIZE_BYTES + TAG_SIZE_BYTES) return null
            val key = getExistingKey() ?: return null
            val iv = payload.copyOfRange(0, IV_SIZE_BYTES)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_SIZE_BITS, iv))
            val plain = cipher.doFinal(payload, IV_SIZE_BYTES, payload.size - IV_SIZE_BYTES)
            String(plain, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    /** 仅读取已有密钥；密钥不存在（例如系统清除 Keystore）时返回 null，不新建。 */
    private fun getExistingKey(): SecretKey? {
        cachedKey?.let { return it }
        synchronized(keyLock) {
            cachedKey?.let { return it }
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: return null
            if (existing.algorithm != KeyProperties.KEY_ALGORITHM_AES) return null
            cachedKey = existing
            return existing
        }
    }

    /** 获取已有密钥；不存在时生成 AES-256-GCM 不可导出密钥。 */
    private fun getOrCreateKey(): SecretKey {
        cachedKey?.let { return it }
        synchronized(keyLock) {
            cachedKey?.let { return it }
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null)
            if (existing != null) {
                if (existing !is SecretKey || existing.algorithm != KeyProperties.KEY_ALGORITHM_AES) {
                    throw CredentialCipherException("keystore_key_invalid")
                }
                cachedKey = existing
                return existing
            }
            val generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                KEYSTORE_PROVIDER,
            )
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(KEY_SIZE_BITS)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
            val created = generator.generateKey()
            cachedKey = created
            return created
        }
    }

    companion object {
        const val KEY_ALIAS = "qingliao_credentials_v1"
        const val VERSION_PREFIX = "v1:"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"

        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_SIZE_BYTES = 12
        private const val TAG_SIZE_BITS = 128
        private const val TAG_SIZE_BYTES = TAG_SIZE_BITS / 8
        private const val KEY_SIZE_BITS = 256
    }
}
