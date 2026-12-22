package com.lyrnox.qingliao.core.security

import java.security.SecureRandom
import java.util.Base64

/**
 * 纯 JVM 的可逆测试替身（不依赖 Android API），用于单元测试与注入失败场景。
 *
 * - 输出同样是 `v1:<base64url(nonce || obfuscated-plaintext)>`，每次加密 nonce 随机，
 *   不产生明文，也不与真实 Keystore 密钥互通；
 * - [failEncrypt] 为 true 时 [encrypt] 抛 [CredentialCipherException]；
 * - [failDecrypt] 为 true 时 [decrypt] 返回 `null`；
 * - 非法前缀/Base64/长度同样返回 `null`。
 */
class FakeCredentialCipher(
    failEncrypt: Boolean = false,
    failDecrypt: Boolean = false,
) : CredentialCipher {

    @Volatile
    var failEncrypt: Boolean = failEncrypt

    @Volatile
    var failDecrypt: Boolean = failDecrypt

    private val random = SecureRandom()

    override fun encrypt(plaintext: String): String {
        if (failEncrypt) throw CredentialCipherException("fake_encrypt_failed")
        val nonce = ByteArray(NONCE_SIZE_BYTES).also { random.nextBytes(it) }
        val data = plaintext.toByteArray(Charsets.UTF_8)
        val payload = ByteArray(nonce.size + data.size)
        System.arraycopy(nonce, 0, payload, 0, nonce.size)
        for (i in data.indices) {
            payload[nonce.size + i] = (data[i].toInt() xor MASK).toByte()
        }
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(payload)
        return PREFIX + encoded
    }

    override fun decrypt(ciphertext: String): String? {
        if (failDecrypt) return null
        if (!ciphertext.startsWith(PREFIX)) return null
        return try {
            val payload = Base64.getUrlDecoder().decode(ciphertext.substring(PREFIX.length))
            if (payload.size < NONCE_SIZE_BYTES) return null
            val data = ByteArray(payload.size - NONCE_SIZE_BYTES)
            for (i in data.indices) {
                data[i] = (payload[NONCE_SIZE_BYTES + i].toInt() xor MASK).toByte()
            }
            String(data, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    /** 清除注入的失败状态。 */
    fun reset() {
        failEncrypt = false
        failDecrypt = false
    }

    companion object {
        private const val PREFIX = "v1:"
        private const val NONCE_SIZE_BYTES = 12
        private const val MASK = 0x5A
    }
}
